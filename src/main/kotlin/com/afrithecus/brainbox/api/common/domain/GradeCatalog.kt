package com.afrithecus.brainbox.api.common.domain

/**
 * Canonical grade identity for every grade-scoped feature.
 *
 * A grade is a cohort, not a display string. [key] is the stable identity
 * ("Y1".."Y12", "PP1", "PP2"); [label] is how the school writes it.
 *
 * Official 8-4-4 -> CBC cohort map (KICD: Standard One to Form Four replaced by
 * Grade 1 to Grade 12):
 *
 *   Standard N -> YN          Form N -> Y(N + 8)
 *   Grade N    -> YN          PP1/PP2 remain separate
 *
 * So Form 3 is the Grade 11 cohort, never Grade 8. Matching is by key; display
 * uses the school's label. Clients must not re-implement this arithmetic.
 */
enum class GradeSystem { CBC, EIGHT_FOUR_FOUR, OTHER }

enum class GradeStage { PRE_PRIMARY, PRIMARY, JUNIOR_SECONDARY, SENIOR_SECONDARY }

data class GradeRef(
    val key: String,
    val label: String,
    val system: GradeSystem,
    val stage: GradeStage,
    val year: Int,
    val order: Int,
    /** True for a bare number that does not say whether it is a Grade or a Form. */
    val ambiguous: Boolean = false,
)

object GradeCatalog {

    private val WORD_NUMBERS = mapOf(
        "one" to 1, "two" to 2, "three" to 3, "four" to 4,
        "five" to 5, "six" to 6, "seven" to 7, "eight" to 8,
        "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12,
    )

    private val ROMAN_NUMBERS = mapOf(
        "i" to 1, "ii" to 2, "iii" to 3, "iv" to 4,
    )

    /** Resolve a stored or user-entered label to its canonical cohort. */
    fun resolve(raw: String?): GradeRef? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim().lowercase()
            .replace('_', ' ')
            .replace('-', ' ')
            .replace(Regex("""\s+"""), " ")
        if (cleaned.isEmpty()) return null

        prePrimary(cleaned)?.let { return it }

        val number = extractNumber(cleaned) ?: return null
        val isForm = cleaned.contains("form") || cleaned.contains("secondary")
        val isStandard = cleaned.contains("standard") || cleaned.contains("std") || cleaned.contains("primary")
        val isGrade = cleaned.contains("grade")
        val isBare = !isForm && !isStandard && !isGrade

        return when {
            isForm -> {
                if (number !in 1..4) return null
                cohort(number + 8, "Form $number", GradeSystem.EIGHT_FOUR_FOUR)
            }
            isStandard -> {
                if (number !in 1..8) return null
                cohort(number, "Standard $number", GradeSystem.EIGHT_FOUR_FOUR)
            }
            isGrade -> {
                if (number !in 1..12) return null
                cohort(number, "Grade $number", GradeSystem.CBC)
            }
            isBare -> {
                if (number !in 1..12) return null
                cohort(number, "Grade $number", GradeSystem.OTHER, ambiguous = true)
            }
            else -> null
        }
    }

    /** Resolve an explicit canonical key such as "Y11" or "PP2". */
    fun fromKey(key: String?): GradeRef? {
        if (key.isNullOrBlank()) return null
        val cleaned = key.trim().uppercase()
        return when {
            cleaned == "PP1" -> pp1()
            cleaned == "PP2" -> pp2()
            cleaned.startsWith("Y") -> cleaned.drop(1).toIntOrNull()
                ?.takeIf { it in 1..12 }
                ?.let { cohort(it, "Grade $it", GradeSystem.OTHER) }
            else -> null
        }
    }

    fun key(raw: String?): String? = resolve(raw)?.key

    fun label(raw: String?): String? = resolve(raw)?.label

    /** Historical numeric key (1..12) used by older callers; PP levels return null. */
    fun canonicalKey(raw: String?): Int? {
        val ref = resolve(raw) ?: return null
        return ref.year.takeIf { ref.key.startsWith("Y") }
    }

    fun sameGrade(a: String?, b: String?): Boolean {
        val ka = key(a) ?: return false
        val kb = key(b) ?: return false
        return ka == kb
    }

    private fun prePrimary(cleaned: String): GradeRef? = when {
        cleaned == "pp1" || cleaned == "pp 1" || cleaned.contains("nursery") ||
            cleaned.contains("pre primary 1") -> pp1()
        cleaned == "pp2" || cleaned == "pp 2" || cleaned == "kg" ||
            cleaned.contains("pre unit") || cleaned.contains("pre primary 2") -> pp2()
        else -> null
    }

    private fun pp1() = GradeRef(
        key = "PP1",
        label = "PP1",
        system = GradeSystem.CBC,
        stage = GradeStage.PRE_PRIMARY,
        year = 0,
        order = 0,
    )

    private fun pp2() = GradeRef(
        key = "PP2",
        label = "PP2",
        system = GradeSystem.CBC,
        stage = GradeStage.PRE_PRIMARY,
        year = 0,
        order = 1,
    )

    private fun cohort(
        year: Int,
        label: String,
        system: GradeSystem,
        ambiguous: Boolean = false,
    ): GradeRef = GradeRef(
        key = "Y$year",
        label = label,
        system = system,
        stage = stageOf(year),
        year = year,
        order = year,
        ambiguous = ambiguous,
    )

    private fun stageOf(year: Int): GradeStage = when {
        year in 1..6 -> GradeStage.PRIMARY
        year in 7..9 -> GradeStage.JUNIOR_SECONDARY
        year in 10..12 -> GradeStage.SENIOR_SECONDARY
        else -> GradeStage.PRIMARY
    }

    private fun extractNumber(cleaned: String): Int? {
        Regex("""\d{1,2}""").findAll(cleaned).forEach { match ->
            val value = match.value.toIntOrNull()
            if (value != null && value in 1..12) return value
        }
        val tokens = cleaned.split(Regex("""[^a-z0-9]+"""))
        tokens.firstNotNullOfOrNull { token ->
            WORD_NUMBERS[token] ?: ROMAN_NUMBERS[token]
        }?.let { return it }
        return null
    }
}
