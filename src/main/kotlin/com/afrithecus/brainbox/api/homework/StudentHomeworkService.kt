package com.afrithecus.brainbox.api.homework

import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.common.domain.GradeNormalizer
import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.common.error.conflict
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.exams.AutoGrader
import com.afrithecus.brainbox.api.exams.QuestionCodec
import com.afrithecus.brainbox.api.exams.entity.ExamEntity
import com.afrithecus.brainbox.api.exams.entity.ExamSubmissionEntity
import com.afrithecus.brainbox.api.exams.model.ExamScope
import com.afrithecus.brainbox.api.exams.model.ExamStatus
import com.afrithecus.brainbox.api.exams.repository.ExamRepository
import com.afrithecus.brainbox.api.exams.repository.ExamSubmissionRepository
import com.afrithecus.brainbox.api.homework.entity.HomeworkEntity
import com.afrithecus.brainbox.api.homework.entity.HomeworkQuestionEntity
import com.afrithecus.brainbox.api.homework.entity.HomeworkSubmissionEntity
import com.afrithecus.brainbox.api.homework.model.GradingMode
import com.afrithecus.brainbox.api.homework.model.SubmissionStatus
import com.afrithecus.brainbox.api.homework.model.SubmissionType
import com.afrithecus.brainbox.api.homework.repository.HomeworkQuestionRepository
import com.afrithecus.brainbox.api.homework.repository.HomeworkRepository
import com.afrithecus.brainbox.api.homework.repository.HomeworkSubmissionRepository
import com.afrithecus.brainbox.api.homework.web.LinkedExamSubmissionPayload
import com.afrithecus.brainbox.api.homework.web.StudentHomeworkPayload
import com.afrithecus.brainbox.api.homework.web.StudentHomeworkQuestionPayload
import com.afrithecus.brainbox.api.homework.web.StudentHomeworkQuestionResultPayload
import com.afrithecus.brainbox.api.homework.web.StudentSubmitRequest
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.notification.NotificationService
import com.afrithecus.brainbox.api.notification.model.NotificationType
import com.afrithecus.brainbox.api.notification.model.NotificationUrgency
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.util.UUID

/**
 * Student homework surface: my assignments (class roster + targeted ids) and
 * submissions (FREE_TEXT / CHECKLIST / OFFLINE hand-in / question sets).
 */
@Service
class StudentHomeworkService(
    private val homeworkRepository: HomeworkRepository,
    private val submissionRepository: HomeworkSubmissionRepository,
    private val membershipRepository: ClassMembershipRepository,
    private val teacherService: TeacherHomeworkService,
    private val questionRepository: HomeworkQuestionRepository,
    private val examRepository: ExamRepository,
    private val examSubmissionRepository: ExamSubmissionRepository,
    private val autoGrader: AutoGrader,
    private val notifications: NotificationService,
    private val codec: QuestionCodec,
    private val mapper: ObjectMapper,
    private val clock: Clock,
) {

    @Transactional(readOnly = true)
    fun myHomework(student: UserEntity, schoolId: String? = null, grade: String? = null, classId: String? = null): List<StudentHomeworkPayload> {
        requireStudent(student)
        val myClassIds = membershipRepository.findAllByStudentId(student.id).map { it.classId }.toSet()
        if (myClassIds.isEmpty()) return emptyList()
        val gradeKey = GradeNormalizer.canonicalKey(grade)
        val visible = homeworkRepository.findAllByIsDraftFalseAndIsActiveTrue()
            .filter { hw ->
                hw.classId in myClassIds && isAssigned(hw, student.id) &&
                    (classId.isNullOrBlank() || hw.classId.toString() == classId) &&
                    (schoolId.isNullOrBlank() || hw.schoolId == null || hw.schoolId.toString() == schoolId) &&
                    (gradeKey == null || hw.gradeLevel == gradeKey)
            }
            .sortedBy { it.dueDate }
        return visible.map { hw -> studentPayload(hw, student.id) }
    }

    @Transactional(readOnly = true)
    fun detail(student: UserEntity, homeworkId: String): StudentHomeworkPayload {
        requireStudent(student)
        val hw = findVisible(student, homeworkId)
        return studentPayload(hw, student.id)
    }

    @Transactional
    fun submit(student: UserEntity, homeworkId: String, request: StudentSubmitRequest): StudentHomeworkPayload {
        requireStudent(student)
        val hw = findVisible(student, homeworkId)
        validateContent(hw, request)
        val existing = submissionRepository.findByHomeworkIdAndStudentId(hw.id, student.id)
        val clientId = request.clientSubmissionId?.takeIf { it.isNotBlank() }
        // Offline replay of the same attempt is a no-op.
        if (existing != null && clientId != null && existing.clientSubmissionId == clientId) {
            return studentPayload(hw, student.id)
        }
        if (existing != null && isLocked(hw, existing)) {
            throw conflict("Homework already graded; ask your teacher to return it before resubmitting")
        }
        val linked = linkedExamSubmission(hw, student)
        if (hw.submissionType == SubmissionType.EXAM_QUESTION_SET || hw.submissionType == SubmissionType.PRACTICE_PAPER_REVIEW) {
            val linkedRef = hw.relatedExamId
            val inlineQuestions = questionRepository.findAllByHomeworkIdOrderByOrderIndexAsc(hw.id)
            if (!linkedRef.isNullOrBlank() && linked == null) {
                throw conflict("Complete the linked exam first, then submit this homework")
            }
            if (linkedRef.isNullOrBlank() && inlineQuestions.isEmpty() && hw.submissionType == SubmissionType.EXAM_QUESTION_SET) {
                throw conflict("This homework has no questions to submit")
            }
        }
        val submission = (existing ?: HomeworkSubmissionEntity().apply {
            this.homeworkId = hw.id
            this.studentId = student.id
        }).apply {
            submissionText = request.submissionText?.takeIf { it.isNotBlank() }
            attachmentUrl = request.attachmentUrl?.takeIf { it.isNotBlank() }
            checklistAnswers = checklistIndices(request)?.let { mapper.writeValueAsString(it) }
            answersJson = request.answers?.let { mapper.writeValueAsString(it) }
            linkedExamSubmissionId = linked?.id
            clientSubmissionId = clientId ?: existing?.clientSubmissionId
            status = SubmissionStatus.PENDING
            grade = null
            submittedAt = clock.instant()
            updatedAt = clock.instant()
        }
        autoGradeIfQuestionSet(hw, submission, request, linked)
        submissionRepository.save(submission)
        notifyTeacherSubmitted(hw, student)
        return studentPayload(hw, student.id)
    }

    private fun checklistIndices(request: StudentSubmitRequest): List<Int>? =
        request.checklistAnswers
            ?: request.answerNotes?.split(",")?.mapNotNull { it.trim().toIntOrNull() }?.takeIf { it.isNotEmpty() }

    // ------------------------------------------------------------ internals

    private fun requireStudent(user: UserEntity) {
        if (user.role != Role.STUDENT) throw ApiException(ApiErrorCode.FORBIDDEN, "Student access only")
    }

    private fun findVisible(student: UserEntity, homeworkId: String): HomeworkEntity {
        val hw = homeworkRepository.findById(homeworkId).orElse(null)
            ?: throw notFound("Homework not found")
        val myClassIds = membershipRepository.findAllByStudentId(student.id).map { it.classId }.toSet()
        val visible = !hw.isDraft && hw.isActive && hw.classId in myClassIds && isAssigned(hw, student.id)
        if (!visible) throw notFound("Homework not found")
        return hw
    }

    private fun isAssigned(hw: HomeworkEntity, studentId: UUID): Boolean {
        val targeted = codec.parseList(hw.assignedStudentIds)
        return targeted.isNullOrEmpty() || targeted.contains(studentId.toString())
    }

    private fun validateContent(hw: HomeworkEntity, request: StudentSubmitRequest) {
        when (hw.submissionType) {
            SubmissionType.FREE_TEXT ->
                if (request.submissionText.isNullOrBlank() && request.attachmentUrl.isNullOrBlank()) {
                    throw invalidArgument("A FREE_TEXT submission needs text or an attachment")
                }
            SubmissionType.CHECKLIST -> {
                val items = codec.parseList(hw.checklistItems) ?: emptyList()
                val answers = checklistIndices(request) ?: emptyList()
                if (answers.isEmpty() || answers.any { it < 0 || it >= items.size }) {
                    throw invalidArgument("checklist answers must reference 1-" + items.size + " items")
                }
            }
            SubmissionType.OFFLINE_PHYSICAL_HANDIN -> {
                // physical hand-ins: submittedAt is the canonical signal; no text expected
                request.submissionText?.let { if (it.isNotBlank()) throw invalidArgument("Physical hand-ins do not take text") }
            }
            SubmissionType.EXAM_QUESTION_SET -> {
                request.answers?.let { if (!it.isObject) throw invalidArgument("Question-set answers must be an object") }
            }
            else -> { /* PRACTICE_PAPER_REVIEW content arrives with practice-paper flows */ }
        }
    }

    private fun studentPayload(hw: HomeworkEntity, studentId: UUID): StudentHomeworkPayload {
        val submission = submissionRepository.findByHomeworkIdAndStudentId(hw.id, studentId)
        val released = submission != null && (submission.status == SubmissionStatus.RETURNED || gradeVisible(hw, submission))
        val questions = if (hw.submissionType == SubmissionType.EXAM_QUESTION_SET) {
            questionRepository.findAllByHomeworkIdOrderByOrderIndexAsc(hw.id).map { q ->
                StudentHomeworkQuestionPayload(
                    id = q.clientId ?: q.id.toString(),
                    text = q.text,
                    type = q.qType.name,
                    options = codec.parseList(q.options),
                    points = q.points,
                )
            }
        } else {
            null
        }
        val results = if (released) studentQuestionResults(hw, submission) else null
        return StudentHomeworkPayload(
            id = hw.id,
            title = hw.title,
            description = hw.description,
            subject = hw.subject,
            dueDate = hw.dueDate.toEpochMilli(),
            teacherId = hw.teacherId.toString(),
            teacherName = hw.teacherName,
            studentId = if (submission != null) studentId.toString() else null,
            status = studentStatus(hw, submission),
            grade = if (released && gradeVisible(hw, submission)) submission?.grade else null,
            feedback = if (released) submission?.feedback else null,
            type = hw.submissionType.name,
            relatedDocumentId = hw.relatedDocumentId,
            relatedExamId = hw.relatedExamId,
            relatedMaterialId = hw.relatedMaterialId,
            relatedPaperCode = hw.relatedPaperCode,
            questionSetId = when (hw.submissionType) {
                SubmissionType.EXAM_QUESTION_SET -> hw.relatedExamId ?: hw.relatedDocumentId
                SubmissionType.PRACTICE_PAPER_REVIEW -> hw.relatedExamId
                else -> null
            },
            submissionText = submission?.submissionText,
            taskSteps = codec.parseList(hw.checklistItems),
            answerNotes = submission?.checklistAnswers?.let { joinIndices(it) },
            attachmentUrl = submission?.attachmentUrl,
            questions = questions,
            questionResults = results,
            linkedExam = if (released) linkedExamPayload(hw, submission) else null,
            schoolId = hw.schoolId?.toString().orEmpty(),
            classId = hw.classId.toString(),
            scope = hw.scope.name,
            gradeLevel = hw.gradeLevel.takeIf { it > 0 }?.toString(),
            assignedStudentIds = codec.parseList(hw.assignedStudentIds) ?: emptyList(),
            gradingMode = hw.gradingMode?.name,
            cbcStrandTag = hw.cbcStrandTag,
            clientSubmissionId = submission?.clientSubmissionId,
        )
    }

    /** PENDING (no submission) | SUBMITTED | GRADED | RETURNED. */
    private fun studentStatus(hw: HomeworkEntity, submission: HomeworkSubmissionEntity?): String = when {
        submission == null -> "PENDING"
        submission.status == SubmissionStatus.RETURNED -> "RETURNED"
        gradeVisible(hw, submission) -> SubmissionStatus.GRADED.name
        else -> "SUBMITTED"
    }

    /** AUTO_POST_COMPLETION hides the grade until the due date passes. */
    private fun gradeVisible(hw: HomeworkEntity, submission: HomeworkSubmissionEntity): Boolean {
        if (submission.grade == null) return false
        val autoPost = hw.gradingMode == GradingMode.AUTO_POST_COMPLETION
        return !autoPost || !hw.dueDate.isAfter(clock.instant())
    }

    private fun joinIndices(json: String): String? =
        runCatching { mapper.readTree(json) }.getOrNull()
            ?.takeIf { it.isArray }
            ?.let { node -> (0 until node.size()).joinToString(",") { node.get(it).asString() } }

    private fun isLocked(hw: HomeworkEntity, submission: HomeworkSubmissionEntity): Boolean {
        if (submission.status == SubmissionStatus.GRADED) return true
        val autoPost = hw.gradingMode == GradingMode.AUTO_POST_COMPLETION
        return autoPost && submission.grade != null && !hw.dueDate.isAfter(clock.instant())
    }

    private fun linkedExamSubmission(hw: HomeworkEntity, student: UserEntity): ExamSubmissionEntity? {
        val ref = hw.relatedExamId?.takeIf { it.isNotBlank() } ?: return null
        val exam = findExam(ref) ?: return null
        if (exam.status != ExamStatus.PUBLISHED) return null
        val visible = when (exam.scope) {
            ExamScope.GLOBAL -> true
            ExamScope.PERSONAL -> exam.ownerUserId == student.id
            ExamScope.SCHOOL, ExamScope.SCHOOL_GRADE_CLASS ->
                exam.schoolId != null && exam.schoolId == student.schoolId &&
                    (exam.classId == null || membershipRepository.findByClassIdAndStudentId(exam.classId!!, student.id) != null)
        }
        if (!visible) return null
        return examSubmissionRepository.findByUserIdAndExamId(student.id, exam.id)
    }

    private fun autoGradeIfQuestionSet(
        hw: HomeworkEntity,
        submission: HomeworkSubmissionEntity,
        request: StudentSubmitRequest,
        linked: ExamSubmissionEntity?,
    ) {
        if (hw.submissionType != SubmissionType.EXAM_QUESTION_SET &&
            hw.submissionType != SubmissionType.PRACTICE_PAPER_REVIEW
        ) return
        val questions = questionRepository.findAllByHomeworkIdOrderByOrderIndexAsc(hw.id)
        if (linked != null) {
            submission.linkedExamSubmissionId = linked.id
            if (hw.gradingMode == GradingMode.AUTO_IMMEDIATE) {
                submission.status = SubmissionStatus.GRADED
                submission.grade = linked.percentage
                submission.gradedAt = clock.instant()
            } else if (hw.gradingMode == GradingMode.AUTO_POST_COMPLETION) {
                submission.status = SubmissionStatus.PENDING
                submission.grade = linked.percentage
            }
        }
        if (hw.submissionType == SubmissionType.PRACTICE_PAPER_REVIEW) return
        if (questions.isEmpty()) return
        val answers = request.answers ?: return
        var score = 0
        val total = questions.sumOf { it.points }
        questions.forEach { q ->
            val value = answers.get(q.id.toString()) ?: answers.get(q.clientId ?: "")
            val outcome = autoGrader.grade(q.qType, q.correctAnswer, null, q.points, value)
            score += outcome.pointsEarned
        }
        val percentage = if (total > 0) (score * 100.0 / total).toInt() else 0
        when (hw.gradingMode) {
            GradingMode.AUTO_IMMEDIATE -> {
                submission.status = SubmissionStatus.GRADED
                submission.grade = percentage
                submission.gradedAt = clock.instant()
            }
            GradingMode.AUTO_POST_COMPLETION -> {
                // keep PENDING; grade reveals when the due date passes
                submission.status = SubmissionStatus.PENDING
                submission.grade = percentage
            }
            else -> { /* MANUAL: teacher grades */ }
        }
    }

    private fun studentQuestionResults(
        hw: HomeworkEntity,
        submission: HomeworkSubmissionEntity?,
    ): List<StudentHomeworkQuestionResultPayload>? {
        if (submission == null) return null
        val answers = submission.answersJson?.let { raw -> runCatching { mapper.readTree(raw) }.getOrNull() } ?: return null
        val questions = questionRepository.findAllByHomeworkIdOrderByOrderIndexAsc(hw.id)
        if (questions.isEmpty()) return null
        return questions.map { q ->
            val value = answers.get(q.id.toString()) ?: answers.get(q.clientId ?: "")
            val outcome = autoGrader.grade(q.qType, q.correctAnswer, null, q.points, value)
            StudentHomeworkQuestionResultPayload(
                questionId = q.clientId ?: q.id.toString(),
                questionText = q.text,
                userAnswer = value?.let(::answerText),
                isCorrect = outcome.isCorrect,
                pointsEarned = outcome.pointsEarned,
                points = q.points,
                requiresReview = !autoGrader.isAutoGradable(q.qType),
            )
        }
    }

    private fun linkedExamPayload(hw: HomeworkEntity, submission: HomeworkSubmissionEntity?): LinkedExamSubmissionPayload? {
        if (submission == null) return null
        val ref = hw.relatedExamId?.takeIf { it.isNotBlank() } ?: return null
        val exam = findExam(ref) ?: return null
        val examSubmission = submission.linkedExamSubmissionId?.let { examSubmissionRepository.findById(it).orElse(null) }
            ?: examSubmissionRepository.findByUserIdAndExamId(submission.studentId, exam.id)
            ?: return null
        return LinkedExamSubmissionPayload(
            examId = exam.id.toString(),
            examTitle = exam.title,
            submissionId = examSubmission.id.toString(),
            score = examSubmission.score,
            totalPoints = examSubmission.totalPoints,
            percentage = examSubmission.percentage,
            submittedAt = examSubmission.submittedAt.toEpochMilli(),
        )
    }

    private fun findExam(raw: String): ExamEntity? {
        val id = runCatching { UUID.fromString(raw) }.getOrNull()
        return if (id != null) {
            examRepository.findById(id).orElse(null) ?: examRepository.findByClientId(raw)
        } else {
            examRepository.findByClientId(raw)
        }
    }

    private fun answerText(node: JsonNode): String = when {
        node.isValueNode -> node.asString()
        node.isArray -> (0 until node.size()).joinToString(", ") { node.get(it).asString() }
        node.isObject -> node.properties().joinToString(", ") { it.key + ": " + it.value.asString() }
        else -> node.toString()
    }

    private fun notifyTeacherSubmitted(hw: HomeworkEntity, student: UserEntity) {
        runCatching {
            notifications.notifyUser(
                userId = hw.teacherId,
                title = "Homework submitted: " + hw.title,
                message = student.name + " submitted their work. Open the submission to grade it.",
                type = NotificationType.HOMEWORK,
                urgency = NotificationUrgency.NORMAL,
                actionRoute = "teacher-homework-submissions/" + hw.id,
                actionLabel = "Open submissions",
                metadata = mapOf("kind" to "homework_submitted", "homeworkId" to hw.id),
            )
        }
    }
}
