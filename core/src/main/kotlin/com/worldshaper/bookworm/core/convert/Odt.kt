package com.worldshaper.bookworm.core.convert

import com.worldshaper.bookworm.core.convert.Xml.at
import com.worldshaper.bookworm.core.convert.Xml.child
import com.worldshaper.bookworm.core.convert.Xml.descendants
import com.worldshaper.bookworm.core.convert.Xml.kids
import com.worldshaper.bookworm.core.convert.Xml.name
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File

/** OpenDocument text (.odt) to EPUB: headings, bold/italic from automatic styles, lists, tables, images and notes. */
object Odt {
    fun toEpub(src: File, fallbackTitle: String): EpubBook = ZipReader(src).use { zip ->
        val content = zip.xml("content.xml")?.documentElement ?: error("not an OpenDocument text")
        val meta = zip.xml("meta.xml")?.documentElement
        val title = meta?.descendants("title")?.firstOrNull()?.textContent?.trim()?.takeIf { it.isNotEmpty() }
        val author = (meta?.descendants("creator")?.firstOrNull() ?: meta?.descendants("initial-creator")?.firstOrNull())
            ?.textContent?.trim()?.takeIf { it.isNotEmpty() }
        val language = meta?.descendants("language")?.firstOrNull()?.textContent?.trim()

        // automatic and named styles: which make text bold or italic, and which paragraph styles are headings
        val bold = HashSet<String>(); val italic = HashSet<String>(); val headingStyle = HashMap<String, Int>()
        val styleRoots = listOfNotNull(content, zip.xml("styles.xml")?.documentElement)
        for (root in styleRoots) for (s in root.descendants("style")) {
            val n = s.at("name") ?: continue
            val tp = s.child("text-properties")
            if (tp?.at("font-weight") == "bold") bold += n
            if (tp?.at("font-style") == "italic") italic += n
            val display = (s.at("display-name") ?: n).lowercase().replace("_20_", " ")
            Regex("heading (\\d)").find(display)?.let { headingStyle[n] = it.groupValues[1].toInt() }
            if (display == "title") headingStyle[n] = 1
        }
        val out = BookBuilder()
        var notes = 0

        fun inline(e: Element): String {
            val b = StringBuilder()
            var n = e.firstChild
            while (n != null) {
                if (n.nodeType == Node.TEXT_NODE) b.append(Xhtml.text(n.nodeValue))
                else if (n is Element) when (n.name) {
                    "s" -> b.append(" ".repeat(n.at("c")?.toIntOrNull()?.coerceIn(1, 20) ?: 1))
                    "tab" -> b.append(' ')
                    "line-break" -> b.append("<br/>")
                    "span", "a" -> {
                        var s = inline(n)
                        val st = n.at("style-name")
                        if (st in italic) s = "<i>$s</i>"
                        if (st in bold) s = "<b>$s</b>"
                        b.append(s)
                    }
                    "note" -> {
                        notes++
                        val label = n.child("note-citation")?.textContent?.trim()?.ifEmpty { null } ?: notes.toString()
                        val body = n.child("note-body")?.kids?.joinToString(" ") { inline(it).trim() }.orEmpty()
                        b.append(out.note(label, body))
                    }
                    "frame" -> n.descendants("image").firstOrNull()?.at("href")?.let { href ->
                        zip.bytes(href)?.let { bytes -> out.image(href.substringAfterLast('/'), bytes) }?.let { b.append("<img src=\"${Xhtml.attr(it)}\" alt=\"\"/>") }
                    }
                    "soft-page-break", "bookmark", "bookmark-start", "bookmark-end", "reference-mark" -> {}
                    else -> b.append(inline(n))
                }
                n = n.nextSibling
            }
            return b.toString()
        }

        fun blocks(parent: Element) {
            for (e in parent.kids) when (e.name) {
                "h" -> {
                    val level = e.at("outline-level")?.toIntOrNull() ?: headingStyle[e.at("style-name")] ?: 1
                    out.heading(level, inline(e).trim(), e.textContent)
                }
                "p" -> {
                    val level = headingStyle[e.at("style-name")]
                    val html = inline(e).trim()
                    if (level != null && e.textContent.isNotBlank()) out.heading(level, html, e.textContent)
                    else out.block(if (html.isEmpty()) "<p>&#160;</p>" else "<p>$html</p>")
                }
                "list" -> {
                    out.block("<ul>")
                    for (item in e.kids.filter { it.name == "list-item" || it.name == "list-header" })
                        out.block("<li>" + item.kids.joinToString("<br/>") { if (it.name == "list") it.textContent else inline(it).trim() } + "</li>")
                    out.block("</ul>")
                }
                "table" -> {
                    val b = StringBuilder("<table>")
                    for (row in e.descendants("table-row")) {
                        b.append("<tr>")
                        for (cell in row.kids.filter { it.name == "table-cell" }) b.append("<td>").append(cell.kids.joinToString("<br/>") { inline(it).trim() }).append("</td>")
                        b.append("</tr>")
                    }
                    out.block(b.append("</table>").toString())
                }
                "section", "index-body", "text", "table-of-content" -> blocks(e)
            }
        }

        content.child("body")?.child("text")?.let { blocks(it) }
        out.build(title ?: fallbackTitle, author, language)
    }
}
