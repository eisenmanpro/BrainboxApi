package com.afrithecus.brainbox.api.content.repository

import com.afrithecus.brainbox.api.content.entity.ContentGenerationScheduleEntity
import org.springframework.data.jpa.repository.JpaRepository
import java.time.Instant
import java.util.UUID

interface ContentGenerationScheduleRepository : JpaRepository<ContentGenerationScheduleEntity, UUID> {

    fun findAllByOrderByCreatedAtDesc(): List<ContentGenerationScheduleEntity>

    fun findByEnabledTrueAndNextRunAtLessThanEqualOrderByNextRunAtAsc(now: Instant): List<ContentGenerationScheduleEntity>
}
