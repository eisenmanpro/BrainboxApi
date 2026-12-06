package com.afrithecus.brainbox.api.content.entity

import com.afrithecus.brainbox.api.common.jpa.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.util.UUID

/** Review trigger and publication authority for one scope. */
@Entity
@Table(name = "content_review_policies")
class ContentReviewPolicyEntity : BaseEntity() {

    /** GLOBAL, TASK_TYPE, SUBJECT or GRADE. */
    @Column(name = "scope_kind", nullable = false, length = 16)
    var scopeKind: String = "GLOBAL"

    @Column(name = "scope_value", nullable = false, length = 128)
    var scopeValue: String = ""

    @Column(name = "require_human_review", nullable = false)
    var requireHumanReview: Boolean = false

    @Column(name = "auto_approve_enabled", nullable = false)
    var autoApproveEnabled: Boolean = true

    @Column(name = "min_validator_score", nullable = false)
    var minValidatorScore: Double = 1.0

    @Column(name = "min_questions", nullable = false)
    var minQuestions: Int = 8

    @Column(name = "min_critic_confidence", nullable = false)
    var minCriticConfidence: Double = 0.90

    @Column(name = "answer_key_min_agreement", nullable = false)
    var answerKeyMinAgreement: Double = 1.0

    @Column(name = "audit_sample_percent", nullable = false)
    var auditSamplePercent: Double = 2.0

    @Column(name = "quorum_required", nullable = false)
    var quorumRequired: Int = 2

    /** JSON array of roles allowed to review this scope. */
    @Column(name = "reviewer_roles", nullable = false, columnDefinition = "text")
    var reviewerRoles: String = "[]"

    /** AUTO, HUMAN or QUORUM. */
    @Column(name = "publish_authority", nullable = false, length = 16)
    var publishAuthority: String = "AUTO"

    @Column(name = "created_by")
    var createdBy: UUID? = null

    @Column(name = "updated_by")
    var updatedBy: UUID? = null
}
