package com.brainiac.booklark

import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.brainiac.booklark.ui.browser.SafeWebView
import com.brainiac.booklark.ui.browser.openOutside
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Booklark's browser on the phone: what its pages may reach, and links for other apps. */
@RunWith(AndroidJUnit4::class)
class BrowserTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun pagesReachNothingOfThePhones() {
        instrumentation.runOnMainSync {
            val view = WebView(context)
            try {
                SafeWebView.configure(view)
                val s = view.settings
                assertTrue(s.javaScriptEnabled)
                assertTrue(s.domStorageEnabled)
                assertFalse(s.allowFileAccess)
                assertFalse(s.allowContentAccess)
                assertEquals(WebSettings.MIXED_CONTENT_NEVER_ALLOW, s.mixedContentMode)
                assertFalse(s.supportMultipleWindows())
                assertFalse(s.javaScriptCanOpenWindowsAutomatically)
                assertTrue(s.safeBrowsingEnabled)
                assertTrue(CookieManager.getInstance().acceptCookie())
                assertFalse(CookieManager.getInstance().acceptThirdPartyCookies(view))
            } finally {
                view.destroy()
            }
        }
    }

    @Test fun linksForOtherAppsNeverReachIntoBooklark() {
        // a page naming one of Booklark's own screens: the screen is struck out, and nothing else opens it
        assertFalse(openOutside(context, "intent:#Intent;component=${context.packageName}/.MainActivity;end"))
        // an app's link no app here opens goes to its web address instead, over https
        var fallback: String? = null
        val opened = openOutside(context, "intent://book/1#Intent;scheme=booklark-test-nothing;S.browser_fallback_url=http%3A%2F%2Fexample.org%2Fbook%2F1;end") { fallback = it }
        assertTrue(opened)
        assertEquals("https://example.org/book/1", fallback)
        // and one with no web address to fall back on opens nothing
        assertFalse(openOutside(context, "intent://book/1#Intent;scheme=booklark-test-nothing;S.browser_fallback_url=file%3A%2F%2F%2Fsdcard%2Fx;end"))
    }
}
