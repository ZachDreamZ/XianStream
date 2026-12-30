package eu.kanade.tachiyomi.ui.player.engine

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import tachiyomi.domain.download.service.DownloadPreferences
import java.io.File

@Inject
@SingleIn(AppScope::class)
class OfflineTransferGuard(
    private val context: Context,
    private val downloadPreferences: DownloadPreferences,
    private val videoPreferences: VideoOptimizationPreferences,
) {
    fun networkBlock(automatic: Boolean = false): OfflineTransferBlock? {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = manager?.let { it.getNetworkCapabilities(it.activeNetwork) }
        val wifiOnly = downloadPreferences.downloadOnlyOverWifi.get() ||
            (automatic && videoPreferences.autoDownloadWifiOnly.get())
        return OfflineTransferPolicy.networkBlock(
            connected = capabilities != null,
            wifi = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true,
            metered = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) != true,
            wifiOnly = wifiOnly,
        )
    }

    fun requireNetwork(automatic: Boolean = false) {
        networkBlock(automatic)?.let { throw OfflineTransferPaused(it) }
    }

    fun requireSpace(directory: File, additionalBytes: Long = 0L) {
        OfflineTransferPolicy.requireSpace(directory.usableSpace, additionalBytes)
    }
}
