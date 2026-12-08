package com.brainiac.booklark.audiobook

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * Where audiobooks are saved once made: the phone's Downloads (the default), or a folder chosen with Android's folder
 * picker. Below Android 10, Downloads needs leave to write to the phone's shared storage; without it they stay
 * inside Booklark (where Save a copy can still put them anywhere).
 */
class AudiobookPlace(private val context: Context) {
    private val prefs = context.getSharedPreferences("audiobook-place", Context.MODE_PRIVATE)
    private val _folder = MutableStateFlow(prefs.getString(FOLDER, null)?.let(Uri::parse))

    /** The folder chosen (a tree from Android's folder picker), or null for Downloads. */
    val folder: StateFlow<Uri?> = _folder

    /** Downloads when [tree] is null, else that folder, keeping the leave to write there. */
    fun choose(tree: Uri?) {
        val old = _folder.value
        val rw = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        if (tree != null) context.contentResolver.takePersistableUriPermission(tree, rw)
        if (old != null && old != tree) runCatching { context.contentResolver.releasePersistableUriPermission(old, rw) }
        prefs.edit().putString(FOLDER, tree?.toString()).apply()
        _folder.value = tree
    }

    /** What to call where they go: "Downloads", or the chosen folder's name. Asks the folder's app, so not on the main thread. */
    fun name(tree: Uri? = folder.value): String = if (tree == null) DOWNLOADS else runCatching {
        val doc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        context.contentResolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: "the folder you chose"

    /** Saving to Downloads needs leave first (Android 9 and older) and doesn't have it yet. */
    val needsLeave: Boolean get() = folder.value == null && Build.VERSION.SDK_INT < 29 &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED

    /** A copy put where audiobooks go: its address there, and what that place is called. */
    data class Saved(val uri: Uri, val place: String)

    /**
     * Copies [file] to where audiobooks go, named [name]. If the chosen folder can't be written to (its leave was
     * taken back, or it is on a card that was taken out), to Downloads instead; null when neither can have it.
     */
    fun save(file: File, name: String): Saved? {
        folder.value?.let { tree ->
            runCatching { toFolder(tree, file, name) }
                .onFailure { Log.w(TAG, "the audiobook couldn't be saved to the folder chosen", it) }
                .getOrNull()?.let { return Saved(it, name(tree)) }
        }
        return runCatching { toDownloads(file, name) }
            .onFailure { Log.w(TAG, "the audiobook couldn't be saved to Downloads", it) }
            .getOrNull()?.let { Saved(it, DOWNLOADS) }
    }

    private fun toFolder(tree: Uri, file: File, name: String): Uri {
        val resolver = context.contentResolver
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val doc = DocumentsContract.createDocument(resolver, parent, typeOf(name), name) ?: error("the folder made no file")
        try {
            copy(file, doc)
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, doc) }
            throw e
        }
        return doc
    }

    private fun toDownloads(file: File, name: String): Uri {
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, typeOf(name))
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                ?: error("Downloads took no file")
            try {
                copy(file, uri)
                resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            }
            return uri
        }
        check(!needsLeave) { "no leave to write to Downloads" }
        @Suppress("DEPRECATION")
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).apply { mkdirs() }
        val target = unique(dir, name)
        try {
            file.copyTo(target)
        } catch (e: Exception) {
            target.delete()
            throw e
        }
        MediaScannerConnection.scanFile(context, arrayOf(target.path), null, null)
        return Uri.fromFile(target)
    }

    private fun copy(file: File, to: Uri) {
        val out = context.contentResolver.openOutputStream(to, "w") ?: error("$to couldn't be written")
        out.use { o -> file.inputStream().use { it.copyTo(o, 1 shl 16) } }
    }

    companion object {
        const val DOWNLOADS = "Downloads"
        private const val FOLDER = "folder"
        private const val TAG = "AudiobookPlace"

        /**
         * The type a file named [name] is given where it is saved: the one its ending says, so the folder's app keeps
         * the name as it is (given another, it would add that type's ending: "Book.m4b.m4a").
         */
        fun typeOf(name: String): String =
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

        /** [name] in [dir], or "name (2).ext" and on when it is taken. */
        fun unique(dir: File, name: String): File {
            var f = File(dir, name)
            var n = 2
            val base = name.substringBeforeLast('.')
            val ext = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
            while (f.exists()) f = File(dir, "$base (${n++})$ext")
            return f
        }
    }
}
