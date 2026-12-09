package com.brainiac.booklark.audiobook

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.content.FileProvider
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.brainiac.booklark.translation.Translations
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import java.io.File
import java.io.InputStream
import java.util.UUID

/**
 * What to make: pages [from] until [until] of [book] (its chapters [chapters] of the [pages] it has, when chosen by
 * chapter, of the [chapterCount] in its contents), as a video or as an audiobook; [part] names them when not the whole book. With [target], it is heard
 * translated into that language, or with [bilingual] each paragraph in its own language and then translated.
 */
data class AudiobookRequest(
    val book: Long, val title: String, val from: Int, val until: Int, val video: Boolean, val part: String?,
    val target: String? = null, val bilingual: Boolean = false, val chapters: IntRange? = null, val chapterCount: Int = 0, val pages: Int = 0,
)

/**
 * How an audiobook heard translated into [target] is named: "(Spanish)", or with [bilingual] "(English and Spanish)"
 * when the book's language [from] is known and "(with Spanish)" when it isn't.
 */
fun languageLabel(target: String, bilingual: Boolean, from: String?): String {
    val to = Translations.name(target)
    return when {
        !bilingual -> "($to)"
        from != null -> "(${Translations.name(from)} and $to)"
        else -> "(with $to)"
    }
}

/** An audiobook being made, or waiting its turn, or one that couldn't be. */
data class AudiobookJob(
    val id: UUID, val title: String, val video: Boolean, val state: State,
    val progress: Float = 0f, val heardMs: Long = 0, val chapter: String? = null, val message: String? = null,
    /** What is being got ready before it is read: the book being translated, say. */
    val stage: String? = null,
) {
    enum class State { WAITING, MAKING, FAILED }
}

/**
 * The audiobooks made and those being made, by [AudiobookWorker], one at a time, in the background, with their
 * progress in a notification. Each is made inside Booklark, then saved where [place] says (Downloads unless another
 * folder was chosen); a note inside Booklark says what it is and where it went.
 */
class Audiobooks(private val context: Context) {
    val dir = File(context.filesDir, FOLDER)
    val place = AudiobookPlace(context)
    private val version = MutableStateFlow(0)
    private val work by lazy { WorkManager.getInstance(context) }

    /** Those made, the latest first. */
    val made: Flow<List<Audiobook>> = version.map { list() }.flowOn(Dispatchers.IO)

    /** Those waiting, being made, or that failed and are still to be looked at. */
    val jobs: Flow<List<AudiobookJob>> by lazy {
        combine(work.getWorkInfosByTagFlow(TAG), dismissed) { infos, gone ->
            infos.filter { it.id.toString() !in gone }.mapNotNull(::job).sortedBy { it.state != AudiobookJob.State.MAKING }
        }
    }

    /** Those made whose file is still there (one deleted from Downloads by hand is no longer listed). */
    fun list(): List<Audiobook> =
        dir.listFiles { f -> f.name.endsWith(NOTE) }.orEmpty()
            .mapNotNull { n -> runCatching { Audiobook.fromJson(n.readText()) }.getOrNull()?.takeIf(::exists) }
            .sortedByDescending { it.made }

    /** Its file inside Booklark: where it is made, and where those made before audiobooks were saved elsewhere stay. */
    fun file(a: Audiobook) = File(dir, a.name)

    /** Where it is: a file, or the address Downloads or the folder's app gave it. */
    fun uri(a: Audiobook): Uri = a.uri?.let(Uri::parse) ?: Uri.fromFile(file(a))

    /** An address other apps can open it by (to play, share or upload it). */
    fun shared(a: Audiobook): Uri {
        val u = uri(a)
        return if (u.scheme == "file") FileProvider.getUriForFile(context, context.packageName + ".files", File(u.path!!)) else u
    }

    fun open(a: Audiobook): InputStream? = uri(a).let { u ->
        if (u.scheme == "file") File(u.path!!).inputStream() else context.contentResolver.openInputStream(u)
    }

    fun exists(a: Audiobook): Boolean {
        val u = uri(a)
        if (u.scheme == "file") return File(u.path!!).isFile
        return runCatching {
            context.contentResolver.query(u, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { it.moveToFirst() } ?: false
        }.getOrDefault(false)
    }

    /** Deletes it where it was saved, and its note. */
    fun delete(a: Audiobook) {
        val u = uri(a)
        runCatching {
            when {
                u.scheme == "file" -> File(u.path!!).delete()
                DocumentsContract.isDocumentUri(context, u) -> DocumentsContract.deleteDocument(context.contentResolver, u)
                else -> context.contentResolver.delete(u, null, null)
            }
        }.onFailure { Log.w("Audiobooks", "$u couldn't be deleted", it) }
        file(a).delete()
        File(dir, a.name + NOTE).delete()
        changed()
    }

    /** One more was made (or the folder changed some other way). */
    fun changed() { version.value++ }

    /** Makes [r] in the background, after those already waiting. */
    fun make(r: AudiobookRequest): UUID {
        val request = OneTimeWorkRequestBuilder<AudiobookWorker>()
            .setInputData(workDataOf(
                AudiobookWorker.BOOK to r.book, AudiobookWorker.TITLE to r.title, AudiobookWorker.FROM to r.from,
                AudiobookWorker.UNTIL to r.until, AudiobookWorker.VIDEO to r.video, AudiobookWorker.PART to r.part,
                AudiobookWorker.TARGET to r.target, AudiobookWorker.BILINGUAL to r.bilingual,
                AudiobookWorker.FIRST_CHAPTER to (r.chapters?.first ?: -1), AudiobookWorker.LAST_CHAPTER to (r.chapters?.last ?: -1),
                AudiobookWorker.PAGES to r.pages, AudiobookWorker.CHAPTER_COUNT to r.chapterCount,
            ))
            .addTag(TAG)
            // what it is, for the list of those waiting (a request's own data isn't shown until it runs)
            .addTag(TITLE_TAG + r.title + (r.part?.let { ": $it" } ?: "") + (r.target?.let { " " + languageLabel(it, r.bilingual, null) } ?: ""))
            .apply { if (r.video) addTag(VIDEO_TAG) }
            .build()
        work.enqueueUniqueWork("$TAG-${request.id}", ExistingWorkPolicy.KEEP, request)
        return request.id
    }

    fun stop(id: UUID) { work.cancelWorkById(id) }

    private val seen = context.getSharedPreferences("audiobooks", Context.MODE_PRIVATE)
    private val dismissed = MutableStateFlow(seen.getStringSet(DISMISSED, emptySet()).orEmpty())

    /** A job that failed has been looked at: it is no longer listed. */
    fun dismiss(id: UUID) {
        val now = dismissed.value + id.toString()
        seen.edit().putStringSet(DISMISSED, now).apply()
        dismissed.value = now
    }

    private fun job(info: WorkInfo): AudiobookJob? {
        val title = info.tags.firstOrNull { it.startsWith(TITLE_TAG) }?.removePrefix(TITLE_TAG) ?: ""
        val video = VIDEO_TAG in info.tags
        val p = info.progress
        return when (info.state) {
            WorkInfo.State.RUNNING -> AudiobookJob(
                info.id, title, video,
                if (p.getBoolean(AudiobookWorker.WAITING, true)) AudiobookJob.State.WAITING else AudiobookJob.State.MAKING,
                p.getFloat(AudiobookWorker.PROGRESS, 0f), p.getLong(AudiobookWorker.HEARD, 0), p.getString(AudiobookWorker.CHAPTER),
                stage = p.getString(AudiobookWorker.STAGE),
            )
            WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> AudiobookJob(info.id, title, video, AudiobookJob.State.WAITING)
            WorkInfo.State.FAILED -> AudiobookJob(info.id, title, video, AudiobookJob.State.FAILED, message = info.outputData.getString(AudiobookWorker.MESSAGE))
            else -> null
        }
    }

    companion object {
        const val FOLDER = "audiobooks"
        const val NOTE = ".json"
        const val TAG = "audiobook"
        private const val TITLE_TAG = "audiobook-title:"
        private const val VIDEO_TAG = "audiobook-video"
        private const val DISMISSED = "dismissed"

        /** One at a time: two voices at once would each go at half the speed, and use twice the memory. */
        val one = Mutex()

        /** A file name for [title]: its letters and digits, and when it was made. */
        fun fileName(title: String, video: Boolean, now: Long = System.currentTimeMillis()): String {
            val base = title.replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim().take(60).replace(' ', '-').ifEmpty { "Audiobook" }
            return "$base-${now / 1000}.${if (video) "mp4" else "m4b"}"
        }
    }
}
