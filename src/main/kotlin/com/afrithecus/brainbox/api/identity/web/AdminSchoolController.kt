package com.afrithecus.brainbox.api.identity.web

import com.afrithecus.brainbox.api.identity.AdminSchoolService
import com.afrithecus.brainbox.api.identity.TeacherAssignmentService
import com.afrithecus.brainbox.api.identity.TeacherRoleService
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * ICT-admin school management reads/writes (docs/ongoing/api_admin_changes.md).
 * The school is a resource id; access is derived from the token inside the
 * service (platform ADMIN any school, ICT_ADMIN only their own).
 */
@RestController
@RequestMapping("/admin/schools")
@PreAuthorize("hasAnyRole('ADMIN','ICT_ADMIN')")
class AdminSchoolController(
    private val service: AdminSchoolService,
    private val teacherRoleService: TeacherRoleService,
    private val teacherAssignmentService: TeacherAssignmentService,
) {

    @GetMapping("/{schoolId}/analytics")
    fun analytics(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
    ): SchoolAnalyticsPayload = service.analytics(current, schoolId)

    @GetMapping("/{schoolId}/grades")
    fun grades(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
    ): List<GradeConfigSummaryPayload> = service.grades(current, schoolId)

    /** Teachers the ICT admin may assign as a grade coordinator (active, approved class teachers). */
    @GetMapping("/{schoolId}/coordinator-candidates")
    fun coordinatorCandidates(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
    ): List<CoordinatorCandidatePayload> = service.coordinatorCandidates(current, schoolId)

    /**
     * Assigns the grade's single coordinator (or removes it when teacherId is null/missing).
     * Replacing a holder demotes them back to class teacher; their class stays theirs.
     */
    @PutMapping("/{schoolId}/grades/{gradeLevel}/coordinator")
    fun assignCoordinator(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
        @PathVariable gradeLevel: String,
        @RequestBody(required = false) request: CoordinatorAssignmentPayload?,
    ): GradeConfigSummaryPayload = service.assignCoordinator(current, schoolId, gradeLevel, request)

    @GetMapping("/{schoolId}/approvals")
    fun approvals(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
    ): List<UserApprovalRequestPayload> = service.approvals(current, schoolId)

    @GetMapping("/{schoolId}/pending-teachers")
    fun pendingTeachers(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
    ): List<PendingTeacherPayload> = service.pendingTeachers(current, schoolId)

    @GetMapping("/{schoolId}/rejected-teachers")
    fun rejectedTeachers(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
    ): List<PendingTeacherPayload> = service.rejectedTeachers(current, schoolId)

    @GetMapping("/{schoolId}/managed-teachers")
    fun managedTeachers(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
    ): List<ManagedTeacherPayload> = service.managedTeachers(current, schoolId)

    /**
     * Promote/demote a teacher. NORMAL releases the owned class; CTEACHER keeps it; the
     * coordinator step keeps it and demotes the previous holder. Credentials are never changed.
     */
    @PutMapping("/{schoolId}/teachers/{teacherId}/role")
    fun changeTeacherRole(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
        @PathVariable teacherId: String,
        @RequestBody request: ChangeTeacherRoleRequest,
    ): TeacherRoleChangePayload = teacherRoleService.changeRole(current, schoolId, teacherId, request)

    @GetMapping("/{schoolId}/teachers/frozen")
    fun frozenTeachers(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
    ): List<FrozenTeacherPayload> = teacherRoleService.frozenTeachers(current, schoolId)

    @PostMapping("/{schoolId}/teachers/{teacherId}/unfreeze")
    fun unfreezeTeacher(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
        @PathVariable teacherId: String,
        @RequestBody request: UnfreezeTeacherRequest,
    ): TeacherRoleChangePayload = teacherRoleService.unfreeze(current, schoolId, teacherId, request)

    @GetMapping("/{schoolId}/teachers/{teacherId}/teaching-assignments")
    fun teachingAssignments(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
        @PathVariable teacherId: String,
    ): List<TeachingAssignmentPayload> = teacherAssignmentService.adminList(current, schoolId, teacherId)

    @PostMapping("/{schoolId}/teachers/{teacherId}/teaching-assignments")
    fun addTeachingAssignment(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
        @PathVariable teacherId: String,
        @RequestBody request: CreateTeachingAssignmentRequest,
    ): List<TeachingAssignmentPayload> = teacherAssignmentService.adminCreate(current, schoolId, teacherId, request)

    @PutMapping("/{schoolId}/teachers/{teacherId}/teaching-assignments/{classId}")
    fun updateTeachingAssignment(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
        @PathVariable teacherId: String,
        @PathVariable classId: String,
        @RequestBody request: UpdateTeachingAssignmentRequest,
    ): List<TeachingAssignmentPayload> = teacherAssignmentService.adminUpdate(current, schoolId, teacherId, classId, request)

    @DeleteMapping("/{schoolId}/teachers/{teacherId}/teaching-assignments/{classId}")
    fun deleteTeachingAssignment(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
        @PathVariable teacherId: String,
        @PathVariable classId: String,
    ) {
        teacherAssignmentService.adminDelete(current, schoolId, teacherId, classId)
    }

    /**
     * The school's learners for the admin audience picker (announcement targeting):
     * filterable by grade, class and a name/phone search. Roster-only learners are excluded
     * because they cannot receive anything.
     */
    @GetMapping("/{schoolId}/students")
    fun students(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
        @RequestParam(required = false) gradeLevel: String?,
        @RequestParam(required = false) classId: String?,
        @RequestParam(required = false) q: String?,
    ): List<AdminStudentPayload> = service.students(current, schoolId, gradeLevel, classId, q)

    @GetMapping("/{schoolId}/attendance/overview")
    fun attendanceOverview(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
        @RequestParam(required = false) grade: String?,
        @RequestParam(required = false) classId: String?,
        @RequestParam(required = false) month: String?,
    ): SchoolAttendanceOverviewPayload = service.attendanceOverview(current, schoolId, grade, classId, month)

    @GetMapping("/{schoolId}/classes/{classId}/attendance/register")
    fun classAttendanceRegister(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
        @PathVariable classId: String,
        @RequestParam date: Long,
    ) = service.classAttendanceRegister(current, schoolId, classId, date)

    @GetMapping("/{schoolId}/classes/{classId}/attendance/analytics")
    fun classAttendanceAnalytics(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
        @PathVariable classId: String,
        @RequestParam startDate: Long,
        @RequestParam endDate: Long,
    ) = service.classAttendanceAnalytics(current, schoolId, classId, startDate, endDate)

    @GetMapping("/{schoolId}/classes/{classId}/attendance/performance")
    fun classAttendancePerformance(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
        @PathVariable classId: String,
        @RequestParam startDate: Long,
        @RequestParam endDate: Long,
    ) = service.classAttendancePerformance(current, schoolId, classId, startDate, endDate)

    @GetMapping("/{schoolId}/classes/{classId}/attendance/students/{studentId}")
    fun studentAttendanceDetail(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
        @PathVariable classId: String,
        @PathVariable studentId: String,
        @RequestParam(required = false) month: String?,
    ): AttendanceStudentDetailPayload =
        service.studentAttendanceDetail(current, schoolId, classId, studentId, month)

    @GetMapping("/{schoolId}/system-settings")
    fun systemSettings(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
    ): SystemSettingsPayload = service.systemSettings(current, schoolId)

    @PutMapping("/{schoolId}/system-settings")
    fun updateSystemSettings(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
        @RequestBody request: SystemSettingsPayload,
    ): SystemSettingsPayload = service.updateSystemSettings(current, schoolId, request)

    @GetMapping("/{schoolId}/audit-logs")
    fun auditLogs(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
        @RequestParam(required = false) limit: Int?,
        @RequestParam(required = false) before: Long?,
    ): List<AuditLogEntryPayload> = service.auditLogs(current, schoolId, limit, before)

    @PostMapping("/{schoolId}/backup")
    fun backup(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
    ): BackupResultPayload = service.backup(current, schoolId)

    @GetMapping("/{schoolId}/backups")
    fun backups(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
    ): List<BackupSummaryPayload> = service.backups(current, schoolId)

    /** Streams a stored backup as a JSON attachment (admin-authenticated). */
    @GetMapping("/{schoolId}/backups/{backupId}/download")
    fun downloadBackup(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable schoolId: String,
        @PathVariable backupId: String,
    ): ResponseEntity<ByteArray> {
        val file = service.downloadBackup(current, schoolId, backupId)
        return ResponseEntity.ok()
            .header(HttpHeaders.CONTENT_TYPE, "application/json")
            .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=" + file.fileName)
            .body(file.bytes)
    }
}
