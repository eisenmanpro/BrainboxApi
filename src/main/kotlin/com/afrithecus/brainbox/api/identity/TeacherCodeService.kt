package com.afrithecus.brainbox.api.identity

import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.identity.entity.TeacherCodeEntity
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubRole
import com.afrithecus.brainbox.api.identity.repository.TeacherCodeRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * One lifecycle for Class Teacher Codes. Only a verified CTeacher/coordinator who owns an
 * active class may hold a student-usable code; a normal teacher or ICT admin has none.
 * A promotion issues a fresh code, a demotion/release deactivates it, and the code follows
 * the class when ownership moves. Student signup and `/auth/validate-ctc` read the same
 * predicate, so a normal teacher's code can never enrol a learner.
 */
@Service
class TeacherCodeService(
    private val users: UserRepository,
    private val codes: TeacherCodeRepository,
    private val classes: TeacherClassRepository,
    private val generator: TeacherCodeGenerator,
) {

    @Transactional
    fun ensureActiveCode(teacherId: UUID): TeacherCodeEntity? {
        val teacher = users.findById(teacherId).orElse(null) ?: return null
        if (!isClassTeacher(teacher) || !ownsClass(teacherId)) return null
        codes.findByTeacherUserIdAndActiveTrue(teacherId)?.let { return it }
        val code = generator.generate()
        return codes.saveAndFlush(
            TeacherCodeEntity().apply {
                this.code = code
                teacherUserId = teacherId
                schoolId = teacher.schoolId
                active = true
                frozen = false
            }
        )
    }

    @Transactional
    fun deactivate(teacherId: UUID) {
        codes.findByTeacherUserIdAndActiveTrue(teacherId)?.let {
            it.active = false
            codes.save(it)
        }
    }

    @Transactional(readOnly = true)
    fun activeStudentCode(teacherId: UUID): String? {
        val teacher = users.findById(teacherId).orElse(null) ?: return null
        if (!isClassTeacher(teacher) || !ownsClass(teacherId)) return null
        // Frozen only blocks NEW students; existing learners keep the code and their link.
        return codes.findByTeacherUserIdAndActiveTrue(teacherId)?.code
    }

    fun isClassTeacher(teacher: UserEntity): Boolean =
        teacher.role == Role.TEACHER &&
            (teacher.subRole == SubRole.CTEACHER || teacher.subRole == SubRole.GRADE_COORDINATOR)

    @Transactional(readOnly = true)
    fun canHoldStudentCode(teacherId: UUID): Boolean {
        val teacher = users.findById(teacherId).orElse(null) ?: return false
        return isClassTeacher(teacher) && ownsClass(teacherId)
    }

    private fun ownsClass(teacherId: UUID): Boolean =
        classes.findAllByTeacherUserIdAndIsActiveTrueOrderByNameAsc(teacherId).isNotEmpty()
}
