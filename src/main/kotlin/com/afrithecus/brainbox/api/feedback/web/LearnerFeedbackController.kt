package com.afrithecus.brainbox.api.feedback.web

import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.feedback.FeedbackService
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import com.afrithecus.brainbox.api.identity.repository.UserRepository
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/** One feedback item and the learner/parent acknowledgement actions. */
data class AcknowledgeFeedbackRequest(val note: String? = null)

/**
 * Learner- and parent-facing feedback reads. The teacher write surface lives in
 * [FeedbackController]; this controller never exposes a teacher-only note.
 */
@RestController
class LearnerFeedbackController(
    private val service: FeedbackService,
    private val userRepository: UserRepository,
) {
    private fun actor(current: CurrentUser) =
        userRepository.findById(current.userId).orElseThrow { notFound("User not found") }

    @GetMapping("/student/feedback")
    fun inbox(@AuthenticationPrincipal current: CurrentUser): List<TeacherFeedbackPayload> =
        service.inbox(actor(current))

    @GetMapping("/student/feedback/{feedbackId}")
    fun one(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable feedbackId: String,
    ): TeacherFeedbackPayload = service.getForStudent(actor(current), feedbackId)

    @PostMapping("/student/feedback/{feedbackId}/read")
    fun read(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable feedbackId: String,
    ): TeacherFeedbackPayload = service.markRead(actor(current), feedbackId)

    @PostMapping("/student/feedback/{feedbackId}/acknowledge")
    fun acknowledge(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable feedbackId: String,
        @RequestBody(required = false) request: AcknowledgeFeedbackRequest?,
    ): TeacherFeedbackPayload = service.acknowledge(actor(current), feedbackId, request?.note)

    @GetMapping("/parent/child/{childId}/feedback")
    fun childInbox(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable childId: String,
    ): List<TeacherFeedbackPayload> = service.inboxForParent(actor(current), childId)
}
