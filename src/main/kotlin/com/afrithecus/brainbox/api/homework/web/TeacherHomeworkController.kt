package com.afrithecus.brainbox.api.homework.web

import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.homework.HomeworkDraftService
import com.afrithecus.brainbox.api.homework.TeacherHomeworkService
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.media.MediaService
import jakarta.validation.Valid
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** Teacher homework endpoints (web homework contract). */
@RestController
@RequestMapping("/teacher/homework")
@PreAuthorize("hasAnyRole('TEACHER','CTEACHER','GRADE_COORDINATOR','ICT_ADMIN')")
class TeacherHomeworkController(
    private val service: TeacherHomeworkService,
    private val draftService: HomeworkDraftService,
    private val mediaService: MediaService,
    private val userRepository: UserRepository,
) {
    private fun teacher(current: CurrentUser) =
        userRepository.findById(current.userId).orElseThrow { notFound("User not found") }

    @GetMapping
    fun list(
        @AuthenticationPrincipal currentUser: CurrentUser,
        /** The manager's Completed tab lists archived homework, so it asks for them. */
        @RequestParam(defaultValue = "false") includeArchived: Boolean,
        /** Optional class filter (Android getHomeworkByClass). */
        @RequestParam(required = false) classId: String?,
    ): List<HomeworkPayload> = service.list(teacher(currentUser), includeArchived, classId)

    @PostMapping
    fun create(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @Valid @RequestBody request: HomeworkUpsertRequest,
    ): HomeworkPayload = service.upsert(teacher(currentUser), request)

    @PutMapping("/{homeworkId}")
    fun update(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable homeworkId: String,
        @Valid @RequestBody request: HomeworkUpsertRequest,
    ): HomeworkPayload {
        val merged = request.copy(id = homeworkId)
        return service.upsert(teacher(currentUser), merged)
    }

    @GetMapping("/{homeworkId}")
    fun get(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable homeworkId: String,
    ): HomeworkPayload = service.get(teacher(currentUser), homeworkId)

    @DeleteMapping("/{homeworkId}")
    fun delete(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable homeworkId: String,
    ): ResponseEntity<Void> {
        service.delete(teacher(currentUser), homeworkId)
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build()
    }

    @GetMapping("/{homeworkId}/submissions")
    fun submissions(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable homeworkId: String,
    ): List<SubmissionPayload> = service.submissions(teacher(currentUser), homeworkId)

    @GetMapping("/submission/{submissionId}")
    fun submission(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable submissionId: String,
    ): SubmissionPayload = service.submission(teacher(currentUser), submissionId)

    /**
     * Authorized download of a learner's attachment. The media URL is already in the
     * submission payload, but proxying it here keeps the teacher's access check on the
     * homework and gives the client a stable, non-guessable route for its download action.
     */
    @GetMapping("/submission/{submissionId}/attachment")
    fun submissionAttachment(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable submissionId: String,
    ): ResponseEntity<ByteArray> {
        val submission = service.submission(teacher(currentUser), submissionId)
        val url = submission.attachmentUrl?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw notFound("This submission has no attachment")
        val key = mediaService.managedKey(url)
            ?: return ResponseEntity.status(HttpStatus.FOUND).location(java.net.URI.create(url)).build()
        val (bytes, contentType) = mediaService.load(key)
        return ResponseEntity.ok()
            .contentType(MediaType.parseMediaType(contentType))
            .header("X-Content-Type-Options", "nosniff")
            .header("Content-Security-Policy", "default-src 'none'; sandbox")
            .header("Referrer-Policy", "no-referrer")
            .header("Content-Disposition", "attachment")
            .cacheControl(CacheControl.noStore())
            .body(bytes)
    }

    @PostMapping("/grade/{submissionId}")
    fun grade(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable submissionId: String,
        @Valid @RequestBody request: GradeSubmissionRequest,
    ): SubmissionPayload = service.grade(teacher(currentUser), submissionId, request)

    @PostMapping("/return/{submissionId}")
    fun returnSubmission(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable submissionId: String,
        @RequestBody(required = false) request: ReturnSubmissionRequest?,
    ): SubmissionPayload = service.returnSubmission(teacher(currentUser), submissionId, request ?: ReturnSubmissionRequest())

    @PostMapping("/{homeworkId}/grade-bulk")
    fun gradeBulk(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable homeworkId: String,
        @Valid @RequestBody items: List<BulkGradeItem>,
    ): List<SubmissionPayload> = service.gradeBulk(teacher(currentUser), homeworkId, items)

    @PostMapping("/{homeworkId}/archive")
    fun archive(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable homeworkId: String,
    ): ResponseEntity<Void> {
        service.archive(teacher(currentUser), homeworkId)
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build()
    }

    @DeleteMapping("/{homeworkId}/archive")
    fun unarchive(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable homeworkId: String,
    ): ResponseEntity<Void> {
        service.unarchive(teacher(currentUser), homeworkId)
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build()
    }

    @GetMapping("/drafts")
    fun drafts(@AuthenticationPrincipal currentUser: CurrentUser): List<HomeworkDraftPayload> =
        draftService.list(teacher(currentUser))

    @PostMapping("/drafts")
    fun saveDraft(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @RequestBody request: HomeworkDraftRequest,
    ): HomeworkDraftPayload = draftService.save(teacher(currentUser), request)

    @PutMapping("/drafts/{draftId}")
    fun updateDraft(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable draftId: String,
        @RequestBody request: HomeworkDraftRequest,
    ): HomeworkDraftPayload = draftService.save(teacher(currentUser), request.copy(id = draftId))

    @DeleteMapping("/drafts/{draftId}")
    fun deleteDraft(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable draftId: String,
    ): ResponseEntity<Void> {
        draftService.delete(teacher(currentUser), draftId)
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build()
    }

    @GetMapping("/progress")
    fun progress(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @RequestParam ids: List<String>,
    ): List<HomeworkProgressItem> = service.progress(teacher(currentUser), ids)

    /** Nudge one learner who has not submitted yet (writes an in-app notification). */
    @PostMapping("/{homeworkId}/remind/{studentId}")
    fun remind(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable homeworkId: String,
        @PathVariable studentId: String,
    ): ResponseEntity<Void> {
        service.remind(teacher(currentUser), homeworkId, studentId)
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build()
    }
}
