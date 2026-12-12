package com.afrithecus.brainbox.api.contract

import com.afrithecus.brainbox.api.contract.web.ContractSourceBreakdownPayload
import com.afrithecus.brainbox.api.contract.web.ContractStrandBreakdownPayload
import com.afrithecus.brainbox.api.contract.web.ContractSubjectBreakdownPayload
import com.afrithecus.brainbox.api.contract.web.ContractTrendPointPayload
import com.afrithecus.brainbox.api.exams.model.ExamStatus
import com.afrithecus.brainbox.api.exams.repository.ExamQuestionRepository
import com.afrithecus.brainbox.api.exams.repository.ExamRepository
import com.afrithecus.brainbox.api.exams.repository.ExamSubmissionRepository
import com.afrithecus.brainbox.api.feedback.repository.TeacherFeedbackRepository
import com.afrithecus.brainbox.api.gradebook.repository.GradebookAssessmentRepository
import com.afrithecus.brainbox.api.gradebook.repository.GradebookEntryRepository
import com.afrithecus.brainbox.api.homework.repository.HomeworkRepository
import com.afrithecus.brainbox.api.homework.repository.HomeworkSubmissionRepository
import com.afrithecus.brainbox.api.learning.CbcStrandResolver
import com.afrithecus.brainbox.api.learning.StrandRef
import com.afrithecus.brainbox.api.traditional.model.TraditionalExamStatus
import com.afrithecus.brainbox.api.traditional.repository.TraditionalExamRepository
import com.afrithecus.brainbox.api.traditional.repository.TraditionalExamSubjectRepository
import com.afrithecus.brainbox.api.traditional.repository.TraditionalMarkRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Gathers every graded, strand-tagged piece of work for a set of learners and
 * normalizes it to a 0-100 evidence score.
 *
 * Sources:
 *  - homework: homework-level and submission-level CBC tags with the marked grade;
 *  - published digital exams/quizzes: tagged questions, per-question results when
 *    present, otherwise the aggregate percentage attributed to each tagged question;
 *  - published paper exams: configured subject cbcStrands or auto-mapped strands
 *    with the percentage mark;
 *  - gradebook assessments/entries with a CBC strand tag;
 *  - teacher feedback with a CBC strand tag and rubric scores.
 *
 * Missing evidence stays missing: an empty result is an explicit empty state, never
 * a fabricated zero. Scores are clamped to 0-100 only when a source reports a value.
 */
@Service
class LearningContractEvidenceService(
    private val homeworkRepository: HomeworkRepository,
    private val homeworkSubmissionRepository: HomeworkSubmissionRepository,
    private val examRepository: ExamRepository,
    private val examQuestionRepository: ExamQuestionRepository,
    private val examSubmissionRepository: ExamSubmissionRepository,
    private val traditionalMarkRepository: TraditionalMarkRepository,
    private val traditionalExamRepository: TraditionalExamRepository,
    private val traditionalSubjectRepository: TraditionalExamSubjectRepository,
    private val gradebookEntryRepository: GradebookEntryRepository,
    private val gradebookAssessmentRepository: GradebookAssessmentRepository,
    private val feedbackRepository: TeacherFeedbackRepository,
    private val strandResolver: CbcStrandResolver,
    private val mapper: ObjectMapper,
) {

    data class Evidence(
        val id: String,
        val source: String,
        val title: String,
        val learnerId: UUID,
        val score: Double,
        val rawScore: Double?,
        val maxScore: Double?,
        val subject: String?,
        val strandCode: String,
        val strandName: String,
        val at: Instant,
    ) {
        val sourceLabel: String get() = LearningContractEvidenceService.sourceLabel(source)
    }

    data class Summary(
        val overallScore: Double?,
        val sampleSize: Int,
        val trend: List<ContractTrendPointPayload>,
        val subjects: List<ContractSubjectBreakdownPayload>,
        val strands: List<ContractStrandBreakdownPayload>,
        val sources: List<ContractSourceBreakdownPayload>,
        val weakAreas: List<ContractStrandBreakdownPayload>,
    ) {
        val hasEvidence: Boolean get() = sampleSize > 0
    }

    @Transactional(readOnly = true)
    fun collect(learnerIds: Collection<UUID>, term: String?, from: Instant?, to: Instant?): List<Evidence> {
        val learners = learnerIds.toSet()
        if (learners.isEmpty()) return emptyList()
        val out = mutableListOf<Evidence>()
        out += homeworkEvidence(learners, term, from, to)
        out += examEvidence(learners, term, from, to)
        out += paperEvidence(learners, term, from, to)
        out += gradebookEvidence(learners, term, from, to)
        out += feedbackEvidence(learners, from, to)
        return out
            .associateBy { it.id }
            .values
            .filter { within(it.at, from, to) }
            .sortedByDescending { it.at }
    }

    /** Keep evidence that belongs to at least one focus area. Empty focus = whole curriculum. */
    fun filterForFocus(
        evidence: List<Evidence>,
        focusAreas: List<com.afrithecus.brainbox.api.contract.web.ContractFocusAreaPayload>,
    ): List<Evidence> {
        if (focusAreas.isEmpty()) return evidence
        val areas = focusAreas.filter { it.subjectCode.isNotBlank() || it.subjectName.isNotBlank() }
        if (areas.isEmpty()) return evidence
        return evidence.filter { row ->
            areas.any { focus ->
                val subjectOk = focus.subjectName.isBlank() || focus.subjectCode.isBlank() ||
                    subjectMatches(focus.subjectCode, focus.subjectName, row.subject)
                val strandOk = focus.strandCode.isNullOrBlank() || focus.strandCode.equals(row.strandCode, ignoreCase = true) ||
                    (!focus.strandName.isNullOrBlank() && focus.strandName.equals(row.strandName, ignoreCase = true))
                subjectOk && strandOk
            }
        }
    }

    fun summarize(evidence: List<Evidence>): Summary {
        if (evidence.isEmpty()) {
            return Summary(null, 0, emptyList(), emptyList(), emptyList(), emptyList(), emptyList())
        }
        val scores = evidence.map { it.score }
        val subjects = evidence.groupBy { subjectKey(it.subject) }
            .map { (key, rows) ->
                ContractSubjectBreakdownPayload(
                    subjectCode = null,
                    subjectName = rows.firstOrNull()?.subject?.takeIf { it.isNotBlank() } ?: key,
                    averageScore = round2(rows.map { it.score }.average()),
                    sampleSize = rows.size,
                    strandCount = rows.map { it.strandCode }.distinct().size,
                )
            }
            .sortedBy { it.subjectName.lowercase(Locale.ROOT) }
        val strands = evidence.groupBy { it.strandCode.lowercase(Locale.ROOT) }
            .map { (_, rows) ->
                val first = rows.first()
                val average = rows.map { it.score }.average()
                ContractStrandBreakdownPayload(
                    strandCode = first.strandCode,
                    strandName = first.strandName,
                    subject = first.subject,
                    averageScore = round2(average),
                    sampleSize = rows.size,
                    isWeak = average < WEAK_THRESHOLD,
                )
            }
            .sortedBy { it.averageScore ?: 0.0 }
        val sources = evidence.groupBy { it.source }
            .map { (source, rows) ->
                ContractSourceBreakdownPayload(
                    source = source,
                    label = sourceLabel(source),
                    count = rows.size,
                    averageScore = round2(rows.map { it.score }.average()),
                )
            }
            .sortedBy { it.source }
        return Summary(
            overallScore = round2(scores.average()),
            sampleSize = scores.size,
            trend = trend(evidence),
            subjects = subjects,
            strands = strands,
            sources = sources,
            weakAreas = strands.filter { it.isWeak },
        )
    }

    fun trend(evidence: List<Evidence>): List<ContractTrendPointPayload> {
        if (evidence.isEmpty()) return emptyList()
        val formatter = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
        return evidence.groupBy { weekKey(it.at) }
            .toSortedMap()
            .map { (key, rows) ->
                val weekStart = rows.minOf { it.at }
                ContractTrendPointPayload(
                    key = key,
                    label = "Week of " + weekStart.atZone(ZoneOffset.UTC).toLocalDate().format(formatter),
                    date = weekStart.toEpochMilli(),
                    averageScore = round2(rows.map { it.score }.average()),
                    sampleSize = rows.size,
                )
            }
    }

    fun trendStatus(evidence: List<Evidence>): String {
        val points = trend(evidence).mapNotNull { it.averageScore }
        if (points.size < 2) return "STABLE"
        val delta = points.last() - points.first()
        return when {
            delta >= 5 -> "UP"
            delta <= -5 -> "DOWN"
            else -> "STABLE"
        }
    }

    // ------------------------------------------------------------ homework

    private fun homeworkEvidence(learners: Set<UUID>, term: String?, from: Instant?, to: Instant?): List<Evidence> {
        val submissions = homeworkSubmissionRepository.findAllByStudentIdIn(learners)
            .filter { it.studentId in learners && it.grade != null }
        if (submissions.isEmpty()) return emptyList()
        val homework = homeworkRepository.findAllById(submissions.map { it.homeworkId }.distinct())
            .filter { !it.isDraft && it.isActive }
            .associateBy { it.id }
        val out = mutableListOf<Evidence>()
        submissions.forEach { submission ->
            val hw = homework[submission.homeworkId] ?: return@forEach
            val grade = submission.grade ?: return@forEach
            if (!termMatches(hw.term?.name, term)) return@forEach
            val at = submission.gradedAt ?: submission.submittedAt
            if (!within(at, from, to)) return@forEach
            val refs = linkedMapOf<String, StrandRef>()
            listOfNotNull(hw.cbcStrandTag, hw.cbcSubStrandTag, submission.cbcStrandTag).forEach { tag ->
                val ref = strandResolver.resolve(tag, hw.subject, hw.gradeLevel.toString()) ?: return@forEach
                refs.putIfAbsent(ref.code.lowercase(Locale.ROOT), ref)
            }
            refs.values.forEach { ref ->
                out += Evidence(
                    id = "HOMEWORK:" + hw.id + ":" + submission.id + ":" + ref.code.lowercase(Locale.ROOT),
                    source = "HOMEWORK",
                    title = hw.title,
                    learnerId = submission.studentId,
                    score = clampScore(grade.toDouble()),
                    rawScore = grade.toDouble(),
                    maxScore = 100.0,
                    subject = ref.subject ?: hw.subject,
                    strandCode = ref.code,
                    strandName = ref.name,
                    at = at,
                )
            }
        }
        return out
    }

    // ------------------------------------------------------------ digital exams

    private fun examEvidence(learners: Set<UUID>, term: String?, from: Instant?, to: Instant?): List<Evidence> {
        val submissions = examSubmissionRepository.findAllByUserIdIn(learners)
            .filter { it.userId in learners }
        if (submissions.isEmpty()) return emptyList()
        val exams = examRepository.findAllById(submissions.map { it.examId }.distinct())
            .filter { it.status == ExamStatus.PUBLISHED && termMatches(it.term, term) }
            .associateBy { it.id }
        if (exams.isEmpty()) return emptyList()
        val questionsByExam = examQuestionRepository.findAllByExamIdIn(exams.keys)
            .filter { !it.cbcStrandTag.isNullOrBlank() }
            .groupBy { it.examId }
        val out = mutableListOf<Evidence>()
        submissions.forEach { submission ->
            val exam = exams[submission.examId] ?: return@forEach
            if (!within(submission.submittedAt, from, to)) return@forEach
            val questions = questionsByExam[exam.id].orEmpty()
            if (questions.isEmpty()) return@forEach
            val tagged = questions.mapNotNull { question ->
                strandResolver.resolve(question.cbcStrandTag, exam.subject, exam.gradeLevel?.toString())
                    ?.let { question to it }
            }
            if (tagged.isEmpty()) return@forEach
            val byId = questions.flatMap { q ->
                listOfNotNull(
                    q.id.toString() to q,
                    q.clientId?.takeIf { it.isNotBlank() }?.let { it to q },
                )
            }.toMap()
            val results = parseQuestionResults(submission.questionResults)
            if (results.isEmpty()) {
                tagged.forEach { (_, ref) ->
                    out += examRow(exam, ref, submission.userId, submission.percentage.toDouble(), submission.submittedAt, submission.id.toString())
                }
            } else {
                results.forEach { result ->
                    val question = byId[result.questionId] ?: return@forEach
                    if (question.points <= 0) return@forEach
                    val ref = tagged.firstOrNull { it.first.id == question.id }?.second ?: return@forEach
                    val pct = result.pointsEarned * 100.0 / question.points
                    out += examRow(
                        exam = exam,
                        ref = ref,
                        learnerId = submission.userId,
                        score = pct,
                        at = submission.submittedAt,
                        key = submission.id.toString() + ":" + result.questionId,
                        raw = result.pointsEarned.toDouble(),
                        max = question.points.toDouble(),
                    )
                }
            }
        }
        return out
    }

    private fun examRow(
        exam: com.afrithecus.brainbox.api.exams.entity.ExamEntity,
        ref: StrandRef,
        learnerId: UUID,
        score: Double,
        at: Instant,
        key: String,
        raw: Double? = null,
        max: Double? = null,
    ) = Evidence(
        id = "EXAM:" + exam.id + ":" + key + ":" + ref.code.lowercase(Locale.ROOT),
        source = "EXAM",
        title = exam.title,
        learnerId = learnerId,
        score = clampScore(score),
        rawScore = raw,
        maxScore = max,
        subject = ref.subject ?: exam.subject,
        strandCode = ref.code,
        strandName = ref.name,
        at = at,
    )

    // ------------------------------------------------------------ paper exams

    private fun paperEvidence(learners: Set<UUID>, term: String?, from: Instant?, to: Instant?): List<Evidence> {
        val marks = traditionalMarkRepository.findAllByStudentIdIn(learners)
            .filter { it.studentId in learners }
        if (marks.isEmpty()) return emptyList()
        val exams = traditionalExamRepository.findAllById(marks.map { it.examId }.distinct())
            .filter { it.status == TraditionalExamStatus.PUBLISHED && termMatches(it.term.name, term) }
            .associateBy { it.id }
        if (exams.isEmpty()) return emptyList()
        val subjectsByExam = traditionalSubjectRepository.findAllByExamIdIn(exams.keys)
            .groupBy { it.examId }
        val out = mutableListOf<Evidence>()
        marks.forEach { mark ->
            val exam = exams[mark.examId] ?: return@forEach
            val subject = subjectsByExam[exam.id].orEmpty().firstOrNull { it.subjectId == mark.subjectId } ?: return@forEach
            val at = mark.enteredAt
            if (!within(at, from, to)) return@forEach
            val percentage = mark.percentage ?: when {
                subject.maxScore > 0 -> mark.rawScore * 100.0 / subject.maxScore
                exam.maxScore > 0 -> mark.rawScore * 100.0 / exam.maxScore
                else -> null
            } ?: return@forEach
            val names = parseStringArray(subject.cbcStrands)
            val refs = if (names.isEmpty()) {
                strandResolver.autoMapSubject(subject.name, exam.gradeLevel)
            } else {
                strandResolver.resolveMany(names, subject.name, exam.gradeLevel)
            }
            refs.distinctBy { it.code.lowercase(Locale.ROOT) }.forEach { ref ->
                out += Evidence(
                    id = "PAPER_EXAM:" + mark.id + ":" + ref.code.lowercase(Locale.ROOT),
                    source = "PAPER_EXAM",
                    title = exam.title,
                    learnerId = mark.studentId,
                    score = clampScore(percentage),
                    rawScore = mark.rawScore.toDouble(),
                    maxScore = subject.maxScore.toDouble(),
                    subject = subject.name,
                    strandCode = ref.code,
                    strandName = ref.name,
                    at = at,
                )
            }
        }
        return out
    }

    // ------------------------------------------------------------ gradebook

    private fun gradebookEvidence(learners: Set<UUID>, term: String?, from: Instant?, to: Instant?): List<Evidence> {
        val entries = gradebookEntryRepository.findAllByStudentIdIn(learners)
            .filter { it.studentId in learners }
        if (entries.isEmpty()) return emptyList()
        val assessments = gradebookAssessmentRepository.findAllByClientIdIn(entries.map { it.assessmentId }.distinct())
            .associateBy { it.clientId }
        val out = mutableListOf<Evidence>()
        entries.forEach { entry ->
            val assessment = assessments[entry.assessmentId]
            if (assessment != null && !assessment.isPublished) return@forEach
            if (assessment != null && !termMatches(assessment.term.name, term)) return@forEach
            val tag = entry.cbcStrandTag?.takeIf { it.isNotBlank() }
                ?: assessment?.cbcStrandTag?.takeIf { it.isNotBlank() }
                ?: return@forEach
            val ref = strandResolver.resolve(tag) ?: return@forEach
            val at = entry.gradedAt
            if (!within(at, from, to)) return@forEach
            out += Evidence(
                id = "GRADEBOOK:" + entry.id + ":" + ref.code.lowercase(Locale.ROOT),
                source = "GRADEBOOK",
                title = assessment?.title ?: entry.assessmentTitle ?: "Gradebook assessment",
                learnerId = entry.studentId,
                score = clampScore(entry.percentage.toDouble()),
                rawScore = entry.rawScore.toDouble(),
                maxScore = entry.maxScore.toDouble(),
                subject = ref.subject,
                strandCode = ref.code,
                strandName = ref.name,
                at = at,
            )
        }
        return out
    }

    // ------------------------------------------------------------ feedback

    private fun feedbackEvidence(learners: Set<UUID>, from: Instant?, to: Instant?): List<Evidence> {
        val rows = feedbackRepository.findAllByStudentIdInOrderByCreatedAtDesc(learners)
            .filter { it.studentId in learners }
        val out = mutableListOf<Evidence>()
        rows.forEach { feedback ->
            val at = feedback.createdAt
            if (!within(at, from, to)) return@forEach
            val rubric = parseRubric(feedback.rubricScores)
            val tag = feedback.cbcStrandTag?.takeIf { it.isNotBlank() }
            if (rubric.isNotEmpty()) {
                val resolved = rubric.mapNotNull { (criterion, value) ->
                    val ref = strandResolver.resolve(criterion) ?: return@mapNotNull null
                    Triple(ref, value, criterion)
                }
                if (resolved.isNotEmpty()) {
                    resolved.forEach { (ref, value, criterion) ->
                        out += feedbackRow(feedback.id, feedback.textFeedback ?: feedback.sourceKind ?: "Feedback", feedback.studentId, ref, value, at, criterion)
                    }
                    return@forEach
                }
                if (tag != null) {
                    val ref = strandResolver.resolve(tag) ?: return@forEach
                    out += feedbackRow(feedback.id, feedback.textFeedback ?: "Feedback", feedback.studentId, ref, rubric.values.average(), at, "rubric")
                }
            } else if (tag != null) {
                // Tagged narrative feedback has no numeric score. It stays out of the
                // 0-100 rollup rather than being invented as a zero.
                return@forEach
            }
        }
        return out
    }

    private fun feedbackRow(
        feedbackId: UUID,
        title: String,
        learnerId: UUID,
        ref: StrandRef,
        score: Double,
        at: Instant,
        key: String,
    ) = Evidence(
        id = "FEEDBACK:" + feedbackId + ":" + key + ":" + ref.code.lowercase(Locale.ROOT),
        source = "FEEDBACK",
        title = title.take(120),
        learnerId = learnerId,
        score = clampScore(score),
        rawScore = score,
        maxScore = 100.0,
        subject = ref.subject,
        strandCode = ref.code,
        strandName = ref.name,
        at = at,
    )

    // ------------------------------------------------------------ helpers

    private fun subjectMatches(code: String, name: String, subject: String?): Boolean {
        val wanted = subject?.trim().orEmpty()
        if (wanted.isEmpty()) return false
        if (code.equals(wanted, ignoreCase = true) || name.equals(wanted, ignoreCase = true)) return true
        val wantedKey = strandResolver.subjectKey(wanted)
        return strandResolver.subjectKey(code) == wantedKey || strandResolver.subjectKey(name) == wantedKey
    }

    private fun subjectKey(subject: String?): String =
        subject?.trim()?.takeIf { it.isNotEmpty() }?.let(strandResolver::subjectKey) ?: "Unspecified"

    private fun within(at: Instant, from: Instant?, to: Instant?): Boolean {
        if (from != null && at.isBefore(from)) return false
        if (to != null && at.isAfter(to)) return false
        return true
    }

    private fun termMatches(rowTerm: String?, wanted: String?): Boolean {
        val want = canonicalTerm(wanted)
        if (want.isBlank()) return true
        val row = canonicalTerm(rowTerm)
        if (row.isBlank()) return true
        return row.equals(want, ignoreCase = true)
    }

    private fun canonicalTerm(raw: String?): String {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return ""
        val human = Regex("(?i)^term\\s*(\\d)$").find(value)
        if (human != null) return "TERM_" + human.groupValues[1]
        return value.uppercase(Locale.ROOT)
    }

    private fun weekKey(at: Instant): String {
        val date: LocalDate = at.atZone(ZoneOffset.UTC).toLocalDate()
        val week = date.get(WeekFields.ISO.weekOfWeekBasedYear())
        val year = date.get(WeekFields.ISO.weekBasedYear())
        return String.format(Locale.ROOT, "%04d-W%02d", year, week)
    }

    private fun clampScore(value: Double): Double =
        if (!value.isFinite()) 0.0 else value.coerceIn(0.0, 100.0)

    private fun round2(value: Double): Double = (value * 100.0).roundToInt() / 100.0

    private fun parseStringArray(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { mapper.readValue(raw, Array<String>::class.java).toList() }
            .getOrElse { emptyList() }
    }

    private fun parseRubric(raw: String?): Map<String, Double> {
        if (raw.isNullOrBlank()) return emptyMap()
        val node = runCatching { mapper.readTree(raw) }.getOrNull() ?: return emptyMap()
        if (!node.isObject) return emptyMap()
        val out = linkedMapOf<String, Double>()
        node.properties().forEach { entry ->
            val value = entry.value.asDouble()
            if (value.isFinite()) out[entry.key] = value
        }
        return out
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

    companion object {
        const val WEAK_THRESHOLD = 50.0

        fun sourceLabel(source: String): String = when (source.uppercase(Locale.ROOT)) {
            "HOMEWORK" -> "Homework"
            "EXAM" -> "Exam or quiz"
            "PAPER_EXAM" -> "Paper exam"
            "GRADEBOOK" -> "Gradebook"
            "FEEDBACK" -> "Feedback"
            else -> source.replace('_', ' ').lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }
        }
    }
}
