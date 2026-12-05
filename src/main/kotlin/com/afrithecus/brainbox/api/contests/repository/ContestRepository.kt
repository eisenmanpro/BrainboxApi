package com.afrithecus.brainbox.api.contests.repository

import com.afrithecus.brainbox.api.contests.entity.ContestEntity
import com.afrithecus.brainbox.api.contests.model.ContestLifecycle
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant
import java.util.UUID

interface ContestRepository : JpaRepository<ContestEntity, UUID> {

    fun findAllByLifecycle(lifecycle: ContestLifecycle): List<ContestEntity>

    fun findAllByCreatedByOrderByStartTimeDesc(createdBy: UUID): List<ContestEntity>

    fun findAllBySchoolIdOrderByStartTimeDesc(schoolId: UUID): List<ContestEntity>

    fun findAllByLifecycleAndStartTimeBetween(
        lifecycle: ContestLifecycle,
        from: Instant,
        to: Instant,
    ): List<ContestEntity>

    /**
     * Pessimistic row lock used by registration: the capacity check and the insert
     * must observe the same seat count or a capped contest can be oversubscribed.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT c FROM ContestEntity c WHERE c.id = :id")
    fun findByIdForUpdate(@Param("id") id: UUID): java.util.Optional<ContestEntity>
}
