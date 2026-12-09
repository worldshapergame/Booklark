package com.brainiac.booklark.speech

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.brainiac.booklark.translate.TranslationCatalog
import com.brainiac.booklark.vision.OcrPacks
import com.brainiac.booklark.voices.ModelDownloader
import com.brainiac.booklark.voices.ModelPack
import com.brainiac.booklark.voices.Packs
import com.brainiac.booklark.voices.PiperCatalog
import com.brainiac.booklark.voices.SupertonicSpeed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The models that are downloaded when wanted (Supertonic 3, each of Piper's voices in [piper], text recognition's, and the translation
 * models in [translations]): where each is kept, whether it is all there, its download (a [ModelWorker], which goes on with the app closed
 * and picks up where it stopped), and how fast it speaks on this phone. Models are kept out of backups: they are large, and can be
 * downloaded again.
 */
class VoiceModels(
    private val context: Context,
    http: OkHttpClient,
    val root: File = File(context.noBackupFilesDir, "models"),
    val piper: PiperCatalog = PiperCatalog.BUILT_IN,
    val translations: TranslationCatalog = TranslationCatalog.BUILT_IN,
) {
    val downloader = ModelDownloader(http)
    val packs: List<ModelPack> by lazy {
        // every model offered anywhere: one missing here can't be downloaded (its job finds no such model)
        listOf(Packs.SUPERTONIC_3) + piper.voices.map(piper::pack) + OcrPacks.ALL + translations.models.map(translations::pack)
    }
    private val byId by lazy { packs.associateBy { it.id } }

    fun pack(id: String?): ModelPack? = id?.let(byId::get)
    fun dir(pack: ModelPack) = File(root, pack.id)
    fun installed(pack: ModelPack) = downloader.installed(pack, dir(pack))

    private val _changes = MutableSharedFlow<String>(extraBufferCapacity = 16)

    /** A model was added or taken away, or found to be faster or slower: its id. */
    val changes: SharedFlow<String> = _changes

    /** Bumped on each change, so what is shown is looked at again. */
    private val version = MutableStateFlow(0)
    private val testing = MutableStateFlow(emptySet<String>())

    fun changed(pack: ModelPack) {
        speeds.remove(pack.id)
        version.value++
        _changes.tryEmit(pack.id)
    }

    // ---- how fast it is here ----

    @Serializable private data class SpeedFile(val withEight: Double, val withFour: Double)

    private val json = Json { ignoreUnknownKeys = true }
    private val speeds = java.util.concurrent.ConcurrentHashMap<String, Result<SupertonicSpeed?>>()

    /** How fast [pack] was found to speak on this phone; null until it has been timed. */
    fun speed(pack: ModelPack): SupertonicSpeed? = speeds.getOrPut(pack.id) {
        runCatching {
            File(dir(pack), SPEED).takeIf { it.isFile }?.let { f ->
                json.decodeFromString(SpeedFile.serializer(), f.readText()).let { SupertonicSpeed(it.withEight, it.withFour) }
            }
        }
    }.getOrNull()

    fun saveSpeed(pack: ModelPack, s: SupertonicSpeed) {
        File(dir(pack), SPEED).writeText(json.encodeToString(SpeedFile.serializer(), SpeedFile(s.withEight, s.withFour)))
        changed(pack)
    }

    /** [pack] is being timed while [block] runs. */
    suspend fun <T> timing(pack: ModelPack, block: suspend () -> T): T {
        testing.value = testing.value + pack.id
        try {
            return block()
        } finally {
            testing.value = testing.value - pack.id
        }
    }

    /** Whether [pack] is a voice, which is timed on this phone once downloaded (text recognition's and translation's models aren't). */
    fun speaks(pack: ModelPack) = !pack.id.startsWith(OCR_PREFIX) && !pack.id.startsWith(TranslationCatalog.PACK_PREFIX)

    // ---- downloading ----

    /** Where a model is at, for the Voices and models screen. */
    sealed interface State {
        /** Not here; [present] bytes of it from a download that was stopped. */
        data class Absent(val present: Long) : State
        /** Waiting to download: for Wi-Fi ([wifi]), or for any connection, or to try again ([again]). */
        data class Waiting(val present: Long, val wifi: Boolean, val again: Boolean) : State
        data class Fetching(val done: Long, val total: Long) : State
        /** Downloaded; its speed on this phone is being measured. */
        data object Timing : State
        /** Here, with its [speed] here (null when it couldn't be measured). */
        data class Ready(val speed: SupertonicSpeed?) : State
        /** The last download failed for a reason that trying again soon won't mend. */
        data class Failed(val message: String, val present: Long) : State
    }

    private val work by lazy { WorkManager.getInstance(context) }

    /** The ids of the models that are here, as they change. */
    fun installedIds(): Flow<Set<String>> =
        version.map { packs.filter(::installed).map { it.id }.toSet() }.flowOn(Dispatchers.IO)

    fun state(pack: ModelPack): Flow<State> =
        combine(work.getWorkInfosForUniqueWorkFlow(workName(pack)), version, testing) { infos, _, t ->
            state(pack, infos.lastOrNull(), pack.id in t)
        }.flowOn(Dispatchers.IO)

    private fun state(pack: ModelPack, info: WorkInfo?, timing: Boolean): State {
        if (timing) return State.Timing
        val present by lazy { downloader.present(pack, dir(pack)) }
        when (info?.state) {
            WorkInfo.State.RUNNING -> {
                if (info.progress.getString(ModelWorker.PHASE) == ModelWorker.TIMING) return State.Timing
                val done = info.progress.getLong(ModelWorker.DONE, -1)
                return State.Fetching(if (done >= 0) done else present, pack.download)
            }
            WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED ->
                return State.Waiting(present, info.constraints.requiredNetworkType == NetworkType.UNMETERED, info.runAttemptCount > 0)
            else -> {}
        }
        if (installed(pack)) return State.Ready(speed(pack))
        if (info?.state == WorkInfo.State.FAILED) {
            info.outputData.getString(ModelWorker.MESSAGE)?.let { return State.Failed(it, present) }
        }
        return State.Absent(present)
    }

    /** Downloads [pack] in the background, over Wi-Fi only when [wifiOnly]; one that was stopped goes on. */
    fun download(pack: ModelPack, wifiOnly: Boolean) {
        val request = OneTimeWorkRequestBuilder<ModelWorker>()
            .setInputData(workDataOf(ModelWorker.PACK to pack.id))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .addTag(TAG)
            .addTag(PACK_TAG + pack.id)
            .build()
        // a download already on its way starts again under the new rule, from where it got to
        work.enqueueUniqueWork(workName(pack), ExistingWorkPolicy.REPLACE, request)
    }

    /** A download waiting or under way takes the new Wi-Fi rule. */
    suspend fun rule(wifiOnly: Boolean) = withContext(Dispatchers.IO) {
        val infos = runCatching { work.getWorkInfosByTag(TAG).get() }.getOrNull().orEmpty()
        for (info in infos) {
            if (info.state.isFinished) continue
            val p = info.tags.firstNotNullOfOrNull { t -> t.takeIf { it.startsWith(PACK_TAG) }?.let { pack(it.removePrefix(PACK_TAG)) } } ?: continue
            download(p, wifiOnly)
        }
    }

    /** Stops [pack]'s download; what came down is kept, so it can go on later. */
    fun stop(pack: ModelPack) {
        work.cancelUniqueWork(workName(pack))
    }

    /** Takes [pack] off the phone, and stops its download. */
    suspend fun delete(pack: ModelPack) {
        work.cancelUniqueWork(workName(pack))
        withContext(Dispatchers.IO) { downloader.delete(dir(pack)) }
        changed(pack)
    }

    companion object {
        const val TAG = "voice-model"
        private const val OCR_PREFIX = "ocr-"
        private const val PACK_TAG = "pack:"
        private const val SPEED = "speed.json"
        fun workName(pack: ModelPack) = "model:${pack.id}"
    }
}
