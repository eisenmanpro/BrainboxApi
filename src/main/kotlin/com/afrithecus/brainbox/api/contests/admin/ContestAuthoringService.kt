package com.afrithecus.brainbox.api.contests.admin

import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.common.error.conflict
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.common.domain.GradeCatalog
import com.afrithecus.brainbox.api.contests.entity.ContestEntity
import com.afrithecus.brainbox.api.contests.entity.ContestQuestionEntity
import com.afrithecus.brainbox.api.contests.ContestGradingService
import com.afrithecus.brainbox.api.contests.ContestStatusPolicy
import com.afrithecus.brainbox.api.contests.model.ContestLifecycle
import com.afrithecus.brainbox.api.contests.model.ContestScope
import com.afrithecus.brainbox.api.contests.repository.ContestQuestionRepository
import com.afrithecus.brainbox.api.contests.repository.ContestRegistrationRepository
import com.afrithecus.brainbox.api.contests.repository.ContestRepository
import com.afrithecus.brainbox.api.contests.repository.ContestSessionRepository
import com.afrithecus.brainbox.api.contests.repository.ContestSubmissionRepository
import com.afrithecus.brainbox.api.contests.web.ContestParticipantPayload
import com.afrithecus.brainbox.api.contests.web.ContestPayload
import com.afrithecus.brainbox.api.contests.web.CreateContestQuestionRequest
import com.afrithecus.brainbox.api.contests.web.CreateContestRequest
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.exams.QuestionCodec
import com.afrithecus.brainbox.api.exams.model.QuestionType
import com.afrithecus.brainbox.api.exams.model.SessionStatus
import com.afrithecus.brainbox.api.exams.web.QuestionPayload
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubRole
import com.afrithecus.brainbox.api.identity.AuditLogService
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.notification.NotificationService
import com.afrithecus.brainbox.api.notification.model.NotificationType
import com.afrithecus.brainbox.api.notification.model.NotificationUrgency
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * Contest authoring.
 *
 * Two surfaces share one service:
 *  - ADMIN: BrainBox-team GLOBAL contests (the original behaviour, still PUBLISHED at create).
 *  - TEACHER: SCHOOL_GRADE contests for the teacher's own school. Create is a DRAFT; publish is a
 *    separate step; update is allowed while DRAFT; cancel/finalise/results are author-only.
 *
 * Contests are grade-level resources: a SCHOOL_GRADE contest is visible to every class in that
 * school at that grade. There is deliberately no per-class targeting.
 */
@Service
class ContestAuthoringService(
    private val contestRepository: ContestRepository,
    private val questionRepository: ContestQuestionRepository,
    private val registrationRepository: ContestRegistrationRepository,
    private val sessionRepository: ContestSessionRepository,
    private val submissionRepository: ContestSubmissionRepository,
    private val userRepository: UserRepository,
    private val schoolRepository: SchoolRepository,
    private val classMembershipRepository: ClassMembershipRepository,
    private val teacherClassRepository: TeacherClassRepository,
    private val grading: ContestGradingService,
    private val codec: QuestionCodec,
    private val notifications: NotificationService,
    private val auditLog: AuditLogService,
    private val mapper: tools.jackson.databind.ObjectMapper,
    private val clock: Clock,
) {

    // ---------------------------------------------------------------- admin (global)

    @Transactional
    fun create(request: CreateContestRequest, authorUserId: UUID): ContestPayload {
        // A global contest is published immediately, so an empty paper must be refused here.
        if (request.questions.isEmpty()) throw invalidArgument("A published contest needs at least one question")
        val contest = newContest(request, authorUserId)
        contest.grade = resolveGlobalGrade(request.grade, request.gradeKey)
        val scope = parseScope(request.scope) ?: ContestScope.GLOBAL
        // The platform authoring route has no school to bind a SCHOOL contest to; those belong to
        // the school's own teachers, where the school comes from the token.
        if (scope != ContestScope.GLOBAL) {
            throw invalidArgument("Platform contests are all-school; school contests are authored by the school's teachers")
        }
        contest.scope = scope
        contest.schoolId = null
        // The BrainBox team's contests are published immediately, as before.
        contest.lifecycle = ContestLifecycle.PUBLISHED
        contestRepository.save(contest)
        replaceQuestions(contest, request.questions)
        validateContestQuestions(questionsOf(contest.id))
        val author = userRepository.findById(authorUserId).orElse(null)
        auditLog.recordPlatform(author, "CONTEST_CREATED", contest.id.toString(), contest.title)
        return toPayload(contest, includeQuestions = true, includeKeys = true)
    }

    @Transactional(readOnly = true)
    fun list(): List<ContestPayload> =
        contestRepository.findAllByLifecycle(ContestLifecycle.PUBLISHED)
            .sortedBy { it.startTime }
            .map { toPayload(it) }

    @Transactional(readOnly = true)
    fun get(contestIdRaw: String): ContestPayload = toPayload(findContest(contestIdRaw), true, true)

    @Transactional
    fun cancel(contestIdRaw: String, actorUserId: UUID) {
        val actor = requireAdminModerator(actorUserId)
        val contest = findContestForUpdate(contestIdRaw)
        if (actor.role != Role.ADMIN && (actor.schoolId == null || contest.schoolId != actor.schoolId)) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "You can only moderate contests in your school")
        }
        if (contest.resultsPublishedAt != null) throw conflict("Results are already published")
        if (contest.finalisedAt != null) throw conflict("Finalised contests cannot be cancelled")
        if (registrationRepository.countByContestId(contest.id) > 0) {
            throw conflict("This contest already has registrations; finalise it instead of cancelling")
        }
        contest.lifecycle = ContestLifecycle.CANCELLED
        contestRepository.save(contest)
        auditContest(contest, actor, "CONTEST_CANCELLED " + contest.id + " " + contest.title)
    }

    /** Admin/ICT oversight: a school's contests, or every contest for a platform admin. */
    @Transactional(readOnly = true)
    fun schoolContestsForAdmin(adminUserId: UUID): List<ContestPayload> {
        val admin = requireAdminModerator(adminUserId)
        if (admin.role == Role.ADMIN && admin.schoolId == null) {
            return contestRepository.findAll().sortedByDescending { it.startTime }.map { toPayload(it) }
        }
        val schoolId = admin.schoolId
            ?: throw ApiException(ApiErrorCode.FORBIDDEN, "Your account has no school to moderate")
        return contestRepository.findAllBySchoolIdOrderByStartTimeDesc(schoolId).map { toPayload(it) }
    }

    /** Admin moderation closes a school contest without changing its questions or author. */
    @Transactional
    fun adminFinalise(contestIdRaw: String, adminUserId: UUID): ContestPayload {
        val admin = requireAdminModerator(adminUserId)
        val contest = findContestForUpdate(contestIdRaw)
        if (admin.role != Role.ADMIN && (admin.schoolId == null || contest.schoolId != admin.schoolId)) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "You can only moderate contests in your school")
        }
        if (contest.lifecycle != ContestLifecycle.PUBLISHED) throw conflict("Only a published contest can be finalised")
        if (contest.resultsPublishedAt != null) throw conflict("Results are already published")
        if (clock.instant().isBefore(contest.startTime)) throw conflict("A contest cannot be finalised before it starts")
        if (contest.finalisedAt == null) {
            contest.finalisedAt = clock.instant()
            if (contest.endTime.isAfter(clock.instant())) contest.endTime = clock.instant()
            contestRepository.save(contest)
            auditContest(contest, admin, "CONTEST_FINALISED " + contest.id + " " + contest.title)
            notifyRegistrants(
                contest,
                title = "Contest closed",
                message = contest.title + " has closed. Results appear when your teacher publishes them.",
                kind = "contest_finalised",
                urgency = NotificationUrgency.NORMAL,
            )
        }
        return toPayload(contest, true, true)
    }

    // ---------------------------------------------------------------- teacher (school + grade)

    @Transactional
    fun createTeacher(request: CreateContestRequest, authorUserId: UUID): ContestPayload {
        val author = requireTeacherWithSchool(authorUserId)
        val clientId = request.clientId?.trim()?.takeIf { it.isNotBlank() }
        // Idempotent retry: the same clientId from the same author returns the existing row.
        // Never guess by title+grade — two genuinely different contests can share both.
        if (clientId != null) {
            contestRepository.findAllByCreatedByOrderByStartTimeDesc(author.id)
                .firstOrNull { it.clientId == clientId }
                ?.let { return toPayload(it, true, true) }
        }
        val schoolId = author.schoolId
            ?: throw ApiException(ApiErrorCode.FORBIDDEN, "Your account has no school; a contest needs one")
        val contest = newContest(request, author.id)
        contest.scope = parseTeacherScope(request.scope)
        contest.clientId = clientId
        contest.schoolId = schoolId
        contest.grade = resolveSchoolGrade(schoolId, request.grade, request.gradeKey)
        contest.rules = request.rules?.trim()?.takeIf { it.isNotBlank() }
        contest.lifecycle = ContestLifecycle.DRAFT
        contestRepository.save(contest)
        replaceQuestions(contest, request.questions)
        auditContest(contest, author, "CONTEST_CREATED " + contest.id + " " + contest.title)
        return toPayload(contest, includeQuestions = true, includeKeys = true)
    }

    @Transactional
    fun updateTeacher(contestIdRaw: String, request: CreateContestRequest, authorUserId: UUID): ContestPayload {
        val contest = requireOwnedForUpdate(contestIdRaw, authorUserId)
        if (contest.lifecycle != ContestLifecycle.DRAFT) {
            throw conflict("Only a draft contest can be edited")
        }
        if (submissionRepository.findAllByContestId(contest.id).isNotEmpty()) {
            throw conflict("This contest already has submissions; its questions are frozen")
        }
        contest.title = request.title.trim()
        contest.subject = request.subject.trim()
        contest.scope = parseTeacherScope(request.scope ?: contest.scope.name)
        contest.grade = resolveSchoolGrade(
            contest.schoolId ?: throw invalidArgument("Contest has no school"),
            request.grade,
            request.gradeKey,
        )
        contest.startTime = Instant.ofEpochMilli(request.startTime)
        contest.endTime = Instant.ofEpochMilli(request.endTime)
        if (!contest.endTime.isAfter(contest.startTime)) throw invalidArgument("endTime must be after startTime")
        if (request.entryFee != 0) throw invalidArgument("Paid contests are not available yet")
        contest.entryFee = 0
        contest.prize = request.prize?.trim()?.takeIf { it.isNotEmpty() }
        contest.maxParticipants = request.maxParticipants
        contest.difficulty = request.difficulty
        contest.rules = request.rules?.trim()?.takeIf { it.isNotBlank() }
        contestRepository.save(contest)
        replaceQuestions(contest, request.questions)
        auditContest(contest, userRepository.findById(authorUserId).orElse(null), "CONTEST_UPDATED " + contest.id + " " + contest.title)
        return toPayload(contest, includeQuestions = true, includeKeys = true)
    }

    @Transactional
    fun publishTeacher(contestIdRaw: String, authorUserId: UUID): ContestPayload {
        val contest = requireOwnedForUpdate(contestIdRaw, authorUserId)
        if (contest.lifecycle == ContestLifecycle.CANCELLED) throw conflict("A cancelled contest cannot be published")
        if (contest.lifecycle == ContestLifecycle.PUBLISHED) return toPayload(contest, true, true)
        val questions = questionsOf(contest.id)
        if (questions.isEmpty()) throw conflict("Add at least one question before publishing")
        validateContestQuestions(questions)
        val now = clock.instant()
        if (!contest.endTime.isAfter(now)) throw conflict("endTime must be in the future to publish")
        if (!contest.startTime.isAfter(now)) throw conflict("startTime must be in the future to publish")
        contest.lifecycle = ContestLifecycle.PUBLISHED
        contestRepository.save(contest)
        auditContest(contest, userRepository.findById(authorUserId).orElse(null), "CONTEST_PUBLISHED " + contest.id + " " + contest.title)
        return toPayload(contest, true, true)
    }

    @Transactional
    fun finaliseTeacher(contestIdRaw: String, authorUserId: UUID): ContestPayload {
        val contest = requireOwnedForUpdate(contestIdRaw, authorUserId)
        if (contest.lifecycle != ContestLifecycle.PUBLISHED) throw conflict("Only a published contest can be finalised")
        if (contest.resultsPublishedAt != null) throw conflict("Results are already published")
        if (clock.instant().isBefore(contest.startTime)) throw conflict("A contest cannot be finalised before it starts")
        if (contest.finalisedAt == null) {
            contest.finalisedAt = clock.instant()
            // Closing early must close the submission window too.
            if (contest.endTime.isAfter(clock.instant())) contest.endTime = clock.instant()
            contestRepository.save(contest)
            auditContest(contest, userRepository.findById(authorUserId).orElse(null), "CONTEST_FINALISED " + contest.id + " " + contest.title)
            notifyRegistrants(
                contest,
                title = "Contest closed",
                message = contest.title + " has closed. Results appear when your teacher publishes them.",
                kind = "contest_finalised",
                urgency = NotificationUrgency.NORMAL,
            )
        }
        return toPayload(contest, true, true)
    }

    @Transactional
    fun cancelTeacher(contestIdRaw: String, authorUserId: UUID) {
        val contest = requireOwnedForUpdate(contestIdRaw, authorUserId)
        if (contest.lifecycle == ContestLifecycle.CANCELLED) return
        if (contest.resultsPublishedAt != null) throw conflict("Results are already published")
        if (contest.finalisedAt != null) throw conflict("Finalised contests cannot be cancelled")
        if (registrationRepository.countByContestId(contest.id) > 0) {
            throw conflict("This contest already has registrations; finalise it instead of cancelling")
        }
        contest.lifecycle = ContestLifecycle.CANCELLED
        contestRepository.save(contest)
        auditContest(contest, userRepository.findById(authorUserId).orElse(null), "CONTEST_CANCELLED " + contest.id + " " + contest.title)
    }

    @Transactional(readOnly = true)
    fun listTeacher(authorUserId: UUID): List<ContestPayload> {
        requireTeacher(authorUserId)
        return contestRepository.findAllByCreatedByOrderByStartTimeDesc(authorUserId)
            .map { toPayload(it) }
    }

    @Transactional(readOnly = true)
    fun getTeacher(contestIdRaw: String, authorUserId: UUID): ContestPayload =
        toPayload(requireOwned(contestIdRaw, authorUserId), includeQuestions = true, includeKeys = true)

    @Transactional(readOnly = true)
    fun participantsTeacher(contestIdRaw: String, authorUserId: UUID, schoolIdFilter: String? = null): List<ContestParticipantPayload> {
        val contest = requireOwned(contestIdRaw, authorUserId)
        // A teacher-authored GLOBAL contest (legacy) must not expose another school's learners to
        // its author. New teacher contests are SCHOOL_GRADE only; this keeps old rows bounded.
        val author = userRepository.findById(authorUserId).orElse(null)
        val authorSchool = if (contest.scope == ContestScope.GLOBAL && author?.role == Role.TEACHER) author.schoolId else null
        val wantedSchool = schoolIdFilter?.trim()?.takeIf { it.isNotEmpty() }?.let {
            runCatching { UUID.fromString(it) }.getOrNull() ?: throw invalidArgument("schoolId is not a valid identifier")
        }
        val schoolNames = mutableMapOf<UUID, String?>()
        val submissions = submissionRepository.findAllByContestId(contest.id).associateBy { it.userId }
        return registrationRepository.findAllByContestId(contest.id).mapNotNull { registration ->
            val user = userRepository.findById(registration.studentId).orElse(null)
            if (wantedSchool != null && user?.schoolId != wantedSchool) return@mapNotNull null
            if (authorSchool != null && user?.schoolId != authorSchool) return@mapNotNull null
            val submission = submissions[registration.studentId]
            val schoolName = user?.schoolId?.let { id ->
                schoolNames.getOrPut(id) { schoolRepository.findById(id).orElse(null)?.name }
            }
            val className = runCatching {
                classMembershipRepository.findAllByStudentId(registration.studentId)
                    .mapNotNull { teacherClassRepository.findById(it.classId).orElse(null)?.name }
                    .firstOrNull()
            }.getOrNull()
            ContestParticipantPayload(
                userId = registration.studentId.toString(),
                name = user?.name ?: "Student",
                grade = user?.gradeLevel,
                className = className,
                schoolId = user?.schoolId?.toString(),
                schoolName = schoolName,
                registeredAt = registration.registeredAt.toEpochMilli(),
                submittedAt = submission?.submittedAt?.toEpochMilli(),
                score = submission?.score,
                percentage = submission?.percentage,
                integrityFlags = submission?.integrityFlags?.let { raw ->
                    val flagsNode = runCatching { mapper.readTree(raw) }.getOrNull()
                    if (flagsNode != null && flagsNode.isArray) {
                        (0 until flagsNode.size()).map { flagsNode.get(it).asString() }
                    } else {
                        emptyList()
                    }
                }.orEmpty(),
                autoSubmitted = submission?.autoSubmitted == true,
                answers = submission?.answers?.let { runCatching { mapper.readTree(it) }.getOrNull() },
                questionResults = submission?.questionResults?.let { raw ->
                    runCatching {
                        mapper.readValue(raw, Array<com.afrithecus.brainbox.api.exams.web.QuestionResultPayload>::class.java).toList()
                    }.getOrNull()
                }.orEmpty(),
            )
        }
    }

    /**
     * Publish results to every registrant. Ranks only stabilise after the window closes (or the
     * author finalises), so this is the moment to notify - never submit time.
     */
    @Transactional
    fun publishResultsTeacher(contestIdRaw: String, authorUserId: UUID, force: Boolean = false): ContestPayload {
        val contest = requireOwnedForUpdate(contestIdRaw, authorUserId)
        if (contest.lifecycle != ContestLifecycle.PUBLISHED) throw conflict("Only a published contest can publish results")
        val finished = contest.finalisedAt != null || !clock.instant().isBefore(contest.endTime)
        if (!finished) throw conflict("Finalise the contest or wait for it to end before publishing results")
        if (contest.resultsPublishedAt == null) {
            val openAttempts = sessionRepository.findAllByContestIdAndStatus(contest.id, SessionStatus.IN_PROGRESS)
            if (openAttempts.isNotEmpty() && !force) {
                throw conflict(
                    openAttempts.size.toString() + " attempt(s) are still open",
                    mapOf(
                        "reason" to "ATTEMPTS_OPEN",
                        "openAttempts" to openAttempts.size,
                        "graceSeconds" to ContestGradingService.SUBMIT_GRACE_SECONDS,
                    ),
                )
            }
            val now = clock.instant()
            // Grade any attempt still open (finalised early or the deadline sweep has not run yet)
            // before rank and prize become visible, so publication is a stable snapshot.
            grading.autoSubmitOutstanding(contest, now)
            contest.resultsPublishedAt = now
            contestRepository.save(contest)
            auditContest(contest, userRepository.findById(authorUserId).orElse(null), "CONTEST_RESULTS_PUBLISHED " + contest.id + " " + contest.title)
            registrationRepository.findAllByContestId(contest.id).forEach { registration ->
                notifications.notifyUser(
                    userId = registration.studentId,
                    title = "Contest results ready",
                    message = "Results for " + contest.title + " are ready.",
                    type = NotificationType.SYSTEM,
                    urgency = NotificationUrgency.HIGH,
                    actionRoute = "contest_detail/" + contest.id,
                    actionLabel = "Open contest",
                    metadata = mapOf("kind" to "contest_results", "contestId" to contest.id.toString(), "title" to contest.title),
                )
            }
        }
        return toPayload(contest, true, true)
    }

    // ---------------------------------------------------------------- internals

    private fun newContest(request: CreateContestRequest, authorUserId: UUID): ContestEntity {
        val start = Instant.ofEpochMilli(request.startTime)
        val end = Instant.ofEpochMilli(request.endTime)
        if (!end.isAfter(start)) throw invalidArgument("endTime must be after startTime")
        if (request.entryFee != 0) throw invalidArgument("Paid contests are not available yet")
        val author = userRepository.findById(authorUserId).orElse(null)
            ?: throw ApiException(ApiErrorCode.NOT_FOUND, "Author not found")
        return ContestEntity().apply {
            title = request.title.trim()
            subject = request.subject.trim()
            grade = request.grade.trim()
            startTime = start
            endTime = end
            entryFee = 0
            prize = request.prize?.trim()?.takeIf { it.isNotEmpty() }
            maxParticipants = request.maxParticipants
            difficulty = request.difficulty
            createdBy = author.id
        }
    }

    private fun replaceQuestions(contest: ContestEntity, requests: List<CreateContestQuestionRequest>) {
        questionRepository.deleteAll(questionRepository.findAllByContestIdOrderByOrderIndexAsc(contest.id))
        if (requests.isEmpty()) return
        val questions = requests.mapIndexed { index, q ->
            val qType = parseType(q.type)
            ContestQuestionEntity().apply {
                contestId = contest.id
                text = q.text
                this.qType = qType
                options = codec.toJson(q.options)
                correctAnswer = q.correctAnswer
                explanation = q.explanation
                points = q.points.coerceIn(1, 100)
                difficulty = q.difficulty
                matchingPairs = codec.toJson(q.matchingPairs)
                topic = q.topic?.trim()?.takeIf { it.isNotEmpty() }
                subtopic = q.subtopic?.trim()?.takeIf { it.isNotEmpty() }
                orderIndex = index
            }
        }
        questionRepository.saveAll(questions)
    }

    private fun requireTeacher(authorUserId: UUID) {
        val author = userRepository.findById(authorUserId).orElse(null)
            ?: throw ApiException(ApiErrorCode.NOT_FOUND, "Author not found")
        if (author.role != Role.TEACHER) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Only a teacher can author a school contest")
        }
    }

    private fun requireTeacherWithSchool(authorUserId: UUID) =
        userRepository.findById(authorUserId).orElse(null)
            ?.takeIf { it.role == Role.TEACHER }
            ?: throw ApiException(ApiErrorCode.FORBIDDEN, "Only a teacher can author a school contest")

    private fun requireOwned(contestIdRaw: String, authorUserId: UUID): ContestEntity {
        requireTeacher(authorUserId)
        val contest = findContest(contestIdRaw)
        if (contest.createdBy != authorUserId) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Not your contest")
        }
        return contest
    }

    /** Mutation paths lock the row so publish/finalise/cancel cannot race a retry. */
    private fun requireOwnedForUpdate(contestIdRaw: String, authorUserId: UUID): ContestEntity {
        requireTeacher(authorUserId)
        val contest = findContestForUpdate(contestIdRaw)
        if (contest.createdBy != authorUserId) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Not your contest")
        }
        return contest
    }

    private fun findContest(raw: String): ContestEntity {
        val id = runCatching { UUID.fromString(raw) }.getOrNull()
            ?: throw invalidArgument("contest id is not a valid identifier")
        return contestRepository.findById(id).orElseThrow { notFound("Contest not found") }
    }

    private fun findContestForUpdate(raw: String): ContestEntity {
        val id = runCatching { UUID.fromString(raw) }.getOrNull()
            ?: throw invalidArgument("contest id is not a valid identifier")
        return contestRepository.findByIdForUpdate(id).orElseThrow { notFound("Contest not found") }
    }

    internal fun toPayload(
        contest: ContestEntity,
        includeQuestions: Boolean = false,
        includeKeys: Boolean = false,
    ): ContestPayload {
        val questions = questionRepository.findAllByContestIdOrderByOrderIndexAsc(contest.id)
        val author = userRepository.findById(contest.createdBy).orElse(null)
        val registered = registrationRepository.countByContestId(contest.id).toInt()
        val submitted = submissionRepository.countByContestId(contest.id).toInt()
        return ContestPayload(
            id = contest.id.toString(),
            title = contest.title,
            subject = contest.subject,
            grade = contest.grade,
            gradeKey = GradeCatalog.key(contest.grade),
            gradeLabel = contest.grade,
            status = statusOf(contest).name,
            startTime = contest.startTime.toEpochMilli(),
            endTime = contest.endTime.toEpochMilli(),
            entryFee = contest.entryFee,
            prize = contest.prize,
            maxParticipants = contest.maxParticipants,
            registeredCount = registered,
            submittedCount = submitted,
            completionRate = if (registered > 0) submitted * 100 / registered else 0,
            questions = if (includeQuestions) questions.map { toQuestionPayload(it, includeKeys) } else null,
            isUserRegistered = false,
            lifecycle = contest.lifecycle.name,
            scope = contest.scope.name,
            schoolId = contest.schoolId?.toString(),
            schoolName = contest.schoolId?.let { schoolRepository.findById(it).orElse(null)?.name },
            authorName = author?.name,
            authorRole = if (author?.role == Role.TEACHER) "TEACHER" else "BRAINBOX",
            questionCount = questions.size,
            totalPoints = questions.sumOf { it.points },
            rules = contest.rules,
            resultsPublished = contest.resultsPublishedAt != null,
            finalised = contest.finalisedAt != null,
        )
    }

    internal fun statusOf(contest: ContestEntity): com.afrithecus.brainbox.api.contests.model.ContestStatus =
        ContestStatusPolicy.statusOf(contest, clock.instant())

    internal fun toQuestionPayload(question: ContestQuestionEntity, includeKeys: Boolean): QuestionPayload {
        val pairs = codec.parseMap(question.matchingPairs)
        val live = !includeKeys && question.qType == QuestionType.MATCHING && !pairs.isNullOrEmpty()
        return QuestionPayload(
            id = question.id.toString(),
            text = question.text,
            type = question.qType.name,
            options = codec.parseList(question.options),
            correctAnswer = if (includeKeys) question.correctAnswer else null,
            explanation = if (includeKeys) question.explanation else null,
            points = question.points,
            difficulty = question.difficulty,
            matchingPairs = if (includeKeys) pairs else null,
            // A live matching question must not reveal the pairing; the UI gets the left items and
            // a stable shuffle of the right options and submits an object of pairs.
            matchingLeft = if (live) pairs.keys.toList() else null,
            matchingRight = if (live) {
                pairs.values.shuffled(kotlin.random.Random(question.id.hashCode()))
            } else null,
            topic = question.topic,
            subtopic = question.subtopic,
        )
    }

    internal fun questionsOf(contestId: UUID): List<ContestQuestionEntity> =
        questionRepository.findAllByContestIdOrderByOrderIndexAsc(contestId)

    private fun parseType(raw: String): QuestionType =
        runCatching { QuestionType.valueOf(raw.trim().uppercase()) }.getOrNull()
            ?: throw invalidArgument("question type has an invalid value")

    /**
     * A publishable contest must be gradeable: every question needs the answer the server
     * can mark. Saving a draft is deliberately lax, publishing is not.
     */
    private fun validateContestQuestions(questions: List<ContestQuestionEntity>) {
        questions.forEachIndexed { index, question ->
            val label = "Question " + (index + 1)
            val options = codec.parseList(question.options)?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
            val answer = question.correctAnswer?.trim().orEmpty()
            when (question.qType) {
                QuestionType.MCQ, QuestionType.MULTI_SELECT -> {
                    if (options.size < 2) throw invalidArgument(label + " needs at least two options")
                    if (options.map { it.lowercase() }.toSet().size != options.size) {
                        throw invalidArgument(label + " has duplicate options")
                    }
                    if (answer.isEmpty()) throw invalidArgument(label + " needs a correct answer")
                    val answers = if (question.qType == QuestionType.MULTI_SELECT) {
                        answer.split(",").map { it.trim() }.filter { it.isNotEmpty() }
                    } else {
                        listOf(answer)
                    }
                    if (answers.isEmpty()) throw invalidArgument(label + " needs a correct answer")
                    if (answers.any { picked -> options.none { it.equals(picked, ignoreCase = true) } }) {
                        throw invalidArgument(label + ": every correct answer must match one of its options")
                    }
                }
                QuestionType.TRUE_FALSE -> {
                    if (!answer.equals("true", ignoreCase = true) && !answer.equals("false", ignoreCase = true)) {
                        throw invalidArgument(label + " answer must be True or False")
                    }
                }
                QuestionType.MATCHING -> {
                    val pairs = codec.parseMap(question.matchingPairs)
                        ?.filter { it.key.isNotBlank() && it.value.isNotBlank() }
                        ?: emptyMap()
                    if (pairs.size < 2) throw invalidArgument(label + " needs at least two complete matching pairs")
                }
                QuestionType.ESSAY -> throw invalidArgument(
                    label + " is an essay question; contests need a markable answer until manual grading exists"
                )
                else -> if (answer.isEmpty()) throw invalidArgument(label + " needs a correct answer")
            }
            if (question.points < 1 || question.points > 100) {
                throw invalidArgument(label + " must be worth between 1 and 100 points")
            }
        }
    }

    private fun parseScope(raw: String?): ContestScope? =
        raw?.trim()?.takeIf { it.isNotBlank() }?.let {
            runCatching { ContestScope.valueOf(it.uppercase()) }.getOrNull()
                ?: throw invalidArgument("scope has an invalid value")
        }

    /**
     * A teacher contest is always grade-bound and stays inside the author's school. A cross-school
     * contest needs a platform approval workflow that does not exist yet, so GLOBAL is refused
     * rather than silently exposing every school's learners to one teacher.
     */
    private fun parseTeacherScope(raw: String?): ContestScope = when (parseScope(raw)) {
        ContestScope.GLOBAL -> throw invalidArgument("All-school contests need platform approval; choose My school")
        ContestScope.SCHOOL_GRADE, null -> ContestScope.SCHOOL_GRADE
        ContestScope.SCHOOL -> throw invalidArgument("Teacher contests are grade-bound: choose My school")
    }

    /** Platform contests still need a real basic-education grade. */
    private fun resolveGlobalGrade(label: String, key: String?): String {
        val ref = key?.let(GradeCatalog::fromKey) ?: GradeCatalog.resolve(label)
            ?: throw invalidArgument("grade is not a known grade")
        return ref.label
    }

    /**
     * Resolve a teacher contest's grade against the school's own class catalogue. The first
     * matching label wins, so the contest stores the school's spelling ("Form 3", not "3").
     * A school with no configured classes may still create a draft; the label is normalised.
     */
    private fun resolveSchoolGrade(schoolId: UUID, label: String, key: String?): String {
        val catalogue = teacherClassRepository.findAllBySchoolIdAndIsActiveTrueOrderByNameAsc(schoolId)
            .map { it.gradeLevel.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (catalogue.isEmpty()) {
            val ref = key?.let(GradeCatalog::fromKey) ?: GradeCatalog.resolve(label)
                ?: throw invalidArgument("grade is not a known grade")
            return ref.label
        }
        val wantedKey = key?.let(GradeCatalog::fromKey)?.key
        val match = if (wantedKey != null) {
            catalogue.firstOrNull { GradeCatalog.key(it) == wantedKey }
        } else {
            catalogue.firstOrNull { GradeCatalog.sameGrade(it, label) }
        } ?: throw invalidArgument("grade is not configured for your school")
        return match
    }


    private fun requireAdminModerator(userId: UUID): com.afrithecus.brainbox.api.identity.entity.UserEntity {
        val user = userRepository.findById(userId).orElse(null)
            ?: throw ApiException(ApiErrorCode.NOT_FOUND, "User not found")
        val allowed = user.role == Role.ADMIN || (user.role == Role.TEACHER && user.subRole == SubRole.ICT_ADMIN)
        if (!allowed) throw ApiException(ApiErrorCode.FORBIDDEN, "Only a platform admin or school ICT admin can moderate contests")
        return user
    }

    /** A school contest writes to that school's audit trail; a global one uses the platform trail. */
    private fun auditContest(
        contest: ContestEntity,
        actor: com.afrithecus.brainbox.api.identity.entity.UserEntity?,
        action: String,
    ) {
        val schoolId = contest.schoolId
        if (schoolId == null) {
            auditLog.recordPlatform(actor, action, contest.id.toString(), contest.title)
        } else {
            auditLog.record(schoolId, actor, action)
        }
    }

    private fun notifyRegistrants(
        contest: ContestEntity,
        title: String,
        message: String,
        kind: String,
        urgency: NotificationUrgency,
    ) {
        registrationRepository.findAllByContestId(contest.id).forEach { registration ->
            notifications.notifyUser(
                userId = registration.studentId,
                title = title,
                message = message,
                type = NotificationType.SYSTEM,
                urgency = urgency,
                actionRoute = "contest_detail/" + contest.id,
                actionLabel = "Open contest",
                metadata = mapOf("kind" to kind, "contestId" to contest.id.toString(), "title" to contest.title),
            )
        }
    }
}
