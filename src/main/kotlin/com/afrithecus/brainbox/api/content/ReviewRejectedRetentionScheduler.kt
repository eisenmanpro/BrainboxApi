package com.afrithecus.brainbox.api.content

import com.afrithecus.brainbox.api.content.repository.ContentUnitRepository
import com.afrithecus.brainbox.api.content.repository.ModerationOutcomeRepository
import com.afrithecus.brainbox.api.exams.repository.ExamRepository
import com.afrithecus.brainbox.api.learning.repository.LearningPostRepository
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * Rejected review content is hidden immediately but kept for a short audit window
 * so a reviewer can inspect or reverse the mistake. After
 * `app.content.retention.rejected-days` it is permanently deleted, including the
 * projected rows and the review/outcome history.
 */
@Component
class ReviewRejectedRetentionScheduler(
    private val units: ContentUnitRepository,
    private val posts: LearningPostRepository,
    private val exams: ExamRepository,
    private val outcomes: ModerationOutcomeRepository,
    private val reviewSurface: ReviewSurfaceService,
    private val properties: AppContentProperties,
    private val clock: Clock,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(initialDelay = 600_000, fixedDelay = 86_400_000)
    fun prune() {
        val days = properties.retention.rejectedDays
        if (days <= 0) return
        pruneBefore(clock.instant().minus(Duration.ofDays(days)))
    }

    @Transactional
    fun pruneBefore(cutoff: Instant) {
        var removed = 0
        units.findAllByReviewState(STATE_REJECTED)
            .filter { rejectedAt("UNIT", it.id, it.updatedAt) < cutoff }
            .forEach {
                reviewSurface.deleteAsSystem("UNIT", it.id)
                removed++
            }
        posts.findAllByReviewStateOrderByCreatedAtAsc(STATE_REJECTED)
            .filter { rejectedAt("MATERIAL", it.id, it.updatedAt) < cutoff }
            .forEach {
                reviewSurface.deleteAsSystem("MATERIAL", it.id)
                removed++
            }
        exams.findAllByReviewStateOrderByCreatedAtAsc(STATE_REJECTED)
            .filter { rejectedAt("EXAM", it.id, it.updatedAt) < cutoff }
            .forEach {
                reviewSurface.deleteAsSystem("EXAM", it.id)
                removed++
            }
        if (removed > 0) {
            log.info("purged {} rejected review items created before {}", removed, cutoff)
        }
    }

    private fun rejectedAt(contentType: String, contentId: UUID, fallback: Instant): Instant =
        outcomes.findFirstByContentTypeAndContentIdOrderByCreatedAtDesc(contentType, contentId)
            ?.decidedAt
            ?: fallback

    private companion object {
        const val STATE_REJECTED = "REJECTED"
    }
}
