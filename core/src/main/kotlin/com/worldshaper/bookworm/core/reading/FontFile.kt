package com.worldshaper.bookworm.core.reading

/** What a TrueType or OpenType font file says about itself: its family and which face of it this is. */
data class FontFace(val family: String, val style: String, val bold: Boolean, val italic: Boolean) {
    /** Which of a family's four faces this is: 0 regular, 1 bold, 2 italic, 3 bold italic. */
    val slot get() = (if (bold) 1 else 0) + (if (italic) 2 else 0)
}

/** Reads the names and style of TrueType/OpenType fonts (.ttf, .otf, the first font of a .ttc) without any font engine. */
object FontFile {
    /** The face [bytes] hold, or null when they aren't a font this app can use. */
    fun read(bytes: ByteArray): FontFace? = runCatching { parse(bytes) }.getOrNull()

    /** Whether [head] (the first bytes of a file) starts like a font. */
    fun looksLikeFont(head: ByteArray): Boolean = head.size >= 4 && tag(head, 0) in SIGNATURES

    private val SIGNATURES = setOf("\u0000\u0001\u0000\u0000", "OTTO", "true", "ttcf")

    private fun parse(b: ByteArray): FontFace? {
        var base = 0
        when (tag(b, 0)) {
            "ttcf" -> base = u32(b, 12).toInt() // a collection: its first font
            in SIGNATURES -> {}
            else -> return null
        }
        if (tag(b, base) !in SIGNATURES || tag(b, base) == "ttcf") return null
        val tables = HashMap<String, Pair<Int, Int>>()
        val n = u16(b, base + 4)
        for (i in 0 until n) {
            val r = base + 12 + 16 * i
            val off = u32(b, r + 8).toInt(); val len = u32(b, r + 12).toInt()
            if (off < 0 || len < 0 || off.toLong() + len > b.size) continue
            tables[tag(b, r)] = off to len
        }
        // no outlines, no font
        if ("glyf" !in tables && "CFF " !in tables && "CFF2" !in tables) return null
        val names = tables["name"]?.let { (off, len) -> names(b, off, len) } ?: return null
        val family = (names[1] ?: names[16])?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val style = (names[2] ?: names[17])?.trim()?.takeIf { it.isNotEmpty() } ?: "Regular"
        var bold = false; var italic = false
        tables["OS/2"]?.let { (off, len) ->
            if (len >= 64) {
                bold = u16(b, off + 4) >= 600 || u16(b, off + 62) and 0x20 != 0
                italic = u16(b, off + 62) and 0x01 != 0
            }
        }
        tables["head"]?.let { (off, len) ->
            if (len >= 46) { val mac = u16(b, off + 44); bold = bold || mac and 1 != 0; italic = italic || mac and 2 != 0 }
        }
        val s = style.lowercase()
        if ("bold" in s || "black" in s || "heavy" in s) bold = true
        if ("italic" in s || "oblique" in s) italic = true
        return FontFace(family, style, bold, italic)
    }

    /** The font's names by name id, in English where it has several languages. */
    private fun names(b: ByteArray, off: Int, len: Int): Map<Int, String> {
        val count = u16(b, off + 2)
        val strings = off + u16(b, off + 4)
        val best = HashMap<Int, Pair<Int, String>>()
        for (i in 0 until count) {
            val r = off + 6 + 12 * i
            if (r + 12 > off + len) break
            val platform = u16(b, r); val encoding = u16(b, r + 2); val language = u16(b, r + 4)
            val id = u16(b, r + 6); val l = u16(b, r + 8); val o = strings + u16(b, r + 10)
            if (id !in setOf(1, 2, 16, 17) || o + l > b.size) continue
            val text = when {
                platform == 3 && (encoding == 1 || encoding == 10) || platform == 0 -> String(b, o, l, Charsets.UTF_16BE)
                platform == 1 && encoding == 0 -> String(b, o, l, Charsets.ISO_8859_1)
                else -> continue
            }
            // Windows US English first, then any Windows name, then the rest
            val rank = when {
                platform == 3 && language == 0x409 -> 3
                platform == 3 -> 2
                platform == 0 -> 1
                else -> 0
            }
            if ((best[id]?.first ?: -1) < rank) best[id] = rank to text.replace("\u0000", "")
        }
        return best.mapValues { it.value.second }
    }

    private fun tag(b: ByteArray, at: Int) = if (at + 4 > b.size) "" else String(b, at, 4, Charsets.ISO_8859_1)
    private fun u16(b: ByteArray, at: Int): Int = if (at + 2 > b.size) 0 else (b[at].toInt() and 0xFF shl 8) or (b[at + 1].toInt() and 0xFF)
    private fun u32(b: ByteArray, at: Int): Long = (u16(b, at).toLong() shl 16) or u16(b, at + 2).toLong()
}

/** A font the reader imported, as the reader's style sheet uses it: an [id] safe in CSS and up to four face files. */
data class CustomFont(val id: String, val name: String, val faces: List<Face>) {
    data class Face(val path: String, val bold: Boolean, val italic: Boolean)

    /** The `@font-face` rules for this family. */
    fun css(): String = buildString {
        for (f in faces) {
            append("@font-face{font-family:\"").append(id).append("\";src:url(").append(f.path).append(");")
            append("font-weight:").append(if (f.bold) "bold" else "normal").append(";")
            append("font-style:").append(if (f.italic) "italic" else "normal").append("}")
        }
    }

    companion object {
        /** The id a family goes by: the same on every phone, so a backup's choice of font finds it again. */
        fun idOf(family: String): String = "bwf" + family.lowercase().hashCode().toUInt().toString(16)

        /** Whether [path] can go into a CSS `url()` unquoted. Imported fonts are kept under names that always can. */
        fun safePath(path: String) = path.isNotEmpty() && path.all { it.isLetterOrDigit() || it in "/._-" }
    }
}
