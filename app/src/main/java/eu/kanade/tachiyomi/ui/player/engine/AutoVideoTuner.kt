package eu.kanade.tachiyomi.ui.player.engine

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

data class AutoTuneResult(
    val connections: Int,
    val chunkSizeKb: Int,
    val readAheadChunks: Int,
    val maxBufferSeconds: Int,
    val diskCacheMb: Int,
    val profileName: String,
)

/**
 * Zero-config automatic device & network tuner for XianStream.
 *
 * Inspects device RAM, CPU cores, and active network transport (Wi-Fi vs Cellular)
 * and automatically locks in optimal IDM multi-connection, buffer, and cache settings.
 */
@Inject
@SingleIn(AppScope::class)
class AutoVideoTuner(
    private val context: Context,
    private val preferences: VideoOptimizationPreferences,
) {
    fun autoOptimizeNow(): AutoTuneResult {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val totalRamGb = (memInfo.totalMem / (1024L * 1024L * 1024L)).toInt().coerceAtLeast(2)

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        val isWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val isCellular = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true

        val result = when {
            totalRamGb >= 8 && isWifi -> AutoTuneResult(
                connections = 12,
                chunkSizeKb = 2048,
                readAheadChunks = 20,
                maxBufferSeconds = 240,
                diskCacheMb = 4096,
                profileName = "Flagship Wi-Fi (12x IDM • 4 GB Cache)",
            )
            isCellular -> AutoTuneResult(
                connections = 8,
                chunkSizeKb = 512,
                readAheadChunks = 16,
                maxBufferSeconds = 180,
                diskCacheMb = 2048,
                profileName = "Mobile Zero-Stall (8x IDM • 512 KB Fast Chunks)",
            )
            totalRamGb <= 4 -> AutoTuneResult(
                connections = 6,
                chunkSizeKb = 1024,
                readAheadChunks = 10,
                maxBufferSeconds = 120,
                diskCacheMb = 1024,
                profileName = "Balanced Lite (6x IDM • 1 GB Cache)",
            )
            else -> AutoTuneResult(
                connections = 8,
                chunkSizeKb = 1024,
                readAheadChunks = 14,
                maxBufferSeconds = 180,
                diskCacheMb = 2048,
                profileName = "Standard Turbo (8x IDM • 2 GB Cache)",
            )
        }

        preferences.idmTurboEnabled.set(true)
        preferences.idmParallelConnections.set(result.connections)
        preferences.idmChunkSizeKb.set(result.chunkSizeKb)
        preferences.idmReadAheadChunks.set(result.readAheadChunks)
        preferences.maxBufferSeconds.set(result.maxBufferSeconds)
        preferences.diskCacheSizeMb.set(result.diskCacheMb)
        preferences.losslessQualityLock.set(true)
        preferences.nextEpisodePrebuffer.set(true)
        preferences.hardwareAsyncDecoding.set(true)
        preferences.showTelemetryHud.set(true)

        return result
    }
}
