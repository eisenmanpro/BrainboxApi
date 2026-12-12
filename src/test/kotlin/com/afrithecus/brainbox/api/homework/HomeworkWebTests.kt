package com.afrithecus.brainbox.api.homework

import com.afrithecus.brainbox.api.auth.web.AuthResponse
import com.afrithecus.brainbox.api.classes.entity.TeacherAssignmentSource
import com.afrithecus.brainbox.api.classes.entity.TeacherClassSubjectEntity
import com.afrithecus.brainbox.api.classes.repository.TeacherClassSubjectRepository
import com.afrithecus.brainbox.api.classes.web.CreateClassRequest
import com.afrithecus.brainbox.api.classes.web.TeacherClassPayload
import com.afrithecus.brainbox.api.exams.repository.ExamRepository
import com.afrithecus.brainbox.api.homework.web.HomeworkPayload
import com.afrithecus.brainbox.api.homework.web.StudentHomeworkPayload
import com.afrithecus.brainbox.api.homework.web.HomeworkUpsertRequest
import com.afrithecus.brainbox.api.homework.web.SubmissionPayload
import com.afrithecus.brainbox.api.traditional.model.ExamTerm
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Homework contract tests: teacher create (idempotent client id), targeted
 * assignment visibility, student submit, grading/return flow, progress.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class HomeworkWebTests(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val objectMapper: ObjectMapper,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val subjectAssignments: TeacherClassSubjectRepository,
    @Autowired private val examRepository: ExamRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
) {

    private fun signupStudent(phone: String, schoolName: String): AuthResponse {
        val body = """{"name":"Student ${phone}","phoneNumber":"${phone}","password":"password123","role":"STUDENT","schoolName":"${schoolName}"}"""
        val response = mockMvc.perform(
            post("/auth/signup").header("X-Device-Id", "dev")
                .contentType(MediaType.APPLICATION_JSON).content(body)
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(response, AuthResponse::class.java)
    }

    private fun newTeacher(schoolId: String, phone: String): AuthResponse {
        val email = phone + "@hw.test"
        val teacher = UserEntity().apply {
            this.phoneNumber = phone
            this.email = email
            passwordHash = passwordEncoder.encode("teacherpass123") ?: error("encode")
            name = "HW Teacher"
            role = Role.TEACHER
            this.schoolId = UUID.fromString(schoolId)
            isActive = true
            isVerified = true
        }
        userRepository.save(teacher)
        val login = mockMvc.perform(
            post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("""{"identifier":"${email}","password":"teacherpass123"}""")
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(login, AuthResponse::class.java)
    }

    private fun auth(token: String) = "Bearer " + token

    private fun createClass(teacher: AuthResponse, students: List<AuthResponse>): String {
        val req = CreateClassRequest(name = "HW Class", grade = "Form 3", subject = "MATHEMATICS")
        val body = objectMapper.writeValueAsString(req)
        val resp = mockMvc.perform(
            post("/teacher/classes").header("Authorization", auth(teacher.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON).content(body)
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val clazz = objectMapper.readValue(resp, TeacherClassPayload::class.java)
        // MC-SUBJ-04: the owner must record the subject they teach before authoring.
        val teacherId = UUID.fromString(teacher.user.id)
        subjectAssignments.save(TeacherClassSubjectEntity().apply {
            schoolId = UUID.fromString(teacher.user.schoolId ?: error("teacher school missing"))
            this.teacherId = teacherId
            classId = UUID.fromString(clazz.classId)
            subjectCode = "mat"
            assignedBy = teacherId
            source = TeacherAssignmentSource.TEACHER
        })
        mockMvc.perform(
            post("/teacher/classes/${clazz.classId}/students").header("Authorization", auth(teacher.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"studentIds":[${students.joinToString { "\"" + it.user.id + "\"" }}]}""")
        ).andExpect(status().isNoContent)
        return clazz.classId
    }

    private fun hwRequest(
        id: String,
        classId: String,
        title: String = "Solve exercises 1-5",
        assigned: List<String>? = null,
        checklist: List<String>? = null,
        type: String = "FREE_TEXT",
        isDraft: Boolean = false,
        term: ExamTerm? = null,
        kind: String = "REGULAR",
        specializationReason: String? = null,
        scope: String = "SCHOOL_GRADE_CLASS",
    ) = HomeworkUpsertRequest(
        id = id, classId = classId, title = title,
        description = "Complete the following textbook exercises and show all working.",
        subject = "MATHEMATICS", gradeLevel = 3, term = term,
        dueDate = System.currentTimeMillis() + 24L * 3600 * 1000,
        submissionType = type, checklistItems = checklist,
        gradingMode = "MANUAL", assignedStudentIds = assigned,
        kind = kind, specializationReason = specializationReason, scope = scope,
        isDraft = isDraft,
    )

    private fun upsert(teacher: AuthResponse, request: HomeworkUpsertRequest): String {
        val body = objectMapper.writeValueAsString(request)
        return mockMvc.perform(
            post("/teacher/homework").header("Authorization", auth(teacher.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON).content(body)
        ).andExpect(status().isOk).andReturn().response.contentAsString
    }

    @Test
    fun `homework targets students and runs submit grade return resubmit`() {
        val host = signupStudent("0775000001", "HW High")
        val teacher = newTeacher(host.user.schoolId!!, "0775777001")
        val student1 = signupStudent("0775000002", "HW High")
        val student2 = signupStudent("0775000003", "HW High")
        val classId = createClass(teacher, listOf(student1, student2))

        // create is an idempotent upsert keyed on the client id
        val request = hwRequest("hw_12345", classId, assigned = listOf(student1.user.id))
        val first = upsert(teacher, request)
        val second = upsert(teacher, request)
        check(objectMapper.readValue(first, HomeworkPayload::class.java).id == "hw_12345")
        check(second == first)

        // targeted student sees it; the other does not
        val mine1 = mockMvc.perform(
            get("/homework").header("Authorization", auth(student1.sessionToken!!))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        check(objectMapper.readValue(mine1, Array<StudentHomeworkPayload>::class.java).any { it.id == "hw_12345" })

        val mine2 = mockMvc.perform(
            get("/homework").header("Authorization", auth(student2.sessionToken!!))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        check(objectMapper.readValue(mine2, Array<StudentHomeworkPayload>::class.java).none { it.id == "hw_12345" })

        // submit -> pending; the Android client posts the full body to /homework/submit.
        mockMvc.perform(
            post("/homework/submit").header("Authorization", auth(student1.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"id":"hw_12345","submissionText":"x=2, y=5"}""")
        ).andExpect(status().isOk)

        // teacher sees the submission and grades it
        val subs = mockMvc.perform(
            get("/teacher/homework/hw_12345/submissions").header("Authorization", auth(teacher.sessionToken!!))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val list = objectMapper.readValue(subs, Array<SubmissionPayload>::class.java)
        check(list.size == 1)
        check(list.single().status == "SUBMITTED")
        check(!list.single().isGraded)
        val submissionId = list.single().id

        mockMvc.perform(
            post("/teacher/homework/grade/${submissionId}").header("Authorization", auth(teacher.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"grade":85,"feedback":"Good working"}""")
        ).andExpect(status().isOk)

        // student sees the grade; resubmission while graded is rejected
        val detail = mockMvc.perform(
            get("/homework/hw_12345").header("Authorization", auth(student1.sessionToken!!))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val payload = objectMapper.readValue(detail, StudentHomeworkPayload::class.java)
        check(payload.status == "GRADED")
        check(payload.grade == 85)

        mockMvc.perform(
            post("/homework/hw_12345/submit").header("Authorization", auth(student1.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"submissionText":"updated"}""")
        ).andExpect(status().isConflict)

        // teacher returns it -> ungraded, resubmission allowed
        mockMvc.perform(
            post("/teacher/homework/return/${submissionId}").header("Authorization", auth(teacher.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"feedback":"Redo Q3"}""")
        ).andExpect(status().isOk)
        val returned = objectMapper.readValue(
            mockMvc.perform(get("/homework/hw_12345").header("Authorization", auth(student1.sessionToken!!)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            StudentHomeworkPayload::class.java,
        )
        check(returned.status == "RETURNED")
        check(returned.feedback == "Redo Q3")
        // The single-submission read is part of the Android contract.
        val one = objectMapper.readValue(
            mockMvc.perform(
                get("/teacher/homework/submission/${submissionId}").header("Authorization", auth(teacher.sessionToken!!))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            SubmissionPayload::class.java,
        )
        check(one.id == submissionId)
        mockMvc.perform(
            post("/homework/hw_12345/submit").header("Authorization", auth(student1.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"submissionText":"updated again"}""")
        ).andExpect(status().isOk)

        // progress endpoint
        val progress = mockMvc.perform(
            get("/teacher/homework/progress?ids=hw_12345").header("Authorization", auth(teacher.sessionToken!!))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val items = objectMapper.readValue(progress, Array<com.afrithecus.brainbox.api.homework.web.HomeworkProgressItem>::class.java)
        check(items.single().total == 1)
        check(items.single().pending == 1)
    }

    @Test
    fun `drafts stay hidden and checklist homework validates`() {
        val host = signupStudent("0775000004", "HW High")
        val teacher = newTeacher(host.user.schoolId!!, "0775777002")
        val student = signupStudent("0775000005", "HW High")
        val classId = createClass(teacher, listOf(student))

        // draft is not visible to students
        val draft = hwRequest("hw_draft_1", classId, isDraft = true)
        val draftBody = upsert(teacher, draft)
        check(objectMapper.readValue(draftBody, HomeworkPayload::class.java).isDraft)
        val mine = mockMvc.perform(
            get("/homework").header("Authorization", auth(student.sessionToken!!))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        check(objectMapper.readValue(mine, Array<StudentHomeworkPayload>::class.java).none { it.id == "hw_draft_1" })

        // checklist with no items is rejected
        val bad = hwRequest("hw_bad_1", classId, type = "CHECKLIST", checklist = emptyList())
        mockMvc.perform(
            post("/teacher/homework").header("Authorization", auth(teacher.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(bad))
        ).andExpect(status().isBadRequest)

        // archive via PUT honors isActive=false (soft delete)
        val created = hwRequest("hw_archive_1", classId, assigned = listOf(student.user.id))
        upsert(teacher, created)
        val archived = created.copy(isActive = false)
        mockMvc.perform(
            put("/teacher/homework/hw_archive_1").header("Authorization", auth(teacher.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(archived))
        ).andExpect(status().isOk)
        val after = mockMvc.perform(
            get("/homework").header("Authorization", auth(student.sessionToken!!))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        check(objectMapper.readValue(after, Array<StudentHomeworkPayload>::class.java).none { it.id == "hw_archive_1" })
    }

    private fun qsetRequest(
        id: String,
        classId: String,
        mode: String,
        studentId: String,
        dueAgoMs: Long = 0L,
    ): HomeworkUpsertRequest = HomeworkUpsertRequest(
        id = id, classId = classId, title = "Question set practice",
        description = "Answer the auto-graded questions below and check your score.",
        subject = "MATHEMATICS", gradeLevel = 3,
        dueDate = System.currentTimeMillis() + (24L * 3600 * 1000) - dueAgoMs,
        submissionType = "EXAM_QUESTION_SET", gradingMode = mode,
        assignedStudentIds = listOf(studentId),
        questions = listOf(
            com.afrithecus.brainbox.api.homework.web.HomeworkQuestionRequest(
                text = "2+2?", type = "MCQ", options = listOf("3", "4"), correctAnswer = "4", points = 2,
            ),
            com.afrithecus.brainbox.api.homework.web.HomeworkQuestionRequest(
                text = "3+3?", type = "MCQ", options = listOf("5", "6"), correctAnswer = "6", points = 3,
            ),
            com.afrithecus.brainbox.api.homework.web.HomeworkQuestionRequest(
                text = "1+1?", type = "MCQ", options = listOf("2", "3"), correctAnswer = "2", points = 1,
            ),
        ),
    )

    @Test
    fun `server-synced drafts survive and are deleted independently`() {
        val host = signupStudent("0775000023", "HW High")
        val teacher = newTeacher(host.user.schoolId!!, "0775777005")
        val payload = """{"id":"hw_draft_sync","title":"Incomplete draft","description":"Still writing"}"""
        mockMvc.perform(
            post("/teacher/homework/drafts").header("Authorization", auth(teacher.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"id":"hw_draft_sync","payload":${objectMapper.writeValueAsString(payload)}}""")
        ).andExpect(status().isOk)
        val list = mockMvc.perform(
            get("/teacher/homework/drafts").header("Authorization", auth(teacher.sessionToken!!))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        check(list.contains("hw_draft_sync"))
        mockMvc.perform(
            delete("/teacher/homework/drafts/hw_draft_sync").header("Authorization", auth(teacher.sessionToken!!))
        ).andExpect(status().isNoContent)
    }

    @Test
    fun `class filter and reminder authorization are scoped to the roster`() {
        val host = signupStudent("0775000020", "HW High")
        val teacher = newTeacher(host.user.schoolId!!, "0775777004")
        val student = signupStudent("0775000021", "HW High")
        val outsider = signupStudent("0775000022", "HW High")
        val classId = createClass(teacher, listOf(student))
        upsert(teacher, hwRequest("hw_scope_1", classId, assigned = emptyList()))

        val filtered = objectMapper.readValue(
            mockMvc.perform(
                get("/teacher/homework?classId=$classId").header("Authorization", auth(teacher.sessionToken!!))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            Array<HomeworkPayload>::class.java,
        )
        check(filtered.size == 1 && filtered.single().id == "hw_scope_1")

        mockMvc.perform(
            post("/teacher/homework/hw_scope_1/remind/${outsider.user.id}")
                .header("Authorization", auth(teacher.sessionToken!!))
        ).andExpect(status().isBadRequest)
    }

    @Test
    fun `linked exam question set grades from the real exam submission`() {
        val host = signupStudent("0775000030", "HW High")
        val teacher = newTeacher(host.user.schoolId!!, "0775777006")
        val student = signupStudent("0775000031", "HW High")
        val classId = createClass(teacher, listOf(student))

        val examBody = """
            {"id":"exam_link_1","examType":"QUIZ","classId":"$classId","title":"Fractions Quiz",
             "subject":"MATHEMATICS","gradeLevel":3,"durationMinutes":30,"totalPoints":2,"difficulty":3,
             "questions":[{"id":"q1","questionText":"2+2?","questionType":"MCQ","points":2,
                           "options":["3","4"],"correctAnswer":"4"}],
             "isPublished":true,"scope":"SCHOOL_GRADE_CLASS","term":"TERM_1"}
        """.trimIndent()
        val examJson = objectMapper.readTree(
            mockMvc.perform(
                post("/teacher/exams").header("Authorization", auth(teacher.sessionToken!!))
                    .contentType(MediaType.APPLICATION_JSON).content(examBody)
            ).andExpect(status().isOk).andReturn().response.contentAsString
        )
        val serverExamId = examJson.get("serverId").asString()
        check(serverExamId.isNotBlank())

        // The published quiz is in the learner's Quizzes tab and the learning hub.
        val quizTab = mockMvc.perform(
            get("/exams/hub/list?tab=quizzes").header("Authorization", auth(student.sessionToken!!))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        check(quizTab.contains(serverExamId))
        val hubSearch = objectMapper.readTree(
            mockMvc.perform(
                get("/learning/search?q=Fractions").header("Authorization", auth(student.sessionToken!!))
            ).andExpect(status().isOk).andReturn().response.contentAsString
        )
        var quizPostId: String? = null
        for (node in hubSearch) {
            if (node.get("title")?.asString() == "Fractions Quiz") {
                quizPostId = node.get("id")?.asString()
                break
            }
        }
        check(quizPostId != null)
        val quizContent = mockMvc.perform(
            get("/learning/post/$quizPostId/content").header("Authorization", auth(student.sessionToken!!))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        check(quizContent.contains("answersWithheld"))
        check(!quizContent.contains("correctAnswer"))

        val session = objectMapper.readTree(
            mockMvc.perform(get("/exams/$serverExamId/session").header("Authorization", auth(student.sessionToken!!)))
                .andExpect(status().isOk).andReturn().response.contentAsString
        )
        val questionId = session.get("questions").get(0).get("id").asString()
        mockMvc.perform(
            post("/exams/$serverExamId/session/submit").header("Authorization", auth(student.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"$questionId":"4"}""")
        ).andExpect(status().isOk)

        val linkedHomework = HomeworkUpsertRequest(
            id = "hw_link_1",
            classId = classId,
            title = "Fractions quiz homework",
            description = "Complete the linked fractions quiz and submit here.",
            subject = "MATHEMATICS",
            gradeLevel = 3,
            dueDate = System.currentTimeMillis() + 24L * 3600 * 1000,
            submissionType = "EXAM_QUESTION_SET",
            relatedExamId = serverExamId,
            gradingMode = "AUTO_IMMEDIATE",
            assignedStudentIds = listOf(student.user.id),
        )
        upsert(teacher, linkedHomework)

        // A targeted homework carries its learner audience onto the linked quiz so the
        // rest of the class cannot see or start it.
        val linkedExam = examRepository.findById(UUID.fromString(serverExamId)).orElseThrow()
        check(linkedExam.assignedStudentIds!!.contains(student.user.id.toString())) {
            "the targeted homework must target its linked exam"
        }

        val submitted = objectMapper.readValue(
            mockMvc.perform(
                post("/homework/hw_link_1/submit").header("Authorization", auth(student.sessionToken!!))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("""{"clientSubmissionId":"sub_link_1"}""")
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            StudentHomeworkPayload::class.java,
        )
        check(submitted.status == "GRADED")
        check(submitted.grade == 100)
        check(submitted.linkedExam?.percentage == 100)
    }

    @Test
    fun `legacy post_exam publish shim publishes a quiz draft`() {
        val host = signupStudent("0775000032", "HW High")
        val teacher = newTeacher(host.user.schoolId!!, "0775777007")
        val student = signupStudent("0775000033", "HW High")
        val classId = createClass(teacher, listOf(student))
        val examBody = """
            {"id":"exam_legacy_1","examType":"QUIZ","classId":"$classId","title":"Legacy Quiz",
             "subject":"MATHEMATICS","gradeLevel":3,"durationMinutes":20,"totalPoints":1,"difficulty":2,
             "questions":[{"id":"q1","questionText":"1+1?","questionType":"MCQ","points":1,
                           "options":["1","2"],"correctAnswer":"2"}],
             "isPublished":false,"scope":"SCHOOL_GRADE_CLASS","term":"TERM_1"}
        """.trimIndent()
        mockMvc.perform(
            post("/teacher/exams").header("Authorization", auth(teacher.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON).content(examBody)
        ).andExpect(status().isOk)
        mockMvc.perform(
            post("/teacher/content/material/post_exam_legacy_1/publish")
                .header("Authorization", auth(teacher.sessionToken!!))
        ).andExpect(status().isOk)
        val quizTab = mockMvc.perform(
            get("/exams/hub/list?tab=quizzes").header("Authorization", auth(student.sessionToken!!))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        check(quizTab.contains("Legacy Quiz"))
    }

    @Test
    fun `question set auto grades immediately and post completion`() {
        val host = signupStudent("0775000010", "HW High")
        val teacher = newTeacher(host.user.schoolId!!, "0775777003")
        val student = signupStudent("0775000011", "HW High")
        val classId = createClass(teacher, listOf(student))

        // AUTO_IMMEDIATE
        val immediate = qsetRequest("hw_q1", classId, "AUTO_IMMEDIATE", student.user.id)
        val createdBody = upsert(teacher, immediate)
        val created = objectMapper.readValue(createdBody, HomeworkPayload::class.java)
        check(created.questions?.size == 3)
        check(createdBody.contains("correctAnswer")) // teacher keeps keys

        // An older client (Android) edits without sending questions; the stored set
        // must survive instead of being deleted and recreated.
        val androidEditResponse = mockMvc.perform(
            put("/teacher/homework/hw_q1").header("Authorization", auth(teacher.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(immediate.copy(questions = null)))
        ).andReturn().response
        check(androidEditResponse.status == 200) { androidEditResponse.contentAsString }
        val afterAndroidEdit = objectMapper.readValue(
            mockMvc.perform(get("/teacher/homework/hw_q1").header("Authorization", auth(teacher.sessionToken!!)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            HomeworkPayload::class.java,
        )
        check(afterAndroidEdit.questions?.size == 3)

        // Student payload exposes the type and sanitized questions, never keys.
        val studentDetailRaw = mockMvc.perform(
            get("/homework/hw_q1").header("Authorization", auth(student.sessionToken!!))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        check(!studentDetailRaw.contains("correctAnswer"))
        check(!studentDetailRaw.contains("explanation"))
        val studentDetail = objectMapper.readValue(studentDetailRaw, StudentHomeworkPayload::class.java)
        check(studentDetail.type == "EXAM_QUESTION_SET")
        check(studentDetail.status == "PENDING")
        check(studentDetail.questions?.size == 3)
        check(studentDetail.questions!!.any { it.text.startsWith("2+2") })

        // answers reference the real question ids; all correct -> 100%
        val answers = mutableMapOf<String, String>()
        created.questions!!.forEach { answers[it.id] = if (it.text.startsWith("2+2")) "4" else if (it.text.startsWith("3+3")) "6" else "2" }
        val submitBody = """{"answers":${objectMapper.writeValueAsString(answers)},"clientSubmissionId":"sub_q1"}"""
        val after = objectMapper.readValue(
            mockMvc.perform(
                post("/homework/hw_q1/submit").header("Authorization", auth(student.sessionToken!!))
                    .contentType(MediaType.APPLICATION_JSON).content(submitBody)
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            StudentHomeworkPayload::class.java,
        )
        check(after.status == "GRADED")
        check(after.grade == 100)
        check(after.clientSubmissionId == "sub_q1")
        // Replaying the same attempt is an idempotent no-op.
        mockMvc.perform(
            post("/homework/hw_q1/submit").header("Authorization", auth(student.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON).content(submitBody)
        ).andExpect(status().isOk)

        // AUTO_POST_COMPLETION with a past due date reveals on read
        val pastDue = qsetRequest("hw_q2", classId, "AUTO_POST_COMPLETION", student.user.id, dueAgoMs = 48L * 3600 * 1000)
        val q2created = objectMapper.readValue(upsert(teacher, pastDue), HomeworkPayload::class.java)
        val answersWrong = mutableMapOf<String, String>()
        q2created.questions!!.forEach { answersWrong[it.id] = "wrong" }
        mockMvc.perform(
            post("/homework/hw_q2/submit").header("Authorization", auth(student.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"answers":${objectMapper.writeValueAsString(answersWrong)}}""")
        ).andExpect(status().isOk)
        val revealedPayload = objectMapper.readValue(
            mockMvc.perform(get("/homework/hw_q2").header("Authorization", auth(student.sessionToken!!)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            StudentHomeworkPayload::class.java,
        )
        check(revealedPayload.status == "GRADED")
        check(revealedPayload.grade == 0)
    }

    @Test
    fun `homework echoes an explicit term and defaults from the creation month`() {
        val host = signupStudent("0775000020", "HW High")
        val teacher = newTeacher(host.user.schoolId!!, "0775777004")
        val student = signupStudent("0775000021", "HW High")
        val classId = createClass(teacher, listOf(student))

        val explicit = objectMapper.readValue(
            upsert(teacher, hwRequest("hw_t1", classId, term = ExamTerm.TERM_2)),
            HomeworkPayload::class.java,
        )
        check(explicit.term == ExamTerm.TERM_2)

        val derived = objectMapper.readValue(
            upsert(teacher, hwRequest("hw_t2", classId)),
            HomeworkPayload::class.java,
        )
        val expected = when (java.time.LocalDate.now(java.time.ZoneOffset.UTC).monthValue) {
            1, 2, 3, 4 -> ExamTerm.TERM_1
            5, 6, 7, 8 -> ExamTerm.TERM_2
            else -> ExamTerm.TERM_3
        }
        check(derived.term == expected)
    }

    @Test
    fun `bulk grading, archive and the attachment guard`() {
        val host = signupStudent("0775000030", "HW High")
        val teacher = newTeacher(host.user.schoolId!!, "0775777005")
        val s1 = signupStudent("0775000031", "HW High")
        val s2 = signupStudent("0775000032", "HW High")
        val classId = createClass(teacher, listOf(s1, s2))
        upsert(teacher, hwRequest("hw_bulk", classId))

        listOf(s1, s2).forEach { s ->
            mockMvc.perform(
                post("/homework/hw_bulk/submit").header("Authorization", auth(s.sessionToken!!))
                    .contentType(MediaType.APPLICATION_JSON).content("""{"submissionText":"answer"}""")
            ).andExpect(status().isOk)
        }
        val subs = objectMapper.readValue(
            mockMvc.perform(
                get("/teacher/homework/hw_bulk/submissions").header("Authorization", auth(teacher.sessionToken!!))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            Array<SubmissionPayload>::class.java,
        )
        check(subs.size == 2)
        check(subs.all { it.status == "SUBMITTED" && !it.isGraded })

        val bulkBody = objectMapper.writeValueAsString(
            subs.map { mapOf("submissionId" to it.id, "grade" to 90, "feedback" to "Nice") }
        )
        val graded = objectMapper.readValue(
            mockMvc.perform(
                post("/teacher/homework/hw_bulk/grade-bulk").header("Authorization", auth(teacher.sessionToken!!))
                    .contentType(MediaType.APPLICATION_JSON).content(bulkBody)
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            Array<SubmissionPayload>::class.java,
        )
        check(graded.size == 2)
        check(graded.all { it.status == "GRADED" && it.isGraded && it.grade == 90 })

        // A stale offline replay must not overwrite the newer server grade.
        val stale = objectMapper.writeValueAsString(
            listOf(mapOf("submissionId" to subs.first().id, "grade" to 10, "clientTimestamp" to 1L))
        )
        val afterStale = objectMapper.readValue(
            mockMvc.perform(
                post("/teacher/homework/hw_bulk/grade-bulk").header("Authorization", auth(teacher.sessionToken!!))
                    .contentType(MediaType.APPLICATION_JSON).content(stale)
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            Array<SubmissionPayload>::class.java,
        )
        check(afterStale.single().grade == 90)

        // Archive closes the homework without deleting submissions.
        mockMvc.perform(
            post("/teacher/homework/hw_bulk/archive").header("Authorization", auth(teacher.sessionToken!!))
        ).andExpect(status().isNoContent)
        check(
            objectMapper.readValue(
                mockMvc.perform(get("/teacher/homework").header("Authorization", auth(teacher.sessionToken!!)))
                    .andExpect(status().isOk).andReturn().response.contentAsString,
                Array<HomeworkPayload>::class.java,
            ).none { it.id == "hw_bulk" }
        )

        // Attachment guard: text accepted, zip rejected.
        mockMvc.perform(
            multipart("/homework/attachments")
                .file(MockMultipartFile("file", "note.txt", "text/plain", "working".toByteArray()))
                .header("Authorization", auth(s1.sessionToken!!))
        ).andExpect(status().isOk)
        mockMvc.perform(
            multipart("/homework/attachments")
                .file(MockMultipartFile("file", "bad.zip", "application/zip", ByteArray(16)))
                .header("Authorization", auth(s1.sessionToken!!))
        ).andExpect(status().isBadRequest)
    }

    @Test
    fun `specialized homework targets named learners and requires a focus reason`() {
        val host = signupStudent("0775000100", "HW High")
        val teacher = newTeacher(host.user.schoolId!!, "0775777100")
        val student1 = signupStudent("0775000101", "HW High")
        val student2 = signupStudent("0775000102", "HW High")
        val classId = createClass(teacher, listOf(student1, student2))

        // The default create path stays REGULAR with no focus reason.
        val regular = objectMapper.readValue(
            upsert(teacher, hwRequest("hw_reg_1", classId)),
            HomeworkPayload::class.java,
        )
        check(regular.kind == "REGULAR")
        check(regular.specializationReason == null)

        // A valid specialized assignment round-trips its kind, reason and targets and
        // is forced to class scope even when the client asks for a wider scope.
        val specBody = upsert(
            teacher,
            hwRequest(
                "hw_spec_1", classId,
                assigned = listOf(student1.user.id),
                kind = "SPECIALIZED",
                specializationReason = "Remedial fractions focus for the two learners below mastery",
                scope = "SCHOOL_GRADE",
            ),
        )
        val spec = objectMapper.readValue(specBody, HomeworkPayload::class.java)
        check(spec.kind == "SPECIALIZED")
        check(spec.specializationReason!!.startsWith("Remedial fractions"))
        check(spec.assignedStudentIds == listOf(student1.user.id))
        check(spec.scope == "SCHOOL_GRADE_CLASS")

        // The teacher list carries the kind so the Specialized tab can filter it.
        val listed = objectMapper.readValue(
            mockMvc.perform(get("/teacher/homework").header("Authorization", auth(teacher.sessionToken!!)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<HomeworkPayload>::class.java,
        )
        check(listed.single { it.id == "hw_spec_1" }.kind == "SPECIALIZED")
        check(listed.single { it.id == "hw_reg_1" }.kind == "REGULAR")

        // Older clients (pre-V27 Android/web) omit kind + specializationReason on edit:
        // the stored kind, reason and targets must survive instead of downgrading.
        val legacyEdit = hwRequest("hw_spec_1", classId, title = "Fractions booster (edited)").copy(
            kind = null,
            assignedStudentIds = null,
            specializationReason = null,
        )
        val edited = objectMapper.readValue(upsert(teacher, legacyEdit), HomeworkPayload::class.java)
        check(edited.kind == "SPECIALIZED")
        check(edited.specializationReason!!.startsWith("Remedial fractions"))
        check(edited.assignedStudentIds == listOf(student1.user.id))

        // The targeted learner still receives a normal homework of its submission type.
        val mineRaw = mockMvc.perform(get("/homework").header("Authorization", auth(student1.sessionToken!!)))
            .andExpect(status().isOk).andReturn().response.contentAsString
        val mine = objectMapper.readValue(mineRaw, Array<StudentHomeworkPayload>::class.java)
        check(mine.any { it.id == "hw_spec_1" })
        check(mine.none { it.id == "hw_spec_1" && it.type != "FREE_TEXT" })
        // Learner payloads never expose the targeting list of other learners.
        check(!mineRaw.contains("assignedStudentIds")) {
            "StudentHomeworkPayload must not expose assignedStudentIds"
        }

        // Publishing without targeted learners is refused.
        mockMvc.perform(
            post("/teacher/homework").header("Authorization", auth(teacher.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                    hwRequest("hw_spec_2", classId, kind = "SPECIALIZED", specializationReason = "Remedial fractions focus")
                ))
        ).andExpect(status().isBadRequest)

        // A too-short focus reason is refused.
        mockMvc.perform(
            post("/teacher/homework").header("Authorization", auth(teacher.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(
                    hwRequest("hw_spec_3", classId, assigned = listOf(student1.user.id), kind = "SPECIALIZED", specializationReason = "bad")
                ))
        ).andExpect(status().isBadRequest)

        // Unknown kinds are refused.
        mockMvc.perform(
            post("/teacher/homework").header("Authorization", auth(teacher.sessionToken!!))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(hwRequest("hw_spec_4", classId, assigned = listOf(student1.user.id), kind = "WAT")))
        ).andExpect(status().isBadRequest)

        // A draft may be incomplete: the teacher is still building the intervention.
        val draft = objectMapper.readValue(
            upsert(teacher, hwRequest("hw_spec_draft", classId, kind = "SPECIALIZED", isDraft = true)),
            HomeworkPayload::class.java,
        )
        check(draft.isDraft)
        check(draft.kind == "SPECIALIZED")
        check(draft.specializationReason == null)
    }

    private companion object {
        val nextTeacher = AtomicInteger(0)
    }
}

