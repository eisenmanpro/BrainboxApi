package com.afrithecus.brainbox.api.learning.repository

import com.afrithecus.brainbox.api.learning.entity.LearningPostEntity
import org.springframework.data.jpa.repository.JpaRepository
import java.time.Instant
import java.util.UUID

interface LearningPostRepository : JpaRepository<LearningPostEntity, UUID> {

    fun findAllByReviewStateOrderByCreatedAtAsc(reviewState: String): List<LearningPostEntity>


    fun findAllByIsPublishedTrue(): List<LearningPostEntity>

    fun findAllByCreatedByOrderByCreatedAtDesc(createdBy: UUID): List<LearningPostEntity>

    fun findAllByCreatedByIn(createdBy: Collection<UUID>): List<LearningPostEntity>
    fun findAllByStatusAndPublishAtLessThanEqual(status: String, at: Instant): List<LearningPostEntity>

    fun findBySourceExamId(sourceExamId: UUID): LearningPostEntity?
}
