package com.afrithecus.brainbox.api.cbcratings.repository

import com.afrithecus.brainbox.api.cbcratings.entity.CbcRatingEntity
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface CbcRatingRepository : JpaRepository<CbcRatingEntity, UUID> {

    fun findByStudentIdAndStrandCodeAndTerm(
        studentId: UUID,
        strandCode: String,
        term: String,
    ): CbcRatingEntity?

    fun findAllByStudentIdAndTermOrderByStrandCodeAsc(studentId: UUID, term: String): List<CbcRatingEntity>

    fun findAllByStudentIdInAndTerm(studentIds: Collection<UUID>, term: String): List<CbcRatingEntity>

    /** Term aliases: a report may ask for "Term 2 2026" while seed/legacy rows store TERM_2. */
    fun findAllByStudentIdAndTermInOrderByStrandCodeAsc(studentId: UUID, terms: Collection<String>): List<CbcRatingEntity>

    fun findAllByStudentIdInAndTermIn(studentIds: Collection<UUID>, terms: Collection<String>): List<CbcRatingEntity>

    fun findAllByStudentIdIn(studentIds: Collection<UUID>): List<CbcRatingEntity>

    fun findAllByStudentIdInAndStrandCode(
        studentIds: Collection<UUID>,
        strandCode: String,
    ): List<CbcRatingEntity>

    fun findAllByStudentIdOrderByRatedAtDesc(studentId: UUID): List<CbcRatingEntity>
}
