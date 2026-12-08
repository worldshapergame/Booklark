package com.brainiac.booklark.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build as Android
import android.util.Log
import androidx.core.content.pm.PackageInfoCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.brainiac.booklark.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** How far an update has got. */
sealed interface UpdateState {
    /** Nothing to say yet; [checked] is when GitHub was last asked, if ever. */
    data class Idle(val checked: Long?) : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val checked: Long) : UpdateState
    /** Found, waiting for Wi-Fi to be downloaded. */
    data class Available(val build: Build) : UpdateState
    data class Downloading(val build: Build, val done: Long) : UpdateState
    data class Ready(val build: Build) : UpdateState
    data class Installing(val build: Build) : UpdateState
    data class Failed(val message: String, val badToken: Boolean = false) : UpdateState
}

/**
 * Booklark updating itself from its builds on GitHub, in builds from GitHub only ([enabled]): the Play build never
 * does, as Play requires, and updates through Play. With the person's token (the repository is private) it looks
 * for a newer build every few hours, downloads it (over Wi-Fi only unless told otherwise), checks it, and installs
 * it when Booklark isn't in use. Android asks before the first update; from Android 12 on, the ones after are
 * installed without asking, Booklark having installed itself.
 */
class Updates(
    private val context: Context,
    http: OkHttpClient,
    private val vault: Vault = TokenVault(File(context.noBackupFilesDir, "update/token")),
    private val builds: GitHubBuilds = GitHubBuilds(http, BuildConfig.UPDATE_REPOSITORY),
    val enabled: Boolean = BuildConfig.GITHUB_UPDATES,
) {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)
    private val dir = File(context.noBackupFilesDir, "update")
    private val one = Mutex()

    /** Whether Booklark is in use (on screen, reading aloud, or making a book or an audiobook): not to be closed for an update. */
    var inUse: () -> Boolean = { true }

    private val _hasToken = MutableStateFlow(File(dir, "token").isFile)
    val hasToken: StateFlow<Boolean> = _hasToken

    private val _auto = MutableStateFlow(prefs.getBoolean(AUTO, true))
    /** Look, download and install by itself. */
    val auto: StateFlow<Boolean> = _auto

    private val _wifiOnly = MutableStateFlow(prefs.getBoolean(WIFI_ONLY, true))
    val wifiOnly: StateFlow<Boolean> = _wifiOnly

    private val _state = MutableStateFlow(restored())
    val state: StateFlow<UpdateState> = _state

    /** This copy's version, as the About screen says it. */
    val version: String get() = mine()?.versionName ?: "?"
    private val versionCode: Long get() = mine()?.let(PackageInfoCompat::getLongVersionCode) ?: 0

    private fun mine(): PackageInfo? = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()

    fun setToken(token: String?) {
        vault.write(token?.trim()?.takeIf { it.isNotEmpty() })
        _hasToken.value = token != null && vault.read() != null
        if (!_hasToken.value) _state.value = UpdateState.Idle(lastChecked())
        schedule()
    }

    fun setAuto(on: Boolean) {
        prefs.edit().putBoolean(AUTO, on).apply()
        _auto.value = on
        schedule()
    }

    fun setWifiOnly(on: Boolean) {
        prefs.edit().putBoolean(WIFI_ONLY, on).apply()
        _wifiOnly.value = on
    }

    /** Looks every few hours while it is to do so by itself and has a token; else not. */
    fun schedule() {
        if (!enabled || !WorkManager.isInitialized()) return
        val work = WorkManager.getInstance(context)
        if (auto.value && hasToken.value) {
            val request = PeriodicWorkRequestBuilder<UpdateWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            work.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, request)
        } else {
            work.cancelUniqueWork(WORK)
        }
    }

    /** When it may download: [NOW] whatever the network, [ALLOWED] over Wi-Fi only if so set, [NEVER] only looks. */
    enum class Download { NOW, ALLOWED, NEVER }

    /**
     * Asks GitHub for the newest build and, if it is newer than this copy, downloads it as [download] allows;
     * [downloading] is told first (the background job then shows a notification). Returns how far it got.
     */
    suspend fun check(download: Download = Download.ALLOWED, downloading: suspend (Build) -> Unit = {}): UpdateState = one.withLock {
        withContext(Dispatchers.IO) {
            val token = vault.read()
            if (!enabled || token == null) return@withContext _state.value
            _state.value = UpdateState.Checking
            _state.value = try {
                val build = builds.newest(token)
                prefs.edit().putLong(CHECKED, System.currentTimeMillis()).apply()
                when {
                    build.versionCode <= versionCode -> { tidy(); UpdateState.UpToDate(System.currentTimeMillis()) }
                    ready(build) != null -> UpdateState.Ready(build)
                    download == Download.NEVER || (download == Download.ALLOWED && wifiOnly.value && metered()) -> UpdateState.Available(build)
                    else -> {
                        downloading(build)
                        val file = apkFile(build)
                        _state.value = UpdateState.Downloading(build, file.length())
                        builds.download(build, token, file) { _state.value = UpdateState.Downloading(build, it) }
                        problem(file)?.let { file.delete(); throw UpdateException(UpdateException.Reason.BROKEN, it) }
                        prefs.edit().putString(READY, json(build)).apply()
                        UpdateState.Ready(build)
                    }
                }
            } catch (e: UpdateException) {
                Log.i(TAG, "no update: ${e.message}")
                UpdateState.Failed(e.message ?: "It couldn't be updated", e.reason == UpdateException.Reason.BAD_TOKEN)
            } catch (e: Exception) {
                Log.w(TAG, "the update failed", e)
                UpdateState.Failed("It couldn't be updated: ${e.message ?: e.javaClass.simpleName}")
            }
            _state.value
        }
    }

    /** Looks (and downloads as [download] allows) in the background, so leaving the Updates screen doesn't stop it. */
    fun checkSoon(download: Download = Download.ALLOWED) {
        background.launch { check(download) }
    }

    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Installs the build downloaded; Android may ask first (then [Installer] shows its question, or a notification). */
    fun install() {
        val build = (state.value as? UpdateState.Ready)?.build ?: return
        val file = ready(build) ?: run { _state.value = UpdateState.Failed("The download is gone: look again"); return }
        _state.value = UpdateState.Installing(build)
        runCatching { Installer.install(context, file, build.versionName) }.onFailure {
            Log.w(TAG, "the update couldn't be installed", it)
            installed(false, it.message)
        }
    }

    /** Installs the build downloaded if it is to update by itself and Booklark isn't in use; true if it began. */
    fun installIfIdle(): Boolean {
        if (!auto.value || state.value !is UpdateState.Ready || inUse()) return false
        install()
        return true
    }

    /** What Android said of an install: on success Booklark is closed and opened anew, so only a failure is heard of. */
    fun installed(ok: Boolean, message: String?) {
        val build = (state.value as? UpdateState.Installing)?.build
        _state.value = when {
            ok -> UpdateState.Idle(lastChecked())
            build != null && message == null -> UpdateState.Ready(build)
            else -> UpdateState.Failed("Android didn't install the update" + (message?.let { ": $it" } ?: ""))
        }
    }

    /** Android asked whether to install, and the question was turned down or put aside: it can be asked again. */
    fun asked() {
        (state.value as? UpdateState.Installing)?.let { _state.value = UpdateState.Ready(it.build) }
    }

    private fun lastChecked(): Long? = prefs.getLong(CHECKED, 0).takeIf { it > 0 }

    private fun restored(): UpdateState {
        val build = prefs.getString(READY, null)?.let(::fromJson)
        return when {
            build != null && build.versionCode > versionCode && ready(build) != null -> UpdateState.Ready(build)
            else -> { tidy(); UpdateState.Idle(lastChecked()) }
        }
    }

    /** The downloads of builds no newer than this copy (one that was installed), deleted. */
    private fun tidy() {
        dir.listFiles { f -> f.name.endsWith(".apk") }?.forEach { f ->
            val code = f.name.removePrefix("booklark-").removeSuffix(".apk").toLongOrNull()
            if (code == null || code <= versionCode) f.delete()
        }
        prefs.getString(READY, null)?.let(::fromJson)?.takeIf { it.versionCode <= versionCode }?.let { prefs.edit().remove(READY).apply() }
    }

    private fun apkFile(build: Build) = File(dir, "booklark-${build.versionCode}.apk")

    /** [build]'s download, if it is all there. */
    private fun ready(build: Build): File? = apkFile(build).takeIf { it.length() == build.apk.size }

    private fun metered(): Boolean = context.getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered ?: true

    /** Why [apk] can't update this copy, or null if it can. */
    private fun problem(apk: File): String? {
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        val flags = if (Android.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(apk.path, flags) ?: return "The download isn't an app Android can read"
        if (archive.packageName != context.packageName) return "The download is another app"
        val mine = runCatching { pm.getPackageInfo(context.packageName, flags) }.getOrNull() ?: return null
        val theirs = signers(archive)
        val ours = signers(mine)
        if (theirs.isNotEmpty() && ours.isNotEmpty() && theirs != ours) {
            return "The new build is signed with another key than this copy, so Android won't put it over this one. " +
                "Install it by hand from GitHub once (back up your books first: Android takes them away with the old copy)."
        }
        return null
    }

    private fun signers(p: PackageInfo): Set<String> {
        @Suppress("DEPRECATION")
        val sigs = if (Android.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners else p.signatures
        return sigs.orEmpty().map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
    }

    private fun json(b: Build): String = JSONObject()
        .put("versionCode", b.versionCode).put("versionName", b.versionName).put("commit", b.commit).put("sha256", b.sha256)
        .put("apk", JSONObject().put("id", b.apk.id).put("name", b.apk.name).put("size", b.apk.size))
        .toString()

    private fun fromJson(s: String): Build? = runCatching {
        val o = JSONObject(s)
        val a = o.getJSONObject("apk")
        Build(o.getLong("versionCode"), o.getString("versionName"), o.getString("commit"), Build.Asset(a.getLong("id"), a.getString("name"), a.getLong("size")), o.getString("sha256"))
    }.getOrNull()

    companion object {
        private const val TAG = "Updates"
        const val WORK = "updates"
        private const val AUTO = "auto"
        private const val WIFI_ONLY = "wifiOnly"
        private const val CHECKED = "checked"
        private const val READY = "ready"
        /** Where to make the token, and what it needs. */
        const val NEW_TOKEN = "https://github.com/settings/personal-access-tokens/new"
    }
}
