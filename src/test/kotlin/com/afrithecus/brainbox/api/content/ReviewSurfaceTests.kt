package com.afrithecus.brainbox.api.content

import com.afrithecus.brainbox.api.auth.web.AuthResponse
import com.afrithecus.brainbox.api.content.entity.ConceptEntity
import com.afrithecus.brainbox.api.content.ai.GenerationRequest
import com.afrithecus.brainbox.api.content.entity.ContentUnitEntity
import com.afrithecus.brainbox.api.content.entity.ContentUnitStepEntity
import com.afrithecus.brainbox.api.content.entity.GenerationJobEntity
import com.afrithecus.brainbox.api.content.entity.CurriculumMapEntity
import com.afrithecus.brainbox.api.content.repository.ConceptRepository
import com.afrithecus.brainbox.api.content.repository.ContentReviewRepository
import com.afrithecus.brainbox.api.content.repository.ContentUnitRepository
import com.afrithecus.brainbox.api.content.repository.ContentUnitStepRepository
import com.afrithecus.brainbox.api.content.repository.CurriculumMapRepository
import com.afrithecus.brainbox.api.content.repository.GenerationJobRepository
import com.afrithecus.brainbox.api.exams.entity.ExamEntity
import com.afrithecus.brainbox.api.exams.model.ExamScope
import com.afrithecus.brainbox.api.exams.model.ExamStatus
import com.afrithecus.brainbox.api.exams.repository.ExamRepository
import com.afrithecus.brainbox.api.learning.entity.LearningPostEntity
import com.afrithecus.brainbox.api.learning.model.MaterialVisibility
import com.afrithecus.brainbox.api.content.web.ContentFeedbackPayload
import com.afrithecus.brainbox.api.content.web.ContentReviewPayload
import com.afrithecus.brainbox.api.content.web.ReviewItemPayload
import com.afrithecus.brainbox.api.content.web.ReviewQueuePayload
import com.afrithecus.brainbox.api.content.web.SubmitFeedbackRequest
import com.afrithecus.brainbox.api.identity.entity.SchoolEntity
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.learning.LearningService
import com.afrithecus.brainbox.api.learning.model.LearningScope
import com.afrithecus.brainbox.api.learning.repository.LearningPostRepository
import jakarta.persistence.EntityManager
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
import java.time.Instant
import java.util.UUID

/**
 * Phase 7.4b teacher review surface over HTTP: queue filtering and cursoring, item
 * detail with the validator report, the two-teacher decision flow, decision history,
 * feedback upsert, and teacher-only access.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class ReviewSurfaceTests(
    @Autowired private val mockMvc: MockMvc,
    @Autowired private val objectMapper: ObjectMapper,
    @Autowired private val users: UserRepository,
    @Autowired private val schools: SchoolRepository,
    @Autowired private val contentUnits: ContentUnitRepository,
    @Autowired private val unitSteps: ContentUnitStepRepository,
    @Autowired private val concepts: ConceptRepository,
    @Autowired private val curriculumMaps: CurriculumMapRepository,
    @Autowired private val reviews: ContentReviewRepository,
    @Autowired private val projection: ContentProjectionService,
    @Autowired private val posts: LearningPostRepository,
    @Autowired private val learningService: LearningService,
    @Autowired private val reviewers: ContentReviewPolicyService,
    @Autowired private val passwordEncoder: PasswordEncoder,
    @Autowired private val entityManager: EntityManager,
    @Autowired private val generationJobs: GenerationJobRepository,
    @Autowired private val exams: ExamRepository,
    @Autowired private val rejectedRetention: ReviewRejectedRetentionScheduler,
) {

    private val schoolId: UUID = UUID.fromString("37af75a3-2ef2-415d-b74b-eb26293de085")
    private val otherSchoolId: UUID = UUID.fromString("47bf75a3-2ef2-415d-b74b-eb26293de086")
    @Test
    fun `queue filters by state and subject and returns a page`() {
        val teacher = teacher("0744600201")
        val token = token(teacher)
        val maths = contentUnits.save(unit("Fractions", "Mathematics", "UNREVIEWED"))
        contentUnits.save(unit("Photosynthesis", "Biology", "UNREVIEWED"))
        contentUnits.save(unit("Already reviewed", "Mathematics", "REVIEWED"))

        val body = mockMvc.perform(
            get("/teacher/review/queue")
                .param("state", "UNREVIEWED")
                .param("subject", "Mathematics")
                .param("limit", "20")
                .header("Authorization", auth(token))
        ).andExpect(status().isOk).andReturn().response.contentAsString

        val page = objectMapper.readValue(body, ReviewQueuePayload::class.java)
        check(page.items.size == 1) { "expected one item, got " + page.items.size }
        check(page.items.single().contentId == maths.id.toString())
        check(page.items.single().reviewState == "UNREVIEWED")
        check(page.items.single().generated)
        check(page.nextCursor == null)
    }

    @Test
    fun `a rejection without a reason is refused`() {
        val actor = teacher("0744600299")
        val token = token(actor)
        val unit = contentUnits.save(unit("No reason", "Mathematics", "UNREVIEWED"))

        mockMvc.perform(
            post("/teacher/review/UNIT/" + unit.id + "/decision")
                .header("Authorization", auth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf("decision" to "REJECT")))
        ).andExpect(status().isBadRequest)

        mockMvc.perform(
            post("/teacher/review/UNIT/" + unit.id + "/decision")
                .header("Authorization", auth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf(
                    "decision" to "REJECT",
                    "comment" to "The answer key is wrong; regenerate it.",
                )))
        ).andExpect(status().isOk)
    }

    @Test
    fun `two distinct teacher approvals resolve the item and appear in the history`() {
        val first = teacher("0744600202")
        val second = teacher("0744600203")
        val unit = contentUnits.save(unit("Angles", "Mathematics", "UNREVIEWED"))

        decide(first, "APPROVE", unit)
        decide(second, "APPROVE", unit)

        val item = read(
            mockMvc.perform(
                get("/teacher/review/UNIT/" + unit.id).header("Authorization", auth(token(first)))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            ReviewItemPayload::class.java,
        )
        check(item.reviewState == "REVIEWED") { "expected REVIEWED, got " + item.reviewState }
        check(item.reviews.size == 2) { "expected two decisions, got " + item.reviews.size }
        check(item.outcome?.state == "REVIEWED")
        check(item.outcome.autoApproved == false)
        check(item.validation.blockers) // sparse fixture: no steps, so validation blocks

        val history = mockMvc.perform(
            get("/teacher/review/UNIT/" + unit.id + "/decisions").header("Authorization", auth(token(first)))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val rows = objectMapper.readValue(history, Array<ContentReviewPayload>::class.java)
        check(rows.size == 2)
        check(rows.all { it.decision == "APPROVE" })
        check(reviews.findAllByContentTypeAndContentIdAndContentVersion("UNIT", unit.id, 1).size == 2)
    }

    @Test
    fun `a single approval resolves when the policy quorum is one`() {
        val reviewer = teacher("0744600209")
        reviewers.upsert(
            "GLOBAL",
            "",
            ContentReviewPolicyRequest(
                requireHumanReview = true,
                autoApproveEnabled = false,
                quorumRequired = 1,
                publishAuthority = "HUMAN",
            ),
            reviewer.id,
        )
        val unit = contentUnits.save(unit("Single reviewer", "Mathematics", "UNREVIEWED"))

        decide(reviewer, "APPROVE", unit)

        val item = read(
            mockMvc.perform(
                get("/teacher/review/UNIT/" + unit.id).header("Authorization", auth(token(reviewer)))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            ReviewItemPayload::class.java,
        )
        check(item.reviewState == "REVIEWED") { "expected REVIEWED, got " + item.reviewState }
        check(item.outcome?.state == "REVIEWED")
        check(item.outcome?.quorumRequired == 1)
    }

    @Test
    fun `another school's scoped unit is not reviewable from the teacher queue`() {
        val teacher = teacher("0744600210")
        val token = token(teacher)
        ensureOtherSchool()
        val unit = contentUnits.save(unit("Other school", "Mathematics", "UNREVIEWED").apply {
            schoolId = otherSchoolId
            scope = LearningScope.SCHOOL
        })

        val page = read(
            mockMvc.perform(
                get("/teacher/review/queue")
                    .param("state", "UNREVIEWED")
                    .header("Authorization", auth(token))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            ReviewQueuePayload::class.java,
        )
        check(page.items.none { it.contentId == unit.id.toString() }) {
            "platform/global content must stay with the admin review surface"
        }

        mockMvc.perform(
            get("/teacher/review/UNIT/" + unit.id).header("Authorization", auth(token))
        ).andExpect(status().isNotFound)

        mockMvc.perform(
            post("/teacher/review/UNIT/" + unit.id + "/decision")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"decision\":\"APPROVE\",\"reasonTags\":[],\"contentVersion\":1}")
                .header("Authorization", auth(token))
        ).andExpect(status().isNotFound)
    }

    @Test
    fun `feedback upserts one row per teacher and content item`() {
        val teacher = teacher("0744600204")
        val token = token(teacher)
        val unit = contentUnits.save(unit("Decimals", "Mathematics", "UNREVIEWED"))

        val first = feedback(token, unit, 3)
        val second = feedback(token, unit, 5)

        check(first.id == second.id) { "feedback should update, not duplicate" }
        check(second.score == 5)
        check(second.tags == listOf("clear"))

        val fetched = read(
            mockMvc.perform(
                get("/teacher/content/feedback")
                    .param("contentType", "UNIT")
                    .param("contentId", unit.id.toString())
                    .header("Authorization", auth(token))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            ContentFeedbackPayload::class.java,
        )
        check(fetched.id == first.id && fetched.score == 5)
    }

    @Test
    fun `the review surface requires a teacher token`() {
        val unit = contentUnits.save(unit("Protected", "Mathematics", "UNREVIEWED"))

        mockMvc.perform(get("/teacher/review/queue")).andExpect(status().isUnauthorized)

        val learner = learner("0744600205")
        mockMvc.perform(
            get("/teacher/review/queue").header("Authorization", auth(token(learner)))
        ).andExpect(status().isForbidden)

        mockMvc.perform(
            get("/teacher/review/UNIT/" + unit.id).header("Authorization", auth(token(learner)))
        ).andExpect(status().isForbidden)
    }

    @Test
    fun `a unit that fails a gate stays UNREVIEWED, projects hidden and stays in the queue`() {
        val teacher = teacher("0744600206")
        val token = token(teacher)
        val unit = seedGatedUnit("Warning item")

        projection.project(unit.id)

        entityManager.flush()
        entityManager.clear()

        check(contentUnits.findById(unit.id).orElseThrow().reviewState == "UNREVIEWED")
        check(!posts.findById(unit.id).orElseThrow().isPublished)

        val body = mockMvc.perform(
            get("/teacher/review/queue")
                .param("state", "UNREVIEWED")
                .param("limit", "20")
                .header("Authorization", auth(token))
        ).andExpect(status().isOk).andReturn().response.contentAsString
        val page = objectMapper.readValue(body, ReviewQueuePayload::class.java)
        check(page.items.any { it.contentId == unit.id.toString() }) { "a gated unit must remain in the exception queue" }

        val detail = read(
            mockMvc.perform(
                get("/teacher/review/UNIT/" + unit.id).header("Authorization", auth(token))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            ReviewItemPayload::class.java,
        )
        check(detail.body == "Body for Warning item") { "the reviewer must receive the unit body" }
        check(detail.steps.size == 3) { "the reviewer must receive every step, got " + detail.steps.size }
        check(detail.steps.first().title == "Step 0")
        check(detail.steps.first().body == "Explanation for step 0")
    }

    @Test
    fun `a human approval re-projects a hidden unit and makes it learner-visible`() {
        val first = teacher("0744600207")
        val second = teacher("0744600208")
        val unit = seedGatedUnit("Hidden geometry")
        projection.project(unit.id)
        entityManager.flush()
        entityManager.clear()
        check(!posts.findById(unit.id).orElseThrow().isPublished)

        decide(first, "APPROVE", unit)
        decide(second, "APPROVE", unit)

        entityManager.flush()
        entityManager.clear()
        check(contentUnits.findById(unit.id).orElseThrow().reviewState == "REVIEWED")
        check(posts.findById(unit.id).orElseThrow().isPublished)

        val detail = learningService.detail(learner("0744600209"), unit.id.toString())
        check(detail.isPublished)
    }


    @Test
    fun `queue filters by task type and searches title and author`() {
        val teacher = teacher("0744600211")
        val token = token(teacher)
        contentUnits.save(unit("Equivalent fractions", "Mathematics", "UNREVIEWED").apply { taskType = "QUIZ" })
        contentUnits.save(unit("Photosynthesis notes", "Biology", "UNREVIEWED").apply { taskType = "NOTES" })

        val byType = read(
            mockMvc.perform(
                get("/teacher/review/queue").param("state", "UNREVIEWED").param("taskType", "quiz")
                    .header("Authorization", auth(token))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            ReviewQueuePayload::class.java,
        )
        check(byType.items.isNotEmpty())
        check(byType.items.all { it.taskType == "QUIZ" })
        check(byType.facets.taskTypes.contains("NOTES")) { "facets must keep the other task types available" }

        val bySearch = read(
            mockMvc.perform(
                get("/teacher/review/queue").param("state", "UNREVIEWED").param("search", "photosynthesis")
                    .header("Authorization", auth(token))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            ReviewQueuePayload::class.java,
        )
        check(bySearch.items.size == 1)
        check(bySearch.items.single().title == "Photosynthesis notes")
    }

    @Test
    fun `a compound cursor walks rows created at the same instant without skips or duplicates`() {
        val teacher = teacher("0744600212")
        val token = token(teacher)
        val first = contentUnits.save(unit("Cursor A", "Mathematics", "UNREVIEWED"))
        val second = contentUnits.save(unit("Cursor B", "Mathematics", "UNREVIEWED"))
        val third = contentUnits.save(unit("Cursor C", "Mathematics", "UNREVIEWED"))
        entityManager.flush()
        val shared = java.time.Instant.parse("2026-12-06T10:00:00Z")
        for (unit in listOf(first, second, third)) {
            entityManager.createNativeQuery("UPDATE content_units SET created_at = :ts WHERE id = :id")
                .setParameter("ts", shared)
                .setParameter("id", unit.id)
                .executeUpdate()
        }
        entityManager.flush()
        entityManager.clear()

        val seen = mutableListOf<String>()
        var cursor: String? = null
        repeat(3) {
            val body = mockMvc.perform(
                get("/teacher/review/queue")
                    .param("state", "UNREVIEWED")
                    .param("subject", "Mathematics")
                    .param("limit", "1")
                    .let { builder -> cursor?.let { builder.param("cursor", it) } ?: builder }
                    .header("Authorization", auth(token))
            ).andExpect(status().isOk).andReturn().response.contentAsString
            val page = objectMapper.readValue(body, ReviewQueuePayload::class.java)
            if (page.items.isNotEmpty()) seen += page.items.single().contentId
            cursor = page.nextCursor
        }
        check(seen.size == 3) { "expected three distinct rows, got " + seen }
        check(seen.toSet().size == 3)
    }

    @Test
    fun `an admin can delegate another school's review queue to a teacher`() {
        ensureOtherSchool()
        val admin = seed("0744600213", Role.ADMIN, "Platform Admin")
        val delegate = teacher("0744600214")
        val scoped = contentUnits.save(unit("Delegated unit", "Mathematics", "UNREVIEWED").apply {
            schoolId = otherSchoolId
            scope = LearningScope.SCHOOL
        })

        val before = read(
            mockMvc.perform(
                get("/teacher/review/queue").param("state", "UNREVIEWED")
                    .header("Authorization", auth(token(delegate)))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            ReviewQueuePayload::class.java,
        )
        check(before.items.none { it.contentId == scoped.id.toString() })

        mockMvc.perform(
            post("/admin/content/review-delegations")
                .header("Authorization", auth(token(admin)))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        mapOf(
                            "delegateUserId" to delegate.id.toString(),
                            "scope" to "SCHOOL",
                            "schoolId" to otherSchoolId.toString(),
                        )
                    )
                )
        ).andExpect(status().isOk)

        val after = read(
            mockMvc.perform(
                get("/teacher/review/queue").param("state", "UNREVIEWED")
                    .header("Authorization", auth(token(delegate)))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            ReviewQueuePayload::class.java,
        )
        check(after.items.any { it.contentId == scoped.id.toString() }) {
            "a delegated school row must appear in the teacher queue"
        }
        decide(delegate, "APPROVE", scoped)
    }

    @Test
    fun `a decision against a stale content token returns conflict`() {
        val teacher = teacher("0744600216")
        val token = token(teacher)
        val unit = contentUnits.save(unit("Stale decision", "Mathematics", "UNREVIEWED"))
        val current = contentUnits.findById(unit.id).orElseThrow()
        mockMvc.perform(
            post("/teacher/review/UNIT/" + unit.id + "/decision")
                .header("Authorization", auth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        mapOf(
                            "decision" to "APPROVE",
                            "expectedUpdatedAt" to current.updatedAt.toEpochMilli() - 1000,
                        )
                    )
                )
        ).andExpect(status().isConflict)
        mockMvc.perform(
            post("/teacher/review/UNIT/" + unit.id + "/decision")
                .header("Authorization", auth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    objectMapper.writeValueAsString(
                        mapOf(
                            "decision" to "APPROVE",
                            "expectedUpdatedAt" to current.updatedAt.toEpochMilli(),
                        )
                    )
                )
        ).andExpect(status().isOk)
    }

    @Test
    fun `regenerating a blocked unit queues the original request and clears stale decisions`() {
        val teacher = teacher("0744600215")
        val token = token(teacher)
        val unit = contentUnits.save(unit("Blocked item", "Mathematics", "UNREVIEWED"))
        val request = GenerationRequest(
            generationKey = unit.generationKey,
            taskType = "NOTES",
            subject = "Mathematics",
            gradeLevel = "Grade 4",
            language = "en",
            standardVersion = "ke-cbc-content-v1",
        )
        generationJobs.save(
            GenerationJobEntity().apply {
                generationKey = unit.generationKey
                taskType = "NOTES"
                gradeLevel = "Grade 4"
                status = "SUCCEEDED"
                source = "USER"
                requestedBy = teacher.id
                schoolId = this@ReviewSurfaceTests.schoolId
                requestPayload = objectMapper.writeValueAsString(request)
            }
        )
        decide(teacher, "APPROVE", unit)

        val payload = read(
            mockMvc.perform(
                post("/teacher/review/UNIT/" + unit.id + "/regenerate")
                    .header("Authorization", auth(token))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(mapOf(
                        "reason" to "The body is too vague for Grade 4 learners.",
                        "rating" to 2,
                        "reasonTags" to listOf("Clarity", "Curriculum fit"),
                        "instructions" to "Add a worked example",
                    )))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            com.afrithecus.brainbox.api.content.web.ReviewRegeneratePayload::class.java,
        )
        check(payload.status == "QUEUED")
        val job = generationJobs.findById(UUID.fromString(payload.jobId)).orElseThrow()
        check(job.regenerate)
        check(job.requestedBy == teacher.id) { "a regenerated job belongs to the reviewing teacher" }
        check(job.requestPayload!!.contains("Add a worked example"))
        check(job.requestPayload!!.contains("The body is too vague for Grade 4 learners."))
        check(job.requestPayload!!.contains("[Clarity]"))
        check(job.requestPayload!!.contains("Reviewer rating: 2/5"))
        check(job.requestPayload!!.contains("revisionContext"))
        check(job.requestPayload!!.contains("Body for Blocked item"))
        check(reviews.findAllByContentTypeAndContentIdAndContentVersion("UNIT", unit.id, 1).isEmpty()) {
            "stale approvals must not survive regeneration"
        }
    }


    @Test
    fun `a community material enters the queue and a rejection hides it`() {
        val teacher = teacher("0744600217")
        val token = token(teacher)
        val post = posts.save(
            LearningPostEntity().apply {
                title = "Community fractions share"
                subject = "Mathematics"
                gradeLevel = "Grade 4"
                scope = LearningScope.GLOBAL
                visibility = MaterialVisibility.GLOBAL
                status = "PUBLISHED"
                isPublished = true
                reviewState = "UNREVIEWED"
                createdBy = teacher.id
                teacherId = teacher.id
                schoolId = schoolId
            }
        )
        val queue = read(
            mockMvc.perform(
                get("/teacher/review/queue").param("state", "UNREVIEWED").param("search", "Community fractions")
                    .header("Authorization", auth(token))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            ReviewQueuePayload::class.java,
        )
        check(queue.items.any { it.contentType == "MATERIAL" && it.contentId == post.id.toString() }) {
            "a community material must appear in the review queue"
        }
        val detail = read(
            mockMvc.perform(
                get("/teacher/review/MATERIAL/" + post.id).header("Authorization", auth(token))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            ReviewItemPayload::class.java,
        )
        check(detail.contentType == "MATERIAL")
        check(detail.validation.findings.any { it.code == "MANUAL_REVIEW" })

        mockMvc.perform(
            post("/teacher/review/MATERIAL/" + post.id + "/decision")
                .header("Authorization", auth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf("decision" to "REJECT", "reasonTags" to listOf("Accuracy"))))
        ).andExpect(status().isOk)

        entityManager.flush()
        entityManager.clear()
        val stored = posts.findById(post.id).orElseThrow()
        check(stored.reviewState == "REJECTED")
        check(!stored.isPublished)
        check(stored.status == "ARCHIVED")
    }

    @Test
    fun `a global exam enters the queue and a rejection returns it to draft`() {
        val teacher = teacher("0744600218")
        val token = token(teacher)
        val exam = exams.save(
            ExamEntity().apply {
                title = "Community geometry exam"
                subject = "Mathematics"
                scope = ExamScope.GLOBAL
                status = ExamStatus.PUBLISHED
                reviewState = "UNREVIEWED"
                gradeLevel = 4
                createdBy = teacher.id
                schoolId = schoolId
            }
        )
        val queue = read(
            mockMvc.perform(
                get("/teacher/review/queue").param("state", "UNREVIEWED").param("search", "Community geometry")
                    .header("Authorization", auth(token))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            ReviewQueuePayload::class.java,
        )
        check(queue.items.any { it.contentType == "EXAM" && it.contentId == exam.id.toString() }) {
            "a global exam must appear in the review queue"
        }
        val detail = read(
            mockMvc.perform(
                get("/teacher/review/EXAM/" + exam.id).header("Authorization", auth(token))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            ReviewItemPayload::class.java,
        )
        check(detail.contentType == "EXAM")
        check(detail.subject == "Mathematics")

        mockMvc.perform(
            post("/teacher/review/EXAM/" + exam.id + "/decision")
                .header("Authorization", auth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(mapOf("decision" to "REJECT", "reasonTags" to listOf("Accuracy"))))
        ).andExpect(status().isOk)

        entityManager.flush()
        entityManager.clear()
        val stored = exams.findById(exam.id).orElseThrow()
        check(stored.reviewState == "REJECTED")
        check(stored.status == ExamStatus.DRAFT)
    }

    // ---------------------------------------------------------------- fixtures

    private fun decide(actor: UserEntity, decision: String, unit: ContentUnitEntity) {
        mockMvc.perform(
            post("/teacher/review/UNIT/" + unit.id + "/decision")
                .header("Authorization", auth(token(actor)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"decision\":\"" + decision + "\",\"comment\":\"looks good\"}")
        ).andExpect(status().isOk)
    }

    private fun feedback(token: String, unit: ContentUnitEntity, score: Int): ContentFeedbackPayload {
        val body = objectMapper.writeValueAsString(
            SubmitFeedbackRequest(
                contentType = "UNIT",
                contentId = unit.id.toString(),
                score = score,
                tags = listOf("clear"),
                comment = "useful for revision",
            )
        )
        return read(
            mockMvc.perform(
                post("/teacher/content/feedback").header("Authorization", auth(token))
                    .contentType(MediaType.APPLICATION_JSON).content(body)
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            ContentFeedbackPayload::class.java,
        )
    }

    @Test
    fun `queue defaults to recent order and supports oldest first`() {
        val teacher = teacher("0744600231")
        val token = token(teacher)
        val first = contentUnits.save(unit("First oldest", "Mathematics", "UNREVIEWED"))
        Thread.sleep(5)
        val second = contentUnits.save(unit("Second newer", "Mathematics", "UNREVIEWED"))
        Thread.sleep(5)
        val third = contentUnits.save(unit("Third newest", "Mathematics", "UNREVIEWED"))

        val recent = read(
            mockMvc.perform(
                get("/teacher/review/queue")
                    .param("state", "UNREVIEWED")
                    .param("limit", "10")
                    .header("Authorization", auth(token))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            ReviewQueuePayload::class.java,
        )
        check(recent.items.map { it.contentId } == listOf(third.id.toString(), second.id.toString(), first.id.toString())) {
            "default order must be newest first"
        }

        val old = read(
            mockMvc.perform(
                get("/teacher/review/queue")
                    .param("state", "UNREVIEWED")
                    .param("limit", "10")
                    .param("sort", "old")
                    .header("Authorization", auth(token))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            ReviewQueuePayload::class.java,
        )
        check(old.items.map { it.contentId } == listOf(first.id.toString(), second.id.toString(), third.id.toString())) {
            "sort=old must be oldest first"
        }

        mockMvc.perform(
            get("/teacher/review/queue")
                .param("state", "UNREVIEWED")
                .param("sort", "sideways")
                .header("Authorization", auth(token))
        ).andExpect(status().isBadRequest)
    }

    @Test
    fun `regeneration requires a meaningful reason`() {
        val teacher = teacher("0744600232")
        val token = token(teacher)
        val unit = contentUnits.save(unit("Needs a reason", "Mathematics", "UNREVIEWED"))
        generationJobs.save(
            GenerationJobEntity().apply {
                generationKey = unit.generationKey
                taskType = "NOTES"
                gradeLevel = "Grade 4"
                status = "SUCCEEDED"
                source = "USER"
                requestedBy = teacher.id
                schoolId = this@ReviewSurfaceTests.schoolId
                requestPayload = objectMapper.writeValueAsString(GenerationRequest(
                    generationKey = unit.generationKey,
                    taskType = "NOTES",
                    subject = "Mathematics",
                    gradeLevel = "Grade 4",
                    language = "en",
                    standardVersion = "ke-cbc-content-v1",
                ))
            }
        )
        mockMvc.perform(
            post("/teacher/review/UNIT/" + unit.id + "/regenerate")
                .header("Authorization", auth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"instructions\":\"fix this\"}")
        ).andExpect(status().isBadRequest)
        mockMvc.perform(
            post("/teacher/review/UNIT/" + unit.id + "/regenerate")
                .header("Authorization", auth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"short\"}")
        ).andExpect(status().isBadRequest)
    }

    @Test
    fun `deleting a review unit removes its projection and history`() {
        val teacher = teacher("0744600233")
        val token = token(teacher)
        val unit = seedGatedUnit("Delete this unit")
        projection.project(unit.id)
        entityManager.flush()
        entityManager.clear()
        check(posts.findById(unit.id).isPresent)

        mockMvc.perform(
            delete("/teacher/review/UNIT/" + unit.id)
                .header("Authorization", auth(token))
        ).andExpect(status().isNoContent)

        entityManager.flush()
        entityManager.clear()
        check(contentUnits.findById(unit.id).isEmpty) { "the unit must be deleted" }
        check(posts.findById(unit.id).isEmpty) { "the projected post must be deleted" }
    }

    @Test
    fun `the rejected retention sweep permanently removes old rejected units`() {
        val unit = contentUnits.save(unit("Old rejected", "Mathematics", "REJECTED"))
        rejectedRetention.pruneBefore(Instant.now().plusSeconds(5))
        entityManager.flush()
        entityManager.clear()
        check(contentUnits.findById(unit.id).isEmpty) { "the rejected unit must be purged after the window" }
    }

    @Test
    fun `an approved material remains visible in the published review tab`() {
        val first = teacher("0744600234")
        val second = teacher("0744600235")
        val post = posts.save(
            LearningPostEntity().apply {
                title = "Approved community material"
                subject = "Mathematics"
                gradeLevel = "Grade 4"
                scope = LearningScope.GLOBAL
                visibility = MaterialVisibility.GLOBAL
                status = "PUBLISHED"
                isPublished = true
                reviewState = "UNREVIEWED"
                createdBy = first.id
                teacherId = first.id
                schoolId = schoolId
            }
        )
        for (actor in listOf(first, second)) {
            mockMvc.perform(
                post("/teacher/review/MATERIAL/" + post.id + "/decision")
                    .header("Authorization", auth(token(actor)))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(mapOf(
                        "decision" to "APPROVE",
                        "comment" to "Reviewed and clear.",
                    )))
            ).andExpect(status().isOk)
        }
        val page = read(
            mockMvc.perform(
                get("/teacher/review/queue")
                    .param("state", "REVIEWED")
                    .param("search", "Approved community material")
                    .header("Authorization", auth(token(first)))
            ).andExpect(status().isOk).andReturn().response.contentAsString,
            ReviewQueuePayload::class.java,
        )
        check(page.items.any { it.contentType == "MATERIAL" && it.contentId == post.id.toString() }) {
            "approved MATERIAL rows must stay visible in the Published tab"
        }
    }

    private fun unit(title: String, subject: String, state: String): ContentUnitEntity =
        ContentUnitEntity().apply {
            ensureSchool()
            generationKey = "test:review-surface:" + UUID.randomUUID()
            taskType = "NOTES"
            this.title = title
            this.subject = subject
            gradeLevel = "Grade 4"
            language = "en"
            body = "Body for " + title
            provenance = "GENERATED"
            reviewState = state
            status = "DRAFT"
            this.schoolId = this@ReviewSurfaceTests.schoolId
            scope = LearningScope.SCHOOL
        }

    private fun ensureSchool() {
        if (schools.findById(schoolId).isEmpty) {
            schools.save(
                SchoolEntity().apply {
                    id = schoolId
                    name = "Review Test School"
                },
            )
        }
    }

    private fun ensureOtherSchool() {
        if (schools.findById(otherSchoolId).isEmpty) {
            schools.save(
                SchoolEntity().apply {
                    id = otherSchoolId
                    name = "Other Review School"
                },
            )
        }
    }

    /**
     * A generated-looking unit whose only validation finding is a warning: it has a
     * title, three explained steps and a curriculum mapping but no questions. Under
     * 7.5c that is below the 1.0 validator bar, so the machine leaves it hidden and
     * UNREVIEWED for the exception queue.
     */
    private fun seedGatedUnit(title: String): ContentUnitEntity {
        val concept = concepts.save(
            ConceptEntity().apply {
                code = "REVIEW-" + UUID.randomUUID().toString().replace("-", "").substring(0, 6)
                name = "Fractions"
                subject = "Mathematics"
                sortOrder = 0
            }
        )
        curriculumMaps.save(
            CurriculumMapEntity().apply {
                conceptId = concept.id
                countryCode = "KE"
                curriculum = "CBC"
                gradeLevel = "Grade 4"
            }
        )
        val unit = contentUnits.save(unit(title, "Mathematics", "UNREVIEWED").apply { conceptId = concept.id })
        repeat(3) { index ->
            unitSteps.save(
                ContentUnitStepEntity().apply {
                    unitId = unit.id
                    orderIndex = index
                    this.title = "Step " + index
                    body = "Explanation for step " + index
                }
            )
        }
        return unit
    }

    private fun teacher(phone: String) = seed(phone, Role.TEACHER, "Review Teacher")

    private fun learner(phone: String) = seed(phone, Role.STUDENT, "Review Learner")

    private fun seed(phone: String, role: Role, name: String): UserEntity =
        users.save(
            UserEntity().apply {
                ensureSchool()
                phoneNumber = phone
                email = phone + "@review.test"
                passwordHash = passwordEncoder.encode("password123") ?: error("encode")
                this.name = name
                this.role = role
                this.schoolId = this@ReviewSurfaceTests.schoolId
                this.gradeLevel = if (role == Role.STUDENT) "Grade 4" else null
                isActive = true
                isVerified = true
            }
        )

    private fun token(user: UserEntity): String {
        val body = mockMvc.perform(
            post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"identifier\":\"" + user.email + "\",\"password\":\"password123\"}")
        ).andExpect(status().isOk).andReturn().response.contentAsString
        return objectMapper.readValue(body, AuthResponse::class.java).sessionToken!!
    }

    private fun auth(token: String) = "Bearer " + token

    private fun <T> read(body: String, type: Class<T>): T = objectMapper.readValue(body, type)
}
