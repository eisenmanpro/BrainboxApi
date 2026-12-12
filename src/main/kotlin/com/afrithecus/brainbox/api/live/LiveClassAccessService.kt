package com.afrithecus.brainbox.api.live

import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.live.entity.LiveClassEntity
import com.afrithecus.brainbox.api.live.repository.LiveClassRepository
import com.afrithecus.brainbox.api.live.repository.LiveRegistrationRepository
import com.afrithecus.brainbox.api.live.model.LiveClassStatus
import org.springframework.stereotype.Service
import java.util.UUID

/**
 * The single authorization rule for a live class. Every live surface — student
 * lists/detail, registration, attendance, chat, polls, the signaling handshake and
 * the teacher roster — delegates here so "same school" can never stand in for
 * "may see this class".
 *
 * Visibility is the stored setting (CLASS_ONLY / SCHOOL_WIDE / PUBLIC):
 *  - CLASS_ONLY with a linked school class: the class teacher, a teacher assigned
 *    to that class, a member of the class, or a registered participant.
 *  - CLASS_ONLY without a class link (legacy Android rows): registered participants
 *    plus the same school, because there is no class roster to test against.
 *  - SCHOOL_WIDE: any account in the class's school.
 *  - PUBLIC: any authenticated account.
 * The host and platform admins always pass.
 */
@Service
class LiveClassAccessService(
    private val classRepository: LiveClassRepository,
    private val registrationRepository: LiveRegistrationRepository,
    private val membershipRepository: ClassMembershipRepository,
    private val teacherClassRepository: TeacherClassRepository,
    private val userRepository: UserRepository,
) {

    fun canAccess(current: CurrentUser, clazz: LiveClassEntity): Boolean {
        val schoolId = userRepository.findById(current.userId).orElse(null)?.schoolId
        return canAccess(current.userId, current.role, schoolId, clazz)
    }

    /** Handshake overload: the claims carry the role but not the school. */
    fun canAccess(userId: UUID, role: Role, userSchoolId: UUID?, clazz: LiveClassEntity): Boolean {
        if (clazz.status == LiveClassStatus.CANCELLED) return false
        if (clazz.teacherId == userId) return true
        if (role == Role.ADMIN) return true

        val linkedClass = clazz.schoolClassId?.let { id -> teacherClassRepository.findById(id).orElse(null) }
        if (linkedClass != null) {
            // A teacher assigned to the target class can always open its session.
            if (linkedClass.teacherUserId == userId) return true
            return when (visibilityOf(clazz)) {
                "PUBLIC" -> true
                "SCHOOL_WIDE" -> sameSchool(userSchoolId, clazz.schoolId, linkedClass.schoolId)
                else -> membershipRepository.findByClassIdAndStudentId(linkedClass.id, userId) != null ||
                    registrationRepository.findByClassIdAndStudentId(clazz.id, userId) != null
            }
        }

        return when (visibilityOf(clazz)) {
            "PUBLIC" -> true
            "SCHOOL_WIDE" -> clazz.schoolId == null || sameSchool(userSchoolId, clazz.schoolId)
            // No class link: registration is the only real membership signal. A row
            // authored before the link existed (and therefore without a school too)
            // stays reachable rather than becoming permanently invisible.
            else -> registrationRepository.findByClassIdAndStudentId(clazz.id, userId) != null ||
                (clazz.schoolId == null && userSchoolId == null) ||
                (clazz.schoolId != null && userSchoolId == clazz.schoolId)
        }
    }

    fun requireAccess(current: CurrentUser, clazz: LiveClassEntity) {
        if (!canAccess(current, clazz)) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "You do not have access to this live class")
        }
    }

    fun requireHost(current: CurrentUser, clazz: LiveClassEntity) {
        if (clazz.teacherId == current.userId) return
        if (current.role == Role.ADMIN) return
        throw ApiException(ApiErrorCode.FORBIDDEN, "Only the class teacher can do this")
    }

    fun isMemberOrRegistered(userId: UUID, clazz: LiveClassEntity): Boolean {
        val linked = clazz.schoolClassId?.let { teacherClassRepository.findById(it).orElse(null) }
        if (linked != null && membershipRepository.findByClassIdAndStudentId(linked.id, userId) != null) return true
        return registrationRepository.findByClassIdAndStudentId(clazz.id, userId) != null
    }

    fun requireOwnedSchoolClass(teacherId: UUID, schoolId: UUID?, raw: String): com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity {
        val id = runCatching { UUID.fromString(raw.trim()) }.getOrNull()
            ?: throw ApiException(ApiErrorCode.INVALID_ARGUMENT, "classId is not a valid identifier")
        val clazz = teacherClassRepository.findById(id).orElse(null)
            ?: throw ApiException(ApiErrorCode.NOT_FOUND, "Class not found")
        if (clazz.schoolId != schoolId) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "That class is not in your school")
        }
        if (clazz.teacherUserId != teacherId) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "That class is not assigned to you")
        }
        return clazz
    }

    fun classId(raw: String): UUID = runCatching { UUID.fromString(raw.trim()) }.getOrNull()
        ?: throw ApiException(ApiErrorCode.INVALID_ARGUMENT, "class id is not a valid identifier")

    fun classById(raw: String): LiveClassEntity = classRepository.findById(classId(raw)).orElse(null)
        ?: throw ApiException(ApiErrorCode.NOT_FOUND, "Live class not found")

    companion object {
        val VISIBILITIES = setOf("CLASS_ONLY", "SCHOOL_WIDE", "PUBLIC")

        fun normalizeVisibility(raw: String?): String {
            val value = (raw ?: "").trim().uppercase().ifEmpty { "CLASS_ONLY" }
            if (value !in VISIBILITIES) {
                throw ApiException(ApiErrorCode.INVALID_ARGUMENT, "Unknown live class visibility: " + raw)
            }
            return value
        }

        private fun visibilityOf(clazz: LiveClassEntity): String =
            (clazz.visibility.trim().uppercase().ifEmpty { "CLASS_ONLY" })

        private fun sameSchool(userSchoolId: UUID?, vararg schools: UUID?): Boolean {
            if (userSchoolId == null) return false
            return schools.any { it != null && it == userSchoolId }
        }
    }
}
