package com.brainiac.booklark.translate

/** A piece of XHTML from [start] to [end]: text, a start tag, an end tag, or anything else (comment, CDATA, ...). */
internal class Token(
    val kind: Kind,
    val start: Int,
    val end: Int,
    /** An element's name without its prefix, in lower case ("svg" for "svg:svg"). */
    val name: String = "",
    /** Its name as written. */
    val qname: String = "",
    /** A start tag that is its own end ("<a id='p5'/>"). */
    val selfClosing: Boolean = false,
) {
    enum class Kind { TEXT, OPEN, CLOSE, OTHER }
}

/**
 * A run of XHTML ready for Bergamot's HTML mode, which keeps tags around the words they wrapped but writes them back
 * in its own way (`<br>`, attributes requoted). So each tag goes in as a stand-in carrying only its number
 * (`<b x="3">`, `<img x="5">` for one with no end) and comes back as it was written. An element that isn't to be
 * translated (a note's number, code, anything marked translate="no") goes in whole as one `<img>` stand-in, so
 * nothing of it moves. Text goes in with every character reference spelled out, as Bergamot reads only a few.
 * [plain] is the text alone.
 */
internal class Encoded(val html: String, val tags: List<String>, private val ends: Map<String, String>, val plain: String) {
    /**
     * Bergamot's [translation] of [html] with the tags put back as they were written: null when it can't be (a tag
     * that isn't one of ours, or markup that doesn't nest). What it left out that something may point to comes back
     * all the same (see [kept]).
     */
    fun decode(translation: String): String? = decodeTags(translation)?.let(::tidy)?.let(::kept)

    /**
     * [text] without a stop or comma Bergamot wrote twice beside a stand-in ("1. . Suo padre" for "1. His father"),
     * unless the run has one twice too (a spaced ellipsis).
     */
    private fun tidy(text: String): String =
        if (DOUBLED.containsMatchIn(plain)) text else DOUBLED.replace(text) { it.groupValues[1] }

    /**
     * [text] (this run translated) with what it lost put back: an element that went in whole (a note's number) or a
     * picture at the end, and an element carrying an id (where a link lands, a page's start) as an empty one at the
     * start. Only a link around words can't come back this way. [words]: [text] is the translation of [plain], which
     * has the words of elements that went in whole (code), so those aren't put back twice.
     */
    fun kept(text: String, words: Boolean = false): String {
        var before = ""
        var after = ""
        for (tag in tags) {
            if (text.contains(tag)) continue
            val tokens = Markup.tokens(tag)
            val first = tokens.firstOrNull()?.takeIf { it.kind == Token.Kind.OPEN } ?: continue
            when {
                first.name == "img" || first.name == "image" -> after += tag
                tokens.size > 1 -> if (!words || Markup.plain(tag).none(Char::isLetter)) after += tag
                ID.containsMatchIn(tag) ->
                    before += if (first.selfClosing || first.name in Markup.VOID) tag else tag.removeSuffix(">") + "></" + first.qname + ">"
            }
        }
        return before + text + after
    }

    private fun decodeTags(translation: String): String? {
        val out = StringBuilder(translation.length + tags.sumOf { it.length })
        for (t in Markup.tokens(translation)) {
            when (t.kind) {
                Token.Kind.TEXT -> out.append(translation, t.start, t.end)
                Token.Kind.OPEN -> {
                    val k = STAND_IN.find(translation.substring(t.start, t.end))?.groupValues?.get(1)?.toIntOrNull() ?: return null
                    out.append(tags.getOrNull(k) ?: return null)
                }
                Token.Kind.CLOSE -> out.append(ends[t.name] ?: return null)
                Token.Kind.OTHER -> return null
            }
        }
        return out.toString().takeIf(Markup::wellFormed)
    }

    private companion object {
        val STAND_IN = Regex("""\sx="(\d+)"""")
        val DOUBLED = Regex("""([.,;:])[ \u00A0]+\1(?![.,;:])""")
        val ID = Regex("""\sid\s*=\s*["']""")
    }
}

internal object Markup {
    /** Elements that never have an end tag in HTML. */
    val VOID = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "param", "source", "track", "wbr")

    fun tokens(s: String): List<Token> {
        val out = ArrayList<Token>()
        var i = 0
        val n = s.length
        while (i < n) {
            if (s[i] != '<') {
                val j = s.indexOf('<', i).let { if (it < 0) n else it }
                out += Token(Token.Kind.TEXT, i, j)
                i = j
                continue
            }
            val end = when {
                s.startsWith("<!--", i) -> s.indexOf("-->", i + 4).let { if (it < 0) n else it + 3 }
                s.startsWith("<![CDATA[", i) -> s.indexOf("]]>", i + 9).let { if (it < 0) n else it + 3 }
                s.startsWith("<!", i) -> declarationEnd(s, i)
                s.startsWith("<?", i) -> s.indexOf("?>", i + 2).let { if (it < 0) n else it + 2 }
                else -> -1
            }
            if (end >= 0) {
                out += Token(Token.Kind.OTHER, i, end)
                i = end
                continue
            }
            val closing = i + 1 < n && s[i + 1] == '/'
            val nameStart = if (closing) i + 2 else i + 1
            var j = nameStart
            while (j < n && (s[j].isLetterOrDigit() || s[j] == ':' || s[j] == '_' || s[j] == '-' || s[j] == '.')) j++
            if (j == nameStart || !(s[nameStart].isLetter() || s[nameStart] == '_' || s[nameStart] == ':')) {
                // a stray '<': text
                out += Token(Token.Kind.TEXT, i, i + 1)
                i++
                continue
            }
            val qname = s.substring(nameStart, j)
            val name = qname.substringAfterLast(':').lowercase()
            // to the '>' that ends the tag, past any in quoted attribute values
            var quote = 0.toChar()
            var k = j
            while (k < n) {
                val c = s[k]
                if (quote != 0.toChar()) {
                    if (c == quote) quote = 0.toChar()
                } else if (c == '"' || c == '\'') {
                    quote = c
                } else if (c == '>') {
                    break
                }
                k++
            }
            val tagEnd = if (k < n) k + 1 else n
            if (closing) {
                out += Token(Token.Kind.CLOSE, i, tagEnd, name, qname)
            } else {
                var b = k - 1
                while (b > j && s[b].isWhitespace()) b--
                out += Token(Token.Kind.OPEN, i, tagEnd, name, qname, selfClosing = b >= j && s[b] == '/')
            }
            i = tagEnd
        }
        return out
    }

    /** The end of a `<!...>` declaration, past an internal subset in brackets. */
    private fun declarationEnd(s: String, from: Int): Int {
        var depth = 0
        var quote = 0.toChar()
        for (k in from + 2 until s.length) {
            val c = s[k]
            when {
                quote != 0.toChar() -> if (c == quote) quote = 0.toChar()
                c == '"' || c == '\'' -> quote = c
                c == '[' -> depth++
                c == ']' -> depth--
                c == '>' && depth <= 0 -> return k + 1
            }
        }
        return s.length
    }

    /** Elements whose content is never translated, wherever they are. */
    val KEEP = setOf("code", "kbd", "samp", "var", "tt")

    /** A start tag marking its element as not to be translated. */
    val NO_TRANSLATE = Regex("""\stranslate\s*=\s*["']no["']|\sclass\s*=\s*["'][^"']*\bnotranslate\b""", RegexOption.IGNORE_CASE)

    /** [run] (XHTML with tags that nest within it) ready for Bergamot. */
    fun encode(run: String): Encoded {
        val html = StringBuilder(run.length)
        val plain = StringBuilder(run.length)
        val tags = ArrayList<String>()
        val ends = HashMap<String, String>()
        val tokens = tokens(run)
        var i = 0
        while (i < tokens.size) {
            val t = tokens[i++]
            when (t.kind) {
                Token.Kind.TEXT -> {
                    val text = decode(run.substring(t.start, t.end))
                    html.append(escape(text))
                    plain.append(text)
                }
                Token.Kind.OPEN -> {
                    val k = tags.size
                    val whole = kept(run, tokens, i - 1)
                    if (whole >= 0) {
                        tags += run.substring(t.start, tokens[whole].end)
                        html.append("<img x=\"").append(k).append("\">")
                        // code's words, not a note's number
                        plain(tags[k]).let { if (it.any(Char::isLetter)) plain.append(it) }
                        i = whole + 1
                        continue
                    }
                    tags += run.substring(t.start, t.end)
                    when {
                        t.name in VOID -> html.append('<').append(t.name).append(" x=\"").append(k).append("\">")
                        t.selfClosing -> html.append("<img x=\"").append(k).append("\">")
                        else -> {
                            html.append('<').append(t.name).append(" x=\"").append(k).append("\">")
                            ends.putIfAbsent(t.name, "</${t.qname}>")
                        }
                    }
                    if (t.name == "br") plain.append(' ')
                }
                Token.Kind.CLOSE -> html.append("</").append(t.name).append('>')
                Token.Kind.OTHER -> {}
            }
        }
        // what the stand-ins of void and self-closed tags end with, should Bergamot write one
        ends.putIfAbsent("img", "")
        for (v in VOID) ends.putIfAbsent(v, "")
        return Encoded(html.toString(), tags, ends, plain.toString())
    }

    /**
     * Where the element [tokens]`[at]` starts ends (its end tag's index), when it is to be kept whole: code, an element
     * marked translate="no", or one with no letters in it (a note's number, a picture); else -1.
     */
    private fun kept(run: String, tokens: List<Token>, at: Int): Int {
        val open = tokens[at]
        if (open.selfClosing || open.name in VOID) return -1
        var depth = 0
        var letters = false
        for (j in at + 1 until tokens.size) {
            val t = tokens[j]
            when (t.kind) {
                Token.Kind.OPEN -> if (!t.selfClosing && t.name !in VOID) depth++
                Token.Kind.CLOSE -> if (depth-- == 0) {
                    val keep = open.name in KEEP || NO_TRANSLATE.containsMatchIn(run.substring(open.start, open.end)) || !letters
                    return if (keep) j else -1
                }
                Token.Kind.TEXT -> if (!letters) letters = decode(run.substring(t.start, t.end)).any(Char::isLetter)
                Token.Kind.OTHER -> {}
            }
        }
        return -1
    }

    /** [html] with the ids taken off its start tags: for a copy of markup that is in the document already. */
    fun withoutIds(html: String): String {
        val out = StringBuilder(html.length)
        var at = 0
        for (t in tokens(html)) {
            if (t.kind != Token.Kind.OPEN) continue
            val tag = html.substring(t.start, t.end)
            val bare = ID_ATTRIBUTE.replace(tag, "")
            if (bare == tag) continue
            out.append(html, at, t.start).append(bare)
            at = t.end
        }
        return out.append(html, at, html.length).toString()
    }

    private val ID_ATTRIBUTE = Regex("""\s(?:xml:)?id\s*=\s*(?:"[^"]*"|'[^']*')""")

    /** The text of [run] without its tags, its character references spelled out. */
    fun plain(run: String): String = buildString {
        for (t in tokens(run)) {
            when {
                t.kind == Token.Kind.TEXT -> append(decode(run.substring(t.start, t.end)))
                t.kind == Token.Kind.OPEN && t.name == "br" -> append(' ')
            }
        }
    }

    /** Whether [s]'s tags nest, every '&' starts a reference and no '<' stands alone: XHTML that can be put back. */
    fun wellFormed(s: String): Boolean {
        val open = ArrayList<String>()
        for (t in tokens(s)) {
            when (t.kind) {
                Token.Kind.TEXT -> {
                    val text = s.substring(t.start, t.end)
                    if (text == "<") return false
                    var a = text.indexOf('&')
                    while (a >= 0) {
                        if (!REFERENCE.matchesAt(text, a)) return false
                        a = text.indexOf('&', a + 1)
                    }
                }
                Token.Kind.OPEN -> if (!t.selfClosing) open += t.qname
                Token.Kind.CLOSE -> if (open.removeLastOrNull() != t.qname) return false
                Token.Kind.OTHER -> {}
            }
        }
        return open.isEmpty()
    }

    private val REFERENCE = Regex("""&(#[0-9]+|#x[0-9a-fA-F]+|[A-Za-z][A-Za-z0-9]*);""")

    /** '&', '<' and '>' as references. */
    fun escape(text: String): String {
        if (text.none { it == '&' || it == '<' || it == '>' }) return text
        return buildString(text.length + 16) {
            for (c in text) when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                else -> append(c)
            }
        }
    }

    /** [text] with its character references (numbers, XML's five, HTML's common names) spelled out. */
    fun decode(text: String): String {
        if (text.indexOf('&') < 0) return text
        return REFERENCE.replace(text) { m ->
            val body = m.groupValues[1]
            when {
                body.startsWith("#x") -> body.substring(2).toIntOrNull(16)?.let(::character)
                body.startsWith("#") -> body.substring(1).toIntOrNull()?.let(::character)
                else -> ENTITIES[body]?.let { String(Character.toChars(it)) }
            } ?: m.value
        }
    }

    private fun character(code: Int): String? =
        if (Character.isValidCodePoint(code) && code != 0) String(Character.toChars(code)) else null

    /** HTML's named characters a book may use: XHTML 1.1's DTD declares them all, so EPUBs do use them. */
    private val ENTITIES: Map<String, Int> = buildMap {
        put("amp", 38); put("lt", 60); put("gt", 62); put("quot", 34); put("apos", 39)
        // ISO 8859-1, 160 to 255 in order
        """nbsp iexcl cent pound curren yen brvbar sect uml copy ordf laquo not shy reg macr deg plusmn sup2 sup3 acute
           micro para middot cedil sup1 ordm raquo frac14 frac12 frac34 iquest Agrave Aacute Acirc Atilde Auml Aring
           AElig Ccedil Egrave Eacute Ecirc Euml Igrave Iacute Icirc Iuml ETH Ntilde Ograve Oacute Ocirc Otilde Ouml
           times Oslash Ugrave Uacute Ucirc Uuml Yacute THORN szlig agrave aacute acirc atilde auml aring aelig ccedil
           egrave eacute ecirc euml igrave iacute icirc iuml eth ntilde ograve oacute ocirc otilde ouml divide oslash
           ugrave uacute ucirc uuml yacute thorn yuml""".trim().split(Regex("\\s+")).forEachIndexed { i, name -> put(name, 160 + i) }
        val more = mapOf(
            "OElig" to 338, "oelig" to 339, "Scaron" to 352, "scaron" to 353, "Yuml" to 376, "fnof" to 402,
            "circ" to 710, "tilde" to 732, "ensp" to 8194, "emsp" to 8195, "thinsp" to 8201, "zwnj" to 8204,
            "zwj" to 8205, "lrm" to 8206, "rlm" to 8207, "ndash" to 8211, "mdash" to 8212, "lsquo" to 8216,
            "rsquo" to 8217, "sbquo" to 8218, "ldquo" to 8220, "rdquo" to 8221, "bdquo" to 8222, "dagger" to 8224,
            "Dagger" to 8225, "bull" to 8226, "hellip" to 8230, "permil" to 8240, "prime" to 8242, "Prime" to 8243,
            "lsaquo" to 8249, "rsaquo" to 8250, "oline" to 8254, "frasl" to 8260, "euro" to 8364, "trade" to 8482,
            "larr" to 8592, "uarr" to 8593, "rarr" to 8594, "darr" to 8595, "harr" to 8596, "minus" to 8722,
            "infin" to 8734, "asymp" to 8776, "ne" to 8800, "le" to 8804, "ge" to 8805,
        )
        putAll(more)
    }
}
