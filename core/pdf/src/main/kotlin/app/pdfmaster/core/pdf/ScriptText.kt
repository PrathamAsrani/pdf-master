package app.pdfmaster.core.pdf

/**
 * Putting extracted text back into the order it was written in.
 *
 * A PDF stores glyphs in the order they were *drawn*, which for most scripts is
 * also the order they were typed. For Devanagari written with a legacy font it
 * is not: the short-i matra is drawn to the left of the consonant it follows,
 * and the reph is drawn after the syllable it sits above. Read back literally,
 * "निर्धारण" comes out as "िनधार्रण" — every word wrong, in a way that makes
 * search, copy and editing useless.
 *
 * Arabic and Hebrew have the same problem at the level of the line: the glyphs
 * run right to left, so sorting them by increasing x reverses the sentence.
 *
 * What is fixed here is what can be fixed without guessing. One case cannot:
 * a legacy font maps both the reph of "वर्ष" and the conjunct of "क्रम" to the
 * same two characters, so where no matra separates them the file no longer
 * says which was meant, and those are left as they were drawn rather than
 * corrected into a different wrong word.
 */
internal object ScriptText {

    /**
     * Devanagari as it was typed, from Devanagari as it was drawn.
     *
     * Working from a finished string rather than from glyphs, so a reph can
     * only be recognised where a matra separates it from its consonant. Prefer
     * the list overload wherever the glyph boundaries still exist.
     */
    fun toLogicalOrder(text: String): String {
        if (text.none { it in DEVANAGARI }) return text
        return joinReph(moveShortI(text))
    }

    /**
     * The same, from the glyphs one at a time.
     *
     * Told where each glyph ended, this can do what a joined string cannot:
     * a glyph reading "त्र" is a conjunct and belongs where it was drawn, while
     * a glyph reading "र्" on its own is a reph and belongs in front of the
     * syllable. Both arrive as the same characters once they are concatenated,
     * and guessing between them turns one right word into another wrong one.
     */
    fun toLogicalOrder(units: List<String>): String {
        if (units.none { unit -> unit.any { it in DEVANAGARI } }) return units.joinToString("")

        val out = StringBuilder()
        for (unit in units) {
            when {
                // A conjunct glyph: "क" + "र" + "्" means क्र.
                unit.length == 3 && isConsonant(unit[0]) && unit[1] == RA && unit[2] == VIRAMA ->
                    out.append(unit[0]).append(VIRAMA).append(RA)

                // A reph of its own: it was drawn after the syllable it sits on.
                unit.length == 2 && unit[0] == RA && unit[1] == VIRAMA -> insertReph(out)

                else -> out.append(unit)
            }
        }
        // No string-level reph pass here: the glyphs have already said which
        // "र्" was a reph and where it belongs, and running the guess as well
        // would move the same one twice.
        return moveShortI(out.toString())
    }

    /** Puts a reph in front of the syllable it was drawn over. */
    private fun insertReph(out: StringBuilder) {
        var start = out.length - 1
        while (start >= 0 && (isMatra(out[start]) || out[start] == VIRAMA || out[start] == NUKTA)) start--
        if (start < 0 || !isConsonant(out[start])) {
            out.append(RA).append(VIRAMA)
            return
        }
        // Step back over any half consonants joined to it.
        while (start > 1 && out[start - 1] == VIRAMA && isConsonant(out[start - 2])) start -= 2
        out.insert(start, "$RA$VIRAMA")
    }

    /**
     * The short-i matra is drawn before its consonant and belongs after it,
     * along with anything else in the cluster — a half consonant, a nukta.
     */
    private fun moveShortI(text: String): String {
        val out = StringBuilder(text.length)
        var at = 0
        while (at < text.length) {
            val character = text[at]
            if (character != SHORT_I) {
                out.append(character)
                at++
                continue
            }

            val cluster = clusterAfter(text, at + 1)
            if (cluster.isEmpty()) {
                out.append(character)
                at++
            } else {
                out.append(cluster).append(character)
                at += 1 + cluster.length
            }
        }
        return out.toString()
    }

    /** A consonant, plus any half-consonants joined to it by a virama. */
    private fun clusterAfter(text: String, start: Int): String {
        if (start >= text.length || !isConsonant(text[start])) return ""
        var end = start + 1
        if (end < text.length && text[end] == NUKTA) end++
        while (end + 1 < text.length && text[end] == VIRAMA && isConsonant(text[end + 1])) {
            end += 2
            if (end < text.length && text[end] == NUKTA) end++
        }
        return text.substring(start, end)
    }

    /**
     * A reph — "र" plus virama — drawn after a syllable that already carries a
     * matra belongs in front of that syllable. With no matra in between, the
     * same two characters could equally be a conjunct, and that one is left
     * alone; see the note above.
     */
    private fun joinReph(text: String): String {
        val out = StringBuilder(text.length)
        var at = 0
        while (at < text.length) {
            val isReph = at + 1 < text.length && text[at] == RA && text[at + 1] == VIRAMA
            if (isReph && out.isNotEmpty() && isMatra(out.last())) {
                var start = out.length - 1
                while (start > 0 && (isMatra(out[start]) || out[start] == VIRAMA)) start--
                // Step back over the consonant the matra belongs to, and over
                // any half consonants in front of it.
                while (start > 1 && out[start - 1] == VIRAMA && isConsonant(out[start - 2])) start -= 2
                if (start >= 0 && isConsonant(out[start])) {
                    out.insert(start, "$RA$VIRAMA")
                    at += 2
                    continue
                }
            }
            out.append(text[at])
            at++
        }
        return out.toString()
    }

    /** True when a line is written right to left, so its pieces run the other way. */
    fun isRightToLeft(text: String): Boolean {
        var rightToLeft = 0
        var leftToRight = 0
        for (character in text) {
            when {
                character in ARABIC || character in HEBREW -> rightToLeft++
                character.isLetter() -> leftToRight++
            }
        }
        return rightToLeft > leftToRight
    }

    private fun isConsonant(character: Char): Boolean =
        character in 'क'..'ह' || character in 'क़'..'य़'

    private fun isMatra(character: Char): Boolean =
        character in 'ा'..'ौ' || character == 'ॢ' || character == 'ॣ'

    private const val SHORT_I = 'ि'
    private const val VIRAMA = '्'
    private const val NUKTA = '़'
    private const val RA = 'र'

    private val DEVANAGARI = 'ऀ'..'ॿ'
    private val ARABIC = '؀'..'ۿ'
    private val HEBREW = '֐'..'׿'
}
