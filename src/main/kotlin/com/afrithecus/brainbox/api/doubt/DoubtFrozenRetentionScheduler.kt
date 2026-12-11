package com.afrithecus.brainbox.api.doubt

import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * Owns the frozen-question retention clock: a question frozen by a teacher is
 * hard-deleted after [DoubtService.FROZEN_RETENTION_DAYS] days. The client only
 * displays the note; the server is the authority.
 */
@Component
class DoubtFrozenRetentionScheduler(private val service: DoubtService) {

    private val log = LoggerFactory.getLogger(DoubtFrozenRetentionScheduler::class.java)

    @Scheduled(fixedDelayString = "\${app.doubt.frozen-retention-scan-ms:3600000}")
    fun purgeExpired() {
        val removed = service.purgeExpiredFrozen()
        if (removed > 0) log.info("Purged {} doubt question(s) past the frozen retention window", removed)
    }
}
