package com.afrithecus.brainbox.api.live

import com.afrithecus.brainbox.api.classes.entity.ClassMembershipEntity
import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.identity.entity.SchoolEntity
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.live.web.ChatMessagePayload
import com.afrithecus.brainbox.api.live.web.LiveClassPayload
import com.afrithecus.brainbox.api.live.web.LiveClassSettingsPayload
import com.afrithecus.brainbox.api.live.web.TeacherLiveClassRequest
import com.afrithecus.brainbox.api.notification.model.NotificationType
import com.afrithecus.brainbox.api.notification.repository.NotificationRepository
import com.afrithecus.brainbox.api.security.JwtTokenService
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.Instant

/**
 * Live-class access hardening: stored visibility, school/class membership, teacher
 * ownership, authorized chat, and the schedule/start/end notifications. The
 * browser-token signaling handshake is covered by LiveClassSignalingAuthWebTests.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@TestPropertySource(
    properties = [
        "spring.datasource.url=jdbc:h2:mem:liveaccess;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
    ],
)
class LiveClassAccessWebTests(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val objectMapper: ObjectMapper,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val schoolRepository: SchoolRepository,
    @Autowired private val classRepository: TeacherClassRepository,
    @Autowired private val membershipRepository: ClassMembershipRepository,
    @Autowired private val notificationRepository: NotificationRepository,
    @Autowired private val jwtTokenService: JwtTokenService,
) {
    private lateinit var school: SchoolEntity
    private lateinit var otherSchool: SchoolEntity
    private lateinit var teacher: UserEntity
    private lateinit var otherTeacher: UserEntity
    private lateinit var member: UserEntity
    private lateinit var sameSchoolNonMember: UserEntity
    private lateinit var otherSchoolStudent: UserEntity
    private lateinit var ownedClass: TeacherClassEntity

    @BeforeEach
    fun setUp() {
        school = schoolRepository.save(SchoolEntity().apply { name = "Alliance"; isActive = true })
        otherSchool = schoolRepository.save(SchoolEntity().apply { name = "Moi Avenue"; isActive = true })
        teacher = user("Host Teacher", Role.TEACHER, school.id)
        otherTeacher = user("Second Teacher", Role.TEACHER, school.id)
        member = user("Member Learner", Role.STUDENT, school.id)
        sameSchoolNonMember = user("Other Learner", Role.STUDENT, school.id)
        otherSchoolStudent = user("Foreign Learner", Role.STUDENT, otherSchool.id)
        ownedClass = classRepository.save(TeacherClassEntity().apply {
            teacherUserId = teacher.id
            schoolId = school.id
            name = "Grade 7 West"
            gradeLevel = "Grade 7"
            subject = "Mathematics"
            isActive = true
        })
        membershipRepository.save(ClassMembershipEntity().apply {
            classId = ownedClass.id
            studentId = member.id
            joinedAt = Instant.now()
        })
    }

    private fun user(name: String, role: Role, schoolId: java.util.UUID?): UserEntity =
        userRepository.save(UserEntity().apply {
            this.name = name
            phoneNumber = "07" + java.util.UUID.randomUUID().toString().replace("-", "").take(9)
            email = java.util.UUID.randomUUID().toString() + "@liveaccess.test"
            this.role = role
            this.schoolId = schoolId
            isActive = true
            isVerified = true
        })

    private fun token(user: UserEntity): String = jwtTokenService.issueAccessToken(user.id, user.role)

    private fun request(
        id: String,
        classId: String?,
        visibility: String,
        allowChat: Boolean = true,
    ): TeacherLiveClassRequest {
        val start = System.currentTimeMillis() + 3_600_000
        return TeacherLiveClassRequest(
            id = id,
            title = "Fractions Live",
            subject = "Mathematics",
            description = "Visibility test",
            classId = classId,
            scheduledStart = start,
            scheduledEnd = start + 3_600_000,
            settings = LiveClassSettingsPayload(visibility = visibility, allowChat = allowChat),
        )
    }

    private fun create(request: TeacherLiveClassRequest, asUser: UserEntity = teacher): LiveClassPayload {
        val body = mockMvc.perform(
            post("/teacher/live-classes")
                .header("Authorization", "Bearer " + token(asUser))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)),
        ).andReturn().response
        if (body.status !in 200..299) {
            throw AssertionError("create failed: " + body.status + " " + body.contentAsString)
        }
        return objectMapper.readValue(body.contentAsString, LiveClassPayload::class.java)
    }

    @Test
    fun `a class-only session requires a real class owned by the teacher`() {
        mockMvc.perform(
            post("/teacher/live-classes")
                .header("Authorization", "Bearer " + token(teacher))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request("lc_no_class", null, "CLASS_ONLY"))),
        ).andExpect(status().isBadRequest)

        // A colleague's class is not assignable to this teacher.
        val foreignClass = classRepository.save(TeacherClassEntity().apply {
            teacherUserId = otherTeacher.id
            schoolId = school.id
            name = "Grade 8 East"
            gradeLevel = "Grade 8"
            subject = "Mathematics"
            isActive = true
        })
        mockMvc.perform(
            post("/teacher/live-classes")
                .header("Authorization", "Bearer " + token(teacher))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request("lc_foreign", foreignClass.id.toString(), "CLASS_ONLY"))),
        ).andExpect(status().isForbidden)

        mockMvc.perform(
            post("/teacher/live-classes")
                .header("Authorization", "Bearer " + token(teacher))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request("lc_bad_visibility", ownedClass.id.toString(), "FRIENDS"))),
        ).andExpect(status().isBadRequest)
    }

    @Test
    fun `class-only visibility admits the class roster and refuses same-school outsiders`() {
        val clazz = create(request("lc_class_only", ownedClass.id.toString(), "CLASS_ONLY"))

        mockMvc.perform(
            get("/live/class/" + clazz.id).header("Authorization", "Bearer " + token(member)),
        ).andExpect(status().isOk)
        mockMvc.perform(
            get("/live/class/" + clazz.id).header("Authorization", "Bearer " + token(sameSchoolNonMember)),
        ).andExpect(status().isForbidden)
        mockMvc.perform(
            get("/live/class/" + clazz.id).header("Authorization", "Bearer " + token(otherSchoolStudent)),
        ).andExpect(status().isForbidden)

        val memberList = mockMvc.perform(
            get("/live/upcoming").header("Authorization", "Bearer " + token(member)),
        ).andExpect(status().isOk).andReturn().response.contentAsString
        check(objectMapper.readValue(memberList, Array<LiveClassPayload>::class.java).any { it.id == clazz.id })
        val outsiderList = mockMvc.perform(
            get("/live/upcoming").header("Authorization", "Bearer " + token(sameSchoolNonMember)),
        ).andExpect(status().isOk).andReturn().response.contentAsString
        check(objectMapper.readValue(outsiderList, Array<LiveClassPayload>::class.java).none { it.id == clazz.id })
    }

    @Test
    fun `school-wide and public visibility follow the stored scope`() {
        val schoolWide = create(request("lc_school", null, "SCHOOL_WIDE"))
        val public = create(request("lc_public", null, "PUBLIC"))

        mockMvc.perform(get("/live/class/" + schoolWide.id).header("Authorization", "Bearer " + token(sameSchoolNonMember)))
            .andExpect(status().isOk)
        mockMvc.perform(get("/live/class/" + schoolWide.id).header("Authorization", "Bearer " + token(otherSchoolStudent)))
            .andExpect(status().isForbidden)
        mockMvc.perform(get("/live/class/" + public.id).header("Authorization", "Bearer " + token(otherSchoolStudent)))
            .andExpect(status().isOk)
    }

    @Test
    fun `chat and polls are authorized by class visibility and the chat setting`() {
        val clazz = create(request("lc_chat", ownedClass.id.toString(), "CLASS_ONLY"))
        fun chatBody(id: String) = objectMapper.writeValueAsString(
            ChatMessagePayload(id = id, classId = clazz.id, message = "Hello"),
        )
        mockMvc.perform(
            post("/live/class/" + clazz.id + "/messages")
                .header("Authorization", "Bearer " + token(member))
                .contentType(MediaType.APPLICATION_JSON).content(chatBody("msg_member")),
        ).andExpect(status().isOk)

        mockMvc.perform(
            post("/live/class/" + clazz.id + "/messages")
                .header("Authorization", "Bearer " + token(sameSchoolNonMember))
                .contentType(MediaType.APPLICATION_JSON).content(chatBody("msg_outsider")),
        ).andExpect(status().isForbidden)

        val transcript = mockMvc.perform(
            get("/live/class/" + clazz.id + "/messages").header("Authorization", "Bearer " + token(member)),
        ).andExpect(status().isOk).andReturn().response.contentAsString
        check(objectMapper.readValue(transcript, Array<ChatMessagePayload>::class.java).size == 1)

        // Turning chat off refuses a learner send but leaves the transcript readable.
        val update = request("lc_chat", ownedClass.id.toString(), "CLASS_ONLY", allowChat = false)
        mockMvc.perform(
            put("/teacher/live-classes/" + clazz.id)
                .header("Authorization", "Bearer " + token(teacher))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(update)),
        ).andExpect(status().isOk)
        mockMvc.perform(
            post("/live/class/" + clazz.id + "/messages")
                .header("Authorization", "Bearer " + token(member))
                .contentType(MediaType.APPLICATION_JSON)
                .content(chatBody("msg_after_disable")),
        ).andExpect(status().isConflict)
        mockMvc.perform(
            get("/live/class/" + clazz.id + "/messages").header("Authorization", "Bearer " + token(member)),
        ).andExpect(status().isOk)
    }

    @Test
    fun `scheduling starting and ending notify the class roster`() {
        val clazz = create(request("lc_notify", ownedClass.id.toString(), "CLASS_ONLY"))
        val scheduled = notificationRepository.findAllByUserIdOrderByCreatedAtDesc(member.id)
            .filter { it.type == NotificationType.LIVE_CLASS }
        check(scheduled.any { it.title.contains("scheduled") }) { "no schedule notification: " + scheduled.map { it.title } }

        mockMvc.perform(
            post("/teacher/live-classes/" + clazz.id + "/start").header("Authorization", "Bearer " + token(teacher)),
        ).andExpect(status().isOk)
        val started = notificationRepository.findAllByUserIdOrderByCreatedAtDesc(member.id)
            .filter { it.type == NotificationType.LIVE_CLASS }
        check(started.any { it.title.contains("started") }) { "no start notification: " + started.map { it.title } }

        mockMvc.perform(
            post("/teacher/live-classes/" + clazz.id + "/end").header("Authorization", "Bearer " + token(teacher)),
        ).andExpect(status().isOk)
        val ended = notificationRepository.findAllByUserIdOrderByCreatedAtDesc(member.id)
            .filter { it.type == NotificationType.LIVE_CLASS }
        check(ended.any { it.title.contains("ended") }) { "no end notification: " + ended.map { it.title } }

        // The host is never notified about their own session.
        check(
            notificationRepository.findAllByUserIdOrderByCreatedAtDesc(teacher.id)
                .none { it.type == NotificationType.LIVE_CLASS },
        )
    }
}
