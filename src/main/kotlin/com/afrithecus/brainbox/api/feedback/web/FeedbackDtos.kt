package com.afrithecus.brainbox.api.feedback.web

/** Teacher feedback payloads matching teacher/models/TeacherModels.kt exactly. */

data class FeedbackTemplatePayload(
    val id: String = "",
    val teacherId: String = "",
    val title: String = "",
    val content: String = "",
    val category: String = "",
    /** Built-in catalogue template: readable and copyable, never editable/deletable. */
    val isSystem: Boolean = false,
)

data class TeacherFeedbackPayload(
    val id: String = "",
    val submissionId: String = "",
    val teacherId: String = "",
    val studentId: String = "",
    val textFeedback: String? = null,
    val voiceFeedbackUrl: String? = null,
    val photoFeedbackUrls: List<String> = emptyList(),
    val rubricScores: Map<String, Int> = emptyMap(),
    val deliveryState: String = "DELIVERED",
    val deliveredAt: Long? = null,
    val readAt: Long? = null,
    val acknowledgedAt: Long? = null,
    val acknowledgementNote: String? = null,
    val sourceKind: String? = null,
    val sourceId: String? = null,
    val templateId: String? = null,
    val teacherName: String? = null,
    val studentName: String? = null,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)
