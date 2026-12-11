package com.afrithecus.brainbox.api.content

import com.afrithecus.brainbox.api.common.error.conflict
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.content.entity.ContentFeedbackEntity
import com.afrithecus.brainbox.api.content.entity.ContentReviewDelegationEntity
import com.afrithecus.brainbox.api.content.entity.ContentReviewEntity
import com.afrithecus.brainbox.api.content.entity.ContentUnitEntity
import com.afrithecus.brainbox.api.content.entity.ModerationOutcomeEntity
import com.afrithecus.brainbox.api.content.repository.ContentFeedbackRepository
import com.afrithecus.brainbox.api.content.repository.ContentReviewRepository
import com.afrithecus.brainbox.api.content.repository.ContentUnitQuestionRepository
import com.afrithecus.brainbox.api.content.repository.ContentUnitRepository
import com.afrithecus.brainbox.api.content.repository.ContentUnitStepRepository
import com.afrithecus.brainbox.api.content.repository.GenerationJobRepository
import com.afrithecus.brainbox.api.content.repository.ModerationOutcomeRepository
import com.afrithecus.brainbox.api.content.validation.ContentValidationService
import com.afrithecus.brainbox.api.content.validation.ValidationReport
import com.afrithecus.brainbox.api.content.web.ContentFeedbackPayload
import com.afrithecus.brainbox.api.content.web.ContentReviewPayload
import com.afrithecus.brainbox.api.content.web.ModerationOutcomePayload
import com.afrithecus.brainbox.api.content.web.ReviewDecisionRequest
import com.afrithecus.brainbox.api.content.web.ReviewItemPayload
import com.afrithecus.brainbox.api.content.web.ReviewQuestionPayload
import com.afrithecus.brainbox.api.content.web.ReviewQueueFacets
import com.afrithecus.brainbox.api.content.web.ReviewQueueItem
import com.afrithecus.brainbox.api.content.web.ReviewQueuePayload
import com.afrithecus.brainbox.api.content.web.ReviewRegeneratePayload
import com.afrithecus.brainbox.api.content.web.ReviewStepPayload
import com.afrithecus.brainbox.api.content.web.SubmitFeedbackRequest
import com.afrithecus.brainbox.api.content.web.ValidationFindingPayload
import com.afrithecus.brainbox.api.content.web.ValidationReportPayload
import com.afrithecus.brainbox.api.exams.entity.ExamEntity
import com.afrithecus.brainbox.api.exams.model.ExamScope
import com.afrithecus.brainbox.api.exams.repository.ExamQuestionRepository
import com.afrithecus.brainbox.api.exams.repository.ExamRepository
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.learning.entity.LearningPostEntity
import com.afrithecus.brainbox.api.learning.model.LearningScope
import com.afrithecus.brainbox.api.learning.model.MaterialVisibility
import com.afrithecus.brainbox.api.learning.repository.LearningContentRepository
import com.afrithecus.brainbox.api.learning.repository.LearningContentSessionRepository
import com.afrithecus.brainbox.api.learning.repository.LearningPostRepository
import com.afrithecus.brainbox.api.learning.repository.LearningProgressRepository
import com.afrithecus.brainbox.api.learning.repository.LearningViewRepository
import com.afrithecus.brainbox.api.learning.repository.MaterialPrerequisiteRepository
import com.afrithecus.brainbox.api.learning.repository.MaterialSeriesItemRepository
import com.afrithecus.brainbox.api.learning.repository.MaterialShareGrantRepository
import com.afrithecus.brainbox.api.learning.repository.MaterialVersionRepository
import com.afrithecus.brainbox.api.learning.repository.ReadableFileRepository
import com.afrithecus.brainbox.api.learning.repository.ReadingProgressRepository
import com.afrithecus.brainbox.api.learning.repository.ReadingSessionRepository
import jakarta.persistence.EntityManager
import jakarta.persistence.Tuple
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/**
 * Phase 7.4b teacher review surfaces. Keeps HTTP concerns in the controllers and
 * the workflow in [ReviewService]; this service only assembles the queue, folds the
 * validator report into an item view, and owns the feedback upsert.
 */
@Service
class ReviewSurfaceService(
    private val units: ContentUnitRepository,
    private val reviews: ReviewService,
    private val validation: ContentValidationService,
    private val feedback: ContentFeedbackRepository,
    private val steps: ContentUnitStepRepository,
    private val questions: ContentUnitQuestionRepository,
    private val mapper: ObjectMapper,
    private val em: EntityManager,
    private val generationJobs: GenerationJobRepository,
    private val jobService: GenerationJobService,
    private val delegationService: ReviewDelegationService,
    private val reviewRows: ContentReviewRepository,
    private val outcomes: ModerationOutcomeRepository,
    private val posts: LearningPostRepository,
    private val postContents: LearningContentRepository,
    private val exams: ExamRepository,
    private val examQuestions: ExamQuestionRepository,
    private val users: UserRepository,
    private val readables: ReadableFileRepository,
    private val materialVersions: MaterialVersionRepository,
    private val seriesItems: MaterialSeriesItemRepository,
    private val prerequisites: MaterialPrerequisiteRepository,
    private val shareGrants: MaterialShareGrantRepository,
    private val learningViews: LearningViewRepository,
    private val learningProgress: LearningProgressRepository,
    private val learningSessions: LearningContentSessionRepository,
    private val readingProgress: ReadingProgressRepository,
    private val readingSessions: ReadingSessionRepository,
    private val clock: Clock,
) {

    @Transactional(readOnly = true)
    fun queue(
        actor: UserEntity,
        state: String?,
        subject: String?,
        grade: String?,
        taskType: String?,
        search: String?,
        limit: Int,
        cursor: String?,
        sort: String?,
    ): ReviewQueuePayload {
        val capped = limit.coerceIn(1, MAX_LIMIT)
        val after = cursor?.trim()?.takeIf { it.isNotEmpty() }?.let(::parseCursor)
        val wantedState = state?.trim()?.takeIf { it.isNotEmpty() }?.uppercase()
        val wantedSubject = subject?.trim()?.takeIf { it.isNotEmpty() }
        val wantedGrade = grade?.trim()?.takeIf { it.isNotEmpty() }
        val wantedTaskType = taskType?.trim()?.takeIf { it.isNotEmpty() }?.uppercase()
        val wantedSearch = search?.trim()?.takeIf { it.isNotEmpty() }?.lowercase()
        val wantedSort = normalizeSort(sort)
        val monthStart = clock.instant()
            .atZone(ZoneOffset.UTC)
            .withDayOfMonth(1)
            .toLocalDate()
            .atStartOfDay(ZoneOffset.UTC)
            .toInstant()

        val rows = mutableListOf<ReviewQueueItem>()
        rows += unitsForQueue(actor, wantedState, wantedSubject, wantedGrade, wantedTaskType, wantedSearch)
            .map { it.toQueueItem() }

        if (wantedState == STATE_UNREVIEWED || wantedState == STATE_REJECTED) {
            // Materials and exams enter the pending/rejected exception history.
            posts.findAllByReviewStateOrderByCreatedAtAsc(wantedState)
                .filter { allowedMaterial(actor, it, wantedSubject, wantedGrade, wantedTaskType, wantedSearch) }
                .forEach { rows += it.toQueueItem() }
            exams.findAllByReviewStateOrderByCreatedAtAsc(wantedState)
                .filter { allowedExam(actor, it, wantedSubject, wantedGrade, wantedTaskType, wantedSearch) }
                .forEach { rows += it.toQueueItem() }
        } else if (wantedState == STATE_REVIEWED) {
            // A REVIEWED state would otherwise list every legacy teacher material,
            // because their pre-migration default is REVIEWED. Keep only rows that
            // actually have a human/machine moderation outcome.
            val moderatedMaterials = moderatedIds(CONTENT_TYPE_MATERIAL)
            val moderatedExams = moderatedIds(CONTENT_TYPE_EXAM)
            posts.findAllByReviewStateOrderByCreatedAtAsc(STATE_REVIEWED)
                .filter { it.id in moderatedMaterials }
                .filter { allowedMaterial(actor, it, wantedSubject, wantedGrade, wantedTaskType, wantedSearch) }
                .forEach { rows += it.toQueueItem() }
            exams.findAllByReviewStateOrderByCreatedAtAsc(STATE_REVIEWED)
                .filter { it.id in moderatedExams }
                .filter { allowedExam(actor, it, wantedSubject, wantedGrade, wantedTaskType, wantedSearch) }
                .forEach { rows += it.toQueueItem() }
        }

        val facets = facetsFor(actor)
        val filteredByPeriod = when (wantedSort) {
            SORT_THIS_MONTH -> rows.filter { it.createdAt >= monthStart.toEpochMilli() }
            SORT_EARLIER -> rows.filter { it.createdAt < monthStart.toEpochMilli() }
            else -> rows
        }
        val comparator = compareBy<ReviewQueueItem>({ it.createdAt }, { it.contentId })
        val descending = wantedSort != SORT_OLD
        val sorted = filteredByPeriod
            .distinctBy { it.contentType + ":" + it.contentId }
            .sortedWith(if (descending) comparator.reversed() else comparator)
        val remaining = if (after == null) {
            sorted
        } else {
            sorted.filter { row ->
                val created = row.createdAt
                val cursorMillis = after.createdAt.toEpochMilli()
                if (created != cursorMillis) {
                    if (descending) created < cursorMillis else created > cursorMillis
                } else {
                    val id = row.contentId
                    if (descending) after.id == null || id < after.id.toString()
                    else after.id == null || id > after.id.toString()
                }
            }
        }
        val page = remaining.take(capped)
        return ReviewQueuePayload(
            items = page,
            nextCursor = if (remaining.size > capped && page.isNotEmpty()) {
                page.last().createdAt.toString() + ":" + page.last().contentId
            } else {
                null
            },
            facets = facets,
        )
    }

    /**
     * Facets are deliberately independent of the selected state so Pending,
     * Published and Rejected always expose the same filter choices. Legacy
     * REVIEWED materials only contribute when they have a moderation outcome.
     */
    private fun facetsFor(actor: UserEntity): ReviewQueueFacets {
        val facetRows = mutableListOf<ReviewQueueItem>()
        facetRows += unitsForQueue(actor, null, null, null, null, null).map { it.toQueueItem() }
        val moderatedMaterials = moderatedIds(CONTENT_TYPE_MATERIAL)
        val moderatedExams = moderatedIds(CONTENT_TYPE_EXAM)
        posts.findAllByReviewStateOrderByCreatedAtAsc(STATE_UNREVIEWED)
            .filter { allowedMaterial(actor, it, null, null, null, null) }
            .forEach { facetRows += it.toQueueItem() }
        posts.findAllByReviewStateOrderByCreatedAtAsc(STATE_REJECTED)
            .filter { allowedMaterial(actor, it, null, null, null, null) }
            .forEach { facetRows += it.toQueueItem() }
        posts.findAllByReviewStateOrderByCreatedAtAsc(STATE_REVIEWED)
            .filter { it.id in moderatedMaterials }
            .filter { allowedMaterial(actor, it, null, null, null, null) }
            .forEach { facetRows += it.toQueueItem() }
        exams.findAllByReviewStateOrderByCreatedAtAsc(STATE_UNREVIEWED)
            .filter { allowedExam(actor, it, null, null, null, null) }
            .forEach { facetRows += it.toQueueItem() }
        exams.findAllByReviewStateOrderByCreatedAtAsc(STATE_REJECTED)
            .filter { allowedExam(actor, it, null, null, null, null) }
            .forEach { facetRows += it.toQueueItem() }
        exams.findAllByReviewStateOrderByCreatedAtAsc(STATE_REVIEWED)
            .filter { it.id in moderatedExams }
            .filter { allowedExam(actor, it, null, null, null, null) }
            .forEach { facetRows += it.toQueueItem() }
        return ReviewQueueFacets(
            subjects = facetRows.map { it.subject }.filter { it.isNotBlank() }.distinct().sorted(),
            grades = facetRows.map { it.grade }.filter { it.isNotBlank() }.distinct().sorted(),
            taskTypes = facetRows.map { it.taskType }.filter { it.isNotBlank() }.distinct().sorted(),
        )
    }

    private fun moderatedIds(contentType: String): Set<UUID> =
        outcomes.findAllByContentTypeAndState(contentType, STATE_REVIEWED)
            .map { it.contentId }
            .toSet()

    private fun normalizeSort(raw: String?): String {
        val wanted = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: SORT_RECENT
        return when (wanted) {
            SORT_RECENT, SORT_THIS_MONTH, SORT_EARLIER, SORT_OLD -> wanted
            else -> throw invalidArgument("sort must be recent, this_month, earlier or old")
        }
    }

    /**
     * Appends the reviewer's visible unit scope: platform-global units, their own
     * school, units they generated, and explicit delegations.
     */
    private fun appendScope(jpql: StringBuilder, actor: UserEntity, bindings: MutableMap<String, Any>) {
        if (actor.role == Role.ADMIN) return
        jpql.append(" AND (u.scope = :globalScope")
        bindings["globalScope"] = LearningScope.GLOBAL
        if (actor.schoolId != null) {
            jpql.append(" OR u.schoolId = :actorSchool")
            bindings["actorSchool"] = actor.schoolId!!
        }
        jpql.append(
            " OR EXISTS (SELECT j.id FROM GenerationJobEntity j " +
                "WHERE j.generationKey = u.generationKey AND j.requestedBy = :actorId)",
        )
        bindings["actorId"] = actor.id
        var index = 0
        for (delegation in delegationService.activeFor(actor)) {
            if (delegation.scope != ReviewDelegationService.SCOPE_SCHOOL) continue
            val schoolId = delegation.schoolId ?: continue
            val schoolParam = "delegatedSchool" + index
            jpql.append(" OR (u.schoolId = :").append(schoolParam)
            bindings[schoolParam] = schoolId
            if (!delegation.subject.isNullOrBlank()) {
                val param = "delegatedSubject" + index
                jpql.append(" AND LOWER(u.subject) = LOWER(:").append(param).append(")")
                bindings[param] = delegation.subject!!
            }
            if (!delegation.gradeLevel.isNullOrBlank()) {
                val param = "delegatedGrade" + index
                jpql.append(" AND u.gradeLevel = :").append(param)
                bindings[param] = delegation.gradeLevel!!
            }
            jpql.append(")")
            index++
        }
        jpql.append(")")
    }

    /** Unit rows for the queue, without cursor paging; the merged queue applies it. */
    private fun unitsForQueue(
        actor: UserEntity,
        state: String?,
        subject: String?,
        grade: String?,
        taskType: String?,
        search: String?,
    ): List<ContentUnitEntity> {
        val jpql = StringBuilder("SELECT u FROM ContentUnitEntity u WHERE 1=1")
        val bindings = linkedMapOf<String, Any>()
        if (state != null) {
            jpql.append(" AND u.reviewState = :reviewState")
            bindings["reviewState"] = state
        }
        if (subject != null) {
            jpql.append(" AND LOWER(u.subject) = LOWER(:subject)")
            bindings["subject"] = subject
        }
        if (taskType != null && taskType != CONTENT_TYPE_MATERIAL && taskType != CONTENT_TYPE_EXAM) {
            jpql.append(" AND UPPER(u.taskType) = :taskType")
            bindings["taskType"] = taskType
        }
        if (taskType == CONTENT_TYPE_MATERIAL || taskType == CONTENT_TYPE_EXAM) {
            // A unit queue filtered to MATERIAL/EXAM is empty by definition.
            return emptyList()
        }
        if (search != null) {
            jpql.append(
                " AND (LOWER(COALESCE(u.title, '')) LIKE :search" +
                    " OR LOWER(u.subject) LIKE :search" +
                    " OR LOWER(u.taskType) LIKE :search" +
                    " OR LOWER(COALESCE(u.authorName, '')) LIKE :search)",
            )
            bindings["search"] = "%" + search + "%"
        }
        appendScope(jpql, actor, bindings)
        jpql.append(" ORDER BY u.createdAt ASC, u.id ASC")
        val query = em.createQuery(jpql.toString(), ContentUnitEntity::class.java)
        bindings.forEach(query::setParameter)
        query.maxResults = MAX_MERGE_ROWS
        val results = query.resultList
        return if (grade == null) results else results.filter { gradeMatches(it.gradeLevel, grade) }
    }

    private fun allowedMaterial(
        actor: UserEntity,
        post: LearningPostEntity,
        subject: String?,
        grade: String?,
        taskType: String?,
        search: String?,
    ): Boolean {
        if (post.teacherId == null) return false
        if (post.visibility != MaterialVisibility.GLOBAL) return false
        if (taskType != null && taskType != CONTENT_TYPE_MATERIAL) return false
        if (subject != null && !post.subject.equals(subject, ignoreCase = true)) return false
        if (grade != null && !gradeMatches(post.gradeLevel, grade)) return false
        if (search != null) {
            val haystack = listOf(post.title, post.subject, post.gradeLevel.orEmpty(), "MATERIAL").joinToString(" ").lowercase()
            if (!haystack.contains(search)) return false
        }
        if (actor.role == Role.ADMIN) return true
        if (post.scope == LearningScope.GLOBAL) return true
        if (post.schoolId != null && actor.schoolId == post.schoolId) return true
        if (post.createdBy == actor.id) return true
        return delegationService.activeFor(actor).any {
            delegationService.appliesTo(it, post.scope.name, post.schoolId, post.subject, post.gradeLevel)
        }
    }

    private fun allowedExam(
        actor: UserEntity,
        exam: ExamEntity,
        subject: String?,
        grade: String?,
        taskType: String?,
        search: String?,
    ): Boolean {
        if (taskType != null && taskType != CONTENT_TYPE_EXAM) return false
        if (subject != null && !exam.subject.equals(subject, ignoreCase = true)) return false
        val examGrade = exam.gradeLevel?.let { "Grade " + it } ?: ""
        if (grade != null && !gradeMatches(examGrade, grade)) return false
        if (search != null) {
            val haystack = listOf(exam.title, exam.subject, examGrade, "EXAM").joinToString(" ").lowercase()
            if (!haystack.contains(search)) return false
        }
        if (actor.role == Role.ADMIN) return true
        if (exam.scope == ExamScope.GLOBAL) return true
        if (exam.schoolId != null && actor.schoolId == exam.schoolId) return true
        if (exam.createdBy == actor.id) return true
        return delegationService.activeFor(actor).any {
            delegationService.appliesTo(it, exam.scope.name, exam.schoolId, exam.subject, examGrade)
        }
    }

    private fun gradeMatches(raw: String?, wanted: String): Boolean {
        if (raw.isNullOrBlank()) return false
        val rawDigits = Regex("\\d+").find(raw)?.value
        val wantedDigits = Regex("\\d+").find(wanted)?.value
        return if (rawDigits != null && wantedDigits != null) rawDigits == wantedDigits
        else raw.equals(wanted, ignoreCase = true)
    }

    @Transactional(readOnly = true)
    fun item(actor: UserEntity, contentType: String, contentId: UUID, contentVersion: Int): ReviewItemPayload {
        return when (val normalized = normalizeType(contentType)) {
            CONTENT_TYPE_UNIT -> unitItem(actor, contentId, contentVersion)
            CONTENT_TYPE_MATERIAL -> materialItem(actor, contentId, contentVersion)
            CONTENT_TYPE_EXAM -> examItem(actor, contentId, contentVersion)
            else -> throw invalidArgument("unsupported content type: " + contentType)
        }
    }

    private fun unitItem(actor: UserEntity, contentId: UUID, contentVersion: Int): ReviewItemPayload {
        val normalized = CONTENT_TYPE_UNIT
        val unit = units.findById(contentId).orElseThrow { notFound("content unit not found") }
        if (!canReview(actor, unit)) throw notFound("content unit not found")
        val stepRows = steps.findAllByUnitIdOrderByOrderIndexAsc(unit.id)
        val stepIndex = stepRows.mapIndexed { index, step -> step.id to index }.toMap()
        val questionRows = questions.findAllByUnitIdOrderByOrderIndexAsc(unit.id)
        return ReviewItemPayload(
            contentType = normalized,
            contentId = unit.id.toString(),
            contentVersion = contentVersion,
            title = unit.title,
            subject = unit.subject,
            grade = unit.gradeLevel,
            conceptId = unit.conceptId?.toString(),
            taskType = unit.taskType,
            provenance = unit.provenance,
            reviewState = unit.reviewState,
            status = unit.status,
            language = unit.language,
            generated = unit.provenance == PROVENANCE_GENERATED,
            validation = validation.validate(normalized, contentId).toPayload(),
            reviews = reviews.listDecisions(normalized, contentId, contentVersion).map { it.toPayload() },
            outcome = reviews.outcome(normalized, contentId, contentVersion)?.toPayload(),
            createdAt = unit.createdAt.toEpochMilli(),
            updatedAt = unit.updatedAt.toEpochMilli(),
            body = unit.body,
            steps = stepRows.mapIndexed { index, step ->
                ReviewStepPayload(
                    orderIndex = index,
                    title = step.title,
                    body = step.body,
                    figureUrl = step.figureUrl,
                    figureSvg = step.figureSvg,
                    figureSpec = step.figureSpec,
                )
            },
            questions = questionRows.mapIndexed { index, question ->
                ReviewQuestionPayload(
                    orderIndex = index,
                    type = question.qType,
                    text = question.text,
                    options = parseStringList(question.options),
                    correctAnswer = question.correctAnswer,
                    explanation = question.explanation,
                    points = question.points,
                    difficulty = question.difficulty,
                    matchingPairs = question.matchingPairs,
                    stepIndex = question.stepId?.let { stepIndex[it] },
                    figureSvg = question.figureSvg,
                )
            },
            authorName = unit.authorName,
            sourceUrls = parseStringList(unit.sourceUrls),
            license = unit.license,
            model = unit.model,
            confidence = unit.confidence,
            answerKeyAgreement = unit.answerKeyAgreement,
            critiqueScore = unit.critiqueScore,
            critiqueFindings = parseStringList(unit.critiqueFindings),
        )
    }

    private fun materialItem(actor: UserEntity, contentId: UUID, contentVersion: Int): ReviewItemPayload {
        val post = posts.findById(contentId).orElseThrow { notFound("material not found") }
        if (!canReview(actor, post)) throw notFound("material not found")
        val blocks = postContents.findAllByPostIdOrderByOrderIndexAsc(post.id)
        val author = users.findById(post.createdBy).orElse(null)?.name
        return ReviewItemPayload(
            contentType = CONTENT_TYPE_MATERIAL,
            contentId = post.id.toString(),
            contentVersion = contentVersion,
            title = post.title,
            subject = post.customSubjectName?.takeIf { it.isNotBlank() } ?: post.subject,
            grade = post.gradeLevel.orEmpty(),
            conceptId = null,
            taskType = CONTENT_TYPE_MATERIAL,
            provenance = "UPLOADED",
            reviewState = post.reviewState,
            status = post.status,
            language = "en",
            generated = false,
            validation = manualValidation(),
            reviews = reviews.listDecisions(CONTENT_TYPE_MATERIAL, contentId, contentVersion).map { it.toPayload() },
            outcome = reviews.outcome(CONTENT_TYPE_MATERIAL, contentId, contentVersion)?.toPayload(),
            createdAt = post.createdAt.toEpochMilli(),
            updatedAt = post.updatedAt.toEpochMilli(),
            body = post.description,
            steps = blocks.mapIndexed { index, block ->
                val rawContent = block.content.orEmpty()
                val isSvg = rawContent.trimStart().startsWith("<svg")
                val isDiagram = block.contentType.name.equals("DIAGRAM", ignoreCase = true)
                ReviewStepPayload(
                    orderIndex = index,
                    title = block.title ?: block.contentTypeLabel ?: block.contentType.name,
                    body = if (isSvg) null else block.content,
                    figureSvg = if (isSvg) block.content else null,
                    figureUrl = if (isDiagram && !isSvg) block.content else null,
                    blockType = block.contentType.name,
                    metadata = block.metadata,
                )
            },
            questions = emptyList(),
            authorName = author,
            sourceUrls = emptyList(),
            license = null,
            model = null,
            confidence = null,
            answerKeyAgreement = null,
            critiqueScore = null,
            critiqueFindings = emptyList(),
        )
    }

    private fun examItem(actor: UserEntity, contentId: UUID, contentVersion: Int): ReviewItemPayload {
        val exam = exams.findById(contentId).orElseThrow { notFound("exam not found") }
        if (!canReview(actor, exam)) throw notFound("exam not found")
        val author = users.findById(exam.createdBy).orElse(null)?.name
        val rows = examQuestions.findAllByExamIdOrderByOrderIndexAsc(exam.id)
        return ReviewItemPayload(
            contentType = CONTENT_TYPE_EXAM,
            contentId = exam.id.toString(),
            contentVersion = contentVersion,
            title = exam.title,
            subject = exam.subject,
            grade = exam.gradeLevel?.let { "Grade " + it } ?: "",
            conceptId = null,
            taskType = CONTENT_TYPE_EXAM,
            provenance = "UPLOADED",
            reviewState = exam.reviewState,
            status = exam.status.name,
            language = "en",
            generated = false,
            validation = manualValidation(),
            reviews = reviews.listDecisions(CONTENT_TYPE_EXAM, contentId, contentVersion).map { it.toPayload() },
            outcome = reviews.outcome(CONTENT_TYPE_EXAM, contentId, contentVersion)?.toPayload(),
            createdAt = exam.createdAt.toEpochMilli(),
            updatedAt = exam.updatedAt.toEpochMilli(),
            body = null,
            steps = emptyList(),
            questions = rows.mapIndexed { index, question ->
                ReviewQuestionPayload(
                    orderIndex = index,
                    type = question.qType.name,
                    text = question.text,
                    options = parseStringList(question.options),
                    correctAnswer = question.correctAnswer,
                    explanation = question.explanation,
                    points = question.points,
                    difficulty = question.difficulty,
                    matchingPairs = question.matchingPairs,
                    stepIndex = null,
                    figureSvg = question.figureSvg,
                )
            },
            authorName = author,
            sourceUrls = emptyList(),
            license = null,
            model = null,
            confidence = null,
            answerKeyAgreement = null,
            critiqueScore = null,
            critiqueFindings = emptyList(),
        )
    }

    private fun manualValidation(): ValidationReportPayload = ValidationReportPayload(
        score = 1.0,
        blockers = false,
        findings = listOf(
            ValidationFindingPayload(
                severity = "INFO",
                code = "MANUAL_REVIEW",
                message = "This shared content type has no automated validator; a human decision is authoritative.",
            ),
        ),
    )

    private fun parseStringList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            mapper.readValue(raw, Array<String>::class.java).toList()
        }.getOrElse { emptyList() }
    }

    @Transactional(readOnly = true)
    fun decisions(actor: UserEntity, contentType: String, contentId: UUID, contentVersion: Int): List<ContentReviewPayload> {
        val normalized = normalizeType(contentType)
        if (!canReviewTarget(actor, normalized, contentId)) throw notFound("review item not found")
        return reviews.listDecisions(normalized, contentId, contentVersion).map { it.toPayload() }
    }

    @Transactional
    fun decide(
        actor: UserEntity,
        contentType: String,
        contentId: UUID,
        request: ReviewDecisionRequest,
    ): ModerationOutcomePayload {
        val normalized = normalizeType(contentType)
        val updatedAt = reviewTargetUpdatedAt(normalized, contentId) ?: throw notFound("review item not found")
        if (!canReviewTarget(actor, normalized, contentId)) throw notFound("review item not found")
        val expected = request.expectedUpdatedAt
        if (expected != null && expected != updatedAt) {
            throw conflict("This content changed after you opened it. Refresh the queue and review the current version.")
        }
        val outcome = reviews.recordDecision(
            actor = actor,
            contentType = normalized,
            contentId = contentId,
            contentVersion = request.contentVersion ?: DEFAULT_VERSION,
            decision = request.decision,
            reasonTags = request.reasonTags,
            comment = request.comment,
        )
        return outcome.toPayload()
    }

    /**
     * Replays the unit's original generation request, folding the reviewer's
     * instructions into the notes. The old review rows are removed because they
     * describe content that is about to be replaced; keeping them would let a
     * stale approval publish the new version without a fresh decision.
     */
    @Transactional
    fun regenerate(
        actor: UserEntity,
        contentType: String,
        contentId: UUID,
        reason: String?,
        rating: Int?,
        reasonTags: List<String>,
        instructions: String?,
    ): ReviewRegeneratePayload {
        val normalized = requireUnit(contentType)
        val unit = units.findById(contentId).orElseThrow { notFound("content unit not found") }
        if (!canReview(actor, unit)) throw notFound("content unit not found")
        if (unit.reviewState == STATE_REVIEWED) {
            throw conflict("Published content cannot be regenerated in place")
        }
        val cleanReason = reason?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw invalidArgument("A reason is required for regeneration")
        if (cleanReason.length < 10) {
            throw invalidArgument("The regeneration reason must be at least 10 characters")
        }
        if (rating != null && rating !in MIN_SCORE..MAX_SCORE) {
            throw invalidArgument("rating must be between 1 and 5")
        }
        val job = generationJobs.findAllByGenerationKeyOrderByCreatedAtAsc(unit.generationKey).lastOrNull()
            ?: throw conflict("This unit has no generation job to replay")
        val base = jobService.decode(job)
            ?: throw conflict("The original generation request is no longer readable")

        val stepRows = steps.findAllByUnitIdOrderByOrderIndexAsc(unit.id)
        val questionRows = questions.findAllByUnitIdOrderByOrderIndexAsc(unit.id)
        val revisionContext = revisionSnapshot(unit, stepRows, questionRows)

        val ratingLine = rating?.let { "Reviewer rating: " + it + "/5" }
        val tagLine = reasonTags.map { it.trim() }.filter { it.isNotEmpty() }
            .takeIf { it.isNotEmpty() }?.joinToString(", ") { "[" + it + "]" }
            ?.let { "Reason tags: " + it }
        val instructionLine = instructions?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { "Additional guidance: " + it.take(MAX_INSTRUCTION_CHARS) }
        val lastRejection = reviewRows.findAllByContentTypeAndContentIdOrderByCreatedAtDesc(normalized, contentId)
            .firstOrNull { it.decision == "REJECT" }
        val rejectionReason = lastRejection?.let { row ->
            val tags = row.reasonTags?.let { raw ->
                runCatching { mapper.readValue(raw, Array<String>::class.java).toList() }.getOrNull()
            }.orEmpty()
            listOfNotNull(
                tags.takeIf { it.isNotEmpty() }?.joinToString(", ") { "[" + it + "]" },
                row.comment?.trim()?.takeIf { it.isNotEmpty() },
            ).joinToString(" ").takeIf { it.isNotBlank() }
        }?.let { "Previous rejection reason: " + it.take(MAX_INSTRUCTION_CHARS) }
        val notes = listOfNotNull(
            base.notes?.trim()?.takeIf { it.isNotEmpty() },
            "Reviewer requested regeneration.",
            "Reason: " + cleanReason.take(MAX_INSTRUCTION_CHARS),
            ratingLine,
            tagLine,
            instructionLine,
            rejectionReason,
        ).joinToString("\n").takeIf { it.isNotEmpty() }
        reviewRows.deleteAllByContentTypeAndContentId(normalized, contentId)
        outcomes.deleteAllByContentTypeAndContentId(normalized, contentId)
        val queued = jobService.enqueue(
            request = base.copy(notes = notes, revisionContext = revisionContext),
            source = job.source,
            schoolId = job.schoolId ?: actor.schoolId,
            requestedBy = actor.id,
            batchId = job.batchId,
            forceRegenerate = true,
        )
        if (rating != null) {
            val feedbackRow = feedback.findByReviewerIdAndContentTypeAndContentId(actor.id, normalized, contentId)
                ?: ContentFeedbackEntity().apply {
                    reviewerId = actor.id
                    this.contentType = normalized
                    this.contentId = contentId
                }
            feedbackRow.score = rating
            feedbackRow.tags = reasonTags.takeIf { it.isNotEmpty() }?.let { mapper.writeValueAsString(it) }
            feedbackRow.comment = cleanReason
            feedback.saveAndFlush(feedbackRow)
        }
        return ReviewRegeneratePayload(
            jobId = queued.id.toString(),
            generationKey = queued.generationKey,
            status = queued.status,
            message = "Regeneration queued. The item stays here until the new version is generated and reviewed.",
        )
    }

    /**
     * A bounded plain-text snapshot of the version the reviewer wants corrected.
     * The model needs to see the actual body/steps/questions, not only the original
     * request, when the complaint is about correctness or clarity.
     */
    private fun revisionSnapshot(
        unit: ContentUnitEntity,
        steps: List<com.afrithecus.brainbox.api.content.entity.ContentUnitStepEntity>,
        questions: List<com.afrithecus.brainbox.api.content.entity.ContentUnitQuestionEntity>,
    ): String = buildString {
        appendLine("Title: " + (unit.title ?: ""))
        appendLine("Task: " + unit.taskType + " | Subject: " + unit.subject + " | Grade: " + unit.gradeLevel)
        unit.body?.takeIf { it.isNotBlank() }?.let { appendLine("Body:"); appendLine(it) }
        steps.forEachIndexed { index, step ->
            appendLine("Step " + (index + 1) + (step.title?.let { ": " + it } ?: ":"))
            step.body?.takeIf { it.isNotBlank() }?.let { appendLine(it) }
        }
        questions.forEachIndexed { index, question ->
            appendLine("Question " + (index + 1) + " (" + question.qType + "): " + question.text)
            question.options?.takeIf { it.isNotBlank() }?.let { appendLine("Options: " + it) }
            question.correctAnswer?.takeIf { it.isNotBlank() }?.let { appendLine("Stored answer: " + it) }
            question.explanation?.takeIf { it.isNotBlank() }?.let { appendLine("Explanation: " + it) }
        }
    }.toString().take(MAX_REVISION_SNAPSHOT)

    @Transactional
    fun delete(actor: UserEntity, contentType: String, contentId: UUID) {
        val normalized = normalizeType(contentType)
        if (!canReviewTarget(actor, normalized, contentId)) throw notFound("review item not found")
        deleteContent(normalized, contentId)
    }

    /** Used by the rejected-content retention sweep; authorization already happened. */
    @Transactional
    fun deleteAsSystem(contentType: String, contentId: UUID) {
        deleteContent(normalizeType(contentType), contentId)
    }

    private fun deleteContent(normalized: String, contentId: UUID) {
        when (normalized) {
            CONTENT_TYPE_UNIT -> {
                val unit = units.findById(contentId).orElse(null) ?: return
                // A unit may project as a post, a readable file, a practice exam or
                // more than one of those across re-projections; clean every shape.
                deletePostTree(contentId)
                deleteReadable(contentId)
                deleteExamTree(contentId)
                val stepRows = steps.findAllByUnitIdOrderByOrderIndexAsc(contentId)
                if (stepRows.isNotEmpty()) steps.deleteAll(stepRows)
                val questionRows = questions.findAllByUnitIdOrderByOrderIndexAsc(contentId)
                if (questionRows.isNotEmpty()) questions.deleteAll(questionRows)
                units.delete(unit)
            }
            CONTENT_TYPE_MATERIAL -> deletePostTree(contentId)
            CONTENT_TYPE_EXAM -> deleteExamTree(contentId)
            else -> throw invalidArgument("unsupported content type: " + normalized)
        }
        reviewRows.deleteAllByContentTypeAndContentId(normalized, contentId)
        outcomes.deleteAllByContentTypeAndContentId(normalized, contentId)
        feedback.deleteAllByContentTypeAndContentId(normalized, contentId)
    }

    private fun deletePostTree(postId: UUID) {
        val post = posts.findById(postId).orElse(null) ?: return
        val blocks = postContents.findAllByPostIdOrderByOrderIndexAsc(postId)
        val blockIds = blocks.map { it.id }
        if (blockIds.isNotEmpty()) {
            val versions = materialVersions.findAllByMaterialIdIn(blockIds)
            if (versions.isNotEmpty()) materialVersions.deleteAll(versions)
            val series = seriesItems.findAllByMaterialIdIn(blockIds)
            if (series.isNotEmpty()) seriesItems.deleteAll(series)
            val prerequisiteRows = (
                prerequisites.findAllByMaterialIdIn(blockIds) +
                    prerequisites.findAllByPrerequisiteMaterialIdIn(blockIds)
                ).distinctBy { it.id }
            if (prerequisiteRows.isNotEmpty()) prerequisites.deleteAll(prerequisiteRows)
            val grants = shareGrants.findAllByMaterialIdIn(blockIds.map(UUID::toString))
            if (grants.isNotEmpty()) shareGrants.deleteAll(grants)
        }
        val views = learningViews.findAllByPostId(postId)
        if (views.isNotEmpty()) learningViews.deleteAll(views)
        val progress = learningProgress.findAllByPostId(postId)
        if (progress.isNotEmpty()) learningProgress.deleteAll(progress)
        val sessions = learningSessions.findAllByPostId(postId)
        if (sessions.isNotEmpty()) learningSessions.deleteAll(sessions)
        if (blocks.isNotEmpty()) postContents.deleteAll(blocks)
        posts.delete(post)
    }

    private fun deleteReadable(fileId: UUID) {
        val file = readables.findById(fileId).orElse(null) ?: return
        val progress = readingProgress.findAllByFileId(fileId)
        if (progress.isNotEmpty()) readingProgress.deleteAll(progress)
        val sessions = readingSessions.findAllByFileId(fileId)
        if (sessions.isNotEmpty()) readingSessions.deleteAll(sessions)
        readables.delete(file)
    }

    private fun deleteExamTree(examId: UUID) {
        val exam = exams.findById(examId).orElse(null) ?: return
        val rows = examQuestions.findAllByExamIdOrderByOrderIndexAsc(examId)
        if (rows.isNotEmpty()) examQuestions.deleteAll(rows)
        exams.delete(exam)
    }

    @Transactional
    fun submitFeedback(actor: UserEntity, request: SubmitFeedbackRequest): ContentFeedbackPayload {
        if (request.score !in MIN_SCORE..MAX_SCORE) {
            throw invalidArgument("feedback score must be between " + MIN_SCORE + " and " + MAX_SCORE)
        }
        val type = request.contentType.trim().uppercase()
        if (type.isEmpty()) throw invalidArgument("content type must not be blank")
        val contentId = parseContentId(request.contentId)

        val entity = feedback.findByReviewerIdAndContentTypeAndContentId(actor.id, type, contentId)
            ?: ContentFeedbackEntity().apply {
                reviewerId = actor.id
                contentType = type
                this.contentId = contentId
            }
        entity.score = request.score
        entity.tags = request.tags.takeIf { it.isNotEmpty() }?.let { mapper.writeValueAsString(it) }
        entity.comment = request.comment
        entity.promptVersion = request.promptVersionId
        entity.provider = request.provider
        entity.model = request.model
        return feedback.saveAndFlush(entity).toPayload()
    }

    @Transactional(readOnly = true)
    fun listFeedback(actor: UserEntity, contentType: String, contentId: UUID): ContentFeedbackPayload? =
        feedback.findByReviewerIdAndContentTypeAndContentId(
            actor.id, contentType.trim().uppercase(), contentId
        )?.toPayload()

    // --------------------------------------------------------------- helpers

    private fun normalizeType(contentType: String): String {
        val normalized = contentType.trim().uppercase()
        if (normalized !in setOf(CONTENT_TYPE_UNIT, CONTENT_TYPE_MATERIAL, CONTENT_TYPE_EXAM)) {
            throw invalidArgument("unsupported content type: " + contentType)
        }
        return normalized
    }

    private fun requireUnit(contentType: String): String {
        val normalized = normalizeType(contentType)
        if (normalized != CONTENT_TYPE_UNIT) throw invalidArgument("unsupported content type: " + contentType)
        return normalized
    }

    private fun reviewTargetUpdatedAt(type: String, contentId: UUID): Long? = when (type) {
        CONTENT_TYPE_UNIT -> units.findById(contentId).orElse(null)?.updatedAt?.toEpochMilli()
        CONTENT_TYPE_MATERIAL -> posts.findById(contentId).orElse(null)?.updatedAt?.toEpochMilli()
        CONTENT_TYPE_EXAM -> exams.findById(contentId).orElse(null)?.updatedAt?.toEpochMilli()
        else -> null
    }

    private fun canReviewTarget(actor: UserEntity, type: String, contentId: UUID): Boolean = when (type) {
        CONTENT_TYPE_UNIT -> units.findById(contentId).orElse(null)?.let { canReview(actor, it) } ?: false
        CONTENT_TYPE_MATERIAL -> posts.findById(contentId).orElse(null)?.let { canReview(actor, it) } ?: false
        CONTENT_TYPE_EXAM -> exams.findById(contentId).orElse(null)?.let { canReview(actor, it) } ?: false
        else -> false
    }

    private fun canReview(actor: UserEntity, unit: ContentUnitEntity): Boolean {
        if (actor.role == Role.ADMIN) return true
        if (unit.scope == com.afrithecus.brainbox.api.learning.model.LearningScope.GLOBAL) return true
        if (unit.schoolId != null && actor.schoolId == unit.schoolId) return true
        if (generationJobs.findAllByGenerationKeyOrderByCreatedAtAsc(unit.generationKey)
                .any { it.requestedBy == actor.id }
        ) return true
        return delegationService.matching(actor, unit).isNotEmpty()
    }

    private fun canReview(actor: UserEntity, post: LearningPostEntity): Boolean {
        if (post.teacherId == null) return false
        if (post.visibility != MaterialVisibility.GLOBAL) return false
        if (actor.role == Role.ADMIN) return true
        if (post.scope == LearningScope.GLOBAL) return true
        if (post.schoolId != null && actor.schoolId == post.schoolId) return true
        if (post.createdBy == actor.id) return true
        return delegationService.activeFor(actor).any {
            delegationService.appliesTo(it, post.scope.name, post.schoolId, post.subject, post.gradeLevel)
        }
    }

    private fun canReview(actor: UserEntity, exam: ExamEntity): Boolean {
        if (actor.role == Role.ADMIN) return true
        if (exam.scope == ExamScope.GLOBAL) return true
        if (exam.schoolId != null && actor.schoolId == exam.schoolId) return true
        if (exam.createdBy == actor.id) return true
        val grade = exam.gradeLevel?.let { "Grade " + it } ?: ""
        return delegationService.activeFor(actor).any {
            delegationService.appliesTo(it, exam.scope.name, exam.schoolId, exam.subject, grade)
        }
    }

    /**
     * A compound cursor is `<epochMillis>:<contentId>`. Rows created in the same
     * millisecond are ordered by UUID, so no row is skipped or repeated. A cursor
     * with only the timestamp is still accepted for older clients.
     */
    private fun parseCursor(cursor: String): ReviewCursor {
        val raw = cursor.trim()
        val parts = raw.split(":")
        if (parts.size == 2) {
            val millis = parts[0].toLongOrNull()
                ?: throw invalidArgument("cursor must be <epochMillis>:<contentId>")
            val id = runCatching { UUID.fromString(parts[1]) }.getOrElse {
                throw invalidArgument("cursor contentId is not a UUID")
            }
            return ReviewCursor(Instant.ofEpochMilli(millis), id)
        }
        val millis = raw.toLongOrNull()
            ?: throw invalidArgument("cursor must be <epochMillis>:<contentId>")
        return ReviewCursor(Instant.ofEpochMilli(millis), null)
    }

    private fun parseContentId(raw: String): UUID =
        runCatching { UUID.fromString(raw.trim()) }.getOrElse {
            throw invalidArgument("contentId is not a UUID: " + raw)
        }

    private fun LearningPostEntity.toQueueItem() = ReviewQueueItem(
        contentType = CONTENT_TYPE_MATERIAL,
        contentId = id.toString(),
        title = title,
        subject = customSubjectName?.takeIf { it.isNotBlank() } ?: subject,
        grade = gradeLevel.orEmpty(),
        conceptId = null,
        taskType = CONTENT_TYPE_MATERIAL,
        scope = scope.name,
        schoolId = schoolId?.toString(),
        authorName = users.findById(createdBy).orElse(null)?.name,
        reviewState = reviewState,
        generated = false,
        createdAt = createdAt.toEpochMilli(),
    )

    private fun ExamEntity.toQueueItem() = ReviewQueueItem(
        contentType = CONTENT_TYPE_EXAM,
        contentId = id.toString(),
        title = title,
        subject = subject,
        grade = gradeLevel?.let { "Grade " + it } ?: "",
        conceptId = null,
        taskType = CONTENT_TYPE_EXAM,
        scope = scope.name,
        schoolId = schoolId?.toString(),
        authorName = users.findById(createdBy).orElse(null)?.name,
        reviewState = reviewState,
        generated = false,
        createdAt = createdAt.toEpochMilli(),
    )

    private fun ContentUnitEntity.toQueueItem() = ReviewQueueItem(
        contentType = ContentValidationService.CONTENT_TYPE_UNIT,
        contentId = id.toString(),
        title = title,
        subject = subject,
        grade = gradeLevel,
        conceptId = conceptId?.toString(),
        taskType = taskType,
        scope = scope.name,
        schoolId = schoolId?.toString(),
        authorName = authorName,
        reviewState = reviewState,
        generated = provenance == PROVENANCE_GENERATED,
        createdAt = createdAt.toEpochMilli(),
    )

    private data class ReviewCursor(val createdAt: Instant, val id: UUID?)

    private fun ValidationReport.toPayload() = ValidationReportPayload(
        score = score,
        blockers = blockers,
        findings = findings.map {
            ValidationFindingPayload(severity = it.severity.name, code = it.code, message = it.message)
        },
    )

    private fun ContentReviewEntity.toPayload() = ContentReviewPayload(
        reviewerId = reviewerId.toString(),
        decision = decision,
        reasonTags = reasonTags?.let { raw ->
            runCatching { mapper.readValue(raw, Array<String>::class.java).toList() }.getOrNull()
        }.orEmpty(),
        comment = comment,
        weight = weight,
        createdAt = createdAt.toEpochMilli(),
    )

    private fun ModerationOutcomeEntity.toPayload() = ModerationOutcomePayload(
        state = state,
        approvals = approvals,
        rejections = rejections,
        weightedApprovals = weightedApprovals,
        quorumRequired = quorumRequired,
        decidedAt = decidedAt?.toEpochMilli(),
        autoApproved = autoApproved,
        confidenceScore = confidenceScore,
    )

    private fun ContentFeedbackEntity.toPayload() = ContentFeedbackPayload(
        id = id.toString(),
        contentType = contentType,
        contentId = contentId.toString(),
        score = score,
        tags = tags?.let { raw ->
            runCatching { mapper.readValue(raw, Array<String>::class.java).toList() }.getOrNull()
        }.orEmpty(),
        comment = comment,
        promptVersionId = promptVersion,
        provider = provider,
        model = model,
        updatedAt = updatedAt.toEpochMilli(),
    )

    private companion object {
        const val DEFAULT_VERSION = 1
        const val CONTENT_TYPE_UNIT = "UNIT"
        const val CONTENT_TYPE_MATERIAL = "MATERIAL"
        const val CONTENT_TYPE_EXAM = "EXAM"
        const val STATE_UNREVIEWED = "UNREVIEWED"
        const val STATE_REVIEWED = "REVIEWED"
        const val STATE_REJECTED = "REJECTED"
        const val MAX_MERGE_ROWS = 5000
        const val PROVENANCE_GENERATED = "GENERATED"
        const val MAX_INSTRUCTION_CHARS = 1200
        const val MAX_REVISION_SNAPSHOT = 12_000
        const val MAX_LIMIT = 100
        const val MIN_SCORE = 1
        const val MAX_SCORE = 5
        const val SORT_RECENT = "recent"
        const val SORT_THIS_MONTH = "this_month"
        const val SORT_EARLIER = "earlier"
        const val SORT_OLD = "old"
    }
}
