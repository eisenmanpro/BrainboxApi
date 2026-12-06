package com.afrithecus.brainbox.api.content

import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.content.batch.CONTENT_BATCH_DEFAULT_LIMIT
import com.afrithecus.brainbox.api.content.batch.CONTENT_BATCH_MAX_LIMIT
import com.afrithecus.brainbox.api.content.batch.CONTENT_BATCH_MAX_PRACTICE_PAPERS
import com.afrithecus.brainbox.api.content.batch.CONTENT_BATCH_TASK_TYPES
import com.afrithecus.brainbox.api.content.batch.ContentBatchRequest
import com.afrithecus.brainbox.api.content.batch.ContentBatchService
import com.afrithecus.brainbox.api.content.batch.ContentBatchSummary
import com.afrithecus.brainbox.api.content.entity.ContentGenerationBatchEntity
import com.afrithecus.brainbox.api.content.entity.ContentGenerationScheduleEntity
import com.afrithecus.brainbox.api.content.entity.ContentReviewPolicyEntity
import com.afrithecus.brainbox.api.content.repository.ContentGenerationBatchRepository
import com.afrithecus.brainbox.api.content.repository.ContentGenerationScheduleRepository
import com.afrithecus.brainbox.api.content.repository.ContentReviewPolicyRepository
import com.afrithecus.brainbox.api.content.repository.ContentUnitRepository
import com.afrithecus.brainbox.api.content.repository.GenerationJobRepository
import com.afrithecus.brainbox.api.content.web.AdminBatchPayload
import com.afrithecus.brainbox.api.content.web.AdminGenerationOptions
import com.afrithecus.brainbox.api.content.web.AdminJobPayload
import com.afrithecus.brainbox.api.content.web.AdminReviewPolicyPayload
import com.afrithecus.brainbox.api.content.web.AdminReviewPolicyRequest
import com.afrithecus.brainbox.api.content.web.AdminSchedulePayload
import com.afrithecus.brainbox.api.content.web.AdminScheduleRequest
import com.afrithecus.brainbox.api.content.web.AdminUnitPayload
import com.afrithecus.brainbox.api.content.web.BatchEnqueueRequest
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.learning.model.LearningScope
import jakarta.persistence.EntityManager
import org.springframework.data.domain.PageRequest
import org.springframework.scheduling.support.CronExpression
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * Admin control plane for public-content generation: batches, schedules,
 * review triggers, publication authority and query surfaces. No UI in this pass;
 * the contract is documented in BrainboxConsole.
 */
@Service
class AdminContentControlService(
    private val batches: ContentGenerationBatchRepository,
    private val schedules: ContentGenerationScheduleRepository,
    private val reviewPolicies: ContentReviewPolicyRepository,
    private val reviewPolicyService: ContentReviewPolicyService,
    private val jobs: GenerationJobRepository,
    private val units: ContentUnitRepository,
    private val users: UserRepository,
    private val batchService: ContentBatchService,
    private val moderationPolicy: ModerationPolicyService,
    private val queueAdmin: ContentQueueAdminService,
    private val mapper: ObjectMapper,
    private val clock: Clock,
    private val em: EntityManager,
) {

    @Transactional(readOnly = true)
    fun options(): AdminGenerationOptions = AdminGenerationOptions(
        taskTypes = CONTENT_BATCH_TASK_TYPES,
        shelfTaskTypes = com.afrithecus.brainbox.api.content.batch.CONTENT_BATCH_SHELF_TASK_TYPES,
        topicTaskTypes = com.afrithecus.brainbox.api.content.batch.CONTENT_BATCH_TOPIC_TASK_TYPES,
        languages = listOf("en", "sw"),
        standardVersions = listOf("v1", "ke-cbc-content-v1"),
        scopes = LearningScope.entries.map { it.name },
        publishAuthorities = listOf("AUTO", "HUMAN", "QUORUM"),
        maxBatchSize = CONTENT_BATCH_MAX_LIMIT,
        maxPracticePapers = CONTENT_BATCH_MAX_PRACTICE_PAPERS,
        defaultBatchSize = CONTENT_BATCH_DEFAULT_LIMIT,
        workerBatchSize = moderationPolicy.contentWorkerBatchSize(5),
    )

    // --------------------------------------------------------------- batches

    @Transactional
    fun runBatch(actor: UserEntity, request: BatchEnqueueRequest): ContentBatchSummary {
        val batchRequest = ContentBatchRequest(
            gradeLevel = request.gradeLevel.orEmpty(),
            subject = request.subject,
            taskTypes = request.taskTypes ?: com.afrithecus.brainbox.api.content.batch.CONTENT_BATCH_DEFAULT_TASK_TYPES,
            language = request.language ?: com.afrithecus.brainbox.api.content.batch.CONTENT_BATCH_DEFAULT_LANGUAGE,
            standardVersion = request.standardVersion ?: com.afrithecus.brainbox.api.content.batch.CONTENT_BATCH_DEFAULT_STANDARD_VERSION,
            limit = request.limit ?: CONTENT_BATCH_DEFAULT_LIMIT,
            practicePapers = request.practicePapers ?: com.afrithecus.brainbox.api.content.batch.CONTENT_BATCH_DEFAULT_PRACTICE_PAPERS,
            scope = request.scope ?: "GLOBAL",
        )
        return runBatch(actor, batchRequest, null)
    }

    @Transactional
    fun runBatch(
        actor: UserEntity?,
        request: ContentBatchRequest,
        scheduleId: UUID?,
        publishAuthority: String = "AUTO",
    ): ContentBatchSummary {
        val grade = request.gradeLevel.trim()
        if (grade.isEmpty()) throw invalidArgument("gradeLevel is required")
        val batch = ContentGenerationBatchEntity().apply {
            createdBy = actor?.id
            this.scheduleId = scheduleId
            source = "BATCH"
            gradeLevel = grade
            subject = request.subject?.trim()?.takeIf { it.isNotEmpty() }
            taskTypes = mapper.writeValueAsString(request.taskTypes)
            batchSize = request.limit.coerceIn(1, CONTENT_BATCH_MAX_LIMIT)
            practicePapers = request.practicePapers.coerceIn(1, CONTENT_BATCH_MAX_PRACTICE_PAPERS)
            language = request.language
            standardVersion = request.standardVersion
            status = "RUNNING"
        }
        batches.save(batch)
        val summary = batchService.enqueueBatch(request, batch.id, actor?.id)
        batch.status = if (summary.budgetStopped) "PARTIAL" else "COMPLETED"
        batch.summaryJson = mapper.writeValueAsString(summary)
        batches.save(batch)
        return summary.copy(batchId = batch.id.toString())
    }

    @Transactional(readOnly = true)
    fun listBatches(status: String?, source: String?, gradeLevel: String?, subject: String?, createdBy: String?, after: Long?, limit: Int): List<AdminBatchPayload> {
        val creator = createdBy?.trim()?.takeIf { it.isNotEmpty() }?.let { parseUuid(it, "createdBy") }
        val jpql = StringBuilder("SELECT b FROM ContentGenerationBatchEntity b WHERE 1=1")
        status?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let { jpql.append(" AND b.status = :status") }
        source?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let { jpql.append(" AND b.source = :source") }
        gradeLevel?.trim()?.takeIf { it.isNotEmpty() }?.let { jpql.append(" AND b.gradeLevel = :gradeLevel") }
        subject?.trim()?.takeIf { it.isNotEmpty() }?.let { jpql.append(" AND LOWER(COALESCE(b.subject, '')) = LOWER(:subject)") }
        if (creator != null) jpql.append(" AND b.createdBy = :createdBy")
        after?.let { jpql.append(" AND b.createdAt > :after") }
        jpql.append(" ORDER BY b.createdAt DESC")
        val query = em.createQuery(jpql.toString(), ContentGenerationBatchEntity::class.java)
        status?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let { query.setParameter("status", it) }
        source?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let { query.setParameter("source", it) }
        gradeLevel?.trim()?.takeIf { it.isNotEmpty() }?.let { query.setParameter("gradeLevel", it) }
        subject?.trim()?.takeIf { it.isNotEmpty() }?.let { query.setParameter("subject", it) }
        if (creator != null) query.setParameter("createdBy", creator)
        after?.let { query.setParameter("after", Instant.ofEpochMilli(it)) }
        query.maxResults = limit.coerceIn(1, 200)
        val rows = query.resultList
        val names = userNameMap(rows.mapNotNull { it.createdBy })
        return rows.map { toPayload(it, names) }
    }

    @Transactional(readOnly = true)
    fun getBatch(idRaw: String): AdminBatchPayload {
        val batch = batches.findById(parseUuid(idRaw, "batchId")).orElse(null) ?: throw notFound("Batch not found")
        return toPayload(batch, userNameMap(listOfNotNull(batch.createdBy)))
    }

    @Transactional(readOnly = true)
    fun batchJobs(idRaw: String): List<AdminJobPayload> {
        val batchId = parseUuid(idRaw, "batchId")
        val names = userNameMap(jobs.findAllByBatchIdOrderByCreatedAtAsc(batchId).mapNotNull { it.requestedBy })
        return jobs.findAllByBatchIdOrderByCreatedAtAsc(batchId).map { toJobPayload(it, names) }
    }

    // ------------------------------------------------------------------ jobs

    @Transactional(readOnly = true)
    fun listJobs(
        status: String?,
        source: String?,
        taskType: String?,
        gradeLevel: String?,
        schoolId: String?,
        requestedBy: String?,
        batchId: String?,
        after: Long?,
        limit: Int,
    ): List<AdminJobPayload> {
        val school = schoolId?.trim()?.takeIf { it.isNotEmpty() }?.let { parseUuid(it, "schoolId") }
        val requester = requestedBy?.trim()?.takeIf { it.isNotEmpty() }?.let { parseUuid(it, "requestedBy") }
        val batch = batchId?.trim()?.takeIf { it.isNotEmpty() }?.let { parseUuid(it, "batchId") }
        val jpql = StringBuilder("SELECT j FROM GenerationJobEntity j WHERE 1=1")
        status?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let { jpql.append(" AND j.status = :status") }
        source?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let { jpql.append(" AND j.source = :source") }
        taskType?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let { jpql.append(" AND j.taskType = :taskType") }
        gradeLevel?.trim()?.takeIf { it.isNotEmpty() }?.let { jpql.append(" AND j.gradeLevel = :gradeLevel") }
        if (school != null) jpql.append(" AND j.schoolId = :schoolId")
        if (requester != null) jpql.append(" AND j.requestedBy = :requestedBy")
        if (batch != null) jpql.append(" AND j.batchId = :batchId")
        after?.let { jpql.append(" AND j.createdAt > :after") }
        jpql.append(" ORDER BY j.createdAt DESC")
        val query = em.createQuery(jpql.toString(), com.afrithecus.brainbox.api.content.entity.GenerationJobEntity::class.java)
        status?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let { query.setParameter("status", it) }
        source?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let { query.setParameter("source", it) }
        taskType?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let { query.setParameter("taskType", it) }
        gradeLevel?.trim()?.takeIf { it.isNotEmpty() }?.let { query.setParameter("gradeLevel", it) }
        if (school != null) query.setParameter("schoolId", school)
        if (requester != null) query.setParameter("requestedBy", requester)
        if (batch != null) query.setParameter("batchId", batch)
        after?.let { query.setParameter("after", Instant.ofEpochMilli(it)) }
        query.maxResults = limit.coerceIn(1, 200)
        val rows = query.resultList
        val names = userNameMap(rows.mapNotNull { it.requestedBy })
        return rows.map { toJobPayload(it, names) }
    }

    @Transactional(readOnly = true)
    fun getJob(idRaw: String): AdminJobPayload {
        val job = jobs.findById(parseUuid(idRaw, "jobId")).orElse(null) ?: throw notFound("Generation job not found")
        return toJobPayload(job, userNameMap(listOfNotNull(job.requestedBy)))
    }

    // ----------------------------------------------------------------- units

    @Transactional(readOnly = true)
    fun listUnits(
        taskType: String?,
        reviewState: String?,
        subject: String?,
        grade: String?,
        scope: String?,
        batchId: String?,
        provenance: String?,
        after: Long?,
        limit: Int,
    ): List<AdminUnitPayload> {
        val scopeValue = scope?.trim()?.takeIf { it.isNotEmpty() }?.let {
            runCatching { LearningScope.valueOf(it.uppercase()) }.getOrNull()
                ?: throw invalidArgument("scope must be GLOBAL, SCHOOL or SCHOOL_GRADE_CLASS")
        }
        val batch = batchId?.trim()?.takeIf { it.isNotEmpty() }?.let { parseUuid(it, "batchId") }
        val jpql = StringBuilder("SELECT u FROM ContentUnitEntity u WHERE 1=1")
        taskType?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let { jpql.append(" AND u.taskType = :taskType") }
        reviewState?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let { jpql.append(" AND u.reviewState = :reviewState") }
        subject?.trim()?.takeIf { it.isNotEmpty() }?.let { jpql.append(" AND LOWER(u.subject) = LOWER(:subject)") }
        grade?.trim()?.takeIf { it.isNotEmpty() }?.let { jpql.append(" AND u.gradeLevel = :grade") }
        if (scopeValue != null) jpql.append(" AND u.scope = :scope")
        if (batch != null) jpql.append(" AND u.batchId = :batchId")
        provenance?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let { jpql.append(" AND u.provenance = :provenance") }
        after?.let { jpql.append(" AND u.createdAt > :after") }
        jpql.append(" ORDER BY u.createdAt DESC")
        val query = em.createQuery(jpql.toString(), com.afrithecus.brainbox.api.content.entity.ContentUnitEntity::class.java)
        taskType?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let { query.setParameter("taskType", it) }
        reviewState?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let { query.setParameter("reviewState", it) }
        subject?.trim()?.takeIf { it.isNotEmpty() }?.let { query.setParameter("subject", it) }
        grade?.trim()?.takeIf { it.isNotEmpty() }?.let { query.setParameter("grade", it) }
        if (scopeValue != null) query.setParameter("scope", scopeValue)
        if (batch != null) query.setParameter("batchId", batch)
        provenance?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }?.let { query.setParameter("provenance", it) }
        after?.let { query.setParameter("after", Instant.ofEpochMilli(it)) }
        query.maxResults = limit.coerceIn(1, 200)
        return query.resultList.map(::toUnitPayload)
    }

    @Transactional(readOnly = true)
    fun getUnit(idRaw: String): AdminUnitPayload {
        val unit = units.findById(parseUuid(idRaw, "unitId")).orElse(null) ?: throw notFound("Content unit not found")
        return toUnitPayload(unit)
    }

    // ------------------------------------------------------------- schedules

    @Transactional(readOnly = true)
    fun listSchedules(): List<AdminSchedulePayload> = schedules.findAllByOrderByCreatedAtDesc().map(::toSchedulePayload)

    @Transactional
    fun createSchedule(actor: UserEntity, request: AdminScheduleRequest): AdminSchedulePayload {
        val entity = ContentGenerationScheduleEntity().apply {
            createdBy = actor.id
            updatedBy = actor.id
        }
        applySchedule(entity, request)
        schedules.save(entity)
        return toSchedulePayload(entity)
    }

    @Transactional
    fun updateSchedule(actor: UserEntity, idRaw: String, request: AdminScheduleRequest): AdminSchedulePayload {
        val entity = schedules.findById(parseUuid(idRaw, "scheduleId")).orElse(null) ?: throw notFound("Schedule not found")
        entity.updatedBy = actor.id
        applySchedule(entity, request)
        schedules.save(entity)
        return toSchedulePayload(entity)
    }

    @Transactional
    fun deleteSchedule(idRaw: String) {
        schedules.delete(schedules.findById(parseUuid(idRaw, "scheduleId")).orElse(null) ?: throw notFound("Schedule not found"))
    }

    @Transactional
    fun setScheduleEnabled(actor: UserEntity, idRaw: String, enabled: Boolean): AdminSchedulePayload {
        val entity = schedules.findById(parseUuid(idRaw, "scheduleId")).orElse(null) ?: throw notFound("Schedule not found")
        entity.enabled = enabled
        entity.updatedBy = actor.id
        entity.nextRunAt = if (enabled) computeNextRun(entity, clock.instant()) else null
        schedules.save(entity)
        return toSchedulePayload(entity)
    }

    @Transactional
    fun runSchedule(actor: UserEntity, idRaw: String): List<AdminBatchPayload> {
        val schedule = schedules.findById(parseUuid(idRaw, "scheduleId")).orElse(null) ?: throw notFound("Schedule not found")
        val created = executeSchedule(schedule, actor)
        return created
    }

    @Transactional
    fun executeDueSchedules(): Int {
        val due = schedules.findByEnabledTrueAndNextRunAtLessThanEqualOrderByNextRunAtAsc(clock.instant())
        var count = 0
        due.forEach { schedule ->
            val actor = schedule.createdBy?.let { users.findById(it).orElse(null) }
            executeSchedule(schedule, actor)
            count++
        }
        return count
    }

    private fun executeSchedule(schedule: ContentGenerationScheduleEntity, actor: UserEntity?): List<AdminBatchPayload> {
        val grades = parseList(schedule.gradeLevels).ifEmpty { listOf("Grade 4") }
        val subjects = parseList(schedule.subjects).ifEmpty { listOf("") }
        val types = parseList(schedule.taskTypes).ifEmpty { listOf("NOTES", "QUIZ") }
        val created = mutableListOf<AdminBatchPayload>()
        grades.forEach { grade ->
            subjects.forEach { subject ->
                val request = ContentBatchRequest(
                    gradeLevel = grade,
                    subject = subject.takeIf { it.isNotBlank() },
                    taskTypes = types,
                    language = schedule.language,
                    standardVersion = schedule.standardVersion,
                    limit = schedule.batchSize,
                    practicePapers = schedule.practicePapers,
                    scope = schedule.scope,
                )
                val summary = runBatch(actor, request, schedule.id, schedule.publishAuthority)
                val batch = batches.findById(parseUuid(summary.batchId!!, "batchId")).orElse(null)
                if (batch != null) created += toPayload(batch, userNameMap(listOfNotNull(batch.createdBy)))
            }
        }
        schedule.lastRunAt = clock.instant()
        schedule.lastSummaryJson = mapper.writeValueAsString(created)
        schedule.lastBatchId = created.lastOrNull()?.id?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        schedule.nextRunAt = if (schedule.runAt != null && schedule.cron.isNullOrBlank()) {
            schedule.enabled = false
            null
        } else computeNextRun(schedule, clock.instant())
        schedules.save(schedule)
        return created
    }

    // ---------------------------------------------------------- review policy

    @Transactional(readOnly = true)
    fun listReviewPolicies(): List<AdminReviewPolicyPayload> =
        reviewPolicies.findAllByOrderByScopeKindAscScopeValueAsc().map(::toReviewPolicyPayload)

    @Transactional(readOnly = true)
    fun getReviewPolicy(scopeKind: String, scopeValue: String): AdminReviewPolicyPayload =
        toReviewPolicyPayload(reviewPolicyService.get(scopeKind, scopeValue))

    @Transactional
    fun upsertReviewPolicy(actor: UserEntity, scopeKind: String, scopeValue: String, request: AdminReviewPolicyRequest): AdminReviewPolicyPayload =
        toReviewPolicyPayload(
            reviewPolicyService.upsert(
                scopeKind,
                scopeValue,
                ContentReviewPolicyRequest(
                    requireHumanReview = request.requireHumanReview,
                    autoApproveEnabled = request.autoApproveEnabled,
                    minValidatorScore = request.minValidatorScore,
                    minQuestions = request.minQuestions,
                    minCriticConfidence = request.minCriticConfidence,
                    answerKeyMinAgreement = request.answerKeyMinAgreement,
                    auditSamplePercent = request.auditSamplePercent,
                    quorumRequired = request.quorumRequired,
                    reviewerRoles = request.reviewerRoles,
                    publishAuthority = request.publishAuthority,
                ),
                actor.id,
            )
        )

    @Transactional
    fun deleteReviewPolicy(scopeKind: String, scopeValue: String) {
        reviewPolicyService.delete(scopeKind, scopeValue)
    }

    // ------------------------------------------------------------ worker size

    @Transactional(readOnly = true)
    fun workerBatchSize(): Int = moderationPolicy.contentWorkerBatchSize(5)

    @Transactional
    fun setWorkerBatchSize(size: Int): Int {
        moderationPolicy.setContentWorkerBatchSize(size)
        return moderationPolicy.contentWorkerBatchSize(5)
    }

    // --------------------------------------------------------------- internals

    private fun applySchedule(entity: ContentGenerationScheduleEntity, request: AdminScheduleRequest) {
        val name = request.name.trim()
        if (name.isEmpty()) throw invalidArgument("name is required")
        if (request.runAt == null && request.cron.isNullOrBlank()) throw invalidArgument("runAt or cron is required")
        if (!request.cron.isNullOrBlank()) {
            runCatching { CronExpression.parse(request.cron!!.trim()) }
                .getOrElse { throw invalidArgument("cron is not a valid schedule expression") }
        }
        if (request.batchSize !in 1..CONTENT_BATCH_MAX_LIMIT) throw invalidArgument("batchSize must be 1..$CONTENT_BATCH_MAX_LIMIT")
        if (request.practicePapers !in 1..CONTENT_BATCH_MAX_PRACTICE_PAPERS) throw invalidArgument("practicePapers must be 1..$CONTENT_BATCH_MAX_PRACTICE_PAPERS")
        if (request.publishAuthority.uppercase() !in setOf("AUTO", "HUMAN", "QUORUM")) throw invalidArgument("publishAuthority must be AUTO, HUMAN or QUORUM")
        entity.name = name
        entity.enabled = request.enabled
        entity.runAt = request.runAt?.let { Instant.ofEpochMilli(it) }
        entity.cron = request.cron?.trim()?.takeIf { it.isNotEmpty() }
        entity.timeZone = request.timeZone.trim().ifEmpty { "UTC" }
        entity.gradeLevels = mapper.writeValueAsString(request.gradeLevels.map { it.trim() }.filter { it.isNotEmpty() })
        entity.subjects = mapper.writeValueAsString(request.subjects.map { it.trim() }.filter { it.isNotEmpty() })
        entity.taskTypes = mapper.writeValueAsString(request.taskTypes.map { it.uppercase() }.distinct())
        entity.batchSize = request.batchSize
        entity.practicePapers = request.practicePapers
        entity.language = request.language
        entity.standardVersion = request.standardVersion
        entity.scope = request.scope.uppercase()
        entity.publishAuthority = request.publishAuthority.uppercase()
        entity.nextRunAt = if (entity.enabled) computeNextRun(entity, clock.instant()) else null
    }

    private fun computeNextRun(schedule: ContentGenerationScheduleEntity, from: Instant): Instant? {
        if (!schedule.enabled) return null
        val cron = schedule.cron?.takeIf { it.isNotBlank() }
        if (cron != null) {
            val zone = runCatching { ZoneId.of(schedule.timeZone) }.getOrDefault(ZoneId.of("UTC"))
            return runCatching { CronExpression.parse(cron).next(from.atZone(zone))?.toInstant() }.getOrNull()
        }
        val runAt = schedule.runAt ?: return null
        return if (runAt.isAfter(from)) runAt else null
    }

    private fun toPayload(entity: ContentGenerationBatchEntity, names: Map<UUID, String>) = AdminBatchPayload(
        id = entity.id.toString(),
        createdBy = entity.createdBy?.toString(),
        createdByName = entity.createdBy?.let { names[it] }.orEmpty(),
        scheduleId = entity.scheduleId?.toString(),
        source = entity.source,
        gradeLevel = entity.gradeLevel,
        subject = entity.subject,
        taskTypes = parseList(entity.taskTypes),
        batchSize = entity.batchSize,
        practicePapers = entity.practicePapers,
        language = entity.language,
        standardVersion = entity.standardVersion,
        status = entity.status,
        summary = runCatching { mapper.readValue(entity.summaryJson ?: "{}", Map::class.java) as Map<String, Any?> }.getOrDefault(emptyMap()),
        approvedBy = entity.approvedBy?.toString(),
        publishedBy = entity.publishedBy?.toString(),
        createdAt = entity.createdAt.toEpochMilli(),
        updatedAt = entity.updatedAt.toEpochMilli(),
    )

    private fun toJobPayload(job: com.afrithecus.brainbox.api.content.entity.GenerationJobEntity, names: Map<UUID, String>) = AdminJobPayload(
        id = job.id.toString(),
        batchId = job.batchId?.toString(),
        generationKey = job.generationKey,
        taskType = job.taskType,
        status = job.status,
        source = job.source,
        gradeLevel = job.gradeLevel,
        subject = runCatching { mapper.readTree(job.requestPayload ?: "{}").get("subject")?.asString() }.getOrNull(),
        conceptId = job.conceptId?.toString(),
        schoolId = job.schoolId?.toString(),
        requestedBy = job.requestedBy?.toString(),
        requestedByName = job.requestedBy?.let { names[it] }.orEmpty(),
        attempts = job.attempts,
        maxAttempts = job.maxAttempts,
        lastError = job.lastError,
        loopIterations = job.loopIterations,
        loopCostMicros = job.loopCostMicros,
        unitId = units.findByGenerationKey(job.generationKey)?.id?.toString(),
        unitReviewState = units.findByGenerationKey(job.generationKey)?.reviewState,
        createdAt = job.createdAt.toEpochMilli(),
        updatedAt = job.updatedAt.toEpochMilli(),
    )

    private fun toUnitPayload(unit: com.afrithecus.brainbox.api.content.entity.ContentUnitEntity) = AdminUnitPayload(
        id = unit.id.toString(),
        batchId = unit.batchId?.toString(),
        generationKey = unit.generationKey,
        taskType = unit.taskType,
        title = unit.title,
        subject = unit.subject,
        gradeLevel = unit.gradeLevel,
        scope = unit.scope.name,
        provenance = unit.provenance,
        agentCode = unit.agentCode,
        model = unit.model,
        reviewState = unit.reviewState,
        status = unit.status,
        confidence = unit.confidence,
        critiqueScore = unit.critiqueScore,
        answerKeyAgreement = unit.answerKeyAgreement,
        autoApproveBlockedReason = unit.autoApproveBlockedReason,
        createdAt = unit.createdAt.toEpochMilli(),
        updatedAt = unit.updatedAt.toEpochMilli(),
    )

    private fun toSchedulePayload(entity: ContentGenerationScheduleEntity) = AdminSchedulePayload(
        id = entity.id.toString(),
        name = entity.name,
        enabled = entity.enabled,
        runAt = entity.runAt?.toEpochMilli(),
        cron = entity.cron,
        timeZone = entity.timeZone,
        gradeLevels = parseList(entity.gradeLevels),
        subjects = parseList(entity.subjects),
        taskTypes = parseList(entity.taskTypes),
        batchSize = entity.batchSize,
        practicePapers = entity.practicePapers,
        language = entity.language,
        standardVersion = entity.standardVersion,
        scope = entity.scope,
        publishAuthority = entity.publishAuthority,
        createdBy = entity.createdBy?.toString(),
        updatedBy = entity.updatedBy?.toString(),
        lastRunAt = entity.lastRunAt?.toEpochMilli(),
        nextRunAt = entity.nextRunAt?.toEpochMilli(),
        lastBatchId = entity.lastBatchId?.toString(),
        createdAt = entity.createdAt.toEpochMilli(),
        updatedAt = entity.updatedAt.toEpochMilli(),
    )

    private fun toReviewPolicyPayload(entity: ContentReviewPolicyEntity) = AdminReviewPolicyPayload(
        id = entity.id.toString(),
        scopeKind = entity.scopeKind,
        scopeValue = entity.scopeValue,
        requireHumanReview = entity.requireHumanReview,
        autoApproveEnabled = entity.autoApproveEnabled,
        minValidatorScore = entity.minValidatorScore,
        minQuestions = entity.minQuestions,
        minCriticConfidence = entity.minCriticConfidence,
        answerKeyMinAgreement = entity.answerKeyMinAgreement,
        auditSamplePercent = entity.auditSamplePercent,
        quorumRequired = entity.quorumRequired,
        reviewerRoles = parseList(entity.reviewerRoles),
        publishAuthority = entity.publishAuthority,
        createdBy = entity.createdBy?.toString(),
        updatedBy = entity.updatedBy?.toString(),
    )

    private fun userNameMap(ids: Collection<UUID>): Map<UUID, String> =
        if (ids.isEmpty()) emptyMap() else users.findAllById(ids).associate { it.id to it.name }

    private fun parseList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { mapper.readValue(raw, Array<String>::class.java).toList() }.getOrElse { emptyList() }
    }

    private fun parseUuid(raw: String, field: String): UUID =
        runCatching { UUID.fromString(raw.trim()) }.getOrNull()
            ?: throw invalidArgument("$field is not a valid identifier")
}
