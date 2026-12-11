package com.afrithecus.brainbox.api.learning.web

import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.learning.MaterialPathService
import com.afrithecus.brainbox.api.learning.TeacherContentService
import com.afrithecus.brainbox.api.learning.web.MaterialUsagePayload
import com.afrithecus.brainbox.api.learning.web.MaterialVersionPayload
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RequestPart
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile

/**
 * Teacher content management (docs/ongoing/api_content_changes.md). The signed-in
 * teacher is authoritative; the client's teacherId query is ignored.
 */
@RestController
@RequestMapping("/teacher")
class TeacherContentController(
    private val service: TeacherContentService,
    private val pathService: MaterialPathService,
    private val userRepository: UserRepository,
) {
    private fun teacher(current: CurrentUser) =
        userRepository.findById(current.userId).orElseThrow { notFound("User not found") }

    @GetMapping("/posts")
    fun posts(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @RequestParam(required = false) teacherId: String?,
    ): List<TeacherPostPayload> = service.posts(teacher(currentUser))

    @GetMapping("/content")
    fun content(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @RequestParam(required = false) teacherId: String?,
        @RequestParam(required = false) type: String?,
    ): List<TeacherContentPayload> = service.content(teacher(currentUser), type)

    @GetMapping("/content/public")
    fun publicMaterials(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @RequestParam(required = false) type: String?,
        @RequestParam(required = false) subject: String?,
        @RequestParam(required = false) gradeLevel: String?,
        @RequestParam(required = false) q: String?,
        @RequestParam(required = false) origin: String?,
    ): List<PublicMaterialPayload> = service.publicMaterials(teacher(currentUser), type, subject, gradeLevel, q, origin)

    /**
     * Generated materials visible to the caller by scope. Backs the Content Studio
     * Generated tab, including SCHOOL/GRADE rows that are not owned by the caller.
     */
    @GetMapping("/content/generated")
    fun generatedMaterials(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @RequestParam(required = false) type: String?,
        @RequestParam(required = false) subject: String?,
        @RequestParam(required = false) gradeLevel: String?,
        @RequestParam(required = false) q: String?,
        @RequestParam(required = false) scope: String?,
    ): List<PublicMaterialPayload> =
        service.generatedMaterials(teacher(currentUser), type, subject, gradeLevel, q, scope)

    @PostMapping("/content/public/{materialId}/adopt")
    fun adoptPublicMaterial(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable materialId: String,
    ): AdoptedPublicMaterialPayload = service.adoptPublicMaterial(teacher(currentUser), materialId)

    /**
     * Copy a material shared through a message or class group into the caller's
     * own library. The share grant is the authorization; the source is never
     * mutated and the copy is idempotent per teacher + source material.
     */
    @PostMapping("/content/shared/{materialId}/adopt")
    fun adoptSharedMaterial(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable materialId: String,
    ): AdoptedPublicMaterialPayload = service.adoptSharedMaterial(teacher(currentUser), materialId)

    /** Copy a generated material the caller can already see by scope. */
    @PostMapping("/content/generated/{materialId}/adopt")
    fun adoptGeneratedMaterial(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable materialId: String,
    ): AdoptedPublicMaterialPayload = service.adoptGeneratedMaterial(teacher(currentUser), materialId)

    @PostMapping("/content/post")
    fun createPost(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @RequestBody post: TeacherPostPayload,
    ): TeacherPostPayload = service.createPost(teacher(currentUser), post)

    @PutMapping("/content/material/{materialId}")
    fun updateMaterial(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable materialId: String,
        @RequestBody request: MaterialUpdateRequest,
    ): TeacherContentPayload = service.updateMaterial(teacher(currentUser), materialId, request)

    @PostMapping("/content/material/{materialId}/publish")
    fun publishMaterial(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable materialId: String,
        @RequestParam(required = false) publishDate: Long?,
    ): TeacherContentPayload = service.publishMaterial(teacher(currentUser), materialId, publishDate)

    @GetMapping("/content/material/{materialId}/versions")
    fun materialVersions(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable materialId: String,
    ): List<MaterialVersionPayload> = service.materialVersions(teacher(currentUser), materialId)

    @PostMapping("/content/material/{materialId}/versions/{versionId}/restore")
    fun restoreMaterialVersion(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable materialId: String,
        @PathVariable versionId: String,
    ): TeacherContentPayload = service.restoreVersion(teacher(currentUser), materialId, versionId)

    @PostMapping("/content/material/{materialId}/archive")
    fun archiveMaterial(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable materialId: String,
    ): TeacherContentPayload = service.archiveMaterial(teacher(currentUser), materialId)

    @DeleteMapping("/content/material/{materialId}/archive")
    fun unarchiveMaterial(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable materialId: String,
    ): TeacherContentPayload = service.unarchiveMaterial(teacher(currentUser), materialId)

    @DeleteMapping("/content/material/{materialId}")
    fun deleteMaterial(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable materialId: String,
    ): ResponseEntity<Void> {
        service.deleteMaterial(teacher(currentUser), materialId)
        return ResponseEntity.noContent().build()
    }

    @GetMapping("/content/drafts")
    fun drafts(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @RequestParam(required = false) teacherId: String?,
    ): List<TeacherContentDraftPayload> = service.drafts(teacher(currentUser))

    @PostMapping("/content/drafts")
    fun saveDraft(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @RequestBody draft: TeacherContentDraftPayload,
    ): TeacherContentDraftPayload = service.saveDraft(teacher(currentUser), draft)

    @DeleteMapping("/content/drafts/{draftId}")
    fun deleteDraft(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable draftId: String,
    ): ResponseEntity<Void> {
        service.deleteDraft(teacher(currentUser), draftId)
        return ResponseEntity.noContent().build()
    }

    @GetMapping("/documents")
    fun documents(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @RequestParam(required = false) teacherId: String?,
    ): List<TeacherDocumentPayload> = service.documents(teacher(currentUser))

    @PostMapping("/content/document")
    fun uploadDocument(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @RequestPart("title") title: String,
        @RequestPart(value = "description", required = false) description: String?,
        @RequestPart("type") type: String,
        @RequestPart(value = "authorName", required = false) authorName: String?,
        @RequestPart(value = "gradeLevel", required = false) gradeLevel: String?,
        @RequestPart(value = "subject", required = false) subject: String?,
        @RequestPart(value = "topic", required = false) topic: String?,
        @RequestPart(value = "fileSizeBytes", required = false) fileSizeBytes: String?,
        @RequestPart(value = "teacherId", required = false) teacherId: String?,
        @RequestPart(value = "id", required = false) id: String?,
        @RequestPart(value = "file", required = false) file: MultipartFile?,
        /**
         * A confirmed client-direct upload to reference instead of the bytes, so a
         * presigned PUT can create the document (see api_presigned_upload_changes.md).
         */
        @RequestPart(value = "uploadId", required = false) uploadId: String?,
    ): TeacherDocumentPayload = service.uploadDocument(
        teacher(currentUser),
        id,
        title,
        description,
        type,
        authorName,
        gradeLevel,
        subject,
        topic,
        fileSizeBytes?.trim()?.toLongOrNull(),
        file,
        uploadId,
    )

    @DeleteMapping("/content/document/{documentId}")
    fun deleteDocument(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable documentId: String,
    ): ResponseEntity<Void> {
        service.deleteDocument(teacher(currentUser), documentId)
        return ResponseEntity.noContent().build()
    }

    @GetMapping("/content/{materialId}/usage")
    fun usage(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable materialId: String,
    ): MaterialUsagePayload = service.usage(teacher(currentUser), materialId)

    @GetMapping("/content/{contentId}/analytics")
    fun analytics(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable contentId: String,
        @RequestParam(required = false) teacherId: String?,
    ): ContentAnalyticsPayload = service.analytics(teacher(currentUser), contentId)

    /** Composed, multi-source material insight (reach, outcomes, CBC, trends). */
    @GetMapping("/content/{contentId}/insights")
    fun insights(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable contentId: String,
        @RequestParam(required = false) range: String?,
    ): MaterialInsightPayload = service.insights(teacher(currentUser), contentId, range)

    /** Server-owned library rollup over one activity window. */
    @GetMapping("/content/insights/summary")
    fun insightSummary(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @RequestParam(required = false) range: String?,
    ): MaterialInsightSummaryPayload = service.insightSummary(teacher(currentUser), range)

    /** Series, previous/next and prerequisite guidance for one material. */
    @GetMapping("/content/{contentId}/path")
    fun path(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable contentId: String,
    ): MaterialPathPayload = pathService.pathForTeacher(teacher(currentUser), contentId)

    @GetMapping("/content/series")
    fun series(
        @AuthenticationPrincipal currentUser: CurrentUser,
    ): List<MaterialSeriesPayload> = pathService.series(teacher(currentUser))

    @PostMapping("/content/series")
    fun createSeries(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @RequestBody request: MaterialSeriesUpsertRequest,
    ): MaterialSeriesPayload = pathService.createSeries(teacher(currentUser), request)

    @PutMapping("/content/series/{seriesId}")
    fun updateSeries(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable seriesId: String,
        @RequestBody request: MaterialSeriesUpsertRequest,
    ): MaterialSeriesPayload = pathService.updateSeries(teacher(currentUser), seriesId, request)

    @PostMapping("/content/series/{seriesId}/items")
    fun addSeriesItem(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable seriesId: String,
        @RequestBody request: MaterialSeriesItemRequest,
    ): MaterialSeriesPayload = pathService.addItem(teacher(currentUser), seriesId, request)

    @DeleteMapping("/content/series/{seriesId}/items/{materialId}")
    fun removeSeriesItem(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable seriesId: String,
        @PathVariable materialId: String,
    ): MaterialSeriesPayload = pathService.removeItem(teacher(currentUser), seriesId, materialId)

    @PostMapping("/content/{contentId}/prerequisites")
    fun prerequisites(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable contentId: String,
        @RequestBody request: MaterialPrerequisiteRequest,
    ): MaterialPathPayload = pathService.setPrerequisites(teacher(currentUser), contentId, request)

    /** Copy/derivation edges for this material (copiedFrom + own copies). */
    @GetMapping("/content/{contentId}/lineage")
    fun lineage(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable contentId: String,
    ): MaterialLineagePayload = service.lineage(teacher(currentUser), contentId)
}
