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
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import jakarta.persistence.EntityManager
import jakarta.persistence.Tuple
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.Instant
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
    ): ReviewQueuePayload {
        val capped = limit.coerceIn(1, MAX_LIMIT)
        val after = cursor?.trim()?.takeIf { it.isNotEmpty() }?.let(::parseCursor)
        val wantedState = state?.trim()?.takeIf { it.isNotEmpty() }?.uppercase()
        val wantedSubject = subject?.trim()?.takeIf { it.isNotEmpty() }
        val wantedGrade = grade?.trim()?.takeIf { it.isNotEmpty() }
        val wantedTaskType = taskType?.trim()?.takeIf { it.isNotEmpty() }?.uppercase()
        val wantedSearch = search?.trim()?.takeIf { it.isNotEmpty() }?.lowercase()
        // Build the optional predicates dynamically. A JPQL `(:subject IS NULL OR ...)`
        // reaches Postgres as an untyped null and fails with
        // `function lower(bytea) does not exist`; omitting the clause keeps the
        // parameter typed only when it is actually bound.
        val jpql = StringBuilder("SELECT u FROM ContentUnitEntity u WHERE 1=1")
        val bindings = linkedMapOf<String, Any>()
        if (wantedState != null) {
            jpql.append(" AND u.reviewState = :reviewState")
            bindings["reviewState"] = wantedState
        }
        if (wantedSubject != null) {
            jpql.append(" AND LOWER(u.subject) = LOWER(:subject)")
            bindings["subject"] = wantedSubject
        }
        if (wantedGrade != null) {
            jpql.append(" AND u.gradeLevel = :grade")
            bindings["grade"] = wantedGrade
        }
        if (wantedTaskType != null) {
            jpql.append(" AND UPPER(u.taskType) = :taskType")
            bindings["taskType"] = wantedTaskType
        }
        if (wantedSearch != null) {
            jpql.append(
                " AND (LOWER(COALESCE(u.title, '')) LIKE :search" +
                    " OR LOWER(u.subject) LIKE :search" +
                    " OR LOWER(u.taskType) LIKE :search" +
                    " OR LOWER(COALESCE(u.authorName, '')) LIKE :search)",
            )
            bindings["search"] = "%" + wantedSearch + "%"
        }
        if (after != null) {
            if (after.id != null) {
                jpql.append(" AND (u.createdAt > :after OR (u.createdAt = :after AND u.id > :afterId))")
                bindings["afterId"] = after.id
            } else {
                jpql.append(" AND u.createdAt > :after")
            }
            bindings["after"] = after.createdAt
        }
        appendScope(jpql, actor, bindings)
        jpql.append(" ORDER BY u.createdAt ASC, u.id ASC")
        val query = em.createQuery(jpql.toString(), ContentUnitEntity::class.java)
        bindings.forEach(query::setParameter)
        query.maxResults = capped + 1
        val rows = query.resultList
        val hasMore = rows.size > capped
        val items = rows.take(capped).map { it.toQueueItem() }
        return ReviewQueuePayload(
            items = items,
            nextCursor = if (hasMore) items.lastOrNull()?.let { it.createdAt.toString() + ":" + it.contentId } else null,
            facets = facets(actor, wantedState),
        )
    }

    /**
     * Values the current reviewer can filter by, independent of the current page.
     * It deliberately ignores subject/grade/task/search so selecting one filter does
     * not hide the other choices.
     */
    private fun facets(actor: UserEntity, state: String?): ReviewQueueFacets {
        val jpql = StringBuilder(
            "SELECT DISTINCT u.subject AS subject, u.gradeLevel AS gradeLevel, u.taskType AS taskType " +
                "FROM ContentUnitEntity u WHERE 1=1",
        )
        val bindings = linkedMapOf<String, Any>()
        if (state != null) {
            jpql.append(" AND u.reviewState = :reviewState")
            bindings["reviewState"] = state
        }
        appendScope(jpql, actor, bindings)
        val query = em.createQuery(jpql.toString(), Tuple::class.java)
        bindings.forEach(query::setParameter)
        val subjects = sortedSetOf<String>()
        val grades = sortedSetOf<String>()
        val taskTypes = sortedSetOf<String>()
        for (row in query.resultList) {
            subjects += row.get("subject", String::class.java) ?: continue
            grades += row.get("gradeLevel", String::class.java) ?: continue
            taskTypes += row.get("taskType", String::class.java) ?: continue
        }
        return ReviewQueueFacets(subjects.toList(), grades.toList(), taskTypes.toList())
    }

    /**
     * Appends the reviewer's visible scope: platform-global units, their own
     * school's units, units they generated, and any explicit active delegation.
     * A delegated non-global scope is why a teacher can see another school's row.
     */
    private fun appendScope(jpql: StringBuilder, actor: UserEntity, bindings: MutableMap<String, Any>) {
        if (actor.role == Role.ADMIN) return
        jpql.append(" AND (u.scope = :globalScope")
        bindings["globalScope"] = com.afrithecus.brainbox.api.learning.model.LearningScope.GLOBAL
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
            appendDelegationNarrowing(jpql, bindings, delegation, index)
            jpql.append(")")
            index++
        }
        jpql.append(")")
    }

    private fun appendDelegationNarrowing(
        jpql: StringBuilder,
        bindings: MutableMap<String, Any>,
        delegation: ContentReviewDelegationEntity,
        index: Int,
    ) {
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
    }

    @Transactional(readOnly = true)
    fun item(actor: UserEntity, contentType: String, contentId: UUID, contentVersion: Int): ReviewItemPayload {
        val normalized = requireUnit(contentType)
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

    private fun parseStringList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            mapper.readValue(raw, Array<String>::class.java).toList()
        }.getOrElse { emptyList() }
    }

    @Transactional(readOnly = true)
    fun decisions(actor: UserEntity, contentType: String, contentId: UUID, contentVersion: Int): List<ContentReviewPayload> {
        val normalized = requireUnit(contentType)
        val unit = units.findById(contentId).orElseThrow { notFound("content unit not found") }
        if (!canReview(actor, unit)) throw notFound("content unit not found")
        return reviews.listDecisions(normalized, contentId, contentVersion).map { it.toPayload() }
    }

    @Transactional
    fun decide(
        actor: UserEntity,
        contentType: String,
        contentId: UUID,
        request: ReviewDecisionRequest,
    ): ModerationOutcomePayload {
        val normalized = requireUnit(contentType)
        val unit = units.findById(contentId).orElseThrow { notFound("content unit not found") }
        if (!canReview(actor, unit)) throw notFound("content unit not found")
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
        instructions: String?,
    ): ReviewRegeneratePayload {
        val normalized = requireUnit(contentType)
        val unit = units.findById(contentId).orElseThrow { notFound("content unit not found") }
        if (!canReview(actor, unit)) throw notFound("content unit not found")
        if (unit.reviewState == STATE_REVIEWED) {
            throw conflict("Published content cannot be regenerated in place")
        }
        val job = generationJobs.findAllByGenerationKeyOrderByCreatedAtAsc(unit.generationKey).lastOrNull()
            ?: throw conflict("This unit has no generation job to replay")
        val base = jobService.decode(job)
            ?: throw conflict("The original generation request is no longer readable")
        val reviewerNote = instructions?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { "Reviewer requested regeneration: " + it.take(MAX_INSTRUCTION_CHARS) }
        val notes = listOfNotNull(base.notes?.trim()?.takeIf { it.isNotEmpty() }, reviewerNote)
            .joinToString("\n")
            .takeIf { it.isNotEmpty() }
        reviewRows.deleteAllByContentTypeAndContentId(normalized, contentId)
        outcomes.deleteAllByContentTypeAndContentId(normalized, contentId)
        val queued = jobService.enqueue(
            request = base.copy(notes = notes),
            source = job.source,
            schoolId = job.schoolId,
            requestedBy = job.requestedBy,
            batchId = job.batchId,
            forceRegenerate = true,
        )
        return ReviewRegeneratePayload(
            jobId = queued.id.toString(),
            generationKey = queued.generationKey,
            status = queued.status,
            message = "Regeneration queued. The item stays here until the new version is generated and reviewed.",
        )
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

    private fun requireUnit(contentType: String): String {
        val normalized = contentType.trim().uppercase()
        if (normalized != ContentValidationService.CONTENT_TYPE_UNIT) {
            throw invalidArgument("unsupported content type: " + contentType)
        }
        return normalized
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
        const val PROVENANCE_GENERATED = "GENERATED"
        const val STATE_REVIEWED = "REVIEWED"
        const val MAX_INSTRUCTION_CHARS = 1200
        const val MAX_LIMIT = 100
        const val MIN_SCORE = 1
        const val MAX_SCORE = 5
    }
}
