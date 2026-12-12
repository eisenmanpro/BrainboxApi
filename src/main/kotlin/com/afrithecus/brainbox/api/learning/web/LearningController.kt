package com.afrithecus.brainbox.api.learning.web

import com.afrithecus.brainbox.api.common.config.HttpCachingConfig
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import com.afrithecus.brainbox.api.learning.LearningProgressService
import com.afrithecus.brainbox.api.learning.LearningService
import com.afrithecus.brainbox.api.learning.LearningSessionService
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import jakarta.validation.Valid
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** Student learning hub (doc 03 §2). */
@RestController
@RequestMapping("/learning")
class LearningController(
    private val service: LearningService,
    private val progressService: LearningProgressService,
    private val sessionService: LearningSessionService,
    private val userRepository: UserRepository,
) {
    private fun user(current: CurrentUser) =
        userRepository.findById(current.userId).orElseThrow { com.afrithecus.brainbox.api.common.error.notFound("User not found") }

    @GetMapping("/featured")
    fun featured(@AuthenticationPrincipal currentUser: CurrentUser): List<LearningPostPayload> =
        service.featured(user(currentUser))

    @GetMapping("/trending")
    fun trending(@AuthenticationPrincipal currentUser: CurrentUser): List<LearningPostPayload> =
        service.trending(user(currentUser))

    /** Exam Hub library: quiz/practice-paper materials only, never notes or guides. */
    @GetMapping("/exams")
    fun exams(@AuthenticationPrincipal currentUser: CurrentUser): List<LearningPostPayload> =
        service.examMaterials(user(currentUser))

    @GetMapping("/subject/{subject}")
    fun bySubject(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable subject: String,
    ): List<LearningPostPayload> = service.bySubject(user(currentUser), subject)

    @GetMapping("/search")
    fun search(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @RequestParam q: String,
    ): List<LearningPostPayload> = service.search(user(currentUser), q)

    @GetMapping("/post/{postId}")
    fun detail(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable postId: String,
    ): LearningPostPayload = service.detail(user(currentUser), postId)

    /** Read a shared material by its material id (message/group share path). */
    @GetMapping("/material/{materialId}")
    fun material(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable materialId: String,
    ): LearningPostPayload = service.materialDetail(user(currentUser), materialId)

    /** Origin-cached (H1): ETag + `max-age=60, must-revalidate, private`. */
    @GetMapping("/post/{postId}/content")
    fun content(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable postId: String,
    ): ResponseEntity<List<LearningContentPayload>> =
        ResponseEntity.ok()
            .cacheControl(HttpCachingConfig.CONTENT_READ_CACHE_CONTROL)
            .body(service.contentOf(user(currentUser), postId))

    @PostMapping("/post/{postId}/view")
    fun recordView(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable postId: String,
    ): ResponseEntity<Void> {
        service.recordView(user(currentUser), postId)
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build()
    }

    /** Upsert one learner viewing session (periodic flushes are idempotent). */
    @PostMapping("/post/{postId}/session")
    fun recordSession(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable postId: String,
        @Valid @RequestBody request: LearningSessionRequest,
    ): LearningSessionPayload = sessionService.recordForPost(user(currentUser), postId, request)

    @PostMapping("/material/{materialId}/session")
    fun recordMaterialSession(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable materialId: String,
        @Valid @RequestBody request: LearningSessionRequest,
    ): LearningSessionPayload = sessionService.recordForMaterial(user(currentUser), materialId, request)

    @PostMapping("/progress")
    fun learningProgress(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @Valid @RequestBody request: LearningProgressRequest,
    ): LearningProgressPayload = progressService.upsert(user(currentUser), request)

    @GetMapping("/continue/{userId}")
    fun continueLearning(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable userId: String,
    ): List<ContinueLearningItem> {
        if (userId != currentUser.userId.toString()) {
            throw com.afrithecus.brainbox.api.common.error.ApiException(
                com.afrithecus.brainbox.api.common.error.ApiErrorCode.FORBIDDEN,
                "Cannot read another user's progress",
            )
        }
        return progressService.continueLearning(user(currentUser))
    }

    @GetMapping("/recommendations/{userId}")
    fun recommendations(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable userId: String,
    ): List<RecommendationPayload> {
        if (userId != currentUser.userId.toString()) {
            throw com.afrithecus.brainbox.api.common.error.ApiException(
                com.afrithecus.brainbox.api.common.error.ApiErrorCode.FORBIDDEN,
                "Cannot read another user's recommendations",
            )
        }
        return progressService.recommendations(user(currentUser))
    }
}
