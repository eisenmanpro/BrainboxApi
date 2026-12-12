package com.afrithecus.brainbox.api.learning

import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.common.domain.GradeNormalizer
import com.afrithecus.brainbox.api.content.ContentProvenanceService
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.learning.entity.LearningContentEntity
import com.afrithecus.brainbox.api.learning.entity.LearningPostEntity
import com.afrithecus.brainbox.api.learning.entity.LearningViewEntity
import com.afrithecus.brainbox.api.learning.model.ContentType
import com.afrithecus.brainbox.api.learning.model.LearningScope
import com.afrithecus.brainbox.api.learning.repository.LearningContentRepository
import com.afrithecus.brainbox.api.learning.repository.LearningPostRepository
import com.afrithecus.brainbox.api.learning.repository.LearningViewRepository
import com.afrithecus.brainbox.api.learning.web.CreateContentRequest
import com.afrithecus.brainbox.api.learning.web.CreatePostRequest
import com.afrithecus.brainbox.api.learning.web.LearningContentPayload
import com.afrithecus.brainbox.api.learning.web.LearningPostPayload
import com.afrithecus.brainbox.api.learning.web.LearningPreviewPayload
import com.afrithecus.brainbox.api.learning.web.QuizQuestionRequest
import com.afrithecus.brainbox.api.exams.QuestionCodec
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * Learning hub: scope-filtered discovery, key-sanitized content delivery and
 * deduplicated view tracking (doc 03 §1-§2).
 */
@Service
class LearningService(
    private val postRepository: LearningPostRepository,
    private val contentRepository: LearningContentRepository,
    private val viewRepository: LearningViewRepository,
    private val codec: QuestionCodec,
    private val mapper: ObjectMapper,
    private val userRepository: UserRepository,
    private val provenanceService: ContentProvenanceService,
    private val materialAccess: MaterialAccessService,
    private val materialPathService: MaterialPathService,
    private val clock: Clock,
) {

    @Transactional(readOnly = true)
    fun featured(user: UserEntity): List<LearningPostPayload> =
        withPreviews(visiblePosts(user).filter { it.isFeatured }.sortedByDescending { it.createdAt })

    @Transactional(readOnly = true)
    fun trending(user: UserEntity): List<LearningPostPayload> =
        withPreviews(visiblePosts(user).sortedByDescending { it.viewCount }.take(TRENDING_LIMIT), trending = true)

    /**
     * Exam-relevant material for the Exam Hub library: posts whose first block is
     * a quiz or practice paper. Notes, study guides and lesson pages are excluded
     * even when they contain a quiz later in the material.
     */
    @Transactional(readOnly = true)
    fun examMaterials(user: UserEntity): List<LearningPostPayload> {
        val posts = visiblePosts(user).sortedByDescending { it.createdAt }
        if (posts.isEmpty()) return emptyList()
        val primaryTypes = primaryContentTypes(posts)
        return withPreviews(posts.filter { primaryTypes[it.id] in EXAM_MATERIAL_TYPES })
    }

    @Transactional(readOnly = true)
    fun bySubject(user: UserEntity, subject: String): List<LearningPostPayload> =
        withPreviews(
            visiblePosts(user).filter { it.subject.equals(subject.trim(), ignoreCase = true) }
                .sortedByDescending { it.createdAt },
        )

    @Transactional(readOnly = true)
    fun search(user: UserEntity, query: String): List<LearningPostPayload> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        return withPreviews(
            visiblePosts(user)
                .filter { post ->
                    val topic = post.topic
                    val subtopic = post.subtopic
                    post.title.contains(q, ignoreCase = true) ||
                        (topic != null && topic.contains(q, ignoreCase = true)) ||
                        (subtopic != null && subtopic.contains(q, ignoreCase = true)) ||
                        post.subject.contains(q, ignoreCase = true)
                }
                .sortedByDescending { it.viewCount },
        )
    }

    @Transactional(readOnly = true)
    fun detail(user: UserEntity, postIdRaw: String): LearningPostPayload {
        val post = findVisible(user, postIdRaw)
        val blocks = contentRepository.findAllByPostIdOrderByOrderIndexAsc(post.id)
        val path = blocks.firstOrNull()?.let { materialPathService.pathForReader(user, it.id, post) }
        return toPost(post).copy(
            content = blocks.map { toContent(it, includeKeys = false) },
            preview = previewOf(blocks),
            blockCount = blocks.size,
            path = path,
        )
    }

    @Transactional(readOnly = true)
    fun contentOf(user: UserEntity, postIdRaw: String): List<LearningContentPayload> {
        val post = findVisible(user, postIdRaw)
        return contentRepository.findAllByPostIdOrderByOrderIndexAsc(post.id)
            .map { toContent(it, includeKeys = false) }
    }

    /**
     * Open one material block by its material id, not its post id. This is the
     * read path for a material shared through a message or class group: the
     * share grant is checked by [MaterialAccessService], and answer keys are
     * stripped for learner/parent readers while teachers keep the authoring view.
     */
    @Transactional(readOnly = true)
    fun materialDetail(user: UserEntity, materialIdRaw: String): LearningPostPayload {
        val materialId = runCatching { UUID.fromString(materialIdRaw.trim()) }.getOrNull()
            ?: throw invalidArgument("material id is not a valid identifier")
        val content = contentRepository.findById(materialId).orElse(null)
            ?: throw notFound("Learning material not found")
        val post = postRepository.findById(content.postId).orElse(null)
            ?: throw notFound("Learning material not found")
        // An archived quiz projection is not a shared draft; its source exam is gone.
        if (post.sourceExamId != null && !post.isPublished) throw notFound("Learning material not found")
        // A message/group share is an explicit grant, so a shared draft must be
        // readable before it is published. Unrelated users still fail isVisible().
        if (!isVisible(post, user)) throw notFound("Learning material not found")
        val blocks = contentRepository.findAllByPostIdOrderByOrderIndexAsc(post.id)
        val includeKeys = user.role == Role.TEACHER || user.role == Role.ADMIN
        val path = materialPathService.pathForReader(user, content.id, post)
        return toPost(post).copy(
            content = blocks.map { toContent(it, includeKeys) },
            preview = previewOf(blocks),
            blockCount = blocks.size,
            path = path,
        )
    }

    @Transactional
    fun recordView(user: UserEntity, postIdRaw: String) {
        val post = findVisible(user, postIdRaw)
        val dayKey = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC).format(clock.instant())
        val existing = viewRepository.findByUserIdAndPostIdAndDayKey(user.id, post.id, dayKey)
        if (existing == null) {
            viewRepository.save(
                LearningViewEntity().apply {
                    this.postId = post.id
                    this.userId = user.id
                    this.dayKey = dayKey
                }
            )
            post.viewCount = post.viewCount + 1
            postRepository.save(post)
        }
    }

    // ------------------------------------------------------------ internals

    private fun visiblePosts(user: UserEntity): List<LearningPostEntity> =
        postRepository.findAllByIsPublishedTrue().filter { isVisible(it, user) }

    private fun findVisible(user: UserEntity, raw: String): LearningPostEntity {
        val id = runCatching { UUID.fromString(raw) }.getOrNull()
            ?: throw invalidArgument("post id is not a valid identifier")
        val post = postRepository.findById(id).orElse(null) ?: throw notFound("Post not found")
        if (!post.isPublished || !isVisible(post, user)) throw notFound("Post not found")
        return post
    }

    /** Content scope rules (doc 03 §1.2). */
    private fun isVisible(post: LearningPostEntity, user: UserEntity): Boolean =
        materialAccess.canRead(post, user)

    /**
     * Attach card previews to a discovery page. One bulk block query serves the
     * whole page, so list endpoints stay a single DB round-trip per table
     * instead of one detail call per card on the client.
     */
    /** First block type per post, one bulk query for the whole catalogue page. */
    private fun primaryContentTypes(posts: List<LearningPostEntity>): Map<UUID, String> =
        contentRepository.findAllByPostIdIn(posts.map { it.id })
            .groupBy { it.postId }
            .mapValues { (_, rows) ->
                val first = rows.minByOrNull { it.orderIndex } ?: return@mapValues ""
                first.contentTypeLabel ?: first.contentType.name
            }

    private fun withPreviews(posts: List<LearningPostEntity>, trending: Boolean = false): List<LearningPostPayload> {
        if (posts.isEmpty()) return emptyList()
        val blocksByPost = contentRepository.findAllByPostIdIn(posts.map { it.id }).groupBy { it.postId }
        return posts.map { post ->
            val blocks = blocksByPost[post.id].orEmpty().sortedBy { it.orderIndex }
            toPost(post, trending).copy(preview = previewOf(blocks), blockCount = blocks.size)
        }
    }

    /**
     * The first rendered page of a material: the first addressable block id plus
     * a short, plain-text excerpt from the first readable text block. Diagrams
     * and quizzes do not make a useful page preview, so they are skipped for the
     * excerpt while the first block still anchors share/assign actions.
     */
    private fun previewOf(blocks: List<LearningContentEntity>): LearningPreviewPayload? {
        if (blocks.isEmpty()) return null
        val first = blocks.first()
        val textBlock = blocks.firstOrNull {
            val body = it.content?.trim().orEmpty()
            it.contentType != ContentType.DIAGRAM &&
                it.contentType != ContentType.QUIZ &&
                body.isNotEmpty() &&
                !body.startsWith("http://") &&
                !body.startsWith("https://")
        }
        val excerpt = textBlock?.content?.let(::plainPreviewText)?.takeIf { it.isNotEmpty() }
            ?: blocks.firstOrNull { it.contentType == ContentType.QUIZ }
                ?.metadata?.let(::quizPreviewText)
        return LearningPreviewPayload(
            materialId = (textBlock ?: first).id.toString(),
            type = contentTypeForClient(textBlock ?: first),
            title = (textBlock ?: first).title,
            text = excerpt?.take(PREVIEW_TEXT_MAX),
            thumbnailUrl = first.thumbnailUrl ?: blocks.firstOrNull { !it.thumbnailUrl.isNullOrBlank() }?.thumbnailUrl,
        )
    }

    /** First question text of a quiz block; answers/explanations are never included. */
    private fun quizPreviewText(metadata: String): String? =
        runCatching {
            val questions = mapper.readTree(metadata).path("questions")
            if (!questions.isArray) return@runCatching null
            val first = questions.firstOrNull() ?: return@runCatching null
            first.path("text").asText().takeIf { it.isNotBlank() }
        }.getOrNull()

    /** Strip HTML/SVG tags and inline markdown so a card never renders raw markup. */
    private fun plainPreviewText(raw: String): String =
        raw.replace(Regex("<[^>]*>"), " ")
            .replace(Regex("(?m)^\\s{0,3}#{1,6}\\s*"), "")
            .replace(Regex("\\*\\*(.+?)\\*\\*"), "$1")
            .replace(Regex("`([^`]+)`"), "$1")
            .replace(Regex("(?m)^\\s*[-*+]\\s+"), "")
            .replace(Regex("(?m)^\\s*\\d+[.)]\\s+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun toPost(post: LearningPostEntity, trending: Boolean = false): LearningPostPayload {
        val canonical = CanonicalSubject.canonical(post.subject)
        val provenance = provenanceService.of(post.id)
        val custom = post.customSubjectName?.takeIf { it.isNotBlank() }
            ?: post.subject.takeIf { canonical == null }?.trim()?.takeIf { it.isNotEmpty() }
        return LearningPostPayload(
            id = post.id.toString(),
            title = post.title,
            subject = canonical ?: CanonicalSubject.DEFAULT,
            topic = post.topic,
            subtopic = post.subtopic,
            imageUrl = post.imageUrl,
            description = post.description,
            estimatedMinutes = post.estimatedMinutes,
            difficulty = post.difficulty,
            tags = codec.parseList(post.tags),
            scope = post.scope.name,
            schoolId = post.schoolId?.toString(),
            gradeLevel = post.gradeLevel,
            teacherId = post.teacherId?.toString(),
            isFeatured = post.isFeatured,
            isPublished = post.isPublished,
            viewCount = post.viewCount,
            likeCount = post.likeCount,
            createdAt = post.createdAt.toEpochMilli(),
            isTrending = trending,
            cbcStrand = post.cbcStrand,
            cbcSubStrand = post.cbcSubStrand,
            authorName = userRepository.findById(post.createdBy).orElse(null)?.name.orEmpty(),
            customSubjectName = custom,
            status = post.status,
            generated = provenance.generated,
            reviewState = provenance.reviewState,
        )
    }

    /** QUIZ metadata is deep-cleaned of key material for students (doc 03 §2.2). */
    private fun toContent(block: LearningContentEntity, includeKeys: Boolean): LearningContentPayload {
        // The client model is `metadata: String?`, so the JSON tree is re-serialised to text.
        // Key stripping is content-based, not type-based: a checkpoint or question-bearing
        // block must never leak its answer just because its canonical type was authored as
        // NOTES. Notes without key fields are unchanged.
        val metadata: String? = block.metadata?.let { raw ->
            if (!includeKeys) {
                runCatching { mapper.writeValueAsString(stripKeys(mapper.readTree(raw))) }.getOrDefault(raw)
            } else {
                raw
            }
        }
        return LearningContentPayload(
            id = block.id.toString(),
            postId = block.postId.toString(),
            type = contentTypeForClient(block),
            title = block.title,
            content = block.content,
            durationMinutes = block.durationMinutes,
            orderIndex = block.orderIndex,
            thumbnailUrl = block.thumbnailUrl,
            metadata = metadata,
        )
    }

    /**
     * Maps the stored content type onto the client enum (NOTES, VIDEO, QUIZ, FLASHCARDS, PDF,
     * EPUB, PLAINTEXT, DIAGRAM). DOCUMENT has no client enum value, so it projects
     * as PDF; DIAGRAM is a first-class block whose content is server-rendered SVG.
     */
    private fun contentTypeForClient(block: LearningContentEntity): String {
        block.contentTypeLabel?.takeIf { it.isNotBlank() }?.let { return it }
        return when (block.contentType) {
            ContentType.DOCUMENT -> "PDF"
            else -> block.contentType.name
        }
    }

    private fun stripKeys(node: JsonNode): JsonNode {
        if (node.isObject) {
            val copy = (node as? tools.jackson.databind.node.ObjectNode)?.deepCopy()
                ?: return node
            // Remove every key shape the editor/projector can emit. "correct" is the
            // client-side option index emitted alongside "correctAnswer"; "answer" is
            // the checkpoint/quiz field. The denylist is intentionally recursive so a
            // nested checkpoint or matching pair cannot leak through an outer wrapper.
            copy.remove(KEY_FIELDS)
            val names = copy.propertyNames().toList()
            for (name in names) {
                copy.get(name)?.let { child -> copy.replace(name, stripKeys(child)) }
            }
            return copy
        }
        if (node.isArray) {
            val arr = (node as? tools.jackson.databind.node.ArrayNode)?.deepCopy()
                ?: return node
            for (i in 0 until arr.size()) {
                arr.set(i, stripKeys(arr.get(i)))
            }
            return arr
        }
        return node
    }

    // ------------------------------------------------------------ authoring

    @Transactional
    fun createPost(authorUserId: UUID, request: CreatePostRequest): LearningPostPayload {
        val scope = runCatching { LearningScope.valueOf(request.scope.trim().uppercase()) }
            .getOrNull() ?: throw invalidArgument("scope must be GLOBAL, SCHOOL or SCHOOL_GRADE_CLASS")
        if (scope != LearningScope.GLOBAL && request.schoolId == null) {
            throw invalidArgument("scope " + scope.name + " requires a schoolId")
        }
        val post = LearningPostEntity().apply {
            title = request.title.trim()
            subject = request.subject.trim()
            topic = request.topic?.trim()?.takeIf { it.isNotEmpty() }
            subtopic = request.subtopic?.trim()?.takeIf { it.isNotEmpty() }
            imageUrl = request.imageUrl?.trim()?.takeIf { it.isNotEmpty() }
            description = request.description
            estimatedMinutes = request.estimatedMinutes
            difficulty = request.difficulty
            tags = codec.toJson(request.tags)
            this.scope = scope
            visibility = com.afrithecus.brainbox.api.learning.model.MaterialVisibility.fromScope(scope)
            schoolId = request.schoolId?.takeIf { it.isNotBlank() }?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            gradeLevel = request.gradeLevel?.trim()?.takeIf { it.isNotEmpty() }
            teacherId = request.teacherId?.takeIf { it.isNotBlank() }?.let { runCatching { UUID.fromString(it) }.getOrNull() }
            isFeatured = request.isFeatured
            isPublished = request.isPublished
            createdBy = authorUserId
        }
        postRepository.save(post)
        request.content.forEachIndexed { index, block ->
            contentRepository.save(toEntity(post.id, block, index))
        }
        return detailOf(authorUserId, post.id.toString(), includeKeys = true)
    }

    @Transactional(readOnly = true)
    fun adminGet(postIdRaw: String): LearningPostPayload = detailOfAdmin(postIdRaw)

    @Transactional
    fun unpublish(postIdRaw: String) {
        val post = findById(postIdRaw) ?: throw notFound("Post not found")
        post.isPublished = false
        postRepository.save(post)
    }

    internal fun detailOf(authorId: UUID, raw: String, includeKeys: Boolean): LearningPostPayload {
        val post = findById(raw) ?: throw notFound("Post not found")
        val blocks = contentRepository.findAllByPostIdOrderByOrderIndexAsc(post.id)
        return toPost(post).copy(content = blocks.map { toContent(it, includeKeys) })
    }

    private fun detailOfAdmin(raw: String): LearningPostPayload {
        val post = findById(raw) ?: throw notFound("Post not found")
        val blocks = contentRepository.findAllByPostIdOrderByOrderIndexAsc(post.id)
        return toPost(post).copy(content = blocks.map { toContent(it, includeKeys = true) })
    }

    private fun toEntity(postId: UUID, block: CreateContentRequest, index: Int): LearningContentEntity {
        val type = runCatching { ContentType.valueOf(block.type.trim().uppercase()) }.getOrNull()
            ?: throw invalidArgument("content type must be NOTES, VIDEO, QUIZ, DIAGRAM or DOCUMENT")
        val metadataJson = if (type == ContentType.QUIZ) {
            block.quizQuestions?.let(::quizMetadataJson)
        } else {
            null
        }
        return LearningContentEntity().apply {
            this.postId = postId
            contentType = type
            title = block.title
            content = block.content
            durationMinutes = block.durationMinutes
            orderIndex = block.orderIndex ?: index
            thumbnailUrl = block.thumbnailUrl
            metadata = metadataJson
        }
    }

    private fun quizMetadataJson(questions: List<QuizQuestionRequest>): String {
        val payload = questions.map { q ->
            val qType = runCatching {
                com.afrithecus.brainbox.api.exams.model.QuestionType.valueOf(q.type.trim().uppercase())
            }.getOrNull() ?: throw invalidArgument("quiz question type has an invalid value")
            mapOf(
                "text" to q.text,
                "type" to qType.name,
                "options" to (q.options ?: emptyList<String>()),
                "correctAnswer" to q.correctAnswer,
                "explanation" to q.explanation,
                "points" to q.points,
                "matchingPairs" to (q.matchingPairs ?: emptyMap<String, String>()),
            )
        }
        return mapper.writeValueAsString(mapOf("questions" to payload))
    }

    private fun findById(raw: String): LearningPostEntity? =
        runCatching { UUID.fromString(raw) }.getOrNull()?.let { postRepository.findById(it).orElse(null) }

    private companion object {
        const val TRENDING_LIMIT = 20
        const val PREVIEW_TEXT_MAX = 320
        val EXAM_MATERIAL_TYPES = setOf("QUIZ", "PRACTICE_PAPER")

        /**
         * Structured answer-key fields. The list covers the admin quiz projection
         * (`correctAnswer`/`correct`/`matchingPairs`), teacher-authored checkpoints
         * (`answer`) and common aliases clients may store in metadata.
         */
        val KEY_FIELDS = listOf(
            "correctAnswer",
            "correctAnswers",
            "correct",
            "correctOption",
            "correctOptionIndex",
            "correctIndex",
            "answer",
            "answers",
            "answerKey",
            "acceptedAnswers",
            "solution",
            "solutions",
            "explanation",
            "matchingPairs",
            "matchingPair",
        )
    }
}
