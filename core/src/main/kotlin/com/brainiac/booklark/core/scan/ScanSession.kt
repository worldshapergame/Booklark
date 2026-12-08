package com.brainiac.booklark.core.scan

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A book being scanned, or one scanned (to which pages can be added): its photos in the order of their pages, each
 * with how it is made into its page (or two), and what the book is to be called, where it goes and which language
 * it is in.
 */
@Serializable
data class ScanSession(
    val language: String? = null,
    /** The title typed in; empty: suggested from the first page. */
    val title: String = "",
    /** The library folder the book goes in (null: the top). */
    val folder: Long? = null,
    /** The book made from it, once it is made. */
    val book: Long? = null,
    val photos: List<ScanPhoto> = emptyList(),
    private val next: Int = 1,
    val version: Int = VERSION,
) {
    /** This with another photo at the end, kept in the file [file]. */
    fun added(file: String, focal: Float? = null): ScanSession =
        copy(photos = photos + ScanPhoto(next, file, focal = focal), next = next + 1)

    /** The photo [id]. */
    operator fun get(id: Int): ScanPhoto? = photos.firstOrNull { it.id == id }

    fun removed(id: Int) = copy(photos = photos.filterNot { it.id == id })

    /** This with photo [id] moved to place [to] among them. */
    fun moved(id: Int, to: Int): ScanSession {
        val p = this[id] ?: return this
        val rest = photos.filterNot { it.id == id }.toMutableList()
        rest.add(to.coerceIn(0, rest.size), p)
        return copy(photos = rest)
    }

    /**
     * This with photo [id] changed by [change]: made again (a new [ScanPhoto.rev]), unless the change made no
     * difference to its pages.
     */
    fun changed(id: Int, change: (ScanPhoto) -> ScanPhoto): ScanSession = copy(photos = photos.map { p ->
        if (p.id != id) p else {
            val c = change(p)
            if (c.copy(rev = p.rev, pages = p.pages) == p) p else c.copy(rev = p.rev + 1, pages = 0)
        }
    })

    /**
     * This with photo [id] made into [pages] pages at its revision [rev] (if it is still at it), [flattened] if it
     * was bent and made flat.
     */
    fun made(id: Int, rev: Int, pages: Int, quad: List<Float>?, bent: Boolean, flattened: Boolean = false): ScanSession = copy(photos = photos.map { p ->
        if (p.id != id || p.rev != rev) p
        else p.copy(pages = pages, quad = p.quad ?: quad, found = if (p.quad == null) quad != null else p.found, bent = p.bent ?: bent, flat = flattened)
    })

    /** This with photo [id] to be made again as it is (the flattener came, say). */
    fun again(id: Int): ScanSession = copy(photos = photos.map { p -> if (p.id == id) p.copy(rev = p.rev + 1, pages = 0) else p })

    /** The photos of pages that curve, made without being flattened (the flattener wasn't here). */
    val curved: List<ScanPhoto> get() = photos.filter { it.bent == true && it.pages > 0 && !it.flat }

    /** Every page of the book, in order: each photo's revision and which of its pages. */
    val pages: List<Triple<ScanPhoto, Int, Int>> get() = photos.flatMap { p -> (0 until p.pages).map { Triple(p, p.rev, it) } }

    /** Whether every photo has been made into its pages. */
    val ready: Boolean get() = photos.isNotEmpty() && photos.all { it.pages > 0 }

    fun toJson(): String = JSON.encodeToString(serializer(), this)

    companion object {
        const val VERSION = 1
        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun fromJson(text: String): ScanSession? = runCatching { JSON.decodeFromString(serializer(), text) }.getOrNull()
            ?.takeIf { it.version == VERSION }
    }
}

/**
 * A photo of a page (or of two, a spread), kept in the file [file] of its scan, and how it is made into its pages:
 * its corners in it (x, y of the top left, top right, bottom right and bottom left; null: found), whether it [bent]
 * (null: as found), turned by [turn] quarters, cleaned or as it was, split into two pages or not. [rev] goes up each
 * time any of that changes, so its pages are made (and read) again; [pages] is how many it made at [rev] (0: not yet).
 */
@Serializable
data class ScanPhoto(
    val id: Int,
    val file: String,
    val quad: List<Float>? = null,
    /** Whether [quad] was found rather than set by hand. */
    val found: Boolean = false,
    val bent: Boolean? = null,
    val turn: Int = 0,
    val clean: Boolean = true,
    val split: Split = Split.AUTO,
    /** The camera's focal length in the photo's pixels, when it said. */
    val focal: Float? = null,
    /** Whether its page was made flat (it was [bent], and the flattener was here). */
    val flat: Boolean = false,
    val rev: Int = 0,
    val pages: Int = 0,
) {
    enum class Split { AUTO, ONE, TWO }

    /** The file one of its pages, made at [rev], is kept in. */
    fun pageFile(page: Int) = "$id.$rev.$page.jpg"

    /** The file the text read on one of its pages, made at [rev], is kept in. */
    fun textFile(page: Int) = "$id.$rev.$page.json"
}
