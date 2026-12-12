package com.afrithecus.brainbox.api.cbcratings

import com.afrithecus.brainbox.api.classes.entity.ClassMembershipEntity
import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.exams.entity.ExamEntity
import com.afrithecus.brainbox.api.exams.entity.ExamQuestionEntity
import com.afrithecus.brainbox.api.exams.entity.ExamSubmissionEntity
import com.afrithecus.brainbox.api.exams.model.ExamScope
import com.afrithecus.brainbox.api.exams.model.ExamStatus
import com.afrithecus.brainbox.api.exams.model.QuestionType
import com.afrithecus.brainbox.api.exams.repository.ExamQuestionRepository
import com.afrithecus.brainbox.api.exams.repository.ExamRepository
import com.afrithecus.brainbox.api.exams.repository.ExamSubmissionRepository
import com.afrithecus.brainbox.api.homework.entity.HomeworkEntity
import com.afrithecus.brainbox.api.homework.entity.HomeworkSubmissionEntity
import com.afrithecus.brainbox.api.homework.model.SubmissionStatus
import com.afrithecus.brainbox.api.homework.model.SubmissionType
import com.afrithecus.brainbox.api.homework.repository.HomeworkRepository
import com.afrithecus.brainbox.api.homework.repository.HomeworkSubmissionRepository
import com.afrithecus.brainbox.api.identity.entity.SchoolEntity
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.traditional.entity.TraditionalExamEntity
import com.afrithecus.brainbox.api.traditional.entity.TraditionalExamSubjectEntity
import com.afrithecus.brainbox.api.traditional.entity.TraditionalMarkEntity
import com.afrithecus.brainbox.api.traditional.model.ExamTerm
import com.afrithecus.brainbox.api.traditional.model.TraditionalExamStatus
import com.afrithecus.brainbox.api.traditional.repository.TraditionalExamRepository
import com.afrithecus.brainbox.api.traditional.repository.TraditionalExamSubjectRepository
import com.afrithecus.brainbox.api.traditional.repository.TraditionalMarkRepository
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/** CBC analytics roll up graded homework and tagged exam questions, not just manual ratings. */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
class CbcAssessmentRollupTests(
    @Autowired private val service: CbcAnalyticsService,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val schoolRepository: SchoolRepository,
    @Autowired private val classRepository: TeacherClassRepository,
    @Autowired private val membershipRepository: ClassMembershipRepository,
    @Autowired private val homeworkRepository: HomeworkRepository,
    @Autowired private val homeworkSubmissionRepository: HomeworkSubmissionRepository,
    @Autowired private val examRepository: ExamRepository,
    @Autowired private val examQuestionRepository: ExamQuestionRepository,
    @Autowired private val examSubmissionRepository: ExamSubmissionRepository,
    @Autowired private val traditionalExamRepository: TraditionalExamRepository,
    @Autowired private val traditionalSubjectRepository: TraditionalExamSubjectRepository,
    @Autowired private val traditionalMarkRepository: TraditionalMarkRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
) {

    private fun user(role: Role, name: String, phone: String, schoolId: java.util.UUID): UserEntity =
        userRepository.save(UserEntity().apply {
            phoneNumber = phone
            email = phone + "@rollup.test"
            passwordHash = passwordEncoder.encode("password123") ?: error("encode")
            this.name = name
            this.role = role
            this.schoolId = schoolId
            gradeLevel = if (role == Role.STUDENT) "Grade 4" else null
            isActive = true
            isVerified = true
        })

    @Test
    fun `homework and exam tags contribute evidence to the class report and strand detail`() {
        val school = schoolRepository.save(SchoolEntity().apply {
            name = "Rollup School"
            isActive = true
        })
        val teacher = user(Role.TEACHER, "Rollup Teacher", "0755010001", school.id)
        val student = user(Role.STUDENT, "Rollup Learner", "0755010002", school.id)
        val clazz = classRepository.save(TeacherClassEntity().apply {
            teacherUserId = teacher.id
            this.schoolId = school.id
            name = "Grade 4 Rollup"
            gradeLevel = "Grade 4"
            subject = "Mathematics"
            isActive = true
        })
        membershipRepository.save(ClassMembershipEntity().apply {
            classId = clazz.id
            studentId = student.id
        })

        val homework = homeworkRepository.save(HomeworkEntity().apply {
            id = "hw_rollup_1"
            classId = clazz.id
            teacherId = teacher.id
            teacherName = teacher.name
            schoolId = school.id
            title = "Tagged fractions homework"
            description = "Practise fractions"
            subject = "Mathematics"
            gradeLevel = 4
            term = ExamTerm.TERM_1
            dueDate = Instant.now()
            submissionType = SubmissionType.FREE_TEXT
            cbcStrandTag = "MAT-NUM"
            isActive = true
        })
        homeworkSubmissionRepository.save(HomeworkSubmissionEntity().apply {
            homeworkId = homework.id
            studentId = student.id
            status = SubmissionStatus.GRADED
            grade = 60
            submittedAt = Instant.now()
            gradedAt = Instant.now()
        })

        val exam = examRepository.save(ExamEntity().apply {
            title = "Tagged fractions quiz"
            subject = "Mathematics"
            scope = ExamScope.SCHOOL_GRADE_CLASS
            schoolId = school.id
            classId = clazz.id
            gradeLevel = 4
            term = "TERM_1"
            status = ExamStatus.PUBLISHED
            createdBy = teacher.id
            questionCount = 1
            totalPoints = 2
        })
        val question = examQuestionRepository.save(ExamQuestionEntity().apply {
            examId = exam.id
            text = "What is 1/2 + 1/4?"
            qType = QuestionType.SHORT_ANSWER
            clientId = "q_fraction_1"
            points = 2
            cbcStrandTag = "MAT-NUM"
            orderIndex = 0
        })
        examSubmissionRepository.save(ExamSubmissionEntity().apply {
            examId = exam.id
            userId = student.id
            score = 1
            totalPoints = 2
            percentage = 50
            submittedAt = Instant.now()
            questionResults = """[{"questionId":"${question.clientId}","pointsEarned":1}]"""
        })

        val report = service.classReport(teacher, clazz.id.toString(), "TERM_1")
        val strand = report.strandMastery.single { it.strandCode == "MAT-NUM" }
        check(strand.sources.contains("HOMEWORK")) { "homework evidence missing: ${strand.sources}" }
        check(strand.sources.contains("EXAM")) { "exam evidence missing: ${strand.sources}" }
        check(strand.sampleSize == 2) { "expected two learner scores, was ${strand.sampleSize}" }
        check(strand.classAverage == 55.0) { "expected 60/50 average, was ${strand.classAverage}" }
        check(strand.studentRatings[student.id.toString()] == "AE")

        val detail = service.strandDetail(teacher, "MAT-NUM", clazz.id.toString())
        check(detail.assessmentHistory.size == 2) { "expected two assessments, was ${detail.assessmentHistory.size}" }
        val derived = detail.studentRatings.single { it.studentId == student.id.toString() }
        check(derived.source == "ASSESSMENT")
        check(derived.score == 55.0)
    }

    @Test
    fun `submission-level strand tags merge with homework tags and count once`() {
        val school = schoolRepository.save(SchoolEntity().apply {
            name = "Tag School"
            isActive = true
        })
        val teacher = user(Role.TEACHER, "Tag Teacher", "0755020001", school.id)
        val student = user(Role.STUDENT, "Tag Learner", "0755020002", school.id)
        val clazz = classRepository.save(TeacherClassEntity().apply {
            teacherUserId = teacher.id
            this.schoolId = school.id
            name = "Grade 4 Tags"
            gradeLevel = "Grade 4"
            subject = "Mathematics"
            isActive = true
        })
        membershipRepository.save(ClassMembershipEntity().apply {
            classId = clazz.id
            studentId = student.id
        })

        val homework = homeworkRepository.save(HomeworkEntity().apply {
            id = "hw_tag_merge_1"
            classId = clazz.id
            teacherId = teacher.id
            teacherName = teacher.name
            schoolId = school.id
            title = "Merged tag homework"
            description = "Practise"
            subject = "Mathematics"
            gradeLevel = 4
            term = ExamTerm.TERM_1
            dueDate = Instant.now()
            submissionType = SubmissionType.FREE_TEXT
            cbcStrandTag = "MAT-NUM"
            isActive = true
        })
        homeworkSubmissionRepository.save(HomeworkSubmissionEntity().apply {
            homeworkId = homework.id
            studentId = student.id
            status = SubmissionStatus.GRADED
            grade = 80
            submittedAt = Instant.now()
            gradedAt = Instant.now()
            cbcStrandTag = "ENG-READ"
        })

        val report = service.classReport(teacher, clazz.id.toString(), "TERM_1")
        val math = report.strandMastery.single { it.strandCode == "MAT-NUM" }
        check(math.sources == listOf("HOMEWORK")) { "homework-level tag missing: ${math.sources}" }
        check(math.sampleSize == 1) { "one submission can only count once per strand" }
        val english = report.strandMastery.single { it.strandCode == "ENG-READ" }
        check(english.sources == listOf("HOMEWORK")) { "submission-level tag missing: ${english.sources}" }
        check(english.sampleSize == 1)
    }

    @Test
    fun `published paper exams contribute subject strand evidence once per learner and honour the term`() {
        val school = schoolRepository.save(SchoolEntity().apply {
            name = "Paper School"
            isActive = true
        })
        val teacher = user(Role.TEACHER, "Paper Teacher", "0755030001", school.id)
        val student = user(Role.STUDENT, "Paper Learner", "0755030002", school.id)
        val clazz = classRepository.save(TeacherClassEntity().apply {
            teacherUserId = teacher.id
            this.schoolId = school.id
            name = "Grade 4 Paper"
            gradeLevel = "Grade 4"
            subject = "Mathematics"
            isActive = true
        })
        membershipRepository.save(ClassMembershipEntity().apply {
            classId = clazz.id
            studentId = student.id
        })

        val exam = traditionalExamRepository.save(TraditionalExamEntity().apply {
            title = "Opener Term 1 2026"
            term = ExamTerm.TERM_1
            gradeLevel = "Grade 4"
            year = 2026
            status = TraditionalExamStatus.PUBLISHED
            maxScore = 100
            schoolId = school.id
            createdBy = teacher.id
        })
        val subject = traditionalSubjectRepository.save(TraditionalExamSubjectEntity().apply {
            examId = exam.id
            subjectId = "mat"
            name = "Mathematics"
            maxScore = 100
            orderIndex = 0
        })
        // The database enforces one mark per exam + subject + learner; the service
        // still dedupes defensively across strand mappings.
        traditionalMarkRepository.save(TraditionalMarkEntity().apply {
            examId = exam.id
            studentId = student.id
            subjectId = subject.subjectId
            rawScore = 90
            percentage = 90.0
            confirmedAt = Instant.now()
            enteredAt = Instant.now()
        })

        val report = service.classReport(teacher, clazz.id.toString(), "TERM_1")
        val math = report.strandMastery.single { it.strandCode == "MAT-NUM" }
        check(math.sources.contains("PAPER_EXAM")) { "paper-exam evidence missing: ${math.sources}" }
        check(math.sampleSize == 1) { "duplicate paper marks must count once, was ${math.sampleSize}" }

        val otherTerm = service.classReport(teacher, clazz.id.toString(), "TERM_2")
        check(otherTerm.strandMastery.none { it.strandCode == "MAT-NUM" }) {
            "a TERM_1 paper exam must not appear in TERM_2"
        }
    }

    @Test
    fun `a legacy homework without a term contributes to the current term`() {
        val school = schoolRepository.save(SchoolEntity().apply {
            name = "Legacy Term School"
            isActive = true
        })
        val teacher = user(Role.TEACHER, "Legacy Teacher", "0755040001", school.id)
        val student = user(Role.STUDENT, "Legacy Learner", "0755040002", school.id)
        val clazz = classRepository.save(TeacherClassEntity().apply {
            teacherUserId = teacher.id
            this.schoolId = school.id
            name = "Grade 4 Legacy"
            gradeLevel = "Grade 4"
            subject = "Mathematics"
            isActive = true
        })
        membershipRepository.save(ClassMembershipEntity().apply {
            classId = clazz.id
            studentId = student.id
        })
        val homework = homeworkRepository.save(HomeworkEntity().apply {
            id = "hw_legacy_term_1"
            classId = clazz.id
            teacherId = teacher.id
            teacherName = teacher.name
            schoolId = school.id
            title = "Legacy untagged term"
            description = "Practise"
            subject = "Mathematics"
            gradeLevel = 4
            term = null
            dueDate = Instant.now()
            submissionType = SubmissionType.FREE_TEXT
            cbcStrandTag = "MAT-NUM"
            isActive = true
        })
        homeworkSubmissionRepository.save(HomeworkSubmissionEntity().apply {
            homeworkId = homework.id
            studentId = student.id
            status = SubmissionStatus.GRADED
            grade = 70
            submittedAt = Instant.now()
            gradedAt = Instant.now()
        })

        val month = java.time.LocalDate.now(java.time.ZoneOffset.UTC).monthValue
        val number = when (month) {
            in 1..4 -> 1
            in 5..8 -> 2
            else -> 3
        }
        val year = java.time.LocalDate.now(java.time.ZoneOffset.UTC).year
        val report = service.classReport(teacher, clazz.id.toString(), "Term $number $year")
        check(report.strandMastery.any { it.strandCode == "MAT-NUM" && it.sampleSize == 1 }) {
            "a null-term legacy row must count in the current term"
        }
    }
}
