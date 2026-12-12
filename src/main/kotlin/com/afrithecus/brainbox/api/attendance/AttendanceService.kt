package com.afrithecus.brainbox.api.attendance

import com.afrithecus.brainbox.api.attendance.entity.AttendanceEscalationEntity
import com.afrithecus.brainbox.api.attendance.entity.AttendanceRecordEntity
import com.afrithecus.brainbox.api.attendance.model.AttendanceExportFormat
import com.afrithecus.brainbox.api.attendance.model.AttendanceStatus
import com.afrithecus.brainbox.api.attendance.repository.AttendanceEscalationRepository
import com.afrithecus.brainbox.api.attendance.repository.AttendanceRecordRepository
import com.afrithecus.brainbox.api.attendance.web.AttendanceAnalyticsPayload
import com.afrithecus.brainbox.api.attendance.web.AttendancePerformanceAnalyticsPayload
import com.afrithecus.brainbox.api.attendance.web.AttendancePerformanceRiskSummaryPayload
import com.afrithecus.brainbox.api.attendance.web.AttendancePerformanceTrendPointPayload
import com.afrithecus.brainbox.api.attendance.web.AttendanceRecordPayload
import com.afrithecus.brainbox.api.attendance.web.ChildAttendancePerformancePayload
import com.afrithecus.brainbox.api.attendance.web.ChildAttendanceTrendPointPayload
import com.afrithecus.brainbox.api.attendance.web.ParentAttendanceRecordPayload
import com.afrithecus.brainbox.api.attendance.web.PdfResultPayload
import com.afrithecus.brainbox.api.attendance.web.StudentAttendancePerformancePayload
import com.afrithecus.brainbox.api.attendance.web.AttendanceTrendPointPayload
import com.afrithecus.brainbox.api.attendance.web.ChronicAbsenteeismAlertPayload
import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.exams.repository.ExamSubmissionRepository
import com.afrithecus.brainbox.api.live.repository.LiveAttendanceRepository
import com.afrithecus.brainbox.api.live.repository.LiveClassRepository
import com.afrithecus.brainbox.api.mastery.MasteryService
import com.afrithecus.brainbox.api.media.MediaService
import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.identity.GradeAuthority
import com.afrithecus.brainbox.api.identity.LearnerAccess
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubRole
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.notification.NotificationService
import com.afrithecus.brainbox.api.notification.model.NotificationPriority
import com.afrithecus.brainbox.api.notification.model.NotificationType
import com.afrithecus.brainbox.api.notification.model.NotificationUrgency
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/**
 * Teacher attendance register (doc 04 §4, docs/ongoing/api_attendance_changes.md).
 *
 * A register is bucketed by its calendar day in the school zone and keyed on
 * (class, day, student), so an offline replay converges instead of duplicating.
 * Mark-by-exception is preserved: roster learners missing from a full-register
 * post are recorded ABSENT defensively. Every status transition fans out to the
 * learner's linked parent AND the learner (absence URGENT, late HIGH, present
 * NORMAL); the client also writes a same-device parent alert for absence/late.
 */
@Service
class AttendanceService(
    private val recordRepository: AttendanceRecordRepository,
    private val escalationRepository: AttendanceEscalationRepository,
    private val classRepository: TeacherClassRepository,
    private val membershipRepository: ClassMembershipRepository,
    private val liveAttendanceRepository: LiveAttendanceRepository,
    private val liveClassRepository: LiveClassRepository,
    private val examSubmissionRepository: ExamSubmissionRepository,
    private val masteryService: MasteryService,
    private val pdfService: AttendancePdfService,
    private val mediaService: MediaService,
    private val userRepository: UserRepository,
    private val schoolRepository: SchoolRepository,
    private val gradeAuthority: GradeAuthority,
    private val notificationService: NotificationService,
    private val routingPolicy: AttendanceRecipientPolicy,
    private val clock: Clock,
    @Value("\${app.school-zone:Africa/Nairobi}") private val schoolZoneId: String,
    @Value("\${app.attendance.escalation-time:10:00}") private val escalationTimeRaw: String,
    @Value("\${app.attendance.escalation-catchup-days:3}") private val escalationCatchupDaysRaw: Long,
) {

    private val zone: ZoneId get() = ZoneId.of(schoolZoneId)
    private val escalationTime: LocalTime get() =
        runCatching { LocalTime.parse(escalationTimeRaw) }.getOrDefault(LocalTime.of(10, 0))
    private val escalationCatchupDays: Long get() = escalationCatchupDaysRaw.coerceIn(0, 30)

    @Transactional(readOnly = true)
    fun register(current: CurrentUser, classIdRaw: String, dateMillis: Long): List<AttendanceRecordPayload> {
        val user = user(current)
        val clazz = readableClass(user, classIdRaw)
        return payloads(clazz, recordRepository.findAllByClassIdAndAttendanceDate(clazz.id, dayOf(dateMillis)))
    }

    @Transactional
    fun submit(current: CurrentUser, records: List<AttendanceRecordPayload>): List<AttendanceRecordPayload> {
        val user = user(current)
        if (records.isEmpty()) return emptyList()
        val persisted = mutableListOf<AttendanceRecordEntity>()
        val today = LocalDate.now(zone)
        // Group by class AND day: a batch carrying two dates for one class used to
        // silently write every row to the first date.
        for ((key, classRecords) in records.groupBy { it.classId to dayOf(it.date) }) {
            val clazz = classRepository.findById(parseUuid(key.first, "classId")).orElse(null)
                ?: throw notFound("Class not found")
            requireWriter(user, clazz)
            val day = key.second
            if (day.dayOfWeek == DayOfWeek.SATURDAY || day.dayOfWeek == DayOfWeek.SUNDAY) {
                throw invalidArgument("Attendance can only be filed on school days (Monday-Friday)")
            }
            if (day.isAfter(today)) throw invalidArgument("Attendance cannot be filed for a future date")
            val roster = membershipRepository.findAllByClassId(clazz.id).map { it.studentId }.toSet()
            val existing = recordRepository.findAllByClassIdAndAttendanceDate(clazz.id, day).associateBy { it.studentId }
            val payloadIds = classRecords.map { parseUuid(it.studentId, "studentId") }.toSet()
            for (record in classRecords) {
                val studentId = parseUuid(record.studentId, "studentId")
                if (studentId !in roster) throw invalidArgument("A learner in this register is not enrolled in the class")
                // A provisioned learner is not part of the attendance feature.
                userRepository.findById(studentId).orElse(null)?.let { LearnerAccess.requireFull(it, "attendance") }
                val isNew = existing[studentId] == null
                val row = existing[studentId] ?: AttendanceRecordEntity().apply {
                    classId = clazz.id
                    this.studentId = studentId
                    attendanceDate = day
                }
                val previous = row.status
                apply(row, record.status, record.notes, clazz, user)
                val saved = recordRepository.save(row)
                persisted += saved
                if (saved.status in NOTIFIABLE && (isNew || previous != saved.status)) {
                    notifyAttendanceAudience(studentId, clazz, saved)
                }
            }
            // Defensive mark-by-exception: anyone absent from the full register is ABSENT.
            for (missing in roster.filter { it !in payloadIds }) {
                val row = existing[missing] ?: AttendanceRecordEntity().apply {
                    classId = clazz.id
                    studentId = missing
                    attendanceDate = day
                }
                val previous = row.status
                apply(row, AttendanceStatus.ABSENT.name, null, clazz, user)
                val saved = recordRepository.save(row)
                persisted += saved
                if (previous != AttendanceStatus.ABSENT) notifyAttendanceAudience(missing, clazz, saved)
            }
        }
        val byClassDay = persisted.groupBy { it.classId to it.attendanceDate }
        return byClassDay.flatMap { (key, rows) ->
            val clazz = classRepository.findById(key.first).orElse(null) ?: return@flatMap emptyList()
            payloads(clazz, rows)
        }
    }

    // ------------------------------------------------------------ analytics

    /**
     * Class attendance analytics over [startMillis, endMillis] (doc 04 §4.4).
     * Rate = (PRESENT + LATE + LATE_WITH_PERMISSION) /
     * (roster - ABSENT_WITH_PERMISSION - legacy EXCUSED). Only recorded school
     * days (Monday-Friday) participate, so weekends and unfiled holidays are
     * never zero-filled into the trend or heatmaps. Weekly keys 1=Monday..5=Friday.
     */
    @Transactional(readOnly = true)
    fun analytics(current: CurrentUser, classIdRaw: String, startMillis: Long, endMillis: Long): AttendanceAnalyticsPayload {
        val clazz = readableClass(user(current), classIdRaw)
        val from = dayOf(minOf(startMillis, endMillis))
        val to = minOf(dayOf(maxOf(startMillis, endMillis)), LocalDate.now(zone))
        val records = recordRepository.findAllByClassIdAndAttendanceDateBetween(clazz.id, from, to)
        val roster = rosterIds(clazz, records)
        val byDay = records.groupBy { it.attendanceDate }

        // Only days that actually have a filed register (and are learning days)
        // participate. A weekend or a public holiday must not appear as a 0%
        // attendance day; the summary exporter counts the same rows.
        val dailyRates = byDay.keys
            .filter { it.dayOfWeek.value <= 5 }
            .sorted()
            .mapNotNull { day ->
                val rate = attendanceRate(byDay[day].orEmpty(), roster.size) ?: return@mapNotNull null
                day to rate
            }
        val trend = dailyRates.map { (day, rate) -> AttendanceTrendPointPayload(millisOf(day), rate) }
        val average = if (dailyRates.isEmpty()) 0.0 else dailyRates.map { it.second }.average()
        val weekly = dailyRates.groupBy { it.first.dayOfWeek.value }
            .mapValues { (_, pairs) -> round2(pairs.map { it.second }.average()) }
            .toSortedMap()
        val monthly = dailyRates.groupBy { it.first.dayOfMonth }
            .mapValues { (_, pairs) -> round2(pairs.map { it.second }.average()) }
            .toSortedMap()
        return AttendanceAnalyticsPayload(
            classId = clazz.id.toString(),
            averageAttendance = round2(average),
            trendPoints = trend,
            chronicAbsenteeismAlerts = chronicAlerts(clazz, records),
            weeklyHeatmap = weekly,
            monthlyHeatmap = monthly,
        )
    }

    private fun chronicAlerts(clazz: TeacherClassEntity, records: List<AttendanceRecordEntity>): List<ChronicAbsenteeismAlertPayload> {
        val students = userRepository.findAllById(records.map { it.studentId }).associateBy { it.id }
        return records.groupBy { it.studentId }.mapNotNull { (studentId, rows) ->
            val counted = rows.count { it.status.countsInRate() }
            val attended = rows.count { it.status.countsAsAttended() }
            val rate = if (counted == 0) 100.0 else round2(attended * 100.0 / counted)
            val missed = rows.count { it.status == AttendanceStatus.ABSENT }
            if (rate >= CHRONIC_RATE && missed < CHRONIC_MISSED) return@mapNotNull null
            val lastAbsent = rows.filter { it.status == AttendanceStatus.ABSENT }.maxOfOrNull { it.attendanceDate }
            ChronicAbsenteeismAlertPayload(
                studentId = studentId.toString(),
                studentName = students[studentId]?.name.orEmpty(),
                attendancePercentage = rate,
                missedDaysCount = missed,
                lastAbsentDate = lastAbsent?.let(::millisOf) ?: 0L,
                severity = when {
                    rate < 70.0 -> "HIGH"
                    rate < CHRONIC_RATE -> "MEDIUM"
                    else -> "LOW"
                },
            )
        }.sortedBy { it.attendancePercentage }.take(20)
    }

    /**
     * (present + late + LP) / (roster - AP - legacy EXCUSED). Missing register
     * rows count as absent, so a partial register can no longer display 100%.
     * AP/EXCUSED are authorised and leave both sides of the rate untouched.
     */
    private fun attendanceRate(dayRecords: List<AttendanceRecordEntity>, rosterSize: Int): Double? {
        if (rosterSize <= 0) return null
        val excluded = dayRecords.count { !it.status.countsInRate() }
        val counted = rosterSize - excluded
        if (counted <= 0) return null
        val attended = dayRecords.count { it.status.countsAsAttended() }
        return round2(attended * 100.0 / counted)
    }

    private fun rosterIds(clazz: TeacherClassEntity, records: List<AttendanceRecordEntity>): Set<UUID> {
        val roster = membershipRepository.findAllByClassId(clazz.id).map { it.studentId }.toSet()
        return if (roster.isNotEmpty()) roster else records.map { it.studentId }.toSet()
    }

    private fun AttendanceStatus.countsInRate(): Boolean =
        this != AttendanceStatus.ABSENT_WITH_PERMISSION && this != AttendanceStatus.EXCUSED

    private fun AttendanceStatus.countsAsAttended(): Boolean =
        this == AttendanceStatus.PRESENT || this == AttendanceStatus.LATE || this == AttendanceStatus.LATE_WITH_PERMISSION

    private fun round2(value: Double): Double = kotlin.math.round(value * 100) / 100.0

    private fun slug(value: String): String =
        value.trim().lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifBlank { "school" }

    // ------------------------------------------------------------ export

    /**
     * Renders and stores a printable attendance PDF.
     *
     * Two entry shapes are accepted:
     * - startMonth/endMonth (YYYY-MM) + format SUMMARY|REGISTER — month picker UI.
     * - startDate/endDate millis + SUMMARY — the original aggregate export kept
     *   for callers built before the month range existed.
     */
    @Transactional
    fun exportPdf(
        current: CurrentUser,
        classIdRaw: String,
        startMillis: Long?,
        endMillis: Long?,
        startMonth: String?,
        endMonth: String?,
        formatRaw: String?,
    ): PdfResultPayload {
        val clazz = readableClass(user(current), classIdRaw)
        val range = exportRange(startMillis, endMillis, startMonth, endMonth)
        val format = AttendanceExportFormat.parse(formatRaw)
        val schoolName = clazz.schoolId?.let { schoolRepository.findById(it).orElse(null)?.name }.orEmpty()
        val generatedOn = LocalDate.now(zone)
        val (bytes, fileName) = when (format) {
            AttendanceExportFormat.REGISTER -> {
                val records = recordRepository.findAllByClassIdAndAttendanceDateBetween(clazz.id, range.first, range.second)
                val students = userRepository.findAllById(rosterIds(clazz, records)).associateBy { it.id }
                val months = monthsBetween(range.first, range.second).map { month ->
                    val learners = students.values.sortedBy { it.name.lowercase() }.map { student ->
                        AttendanceRegisterLearner(
                            studentName = student.name,
                            statuses = records
                                .filter { it.studentId == student.id }
                                .associate { it.attendanceDate to it.status },
                        )
                    }
                    AttendanceRegisterMonth(month = month, learners = learners)
                }
                val pdf = pdfService.renderRegister(
                    schoolName = schoolName,
                    gradeLevel = clazz.gradeLevel,
                    className = clazz.name,
                    months = months,
                    generatedOn = generatedOn,
                )
                val name = "attendance_register_" + slug(schoolName.ifBlank { "school" }) + "_" +
                    slug(clazz.name) + "_" + YearMonth.from(range.first) + "_" + YearMonth.from(range.second) + ".pdf"
                pdf to name
            }
            AttendanceExportFormat.SUMMARY -> {
                // Same learning-day universe as analytics: a stray weekend row
                // from an old client never inflates or deflates the summary.
                val records = recordRepository.findAllByClassIdAndAttendanceDateBetween(clazz.id, range.first, range.second)
                    .filter { it.attendanceDate.dayOfWeek.value <= 5 }
                val students = userRepository.findAllById(rosterIds(clazz, records)).associateBy { it.id }
                val rows = students.values.sortedBy { it.name.lowercase() }.map { student ->
                    val studentRecords = records.filter { it.studentId == student.id }
                    val counted = studentRecords.count { it.status.countsInRate() }
                    AttendancePdfRow(
                        studentName = student.name,
                        present = studentRecords.count { it.status == AttendanceStatus.PRESENT },
                        late = studentRecords.count { it.status == AttendanceStatus.LATE },
                        absent = studentRecords.count { it.status == AttendanceStatus.ABSENT },
                        absentWithPermission = studentRecords.count { it.status == AttendanceStatus.ABSENT_WITH_PERMISSION },
                        lateWithPermission = studentRecords.count { it.status == AttendanceStatus.LATE_WITH_PERMISSION },
                        rate = if (counted == 0) 100.0 else round2(
                            studentRecords.count { it.status.countsAsAttended() } * 100.0 / counted
                        ),
                    )
                }
                val average = if (rows.isEmpty()) 0.0 else round2(rows.map { it.rate }.average())
                val pdf = pdfService.render(
                    schoolName = schoolName,
                    className = clazz.name,
                    range = range.first.toString() + " to " + range.second.toString(),
                    rows = rows,
                    averageAttendance = average,
                    generatedOn = generatedOn,
                )
                val name = "attendance_" + slug(schoolName.ifBlank { "school" }) + "_" + slug(clazz.name) + "_" +
                    range.first + "_" + range.second + ".pdf"
                pdf to name
            }
        }
        val stored = mediaService.storeBytes(bytes, UUID.randomUUID().toString() + ".pdf", "application/pdf")
        return PdfResultPayload(
            fileUrl = stored.url,
            fileName = fileName,
            fileSize = bytes.size.toLong(),
            generatedAt = clock.millis(),
        )
    }

    /** Backward-compatible millisecond-window summary export. */
    @Transactional
    fun exportPdf(current: CurrentUser, classIdRaw: String, startMillis: Long, endMillis: Long): PdfResultPayload =
        exportPdf(current, classIdRaw, startMillis, endMillis, null, null, AttendanceExportFormat.SUMMARY.name)

    private fun exportRange(
        startMillis: Long?,
        endMillis: Long?,
        startMonth: String?,
        endMonth: String?,
    ): Pair<LocalDate, LocalDate> {
        val firstMonth = startMonth?.trim()?.takeIf { it.isNotEmpty() }
        val lastMonth = endMonth?.trim()?.takeIf { it.isNotEmpty() }
        if (firstMonth != null || lastMonth != null) {
            val first = parseMonth(firstMonth ?: lastMonth!!, "startMonth")
            val last = parseMonth(lastMonth ?: firstMonth!!, "endMonth")
            if (first.isAfter(last)) throw invalidArgument("startMonth cannot be after endMonth")
            val today = LocalDate.now(zone)
            val from = first.atDay(1)
            // Never pull future registers into the document, but keep a future
            // requested month self-consistent instead of silently printing today.
            val to = maxOf(from, minOf(last.atEndOfMonth(), today))
            return Pair(from, to)
        }
        if (startMillis == null || endMillis == null) {
            throw invalidArgument("Provide startMonth/endMonth or startDate/endDate")
        }
        val from = dayOf(minOf(startMillis, endMillis))
        val to = minOf(dayOf(maxOf(startMillis, endMillis)), LocalDate.now(zone))
        return Pair(from, to)
    }

    private fun parseMonth(raw: String, field: String): YearMonth =
        runCatching { YearMonth.parse(raw) }.getOrElse {
            throw invalidArgument(field + " must be YYYY-MM")
        }

    /** Every month touched by the range, in order (register pages). */
    private fun monthsBetween(from: LocalDate, to: LocalDate): List<YearMonth> {
        if (from.isAfter(to)) return emptyList()
        val first = YearMonth.from(from)
        val last = YearMonth.from(to)
        return generateSequence(first) { it.plusMonths(1) }
            .takeWhile { !it.isAfter(last) }
            .toList()
    }

    // ------------------------------------------------------------ parent

    /** Parent view of a linked child's attendance, most recent first (docs/ongoing §parent). */
    @Transactional(readOnly = true)
    fun parentAttendance(current: CurrentUser, childIdRaw: String): List<ParentAttendanceRecordPayload> {
        val child = linkedChild(current, childIdRaw)
        val sessions = liveAttendanceRepository.findAllByStudentIdOrderByRecordedAtDesc(child.id)
            .filter { it.joinedAt != null }
            .groupBy { LocalDate.ofInstant(it.joinedAt!!, zone) }
            .mapValues { (_, rows) -> rows.maxByOrNull { it.recordedAt }!! }
        return recordRepository.findAllByStudentIdOrderByAttendanceDateDesc(child.id).map { row ->
            val session = sessions[row.attendanceDate]
            ParentAttendanceRecordPayload(
                date = millisOf(row.attendanceDate),
                status = row.status.name,
                reason = row.notes,
                checkInTime = session?.joinedAt?.toEpochMilli(),
                leaveTime = session?.leftAt?.toEpochMilli(),
                durationMinutes = session?.durationMinutes ?: 0,
                isPresent = session?.isPresent ?: (row.status != AttendanceStatus.ABSENT),
                classId = row.classId.toString(),
                userId = child.id.toString(),
            )
        }
    }

    /** Server-computed attendance/performance intelligence for a linked child (doc 07 §5.2). */
    @Transactional(readOnly = true)
    fun parentPerformance(current: CurrentUser, childIdRaw: String): ChildAttendancePerformancePayload {
        val child = linkedChild(current, childIdRaw)
        val today = LocalDate.ofInstant(clock.instant(), zone)
        val from = today.minusDays(DEFAULT_WINDOW_DAYS - 1)
        val records = recordRepository.findAllByStudentIdOrderByAttendanceDateDesc(child.id)
            .filter { it.attendanceDate >= from && it.attendanceDate <= today }
        val counted = records.count { it.status.countsInRate() }
        val attended = records.count { it.status.countsAsAttended() }
        val percentage = if (counted == 0) 100.0 else round2(attended * 100.0 / counted)
        val startInstant = from.atStartOfDay(zone).toInstant()
        val submissions = examSubmissionRepository.findAllByUserId(child.id)
        val inWindow = submissions.filter { it.submittedAt >= startInstant }
        val scores = (if (inWindow.isNotEmpty()) inWindow else submissions).map { it.percentage.toDouble() }
        val averageScore = if (scores.isEmpty()) 0.0 else round2(scores.average())
        val benchmark = benchmarkAverage(child)
        val tier = riskTier(percentage, averageScore)
        val daily = records.groupBy { it.attendanceDate }.toSortedMap().map { (day, rows) ->
            val dayCounted = rows.count { it.status.countsInRate() }
            val dayAttended = rows.count { it.status.countsAsAttended() }
            ChildAttendanceTrendPointPayload(
                date = millisOf(day),
                attendancePercentage = if (dayCounted == 0) 0.0 else round2(dayAttended * 100.0 / dayCounted),
                averageScore = averageScore,
            )
        }
        return ChildAttendancePerformancePayload(
            attendancePercentage = percentage,
            averageScore = averageScore,
            benchmarkAverage = benchmark,
            riskTier = tier,
            impactInsight = impactInsight(tier),
            missedDaysCount = records.count { it.status == AttendanceStatus.ABSENT },
            trendSeries = daily,
        )
    }

    private fun benchmarkAverage(child: UserEntity): Double {
        val peerIds = linkedSetOf<UUID>()
        membershipRepository.findAllByStudentId(child.id).forEach { membership ->
            membershipRepository.findAllByClassId(membership.classId)
                .forEach { peerIds += it.studentId }
        }
        peerIds.remove(child.id)
        if (peerIds.isEmpty() && child.schoolId != null && child.gradeLevel != null) {
            userRepository.findAllBySchoolIdAndGradeLevelAndRole(child.schoolId!!, child.gradeLevel!!, Role.STUDENT)
                .forEach { if (it.id != child.id) peerIds += it.id }
        }
        if (peerIds.isEmpty()) return 0.0
        val scores = examSubmissionRepository.findAllByUserIdIn(peerIds).map { it.percentage.toDouble() }
        return if (scores.isEmpty()) 0.0 else round2(scores.average())
    }

    private fun impactInsight(tier: String): String = when (tier) {
        "CRITICAL" -> "Attendance is critically low and scores are suffering. Please contact the class teacher."
        "HIGH" -> "Frequent absences are linked to lower scores. A follow-up is recommended."
        "MEDIUM" -> "Attendance dips are starting to affect performance. Keep monitoring."
        else -> "Attendance and performance are on track."
    }

    private fun linkedChild(current: CurrentUser, childIdRaw: String): UserEntity {
        val child = userRepository.findById(parseUuid(childIdRaw, "childId")).orElse(null)
            ?: throw notFound("Child not found")
        // F9/N6: a learner account is its own guardian context.
        if (current.role != Role.ADMIN && child.parentUserId != current.userId && child.id != current.userId) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Not your linked child")
        }
        return child
    }

    // ------------------------------------------------------------ auto-mark

    /**
     * Populate a day's register from a live-class session (doc 04 §4.1). Only
     * attended learners are written (PRESENT, flagged auto) and a manually filed
     * status is never overwritten; everyone else is left for the teacher.
     */
    @Transactional
    fun autoMark(current: CurrentUser, classIdRaw: String, liveClassIdRaw: String, dateMillis: Long): List<AttendanceRecordPayload> {
        val user = user(current)
        val clazz = classRepository.findById(parseUuid(classIdRaw, "classId")).orElse(null)
            ?: throw notFound("Class not found")
        requireWriter(user, clazz)
        val liveClassId = parseUuid(liveClassIdRaw, "liveClassId")
        val liveClass = liveClassRepository.findById(liveClassId).orElse(null)
            ?: throw notFound("Live class not found")
        if (liveClass.schoolClassId != clazz.id) throw invalidArgument("That live class belongs to another class")
        if (liveClass.teacherId != user.id) throw ApiException(ApiErrorCode.FORBIDDEN, "Only the session host can auto-mark this class")
        val day = dayOf(dateMillis)
        if (day.dayOfWeek == DayOfWeek.SATURDAY || day.dayOfWeek == DayOfWeek.SUNDAY) {
            throw invalidArgument("Attendance can only be filed on school days (Monday-Friday)")
        }
        val attended = liveAttendanceRepository.findAllByClassId(liveClassId)
            .filter { countsAsAttended(it) }
            .map { it.studentId }
            .toSet()
        if (attended.isNotEmpty()) {
            val roster = membershipRepository.findAllByClassId(clazz.id).map { it.studentId }.toSet()
            val existing = recordRepository.findAllByClassIdAndAttendanceDate(clazz.id, day).associateBy { it.studentId }
            for (studentId in attended.filter { it in roster }) {
                val current = existing[studentId]
                if (current != null && !current.isAutoFromLiveClass) continue
                val row = current ?: AttendanceRecordEntity().apply {
                    classId = clazz.id
                    this.studentId = studentId
                    attendanceDate = day
                }
                row.status = AttendanceStatus.PRESENT
                row.schoolId = clazz.schoolId
                row.recordedBy = user.id
                row.recordedByName = user.name
                row.isAutoFromLiveClass = true
                recordRepository.save(row)
            }
        }
        return payloads(clazz, recordRepository.findAllByClassIdAndAttendanceDate(clazz.id, day))
    }

    private fun countsAsAttended(row: com.afrithecus.brainbox.api.live.entity.LiveAttendanceEntity): Boolean {
        if (!row.isPresent) return false
        // Sessions under 5 minutes do not count (client rule); in-progress counts.
        if (row.leftAt != null && row.durationMinutes < MIN_PRESENT_MINUTES) return false
        return true
    }

    // ------------------------------------------------------------ performance

    /**
     * Attendance-vs-performance intelligence (doc 04 §4.4). Attendance percentage
     * uses the same rate rule as analytics; the score comes from the learner's exam
     * submissions in the window (falling back to all-time).
     */
    @Transactional(readOnly = true)
    fun performance(current: CurrentUser, classIdRaw: String, startMillis: Long, endMillis: Long): AttendancePerformanceAnalyticsPayload {
        val clazz = readableClass(user(current), classIdRaw)
        val from = dayOf(minOf(startMillis, endMillis))
        val to = minOf(dayOf(maxOf(startMillis, endMillis)), LocalDate.now(zone))
        val records = recordRepository.findAllByClassIdAndAttendanceDateBetween(clazz.id, from, to)
        val roster = rosterIds(clazz, records).toMutableSet()
        val unknown = records.map { it.studentId }.filter { it !in roster }
        roster += unknown
        val attendanceByStudent = records.groupBy { it.studentId }.mapValues { (_, rows) ->
            val counted = rows.count { it.status.countsInRate() }
            if (counted == 0) 100.0 else round2(rows.count { it.status.countsAsAttended() } * 100.0 / counted)
        }
        val students = userRepository.findAllById(roster).associateBy { it.id }
        val startInstant = from.atStartOfDay(zone).toInstant()
        val endInstant = to.plusDays(1).atStartOfDay(zone).toInstant()

        val rows = roster.mapNotNull { studentId ->
            val student = students[studentId] ?: return@mapNotNull null
            val percentage = attendanceByStudent[studentId] ?: 100.0
            val submissions = examSubmissionRepository.findAllByUserId(studentId)
            val inWindow = submissions.filter { it.submittedAt >= startInstant && it.submittedAt < endInstant }
            val scores = (if (inWindow.isNotEmpty()) inWindow else submissions).map { it.percentage.toDouble() }
            val averageScore = if (scores.isEmpty()) 0.0 else round2(scores.average())
            val half = (from.toEpochDay() + to.toEpochDay()) / 2
            val first = inWindow.filter { it.submittedAt < java.time.Instant.ofEpochSecond(half * 86400) }.map { it.percentage.toDouble() }
            val second = inWindow.filter { it.submittedAt >= java.time.Instant.ofEpochSecond(half * 86400) }.map { it.percentage.toDouble() }
            val masteryDelta = if (first.isNotEmpty() && second.isNotEmpty()) round2(second.average() - first.average()) else 0.0
            val studentRecords = records.filter { it.studentId == studentId }
            val trend = attendanceTrend(studentRecords, from, to)
            StudentAttendancePerformancePayload(
                studentId = studentId.toString(),
                studentName = student.name,
                attendancePercentage = percentage,
                averageScore = averageScore,
                masteryLevel = round2(runCatching { masteryService.overallScore(studentId) }.getOrDefault(0.0)),
                quadrant = quadrant(percentage, averageScore),
                riskTier = riskTier(percentage, averageScore),
                trend = trend,
                missedAssessmentsCount = studentRecords.count { it.status == AttendanceStatus.ABSENT },
                masteryDelta = masteryDelta,
            )
        }.sortedBy { it.studentName.lowercase() }

        val classAverageAttendance = if (rows.isEmpty()) 0.0 else round2(rows.map { it.attendancePercentage }.average())
        val classAverageScore = if (rows.isEmpty()) 0.0 else round2(rows.map { it.averageScore }.average())
        val correlation = pearson(rows.map { it.attendancePercentage }, rows.map { it.averageScore })
        val trendSeries = attendanceTrendSeries(clazz, records, from, to, classAverageScore)
        return AttendancePerformanceAnalyticsPayload(
            classId = clazz.id.toString(),
            startDate = millisOf(from),
            endDate = millisOf(to),
            classAverageAttendance = classAverageAttendance,
            classAverageScore = classAverageScore,
            correlation = correlation,
            riskSummary = AttendancePerformanceRiskSummaryPayload(
                low = rows.count { it.riskTier == "LOW" },
                medium = rows.count { it.riskTier == "MEDIUM" },
                high = rows.count { it.riskTier == "HIGH" },
                critical = rows.count { it.riskTier == "CRITICAL" },
            ),
            students = rows,
            trendSeries = trendSeries,
        )
    }

    private fun attendanceTrend(rows: List<AttendanceRecordEntity>, from: LocalDate, to: LocalDate): String {
        if (rows.isEmpty()) return "STABLE"
        val midpoint = from.plusDays((to.toEpochDay() - from.toEpochDay()) / 2)
        val first = rateOf(rows.filter { it.attendanceDate <= midpoint })
        val second = rateOf(rows.filter { it.attendanceDate > midpoint })
        if (first == null || second == null) return "STABLE"
        return when {
            second > first + 2.0 -> "UP"
            second < first - 2.0 -> "DOWN"
            else -> "STABLE"
        }
    }

    private fun rateOf(rows: List<AttendanceRecordEntity>): Double? {
        val counted = rows.count { it.status.countsInRate() }
        if (counted == 0) return null
        return rows.count { it.status.countsAsAttended() } * 100.0 / counted
    }

    private fun quadrant(attendance: Double, score: Double): String = when {
        attendance >= HIGH_ATTENDANCE && score >= HIGH_PERFORMANCE -> "HIGH_ATTEND_HIGH_PERF"
        attendance >= HIGH_ATTENDANCE -> "HIGH_ATTEND_LOW_PERF"
        score >= HIGH_PERFORMANCE -> "LOW_ATTEND_HIGH_PERF"
        else -> "LOW_ATTEND_LOW_PERF"
    }

    private fun riskTier(attendance: Double, score: Double): String = when {
        attendance < 70.0 && score < 50.0 -> "CRITICAL"
        attendance < 80.0 || score < 55.0 -> "HIGH"
        attendance < 90.0 || score < 65.0 -> "MEDIUM"
        else -> "LOW"
    }

    private fun attendanceTrendSeries(
        clazz: TeacherClassEntity,
        records: List<AttendanceRecordEntity>,
        from: LocalDate,
        to: LocalDate,
        classAverageScore: Double,
    ): List<AttendancePerformanceTrendPointPayload> {
        val rosterSize = rosterIds(clazz, records).size
        return records.groupBy { it.attendanceDate }.toSortedMap().map { (day, dayRecords) ->
            AttendancePerformanceTrendPointPayload(
                date = millisOf(day),
                attendancePercentage = attendanceRate(dayRecords, rosterSize) ?: 0.0,
                averageScore = classAverageScore,
            )
        }
    }

    private fun pearson(x: List<Double>, y: List<Double>): Double {
        if (x.size < 2 || x.size != y.size) return 0.0
        val mx = x.average()
        val my = y.average()
        var num = 0.0
        var dx2 = 0.0
        var dy2 = 0.0
        for (i in x.indices) {
            val dx = x[i] - mx
            val dy = y[i] - my
            num += dx * dy
            dx2 += dx * dx
            dy2 += dy * dy
        }
        val denom = kotlin.math.sqrt(dx2 * dy2)
        return if (denom == 0.0) 0.0 else round2((num / denom).coerceIn(-1.0, 1.0))
    }

    // ------------------------------------------------------------ internals

    private fun apply(
        row: AttendanceRecordEntity,
        statusRaw: String,
        notes: String?,
        clazz: TeacherClassEntity,
        user: UserEntity,
    ) {
        row.status = statusOf(statusRaw)
        row.notes = notes
        row.schoolId = clazz.schoolId
        row.recordedBy = user.id
        row.recordedByName = user.name
        row.isAutoFromLiveClass = false
    }

    private fun payloads(clazz: TeacherClassEntity, rows: List<AttendanceRecordEntity>): List<AttendanceRecordPayload> {
        if (rows.isEmpty()) return emptyList()
        val students = userRepository.findAllById(rows.map { it.studentId }).associateBy { it.id }
        return rows.sortedBy { students[it.studentId]?.name?.lowercase() ?: "" }.map { row ->
            AttendanceRecordPayload(
                id = row.id.toString(),
                classId = clazz.id.toString(),
                studentId = row.studentId.toString(),
                studentName = students[row.studentId]?.name.orEmpty(),
                date = millisOf(row.attendanceDate),
                status = row.status.name,
                notes = row.notes,
                recordedBy = row.recordedByName.orEmpty(),
                isAutoFromLiveClass = row.isAutoFromLiveClass,
            )
        }
    }

    /**
     * Fans the register mark to the learner's guardians AND the learner. The student side is
     * deliberately included: the product requires a parent/student attendance notification on
     * every recorded mark, and the FCM payload's urgency is what makes an absence surface as a
     * heads-up system notification rather than a silent in-app row.
     */
    /**
     * F8-A2: one scheduled re-notification for a learner still marked ABSENT after the
     * school's escalation hour. The unique escalation row makes the sweep idempotent across
     * runs and process restarts; the first mark notification is unaffected.
     */
    @Transactional
    fun escalateAbsentees(): Int = escalateAbsentees(clock.instant())

    /**
     * P5.1: the sweep repairs the last [escalationCatchupDays] days, not only today, so a
     * register replayed after midnight still yields its one absence reminder. Today's rows
     * still wait for the school's escalation hour; past days are already past theirs.
     * Idempotency is unchanged: the unique escalation row means each record is escalated once,
     * however many sweeps (or process restarts) see it.
     */
    @Transactional
    fun escalateAbsentees(now: Instant): Int {
        val today = LocalDate.ofInstant(now, zone)
        val todayReachedThreshold = !LocalTime.ofInstant(now, zone).isBefore(escalationTime)
        var sent = 0
        for (offset in escalationCatchupDays downTo 0L) {
            val day = today.minusDays(offset)
            if (offset == 0L && !todayReachedThreshold) continue
            for (row in recordRepository.findAllByAttendanceDateAndStatus(day, AttendanceStatus.ABSENT)) {
                if (escalationRepository.existsByRecordId(row.id)) continue
                val student = userRepository.findById(row.studentId).orElse(null) ?: continue
                val classRow = classRepository.findById(row.classId).orElse(null) ?: continue
                notifyAbsenceEscalation(student, classRow, row)
                escalationRepository.save(AttendanceEscalationEntity().apply {
                    this.recordId = row.id
                    this.notifiedAt = now
                })
                sent++
            }
        }
        return sent
    }

    private fun notifyAbsenceEscalation(student: UserEntity, clazz: TeacherClassEntity, row: AttendanceRecordEntity) {
        val dayLabel = DATE_FORMAT.format(row.attendanceDate)
        val recipients = linkedSetOf<UUID>()
        student.parentUserId?.let(recipients::add)
        recipients.add(student.id)
        for (recipientId in recipients) {
            val isLearner = recipientId == student.id
            val recipient = if (isLearner) student else userRepository.findById(recipientId).orElse(null)
            val routing = routingPolicy.decide(student, recipient)
            if (!routing.inApp) continue
            notificationService.notifyUser(
                userId = recipientId,
                pushEligible = routing.push,
                title = if (isLearner) "Still marked absent" else "Absence reminder: " + student.name,
                message = if (isLearner) {
                    "You are still marked absent on " + dayLabel + ". Speak to your class teacher if this is wrong."
                } else {
                    student.name + " is still marked absent on " + dayLabel + ". Please follow up with the school."
                },
                type = NotificationType.ATTENDANCE,
                urgency = NotificationUrgency.URGENT,
                priority = NotificationPriority.HIGH,
                actionRoute = "student_report/" + student.id,
                actionLabel = "View report",
                metadata = mapOf(
                    "studentId" to student.id.toString(),
                    "classId" to clazz.id.toString(),
                    "status" to row.status.name,
                    "audience" to if (isLearner) "STUDENT" else "PARENT",
                    "escalation" to "true",
                ) + routing.metadata,
            )
        }
    }

    private fun notifyAttendanceAudience(studentId: UUID, clazz: TeacherClassEntity, row: AttendanceRecordEntity) {
        val student = userRepository.findById(studentId).orElse(null) ?: return
        val dayLabel = DATE_FORMAT.format(row.attendanceDate)
        val urgency = when (row.status) {
            AttendanceStatus.ABSENT -> NotificationUrgency.URGENT
            AttendanceStatus.LATE -> NotificationUrgency.HIGH
            else -> NotificationUrgency.NORMAL
        }
        // Parent/guardian first, then the learner. Linked-set de-duplicates today (parent != student)
        // and remains correct after F9 unifies student and guardian accounts.
        val recipients = linkedSetOf<UUID>()
        student.parentUserId?.let(recipients::add)
        recipients.add(student.id)
        for (recipientId in recipients) {
            val isLearner = recipientId == student.id
            val recipient = if (isLearner) student else userRepository.findById(recipientId).orElse(null)
            val routing = routingPolicy.decide(student, recipient)
            // D1: the in-app row is the safety net for every non-deactivated account; only the
            // push and (Phase 3) SMS channels are narrowed by subscription eligibility.
            if (!routing.inApp) continue
            val (title, message) = when (row.status) {
                AttendanceStatus.ABSENT -> if (isLearner) {
                    "Attendance Alert: " + student.name to
                        "You were marked absent on " + dayLabel + ". If this is wrong, speak to your class teacher."
                } else {
                    "Absence Alert: " + student.name to
                        student.name + " was marked absent on " + dayLabel + ". Please follow up."
                }
                AttendanceStatus.LATE -> if (isLearner) {
                    "Late Arrival: " + student.name to "You were marked late on " + dayLabel + "."
                } else {
                    "Late Arrival: " + student.name to
                        student.name + " was marked late on " + dayLabel + "."
                }
                else -> if (isLearner) {
                    "Attendance Recorded: " + student.name to
                        "Your attendance was recorded as present on " + dayLabel + "."
                } else {
                    "Arrival Confirmed: " + student.name to
                        student.name + " was marked present on " + dayLabel + "."
                }
            }
            notificationService.notifyUser(
                userId = recipientId,
                pushEligible = routing.push,
                title = title,
                message = message,
                type = NotificationType.ATTENDANCE,
                urgency = urgency,
                priority = NotificationPriority.HIGH,
                actionRoute = "student_report/" + studentId,
                actionLabel = "View report",
                metadata = mapOf(
                    "studentId" to studentId.toString(),
                    "classId" to clazz.id.toString(),
                    "status" to row.status.name,
                    "audience" to if (isLearner) "STUDENT" else "PARENT",
                ) + routing.metadata,
            )
        }
    }

    private fun readableClass(user: UserEntity, classIdRaw: String): TeacherClassEntity {
        val clazz = classRepository.findById(parseUuid(classIdRaw, "classId")).orElse(null)
            ?: throw notFound("Class not found")
        if (!canAccess(user, clazz)) throw ApiException(ApiErrorCode.FORBIDDEN, "Not your class")
        return clazz
    }

    private fun requireWriter(user: UserEntity, clazz: TeacherClassEntity) {
        if (!canAccess(user, clazz)) throw ApiException(ApiErrorCode.FORBIDDEN, "Not your class")
        // A coordinator files attendance for their own grade (and for a class they own);
        // an ICT admin stays school-wide. A plain teacher cannot file a register.
        val allowed = gradeAuthority.isSchoolWide(user) ||
            (clazz.teacherUserId == user.id &&
                (user.subRole == SubRole.CTEACHER || user.subRole == SubRole.GRADE_COORDINATOR)) ||
            gradeAuthority.overseesGrade(user, clazz.gradeLevel)
        if (!allowed) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Only class teachers and grade coordinators can file attendance")
        }
    }

    private fun canAccess(user: UserEntity, clazz: TeacherClassEntity): Boolean =
        gradeAuthority.canReachClass(user, clazz)

    private fun user(current: CurrentUser): UserEntity =
        userRepository.findById(current.userId).orElse(null) ?: throw notFound("User not found")

    private fun statusOf(raw: String): AttendanceStatus {
        val parsed = AttendanceStatus.entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
            ?: throw invalidArgument("Unknown attendance status: " + raw)
        // Accept a stale EXCUSED from an offline client but always persist the
        // explicit permission status from now on.
        return if (parsed == AttendanceStatus.EXCUSED) AttendanceStatus.ABSENT_WITH_PERMISSION else parsed
    }

    private fun dayOf(millis: Long): LocalDate = LocalDate.ofInstant(Instant.ofEpochMilli(millis), zone)

    private fun millisOf(day: LocalDate): Long = day.atStartOfDay(zone).toInstant().toEpochMilli()

    private fun parseUuid(raw: String, field: String): UUID =
        runCatching { UUID.fromString(raw) }.getOrNull()
            ?: throw invalidArgument(field + " is not a valid identifier")

    private companion object {
        const val CHRONIC_RATE = 80.0
        const val CHRONIC_MISSED = 3
        const val MIN_PRESENT_MINUTES = 5
        const val DEFAULT_WINDOW_DAYS = 30L
        const val HIGH_ATTENDANCE = 90.0
        const val HIGH_PERFORMANCE = 65.0
        // ABSENT/LATE plus PRESENT: the parent chose server push + local alert for arrivals too.
        // AP/LP are authorised marks, so they deliberately send no alert (and no paid SMS).
        val NOTIFIABLE = setOf(AttendanceStatus.ABSENT, AttendanceStatus.LATE, AttendanceStatus.PRESENT)
        val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, dd MMM", Locale.US)
    }
}
