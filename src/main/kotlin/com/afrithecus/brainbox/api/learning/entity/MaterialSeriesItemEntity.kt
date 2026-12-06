package com.afrithecus.brainbox.api.learning.entity

import com.afrithecus.brainbox.api.common.jpa.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.util.UUID

/** One material in a series. Position is normalised by the service. */
@Entity
@Table(name = "material_series_items")
class MaterialSeriesItemEntity : BaseEntity() {

    @Column(name = "series_id", nullable = false)
    var seriesId: UUID = UUID.randomUUID()

    @Column(name = "material_id", nullable = false)
    var materialId: UUID = UUID.randomUUID()

    @Column(nullable = false)
    var position: Int = 0
}
