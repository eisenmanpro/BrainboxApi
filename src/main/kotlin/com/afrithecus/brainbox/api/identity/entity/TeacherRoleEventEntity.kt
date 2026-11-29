package com.afrithecus.brainbox.api.identity.entity

import com.afrithecus.brainbox.api.common.jpa.BaseEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Table
import java.util.UUID

/** Structured history of a teacher promotion/demotion (audit_logs remains the feed). */
@Entity
@Table(name = "teacher_role_events")
class TeacherRoleEventEntity : BaseEntity() {

    @Column(name = "school_id", nullable = false)
    var schoolId: UUID = UUID.randomUUID()

    @Column(name = "teacher_id", nullable = false)
    var teacherId: UUID = UUID.randomUUID()

    @Column(name = "actor_id")
    var actorId: UUID? = null

    @Column(name = "from_role", nullable = false, length = 32)
    var fromRole: String = ""

    @Column(name = "to_role", nullable = false, length = 32)
    var toRole: String = ""

    @Column(name = "from_owned_class")
    var fromOwnedClass: UUID? = null

    @Column(name = "to_owned_class")
    var toOwnedClass: UUID? = null

    @Column(name = "coordinator_grade", length = 32)
    var coordinatorGrade: String? = null

    @Column(length = 500)
    var reason: String? = null
}
