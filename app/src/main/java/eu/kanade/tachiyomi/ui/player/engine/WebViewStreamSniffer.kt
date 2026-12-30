package eu.kanade.tachiyomi.ui.player.engine

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import eu.kanade.tachiyomi.source.model.Video
import eu.kanade.tachiyomi.util.system.WebViewUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import okhttp3.Headers
import tachiyomi.core.common.util.system.logcat
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

data class SniffedStreamResult(
    val streamUrl: String,
    val headers: Headers?,
    val mimeHint: String? = null,
)

/**
 * Offscreen WebView stream sniffer for fallback embed mirrors (Rumble, OK.ru, Filemoon,
 * StreamWish, or any "Embed (WebView)" Video entry). Intercepts `.m3u8` / `.mpd` / `.mp4`
 * network requests and `<video>` DOM sources with forwarded headers & cookies so fallback
 * mirrors play natively in Media3 and support IDM offline downloads.
 */
object WebViewStreamSniffer {

    private const val DEFAULT_TIMEOUT_MS = 12_000L

    private val MEDIA_EXTENSIONS = listOf(".m3u8", ".mpd", ".mp4", ".mkv", ".webm", ".mov", ".m4v")
    private val IGNORED_EXTENSIONS = listOf(
        ".ts",
        ".m4s",
        ".vtt",
        ".srt",
        ".ass",
        ".ssa",
        ".css",
        ".js",
        ".png",
        ".jpg",
        ".jpeg",
        ".gif",
        ".webp",
        ".svg",
        ".woff",
        ".woff2",
        ".ico",
        ".json",
    )
    private val AD_OR_TRACKER_HOSTS = listOf(
        "doubleclick.net",
        "googlesyndication.com",
        "google-analytics.com",
        "googletagmanager.com",
        "facebook.com/tr",
        "scorecardresearch.com",
        "histats.com",
    )
    private val MEDIA_MIME_PREFIXES = listOf(
        "application/vnd.apple.mpegurl",
        "application/x-mpegurl",
        "application/dash+xml",
        "video/mp4",
        "video/webm",
        "video/x-matroska",
    )

    fun isDirectMediaUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isBlank()) return false
        if (trimmed.startsWith("file:", ignoreCase = true) ||
            trimmed.startsWith("content:", ignoreCase = true)
        ) {
            return true
        }
        val lower = trimmed.lowercase()
        val pathOnly = lower.substringBefore('?').substringBefore('#')
        if (MEDIA_EXTENSIONS.any { pathOnly.endsWith(it) }) return true
        if (lower.contains(".m3u8") || lower.contains(".mpd")) return true
        if (lower.contains("videoplayback") || lower.contains("mime=video")) return true
        if (lower.contains("/hls/") || lower.contains("/dash/") || lower.contains("master.json")) return true
        return false
    }

    fun isLikelyEmbedOrPageUrl(video: Video): Boolean {
        val url = (video.videoUrl ?: video.url).trim()
        if (!url.startsWith("http://", ignoreCase = true) &&
            !url.startsWith("https://", ignoreCase = true)
        ) {
            return false
        }
        val qualityLower = video.quality.lowercase()
        if (qualityLower.contains("webview") || qualityLower.contains("embed")) {
            return !isDirectMediaUrl(url) || qualityLower.contains("webview")
        }
        return !isDirectMediaUrl(url)
    }

    fun isSniffedMediaRequest(
        url: String,
        acceptHeader: String? = null,
        contentType: String? = null,
    ): Boolean {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return false
        }
        val lower = trimmed.lowercase()
        if (AD_OR_TRACKER_HOSTS.any { lower.contains(it) }) return false

        val pathOnly = lower.substringBefore('?').substringBefore('#')
        if (IGNORED_EXTENSIONS.any { pathOnly.endsWith(it) }) return false

        if (MEDIA_EXTENSIONS.any { pathOnly.endsWith(it) }) return true
        if (lower.contains(".m3u8") || lower.contains(".mpd")) return true
        if (lower.contains(".mp4?") || lower.contains(".mp4&")) return true

        val mimeLower = (contentType ?: acceptHeader).orEmpty().lowercase()
        if (MEDIA_MIME_PREFIXES.any { mimeLower.contains(it) }) return true

        return false
    }

    fun scoreStreamUrl(url: String): Int {
        val lower = url.lowercase().substringBefore('?')
        return when {
            lower.endsWith(".m3u8") || url.lowercase().contains(".m3u8") -> 100
            lower.endsWith(".mpd") || url.lowercase().contains(".mpd") -> 90
            lower.endsWith(".mp4") -> 80
            lower.endsWith(".mkv") -> 75
            lower.endsWith(".webm") -> 70
            else -> 50
        }
    }

    fun buildForwardedHeaders(
        baseHeaders: Headers?,
        requestHeaders: Map<String, String>?,
        cookieHeader: String?,
        pageUrl: String,
    ): Headers {
        val builder = Headers.Builder()
        val seen = HashSet<String>()

        fun putIfAbsent(name: String, value: String?) {
            if (value.isNullOrBlank()) return
            val key = name.lowercase()
            if (seen.add(key)) {
                builder.add(name, value)
            }
        }

        requestHeaders?.forEach { (k, v) ->
            if (!k.equals("Accept-Encoding", ignoreCase = true) &&
                !k.equals("Range", ignoreCase = true)
            ) {
                putIfAbsent(k, v)
            }
        }
        baseHeaders?.let { hdrs ->
            for (i in 0 until hdrs.size) {
                putIfAbsent(hdrs.name(i), hdrs.value(i))
            }
        }
        putIfAbsent("Cookie", cookieHeader)
        putIfAbsent("Referer", pageUrl)
        return builder.build()
    }

    suspend fun resolveEmbedVideo(
        context: Context,
        video: Video,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): Video? {
        val pageUrl = (video.videoUrl ?: video.url).trim()
        val sniffed = sniffStream(context, pageUrl, video.headers, timeoutMs) ?: return null
        val cleanQuality = video.quality
            .replace("(WebView)", "", ignoreCase = true)
            .replace("WebView", "", ignoreCase = true)
            .trim()
            .ifBlank { "Sniffed Stream" }
        return video.copy(
            url = sniffed.streamUrl,
            videoUrl = sniffed.streamUrl,
            quality = "$cleanQuality (Sniffed)",
            headers = sniffed.headers ?: video.headers,
        )
    }

    @SuppressLint("SetJavaScriptEnabled")
    suspend fun sniffStream(
        context: Context,
        pageUrl: String,
        baseHeaders: Headers? = null,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): SniffedStreamResult? {
        if (!pageUrl.startsWith("http://", ignoreCase = true) &&
            !pageUrl.startsWith("https://", ignoreCase = true)
        ) {
            return null
        }

        return withTimeoutOrNull(timeoutMs) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine { cont ->
                    val completed = AtomicBoolean(false)
                    var webView: WebView? = null

                    fun finish(result: SniffedStreamResult?) {
                        if (completed.compareAndSet(false, true)) {
                            destroyWebView(webView)
                            webView = null
                            if (cont.isActive) {
                                cont.resume(result)
                            }
                        }
                    }

                    try {
                        WebViewUtil.markWebViewInitialized()
                        val wv = WebView(context.applicationContext)
                        webView = wv
                        wv.settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            mediaPlaybackRequiresUserGesture = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            baseHeaders?.get("User-Agent")?.takeIf { it.isNotBlank() }?.let {
                                userAgentString = it
                            }
                        }
                        runCatching { CookieManager.getInstance().setAcceptCookie(true) }
                        runCatching { CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true) }

                        wv.webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): WebResourceResponse? {
                                val reqUrl = request?.url?.toString().orEmpty()
                                val accept = request?.requestHeaders?.entries
                                    ?.firstOrNull { it.key.equals("Accept", ignoreCase = true) }
                                    ?.value
                                if (!completed.get() && isSniffedMediaRequest(reqUrl, acceptHeader = accept)) {
                                    val cookies = runCatching {
                                        CookieManager.getInstance().getCookie(reqUrl)
                                    }.getOrNull()
                                    val merged = buildForwardedHeaders(
                                        baseHeaders = baseHeaders,
                                        requestHeaders = request?.requestHeaders,
                                        cookieHeader = cookies,
                                        pageUrl = pageUrl,
                                    )
                                    val result = SniffedStreamResult(streamUrl = reqUrl, headers = merged)
                                    wv.post { finish(result) }
                                }
                                return super.shouldInterceptRequest(view, request)
                            }

                            override fun onLoadResource(view: WebView?, url: String?) {
                                val resUrl = url.orEmpty()
                                if (!completed.get() && isSniffedMediaRequest(resUrl)) {
                                    val cookies = runCatching {
                                        CookieManager.getInstance().getCookie(resUrl)
                                    }.getOrNull()
                                    val merged = buildForwardedHeaders(
                                        baseHeaders = baseHeaders,
                                        requestHeaders = null,
                                        cookieHeader = cookies,
                                        pageUrl = pageUrl,
                                    )
                                    val result = SniffedStreamResult(streamUrl = resUrl, headers = merged)
                                    wv.post { finish(result) }
                                }
                                super.onLoadResource(view, url)
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                if (completed.get()) return
                                val probeJs = """
                                    (function() {
                                        var vids = document.querySelectorAll('video, source');
                                        for (var i = 0; i < vids.length; i++) {
                                            var s = vids[i].currentSrc || vids[i].src || '';
                                            if (s && s.indexOf('http') === 0 && s.indexOf('blob:') !== 0) {
                                                return s;
                                            }
                                        }
                                        var btn = document.querySelector(
                                            'button[class*="play"], .plyr__control--overlaid, ' +
                                            '.vjs-big-play-button, [aria-label*="Play"]'
                                        );
                                        if (btn) { try { btn.click(); } catch (e) {} }
                                        return '';
                                    })();
                                """.trimIndent()
                                view?.evaluateJavascript(probeJs) { raw ->
                                    if (completed.get()) return@evaluateJavascript
                                    val cleaned = raw?.trim()?.trim('"')?.replace("\\/", "/").orEmpty()
                                    if (cleaned.startsWith("http", ignoreCase = true) &&
                                        isSniffedMediaRequest(cleaned)
                                    ) {
                                        val cookies = runCatching {
                                            CookieManager.getInstance().getCookie(cleaned)
                                        }.getOrNull()
                                        val merged = buildForwardedHeaders(
                                            baseHeaders = baseHeaders,
                                            requestHeaders = null,
                                            cookieHeader = cookies,
                                            pageUrl = pageUrl,
                                        )
                                        finish(SniffedStreamResult(streamUrl = cleaned, headers = merged))
                                    }
                                }
                            }
                        }

                        cont.invokeOnCancellation {
                            wv.post {
                                destroyWebView(wv)
                            }
                        }

                        val extraHeaders = mutableMapOf<String, String>()
                        baseHeaders?.let { hdrs ->
                            for (i in 0 until hdrs.size) {
                                val name = hdrs.name(i)
                                if (!name.equals("User-Agent", ignoreCase = true)) {
                                    extraHeaders[name] = hdrs.value(i)
                                }
                            }
                        }
                        wv.loadUrl(pageUrl, extraHeaders)
                    } catch (e: Throwable) {
                        logcat(LogPriority.WARN, e) { "WebViewStreamSniffer failed for $pageUrl" }
                        finish(null)
                    }
                }
            }
        }
    }

    private fun destroyWebView(webView: WebView?) {
        if (webView == null) return
        runCatching {
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.clearHistory()
            webView.removeAllViews()
            webView.destroy()
        }
    }
}
