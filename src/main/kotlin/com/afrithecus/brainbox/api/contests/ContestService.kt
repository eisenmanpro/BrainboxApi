package com.afrithecus.brainbox.api.contests

import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.common.error.conflict
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.contests.admin.ContestAuthoringService
import com.afrithecus.brainbox.api.contests.entity.ContestEntity
import com.afrithecus.brainbox.api.contests.entity.ContestRegistrationEntity
import com.afrithecus.brainbox.api.contests.model.ContestLifecycle
import com.afrithecus.brainbox.api.contests.model.ContestScope
import com.afrithecus.brainbox.api.contests.model.ContestStatus
import com.afrithecus.brainbox.api.contests.repository.ContestRegistrationRepository
import com.afrithecus.brainbox.api.contests.repository.ContestRepository
import com.afrithecus.brainbox.api.contests.repository.ContestSessionRepository
import com.afrithecus.brainbox.api.contests.repository.ContestSubmissionRepository
import com.afrithecus.brainbox.api.contests.web.ContestPayload
import com.afrithecus.brainbox.api.contests.web.RegistrationResponse
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubscriptionStatus
import com.afrithecus.brainbox.api.identity.model.SubscriptionTier
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.subscription.SubscriptionService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/**
 * Student contest flows (doc 05 §1.2-§1.4): window-split listings, detail with
 * per-user state, and registration with entitlement + capacity + window checks.
 */
@Service
class ContestService(
    private val contestRepository: ContestRepository,
    private val registrationRepository: ContestRegistrationRepository,
    private val submissionRepository: ContestSubmissionRepository,
    private val sessionRepository: ContestSessionRepository,
    private val authoring: ContestAuthoringService,
    private val userRepository: UserRepository,
    private val subscriptionService: SubscriptionService,
    private val schoolRepository: com.afrithecus.brainbox.api.identity.repository.SchoolRepository,
    private val mapper: tools.jackson.databind.ObjectMapper,
    private val clock: Clock,
) {

    @Transactional(readOnly = true)
    fun listByWindow(userId: UUID, status: ContestStatus): List<ContestPayload> {
        val user = userRepository.findById(userId).orElseThrow { notFound("User not found") }
        return published()
            .filter { visibleTo(user, it) }
            .filter { authoring.statusOf(it) == status }
            .sortedBy { it.startTime }
            .map { enrich(it, userId) }
    }

    @Transactional(readOnly = true)
    fun detail(userId: UUID, contestIdRaw: String): ContestPayload {
        val contest = findPublished(contestIdRaw)
        val user = userRepository.findById(userId).orElseThrow { notFound("User not found") }
        // A contest outside the caller's grade/school answers 404: existence must not leak.
        if (!visibleTo(user, contest)) throw notFound("Contest not found")
        val base = authoring.toPayload(contest, includeQuestions = false, includeKeys = false)
        val registered = registrationRepository.findByStudentIdAndContestId(userId, contest.id) != null
        val submission = submissionRepository.findByUserIdAndContestId(userId, contest.id)
        val published = contest.resultsPublishedAt != null
        val reveal = registered && authoring.statusOf(contest) == ContestStatus.ONGOING && user.role == Role.STUDENT
        return base.copy(
            questions = if (reveal) {
                authoring.questionsOf(contest.id).map { authoring.toQuestionPayload(it, includeKeys = false) }
            } else {
                null
            },
            isUserRegistered = registered,
            userRank = submission?.takeIf { published }?.let {
                submissionRepository.countStrictlyBetter(contest.id, it.score).toInt() + 1
            },
            userScore = submission?.score,
        )
    }

    @Transactional
    fun register(userId: UUID, contestIdRaw: String): RegistrationResponse {
        // Lock the contest row before the capacity check so two concurrent registrations cannot
        // both observe the last seat and oversubscribe a capped contest.
        val contest = findPublishedForUpdate(contestIdRaw)
        val user = userRepository.findById(userId).orElseThrow { notFound("User not found") }
        if (user.role != Role.STUDENT) {
            throw ApiException(
                ApiErrorCode.FORBIDDEN,
                "Only students can register for contests",
                mapOf("reason" to "ROLE_NOT_ALLOWED"),
            )
        }
        if (!visibleTo(user, contest)) {
            throw ApiException(
                ApiErrorCode.FORBIDDEN,
                "This contest is not for your grade",
                mapOf("reason" to "GRADE_MISMATCH"),
            )
        }
        if (contest.entryFee > 0) {
            throw conflict("Paid contests are not available yet")
        }
        val subscription = subscriptionService.view(userId)
        val tier = SubscriptionTier.valueOf(subscription.tier)
        val status = SubscriptionStatus.valueOf(subscription.status)
        val entitled = user.isVerified && tier != SubscriptionTier.BASE && status == SubscriptionStatus.ACTIVE
        if (!entitled) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "An active EXPLORER or PRO subscription is required to join contests")
        }
        if (authoring.statusOf(contest) != ContestStatus.UPCOMING) {
            throw conflict("Contest registration is closed")
        }
        registrationRepository.findByStudentIdAndContestId(userId, contest.id)?.let {
            // A retried registration is idempotent: return the existing row instead of an error.
            return RegistrationResponse(success = true, message = "Registered", registrationId = it.id.toString())
        }
        contest.maxParticipants?.let { max ->
            if (registrationRepository.countByContestId(contest.id) >= max) {
                throw conflict("Contest is full")
            }
        }
        val registration = ContestRegistrationEntity().apply {
            contestId = contest.id
            studentId = userId
            registeredAt = clock.instant()
        }
        registrationRepository.save(registration)
        return RegistrationResponse(success = true, message = "Registered", registrationId = registration.id.toString())
    }

    /**
     * The learner withdraws before the window opens. This is a real delete of the registration, not
     * a hidden flag, so capacity is returned to other students.
     */
    @Transactional
    fun withdraw(userId: UUID, contestIdRaw: String) {
        val contest = findPublished(contestIdRaw)
        val user = userRepository.findById(userId).orElseThrow { notFound("User not found") }
        if (user.role != Role.STUDENT) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Only students can withdraw from contests")
        }
        if (authoring.statusOf(contest) != ContestStatus.UPCOMING) {
            throw conflict("You can only withdraw before the contest starts")
        }
        registrationRepository.deleteByStudentIdAndContestId(userId, contest.id)
    }

    /** The learner's own durable result (survives beyond the submit screen). */
    @Transactional(readOnly = true)
    fun result(userId: UUID, contestIdRaw: String): com.afrithecus.brainbox.api.contests.web.ContestResultPayload {
        val contest = findPublished(contestIdRaw)
        if (contest.resultsPublishedAt == null) {
            throw conflict("Results are not published yet")
        }
        val submission = submissionRepository.findByUserIdAndContestId(userId, contest.id)
            ?: throw notFound("No result for this contest")
        val session = sessionRepository.findByUserIdAndContestId(userId, contest.id)
        val elapsed = session?.completedAt?.let {
            java.time.Duration.between(session.startedAt, it).seconds.toInt().coerceAtLeast(0)
        } ?: 0
        return submission.toResultPayload(elapsed)
    }

    @Transactional(readOnly = true)
    fun leaderboard(userId: UUID, contestIdRaw: String): com.afrithecus.brainbox.api.contests.web.LeaderboardPayload {
        val contest = findPublished(contestIdRaw)
        if (contest.resultsPublishedAt == null) {
            throw conflict("Results are not published yet")
        }
        val viewer = userRepository.findById(userId).orElseThrow { notFound("User not found") }
        if (!visibleTo(viewer, contest)) throw notFound("Contest not found")
        val participant = registrationRepository.findByStudentIdAndContestId(userId, contest.id) != null ||
            submissionRepository.findByUserIdAndContestId(userId, contest.id) != null
        // A cross-school contest exposes minors from other schools; only participants may read it.
        if (contest.scope == ContestScope.GLOBAL && !participant) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Join the contest to see the leaderboard")
        }
        val ranked = submissionRepository.findAllByContestId(contest.id)
            .sortedWith(
                compareByDescending<com.afrithecus.brainbox.api.contests.entity.ContestSubmissionEntity> { it.score }
                    .thenBy { it.submittedAt }
            )
        var userEntry: com.afrithecus.brainbox.api.contests.web.LeaderboardEntry? = null
        var previousScore: Int? = null
        var currentRank = 0
        val entries = mutableListOf<com.afrithecus.brainbox.api.contests.web.LeaderboardEntry>()
        ranked.forEachIndexed { index, submission ->
            if (previousScore != submission.score) {
                currentRank = index + 1
                previousScore = submission.score
            }
            val participantUser = userRepository.findById(submission.userId).orElse(null)
            val sameSchool = viewer.schoolId != null && viewer.schoolId == participantUser?.schoolId
            val name = when {
                participantUser == null -> "Student"
                contest.scope == ContestScope.GLOBAL && !sameSchool -> maskName(participantUser.name)
                else -> participantUser.name
            }
            val schoolName = participantUser?.schoolId?.let { schoolRepository.findById(it).orElse(null)?.name }
            val entry = com.afrithecus.brainbox.api.contests.web.LeaderboardEntry(
                rank = currentRank,
                studentName = name,
                score = submission.score,
                schoolName = schoolName,
            )
            if (submission.userId == userId) userEntry = entry
            // The learner payload is a podium, not the full list; ties at third may add rows.
            if (currentRank <= 3 && entries.size < 10) entries += entry
        }
        return com.afrithecus.brainbox.api.contests.web.LeaderboardPayload(
            contestId = contest.id.toString(),
            entries = entries,
            userEntry = userEntry,
            totalParticipants = ranked.size,
        )
    }

    // ------------------------------------------------------------ internals

    /** "Elius Kimani" -> "Elius K." for a learner from another school. */
    private fun maskName(raw: String?): String {
        val parts = (raw ?: "Student").trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return "Student"
        if (parts.size == 1) return parts.first()
        return parts.first() + " " + parts.last().first().uppercaseChar() + "."
    }

    private fun published(): List<ContestEntity> =
        contestRepository.findAllByLifecycle(ContestLifecycle.PUBLISHED)

    /**
     * A contest is a grade-level resource. Global BrainBox contests and school contests are still
     * grade-filtered; SCHOOL/SCHOOL_GRADE additionally require the caller's school. If a contest has
     * no grade token it is treated as open (legacy rows), never as a different grade.
     */
    private fun visibleTo(user: com.afrithecus.brainbox.api.identity.entity.UserEntity, contest: ContestEntity): Boolean =
        ContestVisibility.visibleTo(user, contest)

    private fun com.afrithecus.brainbox.api.contests.entity.ContestSubmissionEntity.toResultPayload(
        elapsedSeconds: Int,
    ): com.afrithecus.brainbox.api.contests.web.ContestResultPayload {
        val answers = answers?.let { runCatching { mapper.readTree(it) }.getOrNull() }
        val questionResults = questionResults?.let {
            runCatching {
                mapper.readValue(it, Array<com.afrithecus.brainbox.api.exams.web.QuestionResultPayload>::class.java).toList()
            }.getOrNull()
        }.orEmpty()
        return com.afrithecus.brainbox.api.contests.web.ContestResultPayload(
            contestId = contestId.toString(),
            userId = userId.toString(),
            score = score,
            totalPoints = totalPoints,
            percentage = percentage,
            correctAnswers = correctCount,
            totalQuestions = questionCount,
            timeTakenSeconds = elapsedSeconds,
            submittedAt = submittedAt.toEpochMilli(),
            integrityScore = integrityScore,
            integrityFlags = integrityFlags?.let {
                runCatching { mapper.readValue(it, Array<String>::class.java).toList() }.getOrNull()
            }.orEmpty(),
            answers = answers,
            resultsPublished = true,
            questionResults = questionResults,
            autoSubmitted = autoSubmitted,
        )
    }

    private fun findPublished(raw: String): ContestEntity {
        val id = runCatching { UUID.fromString(raw) }.getOrNull()
            ?: throw invalidArgument("contest id is not a valid identifier")
        val contest = contestRepository.findById(id).orElse(null)
            ?: throw notFound("Contest not found")
        if (contest.lifecycle != ContestLifecycle.PUBLISHED) throw notFound("Contest not found")
        return contest
    }

    private fun findPublishedForUpdate(raw: String): ContestEntity {
        val id = runCatching { UUID.fromString(raw) }.getOrNull()
            ?: throw invalidArgument("contest id is not a valid identifier")
        val contest = contestRepository.findByIdForUpdate(id).orElse(null)
            ?: throw notFound("Contest not found")
        if (contest.lifecycle != ContestLifecycle.PUBLISHED) throw notFound("Contest not found")
        return contest
    }

    private fun enrich(contest: ContestEntity, userId: UUID): ContestPayload {
        val base = authoring.toPayload(contest, includeQuestions = false, includeKeys = false)
        val registered = registrationRepository.findByStudentIdAndContestId(userId, contest.id) != null
        val submission = submissionRepository.findByUserIdAndContestId(userId, contest.id)
        // Rank is a result: it stays hidden until the author publishes results, on every surface.
        val published = contest.resultsPublishedAt != null
        return base.copy(
            isUserRegistered = registered,
            userScore = submission?.score,
            userRank = submission?.takeIf { published }?.let {
                submissionRepository.countStrictlyBetter(contest.id, it.score).toInt() + 1
            },
        )
    }
}
