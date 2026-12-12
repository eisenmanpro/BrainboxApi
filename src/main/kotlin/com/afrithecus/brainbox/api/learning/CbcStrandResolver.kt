package com.afrithecus.brainbox.api.learning

import com.afrithecus.brainbox.api.cbcratings.entity.CbcStrandEntity
import com.afrithecus.brainbox.api.cbcratings.repository.CbcStrandRepository
import org.springframework.stereotype.Service
import java.util.Locale

/** Where a resolved strand came from. */
enum class StrandTaxonomy { SUBJECT_STRAND, CORE_COMPETENCY, UNKNOWN }

/**
 * One canonical strand identity. A code is the join key; the name is what a
 * teacher reads. `gradeLevel` is the catalogue row's grade (usually `ALL`).
 */
data class StrandRef(
    val code: String,
    val name: String,
    val subject: String?,
    val gradeLevel: String?,
    val taxonomy: StrandTaxonomy,
    /** Stable subject code (MAT, INT, PHY, ...); null for legacy/core rows. */
    val subjectCode: String? = null,
)

/**
 * Resolves the four strand vocabularies the app has accumulated:
 *
 *  - subject-strand codes (`MAT-NUM`) from the CBC catalogue;
 *  - subject-strand names (`Numbers`) from paper-exam subject configs;
 *  - the seven core competencies (`CS1`..`CS7` and their names);
 *  - legacy homework labels (`Oral Expression`, `Logical Sequencing`, ...).
 *
 * The resolver is deliberately read-only and conservative: an unknown value is
 * kept as an [StrandTaxonomy.UNKNOWN] ref so a caller can surface it instead of
 * silently inventing or dropping evidence.
 */
@Service
class CbcStrandResolver(
    private val repository: CbcStrandRepository,
) {

    data class CoreCompetency(val code: String, val name: String)

    private val coreCompetencies = listOf(
        CoreCompetency("CS1", "Communication & Collaboration"),
        CoreCompetency("CS2", "Critical Thinking & Problem Solving"),
        CoreCompetency("CS3", "Imagination & Creativity"),
        CoreCompetency("CS4", "Citizenship"),
        CoreCompetency("CS5", "Digital Literacy"),
        CoreCompetency("CS6", "Learning to Learn"),
        CoreCompetency("CS7", "Self-Efficacy"),
    )

    /** Legacy labels that were used by homework/exam question pickers. */
    private val coreAliases = mapOf(
        "oral expression" to "CS1",
        "collaboration" to "CS1",
        "communication and collaboration" to "CS1",
        "logical sequencing" to "CS2",
        "critical thinking" to "CS2",
        "critical thinking and problem solving" to "CS2",
        "creativity" to "CS3",
        "imagination and creativity" to "CS3",
        "citizenship" to "CS4",
        "digital literacy" to "CS5",
        "learning to learn" to "CS6",
        "self efficacy" to "CS7",
    )

    /** Subject spellings that mean the same learning area. */
    private val subjectAliases = mapOf(
        "science and technology" to "integrated science",
        "science technology" to "integrated science",
        "science" to "integrated science",
        "physics" to "integrated science",
        "chemistry" to "integrated science",
        "biology" to "integrated science",
        "creative arts and craft" to "creative arts and sports",
        "creative arts" to "creative arts and sports",
        "physical and health education" to "physical and health education",
        "physical health education" to "physical and health education",
        "phe" to "physical and health education",
        "history" to "social studies",
        "geography" to "social studies",
    )

    fun coreCompetencies(): List<StrandRef> = coreCompetencies.map {
        StrandRef(it.code, it.name, null, "ALL", StrandTaxonomy.CORE_COMPETENCY)
    }

    /** Normalize a code/name/label for comparison. */
    fun normalize(raw: String?): String = raw.orEmpty()
        .trim()
        .lowercase(Locale.ROOT)
        .replace('&', ' ')
        .replace(Regex("[^a-z0-9]+"), " ")
        .trim()

    fun subjectKey(raw: String?): String {
        val normalized = normalize(raw)
        return subjectAliases[normalized] ?: normalized
    }

    /**
     * Resolve a stored tag. Returns null only when [raw] is blank.
     * Unknown values are returned as UNKNOWN refs so analytics can warn.
     */
    fun resolve(raw: String?, subject: String? = null, gradeLevel: String? = null): StrandRef? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null

        // Core competency by code or label.
        val coreByCode = coreCompetencies.firstOrNull { it.code.equals(value, ignoreCase = true) }
        if (coreByCode != null) {
            return StrandRef(coreByCode.code, coreByCode.name, null, "ALL", StrandTaxonomy.CORE_COMPETENCY)
        }
        val normalizedValue = normalize(value)
        val coreByName = coreCompetencies.firstOrNull { normalize(it.name) == normalizedValue }
        if (coreByName != null) {
            return StrandRef(coreByName.code, coreByName.name, null, "ALL", StrandTaxonomy.CORE_COMPETENCY)
        }
        val aliasCode = coreAliases[normalizedValue]
        if (aliasCode != null) {
            val core = coreCompetencies.first { it.code == aliasCode }
            return StrandRef(core.code, core.name, null, "ALL", StrandTaxonomy.CORE_COMPETENCY)
        }

        val rows = repository.findAllByOrderBySortOrderAsc()
        val exactCode = rows.firstOrNull { it.code.equals(value, ignoreCase = true) }
        if (exactCode != null) return catalogueRef(exactCode)

        val wantedSubject = subjectKey(subject)
        val wantedGrade = canonicalGrade(gradeLevel)
        val byName = rows.filter { normalize(it.name) == normalizedValue }
        val scoped = byName.filter { row ->
            (wantedSubject.isEmpty() || subjectKey(row.subject) == wantedSubject) &&
                (wantedGrade == null || row.gradeLevel.equals(wantedGrade, ignoreCase = true) || row.gradeLevel.equals("ALL", ignoreCase = true))
        }
        val chosen = scoped.firstOrNull() ?: byName.firstOrNull()
        if (chosen != null) return catalogueRef(chosen)

        // A subject-scoped value that is a sub-strand name still resolves to the
        // sub-strand; the code remains the stable identity.
        val byNameScoped = rows.filter { normalize(it.name) == normalizedValue }
        if (byNameScoped.isNotEmpty()) return catalogueRef(byNameScoped.first())

        return StrandRef(value, value, subject?.trim()?.takeIf { it.isNotEmpty() }, gradeLevel, StrandTaxonomy.UNKNOWN)
    }

    fun resolveMany(raw: Collection<String>, subject: String? = null, gradeLevel: String? = null): List<StrandRef> =
        raw.mapNotNull { resolve(it, subject, gradeLevel) }
            .distinctBy { it.taxonomy.name + ":" + it.code.lowercase(Locale.ROOT) }

    /**
     * Subject-strand catalogue for a learning area. Only top-level strands are
     * returned: a paper-exam subject maps to a learning area, not one sub-topic.
     */
    fun strandsForSubject(subject: String?, gradeLevel: String? = null): List<StrandRef> {
        val wanted = subjectKey(subject)
        if (wanted.isEmpty()) return emptyList()
        val grade = canonicalGrade(gradeLevel)
        return repository.findAllByOrderBySortOrderAsc()
            .filter { row ->
                row.level.equals("STRAND", ignoreCase = true) &&
                    row.parentId == null &&
                    subjectKey(row.subject) == wanted &&
                    (grade == null || row.gradeLevel.equals(grade, ignoreCase = true) || row.gradeLevel.equals("ALL", ignoreCase = true))
            }
            .distinctBy { it.code.lowercase(Locale.ROOT) }
            .map(::catalogueRef)
    }

    /**
     * Automatic mapping for a paper-exam subject. No core-competency fallback:
     * a missing subject catalogue is surfaced as unmapped rather than pretending
     * every subject assesses all seven competencies equally.
     */
    fun autoMapSubject(subject: String?, gradeLevel: String? = null): List<StrandRef> =
        strandsForSubject(subject, gradeLevel)

    fun label(ref: StrandRef?): String = ref?.name?.takeIf { it.isNotBlank() } ?: ref?.code.orEmpty()

    private fun catalogueRef(row: CbcStrandEntity) = StrandRef(
        code = row.code.trim(),
        name = row.name.trim().ifEmpty { row.code.trim() },
        subject = row.subject.trim().ifEmpty { null },
        gradeLevel = row.gradeLevel.trim().ifEmpty { "ALL" },
        taxonomy = StrandTaxonomy.SUBJECT_STRAND,
        subjectCode = row.subjectCode?.trim()?.takeIf { it.isNotEmpty() },
    )

    private fun canonicalGrade(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text.equals("ALL", ignoreCase = true)) return null
        val digits = text.filter { it.isDigit() }.take(2)
        return if (digits.isNotEmpty()) "Grade " + digits.toInt() else text
    }
}
