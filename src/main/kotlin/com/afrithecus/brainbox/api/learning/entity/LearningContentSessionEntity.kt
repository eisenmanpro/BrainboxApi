package com.afrithecus.brainbox.api.learning.entity

import com.afrithecus.brainbox.api.common.jpa.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/**
 * One learner's tracked interaction with a material. The client session id makes
 * periodic flushes idempotent: the newest/largest active time wins.
 */
@Entity
@Table(name = "learning_content_sessions")
class LearningContentSessionEntity : BaseEntity() {

    @Column(name = "user_id", nullable = false)
    var userId: UUID = UUID.randomUUID()

    @Column(name = "post_id", nullable = false)
    var postId: UUID = UUID.randomUUID()

    @Column(name = "material_id")
    var materialId: UUID? = null

    @Column(name = "client_session_id", nullable = false, length = 120)
    var clientSessionId: String = ""

    @Column(name = "started_at", nullable = false)
    var startedAt: Instant = Instant.now()

    @Column(name = "ended_at", nullable = false)
    var endedAt: Instant = Instant.now()

    @Column(name = "active_seconds", nullable = false)
    var activeSeconds: Int = 0
}
