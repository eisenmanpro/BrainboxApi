package com.afrithecus.brainbox.api.content.web

// ---------------------------------------------------------------------------
// Phase 7.5a generation job submit/poll payloads. A teacher submits the request
// once (POST teacher/content/generate) and polls the job (GET
// teacher/content/jobs/{jobId}); run-mode=api returns QUEUED and a separate
// worker drains, so the old synchronous expectation is replaced by submit+poll.
// ---------------------------------------------------------------------------

/** Body of POST /teacher/content/generate. Required fields are validated in the controller. */
data class GenerateContentRequest(
    val generationKey: String? = null,
    val taskType: String? = null,
    val subject: String? = null,
    val gradeLevel: String? = null,
    val language: String? = null,
    val standardVersion: String? = null,
    val conceptCode: String? = null,
    /**
     * CBC strand/sub-strand codes from the seeded taxonomy (`cbc_strands.code`). The
     * projected learner content aligns by these codes.
     */
    val cbcStrand: String? = null,
    val cbcSubStrand: String? = null,
    val difficulty: Int? = null,
    val notes: String? = null,
    /**
     * Optional figure plan: figure kinds the model should use and how many.
     * Empty means "use a figure wherever it teaches more than prose".
     */
    val figureTypes: List<String> = emptyList(),
    val figureCount: Int? = null,
    val includeImages: Boolean? = null,
    val requireFigure: Boolean? = null,
    /** GLOBAL (default), SCHOOL or SCHOOL_GRADE_CLASS. */
    val scope: String? = null,
)

/**
 * The owner-safe replay of the original request. It lets Re-edit/Retry work even
 * when the browser's local storage was purged or the job predates that storage.
 */
data class GenerationReplayPayload(
    val taskType: String,
    val subject: String,
    val gradeLevel: String,
    val language: String,
    val standardVersion: String,
    val cbcStrand: String? = null,
    val cbcSubStrand: String? = null,
    val notes: String? = null,
    val difficulty: Int? = null,
    val scope: String? = null,
    val conceptCode: String? = null,
    val figureTypes: List<String> = emptyList(),
    val figureCount: Int? = null,
    val includeImages: Boolean? = null,
    val requireFigure: Boolean? = null,
)

/** One generation job as returned by the submit and poll endpoints. */
data class GenerationJobPayload(
    val id: String,
    val generationKey: String,
    val taskType: String,
    val status: String,
    val attempts: Int,
    val maxAttempts: Int,
    val lastError: String?,
    val runId: String?,
    val unitId: String? = null,
    /** Projected post id; null until projection has written the row. */
    val postId: String? = null,
    /** First projected learning-content block; the id the preview page opens. */
    val materialId: String? = null,
    /** Projected practice-paper exam id, when the task type is PRACTICE_PAPER. */
    val examId: String? = null,
    val title: String? = null,
    val subject: String? = null,
    val gradeLevel: String? = null,
    val cbcStrand: String? = null,
    val cbcSubStrand: String? = null,
    /** UNREVIEWED | REVIEWED | REJECTED, when a unit exists. */
    val reviewState: String? = null,
    /** DRAFT | PUBLISHED | ARCHIVED, from the unit. */
    val unitStatus: String? = null,
    /** DRAFT | PUBLISHED | ARCHIVED, from the projected material/exam. */
    val materialStatus: String? = null,
    /** PRIVATE | SCHOOL | GRADE | GLOBAL, from the projected material/exam. */
    val materialVisibility: String? = null,
    /** The caller's adopted working copy, when one exists. */
    val adoptedMaterialId: String? = null,
    /** The caller's private practice-paper copy, when one exists. */
    val adoptedExamId: String? = null,
    /** NONE | DRAFT | PUBLISHED | ARCHIVED | DELETED. */
    val adoptedCopyState: String = "NONE",
    val dismissed: Boolean = false,
    /** Stable, non-provider failure code the UI can map to friendly copy. */
    val failureCode: String? = null,
    /** Original request fields for Re-edit/Retry; never provider text. */
    val replay: GenerationReplayPayload? = null,
    val createdAt: Long,
    val updatedAt: Long,
)


/** Result of adopting a completed generated job as a teacher-owned draft material. */
data class AdoptedMaterialPayload(
    /** MATERIAL, EXAM or FILE; the client routes to the matching editor. */
    val kind: String = "MATERIAL",
    val postId: String? = null,
    val materialId: String? = null,
    val examId: String? = null,
    val title: String = "",
)
