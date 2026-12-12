package com.afrithecus.brainbox.api.classchat.repository

import com.afrithecus.brainbox.api.classchat.entity.ClassGroupPollEntity
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface ClassGroupPollRepository : JpaRepository<ClassGroupPollEntity, UUID> {

    fun findAllByGroupIdOrderByCreatedAtAsc(groupId: UUID): List<ClassGroupPollEntity>

    fun findByClientId(clientId: String): ClassGroupPollEntity?

    /** Offline poll-create replay is idempotent inside one group only. */
    fun findByGroupIdAndClientId(groupId: UUID, clientId: String): ClassGroupPollEntity?
}
