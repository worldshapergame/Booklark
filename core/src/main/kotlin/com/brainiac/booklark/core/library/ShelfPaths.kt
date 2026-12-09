package com.brainiac.booklark.core.library

import java.util.Locale

/** A book as it is laid out in a folder of the phone: its [id], the library [folder] it is in, its name and file type. */
data class ShelvedBook(val id: Long, val folder: Long?, val title: String, val author: String?, val extension: String)

/**
 * Where each book's file goes when the library is kept in a folder other apps see (the Files app, a computer): each
 * library folder a folder of its own, each book named "Title - Author.epub". Names keep what file systems allow
 * (FAT on memory cards included) and never clash, folders' names among folders and books' among books, without
 * regard to case. The same library always gives the same paths, so a book is moved only when it was moved, renamed
 * or its folder was.
 */
object ShelfPaths {
    /** The path, under the folder chosen, of each book in [books] by id, with "/" between folders. */
    fun of(books: List<ShelvedBook>, tree: FolderTree): Map<Long, String> {
        // folders: each one's name made safe and set apart from its siblings', in id order (the oldest keeps its name)
        val folderPaths = HashMap<Long, String>()
        fun pathOf(id: Long): String = folderPaths.getOrPut(id) {
            tree.pathTo(id).joinToString("/") { node -> folderName(tree, node) }
        }
        val out = HashMap<Long, String>()
        val taken = HashMap<String, HashSet<String>>()
        for (b in books.sortedBy { it.id }) {
            val dir = b.folder?.takeIf { tree[it] != null }?.let(::pathOf).orEmpty()
            val ext = b.extension.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }.take(8)
            val stem = safe(listOfNotNull(b.title.trim().ifEmpty { null } ?: "Untitled", b.author?.trim()?.ifEmpty { null }).joinToString(" - "), 120)
            val names = taken.getOrPut(dir.lowercase(Locale.ROOT)) { HashSet() }
            var name = if (ext.isEmpty()) stem else "$stem.$ext"
            var n = 2
            while (!names.add(name.lowercase(Locale.ROOT))) {
                name = if (ext.isEmpty()) "$stem ($n)" else "$stem ($n).$ext"
                n++
            }
            out[b.id] = if (dir.isEmpty()) name else "$dir/$name"
        }
        return out
    }

    private fun folderName(tree: FolderTree, node: FolderNode): String {
        // siblings in id order: a later one with the same name gets " (2)"
        val siblings = tree.childrenOf(node.parentId).sortedBy { it.id }
        val seen = HashSet<String>()
        for (s in siblings) {
            val base = safe(s.name, 80).ifEmpty { "Folder" }
            var name = base
            var n = 2
            while (!seen.add(name.lowercase(Locale.ROOT))) name = "$base (${n++})"
            if (s.id == node.id) return name
        }
        return safe(node.name, 80).ifEmpty { "Folder" }
    }

    /** [text] as a file name: characters file systems refuse put as spaces or dashes, no dots or spaces at the ends. */
    fun safe(text: String, max: Int): String {
        val b = StringBuilder()
        for (c in text) {
            b.append(
                when {
                    c.code < 32 || c.code == 127 -> ' '
                    c == '/' || c == '\\' || c == '|' -> '-'
                    c == ':' -> '-'
                    c == '*' || c == '?' || c == '"' || c == '<' || c == '>' -> ' '
                    else -> c
                },
            )
        }
        var s = b.toString().replace(Regex("\\s+"), " ").trim().trim('.', ' ')
        if (s.length > max) s = s.take(max).trimEnd('.', ' ')
        // names Windows keeps for itself (a phone's files are often copied to one)
        if (s.substringBefore('.').uppercase(Locale.ROOT) in RESERVED) s = "_$s"
        return s
    }

    private val RESERVED = setOf("CON", "PRN", "AUX", "NUL") + (1..9).flatMap { listOf("COM$it", "LPT$it") }
}
