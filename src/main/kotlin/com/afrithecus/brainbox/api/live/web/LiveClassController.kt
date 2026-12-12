package com.afrithecus.brainbox.api.live.web

import com.afrithecus.brainbox.api.common.error.invalidArgument
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import com.afrithecus.brainbox.api.live.LiveClassService
import com.afrithecus.brainbox.api.live.TeacherLiveClassService
import jakarta.validation.Valid
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * Student/participant live-class surface (doc 05 §4): list/detail/register/
 * attendance/polls/chat/participants. Every read is scoped to the stored
 * visibility; the caller cannot enumerate another school's or class's session.
 */
@RestController
@RequestMapping("/live")
class LiveClassController(
    private val service: LiveClassService,
    private val hosting: TeacherLiveClassService,
) {

    @GetMapping("/now")
    fun liveNow(@AuthenticationPrincipal current: CurrentUser): List<LiveClassPayload> =
        service.ongoing(current)

    @GetMapping("/upcoming")
    fun upcoming(@AuthenticationPrincipal current: CurrentUser): List<LiveClassPayload> =
        service.upcoming(current)

    @GetMapping("/ongoing")
    fun ongoing(@AuthenticationPrincipal current: CurrentUser): List<LiveClassPayload> =
        service.ongoing(current)

    @GetMapping("/completed")
    fun completed(@AuthenticationPrincipal current: CurrentUser): List<LiveClassPayload> =
        service.completed(current)

    @GetMapping("/replays")
    fun replays(@AuthenticationPrincipal current: CurrentUser): List<RecordedReplayPayload> =
        service.replays(current)

    @GetMapping("/spotlight")
    fun spotlight(@AuthenticationPrincipal current: CurrentUser): TeacherSpotlightPayload =
        service.spotlight(current)

    @GetMapping("/class/{classId}")
    fun detail(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable classId: String,
    ): LiveClassPayload = service.detail(current, classId)

    @PostMapping("/class/{classId}/register")
    fun register(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable classId: String,
    ): Map<String, String> = service.register(current, classId)

    @PostMapping("/class/{classId}/attendance")
    fun attendance(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable classId: String,
        @RequestBody request: AttendanceRequest,
    ): Map<String, String> = service.recordAttendance(current, classId, request)

    @GetMapping("/class/{classId}/polls")
    fun polls(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable classId: String,
    ): List<LivePollPayload> = service.polls(current, classId)

    /** The persisted transcript for anyone who may see the class (chat permission applied on send). */
    @GetMapping("/class/{classId}/messages")
    fun messages(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable classId: String,
    ): List<ChatMessagePayload> = hosting.messages(current, classId)

    @PostMapping("/class/{classId}/messages")
    fun sendMessage(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable classId: String,
        @RequestBody message: ChatMessagePayload,
    ): ChatMessagePayload = hosting.sendMessage(current, classId, message)

    /** Participant roster for the learner/teacher preview surface. */
    @GetMapping("/class/{classId}/participants")
    fun participants(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable classId: String,
    ): List<LiveClassParticipantPayload> = hosting.participantsFor(current, classId)

    @PostMapping("/class/{classId}/poll")
    fun createPoll(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable classId: String,
        @RequestParam(required = false) clientPollId: String?,
        @Valid @RequestBody request: CreatePollRequest,
    ): LivePollPayload = service.createParticipantPoll(current, classId, request, clientPollId)

    /**
     * Closes a poll. The host, an admin, or the poll's own author may call it; a replay
     * returns the already-closed poll rather than an error.
     */
    @PostMapping("/class/{classId}/poll/{pollId}/end")
    fun endPoll(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable classId: String,
        @PathVariable pollId: String,
    ): LivePollPayload = service.endPoll(current, classId, pollId)

    @PostMapping("/class/{classId}/poll/{pollId}/vote")
    fun vote(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable classId: String,
        @PathVariable pollId: String,
        @RequestParam(required = false) optionIndex: Int?,
        @RequestBody(required = false) body: Map<String, Int>?,
    ): LivePollPayload {
        val index = optionIndex ?: body?.get("optionIndex")
            ?: throw invalidArgument("optionIndex is required")
        return service.vote(current, classId, pollId, index)
    }
}
