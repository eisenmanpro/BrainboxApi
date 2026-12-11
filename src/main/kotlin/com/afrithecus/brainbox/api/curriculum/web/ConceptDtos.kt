package com.afrithecus.brainbox.api.curriculum.web

/** One teachable concept a generation form can offer instead of free text. */
data class ConceptPayload(
    val code: String,
    val name: String,
    val subject: String,
    val description: String? = null,
)
