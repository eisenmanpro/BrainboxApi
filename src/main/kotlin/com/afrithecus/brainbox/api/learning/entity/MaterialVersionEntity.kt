package com.afrithecus.brainbox.api.learning.entity

import com.afrithecus.brainbox.api.common.jpa.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.util.UUID

/**
 * One published snapshot of a learning material. The snapshot is stored as the
 * same teacher payload JSON the client edits, so restoring is a pure re-apply and
 * never loses block metadata, attachments or checkpoint questions.
 */
@Entity
@Table(name = "material_versions")
class MaterialVersionEntity : BaseEntity() {

    @Column(name = "material_id", nullable = false)
    var materialId: UUID = UUID.randomUUID()

    @Column(name = "post_id", nullable = false)
    var postId: UUID = UUID.randomUUID()

    @Column(name = "created_by", nullable = false)
    var createdBy: UUID = UUID.randomUUID()

    @Column(name = "version_no", nullable = false)
    var versionNo: Int = 1

    @Column(name = "post_snapshot", nullable = false, columnDefinition = "text")
    var postSnapshot: String = "{}"

    @Column(name = "blocks_snapshot", nullable = false, columnDefinition = "text")
    var blocksSnapshot: String = "[]"
}
