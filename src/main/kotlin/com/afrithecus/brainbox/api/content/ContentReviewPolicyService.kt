package com.afrithecus.brainbox.api.content

import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.content.entity.ContentReviewPolicyEntity
import com.afrithecus.brainbox.api.content.repository.ContentReviewPolicyRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.util.UUID

/** The effective review trigger and publication authority for one unit/task type. */
data class EffectiveReviewPolicy(
    val sourcePolicyId: UUID?,
    val scopeKind: String,
    val scopeValue: String,
    val requireHumanReview: Boolean,
    val autoApproveEnabled: Boolean,
    val minValidatorScore: Double,
    val minQuestions: Int,
    val minCriticConfidence: Double,
    val answerKeyMinAgreement: Double,
    val auditSamplePercent: Double,
    val quorumRequired: Int,
    val reviewerRoles: List<String>,
    val publishAuthority: String,
)

/**
 * Resolves review triggers from the most specific policy to the global one.
 * ModerationPolicyService remains the fallback for deployments that never wrote a
 * content_review_policies row.
 */
@Service
class ContentReviewPolicyService(
    private val repository: ContentReviewPolicyRepository,
    private val moderationPolicy: ModerationPolicyService,
    private val mapper: ObjectMapper,
) {
    @Transactional(readOnly = true)
    fun effective(taskType: String?, subject: String?, gradeLevel: String?): EffectiveReviewPolicy {
        val all = repository.findAllByOrderByScopeKindAscScopeValueAsc()
        val matched = all.firstOrNull { it.scopeKind == SCOPE_TASK_TYPE && it.scopeValue.equals(taskType.orEmpty(), true) }
            ?: all.firstOrNull { it.scopeKind == SCOPE_SUBJECT && it.scopeValue.equals(subject.orEmpty(), true) }
            ?: all.firstOrNull { it.scopeKind == SCOPE_GRADE && it.scopeValue.equals(gradeLevel.orEmpty(), true) }
            ?: all.firstOrNull { it.scopeKind == SCOPE_GLOBAL }
        return if (matched == null) {
            EffectiveReviewPolicy(
                sourcePolicyId = null,
                scopeKind = SCOPE_GLOBAL,
                scopeValue = "",
                requireHumanReview = false,
                autoApproveEnabled = moderationPolicy.autoApproveEnabled(),
                minValidatorScore = moderationPolicy.autoApproveMinValidatorScore(),
                minQuestions = moderationPolicy.autoApproveMinQuestions(),
                minCriticConfidence = moderationPolicy.autoApproveMinCriticConfidence(),
                answerKeyMinAgreement = moderationPolicy.answerKeyMinAgreement(),
                auditSamplePercent = moderationPolicy.autoApproveAuditSamplePercent(),
                quorumRequired = moderationPolicy.quorumRequired(),
                reviewerRoles = emptyList(),
                publishAuthority = "AUTO",
            )
        } else {
            EffectiveReviewPolicy(
                sourcePolicyId = matched.id,
                scopeKind = matched.scopeKind,
                scopeValue = matched.scopeValue,
                requireHumanReview = matched.requireHumanReview,
                autoApproveEnabled = matched.autoApproveEnabled,
                minValidatorScore = matched.minValidatorScore,
                minQuestions = matched.minQuestions,
                minCriticConfidence = matched.minCriticConfidence,
                answerKeyMinAgreement = matched.answerKeyMinAgreement,
                auditSamplePercent = matched.auditSamplePercent,
                quorumRequired = matched.quorumRequired,
                reviewerRoles = parseList(matched.reviewerRoles),
                publishAuthority = matched.publishAuthority.uppercase(),
            )
        }
    }

    @Transactional(readOnly = true)
    fun list(): List<ContentReviewPolicyEntity> = repository.findAllByOrderByScopeKindAscScopeValueAsc()

    @Transactional(readOnly = true)
    fun get(scopeKind: String, scopeValue: String): ContentReviewPolicyEntity =
        repository.findByScopeKindAndScopeValue(normalizeKind(scopeKind), normalizeValue(scopeValue))
            ?: throw notFound("Review policy not found")

    @Transactional
    fun upsert(
        scopeKind: String,
        scopeValue: String,
        request: ContentReviewPolicyRequest,
        actorId: UUID?,
    ): ContentReviewPolicyEntity {
        val kind = normalizeKind(scopeKind)
        val value = normalizeValue(scopeValue)
        if (kind != SCOPE_GLOBAL && value.isBlank()) throw invalidArgument("scopeValue is required for $kind")
        if (kind == SCOPE_GLOBAL && value.isNotBlank()) throw invalidArgument("GLOBAL policy cannot carry a scopeValue")
        validate(request)
        val entity = repository.findByScopeKindAndScopeValue(kind, value) ?: ContentReviewPolicyEntity().apply {
            this.scopeKind = kind
            this.scopeValue = value
            this.createdBy = actorId
        }
        entity.requireHumanReview = request.requireHumanReview
        entity.autoApproveEnabled = request.autoApproveEnabled
        entity.minValidatorScore = request.minValidatorScore
        entity.minQuestions = request.minQuestions
        entity.minCriticConfidence = request.minCriticConfidence
        entity.answerKeyMinAgreement = request.answerKeyMinAgreement
        entity.auditSamplePercent = request.auditSamplePercent
        entity.quorumRequired = request.quorumRequired
        entity.reviewerRoles = mapper.writeValueAsString(request.reviewerRoles.map { it.uppercase() }.distinct())
        entity.publishAuthority = request.publishAuthority.uppercase()
        entity.updatedBy = actorId
        return repository.save(entity)
    }

    @Transactional
    fun delete(scopeKind: String, scopeValue: String) {
        val entity = get(scopeKind, scopeValue)
        repository.delete(entity)
    }

    private fun validate(request: ContentReviewPolicyRequest) {
        if (request.minValidatorScore !in 0.0..1.0) throw invalidArgument("minValidatorScore must be 0..1")
        if (request.minCriticConfidence !in 0.0..1.0) throw invalidArgument("minCriticConfidence must be 0..1")
        if (request.answerKeyMinAgreement !in 0.0..1.0) throw invalidArgument("answerKeyMinAgreement must be 0..1")
        if (request.auditSamplePercent !in 0.0..100.0) throw invalidArgument("auditSamplePercent must be 0..100")
        if (request.minQuestions < 0) throw invalidArgument("minQuestions must be zero or positive")
        if (request.quorumRequired < 1) throw invalidArgument("quorumRequired must be at least 1")
        if (request.publishAuthority.uppercase() !in setOf("AUTO", "HUMAN", "QUORUM")) {
            throw invalidArgument("publishAuthority must be AUTO, HUMAN or QUORUM")
        }
    }

    private fun normalizeKind(raw: String): String {
        val kind = raw.trim().uppercase()
        if (kind !in setOf(SCOPE_GLOBAL, SCOPE_TASK_TYPE, SCOPE_SUBJECT, SCOPE_GRADE)) {
            throw invalidArgument("scopeKind must be GLOBAL, TASK_TYPE, SUBJECT or GRADE")
        }
        return kind
    }

    private fun normalizeValue(raw: String): String = raw.trim()

    private fun parseList(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { mapper.readValue(raw, Array<String>::class.java).toList() }.getOrElse { emptyList() }
    }

    companion object {
        const val SCOPE_GLOBAL = "GLOBAL"
        const val SCOPE_TASK_TYPE = "TASK_TYPE"
        const val SCOPE_SUBJECT = "SUBJECT"
        const val SCOPE_GRADE = "GRADE"
    }
}

data class ContentReviewPolicyRequest(
    val requireHumanReview: Boolean = false,
    val autoApproveEnabled: Boolean = true,
    val minValidatorScore: Double = 1.0,
    val minQuestions: Int = 8,
    val minCriticConfidence: Double = 0.90,
    val answerKeyMinAgreement: Double = 1.0,
    val auditSamplePercent: Double = 2.0,
    val quorumRequired: Int = 2,
    val reviewerRoles: List<String> = emptyList(),
    val publishAuthority: String = "AUTO",
)
