package com.afrithecus.brainbox.api.feedback

import com.afrithecus.brainbox.api.auth.web.AuthResponse
import com.afrithecus.brainbox.api.classes.entity.ClassMembershipEntity
import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.feedback.web.BulkFeedbackRequest
import com.afrithecus.brainbox.api.feedback.web.BulkFeedbackResult
import com.afrithecus.brainbox.api.feedback.web.BulkFeedbackStudent
import com.afrithecus.brainbox.api.feedback.web.FeedbackTemplatePayload
import com.afrithecus.brainbox.api.feedback.web.TeacherFeedbackPayload
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.AccountKind
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.UserRepository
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

/** Teacher feedback templates, history and bulk submit (doc 04 section 7). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class FeedbackWebTests(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val objectMapper: ObjectMapper,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val teacherClasses: TeacherClassRepository,
    @Autowired private val memberships: ClassMembershipRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
) {
    private fun user(
        role: Role,
        name: String,
        phone: String,
        accountKind: AccountKind = AccountKind.FULL,
    ): UserEntity = userRepository.save(UserEntity().apply {
        phoneNumber = phone
        email = phone + "@feedback.test"
        passwordHash = passwordEncoder.encode("password123") ?: error("encode")
        this.name = name
        this.role = role
        this.accountKind = accountKind
        isActive = true
        isVerified = true
    })

    private fun teach(teacher: UserEntity, student: UserEntity): TeacherClassEntity {
        val clazz = teacherClasses.save(TeacherClassEntity().apply {
            teacherUserId = teacher.id
            name = "Feedback Test Class"
            gradeLevel = "4"
            subject = "Mathematics"
        })
        memberships.save(ClassMembershipEntity().apply {
            classId = clazz.id
            studentId = student.id
        })
        return clazz
    }

    private fun token(user: UserEntity): String {
        val body = mockMvc.perform(
            post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"identifier\":\"" + user.email + "\",\"password\":\"password123\"}")
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(body, AuthResponse::class.java).sessionToken!!
    }

    private fun auth(token: String) = "Bearer " + token

    @Test
    fun `templates and feedback submit and replay idempotently`() {
        val teacher = user(Role.TEACHER, "Class Teacher", "0755060001")
        val other = user(Role.TEACHER, "Other Teacher", "0755060002")
        val student = user(Role.STUDENT, "Alice Learner", "0755060003")
        val student2 = user(Role.STUDENT, "Brian Learner", "0755060005")
        val student3 = user(Role.STUDENT, "Cynthia Learner", "0755060006")
        teach(teacher, student)
        teach(teacher, student2)
        teach(teacher, student3)
        val t = token(teacher)

        val template = FeedbackTemplatePayload(
            id = "ft_1", title = "Great work", content = "Keep it up", category = "Encouragement",
        )
        mockMvc.perform(post("/teacher/feedback/templates").header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(template)))
            .andExpect(status().isOk)
        mockMvc.perform(post("/teacher/feedback/templates").header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(template)))
            .andExpect(status().isOk)
        val templates = objectMapper.readValue(
            mockMvc.perform(get("/teacher/feedback/templates").header("Authorization", auth(t)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<FeedbackTemplatePayload>::class.java,
        )
        check(templates.count { !it.isSystem } == 1)
        check(templates.single { !it.isSystem }.category == "Encouragement")
        check(templates.any { it.isSystem }) { "the built-in template catalogue must be available" }

        val feedback = TeacherFeedbackPayload(
            id = "fb_1", submissionId = "sub_1", studentId = student.id.toString(),
            textFeedback = "Good structure", photoFeedbackUrls = listOf("https://cdn.test/a.png"),
            rubricScores = mapOf("Clarity" to 4),
        )
        val saved = objectMapper.readValue(
            mockMvc.perform(post("/teacher/feedback").header("Authorization", auth(t))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(feedback)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            TeacherFeedbackPayload::class.java,
        )
        check(saved.id == "fb_1")
        check(saved.teacherId == teacher.id.toString())
        check(saved.rubricScores["Clarity"] == 4)
        check(saved.photoFeedbackUrls == listOf("https://cdn.test/a.png"))
        check(saved.createdAt > 0)

        // Replay of the same client id upserts rather than duplicating.
        mockMvc.perform(post("/teacher/feedback").header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(feedback)))
            .andExpect(status().isOk)
        val history = objectMapper.readValue(
            mockMvc.perform(get("/teacher/feedback/history").header("Authorization", auth(t)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<TeacherFeedbackPayload>::class.java,
        )
        check(history.size == 1)

        // Bulk submit stores each row (one per learner; the same learner can
        // only be recorded once per day).
        val bulk = listOf(
            feedback.copy(id = "fb_2", studentId = student2.id.toString()),
            feedback.copy(id = "fb_3", studentId = student3.id.toString()),
        )
        val bulkSaved = objectMapper.readValue(
            mockMvc.perform(post("/teacher/feedback/bulk").header("Authorization", auth(t))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(bulk)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<TeacherFeedbackPayload>::class.java,
        )
        check(bulkSaved.size == 2)
        val filtered = objectMapper.readValue(
            mockMvc.perform(get("/teacher/feedback/history?studentId=" + student.id).header("Authorization", auth(t)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<TeacherFeedbackPayload>::class.java,
        )
        check(filtered.size == 1)

        // Learner delivery, read and acknowledgement.
        val studentToken = token(student)
        val inbox = objectMapper.readValue(
            mockMvc.perform(get("/student/feedback").header("Authorization", auth(studentToken)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<TeacherFeedbackPayload>::class.java,
        )
        check(inbox.size == 1)
        check(inbox.all { it.deliveryState == "DELIVERED" })
        val read = objectMapper.readValue(
            mockMvc.perform(post("/student/feedback/fb_1/read").header("Authorization", auth(studentToken)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            TeacherFeedbackPayload::class.java,
        )
        check(read.deliveryState == "READ")
        check(read.readAt != null)
        val ack = objectMapper.readValue(
            mockMvc.perform(post("/student/feedback/fb_1/acknowledge")
                .header("Authorization", auth(studentToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"note\":\"I will correct the working.\"}"))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            TeacherFeedbackPayload::class.java,
        )
        check(ack.deliveryState == "ACKNOWLEDGED")
        check(ack.acknowledgementNote == "I will correct the working.")

        val otherStudent = user(Role.STUDENT, "Other Learner", "0755060004")
        mockMvc.perform(get("/student/feedback/fb_1").header("Authorization", auth(token(otherStudent))))
            .andExpect(status().isNotFound)

        // A system template cannot be edited or deleted.
        mockMvc.perform(delete("/teacher/feedback/templates/sys_feedback_strong_improvement")
            .header("Authorization", auth(t)))
            .andExpect(status().isBadRequest)

        // Ownership and role gates.
        mockMvc.perform(delete("/teacher/feedback/templates/ft_1").header("Authorization", auth(token(other))))
            .andExpect(status().isForbidden)
        mockMvc.perform(get("/teacher/feedback/history").header("Authorization", auth(token(student))))
            .andExpect(status().isForbidden)

        mockMvc.perform(delete("/teacher/feedback/templates/ft_1").header("Authorization", auth(t)))
            .andExpect(status().isNoContent)
        mockMvc.perform(delete("/teacher/feedback/templates/ft_1").header("Authorization", auth(t)))
            .andExpect(status().isNoContent)
    }

    @Test
    fun `roster-only learner is stored for print instead of failing delivery`() {
        val teacher = user(Role.TEACHER, "Roster Teacher", "0755060010")
        val learner = user(Role.STUDENT, "Roster Learner", "0755060011", AccountKind.ROSTER_ONLY)
        val clazz = teach(teacher, learner)
        learner.provisionedClassId = clazz.id
        userRepository.save(learner)
        val t = token(teacher)

        val saved = objectMapper.readValue(
            mockMvc.perform(post("/teacher/feedback").header("Authorization", auth(t))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(TeacherFeedbackPayload(
                    id = "fb_roster_1",
                    studentId = learner.id.toString(),
                    textFeedback = "Print this for the learner's file.",
                ))))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            TeacherFeedbackPayload::class.java,
        )
        check(saved.deliveryState == "STORED")
        check(saved.deliveredAt == null)
    }

    @Test
    fun `bulk v2 keeps successful learners and reports the rest`() {
        val teacher = user(Role.TEACHER, "Bulk Teacher", "0755060020")
        val first = user(Role.STUDENT, "First Learner", "0755060021")
        val second = user(Role.STUDENT, "Second Learner", "0755060022")
        val outsider = user(Role.STUDENT, "Outsider", "0755060023")
        teach(teacher, first)
        teach(teacher, second)
        val t = token(teacher)

        val request = BulkFeedbackRequest(
            textFeedback = "Shared next step",
            students = listOf(
                BulkFeedbackStudent(first.id.toString()),
                BulkFeedbackStudent(second.id.toString(), textFeedback = "Personal note for the second learner"),
                BulkFeedbackStudent(outsider.id.toString()),
            ),
        )
        val result = objectMapper.readValue(
            mockMvc.perform(post("/teacher/feedback/bulk-v2").header("Authorization", auth(t))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            BulkFeedbackResult::class.java,
        )
        check(result.sent.size == 2)
        check(result.failed.size == 1)
        check(result.failed.single().studentId == outsider.id.toString())
        check(result.sent.any { it.textFeedback == "Personal note for the second learner" })
    }

    @Test
    fun `a teacher records at most one feedback per learner per day`() {
        val teacher = user(Role.TEACHER, "Daily Teacher", "0755060040")
        val colleague = user(Role.TEACHER, "Daily Colleague", "0755060041")
        val learner = user(Role.STUDENT, "Daily Learner", "0755060042")
        teach(teacher, learner)
        teach(colleague, learner)
        val t = token(teacher)
        val ct = token(colleague)

        mockMvc.perform(post("/teacher/feedback").header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(TeacherFeedbackPayload(
                id = "fb_daily_1",
                studentId = learner.id.toString(),
                textFeedback = "First record of the day",
            ))))
            .andExpect(status().isOk)

        // A new id for the same learner on the same day is a conflict.
        mockMvc.perform(post("/teacher/feedback").header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(TeacherFeedbackPayload(
                id = "fb_daily_2",
                studentId = learner.id.toString(),
                textFeedback = "Second record of the day",
            ))))
            .andExpect(status().isConflict)

        // Replaying the first client id remains idempotent, not a second record.
        mockMvc.perform(post("/teacher/feedback").header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(TeacherFeedbackPayload(
                id = "fb_daily_1",
                studentId = learner.id.toString(),
                textFeedback = "First record of the day",
            ))))
            .andExpect(status().isOk)

        // The limit is per user, not per learner: a colleague may also record
        // one entry for the same learner today.
        mockMvc.perform(post("/teacher/feedback").header("Authorization", auth(ct))
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(TeacherFeedbackPayload(
                id = "fb_daily_colleague",
                studentId = learner.id.toString(),
                textFeedback = "Colleague observation",
            ))))
            .andExpect(status().isOk)
    }

    @Test
    fun `a teacher cannot send feedback to a learner they do not teach`() {
        val teacher = user(Role.TEACHER, "No Class Teacher", "0755060030")
        val learner = user(Role.STUDENT, "Unrelated Learner", "0755060031")
        val t = token(teacher)

        mockMvc.perform(post("/teacher/feedback").header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(TeacherFeedbackPayload(
                id = "fb_forbidden_1",
                studentId = learner.id.toString(),
                textFeedback = "Should not be stored",
            ))))
            .andExpect(status().isForbidden)
    }

}
