package com.worldshaper.bookworm.core.convert

import java.io.File
import java.nio.charset.Charset

/**
 * Rich Text Format to EPUB. Reads paragraphs, bold/italic/underline/super- and subscript, headings (by
 * stylesheet name or outline level), Unicode and code-page characters, footnotes, PNG/JPEG pictures, and the
 * title and author from the info group. Everything else is skipped.
 */
object Rtf {
    private class State(
        var bold: Boolean = false, var italic: Boolean = false, var underline: Boolean = false,
        var sup: Boolean = false, var sub: Boolean = false, var skip: Boolean = false,
        var dest: String? = null, var uc: Int = 1,
    ) { fun copy() = State(bold, italic, underline, sup, sub, skip, dest, uc) }

    private val skipDest = setOf(
        "fonttbl", "colortbl", "stylesheet", "listtable", "listoverridetable", "revtbl", "rsidtbl", "generator",
        "header", "headerl", "headerr", "headerf", "footer", "footerl", "footerr", "footerf", "xmlnstbl", "themedata",
        "colorschememapping", "latentstyles", "datastore", "fldinst", "operator", "company", "keywords", "comment",
        "doccomm", "subject", "category", "manager", "nonshppict", "bkmkstart", "bkmkend", "object", "objdata",
    )

    fun toEpub(src: File, fallbackTitle: String): EpubBook = convert(src.readBytes(), fallbackTitle)

    fun convert(rtf: ByteArray, fallbackTitle: String): EpubBook {
        val out = BookBuilder()
        var charset: Charset = Charsets.ISO_8859_1.let { runCatching { Charset.forName("windows-1252") }.getOrDefault(it) }
        val styleNames = HashMap<Int, String>()
        var title: String? = null; var author: String? = null

        var st = State()
        val stack = ArrayList<State>()
        val para = StringBuilder()
        var paraStyle = -1; var outline = -1
        val pending = java.io.ByteArrayOutputStream() // code-page bytes waiting to be decoded together
        var destText = StringBuilder() // text of a group being collected (info fields, stylesheet entries, pictures)
        var noteDepth = -1; var noteText = StringBuilder(); var notes = 0
        var pictType: String? = null
        var ucSkip = 0

        fun target(): StringBuilder = if (noteDepth >= 0) noteText else para

        fun flushBytes() {
            if (pending.size() == 0) return
            val s = String(pending.toByteArray(), charset); pending.reset()
            emitText(s, st, ::target)
        }

        fun endParagraph() {
            flushBytes()
            val html = para.toString().trim()
            val plain = html.replace(Regex("<[^>]+>"), "")
            val level = when {
                outline in 0..5 -> outline + 1
                else -> styleNames[paraStyle]?.lowercase()?.let { n ->
                    if (n == "title") 1 else Regex("heading (\\d)").find(n)?.groupValues?.get(1)?.toIntOrNull()
                }
            }
            if (level != null && plain.isNotBlank()) out.heading(level, html, Xhtml.text(plain))
            else if (html.isNotEmpty()) out.block("<p>$html</p>")
            para.setLength(0)
        }

        var i = 0
        val n = rtf.size
        while (i < n) {
            val c = rtf[i].toInt().toChar()
            when (c) {
                '{' -> { flushBytes(); stack += st.copy(); i++ }
                '}' -> {
                    flushBytes()
                    val closing = st
                    st = if (stack.isEmpty()) State() else stack.removeAt(stack.lastIndex)
                    if (closing.dest != st.dest || stack.size < noteDepth) when (closing.dest) {
                        "title" -> if (st.dest != "title") title = destText.toString().trim().ifEmpty { null }.also { destText = StringBuilder() }
                        "author" -> if (st.dest != "author") author = destText.toString().trim().ifEmpty { null }.also { destText = StringBuilder() }
                        "stylesheet-entry" -> {}
                        "pict" -> if (st.dest != "pict") {
                            val hex = destText.toString().filter { it.isLetterOrDigit() }
                            destText = StringBuilder()
                            val type = pictType
                            if (type != null && hex.length >= 16) runCatching {
                                val bytes = ByteArray(hex.length / 2) { k -> hex.substring(2 * k, 2 * k + 2).toInt(16).toByte() }
                                out.image("picture${out.resources.size + 1}.$type", bytes)?.let { target().append("<img src=\"$it\" alt=\"\"/>") }
                            }
                            pictType = null
                        }
                    }
                    if (noteDepth >= 0 && stack.size < noteDepth) {
                        notes++
                        val html = noteText.toString().trim(); noteText = StringBuilder(); noteDepth = -1
                        para.append(out.note(notes.toString(), html))
                    }
                    i++
                }
                '\\' -> {
                    i++
                    if (i >= n) break
                    val d = rtf[i].toInt().toChar()
                    if (!d.isLetter()) {
                        i++
                        when (d) {
                            '\'' -> {
                                if (i + 2 <= n) {
                                    val v = String(byteArrayOf(rtf[i], rtf[i + 1]), Charsets.US_ASCII).toIntOrNull(16)
                                    i += 2
                                    if (ucSkip > 0) ucSkip--
                                    else if (v != null && !st.skip && st.dest == null) pending.write(v)
                                    else if (v != null && st.dest in setOf("title", "author")) pending.write(v)
                                }
                            }
                            '*' -> { st.skip = true }
                            '~' -> { flushBytes(); if (!st.skip) target().append(' ') }
                            '_' -> { flushBytes(); if (!st.skip) target().append('‑') }
                            '-' -> {}
                            '\\', '{', '}' -> { flushBytes(); if (!st.skip && st.dest == null) emitText(d.toString(), st, ::target) else if (st.dest in setOf("title", "author")) destText.append(d) }
                            '\n', '\r' -> { if (!st.skip && st.dest == null) endParagraph() }
                        }
                        continue
                    }
                    val start = i
                    while (i < n && rtf[i].toInt().toChar().isLetter()) i++
                    val word = String(rtf, start, i - start, Charsets.US_ASCII)
                    var param: Int? = null
                    if (i < n && (rtf[i].toInt().toChar() == '-' || rtf[i].toInt().toChar().isDigit())) {
                        val ps = i; i++
                        while (i < n && rtf[i].toInt().toChar().isDigit()) i++
                        param = String(rtf, ps, i - ps, Charsets.US_ASCII).toIntOrNull()
                    }
                    if (i < n && rtf[i].toInt().toChar() == ' ') i++
                    flushBytes()
                    if (st.skip && word != "pict") continue
                    when (word) {
                        "ansicpg" -> param?.let { runCatching { charset = Charset.forName("windows-$it") } }
                        "mac" -> runCatching { charset = Charset.forName("x-MacRoman") }
                        "pc" -> runCatching { charset = Charset.forName("IBM437") }
                        "pca" -> runCatching { charset = Charset.forName("IBM850") }
                        "uc" -> st.uc = param ?: 1
                        "u" -> param?.let {
                            val cp = if (it < 0) it + 65536 else it
                            if (st.dest == null) emitText(String(Character.toChars(cp)), st, ::target)
                            else if (st.dest == "title" || st.dest == "author") destText.appendCodePoint(cp)
                            ucSkip = st.uc
                        }
                        "par", "sect" -> if (st.dest == null) { if (noteDepth >= 0) noteText.append(' ') else endParagraph() }
                        "line" -> if (st.dest == null) target().append("<br/>")
                        "tab" -> if (st.dest == null) target().append(' ')
                        "page" -> {}
                        "pard" -> { paraStyle = -1; outline = -1 }
                        "s" -> if (st.dest == "stylesheet") { st.dest = "stylesheet-entry"; destText = StringBuilder(); paraStyle = param ?: 0 } else paraStyle = param ?: 0
                        "outlinelevel" -> outline = param ?: -1
                        "plain" -> { st.bold = false; st.italic = false; st.underline = false; st.sup = false; st.sub = false }
                        "b" -> st.bold = param != 0
                        "i" -> st.italic = param != 0
                        "ul" -> st.underline = param != 0
                        "ulnone" -> st.underline = false
                        "super" -> { st.sup = true; st.sub = false }
                        "sub" -> { st.sub = true; st.sup = false }
                        "nosupersub" -> { st.sup = false; st.sub = false }
                        "emdash" -> emitText("—", st, ::target)
                        "endash" -> emitText("–", st, ::target)
                        "lquote" -> emitText("‘", st, ::target)
                        "rquote" -> emitText("’", st, ::target)
                        "ldblquote" -> emitText("“", st, ::target)
                        "rdblquote" -> emitText("”", st, ::target)
                        "bullet" -> emitText("•", st, ::target)
                        "title" -> { st.dest = "title"; destText = StringBuilder() }
                        "author" -> { st.dest = "author"; destText = StringBuilder() }
                        "info" -> st.dest = "info"
                        "footnote" -> { noteDepth = stack.size; noteText = StringBuilder(); st.skip = false }
                        "pict" -> { st.skip = false; st.dest = "pict"; destText = StringBuilder() }
                        "pngblip" -> pictType = "png"
                        "jpegblip" -> pictType = "jpg"
                        "fldrslt" -> {}
                        "stylesheet" -> st.dest = "stylesheet"
                        else -> if (word in skipDest) st.skip = true
                    }
                }
                '\r', '\n' -> i++
                else -> {
                    if (ucSkip > 0) { ucSkip--; i++; continue }
                    when {
                        st.dest == "pict" || st.dest == "title" || st.dest == "author" || st.dest == "stylesheet-entry" -> {
                            if (st.dest == "stylesheet-entry" && c == ';') {
                                styleNames[paraStyle] = destText.toString().trim(); paraStyle = -1
                            } else destText.append(c)
                            i++
                        }
                        st.skip || st.dest != null -> i++
                        else -> { pending.write(rtf[i].toInt() and 0xFF); i++ }
                    }
                }
            }
        }
        endParagraph()
        return out.build(title ?: fallbackTitle, author, null)
    }

    private fun emitText(s: String, st: State, target: () -> StringBuilder) {
        if (st.skip || st.dest != null || s.isEmpty()) return
        var t = Xhtml.text(s)
        if (st.sup) t = "<sup>$t</sup>"
        if (st.sub) t = "<sub>$t</sub>"
        if (st.underline) t = "<u>$t</u>"
        if (st.italic) t = "<i>$t</i>"
        if (st.bold) t = "<b>$t</b>"
        target().append(t)
    }
}
