package com.afrithecus.brainbox.api.content.entity

import com.afrithecus.brainbox.api.common.jpa.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/** One-off or recurring platform generation schedule. */
@Entity
@Table(name = "content_generation_schedules")
class ContentGenerationScheduleEntity : BaseEntity() {

    @Column(nullable = false, length = 160)
    var name: String = ""

    @Column(nullable = false)
    var enabled: Boolean = true

    @Column(name = "run_at")
    var runAt: Instant? = null

    @Column(length = 120)
    var cron: String? = null

    @Column(name = "time_zone", nullable = false, length = 64)
    var timeZone: String = "UTC"

    /** JSON array of grade levels. */
    @Column(name = "grade_levels", nullable = false, columnDefinition = "text")
    var gradeLevels: String = "[]"

    /** JSON array of subjects; null/empty means every subject. */
    @Column(columnDefinition = "text")
    var subjects: String? = null

    /** JSON array of task types. */
    @Column(name = "task_types", nullable = false, columnDefinition = "text")
    var taskTypes: String = "[]"

    @Column(name = "batch_size", nullable = false)
    var batchSize: Int = 50

    @Column(name = "practice_papers", nullable = false)
    var practicePapers: Int = 1

    @Column(nullable = false, length = 8)
    var language: String = "en"

    @Column(name = "standard_version", nullable = false, length = 32)
    var standardVersion: String = "v1"

    @Column(nullable = false, length = 24)
    var scope: String = "GLOBAL"

    @Column(name = "review_policy_id")
    var reviewPolicyId: UUID? = null

    @Column(name = "publish_authority", nullable = false, length = 16)
    var publishAuthority: String = "AUTO"

    @Column(name = "created_by")
    var createdBy: UUID? = null

    @Column(name = "updated_by")
    var updatedBy: UUID? = null

    @Column(name = "last_run_at")
    var lastRunAt: Instant? = null

    @Column(name = "next_run_at")
    var nextRunAt: Instant? = null

    @Column(name = "last_batch_id")
    var lastBatchId: UUID? = null

    @Column(name = "last_summary_json", columnDefinition = "text")
    var lastSummaryJson: String? = null
}
