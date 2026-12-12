package com.afrithecus.brainbox.api.contract.entity

import com.afrithecus.brainbox.api.common.jpa.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table

/** A canonical contract template (doc 04 section 11.4). */
@Entity
@Table(name = "contract_templates")
class ContractTemplateEntity : BaseEntity() {

    @Column(nullable = false, length = 200)
    var title: String = ""

    @Column(nullable = false, columnDefinition = "text")
    var description: String = ""

    @Column(nullable = false, length = 64)
    var category: String = ""

    /** JSON array string of default commitments. */
    @Column(name = "default_commitments", columnDefinition = "text")
    var defaultCommitments: String? = null

    /** Focus metadata pre-fills the wizard; null means a general template. */
    @Column(name = "subject_code", length = 32)
    var subjectCode: String? = null

    @Column(name = "subject_name", length = 128)
    var subjectName: String? = null

    @Column(name = "strand_code", length = 64)
    var strandCode: String? = null

    @Column(name = "strand_name", length = 160)
    var strandName: String? = null

    @Column(name = "default_review_cadence", nullable = false, length = 16)
    var defaultReviewCadence: String = "WEEKLY"
}
