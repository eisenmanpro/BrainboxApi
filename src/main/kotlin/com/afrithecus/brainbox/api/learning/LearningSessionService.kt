package com.afrithecus.brainbox.api.learning

import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.learning.entity.LearningContentSessionEntity
import com.afrithecus.brainbox.api.learning.entity.LearningPostEntity
import com.afrithecus.brainbox.api.learning.repository.LearningContentRepository
import com.afrithecus.brainbox.api.learning.repository.LearningContentSessionRepository
import com.afrithecus.brainbox.api.learning.repository.LearningPostRepository
import com.afrithecus.brainbox.api.learning.web.LearningSessionPayload
import com.afrithecus.brainbox.api.learning.web.LearningSessionRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * Persists learner active time. The endpoint is a session upsert rather than an
 * append log: a client may flush the same session several times, and only the
 * largest observed active time is kept.
 */
@Service
class LearningSessionService(
    private val sessionRepository: LearningContentSessionRepository,
    private val postRepository: LearningPostRepository,
    private val contentRepository: LearningContentRepository,
    private val materialAccess: MaterialAccessService,
    private val clock: Clock,
) {
    private val maxSessionSeconds = 4 * 60 * 60
    private val clockSkew = Duration.ofMinutes(5)

    @Transactional
    fun recordForPost(user: UserEntity, postIdRaw: String, request: LearningSessionRequest): LearningSessionPayload {
        val post = visiblePost(user, postIdRaw)
        val materialId = request.materialId?.trim()?.takeIf { it.isNotEmpty() }?.let { raw ->
            val id = runCatching { UUID.fromString(raw) }.getOrNull()
                ?: throw invalidArgument("material id is not a valid identifier")
            val content = contentRepository.findById(id).orElse(null)
                ?: throw notFound("Learning material not found")
            if (content.postId != post.id) throw invalidArgument("material does not belong to that post")
            content.id
        }
        return upsert(user, post, materialId, request)
    }

    @Transactional
    fun recordForMaterial(user: UserEntity, materialIdRaw: String, request: LearningSessionRequest): LearningSessionPayload {
        val materialId = runCatching { UUID.fromString(materialIdRaw.trim()) }.getOrNull()
            ?: throw invalidArgument("material id is not a valid identifier")
        val content = contentRepository.findById(materialId).orElse(null)
            ?: throw notFound("Learning material not found")
        val post = postRepository.findById(content.postId).orElse(null)
            ?: throw notFound("Learning material not found")
        if (!post.isPublished || !materialAccess.canRead(post, user)) throw notFound("Learning material not found")
        return upsert(user, post, content.id, request)
    }

    private fun upsert(
        user: UserEntity,
        post: LearningPostEntity,
        materialId: UUID?,
        request: LearningSessionRequest,
    ): LearningSessionPayload {
        val sessionId = request.sessionId.trim()
        if (sessionId.isEmpty() || sessionId.length > 120) {
            throw invalidArgument("sessionId must be 1-120 characters")
        }
        val now = clock.instant()
        val startedAt = Instant.ofEpochMilli(request.startedAt)
        val endedAt = Instant.ofEpochMilli(request.endedAt)
        if (endedAt.isBefore(startedAt)) throw invalidArgument("endedAt must not be before startedAt")
        if (startedAt.isAfter(now.plus(clockSkew)) || endedAt.isAfter(now.plus(clockSkew))) {
            throw invalidArgument("session timestamps cannot be in the future")
        }
        if (request.activeSeconds !in 1..maxSessionSeconds) {
            throw invalidArgument("activeSeconds must be between 1 and $maxSessionSeconds")
        }
        val elapsed = Duration.between(startedAt, endedAt).seconds
        if (request.activeSeconds > elapsed + clockSkew.seconds) {
            throw invalidArgument("activeSeconds cannot exceed the session duration")
        }

        val existing = sessionRepository.findByUserIdAndClientSessionId(user.id, sessionId)
        if (existing != null && existing.postId != post.id) {
            throw invalidArgument("sessionId already belongs to another material")
        }
        val row = existing ?: LearningContentSessionEntity().apply {
            this.userId = user.id
            this.postId = post.id
            this.clientSessionId = sessionId
        }
        val increased = request.activeSeconds > row.activeSeconds
        if (increased) row.activeSeconds = request.activeSeconds
        if (existing == null) {
            row.startedAt = startedAt
            row.endedAt = endedAt
        } else {
            if (startedAt.isBefore(row.startedAt)) row.startedAt = startedAt
            if (endedAt.isAfter(row.endedAt)) row.endedAt = endedAt
        }
        if (materialId != null) row.materialId = materialId
        row.updatedAt = now
        sessionRepository.save(row)
        return LearningSessionPayload(
            sessionId = sessionId,
            postId = post.id.toString(),
            materialId = row.materialId?.toString(),
            startedAt = row.startedAt.toEpochMilli(),
            endedAt = row.endedAt.toEpochMilli(),
            activeSeconds = row.activeSeconds,
            recorded = existing == null || increased,
        )
    }

    private fun visiblePost(user: UserEntity, raw: String): LearningPostEntity {
        val id = runCatching { UUID.fromString(raw.trim()) }.getOrNull()
            ?: throw invalidArgument("post id is not a valid identifier")
        val post = postRepository.findById(id).orElse(null) ?: throw notFound("Post not found")
        if (!post.isPublished || !materialAccess.canRead(post, user)) throw notFound("Post not found")
        return post
    }
}
