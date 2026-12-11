package com.afrithecus.brainbox.api.doubt.entity

import com.afrithecus.brainbox.api.common.jpa.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.util.UUID

/**
 * One teacher/console moderation action on a doubt question.
 *
 * `question_id` intentionally has no foreign key: the question is hard-deleted
 * after the frozen retention window, and the audit trail must outlive it.
 */
@Entity
@Table(name = "doubt_moderation_events")
class DoubtModerationEventEntity : BaseEntity() {

    @Column(name = "question_id", nullable = false)
    var questionId: UUID = UUID.randomUUID()

    @Column(name = "question_title", length = 255)
    var questionTitle: String? = null

    @Column(name = "moderator_id")
    var moderatorId: UUID? = null

    @Column(name = "moderator_school_id")
    var moderatorSchoolId: UUID? = null

    /** FREEZE | UNFREEZE | DELETE_FROZEN. */
    @Column(nullable = false, length = 24)
    var action: String = "FREEZE"

    @Column(columnDefinition = "text")
    var reason: String? = null
}
