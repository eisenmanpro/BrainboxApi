package com.afrithecus.brainbox.api.content.repository

import com.afrithecus.brainbox.api.content.entity.ContentReviewDelegationEntity
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface ContentReviewDelegationRepository : JpaRepository<ContentReviewDelegationEntity, UUID> {

    fun findAllByDelegateUserIdOrderByCreatedAtDesc(delegateUserId: UUID): List<ContentReviewDelegationEntity>

    fun findAllBySchoolIdOrderByCreatedAtDesc(schoolId: UUID): List<ContentReviewDelegationEntity>

    fun findAllByOrderByCreatedAtDesc(): List<ContentReviewDelegationEntity>
}
