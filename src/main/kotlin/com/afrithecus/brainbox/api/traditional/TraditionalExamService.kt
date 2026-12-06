package com.afrithecus.brainbox.api.traditional

import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.TeacherAccessPolicy
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.common.error.conflict
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.domain.GradeNormalizer
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.identity.GradeAuthority
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubRole
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.learning.CbcStrandResolver
import com.afrithecus.brainbox.api.learning.StrandRef
import com.afrithecus.brainbox.api.learning.StrandTaxonomy
import com.afrithecus.brainbox.api.notification.NotificationService
import com.afrithecus.brainbox.api.notification.model.NotificationPriority
import com.afrithecus.brainbox.api.notification.model.NotificationType
import com.afrithecus.brainbox.api.notification.model.NotificationUrgency
import com.afrithecus.brainbox.api.traditional.entity.TraditionalCaptureLockEntity
import com.afrithecus.brainbox.api.traditional.entity.TraditionalConfirmationEntity
import com.afrithecus.brainbox.api.traditional.entity.TraditionalEditPermissionEntity
import com.afrithecus.brainbox.api.traditional.entity.TraditionalEditRequestEntity
import com.afrithecus.brainbox.api.traditional.entity.TraditionalExamEntity
import com.afrithecus.brainbox.api.traditional.entity.TraditionalExamSubjectEntity
import com.afrithecus.brainbox.api.traditional.entity.TraditionalMarkEntity
import com.afrithecus.brainbox.api.traditional.entity.TraditionalPublishedEditEntity
import com.afrithecus.brainbox.api.traditional.entity.TraditionalSubjectConfigEntity
import com.afrithecus.brainbox.api.traditional.model.ExamTerm
import com.afrithecus.brainbox.api.traditional.model.TraditionalEditStatus
import com.afrithecus.brainbox.api.traditional.model.TraditionalExamStatus
import com.afrithecus.brainbox.api.traditional.model.TraditionalOmitPolicy
import com.afrithecus.brainbox.api.traditional.model.TraditionalSubjectType
import com.afrithecus.brainbox.api.traditional.model.displayName
import com.afrithecus.brainbox.api.traditional.repository.TraditionalConfirmationRepository
import com.afrithecus.brainbox.api.traditional.repository.TraditionalCaptureLockRepository
import com.afrithecus.brainbox.api.traditional.repository.TraditionalEditPermissionRepository
import com.afrithecus.brainbox.api.traditional.repository.TraditionalEditRequestRepository
import com.afrithecus.brainbox.api.traditional.repository.TraditionalExamRepository
import com.afrithecus.brainbox.api.traditional.repository.TraditionalExamSubjectRepository
import com.afrithecus.brainbox.api.traditional.repository.TraditionalMarkRepository
import com.afrithecus.brainbox.api.traditional.repository.TraditionalPublishedEditRepository
import com.afrithecus.brainbox.api.traditional.repository.TraditionalSubjectConfigRepository
import com.afrithecus.brainbox.api.traditional.web.CaptureStudentDto
import com.afrithecus.brainbox.api.traditional.web.CaptureStudentStatus
import com.afrithecus.brainbox.api.traditional.web.BindCaptureClassRequest
import com.afrithecus.brainbox.api.traditional.web.ClassSubmissionDto
import com.afrithecus.brainbox.api.traditional.web.CaptureSummaryDto
import com.afrithecus.brainbox.api.traditional.web.ClassCaptureSummaryDto
import com.afrithecus.brainbox.api.traditional.web.ClassGradeAnalysisDto
import com.afrithecus.brainbox.api.traditional.web.CreateTraditionalExamRequest
import com.afrithecus.brainbox.api.traditional.web.EditPermissionDto
import com.afrithecus.brainbox.api.traditional.web.EditRequestDto
import com.afrithecus.brainbox.api.traditional.web.BatchEditRequestDto
import com.afrithecus.brainbox.api.traditional.web.ExamConfirmationStatusDto
import com.afrithecus.brainbox.api.traditional.web.GradeCheckSummaryDto
import com.afrithecus.brainbox.api.traditional.web.GradingBandDto
import com.afrithecus.brainbox.api.traditional.web.GradingConfigDefaults
import com.afrithecus.brainbox.api.traditional.web.GradingConfigDto
import com.afrithecus.brainbox.api.traditional.web.MarkEntryDto
import com.afrithecus.brainbox.api.traditional.web.OverallGradingBandDto
import com.afrithecus.brainbox.api.traditional.web.PaperExamSnapshotDto
import com.afrithecus.brainbox.api.traditional.web.PreFinalCheckSummaryDto
import com.afrithecus.brainbox.api.traditional.web.StudentDto
import com.afrithecus.brainbox.api.traditional.web.StudentGradeRowDto
import com.afrithecus.brainbox.api.traditional.web.StudentStrandDto
import com.afrithecus.brainbox.api.traditional.web.StudentStrandMasteryDto
import com.afrithecus.brainbox.api.traditional.web.SubjectComponentDto
import com.afrithecus.brainbox.api.traditional.web.SubjectComponentResultDto
import com.afrithecus.brainbox.api.traditional.web.SubjectConfigDto
import com.afrithecus.brainbox.api.traditional.web.SubjectTeacherContributionDto
import com.afrithecus.brainbox.api.traditional.web.SubmissionSummaryDto
import com.afrithecus.brainbox.api.traditional.web.TopPerformerDto
import com.afrithecus.brainbox.api.traditional.web.StrugglingStudentDto
import com.afrithecus.brainbox.api.traditional.web.TraditionalExamAnalyticsDto
import com.afrithecus.brainbox.api.traditional.web.TraditionalStrandMasteryDto
import com.afrithecus.brainbox.api.traditional.web.TraditionalCoordinatorSummaryDto
import com.afrithecus.brainbox.api.traditional.web.TraditionalExamDto
import com.afrithecus.brainbox.api.traditional.web.TraditionalGradeAnalysisDto
import com.afrithecus.brainbox.api.traditional.web.TraditionalMarkDto
import com.afrithecus.brainbox.api.traditional.web.TraditionalStudentReportDto
import com.afrithecus.brainbox.api.traditional.web.TraditionalClassDto
import com.afrithecus.brainbox.api.traditional.web.TraditionalSubjectResultDto
import com.afrithecus.brainbox.api.traditional.web.UpdateTraditionalExamRequest
import com.afrithecus.brainbox.api.traditional.web.ValidateAccessRequest
import com.afrithecus.brainbox.api.traditional.web.ValidateAccessResponse
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Traditional (paper) exam engine and student-report pipeline (docs 10/13 and
 * docs/ongoing/api_student_reports_changes.md). The Android models are the
 * source of truth for every payload shape.
 *
 * Access model (api_student_reports_changes.md §1/§4): reading results is not
 * role-gated — a student reads their own, a linked parent their child — and the
 * data gate is publication. Ownership is still enforced.
 */
@Service
class TraditionalExamService(
    private val examRepository: TraditionalExamRepository,
    private val subjectRepository: TraditionalExamSubjectRepository,
    private val markRepository: TraditionalMarkRepository,
    private val subjectConfigRepository: TraditionalSubjectConfigRepository,
    private val gradingConfigService: TraditionalGradingConfigService,
    private val strandResolver: CbcStrandResolver,
    private val confirmationRepository: TraditionalConfirmationRepository,
    private val captureLockRepository: TraditionalCaptureLockRepository,
    private val editRequestRepository: TraditionalEditRequestRepository,
    private val editPermissionRepository: TraditionalEditPermissionRepository,
    private val publishedEditRepository: TraditionalPublishedEditRepository,
    private val userRepository: UserRepository,
    private val schoolRepository: SchoolRepository,
    private val classMembershipRepository: ClassMembershipRepository,
    private val gradeAuthority: GradeAuthority,
    private val teacherAccessPolicy: TeacherAccessPolicy,
    private val teacherClassRepository: TeacherClassRepository,
    private val notificationService: NotificationService,
    private val mapper: ObjectMapper,
    private val clock: Clock,
) {

    // ---------------------------------------------------------------- exams

    @Transactional(readOnly = true)
    fun listExams(current: CurrentUser, grade: String?): List<TraditionalExamDto> {
        val user = user(current)
        val exams = when (current.role) {
            // D12/A18: a learner (and their parent) sees every published exam they have
            // marks for, across terms/years and previous grades - no current-grade filter.
            Role.STUDENT -> publishedForLearner(user)
            Role.PARENT -> primaryChild(current)?.let(::publishedForLearner).orEmpty()
            else -> {
                val all = examsForStaff(user)
                if (grade.isNullOrBlank()) all else all.filter { it.gradeLevel.equals(grade, ignoreCase = true) }
            }
        }
        return exams.sortedByDescending { it.createdAt }.map { examDto(it, current) }
    }

    @Transactional(readOnly = true)
    fun getExam(current: CurrentUser, examIdRaw: String): TraditionalExamDto {
        val exam = exam(current, examIdRaw)
        if (!visibleTo(current, exam)) throw notFound("Exam not found")
        if ((current.role == Role.STUDENT || current.role == Role.PARENT) && exam.status != TraditionalExamStatus.PUBLISHED) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Results are not published yet")
        }
        // The detail read is what pre-fills the session editor and feeds the report renderer,
        // so a legacy exam without a snapshot reports its effective (live) bands here.
        return examDto(exam, current, sessionGrading(exam))
    }

    @Transactional
    fun createExam(current: CurrentUser, request: CreateTraditionalExamRequest): TraditionalExamDto {
        // A capture session is a coordinator's scheduling decision, for their own grade.
        // Class teachers receive it and enter marks; they do not create sessions.
        val canonicalGradeLevel = canonicalGrade(request.gradeLevel)
        requireCoordinatorForGrade(current, canonicalGradeLevel)
        val user = user(current)
        // Findings EXAM SESSION: only the grade coordinator creates a capture session.
        if (!gradeAuthority.isCoordinator(user)) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Only the grade coordinator can create a capture session")
        }
        validateSubjects(request.subjects)
        // D18/decision 20: the bands are decided with the capture session. An explicit list is
        // validated and written back as the grade's last-used config; absent, the last-used
        // config (else the platform defaults) is resolved. Either way the resolved list is
        // snapshotted on the exam so a later grade-setting change cannot re-band this exam.
        val grading = gradingConfigService.resolveSessionConfig(
            gradeLevel = canonicalGradeLevel,
            schoolId = user.schoolId,
            requested = request.grading,
        )
        // CREATE_EXAM replays from the client outbox: storing the client id makes
        // the call idempotent and keeps the exam addressable under the id the
        // device stores locally.
        val clientExamId = request.examId?.trim()?.takeIf { it.isNotBlank() && parseUuidOrNull(it) == null }
        if (clientExamId != null) {
            examRepository.findBySchoolIdAndClientExamId(user.schoolId, clientExamId)?.let { existing ->
                // An outbox replay may follow a first attempt whose broadcast failed. The
                // exam row is already idempotent; retry the one side effect it has not recorded.
                if (existing.broadcastAt == null) {
                    broadcastSession(existing, user)
                    existing.broadcastAt = clock.instant()
                    examRepository.save(existing)
                }
                return examDto(existing, current)
            }
        }
        val exam = TraditionalExamEntity().apply {
            title = request.title.trim()
            term = request.term
            gradeLevel = canonicalGradeLevel
            year = request.year
            status = TraditionalExamStatus.PENDING
            maxScore = request.maxScore
            autoGenerated = request.autoGenerated
            omitPolicy = request.omitPolicy
            sessionRemarks = (request.remarks ?: request.sessionRemarks)?.trim()?.takeIf { it.isNotBlank() }
                ?: ("Capture scores for " + request.title.trim() + ".")
            schoolId = user.schoolId
            createdBy = user.id
            this.clientExamId = clientExamId
            gradingSnapshot = gradingConfigService.snapshot(grading)
        }
        examRepository.save(exam)
        saveSubjects(exam.id, request.subjects)
        broadcastSession(exam, user)
        exam.broadcastAt = clock.instant()
        examRepository.save(exam)
        return examDto(exam, current)
    }

    /** Coordinator re-edits a saved capture session before it is finalized. */
    @Transactional
    fun updateExam(
        current: CurrentUser,
        examIdRaw: String,
        request: UpdateTraditionalExamRequest,
    ): TraditionalExamDto {
        val exam = exam(current, examIdRaw)
        requireCoordinatorForExam(current, exam)
        if (exam.status == TraditionalExamStatus.FINALIZED || exam.status == TraditionalExamStatus.PUBLISHED) {
            throw conflict("A finalized exam can no longer be edited")
        }
        request.title?.trim()?.takeIf { it.isNotBlank() }?.let { exam.title = it }
        request.remarks?.let {
            exam.sessionRemarks = it.trim().takeIf { remark -> remark.isNotBlank() }
                ?: ("Capture scores for " + exam.title + ".")
        }
        request.omitPolicy?.let { exam.omitPolicy = it }
        // D18: an explicit band list edits the session snapshot and updates the last-used config;
        // omitting it keeps the bands the session was created with.
        request.grading?.let { requested ->
            exam.gradingSnapshot = gradingConfigService.snapshot(
                gradingConfigService.resolveSessionConfig(exam.gradeLevel, exam.schoolId, requested),
            )
        }
        examRepository.save(exam)
        return examDto(exam, current)
    }

    @Transactional
    fun generateExams(
        current: CurrentUser,
        grade: String,
        term: ExamTerm,
        year: Int,
        subjects: List<SubjectConfigDto>,
    ): List<TraditionalExamDto> {
        // The client materialises its own term exams (and their deterministic
        // TRAD_ ids) before it reaches the network; this call only mirrors them
        // server-side so marks, confirmations and analytics can follow. Any staff
        // writer may trigger the idempotent mirror.
        requireStaffWriter(current)
        require(grade.isNotBlank()) { "grade is required" }
        val canonicalGrade = canonicalGrade(grade)
        val user = user(current)
        if (!gradeAuthority.isCoordinator(user)) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Only the grade coordinator can generate capture sessions")
        }
        // The mirrored sessions are capture sessions too: snapshot the resolved bands (D18).
        val grading = gradingConfigService.resolveSessionConfig(canonicalGrade, user.schoolId, null)
        // The idempotent mirror is staff-wide, but a coordinator only mirrors their own grade.
        if (gradeAuthority.isCoordinator(user) && !gradeAuthority.overseesGrade(user, canonicalGrade)) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "You can only generate exams for your grade")
        }
        validateSubjects(subjects)
        val termNumber = term.ordinal + 1
        val sanitizedGrade = canonicalGrade.filter { it.isLetterOrDigit() }
        val sessions = listOf(
            "OPENER" to "Opener Term",
            "MID" to "Mid Term",
            "END" to "End Term",
        )
        return sessions.map { (suffix, label) ->
            val clientExamId = "TRAD_" + sanitizedGrade + "_" + suffix + "_" + year + "_T" + termNumber
            val existing = examRepository.findBySchoolIdAndClientExamId(user.schoolId, clientExamId)
            if (existing != null) {
                examDto(existing, current)
            } else {
                val created = TraditionalExamEntity().apply {
                    title = label + " " + termNumber + " " + year + " - " + grade
                    this.term = term
                    gradeLevel = grade
                    this.year = year
                    status = TraditionalExamStatus.PENDING
                    autoGenerated = true
                    sessionRemarks = "Capture scores for " + title + "."
                    schoolId = user.schoolId
                    createdBy = user.id
                    this.clientExamId = clientExamId
                    gradingSnapshot = gradingConfigService.snapshot(grading)
                }
                examRepository.save(created)
                saveSubjects(created.id, subjects)
                examDto(created, current)
            }
        }
    }

    @Transactional
    fun updateStatus(current: CurrentUser, examIdRaw: String, statusRaw: String): TraditionalExamDto {
        val exam = exam(current, examIdRaw)
        requireCoordinatorForExam(current, exam)
        val target = enumOr(TraditionalExamStatus.entries, statusRaw, "exam status")
        // The lifecycle moves one guarded step at a time (spec 10 section 1.1). Terminal
        // steps route through their own method so the confirmation/finalization
        // preconditions cannot be skipped by a single status write, and every replay of
        // an already-applied step is an idempotent no-op for the offline outbox.
        return when (target) {
            TraditionalExamStatus.PUBLISHED -> publish(current, examIdRaw, current.userId.toString())
            TraditionalExamStatus.FINALIZED -> finalize(current, examIdRaw, current.userId.toString(), null)
            TraditionalExamStatus.PRE_FINAL -> advanceToPreFinal(current, examIdRaw)
            TraditionalExamStatus.CONFIRMED -> {
                if (orderAtLeast(exam, TraditionalExamStatus.CONFIRMED)) return examDto(exam, current)
                if (exam.status != TraditionalExamStatus.IN_PROGRESS) {
                    throw conflict("Exam must be IN_PROGRESS before it can be CONFIRMED")
                }
                val allSubmitted = allClassesSubmitted(exam)
                if (!allSubmitted) {
                    throw conflict("All classes must submit before the exam is CONFIRMED")
                }
                exam.status = target
                examRepository.save(exam)
                examDto(exam, current)
            }
            TraditionalExamStatus.IN_PROGRESS -> {
                if (exam.status == TraditionalExamStatus.IN_PROGRESS) return examDto(exam, current)
                if (exam.status != TraditionalExamStatus.PENDING) {
                    throw conflict("Only a PENDING exam can be opened for marking")
                }
                exam.status = target
                examRepository.save(exam)
                examDto(exam, current)
            }
            TraditionalExamStatus.PENDING -> throw conflict("Cannot move exam backwards to PENDING")
        }
    }

    @Transactional(readOnly = true)
    fun confirmationStatus(current: CurrentUser, examIdRaw: String): ExamConfirmationStatusDto {
        requireStaffWriter(current)
        val exam = exam(current, examIdRaw)
        val tally = confirmationTally(exam)
        val names = userRepository.findAllById(tally.pending.mapNotNull { parseUuidOrNull(it) })
            .associate { it.id.toString() to it.name }
        return ExamConfirmationStatusDto(
            examId = publicExamId(exam),
            totalTeachers = tally.total,
            confirmedCount = tally.confirmed,
            pendingTeachers = tally.pending,
            pendingTeacherNames = tally.pending.map { names[it] ?: "Teacher" },
        )
    }

    @Transactional(readOnly = true)
    fun preFinalChecks(current: CurrentUser, examIdRaw: String): PreFinalCheckSummaryDto {
        requireStaffWriter(current)
        val exam = exam(current, examIdRaw)
        val subjects = subjectRepository.findAllByExamIdOrderByOrderIndexAsc(exam.id)
        val marks = markRepository.findAllByExamId(exam.id)
        val byStudent = marks.groupBy { it.studentId }
        val students = studentsForExam(exam)
        val checks = linkedMapOf<String, GradeCheckSummaryDto>()
        for (student in students) {
            val key = student.gradeLevel ?: exam.gradeLevel
            val row = checks[key] ?: GradeCheckSummaryDto(key, 0, 0, 0, 0)
            val recorded = byStudent[student.id]?.map { it.subjectId }?.toSet() ?: emptySet()
            val expected = subjects.map { it.subjectId }
            val complete = expected.isNotEmpty() && expected.all { it in recorded }
            val missing = recorded.intersect(expected.toSet()).isEmpty()
            checks[key] = row.copy(
                totalStudents = row.totalStudents + 1,
                completeStudents = row.completeStudents + if (complete) 1 else 0,
                partialStudents = row.partialStudents + if (!complete && !missing) 1 else 0,
                missingStudents = row.missingStudents + if (missing) 1 else 0,
            )
        }
        return PreFinalCheckSummaryDto(checks.values.toList())
    }

    /**
     * The capture summary a class teacher sees after submitting and the coordinator
     * sees before finalizing. Deliberately returns identities and counts, not every
     * learner's marks (the brief's "client does not query all scores" rule).
     */
    @Transactional(readOnly = true)
    fun captureSummary(current: CurrentUser, examIdRaw: String): CaptureSummaryDto {
        requireStaffReader(current)
        val exam = exam(current, examIdRaw)
        val expectedSubjects = subjectRepository.findAllByExamIdOrderByOrderIndexAsc(exam.id).map { it.subjectId }
        val marksByStudent = markRepository.findAllByExamId(exam.id).groupBy { it.studentId }
        val students = studentsForExam(exam)
        // F25: class teachers come from the class rows, batch-loaded once.
        val teacherNames = classTeacherNames(exam)
        val classes = students.groupBy { classTagOf(it, exam) }.toSortedMap().map { (classTag, classStudents) ->
            val rows = classStudents.map { student ->
                val recorded = marksByStudent[student.id].orEmpty()
                    .map { it.subjectId }
                    .filter { it in expectedSubjects }
                    .distinct()
                val status = when {
                    expectedSubjects.isNotEmpty() && recorded.size >= expectedSubjects.size -> CaptureStudentStatus.COMPLETE
                    recorded.isEmpty() -> CaptureStudentStatus.NONE
                    else -> CaptureStudentStatus.PARTIAL
                }
                CaptureStudentDto(
                    studentId = student.id.toString(),
                    name = student.name,
                    admissionNumber = student.studentAdmissionNumber.orEmpty(),
                    classTag = classTag,
                    status = status,
                    recordedSubjects = recorded.size,
                    expectedSubjects = expectedSubjects.size,
                )
            }
            ClassCaptureSummaryDto(
                classTag = classTag,
                teacherName = teacherNames[TraditionalSubjectTeacherAttribution.normalizeKey(classTag)].orEmpty(),
                totalStudents = rows.size,
                completeStudents = rows.count { it.status == CaptureStudentStatus.COMPLETE },
                partialStudents = rows.count { it.status == CaptureStudentStatus.PARTIAL },
                missingStudents = rows.count { it.status == CaptureStudentStatus.NONE },
                students = rows,
            )
        }
        // Own-class scoping (findings "EXAM SESSION"): a class teacher who is neither a
        // coordinator nor school-wide staff only ever sees their own class in the capture
        // summary. Coordinators and ICT/platform admins keep the whole grade.
        val operator = user(current)
        val ownTags = if (current.role == Role.TEACHER) ownClassTags(operator.id) else emptySet()
        // A class teacher may be capturing another class in the grade (the normal
        // cross-class rule). Scope the summary to the class they are actually bound to,
        // not to the class they own, or the card counts the wrong register.
        val captureTag = if (current.role == Role.TEACHER) {
            captureLockRepository.findByExamIdAndTeacherId(exam.id, current.userId)
                ?.takeIf { !it.archived }?.classTag?.takeIf { it.isNotBlank() }
        } else null
        val scopedTags = captureTag?.let { setOf(it) } ?: ownTags
        val ownClassOnly = current.role == Role.TEACHER && scopedTags.isNotEmpty() &&
            !gradeAuthority.isSchoolWide(operator) && !gradeAuthority.isCoordinator(operator)
        val visibleClasses = if (ownClassOnly) classes.filter { it.classTag in scopedTags } else classes
        val complete = visibleClasses.sumOf { it.completeStudents }
        val partial = visibleClasses.sumOf { it.partialStudents }
        val missing = visibleClasses.sumOf { it.missingStudents }
        val sessionComplete = classes.sumOf { it.completeStudents }
        val sessionPartial = classes.sumOf { it.partialStudents }
        val sessionMissing = classes.sumOf { it.missingStudents }
        val myConfirmed = confirmationRepository.findAllByExamId(exam.id)
            .any { it.teacherId == current.userId && it.confirmedAt != null }
        return CaptureSummaryDto(
            examId = publicExamId(exam),
            title = exam.title,
            gradeLevel = exam.gradeLevel,
            term = exam.term,
            year = exam.year,
            sessionRemarks = exam.sessionRemarks,
            totalStudents = complete + partial + missing,
            studentsWithMarks = complete + partial,
            studentsWithEmptyFields = partial,
            studentsWithNoScores = missing,
            myConfirmed = myConfirmed,
            sessionTotalStudents = sessionComplete + sessionPartial + sessionMissing,
            sessionStudentsWithMarks = sessionComplete + sessionPartial,
            sessionStudentsWithEmptyFields = sessionPartial,
            sessionStudentsWithNoScores = sessionMissing,
            ownClassOnly = ownClassOnly,
            boundClassTag = captureTag,
            classes = visibleClasses,
        )
    }

    @Transactional(readOnly = true)
    fun validateAccess(
        current: CurrentUser,
        examIdRaw: String,
        request: ValidateAccessRequest?,
    ): ValidateAccessResponse {
        requireStaffReader(current)
        val exam = exam(current, examIdRaw)
        val target = request?.grade?.takeIf { it.isNotBlank() }
        if (isOwnClass(current, target, exam.gradeLevel) && !canCaptureOwnClass(current)) {
            return ValidateAccessResponse(
                allowed = false,
                unverified = false,
                reason = "A teacher cannot capture marks for their own class",
            )
        }
        return ValidateAccessResponse(allowed = true)
    }

    @Transactional
    fun advanceToPreFinal(
        current: CurrentUser,
        examIdRaw: String,
        override: Boolean = false,
        reason: String? = null,
    ): TraditionalExamDto {
        val exam = exam(current, examIdRaw)
        requireCoordinatorForExam(current, exam)
        // Idempotent for the offline outbox: re-sending an applied transition is a no-op.
        if (TraditionalExamStatus.entries.indexOf(exam.status) >= TraditionalExamStatus.entries.indexOf(TraditionalExamStatus.PRE_FINAL)) {
            return examDto(exam, current)
        }
        if (exam.status != TraditionalExamStatus.CONFIRMED && !(override && exam.status == TraditionalExamStatus.IN_PROGRESS)) {
            throw conflict("Exam must be CONFIRMED to advance to PRE_FINAL")
        }
        val frozenTags = frozenClassTags(exam)
        if (frozenTags.isNotEmpty()) {
            throw conflict("Exam is frozen until " + frozenTags.joinToString(", ") + " resubmits")
        }
        val rows = confirmationRepository.findAllByExamId(exam.id)
        val boundTeachers = boundTeachersByClass(exam)
        val (submittedClasses, totalClasses) = classSubmissionCounts(exam, boundTeachers, rows)
        val allSubmitted = totalClasses == 0 || (submittedClasses >= totalClasses && rows.isNotEmpty() && rows.none { it.confirmedAt == null })
        if (!allSubmitted) {
            if (!override) {
                throw conflict("All classes must submit before PRE_FINAL")
            }
            val overrideReason = reason?.trim().orEmpty()
            if (overrideReason.length < 10) throw invalidArgument("An override reason of at least 10 characters is required")
            val classes = teacherClassesForExam(exam)
            val outstanding = classes
                .filter { cls ->
                    classSubmissionAt(exam, rows, cls, classes.size, boundTeachers[cls.id].orEmpty()) == null
                }
                .map { it.name }
            exam.overrideBy = current.userId
            exam.overrideReason = overrideReason
            exam.overrideAt = clock.instant()
            exam.overrideOutstandingClassTags = mapper.writeValueAsString(outstanding)
        }
        exam.status = TraditionalExamStatus.PRE_FINAL
        examRepository.save(exam)
        return examDto(exam, current)
    }

    @Transactional(readOnly = true)
    fun submissions(current: CurrentUser, examIdRaw: String): SubmissionSummaryDto {
        requireStaffReader(current)
        val exam = exam(current, examIdRaw)
        requireCoordinatorForExam(current, exam)
        return SubmissionSummaryDto(submissionRows(exam))
    }

    /** One row per class in the exam grade: submitted state, teacher and scored-learner count. */
    private fun submissionRows(exam: TraditionalExamEntity): List<ClassSubmissionDto> {
        val classes = teacherClassesForExam(exam)
        if (classes.isEmpty()) return emptyList()
        val locks = captureLockRepository.findAllByExamId(exam.id).associateBy { it.classId }
        val boundTeachers = locks.values.filter { !it.archived }
            .groupBy({ it.classId }, { it.teacherId })
            .mapValues { it.value.toSet() }
        val marksByStudent = markRepository.findAllByExamId(exam.id).groupBy { it.studentId }
        val confirmations = confirmationRepository.findAllByExamId(exam.id)
        val teachers = userRepository.findAllById(classes.mapNotNull { it.teacherUserId }.distinct()).associateBy { it.id }
        val students = studentsForExam(exam)
        return classes.map { cls ->
            val lock = locks[cls.id]
            // Roster-only learners are tagged by provisionedClassId, not a membership row.
            // Use the same classTagOf scope as the capture summary so a saved score is never
            // hidden from the coordinator's submissions counter and finalisation guard.
            val scored = students.count { student ->
                classTagOf(student, exam).equals(cls.name, ignoreCase = true) && marksByStudent[student.id]?.isNotEmpty() == true
            }
            // A class register may be submitted by its own teacher, the teacher bound to
            // it for this session, a coordinator or an ICT admin; confirmations therefore
            // carry the class tag, not only the class teacher's id. The teacher-id
            // fallback is legacy-only and safe only when the exam has one class.
            val submittedAt = classSubmissionAt(
                exam,
                confirmations,
                cls,
                classes.size,
                boundTeachers[cls.id].orEmpty(),
            )
            ClassSubmissionDto(
                classTag = cls.name,
                teacherId = cls.teacherUserId?.toString(),
                teacherName = teachers[cls.teacherUserId]?.name,
                submitted = submittedAt != null,
                submittedAt = submittedAt?.toEpochMilli(),
                studentsWithMarks = scored,
                archived = lock?.archived == true,
            )
        }
    }

    @Transactional
    fun finalize(
        current: CurrentUser,
        examIdRaw: String,
        coordinatorId: String?,
        remarks: String?,
        omitPolicy: TraditionalOmitPolicy? = null,
        includedClassTags: List<String>? = null,
        auditWindowMinutes: Int? = null,
        disregardAcknowledged: Boolean = false,
    ): TraditionalExamDto {
        val exam = exam(current, examIdRaw)
        requireCoordinatorForExam(current, exam)
        // Idempotent for the offline outbox: re-sending an applied finalize is a no-op.
        if (TraditionalExamStatus.entries.indexOf(exam.status) >= TraditionalExamStatus.entries.indexOf(TraditionalExamStatus.FINALIZED)) {
            return examDto(exam, current)
        }
        if (exam.status != TraditionalExamStatus.CONFIRMED && exam.status != TraditionalExamStatus.PRE_FINAL) {
            throw conflict("Exam must be CONFIRMED or PRE_FINAL to finalize")
        }
        val rows = confirmationRepository.findAllByExamId(exam.id)
        if (rows.isNotEmpty() && rows.any { it.confirmedAt == null }) throw conflict("Teachers are still pending confirmation")

        // Owner guard: only submitted classes may be included; an included class needs at
        // least one scored learner, and ignoring a class with >=10 saved-but-unsubmitted
        // learners needs an explicit acknowledgement.
        val active = submissionRows(exam).filter { !it.archived }
        val included = if (includedClassTags.isNullOrEmpty()) {
            active.filter { it.submitted }.map { it.classTag }
        } else {
            includedClassTags.map { it.trim() }.filter { it.isNotEmpty() }
        }
        val byTag = active.associateBy { it.classTag }
        val zeroScore = included.filter { (byTag[it]?.studentsWithMarks ?: 0) == 0 }
        if (zeroScore.isNotEmpty()) throw invalidArgument("Include only classes with at least one scored learner: " + zeroScore.joinToString(", "))
        val ignored = active.filter { !included.contains(it.classTag) }
        if (ignored.isNotEmpty() && !disregardAcknowledged) {
            val heavy = ignored.filter { !it.submitted && it.studentsWithMarks >= 10 }
            if (heavy.isNotEmpty()) {
                throw conflict("Ignored classes still have saved but unsubmitted marks: " +
                    heavy.map { it.classTag }.joinToString(", ") + ". Remind those teachers or acknowledge the disregard.")
            }
        }

        val coordinator = coordinatorId?.let { parseUuidOrNull(it) } ?: current.userId
        val minutes = (auditWindowMinutes ?: 30).coerceIn(1, 10080)
        exam.status = TraditionalExamStatus.FINALIZED
        exam.finalizedAt = clock.instant()
        exam.finalizedBy = coordinator
        exam.coordinatorRemarks = remarks
        exam.omitPolicy = omitPolicy ?: exam.omitPolicy
        exam.auditWindowMinutes = minutes
        exam.auditDeadlineAt = clock.instant().plus(minutes.toLong(), ChronoUnit.MINUTES)
        exam.includedClassTags = mapper.writeValueAsString(included)
        snapshotAnalytics(exam)
        examRepository.save(exam)

        // Ignored classes are archived, never left pending.
        val archiveRows = captureLockRepository.findAllByExamId(exam.id)
            .filter { !included.contains(it.classTag) && !it.archived }
        archiveRows.forEach { it.archived = true }
        if (archiveRows.isNotEmpty()) captureLockRepository.saveAll(archiveRows)

        notifyAnalyticsCompleted(exam, current)
        active.filter { included.contains(it.classTag) }.forEach { row ->
            row.teacherId?.let { id -> parseUuidOrNull(id) }?.let { teacherId ->
                notify(teacherId, "Exam finalised — audit window open",
                    exam.title + " is finalised. Review scores and request corrections within " + minutes + " minutes.",
                    examRoute(exam), "Review exam", "HIGH", "HIGH")
            }
        }
        return examDto(exam, current)
    }

    @Transactional
    fun extendAuditWindow(current: CurrentUser, examIdRaw: String, minutesRaw: Int): TraditionalExamDto {
        requireCoordinatorForExam(current, exam(current, examIdRaw))
        val exam = exam(current, examIdRaw)
        if (exam.status != TraditionalExamStatus.FINALIZED) throw conflict("Only a finalised exam has an audit window")
        val minutes = minutesRaw.coerceIn(1, 10080)
        // Extend from the existing deadline: a later extension must never shorten it.
        val base = maxOf(exam.auditDeadlineAt ?: clock.instant(), clock.instant())
        exam.auditDeadlineAt = base.plus(minutes.toLong(), ChronoUnit.MINUTES)
        exam.auditWindowMinutes = minutes
        examRepository.save(exam)
        includedTags(exam).forEach { tag ->
            submissionRows(exam).firstOrNull { it.classTag == tag }?.teacherId?.let { id ->
                parseUuidOrNull(id)?.let { teacherId ->
                    notify(teacherId, "Audit window extended", exam.title + " corrections are now due " + minutes + " minutes later.", examRoute(exam), "Review exam", "NORMAL", "NORMAL")
                }
            }
        }
        return examDto(exam, current)
    }

    @Transactional
    fun broadcast(current: CurrentUser, examIdRaw: String, message: String) {
        requireCoordinatorForExam(current, exam(current, examIdRaw))
        val exam = exam(current, examIdRaw)
        if (exam.status != TraditionalExamStatus.FINALIZED && exam.status != TraditionalExamStatus.PUBLISHED) {
            throw conflict("Broadcast is available only after finalisation")
        }
        val text = message.trim().take(500)
        if (text.isEmpty()) throw invalidArgument("Message is required")
        val tags = includedTags(exam)
        val rows = submissionRows(exam).filter { tags.isEmpty() || tags.contains(it.classTag) }
        rows.forEach { row ->
            row.teacherId?.let { id -> parseUuidOrNull(id) }?.let { teacherId ->
                notify(teacherId, exam.title + " notice", text, examRoute(exam), "Open exam", "NORMAL", "NORMAL")
            }
        }
    }

    @Transactional
    fun publish(current: CurrentUser, examIdRaw: String, coordinatorId: String?): TraditionalExamDto {
        val exam = exam(current, examIdRaw)
        requireCoordinatorForExam(current, exam)
        if (exam.status == TraditionalExamStatus.PUBLISHED) return examDto(exam, current)
        if (exam.status != TraditionalExamStatus.FINALIZED) throw conflict("Exam must be FINALIZED before publishing")
        if (exam.auditDeadlineAt != null && clock.instant().isBefore(exam.auditDeadlineAt)) {
            throw conflict("The audit window is still open; publish after it expires")
        }
        val coordinator = coordinatorId?.let { parseUuidOrNull(it) } ?: current.userId
        exam.status = TraditionalExamStatus.PUBLISHED
        exam.publishedAt = clock.instant()
        exam.publishedBy = coordinator
        examRepository.save(exam)
        fanOutResults(exam, includedTags(exam))
        notify(current.userId, "Results published", exam.title + " results are now visible to learners and parents.", examRoute(exam), "View exam", "NORMAL", "NORMAL")
        return examDto(exam, current)
    }

    @Transactional
    fun remindTeacher(current: CurrentUser, examIdRaw: String, teacherIdRaw: String) {
        requireStaffWriter(current)
        val exam = exam(current, examIdRaw)
        // "Remind teachers" is a coordinator action (the web hides the button for everyone
        // else); enforce it server-side so a class teacher cannot fire grade-wide reminders.
        requireCoordinatorForExam(current, exam)
        val teacher = userRepository.findById(parseUuid(teacherIdRaw, "teacher id")).orElse(null)
            ?: throw notFound("Teacher not found")
        notify(
            userId = teacher.id,
            title = "Mark entry reminder",
            message = "Please enter and confirm the marks for " + exam.title + ".",
            route = examRoute(exam),
            label = "Open exam",
            urgency = "HIGH",
            priority = "HIGH",
        )
    }

    // ---------------------------------------------------------------- subjects / students

    @Transactional(readOnly = true)
    fun examSubjects(current: CurrentUser, examIdRaw: String): List<SubjectConfigDto> {
        val exam = exam(current, examIdRaw)
        if (!visibleTo(current, exam)) throw notFound("Exam not found")
        return subjectRepository.findAllByExamIdOrderByOrderIndexAsc(exam.id).map(::subjectDto)
    }

    @Transactional(readOnly = true)
    fun students(current: CurrentUser, examIdRaw: String, grade: String?, readOnly: Boolean = false): List<StudentDto> {
        requireStaffWriter(current)
        val exam = exam(current, examIdRaw)
        val target = grade?.takeIf { it.isNotBlank() } ?: exam.gradeLevel
        if (!readOnly && isOwnClass(current, target, exam.gradeLevel) && !canCaptureOwnClass(current) && !hasAnyEditPermission(exam.id, current.userId)) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "A teacher cannot capture marks for their own class")
        }
        return studentsInScope(exam, target).map(::studentDto)
    }

    /**
     * The classes a staff user may pick for capture. Every class in the exam's grade
     * is listed; the caller's own class is returned with allowed=false so the client
     * can show why it is not selectable instead of silently returning an empty roster.
     */
    @Transactional(readOnly = true)
    fun captureClasses(current: CurrentUser, examIdRaw: String): List<TraditionalClassDto> {
        requireStaffReader(current)
        val exam = exam(current, examIdRaw)
        val lock = captureLockRepository.findByExamIdAndTeacherId(exam.id, current.userId)
            ?.takeIf { !it.archived }
        val lockedClassId = lock?.classId?.toString()
        val lockedClassName = lock?.classTag?.takeIf { it.isNotBlank() }
        val schoolId = exam.schoolId
        val allClasses = if (schoolId != null) {
            teacherClassRepository.findAllBySchoolIdAndIsActiveTrueOrderByNameAsc(schoolId)
                .filter { it.gradeLevel.equals(exam.gradeLevel, ignoreCase = true) }
        } else {
            emptyList()
        }
        if (allClasses.isEmpty()) {
            return listOf(
                TraditionalClassDto(
                    classId = "",
                    name = exam.gradeLevel,
                    gradeLevel = exam.gradeLevel,
                    teacherId = null,
                    teacherName = null,
                    allowed = true,
                    lockedClassId = lockedClassId,
                    lockedClassName = lockedClassName,
                    archived = lock?.archived == true,
                )
            )
        }
        val classById = allClasses.associateBy { it.id }
        val teachers = userRepository.findAllById(allClasses.mapNotNull { it.teacherUserId }.distinct())
            .associateBy { it.id }
        // A class already held by another teacher is reported on every row, including
        // the caller's own locked row, so the web can name who holds the unavailable class.
        val otherLocks = captureLockRepository.findAllByExamId(exam.id)
            .filter { it.teacherId != current.userId && !it.archived }
            .associateBy { it.classId }
        val lockTeachers = userRepository.findAllById(otherLocks.values.map { it.teacherId }.distinct())
            .associateBy { it.id }
        val otherHolder = otherLocks.values.firstNotNullOfOrNull { row ->
            val name = classById[row.classId]?.name
            val teacher = lockTeachers[row.teacherId]?.name
            if (name != null && teacher != null) name to teacher else null
        }
        // No teacher captures their own class, coordinators included. The own class only
        // appears for an approved learner-scoped correction or for school-wide staff.
        val ownEdit = hasAnyEditPermission(exam.id, current.userId)
        val ownAllowed = canCaptureOwnClass(current)
        val candidates = allClasses.filter { !isOwnClass(current, it.name, exam.gradeLevel) || ownEdit || ownAllowed }
        if (lock != null && !ownEdit && !ownAllowed) {
            val locked = classById[lock.classId] ?: return emptyList()
            return listOf(
                TraditionalClassDto(
                    classId = locked.id.toString(),
                    name = locked.name,
                    gradeLevel = locked.gradeLevel,
                    teacherId = locked.teacherUserId?.toString(),
                    teacherName = teachers[locked.teacherUserId]?.name,
                    allowed = true,
                    lockedClassId = lockedClassId,
                    lockedClassName = lockedClassName,
                    archived = lock.archived,
                    otherClassName = otherHolder?.first,
                    otherClassTeacherName = otherHolder?.second,
                )
            )
        }
        return candidates.map { cls ->
            val other = otherLocks[cls.id]
            TraditionalClassDto(
                classId = cls.id.toString(),
                name = cls.name,
                gradeLevel = cls.gradeLevel,
                teacherId = cls.teacherUserId?.toString(),
                teacherName = teachers[cls.teacherUserId]?.name,
                allowed = other == null,
                lockedClassId = lockedClassId,
                lockedClassName = lockedClassName,
                lockedByTeacherId = other?.teacherId?.toString(),
                lockedByTeacherName = other?.let { lockTeachers[it.teacherId]?.name },
                archived = other?.archived == true,
                otherClassName = otherHolder?.first,
                otherClassTeacherName = otherHolder?.second,
            )
        }.sortedByDescending { it.allowed }
    }

    /**
     * Bind the caller to one class for this capture session before the first score is
     * entered. This makes the class visible in the selector exactly once and gives the
     * "you will be bound to this class" confirmation something server-side to commit.
     * The per-teacher and per-class rules are both enforced here and on save.
     */
    @Transactional
    fun bindCaptureClass(current: CurrentUser, examIdRaw: String, request: BindCaptureClassRequest): TraditionalClassDto {
        requireStaffWriter(current)
        val exam = exam(current, examIdRaw)
        if (exam.status != TraditionalExamStatus.PENDING && exam.status != TraditionalExamStatus.IN_PROGRESS) {
            throw conflict("This capture session is no longer open for new class bindings")
        }
        val clazz = teacherClassRepository.findById(parseUuid(request.classId, "classId")).orElse(null)
            ?: throw notFound("Class not found")
        if (exam.schoolId != null && clazz.schoolId != null && clazz.schoolId != exam.schoolId) {
            throw invalidArgument("That class is not in this exam's school")
        }
        if (!clazz.gradeLevel.equals(exam.gradeLevel, ignoreCase = true)) {
            throw invalidArgument("That class is not in the exam's grade")
        }
        if (isOwnClass(current, clazz.name, exam.gradeLevel) && !canCaptureOwnClass(current) &&
            !hasAnyEditPermission(exam.id, current.userId)
        ) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "You cannot capture scores for your own class")
        }
        val existing = captureLockRepository.findByExamIdAndTeacherId(exam.id, current.userId)
            ?.takeIf { !it.archived }
        if (existing != null) {
            if (existing.classId != clazz.id) {
                val locked = existing.classTag.trim().ifEmpty { "one class" }
                throw conflict("This capture session is locked to " + locked + ". One teacher captures one class per session.")
            }
            return boundClassDto(current, clazz, exam)
        }
        val other = captureLockRepository.findAllByExamId(exam.id)
            .firstOrNull { it.classId == clazz.id && it.teacherId != current.userId && !it.archived }
        if (other != null) {
            val name = userRepository.findById(other.teacherId).orElse(null)?.name ?: "Another teacher"
            throw conflict(name + " is already filling the scores for " + clazz.name)
        }
        captureLockRepository.save(
            TraditionalCaptureLockEntity().apply {
                this.examId = exam.id
                this.teacherId = current.userId
                this.classId = clazz.id
                classTag = clazz.name
            },
        )
        return boundClassDto(current, clazz, exam)
    }

    private fun boundClassDto(current: CurrentUser, clazz: com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity, exam: TraditionalExamEntity): TraditionalClassDto {
        val classTeacher = clazz.teacherUserId?.let { userRepository.findById(it).orElse(null) }
        val lock = captureLockRepository.findByExamIdAndTeacherId(exam.id, current.userId)
            ?.takeIf { !it.archived }
        return TraditionalClassDto(
            classId = clazz.id.toString(),
            name = clazz.name,
            gradeLevel = clazz.gradeLevel,
            teacherId = clazz.teacherUserId?.toString(),
            teacherName = classTeacher?.name,
            allowed = true,
            lockedClassId = lock?.classId?.toString(),
            lockedClassName = lock?.classTag,
        )
    }

    /**
     * The exam's captured marks.
     *
     * Optional `classTag` / `grade` narrow the read so a client can load one class (or one
     * grade) instead of the whole grade by accident. With neither filter the previous
     * behaviour is unchanged, so older clients keep working; a filtered read never widens
     * the caller's authority — it only projects rows onto a class tag / grade.
     */
    @Transactional(readOnly = true)
    fun marks(
        current: CurrentUser,
        examIdRaw: String,
        classTag: String? = null,
        grade: String? = null,
    ): List<TraditionalMarkDto> {
        requireStaffWriter(current)
        val exam = exam(current, examIdRaw)
        val rows = markRepository.findAllByExamId(exam.id)
        val requestedTag = classTag?.trim()?.takeIf { it.isNotEmpty() }
        val requestedGrade = grade?.trim()?.takeIf { it.isNotEmpty() }
        if (requestedTag == null && requestedGrade == null) {
            return rows.map { markDto(it, publicExamId(exam)) }
        }
        val students = userRepository.findAllById(rows.map { it.studentId }.distinct()).associateBy { it.id }
        val filtered = rows.filter { row ->
            val student = students[row.studentId] ?: return@filter false
            val studentGrade = student.gradeLevel
            val tag = classTagOf(student, exam)
            val tagMatches = requestedTag == null || tag.equals(requestedTag, ignoreCase = true)
            val gradeMatches = requestedGrade == null ||
                (studentGrade?.equals(requestedGrade, ignoreCase = true) == true) ||
                classTagGradeMatches(exam, tag, requestedGrade)
            tagMatches && gradeMatches
        }
        return filtered.map { markDto(it, publicExamId(exam)) }
    }

    /** Whether [classTag] belongs to a class of [grade] in this exam's grade. */
    private fun classTagGradeMatches(exam: TraditionalExamEntity, classTag: String, grade: String): Boolean {
        val clazz = teacherClassRepository.findAllByGradeLevelAndIsActiveTrueOrderByNameAsc(exam.gradeLevel)
            .firstOrNull { it.name.equals(classTag, ignoreCase = true) } ?: return false
        return clazz.gradeLevel.equals(grade, ignoreCase = true)
    }

    @Transactional
    fun saveMarks(current: CurrentUser, examIdRaw: String, entries: List<MarkEntryDto>): List<TraditionalMarkDto> {
        requireStaffWriter(current)
        val exam = exam(current, examIdRaw)
        val operator = user(current)
        // Owner rule: published results are immutable for teachers, but ICT admins
        // (and platform admins) may correct scores. Every such correction is audited and
        // broadcast to the learner, their class teacher and all ICT admins.
        val publishedOverride = exam.status == TraditionalExamStatus.PUBLISHED &&
            (current.role == Role.ADMIN || operator.subRole == SubRole.ICT_ADMIN)
        if (exam.status == TraditionalExamStatus.PUBLISHED && !publishedOverride) throw conflict("Published exam marks are immutable")
        if (entries.isEmpty()) return emptyList()
        val subjects = subjectRepository.findAllByExamIdOrderByOrderIndexAsc(exam.id).associateBy { it.subjectId }
        // The exam's own band snapshot (D18), resolved once for the whole batch.
        val sessionBands = sessionGrading(exam)
        // A confirmed-but-unfinalized exam is still editable; a fresh write demotes it
        // back to IN_PROGRESS and invalidates the confirmation gate (client TE-7).
        val editable = exam.status == TraditionalExamStatus.PENDING ||
            exam.status == TraditionalExamStatus.IN_PROGRESS ||
            exam.status == TraditionalExamStatus.CONFIRMED
        // The elevated capture-review stage belongs to a coordinator of *this* grade (and to
        // school-wide staff). A coordinator who merely teaches a class in another grade keeps
        // the ordinary teacher mark path below - additive, not blocked.
        val coordinatorOperator = gradeAuthority.isSchoolWide(operator) ||
            (gradeAuthority.isCoordinator(operator) && gradeAuthority.overseesGrade(operator, exam.gradeLevel))
        // A coordinator also re-captures after finalization (their edit returns the learner
        // to the capture tab instead of raising a request). Published marks stay frozen.
        val reviewStage = exam.status == TraditionalExamStatus.CONFIRMED ||
            exam.status == TraditionalExamStatus.PRE_FINAL ||
            exam.status == TraditionalExamStatus.FINALIZED
        val coordinatorCanReview = coordinatorOperator && reviewStage
        // Non-negotiable owner rule: a class teacher can never capture marks for
        // their own class. Other classes in the grade remain available to them.
        val ownClasses = if (operator.role == Role.TEACHER) ownClassTags(operator.id) else emptySet()
        val saved = mutableListOf<TraditionalMarkEntity>()
        val publishedChanges = mutableListOf<Triple<UUID, Int, Int>>()
        for (entry in entries) {
            val subject = subjects[entry.subjectId] ?: throw invalidArgument("Unknown subject " + entry.subjectId)
            val studentId = parseUuid(entry.studentId, "student id")
            entry.classId?.takeIf { it.isNotBlank() }?.let { classIdRaw ->
                val classId = parseUuid(classIdRaw, "class id")
                val clazz = teacherClassRepository.findById(classId).orElse(null)
                    ?: throw invalidArgument("Unknown class " + classIdRaw)
                if (exam.schoolId != null && clazz.schoolId != null && clazz.schoolId != exam.schoolId) {
                    throw invalidArgument("That class is not in this exam's school")
                }
                if (!clazz.gradeLevel.equals(exam.gradeLevel, ignoreCase = true)) {
                    throw invalidArgument("That class is not in the exam's grade")
                }
                val member = classMembershipRepository.findByClassIdAndStudentId(classId, studentId) != null
                // G1.2: imported/roster-only learners carry provisionedClassId instead of a
                // class_memberships row, so the optional classId is valid for them too.
                val provisioned = !member &&
                    userRepository.findById(studentId).orElse(null)?.provisionedClassId == classId
                if (!member && !provisioned) {
                    throw invalidArgument("The learner is not a member of that class")
                }
            }
            if (ownClasses.isNotEmpty() && !coordinatorCanReview) {
                val student = userRepository.findById(studentId).orElse(null)
                // An approved learner-scoped correction is the one exception: it is an
                // edit to an already-recorded register, not a normal first capture.
                val corrected = hasEditPermission(exam.id, studentId, operator.id)
                if (student != null && !corrected &&
                    ownClasses.any { it.equals(classTagOf(student, exam), ignoreCase = true) }
                ) {
                    throw ApiException(ApiErrorCode.FORBIDDEN, "You cannot capture marks for your own class")
                }
            }
            // A coordinator may add a missing learner from the review panel while
            // the exam is still capture/locked-pre-final; published marks stay frozen.
            if (!editable && !coordinatorCanReview && !publishedOverride && !hasEditPermission(exam.id, studentId, operator.id)) {
                throw conflict("Exam marks are locked; an approved edit permission is required")
            }
            if (entry.rawScore < 0 || entry.rawScore > subject.maxScore) {
                throw invalidArgument(
                    subject.name + ": score must be between 0 and " + subject.maxScore +
                        " (received " + entry.rawScore + ")",
                )
            }
            val components = subjectComponentDtos(subject)
            if (subject.subjectType == TraditionalSubjectType.COMBINED && components.isNotEmpty()) {
                val scores = entry.componentScores ?: throw invalidArgument("Combined subject " + subject.subjectId + " requires component scores")
                var sum = 0
                for (component in components) {
                    val value = scores[component.componentId] ?: 0
                    if (value < 0 || value > component.maxScore) {
                        throw invalidArgument(
                            component.name + ": component score must be between 0 and " + component.maxScore +
                                " (received " + value + ")",
                        )
                    }
                    sum += value
                }
                if (sum != entry.rawScore) {
                    throw invalidArgument(
                        (subject.name) + ": component scores must add up to " + entry.rawScore +
                            " (they add up to " + sum + ")",
                    )
                }
            }
            val row = markRepository.findByExamIdAndStudentIdAndSubjectId(exam.id, studentId, entry.subjectId)
                ?: TraditionalMarkEntity().apply {
                    this.examId = exam.id
                    this.studentId = studentId
                    this.subjectId = entry.subjectId
                }
            val oldScore = row.rawScore
            val percentage = percentage(entry.rawScore, subject.maxScore)
            row.rawScore = entry.rawScore
            row.percentage = percentage
            row.gradeBand = gradeBand(percentage, sessionBands)
            row.componentScores = entry.componentScores?.let { mapper.writeValueAsString(it) }
            row.enteredBy = operator.id
            row.enteredAt = clock.instant()
            // A saved row is "captured": the client moves the learner to its Captured
            // tab immediately, and a refresh/return keeps that state. The session-level
            // submit (confirmMarks) still owns the final confirmation gate.
            row.confirmedByTeacher = true
            row.confirmedAt = clock.instant()
            markRepository.save(row)
            saved += row
            if (publishedOverride) publishedChanges += Triple(studentId, oldScore, entry.rawScore)
        }
        if (publishedOverride) recordPublishedEdits(exam, operator, publishedChanges)
        // Enforce after every per-entry guard passed: a rejected batch (e.g. a class
        // teacher's own class) must not establish the one-class session lock.
        // Capture is one class per teacher, coordinators included. During the review
        // stage a coordinator may correct learners across classes in their grade.
        if (!publishedOverride && !(coordinatorOperator && reviewStage)) {
            enforceCaptureClassLock(exam, operator.id, entries)
        }
        if (exam.analyticsSnapshot != null) exam.analyticsSnapshot = null
        if (exam.status == TraditionalExamStatus.PENDING || exam.status == TraditionalExamStatus.CONFIRMED ||
            (exam.status == TraditionalExamStatus.FINALIZED && coordinatorOperator)
        ) {
            if (exam.status == TraditionalExamStatus.CONFIRMED || exam.status == TraditionalExamStatus.FINALIZED) {
                // Reopen only the confirmation(s) affected by this correction. Clearing every
                // class's confirmation made one teacher's edit silently undo the whole grade's
                // submissions.
                val affectedTags = entries.mapNotNull { entry ->
                    entry.classId?.let { raw -> parseUuidOrNull(raw)?.let { teacherClassRepository.findById(it).orElse(null)?.name } }
                }.toSet()
                val confirmations = confirmationRepository.findAllByExamId(exam.id)
                    .filter { row ->
                        row.teacherId == operator.id || affectedTags.any { tag -> row.gradeLevel.equals(tag, ignoreCase = true) }
                    }
                confirmations.forEach { it.confirmedAt = null }
                confirmationRepository.saveAll(confirmations)
            }
            // Reopening a finalized exam after a coordinator correction: the old snapshot
            // must not survive, and the coordinator finalizes again when the edits are done.
            if (exam.status == TraditionalExamStatus.FINALIZED) {
                exam.finalizedAt = null
                exam.finalizedBy = null
                exam.analyticsSnapshot = null
            }
            exam.status = TraditionalExamStatus.IN_PROGRESS
            examRepository.save(exam)
        }
        if (!editable) consumeEditPermission(exam.id, saved.map { it.studentId }.toSet(), operator.id)
        if (reviewStage && coordinatorOperator) notifyCoordinatorReviewEdits(exam, saved, operator)
        return saved.map { markDto(it, publicExamId(exam)) }
    }

    @Transactional
    fun confirmMarks(current: CurrentUser, examIdRaw: String, grade: String?) {
        requireStaffWriter(current)
        val exam = exam(current, examIdRaw)
        // A confirm replayed after publication is a no-op, not an error: the client
        // outbox retries lifecycle steps and must not get stuck on an applied one.
        if (exam.status == TraditionalExamStatus.PUBLISHED) return
        val requestedTarget = grade?.takeIf { it.isNotBlank() } ?: exam.gradeLevel
        // Legacy clients confirm with the grade label. When the teacher owns exactly one
        // class in this grade, make that row class-scoped so it cannot be read as a
        // submission for another class or for the whole grade.
        val target = normalizeConfirmationTarget(exam, current, requestedTarget)
        val now = clock.instant()
        val rows = confirmationRepository.findAllByExamId(exam.id)
        val existing = rows.firstOrNull { it.teacherId == current.userId && it.gradeLevel == target }
            ?: TraditionalConfirmationEntity().apply {
                this.examId = exam.id
                this.teacherId = current.userId
                this.gradeLevel = target
            }
        existing.confirmedAt = now
        confirmationRepository.save(existing)
        val students = studentsInScope(exam, target)
        val studentIds = students.map { it.id }.toSet()
        if (studentIds.isNotEmpty()) {
            val gradeMarks = markRepository.findAllByExamIdAndStudentIdIn(exam.id, studentIds)
            gradeMarks.forEach {
                it.confirmedByTeacher = true
                it.confirmedAt = now
            }
            markRepository.saveAll(gradeMarks)
        }
        // Promote only when every class register has submitted. Counting teacher ids
        // is not enough: two teachers can confirm the same class while another class
        // has no submission at all. A class with an approved correction also moves the
        // session to CONFIRMED once its corrected register is re-submitted: the
        // coordinator must advance it, not sit in the frozen/in-progress capture loop.
        val allSubmitted = allClassesSubmitted(exam)
        val correctedClass = studentIds.isNotEmpty() && editRequestRepository.findAllByExamIdOrderByCreatedAtDesc(exam.id)
            .any { it.status == TraditionalEditStatus.APPROVED && it.studentId in studentIds }
        val completedCapture = allSubmitted || correctedClass
        // A session that was already finalised must not re-enter the capture loop.
        // Once its audit window has closed and every approved correction has been
        // resubmitted, restore FINALIZED so the coordinator can publish. The expired
        // deadline stays on the session, and lastCorrectionAt still flags the change.
        // CONFIRMED is included so the last class of a multi-class correction also
        // completes the cycle, not just the first.
        val auditClosed = exam.auditDeadlineAt?.let { !now.isBefore(it) } == true
        val finalizedBefore = exam.finalizedAt != null
        val correctionCycleDone = finalizedBefore && auditClosed && frozenClassTags(exam).isEmpty()
        if (completedCapture && correctionCycleDone &&
            (exam.status == TraditionalExamStatus.IN_PROGRESS || exam.status == TraditionalExamStatus.CONFIRMED)
        ) {
            exam.status = TraditionalExamStatus.FINALIZED
            snapshotAnalytics(exam)
            examRepository.save(exam)
        } else if (exam.status == TraditionalExamStatus.IN_PROGRESS && completedCapture) {
            exam.status = TraditionalExamStatus.CONFIRMED
            examRepository.save(exam)
        }
    }

    // ---------------------------------------------------------------- reports

    @Transactional(readOnly = true)
    fun myResult(current: CurrentUser, examIdRaw: String, studentIdRaw: String?): TraditionalStudentReportDto {
        val exam = exam(current, examIdRaw)
        val student = resolveReportStudent(current, studentIdRaw)
        if (exam.status != TraditionalExamStatus.PUBLISHED) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Results are not published yet")
        }
        val included = includedTags(exam)
        if (included.isNotEmpty() && !included.contains(classTagOf(student, exam))) {
            throw notFound("Results are not published for this class")
        }
        val marks = markRepository.findAllByExamIdAndStudentId(exam.id, student.id)
        if (marks.isEmpty()) throw notFound("No marks recorded for this student")
        return report(current, exam, student, marks)
    }

    /**
     * D7/F13: the single latest PUBLISHED paper exam in which this learner has marks,
     * with that exam's subject rows. "Latest" is newest exam year, then term, then
     * publication time, resolved in Kotlin so the rule is deterministic and unit-testable.
     * FINALIZED-but-unpublished marks never reach a learner/parent-facing PDF. Returns
     * null when the learner has no published paper-exam marks (explicit empty state).
     */
    @Transactional(readOnly = true)
    fun latestPublishedPaperExamFor(studentId: UUID): PaperExamSnapshotDto? {
        val marks = markRepository.findAllByStudentId(studentId)
        if (marks.isEmpty()) return null
        val marksByExam = marks.groupBy { it.examId }
        val published = examRepository.findAllById(marksByExam.keys)
            .filter { it.status == TraditionalExamStatus.PUBLISHED && marksByExam[it.id].orEmpty().isNotEmpty() }
        if (published.isEmpty()) return null
        val exam = published.sortedWith(
            compareByDescending<TraditionalExamEntity> { it.year }
                .thenByDescending { it.term.ordinal }
                .thenByDescending { it.publishedAt ?: it.createdAt },
        ).first()
        val grading = sessionGrading(exam)
        val subjects = subjectRepository.findAllByExamIdOrderByOrderIndexAsc(exam.id).associateBy { it.subjectId }
        val ordered = marksByExam[exam.id].orEmpty().sortedBy { mark ->
            subjects[mark.subjectId]?.orderIndex ?: Int.MAX_VALUE
        }
        val results = ordered.mapNotNull { mark ->
            subjects[mark.subjectId]?.let { subject -> subjectResult(subject, mark, grading) }
        }
        if (results.isEmpty()) return null
        val date = exam.publishedAt ?: exam.createdAt
        val label = java.time.LocalDate.ofInstant(date, clock.zone)
            .format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.US))
        return PaperExamSnapshotDto(
            examId = publicExamId(exam),
            examTitle = exam.title,
            term = exam.term.displayName(),
            year = exam.year,
            examDate = label,
            results = results,
        )
    }

    @Transactional(readOnly = true)
    fun analytics(current: CurrentUser, examIdRaw: String): TraditionalExamAnalyticsDto {
        requireStaffReader(current)
        val exam = exam(current, examIdRaw)
        exam.analyticsSnapshot?.takeIf { it.isNotBlank() }?.let { snapshot ->
            return runCatching { mapper.readValue(snapshot, TraditionalExamAnalyticsDto::class.java) }
                .getOrElse { analyticsFor(exam) }
        }
        return analyticsFor(exam)
    }

    /** Compute the analytics exactly as the live read does; also used to capture the final snapshot. */
    private fun analyticsFor(exam: TraditionalExamEntity): TraditionalExamAnalyticsDto {
        if (markRepository.findAllByExamId(exam.id).isEmpty()) throw notFound("No marks recorded for this exam")
        val view = analysisView(exam)
        val marks = view.marks
        if (marks.isEmpty()) throw notFound("No complete marks remain after the selected omit policy")
        val subjects = view.subjects.associateBy { it.subjectId }
        val grading = sessionGrading(exam)

        val byStudent = marks.groupBy { it.studentId }
        val names = userRepository.findAllById(byStudent.keys).associate { it.id to it.name }
        val totals = byStudent.mapValues { (_, rows) -> rows.sumOf { it.rawScore } }
        // The client's grade table, offline analytics and offline report all use the
        // sum of a student's subject percentages as the comparable metric, so the
        // server must use the same scale or the online and cached offline views
        // disagree (traditional_exams_audit.md section 7).
        val studentPercentages = byStudent.mapValues { (_, rows) ->
            rows.sumOf { it.percentage ?: percentage(it.rawScore, subjects[it.subjectId]?.maxScore ?: exam.maxScore) }
        }
        val percentages = studentPercentages.values.toList()
        val classMean = if (percentages.isNotEmpty()) percentages.average() else 0.0
        val sorted = percentages.sorted()
        val median = if (sorted.isEmpty()) 0.0 else if (sorted.size % 2 == 0) {
            (sorted[sorted.size / 2] + sorted[sorted.size / 2 - 1]) / 2.0
        } else {
            sorted[sorted.size / 2]
        }
        val variance = if (percentages.size > 1) percentages.sumOf { (it - classMean) * (it - classMean) } / (percentages.size - 1) else 0.0
        val ranked = studentPercentages.entries.sortedByDescending { it.value }
            .mapIndexed { index, entry -> Ranked(entry.key, totals[entry.key] ?: 0, entry.value, index + 1) }

        val top = ranked.take(5).map {
            TopPerformerDto(it.studentId.toString(), names[it.studentId] ?: "Unknown Student", it.totalScore, it.percentage, it.rank)
        }
        val struggling = ranked.filter { it.percentage < 50.0 }.take(5).map { rank ->
            val weak = marks.filter { it.studentId == rank.studentId && (it.percentage ?: 0.0) < 50.0 }
                .map { subjects[it.subjectId]?.name ?: it.subjectId }
            StrugglingStudentDto(rank.studentId.toString(), names[rank.studentId] ?: "Unknown Student", rank.totalScore, rank.percentage, weak)
        }
        val subjectAverages = marks.groupBy { it.subjectId }.mapValues { (_, rows) -> rows.mapNotNull { it.percentage }.average() }

        fun strandKey(ref: StrandRef): String = ref.taxonomy.name + ":" + ref.code.lowercase()
        fun mergeSource(existing: String?, next: String): String = when {
            existing == "MANUAL" || next == "MANUAL" -> "MANUAL"
            existing == "AUTO" || next == "AUTO" -> "AUTO"
            existing != null -> existing
            else -> next
        }

        // Resolve strands once per subject: explicit hand-configuration wins, then
        // the CBC catalogue, then an honest UNMAPPED marker. This is the single
        // place paper-exam analytics decides where a strand came from.
        val subjectStrandMap = LinkedHashMap<String, List<StrandRef>>()
        val subjectSourceMap = LinkedHashMap<String, String>()
        view.subjects.forEach { subject ->
            val explicitRaw = parseStringArray(subject.cbcStrands).ifEmpty {
                parseComponents(subject.components).flatMap { it.cbcStrands }.distinct()
            }
            val explicit = strandResolver.resolveMany(explicitRaw, subject.name, exam.gradeLevel)
            val auto = if (explicit.isEmpty()) strandResolver.autoMapSubject(subject.name, exam.gradeLevel) else emptyList()
            val chosen = explicit.ifEmpty { auto }
            subjectStrandMap[subject.subjectId] = chosen
            subjectSourceMap[subject.subjectId] = when {
                explicit.isNotEmpty() && explicit.any { it.taxonomy == StrandTaxonomy.UNKNOWN } -> "UNKNOWN"
                explicit.isNotEmpty() -> "MANUAL"
                auto.isNotEmpty() -> "AUTO"
                else -> "UNMAPPED"
            }
        }
        val unmappedSubjects = view.subjects
            .filter { subjectSourceMap[it.subjectId] == "UNMAPPED" }
            .map { it.name }
            .toSortedSet()
        val autoMappedSubjects = view.subjects
            .filter { subjectSourceMap[it.subjectId] == "AUTO" }
            .map { it.name }
            .toSortedSet()
        val mappedSubjectCount = view.subjects.count { subjectSourceMap[it.subjectId] != "UNMAPPED" }

        val strandScores = linkedMapOf<String, MutableList<Double>>()
        val strandStudents = linkedMapOf<String, MutableSet<UUID>>()
        val strandSubjects = linkedMapOf<String, MutableSet<String>>()
        val strandMeta = linkedMapOf<String, StrandRef>()
        val strandSources = linkedMapOf<String, String>()
        marks.forEach { mark ->
            val subject = subjects[mark.subjectId] ?: return@forEach
            val strands = subjectStrandMap[subject.subjectId].orEmpty()
            if (strands.isEmpty()) return@forEach
            val pct = mark.percentage ?: percentage(mark.rawScore, subject.maxScore)
            strands.forEach { ref ->
                val key = strandKey(ref)
                strandMeta[key] = ref
                strandSources[key] = mergeSource(strandSources[key], subjectSourceMap[subject.subjectId] ?: "UNKNOWN")
                strandScores.getOrPut(key) { mutableListOf() } += pct
                strandSubjects.getOrPut(key) { linkedSetOf() } += subject.name
                if (pct < 50.0) strandStudents.getOrPut(key) { linkedSetOf() } += mark.studentId
            }
        }
        val weakStrands = strandScores.map { (key, values) ->
            val meta = strandMeta[key]
            val mastery = round2(values.average())
            TraditionalStrandMasteryDto(
                strand = meta?.name ?: key,
                mastery = mastery,
                affectedStudents = strandStudents[key]?.size ?: 0,
                subjectNames = strandSubjects[key]?.toList()?.sorted().orEmpty(),
                strandCode = meta?.code,
                source = strandSources[key] ?: "UNKNOWN",
                isWeak = mastery < 50.0,
            )
        }.sortedWith(compareBy<TraditionalStrandMasteryDto> { !it.isWeak }.thenBy { it.mastery }.thenBy { it.strand })

        val studentStrandMastery = byStudent.map { (studentId, rows) ->
            val scores = linkedMapOf<String, MutableList<Double>>()
            val subjectsByStrand = linkedMapOf<String, MutableSet<String>>()
            val metaByStrand = linkedMapOf<String, StrandRef>()
            rows.forEach { mark ->
                val subject = subjects[mark.subjectId] ?: return@forEach
                val pct = mark.percentage ?: percentage(mark.rawScore, subject.maxScore)
                subjectStrandMap[subject.subjectId].orEmpty().forEach { ref ->
                    val key = strandKey(ref)
                    metaByStrand[key] = ref
                    scores.getOrPut(key) { mutableListOf() } += pct
                    subjectsByStrand.getOrPut(key) { linkedSetOf() } += subject.name
                }
            }
            StudentStrandMasteryDto(
                studentId = studentId.toString(),
                studentName = names[studentId] ?: "Student",
                strands = scores.map { (key, values) ->
                    val mastery = round2(values.average())
                    StudentStrandDto(
                        strand = metaByStrand[key]?.name ?: key,
                        strandCode = metaByStrand[key]?.code,
                        mastery = mastery,
                        isWeak = mastery < 50.0,
                        subjectNames = subjectsByStrand[key]?.toList()?.sorted().orEmpty(),
                    )
                }.sortedWith(compareBy<StudentStrandDto> { !it.isWeak }.thenBy { it.mastery }.thenBy { it.strand }),
            )
        }.sortedBy { it.studentName }

        val gradeDistribution = marks.mapNotNull { it.gradeBand }.groupingBy { it }.eachCount()
        val classComparison = classComparison(exam, byStudent.keys, studentPercentages)
        val tally = confirmationTally(exam)
        return TraditionalExamAnalyticsDto(
            examId = publicExamId(exam),
            examTitle = exam.title,
            gradeLevel = exam.gradeLevel,
            classMean = round2(classMean),
            medianScore = round2(median),
            standardDeviation = round2(sqrt(variance)),
            highestScore = percentages.maxOrNull()?.toInt() ?: 0,
            lowestScore = percentages.minOrNull()?.toInt() ?: 0,
            topPerformers = top,
            strugglingStudents = struggling,
            gradeDistribution = gradeDistribution,
            subjectAverages = subjectAverages.mapValues { round2(it.value) },
            classComparison = classComparison.ifEmpty { null },
            totalStudents = totals.size,
            confirmedTeachers = tally.confirmed,
            totalTeachers = tally.total,
            omittedStudents = view.omittedStudents,
            excludedSubjects = view.excludedSubjects,
            weakStrands = weakStrands,
            unmappedSubjects = unmappedSubjects.toList(),
            autoMappedSubjects = autoMappedSubjects.toList(),
            strandCoverage = if (view.subjects.isEmpty()) 0.0 else round2(mappedSubjectCount.toDouble() / view.subjects.size),
            mappedSubjects = mappedSubjectCount,
            totalSubjects = view.subjects.size,
            studentStrandMastery = studentStrandMastery,
        )
    }

    @Transactional(readOnly = true)
    fun gradeWideRanking(current: CurrentUser, examIdRaw: String): List<StudentGradeRowDto> {
        requireStaffReader(current)
        return reportGradeTable(exam(current, examIdRaw))
    }

    /**
     * Per-class tables with **class positions**, not grade-wide ones (F5/D11, §2.5C):
     * each class is sorted by total desc then name asc and re-ranked 1..n.
     */
    @Transactional(readOnly = true)
    fun perClassRankings(current: CurrentUser, examIdRaw: String): Map<String, List<StudentGradeRowDto>> {
        requireStaffReader(current)
        return reportGradeTable(exam(current, examIdRaw))
            .groupBy { it.classTag }
            .toSortedMap()
            .mapValues { (_, classRows) -> classRows.rankedWithinClass() }
    }

    /**
     * Class teacher display names keyed by the **raw** class tag exactly as it appears on
     * `StudentGradeRowDto.classTag` (F25/D11). The per-class report header (A26) needs the
     * teacher without duplicating the class-row resolution; classes with no resolvable
     * teacher or no class row (e.g. learners tagged with a bare grade) are absent from the map,
     * so the renderer omits the clause instead of printing a blank label.
     */
    @Transactional(readOnly = true)
    fun classTeachers(current: CurrentUser, examIdRaw: String): Map<String, String> {
        requireStaffReader(current)
        return rawClassTeacherNames(exam(current, examIdRaw))
    }

    @Transactional(readOnly = true)
    fun gradeAnalysis(current: CurrentUser, examIdRaw: String): TraditionalGradeAnalysisDto {
        requireStaffReader(current)
        val exam = exam(current, examIdRaw)
        val grading = sessionGrading(exam)
        // Grade analysis is a printable report, not the analysis snapshot: use the
        // raw capture table so finalisation's omit/REPLACE policy cannot create
        // synthetic marks or remove learners from this PDF.
        val subjects = subjectRepository.findAllByExamIdOrderByOrderIndexAsc(exam.id)
        val table = reportGradeTable(exam)
        if (table.isEmpty()) throw notFound("No marks recorded for this exam")
        // Complete = every required subject has a positive mark. Optional subjects may be
        // absent without excluding the learner; when present they are counted in totals/means.
        val requiredSubjects = subjects.filter { !it.isOptional }
        val complete = table.filter { row ->
            requiredSubjects.all { subject -> subjectIsComplete(row, subject) }
        }
        if (complete.isEmpty()) throw notFound("No complete marks recorded for this exam")
        // Grade analysis uses one column per configured subject, matching the class
        // table and PDF. A combined subject contributes its combined % once, never
        // its component percentages again.
        val analysisSubjectNames = subjects.map { it.name }
        val subjectMaxByName = subjects.associate { it.name to it.maxScore }
        val marksByStudent = markRepository.findAllByExamId(exam.id).groupBy { it.studentId }
        val percentagesByStudent = complete.associate { row ->
            val studentId = UUID.fromString(row.studentId)
            val values = LinkedHashMap<String, Double>()
            marksByStudent[studentId].orEmpty().forEach { mark ->
                val subject = subjects.firstOrNull { it.subjectId == mark.subjectId } ?: return@forEach
                val result = subjectResult(subject, mark, grading)
                values[subject.subjectId] = result.percentage
                if (subject.subjectType == TraditionalSubjectType.COMBINED) {
                    result.components.orEmpty().forEach { component ->
                        values[component.name] = component.percentage
                    }
                }
            }
            studentId to values
        }
        // Raw scores are kept alongside percentages because the school's footer formula
        // is AVERAGE(raw scores) / subject max * 100, not the mean of cached percentages.
        // A combined subject contributes its aggregate raw score once, against its max.
        val rawValuesByStudent = complete.associate { row ->
            val studentId = UUID.fromString(row.studentId)
            val values = LinkedHashMap<String, Double>()
            marksByStudent[studentId].orEmpty().forEach { mark ->
                val subject = subjects.firstOrNull { it.subjectId == mark.subjectId } ?: return@forEach
                val result = subjectResult(subject, mark, grading)
                values[subject.name] = result.rawScore.toDouble()
            }
            studentId to values
        }
        // Page-1 subject means in exam subject order (§2.5D), one per configured subject.
        val gradeSubjectMeans = LinkedHashMap<String, Double>()
        analysisSubjectNames.forEach { name ->
            val values = rawValuesByStudent.values.mapNotNull { it[name] }
            val max = subjectMaxByName[name] ?: 0
            gradeSubjectMeans[name] = round2(
                if (values.isEmpty() || max <= 0) 0.0 else values.average() / max * 100.0,
            )
        }
        val teacherNames = classTeacherNames(exam)
        val summaries = complete.groupBy { it.classTag }.map { (classTag, rows) ->
            val subjectAverages = LinkedHashMap<String, Double>()
            analysisSubjectNames.forEach { name ->
                val values = rows.mapNotNull { rawValuesByStudent[UUID.fromString(it.studentId)]?.get(name) }
                val max = subjectMaxByName[name] ?: 0
                if (values.isNotEmpty() && max > 0) {
                    subjectAverages[name] = round2(values.average() / max * 100.0)
                }
            }
            ClassGradeAnalysisDto(
                classTag = classTag,
                teacherName = teacherNames[TraditionalSubjectTeacherAttribution.normalizeKey(classTag)].orEmpty(),
                subjectAverages = subjectAverages,
                subjectPositions = emptyMap(),
                // The analysis TOTAL is the sum of the displayed subject means
                // (one mean per configured subject/component), not the learner's
                // aggregate percentage and not the raw mark total.
                totalAverage = round2(subjectAverages.values.sum()),
                overallPosition = 0,
                studentCount = rows.size,
                meanAverage = round2(if (subjectAverages.isEmpty()) 0.0 else subjectAverages.values.average()),
            )
        }
        // Subject and overall positions are unique sequential, mean desc then class name asc
        // (§2.5D/G tie rule), and follow the exam subject order rather than map iteration (F29).
        val keys = analysisSubjectNames
        val positions = keys.associateWith { key ->
            summaries.filter { it.subjectAverages.containsKey(key) }
                .sortedWith(compareByDescending<ClassGradeAnalysisDto> { it.subjectAverages[key] ?: 0.0 }.thenBy { it.classTag })
                .mapIndexed { index, row -> row.classTag to index + 1 }.toMap()
        }
        val overall = summaries
            .sortedWith(compareByDescending<ClassGradeAnalysisDto> { it.totalAverage }.thenBy { it.classTag })
            .mapIndexed { index, row -> row.classTag to index + 1 }.toMap()
        val finalized = summaries.map {
            it.copy(
                subjectPositions = it.subjectAverages.keys.associateWith { key -> positions[key]?.get(it.classTag) ?: 0 },
                overallPosition = overall[it.classTag] ?: 0,
            )
        }.sortedBy { it.overallPosition }
        return TraditionalGradeAnalysisDto(
            examId = publicExamId(exam),
            gradeLevel = exam.gradeLevel,
            term = exam.term.displayName(),
            year = exam.year,
            classes = finalized,
            subjects = keys,
            subjectTeacherContributions = subjectTeacherContributions(
                exam = exam,
                subjects = subjects,
                complete = complete,
                percentagesByStudent = percentagesByStudent,
                gradeSubjectMeans = gradeSubjectMeans,
            ),
            grading = sessionGrading(exam),
            sessionRemarks = exam.sessionRemarks,
        )
    }

    @Transactional(readOnly = true)
    fun teacherClass(current: CurrentUser, teacherIdRaw: String): String? {
        requireStaffReader(current)
        val teacherId = parseUuid(teacherIdRaw, "teacher id")
        return teacherClassTag(teacherId)
    }

    // ---------------------------------------------------------------- edit requests

    @Transactional(readOnly = true)
    fun editRequests(current: CurrentUser, examIdRaw: String): List<EditRequestDto> {
        requireStaffReader(current)
        val exam = exam(current, examIdRaw)
        val actor = user(current)
        val canSeeAll = gradeAuthority.isSchoolWide(actor) ||
            (gradeAuthority.isCoordinator(actor) && gradeAuthority.overseesGrade(actor, exam.gradeLevel))
        val rows = editRequestRepository.findAllByExamIdOrderByCreatedAtDesc(exam.id)
            .filter { canSeeAll || it.requesterId == actor.id }
        return rows.map { editRequestDto(it, publicExamId(exam)) }
    }

    /**
     * The coordinator's edit-request queue for a whole grade/school, scoped **server-side**
     * to the caller (CD-06) so a client never has to decide whose requests it may see:
     *
     *  - platform ADMIN / ICT_ADMIN: every exam of the school;
     *  - GRADE_COORDINATOR: only exams of the one grade they coordinate — an unassigned
     *    coordinator sees nothing rather than the school-wide list;
     *  - any other teacher: only the requests they raised themselves.
     *
     * `status` optionally narrows to PENDING / APPROVED / DENIED (an unknown value is a 400,
     * not a silently empty list).
     */
    @Transactional(readOnly = true)
    fun editRequestsForCaller(current: CurrentUser, statusRaw: String?): List<EditRequestDto> {
        requireStaffReader(current)
        val user = user(current)
        val status = statusRaw?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
            runCatching { TraditionalEditStatus.valueOf(raw.uppercase()) }.getOrNull()
                ?: throw invalidArgument("Unknown edit-request status: " + raw)
        }
        val exams = examsForStaff(user).associateBy { it.id }
        if (exams.isEmpty()) return emptyList()
        val rows = editRequestRepository.findAllByExamIdInOrderByCreatedAtDesc(exams.keys)
        return scopedEditRequests(user, exams, rows)
            .filter { status == null || it.status == status }
            .map { editRequestDto(it, publicExamId(exams.getValue(it.examId))) }
    }

    /**
     * Coordinator panel counters, computed server-side on exactly the same scope as
     * [editRequestsForCaller] (CD-06). An unassigned coordinator gets zeroes, never
     * school-wide numbers.
     */
    @Transactional(readOnly = true)
    fun coordinatorSummary(current: CurrentUser): TraditionalCoordinatorSummaryDto {
        requireStaffReader(current)
        val user = user(current)
        val exams = summaryExams(user)
        val pendingEdits = if (exams.isEmpty()) {
            emptyList()
        } else {
            val byId = exams.associateBy { it.id }
            scopedEditRequests(user, byId, editRequestRepository.findAllByExamIdInOrderByCreatedAtDesc(byId.keys))
                .filter { it.status == TraditionalEditStatus.PENDING }
        }
        return TraditionalCoordinatorSummaryDto(
            pendingEditRequests = pendingEdits.size,
            pendingExamsForFinalization = exams.count {
                it.status == TraditionalExamStatus.CONFIRMED || it.status == TraditionalExamStatus.PRE_FINAL
            },
            totalExams = exams.size,
        )
    }

    /** The exam set a caller may see in the coordinator panel; empty for an unassigned coordinator. */
    private fun summaryExams(user: UserEntity): List<TraditionalExamEntity> {
        val all = examsForStaff(user)
        if (user.role != Role.TEACHER || gradeAuthority.isSchoolWide(user)) return all
        if (gradeAuthority.isCoordinator(user)) {
            val grade = gradeAuthority.coordinatorGrade(user) ?: return emptyList()
            return all.filter { it.gradeLevel.trim().equals(grade.trim(), ignoreCase = true) }
        }
        return all.filter { it.createdBy == user.id }
    }

    /**
     * Applies the caller's authority to a pre-fetched request list. `exams` is keyed by
     * server id and is already school-scoped by [examsForStaff].
     */
    private fun scopedEditRequests(
        user: UserEntity,
        exams: Map<UUID, TraditionalExamEntity>,
        rows: List<TraditionalEditRequestEntity>,
    ): List<TraditionalEditRequestEntity> {
        if (user.role != Role.TEACHER || gradeAuthority.isSchoolWide(user)) return rows
        if (gradeAuthority.isCoordinator(user)) {
            val grade = gradeAuthority.coordinatorGrade(user) ?: return emptyList()
            val gradeExams = exams.filterValues {
                it.gradeLevel.trim().equals(grade.trim(), ignoreCase = true)
            }.keys
            return rows.filter { it.examId in gradeExams }
        }
        return rows.filter { it.requesterId == user.id }
    }

    /**
     * A class teacher selects several learners on the edit-request page. One row is
     * created per learner (subject "*" means the whole learner row), sharing a batch id
     * so the coordinator reviews and decides the whole selection once.
     */
    @Transactional
    fun requestEditBatch(current: CurrentUser, examIdRaw: String, request: BatchEditRequestDto): List<EditRequestDto> {
        requireEditRequester(current)
        val exam = exam(current, examIdRaw)
        if (exam.status == TraditionalExamStatus.PUBLISHED) {
            throw conflict("Published exam marks are immutable")
        }
        if (exam.status == TraditionalExamStatus.PENDING || exam.status == TraditionalExamStatus.IN_PROGRESS) {
            throw conflict("Submit the marks before requesting an edit")
        }
        requireEditRequestWindow(exam)
        val studentIds = request.studentIds.map { parseUuid(it, "student id") }.distinct()
        if (studentIds.isEmpty()) throw invalidArgument("Choose at least one learner")
        val reason = request.reason?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Teacher requested edit access for selected learners."
        val batchId = UUID.randomUUID()
        val rows = studentIds.map { studentId ->
            verifyEditRequesterTeaches(current, exam, studentId)
            TraditionalEditRequestEntity().apply {
                this.examId = exam.id
                requesterId = current.userId
                this.studentId = studentId
                subjectId = "*"
                oldScore = 0
                newScore = 0
                this.reason = reason.take(300)
                status = TraditionalEditStatus.PENDING
                this.batchId = batchId
            }
        }
        editRequestRepository.saveAll(rows)
        notifyEditReviewers(current, exam)
        return rows.map { editRequestDto(it, publicExamId(exam)) }
    }

    @Transactional
    fun approveEditBatch(current: CurrentUser, batchIdRaw: String, coordinatorId: String?): List<EditRequestDto> {
        val batchId = parseUuid(batchIdRaw, "batch id")
        val rows = editRequestRepository.findAllByBatchIdOrderByCreatedAtAsc(batchId)
        if (rows.isEmpty()) throw notFound("Edit request batch not found")
        val exam = examRepository.findById(rows.first().examId).orElse(null)
            ?: throw notFound("Exam not found")
        requireCoordinatorForExam(current, exam)
        if (rows.any { it.status == TraditionalEditStatus.DENIED }) {
            throw conflict("One or more requests in this batch were already denied")
        }
        if (rows.all { it.status == TraditionalEditStatus.APPROVED }) {
            return rows.map { editRequestDto(it, publicExamId(exam)) }
        }
        val now = clock.instant()
        rows.forEach {
            it.status = TraditionalEditStatus.APPROVED
            it.reviewedBy = coordinatorId?.let { id -> parseUuidOrNull(id) } ?: current.userId
            it.reviewedAt = now
        }
        editRequestRepository.saveAll(rows)
        if (exam.status != TraditionalExamStatus.PUBLISHED) {
            exam.status = TraditionalExamStatus.IN_PROGRESS
            exam.analyticsSnapshot = null
            examRepository.save(exam)
            // Approval reopens the class register, so clear every confirmation for that
            // class, not just the requester's row. Otherwise another teacher/coordinator
            // who confirmed the same class leaves it looking submitted while frozen.
            val affectedTags = studentsForExam(exam).associate { it.id to classTagOf(it, exam) }
                .let { tags -> rows.mapNotNull { tags[it.studentId] }.toSet() }
            confirmationRepository.findAllByExamId(exam.id)
                .filter { it.teacherId == rows.first().requesterId || affectedTags.any { tag -> it.gradeLevel.equals(tag, ignoreCase = true) } }
                .forEach { it.confirmedAt = null }
            confirmationRepository.flush()
        }
        val teacherId = rows.first().requesterId
        rows.map { it.studentId }.distinct().forEach { studentId ->
            grantPermission(current, exam.id, studentId, teacherId)
        }
        notify(
            teacherId,
            "Edit request approved",
            "Your edit request for " + rows.size + " learner" + (if (rows.size == 1) "" else "s") +
                " was approved. The exam is open again; correct the marks and submit.",
            "teacher-mark-entry?examId=" + publicExamId(exam),
            "Open capture",
            "HIGH",
            "HIGH",
        )
        return rows.map { editRequestDto(it, publicExamId(exam)) }
    }

    @Transactional
    fun denyEditBatch(current: CurrentUser, batchIdRaw: String, coordinatorId: String?, reason: String?): List<EditRequestDto> {
        val batchId = parseUuid(batchIdRaw, "batch id")
        val rows = editRequestRepository.findAllByBatchIdOrderByCreatedAtAsc(batchId)
        if (rows.isEmpty()) throw notFound("Edit request batch not found")
        val exam = examRepository.findById(rows.first().examId).orElse(null)
            ?: throw notFound("Exam not found")
        requireCoordinatorForExam(current, exam)
        if (rows.any { it.status == TraditionalEditStatus.APPROVED }) {
            throw conflict("One or more requests in this batch were already approved")
        }
        val now = clock.instant()
        val comment = reason?.trim()?.takeIf { it.isNotEmpty() }
        rows.forEach {
            it.status = TraditionalEditStatus.DENIED
            it.reviewedBy = coordinatorId?.let { id -> parseUuidOrNull(id) } ?: current.userId
            it.reviewedAt = now
            it.coordinatorComment = comment
        }
        editRequestRepository.saveAll(rows)
        notify(
            rows.first().requesterId,
            "Edit request denied",
            "Your edit request was denied" + (comment?.let { ": " + it } ?: "."),
            examRoute(exam),
            "View exam",
            "HIGH",
            "HIGH",
        )
        return rows.map { editRequestDto(it, publicExamId(exam)) }
    }

    @Transactional(readOnly = true)
    fun myEditPermissions(current: CurrentUser, examIdRaw: String): List<String> {
        requireStaffReader(current)
        val exam = exam(current, examIdRaw)
        val now = clock.instant()
        return editPermissionRepository.findAllByExamIdAndTeacherIdOrderByGrantedAtDesc(exam.id, current.userId)
            .filter { !it.used && it.expiresAt.isAfter(now) }
            .map { it.studentId.toString() }
            .distinct()
    }

    /**
     * Pre-final is still the coordinator's confirmation phase. A class teacher may
     * request an edit only after finalisation has opened the audit window, and only
     * while that window is still live.
     */
    private fun requireEditRequestWindow(exam: TraditionalExamEntity) {
        when (exam.status) {
            TraditionalExamStatus.PRE_FINAL -> throw conflict("Wait for the coordinator to finalise this exam and open the audit window")
            TraditionalExamStatus.FINALIZED -> {
                val deadline = exam.auditDeadlineAt
                    ?: throw conflict("The audit window is not open")
                if (!deadline.isAfter(clock.instant())) throw conflict("The audit window has closed")
            }
            else -> Unit
        }
    }

    @Transactional
    fun requestEdit(current: CurrentUser, examIdRaw: String, request: EditRequestDto): EditRequestDto {
        requireEditRequester(current)
        // A grade coordinator edits their grade's marks directly — an edit *request* is the
        // class teacher's path (F7). School-wide staff keep direct edit too; they should not
        // enter the class-teacher request queue either.
        val exam = exam(current, examIdRaw)
        // The client generates the request id locally and later approves/denies by it
        // (the response is best-effort); adopt it so those calls resolve, and replay
        // of the same request is idempotent. The replay lookup runs before the guards
        // so a retried request that already landed is echoed even if the exam moved on.
        val requestedId = parseUuidOrNull(request.id)
        if (requestedId != null) {
            editRequestRepository.findById(requestedId).orElse(null)?.let { existing ->
                return editRequestDto(existing, publicExamId(existing.examId))
            }
        }
        // F7: a coordinator (and school-wide staff) may request and self-approve after
        // finalization; the client hides the request modal while direct editing is
        // available, but the server keeps the path open. A class teacher's request is
        // queued for the coordinator.
        // Guards the client also enforces locally (spec 10 section 5.3 / Appendix A).
        // The server is the authority for an offline client that skipped them.
        // F7: a class teacher's "submitted" state opens the edit-request path before
        // the coordinator finalizes too. Published marks remain frozen.
        if (exam.status == TraditionalExamStatus.PUBLISHED) {
            throw conflict("Published exam marks are immutable")
        }
        if (exam.status == TraditionalExamStatus.PENDING || exam.status == TraditionalExamStatus.IN_PROGRESS) {
            throw conflict("Submit the marks before requesting an edit")
        }
        requireEditRequestWindow(exam)
        if (request.reason.isBlank()) throw invalidArgument("An edit reason is required")
        val subject = subjectRepository.findAllByExamIdOrderByOrderIndexAsc(exam.id)
            .firstOrNull { it.subjectId == request.subjectId }
            ?: throw invalidArgument("Unknown subject " + request.subjectId)
        if (request.newScore < 0 || request.newScore > subject.maxScore) {
            throw invalidArgument("The new score for " + request.subjectId + " must be between 0 and " + subject.maxScore)
        }
        val studentId = parseUuid(request.studentId, "student id")
        verifyEditRequesterTeaches(current, exam, studentId)
        // D15: the request must name the mark that is actually stored. The old score is what the
        // teacher saw when opening the request; if another edit already changed the mark, the
        // request is stale and must be re-opened instead of silently approving a different mark.
        val currentScore = markRepository.findByExamIdAndStudentIdAndSubjectId(exam.id, studentId, request.subjectId)
            ?.rawScore ?: 0
        if (request.oldScore != currentScore) {
            throw conflict("The mark changed since this request was opened; reload the marks and request again")
        }
        // D15: a genuine zero/missing subject is a mark that was never captured, so its correction
        // must produce a real mark (the note in the incomplete-marks table says "correct to 1 or the
        // mark actually scored"). A non-zero edit (e.g. a typo fix) keeps the legacy behaviour.
        if (currentScore <= 0 && request.newScore < 1) {
            throw invalidArgument("A missing or zero mark must be corrected to at least 1 (or the mark actually scored)")
        }
        val row = TraditionalEditRequestEntity().apply {
            if (requestedId != null) id = requestedId
            this.examId = exam.id
            requesterId = current.userId
            this.studentId = studentId
            subjectId = request.subjectId
            oldScore = request.oldScore
            newScore = request.newScore
            reason = request.reason.trim()
            status = TraditionalEditStatus.PENDING
        }
        editRequestRepository.save(row)
        // Surface the new request in the reviewer's notification feed, not only in the
        // panel which nobody remembers to open. Grade coordinators for this exam's grade
        // and the school's ICT admins are the reviewers; a self-requesting reviewer is
        // excluded because they already see the confirmation on screen.
        notifyEditReviewers(current, exam)
        return editRequestDto(row, publicExamId(row.examId))
    }

    private fun notifyEditReviewers(current: CurrentUser, exam: TraditionalExamEntity) {
        val reviewers = mutableSetOf<UUID>()
        exam.schoolId?.let { schoolId ->
            userRepository.findAllBySchoolIdAndSubRoleAndIsActiveTrue(schoolId, SubRole.GRADE_COORDINATOR)
                .filter { gradeAuthority.overseesGrade(it, exam.gradeLevel) }
                .forEach { reviewers += it.id }
            userRepository.findAllBySchoolIdAndSubRoleAndIsActiveTrue(schoolId, SubRole.ICT_ADMIN)
                .forEach { reviewers += it.id }
        }
        reviewers.filter { it != current.userId }.forEach { reviewerId ->
            notify(
                reviewerId,
                "New edit request",
                "A teacher requested a score correction for " + exam.title + ". Review and decide.",
                "coordinator-panel?tab=requests",
                "Review requests",
                "HIGH",
                "HIGH",
            )
        }
    }

    @Transactional
    fun approveEditRequest(current: CurrentUser, requestIdRaw: String, coordinatorId: String?): EditRequestDto {
        val row = editRequest(requestIdRaw)
        requireCoordinatorForExamId(current, row.examId)
        // Offline replay: re-sending an applied approval is an idempotent no-op.
        if (row.status == TraditionalEditStatus.APPROVED) return editRequestDto(row, publicExamId(row.examId))
        if (row.status == TraditionalEditStatus.DENIED) throw conflict("This edit request was already denied")
        // F7 owner decision: a coordinator may approve their own request. The client
        // shows the responsibility warning before it calls this endpoint; the server
        // records the decision instead of hiding it behind an ICT-admin request.
        row.status = TraditionalEditStatus.APPROVED
        row.reviewedBy = coordinatorId?.let { parseUuidOrNull(it) } ?: current.userId
        row.reviewedAt = clock.instant()
        editRequestRepository.save(row)
        // Unlock the submitted exam: the requesting teacher re-enters the correction
        // and submits again, which re-runs the confirmation gate.
        val exam = examRepository.findById(row.examId).orElse(null)
        if (exam != null && exam.status != TraditionalExamStatus.PUBLISHED) {
            exam.status = TraditionalExamStatus.IN_PROGRESS
            // Reopening invalidates the finalize snapshot; the next finalize takes a fresh one.
            exam.analyticsSnapshot = null
            examRepository.save(exam)
            confirmationRepository.findAllByExamId(exam.id)
                .filter { it.teacherId == row.requesterId }
                .forEach { it.confirmedAt = null }
            confirmationRepository.flush()
        }
        grantPermission(current, row.examId, row.studentId, row.requesterId)
        notify(
            row.requesterId,
            "Edit request approved",
            "Your edit request for " + row.subjectId + " was approved. The exam is open again; correct the mark and submit it.",
            "teacher-mark-entry?examId=" + publicExamId(row.examId),
            "Open capture",
            "HIGH",
            "HIGH",
        )
        return editRequestDto(row, publicExamId(row.examId))
    }

    @Transactional
    fun denyEditRequest(current: CurrentUser, requestIdRaw: String, coordinatorId: String?, reason: String?): EditRequestDto {
        val row = editRequest(requestIdRaw)
        requireCoordinatorForExamId(current, row.examId)
        // Offline replay: re-sending an applied denial is an idempotent no-op.
        if (row.status == TraditionalEditStatus.DENIED) return editRequestDto(row, publicExamId(row.examId))
        if (row.status == TraditionalEditStatus.APPROVED) throw conflict("This edit request was already approved")
        row.status = TraditionalEditStatus.DENIED
        row.reviewedBy = coordinatorId?.let { parseUuidOrNull(it) } ?: current.userId
        row.reviewedAt = clock.instant()
        row.coordinatorComment = reason
        editRequestRepository.save(row)
        notify(row.requesterId, "Edit request denied", "Your edit request was denied" + (reason?.let { ": " + it } ?: "."), examRoute(row.examId), "View exam", "HIGH", "HIGH")
        return editRequestDto(row, publicExamId(row.examId))
    }

    @Transactional(readOnly = true)
    fun checkEditPermission(current: CurrentUser, examIdRaw: String, studentIdRaw: String, teacherIdRaw: String): Boolean {
        val exam = exam(current, examIdRaw)
        return hasEditPermission(exam.id, parseUuid(studentIdRaw, "student id"), parseUuid(teacherIdRaw, "teacher id"))
    }

    @Transactional
    fun grantEditPermission(current: CurrentUser, examIdRaw: String, permission: EditPermissionDto): Unit {
        val exam = exam(current, examIdRaw)
        requireCoordinatorForExam(current, exam)
        val studentId = parseUuid(permission.studentId, "student id")
        val teacherId = parseUuid(permission.teacherId, "teacher id")
        markPermissionUsed(exam.id, studentId, teacherId)
        grantPermission(current, exam.id, studentId, teacherId)
    }

    @Transactional
    fun consumeEditPermission(current: CurrentUser, examIdRaw: String, studentIdRaw: String, teacherIdRaw: String) {
        requireStaffWriter(current)
        val exam = exam(current, examIdRaw)
        markPermissionUsed(exam.id, parseUuid(studentIdRaw, "student id"), parseUuid(teacherIdRaw, "teacher id"))
    }

    // ---------------------------------------------------------------- grade config

    @Transactional(readOnly = true)
    fun gradeSubjectConfig(current: CurrentUser, gradeLevelRaw: String, schoolIdRaw: String?): List<SubjectConfigDto>? {
        requireStaffReader(current)
        val gradeLevel = canonicalGrade(gradeLevelRaw)
        val schoolId = schoolId(current, schoolIdRaw)
        val rows = if (schoolId != null) {
            subjectConfigRepository.findAllBySchoolIdAndGradeLevelOrderByOrderIndexAsc(schoolId, gradeLevel)
        } else {
            subjectConfigRepository.findAllByGradeLevelOrderByOrderIndexAsc(gradeLevel)
        }
        // F7 owner decision: every grade must open with the correct CBC learning
        // areas already populated. A school config wins; otherwise return the
        // researched grade-band defaults with catalogue-backed strand suggestions
        // so a coordinator can save a complete mapping in one step.
        if (rows.isEmpty()) {
            return TraditionalCurriculum.subjectsFor(gradeLevel).map { subject ->
                subject.copy(cbcStrands = strandResolver.autoMapSubject(subject.name, gradeLevel).map { it.name })
            }
        }
        return rows.map { subjectConfigDto(it) }
    }

    @Transactional
    fun saveGradeSubjectConfig(current: CurrentUser, gradeLevelRaw: String, schoolIdRaw: String?, subjects: List<SubjectConfigDto>) {
        val gradeLevel = canonicalGrade(gradeLevelRaw)
        requireCoordinatorForGrade(current, gradeLevel)
        validateSubjects(subjects)
        val schoolId = schoolId(current, schoolIdRaw)
        subjectConfigRepository.deleteAllByScope(schoolId, gradeLevel)
        subjects.forEachIndexed { index, dto ->
            subjectConfigRepository.save(TraditionalSubjectConfigEntity().apply {
                this.schoolId = schoolId
                this.gradeLevel = gradeLevel
                subjectId = dto.subjectId
                name = dto.name
                maxScore = dto.maxScore
                subjectType = dto.type
                isOptional = dto.isOptional
                components = dto.components?.let { mapper.writeValueAsString(it) }
                cbcStrands = dto.cbcStrands.takeIf { it.isNotEmpty() }?.let { mapper.writeValueAsString(it) }
                orderIndex = index
            })
        }
    }

    @Transactional(readOnly = true)
    fun gradingConfig(current: CurrentUser, gradeLevelRaw: String, schoolIdRaw: String?): GradingConfigDto {
        requireStaffReader(current)
        return gradingFor(canonicalGrade(gradeLevelRaw), schoolId(current, schoolIdRaw))
    }

    @Transactional
    fun saveGradingConfig(current: CurrentUser, gradeLevelRaw: String, schoolIdRaw: String?, config: GradingConfigDto) {
        val gradeLevel = canonicalGrade(gradeLevelRaw)
        requireCoordinatorForGrade(current, gradeLevel)
        // Same validation/normalisation as a session band edit (D18): 0..100, strictly
        // descending unique thresholds, unique labels. This config is only the prefill /
        // last-used default; an existing session keeps its own snapshot.
        gradingConfigService.saveConfig(gradeLevel, schoolId(current, schoolIdRaw), config)
    }

    // ================================================================ internals

    private data class Ranked(val studentId: UUID, val totalScore: Int, val percentage: Double, val rank: Int)

    private data class ConfirmationTally(val total: Int, val confirmed: Int, val pending: List<String>)

    /**
     * "Teachers of record" for an exam: everyone who entered marks plus everyone
     * who has a confirmation row. Counting confirmation rows alone reports the
     * first confirmer as the whole teacher set, which would let one teacher close
     * an exam; the client gates auto-promotion on totalTeachers == confirmedCount,
     * so the server must count the teachers who actually have marks at stake.
     */
    private fun confirmationTally(exam: TraditionalExamEntity): ConfirmationTally {
        val confirmations = confirmationRepository.findAllByExamId(exam.id)
        val confirmed = confirmations.filter { it.confirmedAt != null }.map { it.teacherId }.toSet()
        val pending = confirmations.filter { it.confirmedAt == null }.map { it.teacherId }.toSet()
        val authors = markRepository.findAllByExamId(exam.id).mapNotNull { it.enteredBy }.toSet()
        // Every class teacher of record is a confirmer even before they have entered a
        // mark. Counting only mark authors/confirmation rows let the first teacher's
        // submit promote the whole exam while the coordinator's own class was untouched.
        val classTeachers = teacherClassesForExam(exam).mapNotNull { it.teacherUserId }.toSet()
        val all = authors + confirmed + pending + classTeachers
        return ConfirmationTally(
            total = all.size,
            confirmed = all.count { it in confirmed },
            pending = (all - confirmed).map { it.toString() }.sorted(),
        )
    }

    /**
     * Resolves an exam by the caller's id space — a legacy server UUID or the
     * Android client's deterministic id (TRAD_Grade4_OPENER_2026_T1) — and
     * enforces school visibility.
     */
    private fun exam(current: CurrentUser, examIdRaw: String): TraditionalExamEntity {
        val entity = resolveExam(current, examIdRaw)
        if (!visibleTo(current, entity)) throw notFound("Exam not found")
        return entity
    }

    private fun resolveExam(current: CurrentUser, examIdRaw: String): TraditionalExamEntity {
        val raw = examIdRaw.trim()
        parseUuidOrNull(raw)?.let { uuid ->
            return examRepository.findById(uuid).orElse(null) ?: throw notFound("Exam not found")
        }
        val matches = examRepository.findAllByClientExamId(raw)
        if (matches.isEmpty()) throw notFound("Exam not found")
        if (matches.size == 1) return matches.first()
        // The deterministic client id omits the school, so fall back to the caller's tenant.
        val schoolId = scopeSchoolId(current)
        return matches.firstOrNull { it.schoolId == schoolId } ?: throw notFound("Exam not found")
    }

    /** The id every endpoint and payload speaks: the client id when present, else the UUID. */
    private fun publicExamId(exam: TraditionalExamEntity): String = exam.clientExamId ?: exam.id.toString()

    private fun publicExamId(examId: UUID): String =
        examRepository.findById(examId).orElse(null)?.let { publicExamId(it) } ?: examId.toString()

    private fun editRequest(requestIdRaw: String): TraditionalEditRequestEntity {
        val id = parseUuid(requestIdRaw, "edit request id")
        return editRequestRepository.findById(id).orElse(null) ?: throw notFound("Edit request not found")
    }

    private fun user(current: CurrentUser): UserEntity =
        userRepository.findById(current.userId).orElse(null) ?: throw notFound("User not found")

    private fun primaryChild(current: CurrentUser): UserEntity? =
        userRepository.findByParentUserId(current.userId).firstOrNull()

    /**
     * School-scoped visibility. Client-assigned exam ids are guessable
     * (TRAD_...), so a teacher must not be able to read another school's exam
     * by id; only a platform admin crosses tenants. Legacy rows with no school
     * stay visible.
     */
    private fun visibleTo(current: CurrentUser, exam: TraditionalExamEntity): Boolean {
        if (current.role == Role.ADMIN) return true
        return exam.schoolId == null || exam.schoolId == scopeSchoolId(current)
    }

    /** The caller's tenant; a parent inherits the linked child's school. */
    private fun scopeSchoolId(current: CurrentUser): UUID? {
        val own = runCatching { user(current).schoolId }.getOrNull()
        if (own != null) return own
        if (current.role != Role.PARENT) return null
        return primaryChild(current)?.schoolId
    }

    /**
     * D12/A18: the learner's previous finalised exams. Only exams with a mark of the
     * learner's own are listed, so another learner's exam can never surface; FINALIZED
     * but unpublished exams stay hidden (the publication gate, matching myResult).
     */
    private fun publishedForLearner(learner: UserEntity): List<TraditionalExamEntity> {
        val examIds = markRepository.findAllByStudentId(learner.id).map { it.examId }.toSet()
        if (examIds.isEmpty()) return emptyList()
        return examRepository.findAllByStatusOrderByPublishedAtDesc(TraditionalExamStatus.PUBLISHED)
            .filter { it.id in examIds && (it.schoolId == null || it.schoolId == learner.schoolId) }
    }

    private fun publishedForSchool(schoolId: UUID?, grade: String?): List<TraditionalExamEntity> {
        val published = examRepository.findAllByStatusOrderByPublishedAtDesc(TraditionalExamStatus.PUBLISHED)
        return published.filter { exam ->
            (exam.schoolId == null || exam.schoolId == schoolId) &&
                (grade.isNullOrBlank() || exam.gradeLevel.equals(grade, ignoreCase = true))
        }
    }

    private fun examsForStaff(user: UserEntity): List<TraditionalExamEntity> {
        val schoolScoped = if (user.schoolId != null) {
            examRepository.findAllBySchoolIdOrderByCreatedAtDesc(user.schoolId!!)
        } else {
            examRepository.findAll().sortedByDescending { it.createdAt }
        }
        if (user.role != Role.TEACHER || gradeAuthority.isSchoolWide(user)) return schoolScoped
        // Paper exams are grade scoped for teaching accounts: a class teacher and a
        // coordinator see only the grade on their account. A plain subject teacher
        // sees the grades of every class where they hold a subject row (plus their
        // profile grade when set) so a class-table request can surface that class's
        // finalised papers. With no profile grade and no assigned class, no sessions
        // are listed (never the school).
        val ownGrade = user.gradeLevel?.takeIf { it.isNotBlank() }?.let(::canonicalGrade)
        val assignedGrades = teacherAccessPolicy.classesForTeacher(user.id)
            .mapNotNull { it.gradeLevel?.takeIf(String::isNotBlank)?.let(::canonicalGrade) }
            .toSet()
        val grades = if (user.subRole == null) {
            ownGrade?.let { assignedGrades + it } ?: assignedGrades
        } else {
            ownGrade?.let { setOf(it) } ?: assignedGrades
        }
        if (grades.isEmpty()) return emptyList()
        val normalized = grades.map { canonicalGrade(it).lowercase() }.toSet()
        return schoolScoped.filter { canonicalGrade(it.gradeLevel).lowercase() in normalized }
    }

    private fun resolveReportStudent(current: CurrentUser, studentIdRaw: String?): UserEntity {
        val requested = studentIdRaw?.takeIf { it.isNotBlank() }?.let { parseUuid(it, "student id") }
        return when (current.role) {
            Role.STUDENT -> {
                val self = user(current)
                if (requested != null && requested != self.id) {
                    throw ApiException(ApiErrorCode.FORBIDDEN, "Cannot read another student's results")
                }
                self
            }
            Role.PARENT -> {
                val childId = requested ?: primaryChild(current)?.id
                    ?: throw notFound("No linked child")
                val child = userRepository.findById(childId).orElse(null) ?: throw notFound("Child not found")
                // F9/N6: a learner account is its own guardian context.
                if (child.parentUserId != current.userId && child.id != current.userId) {
                    throw ApiException(ApiErrorCode.FORBIDDEN, "Not your linked child")
                }
                child
            }
            else -> {
                val id = requested ?: throw invalidArgument("studentId is required")
                userRepository.findById(id).orElse(null) ?: throw notFound("Student not found")
            }
        }
    }

    private fun report(current: CurrentUser, exam: TraditionalExamEntity, student: UserEntity, marks: List<TraditionalMarkEntity>): TraditionalStudentReportDto {
        val subjects = subjectRepository.findAllByExamIdOrderByOrderIndexAsc(exam.id).associateBy { it.subjectId }
        val grading = sessionGrading(exam)
        val subjectResults = marks.sortedBy { it.subjectId }.mapNotNull { mark ->
            val subject = subjects[mark.subjectId] ?: return@mapNotNull null
            subjectResult(subject, mark, grading)
        }
        val totalScore = subjectResults.sumOf { it.rawScore }
        val totalPercentage = subjectResults.sumOf { it.percentage }
        // Optional subjects are not required: a learner who did not sit one is complete and
        // the blank optional must not deflate the mean. Required subjects always count, even
        // when the learner is partial, so a missing required subject cannot inflate the mean.
        val requiredCount = subjects.values.count { !it.isOptional }
        val optionalCount = subjects.values.count { subject ->
            subject.isOptional && marks.any { it.subjectId == subject.subjectId && it.rawScore > 0 }
        }
        val subjectCount = (requiredCount + optionalCount).coerceAtLeast(1)
        val overallPercentage = TraditionalGradingBands.meanPercentage(totalPercentage, subjectCount)
        val classTag = classTagOf(student, exam)
        val cohort = reportGradeTable(exam).filter { it.classTag == classTag }
        val ordered = cohort.sortedByDescending { it.totalPercentage }
        val position = ordered.indexOfFirst { it.studentId == student.id.toString() }.let { if (it < 0) 0 else it + 1 }
        val school = exam.schoolId?.let { schoolRepository.findById(it).orElse(null) } ?: student.schoolId?.let { schoolRepository.findById(it).orElse(null) }
        return TraditionalStudentReportDto(
            studentId = student.id.toString(),
            studentName = student.name,
            admissionNumber = student.studentAdmissionNumber.orEmpty(),
            gradeLevel = exam.gradeLevel,
            classTag = classTag,
            term = exam.term.displayName(),
            year = exam.year,
            subjectResults = subjectResults,
            totalScore = totalScore,
            overallPercentage = round2(overallPercentage),
            // D17/G1.4: the overall level is the band of the MEAN percentage, not of the raw
            // score total (raw thresholds were sized for a five-subject total and printed
            // "44.5 % · Grade EE" on an eight-subject exam).
            overallGrade = TraditionalGradingBands.bandForMean(totalPercentage, subjectCount, grading),
            classPosition = position,
            totalStudentsInClass = ordered.size,
            teacherRemarks = exam.coordinatorRemarks,
            schoolName = school?.name.orEmpty(),
            schoolLogo = school?.logoUrl,
            classTeacherName = rawClassTeacherNames(exam)[classTag],
        )
    }

    private fun subjectIsComplete(row: StudentGradeRowDto, subject: TraditionalExamSubjectEntity): Boolean {
        val result = row.subjects.firstOrNull { it.subjectName.equals(subject.name, ignoreCase = true) } ?: return false
        if (result.rawScore <= 0) return false
        val components = subjectComponentDtos(subject)
        if (subject.subjectType == TraditionalSubjectType.COMBINED && components.isNotEmpty()) {
            val present = result.components.orEmpty()
            return components.all { config ->
                present.any {
                    it.name.equals(config.name, ignoreCase = true) && it.rawScore > 0
                }
            }
        }
        return true
    }

    private fun subjectResult(subject: TraditionalExamSubjectEntity, mark: TraditionalMarkEntity, grading: GradingConfigDto): TraditionalSubjectResultDto {
        val components = subjectComponentDtos(subject)
        val componentScores = parseComponentScores(mark.componentScores)
        val componentResults = if (subject.subjectType == TraditionalSubjectType.COMBINED && components.isNotEmpty()) {
            components.map { component ->
                val score = componentScores[component.componentId] ?: 0
                val pct = percentage(score, component.maxScore)
                SubjectComponentResultDto(component.name, score, component.maxScore, round2(pct), gradeBand(pct, grading))
            }
        } else {
            null
        }
        // Reports always recompute from the current session configuration. The cached
        // mark.percentage/gradeBand may have been calculated before a coordinator changed
        // a subject maximum or the grading bands; using it here would keep stale values.
        val raw = if (componentResults != null) componentResults.sumOf { it.rawScore } else mark.rawScore
        val effectiveMax = if (componentResults != null && componentResults.isNotEmpty()) {
            componentResults.sumOf { it.maxScore }
        } else {
            subject.maxScore
        }
        val pct = percentage(raw, effectiveMax)
        val details = componentScores.entries.joinToString(", ") { (id, score) ->
            (components.find { it.componentId == id }?.name ?: id) + ": " + score
        }.ifBlank { null }
        return TraditionalSubjectResultDto(
            subjectName = subject.name,
            rawScore = raw,
            maxScore = effectiveMax,
            percentage = round2(pct),
            grade = gradeBand(pct, grading),
            isCombined = subject.subjectType == TraditionalSubjectType.COMBINED,
            componentDetails = details,
            components = componentResults,
        )
    }

    /**
     * The rows and columns that the finalized exam's analysis should use.
     *
     *  - The 10% rule: a subject column with marks for fewer than one-tenth of the
     *    grade's learners is treated as a subject the grade did not sit (or as a
     *    capture mistake), so it is excluded from the finalized analytics.
     *  - The coordinator's omit policy then decides which learners enter the analysis.
     *    REPLACE_ZEROS_WITH_ONE keeps the learner and substitutes 1 for a missing or
     *    zero subject instead of dropping them.
     *
     * Before finalization the raw capture is returned unchanged so a draft review
     * never hides work that is still being entered.
     */
    private fun analysisView(exam: TraditionalExamEntity): AnalysisView {
        val allSubjects = subjectRepository.findAllByExamIdOrderByOrderIndexAsc(exam.id)
        val allRawMarks = markRepository.findAllByExamId(exam.id)
        val allStudents = studentsForExam(exam)
        val includedClassTags = includedTags(exam)
        val students = if (includedClassTags.isEmpty()) allStudents else allStudents.filter { student ->
            includedClassTags.any { it.equals(classTagOf(student, exam), ignoreCase = true) }
        }
        val allowedStudentIds = students.map { it.id }.toSet()
        val rawMarks = if (includedClassTags.isEmpty()) allRawMarks else allRawMarks.filter { it.studentId in allowedStudentIds }
        val finalized = exam.status == TraditionalExamStatus.FINALIZED || exam.status == TraditionalExamStatus.PUBLISHED
        if (!finalized) {
            return AnalysisView(
                subjects = allSubjects,
                marks = rawMarks,
                omittedStudents = 0,
                excludedSubjects = emptyList(),
            )
        }
        val excludedNames = mutableListOf<String>()
        val coveredSubjects = allSubjects.filter { subject ->
            val count = rawMarks.count { it.subjectId == subject.subjectId }
            val coverage = if (students.isEmpty()) 1.0 else count.toDouble() / students.size
            val keep = coverage >= 0.10
            if (!keep) excludedNames += subject.name
            keep
        }
        val effectiveSubjects = coveredSubjects.ifEmpty {
            allSubjects.filter { subject -> rawMarks.any { it.subjectId == subject.subjectId } }
                .ifEmpty { allSubjects }
        }
        val expected = effectiveSubjects.map { it.subjectId }.toSet()
        val rawByStudent = rawMarks.groupBy { it.studentId }
        val statuses = students.associate { student ->
            val recorded = rawByStudent[student.id].orEmpty().map { it.subjectId }.filter { it in expected }.toSet()
            val status = when {
                expected.isNotEmpty() && recorded.size >= expected.size -> CaptureStudentStatus.COMPLETE
                recorded.isEmpty() -> CaptureStudentStatus.NONE
                else -> CaptureStudentStatus.PARTIAL
            }
            student.id to status
        }
        val included = when (exam.omitPolicy) {
            TraditionalOmitPolicy.OMIT_NO_SCORES -> statuses.filterValues { it != CaptureStudentStatus.NONE }.keys
            TraditionalOmitPolicy.OMIT_INCOMPLETE -> statuses.filterValues { it != CaptureStudentStatus.PARTIAL }.keys
            TraditionalOmitPolicy.OMIT_ALL_INCOMPLETE -> statuses.filterValues { it == CaptureStudentStatus.COMPLETE }.keys
            TraditionalOmitPolicy.REPLACE_ZEROS_WITH_ONE -> statuses.keys
        }
        val adjusted = if (exam.omitPolicy == TraditionalOmitPolicy.REPLACE_ZEROS_WITH_ONE) {
            val grading = sessionGrading(exam)
            included.flatMap { studentId ->
                val bySubject = rawByStudent[studentId].orEmpty().associateBy { it.subjectId }
                effectiveSubjects.map { subject ->
                    val existing = bySubject[subject.subjectId]
                    when {
                        existing == null -> syntheticMark(exam, studentId, subject, 1, grading)
                        existing.rawScore == 0 -> syntheticMark(exam, studentId, subject, 1, grading)
                        else -> existing
                    }
                }
            }
        } else {
            rawMarks.filter { it.studentId in included && it.subjectId in expected }
        }
        return AnalysisView(
            subjects = effectiveSubjects,
            marks = adjusted,
            omittedStudents = (students.size - included.size).coerceAtLeast(0),
            excludedSubjects = excludedNames,
        )
    }

    private fun syntheticMark(
        exam: TraditionalExamEntity,
        studentId: UUID,
        subject: TraditionalExamSubjectEntity,
        score: Int,
        grading: GradingConfigDto,
    ): TraditionalMarkEntity = TraditionalMarkEntity().apply {
        this.examId = exam.id
        this.studentId = studentId
        this.subjectId = subject.subjectId
        rawScore = score
        val pct = percentage(score, subject.maxScore)
        percentage = pct
        gradeBand = gradeBand(pct, grading)
        enteredAt = clock.instant()
    }

    private data class AnalysisView(
        val subjects: List<TraditionalExamSubjectEntity>,
        val marks: List<TraditionalMarkEntity>,
        val omittedStudents: Int,
        val excludedSubjects: List<String>,
    )

    private fun gradeTable(exam: TraditionalExamEntity): List<StudentGradeRowDto> {
        val view = analysisView(exam)
        val subjects = view.subjects.associateBy { it.subjectId }
        val grading = sessionGrading(exam)
        val marks = view.marks
        if (marks.isEmpty()) return emptyList()
        return buildGradeRows(exam, subjects, marks, grading, includedOnly = false)
    }

    /**
     * The reportable paper table: raw capture for the finalised exam, with the
     * coordinator's class inclusion applied but **not** the analysis-only omit
     * policy or the 10% subject-column rule. Reports must show every learner's
     * actual marks and put partial learners in the appendix; finalisation must
     * not turn missing marks into 1s or silently replace a partial row with zeros.
     */
    private fun reportGradeTable(exam: TraditionalExamEntity): List<StudentGradeRowDto> {
        val subjects = subjectRepository.findAllByExamIdOrderByOrderIndexAsc(exam.id)
        val subjectMap = subjects.associateBy { it.subjectId }
        val grading = sessionGrading(exam)
        val marks = markRepository.findAllByExamId(exam.id)
        val actual = buildGradeRows(exam, subjectMap, marks, grading, includedOnly = true)
        val present = actual.map { it.studentId }.toSet()
        val included = includedTags(exam)
        val zeroGrade = grading.bands.minByOrNull { it.minPercentage }?.grade
            ?: grading.bands.lastOrNull()?.grade ?: "-"
        val overallZero = grading.overallBands?.minByOrNull { it.minRawScore }?.grade ?: zeroGrade
        val absent = studentsForExam(exam)
            .filter { student ->
                student.id.toString() !in present &&
                    (included.isEmpty() || included.any { it.equals(classTagOf(student, exam), ignoreCase = true) })
            }
            .map { student ->
                StudentGradeRowDto(
                    rank = 0,
                    studentId = student.id.toString(),
                    studentName = student.name,
                    classTag = classTagOf(student, exam),
                    subjects = subjects.map { subject ->
                        TraditionalSubjectResultDto(
                            subjectName = subject.name,
                            rawScore = 0,
                            maxScore = subject.maxScore,
                            percentage = 0.0,
                            grade = zeroGrade,
                            isCombined = subject.subjectType == TraditionalSubjectType.COMBINED,
                        )
                    },
                    totalPercentage = 0.0,
                    totalScore = 0,
                    overallGrade = overallZero,
                )
            }
        return (actual + absent)
            .sortedWith(compareByDescending<StudentGradeRowDto> { it.totalPercentage }.thenBy { it.studentName })
            .mapIndexed { index, row -> row.copy(rank = index + 1) }
    }

    private fun buildGradeRows(
        exam: TraditionalExamEntity,
        subjects: Map<String, TraditionalExamSubjectEntity>,
        marks: List<TraditionalMarkEntity>,
        grading: GradingConfigDto,
        includedOnly: Boolean,
    ): List<StudentGradeRowDto> {
        val students = userRepository.findAllById(marks.map { it.studentId }.distinct()).associateBy { it.id }
        val included = if (includedOnly) includedTags(exam) else emptySet()
        val rows = marks.groupBy { it.studentId }.mapNotNull { (studentId, studentMarks) ->
            val student = students[studentId] ?: return@mapNotNull null
            val tag = classTagOf(student, exam)
            if (included.isNotEmpty() && included.none { it.equals(tag, ignoreCase = true) }) return@mapNotNull null
            val results = studentMarks.mapNotNull { mark ->
                subjects[mark.subjectId]?.let { subjectResult(it, mark, grading) }
            }
            val totalScore = results.sumOf { it.rawScore }
            val totalPercentage = round2(results.sumOf { it.percentage })
            val requiredCount = subjects.values.count { !it.isOptional }
            val optionalCount = subjects.values.count { subject ->
                subject.isOptional && studentMarks.any { it.subjectId == subject.subjectId && it.rawScore > 0 }
            }
            val meanSubjectCount = (requiredCount + optionalCount).coerceAtLeast(1)
            StudentGradeRowDto(
                rank = 0,
                studentId = studentId.toString(),
                studentName = student.name,
                classTag = tag,
                subjects = results,
                totalPercentage = totalPercentage,
                totalScore = totalScore,
                // D17/G1.4: overall level = band of MEAN %, not of the raw score total.
                // Required subjects always count; optional blanks are excluded, so a learner
                // without an optional subject is not penalised.
                overallGrade = TraditionalGradingBands.bandForMean(totalPercentage, meanSubjectCount, grading),
            )
        }
        // The school sheets rank total desc, then name asc, with unique sequential positions
        // (§2.5G); a stable tie-break also makes per-class re-ranking deterministic.
        return rows
            .sortedWith(compareByDescending<StudentGradeRowDto> { it.totalPercentage }.thenBy { it.studentName })
            .mapIndexed { index, row -> row.copy(rank = index + 1) }
    }

    /** Sorts one class by total desc then name asc and assigns 1..n positions (§2.5C). */
    private fun List<StudentGradeRowDto>.rankedWithinClass(): List<StudentGradeRowDto> =
        sortedWith(compareByDescending<StudentGradeRowDto> { it.totalPercentage }.thenBy { it.studentName })
            .mapIndexed { index, row -> row.copy(rank = index + 1) }

    private fun classComparison(exam: TraditionalExamEntity, studentIds: Set<UUID>, percentages: Map<UUID, Double>): Map<String, Double> {
        val students = userRepository.findAllById(studentIds).associateBy { it.id }
        return studentIds.groupBy { classTagOf(students[it] ?: return@groupBy exam.gradeLevel, exam) }
            .mapValues { (_, ids) -> round2(ids.mapNotNull { percentages[it] }.average()) }
    }

    private fun classTagOf(student: UserEntity, exam: TraditionalExamEntity): String {
        val membership = classMembershipRepository.findAllByStudentId(student.id).firstOrNull()
        if (membership != null) {
            teacherClassRepository.findById(membership.classId).orElse(null)?.let { return it.name }
        }
        // A provisioned learner has no membership; the provisioned class link is
        // what tags it correctly in the per-class traditional tables.
        student.provisionedClassId?.let { provisioned ->
            teacherClassRepository.findById(provisioned).orElse(null)?.let { return it.name }
        }
        return student.gradeLevel ?: exam.gradeLevel
    }

    /**
     * The exam grade's class rows (one query), which are the source of a class's teacher
     * and of the subject-teacher attribution (D14).
     */
    private fun teacherClassesForExam(exam: TraditionalExamEntity): List<TeacherClassEntity> {
        val classes = exam.schoolId?.let { teacherClassRepository.findAllBySchoolIdAndIsActiveTrueOrderByNameAsc(it) }
            ?: teacherClassRepository.findAllByGradeLevelAndIsActiveTrueOrderByNameAsc(exam.gradeLevel)
        return classes.filter {
            it.isActive && it.gradeLevel.equals(exam.gradeLevel, ignoreCase = true)
        }
    }

    /**
     * Class teacher display names keyed by normalized class name (F25). The previous
     * implementation queried users where gradeLevel == classTag (e.g. "LION"), which never
     * matched, so the analysis CLASS TEACHER column printed blank. The class row is the
     * authority; deactivated teachers still keep their name on the class, a missing account
     * leaves the cell empty (the renderer omits the clause rather than printing a label).
     */
    private fun classTeacherNames(exam: TraditionalExamEntity): Map<String, String> =
        rawClassTeacherNames(exam).entries.associate { (classTag, name) ->
            TraditionalSubjectTeacherAttribution.normalizeKey(classTag) to name
        }

    /** Class teacher names keyed by the raw class name (the class tag rows carry). */
    private fun rawClassTeacherNames(exam: TraditionalExamEntity): Map<String, String> {
        val classes = teacherClassesForExam(exam)
        if (classes.isEmpty()) return emptyMap()
        val teachers = userRepository.findAllById(classes.mapNotNull { it.teacherUserId }.distinct()).associateBy { it.id }
        return buildMap {
            classes.forEach { cls ->
                val name = teachers[cls.teacherUserId]?.name?.takeIf { it.isNotBlank() } ?: return@forEach
                putIfAbsent(cls.name, name)
            }
        }
    }

    /**
     * D13/D14: one contribution panel per displayed analysis subject in exam order.
     * Combined exam subjects are split into their components, matching the page-1
     * component columns and the class-table footer. The attribution rules live in
     * [TraditionalSubjectTeacherAttribution]; this method batch-loads the class
     * assignments and teacher accounts once, then feeds the complete learners and the
     * page-1 means so the bars reconcile.
     */
    private fun subjectTeacherContributions(
        exam: TraditionalExamEntity,
        subjects: List<TraditionalExamSubjectEntity>,
        complete: List<StudentGradeRowDto>,
        percentagesByStudent: Map<UUID, Map<String, Double>>,
        gradeSubjectMeans: Map<String, Double>,
    ): List<SubjectTeacherContributionDto> {
        val classRows = teacherClassesForExam(exam)
        val teachersById = if (classRows.isEmpty()) {
            emptyMap()
        } else {
            userRepository.findAllById(classRows.mapNotNull { it.teacherUserId }.distinct()).associateBy { it.id }
        }
        val assignments = classRows.mapNotNull { cls ->
            val subjectKey = TraditionalSubjectTeacherAttribution.normalizeSubject(cls.subject)
            if (subjectKey.isEmpty()) return@mapNotNull null
            val teacher = teachersById[cls.teacherUserId]
            TraditionalSubjectTeacherAttribution.Assignment(
                classTag = cls.name,
                subjectKey = subjectKey,
                teacherUserId = teacher?.id,
                teacherName = teacher?.takeIf { it.isActive }?.name
                    ?: TraditionalSubjectTeacherAttribution.FORMER_TEACHER,
                former = teacher == null || !teacher.isActive,
            )
        }
        val rows = complete.map { row ->
            TraditionalSubjectTeacherAttribution.LearnerRow(
                classTag = row.classTag,
                percentages = percentagesByStudent[UUID.fromString(row.studentId)].orEmpty(),
            )
        }
        // One contribution panel per configured subject. Combined subjects use their
        // combined percentage, matching the class-table footer and PDF. Teacher
        // assignments may still name a component, so those remain match keys.
        val panels = subjects.mapNotNull { configured ->
            configured.name.takeIf { it.isNotBlank() }?.let { name ->
                TraditionalSubjectTeacherAttribution.SubjectPanel(
                    subjectId = configured.subjectId,
                    subjectName = name,
                    matchKeys = TraditionalSubjectTeacherAttribution.subjectMatchKeys(
                        name,
                        if (configured.subjectType == TraditionalSubjectType.COMBINED) {
                            subjectComponentDtos(configured).map { it.name }
                        } else {
                            emptyList()
                        },
                    ),
                    gradeMean = gradeSubjectMeans[name] ?: 0.0,
                )
            }
        }
        return TraditionalSubjectTeacherAttribution.build(panels, rows, assignments)
    }

    private fun teacherClassTag(teacherId: UUID): String? =
        teacherClassRepository.findAllByTeacherUserIdAndIsActiveTrueOrderByNameAsc(teacherId).firstOrNull()?.name

    /**
     * Learners a capture scope covers. [target] may be a grade ("Grade 4") or a
     * class name ("Grade 4A") — class teachers select their class, and before F7
     * the server compared that class name to gradeLevel and returned nobody.
     */
    private fun studentsInScope(exam: TraditionalExamEntity, target: String?): List<UserEntity> {
        val all = studentsForExam(exam)
        if (target.isNullOrBlank() || target.equals(exam.gradeLevel, ignoreCase = true)) return all
        val schoolId = exam.schoolId
        val classEntity = if (schoolId != null) {
            teacherClassRepository.findAllBySchoolIdAndIsActiveTrueOrderByNameAsc(schoolId)
                .firstOrNull { it.name.equals(target, ignoreCase = true) && GradeNormalizer.sameGrade(it.gradeLevel, exam.gradeLevel) }
        } else {
            null
        }
        if (classEntity != null) {
            val memberIds = classMembershipRepository.findAllByClassId(classEntity.id)
                .map { it.studentId }
                .toSet()
            return all.filter { it.id in memberIds || it.provisionedClassId == classEntity.id }
        }
        return all.filter { it.gradeLevel.equals(target, ignoreCase = true) }
    }

    private fun studentsForExam(exam: TraditionalExamEntity): List<UserEntity> {
        val schoolId = exam.schoolId
        val grade = exam.gradeLevel
        // Grade labels drift between "5", "Grade 5" and "GRADE 5" depending on how a
        // learner/class was provisioned. Filter through GradeNormalizer so a whole class
        // of roster-only learners never disappears from the capture table.
        val scoped = if (schoolId != null) {
            userRepository.findAllBySchoolIdAndRoleOrderByNameAsc(schoolId, Role.STUDENT)
                .filter { GradeNormalizer.sameGrade(it.gradeLevel, grade) }
        } else {
            userRepository.findAllByRoleAndIsActiveTrue(Role.STUDENT)
                .filter { GradeNormalizer.sameGrade(it.gradeLevel, grade) }
        }
        if (scoped.isNotEmpty()) return scoped.filter { it.isActive }
        val marks = markRepository.findAllByExamId(exam.id).map { it.studentId }.distinct()
        return userRepository.findAllById(marks).filter { it.isActive }
    }

    // ---------------------------------------------------------------- grading

    /** Live grade setting: the config screens and the gradebook, never the session snapshot. */
    private fun gradingFor(gradeLevel: String, schoolId: UUID?): GradingConfigDto =
        gradingConfigService.configFor(gradeLevel, schoolId)

    /**
     * The bands this exam is graded with (D18/decision 20): the snapshot taken when the
     * capture session was created, or the live grade config for a legacy exam that has none.
     * Marks, grade bands, lists and analysis all read this.
     */
    private fun sessionGrading(exam: TraditionalExamEntity): GradingConfigDto =
        gradingConfigService.parseSnapshot(exam.gradingSnapshot)
            ?: gradingFor(exam.gradeLevel, exam.schoolId)

    private fun percentage(raw: Int, max: Int): Double =
        if (max > 0) (raw.toDouble() / max * 100.0).coerceIn(0.0, 100.0) else 0.0

    private fun gradeBand(percentage: Double, config: GradingConfigDto): String =
        gradingConfigService.band(percentage, config)

    // ---------------------------------------------------------------- payload mapping

    private fun examDto(
        exam: TraditionalExamEntity,
        current: CurrentUser? = null,
        // D18: the bands the client pre-fills the session editor with. The detail read passes
        // the effective bands (snapshot else live); list reads use the snapshot only, so a
        // long exam list never issues a grading-config query per legacy exam.
        grading: GradingConfigDto? = gradingConfigService.parseSnapshot(exam.gradingSnapshot),
    ): TraditionalExamDto {
        val confirmations = confirmationRepository.findAllByExamId(exam.id)
        val boundTeachers = boundTeachersByClass(exam)
        val submissionCounts = classSubmissionCounts(exam, boundTeachers, confirmations)
        val frozenTags = frozenClassTags(exam)
        val approvedEdits = editRequestRepository.findAllByExamIdOrderByCreatedAtDesc(exam.id)
            .filter { it.status == TraditionalEditStatus.APPROVED }
        val correctionsCompleted = approvedEdits.isNotEmpty() && frozenTags.isEmpty()
        val correctionStudentIds = approvedEdits.map { it.studentId }.toSet()
        val correctionTags = if (correctionStudentIds.isEmpty()) emptySet() else studentsForExam(exam)
            .filter { it.id in correctionStudentIds }
            .map { classTagOf(it, exam) }
            .toSet()
        val correctionConfirmations = confirmations
            .filter { it.confirmedAt != null && correctionTags.any { tag -> it.gradeLevel.equals(tag, ignoreCase = true) } }
        val lastCorrectionAt = (approvedEdits.mapNotNull { it.reviewedAt } + correctionConfirmations.mapNotNull { it.confirmedAt })
            .maxOrNull()?.toEpochMilli()
        val myClass = if (current != null) {
            val classes = teacherClassesForExam(exam)
            val row = classes.firstOrNull { it.teacherUserId == current.userId }
            row?.let {
                it.name to (classSubmissionAt(
                    exam,
                    confirmations,
                    it,
                    classes.size,
                    boundTeachers[it.id].orEmpty(),
                ) != null)
            }
        } else null
        val boundClassTag = current?.let { caller ->
            captureLockRepository.findByExamIdAndTeacherId(exam.id, caller.userId)
                ?.takeIf { !it.archived }
                ?.classTag
                ?.takeIf { it.isNotBlank() }
        }
        return TraditionalExamDto(
        examId = publicExamId(exam),
        title = exam.title,
        term = exam.term,
        gradeLevel = exam.gradeLevel,
        year = exam.year,
        status = exam.status,
        subjects = subjectRepository.findAllByExamIdOrderByOrderIndexAsc(exam.id).map(::subjectDto),
        maxScore = exam.maxScore,
        autoGenerated = exam.autoGenerated,
        sessionRemarks = exam.sessionRemarks,
        omitPolicy = exam.omitPolicy,
        confirmedByMe = current != null && confirmations
            .any { it.teacherId == current.userId && it.confirmedAt != null },
        submittedAt = current?.let { caller ->
            confirmations
                .firstOrNull { it.teacherId == caller.userId && it.confirmedAt != null }
                ?.confirmedAt?.toEpochMilli()
        },
        submittedClassCount = submissionCounts.first,
        totalClassCount = submissionCounts.second,
        myClassTag = myClass?.first,
        myClassSubmitted = myClass?.second == true,
        boundClassTag = boundClassTag,
        correctionsCompleted = correctionsCompleted,
        lastCorrectionAt = lastCorrectionAt,
        frozenClassTags = frozenTags,
        frozen = frozenTags.isNotEmpty(),
        overrideBy = exam.overrideBy?.toString(),
        overrideReason = exam.overrideReason,
        overrideAt = exam.overrideAt?.toEpochMilli(),
        overrideOutstandingClassTags = jsonTags(exam.overrideOutstandingClassTags).toList(),
        createdAt = exam.createdAt.toEpochMilli(),
        finalizedAt = exam.finalizedAt?.toEpochMilli(),
        finalizedBy = exam.finalizedBy?.toString(),
        coordinatorRemarks = exam.coordinatorRemarks,
        publishedAt = exam.publishedAt?.toEpochMilli(),
        publishedBy = exam.publishedBy?.toString(),
        auditDeadlineAt = exam.auditDeadlineAt?.toEpochMilli(),
        auditWindowMinutes = exam.auditWindowMinutes,
        includedClassTags = includedTags(exam).toList(),
        schoolId = exam.schoolId?.toString(),
        grading = grading,
        )
    }

    /** Submitted class tags vs the grade's active classes, for the coordinator's card. */
    private fun classSubmissionCounts(
        exam: TraditionalExamEntity,
        boundTeachers: Map<UUID, Set<UUID>> = boundTeachersByClass(exam),
        confirmations: List<TraditionalConfirmationEntity> = confirmationRepository.findAllByExamId(exam.id),
    ): Pair<Int, Int> {
        val classes = teacherClassesForExam(exam)
        val submitted = classes.count { cls ->
            classSubmissionAt(exam, confirmations, cls, classes.size, boundTeachers[cls.id].orEmpty()) != null
        }
        return submitted to classes.size
    }

    /**
     * Teachers holding the capture lock for each class. A class is normally captured by
     * another teacher (never its own teacher), so the class owner's id alone cannot
     * decide whether a confirmation submits the register.
     */
    private fun boundTeachersByClass(exam: TraditionalExamEntity): Map<UUID, Set<UUID>> =
        captureLockRepository.findAllByExamId(exam.id)
            .filter { !it.archived }
            .groupBy({ it.classId }, { it.teacherId })
            .mapValues { it.value.toSet() }

    private fun allClassesSubmitted(exam: TraditionalExamEntity): Boolean {
        val (submitted, total) = classSubmissionCounts(exam)
        if (total > 0) return submitted >= total
        // Legacy exams with no class rows fall back to the teacher tally.
        val tally = confirmationTally(exam)
        return tally.total > 0 && tally.confirmed == tally.total
    }

    private fun normalizeConfirmationTarget(
        exam: TraditionalExamEntity,
        current: CurrentUser,
        requested: String,
    ): String {
        if (!requested.equals(exam.gradeLevel, ignoreCase = true)) return requested
        val owned = ownClassTags(current.userId)
        val inExam = teacherClassesForExam(exam).filter { cls -> owned.any { it.equals(cls.name, ignoreCase = true) } }
        return if (inExam.size == 1) inExam.single().name else requested
    }

    /**
     * A confirmation belongs to a class when it names that class and the confirmer is
     * allowed to submit it: the class's own teacher, the teacher bound to it for this
     * capture session, or a coordinator/admin. The teacher-id fallback is only safe on a
     * single-class exam, where a legacy "Grade N" row is unambiguous. In a multi-class
     * exam, a generic grade confirmation must not mark every class or the coordinator's
     * own class as submitted.
     */
    private fun classSubmissionAt(
        exam: TraditionalExamEntity,
        confirmations: List<TraditionalConfirmationEntity>,
        cls: com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity,
        classCount: Int,
        boundTeachers: Set<UUID> = emptySet(),
    ): java.time.Instant? {
        // A teacher with an approved correction for this class may submit the
        // corrected register even when they are not the class teacher of record.
        // Without this, the class stays frozen after the approved edit is re-submitted.
        val approvedRequesters = approvedRequestersForClass(exam, cls.name)
        return confirmations
            .filter { it.confirmedAt != null }
            .filter { row ->
                val namesClass = row.gradeLevel.equals(cls.name, ignoreCase = true)
                val accepted = maySubmitClass(row.teacherId, cls, boundTeachers) || row.teacherId in approvedRequesters
                (namesClass && accepted) ||
                    (classCount == 1 && cls.teacherUserId != null && row.teacherId == cls.teacherUserId)
            }
            .mapNotNull { it.confirmedAt }
            .maxOrNull()
    }

    private fun approvedRequestersForClass(exam: TraditionalExamEntity, classTag: String): Set<java.util.UUID> {
        val studentIds = studentsForExam(exam)
            .filter { classTagOf(it, exam).equals(classTag, ignoreCase = true) }
            .map { it.id }
            .toSet()
        if (studentIds.isEmpty()) return emptySet()
        return editRequestRepository.findAllByExamIdOrderByCreatedAtDesc(exam.id)
            .filter {
                it.status == TraditionalEditStatus.APPROVED &&
                    it.reviewedAt != null &&
                    it.studentId in studentIds
            }
            .map { it.requesterId }
            .toSet()
    }

    private fun maySubmitClass(
        teacherId: java.util.UUID,
        cls: com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity,
        boundTeachers: Set<java.util.UUID>,
    ): Boolean {
        if (cls.teacherUserId != null && teacherId == cls.teacherUserId) return true
        // Peer capture: the teacher holding this class's lock submits the register even
        // though the class teacher of record is someone else.
        if (teacherId in boundTeachers) return true
        val user = userRepository.findById(teacherId).orElse(null) ?: return false
        return user.role == Role.ADMIN || user.subRole == SubRole.GRADE_COORDINATOR || user.subRole == SubRole.ICT_ADMIN
    }

    /**
     * Approved edit batches freeze the affected class until that class has a newer
     * submission. Rows are grouped by batch so one approval is one freeze unit.
     */
    private fun frozenClassTags(exam: TraditionalExamEntity): List<String> {
        val requests = editRequestRepository.findAllByExamIdOrderByCreatedAtDesc(exam.id)
            .filter { it.status == TraditionalEditStatus.APPROVED }
        if (requests.isEmpty()) return emptyList()
        val classes = teacherClassesForExam(exam)
        if (classes.isEmpty()) return emptyList()
        val classByName = classes.associateBy { it.name.lowercase() }
        val tagsByStudent = studentsForExam(exam).associate { it.id to classTagOf(it, exam) }
        val confirmations = confirmationRepository.findAllByExamId(exam.id)
        val boundTeachers = boundTeachersByClass(exam)
        val frozen = linkedSetOf<String>()
        requests.groupBy { it.batchId ?: it.id }.forEach { (_, rows) ->
            val reviewedAt = rows.mapNotNull { it.reviewedAt }.maxOrNull() ?: return@forEach
            val tag = rows.mapNotNull { tagsByStudent[it.studentId] }
                .groupingBy { it }
                .eachCount()
                .maxByOrNull { it.value }
                ?.key
                ?: return@forEach
            val cls = classByName[tag.lowercase()] ?: return@forEach
            val resubmitted = classSubmissionAt(
                exam,
                confirmations,
                cls,
                classes.size,
                boundTeachers[cls.id].orEmpty(),
            )?.isAfter(reviewedAt) == true
            if (!resubmitted) frozen.add(tag)
        }
        return frozen.sorted()
    }

    private fun subjectDto(entity: TraditionalExamSubjectEntity): SubjectConfigDto = SubjectConfigDto(
        subjectId = entity.subjectId,
        name = entity.name,
        maxScore = entity.maxScore,
        type = entity.subjectType,
        components = subjectComponentDtos(entity),
        isOptional = entity.isOptional,
        cbcStrands = parseStringArray(entity.cbcStrands),
    )

    private fun subjectConfigDto(entity: TraditionalSubjectConfigEntity): SubjectConfigDto = SubjectConfigDto(
        subjectId = entity.subjectId,
        name = entity.name,
        maxScore = entity.maxScore,
        type = entity.subjectType,
        components = parseComponents(entity.components),
        isOptional = entity.isOptional,
        cbcStrands = parseStringArray(entity.cbcStrands),
    )

    private fun subjectComponentDtos(entity: TraditionalExamSubjectEntity): List<SubjectComponentDto> =
        parseComponents(entity.components)

    /**
     * [examPublicId] is the id the client knows; the mark id mirrors the client's
     * deterministic "<examId>_<studentId>_<subjectId>" key so a save response
     * replaces the local row instead of inserting a duplicate under the UUID.
     */
    private fun markDto(entity: TraditionalMarkEntity, examPublicId: String): TraditionalMarkDto = TraditionalMarkDto(
        id = examPublicId + "_" + entity.studentId + "_" + entity.subjectId,
        examId = examPublicId,
        studentId = entity.studentId.toString(),
        subjectId = entity.subjectId,
        rawScore = entity.rawScore,
        percentage = entity.percentage?.let { round2(it) },
        gradeBand = entity.gradeBand,
        componentScores = parseComponentScores(entity.componentScores),
        confirmedByTeacher = entity.confirmedByTeacher,
        confirmedAt = entity.confirmedAt?.toEpochMilli(),
        enteredAt = entity.enteredAt.toEpochMilli(),
    )

    private fun studentDto(entity: UserEntity): StudentDto = StudentDto(
        id = entity.id.toString(),
        name = entity.name,
        className = entity.gradeLevel.orEmpty(),
        admissionNumber = entity.studentAdmissionNumber.orEmpty(),
    )

    private fun editRequestDto(entity: TraditionalEditRequestEntity, examPublicId: String): EditRequestDto {
        val exam = examRepository.findById(entity.examId).orElse(null)
        val student = userRepository.findById(entity.studentId).orElse(null)
        val teacher = userRepository.findById(entity.requesterId).orElse(null)
        return EditRequestDto(
            id = entity.id.toString(),
            examId = examPublicId,
            teacherId = entity.requesterId.toString(),
            studentId = entity.studentId.toString(),
            subjectId = entity.subjectId,
            oldScore = entity.oldScore,
            newScore = entity.newScore,
            reason = entity.reason,
            status = entity.status,
            reviewedBy = entity.reviewedBy?.toString(),
            reviewedAt = entity.reviewedAt?.toEpochMilli(),
            coordinatorComment = entity.coordinatorComment,
            createdAt = entity.createdAt.toEpochMilli(),
            batchId = entity.batchId?.toString(),
            studentName = student?.name,
            className = if (exam != null && student != null) classTagOf(student, exam) else null,
            examTitle = exam?.title,
            teacherName = teacher?.name,
        )
    }

    // ---------------------------------------------------------------- persistence helpers

    private fun saveSubjects(examId: UUID, subjects: List<SubjectConfigDto>) {
        subjects.forEachIndexed { index, dto ->
            subjectRepository.save(TraditionalExamSubjectEntity().apply {
                this.examId = examId
                subjectId = dto.subjectId
                name = dto.name
                maxScore = dto.maxScore
                subjectType = dto.type
                isOptional = dto.isOptional
                components = dto.components?.let { mapper.writeValueAsString(it) }
                cbcStrands = dto.cbcStrands.takeIf { it.isNotEmpty() }?.let { mapper.writeValueAsString(it) }
                orderIndex = index
            })
        }
    }

    private fun grantPermission(current: CurrentUser, examId: UUID, studentId: UUID, teacherId: UUID) {
        editPermissionRepository.save(TraditionalEditPermissionEntity().apply {
            this.examId = examId
            this.studentId = studentId
            this.teacherId = teacherId
            grantedBy = current.userId
            grantedAt = clock.instant()
            expiresAt = clock.instant().plus(Duration.ofHours(24))
            used = false
        })
    }

    private fun hasEditPermission(examId: UUID, studentId: UUID, teacherId: UUID): Boolean {
        val now = clock.instant()
        return editPermissionRepository.findAllByExamIdAndStudentIdAndTeacherIdOrderByGrantedAtDesc(examId, studentId, teacherId)
            .any { !it.used && it.expiresAt.isAfter(now) }
    }

    private fun hasAnyEditPermission(examId: UUID, teacherId: UUID): Boolean {
        val now = clock.instant()
        return editPermissionRepository.findAllByExamIdAndTeacherIdOrderByGrantedAtDesc(examId, teacherId)
            .any { !it.used && it.expiresAt.isAfter(now) }
    }

    private fun consumeEditPermission(examId: UUID, studentIds: Set<UUID>, teacherId: UUID) {
        val now = clock.instant()
        val rows = studentIds.flatMap {
            editPermissionRepository.findAllByExamIdAndStudentIdAndTeacherIdOrderByGrantedAtDesc(examId, it, teacherId)
        }.filter { !it.used && it.expiresAt.isAfter(now) }
        rows.forEach { it.used = true }
        editPermissionRepository.saveAll(rows)
    }

    private fun markPermissionUsed(examId: UUID, studentId: UUID, teacherId: UUID) {
        val now = clock.instant()
        editPermissionRepository.findAllByExamIdAndStudentIdAndTeacherIdOrderByGrantedAtDesc(examId, studentId, teacherId)
            .filter { !it.used && it.expiresAt.isAfter(now) }
            .forEach { it.used = true }
        editPermissionRepository.flush()
    }

    // ---------------------------------------------------------------- auth helpers

    /** True when [target] is the caller's own class. */
    private fun isOwnClass(current: CurrentUser, target: String?, examGrade: String? = null): Boolean {
        if (current.role != Role.TEACHER || target.isNullOrBlank()) return false
        return ownClassTags(current.userId).any { it.equals(target, ignoreCase = true) }
    }

    /**
     * School-wide staff may capture a class they happen to teach; a grade coordinator is
     * still a teacher and must capture someone else's register, exactly like a CTeacher.
     */
    private fun canCaptureOwnClass(current: CurrentUser): Boolean {
        if (current.role != Role.TEACHER) return true
        return gradeAuthority.isSchoolWide(user(current))
    }

    private fun ownClassTags(teacherId: UUID): Set<String> =
        teacherClassRepository.findAllByTeacherUserIdAndIsActiveTrueOrderByNameAsc(teacherId)
            .map { it.name }
            .toSet()

    /**
     * Enforces the owner's one-class-per-session rule (findings3.md paper-exams #6): once an
     * ordinary class teacher saves a batch for a class, every later batch in this exam must
     * target the same class. Coordinators and school-wide staff never reach this method.
     *
     * A batch that explicitly names two classes is refused outright. Legacy clients that omit
     * `classId` are resolved from the marked learners' class (the same resolution `classTagOf`
     * uses) only when that is unambiguous; an ambiguous legacy payload is left unlocked rather
     * than guessing a class the teacher did not choose.
     */
    private fun enforceCaptureClassLock(exam: TraditionalExamEntity, teacherId: UUID, entries: List<MarkEntryDto>) {
        val explicit = entries.mapNotNull { entry ->
            entry.classId?.trim()?.takeIf { it.isNotEmpty() }?.let { parseUuid(it, "class id") }
        }.toSet()
        if (explicit.size > 1) {
            throw conflict("Capture one class per session: this batch mixes more than one class")
        }
        val candidates = if (explicit.isNotEmpty()) {
            explicit
        } else {
            val students = userRepository.findAllById(entries.map { parseUuid(it.studentId, "student id") }.distinct())
            val derived = students.mapNotNull { student ->
                classMembershipRepository.findAllByStudentId(student.id).firstOrNull()?.classId
                    ?: student.provisionedClassId
            }.toSet()
            if (derived.size != 1) return
            derived
        }
        val classId = candidates.single()
        val existing = captureLockRepository.findByExamIdAndTeacherId(exam.id, teacherId)
        if (existing == null) {
            captureLockRepository.save(
                TraditionalCaptureLockEntity().apply {
                    this.examId = exam.id
                    this.teacherId = teacherId
                    this.classId = classId
                    classTag = teacherClassRepository.findById(classId).orElse(null)?.name.orEmpty()
                },
            )
            return
        }
        if (existing.classId != classId) {
            val locked = existing.classTag.trim().ifEmpty { "one class" }
            throw conflict(
                "This capture session is locked to " + locked +
                    ". One teacher captures one class per session.",
            )
        }
    }

    private fun requireStaffWriter(current: CurrentUser) {
        if (current.role != Role.TEACHER && current.role != Role.ADMIN) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Staff access required")
        }
    }

    private fun requireStaffReader(current: CurrentUser) {
        if (current.role != Role.TEACHER && current.role != Role.ADMIN) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Staff access required")
        }
    }

    /**
     * Coordinator authority over one exam: a platform admin and the school's ICT admin stay
     * school-wide; a grade coordinator only over an exam of their own grade in their own
     * school. A request for another grade is refused rather than silently narrowed.
     */
    private fun requireCoordinatorForExam(current: CurrentUser, exam: TraditionalExamEntity) {
        if (current.role == Role.ADMIN) return
        val user = user(current)
        if (gradeAuthority.isSchoolWide(user) && gradeAuthority.isInSchool(user, exam.schoolId)) return
        if (current.role == Role.TEACHER && gradeAuthority.isCoordinator(user) &&
            gradeAuthority.isInSchool(user, exam.schoolId) &&
            gradeAuthority.overseesGrade(user, exam.gradeLevel)
        ) {
            return
        }
        throw ApiException(ApiErrorCode.FORBIDDEN, "Coordinator access required for this exam's grade")
    }

    /** Coordinator authority over a grade (subject and grading configuration). */
    private fun requireCoordinatorForGrade(current: CurrentUser, gradeLevel: String?) {
        if (current.role == Role.ADMIN) return
        val user = user(current)
        if (gradeAuthority.isSchoolWide(user)) return
        if (current.role == Role.TEACHER && gradeAuthority.isCoordinator(user) &&
            gradeAuthority.overseesGrade(user, gradeLevel)
        ) {
            return
        }
        throw ApiException(ApiErrorCode.FORBIDDEN, "Coordinator access required for this grade")
    }

    private fun requireCoordinatorForExamId(current: CurrentUser, examId: java.util.UUID) {
        val exam = examRepository.findById(examId).orElse(null)
        if (exam == null) {
            requireCoordinatorForGrade(current, null)
            return
        }
        requireCoordinatorForExam(current, exam)
    }

    /**
     * Only C/TEACHER, GRADE_COORDINATOR and ICT_ADMIN may raise an edit request
     * (spec 10 section 5.3 guard 1 / Appendix A); a plain (sub-role-less) teacher may
     * not. A platform admin is accepted as the tenant-level override.
     */
    /**
     * Who may open a score edit request: any teaching account (a plain subject/class teacher
     * included — a class-owning teacher is exactly who needs this path) and platform admins.
     * [verifyEditRequesterTeaches] still proves the caller actually teaches the affected
     * learner. Grade coordinators are refused in [requestEdit]: they edit directly.
     */
    private fun requireEditRequester(current: CurrentUser) {
        if (current.role == Role.ADMIN) return
        if (current.role == Role.TEACHER) return
        throw ApiException(ApiErrorCode.FORBIDDEN, "Only teaching staff can request a score edit")
    }

    /**
     * The requester must actually teach the affected student: a coordinator is exempt,
     * otherwise the teacher must have entered at least one mark in this exam or own an
     * active class matching the student's class (spec 10 Appendix A).
     */
    private fun verifyEditRequesterTeaches(current: CurrentUser, exam: TraditionalExamEntity, studentId: UUID) {
        if (current.role != Role.TEACHER) return
        if (current.subRole == SubRole.ICT_ADMIN) return
        // A coordinator is exempt for their own grade; outside it they must actually teach
        // the affected learner like any other teacher.
        if (current.subRole == SubRole.GRADE_COORDINATOR) {
            val coordinator = user(current)
            if (gradeAuthority.overseesGrade(coordinator, exam.gradeLevel)) return
        }
        if (markRepository.existsByExamIdAndEnteredBy(exam.id, current.userId)) return
        val student = userRepository.findById(studentId).orElse(null) ?: throw notFound("Student not found")
        val classTag = classTagOf(student, exam)
        if (teacherClassTag(current.userId) != classTag) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "You do not teach this student's class")
        }
    }

    /** Persist the finalized analytics once, so a later read cannot drift from the published state. */
    private fun snapshotAnalytics(exam: TraditionalExamEntity) {
        exam.analyticsSnapshot = runCatching { mapper.writeValueAsString(analyticsFor(exam)) }.getOrNull()
    }

    /** Direct notification route for one capture session (F7-A5). */
    private fun examRoute(exam: TraditionalExamEntity): String = "exam_status/" + publicExamId(exam)

    private fun examRoute(examId: UUID): String = "exam_status/" + publicExamId(examId)

    /**
     * Tells the class teachers of the grade that a coordinator has opened a capture
     * session. This is the "broadcasted to all class teachers" half of the owner's
     * session-creation flow; without it the exam existed but nobody was told to capture it.
     */
    private fun broadcastSession(exam: TraditionalExamEntity, creator: UserEntity) {
        val schoolId = exam.schoolId ?: return
        val teachers = userRepository.findAllBySchoolIdAndIsActiveTrueOrderByNameAsc(schoolId)
            .filter { it.isActive && it.role == Role.TEACHER }
        val classTeacherIds = teacherClassRepository.findAllBySchoolIdAndIsActiveTrueOrderByNameAsc(schoolId)
            .filter { it.gradeLevel.equals(exam.gradeLevel, ignoreCase = true) }
            .map { it.teacherUserId }
            .toSet()
        // Recipients are the grade's class teachers and its one coordinator; a coordinator
        // from another grade is not told about this grade's session.
        val recipients = teachers.filter { teacher ->
            teacher.id != creator.id &&
                (teacher.id in classTeacherIds ||
                    teacher.gradeLevel.equals(exam.gradeLevel, ignoreCase = true))
        }
        recipients.forEach { teacher ->
            notify(
                userId = teacher.id,
                title = "New paper exam session: " + exam.title,
                message = (exam.sessionRemarks ?: "Capture scores for " + exam.title + ".") +
                    " Open Paper Exams to enter and submit your class marks.",
                route = examRoute(exam),
                label = "Open paper exams",
                urgency = "HIGH",
                priority = "HIGH",
            )
        }
    }

    /** After finalize the coordinator and every school ICT admin get the analytics report signal. */
    private fun notifyAnalyticsCompleted(exam: TraditionalExamEntity, current: CurrentUser) {
        val schoolId = exam.schoolId
        val recipients = linkedSetOf(current.userId)
        if (schoolId != null) {
            userRepository.findAllBySchoolIdAndIsActiveTrueOrderByNameAsc(schoolId)
                .filter { it.isActive && it.subRole == SubRole.ICT_ADMIN }
                .forEach { recipients += it.id }
        }
        recipients.forEach { userId ->
            notify(
                userId = userId,
                title = "Analytics have been completed",
                message = exam.title + " was finalized. Review the analytics, download reports or publish the results.",
                route = examRoute(exam),
                label = "Open paper exams",
                urgency = "HIGH",
                priority = "HIGH",
            )
        }
    }

    /** The review panel's "edited by grade coordinator" responsibility message to the class teacher. */
    private fun notifyCoordinatorReviewEdits(
        exam: TraditionalExamEntity,
        saved: List<TraditionalMarkEntity>,
        coordinator: UserEntity,
    ) {
        val schoolId = exam.schoolId ?: return
        val classes = teacherClassRepository.findAllBySchoolIdAndIsActiveTrueOrderByNameAsc(schoolId)
            .associateBy { it.name.lowercase() }
        saved.map { it.studentId }.distinct().forEach { studentId ->
            val student = userRepository.findById(studentId).orElse(null) ?: return@forEach
            val classTag = classTagOf(student, exam)
            val classTeacher = classes[classTag.lowercase()]?.teacherUserId
                ?.let { userRepository.findById(it).orElse(null) } ?: return@forEach
            if (classTeacher.id == coordinator.id) return@forEach
            notify(
                userId = classTeacher.id,
                title = "Score edited by grade coordinator",
                message = "The scores for " + student.name + " were edited by the grade coordinator (" +
                    coordinator.name + "). Please review the exam.",
                route = examRoute(exam),
                label = "Open exam",
                urgency = "HIGH",
                priority = "HIGH",
            )
        }
    }

    /** Audited ICT-admin correction of a published score, with the required fan-out. */
    private fun recordPublishedEdits(
        exam: TraditionalExamEntity,
        operator: UserEntity,
        changes: List<Triple<UUID, Int, Int>>,
    ) {
        val students = userRepository.findAllById(changes.map { it.first }.distinct()).associateBy { it.id }
        val classes = teacherClassesForExam(exam)
        val ictAdmins = exam.schoolId?.let {
            userRepository.findAllBySchoolIdAndSubRoleAndIsActiveTrue(it, SubRole.ICT_ADMIN)
        } ?: emptyList()
        changes.forEach { (studentId, oldScore, newScore) ->
            val student = students[studentId]
            val tag = student?.let { classTagOf(it, exam) }
            val classTeacherId = classes.firstOrNull { it.name.equals(tag, ignoreCase = true) }?.teacherUserId
            publishedEditRepository.save(TraditionalPublishedEditEntity().apply {
                this.examId = exam.id
                this.studentId = studentId
                actorId = operator.id
                this.oldScore = oldScore
                this.newScore = newScore
                editedAt = clock.instant()
                notifiedLearner = student != null
                notifiedClassTeacher = classTeacherId != null
                notifiedIctAdmins = ictAdmins.isNotEmpty()
            })
            val detail = exam.title + ": " + oldScore + " to " + newScore
            if (student != null) {
                // Account unification: the learner account is the guardian inbox.
                notify(student.id, "Published score corrected", detail, examRoute(exam), "View results", "HIGH", "HIGH")
            }
            if (classTeacherId != null) {
                notify(classTeacherId, "Published score corrected by ICT admin",
                    detail + " for " + (student?.name ?: "a learner"), examRoute(exam), "Review exam", "HIGH", "HIGH")
            }
            ictAdmins.filter { it.id != operator.id }.forEach { admin ->
                notify(admin.id, "Published score corrected by ICT admin", detail, examRoute(exam), "Review exam", "NORMAL", "NORMAL")
            }
        }
    }

    private fun notify(
        userId: UUID,
        title: String,
        message: String,
        route: String?,
        label: String?,
        urgency: String,
        priority: String,
    ) {
        notificationService.notifyUser(
            userId = userId,
            title = title,
            message = message,
            type = NotificationType.EXAM,
            urgency = NotificationUrgency.valueOf(urgency),
            priority = NotificationPriority.valueOf(priority),
            actionRoute = route,
            actionLabel = label,
        )
    }

    private fun fanOutResults(exam: TraditionalExamEntity, included: Set<String> = emptySet()) {
        // Publish only the learners who survive the coordinator's finalize policy;
        // an omitted learner must not receive a report for marks left out of analysis.
        val studentIds = analysisView(exam).marks.map { it.studentId }.distinct()
        val students = userRepository.findAllById(studentIds)
            .filter { included.isEmpty() || included.contains(classTagOf(it, exam)) }
        for (student in students) {
            notify(student.id, "Results Ready: " + exam.title, "Your " + exam.title + " results are ready. Tap to view and download your report.", "exam_results/" + exam.id, "View Results", "HIGH", "HIGH")
        }
        // Account unification: the learner's own account is the guardian inbox. No
        // separate PARENT account is notified (legacy aliases are not a second family).
        return
    }

    private fun canonicalGrade(raw: String?): String {
        val key = GradeNormalizer.canonicalKey(raw)
        return if (key != null) "Grade " + key else (raw ?: "").trim()
    }

    private fun schoolId(current: CurrentUser, raw: String?): UUID? {
        val actor = user(current)
        val requested = raw?.takeIf { it.isNotBlank() }?.let { parseUuidOrNull(it) }
        if (requested == null) return actor.schoolId
        if (actor.role != Role.ADMIN && requested != actor.schoolId) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "You can only configure your own school")
        }
        return requested
    }

    // ---------------------------------------------------------------- json helpers

    /** Class tags included in finalisation; empty means "all submitted classes" (legacy). */
    private fun includedTags(exam: TraditionalExamEntity): Set<String> =
        jsonTags(exam.includedClassTags)

    private fun jsonTags(raw: String?): Set<String> {
        val node = runCatching { mapper.readTree(raw) }.getOrNull() ?: return emptySet()
        if (!node.isArray) return emptySet()
        return (0 until node.size()).mapNotNull { node.get(it)?.asString() }.toSet()
    }

    private fun parseComponents(json: String?): List<SubjectComponentDto> {
        if (json.isNullOrBlank()) return emptyList()
        val node = runCatching { mapper.readTree(json) }.getOrNull() ?: return emptyList()
        if (!node.isArray) return emptyList()
        return (0 until node.size()).mapNotNull { i ->
            val item = node.get(i)
            val id = item.get("componentId")?.asString() ?: return@mapNotNull null
            SubjectComponentDto(
                componentId = id,
                name = item.get("name")?.asString() ?: id,
                maxScore = item.get("maxScore")?.intValue() ?: 0,
                weight = item.get("weight")?.doubleValue() ?: 1.0,
                cbcStrands = item.get("cbcStrands")?.let { node ->
                    if (node.isArray) (0 until node.size()).mapNotNull { node.get(it)?.asString()?.takeIf { s -> s.isNotBlank() } } else emptyList()
                }.orEmpty(),
            )
        }
    }

    private fun parseStringArray(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        val node = runCatching { mapper.readTree(json) }.getOrNull() ?: return emptyList()
        if (!node.isArray) return emptyList()
        return (0 until node.size()).mapNotNull { node.get(it)?.asString()?.takeIf { s -> s.isNotBlank() } }
    }

    private fun parseComponentScores(json: String?): Map<String, Int> {
        if (json.isNullOrBlank()) return emptyMap()
        val node = runCatching { mapper.readTree(json) }.getOrNull() ?: return emptyMap()
        if (!node.isObject) return emptyMap()
        return node.properties().associate { it.key to (it.value.intValue()) }
    }

    private fun validateSubjects(subjects: List<SubjectConfigDto>) {
        subjects.forEach { subject ->
            if (subject.maxScore <= 0) throw invalidArgument("Subject " + subject.name + " needs a positive maxScore")
            if (subject.type == TraditionalSubjectType.COMBINED && subject.components.isNullOrEmpty()) {
                throw invalidArgument("Combined subject " + subject.name + " needs components")
            }
        }
    }

    private fun ensureTransitionAllowed(exam: TraditionalExamEntity, target: TraditionalExamStatus) {
        val order = TraditionalExamStatus.entries
        if (order.indexOf(target) < order.indexOf(exam.status)) throw conflict("Cannot move exam backwards to " + target)
    }

    /** True when the exam has already reached [status] in the lifecycle order. */
    private fun orderAtLeast(exam: TraditionalExamEntity, status: TraditionalExamStatus): Boolean =
        TraditionalExamStatus.entries.indexOf(exam.status) >= TraditionalExamStatus.entries.indexOf(status)

    private fun enumOr(values: List<TraditionalExamStatus>, raw: String, label: String): TraditionalExamStatus =
        values.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) }
            ?: throw invalidArgument("Unknown " + label + ": " + raw)

    private fun parseUuid(raw: String, label: String): UUID =
        runCatching { UUID.fromString(raw) }.getOrNull() ?: throw invalidArgument(label + " is not a valid identifier")

    private fun parseUuidOrNull(raw: String): UUID? = runCatching { UUID.fromString(raw) }.getOrNull()

    private fun round2(value: Double): Double = (value * 100).roundToInt() / 100.0
}
