package com.afrithecus.brainbox.api.content.web

import com.afrithecus.brainbox.api.common.error.conflict
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.content.GeneratedMaterialAdoptionService
import com.afrithecus.brainbox.api.content.GenerationJobService
import com.afrithecus.brainbox.api.content.GenerationJobSource
import com.afrithecus.brainbox.api.content.ai.GenerationRequest
import com.afrithecus.brainbox.api.content.entity.GenerationJobEntity
import com.afrithecus.brainbox.api.content.repository.ContentUnitRepository
import com.afrithecus.brainbox.api.exams.repository.ExamRepository
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.learning.repository.LearningContentRepository
import com.afrithecus.brainbox.api.learning.repository.LearningPostRepository
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/**
 * Phase 7.5a generation submit/poll surface. A teacher submits a request and
 * polls the durable job; the worker (this JVM in both/worker mode, or a separate
 * deployment) drains it. Teacher-only, matching the review surface roles.
 */
@RestController
@RequestMapping("/teacher/content")
@PreAuthorize("hasAnyRole('TEACHER','CTEACHER','GRADE_COORDINATOR','ICT_ADMIN')")
class GenerationJobController(
    private val service: GenerationJobService,
    private val contentUnits: ContentUnitRepository,
    private val posts: LearningPostRepository,
    private val contents: LearningContentRepository,
    private val exams: ExamRepository,
    private val users: UserRepository,
    private val adoption: GeneratedMaterialAdoptionService,
) {

    /** Enqueues a generation request and returns the job in its current state. */
    @PostMapping("/generate")
    fun generate(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @RequestBody request: GenerateContentRequest,
    ): GenerationJobPayload {
        val user = actor(currentUser)
        val job = service.enqueue(
            request.toGenerationRequest(),
            GenerationJobSource.USER,
            user.schoolId,
            requestedBy = user.id,
        )
        return payload(job, user)
    }

    @GetMapping("/jobs")
    fun jobs(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @RequestParam(required = false) includeDismissed: Boolean?,
    ): List<GenerationJobPayload> {
        val user = actor(currentUser)
        return service.listRequestedBy(user.id, includeDismissed == true)
            .map { payload(it, user) }
            .filter { job ->
                // A succeeded job whose generated source was deleted/unpublished
                // is excluded; review-pending DRAFT rows remain because they are
                // still real, available work.
                job.status != "SUCCEEDED" ||
                    (job.unitId != null && (job.postId != null || job.examId != null) && job.materialStatus != "ARCHIVED")
            }
    }

    @PostMapping("/jobs/{jobId}/adopt")
    fun adopt(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable jobId: String,
    ): AdoptedMaterialPayload {
        val user = actor(currentUser)
        val id = uuid(jobId, "jobId")
        val job = service.find(id) ?: throw notFound("Generation job not found")
        if (job.requestedBy != user.id) throw notFound("Generation job not found")
        if (job.status != "SUCCEEDED") throw conflict("Only a completed generation can be adopted")
        val adopted = adoption.adopt(user, job.generationKey)
        service.markAdopted(job.id, adopted.kind)
        return AdoptedMaterialPayload(
            kind = adopted.kind,
            postId = adopted.postId?.toString(),
            materialId = adopted.materialId?.toString(),
            examId = adopted.examId?.toString(),
            title = adopted.title,
        )
    }

    /**
     * Dismisses one generation card for the signed-in teacher. An adopted working
     * copy is removed with it; the platform/public generated row is never deleted.
     */
    @DeleteMapping("/jobs/{jobId}")
    fun dismiss(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable jobId: String,
    ): ResponseEntity<Void> {
        val user = actor(currentUser)
        val id = uuid(jobId, "jobId")
        val job = service.find(id) ?: throw notFound("Generation job not found")
        if (job.requestedBy != user.id) throw notFound("Generation job not found")
        adoption.deleteAdopted(user, job.generationKey)
        service.dismiss(id, user.id)
        return ResponseEntity.noContent().build()
    }

    /** Polls one generation job plus the unit it produced, when it exists. */
    @GetMapping("/jobs/{jobId}")
    fun job(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable jobId: String,
    ): GenerationJobPayload {
        val user = actor(currentUser)
        val id = uuid(jobId, "jobId")
        val job = service.find(id) ?: throw notFound("Generation job not found")
        if (job.requestedBy != user.id) throw notFound("Generation job not found")
        return payload(job, user)
    }

    private fun actor(currentUser: CurrentUser): UserEntity =
        users.findById(currentUser.userId).orElseThrow { notFound("User not found") }

    private fun payload(job: GenerationJobEntity, user: UserEntity): GenerationJobPayload {
        val unit = contentUnits.findByGenerationKey(job.generationKey)
        val post = unit?.let { posts.findById(it.id).orElse(null) }
        val blocks = post?.let { contents.findAllByPostIdOrderByOrderIndexAsc(it.id) } ?: emptyList()
        // A quiz preview must open on the quiz block, not the first teaching step.
        val primary = if (job.taskType.equals("QUIZ", ignoreCase = true)) {
            blocks.firstOrNull { it.contentType.name.equals("QUIZ", ignoreCase = true) }
                ?: blocks.minByOrNull { it.orderIndex }
        } else {
            blocks.minByOrNull { it.orderIndex }
        }
        val materialCopy = unit?.let { source ->
            contents.findAllBySourceMaterialId(source.id.toString())
                .firstOrNull { block -> posts.findById(block.postId).orElse(null)?.createdBy == user.id }
        }
        val materialCopyPost = materialCopy?.let { posts.findById(it.postId).orElse(null) }
        val exam = unit?.takeIf { it.taskType.equals("PRACTICE_PAPER", ignoreCase = true) }
            ?.let { exams.findById(it.id).orElse(null) }
        val examCopy = unit?.let { source ->
            exams.findByClientId(
                GeneratedMaterialAdoptionService.examCopyClientId(source.id, user.id),
            )?.takeIf { it.createdBy == user.id }
        }
        val adoptedCopyState = when {
            examCopy != null -> examCopy.status.name
            materialCopy != null -> materialCopyPost?.status ?: "DRAFT"
            job.adoptedAt != null -> "DELETED"
            else -> "NONE"
        }
        val request = service.decode(job)
        val replay = request?.let {
            GenerationReplayPayload(
                taskType = it.taskType,
                subject = it.subject,
                gradeLevel = it.gradeLevel,
                language = it.language,
                standardVersion = it.standardVersion,
                cbcStrand = it.cbcStrand,
                cbcSubStrand = it.cbcSubStrand,
                notes = it.notes,
                difficulty = it.difficulty,
                scope = it.scope,
                conceptCode = it.conceptCode,
                figureTypes = it.figureTypes,
                figureCount = it.figureCount,
                includeImages = it.includeImages,
                requireFigure = it.requireFigure,
            )
        }
        return GenerationJobPayload(
            id = job.id.toString(),
            generationKey = job.generationKey,
            taskType = job.taskType,
            status = job.status,
            attempts = job.attempts,
            maxAttempts = job.maxAttempts,
            // Provider text stays server-side; the teacher UI maps failureCode
            // to friendly copy. Ops surfaces read the raw row directly.
            lastError = null,
            runId = job.runId?.toString(),
            unitId = unit?.id?.toString(),
            postId = post?.id?.toString(),
            materialId = primary?.id?.toString(),
            examId = exam?.id?.toString(),
            title = unit?.title,
            subject = unit?.subject,
            gradeLevel = unit?.gradeLevel,
            cbcStrand = unit?.cbcStrand,
            cbcSubStrand = unit?.cbcSubStrand,
            reviewState = unit?.reviewState,
            unitStatus = unit?.status,
            materialStatus = post?.status ?: exam?.status?.name ?: unit?.status,
            materialVisibility = post?.visibility?.name ?: exam?.scope?.name,
            adoptedMaterialId = materialCopy?.id?.toString(),
            adoptedExamId = examCopy?.id?.toString(),
            adoptedCopyState = adoptedCopyState,
            dismissed = job.dismissedAt != null,
            failureCode = when {
                job.status != "FAILED" -> null
                job.lastError?.contains("disabled", ignoreCase = true) == true -> "GENERATION_DISABLED"
                else -> "GENERATION_FAILED"
            },
            replay = replay,
            createdAt = job.createdAt.toEpochMilli(),
            updatedAt = job.updatedAt.toEpochMilli(),
        )
    }

    private fun uuid(raw: String, name: String): UUID =
        runCatching { UUID.fromString(raw) }
            .getOrElse { throw invalidArgument(name + " is not a UUID: " + raw) }

    private fun GenerateContentRequest.toGenerationRequest(): GenerationRequest {
        val teacherDifficulty = difficulty
            ?: throw invalidArgument("difficulty is required")
        if (teacherDifficulty !in 1..5) throw invalidArgument("difficulty must be between 1 and 5")
        val teacherStrand = required(cbcStrand, "cbcStrand")
        if (teacherStrand.length > 128) throw invalidArgument("cbcStrand must be 128 characters or fewer")
        return GenerationRequest(
            generationKey = required(generationKey, "generationKey"),
            taskType = required(taskType, "taskType"),
            conceptCode = conceptCode?.trim()?.takeIf { it.isNotEmpty() },
            cbcStrand = teacherStrand,
            cbcSubStrand = cbcSubStrand?.trim()?.takeIf { it.isNotEmpty() },
            subject = required(subject, "subject"),
            gradeLevel = required(gradeLevel, "gradeLevel"),
            language = required(language, "language"),
            standardVersion = required(standardVersion, "standardVersion"),
            difficulty = teacherDifficulty,
            notes = required(notes, "notes"),
            figureTypes = figureTypes.map { it.trim().uppercase() }.filter { it.isNotEmpty() }.distinct(),
            figureCount = figureCount?.coerceIn(0, 12),
            includeImages = includeImages,
            requireFigure = requireFigure,
            scope = scope?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    private fun required(value: String?, name: String): String =
        value?.trim()?.takeIf { it.isNotEmpty() } ?: throw invalidArgument(name + " is required")
}
