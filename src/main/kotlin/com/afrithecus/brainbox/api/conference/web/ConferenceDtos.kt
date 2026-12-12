package com.afrithecus.brainbox.api.conference.web

/**
 * Conference payloads. A single superset covers the teacher (TeacherConferenceSlot /
 * TeacherConferenceBooking) and parent (ConferenceSlot / ConferenceBooking) models;
 * Gson ignores the fields each side does not use.
 */

data class ConferenceSlotPayload(
    val id: String,
    val teacherId: String = "",
    val teacherName: String = "",
    val title: String = "",
    val date: Long = 0,
    val startTime: String = "",
    val endTime: String = "",
    val time: String = "",
    val durationMinutes: Int = 30,
    val duration: Int = 30,
    val maxBookings: Int = 1,
    val meetLink: String? = null,
    val isVirtual: Boolean = true,
    val location: String? = null,
    val isRecurring: Boolean = false,
    val recurrenceRule: String? = null,
    val status: String = "OPEN",
    val cancellationReason: String? = null,
    val audienceTarget: String = "WHOLE_SCHOOL",
    val audienceGradeLevel: String? = null,
    val audienceClassId: String? = null,
    val audienceUserIds: List<String> = emptyList(),
    val createdByRole: String = "TEACHER",
    val linkedLiveClassId: String? = null,
    val createdAt: Long = 0,
    val isBooked: Boolean = false,
)

/** Result of a reminder request so the UI can distinguish sent from throttled. */
data class ConferenceReminderResultPayload(
    val sent: Boolean,
    val reason: String? = null,
    val lastSentAt: Long? = null,
)

data class ConferenceBookingPayload(
    val id: String,
    val slotId: String = "",
    val parentId: String = "",
    val parentName: String = "",
    val childId: String = "",
    val childName: String = "",
    val childGrade: String = "",
    val teacherName: String = "",
    val date: Long = 0,
    val time: String = "",
    val meetLink: String? = null,
    val notes: String? = null,
    val status: String = "PENDING",
    /** When the request was made; drives the confirmation-expiry window. */
    val requestedAt: Long? = null,
    val confirmedAt: Long? = null,
    /**
     * The live class this booking's slot is linked to, resolved from the slot. The
     * analytics history shows a "Live class linked" note for it.
     */
    val linkedLiveClassId: String? = null,
)

/**
 * A persisted message in a slot's meeting discussion (audit 3).
 *
 * `id` is the client id: the same value is echoed back and used as the delete
 * key, so an offline replay upserts instead of duplicating per (slot, id).
 */
data class ConferenceDiscussionPayload(
    val id: String = "",
    val slotId: String = "",
    val authorId: String = "",
    val authorName: String = "",
    val authorRole: String = "",
    val body: String = "",
    val createdAt: Long = 0,
)
