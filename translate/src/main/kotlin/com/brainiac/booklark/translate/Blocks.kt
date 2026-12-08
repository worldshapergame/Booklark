package com.brainiac.booklark.translate

/**
 * A run of text to translate as one, with its inline markup (`<b>`, `<a href>`, a note's number, a picture in the
 * line): the characters [start] to [end] of its document, starting and ending with something other than space.
 */
data class Block(val start: Int, val end: Int)

/**
 * Finds what to translate in an XHTML document, and puts translations back in its place, leaving everything else as it
 * was, byte for byte: headings, paragraphs, list items, table cells and the like, each with the tags inside it.
 *
 * Runs end at every block element (p, div, li, h1...), so text never spills from one into another, and where an
 * inline element would be cut in two (a link around a paragraph). Nothing is taken from the head, scripts, styles,
 * pictures drawn in SVG, MathML, preformatted text, ruby's readings, or anything marked `translate="no"`; a run with
 * no letters (a page number, a row of stars) is left alone.
 *
 * FictionBook (FB2) books are read the same way: their sections, titles, verses and the like are blocks, and their
 * description (the book's details) and binaries (pictures, as text) are left alone.
 */
object Blocks {
    private val BLOCK = setOf(
        "html", "body", "address", "article", "aside", "blockquote", "caption", "center", "col", "colgroup", "dd",
        "details", "dialog", "dir", "div", "dl", "dt", "fieldset", "figcaption", "figure", "footer", "form", "frameset",
        "h1", "h2", "h3", "h4", "h5", "h6", "header", "hgroup", "hr", "legend", "li", "main", "menu", "nav", "ol",
        "optgroup", "option", "p", "section", "summary", "table", "tbody", "td", "tfoot", "th", "thead", "tr", "ul",
        "audio", "video", "canvas", "picture", "select",
        // FictionBook's (its <title> is a chapter's heading; XHTML's is in the head, which is left alone)
        "fictionbook", "title", "subtitle", "epigraph", "poem", "stanza", "v", "cite", "text-author", "annotation", "empty-line",
        "date",
    )
    private val SKIP = setOf(
        "head", "script", "style", "svg", "math", "pre", "textarea", "template", "noscript", "object", "iframe", "rt",
        "rp",
        // FictionBook's
        "description", "binary", "stylesheet",
    )

    fun split(xhtml: String): List<Block> {
        val out = ArrayList<Block>()
        // every open element, and whether it began a part left alone
        val elements = ArrayList<Pair<String, Boolean>>()
        var skipping = 0
        var runStart = -1
        // inline elements opened in the current run: their names and where their start tags are
        val inline = ArrayList<Triple<String, Int, Int>>()

        fun close(at: Int) {
            if (runStart < 0) return
            // an inline element still open would be cut in two: the run is cut at its start tag instead
            var from = runStart
            for ((_, tagStart, tagEnd) in inline) {
                add(xhtml, from, tagStart, out)
                from = tagEnd
            }
            add(xhtml, from, at, out)
            runStart = -1
            inline.clear()
        }

        fun pop(name: String): Boolean? {
            val i = elements.indexOfLast { it.first == name }
            if (i < 0) return null
            var skipped = false
            while (elements.size > i) {
                if (elements.removeAt(elements.size - 1).second) { skipping--; skipped = true }
            }
            return skipped
        }

        for (t in Markup.tokens(xhtml)) {
            when (t.kind) {
                Token.Kind.TEXT -> if (skipping == 0 && runStart < 0) runStart = t.start
                Token.Kind.OTHER -> close(t.start)
                Token.Kind.OPEN -> {
                    val ends = t.selfClosing || t.name in Markup.VOID
                    val skip = t.name in SKIP || Markup.NO_TRANSLATE.containsMatchIn(xhtml.substring(t.start, t.end))
                    when {
                        skipping > 0 -> if (!ends) {
                            elements += t.name to skip
                            if (skip) skipping++
                        }
                        skip || t.name in BLOCK -> {
                            close(t.start)
                            if (!ends) {
                                elements += t.name to skip
                                if (skip) skipping++
                            }
                        }
                        else -> {
                            if (runStart < 0) runStart = t.start
                            if (!ends) {
                                elements += t.name to false
                                inline += Triple(t.name, t.start, t.end)
                            }
                        }
                    }
                }
                Token.Kind.CLOSE -> {
                    when {
                        skipping > 0 -> pop(t.name)
                        t.name in BLOCK -> { close(t.start); pop(t.name) }
                        inline.isNotEmpty() && inline.last().first == t.name -> { inline.removeAt(inline.size - 1); pop(t.name) }
                        else -> {
                            // the end of an element opened before the run: the run stops here
                            close(t.start)
                            pop(t.name)
                        }
                    }
                }
            }
        }
        close(xhtml.length)
        return out
    }

    /** The part of [from] to [to] between its first and last characters that aren't space, when it has a letter. */
    private fun add(xhtml: String, from: Int, to: Int, out: MutableList<Block>) {
        var a = from
        var b = to
        while (a < b && xhtml[a].isXmlSpace()) a++
        while (b > a && xhtml[b - 1].isXmlSpace()) b--
        if (a >= b) return
        val text = Markup.plain(xhtml.substring(a, b))
        if (text.any(Char::isLetter)) out += Block(a, b)
    }

    private fun Char.isXmlSpace() = this == ' ' || this == '\n' || this == '\t' || this == '\r'

    /** [xhtml] with each of [blocks] replaced by what [with] gives for it (null leaves it as it was). */
    fun join(xhtml: String, blocks: List<Block>, with: (Int) -> String?): String {
        val out = StringBuilder(xhtml.length + xhtml.length / 4)
        var at = 0
        for ((i, b) in blocks.withIndex()) {
            out.append(xhtml, at, b.start)
            out.append(with(i) ?: xhtml.substring(b.start, b.end))
            at = b.end
        }
        out.append(xhtml, at, xhtml.length)
        return out.toString()
    }
}
