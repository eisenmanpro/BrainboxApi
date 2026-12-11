package com.afrithecus.brainbox.api.classes.web

/**
 * One-time learner PIN reset response. The PIN is returned only in this response and is
 * never written to logs; the learner must change it at the next sign-in.
 */
data class LearnerPinResetPayload(
    val studentId: String,
    val name: String,
    val temporaryPin: String,
    val mustChange: Boolean = true,
)
