package com.brainiac.booklark.voices

/**
 * Where each word begins in speech made from text, when the voice says only how long the whole takes (Supertonic's
 * model gives one length for each stretch). Each word takes time for its letters, and a pause follows a comma or a
 * full stop, so the highlight keeps up with the voice through a sentence.
 */
object WordTimes {
    /** A word: letters [start] until [end] of the text begin to be heard at sample [frame]. */
    data class Word(val start: Int, val end: Int, val frame: Int)

    private const val LETTER = 1.0
    private const val GAP = 0.8
    private const val COMMA = 3.5
    private const val STOP = 5.5

    /**
     * The words of [text] in [range], heard across [frames] samples from sample [first]; [lead] samples of quiet come
     * before the first word.
     */
    fun estimate(text: String, range: IntRange, first: Int, frames: Int, lead: Int = 0): List<Word> {
        val words = ArrayList<IntRange>()
        var i = range.first
        while (i <= range.last) {
            if (!isWordChar(text, i)) { i++; continue }
            val s = i
            while (i <= range.last && (isWordChar(text, i) || (text[i] in "'’-" && i + 1 <= range.last && isWordChar(text, i + 1)))) i++
            words += s until i
        }
        if (words.isEmpty()) return emptyList()
        // time for each word, and the pause after it (none after the last)
        val weights = DoubleArray(words.size)
        val pauses = DoubleArray(words.size)
        for ((k, w) in words.withIndex()) {
            weights[k] = LETTER * (w.last - w.first + 1).coerceAtLeast(1)
            if (k + 1 < words.size) pauses[k] = pause(text, w.last + 1, words[k + 1].first)
        }
        val total = weights.sum() + pauses.sum()
        val span = (frames - lead).coerceAtLeast(1)
        val out = ArrayList<Word>(words.size)
        var at = 0.0
        for ((k, w) in words.withIndex()) {
            out += Word(w.first, w.last + 1, first + lead + (at / total * span).toInt())
            at += weights[k] + pauses[k]
        }
        return out
    }

    private fun isWordChar(text: String, i: Int) = text[i].isLetterOrDigit() || Character.getType(text[i]) == Character.NON_SPACING_MARK.toInt()

    /** The pause between two words, by what comes between them. */
    private fun pause(text: String, from: Int, until: Int): Double {
        var p = GAP
        for (j in from until until) {
            when (text[j]) {
                '.', '!', '?', '…', '。', '！', '？' -> p = maxOf(p, STOP)
                ',', ';', ':', '—', '–', '、', '，', '(', ')' -> p = maxOf(p, COMMA)
            }
        }
        return p
    }
}
