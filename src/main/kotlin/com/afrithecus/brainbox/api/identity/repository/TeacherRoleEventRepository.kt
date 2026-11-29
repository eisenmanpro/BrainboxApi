package com.afrithecus.brainbox.api.identity.repository

import com.afrithecus.brainbox.api.identity.entity.TeacherRoleEventEntity
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface TeacherRoleEventRepository : JpaRepository<TeacherRoleEventEntity, UUID> {

    fun findAllByTeacherIdOrderByCreatedAtDesc(teacherId: UUID): List<TeacherRoleEventEntity>
}
