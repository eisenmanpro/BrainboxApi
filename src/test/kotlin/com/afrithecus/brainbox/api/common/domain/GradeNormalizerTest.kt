package com.afrithecus.brainbox.api.common.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class GradeNormalizerTest {

    @Test
    fun `form and grade spellings follow the official cohort map`() {
        assertEquals(11, GradeNormalizer.canonicalKey("Form 3"))
        assertEquals(11, GradeNormalizer.canonicalKey("FORM_THREE"))
        assertEquals(11, GradeNormalizer.canonicalKey("Form III"))
        assertEquals(8, GradeNormalizer.canonicalKey("Grade 08"))
        assertEquals(8, GradeNormalizer.canonicalKey("Standard 8"))
        assertEquals(9, GradeNormalizer.canonicalKey("Form 1"))
        assertEquals(10, GradeNormalizer.canonicalKey("Form 2"))
        assertEquals(12, GradeNormalizer.canonicalKey("Form 4"))
        assertEquals(12, GradeNormalizer.canonicalKey("Grade 12"))

        assertTrue(GradeNormalizer.sameGrade("Form 3", "Grade 11"))
        assertTrue(GradeNormalizer.sameGrade("Form 1", "Grade 9"))
        assertTrue(GradeNormalizer.sameGrade("Standard 8", "Grade 8"))
        assertTrue(GradeNormalizer.sameGrade("grade-07", "GRADE 7"))
    }

    @Test
    fun `form three is not grade eight`() {
        assertFalse(GradeNormalizer.sameGrade("Form 3", "Grade 08"))
        assertFalse(GradeNormalizer.sameGrade("Form 3", "Grade 3"))
    }

    @Test
    fun `different grades stay different`() {
        assertFalse(GradeNormalizer.sameGrade("Form 2", "Form 3"))
        assertFalse(GradeNormalizer.sameGrade("Grade 7", "Grade 9"))
    }

    @Test
    fun `pre-primary and unparseable inputs are handled`() {
        assertEquals("PP1", GradeCatalog.key("PP1"))
        assertEquals("PP1", GradeCatalog.key("Pre-Primary 1"))
        assertEquals("PP2", GradeCatalog.key("Pre-Unit"))
        assertNull(GradeNormalizer.canonicalKey("PP1"))
        assertNull(GradeNormalizer.canonicalKey(null))
        assertNull(GradeNormalizer.canonicalKey(""))
        assertNull(GradeNormalizer.canonicalKey("College"))
    }

    @Test
    fun `bare numbers are ambiguous but still readable`() {
        val bare = GradeCatalog.resolve("3")
        assertEquals("Y3", bare?.key)
        assertTrue(bare?.ambiguous == true)
        assertFalse(GradeCatalog.sameGrade("3", "Form 3"))
    }

    @Test
    fun `labels keep the school's spelling`() {
        assertEquals("Form 3", GradeCatalog.label("Form III"))
        assertEquals("Grade 7", GradeCatalog.label("grade-07"))
        assertEquals("Standard 8", GradeCatalog.label("STD 8"))
    }
}
