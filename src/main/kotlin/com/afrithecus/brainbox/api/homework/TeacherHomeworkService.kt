package com.afrithecus.brainbox.api.homework

import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.common.error.conflict
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.exams.entity.ExamEntity
import com.afrithecus.brainbox.api.exams.model.ExamScope
import com.afrithecus.brainbox.api.exams.model.ExamStatus
import com.afrithecus.brainbox.api.exams.repository.ExamRepository
import com.afrithecus.brainbox.api.exams.repository.ExamSubmissionRepository
import com.afrithecus.brainbox.api.homework.entity.HomeworkEntity
import com.afrithecus.brainbox.api.homework.entity.HomeworkQuestionEntity
import com.afrithecus.brainbox.api.homework.entity.HomeworkSubmissionEntity
import com.afrithecus.brainbox.api.homework.model.GradingMode
import com.afrithecus.brainbox.api.homework.model.HomeworkKind
import com.afrithecus.brainbox.api.homework.model.HomeworkScope
import com.afrithecus.brainbox.api.homework.model.SubmissionStatus
import com.afrithecus.brainbox.api.homework.model.SubmissionType
import com.afrithecus.brainbox.api.homework.repository.HomeworkQuestionRepository
import com.afrithecus.brainbox.api.homework.repository.HomeworkRepository
import com.afrithecus.brainbox.api.homework.repository.HomeworkSubmissionRepository
import com.afrithecus.brainbox.api.homework.web.BulkGradeItem
import com.afrithecus.brainbox.api.homework.web.GradeSubmissionRequest
import com.afrithecus.brainbox.api.homework.web.HomeworkPayload
import com.afrithecus.brainbox.api.homework.web.HomeworkProgressItem
import com.afrithecus.brainbox.api.homework.web.HomeworkQuestionRequest
import com.afrithecus.brainbox.api.homework.web.HomeworkQuestionResultPayload
import com.afrithecus.brainbox.api.homework.web.HomeworkUpsertRequest
import com.afrithecus.brainbox.api.homework.web.LinkedExamSubmissionPayload
import com.afrithecus.brainbox.api.homework.web.ReturnSubmissionRequest
import com.afrithecus.brainbox.api.homework.web.SubmissionPayload
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.learning.model.MaterialVisibility
import com.afrithecus.brainbox.api.learning.repository.LearningContentRepository
import com.afrithecus.brainbox.api.learning.repository.LearningPostRepository
import com.afrithecus.brainbox.api.notification.NotificationService
import com.afrithecus.brainbox.api.notification.model.NotificationType
import com.afrithecus.brainbox.api.notification.model.NotificationUrgency
import com.afrithecus.brainbox.api.traditional.model.ExamTerm
import com.afrithecus.brainbox.api.exams.AutoGrader
import com.afrithecus.brainbox.api.exams.QuestionCodec
import com.afrithecus.brainbox.api.exams.model.QuestionType
import com.afrithecus.brainbox.api.exams.web.QuestionPayload
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Teacher-side homework (web homework contract). Creates are idempotent upserts
 * keyed on the client-generated id; the teacher must own the target class.
 */
@Service
class TeacherHomeworkService(
    private val homeworkRepository: HomeworkRepository,
    private val submissionRepository: HomeworkSubmissionRepository,
    private val questionRepository: HomeworkQuestionRepository,
    private val classRepository: TeacherClassRepository,
    private val membershipRepository: ClassMembershipRepository,
    private val examRepository: ExamRepository,
    private val examSubmissionRepository: ExamSubmissionRepository,
    private val contentRepository: LearningContentRepository,
    private val postRepository: LearningPostRepository,
    private val userRepository: UserRepository,
    private val codec: QuestionCodec,
    private val autoGrader: AutoGrader,
    private val mapper: ObjectMapper,
    private val notifications: NotificationService,
    private val accessPolicy: com.afrithecus.brainbox.api.classes.TeacherAccessPolicy,
    private val clock: Clock,
) {

    @Transactional
    fun upsert(teacher: UserEntity, request: HomeworkUpsertRequest): HomeworkPayload {
        requireTeacher(teacher)
        val clazz = authorizedClass(teacher, request.classId, request.subject)
        val type = parseSubmissionType(request.submissionType)
        val mode = request.gradingMode?.let { parseMode(it) }
        if (mode != null && mode != GradingMode.MANUAL && type != SubmissionType.EXAM_QUESTION_SET) {
            throw invalidArgument("AUTO grading is only available for EXAM_QUESTION_SET homework")
        }

        val existing = homeworkRepository.findById(request.id).orElse(null)
        if (existing != null && existing.teacherId != teacher.id) {
            throw conflict("Homework id is already used by another teacher")
        }
        // Older clients (Android before the V27 model, earlier web builds) do not send
        // kind/specializationReason. Resolve them from the stored row so an edit from
        // such a client never downgrades a specialized intervention to REGULAR.
        val kind = request.kind?.let { parseKind(it) } ?: existing?.kind ?: HomeworkKind.REGULAR
        val targets = request.assignedStudentIds?.filter { it.isNotBlank() }
            ?: existing?.let { codec.parseList(it.assignedStudentIds) }
            ?: emptyList()
        val reason = request.specializationReason?.trim()?.takeIf { it.isNotEmpty() }
            ?: existing?.specializationReason
        if (kind == HomeworkKind.SPECIALIZED) {
            // A specialized intervention is only meaningful when it names the learners it
            // targets and says why; drafts may be incomplete until the teacher publishes.
            if (!reason.isNullOrBlank() && reason.length > SPECIALIZED_REASON_MAX) {
                throw invalidArgument("specializationReason must be at most " + SPECIALIZED_REASON_MAX + " characters")
            }
            if (!request.isDraft) {
                if (targets.isEmpty()) {
                    throw invalidArgument("SPECIALIZED homework needs at least one targeted learner")
                }
                if (reason == null || reason.length < SPECIALIZED_REASON_MIN) {
                    throw invalidArgument("specializationReason must be at least " + SPECIALIZED_REASON_MIN + " characters for SPECIALIZED homework")
                }
            }
        }
        validateRelatedMaterial(teacher, request.relatedMaterialId)
        if (!request.isDraft) validateRelatedExam(teacher, request.relatedExamId, clazz.id)
        if (!request.isDraft) validateTargets(clazz, targets)
        val entity = existing ?: HomeworkEntity().apply { id = request.id }
        val wasPublished = existing != null && !existing.isDraft && existing.isActive
        apply(entity, request, clazz, teacher, kind, targets, reason)
        // Drafts may be saved before the content is complete; publishing enforces it.
        if (type == SubmissionType.EXAM_QUESTION_SET && !request.isDraft) {
            val hasLinkedExam = !entity.relatedExamId.isNullOrBlank()
            val existingQuestions = existing?.let { questionRepository.findAllByHomeworkIdOrderByOrderIndexAsc(entity.id) }.orEmpty()
            val effectiveTexts = request.questions?.map { it.text } ?: existingQuestions.map { it.text }
            val hasInline = effectiveTexts.isNotEmpty()
            if (!hasLinkedExam && !hasInline) {
                throw invalidArgument("EXAM_QUESTION_SET homework needs a linked exam or at least one question")
            }
            if (!hasLinkedExam && effectiveTexts.any { it.isBlank() }) {
                throw invalidArgument("Every question needs its text")
            }
        }
        if (type == SubmissionType.PRACTICE_PAPER_REVIEW && !request.isDraft &&
            entity.relatedExamId.isNullOrBlank() && entity.relatedPaperCode.isNullOrBlank()
        ) {
            throw invalidArgument("PRACTICE_PAPER_REVIEW homework needs a linked paper or paper code")
        }

        if (entity.submissionType == SubmissionType.CHECKLIST) {
            val items = request.checklistItems?.filter { it.isNotBlank() } ?: emptyList()
            if (items.size > 20) {
                throw invalidArgument("CHECKLIST homework can have at most 20 checklist items")
            }
            if (items.isEmpty() && !request.isDraft) {
                throw invalidArgument("CHECKLIST homework needs 1-20 checklist items")
            }
            entity.checklistItems = codec.toJson(items)
        } else {
            entity.checklistItems = null
        }
        homeworkRepository.save(entity)
        syncLinkedExamTargets(entity)
        persistQuestions(entity, request.questions)
        if (!wasPublished && !entity.isDraft && entity.isActive) {
            notifyPublished(entity)
        }
        return toPayload(entity, includeKeys = true)
    }

    /**
     * Inline questions are upserted by their stable client id. A null list means
     * an older client (notably Android) did not send questions; that must preserve
     * the stored set, never delete it. An explicitly empty list clears it.
     */
    private fun persistQuestions(homework: HomeworkEntity, questions: List<HomeworkQuestionRequest>?) {
        if (homework.submissionType != SubmissionType.EXAM_QUESTION_SET) {
            questionRepository.deleteByHomeworkId(homework.id)
            return
        }
        if (questions == null) return
        val existing = questionRepository.findAllByHomeworkIdOrderByOrderIndexAsc(homework.id)
        val byClientId = existing.associateBy { it.clientId ?: it.id.toString() }.toMutableMap()
        val kept = mutableSetOf<UUID>()
        questions.forEachIndexed { index, q ->
            val key = q.id?.trim()?.takeIf { it.isNotEmpty() } ?: UUID.randomUUID().toString()
            val qType = runCatching { QuestionType.valueOf(q.type.trim().uppercase()) }.getOrNull()
                ?: throw invalidArgument("question type has an invalid value")
            val entity = byClientId[key] ?: HomeworkQuestionEntity().apply {
                homeworkId = homework.id
                clientId = key
            }
            entity.clientId = key
            entity.text = q.text
            entity.qType = qType
            entity.options = codec.toJson(q.options)
            entity.correctAnswer = q.correctAnswer
            entity.explanation = q.explanation
            entity.points = q.points
            entity.orderIndex = index
            questionRepository.save(entity)
            kept += entity.id
        }
        existing.filter { it.id !in kept }.forEach { questionRepository.delete(it) }
    }


    @Transactional(readOnly = true)
    fun list(teacher: UserEntity, includeArchived: Boolean = false, classId: String? = null): List<HomeworkPayload> {
        val rows = if (includeArchived) {
            homeworkRepository.findAllByTeacherIdOrderByDueDateAsc(teacher.id)
        } else {
            homeworkRepository.findAllByTeacherIdAndIsActiveTrueOrderByDueDateAsc(teacher.id)
        }
        val wanted = classId?.trim()?.takeIf { it.isNotEmpty() }
        return rows
            .filter { wanted == null || it.classId.toString() == wanted }
            .map(::toPayload)
    }

    @Transactional(readOnly = true)
    fun get(teacher: UserEntity, homeworkId: String): HomeworkPayload =
        toPayload(ownHomework(teacher, homeworkId))

    @Transactional
    fun delete(teacher: UserEntity, homeworkId: String) {
        val entity = ownHomework(teacher, homeworkId)
        if (submissionRepository.findAllByHomeworkId(entity.id).isNotEmpty()) {
            throw conflict("This homework has submissions; archive it instead of deleting it")
        }
        homeworkRepository.delete(entity)
    }

    @Transactional(readOnly = true)
    fun submission(teacher: UserEntity, submissionIdRaw: String): SubmissionPayload =
        ownSubmission(teacher, submissionIdRaw).let { toSubmissionPayload(it, studentName(it.studentId)) }

    @Transactional(readOnly = true)
    fun submissions(teacher: UserEntity, homeworkId: String): List<SubmissionPayload> {
        val homework = ownHomework(teacher, homeworkId)
        val subs = submissionRepository.findAllByHomeworkId(homework.id)
        val names = userRepository.findAllById(subs.map { it.studentId }).associateBy { it.id }
        return subs.map { sub -> toSubmissionPayload(sub, names[sub.studentId]?.name ?: "Student") }
    }

    @Transactional
    fun grade(teacher: UserEntity, submissionIdRaw: String, request: GradeSubmissionRequest): SubmissionPayload {
        val submission = ownSubmission(teacher, submissionIdRaw)
        val clientAt = request.clientTimestamp?.let(Instant::ofEpochMilli)
        // Last write wins: a stale offline grade must not clobber a newer server value.
        if (clientAt == null || submission.gradedAt?.isAfter(clientAt) != true) {
            applyGrade(submission, teacher, request.grade, request.feedback, request.cbcStrandTag)
            submissionRepository.save(submission)
            notifyGraded(submission)
        }
        return toSubmissionPayload(submission, studentName(submission.studentId))
    }

    /** Grades many submissions for one homework in a single transaction. */
    @Transactional
    fun gradeBulk(teacher: UserEntity, homeworkId: String, items: List<BulkGradeItem>): List<SubmissionPayload> {
        val homework = ownHomework(teacher, homeworkId)
        val resolved = items.map { item ->
            val submission = ownSubmission(teacher, item.submissionId)
            if (submission.homeworkId != homework.id) throw notFound("Submission does not belong to this homework")
            submission to item
        }
        val names = userRepository.findAllById(resolved.map { it.first.studentId }.distinct()).associateBy { it.id }
        return resolved.map { (submission, item) ->
            val clientAt = item.clientTimestamp?.let(Instant::ofEpochMilli)
            if (clientAt == null || submission.gradedAt?.isAfter(clientAt) != true) {
                applyGrade(submission, teacher, item.grade, item.feedback, null)
                submissionRepository.save(submission)
                notifyGraded(submission)
            }
            toSubmissionPayload(submission, names[submission.studentId]?.name ?: "Student")
        }
    }

    private fun applyGrade(
        submission: HomeworkSubmissionEntity,
        teacher: UserEntity,
        grade: Int,
        feedback: String?,
        cbcStrandTag: String?,
    ) {
        submission.status = SubmissionStatus.GRADED
        submission.grade = grade
        submission.feedback = feedback
        cbcStrandTag?.let { submission.cbcStrandTag = it }
        submission.gradedBy = teacher.id
        submission.gradedAt = clock.instant()
        submission.updatedAt = clock.instant()
    }

    @Transactional
    fun returnSubmission(teacher: UserEntity, submissionIdRaw: String, request: ReturnSubmissionRequest): SubmissionPayload {
        val submission = ownSubmission(teacher, submissionIdRaw)
        val clientAt = request.clientTimestamp?.let(Instant::ofEpochMilli)
        if (clientAt != null && submission.updatedAt.isAfter(clientAt)) {
            return toSubmissionPayload(submission, studentName(submission.studentId))
        }
        submission.status = SubmissionStatus.RETURNED
        submission.grade = null
        submission.feedback = request.feedback
        submission.gradedBy = null
        submission.gradedAt = null
        submission.updatedAt = clock.instant()
        submissionRepository.save(submission)
        notifyReturned(submission, request.feedback)
        return toSubmissionPayload(submission, studentName(submission.studentId))
    }

    /** Closes homework without deleting it or its submissions. */
    @Transactional
    fun archive(teacher: UserEntity, homeworkId: String) {
        val entity = ownHomework(teacher, homeworkId)
        entity.isActive = false
        entity.updatedAt = clock.instant()
        homeworkRepository.save(entity)
    }

    /** Restores archived homework. */
    @Transactional
    fun unarchive(teacher: UserEntity, homeworkId: String) {
        val entity = ownHomework(teacher, homeworkId)
        entity.isActive = true
        entity.updatedAt = clock.instant()
        homeworkRepository.save(entity)
    }

    @Transactional(readOnly = true)
    fun progress(teacher: UserEntity, ids: List<String>): List<HomeworkProgressItem> =
        ids.distinct().mapNotNull { raw ->
            val homework = homeworkRepository.findById(raw).orElse(null)
            if (homework == null || homework.teacherId != teacher.id) return@mapNotNull null
            val subs = submissionRepository.findAllByHomeworkId(homework.id)
            val graded = subs.filter { it.status == SubmissionStatus.GRADED }
            val targeted = codec.parseList(homework.assignedStudentIds).orEmpty()
            val assigned = if (targeted.isNotEmpty()) targeted.size else membershipRepository.countByClassId(homework.classId).toInt()
            HomeworkProgressItem(
                homeworkId = homework.id,
                assigned = assigned,
                total = subs.size,
                submitted = subs.size,
                graded = graded.size,
                // RETURNED work is back with the learner, not waiting on the teacher.
                pending = subs.count { it.status == SubmissionStatus.PENDING },
                avg = if (graded.isEmpty()) null else graded.mapNotNull { it.grade }.let { g -> if (g.isEmpty()) null else g.average().toInt() },
            )
        }

    /**
     * One reminder to a learner who has not submitted. Only the homework's own
     * teacher may send it, and only while the homework is still open.
     */
    @Transactional
    fun remind(teacher: UserEntity, homeworkId: String, studentIdRaw: String) {
        val homework = ownHomework(teacher, homeworkId)
        if (!homework.isActive || homework.isDraft) throw conflict("Only published homework can be reminded")
        val studentId = runCatching { UUID.fromString(studentIdRaw) }.getOrNull()
            ?: throw invalidArgument("studentId is not a valid identifier")
        val student = userRepository.findById(studentId).orElse(null) ?: throw notFound("Student not found")
        if (student.role != Role.STUDENT) throw invalidArgument("Reminders can only be sent to a learner")
        val targeted = codec.parseList(homework.assignedStudentIds) ?: emptyList()
        if (targeted.isNotEmpty() && studentIdRaw !in targeted) {
            throw invalidArgument("This homework is not assigned to that learner")
        }
        if (membershipRepository.findByClassIdAndStudentId(homework.classId, studentId) == null) {
            throw invalidArgument("This learner is not in the homework's class")
        }
        val existing = submissionRepository.findByHomeworkIdAndStudentId(homework.id, studentId)
        if (existing != null) throw conflict("That learner has already submitted")
        notifications.notifyUser(
            userId = student.id,
            title = "Homework reminder",
            message = "Reminder: \"" + homework.title + "\" is due " +
                LocalDate.ofInstant(homework.dueDate, clock.zone) +
                ". Submit it in Brainbox when you are ready.",
            type = NotificationType.HOMEWORK,
            urgency = NotificationUrgency.HIGH,
            actionRoute = "homework/" + homework.id,
            actionLabel = "Open homework",
            metadata = mapOf("kind" to "homework_reminder", "homeworkId" to homework.id),
        )
    }

    // ------------------------------------------------------------ internals

    private fun ownHomework(teacher: UserEntity, id: String): HomeworkEntity {
        val entity = homeworkRepository.findById(id).orElse(null) ?: throw notFound("Homework not found")
        if (entity.teacherId != teacher.id) throw ApiException(ApiErrorCode.FORBIDDEN, "Not your homework")
        return entity
    }

    private fun ownSubmission(teacher: UserEntity, raw: String): HomeworkSubmissionEntity {
        val id = runCatching { UUID.fromString(raw) }.getOrNull()
            ?: throw invalidArgument("submission id is not a valid identifier")
        val submission = submissionRepository.findById(id).orElse(null)
            ?: throw notFound("Submission not found")
        val homework = homeworkRepository.findById(submission.homeworkId).orElse(null)
            ?: throw notFound("Homework not found")
        if (homework.teacherId != teacher.id) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Not your homework submission")
        }
        return submission
    }

    private fun authorizedClass(teacher: UserEntity, raw: String, subject: String): TeacherClassEntity {
        val id = runCatching { UUID.fromString(raw) }.getOrNull()
            ?: throw invalidArgument("classId is not a valid identifier")
        val clazz = classRepository.findById(id).orElse(null) ?: throw notFound("Class not found")
        if (!clazz.isActive) throw ApiException(ApiErrorCode.FORBIDDEN, "That class is inactive")
        // Owner: every subject. Subject teacher: only their assigned subjects in this class.
        if (!accessPolicy.canAuthorSubject(teacher.id, clazz.id, subject)) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "You do not teach " + subject + " in " + clazz.name)
        }
        return clazz
    }

    /**
     * A homework may reference a material the teacher can read. A private material
     * from another teacher is refused; public/school material is allowed.
     */
    private fun validateRelatedMaterial(teacher: UserEntity, raw: String?) {
        val id = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val materialId = runCatching { UUID.fromString(id) }.getOrNull()
            ?: throw invalidArgument("relatedMaterialId is not a valid identifier")
        val content = contentRepository.findById(materialId).orElse(null)
            ?: throw notFound("Learning material not found")
        val post = postRepository.findById(content.postId).orElse(null)
            ?: throw notFound("Learning material post not found")
        if (post.visibility == MaterialVisibility.PRIVATE && post.createdBy != teacher.id) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "That private material belongs to another teacher")
        }
        if (post.visibility != MaterialVisibility.GLOBAL && post.schoolId != null && post.schoolId != teacher.schoolId) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "That material belongs to another school")
        }
    }

    /**
     * A linked exam must be published and visible to the teacher. A teacher may
     * link their own quiz or a platform/school practice paper they can read.
     */
    private fun validateRelatedExam(teacher: UserEntity, raw: String?, classId: UUID) {
        val ref = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return
        val exam = findExam(ref) ?: throw notFound("Linked exam not found")
        if (exam.status != ExamStatus.PUBLISHED) {
            throw invalidArgument("The linked exam must be published before it can be assigned")
        }
        if (exam.scope == ExamScope.SCHOOL_GRADE_CLASS && exam.classId != null && exam.classId != classId) {
            throw invalidArgument("The linked exam belongs to another class")
        }
        val visible = when (exam.scope) {
            ExamScope.GLOBAL -> true
            ExamScope.SCHOOL, ExamScope.SCHOOL_GRADE_CLASS ->
                teacher.schoolId != null && exam.schoolId == teacher.schoolId
            ExamScope.PERSONAL -> exam.ownerUserId == teacher.id
        }
        if (!visible) throw ApiException(ApiErrorCode.FORBIDDEN, "That exam is not visible to you")
    }

    private fun findExam(raw: String): ExamEntity? {
        val id = runCatching { UUID.fromString(raw) }.getOrNull()
        return if (id != null) {
            examRepository.findById(id).orElse(null) ?: examRepository.findByClientId(raw)
        } else {
            examRepository.findByClientId(raw)
        }
    }

    private fun validateTargets(clazz: TeacherClassEntity, targets: List<String>) {
        if (targets.isEmpty()) return
        val roster = membershipRepository.findAllByClassId(clazz.id).map { it.studentId.toString() }.toSet()
        val invalid = targets.filterNot { it in roster }
        if (invalid.isNotEmpty()) {
            throw invalidArgument("These learners are not in the target class: " + invalid.joinToString(", "))
        }
    }

    /**
     * A targeted homework that delivers a linked quiz must carry the same audience on
     * the exam itself: the learner catalog and the material grant both read the exam,
     * not the homework. Merge (never shrink) the exam's existing targets so a second
     * targeted homework for the same quiz cannot drop the first one's learners.
     */
    private fun syncLinkedExamTargets(homework: HomeworkEntity) {
        if (homework.isDraft || !homework.isActive) return
        val targets = codec.parseList(homework.assignedStudentIds).orEmpty()
            .map { it.trim() }.filter { it.isNotEmpty() }
        if (targets.isEmpty()) return
        val exam = homework.relatedExamId?.takeIf { it.isNotBlank() }?.let(::findExam) ?: return
        if (exam.scope == ExamScope.PERSONAL) return
        val existing = codec.parseList(exam.assignedStudentIds).orEmpty()
        val merged = (existing + targets).distinct()
        if (merged.size == existing.size) return
        exam.assignedStudentIds = codec.toJson(merged)
        examRepository.save(exam)
    }

    private fun notifyPublished(homework: HomeworkEntity) {
        val targets = codec.parseList(homework.assignedStudentIds).orEmpty()
            .ifEmpty { membershipRepository.findAllByClassId(homework.classId).map { it.studentId.toString() } }
        val due = LocalDate.ofInstant(homework.dueDate, clock.zone)
        targets.distinct().forEach { raw ->
            val userId = runCatching { UUID.fromString(raw) }.getOrNull() ?: return@forEach
            runCatching {
                notifications.notifyUser(
                    userId = userId,
                    title = "New homework: " + homework.title,
                    message = homework.subject + " homework is due " + due + ". Open it to see what to do.",
                    type = NotificationType.HOMEWORK,
                    urgency = NotificationUrgency.NORMAL,
                    actionRoute = "homework/" + homework.id,
                    actionLabel = "Open homework",
                    metadata = mapOf("kind" to "homework_assigned", "homeworkId" to homework.id),
                )
            }
        }
    }

    private fun notifyGraded(submission: HomeworkSubmissionEntity) {
        val homework = homeworkRepository.findById(submission.homeworkId).orElse(null) ?: return
        runCatching {
            notifications.notifyUser(
                userId = submission.studentId,
                title = "Homework graded: " + homework.title,
                message = "Your work was graded " + (submission.grade?.toString() ?: "") + "%. Open it to read the feedback.",
                type = NotificationType.HOMEWORK,
                urgency = NotificationUrgency.NORMAL,
                actionRoute = "homework/" + homework.id,
                actionLabel = "View result",
                metadata = mapOf("kind" to "homework_graded", "homeworkId" to homework.id),
            )
        }
    }

    private fun notifyReturned(submission: HomeworkSubmissionEntity, feedback: String?) {
        val homework = homeworkRepository.findById(submission.homeworkId).orElse(null) ?: return
        val snippet = feedback?.take(120)?.let { " " + it } ?: ""
        runCatching {
            notifications.notifyUser(
                userId = submission.studentId,
                title = "Homework returned: " + homework.title,
                message = "Your teacher asked for a revision." + snippet,
                type = NotificationType.HOMEWORK,
                urgency = NotificationUrgency.HIGH,
                actionRoute = "homework/" + homework.id,
                actionLabel = "Open homework",
                metadata = mapOf("kind" to "homework_returned", "homeworkId" to homework.id),
            )
        }
    }

    private fun requireTeacher(user: UserEntity) {
        if (user.role != Role.TEACHER) throw ApiException(ApiErrorCode.FORBIDDEN, "Teacher access only")
    }

    private fun apply(
        entity: HomeworkEntity,
        request: HomeworkUpsertRequest,
        clazz: TeacherClassEntity,
        teacher: UserEntity,
        kind: HomeworkKind,
        assignedStudentIds: List<String>,
        specializationReason: String?,
    ) {
        entity.classId = clazz.id
        entity.teacherId = teacher.id
        entity.teacherName = teacher.name
        entity.schoolId = clazz.schoolId
        entity.title = request.title.trim()
        entity.description = request.description.trim()
        entity.subject = request.subject.trim()
        entity.gradeLevel = request.gradeLevel
        entity.term = request.term ?: entity.term ?: termFor(entity.createdAt)
        entity.dueDate = Instant.ofEpochMilli(request.dueDate)
        val submissionType = parseSubmissionType(request.submissionType)
        if (submissionType == SubmissionType.PRACTICE_PAPER_REVIEW && !request.isDraft &&
            request.relatedPaperCode.isNullOrBlank() && request.relatedExamId.isNullOrBlank()
        ) {
            throw invalidArgument("relatedPaperCode or relatedExamId is required for PRACTICE_PAPER_REVIEW homework")
        }
        entity.submissionType = submissionType
        entity.gradingMode = request.gradingMode?.let { parseMode(it) }
        entity.isPracticePaperUnlocked = request.isPracticePaperUnlocked
        entity.relatedPaperCode = request.relatedPaperCode?.trim()?.takeIf { it.isNotEmpty() }
        entity.relatedDocumentId = request.relatedDocumentId?.trim()?.takeIf { it.isNotEmpty() }
        if (request.relatedExamId != null) {
            entity.relatedExamId = request.relatedExamId.trim().takeIf { it.isNotEmpty() }
        }
        // Null means an older client did not send the field; an empty string clears it.
        if (request.relatedMaterialId != null) {
            entity.relatedMaterialId = request.relatedMaterialId.trim().takeIf { it.isNotEmpty() }
        }
        if (request.cbcStrandTag != null) {
            entity.cbcStrandTag = request.cbcStrandTag.trim().takeIf { it.isNotEmpty() }
        }
        if (request.cbcSubStrandTag != null) {
            entity.cbcSubStrandTag = request.cbcSubStrandTag.trim().takeIf { it.isNotEmpty() }
        }
        entity.assignedStudentIds = codec.toJson(assignedStudentIds)
        entity.kind = kind
        entity.specializationReason = if (kind == HomeworkKind.SPECIALIZED) specializationReason else null
        // A specialized assignment is always class-scoped: it targets named learners.
        entity.scope = if (kind == HomeworkKind.SPECIALIZED) HomeworkScope.SCHOOL_GRADE_CLASS else parseScope(request.scope)
        entity.isDraft = request.isDraft
        entity.isActive = request.isActive
        entity.updatedAt = clock.instant()
    }

    /** Month heuristic fallback (Jan-Apr = 1, May-Aug = 2, Sep-Dec = 3). */
    private fun termFor(instant: Instant): ExamTerm = when (LocalDate.ofInstant(instant, clock.zone).monthValue) {
        1, 2, 3, 4 -> ExamTerm.TERM_1
        5, 6, 7, 8 -> ExamTerm.TERM_2
        else -> ExamTerm.TERM_3
    }

    private fun parseSubmissionType(raw: String): SubmissionType =
        runCatching { SubmissionType.valueOf(raw.trim().uppercase()) }.getOrNull()
            ?: throw invalidArgument("submissionType has an invalid value")

    private fun parseMode(raw: String): GradingMode =
        runCatching { GradingMode.valueOf(raw.trim().uppercase()) }.getOrNull()
            ?: throw invalidArgument("gradingMode has an invalid value")

    private fun parseKind(raw: String): HomeworkKind =
        runCatching { HomeworkKind.valueOf(raw.trim().uppercase()) }.getOrNull()
            ?: throw invalidArgument("kind has an invalid value")

    private fun parseScope(raw: String): HomeworkScope =
        runCatching { HomeworkScope.valueOf(raw.trim().uppercase()) }.getOrNull()
            ?: throw invalidArgument("scope has an invalid value")

    private fun studentName(studentId: UUID): String =
        userRepository.findById(studentId).map { it.name }.orElse("Student")

    internal fun toPayload(homework: HomeworkEntity, includeKeys: Boolean = true): HomeworkPayload = HomeworkPayload(
        id = homework.id,
        classId = homework.classId.toString(),
        teacherId = homework.teacherId.toString(),
        teacherName = homework.teacherName,
        schoolId = homework.schoolId?.toString(),
        title = homework.title,
        description = homework.description,
        subject = homework.subject,
        gradeLevel = homework.gradeLevel,
        term = homework.term,
        dueDate = homework.dueDate.toEpochMilli(),
        submissionType = homework.submissionType.name,
        checklistItems = codec.parseList(homework.checklistItems),
        gradingMode = homework.gradingMode?.name,
        isPracticePaperUnlocked = homework.isPracticePaperUnlocked,
        relatedPaperCode = homework.relatedPaperCode,
        relatedDocumentId = homework.relatedDocumentId,
        relatedExamId = homework.relatedExamId,
        relatedMaterialId = homework.relatedMaterialId,
        cbcStrandTag = homework.cbcStrandTag,
        cbcSubStrandTag = homework.cbcSubStrandTag,
        assignedStudentIds = codec.parseList(homework.assignedStudentIds),
        scope = homework.scope.name,
        kind = homework.kind.name,
        specializationReason = homework.specializationReason,
        isDraft = homework.isDraft,
        isActive = homework.isActive,
        createdAt = homework.createdAt.toEpochMilli(),
        questions = questionRepository.findAllByHomeworkIdOrderByOrderIndexAsc(homework.id)
            .map { q ->
                QuestionPayload(
                    id = q.clientId ?: q.id.toString(),
                    text = q.text,
                    type = q.qType.name,
                    options = codec.parseList(q.options),
                    correctAnswer = if (includeKeys) q.correctAnswer else null,
                    explanation = if (includeKeys) q.explanation else null,
                    points = q.points,
                    difficulty = 3,
                    topic = null,
                    subtopic = null,
                )
            },
    )

    private fun toSubmissionPayload(sub: HomeworkSubmissionEntity, studentName: String): SubmissionPayload {
        val homework = homeworkRepository.findById(sub.homeworkId).orElse(null)
        val questions = homework?.let { questionRepository.findAllByHomeworkIdOrderByOrderIndexAsc(it.id) }.orEmpty()
        val answers = sub.answersJson?.let { raw -> runCatching { mapper.readTree(raw) }.getOrNull() }
        val results = questionResults(questions, answers, includeKeys = true)
        return SubmissionPayload(
            id = sub.id.toString(),
            homeworkId = sub.homeworkId,
            studentId = sub.studentId.toString(),
            studentName = studentName,
            submissionText = sub.submissionText,
            attachmentUrl = sub.attachmentUrl,
            // Client vocabulary: a filed, not-yet-graded submission is SUBMITTED.
            status = if (sub.status == SubmissionStatus.PENDING) "SUBMITTED" else sub.status.name,
            submittedAt = sub.submittedAt.toEpochMilli(),
            grade = sub.grade,
            feedback = sub.feedback,
            cbcStrandTag = sub.cbcStrandTag,
            gradedAt = sub.gradedAt?.toEpochMilli(),
            isGraded = sub.status == SubmissionStatus.GRADED,
            answers = answers?.takeIf { it.isObject },
            questionResults = results,
            linkedExam = linkedExam(sub, homework),
        )
    }

    private fun questionResults(
        questions: List<HomeworkQuestionEntity>,
        answers: JsonNode?,
        includeKeys: Boolean,
    ): List<HomeworkQuestionResultPayload>? {
        if (questions.isEmpty()) return null
        return questions.map { q ->
            val userValue = answers?.get(q.id.toString()) ?: answers?.get(q.clientId ?: "")
            val outcome = autoGrader.grade(q.qType, q.correctAnswer, null, q.points, userValue)
            HomeworkQuestionResultPayload(
                questionId = q.clientId ?: q.id.toString(),
                questionText = q.text,
                userAnswer = userValue?.let(::answerText),
                correctAnswer = if (includeKeys) q.correctAnswer else null,
                explanation = if (includeKeys) q.explanation else null,
                isCorrect = outcome.isCorrect,
                pointsEarned = outcome.pointsEarned,
                points = q.points,
                requiresReview = !autoGrader.isAutoGradable(q.qType),
            )
        }
    }

    private fun linkedExam(sub: HomeworkSubmissionEntity, homework: HomeworkEntity?): LinkedExamSubmissionPayload? {
        val examRef = homework?.relatedExamId?.takeIf { it.isNotBlank() } ?: return null
        val exam = findExam(examRef) ?: return null
        val examSubmission = sub.linkedExamSubmissionId?.let { examSubmissionRepository.findById(it).orElse(null) }
            ?: examSubmissionRepository.findByUserIdAndExamId(sub.studentId, exam.id)
            ?: return null
        return LinkedExamSubmissionPayload(
            examId = exam.id.toString(),
            examTitle = exam.title,
            submissionId = examSubmission.id.toString(),
            score = examSubmission.score,
            totalPoints = examSubmission.totalPoints,
            percentage = examSubmission.percentage,
            submittedAt = examSubmission.submittedAt.toEpochMilli(),
        )
    }

    private fun answerText(node: JsonNode): String = when {
        node.isValueNode -> node.asString()
        node.isArray -> (0 until node.size()).joinToString(", ") { node.get(it).asString() }
        node.isObject -> node.properties().joinToString(", ") { it.key + ": " + it.value.asString() }
        else -> node.toString()
    }

    private companion object {
        const val SPECIALIZED_REASON_MIN = 5
        const val SPECIALIZED_REASON_MAX = 280
    }
}
