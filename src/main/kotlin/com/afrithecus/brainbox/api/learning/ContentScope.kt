package com.afrithecus.brainbox.api.learning

import com.afrithecus.brainbox.api.common.domain.GradeNormalizer
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.learning.model.LearningScope
import com.afrithecus.brainbox.api.learning.model.MaterialVisibility
import java.util.UUID

/** Content-scope rules shared by posts and readable files (doc 03 §1.2). */
object ContentScope {

    /**
     * Visibility is evaluated first. PRIVATE is author-only in the library; a
     * learner reaches a private material through an assignment grant, which is a
     * separate access path from this library read filter.
     *
     * The legacy scope fields stay in the signature so old rows created before the
     * visibility column still resolve sensibly.
     */
    fun isVisible(
        visibility: MaterialVisibility?,
        scope: LearningScope,
        schoolId: UUID?,
        gradeLevel: String?,
        teacherId: UUID?,
        user: UserEntity,
    ): Boolean = when (visibility ?: MaterialVisibility.fromScope(scope)) {
        MaterialVisibility.GLOBAL -> true
        MaterialVisibility.SCHOOL ->
            sameSchool(schoolId, user) && gradeMatches(gradeLevel, user.gradeLevel)
        MaterialVisibility.GRADE ->
            sameSchool(schoolId, user) && gradeMatches(gradeLevel, user.gradeLevel)
        MaterialVisibility.PRIVATE ->
            isAuthor(teacherId, user)
    }

    private fun isAuthor(teacherId: UUID?, user: UserEntity): Boolean =
        teacherId != null && teacherId == user.id

    private fun sameSchool(schoolId: UUID?, user: UserEntity): Boolean =
        user.schoolId != null && schoolId != null && schoolId == user.schoolId

    private fun gradeMatches(required: String?, userGrade: String?): Boolean =
        required == null || GradeNormalizer.sameGrade(required, userGrade)
}
