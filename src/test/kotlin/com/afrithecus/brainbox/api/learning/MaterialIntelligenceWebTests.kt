package com.afrithecus.brainbox.api.learning

import com.afrithecus.brainbox.api.auth.web.AuthResponse
import com.afrithecus.brainbox.api.classes.entity.ClassMembershipEntity
import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.entity.TeacherClassSubjectEntity
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassSubjectRepository
import com.afrithecus.brainbox.api.homework.TeacherHomeworkService
import com.afrithecus.brainbox.api.homework.entity.HomeworkSubmissionEntity
import com.afrithecus.brainbox.api.homework.model.SubmissionStatus
import com.afrithecus.brainbox.api.homework.repository.HomeworkSubmissionRepository
import com.afrithecus.brainbox.api.homework.web.HomeworkUpsertRequest
import com.afrithecus.brainbox.api.identity.entity.SchoolEntity
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.learning.web.LearningSessionPayload
import com.afrithecus.brainbox.api.learning.web.LearningSessionRequest
import com.afrithecus.brainbox.api.learning.web.MaterialInsightPayload
import com.afrithecus.brainbox.api.learning.web.MaterialInsightSummaryPayload
import com.afrithecus.brainbox.api.learning.web.MaterialPathPayload
import com.afrithecus.brainbox.api.learning.web.MaterialPrerequisiteRequest
import com.afrithecus.brainbox.api.learning.web.MaterialSeriesPayload
import com.afrithecus.brainbox.api.learning.web.MaterialSeriesUpsertRequest
import com.afrithecus.brainbox.api.learning.web.MaterialUpdateRequest
import com.afrithecus.brainbox.api.learning.web.TeacherContentPayload
import com.afrithecus.brainbox.api.learning.web.TeacherPostPayload
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.util.UUID

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class MaterialIntelligenceWebTests(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val objectMapper: ObjectMapper,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
    @Autowired private val schools: SchoolRepository,
    @Autowired private val classes: TeacherClassRepository,
    @Autowired private val classSubjects: TeacherClassSubjectRepository,
    @Autowired private val memberships: ClassMembershipRepository,
    @Autowired private val homeworkService: TeacherHomeworkService,
    @Autowired private val homeworkSubmissions: HomeworkSubmissionRepository,
) {
    private fun user(phone: String, role: Role): UserEntity = userRepository.save(UserEntity().apply {
        phoneNumber = phone
        email = phone + "@intelligence.test"
        passwordHash = passwordEncoder.encode("password123") ?: error("encode")
        name = if (role == Role.TEACHER) "Insight Teacher" else "Insight Learner"
        this.role = role
        isActive = true
        isVerified = true
    })

    private fun token(user: UserEntity): String {
        val body = mockMvc.perform(
            post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"identifier\":\"${user.email}\",\"password\":\"password123\"}")
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(body, AuthResponse::class.java).sessionToken!!
    }

    private fun auth(token: String) = "Bearer " + token

    private fun <T> read(body: String, type: Class<T>): T = objectMapper.readValue(body, type)

    private fun createMaterial(
        token: String,
        title: String,
        visibility: String = "GLOBAL",
        subject: String = "MATHEMATICS",
    ): Pair<String, String> {
        val postId = UUID.randomUUID().toString()
        val materialId = UUID.randomUUID().toString()
        val post = TeacherPostPayload(
            id = postId,
            title = title,
            subject = subject,
            gradeLevel = "8",
            description = title + " description",
            scope = if (visibility == "GLOBAL") "GLOBAL" else "SCHOOL_GRADE_CLASS",
            visibility = visibility,
        )
        mockMvc.perform(
            post("/teacher/content/post").header("Authorization", auth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(post))
        ).andExpect(status().isOk)
        val content = TeacherContentPayload(
            id = materialId, postId = postId, type = "NOTES",
            title = title, content = "Body of " + title, orderIndex = 0,
        )
        mockMvc.perform(
            put("/teacher/content/material/" + materialId).header("Authorization", auth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(MaterialUpdateRequest(post, content)))
        ).andExpect(status().isOk)
        return postId to materialId
    }

    @Test
    fun `learner sessions are idempotent, power insight time and respect the range`() {
        val teacher = user("0744110001", Role.TEACHER)
        val learner = user("0744110002", Role.STUDENT)
        val teacherToken = token(teacher)
        val learnerToken = token(learner)
        val (postId, materialId) = createMaterial(teacherToken, "Tracked material")

        val now = System.currentTimeMillis()
        val request = LearningSessionRequest(
            sessionId = "session-1",
            startedAt = now - 180_000,
            endedAt = now,
            activeSeconds = 60,
            materialId = materialId,
        )
        val first = read(
            mockMvc.perform(
                post("/learning/post/" + postId + "/session").header("Authorization", auth(learnerToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(request))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            LearningSessionPayload::class.java,
        )
        check(first.recorded && first.activeSeconds == 60)

        val lower = read(
            mockMvc.perform(
                post("/learning/post/" + postId + "/session").header("Authorization", auth(learnerToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(request.copy(activeSeconds = 30)))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            LearningSessionPayload::class.java,
        )
        check(!lower.recorded && lower.activeSeconds == 60)

        val higher = read(
            mockMvc.perform(
                post("/learning/post/" + postId + "/session").header("Authorization", auth(learnerToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(request.copy(activeSeconds = 90)))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            LearningSessionPayload::class.java,
        )
        check(higher.recorded && higher.activeSeconds == 90)

        // An old session is outside the 4-week window but inside all-time.
        val old = request.copy(
            sessionId = "session-old",
            startedAt = now - 60L * 24 * 60 * 60 * 1000,
            endedAt = now - 60L * 24 * 60 * 60 * 1000 + 60_000,
            activeSeconds = 30,
        )
        mockMvc.perform(
            post("/learning/post/" + postId + "/session").header("Authorization", auth(learnerToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(old))
        ).andExpect(status().isOk)

        val fourWeeks = read(
            mockMvc.perform(get("/teacher/content/" + materialId + "/insights").param("range", "4w")
                .header("Authorization", auth(teacherToken)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            MaterialInsightPayload::class.java,
        )
        check(fourWeeks.timeTracked)
        check(fourWeeks.averageTimeSpentSeconds == 90L)
        check(fourWeeks.range == "4w")
        check(fourWeeks.trend.size == 4)

        val all = read(
            mockMvc.perform(get("/teacher/content/" + materialId + "/insights").param("range", "all")
                .header("Authorization", auth(teacherToken)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            MaterialInsightPayload::class.java,
        )
        check(all.averageTimeSpentSeconds == 120L)
        check(all.trend.size == 12)

        val summary = read(
            mockMvc.perform(get("/teacher/content/insights/summary").param("range", "4w")
                .header("Authorization", auth(teacherToken)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            MaterialInsightSummaryPayload::class.java,
        )
        check(summary.materials == 1)
        check(summary.items.single().materialId == materialId)
        check(summary.timeTracked)
        check(summary.items.single().openedLearners == 1)
    }

    @Test
    fun `a linked homework submission counts as opened even without a view`() {
        val school = schools.save(SchoolEntity().apply { name = "Engagement School"; isActive = true })
        val teacher = user("0744110021", Role.TEACHER)
        teacher.schoolId = school.id
        userRepository.save(teacher)
        val learner = user("0744110022", Role.STUDENT)
        learner.schoolId = school.id
        learner.gradeLevel = "8"
        userRepository.save(learner)
        val clazz = classes.save(TeacherClassEntity().apply {
            teacherUserId = teacher.id
            this.schoolId = school.id
            name = "8 Engagement"
            gradeLevel = "8"
            subject = "Mathematics"
            isActive = true
        })
        memberships.save(ClassMembershipEntity().apply {
            classId = clazz.id
            studentId = learner.id
        })
        classSubjects.save(TeacherClassSubjectEntity().apply {
            this.schoolId = school.id
            this.teacherId = teacher.id
            this.classId = clazz.id
            this.subjectCode = "mat"
            this.assignedBy = teacher.id
            this.source = "TEACHER"
        })

        val teacherToken = token(teacher)
        val (_, materialId) = createMaterial(teacherToken, "Engagement reading", "PRIVATE")
        val homework = homeworkService.upsert(teacher, HomeworkUpsertRequest(
            id = "hw_insight_submit_1",
            classId = clazz.id.toString(),
            title = "Read before class",
            description = "Read the linked material before the lesson.",
            subject = "Mathematics",
            gradeLevel = 8,
            dueDate = System.currentTimeMillis() + 86_400_000,
            submissionType = "FREE_TEXT",
            relatedMaterialId = materialId,
            isActive = true,
        ))
        homeworkSubmissions.save(HomeworkSubmissionEntity().apply {
            homeworkId = homework.id
            studentId = learner.id
            submissionText = "I read it and answered the questions."
            status = SubmissionStatus.PENDING
            submittedAt = Instant.now()
        })

        val insight = read(
            mockMvc.perform(get("/teacher/content/" + materialId + "/insights").param("range", "4w")
                .header("Authorization", auth(teacherToken)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            MaterialInsightPayload::class.java,
        )
        check(insight.assignedLearners == 1) { "the class roster must be assigned reach" }
        check(insight.openedLearners == 1) { "a homework submission is engagement without a view" }
        check(insight.notOpenedLearners == 0)
        check(insight.notOpenedStudentNames.isEmpty())
    }

    @Test
    fun `series and prerequisites are owner-scoped, cycle-safe and reader-filtered`() {
        val teacher = user("0744110011", Role.TEACHER)
        val learner = user("0744110012", Role.STUDENT)
        val teacherToken = token(teacher)
        val learnerToken = token(learner)
        val (_, firstId) = createMaterial(teacherToken, "First lesson", "GLOBAL")
        val (_, secondId) = createMaterial(teacherToken, "Second lesson", "PRIVATE")

        val series = read(
            mockMvc.perform(
                post("/teacher/content/series").header("Authorization", auth(teacherToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(
                        MaterialSeriesUpsertRequest(
                            title = "Fractions path",
                            materialIds = listOf(firstId, secondId),
                        )
                    ))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            MaterialSeriesPayload::class.java,
        )
        check(series.items.map { it.materialId } == listOf(firstId, secondId))

        val firstPath = read(
            mockMvc.perform(get("/teacher/content/" + firstId + "/path").header("Authorization", auth(teacherToken)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            MaterialPathPayload::class.java,
        )
        check(firstPath.previous == null)
        check(firstPath.next?.materialId == secondId)
        check(firstPath.seriesPosition == 1 && firstPath.seriesTotal == 2)

        mockMvc.perform(
            post("/teacher/content/" + firstId + "/prerequisites").header("Authorization", auth(teacherToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(MaterialPrerequisiteRequest(listOf(secondId))))
        ).andExpect(status().isOk)

        // second -> first would close the loop first -> second -> first.
        mockMvc.perform(
            post("/teacher/content/" + secondId + "/prerequisites").header("Authorization", auth(teacherToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(MaterialPrerequisiteRequest(listOf(firstId))))
        ).andExpect(status().isConflict)

        val learnerView = read(
            mockMvc.perform(get("/learning/material/" + firstId).header("Authorization", auth(learnerToken)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            com.afrithecus.brainbox.api.learning.web.LearningPostPayload::class.java,
        )
        check(learnerView.path?.series?.items?.map { it.materialId } == listOf(firstId))
        check(learnerView.path?.seriesTotal == 1)
        check(learnerView.path?.prerequisites?.single()?.accessible == false)
        check(learnerView.path?.prerequisites?.single()?.title == "Prerequisite not shared with you")

        // A different teacher cannot read or mutate the path.
        val other = user("0744110013", Role.TEACHER)
        val otherToken = token(other)
        mockMvc.perform(get("/teacher/content/" + firstId + "/path").header("Authorization", auth(otherToken)))
            .andExpect(status().isForbidden)
    }
}
