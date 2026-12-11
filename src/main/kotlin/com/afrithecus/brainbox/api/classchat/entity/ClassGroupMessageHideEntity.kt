package com.afrithecus.brainbox.api.classchat.entity

import com.afrithecus.brainbox.api.common.jpa.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.util.UUID

/**
 * One user's private "delete for me" over a group message. The shared message row
 * stays visible to everyone else; only this viewer's reads filter it out.
 */
@Entity
@Table(name = "class_group_message_hides")
class ClassGroupMessageHideEntity : BaseEntity() {

    @Column(name = "message_id", nullable = false)
    var messageId: UUID = UUID.randomUUID()

    @Column(name = "user_id", nullable = false)
    var userId: UUID = UUID.randomUUID()
}
