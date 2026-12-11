package eu.kanade.tachiyomi.ui.player.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import eu.kanade.tachiyomi.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import mihon.app.di.appGraph
import java.util.Locale

/**
 * EMUI-safe Android ForegroundService keeping IDM v4 parallel offline episode downloads alive
 * when the screen locks or the user switches apps, with live progress, speed, and ETA updates.
 */
class OfflineDownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collectorJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundCompat(
            buildNotification(title = "XianStream Offline Download", subtitle = "Starting...", pct = 0),
        )
        if (collectorJob?.isActive == true) {
            return START_NOT_STICKY
        }
        collectorJob = scope.launch {
            appGraph.idmOfflineVideoDownloader.tasks.collect { map ->
                val active = map.values.filter {
                    it.status == OfflineDownloadStatus.DOWNLOADING || it.status == OfflineDownloadStatus.QUEUED
                }
                if (active.isEmpty()) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@collect
                }
                val lead = active.first()
                val speedMb = String.format(Locale.US, "%.1f MB/s", lead.speedBytesPerSec / (1024.0 * 1024.0))
                val eta = if (lead.etaSeconds > 0L) " · ${lead.etaSeconds}s left" else ""
                val subtitle = "${lead.episodeName} · ${lead.activeConnections}x · $speedMb$eta"
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(
                    NOTIFICATION_ID,
                    buildNotification(
                        title = "${lead.donghuaTitle} (${active.size} active)",
                        subtitle = subtitle,
                        pct = lead.progressPercent,
                    ),
                )
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "XianStream Offline Downloads",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "Shows progress for IDM multi-connection offline episode downloads"
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(title: String, subtitle: String, pct: Int): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mihon)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, pct.coerceIn(0, 100), pct <= 0)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "xianstream_offline_downloads"
        private const val NOTIFICATION_ID = 7402

        fun start(context: Context) {
            runCatching {
                val appCtx = context.applicationContext
                val intent = Intent(appCtx, OfflineDownloadService::class.java)
                ContextCompat.startForegroundService(appCtx, intent)
            }
        }
    }
}
