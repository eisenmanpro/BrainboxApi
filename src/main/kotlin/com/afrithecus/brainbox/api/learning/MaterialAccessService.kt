package com.afrithecus.brainbox.api.learning

import com.afrithecus.brainbox.api.classchat.repository.ClassGroupMemberRepository
import com.afrithecus.brainbox.api.classes.repository.ClassMembershipRepository
import com.afrithecus.brainbox.api.homework.entity.HomeworkEntity
import com.afrithecus.brainbox.api.exams.model.ExamScope
import com.afrithecus.brainbox.api.exams.model.ExamStatus
import com.afrithecus.brainbox.api.exams.repository.ExamRepository
import com.afrithecus.brainbox.api.homework.repository.HomeworkRepository
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.identity.model.Role
import com.afrithecus.brainbox.api.learning.entity.LearningPostEntity
import com.afrithecus.brainbox.api.learning.model.MaterialVisibility
import com.afrithecus.brainbox.api.learning.repository.LearningContentRepository
import com.afrithecus.brainbox.api.learning.repository.MaterialShareGrantRepository
import org.springframework.stereotype.Service
import tools.jackson.databind.ObjectMapper

/**
 * Library visibility plus assignment access.
 *
 * A PRIVATE material is author-only in the library. Learners reach it when a
 * homework assigned to their class (or naming them directly) references the
 * material. This is the only grant that lets a non-author read a private material.
 */
@Service
class MaterialAccessService(
    private val contents: LearningContentRepository,
    private val homework: HomeworkRepository,
    private val exams: ExamRepository,
    private val memberships: ClassMembershipRepository,
    private val groupMembers: ClassGroupMemberRepository,
    private val shareGrants: MaterialShareGrantRepository,
    private val mapper: ObjectMapper,
) {

    fun canRead(post: LearningPostEntity, user: UserEntity): Boolean {
        if (ContentScope.isVisible(
                post.visibility,
                post.scope,
                post.schoolId,
                post.gradeLevel,
                post.teacherId,
                user,
            )
        ) return true

        // A quiz hub card is readable exactly when its source exam is readable.
        post.sourceExamId?.let { examId ->
            val exam = exams.findById(examId).orElse(null)
            if (exam != null && exam.status == ExamStatus.PUBLISHED && examGrants(exam, user)) return true
        }

        val materialIds = contents.findAllByPostIdOrderByOrderIndexAsc(post.id).map { it.id.toString() }
        if (materialIds.isEmpty()) return false

        // A message/group share is a first-class access grant. It is checked for
        // every role, including a teacher or parent recipient.
        if (materialIds.any { shareGrants.existsByMaterialIdAndUserIdAndRevokedAtIsNull(it, user.id) }) return true
        val groupIds = groupMembers.findAllByMemberId(user.id).map { it.groupId }.distinct()
        if (groupIds.isNotEmpty() && materialIds.any { shareGrants.existsByMaterialIdAndGroupIdInAndRevokedAtIsNull(it, groupIds) }) return true
        val classIds = memberships.findAllByStudentId(user.id).map { it.classId }.distinct()
        if (classIds.isNotEmpty() && materialIds.any { shareGrants.existsByMaterialIdAndClassIdInAndRevokedAtIsNull(it, classIds) }) return true

        if (post.visibility != MaterialVisibility.PRIVATE || user.role != Role.STUDENT) return false
        val fromHomework = homework.findAllByRelatedMaterialIdInAndIsDraftFalseAndIsActiveTrue(materialIds)
            .any { assignmentGrants(it, user) }
        if (fromHomework) return true
        return materialIds.any { materialId ->
            exams.findAllByRelatedMaterialIdAndStatus(materialId, ExamStatus.PUBLISHED).any { examGrants(it, user) }
        }
    }

    private fun examGrants(exam: com.afrithecus.brainbox.api.exams.entity.ExamEntity, user: UserEntity): Boolean {
        if (exam.scope == ExamScope.PERSONAL) return false
        val sameSchool = user.schoolId != null && exam.schoolId != null && exam.schoolId == user.schoolId
        if (!sameSchool) return false
        // A quiz linked to a targeted homework (or authored for named learners) does
        // not leak its linked material to the rest of the class.
        val assigned = parseIds(exam.assignedStudentIds)
        if (assigned.isNotEmpty() && !assigned.contains(user.id.toString())) return false
        val classId = exam.classId ?: return true
        return memberships.findByClassIdAndStudentId(classId, user.id) != null
    }

    private fun assignmentGrants(homework: HomeworkEntity, user: UserEntity): Boolean {
        val assigned = parseIds(homework.assignedStudentIds)
        if (assigned.isNotEmpty()) return assigned.contains(user.id.toString())
        return memberships.findByClassIdAndStudentId(homework.classId, user.id) != null
    }

    private fun parseIds(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { mapper.readValue(raw, Array<String>::class.java).toList() }.getOrElse { emptyList() }
    }
}
