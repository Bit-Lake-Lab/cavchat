package com.bitlakelab.cavchat.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKNavigationTypeLinkActivated
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.darwin.NSObject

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

/** Keeps a page on the addresses that start with [stayOn]. */
private class StayOn(private val stayOn: String) : NSObject(), WKNavigationDelegateProtocol {
    override fun webView(webView: WKWebView, decidePolicyForNavigationAction: WKNavigationAction, decisionHandler: (WKNavigationActionPolicy) -> Unit) {
        val to = decidePolicyForNavigationAction.request.URL
        val text = to?.absoluteString.orEmpty()
        val frame = decidePolicyForNavigationAction.targetFrame
        if (text.startsWith(stayOn) || (frame != null && !frame.mainFrame) || text == "about:blank") {
            decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
            return
        }
        decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyCancel)
        if (decidePolicyForNavigationAction.navigationType == WKNavigationTypeLinkActivated && (to?.scheme == "http" || to?.scheme == "https")) IosActions().openUrl(text)
    }
}

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun WebPage(url: String, modifier: Modifier, iframe: Boolean, stayOn: String?) {
    // the web view holds its delegate weakly
    val delegate = remember(stayOn) { stayOn?.let { StayOn(it) } }
    val shown = remember { arrayOf(url) }
    UIKitView(
        factory = {
            WKWebView(frame = CGRectMake(0.0, 0.0, 300.0, 300.0), configuration = WKWebViewConfiguration()).apply {
                navigationDelegate = delegate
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
        update = { web ->
            web.navigationDelegate = delegate
            if (!iframe && shown[0] != url) {
                shown[0] = url
                NSURL.URLWithString(url)?.let { web.loadRequest(platform.Foundation.NSURLRequest.requestWithURL(it)) }
            }
        },
    )
}

class IosActions : PlatformActions {
    override fun openUrl(url: String): Boolean {
        val u = NSURL.URLWithString(url) ?: return false
        UIApplication.sharedApplication.openURL(u, options = emptyMap<Any?, Any?>(), completionHandler = null)
        return true
    }
}
