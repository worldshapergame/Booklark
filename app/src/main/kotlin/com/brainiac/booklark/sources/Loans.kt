package com.brainiac.booklark.sources

import com.brainiac.booklark.core.sources.CatalogEntry
import com.brainiac.booklark.core.sources.CatalogException
import com.brainiac.booklark.core.sources.InternetArchive
import com.brainiac.booklark.data.LoanDao
import com.brainiac.booklark.data.LoanEntity
import kotlinx.coroutines.flow.Flow

/**
 * Books borrowed from the Internet Archive, kept at hand with the time each loan ends. Borrowing, returning and
 * reading happen on archive.org's own pages; Booklark keeps only the item's name, title and author.
 */
class Loans(private val dao: LoanDao, private val client: CatalogClient, private val clock: () -> Long = System::currentTimeMillis) {
    /** The loans, ending soonest first. */
    val all: Flow<List<LoanEntity>> = dao.all()

    suspend fun get(item: String): LoanEntity? = dao.get(item)

    /** What the Archive says of [item], when it is a book it can lend. */
    suspend fun item(item: String): CatalogEntry {
        val page = client.get(InternetArchive.itemUrl(item))
        return InternetArchive.parseLoanable(page.bytes)
            ?: throw CatalogException("This page isn't a book the Archive lends. Open the book's own page, then add it.")
    }

    /** Keeps [book] as borrowed for [length] from now (again, when it was already: the new loan replaces the old). */
    suspend fun add(book: CatalogEntry, length: Long): LoanEntity {
        val now = clock()
        val loan = LoanEntity(book.id, book.title, book.authors.joinToString(", ").ifBlank { null }, now, now + length)
        dao.put(loan)
        return loan
    }

    suspend fun remove(item: String) = dao.remove(item)
}
