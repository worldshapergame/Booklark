package com.worldshaper.bookworm.core.convert

import com.worldshaper.bookworm.core.convert.Xml.at
import com.worldshaper.bookworm.core.convert.Xml.child
import com.worldshaper.bookworm.core.convert.Xml.descendants
import com.worldshaper.bookworm.core.convert.Xml.kids
import com.worldshaper.bookworm.core.convert.Xml.name
import org.w3c.dom.Element
import java.io.File

/**
 * Word documents (.docx) to EPUB: headings (by style or outline level), bold/italic/underline/strike,
 * superscript, lists, tables, images, links' text, and footnotes and endnotes as note links.
 */
object Docx {
    fun toEpub(src: File, fallbackTitle: String): EpubBook = ZipReader(src).use { zip ->
        val doc = zip.xml("word/document.xml")?.documentElement ?: error("not a Word document")
        val rels = relations(zip, "word/_rels/document.xml.rels")
        val styles = Styles(zip.xml("word/styles.xml")?.documentElement)
        val core = zip.xml("docProps/core.xml")?.documentElement
        val title = core?.descendants("title")?.firstOrNull()?.textContent?.trim()?.takeIf { it.isNotEmpty() }
        val author = core?.descendants("creator")?.firstOrNull()?.textContent?.trim()?.takeIf { it.isNotEmpty() }
        val language = zip.xml("word/settings.xml")?.documentElement?.descendants("themeFontLang")?.firstOrNull()?.at("val")

        val out = BookBuilder()
        val noteBodies = HashMap<String, Element>()
        for ((part, tag) in listOf("word/footnotes.xml" to "footnote", "word/endnotes.xml" to "endnote"))
            zip.xml(part)?.documentElement?.descendants(tag)?.forEach { n -> n.at("id")?.let { noteBodies["$tag:$it"] = n } }

        val conv = Converter(zip, rels, styles, out, noteBodies)
        doc.child("body")?.let { conv.blocks(it) }
        conv.closeList()
        out.build(title ?: fallbackTitle, author, language)
    }

    private fun relations(zip: ZipReader, part: String): Map<String, String> =
        zip.xml(part)?.documentElement?.kids?.mapNotNull { r -> r.at("Id")?.let { id -> id to (r.at("Target") ?: "") } }?.toMap().orEmpty()

    private class Styles(root: Element?) {
        val heading = HashMap<String, Int>()
        init {
            root?.kids?.filter { it.name == "style" }?.forEach { s ->
                val id = s.at("styleId") ?: return@forEach
                val name = s.child("name")?.at("val")?.lowercase().orEmpty()
                val outline = s.child("pPr")?.child("outlineLvl")?.at("val")?.toIntOrNull()
                val level = when {
                    name == "title" -> 1
                    name.startsWith("heading ") -> name.removePrefix("heading ").trim().toIntOrNull()
                    outline != null && outline < 6 -> outline + 1
                    else -> null
                }
                if (level != null) heading[id] = level
            }
        }
    }

    private class Converter(
        val zip: ZipReader, val rels: Map<String, String>, val styles: Styles, val out: BookBuilder,
        val noteBodies: Map<String, Element>,
    ) {
        var inList = false
        var noteNumber = 0

        fun closeList() { if (inList) { out.block("</ul>"); inList = false } }

        fun blocks(parent: Element) {
            for (e in parent.kids) when (e.name) {
                "p" -> paragraph(e)
                "tbl" -> { closeList(); out.block(table(e)) }
                "sdt" -> e.child("sdtContent")?.let { blocks(it) }
                "customXml", "smartTag" -> blocks(e)
            }
        }

        fun paragraph(p: Element) {
            val pPr = p.child("pPr")
            val style = pPr?.child("pStyle")?.at("val")
            val level = style?.let { styles.heading[it] } ?: pPr?.child("outlineLvl")?.at("val")?.toIntOrNull()?.takeIf { it < 6 }?.plus(1)
            val html = inline(p).trim()
            val plain = p.descendants("t").joinToString("") { it.textContent }
            val listItem = pPr?.child("numPr") != null
            if (level != null && plain.isNotBlank()) { closeList(); out.heading(level, html, plain); return }
            if (listItem && html.isNotEmpty()) {
                if (!inList) { out.block("<ul>"); inList = true }
                out.block("<li>$html</li>")
                return
            }
            closeList()
            val cls = when (pPr?.child("jc")?.at("val")) { "center" -> " class=\"center\""; "right", "end" -> " class=\"right\""; else -> "" }
            out.block(if (html.isEmpty()) "<p$cls>&#160;</p>" else "<p$cls>$html</p>")
        }

        /** The runs of a paragraph (or a note's paragraphs) as inline XHTML. */
        fun inline(parent: Element): String {
            val b = StringBuilder()
            for (e in parent.kids) when (e.name) {
                "r" -> b.append(run(e))
                "hyperlink", "ins", "smartTag", "customXml", "fldSimple" -> b.append(inline(e))
                "sdt" -> e.child("sdtContent")?.let { b.append(inline(it)) }
            }
            return b.toString()
        }

        fun run(r: Element): String {
            val rPr = r.child("rPr")
            fun on(tag: String) = rPr?.child(tag)?.let { it.at("val") !in setOf("0", "false", "none") } == true
            val text = StringBuilder()
            for (k in r.kids) when (k.name) {
                "t" -> text.append(Xhtml.text(k.textContent))
                "tab" -> text.append(' ')
                "br", "cr" -> if (k.at("type") != "page") text.append("<br/>")
                "noBreakHyphen" -> text.append('‑')
                "softHyphen" -> {}
                "sym" -> k.at("char")?.toIntOrNull(16)?.let { text.append(Xhtml.text(String(Character.toChars(if (it >= 0xF000) it - 0xF000 else it)))) }
                "footnoteReference", "endnoteReference" -> text.append(note(k))
                "drawing", "pict", "object" -> image(k)?.let { text.append(it) }
            }
            var s = text.toString()
            if (s.isEmpty()) return ""
            when (rPr?.child("vertAlign")?.at("val")) { "superscript" -> s = "<sup>$s</sup>"; "subscript" -> s = "<sub>$s</sub>" }
            if (on("strike") || on("dstrike")) s = "<s>$s</s>"
            if (rPr?.child("u") != null && rPr.child("u")?.at("val") != "none") s = "<u>$s</u>"
            if (on("i") || on("iCs")) s = "<i>$s</i>"
            if (on("b") || on("bCs")) s = "<b>$s</b>"
            return s
        }

        fun note(ref: Element): String {
            val kind = if (ref.name == "footnoteReference") "footnote" else "endnote"
            val body = noteBodies["$kind:${ref.at("id")}"] ?: return ""
            noteNumber++
            val label = ref.at("customMarkFollows")?.let { "*" } ?: noteNumber.toString()
            val html = body.kids.filter { it.name == "p" }.joinToString(" ") { inline(it).trim() }
            return out.note(label, html)
        }

        fun image(e: Element): String? {
            val id = e.descendants("blip").firstOrNull()?.at("embed") ?: e.descendants("imagedata").firstOrNull()?.at("id") ?: return null
            val target = rels[id] ?: return null
            val path = if (target.startsWith("/")) target.removePrefix("/") else "word/" + target.removePrefix("./")
            val bytes = zip.bytes(path) ?: return null
            val src = out.image(path.substringAfterLast('/'), bytes) ?: return null
            val alt = e.descendants("docPr").firstOrNull()?.at("descr") ?: ""
            return "<img src=\"${Xhtml.attr(src)}\" alt=\"${Xhtml.attr(alt)}\"/>"
        }

        fun table(t: Element): String {
            val b = StringBuilder("<table>")
            for (tr in t.kids.filter { it.name == "tr" }) {
                b.append("<tr>")
                for (tc in tr.kids.filter { it.name == "tc" }) {
                    val span = tc.child("tcPr")?.child("gridSpan")?.at("val")?.toIntOrNull()
                    b.append(if (span != null && span > 1) "<td colspan=\"$span\">" else "<td>")
                    b.append(tc.kids.filter { it.name == "p" }.joinToString("<br/>") { inline(it).trim() })
                    b.append("</td>")
                }
                b.append("</tr>")
            }
            return b.append("</table>").toString()
        }
    }
}
