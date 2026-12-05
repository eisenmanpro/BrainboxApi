package com.afrithecus.brainbox.api.contests

import com.afrithecus.brainbox.api.auth.web.AuthResponse
import com.afrithecus.brainbox.api.contests.entity.ContestRegistrationEntity
import com.afrithecus.brainbox.api.contests.entity.ContestSessionEntity
import com.afrithecus.brainbox.api.contests.entity.ContestSubmissionEntity
import com.afrithecus.brainbox.api.contests.repository.ContestRegistrationRepository
import com.afrithecus.brainbox.api.contests.repository.ContestRepository
import com.afrithecus.brainbox.api.contests.repository.ContestSessionRepository
import com.afrithecus.brainbox.api.contests.repository.ContestSubmissionRepository
import com.afrithecus.brainbox.api.contests.web.ContestPayload
import com.afrithecus.brainbox.api.contests.web.CreateContestQuestionRequest
import com.afrithecus.brainbox.api.contests.web.CreateContestRequest
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.entity.SchoolEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubRole
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.exams.model.SessionStatus
import com.afrithecus.brainbox.api.notification.model.NotificationType
import com.afrithecus.brainbox.api.notification.repository.NotificationRepository
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * F4 teacher authoring + grade-level visibility:
 * a SCHOOL_GRADE contest is visible only to learners of that grade in the author's school, teachers
 * author drafts and publish/finalise them, and another school cannot see it.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ContestAuthoringWebTests(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val objectMapper: ObjectMapper,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val schoolRepository: SchoolRepository,
    @Autowired private val contestRepository: ContestRepository,
    @Autowired private val contestRegistrationRepository: ContestRegistrationRepository,
    @Autowired private val contestSessionRepository: ContestSessionRepository,
    @Autowired private val contestSubmissionRepository: ContestSubmissionRepository,
    @Autowired private val notificationRepository: NotificationRepository,
    @Autowired private val reminderScheduler: ContestReminderScheduler,
    @Autowired private val passwordEncoder: PasswordEncoder,
) {

    private val counter = AtomicInteger(0)

    private fun newSchool(name: String): UUID {
        val school = SchoolEntity().apply {
            this.name = name
        }
        schoolRepository.save(school)
        return school.id
    }

    private fun user(role: Role, grade: String? = null, school: UUID? = null, subRole: SubRole? = null): AuthResponse {
        val n = counter.incrementAndGet()
        val email = "contest" + role.name.lowercase() + n + "@f4.test"
        val user = UserEntity().apply {
            phoneNumber = "0755" + (1000 + n)
            this.email = email
            passwordHash = passwordEncoder.encode("password123") ?: error("encode")
            name = role.name + " " + n
            this.role = role
            this.subRole = subRole
            this.schoolId = school
            this.gradeLevel = grade
            isVerified = true
            isActive = true
        }
        userRepository.save(user)
        return login(email)
    }

    private fun login(identifier: String): AuthResponse {
        val response = mockMvc.perform(
            post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"identifier\":\"" + identifier + "\",\"password\":\"password123\"}")
        ).andReturn()
        check(response.response.status == 200) { response.response.contentAsString }
        return objectMapper.readValue(response.response.contentAsString, AuthResponse::class.java)
    }

    private fun auth(response: AuthResponse) = "Bearer " + response.sessionToken

    private fun draft(title: String, grade: String): CreateContestRequest {
        val now = Instant.now()
        return CreateContestRequest(
            title = title,
            subject = "Science & Technology",
            grade = grade,
            startTime = now.plusSeconds(3600).toEpochMilli(),
            endTime = now.plusSeconds(7200).toEpochMilli(),
            prize = null,
            questions = listOf(
                CreateContestQuestionRequest(
                    text = "Which gas do plants absorb?",
                    type = "MCQ",
                    options = listOf("Oxygen", "Carbon dioxide"),
                    correctAnswer = "Carbon dioxide",
                    points = 2,
                )
            ),
        )
    }

    private fun createTeacherContest(teacher: AuthResponse, title: String, grade: String): ContestPayload {
        val response = mockMvc.perform(
            post("/teacher/contests").header("Authorization", auth(teacher))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(draft(title, grade)))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(response, ContestPayload::class.java)
    }

    private fun upcoming(student: AuthResponse): List<ContestPayload> {
        val body = mockMvc.perform(
            get("/contests/upcoming").header("Authorization", auth(student))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(body, Array<ContestPayload>::class.java).toList()
    }

    private fun publish(teacher: AuthResponse, contestId: String) {
        mockMvc.perform(
            post("/teacher/contests/" + contestId + "/publish").header("Authorization", auth(teacher))
        ).andExpect(status().isOk)
    }

    /** Finalise is refused before the start; move an already-published fixture into its window. */
    private fun makeStarted(contestId: String) {
        contestRepository.findById(UUID.fromString(contestId)).ifPresent {
            it.startTime = Instant.now().minusSeconds(3600)
            if (it.endTime.isBefore(Instant.now())) it.endTime = Instant.now().plusSeconds(3600)
            contestRepository.saveAndFlush(it)
        }
    }

    private fun detail(student: AuthResponse, contestId: String): ContestPayload {
        val body = mockMvc.perform(
            get("/contests/" + contestId).header("Authorization", auth(student))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(body, ContestPayload::class.java)
    }

    @Test
    fun teacherCannotCreateAnAllSchoolContest() {
        val school = newSchool("F4 Global School")
        val teacher = user(Role.TEACHER, school = school)
        mockMvc.perform(
            post("/teacher/contests").header("Authorization", auth(teacher))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(draft("Global Cup", "Grade 7").copy(scope = "GLOBAL")))
        ).andExpect(status().isBadRequest)
    }

    @Test
    fun gradeAliasesMatchCanonically() {
        val school = newSchool("F4 Alias School")
        val teacher = user(Role.TEACHER, school = school)
        val formThree = user(Role.STUDENT, "Form 3", school)
        val gradeEleven = user(Role.STUDENT, "Grade 11", school)
        val gradeEight = user(Role.STUDENT, "Grade 08", school)
        val gradeThree = user(Role.STUDENT, "Grade 3", school)

        val contest = createTeacherContest(teacher, "Form 3 Cup", "Form 3")
        publish(teacher, contest.id)

        // Official cohort map: Form 3 is Grade 11, never Grade 8 or Grade 3.
        check(upcoming(formThree).any { it.id == contest.id })
        check(upcoming(gradeEleven).any { it.id == contest.id })
        check(upcoming(gradeEight).none { it.id == contest.id })
        check(upcoming(gradeThree).none { it.id == contest.id })
    }

    @Test
    fun essayQuestionsAreRefusedOnPublish() {
        val school = newSchool("F4 Essay School")
        val teacher = user(Role.TEACHER, school = school)
        val essay = draft("Essay Cup", "Grade 7").copy(
            questions = listOf(
                CreateContestQuestionRequest(text = "Explain photosynthesis.", type = "ESSAY", points = 5)
            )
        )
        val created = mockMvc.perform(
            post("/teacher/contests").header("Authorization", auth(teacher))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(essay))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val id = objectMapper.readValue(created, ContestPayload::class.java).id
        mockMvc.perform(
            post("/teacher/contests/" + id + "/publish").header("Authorization", auth(teacher))
        ).andExpect(status().isBadRequest)
    }

    @Test
    fun contestWithRegistrationsCannotBeCancelled() {
        val school = newSchool("F4 Cancel School")
        val teacher = user(Role.TEACHER, school = school)
        val student = user(Role.STUDENT, "Grade 7", school)
        val contest = createTeacherContest(teacher, "Registered Cup", "Grade 7")
        publish(teacher, contest.id)
        contestRegistrationRepository.save(ContestRegistrationEntity().apply {
            this.contestId = UUID.fromString(contest.id)
            this.studentId = UUID.fromString(student.user.id)
            registeredAt = Instant.now()
        })
        mockMvc.perform(
            delete("/teacher/contests/" + contest.id).header("Authorization", auth(teacher))
        ).andExpect(status().isConflict)
    }

    @Test
    fun rankStaysHiddenUntilResultsArePublished() {
        val school = newSchool("F4 Gating School")
        val teacher = user(Role.TEACHER, school = school)
        val student = user(Role.STUDENT, "Grade 7", school)
        val contest = createTeacherContest(teacher, "Gating Cup", "Grade 7")
        publish(teacher, contest.id)
        contestRegistrationRepository.save(ContestRegistrationEntity().apply {
            this.contestId = UUID.fromString(contest.id)
            this.studentId = UUID.fromString(student.user.id)
            registeredAt = Instant.now()
        })
        contestSubmissionRepository.save(ContestSubmissionEntity().apply {
            this.contestId = UUID.fromString(contest.id)
            this.userId = UUID.fromString(student.user.id)
            score = 2
            totalPoints = 2
            percentage = 100
            correctCount = 1
            questionCount = 1
            submittedAt = Instant.now()
        })

        val before = detail(student, contest.id)
        check(before.userScore == 2)
        check(before.userRank == null)
        check(!before.resultsPublished)

        contestRepository.findById(UUID.fromString(contest.id)).ifPresent {
            it.resultsPublishedAt = Instant.now()
            contestRepository.save(it)
        }

        val after = detail(student, contest.id)
        check(after.userRank == 1)
        check(after.resultsPublished)
    }

    @Test
    fun resultsPublicationNotifiesRegistrantsWithASystemRow() {
        val school = newSchool("F4 Notify School")
        val teacher = user(Role.TEACHER, school = school)
        val student = user(Role.STUDENT, "Grade 7", school)
        val contest = createTeacherContest(teacher, "Notify Cup", "Grade 7")
        publish(teacher, contest.id)
        contestRegistrationRepository.save(ContestRegistrationEntity().apply {
            this.contestId = UUID.fromString(contest.id)
            this.studentId = UUID.fromString(student.user.id)
            registeredAt = Instant.now()
        })
        makeStarted(contest.id)

        mockMvc.perform(
            post("/teacher/contests/" + contest.id + "/finalise").header("Authorization", auth(teacher))
        ).andExpect(status().isOk)
        mockMvc.perform(
            post("/teacher/contests/" + contest.id + "/results/publish").header("Authorization", auth(teacher))
        ).andExpect(status().isOk)

        val rows = notificationRepository.findAllByUserIdOrderByCreatedAtDesc(UUID.fromString(student.user.id))
        val resultRow = rows.firstOrNull {
            it.type == NotificationType.SYSTEM && it.actionRoute == "contest_detail/" + contest.id &&
                it.metadata?.contains("contest_results") == true
        }
        check(resultRow != null) { "results publication did not write a SYSTEM notification with the contest route" }
        check(resultRow.message.contains("Notify Cup"))
    }

    @Test
    fun finaliseBeforeStartAndAfterResultsAreRefused() {
        val school = newSchool("F4 Finalise Guard School")
        val teacher = user(Role.TEACHER, school = school)
        val contest = createTeacherContest(teacher, "Guard Cup", "Grade 7")
        publish(teacher, contest.id)

        // Still Upcoming: a deliberate close is not allowed before the contest opens.
        mockMvc.perform(
            post("/teacher/contests/" + contest.id + "/finalise").header("Authorization", auth(teacher))
        ).andExpect(status().isConflict)

        makeStarted(contest.id)
        mockMvc.perform(
            post("/teacher/contests/" + contest.id + "/finalise").header("Authorization", auth(teacher))
        ).andExpect(status().isOk)
        mockMvc.perform(
            post("/teacher/contests/" + contest.id + "/results/publish").header("Authorization", auth(teacher))
        ).andExpect(status().isOk)

        // Results are already public; finalise must not send a second "results pending" notice.
        mockMvc.perform(
            post("/teacher/contests/" + contest.id + "/finalise").header("Authorization", auth(teacher))
        ).andExpect(status().isConflict)
    }

    @Test
    fun overlongOrOutOfRangeContestPayloadsAreRejected() {
        val school = newSchool("F4 Limits School")
        val teacher = user(Role.TEACHER, school = school)
        val base = draft("Limits Cup", "Grade 7")
        val question = base.questions.first()

        fun create(request: com.afrithecus.brainbox.api.contests.web.CreateContestRequest): Int =
            mockMvc.perform(
                post("/teacher/contests").header("Authorization", auth(teacher))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(request))
            ).andReturn().response.status

        check(create(base.copy(title = "x".repeat(141))) == 400)
        check(create(base.copy(questions = listOf(question.copy(points = 0)))) == 400)
        check(create(base.copy(questions = listOf(question.copy(points = 101)))) == 400)
        check(create(base.copy(questions = listOf(question.copy(text = "x".repeat(4001))))) == 400)
    }

    @Test
    fun publishingResultsRequiresForceWhileAnAttemptIsOpen() {
        val school = newSchool("F4 Open Attempt School")
        val teacher = user(Role.TEACHER, school = school)
        val student = user(Role.STUDENT, "Grade 7", school)
        val contest = createTeacherContest(teacher, "Open Attempt Cup", "Grade 7")
        publish(teacher, contest.id)
        contestRegistrationRepository.save(ContestRegistrationEntity().apply {
            this.contestId = UUID.fromString(contest.id)
            this.studentId = UUID.fromString(student.user.id)
            registeredAt = Instant.now()
        })
        makeStarted(contest.id)
        mockMvc.perform(
            post("/teacher/contests/" + contest.id + "/finalise").header("Authorization", auth(teacher))
        ).andExpect(status().isOk)
        contestSessionRepository.save(ContestSessionEntity().apply {
            this.contestId = UUID.fromString(contest.id)
            this.userId = UUID.fromString(student.user.id)
            status = SessionStatus.IN_PROGRESS
            startedAt = Instant.now().minusSeconds(600)
            updatedAt = Instant.now()
        })

        mockMvc.perform(
            post("/teacher/contests/" + contest.id + "/results/publish").header("Authorization", auth(teacher))
        ).andExpect(status().isConflict)

        mockMvc.perform(
            post("/teacher/contests/" + contest.id + "/results/publish")
                .param("force", "true")
                .header("Authorization", auth(teacher))
        ).andExpect(status().isOk)

        val submission = contestSubmissionRepository.findByUserIdAndContestId(
            UUID.fromString(student.user.id), UUID.fromString(contest.id)
        )
        check(submission != null && submission.autoSubmitted)
    }

    @Test
    fun contestStartingSoonReminderIsSentOnce() {
        val school = newSchool("F4 Reminder School")
        val teacher = user(Role.TEACHER, school = school)
        val student = user(Role.STUDENT, "Grade 7", school)
        val now = Instant.now()
        val request = draft("Reminder Cup", "Grade 7").copy(
            startTime = now.plusSeconds(600).toEpochMilli(),
            endTime = now.plusSeconds(3600).toEpochMilli(),
        )
        val created = mockMvc.perform(
            post("/teacher/contests").header("Authorization", auth(teacher))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val contestId = objectMapper.readValue(created, ContestPayload::class.java).id
        publish(teacher, contestId)
        contestRegistrationRepository.save(ContestRegistrationEntity().apply {
            this.contestId = UUID.fromString(contestId)
            this.studentId = UUID.fromString(student.user.id)
            registeredAt = Instant.now()
        })

        reminderScheduler.sendStartingSoon()
        val first = notificationRepository.findAllByUserIdOrderByCreatedAtDesc(UUID.fromString(student.user.id))
            .filter { it.metadata?.contains("contest_starting_soon") == true }
        check(first.size == 1) { "expected one starting-soon reminder, got " + first.size }
        check(first.single().dedupeKey == "contest_reminder:" + contestId + ":" + student.user.id)

        reminderScheduler.sendStartingSoon()
        val second = notificationRepository.findAllByUserIdOrderByCreatedAtDesc(UUID.fromString(student.user.id))
            .count { it.metadata?.contains("contest_starting_soon") == true }
        check(second == 1) { "the reminder sweep must be idempotent, got " + second }
    }

    @Test
    fun ictAdminModeratesOwnSchoolOnlyAndPlainTeacherCannotUseAdminRoutes() {
        val schoolA = newSchool("F4 ICT School A")
        val schoolB = newSchool("F4 ICT School B")
        val owner = user(Role.TEACHER, school = schoolA)
        val ictA = user(Role.TEACHER, school = schoolA, subRole = SubRole.ICT_ADMIN)
        val ictB = user(Role.TEACHER, school = schoolB, subRole = SubRole.ICT_ADMIN)
        val contest = createTeacherContest(owner, "ICT Cup", "Grade 7")
        publish(owner, contest.id)
        makeStarted(contest.id)
        val learner = user(Role.STUDENT, "Grade 7", schoolA)
        contestRegistrationRepository.save(ContestRegistrationEntity().apply {
            this.contestId = UUID.fromString(contest.id)
            this.studentId = UUID.fromString(learner.user.id)
            registeredAt = Instant.now()
        })

        // A plain teacher cannot reach the platform authoring route (answer keys live there).
        mockMvc.perform(
            post("/admin/contests").header("Authorization", auth(owner))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(draft("Bypass Cup", "Grade 7")))
        ).andExpect(status().isForbidden)

        // Neither the author (not an ICT admin) nor another school's ICT admin may moderate it.
        mockMvc.perform(
            post("/admin/contests/" + contest.id + "/finalise").header("Authorization", auth(owner))
        ).andExpect(status().isForbidden)
        mockMvc.perform(
            post("/admin/contests/" + contest.id + "/finalise").header("Authorization", auth(ictB))
        ).andExpect(status().isForbidden)

        mockMvc.perform(
            post("/admin/contests/" + contest.id + "/finalise").header("Authorization", auth(ictA))
        ).andExpect(status().isOk)
        check(notificationRepository.findAllByUserIdOrderByCreatedAtDesc(UUID.fromString(learner.user.id))
            .any { it.metadata?.contains("contest_finalised") == true }) {
            "ICT-admin finalise must notify registrants"
        }

        val ownSchool = mockMvc.perform(
            get("/admin/contests/school").header("Authorization", auth(ictA))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        check(objectMapper.readValue(ownSchool, Array<ContestPayload>::class.java).any { it.id == contest.id })
        val otherSchool = mockMvc.perform(
            get("/admin/contests/school").header("Authorization", auth(ictB))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        check(objectMapper.readValue(otherSchool, Array<ContestPayload>::class.java).none { it.id == contest.id })
    }

    @Test
    fun paidContestsAreRefusedUntilPaymentExists() {
        val school = newSchool("F4 Paid School")
        val teacher = user(Role.TEACHER, school = school)
        mockMvc.perform(
            post("/teacher/contests").header("Authorization", auth(teacher))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(draft("Paid Cup", "Grade 7").copy(entryFee = 50)))
        ).andExpect(status().isBadRequest)
    }

    @Test
    fun finalisedContestCannotBeCancelled() {
        val school = newSchool("F4 Finalised School")
        val teacher = user(Role.TEACHER, school = school)
        val created = mockMvc.perform(
            post("/teacher/contests").header("Authorization", auth(teacher))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(draft("Finalised Cup", "Grade 7")))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val id = objectMapper.readValue(created, ContestPayload::class.java).id
        mockMvc.perform(post("/teacher/contests/" + id + "/publish").header("Authorization", auth(teacher)))
            .andExpect(status().isOk)
        makeStarted(id)
        mockMvc.perform(post("/teacher/contests/" + id + "/finalise").header("Authorization", auth(teacher)))
            .andExpect(status().isOk)
        mockMvc.perform(delete("/teacher/contests/" + id).header("Authorization", auth(teacher)))
            .andExpect(status().isConflict)
    }

    @Test
    fun teacherCannotPublishAfterTheStartTime() {
        val school = newSchool("F4 Late School")
        val teacher = user(Role.TEACHER, school = school)
        val now = System.currentTimeMillis()
        val late = draft("Late Cup", "Grade 7").copy(
            startTime = now - 60_000,
            endTime = now + 3_600_000,
        )
        val created = mockMvc.perform(
            post("/teacher/contests").header("Authorization", auth(teacher))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(late))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val id = objectMapper.readValue(created, ContestPayload::class.java).id
        mockMvc.perform(
            post("/teacher/contests/" + id + "/publish").header("Authorization", auth(teacher))
        ).andExpect(status().isConflict)
    }

    @Test
    fun teacherDraftPublishesAndIsVisibleOnlyToThatGradeInThatSchool() {
        val schoolA = newSchool("F4 School A")
        val schoolB = newSchool("F4 School B")
        val teacher = user(Role.TEACHER, school = schoolA)
        val grade7 = user(Role.STUDENT, "Grade 7", schoolA)
        val grade8 = user(Role.STUDENT, "Grade 8", schoolA)
        val anotherSchool = user(Role.STUDENT, "Grade 7", schoolB)

        val draft = createTeacherContest(teacher, "Grade 7 Science", "Grade 7")
        check(draft.lifecycle == "DRAFT")
        check(draft.scope == "SCHOOL_GRADE")
        check(draft.schoolId == schoolA.toString())
        check(draft.questionCount == 1)
        check(draft.totalPoints == 2)

        // A draft is not visible to learners.
        check(upcoming(grade7).none { it.id == draft.id })

        mockMvc.perform(
            post("/teacher/contests/" + draft.id + "/publish").header("Authorization", auth(teacher))
        ).andExpect(status().isOk)

        check(upcoming(grade7).any { it.id == draft.id })
        check(upcoming(grade8).none { it.id == draft.id })
        check(upcoming(anotherSchool).none { it.id == draft.id })

        // Detail outside the grade/school must 404 rather than leak existence.
        mockMvc.perform(
            get("/contests/" + draft.id).header("Authorization", auth(grade8))
        ).andExpect(status().isNotFound)

        // Finalise closes the window and marks the contest completed/finalised.
        makeStarted(draft.id)
        val finalised = mockMvc.perform(
            post("/teacher/contests/" + draft.id + "/finalise").header("Authorization", auth(teacher))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val payload = objectMapper.readValue(finalised, ContestPayload::class.java)
        check(payload.lifecycle == "PUBLISHED")
        check(payload.finalised)
        check(payload.status == "COMPLETED")
    }

    @Test
    fun anotherTeacherCannotEditOrCancelThisTeachersContest() {
        val school = newSchool("F4 School C")
        val owner = user(Role.TEACHER, school = school)
        val other = user(Role.TEACHER, school = school)
        val draft = createTeacherContest(owner, "Owned draft", "Grade 9")

        mockMvc.perform(
            post("/teacher/contests/" + draft.id + "/publish").header("Authorization", auth(other))
        ).andExpect(status().isForbidden)

        mockMvc.perform(
            get("/teacher/contests").header("Authorization", auth(other))
        ).andExpect(status().isOk)
        val listed = objectMapper.readValue(
            mockMvc.perform(get("/teacher/contests").header("Authorization", auth(other)))
                .andReturn().response.contentAsString,
            Array<ContestPayload>::class.java,
        ).toList()
        check(listed.none { it.id == draft.id })
    }
}
