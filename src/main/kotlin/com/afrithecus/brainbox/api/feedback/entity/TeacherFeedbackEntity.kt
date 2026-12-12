package com.afrithecus.brainbox.api.feedback.entity

import com.afrithecus.brainbox.api.common.jpa.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/** Feedback a teacher leaves for a submission (doc 04 section 7.2/7.3). */
@Entity
@Table(name = "teacher_feedback")
class TeacherFeedbackEntity : BaseEntity() {

    @Column(name = "client_id", nullable = false, length = 80)
    var clientId: String = ""

    @Column(name = "teacher_id", nullable = false)
    var teacherId: UUID = UUID.randomUUID()

    @Column(name = "student_id", nullable = false)
    var studentId: UUID = UUID.randomUUID()

    @Column(name = "submission_id", length = 120)
    var submissionId: String? = null

    @Column(name = "text_feedback", columnDefinition = "text")
    var textFeedback: String? = null

    @Column(name = "voice_feedback_url", length = 512)
    var voiceFeedbackUrl: String? = null

    /** JSON array string of photo urls. */
    @Column(name = "photo_feedback_urls", columnDefinition = "text")
    var photoFeedbackUrls: String? = null

    /** JSON object string of criterion -> score. */
    @Column(name = "rubric_scores", columnDefinition = "text")
    var rubricScores: String? = null

    /** STORED -> DELIVERED -> READ -> ACKNOWLEDGED. */
    @Column(name = "delivery_state", nullable = false, length = 16)
    var deliveryState: String = "DELIVERED"

    @Column(name = "delivered_at")
    var deliveredAt: Instant? = null

    @Column(name = "read_at")
    var readAt: Instant? = null

    @Column(name = "acknowledged_at")
    var acknowledgedAt: Instant? = null

    @Column(name = "acknowledgement_note", columnDefinition = "text")
    var acknowledgementNote: String? = null

    /** HOMEWORK, QUIZ, EXAM, PAPER or GENERAL. */
    @Column(name = "source_kind", length = 24)
    var sourceKind: String? = null

    @Column(name = "source_id", length = 120)
    var sourceId: String? = null

    @Column(name = "template_id", length = 80)
    var templateId: String? = null

    /** Optional CBC strand tag so this feedback can join evidence rollups. */
    @Column(name = "cbc_strand_tag", length = 128)
    var cbcStrandTag: String? = null
}
