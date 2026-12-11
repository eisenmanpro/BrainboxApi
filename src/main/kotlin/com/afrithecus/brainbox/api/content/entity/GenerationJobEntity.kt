package com.afrithecus.brainbox.api.content.entity

import com.afrithecus.brainbox.api.common.jpa.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/** A queued/running generation job for one concept + task type. */
@Entity
@Table(name = "generation_jobs")
class GenerationJobEntity : BaseEntity() {

    @Column(name = "generation_key", nullable = false, length = 256)
    var generationKey: String = ""

    @Column(name = "task_type", nullable = false, length = 32)
    var taskType: String = ""

    @Column(name = "concept_id")
    var conceptId: UUID? = null

    @Column(name = "grade_level", nullable = false, length = 32)
    var gradeLevel: String = ""

    @Column(nullable = false, length = 16)
    var status: String = "QUEUED"

    /**
     * H2 origin classification (see [com.afrithecus.brainbox.api.content.GenerationJobSource]):
     * USER (interactive), BATCH (Tier 1 producer) or PROACTIVE (future agent).
     * The worker filters and orders on this column.
     */
    @Column(nullable = false, length = 16)
    var source: String = "USER"

    @Column(nullable = false)
    var attempts: Int = 0

    @Column(name = "max_attempts", nullable = false)
    var maxAttempts: Int = 5

    /** The full serialised GenerationRequest, replayed when a worker claims the job. */
    @Column(name = "request_payload", columnDefinition = "text")
    var requestPayload: String? = null

    /** Earliest instant the job may be claimed again; null is immediately claimable. */
    @Column(name = "next_attempt_at")
    var nextAttemptAt: Instant? = null

    @Column(name = "last_error", columnDefinition = "text")
    var lastError: String? = null

    @Column(name = "run_id")
    var runId: UUID? = null

    /**
     * H3 per-school budget attribution: the requesting user's school when known
     * (V71). Null for platform batch/proactive work, which counts only against the
     * platform-wide daily budget.
     */
    @Column(name = "school_id")
    var schoolId: UUID? = null

    /** The teacher who submitted an interactive job; null for batch/proactive work. */
    @Column(name = "requested_by")
    var requestedBy: UUID? = null

    /** Admin batch that produced this job, when one exists. */
    @Column(name = "batch_id")
    var batchId: UUID? = null

    /**
     * Per-teacher dismissal. A deleted generation card stays in the durable queue
     * history for audit but is hidden from the teacher's recent-generation list.
     */
    @Column(name = "dismissed_at")
    var dismissedAt: java.time.Instant? = null

    /**
     * Set the first time the teacher adopts this generation into a working copy.
     * Kept after the copy is deleted so recent history can say "Copy deleted"
     * instead of pretending the teacher never adopted it.
     */
    @Column(name = "adopted_at")
    var adoptedAt: java.time.Instant? = null

    /** MATERIAL, QUIZ, EXAM or FILE; the kind that was adopted. */
    @Column(name = "adopted_kind", length = 16)
    var adoptedKind: String? = null

    /** Supervisor loop: completed generate/validate/revise iterations. */
    @Column(name = "loop_iterations", nullable = false)
    var loopIterations: Int = 0

    /** Supervisor loop: accumulated provider cost for this job, in micros. */
    @Column(name = "loop_cost_micros", nullable = false)
    var loopCostMicros: Long = 0

    /** The validator findings the last revision was asked to fix. */
    @Column(name = "loop_feedback", columnDefinition = "text")
    var loopFeedback: String? = null

    /**
     * Set when a reviewer asks to regenerate a blocked unit. The worker bypasses
     * the generation-key cache, revises the existing row in place, and clears the
     * flag once the new content is written.
     */
    @Column(nullable = false)
    var regenerate: Boolean = false
}
