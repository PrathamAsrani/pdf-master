package app.pdfmaster.core.ai

/**
 * Turning a question and some excerpts into a prompt, and the model's raw output
 * back into something fit to show a reader.
 *
 * Separate from [LlmAnswerer] because none of it needs a device: it is ordinary
 * string work, it is where every way this can embarrass the app is handled, and
 * it should be testable without weights or an emulator.
 */
internal object ReplyText {

    fun buildPrompt(question: String, excerpts: List<String>): String = buildString {
        append("<|im_start|>system\n")
        append("You are a concise assistant inside a PDF reader. ")
        append("Answer in at most three sentences. ")
        append("Use the excerpts when they are relevant; otherwise answer from general ")
        append("knowledge. Say you are unsure rather than guessing.<|im_end|>\n")
        append("<|im_start|>user\n")

        if (excerpts.isNotEmpty()) {
            append("Excerpts from the open document:\n")
            excerpts.take(MAX_EXCERPTS).forEach { append("- ").append(it.take(MAX_EXCERPT_CHARS)).append('\n') }
            append('\n')
        }

        append(question)
        append("<|im_end|>\n<|im_start|>assistant\n")
    }

    /**
     * Cuts the reply back to the answer itself.
     *
     * Two things have to come off. A model this small does not reliably stop at
     * its own end-of-turn token — left alone it carries on and invents the next
     * question and answer too — so the first control token ends the reply, and
     * any that survive are stripped rather than shown to a reader.
     *
     * A reasoning model also narrates its way to the answer first, inside a
     * <think> block. That narration is working-out, not a reply, and reads as
     * the model talking to itself; only what follows it is the answer. If the
     * block never closes the token budget ran out mid-thought and there is no
     * answer at all, which is reported as nothing rather than as the thinking.
     */
    fun stopAtTurnEnd(text: String): String {
        var cut = REASONING_BLOCK.replace(text, "")
        if (cut.contains(REASONING_OPEN)) return ""
        TURN_MARKERS.forEach { marker ->
            val at = cut.indexOf(marker)
            if (at >= 0) cut = cut.substring(0, at)
        }
        return CONTROL_TOKEN.replace(cut, "").trim()
    }

    /**
     * Cuts a reply at the point it started repeating itself.
     *
     * Sampling makes a loop unlikely, not impossible, and a loop is the one
     * failure a reader cannot mistake for anything but broken software. So the
     * text is cut at the head of any run where the same word — or the same short
     * phrase — comes back several times over, and whatever was said before the
     * model got stuck is kept.
     */
    fun stopAtRepetition(text: String): String {
        val words = REPEAT_SPLIT.split(text).filter { it.isNotBlank() }
        if (words.size < REPEAT_LIMIT) return text

        val normalised = words.map { it.lowercase().trim(*PUNCTUATION) }

        for (size in 1..MAX_REPEATED_PHRASE) {
            var start = 0
            while (start + size * REPEAT_LIMIT <= normalised.size) {
                val phrase = normalised.subList(start, start + size)
                if (phrase.any { it.isEmpty() }) { start++; continue }

                var repeats = 1
                while (start + size * (repeats + 1) <= normalised.size &&
                    normalised.subList(start + size * repeats, start + size * (repeats + 1)) == phrase
                ) {
                    repeats++
                }

                if (repeats >= REPEAT_LIMIT) return cutBefore(text, words, start)
                start++
            }
        }
        return text
    }

    /** Trims [text] back to just before the [index]-th word of [words]. */
    private fun cutBefore(text: String, words: List<String>, index: Int): String {
        if (index == 0) return ""
        var at = 0
        repeat(index) { position ->
            val found = text.indexOf(words[position], at)
            if (found >= 0) at = found + words[position].length
        }
        return text.substring(0, at).trim()
    }

    /** A token budget cuts mid-sentence; half a clause reads as a bug. */
    fun trimToWholeSentences(text: String): String {
        val lastStop = text.lastIndexOfAny(charArrayOf('.', '!', '?'))
        return if (lastStop >= MIN_TRIMMED_LENGTH) text.substring(0, lastStop + 1) else text
    }


    // Repetition: how many times a phrase may come back before the reply is cut.
    const val REPEAT_LIMIT = 4
    /** Long enough to catch a whole short sentence said over and over. */
    const val MAX_REPEATED_PHRASE = 6

    const val MAX_EXCERPTS = 3
    const val MAX_EXCERPT_CHARS = 400
    const val MIN_TRIMMED_LENGTH = 40

    val REPEAT_SPLIT = Regex("\\s+")
    val PUNCTUATION = charArrayOf(',', '.', ';', ':', '!', '?', '"', '\'', ')', '(')

    val TURN_MARKERS = listOf("<|im_end|>", "<|im_start|>", "<|endoftext|>")
    val CONTROL_TOKEN = Regex("<\\|[a-z_]+\\|>")

    const val REASONING_OPEN = "<think>"
    val REASONING_BLOCK = Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL)
}
