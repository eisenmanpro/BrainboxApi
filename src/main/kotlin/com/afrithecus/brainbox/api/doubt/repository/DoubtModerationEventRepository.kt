package com.afrithecus.brainbox.api.doubt.repository

import com.afrithecus.brainbox.api.doubt.entity.DoubtModerationEventEntity
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface DoubtModerationEventRepository : JpaRepository<DoubtModerationEventEntity, UUID> {
    fun findAllByQuestionIdOrderByCreatedAtDesc(questionId: UUID): List<DoubtModerationEventEntity>
}
