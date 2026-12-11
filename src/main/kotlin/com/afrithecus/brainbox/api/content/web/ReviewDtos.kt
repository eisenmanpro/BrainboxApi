package com.afrithecus.brainbox.api.content.web

// ---------------------------------------------------------------------------
// Phase 7.4b teacher review-surface payloads: the review queue, one item's
// validation report plus decision history, and the teacher feedback body.
// Readable by the teacher workspace; learners never see UNREVIEWED content.
// ---------------------------------------------------------------------------

data class ReviewQueueItem(
    val contentType: String,
    val contentId: String,
    val title: String?,
    val subject: String,
    val grade: String,
    val conceptId: String?,
    val taskType: String,
    val scope: String,
    val schoolId: String?,
    val authorName: String?,
    val reviewState: String,
    val generated: Boolean,
    val createdAt: Long,
)

/** Filter values the queue can be narrowed by, independent of the current page. */
data class ReviewQueueFacets(
    val subjects: List<String> = emptyList(),
    val grades: List<String> = emptyList(),
    val taskTypes: List<String> = emptyList(),
)

data class ReviewQueuePayload(
    val items: List<ReviewQueueItem>,
    val nextCursor: String? = null,
    val facets: ReviewQueueFacets = ReviewQueueFacets(),
)

/** Body of POST /teacher/review/{contentType}/{contentId}/regenerate. */
data class ReviewRegenerateRequest(
    /** Required: why the current version is not usable and what must change. */
    val reason: String? = null,
    /** Optional reviewer rating (1..5); folded into the regeneration prompt. */
    val rating: Int? = null,
    /** Reason tags such as Accuracy or Clarity; folded into the prompt. */
    val reasonTags: List<String> = emptyList(),
    /** Optional extra guidance appended after the reason. */
    val instructions: String? = null,
)

data class ReviewRegeneratePayload(
    val jobId: String,
    val generationKey: String,
    val status: String,
    val message: String,
)

/** One explicit review delegation grant, e.g. school B content to a teacher in school A. */
data class ReviewDelegationPayload(
    val id: String,
    val delegateUserId: String,
    val delegateName: String?,
    val scope: String,
    val schoolId: String?,
    val subject: String?,
    val gradeLevel: String?,
    val grantedBy: String?,
    val expiresAt: Long?,
    val active: Boolean,
    val createdAt: Long,
)

data class ReviewDelegationRequest(
    val delegateUserId: String,
    val scope: String = "SCHOOL",
    val schoolId: String? = null,
    val subject: String? = null,
    val gradeLevel: String? = null,
    /** Epoch millis; null means the delegation does not expire. */
    val expiresAt: Long? = null,
)

data class ValidationFindingPayload(
    val severity: String,
    val code: String,
    val message: String,
)

data class ValidationReportPayload(
    val score: Double,
    val blockers: Boolean,
    val findings: List<ValidationFindingPayload>,
)

data class ContentReviewPayload(
    val reviewerId: String,
    val decision: String,
    val reasonTags: List<String>,
    val comment: String?,
    val weight: Double,
    val createdAt: Long,
)

data class ModerationOutcomePayload(
    val state: String,
    val approvals: Int,
    val rejections: Int,
    val weightedApprovals: Double,
    val quorumRequired: Int,
    val decidedAt: Long?,
    val autoApproved: Boolean,
    val confidenceScore: Double?,
)

data class ReviewStepPayload(
    val orderIndex: Int,
    val title: String? = null,
    val body: String? = null,
    val figureUrl: String? = null,
    val figureSvg: String? = null,
    val figureSpec: String? = null,
    /** NOTES, DIAGRAM, QUIZ, VIDEO... for material blocks; null for unit steps. */
    val blockType: String? = null,
    /** Raw block metadata JSON so a reviewer can inspect quiz/flashcard content. */
    val metadata: String? = null,
)

data class ReviewQuestionPayload(
    val orderIndex: Int,
    val type: String,
    val text: String,
    val options: List<String> = emptyList(),
    val correctAnswer: String? = null,
    val explanation: String? = null,
    val points: Int = 1,
    val difficulty: Int = 3,
    val matchingPairs: String? = null,
    val stepIndex: Int? = null,
    val figureSvg: String? = null,
)

data class ReviewItemPayload(
    val contentType: String,
    val contentId: String,
    val contentVersion: Int,
    val title: String?,
    val subject: String,
    val grade: String,
    val conceptId: String?,
    val taskType: String,
    val provenance: String,
    val reviewState: String,
    val status: String,
    val language: String,
    val generated: Boolean,
    val validation: ValidationReportPayload,
    val reviews: List<ContentReviewPayload>,
    val outcome: ModerationOutcomePayload? = null,
    val createdAt: Long,
    val updatedAt: Long,
    /** Reviewer-only copy of the teachable content. Learners still get key-stripped reads. */
    val body: String? = null,
    val steps: List<ReviewStepPayload> = emptyList(),
    val questions: List<ReviewQuestionPayload> = emptyList(),
    val authorName: String? = null,
    val sourceUrls: List<String> = emptyList(),
    val license: String? = null,
    val model: String? = null,
    val confidence: Double? = null,
    val answerKeyAgreement: Double? = null,
    val critiqueScore: Double? = null,
    val critiqueFindings: List<String> = emptyList(),
)

/** Body of POST /teacher/review/{contentType}/{contentId}/decision. */
data class ReviewDecisionRequest(
    val decision: String,
    val comment: String? = null,
    val reasonTags: List<String> = emptyList(),
    val contentVersion: Int? = null,
    /**
     * Optimistic content token: the item's `updatedAt` epoch millis as the reviewer
     * loaded it. A decision against a newer row is rejected with 409 instead of
     * silently overwriting a concurrent edit or regeneration.
     */
    val expectedUpdatedAt: Long? = null,
)

/** Body of POST /teacher/content/feedback. */
data class SubmitFeedbackRequest(
    val contentType: String,
    val contentId: String,
    val score: Int,
    val tags: List<String> = emptyList(),
    val comment: String? = null,
    val promptVersionId: String? = null,
    val provider: String? = null,
    val model: String? = null,
)

data class ContentFeedbackPayload(
    val id: String,
    val contentType: String,
    val contentId: String,
    val score: Int,
    val tags: List<String>,
    val comment: String?,
    val promptVersionId: String?,
    val provider: String?,
    val model: String?,
    val updatedAt: Long,
)
