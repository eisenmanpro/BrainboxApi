package com.afrithecus.brainbox.api.learning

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

        if (post.visibility != MaterialVisibility.PRIVATE || user.role != Role.STUDENT) return false
        val materialIds = contents.findAllByPostIdOrderByOrderIndexAsc(post.id).map { it.id.toString() }
        if (materialIds.isEmpty()) return false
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
