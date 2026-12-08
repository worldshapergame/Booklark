package com.brainiac.booklark.ui.browser

import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import com.brainiac.booklark.core.sources.InternetArchive
import com.brainiac.booklark.data.LoanEntity
import com.brainiac.booklark.ui.sources.WebBookCover
import kotlinx.coroutines.delay
import java.util.Date

/** The time, again each minute, so loans say when they end and that they have. */
@Composable
fun minuteClock(): Long {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(60_000 - System.currentTimeMillis() % 60_000)
            value = System.currentTimeMillis()
        }
    }
    return now
}

/** When a loan ends, said briefly: the time for one ending within a day, else the date. */
fun loanCaption(context: Context, until: Long, now: Long): String = when {
    until <= now -> "Loan ended"
    until - now < DAY -> "Until " + DateFormat.getTimeFormat(context).format(Date(until))
    else -> "Until " + DateUtils.formatDateTime(context, until, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR)
}

private const val DAY = 24 * 60 * 60 * 1000L

/**
 * Books borrowed from the Internet Archive, at the top of the library: each with its cover and when its loan ends.
 * Tapping one opens it in archive.org's reader (or its page, to borrow it again, once the loan has ended); a long
 * press asks to take it off the list.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BorrowedRow(loans: List<LoanEntity>, now: Long, covers: ImageLoader?, onShelf: Boolean, onOpen: (LoanEntity) -> Unit, onRemove: (LoanEntity) -> Unit) {
    if (loans.isEmpty()) return
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp)) {
        Text(
            "Borrowed", Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            style = MaterialTheme.typography.titleMedium, color = if (onShelf) Color(0xFFF1E6CC) else MaterialTheme.colorScheme.onBackground,
        )
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            // loans going on, the one ending soonest first; then those that have ended
            items(loans.sortedWith(compareBy({ it.until <= now }, { it.until })), key = { it.item }) { loan ->
                val ended = loan.until <= now
                Column(Modifier.width(88.dp).combinedClickable(onLongClick = { onRemove(loan) }) { onOpen(loan) }) {
                    WebBookCover(
                        InternetArchive.coverOf(loan.item), loan.title, listOfNotNull(loan.authors), covers,
                        Modifier.fillMaxWidth().aspectRatio(0.7f).alpha(if (ended) 0.45f else 1f),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        loanCaption(context, loan.until, now), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                            ended -> if (onShelf) Color(0xFFFFB4A8) else MaterialTheme.colorScheme.error
                            onShelf -> Color(0xFFE9DCC4)
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    Text(
                        loan.title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall,
                        color = if (onShelf) Color(0xFFE9DCC4) else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
