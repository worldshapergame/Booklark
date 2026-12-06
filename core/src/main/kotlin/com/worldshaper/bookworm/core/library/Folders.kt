package com.worldshaper.bookworm.core.library

/** One folder of the library. Folders nest without limit; a null parent is the library's top level. */
data class FolderNode(val id: Long, val parentId: Long?, val name: String)

/** Why a folder move is refused. */
enum class MoveProblem { INTO_ITSELF, INTO_ITS_OWN_SUBFOLDER, MISSING }

/**
 * The rules of the folder tree, kept apart from storage so they can be tested on their own:
 * the path to a folder (breadcrumbs), what may move where, whole subtrees, and names that never clash.
 */
class FolderTree(folders: Collection<FolderNode>) {
    private val byId = folders.associateBy { it.id }
    private val children: Map<Long?, List<FolderNode>> = folders.groupBy { it.parentId }

    operator fun get(id: Long): FolderNode? = byId[id]

    /** Direct subfolders of [parent] (null: the top level), in natural name order. */
    fun childrenOf(parent: Long?): List<FolderNode> =
        children[parent].orEmpty().sortedWith(compareBy(NaturalOrder) { it.name })

    /** The folders from the top level down to [id] inclusive (the breadcrumb trail). Cycles in bad data stop the walk. */
    fun pathTo(id: Long?): List<FolderNode> {
        val out = ArrayList<FolderNode>()
        val seen = HashSet<Long>()
        var cur = id?.let { byId[it] }
        while (cur != null && seen.add(cur.id)) {
            out.add(cur)
            cur = cur.parentId?.let { byId[it] }
        }
        return out.asReversed()
    }

    /** True when [id] is [ancestor] or lies anywhere below it. */
    fun isWithin(id: Long, ancestor: Long): Boolean = pathTo(id).any { it.id == ancestor }

    /** Checks moving folder [id] into [newParent] (null: the top level). Null means the move is fine. */
    fun checkMove(id: Long, newParent: Long?): MoveProblem? {
        if (byId[id] == null) return MoveProblem.MISSING
        if (newParent == null) return null
        if (byId[newParent] == null) return MoveProblem.MISSING
        if (newParent == id) return MoveProblem.INTO_ITSELF
        if (isWithin(newParent, id)) return MoveProblem.INTO_ITS_OWN_SUBFOLDER
        return null
    }

    /** [id] and every folder below it, parents before children (the order to create; reverse it to delete). */
    fun subtree(id: Long): List<Long> {
        val out = ArrayList<Long>()
        val queue = ArrayDeque<Long>().apply { add(id) }
        val seen = HashSet<Long>()
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (!seen.add(cur)) continue
            out.add(cur)
            children[cur]?.forEach { queue.add(it.id) }
        }
        return out
    }

    /** A name for a new or renamed folder in [parent] that no sibling uses yet (ignoring [except]). */
    fun freeName(parent: Long?, desired: String, except: Long? = null): String =
        uniqueName(cleanName(desired), children[parent].orEmpty().filter { it.id != except }.map { it.name })

    companion object {
        const val MAX_NAME = 120

        /** Trims, folds runs of white space and removes characters that make no sense in a folder name. */
        fun cleanName(name: String): String {
            val s = name.replace(Regex("[\\u0000-\\u001f/\\\\]"), " ").replace(Regex("\\s+"), " ").trim()
            return (if (s.isEmpty()) "New folder" else s).take(MAX_NAME).trim()
        }

        /** [desired], or "desired (2)", "desired (3)"... whichever is free among [taken] (case-insensitive). */
        fun uniqueName(desired: String, taken: Collection<String>): String {
            val lower = taken.mapTo(HashSet()) { it.lowercase() }
            if (desired.lowercase() !in lower) return desired
            val base = Regex("^(.*) \\((\\d+)\\)$").matchEntire(desired)?.groupValues?.get(1) ?: desired
            var n = 2
            while ("$base ($n)".lowercase() in lower) n++
            return "$base ($n)"
        }
    }
}

/**
 * The folders to create when a folder from the device is imported with its subfolders, and where each file goes.
 * Paths are relative to the imported folder, with '/' between parts; the imported folder itself becomes [rootName].
 */
class FolderImportPlan(rootName: String, files: List<String>) {
    /** Folder paths to create, parents first. The first is the root (a single-element path). */
    val folders: List<List<String>>
    /** For each input file (same order): the folder path it goes into. */
    val targets: List<List<String>>

    init {
        val root = FolderTree.cleanName(rootName)
        val made = LinkedHashSet<List<String>>()
        made.add(listOf(root))
        targets = files.map { path ->
            val parts = path.split('/').filter { it.isNotBlank() && it != "." }
            val dirs = parts.dropLast(1).map(FolderTree::cleanName)
            var cur = listOf(root)
            for (d in dirs) { cur = cur + d; made.add(cur) }
            cur
        }
        folders = made.toList()
    }
}
