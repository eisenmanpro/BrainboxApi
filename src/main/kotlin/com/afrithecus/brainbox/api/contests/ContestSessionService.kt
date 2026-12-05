package com.afrithecus.brainbox.api.contests

import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.common.error.conflict
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.contests.admin.ContestAuthoringService
import com.afrithecus.brainbox.api.contests.entity.ContestEntity
import com.afrithecus.brainbox.api.contests.entity.ContestSessionEntity
import com.afrithecus.brainbox.api.contests.model.ContestLifecycle
import com.afrithecus.brainbox.api.contests.model.ContestStatus
import com.afrithecus.brainbox.api.contests.repository.ContestRegistrationRepository
import com.afrithecus.brainbox.api.contests.repository.ContestRepository
import com.afrithecus.brainbox.api.contests.repository.ContestSessionRepository
import com.afrithecus.brainbox.api.contests.repository.ContestSubmissionRepository
import com.afrithecus.brainbox.api.contests.web.ContestResultPayload
import com.afrithecus.brainbox.api.contests.web.ContestSessionResponse
import com.afrithecus.brainbox.api.exams.model.SessionStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Instant
import java.security.MessageDigest
import java.util.UUID

/**
 * Contest session lifecycle (doc 05 §1.5-§1.6): start/resume within the server
 * window, idempotent progress sync, submit with server-side grading and
 * server-computed integrity signals. Timer is driven by the contest end time.
 *
 * A short grace window after the deadline lets a reconnecting client submit; after that the
 * [ContestGradingService] deadline sweep grades the answers already stored on the server.
 */
@Service
class ContestSessionService(
    private val contestRepository: ContestRepository,
    private val registrationRepository: ContestRegistrationRepository,
    private val sessionRepository: ContestSessionRepository,
    private val submissionRepository: ContestSubmissionRepository,
    private val authoring: ContestAuthoringService,
    private val grading: ContestGradingService,
    private val mapper: ObjectMapper,
    private val clock: Clock,
) {

    @Transactional
    fun start(userId: UUID, contestIdRaw: String): ContestSessionResponse {
        val contest = registeredContest(userId, contestIdRaw)
        val now = clock.instant()
        val existing = sessionRepository.findByUserIdAndContestId(userId, contest.id)
        if (existing != null && existing.status == SessionStatus.COMPLETED) {
            throw conflict("Contest already submitted. Results appear when your teacher publishes them.")
        }
        val ongoing = authoring.statusOf(contest) == ContestStatus.ONGOING
        val grace = graceOpen(contest, now)
        if (existing != null && existing.startedAt.isAfter(contest.endTime)) {
            throw conflict("Contest is not currently ongoing")
        }
        if (existing == null && !ongoing) throw conflict("Contest is not currently ongoing")
        if (existing != null && !ongoing && !grace) throw conflict("Contest is not currently ongoing")
        val session = existing ?: ContestSessionEntity().apply {
            this.contestId = contest.id
            this.userId = userId
            status = SessionStatus.IN_PROGRESS
            startedAt = now
            updatedAt = now
        }.also { sessionRepository.save(it) }
        val remaining = if (ongoing) {
            java.time.Duration.between(now, contest.endTime).seconds.coerceAtLeast(0).toInt()
        } else {
            0
        }
        return toSession(contest, session, remaining)
    }

    @Transactional
    fun sync(userId: UUID, contestIdRaw: String, body: JsonNode): Boolean {
        val contest = activeContest(userId, contestIdRaw, requireRegistered = true, allowGrace = true)
        val now = clock.instant()
        val session = sessionRepository.findByUserIdAndContestIdForUpdate(userId, contest.id)
            ?: throw conflict("No contest session in progress; start one first")
        if (session.status == SessionStatus.COMPLETED) return false
        // Only an attempt that actually started before the deadline may use the grace window.
        if (session.startedAt.isAfter(contest.endTime)) throw conflict("Contest has ended")
        val maxIndex = (authoring.questionsOf(contest.id).size - 1).coerceAtLeast(0)
        val answersNode = body.get("answers")?.takeIf { it.isObject }
        if (answersNode != null) {
            val json = mapper.writeValueAsString(answersNode)
            val hash = sha256(json)
            if (hash != session.answerHash) {
                session.answerRevision += 1
                session.answerHash = hash
            }
            session.answers = json
        }
        body.get("currentQuestionIndex")?.takeIf { it.isNumber }?.let {
            session.currentIndex = it.intValue().coerceIn(0, maxIndex)
        }
        session.lastSyncedAt = now
        session.updatedAt = now
        sessionRepository.save(session)
        return true
    }

    @Transactional
    fun submit(userId: UUID, contestIdRaw: String, answersBody: JsonNode): ContestResultPayload {
        if (!answersBody.isObject) throw invalidArgument("submit body must be a JSON object of answers")
        // Two accepted shapes: the flat questionId->answer map (old clients) and
        // {answers:{...}, telemetry:{...}} (current). Client telemetry is accepted but no longer
        // trusted for the integrity score; only server-observed sync events contribute.
        val answerNode = answersBody.get("answers")?.takeIf { it.isObject } ?: answersBody
        val contest = activeContest(userId, contestIdRaw, requireRegistered = true, allowGrace = true)
        val now = clock.instant()
        val session = sessionRepository.findByUserIdAndContestIdForUpdate(userId, contest.id)
            ?: throw ApiException(ApiErrorCode.CONFLICT, "No contest session in progress; start one first")
        if (session.startedAt.isAfter(contest.endTime)) throw conflict("Contest has ended")
        if (session.status == SessionStatus.COMPLETED &&
            submissionRepository.findByUserIdAndContestId(userId, contest.id) == null) {
            throw conflict("Contest already submitted")
        }
        // grade() re-checks the durable submission and returns it, so a retry is idempotent.
        return grading.grade(
            contest = contest,
            session = session,
            answerNode = answerNode,
            now = now,
            autoSubmitted = false,
        )
    }

    /** Called by the deadline scheduler; returns how many attempts were graded. */
    fun autoSubmitExpired(): Int = grading.autoSubmitExpired()

    // ------------------------------------------------------------ internals

    private fun activeContest(
        userId: UUID,
        raw: String,
        requireRegistered: Boolean,
        allowGrace: Boolean = false,
    ): ContestEntity {
        val contest = registeredContest(userId, raw, requireRegistered)
        val now = clock.instant()
        val withinGrace = allowGrace && graceOpen(contest, now)
        if (authoring.statusOf(contest) != ContestStatus.ONGOING && !withinGrace) {
            throw conflict("Contest is not currently ongoing")
        }
        return contest
    }

    /** The grace is for reconnecting an attempt that already existed; a finalised contest closes at once. */
    private fun graceOpen(contest: ContestEntity, now: Instant): Boolean =
        contest.finalisedAt == null &&
            contest.resultsPublishedAt == null &&
            !now.isAfter(contest.endTime.plusSeconds(ContestGradingService.SUBMIT_GRACE_SECONDS))

    private fun registeredContest(
        userId: UUID,
        raw: String,
        requireRegistered: Boolean = true,
    ): ContestEntity {
        val id = runCatching { UUID.fromString(raw) }.getOrNull()
            ?: throw invalidArgument("contest id is not a valid identifier")
        val contest = contestRepository.findById(id).orElse(null)
            ?: throw notFound("Contest not found")
        if (contest.lifecycle != ContestLifecycle.PUBLISHED) throw notFound("Contest not found")
        if (requireRegistered && registrationRepository.findByStudentIdAndContestId(userId, contest.id) == null) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Register for this contest before starting")
        }
        return contest
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun toSession(contest: ContestEntity, session: ContestSessionEntity, remaining: Int): ContestSessionResponse {
        val questions = authoring.questionsOf(contest.id)
            .map { authoring.toQuestionPayload(it, includeKeys = false) }
        return ContestSessionResponse(
            id = session.id.toString(),
            contestId = contest.id.toString(),
            questions = questions,
            currentQuestionIndex = session.currentIndex,
            answers = session.answers?.let { runCatching { mapper.readTree(it) }.getOrNull() },
            startedAt = session.startedAt.toEpochMilli(),
            timeRemainingSeconds = remaining,
            status = session.status.name,
        )
    }
}
