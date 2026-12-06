package com.afrithecus.brainbox.api.content.validation

import org.springframework.stereotype.Component

/** Curriculum: the unit resolves to a concept and a national curriculum mapping. */
@Component
class CurriculumValidator : ContentValidator {

    override val name: String = "curriculum"

    override fun validate(ctx: ValidationContext): List<ValidationFinding> {
        val findings = mutableListOf<ValidationFinding>()

        if (ctx.unit.conceptId == null) {
            // A teacher may generate from the offered strand/sub-strand chips without
            // a concept code. That is a strand-grounded unit, not a blocker; the
            // concept is only mandatory when no curriculum anchor was supplied.
            val hasStrand = !ctx.unit.cbcStrand.isNullOrBlank()
            val hasSubStrand = !ctx.unit.cbcSubStrand.isNullOrBlank()
            findings += if (hasStrand || hasSubStrand) {
                ValidationFinding(
                    FindingSeverity.WARNING,
                    "CURRICULUM_STRAND_ONLY",
                    "the unit is grounded by a strand/sub-strand, not a concept",
                )
            } else {
                ValidationFinding(
                    FindingSeverity.BLOCKER, "CURRICULUM_CONCEPT_MISSING", "the unit has no concept or strand"
                )
            }
            return findings
        }
        if (ctx.concept == null) {
            findings += ValidationFinding(
                FindingSeverity.BLOCKER, "CURRICULUM_CONCEPT_UNKNOWN", "the unit concept does not resolve"
            )
        }
        if (ctx.curriculumMapping == null) {
            findings += ValidationFinding(
                FindingSeverity.BLOCKER,
                "CURRICULUM_MAP_MISSING",
                "no curriculum mapping for concept " + ctx.unit.conceptId,
            )
        }

        return findings
    }
}
