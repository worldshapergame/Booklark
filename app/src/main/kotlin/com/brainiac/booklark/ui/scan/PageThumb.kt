package com.brainiac.booklark.ui.scan

import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.brainiac.booklark.scan.Scanner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Loads a page's (or photo's) picture, no larger than about [maxSide] pixels on its longer side. */
fun interface Pictures {
    suspend fun load(file: File, maxSide: Int): ImageBitmap?
}

private val kept = LruCache<String, ImageBitmap>(48)

/** The pictures of a scan, read from their files (a page's file is never written again: a page made anew is another). */
val LocalPictures = staticCompositionLocalOf<Pictures> {
    Pictures { file, maxSide ->
        val key = "${file.path}@$maxSide"
        kept.get(key) ?: withContext(Dispatchers.IO) {
            runCatching { Scanner.bitmap(file, maxSide).first.asImageBitmap() }.getOrNull()
        }?.also { kept.put(key, it) }
    }
}

/** A page's picture, fitted in [modifier]'s box; blank until it is read. */
@Composable
internal fun PageThumb(file: File?, modifier: Modifier = Modifier, maxSide: Int = 400, description: String? = null) {
    val pictures = LocalPictures.current
    val picture by produceState<ImageBitmap?>(null, file, maxSide) { value = file?.let { pictures.load(it, maxSide) } }
    Box(modifier) {
        picture?.let {
            Image(it, description, Modifier.matchParentSize(), contentScale = ContentScale.Fit, filterQuality = FilterQuality.Medium)
        } ?: Box(Modifier.matchParentSize().background(MaterialTheme.colorScheme.surfaceVariant))
    }
}
