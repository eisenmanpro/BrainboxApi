package com.afrithecus.brainbox.api.content

import com.afrithecus.brainbox.api.content.ai.GenerationRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class GeneratedMaterialNamingTests {

    private fun request(key: String) = GenerationRequest(
        generationKey = key,
        taskType = "PRACTICE_PAPER",
        subject = "Mathematics",
        gradeLevel = "Grade 4",
        language = "en",
        standardVersion = "v1",
    )

    @Test
    fun titleCombinesGradeSubjectTaskAndCode() {
        val title = GeneratedMaterialNaming.title(request("ke:user:title:1"))
        assertTrue(title.startsWith("Grade 4 Mathematics Practice Paper · WAL-MAT-"), title)
    }

    @Test
    fun codeIsStableForTheSameGenerationKeyAndDiffersAcrossKeys() {
        val first = GeneratedMaterialNaming.code(request("ke:user:title:1"))
        val again = GeneratedMaterialNaming.code(request("ke:user:title:1"))
        val other = GeneratedMaterialNaming.code(request("ke:user:title:2"))
        assertEquals(first, again)
        assertNotEquals(first, other)
        assertTrue(first.matches(Regex("WAL-MAT-[0-9A-Z]{6}")), first)
    }
}
