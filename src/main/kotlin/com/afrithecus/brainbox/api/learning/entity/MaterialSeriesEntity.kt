package com.afrithecus.brainbox.api.learning.entity

import com.afrithecus.brainbox.api.common.jpa.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.util.UUID

/** A teacher-owned ordered learning path. */
@Entity
@Table(name = "material_series")
class MaterialSeriesEntity : BaseEntity() {

    @Column(name = "teacher_id", nullable = false)
    var teacherId: UUID = UUID.randomUUID()

    @Column(name = "school_id")
    var schoolId: UUID? = null

    @Column(nullable = false, length = 160)
    var title: String = ""

    @Column(columnDefinition = "text")
    var description: String? = null

    @Column(length = 128)
    var subject: String? = null

    @Column(name = "grade_level", length = 64)
    var gradeLevel: String? = null
}
