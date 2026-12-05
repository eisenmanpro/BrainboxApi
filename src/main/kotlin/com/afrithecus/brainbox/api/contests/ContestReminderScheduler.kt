package com.afrithecus.brainbox.api.contests

import com.afrithecus.brainbox.api.contests.model.ContestLifecycle
import com.afrithecus.brainbox.api.contests.repository.ContestRegistrationRepository
import com.afrithecus.brainbox.api.contests.repository.ContestRepository
import com.afrithecus.brainbox.api.notification.NotificationService
import com.afrithecus.brainbox.api.notification.model.NotificationType
import com.afrithecus.brainbox.api.notification.model.NotificationUrgency
import com.afrithecus.brainbox.api.profile.repository.UserSettingsRepository
import org.slf4j.LoggerFactory
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration

/**
 * Sends the "starting soon" reminder for registered learners. The user setting
 * [com.afrithecus.brainbox.api.profile.entity.UserSettingsEntity.pushContestReminders] gates the
 * push; the in-app row remains because the setting is explicitly a push preference.
 *
 * The dedupe key makes the sweep idempotent across scheduler ticks.
 */
@Component
class ContestReminderScheduler(
    private val contests: ContestRepository,
    private val registrations: ContestRegistrationRepository,
    private val notifications: NotificationService,
    private val userSettings: UserSettingsRepository,
    private val clock: Clock,
) {

    @Scheduled(
        initialDelayString = "\${app.contests.reminder-initial-delay-ms:60000}",
        fixedDelayString = "\${app.contests.reminder-interval-ms:60000}",
    )
    fun sendStartingSoon() {
        val now = clock.instant()
        val windowEnd = now.plus(REMINDER_WINDOW)
        val due = contests.findAllByLifecycleAndStartTimeBetween(ContestLifecycle.PUBLISHED, now, windowEnd)
        due.forEach { contest ->
            val minutes = Duration.between(now, contest.startTime).toMinutes().toInt().coerceAtLeast(0)
            val whenText = if (minutes <= 0) "starts now" else
                "starts in $minutes minute" + (if (minutes == 1) "" else "s")
            registrations.findAllByContestId(contest.id).forEach { registration ->
                val settings = userSettings.findByUserId(registration.studentId)
                runCatching {
                    notifications.notifyUser(
                        userId = registration.studentId,
                        title = "Contest starts soon",
                        message = contest.title + " " + whenText + ".",
                        type = NotificationType.SYSTEM,
                        urgency = NotificationUrgency.NORMAL,
                        actionRoute = "contest_detail/" + contest.id,
                        actionLabel = "Open contest",
                        metadata = mapOf(
                            "kind" to "contest_starting_soon",
                            "contestId" to contest.id.toString(),
                            "title" to contest.title,
                            "minutesLeft" to minutes.toString(),
                        ),
                        dedupeKey = "contest_reminder:" + contest.id + ":" + registration.studentId,
                        pushEligible = settings?.pushContestReminders != false,
                    )
                }.onFailure {
                    log.warn("Contest reminder failed for contest {} user {}", contest.id, registration.studentId, it)
                }
            }
        }
    }

    private companion object {
        val REMINDER_WINDOW: Duration = Duration.ofMinutes(30)
        val log = LoggerFactory.getLogger(ContestReminderScheduler::class.java)
    }
}
