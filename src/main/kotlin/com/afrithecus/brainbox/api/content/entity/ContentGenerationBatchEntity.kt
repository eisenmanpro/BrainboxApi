package com.afrithecus.brainbox.api.content.entity

import com.afrithecus.brainbox.api.common.jpa.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/** One admin-triggered or scheduled generation batch. */
@Entity
@Table(name = "content_generation_batches")
class ContentGenerationBatchEntity : BaseEntity() {

    @Column(name = "created_by")
    var createdBy: UUID? = null

    @Column(name = "schedule_id")
    var scheduleId: UUID? = null

    @Column(nullable = false, length = 16)
    var source: String = "BATCH"

    @Column(name = "grade_level", nullable = false, length = 32)
    var gradeLevel: String = ""

    @Column(length = 128)
    var subject: String? = null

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

    @Column(nullable = false, length = 16)
    var status: String = "RUNNING"

    @Column(name = "summary_json", columnDefinition = "text")
    var summaryJson: String? = null

    @Column(name = "approved_by")
    var approvedBy: UUID? = null

    @Column(name = "approved_at")
    var approvedAt: Instant? = null

    @Column(name = "published_by")
    var publishedBy: UUID? = null

    @Column(name = "published_at")
    var publishedAt: Instant? = null
}
