package com.afrithecus.brainbox.api.classes

import com.afrithecus.brainbox.api.classes.entity.ClassMembershipEntity
import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.classes.web.BulkProvisionLearnersRequest
import com.afrithecus.brainbox.api.classes.web.BulkProvisionLearnersResult
import com.afrithecus.brainbox.api.classes.web.EnableAppAccessRequest
import com.afrithecus.brainbox.api.classes.web.EnableAppAccessResult
import com.afrithecus.brainbox.api.classes.web.ProvisionLearnerError
import com.afrithecus.brainbox.api.classes.web.ProvisionLearnerRequest
import com.afrithecus.brainbox.api.classes.web.ProvisionedLearnerPayload
import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.common.error.conflict
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.identity.GradeAuthority
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.AccountKind
import com.afrithecus.brainbox.api.identity.model.AccountStatus
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.SecureRandom
import java.time.Clock
import java.util.UUID

/**
 * Roster-only learner provisioning. A pupil without a smartphone still needs a
 * real student row so the traditional exam engine can store marks keyed on a
 * student id, rank them, and print reports. This service creates that record
 * with account_kind = ROSTER_ONLY, which makes it login-ineligible (see
 * AuthService) while leaving it a normal STUDENT everywhere a teacher or
 * coordinator works: class rosters, grade-wide exam lists, combined/class
 * reports and analysis.
 *
 * Ownership mirrors the rest of the teacher surface: the class owner, or a grade
 * coordinator / ICT admin of the same school, may provision for a class.
 */
@Service
class LearnerProvisioningService(
    private val classRepository: TeacherClassRepository,
    private val membershipRepository: ClassMembershipRepository,
    private val userRepository: UserRepository,
    private val gradeAuthority: GradeAuthority,
    private val accessPolicy: TeacherAccessPolicy,
    private val passwordEncoder: PasswordEncoder,
    private val clock: Clock,
) {

    @Transactional
    fun provision(actor: UserEntity, classIdRaw: String, request: ProvisionLearnerRequest): ProvisionedLearnerPayload {
        val clazz = manageableClass(actor, classIdRaw)
        return provisionInto(actor, clazz, request).first
    }

    /**
     * Bulk provisioning is row-resilient: a learner that cannot be created is
     * reported in errors instead of failing the whole paste, so a 40-name list
     * with one bad row still lands the other 39.
     */
    @Transactional
    fun provisionBulk(
        actor: UserEntity,
        classIdRaw: String,
        request: BulkProvisionLearnersRequest,
    ): BulkProvisionLearnersResult {
        val clazz = manageableClass(actor, classIdRaw)
        val learners = mutableListOf<ProvisionedLearnerPayload>()
        val errors = mutableListOf<ProvisionLearnerError>()
        var created = 0
        var existing = 0
        request.learners.forEachIndexed { index, learner ->
            try {
                val (payload, wasCreated) = provisionInto(actor, clazz, learner)
                learners += payload
                if (wasCreated) created++ else existing++
            } catch (failure: ApiException) {
                errors += ProvisionLearnerError(index, learner.name, failure.message ?: "could not provision learner")
            }
        }
        return BulkProvisionLearnersResult(created = created, existing = existing, learners = learners, errors = errors)
    }

    /**
     * Takes a learner off the class and out of the active grade lists. The row and
     * every mark it owns are kept, so a report can still be produced later.
     */
    @Transactional
    fun deactivate(actor: UserEntity, classIdRaw: String, studentIdRaw: String) {
        val clazz = manageableClass(actor, classIdRaw)
        val student = learner(parseUuid(studentIdRaw, "studentId"))
        requireSameSchool(student, clazz.schoolId)
        student.provisionedClassId = null
        student.isActive = false
        userRepository.save(student)
    }

    /**
     * Upgrades a roster-only record to a real account so the learner can use the
     * app. The record is kept, so all historical marks and reports stay attached.
     * When no password is supplied the server generates a one-time one.
     */
    @Transactional
    fun enableAppAccess(actor: UserEntity, studentIdRaw: String, request: EnableAppAccessRequest): EnableAppAccessResult {
        val student = learner(parseUuid(studentIdRaw, "studentId"))
        requireManagesLearner(actor, student)
        val phone = request.phoneNumber.trim()
        if (student.accountKind != AccountKind.ROSTER_ONLY) {
            // RO-09: a queued write replayed after the server had already applied it must
            // acknowledge instead of failing. The same phone is the proof this is the same
            // upgrade; a different phone is a genuine second request and stays an error.
            if (student.accountKind == AccountKind.FULL && student.phoneNumber == phone) {
                ensureMembership(student)
                return EnableAppAccessResult(
                    userId = student.id.toString(),
                    phoneNumber = phone,
                    accountKind = AccountKind.FULL.name,
                    temporaryPassword = null,
                )
            }
            throw invalidArgument("This learner already has app access")
        }
        if (userRepository.existsByPhoneNumber(phone)) {
            throw conflict("An account with this phone number already exists")
        }
        val requested = request.password?.takeIf { it.isNotBlank() }
        val password = requested ?: generatePassword()
        student.phoneNumber = phone
        // Being provisioned is not verification: the new number starts unverified.
        student.phoneVerifiedAt = null
        student.passwordHash = passwordEncoder.encode(password)
            ?: throw IllegalStateException("Password encoding failed")
        student.accountKind = AccountKind.FULL
        student.isActive = true
        student.isVerified = true
        student.verificationStatus = AccountStatus.VERIFIED
        userRepository.save(student)
        // Upgrading a provisioned learner to a real account joins them to the class
        // they were provisioned into. Roster-only rows deliberately have no
        // membership; once they can sign in, attendance/homework/CBC must see them.
        ensureMembership(student)
        return EnableAppAccessResult(
            userId = student.id.toString(),
            phoneNumber = phone,
            accountKind = AccountKind.FULL.name,
            temporaryPassword = if (requested == null) password else null,
        )
    }

    // ------------------------------------------------------------ internals

    /** Add the upgraded learner to their provisioned class exactly once. */
    private fun ensureMembership(student: UserEntity) {
        val classId = student.provisionedClassId ?: return
        if (membershipRepository.findByClassIdAndStudentId(classId, student.id) == null) {
            membershipRepository.save(ClassMembershipEntity().apply {
                this.classId = classId
                studentId = student.id
                joinedAt = clock.instant()
            })
        }
    }

    private fun provisionInto(
        actor: UserEntity,
        clazz: TeacherClassEntity,
        request: ProvisionLearnerRequest,
    ): Pair<ProvisionedLearnerPayload, Boolean> {
        val name = request.name.trim()
        if (name.isEmpty()) throw invalidArgument("name is required")
        val schoolId = clazz.schoolId
            ?: throw ApiException(ApiErrorCode.FORBIDDEN, "A class must belong to a school to provision learners")
        val suppliedAdmission = request.admissionNumber?.trim()?.takeIf { it.isNotEmpty() }
        val clientId = request.clientId?.trim()?.takeIf { it.isNotEmpty() }

        // RO-09: a queued offline write replays with its client id. The id is the
        // strongest identity the request has (the server minted the admission number),
        // so it is checked before the online-path name/admission heuristics.
        if (clientId != null) {
            val existing = userRepository.findByProvisioningClientId(clientId)
            if (existing != null) {
                if (existing.role != Role.STUDENT) throw conflict("That identity belongs to a non-student account")
                requireSameSchool(existing, schoolId)
                if (existing.provisionedClassId != null && existing.provisionedClassId != clazz.id) {
                    throw conflict("This provisioning request already belongs to another class")
                }
                requireSameClass(existing, clazz.id)
                return toPayload(existing, clazz, created = false) to false
            }
        }

        // Idempotency: an explicit admission number matches globally; otherwise an
        // identical name already provisioned into this class is the same learner.
        val matched = if (suppliedAdmission != null) {
            userRepository.findByStudentAdmissionNumber(suppliedAdmission)?.also { requireSameSchool(it, schoolId) }
        } else {
            inClassByName(clazz, name)
        }

        val guardianName = request.guardianName?.trim()?.takeIf { it.isNotEmpty() }
        val guardianPhone = request.guardianPhone?.trim()?.takeIf { it.isNotEmpty() }

        val student: UserEntity
        val created: Boolean
        if (matched != null) {
            if (matched.role != Role.STUDENT) throw conflict("That identity belongs to a non-student account")
            // An admission number is globally unique. Reusing one in another class
            // must never move the learner: seeding the same number twice used to
            // reassign provisioned_class_id, so learners drifted between teachers.
            requireSameClass(matched, clazz.id)
            student = matched
            created = false
            guardianName?.let { student.guardianName = it }
            guardianPhone?.let { student.guardianPhone = it }
            if (student.gradeLevel.isNullOrBlank()) student.gradeLevel = clazz.gradeLevel
            userRepository.save(student)
        } else {
            student = UserEntity().apply {
                this.name = name
                phoneNumber = null
                passwordHash = ""
                role = Role.STUDENT
                this.schoolId = schoolId
                gradeLevel = clazz.gradeLevel
                studentAdmissionNumber = suppliedAdmission ?: generateAdmissionNumber()
                accountKind = AccountKind.ROSTER_ONLY
                provisioningClientId = clientId
                provisionedBy = actor.id
                provisionedAt = clock.instant()
                this.guardianName = guardianName
                this.guardianPhone = guardianPhone
                isActive = true
                isVerified = true
                verificationStatus = AccountStatus.VERIFIED
            }
            userRepository.save(student)
            created = true
        }

        // Attach the replay key to a learner matched by name/admission too, so a later
        // queued replay of this same request converges instead of creating a second row.
        if (clientId != null) {
            if (student.provisioningClientId == null) {
                student.provisioningClientId = clientId
            } else if (student.provisioningClientId != clientId) {
                throw conflict("This learner was already provisioned under a different request id")
            }
        }

        // Deliberately not a class membership: membership is what feeds attendance,
        // gradebook, homework, CBC analytics and messaging, and a provisioned learner
        // must stay out of all of them. The class link exists only so traditional
        // per-class reports can tag the learner.
        student.provisionedClassId = clazz.id
        userRepository.save(student)
        return toPayload(student, clazz, created) to created
    }

    private fun toPayload(student: UserEntity, clazz: TeacherClassEntity, created: Boolean) = ProvisionedLearnerPayload(
        id = student.id.toString(),
        name = student.name,
        admissionNumber = student.studentAdmissionNumber,
        grade = clazz.gradeLevel,
        classId = clazz.id.toString(),
        accountKind = student.accountKind.name,
        guardianName = student.guardianName,
        guardianPhone = student.guardianPhone,
        created = created,
    )

    /** Management list: the provisioned (roster-only) learners of one class. */
    @Transactional(readOnly = true)
    fun learners(actor: UserEntity, classIdRaw: String): List<ProvisionedLearnerPayload> {
        val clazz = readableClass(actor, classIdRaw)
        return userRepository.findAllByProvisionedClassIdOrderByNameAsc(clazz.id)
            .filter { it.accountKind == AccountKind.ROSTER_ONLY }
            .map { toPayload(it, clazz, created = false) }
    }

    private fun inClassByName(clazz: TeacherClassEntity, name: String): UserEntity? =
        userRepository.findAllByProvisionedClassIdOrderByNameAsc(clazz.id).firstOrNull {
            it.role == Role.STUDENT && it.accountKind == AccountKind.ROSTER_ONLY && it.name.equals(name, ignoreCase = true)
        }

    private fun manageableClass(actor: UserEntity, classIdRaw: String): TeacherClassEntity {
        val clazz = classRepository.findById(parseUuid(classIdRaw, "classId")).orElse(null)
            ?: throw notFound("Class not found")
        if (actor.role == Role.ADMIN) return clazz
        // The school ICT admin credits learners across every class (CBC project
        // creation), exactly like the class roster read.
        if (actor.subRole == com.afrithecus.brainbox.api.identity.model.SubRole.ICT_ADMIN &&
            actor.schoolId != null && clazz.schoolId == actor.schoolId
        ) {
            return clazz
        }
        val owns = clazz.teacherUserId == actor.id
        val coordinates = gradeAuthority.overseesGrade(actor, clazz.gradeLevel) &&
            gradeAuthority.isInSchool(actor, clazz.schoolId)
        if (!owns && !coordinates) throw ApiException(ApiErrorCode.FORBIDDEN, "Not your class")
        return clazz
    }

    /** Read-only list access: management plus a normal teacher's assigned subject class. */
    private fun readableClass(actor: UserEntity, classIdRaw: String): TeacherClassEntity {
        val clazz = classRepository.findById(parseUuid(classIdRaw, "classId")).orElse(null)
            ?: throw notFound("Class not found")
        if (actor.role == Role.ADMIN) return clazz
        if (actor.subRole == com.afrithecus.brainbox.api.identity.model.SubRole.ICT_ADMIN &&
            actor.schoolId != null && clazz.schoolId == actor.schoolId
        ) {
            return clazz
        }
        if (clazz.teacherUserId == actor.id) return clazz
        if (gradeAuthority.overseesGrade(actor, clazz.gradeLevel) && gradeAuthority.isInSchool(actor, clazz.schoolId)) {
            return clazz
        }
        if (accessPolicy.canAuthor(actor.id, clazz.id)) return clazz
        throw ApiException(ApiErrorCode.FORBIDDEN, "Not your class")
    }

    private fun requireManagesLearner(actor: UserEntity, student: UserEntity) {
        if (actor.role == Role.ADMIN) return
        val ownsTheClass = student.provisionedClassId?.let { classRepository.findById(it).orElse(null) }
            ?.teacherUserId == actor.id ||
            membershipRepository.findAllByStudentId(student.id).any { membership ->
                classRepository.findById(membership.classId).orElse(null)?.teacherUserId == actor.id
            }
        val coordinates = gradeAuthority.canReachLearner(actor, student)
        if (!ownsTheClass && !coordinates) throw ApiException(ApiErrorCode.FORBIDDEN, "Not your learner")
    }

    private fun requireSameSchool(student: UserEntity, schoolId: UUID?) {
        if (schoolId != null && student.schoolId != null && student.schoolId != schoolId) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Learner is not in your school")
        }
    }

    /**
     * A learner may belong to exactly one class. An idempotent replay that targets
     * the same class is fine; a second class reusing the admission number is a
     * conflict, never a transfer. Silently re-linking the row used to move seeded
     * learners from one teacher's roster to another (and corrupt both reports).
     */
    private fun requireSameClass(student: UserEntity, classId: UUID) {
        val linked = student.provisionedClassId
        if (linked != null && linked != classId) {
            throw conflict("This learner already belongs to another class")
        }
        val elsewhere = membershipRepository.findAllByStudentId(student.id).any { it.classId != classId }
        if (elsewhere) throw conflict("This learner already belongs to another class")
    }

    private fun learner(id: UUID): UserEntity {
        val student = userRepository.findById(id).orElse(null) ?: throw notFound("Learner not found")
        if (student.role != Role.STUDENT) throw invalidArgument("Not a learner")
        return student
    }

    private fun parseUuid(raw: String, field: String): UUID =
        runCatching { UUID.fromString(raw) }.getOrNull() ?: throw invalidArgument(field + " is not a valid identifier")

    /** Globally unique, server-issued so two classes never collide on a blank entry. */
    private fun generateAdmissionNumber(): String {
        val epoch = clock.millis() / 1000
        repeat(MAX_ADMISSION_ATTEMPTS) {
            val candidate = "BB-" + epoch + "-" + "%04d".format(random.nextInt(10000))
            if (userRepository.findByStudentAdmissionNumber(candidate) == null) return candidate
        }
        throw ApiException(ApiErrorCode.CONFLICT, "Could not allocate an admission number, retry")
    }

    private fun generatePassword(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789"
        return (1..TEMP_PASSWORD_LENGTH).map { alphabet[random.nextInt(alphabet.length)] }.joinToString("")
    }

    private companion object {
        const val MAX_ADMISSION_ATTEMPTS = 20
        const val TEMP_PASSWORD_LENGTH = 10
        val random = SecureRandom()
    }
}
