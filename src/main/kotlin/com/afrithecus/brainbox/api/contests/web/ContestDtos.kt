package com.afrithecus.brainbox.api.contests.web

import com.afrithecus.brainbox.api.exams.web.QuestionPayload
import com.afrithecus.brainbox.api.exams.web.QuestionResultPayload
import jakarta.validation.Valid
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Size

// ---------------------------------------------------------------------------
// Contests payloads (doc 05 §1).
// ---------------------------------------------------------------------------

data class CreateContestQuestionRequest(
    @field:NotBlank
    @field:Size(max = 4000)
    val text: String,
    @field:NotBlank
    @field:Size(max = 32)
    val type: String,
    @field:Size(max = 20)
    val options: List<String>? = null,
    @field:Size(max = 2000)
    val correctAnswer: String? = null,
    @field:Size(max = 2000)
    val explanation: String? = null,
    @field:Min(1)
    @field:Max(100)
    val points: Int = 1,
    @field:Min(1) @field:Max(5)
    val difficulty: Int = 3,
    @field:Size(max = 20)
    val matchingPairs: Map<String, String>? = null,
    @field:Size(max = 255)
    val topic: String? = null,
    @field:Size(max = 255)
    val subtopic: String? = null,
)

data class CreateContestRequest(
    @field:NotBlank
    @field:Size(max = 140)
    val title: String,
    @field:NotBlank
    @field:Size(max = 128)
    val subject: String,
    @field:NotBlank
    @field:Size(max = 64)
    val grade: String,
    /** Optional canonical cohort ("Y11"); preferred over [grade] when supplied by a client. */
    @field:Size(max = 8)
    val gradeKey: String? = null,
    val startTime: Long,
    val endTime: Long,
    @field:Min(0)
    val entryFee: Int = 0,
    @field:Size(max = 255)
    val prize: String? = null,
    @field:Min(1)
    @field:Max(100000)
    val maxParticipants: Int? = null,
    @field:Min(1) @field:Max(5)
    val difficulty: Int = 3,
    /** Optional at create: a DRAFT may be filled in later; publish refuses an empty paper. */
    @field:Valid
    @field:Size(max = 100)
    val questions: List<CreateContestQuestionRequest> = emptyList(),
    /** GLOBAL | SCHOOL | SCHOOL_GRADE. Admin defaults to GLOBAL; teacher requests accept SCHOOL_GRADE only. */
    @field:Size(max = 16)
    val scope: String? = null,
    @field:Size(max = 2000)
    val rules: String? = null,
    /** Idempotency key for a retried create (teacher authoring). */
    @field:Size(max = 80)
    val clientId: String? = null,
)

/** Contest row (doc 05 §1.1); questions included only where the flow reveals them. */
data class ContestPayload(
    val id: String,
    val title: String,
    val subject: String,
    val grade: String,
    /** Canonical cohort ("Y11") and the school's display label ("Form 3"). */
    val gradeKey: String? = null,
    val gradeLabel: String? = null,
    val status: String,
    val startTime: Long,
    val endTime: Long,
    val entryFee: Int,
    val prize: String? = null,
    val maxParticipants: Int? = null,
    val registeredCount: Int,
    val submittedCount: Int = 0,
    /** Submitted / registered, rounded down; 0 when nobody registered. */
    val completionRate: Int = 0,
    val questions: List<QuestionPayload>? = null,
    val userRank: Int? = null,
    val userScore: Int? = null,
    val isUserRegistered: Boolean,
    // --- F4 authoring/visibility block ---
    val lifecycle: String = "PUBLISHED",
    val scope: String = "GLOBAL",
    val schoolId: String? = null,
    val schoolName: String? = null,
    val authorName: String? = null,
    val authorRole: String? = null,
    val questionCount: Int = 0,
    val totalPoints: Int = 0,
    val rules: String? = null,
    val resultsPublished: Boolean = false,
    val finalised: Boolean = false,
)

/** One author-visible participant row (registered, maybe submitted). */
data class ContestParticipantPayload(
    val userId: String,
    val name: String,
    val grade: String? = null,
    val className: String? = null,
    val schoolId: String? = null,
    val schoolName: String? = null,
    val registeredAt: Long,
    val submittedAt: Long? = null,
    val score: Int? = null,
    val percentage: Int? = null,
    val integrityFlags: List<String> = emptyList(),
    val autoSubmitted: Boolean = false,
    val answers: tools.jackson.databind.JsonNode? = null,
    val questionResults: List<QuestionResultPayload> = emptyList(),
)

data class RegistrationResponse(
    val success: Boolean,
    val message: String,
    val registrationId: String,
)

data class LeaderboardEntry(
    val rank: Int,
    val studentName: String,
    val score: Int,
    val schoolName: String? = null,
)

data class LeaderboardPayload(
    val contestId: String,
    /** Top three ranks only (ties included, capped); never the full list. */
    val entries: List<LeaderboardEntry>,
    val userEntry: LeaderboardEntry? = null,
    val totalParticipants: Int = 0,
)
