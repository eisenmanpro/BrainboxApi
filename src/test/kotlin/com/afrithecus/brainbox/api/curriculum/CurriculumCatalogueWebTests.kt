package com.afrithecus.brainbox.api.curriculum

import com.afrithecus.brainbox.api.auth.web.AuthResponse
import com.afrithecus.brainbox.api.cbcratings.entity.CbcStrandEntity
import com.afrithecus.brainbox.api.cbcratings.repository.CbcStrandRepository
import com.afrithecus.brainbox.api.content.entity.ConceptEntity
import com.afrithecus.brainbox.api.content.repository.ConceptRepository
import com.afrithecus.brainbox.api.curriculum.web.SubjectPayload
import com.afrithecus.brainbox.api.curriculum.web.SubjectStrandsPayload
import com.afrithecus.brainbox.api.identity.entity.SchoolEntity
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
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

/** The canonical subject/strand picker contract introduced by V71. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class CurriculumCatalogueWebTests(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val objectMapper: ObjectMapper,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val schoolRepository: SchoolRepository,
    @Autowired private val strands: CbcStrandRepository,
    @Autowired private val concepts: ConceptRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
) {

    private fun loginToken(): String {
        val school = schoolRepository.save(SchoolEntity().apply {
            name = "Curriculum Test School"
            isActive = true
        })
        val teacher = userRepository.save(UserEntity().apply {
            phoneNumber = "0755710001"
            email = "curriculum@test.local"
            passwordHash = passwordEncoder.encode("password123") ?: error("encode")
            name = "Curriculum Teacher"
            role = Role.TEACHER
            schoolId = school.id
            isActive = true
            isVerified = true
        })
        val body = mockMvc.perform(
            post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"identifier\":\"" + teacher.email + "\",\"password\":\"password123\"}")
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(body, AuthResponse::class.java).sessionToken!!
    }

    @Test
    fun `subject catalogue carries the three-character abbreviation`() {
        val token = loginToken()
        val body = mockMvc.perform(
            get("/curriculum/subjects")
                .header("Authorization", "Bearer " + token)
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val subjects = objectMapper.readValue(body, Array<SubjectPayload>::class.java).toList()
        assertEquals("MAT", subjects.first { it.code == "MAT" }.abbreviation)
        assertEquals("PHY", subjects.first { it.code == "PHY" }.abbreviation)
        assertTrue(subjects.all { it.abbreviation.length == 3 })
        assertEquals(subjects.size, subjects.map { it.abbreviation }.distinct().size)
    }

    @Test
    fun `concepts are offered for a canonical subject`() {
        val token = loginToken()
        concepts.save(ConceptEntity().apply {
            code = "MAT-ALG-01"
            name = "Linear Equations"
            subject = "Mathematics"
            description = "Solve one-variable equations."
        })
        val body = mockMvc.perform(
            get("/curriculum/concepts").param("subject", "MAT")
                .header("Authorization", "Bearer " + token)
        ).andExpect(status().isOk).andReturn().response.contentAsString
        check(body.contains("MAT-ALG-01")) { "concept code must be offered to the generation form" }
        check(body.contains("Linear Equations"))
    }

    @Test
    fun `strands include other grades so any subject can be taught at any grade`() {
        val token = loginToken()
        strands.save(CbcStrandEntity().apply {
            code = "MAT-G8-ALG"
            name = "Grade Eight Algebra"
            descriptor = "Grade 8 algebra"
            gradeLevel = "Grade 8"
            subject = "Mathematics"
            subjectCode = "MAT"
            level = "STRAND"
            sortOrder = 22
        })
        strands.save(CbcStrandEntity().apply {
            code = "MAT-ALL-NUM"
            name = "Whole Numbers Foundations"
            descriptor = "All-grade numbers"
            gradeLevel = "ALL"
            subject = "Mathematics"
            subjectCode = "MAT"
            level = "STRAND"
            sortOrder = 21
        })
        val body = mockMvc.perform(
            get("/curriculum/subjects/MAT/strands").param("grade", "Grade 1")
                .header("Authorization", "Bearer " + token)
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val payload = objectMapper.readValue(body, SubjectStrandsPayload::class.java)
        check(payload.strands.any { it.code == "MAT-G8-ALG" }) {
            "a Grade 1 teacher must still see the Grade 8 algebra strand"
        }
        check(payload.strands.any { it.code == "MAT-ALL-NUM" })
        // Grade 8 sorts first when it is the requested grade.
        val gradeEight = objectMapper.readValue(
            mockMvc.perform(
                get("/curriculum/subjects/MAT/strands").param("grade", "Grade 8")
                    .header("Authorization", "Bearer " + token)
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            SubjectStrandsPayload::class.java,
        )
        assertEquals("MAT-G8-ALG", gradeEight.strands.first { it.name == "Grade Eight Algebra" }.code)
    }

    @Test
    fun `Science and Technology resolves the Integrated Science catalogue`() {
        val token = loginToken()
        strands.save(CbcStrandEntity().apply {
            code = "INT-LIVING-X"
            name = "Living Things Advanced"
            descriptor = "Integrated Science living things"
            gradeLevel = "ALL"
            subject = "Integrated Science"
            subjectCode = "INTS"
            level = "STRAND"
            sortOrder = 8
        })
        val body = mockMvc.perform(
            get("/curriculum/subjects/SCI/strands").param("grade", "Grade 5")
                .header("Authorization", "Bearer " + token)
        ).andExpect(status().isOk).andReturn().response.contentAsString
        check(body.contains("INT-LIVING-X")) { "Science and Technology must bridge to INTS rows" }
    }

    @Test
    fun `all strands expose every learning area for cross-subject pickers`() {
        val token = loginToken()
        strands.save(CbcStrandEntity().apply {
            code = "PHY-NEWTON"
            name = "Newton's Laws"
            descriptor = "Physics"
            gradeLevel = "ALL"
            subject = "Physics"
            subjectCode = "PHY"
            level = "STRAND"
            sortOrder = 145
        })
        strands.save(CbcStrandEntity().apply {
            code = "HIS-KE-NEW"
            name = "Kenyan History Advanced"
            descriptor = "History"
            gradeLevel = "ALL"
            subject = "History"
            subjectCode = "HIS"
            level = "STRAND"
            sortOrder = 157
        })
        val body = mockMvc.perform(
            get("/curriculum/strands")
                .header("Authorization", "Bearer " + token)
        ).andExpect(status().isOk).andReturn().response.contentAsString
        check(body.contains("PHY-NEWTON"))
        check(body.contains("HIS-KE-NEW"))
    }

    @Test
    fun `the migrated catalogue covers every subject and senior grades`() {
        val token = loginToken()
        fun strandsFor(ref: String, grade: String): SubjectStrandsPayload {
            val body = mockMvc.perform(
                get("/curriculum/subjects/$ref/strands").param("grade", grade)
                    .header("Authorization", "Bearer " + token)
            ).andExpect(status().isOk).andReturn().response.contentAsString
            return objectMapper.readValue(body, SubjectStrandsPayload::class.java)
        }
        val maths = strandsFor("MAT", "Grade 10")
        check(maths.strands.any { it.code == "MAT-ALG" }) { "V74 Algebra must back Grade 10 maths" }
        check(maths.strands.any { it.code == "MAT-ALG-S2" && it.level == "SUBSTRAND" }) {
            "Algebra must carry sub-strands"
        }
        check(strandsFor("GEO", "Grade 8").strands.any { it.code == "GEO-PHYS" })
        check(strandsFor("SCI", "Grade 5").strands.any { it.code == "SCI-LIVING" })
        check(strandsFor("CAT", "Grade 3").strands.any { it.code == "CAS-PERF" })
    }

    @Test
    fun `strands resolve by subject code and prefer the requested grade over ALL`() {
        val token = loginToken()
        strands.save(CbcStrandEntity().apply {
            code = "MAT-LEGACY-NUM"
            name = "Numbers"
            descriptor = "Legacy all-grade row"
            gradeLevel = "ALL"
            subject = "Mathematics"
            subjectCode = "MAT"
            level = "STRAND"
            sortOrder = 1
        })
        strands.save(CbcStrandEntity().apply {
            code = "MAT8-NUM-01"
            name = "Numbers"
            descriptor = "Grade 8 row"
            gradeLevel = "Grade 8"
            subject = "Mathematics"
            subjectCode = "MAT"
            level = "STRAND"
            sortOrder = 2
        })

        val body = mockMvc.perform(
            get("/curriculum/subjects/MAT/strands").param("grade", "Grade 8")
                .header("Authorization", "Bearer " + token)
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val payload = objectMapper.readValue(body, SubjectStrandsPayload::class.java)
        assertEquals("MAT", payload.subject.abbreviation)
        assertTrue(payload.strands.any { it.code == "MAT8-NUM-01" })
        assertFalse(payload.strands.any { it.code == "MAT-LEGACY-NUM" })
        assertEquals("MAT8-NUM-01", payload.strands.first { it.name == "Numbers" }.code)
    }
}
