package com.afrithecus.brainbox.api.contract

import com.afrithecus.brainbox.api.auth.web.AuthResponse
import com.afrithecus.brainbox.api.classes.entity.ClassMembershipEntity
import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.contract.web.BulkCreateLearningContractsRequest
import com.afrithecus.brainbox.api.contract.web.BulkCreateLearningContractsResult
import com.afrithecus.brainbox.api.contract.web.ClassContractAnalyticsPayload
import com.afrithecus.brainbox.api.contract.web.ContractAnalyticsPayload
import com.afrithecus.brainbox.api.contract.web.ContractCommitmentPayload
import com.afrithecus.brainbox.api.contract.web.ContractFocusAreaPayload
import com.afrithecus.brainbox.api.contract.web.ContractTemplatePayload
import com.afrithecus.brainbox.api.contract.web.LearningContractPayload
import com.afrithecus.brainbox.api.gradebook.entity.GradebookAssessmentEntity
import com.afrithecus.brainbox.api.gradebook.entity.GradebookEntryEntity
import com.afrithecus.brainbox.api.gradebook.repository.GradebookAssessmentRepository
import com.afrithecus.brainbox.api.gradebook.repository.GradebookEntryRepository
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.notification.web.AppNotificationPayload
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.util.UUID

/** Teacher learning contracts (doc 04 section 11). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class LearningContractWebTests(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val objectMapper: ObjectMapper,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val classRepository: TeacherClassRepository,
    @Autowired private val membershipRepository: ClassMembershipRepository,
    @Autowired private val gradebookAssessments: GradebookAssessmentRepository,
    @Autowired private val gradebookEntries: GradebookEntryRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
) {
    private fun user(role: Role, name: String, phone: String, parentId: UUID? = null): UserEntity =
        userRepository.save(UserEntity().apply {
            phoneNumber = phone
            email = phone + "@contract.test"
            passwordHash = passwordEncoder.encode("password123") ?: error("encode")
            this.name = name
            this.role = role
            this.parentUserId = parentId
            isActive = true
            isVerified = true
        })

    private fun token(user: UserEntity): String {
        val body = mockMvc.perform(
            post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"identifier\":\"" + user.email + "\",\"password\":\"password123\"}")
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(body, AuthResponse::class.java).sessionToken!!
    }

    private fun auth(token: String) = "Bearer " + token

    private fun classFor(teacher: UserEntity, grade: String = "Grade 4"): TeacherClassEntity =
        classRepository.save(TeacherClassEntity().apply {
            teacherUserId = teacher.id
            name = grade + " South"
            gradeLevel = grade
            subject = "Mathematics"
            isActive = true
        })

    private fun enroll(clazz: TeacherClassEntity, learner: UserEntity) {
        membershipRepository.save(ClassMembershipEntity().apply {
            classId = clazz.id
            studentId = learner.id
        })
    }

    private fun newContract(
        childId: String,
        classId: String,
        id: String = "lc_1",
        title: String = "Amina mathematics support",
    ) = LearningContractPayload(
        id = id,
        childId = childId,
        teacherId = "",
        title = title,
        classId = classId,
        gradeLevel = "Grade 4",
        term = "TERM_1",
        reviewCadence = "WEEKLY",
        notes = "Review after Friday practice.",
        focusAreas = listOf(
            ContractFocusAreaPayload("MAT", "Mathematics", "MAT-NUM", "Numbers"),
            ContractFocusAreaPayload("ENG", "English", "ENG-READ", "Reading"),
        ),
        commitments = listOf(
            ContractCommitmentPayload(id = "cm_1", party = "STUDENT", text = "Attend all classes"),
            ContractCommitmentPayload(id = "cm_2", party = "PARENT", text = "Check homework weekly"),
        ),
    )

    @Test
    fun `contract crud focus filters analytics exports reminders and templates`() {
        val teacher = user(Role.TEACHER, "Class Teacher", "0755070001")
        val other = user(Role.TEACHER, "Other Teacher", "0755070002")
        val parent = user(Role.PARENT, "Parent One", "0755070003")
        val child = user(Role.STUDENT, "Alice Learner", "0755070004", parentId = parent.id)
        val clazz = classFor(teacher)
        enroll(clazz, child)
        val t = token(teacher)

        val templates = objectMapper.readValue(
            mockMvc.perform(get("/teacher/learning-contracts/templates").header("Authorization", auth(t)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<ContractTemplatePayload>::class.java,
        )
        check(templates.size >= 10)
        check(templates.all { it.defaultCommitments.isNotEmpty() })
        check(templates.any { it.subjectCode == "MAT" && it.strandCode == "MAT-NUM" })

        val contract = newContract(child.id.toString(), clazz.id.toString())
        val created = objectMapper.readValue(
            mockMvc.perform(post("/teacher/learning-contracts").header("Authorization", auth(t))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(contract)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            LearningContractPayload::class.java,
        )
        check(created.id == "lc_1")
        check(created.teacherId == teacher.id.toString())
        check(created.title == "Amina mathematics support")
        check(created.classId == clazz.id.toString())
        check(created.gradeLevel == "Grade 4")
        check(created.reviewCadence == "WEEKLY")
        check(created.notes == "Review after Friday practice.")
        check(created.focusAreas.map { it.strandCode } == listOf("MAT-NUM", "ENG-READ"))
        check(created.commitments.size == 2)
        check(created.learnerName == "Alice Learner")
        check(created.learnerClass == "Grade 4 South")
        check(created.status == "ACTIVE")

        // Replay of the same client id upserts.
        mockMvc.perform(post("/teacher/learning-contracts").header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(contract)))
            .andExpect(status().isOk)

        // Server-side filters: class, grade, term, subject, strand, status and search.
        val filtered = objectMapper.readValue(
            mockMvc.perform(
                get("/teacher/learning-contracts")
                    .param("classId", clazz.id.toString())
                    .param("gradeLevel", "Grade 4")
                    .param("term", "Term 1")
                    .param("subject", "MAT")
                    .param("strand", "MAT-NUM")
                    .param("status", "ACTIVE")
                    .param("q", "Alice")
                    .header("Authorization", auth(t)),
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            Array<LearningContractPayload>::class.java,
        )
        check(filtered.size == 1)
        val emptyFilter = objectMapper.readValue(
            mockMvc.perform(get("/teacher/learning-contracts").param("strand", "ENG-WRITE")
                .header("Authorization", auth(t)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<LearningContractPayload>::class.java,
        )
        check(emptyFilter.isEmpty())

        // Non-UUID learner/class ids are a clear 400, not a 500 or silent accept.
        mockMvc.perform(post("/teacher/learning-contracts").header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(newContract("amina", clazz.id.toString(), id = "lc_bad"))))
            .andExpect(status().isBadRequest)
        mockMvc.perform(post("/teacher/learning-contracts").header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(newContract(child.id.toString(), "grade-4", id = "lc_bad_class"))))
            .andExpect(status().isBadRequest)

        // Commitment completion.
        val patched = objectMapper.readValue(
            mockMvc.perform(patch("/teacher/learning-contracts/lc_1/commitment/cm_1")
                .param("isCompleted", "true").param("notes", "All present")
                .header("Authorization", auth(t)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            LearningContractPayload::class.java,
        )
        val commitment = patched.commitments.first { it.id == "cm_1" }
        check(commitment.isCompleted)
        check(commitment.completionDate != null)
        check(commitment.notes == "All present")

        // Empty evidence state is explicit and has no fabricated overall score.
        val analytics = objectMapper.readValue(
            mockMvc.perform(get("/teacher/learning-contracts/lc_1/analytics").header("Authorization", auth(t)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            ContractAnalyticsPayload::class.java,
        )
        check(!analytics.hasEvidence)
        check(analytics.overallScore == null)
        check(analytics.sampleSize == 0)
        check(analytics.weakAreas.isEmpty())
        check(analytics.commitments.total == 2)
        check(analytics.commitments.completed == 1)

        val classAnalytics = objectMapper.readValue(
            mockMvc.perform(get("/teacher/learning-contracts/class/" + clazz.id + "/analytics")
                .header("Authorization", auth(t)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            ClassContractAnalyticsPayload::class.java,
        )
        check(classAnalytics.classId == clazz.id.toString())
        check(classAnalytics.contractCount == 1)
        check(classAnalytics.learnerCount == 1)
        check(!classAnalytics.hasEvidence)

        // CSV and PDF exports come from the same analytics payload.
        val csv = mockMvc.perform(get("/teacher/learning-contracts/lc_1/export").param("format", "csv")
            .header("Authorization", auth(t)))
            .andExpect(status().isOk)
            .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("alice-learner-learning-contract.csv")))
            .andReturn().response
        check(csv.contentType!!.startsWith("text/csv"))
        check(csv.contentAsString.contains("Alice Learner"))
        check(csv.contentAsString.contains("No evidence"))

        val pdf = mockMvc.perform(get("/teacher/learning-contracts/lc_1/export").param("format", "pdf")
            .header("Authorization", auth(t)))
            .andExpect(status().isOk)
            .andExpect(header().string("Content-Type", "application/pdf"))
            .andReturn().response
        check(pdf.contentAsByteArray.size > 400)
        check(String(pdf.contentAsByteArray, 0, 4) == "%PDF")

        // Reminder fan-out: party=ALL reaches the learner and the linked parent.
        mockMvc.perform(post("/teacher/learning-contracts/lc_1/remind").param("party", "ALL")
            .header("Authorization", auth(t)))
            .andExpect(status().isNoContent)
        val parentNotifications = objectMapper.readValue(
            mockMvc.perform(get("/notifications").param("userId", parent.id.toString())
                .header("Authorization", auth(token(parent))))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<AppNotificationPayload>::class.java,
        )
        check(parentNotifications.any { it.title == "Learning contract reminder" })
        val learnerNotifications = objectMapper.readValue(
            mockMvc.perform(get("/notifications").param("userId", child.id.toString())
                .header("Authorization", auth(token(child))))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<AppNotificationPayload>::class.java,
        )
        check(learnerNotifications.any { it.title == "Learning contract reminder" })

        // The teacher is not a reminder target (the old party=ALL bug).
        mockMvc.perform(post("/teacher/learning-contracts/lc_1/remind").param("party", "TEACHER")
            .header("Authorization", auth(t)))
            .andExpect(status().isBadRequest)

        // Update replaces focus areas and commitments.
        val updated = objectMapper.readValue(
            mockMvc.perform(put("/teacher/learning-contracts/lc_1").header("Authorization", auth(t))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                    contract.copy(
                        title = "Updated plan",
                        status = "COMPLETED",
                        focusAreas = listOf(ContractFocusAreaPayload("MAT", "Mathematics", "MAT-FRAC", "Fractions, Decimals and Percentages")),
                        commitments = listOf(
                            ContractCommitmentPayload(id = "cm_1", party = "STUDENT", text = "Attend all classes", isCompleted = true),
                        ),
                    ),
                )))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            LearningContractPayload::class.java,
        )
        check(updated.status == "COMPLETED")
        check(updated.title == "Updated plan")
        check(updated.focusAreas.size == 1)
        check(updated.focusAreas.first().strandCode == "MAT-FRAC")
        check(updated.commitments.size == 1)

        // Ownership and role gates.
        mockMvc.perform(get("/teacher/learning-contracts/lc_1").header("Authorization", auth(token(other))))
            .andExpect(status().isForbidden)
        mockMvc.perform(get("/teacher/learning-contracts").header("Authorization", auth(token(child))))
            .andExpect(status().isForbidden)
        mockMvc.perform(get("/teacher/learning-contracts/class/" + clazz.id + "/analytics")
            .header("Authorization", auth(token(other))))
            .andExpect(status().isForbidden)

        mockMvc.perform(delete("/teacher/learning-contracts/lc_1").header("Authorization", auth(t)))
            .andExpect(status().isNoContent)
        mockMvc.perform(delete("/teacher/learning-contracts/lc_1").header("Authorization", auth(t)))
            .andExpect(status().isNoContent)
    }

    @Test
    fun `analytics rolls up tagged gradebook evidence and keeps missing evidence empty`() {
        val teacher = user(Role.TEACHER, "Evidence Teacher", "0755070021")
        val child = user(Role.STUDENT, "Evidence Learner", "0755070022")
        val clazz = classFor(teacher)
        enroll(clazz, child)
        val t = token(teacher)
        val contract = newContract(child.id.toString(), clazz.id.toString(), id = "lc_evidence")
            .copy(focusAreas = listOf(ContractFocusAreaPayload("MAT", "Mathematics", "MAT-NUM", "Numbers")))
        mockMvc.perform(post("/teacher/learning-contracts").header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(contract)))
            .andExpect(status().isOk)

        val assessment = gradebookAssessments.save(GradebookAssessmentEntity().apply {
            clientId = "assess_contract_1"
            classId = clazz.id
            title = "Number check"
            assessmentType = "QUIZ"
            maxScore = 100
            cbcStrandTag = "MAT-NUM"
            term = com.afrithecus.brainbox.api.traditional.model.ExamTerm.TERM_1
            isPublished = true
            countsTowardAverage = true
            createdBy = teacher.id
        })
        gradebookEntries.save(GradebookEntryEntity().apply {
            clientId = "entry_contract_1"
            classId = clazz.id
            assessmentId = assessment.clientId
            teacherId = teacher.id
            studentId = child.id
            studentName = child.name
            assessmentType = "QUIZ"
            assessmentTitle = assessment.title
            rawScore = 42
            maxScore = 100
            percentage = 42
            cbcStrandTag = "MAT-NUM"
            gradedAt = java.time.Instant.now()
        })

        val analytics = objectMapper.readValue(
            mockMvc.perform(get("/teacher/learning-contracts/lc_evidence/analytics").header("Authorization", auth(t)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            ContractAnalyticsPayload::class.java,
        )
        check(analytics.hasEvidence)
        check(analytics.overallScore == 42.0)
        check(analytics.sampleSize == 1)
        check(analytics.sources.single().source == "GRADEBOOK")
        check(analytics.sources.single().label == "Gradebook")
        check(analytics.strands.single().strandCode == "MAT-NUM")
        check(analytics.weakAreas.single().strandName == "Numbers")
        check(analytics.trend.size == 1)
        check(analytics.evidence.single().score == 42.0)

        val classAnalytics = objectMapper.readValue(
            mockMvc.perform(get("/teacher/learning-contracts/class/" + clazz.id + "/analytics")
                .header("Authorization", auth(t)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            ClassContractAnalyticsPayload::class.java,
        )
        check(classAnalytics.hasEvidence)
        check(classAnalytics.overallScore == 42.0)
        check(classAnalytics.learners.single().overallScore == 42.0)
        check(classAnalytics.learners.single().weakStrands == listOf("Numbers"))
    }

    @Test
    fun `bulk create makes one contract per selected learner with stable ids`() {
        val teacher = user(Role.TEACHER, "Bulk Teacher", "0755070011")
        val childA = user(Role.STUDENT, "Bulk A", "0755070012")
        val childB = user(Role.STUDENT, "Bulk B", "0755070013")
        val clazz = classFor(teacher)
        enroll(clazz, childA)
        enroll(clazz, childB)
        val t = token(teacher)
        val request = BulkCreateLearningContractsRequest(
            childIds = listOf(childA.id.toString(), childB.id.toString()),
            contract = newContract("", clazz.id.toString(), id = "lc_bulk").copy(childId = ""),
        )
        val result = objectMapper.readValue(
            mockMvc.perform(post("/teacher/learning-contracts/bulk").header("Authorization", auth(t))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            BulkCreateLearningContractsResult::class.java,
        )
        check(result.failed.isEmpty())
        check(result.created.size == 2)
        check(result.created.map { it.id } == listOf("lc_bulk_1", "lc_bulk_2"))
        check(result.created.map { it.childId }.toSet() == setOf(childA.id.toString(), childB.id.toString()))

        mockMvc.perform(post("/teacher/learning-contracts/bulk").header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(request)))
            .andExpect(status().isOk)
        val listed = objectMapper.readValue(
            mockMvc.perform(get("/teacher/learning-contracts").header("Authorization", auth(t)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<LearningContractPayload>::class.java,
        )
        check(listed.size == 2)
    }
}
