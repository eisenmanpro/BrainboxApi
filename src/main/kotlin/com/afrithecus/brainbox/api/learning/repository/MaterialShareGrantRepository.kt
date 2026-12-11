package com.afrithecus.brainbox.api.learning.repository

import com.afrithecus.brainbox.api.learning.entity.MaterialShareGrantEntity
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface MaterialShareGrantRepository : JpaRepository<MaterialShareGrantEntity, UUID> {

    fun existsByMaterialIdAndUserIdAndRevokedAtIsNull(materialId: String, userId: UUID): Boolean

    fun existsByMaterialIdAndUserIdAndSourceMessageIdAndRevokedAtIsNull(
        materialId: String,
        userId: UUID,
        sourceMessageId: String,
    ): Boolean

    fun existsByMaterialIdAndGroupIdInAndRevokedAtIsNull(materialId: String, groupIds: Collection<UUID>): Boolean

    fun existsByMaterialIdAndGroupIdAndSourceMessageIdAndRevokedAtIsNull(
        materialId: String,
        groupId: UUID,
        sourceMessageId: String,
    ): Boolean

    fun existsByMaterialIdAndClassIdInAndRevokedAtIsNull(materialId: String, classIds: Collection<UUID>): Boolean

    fun findAllBySourceMessageId(sourceMessageId: String): List<MaterialShareGrantEntity>

    fun findAllByMaterialId(materialId: String): List<MaterialShareGrantEntity>

    fun findAllByMaterialIdIn(materialIds: Collection<String>): List<MaterialShareGrantEntity>
}
