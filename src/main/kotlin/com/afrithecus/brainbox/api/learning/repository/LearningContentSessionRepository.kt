package com.afrithecus.brainbox.api.learning.repository

import com.afrithecus.brainbox.api.learning.entity.LearningContentSessionEntity
import org.springframework.data.jpa.repository.JpaRepository
import java.time.Instant
import java.util.UUID

interface LearningContentSessionRepository : JpaRepository<LearningContentSessionEntity, UUID> {

    fun findByUserIdAndClientSessionId(userId: UUID, clientSessionId: String): LearningContentSessionEntity?

    fun findAllByPostId(postId: UUID): List<LearningContentSessionEntity>

    fun findAllByPostIdIn(postIds: Collection<UUID>): List<LearningContentSessionEntity>

    fun findAllByPostIdAndEndedAtBetween(postId: UUID, from: Instant, to: Instant): List<LearningContentSessionEntity>

    fun findAllByPostIdInAndEndedAtBetween(postIds: Collection<UUID>, from: Instant, to: Instant): List<LearningContentSessionEntity>
}
