package com.afrithecus.brainbox.api.curriculum.web

import com.afrithecus.brainbox.api.common.error.notFound
import com.afrithecus.brainbox.api.content.repository.ConceptRepository
import com.afrithecus.brainbox.api.curriculum.CurriculumQueryService
import com.afrithecus.brainbox.api.curriculum.SubjectCatalogService
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * The BrainBox subject catalogue (N3). Read-only to clients: subjects are
 * managed server-side so a teacher settings drop-down can gain a subject
 * without an app release.
 */
@RestController
@RequestMapping("/curriculum")
class SubjectController(
    private val service: SubjectCatalogService,
    private val curriculum: CurriculumQueryService,
    private val concepts: ConceptRepository,
) {

    @GetMapping("/subjects")
    fun subjects(): List<SubjectPayload> = service.all()

    /**
     * The active strands and sub-strands for one subject. The requested grade is a
     * preference (its rows sort first); every strand stays available so a teacher
     * can author any subject at any grade. This is the picker contract for My
     * Classes, homework, generation and exams; it never merges distinct subjects
     * by display-name alias.
     */
    @GetMapping("/subjects/{subjectRef}/strands")
    fun strands(
        @PathVariable subjectRef: String,
        @RequestParam(required = false) grade: String?,
    ): SubjectStrandsPayload =
        curriculum.strandsFor(subjectRef, grade) ?: throw notFound("Subject not found")

    /**
     * Every active strand, grouped by subject in the payload. Cross-subject
     * pickers (gradebook assessments, project submission) need the whole
     * catalogue in one request; the per-subject endpoint stays for cascading
     * pickers that only need one learning area.
     */
    @GetMapping("/strands")
    fun allStrands(@RequestParam(required = false) grade: String?): List<CurriculumStrandPayload> =
        curriculum.allStrands(grade)

    /**
     * Concept codes for one subject. The generation form uses this instead of a
     * free-text concept field; an unknown code used to be silently dropped by the
     * generation job and produced ungrounded content.
     */
    @GetMapping("/concepts")
    fun concepts(
        @RequestParam subject: String,
        @RequestParam(required = false) q: String?,
        @RequestParam(required = false, defaultValue = "60") limit: Int,
    ): List<ConceptPayload> {
        val subjectRow = service.resolve(subject) ?: throw notFound("Subject not found")
        val canonical = concepts.findAllBySubjectOrderBySortOrderAsc(subjectRow.name)
            .ifEmpty { concepts.findAllBySubjectOrderBySortOrderAsc(subjectRow.code) }
        val needle = q?.trim()?.lowercase().orEmpty()
        return canonical.asSequence()
            .filter { row ->
                needle.isEmpty() ||
                    row.code.lowercase().contains(needle) ||
                    row.name.lowercase().contains(needle)
            }
            .take(limit.coerceIn(1, 120))
            .map { ConceptPayload(code = it.code, name = it.name, subject = subjectRow.name, description = it.description) }
            .toList()
    }
}
