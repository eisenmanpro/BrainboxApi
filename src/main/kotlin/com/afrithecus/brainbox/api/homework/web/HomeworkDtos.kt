package com.afrithecus.brainbox.api.homework.web

import com.afrithecus.brainbox.api.exams.web.QuestionPayload
import com.afrithecus.brainbox.api.traditional.model.ExamTerm
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import tools.jackson.databind.JsonNode

// ---------------------------------------------------------------------------
// Homework payloads (web homework contract).
// ---------------------------------------------------------------------------

data class HomeworkQuestionRequest(
    /** Stable client id; lets an edit update a question without orphaning answers. */
    val id: String? = null,
    @field:NotBlank
    val text: String,
    @field:NotBlank
    val type: String,
    val options: List<String>? = null,
    val correctAnswer: String? = null,
    val explanation: String? = null,
    @field:Min(1)
    val points: Int = 1,
)

data class HomeworkUpsertRequest(
    @field:NotBlank
    @field:Size(max = 128)
    val id: String,
    @field:NotBlank
    val classId: String,
    @field:Size(min = 3, max = 120)
    val title: String,
    @field:Size(min = 10, max = 2000)
    val description: String,
    @field:NotBlank
    val subject: String,
    @field:Min(1) @field:Max(12)
    val gradeLevel: Int,
    /** Explicit term; the server derives it from the creation month when absent. */
    val term: ExamTerm? = null,
    val dueDate: Long,
    @field:NotBlank
    val submissionType: String,
    @field:Size(max = 20)
    val checklistItems: List<String>? = null,
    @field:Size(max = 100)
    val questions: List<HomeworkQuestionRequest>? = null,
    val gradingMode: String? = null,
    val isPracticePaperUnlocked: Boolean = false,
    @field:Size(max = 80)
    val relatedPaperCode: String? = null,
    @field:Size(max = 64)
    val relatedDocumentId: String? = null,
    /** Published exam that delivers a graded question set (quiz or practice paper). */
    @field:Size(max = 64)
    val relatedExamId: String? = null,
    /** Learning material block id assigned as reading/context. */
    @field:Size(max = 64)
    val relatedMaterialId: String? = null,
    val cbcStrandTag: String? = null,
    @field:Size(max = 60)
    val cbcSubStrandTag: String? = null,
    val assignedStudentIds: List<String>? = null,
    val scope: String = "SCHOOL_GRADE_CLASS",
    /**
     * REGULAR or SPECIALIZED. Null (older clients) preserves the stored kind, so an
     * edit from a client that predates V27 cannot downgrade a specialized homework.
     */
    val kind: String? = null,
    @field:Size(max = 280)
    val specializationReason: String? = null,
    val isDraft: Boolean = false,
    val isActive: Boolean = true,
)

/** Response: homework + (student side) the caller's submission state. */
data class HomeworkPayload(
    val id: String,
    val classId: String,
    val teacherId: String,
    val teacherName: String,
    val schoolId: String? = null,
    val title: String,
    val description: String,
    val subject: String,
    val gradeLevel: Int,
    val term: ExamTerm? = null,
    val dueDate: Long,
    val submissionType: String,
    val checklistItems: List<String>? = null,
    val gradingMode: String? = null,
    val isPracticePaperUnlocked: Boolean,
    val relatedPaperCode: String? = null,
    val relatedDocumentId: String? = null,
    val relatedExamId: String? = null,
    val relatedMaterialId: String? = null,
    val cbcStrandTag: String? = null,
    val cbcSubStrandTag: String? = null,
    val assignedStudentIds: List<String>? = null,
    val scope: String,
    val kind: String = "REGULAR",
    val specializationReason: String? = null,
    val isDraft: Boolean,
    val isActive: Boolean,
    val createdAt: Long,
    // question-set content; keys only ever included in teacher payloads
    val questions: List<QuestionPayload>? = null,
    // student-side extras (absent for teachers via non-null exclusion)
    val submissionStatus: String? = null,
    val grade: Int? = null,
)

data class GradeSubmissionRequest(
    @field:Min(0) @field:Max(100)
    val grade: Int,
    val feedback: String? = null,
    val cbcStrandTag: String? = null,
    /** Client write time (ms); an older value never overwrites a newer server grade. */
    val clientTimestamp: Long? = null,
)

data class ReturnSubmissionRequest(
    val feedback: String? = null,
    val clientTimestamp: Long? = null,
)

/** One row of POST teacher/homework/{homeworkId}/grade-bulk. */
data class BulkGradeItem(
    val submissionId: String,
    @field:Min(0) @field:Max(100)
    val grade: Int,
    val feedback: String? = null,
    val clientTimestamp: Long? = null,
)

data class SubmissionPayload(
    val id: String,
    val homeworkId: String,
    val studentId: String,
    val studentName: String,
    val submissionText: String? = null,
    val attachmentUrl: String? = null,
    val status: String,
    val submittedAt: Long,
    val grade: Int? = null,
    val feedback: String? = null,
    val cbcStrandTag: String? = null,
    val gradedAt: Long? = null,
    val isGraded: Boolean = false,
    /** Raw answer map for EXAM_QUESTION_SET submissions (teacher view only). */
    val answers: JsonNode? = null,
    val questionResults: List<HomeworkQuestionResultPayload>? = null,
    /** Score of the linked exam, when the question set was delivered as an exam. */
    val linkedExam: LinkedExamSubmissionPayload? = null,
)

data class HomeworkQuestionResultPayload(
    val questionId: String,
    val questionText: String? = null,
    val userAnswer: String? = null,
    val correctAnswer: String? = null,
    val explanation: String? = null,
    val isCorrect: Boolean = false,
    val pointsEarned: Int = 0,
    val points: Int = 0,
    val requiresReview: Boolean = false,
)

/** A linked exam submission summary shown beside the homework submission. */
data class LinkedExamSubmissionPayload(
    val examId: String,
    val examTitle: String? = null,
    val submissionId: String,
    val score: Int,
    val totalPoints: Int,
    val percentage: Int,
    val submittedAt: Long,
)

/** Learner-facing question, never carrying keys or explanations. */
data class StudentHomeworkQuestionPayload(
    val id: String,
    val text: String,
    val type: String,
    val options: List<String>? = null,
    val points: Int = 1,
)

/** Learner-facing result, released with the grade/feedback. */
data class StudentHomeworkQuestionResultPayload(
    val questionId: String,
    val questionText: String? = null,
    val userAnswer: String? = null,
    val isCorrect: Boolean = false,
    val pointsEarned: Int = 0,
    val points: Int = 0,
    val requiresReview: Boolean = false,
)

data class HomeworkProgressItem(
    val homeworkId: String,
    /** Total learners who received the homework (class roster or targeted list). */
    val assigned: Int = 0,
    val total: Int,
    val submitted: Int = 0,
    val graded: Int,
    val pending: Int,
    val avg: Int? = null,
)

data class StudentSubmitRequest(
    /** The Android client posts the full Homework model; the id travels in the body. */
    val id: String? = null,
    val homeworkId: String? = null,
    val submissionText: String? = null,
    val checklistAnswers: List<Int>? = null,
    /** The client sends checklist indices as a comma-separated string. */
    val answerNotes: String? = null,
    val attachmentUrl: String? = null,
    val clientSubmissionId: String? = null,
    val answers: JsonNode? = null,
    // Tolerated client fields (the body is the full Homework model).
    val status: String? = null,
    val studentId: String? = null,
)

/**
 * The learner-facing Homework shape (models/Homework.kt). Field names differ from
 * the teacher [HomeworkPayload] (type/taskSteps/gradeLevel-as-string) so the client
 * maps it directly.
 */
data class StudentHomeworkPayload(
    val id: String,
    val title: String,
    val description: String,
    val subject: String,
    val dueDate: Long,
    val teacherId: String,
    val teacherName: String,
    val studentId: String? = null,
    val status: String,
    val grade: Int? = null,
    val feedback: String? = null,
    val type: String,
    val relatedDocumentId: String? = null,
    val relatedExamId: String? = null,
    val relatedMaterialId: String? = null,
    val relatedPaperCode: String? = null,
    val questionSetId: String? = null,
    val submissionText: String? = null,
    val taskSteps: List<String>? = null,
    val answerNotes: String? = null,
    val attachmentUrl: String? = null,
    /** Inline questions for EXAM_QUESTION_SET; keys/explanations never present. */
    val questions: List<StudentHomeworkQuestionPayload>? = null,
    /** Released per-question results after grading. */
    val questionResults: List<StudentHomeworkQuestionResultPayload>? = null,
    /** Linked exam score when the homework was delivered as an exam. */
    val linkedExam: LinkedExamSubmissionPayload? = null,
    val schoolId: String = "",
    val classId: String = "",
    val scope: String = "GLOBAL",
    val gradeLevel: String? = null,
    val assignedStudentIds: List<String> = emptyList(),
    val gradingMode: String? = null,
    val cbcStrandTag: String? = null,
    val clientSubmissionId: String? = null,
)

/** A server-synced, possibly incomplete homework composer draft. */
data class HomeworkDraftPayload(
    val id: String,
    /** The form object; the client owns its shape. */
    val payload: String,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
)

data class HomeworkDraftRequest(
    val id: String,
    val payload: String,
)
