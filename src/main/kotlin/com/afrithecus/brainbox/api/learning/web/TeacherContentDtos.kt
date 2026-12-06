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
    val views: Int,
    val completions: Int,
    val averageTimeSpentSeconds: Long,
    val averageQuizScore: Double? = null,
    val engagementRate: Double,
    val studentEngagement: List<StudentEngagementPayload> = emptyList(),
    val isStale: Boolean = false,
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
