package com.afrithecus.brainbox.api.contests

import com.afrithecus.brainbox.api.auth.web.AuthResponse
import com.afrithecus.brainbox.api.contests.entity.ContestRegistrationEntity
import com.afrithecus.brainbox.api.contests.entity.ContestSubmissionEntity
import com.afrithecus.brainbox.api.contests.repository.ContestRegistrationRepository
import com.afrithecus.brainbox.api.contests.repository.ContestRepository
import com.afrithecus.brainbox.api.contests.repository.ContestSessionRepository
import com.afrithecus.brainbox.api.contests.repository.ContestSubmissionRepository
import com.afrithecus.brainbox.api.contests.web.ContestPayload
import com.afrithecus.brainbox.api.contests.web.ContestResultPayload
import com.afrithecus.brainbox.api.contests.web.ContestSessionResponse
import com.afrithecus.brainbox.api.contests.web.CreateContestQuestionRequest
import com.afrithecus.brainbox.api.contests.web.CreateContestRequest
import com.afrithecus.brainbox.api.contests.web.LeaderboardPayload
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.crypto.password.PasswordEncoder
import jakarta.persistence.EntityManager
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Contest session, server-graded submit and leaderboard (doc 05 §1.5-§1.7).
 * Contests are seeded ONGOING (registration endpoint requires UPCOMING and is
 * covered separately), so registration rows are inserted directly.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ContestsSessionWebTests(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val objectMapper: ObjectMapper,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
    @Autowired private val registrationRepository: ContestRegistrationRepository,
    @Autowired private val contestRepository: ContestRepository,
    @Autowired private val sessionRepository: ContestSessionRepository,
    @Autowired private val submissionRepository: ContestSubmissionRepository,
    @Autowired private val grading: ContestGradingService,
    @Autowired private val entityManager: EntityManager,
) {

    private fun signup(phone: String): AuthResponse {
        val body = """{"name":"User ${phone}","phoneNumber":"${phone}","password":"password123","role":"STUDENT"}"""
        val response = mockMvc.perform(
            post("/auth/signup").header("X-Device-Id", "dev")
                .contentType(MediaType.APPLICATION_JSON).content(body)
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val auth = objectMapper.readValue(response, AuthResponse::class.java)
        // Contest visibility is grade-level; give the fixture the grade its contests use.
        userRepository.findById(java.util.UUID.fromString(auth.user.id)).ifPresent {
            it.gradeLevel = "Form 3"
            userRepository.save(it)
        }
        return auth
    }

    private fun adminToken(): String {
        val n = nextAdmin.incrementAndGet()
        val email = "admin" + n + "@csession.test"
        val admin = UserEntity().apply {
            phoneNumber = "0798" + (900 + n)
            this.email = email
            passwordHash = passwordEncoder.encode("adminpass123") ?: error("encode")
            name = "CS Admin"
            role = Role.ADMIN
            isVerified = true
            isActive = true
        }
        userRepository.save(admin)
        val login = mockMvc.perform(
            post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("""{"identifier":"${email}","password":"adminpass123"}""")
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(login, AuthResponse::class.java).sessionToken!!
    }

    private fun auth(token: String) = "Bearer " + token

    private fun entitled(phone: String): AuthResponse {
        val student = signup(phone)
        val admin = adminToken()
        mockMvc.perform(
            post("/admin/users/${student.user.id}/approve").header("Authorization", auth(admin))
        ).andExpect(status().isNoContent)
        mockMvc.perform(
            post("/admin/users/${student.user.id}/subscription").header("Authorization", auth(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"tier":"EXPLORER","expiryDate":${Instant.now().plusSeconds(2L * 24 * 3600).toEpochMilli()}}""")
        ).andExpect(status().isNoContent)
        return student
    }

    private fun seedOngoing(title: String): String {
        val now = Instant.now()
        val request = CreateContestRequest(
            title = title, subject = "General", grade = "Form 3",
            startTime = now.minusSeconds(3600).toEpochMilli(),
            endTime = now.plusSeconds(3600).toEpochMilli(),
            prize = "Prize",
            questions = listOf(
                CreateContestQuestionRequest(text = "2+2?", type = "MCQ", options = listOf("3", "4"), correctAnswer = "4", points = 2),
                CreateContestQuestionRequest(text = "3+3?", type = "MCQ", options = listOf("5", "6"), correctAnswer = "6", points = 3),
                CreateContestQuestionRequest(text = "1+1?", type = "MCQ", options = listOf("2", "3"), correctAnswer = "2", points = 1),
            ),
        )
        val body = objectMapper.writeValueAsString(request)
        val response = mockMvc.perform(
            post("/admin/contests").header("Authorization", auth(adminToken()))
                .contentType(MediaType.APPLICATION_JSON).content(body)
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(response, ContestPayload::class.java).id
    }

    private fun publishResults(contestId: String) {
        val contest = contestRepository.findById(UUID.fromString(contestId)).orElseThrow()
        contest.resultsPublishedAt = Instant.now()
        contestRepository.save(contest)
    }

    private fun registerAndStart(student: AuthResponse, contestId: String): ContestSessionResponse {
        val contestIdUuid = UUID.fromString(contestId)
        if (registrationRepository.findByStudentIdAndContestId(UUID.fromString(student.user.id), contestIdUuid) == null) {
            registrationRepository.save(
                ContestRegistrationEntity().apply {
                    studentId = UUID.fromString(student.user.id)
                    this.contestId = contestIdUuid
                }
            )
        }
        val body = mockMvc.perform(
            get("/contests/${contestId}/session").header("Authorization", auth(student.sessionToken!!))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(body, ContestSessionResponse::class.java)
    }

    @Test
    fun `registered student starts a key withheld session and syncs progress`() {
        val student = entitled("0781000001")
        val contestId = seedOngoing("Session Cup")
        val session = registerAndStart(student, contestId)

        check(session.status == "IN_PROGRESS")
        check(session.questions.size == 3)
        check(!objectMapper.writeValueAsString(session).contains("correctAnswer"))
        check(session.timeRemainingSeconds > 0)

        val qid = session.questions.first().id
        val sync = objectMapper.writeValueAsString(
            mapOf("answers" to mapOf(qid to "4"), "currentQuestionIndex" to 1)
        )
        mockMvc.perform(
            post("/contests/${contestId}/session/sync").header("Authorization", auth(student.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON).content(sync)
        ).andExpect(status().isOk)

        val resumed = mockMvc.perform(
            get("/contests/${contestId}/session").header("Authorization", auth(student.sessionToken!!))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val resumedSession = objectMapper.readValue(resumed, ContestSessionResponse::class.java)
        check(resumedSession.currentQuestionIndex == 1)
        check(resumedSession.answers != null)
    }

    @Test
    fun `unregistered students cannot start and server grades the submit`() {
        val stranger = entitled("0781000002")
        val contestId = seedOngoing("Locked Cup")
        mockMvc.perform(
            get("/contests/${contestId}/session").header("Authorization", auth(stranger.sessionToken!!))
        ).andExpect(status().isForbidden)

        val student = entitled("0781000003")
        val session = registerAndStart(student, contestId)
        val qids = session.questions.map { it.id }
        val stored = sessionRepository.findByUserIdAndContestId(UUID.fromString(student.user.id), UUID.fromString(contestId))
            ?: error("session fixture missing")
        stored.startedAt = Instant.now().minusSeconds(45)
        sessionRepository.saveAndFlush(stored)
        entityManager.clear()
        val submitBody = objectMapper.writeValueAsString(
            mapOf(qids[0] to "3", qids[1] to "6", qids[2] to "2")
        )
        val resultBody = mockMvc.perform(
            post("/contests/${contestId}/submit").header("Authorization", auth(student.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON).content(submitBody)
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val result = objectMapper.readValue(resultBody, ContestResultPayload::class.java)
        check(result.score == 4)
        check(result.totalPoints == 6)
        check(result.percentage == 67)
        check(result.correctAnswers == 2)
        check(result.integrityScore in 0..100)
        check(result.integrityFlags is List<String>)
        check(!result.resultsPublished)
        check(result.questionResults.isEmpty())
        check(!resultBody.contains("\"correctAnswer\""))
        check(result.timeTakenSeconds >= 40) { "expected elapsed time, got " + result.timeTakenSeconds }

        mockMvc.perform(
            get("/contests/${contestId}/result").header("Authorization", auth(student.sessionToken!!))
        ).andExpect(status().isConflict)

        publishResults(contestId)

        mockMvc.perform(
            get("/contests/${contestId}/result").header("Authorization", auth(student.sessionToken!!))
        ).andExpect(status().isOk)

        mockMvc.perform(
            get("/contests/${contestId}/session").header("Authorization", auth(student.sessionToken!!))
        ).andExpect(status().isConflict)

        val secondSubmit = mockMvc.perform(
            post("/contests/${contestId}/submit").header("Authorization", auth(student.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON).content(submitBody)
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val retried = objectMapper.readValue(secondSubmit, ContestResultPayload::class.java)
        check(retried.score == result.score)
        check(retried.submittedAt == result.submittedAt)
    }

    @Test
    fun `leaderboard ranks by server score and includes the user entry`() {
        val winner = entitled("0781000004")
        val loser = entitled("0781000005")
        val contestId = seedOngoing("Ranked Cup")

        val winnerSession = registerAndStart(winner, contestId)
        val loserSession = registerAndStart(loser, contestId)
        val wIds = winnerSession.questions.map { it.id }
        val lIds = loserSession.questions.map { it.id }

        val winnerSubmit = objectMapper.writeValueAsString(
            mapOf(wIds[0] to "4", wIds[1] to "6", wIds[2] to "2")
        )
        val loserSubmit = objectMapper.writeValueAsString(
            mapOf(lIds[0] to "3", lIds[1] to "5", lIds[2] to "3")
        )
        mockMvc.perform(
            post("/contests/${contestId}/submit").header("Authorization", auth(winner.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON).content(winnerSubmit)
        ).andExpect(status().isOk)
        mockMvc.perform(
            post("/contests/${contestId}/submit").header("Authorization", auth(loser.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON).content(loserSubmit)
        ).andExpect(status().isOk)

        mockMvc.perform(
            get("/contests/${contestId}/leaderboard").header("Authorization", auth(loser.sessionToken!!))
        ).andExpect(status().isConflict)

        publishResults(contestId)

        val board = mockMvc.perform(
            get("/contests/${contestId}/leaderboard").header("Authorization", auth(loser.sessionToken!!))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val payload = objectMapper.readValue(board, LeaderboardPayload::class.java)
        check(payload.entries.size == 2)
        check(payload.totalParticipants == 2)
        check(payload.entries[0].score == 6)
        check(payload.entries[0].rank == 1)
        check(payload.entries[1].rank == 2)
        check(payload.userEntry?.rank == 2)
        check(payload.userEntry?.score == 0)
    }

    @Test
    fun tiedScoresShareTheSameRankOnTheLeaderboard() {
        val first = entitled("0781000011")
        val second = entitled("0781000012")
        val contestId = seedOngoing("Tie Cup")
        val a = registerAndStart(first, contestId)
        val b = registerAndStart(second, contestId)
        val answersA = a.questions.associate { it.id to when (it.text) { "2+2?" -> "4"; "3+3?" -> "6"; else -> "2" } }
        val answersB = b.questions.associate { it.id to when (it.text) { "2+2?" -> "4"; "3+3?" -> "6"; else -> "2" } }
        mockMvc.perform(
            post("/contests/" + contestId + "/submit").header("Authorization", auth(first.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(mapOf("answers" to answersA)))
        ).andExpect(status().isOk)
        mockMvc.perform(
            post("/contests/" + contestId + "/submit").header("Authorization", auth(second.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(mapOf("answers" to answersB)))
        ).andExpect(status().isOk)

        publishResults(contestId)
        val board = mockMvc.perform(
            get("/contests/" + contestId + "/leaderboard").header("Authorization", auth(first.sessionToken!!))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val payload = objectMapper.readValue(board, LeaderboardPayload::class.java)
        check(payload.entries.size == 2)
        check(payload.totalParticipants == 2)
        check(payload.entries.all { it.rank == 1 }) { "tied scores must share rank 1: " + payload.entries.map { it.rank } }
        check(payload.userEntry?.rank == 1)
    }

    @Test
    fun `multi-select and matching answers grade and telemetry becomes integrity flags`() {
        val student = entitled("0781000006")
        val now = Instant.now()
        val request = CreateContestRequest(
            title = "Shapes Cup",
            subject = "Science & Technology",
            grade = "Form 3",
            startTime = now.minusSeconds(3600).toEpochMilli(),
            endTime = now.plusSeconds(3600).toEpochMilli(),
            questions = listOf(
                CreateContestQuestionRequest(
                    text = "Select the gases plants absorb.",
                    type = "MULTI_SELECT",
                    options = listOf("Oxygen", "Carbon dioxide", "Nitrogen"),
                    correctAnswer = "Carbon dioxide",
                    points = 2,
                ),
                CreateContestQuestionRequest(
                    text = "Match the organ to its job.",
                    type = "MATCHING",
                    matchingPairs = mapOf("Heart" to "Pumps blood", "Lungs" to "Exchange gases"),
                    points = 3,
                ),
            ),
        )
        val created = mockMvc.perform(
            post("/admin/contests").header("Authorization", auth(adminToken()))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val contestId = objectMapper.readValue(created, ContestPayload::class.java).id

        val session = registerAndStart(student, contestId)
        check(!objectMapper.writeValueAsString(session).contains("matchingPairs"))
        val matchingQ = session.questions.first { it.type == "MATCHING" }
        check(matchingQ.matchingLeft?.size == 2)
        check(matchingQ.matchingRight?.size == 2)
        val multi = session.questions.first { it.type == "MULTI_SELECT" }

        val answers = mapOf(
            multi.id to listOf("Carbon dioxide"),
            matchingQ.id to mapOf("Heart" to "Pumps blood", "Lungs" to "Exchange gases"),
        )
        // Three distinct server-observed answer maps give a high revision count without elapsed time.
        listOf(
            mapOf(multi.id to listOf("Oxygen")),
            mapOf(multi.id to listOf("Carbon dioxide")),
            answers,
        ).forEach { revision ->
            mockMvc.perform(
                post("/contests/" + contestId + "/session/sync").header("Authorization", auth(student.sessionToken!!))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(mapOf("answers" to revision)))
            ).andExpect(status().isOk)
        }
        val body = objectMapper.writeValueAsString(
            mapOf(
                "answers" to answers,
                // Deliberately spoofed client telemetry must not create a TAB_OUT flag.
                "telemetry" to mapOf(
                    "tabOutCount" to 3,
                    "answerVelocities" to listOf(80.0, 90.0, 70.0),
                    "submittedAtMs" to now.toEpochMilli(),
                ),
            )
        )
        val resultBody = mockMvc.perform(
            post("/contests/" + contestId + "/submit").header("Authorization", auth(student.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON).content(body)
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val result = objectMapper.readValue(resultBody, ContestResultPayload::class.java)
        check(result.score == 5) { "expected 5 points, got " + result.score }
        check(result.integrityFlags.contains("ABNORMALLY_FAST"))
        check(result.integrityFlags.contains("ABNORMAL_VELOCITY"))
        check(!result.integrityFlags.contains("TAB_OUT")) { "client telemetry must not set the score" }
        check(result.integrityScore == (100 - result.integrityFlags.size * 25).coerceAtLeast(0))

        mockMvc.perform(
            get("/contests/" + contestId + "/result").header("Authorization", auth(student.sessionToken!!))
        ).andExpect(status().isConflict)

        publishResults(contestId)

        val durable = mockMvc.perform(
            get("/contests/" + contestId + "/result").header("Authorization", auth(student.sessionToken!!))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val stored = objectMapper.readValue(durable, ContestResultPayload::class.java)
        check(stored.score == 5)
        check(stored.integrityFlags.contains("ABNORMAL_VELOCITY"))
        check(!stored.integrityFlags.contains("TAB_OUT"))
    }

    @Test
    fun `leaderboard returns only the top three ranks and the viewer row`() {
        val students = (1..5).map { entitled("078100002" + it) }
        val contestId = seedOngoing("Podium Cup")
        val contestUuid = UUID.fromString(contestId)
        val scores = listOf(10, 8, 6, 4, 2)
        students.forEachIndexed { index, student ->
            submissionRepository.save(ContestSubmissionEntity().apply {
                this.contestId = contestUuid
                this.userId = UUID.fromString(student.user.id)
                score = scores[index]
                totalPoints = 10
                percentage = scores[index] * 10
                correctCount = 1
                questionCount = 3
                submittedAt = Instant.now().plusSeconds(index.toLong())
            })
        }
        publishResults(contestId)

        val viewer = students[3] // score 4, rank 4
        val board = mockMvc.perform(
            get("/contests/" + contestId + "/leaderboard").header("Authorization", auth(viewer.sessionToken!!))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val payload = objectMapper.readValue(board, LeaderboardPayload::class.java)
        check(payload.entries.size == 3) { "podium must be three rows, got " + payload.entries.size }
        check(payload.entries.map { it.rank } == listOf(1, 2, 3))
        check(payload.totalParticipants == 5)
        check(payload.userEntry?.rank == 4)
        check(payload.userEntry?.score == 4)
    }

    @Test
    fun `deadline sweep grades the answers a disconnected learner synced`() {
        val student = entitled("0781000014")
        val contestId = seedOngoing("Sweep Cup")
        val session = registerAndStart(student, contestId)
        // The fixture started just now; move it back so the deadline is genuinely after the start.
        val attempt = sessionRepository.findByUserIdAndContestId(
            UUID.fromString(student.user.id), UUID.fromString(contestId)
        ) ?: error("session fixture missing")
        attempt.startedAt = Instant.now().minusSeconds(600)
        sessionRepository.saveAndFlush(attempt)
        entityManager.clear()
        val qids = session.questions.map { it.id }
        val sync = objectMapper.writeValueAsString(
            mapOf("answers" to mapOf(qids[0] to "4", qids[1] to "6", qids[2] to "2"))
        )
        mockMvc.perform(
            post("/contests/" + contestId + "/session/sync").header("Authorization", auth(student.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON).content(sync)
        ).andExpect(status().isOk)

        // The window closes and the submission grace passes without a live submit.
        val contest = contestRepository.findById(UUID.fromString(contestId)).orElseThrow()
        contest.endTime = Instant.now().minusSeconds(ContestGradingService.SUBMIT_GRACE_SECONDS + 60)
        contestRepository.saveAndFlush(contest)
        entityManager.clear()

        val graded = grading.autoSubmitExpired()
        check(graded >= 1) { "expected the sweep to grade at least one attempt, got " + graded }

        val submission = submissionRepository.findByUserIdAndContestId(
            UUID.fromString(student.user.id), UUID.fromString(contestId)
        ) ?: error("auto-submit did not create a submission")
        check(submission.autoSubmitted)
        check(submission.score == 6)
        check(submission.percentage == 100)

        val stored = sessionRepository.findByUserIdAndContestId(
            UUID.fromString(student.user.id), UUID.fromString(contestId)
        ) ?: error("session fixture missing")
        check(stored.status.name == "COMPLETED")
    }

    @Test
    fun `sync after the deadline without a session is rejected`() {
        val student = entitled("0781000015")
        val contestId = seedOngoing("No Session Cup")
        registrationRepository.save(ContestRegistrationEntity().apply {
            this.contestId = UUID.fromString(contestId)
            this.studentId = UUID.fromString(student.user.id)
            registeredAt = Instant.now()
        })
        val contest = contestRepository.findById(UUID.fromString(contestId)).orElseThrow()
        contest.endTime = Instant.now().minusSeconds(30)
        contestRepository.saveAndFlush(contest)
        entityManager.clear()

        val body = objectMapper.writeValueAsString(mapOf("answers" to emptyMap<String, String>()))
        mockMvc.perform(
            post("/contests/" + contestId + "/session/sync").header("Authorization", auth(student.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON).content(body)
        ).andExpect(status().isConflict)
    }

    @Test
    fun `cold resume of an existing session works inside the grace window`() {
        val student = entitled("0781000016")
        val contestId = seedOngoing("Cold Resume Cup")
        registerAndStart(student, contestId)
        val stored = sessionRepository.findByUserIdAndContestId(
            UUID.fromString(student.user.id), UUID.fromString(contestId)
        ) ?: error("session fixture missing")
        stored.startedAt = Instant.now().minusSeconds(600)
        sessionRepository.saveAndFlush(stored)
        entityManager.clear()

        val contest = contestRepository.findById(UUID.fromString(contestId)).orElseThrow()
        contest.endTime = Instant.now().minusSeconds(30)
        contestRepository.saveAndFlush(contest)
        entityManager.clear()

        mockMvc.perform(
            get("/contests/" + contestId + "/session").header("Authorization", auth(student.sessionToken!!))
        ).andExpect(status().isOk)
    }

    @Test
    fun `global leaderboard is participants only`() {
        val stranger = entitled("0781000026")
        val contestId = seedOngoing("Private Podium Cup")
        publishResults(contestId)
        mockMvc.perform(
            get("/contests/" + contestId + "/leaderboard").header("Authorization", auth(stranger.sessionToken!!))
        ).andExpect(status().isForbidden)
    }

    private companion object {
        val nextAdmin = AtomicInteger(0)
    }
}
