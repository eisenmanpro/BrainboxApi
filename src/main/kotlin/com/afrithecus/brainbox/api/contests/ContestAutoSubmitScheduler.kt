package com.afrithecus.brainbox.api.contests

import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * Grades contest attempts that were still open when the window closed (learner lost the
 * connection, closed the app at the final second, or simply never pressed Submit).
 *
 * Without this a stored answer sheet is stranded forever and the learner sees no result.
 * The grace window in [ContestGradingService] means a live client still gets a chance to
 * submit first; the sweep only touches attempts older than the window plus grace.
 */
@Component
class ContestAutoSubmitScheduler(private val sessions: ContestSessionService) {

    @Scheduled(
        initialDelayString = "\${app.contests.auto-submit-initial-delay-ms:60000}",
        fixedDelayString = "\${app.contests.auto-submit-interval-ms:60000}",
    )
    fun sweep() {
        val graded = runCatching { sessions.autoSubmitExpired() }.getOrElse {
            log.warn("Contest auto-submit sweep failed", it)
            return
        }
        if (graded > 0) log.info("Contest auto-submit graded {} attempt(s)", graded)
    }

    private companion object {
        val log = LoggerFactory.getLogger(ContestAutoSubmitScheduler::class.java)
    }
}
