package com.afrithecus.brainbox.api.classes.entity

import com.afrithecus.brainbox.api.common.jpa.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.util.UUID

/**
 * One subject a teacher teaches in a class they do not own (identity is ownership).
 * The class owner already covers every subject of their own class and needs no rows here.
 *
 * (class_id, subject_code) is unique while the row exists: one teacher per subject per class.
 * Removing an assignment deletes the row; history is kept in `teacher_role_events`/`audit_logs`.
 */
@Entity
@Table(name = "teacher_class_subjects")
class TeacherClassSubjectEntity : BaseEntity() {

    @Column(name = "school_id", nullable = false)
    var schoolId: UUID = UUID.randomUUID()

    @Column(name = "teacher_id", nullable = false)
    var teacherId: UUID = UUID.randomUUID()

    @Column(name = "class_id", nullable = false)
    var classId: UUID = UUID.randomUUID()

    @Column(name = "subject_code", nullable = false, length = 64)
    var subjectCode: String = ""

    /** The admin (or the teacher) who created the assignment. */
    @Column(name = "assigned_by")
    var assignedBy: UUID? = null

    /** ICT_ADMIN or TEACHER — see [TeacherAssignmentSource]. */
    @Column(name = "source", nullable = false, length = 16)
    var source: String = "ICT_ADMIN"
}

/** Who created a subject-teaching assignment. */
object TeacherAssignmentSource {
    const val ICT_ADMIN = "ICT_ADMIN"
    const val TEACHER = "TEACHER"
}
