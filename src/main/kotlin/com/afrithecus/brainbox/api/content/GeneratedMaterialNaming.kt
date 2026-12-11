package com.afrithecus.brainbox.api.content

import com.afrithecus.brainbox.api.content.ai.GenerationRequest
import java.util.Locale

/**
 * Teacher-facing generated material names.
 *
 * The title is built from the fields the teacher actually chose (grade, subject,
 * task type) plus a short, stable material code. The code comes from the
 * deterministic generation key, so regenerating or retrying the same request
 * keeps the same name while two separate requests never collide.
 */
object GeneratedMaterialNaming {

    fun title(request: GenerationRequest): String {
        val grade = request.gradeLevel.trim()
        val subject = request.subject.trim()
        val task = displayTask(request.taskTypeLabel, request.taskType)
        val base = listOf(grade, subject, task).filter { it.isNotBlank() }.joinToString(" ")
        return "$base · ${code(request)}"
    }

    fun code(request: GenerationRequest): String {
        val subjectToken = request.subject
            .filter { it.isLetterOrDigit() }
            .uppercase(Locale.ROOT)
            .take(3)
            .ifEmpty { "GEN" }
        val hash = request.generationKey.hashCode().toUInt().toString(36)
            .uppercase(Locale.ROOT)
            .padStart(6, '0')
            .takeLast(6)
        return "WAL-$subjectToken-$hash"
    }

    private fun displayTask(label: String?, taskType: String): String =
        (label?.takeIf { it.isNotBlank() } ?: taskType)
            .trim()
            .replace('_', ' ')
            .lowercase(Locale.ROOT)
            .split(' ')
            .filter { it.isNotBlank() }
            .joinToString(" ") { word ->
                word.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
            }
}
