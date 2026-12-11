package com.afrithecus.brainbox.api.curriculum.web

/** One strand or sub-strand in the canonical subject catalogue. */
data class CurriculumStrandPayload(
    val code: String,
    val name: String,
    val descriptor: String,
    val gradeLevel: String,
    val level: String,
    val parentCode: String? = null,
    /** Display name of the owning subject, so a cross-subject picker can group. */
    val subject: String? = null,
    /** Stable subject code (MAT, INT, PHY, ...); null only on pre-V71 rows. */
    val subjectCode: String? = null,
)

/** The catalogue view a subject/grade picker needs. */
data class SubjectStrandsPayload(
    val subject: SubjectPayload,
    val gradeLevel: String? = null,
    val strands: List<CurriculumStrandPayload> = emptyList(),
)
