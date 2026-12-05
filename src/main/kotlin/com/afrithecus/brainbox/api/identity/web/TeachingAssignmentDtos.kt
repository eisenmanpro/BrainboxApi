package com.afrithecus.brainbox.api.identity.web

import jakarta.validation.constraints.NotEmpty

/** A class + the subjects one teacher teaches in it (never the class they own). */
data class TeachingAssignmentPayload(
    val classId: String,
    val className: String,
    val gradeLevel: String,
    val subjectCodes: List<String>,
    val subjectNames: List<String> = emptyList(),
    val source: String,
    val assignedByName: String? = null,
)

data class CreateTeachingAssignmentRequest(
    @field:NotEmpty
    val classId: String,
    @field:NotEmpty
    val subjectCodes: List<String>,
)

data class UpdateTeachingAssignmentRequest(
    @field:NotEmpty
    val subjectCodes: List<String>,
)

/** Teacher-facing My Classes payload. */
data class TeacherClassesPayload(
    val role: String,
    val ownedClass: OwnedClassPayload? = null,
    val teachingAssignments: List<TeachingAssignmentPayload> = emptyList(),
    val availableClasses: List<AvailableClassPayload> = emptyList(),
    val classDeadlineAt: Long? = null,
    val frozenForNoClass: Boolean = false,
)

/** A class the teacher may add as a subject-teaching class. */
data class AvailableClassPayload(
    val classId: String,
    val className: String,
    val gradeLevel: String,
)

data class OwnedClassPayload(
    val classId: String,
    val className: String,
    val gradeLevel: String,
    val studentCount: Long = 0,
    /** Subjects the owner actually teaches in this class; ownership alone is not all subjects. */
    val subjectCodes: List<String> = emptyList(),
    val subjectNames: List<String> = emptyList(),
)
