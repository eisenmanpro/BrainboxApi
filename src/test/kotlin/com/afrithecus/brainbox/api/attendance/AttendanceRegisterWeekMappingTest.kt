package com.afrithecus.brainbox.api.attendance

import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.YearMonth

/**
 * The printed register uses school-template week blocks, not ISO calendar weeks:
 * Week 1 is days 1-7 of the month, Week 2 is 8-14, Week 3 is 15-21,
 * Week 4 is 22-28 and Week 5 is 29-31. Each cell resolves the date inside that
 * block that falls on the requested Monday-Friday column; a block with no such
 * date is blank.
 */
class AttendanceRegisterWeekMappingTest {

    private val service = AttendancePdfService()
    private val method = AttendancePdfService::class.java.getDeclaredMethod(
        "dateForCell",
        YearMonth::class.java,
        Int::class.javaPrimitiveType,
        Int::class.javaPrimitiveType,
    ).apply { isAccessible = true }

    private fun cell(month: YearMonth, week: Int, dayIndex: Int): LocalDate? =
        method.invoke(service, month, week, dayIndex) as LocalDate?

    @Test
    fun `week one is the first seven days of the month`() {
        val january = YearMonth.of(2026, 1) // 1 Jan 2026 is a Thursday.
        check(cell(january, 1, 0) == LocalDate.of(2026, 1, 5)) // Monday in 1-7
        check(cell(january, 1, 1) == LocalDate.of(2026, 1, 6)) // Tuesday
        check(cell(january, 1, 2) == LocalDate.of(2026, 1, 7)) // Wednesday
        check(cell(january, 1, 3) == LocalDate.of(2026, 1, 1)) // Thursday
        check(cell(january, 1, 4) == LocalDate.of(2026, 1, 2)) // Friday
    }

    @Test
    fun `later weeks start on day 8, 15, 22 and 29`() {
        val january = YearMonth.of(2026, 1)
        check(cell(january, 2, 0) == LocalDate.of(2026, 1, 12))
        check(cell(january, 3, 0) == LocalDate.of(2026, 1, 19))
        check(cell(january, 4, 0) == LocalDate.of(2026, 1, 26))
        check(cell(january, 5, 3) == LocalDate.of(2026, 1, 29))
        check(cell(january, 5, 4) == LocalDate.of(2026, 1, 30))
    }

    @Test
    fun `a february with no day 29 leaves week five blank`() {
        val february = YearMonth.of(2026, 2)
        check(cell(february, 1, 0) == LocalDate.of(2026, 2, 2))
        check(cell(february, 4, 0) == LocalDate.of(2026, 2, 23))
        check(cell(february, 5, 0) == null)
        check(cell(february, 5, 4) == null)
    }
}
