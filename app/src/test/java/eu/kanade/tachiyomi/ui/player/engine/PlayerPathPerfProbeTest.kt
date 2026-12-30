package eu.kanade.tachiyomi.ui.player.engine

import eu.kanade.tachiyomi.source.model.Video
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.jupiter.api.Test
import java.lang.management.ManagementFactory
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.system.measureNanoTime

/**
 * Temporary player-path performance probes for the 10WH player hunt.
 * Prints measured timings to stdout; assertions only guard against accidental emptiness.
 */
class PlayerPathPerfProbeTest {

    private val threadMx = ManagementFactory.getThreadMXBean()

    @Test
    fun probeAssResolveVsDualBinarySearchAndShift() {
        val cueCount = 5_000
        val ass = buildString(cueCount * 64) {
            appendLine("[Script Info]")
            appendLine("PlayResX: 1920")
            appendLine("PlayResY: 1080")
            appendLine("[V4+ Styles]")
            appendLine(
                "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, " +
                    "BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, " +
                    "BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding",
            )
            appendLine(
                "Style: Default,Arial,48,&H00FFFFFF,&H000000FF,&H00000000,&H00000000,0,0,0,0," +
                    "100,100,0,0,1,2,0,2,20,20,24,1",
            )
            appendLine("[Events]")
            appendLine("Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text")
            for (i in 0 until cueCount) {
                val startMs = i * 1_000L
                val endMs = startMs + 900L
                append("Dialogue: 0,")
                append(formatAssTs(startMs))
                append(',')
                append(formatAssTs(endMs))
                append(",Default,,0,0,0,,Line ")
                append(i)
                appendLine()
            }
        }

        lateinit var doc: AssDocument
        val parseNs = measureNanoTime {
            doc = AssSubtitleParser.parse(ass)
        }
        check(doc.cues.size == cueCount)

        val dualCues = DualSubtitleController.parseSrtOrVtt(ass)
        check(dualCues.size == cueCount)

        // Worst case: resolve near end so linear scan walks almost every cue
        val positionMs = (cueCount - 10L) * 1_000L + 100L
        val resolveWarm = AssSubtitleParser.resolveActiveCues(doc.cues, positionMs)
        check(resolveWarm.isNotEmpty())
        DualSubtitleController.findActiveCueText(dualCues, positionMs)

        val resolveIters = 2_000
        val resolveNs = measureNanoTime {
            repeat(resolveIters) {
                AssSubtitleParser.resolveActiveCues(doc.cues, positionMs)
            }
        }
        val dualIters = 2_000
        val dualNs = measureNanoTime {
            repeat(dualIters) {
                DualSubtitleController.findActiveCueText(dualCues, positionMs)
            }
        }

        val shiftNs = measureNanoTime {
            SyncOffsetController.shiftAssContent(ass, offsetMs = 250)
        }

        val allocSupported = threadMx.isThreadAllocatedMemorySupported
        if (allocSupported && !threadMx.isThreadAllocatedMemoryEnabled) {
            threadMx.isThreadAllocatedMemoryEnabled = true
        }
        val selfId = Thread.currentThread().threadId()
        val allocBefore = if (allocSupported) threadMx.getThreadAllocatedBytes(selfId) else -1L
        repeat(500) {
            AssSubtitleParser.resolveActiveCues(doc.cues, positionMs)
        }
        val allocAfter = if (allocSupported) threadMx.getThreadAllocatedBytes(selfId) else -1L

        println("PERF_PROBE ass_parse_ms=${nsToMs(parseNs)} cues=$cueCount bytes=${ass.length}")
        println(
            "PERF_PROBE ass_resolveActive_us_per_call=${nsToUs(resolveNs / resolveIters)} " +
                "iters=$resolveIters positionMs=$positionMs active=${resolveWarm.size}",
        )
        println(
            "PERF_PROBE dual_findActive_us_per_call=${nsToUs(dualNs / dualIters)} " +
                "iters=$dualIters",
        )
        println("PERF_PROBE ass_shiftAssContent_ms=${nsToMs(shiftNs)} offsetMs=250")
        println(
            "PERF_PROBE ass_resolve_alloc_bytes_per_500_calls=" +
                if (allocSupported) (allocAfter - allocBefore) else "unsupported",
        )
        println(
            "PERF_PROBE ratio_resolve_over_dual=" +
                String.format(
                    Locale.US,
                    "%.1f",
                    (resolveNs / resolveIters.toDouble()) / (dualNs / dualIters.toDouble()).coerceAtLeast(1.0),
                ),
        )
    }

    @Test
    fun probeSequentialSniffTimeoutCeilingAndStallConstants() {
        val sniffTimeoutMs = 12_000L // WebViewStreamSniffer.DEFAULT_TIMEOUT_MS
        val stallMs = MirrorFailoverController.STALL_FAILOVER_THRESHOLD_MS
        val perSourceMs = 8_000L // CrossExtensionMirrorResolver.PER_SOURCE_TIMEOUT_MS
        val maxSources = 5
        val embedMirrors = 4

        // Sequential resolveEmbedVideo map after cross-extension: N * DEFAULT_TIMEOUT
        val sequentialSniffCeilingMs = embedMirrors * sniffTimeoutMs
        // Parallel source search ceiling is max(per-source), not sum
        val parallelSearchCeilingMs = perSourceMs

        val emptyVideos = emptyList<Video>()
        val shouldStall = MirrorFailoverController.shouldTriggerStallFailover(
            isBuffering = true,
            bufferingElapsedMs = stallMs,
            mirrorCount = 3,
            failedCount = 0,
        )
        check(shouldStall)
        check(MirrorFailoverController.pickNextHealthyMirror(emptyVideos, 0, emptySet(), "x") == null)

        println("PERF_PROBE sniff_timeout_ms=$sniffTimeoutMs")
        println("PERF_PROBE stall_failover_threshold_ms=$stallMs")
        println("PERF_PROBE cross_extension_per_source_timeout_ms=$perSourceMs maxSources=$maxSources")
        println("PERF_PROBE sequential_embed_sniff_ceiling_ms=$sequentialSniffCeilingMs embeds=$embedMirrors")
        println("PERF_PROBE parallel_cross_extension_search_ceiling_ms=$parallelSearchCeilingMs")
        println(
            "PERF_PROBE empty_primary_then_cross_then_sniff_ceiling_ms=" +
                (parallelSearchCeilingMs + sequentialSniffCeilingMs),
        )
    }

    @Test
    fun probeMainDispatcherHeldAcrossSniffTimeoutShape() = runBlocking {
        // Models WebViewStreamSniffer.sniffStream: withTimeout + withContext(Main) + hang until timeout.
        // We use Default instead of Android Main, but measure the same timeout-shaped delay on the
        // critical path before any prepare() can run.
        val timeoutMs = 250L
        val attempts = 3
        val elapsedNs = measureNanoTime {
            repeat(attempts) {
                val result = withTimeoutOrNull(timeoutMs) {
                    withContext(Dispatchers.Default) {
                        // Simulate WebView that never emits a media URL
                        delay(timeoutMs * 4)
                        "unreachable"
                    }
                }
                check(result == null)
            }
        }
        val perAttemptMs = nsToMs(elapsedNs / attempts)
        println(
            "PERF_PROBE sniff_timeout_shape_ms_per_attempt=$perAttemptMs " +
                "configured_timeout_ms=$timeoutMs attempts=$attempts",
        )
        check(perAttemptMs >= timeoutMs * 0.8)
    }

    @Test
    fun probeRunBlockingOnLoaderThreadWhileChunkDeferredPending() = runBlocking {
        // Models IdmMultiStreamDataSource.read(): runBlocking { deferred.await() } on the caller thread.
        val loaderBlockedMs = AtomicInteger(0)
        val deferred = CompletableDeferred<ByteArray>()
        val producer = async(Dispatchers.IO) {
            delay(120L)
            deferred.complete(ByteArray(64 * 1024))
        }
        val blockedNs = measureNanoTime {
            // Emulate ExoPlayer loader thread calling DataSource.read
            runBlocking {
                deferred.await()
            }
        }
        producer.await()
        loaderBlockedMs.set(nsToMs(blockedNs).toInt())
        println(
            "PERF_PROBE idm_read_runBlocking_blocked_ms=${loaderBlockedMs.get()} " +
                "chunk_bytes=${64 * 1024}",
        )
        check(loaderBlockedMs.get() >= 100)
    }

    @Test
    fun probeTelemetryStateFlowChurnEqualsGate() = runBlocking {
        // publishTelemetry assigns a new IdmStreamTelemetry on every read(); StateFlow drops equals.
        val flow = kotlinx.coroutines.flow.MutableStateFlow(IdmStreamTelemetry())
        val emissions = AtomicInteger(0)
        val collector = async(Dispatchers.Default) {
            flow.collect {
                emissions.incrementAndGet()
            }
        }
        delay(50)
        val baseline = emissions.get()
        repeat(1_000) {
            flow.value = IdmStreamTelemetry(
                activeConnections = 4,
                maxConnections = 8,
                speedBytesPerSec = 1_250_000L,
                bufferedAheadBytes = 3L * 1024L * 1024L,
                hedgedSaves = 2,
                isIdmActive = true,
                modeLabel = "IDM v3 4x",
            )
        }
        delay(50)
        val equalAssignEmissions = emissions.get() - baseline
        flow.value = IdmStreamTelemetry(
            activeConnections = 5,
            maxConnections = 8,
            speedBytesPerSec = 900_000L,
            bufferedAheadBytes = 2L * 1024L * 1024L,
            hedgedSaves = 3,
            isIdmActive = true,
            modeLabel = "IDM v3 5x",
        )
        delay(50)
        val changedEmissions = emissions.get() - baseline - equalAssignEmissions
        collector.cancel()
        println(
            "PERF_PROBE telemetry_equal_assigns_1000_extra_emissions=$equalAssignEmissions " +
                "(StateFlow should stay ~1 after first distinct)",
        )
        println("PERF_PROBE telemetry_changed_assign_extra_emissions=$changedEmissions")
        check(equalAssignEmissions <= 2)
        check(changedEmissions >= 1)
    }

    @Test
    fun probeOfflineStorageWalkCost() {
        val root = java.nio.file.Files.createTempDirectory("xianstream_offline_probe").toFile()
        try {
            repeat(40) { ep ->
                val dir = java.io.File(root, "ep_$ep").also { it.mkdirs() }
                java.io.File(dir, "episode.mp4").writeBytes(ByteArray(64 * 1024))
                java.io.File(dir, "meta.json").writeText("""{"ep":$ep}""")
            }
            val warm = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
            check(warm > 0L)
            val iters = 200
            val ns = measureNanoTime {
                repeat(iters) {
                    root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                }
            }
            println(
                "PERF_PROBE offline_storage_walk_us_per_call=${nsToUs(ns / iters)} " +
                    "episodes=40 files_per_ep=2 iters=$iters",
            )
        } finally {
            root.deleteRecursively()
        }
    }

    private fun formatAssTs(totalMs: Long): String {
        val hours = totalMs / 3_600_000L
        val minutes = (totalMs % 3_600_000L) / 60_000L
        val seconds = (totalMs % 60_000L) / 1_000L
        val centis = (totalMs % 1_000L) / 10L
        return String.format(Locale.US, "%d:%02d:%02d.%02d", hours, minutes, seconds, centis)
    }

    private fun nsToMs(ns: Long): Double = ns / 1_000_000.0

    private fun nsToUs(ns: Long): Double = ns / 1_000.0
}
