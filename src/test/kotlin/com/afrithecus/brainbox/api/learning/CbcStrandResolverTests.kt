package com.afrithecus.brainbox.api.learning

import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.test.context.ActiveProfiles

/** Canonical strand identity across codes, names, core competencies and legacy labels. */
@SpringBootTest
@ActiveProfiles("test")
class CbcStrandResolverTests(
    @Autowired private val resolver: CbcStrandResolver,
) {

    @Test
    fun `subject codes and names resolve to one identity`() {
        val code = resolver.resolve("MAT-NUM")
        val name = resolver.resolve("Numbers", "Mathematics", "Grade 4")
        check(code != null && name != null)
        check(code!!.code == name!!.code)
        check(code.taxonomy == StrandTaxonomy.SUBJECT_STRAND)
        check(code.name == "Numbers")
    }

    @Test
    fun `core competencies and legacy homework labels resolve to the same core code`() {
        val byCode = resolver.resolve("CS2")
        val byName = resolver.resolve("Critical Thinking & Problem Solving")
        val byLegacy = resolver.resolve("Logical Sequencing")
        check(byCode?.code == "CS2")
        check(byName?.code == "CS2")
        check(byLegacy?.code == "CS2")
        check(byCode?.taxonomy == StrandTaxonomy.CORE_COMPETENCY)
    }

    @Test
    fun `subject aliases auto-map science and technology to integrated science strands`() {
        val strands = resolver.autoMapSubject("Science and Technology", "Grade 5")
        check(strands.isNotEmpty())
        check(strands.any { it.subject == "Integrated Science" })
        check(strands.all { it.taxonomy == StrandTaxonomy.SUBJECT_STRAND })
    }

    @Test
    fun `unknown values stay explicit instead of being dropped`() {
        val unknown = resolver.resolve("Teacher typo strand", "Mathematics", "Grade 8")
        check(unknown != null)
        check(unknown!!.taxonomy == StrandTaxonomy.UNKNOWN)
        check(unknown.code == "Teacher typo strand")
    }

    @Test
    fun `missing subject catalogue maps to no invented strand`() {
        check(resolver.autoMapSubject("General", "Grade 8").isEmpty())
    }
}
