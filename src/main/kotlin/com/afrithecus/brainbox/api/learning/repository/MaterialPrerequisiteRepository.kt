package com.afrithecus.brainbox.api.learning.repository

import com.afrithecus.brainbox.api.learning.entity.MaterialPrerequisiteEntity
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface MaterialPrerequisiteRepository : JpaRepository<MaterialPrerequisiteEntity, UUID> {

    fun findAllByMaterialIdOrderByCreatedAtAsc(materialId: UUID): List<MaterialPrerequisiteEntity>

    fun findAllByMaterialIdIn(materialIds: Collection<UUID>): List<MaterialPrerequisiteEntity>

    fun findAllByPrerequisiteMaterialId(prerequisiteMaterialId: UUID): List<MaterialPrerequisiteEntity>

    fun findAllByPrerequisiteMaterialIdIn(prerequisiteMaterialIds: Collection<UUID>): List<MaterialPrerequisiteEntity>

    fun deleteAllByMaterialId(materialId: UUID)
}
