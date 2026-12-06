package com.afrithecus.brainbox.api.content

import com.afrithecus.brainbox.api.common.error.forbidden
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.content.entity.ContentReviewDelegationEntity
import com.afrithecus.brainbox.api.content.entity.ContentUnitEntity
import com.afrithecus.brainbox.api.content.repository.ContentReviewDelegationRepository
import com.afrithecus.brainbox.api.content.web.ReviewDelegationPayload
import com.afrithecus.brainbox.api.content.web.ReviewDelegationRequest
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.model.SubRole
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * Explicit review delegations. A platform admin can widen a teacher's review
 * surface to a named school (with optional subject/grade narrowing); a school
 * ICT admin can do the same only inside their own school. The grant never changes
 * the review policy: it only makes the unit visible and decidable.
 */
@Service
class ReviewDelegationService(
    private val delegations: ContentReviewDelegationRepository,
    private val users: UserRepository,
    private val clock: Clock,
) {

    @Transactional(readOnly = true)
    fun list(actor: UserEntity): List<ReviewDelegationPayload> {
        val rows = when {
            isPlatformAdmin(actor) -> delegations.findAllByOrderByCreatedAtDesc()
            isSchoolAdmin(actor) && actor.schoolId != null ->
                delegations.findAllBySchoolIdOrderByCreatedAtDesc(actor.schoolId!!)
            else -> throw forbidden("Only an admin can manage review delegations")
        }
        return rows.map { it.toPayload() }
    }

    @Transactional
    fun create(actor: UserEntity, request: ReviewDelegationRequest): ReviewDelegationPayload {
        val scope = request.scope.trim().uppercase()
        if (scope !in setOf(SCOPE_GLOBAL, SCOPE_SCHOOL)) {
            throw invalidArgument("scope must be GLOBAL or SCHOOL")
        }
        val delegate = users.findById(parseUuid(request.delegateUserId, "delegateUserId"))
            .orElseThrow { notFound("Delegate user not found") }
        if (delegate.role != Role.TEACHER || !delegate.isActive) {
            throw invalidArgument("The delegate must be an active teacher")
        }
        val schoolId = request.schoolId?.trim()?.takeIf { it.isNotEmpty() }?.let { parseUuid(it, "schoolId") }
        if (scope == SCOPE_GLOBAL) {
            if (!isPlatformAdmin(actor)) throw forbidden("Only a platform admin can delegate platform-wide review")
            if (schoolId != null) throw invalidArgument("A GLOBAL delegation cannot name a school")
        } else {
            if (schoolId == null) throw invalidArgument("A SCHOOL delegation needs a schoolId")
            if (!isPlatformAdmin(actor)) {
                if (!isSchoolAdmin(actor) || actor.schoolId != schoolId) {
                    throw forbidden("A school admin can only delegate review inside their own school")
                }
            }
        }
        val expiresAt = request.expiresAt?.let { Instant.ofEpochMilli(it) }
        if (expiresAt != null && !expiresAt.isAfter(clock.instant())) {
            throw invalidArgument("expiresAt must be in the future")
        }
        val entity = ContentReviewDelegationEntity().apply {
            delegateUserId = delegate.id
            this.scope = scope
            this.schoolId = schoolId
            subject = request.subject?.trim()?.takeIf { it.isNotEmpty() }
            gradeLevel = request.gradeLevel?.trim()?.takeIf { it.isNotEmpty() }
            grantedBy = actor.id
            this.expiresAt = expiresAt
        }
        return delegations.save(entity).toPayload()
    }

    @Transactional
    fun delete(actor: UserEntity, id: UUID) {
        val row = delegations.findById(id).orElseThrow { notFound("Review delegation not found") }
        if (!isPlatformAdmin(actor)) {
            if (!isSchoolAdmin(actor) || row.schoolId == null || row.schoolId != actor.schoolId) {
                throw forbidden("A school admin can only remove delegations inside their own school")
            }
        }
        delegations.delete(row)
    }

    /** Active delegations that apply to [unit], used by the item/decision guard. */
    @Transactional(readOnly = true)
    fun matching(actor: UserEntity, unit: ContentUnitEntity): List<ContentReviewDelegationEntity> =
        activeFor(actor).filter { appliesTo(it, unit.scope.name, unit.schoolId, unit.subject, unit.gradeLevel) }

    /** Every non-expired delegation for the actor, used by the queue builder. */
    @Transactional(readOnly = true)
    fun activeFor(actor: UserEntity): List<ContentReviewDelegationEntity> {
        if (actor.role == Role.ADMIN) return emptyList()
        val now = clock.instant()
        return delegations.findAllByDelegateUserIdOrderByCreatedAtDesc(actor.id)
            .filter { it.expiresAt == null || it.expiresAt!!.isAfter(now) }
    }

    fun appliesTo(
        delegation: ContentReviewDelegationEntity,
        scope: String,
        schoolId: UUID?,
        subject: String?,
        gradeLevel: String?,
    ): Boolean {
        val scopeMatch = when (delegation.scope) {
            SCOPE_GLOBAL -> scope == SCOPE_GLOBAL
            SCOPE_SCHOOL -> scope != SCOPE_GLOBAL && schoolId != null && schoolId == delegation.schoolId
            else -> false
        }
        if (!scopeMatch) return false
        if (!delegation.subject.isNullOrBlank() && !delegation.subject.equals(subject, ignoreCase = true)) return false
        if (!delegation.gradeLevel.isNullOrBlank() && !delegation.gradeLevel.equals(gradeLevel, ignoreCase = true)) return false
        return true
    }

    private fun ContentReviewDelegationEntity.toPayload() = ReviewDelegationPayload(
        id = id.toString(),
        delegateUserId = delegateUserId.toString(),
        delegateName = users.findById(delegateUserId).map { it.name }.orElse(null),
        scope = scope,
        schoolId = schoolId?.toString(),
        subject = subject,
        gradeLevel = gradeLevel,
        grantedBy = grantedBy?.toString(),
        expiresAt = expiresAt?.toEpochMilli(),
        active = expiresAt == null || expiresAt!!.isAfter(clock.instant()),
        createdAt = createdAt.toEpochMilli(),
    )

    private fun parseUuid(raw: String?, field: String): UUID =
        raw?.trim()?.takeIf { it.isNotEmpty() }?.let {
            runCatching { UUID.fromString(it) }.getOrElse { throw invalidArgument("$field is not a UUID: $it") }
        } ?: throw invalidArgument("$field is required")

    private fun isPlatformAdmin(actor: UserEntity): Boolean = actor.role == Role.ADMIN

    private fun isSchoolAdmin(actor: UserEntity): Boolean =
        actor.role == Role.TEACHER && actor.subRole == SubRole.ICT_ADMIN

    companion object {
        const val SCOPE_GLOBAL = "GLOBAL"
        const val SCOPE_SCHOOL = "SCHOOL"
    }
}
