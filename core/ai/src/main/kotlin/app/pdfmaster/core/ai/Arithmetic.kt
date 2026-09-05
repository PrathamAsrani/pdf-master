package app.pdfmaster.core.ai

import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Evaluates the arithmetic a reader types, exactly.
 *
 * "What is 2+2" is general knowledge, but it is the kind with one right answer
 * and no need for a model to guess at it. A language model small enough to ship
 * in a phone app gets this wrong often enough to matter; a parser never does.
 *
 * Deliberately narrow: numbers, + - * / %, percentages and brackets. Anything
 * else is not arithmetic and falls through to the document, which is where the
 * rest of the app's answers come from.
 */
internal object Arithmetic {

    /** The evaluated result, or null if this was not arithmetic at all. */
    fun evaluate(question: String): String? {
        val expression = extractExpression(question) ?: return null
        val value = runCatching { Parser(expression).parse() }.getOrNull() ?: return null
        if (value.isNaN() || value.isInfinite()) return null
        return "$expression = ${format(value)}"
    }

    /**
     * Pulls the sum out of a sentence: "what is 2+2?" and "2 + 2" both reduce to
     * "2+2". Requires at least one operator between numbers, so a question that
     * merely mentions a number ("what is on page 3") is left for the document.
     */
    private fun extractExpression(question: String): String? {
        val cleaned = question
            .replace("×", "*").replace("÷", "/")
            .replace("plus", "+").replace("minus", "-")
            .replace("times", "*").replace("divided by", "/")
            .filter { it.isDigit() || it in "+-*/%.() " }
            .trim()
            .replace(Regex("\\s+"), "")

        if (cleaned.isEmpty()) return null
        if (!cleaned.any { it in "+-*/%" }) return null
        if (!cleaned.any { it.isDigit() }) return null

        // Two numbers with an operator between them, at minimum.
        if (!Regex("\\d\\s*[+\\-*/%]\\s*[\\d(]").containsMatchIn(cleaned)) return null
        return cleaned
    }

    private fun format(value: Double): String {
        val rounded = value.roundToLong()
        return if (abs(value - rounded) < 1e-9) {
            rounded.toString()
        } else {
            // Trim trailing zeros without pulling in a formatter.
            "%.6f".format(value).trimEnd('0').trimEnd('.')
        }
    }

    /** Recursive descent over + - * / %, with brackets. No state, no eval. */
    private class Parser(private val text: String) {
        private var position = 0

        fun parse(): Double {
            val value = expression()
            if (position != text.length) throw IllegalArgumentException("trailing input")
            return value
        }

        private fun expression(): Double {
            var value = term()
            while (position < text.length && (text[position] == '+' || text[position] == '-')) {
                val operator = text[position++]
                val right = term()
                value = if (operator == '+') value + right else value - right
            }
            return value
        }

        private fun term(): Double {
            var value = factor()
            while (position < text.length && text[position] in "*/%") {
                val operator = text[position++]
                val right = factor()
                value = when (operator) {
                    '*' -> value * right
                    '/' -> {
                        if (right == 0.0) throw ArithmeticException("divide by zero")
                        value / right
                    }
                    else -> {
                        if (right == 0.0) throw ArithmeticException("modulo by zero")
                        value % right
                    }
                }
            }
            return value
        }

        private fun factor(): Double {
            if (position >= text.length) throw IllegalArgumentException("expected a number")
            return when (val ch = text[position]) {
                '(' -> {
                    position++
                    val value = expression()
                    if (position >= text.length || text[position] != ')') {
                        throw IllegalArgumentException("unclosed bracket")
                    }
                    position++
                    value
                }
                '-' -> {
                    position++
                    -factor()
                }
                '+' -> {
                    position++
                    factor()
                }
                else -> {
                    if (!ch.isDigit() && ch != '.') throw IllegalArgumentException("expected a number")
                    val start = position
                    while (position < text.length && (text[position].isDigit() || text[position] == '.')) {
                        position++
                    }
                    text.substring(start, position).toDouble()
                }
            }
        }
    }
}
