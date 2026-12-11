package com.afrithecus.brainbox.api.auth

import com.afrithecus.brainbox.api.auth.web.AuthResponse
import com.afrithecus.brainbox.api.identity.entity.SchoolEntity
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.AccountStatus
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

/**
 * A pending first ICT admin verifies their email and receives a session, but must remain
 * powerless: they may read their own state, not approve themselves or anyone else. This
 * locks the account-surface split in AccountStateFilter.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class PendingAccountGateWebTests(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val objectMapper: ObjectMapper,
    @Autowired private val users: UserRepository,
    @Autowired private val schools: SchoolRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
) {

    private lateinit var school: SchoolEntity
    private lateinit var pendingAdmin: UserEntity
    private lateinit var pendingTeacher: UserEntity

    private fun user(name: String, phone: String, subRole: SubRole? = null): UserEntity =
        users.save(UserEntity().apply {
            this.name = name
            phoneNumber = phone
            email = phone + "@pending-gate.test"
            passwordHash = passwordEncoder.encode("password123") ?: error("encode")
            role = Role.TEACHER
            this.subRole = subRole
            schoolId = this@PendingAccountGateWebTests.school.id
            isActive = true
            isVerified = false
            verificationStatus = AccountStatus.PENDING_VERIFICATION
            emailVerificationRequired = false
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
        school = schools.save(SchoolEntity().apply { name = "Pending Gate School"; isActive = true })
        pendingAdmin = user("Pending Admin", "0777900001", SubRole.ICT_ADMIN)
        pendingTeacher = user("Pending Teacher", "0777900002")
    }

    @Test
    fun `a pending admin can read their own state but cannot approve anyone`() {
        val token = login("0777900001")

        mockMvc.perform(get("/auth/me").header("Authorization", "Bearer " + token))
            .andExpect(status().isOk)

        // Self-approval is refused by the account-state gate before the service sees it.
        val selfApproval = mockMvc.perform(
            post("/auth/teachers/" + pendingAdmin.id + "/approve")
                .header("Authorization", "Bearer " + token)
        ).andExpect(status().isForbidden).andReturn().response.contentAsString
        check(selfApproval.contains("ACCOUNT_PENDING")) { "got " + selfApproval }

        // Another teacher remains pending too.
        mockMvc.perform(
            post("/auth/teachers/" + pendingTeacher.id + "/approve")
                .header("Authorization", "Bearer " + token)
        ).andExpect(status().isForbidden)

        // A pending class teacher cannot read the learner queue either.
        mockMvc.perform(get("/auth/students/pending").header("Authorization", "Bearer " + login("0777900002")))
            .andExpect(status().isForbidden)
    }
}
