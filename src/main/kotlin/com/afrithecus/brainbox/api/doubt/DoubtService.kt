package com.afrithecus.brainbox.api.doubt

import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.classes.repository.TeacherClassRepository
import com.afrithecus.brainbox.api.common.domain.GradeNormalizer
import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.common.error.conflict
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.doubt.entity.DoubtAnswerEntity
import com.afrithecus.brainbox.api.doubt.entity.DoubtBookmarkEntity
import com.afrithecus.brainbox.api.doubt.entity.DoubtModerationEventEntity
import com.afrithecus.brainbox.api.doubt.entity.DoubtQuestionEntity
import com.afrithecus.brainbox.api.doubt.entity.DoubtVoteEntity
import com.afrithecus.brainbox.api.doubt.model.QuestionStatus
import com.afrithecus.brainbox.api.doubt.repository.DoubtAnswerRepository
import com.afrithecus.brainbox.api.doubt.repository.DoubtBookmarkRepository
import com.afrithecus.brainbox.api.doubt.repository.DoubtModerationEventRepository
import com.afrithecus.brainbox.api.doubt.repository.DoubtQuestionRepository
import com.afrithecus.brainbox.api.doubt.repository.DoubtVoteRepository
import com.afrithecus.brainbox.api.doubt.web.AnswerRequest
import com.afrithecus.brainbox.api.doubt.web.AskQuestionRequest
import com.afrithecus.brainbox.api.doubt.web.DoubtAnswerPayload
import com.afrithecus.brainbox.api.doubt.web.DoubtFreezeRequest
import com.afrithecus.brainbox.api.doubt.web.DoubtQuestionPayload
import com.afrithecus.brainbox.api.doubt.web.VoteResultPayload
import com.afrithecus.brainbox.api.exams.QuestionCodec
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.identity.repository.SchoolRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.temporal.ChronoUnit
import java.util.UUID

/**
 * Doubt solving forum (doc 05 §3): ask/list/detail, answers, accept-answer
 * (question author only), bookmarks, and up/down voting. Vote tallies are read
 * from doubt_votes (up = direction 1, down = direction -1) so the split stays
 * correct and a caller's own direction travels with every payload.
 *
 * The forum is a cross-school public space for authenticated users. School and
 * grade are snapshotted at ask time and used only as filters. Teachers moderate
 * with freeze/unfreeze (reason required, audited); a frozen question is
 * read-only and is hard-deleted after the 3-day retention window.
 */
@Service
class DoubtService(
    private val questionRepository: DoubtQuestionRepository,
    private val answerRepository: DoubtAnswerRepository,
    private val voteRepository: DoubtVoteRepository,
    private val bookmarkRepository: DoubtBookmarkRepository,
    private val moderationRepository: DoubtModerationEventRepository,
    private val membershipRepository: ClassMembershipRepository,
    private val classRepository: TeacherClassRepository,
    private val schoolRepository: SchoolRepository,
    private val userRepository: UserRepository,
    private val codec: QuestionCodec,
    private val clock: Clock,
) {

    // ------------------------------------------------------------- questions

    @Transactional
    fun ask(author: UserEntity, request: AskQuestionRequest): DoubtQuestionPayload {
        if (author.role != Role.STUDENT) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Only learners may ask questions; teachers answer and moderate")
        }
        val clientQuestionId = request.clientQuestionId?.trim()?.takeIf { it.isNotEmpty() }
        if (clientQuestionId != null) {
            questionRepository.findByAuthorIdAndClientQuestionId(author.id, clientQuestionId)?.let {
                return toQuestionPayload(it, authorName(it.authorId), author.id)
            }
        }
        val question = DoubtQuestionEntity().apply {
            title = request.title.trim()
            body = request.body.trim()
            subject = request.subject.trim()
            tags = codec.toJson(request.tags)
            authorId = author.id
            status = QuestionStatus.OPEN
            schoolId = resolveSchool(author)
            gradeLevel = resolveGrade(author)
            this.clientQuestionId = clientQuestionId
        }
        questionRepository.save(question)
        return toQuestionPayload(question, authorName(author.id), author.id)
    }

    @Transactional(readOnly = true)
    fun list(
        viewer: UserEntity,
        subject: String?,
        gradeLevel: String?,
        schoolId: String?,
        search: String?,
        sort: String?,
        filter: String?,
    ): List<DoubtQuestionPayload> {
        val normalizedFilter = filter?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (normalizedFilter != null && normalizedFilter != "frozen" && normalizedFilter != "bookmarked") {
            throw invalidArgument("filter must be frozen or bookmarked")
        }
        val moderator = isModerator(viewer)
        if (normalizedFilter == "frozen" && !moderator) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Only teachers can open the frozen queue")
        }
        val requestedSchool = schoolId?.trim()?.takeIf { it.isNotEmpty() }?.let {
            runCatching { UUID.fromString(it) }.getOrNull()
                ?: throw invalidArgument("schoolId is not a valid identifier")
        }
        val requestedGrade = gradeLevel?.trim()?.takeIf { it.isNotEmpty() }?.let { normaliseGrade(it) }

        var result = questionRepository.findAll()
        result = when (normalizedFilter) {
            // The frozen queue is the moderator's review surface, including
            // questions frozen by another school (the forum is cross-school).
            "frozen" -> result.filter { it.frozen }
            "bookmarked" -> result.filter {
                bookmarked(viewer.id, it.id) && (!it.frozen || it.authorId == viewer.id || moderator)
            }
            else -> result.filter { !it.frozen || it.authorId == viewer.id }
        }
        if (requestedSchool != null) {
            result = result.filter { it.schoolId == requestedSchool }
        }
        if (requestedGrade != null) {
            result = result.filter { it.gradeLevel != null && normaliseGrade(it.gradeLevel) == requestedGrade }
        }
        if (subject != null && subject.isNotBlank()) {
            result = result.filter { it.subject.equals(subject.trim(), ignoreCase = true) }
        }
        if (search != null && search.isNotBlank()) {
            val q = search.trim()
            result = result.filter {
                it.title.contains(q, ignoreCase = true) || it.body.contains(q, ignoreCase = true) ||
                    it.subject.contains(q, ignoreCase = true)
            }
        }
        val unansweredIds = if (sort == "unanswered") {
            result.filter { q -> answerRepository.countByQuestionId(q.id) == 0L }.map { it.id }.toSet()
        } else {
            emptySet()
        }
        if (sort == "unanswered") {
            result = result.filter { it.id in unansweredIds }
        }
        result = when (sort) {
            "popular" -> result.sortedWith(
                compareByDescending<DoubtQuestionEntity> { it.voteCount }
                    .thenByDescending { it.createdAt }
            )
            "recent", null, "" -> result.sortedByDescending { it.createdAt }
            "unanswered" -> result.sortedByDescending { it.createdAt }
            else -> throw invalidArgument("sort must be recent, popular or unanswered")
        }
        val schoolNames = schoolNames()
        return result.map { toQuestionPayload(it, authorName(it.authorId), viewer.id, schoolNames) }
    }

    @Transactional
    fun detail(viewer: UserEntity, questionIdRaw: String): DoubtQuestionPayload {
        val question = findQuestion(questionIdRaw)
        requireVisible(question, viewer)
        question.viewCount = question.viewCount + 1
        questionRepository.save(question)
        return toQuestionPayload(question, authorName(question.authorId), viewer.id)
    }

    /** Toggles the caller's bookmark and returns the refreshed question. */
    @Transactional
    fun bookmark(actor: UserEntity, questionIdRaw: String): DoubtQuestionPayload {
        val question = findQuestion(questionIdRaw)
        requireVisible(question, actor)
        requireWritable(question)
        val existing = bookmarkRepository.findByUserIdAndQuestionId(actor.id, question.id)
        if (existing != null) {
            bookmarkRepository.delete(existing)
        } else {
            bookmarkRepository.save(
                DoubtBookmarkEntity().apply {
                    userId = actor.id
                    this.questionId = question.id
                    createdAt = clock.instant()
                }
            )
        }
        return toQuestionPayload(question, authorName(question.authorId), actor.id)
    }

    // -------------------------------------------------------------- answers

    @Transactional(readOnly = true)
    fun answers(viewer: UserEntity, questionIdRaw: String): List<DoubtAnswerPayload> {
        val question = findQuestion(questionIdRaw)
        requireVisible(question, viewer)
        return answerRepository.findAllByQuestionId(question.id)
            .sortedWith(compareByDescending<DoubtAnswerEntity> { it.isAccepted }
                .thenByDescending { it.voteCount }
                .thenBy { it.createdAt })
            .map { toAnswerPayload(it, authorName(it.authorId), viewer.id) }
    }

    @Transactional
    fun postAnswer(author: UserEntity, questionIdRaw: String, request: AnswerRequest): DoubtAnswerPayload {
        if (author.role != Role.TEACHER && author.role != Role.STUDENT) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Only teachers and students may answer doubts")
        }
        val question = findQuestion(questionIdRaw)
        requireVisible(question, author)
        requireWritable(question)
        if (question.status == QuestionStatus.CLOSED) throw conflict("Question is closed")
        val answer = DoubtAnswerEntity().apply {
            this.questionId = question.id
            body = request.body.trim()
            authorId = author.id
            authorRole = if (author.role == Role.TEACHER) "TEACHER" else "STUDENT"
            createdAt = clock.instant()
            updatedAt = clock.instant()
        }
        answerRepository.save(answer)
        if (question.status == QuestionStatus.OPEN) {
            question.status = QuestionStatus.ANSWERED
            questionRepository.save(question)
        }
        return toAnswerPayload(answer, authorName(author.id), author.id)
    }

    /** Only the question author may accept; returns the refreshed question. */
    @Transactional
    fun acceptAnswer(actor: UserEntity, answerIdRaw: String): DoubtQuestionPayload {
        val answer = findAnswer(answerIdRaw)
        val question = questionRepository.findById(answer.questionId).orElse(null)
            ?: throw notFound("Question not found")
        requireVisible(question, actor)
        requireWritable(question)
        if (question.authorId != actor.id) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Only the question author can accept an answer")
        }
        answerRepository.findAllByQuestionId(question.id).forEach {
            it.isAccepted = it.id == answer.id
            it.updatedAt = clock.instant()
        }
        question.status = QuestionStatus.CLOSED
        questionRepository.save(question)
        return toQuestionPayload(question, authorName(question.authorId), actor.id)
    }

    // ------------------------------------------------------------ moderation

    /**
     * Teacher moderation. Freezing requires a reason, is allowed on any school's
     * question (the forum is cross-school), and is audited. Unfreezing clears the
     * frozen fields and records the moderator's identity too.
     */
    @Transactional
    fun setFrozen(actor: UserEntity, questionIdRaw: String, request: DoubtFreezeRequest): DoubtQuestionPayload {
        requireModerator(actor)
        val question = findQuestion(questionIdRaw)
        val reason = request.reason?.trim()?.takeIf { it.isNotEmpty() }
        if (request.frozen) {
            if (reason == null) throw invalidArgument("A reason is required to freeze a question")
            question.frozen = true
            question.frozenReason = reason
            question.frozenAt = clock.instant()
            question.frozenBy = actor.id
        } else {
            question.frozen = false
            question.frozenReason = null
            question.frozenAt = null
            question.frozenBy = null
        }
        questionRepository.save(question)
        recordModeration(actor, question, if (request.frozen) "FREEZE" else "UNFREEZE", reason)
        return toQuestionPayload(question, authorName(question.authorId), actor.id)
    }

    /** Hard-deletes frozen questions past the retention window; returns the count. */
    @Transactional
    fun purgeExpiredFrozen(): Int {
        val cutoff = clock.instant().minus(FROZEN_RETENTION_DAYS, ChronoUnit.DAYS)
        val expired = questionRepository.findAllByFrozenTrueAndFrozenAtBefore(cutoff)
        expired.forEach { question ->
            recordModeration(null, question, "DELETE_FROZEN", "Frozen retention expired")
            questionRepository.delete(question)
        }
        return expired.size
    }

    // --------------------------------------------------------------- voting

    /**
     * Toggle semantics: a first vote records the direction, the same direction
     * again removes it, and the opposite direction switches it. New up/down
     * tallies are counted from doubt_votes.
     */
    @Transactional
    fun vote(voter: UserEntity, targetType: String, targetIdRaw: String, voteType: String): VoteResultPayload {
        val normalizedTarget = when (targetType) {
            "question", "answer" -> targetType
            else -> throw invalidArgument("vote target must be question or answer")
        }
        val direction = when (voteType.trim().lowercase()) {
            "up" -> 1
            "down" -> -1
            else -> throw invalidArgument("voteType must be up or down")
        }
        val targetId = parseUuid(targetIdRaw, "targetId")
        when (normalizedTarget) {
            "question" -> {
                val question = findQuestionById(targetId)
                requireVisible(question, voter)
                requireWritable(question)
            }
            else -> {
                val answer = findAnswerById(targetId)
                val question = questionRepository.findById(answer.questionId).orElse(null)
                    ?: throw notFound("Question not found")
                requireVisible(question, voter)
                requireWritable(question)
            }
        }
        val existing = voteRepository.findByVoterIdAndTargetTypeAndTargetId(voter.id, normalizedTarget, targetId)
        val message = when {
            existing == null -> {
                voteRepository.save(
                    DoubtVoteEntity().apply {
                        voterId = voter.id
                        this.targetType = normalizedTarget
                        this.targetId = targetId
                        this.direction = direction
                        createdAt = clock.instant()
                    }
                )
                "Vote recorded"
            }
            existing.direction == direction -> {
                voteRepository.delete(existing)
                "Vote removed"
            }
            else -> {
                existing.direction = direction
                voteRepository.save(existing)
                "Vote updated"
            }
        }
        syncVoteCount(normalizedTarget, targetId)
        return VoteResultPayload(
            success = true,
            newUpvotes = upvotes(normalizedTarget, targetId),
            newDownvotes = downvotes(normalizedTarget, targetId),
            message = message,
        )
    }

    /** Keeps the denormalised vote_count column equal to up minus down. */
    private fun syncVoteCount(targetType: String, targetId: UUID) {
        val score = upvotes(targetType, targetId) - downvotes(targetType, targetId)
        when (targetType) {
            "question" -> {
                val question = findQuestionById(targetId)
                question.voteCount = score
                questionRepository.save(question)
            }
            else -> {
                val answer = findAnswerById(targetId)
                answer.voteCount = score
                answer.updatedAt = clock.instant()
                answerRepository.save(answer)
            }
        }
    }

    // ------------------------------------------------------------ internals

    private fun isModerator(user: UserEntity): Boolean =
        user.role == Role.TEACHER || user.role == Role.ADMIN

    private fun requireModerator(user: UserEntity) {
        if (!isModerator(user)) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "Only teachers can moderate the doubt forum")
        }
    }

    /** Frozen questions are visible to their author and to teachers/admins only. */
    private fun requireVisible(question: DoubtQuestionEntity, viewer: UserEntity) {
        if (!question.frozen) return
        if (question.authorId == viewer.id || isModerator(viewer)) return
        throw notFound("Question not found")
    }

    private fun requireWritable(question: DoubtQuestionEntity) {
        if (question.frozen) throw conflict("This question is frozen and cannot be edited")
    }

    private fun normaliseGrade(raw: String?): String? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val key = GradeNormalizer.canonicalKey(value) ?: return value
        return "Grade $key"
    }

    private fun resolveSchool(author: UserEntity): UUID? {
        author.schoolId?.let { return it }
        return memberships(author).firstNotNullOfOrNull { membership ->
            classRepository.findById(membership.classId).orElse(null)?.schoolId
        }
    }

    private fun resolveGrade(author: UserEntity): String? {
        normaliseGrade(author.gradeLevel)?.let { return it }
        return memberships(author).firstNotNullOfOrNull { membership ->
            classRepository.findById(membership.classId).orElse(null)?.gradeLevel?.let { normaliseGrade(it) }
        }
    }

    private fun memberships(author: UserEntity) =
        if (author.role == Role.STUDENT) membershipRepository.findAllByStudentId(author.id) else emptyList()

    private fun schoolNames(): Map<UUID, String> =
        schoolRepository.findAll().associate { it.id to it.name }

    private fun recordModeration(
        actor: UserEntity?,
        question: DoubtQuestionEntity,
        action: String,
        reason: String?,
    ) {
        moderationRepository.save(
            DoubtModerationEventEntity().apply {
                questionId = question.id
                questionTitle = question.title
                moderatorId = actor?.id
                moderatorSchoolId = actor?.schoolId
                this.action = action
                this.reason = reason
            }
        )
    }

    private fun upvotes(targetType: String, targetId: UUID): Int =
        voteRepository.countByTargetTypeAndTargetIdAndDirection(targetType, targetId, 1).toInt()

    private fun downvotes(targetType: String, targetId: UUID): Int =
        voteRepository.countByTargetTypeAndTargetIdAndDirection(targetType, targetId, -1).toInt()

    private fun currentVote(viewerId: UUID?, targetType: String, targetId: UUID): Int =
        viewerId?.let {
            voteRepository.findByVoterIdAndTargetTypeAndTargetId(it, targetType, targetId)?.direction
        } ?: 0

    private fun bookmarked(viewerId: UUID?, questionId: UUID): Boolean =
        viewerId != null && bookmarkRepository.existsByUserIdAndQuestionId(viewerId, questionId)

    private fun findQuestion(raw: String): DoubtQuestionEntity =
        findQuestionById(parseUuid(raw, "questionId"))

    private fun findQuestionById(id: UUID): DoubtQuestionEntity =
        questionRepository.findById(id).orElseThrow { notFound("Question not found") }

    private fun findAnswer(raw: String): DoubtAnswerEntity =
        findAnswerById(parseUuid(raw, "answerId"))

    private fun findAnswerById(id: UUID): DoubtAnswerEntity =
        answerRepository.findById(id).orElseThrow { notFound("Answer not found") }

    private fun authorName(userId: UUID): String =
        userRepository.findById(userId).map { it.name }.orElse("User")

    private fun parseUuid(raw: String, field: String): UUID =
        runCatching { UUID.fromString(raw) }.getOrNull()
            ?: throw invalidArgument(field + " is not a valid identifier")

    private fun toQuestionPayload(
        q: DoubtQuestionEntity,
        author: String,
        viewerId: UUID?,
        schoolNames: Map<UUID, String>? = null,
    ): DoubtQuestionPayload {
        val accepted = answerRepository.findByQuestionIdAndIsAcceptedTrue(q.id)
        val schoolName = q.schoolId?.let { id ->
            schoolNames?.get(id) ?: schoolRepository.findById(id).orElse(null)?.name
        }
        return DoubtQuestionPayload(
            id = q.id.toString(),
            title = q.title,
            body = q.body,
            subject = q.subject,
            tags = codec.parseList(q.tags),
            authorId = q.authorId.toString(),
            authorName = author,
            status = q.status.name,
            upvotes = upvotes("question", q.id),
            downvotes = downvotes("question", q.id),
            answerCount = answerRepository.countByQuestionId(q.id).toInt(),
            viewCount = q.viewCount,
            createdAt = q.createdAt.toEpochMilli(),
            isAcceptedAnswer = accepted != null,
            acceptedAnswerId = accepted?.id?.toString(),
            currentUserVote = currentVote(viewerId, "question", q.id),
            isBookmarked = bookmarked(viewerId, q.id),
            schoolId = q.schoolId?.toString(),
            schoolName = schoolName,
            gradeLevel = q.gradeLevel,
            isFrozen = q.frozen,
            frozenReason = q.frozenReason,
            frozenAt = q.frozenAt?.toEpochMilli(),
        )
    }

    private fun toAnswerPayload(a: DoubtAnswerEntity, author: String, viewerId: UUID?): DoubtAnswerPayload =
        DoubtAnswerPayload(
            id = a.id.toString(),
            questionId = a.questionId.toString(),
            body = a.body,
            authorId = a.authorId.toString(),
            authorName = author,
            authorRole = a.authorRole,
            isAccepted = a.isAccepted,
            upvotes = upvotes("answer", a.id),
            downvotes = downvotes("answer", a.id),
            currentUserVote = currentVote(viewerId, "answer", a.id),
            createdAt = a.createdAt.toEpochMilli(),
        )

    companion object {
        const val FROZEN_RETENTION_DAYS = 3L
    }
}
