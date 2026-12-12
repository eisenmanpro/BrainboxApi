package com.afrithecus.brainbox.api.conference

import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.common.error.conflict
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.conference.entity.ConferenceBookingEntity
import com.afrithecus.brainbox.api.conference.entity.ConferenceDiscussionEntity
import com.afrithecus.brainbox.api.conference.entity.ConferenceSlotEntity
import com.afrithecus.brainbox.api.conference.repository.ConferenceBookingRepository
import com.afrithecus.brainbox.api.conference.repository.ConferenceDiscussionRepository
import com.afrithecus.brainbox.api.conference.repository.ConferenceSlotRepository
import com.afrithecus.brainbox.api.conference.web.ConferenceBookingPayload
import com.afrithecus.brainbox.api.conference.web.ConferenceDiscussionPayload
import com.afrithecus.brainbox.api.conference.web.ConferenceReminderResultPayload
import com.afrithecus.brainbox.api.conference.web.ConferenceSlotPayload
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.notification.NotificationService
import com.afrithecus.brainbox.api.notification.model.NotificationType
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

/**
 * Teacher/parent conferences (doc 04 section 15, docs/ongoing/api_conference_changes.md).
 * Slots and bookings are client-id idempotent because both sides replay offline
 * writes; slot status is recomputed from the confirmed booking count.
 */
@Service
class ConferenceService(
    private val slotRepository: ConferenceSlotRepository,
    private val bookingRepository: ConferenceBookingRepository,
    private val discussionRepository: ConferenceDiscussionRepository,
    private val userRepository: UserRepository,
    private val membershipRepository: ClassMembershipRepository,
    private val classRepository: TeacherClassRepository,
    private val notificationService: NotificationService,
    private val clock: Clock,
    @Value("\${app.school-zone:Africa/Nairobi}") private val schoolZone: String,
    /**
     * Base URL of the conferencing service that hosts a slot's meeting room.
     * A room is derived deterministically from the slot id, so the same link is
     * returned on every call and actually opens a working room (Jitsi Meet by
     * default). Deployments that run their own instance override this.
     */
    @Value("\${app.conference.meet-base-url:https://meet.jit.si}") private val meetBaseUrl: String,
) {

    // ------------------------------------------------------------ teacher

    @Transactional(readOnly = true)
    fun teacherSlots(teacher: UserEntity): List<ConferenceSlotPayload> {
        requireTeacher(teacher)
        return slotRepository.findAllByTeacherIdOrderBySlotDateAsc(teacher.id).map { slotPayload(it) }
    }

    /** Upserts per client id and returns the canonical slot (the client reconciles). */
    @Transactional
    fun createSlot(teacher: UserEntity, request: ConferenceSlotPayload): ConferenceSlotPayload {
        requireTeacher(teacher)
        val rawId = request.id.trim()
        val clientId = rawId.takeIf { it.isNotEmpty() } ?: "slot_" + UUID.randomUUID()
        val existing = slotRepository.findByClientId(clientId)
            ?: rawId.takeIf { isUuid(it) }?.let { slotRepository.findById(UUID.fromString(it)).orElse(null) }
        if (existing != null && existing.teacherId != teacher.id) throw forbidden("Not your slot")
        val entity = existing ?: ConferenceSlotEntity().apply {
            this.clientId = clientId
            teacherId = teacher.id
        }
        applySlot(entity, request, teacher, isNew = existing == null)
        slotRepository.saveAndFlush(entity)
        if (existing == null) {
            if (entity.isRecurring && !entity.recurrenceRule.isNullOrBlank()) expandSeries(entity, clientId)
            // A notification failure must not roll back a valid slot.
            runCatching { notifyAudience(entity, teacher) }
        }
        return slotPayload(entity)
    }

    @Transactional
    fun updateSlot(teacher: UserEntity, request: ConferenceSlotPayload): ConferenceSlotPayload {
        requireTeacher(teacher)
        val entity = resolveSlot(teacher, request.id) ?: throw notFound("Slot not found")
        applySlot(entity, request, teacher, isNew = false)
        slotRepository.saveAndFlush(entity)
        return slotPayload(entity)
    }

    /** Repeat-safe: an unknown slot is treated as already deleted. */
    @Transactional
    fun deleteSlot(teacher: UserEntity, slotIdRaw: String) {
        requireTeacher(teacher)
        val entity = resolveSlot(teacher, slotIdRaw) ?: return
        slotRepository.delete(entity)
    }

    @Transactional(readOnly = true)
    fun bookingsForSlot(teacher: UserEntity, slotIdRaw: String): List<ConferenceBookingPayload> {
        requireTeacher(teacher)
        val slot = requireOwnedSlot(teacher, slotIdRaw)
        // Pending requests surface first so the teacher sees the decision queue.
        val rows = bookingRepository.findAllBySlotIdOrderByCreatedAtAsc(slot.id)
            .sortedWith(compareBy({ if (it.status == "PENDING") 0 else 1 }, { it.createdAt }))
        return bookingPayloads(rows)
    }

    @Transactional
    fun updateBookingStatus(teacher: UserEntity, bookingIdRaw: String, statusRaw: String): ConferenceBookingPayload {
        requireTeacher(teacher)
        val status = statusRaw.trim().uppercase()
        if (status !in DECIDABLE_BOOKING_STATUSES) throw invalidArgument("Unknown booking status: " + statusRaw)
        val booking = resolveBooking(bookingIdRaw) ?: throw notFound("Booking not found")
        val slot = slotRepository.findById(booking.slotId).orElse(null) ?: throw notFound("Slot not found")
        if (slot.teacherId != teacher.id) throw forbidden("Not your booking")
        if (booking.status == status) return bookingPayload(booking)
        booking.status = status
        if (status == "CONFIRMED") {
            booking.confirmedAt = clock.instant()
            booking.confirmedBy = teacher.id
        }
        bookingRepository.saveAndFlush(booking)
        return bookingPayload(booking)
    }

    @Transactional
    fun sendReminder(teacher: UserEntity, bookingIdRaw: String, reminderType: String): ConferenceReminderResultPayload {
        requireTeacher(teacher)
        val booking = resolveBooking(bookingIdRaw) ?: throw notFound("Booking not found")
        val slot = slotRepository.findById(booking.slotId).orElse(null) ?: throw notFound("Slot not found")
        if (slot.teacherId != teacher.id) throw forbidden("Not your booking")
        val method = reminderType.trim().trim('"').uppercase().ifEmpty { "EMAIL" }
        val last = booking.reminderSentAt
        if (last != null && Duration.between(last, clock.instant()).toHours() < REMINDER_WINDOW_HOURS) {
            return ConferenceReminderResultPayload(
                sent = false,
                reason = "A reminder was already sent in the last hour.",
                lastSentAt = last.toEpochMilli(),
            )
        }
        val parent = userRepository.findById(booking.parentId).orElse(null)
        val child = userRepository.findById(booking.childId).orElse(null)
        if (parent == null) {
            return ConferenceReminderResultPayload(sent = false, reason = "The guardian account no longer exists.")
        }
        notificationService.notifyUser(
            userId = parent.id,
            title = "Conference reminder",
            message = "Reminder about your " + (slot.title) + " meeting" +
                (child?.let { " for " + it.name } ?: "") + " on " + slot.startTime + ".",
            type = NotificationType.SYSTEM,
            actionRoute = "conferences",
            actionLabel = "View",
            metadata = mapOf("bookingId" to booking.id.toString(), "method" to method),
        )
        booking.reminderSentAt = clock.instant()
        bookingRepository.saveAndFlush(booking)
        return ConferenceReminderResultPayload(sent = true, lastSentAt = booking.reminderSentAt?.toEpochMilli())
    }

    /**
     * Stable per slot: the room is derived from the slot id and persisted the
     * first time it is requested. Only a virtual, live slot has a room.
     */
    @Transactional
    fun meetLink(teacher: UserEntity, slotIdRaw: String): String {
        requireTeacher(teacher)
        val slot = requireOwnedSlot(teacher, slotIdRaw)
        if (slot.status == "CANCELLED") throw conflict("Cancelled slots have no meeting link")
        if (!slot.isVirtual) throw conflict("In-person slots have no meeting link")
        val existing = slot.meetLink
        if (!existing.isNullOrBlank()) return existing
        val base = meetBaseUrl.trim().ifEmpty { DEFAULT_MEET_BASE_URL }.trimEnd('/')
        if (!base.startsWith("https://")) throw conflict("Meeting service is not configured")
        val link = base + "/BrainBox-" + slot.id.toString().replace("-", "")
        slot.meetLink = link
        slotRepository.saveAndFlush(slot)
        return link
    }

    // ------------------------------------------------------------ discussion

    /** The slot's persisted thread, oldest first. Only the slot owner may read it. */
    @Transactional(readOnly = true)
    fun discussionsForSlot(teacher: UserEntity, slotIdRaw: String): List<ConferenceDiscussionPayload> {
        requireTeacher(teacher)
        val slot = requireOwnedSlot(teacher, slotIdRaw)
        return discussionRepository.findAllBySlotIdOrderByCreatedAtAscIdAsc(slot.id).map { discussionPayload(it) }
    }

    /**
     * Idempotent per (slot, client id); the path slot id is authoritative and a
     * replayed client id returns the stored message instead of duplicating it.
     */
    @Transactional
    fun postDiscussion(
        teacher: UserEntity,
        slotIdRaw: String,
        request: ConferenceDiscussionPayload,
    ): ConferenceDiscussionPayload {
        requireTeacher(teacher)
        val slot = requireOwnedSlot(teacher, slotIdRaw)
        val body = request.body.trim()
        if (body.isEmpty()) throw invalidArgument("Message cannot be empty")
        if (body.length > DISCUSSION_BODY_MAX) {
            throw invalidArgument("Message must be at most " + DISCUSSION_BODY_MAX + " characters")
        }
        val rawId = request.id.trim()
        if (rawId.length > DISCUSSION_ID_MAX) {
            throw invalidArgument("Message id must be at most " + DISCUSSION_ID_MAX + " characters")
        }
        if (rawId.isNotEmpty() && !DISCUSSION_ID_PATTERN.matches(rawId)) {
            throw invalidArgument("Message id may only contain letters, digits, hyphens and underscores")
        }
        val clientId = rawId.ifEmpty { "cd_" + UUID.randomUUID() }
        val existing = discussionRepository.findBySlotIdAndClientId(slot.id, clientId)
        if (existing != null) {
            if (existing.authorId != teacher.id) throw forbidden("Not your message")
            return discussionPayload(existing)
        }
        val entity = ConferenceDiscussionEntity().apply {
            this.clientId = clientId
            this.slotId = slot.id
            authorId = teacher.id
            authorName = teacher.name.take(160)
            authorRole = (teacher.subRole?.name ?: teacher.role.name).take(32)
            this.body = body
        }
        discussionRepository.saveAndFlush(entity)
        return discussionPayload(entity)
    }

    /** Repeat-safe delete inside one owned slot; an absent message is already gone. */
    @Transactional
    fun deleteDiscussion(teacher: UserEntity, slotIdRaw: String, discussionIdRaw: String) {
        requireTeacher(teacher)
        val slot = requireOwnedSlot(teacher, slotIdRaw)
        val entity = resolveDiscussion(slot.id, discussionIdRaw) ?: return
        if (entity.authorId != teacher.id) throw forbidden("Not your message")
        discussionRepository.delete(entity)
    }

    // ------------------------------------------------------------ parent

    @Transactional(readOnly = true)
    fun parentSlots(parent: UserEntity): List<ConferenceSlotPayload> {
        // F9/N6: a learner account is its own guardian context. Legacy PARENT rows
        // still resolve linked children; a STUDENT/PARENT account with no linked
        // children is treated as the learner itself.
        val linked = userRepository.findByParentUserId(parent.id)
        val children = if (linked.isNotEmpty()) linked else listOf(parent)
        val childClassIds = children.flatMap { child ->
            membershipRepository.findAllByStudentId(child.id).map { it.classId }
        }.toSet()
        val schoolTeacherIds = children.mapNotNull { it.schoolId }
            .toSet()
            .flatMap { schoolId ->
                userRepository.findAllBySchoolIdAndIsActiveTrueOrderByNameAsc(schoolId)
                    .filter { it.role == Role.TEACHER }
                    .map { it.id }
            }
            .toSet()
        val teacherIds = schoolTeacherIds.ifEmpty {
            classRepository.findAllById(childClassIds).mapNotNull { it.teacherUserId }.toSet()
        }
        if (teacherIds.isEmpty()) return emptyList()
        return slotRepository.findAllByTeacherIdInOrderBySlotDateAsc(teacherIds)
            .filter { it.status != "CANCELLED" }
            .filter { slot -> children.any { child -> audienceIncludesStudent(slot, child) } }
            .map { slot ->
                val booked = children.any { child ->
                    ACTIVE_BOOKING_STATUSES.any {
                        bookingRepository.findBySlotIdAndChildIdAndStatus(slot.id, child.id, it) != null
                    }
                }
                val start = slotStart(slot)
                // A guardian may browse the booking but the room link opens only when
                // the slot starts. The teacher owner keeps the link for setup.
                val payload = slotPayload(slot, isBooked = booked, recomputeStatus = true)
                if (start.isAfter(clock.instant())) payload.copy(meetLink = null) else payload
            }
    }

    /** Slots this teacher is invited to (audience includes them), excluding their own. */
    @Transactional(readOnly = true)
    fun teacherInvited(teacher: UserEntity): List<ConferenceSlotPayload> {
        requireTeacher(teacher)
        val schoolId = teacher.schoolId ?: return emptyList()
        val schoolTeacherIds = userRepository.findAllBySchoolIdAndIsActiveTrueOrderByNameAsc(schoolId)
            .filter { it.role == Role.TEACHER }
            .map { it.id }
            .toSet()
        return slotRepository.findAllByTeacherIdInOrderBySlotDateAsc(schoolTeacherIds + teacher.id)
            .filter { it.teacherId != teacher.id }
            .filter { it.status != "CANCELLED" && it.status != "COMPLETED" }
            .filter { audienceIncludesTeacher(it, teacher) }
            .map { slotPayload(it, recomputeStatus = true) }
    }

    /** Idempotent per booking id. */
    @Transactional
    fun book(parent: UserEntity, request: ConferenceBookingPayload): ConferenceBookingPayload {
        val slot = resolveSlotRaw(request.slotId) ?: throw notFound("Slot not found")
        if (slot.status == "CANCELLED" || slot.status == "COMPLETED") throw conflict("Slot is not open for booking")
        val child = userRepository.findById(parseUuid(request.childId, "childId")).orElse(null)
            ?: throw notFound("Learner not found")
        // A learner account books for itself; a legacy guardian books for a linked child.
        if (child.id != parent.id && child.parentUserId != parent.id) throw forbidden("Not your child")
        if (!audienceIncludesStudent(slot, child)) {
            throw forbidden("This conference is not open to that learner")
        }
        val rawId = request.id.trim()
        val clientId = rawId.takeIf { it.isNotEmpty() } ?: "b_" + UUID.randomUUID()
        val existing = bookingRepository.findByClientId(clientId)
            ?: rawId.takeIf { isUuid(it) }?.let { bookingRepository.findById(UUID.fromString(it)).orElse(null) }
        if (existing != null && existing.parentId != parent.id) throw forbidden("Not your booking")
        // A replay of an offline write never resets a decided request.
        if (existing != null) return bookingPayload(existing)
        val clash = ACTIVE_BOOKING_STATUSES.firstNotNullOfOrNull {
            bookingRepository.findBySlotIdAndChildIdAndStatus(slot.id, child.id, it)
        }
        if (clash != null) throw conflict("This learner already has this slot booked")
        if (slotIsFull(slot)) throw conflict("Slot is full")
        val entity = ConferenceBookingEntity().apply {
            this.clientId = clientId
            this.slotId = slot.id
            parentId = parent.id
            childId = child.id
            teacherName = slot.teacherName ?: userRepository.findById(slot.teacherId).orElse(null)?.name
            bookingDate = slot.slotDate
            bookingTime = slot.startTime
            meetLink = slot.meetLink
            notes = request.notes?.trim()?.takeIf { it.isNotEmpty() }
            status = "PENDING"
            requestedAt = clock.instant()
        }
        bookingRepository.saveAndFlush(entity)
        notifyTeacher(slot, child, parent)
        return bookingPayload(entity)
    }

    /**
     * Expiry job: a PENDING request lapses 48 h after it was made, or 24 h before
     * the slot starts, whichever is sooner; the soft hold is released.
     */
    @Transactional
    fun expireStaleRequests() {
        val now = clock.instant()
        bookingRepository.findAllByStatusOrderByRequestedAtAsc("PENDING").forEach { booking ->
            val slot = slotRepository.findById(booking.slotId).orElse(null) ?: return@forEach
            val requestDeadline = booking.requestedAt.plus(Duration.ofHours(PENDING_MAX_HOURS))
            val leadDeadline = slotStart(slot).minus(Duration.ofHours(PENDING_LEAD_HOURS))
            val expiresAt = if (leadDeadline.isBefore(requestDeadline)) leadDeadline else requestDeadline
            if (!now.isBefore(expiresAt)) {
                booking.status = "EXPIRED"
                bookingRepository.save(booking)
            }
        }
    }

    /** Repeat-safe cancel; the slot becomes bookable again. */
    @Transactional
    fun cancelBooking(parent: UserEntity, bookingIdRaw: String) {
        val booking = resolveBooking(bookingIdRaw) ?: return
        if (booking.parentId != parent.id) throw forbidden("Not your booking")
        bookingRepository.delete(booking)
    }

    @Transactional(readOnly = true)
    fun parentBookings(parent: UserEntity): List<ConferenceBookingPayload> =
        bookingPayloads(bookingRepository.findAllByParentIdOrderByBookingDateDesc(parent.id))

    // ------------------------------------------------------------ internals

    private fun applySlot(entity: ConferenceSlotEntity, request: ConferenceSlotPayload, teacher: UserEntity, isNew: Boolean = true) {
        val title = request.title.trim()
        if (title.isEmpty()) throw invalidArgument("Slot title is required")
        if (title.length > SLOT_TITLE_MAX) throw invalidArgument("Slot title must be at most " + SLOT_TITLE_MAX + " characters")
        if (request.date <= 0) throw invalidArgument("Slot date is required")
        val start = request.startTime.trim()
        val end = request.endTime.trim()
        if (start.isEmpty() || end.isEmpty()) throw invalidArgument("Slot startTime and endTime are required")
        val startTime = runCatching { LocalTime.parse(start) }.getOrNull()
            ?: throw invalidArgument("Slot startTime must be HH:mm")
        val endTime = runCatching { LocalTime.parse(end) }.getOrNull()
            ?: throw invalidArgument("Slot endTime must be HH:mm")
        if (!endTime.isAfter(startTime)) throw invalidArgument("Slot endTime must be after startTime")
        val minutes = Duration.between(startTime, endTime).toMinutes().toInt()
        if (minutes < DURATION_MIN_MINUTES || minutes > DURATION_MAX_MINUTES) {
            throw invalidArgument("Slot duration must be " + DURATION_MIN_MINUTES + "-" + DURATION_MAX_MINUTES + " minutes")
        }
        if (request.maxBookings < 1 || request.maxBookings > MAX_BOOKINGS_MAX) {
            throw invalidArgument("maxBookings must be 1-" + MAX_BOOKINGS_MAX)
        }
        val location = request.location?.trim()?.takeIf { it.isNotEmpty() }
        val rule = request.recurrenceRule?.trim()?.takeIf { it.isNotEmpty() }
        if (request.isRecurring && rule == null) throw invalidArgument("A recurring slot requires a recurrence rule")
        if (rule != null && !rule.uppercase().startsWith("FREQ=")) throw invalidArgument("Recurrence rule must start with FREQ=")
        entity.teacherId = teacher.id
        entity.teacherName = teacher.name
        entity.title = title
        entity.slotDate = Instant.ofEpochMilli(request.date)
        entity.startTime = start
        entity.endTime = end
        entity.durationMinutes = minutes
        entity.maxBookings = request.maxBookings
        entity.isVirtual = request.isVirtual
        // A teacher may paste a Google Meet / Zoom / Teams link instead of using
        // the generated Brainbox room. In-person slots never carry a link.
        entity.meetLink = if (request.isVirtual) normalizeMeetLink(request.meetLink) else null
        entity.location = location
        entity.isRecurring = request.isRecurring
        entity.recurrenceRule = rule?.uppercase()
        entity.status = validateSlotStatus(request.status)
        val cancellationReason = request.cancellationReason?.trim()?.takeIf { it.isNotEmpty() }
        if (cancellationReason != null && cancellationReason.length > SLOT_CANCEL_REASON_MAX) {
            throw invalidArgument("Cancellation reason must be at most " + SLOT_CANCEL_REASON_MAX + " characters")
        }
        entity.cancellationReason = cancellationReason
        entity.audienceTarget = validateAudience(request.audienceTarget)
        entity.audienceGradeLevel = canonicalGrade(request.audienceGradeLevel)
        entity.audienceClassId = request.audienceClassId?.trim()?.takeIf { it.isNotEmpty() }?.let {
            parseUuid(it, "audienceClassId")
        }
        val audienceIds = request.audienceUserIds
            .mapNotNull { raw -> raw.trim().takeIf { it.isNotEmpty() }?.let { parseUuid(it, "audienceUserId") } }
            .distinct()
        entity.audienceUserIds = audienceIds.takeIf { it.isNotEmpty() }?.joinToString(",")
        validateAudienceScope(entity, teacher, audienceIds, isNew)
        val createdByRole = request.createdByRole.trim().ifEmpty { "TEACHER" }
        if (createdByRole.length > SLOT_CREATED_BY_ROLE_MAX) {
            throw invalidArgument("createdByRole must be at most " + SLOT_CREATED_BY_ROLE_MAX + " characters")
        }
        entity.createdByRole = createdByRole
        entity.linkedLiveClassId = request.linkedLiveClassId?.trim()?.takeIf { it.isNotEmpty() }
        if (isNew && !slotStart(entity).plus(Duration.ofMinutes(minutes.toLong())).isAfter(clock.instant())) {
            throw invalidArgument("Slot time must be in the future")
        }
    }

    private fun validateAudienceScope(slot: ConferenceSlotEntity, teacher: UserEntity, audienceIds: List<UUID>, isNew: Boolean = true) {
        val target = slot.audienceTarget
        val needsGrade = target == "GRADE" || target.startsWith("GRADE_")
        val needsClass = target == "CLASS" || target.startsWith("CLASS_")
        val needsUsers = target == "INDIVIDUAL" || target == "TEACHERS" ||
            target == "PARENTS" || target == "LEARNERS"
        if (isNew && needsGrade && slot.audienceGradeLevel == null) {
            throw invalidArgument("Choose the grade for a grade-scoped audience")
        }
        if (isNew && needsClass && slot.audienceClassId == null) {
            throw invalidArgument("Choose the class for a class-scoped audience")
        }
        if (slot.audienceClassId != null) {
            val clazz = classRepository.findById(slot.audienceClassId!!).orElse(null)
                ?: throw notFound("Audience class not found")
            if (teacher.schoolId != null && clazz.schoolId != teacher.schoolId) {
                throw forbidden("The audience class is not in your school")
            }
        }
        if (needsUsers && audienceIds.isEmpty() && slot.audienceGradeLevel == null && slot.audienceClassId == null) {
            throw invalidArgument("Choose at least one recipient, grade or class for this audience")
        }
        if (audienceIds.isNotEmpty()) {
            val users = userRepository.findAllById(audienceIds)
            if (users.size != audienceIds.size) throw invalidArgument("One or more audience recipients do not exist")
            if (teacher.schoolId != null && users.any { it.schoolId != teacher.schoolId }) {
                throw forbidden("Audience recipients must belong to your school")
            }
        }
    }

    private fun canonicalGrade(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        val digits = value.filter { it.isDigit() }.take(2)
        if (digits.isEmpty()) return value
        return "Grade " + digits.toInt()
    }

    private fun sameGrade(left: String?, right: String?): Boolean {
        val a = canonicalGrade(left) ?: return false
        val b = canonicalGrade(right) ?: return false
        return a.equals(b, ignoreCase = true)
    }

    /**
     * Materialises a recurring slot's occurrences as concrete sibling slots. The
     * ids are deterministic (`<baseClientId>_r<n>`) so an offline replay upserts
     * instead of duplicating the series (CONF-1).
     */
    private fun expandSeries(base: ConferenceSlotEntity, baseClientId: String) {
        val zone = runCatching { ZoneId.of(schoolZone) }.getOrDefault(ZoneId.of("Africa/Nairobi"))
        val occurrences = RecurrenceExpander.expand(base.slotDate, base.recurrenceRule, zone).occurrences.drop(1)
        occurrences.forEachIndexed { index, instant ->
            val siblingId = baseClientId + "_r" + (index + 1)
            if (slotRepository.findByClientId(siblingId) != null) return@forEachIndexed
            slotRepository.save(ConferenceSlotEntity().apply {
                this.clientId = siblingId
                teacherId = base.teacherId
                teacherName = base.teacherName
                title = base.title
                slotDate = instant
                startTime = base.startTime
                endTime = base.endTime
                durationMinutes = base.durationMinutes
                maxBookings = base.maxBookings
                isVirtual = base.isVirtual
                location = base.location
                status = "OPEN"
                audienceTarget = base.audienceTarget
                createdByRole = base.createdByRole
                isRecurring = false
                recurrenceRule = null
            })
        }
    }

    private fun parseAudienceIds(slot: ConferenceSlotEntity): List<String> =
        slot.audienceUserIds
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

    private fun studentClassIds(student: UserEntity): Set<UUID> =
        membershipRepository.findAllByStudentId(student.id).map { it.classId }.toSet()

    private fun audienceIncludesStudent(slot: ConferenceSlotEntity, student: UserEntity): Boolean {
        val target = slot.audienceTarget
        if (target == "WHOLE_SCHOOL" || target == "WHOLE_SCHOOL_PARENTS" || target == "WHOLE_SCHOOL_STUDENTS") {
            return true
        }
        if (target == "TEACHERS" || target == "GRADE_TEACHERS" || target == "WHOLE_SCHOOL_TEACHERS") {
            return false
        }
        if (target == "INDIVIDUAL" || target == "PARENTS" || target == "LEARNERS") {
            if (parseAudienceIds(slot).contains(student.id.toString())) return true
            if (slot.audienceGradeLevel != null) return sameGrade(slot.audienceGradeLevel, studentGrade(student))
            if (slot.audienceClassId != null) return slot.audienceClassId in studentClassIds(student)
            return false
        }
        val gradeScoped = target == "GRADE" || target.startsWith("GRADE_")
        val classScoped = target == "CLASS" || target.startsWith("CLASS_")
        if (gradeScoped) {
            // Legacy slots created before the grade column existed stay visible; a
            // newly created grade scope must match the learner's grade.
            return slot.audienceGradeLevel == null || sameGrade(slot.audienceGradeLevel, studentGrade(student))
        }
        if (classScoped) {
            return slot.audienceClassId == null || slot.audienceClassId in studentClassIds(student)
        }
        return false
    }

    private fun audienceIncludesTeacher(slot: ConferenceSlotEntity, teacher: UserEntity): Boolean {
        val target = slot.audienceTarget
        if (target == "WHOLE_SCHOOL" || target == "WHOLE_SCHOOL_TEACHERS" || target == "TEACHERS") {
            return true
        }
        if (target == "PARENTS" || target == "LEARNERS" || target == "WHOLE_SCHOOL_PARENTS" ||
            target == "WHOLE_SCHOOL_STUDENTS" || target.startsWith("GRADE_PARENTS") ||
            target.startsWith("GRADE_STUDENTS") || target.startsWith("CLASS_PARENTS") ||
            target.startsWith("CLASS_STUDENTS")
        ) {
            return false
        }
        if (parseAudienceIds(slot).contains(teacher.id.toString())) return true
        val teacherClasses = classRepository.findAllByTeacherUserIdAndIsActiveTrueOrderByNameAsc(teacher.id)
        val teacherClassIds = teacherClasses.map { it.id }.toSet()
        val teacherGrades = teacherClasses.mapNotNull { it.gradeLevel }.toSet() + listOfNotNull(teacher.gradeLevel)
        if (target == "GRADE" || target == "GRADE_TEACHERS") {
            return slot.audienceGradeLevel == null || teacherGrades.any { sameGrade(slot.audienceGradeLevel, it) }
        }
        if (target == "CLASS" || target.startsWith("CLASS_")) {
            return slot.audienceClassId == null || teacherClassIds.contains(slot.audienceClassId)
        }
        return false
    }

    private fun slotPayload(
        slot: ConferenceSlotEntity,
        isBooked: Boolean = false,
        recomputeStatus: Boolean = false,
    ): ConferenceSlotPayload {
        val effectiveStatus = when {
            !recomputeStatus -> slot.status
            slot.status == "CANCELLED" || slot.status == "COMPLETED" -> slot.status
            slotIsFull(slot) -> "FULL"
            else -> "OPEN"
        }
        return ConferenceSlotPayload(
            id = slot.id.toString(),
            teacherId = slot.teacherId.toString(),
            teacherName = slot.teacherName ?: userRepository.findById(slot.teacherId).orElse(null)?.name.orEmpty(),
            title = slot.title,
            date = slot.slotDate.toEpochMilli(),
            startTime = slot.startTime,
            endTime = slot.endTime,
            time = slot.startTime,
            durationMinutes = slot.durationMinutes,
            duration = slot.durationMinutes,
            maxBookings = slot.maxBookings,
            meetLink = slot.meetLink,
            isVirtual = slot.isVirtual,
            location = slot.location,
            isRecurring = slot.isRecurring,
            recurrenceRule = slot.recurrenceRule,
            status = effectiveStatus,
            cancellationReason = slot.cancellationReason,
            audienceTarget = slot.audienceTarget,
            audienceGradeLevel = slot.audienceGradeLevel,
            audienceClassId = slot.audienceClassId?.toString(),
            audienceUserIds = parseAudienceIds(slot),
            createdByRole = slot.createdByRole,
            linkedLiveClassId = slot.linkedLiveClassId,
            createdAt = slot.createdAt.toEpochMilli(),
            isBooked = isBooked,
        )
    }

    private fun bookingPayloads(bookings: List<ConferenceBookingEntity>): List<ConferenceBookingPayload> {
        val users = userRepository.findAllById(
            bookings.flatMap { listOf(it.parentId, it.childId) }.toSet(),
        ).associateBy { it.id }
        return bookings.map { booking -> bookingPayload(booking, users) }
    }

    /**
     * One child's conference bookings, newest first, as the teacher analytics history
     * reads them. The live-class link is resolved from each booking's slot.
     */
    @Transactional(readOnly = true)
    fun bookingHistory(childId: UUID): List<ConferenceBookingPayload> =
        bookingRepository.findAllByChildIdOrderByBookingDateDesc(childId).map { bookingPayload(it) }

    private fun bookingPayload(
        booking: ConferenceBookingEntity,
        users: Map<UUID, UserEntity> = userRepository.findAllById(listOf(booking.parentId, booking.childId)).associateBy { it.id },
    ): ConferenceBookingPayload {
        val parent = users[booking.parentId]
        val child = users[booking.childId]
        // The live-class link lives on the slot, not the booking, so it is resolved here
        // and travels with every booking read (the client shows "Live class linked").
        val slot = slotRepository.findById(booking.slotId).orElse(null)
        return ConferenceBookingPayload(
            id = booking.clientId,
            slotId = booking.slotId.toString(),
            parentId = booking.parentId.toString(),
            parentName = parent?.name.orEmpty(),
            childId = booking.childId.toString(),
            childName = child?.name.orEmpty(),
            childGrade = child?.gradeLevel.orEmpty(),
            teacherName = booking.teacherName.orEmpty(),
            date = booking.bookingDate.toEpochMilli(),
            time = booking.bookingTime.orEmpty(),
            meetLink = booking.meetLink ?: slot?.meetLink,
            notes = booking.notes,
            status = booking.status,
            requestedAt = booking.requestedAt.toEpochMilli(),
            confirmedAt = booking.confirmedAt?.toEpochMilli(),
            linkedLiveClassId = slot?.linkedLiveClassId,
        )
    }

    /**
     * A PENDING request soft-holds one seat for a single-seat slot so the teacher
     * can review without a double-booking; for larger slots only confirmed
     * bookings consume capacity.
     */
    private fun slotIsFull(slot: ConferenceSlotEntity): Boolean {
        if (bookingRepository.countBySlotIdAndStatus(slot.id, "CONFIRMED") >= slot.maxBookings) return true
        return slot.maxBookings == 1 && bookingRepository.countBySlotIdAndStatus(slot.id, "PENDING") > 0
    }

    /**
     * Announce a slot to the selected audience. Learner/guardian copy names the
     * learner as the subject, so a parent reading the notification knows which
     * learner it is for even though the account is shared.
     */
    private fun notifyAudience(slot: ConferenceSlotEntity, teacher: UserEntity) {
        val schoolId = teacher.schoolId ?: return
        val recipients = audienceRecipients(slot, teacher, schoolId)
        if (recipients.isEmpty()) return
        val zone = runCatching { ZoneId.of(schoolZone) }.getOrDefault(ZoneId.of("Africa/Nairobi"))
        val whenText = java.time.format.DateTimeFormatter
            .ofPattern("EEE d MMM, HH:mm")
            .withZone(zone)
            .format(slotStart(slot))
        val target = slot.audienceTarget
        recipients.forEach { recipient ->
            val learnerName = when {
                recipient.role == Role.STUDENT -> recipient.name
                else -> userRepository.findByParentUserId(recipient.id).firstOrNull()?.name ?: recipient.name
            }
            val body = when {
                target.contains("PARENT") ->
                    "Conference: " + slot.title + " — regarding " + learnerName + ", " + whenText + "."
                target.contains("STUDENT") || target.contains("LEARNER") ->
                    "Conference: " + slot.title + " — for " + learnerName + ", " + whenText + "."
                target.contains("TEACHER") ->
                    teacher.name + " invited you to " + slot.title + ", " + whenText + "."
                else ->
                    "Conference: " + slot.title + " — open to the school, " + whenText + "."
            }
            notificationService.notifyUser(
                userId = recipient.id,
                title = if (target.contains("PARENT")) "Conference for " + learnerName else "Conference invitation",
                message = body,
                type = NotificationType.SYSTEM,
                actionRoute = "conferences",
                actionLabel = "View",
                metadata = mapOf(
                    "slotId" to slot.id.toString(),
                    "audienceTarget" to target,
                    "learnerName" to learnerName,
                ),
                dedupeKey = "conference:slot:" + slot.id + ":" + recipient.id,
            )
        }
    }

    private fun audienceRecipients(slot: ConferenceSlotEntity, teacher: UserEntity, schoolId: UUID): List<UserEntity> {
        val all = userRepository.findAllBySchoolIdAndIsActiveTrueOrderByNameAsc(schoolId)
        val target = slot.audienceTarget
        val students = all.filter { it.role == Role.STUDENT }
        val teachers = all.filter { it.role == Role.TEACHER }
        fun byGrade(rows: List<UserEntity>): List<UserEntity> {
            val grade = slot.audienceGradeLevel ?: return rows
            return rows.filter { sameGrade(grade, studentGrade(it)) }
        }
        fun byClass(rows: List<UserEntity>): List<UserEntity> {
            val classId = slot.audienceClassId ?: return rows
            return rows.filter { classId in studentClassIds(it) }
        }
        val chosen = when {
            target == "WHOLE_SCHOOL" -> all
            target == "WHOLE_SCHOOL_PARENTS" || target == "WHOLE_SCHOOL_STUDENTS" -> students
            target == "WHOLE_SCHOOL_TEACHERS" -> teachers
            target == "GRADE" || target == "GRADE_PARENTS" || target == "GRADE_STUDENTS" -> byGrade(students)
            target == "GRADE_TEACHERS" -> byGrade(teachers)
            target == "CLASS" || target == "CLASS_PARENTS" || target == "CLASS_STUDENTS" -> byClass(students)
            target == "TEACHERS" -> {
                val ids = parseAudienceIds(slot).mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }.toSet()
                if (ids.isNotEmpty()) all.filter { it.id in ids }
                else if (slot.audienceClassId != null) byClass(teachers)
                else byGrade(teachers)
            }
            target == "PARENTS" || target == "LEARNERS" -> {
                val ids = parseAudienceIds(slot).mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }.toSet()
                if (ids.isNotEmpty()) all.filter { it.id in ids }
                else if (slot.audienceClassId != null) byClass(students)
                else byGrade(students)
            }
            target == "INDIVIDUAL" -> {
                val ids = parseAudienceIds(slot).mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }.toSet()
                all.filter { it.id in ids }
            }
            else -> emptyList()
        }
        val explicit = parseAudienceIds(slot).mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }.toSet()
        val merged = (chosen + all.filter { it.id in explicit })
            .distinctBy { it.id }
            .filter { it.id != teacher.id }
        return merged
    }

    private fun studentGrade(student: UserEntity): String? {
        // The class roster is the authoritative current grade. A legacy seed can
        // leave users.grade_level on a different value from the class they are in.
        val classIds = studentClassIds(student)
        if (classIds.isNotEmpty()) {
            classRepository.findAllById(classIds).firstNotNullOfOrNull { it.gradeLevel }?.let { return it }
        }
        return student.gradeLevel
    }

    private fun notifyTeacher(slot: ConferenceSlotEntity, child: UserEntity, parent: UserEntity) {
        notificationService.notifyUser(
            userId = slot.teacherId,
            title = "New conference booking",
            message = parent.name + " booked " + slot.title + " for " + child.name + " at " + slot.startTime + ".",
            type = NotificationType.SYSTEM,
            actionRoute = "conferences",
            actionLabel = "View",
            metadata = mapOf("slotId" to slot.id.toString()),
        )
    }

    private fun resolveSlot(teacher: UserEntity, raw: String): ConferenceSlotEntity? {
        val entity = resolveSlotRaw(raw) ?: return null
        if (entity.teacherId != teacher.id) throw forbidden("Not your slot")
        return entity
    }

    private fun resolveSlotRaw(raw: String): ConferenceSlotEntity? {
        if (raw.isBlank()) return null
        slotRepository.findByClientId(raw)?.let { return it }
        val id = runCatching { UUID.fromString(raw.trim()) }.getOrNull() ?: return null
        return slotRepository.findById(id).orElse(null)
    }

    private fun requireOwnedSlot(teacher: UserEntity, raw: String): ConferenceSlotEntity =
        resolveSlot(teacher, raw) ?: throw notFound("Slot not found")

    private fun resolveBooking(raw: String): ConferenceBookingEntity? {
        if (raw.isBlank()) return null
        bookingRepository.findByClientId(raw)?.let { return it }
        val id = runCatching { UUID.fromString(raw.trim()) }.getOrNull() ?: return null
        return bookingRepository.findById(id).orElse(null)
    }

    private fun resolveDiscussion(slotId: UUID, raw: String): ConferenceDiscussionEntity? {
        if (raw.isBlank()) return null
        discussionRepository.findBySlotIdAndClientId(slotId, raw)?.let { return it }
        val id = runCatching { UUID.fromString(raw.trim()) }.getOrNull() ?: return null
        return discussionRepository.findBySlotIdAndId(slotId, id)
    }

    private fun discussionPayload(discussion: ConferenceDiscussionEntity): ConferenceDiscussionPayload =
        ConferenceDiscussionPayload(
            id = discussion.clientId,
            slotId = discussion.slotId.toString(),
            authorId = discussion.authorId.toString(),
            authorName = discussion.authorName.orEmpty(),
            authorRole = discussion.authorRole,
            body = discussion.body,
            createdAt = discussion.createdAt.toEpochMilli(),
        )

    private fun validateSlotStatus(raw: String): String {
        val value = raw.trim().uppercase().ifEmpty { "OPEN" }
        if (value !in SLOT_STATUSES) throw invalidArgument("Unknown slot status: " + raw)
        return value
    }

    private fun validateAudience(raw: String): String {
        val value = raw.trim().uppercase().ifEmpty { "WHOLE_SCHOOL" }
        if (value !in AUDIENCES) throw invalidArgument("Unknown audience target: " + raw)
        return value
    }

    private fun slotStart(slot: ConferenceSlotEntity): Instant {
        val zone = runCatching { ZoneId.of(schoolZone) }.getOrDefault(ZoneId.of("Africa/Nairobi"))
        val date = slot.slotDate.atZone(zone).toLocalDate()
        val time = runCatching { LocalTime.parse(slot.startTime) }.getOrDefault(LocalTime.MIDNIGHT)
        return date.atTime(time).atZone(zone).toInstant()
    }

    private fun isUuid(raw: String): Boolean = runCatching { UUID.fromString(raw.trim()) }.isSuccess

    private fun parseUuid(raw: String, field: String): UUID =
        runCatching { UUID.fromString(raw.trim()) }.getOrNull()
            ?: throw invalidArgument(field + " is not a valid identifier")

    private fun requireTeacher(user: UserEntity) {
        if (user.role != Role.TEACHER) throw forbidden("Teacher access only")
    }

    private fun forbidden(message: String) = ApiException(ApiErrorCode.FORBIDDEN, message)

    /**
     * A pasted meeting link is optional, but when supplied it must be an
     * absolute http(s) URL. The same link is shown to invited staff and
     * parents, so relative paths and non-web schemes are rejected.
     */
    private fun normalizeMeetLink(raw: String?): String? {
        val link = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (link.length > SLOT_MEET_LINK_MAX) {
            throw invalidArgument("Meeting link must be at most " + SLOT_MEET_LINK_MAX + " characters")
        }
        val uri = runCatching { java.net.URI(link) }.getOrNull()
            ?: throw invalidArgument("Meeting link must be a valid URL")
        val scheme = uri.scheme?.lowercase()
        if ((scheme != "https" && scheme != "http") || uri.host.isNullOrBlank()) {
            throw invalidArgument("Meeting link must start with https:// or http://")
        }
        return link
    }

    private companion object {
        const val REMINDER_WINDOW_HOURS = 1L
        const val PENDING_MAX_HOURS = 48L
        const val PENDING_LEAD_HOURS = 24L
        const val DISCUSSION_BODY_MAX = 2000
        const val DISCUSSION_ID_MAX = 80
        const val DEFAULT_MEET_BASE_URL = "https://meet.jit.si"
        const val SLOT_TITLE_MAX = 120
        const val SLOT_MEET_LINK_MAX = 512
        const val SLOT_CANCEL_REASON_MAX = 300
        const val SLOT_CREATED_BY_ROLE_MAX = 32
        const val MAX_BOOKINGS_MAX = 50
        const val DURATION_MIN_MINUTES = 15
        const val DURATION_MAX_MINUTES = 1440
        val DISCUSSION_ID_PATTERN = Regex("[A-Za-z0-9_-]+")
        val SLOT_STATUSES = setOf("OPEN", "FULL", "CANCELLED", "COMPLETED")
        val DECIDABLE_BOOKING_STATUSES = setOf("CONFIRMED", "CANCELLED", "ATTENDED", "EXPIRED")
        val ACTIVE_BOOKING_STATUSES = listOf("PENDING", "CONFIRMED")
        val AUDIENCES = setOf(
            "GRADE_PARENTS", "GRADE_STUDENTS", "GRADE_TEACHERS",
            "WHOLE_SCHOOL_STUDENTS", "WHOLE_SCHOOL_PARENTS", "WHOLE_SCHOOL",
            "WHOLE_SCHOOL_TEACHERS", "GRADE", "CLASS", "CLASS_PARENTS", "CLASS_STUDENTS",
            "TEACHERS", "PARENTS", "LEARNERS", "INDIVIDUAL",
        )
    }
}
