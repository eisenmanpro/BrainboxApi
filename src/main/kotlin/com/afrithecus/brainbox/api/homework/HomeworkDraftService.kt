package com.afrithecus.brainbox.api.homework

import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.homework.entity.HomeworkDraftEntity
import com.afrithecus.brainbox.api.homework.repository.HomeworkDraftRepository
import com.afrithecus.brainbox.api.homework.web.HomeworkDraftPayload
import com.afrithecus.brainbox.api.homework.web.HomeworkDraftRequest
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/** Server-synced homework drafts so a composer survives device changes. */
@Service
class HomeworkDraftService(
    private val repository: HomeworkDraftRepository,
    private val clock: Clock,
) {

    @Transactional(readOnly = true)
    fun list(teacher: UserEntity): List<HomeworkDraftPayload> {
        requireTeacher(teacher)
        return repository.findAllByTeacherIdOrderByUpdatedAtDesc(teacher.id).map(::payload)
    }

    @Transactional
    fun save(teacher: UserEntity, request: HomeworkDraftRequest): HomeworkDraftPayload {
        requireTeacher(teacher)
        val id = request.id.trim()
        if (id.isEmpty() || id.length > 128) throw invalidArgument("draft id must be 1-128 characters")
        if (request.payload.length > MAX_PAYLOAD) throw invalidArgument("draft payload is too large")
        val any = repository.findById(id).orElse(null)
        if (any != null && any.teacherId != teacher.id) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Not your draft")
        }
        val existing = any
        val now = clock.instant()
        val entity = existing ?: HomeworkDraftEntity().apply {
            this.id = id
            this.teacherId = teacher.id
            this.createdAt = now
        }
        entity.schoolId = teacher.schoolId
        entity.payload = request.payload
        entity.updatedAt = now
        repository.save(entity)
        return payload(entity)
    }

    @Transactional
    fun delete(teacher: UserEntity, draftId: String) {
        requireTeacher(teacher)
        val entity = repository.findByIdAndTeacherId(draftId, teacher.id) ?: return
        repository.delete(entity)
    }

    private fun requireTeacher(user: UserEntity) {
        if (user.role != Role.TEACHER) throw ApiException(ApiErrorCode.FORBIDDEN, "Teacher access only")
    }

    private fun payload(entity: HomeworkDraftEntity) = HomeworkDraftPayload(
        id = entity.id,
        payload = entity.payload,
        createdAt = entity.createdAt.toEpochMilli(),
        updatedAt = entity.updatedAt.toEpochMilli(),
    )

    private companion object {
        const val MAX_PAYLOAD = 512 * 1024
    }
}
