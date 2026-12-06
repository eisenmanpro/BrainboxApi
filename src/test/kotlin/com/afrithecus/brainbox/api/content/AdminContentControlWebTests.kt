package com.afrithecus.brainbox.api.content

import com.afrithecus.brainbox.api.auth.web.AuthResponse
import com.afrithecus.brainbox.api.content.entity.ContentUnitEntity
import com.afrithecus.brainbox.api.content.repository.ContentUnitRepository
import com.afrithecus.brainbox.api.content.web.AdminAgentQueryRequest
import com.afrithecus.brainbox.api.content.web.AdminReviewPolicyRequest
import com.afrithecus.brainbox.api.content.web.AdminScheduleRequest
import com.afrithecus.brainbox.api.content.web.AdminWorkerRequest
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.learning.entity.LearningContentEntity
import com.afrithecus.brainbox.api.learning.entity.LearningPostEntity
import com.afrithecus.brainbox.api.learning.model.ContentType
import com.afrithecus.brainbox.api.learning.model.LearningScope
import com.afrithecus.brainbox.api.learning.model.MaterialVisibility
import com.afrithecus.brainbox.api.learning.repository.LearningContentRepository
import com.afrithecus.brainbox.api.learning.repository.LearningPostRepository
import com.afrithecus.brainbox.api.learning.web.AdoptedPublicMaterialPayload
import com.afrithecus.brainbox.api.learning.web.PublicMaterialPayload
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
class AdminContentControlWebTests(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val mapper: ObjectMapper,
    @Autowired private val users: UserRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
    @Autowired private val units: ContentUnitRepository,
    @Autowired private val posts: LearningPostRepository,
    @Autowired private val contents: LearningContentRepository,
) {
    private fun user(phone: String, role: Role): UserEntity = users.save(UserEntity().apply {
        phoneNumber = phone
        email = phone + "@admincontent.test"
        passwordHash = passwordEncoder.encode("password123") ?: error("encode")
        name = if (role == Role.ADMIN) "Platform Admin" else "Platform Teacher"
        this.role = role
        isActive = true
        isVerified = true
    })

    private fun token(user: UserEntity): String {
        val body = mockMvc.perform(
            post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"identifier\":\"${user.email}\",\"password\":\"password123\"}")
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return mapper.readValue(body, AuthResponse::class.java).sessionToken!!
    }

    private fun auth(token: String) = "Bearer " + token

    @Test
    fun `platform library lists one material and adopts every block`() {
        val admin = user("0744220001", Role.ADMIN)
        val teacher = user("0744220002", Role.TEACHER)
        val adminToken = token(admin)
        val teacherToken = token(teacher)
        val unitId = UUID.randomUUID()
        val unit = units.save(ContentUnitEntity().apply {
            id = unitId
            generationKey = "ke:cbc:8:mathematics:notes:en:v1"
            taskType = "NOTES"
            title = "Platform Fractions"
            subject = "Mathematics"
            gradeLevel = "8"
            language = "en"
            provenance = "GENERATED"
            reviewState = "REVIEWED"
            status = "PUBLISHED"
            scope = LearningScope.GLOBAL
            body = "Generated body"
        })
        val post = posts.save(LearningPostEntity().apply {
            id = unitId
            title = "Platform Fractions"
            subject = "Mathematics"
            gradeLevel = "8"
            description = "A platform review material"
            visibility = MaterialVisibility.GLOBAL
            scope = LearningScope.GLOBAL
            status = "PUBLISHED"
            isPublished = true
            teacherId = null
            createdBy = admin.id
        })
        val first = contents.save(LearningContentEntity().apply {
            id = UUID.randomUUID()
            postId = post.id
            contentType = ContentType.NOTES
            title = "Step 1"
            content = "First step"
            orderIndex = 0
        })
        contents.save(LearningContentEntity().apply {
            id = UUID.randomUUID()
            postId = post.id
            contentType = ContentType.QUIZ
            title = "Checkpoint"
            content = ""
            orderIndex = 1
            metadata = "{\"questions\":[{\"text\":\"1+1\",\"type\":\"MCQ\",\"options\":[\"1\",\"2\"],\"correctAnswer\":\"2\",\"points\":1}]}"
        })

        val library = mapper.readValue(
            mockMvc.perform(get("/teacher/content/public").param("origin", "platform")
                .header("Authorization", auth(teacherToken)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<PublicMaterialPayload>::class.java,
        )
        check(library.size == 1)
        check(library.single().origin == "PLATFORM")
        check(library.single().blockCount == 2)

        val adopted = mapper.readValue(
            mockMvc.perform(post("/teacher/content/public/${first.id}/adopt")
                .header("Authorization", auth(teacherToken)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            AdoptedPublicMaterialPayload::class.java,
        )
        check(!adopted.duplicate && adopted.blockCount == 2)
        val copied = contents.findAllByPostIdOrderByOrderIndexAsc(UUID.fromString(adopted.postId))
        check(copied.size == 2)
        check(copied.all { it.sourceMaterialId == first.id.toString() })

        val duplicate = mapper.readValue(
            mockMvc.perform(post("/teacher/content/public/${first.id}/adopt")
                .header("Authorization", auth(teacherToken)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            AdoptedPublicMaterialPayload::class.java,
        )
        check(duplicate.duplicate && duplicate.postId == adopted.postId)
    }

    @Test
    fun `admin can query jobs batches units schedules review policy and the query agent`() {
        val admin = user("0744220011", Role.ADMIN)
        val adminToken = token(admin)

        mockMvc.perform(get("/admin/content/options").header("Authorization", auth(adminToken)))
            .andExpect(status().isOk)

        mockMvc.perform(get("/admin/content/generations").header("Authorization", auth(adminToken)))
            .andExpect(status().isOk)
        mockMvc.perform(get("/admin/content/batches").header("Authorization", auth(adminToken)))
            .andExpect(status().isOk)
        mockMvc.perform(get("/admin/content/units").header("Authorization", auth(adminToken)))
            .andExpect(status().isOk)

        val schedule = mapper.readValue(
            mockMvc.perform(
                post("/admin/content/schedules").header("Authorization", auth(adminToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(mapper.writeValueAsString(AdminScheduleRequest(
                        name = "Weekly Grade 8",
                        runAt = Instant.now().plusSeconds(3600).toEpochMilli(),
                        gradeLevels = listOf("8"),
                        subjects = listOf("Mathematics"),
                        taskTypes = listOf("NOTES"),
                        batchSize = 1,
                        publishAuthority = "HUMAN",
                    )))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            com.afrithecus.brainbox.api.content.web.AdminSchedulePayload::class.java,
        )
        check(schedule.publishAuthority == "HUMAN" && schedule.nextRunAt != null)

        mockMvc.perform(post("/admin/content/schedules/${schedule.id}/pause").header("Authorization", auth(adminToken)))
            .andExpect(status().isOk)
        mockMvc.perform(post("/admin/content/schedules/${schedule.id}/resume").header("Authorization", auth(adminToken)))
            .andExpect(status().isOk)

        mockMvc.perform(
            put("/admin/content/review-policy").header("Authorization", auth(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(AdminReviewPolicyRequest(
                    requireHumanReview = true,
                    publishAuthority = "HUMAN",
                )))
        ).andExpect(status().isOk)
        mockMvc.perform(get("/admin/content/review-policy").header("Authorization", auth(adminToken)))
            .andExpect(status().isOk)

        mockMvc.perform(
            put("/admin/content/worker").header("Authorization", auth(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(AdminWorkerRequest(batchSize = 3)))
        ).andExpect(status().isOk)

        val answer = mockMvc.perform(
            post("/admin/content/agent/query").header("Authorization", auth(adminToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(AdminAgentQueryRequest("What is in the generation queue?")))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        check(answer.contains("queued"))
    }
}
