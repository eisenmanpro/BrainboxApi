package com.afrithecus.brainbox.api.content.repository

import com.afrithecus.brainbox.api.content.entity.ContentReviewPolicyEntity
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface ContentReviewPolicyRepository : JpaRepository<ContentReviewPolicyEntity, UUID> {

    fun findByScopeKindAndScopeValue(scopeKind: String, scopeValue: String): ContentReviewPolicyEntity?

    fun findAllByOrderByScopeKindAscScopeValueAsc(): List<ContentReviewPolicyEntity>
}
