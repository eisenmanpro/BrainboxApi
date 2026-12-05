package com.afrithecus.brainbox.api.contests.entity

import com.afrithecus.brainbox.api.exams.model.SessionStatus
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/** One contest attempt per (student, contest) (doc 05 §1.5). */
@Entity
@Table(name = "contest_sessions")
class ContestSessionEntity {

    @Id
    @Column(nullable = false, updatable = false)
    var id: UUID = UUID.randomUUID()

    @Column(name = "contest_id", nullable = false)
    var contestId: UUID = UUID.randomUUID()

    @Column(name = "user_id", nullable = false)
    var userId: UUID = UUID.randomUUID()

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    var status: SessionStatus = SessionStatus.IN_PROGRESS

    @Column(name = "current_index", nullable = false)
    var currentIndex: Int = 0

    @Column(columnDefinition = "text")
    var answers: String? = null

    /** Server-observed SHA-256 of the last synced answer map. */
    @Column(name = "answer_hash", length = 64)
    var answerHash: String? = null

    /** Number of distinct answer maps the server has observed for this attempt. */
    @Column(name = "answer_revision", nullable = false)
    var answerRevision: Int = 0

    @Column(name = "last_synced_at")
    var lastSyncedAt: Instant? = null

    @Column(name = "started_at", nullable = false)
    var startedAt: Instant = Instant.now()

    @Column(name = "completed_at")
    var completedAt: Instant? = null

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant = Instant.now()
}
