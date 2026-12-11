package com.afrithecus.brainbox.api.identity.web

import com.afrithecus.brainbox.api.auth.web.AuthResponse
import com.afrithecus.brainbox.api.identity.entity.SchoolEntity
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubRole
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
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
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.util.UUID

/**
 * Admin identity contract tests (doc 01 §2.2/§6.1/§7.2/§8.2/§9.2), including
 * RBAC guards (student => 403) and public school discovery.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class AdminIdentityWebTests(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val objectMapper: ObjectMapper,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val schoolRepository: SchoolRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
) {

    /**
     * A school created by signup now awaits review and is inactive until approved
     * (product_ops_roadmap item 5), so a test that needs a live school approves it first —
     * exactly as the console would.
     */
    private fun approveSchool(schoolId: String) {
        val school = schoolRepository.findById(UUID.fromString(schoolId)).orElseThrow()
        school.isActive = true
        schoolRepository.save(school)
    }

    private fun json(path: String, method: (String) -> org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder, body: String): String =
        mockMvc.perform(method(path).contentType(MediaType.APPLICATION_JSON).content(body))
            .andReturn().response.contentAsString

    private fun signup(phone: String, role: String = "STUDENT", extra: String = ""): AuthResponse {
        val body = """{"name":"User ${phone}","phoneNumber":"${phone}","password":"password123","role":"${role}"${
            if (extra.isBlank()) "" else "," + extra
        }}"""
        val response = mockMvc.perform(
            post("/auth/signup").header("X-Device-Id", "dev")
                .contentType(MediaType.APPLICATION_JSON).content(body)
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(response, AuthResponse::class.java)
    }

    /** F9 removed PARENT signup; a legacy guardian-of-record row is created as the console would. */
    private fun legacyParent(phone: String): AuthResponse {
        userRepository.save(UserEntity().apply {
            phoneNumber = phone
            email = phone + "@legacy-parent.test"
            passwordHash = passwordEncoder.encode("password123") ?: error("encode")
            name = "Legacy Parent"
            role = Role.PARENT
            isActive = true
            isVerified = true
        })
        val response = mockMvc.perform(
            post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("""{"identifier":"${phone}","password":"password123"}""")
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(response, AuthResponse::class.java)
    }

    private fun newAdmin(): AuthResponse {
        val admin = UserEntity().apply {
            phoneNumber = "0799000000"
            email = "admin@brainbox.test"
            passwordHash = passwordEncoder.encode("adminpass123") ?: error("encode")
            name = "Platform Admin"
            role = Role.ADMIN
            isActive = true
            isVerified = true
        }
        userRepository.save(admin)
        val response = mockMvc.perform(
            post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("""{"identifier":"admin@brainbox.test","password":"adminpass123"}""")
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(response, AuthResponse::class.java)
    }

    private fun bearer(token: String?) = "Bearer " + token!!

    @Test
    fun `admin lists users and non admins are forbidden`() {
        val admin = newAdmin()
        signup("0722000001")

        val list = mockMvc.perform(
            get("/admin/users?page=0&limit=10").header("Authorization", bearer(admin.sessionToken))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val result = objectMapper.readValue(list, AdminUserListResponse::class.java)
        check(result.total >= 2)
        check(result.users.any { it.role == "ADMIN" })
        check(result.users.any { it.role == "STUDENT" })

        val student = signup("0722000002")
        mockMvc.perform(
            get("/admin/users").header("Authorization", bearer(student.sessionToken))
        ).andExpect(status().isForbidden)

        mockMvc.perform(get("/admin/users")).andExpect(status().isUnauthorized)
    }

    @Test
    fun `approval plus paid tier unlocks full access`() {
        val admin = newAdmin()
        val student = signup("0722000003")
        check(student.accessLevel == "LIMITED")

        mockMvc.perform(
            post("/admin/users/${student.user.id}/approve").header("Authorization", bearer(admin.sessionToken))
        ).andExpect(status().isNoContent)
        mockMvc.perform(
            post("/admin/users/${student.user.id}/subscription").header("Authorization", bearer(admin.sessionToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"tier":"EXPLORER","expiryDate":${Instant.now().plusSeconds(30 * 24 * 3600).toEpochMilli()}}""")
        ).andExpect(status().isNoContent)

        val me = mockMvc.perform(
            get("/auth/me").header("Authorization", bearer(student.sessionToken))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val payload = objectMapper.readValue(me, AuthResponse::class.java)
        check(payload.accessLevel == "FULL")
    }

    @Test
    fun `admin links a parent to a child and the parent sees children`() {
        val admin = newAdmin()
        val parent = legacyParent("0722000004")
        val child = signup("0722000005")

        mockMvc.perform(
            post("/admin/parent-link").header("Authorization", bearer(admin.sessionToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"parentId":"${parent.user.id}","childId":"${child.user.id}"}""")
        ).andExpect(status().isNoContent)

        val me = mockMvc.perform(
            get("/auth/me").header("Authorization", bearer(parent.sessionToken))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val payload = objectMapper.readValue(me, AuthResponse::class.java)
        check(payload.linkedChildren?.size == 1)
        check(payload.linkedChildren!!.single().id == child.user.id)
    }

    @Test
    fun `admin creates teacher with server issued code and student can join`() {
        val admin = newAdmin()
        val student = signup("0722000006", extra = """"schoolName":"CTC High"""")
        val schoolId = student.user.schoolId!!
        approveSchool(schoolId)

        val created = mockMvc.perform(
            post("/admin/schools/${schoolId}/teachers").header("Authorization", bearer(admin.sessionToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name":"Grace Teacher","email":"grace@ctc.test","phoneNumber":"0722777001","subject":"Mathematics"}""")
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val teacher = objectMapper.readValue(created, TeacherPayload::class.java)
        check(teacher.teacherCode == null) { "a normal teacher has no CTC until a class is assigned" }
        check(teacher.subject == "Mathematics")

        // Assigning an owned class promotes the teacher and issues the student-usable code.
        mockMvc.perform(
            post("/admin/schools/${schoolId}/classes").header("Authorization", bearer(admin.sessionToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name":"Grade 4 East","gradeLevel":"Grade 4","subject":"Mathematics","teacherUserId":"${teacher.id}"}""")
        ).andExpect(status().isOk)

        val list = mockMvc.perform(
            get("/admin/schools/${schoolId}/teachers").header("Authorization", bearer(admin.sessionToken))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val assigned = objectMapper.readValue(list, Array<TeacherPayload>::class.java).single { it.id == teacher.id }
        check(assigned.teacherCode != null)
        check(assigned.teacherCode!!.length == 6)

        val joined = signup("0722000007", extra = """"schoolName":"CTC High","teacherCode":"${assigned.teacherCode}"""")
        check(joined.user.joinedTeacherId == teacher.id)
    }

    @Test
    fun `removing a teacher revokes their code`() {
        val admin = newAdmin()
        val student = signup("0722000008", extra = """"schoolName":"Revoke High"""")
        val schoolId = student.user.schoolId!!
        approveSchool(schoolId)
        val created = mockMvc.perform(
            post("/admin/schools/${schoolId}/teachers").header("Authorization", bearer(admin.sessionToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name":"Gone Teacher","email":"gone@revoke.test","phoneNumber":"0722777002"}""")
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val teacher = objectMapper.readValue(created, TeacherPayload::class.java)
        mockMvc.perform(
            post("/admin/schools/${schoolId}/classes").header("Authorization", bearer(admin.sessionToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name":"Grade 4 West","gradeLevel":"Grade 4","subject":"Mathematics","teacherUserId":"${teacher.id}"}""")
        ).andExpect(status().isOk)
        val list = mockMvc.perform(
            get("/admin/schools/${schoolId}/teachers").header("Authorization", bearer(admin.sessionToken))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val assigned = objectMapper.readValue(list, Array<TeacherPayload>::class.java).single { it.id == teacher.id }
        val oldCode = assigned.teacherCode

        mockMvc.perform(
            delete("/admin/schools/${schoolId}/teachers/${teacher.id}").header("Authorization", bearer(admin.sessionToken))
        ).andExpect(status().isNoContent)

        mockMvc.perform(
            post("/auth/signup").contentType(MediaType.APPLICATION_JSON)
                .content("""{"name":"Late Joiner","phoneNumber":"0722000009","password":"password123","role":"STUDENT","teacherCode":"${oldCode}"}""")
        ).andExpect(status().isBadRequest)
    }

    @Test
    fun `admin resets a password to a usable credential`() {
        val admin = newAdmin()
        val student = signup("0722000010")

        val reset = mockMvc.perform(
            post("/admin/users/${student.user.id}/reset-password").header("Authorization", bearer(admin.sessionToken))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val freshPassword = objectMapper.readValue(reset, ResetPasswordResponse::class.java).password
        check(freshPassword.length == 12)

        mockMvc.perform(
            post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("""{"identifier":"0722000010","password":"${freshPassword}"}""")
        ).andExpect(status().isOk)
    }

    @Test
    fun `subscription update rejects unknown tiers`() {
        val admin = newAdmin()
        val student = signup("0722000011")
        mockMvc.perform(
            post("/admin/users/${student.user.id}/subscription").header("Authorization", bearer(admin.sessionToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"tier":"ULTRA"}""")
        ).andExpect(status().isBadRequest)
    }

    @Test
    fun `public school discovery works without a token and detail needs auth`() {
        val discovery = signup("0722000012", extra = """"schoolName":"Discovery Academy"""")
        val other = signup("0722000013", extra = """"schoolName":"Other Academy"""")
        approveSchool(discovery.user.schoolId!!)
        approveSchool(other.user.schoolId!!)

        val all = mockMvc.perform(get("/schools/all")).andExpect(status().isOk)
            .andReturn().response.contentAsString
        val allSchools = objectMapper.readValue(all, Array<SchoolListPayload>::class.java)
        check(allSchools.any { it.name == "Discovery Academy" })
        check(allSchools.any { it.name == "Other Academy" })

        val search = mockMvc.perform(get("/schools/search?query=Discovery"))
            .andExpect(status().isOk).andReturn().response.contentAsString
        val found = objectMapper.readValue(search, Array<SchoolListPayload>::class.java)
        check(found.any { it.name == "Discovery Academy" })
        check(found.none { it.name == "Other Academy" })

        // School detail is public too (landing/web school browsing pre-auth).
        val schoolId = found.first { it.name == "Discovery Academy" }.id
        val detail = mockMvc.perform(get("/schools/${schoolId}"))
            .andExpect(status().isOk).andReturn().response.contentAsString
        check(objectMapper.readValue(detail, SchoolDetailPayload::class.java).basicInfo.name == "Discovery Academy")
        // Invalid identifiers return the public validation error, not 401.
        mockMvc.perform(get("/schools/some-id")).andExpect(status().isBadRequest)
    }

    /** G1.3: a school ICT admin signs in like any teacher account. */
    private fun ictAdmin(schoolId: UUID): AuthResponse {
        val phone = "0799000001"
        userRepository.save(UserEntity().apply {
            phoneNumber = phone
            email = phone + "@ict.test"
            passwordHash = passwordEncoder.encode("password123") ?: error("encode")
            name = "School ICT Admin"
            role = Role.TEACHER
            subRole = SubRole.ICT_ADMIN
            this.schoolId = schoolId
            isActive = true
            isVerified = true
        })
        val response = mockMvc.perform(
            post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"identifier\":\"" + phone + "\",\"password\":\"password123\"}")
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(response, AuthResponse::class.java)
    }

    @Test
    fun `school ICT admin creates teachers in its own school only and blank search lists do not fail`() {
        val platformAdmin = newAdmin()
        val seed = signup("0722000040", extra = """"schoolName":"ICT High"""")
        val schoolId = UUID.fromString(seed.user.schoolId!!)
        approveSchool(schoolId.toString())
        val ict = ictAdmin(schoolId)

        // G1.1: absent and blank free-text search must answer 200, not 500 (Postgres bytea).
        mockMvc.perform(get("/admin/users").header("Authorization", bearer(platformAdmin.sessionToken)))
            .andExpect(status().isOk)
        mockMvc.perform(get("/admin/users?search=").header("Authorization", bearer(platformAdmin.sessionToken)))
            .andExpect(status().isOk)
        mockMvc.perform(get("/admin/schools/" + schoolId + "/teachers").header("Authorization", bearer(ict.sessionToken)))
            .andExpect(status().isOk)
        mockMvc.perform(get("/admin/schools/" + schoolId + "/teachers").header("Authorization", bearer(platformAdmin.sessionToken)))
            .andExpect(status().isOk)

        // G1.3: the school ICT admin may add a teacher to its own school.
        mockMvc.perform(
            post("/admin/schools/" + schoolId + "/teachers").header("Authorization", bearer(ict.sessionToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name":"Own Teacher","email":"own@ict.test","phoneNumber":"0722777003"}""")
        ).andExpect(status().isOk)

        // ... but never another school's teachers.
        val other = schoolRepository.save(SchoolEntity().apply { name = "Other High"; isActive = true })
        mockMvc.perform(
            post("/admin/schools/" + other.id + "/teachers").header("Authorization", bearer(ict.sessionToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name":"Sneaky","email":"sneaky@other.test","phoneNumber":"0722777004"}""")
        ).andExpect(status().isForbidden)
        // The platform admin keeps cross-school reach.
        mockMvc.perform(
            post("/admin/schools/" + other.id + "/teachers").header("Authorization", bearer(platformAdmin.sessionToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"name":"Platform Made","email":"made@other.test","phoneNumber":"0722777005"}""")
        ).andExpect(status().isOk)
    }
}
