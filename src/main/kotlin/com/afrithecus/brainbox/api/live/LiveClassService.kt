package com.afrithecus.brainbox.api.live

import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.common.error.conflict
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.live.entity.LiveAttendanceEntity
import com.afrithecus.brainbox.api.live.entity.LiveClassEntity
import com.afrithecus.brainbox.api.live.entity.LivePollEntity
import com.afrithecus.brainbox.api.live.entity.LivePollVoteEntity
import com.afrithecus.brainbox.api.live.entity.LiveRegistrationEntity
import com.afrithecus.brainbox.api.live.model.LiveClassStatus
import com.afrithecus.brainbox.api.live.repository.LiveAttendanceRepository
import com.afrithecus.brainbox.api.live.repository.LiveClassRepository
import com.afrithecus.brainbox.api.live.repository.LivePollRepository
import com.afrithecus.brainbox.api.live.repository.LivePollVoteRepository
import com.afrithecus.brainbox.api.live.repository.LiveRegistrationRepository
import com.afrithecus.brainbox.api.live.web.AttendanceRequest
import com.afrithecus.brainbox.api.live.web.CreateLiveClassRequest
import com.afrithecus.brainbox.api.live.web.CreatePollRequest
import com.afrithecus.brainbox.api.live.web.LiveClassPayload
import com.afrithecus.brainbox.api.live.web.LivePollPayload
import com.afrithecus.brainbox.api.live.web.MaterialPayload
import com.afrithecus.brainbox.api.live.web.RecordedReplayPayload
import com.afrithecus.brainbox.api.live.web.TeacherSpotlightPayload
import com.afrithecus.brainbox.api.live.web.UpdateLiveClassStatusRequest
import com.afrithecus.brainbox.api.notification.NotificationService
import com.afrithecus.brainbox.api.notification.model.NotificationPriority
import com.afrithecus.brainbox.api.notification.model.NotificationType
import com.afrithecus.brainbox.api.notification.model.NotificationUrgency
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Live classes (doc 05 §4). Capacity, registration, attendance and poll voting
 * are enforced server-side; the client renders the returned live state.
 */
@Service
class LiveClassService(
    /** Realtime fan-out: a poll frame reaches the class the moment it changes. */
    private val signaling: com.afrithecus.brainbox.api.live.ws.LiveSignalingHandler,
    private val classRepository: LiveClassRepository,
    private val registrationRepository: LiveRegistrationRepository,
    private val membershipRepository: ClassMembershipRepository,
    private val attendanceRepository: LiveAttendanceRepository,
    private val pollRepository: LivePollRepository,
    private val pollVoteRepository: LivePollVoteRepository,
    private val userRepository: UserRepository,
    private val access: LiveClassAccessService,
    private val notificationService: NotificationService,
    private val mapper: ObjectMapper,
    private val clock: Clock,
) {

    @Transactional(readOnly = true)
    fun upcoming(current: CurrentUser): List<LiveClassPayload> =
        visible(classRepository.findAllByStatusOrderByScheduledStartAsc(LiveClassStatus.SCHEDULED), current)
            .map { payload(it, includeScheduleLabels = true) }

    @Transactional(readOnly = true)
    fun ongoing(current: CurrentUser): List<LiveClassPayload> =
        visible(classRepository.findAllByStatusOrderByScheduledStartAsc(LiveClassStatus.LIVE), current)
            .map { payload(it) }

    @Transactional(readOnly = true)
    fun completed(current: CurrentUser): List<LiveClassPayload> =
        visible(classRepository.findAllByStatusOrderByScheduledStartAsc(LiveClassStatus.COMPLETED), current)
            .map { payload(it) }

    @Transactional(readOnly = true)
    fun replays(current: CurrentUser): List<RecordedReplayPayload> =
        visible(
            classRepository.findAllByStatusAndRecordingUrlIsNotNullOrderByScheduledStartDesc(LiveClassStatus.COMPLETED),
            current,
        )
            .map { clazz ->
                val views = registrationRepository.countByClassId(clazz.id)
                RecordedReplayPayload(
                    id = clazz.id.toString(),
                    title = clazz.title,
                    subject = clazz.subject,
                    views = formatViews(views),
                    thumbnail = clazz.thumbnailUrl ?: "",
                    videoUrl = clazz.recordingUrl,
                    durationSeconds = Duration.between(clazz.scheduledStart, clazz.scheduledEnd).seconds.coerceAtLeast(0),
                    createdAt = clazz.scheduledStart.toEpochMilli(),
                )
            }

    @Transactional(readOnly = true)
    fun spotlight(current: CurrentUser): TeacherSpotlightPayload {
        val classes = visible(classRepository.findAllByOrderByScheduledStartDesc(), current)
        if (classes.isEmpty()) {
            return TeacherSpotlightPayload("", "", "", emptyList(), 0f, 0, 0, "")
        }
        val top = classes.groupBy { it.teacherId }.maxByOrNull { it.value.size }!!.value
        val teacher = userRepository.findById(top.first().teacherId).orElse(null)
        val students = top.sumOf { registrationRepository.countByClassId(it.id) }.toInt()
        val fill = top.map { clazz ->
            if (clazz.maxParticipants <= 0) 0.0
            else registrationRepository.countByClassId(clazz.id).toDouble() / clazz.maxParticipants
        }.average()
        val rating = ((fill * 5.0).coerceIn(0.0, 5.0) * 10).roundToInt() / 10.0
        return TeacherSpotlightPayload(
            id = top.first().teacherId.toString(),
            name = top.first().teacherName.ifBlank { teacher?.name ?: "" },
            photo = "",
            subjects = top.map { it.subject }.distinct(),
            rating = rating.toFloat(),
            studentCount = students,
            classCount = top.size,
            successStory = "Runs " + top.size + " live classes on " + top.map { it.subject }.distinct().joinToString(", "),
        )
    }

    @Transactional(readOnly = true)
    fun detail(current: CurrentUser, classIdRaw: String): LiveClassPayload {
        val clazz = requireVisible(current, classIdRaw)
        return payload(clazz, includeScheduleLabels = true)
    }

    @Transactional
    fun register(current: CurrentUser, classIdRaw: String): Map<String, String> {
        val clazz = requireVisible(current, classIdRaw)
        if (clazz.status == LiveClassStatus.CANCELLED) throw conflict("Class was cancelled")
        if (registrationRepository.findByClassIdAndStudentId(clazz.id, current.userId) != null) {
            return mapOf("status" to "success", "message" to "Already registered")
        }
        val registered = registrationRepository.countByClassId(clazz.id)
        if (registered >= clazz.maxParticipants) throw conflict("Class is full")
        registrationRepository.save(LiveRegistrationEntity().apply {
            this.classId = clazz.id
            this.studentId = current.userId
        })
        return mapOf("status" to "success", "message" to "Registered for " + clazz.title)
    }

    @Transactional
    fun recordAttendance(current: CurrentUser, classIdRaw: String, request: AttendanceRequest): Map<String, String> {
        val clazz = requireVisible(current, classIdRaw)
        val targetId = request.userId?.let { parseUuid(it, "user id") } ?: current.userId
        if (targetId != current.userId) {
            access.requireHost(current, clazz)
        }
        val requestedStatus = (request.status ?: if (request.isPresent == false) "ABSENT" else "PRESENT").trim().uppercase()
        if (requestedStatus !in setOf("PRESENT", "ABSENT", "LATE")) {
            throw invalidArgument("Unknown attendance status: " + requestedStatus)
        }
        val joinedAt = request.checkInTime?.let(Instant::ofEpochMilli)
        val leftAt = request.leaveTime?.let(Instant::ofEpochMilli)
        val knownDuration = when {
            joinedAt != null && leftAt != null ->
                Duration.between(joinedAt, leftAt).toMinutes().coerceAtLeast(0L).toInt()
            request.durationMinutes != null -> request.durationMinutes!!.coerceAtLeast(0)
            else -> null
        }
        // A learner who joins and leaves inside MIN_ATTENDED_MINUTES never reads as
        // present, even when an offline replay omits isPresent/durationMinutes
        // (mirrors the client's MIN_ATTENDED_MINUTES gate).
        val leftTooEarly = leftAt != null && knownDuration != null && knownDuration < MIN_ATTENDED_MINUTES
        val status = if (leftTooEarly) "ABSENT" else requestedStatus
        val row = attendanceRepository.findByClassIdAndStudentId(clazz.id, targetId) ?: LiveAttendanceEntity().apply {
            this.classId = clazz.id
            this.studentId = targetId
        }
        row.status = status
        row.joinedAt = joinedAt
        row.leftAt = leftAt
        row.durationMinutes = knownDuration ?: 0
        row.isPresent = if (leftTooEarly) false else (request.isPresent ?: (status != "ABSENT"))
        row.reason = request.reason
        row.recordedAt = clock.instant()
        attendanceRepository.save(row)
        return mapOf("status" to "success", "message" to "Attendance recorded")
    }

    @Transactional(readOnly = true)
    fun polls(current: CurrentUser, classIdRaw: String): List<LivePollPayload> {
        val clazz = requireVisible(current, classIdRaw)
        return pollRepository.findAllByClassIdOrderByCreatedAtAsc(clazz.id)
            .map { pollPayload(it, current.userId) }
    }

    /** Host-only poll create (the teacher surface). */
    @Transactional
    fun createPoll(
        current: CurrentUser,
        classIdRaw: String,
        request: CreatePollRequest,
        clientPollId: String? = null,
    ): LivePollPayload {
        val clazz = requireClass(classIdRaw)
        access.requireHost(current, clazz)
        return createPollFor(clazz, current, request, clientPollId)
    }

    /**
     * Poll create from the learner surface: the class host, an admin, or a learner
     * registered for this class may open a poll (doc 05 §4.6).
     */
    @Transactional
    fun createParticipantPoll(
        current: CurrentUser,
        classIdRaw: String,
        request: CreatePollRequest,
        clientPollId: String? = null,
    ): LivePollPayload {
        val clazz = requireVisible(current, classIdRaw)
        requireParticipant(current, clazz)
        return createPollFor(clazz, current, request, clientPollId)
    }

    private fun createPollFor(
        clazz: LiveClassEntity,
        current: CurrentUser,
        request: CreatePollRequest,
        clientPollId: String?,
    ): LivePollPayload {
        val options = request.options.map { it.trim() }.filter { it.isNotEmpty() }
        if (options.size < 2) throw invalidArgument("A poll needs at least two options")

        // The client's poll id is the idempotency key for a queued create: a replayed
        // request must return the original poll rather than publish a duplicate. It is
        // also the id the poll keeps, so a vote queued against the local id resolves.
        val stableId = clientPollId?.trim()?.takeIf { it.isNotEmpty() }
        val stableUuid = stableId?.let { raw ->
            runCatching { UUID.fromString(raw) }.getOrNull()
                ?: throw invalidArgument("clientPollId is not a valid identifier")
        }
        if (stableUuid != null) {
            pollRepository.findById(stableUuid).orElse(null)?.let { existing ->
                if (existing.classId != clazz.id) throw invalidArgument("clientPollId is already in use")
                return pollPayload(existing, current.userId)
            }
        }

        val poll = pollRepository.save(LivePollEntity().apply {
            if (stableUuid != null) id = stableUuid
            this.classId = clazz.id
            this.createdBy = current.userId
            this.question = request.question.trim()
            this.options = mapper.writeValueAsString(options)
        })
        val broadcastPayload = pollPayload(poll)
        signaling.broadcastPoll(clazz.id, broadcastPayload)
        return pollPayload(poll, current.userId)
    }

    @Transactional
    fun vote(current: CurrentUser, classIdRaw: String, pollIdRaw: String, optionIndex: Int): LivePollPayload {
        val clazz = requireVisible(current, classIdRaw)
        val poll = pollRepository.findById(parseUuid(pollIdRaw, "poll id")).orElse(null) ?: throw notFound("Poll not found")
        if (poll.classId != clazz.id) throw notFound("Poll not found")
        if (!poll.isActive) throw conflict("Poll is closed")
        val options = parseList(poll.options)
        if (optionIndex < 0 || optionIndex >= options.size) throw invalidArgument("optionIndex is out of range")
        val existing = pollVoteRepository.findByPollIdAndUserId(poll.id, current.userId)
        if (existing == null) {
            pollVoteRepository.save(LivePollVoteEntity().apply {
                this.pollId = poll.id
                this.userId = current.userId
                this.optionIndex = optionIndex
            })
        } else {
            existing.optionIndex = optionIndex
            existing.votedAt = clock.instant()
            pollVoteRepository.save(existing)
        }
        val broadcastPayload = pollPayload(poll)
        // Live tally: every vote is pushed, so the class does not wait for the 15 s read.
        signaling.broadcastPoll(clazz.id, broadcastPayload)
        return pollPayload(poll, current.userId)
    }

    /**
     * Closes a poll so it stops accepting votes and its tally is final. Allowed for the
     * class host, an admin, and the person who opened it (a learner may close their own
     * poll); everybody else is refused. Repeat-safe: closing a closed poll returns it.
     */
    @Transactional
    fun endPoll(current: CurrentUser, classIdRaw: String, pollIdRaw: String): LivePollPayload {
        val clazz = requireVisible(current, classIdRaw)
        val poll = pollRepository.findById(parseUuid(pollIdRaw, "poll id")).orElse(null)
            ?: throw notFound("Poll not found")
        if (poll.classId != clazz.id) throw notFound("Poll not found")
        val isHost = clazz.teacherId == current.userId || current.role == Role.ADMIN
        if (!isHost && poll.createdBy != current.userId) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Only the host or the poll's author can close this poll")
        }
        if (poll.isActive) {
            poll.isActive = false
            pollRepository.save(poll)
        }
        signaling.broadcastPoll(clazz.id, pollPayload(poll))
        return pollPayload(poll, current.userId)
    }

    @Transactional
    fun create(current: CurrentUser, request: CreateLiveClassRequest): LiveClassPayload {
        if (request.scheduledEnd <= request.scheduledStart) throw invalidArgument("scheduledEnd must be after scheduledStart")
        val teacher = userRepository.findById(parseUuid(request.teacherId, "teacher id")).orElse(null)
            ?: throw notFound("Teacher not found")
        val clazz = classRepository.save(LiveClassEntity().apply {
            teacherId = teacher.id
            teacherName = teacher.name
            schoolId = teacher.schoolId
            title = request.title.trim()
            subject = request.subject.trim()
            description = request.description?.trim() ?: ""
            scheduledStart = Instant.ofEpochMilli(request.scheduledStart)
            scheduledEnd = Instant.ofEpochMilli(request.scheduledEnd)
            status = LiveClassStatus.SCHEDULED
            maxParticipants = request.maxParticipants
            joinUrl = request.joinUrl
            thumbnailUrl = request.thumbnailUrl
            materials = mapper.writeValueAsString(request.materials)
        })
        notifyAudience(clazz, "Live class scheduled", clazz.title + " is scheduled.", "schedule", clazz.scheduledStart)
        return payload(clazz)
    }

    @Transactional
    fun listAll(): List<LiveClassPayload> =
        classRepository.findAllByOrderByScheduledStartDesc().map { payload(it) }

    @Transactional
    fun updateStatus(classIdRaw: String, request: UpdateLiveClassStatusRequest): LiveClassPayload {
        val clazz = requireClass(classIdRaw)
        val next = runCatching { LiveClassStatus.valueOf(request.status.trim().uppercase()) }.getOrNull()
            ?: throw invalidArgument("Unknown live class status: " + request.status)
        val previous = clazz.status
        val now = clock.instant()
        when (next) {
            LiveClassStatus.LIVE -> {
                if (clazz.status != LiveClassStatus.LIVE) {
                    clazz.startedAt = now
                    clazz.endedAt = null
                }
                clazz.lastHostSeenAt = now
            }
            LiveClassStatus.COMPLETED, LiveClassStatus.CANCELLED -> {
                if (clazz.endedAt == null) clazz.endedAt = now
            }
            LiveClassStatus.SCHEDULED -> Unit
        }
        clazz.status = next
        request.joinUrl?.let { clazz.joinUrl = it }
        request.recordingUrl?.let { clazz.recordingUrl = it }
        val saved = classRepository.save(clazz)
        if (next == LiveClassStatus.LIVE && previous != LiveClassStatus.LIVE) {
            notifyAudience(saved, "Live class started", saved.title + " is live now.", "start", now)
        } else if (next == LiveClassStatus.COMPLETED && previous != LiveClassStatus.COMPLETED) {
            notifyAudience(saved, "Live class ended", saved.title + " has ended.", "end", now)
        } else if (next == LiveClassStatus.CANCELLED && previous != LiveClassStatus.CANCELLED) {
            notifyAudience(saved, "Live class cancelled", saved.title + " was cancelled.", "cancel", now)
        }
        return payload(saved)
    }

    // ------------------------------------------------------------ internals

    internal fun payload(clazz: LiveClassEntity, includeScheduleLabels: Boolean = false): LiveClassPayload {
        val registered = registrationRepository.countByClassId(clazz.id).toInt()
        val zoned = ZonedDateTime.ofInstant(clazz.scheduledStart, clock.zone)
        return LiveClassPayload(
            id = clazz.id.toString(),
            title = clazz.title,
            classId = clazz.schoolClassId?.toString(),
            teacherId = clazz.teacherId.toString(),
            teacherName = clazz.teacherName,
            subject = clazz.subject,
            description = clazz.description,
            scheduledStart = clazz.scheduledStart.toEpochMilli(),
            scheduledEnd = clazz.scheduledEnd.toEpochMilli(),
            status = clazz.status.name,
            joinUrl = clazz.joinUrl,
            recordingUrl = clazz.recordingUrl,
            startedAt = clazz.startedAt?.toEpochMilli(),
            endedAt = clazz.endedAt?.toEpochMilli(),
            clientId = clazz.clientId,
            settings = com.afrithecus.brainbox.api.live.web.LiveClassSettingsPayload(
                visibility = clazz.visibility,
                autoRecord = clazz.autoRecord,
                muteOnJoin = clazz.muteOnJoin,
                waitingRoom = clazz.waitingRoom,
                allowChat = clazz.allowChat,
                allowQandA = clazz.allowQandA,
            ),
            hostLastSeenAt = clazz.lastHostSeenAt?.toEpochMilli(),
            recordingDurationSeconds = clazz.recordingDurationSeconds,
            participantCount = registered,
            maxParticipants = clazz.maxParticipants,
            thumbnailUrl = clazz.thumbnailUrl,
            materials = parseMaterials(clazz.materials),
            day = if (includeScheduleLabels) dayLabel(zoned) else null,
            time = if (includeScheduleLabels) TIME_FORMAT.format(zoned) else null,
            scheduledStartMillis = clazz.scheduledStart.toEpochMilli(),
        )
    }

    private fun pollPayload(poll: LivePollEntity, viewerId: UUID? = null): LivePollPayload {
        val options = parseList(poll.options)
        val votes = pollVoteRepository.findAllByPollId(poll.id)
        val counts = votes.groupingBy { it.optionIndex }.eachCount()
        val voteMap = LinkedHashMap<Int, Int>()
        options.indices.forEach { voteMap[it] = counts[it] ?: 0 }
        val resultMap = LinkedHashMap<String, Int>()
        options.forEachIndexed { index, option -> resultMap[option] = counts[index] ?: 0 }
        return LivePollPayload(
            id = poll.id.toString(),
            classId = poll.classId.toString(),
            question = poll.question,
            options = options,
            votes = voteMap,
            results = resultMap,
            isActive = poll.isActive,
            createdBy = poll.createdBy.toString(),
            createdAt = poll.createdAt.toEpochMilli(),
            myVoteIndex = viewerId?.let { id -> votes.firstOrNull { it.userId == id }?.optionIndex },
            totalVotes = votes.size,
        )
    }

    private fun dayLabel(zoned: ZonedDateTime): String {
        val date = zoned.toLocalDate()
        val today = LocalDate.now(clock)
        return when (date) {
            today -> "Today"
            today.plusDays(1) -> "Tomorrow"
            else -> DATE_FORMAT.format(zoned)
        }
    }

    private fun formatViews(views: Long): String =
        if (views >= 1000) String.format(Locale.US, "%.1fK views", views / 1000.0) else views.toString() + " views"

    private fun requireClass(classIdRaw: String): LiveClassEntity =
        classRepository.findById(parseUuid(classIdRaw, "class id")).orElse(null) ?: throw notFound("Live class not found")

    /** Admin-authored schedule/lifecycle changes notify the same class audience. */
    private fun notifyAudience(
        clazz: LiveClassEntity,
        title: String,
        message: String,
        event: String,
        at: Instant,
    ) {
        val recipients = linkedSetOf<UUID>()
        clazz.schoolClassId?.let { id -> membershipRepository.findAllByClassId(id).forEach { recipients += it.studentId } }
        registrationRepository.findAllByClassId(clazz.id).forEach { recipients += it.studentId }
        parseIdList(clazz.participantIds).forEach { recipients += it }
        recipients.remove(clazz.teacherId)
        if (recipients.isEmpty()) return
        val dedupe = "live-class:" + clazz.id + ":" + event + ":" + at.toEpochMilli()
        recipients.forEach { userId ->
            notificationService.notifyUser(
                userId = userId,
                title = title,
                message = message,
                type = NotificationType.LIVE_CLASS,
                urgency = if (event == "start") NotificationUrgency.HIGH else NotificationUrgency.NORMAL,
                priority = NotificationPriority.NORMAL,
                actionRoute = "live-class-viewer/" + clazz.id,
                actionLabel = "Open class",
                metadata = mapOf("classId" to clazz.id.toString(), "event" to event),
                dedupeKey = dedupe,
            )
        }
    }

    private fun parseIdList(json: String?): List<UUID> {
        if (json.isNullOrBlank()) return emptyList()
        val node = runCatching { mapper.readTree(json) }.getOrNull() ?: return emptyList()
        if (!node.isArray) return emptyList()
        return (0 until node.size()).mapNotNull { index ->
            runCatching { UUID.fromString(node.get(index).asString()) }.getOrNull()
        }
    }

    /** Class visibility is a data rule, not a client hint: filter every learner list. */
    private fun visible(rows: List<LiveClassEntity>, current: CurrentUser): List<LiveClassEntity> =
        rows.filter { access.canAccess(current, it) }

    fun requireVisible(current: CurrentUser, classIdRaw: String): LiveClassEntity {
        val clazz = requireClass(classIdRaw)
        access.requireAccess(current, clazz)
        return clazz
    }

    /**
     * The host, an admin, or a learner who actually belongs to this class (class roster
     * membership, or the registration row the learner surface writes). Visibility alone
     * is not enough to open a poll in another person's class.
     */
    private fun requireParticipant(current: CurrentUser, clazz: LiveClassEntity) {
        if (clazz.teacherId == current.userId || current.role == Role.ADMIN) return
        if (access.isMemberOrRegistered(current.userId, clazz)) return
        throw ApiException(ApiErrorCode.FORBIDDEN, "Join this class before opening a poll")
    }

    private fun parseMaterials(json: String?): List<MaterialPayload> {
        if (json.isNullOrBlank()) return emptyList()
        val node = runCatching { mapper.readTree(json) }.getOrNull() ?: return emptyList()
        if (!node.isArray) return emptyList()
        return (0 until node.size()).mapNotNull { index ->
            val item = node.get(index)
            val name = item.get("name")?.asString() ?: return@mapNotNull null
            val url = item.get("url")?.asString() ?: return@mapNotNull null
            MaterialPayload(name, url)
        }
    }

    private fun parseList(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        val node = runCatching { mapper.readTree(json) }.getOrNull() ?: return emptyList()
        if (!node.isArray) return emptyList()
        return (0 until node.size()).map { node.get(it).asString() }
    }

    private fun parseUuid(raw: String, label: String): UUID =
        runCatching { UUID.fromString(raw) }.getOrNull() ?: throw invalidArgument(label + " is not a valid identifier")

    private companion object {
        const val MIN_ATTENDED_MINUTES = 5
        val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
        val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.US)
    }
}
