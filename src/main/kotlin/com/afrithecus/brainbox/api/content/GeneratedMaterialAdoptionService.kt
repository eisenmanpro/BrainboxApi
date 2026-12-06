package com.afrithecus.brainbox.api.content

import com.afrithecus.brainbox.api.common.error.conflict
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.content.repository.ContentUnitRepository
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.learning.model.LearningScope
import com.afrithecus.brainbox.api.learning.model.MaterialVisibility
import com.afrithecus.brainbox.api.learning.repository.LearningContentRepository
import com.afrithecus.brainbox.api.learning.repository.LearningPostRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

data class AdoptedMaterial(val postId: UUID, val materialId: UUID, val title: String)

/**
 * Adopts a completed generated unit as a teacher-owned draft material.
 *
 * Projection is still the canonical way to turn a unit into post + blocks. After
 * projection, ownership is transferred to the teacher and the material is made
 * private/draft so it never becomes learner-visible until the teacher publishes it.
 */
@Service
class GeneratedMaterialAdoptionService(
    private val units: ContentUnitRepository,
    private val projection: ContentProjectionService,
    private val posts: LearningPostRepository,
    private val contents: LearningContentRepository,
) {

    @Transactional
    fun adopt(teacher: UserEntity, generationKey: String): AdoptedMaterial {
        val unit = units.findByGenerationKey(generationKey)
            ?: throw notFound("Generated unit not found")
        projection.project(unit.id)
        val post = posts.findById(unit.id).orElseThrow { notFound("Projected material not found") }
        post.createdBy = teacher.id
        post.teacherId = teacher.id
        post.schoolId = teacher.schoolId
        post.scope = LearningScope.SCHOOL_GRADE_CLASS
        post.visibility = MaterialVisibility.PRIVATE
        post.status = "DRAFT"
        post.isPublished = false
        post.publishAt = null
        posts.save(post)
        val first = contents.findAllByPostIdOrderByOrderIndexAsc(post.id).firstOrNull()
            ?: throw conflict("The generated unit has no content blocks")
        return AdoptedMaterial(postId = post.id, materialId = first.id, title = post.title)
    }
}
