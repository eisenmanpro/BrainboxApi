package com.afrithecus.brainbox.api.exams.web

/**
 * Teacher digital exam payloads. Field names and shapes mirror
 * com.afrithecus.brainbox.teacher.models.TeacherModels and
 * teacher/data/remote/TeacherExamApi exactly, because the app caches these
 * objects in Room and replays offline writes verbatim.
 */

data class TeacherExamSectionPayload(
    val id: String = "",
    val examId: String = "",
    val title: String = "",
    val instructions: String? = null,
    val durationMinutes: Int? = null,
    val sortOrder: Int = 0,
)

data class TeacherQuestionPayload(
    val id: String = "",
    val examId: String = "",
    val sectionId: String? = null,
    val questionText: String = "",
    val questionType: String = "MCQ",
    val points: Int = 0,
    val difficulty: Int = 3,
    val options: List<String>? = null,
    val correctAnswer: String? = null,
    val cbcStrandTag: String? = null,
    val sortOrder: Int = 0,
    val isKeyQuestion: Boolean = false,
    val requiresExplanation: Boolean = false,
    val isFromBank: Boolean = false,
    /** Provenance: AUTHORED (default), BANK or PAPER, plus that source's reference and label. */
    val sourceKind: String? = null,
    val sourceRef: String? = null,
    val sourceLabel: String? = null,
    /** Optional image, caption and photographer/source credit. */
    val mediaUrl: String? = null,
    val mediaCaption: String? = null,
    val mediaCredit: String? = null,
)

data class TeacherExamPayload(
    val id: String = "",
    /** Server UUID; the learner routes and deep links use this. */
    val serverId: String = "",
    val classId: String = "",
    val teacherId: String = "",
    val schoolId: String = "",
    val title: String = "",
    val subject: String = "",
    /** DIGITAL | QUIZ | PRACTICE_PAPER; null preserves the stored type (older clients). */
    val examType: String? = null,
    val gradeLevel: Int = 0,
    val durationMinutes: Int = 0,
    val totalPoints: Int = 0,
    val difficulty: Int = 3,
    val questions: List<TeacherQuestionPayload> = emptyList(),
    val sections: List<TeacherExamSectionPayload> = emptyList(),
    val openDate: Long? = null,
    val closeDate: Long? = null,
    val isPublished: Boolean = false,
    val createdAt: Long = 0,
    val scope: String = "SCHOOL_GRADE",
    val term: String = "",
    /** Learning material block id assigned as reading/context for this exam. */
    val relatedMaterialId: String? = null,
    /** Learners allowed to see/start a targeted quiz; empty = the normal scope audience. */
    val assignedStudentIds: List<String>? = null,
)

/** Body of POST teacher/exams/review/{submissionId}/{questionId}. */
data class ReviewMarkPayload(val mark: Int = 0)

data class TeacherReviewQueueItemPayload(
    val submissionId: String,
    val examId: String,
    val studentId: String,
    val studentName: String,
    val questionId: String,
    val questionText: String,
    val studentAnswer: String,
    val correctAnswer: String,
    val suggestedMark: Int,
    val maxMark: Int,
    val requiresTeacherReview: Boolean = true,
    val requiresExplanation: Boolean = false,
    val cbcStrand: String? = null,
)

data class WeakAreaPayload(
    val cbcStrand: String,
    val masteryLevel: Double,
    val severity: String,
    val affectedStudents: Int,
    val recommendedAction: String,
)

data class QuestionStatsPayload(
    val questionId: String,
    val questionText: String,
    val cbcStrand: String? = null,
    val correctCount: Int,
    val incorrectCount: Int,
    val skipCount: Int,
    val masteryPercentage: Double,
    val flaggedByTeacher: Boolean,
)

data class KeyQuestionsSummaryPayload(
    val examId: String,
    val className: String,
    val totalStudents: Int,
    val questions: List<QuestionStatsPayload> = emptyList(),
)

data class StudentExamPerformancePayload(
    val studentId: String,
    val studentName: String,
    val score: Int,
    val maxScore: Int,
    val percentage: Double,
    val rank: Int? = null,
    val weakAreas: List<WeakAreaPayload> = emptyList(),
    val questionBreakdown: List<QuestionGradingDetailPayload> = emptyList(),
)

data class ExamAnalysisReportPayload(
    val examId: String,
    val className: String,
    val totalStudents: Int,
    val averageScore: Double,
    val medianScore: Double,
    val standardDeviation: Double,
    val highestScore: Int,
    val lowestScore: Int,
    val passRate: Double,
    val keyQuestionsSummary: KeyQuestionsSummaryPayload,
    val weakAreas: List<WeakAreaPayload> = emptyList(),
    val studentPerformances: List<StudentExamPerformancePayload> = emptyList(),
)

/**
 * One row of an **adaptive** exam's grade table (the web analytics screen's table).
 *
 * [totalScore] mirrors [score] because the shared table renderer reads `totalScore` for the
 * score column and `gradeBand` for the level column; [rank] is 1-based over the highest
 * percentage first. The band uses the six platform CBC levels, the same scale the
 * traditional engine and both clients use, so a learner's level means the same thing on
 * every report.
 */
data class ExamGradeRowPayload(
    val rank: Int,
    val studentId: String,
    val studentName: String,
    val score: Int,
    val maxScore: Int,
    val totalScore: Int,
    val percentage: Double,
    val gradeBand: String,
)

/** One band of an adaptive exam's grade distribution (count + share of the graded learners). */
data class ExamGradeBandCountPayload(
    val grade: String,
    val minPercentage: Double,
    val count: Int,
    /** Share of the graded learners in this band, 0-100 with two decimals. */
    val percentage: Double,
)

/** Grade distribution payload for an adaptive exam (the web's `getGradeAnalysis`). */
data class ExamGradeAnalysisPayload(
    val examId: String,
    val examTitle: String,
    val className: String,
    val totalStudents: Int,
    val averageScore: Double,
    val medianScore: Double,
    val highestScore: Int,
    val lowestScore: Int,
    /** Fraction 0-1, matching [ExamAnalysisReportPayload.passRate]. */
    val passRate: Double,
    val gradeAnalysis: List<ExamGradeBandCountPayload> = emptyList(),
    val generatedAt: Long = 0L,
)

data class RemediationAssignmentPayload(
    val cbcStrand: String,
    val action: String,
    val assignedBy: String? = null,
    val assignedAt: Long? = null,
)

data class RemediationSavePayload(
    val assignments: List<RemediationAssignmentPayload> = emptyList(),
)
