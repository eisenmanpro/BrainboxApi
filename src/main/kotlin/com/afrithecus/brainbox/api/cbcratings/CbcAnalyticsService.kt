package com.afrithecus.brainbox.api.cbcratings

import com.afrithecus.brainbox.api.attendance.model.AttendanceStatus
import com.afrithecus.brainbox.api.attendance.repository.AttendanceRecordRepository
import com.afrithecus.brainbox.api.cbcratings.entity.CbcRatingEntity
import com.afrithecus.brainbox.api.cbcratings.repository.CbcRatingRepository
import com.afrithecus.brainbox.api.cbcratings.repository.CbcStrandRepository
import com.afrithecus.brainbox.api.cbcratings.web.CbcClassReportPayload
import com.afrithecus.brainbox.api.cbcratings.web.CbcCurriculumMapPayload
import com.afrithecus.brainbox.api.cbcratings.web.CbcReportCardPayload
import com.afrithecus.brainbox.api.cbcratings.web.CbcStrandInfoPayload
import com.afrithecus.brainbox.api.cbcratings.web.CbcStrandMasteryPayload
import com.afrithecus.brainbox.api.cbcratings.web.CbcStrandRatingPayload
import com.afrithecus.brainbox.api.cbcratings.web.PaperExamResultPayload
import com.afrithecus.brainbox.api.cbcratings.web.StrandAssessmentPayload
import com.afrithecus.brainbox.api.cbcratings.web.StrandMasteryDetailPayload
import com.afrithecus.brainbox.api.cbcratings.web.StudentStrandRatingPayload
import com.afrithecus.brainbox.api.cbcratings.web.SubjectTeacherPerformancePayload
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.classes.TeacherAccessPolicy
import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.feedback.repository.TeacherFeedbackRepository
import com.afrithecus.brainbox.api.identity.GradeAuthority
import com.afrithecus.brainbox.api.identity.LearnerAccess
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.traditional.TraditionalCurriculum
import com.afrithecus.brainbox.api.traditional.TraditionalExamService
import com.afrithecus.brainbox.api.traditional.repository.TraditionalSubjectConfigRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.ZoneOffset
import java.util.UUID

/**
 * Teacher CBC analytics (doc 04 CBC analytics): the curriculum-map catalogue,
 * class and student CBC reports, strand detail and the rating upsert. Ratings
 * are stored per (student, strand, term) so a re-rating corrects the record.
 */
@Service
class CbcAnalyticsService(
    private val strandRepository: CbcStrandRepository,
    private val ratingRepository: CbcRatingRepository,
    private val classRepository: TeacherClassRepository,
    private val membershipRepository: ClassMembershipRepository,
    private val gradeAuthority: GradeAuthority,
    private val accessPolicy: TeacherAccessPolicy,
    private val subjectConfigs: TraditionalSubjectConfigRepository,
    private val userRepository: UserRepository,
    private val feedbackRepository: TeacherFeedbackRepository,
    private val attendanceRepository: AttendanceRecordRepository,
    private val traditionalExamService: TraditionalExamService,
    private val assessmentRollup: CbcAssessmentRollupService,
    private val clock: Clock,
) {

    @Transactional(readOnly = true)
    fun curriculumMap(): CbcCurriculumMapPayload {
        val rows = strandRepository.findAllByOrderBySortOrderAsc()
        // Sub-strands carry a parent id; the payload speaks in codes so a client can
        // nest them without knowing server ids.
        val codeById = rows.associate { it.id to it.code }
        return CbcCurriculumMapPayload(
            strands = rows.map {
                CbcStrandInfoPayload(
                    code = it.code,
                    name = it.name,
                    descriptor = it.descriptor,
                    gradeLevel = it.gradeLevel,
                    subject = it.subject,
                    subjectCode = it.subjectCode,
                    isActive = it.isActive,
                    level = it.level,
                    parentCode = it.parentId?.let(codeById::get),
                )
            },
        )
    }

    @Transactional
    fun inputRating(
        teacher: UserEntity,
        studentIdRaw: String,
        strandCodeRaw: String,
        termRaw: String,
        ratingRaw: String,
        evidence: String?,
        comments: String?,
    ) {
        requireTeacher(teacher)
        val student = userRepository.findById(parseUuid(studentIdRaw, "studentId")).orElse(null)
            ?: throw notFound("Learner not found")
        LearnerAccess.requireFull(student, "CBC ratings")
        requireStudentAccess(teacher, student)
        val strandCode = strandCodeRaw.trim().uppercase()
        val strand = strandRepository.findByCode(strandCode) ?: throw notFound("Strand not found")
        val rating = ratingRaw.trim().uppercase()
        if (rating !in RATINGS) throw invalidArgument("Unknown CBC rating: " + ratingRaw)
        val scope = scopeForStudent(teacher, student)
        if (scope != null && !subjectMatches(scope, strand.subject, strand.subjectCode, student.gradeLevel, student.schoolId)) {
            throw forbidden("You do not teach this subject")
        }
        val term = canonicalTerm(termRaw)
        val entity = ratingRepository.findByStudentIdAndStrandCodeAndTerm(student.id, strandCode, term)
            ?: CbcRatingEntity().apply {
                studentId = student.id
                this.strandCode = strandCode
                this.term = term
            }
        entity.teacherId = teacher.id
        entity.rating = rating
        entity.evidence = evidence?.trim()?.takeIf { it.isNotEmpty() }
        entity.comments = comments?.trim()?.takeIf { it.isNotEmpty() }
        entity.ratedAt = clock.instant()
        ratingRepository.saveAndFlush(entity)
    }

    @Transactional(readOnly = true)
    fun classReport(teacher: UserEntity, classIdRaw: String, termRaw: String): CbcClassReportPayload {
        requireTeacher(teacher)
        val clazz = requireClassAccess(teacher, classIdRaw)
        val term = termRaw.trim().ifEmpty { "TERM_1" }
        // F49/F14: the class roster is memberships plus roster-only (provisioned) learners, so
        // class reports count every learner in the class, not only app-registered accounts.
        val studentIds = rosterIds(clazz)
        val ratings = if (studentIds.isEmpty()) {
            emptyList()
        } else {
            ratingRepository.findAllByStudentIdInAndTermIn(studentIds, termAliases(term))
        }
        val strands = strandRepository.findAllByCodeIn(ratings.map { it.strandCode }.toSet()).associateBy { it.code }
        // A normal teacher's analytics are subject-scoped to the subjects they were assigned
        // in this class. Owners, coordinators and ICT admins keep the whole class.
        val scope = subjectScopeFor(teacher, clazz)
        val visibleRatings = ratings.filter { rating ->
            val strand = strands[rating.strandCode]
            scope == null || subjectMatches(scope, strand?.subject.orEmpty(), strand?.subjectCode, clazz.gradeLevel, clazz.schoolId)
        }
        // Graded homework and tagged exam questions are evidence too. They arrive with
        // their own strand metadata (a tagged sub-strand may not have a rating yet), so
        // the report can move a strand before anybody enters a manual CBC rating.
        val evidence = assessmentRollup.evidence(clazz, canonicalTerm(term))
        val visibleEvidence = evidence.filter { row ->
            scope == null || subjectMatches(scope, row.subject.orEmpty(), row.subjectCode, clazz.gradeLevel, clazz.schoolId)
        }
        val evidenceByStrand = visibleEvidence.groupBy { it.strandCode }
        val ratingsByStrand = visibleRatings.groupBy { it.strandCode }
        val subjectByStrand = linkedMapOf<String, String>()
        val subjectCodeByStrand = linkedMapOf<String, String?>()
        strands.forEach { (code, strand) ->
            subjectByStrand[code] = strand.subject
            subjectCodeByStrand[code] = strand.subjectCode
        }
        visibleEvidence.forEach {
            subjectByStrand.putIfAbsent(it.strandCode, it.subject.orEmpty())
            subjectCodeByStrand.putIfAbsent(it.strandCode, it.subjectCode)
        }
        val mastery = (ratingsByStrand.keys + evidenceByStrand.keys).mapNotNull { code ->
            val rows = ratingsByStrand[code].orEmpty()
            val evidenceRows = evidenceByStrand[code].orEmpty()
            if (rows.isEmpty() && evidenceRows.isEmpty()) return@mapNotNull null
            val name = strands[code]?.name ?: evidenceRows.firstOrNull()?.strandName ?: code
            val perLearner = linkedMapOf<UUID, MutableList<Double>>()
            rows.forEach { perLearner.getOrPut(it.studentId) { mutableListOf() } += ratingScore(it.rating) }
            evidenceRows.forEach { perLearner.getOrPut(it.learnerId) { mutableListOf() } += it.score }
            val learnerAverages = perLearner.mapValues { it.value.average() }
            val scores = rows.map { ratingScore(it.rating) } + evidenceRows.map { it.score }
            val average = scores.average()
            val sources = linkedSetOf<String>()
            if (rows.isNotEmpty()) sources.add("CBC_RATING")
            if (evidenceRows.isNotEmpty()) evidenceRows.map { it.source }.forEach(sources::add)
            CbcStrandMasteryPayload(
                strandCode = code,
                strandName = name,
                classAverage = round2(average),
                studentBreakdown = learnerAverages.mapValues { masteryLevel(it.value) }
                    .entries.associate { it.key.toString() to it.value },
                studentRatings = learnerAverages.mapValues { letterRatingFromScore(it.value) }
                    .entries.associate { it.key.toString() to it.value },
                isWeakStrand = average < WEAK_THRESHOLD,
                recommendation = if (average < WEAK_THRESHOLD) "Reteach and practise " + name else null,
                sources = sources.toList(),
                sampleSize = scores.size,
            )
        }.sortedBy { it.classAverage }
        val overall = if (mastery.isEmpty()) 0.0 else mastery.map { it.classAverage }.average()
        val impact = if (scope == null) {
            // Preserve the class-report shape for owners/coordinators: one subject/teacher row
            // for the class. The strand list itself already carries every learning area.
            listOf(
                SubjectTeacherPerformancePayload(
                    subject = clazz.subject,
                    teacherId = clazz.teacherUserId?.toString() ?: "",
                    teacherName = clazz.teacherUserId?.let { userRepository.findById(it).orElse(null)?.name } ?: "",
                    classAverage = round2(overall),
                    studentCount = studentIds.size,
                    strandScores = mastery.associate { it.strandCode to it.classAverage },
                ),
            )
        } else {
            subjectImpactForScope(teacher, clazz, scope, subjectByStrand, subjectCodeByStrand, mastery, studentIds.size)
        }
        return CbcClassReportPayload(
            classId = clazz.id.toString(),
            className = clazz.name,
            term = term,
            strandMastery = mastery,
            overallClassAverage = round2(overall),
            subjectTeacherPerformance = impact,
            generatedAt = clock.instant().toEpochMilli(),
            studentCount = studentIds.size,
        )
    }

    @Transactional(readOnly = true)
    fun studentReport(teacher: UserEntity, studentIdRaw: String, termRaw: String): CbcReportCardPayload {
        requireTeacher(teacher)
        val student = userRepository.findById(parseUuid(studentIdRaw, "studentId")).orElse(null)
            ?: throw notFound("Learner not found")
        LearnerAccess.requireFull(student, "CBC report cards")
        requireStudentAccess(teacher, student)
        return reportCard(student, termRaw, scopeForStudent(teacher, student))
    }

    /**
     * Report card for a learner/parent viewer as well as staff: a learner sees only
     * their own, a parent only a linked child, and a teacher only a learner they teach
     * (coordinators/ICT/admin may read any).
     */
    @Transactional(readOnly = true)
    fun studentReportForViewer(viewer: UserEntity, studentIdRaw: String, termRaw: String): CbcReportCardPayload {
        val student = userRepository.findById(parseUuid(studentIdRaw, "studentId")).orElse(null)
            ?: throw notFound("Learner not found")
        LearnerAccess.requireFull(student, "CBC report cards")
        requireViewerAccess(viewer, student)
        return reportCard(student, termRaw)
    }

    private fun reportCard(student: UserEntity, termRaw: String, scope: Set<String>? = null): CbcReportCardPayload {
        val term = termRaw.trim().ifEmpty { "TERM_1" }
        val ratings = ratingRepository.findAllByStudentIdAndTermInOrderByStrandCodeAsc(student.id, termAliases(term))
        val strands = strandRepository.findAllByCodeIn(ratings.map { it.strandCode }.toSet()).associateBy { it.code }
        val visibleRatings = ratings.filter { rating ->
            val strand = strands[rating.strandCode]
            scope == null || subjectMatches(scope, strand?.subject.orEmpty(), strand?.subjectCode, student.gradeLevel, student.schoolId)
        }
        val strandRatings = visibleRatings.map {
            CbcStrandRatingPayload(
                strandCode = it.strandCode,
                descriptor = strands[it.strandCode]?.descriptor ?: "",
                rating = it.rating,
                evidenceLink = it.evidence,
                // D1/F6: the printed card shows the learning-area name, never CBC1..7.
                strandName = strands[it.strandCode]?.name,
            )
        }
        val attendance = attendanceRepository.findAllByStudentIdOrderByAttendanceDateDesc(student.id)
        // Same rate rule as analytics: LP counts present; AP/legacy EXCUSED are excluded.
        val countedAttendance = attendance.count {
            it.status != AttendanceStatus.ABSENT_WITH_PERMISSION && it.status != AttendanceStatus.EXCUSED
        }
        val attendancePercentage = if (countedAttendance == 0) {
            0.0
        } else {
            attendance.count {
                it.status == AttendanceStatus.PRESENT ||
                    it.status == AttendanceStatus.LATE ||
                    it.status == AttendanceStatus.LATE_WITH_PERMISSION
            }.toDouble() / countedAttendance * 100.0
        }
        val average = if (visibleRatings.isEmpty()) 0.0 else visibleRatings.map { ratingScore(it.rating) }.average()
        val comments = feedbackRepository.findAllByStudentIdOrderByCreatedAtDesc(student.id)
            .firstOrNull()?.textFeedback.orEmpty()
        // D7/F13: the card's paper-exam block carries exactly one exam - the latest
        // PUBLISHED traditional exam in which this learner has marks (never a cumulative list).
        val paperExam = runCatching { traditionalExamService.latestPublishedPaperExamFor(student.id) }.getOrNull()
        val paperResults = paperExam?.results.orEmpty().map { result ->
            PaperExamResultPayload(
                subject = result.subjectName,
                score = result.rawScore.toDouble(),
                maxScore = result.maxScore.toDouble(),
                percentage = result.percentage,
                grade = result.grade,
                examId = paperExam?.examId.orEmpty(),
                examTitle = paperExam?.examTitle.orEmpty(),
                term = paperExam?.term.orEmpty(),
                year = paperExam?.year ?: 0,
                examDate = paperExam?.examDate.orEmpty(),
            )
        }
        return CbcReportCardPayload(
            studentName = student.name,
            term = term,
            strandRatings = strandRatings,
            teacherComments = comments,
            attendancePercentage = round2(attendancePercentage),
            overallGrade = overallGradeCode(average),
            paperExamResults = paperResults,
            gradeLevel = student.gradeLevel,
            admissionNumber = student.studentAdmissionNumber,
        )
    }

    @Transactional(readOnly = true)
    fun strandDetail(teacher: UserEntity, strandCodeRaw: String, classIdRaw: String): StrandMasteryDetailPayload {
        requireTeacher(teacher)
        val clazz = requireClassAccess(teacher, classIdRaw)
        val strand = strandRepository.findByCode(strandCodeRaw.trim().uppercase())
            ?: throw notFound("Strand not found")
        val scope = subjectScopeFor(teacher, clazz)
        if (scope != null && !subjectMatches(scope, strand.subject, strand.subjectCode, clazz.gradeLevel, clazz.schoolId)) {
            throw forbidden("You do not teach this subject")
        }
        val studentIds = rosterIds(clazz)
        val ratings = if (studentIds.isEmpty()) {
            emptyList()
        } else {
            ratingRepository.findAllByStudentIdInAndStrandCode(studentIds, strand.code)
        }
        val names = userRepository.findAllById(studentIds).associate { it.id to it.name }
        val evidenceRows = assessmentRollup.evidence(clazz, null)
            .filter { it.strandCode.equals(strand.code, ignoreCase = true) }
        val ratedIds = ratings.map { it.studentId }.toSet()
        val derivedRatings = evidenceRows
            .groupBy { it.learnerId }
            .filterKeys { it !in ratedIds }
            .map { (learnerId, rows) ->
                val average = rows.map { it.score }.average()
                StudentStrandRatingPayload(
                    studentId = learnerId.toString(),
                    studentName = names[learnerId] ?: "",
                    rating = letterRatingFromScore(average),
                    lastUpdated = rows.maxOf { it.at }.toEpochMilli(),
                    source = "ASSESSMENT",
                    score = round2(average),
                )
            }
            .sortedBy { it.studentName.lowercase() }
        val assessmentHistory = evidenceRows
            .groupBy { it.source + "|" + it.title }
            .map { (key, rows) ->
                StrandAssessmentPayload(
                    id = key,
                    title = rows.first().title,
                    date = rows.maxOf { it.at }.toEpochMilli(),
                    averageScore = round2(rows.map { it.score }.average()),
                    type = rows.first().source,
                )
            }
            .sortedByDescending { it.date }
        return StrandMasteryDetailPayload(
            strandCode = strand.code,
            strandName = strand.name,
            descriptor = strand.descriptor,
            gradeLevel = strand.gradeLevel,
            classPerformance = ratings.groupingBy { it.rating }.eachCount(),
            studentRatings = ratings.map {
                StudentStrandRatingPayload(
                    studentId = it.studentId.toString(),
                    studentName = names[it.studentId] ?: "",
                    rating = it.rating,
                    lastUpdated = it.ratedAt.toEpochMilli(),
                    source = "CBC_RATING",
                )
            } + derivedRatings,
            assessmentHistory = assessmentHistory,
        )
    }

    // ------------------------------------------------------------ internals

    /** Memberships plus roster-only (provisioned) learners of the class (F49). */
    private fun rosterIds(clazz: com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity): List<UUID> =
        (membershipRepository.findAllByClassId(clazz.id).map { it.studentId } +
            userRepository.findAllByProvisionedClassIdOrderByNameAsc(clazz.id).map { it.id }).distinct()

    private fun requireClassAccess(teacher: UserEntity, classIdRaw: String): com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity {
        val clazz = classRepository.findById(parseUuid(classIdRaw, "classId")).orElse(null)
            ?: throw notFound("Class not found")
        if (gradeAuthority.canReachClass(teacher, clazz)) return clazz
        // Normal teachers reach the classes they teach a subject in, never the whole school.
        if (accessPolicy.canAuthor(teacher.id, clazz.id)) return clazz
        throw forbidden("Not your class")
    }

    private fun requireStudentAccess(teacher: UserEntity, student: UserEntity) {
        // Grade-wide coordination first; teaching access to another grade stays additive.
        if (gradeAuthority.canReachLearner(teacher, student)) return
        val studentClasses = membershipRepository.findAllByStudentId(student.id).map { it.classId }.toSet()
        val provisioned = student.provisionedClassId
        val reachable = (studentClasses + listOfNotNull(provisioned)).any { classId ->
            accessPolicy.canAuthor(teacher.id, classId)
        }
        if (!reachable) throw forbidden("Not your learner")
    }
    private fun requireViewerAccess(viewer: UserEntity, student: UserEntity) {
        when (viewer.role) {
            Role.STUDENT -> if (viewer.id != student.id) throw forbidden("Not your report")
            Role.PARENT -> if (student.parentUserId != viewer.id) throw forbidden("Not your linked child")
            Role.ADMIN -> Unit
            else -> requireStudentAccess(viewer, student)
        }
    }

    /**
     * Null means "all subjects" (owner, coordinator, ICT admin). A normal teacher gets the
     * subject codes assigned to them for the class; an empty set means no visible subject.
     */
    private fun subjectScopeFor(teacher: UserEntity, clazz: com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity): Set<String>? {
        if (gradeAuthority.canReachClass(teacher, clazz)) return null
        return accessPolicy.subjectScope(teacher.id, clazz.id).orEmpty()
    }

    /** Union of subject scopes across the classes a normal teacher shares with this learner. */
    private fun scopeForStudent(teacher: UserEntity, student: UserEntity): Set<String>? {
        if (gradeAuthority.canReachLearner(teacher, student)) return null
        val classIds = membershipRepository.findAllByStudentId(student.id).map { it.classId } +
            listOfNotNull(student.provisionedClassId)
        val scopes = classIds.distinct().flatMap { classId ->
            val clazz = classRepository.findById(classId).orElse(null) ?: return@flatMap emptyList()
            if (!accessPolicy.canAuthor(teacher.id, clazz.id)) return@flatMap emptyList()
            listOf(accessPolicy.subjectScope(teacher.id, clazz.id))
        }
        if (scopes.isEmpty()) return emptySet()
        return scopes.flatten().toSet()
    }

    /**
     * Match a CBC strand's learning area to a teacher's assigned subject code. Assignment
     * rows store curriculum codes (mat, eng, ...), while CBC strands use display names
     * plus a stable `subject_code` (V71). A normalised display name must never hide a
     * matching code, so both identities are tested.
     */
    private fun subjectMatches(
        scope: Set<String>,
        subjectName: String,
        subjectCode: String?,
        gradeLevel: String?,
        schoolId: UUID?,
    ): Boolean {
        if (scope.isEmpty()) return false
        val name = subjectName.trim()
        val code = subjectCode?.trim().orEmpty()
        if (code.isNotEmpty() && scope.any { it.equals(code, ignoreCase = true) }) return true
        if (name.isEmpty()) return false
        if (scope.any { it.equals(name, ignoreCase = true) }) return true
        val aliases = subjectAliases(name)
        val candidates = if (code.isNotEmpty()) aliases + code else aliases
        if (scope.any { assigned -> candidates.any { it.equals(assigned.trim(), ignoreCase = true) } }) return true
        val configured = schoolId?.let {
            subjectConfigs.findAllBySchoolIdAndGradeLevelOrderByOrderIndexAsc(it, gradeLevel.orEmpty())
        }.orEmpty()
        val curriculum = TraditionalCurriculum.subjectsFor(gradeLevel.orEmpty())
        return scope.any { assigned ->
            configured.any { it.subjectId.equals(assigned, true) && it.name.equals(name, true) } ||
                curriculum.any { it.subjectId.equals(assigned, true) && it.name.equals(name, true) }
        }
    }

    /** Codes/aliases accepted for a CBC learning-area label (strands use full labels). */
    private fun subjectAliases(name: String): Set<String> {
        val n = name.lowercase()
        return when {
            n.contains("mathemat") -> setOf("mat", "math", "maths", "mathematics")
            n.contains("english") -> setOf("eng", "english")
            n.contains("kiswahili") || n.contains("swahili") -> setOf("kis", "kiswahili", "swahili")
            n.contains("integrated science") || n == "science" || n.contains("science and technology") ||
                n.contains("science & technology") || n.contains("general science") ->
                setOf("sci", "ints", "intsci", "science", "integrated science", "science and technology")
            n.contains("social studies") -> setOf("soc", "sst", "social studies")
            n.contains("religious") -> setOf("re", "rel", "religious education")
            n.contains("agriculture") -> setOf("agr", "agriculture")
            n.contains("home science") -> setOf("hsc", "home science")
            n.contains("creative arts") -> setOf("cat", "cas", "cra", "creative arts", "creative arts and sports")
            n.contains("physical") -> setOf("phe", "physical and health education")
            n.contains("business") -> setOf("bus", "business studies")
            n.contains("pre-technical") || n.contains("pre technical") -> setOf("prt", "pretech", "pre-technical studies")
            n.contains("environmental") -> setOf("env", "environmental activities")
            n.contains("hygiene") -> setOf("hyg", "hygiene and nutrition")
            n.contains("computer") -> setOf("csc", "computer science")
            n.contains("health education") -> setOf("hed", "health education")
            n.contains("physics") -> setOf("phy", "physics")
            n.contains("chemistry") -> setOf("che", "chem", "chemistry")
            n.contains("biology") -> setOf("bio", "biology")
            n.contains("history") -> setOf("his", "hist", "history")
            n.contains("geography") -> setOf("geo", "geography")
            else -> emptySet()
        }
    }

    /** Display name for an assignment code, using the school's Grade subject config first. */
    private fun subjectNameForCode(code: String, clazz: com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity): String {
        val configured = clazz.schoolId?.let {
            subjectConfigs.findAllBySchoolIdAndGradeLevelOrderByOrderIndexAsc(it, clazz.gradeLevel)
        }.orEmpty()
        return configured.firstOrNull { it.subjectId.equals(code, true) }?.name
            ?: TraditionalCurriculum.subjectsFor(clazz.gradeLevel)
                .firstOrNull { it.subjectId.equals(code, true) }?.name
            ?: code
    }

    private fun subjectImpactForScope(
        teacher: UserEntity,
        clazz: com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity,
        scope: Set<String>,
        subjectByStrand: Map<String, String>,
        subjectCodeByStrand: Map<String, String?>,
        mastery: List<CbcStrandMasteryPayload>,
        learnerCount: Int,
    ): List<SubjectTeacherPerformancePayload> {
        val labels = scope.associateWith { subjectNameForCode(it, clazz) }
        return labels.entries
            .groupBy { it.value }
            .map { (label, entries) ->
                val codes = entries.map { it.key }.toSet()
                val subjectStrands = mastery.filter { strand ->
                    subjectMatches(
                        codes,
                        subjectByStrand[strand.strandCode].orEmpty(),
                        subjectCodeByStrand[strand.strandCode],
                        clazz.gradeLevel,
                        clazz.schoolId,
                    )
                }
                val average = if (subjectStrands.isEmpty()) 0.0 else subjectStrands.map { it.classAverage }.average()
                SubjectTeacherPerformancePayload(
                    subject = label,
                    teacherId = teacher.id.toString(),
                    teacherName = teacher.name,
                    classAverage = round2(average),
                    studentCount = learnerCount,
                    strandScores = subjectStrands.associate { it.strandCode to it.classAverage },
                )
            }
            .sortedBy { it.subject.lowercase() }
    }

    /** Human and legacy term labels for one academic term (TERM_2 <-> Term 2 <year>). */
    private fun termAliases(raw: String): Set<String> {
        val requested = raw.trim().ifEmpty { "TERM_1" }
        val out = linkedSetOf<String>()
        out += requested
        val year = clock.instant().atZone(ZoneOffset.UTC).year
        val human = Regex("(?i)^term\\s*(\\d)(?:\\s+(\\d{4}))?$").find(requested)
        if (human != null) {
            val number = human.groupValues[1]
            val requestedYear = human.groupValues.getOrNull(2)?.toIntOrNull()
            // The rating table stores TERM_n without a year. Only a year-less label or the
            // current academic year may alias the legacy key; "Term 2 2025" must not read
            // this year's TERM_2 rows.
            if (requestedYear == null || requestedYear == year) {
                out += "TERM_" + number
                out += "Term " + number + " " + year
            }
        }
        val legacy = Regex("(?i)^TERM_(\\d)$").find(requested)
        if (legacy != null) {
            val number = legacy.groupValues[1]
            out += "Term " + number + " " + year
            out += "Term " + number
        }
        return out
    }

    private fun canonicalTerm(raw: String): String {
        val requested = raw.trim().ifEmpty { "TERM_1" }
        // Evidence tables (homework/exams) only store TERM_n, so a human label with a
        // year must still select that term. Ratings remain year-aware through termAliases.
        val human = Regex("(?i)^term\\s*(\\d)(?:\\s+\\d{4})?$").find(requested)
        if (human != null) return "TERM_" + human.groupValues[1]
        return requested.uppercase().takeIf { Regex("^TERM_[123]$").matches(it) } ?: requested
    }

    private fun ratingScore(rating: String): Double = when (rating.uppercase()) {
        "EXCEEDING" -> 90.0
        "MEETING" -> 70.0
        "APPROACHING" -> 50.0
        else -> 30.0
    }

    /** Report-vocabulary letter for a stored rating (F50): ME and AE stay distinguishable. */
    private fun letterRatingFromScore(score: Double): String = when {
        score >= 90 -> "EE"
        score >= 70 -> "ME"
        score >= 50 -> "AE"
        else -> "BE"
    }

    private fun masteryLevel(score: Double): String = when {
        score >= 90 -> "MASTER"
        score >= 75 -> "ADVANCED"
        score >= 50 -> "PROFICIENT"
        score >= 25 -> "DEVELOPING"
        else -> "NOVICE"
    }

    private fun overallGradeCode(average: Double): String = when {
        average >= 80 -> "EE"
        average >= 60 -> "ME"
        average >= 40 -> "AE"
        else -> "BE"
    }

    private fun round2(value: Double): Double = Math.round(value * 100.0) / 100.0

    private fun parseUuid(raw: String, field: String): UUID =
        runCatching { UUID.fromString(raw.trim()) }.getOrNull()
            ?: throw invalidArgument(field + " is not a valid identifier")

    private fun requireTeacher(user: UserEntity) {
        if (user.role != Role.TEACHER) throw forbidden("Teacher access only")
    }

    private fun forbidden(message: String) = ApiException(ApiErrorCode.FORBIDDEN, message)

    private companion object {
        const val WEAK_THRESHOLD = 50.0
        val RATINGS = setOf("EXCEEDING", "MEETING", "APPROACHING", "BELOW")
    }
}
