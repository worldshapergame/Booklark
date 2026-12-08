package com.brainiac.booklark.core.convert

/**
 * A book that is one XHTML document (a PDF's text reflowed, as translated) made an EPUB: cut into chapters at its top
 * headings, with its style sheet and its pictures, and its links within it pointing into the chapter that now holds
 * what they point to.
 */
object OneFileEpub {
    private val TAG = Regex("""<(/?)([A-Za-z][\w:.-]*)((?:[^>"']|"[^"]*"|'[^']*')*?)(/?)>|<!--.*?-->|<\?.*?\?>|<!\[CDATA\[.*?]]>""", RegexOption.DOT_MATCHES_ALL)
    private val STYLE = Regex("""<style[^>]*>(.*?)</style>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val BODY = Regex("""<body[^>]*>(.*)</body>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val ID = Regex("""\s(?:xml:)?id\s*=\s*(["'])(.*?)\1""")
    private val HREF = Regex("""(\shref\s*=\s*)(["'])#(.*?)\2""")
    private val SRC = Regex("""(<img\b[^>]*?\ssrc\s*=\s*)(["'])(.*?)\2""", RegexOption.IGNORE_CASE)
    private val HEADING = Regex("h([1-6])", RegexOption.IGNORE_CASE)

    /**
     * [xhtml] as an EPUB called [title] by [author], in [language]; [picture] gives the bytes of a picture it shows
     * (its src as written), null when there is none, and the picture is then left out.
     */
    fun book(xhtml: String, title: String, author: String?, language: String?, picture: (String) -> ByteArray?): EpubBook {
        val css = STYLE.findAll(xhtml).joinToString("\n") { it.groupValues[1].trim() }.takeIf { it.isNotBlank() }
        var body = BODY.find(xhtml)?.groupValues?.get(1) ?: xhtml
        // the pictures, packed in with names of their own
        val resources = ArrayList<Resource>()
        val named = HashMap<String, String>()
        body = SRC.replace(body) { m ->
            val src = m.groupValues[3]
            val path = named[src] ?: run {
                val bytes = picture(Xhtml.unescape(src)) ?: return@replace m.value
                val type = Xhtml.imageType(src.substringBefore('?')) ?: return@replace m.value
                val ext = src.substringBefore('?').substringAfterLast('.', "").lowercase()
                ("images/p${resources.size + 1}.$ext").also { resources += Resource(it, type, bytes); named[src] = it }
            }
            m.groupValues[1] + m.groupValues[2] + path + m.groupValues[2]
        }
        // cut before each top heading that stands at the body's own level
        val tops = ArrayList<Pair<Int, Int>>()
        var depth = 0
        for (t in TAG.findAll(body)) {
            val name = t.groups[2]?.value ?: continue
            val closing = t.groups[1]?.value == "/"
            val empty = t.groups[4]?.value == "/"
            if (closing) { depth = (depth - 1).coerceAtLeast(0); continue }
            HEADING.matchEntire(name)?.let { if (depth == 0) tops += t.range.first to it.groupValues[1].toInt() }
            if (!empty) depth++
        }
        val level = tops.minOfOrNull { it.second }
        val cuts = (listOf(0) + tops.filter { it.second == level }.map { it.first }.filter { it > 0 }).distinct() + body.length
        val parts = cuts.zipWithNext { a, b -> body.substring(a, b) }.filter { it.isNotBlank() }
        // which chapter has each id, so links within the book find it
        val where = HashMap<String, Int>()
        for ((i, p) in parts.withIndex()) for (m in ID.findAll(p)) where.putIfAbsent(m.groupValues[2], i)
        val chapters = parts.mapIndexed { i, p ->
            val linked = HREF.replace(p) { m ->
                val id = m.groupValues[3]
                val at = where[id]
                if (at == null || at == i) m.value else m.groupValues[1] + m.groupValues[2] + "c$at.xhtml#" + id + m.groupValues[2]
            }
            Chapter(headingOf(linked) ?: if (i == 0) title else "", linked.trim())
        }
        return EpubBook(title, author, language, chapters, resources, cover = null, css = css)
    }

    /** The words of [part]'s first heading, when it begins with one. */
    private fun headingOf(part: String): String? {
        val m = Regex("""^\s*<(h[1-6])\b[^>]*>(.*?)</\1>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)).find(part) ?: return null
        return Xhtml.unescape(m.groupValues[2].replace(Regex("<[^>]*>"), "")).replace(Regex("\\s+"), " ").trim().takeIf { it.isNotEmpty() }
    }
}
