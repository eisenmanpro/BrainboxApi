package com.afrithecus.brainbox.api.exams.web

import com.afrithecus.brainbox.api.exams.PracticePaperService
import com.afrithecus.brainbox.api.identity.model.CurrentUser
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/**
 * Teacher-only practice-paper preview. The learner endpoint deliberately omits
 * keys; this surface keeps the authoring/marking view for staff.
 */
@RestController
@RequestMapping("/teacher/practice-papers")
class TeacherPracticePaperController(
    private val service: PracticePaperService,
) {
    @GetMapping("/{examId}/content")
    fun content(
        @AuthenticationPrincipal currentUser: CurrentUser,
        @PathVariable examId: String,
    ): ExamContentPayload = service.teacherContent(currentUser.userId, examId)
}
