package com.afrithecus.brainbox.api.contract.web

/**
 * Learning-contract payloads. The shape stays additive over the Android
 * models/ParentModels.kt contract model: older clients ignore the new fields.
 */

data class ContractFocusAreaPayload(
    val subjectCode: String = "",
    val subjectName: String = "",
    /** Null means the whole subject is in focus. */
    val strandCode: String? = null,
    val strandName: String? = null,
)

data class ContractCommitmentPayload(
    val id: String = "",
    val party: String = "STUDENT",
    val text: String = "",
    val isCompleted: Boolean = false,
    val dueDate: Long? = null,
    val notes: String? = null,
    val completionDate: Long? = null,
)

data class LearningContractPayload(
    val id: String = "",
    val childId: String = "",
    val teacherId: String = "",
    val title: String = "",
    val classId: String = "",
    val gradeLevel: String = "",
    val term: String = "",
    val reviewCadence: String = "WEEKLY",
    val notes: String? = null,
    val status: String = "ACTIVE",
    val startDate: Long = 0,
    val endDate: Long = 0,
    val lastUpdated: Long = 0,
    val focusAreas: List<ContractFocusAreaPayload> = emptyList(),
    val commitments: List<ContractCommitmentPayload> = emptyList(),
    // Read-only enrichment so a list card can show the real learner identity.
    val learnerName: String? = null,
    val learnerGrade: String? = null,
    val learnerClass: String? = null,
    val learnerAdmissionNumber: String? = null,
)

data class ContractTemplatePayload(
    val id: String,
    val title: String,
    val description: String,
    val category: String,
    val subjectCode: String? = null,
    val subjectName: String? = null,
    val strandCode: String? = null,
    val strandName: String? = null,
    val defaultReviewCadence: String = "WEEKLY",
    val defaultCommitments: List<ContractCommitmentPayload> = emptyList(),
)

data class BulkCreateLearningContractsRequest(
    val childIds: List<String> = emptyList(),
    val contract: LearningContractPayload = LearningContractPayload(),
)

data class BulkContractFailure(
    val childId: String = "",
    val message: String = "",
)

data class BulkCreateLearningContractsResult(
    val created: List<LearningContractPayload> = emptyList(),
    val failed: List<BulkContractFailure> = emptyList(),
)

// ---------------------------------------------------------------- analytics

data class ContractTrendPointPayload(
    /** Stable bucket key, e.g. 2026-W03. */
    val key: String,
    /** Human label for the chart. */
    val label: String,
    /** Epoch millis for the start of the bucket. */
    val date: Long,
    val averageScore: Double? = null,
    val sampleSize: Int = 0,
)

data class ContractSubjectBreakdownPayload(
    val subjectCode: String? = null,
    val subjectName: String,
    val averageScore: Double? = null,
    val sampleSize: Int = 0,
    val strandCount: Int = 0,
)

data class ContractStrandBreakdownPayload(
    val strandCode: String,
    val strandName: String,
    val subject: String? = null,
    val averageScore: Double? = null,
    val sampleSize: Int = 0,
    val isWeak: Boolean = false,
)

data class ContractSourceBreakdownPayload(
    val source: String,
    val label: String,
    val count: Int = 0,
    val averageScore: Double? = null,
)

data class ContractEvidencePayload(
    val id: String,
    val source: String,
    val sourceLabel: String,
    val title: String,
    val date: Long,
    val score: Double,
    val rawScore: Double? = null,
    val maxScore: Double? = null,
    val subject: String? = null,
    val strandCode: String? = null,
    val strandName: String? = null,
)

data class ContractCommitmentProgressPayload(
    val completed: Int = 0,
    val total: Int = 0,
    val progress: Double = 0.0,
    val overdue: Int = 0,
)

data class ContractAnalyticsPayload(
    val contractId: String,
    val childId: String,
    val learnerName: String? = null,
    val title: String = "",
    val term: String = "",
    val status: String = "",
    val reviewCadence: String = "",
    val className: String? = null,
    val gradeLevel: String? = null,
    val from: Long? = null,
    val to: Long? = null,
    val hasEvidence: Boolean = false,
    val overallScore: Double? = null,
    val sampleSize: Int = 0,
    val trend: List<ContractTrendPointPayload> = emptyList(),
    val subjects: List<ContractSubjectBreakdownPayload> = emptyList(),
    val strands: List<ContractStrandBreakdownPayload> = emptyList(),
    val sources: List<ContractSourceBreakdownPayload> = emptyList(),
    val weakAreas: List<ContractStrandBreakdownPayload> = emptyList(),
    val evidence: List<ContractEvidencePayload> = emptyList(),
    val commitments: ContractCommitmentProgressPayload = ContractCommitmentProgressPayload(),
    val generatedAt: Long = 0,
)

data class ContractLearnerAnalyticsPayload(
    val childId: String,
    val learnerName: String,
    val admissionNumber: String? = null,
    val gradeLevel: String? = null,
    val className: String? = null,
    val contractCount: Int = 0,
    val overallScore: Double? = null,
    val sampleSize: Int = 0,
    val trendStatus: String = "STABLE",
    val trend: List<ContractTrendPointPayload> = emptyList(),
    val weakStrands: List<String> = emptyList(),
    val focusSubjects: List<String> = emptyList(),
    val lastUpdated: Long = 0,
)

data class ClassContractAnalyticsPayload(
    val classId: String,
    val className: String,
    val gradeLevel: String? = null,
    val term: String? = null,
    val generatedAt: Long = 0,
    val contractCount: Int = 0,
    val learnerCount: Int = 0,
    val learnersWithContracts: Int = 0,
    val hasEvidence: Boolean = false,
    val overallScore: Double? = null,
    val sampleSize: Int = 0,
    val trend: List<ContractTrendPointPayload> = emptyList(),
    val subjects: List<ContractSubjectBreakdownPayload> = emptyList(),
    val strands: List<ContractStrandBreakdownPayload> = emptyList(),
    val sources: List<ContractSourceBreakdownPayload> = emptyList(),
    val weakAreas: List<ContractStrandBreakdownPayload> = emptyList(),
    val learners: List<ContractLearnerAnalyticsPayload> = emptyList(),
)
