package com.brainiac.booklark.voices

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/**
 * A file of a model: where it goes in the model's folder, how big it is and what its SHA-256 is. [from] is where it
 * comes from when that isn't the pack's base followed by [path] (a model made of files kept in several places).
 */
data class ModelFile(val path: String, val size: Long, val sha256: String, val from: String? = null)

/**
 * A model downloaded on first use: its files are fetched from [base] (a fixed revision, so they never change under
 * the app) and each is checked against its [ModelFile.sha256] before it is kept.
 */
data class ModelPack(
    val id: String,
    val name: String,
    val base: String,
    val files: List<ModelFile>,
    /** The licence of the model's weights, as its SPDX-like name, and the file of [files] that holds its text. */
    val licence: String,
    val licenceFile: String,
) {
    val size: Long get() = files.sumOf { it.size }
}

object Packs {
    private const val SUPERTONIC_REVISION = "724fb5abbf5502583fb520898d45929e62f02c0b"

    /** Supertone's Supertonic 3: 31 languages, ten voices, about 400 MB (OpenRAIL-M). */
    val SUPERTONIC_3 = ModelPack(
        id = "supertonic-3",
        name = "Supertonic 3",
        base = "https://huggingface.co/Supertone/supertonic-3/resolve/$SUPERTONIC_REVISION/",
        licence = "OpenRAIL-M",
        licenceFile = "LICENSE",
        files = listOf(
            ModelFile("LICENSE", 15007, "0d944a9110fed9a9602d60e0423a272903e7bd21ab060490774efc77c2275e9f"),
            ModelFile("onnx/tts.json", 8253, "42078d3aef1cd43ab43021f3c54f47d2d75ceb4e75f627f118890128b06a0d09"),
            ModelFile("onnx/unicode_indexer.json", 277676, "9bf7346e43883a81f8645c81224f786d43c5b57f3641f6e7671a7d6c493cb24f"),
            ModelFile("onnx/duration_predictor.onnx", 3700147, "c3eb91414d5ff8a7a239b7fe9e34e7e2bf8a8140d8375ffb14718b1c639325db"),
            ModelFile("onnx/text_encoder.onnx", 36416150, "c7befd5ea8c3119769e8a6c1486c4edc6a3bc8365c67621c881bbb774b9902ff"),
            ModelFile("onnx/vector_estimator.onnx", 256534781, "883ac868ea0275ef0e991524dc64f16b3c0376efd7c320af6b53f5b780d7c61c"),
            ModelFile("onnx/vocoder.onnx", 101424195, "085de76dd8e8d5836d6ca66826601f615939218f90e519f70ee8a36ed2a4c4ba"),
            ModelFile("voice_styles/F1.json", 292046, "bbdec6ee00231c2c742ad05483df5334cab3b52fda3ba38e6a07059c4563dbc2"),
            ModelFile("voice_styles/F2.json", 292423, "7c722c6a72707b1a77f035d67f0d1351ba187738e06f7683e8c72b1df3477fc6"),
            ModelFile("voice_styles/F3.json", 290794, "12f6ef2573baa2defa1128069cb59f203e3ab67c92af77b42df8a0e3a2f7c6ab"),
            ModelFile("voice_styles/F4.json", 291808, "c2fa764c1225a76dfc3e2c73e8aa4f70d9ee48793860eb34c295fff01c2e032b"),
            ModelFile("voice_styles/F5.json", 291479, "45966e73316415626cf41a7d1c6f3b4c70dbc1ba2bee5c1978ef0ce33244fc8d"),
            ModelFile("voice_styles/M1.json", 291748, "e35604687f5d23694b8e91593a93eec0e4eca6c0b02bb8ed69139ab2ea6b0a5b"),
            ModelFile("voice_styles/M2.json", 292055, "b76cbf62bac707c710cf0ae5aba5e31eea1a6339a9734bfae33ab98499534a50"),
            ModelFile("voice_styles/M3.json", 290198, "ea1ac35ccb91b0d7ecad533a2fbd0eec10c91513d8951e3b25fbba99954e159b"),
            ModelFile("voice_styles/M4.json", 291522, "ca8eefad4fcd989c9379032ff3e50738adc547eeb5e221b82593a6d7b3bac303"),
            ModelFile("voice_styles/M5.json", 291469, "dd22b92740314321f8ae11c5e87f8dd60d060f15dd3a632b5adf77f471f77af2"),
        ),
    )
}

/**
 * A model couldn't be fetched: [message] says why in plain words. [lasting] when trying again soon won't help (the
 * file comes down damaged, the phone is full, the server says it isn't there).
 */
class ModelDownloadException(message: String, cause: Throwable? = null, val lasting: Boolean = false) : IOException(message, cause)

/**
 * Fetches [ModelPack]s into folders of their own. A download that stops (no connection, the app closed) goes on from
 * where it got to next time; a file whose checksum is wrong is thrown away and fetched again from the start once.
 * Only a model whose every file was checked counts as installed.
 */
class ModelDownloader(private val client: OkHttpClient) {
    /** Whether [pack] is fully in [dir] (checked when it was fetched). */
    fun installed(pack: ModelPack, dir: File): Boolean {
        val marker = File(dir, MARKER)
        if (!marker.isFile || marker.readText().trim() != stamp(pack)) return false
        return pack.files.all { File(dir, it.path).length() == it.size }
    }

    /** How many bytes of [pack] are already in [dir], fetched or partly fetched. */
    fun present(pack: ModelPack, dir: File): Long = pack.files.sumOf { f ->
        val done = File(dir, f.path)
        if (done.length() == f.size) f.size else File(dir, f.path + PART).length().coerceAtMost(f.size)
    }

    /**
     * Fetches what of [pack] isn't in [dir] yet; [progress] hears the bytes there so far out of the whole. Throws
     * [ModelDownloadException] when it can't, keeping what it has for next time.
     */
    suspend fun fetch(pack: ModelPack, dir: File, progress: (done: Long, total: Long) -> Unit = { _, _ -> }) = withContext(Dispatchers.IO) {
        if (installed(pack, dir)) { progress(pack.size, pack.size); return@withContext }
        dir.mkdirs()
        File(dir, MARKER).delete()
        var before = 0L
        for (f in pack.files) {
            val target = File(dir, f.path)
            if (target.length() == f.size && sha256(target) == f.sha256) { before += f.size; progress(before, pack.size); continue }
            var tries = 0
            while (true) {
                coroutineContext.ensureActive()
                val part = File(dir, f.path + PART)
                download(f.from ?: (pack.base + f.path), part, f.size) { got -> progress(before + got, pack.size) }
                if (sha256(part) == f.sha256) {
                    target.delete()
                    if (!part.renameTo(target)) throw ModelDownloadException("Couldn't save ${f.path}", lasting = true)
                    break
                }
                part.delete()
                if (++tries >= 2) throw ModelDownloadException("${pack.name} came down damaged (${f.path}); try again later", lasting = true)
            }
            before += f.size
        }
        File(dir, MARKER).writeText(stamp(pack))
        progress(pack.size, pack.size)
    }

    /** Removes [pack] from [dir], fetched or partly fetched. */
    fun delete(dir: File) { dir.deleteRecursively() }

    private suspend fun download(url: String, part: File, size: Long, got: (Long) -> Unit) {
        part.parentFile?.mkdirs()
        var have = part.length()
        if (have > size) { part.delete(); have = 0 }
        if (have == size) { got(have); return }
        val request = Request.Builder().url(url).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
        try {
            client.newCall(request).execute().use { response ->
                if (response.code == 416) { part.delete(); throw ModelDownloadException("The download was out of step; it starts again") }
                if (!response.isSuccessful) {
                    throw ModelDownloadException("The model's server answered ${response.code}", lasting = response.code in 400..499 && response.code != 408 && response.code != 429)
                }
                // a server that ignores the range sends the whole file again
                val append = have > 0 && response.code == 206
                if (!append) have = 0
                val body = response.body
                RandomAccessFile(part, "rw").use { out ->
                    out.setLength(have)
                    out.seek(have)
                    val buf = ByteArray(1 shl 16)
                    body.byteStream().use { input ->
                        var lastTold = 0L
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            if (have + n > size) throw ModelDownloadException("The model's server sent more than expected")
                            try {
                                out.write(buf, 0, n)
                            } catch (e: IOException) {
                                throw ModelDownloadException("The phone is out of space", e, lasting = true)
                            }
                            have += n
                            if (have - lastTold >= (1 shl 20)) { got(have); lastTold = have }
                        }
                    }
                }
                got(have)
                if (have != size) throw ModelDownloadException("The download stopped before the end; it goes on next time")
            }
        } catch (e: ModelDownloadException) {
            throw e
        } catch (e: IOException) {
            throw ModelDownloadException("No connection to the model's server", e)
        }
    }

    companion object {
        const val MARKER = ".complete"
        private const val PART = ".part"

        private fun stamp(pack: ModelPack) = pack.base + "\n" + pack.files.joinToString("\n") { "${it.path} ${it.sha256}" }

        fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(1 shl 16)
                while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
