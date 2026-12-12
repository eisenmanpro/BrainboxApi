package com.afrithecus.brainbox.api.exams

import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.content.ContentProvenanceService
import com.afrithecus.brainbox.api.content.figure.FigureSpecs
import com.afrithecus.brainbox.api.exams.admin.ExamAuthoringService
import com.afrithecus.brainbox.api.exams.entity.ExamEntity
import com.afrithecus.brainbox.api.exams.entity.ExamQuestionEntity
import com.afrithecus.brainbox.api.exams.entity.ExamSubmissionEntity
import com.afrithecus.brainbox.api.exams.model.ExamScope
import com.afrithecus.brainbox.api.exams.model.ExamStatus
import com.afrithecus.brainbox.api.exams.model.ExamType
import com.afrithecus.brainbox.api.exams.repository.ExamRepository
import com.afrithecus.brainbox.api.exams.repository.ExamSubmissionRepository
import com.afrithecus.brainbox.api.exams.web.DocumentItem
import com.afrithecus.brainbox.api.exams.web.DocumentSourcePayload
import com.afrithecus.brainbox.api.exams.web.ExamContentPayload
import com.afrithecus.brainbox.api.exams.web.ExamContentQuestionPayload
import com.afrithecus.brainbox.api.exams.web.ExamCoverPayload
import com.afrithecus.brainbox.api.exams.web.ExamDiagramPayload
import com.afrithecus.brainbox.api.exams.web.ExamResultPayload
import com.afrithecus.brainbox.api.exams.web.ExamSectionPayload
import com.afrithecus.brainbox.api.exams.web.MarkingSchemePayload
import com.afrithecus.brainbox.api.exams.web.PracticePaperAttemptRequest
import com.afrithecus.brainbox.api.exams.web.QuestionResultPayload
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Instant
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Practice-paper discovery and server-graded attempt recording (doc 02 §5).
 *
 * Learner content never carries answer keys. Raw answers are graded here against
 * the stored keys, so the client cannot choose its own score or inspect the
 * marking scheme while working. Teacher previews use [teacherContent], which
 * applies the same scope rules but is role-gated to staff.
 */
@Service
class PracticePaperService(
    private val examRepository: ExamRepository,
    private val submissionRepository: ExamSubmissionRepository,
    private val userRepository: UserRepository,
    private val authoringService: ExamAuthoringService,
    private val schoolRepository: SchoolRepository,
    private val objectMapper: ObjectMapper,
    private val provenanceService: ContentProvenanceService,
    private val autoGrader: AutoGrader,
    private val resultProjector: ExamResultProjector,
    private val clock: Clock,
) {

    @Transactional(readOnly = true)
    fun list(userId: UUID, subject: String?, grade: String? = null): List<DocumentItem> =
        visiblePracticePapers(userId)
            .filter { subject == null || it.subject.equals(subject, ignoreCase = true) }
            .filter { matchesGrade(it.gradeLevel, grade) }
            .sortedBy { it.title.lowercase() }
            .map(::toDocumentItem)

    @Transactional(readOnly = true)
    fun search(userId: UUID, query: String): List<DocumentItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return visiblePracticePapers(userId)
            .filter { it.title.contains(q, ignoreCase = true) || it.subject.contains(q, ignoreCase = true) }
            .sortedBy { it.title.lowercase() }
            .map(::toDocumentItem)
    }

    /**
     * Grade a practice-paper attempt from the learner's raw answers. The client
     * never supplies a score: the stored keys are authoritative, matching the
     * digital-exam grading path.
     */
    @Transactional
    fun recordAttempt(userId: UUID, examIdRaw: String, request: PracticePaperAttemptRequest): ExamResultPayload {
        val exam = examForUser(userId, examIdRaw)
        if (exam.examType != ExamType.PRACTICE_PAPER) {
            throw invalidArgument("Only practice papers accept attempts")
        }
        val answers = request.answers
        if (!answers.isObject) throw invalidArgument("answers must be a JSON object of question answers")
        val questions = authoringService.questionsOf(exam.id)
        if (questions.isEmpty()) throw invalidArgument("This practice paper has no questions")

        var score = 0
        var correctCount = 0
        val results = questions.map { question ->
            val userValue = answers.get(question.id.toString())
                ?: question.clientId?.let { answers.get(it) }
            val outcome = autoGrader.grade(question, userValue)
            score += outcome.pointsEarned
            if (outcome.isCorrect) correctCount += 1
            QuestionResultPayload(
                questionId = question.id.toString(),
                isCorrect = outcome.isCorrect,
                userAnswer = userValue?.let(::answerText),
                pointsEarned = outcome.pointsEarned,
            )
        }
        val totalPoints = questions.sumOf { it.points }
        val percentage = if (totalPoints > 0) (score * 100.0 / totalPoints).roundToInt() else 0
        val submittedAt = request.submittedAt?.let(Instant::ofEpochMilli) ?: clock.instant()

        val existing = submissionRepository.findByUserIdAndExamId(userId, exam.id)
        val submission = (existing ?: ExamSubmissionEntity().apply {
            this.examId = exam.id
            this.userId = userId
        }).apply {
            this.score = score
            this.totalPoints = totalPoints
            this.percentage = percentage
            grade = gradeFor(percentage)
            this.correctCount = correctCount
            questionCount = questions.size
            timeTakenSeconds = 0
            this.submittedAt = submittedAt
            this.answers = objectMapper.writeValueAsString(answers)
            questionResults = objectMapper.writeValueAsString(results)
        }
        submissionRepository.save(submission)
        return resultProjector.result(exam, submission, questions, percentileFor(submission))
    }

    /** Learner content: questions only. Never carries answer keys or the marking scheme. */
    @Transactional(readOnly = true)
    fun content(userId: UUID, examIdRaw: String): ExamContentPayload {
        val exam = practicePaperForReader(userId, examIdRaw)
        val user = userRepository.findById(userId).orElseThrow { notFound("User not found") }
        // A learner-facing view never carries answer keys; the teacher preview path
        // (teacherContent) is the only one that includes them.
        return buildContent(exam, user, includeKeys = false)
    }

    /**
     * Teacher-facing paper content. Staff may preview a paper with its keys and
     * marking scheme; learners must never call this path.
     */
    @Transactional(readOnly = true)
    fun teacherContent(userId: UUID, examIdRaw: String): ExamContentPayload {
        val user = userRepository.findById(userId).orElseThrow { notFound("User not found") }
        if (user.role != Role.TEACHER && user.role != Role.ADMIN) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Teacher access only")
        }
        val exam = practicePaperForReader(userId, examIdRaw)
        return buildContent(exam, user, includeKeys = true)
    }

    private fun practicePaperForReader(userId: UUID, examIdRaw: String): ExamEntity {
        val exam = examForUser(userId, examIdRaw)
        if (exam.examType != ExamType.PRACTICE_PAPER) throw notFound("Exam not found")
        return exam
    }

    private fun buildContent(exam: ExamEntity, user: UserEntity, includeKeys: Boolean): ExamContentPayload {
        val schoolName = exam.schoolId?.let { schoolRepository.findById(it).map { school -> school.name }.orElse("") }
            ?: user.schoolId?.let { schoolRepository.findById(it).map { school -> school.name }.orElse("") }
            ?: ""
        val questionEntities = authoringService.questionsOf(exam.id)
        val questions = questionEntities.mapIndexed { index, question ->
            val payload = authoringService.toQuestionPayload(question, includeKeys = includeKeys)
            ExamContentQuestionPayload(
                id = payload.id,
                text = payload.text,
                type = payload.type,
                options = payload.options,
                correctAnswer = if (includeKeys) payload.correctAnswer ?: "" else "",
                explanation = if (includeKeys) payload.explanation ?: "" else "",
                points = payload.points,
                difficulty = payload.difficulty,
                matchingPairs = if (includeKeys) payload.matchingPairs else null,
                number = index + 1,
                topic = payload.topic ?: "",
                subtopic = payload.subtopic,
            )
        }
        val totalMarks = questions.sumOf { it.points }
        return ExamContentPayload(
            examId = exam.id.toString(),
            cover = ExamCoverPayload(
                schoolName = schoolName,
                studentName = user.name,
                examId = exam.id.toString(),
                time = formatDuration(exam.durationMinutes),
                questionCount = questions.size,
                year = exam.examYear ?: 0,
                mcp = exam.isMcp,
                subject = exam.subject,
            ),
            sections = buildSections(questionEntities, questions),
            markingScheme = MarkingSchemePayload(
                questionAnswers = if (includeKeys) questions.associate { it.id to it.correctAnswer } else emptyMap(),
                questionMarks = questions.associate { it.id to it.points },
                totalMarks = totalMarks,
                passingScore = totalMarks / 2 + 1,
            ),
        )
    }

    private fun percentileFor(submission: ExamSubmissionEntity): Int {
        val peers = submissionRepository.findAllByExamId(submission.examId)
        if (peers.isEmpty()) return 0
        val atOrBelow = peers.count { it.percentage <= submission.percentage }
        return (100.0 * atOrBelow / peers.size).roundToInt().coerceIn(0, 100)
    }

    private fun gradeFor(percentage: Int): String = when {
        percentage >= 80 -> "A"
        percentage >= 70 -> "B"
        percentage >= 60 -> "C"
        percentage >= 50 -> "D"
        percentage >= 40 -> "E"
        else -> "F"
    }

    private fun answerText(node: JsonNode): String = when {
        node.isValueNode -> node.asString()
        node.isArray -> (0 until node.size()).joinToString(", ") { node.get(it).asString() }
        node.isObject -> node.properties().joinToString(", ") { it.key + ": " + it.value.asString() }
        else -> node.toString()
    }

    // ------------------------------------------------------------ internals

    /**
     * A question with a figure becomes its own DIAGRAM section, which the client
     * renders with the SVG above the question; every run of figureless questions
     * stays in a STANDARD section, so the paper still reads in question order.
     */
    private fun buildSections(
        questions: List<ExamQuestionEntity>,
        payloads: List<ExamContentQuestionPayload>,
    ): List<ExamSectionPayload> {
        val sections = mutableListOf<ExamSectionPayload>()
        var standard = mutableListOf<ExamContentQuestionPayload>()
        fun flushStandard() {
            if (standard.isNotEmpty()) {
                sections += ExamSectionPayload(type = "STANDARD", instructions = null, questions = standard)
                standard = mutableListOf()
            }
        }
        questions.forEachIndexed { index, question ->
            val payload = payloads[index]
            val spec = question.figureSpec?.let { runCatching { objectMapper.readTree(it) }.getOrNull() }
            val isImage = FigureSpecs.kindOf(spec) == "IMAGE"
            val content = if (isImage) FigureSpecs.imageUrl(spec) else question.figureSvg
            if (content.isNullOrBlank()) {
                standard += payload
            } else {
                flushStandard()
                sections += ExamSectionPayload(
                    type = "DIAGRAM",
                    instructions = "Study the diagram below and answer the question that follows.",
                    diagram = ExamDiagramPayload(
                        id = payload.id + "-figure",
                        type = if (isImage) "IMAGE" else "SVG",
                        content = content,
                        version = FigureSpecs.VERSION,
                        spec = spec,
                    ),
                    questions = listOf(payload),
                )
            }
        }
        flushStandard()
        if (sections.isEmpty()) {
            sections += ExamSectionPayload(type = "STANDARD", instructions = null, questions = emptyList())
        }
        return sections
    }

    private fun formatDuration(minutes: Int): String {
        val hours = minutes / 60
        val mins = minutes % 60
        return buildString {
            if (hours > 0) append(hours).append("hr")
            if (mins > 0) {
                if (hours > 0) append(" ")
                append(mins).append("min")
            }
        }.ifEmpty { minutes.toString() + "min" }
    }

    private fun visiblePracticePapers(userId: UUID): List<ExamEntity> {
        val user = userRepository.findById(userId).orElseThrow { notFound("User not found") }
        return examRepository.findAllByStatus(ExamStatus.PUBLISHED)
            .filter { it.examType == ExamType.PRACTICE_PAPER }
            .filter { exam ->
                when (exam.scope) {
                    ExamScope.GLOBAL -> true
                    // A learner's own practice papers are not part of the browse listing.
                    ExamScope.PERSONAL -> false
                    ExamScope.SCHOOL, ExamScope.SCHOOL_GRADE_CLASS ->
                        user.schoolId != null && exam.schoolId != null && exam.schoolId == user.schoolId
                }
            }
    }

    private fun examForUser(userId: UUID, examIdRaw: String): ExamEntity {
        val id = runCatching { UUID.fromString(examIdRaw) }.getOrNull()
            ?: throw invalidArgument("exam id is not a valid identifier")
        val exam = examRepository.findById(id).orElse(null) ?: throw notFound("Exam not found")
        val user = userRepository.findById(userId).orElseThrow { notFound("User not found") }
        val visible = when (exam.scope) {
            ExamScope.GLOBAL -> true
            ExamScope.PERSONAL -> exam.ownerUserId == user.id
            ExamScope.SCHOOL, ExamScope.SCHOOL_GRADE_CLASS ->
                user.schoolId != null && exam.schoolId != null && exam.schoolId == user.schoolId
        }
        if (!visible || exam.status != ExamStatus.PUBLISHED) throw notFound("Exam not found")
        return exam
    }

    private fun toDocumentItem(exam: ExamEntity): DocumentItem {
        val provenance = provenanceService.of(exam.id)
        return DocumentItem(
            id = exam.id.toString(),
            title = exam.title,
            source = DocumentSourcePayload(type = "REMOTE", url = "/practice-papers/" + exam.id + "/content"),
            coverUrl = exam.coverImageUrl,
            addedAt = exam.createdAt.toEpochMilli(),
            code = exam.clientId,
            isPracticePaper = exam.examType == ExamType.PRACTICE_PAPER,
            grade = exam.gradeLevel?.let { "Grade " + it },
            subject = exam.subject,
            scope = exam.scope.name,
            schoolId = exam.schoolId?.toString(),
            durationMinutes = exam.durationMinutes,
            questionCount = exam.questionCount,
            examYear = exam.examYear,
            isMcp = exam.isMcp,
            generated = provenance.generated,
            reviewState = provenance.reviewState,
        )
    }

    /** The client sends a display grade ("Grade 4" or "4"); match on the numeric part. */
    private fun matchesGrade(examGrade: Int?, requested: String?): Boolean {
        if (requested.isNullOrBlank() || examGrade == null) return true
        val requestedDigits = requested.filter { it.isDigit() }
        return requestedDigits.isEmpty() || requestedDigits == examGrade.toString()
    }
}
