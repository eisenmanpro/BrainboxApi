package com.afrithecus.brainbox.api.learning

import com.afrithecus.brainbox.api.learning.entity.MaterialShareGrantEntity
import com.afrithecus.brainbox.api.learning.repository.MaterialShareGrantRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/**
 * Writes and revokes the access grants that make message/group material sharing
 * real. A grant is idempotent per (material, recipient, source message), so an
 * offline replay or a retried broadcast cannot create duplicates.
 */
@Service
class MaterialShareGrantService(
    private val repository: MaterialShareGrantRepository,
    private val clock: Clock,
) {

    @Transactional
    fun grantToUsers(materialId: String, userIds: Collection<UUID>, sourceMessageId: String, sourceKind: String = "MESSAGE") {
        val material = materialId.trim()
        val source = sourceMessageId.trim()
        if (material.isEmpty() || source.isEmpty()) return
        userIds.filterNotNull().distinct().forEach { userId ->
            if (repository.existsByMaterialIdAndUserIdAndSourceMessageIdAndRevokedAtIsNull(material, userId, source)) return@forEach
            repository.save(MaterialShareGrantEntity().apply {
                this.materialId = material
                this.userId = userId
                this.sourceKind = sourceKind
                this.sourceMessageId = source
            })
        }
    }

    @Transactional
    fun grantToGroup(materialId: String, groupId: UUID, sourceMessageId: String, sourceKind: String = "CLASS_MESSAGE") {
        val material = materialId.trim()
        val source = sourceMessageId.trim()
        if (material.isEmpty() || source.isEmpty()) return
        if (repository.existsByMaterialIdAndGroupIdAndSourceMessageIdAndRevokedAtIsNull(material, groupId, source)) return
        repository.save(MaterialShareGrantEntity().apply {
            this.materialId = material
            this.groupId = groupId
            this.sourceKind = sourceKind
            this.sourceMessageId = source
        })
    }

    /** Revoke every grant created by a deleted message. */
    @Transactional
    fun revokeSource(sourceMessageId: String) {
        val source = sourceMessageId.trim()
        if (source.isEmpty()) return
        val rows = repository.findAllBySourceMessageId(source)
        if (rows.isEmpty()) return
        val now = clock.instant()
        rows.forEach { row ->
            if (row.revokedAt == null) {
                row.revokedAt = now
                repository.save(row)
            }
        }
    }
}
