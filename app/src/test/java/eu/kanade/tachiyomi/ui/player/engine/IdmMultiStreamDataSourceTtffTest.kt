package eu.kanade.tachiyomi.ui.player.engine

import android.net.Uri
import androidx.media3.datasource.DataSpec
import com.sun.net.httpserver.HttpServer
import io.mockk.every
import io.mockk.mockk
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.OutputStream
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class IdmMultiStreamDataSourceTtffTest {

    @Test
    fun `first read returns before the playhead chunk finishes on a slow shared pipe`() {
        val times = DoubleArray(3)
        repeat(3) { index ->
            times[index] = measureFirstRead(
                bytesPerSecond = 250_000,
                latencyMs = 80,
            )
        }
        val median = times.sorted()[1]
        println("IDM_TTFF_REPEAT ${times.joinToString()} medianMs=$median")
        assertTrue(median < 2_000.0, "median first read ${median}ms")
    }

    @Test
    fun `first read stays fast on a 50 KBps high-latency pipe`() {
        val firstReadMs = measureFirstRead(
            bytesPerSecond = 50_000,
            latencyMs = 300,
        )
        println("IDM_TTFF_BAD firstReadMs=$firstReadMs")
        // 64 KiB at 50 KB/s is ~1.3s plus RTT; a full 1 MiB wait would be >20s.
        assertTrue(firstReadMs < 4_000.0, "slow-pipe first read ${firstReadMs}ms")
    }

    @Test
    fun `reads the full object after a mid-file seek`() {
        val payload = ByteArray(FILE_SIZE) { index -> (index * 17).toByte() }
        val server = ThrottledRangeServer(payload, bytesPerSecond = 4_000_000, latencyMs = 5)
        server.start()
        try {
            val dataSource = openSource(server)
            val seekTo = 1_500_000L
            dataSource.open(DataSpec.Builder().setUri(uriFor(server)).setPosition(seekTo).build())
            val out = ByteArray(payload.size - seekTo.toInt())
            var filled = 0
            while (filled < out.size) {
                val read = dataSource.read(out, filled, out.size - filled)
                if (read < 0) break
                filled += read
            }
            dataSource.close()
            assertEquals(out.size, filled)
            assertArrayEquals(payload.copyOfRange(seekTo.toInt(), payload.size), out)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `dropped first range request retries and still serves bytes`() {
        val payload = ByteArray(FILE_SIZE) { index -> (index * 9).toByte() }
        val server = ThrottledRangeServer(
            payload,
            bytesPerSecond = 2_000_000,
            latencyMs = 10,
            dropFirst = 1,
        )
        server.start()
        try {
            val dataSource = openSource(server)
            dataSource.open(DataSpec(uriFor(server)))
            val buffer = ByteArray(8 * 1024)
            val read = dataSource.read(buffer, 0, buffer.size)
            dataSource.close()
            assertTrue(read > 0)
            assertEquals(payload[0], buffer[0])
        } finally {
            server.stop()
        }
    }

    private fun measureFirstRead(bytesPerSecond: Int, latencyMs: Long): Double {
        val payload = ByteArray(FILE_SIZE) { index -> (index * 17).toByte() }
        val server = ThrottledRangeServer(payload, bytesPerSecond, latencyMs)
        server.start()
        try {
            val dataSource = openSource(server)
            val startedAt = System.nanoTime()
            dataSource.open(DataSpec(uriFor(server)))
            val buffer = ByteArray(64 * 1024)
            val read = dataSource.read(buffer, 0, buffer.size)
            val firstReadMs = (System.nanoTime() - startedAt) / 1_000_000.0
            dataSource.close()
            println(
                "IDM_TTFF firstReadMs=$firstReadMs read=$read " +
                    "bps=$bytesPerSecond latencyMs=$latencyMs " +
                    "rangeRequests=${server.rangeRequests.get()} java=${System.getProperty("java.version")}",
            )
            assertTrue(read > 0, "first read should return streamed bytes")
            assertEquals(payload[0], buffer[0])
            return firstReadMs
        } finally {
            server.stop()
        }
    }

    private fun openSource(server: ThrottledRangeServer): IdmMultiStreamDataSource {
        return IdmMultiStreamDataSource(
            okHttpClient = OkHttpClient.Builder()
                .readTimeout(60, TimeUnit.SECONDS)
                .build(),
            parallelConnections = 8,
            chunkSizeBytes = 1024 * 1024,
            readAheadChunks = 12,
        )
    }

    private fun uriFor(server: ThrottledRangeServer): Uri {
        val url = "http://127.0.0.1:${server.port}/episode.mp4"
        val uri = mockk<Uri>()
        every { uri.toString() } returns url
        return uri
    }

    private class ThrottledRangeServer(
        private val payload: ByteArray,
        private val bytesPerSecond: Int,
        private val latencyMs: Long,
        private val dropFirst: Int = 0,
    ) {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        private val executor = Executors.newCachedThreadPool()
        val rangeRequests = AtomicInteger(0)
        private val seen = AtomicInteger(0)
        private val pipeLock = Any()
        private var nextFreeNs = System.nanoTime()

        val port: Int get() = server.address.port

        fun start() {
            server.executor = executor
            server.createContext("/episode.mp4") { exchange ->
                val n = seen.incrementAndGet()
                Thread.sleep(latencyMs)
                if (dropFirst > 0 && n <= dropFirst) {
                    exchange.sendResponseHeaders(503, -1)
                    exchange.close()
                    return@createContext
                }
                val range = exchange.requestHeaders.getFirst("Range")
                var start = 0
                var end = payload.lastIndex
                var status = 200
                if (range != null && range.startsWith("bytes=")) {
                    rangeRequests.incrementAndGet()
                    val spec = range.removePrefix("bytes=")
                    val parts = spec.split("-", limit = 2)
                    start = parts[0].toInt()
                    end = if (parts.size > 1 && parts[1].isNotEmpty()) {
                        parts[1].toInt()
                    } else {
                        payload.lastIndex
                    }
                    end = minOf(end, payload.lastIndex)
                    status = 206
                    exchange.responseHeaders.add("Content-Range", "bytes $start-$end/${payload.size}")
                }
                exchange.responseHeaders.add("Accept-Ranges", "bytes")
                val length = end - start + 1
                exchange.sendResponseHeaders(status, length.toLong())
                exchange.responseBody.use { output ->
                    writeThrottled(output, start, length)
                }
            }
            server.start()
        }

        fun stop() {
            server.stop(0)
            executor.shutdownNow()
        }

        private fun writeThrottled(output: OutputStream, start: Int, length: Int) {
            var sent = 0
            val step = 8 * 1024
            while (sent < length) {
                val n = minOf(step, length - sent)
                consume(n)
                output.write(payload, start + sent, n)
                sent += n
            }
        }

        private fun consume(n: Int) {
            val waitNs: Long
            synchronized(pipeLock) {
                val now = System.nanoTime()
                val startAt = maxOf(now, nextFreeNs)
                val durationNs = n * 1_000_000_000L / bytesPerSecond
                nextFreeNs = startAt + durationNs
                waitNs = startAt + durationNs - System.nanoTime()
            }
            if (waitNs > 0) {
                TimeUnit.NANOSECONDS.sleep(waitNs)
            }
        }
    }

    companion object {
        private const val FILE_SIZE = 8 * 1024 * 1024
    }
}
