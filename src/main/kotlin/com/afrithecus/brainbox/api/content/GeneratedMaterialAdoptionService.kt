package com.afrithecus.brainbox.api.content

import com.afrithecus.brainbox.api.common.error.conflict
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.content.repository.ContentUnitRepository
import com.afrithecus.brainbox.api.exams.entity.ExamEntity
import com.afrithecus.brainbox.api.exams.entity.ExamQuestionEntity
import com.afrithecus.brainbox.api.exams.model.ExamScope
import com.afrithecus.brainbox.api.exams.model.ExamStatus
import com.afrithecus.brainbox.api.exams.repository.ExamQuestionRepository
import com.afrithecus.brainbox.api.exams.repository.ExamRepository
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.learning.entity.LearningContentEntity
import com.afrithecus.brainbox.api.learning.entity.LearningPostEntity
import com.afrithecus.brainbox.api.learning.model.LearningScope
import com.afrithecus.brainbox.api.learning.model.MaterialVisibility
import com.afrithecus.brainbox.api.learning.repository.LearningContentRepository
import com.afrithecus.brainbox.api.learning.repository.LearningPostRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ObjectNode
import java.util.UUID

data class AdoptedMaterial(
    val kind: String,
    val postId: UUID? = null,
    val materialId: UUID? = null,
    val examId: UUID? = null,
    val title: String = "",
)

/** What a generation-card delete actually removed, and what it deliberately kept. */
data class AdoptedCleanup(
    val deletedDrafts: Int = 0,
    val keptPublished: Int = 0,
)

/**
 * Adopts a completed generated unit as a teacher-owned working copy.
 *
 * Projection is the canonical way to turn a unit into post + blocks (or an exam
 * for a practice paper). Adoption then copies a book-like unit into a new,
 * private draft owned by the teacher instead of mutating the platform row. A
 * practice paper is copied into a new DRAFT exam; the published source stays
 * public, and re-adopting is idempotent through the copy's client id.
 */
@Service
class GeneratedMaterialAdoptionService(
    private val units: ContentUnitRepository,
    private val projection: ContentProjectionService,
    private val posts: LearningPostRepository,
    private val contents: LearningContentRepository,
    private val exams: ExamRepository,
    private val examQuestions: ExamQuestionRepository,
    private val mapper: ObjectMapper,
) {

    @Transactional
    fun adopt(teacher: UserEntity, generationKey: String): AdoptedMaterial {
        val unit = units.findByGenerationKey(generationKey)
            ?: throw notFound("Generated unit not found")
        val projected = projection.project(unit.id)
        return when (projected.kind.uppercase()) {
            "EXAM" -> adoptExam(teacher, projected.examId ?: unit.id)
            "POST" -> adoptBook(teacher, unit, projected.postId ?: unit.id)
            "FILE" -> AdoptedMaterial(
                kind = "FILE",
                materialId = projected.fileId,
                title = unit.title ?: unit.subject,
            )
            else -> throw conflict("This generated unit cannot be adopted yet")
        }
    }

    /**
     * Removes the caller's adopted **draft** working copies for [generationKey],
     * never the platform/public source row. A published copy is deliberately kept
     * so dismissing a generation card cannot remove learner-visible material.
     */
    @Transactional
    fun deleteAdopted(teacher: UserEntity, generationKey: String): AdoptedCleanup {
        val unit = units.findByGenerationKey(generationKey) ?: return AdoptedCleanup()
        var deletedDrafts = 0
        var keptPublished = 0

        val copies = contents.findAllBySourceMaterialId(unit.id.toString()).filter { block ->
            posts.findById(block.postId).orElse(null)?.createdBy == teacher.id
        }
        copies.groupBy { it.postId }.forEach { (postId, blocks) ->
            val post = posts.findById(postId).orElse(null)
            if (post == null) {
                contents.deleteAll(blocks)
                return@forEach
            }
            if (post.status == "DRAFT" && !post.isPublished) {
                contents.deleteAll(blocks)
                if (contents.findAllByPostIdOrderByOrderIndexAsc(postId).isEmpty()) {
                    posts.deleteById(postId)
                }
                deletedDrafts += 1
            } else {
                keptPublished += 1
            }
        }

        val examCopy = exams.findByClientId(examCopyClientId(unit.id, teacher.id))
        if (examCopy != null && examCopy.createdBy == teacher.id) {
            if (examCopy.status == ExamStatus.DRAFT) {
                examQuestions.deleteAll(examQuestions.findAllByExamIdOrderByOrderIndexAsc(examCopy.id))
                exams.delete(examCopy)
                deletedDrafts += 1
            } else {
                keptPublished += 1
            }
        }

        return AdoptedCleanup(deletedDrafts = deletedDrafts, keptPublished = keptPublished)
    }

    private fun adoptBook(teacher: UserEntity, unit: com.afrithecus.brainbox.api.content.entity.ContentUnitEntity, sourcePostId: UUID): AdoptedMaterial {
        val sourcePost = posts.findById(sourcePostId).orElseThrow { notFound("Projected material not found") }
        val existing = contents.findAllBySourceMaterialId(unit.id.toString())
            .firstOrNull { block -> posts.findById(block.postId).orElse(null)?.createdBy == teacher.id }
        if (existing != null) {
            val post = posts.findById(existing.postId).orElseThrow { notFound("Copied material not found") }
            return AdoptedMaterial(
                kind = "MATERIAL",
                postId = post.id,
                materialId = existing.id,
                title = post.title,
            )
        }

        val newPost = LearningPostEntity().apply {
            id = UUID.randomUUID()
            title = sourcePost.title.ifBlank { unit.title ?: unit.subject }
            subject = sourcePost.subject
            topic = sourcePost.topic
            subtopic = sourcePost.subtopic
            imageUrl = sourcePost.imageUrl
            description = sourcePost.description?.takeIf { it.isNotBlank() }
                ?: ("Generated " + unit.taskType.replace('_', ' ').lowercase() +
                    " for " + unit.subject + " " + unit.gradeLevel)
            estimatedMinutes = sourcePost.estimatedMinutes
            difficulty = sourcePost.difficulty
            tags = sourcePost.tags
            gradeLevel = sourcePost.gradeLevel
            cbcStrand = sourcePost.cbcStrand
            cbcSubStrand = sourcePost.cbcSubStrand
            customSubjectName = sourcePost.customSubjectName
            scope = LearningScope.SCHOOL_GRADE_CLASS
            visibility = MaterialVisibility.PRIVATE
            schoolId = teacher.schoolId
            teacherId = teacher.id
            createdBy = teacher.id
            status = "DRAFT"
            isPublished = false
            publishAt = null
            updatedAt = java.time.Instant.now()
        }
        posts.save(newPost)

        val sourceBlocks = contents.findAllByPostIdOrderByOrderIndexAsc(sourcePost.id)
        val copies = sourceBlocks.map { source ->
            LearningContentEntity().apply {
                id = UUID.randomUUID()
                postId = newPost.id
                contentType = source.contentType
                contentTypeLabel = source.contentTypeLabel
                title = source.title
                content = source.content
                durationMinutes = source.durationMinutes
                orderIndex = source.orderIndex
                thumbnailUrl = source.thumbnailUrl
                metadata = stampSource(source.metadata, unit.id)
                sourceMaterialId = unit.id.toString()
            }
        }
        contents.saveAll(copies)
        val primary = copies.minByOrNull { it.orderIndex }
            ?: throw conflict("The generated unit has no content blocks")
        return AdoptedMaterial(
            kind = if (primary.contentType.name.equals("QUIZ", ignoreCase = true)) "QUIZ" else "MATERIAL",
            postId = newPost.id,
            materialId = primary.id,
            title = newPost.title,
        )
    }

    /**
     * Copies a projected practice paper into a private teacher draft. The source
     * exam is never transferred or mutated: it stays the published public row, so
     * one teacher adopting a paper does not remove it from everyone else.
     */
    private fun adoptExam(teacher: UserEntity, sourceExamId: UUID): AdoptedMaterial {
        val source = exams.findById(sourceExamId).orElseThrow { notFound("Projected practice paper not found") }
        val copyClientId = examCopyClientId(source.id, teacher.id)
        val existing = exams.findByClientId(copyClientId)
        if (existing != null && existing.createdBy == teacher.id) {
            return AdoptedMaterial(
                kind = "EXAM",
                examId = existing.id,
                title = existing.title.ifBlank { "Generated practice paper" },
            )
        }
        val copy = ExamEntity().apply {
            id = UUID.randomUUID()
            title = source.title.ifBlank { "Generated practice paper" }
            subject = source.subject
            examType = source.examType
            scope = ExamScope.SCHOOL_GRADE_CLASS
            schoolId = teacher.schoolId
            durationMinutes = source.durationMinutes
            questionCount = source.questionCount
            difficulty = source.difficulty
            status = ExamStatus.DRAFT
            reviewState = "REVIEWED"
            examYear = source.examYear
            isMcp = false
            coverImageUrl = source.coverImageUrl
            createdBy = teacher.id
            clientId = copyClientId
            classId = null
            gradeLevel = source.gradeLevel
            totalPoints = source.totalPoints
            term = source.term
            openAt = source.openAt
            closeAt = source.closeAt
            ownerUserId = null
            relatedMaterialId = source.relatedMaterialId
        }
        exams.save(copy)
        examQuestions.saveAll(
            examQuestions.findAllByExamIdOrderByOrderIndexAsc(source.id).map { question ->
                ExamQuestionEntity().apply {
                    id = UUID.randomUUID()
                    examId = copy.id
                    text = question.text
                    qType = question.qType
                    options = question.options
                    correctAnswer = question.correctAnswer
                    explanation = question.explanation
                    points = question.points
                    difficulty = question.difficulty
                    matchingPairs = question.matchingPairs
                    topic = question.topic
                    subtopic = question.subtopic
                    orderIndex = question.orderIndex
                    clientId = null
                    sectionId = question.sectionId
                    cbcStrandTag = question.cbcStrandTag
                    isKeyQuestion = question.isKeyQuestion
                    requiresExplanation = question.requiresExplanation
                    isFromBank = question.isFromBank
                    sourceKind = question.sourceKind
                    sourceRef = question.sourceRef
                    sourceLabel = question.sourceLabel
                    mediaUrl = question.mediaUrl
                    mediaCaption = question.mediaCaption
                    mediaCredit = question.mediaCredit
                    figureSvg = question.figureSvg
                    figureSpec = question.figureSpec
                }
            },
        )
        return AdoptedMaterial(kind = "EXAM", examId = copy.id, title = copy.title)
    }

    private fun stampSource(metadata: String?, unitId: UUID): String {
        if (metadata.isNullOrBlank()) {
            return mapper.writeValueAsString(mapOf(
                "sourceMaterialId" to unitId.toString(),
                "sourceUnitId" to unitId.toString(),
                "sourceOrigin" to "PLATFORM",
            ))
        }
        return runCatching {
            val node = mapper.readTree(metadata)
            if (node is ObjectNode) {
                node.put("sourceMaterialId", unitId.toString())
                node.put("sourceUnitId", unitId.toString())
                node.put("sourceOrigin", "PLATFORM")
                mapper.writeValueAsString(node)
            } else metadata
        }.getOrElse { metadata }
    }

    companion object {
        /** Stable marker for one teacher's private copy of a generated practice paper. */
        fun examCopyClientId(sourceExamId: UUID, teacherId: UUID): String =
            "adopt:" + sourceExamId.toString().take(20) + ":" + teacherId.toString().take(20)
    }
}
