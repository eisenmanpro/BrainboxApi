package com.afrithecus.brainbox.api.identity

import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubRole
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * A CTEACHER is a class teacher by definition: the role cannot survive without an owned class.
 * Class ownership can disappear through a class reassignment, class deletion, a data import or a
 * stale seed. Whenever that happens, the account falls back to an ordinary teacher rather than
 * keeping class-teacher navigation and permissions with no class behind them.
 *
 * Coordinators are deliberately not collapsed here: a subject teacher can coordinate a grade
 * without owning a class (see AdminSchoolService.assignCoordinatorTo).
 */
@Service
class TeacherRoleInvariant(
    private val users: UserRepository,
    private val classes: TeacherClassRepository,
) {

    /** Demotes an unconfigured CTEACHER in place. Returns true when the row changed. */
    @Transactional
    fun normalize(teacher: UserEntity): Boolean {
        if (teacher.role != Role.TEACHER || teacher.subRole != SubRole.CTEACHER) return false
        if (ownsClass(teacher.id)) return false
        teacher.subRole = null
        teacher.gradeLevel = null
        users.save(teacher)
        return true
    }

    /** Repairs rows left by imports, seeds or older role code when the app starts. */
    @EventListener(ApplicationReadyEvent::class)
    @Transactional
    fun normalizeAllClasslessClassTeachers() {
        users.findAllByRoleAndSubRoleAndIsActiveTrue(Role.TEACHER, SubRole.CTEACHER)
            .forEach { normalize(it) }
    }

    @Transactional
    fun normalizeById(teacherId: UUID): Boolean =
        users.findById(teacherId).orElse(null)?.let(::normalize) ?: false

    /** The role the client should act on, even if a legacy row is still marked CTEACHER. */
    fun effectiveSubRole(teacher: UserEntity): SubRole? =
        if (teacher.role == Role.TEACHER && teacher.subRole == SubRole.CTEACHER && !ownsClass(teacher.id)) {
            null
        } else {
            teacher.subRole
        }

    private fun ownsClass(teacherId: UUID): Boolean =
        classes.existsByTeacherUserIdAndIsActiveTrue(teacherId)
}
