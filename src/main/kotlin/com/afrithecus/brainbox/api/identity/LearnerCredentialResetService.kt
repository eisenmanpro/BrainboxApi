package com.afrithecus.brainbox.api.identity

import com.afrithecus.brainbox.api.auth.AuthService
import com.afrithecus.brainbox.api.auth.CredentialRules
import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.classes.web.LearnerPinResetPayload
import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.AccountKind
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubRole
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.notification.NotificationService
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.SecureRandom
import java.util.UUID

/**
 * School-side learner PIN reset. A teacher who owns the class, a coordinator for the
 * learner's grade, or the school's ICT admin may issue a temporary 4-digit PIN. The PIN is
 * returned exactly once, never logged, and the learner must replace it at the next sign-in
 * ([UserEntity.mustChangeCredential]) before any data route opens. Every existing session is
 * revoked, so a reset also ends any device that still has the old PIN unlocked.
 */
@Service
class LearnerCredentialResetService(
    private val users: UserRepository,
    private val classes: TeacherClassRepository,
    private val memberships: ClassMembershipRepository,
    private val gradeAuthority: GradeAuthority,
    private val access: AdminSchoolAccess,
    private val auditLogService: AuditLogService,
    private val notifications: NotificationService,
    private val passwordEncoder: PasswordEncoder,
    private val authService: AuthService,
) {

    @Transactional
    fun resetForClass(current: CurrentUser, classIdRaw: String, studentIdRaw: String): LearnerPinResetPayload {
        val actor = requireUser(current)
        val clazz = classes.findById(parseUuid(classIdRaw, "classId")).orElse(null)
            ?: throw notFound("Class not found")
        requireClassManager(actor, clazz)
        val student = learner(studentIdRaw)
        if (clazz.schoolId != null && student.schoolId != null && clazz.schoolId != student.schoolId) {
            throw notFound("Learner is not in this school")
        }
        if (memberships.findByClassIdAndStudentId(clazz.id, student.id) == null) {
            throw notFound("Learner is not in this class")
        }
        val schoolId = clazz.schoolId ?: actor.schoolId ?: student.schoolId
            ?: throw invalidArgument("The class has no school")
        return reset(actor, student, schoolId)
    }

    @Transactional
    fun resetForSchool(current: CurrentUser, schoolIdRaw: String, studentIdRaw: String): LearnerPinResetPayload {
        val schoolId = parseUuid(schoolIdRaw, "schoolId")
        val actor = access.require(current, schoolId)
        val student = learner(studentIdRaw)
        if (student.schoolId != schoolId) throw notFound("Learner not found in this school")
        return reset(actor, student, schoolId)
    }

    // ------------------------------------------------------------ internals

    private fun reset(actor: UserEntity, student: UserEntity, schoolId: UUID): LearnerPinResetPayload {
        if (student.accountKind != AccountKind.FULL) {
            throw invalidArgument("This learner has no app account yet. Use Enable app access first.")
        }
        val pin = newPin()
        student.passwordHash = passwordEncoder.encode(pin)
            ?: throw IllegalStateException("PIN encoding failed")
        student.credentialKind = CredentialRules.KIND_PIN
        student.mustChangeCredential = true
        users.save(student)

        // A temporary PIN must not leave an already-signed-in device with the old credential.
        authService.revokeAllUserSessions(student.id)
        auditLogService.record(schoolId, actor, "Reset PIN for learner " + student.name)
        notifications.notifyUser(
            student.id,
            "PIN reset",
            "Your school reset your PIN. Sign in with the temporary PIN and choose a new one.",
            actionRoute = "profile",
            actionLabel = "Open profile",
        )
        return LearnerPinResetPayload(
            studentId = student.id.toString(),
            name = student.name,
            temporaryPin = pin,
            mustChange = true,
        )
    }

    private fun requireClassManager(actor: UserEntity, clazz: TeacherClassEntity) {
        if (actor.role == Role.ADMIN) return
        if (actor.role != Role.TEACHER) throw forbidden()
        if (clazz.schoolId != null && actor.schoolId != null && clazz.schoolId != actor.schoolId) {
            throw forbidden()
        }
        if (actor.subRole == SubRole.ICT_ADMIN && actor.schoolId == clazz.schoolId) return
        if (clazz.teacherUserId == actor.id) return
        if (actor.subRole == SubRole.GRADE_COORDINATOR &&
            gradeAuthority.overseesGrade(actor, clazz.gradeLevel)
        ) {
            return
        }
        throw forbidden()
    }

    private fun requireUser(current: CurrentUser): UserEntity =
        users.findById(current.userId).orElse(null) ?: throw notFound("User not found")

    private fun learner(raw: String): UserEntity {
        val id = parseUuid(raw, "studentId")
        val student = users.findById(id).orElse(null) ?: throw notFound("Learner not found")
        if (student.role != Role.STUDENT) throw invalidArgument("Target is not a learner")
        return student
    }

    private fun newPin(): String {
        repeat(MAX_ATTEMPTS) {
            val candidate = "%04d".format(random.nextInt(10_000))
            if (CredentialRules.validate(CredentialRules.KIND_PIN, candidate) == null) return candidate
        }
        throw ApiException(ApiErrorCode.INTERNAL_ERROR, "Could not generate a PIN, try again")
    }

    private fun parseUuid(raw: String?, field: String): UUID =
        raw?.trim()?.let { value -> runCatching { UUID.fromString(value) }.getOrNull() }
            ?: throw invalidArgument(field + " is not a valid identifier")

    private fun forbidden() = ApiException(ApiErrorCode.FORBIDDEN, "Not your learner")

    private companion object {
        const val MAX_ATTEMPTS = 100
        val random = SecureRandom()
    }
}
