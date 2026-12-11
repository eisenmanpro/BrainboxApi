package com.afrithecus.brainbox.api.content.web

import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.content.AdminContentAgentService
import com.afrithecus.brainbox.api.content.AdminContentControlService
import com.afrithecus.brainbox.api.content.ReviewSurfaceService
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/**
 * Admin control plane for platform-generated public content. No UI in this pass;
 * the contract is documented in BrainboxConsole.
 */
@RestController
@RequestMapping("/admin/content")
@PreAuthorize("hasRole('ADMIN')")
class AdminContentController(
    private val control: AdminContentControlService,
    private val agent: AdminContentAgentService,
    private val review: ReviewSurfaceService,
    private val users: UserRepository,
) {
    private fun actor(current: CurrentUser) =
        users.findById(current.userId).orElseThrow { notFound("User not found") }

    @GetMapping("/options")
    fun options(): AdminGenerationOptions = control.options()

    @GetMapping("/generations")
    fun generations(
        @RequestParam(required = false) status: String?,
        @RequestParam(required = false) source: String?,
        @RequestParam(required = false) taskType: String?,
        @RequestParam(required = false) gradeLevel: String?,
        @RequestParam(required = false) schoolId: String?,
        @RequestParam(required = false) requestedBy: String?,
        @RequestParam(required = false) batchId: String?,
        @RequestParam(required = false) after: Long?,
        @RequestParam(required = false, defaultValue = "50") limit: Int,
    ): List<AdminJobPayload> = control.listJobs(status, source, taskType, gradeLevel, schoolId, requestedBy, batchId, after, limit)

    @GetMapping("/generations/{jobId}")
    fun generation(@PathVariable jobId: String): AdminJobPayload = control.getJob(jobId)

    @PostMapping("/batches")
    fun createBatch(
        @AuthenticationPrincipal current: CurrentUser,
        @RequestBody request: BatchEnqueueRequest,
    ): com.afrithecus.brainbox.api.content.batch.ContentBatchSummary =
        control.runBatch(actor(current), request)

    @GetMapping("/batches")
    fun batches(
        @RequestParam(required = false) status: String?,
        @RequestParam(required = false) source: String?,
        @RequestParam(required = false) gradeLevel: String?,
        @RequestParam(required = false) subject: String?,
        @RequestParam(required = false) createdBy: String?,
        @RequestParam(required = false) after: Long?,
        @RequestParam(required = false, defaultValue = "50") limit: Int,
    ): List<AdminBatchPayload> = control.listBatches(status, source, gradeLevel, subject, createdBy, after, limit)

    @GetMapping("/batches/{batchId}")
    fun batch(@PathVariable batchId: String): AdminBatchPayload = control.getBatch(batchId)

    @GetMapping("/batches/{batchId}/jobs")
    fun batchJobs(@PathVariable batchId: String): List<AdminJobPayload> = control.batchJobs(batchId)

    @GetMapping("/units")
    fun units(
        @RequestParam(required = false) taskType: String?,
        @RequestParam(required = false) reviewState: String?,
        @RequestParam(required = false) subject: String?,
        @RequestParam(required = false) grade: String?,
        @RequestParam(required = false) scope: String?,
        @RequestParam(required = false) batchId: String?,
        @RequestParam(required = false) provenance: String?,
        @RequestParam(required = false) after: Long?,
        @RequestParam(required = false, defaultValue = "50") limit: Int,
    ): List<AdminUnitPayload> = control.listUnits(taskType, reviewState, subject, grade, scope, batchId, provenance, after, limit)

    @GetMapping("/units/{unitId}")
    fun unit(@PathVariable unitId: String): AdminUnitPayload = control.getUnit(unitId)

    /** Full review item: body, steps, questions, validation and provenance. */
    @GetMapping("/units/{unitId}/review-item")
    fun unitReviewItem(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable unitId: String,
        @RequestParam(required = false, defaultValue = "1") contentVersion: Int,
    ): ReviewItemPayload = review.item(
        actor(current),
        "UNIT",
        runCatching { UUID.fromString(unitId) }.getOrNull() ?: throw invalidArgument("unitId is not a valid identifier"),
        contentVersion,
    )

    /** Platform-admin decision; the same review workflow as the teacher queue. */
    @PostMapping("/units/{unitId}/decision")
    fun decide(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable unitId: String,
        @RequestBody request: AdminUnitDecisionRequest,
    ): ModerationOutcomePayload = review.decide(
        actor(current),
        "UNIT",
        runCatching { UUID.fromString(unitId) }.getOrNull() ?: throw invalidArgument("unitId is not a valid identifier"),
        ReviewDecisionRequest(
            decision = request.decision,
            comment = request.comment,
            reasonTags = request.reasonTags,
            expectedUpdatedAt = request.expectedUpdatedAt,
        ),
    )

    /** Platform-admin regeneration of a blocked unit from its original request. */
    @PostMapping("/units/{unitId}/regenerate")
    fun regenerateUnit(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable unitId: String,
        @RequestBody(required = false) request: ReviewRegenerateRequest?,
    ): ReviewRegeneratePayload = review.regenerate(
        actor(current),
        "UNIT",
        runCatching { UUID.fromString(unitId) }.getOrNull() ?: throw invalidArgument("unitId is not a valid identifier"),
        request?.reason ?: "Administrative regeneration requested.",
        request?.rating,
        request?.reasonTags.orEmpty(),
        request?.instructions,
    )

    @GetMapping("/schedules")
    fun schedules(): List<AdminSchedulePayload> = control.listSchedules()

    @PostMapping("/schedules")
    fun createSchedule(
        @AuthenticationPrincipal current: CurrentUser,
        @RequestBody request: AdminScheduleRequest,
    ): AdminSchedulePayload = control.createSchedule(actor(current), request)

    @PutMapping("/schedules/{scheduleId}")
    fun updateSchedule(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable scheduleId: String,
        @RequestBody request: AdminScheduleRequest,
    ): AdminSchedulePayload = control.updateSchedule(actor(current), scheduleId, request)

    @DeleteMapping("/schedules/{scheduleId}")
    fun deleteSchedule(@PathVariable scheduleId: String) {
        control.deleteSchedule(scheduleId)
    }

    @PostMapping("/schedules/{scheduleId}/pause")
    fun pauseSchedule(@AuthenticationPrincipal current: CurrentUser, @PathVariable scheduleId: String): AdminSchedulePayload =
        control.setScheduleEnabled(actor(current), scheduleId, false)

    @PostMapping("/schedules/{scheduleId}/resume")
    fun resumeSchedule(@AuthenticationPrincipal current: CurrentUser, @PathVariable scheduleId: String): AdminSchedulePayload =
        control.setScheduleEnabled(actor(current), scheduleId, true)

    @PostMapping("/schedules/{scheduleId}/run")
    fun runSchedule(@AuthenticationPrincipal current: CurrentUser, @PathVariable scheduleId: String): List<AdminBatchPayload> =
        control.runSchedule(actor(current), scheduleId)

    @GetMapping("/review-policy")
    fun reviewPolicies(): List<AdminReviewPolicyPayload> = control.listReviewPolicies()

    @PutMapping("/review-policy")
    fun upsertGlobalReviewPolicy(
        @AuthenticationPrincipal current: CurrentUser,
        @RequestBody request: AdminReviewPolicyRequest,
    ): AdminReviewPolicyPayload = control.upsertReviewPolicy(actor(current), "GLOBAL", "", request)

    @GetMapping("/review-policy/{scopeKind}/{scopeValue}")
    fun reviewPolicy(@PathVariable scopeKind: String, @PathVariable scopeValue: String): AdminReviewPolicyPayload =
        control.getReviewPolicy(scopeKind, scopeValue)

    @PutMapping("/review-policy/{scopeKind}/{scopeValue}")
    fun upsertReviewPolicy(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable scopeKind: String,
        @PathVariable scopeValue: String,
        @RequestBody request: AdminReviewPolicyRequest,
    ): AdminReviewPolicyPayload = control.upsertReviewPolicy(actor(current), scopeKind, scopeValue, request)

    @DeleteMapping("/review-policy/{scopeKind}/{scopeValue}")
    fun deleteReviewPolicy(@PathVariable scopeKind: String, @PathVariable scopeValue: String) {
        control.deleteReviewPolicy(scopeKind, scopeValue)
    }

    @GetMapping("/worker")
    fun worker(): Map<String, Int> = mapOf("batchSize" to control.workerBatchSize())

    @PutMapping("/worker")
    fun setWorker(@RequestBody request: AdminWorkerRequest): Map<String, Int> =
        mapOf("batchSize" to control.setWorkerBatchSize(request.batchSize))

    /** Read-only natural-language ops query; evidence and tool calls are returned. */
    @PostMapping("/agent/query")
    fun queryAgent(@RequestBody request: AdminAgentQueryRequest): AdminAgentQueryResponse =
        agent.query(request.question)
}
