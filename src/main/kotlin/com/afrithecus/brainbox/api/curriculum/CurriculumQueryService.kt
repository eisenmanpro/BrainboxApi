package com.afrithecus.brainbox.api.curriculum

import com.afrithecus.brainbox.api.cbcratings.repository.CbcStrandRepository
import com.afrithecus.brainbox.api.curriculum.web.CurriculumStrandPayload
import com.afrithecus.brainbox.api.curriculum.web.SubjectStrandsPayload
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.Locale

/**
 * Reads the canonical subject -> strand relation (V71).
 *
 * The old clients matched `cbc_strands.subject` to a subject *name* with alias
 * maps, so distinct subjects could merge and duplicate legacy rows appeared in
 * pickers. This service reads the stable `subject_code` and returns one row per
 * concept, preferring the requested grade over a legacy `ALL` row.
 *
 * Grade is a *preference*, never a filter: a teacher may author a Grade 1
 * reading lesson from a Grade 8 text, or a Grade 10 Mathematics paper from the
 * junior catalogue. The catalogue is small, so every active strand for the
 * subject is returned; rows that match the requested grade sort first, then the
 * all-grade rows, then the other grades. Callers that need a strict list can
 * filter the payload by `gradeLevel`.
 */
@Service
class CurriculumQueryService(
    private val subjects: SubjectCatalogService,
    private val strands: CbcStrandRepository,
) {

    @Transactional(readOnly = true)
    fun strandsFor(subjectRef: String, gradeLevel: String?): SubjectStrandsPayload? {
        val subject = subjects.resolve(subjectRef) ?: return null
        val wantedGrade = canonicalGrade(gradeLevel)
        val codes = subjectCodes(subject.code)
        val rows = strands.findAllByOrderBySortOrderAsc()
            .filter { it.isActive }
            .filter { row -> matchesSubject(row.subjectCode, row.subject, subject.name, codes) }

        // One row per concept name (per parent, for sub-strands). Prefer the exact
        // grade, then an all-grade row, then the first other grade by sort order.
        val byConcept = LinkedHashMap<String, com.afrithecus.brainbox.api.cbcratings.entity.CbcStrandEntity>()
        rows.forEach { row ->
            val key = row.level.uppercase(Locale.ROOT) + ":" + normalize(row.name) +
                ":" + (row.parentId?.toString() ?: "")
            val current = byConcept[key]
            if (current == null || preference(row.gradeLevel, wantedGrade) < preference(current.gradeLevel, wantedGrade)) {
                byConcept[key] = row
            }
        }
        val codeById = rows.associate { it.id to it.code }
        val payload = byConcept.values
            .sortedWith(
                compareBy(
                    { if (it.level.equals("STRAND", true)) 0 else 1 },
                    { preference(it.gradeLevel, wantedGrade) },
                    { it.sortOrder },
                    { it.name },
                )
            )
            .map {
                CurriculumStrandPayload(
                    code = it.code,
                    name = it.name,
                    descriptor = it.descriptor,
                    gradeLevel = it.gradeLevel,
                    level = it.level,
                    parentCode = it.parentId?.let(codeById::get),
                    subject = it.subject,
                    subjectCode = it.subjectCode,
                )
            }
        return SubjectStrandsPayload(
            subject = subject,
            gradeLevel = wantedGrade,
            strands = payload,
        )
    }

    /** Every active strand, for cross-subject pickers (gradebook, projects). */
    @Transactional(readOnly = true)
    fun allStrands(gradeLevel: String?): List<CurriculumStrandPayload> {
        val wantedGrade = canonicalGrade(gradeLevel)
        val rows = strands.findAllByOrderBySortOrderAsc().filter { it.isActive }
        val byConcept = LinkedHashMap<String, com.afrithecus.brainbox.api.cbcratings.entity.CbcStrandEntity>()
        rows.forEach { row ->
            val key = (row.subjectCode ?: normalize(row.subject)) + ":" +
                row.level.uppercase(Locale.ROOT) + ":" + normalize(row.name) + ":" +
                (row.parentId?.toString() ?: "")
            val current = byConcept[key]
            if (current == null || preference(row.gradeLevel, wantedGrade) < preference(current.gradeLevel, wantedGrade)) {
                byConcept[key] = row
            }
        }
        val codeById = rows.associate { it.id to it.code }
        return byConcept.values
            .sortedWith(
                compareBy(
                    { it.subject },
                    { if (it.level.equals("STRAND", true)) 0 else 1 },
                    { preference(it.gradeLevel, wantedGrade) },
                    { it.sortOrder },
                    { it.name },
                )
            )
            .map {
                CurriculumStrandPayload(
                    code = it.code,
                    name = it.name,
                    descriptor = it.descriptor,
                    gradeLevel = it.gradeLevel,
                    level = it.level,
                    parentCode = it.parentId?.let(codeById::get),
                    subject = it.subject,
                    subjectCode = it.subjectCode,
                )
            }
    }

    private fun subjectCodes(code: String): Set<String> = when (code.uppercase(Locale.ROOT)) {
        // Science and Technology (Grades 4-6) shares the Integrated Science
        // catalogue. INTS is the catalogue code; INT is kept for older rows.
        "SCI" -> setOf("SCI", "INTS", "INT")
        // Creative Arts (Grades 1-6) shares Creative Arts and Sports.
        "CAT" -> setOf("CAT", "CAS")
        else -> setOf(code.uppercase(Locale.ROOT))
    }

    private fun matchesSubject(subjectCode: String?, subjectName: String, canonicalName: String, codes: Set<String>): Boolean {
        val code = subjectCode?.trim()?.uppercase(Locale.ROOT)
        if (code != null) return code in codes
        return subjectName.equals(canonicalName, ignoreCase = true)
    }

    /** Lower is better: exact grade, then all grades, then another grade. */
    private fun preference(rowGrade: String, wantedGrade: String?): Int = when {
        wantedGrade == null -> if (rowGrade.equals("ALL", ignoreCase = true)) 0 else 1
        rowGrade.equals(wantedGrade, ignoreCase = true) -> 0
        rowGrade.equals("ALL", ignoreCase = true) -> 1
        else -> 2
    }

    private fun canonicalGrade(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty() || text.equals("ALL", ignoreCase = true)) return null
        val digits = text.filter { it.isDigit() }.take(2)
        return if (digits.isNotEmpty()) "Grade " + digits.toInt() else text
    }

    private fun normalize(raw: String): String = raw.trim().lowercase(Locale.ROOT)
        .replace('&', ' ')
        .replace(Regex("[^a-z0-9]+"), " ")
        .trim()
}
