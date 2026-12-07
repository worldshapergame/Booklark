package com.worldshaper.bookworm.ui.reader

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.view.KeyEvent
import android.view.WindowManager
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.worldshaper.bookworm.data.ReaderPrefs
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

/**
 * Hardware keys for whoever is reading: the activity offers each key event here first, and a handler that
 * returns true keeps it (so the volume keys turn pages instead of changing the volume).
 */
object KeyRouter {
    @Volatile var handler: ((KeyEvent) -> Boolean)? = null

    fun dispatch(event: KeyEvent): Boolean = handler?.invoke(event) == true
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/**
 * The window while reading: full screen when the controls are hidden, the screen kept on, the reader's own
 * brightness, and status bar icons that suit the page.
 */
@Composable
internal fun ReaderWindow(prefs: ReaderPrefs, chrome: Boolean) {
    val view = LocalView.current
    val window = view.context.activity()?.window ?: return
    val controller = WindowCompat.getInsetsController(window, view)

    DisposableEffect(prefs.keepScreenOn) {
        view.keepScreenOn = prefs.keepScreenOn
        onDispose { view.keepScreenOn = false }
    }
    DisposableEffect(prefs.brightness) {
        window.attributes = window.attributes.apply {
            screenBrightness = if (prefs.brightness < 0f) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else prefs.brightness.coerceIn(0.01f, 1f)
        }
        onDispose { window.attributes = window.attributes.apply { screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE } }
    }
    val hide = prefs.fullScreen && !chrome
    DisposableEffect(hide) {
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hide) controller.hide(WindowInsetsCompat.Type.systemBars()) else controller.show(WindowInsetsCompat.Type.systemBars())
        onDispose { controller.show(WindowInsetsCompat.Type.systemBars()) }
    }
    // the controls are dark, so their icons are light; on a light page without controls the icons go dark
    val lightPage = !prefs.theme.dark && !chrome
    DisposableEffect(lightPage) {
        val before = controller.isAppearanceLightStatusBars
        controller.isAppearanceLightStatusBars = lightPage
        controller.isAppearanceLightNavigationBars = lightPage
        onDispose { controller.isAppearanceLightStatusBars = before; controller.isAppearanceLightNavigationBars = before }
    }
}

/** Hardware keys turn pages while only the page is showing: volume keys (if [volumeKeys]), page keys and arrows. */
@Composable
internal fun PageKeys(enabled: Boolean, volumeKeys: Boolean, onForward: () -> Unit, onBack: () -> Unit) {
    val forward by rememberUpdatedState(onForward)
    val back by rememberUpdatedState(onBack)
    // keys only turn pages while the page alone is showing, so typing in the controls is never taken over
    val keys = enabled
    val volume = volumeKeys && keys
    DisposableEffect(keys, volume) {
        KeyRouter.handler = handler@{ e ->
            if (!keys) return@handler false
            val code = e.keyCode
            when {
                volume && code == KeyEvent.KEYCODE_VOLUME_DOWN -> { if (e.action == KeyEvent.ACTION_DOWN) forward(); true }
                volume && code == KeyEvent.KEYCODE_VOLUME_UP -> { if (e.action == KeyEvent.ACTION_DOWN) back(); true }
                // page keys on keyboards and page-turner remotes
                code == KeyEvent.KEYCODE_PAGE_DOWN || code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_SPACE -> { if (e.action == KeyEvent.ACTION_DOWN) forward(); true }
                code == KeyEvent.KEYCODE_PAGE_UP || code == KeyEvent.KEYCODE_DPAD_LEFT -> { if (e.action == KeyEvent.ACTION_DOWN) back(); true }
                else -> false
            }
        }
        onDispose { KeyRouter.handler = null }
    }
}

/** The battery's charge in percent, kept up to date. */
@Composable
internal fun rememberBattery(): State<Int?> {
    val context = LocalContext.current
    return produceState<Int?>(null) {
        fun read(i: Intent?): Int? {
            val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            return if (level >= 0 && scale > 0) level * 100 / scale else null
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { value = read(i) }
        }
        value = read(ContextCompat.registerReceiver(context, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED))
        awaitDispose { context.unregisterReceiver(receiver) }
    }
}

/** The time of day in the phone's format, changing on the minute. */
@Composable
internal fun rememberClock(): State<String> {
    val context = LocalContext.current
    val format = android.text.format.DateFormat.getTimeFormat(context) ?: DateFormat.getTimeInstance(DateFormat.SHORT)
    return produceState(format.format(Date())) {
        while (true) {
            value = format.format(Date())
            delay(60_000 - System.currentTimeMillis() % 60_000 + 50)
        }
    }
}

/** The quiet line under the page: time, chapter, battery and where you are in the book. */
@Composable
internal fun StatusLine(ink: Color, chapter: String?, page: Int, pages: Int, modifier: Modifier = Modifier, left: String? = null) {
    val time by rememberClock()
    val battery by rememberBattery()
    val style = TextStyle(color = ink.copy(alpha = 0.55f), fontSize = 11.sp, fontFamily = FontFamily.SansSerif)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(time, style = style)
        Text(
            // the chapter, and how long the rest of it takes at the reader's pace
            listOfNotNull(chapter, left?.let { "$it left" }).joinToString("  ·  "), Modifier.weight(1f).padding(horizontal = 12.dp), style = style,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
        battery?.let { Text("$it%", style = style); Spacer(Modifier.width(10.dp)) }
        Text("${page + 1} / $pages", style = style)
    }
}
