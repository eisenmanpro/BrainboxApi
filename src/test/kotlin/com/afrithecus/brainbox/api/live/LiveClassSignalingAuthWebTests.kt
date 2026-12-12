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
import com.afrithecus.brainbox.api.live.entity.LiveClassEntity
import com.afrithecus.brainbox.api.live.model.LiveClassStatus
import com.afrithecus.brainbox.api.live.repository.LiveClassRepository
import com.afrithecus.brainbox.api.security.JwtTokenService
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import java.net.URI
import java.net.http.HttpClient
import java.time.Instant
import java.util.UUID

/**
 * The browser signaling handshake with no Authorization header: the bearer must work
 * as `?token=`, and the class visibility rule must still apply. Lives in its own
 * non-transactional test class because the handshake runs on a server thread and must
 * see committed rows.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@TestPropertySource(
    properties = [
        "spring.datasource.url=jdbc:h2:mem:liveaccessws;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1",
    ],
)
class LiveClassSignalingAuthWebTests(
    @Autowired private val userRepository: UserRepository,
    @Autowired private val schoolRepository: SchoolRepository,
    @Autowired private val classRepository: TeacherClassRepository,
    @Autowired private val membershipRepository: ClassMembershipRepository,
    @Autowired private val liveClassRepository: LiveClassRepository,
    @Autowired private val jwtTokenService: JwtTokenService,
    @LocalServerPort private val port: Int,
) {
    private lateinit var teacher: UserEntity
    private lateinit var member: UserEntity
    private lateinit var outsider: UserEntity
    private lateinit var clazz: LiveClassEntity

    @BeforeEach
    fun setUp() {
        val school = schoolRepository.save(SchoolEntity().apply { name = "Signal School"; isActive = true })
        teacher = user("Signal Host", Role.TEACHER, school.id)
        member = user("Signal Member", Role.STUDENT, school.id)
        outsider = user("Signal Outsider", Role.STUDENT, school.id)
        val schoolClass = classRepository.save(TeacherClassEntity().apply {
            teacherUserId = teacher.id
            schoolId = school.id
            name = "Grade 7 Signal"
            gradeLevel = "Grade 7"
            subject = "Mathematics"
            isActive = true
        })
        membershipRepository.save(ClassMembershipEntity().apply {
            classId = schoolClass.id
            studentId = member.id
            joinedAt = Instant.now()
        })
        clazz = liveClassRepository.save(LiveClassEntity().apply {
            this.teacherId = teacher.id
            teacherName = teacher.name
            schoolId = school.id
            schoolClassId = schoolClass.id
            title = "Signaling"
            subject = "Mathematics"
            scheduledStart = Instant.now().plusSeconds(3600)
            scheduledEnd = Instant.now().plusSeconds(7200)
            status = LiveClassStatus.SCHEDULED
            visibility = "CLASS_ONLY"
        })
    }

    private fun user(name: String, role: Role, schoolId: UUID): UserEntity =
        userRepository.save(UserEntity().apply {
            this.name = name
            phoneNumber = "07" + UUID.randomUUID().toString().replace("-", "").take(9)
            email = UUID.randomUUID().toString() + "@signal.test"
            this.role = role
            this.schoolId = schoolId
            isActive = true
            isVerified = true
        })

    private fun connect(query: String) = runCatching {
        HttpClient.newHttpClient().newWebSocketBuilder()
            .buildAsync(URI.create("ws://localhost:" + port + "/ws/live/" + clazz.id + query), Listener())
            .join()
    }

    @Test
    fun `a browser token query connects the class member`() {
        val token = jwtTokenService.issueAccessToken(member.id, Role.STUDENT)
        val socket = connect("?token=" + token + "&userId=" + member.id)
        check(socket.isSuccess) { "the member should connect with ?token=" }
        socket.getOrNull()?.abort()
    }

    @Test
    fun `the same token is refused for a non-member of a class-only session`() {
        val token = jwtTokenService.issueAccessToken(outsider.id, Role.STUDENT)
        check(connect("?token=" + token + "&userId=" + outsider.id).isFailure) {
            "a non-member must not open a class-only signaling channel"
        }
    }

    @Test
    fun `the query user id must match the token`() {
        val token = jwtTokenService.issueAccessToken(member.id, Role.STUDENT)
        check(connect("?token=" + token + "&userId=" + outsider.id).isFailure) {
            "naming another user must be rejected"
        }
    }

    private class Listener : java.net.http.WebSocket.Listener {
        override fun onOpen(webSocket: java.net.http.WebSocket) {
            webSocket.request(1)
        }

        override fun onText(webSocket: java.net.http.WebSocket, data: CharSequence, last: Boolean): java.util.concurrent.CompletionStage<*>? {
            webSocket.request(1)
            return null
        }
    }
}
