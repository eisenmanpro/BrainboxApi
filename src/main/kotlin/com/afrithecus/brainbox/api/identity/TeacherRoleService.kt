package com.afrithecus.brainbox.api.identity

import com.afrithecus.brainbox.api.classes.ClassLearnerCountService
import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.entity.TeacherClassSubjectEntity
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassSubjectRepository
import com.afrithecus.brainbox.api.common.domain.GradeNormalizer
import com.afrithecus.brainbox.api.common.error.conflict
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.identity.entity.TeacherAssignmentStateEntity
import com.afrithecus.brainbox.api.identity.entity.TeacherRoleEventEntity
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.AccountStatus
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubRole
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.TeacherAssignmentStateRepository
import com.afrithecus.brainbox.api.identity.repository.TeacherRoleEventRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.identity.web.ChangeTeacherRoleRequest
import com.afrithecus.brainbox.api.identity.web.FrozenTeacherPayload
import com.afrithecus.brainbox.api.identity.web.TeacherRoleChangePayload
import com.afrithecus.brainbox.api.identity.web.UnfreezeTeacherRequest
import com.afrithecus.brainbox.api.notification.NotificationService
import com.afrithecus.brainbox.api.traditional.model.TraditionalExamStatus
import com.afrithecus.brainbox.api.traditional.repository.TraditionalCaptureLockRepository
import com.afrithecus.brainbox.api.traditional.repository.TraditionalExamRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Admin role/class lifecycle (plan §3, §7).
 *
 * Role changes mutate the same users row; credentials are never touched. The class
 * relationship is ownership only (`teacher_classes.teacher_user_id`); subject teaching lives in
 * `teacher_class_subjects` and is untouched by a role change.
 *
 * Transitions:
 *  - NORMAL -> CTEACHER: assign exactly one owned class.
 *  - NORMAL/CTEACHER -> GRADE_COORDINATOR: must own a class in the grade; the previous
 *    coordinator is demoted to CTEACHER and keeps their class.
 *  - GRADE_COORDINATOR -> CTEACHER: keeps the class, loses the grade.
 *  - CTEACHER/GRADE_COORDINATOR -> NORMAL: releases the class; teaching assignments stay.
 *    With no class or assignment left, the 7-day clock starts.
 */
@Service
class TeacherRoleService(
    private val users: UserRepository,
    private val schools: SchoolRepository,
    private val classes: TeacherClassRepository,
    private val teachingAssignments: TeacherClassSubjectRepository,
    private val assignmentStates: TeacherAssignmentStateRepository,
    private val roleEvents: TeacherRoleEventRepository,
    private val captureLocks: TraditionalCaptureLockRepository,
    private val traditionalExams: TraditionalExamRepository,
    private val access: AdminSchoolAccess,
    private val auditLogService: AuditLogService,
    private val notificationService: NotificationService,
    private val spaceTransfers: RoleChangeTransferService,
    private val teacherCodes: TeacherCodeService,
    private val enrollment: LearnerEnrollmentService,
    private val learnerCounts: ClassLearnerCountService,
    private val clock: Clock,
) {

    @Transactional
    fun changeRole(current: CurrentUser, schoolIdRaw: String, teacherIdRaw: String, request: ChangeTeacherRoleRequest): TeacherRoleChangePayload {
        val schoolId = parseUuid(schoolIdRaw, "schoolId")
        val actor = access.require(current, schoolId)
        schools.findByIdForUpdate(schoolId) ?: throw notFound("School not found")
        val teacher = users.findByIdForUpdate(parseUuid(teacherIdRaw, "teacherId"))
            ?: throw notFound("Teacher not found")
        if (teacher.schoolId != schoolId || teacher.role != Role.TEACHER) throw notFound("Teacher not found")
        if (teacher.id == actor.id) throw conflict("You cannot change your own role.")
        if (teacher.subRole == SubRole.ICT_ADMIN) throw conflict("An ICT admin account cannot be a class teacher or coordinator.")

        val target = normalizeTarget(request.role)
        val before = currentRole(teacher)
        val ownedClasses = classes.findAllByTeacherUserIdAndIsActiveTrueOrderByNameAsc(teacher.id)
        if (ownedClasses.size > 1) {
            throw conflict("This teacher owns more than one class. Release the extra class before changing roles.")
        }
        val beforeClass = ownedClasses.firstOrNull()
        val isConfigured = if (target == RoleTarget.NORMAL) beforeClass == null else beforeClass != null
        if (before == target && isConfigured && (request.ownedClassId == null || request.ownedClassId == beforeClass?.id?.toString())) {
            if (target == RoleTarget.NORMAL) teacherCodes.deactivate(teacher.id) else teacherCodes.ensureActiveCode(teacher.id)
            return payload(teacher)
        }

        val requestedClass = request.ownedClassId?.takeIf { it.isNotBlank() }?.let { classFor(schoolId, it) }
        val willRelease = target == RoleTarget.NORMAL || (requestedClass != null && requestedClass.id != beforeClass?.id)
        if (willRelease && hasActiveCapture(teacher.id)) {
            throw conflict("This teacher is mid-way through a paper-exam capture session. Finalize or release that session before changing their class.")
        }
        var replacedCoordinator: UserEntity? = null

        val assignedClass = when (target) {
            RoleTarget.NORMAL -> null
            RoleTarget.CTEACHER -> {
                val clazz = requestedClass ?: beforeClass
                    ?: throw invalidArgument("Choose the class this teacher will own.")
                assignOwnership(schoolId, teacher, clazz, beforeClass)
                clazz
            }
            RoleTarget.GRADE_COORDINATOR -> {
                val grade = canonicalGrade(schoolId, request.gradeLevel ?: requestedClass?.gradeLevel ?: beforeClass?.gradeLevel)
                val clazz = requestedClass ?: beforeClass
                    ?: throw invalidArgument("A coordinator must own a class in the grade they coordinate.")
                if (!sameGrade(clazz.gradeLevel, grade)) {
                    throw invalidArgument("The coordinator's class must be in " + grade + ".")
                }
                // One coordinator per grade: the current holder steps down to CTEACHER and keeps
                // their own class. The school row lock above serialises concurrent assignments.
                activeCoordinators(schoolId)
                    .firstOrNull { it.id != teacher.id && sameGrade(it.gradeLevel, grade) }
                    ?.let { holder -> replacedCoordinator = holder; demoteCoordinatorHolder(schoolId, actor, holder, grade, "Replaced by " + teacher.name) }
                if (teacher.subRole == SubRole.GRADE_COORDINATOR && !sameGrade(teacher.gradeLevel, grade)) {
                    throw conflict("This teacher already coordinates " + teacher.gradeLevel + ". Remove that assignment first.")
                }
                assignOwnership(schoolId, teacher, clazz, beforeClass)
                clazz
            }
        }

        if (target == RoleTarget.NORMAL) {
            // A class may not be left without its class teacher while learners still sit in it.
            // The admin must reassign the class first; empty classes may be released.
            if (beforeClass != null && learnerCounts.count(beforeClass.id) > 0) {
                throw conflict("This class still has learners. Reassign it to another teacher before removing the class teacher.")
            }
            releaseAllClasses(teacher.id)
            beforeClass?.let { spaceTransfers.classOwnerChanged(schoolId, it.id, teacher.id, null) }
            teacher.subRole = null
            teacher.gradeLevel = null
        } else if (target == RoleTarget.CTEACHER) {
            teacher.subRole = SubRole.CTEACHER
            teacher.gradeLevel = assignedClass?.gradeLevel
        } else {
            teacher.subRole = SubRole.GRADE_COORDINATOR
            teacher.gradeLevel = assignedClass?.gradeLevel
        }
        users.saveAndFlush(teacher)

        if (target == RoleTarget.NORMAL) {
            teacherCodes.deactivate(teacher.id)
            beforeClass?.let { enrollment.syncClassOwner(it.id, null) }
        } else {
            teacherCodes.ensureActiveCode(teacher.id)
            assignedClass?.let { enrollment.syncClassOwner(it.id, teacher.id) }
        }

        val state = stateFor(teacher.id)
        state.lastRoleChangeAt = clock.instant()
        state.lastRoleChangedBy = actor.id
        refreshClassClock(teacher, state)
        clearFreezeWhenConfigured(teacher, state)
        assignmentStates.saveAndFlush(state)

        roleEvents.save(
            TeacherRoleEventEntity().apply {
                this.schoolId = schoolId
                this.teacherId = teacher.id
                this.actorId = actor.id
                fromRole = before.name
                toRole = target.name
                fromOwnedClass = beforeClass?.id
                toOwnedClass = assignedClass?.id
                coordinatorGrade = if (target == RoleTarget.GRADE_COORDINATOR) teacher.gradeLevel else null
                reason = request.reason?.trim()?.takeIf { it.isNotEmpty() }
            },
        )
        auditLogService.record(
            schoolId,
            actor,
            "Changed role for " + teacher.name + ": " + before.name + " -> " + target.name +
                assignedClass?.let { " (class " + it.name + ")" }.orEmpty(),
        )
        notifyRoleChange(teacher, before, target, beforeClass, assignedClass, state)
        if (target == RoleTarget.GRADE_COORDINATOR) {
            spaceTransfers.coordinatorChanged(
                schoolId,
                teacher.gradeLevel,
                replacedCoordinator?.id,
                teacher.id,
            )
        }
        return payload(teacher)
    }

    // ---------------------------------------------------------------- frozen teachers

    @Transactional(readOnly = true)
    fun frozenTeachers(current: CurrentUser, schoolIdRaw: String): List<FrozenTeacherPayload> {
        val schoolId = parseUuid(schoolIdRaw, "schoolId")
        access.require(current, schoolId)
        return assignmentStates.findAllByFrozenForNoClassTrue()
            .mapNotNull { state -> users.findById(state.teacherId).orElse(null)?.let { it to state } }
            .filter { (teacher, _) -> teacher.schoolId == schoolId && teacher.role == Role.TEACHER }
            .sortedBy { (teacher, _) -> teacher.name.lowercase() }
            .map { (teacher, state) ->
                FrozenTeacherPayload(
                    teacherId = teacher.id.toString(),
                    name = teacher.name,
                    email = teacher.email,
                    roleBeforeFreeze = currentRole(teacher).name,
                    frozenAt = state.frozenAt?.toEpochMilli(),
                    frozenReason = state.frozenReason,
                    ownedClassName = ownedClass(teacher.id)?.name,
                    teachingClassCount = teachingAssignments.findAllByTeacherIdOrderByCreatedAtAsc(teacher.id).map { it.classId }.distinct().size,
                    lastClassDeadlineAt = state.classDeadlineAt?.toEpochMilli(),
                    reactivationCount = state.reactivationCount,
                )
            }
    }

    /** The only path that removes a no-class freeze (plan §10). */
    @Transactional
    fun unfreeze(current: CurrentUser, schoolIdRaw: String, teacherIdRaw: String, request: UnfreezeTeacherRequest): TeacherRoleChangePayload {
        val schoolId = parseUuid(schoolIdRaw, "schoolId")
        val actor = access.require(current, schoolId)
        val teacher = users.findByIdForUpdate(parseUuid(teacherIdRaw, "teacherId"))
            ?: throw notFound("Teacher not found")
        if (teacher.schoolId != schoolId || teacher.role != Role.TEACHER) throw notFound("Teacher not found")
        val state = assignmentStates.findById(teacher.id).orElse(null)
        if (state == null || !state.frozenForNoClass) throw conflict("This teacher is not frozen for a missing class.")
        val configured = ownedClass(teacher.id) != null ||
            teachingAssignments.findAllByTeacherIdOrderByCreatedAtAsc(teacher.id).isNotEmpty()
        state.frozenForNoClass = false
        state.frozenAt = null
        state.frozenReason = null
        state.reactivationCount += 1
        state.classDeadlineAt = if (configured) null else clock.instant().plus(7, ChronoUnit.DAYS)
        state.updatedAt = clock.instant()
        teacher.verificationStatus = AccountStatus.VERIFIED
        teacher.isActive = true
        users.saveAndFlush(teacher)
        assignmentStates.saveAndFlush(state)
        auditLogService.record(schoolId, actor, "Unfroze teacher " + teacher.name + ": " + request.reason.trim())
        notificationService.notifyUser(
            teacher.id,
            "Account active again",
            if (configured) "Your account is active again." else
                "Your account is active again. Add at least one class you teach within 7 days or it will be frozen again.",
            actionRoute = "teacher-my-classes",
            actionLabel = "Open My Classes",
        )
        return payload(teacher)
    }

    private fun assignOwnership(schoolId: UUID, teacher: UserEntity, clazz: TeacherClassEntity, currentOwned: TeacherClassEntity?) {
        if (clazz.schoolId != schoolId) throw notFound("Class not found")
        if (!clazz.isActive) throw conflict("That class is inactive.")
        val ownerId = clazz.teacherUserId
        if (ownerId != null && ownerId != teacher.id) {
            val owner = users.findById(ownerId).orElse(null)
            throw conflict("That class is already led by " + (owner?.name ?: "another teacher") + ". Reassign it first.")
        }
        if (currentOwned != null && currentOwned.id != clazz.id) {
            if (learnerCounts.count(currentOwned.id) > 0) {
                throw conflict("The teacher's current class still has learners. Reassign that class before moving them.")
            }
            currentOwned.teacherUserId = null
            classes.saveAndFlush(currentOwned)
            spaceTransfers.classOwnerChanged(schoolId, currentOwned.id, teacher.id, null)
            enrollment.syncClassOwner(currentOwned.id, null)
        }
        val previousOwner = clazz.teacherUserId
        clazz.teacherUserId = teacher.id
        classes.saveAndFlush(clazz)
        spaceTransfers.classOwnerChanged(schoolId, clazz.id, previousOwner, teacher.id)
    }

    private fun releaseAllClasses(teacherId: UUID) {
        classes.findAllByTeacherUserIdAndIsActiveTrueOrderByNameAsc(teacherId).forEach {
            it.teacherUserId = null
            classes.save(it)
        }
        classes.flush()
    }

    /**
     * A capture lock on a finalized/published exam is history, not a live session. Only a lock
     * whose exam is still PENDING/IN_PROGRESS/CONFIRMED/PRE_FINAL blocks a role change.
     */
    private fun hasActiveCapture(teacherId: UUID): Boolean {
        val locks = captureLocks.findAllByTeacherIdAndArchivedFalse(teacherId)
        if (locks.isEmpty()) return false
        val exams = traditionalExams.findAllById(locks.map { it.examId }).associateBy { it.id }
        return locks.any { lock ->
            val status = exams[lock.examId]?.status
            status != null && status != TraditionalExamStatus.FINALIZED && status != TraditionalExamStatus.PUBLISHED
        }
    }

    private fun demoteCoordinatorHolder(schoolId: UUID, actor: UserEntity, holder: UserEntity, grade: String, reason: String) {
        val heldClass = ownedClass(holder.id)
        val demotedTo = if (heldClass != null) SubRole.CTEACHER else null
        holder.subRole = demotedTo
        holder.gradeLevel = heldClass?.gradeLevel
        users.saveAndFlush(holder)
        if (heldClass == null) teacherCodes.deactivate(holder.id)
        val state = stateFor(holder.id)
        state.lastRoleChangeAt = clock.instant()
        state.lastRoleChangedBy = actor.id
        refreshClassClock(holder, state)
        assignmentStates.saveAndFlush(state)
        roleEvents.save(
            TeacherRoleEventEntity().apply {
                this.schoolId = schoolId
                this.teacherId = holder.id
                this.actorId = actor.id
                fromRole = "GRADE_COORDINATOR"
                toRole = if (demotedTo == SubRole.CTEACHER) "CTEACHER" else "NORMAL"
                fromOwnedClass = heldClass?.id
                toOwnedClass = heldClass?.id
                coordinatorGrade = grade
                this.reason = reason
            },
        )
        auditLogService.record(schoolId, actor, "Removed coordinator for " + grade + ": " + holder.name)
        notificationService.notifyUser(
            holder.id,
            "Coordinator role updated",
            if (heldClass != null) {
                "You are no longer the " + grade + " coordinator. Your class " + heldClass.name +
                    " stays yours as class teacher."
            } else {
                "You are no longer the " + grade + " coordinator. Choose at least one class you teach within 7 days or your account will be frozen."
            },
            actionRoute = "profile",
            actionLabel = "View profile",
        )
    }

    /** Starts/clears the 7-day clock from the actual ownership + teaching-assignment state. */
    private fun refreshClassClock(teacher: UserEntity, state: TeacherAssignmentStateEntity) {
        val owns = ownedClass(teacher.id) != null
        val teaches = teachingAssignments.findAllByTeacherIdOrderByCreatedAtAsc(teacher.id).isNotEmpty()
        state.classDeadlineAt = if (!owns && !teaches) {
            clock.instant().plus(7, ChronoUnit.DAYS)
        } else {
            null
        }
        state.updatedAt = clock.instant()
    }

    /** An admin assignment is enough to lift a no-class freeze (plan §10). */
    private fun clearFreezeWhenConfigured(teacher: UserEntity, state: TeacherAssignmentStateEntity) {
        if (!state.frozenForNoClass) return
        if (ownedClass(teacher.id) == null && teachingAssignments.findAllByTeacherIdOrderByCreatedAtAsc(teacher.id).isEmpty()) return
        state.frozenForNoClass = false
        state.frozenAt = null
        state.frozenReason = null
        state.reactivationCount += 1
        teacher.verificationStatus = AccountStatus.VERIFIED
        teacher.isActive = true
        users.saveAndFlush(teacher)
        notificationService.notifyUser(
            teacher.id,
            "Account active again",
            "Your class assignment is configured and your account is active.",
            actionRoute = "profile",
            actionLabel = "View profile",
        )
    }

    private fun notifyRoleChange(
        teacher: UserEntity,
        before: RoleTarget,
        target: RoleTarget,
        beforeClass: TeacherClassEntity?,
        afterClass: TeacherClassEntity?,
        state: TeacherAssignmentStateEntity,
    ) {
        val classLine = when {
            target == RoleTarget.NORMAL && beforeClass != null -> "Your class " + beforeClass.name + " was released."
            target != RoleTarget.NORMAL && afterClass != null -> "Your class " + afterClass.name + " is yours."
            else -> ""
        }
        val grace = state.classDeadlineAt?.let { " Choose at least one class you teach within 7 days or your account will be frozen." }.orEmpty()
        notificationService.notifyUser(
            teacher.id,
            "Role updated",
            "Your role changed from " + before.name + " to " + target.name + ". " + classLine + grace,
            actionRoute = "profile",
            actionLabel = "View profile",
        )
    }

    private fun payload(teacher: UserEntity): TeacherRoleChangePayload {
        val owned = ownedClass(teacher.id)
        val teaching = teachingAssignments.findAllByTeacherIdOrderByCreatedAtAsc(teacher.id)
        val state = assignmentStates.findById(teacher.id).orElse(null)
        return TeacherRoleChangePayload(
            teacherId = teacher.id.toString(),
            name = teacher.name,
            email = teacher.email,
            role = currentRole(teacher).name,
            ownedClassId = owned?.id?.toString(),
            ownedClassName = owned?.name,
            coordinatorGrade = if (teacher.subRole == SubRole.GRADE_COORDINATOR) teacher.gradeLevel else null,
            teachingClassCount = teaching.map { it.classId }.distinct().size,
            classDeadlineAt = state?.classDeadlineAt?.toEpochMilli(),
            frozenForNoClass = state?.frozenForNoClass == true,
        )
    }

    private fun stateFor(teacherId: UUID): TeacherAssignmentStateEntity =
        assignmentStates.findById(teacherId).orElse(null)
            ?: TeacherAssignmentStateEntity().apply { this.teacherId = teacherId }

    private fun ownedClass(teacherId: UUID): TeacherClassEntity? =
        classes.findAllByTeacherUserIdAndIsActiveTrueOrderByNameAsc(teacherId).firstOrNull()

    private fun classFor(schoolId: UUID, classIdRaw: String): TeacherClassEntity {
        val clazz = classes.findById(parseUuid(classIdRaw, "ownedClassId")).orElse(null)
            ?: throw notFound("Class not found")
        if (clazz.schoolId != schoolId) throw notFound("Class not found")
        return clazz
    }

    private fun activeCoordinators(schoolId: UUID): List<UserEntity> =
        users.findAllBySchoolIdAndSubRoleAndIsActiveTrue(schoolId, SubRole.GRADE_COORDINATOR)

    private fun canonicalGrade(schoolId: UUID, raw: String?): String {
        val wanted = raw?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw invalidArgument("Choose the grade this teacher coordinates.")
        return classes.findAllBySchoolIdAndIsActiveTrueOrderByNameAsc(schoolId)
            .firstOrNull { sameGrade(it.gradeLevel, wanted) }
            ?.gradeLevel
            ?: throw notFound("Grade not found")
    }

    private fun normalizeTarget(raw: String): RoleTarget =
        when (raw.trim().uppercase()) {
            "NORMAL", "TEACHER" -> RoleTarget.NORMAL
            "CTEACHER", "CLASS_TEACHER" -> RoleTarget.CTEACHER
            "GRADE_COORDINATOR", "COORDINATOR" -> RoleTarget.GRADE_COORDINATOR
            else -> throw invalidArgument("Unknown teacher role: " + raw)
        }

    private fun currentRole(user: UserEntity): RoleTarget =
        when (user.subRole) {
            SubRole.GRADE_COORDINATOR -> RoleTarget.GRADE_COORDINATOR
            SubRole.CTEACHER -> RoleTarget.CTEACHER
            else -> RoleTarget.NORMAL
        }

    private fun sameGrade(a: String?, b: String?): Boolean =
        GradeNormalizer.sameGrade(a, b) || (a != null && b != null && a.trim().equals(b.trim(), ignoreCase = true))

    private fun parseUuid(raw: String?, field: String): UUID =
        runCatching { UUID.fromString(raw) }.getOrNull() ?: throw invalidArgument(field + " is not a valid identifier")

    enum class RoleTarget { NORMAL, CTEACHER, GRADE_COORDINATOR }
}
