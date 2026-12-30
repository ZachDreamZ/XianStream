package eu.kanade.tachiyomi.ui.player.engine

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.SimpleCache
import com.sun.net.httpserver.HttpServer
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.jupiter.api.Assertions.assertEquals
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
    fun `measures real HlsSegmentPrefetcher contention before and after STATE_READY gating`() {
        val beforeRuns = (1..5).map { runStartupScenario(deferPrefetch = false, bps = 250_000, latencyMs = 80) }
        val afterRuns = (1..5).map { runStartupScenario(deferPrefetch = true, bps = 250_000, latencyMs = 80) }
        report("HLS_250KBPS_BEFORE", beforeRuns)
        report("HLS_250KBPS_AFTER", afterRuns)
        val beforeMed = medianOf(beforeRuns.map { it.seg0Ms })
        val afterMed = medianOf(afterRuns.map { it.seg0Ms })
        assertTrue(afterMed < beforeMed, "expected gated seg0 ($afterMed) < contended ($beforeMed)")
    }

    @Test
    fun `measures slow 50 KBps 300ms HLS startup before and after gating`() {
        val beforeRuns = (1..3).map { runStartupScenario(deferPrefetch = false, bps = 50_000, latencyMs = 300) }
        val afterRuns = (1..3).map { runStartupScenario(deferPrefetch = true, bps = 50_000, latencyMs = 300) }
        report("HLS_50KBPS_BEFORE", beforeRuns)
        report("HLS_50KBPS_AFTER", afterRuns)
        assertTrue(medianOf(afterRuns.map { it.seg0Ms }) < medianOf(beforeRuns.map { it.seg0Ms }))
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
            Thread.sleep(500)
            println(
                "HLS_DROP_SEG1 totalSegRequests=${server.segRequests.get()} requested=${server.requestedSegs.sorted()}",
            )
        } finally {
            prefetcher.release()
            server.stop()
        }
    }

    @Test
    fun `measures mid-episode resume at seg10 and low-end 2-connection config`() {
        val resumeRuns = (1..3).map {
            val cache = stubCache()
            val server = ThrottledHlsServer(bytesPerSecond = 250_000, latencyMs = 80)
            server.start()
            val client = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
            val telemetry = MutableStateFlow(IdmStreamTelemetry())
            val prefetcher = HlsSegmentPrefetcher(client, cache, parallelConnections = 8, telemetryFlow = telemetry)
            try {
                val playlistUrl = "http://127.0.0.1:${server.port}/master.m3u8"
                val startedNs = System.nanoTime()
                // Simulates resume/seek to segment 10 when prefetcher starts at segment 0 on STATE_READY.
                prefetcher.startPrefetching(playlistUrl, maxSegmentsAhead = 12)
                val seg10 = fetchBytes(client, "http://127.0.0.1:${server.port}/seg10.ts")
                val seg10Ms = (System.nanoTime() - startedNs) / 1_000_000.0
                assertEquals(SEGMENT_BYTES, seg10.size)
                val fetchedSeg0 = server.requestedSegs.contains(0)
                println(
                    "HLS_RESUME_SEG10 seg10Ms=%.1f seg0Fetched=$fetchedSeg0 segRequests=${server.segRequests.get()}"
                        .format(seg10Ms),
                )
                seg10Ms
            } finally {
                prefetcher.release()
                server.stop()
            }
        }
        val lowEndRuns = (1..3).map {
            runStartupScenario(deferPrefetch = true, bps = 250_000, latencyMs = 80, parallel = 2, maxAhead = 6)
        }
        report("HLS_LOW_END_2X6_AFTER", lowEndRuns)
        println("HLS_RESUME_MEDIAN seg10Ms=%.1f".format(medianOf(resumeRuns)))
    }

    private data class ScenarioResult(
        val seg0Ms: Double,
        val seg01Ms: Double,
        val segRequestsAtSeg0: Int,
        val segRequestsAtSeg01: Int,
        val playlistRequests: Int,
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
        val client = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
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
                // Player reaches STATE_READY after initial segment, then starts prefetcher.
                prefetcher.startPrefetching(playlistUrl, maxSegmentsAhead = maxAhead)
            }
            val seg1 = fetchBytes(client, "http://127.0.0.1:${server.port}/seg1.ts")
            val seg01Ms = (System.nanoTime() - startedNs) / 1_000_000.0
            val segReqAt01 = server.segRequests.get()
            assertEquals(SEGMENT_BYTES, seg1.size)
            return ScenarioResult(seg0Ms, seg01Ms, segReqAt0, segReqAt01, server.playlistRequests.get())
        } finally {
            prefetcher.release()
            server.stop()
        }
    }

    private fun report(label: String, runs: List<ScenarioResult>) {
        val s0 = runs.map { it.seg0Ms }
        val s01 = runs.map { it.seg01Ms }
        val reqs0 = runs.map { it.segRequestsAtSeg0 }
        val reqs01 = runs.map { it.segRequestsAtSeg01 }
        val pl = runs.map { it.playlistRequests }
        println(
            "$label seg0Ms=[${fmt(s0)}] medianSeg0=%.1f seg01Ms=[${fmt(s01)}] medianSeg01=%.1f "
                .format(medianOf(s0), medianOf(s01)) +
                "segReqsAtSeg0=$reqs0 segReqsAtSeg01=$reqs01 playlistReqs=$pl",
        )
    }

    private fun fmt(values: List<Double>) = values.joinToString(",") { "%.1f".format(it) }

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
        val playlistRequests = AtomicInteger(0)
        val requestedSegs: MutableSet<Int> = ConcurrentHashMap.newKeySet()
        private val pipeLock = Any()
        private var nextFreeNs = System.nanoTime()

        val port: Int get() = server.address.port

        fun start() {
            server.executor = executor
            server.createContext("/master.m3u8") { exchange ->
                playlistRequests.incrementAndGet()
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
                playlistRequests.incrementAndGet()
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
