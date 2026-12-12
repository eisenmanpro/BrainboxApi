package com.afrithecus.brainbox.api.conference

import com.afrithecus.brainbox.api.auth.web.AuthResponse
import com.afrithecus.brainbox.api.classes.entity.ClassMembershipEntity
import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.conference.web.ConferenceBookingPayload
import com.afrithecus.brainbox.api.conference.web.ConferenceDiscussionPayload
import com.afrithecus.brainbox.api.conference.web.ConferenceSlotPayload
import com.afrithecus.brainbox.api.identity.entity.SchoolEntity
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubRole
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.notification.web.AppNotificationPayload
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.util.UUID

/** Teacher/parent conferences (doc 04 section 15, api_conference_changes.md). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ConferenceWebTests(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val objectMapper: ObjectMapper,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val classRepository: TeacherClassRepository,
    @Autowired private val membershipRepository: ClassMembershipRepository,
    @Autowired private val schoolRepository: SchoolRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
) {
    private fun school(name: String): SchoolEntity = schoolRepository.save(SchoolEntity().apply { this.name = name })

    private fun user(
        role: Role,
        name: String,
        phone: String,
        parentId: UUID? = null,
        schoolId: UUID? = null,
        grade: String? = if (role == Role.STUDENT) "Grade 4" else null,
        subRole: SubRole? = null,
    ): UserEntity =
        userRepository.save(UserEntity().apply {
            phoneNumber = phone
            email = phone + "@conference.test"
            passwordHash = passwordEncoder.encode("password123") ?: error("encode")
            this.name = name
            this.role = role
            this.parentUserId = parentId
            this.schoolId = schoolId
            this.subRole = subRole
            gradeLevel = grade
            isActive = true
            isVerified = true
        })

    private fun token(user: UserEntity): String {
        val body = mockMvc.perform(
            post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"identifier\":\"" + user.email + "\",\"password\":\"password123\"}")
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(body, AuthResponse::class.java).sessionToken!!
    }

    private fun auth(token: String) = "Bearer " + token

    @Test
    fun `teacher slots, parent booking, reminder, meet link and cancel`() {
        val teacher = user(Role.TEACHER, "Class Teacher", "0755120001")
        val other = user(Role.TEACHER, "Other Teacher", "0755120002")
        val parent = user(Role.PARENT, "Parent One", "0755120003")
        val child = user(Role.STUDENT, "Alice Learner", "0755120004", parentId = parent.id)
        val clazz = classRepository.save(TeacherClassEntity().apply {
            teacherUserId = teacher.id
            name = "Grade 4 South"
            gradeLevel = "Grade 4"
            subject = "Mathematics"
            isActive = true
        })
        membershipRepository.save(ClassMembershipEntity().apply {
            classId = clazz.id
            studentId = child.id
        })
        val t = token(teacher)
        val p = token(parent)

        val slot = ConferenceSlotPayload(
            id = "local_1",
            title = "Parent-Teacher Conference",
            date = System.currentTimeMillis() + 86_400_000L,
            startTime = "10:00",
            endTime = "10:30",
            durationMinutes = 30,
            maxBookings = 1,
            audienceTarget = "WHOLE_SCHOOL",
        )
        val created = objectMapper.readValue(
            mockMvc.perform(post("/teacher/conference/slot").header("Authorization", auth(t))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(slot)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            ConferenceSlotPayload::class.java,
        )
        check(created.id.isNotBlank())
        check(created.id != "local_1")
        check(created.status == "OPEN")
        check(created.teacherName == "Class Teacher")

        // Replay the same client id: no duplicate.
        mockMvc.perform(post("/teacher/conference/slot").header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(slot)))
            .andExpect(status().isOk)
        val slots = objectMapper.readValue(
            mockMvc.perform(get("/teacher/conference/" + teacher.id + "/slots").header("Authorization", auth(t)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<ConferenceSlotPayload>::class.java,
        )
        check(slots.size == 1)

        val updated = objectMapper.readValue(
            mockMvc.perform(put("/teacher/conference/slot").header("Authorization", auth(t))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(slot.copy(id = created.id, title = "Term Conference"))))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            ConferenceSlotPayload::class.java,
        )
        check(updated.title == "Term Conference")

        val parentSlots = objectMapper.readValue(
            mockMvc.perform(get("/parent/conference/slots").header("Authorization", auth(p)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<ConferenceSlotPayload>::class.java,
        )
        check(parentSlots.size == 1)
        check(parentSlots.single().isBooked.not())

        val booking = ConferenceBookingPayload(
            id = "b_local_1", slotId = created.id, childId = child.id.toString(),
            notes = "Needs support with algebra",
        )
        val saved = objectMapper.readValue(
            mockMvc.perform(post("/parent/conference/book").header("Authorization", auth(p))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(booking)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            ConferenceBookingPayload::class.java,
        )
        check(saved.teacherName == "Class Teacher")
        check(saved.parentId == parent.id.toString())
        check(saved.status == "PENDING")
        check(saved.requestedAt != null)

        mockMvc.perform(post("/parent/conference/book").header("Authorization", auth(p))
            .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(booking)))
            .andExpect(status().isOk)

        // A pending request soft-holds the only seat of a maxBookings == 1 slot.
        val heldSlots = objectMapper.readValue(
            mockMvc.perform(get("/parent/conference/slots").header("Authorization", auth(p)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<ConferenceSlotPayload>::class.java,
        )
        check(heldSlots.single().isBooked)
        check(heldSlots.single().status == "FULL")
        val parentBookings = objectMapper.readValue(
            mockMvc.perform(get("/parent/conference/bookings").header("Authorization", auth(p)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<ConferenceBookingPayload>::class.java,
        )
        check(parentBookings.size == 1)

        val teacherBookings = objectMapper.readValue(
            mockMvc.perform(get("/teacher/conference/slot/" + created.id + "/bookings").header("Authorization", auth(t)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<ConferenceBookingPayload>::class.java,
        )
        check(teacherBookings.size == 1)
        check(teacherBookings.single().childName == "Alice Learner")
        check(teacherBookings.single().childGrade == "Grade 4")
        check(teacherBookings.single().status == "PENDING")

        val confirmed = objectMapper.readValue(
            mockMvc.perform(patch("/teacher/conference/booking/" + saved.id + "/status").header("Authorization", auth(t))
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"CONFIRMED\"}"))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            ConferenceBookingPayload::class.java,
        )
        check(confirmed.status == "CONFIRMED")
        check(confirmed.confirmedAt != null)
        // Replaying the decision is idempotent.
        mockMvc.perform(patch("/teacher/conference/booking/" + saved.id + "/status").header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"CONFIRMED\"}"))
            .andExpect(status().isOk)

        // Reminder (JSON string body) notifies the parent once per window.
        mockMvc.perform(post("/teacher/conference/booking/" + saved.id + "/reminder").header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON).content("\"EMAIL\""))
            .andExpect(status().isOk)
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.sent").value(true))
        val notifications = objectMapper.readValue(
            mockMvc.perform(get("/notifications").param("userId", parent.id.toString()).header("Authorization", auth(p)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<AppNotificationPayload>::class.java,
        )
        check(notifications.any { it.title == "Conference reminder" })

        // Stable meet link.
        val link1 = mockMvc.perform(get("/teacher/conference/slot/" + created.id + "/meet-link")
            .header("Authorization", auth(t)))
            .andExpect(status().isOk).andReturn().response.contentAsString
        val link2 = mockMvc.perform(get("/teacher/conference/slot/" + created.id + "/meet-link")
            .header("Authorization", auth(t)))
            .andExpect(status().isOk).andReturn().response.contentAsString
        check(link1.isNotBlank() && link1 == link2)

        // Another teacher is scoped out.
        mockMvc.perform(delete("/teacher/conference/slot/" + created.id).header("Authorization", auth(token(other))))
            .andExpect(status().isForbidden)

        // Parent cancel is repeat-safe and frees the slot.
        mockMvc.perform(delete("/parent/conference/booking/" + saved.id).header("Authorization", auth(p)))
            .andExpect(status().isNoContent)
        mockMvc.perform(delete("/parent/conference/booking/" + saved.id).header("Authorization", auth(p)))
            .andExpect(status().isNoContent)
        check(
            objectMapper.readValue(
                mockMvc.perform(get("/parent/conference/bookings").header("Authorization", auth(p)))
                    .andExpect(status().isOk).andReturn().response.contentAsString,
                Array<ConferenceBookingPayload>::class.java,
            ).isEmpty()
        )
    }

    @Test
    fun `meeting discussion is persisted, idempotent and slot-scoped`() {
        val teacher = user(Role.TEACHER, "Discussing Teacher", "0755120201")
        val other = user(Role.TEACHER, "Unrelated Teacher", "0755120202")
        val t = token(teacher)
        val slot = ConferenceSlotPayload(
            id = "disc_slot_1",
            title = "Grade 6 Consultation",
            date = System.currentTimeMillis() + 86_400_000L,
            startTime = "11:00",
            endTime = "11:30",
            durationMinutes = 30,
            maxBookings = 2,
            isVirtual = true,
            audienceTarget = "GRADE_PARENTS",
            audienceGradeLevel = "Grade 4",
        )
        val created = objectMapper.readValue(
            mockMvc.perform(post("/teacher/conference/slot").header("Authorization", auth(t))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(slot)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            ConferenceSlotPayload::class.java,
        )
        val base = "/teacher/conference/slot/" + created.id + "/discussion"

        // A blank message is rejected before it is stored.
        mockMvc.perform(post(base).header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"cd_blank\",\"body\":\"   \"}"))
            .andExpect(status().isBadRequest)

        val first = objectMapper.readValue(
            mockMvc.perform(post(base).header("Authorization", auth(t))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":\"cd_first\",\"body\":\"Parent asked for a maths plan.\"}"))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            ConferenceDiscussionPayload::class.java,
        )
        check(first.id == "cd_first")
        check(first.body == "Parent asked for a maths plan.")
        check(first.authorName == "Discussing Teacher")
        check(first.authorRole == "TEACHER")
        check(first.slotId == created.id)

        // Replaying the same client id returns the same message, not a second row.
        mockMvc.perform(post(base).header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"id\":\"cd_first\",\"body\":\"Parent asked for a maths plan.\"}"))
            .andExpect(status().isOk)
        val thread = objectMapper.readValue(
            mockMvc.perform(get(base).header("Authorization", auth(t)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<ConferenceDiscussionPayload>::class.java,
        )
        check(thread.size == 1)

        // Another teacher cannot read or write the thread.
        mockMvc.perform(get(base).header("Authorization", auth(token(other))))
            .andExpect(status().isForbidden)
        mockMvc.perform(post(base).header("Authorization", auth(token(other)))
            .contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"cd_other\",\"body\":\"Hijack\"}"))
            .andExpect(status().isForbidden)

        // Delete is scoped to the slot and repeat-safe.
        mockMvc.perform(delete(base + "/cd_first").header("Authorization", auth(t)))
            .andExpect(status().isNoContent)
        mockMvc.perform(delete(base + "/cd_first").header("Authorization", auth(t)))
            .andExpect(status().isNoContent)
        val emptied = objectMapper.readValue(
            mockMvc.perform(get(base).header("Authorization", auth(t)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<ConferenceDiscussionPayload>::class.java,
        )
        check(emptied.isEmpty())

        // The meet link is a real, stable room on the configured service.
        val link1 = mockMvc.perform(get("/teacher/conference/slot/" + created.id + "/meet-link")
            .header("Authorization", auth(t)))
            .andExpect(status().isOk).andReturn().response.contentAsString
        check(link1.trim('"').startsWith("https://") && link1.contains("BrainBox-")) { "unexpected meet link: " + link1 }
        check(link1.contains(created.id.replace("-", "")))
        val link2 = mockMvc.perform(get("/teacher/conference/slot/" + created.id + "/meet-link")
            .header("Authorization", auth(t)))
            .andExpect(status().isOk).andReturn().response.contentAsString
        check(link1 == link2)

        // An in-person slot has no room to join.
        val inPerson = objectMapper.readValue(
            mockMvc.perform(post("/teacher/conference/slot").header("Authorization", auth(t))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(slot.copy(id = "disc_slot_2", title = "On-site meeting", isVirtual = false, location = "Room 4"))))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            ConferenceSlotPayload::class.java,
        )
        mockMvc.perform(get("/teacher/conference/slot/" + inPerson.id + "/meet-link").header("Authorization", auth(t)))
            .andExpect(status().isConflict)
    }

    @Test
    fun `slot validation rejects an impossible window and booking count`() {
        val teacher = user(Role.TEACHER, "Validating Teacher", "0755120203")
        val t = token(teacher)
        val base = ConferenceSlotPayload(
            id = "valid_slot_1",
            title = "Window check",
            date = System.currentTimeMillis() + 86_400_000L,
            startTime = "10:00",
            endTime = "10:30",
            maxBookings = 2,
            audienceTarget = "WHOLE_SCHOOL",
        )
        mockMvc.perform(post("/teacher/conference/slot").header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(base.copy(id = "valid_slot_2", endTime = "09:00"))))
            .andExpect(status().isBadRequest)
        mockMvc.perform(post("/teacher/conference/slot").header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(base.copy(id = "valid_slot_3", maxBookings = 0))))
            .andExpect(status().isBadRequest)
        mockMvc.perform(post("/teacher/conference/slot").header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(base.copy(id = "valid_slot_4", date = 0))))
            .andExpect(status().isBadRequest)
        mockMvc.perform(post("/teacher/conference/slot").header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(base.copy(id = "valid_slot_5", isRecurring = true, recurrenceRule = null))))
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `recurring slot materialises occurrences`() {
        val teacher = user(Role.TEACHER, "Recurring Teacher", "0755120090")
        val t = token(teacher)
        val slot = ConferenceSlotPayload(
            id = "series_1",
            title = "Weekly Check-in",
            date = System.currentTimeMillis() + 86_400_000L,
            startTime = "10:00",
            endTime = "10:30",
            durationMinutes = 30,
            maxBookings = 1,
            audienceTarget = "WHOLE_SCHOOL",
            isRecurring = true,
            recurrenceRule = "FREQ=WEEKLY;COUNT=3",
        )
        val created = objectMapper.readValue(
            mockMvc.perform(post("/teacher/conference/slot").header("Authorization", auth(t))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(slot)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            ConferenceSlotPayload::class.java,
        )
        check(created.isRecurring)
        val slots = objectMapper.readValue(
            mockMvc.perform(get("/teacher/conference/" + teacher.id + "/slots").header("Authorization", auth(t)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<ConferenceSlotPayload>::class.java,
        )
        check(slots.size == 3) { "expected 3 occurrences, got " + slots.size }
        check(slots.map { it.date }.toSet().size == 3)
        check(slots.count { it.isRecurring } == 1)
        // Replaying the create must not duplicate the series.
        mockMvc.perform(post("/teacher/conference/slot").header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(slot)))
            .andExpect(status().isOk)
        val afterReplay = objectMapper.readValue(
            mockMvc.perform(get("/teacher/conference/" + teacher.id + "/slots").header("Authorization", auth(t)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<ConferenceSlotPayload>::class.java,
        )
        check(afterReplay.size == 3)
    }

    @Test
    fun `a learner account books its own conference without a legacy parent row`() {
        val teacher = user(Role.TEACHER, "Self Booking Teacher", "0755120201")
        val learner = user(Role.STUDENT, "Self Booking Learner", "0755120202")
        val clazz = classRepository.save(TeacherClassEntity().apply {
            teacherUserId = teacher.id
            name = "Grade 4 North"
            gradeLevel = "Grade 4"
            subject = "Mathematics"
            isActive = true
        })
        membershipRepository.save(ClassMembershipEntity().apply {
            classId = clazz.id
            studentId = learner.id
        })
        val teacherToken = token(teacher)
        val learnerToken = token(learner)
        val created = objectMapper.readValue(
            mockMvc.perform(post("/teacher/conference/slot").header("Authorization", auth(teacherToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(ConferenceSlotPayload(
                    id = "self_booking_slot",
                    title = "Learner conference",
                    date = System.currentTimeMillis() + 86_400_000L,
                    startTime = "11:00",
                    endTime = "11:30",
                    durationMinutes = 30,
                    maxBookings = 2,
                    audienceTarget = "GRADE_STUDENTS",
                    audienceGradeLevel = "Grade 4",
                ))))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            ConferenceSlotPayload::class.java,
        )
        val visible = objectMapper.readValue(
            mockMvc.perform(get("/parent/conference/slots").header("Authorization", auth(learnerToken)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<ConferenceSlotPayload>::class.java,
        )
        check(visible.any { it.id == created.id })
        val booked = objectMapper.readValue(
            mockMvc.perform(post("/parent/conference/book").header("Authorization", auth(learnerToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(ConferenceBookingPayload(
                    id = "self_booking",
                    slotId = created.id,
                    childId = learner.id.toString(),
                ))))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            ConferenceBookingPayload::class.java,
        )
        check(booked.status == "PENDING")
        check(booked.childId == learner.id.toString())
    }

    @Test
    fun `grade teacher audience is visible only to teachers in that grade`() {
        val school = school("Audience School")
        val host = user(Role.TEACHER, "Host Teacher", "0755120211", schoolId = school.id)
        val gradeFive = user(Role.TEACHER, "Grade Five Teacher", "0755120212", schoolId = school.id)
        val gradeSix = user(Role.TEACHER, "Grade Six Teacher", "0755120213", schoolId = school.id)
        classRepository.save(TeacherClassEntity().apply {
            teacherUserId = gradeFive.id
            schoolId = school.id
            name = "5 East"
            gradeLevel = "Grade 5"
            subject = "Mathematics"
            isActive = true
        })
        classRepository.save(TeacherClassEntity().apply {
            teacherUserId = gradeSix.id
            schoolId = school.id
            name = "6 East"
            gradeLevel = "Grade 6"
            subject = "Mathematics"
            isActive = true
        })
        val hostToken = token(host)
        mockMvc.perform(post("/teacher/conference/slot").header("Authorization", auth(hostToken))
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(ConferenceSlotPayload(
                id = "grade_teacher_slot",
                title = "Grade 5 teachers briefing",
                date = System.currentTimeMillis() + 86_400_000L,
                startTime = "12:00",
                endTime = "12:30",
                durationMinutes = 30,
                maxBookings = 1,
                audienceTarget = "GRADE_TEACHERS",
                audienceGradeLevel = "Grade 5",
            ))))
            .andExpect(status().isOk)
        val invited = objectMapper.readValue(
            mockMvc.perform(get("/teacher/conference/invited").header("Authorization", auth(token(gradeFive))))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<ConferenceSlotPayload>::class.java,
        )
        check(invited.any { it.title == "Grade 5 teachers briefing" }) {
            "invited=" + invited.joinToString { it.id + ":" + it.teacherId + ":" + it.audienceGradeLevel + ":" + it.audienceTarget }
        }
        val notInvited = objectMapper.readValue(
            mockMvc.perform(get("/teacher/conference/invited").header("Authorization", auth(token(gradeSix))))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<ConferenceSlotPayload>::class.java,
        )
        check(notInvited.none { it.title == "Grade 5 teachers briefing" })
    }

    @Test
    fun `learner audience notification names the learner as the subject`() {
        val school = school("Notification School")
        val teacher = user(Role.TEACHER, "Notifying Teacher", "0755120221", schoolId = school.id)
        val learner = user(Role.STUDENT, "Named Learner", "0755120222", schoolId = school.id, grade = "Grade 4")
        val clazz = classRepository.save(TeacherClassEntity().apply {
            teacherUserId = teacher.id
            schoolId = school.id
            name = "4 West"
            gradeLevel = "Grade 4"
            subject = "Mathematics"
            isActive = true
        })
        membershipRepository.save(ClassMembershipEntity().apply {
            classId = clazz.id
            studentId = learner.id
        })
        mockMvc.perform(post("/teacher/conference/slot").header("Authorization", auth(token(teacher)))
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(ConferenceSlotPayload(
                id = "learner_subject_slot",
                title = "Reading check-in",
                date = System.currentTimeMillis() + 86_400_000L,
                startTime = "13:00",
                endTime = "13:30",
                durationMinutes = 30,
                maxBookings = 2,
                audienceTarget = "GRADE_STUDENTS",
                audienceGradeLevel = "Grade 4",
            ))))
            .andExpect(status().isOk)
        val notifications = objectMapper.readValue(
            mockMvc.perform(get("/notifications").param("userId", learner.id.toString())
                .header("Authorization", auth(token(learner))))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            Array<AppNotificationPayload>::class.java,
        )
        check(notifications.any { it.title.contains(learner.name, ignoreCase = true) || it.message.contains(learner.name, ignoreCase = true) }) {
            "notification did not name the learner: " + notifications.joinToString { it.title + " | " + it.message }
        }
    }

    @Test
    fun `a new slot whose end is already past is rejected instead of auto-completing`() {
        val teacher = user(Role.TEACHER, "Past Slot Teacher", "0755120233")
        val t = token(teacher)
        mockMvc.perform(post("/teacher/conference/slot").header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(ConferenceSlotPayload(
                id = "past_slot",
                title = "Already over",
                date = System.currentTimeMillis() - 3_600_000L,
                startTime = "09:00",
                endTime = "09:30",
                durationMinutes = 30,
                maxBookings = 1,
                audienceTarget = "WHOLE_SCHOOL",
            ))))
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `a coordinator can create a slot without a role-length conflict`() {
        val coordinator = user(
            Role.TEACHER,
            "Grade Coordinator",
            "0755120231",
            subRole = SubRole.GRADE_COORDINATOR,
        )
        val created = objectMapper.readValue(
            mockMvc.perform(post("/teacher/conference/slot").header("Authorization", auth(token(coordinator)))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(ConferenceSlotPayload(
                    id = "coordinator_slot",
                    title = "Whole school briefing",
                    date = System.currentTimeMillis() + 86_400_000L,
                    startTime = "14:00",
                    endTime = "14:30",
                    durationMinutes = 30,
                    maxBookings = 1,
                    audienceTarget = "WHOLE_SCHOOL",
                    createdByRole = "GRADE_COORDINATOR",
                ))))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            ConferenceSlotPayload::class.java,
        )
        check(created.createdByRole == "GRADE_COORDINATOR")
    }

    @Test
    fun `a cancellation reason up to 300 characters survives and longer is a clear 400`() {
        val teacher = user(Role.TEACHER, "Cancel Reason Teacher", "0755120232")
        val t = token(teacher)
        val base = ConferenceSlotPayload(
            id = "cancel_reason_slot",
            title = "Cancel reason slot",
            date = System.currentTimeMillis() + 86_400_000L,
            startTime = "15:00",
            endTime = "15:30",
            durationMinutes = 30,
            maxBookings = 1,
            audienceTarget = "WHOLE_SCHOOL",
        )
        val created = objectMapper.readValue(
            mockMvc.perform(post("/teacher/conference/slot").header("Authorization", auth(t))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(base)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            ConferenceSlotPayload::class.java,
        )
        val reason = "x".repeat(300)
        val cancelled = objectMapper.readValue(
            mockMvc.perform(put("/teacher/conference/slot").header("Authorization", auth(t))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(created.copy(status = "CANCELLED", cancellationReason = reason))))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            ConferenceSlotPayload::class.java,
        )
        check(cancelled.cancellationReason == reason)
        mockMvc.perform(put("/teacher/conference/slot").header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(created.copy(status = "CANCELLED", cancellationReason = reason + "x"))))
            .andExpect(status().isBadRequest)
    }

    @Test
    fun `a teacher can paste a custom meeting link and invalid links are rejected`() {
        val teacher = user(Role.TEACHER, "Custom Link Teacher", "0755120233")
        val t = token(teacher)
        val custom = "https://meet.google.com/abc-defg-hij"
        val base = ConferenceSlotPayload(
            id = "custom_link_slot",
            title = "Custom link slot",
            date = System.currentTimeMillis() + 86_400_000L,
            startTime = "16:00",
            endTime = "16:30",
            durationMinutes = 30,
            maxBookings = 1,
            isVirtual = true,
            audienceTarget = "WHOLE_SCHOOL",
            meetLink = custom,
        )
        val created = objectMapper.readValue(
            mockMvc.perform(post("/teacher/conference/slot").header("Authorization", auth(t))
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(base)))
                .andExpect(status().isOk).andReturn().response.contentAsString,
            ConferenceSlotPayload::class.java,
        )
        check(created.meetLink == custom)
        // The join path returns the pasted link verbatim; it never overwrites it
        // with a generated Brainbox room.
        val resolved = mockMvc.perform(get("/teacher/conference/slot/" + created.id + "/meet-link")
            .header("Authorization", auth(t)))
            .andExpect(status().isOk).andReturn().response.contentAsString
        check(resolved == custom)

        // A relative or non-web link is rejected before the slot is stored.
        mockMvc.perform(post("/teacher/conference/slot").header("Authorization", auth(t))
            .contentType(MediaType.APPLICATION_JSON)
            .content(objectMapper.writeValueAsString(base.copy(id = "custom_link_bad", meetLink = "javascript:alert(1)"))))
            .andExpect(status().isBadRequest)
    }
}
