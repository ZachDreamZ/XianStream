package eu.kanade.tachiyomi.ui.player.engine

import android.net.Uri
import androidx.media3.datasource.DataSpec
import com.sun.net.httpserver.HttpServer
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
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
    fun `measures playback-start byte milestones across 5 runs on shared 250 KBps pipe`() {
        val runs = (1..5).map {
            measureMilestones(
                bytesPerSecond = 250_000,
                latencyMs = 80,
                targetsBytes = intArrayOf(64 * 1024, 256 * 1024, 512 * 1024, 1024 * 1024, 4 * 1024 * 1024),
            )
        }
        reportMilestones("IDM_250KBPS_80MS", runs)
        val median512k = medianOf(runs.mapNotNull { it[512 * 1024] })
        assertTrue(median512k < 10_000.0, "median 512 KiB ${median512k}ms")
    }

    @Test
    fun `measures playback-start byte milestones across 5 runs on slow 50 KBps 300ms pipe`() {
        val runs = (1..5).map {
            measureMilestones(
                bytesPerSecond = 50_000,
                latencyMs = 300,
                targetsBytes = intArrayOf(64 * 1024, 256 * 1024),
            )
        }
        reportMilestones("IDM_50KBPS_300MS", runs)
        val median256k = medianOf(runs.mapNotNull { it[256 * 1024] })
        assertTrue(median256k < 15_000.0, "slow-pipe 256 KiB ${median256k}ms")
    }

    @Test
    fun `reads the full object after a mid-file seek`() {
        val payload = ByteArray(FILE_SIZE) { index -> (index * 17).toByte() }
        val server = ThrottledRangeServer(payload, bytesPerSecond = 4_000_000, latencyMs = 5)
        server.start()
        try {
            val dataSource = openSource()
            val seekTo = 1_500_000L
            dataSource.open(DataSpec.Builder().setUri(uriFor(server)).setPosition(seekTo).build())
            val out = readAll(dataSource, payload.size - seekTo.toInt())
            dataSource.close()
            assertEquals(payload.size - seekTo.toInt(), out.size)
            assertArrayEquals(payload.copyOfRange(seekTo.toInt(), payload.size), out)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `dropped requests and mid-body truncation still serve exact bytes`() {
        val payload = ByteArray(FILE_SIZE) { index -> (index * 9).toByte() }
        val probeServer = ThrottledRangeServer(
            payload,
            bytesPerSecond = 2_000_000,
            latencyMs = 10,
            dropFirst = 1,
        )
        probeServer.start()
        try {
            val ds = openSource()
            ds.open(DataSpec(uriFor(probeServer)))
            val head = readExact(ds, 64 * 1024)
            ds.close()
            assertArrayEquals(payload.copyOfRange(0, head.size), head)
        } finally {
            probeServer.stop()
        }

        val dropChunk1Server = ThrottledRangeServer(
            payload,
            bytesPerSecond = 4_000_000,
            latencyMs = 10,
            dropRangeStartOnce = 1024 * 1024,
        )
        dropChunk1Server.start()
        try {
            val ds = openSource()
            ds.open(DataSpec(uriFor(dropChunk1Server)))
            val out = readExact(ds, 2 * 1024 * 1024)
            ds.close()
            assertArrayEquals(payload.copyOfRange(0, out.size), out)
        } finally {
            dropChunk1Server.stop()
        }

        val truncateServer = ThrottledRangeServer(
            payload,
            bytesPerSecond = 4_000_000,
            latencyMs = 10,
            truncateFirstBodyAtBytes = 100 * 1024,
        )
        truncateServer.start()
        try {
            val ds = openSource()
            ds.open(DataSpec(uriFor(truncateServer)))
            val out = readExact(ds, 1024 * 1024)
            ds.close()
            assertArrayEquals(payload.copyOfRange(0, out.size), out)
        } finally {
            truncateServer.stop()
        }
    }

    @Test
    fun `adaptive hedge rescues a stalled primary request`() {
        val payload = ByteArray(FILE_SIZE) { index -> (index * 23).toByte() }
        val server = ThrottledRangeServer(
            payload,
            bytesPerSecond = 4_000_000,
            latencyMs = 5,
            stallAfterBytesForFirstChunk = 64 * 1024,
            stallDurationMs = 5_000,
        )
        server.start()
        try {
            val telemetry = MutableStateFlow(IdmStreamTelemetry())
            val ds = openSource(telemetryFlow = telemetry)
            val startedNs = System.nanoTime()
            ds.open(DataSpec(uriFor(server)))
            val out = readExact(ds, 512 * 1024)
            val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000.0
            ds.close()
            println("IDM_HEDGE_SAVE elapsedMs=$elapsedMs hedgedSaves=${telemetry.value.hedgedSaves}")
            assertArrayEquals(payload.copyOfRange(0, out.size), out)
            assertTrue(telemetry.value.hedgedSaves >= 1, "expected hedge save, got ${telemetry.value.hedgedSaves}")
            assertTrue(elapsedMs < 4_000.0, "expected hedge to beat 5s stall, took ${elapsedMs}ms")
        } finally {
            server.stop()
        }
    }

    @Test
    fun `closing cancels in-flight sockets promptly`() {
        val payload = ByteArray(FILE_SIZE) { index -> (index * 5).toByte() }
        val server = ThrottledRangeServer(
            payload,
            bytesPerSecond = 100_000,
            latencyMs = 10,
        )
        server.start()
        try {
            val ds = openSource()
            ds.open(DataSpec(uriFor(server)))
            val first = readExact(ds, 16 * 1024)
            assertArrayEquals(payload.copyOfRange(0, first.size), first)
            val closeStartNs = System.nanoTime()
            ds.close()
            val closeMs = (System.nanoTime() - closeStartNs) / 1_000_000.0
            Thread.sleep(250)
            println("IDM_CLOSE_CANCEL closeMs=$closeMs activeServerHandlers=${server.activeHandlers.get()}")
            assertTrue(closeMs < 1_000.0, "close took ${closeMs}ms")
            assertEquals(0, server.activeHandlers.get(), "in-flight handlers remained open after close()")
        } finally {
            server.stop()
        }
    }

    @Test
    fun `low-end config streams full object accurately`() {
        val payload = ByteArray(4 * 1024 * 1024) { index -> (index * 13).toByte() }
        val server = ThrottledRangeServer(payload, bytesPerSecond = 500_000, latencyMs = 80)
        server.start()
        try {
            val ds = openSource(
                parallelConnections = 2,
                chunkSizeBytes = 256 * 1024,
                readAheadChunks = 4,
            )
            val startedNs = System.nanoTime()
            ds.open(DataSpec(uriFor(server)))
            val first256k = readExact(ds, 256 * 1024)
            val ms256k = (System.nanoTime() - startedNs) / 1_000_000.0
            val rest = readAll(ds, payload.size - first256k.size)
            ds.close()
            println("IDM_LOW_END 256kMs=$ms256k totalBytes=${first256k.size + rest.size}")
            assertArrayEquals(payload, first256k + rest)
        } finally {
            server.stop()
        }
    }

    private fun measureMilestones(
        bytesPerSecond: Int,
        latencyMs: Long,
        targetsBytes: IntArray,
    ): Map<Int, Double> {
        val payload = ByteArray(FILE_SIZE) { index -> (index * 17).toByte() }
        val server = ThrottledRangeServer(payload, bytesPerSecond, latencyMs)
        server.start()
        try {
            val ds = openSource()
            val results = LinkedHashMap<Int, Double>()
            val buffer = ByteArray(64 * 1024)
            val maxTarget = targetsBytes.max()
            var totalRead = 0
            var firstReadRecorded = false
            val startedNs = System.nanoTime()
            ds.open(DataSpec(uriFor(server)))
            while (totalRead < maxTarget) {
                val read = ds.read(buffer, 0, minOf(buffer.size, maxTarget - totalRead))
                if (read < 0) break
                if (!firstReadRecorded && read > 0) {
                    val ms = (System.nanoTime() - startedNs) / 1_000_000.0
                    results[-1] = ms
                    firstReadRecorded = true
                }
                for (i in 0 until read) {
                    assertEquals(payload[totalRead + i], buffer[i], "byte mismatch at ${totalRead + i}")
                }
                totalRead += read
                for (target in targetsBytes) {
                    if (totalRead >= target && !results.containsKey(target)) {
                        results[target] = (System.nanoTime() - startedNs) / 1_000_000.0
                    }
                }
            }
            ds.close()
            results[-2] = server.rangeRequests.get().toDouble()
            return results
        } finally {
            server.stop()
        }
    }

    private fun reportMilestones(label: String, runs: List<Map<Int, Double>>) {
        val keys = runs.first().keys.sorted()
        for (key in keys) {
            val values = runs.mapNotNull { it[key] }
            val name = when (key) {
                -2 -> "rangeRequests"
                -1 -> "firstReadMs"
                else -> "${key / 1024}KiB_ms"
            }
            val formatted = values.joinToString(",") { "%.1f".format(it) }
            println("$label $name runs=[$formatted] median=%.1f".format(medianOf(values)))
        }
    }

    private fun medianOf(values: List<Double>): Double {
        val sorted = values.sorted()
        return sorted[sorted.size / 2]
    }

    private fun readExact(dataSource: IdmMultiStreamDataSource, count: Int): ByteArray {
        val out = ByteArray(count)
        var filled = 0
        while (filled < count) {
            val read = dataSource.read(out, filled, count - filled)
            if (read < 0) break
            filled += read
        }
        return if (filled == count) out else out.copyOf(filled)
    }

    private fun readAll(dataSource: IdmMultiStreamDataSource, expected: Int): ByteArray {
        val out = ByteArray(expected)
        var filled = 0
        while (filled < expected) {
            val read = dataSource.read(out, filled, expected - filled)
            if (read < 0) break
            filled += read
        }
        return if (filled == expected) out else out.copyOf(filled)
    }

    private fun openSource(
        parallelConnections: Int = 8,
        chunkSizeBytes: Int = 1024 * 1024,
        readAheadChunks: Int = 12,
        telemetryFlow: MutableStateFlow<IdmStreamTelemetry>? = null,
    ): IdmMultiStreamDataSource {
        return IdmMultiStreamDataSource(
            okHttpClient = OkHttpClient.Builder()
                .readTimeout(60, TimeUnit.SECONDS)
                .build(),
            parallelConnections = parallelConnections,
            chunkSizeBytes = chunkSizeBytes,
            readAheadChunks = readAheadChunks,
            telemetryFlow = telemetryFlow,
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
        private val dropRangeStartOnce: Int = -1,
        private val truncateFirstBodyAtBytes: Int = -1,
        private val stallAfterBytesForFirstChunk: Int = -1,
        private val stallDurationMs: Long = 0L,
    ) {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        private val executor = Executors.newCachedThreadPool()
        val rangeRequests = AtomicInteger(0)
        val activeHandlers = AtomicInteger(0)
        private val seen = AtomicInteger(0)
        private val droppedRangeCount = AtomicInteger(0)
        private val truncatedCount = AtomicInteger(0)
        private val stalledCount = AtomicInteger(0)
        private val pipeLock = Any()
        private var nextFreeNs = System.nanoTime()

        val port: Int get() = server.address.port

        fun start() {
            server.executor = executor
            server.createContext("/episode.mp4") { exchange ->
                activeHandlers.incrementAndGet()
                try {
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
                        if (dropRangeStartOnce >= 0 && start == dropRangeStartOnce &&
                            droppedRangeCount.incrementAndGet() == 1
                        ) {
                            exchange.sendResponseHeaders(503, -1)
                            exchange.close()
                            return@createContext
                        }
                        status = 206
                        exchange.responseHeaders.add("Content-Range", "bytes $start-$end/${payload.size}")
                    }
                    exchange.responseHeaders.add("Accept-Ranges", "bytes")
                    val length = end - start + 1
                    exchange.sendResponseHeaders(status, length.toLong())
                    val shouldTruncate = truncateFirstBodyAtBytes > 0 &&
                        start == 0 && truncatedCount.incrementAndGet() == 1
                    val shouldStall = stallAfterBytesForFirstChunk >= 0 &&
                        start == 0 && stalledCount.incrementAndGet() == 1
                    exchange.responseBody.use { output ->
                        writeThrottled(
                            output = output,
                            start = start,
                            length = length,
                            truncateAt = if (shouldTruncate) truncateFirstBodyAtBytes else -1,
                            stallAt = if (shouldStall) stallAfterBytesForFirstChunk else -1,
                        )
                    }
                } catch (_: Exception) {
                    // Client closed or aborted mid-transfer.
                } finally {
                    activeHandlers.decrementAndGet()
                }
            }
            server.start()
        }

        fun stop() {
            server.stop(0)
            executor.shutdownNow()
        }

        private fun writeThrottled(
            output: OutputStream,
            start: Int,
            length: Int,
            truncateAt: Int,
            stallAt: Int,
        ) {
            var sent = 0
            val step = 8 * 1024
            var stalledOnce = false
            while (sent < length) {
                if (truncateAt in 0..sent) {
                    throw RuntimeException("simulated mid-body drop at $sent")
                }
                if (stallAt in 0..sent && !stalledOnce) {
                    stalledOnce = true
                    Thread.sleep(stallDurationMs)
                }
                val n = minOf(step, length - sent)
                consume(n)
                output.write(payload, start + sent, n)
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
        private const val FILE_SIZE = 8 * 1024 * 1024
    }
}
