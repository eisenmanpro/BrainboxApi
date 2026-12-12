package com.afrithecus.brainbox.api.learning

import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.content.ContentProvenanceService
import com.afrithecus.brainbox.api.content.ContentProjectionService
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.exams.QuestionCodec
import com.afrithecus.brainbox.api.exams.model.ExamScope
import com.afrithecus.brainbox.api.exams.model.ExamStatus
import com.afrithecus.brainbox.api.exams.model.ExamType
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.learning.entity.ContentDraftEntity
import com.afrithecus.brainbox.api.learning.entity.LearningContentEntity
import com.afrithecus.brainbox.api.learning.entity.LearningPostEntity
import com.afrithecus.brainbox.api.learning.model.ContentType
import com.afrithecus.brainbox.api.learning.model.LearningScope
import com.afrithecus.brainbox.api.learning.model.MaterialVisibility
import com.afrithecus.brainbox.api.exams.repository.ExamRepository
import com.afrithecus.brainbox.api.homework.repository.HomeworkRepository
import com.afrithecus.brainbox.api.learning.repository.ContentDraftRepository
import com.afrithecus.brainbox.api.learning.entity.MaterialVersionEntity
import com.afrithecus.brainbox.api.learning.repository.LearningContentRepository
import com.afrithecus.brainbox.api.learning.repository.MaterialVersionRepository
import com.afrithecus.brainbox.api.learning.repository.LearningPostRepository
import com.afrithecus.brainbox.api.learning.repository.LearningContentSessionRepository
import com.afrithecus.brainbox.api.learning.repository.LearningProgressRepository
import com.afrithecus.brainbox.api.learning.repository.LearningViewRepository
import com.afrithecus.brainbox.api.learning.repository.ReadableFileRepository
import com.afrithecus.brainbox.api.learning.entity.ReadableFileEntity
import com.afrithecus.brainbox.api.learning.model.FileType
import com.afrithecus.brainbox.api.learning.web.DocumentSourcePayload
import com.afrithecus.brainbox.api.learning.web.TeacherDocumentPayload
import com.afrithecus.brainbox.api.media.MediaPolicies
import com.afrithecus.brainbox.api.media.MediaService
import org.springframework.web.multipart.MultipartFile
import com.afrithecus.brainbox.api.learning.web.ContentAnalyticsPayload
import com.afrithecus.brainbox.api.learning.web.MaterialInsightPayload
import com.afrithecus.brainbox.api.learning.web.MaterialInsightSummaryPayload
import com.afrithecus.brainbox.api.learning.web.MaterialLineageItem
import com.afrithecus.brainbox.api.learning.web.MaterialLineagePayload
import com.afrithecus.brainbox.api.learning.web.MaterialUpdateRequest
import com.afrithecus.brainbox.api.classchat.repository.ClassGroupMessageRepository
import com.afrithecus.brainbox.api.learning.web.MaterialUsageItem
import com.afrithecus.brainbox.api.messaging.repository.MessageRepository
import com.afrithecus.brainbox.api.learning.web.MaterialUsagePayload
import com.afrithecus.brainbox.api.learning.web.MaterialVersionPayload
import com.afrithecus.brainbox.api.learning.web.AdoptedPublicMaterialPayload
import com.afrithecus.brainbox.api.learning.web.PublicMaterialPayload
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.learning.web.StudentEngagementPayload
import com.afrithecus.brainbox.api.learning.web.TeacherContentDraftPayload
import com.afrithecus.brainbox.api.learning.web.TeacherContentPayload
import com.afrithecus.brainbox.api.learning.web.TeacherPostPayload
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * Teacher content management (doc 04 section 2, docs/ongoing/api_content_changes.md):
 * the signed-in teacher's posts, material blocks, drafts and content analytics.
 * All queries are scoped to the caller; the client-side teacherId query is ignored.
 */
@Service
class TeacherContentService(
    private val postRepository: LearningPostRepository,
    private val contentRepository: LearningContentRepository,
    private val draftRepository: ContentDraftRepository,
    private val viewRepository: LearningViewRepository,
    private val progressRepository: LearningProgressRepository,
    private val sessionRepository: LearningContentSessionRepository,
    private val materialPathService: MaterialPathService,
    private val fileRepository: ReadableFileRepository,
    private val mediaService: MediaService,
    private val mediaUploads: com.afrithecus.brainbox.api.media.MediaUploadService,
    private val userRepository: UserRepository,
    private val codec: QuestionCodec,
    private val provenanceService: ContentProvenanceService,
    private val schoolRepository: SchoolRepository,
    private val homeworkRepository: HomeworkRepository,
    private val examRepository: ExamRepository,
    private val messageRepository: MessageRepository,
    private val groupMessageRepository: ClassGroupMessageRepository,
    private val versionRepository: MaterialVersionRepository,
    private val materialInsightService: MaterialInsightService,
    private val materialAccess: MaterialAccessService,
    private val quizProjection: com.afrithecus.brainbox.api.exams.QuizProjectionService,
    private val mapper: ObjectMapper,
    private val clock: Clock,
) {

    @Transactional(readOnly = true)
    fun posts(teacher: UserEntity): List<TeacherPostPayload> {
        requireTeacher(teacher)
        val rows = postRepository.findAllByCreatedByOrderByCreatedAtDesc(teacher.id).filter { it.sourceExamId == null }
        val names = userRepository.findAllById(rows.map { it.createdBy }.distinct()).associate { it.id to it.name }
        return rows.map { postPayload(it, names[it.createdBy] ?: "") }
    }

    @Transactional(readOnly = true)
    fun content(teacher: UserEntity, type: String?): List<TeacherContentPayload> {
        requireTeacher(teacher)
        val postIds = postRepository.findAllByCreatedByOrderByCreatedAtDesc(teacher.id)
            .filter { it.sourceExamId == null }
            .map { it.id }
        if (postIds.isEmpty()) return emptyList()
        val filter = type?.takeIf { it.isNotBlank() }?.let { materialType(it) }
        val rows = contentRepository.findAllByPostIdIn(postIds)
            .filter { filter == null || (it.contentTypeLabel ?: it.contentType.name) == filter }
            .sortedWith(compareBy({ it.postId }, { it.orderIndex }))
        val series = materialPathService.seriesMeta(teacher, rows.map { it.id })
        return rows.map { contentPayload(it, series[it.id]) }
    }

    /**
     * Other schools' shared materials (findings: public content). Only GLOBAL, published
     * posts are listed; the caller's own school and content are excluded because the
     * browse tab sits beside their own materials. The metadata is included so a "Use"
     * copy keeps quiz answers and auto-marking working exactly like the original.
     */
    @Transactional(readOnly = true)
    fun publicMaterials(
        teacher: UserEntity,
        type: String?,
        subject: String?,
        gradeLevel: String?,
        query: String?,
        origin: String? = null,
        includeOwnSchool: Boolean = false,
    ): List<PublicMaterialPayload> {
        requireTeacher(teacher)
        val wantedType = type?.takeIf { it.isNotBlank() }?.let { materialType(it) }
        val wantedSubject = subject?.trim()?.takeIf { it.isNotEmpty() }
        val wantedGrade = gradeLevel?.trim()?.takeIf { it.isNotEmpty() }
        val needle = query?.trim()?.takeIf { it.isNotEmpty() }
        val wantedOrigin = origin?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        if (wantedOrigin != null && wantedOrigin !in setOf("PLATFORM", "COMMUNITY", "ALL")) {
            throw invalidArgument("origin must be PLATFORM, COMMUNITY or ALL")
        }
        val posts = postRepository.findAllByIsPublishedTrue()
            .filter { it.visibility == MaterialVisibility.GLOBAL && it.status == PUBLISHED }
            .filter { wantedSubject == null || it.subject.contains(wantedSubject, ignoreCase = true) }
            .filter { wantedGrade == null || gradeMatches(it.gradeLevel, wantedGrade) }
            .filter { needle == null || it.title.contains(needle, ignoreCase = true) ||
                (it.description ?: "").contains(needle, ignoreCase = true) ||
                (it.topic ?: "").contains(needle, ignoreCase = true) ||
                it.subject.contains(needle, ignoreCase = true) }
        if (posts.isEmpty()) {
            return if (wantedType == null || wantedType == "PRACTICE_PAPER") {
                publicPracticePapers(teacher, wantedSubject, wantedGrade, needle, wantedOrigin)
            } else {
                emptyList()
            }
        }
        val postById = posts.associateBy { it.id }
        val allBlocks = contentRepository.findAllByPostIdIn(posts.map { it.id })
        val primaryByPost = allBlocks.groupBy { it.postId }.mapValues { (_, rows) -> rows.minByOrNull { it.orderIndex } }
        val blockCounts = allBlocks.groupingBy { it.postId }.eachCount()
        val authorNames = userRepository.findAllById(posts.map { it.createdBy }.distinct()).associate { it.id to it.name }
        val schoolNames = schoolRepository.findAllById(posts.mapNotNull { it.schoolId }.distinct()).associate { it.id to it.name }
        val ownContent = contentRepository.findAllByPostIdIn(
            postRepository.findAllByCreatedByOrderByCreatedAtDesc(teacher.id).map { it.id }
        )
        val adoptedBySource = ownContent
            .mapNotNull { block -> block.sourceMaterialId?.takeIf { it.isNotBlank() }?.let { it to block } }
            .toMap()
        val rows = posts.mapNotNull { post ->
            val primary = primaryByPost[post.id] ?: return@mapNotNull null
            if (wantedType != null && (primary.contentTypeLabel ?: primary.contentType.name) != wantedType) return@mapNotNull null
            val provenance = provenanceService.of(post.id)
            val isPlatform = provenance.generated && post.teacherId == null
            val rowOrigin = if (isPlatform) "PLATFORM" else "COMMUNITY"
            if (wantedOrigin != null && wantedOrigin != "ALL" && wantedOrigin != rowOrigin) return@mapNotNull null
            if (rowOrigin == "COMMUNITY" && post.createdBy == teacher.id) return@mapNotNull null
            if (rowOrigin == "COMMUNITY" && !includeOwnSchool && teacher.schoolId != null &&
                post.schoolId != null && post.schoolId == teacher.schoolId) return@mapNotNull null
            val adopted = adoptedBySource[primary.id.toString()]
            PublicMaterialPayload(
                materialId = primary.id.toString(),
                postId = post.id.toString(),
                type = primary.contentTypeLabel ?: primary.contentType.name,
                title = post.title.ifBlank { primary.title ?: "Platform material" },
                description = post.description.orEmpty(),
                content = primary.content.orEmpty(),
                subject = post.customSubjectName?.takeIf { it.isNotBlank() } ?: post.subject,
                gradeLevel = post.gradeLevel.orEmpty(),
                topic = post.topic.orEmpty(),
                cbcStrand = post.cbcStrand,
                cbcSubStrand = post.cbcSubStrand,
                durationMinutes = primary.durationMinutes,
                thumbnailUrl = primary.thumbnailUrl ?: post.imageUrl,
                metadata = primary.metadata,
                schoolName = post.schoolId?.let { schoolNames[it] }.orEmpty(),
                authorName = if (rowOrigin == "PLATFORM") ContentProjectionService.SYSTEM_AUTHOR_NAME else authorNames[post.createdBy].orEmpty(),
                createdAt = post.createdAt.toEpochMilli(),
                origin = rowOrigin,
                generated = provenance.generated,
                reviewState = provenance.reviewState,
                blockCount = blockCounts[post.id] ?: 1,
                adopted = adopted != null,
                adoptedMaterialId = adopted?.id?.toString(),
                scope = post.scope.name,
                status = post.status,
                adoptable = true,
            )
        }
        // Generated practice papers are projected as exams, not learning posts, so
        // they never enter the post query above. Surface published GLOBAL papers
        // here as preview-only rows so the public library shows every generated
        // content type.
        val paperRows = if (wantedType == null || wantedType == "PRACTICE_PAPER") {
            publicPracticePapers(teacher, wantedSubject, wantedGrade, needle, wantedOrigin)
        } else {
            emptyList()
        }
        return (rows + paperRows)
            .sortedWith(compareByDescending<PublicMaterialPayload> { it.origin == "PLATFORM" }.thenByDescending { it.createdAt })
    }

    /**
     * Published GLOBAL generated practice papers as public-library rows. They are
     * preview-only: adopting a paper is an Exam Builder action, not a material copy.
     */
    private fun publicPracticePapers(
        teacher: UserEntity,
        wantedSubject: String?,
        wantedGrade: String?,
        needle: String?,
        wantedOrigin: String?,
    ): List<PublicMaterialPayload> {
        if (wantedOrigin != null && wantedOrigin != "ALL" && wantedOrigin != "PLATFORM") return emptyList()
        return examRepository.findAllByStatus(ExamStatus.PUBLISHED)
            .filter { it.examType == ExamType.PRACTICE_PAPER }
            .filter { it.scope == ExamScope.GLOBAL }
            .filter { it.createdBy == ContentProjectionService.SYSTEM_AUTHOR_ID }
            .filter { wantedSubject == null || it.subject.contains(wantedSubject, ignoreCase = true) }
            .filter { wantedGrade == null || gradeMatches(it.gradeLevel?.let { g -> "Grade $g" }, wantedGrade) }
            .filter {
                needle == null || it.title.contains(needle, ignoreCase = true) ||
                    it.subject.contains(needle, ignoreCase = true)
            }
            .map { exam ->
                PublicMaterialPayload(
                    materialId = exam.id.toString(),
                    postId = "",
                    type = "PRACTICE_PAPER",
                    title = exam.title,
                    description = "Generated practice paper · ${exam.questionCount} questions",
                    subject = exam.subject,
                    gradeLevel = exam.gradeLevel?.let { "Grade $it" }.orEmpty(),
                    durationMinutes = exam.durationMinutes,
                    authorName = ContentProjectionService.SYSTEM_AUTHOR_NAME,
                    createdAt = exam.createdAt.toEpochMilli(),
                    origin = "PLATFORM",
                    generated = true,
                    reviewState = exam.reviewState,
                    blockCount = exam.questionCount,
                    scope = exam.scope.name,
                    status = exam.status.name,
                    paperId = exam.id.toString(),
                    adoptable = false,
                )
            }
    }

    /**
     * Generated materials visible to the caller by scope, excluding the caller's
     * adopted working copies. This backs the Content Studio "Generated" tab so
     * SCHOOL/GRADE-generated rows are findable without pretending they are the
     * teacher's own posts.
     */
    @Transactional(readOnly = true)
    fun generatedMaterials(
        teacher: UserEntity,
        type: String?,
        subject: String?,
        gradeLevel: String?,
        query: String?,
        scope: String?,
    ): List<PublicMaterialPayload> {
        requireTeacher(teacher)
        val wantedType = type?.takeIf { it.isNotBlank() }?.let { materialType(it) }
        val wantedSubject = subject?.trim()?.takeIf { it.isNotEmpty() }
        val wantedGrade = gradeLevel?.trim()?.takeIf { it.isNotEmpty() }
        val needle = query?.trim()?.takeIf { it.isNotEmpty() }
        val wantedScope = scope?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        if (wantedScope != null && wantedScope !in setOf("GLOBAL", "SCHOOL", "SCHOOL_GRADE_CLASS", "ALL")) {
            throw invalidArgument("scope must be GLOBAL, SCHOOL, SCHOOL_GRADE_CLASS or ALL")
        }

        val posts = postRepository.findAllByIsPublishedTrue()
            .filter { it.status == PUBLISHED }
            .filter { it.teacherId == null }
            .filter { it.createdBy == ContentProjectionService.SYSTEM_AUTHOR_ID }
            .filter { materialAccess.canRead(it, teacher) }
            .filter { wantedScope == null || wantedScope == "ALL" || it.scope.name == wantedScope }
            .filter { wantedSubject == null || it.subject.contains(wantedSubject, ignoreCase = true) }
            .filter { wantedGrade == null || gradeMatches(it.gradeLevel, wantedGrade) }
            .filter {
                needle == null || it.title.contains(needle, ignoreCase = true) ||
                    (it.description ?: "").contains(needle, ignoreCase = true) ||
                    (it.topic ?: "").contains(needle, ignoreCase = true) ||
                    it.subject.contains(needle, ignoreCase = true)
            }
        val postById = posts.associateBy { it.id }
        val allBlocks = if (postById.isEmpty()) emptyList() else contentRepository.findAllByPostIdIn(postById.keys)
        val primaryByPost = allBlocks.groupBy { it.postId }.mapValues { (_, rows) -> rows.minByOrNull { it.orderIndex } }
        val blockCounts = allBlocks.groupingBy { it.postId }.eachCount()
        val schoolNames = schoolRepository.findAllById(posts.mapNotNull { it.schoolId }.distinct()).associate { it.id to it.name }
        val ownContent = contentRepository.findAllByPostIdIn(
            postRepository.findAllByCreatedByOrderByCreatedAtDesc(teacher.id).map { it.id }
        )
        val adoptedBySource = ownContent
            .mapNotNull { block -> block.sourceMaterialId?.takeIf { it.isNotBlank() }?.let { it to block } }
            .toMap()
        val rows = posts.mapNotNull { post ->
            val primary = primaryByPost[post.id] ?: return@mapNotNull null
            if (wantedType != null && (primary.contentTypeLabel ?: primary.contentType.name) != wantedType) return@mapNotNull null
            val adopted = adoptedBySource[primary.id.toString()]
            PublicMaterialPayload(
                materialId = primary.id.toString(),
                postId = post.id.toString(),
                type = primary.contentTypeLabel ?: primary.contentType.name,
                title = post.title.ifBlank { primary.title ?: "Generated material" },
                description = post.description.orEmpty(),
                content = primary.content.orEmpty(),
                subject = post.customSubjectName?.takeIf { it.isNotBlank() } ?: post.subject,
                gradeLevel = post.gradeLevel.orEmpty(),
                topic = post.topic.orEmpty(),
                cbcStrand = post.cbcStrand,
                cbcSubStrand = post.cbcSubStrand,
                durationMinutes = primary.durationMinutes,
                thumbnailUrl = primary.thumbnailUrl ?: post.imageUrl,
                metadata = primary.metadata,
                schoolName = post.schoolId?.let { schoolNames[it] }.orEmpty(),
                authorName = ContentProjectionService.SYSTEM_AUTHOR_NAME,
                createdAt = post.createdAt.toEpochMilli(),
                origin = "PLATFORM",
                generated = true,
                reviewState = post.reviewState,
                blockCount = blockCounts[post.id] ?: 1,
                adopted = adopted != null,
                adoptedMaterialId = adopted?.id?.toString(),
                scope = post.scope.name,
                status = post.status,
                adoptable = true,
            )
        }
        val paperRows = if (wantedType == null || wantedType == "PRACTICE_PAPER") {
            examRepository.findAllByStatus(ExamStatus.PUBLISHED)
                .filter { it.examType == ExamType.PRACTICE_PAPER }
                .filter { it.createdBy == ContentProjectionService.SYSTEM_AUTHOR_ID }
                .filter { examVisibleToTeacher(it, teacher) }
                .filter { wantedScope == null || wantedScope == "ALL" || it.scope.name == wantedScope }
                .filter { wantedSubject == null || it.subject.contains(wantedSubject, ignoreCase = true) }
                .filter { wantedGrade == null || gradeMatches(it.gradeLevel?.let { g -> "Grade $g" }, wantedGrade) }
                .filter {
                    needle == null || it.title.contains(needle, ignoreCase = true) ||
                        it.subject.contains(needle, ignoreCase = true)
                }
                .map { exam ->
                    PublicMaterialPayload(
                        materialId = exam.id.toString(),
                        postId = "",
                        type = "PRACTICE_PAPER",
                        title = exam.title,
                        description = "Generated practice paper · ${exam.questionCount} questions",
                        subject = exam.subject,
                        gradeLevel = exam.gradeLevel?.let { "Grade $it" }.orEmpty(),
                        durationMinutes = exam.durationMinutes,
                        authorName = ContentProjectionService.SYSTEM_AUTHOR_NAME,
                        createdAt = exam.createdAt.toEpochMilli(),
                        origin = "PLATFORM",
                        generated = true,
                        reviewState = exam.reviewState,
                        blockCount = exam.questionCount,
                        scope = exam.scope.name,
                        status = exam.status.name,
                        paperId = exam.id.toString(),
                        adoptable = false,
                    )
                }
        } else {
            emptyList()
        }
        return (rows + paperRows).sortedByDescending { it.createdAt }
    }

    private fun examVisibleToTeacher(exam: com.afrithecus.brainbox.api.exams.entity.ExamEntity, teacher: UserEntity): Boolean =
        when (exam.scope) {
            ExamScope.GLOBAL -> true
            ExamScope.SCHOOL -> teacher.schoolId != null && teacher.schoolId == exam.schoolId
            ExamScope.SCHOOL_GRADE_CLASS ->
                teacher.schoolId != null && teacher.schoolId == exam.schoolId && teachesGrade(teacher, exam.gradeLevel)
            ExamScope.PERSONAL -> false
        }

    private fun teachesGrade(teacher: UserEntity, grade: Int?): Boolean {
        if (grade == null) return true
        val raw = teacher.gradeLevel ?: return false
        val digits = Regex("\\d+").find(raw)?.value?.toIntOrNull() ?: return false
        return digits == grade
    }

    /**
     * Adopts a public/platform material as a private teacher working copy. Copies
     * the whole post and every ordered block, preserves metadata/quiz keys/media,
     * and records lineage through source_material_id. Idempotent per teacher.
     */
    @Transactional
    fun adoptPublicMaterial(teacher: UserEntity, materialIdRaw: String): AdoptedPublicMaterialPayload =
        copyMaterial(teacher, materialIdRaw, requireGlobal = true)

    /**
     * Copies a generated material the caller can already see by scope (public,
     * own school or own grade). This is the Generated-tab adoption path; a
     * non-generated readable row is refused so this cannot become a generic
     * copy-any-material endpoint.
     */
    @Transactional
    fun adoptGeneratedMaterial(teacher: UserEntity, materialIdRaw: String): AdoptedPublicMaterialPayload {
        val materialId = runCatching { UUID.fromString(materialIdRaw.trim()) }.getOrNull()
            ?: throw invalidArgument("material id is not a valid identifier")
        val sourceBlock = contentRepository.findById(materialId).orElse(null)
            ?: throw notFound("Material not found")
        val sourcePost = postRepository.findById(sourceBlock.postId).orElse(null)
            ?: throw notFound("Material not found")
        if (!provenanceService.of(sourcePost.id).generated) throw notFound("Material not found")
        return copyMaterial(teacher, materialIdRaw, requireGlobal = false)
    }

    /**
     * Copy a material shared through a message/group into the caller's library.
     * The share grant is checked by MaterialAccessService, so a recipient can copy
     * a private draft without the source becoming public. Idempotent per teacher.
     */
    @Transactional
    fun adoptSharedMaterial(teacher: UserEntity, materialIdRaw: String): AdoptedPublicMaterialPayload =
        copyMaterial(teacher, materialIdRaw, requireGlobal = false)

    private fun copyMaterial(teacher: UserEntity, materialIdRaw: String, requireGlobal: Boolean): AdoptedPublicMaterialPayload {
        requireTeacher(teacher)
        val materialId = runCatching { UUID.fromString(materialIdRaw.trim()) }.getOrNull()
            ?: throw invalidArgument("material id is not a valid identifier")
        val sourceBlock = contentRepository.findById(materialId).orElse(null)
            ?: throw notFound("Material not found")
        val sourcePost = postRepository.findById(sourceBlock.postId).orElse(null)
            ?: throw notFound("Material not found")
        if (requireGlobal) {
            if (!sourcePost.isPublished || sourcePost.status != PUBLISHED || sourcePost.visibility != MaterialVisibility.GLOBAL) {
                throw notFound("Material not found")
            }
        } else if (!materialAccess.canRead(sourcePost, teacher)) {
            throw notFound("Material not found")
        }
        val already = contentRepository.findAllBySourceMaterialId(materialId.toString())
            .firstOrNull { block -> postRepository.findById(block.postId).orElse(null)?.createdBy == teacher.id }
        if (already != null) {
            val post = postRepository.findById(already.postId).orElseThrow { notFound("Copied material not found") }
            val count = contentRepository.findAllByPostIdOrderByOrderIndexAsc(post.id).size
            return AdoptedPublicMaterialPayload(
                postId = post.id.toString(),
                materialId = already.id.toString(),
                title = post.title,
                blockCount = count,
                duplicate = true,
                adoptedFromMaterialId = materialId.toString(),
            )
        }
        val newPost = LearningPostEntity().apply {
            id = UUID.randomUUID()
            title = sourcePost.title
            subject = sourcePost.subject
            topic = sourcePost.topic
            subtopic = sourcePost.subtopic
            imageUrl = sourcePost.imageUrl
            description = sourcePost.description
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
            status = if (requireGlobal) PUBLISHED else sourcePost.status
            isPublished = if (requireGlobal) true else sourcePost.isPublished
            publishAt = null
            updatedAt = clock.instant()
        }
        postRepository.save(newPost)
        val sourceBlocks = contentRepository.findAllByPostIdOrderByOrderIndexAsc(sourcePost.id)
        val copies = sourceBlocks.mapIndexed { index, source ->
            val metadata = source.metadata?.let { raw ->
                runCatching {
                    val node = mapper.readTree(raw)
                    if (node is tools.jackson.databind.node.ObjectNode) {
                        node.put("sourceMaterialId", materialId.toString())
                        node.put("sourcePostId", sourcePost.id.toString())
                        node.put("sourceOrigin", if (provenanceService.of(sourcePost.id).generated) "PLATFORM" else "COMMUNITY")
                        mapper.writeValueAsString(node)
                    } else raw
                }.getOrElse { raw }
            }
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
                this.metadata = metadata
                sourceMaterialId = materialId.toString()
            }
        }
        contentRepository.saveAll(copies)
        val primary = copies.minByOrNull { it.orderIndex } ?: throw notFound("Copied material has no blocks")
        return AdoptedPublicMaterialPayload(
            postId = newPost.id.toString(),
            materialId = primary.id.toString(),
            title = newPost.title,
            blockCount = copies.size,
            duplicate = false,
            adoptedFromMaterialId = materialId.toString(),
        )
    }

    private fun gradeMatches(raw: String?, wanted: String): Boolean {
        if (raw.isNullOrBlank()) return true
        val a = raw.filter { it.isDigit() }.take(2)
        val b = wanted.filter { it.isDigit() }.take(2)
        return if (a.isNotEmpty() && b.isNotEmpty()) a == b else raw.contains(wanted, ignoreCase = true)
    }

    /** Upserts a post by its client id (a UUID); a replayed create converges. */
    @Transactional
    fun createPost(teacher: UserEntity, payload: TeacherPostPayload): TeacherPostPayload {
        requireTeacher(teacher)
        val id = runCatching { UUID.fromString(payload.id) }.getOrNull()
        val entity = (id?.let { postRepository.findById(it).orElse(null) }) ?: LearningPostEntity().apply {
            this.id = id ?: UUID.randomUUID()
            this.createdBy = teacher.id
        }
        if (entity.createdBy != teacher.id) throw ApiException(ApiErrorCode.FORBIDDEN, "Not your content")
        applyPost(entity, payload, teacher)
        postRepository.save(entity)
        return postPayload(entity, teacher.name)
    }

    /** Edits a material in place, preserving its id and analytics. */
    @Transactional
    fun updateMaterial(teacher: UserEntity, materialIdRaw: String, request: MaterialUpdateRequest): TeacherContentPayload {
        requireTeacher(teacher)
        val materialId = runCatching { UUID.fromString(materialIdRaw) }.getOrNull()
            ?: throw invalidArgument("material id is not a valid identifier")
        val post = postRepository.findById(runCatching { UUID.fromString(request.content.postId) }.getOrNull() ?: throw invalidArgument("post id is not a valid identifier"))
            .orElse(null) ?: throw notFound("Post not found")
        if (post.createdBy != teacher.id) throw ApiException(ApiErrorCode.FORBIDDEN, "Not your content")
        val existing = contentRepository.findById(materialId).orElse(null)
        if (existing != null && existing.postId != post.id) throw notFound("Material not found")
        val content = existing ?: LearningContentEntity().apply {
            id = materialId
            this.postId = post.id
        }
        applyPost(post, request.post, teacher)
        postRepository.save(post)
        applyContent(content, request.content, post.id)
        contentRepository.save(content)
        return contentPayload(content)
    }

    /**
     * Publishes the parent post immediately, or holds it as SCHEDULED until the
     * supplied publish instant (docs/ongoing/api_content_changes.md section 1.3).
     */
    @Transactional
    fun publishMaterial(teacher: UserEntity, materialIdRaw: String, publishDate: Long?): TeacherContentPayload {
        requireTeacher(teacher)
        // A quick quiz publishes through the legacy post_{examId} id. The exam is
        // the source of truth; this route must create/upsert its hub projection
        // instead of treating the id as a material UUID (assumptions §134).
        if (materialIdRaw.startsWith("post_")) {
            val clientId = materialIdRaw.removePrefix("post_")
            val exam = examRepository.findByClientId(clientId)
                ?: runCatching { UUID.fromString(clientId) }.getOrNull()?.let { examRepository.findById(it).orElse(null) }
                ?: throw notFound("Quiz not found")
            if (exam.createdBy != teacher.id) throw ApiException(ApiErrorCode.FORBIDDEN, "Not your quiz")
            if (exam.status != com.afrithecus.brainbox.api.exams.model.ExamStatus.PUBLISHED) {
                exam.status = com.afrithecus.brainbox.api.exams.model.ExamStatus.PUBLISHED
                examRepository.saveAndFlush(exam)
            }
            quizProjection.project(exam)
            val post = postRepository.findBySourceExamId(exam.id) ?: throw notFound("Quiz content not found")
            val content = contentRepository.findAllByPostIdOrderByOrderIndexAsc(post.id).firstOrNull()
                ?: throw notFound("Quiz content not found")
            return contentPayload(content)
        }
        val content = ownContent(teacher, materialIdRaw)
        val post = postRepository.findById(content.postId).orElseThrow { notFound("Post not found") }
        val now = clock.instant()
        if (publishDate != null && publishDate > now.toEpochMilli()) {
            post.status = SCHEDULED
            post.publishAt = Instant.ofEpochMilli(publishDate)
            post.isPublished = false
        } else {
            post.status = PUBLISHED
            post.publishAt = null
            post.isPublished = true
        }
        if (post.visibility == MaterialVisibility.GLOBAL && post.status == PUBLISHED) {
            post.reviewState = REVIEW_UNREVIEWED
        }
        post.updatedAt = now
        postRepository.save(post)
        recordVersion(teacher, post)
        return contentPayload(content)
    }

    /** Hides the material from learners without deleting it. Idempotent. */
    @Transactional
    fun archiveMaterial(teacher: UserEntity, materialIdRaw: String): TeacherContentPayload {
        requireTeacher(teacher)
        val content = ownContent(teacher, materialIdRaw)
        val post = postRepository.findById(content.postId).orElseThrow { notFound("Post not found") }
        post.status = ARCHIVED
        post.publishAt = null
        post.isPublished = false
        post.updatedAt = clock.instant()
        postRepository.save(post)
        return contentPayload(content)
    }

    /** Restores an archived material. Idempotent. */
    @Transactional
    fun unarchiveMaterial(teacher: UserEntity, materialIdRaw: String): TeacherContentPayload {
        requireTeacher(teacher)
        val content = ownContent(teacher, materialIdRaw)
        val post = postRepository.findById(content.postId).orElseThrow { notFound("Post not found") }
        post.status = PUBLISHED
        post.publishAt = null
        post.isPublished = true
        if (post.visibility == MaterialVisibility.GLOBAL) post.reviewState = REVIEW_UNREVIEWED
        post.updatedAt = clock.instant()
        postRepository.save(post)
        return contentPayload(content)
    }

    /** Flips scheduled posts whose instant has arrived so learners can see them. */
    @Scheduled(fixedDelay = 60_000)
    @Transactional
    fun publishDueContent() {
        postRepository.findAllByStatusAndPublishAtLessThanEqual(SCHEDULED, clock.instant())
            .forEach { post ->
                post.status = PUBLISHED
                post.isPublished = true
                post.publishAt = null
                if (post.visibility == MaterialVisibility.GLOBAL) post.reviewState = REVIEW_UNREVIEWED
                post.updatedAt = clock.instant()
                postRepository.save(post)
            }
    }

    @Transactional
    fun deleteMaterial(teacher: UserEntity, materialIdRaw: String) {
        requireTeacher(teacher)
        val content = ownContent(teacher, materialIdRaw)
        contentRepository.delete(content)
        if (contentRepository.findAllByPostIdOrderByOrderIndexAsc(content.postId).isEmpty()) {
            postRepository.deleteById(content.postId)
        }
    }

    // ---------------------------------------------------------------- drafts

    @Transactional(readOnly = true)
    fun drafts(teacher: UserEntity): List<TeacherContentDraftPayload> =
        draftRepository.findAllByTeacherIdOrderByLastModifiedDesc(teacher.id).map(::draftPayload)

    @Transactional
    fun saveDraft(teacher: UserEntity, payload: TeacherContentDraftPayload): TeacherContentDraftPayload {
        requireTeacher(teacher)
        val clientId = payload.id.takeIf { it.isNotBlank() } ?: "draft_" + UUID.randomUUID()
        val row = draftRepository.findByClientId(clientId) ?: ContentDraftEntity().apply {
            this.clientId = clientId
            this.teacherId = teacher.id
        }
        if (row.teacherId != teacher.id) throw ApiException(ApiErrorCode.FORBIDDEN, "Not your draft")
        row.contentType = materialType(payload.type)
        row.title = payload.title.trim()
        row.description = payload.description
        row.subject = payload.subject
        row.customSubjectName = payload.customSubjectName
        row.gradeLevel = payload.gradeLevel
        row.topic = payload.topic
        row.body = payload.body
        row.mediaUrls = codec.toJson(payload.mediaUrls.filter { it.isNotBlank() })
        row.tags = codec.toJson(payload.tags.filter { it.isNotBlank() })
        row.cbcStrands = codec.toJson(payload.cbcStrands.filter { it.isNotBlank() })
        row.difficulty = payload.difficulty.coerceIn(1, 5)
        row.estimatedMinutes = payload.estimatedMinutes.coerceAtLeast(0)
        row.lastModified = if (payload.lastModified > 0) Instant.ofEpochMilli(payload.lastModified) else clock.instant()
        row.authorName = teacher.name
        row.metadata = payload.metadata
        draftRepository.save(row)
        return draftPayload(row)
    }

    @Transactional
    fun deleteDraft(teacher: UserEntity, draftIdRaw: String) {
        val row = draftRepository.findByClientId(draftIdRaw) ?: return
        if (row.teacherId != teacher.id) throw ApiException(ApiErrorCode.FORBIDDEN, "Not your draft")
        draftRepository.delete(row)
    }

    // ---------------------------------------------------------------- documents

    @Transactional(readOnly = true)
    fun documents(teacher: UserEntity): List<TeacherDocumentPayload> {
        requireTeacher(teacher)
        return fileRepository.findAllByCreatedByAndIsActiveTrueOrderByCreatedAtDesc(teacher.id).map(::documentPayload)
    }

    /** Idempotent by the client-supplied document id (multipart replays converge). */
    @Transactional
    fun uploadDocument(
        teacher: UserEntity,
        id: String?,
        title: String,
        description: String?,
        type: String,
        authorName: String?,
        gradeLevel: String?,
        subject: String?,
        topic: String?,
        fileSizeBytes: Long?,
        file: MultipartFile?,
        /** A confirmed client-direct upload to adopt instead of carrying the bytes. */
        uploadId: String? = null,
    ): TeacherDocumentPayload {
        requireTeacher(teacher)
        if (title.isBlank()) throw invalidArgument("Document title is required")
        val docType = documentType(type)
        val clientId = id?.takeIf { it.isNotBlank() } ?: "doc_" + UUID.randomUUID()
        val existing = fileRepository.findByClientId(clientId)
        if (existing != null && existing.createdBy != teacher.id) throw ApiException(ApiErrorCode.FORBIDDEN, "Not your document")
        val entity = existing ?: ReadableFileEntity().apply {
            this.clientId = clientId
            createdBy = teacher.id
        }
        val confirmed = uploadId?.trim()?.takeIf { it.isNotEmpty() }?.let { id ->
            mediaUploads.confirmedUpload(teacher, id)
                ?: throw invalidArgument("That upload has not been confirmed yet")
        }
        if (confirmed != null && confirmed.kind !in MediaPolicies.DOCUMENT_KINDS) {
            throw invalidArgument("A document must be a PDF, EPUB or text file")
        }
        if (file != null && !file.isEmpty) {
            val stored = mediaService.storeDocument(file)
            mediaService.delete(entity.fileUrl)
            entity.fileUrl = stored.url
            entity.sizeBytes = file.size
        } else if (confirmed != null) {
            // The object was already verified at confirm time; the record just references it.
            mediaService.delete(entity.fileUrl)
            entity.fileUrl = confirmed.url
            confirmed.sizeBytes?.let { entity.sizeBytes = it }
        } else if (fileSizeBytes != null) {
            entity.sizeBytes = fileSizeBytes
        }
        entity.title = title.trim()
        entity.description = description
        entity.authorName = authorName ?: teacher.name
        entity.gradeLevel = gradeLevel
        entity.subject = subject?.takeIf { it.isNotBlank() } ?: "GENERAL"
        entity.topic = topic
        entity.docType = docType
        entity.fileType = if (docType == "PLAINTEXT") FileType.TXT else FileType.PDF
        entity.scope = LearningScope.SCHOOL
        entity.visibility = MaterialVisibility.SCHOOL
        entity.schoolId = teacher.schoolId
        entity.isActive = true
        fileRepository.save(entity)
        return documentPayload(entity)
    }

    /** Repeat-safe: an unknown document is treated as already deleted. */
    @Transactional
    fun deleteDocument(teacher: UserEntity, documentIdRaw: String) {
        val entity = fileRepository.findByClientId(documentIdRaw)
            ?: runCatching { UUID.fromString(documentIdRaw) }.getOrNull()?.let { fileRepository.findById(it).orElse(null) }
            ?: return
        if (entity.createdBy != teacher.id) throw ApiException(ApiErrorCode.FORBIDDEN, "Not your document")
        mediaService.delete(entity.fileUrl)
        fileRepository.delete(entity)
    }

    private fun documentPayload(entity: ReadableFileEntity): TeacherDocumentPayload {
        val provenance = provenanceService.of(entity.id)
        return TeacherDocumentPayload(
            id = entity.clientId ?: entity.id.toString(),
            title = entity.title,
            author = entity.authorName.orEmpty(),
            description = entity.description.orEmpty(),
            type = entity.docType ?: entity.fileType.name,
            source = DocumentSourcePayload(entity.fileUrl),
            sourcePath = entity.fileUrl,
            pageCount = entity.pageCount.takeIf { it > 0 },
            fileSizeBytes = entity.sizeBytes.takeIf { it > 0 },
            addedAt = entity.createdAt.toEpochMilli(),
            teacherId = entity.createdBy.toString(),
            grade = entity.gradeLevel,
            subject = entity.subject,
            scope = entity.scope.name,
            schoolId = entity.schoolId?.toString(),
            generated = provenance.generated,
            reviewState = provenance.reviewState,
        )
    }

    private fun documentType(raw: String): String {
        val upper = raw.trim().uppercase()
        if (upper in DOCUMENT_TYPES) return upper
        throw invalidArgument("Unsupported document type: " + raw)
    }

    // ---------------------------------------------------------------- analytics

    @Transactional(readOnly = true)
    fun usage(teacher: UserEntity, materialIdRaw: String): MaterialUsagePayload {
        requireTeacher(teacher)
        val content = ownContent(teacher, materialIdRaw)
        val rows = homeworkRepository.findAllByRelatedMaterialIdAndIsDraftFalseAndIsActiveTrue(content.id.toString())
            .filter { it.teacherId == teacher.id }
            .sortedByDescending { it.createdAt }
        val examRows = examRepository.findAllByRelatedMaterialId(content.id.toString())
            .filter { it.createdBy == teacher.id }
            .sortedByDescending { it.createdAt }
        val messageRows = messageRepository
            .findAllByRelatedMaterialIdAndSenderIdOrderByCreatedAtDesc(content.id.toString(), teacher.id)
        val groupMessageRows = groupMessageRepository
            .findAllByRelatedMaterialIdAndSenderIdOrderByCreatedAtDesc(content.id.toString(), teacher.id)
        val messageUsage = messageRows.map {
            MaterialUsageItem(
                id = it.id.toString(),
                title = (it.subject ?: snippet(it.body)),
                kind = "MESSAGE",
                classId = it.recipientId?.toString().orEmpty(),
                dueDate = it.createdAt.toEpochMilli(),
                isDraft = false,
                isActive = true,
            )
        } + groupMessageRows.map {
            MaterialUsageItem(
                id = it.id.toString(),
                title = snippet(it.text),
                kind = "CLASS_MESSAGE",
                classId = it.groupId.toString(),
                dueDate = it.createdAt.toEpochMilli(),
                isDraft = false,
                isActive = true,
            )
        }
        return MaterialUsagePayload(
            materialId = content.id.toString(),
            homework = rows.map {
                MaterialUsageItem(
                    id = it.id,
                    title = it.title,
                    kind = it.kind.name,
                    classId = it.classId.toString(),
                    dueDate = it.dueDate.toEpochMilli(),
                    isDraft = it.isDraft,
                    isActive = it.isActive,
                )
            },
            exams = examRows.map {
                MaterialUsageItem(
                    id = it.clientId ?: it.id.toString(),
                    title = it.title,
                    kind = it.examType.name,
                    classId = it.classId?.toString().orEmpty(),
                    dueDate = 0,
                    isDraft = it.status == com.afrithecus.brainbox.api.exams.model.ExamStatus.DRAFT,
                    isActive = it.status != com.afrithecus.brainbox.api.exams.model.ExamStatus.ARCHIVED,
                )
            },
            messages = messageUsage,
            total = rows.size + examRows.size + messageUsage.size,
        )
    }

    // ---------------------------------------------------------------- versions

    @Transactional(readOnly = true)
    fun materialVersions(teacher: UserEntity, materialIdRaw: String): List<MaterialVersionPayload> {
        requireTeacher(teacher)
        val content = ownContent(teacher, materialIdRaw)
        return versionRepository.findAllByMaterialIdOrderByVersionNoDesc(content.id).mapNotNull { version ->
            runCatching {
                val post = mapper.readValue(version.postSnapshot, TeacherPostPayload::class.java)
                val blocks = mapper.readValue(version.blocksSnapshot, Array<TeacherContentPayload>::class.java).toList()
                MaterialVersionPayload(
                    id = version.id.toString(),
                    materialId = version.materialId.toString(),
                    postId = version.postId.toString(),
                    version = version.versionNo,
                    createdAt = version.createdAt.toEpochMilli(),
                    createdBy = version.createdBy.toString(),
                    post = post,
                    blocks = blocks,
                )
            }.getOrNull()
        }
    }

    /** Restores a snapshot and republishes it as a new revision. */
    @Transactional
    fun restoreVersion(teacher: UserEntity, materialIdRaw: String, versionIdRaw: String): TeacherContentPayload {
        requireTeacher(teacher)
        val content = ownContent(teacher, materialIdRaw)
        val versionId = runCatching { UUID.fromString(versionIdRaw) }.getOrNull()
            ?: throw invalidArgument("version id is not a valid identifier")
        val version = versionRepository.findById(versionId).orElse(null)
            ?: throw notFound("Version not found")
        if (version.materialId != content.id || version.createdBy != teacher.id) {
            throw notFound("Version not found")
        }
        val post = postRepository.findById(content.postId).orElseThrow { notFound("Post not found") }
        val snapshot = mapper.readValue(version.postSnapshot, TeacherPostPayload::class.java)
        val blocks = mapper.readValue(version.blocksSnapshot, Array<TeacherContentPayload>::class.java).toList()
        if (blocks.isEmpty()) throw invalidArgument("The version snapshot has no content blocks")

        applyPost(post, snapshot.copy(id = post.id.toString()), teacher)
        post.status = PUBLISHED
        post.publishAt = null
        post.isPublished = true
        post.updatedAt = clock.instant()
        postRepository.save(post)

        val keep = blocks.map { it.id }.toSet()
        contentRepository.findAllByPostIdOrderByOrderIndexAsc(post.id)
            .filter { it.id.toString() !in keep }
            .forEach { contentRepository.delete(it) }
        blocks.forEach { block ->
            val blockId = runCatching { UUID.fromString(block.id) }.getOrNull()
            val target = blockId?.let { contentRepository.findById(it).orElse(null) }
                ?: LearningContentEntity().apply {
                    id = blockId ?: UUID.randomUUID()
                    this.postId = post.id
                }
            applyContent(target, block.copy(postId = post.id.toString()), post.id)
            contentRepository.save(target)
        }
        recordVersion(teacher, post)
        val restored = contentRepository.findAllByPostIdOrderByOrderIndexAsc(post.id).first()
            ?: throw notFound("Restored material has no content blocks")
        return contentPayload(restored)
    }

    private fun recordVersion(teacher: UserEntity, post: LearningPostEntity) {
        val blocks = contentRepository.findAllByPostIdOrderByOrderIndexAsc(post.id)
        if (blocks.isEmpty()) return
        val materialId = blocks.first().id
        val next = (versionRepository.findFirstByMaterialIdOrderByVersionNoDesc(materialId)?.versionNo ?: 0) + 1
        versionRepository.save(MaterialVersionEntity().apply {
            this.materialId = materialId
            this.postId = post.id
            this.createdBy = teacher.id
            this.versionNo = next
            this.postSnapshot = mapper.writeValueAsString(postPayload(post, teacher.name))
            this.blocksSnapshot = mapper.writeValueAsString(blocks.map(::contentPayload))
        })
        val all = versionRepository.findAllByMaterialIdOrderByVersionNoDesc(materialId)
        if (all.size > MAX_VERSIONS) versionRepository.deleteAll(all.drop(MAX_VERSIONS))
    }

    private fun snippet(raw: String?): String {
        val text = raw.orEmpty().replace(Regex("\\s+"), " ").trim()
        return if (text.length > 80) text.take(77) + "…" else text.ifEmpty { "Shared material" }
    }

    @Transactional(readOnly = true)
    fun analytics(teacher: UserEntity, contentIdRaw: String): ContentAnalyticsPayload {
        requireTeacher(teacher)
        val content = ownContent(teacher, contentIdRaw)
        val postId = content.postId
        val viewRows = viewRepository.findAllByPostId(postId)
        val viewDays = viewRows.size
        val uniqueViewers = viewRows.map { it.userId }.distinct().size
        val progress = progressRepository.findAllByPostId(postId)
        val completions = progress.count { it.completed }
        val progressByUser = progress.associateBy { it.userId }
        val sessions = sessionRepository.findAllByPostId(postId)
        val timeByUser = sessions.groupBy { it.userId }
            .mapValues { (_, rows) -> rows.sumOf { it.activeSeconds.toLong() } }
        val timeTrackedLearners = timeByUser.count { it.value > 0 }
        val trackedAverage = if (timeTrackedLearners == 0) null else
            round2(timeByUser.values.filter { it > 0 }.average())
        val viewerIds = (viewRows.map { it.userId } + progress.map { it.userId } + sessions.map { it.userId }).distinct()
        val students = userRepository.findAllById(viewerIds).associateBy { it.id }
        val scores = progress.mapNotNull { it.quizScore.takeIf { s -> s >= 0 }?.toDouble() }
        return ContentAnalyticsPayload(
            contentId = content.id.toString(),
            views = viewDays,
            completions = completions,
            averageTimeSpentSeconds = (trackedAverage ?: 0.0).toLong(),
            averageQuizScore = if (scores.isEmpty()) null else (scores.average() * 100).toInt() / 100.0,
            engagementRate = if (uniqueViewers == 0) 0.0 else ((completions * 10000 / uniqueViewers) / 100.0),
            studentEngagement = viewerIds.mapNotNull { userId ->
                val student = students[userId] ?: return@mapNotNull null
                val row = progressByUser[userId]
                StudentEngagementPayload(
                    studentId = userId.toString(),
                    studentName = student.name,
                    status = if (row?.completed == true) "COMPLETED" else "VIEWED",
                    timeSpentSeconds = timeByUser[userId] ?: 0L,
                    lastAccessedAt = row?.lastViewedAt?.toEpochMilli()
                        ?: viewRows.filter { it.userId == userId }.maxOfOrNull { it.createdAt.toEpochMilli() }
                        ?: sessions.filter { it.userId == userId }.maxOfOrNull { it.endedAt.toEpochMilli() }
                        ?: 0L,
                    quizScore = row?.quizScore?.takeIf { it >= 0 },
                )
            }.sortedByDescending { it.lastAccessedAt },
            uniqueViewers = uniqueViewers,
            viewDays = viewDays,
            timeTracked = timeTrackedLearners > 0,
            timeTrackedLearners = timeTrackedLearners,
            totalTimeSpentSeconds = timeByUser.values.sum(),
        )
    }

    @Transactional(readOnly = true)
    fun lineage(teacher: UserEntity, contentIdRaw: String): MaterialLineagePayload {
        requireTeacher(teacher)
        val content = ownContent(teacher, contentIdRaw)
        val blocks = contentRepository.findAllByPostIdOrderByOrderIndexAsc(content.postId)
        val sourceIds = blocks.mapNotNull { it.sourceMaterialId?.takeIf { id -> id.isNotBlank() } }.distinct()
        val copiedFrom = sourceIds.firstOrNull()?.let { sourceId ->
            val sourceBlock = runCatching { UUID.fromString(sourceId) }.getOrNull()
                ?.let { contentRepository.findById(it).orElse(null) }
                ?: return@let null
            val sourcePost = postRepository.findById(sourceBlock.postId).orElse(null) ?: return@let null
            MaterialLineageItem(
                materialId = sourceBlock.id.toString(),
                postId = sourcePost.id.toString(),
                title = sourcePost.title,
                authorName = userRepository.findById(sourcePost.createdBy).orElse(null)?.name.orEmpty(),
                createdAt = sourcePost.createdAt.toEpochMilli(),
            )
        }
        val copies = contentRepository.findAllBySourceMaterialId(content.id.toString())
            .mapNotNull { block ->
                val post = postRepository.findById(block.postId).orElse(null) ?: return@mapNotNull null
                if (post.createdBy != teacher.id) return@mapNotNull null
                MaterialLineageItem(
                    materialId = block.id.toString(),
                    postId = post.id.toString(),
                    title = post.title,
                    authorName = userRepository.findById(post.createdBy).orElse(null)?.name.orEmpty(),
                    createdAt = post.createdAt.toEpochMilli(),
                )
            }
            .sortedByDescending { it.createdAt }
        return MaterialLineagePayload(
            materialId = content.id.toString(),
            copiedFrom = copiedFrom,
            copies = copies,
        )
    }

    @Transactional(readOnly = true)
    fun insights(teacher: UserEntity, contentIdRaw: String, range: String? = null): MaterialInsightPayload {
        requireTeacher(teacher)
        val content = ownContent(teacher, contentIdRaw)
        val post = postRepository.findById(content.postId).orElseThrow { notFound("Post not found") }
        return materialInsightService.insight(teacher, content, post, range ?: "8w")
    }

    @Transactional(readOnly = true)
    fun insightSummary(teacher: UserEntity, range: String? = null): MaterialInsightSummaryPayload {
        requireTeacher(teacher)
        return materialInsightService.summary(teacher, range ?: "8w")
    }

    // ---------------------------------------------------------------- mapping

    private fun applyPost(entity: LearningPostEntity, payload: TeacherPostPayload, teacher: UserEntity) {
        entity.title = payload.title.trim()
        entity.subject = payload.subject.trim().ifBlank { "GENERAL" }
        entity.topic = payload.topic.takeIf { it.isNotBlank() }
        entity.subtopic = payload.subtopic.takeIf { it.isNotBlank() }
        entity.imageUrl = payload.imageUrl.takeIf { it.isNotBlank() }
        entity.description = payload.description.takeIf { it.isNotBlank() }
        entity.estimatedMinutes = payload.estimatedMinutes.coerceAtLeast(0)
        entity.difficulty = payload.difficulty.coerceIn(1, 5)
        entity.tags = codec.toJson(payload.tags.filter { it.isNotBlank() })
        entity.gradeLevel = payload.gradeLevel.takeIf { it.isNotBlank() }
        entity.scope = runCatching { LearningScope.valueOf(payload.scope.uppercase()) }.getOrDefault(LearningScope.SCHOOL_GRADE_CLASS)
        entity.visibility = MaterialVisibility.from(payload.visibility)
            ?: MaterialVisibility.fromScope(entity.scope)
        entity.schoolId = payload.schoolId?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: teacher.schoolId
        entity.teacherId = teacher.id
        entity.cbcStrand = payload.cbcStrand
        entity.cbcSubStrand = payload.cbcSubStrand
        entity.customSubjectName = payload.customSubjectName
        entity.isFeatured = payload.isFeatured
        val status = normalizeStatus(payload.status, payload.isPublished)
        entity.status = status
        entity.isPublished = status == PUBLISHED
        if (status != SCHEDULED) entity.publishAt = null
        // A community-wide share enters the multi-type moderation queue. School
        // and private materials never need platform review.
        entity.reviewState = if (entity.visibility == MaterialVisibility.GLOBAL && status == PUBLISHED) {
            REVIEW_UNREVIEWED
        } else {
            REVIEW_REVIEWED
        }
        entity.updatedAt = clock.instant()
    }

    private fun applyContent(entity: LearningContentEntity, payload: TeacherContentPayload, postId: UUID) {
        entity.postId = postId
        entity.contentTypeLabel = materialType(payload.type)
        entity.contentType = canonicalType(payload.type)
        entity.title = payload.title.takeIf { it.isNotBlank() }
        entity.content = payload.content
        entity.durationMinutes = payload.durationMinutes.coerceAtLeast(0)
        entity.orderIndex = payload.orderIndex
        entity.thumbnailUrl = payload.thumbnailUrl
        entity.metadata = payload.metadata
        entity.sourceMaterialId = payload.metadata?.let { raw ->
            runCatching { mapper.readTree(raw).get("sourceMaterialId")?.asString() }.getOrNull()
        }?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun postPayload(entity: LearningPostEntity, authorName: String) = TeacherPostPayload(
        id = entity.id.toString(),
        title = entity.title,
        subject = entity.subject,
        topic = entity.topic.orEmpty(),
        subtopic = entity.subtopic.orEmpty(),
        gradeLevel = entity.gradeLevel.orEmpty(),
        imageUrl = entity.imageUrl.orEmpty(),
        description = entity.description.orEmpty(),
        estimatedMinutes = entity.estimatedMinutes,
        difficulty = entity.difficulty,
        tags = codec.parseList(entity.tags) ?: emptyList(),
        createdAt = entity.createdAt.toEpochMilli(),
        viewCount = entity.viewCount,
        likeCount = entity.likeCount,
        isFeatured = entity.isFeatured,
        isTrending = entity.viewCount >= TRENDING_VIEWS,
        cbcStrand = entity.cbcStrand,
        cbcSubStrand = entity.cbcSubStrand,
        authorName = authorName,
        scope = entity.scope.name,
        visibility = entity.visibility.name,
        schoolId = entity.schoolId?.toString(),
        teacherId = entity.teacherId?.toString(),
        customSubjectName = entity.customSubjectName,
        isPublished = entity.isPublished,
        status = effectiveStatus(entity),
    )

    private fun contentPayload(entity: LearningContentEntity, series: MaterialPathService.SeriesMeta? = null) = TeacherContentPayload(
        id = entity.id.toString(),
        postId = entity.postId.toString(),
        type = entity.contentTypeLabel ?: entity.contentType.name,
        title = entity.title.orEmpty(),
        content = entity.content.orEmpty(),
        durationMinutes = entity.durationMinutes,
        orderIndex = entity.orderIndex,
        thumbnailUrl = entity.thumbnailUrl,
        metadata = entity.metadata,
        seriesId = series?.seriesId,
        seriesTitle = series?.title,
        seriesPosition = series?.position,
        seriesTotal = series?.total,
    )

    private fun draftPayload(entity: ContentDraftEntity) = TeacherContentDraftPayload(
        id = entity.clientId,
        teacherId = entity.teacherId.toString(),
        type = entity.contentType,
        title = entity.title,
        description = entity.description,
        subject = entity.subject,
        customSubjectName = entity.customSubjectName,
        gradeLevel = entity.gradeLevel,
        topic = entity.topic,
        body = entity.body,
        mediaUrls = codec.parseList(entity.mediaUrls) ?: emptyList(),
        tags = codec.parseList(entity.tags) ?: emptyList(),
        cbcStrands = codec.parseList(entity.cbcStrands) ?: emptyList(),
        difficulty = entity.difficulty,
        estimatedMinutes = entity.estimatedMinutes,
        lastModified = entity.lastModified.toEpochMilli(),
        authorName = entity.authorName.orEmpty(),
        metadata = entity.metadata,
    )

    private fun ownContent(teacher: UserEntity, raw: String): LearningContentEntity {
        val id = runCatching { UUID.fromString(raw) }.getOrNull()
            ?: throw invalidArgument("material id is not a valid identifier")
        val content = contentRepository.findById(id).orElse(null) ?: throw notFound("Material not found")
        val post = postRepository.findById(content.postId).orElse(null) ?: throw notFound("Post not found")
        if (post.createdBy != teacher.id) throw ApiException(ApiErrorCode.FORBIDDEN, "Not your content")
        return content
    }

    /** Validates the client material type and returns its canonical label. */
    private fun materialType(raw: String): String {
        val upper = raw.trim().uppercase()
        if (upper in MATERIAL_TYPES) return upper
        throw invalidArgument("Unknown content type: " + raw)
    }

    /** Maps a client material type onto the canonical learning_content enum. */
    private fun canonicalType(raw: String): ContentType = when (materialType(raw)) {
        "NOTES" -> ContentType.NOTES
        "VIDEO" -> ContentType.VIDEO
        "QUIZ" -> ContentType.QUIZ
        "DIAGRAM" -> ContentType.DIAGRAM
        else -> ContentType.DOCUMENT
    }

    private fun round2(value: Double): Double = kotlin.math.round(value * 100) / 100

    private fun requireTeacher(user: UserEntity) {
        if (user.role != Role.TEACHER) throw ApiException(ApiErrorCode.FORBIDDEN, "Teacher access only")
    }

    private fun normalizeStatus(raw: String?, published: Boolean): String {
        val value = raw?.trim()?.uppercase().orEmpty()
        if (value in STATUSES) return value
        return if (published) PUBLISHED else ARCHIVED
    }

    /** A scheduled post whose instant has passed reports (and files) as PUBLISHED. */
    private fun effectiveStatus(entity: LearningPostEntity): String {
        val status = entity.status
        val due = entity.publishAt
        if (status == SCHEDULED && due != null && !due.isAfter(clock.instant())) return PUBLISHED
        return status
    }

    private companion object {
        const val REVIEW_UNREVIEWED = "UNREVIEWED"
        const val REVIEW_REVIEWED = "REVIEWED"
        const val TRENDING_VIEWS = 100
        const val MAX_VERSIONS = 20
        const val PUBLISHED = "PUBLISHED"
        const val SCHEDULED = "SCHEDULED"
        const val ARCHIVED = "ARCHIVED"
        val STATUSES = setOf(PUBLISHED, SCHEDULED, ARCHIVED)
        val MATERIAL_TYPES = setOf("NOTES", "VIDEO", "QUIZ", "FLASHCARDS", "PDF", "EPUB", "PLAINTEXT", "DIAGRAM", "DOCUMENT", "PRACTICE_PAPER")
        val DOCUMENT_TYPES = setOf("PDF", "EPUB", "PLAINTEXT")
    }
}
