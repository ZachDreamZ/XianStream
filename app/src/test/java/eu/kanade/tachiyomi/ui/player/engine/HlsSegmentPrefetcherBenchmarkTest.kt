package eu.kanade.tachiyomi.ui.player.engine

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.SimpleCache
import com.sun.net.httpserver.HttpServer
import io.mockk.every
import io.mockk.mockk
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.OutputStream
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@OptIn(UnstableApi::class)
class HlsSegmentPrefetcherBenchmarkTest {

    @Test
    fun `STATE_READY gating keeps seg0 uncontended and faster`() {
        val beforeRuns = (1..2).map { runStartupScenario(deferPrefetch = false, bps = 1_000_000, latencyMs = 40) }
        val afterRuns = (1..2).map { runStartupScenario(deferPrefetch = true, bps = 1_000_000, latencyMs = 40) }
        val beforeMed = medianOf(beforeRuns.map { it.seg0Ms })
        val afterMed = medianOf(afterRuns.map { it.seg0Ms })
        assertTrue(afterRuns.all { it.segRequestsAtSeg0 == 1 }, "expected single seg request before STATE_READY")
        assertTrue(afterMed < beforeMed, "expected gated seg0 ($afterMed) < contended ($beforeMed)")
    }

    @Test
    fun `mid-episode resume skips earlier segments when startPositionMs is set`() {
        val cache = stubCache()
        val server = ThrottledHlsServer(bytesPerSecond = 2_000_000, latencyMs = 10)
        server.start()
        val client = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
        val prefetcher = HlsSegmentPrefetcher(client, cache, parallelConnections = 4)
        try {
            val playlistUrl = "http://127.0.0.1:${server.port}/master.m3u8"
            // 16 segments * 4.0s each; 40_000ms starts at seg10 (40s..44s).
            prefetcher.startPrefetching(playlistUrl, maxSegmentsAhead = 6, startPositionMs = 40_000L)
            val deadlineNs = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (server.requestedSegs.size < 6 && System.nanoTime() < deadlineNs) {
                Thread.sleep(25)
            }
            assertTrue(server.requestedSegs.contains(10), "expected seg10 to be prefetched: ${server.requestedSegs}")
            assertTrue(
                (0..9).none { server.requestedSegs.contains(it) },
                "expected segments 0..9 to be skipped: ${server.requestedSegs}",
            )
            assertFalse(server.requestedSegs.contains(0))
        } finally {
            prefetcher.release()
            server.stop()
        }
    }

    @Test
    fun `dropped segment does not crash prefetcher and retries playhead cleanly`() {
        val cache = stubCache()
        val server = ThrottledHlsServer(bytesPerSecond = 2_000_000, latencyMs = 10, dropSegOnce = 1)
        server.start()
        val client = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
        val prefetcher = HlsSegmentPrefetcher(client, cache, parallelConnections = 4)
        try {
            val playlistUrl = "http://127.0.0.1:${server.port}/master.m3u8"
            prefetcher.startPrefetching(playlistUrl, maxSegmentsAhead = 6)
            val seg0 = fetchBytes(client, "http://127.0.0.1:${server.port}/seg0.ts")
            assertEquals(SEGMENT_BYTES, seg0.size)
            val deadlineNs = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (server.requestedSegs.size < 6 && System.nanoTime() < deadlineNs) {
                Thread.sleep(25)
            }
            assertTrue(server.requestedSegs.containsAll(listOf(0, 1, 2, 3, 4, 5)))
        } finally {
            prefetcher.release()
            server.stop()
        }
    }

    @Test
    fun `low-end 2-connection gating keeps seg0 uncontended`() {
        val result = runStartupScenario(
            deferPrefetch = true,
            bps = 1_000_000,
            latencyMs = 40,
            parallel = 2,
            maxAhead = 6,
        )
        assertEquals(1, result.segRequestsAtSeg0)
    }

    private data class ScenarioResult(
        val seg0Ms: Double,
        val segRequestsAtSeg0: Int,
    )

    private fun runStartupScenario(
        deferPrefetch: Boolean,
        bps: Int,
        latencyMs: Long,
        parallel: Int = 8,
        maxAhead: Int = 12,
    ): ScenarioResult {
        val cache = stubCache()
        val server = ThrottledHlsServer(bytesPerSecond = bps, latencyMs = latencyMs)
        server.start()
        val client = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
        val prefetcher = HlsSegmentPrefetcher(client, cache, parallelConnections = parallel)
        try {
            val playlistUrl = "http://127.0.0.1:${server.port}/master.m3u8"
            val startedNs = System.nanoTime()
            if (!deferPrefetch) {
                prefetcher.startPrefetching(playlistUrl, maxSegmentsAhead = maxAhead)
            }
            val manifest = fetchBytes(client, "http://127.0.0.1:${server.port}/media.m3u8")
            assertTrue(manifest.isNotEmpty())
            val seg0 = fetchBytes(client, "http://127.0.0.1:${server.port}/seg0.ts")
            val seg0Ms = (System.nanoTime() - startedNs) / 1_000_000.0
            val segReqAt0 = server.segRequests.get()
            assertEquals(SEGMENT_BYTES, seg0.size)

            if (deferPrefetch) {
                prefetcher.startPrefetching(playlistUrl, maxSegmentsAhead = maxAhead)
            }
            val seg1 = fetchBytes(client, "http://127.0.0.1:${server.port}/seg1.ts")
            assertEquals(SEGMENT_BYTES, seg1.size)
            return ScenarioResult(seg0Ms, segReqAt0)
        } finally {
            prefetcher.release()
            server.stop()
        }
    }

    private fun medianOf(values: List<Double>): Double {
        val sorted = values.sorted()
        return sorted[sorted.size / 2]
    }

    private fun fetchBytes(client: OkHttpClient, url: String): ByteArray {
        client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
            check(resp.isSuccessful) { "HTTP ${resp.code} for $url" }
            return resp.body.bytes()
        }
    }

    private fun stubCache(): SimpleCache {
        // Plain JVM unit tests do not mock android.os.ConditionVariable inside SimpleCache().
        return mockk(relaxed = true) {
            every { isCached(any(), any(), any()) } returns false
            every { cacheSpace } returns 0L
        }
    }

    private class ThrottledHlsServer(
        private val bytesPerSecond: Int,
        private val latencyMs: Long,
        private val dropSegOnce: Int = -1,
    ) {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        private val executor = Executors.newCachedThreadPool()
        private val segPayload = ByteArray(SEGMENT_BYTES) { index -> (index * 31).toByte() }
        private val droppedOnce = AtomicInteger(0)
        val segRequests = AtomicInteger(0)
        val requestedSegs: MutableSet<Int> = ConcurrentHashMap.newKeySet()
        private val pipeLock = Any()
        private var nextFreeNs = System.nanoTime()

        val port: Int get() = server.address.port

        fun start() {
            server.executor = executor
            server.createContext("/master.m3u8") { exchange ->
                Thread.sleep(latencyMs)
                val body = (
                    "#EXTM3U\n" +
                        "#EXT-X-STREAM-INF:BANDWIDTH=2000000\n" +
                        "media.m3u8\n"
                    ).toByteArray()
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            server.createContext("/media.m3u8") { exchange ->
                Thread.sleep(latencyMs)
                val lines = buildString {
                    append("#EXTM3U\n#EXT-X-TARGETDURATION:4\n")
                    for (i in 0 until SEGMENT_COUNT) {
                        append("#EXTINF:4.0,\nseg$i.ts\n")
                    }
                    append("#EXT-X-ENDLIST\n")
                }.toByteArray()
                exchange.sendResponseHeaders(200, lines.size.toLong())
                exchange.responseBody.use { it.write(lines) }
            }
            for (i in 0 until SEGMENT_COUNT) {
                server.createContext("/seg$i.ts") { exchange ->
                    segRequests.incrementAndGet()
                    requestedSegs.add(i)
                    Thread.sleep(latencyMs)
                    if (dropSegOnce == i && droppedOnce.incrementAndGet() == 1) {
                        exchange.sendResponseHeaders(503, -1)
                        exchange.close()
                        return@createContext
                    }
                    exchange.sendResponseHeaders(200, segPayload.size.toLong())
                    exchange.responseBody.use { out ->
                        writeThrottled(out, segPayload)
                    }
                }
            }
            server.start()
        }

        fun stop() {
            server.stop(0)
            executor.shutdownNow()
        }

        private fun writeThrottled(output: OutputStream, data: ByteArray) {
            var sent = 0
            val step = 8 * 1024
            while (sent < data.size) {
                val n = minOf(step, data.size - sent)
                consume(n)
                output.write(data, sent, n)
                output.flush()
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
        private const val SEGMENT_BYTES = 256 * 1024
        private const val SEGMENT_COUNT = 16
    }
}
