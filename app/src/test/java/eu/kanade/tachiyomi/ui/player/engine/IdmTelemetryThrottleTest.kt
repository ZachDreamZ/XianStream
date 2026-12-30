package eu.kanade.tachiyomi.ui.player.engine

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSpec
import com.sun.net.httpserver.HttpServer
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class IdmTelemetryThrottleTest {

    @Test
    fun `throttles telemetry emissions across rapid read calls while keeping open and close immediate`() = runBlocking {
        val payload = ByteArray(2 * 1024 * 1024) { (it * 31).toByte() }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val executor = Executors.newCachedThreadPool()
        server.executor = executor
        server.createContext("/video.mp4") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            if (range == "bytes=0-0") {
                exchange.responseHeaders.add("Accept-Ranges", "bytes")
                exchange.responseHeaders.add("Content-Range", "bytes 0-0/${payload.size}")
                exchange.sendResponseHeaders(206, 1L)
                exchange.responseBody.use { it.write(payload, 0, 1) }
                return@createContext
            }
            val bounds = range?.removePrefix("bytes=")?.split("-")
            val start = bounds?.getOrNull(0)?.toIntOrNull() ?: 0
            val end = bounds?.getOrNull(1)?.toIntOrNull()?.coerceAtMost(payload.size - 1) ?: (payload.size - 1)
            val len = end - start + 1
            exchange.responseHeaders.add("Accept-Ranges", "bytes")
            exchange.responseHeaders.add("Content-Range", "bytes $start-$end/${payload.size}")
            exchange.sendResponseHeaders(206, len.toLong())
            exchange.responseBody.use { it.write(payload, start, len) }
        }
        server.start()

        val telemetryFlow = MutableStateFlow(IdmStreamTelemetry())
        val emissions = AtomicInteger(0)
        val activeSeen = AtomicInteger(0)
        val collector = async(Dispatchers.Default) {
            telemetryFlow.collect { state ->
                emissions.incrementAndGet()
                if (state.isIdmActive) activeSeen.incrementAndGet()
            }
        }
        delay(20)
        val baseline = emissions.get()

        try {
            val url = "http://127.0.0.1:${server.address.port}/video.mp4"
            val uri = mockk<Uri>(relaxed = true) {
                every { this@mockk.toString() } returns url
                every { scheme } returns "http"
            }
            val client = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
            val dataSource = IdmMultiStreamDataSource(
                okHttpClient = client,
                parallelConnections = 4,
                chunkSizeBytes = 256 * 1024,
                readAheadChunks = 4,
                telemetryFlow = telemetryFlow,
            )

            dataSource.open(DataSpec.Builder().setUri(uri).build())
            val buf = ByteArray(8 * 1024)
            var totalRead = 0
            var readCalls = 0
            while (totalRead < payload.size) {
                val n = dataSource.read(buf, 0, buf.size)
                if (n == C.RESULT_END_OF_INPUT) break
                totalRead += n
                readCalls++
            }
            dataSource.close()
            delay(30)

            val delta = emissions.get() - baseline
            println("IDM_TELEMETRY readCalls=$readCalls emissions=$delta activeSeen=${activeSeen.get()}")
            assertEquals(payload.size, totalRead)
            assertTrue(readCalls >= 200, "expected >=200 read calls, got $readCalls")
            assertTrue(activeSeen.get() >= 1, "expected open telemetry emission")
            assertFalse(telemetryFlow.value.isIdmActive, "expected Idle telemetry after close")
            assertEquals("Idle", telemetryFlow.value.modeLabel)
            assertTrue(delta <= 10, "expected throttled telemetry emissions (<=10), got $delta for $readCalls reads")
        } finally {
            collector.cancel()
            server.stop(0)
            executor.shutdownNow()
        }
    }
}
