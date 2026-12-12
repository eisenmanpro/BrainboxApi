package com.afrithecus.brainbox.api.homework.entity

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/**
 * An incomplete homework composer draft. The payload is the form object the
 * client will turn into a HomeworkUpsertRequest on publish.
 */
@Entity
@Table(name = "homework_drafts")
class HomeworkDraftEntity {

    @Id
    @Column(nullable = false, length = 128)
    var id: String = ""

    @Column(name = "teacher_id", nullable = false)
    var teacherId: UUID = UUID.randomUUID()

    @Column(name = "school_id")
    var schoolId: UUID? = null

    @Column(nullable = false, columnDefinition = "text")
    var payload: String = ""

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant = Instant.now()

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant = Instant.now()
}
