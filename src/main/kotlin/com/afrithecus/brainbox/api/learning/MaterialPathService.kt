package com.afrithecus.brainbox.api.learning

import com.afrithecus.brainbox.api.common.error.ApiErrorCode
import com.afrithecus.brainbox.api.common.error.ApiException
import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.identity.entity.UserEntity
import com.afrithecus.brainbox.api.learning.entity.LearningContentEntity
import com.afrithecus.brainbox.api.learning.entity.LearningPostEntity
import com.afrithecus.brainbox.api.learning.entity.MaterialPrerequisiteEntity
import com.afrithecus.brainbox.api.learning.entity.MaterialSeriesEntity
import com.afrithecus.brainbox.api.learning.entity.MaterialSeriesItemEntity
import com.afrithecus.brainbox.api.learning.repository.LearningContentRepository
import com.afrithecus.brainbox.api.learning.repository.LearningPostRepository
import com.afrithecus.brainbox.api.learning.repository.MaterialPrerequisiteRepository
import com.afrithecus.brainbox.api.learning.repository.MaterialSeriesItemRepository
import com.afrithecus.brainbox.api.learning.repository.MaterialSeriesRepository
import com.afrithecus.brainbox.api.learning.web.MaterialPathNode
import com.afrithecus.brainbox.api.learning.web.MaterialPathPayload
import com.afrithecus.brainbox.api.learning.web.MaterialPrerequisiteRequest
import com.afrithecus.brainbox.api.learning.web.MaterialSeriesItemRequest
import com.afrithecus.brainbox.api.learning.web.MaterialSeriesPayload
import com.afrithecus.brainbox.api.learning.web.MaterialSeriesUpsertRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.util.UUID

/**
 * Series, "next material" and prerequisite guidance. Edges are owner-scoped and
 * never change access: a learner can always read the material they were granted,
 * even when a prerequisite is unavailable to them.
 */
@Service
class MaterialPathService(
    private val seriesRepository: MaterialSeriesRepository,
    private val itemRepository: MaterialSeriesItemRepository,
    private val prerequisiteRepository: MaterialPrerequisiteRepository,
    private val contentRepository: LearningContentRepository,
    private val postRepository: LearningPostRepository,
    private val materialAccess: MaterialAccessService,
    private val clock: Clock,
) {

    @Transactional(readOnly = true)
    fun series(teacher: UserEntity): List<MaterialSeriesPayload> =
        seriesRepository.findAllByTeacherIdOrderByUpdatedAtDesc(teacher.id).map { payload(teacher, it) }

    @Transactional
    fun createSeries(teacher: UserEntity, request: MaterialSeriesUpsertRequest): MaterialSeriesPayload {
        val title = request.title.trim()
        if (title.isEmpty()) throw invalidArgument("Series title is required")
        if (title.length > 160) throw invalidArgument("Series title must be 160 characters or fewer")
        val ids = materialIds(request.materialIds)
        assertOwned(teacher, ids)
        assertNotInAnotherSeries(teacher, ids, null)
        val series = MaterialSeriesEntity().apply {
            teacherId = teacher.id
            schoolId = teacher.schoolId
            this.title = title
            description = request.description?.trim()?.takeIf { it.isNotEmpty() }
            subject = request.subject?.trim()?.takeIf { it.isNotEmpty() }
            gradeLevel = request.gradeLevel?.trim()?.takeIf { it.isNotEmpty() }
        }
        seriesRepository.save(series)
        replaceItems(series.id, ids)
        return payload(teacher, series)
    }

    @Transactional
    fun updateSeries(teacher: UserEntity, seriesIdRaw: String, request: MaterialSeriesUpsertRequest): MaterialSeriesPayload {
        val series = ownSeries(teacher, seriesIdRaw)
        val title = request.title.trim()
        if (title.isEmpty()) throw invalidArgument("Series title is required")
        if (title.length > 160) throw invalidArgument("Series title must be 160 characters or fewer")
        series.title = title
        series.description = request.description?.trim()?.takeIf { it.isNotEmpty() }
        series.subject = request.subject?.trim()?.takeIf { it.isNotEmpty() }
        series.gradeLevel = request.gradeLevel?.trim()?.takeIf { it.isNotEmpty() }
        series.updatedAt = clock.instant()
        seriesRepository.save(series)
        val ids = materialIds(request.materialIds)
        assertOwned(teacher, ids)
        assertNotInAnotherSeries(teacher, ids, series.id)
        replaceItems(series.id, ids)
        return payload(teacher, series)
    }

    @Transactional
    fun addItem(teacher: UserEntity, seriesIdRaw: String, request: MaterialSeriesItemRequest): MaterialSeriesPayload {
        val series = ownSeries(teacher, seriesIdRaw)
        val id = materialId(request.materialId)
        assertOwned(teacher, listOf(id))
        assertNotInAnotherSeries(teacher, listOf(id), series.id)
        if (itemRepository.findBySeriesIdAndMaterialId(series.id, id) == null) {
            val items = itemRepository.findAllBySeriesIdOrderByPositionAsc(series.id)
            val position = request.position?.coerceAtLeast(0) ?: items.size
            val item = MaterialSeriesItemEntity().apply {
                this.seriesId = series.id
                this.materialId = id
                this.position = position
            }
            itemRepository.save(item)
            normalisePositions(series.id)
        }
        series.updatedAt = clock.instant()
        seriesRepository.save(series)
        return payload(teacher, series)
    }

    @Transactional
    fun removeItem(teacher: UserEntity, seriesIdRaw: String, materialIdRaw: String): MaterialSeriesPayload {
        val series = ownSeries(teacher, seriesIdRaw)
        val id = materialId(materialIdRaw)
        itemRepository.deleteAllBySeriesIdAndMaterialId(series.id, id)
        normalisePositions(series.id)
        series.updatedAt = clock.instant()
        seriesRepository.save(series)
        return payload(teacher, series)
    }

    @Transactional
    fun setPrerequisites(teacher: UserEntity, materialIdRaw: String, request: MaterialPrerequisiteRequest): MaterialPathPayload {
        val materialId = materialId(materialIdRaw)
        assertOwned(teacher, listOf(materialId))
        val ids = materialIds(request.prerequisiteIds)
        if (ids.contains(materialId)) throw invalidArgument("A material cannot be its own prerequisite")
        assertOwned(teacher, ids)
        ids.forEach { prerequisiteId ->
            if (reaches(materialId, prerequisiteId, mutableSetOf())) {
                throw ApiException(ApiErrorCode.CONFLICT, "That prerequisite would create a cycle")
            }
        }
        prerequisiteRepository.deleteAllByMaterialId(materialId)
        ids.forEach { prerequisiteId ->
            prerequisiteRepository.save(MaterialPrerequisiteEntity().apply {
                this.materialId = materialId
                this.prerequisiteMaterialId = prerequisiteId
            })
        }
        return pathForTeacher(teacher, materialId.toString())
    }

    @Transactional(readOnly = true)
    fun pathForTeacher(teacher: UserEntity, materialIdRaw: String): MaterialPathPayload {
        val materialId = materialId(materialIdRaw)
        val content = contentRepository.findById(materialId).orElse(null) ?: throw notFound("Material not found")
        val post = postRepository.findById(content.postId).orElse(null) ?: throw notFound("Post not found")
        if (post.createdBy != teacher.id) throw ApiException(ApiErrorCode.FORBIDDEN, "Not your content")
        return path(materialId, post, null, teacher)
    }

    @Transactional(readOnly = true)
    fun pathForReader(user: UserEntity, materialId: UUID, post: LearningPostEntity): MaterialPathPayload =
        path(materialId, post, user, null)

    /**
     * Batch enrichment for the content list: one series per material (enforced by
     * a unique index). Returns materialId -> series metadata.
     */
    @Transactional(readOnly = true)
    fun seriesMeta(teacher: UserEntity, materialIds: Collection<UUID>): Map<UUID, SeriesMeta> {
        if (materialIds.isEmpty()) return emptyMap()
        val items = itemRepository.findAllByMaterialIdIn(materialIds.distinct())
        if (items.isEmpty()) return emptyMap()
        val seriesById = seriesRepository.findAllById(items.map { it.seriesId }.distinct())
            .filter { it.teacherId == teacher.id }
            .associateBy { it.id }
        val allItems = itemRepository.findAllBySeriesIdIn(seriesById.keys)
        val totals = allItems.groupingBy { it.seriesId }.eachCount()
        return items.mapNotNull { item ->
            val series = seriesById[item.seriesId] ?: return@mapNotNull null
            item.materialId to SeriesMeta(
                seriesId = series.id.toString(),
                title = series.title,
                position = item.position + 1,
                total = totals[series.id] ?: 1,
            )
        }.toMap()
    }

    data class SeriesMeta(
        val seriesId: String,
        val title: String,
        val position: Int,
        val total: Int,
    )

    // --------------------------------------------------------------- internals

    private fun path(
        materialId: UUID,
        post: LearningPostEntity,
        reader: UserEntity?,
        teacher: UserEntity?,
    ): MaterialPathPayload {
        val membership = itemRepository.findAllByMaterialIdIn(listOf(materialId)).firstOrNull()
        val series = membership?.let { seriesRepository.findById(it.seriesId).orElse(null) }
        val seriesPayload = series?.let { payloadForReader(it, reader, teacher) }
        val previous = seriesPayload?.items?.let { items ->
            val index = items.indexOfFirst { it.materialId == materialId.toString() }
            if (index > 0) items[index - 1] else null
        }
        val next = seriesPayload?.items?.let { items ->
            val index = items.indexOfFirst { it.materialId == materialId.toString() }
            if (index >= 0 && index < items.size - 1) items[index + 1] else null
        }
        val prerequisites = prerequisiteRepository.findAllByMaterialIdOrderByCreatedAtAsc(materialId)
            .mapNotNull { edge ->
                val node = nodeFor(edge.prerequisiteMaterialId, 0, reader, teacher)
                if (node == null && reader != null) {
                    MaterialPathNode(
                        materialId = edge.prerequisiteMaterialId.toString(),
                        postId = "",
                        title = "Prerequisite not shared with you",
                        accessible = false,
                    )
                } else node
            }
        return MaterialPathPayload(
            materialId = materialId.toString(),
            series = seriesPayload,
            previous = previous,
            next = next,
            prerequisites = prerequisites,
            seriesPosition = seriesPayload?.items?.indexOfFirst { it.materialId == materialId.toString() }
                ?.takeIf { it >= 0 }?.plus(1),
            seriesTotal = seriesPayload?.items?.size,
        )
    }

    private fun payload(teacher: UserEntity, series: MaterialSeriesEntity): MaterialSeriesPayload {
        val items = itemRepository.findAllBySeriesIdOrderByPositionAsc(series.id)
        val nodes = items.mapNotNull { nodeFor(it.materialId, it.position, null, teacher) }
        return MaterialSeriesPayload(
            id = series.id.toString(),
            title = series.title,
            description = series.description,
            subject = series.subject,
            gradeLevel = series.gradeLevel,
            items = nodes,
            createdAt = series.createdAt.toEpochMilli(),
            updatedAt = series.updatedAt.toEpochMilli(),
        )
    }

    private fun payloadForReader(
        series: MaterialSeriesEntity,
        reader: UserEntity?,
        teacher: UserEntity?,
    ): MaterialSeriesPayload? {
        val items = itemRepository.findAllBySeriesIdOrderByPositionAsc(series.id)
        val nodes = items.mapNotNull { nodeFor(it.materialId, it.position, reader, teacher) }
        if (reader != null && nodes.isEmpty()) return null
        return MaterialSeriesPayload(
            id = series.id.toString(),
            title = series.title,
            description = series.description,
            subject = series.subject,
            gradeLevel = series.gradeLevel,
            items = nodes,
            createdAt = series.createdAt.toEpochMilli(),
            updatedAt = series.updatedAt.toEpochMilli(),
        )
    }

    private fun nodeFor(
        materialId: UUID,
        position: Int,
        reader: UserEntity?,
        teacher: UserEntity?,
    ): MaterialPathNode? {
        val content = contentRepository.findById(materialId).orElse(null) ?: return null
        val post = postRepository.findById(content.postId).orElse(null) ?: return null
        if (teacher != null && post.createdBy != teacher.id) return null
        if (reader != null && (!post.isPublished || !materialAccess.canRead(post, reader))) return null
        return MaterialPathNode(
            materialId = content.id.toString(),
            postId = post.id.toString(),
            title = post.title,
            position = position,
            type = content.contentTypeLabel ?: content.contentType.name,
            status = post.status,
            accessible = true,
        )
    }

    private fun replaceItems(seriesId: UUID, ids: List<UUID>) {
        itemRepository.deleteAllBySeriesId(seriesId)
        ids.forEachIndexed { index, materialId ->
            itemRepository.save(MaterialSeriesItemEntity().apply {
                this.seriesId = seriesId
                this.materialId = materialId
                this.position = index
            })
        }
    }

    private fun normalisePositions(seriesId: UUID) {
        itemRepository.findAllBySeriesIdOrderByPositionAsc(seriesId).forEachIndexed { index, item ->
            if (item.position != index) {
                item.position = index
                itemRepository.save(item)
            }
        }
    }

    private fun ownSeries(teacher: UserEntity, raw: String): MaterialSeriesEntity {
        val id = runCatching { UUID.fromString(raw.trim()) }.getOrNull()
            ?: throw invalidArgument("series id is not a valid identifier")
        return seriesRepository.findByIdAndTeacherId(id, teacher.id)
            ?: throw notFound("Series not found")
    }

    private fun assertOwned(teacher: UserEntity, ids: List<UUID>) {
        ids.forEach { id ->
            val content = contentRepository.findById(id).orElse(null) ?: throw notFound("Material not found")
            val post = postRepository.findById(content.postId).orElse(null) ?: throw notFound("Post not found")
            if (post.createdBy != teacher.id) throw ApiException(ApiErrorCode.FORBIDDEN, "Not your content")
        }
    }

    private fun assertNotInAnotherSeries(teacher: UserEntity, ids: List<UUID>, allowedSeriesId: UUID?) {
        if (ids.isEmpty()) return
        val existing = itemRepository.findAllByMaterialIdIn(ids)
        existing.forEach { item ->
            if (item.seriesId != allowedSeriesId) {
                val series = seriesRepository.findById(item.seriesId).orElse(null)
                if (series != null && series.teacherId == teacher.id) {
                    throw ApiException(ApiErrorCode.CONFLICT, "A material already belongs to \"${series.title}\"")
                }
            }
        }
    }

    private fun reaches(target: UUID, current: UUID, visited: MutableSet<UUID>): Boolean {
        if (current == target) return true
        if (!visited.add(current)) return false
        return prerequisiteRepository.findAllByMaterialIdOrderByCreatedAtAsc(current)
            .any { reaches(target, it.prerequisiteMaterialId, visited) }
    }

    private fun materialIds(raw: List<String>): List<UUID> =
        raw.map { materialId(it) }.distinct()

    private fun materialId(raw: String): UUID =
        runCatching { UUID.fromString(raw.trim()) }.getOrNull()
            ?: throw invalidArgument("material id is not a valid identifier")
}
