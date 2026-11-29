package com.afrithecus.brainbox.api.identity.repository

import com.afrithecus.brainbox.api.identity.entity.TeacherAssignmentStateEntity
import org.springframework.data.jpa.repository.JpaRepository
import java.time.Instant
import java.util.UUID

interface TeacherAssignmentStateRepository : JpaRepository<TeacherAssignmentStateEntity, UUID> {

    fun findAllByClassDeadlineAtBefore(cutoff: Instant): List<TeacherAssignmentStateEntity>

    fun findAllByFrozenForNoClassTrue(): List<TeacherAssignmentStateEntity>
}
