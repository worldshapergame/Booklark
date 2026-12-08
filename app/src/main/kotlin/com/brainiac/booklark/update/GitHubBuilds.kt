package com.brainiac.booklark.update

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest

/** A build of the app CI published: its version, the commit it was built from, and its APK (with the APK's SHA-256). */
data class Build(
    val versionCode: Long,
    val versionName: String,
    val commit: String,
    val apk: Asset,
    val sha256: String,
) {
    /** A file in a release, by its id for GitHub's API. */
    data class Asset(val id: Long, val name: String, val size: Long)
}

/** Why there's no build to be had; [message] says it for the person, with what to do. */
class UpdateException(val reason: Reason, message: String, cause: Throwable? = null) : IOException(message, cause) {
    enum class Reason { BAD_TOKEN, NO_ACCESS, NO_BUILD, WAIT, OFFLINE, BROKEN }
}

/**
 * The app's builds on GitHub: the newest is the "latest" pre-release that CI refreshes on every push to main, with
 * the APK and a note (`booklark.json`) giving its version, commit and SHA-256. The repository is private, so every
 * request carries the person's token; a file's download is sent on to GitHub's file host, which is asked without it.
 */
class GitHubBuilds(
    http: OkHttpClient,
    private val repository: String,
    private val api: String = "https://api.github.com",
) {
    // redirects are followed by hand, so the token never goes to another host
    private val http = http.newBuilder().followRedirects(false).followSslRedirects(false).build()

    /** The newest build, or why it can't be had. */
    fun newest(token: String): Build {
        val release = get("$api/repos/$repository/releases/tags/$TAG", token).use { r ->
            if (!r.isSuccessful) throw failure(r)
            JSONObject(r.body.string())
        }
        val assets = release.optJSONArray("assets") ?: throw UpdateException(UpdateException.Reason.NO_BUILD, "The newest build has no files yet")
        fun asset(name: String) = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.optString("name") == name }
            ?.let { Build.Asset(it.getLong("id"), name, it.optLong("size")) }
        val note = asset(NOTE) ?: throw UpdateException(UpdateException.Reason.NO_BUILD, "The newest build doesn't say its version: it was made before builds could update themselves")
        val apk = asset(APK) ?: throw UpdateException(UpdateException.Reason.NO_BUILD, "The newest build has no APK")
        val about = JSONObject(fetch(note, token).use { it.body.string() })
        val sha = about.optString("sha256").lowercase()
        if (about.optLong("versionCode") <= 0 || !sha.matches(Regex("[0-9a-f]{64}"))) {
            throw UpdateException(UpdateException.Reason.BROKEN, "The newest build's note couldn't be read")
        }
        return Build(about.getLong("versionCode"), about.optString("versionName"), about.optString("commit"), apk.copy(size = about.optLong("size", apk.size)), sha)
    }

    /**
     * Downloads [build]'s APK into [to], going on from what an earlier try left there, and checks its SHA-256; a file
     * that doesn't match is deleted. [progress] gets the bytes there so far.
     */
    fun download(build: Build, token: String, to: File, progress: (Long) -> Unit = {}) {
        to.parentFile?.mkdirs()
        if (to.length() > build.apk.size) to.delete()
        var have = to.length()
        if (have < build.apk.size) {
            fetch(build.apk, token, from = have).use { r ->
                if (r.code != 206) { have = 0 }
                RandomAccessFile(to, "rw").use { out ->
                    out.setLength(have)
                    out.seek(have)
                    val buf = ByteArray(1 shl 16)
                    r.body.byteStream().use { inp ->
                        var shown = 0L
                        while (true) {
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            have += n
                            if (have - shown >= 1 shl 20) { shown = have; progress(have) }
                        }
                    }
                }
            }
        }
        progress(to.length())
        val sha = sha256(to)
        if (to.length() != build.apk.size || sha != build.sha256) {
            to.delete()
            throw UpdateException(UpdateException.Reason.BROKEN, "The download didn't match the build (it may have been cut short): it will be tried again")
        }
    }

    /** One of a release's files: GitHub's API sends the request on to its file host, which gets no token. */
    private fun fetch(asset: Build.Asset, token: String, from: Long = 0): Response {
        val r = http.newCall(request("$api/repos/$repository/releases/assets/${asset.id}", token, "application/octet-stream", from)).execute()
        if (r.code in 300..399) {
            val to = r.header("Location") ?: run { r.close(); throw UpdateException(UpdateException.Reason.BROKEN, "GitHub sent the download nowhere") }
            r.close()
            val next = http.newCall(request(to, token = null, accept = "application/octet-stream", from = from)).execute()
            if (!next.isSuccessful) throw failure(next)
            return next
        }
        if (!r.isSuccessful) throw failure(r)
        return r
    }

    private fun get(url: String, token: String): Response = try {
        http.newCall(request(url, token, "application/vnd.github+json")).execute()
    } catch (e: IOException) {
        throw UpdateException(UpdateException.Reason.OFFLINE, "GitHub couldn't be reached: is the phone online?", e)
    }

    private fun request(url: String, token: String?, accept: String, from: Long = 0): Request = Request.Builder().url(url)
        .header("Accept", accept)
        .header("User-Agent", "Booklark-updates")
        .apply {
            if (token != null) header("Authorization", "Bearer $token").header("X-GitHub-Api-Version", "2022-11-28")
            if (from > 0) header("Range", "bytes=$from-")
        }
        .build()

    private fun failure(r: Response): UpdateException = r.use {
        when {
            r.code == 401 -> UpdateException(UpdateException.Reason.BAD_TOKEN, "GitHub didn't take the token: it may have run out. Make a new one and paste it here.")
            (r.code == 403 || r.code == 429) && (r.header("x-ratelimit-remaining") == "0" || r.header("retry-after") != null) ->
                UpdateException(UpdateException.Reason.WAIT, "GitHub asks to wait a while before looking again")
            r.code == 403 -> UpdateException(UpdateException.Reason.NO_ACCESS, "The token isn't let read $repository: give it Contents › Read-only on that repository")
            r.code == 404 -> UpdateException(UpdateException.Reason.NO_ACCESS, "GitHub shows the token no builds: give it access to $repository, with Contents › Read-only")
            else -> UpdateException(UpdateException.Reason.OFFLINE, "GitHub answered ${r.code}: it will be tried again later")
        }
    }

    companion object {
        /** The pre-release CI refreshes on every push to main. */
        const val TAG = "latest"
        const val APK = "booklark.apk"
        const val NOTE = "booklark.json"

        fun sha256(f: File): String {
            val d = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { inp ->
                val buf = ByteArray(1 shl 16)
                while (true) { val n = inp.read(buf); if (n < 0) break; d.update(buf, 0, n) }
            }
            return d.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
