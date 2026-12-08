package com.brainiac.booklark.scan

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Size
import androidx.camera.camera2.interop.cameraCharacteristics
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.transform.ImageProxyTransformFactory
import androidx.camera.view.transform.OutputTransform
import androidx.core.content.ContextCompat
import com.brainiac.booklark.vision.AutoShutter
import com.brainiac.booklark.vision.PageFinder
import com.brainiac.booklark.vision.Raster
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.ceil
import kotlin.math.max

/**
 * The camera while scanning: what it shows, the page looked for in every frame it shows (small, on a thread of its
 * own), the [AutoShutter] saying when one has been held still long enough to be taken, and the photos taken (about
 * 8 MP, as sharp as text needs). [seen] is the latest frame's page, with what places it on the preview.
 */
class PageCamera(context: Context) {
    val controller = LifecycleCameraController(context)
    private val analysis = Executors.newSingleThreadExecutor { r -> Thread(r, "booklark-camera") }
    private val main = Handler(Looper.getMainLooper())
    private val mainExecutor = ContextCompat.getMainExecutor(context)
    private val shutter = AutoShutter()

    /** Whether pages are taken by themselves when held still. */
    @Volatile var auto: Boolean = true

    /** Called on the main thread when a page has been held still long enough to be taken. */
    var onTake: (() -> Unit)? = null

    /**
     * A frame looked at: the page's corners in it ([corners], x and y of each, in the frame's upright pixels, which
     * [transform] places on the preview; null: no page), what the shutter makes of it, and how the page looks.
     */
    class Seen(val corners: FloatArray?, val transform: OutputTransform?, val state: AutoShutter.State, internal val look: FloatArray?)

    private val _seen = MutableStateFlow<Seen?>(null)
    val seen: StateFlow<Seen?> = _seen

    init {
        controller.setEnabledUseCases(CameraController.IMAGE_CAPTURE or CameraController.IMAGE_ANALYSIS)
        controller.setImageAnalysisBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        controller.setImageAnalysisResolutionSelector(
            ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(ResolutionStrategy(Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                .build(),
        )
        controller.setImageCaptureResolutionSelector(
            ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(ResolutionStrategy(Size(3264, 2448), ResolutionStrategy.FALLBACK_RULE_CLOSEST_LOWER_THEN_HIGHER))
                .build(),
        )
        controller.setImageCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
        controller.setImageAnalysisAnalyzer(analysis, ::analyze)
    }

    private val transforms = ImageProxyTransformFactory().apply { isUsingRotationDegrees = true }

    private fun analyze(image: ImageProxy) {
        try {
            val rotation = image.imageInfo.rotationDegrees
            val small = upright(image, rotation)
            val found = PageFinder.find(small)
            val look = found?.let { AutoShutter.look(small, it.quad) }
            val state = if (auto) shutter.frame(found, small.width, small.height, look, SystemClock.elapsedRealtime())
            else AutoShutter.State(if (found != null) AutoShutter.Stage.HOLD_STILL else AutoShutter.Stage.LOOKING)
            val (uw, uh) = if (rotation % 180 == 0) image.width to image.height else image.height to image.width
            val sx = uw.toFloat() / small.width
            val sy = uh.toFloat() / small.height
            val corners = found?.quad?.corners?.flatMap { listOf(it.x * sx, it.y * sy) }?.toFloatArray()
            val transform = runCatching { transforms.getOutputTransform(image) }.getOrNull()
            _seen.value = Seen(corners, transform, state, look)
            if (state.stage == AutoShutter.Stage.TAKE) main.post { onTake?.invoke() }
        } catch (e: Throwable) {
            _seen.value = null
        } finally {
            image.close()
        }
    }

    /** A page was taken by hand: it isn't taken again by itself while it lies there. */
    fun tookByHand() {
        val look = _seen.value?.look
        analysis.execute { shutter.took(look) }
    }

    /** Looks afresh, as if no page had been taken (after the photos were reviewed, say). */
    fun again() {
        analysis.execute { shutter.reset() }
    }

    /** Takes a photo into [file]: [done] with it, or [failed] with why not, on the main thread. */
    fun take(file: File, done: (File) -> Unit, failed: (String) -> Unit) {
        controller.takePicture(
            ImageCapture.OutputFileOptions.Builder(file).build(), mainExecutor,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) = done(file)
                override fun onError(e: ImageCaptureException) = failed(e.message ?: "The photo couldn't be taken")
            },
        )
    }

    /**
     * The camera's focal length in the pixels of a [width]×[height] photo it took, when it says what its lens and
     * sensor are: the page's shape comes out truer with it.
     */
    fun focal(width: Int, height: Int): Float? = runCatching {
        val c = controller.cameraInfo?.cameraCharacteristics ?: return null
        val mm = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: return null
        val sensor = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return null
        val long = max(sensor.width, sensor.height)
        if (mm <= 0f || long <= 0f) null else mm / long * max(width, height)
    }.getOrNull()

    fun torch(on: Boolean) {
        controller.enableTorch(on)
    }

    fun close() {
        controller.clearImageAnalysisAnalyzer()
        analysis.shutdown()
    }

    companion object {
        /** How large frames are looked at, on their longer side. */
        private const val LOOK = PageFinder.WORK

        /** The frame's brightness (its Y plane), made small and stood upright. */
        fun upright(image: ImageProxy, rotation: Int): Raster {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val row = plane.rowStride
            val pixel = plane.pixelStride
            val step = max(1, ceil(max(image.width, image.height) / LOOK.toFloat()).toInt())
            val w = image.width / step
            val h = image.height / step
            val out = IntArray(w * h)
            for (y in 0 until h) {
                val base = y * step * row
                for (x in 0 until w) {
                    val v = buffer.get(base + x * step * pixel).toInt() and 0xFF
                    out[y * w + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                }
            }
            val r = Raster(w, h, out)
            return if (rotation == 0) r else r.turned(rotation / 90)
        }
    }
}
