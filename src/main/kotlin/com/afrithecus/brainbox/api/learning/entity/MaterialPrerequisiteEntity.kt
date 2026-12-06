package com.afrithecus.brainbox.api.learning.entity

import com.afrithecus.brainbox.api.common.jpa.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.util.UUID

/** "Read A before B" guidance between two teacher-owned materials. */
@Entity
@Table(name = "material_prerequisites")
class MaterialPrerequisiteEntity : BaseEntity() {

    @Column(name = "material_id", nullable = false)
    var materialId: UUID = UUID.randomUUID()

    @Column(name = "prerequisite_material_id", nullable = false)
    var prerequisiteMaterialId: UUID = UUID.randomUUID()
}
