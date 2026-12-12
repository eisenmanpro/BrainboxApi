package com.afrithecus.brainbox.api.learning

import com.afrithecus.brainbox.api.classchat.repository.ClassGroupMemberRepository
import com.afrithecus.brainbox.api.classchat.repository.ClassGroupMessageRepository
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.exams.repository.ExamQuestionRepository
import com.afrithecus.brainbox.api.exams.repository.ExamRepository
import com.afrithecus.brainbox.api.exams.repository.ExamSubmissionRepository
import com.afrithecus.brainbox.api.homework.repository.HomeworkRepository
import com.afrithecus.brainbox.api.homework.repository.HomeworkSubmissionRepository
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.learning.entity.LearningContentEntity
import com.afrithecus.brainbox.api.learning.entity.LearningPostEntity
import com.afrithecus.brainbox.api.learning.repository.LearningContentRepository
import com.afrithecus.brainbox.api.learning.repository.LearningContentSessionRepository
import com.afrithecus.brainbox.api.learning.repository.LearningPostRepository
import com.afrithecus.brainbox.api.learning.repository.LearningProgressRepository
import com.afrithecus.brainbox.api.learning.repository.LearningViewRepository
import com.afrithecus.brainbox.api.learning.repository.MaterialShareGrantRepository
import com.afrithecus.brainbox.api.learning.web.MaterialInsightPayload
import com.afrithecus.brainbox.api.learning.web.MaterialInsightSourcePayload
import com.afrithecus.brainbox.api.learning.web.MaterialInsightStrandPayload
import com.afrithecus.brainbox.api.learning.web.MaterialInsightSummaryItem
import com.afrithecus.brainbox.api.learning.web.MaterialInsightSummaryPayload
import com.afrithecus.brainbox.api.learning.web.MaterialInsightTrendPayload
import com.afrithecus.brainbox.api.learning.web.StudentEngagementPayload
import com.afrithecus.brainbox.api.messaging.repository.MessageRepository
import com.afrithecus.brainbox.api.traditional.model.TraditionalExamStatus
import com.afrithecus.brainbox.api.traditional.repository.TraditionalExamRepository
import com.afrithecus.brainbox.api.traditional.repository.TraditionalExamSubjectRepository
import com.afrithecus.brainbox.api.traditional.repository.TraditionalMarkRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Composes the "many sources acting as one" material insight:
 *
 *  - learning progress, view days and tracked active time;
 *  - linked homework submissions and grades;
 *  - linked adaptive exams/quizzes and their marked questions;
 *  - paper-exam subject performance mapped to CBC strands;
 *  - direct/group message shares;
 *  - the material's own strand tags.
 *
 * Event metrics are windowed by [range]. Linked-resource counts stay lifetime so
 * a material does not disappear from the report just because its assignment
 * predates the selected window.
 */
@Service
class MaterialInsightService(
    private val progressRepository: LearningProgressRepository,
    private val viewRepository: LearningViewRepository,
    private val sessionRepository: LearningContentSessionRepository,
    private val userRepository: UserRepository,
    private val postRepository: LearningPostRepository,
    private val contentRepository: LearningContentRepository,
    private val homeworkRepository: HomeworkRepository,
    private val homeworkSubmissionRepository: HomeworkSubmissionRepository,
    private val membershipRepository: ClassMembershipRepository,
    private val examRepository: ExamRepository,
    private val examSubmissionRepository: ExamSubmissionRepository,
    private val examQuestionRepository: ExamQuestionRepository,
    private val messageRepository: MessageRepository,
    private val groupMessageRepository: ClassGroupMessageRepository,
    private val groupMembers: ClassGroupMemberRepository,
    private val shareGrantRepository: MaterialShareGrantRepository,
    private val traditionalExamRepository: TraditionalExamRepository,
    private val traditionalSubjectRepository: TraditionalExamSubjectRepository,
    private val traditionalMarkRepository: TraditionalMarkRepository,
    private val strandResolver: CbcStrandResolver,
    private val mapper: ObjectMapper,
    private val clock: Clock,
) {

    private data class StrandAccumulator(
        val ref: StrandRef,
        val scores: MutableList<Double> = mutableListOf(),
        val sources: MutableSet<String> = linkedSetOf(),
        val affected: MutableSet<UUID> = linkedSetOf(),
    )

    private data class Window(
        val key: String,
        val from: Instant?,
        val to: Instant,
        /** Non-null for weekly buckets. Null means monthly buckets (all time). */
        val weeks: Int?,
    )

    @Transactional(readOnly = true)
    fun insight(
        teacher: UserEntity,
        content: LearningContentEntity,
        post: LearningPostEntity,
        range: String = DEFAULT_RANGE,
    ): MaterialInsightPayload {
        val window = window(range)
        val materialId = content.id.toString()
        val postId = content.postId
        val materialIds = listOf(materialId)

        val allProgress = progressRepository.findAllByPostId(postId)
        val allViews = viewRepository.findAllByPostId(postId)
        val allSessions = sessionRepository.findAllByPostId(postId)
        val progress = allProgress.filter { inWindow(it.lastViewedAt, window) }
        val views = allViews.filter { inWindow(it.createdAt, window) }
        val sessions = allSessions.filter { inWindow(it.endedAt, window) }
        val progressByUser = progress.associateBy { it.userId }
        val timeByUser = sessions.groupBy { it.userId }
            .mapValues { (_, rows) -> rows.sumOf { it.activeSeconds.toLong() } }
        val timeTrackedLearners = timeByUser.count { it.value > 0 }
        val averageTime = if (timeTrackedLearners == 0) null else round2(timeByUser.values.filter { it > 0 }.average())
        val viewerIds = (progress.map { it.userId } + views.map { it.userId } + sessions.map { it.userId }).distinct()
        val viewerUsers = userRepository.findAllById(viewerIds).associateBy { it.id }
        val completions = progress.count { it.completed }
        val uniqueViewers = viewerIds.size
        val completionRate = if (uniqueViewers == 0) 0.0 else round2(completions.toDouble() / uniqueViewers)
        val scores = progress.mapNotNull { it.quizScore.takeIf { score -> score >= 0 }?.toDouble() }
        val averageQuiz = if (scores.isEmpty()) null else round2(scores.average())

        val engagement = viewerIds.mapNotNull { userId ->
            val user = viewerUsers[userId] ?: return@mapNotNull null
            val row = progressByUser[userId]
            val last = maxOf(
                row?.lastViewedAt?.toEpochMilli() ?: 0L,
                views.filter { it.userId == userId }.maxOfOrNull { it.createdAt.toEpochMilli() } ?: 0L,
                sessions.filter { it.userId == userId }.maxOfOrNull { it.endedAt.toEpochMilli() } ?: 0L,
            )
            StudentEngagementPayload(
                studentId = userId.toString(),
                studentName = user.name,
                status = if (row?.completed == true) "COMPLETED" else "VIEWED",
                timeSpentSeconds = timeByUser[userId] ?: 0L,
                lastAccessedAt = last,
                quizScore = row?.quizScore?.takeIf { it >= 0 },
            )
        }.sortedByDescending { it.lastAccessedAt }

        val homeworkRows = homeworkRepository
            .findAllByRelatedMaterialIdInAndIsDraftFalseAndIsActiveTrue(materialIds)
            .filter { it.teacherId == teacher.id }
        val homeworkIds = homeworkRows.map { it.id }
        val allHomeworkSubmissions = if (homeworkIds.isEmpty()) emptyList() else homeworkSubmissionRepository
            .findAllByHomeworkIdIn(homeworkIds)
        val homeworkSubmissions = allHomeworkSubmissions.filter { inWindow(it.submittedAt, window) }
        val gradedHomework = homeworkSubmissions.mapNotNull { it.grade }
        val homeworkAverage = if (gradedHomework.isEmpty()) null else round2(gradedHomework.average())
        val assigned = linkedSetOf<UUID>()
        homeworkRows.forEach { hw ->
            val ids = parseAssignedIds(hw.assignedStudentIds)
            if (ids.isNotEmpty()) assigned += ids else assigned += membershipRepository.findAllByClassId(hw.classId).map { it.studentId }
        }

        val examRows = materialIds
            .flatMap { examRepository.findAllByRelatedMaterialId(it) }
            .filter { it.createdBy == teacher.id }
            .distinctBy { it.id }
        val allExamSubmissions = if (examRows.isEmpty()) emptyList() else examSubmissionRepository
            .findAllByExamIdIn(examRows.map { it.id })
        val examSubmissions = allExamSubmissions.filter { inWindow(it.submittedAt, window) }
        val examAverage = if (examSubmissions.isEmpty()) null else round2(examSubmissions.map { it.percentage }.average())
        examRows.forEach { exam ->
            val targets = parseAssignedIds(exam.assignedStudentIds)
            if (targets.isNotEmpty()) {
                assigned += targets
            } else {
                exam.classId?.let { classId ->
                    assigned += membershipRepository.findAllByClassId(classId).map { it.studentId }
                }
            }
        }

        // A message/group/class share delivers the material to its recipients even when
        // no homework or exam references it. Count that audience as assigned reach.
        shareGrantRepository.findAllByMaterialIdIn(materialIds)
            .filter { it.revokedAt == null }
            .forEach { grant ->
                grant.userId?.let { assigned.add(it) }
                grant.groupId?.let { groupId ->
                    assigned += groupMembers.findAllByGroupIdOrderByMemberNameAsc(groupId).map { it.memberId }
                }
                grant.classId?.let { classId ->
                    assigned += membershipRepository.findAllByClassId(classId).map { it.studentId }
                }
            }

        val ownTags = listOfNotNull(post.cbcStrand, post.cbcSubStrand)
            .filter { it.isNotBlank() }
            .mapNotNull { strandResolver.resolve(it, post.subject, post.gradeLevel) }
        val aggregate = linkedMapOf<String, StrandAccumulator>()
        fun key(ref: StrandRef) = ref.taxonomy.name + ":" + ref.code.lowercase()
        fun add(ref: StrandRef, score: Double?, source: String, learnerId: UUID? = null) {
            val k = key(ref)
            val row = aggregate.getOrPut(k) { StrandAccumulator(ref) }
            if (score != null) row.scores += score
            row.sources += source
            if (learnerId != null && score != null && score < 50.0) row.affected += learnerId
        }
        ownTags.forEach { add(it, null, "MATERIAL") }

        homeworkRows.forEach { hw ->
            val tags = listOfNotNull(hw.cbcStrandTag, hw.cbcSubStrandTag)
                .filter { it.isNotBlank() }
                .mapNotNull { strandResolver.resolve(it, hw.subject, hw.gradeLevel.toString()) }
            val rows = homeworkSubmissions.filter { it.homeworkId == hw.id }
            rows.forEach { submission ->
                tags.forEach { ref -> add(ref, submission.grade?.toDouble(), "HOMEWORK", submission.studentId) }
            }
            if (rows.isEmpty()) {
                tags.forEach { add(it, null, "HOMEWORK") }
            }
        }

        examRows.forEach { exam ->
            val questions = examQuestionRepository.findAllByExamIdOrderByOrderIndexAsc(exam.id)
            val tagged = questions.filter { !it.cbcStrandTag.isNullOrBlank() }
            val byId = questions.associateBy { it.id.toString() }
            val examSubs = examSubmissions.filter { it.examId == exam.id }
            if (tagged.isEmpty()) return@forEach
            examSubs.forEach { submission ->
                val results = parseQuestionResults(submission.questionResults)
                if (results.isEmpty()) {
                    // Older submissions may only have the aggregate percentage. Attribute
                    // that to every tagged question rather than dropping the evidence.
                    tagged.forEach { question ->
                        val ref = strandResolver.resolve(question.cbcStrandTag, exam.subject, exam.gradeLevel?.toString()) ?: return@forEach
                        add(ref, submission.percentage.toDouble(), "EXAM", submission.userId)
                    }
                } else {
                    results.forEach { result ->
                        val question = byId[result.questionId] ?: return@forEach
                        val ref = strandResolver.resolve(question.cbcStrandTag, exam.subject, exam.gradeLevel?.toString()) ?: return@forEach
                        if (question.points <= 0) return@forEach
                        val pct = result.pointsEarned * 100.0 / question.points
                        add(ref, pct, "EXAM", submission.userId)
                    }
                }
            }
        }

        val paperStrands = paperExamStrands(teacher, post, window)
        paperStrands.scores.forEach { (ref, values) ->
            values.forEach { (score, learner) -> add(ref, score, "PAPER_EXAM", learner) }
        }

        val messageRows = messageRepository.findAllByRelatedMaterialIdAndSenderIdOrderByCreatedAtDesc(materialId, teacher.id)
            .filter { inWindow(it.createdAt, window) }
        val groupRows = groupMessageRepository.findAllByRelatedMaterialIdAndSenderIdOrderByCreatedAtDesc(materialId, teacher.id)
            .filter { inWindow(it.createdAt, window) }
        val messageCount = messageRows.size
        val groupCount = groupRows.size

        val cbc = aggregate.values.map { row ->
            val average = if (row.scores.isEmpty()) null else round2(row.scores.average())
            MaterialInsightStrandPayload(
                code = row.ref.code,
                name = row.ref.name,
                subject = row.ref.subject,
                score = average,
                sampleSize = row.scores.size,
                affectedLearners = row.affected.size,
                sources = row.sources.toList(),
                isWeak = average != null && average < 50.0,
            )
        }.sortedWith(compareBy<MaterialInsightStrandPayload> { it.score ?: 101.0 }.thenBy { it.name })

        val sources = listOf(
            MaterialInsightSourcePayload("LEARNING", "Learning activity", views.size, true, "${uniqueViewers} unique viewers · ${views.size} view-days"),
            MaterialInsightSourcePayload("HOMEWORK", "Homework", homeworkRows.size, true, "${homeworkSubmissions.size} submissions · ${gradedHomework.size} graded"),
            MaterialInsightSourcePayload("EXAM", "Exams & quizzes", examRows.size, true, "${examSubmissions.size} submissions"),
            MaterialInsightSourcePayload("PAPER_EXAM", "Paper exams", paperStrands.examCount, true, "${paperStrands.scores.values.sumOf { it.size }} strand samples"),
            MaterialInsightSourcePayload("MESSAGE", "Messages", messageCount + groupCount, true, "${messageCount} direct · ${groupCount} group"),
        )

        // "Not opened" is assigned minus every learner who engaged. A linked homework
        // or exam submission is engagement even when it never produced a view row.
        val submittedIds = (allHomeworkSubmissions.map { it.studentId } +
            allExamSubmissions.map { it.userId }).toSet()
        val openedIds = viewerIds.toSet() + submittedIds
        val notOpenedIds = assigned.filter { it !in openedIds }
        val notOpenedNames = if (notOpenedIds.isEmpty()) {
            emptyList()
        } else {
            userRepository.findAllById(notOpenedIds).map { it.name }.filter { it.isNotBlank() }.sorted()
        }

        val trend = trend(progress.map { it.lastViewedAt }, views.map { it.createdAt }, window)

        return MaterialInsightPayload(
            materialId = materialId,
            postId = postId.toString(),
            generatedAt = clock.millis(),
            assignedLearners = assigned.size,
            deliveredLearners = assigned.size,
            openedLearners = openedIds.size,
            completedLearners = completions,
            notOpenedLearners = notOpenedIds.size,
            notOpenedStudentNames = notOpenedNames,
            uniqueViewers = uniqueViewers,
            viewDays = views.size,
            completions = completions,
            completionRate = completionRate,
            averageTimeSpentSeconds = averageTime?.toLong(),
            averageQuizScore = averageQuiz,
            range = window.key,
            rangeFrom = window.from?.toEpochMilli(),
            rangeTo = window.to.toEpochMilli(),
            timeTracked = timeTrackedLearners > 0,
            timeTrackedLearners = timeTrackedLearners,
            totalTimeSpentSeconds = timeByUser.values.sum(),
            linkedHomework = homeworkRows.size,
            linkedExams = examRows.size,
            sharedMessages = messageCount,
            sharedGroups = groupCount,
            homeworkSubmissions = homeworkSubmissions.size,
            homeworkGraded = gradedHomework.size,
            homeworkAverage = homeworkAverage,
            examSubmissions = examSubmissions.size,
            examAverage = examAverage,
            paperExamStrands = paperStrands.scores.size,
            sources = sources,
            cbcStrands = cbc,
            trend = trend,
            studentEngagement = engagement,
            partial = homeworkRows.isEmpty() && examRows.isEmpty() && messageCount == 0 && groupCount == 0 && views.isEmpty(),
        )
    }

    /** Library-wide rollup. The client never has to fan out one call per material. */
    @Transactional(readOnly = true)
    fun summary(teacher: UserEntity, range: String = DEFAULT_RANGE): MaterialInsightSummaryPayload {
        val window = window(range)
        val posts = postRepository.findAllByCreatedByOrderByCreatedAtDesc(teacher.id).filter { it.sourceExamId == null }
        val blocks = if (posts.isEmpty()) emptyList() else contentRepository.findAllByPostIdIn(posts.map { it.id })
            .groupBy { it.postId }
            .mapNotNull { (_, rows) -> rows.minByOrNull { it.orderIndex } }
        val rows = blocks.mapNotNull { content ->
            val post = posts.firstOrNull { it.id == content.postId } ?: return@mapNotNull null
            val payload = insight(teacher, content, post, range)
            MaterialInsightSummaryItem(
                materialId = content.id.toString(),
                postId = post.id.toString(),
                title = post.title,
                type = content.contentTypeLabel ?: content.contentType.name,
                status = post.status,
                subject = post.subject,
                gradeLevel = post.gradeLevel,
                assignedLearners = payload.assignedLearners,
                openedLearners = payload.openedLearners,
                completedLearners = payload.completedLearners,
                notOpenedLearners = payload.notOpenedLearners,
                completionRate = payload.completionRate,
                averageQuizScore = payload.averageQuizScore,
                averageTimeSpentSeconds = payload.averageTimeSpentSeconds,
                timeTracked = payload.timeTracked,
                weakStrandNames = payload.cbcStrands.filter { it.isWeak }.map { it.name },
                cbcStrands = payload.cbcStrands,
                sources = payload.sources,
                partial = payload.partial,
                updatedAt = post.updatedAt.toEpochMilli(),
            ) to payload
        }.sortedByDescending { it.first.updatedAt }

        val truncated = rows.size > SUMMARY_LIMIT
        val visible = rows.take(SUMMARY_LIMIT)
        val payloads = rows.map { it.second }
        val weak = payloads.flatMap { it.cbcStrands }.filter { it.isWeak }
            .distinctBy { (it.code ?: it.name).lowercase() + ":" + (it.subject ?: "") }
            .sortedBy { it.name }
        val sourceTotals = payloads.flatMap { it.sources }
            .groupBy { it.key }
            .map { (key, list) ->
                MaterialInsightSourcePayload(
                    key = key,
                    label = list.first().label,
                    count = list.sumOf { it.count },
                    available = list.any { it.available },
                    detail = list.map { it.detail }.filter { it.isNotBlank() }.distinct().joinToString(" · "),
                )
            }
        val trend = if (payloads.isEmpty()) emptyList() else {
            val size = payloads.first().trend.size
            (0 until size).map { index ->
                MaterialInsightTrendPayload(
                    label = payloads.first().trend.getOrNull(index)?.label.orEmpty(),
                    views = payloads.sumOf { it.trend.getOrNull(index)?.views ?: 0 },
                    completions = payloads.sumOf { it.trend.getOrNull(index)?.completions ?: 0 },
                )
            }
        }
        val trackedLearners = payloads.sumOf { it.timeTrackedLearners }
        val trackedSeconds = payloads.sumOf { it.totalTimeSpentSeconds }
        return MaterialInsightSummaryPayload(
            generatedAt = clock.millis(),
            range = window.key,
            rangeFrom = window.from?.toEpochMilli(),
            rangeTo = window.to.toEpochMilli(),
            materials = rows.size,
            assignedLearners = payloads.sumOf { it.assignedLearners },
            openedLearners = payloads.sumOf { it.openedLearners },
            completedLearners = payloads.sumOf { it.completedLearners },
            notOpenedLearners = payloads.sumOf { it.notOpenedLearners },
            uniqueViewers = payloads.sumOf { it.uniqueViewers },
            viewDays = payloads.sumOf { it.viewDays },
            averageTimeSpentSeconds = if (trackedLearners == 0 || trackedSeconds <= 0) null else trackedSeconds / trackedLearners,
            timeTracked = trackedLearners > 0,
            weakStrands = weak,
            sources = sourceTotals,
            trend = trend,
            items = visible.map { it.first },
            truncated = truncated,
            partial = payloads.any { it.partial },
        )
    }

    private data class PaperStrands(
        val scores: Map<StrandRef, List<Pair<Double, UUID>>>,
        val examCount: Int,
    )

    /**
     * Paper exams do not carry a material id, so the link is the curriculum edge:
     * same school, grade and learning area. Only finalized/published sessions are
     * evidence; a draft capture session is not a result.
     */
    private fun paperExamStrands(teacher: UserEntity, post: LearningPostEntity, window: Window): PaperStrands {
        val schoolId = teacher.schoolId ?: return PaperStrands(emptyMap(), 0)
        val grade = post.gradeLevel?.takeIf { it.isNotBlank() } ?: return PaperStrands(emptyMap(), 0)
        val wantedSubject = strandResolver.subjectKey(post.customSubjectName ?: post.subject)
        if (wantedSubject.isEmpty()) return PaperStrands(emptyMap(), 0)
        val exams = traditionalExamRepository.findAllBySchoolIdOrderByCreatedAtDesc(schoolId)
            .filter { gradeKey(it.gradeLevel) == gradeKey(grade) }
            .filter { it.status == TraditionalExamStatus.FINALIZED || it.status == TraditionalExamStatus.PUBLISHED }
        if (exams.isEmpty()) return PaperStrands(emptyMap(), 0)
        val scores = linkedMapOf<StrandRef, MutableList<Pair<Double, UUID>>>()
        var matchedExams = 0
        exams.take(8).forEach { exam ->
            val subjects = traditionalSubjectRepository.findAllByExamIdOrderByOrderIndexAsc(exam.id)
                .filter { strandResolver.subjectKey(it.name) == wantedSubject }
            if (subjects.isEmpty()) return@forEach
            matchedExams += 1
            val marks = traditionalMarkRepository.findAllByExamId(exam.id)
            subjects.forEach { subject ->
                val explicit = parseStringArray(subject.cbcStrands)
                val refs = if (explicit.isNotEmpty()) {
                    strandResolver.resolveMany(explicit, subject.name, exam.gradeLevel)
                } else {
                    strandResolver.autoMapSubject(subject.name, exam.gradeLevel)
                }
                if (refs.isEmpty()) return@forEach
                marks.filter { it.subjectId == subject.subjectId }.forEach { mark ->
                    val at = mark.confirmedAt ?: mark.enteredAt
                    if (!inWindow(at, window)) return@forEach
                    val pct = mark.percentage ?: if (subject.maxScore > 0) mark.rawScore * 100.0 / subject.maxScore else 0.0
                    refs.forEach { ref ->
                        scores.getOrPut(ref) { mutableListOf() }.add(pct to mark.studentId)
                    }
                }
            }
        }
        return PaperStrands(scores, matchedExams)
    }

    private fun window(raw: String): Window {
        val key = raw.trim().lowercase().ifEmpty { DEFAULT_RANGE }
        val today = LocalDate.now(clock.withZone(ZoneOffset.UTC))
        val now = clock.instant()
        val weeks = when (key) {
            "4w" -> 4
            "8w" -> 8
            "12w" -> 12
            "all" -> null
            else -> throw invalidArgument("range must be 4w, 8w, 12w or all")
        }
        val from = weeks?.let {
            today.minusWeeks((it - 1).toLong())
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                .atStartOfDay(ZoneOffset.UTC)
                .toInstant()
        }
        return Window(key, from, now, weeks)
    }

    private fun trend(progress: List<Instant>, views: List<Instant>, window: Window): List<MaterialInsightTrendPayload> {
        if (window.weeks == null) {
            val startMonth = YearMonth.now(clock.withZone(ZoneOffset.UTC)).minusMonths(11)
            val labels = (0..11).map { startMonth.plusMonths(it.toLong()) }
            val viewBuckets = IntArray(12)
            val completionBuckets = IntArray(12)
            views.forEach { instant ->
                val month = YearMonth.from(instant.atZone(ZoneOffset.UTC))
                val index = java.time.temporal.ChronoUnit.MONTHS.between(startMonth, month).toInt()
                if (index in 0..11) viewBuckets[index] += 1
            }
            progress.forEach { instant ->
                val month = YearMonth.from(instant.atZone(ZoneOffset.UTC))
                val index = java.time.temporal.ChronoUnit.MONTHS.between(startMonth, month).toInt()
                if (index in 0..11) completionBuckets[index] += 1
            }
            val formatter = DateTimeFormatter.ofPattern("MMM")
            return labels.mapIndexed { index, month ->
                MaterialInsightTrendPayload(
                    label = month.format(formatter),
                    views = viewBuckets[index],
                    completions = completionBuckets[index],
                )
            }
        }
        val start = window.from?.atZone(ZoneOffset.UTC)?.toLocalDate()
            ?: LocalDate.now(clock.withZone(ZoneOffset.UTC))
        val labels = (0 until window.weeks).map { start.plusWeeks(it.toLong()) }
        val viewBuckets = IntArray(window.weeks)
        val completionBuckets = IntArray(window.weeks)
        views.forEach { instant ->
            val date = instant.atZone(ZoneOffset.UTC).toLocalDate()
            val index = ((date.toEpochDay() - start.toEpochDay()) / 7).toInt()
            if (index in 0 until window.weeks) viewBuckets[index] += 1
        }
        progress.forEach { instant ->
            val date = instant.atZone(ZoneOffset.UTC).toLocalDate()
            val index = ((date.toEpochDay() - start.toEpochDay()) / 7).toInt()
            if (index in 0 until window.weeks) completionBuckets[index] += 1
        }
        val formatter = DateTimeFormatter.ofPattern("d MMM")
        return labels.mapIndexed { index, date ->
            MaterialInsightTrendPayload(
                label = date.format(formatter),
                views = viewBuckets[index],
                completions = completionBuckets[index],
            )
        }
    }

    private fun inWindow(instant: Instant?, window: Window): Boolean {
        if (instant == null) return false
        if (window.from != null && instant.isBefore(window.from)) return false
        return !instant.isAfter(window.to)
    }

    private fun gradeKey(raw: String?): String {
        val digits = raw.orEmpty().filter { it.isDigit() }.take(2)
        return digits.ifEmpty { raw.orEmpty().trim().lowercase() }
    }

    private fun parseAssignedIds(raw: String?): List<UUID> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            mapper.readValue(raw, Array<String>::class.java)
                .mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }
        }.getOrElse { emptyList() }
    }

    private data class QuestionResult(val questionId: String, val pointsEarned: Int)

    private fun parseQuestionResults(raw: String?): List<QuestionResult> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val node = mapper.readTree(raw)
            if (!node.isArray) return emptyList()
            (0 until node.size()).mapNotNull { index ->
                val item = node.get(index)
                val id = item.get("questionId")?.asString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                QuestionResult(id, item.get("pointsEarned")?.intValue() ?: 0)
            }
        }.getOrElse { emptyList() }
    }

    private fun parseStringArray(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { mapper.readValue(raw, Array<String>::class.java).toList() }.getOrElse { emptyList() }
    }

    private fun round2(value: Double): Double = (value * 100.0).roundToInt() / 100.0

    private companion object {
        const val DEFAULT_RANGE = "8w"
        const val SUMMARY_LIMIT = 200
    }
}
