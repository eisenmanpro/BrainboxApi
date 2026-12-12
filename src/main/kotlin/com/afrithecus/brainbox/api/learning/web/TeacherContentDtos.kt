package com.afrithecus.brainbox.api.learning.web

// ---------------------------------------------------------------------------
// Teacher content-management payloads (docs/ongoing/api_content_changes.md),
// matching models/LearningHubModels.kt, models/DocumentModels.kt and
// teacher/models/TeacherContentModels.kt.
// ---------------------------------------------------------------------------

data class TeacherPostPayload(
    val id: String,
    val title: String,
    val subject: String,
    val topic: String = "",
    val subtopic: String = "",
    val gradeLevel: String = "",
    val imageUrl: String = "",
    val description: String = "",
    val estimatedMinutes: Int = 0,
    val difficulty: Int = 3,
    val tags: List<String> = emptyList(),
    val createdAt: Long = 0,
    val viewCount: Int = 0,
    val likeCount: Int = 0,
    val isFeatured: Boolean = false,
    val isTrending: Boolean = false,
    val cbcStrand: String? = null,
    val cbcSubStrand: String? = null,
    val authorName: String = "",
    val scope: String = "GLOBAL",
    /** PRIVATE | SCHOOL | GRADE | GLOBAL; class/learner distribution is an assignment. */
    val visibility: String? = null,
    val schoolId: String? = null,
    val teacherId: String? = null,
    val customSubjectName: String? = null,
    val isPublished: Boolean = true,
    /** PUBLISHED | SCHEDULED | ARCHIVED; archived posts are hidden from learners. */
    val status: String = "PUBLISHED",
)

data class TeacherContentPayload(
    val id: String,
    val postId: String,
    val type: String,
    val title: String = "",
    val content: String = "",
    val durationMinutes: Int = 0,
    val orderIndex: Int = 0,
    val thumbnailUrl: String? = null,
    val metadata: String? = null,
    // Series metadata is batch-enriched for library cards. Drafts and orphan
    // blocks leave these null rather than inventing a path.
    val seriesId: String? = null,
    val seriesTitle: String? = null,
    val seriesPosition: Int? = null,
    val seriesTotal: Int? = null,
)

data class TeacherContentDraftPayload(
    val id: String,
    val teacherId: String,
    val type: String,
    val title: String,
    val description: String? = null,
    val subject: String? = null,
    val customSubjectName: String? = null,
    val gradeLevel: String? = null,
    val topic: String? = null,
    val body: String? = null,
    val mediaUrls: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val cbcStrands: List<String> = emptyList(),
    val difficulty: Int = 1,
    val estimatedMinutes: Int = 0,
    val lastModified: Long = 0,
    val authorName: String = "",
    /** Multi-block lesson payload and editor metadata; the client treats it as opaque JSON. */
    val metadata: String? = null,
)

data class StudentEngagementPayload(
    val studentId: String,
    val studentName: String,
    val status: String,
    val timeSpentSeconds: Long,
    val lastAccessedAt: Long,
    val quizScore: Int? = null,
)

data class ContentAnalyticsPayload(
    val contentId: String,
    /** Deduplicated user-days, retained for older clients. Prefer [uniqueViewers]. */
    val views: Int,
    val completions: Int,
    val averageTimeSpentSeconds: Long,
    val averageQuizScore: Double? = null,
    val engagementRate: Double,
    val studentEngagement: List<StudentEngagementPayload> = emptyList(),
    val isStale: Boolean = false,
    /** Distinct learners who viewed the material; the honest reach metric. */
    val uniqueViewers: Int = 0,
    val viewDays: Int = 0,
    /** True when at least one learner session has been persisted. */
    val timeTracked: Boolean = false,
    val timeTrackedLearners: Int = 0,
    val totalTimeSpentSeconds: Long = 0,
)

/** One shared material another school published under GLOBAL scope. */
data class PublicMaterialPayload(
    val materialId: String,
    val postId: String,
    val type: String,
    val title: String = "",
    val description: String = "",
    val content: String = "",
    val subject: String = "",
    val gradeLevel: String = "",
    val topic: String = "",
    val cbcStrand: String? = null,
    val cbcSubStrand: String? = null,
    val durationMinutes: Int = 0,
    val thumbnailUrl: String? = null,
    val metadata: String? = null,
    val schoolName: String = "",
    val authorName: String = "",
    val createdAt: Long = 0,
    /** PLATFORM (admin-generated public library) or COMMUNITY (teacher-shared). */
    val origin: String = "COMMUNITY",
    val generated: Boolean = false,
    val reviewState: String = "REVIEWED",
    val blockCount: Int = 1,
    val adopted: Boolean = false,
    val adoptedMaterialId: String? = null,
    /** GLOBAL | SCHOOL | SCHOOL_GRADE_CLASS, when the row is generated. */
    val scope: String? = null,
    /** PUBLISHED | DRAFT | ARCHIVED, from the projected row. */
    val status: String = "PUBLISHED",
    /** Practice-paper exam id; null for ordinary learning materials. */
    val paperId: String? = null,
    /** False for exam rows that are preview-only in this library surface. */
    val adoptable: Boolean = true,
)

/** Result of adopting a public/platform material into the teacher's private library. */
data class AdoptedPublicMaterialPayload(
    val postId: String,
    val materialId: String,
    val title: String,
    val blockCount: Int = 1,
    val duplicate: Boolean = false,
    val adoptedFromMaterialId: String = "",
)

/** Body of PUT teacher/content/material/{materialId}. */
data class MaterialUpdateRequest(
    val post: TeacherPostPayload,
    val content: TeacherContentPayload,
)

/** One homework assignment that references a learning material. */
data class MaterialUsageItem(
    val id: String,
    val title: String,
    val kind: String,
    val classId: String,
    val dueDate: Long,
    val isDraft: Boolean,
    val isActive: Boolean,
)

data class MaterialUsagePayload(
    val materialId: String,
    val homework: List<MaterialUsageItem> = emptyList(),
    val exams: List<MaterialUsageItem> = emptyList(),
    /** Direct messages and class-group messages that shared this material. */
    val messages: List<MaterialUsageItem> = emptyList(),
    val total: Int = 0,
)


/**
 * Composed material insight. This is deliberately additive: the older
 * `ContentAnalyticsPayload` stays for clients that only need views/completions.
 */
data class MaterialInsightPayload(
    val materialId: String,
    val postId: String,
    val generatedAt: Long,
    // Reach
    val assignedLearners: Int = 0,
    /** Assigned learners who received the material through a class/homework/exam link. */
    val deliveredLearners: Int = 0,
    val openedLearners: Int = 0,
    val completedLearners: Int = 0,
    /** Assigned learners with no view, progress, or submission in the window. */
    val notOpenedLearners: Int = 0,
    /** Names for [notOpenedLearners], so a teacher can follow up by name. */
    val notOpenedStudentNames: List<String> = emptyList(),
    // Engagement
    val uniqueViewers: Int = 0,
    val viewDays: Int = 0,
    val completions: Int = 0,
    val completionRate: Double = 0.0,
    /** Null when time-on-content is not tracked; never 0 pretending to be data. */
    val averageTimeSpentSeconds: Long? = null,
    val averageQuizScore: Double? = null,
    /** Duration window used for activity metrics. */
    val range: String = "8w",
    val rangeFrom: Long? = null,
    val rangeTo: Long = 0,
    val timeTracked: Boolean = false,
    val timeTrackedLearners: Int = 0,
    val totalTimeSpentSeconds: Long = 0,
    // Linked objects
    val linkedHomework: Int = 0,
    val linkedExams: Int = 0,
    val sharedMessages: Int = 0,
    val sharedGroups: Int = 0,
    // Outcomes
    val homeworkSubmissions: Int = 0,
    val homeworkGraded: Int = 0,
    val homeworkAverage: Double? = null,
    val examSubmissions: Int = 0,
    val examAverage: Double? = null,
    val paperExamStrands: Int = 0,
    // Evidence
    val sources: List<MaterialInsightSourcePayload> = emptyList(),
    val cbcStrands: List<MaterialInsightStrandPayload> = emptyList(),
    val trend: List<MaterialInsightTrendPayload> = emptyList(),
    val studentEngagement: List<StudentEngagementPayload> = emptyList(),
    /** True when one or more sources have no data yet; the UI must say "partial", not invent. */
    val partial: Boolean = false,
)

data class MaterialInsightSourcePayload(
    val key: String,
    val label: String,
    val count: Int,
    val available: Boolean,
    val detail: String = "",
)

data class MaterialInsightStrandPayload(
    val code: String? = null,
    val name: String,
    val subject: String? = null,
    val score: Double? = null,
    val sampleSize: Int = 0,
    val affectedLearners: Int = 0,
    val sources: List<String> = emptyList(),
    val isWeak: Boolean = false,
)

data class MaterialInsightTrendPayload(
    val label: String,
    val views: Int = 0,
    val completions: Int = 0,
)

/** Copy/derivation edges for one material. */
data class MaterialLineagePayload(
    val materialId: String,
    val copiedFrom: MaterialLineageItem? = null,
    val copies: List<MaterialLineageItem> = emptyList(),
)

data class MaterialLineageItem(
    val materialId: String,
    val postId: String,
    val title: String,
    val authorName: String = "",
    val createdAt: Long = 0,
)

/** One server-backed published revision of a material. */
data class MaterialVersionPayload(
    val id: String,
    val materialId: String,
    val postId: String,
    val version: Int,
    val createdAt: Long,
    val createdBy: String,
    val post: TeacherPostPayload,
    val blocks: List<TeacherContentPayload> = emptyList(),
)


/** A teacher-owned ordered learning path. */
data class MaterialSeriesPayload(
    val id: String,
    val title: String,
    val description: String? = null,
    val subject: String? = null,
    val gradeLevel: String? = null,
    val items: List<MaterialPathNode> = emptyList(),
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

/** One material node in a series or prerequisite path. */
data class MaterialPathNode(
    val materialId: String,
    val postId: String,
    val title: String,
    val position: Int = 0,
    val type: String? = null,
    val status: String? = null,
    val accessible: Boolean = true,
)

data class MaterialSeriesUpsertRequest(
    val title: String,
    val description: String? = null,
    val subject: String? = null,
    val gradeLevel: String? = null,
    val materialIds: List<String> = emptyList(),
)

data class MaterialSeriesItemRequest(
    val materialId: String,
    val position: Int? = null,
)

data class MaterialPrerequisiteRequest(
    val prerequisiteIds: List<String> = emptyList(),
)

/** Series position, previous/next and prerequisites for one material. */
data class MaterialPathPayload(
    val materialId: String,
    val series: MaterialSeriesPayload? = null,
    val previous: MaterialPathNode? = null,
    val next: MaterialPathNode? = null,
    val prerequisites: List<MaterialPathNode> = emptyList(),
    val seriesPosition: Int? = null,
    val seriesTotal: Int? = null,
)

/** Library-wide rollup over a selected activity window. */
data class MaterialInsightSummaryPayload(
    val generatedAt: Long,
    val range: String = "8w",
    val rangeFrom: Long? = null,
    val rangeTo: Long = 0,
    val materials: Int = 0,
    val assignedLearners: Int = 0,
    val openedLearners: Int = 0,
    val completedLearners: Int = 0,
    val notOpenedLearners: Int = 0,
    val uniqueViewers: Int = 0,
    val viewDays: Int = 0,
    val averageTimeSpentSeconds: Long? = null,
    val timeTracked: Boolean = false,
    val weakStrands: List<MaterialInsightStrandPayload> = emptyList(),
    val sources: List<MaterialInsightSourcePayload> = emptyList(),
    val trend: List<MaterialInsightTrendPayload> = emptyList(),
    val items: List<MaterialInsightSummaryItem> = emptyList(),
    val truncated: Boolean = false,
    val partial: Boolean = false,
)

data class MaterialInsightSummaryItem(
    val materialId: String,
    val postId: String,
    val title: String,
    val type: String? = null,
    val status: String? = null,
    val subject: String? = null,
    val gradeLevel: String? = null,
    val assignedLearners: Int = 0,
    val openedLearners: Int = 0,
    val completedLearners: Int = 0,
    val notOpenedLearners: Int = 0,
    val completionRate: Double = 0.0,
    val averageQuizScore: Double? = null,
    val averageTimeSpentSeconds: Long? = null,
    val timeTracked: Boolean = false,
    val weakStrandNames: List<String> = emptyList(),
    val cbcStrands: List<MaterialInsightStrandPayload> = emptyList(),
    val sources: List<MaterialInsightSourcePayload> = emptyList(),
    val partial: Boolean = false,
    val updatedAt: Long = 0,
)
