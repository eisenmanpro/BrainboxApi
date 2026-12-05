package com.afrithecus.brainbox.api.contests.web

import com.afrithecus.brainbox.api.contests.admin.ContestAuthoringService
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** Contest authoring (platform admin + school ICT admin moderation). */
@RestController
@RequestMapping("/admin/contests")
class ContestAdminController(private val authoring: ContestAuthoringService) {

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    fun create(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @Valid @RequestBody request: CreateContestRequest,
    ): ContestPayload = authoring.create(request, currentUser.userId)

    @GetMapping
    @PreAuthorize("hasRole('ADMIN')")
    fun list(): List<ContestPayload> = authoring.list()

    @GetMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    fun get(@PathVariable id: String): ContestPayload = authoring.get(id)

    /** Every contest in the admin's school, all lifecycles (moderation queue). */
    @GetMapping("/school")
    @PreAuthorize("hasAnyRole('ADMIN','TEACHER')")
    fun schoolContests(@AuthenticationPrincipal currentUser: CurrentUser): List<ContestPayload> =
        authoring.schoolContestsForAdmin(currentUser.userId)

    @PostMapping("/{id}/finalise")
    @PreAuthorize("hasAnyRole('ADMIN','TEACHER')")
    fun finalise(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable id: String,
    ): ContestPayload = authoring.adminFinalise(id, currentUser.userId)

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','TEACHER')")
    fun cancel(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable id: String,
    ): ResponseEntity<Void> {
        authoring.cancel(id, currentUser.userId)
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build()
    }
}
