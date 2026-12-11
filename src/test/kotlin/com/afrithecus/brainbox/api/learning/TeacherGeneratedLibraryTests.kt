package com.afrithecus.brainbox.api.learning

import com.afrithecus.brainbox.api.content.ContentProjectionService
import com.afrithecus.brainbox.api.content.GeneratedMaterialAdoptionService
import com.afrithecus.brainbox.api.content.entity.ContentUnitEntity
import com.afrithecus.brainbox.api.content.entity.ContentUnitQuestionEntity
import com.afrithecus.brainbox.api.content.repository.ContentUnitQuestionRepository
import com.afrithecus.brainbox.api.content.repository.ContentUnitRepository
import com.afrithecus.brainbox.api.exams.entity.ExamEntity
import com.afrithecus.brainbox.api.exams.model.ExamScope
import com.afrithecus.brainbox.api.exams.model.ExamStatus
import com.afrithecus.brainbox.api.exams.model.ExamType
import com.afrithecus.brainbox.api.exams.repository.ExamQuestionRepository
import com.afrithecus.brainbox.api.exams.repository.ExamRepository
import com.afrithecus.brainbox.api.identity.entity.SchoolEntity
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.learning.entity.LearningContentEntity
import com.afrithecus.brainbox.api.learning.entity.LearningPostEntity
import com.afrithecus.brainbox.api.learning.model.ContentType
import com.afrithecus.brainbox.api.learning.model.LearningScope
import com.afrithecus.brainbox.api.learning.model.MaterialVisibility
import com.afrithecus.brainbox.api.learning.repository.LearningContentRepository
import com.afrithecus.brainbox.api.learning.repository.LearningPostRepository
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.annotation.Transactional
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The generated-library surface must show SCHOOL/GRADE-generated rows to the
 * teachers who can see them, keep another school out, and surface generated
 * practice papers (which project as exams, not learning posts) in the public
 * library.
 */
@SpringBootTest(properties = ["app.content.run-mode=api"])
@ActiveProfiles("test")
@Transactional
class TeacherGeneratedLibraryTests(
    @Autowired private val service: TeacherContentService,
    @Autowired private val posts: LearningPostRepository,
    @Autowired private val contents: LearningContentRepository,
    @Autowired private val exams: ExamRepository,
    @Autowired private val examQuestions: ExamQuestionRepository,
    @Autowired private val units: ContentUnitRepository,
    @Autowired private val unitQuestions: ContentUnitQuestionRepository,
    @Autowired private val adoption: GeneratedMaterialAdoptionService,
    @Autowired private val users: UserRepository,
    @Autowired private val schools: SchoolRepository,
) {

    @Test
    fun `school-scoped generated material is visible in the generated library and not public`() {
        val school = school("Lakeview Generated")
        val otherSchool = school("Milimani Generated")
        val teacher = teacher("gen-teacher-a", school, "Grade 4")
        val otherTeacher = teacher("gen-teacher-b", otherSchool, "Grade 4")
        val post = generatedPost(school, "Generated Grade 4 Notes", LearningScope.SCHOOL)

        val visible = service.generatedMaterials(teacher, null, null, null, null, null)
        assertTrue(visible.any { it.postId == post.id.toString() }, "own-school generated row must be listed")
        assertFalse(service.generatedMaterials(otherTeacher, null, null, null, null, null).any { it.postId == post.id.toString() })

        val publicRows = service.publicMaterials(teacher, null, null, null, null, "PLATFORM", includeOwnSchool = true)
        assertFalse(publicRows.any { it.postId == post.id.toString() }, "SCHOOL scope is not a public row")
    }

    @Test
    fun `generated practice papers are visible in the public library`() {
        val school = school("Lakeview Papers")
        val teacher = teacher("gen-teacher-paper", school, "Grade 4")
        ensureSystemAuthor()
        val exam = exams.save(
            ExamEntity().apply {
                id = UUID.randomUUID()
                title = "Grade 4 Mathematics Practice paper"
                subject = "Mathematics"
                examType = ExamType.PRACTICE_PAPER
                scope = ExamScope.GLOBAL
                status = ExamStatus.PUBLISHED
                reviewState = "REVIEWED"
                gradeLevel = 4
                questionCount = 10
                durationMinutes = 30
                totalPoints = 20
                createdBy = ContentProjectionService.SYSTEM_AUTHOR_ID
            },
        )

        val publicRows = service.publicMaterials(teacher, "PRACTICE_PAPER", null, "Grade 4", null, "PLATFORM")
        val row = publicRows.single { it.paperId == exam.id.toString() }
        assertEquals("PRACTICE_PAPER", row.type)
        assertEquals(false, row.adoptable)
        assertEquals("GLOBAL", row.scope)
    }

    @Test
    fun `adopting a generated practice paper copies it and leaves the public source published`() {
        val school = school("Lakeview Paper Adoption")
        val teacher = teacher("gen-teacher-adopt-paper", school, "Grade 4")
        ensureSystemAuthor()
        val unit = units.save(
            ContentUnitEntity().apply {
                id = UUID.randomUUID()
                generationKey = "ke:paper:adopt"
                taskType = "PRACTICE_PAPER"
                title = "Grade 4 Mathematics Practice paper"
                subject = "Mathematics"
                gradeLevel = "Grade 4"
                language = "en"
                standardVersion = "v1"
                reviewState = "REVIEWED"
                status = "PUBLISHED"
            },
        )
        unitQuestions.save(
            ContentUnitQuestionEntity().apply {
                unitId = unit.id
                orderIndex = 0
                qType = "MULTIPLE_CHOICE"
                text = "What is 2 + 2?"
                options = "[\"3\",\"4\"]"
                correctAnswer = "4"
                points = 1
                difficulty = 2
            },
        )

        val adopted = adoption.adopt(teacher, unit.generationKey)
        assertEquals("EXAM", adopted.kind)
        val copy = exams.findById(requireNotNull(adopted.examId)).orElseThrow()
        assertEquals(teacher.id, copy.createdBy)
        assertEquals(ExamStatus.DRAFT, copy.status)
        assertEquals(1L, examQuestions.countByExamId(copy.id))
        val source = exams.findById(unit.id).orElseThrow()
        assertEquals(ContentProjectionService.SYSTEM_AUTHOR_ID, source.createdBy)
        assertEquals(ExamStatus.PUBLISHED, source.status)
    }

    @Test
    fun `dismissing a generation deletes draft copies but keeps a published copy`() {
        val school = school("Lakeview Delete Copies")
        val teacher = teacher("gen-teacher-delete-copies", school, "Grade 4")
        val unit = units.save(
            ContentUnitEntity().apply {
                id = UUID.randomUUID()
                generationKey = "ke:copy:delete"
                taskType = "NOTES"
                title = "Generated notes"
                subject = "Mathematics"
                gradeLevel = "Grade 4"
                language = "en"
                standardVersion = "v1"
            },
        )
        val draft = copyPost(teacher, unit.id, "Draft copy", "DRAFT", false)
        val published = copyPost(teacher, unit.id, "Published copy", "PUBLISHED", true)

        val cleanup = adoption.deleteAdopted(teacher, unit.generationKey)

        assertEquals(1, cleanup.deletedDrafts)
        assertEquals(1, cleanup.keptPublished)
        assertFalse(posts.findById(draft.id).isPresent)
        assertTrue(posts.findById(published.id).isPresent)
    }

    private fun copyPost(
        teacher: UserEntity,
        sourceUnitId: UUID,
        title: String,
        status: String,
        published: Boolean,
    ): LearningPostEntity {
        val post = posts.save(
            LearningPostEntity().apply {
                id = UUID.randomUUID()
                this.title = title
                subject = "Mathematics"
                gradeLevel = "Grade 4"
                createdBy = teacher.id
                teacherId = teacher.id
                this.status = status
                isPublished = published
            },
        )
        contents.save(
            LearningContentEntity().apply {
                id = UUID.randomUUID()
                postId = post.id
                contentType = ContentType.NOTES
                this.title = "Copy"
                content = "Copied body"
                orderIndex = 0
                sourceMaterialId = sourceUnitId.toString()
            },
        )
        return post
    }

    private fun generatedPost(school: SchoolEntity, title: String, scope: LearningScope): LearningPostEntity {
        ensureSystemAuthor()
        val post = posts.save(
            LearningPostEntity().apply {
                id = UUID.randomUUID()
                this.title = title
                subject = "Mathematics"
                gradeLevel = "Grade 4"
                this.scope = scope
                visibility = MaterialVisibility.SCHOOL
                schoolId = school.id
                teacherId = null
                createdBy = ContentProjectionService.SYSTEM_AUTHOR_ID
                status = ContentProjectionService.PUBLISHED
                isPublished = true
                reviewState = "REVIEWED"
            },
        )
        contents.save(
            LearningContentEntity().apply {
                id = UUID.randomUUID()
                postId = post.id
                contentType = ContentType.NOTES
                this.title = "Step 1"
                this.content = "Generated body"
                durationMinutes = 0
                orderIndex = 0
            },
        )
        return post
    }

    private fun ensureSystemAuthor() {
        if (users.existsById(ContentProjectionService.SYSTEM_AUTHOR_ID)) return
        users.save(
            UserEntity().apply {
                id = ContentProjectionService.SYSTEM_AUTHOR_ID
                name = ContentProjectionService.SYSTEM_AUTHOR_NAME
                passwordHash = ""
                role = Role.ADMIN
                isActive = false
                isVerified = true
            },
        )
    }

    private fun school(name: String): SchoolEntity = schools.save(
        SchoolEntity().apply {
            this.name = name + " " + UUID.randomUUID().toString().take(4)
            isActive = true
        },
    )

    private fun teacher(email: String, school: SchoolEntity, grade: String): UserEntity = users.save(
        UserEntity().apply {
            this.email = email + "-" + UUID.randomUUID().toString().take(6) + "@generated.test"
            phoneNumber = "07" + UUID.randomUUID().toString().replace("-", "").take(8)
            passwordHash = "not-a-real-hash"
            name = "Generated Library Teacher"
            role = Role.TEACHER
            schoolId = school.id
            gradeLevel = grade
            isActive = true
            isVerified = true
            verificationStatus = com.afrithecus.brainbox.api.identity.model.AccountStatus.VERIFIED
        },
    )
}
