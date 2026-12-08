package com.brainiac.booklark.vision

/**
 * Makes a photo of a page into the page itself, as it goes into a scanned book: the page found in the photo (or where
 * the reader put its corners), straightened, flattened when it bends and a [Flattener] is at hand, turned upright, its
 * light evened out so the paper is white, and split in two when it is a spread of two pages.
 */
object PagePrep {
    /** Whether a photo is split into two pages: when it looks like a spread, never, or always. */
    enum class Split { AUTO, ONE, TWO }

    class Options(
        /** The page's corners in the photo; null: found. */
        val quad: Quad? = null,
        /** Whether the page bends towards a book's spine; null: as found. */
        val bent: Boolean? = null,
        /** Quarter turns clockwise to stand it upright. */
        val turn: Int = 0,
        /** Even out the light (white paper), or keep the photo's own colours. */
        val clean: Boolean = true,
        val split: Split = Split.AUTO,
        /** The camera's focal length in the photo's pixels, when known: the page's shape comes out truer. */
        val focal: Float? = null,
        /** How large the page is made, at most, on its longer side. */
        val maxSide: Int = MAX_SIDE,
    )

    /**
     * What a photo made: its [pages] (one, or two for a spread), the [quad] taken for the page (null: none was found
     * and the whole photo is used), whether it [bent] and whether it was [flattened].
     */
    class Prepared(val pages: List<Raster>, val quad: Quad?, val bent: Boolean, val flattened: Boolean)

    fun prepare(photo: Raster, options: Options = Options(), flattener: Flattener? = null): Prepared {
        var quad = options.quad
        var bent = options.bent ?: false
        if (quad == null) {
            val found = PageFinder.find(photo)
            if (found != null) {
                quad = PageFinder.refine(photo, found.quad)
                if (options.bent == null) bent = found.bent
            }
        }
        val straight = if (quad != null) {
            val (w, h) = PageFinder.flatSize(quad, photo.width, photo.height, options.focal, options.maxSide)
            photo.warped(quad, w, h)
        } else {
            photo.fitted(options.maxSide, options.maxSide)
        }
        val flat = if (bent && flattener != null) flattener.flatten(straight, options.maxSide) else straight
        val upright = if (Math.floorMod(options.turn, 4) == 0) flat else flat.turned(options.turn)
        val page = if (options.clean) Cleanup.evenLight(upright) else upright
        val pages = when (options.split) {
            Split.AUTO -> Cleanup.pages(page)
            Split.ONE -> listOf(page)
            Split.TWO -> {
                val x = Cleanup.gutter(page) ?: (page.width / 2)
                listOf(page.cropped(0, 0, x, page.height), page.cropped(x, 0, page.width - x, page.height))
            }
        }
        return Prepared(pages, quad, bent, bent && flattener != null)
    }

    /** As large as pages are made: about 270 dots an inch for A4, as sharp as most phones' photos of a page are. */
    const val MAX_SIDE = 2400
}
