package com.afrithecus.brainbox.api.exams.repository

import com.afrithecus.brainbox.api.exams.entity.ExamEntity
import com.afrithecus.brainbox.api.exams.model.ExamScope
import com.afrithecus.brainbox.api.exams.model.ExamStatus
import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface ExamRepository : JpaRepository<ExamEntity, UUID> {

    fun findAllByReviewStateOrderByCreatedAtAsc(reviewState: String): List<ExamEntity>


    fun findAllByStatus(status: ExamStatus): List<ExamEntity>

    fun findAllByStatusAndSubjectIgnoreCase(status: ExamStatus, subject: String): List<ExamEntity>

    fun findByClientId(clientId: String): ExamEntity?

    fun findAllByCreatedByOrderByCreatedAtDesc(createdBy: UUID): List<ExamEntity>

    /** Exams authored for one class (GB-04's class-scoped exam-submission read). */
    fun findAllByClassId(classId: UUID): List<ExamEntity>

    /** School-scoped exams (classId null) for a grade's strand rollup. */
    fun findAllBySchoolIdAndStatus(schoolId: UUID, status: ExamStatus): List<ExamEntity>

    /** Personal practice papers belong to exactly one learner (§B7). */
    fun findAllByOwnerUserIdAndScopeOrderByCreatedAtDesc(
        ownerUserId: UUID,
        scope: ExamScope,
    ): List<ExamEntity>

    fun findAllByRelatedMaterialIdAndStatus(relatedMaterialId: String, status: ExamStatus): List<ExamEntity>

    fun findAllByRelatedMaterialId(relatedMaterialId: String): List<ExamEntity>
}
