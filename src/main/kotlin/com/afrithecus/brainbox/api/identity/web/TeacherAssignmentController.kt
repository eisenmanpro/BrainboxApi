package com.afrithecus.brainbox.api.identity.web

import com.afrithecus.brainbox.api.identity.TeacherAssignmentService
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** Teacher self-service for classes they teach (never class ownership). */
@RestController
@RequestMapping("/teacher")
@PreAuthorize("hasRole('TEACHER')")
class TeacherAssignmentController(private val service: TeacherAssignmentService) {

    @GetMapping("/my-classes")
    fun myClasses(@AuthenticationPrincipal current: CurrentUser): TeacherClassesPayload = service.myClasses(current)

    @PostMapping("/teaching-assignments")
    fun create(
        @AuthenticationPrincipal current: CurrentUser,
        @RequestBody request: CreateTeachingAssignmentRequest,
    ): TeacherClassesPayload = service.selfCreate(current, request)

    @PutMapping("/teaching-assignments/{classId}")
    fun update(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable classId: String,
        @RequestBody request: UpdateTeachingAssignmentRequest,
    ): TeacherClassesPayload = service.selfUpdate(current, classId, request)

    @DeleteMapping("/teaching-assignments/{classId}")
    fun delete(
        @AuthenticationPrincipal current: CurrentUser,
        @PathVariable classId: String,
    ) {
        service.selfDelete(current, classId)
    }
}
