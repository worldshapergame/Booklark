package com.brainiac.booklark.sources

import android.webkit.CookieManager
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl

/**
 * The browser's cookies, for a download a web page handed over: each address the download goes to (a redirect to a
 * file server among them) gets that address's own cookies, as the browser would send them, and cookies set on the way
 * are kept for the browser. One site's cookies never go to another.
 */
class WebCookies(private val store: Store) : CookieJar {
    /** Where the cookies are kept: the browser's own store on the phone. */
    interface Store {
        /** The Cookie header the browser would send to [url], or null. */
        fun get(url: String): String?
        fun put(url: String, setCookie: String)
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val header = runCatching { store.get(url.toString()) }.getOrNull() ?: return emptyList()
        return header.split(';').mapNotNull { part ->
            val name = part.substringBefore('=').trim()
            val value = part.substringAfter('=', "").trim()
            if (name.isEmpty()) null
            else runCatching { Cookie.Builder().name(name).value(value).hostOnlyDomain(url.host).build() }.getOrNull()
        }
    }

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        for (c in cookies) runCatching { store.put(url.toString(), c.toString()) }
    }

    companion object {
        fun browser() = WebCookies(object : Store {
            override fun get(url: String): String? = CookieManager.getInstance().getCookie(url)
            override fun put(url: String, setCookie: String) {
                CookieManager.getInstance().apply { setCookie(url, setCookie); flush() }
            }
        })
    }
}
