package com.afrithecus.brainbox.api.content.web

import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.content.ReviewDelegationService
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/**
 * API-only review delegation control. A platform admin can delegate any school's
 * scoped content (or platform-wide content) to a teacher; a school ICT admin can
 * delegate only inside their own school. The web teacher queue consumes the grant
 * automatically; this controller owns the admin surface.
 */
@RestController
@RequestMapping("/admin/content/review-delegations")
@PreAuthorize("hasAnyRole('ADMIN','ICT_ADMIN')")
class ReviewDelegationController(
    private val service: ReviewDelegationService,
    private val users: UserRepository,
) {

    @GetMapping
    fun list(@AuthenticationPrincipal currentUser: CurrentUser): List<ReviewDelegationPayload> =
        service.list(actor(currentUser))

    @PostMapping
    fun create(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @RequestBody request: ReviewDelegationRequest,
    ): ReviewDelegationPayload = service.create(actor(currentUser), request)

    @DeleteMapping("/{id}")
    fun delete(@AuthenticationPrincipal currentUser: CurrentUser, @PathVariable id: String) {
        service.delete(
            actor(currentUser),
            runCatching { UUID.fromString(id) }.getOrElse { throw invalidArgument("id is not a UUID: " + id) },
        )
    }

    private fun actor(currentUser: CurrentUser) =
        users.findById(currentUser.userId).orElseThrow { notFound("User not found") }
}
