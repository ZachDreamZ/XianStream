package eu.kanade.tachiyomi.ui.player.engine

import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class CastProxySession(
    val streamUrl: String,
    val port: Int,
    val token: String,
)

/**
 * Lightweight LAN HTTP/1.1 Range-capable streaming proxy for Smart TVs, DLNA renderers,
 * Chromecast receivers, and external players.
 *
 * Injects the donghua extension's custom `Referer`, `Cookie`, and `User-Agent` headers
 * on every upstream request so LAN receivers never hit HTTP 403 Forbidden, and supports
 * direct byte-range serving for locally downloaded offline episodes.
 */
class LocalCastProxyServer(
    private val okHttpClient: OkHttpClient,
) {
    private val running = AtomicBoolean(false)
    private var serverSocket: ServerSocket? = null
    private var executor: ExecutorService? = null
    private var acceptThread: Thread? = null

    @Volatile
    private var activeToken: String = ""

    @Volatile
    private var targetUrl: String = ""

    @Volatile
    private var targetHeaders: Headers? = null

    @Volatile
    private var targetMimeType: String = "video/mp4"

    fun startOrUpdate(
        streamUrl: String,
        headers: Headers?,
        bindHost: String? = null,
    ): CastProxySession {
        targetUrl = streamUrl
        targetHeaders = headers
        targetMimeType = inferMimeType(streamUrl)
        val token = UUID.randomUUID().toString().replace("-", "").take(12)
        activeToken = token

        if (running.compareAndSet(false, true)) {
            val socket = ServerSocket(0)
            serverSocket = socket
            val pool = Executors.newCachedThreadPool()
            executor = pool
            val thread = Thread(
                {
                    while (running.get()) {
                        val client = try {
                            socket.accept()
                        } catch (_: Exception) {
                            break
                        }
                        pool.execute { handleClient(client) }
                    }
                },
                "XianStreamCastProxy",
            )
            thread.isDaemon = true
            acceptThread = thread
            thread.start()
        }

        val port = serverSocket?.localPort ?: 0
        val host = bindHost ?: findLanIpv4Address() ?: "127.0.0.1"
        val ext = inferExtension(streamUrl)
        val url = "http://$host:$port/stream/$token/episode.$ext"
        return CastProxySession(streamUrl = url, port = port, token = token)
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { executor?.shutdownNow() }
        executor = null
        acceptThread = null
    }

    private fun handleClient(client: Socket) {
        client.use { sock ->
            sock.soTimeout = 15_000
            val reader = BufferedReader(InputStreamReader(BufferedInputStream(sock.getInputStream())))
            val out = BufferedOutputStream(sock.getOutputStream())
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase(Locale.US)
            val path = parts[1]

            var rangeHeader: String? = null
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Range:", ignoreCase = true)) {
                    rangeHeader = line.substringAfter(':').trim()
                }
            }

            if (method != "GET" && method != "HEAD") {
                writeStatus(out, 405, "Method Not Allowed")
                return
            }

            val expectedPrefix = "/stream/$activeToken/"
            if (activeToken.isEmpty() || !path.startsWith(expectedPrefix)) {
                writeStatus(out, 404, "Not Found")
                return
            }

            val src = targetUrl
            if (src.startsWith("file:", ignoreCase = true)) {
                serveLocalFile(src, method, rangeHeader, out)
            } else {
                serveRemoteStream(src, targetHeaders, method, rangeHeader, out)
            }
        }
    }

    private fun serveLocalFile(
        fileUri: String,
        method: String,
        rangeHeader: String?,
        out: BufferedOutputStream,
    ) {
        val file = runCatching { File(URI(fileUri)) }.getOrNull()
        if (file == null || !file.exists() || !file.isFile) {
            writeStatus(out, 404, "Not Found")
            return
        }
        val totalLen = file.length()
        val parsedRange = parseByteRange(rangeHeader, totalLen)
        val start = parsedRange?.first ?: 0L
        val end = parsedRange?.second ?: (totalLen - 1L).coerceAtLeast(0L)
        val contentLen = if (totalLen == 0L) 0L else (end - start + 1L)

        val headers = StringBuilder()
        if (parsedRange != null) {
            headers.append("HTTP/1.1 206 Partial Content\r\n")
            headers.append("Content-Range: bytes $start-$end/$totalLen\r\n")
        } else {
            headers.append("HTTP/1.1 200 OK\r\n")
        }
        headers.append("Content-Type: $targetMimeType\r\n")
        headers.append("Accept-Ranges: bytes\r\n")
        headers.append("Content-Length: $contentLen\r\n")
        headers.append("Access-Control-Allow-Origin: *\r\n")
        headers.append("Connection: close\r\n\r\n")
        out.write(headers.toString().toByteArray(Charsets.US_ASCII))
        out.flush()

        if (method == "HEAD" || contentLen <= 0L) return

        RandomAccessFile(file, "r").use { raf ->
            raf.seek(start)
            val buf = ByteArray(64 * 1024)
            var remaining = contentLen
            while (remaining > 0L) {
                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                val read = raf.read(buf, 0, toRead)
                if (read == -1) break
                out.write(buf, 0, read)
                remaining -= read
            }
            out.flush()
        }
    }

    private fun serveRemoteStream(
        srcUrl: String,
        injectedHeaders: Headers?,
        method: String,
        rangeHeader: String?,
        out: BufferedOutputStream,
    ) {
        val reqBuilder = Request.Builder().url(srcUrl)
        injectedHeaders?.forEach { (k, v) ->
            if (!k.equals("Range", ignoreCase = true) && !k.equals("Host", ignoreCase = true)) {
                reqBuilder.header(k, v)
            }
        }
        if (!rangeHeader.isNullOrBlank()) {
            reqBuilder.header("Range", rangeHeader)
        }
        if (method == "HEAD") {
            reqBuilder.head()
        }

        try {
            okHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val statusLine = "HTTP/1.1 ${resp.code} ${resp.message.ifBlank { "OK" }}\r\n"
                val hdrs = StringBuilder(statusLine)
                val ct = resp.header("Content-Type") ?: targetMimeType
                hdrs.append("Content-Type: $ct\r\n")
                resp.header("Content-Length")?.let { hdrs.append("Content-Length: $it\r\n") }
                resp.header("Content-Range")?.let { hdrs.append("Content-Range: $it\r\n") }
                hdrs.append("Accept-Ranges: ${resp.header("Accept-Ranges") ?: "bytes"}\r\n")
                hdrs.append("Access-Control-Allow-Origin: *\r\n")
                hdrs.append("Connection: close\r\n\r\n")
                out.write(hdrs.toString().toByteArray(Charsets.US_ASCII))
                out.flush()

                if (method == "HEAD") return
                val buf = ByteArray(64 * 1024)
                resp.body.byteStream().use { input ->
                    while (true) {
                        val read = input.read(buf)
                        if (read == -1) break
                        out.write(buf, 0, read)
                    }
                    out.flush()
                }
            }
        } catch (_: Exception) {
            runCatching { writeStatus(out, 502, "Bad Gateway") }
        }
    }

    private fun writeStatus(out: BufferedOutputStream, code: Int, message: String) {
        val body = "HTTP/1.1 $code $message\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
        out.write(body.toByteArray(Charsets.US_ASCII))
        out.flush()
    }

    companion object {
        fun parseByteRange(rangeHeader: String?, totalLength: Long): Pair<Long, Long>? {
            if (rangeHeader.isNullOrBlank() || totalLength <= 0L) return null
            if (!rangeHeader.startsWith("bytes=", ignoreCase = true)) return null
            val spec = rangeHeader.substringAfter('=').substringBefore(',').trim()
            val dashIdx = spec.indexOf('-')
            if (dashIdx < 0) return null
            val startStr = spec.substring(0, dashIdx).trim()
            val endStr = spec.substring(dashIdx + 1).trim()

            return if (startStr.isEmpty()) {
                val suffix = endStr.toLongOrNull() ?: return null
                val start = (totalLength - suffix).coerceAtLeast(0L)
                start to (totalLength - 1L)
            } else {
                val start = startStr.toLongOrNull()?.coerceIn(0L, totalLength - 1L) ?: return null
                val end = endStr.toLongOrNull()?.coerceIn(start, totalLength - 1L) ?: (totalLength - 1L)
                start to end
            }
        }

        fun inferExtension(url: String): String {
            val clean = url.lowercase(Locale.US).substringBefore('?')
            return when {
                clean.endsWith(".m3u8") -> "m3u8"
                clean.endsWith(".mkv") -> "mkv"
                clean.endsWith(".webm") -> "webm"
                clean.endsWith(".ts") -> "ts"
                else -> "mp4"
            }
        }

        fun inferMimeType(url: String): String = when (inferExtension(url)) {
            "m3u8" -> "application/vnd.apple.mpegurl"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "ts" -> "video/mp2t"
            else -> "video/mp4"
        }

        fun findLanIpv4Address(): String? {
            return runCatching {
                val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching null
                while (ifaces.hasMoreElements()) {
                    val iface = ifaces.nextElement()
                    if (!iface.isUp || iface.isLoopback) continue
                    val addrs = iface.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            return@runCatching addr.hostAddress
                        }
                    }
                }
                null
            }.getOrNull()
        }
    }
}
