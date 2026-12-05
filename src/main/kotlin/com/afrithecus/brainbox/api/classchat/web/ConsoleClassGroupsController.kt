package com.afrithecus.brainbox.api.classchat.web

import com.afrithecus.brainbox.api.classchat.ClassChatService
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * Platform-admin group oversight. School ICT admins keep the school-scoped
 * /admin/schools/{schoolId}/class-groups surface; this one spans every school
 * and the global Brainbox Teachers Community.
 */
@RestController
@RequestMapping("/admin/console/class-groups")
@PreAuthorize("hasRole('ADMIN')")
class ConsoleClassGroupsController(private val service: ClassChatService) {

    @GetMapping
    fun groups(
        @AuthenticationPrincipal current: CurrentUser,
        @RequestParam(required = false) schoolId: String?,
        @RequestParam(required = false) scope: String?,
        @RequestParam(required = false) q: String?,
    ): List<ClassGroupPayload> = service.consoleGroups(current, schoolId, scope, q)

    @PostMapping("/{groupId}/freeze")
    fun freeze(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable groupId: String,
        @RequestBody request: AdminFreezeGroupRequest,
    ): ClassGroupPayload = service.consoleFreeze(current, groupId, request.isFrozen, request.reason)

    @PostMapping("/{groupId}/archive")
    fun archive(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable groupId: String,
        @RequestBody request: AdminArchiveGroupRequest,
    ): ClassGroupPayload = service.consoleArchive(current, groupId, request.isArchived, request.termLabel, request.reason)
}
