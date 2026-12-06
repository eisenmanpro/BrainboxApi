package com.afrithecus.brainbox.api.content

import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.content.mcp.McpToolClient
import com.afrithecus.brainbox.api.content.repository.ContentGenerationBatchRepository
import com.afrithecus.brainbox.api.content.repository.ContentGenerationScheduleRepository
import com.afrithecus.brainbox.api.content.repository.ContentUnitRepository
import com.afrithecus.brainbox.api.content.repository.GenerationJobRepository
import com.afrithecus.brainbox.api.content.web.AdminAgentQueryResponse
import org.springframework.stereotype.Service
import tools.jackson.databind.ObjectMapper

/**
 * Read-only admin ops query agent. This is deliberately deterministic: it uses the
 * same allow-listed evidence tools as the console and never mutates content. It is
 * the "ask the agent about jobs" surface without giving the model write access.
 */
@Service
class AdminContentAgentService(
    private val mcp: McpToolClient,
    private val jobs: GenerationJobRepository,
    private val units: ContentUnitRepository,
    private val batches: ContentGenerationBatchRepository,
    private val schedules: ContentGenerationScheduleRepository,
    private val control: AdminContentControlService,
    private val mapper: ObjectMapper,
) {

    fun query(questionRaw: String): AdminAgentQueryResponse {
        val question = questionRaw.trim()
        if (question.isEmpty()) throw invalidArgument("question is required")
        val q = question.lowercase()
        val toolCalls = mutableListOf<String>()
        val evidence = linkedMapOf<String, Any?>()

        fun tool(name: String, payload: Map<String, Any?>): Any? {
            toolCalls += "mcp:$name"
            return mapper.convertValue(mcp.invoke(name, mapper.valueToTree(payload)), Map::class.java)
        }

        val answer = when {
            q.contains("queue") || q.contains("backlog") || q.contains("waiting") -> {
                evidence["queue"] = tool("metric_query", mapOf("name" to "queue"))
                val failed = jobs.countByStatus("FAILED")
                evidence["failedJobs"] = failed
                "The generation queue currently has ${jobs.countByStatus("QUEUED")} queued, " +
                    "${jobs.countByStatus("RUNNING")} running and $failed failed jobs. " +
                    "Use the queue pause/source controls before draining autonomous work."
            }
            q.contains("coverage") || q.contains("shelf") -> {
                evidence["coverage"] = tool("metric_query", mapOf("name" to "coverage"))
                "Shelf coverage is available in the evidence payload, broken down by subject, grade and task type."
            }
            q.contains("review") || q.contains("unreviewed") || q.contains("exception") -> {
                val unreviewed = units.countByReviewState("UNREVIEWED")
                evidence["unreviewedUnits"] = unreviewed
                "There are $unreviewed units awaiting review. They were hidden from learners by the projection gate."
            }
            q.contains("schedule") || q.contains("when") || q.contains("next run") -> {
                val rows = schedules.findAllByOrderByCreatedAtDesc()
                evidence["schedules"] = rows.map { "${it.name}: enabled=${it.enabled}, nextRunAt=${it.nextRunAt ?: "none"}, authority=${it.publishAuthority}" }
                "There are ${rows.size} generation schedule(s). ${rows.count { it.enabled }} are enabled. " +
                    "The next due schedule is ${rows.filter { it.enabled && it.nextRunAt != null }.minByOrNull { it.nextRunAt!! }?.name ?: "none"}."
            }
            q.contains("batch") || q.contains("batch size") || q.contains("triggered") -> {
                val rows = control.listBatches(null, null, null, null, null, null, 10)
                evidence["recentBatches"] = rows.map { "${it.id}: ${it.gradeLevel}/${it.subject ?: "all subjects"} ${it.taskTypes} size=${it.batchSize} status=${it.status} by=${it.createdByName.ifBlank { it.createdBy ?: "system" }}" }
                "The most recent ${rows.size} batch(es) are in the evidence payload, including who created each one and its size."
            }
            q.contains("fail") || q.contains("error") -> {
                val failed = jobs.countByStatus("FAILED")
                evidence["failedJobs"] = failed
                "There are $failed failed generation jobs. Use the job query with status=FAILED to inspect lastError and the per-job trace."
            }
            q.contains("publish") || q.contains("published") || q.contains("who") -> {
                val reviewed = units.countByReviewState("REVIEWED")
                val policies = control.listReviewPolicies()
                evidence["reviewedUnits"] = reviewed
                evidence["reviewPolicies"] = policies.map { "${it.scopeKind}:${it.scopeValue.ifBlank { "*" }} authority=${it.publishAuthority} humanReview=${it.requireHumanReview}" }
                "There are $reviewed reviewed units. Publication authority is currently: " +
                    policies.joinToString(", ") { "${it.scopeKind}:${it.scopeValue.ifBlank { "*" }}=${it.publishAuthority}" }.ifBlank { "AUTO (default)" } + "."
            }
            else -> {
                val queued = jobs.countByStatus("QUEUED")
                val failed = jobs.countByStatus("FAILED")
                val unreviewed = units.countByReviewState("UNREVIEWED")
                val batchCount = batches.count()
                evidence["queuedJobs"] = queued
                evidence["failedJobs"] = failed
                evidence["unreviewedUnits"] = unreviewed
                evidence["batches"] = batchCount
                "Generation status: $queued queued, $failed failed, $unreviewed awaiting review, $batchCount batch(es) recorded. " +
                    "Ask about queue, coverage, review, schedules, batches, failures or publication authority."
            }
        }
        return AdminAgentQueryResponse(answer = answer, evidence = evidence, toolCalls = toolCalls)
    }
}
