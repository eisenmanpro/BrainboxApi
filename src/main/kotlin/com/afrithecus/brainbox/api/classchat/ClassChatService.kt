package com.afrithecus.brainbox.api.classchat

import com.afrithecus.brainbox.api.classchat.entity.ClassGroupEntity
import com.afrithecus.brainbox.api.classchat.entity.ClassGroupMemberEntity
import com.afrithecus.brainbox.api.classchat.entity.ClassGroupMessageEntity
import com.afrithecus.brainbox.api.classchat.entity.ClassGroupMessageHideEntity
import com.afrithecus.brainbox.api.classchat.entity.ClassGroupPollEntity
import com.afrithecus.brainbox.api.classchat.entity.ClassGroupPollVoteEntity
import com.afrithecus.brainbox.api.classchat.entity.ClassGroupReadEntity
import com.afrithecus.brainbox.api.classchat.repository.ClassGroupMemberRepository
import com.afrithecus.brainbox.api.classchat.repository.ClassGroupMessageHideRepository
import com.afrithecus.brainbox.api.classchat.repository.ClassGroupMessageRepository
import com.afrithecus.brainbox.api.classchat.repository.ClassGroupPollRepository
import com.afrithecus.brainbox.api.classchat.repository.ClassGroupPollVoteRepository
import com.afrithecus.brainbox.api.classchat.ws.ClassChatSocketHandler
import com.afrithecus.brainbox.api.classchat.repository.ClassGroupReadRepository
import com.afrithecus.brainbox.api.classchat.repository.ClassGroupRepository
import com.afrithecus.brainbox.api.classchat.web.ClassGroupMessagePayload
import com.afrithecus.brainbox.api.classchat.web.ClassGroupPayload
import com.afrithecus.brainbox.api.classchat.web.GradebookContributionPayload
import com.afrithecus.brainbox.api.classchat.web.GroupClassOptionPayload
import com.afrithecus.brainbox.api.classchat.web.GroupCreateOptionsPayload
import com.afrithecus.brainbox.api.classchat.web.GroupTeacherPayload
import com.afrithecus.brainbox.api.classchat.web.GroupUnreadSummaryPayload
import com.afrithecus.brainbox.api.classchat.web.MessageAttachmentPayload
import com.afrithecus.brainbox.api.classchat.web.PollFeedbackPayload
import com.afrithecus.brainbox.api.classchat.web.PollOptionPayload
import com.afrithecus.brainbox.api.classchat.web.PollVoterPayload
import com.afrithecus.brainbox.api.classchat.web.SendMessageRequest
import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.common.domain.GradeNormalizer
import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.homework.repository.HomeworkRepository
import com.afrithecus.brainbox.api.homework.repository.HomeworkSubmissionRepository
import com.afrithecus.brainbox.api.identity.AdminSchoolAccess
import com.afrithecus.brainbox.api.identity.AuditLogService
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubRole
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.learning.MaterialReferenceService
import com.afrithecus.brainbox.api.learning.MaterialShareGrantService
import com.afrithecus.brainbox.api.live.web.LivePollPayload
import com.afrithecus.brainbox.api.media.MediaService
import com.afrithecus.brainbox.api.messaging.PlatformSender
import com.afrithecus.brainbox.api.notification.model.NotificationPriority
import com.afrithecus.brainbox.api.notification.model.NotificationType
import com.afrithecus.brainbox.api.notification.model.NotificationUrgency
import com.afrithecus.brainbox.api.notification.repository.NotificationRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import tools.jackson.databind.ObjectMapper
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * Class-group chat (doc 04 §12 + docs/ongoing/api_class_group_chat_changes.md).
 *
 * A group is either CLASS-scoped (one class) or GRADE-scoped (one grade level, no class),
 * and its creator picks an audience (STUDENTS / TEACHERS / CLASS_TEACHERS / ALL) that decides
 * who else may see and join it. An ICT admin of the school can list every group, join and
 * contribute for moderation, and freeze/archive it with a reason; a frozen or archived group
 * is read-only for everyone until an admin reverses it. Identity, role, school and
 * membership always come from the token and the stored row, never from the request body.
 */
@Service
class ClassChatService(
    private val groupRepository: ClassGroupRepository,
    private val memberRepository: ClassGroupMemberRepository,
    private val messageRepository: ClassGroupMessageRepository,
    private val messageHideRepository: ClassGroupMessageHideRepository,
    private val pollRepository: ClassGroupPollRepository,
    private val pollVoteRepository: ClassGroupPollVoteRepository,
    private val readRepository: ClassGroupReadRepository,
    private val classRepository: TeacherClassRepository,
    private val membershipRepository: ClassMembershipRepository,
    private val learnerCounts: com.afrithecus.brainbox.api.classes.ClassLearnerCountService,
    private val userRepository: UserRepository,
    private val homeworkRepository: HomeworkRepository,
    private val submissionRepository: HomeworkSubmissionRepository,
    private val notificationRepository: NotificationRepository,
    private val notificationService: com.afrithecus.brainbox.api.notification.NotificationService,
    private val schoolRepository: SchoolRepository,
    private val mediaService: MediaService,
    private val adminAccess: AdminSchoolAccess,
    private val auditLogService: AuditLogService,
    private val socketHandler: ClassChatSocketHandler,
    private val mapper: ObjectMapper,
    private val clock: Clock,
    private val materialReferences: MaterialReferenceService,
    private val materialShareGrants: MaterialShareGrantService,
) {

    // ------------------------------------------------------ teacher surface

    /**
     * The groups a teacher may see: their own, the ones they joined, and the school groups
     * whose scope + audience open them to this teacher (grade groups and class groups the
     * creator explicitly opened to staff). The legacy client shape is preserved: a teacher
     * with no school on record still gets only the groups they created.
     */
    @Transactional
    fun groups(current: CurrentUser, teacherIdRaw: String): List<ClassGroupPayload> {
        requireSelf(current, teacherIdRaw)
        val viewer = user(current.userId)
        val brainbox = ensureBrainboxGroup()
        val schoolId = viewer.schoolId
        if (schoolId == null) {
            val own = groupRepository.findAllByTeacherIdOrderByUpdatedAtDesc(current.userId)
            return (listOfNotNull(brainbox) + own).distinctBy { it.id }.map { groupPayload(it, viewer) }
        }
        ensureSchoolGroups(schoolId)
        val schoolGroups = groupRepository.findAllBySchoolIdOrderByUpdatedAtDesc(schoolId)
        return (listOfNotNull(brainbox) + schoolGroups)
            .filter { teacherCanSee(viewer, it) }
            .map { groupPayload(it, viewer) }
    }

    /**
     * Aggregate unread counts for every group the caller can see. Cheap enough for
     * the topbar to refresh on navigation and after a read; the group list still
     * receives the same numbers on its own payload.
     */
    @Transactional
    fun unreadSummary(current: CurrentUser): GroupUnreadSummaryPayload {
        val rows = groups(current, current.userId.toString())
        val byGroup = rows.mapNotNull { row ->
            val count = row.unreadCount
            if (count > 0) row.id to count else null
        }.toMap()
        return GroupUnreadSummaryPayload(total = byGroup.values.sum(), byGroup = byGroup)
    }

    /** Classes and grades the create-group dialog may offer this teacher. */
    @Transactional(readOnly = true)
    fun createOptions(current: CurrentUser): GroupCreateOptionsPayload {
        val actor = user(current.userId)
        requireGroupCreator(actor)
        val schoolId = actor.schoolId
            ?: throw ApiException(ApiErrorCode.FORBIDDEN, "A teacher must belong to a school to create groups")
        val classes = classRepository.findAllBySchoolIdAndIsActiveTrueOrderByNameAsc(schoolId)
        val creatable = classes.filter { canCreateClassGroupFor(actor, it) }
        return GroupCreateOptionsPayload(
            classes = creatable.map {
                GroupClassOptionPayload(id = it.id.toString(), name = it.name, gradeLevel = it.gradeLevel)
            },
            grades = classes.map { it.gradeLevel.trim() }.filter { it.isNotEmpty() }.distinct().sorted(),
        )
    }

    @Transactional
    fun create(
        current: CurrentUser,
        teacherIdRaw: String,
        nameRaw: String,
        classIdRaw: String?,
        scopeRaw: String?,
        gradeLevelRaw: String?,
        audienceRaw: String?,
        memberIds: List<String>,
        descriptionRaw: String? = null,
    ): ClassGroupPayload {
        requireSelf(current, teacherIdRaw)
        val teacher = user(current.userId)
        requireGroupCreator(teacher)
        val name = nameRaw.trim()
        if (name.isEmpty()) throw invalidArgument("name must not be blank")
        if (name.length > 200) throw invalidArgument("name must be at most 200 characters")
        val scope = parseScope(scopeRaw)
        val audience = parseAudience(audienceRaw)
        val group = ClassGroupEntity().apply {
            this.scope = scope
            this.audience = audience
            this.teacherId = teacher.id
            teacherName = teacher.name
            this.name = name
            description = null
        }
        if (scope == SCOPE_CLASS) {
            val clazz = ownedClassForGroup(teacher, classIdRaw)
            group.classId = clazz.id
            group.gradeLevel = clazz.gradeLevel
            // A class carries its school; a legacy/seed class without one keeps the group school-less.
            group.schoolId = clazz.schoolId ?: teacher.schoolId
        } else {
            val schoolId = teacher.schoolId
                ?: throw ApiException(ApiErrorCode.FORBIDDEN, "A teacher must belong to a school to create a grade group")
            group.schoolId = schoolId
            group.gradeLevel = canonicalSchoolGrade(schoolId, gradeLevelRaw)
        }
        group.description = descriptionRaw?.trim()?.takeIf { it.isNotEmpty() } ?: generatedDescription(group)
        val saved = groupRepository.save(group)
        seedDescriptionMessage(saved, teacher, isSystem = false)
        replaceMembers(saved, memberIds)
        return groupPayload(saved, teacher)
    }

    @Transactional
    fun update(
        current: CurrentUser,
        groupIdRaw: String,
        nameRaw: String?,
        descriptionRaw: String?,
        isAnnouncementMode: Boolean?,
        audienceRaw: String?,
        memberIds: List<String>?,
    ): ClassGroupPayload {
        val actor = user(current.userId)
        val group = creatorGroup(actor, groupIdRaw)
        if (group.isSystem) throw ApiException(ApiErrorCode.FORBIDDEN, "Brainbox maintains this school group")
        requireWritable(group)
        nameRaw?.let {
            val name = it.trim()
            if (name.isEmpty()) throw invalidArgument("name must not be blank")
            if (name.length > 200) throw invalidArgument("name must be at most 200 characters")
            group.name = name
        }
        descriptionRaw?.let { group.description = it.trim().takeIf { text -> text.isNotEmpty() } }
        isAnnouncementMode?.let { group.isAnnouncementMode = it }
        audienceRaw?.let { group.audience = parseAudience(it) }
        if (memberIds != null) replaceMembers(group, memberIds)
        groupRepository.save(group)
        return groupPayload(group, actor)
    }

    @Transactional
    fun delete(current: CurrentUser, groupIdRaw: String) {
        val actor = user(current.userId)
        val group = groupById(groupIdRaw)
        if (group.isSystem) throw ApiException(ApiErrorCode.FORBIDDEN, "Brainbox maintains this school group")
        // An ICT admin moderates by freezing; deletion stays the creator's decision only.
        if (group.teacherId != actor.id) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Only the group's creator can delete it")
        }
        groupRepository.delete(group)
    }

    // ------------------------------------------------------ membership

    /**
     * Joins the caller as an explicit member when the group's audience (or the caller being
     * an ICT admin) allows it. Idempotent: joining twice keeps one membership row.
     */
    @Transactional
    fun join(current: CurrentUser, groupIdRaw: String): ClassGroupPayload {
        val viewer = user(current.userId)
        val group = groupById(groupIdRaw)
        if (group.teacherId == viewer.id || implicitSystemMember(viewer, group)) {
            return groupPayload(group, viewer)
        }
        requireWritable(group)
        when (viewer.role) {
            Role.ADMIN -> Unit // moderation: may join any school's group
            Role.STUDENT -> if (!studentCanSee(viewer, group)) {
                throw ApiException(ApiErrorCode.FORBIDDEN, "This group is not open to you")
            }
            Role.TEACHER -> {
                if (!isModerator(viewer, group)) {
                    if (group.schoolId == null || viewer.schoolId != group.schoolId) {
                        throw ApiException(ApiErrorCode.FORBIDDEN, "Not a group of your school")
                    }
                    if (!staffAudienceAllows(viewer, group.audience)) {
                        throw ApiException(ApiErrorCode.FORBIDDEN, "This group's audience does not include you")
                    }
                }
            }
            else -> throw ApiException(ApiErrorCode.FORBIDDEN, "Only staff and learners can join groups")
        }
        if (memberRepository.findByGroupIdAndMemberId(group.id, viewer.id) == null) {
            memberRepository.save(memberRow(group.id, viewer))
        }
        return groupPayload(group, viewer)
    }

    /** Leaves a group; the creator cannot leave their own group. Repeat-safe. */
    @Transactional
    fun leave(current: CurrentUser, groupIdRaw: String) {
        val viewer = user(current.userId)
        val group = groupById(groupIdRaw)
        if (group.teacherId == viewer.id) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "The creator cannot leave their own group")
        }
        if (implicitSystemMember(viewer, group)) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "You are automatically a member of this Brainbox group")
        }
        memberRepository.deleteByGroupIdAndMemberId(group.id, viewer.id)
    }

    // ------------------------------------------------------ messages

    @Transactional
    fun messages(current: CurrentUser, groupIdRaw: String, limitRaw: Int, before: Long?): List<ClassGroupMessagePayload> =
        messagesFor(current, readableGroup(current, groupIdRaw), limitRaw, before)

    /**
     * Socket-handshake authorization (ClassChatHandshakeInterceptor). A browser cannot set
     * an Authorization header on a WebSocket, so the handshake passes the bearer as a query
     * parameter; this method reuses the exact REST read gate so a socket can never widen
     * access. Inactive accounts are refused.
     */
    @Transactional(readOnly = true)
    fun mayRead(userId: UUID, groupId: UUID): Boolean {
        val viewer = userRepository.findById(userId).orElse(null) ?: return false
        if (!viewer.isActive) return false
        return runCatching {
            readableGroup(CurrentUser(userId = userId, role = viewer.role, subRole = viewer.subRole), groupId.toString())
        }.isSuccess
    }

    @Transactional
    fun send(
        current: CurrentUser,
        groupIdRaw: String,
        request: SendMessageRequest,
        replyTo: String?,
        isAnnouncement: Boolean,
        clientMessageId: String?,
    ): ClassGroupMessagePayload {
        val group = readableGroup(current, groupIdRaw)
        requireWritable(group)
        val saved = sendFor(current, group, request, replyTo, isAnnouncement, clientMessageId)
        socketHandler.broadcastMessage(group.id, saved)
        return saved
    }

    /**
     * Stop a poll. Only the poll author (the group creator under the current create
     * rule) or a group moderator may close it; members can still see the final tally.
     */
    @Transactional
    fun closePoll(current: CurrentUser, pollIdRaw: String): LivePollPayload {
        val viewer = user(current.userId)
        val poll = pollRepository.findById(parseUuid(pollIdRaw, "poll id")).orElse(null)
            ?: throw notFound("Poll not found")
        val group = readableGroup(current, poll.groupId.toString())
        requireWritable(group)
        if (poll.createdBy != viewer.id && group.teacherId != viewer.id && !isModerator(viewer, group)) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Only the poll author or a group moderator can close this poll")
        }
        if (poll.isActive) {
            poll.isActive = false
            pollRepository.save(poll)
        }
        return pollPayload(poll, viewer.id)
    }

    @Transactional
    fun setPinned(current: CurrentUser, groupIdRaw: String, messageIdRaw: String, pinned: Boolean) {
        val group = creatorGroup(user(current.userId), groupIdRaw)
        requireWritable(group)
        val message = ownedMessage(group, messageIdRaw)
        message.isPinned = pinned
        messageRepository.save(message)
    }

    /**
     * Edit the author's own message. The group creator cannot rewrite someone else's
     * words; moderation removes the message instead. An offline replay of the same
     * edit is harmless because the text is set to the same value.
     */
    @Transactional
    fun editMessage(current: CurrentUser, groupIdRaw: String, messageIdRaw: String, textRaw: String): ClassGroupMessagePayload {
        val group = readableGroup(current, groupIdRaw)
        requireWritable(group)
        val message = ownedMessage(group, messageIdRaw)
        if (message.senderId != current.userId) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "You can only edit your own message")
        }
        val text = textRaw.trim()
        if (text.isEmpty() && message.attachments.isNullOrBlank() && message.relatedMaterialId.isNullOrBlank()) {
            throw invalidArgument("A message needs text, an attachment or a shared material")
        }
        message.text = text
        message.editedAt = clock.instant()
        messageRepository.save(message)
        group.updatedAt = clock.instant()
        groupRepository.save(group)
        return messagePayload(message)
    }

    /**
     * [scope] = `me` hides the message for this viewer only; `everyone` removes the
     * shared row. An author may delete their own message and the group creator may
     * remove any message; an ordinary member can only hide it for themselves.
     */
    @Transactional
    fun deleteMessage(current: CurrentUser, groupIdRaw: String, messageIdRaw: String, scopeRaw: String = "everyone") {
        val group = readableGroup(current, groupIdRaw)
        requireWritable(group)
        val message = ownedMessage(group, messageIdRaw)
        val scope = scopeRaw.trim().lowercase()
        if (scope == "me") {
            if (messageHideRepository.findByMessageIdAndUserId(message.id, current.userId) == null) {
                messageHideRepository.save(ClassGroupMessageHideEntity().apply {
                    messageId = message.id
                    userId = current.userId
                })
            }
            return
        }
        if (scope != "everyone") throw invalidArgument("scope must be me or everyone")
        val isAuthor = message.senderId == current.userId
        val isCreator = group.teacherId == current.userId
        if (!isAuthor && !isCreator) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Only the author or group creator can delete this message")
        }
        // Repeat-safe: an offline delete replay of an already-deleted message is a no-op.
        messageHideRepository.deleteAllByMessageId(message.id)
        messageRepository.delete(message)
        materialShareGrants.revokeSource(message.id.toString())
        notificationRepository.deleteAllByDedupeKey("chat:" + group.id + ":" + message.id)
        socketHandler.broadcastDeleted(group.id, messageIdRaw)
    }

    @Transactional
    fun muteMember(current: CurrentUser, groupIdRaw: String, memberIdRaw: String, durationMinutes: Int) {
        val group = creatorGroup(user(current.userId), groupIdRaw)
        requireWritable(group)
        val member = memberRepository.findByGroupIdAndMemberId(group.id, parseUuid(memberIdRaw, "member id"))
            ?: throw notFound("Member not found")
        member.mutedUntil = if (durationMinutes <= 0) null else clock.instant().plus(Duration.ofMinutes(durationMinutes.toLong()))
        memberRepository.save(member)
    }

    @Transactional
    fun createPoll(
        current: CurrentUser,
        groupIdRaw: String,
        questionRaw: String,
        options: List<String>,
        clientPollId: String? = null,
    ): LivePollPayload {
        val group = creatorGroup(user(current.userId), groupIdRaw)
        requireWritable(group)
        val stableId = clientPollId?.trim()?.takeIf { it.isNotEmpty() }
        // Idempotent per clientPollId, scoped to the group. A global lookup made a
        // client id reused in another group return (or conflict with) that group's poll.
        if (stableId != null) {
            pollRepository.findByGroupIdAndClientId(group.id, stableId)?.let {
                return pollPayload(it, current.userId)
            }
        }
        val question = questionRaw.trim()
        if (question.isEmpty()) throw invalidArgument("question must not be blank")
        if (question.length > 200) throw invalidArgument("Poll question must be at most 200 characters")
        val cleaned = options.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleaned.size < 2) throw invalidArgument("A poll needs at least two options")
        if (cleaned.size > 6) throw invalidArgument("A poll can have at most six options")
        if (cleaned.any { it.length > 80 }) throw invalidArgument("A poll option must be at most 80 characters")
        val poll = pollRepository.save(ClassGroupPollEntity().apply {
            this.groupId = group.id
            createdBy = current.userId
            this.question = question
            this.options = mapper.writeValueAsString(cleaned)
            this.clientId = stableId
        })
        return pollPayload(poll, current.userId)
    }

    @Transactional(readOnly = true)
    fun teachers(current: CurrentUser, groupIdRaw: String): List<GroupTeacherPayload> {
        val group = readableGroup(current, groupIdRaw)
        if (group.scope == SCOPE_GRADE) {
            val rows = linkedSetOf<UUID>()
            rows += group.teacherId
            memberRepository.findAllByGroupIdOrderByMemberNameAsc(group.id)
                .mapNotNull { userRepository.findById(it.memberId).orElse(null) }
                .filter { it.role == Role.TEACHER }
                .forEach { rows += it.id }
            return rows.mapNotNull { userRepository.findById(it).orElse(null) }
                .map { teacherRow(it, group) }
        }
        val clazz = group.classId?.let { classRepository.findById(it).orElse(null) } ?: throw notFound("Class not found")
        val joinedTeachers = memberRepository.findAllByGroupIdOrderByMemberNameAsc(group.id)
            .mapNotNull { userRepository.findById(it.memberId).orElse(null) }
            .filter { it.role == Role.TEACHER && it.id != group.teacherId }
        val rows = listOf(
            GroupTeacherPayload(
                id = clazz.id.toString(),
                name = clazz.name,
                grade = GradeNormalizer.canonicalKey(clazz.gradeLevel) ?: 0,
                section = null,
                subject = clazz.subject,
                teacherId = clazz.teacherUserId?.toString() ?: "",
                teacherName = group.teacherName,
                schoolId = clazz.schoolId?.toString() ?: "",
                studentCount = learnerCounts.count(clazz.id),
                createdAt = clazz.createdAt.toEpochMilli(),
                isActive = clazz.isActive,
            ),
        ) + joinedTeachers.map { teacherRow(it, group) }
        return rows.distinctBy { it.teacherId }
    }

    @Transactional(readOnly = true)
    fun gradebookContributions(current: CurrentUser, groupIdRaw: String): List<GradebookContributionPayload> {
        val group = readableGroup(current, groupIdRaw)
        val classIds = when (group.scope) {
            SCOPE_GRADE -> {
                val schoolId = group.schoolId ?: return emptyList()
                classRepository.findAllBySchoolIdAndIsActiveTrueOrderByNameAsc(schoolId)
                    .filter { sameGrade(it.gradeLevel, group.gradeLevel) }
                    .map { it.id }
            }
            else -> listOfNotNull(group.classId)
        }
        return classIds.flatMap { classId ->
            homeworkRepository.findAllByClassIdOrderByDueDateDesc(classId).flatMap { homework ->
                submissionRepository.findAllByHomeworkId(homework.id).mapNotNull { submission ->
                    val grade = submission.grade ?: return@mapNotNull null
                    GradebookContributionPayload(
                        id = "contrib_" + submission.id,
                        classId = homework.classId.toString(),
                        teacherId = homework.teacherId.toString(),
                        assessmentId = homework.id,
                        assessmentType = "HOMEWORK",
                        studentId = submission.studentId.toString(),
                        studentName = userRepository.findById(submission.studentId).map { it.name }.orElse("Student"),
                        rawScore = grade,
                        maxScore = 100,
                        percentage = grade,
                        assessmentTitle = homework.title,
                        cbcStrandTag = submission.cbcStrandTag,
                        teacherNote = submission.feedback,
                        gradedAt = (submission.gradedAt ?: submission.updatedAt).toEpochMilli(),
                    )
                }
            }
        }
    }

    // ------------------------------------------------------ parent surface

    @Transactional(readOnly = true)
    fun groupsForChild(current: CurrentUser, childIdRaw: String): List<ClassGroupPayload> {
        val child = linkedChild(current, childIdRaw)
        val viewer = user(current.userId)
        return studentGroups(child.id).map { groupPayload(it, viewer) }
    }

    @Transactional
    fun parentMessages(current: CurrentUser, groupIdRaw: String, limitRaw: Int, before: Long?): List<ClassGroupMessagePayload> =
        messagesFor(current, readableGroup(current, groupIdRaw), limitRaw, before)

    @Transactional
    fun markRead(current: CurrentUser, groupIdRaw: String) {
        val group = readableGroup(current, groupIdRaw)
        markReadFor(group, current.userId)
    }

    @Transactional
    fun votePoll(current: CurrentUser, pollIdRaw: String, optionIndex: Int) {
        val poll = pollRepository.findById(parseUuid(pollIdRaw, "poll id")).orElse(null) ?: throw notFound("Poll not found")
        val group = readableGroup(current, poll.groupId.toString())
        requireWritable(group)
        if (!poll.isActive) throw invalidArgument("This poll is closed")
        castVote(poll, current.userId, optionIndex)
    }

    // ------------------------------------------------------ student surface

    @Transactional(readOnly = true)
    fun groupsForStudent(current: CurrentUser): List<ClassGroupPayload> {
        val viewer = user(current.userId)
        viewer.schoolId?.let { ensureSchoolGroups(it) }
        return studentGroups(current.userId).map { groupPayload(it, viewer) }
    }

    @Transactional
    fun studentMessages(current: CurrentUser, groupIdRaw: String, limitRaw: Int, before: Long?): List<ClassGroupMessagePayload> =
        messagesFor(current, readableGroup(current, groupIdRaw), limitRaw, before)

    // ------------------------------------------------------ admin moderation

    /** Every group of the school, for the ICT admin's moderation screen. */
    @Transactional
    fun adminGroups(current: CurrentUser, schoolIdRaw: String): List<ClassGroupPayload> {
        val schoolId = requireSchoolId(schoolIdRaw)
        val actor = adminAccess.require(current, schoolId)
        ensureSchoolGroups(schoolId)
        return groupRepository.findAllBySchoolIdOrderByUpdatedAtDesc(schoolId)
            .map { groupPayload(it, actor) }
    }

    /** Freeze/unfreeze a group. A freeze requires a reason and is reversible. */
    @Transactional
    fun adminFreeze(current: CurrentUser, schoolIdRaw: String, groupIdRaw: String, isFrozen: Boolean, reasonRaw: String?): ClassGroupPayload {
        val schoolId = requireSchoolId(schoolIdRaw)
        val actor = adminAccess.require(current, schoolId)
        val group = schoolGroup(schoolId, groupIdRaw)
        val reason = reasonRaw?.trim()?.takeIf { it.isNotEmpty() }
        if (isFrozen && reason == null) throw invalidArgument("A freeze reason is required")
        group.isFrozen = isFrozen
        group.frozenReason = if (isFrozen) reason else null
        group.frozenBy = if (isFrozen) actor.id else null
        group.frozenAt = if (isFrozen) clock.instant() else null
        groupRepository.save(group)
        auditLogService.record(
            schoolId,
            actor,
            (if (isFrozen) "Froze group \"" else "Unfroze group \"") + group.name + "\"" +
                (if (isFrozen) ": " + reason else ""),
        )
        return groupPayload(group, actor)
    }

    /** Term archive/unarchive: read-only while archived, reversible by the admin. */
    @Transactional
    fun adminArchive(
        current: CurrentUser,
        schoolIdRaw: String,
        groupIdRaw: String,
        isArchived: Boolean,
        termLabelRaw: String?,
        reasonRaw: String?,
    ): ClassGroupPayload {
        val schoolId = requireSchoolId(schoolIdRaw)
        val actor = adminAccess.require(current, schoolId)
        val group = schoolGroup(schoolId, groupIdRaw)
        val termLabel = termLabelRaw?.trim()?.takeIf { it.isNotEmpty() }
        if (isArchived && termLabel == null) throw invalidArgument("A term label is required to archive a group")
        group.isArchived = isArchived
        group.archivedAt = if (isArchived) clock.instant() else null
        group.archiveTermLabel = if (isArchived) termLabel else null
        group.archiveReason = if (isArchived) reasonRaw?.trim()?.takeIf { it.isNotEmpty() } else null
        groupRepository.save(group)
        auditLogService.record(
            schoolId,
            actor,
            (if (isArchived) "Archived group \"" else "Unarchived group \"") + group.name + "\"" +
                (if (isArchived && termLabel != null) " for " + termLabel else ""),
        )
        return groupPayload(group, actor)
    }

    // ------------------------------------------------------ platform console

    /** Platform-admin list across every school plus the global teachers community. */
    @Transactional
    fun consoleGroups(current: CurrentUser, schoolIdRaw: String?, scopeRaw: String?, queryRaw: String?): List<ClassGroupPayload> {
        val actor = requirePlatformAdmin(current)
        ensureBrainboxGroup()
        val schoolId = schoolIdRaw?.trim()?.takeIf { it.isNotEmpty() }?.let { requireSchoolId(it) }
        if (schoolId != null) ensureSchoolGroups(schoolId)
        val scope = scopeRaw?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        val query = queryRaw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        val rows = if (schoolId != null) {
            groupRepository.findAllBySchoolIdOrderByUpdatedAtDesc(schoolId) + listOfNotNull(ensureBrainboxGroup())
        } else {
            groupRepository.findAllByOrderByUpdatedAtDesc()
        }
        return rows
            .filter { scope == null || it.scope == scope }
            .filter { query == null || it.name.lowercase().contains(query) || it.teacherName.lowercase().contains(query) }
            .distinctBy { it.id }
            .map { groupPayload(it, actor) }
    }

    @Transactional
    fun consoleFreeze(current: CurrentUser, groupIdRaw: String, isFrozen: Boolean, reasonRaw: String?): ClassGroupPayload {
        val actor = requirePlatformAdmin(current)
        val group = groupById(groupIdRaw)
        val reason = reasonRaw?.trim()?.takeIf { it.isNotEmpty() }
        if (isFrozen && reason == null) throw invalidArgument("A freeze reason is required")
        group.isFrozen = isFrozen
        group.frozenReason = if (isFrozen) reason else null
        group.frozenBy = if (isFrozen) actor.id else null
        group.frozenAt = if (isFrozen) clock.instant() else null
        groupRepository.save(group)
        auditLogService.recordPlatform(
            actor,
            (if (isFrozen) "Froze group \"" else "Unfroze group \"") + group.name + "\"" +
                (if (isFrozen) ": " + reason else ""),
            target = group.id.toString(),
        )
        return groupPayload(group, actor)
    }

    @Transactional
    fun consoleArchive(
        current: CurrentUser,
        groupIdRaw: String,
        isArchived: Boolean,
        termLabelRaw: String?,
        reasonRaw: String?,
    ): ClassGroupPayload {
        val actor = requirePlatformAdmin(current)
        val group = groupById(groupIdRaw)
        val termLabel = termLabelRaw?.trim()?.takeIf { it.isNotEmpty() }
        if (isArchived && termLabel == null) throw invalidArgument("A term label is required to archive a group")
        group.isArchived = isArchived
        group.archivedAt = if (isArchived) clock.instant() else null
        group.archiveTermLabel = if (isArchived) termLabel else null
        group.archiveReason = if (isArchived) reasonRaw?.trim()?.takeIf { it.isNotEmpty() } else null
        groupRepository.save(group)
        auditLogService.recordPlatform(
            actor,
            (if (isArchived) "Archived group \"" else "Unarchived group \"") + group.name + "\"" +
                (if (isArchived && termLabel != null) " for " + termLabel else ""),
            target = group.id.toString(),
        )
        return groupPayload(group, actor)
    }

    private fun requirePlatformAdmin(current: CurrentUser): UserEntity {
        val actor = user(current.userId)
        if (actor.role != Role.ADMIN) throw ApiException(ApiErrorCode.FORBIDDEN, "Platform admin only")
        return actor
    }

    // ------------------------------------------------------ attachments

    fun attachment(file: MultipartFile): MessageAttachmentPayload {
        val stored = mediaService.store(file, allowDocuments = true)
        return MessageAttachmentPayload(
            url = stored.url,
            type = attachmentType(file.contentType ?: "", stored.mediaType),
            fileName = file.originalFilename,
            fileSize = file.size,
        )
    }

    // ------------------------------------------------------------ internals

    private fun messagesFor(current: CurrentUser, group: ClassGroupEntity, limitRaw: Int, before: Long?): List<ClassGroupMessagePayload> {
        val limit = limitRaw.coerceIn(1, 100)
        val hidden = messageHideRepository.findAllByUserId(current.userId).map { it.messageId }.toSet()
        val rows = messageRepository.findAllByGroupIdOrderByCreatedAtDesc(group.id)
            .filter { it.id !in hidden }
            .filter { before == null || it.createdAt.toEpochMilli() < before }
            .take(limit)
        markReadFor(group, current.userId)
        return rows.map { messagePayload(it, current.userId) }
    }

    private fun sendFor(
        current: CurrentUser,
        group: ClassGroupEntity,
        request: SendMessageRequest,
        replyTo: String?,
        isAnnouncement: Boolean,
        clientMessageId: String?,
    ): ClassGroupMessagePayload {
        val sender = user(current.userId)
        if (group.isAnnouncementMode && sender.role != Role.TEACHER && sender.role != Role.ADMIN) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "This group is announcements-only")
        }
        memberRepository.findByGroupIdAndMemberId(group.id, sender.id)?.let { member ->
            if (member.mutedUntil?.isAfter(clock.instant()) == true) {
                throw ApiException(ApiErrorCode.FORBIDDEN, "You are muted in this group")
            }
        }
        val stableId = clientMessageId?.trim()?.takeIf { it.isNotEmpty() }
        if (stableId != null) {
            messageRepository.findByGroupIdAndClientMessageId(group.id, stableId)?.let {
                return messagePayload(it, current.userId)
            }
        }
        val text = request.text.trim()
        val attachments = reconcilePollAttachments(group, request.attachments.orEmpty())
        val relatedMaterialId = materialReferences.normalize(sender, request.relatedMaterialId)
        if (text.isEmpty() && attachments.isEmpty() && relatedMaterialId == null) {
            throw invalidArgument("A message needs text, an attachment or a shared material")
        }
        val replyToId = replyTo?.takeIf { it.isNotBlank() }?.let { parseUuid(it, "replyTo") }
        if (replyToId != null) {
            val parent = messageRepository.findById(replyToId).orElse(null)
            if (parent == null || parent.groupId != group.id) throw notFound("Reply target not found")
        }
        val saved = messageRepository.save(ClassGroupMessageEntity().apply {
            this.groupId = group.id
            senderId = sender.id
            senderName = sender.name
            senderRole = apiRole(sender)
            this.text = text
            this.replyToId = replyToId
            this.isAnnouncement = isAnnouncement
            this.attachments = mapper.writeValueAsString(attachments)
            this.clientMessageId = stableId
            this.relatedMaterialId = relatedMaterialId
        })
        if (relatedMaterialId != null) {
            materialShareGrants.grantToGroup(relatedMaterialId, group.id, saved.id.toString(), "CLASS_MESSAGE")
            // Also grant to the current audience. The group grant covers future readers
            // whose membership is explicit; this user grant covers implicit class/grade
            // members and parents that MaterialAccessService cannot derive by itself.
            materialShareGrants.grantToUsers(
                relatedMaterialId,
                recipientsFor(group, sender),
                saved.id.toString(),
                "CLASS_MESSAGE",
            )
        }
        group.updatedAt = clock.instant()
        groupRepository.save(group)
        markReadFor(group, sender.id)
        fanOut(group, saved, sender)
        return messagePayload(saved, sender.id)
    }

    /**
     * An offline poll create queues the client poll id, and the message that carries
     * the poll is queued next with that id as the attachment URL. On replay the poll
     * row exists under a server UUID, so resolve the client id before the message is
     * stored; otherwise the poll never enriches (the attachment URL is not a UUID)
     * and refresh shows zero votes forever.
     */
    private fun reconcilePollAttachments(
        group: ClassGroupEntity,
        attachments: List<MessageAttachmentPayload>,
    ): List<MessageAttachmentPayload> = attachments.map { attachment ->
        if (!attachment.type.equals("POLL", ignoreCase = true)) return@map attachment
        val alreadyServerId = runCatching { UUID.fromString(attachment.url) }.getOrNull()
        if (alreadyServerId != null) return@map attachment
        val poll = pollRepository.findByGroupIdAndClientId(group.id, attachment.url)
            ?: throw invalidArgument("Poll not found for this message")
        val payload = pollPayload(poll, poll.createdBy)
        attachment.copy(
            url = poll.id.toString(),
            pollOptions = payload.options.mapIndexed { index, text ->
                PollOptionPayload(
                    id = index.toString(),
                    text = text,
                    votes = payload.votes[index] ?: 0,
                    isSelectedByMe = false,
                )
            },
            createdBy = poll.createdBy.toString(),
            totalVotes = payload.totalVotes,
            isActive = poll.isActive,
        )
    }

    private fun fanOut(group: ClassGroupEntity, message: ClassGroupMessageEntity, sender: UserEntity) {
        val recipients = recipientsFor(group, sender)
        if (recipients.isEmpty()) return
        val route = "class_group_chat/" + group.id + "/" + URLEncoder.encode(group.name, StandardCharsets.UTF_8)
        val preview = when {
            message.text.isNotBlank() -> message.text
            message.relatedMaterialId != null -> "Shared a learning material"
            message.attachments?.contains("\"POLL\"") == true -> "Created a poll"
            else -> "Attachment"
        }
        val body = sender.name + ": " + preview
        // One batch write/push decision for the whole audience. The previous loop did
        // a dedupe SELECT and a settings SELECT per member, which is the group-size
        // N+1 this fan-out is meant to avoid.
        notificationService.notifyUsers(
            userIds = recipients,
            title = group.name,
            message = body,
            type = NotificationType.MESSAGE,
            urgency = NotificationUrgency.NORMAL,
            priority = NotificationPriority.NORMAL,
            actionRoute = route,
            actionLabel = "Open chat",
            metadata = mapOf("groupId" to group.id.toString(), "messageId" to message.id.toString()),
            dedupeKey = "chat:" + group.id + ":" + message.id,
        )
    }

    /** Everyone who should receive a message in [group], excluding its sender. */
    private fun recipientsFor(group: ClassGroupEntity, sender: UserEntity): MutableSet<UUID> {
        val recipients = linkedSetOf<UUID>()
        recipients += group.teacherId
        memberRepository.findAllByGroupIdOrderByMemberNameAsc(group.id).forEach { recipients += it.memberId }
        when (group.scope) {
            SCOPE_BRAINBOX -> {
                userRepository.findAllByRoleAndIsActiveTrue(Role.TEACHER).forEach { recipients += it.id }
            }
            SCOPE_SCHOOL -> {
                group.schoolId?.let { schoolId ->
                    val schoolUsers = userRepository.findAllBySchoolIdAndIsActiveTrueOrderByNameAsc(schoolId)
                    when (group.audience) {
                        AUDIENCE_TEACHERS -> schoolUsers.filter { it.role == Role.TEACHER }.forEach { recipients += it.id }
                        AUDIENCE_ALL -> schoolUsers.forEach { recipients += it.id }
                    }
                }
            }
            SCOPE_CLASS -> group.classId?.let { classId ->
                membershipRepository.findAllByClassId(classId).forEach { recipients += it.studentId }
            }
            SCOPE_GRADE -> {
                val schoolId = group.schoolId
                val grade = group.gradeLevel
                if (schoolId != null && grade != null) {
                    val staffInAudience = group.audience == AUDIENCE_TEACHERS || group.audience == AUDIENCE_CLASS_TEACHERS || group.audience == AUDIENCE_ALL
                    val studentsInAudience = group.audience == AUDIENCE_STUDENTS || group.audience == AUDIENCE_ALL
                    val schoolUsers = userRepository.findAllBySchoolIdAndIsActiveTrueOrderByNameAsc(schoolId)
                    if (studentsInAudience) {
                        val gradeClassIds = classRepository.findAllBySchoolIdAndIsActiveTrueOrderByNameAsc(schoolId)
                            .filter { sameGrade(it.gradeLevel, grade) }
                            .map { it.id }
                            .toSet()
                        val studentIdsInGrade = gradeClassIds
                            .flatMap { classId -> membershipRepository.findAllByClassId(classId).map { it.studentId } }
                            .toSet()
                        schoolUsers
                            .filter { it.role == Role.STUDENT && (it.id in studentIdsInGrade || sameGrade(it.gradeLevel, grade)) }
                            .forEach { recipients += it.id }
                    }
                    if (staffInAudience) {
                        schoolUsers
                            .filter { it.role == Role.TEACHER && staffAudienceAllows(it, group.audience) }
                            .forEach { recipients += it.id }
                    }
                }
            }
        }
        recipients.toList().forEach { studentId ->
            userRepository.findByParentUserId(studentId).forEach { recipients += it.id }
        }
        recipients.remove(sender.id)
        return recipients
    }

    private fun markReadFor(group: ClassGroupEntity, userId: UUID) {
        val row = readRepository.findByGroupIdAndUserId(group.id, userId)
        if (row == null) {
            readRepository.save(ClassGroupReadEntity().apply {
                groupId = group.id
                this.userId = userId
                lastReadAt = clock.instant()
            })
        } else {
            row.lastReadAt = clock.instant()
            readRepository.save(row)
        }
        notificationService.markReadByDedupePrefix(userId, "chat:" + group.id + ":")
    }

    private fun castVote(poll: ClassGroupPollEntity, userId: UUID, optionIndex: Int) {
        val options = parseStringList(poll.options)
        if (optionIndex < 0 || optionIndex >= options.size) throw invalidArgument("optionIndex is out of range")
        val existing = pollVoteRepository.findByPollIdAndUserId(poll.id, userId)
        if (existing == null) {
            pollVoteRepository.save(ClassGroupPollVoteEntity().apply {
                pollId = poll.id
                this.userId = userId
                this.optionIndex = optionIndex
            })
        } else {
            existing.optionIndex = optionIndex
            existing.votedAt = clock.instant()
            pollVoteRepository.save(existing)
        }
    }

    private fun groupPayload(group: ClassGroupEntity, viewer: UserEntity): ClassGroupPayload {
        val last = messageRepository.findFirstByGroupIdOrderByCreatedAtDesc(group.id)
        val since = readRepository.findByGroupIdAndUserId(group.id, viewer.id)?.lastReadAt ?: Instant.EPOCH
        val unread = messageRepository.countByGroupIdAndCreatedAtAfterAndSenderIdNot(group.id, since, viewer.id)
        val muted = if (viewer.id == group.teacherId) {
            group.teacherMutedUntil?.isAfter(clock.instant()) == true
        } else {
            memberRepository.findByGroupIdAndMemberId(group.id, viewer.id)?.mutedUntil?.isAfter(clock.instant()) == true
        }
        val explicitMember = viewer.id != group.teacherId &&
            memberRepository.findByGroupIdAndMemberId(group.id, viewer.id) != null
        val implicit = implicitSystemMember(viewer, group)
        val member = explicitMember || implicit
        val moderator = isModerator(viewer, group)
        val canJoin = viewer.id != group.teacherId && !member && !moderator &&
            !group.isFrozen && !group.isArchived && canJoinAudience(viewer, group)
        return ClassGroupPayload(
            id = group.id.toString(),
            name = group.name,
            memberCount = systemMemberCount(group) ?: memberRepository.countByGroupId(group.id).toInt(),
            teacherName = group.teacherName,
            classId = group.classId?.toString() ?: "",
            description = group.description,
            unreadCount = unread.toInt(),
            isMuted = muted,
            isAnnouncementMode = group.isAnnouncementMode,
            lastMessage = last?.text?.takeIf { it.isNotBlank() } ?: last?.attachments?.let { "Attachment" },
            lastMessageTime = last?.createdAt?.toEpochMilli(),
            scope = group.scope,
            gradeLevel = group.gradeLevel,
            audience = group.audience,
            iconUrl = if (group.isSystem && group.scope == SCOPE_SCHOOL) schoolLogoUrl(group.schoolId) else null,
            teacherId = group.teacherId.toString(),
            isFrozen = group.isFrozen,
            frozenReason = group.frozenReason,
            frozenAt = group.frozenAt?.toEpochMilli(),
            isArchived = group.isArchived,
            archivedAt = group.archivedAt?.toEpochMilli(),
            termLabel = group.archiveTermLabel,
            isCreator = group.teacherId == viewer.id,
            isMember = member,
            canJoin = canJoin,
            canDelete = group.teacherId == viewer.id && !group.isSystem,
            canModerate = moderator,
            isSystem = group.isSystem,
            systemNote = if (group.isSystem) group.description else null,
            messageCount = messageRepository.countByGroupId(group.id).toInt(),
        )
    }

    private fun messagePayload(message: ClassGroupMessageEntity, viewerId: UUID? = null): ClassGroupMessagePayload =
        ClassGroupMessagePayload(
            id = message.id.toString(),
            groupId = message.groupId.toString(),
            senderId = message.senderId.toString(),
            senderName = message.senderName,
            senderRole = message.senderRole,
            text = message.text,
            clientMessageId = message.clientMessageId,
            timestamp = message.createdAt.toEpochMilli(),
            isPinned = message.isPinned,
            attachments = parseAttachments(message.attachments).map { attachment ->
                if (viewerId != null && attachment.type.equals("POLL", ignoreCase = true)) {
                    enrichPollAttachment(attachment, viewerId)
                } else {
                    attachment
                }
            },
            replyToId = message.replyToId?.toString(),
            isAnnouncement = message.isAnnouncement,
            relatedMaterialId = message.relatedMaterialId,
            editedAt = message.editedAt?.toEpochMilli(),
        )

    /**
     * Replace the client-supplied zero counts on a poll attachment with the live
     * tally. The attachment is written once when the poll message is created; votes
     * live in their own table, so a read that does not rehydrate them shows a poll
     * that resets to zero after every refresh.
     */
    private fun enrichPollAttachment(attachment: MessageAttachmentPayload, viewerId: UUID): MessageAttachmentPayload {
        val pollId = runCatching { UUID.fromString(attachment.url) }.getOrNull() ?: return attachment
        val poll = pollRepository.findById(pollId).orElse(null) ?: return attachment
        val payload = pollPayload(poll, viewerId)
        return attachment.copy(
            pollOptions = payload.options.mapIndexed { index, text ->
                PollOptionPayload(
                    id = index.toString(),
                    text = text,
                    votes = payload.votes[index] ?: 0,
                    isSelectedByMe = payload.myVoteIndex == index,
                )
            },
            createdBy = payload.createdBy,
            totalVotes = payload.totalVotes,
            isActive = payload.isActive,
        )
    }

    private fun pollPayload(poll: ClassGroupPollEntity, viewerId: UUID): LivePollPayload {
        val options = parseStringList(poll.options)
        val votes = pollVoteRepository.findAllByPollId(poll.id)
        val counts = votes.groupingBy { it.optionIndex }.eachCount()
        val voteMap = LinkedHashMap<Int, Int>()
        options.indices.forEach { voteMap[it] = counts[it] ?: 0 }
        val resultMap = LinkedHashMap<String, Int>()
        options.forEachIndexed { index, option -> resultMap[option] = counts[index] ?: 0 }
        return LivePollPayload(
            id = poll.id.toString(),
            classId = poll.groupId.toString(),
            question = poll.question,
            options = options,
            votes = voteMap,
            results = resultMap,
            isActive = poll.isActive,
            createdBy = poll.createdBy.toString(),
            createdAt = poll.createdAt.toEpochMilli(),
            myVoteIndex = votes.firstOrNull { it.userId == viewerId }?.optionIndex,
            totalVotes = votes.size,
        )
    }

    /**
     * Creator-only feedback for a group poll: aggregate counts, who voted for what,
     * and who in the group audience has not voted. The poll message itself shows the
     * tally to everyone; this view adds the accountability list the author needs.
     */
    @Transactional(readOnly = true)
    fun pollFeedback(current: CurrentUser, groupIdRaw: String, pollIdRaw: String): PollFeedbackPayload {
        val viewer = user(current.userId)
        val group = readableGroup(current, groupIdRaw)
        val poll = pollRepository.findById(parseUuid(pollIdRaw, "poll id")).orElse(null)
            ?: throw notFound("Poll not found")
        if (poll.groupId != group.id) throw notFound("Poll not found")
        if (poll.createdBy != viewer.id && group.teacherId != viewer.id && !isModerator(viewer, group)) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Only the poll author or a group moderator can view poll feedback")
        }
        val audience = recipientsFor(group, viewer).toMutableSet()
        audience += poll.createdBy
        audience += viewer.id
        val votes = pollVoteRepository.findAllByPollId(poll.id)
        val voterByUser = votes.associateBy { it.userId }
        val people = userRepository.findAllById(audience + votes.map { it.userId })
            .associateBy { it.id }
        val options = parseStringList(poll.options)
        fun row(id: UUID, optionIndex: Int?): PollVoterPayload = PollVoterPayload(
            userId = id.toString(),
            name = people[id]?.name.orEmpty(),
            optionIndex = optionIndex,
            optionText = optionIndex?.let { options.getOrNull(it) },
        )
        val voters = votes
            .filter { it.userId in audience }
            .map { row(it.userId, it.optionIndex) }
            .sortedBy { it.name.lowercase() }
        val nonVoters = audience
            .filter { it !in voterByUser }
            .map { row(it, null) }
            .sortedBy { it.name.lowercase() }
        return PollFeedbackPayload(
            poll = pollPayload(poll, viewer.id),
            voters = voters,
            nonVoters = nonVoters,
            audienceSize = audience.size,
        )
    }

    private fun parseAttachments(json: String?): List<MessageAttachmentPayload> {
        if (json.isNullOrBlank()) return emptyList()
        val node = runCatching { mapper.readTree(json) }.getOrNull() ?: return emptyList()
        if (!node.isArray) return emptyList()
        return (0 until node.size()).mapNotNull { index ->
            val item = node.get(index)
            val url = item.get("url")?.asString() ?: return@mapNotNull null
            val pollOptions = item.get("pollOptions")?.takeIf { it.isArray }?.let { array ->
                (0 until array.size()).map { optionIndex ->
                    val option = array.get(optionIndex)
                    PollOptionPayload(
                        id = option.get("id")?.asString() ?: optionIndex.toString(),
                        text = option.get("text")?.asString() ?: "",
                        votes = option.get("votes")?.intValue() ?: 0,
                        isSelectedByMe = option.get("isSelectedByMe")?.asBoolean() ?: false,
                    )
                }
            }
            MessageAttachmentPayload(
                url = url,
                type = item.get("type")?.asString() ?: "FILE",
                fileName = item.get("fileName")?.asString(),
                fileSize = item.get("fileSize")?.longValue(),
                durationMs = item.get("durationMs")?.longValue(),
                pollOptions = pollOptions,
                createdBy = item.get("createdBy")?.asString(),
                totalVotes = item.get("totalVotes")?.intValue() ?: 0,
                isActive = item.get("isActive")?.asBoolean() ?: true,
            )
        }
    }

    /** Replaces the explicit member rows; every id is re-validated against the group's scope. */
    private fun replaceMembers(group: ClassGroupEntity, memberIds: List<String>) {
        memberRepository.deleteAllByGroupId(group.id)
        memberIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct().forEach { raw ->
            val member = user(parseUuid(raw, "member id"))
            requireMemberEligible(group, member)
            memberRepository.save(memberRow(group.id, member))
        }
    }

    private fun memberRow(groupId: UUID, member: UserEntity) = ClassGroupMemberEntity().apply {
        this.groupId = groupId
        memberId = member.id
        memberName = member.name
        memberRole = apiRole(member)
    }

    private fun requireMemberEligible(group: ClassGroupEntity, member: UserEntity) {
        if (group.schoolId != null && member.schoolId != null && group.schoolId != member.schoolId) {
            throw invalidArgument(member.name + " is not in this school")
        }
        when (member.role) {
            Role.STUDENT -> {
                if (group.scope == SCOPE_CLASS) {
                    if (group.classId == null || !studentInClass(member.id, group.classId!!)) {
                        throw invalidArgument(member.name + " is not a learner in this class")
                    }
                } else if (!sameGrade(gradeOfStudent(member.id), group.gradeLevel)) {
                    throw invalidArgument(member.name + " is not a learner in this grade")
                }
            }
            Role.TEACHER -> {
                val moderator = member.id == group.teacherId || (member.role == Role.TEACHER && member.subRole == SubRole.ICT_ADMIN)
                if (!moderator && !staffAudienceAllows(member, group.audience)) {
                    throw invalidArgument(member.name + " is outside this group's audience")
                }
            }
            else -> throw invalidArgument("Only learners and teachers can be group members")
        }
    }

    /** Groups a student belongs to: their class/grade groups plus explicit memberships. */
    private fun studentGroups(studentId: UUID): List<ClassGroupEntity> {
        val student = user(studentId)
        val schoolId = student.schoolId ?: return memberRepository.findAllByMemberId(studentId)
            .mapNotNull { groupRepository.findById(it.groupId).orElse(null) }
            .distinctBy { it.id }
        return groupRepository.findAllBySchoolIdOrderByUpdatedAtDesc(schoolId)
            .filter { studentCanSee(student, it) }
    }

    private fun studentCanSee(student: UserEntity, group: ClassGroupEntity): Boolean {
        if (memberRepository.findByGroupIdAndMemberId(group.id, student.id) != null) return true
        return when (group.scope) {
            SCOPE_CLASS -> group.classId != null && studentInClass(student.id, group.classId!!)
            SCOPE_GRADE -> {
                (group.audience == AUDIENCE_STUDENTS || group.audience == AUDIENCE_ALL) &&
                    sameGrade(gradeOfStudent(student.id), group.gradeLevel)
            }
            SCOPE_SCHOOL -> (group.audience == AUDIENCE_STUDENTS || group.audience == AUDIENCE_ALL) &&
                group.schoolId != null && group.schoolId == student.schoolId
            else -> false
        }
    }

    private fun readableGroup(current: CurrentUser, groupIdRaw: String): ClassGroupEntity {
        val group = groupById(groupIdRaw)
        val viewer = user(current.userId)
        val allowed = when (viewer.role) {
            Role.ADMIN -> true
            Role.STUDENT -> studentCanSee(viewer, group)
            Role.PARENT -> userRepository.findByParentUserId(viewer.id).any { studentCanSee(it, group) }
            else -> group.teacherId == viewer.id ||
                isModerator(viewer, group) ||
                memberRepository.findByGroupIdAndMemberId(group.id, viewer.id) != null ||
                ((group.scope == SCOPE_SCHOOL || group.scope == SCOPE_BRAINBOX) && teacherCanSee(viewer, group))
        }
        if (!allowed) throw ApiException(ApiErrorCode.FORBIDDEN, "Not a member of this group")
        return group
    }

    /** The creator-only handle used for edit/delete/pin/mute/poll actions. */
    private fun creatorGroup(actor: UserEntity, groupIdRaw: String): ClassGroupEntity {
        val group = groupById(groupIdRaw)
        if (group.teacherId != actor.id) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Only the group's creator can do that")
        }
        return group
    }

    private fun teacherCanSee(viewer: UserEntity, group: ClassGroupEntity): Boolean {
        if (isModerator(viewer, group)) return true
        if (group.teacherId == viewer.id) return true
        if (memberRepository.findByGroupIdAndMemberId(group.id, viewer.id) != null) return true
        if (viewer.role != Role.TEACHER) return false
        if (group.isArchived) return false
        if (group.scope == SCOPE_BRAINBOX) return true
        if (group.schoolId == null || viewer.schoolId != group.schoolId) return false
        if (group.scope == SCOPE_SCHOOL) {
            return group.audience == AUDIENCE_TEACHERS || group.audience == AUDIENCE_ALL
        }
        return staffAudienceAllows(viewer, group.audience)
    }

    /** Whether the caller may join right now (used by the payload's canJoin flag). */
    private fun canJoinAudience(viewer: UserEntity, group: ClassGroupEntity): Boolean = when (viewer.role) {
        Role.ADMIN -> true
        Role.TEACHER -> group.scope == SCOPE_BRAINBOX ||
            isModerator(viewer, group) ||
            (group.schoolId != null && viewer.schoolId == group.schoolId && staffAudienceAllows(viewer, group.audience))
        Role.STUDENT -> studentCanSee(viewer, group)
        else -> false
    }

    private fun staffAudienceAllows(actor: UserEntity, audience: String): Boolean = when (audience) {
        AUDIENCE_TEACHERS -> true
        AUDIENCE_CLASS_TEACHERS -> actor.subRole == SubRole.CTEACHER || actor.subRole == SubRole.GRADE_COORDINATOR
        AUDIENCE_ALL -> true
        else -> false // STUDENTS: staff join only as the creator or an admin moderator
    }

    private fun isModerator(actor: UserEntity, group: ClassGroupEntity): Boolean {
        if (actor.role == Role.ADMIN) return true
        return actor.role == Role.TEACHER &&
            actor.subRole == SubRole.ICT_ADMIN &&
            actor.schoolId != null &&
            actor.schoolId == group.schoolId
    }

    private fun requireGroupCreator(actor: UserEntity) {
        if (actor.role != Role.TEACHER || actor.subRole == SubRole.ICT_ADMIN) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Only teachers can create groups")
        }
    }

    private fun requireWritable(group: ClassGroupEntity) {
        if (group.isFrozen) {
            val reason = group.frozenReason?.trim().orEmpty()
            throw ApiException(
                ApiErrorCode.FORBIDDEN,
                if (reason.isEmpty()) "This group is frozen by a school admin" else "This group is frozen: " + reason,
            )
        }
        if (group.isArchived) {
            val label = group.archiveTermLabel.orEmpty()
            throw ApiException(
                ApiErrorCode.FORBIDDEN,
                if (label.isEmpty()) "This group is archived and read-only" else "This group is archived (" + label + ") and read-only",
            )
        }
    }

    /**
     * Brainbox keeps two school-wide groups per school: a community for learners,
     * guardians and teachers, and a school group for every teacher. They are created
     * lazily the first time someone lists groups (school registration may have no staff
     * yet), and access is by school membership so transfers need no cleanup.
     *
     * The staff group is named exactly after the school. Older rows were named
     * "<School> Staff Community" and are renamed on the next listing.
     */
    private fun ensureSchoolGroups(schoolId: UUID) {
        val school = schoolRepository.findById(schoolId).orElse(null) ?: return
        val staff = userRepository.findAllBySchoolIdAndIsActiveTrueOrderByNameAsc(schoolId)
        val owner = staff.firstOrNull { it.role == Role.TEACHER && it.subRole == SubRole.ICT_ADMIN }
            ?: staff.firstOrNull { it.role == Role.TEACHER }
            ?: return
        val specs = listOf(
            Triple(AUDIENCE_ALL, school.name + " Community", communityDescription(school.name)),
            Triple(AUDIENCE_TEACHERS, school.name, staffDescription(school.name)),
        )
        for ((audience, name, note) in specs) {
            val existing = groupRepository.findFirstBySchoolIdAndScopeAndAudience(schoolId, SCOPE_SCHOOL, audience)
            val group = existing ?: ClassGroupEntity().apply {
                this.scope = SCOPE_SCHOOL
                this.audience = audience
                this.schoolId = schoolId
                this.teacherId = owner.id
                teacherName = owner.name
                isSystem = true
            }
            group.name = name
            group.description = note
            group.isSystem = true
            val saved = groupRepository.save(group)
            seedDescriptionMessage(saved, owner, isSystem = true)
        }
    }

    /** The one cross-school teachers community Brainbox maintains for every teacher. */
    private fun ensureBrainboxGroup(): ClassGroupEntity? {
        val existing = groupRepository.findFirstByScopeAndAudienceAndIsSystemTrue(SCOPE_BRAINBOX, AUDIENCE_TEACHERS)
        if (existing != null) {
            seedDescriptionMessage(existing, null, isSystem = true)
            return existing
        }
        val owner = userRepository.findById(PlatformSender.USER_ID).orElse(null) ?: return null
        val saved = groupRepository.save(ClassGroupEntity().apply {
            this.scope = SCOPE_BRAINBOX
            this.audience = AUDIENCE_TEACHERS
            this.schoolId = null
            this.teacherId = PlatformSender.USER_ID
            teacherName = PlatformSender.NAME
            this.name = GLOBAL_TEACHERS_GROUP_NAME
            description = globalTeachersDescription()
            isSystem = true
        })
        seedDescriptionMessage(saved, owner, isSystem = true)
        return saved
    }

    private fun seedDescriptionMessage(group: ClassGroupEntity, actor: UserEntity?, isSystem: Boolean) {
        if (messageRepository.findFirstByGroupIdOrderByCreatedAtDesc(group.id) != null) return
        val text = group.description?.trim().takeUnless { it.isNullOrEmpty() } ?: generatedDescription(group)
        group.description = text
        groupRepository.save(group)
        val senderId = if (isSystem) PlatformSender.USER_ID else actor?.id ?: group.teacherId
        val displayName = if (isSystem) PlatformSender.NAME else actor?.name ?: group.teacherName
        messageRepository.save(ClassGroupMessageEntity().apply {
            this.groupId = group.id
            this.senderId = senderId
            this.senderName = displayName
            senderRole = if (isSystem) "SYSTEM" else "TEACHER"
            this.text = text
            attachments = "[]"
        })
    }

    private fun generatedDescription(group: ClassGroupEntity): String = when (group.scope) {
        SCOPE_CLASS -> group.name + " is a class group. This is the group description."
        SCOPE_GRADE -> group.name + " is a grade group for " + (group.gradeLevel ?: "this grade") + "."
        else -> group.name
    }

    private fun communityDescription(schoolName: String): String =
        "This is " + schoolName + " community for all parents, guardians, learners and teachers. Please follow the school code of conduct."

    private fun staffDescription(schoolName: String): String =
        "This is the " + schoolName + " staff group for every teacher, including the ICT admin and head of institution. Please follow the school code of conduct."

    private fun globalTeachersDescription(): String =
        "The Brainbox Teachers Community connects teachers across every Brainbox school. Share practice, ask questions and contribute freely. Please keep it professional and follow the community code of conduct."

    /** Implicit membership for Brainbox-maintained groups; no membership row is needed. */
    private fun implicitSystemMember(viewer: UserEntity, group: ClassGroupEntity): Boolean {
        if (!group.isSystem) return false
        return when (group.scope) {
            SCOPE_BRAINBOX -> viewer.role == Role.TEACHER
            SCOPE_SCHOOL -> {
                if (group.schoolId == null || viewer.schoolId != group.schoolId) return false
                when (group.audience) {
                    AUDIENCE_TEACHERS -> viewer.role == Role.TEACHER
                    AUDIENCE_ALL -> viewer.role == Role.TEACHER || viewer.role == Role.STUDENT || viewer.role == Role.PARENT
                    else -> false
                }
            }
            else -> false
        }
    }

    private fun systemMemberCount(group: ClassGroupEntity): Int? {
        if (!group.isSystem) return null
        return when (group.scope) {
            SCOPE_BRAINBOX -> userRepository.findAllByRoleAndIsActiveTrue(Role.TEACHER).size
            SCOPE_SCHOOL -> {
                val schoolId = group.schoolId ?: return 0
                val users = userRepository.findAllBySchoolIdAndIsActiveTrueOrderByNameAsc(schoolId)
                when (group.audience) {
                    AUDIENCE_TEACHERS -> users.count { it.role == Role.TEACHER }
                    AUDIENCE_ALL -> users.size
                    else -> users.size
                }
            }
            else -> null
        }
    }

    private fun schoolLogoUrl(schoolId: UUID?): String? {
        val school = schoolId?.let { schoolRepository.findById(it).orElse(null) } ?: return null
        val logos = school.logoUrls?.let { raw ->
            runCatching {
                val node = mapper.readTree(raw)
                if (node.isArray) (0 until node.size()).mapNotNull { node.get(it).asString().takeIf { s -> s.isNotBlank() } } else emptyList()
            }.getOrElse { emptyList() }
        }.orEmpty()
        return logos.firstOrNull() ?: school.logoUrl?.takeIf { it.isNotBlank() }
    }

    private fun groupById(groupIdRaw: String): ClassGroupEntity =
        groupRepository.findById(parseUuid(groupIdRaw, "group id")).orElse(null) ?: throw notFound("Class group not found")

    private fun schoolGroup(schoolId: UUID, groupIdRaw: String): ClassGroupEntity {
        val group = groupById(groupIdRaw)
        if (group.schoolId != schoolId) throw notFound("Class group not found")
        return group
    }

    private fun requireSchoolId(raw: String): UUID {
        val id = runCatching { UUID.fromString(raw.trim()) }.getOrNull()
            ?: throw invalidArgument("schoolId is not a valid identifier")
        if (schoolRepository.findById(id).isEmpty) throw notFound("School not found")
        return id
    }

    private fun ownedClassForGroup(teacher: UserEntity, classIdRaw: String?): TeacherClassEntity {
        val classId = parseUuid(classIdRaw?.trim().orEmpty(), "class id")
        val clazz = classRepository.findById(classId).orElse(null) ?: throw notFound("Class not found")
        if (!clazz.isActive) throw invalidArgument("That class is no longer active")
        if (!canCreateClassGroupFor(teacher, clazz)) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Not your class")
        }
        return clazz
    }

    /** A teacher owns their classes; a coordinator also covers their grade's classes. */
    private fun canCreateClassGroupFor(actor: UserEntity, clazz: TeacherClassEntity): Boolean {
        if (clazz.teacherUserId == actor.id) return true
        if (actor.subRole != SubRole.GRADE_COORDINATOR) return false
        if (clazz.schoolId != null && actor.schoolId != null && clazz.schoolId != actor.schoolId) return false
        return sameGrade(clazz.gradeLevel, actor.gradeLevel)
    }

    private fun canonicalSchoolGrade(schoolId: UUID, gradeLevelRaw: String?): String {
        val wanted = gradeLevelRaw?.trim().orEmpty()
        if (wanted.isEmpty()) throw invalidArgument("Select the grade this group belongs to")
        val grades = classRepository.findAllBySchoolIdAndIsActiveTrueOrderByNameAsc(schoolId)
            .map { it.gradeLevel.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        return grades.firstOrNull { sameGrade(it, wanted) } ?: throw notFound("Grade not found")
    }

    private fun parseScope(raw: String?): String {
        val scope = raw?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: SCOPE_CLASS
        if (scope !in SCOPES) throw invalidArgument("scope must be CLASS or GRADE")
        return scope
    }

    private fun parseAudience(raw: String?): String {
        val audience = raw?.trim()?.uppercase()?.takeIf { it.isNotEmpty() } ?: AUDIENCE_STUDENTS
        if (audience !in AUDIENCES) throw invalidArgument("audience must be STUDENTS, TEACHERS, CLASS_TEACHERS or ALL")
        return audience
    }

    private fun sameGrade(a: String?, b: String?): Boolean {
        if (a == null || b == null) return false
        val ka = GradeNormalizer.canonicalKey(a)
        val kb = GradeNormalizer.canonicalKey(b)
        if (ka != null && kb != null) return ka == kb
        return a.trim().equals(b.trim(), ignoreCase = true)
    }

    private fun studentInClass(studentId: UUID, classId: UUID): Boolean =
        membershipRepository.findAllByStudentId(studentId).any { it.classId == classId }

    private fun gradeOfStudent(studentId: UUID): String? {
        val grades = membershipRepository.findAllByStudentId(studentId)
            .mapNotNull { classRepository.findById(it.classId).orElse(null)?.gradeLevel }
            .filter { it.isNotBlank() }
            .distinct()
        if (grades.size == 1) return grades.first()
        return grades.firstOrNull() ?: userRepository.findById(studentId).orElse(null)?.gradeLevel
    }

    private fun linkedChild(current: CurrentUser, childIdRaw: String): UserEntity {
        val child = user(parseUuid(childIdRaw, "child id"))
        // F9/N6: a learner account is its own guardian context.
        if (current.role != Role.ADMIN && child.parentUserId != current.userId && child.id != current.userId) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Not your linked child")
        }
        return child
    }

    private fun ownedMessage(group: ClassGroupEntity, messageIdRaw: String): ClassGroupMessageEntity {
        val message = messageRepository.findById(parseUuid(messageIdRaw, "message id")).orElse(null)
            ?: throw notFound("Message not found")
        if (message.groupId != group.id) throw notFound("Message not found")
        return message
    }

    private fun teacherRow(teacher: UserEntity, group: ClassGroupEntity) = GroupTeacherPayload(
        id = teacher.id.toString(),
        name = teacher.name,
        grade = GradeNormalizer.canonicalKey(teacher.gradeLevel) ?: 0,
        section = null,
        subject = "",
        teacherId = teacher.id.toString(),
        teacherName = teacher.name,
        schoolId = teacher.schoolId?.toString() ?: "",
        studentCount = 0,
        createdAt = teacher.createdAt.toEpochMilli(),
        isActive = teacher.isActive,
    )

    private fun attachmentType(contentType: String, mediaType: String): String = when {
        mediaType == "IMAGE" -> "IMAGE"
        contentType == "application/pdf" -> "PDF"
        contentType.startsWith("audio/") -> "AUDIO"
        else -> "FILE"
    }

    private fun user(userId: UUID): UserEntity = userRepository.findById(userId).orElseThrow { notFound("User not found") }

    private fun requireSelf(current: CurrentUser, teacherIdRaw: String) {
        if (teacherIdRaw != current.userId.toString()) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Cannot access another teacher's groups")
        }
    }

    private fun apiRole(user: UserEntity): String = when (user.role) {
        Role.STUDENT -> "STUDENT"
        Role.PARENT -> "PARENT"
        else -> "TEACHER"
    }

    private fun parseStringList(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        val node = runCatching { mapper.readTree(json) }.getOrNull() ?: return emptyList()
        if (!node.isArray) return emptyList()
        return (0 until node.size()).map { node.get(it).asString() }
    }

    private fun parseUuid(raw: String, label: String): UUID =
        runCatching { UUID.fromString(raw) }.getOrNull() ?: throw invalidArgument(label + " is not a valid identifier")

    private companion object {
        const val SCOPE_CLASS = "CLASS"
        const val SCOPE_GRADE = "GRADE"
        const val SCOPE_SCHOOL = "SCHOOL"
        const val SCOPE_BRAINBOX = "BRAINBOX"
        const val GLOBAL_TEACHERS_GROUP_NAME = "Brainbox Teachers Community"
        const val AUDIENCE_STUDENTS = "STUDENTS"
        const val AUDIENCE_TEACHERS = "TEACHERS"
        const val AUDIENCE_CLASS_TEACHERS = "CLASS_TEACHERS"
        const val AUDIENCE_ALL = "ALL"
        val SCOPES = listOf(SCOPE_CLASS, SCOPE_GRADE)
        val AUDIENCES = listOf(AUDIENCE_STUDENTS, AUDIENCE_TEACHERS, AUDIENCE_CLASS_TEACHERS, AUDIENCE_ALL)
    }
}
