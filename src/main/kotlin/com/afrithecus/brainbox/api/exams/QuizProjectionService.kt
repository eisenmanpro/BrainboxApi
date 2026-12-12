package com.afrithecus.brainbox.api.exams

import com.afrithecus.brainbox.api.exams.entity.ExamEntity
import com.afrithecus.brainbox.api.exams.entity.ExamQuestionEntity
import com.afrithecus.brainbox.api.exams.model.ExamScope
import com.afrithecus.brainbox.api.exams.model.ExamStatus
import com.afrithecus.brainbox.api.exams.model.ExamType
import com.afrithecus.brainbox.api.exams.repository.ExamQuestionRepository
import com.afrithecus.brainbox.api.learning.entity.LearningContentEntity
import com.afrithecus.brainbox.api.learning.entity.LearningPostEntity
import com.afrithecus.brainbox.api.learning.model.ContentType
import com.afrithecus.brainbox.api.learning.model.LearningScope
import com.afrithecus.brainbox.api.learning.model.MaterialVisibility
import com.afrithecus.brainbox.api.learning.repository.LearningContentRepository
import com.afrithecus.brainbox.api.learning.repository.LearningPostRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.util.UUID

/**
 * Projects a published QUIZ exam into the learning hub. The exam stays the single
 * source of truth for questions, answers and grading; the hub post is a card that
 * opens the exam. Class-scoped quizzes stay PRIVATE and are readable through the
 * same exam grant that serves the exam itself.
 */
@Service
class QuizProjectionService(
    private val postRepository: LearningPostRepository,
    private val contentRepository: LearningContentRepository,
    private val questionRepository: ExamQuestionRepository,
    private val mapper: ObjectMapper,
    private val clock: Clock,
) {

    @Transactional
    fun project(exam: ExamEntity) {
        if (exam.examType != ExamType.QUIZ || exam.status != ExamStatus.PUBLISHED) {
            archive(exam.id)
            return
        }
        val post = postRepository.findBySourceExamId(exam.id) ?: LearningPostEntity().apply {
            this.sourceExamId = exam.id
            this.createdBy = exam.createdBy
        }
        post.title = exam.title
        post.subject = exam.subject
        post.topic = "Quiz"
        post.description = "Quiz: " + exam.title
        post.estimatedMinutes = exam.durationMinutes.coerceAtLeast(1)
        post.difficulty = exam.difficulty.coerceIn(1, 5)
        post.scope = when (exam.scope) {
            ExamScope.GLOBAL -> LearningScope.GLOBAL
            ExamScope.SCHOOL -> LearningScope.SCHOOL
            else -> LearningScope.SCHOOL_GRADE_CLASS
        }
        post.visibility = when (exam.scope) {
            ExamScope.GLOBAL -> MaterialVisibility.GLOBAL
            ExamScope.SCHOOL -> MaterialVisibility.SCHOOL
            else -> MaterialVisibility.PRIVATE
        }
        post.schoolId = exam.schoolId
        post.gradeLevel = if (exam.scope == ExamScope.SCHOOL_GRADE_CLASS) exam.gradeLevel?.toString() else null
        post.teacherId = exam.createdBy
        post.isPublished = true
        post.status = "PUBLISHED"
        post.reviewState = "REVIEWED"
        post.publishAt = null
        post.updatedAt = clock.instant()
        postRepository.save(post)

        val existing = contentRepository.findAllByPostIdOrderByOrderIndexAsc(post.id).firstOrNull()
        val block = existing ?: LearningContentEntity().apply {
            this.postId = post.id
            this.orderIndex = 0
        }
        block.contentType = ContentType.QUIZ
        block.contentTypeLabel = "QUIZ"
        block.title = exam.title
        block.content = "exam_id:" + exam.id
        block.durationMinutes = exam.durationMinutes.coerceAtLeast(0)
        block.orderIndex = 0
        block.thumbnailUrl = exam.coverImageUrl
        block.metadata = metadata(exam)
        contentRepository.save(block)
    }

    @Transactional
    fun archive(examId: UUID) {
        val post = postRepository.findBySourceExamId(examId) ?: return
        if (post.status == "ARCHIVED" && !post.isPublished) return
        post.isPublished = false
        post.status = "ARCHIVED"
        post.publishAt = null
        post.updatedAt = clock.instant()
        postRepository.save(post)
    }

    private fun metadata(exam: ExamEntity): String {
        val questions = questionRepository.findAllByExamIdOrderByOrderIndexAsc(exam.id)
        val payload = mapOf(
            "examId" to exam.id.toString(),
            "examTitle" to exam.title,
            "totalPoints" to (if (exam.totalPoints > 0) exam.totalPoints else questions.sumOf { it.points }),
            "answersWithheld" to true,
            "questions" to questions.map(::question),
        )
        return mapper.writeValueAsString(payload)
    }

    /** Learner-safe question shape; keys and explanations are never projected. */
    private fun question(question: ExamQuestionEntity): Map<String, Any?> = mapOf(
        "id" to (question.clientId ?: question.id.toString()),
        "text" to question.text,
        "type" to question.qType.name,
        "options" to parseList(question.options),
        "points" to question.points,
        "sortOrder" to question.orderIndex,
    )

    private fun parseList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val node = mapper.readTree(raw)
            if (!node.isArray) emptyList() else (0 until node.size()).map { node.get(it).asString() }
        }.getOrDefault(emptyList())
    }
}
