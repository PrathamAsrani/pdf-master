package app.pdfmaster.core.office

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * Excel number formats: what turns 1234.5 into "₹1,234.50", 0.125 into "12.5%"
 * and 46217 into "14-Jul-26".
 *
 * Modelled on SheetJS SSF, the formatter behind most spreadsheet viewers on the
 * web, and on ECMA-376 §18.8.31. A value is never shown raw when the sheet says
 * how to show it: a viewer that prints 46217 where Excel prints a date, or
 * 0.125 where it prints 12.5%, has shown a different spreadsheet.
 *
 * Supported: up to four sections (positive; negative; zero; text) and
 * conditions (`[>100]`); colours by name and `[ColorN]`; `0 # ?` placeholders,
 * thousands separators and trailing-comma scaling; percent; scientific and
 * engineering notation; fractions, fixed or best-fit; quoted and escaped
 * literals, `_` padding, `*` fill (dropped — a grid cell has no width to fill);
 * `@`; `[$₹-4009]` currency; dates and times with month/minute told apart,
 * AM/PM, fractional seconds and elapsed `[h]`; and General, Excel's eleven
 * characters. Pure Kotlin, so every rule is tested on the JVM.
 */
object NumberFormat {

    /** A formatted value, and the colour its format asked for (0xRRGGBB), if any. */
    data class Result(val text: String, val color: Int? = null)

    /**
     * Excel's built-in formats, which a file names by id and never writes out.
     * 14 and 22 are "the system's short date"; this app reads them day first,
     * as most of the world and all of India write a date.
     */
    fun builtIn(id: Int): String? = BUILT_IN[id]

    /** Whether [code] shows a number as a date or a time. */
    fun isDate(code: String): Boolean =
        splitSections(code).firstOrNull()?.let { parse(it).isDate } ?: false

    fun format(value: Double, code: String?, date1904: Boolean = false): Result {
        if (value.isNaN() || value.isInfinite()) return Result("#NUM!")
        val trimmed = code?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.equals("General", ignoreCase = true)) return Result(general(value))

        val sections = splitSections(trimmed).map(::parse)
        val (section, signInFormat) = choose(sections, value)
        val shown = if (signInFormat) abs(value) else value
        val text = if (section.isDate) {
            formatDate(section, value, date1904)
        } else {
            formatNumber(section, shown)
        }
        return Result(text, section.color)
    }

    /** Text in a cell whose format has a text section (`@`), or the text as-is. */
    fun formatText(text: String, code: String?): Result {
        val sections = splitSections(code?.trim().orEmpty()).map(::parse)
        val section = sections.getOrNull(3) ?: sections.firstOrNull { s -> s.tokens.any { it is Token.At } }
            ?: return Result(text)
        val out = StringBuilder()
        for (token in section.tokens) {
            when (token) {
                is Token.Lit -> out.append(token.text)
                Token.At -> out.append(text)
                else -> Unit
            }
        }
        return Result(out.toString(), section.color)
    }

    // ---- General --------------------------------------------------------

    /**
     * Excel's General: the number in at most eleven characters. Integers under
     * 10^11 in full; very large or very small numbers in scientific notation
     * with five decimals; everything else rounded to fit, trailing zeros gone.
     */
    fun general(value: Double): String {
        if (value == 0.0) return "0"
        val magnitude = abs(value)
        val sign = if (value < 0) "-" else ""
        if (magnitude == floor(magnitude) && magnitude < 1e11) return sign + magnitude.toLong().toString()
        val exponent = floor(log10(magnitude)).toInt()
        if (exponent >= 11 || exponent <= -10) {
            var mantissa = decimal(magnitude / 10.0.pow(exponent)).setScale(5, RoundingMode.HALF_UP)
            var e = exponent
            if (mantissa >= BigDecimal.TEN) {
                mantissa = mantissa.divide(BigDecimal.TEN).setScale(5, RoundingMode.HALF_UP)
                e++
            }
            val m = mantissa.stripTrailingZeros().toPlainString()
            val es = if (e < 0) "-" else "+"
            return "$sign${m}E$es${abs(e).toString().padStart(2, '0')}"
        }
        val integerDigits = if (exponent < 0) 1 else exponent + 1
        val decimals = (10 - integerDigits).coerceAtLeast(0)
        val rounded = decimal(magnitude).setScale(decimals, RoundingMode.HALF_UP).stripTrailingZeros()
        return sign + rounded.toPlainString()
    }

    /**
     * The value as the decimal a person typed, not its binary expansion:
     * 1.005 is stored as 1.00499999…, and Excel — which works to fifteen
     * significant digits — still shows it as 1.01 at two places.
     */
    private fun decimal(v: Double): BigDecimal = BigDecimal(v).round(java.math.MathContext(15))

    // ---- Parsing --------------------------------------------------------

    private sealed interface Token {
        data class Lit(val text: String) : Token
        data class Ph(val kind: Char) : Token
        data object Dot : Token
        data object Comma : Token
        data object Percent : Token
        data class Exp(val alwaysSign: Boolean) : Token
        data object Slash : Token
        data object At : Token
        data object General : Token
        data class DatePart(val letter: Char, val count: Int) : Token
        data class AmPm(val short: Boolean) : Token
        data class Elapsed(val letter: Char, val count: Int) : Token
    }

    private data class Condition(val op: String, val operand: Double) {
        fun matches(v: Double) = when (op) {
            "=" -> v == operand
            ">" -> v > operand
            "<" -> v < operand
            ">=" -> v >= operand
            "<=" -> v <= operand
            "<>" -> v != operand
            else -> false
        }
    }

    private class Section(val tokens: List<Token>, val color: Int?, val condition: Condition?) {
        val isDate = tokens.any { it is Token.DatePart || it is Token.AmPm || it is Token.Elapsed }
        val isTextOnly = tokens.any { it is Token.At } && tokens.none { it is Token.Ph || it is Token.General }
    }

    /** Splits on semicolons that are not quoted, escaped or bracketed. */
    private fun splitSections(code: String): List<String> {
        val out = mutableListOf<String>()
        val current = StringBuilder()
        var quoted = false
        var bracket = false
        var i = 0
        while (i < code.length) {
            val c = code[i]
            when {
                c == '\\' && !quoted && i + 1 < code.length -> { current.append(c).append(code[i + 1]); i++ }
                c == '"' -> { quoted = !quoted; current.append(c) }
                c == '[' && !quoted -> { bracket = true; current.append(c) }
                c == ']' && !quoted -> { bracket = false; current.append(c) }
                c == ';' && !quoted && !bracket -> { out += current.toString(); current.clear() }
                else -> current.append(c)
            }
            i++
        }
        out += current.toString()
        return out
    }

    private fun parse(section: String): Section {
        val tokens = mutableListOf<Token>()
        var color: Int? = null
        var condition: Condition? = null
        var i = 0
        val s = section
        while (i < s.length) {
            val c = s[i]
            when {
                c == '"' -> {
                    val end = s.indexOf('"', i + 1).let { if (it < 0) s.length else it }
                    tokens += Token.Lit(s.substring(i + 1, end))
                    i = end
                }
                c == '\\' -> { if (i + 1 < s.length) tokens += Token.Lit(s[i + 1].toString()); i++ }
                c == '_' -> { tokens += Token.Lit(" "); i++ }
                c == '*' -> i++
                c == '[' -> {
                    val end = s.indexOf(']', i).let { if (it < 0) s.length else it }
                    val inner = s.substring(i + 1, end)
                    val elapsed = Regex("(?i)^(h+|m+|s+)$").find(inner)
                    when {
                        elapsed != null -> tokens += Token.Elapsed(inner[0].lowercaseChar(), inner.length)
                        inner.startsWith("$") -> {
                            val symbol = inner.drop(1).substringBefore('-')
                            if (symbol.isNotEmpty()) tokens += Token.Lit(symbol)
                        }
                        inner.isNotEmpty() && inner[0] in "<>=" -> condition = parseCondition(inner) ?: condition
                        else -> colorOf(inner)?.let { color = it }
                    }
                    i = end
                }
                c == '0' || c == '#' || c == '?' -> tokens += Token.Ph(c)
                c == '.' -> tokens += Token.Dot
                c == ',' -> tokens += Token.Comma
                c == '%' -> tokens += Token.Percent
                c == '@' -> tokens += Token.At
                (c == 'E' || c == 'e') && i + 1 < s.length && (s[i + 1] == '+' || s[i + 1] == '-') -> {
                    tokens += Token.Exp(s[i + 1] == '+'); i++
                }
                c == '/' -> tokens += Token.Slash
                s.regionMatches(i, "General", 0, 7, ignoreCase = true) -> { tokens += Token.General; i += 6 }
                s.regionMatches(i, "AM/PM", 0, 5, ignoreCase = true) -> { tokens += Token.AmPm(false); i += 4 }
                s.regionMatches(i, "A/P", 0, 3, ignoreCase = true) -> { tokens += Token.AmPm(true); i += 2 }
                c.lowercaseChar() in "ymdhs" -> {
                    val letter = c.lowercaseChar()
                    var count = 1
                    while (i + count < s.length && s[i + count].lowercaseChar() == letter) count++
                    tokens += Token.DatePart(letter, count)
                    i += count - 1
                }
                else -> tokens += Token.Lit(c.toString())
            }
            i++
        }
        return Section(tokens, color, condition)
    }

    private fun parseCondition(inner: String): Condition? {
        val match = Regex("^(<=|>=|<>|<|>|=)\\s*(-?[0-9.]+)$").find(inner.trim()) ?: return null
        return Condition(match.groupValues[1], match.groupValues[2].toDoubleOrNull() ?: return null)
    }

    /**
     * Which section shows [value], and whether its minus sign is the format's
     * to write. Without conditions: one section serves all (minus added
     * here), two split at zero, three give zero its own. With conditions the
     * first that matches wins, and the sign stays the number's.
     */
    private fun choose(all: List<Section>, value: Double): Pair<Section, Boolean> {
        val numeric = all.filterIndexed { index, section -> index < 3 && !(index > 0 && section.isTextOnly) }
            .ifEmpty { all }
        if (numeric.any { it.condition != null }) {
            numeric.firstOrNull { it.condition?.matches(value) == true }?.let { return it to false }
            val fallback = numeric.firstOrNull { it.condition == null } ?: numeric.last()
            return fallback to false
        }
        return when {
            numeric.size >= 3 && value == 0.0 -> numeric[2] to true
            numeric.size >= 2 && value < 0 -> numeric[1] to true
            else -> numeric[0] to false
        }
    }

    // ---- Numbers --------------------------------------------------------

    private fun formatNumber(section: Section, value: Double): String {
        val tokens = section.tokens
        val negative = value < 0
        var v = abs(value)
        repeat(tokens.count { it == Token.Percent }) { v *= 100 }

        val body = when {
            tokens.any { it is Token.Exp } -> scientific(tokens, v)
            isFraction(tokens) -> fraction(tokens, v)
            else -> fixed(tokens, v)
        }
        // A single-section format has no minus of its own, so Excel adds one —
        // even to a value that rounds to zero, which is why it shows "-0".
        return if (negative) "-$body" else body
    }

    private fun fixed(tokens: List<Token>, v0: Double): String {
        val dot = tokens.indexOfFirst { it == Token.Dot }
        val intEnd = if (dot < 0) tokens.size else dot
        val intPh = (0 until intEnd).filter { tokens[it] is Token.Ph }
        val fracPh = if (dot < 0) emptyList() else (dot + 1 until tokens.size).filter { tokens[it] is Token.Ph }
        if (intPh.isEmpty() && fracPh.isEmpty() && tokens.none { it == Token.General }) {
            return literalsOnly(tokens, v0)
        }

        // A comma between placeholders groups thousands; commas after the last
        // integer placeholder divide by a thousand each.
        // A comma after the last placeholder of the number — before or after
        // its decimals — scales; one between integer placeholders groups.
        val lastPh = (intPh + fracPh).maxOrNull() ?: -1
        val firstIntPh = intPh.firstOrNull() ?: Int.MAX_VALUE
        val lastIntPh = intPh.lastOrNull() ?: -1
        var scale = 0
        var grouping = false
        tokens.forEachIndexed { i, token ->
            if (token != Token.Comma) return@forEachIndexed
            when {
                i > lastPh || (i > lastIntPh && i < intEnd && lastIntPh >= 0) -> scale++
                i in (firstIntPh + 1) until lastIntPh -> grouping = true
            }
        }
        var v = v0
        repeat(scale) { v /= 1000 }

        val rounded = decimal(v).setScale(fracPh.size, RoundingMode.HALF_UP)
        val intDigits = rounded.toBigInteger().toString().let { if (it == "0") "" else it }
        val fracDigits = rounded.remainder(BigDecimal.ONE).movePointRight(fracPh.size).toBigInteger()
            .toString().padStart(fracPh.size, '0')

        val intOut = assignInteger(tokens, intPh, intDigits, grouping)
        val fracOut = assignFraction(tokens, fracPh, fracDigits)

        val out = StringBuilder()
        tokens.forEachIndexed { index, token ->
            when (token) {
                is Token.Lit -> out.append(token.text)
                is Token.Ph -> out.append(intOut[index] ?: fracOut[index].orEmpty())
                Token.Dot -> out.append('.')
                Token.Percent -> out.append('%')
                Token.General -> out.append(general(v))
                Token.Slash -> out.append('/')
                else -> Unit
            }
        }
        return out.toString()
    }

    /** Integer digits into their placeholders: extra digits go to the first, missing ones pad by kind. */
    private fun assignInteger(tokens: List<Token>, phs: List<Int>, digits: String, grouping: Boolean): Map<Int, String> {
        if (phs.isEmpty()) return emptyMap()
        val kinds = phs.map { (tokens[it] as Token.Ph).kind }
        val padded = StringBuilder()
        val missing = (kinds.size - digits.length).coerceAtLeast(0)
        for (k in 0 until missing) {
            padded.append(
                when (kinds[k]) {
                    '0' -> '0'
                    '?' -> ' '
                    else -> '\u0000'
                },
            )
        }
        padded.append(digits)
        val text = padded.toString().replace("\u0000", "")
        if (grouping) {
            val trimmed = text.trimStart()
            val lead = text.length - trimmed.length
            return mapOf(phs.first() to " ".repeat(lead) + group(trimmed)) + phs.drop(1).associateWith { "" }
        }
        val result = mutableMapOf<Int, String>()
        // Right-align: the last placeholders take one character each.
        val chars = padded.toString()
        val extra = (chars.length - kinds.size).coerceAtLeast(0)
        phs.forEachIndexed { k, index ->
            val piece = if (k == 0) chars.substring(0, extra + 1) else chars.substring(extra + k, extra + k + 1)
            result[index] = piece.replace("\u0000", "")
        }
        return result
    }

    /** Fraction digits left to right; trailing zeros vanish under `#` and become spaces under `?`. */
    private fun assignFraction(tokens: List<Token>, phs: List<Int>, digits: String): Map<Int, String> {
        val out = mutableMapOf<Int, String>()
        var trimming = true
        for (k in phs.indices.reversed()) {
            val kind = (tokens[phs[k]] as Token.Ph).kind
            val d = digits[k]
            out[phs[k]] = if (trimming && d == '0' && kind != '0') {
                if (kind == '?') " " else ""
            } else {
                trimming = false
                d.toString()
            }
        }
        return out
    }

    private fun group(digits: String): String {
        val out = StringBuilder()
        digits.forEachIndexed { i, c ->
            if (i > 0 && (digits.length - i) % 3 == 0) out.append(',')
            out.append(c)
        }
        return out.toString()
    }

    private fun literalsOnly(tokens: List<Token>, v: Double): String = buildString {
        tokens.forEach {
            when (it) {
                is Token.Lit -> append(it.text)
                Token.Percent -> append('%')
                Token.Dot -> append('.')
                Token.Slash -> append('/')
                Token.General -> append(general(v))
                else -> Unit
            }
        }
    }

    /**
     * `0.00E+00` and engineering `##0.0E+0`: with more than one integer
     * placeholder led by `#`, the exponent is kept a multiple of their count.
     */
    private fun scientific(tokens: List<Token>, v: Double): String {
        val e = tokens.indexOfFirst { it is Token.Exp }
        val mantissa = tokens.subList(0, e)
        val exponentTokens = tokens.subList(e + 1, tokens.size)
        val alwaysSign = (tokens[e] as Token.Exp).alwaysSign
        val dot = mantissa.indexOfFirst { it == Token.Dot }
        val intPh = mantissa.subList(0, if (dot < 0) mantissa.size else dot).filterIsInstance<Token.Ph>()
        val intCount = intPh.size.coerceAtLeast(1)
        val fracCount = if (dot < 0) 0 else mantissa.subList(dot + 1, mantissa.size).count { it is Token.Ph }

        var exponent = 0
        var m = v
        if (v != 0.0) {
            val log = floor(log10(v)).toInt()
            exponent = if (intCount > 1 && intPh.first().kind == '#') {
                Math.floorDiv(log, intCount) * intCount
            } else {
                log - (intCount - 1)
            }
            m = v / 10.0.pow(exponent)
            // Rounding can carry the mantissa up a digit: 9.996 at two places is 10.00.
            val roundedM = decimal(m).setScale(fracCount, RoundingMode.HALF_UP).toDouble()
            if (roundedM >= 10.0.pow(intCount)) {
                exponent += if (intCount > 1 && intPh.first().kind == '#') intCount else 1
                m = v / 10.0.pow(exponent)
            }
        }
        val mantissaText = fixed(mantissa, m)
        val expDigits = exponentTokens.count { it is Token.Ph }.coerceAtLeast(1)
        val sign = when {
            exponent < 0 -> "-"
            alwaysSign -> "+"
            else -> ""
        }
        val trailing = exponentTokens.filterIsInstance<Token.Lit>().joinToString("") { it.text }
        return "${mantissaText}E$sign${abs(exponent).toString().padStart(expDigits, '0')}$trailing"
    }

    private fun isFraction(tokens: List<Token>): Boolean {
        val slash = tokens.indexOfFirst { it == Token.Slash }
        if (slash <= 0 || slash == tokens.lastIndex) return false
        return tokens[slash - 1] is Token.Ph &&
            (tokens[slash + 1] is Token.Ph || (tokens[slash + 1] as? Token.Lit)?.text?.firstOrNull()?.isDigit() == true)
    }

    /**
     * `# ?/?`: a whole part, then the closest fraction whose denominator has
     * at most as many digits as its placeholders — or exactly the fixed
     * denominator in `# ?/8`. Without a whole part it is improper: `?/?`.
     */
    private fun fraction(tokens: List<Token>, v: Double): String {
        val slash = tokens.indexOfFirst { it == Token.Slash }
        var numStart = slash
        while (numStart > 0 && tokens[numStart - 1] is Token.Ph) numStart--
        val numCount = slash - numStart
        val wholeTokens = tokens.subList(0, numStart)
        val hasWhole = wholeTokens.any { it is Token.Ph }

        var denEnd = slash + 1
        val fixedDen = StringBuilder()
        var denCount = 0
        while (denEnd < tokens.size) {
            val t = tokens[denEnd]
            if (t is Token.Ph) denCount++ else if (t is Token.Lit && t.text.all(Char::isDigit)) fixedDen.append(t.text) else break
            denEnd++
        }
        val after = tokens.subList(denEnd, tokens.size)

        val whole = if (hasWhole) floor(v).toLong() else 0L
        val rest = v - whole
        val (num, den) = if (fixedDen.isNotEmpty()) {
            val d = fixedDen.toString().toLong()
            (rest * d).roundToLong() to d
        } else {
            bestFraction(rest, (10.0.pow(denCount) - 1).toLong().coerceAtLeast(1))
        }
        var w = whole
        var n = num
        if (hasWhole && n == den && den > 0) { w += 1; n = 0 }

        val denWidth = maxOf(denCount, fixedDen.length)
        if (hasWhole && n == 0L && w == 0L) return "0"

        val out = StringBuilder()
        if (hasWhole) {
            // A zero whole part is left out when there is a fraction: " 1/2", not "0 1/2".
            val wholeText = if (w == 0L) "" else w.toString()
            val lastWhole = wholeTokens.indexOfLast { it is Token.Ph }
            wholeTokens.forEachIndexed { i, t ->
                when {
                    t is Token.Lit -> out.append(t.text)
                    i == lastWhole -> out.append(wholeText)
                }
            }
        }
        if (hasWhole && n == 0L) {
            // A whole number keeps the fraction's room as spaces, so a column lines up.
            out.append(" ".repeat(numCount + 1 + denWidth))
        } else {
            val numerator = if (hasWhole) n else n + whole * den
            out.append(numerator.toString().padStart(numCount, ' '))
            out.append('/')
            out.append(den.toString().padEnd(denWidth, ' '))
        }
        after.forEach { if (it is Token.Lit) out.append(it.text) }
        return out.toString()
    }

    /** The closest p/q with q ≤ [maxDen], by walking the Stern–Brocot tree's mediants. */
    private fun bestFraction(x: Double, maxDen: Long): Pair<Long, Long> {
        if (x <= 0) return 0L to 1L
        var lowN = 0L; var lowD = 1L
        var highN = 1L; var highD = 0L
        var bestN = 0L; var bestD = 1L
        var bestErr = x
        while (true) {
            val n = lowN + highN
            val d = lowD + highD
            if (d > maxDen) break
            val err = abs(x - n.toDouble() / d)
            if (err < bestErr) { bestErr = err; bestN = n; bestD = d }
            if (n.toDouble() / d < x) { lowN = n; lowD = d } else { highN = n; highD = d }
            if (err == 0.0) break
        }
        // The upper bound itself may be closer than any mediant tried.
        if (highD in 1..maxDen && abs(x - highN.toDouble() / highD) < bestErr) return highN to highD
        return bestN to bestD
    }

    // ---- Dates ----------------------------------------------------------

    private fun formatDate(section: Section, serial: Double, date1904: Boolean): String {
        if (serial < 0) return general(serial)
        val tokens = section.tokens
        val twelveHour = tokens.any { it is Token.AmPm }

        // Round to what is shown: whole seconds, or the decimals after ss.
        val secondDecimals = fractionalSecondDigits(tokens)
        val unit = 10.0.pow(secondDecimals)
        val totalUnits = (serial * 86_400.0 * unit).roundToLong()
        val days = Math.floorDiv(totalUnits, (86_400 * unit).toLong())
        val dayUnits = totalUnits - days * (86_400 * unit).toLong()
        val secondsOfDay = dayUnits / unit.toLong()
        val subSecond = dayUnits % unit.toLong()
        val hour = (secondsOfDay / 3600).toInt()
        val minute = ((secondsOfDay / 60) % 60).toInt()
        val second = (secondsOfDay % 60).toInt()
        val (year, month, day, weekday) = civil(days, date1904)

        val out = StringBuilder()
        tokens.forEachIndexed { index, token ->
            when (token) {
                is Token.Lit -> out.append(token.text)
                Token.Slash -> out.append('/')
                Token.Comma -> out.append(',')
                Token.Dot -> {
                    if (secondDecimals > 0 && index > 0 && isSecondsBefore(tokens, index)) {
                        out.append('.').append(subSecond.toString().padStart(secondDecimals, '0'))
                    } else {
                        out.append('.')
                    }
                }
                is Token.Ph -> if (!(secondDecimals > 0 && afterSecondsDot(tokens, index))) out.append(token.kind)
                is Token.AmPm -> out.append(
                    if (token.short) (if (hour < 12) "A" else "P") else (if (hour < 12) "AM" else "PM"),
                )
                is Token.Elapsed -> {
                    val total = when (token.letter) {
                        'h' -> days * 24 + hour
                        'm' -> (days * 24 + hour) * 60 + minute
                        else -> ((days * 24 + hour) * 60 + minute) * 60 + second
                    }
                    out.append(total.toString().padStart(token.count, '0'))
                }
                is Token.DatePart -> out.append(
                    when (token.letter) {
                        'y' -> if (token.count <= 2) (year % 100).toString().padStart(2, '0') else year.toString()
                        'm' -> if (isMinute(tokens, index)) {
                            minute.toString().padStart(token.count.coerceAtMost(2), '0')
                        } else {
                            monthText(month, token.count)
                        }
                        'd' -> when (token.count) {
                            1 -> day.toString()
                            2 -> day.toString().padStart(2, '0')
                            3 -> weekday.take(3)
                            else -> weekday
                        }
                        'h' -> {
                            val h = if (twelveHour) (hour % 12).let { if (it == 0) 12 else it } else hour
                            if (token.count >= 2) h.toString().padStart(2, '0') else h.toString()
                        }
                        else -> if (token.count >= 2) second.toString().padStart(2, '0') else second.toString()
                    },
                )
                else -> Unit
            }
        }
        return out.toString()
    }

    private fun fractionalSecondDigits(tokens: List<Token>): Int {
        tokens.forEachIndexed { index, token ->
            if (token == Token.Dot && isSecondsBefore(tokens, index)) {
                var count = 0
                var j = index + 1
                while (j < tokens.size && (tokens[j] as? Token.Ph)?.kind == '0') { count++; j++ }
                if (count > 0) return count.coerceAtMost(3)
            }
        }
        return 0
    }

    private fun isSecondsBefore(tokens: List<Token>, dot: Int): Boolean {
        val previous = tokens.getOrNull(dot - 1)
        return (previous is Token.DatePart && previous.letter == 's') || (previous is Token.Elapsed && previous.letter == 's')
    }

    private fun afterSecondsDot(tokens: List<Token>, index: Int): Boolean {
        var j = index - 1
        while (j >= 0 && tokens[j] is Token.Ph) j--
        return j >= 0 && tokens[j] == Token.Dot && isSecondsBefore(tokens, j)
    }

    /**
     * `m` is minutes straight after an hour or straight before a second
     * (literals between do not count), and a month everywhere else — so
     * `h:mm` is a time and `mm/dd` a date, as in Excel.
     */
    private fun isMinute(tokens: List<Token>, index: Int): Boolean {
        if ((tokens[index] as Token.DatePart).count > 2) return false
        for (j in index - 1 downTo 0) {
            val t = tokens[j]
            if (t is Token.DatePart) return t.letter == 'h'
            if (t is Token.Elapsed) return t.letter == 'h'
        }
        for (j in index + 1 until tokens.size) {
            val t = tokens[j]
            if (t is Token.DatePart) return t.letter == 's'
            if (t is Token.Elapsed) return t.letter == 's'
        }
        return false
    }

    private fun monthText(month: Int, count: Int): String {
        val name = java.time.Month.of(month).getDisplayName(TextStyle.FULL, Locale.US)
        return when (count) {
            1 -> month.toString()
            2 -> month.toString().padStart(2, '0')
            3 -> name.take(3)
            5 -> name.take(1)
            else -> name
        }
    }

    private data class Civil(val year: Int, val month: Int, val day: Int, val weekday: String)

    /**
     * Serial days to a calendar date. Serial 60 is 29 February 1900, which never
     * happened but which Excel — after Lotus 1-2-3 — believes in, and OOXML
     * requires; every serial after it is one day ahead. Serial 0 is "0 January
     * 1900", shown as such. The 1904 system has neither oddity.
     */
    private fun civil(days: Long, date1904: Boolean): Civil {
        if (date1904) return civilOf(LocalDate.of(1904, 1, 1).plusDays(days))
        return when {
            days == 0L -> Civil(1900, 1, 0, "Saturday")
            days == 60L -> Civil(1900, 2, 29, "Wednesday")
            days < 60L -> civilOf(LocalDate.of(1899, 12, 31).plusDays(days))
            else -> civilOf(LocalDate.of(1899, 12, 31).plusDays(days - 1))
        }
    }

    private fun civilOf(date: LocalDate) = Civil(
        date.year,
        date.monthValue,
        date.dayOfMonth,
        date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US),
    )

    // ---- Colours --------------------------------------------------------

    private fun colorOf(name: String): Int? {
        NAMED_COLORS[name.lowercase()]?.let { return it }
        val index = Regex("(?i)^color\\s*(\\d+)$").find(name)?.groupValues?.get(1)?.toIntOrNull() ?: return null
        // [Color1] is palette entry 8: the first eight indexed entries repeat.
        return ExcelPalette.indexed(index + 7)
    }

    private val NAMED_COLORS = mapOf(
        "black" to 0x000000, "blue" to 0x0000FF, "cyan" to 0x00FFFF, "green" to 0x00FF00,
        "magenta" to 0xFF00FF, "red" to 0xFF0000, "white" to 0xFFFFFF, "yellow" to 0xFFFF00,
    )

    private val BUILT_IN = mapOf(
        0 to "General",
        1 to "0",
        2 to "0.00",
        3 to "#,##0",
        4 to "#,##0.00",
        5 to "\"$\"#,##0_);\\(\"$\"#,##0\\)",
        6 to "\"$\"#,##0_);[Red]\\(\"$\"#,##0\\)",
        7 to "\"$\"#,##0.00_);\\(\"$\"#,##0.00\\)",
        8 to "\"$\"#,##0.00_);[Red]\\(\"$\"#,##0.00\\)",
        9 to "0%",
        10 to "0.00%",
        11 to "0.00E+00",
        12 to "# ?/?",
        13 to "# ??/??",
        14 to "dd/mm/yyyy",
        15 to "d-mmm-yy",
        16 to "d-mmm",
        17 to "mmm-yy",
        18 to "h:mm AM/PM",
        19 to "h:mm:ss AM/PM",
        20 to "h:mm",
        21 to "h:mm:ss",
        22 to "dd/mm/yyyy h:mm",
        37 to "#,##0 ;(#,##0)",
        38 to "#,##0 ;[Red](#,##0)",
        39 to "#,##0.00;(#,##0.00)",
        40 to "#,##0.00;[Red](#,##0.00)",
        41 to "_(* #,##0_);_(* \\(#,##0\\);_(* \"-\"_);_(@_)",
        42 to "_(\"$\"* #,##0_);_(\"$\"* \\(#,##0\\);_(\"$\"* \"-\"_);_(@_)",
        43 to "_(* #,##0.00_);_(* \\(#,##0.00\\);_(* \"-\"??_);_(@_)",
        44 to "_(\"$\"* #,##0.00_);_(\"$\"* \\(#,##0.00\\);_(\"$\"* \"-\"??_);_(@_)",
        45 to "mm:ss",
        46 to "[h]:mm:ss",
        47 to "mmss.0",
        48 to "##0.0E+0",
        49 to "@",
    )
}
