package com.afrithecus.brainbox.api.learning

import com.afrithecus.brainbox.api.auth.web.AuthResponse
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.entity.SchoolEntity
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.classes.entity.ClassMembershipEntity
import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.entity.TeacherClassSubjectEntity
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassSubjectRepository
import com.afrithecus.brainbox.api.exams.TeacherExamService
import com.afrithecus.brainbox.api.exams.ExamCatalogService
import com.afrithecus.brainbox.api.exams.ExamSessionService
import com.afrithecus.brainbox.api.exams.web.TeacherExamPayload
import com.afrithecus.brainbox.api.exams.web.TeacherQuestionPayload
import com.afrithecus.brainbox.api.homework.TeacherHomeworkService
import com.afrithecus.brainbox.api.homework.web.HomeworkUpsertRequest
import com.afrithecus.brainbox.api.learning.LearningService
import com.afrithecus.brainbox.api.learning.web.LearningPostPayload
import com.afrithecus.brainbox.api.learning.web.MaterialUpdateRequest
import com.afrithecus.brainbox.api.learning.web.MaterialUsagePayload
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
import java.util.UUID

/** Material visibility: private is author-only; global reaches other teachers. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class MaterialVisibilityWebTests(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val objectMapper: ObjectMapper,
    @Autowired private val users: UserRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
    @Autowired private val classRepository: TeacherClassRepository,
    @Autowired private val classSubjects: TeacherClassSubjectRepository,
    @Autowired private val memberships: ClassMembershipRepository,
    @Autowired private val homeworkService: TeacherHomeworkService,
    @Autowired private val learningService: LearningService,
    @Autowired private val examService: TeacherExamService,
    @Autowired private val examCatalog: ExamCatalogService,
    @Autowired private val examSessions: ExamSessionService,
    @Autowired private val schools: SchoolRepository,
) {
    private fun teacher(phone: String): UserEntity = users.save(UserEntity().apply {
        phoneNumber = phone
        email = phone + "@visibility.test"
        passwordHash = passwordEncoder.encode("password123") ?: error("encode")
        name = "Visibility Teacher"
        role = Role.TEACHER
        isActive = true
        isVerified = true
    })

    private fun learner(phone: String, schoolId: UUID?): UserEntity = users.save(UserEntity().apply {
        phoneNumber = phone
        email = phone + "@visibility.test"
        passwordHash = passwordEncoder.encode("1234") ?: error("encode")
        name = "Visibility Learner"
        role = Role.STUDENT
        this.schoolId = schoolId
        gradeLevel = "8"
        isActive = true
        isVerified = true
    })

    private fun token(user: UserEntity): String {
        val result = mockMvc.perform(
            post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"identifier\":\"${user.email}\",\"password\":\"password123\"}")
        ).andReturn()
        if (result.response.status != 200) {
            error("login failed ${result.response.status}: ${result.response.contentAsString}")
        }
        return objectMapper.readValue(result.response.contentAsString, AuthResponse::class.java).sessionToken!!
    }

    private fun auth(token: String) = "Bearer " + token

    private fun <T> read(body: String, type: Class<T>): T = objectMapper.readValue(body, type)

    @Test
    fun `a private material is readable by a learner assigned it through homework`() {
        val school = schools.save(SchoolEntity().apply { name = "Visibility School" })
        val owner = teacher("0744000193")
        val learner = learner("0744000993", school.id)
        val clazz = classRepository.save(TeacherClassEntity().apply {
            teacherUserId = owner.id
            schoolId = school.id
            name = "8A"
            gradeLevel = "8"
            subject = "Mathematics"
            isActive = true
        })
        classSubjects.save(TeacherClassSubjectEntity().apply {
            schoolId = school.id
            teacherId = owner.id
            classId = clazz.id
            subjectCode = "MATHEMATICS"
            assignedBy = owner.id
        })
        memberships.save(ClassMembershipEntity().apply {
            classId = clazz.id
            studentId = learner.id
        })

        val postId = UUID.randomUUID().toString()
        val materialId = UUID.randomUUID().toString()
        val post = TeacherPostPayload(
            id = postId,
            title = "Assigned private notes",
            subject = "MATHEMATICS",
            gradeLevel = "8",
            description = "A private reading assigned to the class.",
            scope = "SCHOOL_GRADE_CLASS",
            visibility = "PRIVATE",
        )
        val ownerToken = token(owner)
        mockMvc.perform(
            post("/teacher/content/post").header("Authorization", auth(ownerToken))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(post))
        ).andExpect(status().isOk)
        val content = TeacherContentPayload(
            id = materialId, postId = postId, type = "NOTES", title = "Assigned private notes",
            content = "Read this carefully.", durationMinutes = 10, orderIndex = 0,
        )
        mockMvc.perform(
            put("/teacher/content/material/" + materialId).header("Authorization", auth(ownerToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(MaterialUpdateRequest(post, content)))
        ).andExpect(status().isOk)
        mockMvc.perform(
            post("/teacher/content/material/" + materialId + "/publish").header("Authorization", auth(ownerToken))
        ).andExpect(status().isOk)

        check(runCatching { learningService.detail(learner, postId) }.isFailure) {
            "an unassigned learner must not read a private material"
        }

        val homework = homeworkService.upsert(owner, HomeworkUpsertRequest(
            id = "hw_related_1",
            classId = clazz.id.toString(),
            title = "Read the assigned material",
            description = "Read the linked material before answering the questions.",
            subject = "Mathematics",
            gradeLevel = 8,
            dueDate = System.currentTimeMillis() + 86_400_000,
            submissionType = "FREE_TEXT",
            relatedMaterialId = materialId,
            isActive = true,
        ))
        check(homework.relatedMaterialId == materialId)

        val usage = read(
            mockMvc.perform(
                get("/teacher/content/" + materialId + "/usage").header("Authorization", auth(ownerToken))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            MaterialUsagePayload::class.java,
        )
        check(usage.total == 1 && usage.homework.single().id == homework.id) {
            "usage must list the homework that references the material"
        }

        examService.create(owner, TeacherExamPayload(
            id = "exam_related_1",
            classId = clazz.id.toString(),
            title = "Read the material exam",
            subject = "Mathematics",
            gradeLevel = 8,
            durationMinutes = 30,
            relatedMaterialId = materialId,
            isPublished = false,
            questions = emptyList(),
            sections = emptyList(),
        ))
        val usageWithExam = read(
            mockMvc.perform(
                get("/teacher/content/" + materialId + "/usage").header("Authorization", auth(ownerToken))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            MaterialUsagePayload::class.java,
        )
        check(usageWithExam.total == 2) { "usage total must include homework + exam" }
        check(usageWithExam.exams.single().id == "exam_related_1")

        val detail = learningService.detail(learner, postId)
        check(detail.id == postId) { "the assigned learner must read the private material" }
    }

    @Test
    fun `private material is author-only and global material reaches other teachers`() {
        val owner = teacher("0744000191")
        val other = teacher("0744000192")
        val ownerToken = token(owner)
        val otherToken = token(other)
        val postId = UUID.randomUUID().toString()
        val materialId = UUID.randomUUID().toString()

        val post = TeacherPostPayload(
            id = postId,
            title = "Private algebra notes",
            subject = "MATHEMATICS",
            gradeLevel = "8",
            description = "A private draft for one teacher.",
            scope = "SCHOOL_GRADE_CLASS",
            visibility = "PRIVATE",
        )
        mockMvc.perform(
            post("/teacher/content/post").header("Authorization", auth(ownerToken))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(post))
        ).andExpect(status().isOk)

        val content = TeacherContentPayload(
            id = materialId, postId = postId, type = "NOTES", title = "Private algebra notes",
            content = "A private body", durationMinutes = 10, orderIndex = 0,
        )
        mockMvc.perform(
            put("/teacher/content/material/" + materialId).header("Authorization", auth(ownerToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(MaterialUpdateRequest(post, content)))
        ).andExpect(status().isOk)

        mockMvc.perform(
            post("/teacher/content/material/" + materialId + "/publish").header("Authorization", auth(ownerToken))
        ).andExpect(status().isOk)

        val ownerFeed = read(
            mockMvc.perform(get("/learning/trending").header("Authorization", auth(ownerToken)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<LearningPostPayload>::class.java,
        )
        check(ownerFeed.any { it.id == postId }) { "the author must see their private material" }

        val otherFeed = read(
            mockMvc.perform(get("/learning/trending").header("Authorization", auth(otherToken)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<LearningPostPayload>::class.java,
        )
        check(otherFeed.none { it.id == postId }) { "another teacher must not see a private material" }

        val publicPost = post.copy(visibility = "GLOBAL", scope = "GLOBAL")
        mockMvc.perform(
            put("/teacher/content/material/" + materialId).header("Authorization", auth(ownerToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(MaterialUpdateRequest(publicPost, content)))
        ).andExpect(status().isOk)
        mockMvc.perform(
            post("/teacher/content/material/" + materialId + "/publish").header("Authorization", auth(ownerToken))
        ).andExpect(status().isOk)

        val publicFeed = read(
            mockMvc.perform(get("/learning/trending").header("Authorization", auth(otherToken)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<LearningPostPayload>::class.java,
        )
        check(publicFeed.any { it.id == postId }) { "a global material must reach other teachers" }
    }

    @Test
    fun `a targeted quiz stays hidden from the rest of the class and does not grant its material`() {
        val school = schools.save(SchoolEntity().apply { name = "Targeting School"; isActive = true })
        val owner = teacher("0744000201")
        owner.schoolId = school.id
        users.save(owner)
        val assigned = learner("0744000994", school.id)
        val other = learner("0744000995", school.id)
        val clazz = classRepository.save(TeacherClassEntity().apply {
            teacherUserId = owner.id
            schoolId = school.id
            name = "8B"
            gradeLevel = "8"
            subject = "Mathematics"
            isActive = true
        })
        classSubjects.save(TeacherClassSubjectEntity().apply {
            schoolId = school.id
            teacherId = owner.id
            classId = clazz.id
            subjectCode = "MATHEMATICS"
            assignedBy = owner.id
        })
        listOf(assigned, other).forEach { learner ->
            memberships.save(ClassMembershipEntity().apply {
                classId = clazz.id
                studentId = learner.id
            })
        }

        val postId = UUID.randomUUID().toString()
        val materialId = UUID.randomUUID().toString()
        val ownerToken = token(owner)
        mockMvc.perform(
            post("/teacher/content/post").header("Authorization", auth(ownerToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(TeacherPostPayload(
                    id = postId,
                    title = "Targeted quiz reading",
                    subject = "MATHEMATICS",
                    gradeLevel = "8",
                    description = "Private context for a targeted quiz.",
                    scope = "SCHOOL_GRADE_CLASS",
                    visibility = "PRIVATE",
                )))
        ).andExpect(status().isOk)
        mockMvc.perform(
            put("/teacher/content/material/" + materialId).header("Authorization", auth(ownerToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(MaterialUpdateRequest(
                    TeacherPostPayload(
                        id = postId,
                        title = "Targeted quiz reading",
                        subject = "MATHEMATICS",
                        gradeLevel = "8",
                        description = "Private context for a targeted quiz.",
                        scope = "SCHOOL_GRADE_CLASS",
                        visibility = "PRIVATE",
                    ),
                    TeacherContentPayload(
                        id = materialId, postId = postId, type = "NOTES", title = "Targeted quiz reading",
                        content = "Only the targeted learner may read this.", durationMinutes = 10, orderIndex = 0,
                    ),
                )))
        ).andExpect(status().isOk)
        mockMvc.perform(
            post("/teacher/content/material/" + materialId + "/publish").header("Authorization", auth(ownerToken))
        ).andExpect(status().isOk)

        val created = examService.create(owner, TeacherExamPayload(
            id = "exam_target_1",
            classId = clazz.id.toString(),
            title = "Targeted fractions quiz",
            subject = "Mathematics",
            examType = "QUIZ",
            gradeLevel = 8,
            durationMinutes = 20,
            relatedMaterialId = materialId,
            isPublished = true,
            assignedStudentIds = listOf(assigned.id.toString()),
            questions = listOf(TeacherQuestionPayload(
                id = "q_target_1",
                questionText = "2+2?",
                questionType = "MCQ",
                points = 1,
                options = listOf("3", "4"),
                correctAnswer = "4",
            )),
        ))
        check(created.assignedStudentIds == listOf(assigned.id.toString()))

        check(examCatalog.listByTab(assigned.id, "quizzes").any { it.title == "Targeted fractions quiz" }) {
            "the target learner must see the quiz"
        }
        check(examCatalog.listByTab(other.id, "quizzes").none { it.title == "Targeted fractions quiz" }) {
            "an unassigned classmate must not see a targeted quiz"
        }
        check(runCatching { examSessions.start(other.id, created.serverId) }.isFailure) {
            "an unassigned classmate must not start a targeted quiz by id"
        }
        check(learningService.detail(assigned, postId).id == postId) {
            "the targeted learner must reach the linked material"
        }
        check(runCatching { learningService.detail(other, postId) }.isFailure) {
            "the quiz grant must not leak the linked material to a classmate"
        }
    }
}
