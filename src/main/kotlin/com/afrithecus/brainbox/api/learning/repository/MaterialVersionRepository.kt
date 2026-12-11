package com.afrithecus.brainbox.api.learning.repository

import com.afrithecus.brainbox.api.learning.entity.MaterialVersionEntity
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface MaterialVersionRepository : JpaRepository<MaterialVersionEntity, UUID> {

    fun findAllByMaterialIdOrderByVersionNoDesc(materialId: UUID): List<MaterialVersionEntity>

    fun findAllByMaterialIdIn(materialIds: Collection<UUID>): List<MaterialVersionEntity>

    fun findFirstByMaterialIdOrderByVersionNoDesc(materialId: UUID): MaterialVersionEntity?
}
