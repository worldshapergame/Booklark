package com.brainiac.booklark.core.reading

import kotlin.math.roundToInt

/**
 * A reading theme: the colour of the page and of the type. [textured] themes lay the page on paper with fibres;
 * [dark] themes turn fixed-layout pages (PDF, comics) light-on-dark as well.
 */
enum class ReaderTheme(val label: String, val paper: Int, val ink: Int, val dark: Boolean, val textured: Boolean = false) {
    DAY("Day", 0xFFFBF8F1.toInt(), 0xFF1E1B16.toInt(), false),
    SEPIA("Sepia", 0xFFF2E5C6.toInt(), 0xFF46382A.toInt(), false),
    PAPER("Paper", 0xFFF1E6CC.toInt(), 0xFF2A2119.toInt(), false, textured = true),
    DUSK("Dusk", 0xFF3B3E42.toInt(), 0xFFD8D3C8.toInt(), true),
    NIGHT("Night", 0xFF1D1A17.toInt(), 0xFFBDB29E.toInt(), true),
    BLACK("Black", 0xFF000000.toInt(), 0xFF9C9A96.toInt(), true),
}

/** The typeface for reflowable books. [BOOK] keeps the publisher's choice. */
enum class ReaderFont(val label: String, val css: String?) {
    BOOK("Book's own", null),
    SERIF("Serif", "serif"),
    SANS("Sans", "sans-serif"),
    MONO("Mono", "monospace"),
}

/** How reflowable text is set. Sizes are in points; spacing in percent of the type size. */
data class TypeSettings(
    val font: ReaderFont = ReaderFont.BOOK,
    val size: Int = 17,
    val lineSpacing: Int = 140,
    val paragraphSpacing: Int = 0,
    val indent: Boolean = true,
    val justify: Boolean = true,
    val hyphenate: Boolean = true,
    /** Keep the book's own styles (fonts, sizes, spacing) where the reader's settings don't override them. */
    val bookStyles: Boolean = true,
    /** An imported font ([CustomFont.id]) used instead of [font], while it is there. */
    val customFont: String? = null,
) {
    companion object {
        const val MIN_SIZE = 10
        const val MAX_SIZE = 40
        val LINE_SPACINGS = 100..220
    }
}

/** The style sheet MuPDF lays reflowable books out with, on top of (or instead of) the book's own. */
object ReaderCss {
    /** The style sheet; [custom] is the imported font [TypeSettings.customFont] names, when it is there. */
    fun build(type: TypeSettings, theme: ReaderTheme, custom: CustomFont? = null): String = buildString {
        val chosen = custom?.takeIf { it.id == type.customFont && it.faces.isNotEmpty() && it.faces.all { f -> CustomFont.safePath(f.path) } }
        chosen?.let { append(it.css()) }
        val family = chosen?.let { "\"${it.id}\",serif" } ?: type.font.css
        // the page area is sized by the reader, so MuPDF's own page margins go
        append("@page{margin:0 !important}")
        append("html,body{margin:0 !important;padding:0 !important;background:transparent !important}")
        // the theme's ink wins over any colours the book sets, so every theme stays readable
        append("*{color:").append(css(theme.ink)).append(" !important;background-color:transparent !important}")
        append("body{")
        family?.let { append("font-family:").append(it).append(" !important;") }
        append("line-height:").append(type.lineSpacing / 100f).append(" !important;")
        append("}")
        family?.let { append("p,li,div,span,blockquote,td,a{font-family:").append(it).append(" !important}") }
        append("p,li,dd,blockquote{line-height:").append(type.lineSpacing / 100f).append(" !important}")
        val align = if (type.justify) "justify" else "left"
        append("p{text-align:").append(align).append(" !important;")
        append("hyphens:").append(if (type.hyphenate) "auto" else "manual").append(";")
        append("margin-top:0 !important;margin-bottom:").append(type.paragraphSpacing / 100f).append("em !important;")
        append("text-indent:").append(if (type.indent) "1.4em" else "0").append(" !important}")
        // headings and centred lines keep their own alignment
        append("h1,h2,h3,h4,h5,h6{text-indent:0 !important;hyphens:manual}")
        append("img,svg{max-width:100% !important}")
        // a book translated side by side: each translation under its original, in a softer ink
        // (what is inside it too, as the theme's ink is given to every element above)
        append("span.").append(TRANSLATION_CLASS).append(",span.").append(TRANSLATION_CLASS).append(" *{color:")
            .append(css(mix(theme.ink, theme.paper, 0.62f))).append(" !important}")
    }

    /** The class of the translation under each passage of a book translated side by side. */
    const val TRANSLATION_CLASS = "booklark-tr"

    /** `#rrggbb` for an ARGB colour. */
    fun css(argb: Int): String = "#%06x".format(argb and 0xFFFFFF)

    /** [a] and [b] mixed, [share] of [a]. */
    fun mix(a: Int, b: Int, share: Float): Int {
        fun ch(shift: Int) = ((a shr shift and 0xFF) * share + (b shr shift and 0xFF) * (1 - share)).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}

/**
 * Recolours fixed-layout pages for a theme as a 4×5 colour matrix (Android's layout: rows R, G, B, A; columns
 * r, g, b, a, offset in 0..255). Light themes map white to the theme's paper and black to its ink. Dark themes
 * first invert lightness while keeping hue, so black type turns light and coloured diagrams keep their colours,
 * then map onto the theme. Pictures are put back untouched by the caller, so photos stay natural.
 */
object PageTone {
    private const val LR = 0.2126f
    private const val LG = 0.7152f
    private const val LB = 0.0722f

    /** The matrix for [theme], or null when the page is shown as it is. */
    fun matrix(theme: ReaderTheme): FloatArray? = if (theme == ReaderTheme.DAY) null else matrix(theme.paper, theme.ink, theme.dark)

    fun matrix(paper: Int, ink: Int, invert: Boolean): FloatArray {
        val m = FloatArray(20)
        for (c in 0..2) {
            val shift = 16 - 8 * c
            val p = (paper shr shift and 0xFF).toFloat()
            val i = (ink shr shift and 0xFF).toFloat()
            val row = c * 5
            if (!invert) {
                // c' = ink + c·(paper − ink)/255: white → paper, black → ink
                m[row + c] = (p - i) / 255f
                m[row + 4] = i
            } else {
                // lightness inverted (c − 2L + 255), then white → paper and black → ink: c' = ink + k·(c − 2L)
                val k = (i - p) / 255f
                m[row] = k * (-2f * LR); m[row + 1] = k * (-2f * LG); m[row + 2] = k * (-2f * LB)
                m[row + c] += k
                m[row + 4] = i
            }
        }
        m[18] = 1f // alpha unchanged
        return m
    }

    /** Applies [m] to one opaque ARGB pixel, as Android's colour filter would. */
    fun apply(m: FloatArray, argb: Int): Int {
        val r = (argb shr 16 and 0xFF).toFloat(); val g = (argb shr 8 and 0xFF).toFloat(); val b = (argb and 0xFF).toFloat()
        val a = (argb ushr 24).toFloat()
        fun ch(row: Int) = (m[row] * r + m[row + 1] * g + m[row + 2] * b + m[row + 3] * a + m[row + 4]).roundToInt().coerceIn(0, 255)
        return (ch(15) shl 24) or (ch(0) shl 16) or (ch(5) shl 8) or ch(10)
    }
}

/** Tells photographs (kept natural in dark themes) from scanned text and line art (recoloured with the page). */
object PagePicture {
    /**
     * [samples] are opaque ARGB pixels taken across one picture. A picture is a photo when it is colourful, or
     * when much of it is mid-tone grey (paper scans and drawings are mostly paper with a little dark ink).
     */
    fun isPhoto(samples: IntArray): Boolean {
        if (samples.isEmpty()) return false
        var colourful = 0; var mid = 0
        for (c in samples) {
            val r = c shr 16 and 0xFF; val g = c shr 8 and 0xFF; val b = c and 0xFF
            val max = maxOf(r, g, b); val min = minOf(r, g, b)
            if (max > 40 && (max - min) * 255 / max > 60) colourful++
            val l = (r * 299 + g * 587 + b * 114) / 1000
            if (l in 50..205) mid++
        }
        return colourful * 100 / samples.size > 20 || mid * 100 / samples.size > 40
    }
}

/** What a tap on the page does, by where it lands. */
enum class TapAction { BACK, FORWARD, MENU }

/** Ways of dividing the page into tap zones. */
enum class TapLayout(val label: String) {
    SIDES("Left goes back, right goes on"),
    FORWARD("Both sides go on"),
    TOP_BOTTOM("Top goes back, bottom goes on");

    /** The action for a tap at ([x], [y]) on a page [w]×[h]; the middle always opens the menu. */
    fun action(x: Float, y: Float, w: Float, h: Float): TapAction = when (this) {
        SIDES -> when { x < w / 3 -> TapAction.BACK; x > w * 2 / 3 -> TapAction.FORWARD; else -> TapAction.MENU }
        FORWARD -> if (x < w / 3 || x > w * 2 / 3) TapAction.FORWARD else TapAction.MENU
        TOP_BOTTOM -> when { y < h / 3 -> TapAction.BACK; y > h * 2 / 3 -> TapAction.FORWARD; else -> TapAction.MENU }
    }
}
