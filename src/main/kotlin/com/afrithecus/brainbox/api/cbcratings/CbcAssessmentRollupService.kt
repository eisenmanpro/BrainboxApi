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
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

/**
 * CBC evidence from graded homework and exam questions.
 *
 * The class report used to read only `cbc_ratings`, so a teacher who taught and
 * marked tagged work still saw no strand movement until they rated every learner
 * by hand. This rollup turns that work into the same 0-100 evidence scale the
 * report already understands:
 *
 *  - a graded homework counts once per tagged strand for its grade;
 *  - an exam question counts its earned percentage for the tagged strand, and an
 *    older submission without per-question results attributes the aggregate score
 *    to each tagged question rather than dropping the evidence.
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
        val learnerId: UUID,
        val score: Double,
        /** HOMEWORK or EXAM. */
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
        val wantedTerm = termKey?.trim()?.takeIf { it.isNotEmpty() }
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
            homeworkTags[hw.id].orEmpty().forEach { ref ->
                out += Evidence(
                    strandCode = ref.code,
                    strandName = ref.name,
                    subject = ref.subject ?: hw.subject,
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
        if (exams.isEmpty()) return out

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
                        out += evidence(exam, ref, submission.userId, submission.percentage.toDouble(), submission.submittedAt)
                    }
                } else {
                    results.forEach { result ->
                        val question = byId[result.questionId] ?: return@forEach
                        if (question.points <= 0) return@forEach
                        val ref = tags.firstOrNull { it.first.id == question.id }?.second ?: return@forEach
                        val pct = result.pointsEarned * 100.0 / question.points
                        out += evidence(exam, ref, submission.userId, pct, submission.submittedAt)
                    }
                }
            }
        }
        return out
    }

    private fun evidence(
        exam: com.afrithecus.brainbox.api.exams.entity.ExamEntity,
        ref: com.afrithecus.brainbox.api.learning.StrandRef,
        learnerId: UUID,
        score: Double,
        at: Instant,
    ) = Evidence(
        strandCode = ref.code,
        strandName = ref.name,
        subject = ref.subject ?: exam.subject,
        learnerId = learnerId,
        score = score,
        source = "EXAM",
        title = exam.title,
        at = at,
    )

    private fun rosterIds(clazz: TeacherClassEntity): Set<UUID> =
        (membershipRepository.findAllByClassId(clazz.id).map { it.studentId } +
            userRepository.findAllByProvisionedClassIdOrderByNameAsc(clazz.id).map { it.id }).toSet()

    private fun termMatches(rowTerm: String?, wanted: String?, current: String): Boolean {
        if (wanted == null) return true
        if (rowTerm == null) return wanted == current
        return rowTerm.equals(wanted, ignoreCase = true)
    }

    private fun gradeMatches(examGrade: Int?, classGrade: String?): Boolean {
        if (examGrade == null) return true
        val digits = classGrade.orEmpty().filter { it.isDigit() }.take(2)
        return digits.isNotEmpty() && examGrade == digits.toInt()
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
    }
}
