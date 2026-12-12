package com.afrithecus.brainbox.api.identity.web

/** Admin/coordinator payloads (docs/ongoing/api_admin_changes.md). */
data class ClassRankingPayload(
    val classId: String,
    val className: String,
    val average: Double,
    val rank: Int,
    val totalStudents: Int = 0,
    val trend: Double? = null,
)

data class SubjectSchoolPerformancePayload(
    val subject: String,
    val schoolMean: Double,
    val topScore: Int,
    val lowestScore: Int,
    val passRate: Double,
    val studentCount: Int,
)

data class TeacherPerformancePayload(
    val teacherId: String,
    val teacherName: String,
    val average: Double,
    val subjects: List<String> = emptyList(),
    val classesCount: Int = 0,
    val studentsCount: Int = 0,
)

data class SchoolAnalyticsPayload(
    val schoolId: String,
    val schoolName: String,
    val term: String,
    val year: Int,
    val overallPerformance: Double,
    val previousOverallPerformance: Double? = null,
    val classRankings: List<ClassRankingPayload> = emptyList(),
    val subjectPerformance: List<SubjectSchoolPerformancePayload> = emptyList(),
    val teacherPerformance: List<TeacherPerformancePayload> = emptyList(),
    val totalStudents: Int = 0,
    val totalTeachers: Int = 0,
    val totalClasses: Int = 0,
    val gradeDistribution: Map<String, Int> = emptyMap(),
    val generatedAt: Long,
)

data class GradeConfigSummaryPayload(
    val configId: String,
    val gradeLevel: String,
    val displayName: String,
    val classTeacherName: String? = null,
    val coordinatorName: String? = null,
    /** The account currently assigned as the grade coordinator, when there is one. */
    val coordinatorId: String? = null,
    val active: Boolean = true,
)

/** A teacher the ICT admin may assign as a grade coordinator (admin School Config). */
data class CoordinatorCandidatePayload(
    val userId: String,
    val name: String,
    val phoneNumber: String? = null,
    /** The grade they already coordinate; null for a plain class teacher. */
    val gradeLevel: String? = null,
    /** The class they lead, when they lead one. */
    val classTeacherOf: String? = null,
    /** Every grade they currently teach (owned class or approved grades taught). */
    val gradeLevels: List<String> = emptyList(),
    /** Subjects the teacher is approved to teach; a normal teacher qualifies through these. */
    val subjects: List<String> = emptyList(),
    /** True when they own at least one class in the school. */
    val isClassTeacher: Boolean = false,
    val subRole: String? = null,
)

/**
 * The body of a coordinator assignment. A null or missing [teacherId] removes the grade's
 * coordinator; a present id assigns (or replaces) them.
 */
data class CoordinatorAssignmentPayload(
    val teacherId: String? = null,
)

data class UserApprovalRequestPayload(
    val userId: String,
    val name: String,
    val phoneNumber: String,
    val schoolName: String,
    val requestedRole: String,
    val status: String,
    /** Lets the admin see whether the account's phone already passed the OTP check. */
    val phoneVerified: Boolean = false,
)

data class SystemSettingsPayload(
    val schoolId: String,
    val maintenanceMode: Boolean = false,
    val registrationOpen: Boolean = true,
    /** Learner grade/stream transitions: the coordinator's operational switch (already stored). */
    val transitionsEnabled: Boolean = true,
    /** N4: may the school's administrators sign in? Open by default. */
    val adminSignInOpen: Boolean = true,
    /** N4: the pinned first administrator of the school, when known. */
    val adminOwnerId: String? = null,
    /** N4: true only for that first administrator; nobody else may turn the restriction off. */
    val isAdminOwner: Boolean = false,
)

data class AuditLogEntryPayload(
    val logId: String,
    val actorName: String,
    val action: String,
    val timestamp: Long,
)

data class ClassAttendanceSummaryPayload(
    val classId: String,
    val className: String,
    val grade: Int,
    val attendanceRate: Double,
    val totalStudents: Int,
    val chronicAbsentees: Int,
)

data class SchoolAttendanceOverviewPayload(
    val schoolId: String,
    val overallAttendanceRate: Double,
    val chronicAbsenteeCount: Int,
    val classes: List<ClassAttendanceSummaryPayload> = emptyList(),
    val from: Long = 0,
    val to: Long = 0,
)

data class AttendanceStudentDayPayload(
    val date: Long,
    val status: String,
    val notes: String? = null,
    val recordedBy: String? = null,
    val recordedByName: String? = null,
)

data class AttendanceStudentDetailPayload(
    val studentId: String,
    val studentName: String,
    val classId: String,
    val className: String,
    val month: String,
    val present: Int = 0,
    val late: Int = 0,
    val absent: Int = 0,
    val absentWithPermission: Int = 0,
    val lateWithPermission: Int = 0,
    val excused: Int = 0,
    val days: List<AttendanceStudentDayPayload> = emptyList(),
)

data class BackupResultPayload(
    val success: Boolean,
    val message: String,
    val backupId: String,
    val createdAt: Long,
    val sizeBytes: Long,
    val fileName: String,
    val sha256: String,
)

data class BackupSummaryPayload(
    val backupId: String,
    val fileName: String,
    val sizeBytes: Long,
    val sha256: String? = null,
    val status: String = "READY",
    val createdAt: Long,
)

/** A backup artifact streamed back to the admin (service -> controller). */
data class BackupDownload(val fileName: String, val bytes: ByteArray)
