package com.afrithecus.brainbox.api.traditional

import com.afrithecus.brainbox.api.auth.web.AuthResponse
import com.afrithecus.brainbox.api.classes.entity.ClassMembershipEntity
import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.identity.entity.SchoolEntity
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubRole
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.traditional.entity.TraditionalConfirmationEntity
import com.afrithecus.brainbox.api.traditional.entity.TraditionalEditRequestEntity
import com.afrithecus.brainbox.api.traditional.entity.TraditionalExamEntity
import com.afrithecus.brainbox.api.traditional.entity.TraditionalExamSubjectEntity
import com.afrithecus.brainbox.api.traditional.entity.TraditionalMarkEntity
import com.afrithecus.brainbox.api.traditional.model.ExamTerm
import com.afrithecus.brainbox.api.traditional.model.TraditionalEditStatus
import com.afrithecus.brainbox.api.traditional.model.TraditionalExamStatus
import com.afrithecus.brainbox.api.traditional.model.TraditionalSubjectType
import com.afrithecus.brainbox.api.traditional.repository.TraditionalEditRequestRepository
import com.afrithecus.brainbox.api.traditional.repository.TraditionalExamRepository
import com.afrithecus.brainbox.api.traditional.repository.TraditionalExamSubjectRepository
import com.afrithecus.brainbox.api.traditional.repository.TraditionalMarkRepository
import com.afrithecus.brainbox.api.traditional.web.CaptureSummaryDto
import com.afrithecus.brainbox.api.traditional.web.EditRequestDto
import com.afrithecus.brainbox.api.traditional.web.MarkEntryDto
import com.afrithecus.brainbox.api.traditional.web.TraditionalExamDto
import org.junit.jupiter.api.BeforeEach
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
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.util.UUID
import java.time.Instant

/**
 * Findings "EXAM SESSION": the server, not the UI, enforces who sees what —
 *  - a class-owning non-coordinator only sees their own class in the capture summary
 *    (`ownClassOnly`, scoped totals/classes);
 *  - "remind teachers" is a coordinator action;
 *  - a plain class-owning teacher may request a score edit, a coordinator may not;
 *  - score limits answer an actionable 400.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class TraditionalExamScopeWebTests(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val objectMapper: ObjectMapper,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val schoolRepository: SchoolRepository,
    @Autowired private val classRepository: TeacherClassRepository,
    @Autowired private val membershipRepository: ClassMembershipRepository,
    @Autowired private val examRepository: TraditionalExamRepository,
    @Autowired private val subjectRepository: TraditionalExamSubjectRepository,
    @Autowired private val markRepository: TraditionalMarkRepository,
    @Autowired private val editRequestRepository: TraditionalEditRequestRepository,
    @Autowired private val confirmationRepository: com.afrithecus.brainbox.api.traditional.repository.TraditionalConfirmationRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
) {
    private lateinit var school: SchoolEntity
    private lateinit var coordinator: UserEntity
    private lateinit var classTeacher: UserEntity
    private lateinit var ownClass: TeacherClassEntity
    private lateinit var otherClass: TeacherClassEntity
    private lateinit var ownLearner: UserEntity
    private lateinit var otherLearner: UserEntity
    private lateinit var exam: TraditionalExamEntity

    private fun teacher(name: String, phone: String, subRole: SubRole?, grade: String?): UserEntity =
        userRepository.save(UserEntity().apply {
            this.name = name
            phoneNumber = phone
            email = phone + "@examscope.test"
            passwordHash = passwordEncoder.encode("password123") ?: error("encode")
            role = Role.TEACHER
            this.subRole = subRole
            schoolId = school.id
            gradeLevel = grade
            isActive = true
            isVerified = true
        })

    private fun learner(name: String, phone: String, grade: String, classId: UUID): UserEntity {
        val entity = userRepository.save(UserEntity().apply {
            this.name = name
            phoneNumber = phone
            email = phone + "@examscope.learner"
            passwordHash = passwordEncoder.encode("password123") ?: error("encode")
            role = Role.STUDENT
            schoolId = school.id
            gradeLevel = grade
            isActive = true
            isVerified = true
        })
        membershipRepository.save(ClassMembershipEntity().apply { this.classId = classId; studentId = entity.id })
        return entity
    }

    private fun token(entity: UserEntity): String {
        val body = mockMvc.perform(
            post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"identifier\":\"" + entity.phoneNumber + "\",\"password\":\"password123\"}")
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(body, AuthResponse::class.java).sessionToken!!
    }

    private fun summary(token: String): CaptureSummaryDto {
        val body = mockMvc.perform(
            get("/traditional/exams/" + exam.id + "/capture-summary").header("Authorization", "Bearer " + token),
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(body, CaptureSummaryDto::class.java)
    }

    @BeforeEach
    fun setUp() {
        school = schoolRepository.save(SchoolEntity().apply { name = "Alliance High School"; isActive = true })
        coordinator = teacher("Grade 5 Coordinator", "0755500001", SubRole.GRADE_COORDINATOR, "Grade 5")
        classTeacher = teacher("Class Teacher", "0755500002", null, "Grade 5")
        ownClass = classRepository.save(TeacherClassEntity().apply {
            teacherUserId = classTeacher.id; schoolId = school.id; name = "Buffalo"; gradeLevel = "Grade 5"; subject = "Mathematics"; isActive = true
        })
        otherClass = classRepository.save(TeacherClassEntity().apply {
            teacherUserId = coordinator.id; schoolId = school.id; name = "Lion"; gradeLevel = "Grade 5"; subject = "Mathematics"; isActive = true
        })
        ownLearner = learner("Own Learner", "0755500010", "Grade 5", ownClass.id)
        otherLearner = learner("Other Learner", "0755500011", "Grade 5", otherClass.id)
        exam = examRepository.save(TraditionalExamEntity().apply {
            title = "Grade 5 End Term"
            term = ExamTerm.TERM_2
            gradeLevel = "Grade 5"
            year = 2026
            status = TraditionalExamStatus.CONFIRMED
            maxScore = 100
            autoGenerated = false
            schoolId = school.id
            createdBy = coordinator.id
        })
        subjectRepository.save(TraditionalExamSubjectEntity().apply {
            examId = exam.id
            subjectId = "MAT"
            name = "Mathematics"
            maxScore = 100
            subjectType = TraditionalSubjectType.SINGLE
        })
    }

    @Test
    fun `a class teacher sees only their own class in the capture summary`() {
        val mine = summary(token(classTeacher))
        check(mine.ownClassOnly) { "class teacher summary was not scoped" }
        check(mine.classes.map { it.classTag } == listOf("Buffalo")) { "classes=" + mine.classes.map { it.classTag } }
        check(mine.totalStudents == 1) { "total=" + mine.totalStudents }
        check(mine.sessionTotalStudents == 2) { "session total must span both classes: " + mine.sessionTotalStudents }

        val coordinators = summary(token(coordinator))
        check(!coordinators.ownClassOnly)
        check(coordinators.classes.map { it.classTag }.toSet() == setOf("Buffalo", "Lion"))
        check(coordinators.totalStudents == 2)
        check(coordinators.sessionTotalStudents == 2)
    }

    @Test
    fun `only a coordinator can remind teachers`() {
        mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/remind/" + classTeacher.id)
                .header("Authorization", "Bearer " + token(classTeacher)),
        ).andExpect(status().isForbidden)
        mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/remind/" + classTeacher.id)
                .header("Authorization", "Bearer " + token(coordinator)),
        ).andExpect(status().isNoContent)
    }

    @Test
    fun `a class teacher can read their own roster in read-only status mode`() {
        mockMvc.perform(
            get("/traditional/exams/" + exam.id + "/students")
                .param("grade", "Buffalo")
                .param("readOnly", "true")
                .header("Authorization", "Bearer " + token(classTeacher)),
        ).andExpect(status().isOk)
    }

    @Test
    fun `a plain class-owning teacher can request an edit and both queues see it`() {
        // A stored mark the teacher is asking to correct (oldScore must match it).
        markRepository.save(TraditionalMarkEntity().apply {
            examId = exam.id
            studentId = ownLearner.id
            subjectId = "MAT"
            rawScore = 40
            percentage = 40.0
            confirmedByTeacher = true
        })
        val body = mapOf(
            "id" to "er_" + UUID.randomUUID(),
            "examId" to exam.id.toString(),
            "teacherId" to "",
            "studentId" to ownLearner.id.toString(),
            "subjectId" to "MAT",
            "oldScore" to 40,
            "newScore" to 55,
            "reason" to "Mark captured against the wrong learner",
            "status" to "PENDING",
            "createdAt" to System.currentTimeMillis(),
        )
        val teacherToken = token(classTeacher)
        val created = objectMapper.readValue(
            mockMvc.perform(
                post("/traditional/exams/" + exam.id + "/edit-requests")
                    .header("Authorization", "Bearer " + teacherToken)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(body)),
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            EditRequestDto::class.java,
        )
        check(created.status == TraditionalEditStatus.PENDING) { "status=" + created.status }

        // The request is visible to the teacher's own queue and the coordinator's queue.
        fun queue(token: String): List<EditRequestDto> {
            val json = mockMvc.perform(get("/traditional/edit-requests").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk).andReturn().response.contentAsString
            return objectMapper.readValue(json, Array<EditRequestDto>::class.java).toList()
        }
        check(queue(teacherToken).any { it.id == created.id })
        check(queue(token(coordinator)).any { it.id == created.id })
    }

    @Test
    fun `a score above the subject limit answers an actionable bad request`() {
        // The class teacher may capture the OTHER class (F7 only forbids their own class).
        val entry = MarkEntryDto(
            studentId = otherLearner.id.toString(),
            subjectId = "MAT",
            rawScore = 120,
            classId = otherClass.id.toString(),
        )
        val response = mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/marks")
                .header("Authorization", "Bearer " + token(classTeacher))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(listOf(entry))),
        ).andExpect(status().isBadRequest).andReturn().response.contentAsString
        check(response.contains("Mathematics")) { "message=" + response }
        check(response.contains("between 0 and 100")) { "message=" + response }
        check(response.contains("120")) { "message=" + response }
    }

    @Test
    fun `an ordinary class teacher is locked to one class per capture session`() {
        val teacherToken = token(classTeacher)
        val lion = MarkEntryDto(otherLearner.id.toString(), "MAT", 55, classId = otherClass.id.toString())
        mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/marks")
                .header("Authorization", "Bearer " + teacherToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(listOf(lion))),
        ).andExpect(status().isOk)

        // The lock is surfaced so the client can restore it after a refresh.
        val classesJson = mockMvc.perform(
            get("/traditional/exams/" + exam.id + "/capture-classes")
                .header("Authorization", "Bearer " + teacherToken),
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val classes = objectMapper.readTree(classesJson)
        check(classes.any { it.get("lockedClassName")?.asString() == "Lion" }) { "classes=" + classesJson }
        // The summary follows the register being captured, not the teacher's own class.
        check(summary(teacherToken).classes.map { it.classTag } == listOf("Lion")) {
            "summary must scope to the bound class: " + summary(teacherToken).classes.map { it.classTag }
        }

        // A third class in the same grade is refused while the session is locked to Lion.
        val otherOwner = teacher("Other Class Owner", "0755500013", null, "Grade 5")
        val tiger = classRepository.save(TeacherClassEntity().apply {
            teacherUserId = otherOwner.id; schoolId = school.id; name = "Tiger"; gradeLevel = "Grade 5"; subject = "Mathematics"; isActive = true
        })
        val tigerLearner = learner("Tiger Learner", "0755500012", "Grade 5", tiger.id)
        val switched = MarkEntryDto(tigerLearner.id.toString(), "MAT", 60, classId = tiger.id.toString())
        val refused = mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/marks")
                .header("Authorization", "Bearer " + teacherToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(listOf(switched))),
        ).andExpect(status().isConflict).andReturn().response.contentAsString
        check(refused.contains("locked")) { "message=" + refused }

        // A coordinator may not capture their own class: Lion belongs to the coordinator.
        val coordinatorToken = token(coordinator)
        val ownRefused = mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/marks")
                .header("Authorization", "Bearer " + coordinatorToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(listOf(lion))),
        ).andExpect(status().isForbidden).andReturn().response.contentAsString
        check(ownRefused.contains("own class")) { "message=" + ownRefused }

        // They capture another class instead and are locked to it like every teacher.
        mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/marks")
                .header("Authorization", "Bearer " + coordinatorToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(listOf(switched))),
        ).andExpect(status().isOk)
        val buffalo = MarkEntryDto(ownLearner.id.toString(), "MAT", 50, classId = ownClass.id.toString())
        mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/marks")
                .header("Authorization", "Bearer " + coordinatorToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(listOf(buffalo))),
        ).andExpect(status().isConflict)
    }

    @Test
    fun `the class selector never lists the caller's own class`() {
        val body = mockMvc.perform(
            get("/traditional/exams/" + exam.id + "/capture-classes")
                .header("Authorization", "Bearer " + token(classTeacher)),
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val rows = objectMapper.readTree(body)
        check(rows.none { it.get("name")?.asString() == "Buffalo" }) {
            "own class must not be selectable: " + body
        }
        check(rows.any { it.get("name")?.asString() == "Lion" && it.get("allowed")?.asBoolean() == true }) {
            "another class in the same grade must stay selectable: " + body
        }
    }

    @Test
    fun `the class selector also hides a coordinator's own class`() {
        val body = mockMvc.perform(
            get("/traditional/exams/" + exam.id + "/capture-classes")
                .header("Authorization", "Bearer " + token(coordinator)),
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val rows = objectMapper.readTree(body)
        check(rows.none { it.get("name")?.asString() == "Lion" }) {
            "a coordinator must not capture their own class: " + body
        }
        check(rows.any { it.get("name")?.asString() == "Buffalo" && it.get("allowed")?.asBoolean() == true }) {
            "another class in the same grade must stay selectable: " + body
        }
    }

    @Test
    fun `class binding refuses the coordinator's own class and blocks a second class`() {
        val otherOwner = teacher("Bind Owner", "0755500014", null, "Grade 5")
        exam.status = TraditionalExamStatus.IN_PROGRESS
        examRepository.save(exam)
        val tiger = classRepository.save(TeacherClassEntity().apply {
            teacherUserId = otherOwner.id; schoolId = school.id; name = "Tiger"; gradeLevel = "Grade 5"; subject = "Mathematics"; isActive = true
        })
        val coordinatorToken = token(coordinator)
        // Lion is the coordinator's own class: it cannot be bound or captured.
        mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/capture-class")
                .header("Authorization", "Bearer " + coordinatorToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"classId\":\"" + otherClass.id + "\"}"),
        ).andExpect(status().isForbidden)

        // A coordinator captures another teacher's register instead.
        mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/capture-class")
                .header("Authorization", "Bearer " + coordinatorToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"classId\":\"" + tiger.id + "\"}"),
        ).andExpect(status().isOk)

        // The bound class is surfaced so the submissions page offers Capture on it.
        check(summary(coordinatorToken).boundClassTag == "Tiger") {
            "bound class not exposed: " + summary(coordinatorToken).boundClassTag
        }

        // The same coordinator cannot switch to a second class in one session.
        mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/capture-class")
                .header("Authorization", "Bearer " + coordinatorToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"classId\":\"" + ownClass.id + "\"}"),
        ).andExpect(status().isConflict)

        // Another teacher sees the named conflict for the class the coordinator now holds.
        val conflict = mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/capture-class")
                .header("Authorization", "Bearer " + token(classTeacher))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"classId\":\"" + tiger.id + "\"}"),
        ).andExpect(status().isConflict).andReturn().response.contentAsString
        check(conflict.contains("Grade 5 Coordinator")) { "conflict must name the holder: " + conflict }

        // The captured class list hides the class held by the coordinator.
        val classes = objectMapper.readTree(
            mockMvc.perform(
                get("/traditional/exams/" + exam.id + "/capture-classes")
                    .header("Authorization", "Bearer " + token(classTeacher)),
            ).andExpect(status().isOk).andReturn().response.contentAsString,
        )
        check(classes.none { it.get("name")?.asString() == "Tiger" && it.get("allowed")?.asBoolean() == true }) { "taken class still selectable: " + classes }
    }


    @Test
    fun `a teacher can request a learner with no previous scores`() {
        exam.status = TraditionalExamStatus.CONFIRMED
        examRepository.save(exam)
        val body = mapOf(
            "studentIds" to listOf(ownLearner.id.toString()),
            "reason" to "No previous score was captured",
        )
        val rows = objectMapper.readValue(
            mockMvc.perform(
                post("/traditional/exams/" + exam.id + "/edit-requests/batch")
                    .header("Authorization", "Bearer " + token(classTeacher))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(body)),
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            Array<EditRequestDto>::class.java,
        )
        check(rows.size == 1 && rows[0].studentId == ownLearner.id.toString()) { "no-score request rejected: ${rows.size}" }
    }

    @Test
    fun `a class teacher confirmation increments the coordinator class submission count`() {
        mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/confirm")
                .param("grade", "Grade 5")
                .header("Authorization", "Bearer " + token(classTeacher)),
        ).andExpect(status().isNoContent)

        val coordinatorView = objectMapper.readValue(
            mockMvc.perform(get("/traditional/exams/" + exam.id).header("Authorization", "Bearer " + token(coordinator)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            TraditionalExamDto::class.java,
        )
        check(coordinatorView.submittedClassCount == 1) {
            "class teacher submission not counted: " + coordinatorView.submittedClassCount + "/" + coordinatorView.totalClassCount
        }
        check(coordinatorView.totalClassCount == 2) { "total classes=" + coordinatorView.totalClassCount }
        // The count is aggregate progress; the coordinator has not submitted anything.
        check(!coordinatorView.confirmedByMe) { "coordinator inherited the class teacher's submission" }

        val teacherView = objectMapper.readValue(
            mockMvc.perform(get("/traditional/exams/" + exam.id).header("Authorization", "Bearer " + token(classTeacher)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            TraditionalExamDto::class.java,
        )
        check(teacherView.confirmedByMe) { "class teacher's own submission was not recorded" }
    }

    @Test
    fun `a peer capture confirmation submits the bound class register`() {
        exam.status = TraditionalExamStatus.IN_PROGRESS
        examRepository.save(exam)
        val owner = teacher("Tiger Owner", "0755500040", null, "Grade 5")
        val tiger = classRepository.save(TeacherClassEntity().apply {
            teacherUserId = owner.id; schoolId = school.id; name = "Tiger"; gradeLevel = "Grade 5"; subject = "Mathematics"; isActive = true
        })
        // A plain teacher (no coordinator role) captures a peer's class.
        val peer = teacher("Peer Capturer", "0755500041", null, "Grade 5")
        val peerToken = token(peer)
        mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/capture-class")
                .header("Authorization", "Bearer " + peerToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"classId\":\"" + tiger.id + "\"}"),
        ).andExpect(status().isOk)
        mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/confirm")
                .param("grade", "Tiger")
                .header("Authorization", "Bearer " + peerToken),
        ).andExpect(status().isNoContent)

        val coordinatorView = objectMapper.readValue(
            mockMvc.perform(get("/traditional/exams/" + exam.id).header("Authorization", "Bearer " + token(coordinator)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            TraditionalExamDto::class.java,
        )
        // Tiger is submitted; Buffalo and Lion are still outstanding.
        check(coordinatorView.submittedClassCount == 1) {
            "bound-class submission not counted: " + coordinatorView.submittedClassCount + "/" + coordinatorView.totalClassCount
        }
        check(coordinatorView.totalClassCount == 3) { "total classes=" + coordinatorView.totalClassCount }
        check(!coordinatorView.confirmedByMe) { "coordinator inherited the peer's submission" }
    }

    @Test
    fun `a non-owner confirmation does not submit the owner class`() {
        val outsider = teacher("Outsider", "0755500030", null, "Grade 5")
        confirmationRepository.save(TraditionalConfirmationEntity().apply {
            this.examId = exam.id
            teacherId = outsider.id
            gradeLevel = "Buffalo"
            confirmedAt = Instant.now()
        })
        val dto = objectMapper.readValue(
            mockMvc.perform(get("/traditional/exams/" + exam.id).header("Authorization", "Bearer " + token(coordinator)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            TraditionalExamDto::class.java,
        )
        check(dto.submittedClassCount == 0) { "outsider confirmation submitted the class: " + dto.submittedClassCount }
    }

    @Test
    fun `denying an edit batch leaves the exam confirmed and grants nothing`() {
        exam.status = TraditionalExamStatus.CONFIRMED
        examRepository.save(exam)
        val requested = objectMapper.readValue(
            mockMvc.perform(
                post("/traditional/exams/" + exam.id + "/edit-requests/batch")
                    .header("Authorization", "Bearer " + token(classTeacher))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(mapOf(
                        "studentIds" to listOf(ownLearner.id.toString()),
                        "reason" to "Wrong learner",
                    ))),
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            Array<EditRequestDto>::class.java,
        )
        mockMvc.perform(
            post("/traditional/edit-requests/batches/" + requested[0].batchId + "/deny")
                .param("reason", "Keep the submitted scores")
                .header("Authorization", "Bearer " + token(coordinator)),
        ).andExpect(status().isOk)
        check(examRepository.findById(exam.id).orElseThrow().status == TraditionalExamStatus.CONFIRMED) {
            "denial must not reopen the exam"
        }
        mockMvc.perform(
            get("/traditional/exams/" + exam.id + "/edit-permissions")
                .header("Authorization", "Bearer " + token(classTeacher)),
        ).andExpect(status().isOk).andExpect(content().json("[]"))
    }

    @Test
    fun `an edit request stays locked until the coordinator approves it`() {
        exam.status = TraditionalExamStatus.CONFIRMED
        examRepository.save(exam)
        val requested = objectMapper.readValue(
            mockMvc.perform(
                post("/traditional/exams/" + exam.id + "/edit-requests/batch")
                    .header("Authorization", "Bearer " + token(classTeacher))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(mapOf(
                        "studentIds" to listOf(ownLearner.id.toString()),
                        "reason" to "Correct the captured score",
                    ))),
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            Array<EditRequestDto>::class.java,
        )
        val teacherToken = token(classTeacher)
        // Sending the request is only a queue entry: the register stays submitted,
        // the exam does not freeze, and no correction permission exists yet.
        val before = objectMapper.readValue(
            mockMvc.perform(get("/traditional/exams/" + exam.id).header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            TraditionalExamDto::class.java,
        )
        check(before.status == TraditionalExamStatus.CONFIRMED) { "request changed the exam stage: " + before.status }
        check(before.frozenClassTags.isEmpty()) { "a pending request froze the class: " + before.frozenClassTags }
        check(!before.frozen) { "a pending request set frozen=true" }
        mockMvc.perform(
            get("/traditional/exams/" + exam.id + "/edit-permissions")
                .header("Authorization", "Bearer " + teacherToken),
        ).andExpect(status().isOk).andExpect(content().json("[]"))
        // The own-class capture refusal still applies before approval.
        mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/marks")
                .header("Authorization", "Bearer " + teacherToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(listOf(MarkEntryDto(ownLearner.id.toString(), "MAT", 55)))),
        ).andExpect(status().isForbidden)

        // Approval is what unlocks the correction and freezes the class until resubmit.
        mockMvc.perform(
            post("/traditional/edit-requests/batches/" + requested[0].batchId + "/approve")
                .header("Authorization", "Bearer " + token(coordinator)),
        ).andExpect(status().isOk)
        val after = objectMapper.readValue(
            mockMvc.perform(get("/traditional/exams/" + exam.id).header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            TraditionalExamDto::class.java,
        )
        check(after.status == TraditionalExamStatus.IN_PROGRESS) { "approval did not reopen the exam: " + after.status }
        check(after.frozenClassTags.contains("Buffalo")) { "approved class is not frozen: " + after.frozenClassTags }
        mockMvc.perform(
            get("/traditional/exams/" + exam.id + "/edit-permissions")
                .header("Authorization", "Bearer " + teacherToken),
        ).andExpect(status().isOk).andExpect(content().json("[\"" + ownLearner.id + "\"]"))

        mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/marks")
                .header("Authorization", "Bearer " + teacherToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(listOf(MarkEntryDto(ownLearner.id.toString(), "MAT", 55)))),
        ).andExpect(status().isOk)
        mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/confirm")
                .param("grade", "Buffalo")
                .header("Authorization", "Bearer " + teacherToken),
        ).andExpect(status().isNoContent)
        val resubmitted = objectMapper.readValue(
            mockMvc.perform(get("/traditional/exams/" + exam.id).header("Authorization", "Bearer " + teacherToken))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            TraditionalExamDto::class.java,
        )
        check(resubmitted.frozenClassTags.isEmpty()) { "resubmission left the class frozen: " + resubmitted.frozenClassTags }
        check(resubmitted.status == TraditionalExamStatus.CONFIRMED) { "corrected resubmission did not confirm: " + resubmitted.status }
    }

    @Test
    fun `pre-final edit requests wait for the coordinator audit window`() {
        exam.status = TraditionalExamStatus.PRE_FINAL
        examRepository.save(exam)
        mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/edit-requests/batch")
                .header("Authorization", "Bearer " + token(classTeacher))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf(
                    "studentIds" to listOf(ownLearner.id.toString()),
                    "reason" to "Pre-final request must not enter the queue",
                ))),
        ).andExpect(status().isConflict)
    }

    @Test
    fun `a corrected resubmission promotes the frozen exam back to confirmed`() {
        exam.status = TraditionalExamStatus.IN_PROGRESS
        examRepository.save(exam)
        val reviewedAt = Instant.now().minusSeconds(60)
        editRequestRepository.save(com.afrithecus.brainbox.api.traditional.entity.TraditionalEditRequestEntity().apply {
            this.examId = exam.id
            requesterId = classTeacher.id
            studentId = ownLearner.id
            subjectId = "*"
            reason = "Wrong learner"
            status = com.afrithecus.brainbox.api.traditional.model.TraditionalEditStatus.APPROVED
            batchId = UUID.randomUUID()
            this.reviewedAt = reviewedAt
        })
        mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/confirm").param("grade", "Buffalo")
                .header("Authorization", "Bearer " + token(classTeacher)),
        ).andExpect(status().isNoContent)
        val dto = objectMapper.readValue(
            mockMvc.perform(get("/traditional/exams/" + exam.id).header("Authorization", "Bearer " + token(coordinator)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            TraditionalExamDto::class.java,
        )
        check(dto.status == TraditionalExamStatus.CONFIRMED) { "corrected resubmission stayed in progress: " + dto.status }
        check(!dto.frozen && dto.correctionsCompleted) { "freeze did not clear after correction: " + dto.frozen }
    }

    @Test
    fun `a corrected resubmission after the audit window auto-finalises the exam`() {
        exam.status = TraditionalExamStatus.IN_PROGRESS
        exam.finalizedAt = Instant.now().minusSeconds(3600)
        exam.finalizedBy = coordinator.id
        exam.auditDeadlineAt = Instant.now().minusSeconds(60)
        examRepository.save(exam)
        editRequestRepository.save(TraditionalEditRequestEntity().apply {
            this.examId = exam.id
            requesterId = classTeacher.id
            studentId = ownLearner.id
            subjectId = "*"
            reason = "Correct the captured score"
            status = TraditionalEditStatus.APPROVED
            batchId = UUID.randomUUID()
            this.reviewedAt = Instant.now().minusSeconds(120)
        })
        mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/confirm").param("grade", "Buffalo")
                .header("Authorization", "Bearer " + token(classTeacher)),
        ).andExpect(status().isNoContent)
        val dto = objectMapper.readValue(
            mockMvc.perform(get("/traditional/exams/" + exam.id).header("Authorization", "Bearer " + token(coordinator)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            TraditionalExamDto::class.java,
        )
        check(dto.status == TraditionalExamStatus.FINALIZED) { "audit-closed correction did not restore finalised: " + dto.status }
        check(!dto.frozen && dto.correctionsCompleted) { "freeze did not clear: " + dto.frozenClassTags }
        check(dto.lastCorrectionAt != null) { "recent-change marker missing" }
        val deadline = dto.auditDeadlineAt
        check(deadline != null && deadline < System.currentTimeMillis()) {
            "the expired audit deadline was rewritten: " + deadline
        }
        // Publishing is the only step left; the closed window must not block it.
        val published = objectMapper.readValue(
            mockMvc.perform(post("/traditional/exams/" + exam.id + "/publish").header("Authorization", "Bearer " + token(coordinator)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            TraditionalExamDto::class.java,
        )
        check(published.status == TraditionalExamStatus.PUBLISHED) { "publish failed after auto-finalise: " + published.status }
    }

    @Test
    fun `a corrected resubmission during the audit window stays confirmed`() {
        exam.status = TraditionalExamStatus.IN_PROGRESS
        exam.finalizedAt = Instant.now().minusSeconds(3600)
        exam.finalizedBy = coordinator.id
        exam.auditDeadlineAt = Instant.now().plusSeconds(600)
        examRepository.save(exam)
        editRequestRepository.save(TraditionalEditRequestEntity().apply {
            this.examId = exam.id
            requesterId = classTeacher.id
            studentId = ownLearner.id
            subjectId = "*"
            reason = "Correct the captured score"
            status = TraditionalEditStatus.APPROVED
            batchId = UUID.randomUUID()
            this.reviewedAt = Instant.now().minusSeconds(120)
        })
        mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/confirm").param("grade", "Buffalo")
                .header("Authorization", "Bearer " + token(classTeacher)),
        ).andExpect(status().isNoContent)
        val dto = objectMapper.readValue(
            mockMvc.perform(get("/traditional/exams/" + exam.id).header("Authorization", "Bearer " + token(coordinator)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            TraditionalExamDto::class.java,
        )
        check(dto.status == TraditionalExamStatus.CONFIRMED) { "open-window correction skipped review: " + dto.status }
        check(!dto.frozen) { "freeze did not clear: " + dto.frozenClassTags }
    }

    @Test
    fun `the last class of a multi-class correction auto-finalises the exam`() {
        exam.status = TraditionalExamStatus.IN_PROGRESS
        exam.finalizedAt = Instant.now().minusSeconds(3600)
        exam.finalizedBy = coordinator.id
        exam.auditDeadlineAt = Instant.now().minusSeconds(60)
        examRepository.save(exam)
        val reviewedAt = Instant.now().minusSeconds(120)
        listOf(ownLearner to classTeacher, otherLearner to coordinator).forEach { (learner, requester) ->
            editRequestRepository.save(TraditionalEditRequestEntity().apply {
                this.examId = exam.id
                requesterId = requester.id
                studentId = learner.id
                subjectId = "*"
                reason = "Correct the captured score"
                status = TraditionalEditStatus.APPROVED
                batchId = UUID.randomUUID()
                this.reviewedAt = reviewedAt
            })
        }
        // The first class resubmits while the second is still frozen: stay in review.
        mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/confirm").param("grade", "Buffalo")
                .header("Authorization", "Bearer " + token(classTeacher)),
        ).andExpect(status().isNoContent)
        val mid = examRepository.findById(exam.id).orElseThrow()
        check(mid.status == TraditionalExamStatus.CONFIRMED) { "first corrected class should wait for the other: " + mid.status }
        // The last corrected class completes the cycle and restores FINALIZED.
        mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/confirm").param("grade", "Lion")
                .header("Authorization", "Bearer " + token(coordinator)),
        ).andExpect(status().isNoContent)
        val done = examRepository.findById(exam.id).orElseThrow()
        check(done.status == TraditionalExamStatus.FINALIZED) { "last corrected class did not auto-finalise: " + done.status }
    }

    @Test
    fun `an approved edit batch freezes the exam until the class resubmits`() {
        exam.status = TraditionalExamStatus.CONFIRMED
        examRepository.save(exam)
        val reviewedAt = Instant.now().minusSeconds(60)
        editRequestRepository.save(com.afrithecus.brainbox.api.traditional.entity.TraditionalEditRequestEntity().apply {
            this.examId = exam.id
            requesterId = classTeacher.id
            studentId = ownLearner.id
            subjectId = "*"
            reason = "Wrong learner"
            status = com.afrithecus.brainbox.api.traditional.model.TraditionalEditStatus.APPROVED
            batchId = UUID.randomUUID()
            this.reviewedAt = reviewedAt
        })
        val frozen = objectMapper.readValue(
            mockMvc.perform(get("/traditional/exams/" + exam.id).header("Authorization", "Bearer " + token(coordinator)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            TraditionalExamDto::class.java,
        )
        check(frozen.frozen && frozen.frozenClassTags.contains("Buffalo")) { "freeze missing: $frozen" }
        mockMvc.perform(post("/traditional/exams/" + exam.id + "/pre-final").header("Authorization", "Bearer " + token(coordinator)))
            .andExpect(status().isConflict)

        // The class teacher re-submits after the approval; the freeze clears.
        mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/confirm").param("grade", "Buffalo")
                .header("Authorization", "Bearer " + token(classTeacher)),
        ).andExpect(status().isNoContent)
        val thawed = objectMapper.readValue(
            mockMvc.perform(get("/traditional/exams/" + exam.id).header("Authorization", "Bearer " + token(coordinator)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            TraditionalExamDto::class.java,
        )
        check(!thawed.frozen) { "freeze did not clear: $thawed" }
        // The other class is still outstanding; an explicit, audited override can advance.
        mockMvc.perform(post("/traditional/exams/" + exam.id + "/pre-final")
            .param("override", "true")
            .param("reason", "Owner approved an early grade moderation window")
            .header("Authorization", "Bearer " + token(coordinator)))
            .andExpect(status().isOk)
    }

    @Test
    fun `a coordinator correction after finalization reopens the session`() {
        exam.status = TraditionalExamStatus.FINALIZED
        exam.finalizedAt = java.time.Instant.now()
        exam.finalizedBy = coordinator.id
        examRepository.save(exam)
        val corrected = MarkEntryDto(otherLearner.id.toString(), "MAT", 88, classId = otherClass.id.toString())
        mockMvc.perform(
            post("/traditional/exams/" + exam.id + "/marks")
                .header("Authorization", "Bearer " + token(coordinator))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(listOf(corrected))),
        ).andExpect(status().isOk)
        val reloaded = examRepository.findById(exam.id).orElseThrow()
        check(reloaded.status == TraditionalExamStatus.IN_PROGRESS) { "coordinator edit must reopen capture, got " + reloaded.status }
        check(reloaded.finalizedAt == null && reloaded.finalizedBy == null) { "old finalization must not survive the correction" }
    }

}
