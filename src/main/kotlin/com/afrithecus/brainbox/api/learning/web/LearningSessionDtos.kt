package com.afrithecus.brainbox.api.learning.web

import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank

/**
 * A learner's active time on a material. The client reuses one [sessionId] for
 * periodic flushes; the server keeps the largest [activeSeconds], so retries and
 * offline replays are idempotent.
 */
data class LearningSessionRequest(
    @field:NotBlank
    val sessionId: String,
    val startedAt: Long,
    val endedAt: Long,
    @field:Min(1) @field:Max(14400)
    val activeSeconds: Int,
    val materialId: String? = null,
)

data class LearningSessionPayload(
    val sessionId: String,
    val postId: String,
    val materialId: String? = null,
    val startedAt: Long,
    val endedAt: Long,
    val activeSeconds: Int,
    val recorded: Boolean,
)
