package com.afrithecus.brainbox.api.homework.repository

import com.afrithecus.brainbox.api.homework.entity.HomeworkDraftEntity
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface HomeworkDraftRepository : JpaRepository<HomeworkDraftEntity, String> {

    fun findAllByTeacherIdOrderByUpdatedAtDesc(teacherId: UUID): List<HomeworkDraftEntity>

    fun findByIdAndTeacherId(id: String, teacherId: UUID): HomeworkDraftEntity?
}
