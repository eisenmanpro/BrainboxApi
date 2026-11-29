package com.afrithecus.brainbox.api.identity.web

import jakarta.validation.constraints.NotBlank

/**
 * Admin role change (plan §7). `role` accepts NORMAL (or TEACHER), CTEACHER and
 * GRADE_COORDINATOR. `ownedClassId` is required when promoting from NORMAL to CTEACHER and
 * when the teacher does not already own the class; `gradeLevel` is required for a coordinator.
 */
data class ChangeTeacherRoleRequest(
    @field:NotBlank
    val role: String,
    val ownedClassId: String? = null,
    val gradeLevel: String? = null,
    val reason: String? = null,
)

/** Compact result after a role transition. */
data class TeacherRoleChangePayload(
    val teacherId: String,
    val name: String,
    val email: String? = null,
    val role: String,
    val ownedClassId: String? = null,
    val ownedClassName: String? = null,
    val coordinatorGrade: String? = null,
    val teachingClassCount: Int = 0,
    val classDeadlineAt: Long? = null,
    val frozenForNoClass: Boolean = false,
)

/** Frozen Teachers tab row. */
data class FrozenTeacherPayload(
    val teacherId: String,
    val name: String,
    val email: String? = null,
    val roleBeforeFreeze: String,
    val frozenAt: Long? = null,
    val frozenReason: String? = null,
    val ownedClassName: String? = null,
    val teachingClassCount: Int = 0,
    val lastClassDeadlineAt: Long? = null,
    val reactivationCount: Int = 0,
)

data class UnfreezeTeacherRequest(
    @field:NotBlank
    val reason: String,
)

