package com.afrithecus.brainbox.api.identity

import com.afrithecus.brainbox.api.classes.TeacherAccessPolicy
import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.entity.TeacherClassSubjectEntity
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassSubjectRepository
import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.identity.entity.SchoolEntity
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.AccountStatus
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubRole
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.TeacherAssignmentStateRepository
import com.afrithecus.brainbox.api.identity.repository.TeacherRoleEventRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.identity.web.ChangeTeacherRoleRequest
import com.afrithecus.brainbox.api.traditional.entity.TraditionalCaptureLockEntity
import com.afrithecus.brainbox.api.traditional.entity.TraditionalExamEntity
import com.afrithecus.brainbox.api.traditional.model.ExamTerm
import com.afrithecus.brainbox.api.traditional.model.TraditionalExamStatus
import com.afrithecus.brainbox.api.traditional.repository.TraditionalCaptureLockRepository
import com.afrithecus.brainbox.api.traditional.repository.TraditionalExamRepository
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

/**
 * Teacher role/class lifecycle (docs/teacher_role_class_lifecycle_plan.md).
 * Proves the two relationships stay separate: ownership is exactly one class and is released on
 * demotion, while subject-teaching rows survive; credentials are never re-pointed.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class TeacherRoleLifecycleTests(
    @Autowired private val roleService: TeacherRoleService,
    @Autowired private val users: UserRepository,
    @Autowired private val schools: SchoolRepository,
    @Autowired private val classes: TeacherClassRepository,
    @Autowired private val teaching: TeacherClassSubjectRepository,
    @Autowired private val states: TeacherAssignmentStateRepository,
    @Autowired private val events: TeacherRoleEventRepository,
    @Autowired private val captureLocks: TraditionalCaptureLockRepository,
    @Autowired private val exams: TraditionalExamRepository,
    @Autowired private val accessPolicy: TeacherAccessPolicy,
    @Autowired private val roleInvariant: TeacherRoleInvariant,
    @Autowired private val passwordEncoder: PasswordEncoder,
    @Autowired private val clock: Clock,
) {
    private lateinit var schoolId: UUID
    private lateinit var ictAdmin: UserEntity
    private lateinit var normal: UserEntity
    private lateinit var normalTwo: UserEntity
    private lateinit var blue: TeacherClassEntity
    private lateinit var coral: TeacherClassEntity

    @BeforeEach
    fun setUp() {
        schoolId = schools.save(SchoolEntity().apply {
            name = "Role Lifecycle School " + (1000..9999).random()
            isActive = true
        }).id
        ictAdmin = account("ICT Admin", null, null, SubRole.ICT_ADMIN)
        normal = account("Joseph Mwangi", "Grade 4", null, null)
        normalTwo = account("Samuel Otieno", "Grade 4", null, null)
        blue = klass("Blue", "Grade 4", null)
        coral = klass("Coral", "Grade 4", null)
    }

    @Test
    fun `normal to class teacher assigns one class and keeps credentials`() {
        val before = user(normal)
        val result = roleService.changeRole(
            actor(),
            schoolId.toString(),
            normal.id.toString(),
            ChangeTeacherRoleRequest(role = "CTEACHER", ownedClassId = blue.id.toString()),
        )

        val after = user(normal)
        check(after.subRole == SubRole.CTEACHER)
        check(after.email == before.email && after.phoneNumber == before.phoneNumber && after.passwordHash == before.passwordHash)
        check(classes.findById(blue.id).orElseThrow().teacherUserId == normal.id)
        check(result.role == "CTEACHER" && result.ownedClassName == "Blue")
        check(states.findById(normal.id).orElseThrow().classDeadlineAt == null)
    }

    @Test
    fun `class teacher demoted to normal releases the class and starts the seven day clock`() {
        promote(normal, blue)
        val before = user(normal)

        roleService.changeRole(actor(), schoolId.toString(), normal.id.toString(), ChangeTeacherRoleRequest(role = "NORMAL"))

        val after = user(normal)
        check(after.subRole == null)
        check(after.gradeLevel == null)
        check(after.email == before.email && after.phoneNumber == before.phoneNumber)
        check(classes.findById(blue.id).orElseThrow().teacherUserId == null) { "class must return to the unassigned pool" }
        val state = states.findById(normal.id).orElseThrow()
        check(!state.frozenForNoClass)
        check(state.classDeadlineAt != null)
        val days = ChronoUnit.DAYS.between(clock.instant(), state.classDeadlineAt)
        check(days in 6..7) { "deadline should be ~7 days, got $days" }
        check(events.findAllByTeacherIdOrderByCreatedAtDesc(normal.id).isNotEmpty())
    }

    @Test
    fun `teaching assignments survive demotion and keep the teacher out of the clock`() {
        promote(normal, blue)
        teaching.save(TeacherClassSubjectEntity().apply {
            this.schoolId = this@TeacherRoleLifecycleTests.schoolId
            teacherId = normal.id
            classId = coral.id
            subjectCode = "eng"
            source = "ICT_ADMIN"
        })

        roleService.changeRole(actor(), schoolId.toString(), normal.id.toString(), ChangeTeacherRoleRequest(role = "NORMAL"))

        check(classes.findById(blue.id).orElseThrow().teacherUserId == null)
        check(teaching.findAllByTeacherIdOrderByCreatedAtAsc(normal.id).any { it.classId == coral.id && it.subjectCode == "eng" })
        check(states.findById(normal.id).orElseThrow().classDeadlineAt == null) { "a subject teaching class counts as configured" }
    }

    @Test
    fun `coordinator demoted back to class teacher keeps the class`() {
        promote(normal, blue)
        roleService.changeRole(
            actor(),
            schoolId.toString(),
            normal.id.toString(),
            ChangeTeacherRoleRequest(role = "GRADE_COORDINATOR", gradeLevel = "Grade 4"),
        )
        check(user(normal).subRole == SubRole.GRADE_COORDINATOR)

        roleService.changeRole(actor(), schoolId.toString(), normal.id.toString(), ChangeTeacherRoleRequest(role = "CTEACHER"))

        val after = user(normal)
        check(after.subRole == SubRole.CTEACHER)
        check(classes.findById(blue.id).orElseThrow().teacherUserId == normal.id) { "coordinator keeps their class on demotion" }
        check(after.gradeLevel == "Grade 4")
    }

    @Test
    fun `a new coordinator replaces the old holder who keeps their class`() {
        promote(normal, blue)
        promote(normalTwo, coral)
        roleService.changeRole(
            actor(),
            schoolId.toString(),
            normal.id.toString(),
            ChangeTeacherRoleRequest(role = "GRADE_COORDINATOR", gradeLevel = "Grade 4"),
        )

        roleService.changeRole(
            actor(),
            schoolId.toString(),
            normalTwo.id.toString(),
            ChangeTeacherRoleRequest(role = "GRADE_COORDINATOR", gradeLevel = "Grade 4"),
        )

        check(user(normalTwo).subRole == SubRole.GRADE_COORDINATOR)
        check(user(normal).subRole == SubRole.CTEACHER)
        check(classes.findById(blue.id).orElseThrow().teacherUserId == normal.id)
        check(classes.findById(coral.id).orElseThrow().teacherUserId == normalTwo.id)
        val coordinators = users.findAllBySchoolIdAndSubRoleAndIsActiveTrue(schoolId, SubRole.GRADE_COORDINATOR)
        check(coordinators.size == 1 && coordinators.single().id == normalTwo.id)
    }

    @Test
    fun `promotion to class teacher requires an unowned class`() {
        promote(normal, blue)
        expect(ApiErrorCode.INVALID_ARGUMENT) {
            roleService.changeRole(actor(), schoolId.toString(), normalTwo.id.toString(), ChangeTeacherRoleRequest(role = "CTEACHER"))
        }
        expect(ApiErrorCode.CONFLICT) {
            roleService.changeRole(
                actor(),
                schoolId.toString(),
                normalTwo.id.toString(),
                ChangeTeacherRoleRequest(role = "CTEACHER", ownedClassId = blue.id.toString()),
            )
        }
    }

    @Test
    fun `capture lock blocks a demotion that would release the class`() {
        promote(normal, blue)
        val exam = exams.save(TraditionalExamEntity().apply {
            title = "Mid-term capture"
            term = ExamTerm.TERM_1
            gradeLevel = "Grade 4"
            year = 2026
            status = TraditionalExamStatus.IN_PROGRESS
            maxScore = 100
            schoolId = this@TeacherRoleLifecycleTests.schoolId
            createdBy = normal.id
        })
        captureLocks.save(TraditionalCaptureLockEntity().apply {
            examId = exam.id
            teacherId = normal.id
            classId = blue.id
            classTag = blue.name
        })
        expect(ApiErrorCode.CONFLICT) {
            roleService.changeRole(actor(), schoolId.toString(), normal.id.toString(), ChangeTeacherRoleRequest(role = "NORMAL"))
        }
        check(classes.findById(blue.id).orElseThrow().teacherUserId == normal.id) { "blocked demotion must not release the class" }
    }

    @Test
    fun `an admin cannot change their own role`() {
        expect(ApiErrorCode.CONFLICT) {
            roleService.changeRole(actor(), schoolId.toString(), ictAdmin.id.toString(), ChangeTeacherRoleRequest(role = "CTEACHER", ownedClassId = blue.id.toString()))
        }
    }

    @Test
    fun `access policy separates ownership from subject teaching`() {
        promote(normal, blue)
        teaching.save(TeacherClassSubjectEntity().apply {
            this.schoolId = this@TeacherRoleLifecycleTests.schoolId
            teacherId = normal.id
            classId = coral.id
            subjectCode = "mat"
            source = "TEACHER"
        })

        check(accessPolicy.ownedClass(normal.id)?.id == blue.id)
        check(!accessPolicy.canAuthor(normal.id, blue.id, "anything")) { "ownership alone does not cover subjects" }
        teaching.save(TeacherClassSubjectEntity().apply {
            this.schoolId = this@TeacherRoleLifecycleTests.schoolId
            teacherId = normal.id
            classId = blue.id
            subjectCode = "eng"
            source = "TEACHER"
        })
        check(accessPolicy.canAuthor(normal.id, blue.id, "eng"))
        check(!accessPolicy.canAuthor(normal.id, blue.id, "anything"))
        check(accessPolicy.canAuthor(normal.id, coral.id, "mat"))
        check(!accessPolicy.canAuthor(normal.id, coral.id, "eng"))
        check(accessPolicy.classesForTeacher(normal.id).map { it.id }.toSet() == setOf(blue.id, coral.id))
        check(accessPolicy.subjectScope(normal.id, blue.id) == setOf("eng"))
        check(accessPolicy.subjectScope(normal.id, coral.id) == setOf("mat"))
    }

    // ---------------------------------------------------------------- role invariant

    @Test
    fun `classless CTEACHER falls back to an ordinary teacher`() {
        val stray = account("Stray Class Teacher", "Grade 4", null, SubRole.CTEACHER)
        check(roleInvariant.normalize(stray))
        val reloaded = user(stray)
        check(reloaded.subRole == null)
        check(reloaded.gradeLevel == null)
        check(roleInvariant.effectiveSubRole(reloaded) == null)
    }

    @Test
    fun `CTEACHER with an owned class keeps the role`() {
        val owner = account("Real Class Teacher", "Grade 4", null, SubRole.CTEACHER)
        klass("Pink", "Grade 4", owner)
        check(!roleInvariant.normalize(owner))
        check(user(owner).subRole == SubRole.CTEACHER)
    }

    @Test
    fun `coordinator without a class is not silently demoted`() {
        val coordinator = account("Subject Coordinator", "Grade 4", null, SubRole.GRADE_COORDINATOR)
        check(!roleInvariant.normalize(coordinator))
        check(user(coordinator).subRole == SubRole.GRADE_COORDINATOR)
    }

    // ---------------------------------------------------------------- fixtures

    private fun actor() = CurrentUser(ictAdmin.id, ictAdmin.role, ictAdmin.subRole)

    private fun user(entity: UserEntity) = users.findById(entity.id).orElseThrow()

    private fun promote(teacher: UserEntity, clazz: TeacherClassEntity) {
        roleService.changeRole(
            actor(),
            schoolId.toString(),
            teacher.id.toString(),
            ChangeTeacherRoleRequest(role = "CTEACHER", ownedClassId = clazz.id.toString()),
        )
    }

    private fun account(name: String, grade: String?, clazz: String?, subRole: SubRole?): UserEntity {
        val suffix = (100000..999999).random()
        return users.save(UserEntity().apply {
            phoneNumber = "07" + suffix
            email = "rl" + suffix + "@role.test"
            passwordHash = passwordEncoder.encode("password123") ?: error("encode")
            this.name = name
            role = Role.TEACHER
            this.subRole = subRole
            schoolId = this@TeacherRoleLifecycleTests.schoolId
            gradeLevel = grade
            verificationStatus = AccountStatus.VERIFIED
            isVerified = true
            isActive = true
        })
    }

    private fun klass(name: String, grade: String, owner: UserEntity?): TeacherClassEntity =
        classes.save(TeacherClassEntity().apply {
            this.name = name
            gradeLevel = grade
            teacherUserId = owner?.id
            schoolId = this@TeacherRoleLifecycleTests.schoolId
            subject = "General"
            isActive = true
        })

    private inline fun expect(code: ApiErrorCode, block: () -> Unit) {
        val error = runCatching(block).exceptionOrNull()
        check(error is ApiException && error.code == code) { "expected $code, got $error" }
    }
}
