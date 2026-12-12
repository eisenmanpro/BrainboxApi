package com.afrithecus.brainbox.api.cbcratings

import com.afrithecus.brainbox.api.classes.ClassService
import com.afrithecus.brainbox.api.classes.entity.ClassMembershipEntity
import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.entity.TeacherClassSubjectEntity
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassSubjectRepository
import com.afrithecus.brainbox.api.cbcratings.entity.CbcRatingEntity
import com.afrithecus.brainbox.api.cbcratings.entity.CbcStrandEntity
import com.afrithecus.brainbox.api.cbcratings.repository.CbcRatingRepository
import com.afrithecus.brainbox.api.cbcratings.repository.CbcStrandRepository
import com.afrithecus.brainbox.api.identity.entity.SchoolEntity
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/**
 * The CBC class page is shared by four different views:
 * - owner/CTeacher and coordinator: the whole class;
 * - ICT admin: any class in the school;
 * - normal teacher: every class where they teach a subject, but only those subjects.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class CbcSubjectScopeTests(
    @Autowired private val users: UserRepository,
    @Autowired private val schools: SchoolRepository,
    @Autowired private val classes: TeacherClassRepository,
    @Autowired private val memberships: ClassMembershipRepository,
    @Autowired private val classroomSubjects: TeacherClassSubjectRepository,
    @Autowired private val strands: CbcStrandRepository,
    @Autowired private val ratings: CbcRatingRepository,
    @Autowired private val classService: ClassService,
    @Autowired private val cbc: CbcAnalyticsService,
    @Autowired private val passwordEncoder: PasswordEncoder,
) {

    private fun account(role: Role, name: String, schoolId: UUID): UserEntity =
        users.save(UserEntity().apply {
            phoneNumber = "0755099" + (1000..9999).random()
            email = phoneNumber + "@cbc-scope.test"
            passwordHash = passwordEncoder.encode("password123") ?: error("encode")
            this.name = name
            this.role = role
            this.schoolId = schoolId
            gradeLevel = if (role == Role.STUDENT) "Grade 4" else null
            isActive = true
            isVerified = true
        })

    private fun strand(code: String, name: String, subject: String): CbcStrandEntity =
        strands.save(CbcStrandEntity().apply {
            this.code = code
            this.name = name
            descriptor = name + " descriptor"
            gradeLevel = "Grade 4"
            this.subject = subject
            level = "STRAND"
            sortOrder = 950
        })

    /**
     * A normal teacher assigned Mathematics in a class they do not own must get the class
     * in the selector, see only Mathematics strands, and get the same scoped card for a
     * learner. The owner still gets the whole class.
     */
    @Test
    fun `normal teacher sees assigned class and only the subjects they teach`() {
        val school = schools.save(SchoolEntity().apply { name = "CBC scope school"; isActive = true })
        val owner = account(Role.TEACHER, "Class Owner", school.id)
        val subjectTeacher = account(Role.TEACHER, "Math Teacher", school.id)
        val learner = account(Role.STUDENT, "Scoped Learner", school.id)
        val clazz = classes.save(TeacherClassEntity().apply {
            teacherUserId = owner.id
            this.schoolId = school.id
            name = "Grade 4 Scope"
            gradeLevel = "Grade 4"
            subject = "General"
            isActive = true
        })
        memberships.save(ClassMembershipEntity().apply {
            classId = clazz.id
            studentId = learner.id
        })
        classroomSubjects.save(TeacherClassSubjectEntity().apply {
            schoolId = school.id
            teacherId = subjectTeacher.id
            classId = clazz.id
            subjectCode = "mat"
            assignedBy = owner.id
        })

        val math = strand("SCOPE-MAT", "Scoped Mathematics", "Mathematics")
        val english = strand("SCOPE-ENG", "Scoped English", "English")
        val term = "TERM_2"
        listOf(math to "EXCEEDING", english to "BELOW").forEach { (row, rating) ->
            ratings.save(CbcRatingEntity().apply {
                studentId = learner.id
                strandCode = row.code
                this.term = term
                this.rating = rating
                teacherId = owner.id
                ratedAt = Instant.now()
            })
        }

        val assignedClasses = classService.teacherClasses(subjectTeacher)
        check(assignedClasses.any { it.classId == clazz.id.toString() }) {
            "a normal teacher's assigned class must appear in teacher/classes"
        }

        // The UI asks for "Term 2 2026"; the stored seed rows use TERM_2.
        val report = cbc.classReport(subjectTeacher, clazz.id.toString(), "Term 2 2026")
        check(report.strandMastery.map { it.strandCode } == listOf(math.code)) {
            "normal teacher must only see assigned subject strands, got " + report.strandMastery.map { it.strandCode }
        }
        check(report.subjectTeacherPerformance.single().subject == "Mathematics")
        check(report.classAverageOrZero() > 0)

        val ownerReport = cbc.classReport(owner, clazz.id.toString(), "TERM_2")
        check(ownerReport.strandMastery.map { it.strandCode }.toSet() == setOf(math.code, english.code))

        val card = cbc.studentReport(subjectTeacher, learner.id.toString(), "Term 2 2026")
        check(card.strandRatings.map { it.strandCode } == listOf(math.code)) {
            "a normal teacher's learner card must be subject scoped, got " + card.strandRatings.map { it.strandCode }
        }
    }

    private fun com.afrithecus.brainbox.api.cbcratings.web.CbcClassReportPayload.classAverageOrZero(): Double =
        if (strandMastery.isEmpty()) 0.0 else strandMastery.map { it.classAverage }.average()

    /** A human term label resolves legacy TERM_n rows without losing the selected label. */
    @Test
    fun `human term aliases read legacy term rows`() {
        val school = schools.save(SchoolEntity().apply { name = "CBC term alias school"; isActive = true })
        val teacher = account(Role.TEACHER, "Alias Teacher", school.id)
        val learner = account(Role.STUDENT, "Alias Learner", school.id)
        val clazz = classes.save(TeacherClassEntity().apply {
            teacherUserId = teacher.id
            this.schoolId = school.id
            name = "Grade 4 Alias"
            gradeLevel = "Grade 4"
            subject = "General"
            isActive = true
        })
        memberships.save(ClassMembershipEntity().apply { classId = clazz.id; studentId = learner.id })
        val row = strand("ALIAS-MAT", "Alias Mathematics", "Mathematics")
        ratings.save(CbcRatingEntity().apply {
            studentId = learner.id
            strandCode = row.code
            term = "TERM_2"
            rating = "MEETING"
            teacherId = teacher.id
            ratedAt = Instant.now()
        })
        val report = cbc.classReport(teacher, clazz.id.toString(), "Term 2 " + Instant.now().atZone(ZoneOffset.UTC).year)
        check(report.strandMastery.single().strandCode == row.code)
        check(report.overallClassAverage == 70.0)
    }

    /**
     * A strand's stable subject_code is enough even when its display name does not
     * match the assignment vocabulary (a normalised/legacy spelling).
     */
    @Test
    fun `subject code identity keeps evidence visible for a normalised subject name`() {
        val school = schools.save(SchoolEntity().apply { name = "CBC code school"; isActive = true })
        val owner = account(Role.TEACHER, "Code Owner", school.id)
        val teacher = account(Role.TEACHER, "Code Teacher", school.id)
        val learner = account(Role.STUDENT, "Code Learner", school.id)
        val clazz = classes.save(TeacherClassEntity().apply {
            teacherUserId = owner.id
            this.schoolId = school.id
            name = "Grade 4 Code"
            gradeLevel = "Grade 4"
            subject = "General"
            isActive = true
        })
        memberships.save(ClassMembershipEntity().apply { classId = clazz.id; studentId = learner.id })
        classroomSubjects.save(TeacherClassSubjectEntity().apply {
            schoolId = school.id
            teacherId = teacher.id
            classId = clazz.id
            subjectCode = "INT"
            assignedBy = teacher.id
        })
        val row = strands.save(CbcStrandEntity().apply {
            code = "CODE-SCI"
            name = "Scientific Processes"
            descriptor = "Investigate and explain natural processes."
            gradeLevel = "Grade 4"
            subject = "General Science"
            subjectCode = "INT"
            level = "STRAND"
            sortOrder = 951
        })
        ratings.save(CbcRatingEntity().apply {
            studentId = learner.id
            strandCode = row.code
            term = "TERM_1"
            rating = "MEETING"
            teacherId = teacher.id
            ratedAt = Instant.now()
        })

        val report = cbc.classReport(teacher, clazz.id.toString(), "Term 1 " + Instant.now().atZone(ZoneOffset.UTC).year)
        check(report.strandMastery.single().strandCode == row.code) {
            "a subject_code match must not be hidden by the display name"
        }
    }
}
