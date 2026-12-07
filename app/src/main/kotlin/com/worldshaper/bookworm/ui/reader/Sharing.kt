package com.worldshaper.bookworm.ui.reader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import com.worldshaper.bookworm.core.reading.ReaderTheme
import java.io.File

/** Handing passages and notes to other apps. */
object Sharing {
    fun copy(context: Context, text: String) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("Passage", text))
    }

    fun text(context: Context, text: String, subject: String? = null) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        if (subject != null) send.putExtra(Intent.EXTRA_SUBJECT, subject)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** A passage quoted with where it is from, for sharing as text. */
    fun quote(text: String, title: String, author: String?): String =
        "“${text.trim()}”\n— ${listOfNotNull(author?.takeIf { it.isNotBlank() }, title).joinToString(", ")}"

    /** Sends [file] (under the cache's shared folder) to another app. */
    fun file(context: Context, file: File, mime: String) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun sharedFile(context: Context, name: String): File = File(File(context.cacheDir, "shared").apply { mkdirs() }, name)

    /** Asks the phone's translator for [text] (Google Translate and the like); false when none is installed. */
    fun translate(context: Context, text: String): Boolean {
        if (Build.VERSION.SDK_INT >= 29) {
            val i = Intent(Intent.ACTION_TRANSLATE).putExtra(Intent.EXTRA_TEXT, text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(i) }.isSuccess) return true
        }
        return processText(context, text)
    }

    /** Offers [text] to the apps that act on selected text (dictionaries, translators). False when there are none. */
    fun processText(context: Context, text: String): Boolean {
        val i = Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
            .putExtra(Intent.EXTRA_PROCESS_TEXT, text).putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
        return runCatching { context.startActivity(Intent.createChooser(i, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
    }

    /** A passage set as a card on the reader's paper, with the book's name under it. */
    fun quotePicture(text: String, title: String, author: String?, theme: ReaderTheme): Bitmap {
        val width = 1080
        val pad = 96
        val inner = width - 2 * pad
        val serif = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
        val quotePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = theme.ink; textSize = 50f; typeface = serif }
        val markPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = theme.ink; alpha = 70; textSize = 200f; typeface = serif }
        val byPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = theme.ink; alpha = 170; textSize = 34f; typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL); letterSpacing = 0.03f
        }
        val body = StaticLayout.Builder.obtain(text.trim(), 0, text.trim().length, quotePaint, inner)
            .setLineSpacing(0f, 1.32f).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
        val byText = "— " + listOfNotNull(title, author?.takeIf { it.isNotBlank() }).joinToString(" · ")
        val by = StaticLayout.Builder.obtain(byText, 0, byText.length, byPaint, inner).build()
        val height = pad + 150 + body.height + 60 + by.height + pad
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(theme.paper)
        c.drawText("“", pad - 12f, pad + 150f, markPaint)
        c.save(); c.translate(pad.toFloat(), pad + 150f); body.draw(c); c.restore()
        c.save(); c.translate(pad.toFloat(), pad + 150f + body.height + 60); by.draw(c); c.restore()
        return bmp
    }
}
