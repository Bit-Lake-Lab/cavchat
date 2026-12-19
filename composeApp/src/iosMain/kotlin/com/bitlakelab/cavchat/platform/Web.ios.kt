package com.bitlakelab.cavchat.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.toInstant
import platform.AVFoundation.hasTorch
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.AVFoundation.setTorchMode
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.WebKit.WKContentWorld
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration

/** A WKWebView per run; callAsyncJavaScript awaits the page's promise. */
@OptIn(ExperimentalForeignApi::class)
class IosJsEngine : JsEngine {
    override val available = true

    override suspend fun run(pagePath: String, data: String): String = withContext(Dispatchers.Main) {
        val web = WKWebView(frame = CGRectMake(0.0, 0.0, 10.0, 10.0), configuration = WKWebViewConfiguration())
        val file = NSURL.fileURLWithPath(pagePath)
        web.loadFileURL(file, allowingReadAccessToURL = file.URLByDeletingLastPathComponent!!.URLByDeletingLastPathComponent!!)
        withTimeout(60_000) {
            while (web.loading) delay(50)
            val done = CompletableDeferred<String>()
            web.callAsyncJavaScript(
                """
                for (let i = 0; i < 100 && typeof window.ai_edge_gallery_get_result !== 'function'; i++)
                  await new Promise(r => setTimeout(r, 50));
                const r = await window.ai_edge_gallery_get_result(data);
                return typeof r === 'string' ? r : JSON.stringify(r);
                """.trimIndent(),
                arguments = mapOf<Any?, Any?>("data" to data),
                inFrame = null,
                inContentWorld = WKContentWorld.pageWorld,
            ) { result, error ->
                done.complete((result as? String) ?: "{\"error\":\"${error?.localizedDescription ?: "no result"}\"}")
            }
            done.await()
        }
    }
}

actual val inlineWebViews: Boolean = true

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun WebPage(url: String, modifier: Modifier, iframe: Boolean) {
    UIKitView(
        factory = {
            WKWebView(frame = CGRectMake(0.0, 0.0, 300.0, 300.0), configuration = WKWebViewConfiguration()).apply {
                val u = NSURL.URLWithString(url)
                if (iframe) {
                    loadHTMLString(iframePage(url), baseURL = NSURL.URLWithString("https://localhost/"))
                } else if (u != null) {
                    if (u.isFileURL()) loadFileURL(u, allowingReadAccessToURL = u.URLByDeletingLastPathComponent!!.URLByDeletingLastPathComponent!!)
                    else loadRequest(platform.Foundation.NSURLRequest.requestWithURL(u))
                }
            }
        },
        modifier = modifier,
    )
}

class IosActions : PlatformActions {
    override fun openUrl(url: String): Boolean {
        val u = NSURL.URLWithString(url) ?: return false
        UIApplication.sharedApplication.openURL(u, options = emptyMap<Any?, Any?>(), completionHandler = null)
        return true
    }
}
