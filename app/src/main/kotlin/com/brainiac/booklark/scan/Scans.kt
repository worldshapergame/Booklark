package com.brainiac.booklark.scan

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.brainiac.booklark.core.scan.ScanSession
import com.brainiac.booklark.speech.Recognition
import com.brainiac.booklark.speech.VoiceModels
import com.brainiac.booklark.vision.OcrPacks
import com.brainiac.booklark.voices.ModelPack
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.io.File

/** Scanning books: where scans are kept, the photos made into pages, and the job making a scan into a book. */
class Scans(context: Context, root: File, val models: VoiceModels, private val recognition: Recognition) {
    val store = ScanStore(root)
    val scanner = Scanner(models)
    private val work by lazy { WorkManager.getInstance(context) }

    /** A book being made from a scan, as far as it has got. */
    data class Making(val title: String, val book: Long?, val phase: String, val page: Int, val pages: Int)

    /** The models making [session]'s book needs that aren't here yet. */
    fun missing(session: ScanSession): List<ModelPack> = session.language?.let(recognition::missing).orEmpty()

    /** What [language] needs downloaded, in all. */
    fun missing(language: String): List<ModelPack> = recognition.missing(language)

    val flattenerMissing: Boolean get() = !models.installed(OcrPacks.FLATTEN)

    /**
     * Makes the scan in [dir] into its book (or the book it was made from, again with its pages added), in the
     * background; downloading what recognises its text first, over Wi-Fi only when [wifiOnly].
     */
    fun make(dir: File, title: String, wifiOnly: Boolean) {
        val request = OneTimeWorkRequestBuilder<ScanWorker>()
            .setInputData(workDataOf(ScanWorker.DIR to dir.name, ScanWorker.TITLE to title, ScanWorker.WIFI to wifiOnly))
            .addTag(TAG)
            .build()
        work.enqueueUniqueWork("$TAG:${dir.name}", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    /** The books being made from scans now (none where WorkManager isn't started, as in screenshot tests). */
    fun making(): Flow<List<Making>> = if (!WorkManager.isInitialized()) flowOf(emptyList()) else work.getWorkInfosByTagFlow(TAG).map { infos ->
        infos.filter { !it.state.isFinished }.map { i ->
            Making(
                title = i.progress.getString(ScanWorker.TITLE) ?: "the scan",
                book = i.progress.getLong(ScanWorker.BOOK, -1L).takeIf { it >= 0 },
                phase = i.progress.getString(ScanWorker.PHASE) ?: ScanWorker.WAITING,
                page = i.progress.getInt(ScanWorker.PAGE, 0),
                pages = i.progress.getInt(ScanWorker.PAGES, 0),
            )
        }
    }

    companion object {
        const val TAG = "scan"
    }
}
