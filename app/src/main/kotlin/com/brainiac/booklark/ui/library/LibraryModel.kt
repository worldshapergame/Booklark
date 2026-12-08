package com.brainiac.booklark.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.brainiac.booklark.AppGraph
import com.brainiac.booklark.core.library.MoveProblem
import com.brainiac.booklark.core.library.NaturalOrder
import com.brainiac.booklark.data.AppSettings
import com.brainiac.booklark.data.BookEntity
import com.brainiac.booklark.data.BookStatus
import com.brainiac.booklark.data.CoverMode
import com.brainiac.booklark.data.FolderEntity
import com.brainiac.booklark.data.Library
import com.brainiac.booklark.data.LibrarySort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.Normalizer

/** Something on a shelf: a folder or a book. */
sealed interface ShelfItem {
    val key: ItemKey

    data class Folder(val folder: FolderEntity, val count: Int, val subfolders: Int, val peek: List<BookEntity>) : ShelfItem {
        override val key = ItemKey.FolderKey(folder.id)
    }

    data class Book(val book: BookEntity, val where: String? = null) : ShelfItem {
        override val key = ItemKey.BookKey(book.id)
    }
}

sealed interface ItemKey {
    data class FolderKey(val id: Long) : ItemKey
    data class BookKey(val id: Long) : ItemKey
}

data class LibraryUi(
    val folder: Long? = null,
    val path: List<FolderEntity> = emptyList(),
    val items: List<ShelfItem> = emptyList(),
    val reading: List<BookEntity> = emptyList(),
    val query: String = "",
    val selection: Set<ItemKey> = emptySet(),
    val settings: AppSettings = AppSettings(),
    val library: Library = Library.EMPTY,
    val loaded: Boolean = false,
)

class LibraryModel(private val graph: AppGraph) : ViewModel() {
    private val folder = MutableStateFlow<Long?>(null)
    private val query = MutableStateFlow("")
    private val selection = MutableStateFlow<Set<ItemKey>>(emptySet())
    val message = MutableStateFlow<String?>(null)

    val ui: StateFlow<LibraryUi> = combine(graph.library.library, graph.settings.settings, folder, query, selection) { lib, s, f, q, sel ->
        val current = f?.takeIf { lib.tree[it] != null }
        LibraryUi(
            folder = current,
            path = lib.tree.pathTo(current).mapNotNull { n -> lib.folders.firstOrNull { it.id == n.id } },
            items = if (q.isBlank()) itemsIn(lib, current, s.librarySort) else search(lib, q),
            reading = if (current == null && q.isBlank()) lib.books.filter { it.status == BookStatus.READING }
                .sortedByDescending { it.lastOpened ?: 0L }.take(12) else emptyList(),
            query = q, selection = sel.filterTo(HashSet()) { k -> exists(lib, k) }, settings = s, library = lib, loaded = true,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, LibraryUi())

    /**
     * Books whose file isn't on this phone (the library came back from Google's backup without book files): marked on
     * their covers, and tapping one asks for the file. Looked at again whenever the library changes.
     */
    val missing: StateFlow<Set<Long>> = graph.library.library
        .map { lib -> lib.books.filterNot { graph.storage.hasFile(it) }.map { it.id }.toSet() }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    private fun exists(lib: Library, k: ItemKey) = when (k) {
        is ItemKey.FolderKey -> lib.tree[k.id] != null
        is ItemKey.BookKey -> lib.books.any { it.id == k.id }
    }

    private fun itemsIn(lib: Library, f: Long?, sort: LibrarySort): List<ShelfItem> {
        val folders = lib.tree.childrenOf(f).map { n ->
            ShelfItem.Folder(lib.folders.first { it.id == n.id }, lib.booksWithin(n.id).size, lib.tree.subtree(n.id).size - 1, lib.peek(n.id))
        }
        return folders + sortBooks(lib.booksIn(f), sort).map { ShelfItem.Book(it) }
    }

    private fun search(lib: Library, q: String): List<ShelfItem> {
        val needle = fold(q.trim())
        return lib.books.filter { b ->
            listOfNotNull(b.title, b.author, b.series, b.originalName).any { fold(it).contains(needle) }
        }.sortedWith(compareBy(NaturalOrder) { NaturalOrder.titleKey(it.title) }).map { b ->
            ShelfItem.Book(b, lib.tree.pathTo(b.folderId).joinToString(" › ") { it.name }.ifEmpty { null })
        }
    }

    fun open(f: Long?) { folder.value = f; selection.value = emptySet() }
    fun up(): Boolean {
        val cur = ui.value.path
        if (cur.isEmpty()) return false
        open(cur.getOrNull(cur.size - 2)?.id)
        return true
    }
    fun setQuery(q: String) { query.value = q }

    fun toggle(k: ItemKey) = selection.update { if (k in it) it - k else it + k }
    fun select(k: ItemKey) = selection.update { it + k }
    fun selectAll() { selection.value = ui.value.items.map { it.key }.toSet() }
    fun clearSelection() { selection.value = emptySet() }

    fun newFolder(name: String) = viewModelScope.launch { graph.library.createFolder(ui.value.folder, name) }
    fun renameFolder(id: Long, name: String) = viewModelScope.launch { graph.library.renameFolder(id, name) }

    /** Moves [keys] (books and folders) into [target]; reports folders that cannot go there. */
    fun move(keys: Collection<ItemKey>, target: Long?) = viewModelScope.launch {
        val books = keys.filterIsInstance<ItemKey.BookKey>().map { it.id }
        val folders = keys.filterIsInstance<ItemKey.FolderKey>().map { it.id }
        if (books.isNotEmpty()) graph.library.moveBooks(books, target)
        val problems = if (folders.isNotEmpty()) graph.library.moveFolders(folders, target) else emptyList()
        if (problems.any { it.second == MoveProblem.INTO_ITS_OWN_SUBFOLDER || it.second == MoveProblem.INTO_ITSELF })
            message.value = "A folder can't go inside itself"
        selection.value = emptySet()
    }

    fun delete(keys: Collection<ItemKey>, withBooks: Boolean) = viewModelScope.launch {
        graph.library.deleteBooks(keys.filterIsInstance<ItemKey.BookKey>().map { it.id })
        graph.library.deleteFolders(keys.filterIsInstance<ItemKey.FolderKey>().map { it.id }, keepBooks = !withBooks)
        selection.value = emptySet()
    }

    fun setFavorite(keys: Collection<ItemKey>, fav: Boolean) = viewModelScope.launch {
        graph.library.setFavorite(keys.filterIsInstance<ItemKey.BookKey>().map { it.id }, fav)
    }

    fun setStatus(keys: Collection<ItemKey>, status: Int) = viewModelScope.launch {
        graph.library.setStatus(keys.filterIsInstance<ItemKey.BookKey>().map { it.id }, status)
    }

    fun setCoverMode(keys: Collection<ItemKey>, mode: CoverMode?) = viewModelScope.launch {
        graph.library.setCoverMode(keys.filterIsInstance<ItemKey.BookKey>().map { it.id }, mode)
        selection.value = emptySet()
    }

    fun usePageAsCover(book: Long, page: Int) = viewModelScope.launch {
        runCatching { graph.library.usePageAsCover(book, page) }
            .onFailure { message.value = "Couldn't make a cover from that page" }
        selection.value = emptySet()
    }

    companion object {
        private val marks = Regex("\\p{Mn}+")
        fun fold(s: String) = marks.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase()

        fun sortBooks(books: List<BookEntity>, sort: LibrarySort): List<BookEntity> = when (sort) {
            LibrarySort.RECENT -> books.sortedWith(compareByDescending<BookEntity> { it.lastOpened ?: 0L }.thenByDescending { it.added })
            LibrarySort.TITLE -> books.sortedWith(compareBy(NaturalOrder) { NaturalOrder.titleKey(it.title) })
            LibrarySort.AUTHOR -> books.sortedWith(compareBy<BookEntity, String>(NaturalOrder) { it.author ?: "￿" }
                .thenBy(NaturalOrder) { it.series ?: "" }.thenBy { it.seriesIndex ?: 0f }.thenBy(NaturalOrder) { NaturalOrder.titleKey(it.title) })
            LibrarySort.ADDED -> books.sortedByDescending { it.added }
            LibrarySort.PROGRESS -> books.sortedWith(compareByDescending<BookEntity> { if (it.status == BookStatus.FINISHED) -1f else it.progress }.thenByDescending { it.lastOpened ?: 0L })
        }
    }
}
