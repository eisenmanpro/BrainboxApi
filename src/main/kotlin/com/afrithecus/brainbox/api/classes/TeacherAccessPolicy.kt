package com.afrithecus.brainbox.api.classes

import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.entity.TeacherClassSubjectEntity
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassSubjectRepository
import com.afrithecus.brainbox.api.traditional.TraditionalCurriculum
import com.afrithecus.brainbox.api.traditional.repository.TraditionalSubjectConfigRepository
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * The single read model for "what may this teacher do?" (plan §6).
 *
 * Ownership is `teacher_classes.teacher_user_id`. Teaching is a subject row in
 * `teacher_class_subjects`. The two are deliberately separate: an owner covers every subject
 * of their class; a subject teacher covers only the named subjects in that class.
 *
 * Callers must not combine `teacher_classes.teacher_user_id` with the global
 * `teacher_settings.subjects_taught` list to answer authoring questions.
 */
@Component
class TeacherAccessPolicy(
    private val classes: TeacherClassRepository,
    private val subjectAssignments: TeacherClassSubjectRepository,
    private val subjectConfigs: TraditionalSubjectConfigRepository,
) {

    /** The class this teacher owns, or null for a NORMAL teacher. */
    fun ownedClass(teacherId: UUID): TeacherClassEntity? =
        classes.findAllByTeacherUserIdAndIsActiveTrueOrderByNameAsc(teacherId).firstOrNull()

    /** All active subject-teaching rows for this teacher (never their owned class). */
    fun teachingAssignments(teacherId: UUID): List<TeacherClassSubjectEntity> =
        subjectAssignments.findAllByTeacherIdOrderByCreatedAtAsc(teacherId)

    /**
     * Every class the teacher can open: the owned class plus every class they teach a subject
     * in. Distinct by class id; the owned class always wins its row.
     */
    fun classesForTeacher(teacherId: UUID): List<TeacherClassEntity> {
        val owned = classes.findAllByTeacherUserIdAndIsActiveTrueOrderByNameAsc(teacherId)
        val assignedIds = teachingAssignments(teacherId).map { it.classId }.toSet()
        val assigned = if (assignedIds.isEmpty()) emptyList() else classes.findAllById(assignedIds)
            .filter { it.isActive }
            .sortedBy { it.name.lowercase() }
        val seen = owned.map { it.id }.toSet()
        return owned + assigned.filter { it.id !in seen }
    }

    /**
     * True when the teacher may author homework/exams for [subjectCode] in [classId].
     * An owner may author every subject of their class; a subject teacher only the rows
     * assigned to them.
     */
    fun canAuthor(teacherId: UUID, classId: UUID, subjectCode: String? = null): Boolean {
        val owned = ownedClass(teacherId)
        if (owned != null && owned.id == classId) return true
        val assigned = subjectAssignments.findAllByTeacherIdAndClassId(teacherId, classId)
        if (assigned.isEmpty()) return false
        val subject = subjectCode?.trim()?.takeIf { it.isNotEmpty() } ?: return true
        return assigned.any { it.subjectCode.equals(subject, ignoreCase = true) }
    }

    /** Subject codes this teacher may author in [classId]; null means "all subjects" (owner). */
    fun subjectScope(teacherId: UUID, classId: UUID): Set<String>? {
        val owned = ownedClass(teacherId)
        if (owned != null && owned.id == classId) return null
        return subjectAssignments.findAllByTeacherIdAndClassId(teacherId, classId)
            .map { it.subjectCode }
            .toSet()
    }

    /**
     * Authoring check for a client-supplied subject label (homework/exams store the human
     * subject name, while assignments store the subject code). The name is mapped through the
     * grade's curriculum, then both the raw label and the code are compared.
     */
    fun canAuthorSubject(teacherId: UUID, classId: UUID, subjectText: String?): Boolean {
        if (canAuthor(teacherId, classId, null).not()) return false
        val owned = ownedClass(teacherId)
        if (owned != null && owned.id == classId) return true
        val assigned = subjectAssignments.findAllByTeacherIdAndClassId(teacherId, classId).map { it.subjectCode }
        if (assigned.isEmpty()) return false
        val label = subjectText?.trim().orEmpty()
        if (label.isEmpty()) return false
        if (assigned.any { it.equals(label, ignoreCase = true) }) return true
        val clazz = classes.findById(classId).orElse(null) ?: return false
        val configured = clazz.schoolId?.let {
            subjectConfigs.findAllBySchoolIdAndGradeLevelOrderByOrderIndexAsc(it, clazz.gradeLevel)
        } ?: emptyList()
        val configuredCode = configured
            .firstOrNull { it.subjectId.equals(label, true) || it.name.equals(label, true) }
            ?.subjectId
        if (configuredCode != null && assigned.any { it.equals(configuredCode, ignoreCase = true) }) return true
        val code = TraditionalCurriculum.subjectsFor(clazz.gradeLevel)
            .firstOrNull { it.subjectId.equals(label, true) || it.name.equals(label, true) }
            ?.subjectId
        return code != null && assigned.any { it.equals(code, ignoreCase = true) }
    }

    /** A teacher with no owned class and no subject assignment is in the freeze candidate set. */
    fun hasAnyClass(teacherId: UUID): Boolean =
        ownedClass(teacherId) != null || teachingAssignments(teacherId).isNotEmpty()
}
