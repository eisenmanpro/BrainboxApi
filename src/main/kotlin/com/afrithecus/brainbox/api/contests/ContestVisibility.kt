package com.afrithecus.brainbox.api.contests

import com.afrithecus.brainbox.api.common.domain.GradeNormalizer
import com.afrithecus.brainbox.api.contests.entity.ContestEntity
import com.afrithecus.brainbox.api.contests.model.ContestScope
import com.afrithecus.brainbox.api.identity.entity.UserEntity

/**
 * One visibility policy for every contest surface (learner list, detail, dashboard,
 * featured contest and social notes).
 *
 * A contest is grade-level. GLOBAL contests are visible to every school; SCHOOL and
 * SCHOOL_GRADE contests require the caller's school. Grades are compared with
 * [GradeNormalizer] so "Form 3" and "Grade 11" agree everywhere (the official 8-4-4 ->
 * CBC cohort map; Form 3 is not Grade 8).
 */
object ContestVisibility {

    fun visibleTo(user: UserEntity, contest: ContestEntity): Boolean {
        val sameSchool = when (contest.scope) {
            ContestScope.GLOBAL -> true
            ContestScope.SCHOOL, ContestScope.SCHOOL_GRADE ->
                user.schoolId != null && user.schoolId == contest.schoolId
        }
        if (!sameSchool) return false
        val contestGrade = contest.grade.trim()
        if (contestGrade.isEmpty()) return true
        // A learner with no known grade cannot be proven eligible; never leak a grade contest.
        val userGrade = user.gradeLevel?.trim()
        if (userGrade.isNullOrEmpty()) return false
        return GradeNormalizer.sameGrade(contestGrade, userGrade)
    }
}
