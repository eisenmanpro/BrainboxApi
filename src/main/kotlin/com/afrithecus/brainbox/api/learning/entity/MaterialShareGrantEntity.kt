package com.afrithecus.brainbox.api.learning.entity

import com.afrithecus.brainbox.api.common.jpa.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/**
 * A read grant created when a material is shared through a message or class
 * group. The grant is deliberately separate from library visibility: a PRIVATE
 * material stays out of the library while the recipients of the share can open
 * exactly that material.
 */
@Entity
@Table(name = "material_share_grants")
class MaterialShareGrantEntity : BaseEntity() {

    @Column(name = "material_id", nullable = false, length = 64)
    var materialId: String = ""

    @Column(name = "user_id")
    var userId: UUID? = null

    @Column(name = "group_id")
    var groupId: UUID? = null

    @Column(name = "class_id")
    var classId: UUID? = null

    /** MESSAGE or CLASS_MESSAGE. */
    @Column(name = "source_kind", nullable = false, length = 24)
    var sourceKind: String = "MESSAGE"

    @Column(name = "source_message_id", length = 80)
    var sourceMessageId: String? = null

    @Column(name = "revoked_at")
    var revokedAt: Instant? = null
}
