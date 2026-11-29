// SPDX-FileCopyrightText: 2026 LjL
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.ljlies.trasportami.diag

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * Loads a URL in an off-screen system WebView (Android's built-in Chromium) and returns the page
 * text. Sites that only answer real browsers answer this, since it is one.
 */
object WebViewFetcher {
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun fetchText(context: Context, url: String, timeoutMs: Long = 20_000): String? =
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                Handler(Looper.getMainLooper()).post {
                    val web = WebView(context.applicationContext)
                    web.settings.javaScriptEnabled = true
                    var done = false
                    fun finish(text: String?) {
                        if (done) return
                        done = true
                        web.stopLoading()
                        web.destroy()
                        if (cont.isActive) cont.resume(text)
                    }
                    web.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, loaded: String) {
                            view.evaluateJavascript("(function(){return document.body ? document.body.innerText : ''})()") { js ->
                                // evaluateJavascript hands back a JSON-encoded string
                                finish(try { JSONTokener(js).nextValue() as? String } catch (e: Exception) { null })
                            }
                        }
                    }
                    cont.invokeOnCancellation { Handler(Looper.getMainLooper()).post { finish(null) } }
                    web.loadUrl(url, mapOf("Accept" to "application/json"))
                }
            }
        }

    /**
     * Opens [pageUrl] and then, from inside that page, requests [path] on the same site, as the
     * site's own scripts do. Returns the response text, or null.
     */
    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    suspend fun fetchFromPage(context: Context, pageUrl: String, path: String, timeoutMs: Long = 30_000): String? =
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { cont ->
                Handler(Looper.getMainLooper()).post {
                    val web = WebView(context.applicationContext)
                    web.settings.javaScriptEnabled = true
                    var done = false
                    var asked = false
                    fun finish(text: String?) {
                        Handler(Looper.getMainLooper()).post {
                            if (done) return@post
                            done = true
                            web.stopLoading()
                            web.destroy()
                            if (cont.isActive) cont.resume(text)
                        }
                    }
                    web.addJavascriptInterface(object {
                        @JavascriptInterface
                        fun result(text: String?) = finish(text)
                    }, "TrasportaMi")
                    web.webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, loaded: String) {
                            if (asked) return
                            asked = true
                            val js = "fetch(" + org.json.JSONObject.quote(path) + ", {headers: {'Accept': 'application/json'}})" +
                                ".then(r => r.text()).then(t => TrasportaMi.result(t))" +
                                ".catch(e => TrasportaMi.result(null))"
                            view.evaluateJavascript(js, null)
                        }
                    }
                    cont.invokeOnCancellation { finish(null) }
                    web.loadUrl(pageUrl)
                }
            }
        }
}
