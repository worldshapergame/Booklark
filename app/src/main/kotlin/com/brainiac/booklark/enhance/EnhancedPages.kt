package com.brainiac.booklark.enhance

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * What was made of a book's pages with one model, kept in [dir]: for each page done, a small list of its pictures made
 * larger ("p12.json") and their files beside it ("p12-0.jpg"). A page done with nothing worth enhancing has an empty
 * list, so it isn't looked at again.
 */
class EnhancedPages(val dir: File) {
    /** A picture made larger: the original's size in pixels, where it is drawn on the page ([at]), and its copy. */
    @Serializable
    data class Picture(val w: Int, val h: Int, val at: List<Float>, val file: String)

    @Serializable
    data class Page(val pictures: List<Picture>)

    private fun manifest(index: Int) = File(dir, "p$index.json")

    /** Page [index] as it was done, or null when it hasn't been (or its files are gone). */
    fun page(index: Int): Page? {
        val f = manifest(index)
        if (!f.isFile) return null
        val page = runCatching { JSON.decodeFromString(Page.serializer(), f.readText()) }.getOrNull()
        if (page == null || page.pictures.any { !File(dir, it.file).isFile || it.at.size != 6 }) {
            forget(index)
            return null
        }
        // used now: kept longest when room is made
        f.setLastModified(System.currentTimeMillis())
        return page
    }

    fun done(index: Int): Boolean = manifest(index).isFile

    /** Where page [index]'s [n]th picture made larger goes. */
    fun file(index: Int, n: Int, ext: String): File {
        dir.mkdirs()
        return File(dir, "p$index-$n.$ext")
    }

    /** Records page [index] done, once its pictures' files are written. */
    fun save(index: Int, page: Page) {
        dir.mkdirs()
        val tmp = File(dir, "p$index.json.tmp")
        tmp.writeText(JSON.encodeToString(Page.serializer(), page))
        if (!tmp.renameTo(manifest(index))) { tmp.delete(); error("couldn't record page ${index + 1}") }
        // pictures of an earlier go at this page no longer listed
        val kept = page.pictures.map { it.file }.toSet()
        dir.listFiles { f -> f.name.startsWith("p$index-") && f.name !in kept }?.forEach { it.delete() }
    }

    /** Forgets page [index]: its list first, so a page half gone is never drawn. */
    fun forget(index: Int) {
        manifest(index).delete()
        dir.listFiles { f -> f.name.startsWith("p$index-") }?.forEach { it.delete() }
    }

    /** The room the pages done take. */
    fun size(): Long = dir.listFiles()?.sumOf { it.length() } ?: 0L

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }
        private val PAGE = Regex("""p(\d+)(?:-\d+\.[\w.]+|\.json(?:\.tmp)?)""")

        /**
         * Keeps everything under [root] (a folder a book, a folder a model in each) within [limit] bytes: the pages used
         * longest ago go first, whatever book they are of, except those [keep] says (the pages being read now).
         */
        fun trim(root: File, limit: Long, keep: (dir: File, page: Int) -> Boolean = { _, _ -> false }) {
            class Group(val dir: File, val page: Int) {
                val files = ArrayList<File>()
                var used = 0L
                var size = 0L
            }
            val groups = HashMap<Pair<String, Int>, Group>()
            val books = root.listFiles { f -> f.isDirectory } ?: return
            for (book in books) for (dir in book.listFiles { f -> f.isDirectory }.orEmpty()) {
                for (f in dir.listFiles().orEmpty()) {
                    val m = PAGE.matchEntire(f.name) ?: continue
                    val page = m.groupValues[1].toInt()
                    val g = groups.getOrPut(dir.path to page) { Group(dir, page) }
                    g.files += f
                    g.size += f.length()
                    // a page's list says when it was last used; a picture without one counts as old
                    if (f.name.endsWith(".json")) g.used = f.lastModified()
                }
            }
            var total = groups.values.sumOf { it.size }
            if (total <= limit) return
            for (g in groups.values.sortedBy { it.used }) {
                if (total <= limit) break
                if (keep(g.dir, g.page)) continue
                g.files.sortedBy { if (it.name.endsWith(".json")) 0 else 1 }.forEach { it.delete() }
                total -= g.size
            }
            // folders left empty
            for (book in books) {
                book.listFiles { f -> f.isDirectory }?.forEach { if (it.list()?.isEmpty() == true) it.delete() }
                if (book.list()?.isEmpty() == true) book.delete()
            }
        }
    }
}
