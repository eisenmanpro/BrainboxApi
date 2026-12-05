package com.afrithecus.brainbox.api.contests

import com.afrithecus.brainbox.api.contests.entity.ContestEntity
import com.afrithecus.brainbox.api.contests.model.ContestStatus
import java.time.Instant

/** One status rule for the contest list, dashboard and detail. */
object ContestStatusPolicy {

    fun statusOf(contest: ContestEntity, now: Instant): ContestStatus = when {
        contest.finalisedAt != null -> ContestStatus.COMPLETED
        now.isBefore(contest.startTime) -> ContestStatus.UPCOMING
        now.isBefore(contest.endTime) -> ContestStatus.ONGOING
        else -> ContestStatus.COMPLETED
    }
}
