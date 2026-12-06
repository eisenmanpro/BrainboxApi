package com.afrithecus.brainbox.api.content

import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** Polls due generation schedules and enqueues their batches. */
@Component
class ContentGenerationScheduleScheduler(
    private val control: AdminContentControlService,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(fixedDelayString = "\${app.content.schedules.poll-interval-ms:60000}")
    fun runDue() {
        try {
            val count = control.executeDueSchedules()
            if (count > 0) log.info("generation scheduler enqueued {} due schedule(s)", count)
        } catch (failure: Exception) {
            // A scheduler failure must never kill the poller.
            log.warn("generation scheduler pass failed: {}", failure.message)
        }
    }
}
