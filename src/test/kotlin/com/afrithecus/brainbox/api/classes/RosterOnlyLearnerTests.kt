package com.afrithecus.brainbox.api.classes

import com.afrithecus.brainbox.api.attendance.AttendanceService
import com.afrithecus.brainbox.api.attendance.web.AttendanceRecordPayload
import com.afrithecus.brainbox.api.auth.web.AuthResponse
import com.afrithecus.brainbox.api.cbcratings.CbcAnalyticsService
import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.feedback.FeedbackService
import com.afrithecus.brainbox.api.feedback.web.TeacherFeedbackPayload
import com.afrithecus.brainbox.api.gradebook.GradebookService
import com.afrithecus.brainbox.api.gradebook.web.GradebookAssessmentPayload
import com.afrithecus.brainbox.api.gradebook.web.GradebookEntryPayload
import com.afrithecus.brainbox.api.studentanalytics.StudentAnalyticsService
import com.afrithecus.brainbox.api.classes.entity.ClassMembershipEntity
import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.classes.web.BulkProvisionLearnersRequest
import com.afrithecus.brainbox.api.classes.web.BulkProvisionLearnersResult
import com.afrithecus.brainbox.api.classes.web.EnableAppAccessResult
import com.afrithecus.brainbox.api.classes.web.ProvisionLearnerRequest
import com.afrithecus.brainbox.api.classes.web.ProvisionedLearnerPayload
import com.afrithecus.brainbox.api.identity.SchoolConfigService
import com.afrithecus.brainbox.api.identity.entity.SchoolEntity
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.AccountKind
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubRole
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.report.GradeTableSpec
import com.afrithecus.brainbox.api.report.ReportBranding
import com.afrithecus.brainbox.api.report.ReportDataService
import com.afrithecus.brainbox.api.report.TraditionalStudentsSpec
import com.afrithecus.brainbox.api.report.web.ReportGenerationRequestPayload
import com.afrithecus.brainbox.api.report.web.ReportType
import com.afrithecus.brainbox.api.traditional.TraditionalExamService
import com.afrithecus.brainbox.api.traditional.model.ExamTerm
import com.afrithecus.brainbox.api.traditional.model.TraditionalExamStatus
import com.afrithecus.brainbox.api.traditional.repository.TraditionalExamRepository
import com.afrithecus.brainbox.api.traditional.web.CreateTraditionalExamRequest
import com.afrithecus.brainbox.api.traditional.web.MarkEntryDto
import com.afrithecus.brainbox.api.traditional.web.SubjectConfigDto
import com.afrithecus.brainbox.api.traditional.web.TraditionalExamDto
import org.junit.jupiter.api.BeforeEach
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.util.UUID
import kotlin.test.assertFailsWith

/**
 * Roster-only learners: a class teacher (or a coordinator/ICT admin in the same
 * school) can provision a pupil who has no smartphone so the traditional exam
 * engine can mark, rank, analyse and print reports for them, while the account
 * itself can never log in until it is deliberately upgraded.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class RosterOnlyLearnerTests(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val objectMapper: ObjectMapper,
    @Autowired private val userRepository: UserRepository,
    @Autowired private val schoolRepository: SchoolRepository,
    @Autowired private val passwordEncoder: PasswordEncoder,
    @Autowired private val teacherClassRepository: TeacherClassRepository,
    @Autowired private val classMembershipRepository: ClassMembershipRepository,
    @Autowired private val traditional: TraditionalExamService,
    @Autowired private val examRepository: TraditionalExamRepository,
    @Autowired private val attendance: AttendanceService,
    @Autowired private val gradebook: GradebookService,
    @Autowired private val feedback: FeedbackService,
    @Autowired private val cbc: CbcAnalyticsService,
    @Autowired private val studentAnalytics: StudentAnalyticsService,
    @Autowired private val reportData: ReportDataService,
    @Autowired private val schoolConfig: SchoolConfigService,
) {

    private lateinit var schoolId: UUID
    private lateinit var otherSchoolId: UUID

    @BeforeEach
    fun setUp() {
        schoolId = school("Roster Test School")
        otherSchoolId = school("Roster Other School")
    }

    @Test
    fun provisionsALoginLessLearnerWhoJoinsTheExamRoster() {
        val owner = user(Role.TEACHER, "Owner Teacher", "0700000101", schoolId)
        val coordinator = user(Role.TEACHER, "Session Coordinator", "0700000191", schoolId, subRole = SubRole.GRADE_COORDINATOR)
        val clazz = clazz(owner, "Grade 4", "4B", schoolId)
        val ownerToken = token(owner)

        val learner = provision(clazz.id, ownerToken, "Achieng Otieno", "BB-T-0001", "Mama Otieno")

        check(learner.accountKind == AccountKind.ROSTER_ONLY.name)
        check(learner.created)
        check(learner.admissionNumber == "BB-T-0001")
        check(learner.guardianName == "Mama Otieno")

        val stored = userRepository.findById(UUID.fromString(learner.id)).orElseThrow()
        check(stored.phoneNumber == null)
        check(stored.passwordHash.isEmpty())
        check(stored.accountKind == AccountKind.ROSTER_ONLY)
        check(stored.provisionedBy == owner.id)
        check(stored.gradeLevel == "Grade 4")
        check(stored.schoolId == schoolId)
        check(stored.isActive)
        check(stored.provisionedClassId == clazz.id)
        check(classMembershipRepository.findByClassIdAndStudentId(clazz.id, stored.id) == null) {
            "a provisioned learner must not be a normal class member"
        }

        // The grade-wide traditional roster (marks, rankings, combined/class reports).
        val exam = exam(coordinator)
        val roster = traditional.students(CurrentUser(owner.id, Role.TEACHER, null), exam.examId, null)
        check(roster.any { it.id == learner.id }) { "roster-only learner must be in the exam roster" }
    }

    @Test
    fun provisioningIsIdempotentByAdmissionNumberAndByName() {
        val owner = user(Role.TEACHER, "Owner Teacher", "0700000102", schoolId)
        val clazz = clazz(owner, "Grade 4", "4B", schoolId)
        val ownerToken = token(owner)

        val first = provision(clazz.id, ownerToken, "Brian Mwangi", "BB-T-0002")
        val again = provision(clazz.id, ownerToken, "Brian Mwangi", "BB-T-0002")
        check(!again.created)
        check(again.id == first.id)
        check(userRepository.findByStudentAdmissionNumber("BB-T-0002")!!.id == UUID.fromString(first.id))

        val noAdmissionFirst = provision(clazz.id, ownerToken, "Cynthia Wairimu", null)
        val noAdmissionAgain = provision(clazz.id, ownerToken, "cynthia wairimu", null)
        check(!noAdmissionAgain.created) { "an identical name in the class must not duplicate" }
        check(noAdmissionAgain.id == noAdmissionFirst.id)
    }

    @Test
    fun bulkProvisioningReportsBadRowsAndKeepsGoodOnes() {
        val owner = user(Role.TEACHER, "Owner Teacher", "0700000103", schoolId)
        val clazz = clazz(owner, "Grade 4", "4B", schoolId)
        val ownerToken = token(owner)

        // A learner in another school already owns this admission number.
        val foreign = user(Role.STUDENT, "Foreign Pupil", "0700000199", otherSchoolId, admission = "TAKEN-1")

        val body = objectMapper.writeValueAsString(
            BulkProvisionLearnersRequest(
                learners = listOf(
                    ProvisionLearnerRequest("Good One", "GOOD-1"),
                    ProvisionLearnerRequest("Collides", "TAKEN-1"),
                    ProvisionLearnerRequest("Good Two", "GOOD-2"),
                )
            )
        )
        val result = read(
            mockMvc.perform(
                post("/teacher/classes/" + clazz.id + "/learners/bulk")
                    .header("Authorization", auth(ownerToken))
                    .contentType(MediaType.APPLICATION_JSON).content(body)
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            BulkProvisionLearnersResult::class.java,
        )
        check(result.created == 2) { "two good rows must land, was " + result.created }
        check(result.errors.size == 1)
        check(result.errors.single().name == "Collides")
        check(userRepository.findByStudentAdmissionNumber("TAKEN-1")!!.id == foreign.id) { "no cross-school clash" }
        check(userRepository.findByStudentAdmissionNumber("GOOD-1") != null)
        check(userRepository.findByStudentAdmissionNumber("GOOD-2") != null)
    }

    @Test
    fun aLearnerIsNeverMovedToAnotherClassByReusingTheAdmissionNumber() {
        val ownerA = user(Role.TEACHER, "Owner A", "0700000106", schoolId)
        val ownerB = user(Role.TEACHER, "Owner B", "0700000107", schoolId)
        val classA = clazz(ownerA, "Grade 4", "4A", schoolId)
        val classB = clazz(ownerB, "Grade 4", "4B", schoolId)
        val learner = provision(classA.id, token(ownerA), "Faith Njeri", "MOVE-1")

        // Seeding class B with the same admission number must fail, not transfer.
        mockMvc.perform(
            post("/teacher/classes/" + classB.id + "/learners")
                .header("Authorization", auth(token(ownerB)))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(ProvisionLearnerRequest("Faith Njeri", "MOVE-1")))
        ).andExpect(status().isConflict)

        // The bulk path reports that row and still lands the healthy ones.
        val result = read(
            mockMvc.perform(
                post("/teacher/classes/" + classB.id + "/learners/bulk")
                    .header("Authorization", auth(token(ownerB)))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(BulkProvisionLearnersRequest(
                        learners = listOf(
                            ProvisionLearnerRequest("Faith Njeri", "MOVE-1"),
                            ProvisionLearnerRequest("New Pupil", "NEW-9"),
                        )
                    )))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            BulkProvisionLearnersResult::class.java,
        )
        check(result.created == 1) { "only the fresh learner should be created, was " + result.created }
        check(result.errors.size == 1) { "the re-used admission number must be reported" }

        val stored = userRepository.findByStudentAdmissionNumber("MOVE-1")!!
        check(stored.id == UUID.fromString(learner.id))
        check(stored.provisionedClassId == classA.id) { "the learner must stay in their original class" }

        // The same rule protects a real (FULL) learner who is already a member of
        // another class: provisioning them into a second class must be refused.
        val real = user(Role.STUDENT, "Real Learner", "0700000188", schoolId, admission = "REAL-1")
        classMembershipRepository.save(ClassMembershipEntity().apply {
            classId = classA.id
            studentId = real.id
        })
        mockMvc.perform(
            post("/teacher/classes/" + classB.id + "/learners")
                .header("Authorization", auth(token(ownerB)))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(ProvisionLearnerRequest("Real Learner", "REAL-1")))
        ).andExpect(status().isConflict)
        check(classMembershipRepository.findByClassIdAndStudentId(classA.id, real.id) != null)
        check(real.provisionedClassId == null) { "a full learner must not be re-tagged to another class" }
    }

    @Test
    fun aCoordinatorCanProvisionWhileAForeignTeacherCannot() {
        val coordinator = user(Role.TEACHER, "Coordinator", "0700000104", schoolId, subRole = SubRole.GRADE_COORDINATOR)
        val owner = user(Role.TEACHER, "Owner Teacher", "0700000105", schoolId)
        val clazz = clazz(owner, "Grade 4", "4B", schoolId)

        val coordinatorToken = token(coordinator)
        val byCoordinator = provision(clazz.id, coordinatorToken, "Coordinator Pupil", "BB-T-0004")
        check(byCoordinator.accountKind == AccountKind.ROSTER_ONLY.name)

        val foreign = user(Role.TEACHER, "Foreign Teacher", "0700000198", otherSchoolId)
        val foreignToken = token(foreign)
        mockMvc.perform(
            post("/teacher/classes/" + clazz.id + "/learners")
                .header("Authorization", auth(foreignToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(ProvisionLearnerRequest("Not Allowed", null)))
        ).andExpect(status().isForbidden)
    }

    @Test
    fun aRosterOnlyLearnerCannotLogInButIsMarkedRankedAndReported() {
        val owner = user(Role.TEACHER, "Owner Teacher", "0700000106", schoolId)
        val coordinator = user(Role.TEACHER, "Coordinator", "0700000107", schoolId, subRole = SubRole.GRADE_COORDINATOR)
        val clazz = clazz(owner, "Grade 4", "4B", schoolId)
        val ownerToken = token(owner)
        val learner = provision(clazz.id, ownerToken, "David Kiptoo", "BB-T-0005")

        // Cannot authenticate, even knowing the admission number.
        mockMvc.perform(
            post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"identifier\":\"BB-T-0005\",\"password\":\"whatever123\"}")
        ).andExpect(status().isUnauthorized)

        // A coordinator marks the whole grade, includes the learner in analysis,
        // and can build both the combined and the per-learner printable reports.
        val exam = exam(coordinator)
        val coordinatorUser = CurrentUser(coordinator.id, Role.TEACHER, SubRole.GRADE_COORDINATOR)
        traditional.saveMarks(
            coordinatorUser,
            exam.examId,
            listOf(MarkEntryDto(studentId = learner.id, subjectId = "MAT", rawScore = 72)),
        )

        val ranking = traditional.gradeWideRanking(coordinatorUser, exam.examId)
        check(ranking.any { it.studentId == learner.id }) { "analysis must include the roster-only learner" }

        // Reports are published-only; publishing has its own lifecycle tests, so flip
        // the status directly here and exercise the report/print path itself.
        publishDirectly(exam.examId)
        val report = traditional.myResult(coordinatorUser, exam.examId, learner.id)
        check(report.studentId == learner.id)

        val branding = ReportBranding.from(schoolConfig.branding(schoolId))
        val combined = reportData.build(
            ReportGenerationRequestPayload(reportType = ReportType.TRADITIONAL_COMBINED, examId = exam.examId),
            coordinatorUser,
            branding,
        )
        check(combined is GradeTableSpec) { "combined report must be a grade table" }
        check(combined.rows.any { it.studentId == learner.id }) {
            "the combined report must include the roster-only learner"
        }

        val printable = reportData.build(
            ReportGenerationRequestPayload(
                reportType = ReportType.TRADITIONAL_STUDENT,
                examId = exam.examId,
                studentIds = listOf(learner.id),
            ),
            coordinatorUser,
            branding,
        )
        check(printable is TraditionalStudentsSpec) { "student report must be a students spec" }
        check(printable.reports.single().studentId == learner.id)
    }

    @Test
    fun enablingAppAccessUpgradesTheSameRecordAndLoginThenWorks() {
        val owner = user(Role.TEACHER, "Owner Teacher", "0700000108", schoolId)
        val clazz = clazz(owner, "Grade 4", "4B", schoolId)
        val ownerToken = token(owner)
        val learner = provision(clazz.id, ownerToken, "Esther Njeri", "BB-T-0006")

        val upgraded = read(
            mockMvc.perform(
                post("/teacher/classes/learners/" + learner.id + "/enable-app-access")
                    .header("Authorization", auth(ownerToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content("{\"phoneNumber\":\"0712345678\"}")
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            EnableAppAccessResult::class.java,
        )
        check(upgraded.accountKind == AccountKind.FULL.name)
        check(upgraded.temporaryPassword != null) { "a generated password must be returned once" }

        val stored = userRepository.findById(UUID.fromString(learner.id)).orElseThrow()
        check(stored.id.toString() == learner.id) { "the record is kept, not replaced" }
        check(stored.accountKind == AccountKind.FULL)
        check(stored.phoneNumber == "0712345678")
        check(classMembershipRepository.findByClassIdAndStudentId(clazz.id, stored.id) != null) {
            "an upgraded learner must join the class they were provisioned into"
        }

        mockMvc.perform(
            post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"identifier\":\"0712345678\",\"password\":\"" + upgraded.temporaryPassword + "\"}")
        ).andExpect(status().isOk)

        // A second upgrade is refused, and the phone is now taken.
        mockMvc.perform(
            post("/teacher/classes/learners/" + learner.id + "/enable-app-access")
                .header("Authorization", auth(ownerToken))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"phoneNumber\":\"0712345679\"}")
        ).andExpect(status().isBadRequest)
    }

    @Test
    fun deactivatingRemovesTheLearnerFromListsButKeepsMarks() {
        val owner = user(Role.TEACHER, "Owner Teacher", "0700000109", schoolId)
        val clazz = clazz(owner, "Grade 4", "4B", schoolId)
        val ownerToken = token(owner)
        val learner = provision(clazz.id, ownerToken, "Faith Chebet", "BB-T-0007")

        // Only a coordinator can create the session; the class owner cannot enter its marks.
        val coordinator = user(Role.TEACHER, "Marks Coordinator", "0700000110", schoolId, subRole = SubRole.GRADE_COORDINATOR)
        val exam = exam(coordinator)
        val coordinatorUser = CurrentUser(coordinator.id, Role.TEACHER, SubRole.GRADE_COORDINATOR)
        traditional.saveMarks(coordinatorUser, exam.examId, listOf(MarkEntryDto(studentId = learner.id, subjectId = "MAT", rawScore = 55)))

        mockMvc.perform(
            delete("/teacher/classes/" + clazz.id + "/learners/" + learner.id)
                .header("Authorization", auth(ownerToken))
        ).andExpect(status().isNoContent)

        val stored = userRepository.findById(UUID.fromString(learner.id)).orElseThrow()
        check(!stored.isActive)
        check(classMembershipRepository.findByClassIdAndStudentId(clazz.id, stored.id) == null)
        val roster = traditional.students(coordinatorUser, exam.examId, null)
        check(roster.none { it.id == learner.id }) { "a deactivated learner leaves the active exam roster" }
        check(traditional.marks(coordinatorUser, exam.examId).any { it.studentId == learner.id }) {
            "marks survive deactivation so a report can still be produced"
        }
    }

    @Test
    fun provisionedLearnersAreExcludedFromEveryOtherFeature() {
        val owner = user(Role.TEACHER, "Owner Teacher", "0700000111", schoolId)
        val clazz = clazz(owner, "Grade 4", "4B", schoolId)
        val ownerToken = token(owner)
        val ownerCurrent = CurrentUser(owner.id, Role.TEACHER, null)
        val learner = provision(clazz.id, ownerToken, "Grace Auma", "BB-T-0008")

        // The general class roster (which backs gradebook/attendance/feedback/CBC and
        // homework rosters) must not list them; the management list must.
        val rosterJson = mockMvc.perform(
            get("/teacher/classes/" + clazz.id + "/students").header("Authorization", auth(ownerToken))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        check(!rosterJson.contains(learner.id)) { "a provisioned learner must not appear in the class roster" }
        val learnersJson = mockMvc.perform(
            get("/teacher/classes/" + clazz.id + "/learners").header("Authorization", auth(ownerToken))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        check(learnersJson.contains(learner.id)) { "the management list must return the provisioned learner" }

        // Direct writes are refused even when a client sends the learner id.
        val assessment = gradebook.createAssessment(
            ownerCurrent,
            clazz.id.toString(),
            GradebookAssessmentPayload(
                id = "gb-assessment-1",
                classId = clazz.id.toString(),
                title = "CAT 1",
                assessmentType = "EXAM",
                maxScore = 100,
                dateAssigned = System.currentTimeMillis(),
            ),
        )
        val gradebookBlocked = assertFailsWith<ApiException> {
            gradebook.submitGrade(
                ownerCurrent,
                GradebookEntryPayload(
                    id = "gb-entry-1",
                    classId = clazz.id.toString(),
                    teacherId = owner.id.toString(),
                    assessmentId = assessment.id,
                    assessmentType = "EXAM",
                    studentId = learner.id,
                    studentName = "Grace Auma",
                    rawScore = 50,
                    maxScore = 100,
                    percentage = 50,
                    gradedAt = System.currentTimeMillis(),
                ),
            )
        }
        check(gradebookBlocked.code == ApiErrorCode.FORBIDDEN)

        val attendanceBlocked = assertFailsWith<ApiException> {
            attendance.submit(
                ownerCurrent,
                listOf(
                    AttendanceRecordPayload(
                        id = "att-1",
                        classId = clazz.id.toString(),
                        studentId = learner.id,
                        studentName = "Grace Auma",
                        date = System.currentTimeMillis(),
                        status = "PRESENT",
                    )
                ),
            )
        }
        check(attendanceBlocked.code == ApiErrorCode.FORBIDDEN)

        // Feedback for a roster-only learner is stored for the class record but is
        // not delivered (there is no app account to receive it).
        val storedFeedback = feedback.submit(owner, TeacherFeedbackPayload(studentId = learner.id, textFeedback = "Good work"))
        check(storedFeedback.deliveryState == "STORED")
        check(storedFeedback.deliveredAt == null)

        val cbcBlocked = assertFailsWith<ApiException> {
            cbc.inputRating(owner, learner.id, "STRAND-1", "TERM_1", "ME", null, null)
        }
        check(cbcBlocked.code == ApiErrorCode.FORBIDDEN)

        val analyticsBlocked = assertFailsWith<ApiException> {
            studentAnalytics.studentAnalytics(owner, learner.id)
        }
        check(analyticsBlocked.code == ApiErrorCode.FORBIDDEN)
    }

    @Test
    fun `a queued provisioning replay with the same client id never duplicates`() {
        val owner = user(Role.TEACHER, "Replay Owner", "0700000901", schoolId)
        val clazz = clazz(owner, "Grade 4", "4R", schoolId)
        val ownerToken = token(owner)
        val request = ProvisionLearnerRequest(name = "Replay Learner", clientId = "prov-replay-1")

        val first = read(
            mockMvc.perform(
                post("/teacher/classes/" + clazz.id + "/learners")
                    .header("Authorization", auth(ownerToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(request))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            ProvisionedLearnerPayload::class.java,
        )
        // RO-09: the queued write replays after the response was lost. The client id is
        // the identity, so the server must return the same learner instead of a duplicate.
        val replayed = read(
            mockMvc.perform(
                post("/teacher/classes/" + clazz.id + "/learners")
                    .header("Authorization", auth(ownerToken))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(request))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            ProvisionedLearnerPayload::class.java,
        )
        check(first.created)
        check(!replayed.created)
        check(replayed.id == first.id)
        check(userRepository.findAllByProvisionedClassIdOrderByNameAsc(clazz.id).size == 1)
    }

    @Test
    fun `a replayed enable-app-access with the same phone acknowledges instead of failing`() {
        val owner = user(Role.TEACHER, "Upgrade Owner", "0700000902", schoolId)
        val clazz = clazz(owner, "Grade 4", "4U", schoolId)
        val ownerToken = token(owner)
        val learner = provision(clazz.id, ownerToken, "Upgrade Learner", "BB-T-0902")
        val body = """{"phoneNumber":"+254700000902","password":"password123"}"""

        val first = read(
            mockMvc.perform(
                post("/teacher/classes/learners/" + learner.id + "/enable-app-access")
                    .header("Authorization", auth(ownerToken))
                    .contentType(MediaType.APPLICATION_JSON).content(body)
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            EnableAppAccessResult::class.java,
        )
        // A queued replay after the response was lost must be a success, not "already has
        // app access"; no new password is issued.
        val replayed = read(
            mockMvc.perform(
                post("/teacher/classes/learners/" + learner.id + "/enable-app-access")
                    .header("Authorization", auth(ownerToken))
                    .contentType(MediaType.APPLICATION_JSON).content(body)
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            EnableAppAccessResult::class.java,
        )
        check(first.accountKind == AccountKind.FULL.name)
        check(replayed.accountKind == AccountKind.FULL.name)
        check(replayed.temporaryPassword == null)
    }

    // ------------------------------------------------------------- fixtures

    private fun school(name: String): UUID = schoolRepository.save(
        SchoolEntity().apply {
            this.name = name
            isActive = true
        }
    ).id

    private fun user(
        role: Role,
        name: String,
        phone: String,
        school: UUID,
        subRole: SubRole? = null,
        admission: String? = null,
    ): UserEntity = userRepository.save(
        UserEntity().apply {
            phoneNumber = phone
            email = phone + "@roster.test"
            passwordHash = passwordEncoder.encode("password123") ?: error("encode")
            this.name = name
            this.role = role
            this.subRole = subRole
            this.schoolId = school
            // A coordinator must carry the grade they coordinate (one per grade rule);
            // these fixtures all coordinate Grade 4.
            gradeLevel = if (role == Role.STUDENT || subRole == SubRole.GRADE_COORDINATOR) "Grade 4" else null
            studentAdmissionNumber = admission
            isVerified = true
            isActive = true
        }
    )

    private fun clazz(owner: UserEntity, grade: String, name: String, school: UUID): TeacherClassEntity =
        teacherClassRepository.save(
            TeacherClassEntity().apply {
                teacherUserId = owner.id
                this.schoolId = school
                this.name = name
                gradeLevel = grade
                subject = "Mathematics"
                isActive = true
            }
        )

    private fun exam(creator: UserEntity): TraditionalExamDto = traditional.createExam(
        CurrentUser(creator.id, creator.role, creator.subRole),
        CreateTraditionalExamRequest(
            title = "End Term 1 2026 - Grade 4",
            term = ExamTerm.TERM_1,
            gradeLevel = "Grade 4",
            year = 2026,
            subjects = listOf(SubjectConfigDto(subjectId = "MAT", name = "Mathematics", maxScore = 100)),
        ),
    )

    private fun publishDirectly(examId: String) {
        val entity = examRepository.findById(UUID.fromString(examId)).orElseThrow()
        entity.status = TraditionalExamStatus.PUBLISHED
        entity.publishedAt = java.time.Instant.now()
        examRepository.save(entity)
    }

    private fun token(entity: UserEntity): String {
        val login = mockMvc.perform(
            post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"identifier\":\"" + entity.email + "\",\"password\":\"password123\"}")
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(login, AuthResponse::class.java).sessionToken!!
    }

    private fun auth(token: String) = "Bearer " + token

    private fun provision(classId: UUID, token: String, name: String, admission: String?, guardian: String? = null): ProvisionedLearnerPayload =
        read(
            mockMvc.perform(
                post("/teacher/classes/" + classId + "/learners")
                    .header("Authorization", auth(token))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(ProvisionLearnerRequest(name, admission, guardian, null)))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            ProvisionedLearnerPayload::class.java,
        )

    private inline fun <reified T> read(json: String, type: Class<T>): T = objectMapper.readValue(json, type)
}
