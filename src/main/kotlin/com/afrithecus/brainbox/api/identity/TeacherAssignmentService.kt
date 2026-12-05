package com.afrithecus.brainbox.api.identity

import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.entity.TeacherClassSubjectEntity
import com.afrithecus.brainbox.api.classes.entity.TeacherAssignmentSource
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassSubjectRepository
import com.afrithecus.brainbox.api.common.error.conflict
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.identity.entity.TeacherAssignmentStateEntity
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.AccountStatus
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubRole
import com.afrithecus.brainbox.api.identity.repository.TeacherAssignmentStateRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.identity.web.AvailableClassPayload
import com.afrithecus.brainbox.api.identity.web.CreateTeachingAssignmentRequest
import com.afrithecus.brainbox.api.identity.web.OwnedClassPayload
import com.afrithecus.brainbox.api.identity.web.TeacherClassesPayload
import com.afrithecus.brainbox.api.identity.web.TeachingAssignmentPayload
import com.afrithecus.brainbox.api.identity.web.UpdateTeachingAssignmentRequest
import com.afrithecus.brainbox.api.notification.NotificationService
import com.afrithecus.brainbox.api.traditional.TraditionalCurriculum
import com.afrithecus.brainbox.api.traditional.repository.TraditionalSubjectConfigRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Subject-teaching assignments (plan §7). Owning a class does not mean teaching every subject:
 * the owner records the subjects they actually teach in it, and those rows feed exam analytics
 * exactly like any other teaching assignment.
 *
 * Admin calls are school-scoped. Teacher calls act on the current user only. Removing the last
 * class starts the 7-day no-class clock; adding one clears it and lifts a no-class freeze.
 */
@Service
class TeacherAssignmentService(
    private val users: UserRepository,
    private val classes: TeacherClassRepository,
    private val memberships: ClassMembershipRepository,
    private val assignments: TeacherClassSubjectRepository,
    private val subjectConfigs: TraditionalSubjectConfigRepository,
    private val states: TeacherAssignmentStateRepository,
    private val access: AdminSchoolAccess,
    private val auditLogService: AuditLogService,
    private val notificationService: NotificationService,
    private val clock: Clock,
) {

    // ---------------------------------------------------------------- admin

    @Transactional(readOnly = true)
    fun adminList(current: CurrentUser, schoolIdRaw: String, teacherIdRaw: String): List<TeachingAssignmentPayload> {
        val schoolId = parseUuid(schoolIdRaw, "schoolId")
        access.require(current, schoolId)
        return listFor(requireTeacher(schoolId, teacherIdRaw))
    }

    @Transactional
    fun adminCreate(current: CurrentUser, schoolIdRaw: String, teacherIdRaw: String, request: CreateTeachingAssignmentRequest): List<TeachingAssignmentPayload> {
        val schoolId = parseUuid(schoolIdRaw, "schoolId")
        val actor = access.require(current, schoolId)
        val teacher = requireTeacher(schoolId, teacherIdRaw)
        replace(teacher, parseUuid(request.classId, "classId"), request.subjectCodes, TeacherAssignmentSource.ICT_ADMIN, actor)
        return listFor(teacher)
    }

    @Transactional
    fun adminUpdate(current: CurrentUser, schoolIdRaw: String, teacherIdRaw: String, classIdRaw: String, request: UpdateTeachingAssignmentRequest): List<TeachingAssignmentPayload> {
        val schoolId = parseUuid(schoolIdRaw, "schoolId")
        val actor = access.require(current, schoolId)
        val teacher = requireTeacher(schoolId, teacherIdRaw)
        replace(teacher, parseUuid(classIdRaw, "classId"), request.subjectCodes, TeacherAssignmentSource.ICT_ADMIN, actor)
        return listFor(teacher)
    }

    @Transactional
    fun adminDelete(current: CurrentUser, schoolIdRaw: String, teacherIdRaw: String, classIdRaw: String) {
        val schoolId = parseUuid(schoolIdRaw, "schoolId")
        val actor = access.require(current, schoolId)
        val teacher = requireTeacher(schoolId, teacherIdRaw)
        remove(teacher, parseUuid(classIdRaw, "classId"), actor)
    }

    // ---------------------------------------------------------------- teacher self-service

    @Transactional(readOnly = true)
    fun myClasses(current: CurrentUser): TeacherClassesPayload {
        val teacher = requireSelf(current)
        val owned = ownedClass(teacher.id)
        val rows = assignments.findAllByTeacherIdOrderByCreatedAtAsc(teacher.id)
        val state = states.findById(teacher.id).orElse(null)
        val used = rows.map { it.classId }.toSet() + listOfNotNull(owned?.id)
        val available = teacher.schoolId?.let { sid ->
            classes.findAllBySchoolIdAndIsActiveTrueOrderByNameAsc(sid)
                .filter { it.id !in used }
                .map { AvailableClassPayload(it.id.toString(), it.name, it.gradeLevel) }
        } ?: emptyList()
        return TeacherClassesPayload(
            role = roleLabel(teacher),
            ownedClass = owned?.let {
                OwnedClassPayload(
                    classId = it.id.toString(),
                    className = it.name,
                    gradeLevel = it.gradeLevel,
                    studentCount = memberships.countByClassId(it.id),
                    subjectCodes = rows.filter { row -> row.classId == it.id }.map { row -> row.subjectCode },
                    subjectNames = rows.filter { row -> row.classId == it.id }.map { row -> subjectName(it, row.subjectCode) },
                )
            },
            teachingAssignments = group(rows.filter { owned == null || it.classId != owned.id }),
            availableClasses = available,
            classDeadlineAt = state?.classDeadlineAt?.toEpochMilli(),
            frozenForNoClass = state?.frozenForNoClass == true,
        )
    }

    @Transactional
    fun selfCreate(current: CurrentUser, request: CreateTeachingAssignmentRequest): TeacherClassesPayload {
        val teacher = requireSelf(current)
        replace(teacher, parseUuid(request.classId, "classId"), request.subjectCodes, TeacherAssignmentSource.TEACHER, teacher)
        return myClasses(current)
    }

    @Transactional
    fun selfUpdate(current: CurrentUser, classIdRaw: String, request: UpdateTeachingAssignmentRequest): TeacherClassesPayload {
        val teacher = requireSelf(current)
        replace(teacher, parseUuid(classIdRaw, "classId"), request.subjectCodes, TeacherAssignmentSource.TEACHER, teacher)
        return myClasses(current)
    }

    @Transactional
    fun selfDelete(current: CurrentUser, classIdRaw: String) {
        val teacher = requireSelf(current)
        remove(teacher, parseUuid(classIdRaw, "classId"), teacher)
    }

    // ---------------------------------------------------------------- internals

    private fun replace(teacher: UserEntity, classId: UUID, subjectCodesRaw: List<String>, source: String, actor: UserEntity) {
        val clazz = classFor(teacher, classId)
        val codes = validateSubjects(clazz, subjectCodesRaw)
        codes.forEach { code ->
            val existing = assignments.findByClassIdAndSubjectCode(clazz.id, code)
            if (existing != null && existing.teacherId != teacher.id) {
                val holder = users.findById(existing.teacherId).orElse(null)?.name ?: "another teacher"
                throw conflict(subjectName(clazz, code) + " in " + clazz.name + " is already taught by " + holder + ".")
            }
        }
        assignments.deleteAllByTeacherIdAndClassId(teacher.id, clazz.id)
        codes.forEach { code ->
            assignments.save(
                TeacherClassSubjectEntity().apply {
                    this.schoolId = clazz.schoolId ?: teacher.schoolId ?: error("Class has no school")
                    this.teacherId = teacher.id
                    this.classId = clazz.id
                    this.subjectCode = code
                    assignedBy = actor.id
                    this.source = source
                },
            )
        }
        assignments.flush()
        refreshState(teacher)
        auditLogService.record(
            teacher.schoolId ?: error("Teacher has no school"),
            actor,
            "Teaching assignment updated: " + teacher.name + " -> " + clazz.name + " (" + codes.joinToString(", ") + ")",
        )
        if (actor.id != teacher.id) {
            notificationService.notifyUser(
                teacher.id,
                "Teaching classes updated",
                "You now teach " + codes.joinToString(", ") { subjectName(clazz, it) } + " in " + clazz.name + ".",
                actionRoute = "teacher-roster",
                actionLabel = "Open My Classes",
            )
        }
    }

    private fun remove(teacher: UserEntity, classId: UUID, actor: UserEntity) {
        val clazz = classFor(teacher, classId)
        val rows = assignments.findAllByTeacherIdAndClassId(teacher.id, clazz.id)
        if (rows.isEmpty()) throw notFound("Teaching assignment not found")
        assignments.deleteAllByTeacherIdAndClassId(teacher.id, clazz.id)
        assignments.flush()
        refreshState(teacher)
        auditLogService.record(
            teacher.schoolId ?: error("Teacher has no school"),
            actor,
            "Teaching assignment removed: " + teacher.name + " -/-> " + clazz.name,
        )
        if (actor.id != teacher.id) {
            notificationService.notifyUser(
                teacher.id,
                "Teaching class removed",
                "You no longer teach in " + clazz.name + ".",
                actionRoute = "teacher-roster",
                actionLabel = "Open My Classes",
            )
        }
    }

    /** Replaces the state row so a subject class lifts the no-class freeze and clears the clock. */
    private fun refreshState(teacher: UserEntity) {
        val owns = ownedClass(teacher.id) != null
        val teaches = assignments.findAllByTeacherIdOrderByCreatedAtAsc(teacher.id).isNotEmpty()
        val state = states.findById(teacher.id).orElse(null)
            ?: TeacherAssignmentStateEntity().apply { teacherId = teacher.id }
        state.classDeadlineAt = if (!owns && !teaches) clock.instant().plus(7, ChronoUnit.DAYS) else null
        state.updatedAt = clock.instant()
        if (state.frozenForNoClass && (owns || teaches)) {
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
                actionRoute = "teacher-roster",
                actionLabel = "Open My Classes",
            )
        }
        states.saveAndFlush(state)
    }

    private fun validateSubjects(clazz: TeacherClassEntity, raw: List<String>): List<String> {
        val allowed = subjectCodesFor(clazz)
        val nameToCode = allowed.associateWith { code -> subjectName(clazz, code) }
            .plus(allowed.associateWith { code -> code })
        val normalizedNames = nameToCode.entries.associate { (code, name) -> normaliseSubject(name) to code }
            .plus(nameToCode.entries.associate { (code, name) -> normaliseSubject(code) to code })
        // The shared dropdown catalogue still sends display names. Accept either a code
        // or a name and store the canonical code so analytics keep matching.
        val codes = raw.map { value ->
            val trimmed = value.trim()
            if (trimmed in allowed) trimmed
            else normalizedNames[normaliseSubject(trimmed)] ?: trimmed
        }.filter { it.isNotEmpty() }.distinct()
        if (codes.isEmpty()) throw invalidArgument("Choose at least one subject.")
        val invalid = codes.filter { it !in allowed }
        if (invalid.isNotEmpty()) {
            throw invalidArgument("Unknown subject for " + clazz.gradeLevel + ": " + invalid.joinToString(", "))
        }
        return codes
    }

    private fun normaliseSubject(value: String): String =
        value.lowercase().replace("&", "and").filter { it.isLetterOrDigit() }

    private fun subjectCodesFor(clazz: TeacherClassEntity): Set<String> {
        val schoolId = clazz.schoolId
        val configured = if (schoolId != null) {
            subjectConfigs.findAllBySchoolIdAndGradeLevelOrderByOrderIndexAsc(schoolId, clazz.gradeLevel)
        } else {
            subjectConfigs.findAllByGradeLevelOrderByOrderIndexAsc(clazz.gradeLevel)
        }
        if (configured.isNotEmpty()) return configured.map { it.subjectId }.toSet()
        return TraditionalCurriculum.subjectsFor(clazz.gradeLevel).map { it.subjectId }.toSet()
    }

    private fun subjectName(clazz: TeacherClassEntity, code: String): String {
        val schoolId = clazz.schoolId
        val configured = if (schoolId != null) subjectConfigs.findAllBySchoolIdAndGradeLevelOrderByOrderIndexAsc(schoolId, clazz.gradeLevel) else emptyList()
        return configured.firstOrNull { it.subjectId == code }?.name
            ?: TraditionalCurriculum.subjectsFor(clazz.gradeLevel).firstOrNull { it.subjectId == code }?.name
            ?: code
    }

    private fun listFor(teacher: UserEntity): List<TeachingAssignmentPayload> =
        group(assignments.findAllByTeacherIdOrderByCreatedAtAsc(teacher.id))

    private fun group(rows: List<TeacherClassSubjectEntity>): List<TeachingAssignmentPayload> {
        if (rows.isEmpty()) return emptyList()
        val classIds = rows.map { it.classId }.distinct()
        val byId = classes.findAllById(classIds).associateBy { it.id }
        val actors = users.findAllById(rows.mapNotNull { it.assignedBy }.distinct()).associateBy { it.id }
        return rows.groupBy { it.classId }
            .mapNotNull { (classId, list) ->
                val clazz = byId[classId] ?: return@mapNotNull null
                TeachingAssignmentPayload(
                    classId = clazz.id.toString(),
                    className = clazz.name,
                    gradeLevel = clazz.gradeLevel,
                    subjectCodes = list.map { it.subjectCode }.sorted(),
                    subjectNames = list.map { it.subjectCode }.sorted().map { code -> subjectName(clazz, code) },
                    source = list.first().source,
                    assignedByName = list.firstNotNullOfOrNull { it.assignedBy?.let { id -> actors[id]?.name } },
                )
            }
            .sortedWith(compareBy({ it.gradeLevel }, { it.className }))
    }

    private fun requireTeacher(schoolId: UUID, teacherIdRaw: String): UserEntity {
        val teacher = users.findById(parseUuid(teacherIdRaw, "teacherId")).orElse(null)
            ?: throw notFound("Teacher not found")
        if (teacher.schoolId != schoolId || teacher.role != Role.TEACHER) throw notFound("Teacher not found")
        if (teacher.subRole == SubRole.ICT_ADMIN) throw invalidArgument("An ICT admin is not a class or subject teacher.")
        return teacher
    }

    private fun requireSelf(current: CurrentUser): UserEntity {
        val teacher = users.findById(current.userId).orElse(null) ?: throw notFound("Teacher not found")
        if (teacher.role != Role.TEACHER || teacher.subRole == SubRole.ICT_ADMIN) {
            throw invalidArgument("Only teachers have class assignments.")
        }
        return teacher
    }

    private fun classFor(teacher: UserEntity, classId: UUID): TeacherClassEntity {
        val clazz = classes.findById(classId).orElse(null) ?: throw notFound("Class not found")
        if (clazz.schoolId != teacher.schoolId || !clazz.isActive) throw notFound("Class not found")
        return clazz
    }

    private fun ownedClass(teacherId: UUID): TeacherClassEntity? =
        classes.findAllByTeacherUserIdAndIsActiveTrueOrderByNameAsc(teacherId).firstOrNull()

    private fun roleLabel(teacher: UserEntity): String =
        when (teacher.subRole) {
            SubRole.GRADE_COORDINATOR -> "GRADE_COORDINATOR"
            SubRole.CTEACHER -> "CTEACHER"
            else -> "NORMAL"
        }

    private fun parseUuid(raw: String?, field: String): UUID =
        runCatching { UUID.fromString(raw) }.getOrNull() ?: throw invalidArgument(field + " is not a valid identifier")
}
