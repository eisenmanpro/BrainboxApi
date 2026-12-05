package com.afrithecus.brainbox.api.contests

import com.afrithecus.brainbox.api.contests.entity.ContestEntity
import com.afrithecus.brainbox.api.contests.entity.ContestSessionEntity
import com.afrithecus.brainbox.api.contests.entity.ContestSubmissionEntity
import com.afrithecus.brainbox.api.contests.model.ContestLifecycle
import com.afrithecus.brainbox.api.contests.repository.ContestQuestionRepository
import com.afrithecus.brainbox.api.contests.repository.ContestRepository
import com.afrithecus.brainbox.api.contests.repository.ContestSessionRepository
import com.afrithecus.brainbox.api.contests.repository.ContestSubmissionRepository
import com.afrithecus.brainbox.api.contests.web.ContestResultPayload
import com.afrithecus.brainbox.api.exams.AutoGrader
import com.afrithecus.brainbox.api.exams.model.SessionStatus
import com.afrithecus.brainbox.api.exams.web.QuestionResultPayload
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Server-side contest grading shared by explicit submit and the deadline auto-submit.
 *
 * Keeping one grader means a late learner and an on-time learner are scored by the same
 * rules, and publishing results can flush any session the deadline sweep has not reached.
 */
@Service
class ContestGradingService(
    private val contestRepository: ContestRepository,
    private val questionRepository: ContestQuestionRepository,
    private val sessionRepository: ContestSessionRepository,
    private val submissionRepository: ContestSubmissionRepository,
    private val autoGrader: AutoGrader,
    private val mapper: ObjectMapper,
    private val clock: Clock,
) {

    @Transactional
    fun grade(
        contest: ContestEntity,
        session: ContestSessionEntity,
        answerNode: JsonNode,
        now: Instant,
        autoSubmitted: Boolean,
    ): ContestResultPayload {
        // The row lock makes a submit retry, the deadline sweep and a concurrent publish safe:
        // the second caller waits, sees the durable submission and returns it instead of regrading.
        val lockedSession = sessionRepository.findByIdForUpdate(session.id).orElse(session)
        val existing = submissionRepository.findByUserIdAndContestId(lockedSession.userId, contest.id)
        if (existing != null) {
            if (lockedSession.status != SessionStatus.COMPLETED) {
                lockedSession.status = SessionStatus.COMPLETED
                lockedSession.completedAt = existing.submittedAt
                lockedSession.updatedAt = clock.instant()
                sessionRepository.save(lockedSession)
            }
            return resultFromSubmission(contest, lockedSession, existing)
        }
        val questions = questionRepository.findAllByContestIdOrderByOrderIndexAsc(contest.id)
        val totalPoints = questions.sumOf { it.points }
        var score = 0
        var correctCount = 0
        val results = questions.map { question ->
            val userValue = answerNode.get(question.id.toString())
            val outcome = autoGrader.grade(
                question.qType, question.correctAnswer, question.matchingPairs, question.points, userValue
            )
            score += outcome.pointsEarned
            if (outcome.isCorrect) correctCount++
            QuestionResultPayload(
                questionId = question.id.toString(),
                questionText = question.text,
                isCorrect = outcome.isCorrect,
                userAnswer = userValue?.let(::answerText),
                correctAnswer = question.correctAnswer,
                explanation = question.explanation,
                pointsEarned = outcome.pointsEarned,
            )
        }
        val percentage = if (totalPoints > 0) (score * 100.0 / totalPoints).roundToInt() else 0
        // A late sweep or a grace-period submit must not report a time outside the contest window.
        val effectiveNow = if (now.isAfter(contest.endTime)) contest.endTime else now
        val timeTaken = Duration.between(lockedSession.startedAt, effectiveNow).seconds.toInt().coerceAtLeast(0)
        val flags = integrityFlags(questions.size, timeTaken, lockedSession.answerRevision)
        val integrityScore = (100 - flags.size * INTEGRITY_FLAG_PENALTY).coerceAtLeast(0)

        val submission = ContestSubmissionEntity().apply {
            this.contestId = contest.id
            this.userId = lockedSession.userId
            this.score = score
            this.totalPoints = totalPoints
            this.percentage = percentage
            this.correctCount = correctCount
            this.questionCount = questions.size
            submittedAt = effectiveNow
            answers = mapper.writeValueAsString(answerNode)
            questionResults = mapper.writeValueAsString(results)
            this.integrityScore = integrityScore
            this.integrityFlags = mapper.writeValueAsString(flags)
            this.autoSubmitted = autoSubmitted
        }
        submissionRepository.save(submission)

        lockedSession.status = SessionStatus.COMPLETED
        lockedSession.completedAt = effectiveNow
        lockedSession.updatedAt = now
        lockedSession.answers = mapper.writeValueAsString(answerNode)
        sessionRepository.save(lockedSession)

        return ContestResultPayload(
            contestId = contest.id.toString(),
            userId = lockedSession.userId.toString(),
            score = score,
            totalPoints = totalPoints,
            percentage = percentage,
            correctAnswers = correctCount,
            totalQuestions = questions.size,
            timeTakenSeconds = timeTaken,
            submittedAt = effectiveNow.toEpochMilli(),
            integrityScore = integrityScore,
            integrityFlags = flags,
            answers = answerNode,
            resultsPublished = contest.resultsPublishedAt != null,
            questionResults = if (contest.resultsPublishedAt != null) results else emptyList(),
            autoSubmitted = autoSubmitted,
        )
    }

    /** The durable result for an attempt that already has a submission (idempotent retry). */
    private fun resultFromSubmission(
        contest: ContestEntity,
        session: ContestSessionEntity,
        submission: ContestSubmissionEntity,
    ): ContestResultPayload {
        val published = contest.resultsPublishedAt != null
        val answers = submission.answers?.let { runCatching { mapper.readTree(it) }.getOrNull() }
        val questionResults = if (published) {
            submission.questionResults?.let { raw ->
                runCatching { mapper.readValue(raw, Array<QuestionResultPayload>::class.java).toList() }.getOrNull()
            }.orEmpty()
        } else {
            emptyList()
        }
        val flags = submission.integrityFlags?.let { raw ->
            runCatching { mapper.readValue(raw, Array<String>::class.java).toList() }.getOrNull()
        }.orEmpty()
        val effective = if (submission.submittedAt.isAfter(contest.endTime)) contest.endTime else submission.submittedAt
        val elapsed = Duration.between(session.startedAt, effective).seconds.toInt().coerceAtLeast(0)
        return ContestResultPayload(
            contestId = contest.id.toString(),
            userId = submission.userId.toString(),
            score = submission.score,
            totalPoints = submission.totalPoints,
            percentage = submission.percentage,
            correctAnswers = submission.correctCount,
            totalQuestions = submission.questionCount,
            timeTakenSeconds = elapsed,
            submittedAt = effective.toEpochMilli(),
            integrityScore = submission.integrityScore,
            integrityFlags = flags,
            answers = answers,
            resultsPublished = published,
            questionResults = questionResults,
            autoSubmitted = submission.autoSubmitted,
        )
    }

    /**
     * Deadline sweep: grade every session still IN_PROGRESS once its contest window (plus the
     * submission grace) has passed. A learner who lost the connection at the final second keeps
     * the answers already synced to the server instead of losing the whole attempt.
     *
     * No Kotlin default argument here: a default that reads [clock] would be resolved on the
     * CGLIB transaction proxy, whose fields are not initialised, and throw an NPE.
     */
    @Transactional
    fun autoSubmitExpired(): Int = sweepExpired(clock.instant())

    private fun sweepExpired(now: Instant): Int {
        var graded = 0
        sessionRepository.findAllByStatus(SessionStatus.IN_PROGRESS).forEach { session ->
            val contest = contestRepository.findById(session.contestId).orElse(null) ?: return@forEach
            if (contest.lifecycle != ContestLifecycle.PUBLISHED || contest.resultsPublishedAt != null) return@forEach
            if (now.isBefore(contest.endTime.plusSeconds(SUBMIT_GRACE_SECONDS))) return@forEach
            if (session.startedAt.isAfter(contest.endTime)) {
                session.status = SessionStatus.COMPLETED
                session.completedAt = contest.endTime
                session.updatedAt = now
                sessionRepository.save(session)
                return@forEach
            }
            if (submissionRepository.findByUserIdAndContestId(session.userId, contest.id) != null) {
                session.status = SessionStatus.COMPLETED
                session.completedAt = contest.endTime
                session.updatedAt = now
                sessionRepository.save(session)
                return@forEach
            }
            grade(
                contest = contest,
                session = session,
                answerNode = session.answers?.let { runCatching { mapper.readTree(it) }.getOrNull() }
                    ?.takeIf { it.isObject } ?: mapper.createObjectNode(),
                now = now,
                autoSubmitted = true,
            )
            graded++
        }
        return graded
    }

    /** Flush this contest's open sessions before its results become visible. */
    @Transactional
    fun autoSubmitOutstanding(contest: ContestEntity, now: Instant) {
        if (contest.resultsPublishedAt != null) return
        sessionRepository.findAllByContestIdAndStatus(contest.id, SessionStatus.IN_PROGRESS).forEach { session ->
            if (session.startedAt.isAfter(contest.endTime) ||
                submissionRepository.findByUserIdAndContestId(session.userId, contest.id) != null) {
                session.status = SessionStatus.COMPLETED
                session.completedAt = contest.endTime
                session.updatedAt = now
                sessionRepository.save(session)
                return@forEach
            }
            grade(
                contest = contest,
                session = session,
                answerNode = session.answers?.let { runCatching { mapper.readTree(it) }.getOrNull() }
                    ?.takeIf { it.isObject } ?: mapper.createObjectNode(),
                now = now,
                autoSubmitted = true,
            )
        }
    }

    private fun integrityFlags(questionCount: Int, timeTaken: Int, answerRevision: Int): List<String> {
        val flags = mutableListOf<String>()
        if (timeTaken < minimumSecondsFor(questionCount)) flags.add("ABNORMALLY_FAST")
        // Server-observed answer revisions, not client-supplied velocity telemetry.
        if (answerRevision >= 3 && timeTaken < answerRevision * MIN_SECONDS_PER_REVISION) {
            flags.add("ABNORMAL_VELOCITY")
        }
        return flags
    }

    private fun answerText(node: JsonNode): String = when {
        node.isValueNode -> node.asString()
        node.isArray -> (0 until node.size()).joinToString(", ") { node.get(it).asString() }
        node.isObject -> node.properties().joinToString(", ") { it.key + ": " + it.value.asString() }
        else -> node.toString()
    }

    private fun minimumSecondsFor(questionCount: Int): Int = max(10, questionCount * MIN_SECONDS_PER_QUESTION)

    companion object {
        /** A short window after the deadline so a reconnecting client can still submit. */
        const val SUBMIT_GRACE_SECONDS = 120L

        private const val INTEGRITY_FLAG_PENALTY = 25
        private const val MIN_SECONDS_PER_QUESTION = 3
        private const val MIN_SECONDS_PER_REVISION = 1
    }
}
