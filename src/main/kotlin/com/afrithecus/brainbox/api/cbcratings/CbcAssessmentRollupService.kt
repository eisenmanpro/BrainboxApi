package com.afrithecus.brainbox.api.cbcratings

import com.afrithecus.brainbox.api.classes.entity.TeacherClassEntity
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.exams.model.ExamStatus
import com.afrithecus.brainbox.api.exams.repository.ExamQuestionRepository
import com.afrithecus.brainbox.api.exams.repository.ExamRepository
import com.afrithecus.brainbox.api.exams.repository.ExamSubmissionRepository
import com.afrithecus.brainbox.api.homework.repository.HomeworkRepository
import com.afrithecus.brainbox.api.homework.repository.HomeworkSubmissionRepository
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.learning.CbcStrandResolver
import com.afrithecus.brainbox.api.learning.StrandRef
import com.afrithecus.brainbox.api.traditional.entity.TraditionalExamEntity
import com.afrithecus.brainbox.api.traditional.entity.TraditionalExamSubjectEntity
import com.afrithecus.brainbox.api.traditional.model.TraditionalExamStatus
import com.afrithecus.brainbox.api.traditional.repository.TraditionalExamRepository
import com.afrithecus.brainbox.api.traditional.repository.TraditionalExamSubjectRepository
import com.afrithecus.brainbox.api.traditional.repository.TraditionalMarkRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/**
 * CBC evidence from graded homework, adaptive exams and published paper exams.
 *
 * The class report used to read only `cbc_ratings`, so a teacher who taught and
 * marked tagged work still saw no strand movement until they rated every learner
 * by hand. This rollup turns that work into the same 0-100 evidence scale the
 * report already understands:
 *
 *  - a graded homework counts once per tagged strand for its grade (a teacher may
 *    tag the whole homework, the individual submission, or both);
 *  - an exam question counts its earned percentage for the tagged strand, and an
 *    older submission without per-question results attributes the aggregate score
 *    to each tagged question rather than dropping the evidence;
 *  - a published traditional (paper) exam contributes each marked subject once
 *    per learner, resolved from the subject's explicit CBC strands or the
 *    subject-strand catalogue.
 *
 * Evidence is always scoped to the class roster so a targeted learner who left the
 * class, or a submission from another class, cannot leak into this report.
 */
@Service
class CbcAssessmentRollupService(
    private val homeworkRepository: HomeworkRepository,
    private val homeworkSubmissionRepository: HomeworkSubmissionRepository,
    private val examRepository: ExamRepository,
    private val examQuestionRepository: ExamQuestionRepository,
    private val examSubmissionRepository: ExamSubmissionRepository,
    private val traditionalExamRepository: TraditionalExamRepository,
    private val traditionalSubjectRepository: TraditionalExamSubjectRepository,
    private val traditionalMarkRepository: TraditionalMarkRepository,
    private val membershipRepository: ClassMembershipRepository,
    private val userRepository: UserRepository,
    private val strandResolver: CbcStrandResolver,
    private val mapper: ObjectMapper,
    private val clock: Clock,
) {

    data class Evidence(
        val strandCode: String,
        val strandName: String,
        val subject: String?,
        val subjectCode: String?,
        val learnerId: UUID,
        val score: Double,
        /** HOMEWORK, EXAM or PAPER_EXAM. */
        val source: String,
        val title: String,
        val at: Instant,
    )

    /**
     * @param termKey canonical term (`TERM_1`...) or null/blank for every term.
     *   Legacy rows without a term are included only for the current term.
     */
    @Transactional(readOnly = true)
    fun evidence(clazz: TeacherClassEntity, termKey: String?): List<Evidence> {
        val roster = rosterIds(clazz)
        if (roster.isEmpty()) return emptyList()
        val wantedTerm = canonicalTermKey(termKey)
        val currentTerm = currentTerm()
        val out = mutableListOf<Evidence>()

        val homework = homeworkRepository.findAllByClassIdOrderByDueDateDesc(clazz.id)
            .asSequence()
            .filter { !it.isDraft && it.isActive }
            .filter { termMatches(it.term?.name, wantedTerm, currentTerm) }
            .take(MAX_HOMEWORK)
            .toList()
        val homeworkTags = homework.associate { hw ->
            hw.id to listOfNotNull(hw.cbcStrandTag, hw.cbcSubStrandTag)
                .filter { it.isNotBlank() }
                .mapNotNull { strandResolver.resolve(it, hw.subject, hw.gradeLevel.toString()) }
                .distinctBy { it.code.lowercase() }
        }
        val submissions = if (homework.isEmpty()) {
            emptyList()
        } else {
            homeworkSubmissionRepository.findAllByHomeworkIdIn(homework.map { it.id })
                .filter { it.studentId in roster && it.grade != null }
        }
        val homeworkById = homework.associateBy { it.id }
        submissions.forEach { submission ->
            val hw = homeworkById[submission.homeworkId] ?: return@forEach
            // A strand tagged on the individual submission is evidence too (grading
            // writes homework_submissions.cbc_strand_tag); merge it with the
            // homework-level tags and de-duplicate so one submission never counts
            // the same strand twice.
            val submissionTags = listOfNotNull(submission.cbcStrandTag)
                .filter { it.isNotBlank() }
                .mapNotNull { strandResolver.resolve(it, hw.subject, hw.gradeLevel.toString()) }
            val tags = (homeworkTags[hw.id].orEmpty() + submissionTags)
                .distinctBy { it.code.lowercase() }
            tags.forEach { ref ->
                out += Evidence(
                    strandCode = ref.code,
                    strandName = ref.name,
                    subject = ref.subject ?: hw.subject,
                    subjectCode = ref.subjectCode,
                    learnerId = submission.studentId,
                    score = submission.grade!!.toDouble(),
                    source = "HOMEWORK",
                    title = hw.title,
                    at = submission.gradedAt ?: submission.submittedAt,
                )
            }
        }

        val classExams = examRepository.findAllByClassId(clazz.id)
        val schoolExams = clazz.schoolId?.let { examRepository.findAllBySchoolIdAndStatus(it, ExamStatus.PUBLISHED) }
            .orEmpty()
            .filter { it.classId == null && gradeMatches(it.gradeLevel, clazz.gradeLevel) }
        val exams = (classExams + schoolExams)
            .distinctBy { it.id }
            .filter { it.status == ExamStatus.PUBLISHED }
            .filter { termMatches(it.term, wantedTerm, currentTerm) }
            .take(MAX_EXAMS)
        if (exams.isNotEmpty()) {
            val questions = examQuestionRepository.findAllByExamIdIn(exams.map { it.id })
            val questionsByExam = questions.groupBy { it.examId }
            val examSubmissions = examSubmissionRepository.findAllByExamIdIn(exams.map { it.id })
                .filter { it.userId in roster }

            exams.forEach { exam ->
                val tags = questionsByExam[exam.id].orEmpty()
                    .filter { !it.cbcStrandTag.isNullOrBlank() }
                    .mapNotNull { question ->
                        strandResolver.resolve(question.cbcStrandTag, exam.subject, exam.gradeLevel?.toString())
                            ?.let { question to it }
                    }
                if (tags.isEmpty()) return@forEach
                val byId = questionsByExam[exam.id].orEmpty()
                    .flatMap { q -> listOfNotNull(q.id.toString() to q, q.clientId?.takeIf { it.isNotBlank() }?.let { it to q }) }
                    .toMap()
                examSubmissions.filter { it.examId == exam.id }.forEach { submission ->
                    val results = parseQuestionResults(submission.questionResults)
                    if (results.isEmpty()) {
                        tags.forEach { (_, ref) ->
                            out += adaptiveEvidence(exam, ref, submission.userId, submission.percentage.toDouble(), submission.submittedAt)
                        }
                    } else {
                        results.forEach { result ->
                            val question = byId[result.questionId] ?: return@forEach
                            if (question.points <= 0) return@forEach
                            val ref = tags.firstOrNull { it.first.id == question.id }?.second ?: return@forEach
                            val pct = result.pointsEarned * 100.0 / question.points
                            out += adaptiveEvidence(exam, ref, submission.userId, pct, submission.submittedAt)
                        }
                    }
                }
            }
        }

        out += paperExamEvidence(clazz, roster, wantedTerm, currentTerm)
        return out
    }

    private fun adaptiveEvidence(
        exam: com.afrithecus.brainbox.api.exams.entity.ExamEntity,
        ref: StrandRef,
        learnerId: UUID,
        score: Double,
        at: Instant,
    ) = Evidence(
        strandCode = ref.code,
        strandName = ref.name,
        subject = ref.subject ?: exam.subject,
        subjectCode = ref.subjectCode,
        learnerId = learnerId,
        score = score,
        source = "EXAM",
        title = exam.title,
        at = at,
    )

    /**
     * Published traditional exams of the class's grade. A subject may name its
     * CBC strands explicitly; otherwise the subject-strand catalogue is the
     * mapping. A duplicate mark row for the same exam + subject + learner never
     * counts twice.
     */
    private fun paperExamEvidence(
        clazz: TeacherClassEntity,
        roster: Set<UUID>,
        wantedTerm: String?,
        currentTerm: String,
    ): List<Evidence> {
        val schoolId = clazz.schoolId ?: return emptyList()
        val exams = traditionalExamRepository.findAllBySchoolIdOrderByCreatedAtDesc(schoolId)
            .asSequence()
            .filter { it.status == TraditionalExamStatus.PUBLISHED }
            .filter { gradeMatches(it.gradeLevel, clazz.gradeLevel) }
            .filter { termMatches(it.term.name, wantedTerm, currentTerm) }
            .take(MAX_PAPER_EXAMS)
            .toList()
        if (exams.isEmpty()) return emptyList()

        val out = mutableListOf<Evidence>()
        val seen = mutableSetOf<String>()
        exams.forEach { exam ->
            val subjects = traditionalSubjectRepository.findAllByExamIdOrderByOrderIndexAsc(exam.id)
            if (subjects.isEmpty()) return@forEach
            val marks = traditionalMarkRepository.findAllByExamId(exam.id)
                .filter { it.studentId in roster }
            if (marks.isEmpty()) return@forEach
            subjects.forEach subjectLoop@{ subject ->
                val refs = subjectStrands(subject, exam)
                if (refs.isEmpty()) return@subjectLoop
                val subjectMarks = marks.filter { it.subjectId == subject.subjectId }
                subjectMarks.forEach { mark ->
                    val percentage = mark.percentage
                        ?: if (subject.maxScore > 0) mark.rawScore * 100.0 / subject.maxScore
                        else if (exam.maxScore > 0) mark.rawScore * 100.0 / exam.maxScore else 0.0
                    val at = mark.confirmedAt ?: mark.enteredAt
                    refs.forEach refLoop@{ ref ->
                        val key = exam.id.toString() + "|" + subject.subjectId + "|" +
                            mark.studentId + "|" + ref.code.lowercase()
                        if (!seen.add(key)) return@refLoop
                        out += Evidence(
                            strandCode = ref.code,
                            strandName = ref.name,
                            subject = ref.subject ?: subject.name,
                            subjectCode = ref.subjectCode,
                            learnerId = mark.studentId,
                            score = percentage,
                            source = "PAPER_EXAM",
                            title = exam.title,
                            at = at,
                        )
                    }
                }
            }
        }
        return out
    }

    private fun subjectStrands(subject: TraditionalExamSubjectEntity, exam: TraditionalExamEntity): List<StrandRef> {
        val explicit = parseStringArray(subject.cbcStrands)
        return if (explicit.isNotEmpty()) {
            strandResolver.resolveMany(explicit, subject.name, exam.gradeLevel)
        } else {
            strandResolver.autoMapSubject(subject.name, exam.gradeLevel)
        }
    }

    private fun parseStringArray(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            mapper.readValue(raw, Array<String>::class.java).map { it.trim() }.filter { it.isNotEmpty() }
        }.getOrElse { emptyList() }
    }

    private fun rosterIds(clazz: TeacherClassEntity): Set<UUID> =
        (membershipRepository.findAllByClassId(clazz.id).map { it.studentId } +
            userRepository.findAllByProvisionedClassIdOrderByNameAsc(clazz.id).map { it.id }).toSet()

    private fun termMatches(rowTerm: String?, wanted: String?, current: String): Boolean {
        if (wanted == null) return true
        val rowKey = canonicalTermKey(rowTerm)
        // A legacy row without a term is only assumed to belong to the current term.
        if (rowKey == null) return wanted == current
        return rowKey == wanted
    }

    /** Normalise "TERM_2", "Term 2", "Term 2 2026" and blanks to TERM_n. */
    private fun canonicalTermKey(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null
        val match = Regex("(?i)^(?:TERM[_\\s]*)?(\\d)(?:\\s+\\d{4})?$").find(text) ?: return text.uppercase()
        return "TERM_" + match.groupValues[1]
    }

    private fun gradeMatches(examGrade: Any?, classGrade: String?): Boolean {
        if (examGrade == null) return true
        val wanted = when (examGrade) {
            is Int -> examGrade
            else -> examGrade.toString().filter { it.isDigit() }.take(2).toIntOrNull()
        } ?: return true
        val digits = classGrade.orEmpty().filter { it.isDigit() }.take(2)
        return digits.isNotEmpty() && wanted == digits.toInt()
    }

    private fun currentTerm(): String {
        val month = clock.instant().atZone(ZoneOffset.UTC).monthValue
        return when (month) {
            1, 2, 3, 4 -> "TERM_1"
            5, 6, 7, 8 -> "TERM_2"
            else -> "TERM_3"
        }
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

    private companion object {
        const val MAX_HOMEWORK = 100
        const val MAX_EXAMS = 100
        const val MAX_PAPER_EXAMS = 40
    }
}
