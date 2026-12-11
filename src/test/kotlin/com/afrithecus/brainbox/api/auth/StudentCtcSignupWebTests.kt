package com.afrithecus.brainbox.api.auth

import com.afrithecus.brainbox.api.auth.web.AuthResponse
import com.afrithecus.brainbox.api.auth.web.CtcValidationPayload
import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.identity.entity.SchoolEntity
import com.afrithecus.brainbox.api.identity.entity.TeacherCodeEntity
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.AccountStatus
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubRole
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.TeacherCodeRepository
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper

/**
 * The production learner signup contract: a Class Teacher Code is the only source of
 * school/grade/class, only a verified class teacher's code works, and signup creates the
 * class membership. The test profile normally allows legacy school-name signup for older
 * fixtures; this class turns the production rule back on.
 */
@SpringBootTest(properties = ["app.auth.student-signup.require-ctc=true"])
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class StudentCtcSignupWebTests(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val objectMapper: ObjectMapper,
    @Autowired private val users: UserRepository,
    @Autowired private val schools: SchoolRepository,
    @Autowired private val classes: TeacherClassRepository,
    @Autowired private val codes: TeacherCodeRepository,
    @Autowired private val memberships: ClassMembershipRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
) {

    private lateinit var school: SchoolEntity
    private lateinit var otherSchool: SchoolEntity
    private lateinit var teacher: UserEntity
    private lateinit var clazz: TeacherClassEntity
    private lateinit var code: TeacherCodeEntity

    private fun user(
        name: String,
        phone: String,
        subRole: SubRole? = null,
        status: AccountStatus = AccountStatus.VERIFIED,
    ): UserEntity = users.save(UserEntity().apply {
        this.name = name
        phoneNumber = phone
        email = phone + "@ctc.test"
        passwordHash = passwordEncoder.encode("password123") ?: error("encode")
        role = Role.TEACHER
        this.subRole = subRole
        schoolId = this@StudentCtcSignupWebTests.school.id
        isActive = true
        isVerified = status == AccountStatus.VERIFIED
        verificationStatus = status
    })

    private fun signup(phone: String, ctc: String?, schoolName: String? = null): AuthResponse {
        val body = buildString {
            append("{\"name\":\"Learner ").append(phone).append("\",")
            append("\"phoneNumber\":\"").append(phone).append("\",")
            append("\"password\":\"4826\",\"credentialKind\":\"PIN\",\"role\":\"STUDENT\"")
            if (ctc != null) append(",\"teacherCode\":\"").append(ctc).append("\"")
            if (schoolName != null) append(",\"schoolName\":\"").append(schoolName).append("\"")
            append("}")
        }
        val response = mockMvc.perform(
            post("/auth/signup").contentType(MediaType.APPLICATION_JSON).content(body)
        ).andReturn().response
        return objectMapper.readValue(response.contentAsString, AuthResponse::class.java)
    }

    @BeforeEach
    fun setUp() {
        school = schools.save(SchoolEntity().apply { name = "Code School"; isActive = true })
        otherSchool = schools.save(SchoolEntity().apply { name = "Other School"; isActive = true })
        teacher = user("Class Teacher", "0777000001", SubRole.CTEACHER)
        clazz = classes.save(TeacherClassEntity().apply {
            teacherUserId = teacher.id
            schoolId = school.id
            name = "Grade 6 North"
            gradeLevel = "Grade 6"
            subject = "Mathematics"
            isActive = true
        })
        code = codes.save(TeacherCodeEntity().apply {
            code = "CTC123"
            teacherUserId = teacher.id
            schoolId = school.id
            active = true
        })
    }

    @Test
    fun `a valid class teacher code supplies school, grade and class and creates membership`() {
        val result = signup("0777000002", "ctc123", schoolName = otherSchool.name)
        check(result.success)
        check(result.user.schoolId == school.id.toString()) { "got " + result.user.schoolId }
        check(result.user.gradeLevel == "Grade 6")
        check(result.user.joinedTeacherId == teacher.id.toString())
        check(result.user.referredByTeacherCode == "CTC123")
        val studentId = java.util.UUID.fromString(result.user.id)
        check(memberships.findByClassIdAndStudentId(clazz.id, studentId) != null)
    }

    @Test
    fun `a learner signup without a code is rejected`() {
        // The endpoint answers 400; the JSON body is the standard error envelope.
        val response = mockMvc.perform(
            post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"No Code\",\"phoneNumber\":\"0777000003\",\"password\":\"4826\",\"credentialKind\":\"PIN\",\"role\":\"STUDENT\"}")
        ).andExpect(status().isBadRequest).andReturn().response.contentAsString
        check(response.contains("Class Teacher Code")) { "got " + response }
    }

    @Test
    fun `a normal teacher code cannot enrol a learner`() {
        val normal = user("Normal Teacher", "0777000004")
        codes.save(TeacherCodeEntity().apply {
            code = "NORMAL1"
            teacherUserId = normal.id
            schoolId = school.id
            active = true
        })
        mockMvc.perform(
            post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Normal Code Learner\",\"phoneNumber\":\"0777000005\",\"password\":\"4826\",\"credentialKind\":\"PIN\",\"role\":\"STUDENT\",\"teacherCode\":\"NORMAL1\"}")
        ).andExpect(status().isBadRequest)
    }

    @Test
    fun `a pending class teacher code cannot enrol a learner`() {
        val pending = user("Pending Teacher", "0777000006", SubRole.CTEACHER, AccountStatus.PENDING_VERIFICATION)
        classes.save(TeacherClassEntity().apply {
            teacherUserId = pending.id
            schoolId = school.id
            name = "Grade 7 South"
            gradeLevel = "Grade 7"
            subject = "English"
            isActive = true
        })
        codes.save(TeacherCodeEntity().apply {
            code = "PEND01"
            teacherUserId = pending.id
            schoolId = school.id
            active = true
        })
        mockMvc.perform(
            post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Pending Code Learner\",\"phoneNumber\":\"0777000007\",\"password\":\"4826\",\"credentialKind\":\"PIN\",\"role\":\"STUDENT\",\"teacherCode\":\"PEND01\"}")
        ).andExpect(status().isBadRequest)
    }

    @Test
    fun `validate-ctc marks a class teacher code as student-valid`() {
        val body = mockMvc.perform(
            post("/auth/validate-ctc").contentType(MediaType.APPLICATION_JSON)
                .content("{\"ctc\":\"CTC123\",\"forStudent\":true}")
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val payload = objectMapper.readValue(body, CtcValidationPayload::class.java)
        check(payload.isValid)
        check(payload.ctcType?.name == "STUDENT")
        check(payload.grade == "Grade 6" && payload.className == "Grade 6 North")
        check(payload.schoolId == school.id.toString())
    }
}
