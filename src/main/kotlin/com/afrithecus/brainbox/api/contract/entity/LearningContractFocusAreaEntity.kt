package com.afrithecus.brainbox.api.contract.entity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.util.UUID

/**
 * One subject (optionally one CBC strand) a learning contract focuses on.
 *
 * A child table rather than JSON: the contract list filters on subject/strand and
 * the evidence rollup joins on the same codes, so both need an index. A row with a
 * null [strandCode] means the whole subject is in focus.
 */
@Entity
@Table(name = "learning_contract_focus_areas")
class LearningContractFocusAreaEntity {

    @Id
    @Column(nullable = false, updatable = false)
    var id: UUID = UUID.randomUUID()

    @Column(name = "contract_id", nullable = false)
    var contractId: UUID = UUID.randomUUID()

    @Column(name = "subject_code", nullable = false, length = 32)
    var subjectCode: String = ""

    @Column(name = "subject_name", nullable = false, length = 128)
    var subjectName: String = ""

    @Column(name = "strand_code", length = 64)
    var strandCode: String? = null

    @Column(name = "strand_name", length = 160)
    var strandName: String? = null

    @Column(name = "sort_order", nullable = false)
    var sortOrder: Int = 0
}
