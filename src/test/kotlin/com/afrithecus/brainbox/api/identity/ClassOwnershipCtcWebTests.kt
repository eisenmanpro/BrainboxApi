package com.afrithecus.brainbox.api.identity

import com.afrithecus.brainbox.api.auth.web.AuthResponse
import com.afrithecus.brainbox.api.classes.entity.ClassMembershipEntity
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.util.UUID

/**
 * Class ownership moves the learners with the class: their `joinedTeacherId` and CTC follow
 * the new owner, a class with learners cannot be released, and a changed role applies to an
 * already-issued access token.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ClassOwnershipCtcWebTests(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val objectMapper: ObjectMapper,
    @Autowired private val users: UserRepository,
    @Autowired private val schools: SchoolRepository,
    @Autowired private val classes: TeacherClassRepository,
    @Autowired private val memberships: ClassMembershipRepository,
    @Autowired private val codes: TeacherCodeRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
) {

    private lateinit var school: SchoolEntity
    private lateinit var admin: UserEntity
    private lateinit var teacherA: UserEntity
    private lateinit var teacherB: UserEntity
    private lateinit var normal: UserEntity
    private lateinit var classA: TeacherClassEntity
    private lateinit var classB: TeacherClassEntity
    private lateinit var student: UserEntity

    private fun user(name: String, phone: String, subRole: SubRole? = null): UserEntity =
        users.save(UserEntity().apply {
            this.name = name
            phoneNumber = phone
            email = phone + "@ownership.test"
            passwordHash = passwordEncoder.encode("password123") ?: error("encode")
            role = Role.TEACHER
            this.subRole = subRole
            schoolId = this@ClassOwnershipCtcWebTests.school.id
            isActive = true
            isVerified = true
            verificationStatus = AccountStatus.VERIFIED
        })

    private fun code(teacher: UserEntity, value: String): TeacherCodeEntity =
        codes.save(TeacherCodeEntity().apply {
            code = value
            teacherUserId = teacher.id
            schoolId = school.id
            active = true
        })

    private fun login(phone: String): String {
        val body = mockMvc.perform(
            post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"identifier\":\"" + phone + "\",\"password\":\"password123\"}")
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(body, AuthResponse::class.java).sessionToken!!
    }

    @BeforeEach
    fun setUp() {
        school = schools.save(SchoolEntity().apply { name = "Ownership School"; isActive = true })
        admin = user("ICT Admin", "0778800001", SubRole.ICT_ADMIN)
        teacherA = user("Teacher A", "0778800002", SubRole.CTEACHER)
        teacherB = user("Teacher B", "0778800003", SubRole.CTEACHER)
        normal = user("Normal Teacher", "0778800004")
        classA = classes.save(TeacherClassEntity().apply {
            teacherUserId = teacherA.id
            schoolId = school.id
            name = "Grade 5 Lion"
            gradeLevel = "Grade 5"
            subject = "Mathematics"
            isActive = true
        })
        classB = classes.save(TeacherClassEntity().apply {
            teacherUserId = teacherB.id
            schoolId = school.id
            name = "Grade 5 Rose"
            gradeLevel = "Grade 5"
            subject = "English"
            isActive = true
        })
        code(teacherA, "TEACHA")
        code(teacherB, "TEACHB")
        student = users.save(UserEntity().apply {
            name = "Learner One"
            phoneNumber = "0778800005"
            passwordHash = passwordEncoder.encode("4826") ?: error("encode")
            credentialKind = "PIN"
            role = Role.STUDENT
            schoolId = school.id
            gradeLevel = "Grade 5"
            joinedTeacherId = teacherA.id
            referredByTeacherCode = "TEACHA"
            isActive = true
            isVerified = true
            verificationStatus = AccountStatus.VERIFIED
        })
        memberships.save(ClassMembershipEntity().apply {
            classId = classA.id
            studentId = student.id
        })
    }

    @Test
    fun `reassigning a class moves the learners CTC to the new owner`() {
        val token = login("0778800001")
        mockMvc.perform(
            put("/admin/schools/" + school.id + "/classes/" + classA.id + "/teacher")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"teacherId\":\"" + teacherB.id + "\"}")
        ).andExpect(status().isOk)

        val after = users.findById(student.id).orElseThrow()
        check(after.joinedTeacherId == teacherB.id) { "got " + after.joinedTeacherId }
        check(after.referredByTeacherCode == "TEACHB") { "got " + after.referredByTeacherCode }
        check(codes.findByTeacherUserIdAndActiveTrue(teacherA.id) == null) { "old teacher's code must be retired" }
        check(codes.findByTeacherUserIdAndActiveTrue(teacherB.id)?.code == "TEACHB")
    }

    @Test
    fun `a class with learners cannot be released without a replacement`() {
        val token = login("0778800001")
        mockMvc.perform(
            put("/admin/schools/" + school.id + "/teachers/" + teacherA.id + "/role")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"role\":\"NORMAL\",\"reason\":\"review\"}")
        ).andExpect(status().isConflict)
    }

    @Test
    fun `moving a learner follows the target class owner and code`() {
        val token = login("0778800001")
        mockMvc.perform(
            post("/teacher/students/" + student.id + "/transition")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"toClassId\":\"" + classB.id + "\",\"mode\":\"PUSH\",\"reason\":\"stream change\"}")
        ).andExpect(status().isOk)

        val after = users.findById(student.id).orElseThrow()
        check(after.joinedTeacherId == teacherB.id)
        check(after.referredByTeacherCode == "TEACHB")
        check(memberships.findByClassIdAndStudentId(classB.id, student.id) != null)
    }

    @Test
    fun `a role change applies to an already-issued access token`() {
        val token = login("0778800004")
        // Normal teacher cannot read the school approval queue.
        mockMvc.perform(get("/admin/schools/" + school.id + "/approvals").header("Authorization", "Bearer " + token))
            .andExpect(status().isForbidden)

        normal.subRole = SubRole.ICT_ADMIN
        users.save(normal)

        // Same bearer: the filter reads the current role, so the promotion is immediate.
        mockMvc.perform(get("/admin/schools/" + school.id + "/approvals").header("Authorization", "Bearer " + token))
            .andExpect(status().isOk)
    }
}
