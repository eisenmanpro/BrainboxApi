package com.afrithecus.brainbox.api.homework.entity

import com.afrithecus.brainbox.api.homework.model.GradingMode
import com.afrithecus.brainbox.api.homework.model.HomeworkKind
import com.afrithecus.brainbox.api.homework.model.HomeworkScope
import com.afrithecus.brainbox.api.homework.model.SubmissionType
import com.afrithecus.brainbox.api.traditional.model.ExamTerm
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/**
 * A homework assignment. The primary key is the client-generated id
 * (hw_<epochMs>) so offline creates upsert idempotently (never regenerated).
 */
@Entity
@Table(name = "homework")
class HomeworkEntity {

    @Id
    @Column(nullable = false, length = 128)
    var id: String = ""

    @Column(name = "class_id", nullable = false)
    var classId: UUID = UUID.randomUUID()

    @Column(name = "teacher_id", nullable = false)
    var teacherId: UUID = UUID.randomUUID()

    @Column(name = "teacher_name", nullable = false)
    var teacherName: String = ""

    @Column(name = "school_id")
    var schoolId: UUID? = null

    @Column(nullable = false)
    var title: String = ""

    @Column(nullable = false)
    var description: String = ""

    @Column(nullable = false, length = 128)
    var subject: String = ""

    @Column(name = "grade_level", nullable = false)
    var gradeLevel: Int = 0

    /** Academic term; null only for legacy rows written before V32. */
    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    var term: ExamTerm? = null

    @Column(name = "due_date", nullable = false)
    var dueDate: Instant = Instant.now()

    @Enumerated(EnumType.STRING)
    @Column(name = "submission_type", nullable = false, length = 32)
    var submissionType: SubmissionType = SubmissionType.FREE_TEXT

    /** JSON array string of checklist items. */
    @Column(name = "checklist_items", columnDefinition = "text")
    var checklistItems: String? = null

    @Enumerated(EnumType.STRING)
    @Column(name = "grading_mode", length = 32)
    var gradingMode: GradingMode? = null

    @Column(name = "is_practice_paper_unlocked", nullable = false)
    var isPracticePaperUnlocked: Boolean = false

    /** Practice-paper link required for PRACTICE_PAPER_REVIEW homework. */
    @Column(name = "related_paper_code", length = 80)
    var relatedPaperCode: String? = null

    @Column(name = "related_document_id", length = 64)
    var relatedDocumentId: String? = null

    /**
     * Published exam (digital quiz or practice paper) that delivers a graded
     * question set. Question-set homework may use this instead of inline questions.
     */
    @Column(name = "related_exam_id", length = 64)
    var relatedExamId: String? = null

    /** Learning material block id assigned as reading/context for this homework. */
    @Column(name = "related_material_id", length = 64)
    var relatedMaterialId: String? = null

    @Column(name = "cbc_strand_tag", length = 64)
    var cbcStrandTag: String? = null

    @Column(name = "cbc_sub_strand_tag", length = 60)
    var cbcSubStrandTag: String? = null

    /** JSON array string of targeted student ids; empty means whole class roster. */
    @Column(name = "assigned_student_ids", columnDefinition = "text")
    var assignedStudentIds: String? = null

    /** REGULAR broadcast/class homework vs a targeted SPECIALIZED intervention. */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24)
    var kind: HomeworkKind = HomeworkKind.REGULAR

    /** Why this assignment is specialized (required for SPECIALIZED, max 280). */
    @Column(name = "specialization_reason", length = 280)
    var specializationReason: String? = null

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    var scope: HomeworkScope = HomeworkScope.SCHOOL_GRADE_CLASS

    @Column(name = "is_active", nullable = false)
    var isActive: Boolean = true

    @Column(name = "is_draft", nullable = false)
    var isDraft: Boolean = false

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant = Instant.now()

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant = Instant.now()
}
