package com.afrithecus.brainbox.api.content.ai

import kotlin.test.Test
import kotlin.test.assertTrue

class GenerationPromptsTests {

    @Test
    fun appendsThePersonaAfterTheBaseSchema() {
        val base = GenerationPrompts.systemPrompt(null)
        assertTrue(base.contains("\"correctAnswer\""), base.take(80))
        val withPersona = GenerationPrompts.systemPrompt("You are a test persona.")
        assertTrue(withPersona.startsWith(base))
        assertTrue(withPersona.endsWith("You are a test persona."))
        // A blank persona never adds whitespace noise.
        assertTrue(GenerationPrompts.systemPrompt("  ") == base)
    }

    @Test
    fun sendsEveryTeacherSelectionAndPrioritisesTheirNotes() {
        val prompt = GenerationPrompts.generationUserPrompt(
            GenerationRequest(
                generationKey = "ke:cbc:grade4:mat:strand:notes",
                taskType = "QUIZ",
                subject = "Mathematics",
                gradeLevel = "Grade 4",
                language = "en",
                standardVersion = "v1",
                cbcStrand = "Numbers",
                difficulty = 4,
                notes = "Use market examples and exactly ten questions.",
            )
        )
        listOf("QUIZ", "Mathematics", "Grade 4", "Numbers", "Difficulty (1-5): 4").forEach {
            assertTrue(prompt.contains(it), "prompt missing $it:\n$prompt")
        }
        val notesIndex = prompt.indexOf("TEACHER NOTES (highest priority")
        val returnIndex = prompt.indexOf("Return only the JSON object")
        assertTrue(notesIndex >= 0, prompt)
        assertTrue(notesIndex < returnIndex, "notes must be the final instruction before the schema reminder")
        assertTrue(prompt.contains("Use market examples and exactly ten questions."))
    }

    @Test
    fun sendsTheCurrentVersionWhenReviewerRegenerationAsksForCorrection() {
        val prompt = GenerationPrompts.generationUserPrompt(
            GenerationRequest(
                generationKey = "ke:cbc:grade4:mat:revision",
                taskType = "NOTES",
                subject = "Mathematics",
                gradeLevel = "Grade 4",
                language = "en",
                standardVersion = "v1",
                notes = "Reviewer requested regeneration. Reason: definitions are vague.",
                revisionContext = "Title: Place value\nBody: A place value is a digit.",
            )
        )
        assertTrue(prompt.contains("CURRENT VERSION TO CORRECT"), prompt)
        assertTrue(prompt.contains("A place value is a digit."), prompt)
        assertTrue(
            prompt.indexOf("CURRENT VERSION TO CORRECT") < prompt.indexOf("TEACHER NOTES (highest priority"),
            "the correction snapshot must precede the reviewer notes",
        )
    }
}
