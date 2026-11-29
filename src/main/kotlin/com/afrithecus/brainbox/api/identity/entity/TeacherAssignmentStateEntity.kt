package com.afrithecus.brainbox.api.identity.entity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/**
 * Grace/freeze state for the "teacher must have a class" rule (plan §5.2, §10).
 * One row per teacher, created lazily by the role service or the freeze job.
 */
@Entity
@Table(name = "teacher_assignment_state")
class TeacherAssignmentStateEntity {

    @Id
    @Column(name = "teacher_id", nullable = false, updatable = false)
    var teacherId: UUID = UUID.randomUUID()

    /** When the teacher must own or teach at least one class; null = no clock running. */
    @Column(name = "class_deadline_at")
    var classDeadlineAt: Instant? = null

    @Column(name = "frozen_for_no_class", nullable = false)
    var frozenForNoClass: Boolean = false

    @Column(name = "frozen_at")
    var frozenAt: Instant? = null

    @Column(name = "frozen_reason", length = 255)
    var frozenReason: String? = null

    @Column(name = "reactivation_count", nullable = false)
    var reactivationCount: Int = 0

    @Column(name = "reminder_3d_sent_at")
    var reminder3dSentAt: Instant? = null

    @Column(name = "reminder_1d_sent_at")
    var reminder1dSentAt: Instant? = null

    @Column(name = "last_role_change_at")
    var lastRoleChangeAt: Instant? = null

    @Column(name = "last_role_changed_by")
    var lastRoleChangedBy: UUID? = null

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant = Instant.now()
}
