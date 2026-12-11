package com.afrithecus.brainbox.api.content

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * Phase 7.5a generation run-mode and worker settings.
 *
 * The router never reads this: the run mode is owned by the worker so the API
 * process can stay a pure enqueue-and-serve plane while a separate worker JVM
 * (or the same JVM in `both`) drains the durable queue.
 *
 * - `API`: enqueue only; a separate worker deployment drains.
 * - `WORKER`: drain only; the HTTP surface may still be disabled by a fleet.
 * - `BOTH` (default): enqueue and drain in this JVM.
 */
@ConfigurationProperties(prefix = "app.content")
data class AppContentProperties(
    val runMode: RunMode = RunMode.BOTH,
    val worker: Worker = Worker(),
    val curriculum: Curriculum = Curriculum(),
    val batch: Batch = Batch(),
    val loop: Loop = Loop(),
    val critique: Critique = Critique(),
    val retention: Retention = Retention(),
) {

    /** True when this JVM should execute queued generation work. */
    val drainsJobs: Boolean get() = runMode != RunMode.API

    enum class RunMode { API, WORKER, BOTH }

    data class Worker(
        val batchSize: Int = 5,
        /**
         * H4: maximum number of claimed jobs processed in parallel inside this JVM.
         * Default 1 reproduces the phase 7.5a sequential pass exactly. A value above
         * 1 hands the claimed batch to a fixed executor of this size and the poller
         * waits for the whole batch before returning, so the fixed-delay schedule
         * stays bounded and passes cannot pile up.
         *
         * The shared limits are the model provider (its sustained request rate and
         * quota) and the database connection pool. Keep
         * concurrency x worker-instances below the pool size and at or under the
         * provider's sustained rate. A sensible single-instance start is 4, with
         * batch-size at least concurrency; multiple worker instances are already
         * safe because a claim is an optimistic update on the entity version.
         */
        val concurrency: Int = 1,
        val maxAttempts: Int = 5,
        val staleRunSeconds: Long = 900,
        val pollIntervalMs: Long = 15000,
        val retryBackoffSeconds: Long = 60,
        /**
         * H2 static default: when true the worker claims nothing, so autonomous
         * generation pauses without a redeploy. The runtime override is the
         * `content_worker_paused` policy key (see
         * [ModerationPolicyService.contentWorkerPaused]); this value is the
         * fallback when that key is absent or malformed.
         */
        val paused: Boolean = false,
        /**
         * H2 static default: which job sources the worker may claim. The runtime
         * override is the `content_worker_sources` policy key (a JSON array of
         * strings; see [ModerationPolicyService.contentWorkerSources]); this value
         * is the fallback when that key is absent or malformed.
         */
        val sources: List<String> = GenerationJobSource.ALL,
    )

    /**
     * Phase 7.5b-1 Tier 0 curriculum seeding. When [seedOnStartup] is true the
     * CurriculumSeedBootstrap runs the deterministic catalogue seeder once the
     * application is ready. Off by default so tests and production never seed
     * implicitly.
     */
    data class Curriculum(
        val seedOnStartup: Boolean = false,
    )

    /**
     * Phase 7.5e Tier 1 batch producer. When [runOnStartup] is true the
     * ApplicationReadyEvent bootstrap enqueues one generation job per Tier 0 topic
     * x task type through the durable queue; the worker drains it. Default off so
     * tests and production never enqueue implicitly. The same settings describe the
     * admin batch call's defaults.
     */
    data class Batch(
        val runOnStartup: Boolean = false,
        val gradeLevel: String = "Grade 4",
        val subject: String? = null,
        val taskTypes: List<String> = listOf("NOTES", "QUIZ"),
        val language: String = "en",
        val standardVersion: String = "v1",
        val limit: Int = 50,
    )

    /**
     * Phase 7.5 supervisor task loop. The loop runs generate -> validate -> revise
     * up to [maxIterations], stopping at a unit with no BLOCKER findings or when
     * the accumulated provider cost reaches [maxCostMicros] (0 disables the cost
     * ceiling). maxIterations = 1 is the previous single-shot behaviour.
     */
    data class Loop(
        val maxIterations: Int = 1,
        val maxCostMicros: Long = 0,
    )

    /**
     * Phase 7.5 LLM critic. When enabled, the supervisor loop critiques each unit
     * and auto-approval refuses a unit whose score is missing or below [minScore].
     * Off by default so no extra model call is made until it is validated.
     */
    data class Critique(
        val enabled: Boolean = false,
        val minScore: Double = 0.8,
    )

    /**
     * Capture retention. Generated content is served on demand from the content
     * cache (content_units), never stored as a rendered document, so the only
     * unbounded growth is the observability capture: agent_runs plus their
     * model_calls/tool_calls. [captureDays] bounds it (the sweep removes the child
     * rows first, then the runs); 0 keeps them forever.
     */
    data class Retention(
        val captureDays: Long = 90,
        /** Rejected review content is hidden immediately and purged after this many days. */
        val rejectedDays: Long = 7,
    )
}
