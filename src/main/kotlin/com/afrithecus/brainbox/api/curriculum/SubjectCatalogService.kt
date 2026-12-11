package com.afrithecus.brainbox.api.curriculum

import com.afrithecus.brainbox.api.curriculum.repository.SubjectRepository
import com.afrithecus.brainbox.api.curriculum.web.SubjectPayload
import com.afrithecus.brainbox.api.exams.QuestionCodec
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Reads the BrainBox-managed subject catalogue for the client drop-downs (N3). */
@Service
class SubjectCatalogService(
    private val repository: SubjectRepository,
    private val codec: QuestionCodec,
) {

    @Transactional(readOnly = true)
    fun all(): List<SubjectPayload> = repository.findAllByIsActiveTrueOrderBySortOrderAscNameAsc().map { row ->
        SubjectPayload(
            id = row.id.toString(),
            code = row.code,
            name = row.name,
            abbreviation = row.abbreviation,
            gradeBands = codec.parseList(row.gradeBands).orEmpty(),
        )
    }

    /** The catalogue name for [raw], case-insensitively, or null when unrecognised. */
    @Transactional(readOnly = true)
    fun canonicalName(raw: String): String? =
        repository.findByNameIgnoreCase(raw.trim())?.takeIf { it.isActive }?.name

    /**
     * Resolve a stored subject value (code or display name) to the catalogue.
     * Case-insensitive and whitespace-tolerant so old rows keep resolving.
     */
    @Transactional(readOnly = true)
    fun resolve(raw: String?): SubjectPayload? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        val row = repository.findByCodeIgnoreCase(value)
            ?: repository.findByNameIgnoreCase(value)
            ?: return null
        if (!row.isActive) return null
        return SubjectPayload(
            id = row.id.toString(),
            code = row.code,
            name = row.name,
            abbreviation = row.abbreviation,
            gradeBands = codec.parseList(row.gradeBands).orEmpty(),
        )
    }
}
