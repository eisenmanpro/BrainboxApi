package com.afrithecus.brainbox.api.contests.repository

import com.afrithecus.brainbox.api.contests.entity.ContestSessionEntity
import com.afrithecus.brainbox.api.exams.model.SessionStatus
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.util.UUID

interface ContestSessionRepository : JpaRepository<ContestSessionEntity, UUID> {

    fun findByUserIdAndContestId(userId: UUID, contestId: UUID): ContestSessionEntity?

    fun findAllByStatus(status: SessionStatus): List<ContestSessionEntity>

    fun findAllByContestIdAndStatus(contestId: UUID, status: SessionStatus): List<ContestSessionEntity>

    /** Serialise submit/sync/sweep for one attempt so a retry cannot grade twice. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM ContestSessionEntity s WHERE s.id = :id")
    fun findByIdForUpdate(@Param("id") id: UUID): java.util.Optional<ContestSessionEntity>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM ContestSessionEntity s WHERE s.userId = :userId AND s.contestId = :contestId")
    fun findByUserIdAndContestIdForUpdate(
        @Param("userId") userId: UUID,
        @Param("contestId") contestId: UUID,
    ): ContestSessionEntity?
}
