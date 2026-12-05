package com.afrithecus.brainbox.api.identity

import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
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
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.identity.web.ChangeTeacherRoleRequest
import com.afrithecus.brainbox.api.identity.web.CreateTeachingAssignmentRequest
import com.afrithecus.brainbox.api.identity.web.UpdateTeachingAssignmentRequest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Subject-teaching CRUD (plan §7): class+subject assignment, conflicts, ownership exclusion. */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class TeacherAssignmentTests(
    @Autowired private val service: TeacherAssignmentService,
    @Autowired private val roleService: TeacherRoleService,
    @Autowired private val users: UserRepository,
    @Autowired private val schools: SchoolRepository,
    @Autowired private val classes: TeacherClassRepository,
    @Autowired private val assignments: TeacherClassSubjectRepository,
    @Autowired private val states: TeacherAssignmentStateRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
) {
    private lateinit var schoolId: UUID
    private lateinit var ictAdmin: UserEntity
    private lateinit var teacher: UserEntity
    private lateinit var otherTeacher: UserEntity
    private lateinit var blue: TeacherClassEntity
    private lateinit var coral: TeacherClassEntity

    @BeforeEach
    fun setUp() {
        schoolId = schools.save(SchoolEntity().apply {
            name = "Assignment School " + (1000..9999).random()
            isActive = true
        }).id
        ictAdmin = account("ICT Admin", SubRole.ICT_ADMIN)
        teacher = account("Normal Teacher", null)
        otherTeacher = account("Other Teacher", null)
        blue = klass("Blue", "Grade 4", null)
        coral = klass("Coral", "Grade 4", null)
    }

    @Test
    fun `admin assigns classes and subjects then teacher sees them`() {
        val list = service.adminCreate(
            actor(), schoolId.toString(), teacher.id.toString(),
            CreateTeachingAssignmentRequest(classId = coral.id.toString(), subjectCodes = listOf("eng", "mat")),
        )
        check(list.size == 1)
        check(list.single().classId == coral.id.toString())
        check(list.single().subjectCodes == listOf("eng", "mat"))
        check(list.single().source == "ICT_ADMIN")
        check(assignments.findAllByTeacherIdOrderByCreatedAtAsc(teacher.id).size == 2)
        check(states.findById(teacher.id).orElseThrow().classDeadlineAt == null)

        val my = service.myClasses(CurrentUser(teacher.id, teacher.role, teacher.subRole))
        check(my.role == "NORMAL")
        check(my.ownedClass == null)
        check(my.teachingAssignments.single().className == "Coral")
    }

    @Test
    fun `teacher records the subjects they teach in a class they own`() {
        service.selfCreate(
            CurrentUser(teacher.id, teacher.role, teacher.subRole),
            CreateTeachingAssignmentRequest(classId = coral.id.toString(), subjectCodes = listOf("sci")),
        )
        check(assignments.findAllByTeacherIdOrderByCreatedAtAsc(teacher.id).single().source == "TEACHER")

        roleService.changeRole(
            actor(), schoolId.toString(), teacher.id.toString(),
            ChangeTeacherRoleRequest(role = "CTEACHER", ownedClassId = blue.id.toString()),
        )
        val afterOwnership = service.selfCreate(
            CurrentUser(teacher.id, teacher.role, teacher.subRole),
            CreateTeachingAssignmentRequest(classId = blue.id.toString(), subjectCodes = listOf("eng")),
        )
        check(afterOwnership.ownedClass?.subjectCodes == listOf("eng"))
        check(afterOwnership.teachingAssignments.none { it.classId == blue.id.toString() })
    }

    @Test
    fun `one teacher per subject per class`() {
        service.adminCreate(
            actor(), schoolId.toString(), teacher.id.toString(),
            CreateTeachingAssignmentRequest(classId = coral.id.toString(), subjectCodes = listOf("mat")),
        )
        expect(ApiErrorCode.CONFLICT) {
            service.adminCreate(
                actor(), schoolId.toString(), otherTeacher.id.toString(),
                CreateTeachingAssignmentRequest(classId = coral.id.toString(), subjectCodes = listOf("mat")),
            )
        }
    }

    @Test
    fun `removing the last class starts the seven day clock`() {
        service.adminCreate(
            actor(), schoolId.toString(), teacher.id.toString(),
            CreateTeachingAssignmentRequest(classId = coral.id.toString(), subjectCodes = listOf("eng")),
        )
        service.adminDelete(actor(), schoolId.toString(), teacher.id.toString(), coral.id.toString())
        check(assignments.findAllByTeacherIdOrderByCreatedAtAsc(teacher.id).isEmpty())
        check(states.findById(teacher.id).orElseThrow().classDeadlineAt != null)
    }

    @Test
    fun `invalid subject is rejected`() {
        expect(ApiErrorCode.INVALID_ARGUMENT) {
            service.adminCreate(
                actor(), schoolId.toString(), teacher.id.toString(),
                CreateTeachingAssignmentRequest(classId = coral.id.toString(), subjectCodes = listOf("not-a-subject")),
            )
        }
    }

    @Test
    fun `updating replaces the subject set`() {
        service.adminCreate(
            actor(), schoolId.toString(), teacher.id.toString(),
            CreateTeachingAssignmentRequest(classId = coral.id.toString(), subjectCodes = listOf("eng", "mat")),
        )
        val list = service.adminUpdate(
            actor(), schoolId.toString(), teacher.id.toString(), coral.id.toString(),
            UpdateTeachingAssignmentRequest(subjectCodes = listOf("sci")),
        )
        check(list.single().subjectCodes == listOf("sci"))
        check(assignments.findAllByTeacherIdOrderByCreatedAtAsc(teacher.id).single().subjectCode == "sci")
    }

    private fun actor() = CurrentUser(ictAdmin.id, ictAdmin.role, ictAdmin.subRole)

    private fun account(name: String, subRole: SubRole?): UserEntity {
        val suffix = (100000..999999).random()
        return users.save(UserEntity().apply {
            phoneNumber = "07" + suffix
            email = "ta" + suffix + "@assignment.test"
            passwordHash = passwordEncoder.encode("password123") ?: error("encode")
            this.name = name
            role = Role.TEACHER
            this.subRole = subRole
            schoolId = this@TeacherAssignmentTests.schoolId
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
            schoolId = this@TeacherAssignmentTests.schoolId
            subject = "General"
            isActive = true
        })

    private inline fun expect(code: ApiErrorCode, block: () -> Unit) {
        val error = runCatching(block).exceptionOrNull()
        check(error is ApiException && error.code == code) { "expected $code, got $error" }
    }
}
