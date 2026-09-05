package app.pdfmaster.core.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.YearMonth

/**
 * Adding up dated periods is the one answer here that no sentence contains, so
 * these tests are mostly about the ways it could quietly be wrong: counting a
 * degree as a job, counting overlapping roles twice, or running an open-ended
 * period forward past today.
 */
class TenureTest {

    private val today = YearMonth.of(2026, 8)

    @Test
    fun `a closed period counts both of its end months`() {
        val periods = Tenure.periods("Software Engineer Intern Feb 2025 - Jul 2025", today)
        assertEquals(1, periods.size)
        assertEquals(6, Tenure.totalMonths(periods))
    }

    @Test
    fun `an open period is measured up to today and no further`() {
        val periods = Tenure.periods("Software Engineer Aug 2025 - Present", today)
        assertEquals(1, periods.size)
        assertTrue(periods.single().ongoing)
        assertEquals(13, Tenure.totalMonths(periods))
    }

    @Test
    fun `a bare year span is a course, not a job, and is not counted`() {
        val periods = Tenure.periods("Bachelor of Technology in Computer Science | 2022 - 2025", today)
        assertTrue("bare years must not be read as a role: $periods", periods.isEmpty())
    }

    @Test
    fun `two roles held at once are counted once, not twice`() {
        val periods = Tenure.periods(
            "Engineer Jan 2024 - Dec 2024. Consultant Mar 2024 - Jun 2024.",
            today,
        )
        assertEquals(2, periods.size)
        assertEquals("the inner period is already inside the outer one", 12, Tenure.totalMonths(periods))
    }

    @Test
    fun `a real gap between roles is not counted as service`() {
        val periods = Tenure.periods(
            "Engineer Jan 2020 - Jun 2020. Engineer Jan 2024 - Jun 2024.",
            today,
        )
        assertEquals(12, Tenure.totalMonths(periods))
    }

    @Test
    fun `consecutive roles run together rather than double-counting the join`() {
        val periods = Tenure.periods(
            "Intern Feb 2025 - Jul 2025. Engineer Aug 2025 - Jan 2026.",
            today,
        )
        assertEquals(12, Tenure.totalMonths(periods))
    }

    @Test
    fun `durations read the way a person would say them`() {
        assertEquals("6 months", Tenure.duration(6))
        assertEquals("1 year", Tenure.duration(12))
        assertEquals("1 year 7 months", Tenure.duration(19))
        assertEquals("2 years", Tenure.duration(24))
        assertEquals("0 months", Tenure.duration(0))
    }

    @Test
    fun `the answer shows its working so the page can be checked against it`() {
        val periods = Tenure.periods("Intern Feb 2025 - Jul 2025. Engineer Aug 2025 - Present.", today)
        val text = Tenure.describe(periods)

        assertTrue(text, text.contains("Feb 2025 – Jul 2025"))
        assertTrue(text, text.contains("Aug 2025 – present"))
        assertTrue(text, text.contains("2 dated periods"))
    }

    @Test
    fun `a period running backwards is discarded rather than counted negative`() {
        assertTrue(Tenure.periods("Jul 2025 - Feb 2025", today).isEmpty())
    }

    @Test
    fun `long month names and 'to' are understood as well as abbreviations`() {
        val periods = Tenure.periods("March 2024 to January 2025", today)
        assertEquals(1, periods.size)
        assertEquals(11, Tenure.totalMonths(periods))
    }
}
