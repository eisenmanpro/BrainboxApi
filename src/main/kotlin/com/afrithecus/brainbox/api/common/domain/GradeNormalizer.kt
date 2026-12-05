package com.afrithecus.brainbox.api.common.domain

/**
 * Compatibility facade over [GradeCatalog] for existing callers.
 *
 * The canonical value is the CBC cohort year (1..12): `Form 3` -> `11`,
 * `Grade 08` -> `8`, `Standard 8` -> `8`, `Form 1` -> `9`. Pre-primary levels
 * have no numeric key and return null.
 *
 * See [GradeCatalog] for the official 8-4-4 -> CBC mapping.
 */
object GradeNormalizer {

    /** @return cohort year 1..12, or null when the input is not a basic-education grade. */
    fun canonicalKey(raw: String?): Int? = GradeCatalog.canonicalKey(raw)

    fun sameGrade(a: String?, b: String?): Boolean = GradeCatalog.sameGrade(a, b)
}
