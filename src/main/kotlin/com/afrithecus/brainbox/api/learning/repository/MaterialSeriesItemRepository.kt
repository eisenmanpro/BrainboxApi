package com.afrithecus.brainbox.api.learning.repository

import com.afrithecus.brainbox.api.learning.entity.MaterialSeriesItemEntity
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface MaterialSeriesItemRepository : JpaRepository<MaterialSeriesItemEntity, UUID> {

    fun findAllBySeriesIdOrderByPositionAsc(seriesId: UUID): List<MaterialSeriesItemEntity>

    fun findAllBySeriesIdIn(seriesIds: Collection<UUID>): List<MaterialSeriesItemEntity>

    fun findAllByMaterialIdIn(materialIds: Collection<UUID>): List<MaterialSeriesItemEntity>

    fun findBySeriesIdAndMaterialId(seriesId: UUID, materialId: UUID): MaterialSeriesItemEntity?

    fun deleteAllBySeriesId(seriesId: UUID)

    fun deleteAllBySeriesIdAndMaterialId(seriesId: UUID, materialId: UUID)
}
