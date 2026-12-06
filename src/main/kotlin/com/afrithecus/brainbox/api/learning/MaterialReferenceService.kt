package com.afrithecus.brainbox.api.learning

import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.learning.repository.LearningContentRepository
import com.afrithecus.brainbox.api.learning.repository.LearningPostRepository
import org.springframework.stereotype.Service
import java.util.UUID

/**
 * Resolves a material id shared through a social surface (a direct message or a
 * class-group message).
 *
 * The same rule as assigning material applies: a sender can only attach a material
 * they can already read. That stops a message from becoming an access-grant side
 * channel for another teacher's private material.
 */
@Service
class MaterialReferenceService(
    private val contents: LearningContentRepository,
    private val posts: LearningPostRepository,
    private val access: MaterialAccessService,
) {

    fun normalize(user: UserEntity, raw: String?): String? {
        val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val id = runCatching { UUID.fromString(value) }.getOrNull()
            ?: throw invalidArgument("relatedMaterialId is not a valid identifier")
        val content = contents.findById(id).orElse(null)
            ?: throw notFound("Learning material not found")
        val post = posts.findById(content.postId).orElse(null)
            ?: throw notFound("Learning material post not found")
        if (!access.canRead(post, user)) {
            throw ApiException(ApiErrorCode.FORBIDDEN, "You cannot share a material you cannot read")
        }
        return id.toString()
    }
}
