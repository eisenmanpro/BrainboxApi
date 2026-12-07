package com.afrithecus.brainbox.api.content.web

import java.util.UUID

/** Options for the future admin batch/schedule console. */
data class AdminGenerationOptions(
    val taskTypes: List<String>,
    val shelfTaskTypes: List<String>,
    val topicTaskTypes: List<String>,
    val languages: List<String>,
    val standardVersions: List<String>,
    val scopes: List<String>,
    val publishAuthorities: List<String>,
    val maxBatchSize: Int,
    val maxPracticePapers: Int,
    val defaultBatchSize: Int,
    val workerBatchSize: Int,
)

data class AdminBatchPayload(
    val id: String,
    val createdBy: String? = null,
    val createdByName: String = "",
    val scheduleId: String? = null,
    val source: String,
    val gradeLevel: String,
    val subject: String? = null,
    val taskTypes: List<String> = emptyList(),
    val batchSize: Int = 0,
    val practicePapers: Int = 0,
    val language: String = "en",
    val standardVersion: String = "v1",
    val status: String = "RUNNING",
    val summary: Map<String, Any?> = emptyMap(),
    val approvedBy: String? = null,
    val publishedBy: String? = null,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

data class AdminJobPayload(
    val id: String,
    val batchId: String? = null,
    val generationKey: String = "",
    val taskType: String = "",
    val status: String = "",
    val source: String = "",
    val gradeLevel: String = "",
    val subject: String? = null,
    val conceptId: String? = null,
    val schoolId: String? = null,
    val requestedBy: String? = null,
    val requestedByName: String = "",
    val attempts: Int = 0,
    val maxAttempts: Int = 0,
    val lastError: String? = null,
    val loopIterations: Int = 0,
    val loopCostMicros: Long = 0,
    val unitId: String? = null,
    val unitReviewState: String? = null,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

data class AdminUnitPayload(
    val id: String,
    val batchId: String? = null,
    val generationKey: String = "",
    val taskType: String = "",
    val title: String? = null,
    val subject: String = "",
    val gradeLevel: String = "",
    val scope: String = "",
    val provenance: String = "",
    val agentCode: String? = null,
    val model: String? = null,
    val reviewState: String = "",
    val status: String = "",
    val confidence: Double? = null,
    val critiqueScore: Double? = null,
    val answerKeyAgreement: Double? = null,
    val autoApproveBlockedReason: String? = null,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

data class AdminScheduleRequest(
    val name: String,
    val enabled: Boolean = true,
    val runAt: Long? = null,
    val cron: String? = null,
    val timeZone: String = "UTC",
    val gradeLevels: List<String> = emptyList(),
    val subjects: List<String> = emptyList(),
    val taskTypes: List<String> = listOf("NOTES", "QUIZ"),
    val batchSize: Int = 50,
    val practicePapers: Int = 1,
    val language: String = "en",
    val standardVersion: String = "v1",
    val scope: String = "GLOBAL",
    val publishAuthority: String = "AUTO",
)

data class AdminSchedulePayload(
    val id: String,
    val name: String,
    val enabled: Boolean,
    val runAt: Long? = null,
    val cron: String? = null,
    val timeZone: String = "UTC",
    val gradeLevels: List<String> = emptyList(),
    val subjects: List<String> = emptyList(),
    val taskTypes: List<String> = emptyList(),
    val batchSize: Int = 0,
    val practicePapers: Int = 0,
    val language: String = "en",
    val standardVersion: String = "v1",
    val scope: String = "GLOBAL",
    val publishAuthority: String = "AUTO",
    val createdBy: String? = null,
    val updatedBy: String? = null,
    val lastRunAt: Long? = null,
    val nextRunAt: Long? = null,
    val lastBatchId: String? = null,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

data class AdminReviewPolicyPayload(
    val id: String? = null,
    val scopeKind: String = "GLOBAL",
    val scopeValue: String = "",
    val requireHumanReview: Boolean = false,
    val autoApproveEnabled: Boolean = true,
    val minValidatorScore: Double = 1.0,
    val minQuestions: Int = 8,
    val minCriticConfidence: Double = 0.90,
    val answerKeyMinAgreement: Double = 1.0,
    val auditSamplePercent: Double = 2.0,
    val quorumRequired: Int = 2,
    val reviewerRoles: List<String> = emptyList(),
    val publishAuthority: String = "AUTO",
    val createdBy: String? = null,
    val updatedBy: String? = null,
)

data class AdminReviewPolicyRequest(
    val requireHumanReview: Boolean = false,
    val autoApproveEnabled: Boolean = true,
    val minValidatorScore: Double = 1.0,
    val minQuestions: Int = 8,
    val minCriticConfidence: Double = 0.90,
    val answerKeyMinAgreement: Double = 1.0,
    val auditSamplePercent: Double = 2.0,
    val quorumRequired: Int = 2,
    val reviewerRoles: List<String> = emptyList(),
    val publishAuthority: String = "AUTO",
)

data class AdminWorkerRequest(val batchSize: Int)

data class AdminAgentQueryRequest(val question: String)

data class AdminAgentQueryResponse(
    val answer: String,
    val evidence: Map<String, Any?> = emptyMap(),
    val toolCalls: List<String> = emptyList(),
)

data class AdminUnitDecisionRequest(
    val decision: String,
    val comment: String? = null,
    val reasonTags: List<String> = emptyList(),
    val expectedUpdatedAt: Long? = null,
)
