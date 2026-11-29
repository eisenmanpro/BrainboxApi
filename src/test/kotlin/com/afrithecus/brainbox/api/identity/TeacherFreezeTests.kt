package com.afrithecus.brainbox.api.identity

import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassSubjectRepository
import com.afrithecus.brainbox.api.identity.entity.SchoolEntity
import com.afrithecus.brainbox.api.identity.entity.TeacherAssignmentStateEntity
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.AccountStatus
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubRole
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.TeacherAssignmentStateRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.identity.web.CreateTeachingAssignmentRequest
import com.afrithecus.brainbox.api.identity.web.UnfreezeTeacherRequest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.temporal.ChronoUnit
import java.util.UUID

/** No-class freeze lifecycle (plan §10): reminders, freeze at the deadline, ICT-admin unfreeze. */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class TeacherFreezeTests(
    @Autowired private val freeze: TeacherFreezeService,
    @Autowired private val assignments: TeacherAssignmentService,
    @Autowired private val roleService: TeacherRoleService,
    @Autowired private val users: UserRepository,
    @Autowired private val schools: SchoolRepository,
    @Autowired private val classes: TeacherClassRepository,
    @Autowired private val states: TeacherAssignmentStateRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
    @Autowired private val clock: Clock,
) {
    private lateinit var schoolId: UUID
    private lateinit var ictAdmin: UserEntity
    private lateinit var teacher: UserEntity
    private lateinit var coral: TeacherClassEntity

    @BeforeEach
    fun setUp() {
        schoolId = schools.save(SchoolEntity().apply {
            name = "Freeze School " + (1000..9999).random()
            isActive = true
        }).id
        ictAdmin = account("ICT Admin", SubRole.ICT_ADMIN)
        teacher = account("No Class Teacher", null)
        coral = classes.save(TeacherClassEntity().apply {
            name = "Coral"
            gradeLevel = "Grade 4"
            schoolId = this@TeacherFreezeTests.schoolId
            subject = "General"
            isActive = true
        })
    }

    @Test
    fun `teacher with no class is frozen at the deadline`() {
        stateAt(clock.instant().minus(1, ChronoUnit.HOURS))
        check(freeze.run() == 1)
        val saved = users.findById(teacher.id).orElseThrow()
        check(saved.verificationStatus == AccountStatus.FROZEN)
        check(!saved.isActive)
        check(states.findById(teacher.id).orElseThrow().frozenForNoClass)
    }

    @Test
    fun `ICT admin unfreeze starts a fresh seven day window`() {
        stateAt(clock.instant().minus(8, ChronoUnit.DAYS))
        freeze.run()
        roleService.unfreeze(
            CurrentUser(ictAdmin.id, ictAdmin.role, ictAdmin.subRole),
            schoolId.toString(), teacher.id.toString(), UnfreezeTeacherRequest("Class assigned after review"),
        )
        val state = states.findById(teacher.id).orElseThrow()
        check(!state.frozenForNoClass)
        check(state.reactivationCount == 1)
        check(state.classDeadlineAt != null)
        check(state.classDeadlineAt!!.isAfter(clock.instant().plus(6, ChronoUnit.DAYS)))
        check(users.findById(teacher.id).orElseThrow().isActive)
    }

    @Test
    fun `a teacher who configured a class is never frozen`() {
        assignments.adminCreate(
            CurrentUser(ictAdmin.id, ictAdmin.role, ictAdmin.subRole), schoolId.toString(), teacher.id.toString(),
            CreateTeachingAssignmentRequest(classId = coral.id.toString(), subjectCodes = listOf("eng")),
        )
        stateAt(clock.instant().minus(1, ChronoUnit.HOURS))
        check(freeze.run() == 0)
        check(states.findById(teacher.id).orElseThrow().classDeadlineAt == null)
        check(users.findById(teacher.id).orElseThrow().isActive)
    }

    @Test
    fun `reminder is sent inside the three day window`() {
        stateAt(clock.instant().plus(2, ChronoUnit.DAYS))
        check(freeze.run() == 0)
        val state = states.findById(teacher.id).orElseThrow()
        check(state.reminder3dSentAt != null)
        check(state.reminder1dSentAt == null)
        check(!state.frozenForNoClass)
    }

    private fun stateAt(deadline: java.time.Instant) {
        states.save(TeacherAssignmentStateEntity().apply {
            teacherId = this@TeacherFreezeTests.teacher.id
            schoolId = this@TeacherFreezeTests.schoolId
            classDeadlineAt = deadline
        })
    }

    private fun account(name: String, subRole: SubRole?): UserEntity {
        val suffix = (100000..999999).random()
        return users.save(UserEntity().apply {
            phoneNumber = "07" + suffix
            email = "tf" + suffix + "@freeze.test"
            passwordHash = passwordEncoder.encode("password123") ?: error("encode")
            this.name = name
            role = Role.TEACHER
            this.subRole = subRole
            schoolId = this@TeacherFreezeTests.schoolId
            verificationStatus = AccountStatus.VERIFIED
            isVerified = true
            isActive = true
        })
    }
}
