package com.brainiac.booklark.core.scan

import kotlin.math.abs

/** A title for a book being scanned, from the text recognised on its first page. */
object ScanTitle {
    /**
     * The title [lines] (read on the first page, [height] tall, in reading order) suggest: its largest print in the
     * top part of the page, taller than the rest, with the lines below it set as large (a title over two lines).
     * Not a page number, a date or a running head (as small as the text). Null when nothing stands out.
     */
    fun suggest(lines: List<RecognisedLine>, height: Float): String? {
        val placed = lines.mapNotNull { l ->
            val words = l.words.filter { it.text.isNotBlank() }
            if (words.isEmpty()) null else Line(text(words), words.map { tall(it) }.average().toFloat(), words.minOf { minOf(it.tl.y, it.tr.y) })
        }
        if (placed.isEmpty()) return null
        val usual = placed.map { it.height }.sorted()[placed.size / 2]
        fun likely(l: Line): Boolean {
            val letters = l.text.count { it.isLetter() }
            val digits = l.text.count { it.isDigit() }
            return l.top < height * TOP && letters >= 2 && digits <= letters && l.text.length <= MAX && l.height >= usual * TALLER
        }
        val biggest = placed.filter(::likely).maxByOrNull { it.height } ?: return null
        // the title's other lines: next to it and as large
        val at = placed.indexOf(biggest)
        var from = at
        var to = at
        fun alike(l: Line) = likely(l) && abs(l.height - biggest.height) <= biggest.height * 0.15f
        while (from > 0 && alike(placed[from - 1]) && biggest.top - placed[from - 1].top < biggest.height * 2.5f * (at - from + 1)) from--
        while (to < placed.size - 1 && alike(placed[to + 1]) && placed[to + 1].top - biggest.top < biggest.height * 2.5f * (to - at + 1)) to++
        val title = placed.subList(from, to + 1).joinToString(" ") { it.text }
            .replace(Regex("\\s+"), " ").trim().trimEnd('.', ':', ';', ',', '·', '-', '—').trim()
        if (title.count { it.isLetter() } < 2 || title.length > MAX) return null
        return if (title.any { it.isLetter() } && title.none { it.isLowerCase() }) titleCase(title) else title
    }

    private class Line(val text: String, val height: Float, val top: Float)

    private fun text(words: List<ScannedWord>) = buildString {
        for ((i, w) in words.withIndex()) {
            append(w.text.trim())
            if (i < words.size - 1 && w.spaceAfter) append(' ')
        }
    }

    private fun tall(w: ScannedWord) = ((w.bl.y - w.tl.y) + (w.br.y - w.tr.y)) / 2

    /** "THE ORCHARD BOOK" made "The Orchard Book". */
    private fun titleCase(s: String) = s.lowercase().split(' ').joinToString(" ") { w ->
        w.replaceFirstChar { it.titlecase() }
    }

    /** How far down the page a title may begin, as a share of it. */
    private const val TOP = 0.45f
    /** How much taller than the text a title's print is. */
    private const val TALLER = 1.3f
    private const val MAX = 120
}
