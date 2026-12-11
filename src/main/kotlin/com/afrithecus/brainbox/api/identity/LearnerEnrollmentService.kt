package com.afrithecus.brainbox.api.identity

import com.afrithecus.brainbox.api.classes.entity.ClassMembershipEntity
import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.identity.entity.TeacherCodeEntity
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.AccountStatus
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubRole
import com.afrithecus.brainbox.api.identity.repository.TeacherCodeRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/** The resolved meaning of one Class Teacher Code. */
data class CtcInspection(
    val isValid: Boolean,
    val message: String,
    val teacher: UserEntity? = null,
    val clazz: TeacherClassEntity? = null,
    val code: TeacherCodeEntity? = null,
)

/**
 * The single rule for "can this code enrol a learner". A valid code belongs to an active,
 * verified CTeacher/coordinator who owns exactly one active class; the code's school and
 * class are authoritative, so a learner never chooses a school. The same service keeps
 * existing learners attached to the current class owner when a class moves.
 */
@Service
class LearnerEnrollmentService(
    private val users: UserRepository,
    private val codes: TeacherCodeRepository,
    private val classes: TeacherClassRepository,
    private val memberships: ClassMembershipRepository,
    private val teacherCodes: TeacherCodeService,
    private val clock: Clock,
) {

    @Transactional(readOnly = true)
    fun inspect(raw: String?): CtcInspection {
        val value = raw?.trim()?.uppercase().orEmpty()
        if (value.isEmpty()) return CtcInspection(false, "Enter your class teacher code.")
        val code = codes.findByCodeAndActiveTrue(value)
            ?: return CtcInspection(false, "Unknown or inactive class code.")
        val teacher = users.findById(code.teacherUserId).orElse(null)
            ?: return CtcInspection(false, "This class code is no longer active.")
        if (teacher.verificationStatus != AccountStatus.VERIFIED) {
            return CtcInspection(
                false,
                "This class code is not active yet: the teacher's account is awaiting approval or is inactive.",
                teacher = teacher,
                code = code,
            )
        }
        if (teacher.role != Role.TEACHER ||
            (teacher.subRole != SubRole.CTEACHER && teacher.subRole != SubRole.GRADE_COORDINATOR)
        ) {
            return CtcInspection(
                false,
                "This is not a class teacher code. Ask your teacher for their Class Teacher Code.",
                teacher = teacher,
                code = code,
            )
        }
        if (code.frozen) {
            return CtcInspection(
                false,
                "This class code has been frozen by the teacher.",
                teacher = teacher,
                code = code,
            )
        }
        val owned = classes.findAllByTeacherUserIdAndIsActiveTrueOrderByNameAsc(teacher.id)
        if (owned.isEmpty()) {
            return CtcInspection(
                false,
                "This class code is not linked to a class yet. Ask your teacher to set up their class.",
                teacher = teacher,
                code = code,
            )
        }
        if (owned.size > 1) {
            return CtcInspection(
                false,
                "This teacher has more than one class. Ask your school admin to fix the class setup.",
                teacher = teacher,
                code = code,
            )
        }
        return CtcInspection(true, "Valid class code", teacher, owned.first(), code)
    }

    /** Attach a just-created learner to the class named by the inspected code. */
    @Transactional
    fun enroll(student: UserEntity, inspection: CtcInspection) {
        val teacher = inspection.teacher ?: return
        val clazz = inspection.clazz ?: return
        val code = inspection.code ?: return
        student.schoolId = teacher.schoolId
        student.gradeLevel = clazz.gradeLevel
        student.joinedTeacherId = teacher.id
        student.referredByTeacherCode = code.code
        users.save(student)
        ensureMembership(student.id, clazz.id)
    }

    /**
     * A class gained/lost its owner. Every learner already in the class follows the class:
     * their `joinedTeacherId` and CTC become the new owner's, and their grade stays the class's.
     * The caller must ensure the new owner has a code first (TeacherRoleService/AdminClassService).
     */
    @Transactional
    fun syncClassOwner(classId: UUID, newOwnerId: UUID?) {
        val clazz = classes.findById(classId).orElse(null) ?: return
        val code = newOwnerId?.let { teacherCodes.activeStudentCode(it) }
        memberships.findAllByClassId(classId).forEach { membership ->
            val student = users.findById(membership.studentId).orElse(null) ?: return@forEach
            if (student.role != Role.STUDENT) return@forEach
            student.joinedTeacherId = newOwnerId
            student.referredByTeacherCode = code
            if (clazz.gradeLevel.isNotBlank()) student.gradeLevel = clazz.gradeLevel
            users.save(student)
        }
    }

    /** A learner moved to another class: follow the target class's owner and code. */
    @Transactional
    fun syncMovedLearner(studentId: UUID, target: TeacherClassEntity) {
        val student = users.findById(studentId).orElse(null) ?: return
        if (student.role != Role.STUDENT) return
        val ownerId = target.teacherUserId
        student.joinedTeacherId = ownerId
        student.referredByTeacherCode = ownerId?.let { teacherCodes.activeStudentCode(it) }
        if (target.gradeLevel.isNotBlank()) student.gradeLevel = target.gradeLevel
        users.save(student)
    }

    private fun ensureMembership(studentId: UUID, classId: UUID) {
        if (memberships.findByClassIdAndStudentId(classId, studentId) == null) {
            memberships.save(
                ClassMembershipEntity().apply {
                    this.classId = classId
                    this.studentId = studentId
                    joinedAt = clock.instant()
                }
            )
        }
    }
}
