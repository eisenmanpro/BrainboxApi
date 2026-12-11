package com.afrithecus.brainbox.api.identity

import com.afrithecus.brainbox.api.auth.web.AuthResponse
import com.afrithecus.brainbox.api.classes.entity.ClassMembershipEntity
import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.classes.web.LearnerPinResetPayload
import com.afrithecus.brainbox.api.identity.entity.SchoolEntity
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.AccountKind
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubRole
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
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
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.util.UUID

/**
 * The teacher/ICT-admin learner PIN reset: one-time response, session revocation, the
 * forced change at next sign-in, and the authorization boundary around the roster.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class LearnerPinResetWebTests(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val objectMapper: ObjectMapper,
    @Autowired private val users: UserRepository,
    @Autowired private val schools: SchoolRepository,
    @Autowired private val classes: TeacherClassRepository,
    @Autowired private val memberships: ClassMembershipRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
) {

    private lateinit var school: SchoolEntity
    private lateinit var teacher: UserEntity
    private lateinit var clazz: TeacherClassEntity
    private lateinit var learner: UserEntity

    private fun user(
        role: Role,
        name: String,
        phone: String,
        subRole: SubRole? = null,
        credential: String = "password123",
        kind: String = "PASSWORD",
    ): UserEntity = users.save(UserEntity().apply {
        this.name = name
        phoneNumber = phone
        email = phone + "@pinreset.test"
        passwordHash = passwordEncoder.encode(credential) ?: error("encode")
        credentialKind = kind
        this.role = role
        this.subRole = subRole
        schoolId = this@LearnerPinResetWebTests.school.id
        isActive = true
        isVerified = true
    })

    private fun login(identifier: String, password: String): String {
        val body = mockMvc.perform(
            post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"identifier\":\"" + identifier + "\",\"password\":\"" + password + "\"}")
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(body, AuthResponse::class.java).sessionToken!!
    }

    private fun reset(classId: UUID, studentId: UUID, token: String): LearnerPinResetPayload {
        val body = mockMvc.perform(
            post("/teacher/classes/" + classId + "/students/" + studentId + "/reset-pin")
                .header("Authorization", "Bearer " + token)
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(body, LearnerPinResetPayload::class.java)
    }

    @BeforeEach
    fun setUp() {
        school = schools.save(SchoolEntity().apply { name = "Alliance High School"; isActive = true })
        teacher = user(Role.TEACHER, "Class Teacher", "0777800001", SubRole.CTEACHER)
        clazz = classes.save(TeacherClassEntity().apply {
            teacherUserId = teacher.id
            schoolId = school.id
            name = "Grade 7 West"
            gradeLevel = "Grade 7"
            subject = "Mathematics"
            isActive = true
        })
        learner = user(Role.STUDENT, "Learner One", "0777800002", credential = "4826", kind = "PIN")
        learner.studentAdmissionNumber = "ADM-0001"
        learner.accountKind = AccountKind.FULL
        users.save(learner)
        memberships.save(ClassMembershipEntity().apply {
            this.classId = clazz.id
            studentId = learner.id
        })
    }

    @Test
    fun `teacher reset returns a one-time PIN, revokes sessions and forces a change`() {
        val learnerToken = login("0777800002", "4826")
        val teacherToken = login("0777800001", "password123")

        val reset = reset(clazz.id, learner.id, teacherToken)
        check(reset.temporaryPin.matches(Regex("^[0-9]{4}$"))) { "pin=" + reset.temporaryPin }
        check(reset.mustChange && reset.name == "Learner One")

        // The temporary PIN is the only credential that works now.
        mockMvc.perform(
            post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"identifier\":\"0777800002\",\"password\":\"4826\"}")
        ).andExpect(status().isUnauthorized)
        val temporaryToken = login("0777800002", reset.temporaryPin)

        // Old session was revoked; the new one is authenticated but data is gated.
        mockMvc.perform(get("/classes/my").header("Authorization", "Bearer " + learnerToken))
            .andExpect(status().isUnauthorized)
        val blocked = mockMvc.perform(get("/classes/my").header("Authorization", "Bearer " + temporaryToken))
            .andExpect(status().isForbidden).andReturn().response.contentAsString
        check(blocked.contains("CREDENTIAL_CHANGE_REQUIRED")) { "got " + blocked }

        // The learner must choose a new PIN; then data opens.
        mockMvc.perform(
            post("/auth/change-password").header("Authorization", "Bearer " + temporaryToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + reset.temporaryPin + "\",\"newPassword\":\"7351\"}")
        ).andExpect(status().isOk)
        mockMvc.perform(get("/classes/my").header("Authorization", "Bearer " + temporaryToken))
            .andExpect(status().isOk)
    }

    @Test
    fun `another teacher cannot reset a learner in the class`() {
        val intruder = user(Role.TEACHER, "Other Teacher", "0777800003")
        val token = login("0777800003", "password123")
        mockMvc.perform(
            post("/teacher/classes/" + clazz.id + "/students/" + learner.id + "/reset-pin")
                .header("Authorization", "Bearer " + token)
        ).andExpect(status().isForbidden)
        check(intruder.id != teacher.id)
    }

    @Test
    fun `a roster-only learner has no PIN to reset`() {
        learner.accountKind = AccountKind.ROSTER_ONLY
        users.save(learner)
        val token = login("0777800001", "password123")
        mockMvc.perform(
            post("/teacher/classes/" + clazz.id + "/students/" + learner.id + "/reset-pin")
                .header("Authorization", "Bearer " + token)
        ).andExpect(status().isBadRequest)
    }

    @Test
    fun `the ICT admin can reset a learner in the school`() {
        val admin = user(Role.TEACHER, "ICT Admin", "0777800004", SubRole.ICT_ADMIN)
        val token = login("0777800004", "password123")
        val body = mockMvc.perform(
            post("/admin/schools/" + school.id + "/learners/" + learner.id + "/reset-pin")
                .header("Authorization", "Bearer " + token)
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val reset = objectMapper.readValue(body, LearnerPinResetPayload::class.java)
        check(reset.temporaryPin.matches(Regex("^[0-9]{4}$")))
    }
}
