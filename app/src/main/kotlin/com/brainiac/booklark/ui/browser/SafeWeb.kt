package com.brainiac.booklark.ui.browser

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewDatabase
import com.brainiac.booklark.core.sources.WebRoute

/** What a page in Booklark's browser may do, and what it may not. */
object SafeWebView {
    /**
     * Pages run their scripts (sites' searches, sign-in and archive.org's reader need them) and keep their own
     * storage, but reach nothing of the phone's: no files or app content, nothing sent in the clear inside a secure
     * page, no windows of their own, no location, no cookies for sites other than the one shown, and no way into
     * the app's code. Google Safe Browsing warns of known harmful sites.
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun configure(view: WebView) {
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            setGeolocationEnabled(false)
            safeBrowsingEnabled = true
            mediaPlaybackRequiresUserGesture = true
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(view, false)
        }
    }

    /** Forgets everything the browser kept: sign-ins and other cookies, sites' storage, the cache and [view]'s history. */
    fun clearAll(context: Context, view: WebView?) {
        CookieManager.getInstance().apply { removeAllCookies(null); flush() }
        WebStorage.getInstance().deleteAllData()
        WebViewDatabase.getInstance(context).clearHttpAuthUsernamePassword()
        view?.clearCache(true)
        view?.clearHistory()
        view?.clearFormData()
    }
}

/**
 * Hands [url] to another app, as a link from a web page: only apps that open links from a browser, never a
 * particular part of an app named by the page, and with no access to anything of Booklark's. An `intent:` link
 * that no app opens goes to its own web address, given back through [onFallback]. False when nothing opened it.
 */
internal fun openOutside(context: Context, url: String, onFallback: (String) -> Unit = {}): Boolean {
    val intent = if (url.startsWith("intent:", ignoreCase = true)) {
        runCatching { Intent.parseUri(url, Intent.URI_INTENT_SCHEME) }.getOrNull() ?: return false
    } else {
        Intent(Intent.ACTION_VIEW, Uri.parse(url))
    }
    // a link for an app names what to open by its address: one with none only names a screen (perhaps Booklark's own)
    if (intent.data == null || intent.`package` == context.packageName) return false
    intent.addCategory(Intent.CATEGORY_BROWSABLE)
    intent.component = null
    intent.selector = null
    intent.clipData = null
    intent.flags = (intent.flags and GRANTS.inv()) or Intent.FLAG_ACTIVITY_NEW_TASK
    return try {
        context.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        val fallback = intent.getStringExtra("browser_fallback_url")
        when (val r = fallback?.let { WebRoute.of(it) }) {
            WebRoute.Stay -> if (fallback.startsWith("https:", ignoreCase = true)) { onFallback(fallback); true } else false
            is WebRoute.Secure -> { onFallback(r.url); true }
            else -> false
        }
    } catch (e: SecurityException) {
        false
    }
}

/** A web address in the phone's own browser. False when it has none. */
internal fun openInPhoneBrowser(context: Context, url: String): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    true
} catch (e: ActivityNotFoundException) {
    false
}

private const val GRANTS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
