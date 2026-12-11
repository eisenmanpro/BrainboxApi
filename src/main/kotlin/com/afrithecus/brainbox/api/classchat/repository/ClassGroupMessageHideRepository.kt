package com.afrithecus.brainbox.api.classchat.repository

import com.afrithecus.brainbox.api.classchat.entity.ClassGroupMessageHideEntity
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface ClassGroupMessageHideRepository : JpaRepository<ClassGroupMessageHideEntity, UUID> {

    fun findAllByUserId(userId: UUID): List<ClassGroupMessageHideEntity>

    fun findByMessageIdAndUserId(messageId: UUID, userId: UUID): ClassGroupMessageHideEntity?

    fun deleteAllByMessageId(messageId: UUID)
}
