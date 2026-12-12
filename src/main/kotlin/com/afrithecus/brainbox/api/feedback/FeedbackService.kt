package com.afrithecus.brainbox.api.feedback

import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.common.error.conflict
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.exams.QuestionCodec
import com.afrithecus.brainbox.api.feedback.entity.FeedbackTemplateEntity
import com.afrithecus.brainbox.api.feedback.entity.TeacherFeedbackEntity
import com.afrithecus.brainbox.api.feedback.repository.FeedbackTemplateRepository
import com.afrithecus.brainbox.api.feedback.repository.TeacherFeedbackRepository
import com.afrithecus.brainbox.api.feedback.web.BulkFeedbackFailure
import com.afrithecus.brainbox.api.feedback.web.BulkFeedbackRequest
import com.afrithecus.brainbox.api.feedback.web.BulkFeedbackResult
import com.afrithecus.brainbox.api.feedback.web.FeedbackTemplatePayload
import com.afrithecus.brainbox.api.feedback.web.TeacherFeedbackPayload
import com.afrithecus.brainbox.api.identity.LearnerAccess
import com.afrithecus.brainbox.api.identity.model.AccountKind
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.notification.NotificationService
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * Teacher feedback (doc 04 section 7): reusable templates, the feedback history
 * and single/bulk submission. Writes are idempotent on the client-supplied id
 * because the app replays them from its teacher-mutations outbox.
 */
@Service
class FeedbackService(
    private val feedbackRepository: TeacherFeedbackRepository,
    private val templateRepository: FeedbackTemplateRepository,
    private val userRepository: UserRepository,
    private val codec: QuestionCodec,
    private val notifications: NotificationService,
    private val teacherClasses: TeacherClassRepository,
    private val memberships: ClassMembershipRepository,
    private val clock: Clock,
    @Value("\${app.school-zone:Africa/Nairobi}") private val schoolZone: String,
) {

    private val now: java.time.Instant get() = clock.instant()

    @Transactional(readOnly = true)
    fun templates(teacher: UserEntity): List<FeedbackTemplatePayload> {
        requireTeacher(teacher)
        return SYSTEM_TEMPLATES + templateRepository
            .findAllByTeacherIdOrderByCreatedAtDesc(teacher.id)
            .map(::templatePayload)
    }

    @Transactional
    fun saveTemplate(teacher: UserEntity, request: FeedbackTemplatePayload): FeedbackTemplatePayload {
        requireTeacher(teacher)
        val title = request.title.trim()
        if (title.isEmpty()) throw invalidArgument("Template title is required")
        val content = request.content.trim()
        if (content.isEmpty()) throw invalidArgument("Template content is required")
        val clientId = request.id.trim().takeIf { it.isNotEmpty() } ?: "ft_" + UUID.randomUUID()
        if (clientId.startsWith(SYSTEM_TEMPLATE_PREFIX)) {
            throw invalidArgument("Built-in templates cannot be edited; copy one to your own templates")
        }
        val existing = templateRepository.findByClientId(clientId)
        if (existing != null && existing.teacherId != teacher.id) throw forbidden("Not your template")
        val entity = existing ?: FeedbackTemplateEntity().apply {
            this.clientId = clientId
            teacherId = teacher.id
        }
        entity.title = title
        entity.content = content
        entity.category = request.category.trim().ifEmpty { "GENERAL" }
        templateRepository.saveAndFlush(entity)
        return templatePayload(entity)
    }

    @Transactional
    fun deleteTemplate(teacher: UserEntity, templateIdRaw: String) {
        requireTeacher(teacher)
        if (templateIdRaw.startsWith(SYSTEM_TEMPLATE_PREFIX)) {
            throw invalidArgument("Built-in templates cannot be deleted")
        }
        val entity = resolveTemplate(teacher, templateIdRaw) ?: return
        templateRepository.delete(entity)
    }

    @Transactional(readOnly = true)
    fun history(teacher: UserEntity, studentIdRaw: String?): List<TeacherFeedbackPayload> {
        requireTeacher(teacher)
        val rows = if (studentIdRaw.isNullOrBlank()) {
            feedbackRepository.findAllByTeacherIdOrderByCreatedAtDesc(teacher.id)
        } else {
            feedbackRepository.findAllByTeacherIdAndStudentIdOrderByCreatedAtDesc(
                teacher.id,
                parseUuid(studentIdRaw, "studentId"),
            )
        }
        return rows.map(::feedbackPayload)
    }

    @Transactional
    fun submit(teacher: UserEntity, request: TeacherFeedbackPayload): TeacherFeedbackPayload {
        requireTeacher(teacher)
        val clientId = request.id.trim().takeIf { it.isNotEmpty() } ?: "fb_" + UUID.randomUUID()
        val existing = feedbackRepository.findByClientId(clientId)
        if (existing != null && existing.teacherId != teacher.id) throw forbidden("Not your feedback")
        val entity = existing ?: TeacherFeedbackEntity().apply {
            this.clientId = clientId
            teacherId = teacher.id
        }
        val studentId = parseUuid(request.studentId, "studentId")
        val student = userRepository.findById(studentId).orElse(null)
            ?: throw invalidArgument("studentId does not reference a learner")
        requireTeaches(teacher, student)
        val hasText = !request.textFeedback.isNullOrBlank()
        val hasRubric = request.rubricScores.values.any { it > 0 }
        val hasAttachment = request.photoFeedbackUrls.any { it.isNotBlank() } || !request.voiceFeedbackUrl.isNullOrBlank()
        if (!hasText && !hasRubric && !hasAttachment) {
            throw invalidArgument("Feedback needs text, a rubric score or an attachment")
        }
        val rosterOnly = student.accountKind == AccountKind.ROSTER_ONLY
        if (!rosterOnly) LearnerAccess.requireFull(student, "feedback")
        val isNew = existing == null
        // One feedback record per learner per day. Replaying the same client id
        // is still an upsert (isNew=false), so offline retries stay idempotent.
        if (isNew && alreadyRecordedToday(teacher.id, studentId)) {
            throw conflict("You already recorded feedback for this learner today. Only one entry per learner per day is allowed.")
        }
        entity.studentId = studentId
        entity.submissionId = request.submissionId.trim().takeIf { it.isNotEmpty() }
        entity.textFeedback = request.textFeedback?.trim()?.takeIf { it.isNotEmpty() }
        entity.voiceFeedbackUrl = request.voiceFeedbackUrl?.trim()?.takeIf { it.isNotEmpty() }
        entity.photoFeedbackUrls = codec.toJson(request.photoFeedbackUrls.filter { it.isNotBlank() })
        entity.rubricScores = codec.toJson(
            request.rubricScores.filter { it.key.isNotBlank() }.mapValues { it.value.toString() },
        )
        entity.sourceKind = request.sourceKind?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        entity.sourceId = request.sourceId?.trim()?.takeIf { it.isNotEmpty() }
        entity.templateId = request.templateId?.trim()?.takeIf { it.isNotEmpty() }
        entity.cbcStrandTag = request.cbcStrandTag?.trim()?.takeIf { it.isNotEmpty() }
        if (isNew) {
            entity.deliveryState = if (rosterOnly) "STORED" else "DELIVERED"
            entity.deliveredAt = if (rosterOnly) null else now
        }
        feedbackRepository.saveAndFlush(entity)
        if (isNew && !rosterOnly) {
            notifications.notifyUser(
                userId = student.id,
                title = "New feedback from " + teacher.name,
                message = entity.textFeedback?.take(140) ?: "Open to read the feedback.",
                actionRoute = "feedback_detail/" + clientId,
                actionLabel = "Open feedback",
                metadata = mapOf(
                    "kind" to "teacher_feedback",
                    "feedbackId" to clientId,
                    "teacherId" to teacher.id.toString(),
                ),
                dedupeKey = "teacher_feedback:" + clientId,
            )
        }
        return feedbackPayload(entity)
    }

    @Transactional
    fun submitBulk(teacher: UserEntity, requests: List<TeacherFeedbackPayload>): List<TeacherFeedbackPayload> =
        requests.map { submit(teacher, it) }

    /**
     * Per-learner bulk send. A failure on one learner is reported in [BulkFeedbackResult.failed]
     * without hiding the learners that succeeded.
     */
    @Transactional
    fun submitBulkDetailed(teacher: UserEntity, request: BulkFeedbackRequest): BulkFeedbackResult {
        requireTeacher(teacher)
        val sent = mutableListOf<TeacherFeedbackPayload>()
        val failed = mutableListOf<BulkFeedbackFailure>()
        request.students.forEach { student ->
            val text = student.textFeedback?.trim()?.takeIf { it.isNotEmpty() }
                ?: request.textFeedback?.trim()?.takeIf { it.isNotEmpty() }
            try {
                sent += submit(
                    teacher,
                    TeacherFeedbackPayload(
                        studentId = student.studentId,
                        textFeedback = text,
                        rubricScores = student.rubricScores,
                        sourceKind = request.sourceKind,
                        sourceId = request.sourceId,
                    ),
                )
            } catch (e: ApiException) {
                failed += BulkFeedbackFailure(student.studentId, e.message)
            } catch (e: Exception) {
                failed += BulkFeedbackFailure(student.studentId, "Failed to send feedback")
            }
        }
        return BulkFeedbackResult(sent = sent, failed = failed)
    }

    // ------------------------------------------------------------ learner reads

    @Transactional(readOnly = true)
    fun inbox(student: UserEntity): List<TeacherFeedbackPayload> {
        if (student.role != Role.STUDENT) throw forbidden("Student access only")
        return feedbackRepository.findAllByStudentIdOrderByCreatedAtDesc(student.id).map(::feedbackPayload)
    }

    @Transactional(readOnly = true)
    fun inboxForParent(parent: UserEntity, childIdRaw: String): List<TeacherFeedbackPayload> {
        val childId = parseUuid(childIdRaw, "childId")
        val child = userRepository.findById(childId).orElse(null) ?: throw notFound("Child not found")
        if (parent.role != Role.ADMIN && child.parentUserId != parent.id && child.id != parent.id) {
            throw forbidden("Not your linked child")
        }
        return feedbackRepository.findAllByStudentIdOrderByCreatedAtDesc(child.id).map(::feedbackPayload)
    }

    @Transactional(readOnly = true)
    fun getForStudent(student: UserEntity, feedbackId: String): TeacherFeedbackPayload =
        feedbackPayload(requireLearnerFeedback(student, feedbackId))

    @Transactional
    fun markRead(student: UserEntity, feedbackId: String): TeacherFeedbackPayload {
        val entity = requireLearnerFeedback(student, feedbackId)
        if (entity.readAt == null) {
            entity.readAt = now
            entity.deliveryState = if (entity.acknowledgedAt != null) "ACKNOWLEDGED" else "READ"
            feedbackRepository.saveAndFlush(entity)
        }
        return feedbackPayload(entity)
    }

    @Transactional
    fun acknowledge(student: UserEntity, feedbackId: String, note: String?): TeacherFeedbackPayload {
        val entity = requireLearnerFeedback(student, feedbackId)
        val cleanNote = note?.trim()?.takeIf { it.isNotEmpty() }?.take(1000)
        entity.readAt = entity.readAt ?: now
        entity.acknowledgedAt = now
        entity.acknowledgementNote = cleanNote
        entity.deliveryState = "ACKNOWLEDGED"
        feedbackRepository.saveAndFlush(entity)
        return feedbackPayload(entity)
    }

    private fun requireLearnerFeedback(student: UserEntity, feedbackId: String): TeacherFeedbackEntity {
        if (student.role != Role.STUDENT) throw forbidden("Student access only")
        val entity = feedbackRepository.findByClientId(feedbackId.trim())
            ?: throw notFound("Feedback not found")
        if (entity.studentId != student.id) throw notFound("Feedback not found")
        return entity
    }

    // ------------------------------------------------------------ internals

    private fun resolveTemplate(teacher: UserEntity, raw: String): FeedbackTemplateEntity? {
        val byClient = templateRepository.findByClientId(raw)
        if (byClient != null) {
            if (byClient.teacherId != teacher.id) throw forbidden("Not your template")
            return byClient
        }
        val id = runCatching { UUID.fromString(raw) }.getOrNull() ?: return null
        val entity = templateRepository.findById(id).orElse(null) ?: return null
        if (entity.teacherId != teacher.id) throw forbidden("Not your template")
        return entity
    }

    private fun templatePayload(entity: FeedbackTemplateEntity) = FeedbackTemplatePayload(
        id = entity.clientId,
        teacherId = entity.teacherId.toString(),
        title = entity.title,
        content = entity.content,
        category = entity.category,
        isSystem = false,
    )

    private fun feedbackPayload(entity: TeacherFeedbackEntity) = TeacherFeedbackPayload(
        id = entity.clientId,
        submissionId = entity.submissionId.orEmpty(),
        teacherId = entity.teacherId.toString(),
        studentId = entity.studentId.toString(),
        textFeedback = entity.textFeedback,
        voiceFeedbackUrl = entity.voiceFeedbackUrl,
        photoFeedbackUrls = codec.parseList(entity.photoFeedbackUrls) ?: emptyList(),
        rubricScores = codec.parseMap(entity.rubricScores)
            ?.mapValues { it.value.toIntOrNull() ?: 0 }
            ?: emptyMap(),
        deliveryState = entity.deliveryState,
        deliveredAt = entity.deliveredAt?.toEpochMilli(),
        readAt = entity.readAt?.toEpochMilli(),
        acknowledgedAt = entity.acknowledgedAt?.toEpochMilli(),
        acknowledgementNote = entity.acknowledgementNote,
        sourceKind = entity.sourceKind,
        sourceId = entity.sourceId,
        templateId = entity.templateId,
        cbcStrandTag = entity.cbcStrandTag,
        teacherName = userRepository.findById(entity.teacherId).map { it.name }.orElse(null),
        studentName = userRepository.findById(entity.studentId).map { it.name }.orElse(null),
        createdAt = entity.createdAt.toEpochMilli(),
        updatedAt = entity.updatedAt.toEpochMilli(),
    )

    private fun parseUuid(raw: String, field: String): UUID =
        runCatching { UUID.fromString(raw.trim()) }.getOrNull()
            ?: throw invalidArgument(field + " is not a valid identifier")

    private fun requireTeacher(user: UserEntity) {
        if (user.role != Role.TEACHER) throw forbidden("Teacher access only")
    }

    /**
     * Feedback is a teacher-to-learner record. The teacher must actually teach the
     * learner through one of their active classes; a roster-only learner is linked
     * by provisioned_class_id, a full learner by class membership.
     */
    private fun alreadyRecordedToday(teacherId: UUID, studentId: UUID): Boolean {
        val zone = ZoneId.of(schoolZone)
        val today = LocalDate.ofInstant(now, zone)
        val start = today.atStartOfDay(zone).toInstant()
        val end = today.plusDays(1).atStartOfDay(zone).toInstant()
        return feedbackRepository.existsByTeacherIdAndStudentIdAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(
            teacherId,
            studentId,
            start,
            end,
        )
    }

    private fun requireTeaches(teacher: UserEntity, student: UserEntity) {
        val classIds = teacherClasses
            .findAllByTeacherUserIdAndIsActiveTrueOrderByNameAsc(teacher.id)
            .map { it.id }
            .toSet()
        if (classIds.isEmpty()) throw forbidden("You do not teach this learner")
        if (student.provisionedClassId != null && classIds.contains(student.provisionedClassId)) return
        val memberClassIds = memberships.findAllByStudentId(student.id).map { it.classId }.toSet()
        if (memberClassIds.any { classIds.contains(it) }) return
        throw forbidden("You do not teach this learner")
    }

    private fun forbidden(message: String) = ApiException(ApiErrorCode.FORBIDDEN, message)

    private companion object {
        const val SYSTEM_TEMPLATE_PREFIX = "sys_feedback_"

        val SYSTEM_TEMPLATES = listOf(
            FeedbackTemplatePayload(
                id = "sys_feedback_strong_improvement",
                title = "Strong improvement",
                content = "You have made a clear improvement in this work. Keep using the same method and check your answers before submitting.",
                category = "Encouragement",
                isSystem = true,
            ),
            FeedbackTemplatePayload(
                id = "sys_feedback_consistent_effort",
                title = "Consistent effort",
                content = "Your consistent effort is showing in the quality of your work. Keep the same weekly routine.",
                category = "Encouragement",
                isSystem = true,
            ),
            FeedbackTemplatePayload(
                id = "sys_feedback_best_work",
                title = "Best work",
                content = "This is some of your best work. The structure is clear and the key ideas are well explained.",
                category = "Encouragement",
                isSystem = true,
            ),
            FeedbackTemplatePayload(
                id = "sys_feedback_accuracy",
                title = "Accuracy correction",
                content = "Check the accuracy of your answers. Re-read the question, underline the key information and verify each step before finishing.",
                category = "Technical",
                isSystem = true,
            ),
            FeedbackTemplatePayload(
                id = "sys_feedback_working",
                title = "Show your working",
                content = "Show every step of your working, including the formula, substitution and final unit. This makes your method easy to follow and earns method marks.",
                category = "Technical",
                isSystem = true,
            ),
            FeedbackTemplatePayload(
                id = "sys_feedback_presentation",
                title = "Presentation fix",
                content = "Improve the presentation: use clear headings, leave a line between sections and keep your handwriting readable.",
                category = "Technical",
                isSystem = true,
            ),
            FeedbackTemplatePayload(
                id = "sys_feedback_missing_prerequisite",
                title = "Missing prerequisite",
                content = "This work shows a gap in an earlier skill. Revise the prerequisite first, then attempt this task again.",
                category = "Critical",
                isSystem = true,
            ),
            FeedbackTemplatePayload(
                id = "sys_feedback_incomplete",
                title = "Incomplete work",
                content = "The work is incomplete. Finish every part of the task and check that each question has an answer.",
                category = "Critical",
                isSystem = true,
            ),
            FeedbackTemplatePayload(
                id = "sys_feedback_revision",
                title = "Needs revision",
                content = "Revise this topic before the next assessment. Focus on the examples and practise two similar questions.",
                category = "Critical",
                isSystem = true,
            ),
            FeedbackTemplatePayload(
                id = "sys_feedback_homework_followup",
                title = "Homework follow-up",
                content = "Complete the missing homework and bring it to the next lesson. Ask for help if a question is unclear.",
                category = "General",
                isSystem = true,
            ),
            FeedbackTemplatePayload(
                id = "sys_feedback_next_steps",
                title = "Next steps",
                content = "Next steps: correct the highlighted items, then complete the practice questions on the same topic.",
                category = "General",
                isSystem = true,
            ),
            FeedbackTemplatePayload(
                id = "sys_feedback_reading",
                title = "Reading habit",
                content = "Read for at least fifteen minutes today and write down two new words with their meanings.",
                category = "General",
                isSystem = true,
            ),
        )
    }

}
