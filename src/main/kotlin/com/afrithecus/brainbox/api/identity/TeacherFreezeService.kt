package com.afrithecus.brainbox.api.identity

import com.afrithecus.brainbox.api.classes.TeacherAccessPolicy
import com.afrithecus.brainbox.api.identity.model.AccountStatus
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubRole
import com.afrithecus.brainbox.api.identity.repository.TeacherAssignmentStateRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.notification.NotificationService
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.temporal.ChronoUnit

/**
 * No-class freeze (plan §10). A teacher with neither an owned class nor a subject assignment
 * gets reminders at 3 days and 1 day, then is frozen at the 7-day deadline. The scheduler never
 * unfreezes; only the school ICT admin can do that from the Frozen Teachers tab.
 */
@Service
class TeacherFreezeService(
    private val states: TeacherAssignmentStateRepository,
    private val users: UserRepository,
    private val access: TeacherAccessPolicy,
    private val notificationService: NotificationService,
    private val auditLogService: AuditLogService,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(initialDelay = 600_000, fixedDelay = 21_600_000)
    fun scheduledRun() {
        runCatching { run() }
            .onFailure { log.warn("teacher no-class freeze job failed", it) }
    }

    @Transactional
    fun run(): Int {
        val now = clock.instant()
        var frozen = 0
        states.findAllByClassDeadlineAtBefore(now.plus(3, ChronoUnit.DAYS)).forEach { state ->
            val teacher = users.findById(state.teacherId).orElse(null) ?: return@forEach
            if (teacher.role != Role.TEACHER || teacher.subRole == SubRole.ICT_ADMIN) return@forEach
            if (access.hasAnyClass(teacher.id)) {
                state.classDeadlineAt = null
                state.reminder3dSentAt = null
                state.reminder1dSentAt = null
                state.updatedAt = now
                states.save(state)
                return@forEach
            }
            if (state.frozenForNoClass) return@forEach

            val deadline = state.classDeadlineAt ?: return@forEach
            if (state.reminder3dSentAt == null && !deadline.isAfter(now.plus(3, ChronoUnit.DAYS))) {
                notificationService.notifyUser(
                    teacher.id,
                    "Class assignment reminder",
                    "You have 3 days to add at least one class you teach. Otherwise your account will be frozen.",
                    actionRoute = "teacher-my-classes",
                    actionLabel = "Open My Classes",
                )
                state.reminder3dSentAt = now
            }
            if (state.reminder1dSentAt == null && !deadline.isAfter(now.plus(1, ChronoUnit.DAYS))) {
                notificationService.notifyUser(
                    teacher.id,
                    "Final class assignment reminder",
                    "You have 1 day to add at least one class you teach or your account will be frozen.",
                    actionRoute = "teacher-my-classes",
                    actionLabel = "Open My Classes",
                )
                state.reminder1dSentAt = now
            }
            if (!deadline.isAfter(now)) {
                teacher.verificationStatus = AccountStatus.FROZEN
                teacher.isActive = false
                users.saveAndFlush(teacher)
                state.frozenForNoClass = true
                state.frozenAt = now
                state.frozenReason = "No class configured"
                notificationService.notifyUser(
                    teacher.id,
                    "Account frozen",
                    "Your account was frozen because no class was configured. Ask your ICT admin to restore it from the Frozen Teachers tab.",
                    actionRoute = "teacher-my-classes",
                    actionLabel = "Open My Classes",
                )
                val schoolId = teacher.schoolId
                if (schoolId != null) {
                    users.findAllBySchoolIdAndSubRoleAndIsActiveTrue(schoolId, SubRole.ICT_ADMIN).forEach { admin ->
                        notificationService.notifyUser(
                            admin.id,
                            "A teacher was frozen",
                            teacher.name + " was frozen for having no class assignment. Open Frozen Teachers to review.",
                            actionRoute = "admin-users",
                            actionLabel = "Frozen Teachers",
                        )
                    }
                    auditLogService.record(schoolId, null, "Froze teacher " + teacher.name + " for no class assignment")
                }
                frozen += 1
            }
            state.updatedAt = now
            states.save(state)
        }
        return frozen
    }
}
