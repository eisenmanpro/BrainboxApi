package com.afrithecus.brainbox.api.content.repository

import com.afrithecus.brainbox.api.content.entity.ContentGenerationBatchEntity
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant
import java.util.UUID

interface ContentGenerationBatchRepository : JpaRepository<ContentGenerationBatchEntity, UUID> {

    fun findAllByOrderByCreatedAtDesc(pageable: Pageable): List<ContentGenerationBatchEntity>

    @Query(
        "SELECT b FROM ContentGenerationBatchEntity b WHERE " +
            "(:status IS NULL OR b.status = :status) AND " +
            "(:source IS NULL OR b.source = :source) AND " +
            "(:gradeLevel IS NULL OR b.gradeLevel = :gradeLevel) AND " +
            "(:subject IS NULL OR LOWER(COALESCE(b.subject, '')) = LOWER(:subject)) AND " +
            "(:createdBy IS NULL OR b.createdBy = :createdBy) AND " +
            "(:after IS NULL OR b.createdAt > :after) " +
            "ORDER BY b.createdAt DESC"
    )
    fun search(
        @Param("status") status: String?,
        @Param("source") source: String?,
        @Param("gradeLevel") gradeLevel: String?,
        @Param("subject") subject: String?,
        @Param("createdBy") createdBy: UUID?,
        @Param("after") after: Instant?,
        pageable: Pageable,
    ): List<ContentGenerationBatchEntity>
}
