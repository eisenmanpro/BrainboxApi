package com.afrithecus.brainbox.api.content.entity

import com.afrithecus.brainbox.api.common.jpa.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/**
 * An explicit grant that lets [delegateUserId] review content outside their own
 * school or generation history. The scope mirrors [com.afrithecus.brainbox.api.learning.model.LearningScope]:
 * GLOBAL delegates platform-wide review, SCHOOL delegates a named school's scoped
 * content. Subject and grade narrow the grant further; null means "any".
 *
 * A delegation never grants publication authority by itself: it only widens the
 * queue and decision surface. The effective review policy still owns quorum and
 * publish authority.
 */
@Entity
@Table(name = "content_review_delegations")
class ContentReviewDelegationEntity : BaseEntity() {

    @Column(name = "delegate_user_id", nullable = false)
    var delegateUserId: UUID = UUID.randomUUID()

    /** GLOBAL or SCHOOL. */
    @Column(nullable = false, length = 24)
    var scope: String = "SCHOOL"

    @Column(name = "school_id")
    var schoolId: UUID? = null

    @Column(length = 64)
    var subject: String? = null

    @Column(name = "grade_level", length = 32)
    var gradeLevel: String? = null

    @Column(name = "granted_by")
    var grantedBy: UUID? = null

    @Column(name = "expires_at")
    var expiresAt: Instant? = null
}
