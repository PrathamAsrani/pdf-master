package app.pdfmaster.core.ai

import java.time.YearMonth

/**
 * Adds up the dated periods printed on a page.
 *
 * "How many years of experience" is the one question in this package whose
 * answer appears nowhere in the document. It cannot be quoted, because no
 * sentence states it; it can only be worked out from the periods the page does
 * print. That makes it arithmetic over the document rather than knowledge from
 * outside it, which is why it is allowed here at all.
 *
 * Two rules keep it honest. Only month-qualified periods count — a bare
 * "2022 – 2025" is far more often a course than a job, and counting it would
 * quietly inflate every answer. And overlapping periods are counted once, so
 * two roles held in the same months do not become twice the experience.
 */
internal object Tenure {

    /** One dated period lifted off the page. [ongoing] means it ran to "Present". */
    data class Period(val from: YearMonth, val to: YearMonth, val ongoing: Boolean) {
        fun label(): String =
            format(from) + " – " + if (ongoing) "present" else format(to)
    }

    /**
     * Every month-qualified period in [text], clamped so an open-ended one ends
     * at [today] rather than running forward forever.
     */
    fun periods(text: String, today: YearMonth): List<Period> =
        RANGE.findAll(text).mapNotNull { match ->
            val from = yearMonth(match.groupValues[1], match.groupValues[2]) ?: return@mapNotNull null
            val ongoing = match.groupValues[5].isNotEmpty()
            val to = if (ongoing) {
                today
            } else {
                yearMonth(match.groupValues[3], match.groupValues[4]) ?: return@mapNotNull null
            }
            if (to < from) null else Period(from, to, ongoing)
        }.toList()

    /**
     * Total months the [periods] cover between them, counting both end months
     * and any overlap only once.
     */
    fun totalMonths(periods: List<Period>): Int {
        if (periods.isEmpty()) return 0
        val sorted = periods.sortedBy { it.from }
        var total = 0
        var start = sorted.first().from
        var end = sorted.first().to

        sorted.drop(1).forEach { period ->
            // A period starting the month after the last one ends is continuous
            // service, not two separate spans with a gap between them.
            if (period.from <= end.plusMonths(1)) {
                if (period.to > end) end = period.to
            } else {
                total += months(start, end)
                start = period.from
                end = period.to
            }
        }
        return total + months(start, end)
    }

    /** The answer, with its working, so a reader can check it against the page. */
    fun describe(periods: List<Period>): String {
        val spans = periods.sortedBy { it.from }.joinToString(", ") { it.label() }
        val counted = if (periods.size == 1) "1 dated period" else "${periods.size} dated periods"
        return "About ${duration(totalMonths(periods))}, added up from $counted on the page " +
            "($spans). Each end month is counted, and overlapping periods only once."
    }

    /** "1 year 7 months", "6 months", "2 years". */
    fun duration(totalMonths: Int): String {
        val years = totalMonths / 12
        val months = totalMonths % 12
        val parts = buildList {
            if (years > 0) add("$years " + if (years == 1) "year" else "years")
            if (months > 0 || years == 0) add("$months " + if (months == 1) "month" else "months")
        }
        return parts.joinToString(" ")
    }

    private fun months(from: YearMonth, to: YearMonth): Int =
        (to.year * 12 + to.monthValue) - (from.year * 12 + from.monthValue) + 1

    private fun yearMonth(month: String, year: String): YearMonth? {
        val index = MONTHS.indexOf(month.lowercase().take(3))
        if (index < 0) return null
        val parsed = year.toIntOrNull() ?: return null
        return YearMonth.of(parsed, index + 1)
    }

    private fun format(value: YearMonth): String =
        MONTHS[value.monthValue - 1].replaceFirstChar { it.uppercase() } + " " + value.year

    private val MONTHS =
        listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    /**
     * "Aug 2025 – Present", "Feb 2025 - Jul 2025", "March 2024 to Jan 2025".
     * A month is required at the start: that is what separates a role from a
     * degree, which is nearly always written as bare years.
     */
    private val RANGE = Regex(
        "\\b(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\\.?\\s+(\\d{4})" +
            "\\s*(?:–|—|-|to|till|until)\\s*" +
            "(?:(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\\.?\\s+(\\d{4})" +
            "|(present|current|now|date|today|ongoing))",
        RegexOption.IGNORE_CASE,
    )
}
