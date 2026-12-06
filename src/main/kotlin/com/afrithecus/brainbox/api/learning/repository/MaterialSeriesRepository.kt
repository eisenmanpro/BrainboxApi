package com.afrithecus.brainbox.api.learning.repository

import com.afrithecus.brainbox.api.learning.entity.MaterialSeriesEntity
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface MaterialSeriesRepository : JpaRepository<MaterialSeriesEntity, UUID> {

    fun findAllByTeacherIdOrderByUpdatedAtDesc(teacherId: UUID): List<MaterialSeriesEntity>

    fun findByIdAndTeacherId(id: UUID, teacherId: UUID): MaterialSeriesEntity?
}
