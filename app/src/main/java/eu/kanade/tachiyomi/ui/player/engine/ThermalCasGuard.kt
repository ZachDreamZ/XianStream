package eu.kanade.tachiyomi.ui.player.engine

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat

data class ThermalCasResolution(
    val effectivePreset: FidelityPreset,
    val throttled: Boolean,
    val reason: String? = null,
)

/**
 * Monitors Android thermal status (API 29+) and Battery Saver mode to automatically step down
 * or bypass the 5-tap GLSL CAS shader when the device gets warm, preventing frame drops.
 */
class ThermalCasGuard(private val context: Context) {

    private val powerManager: PowerManager? =
        context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private var thermalListener: PowerManager.OnThermalStatusChangedListener? = null
    private var powerSaveReceiver: BroadcastReceiver? = null
    private var onStateChanged: ((Int, Boolean) -> Unit)? = null

    fun currentThermalStatus(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { powerManager?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE }
                .getOrDefault(PowerManager.THERMAL_STATUS_NONE)
        } else {
            PowerManager.THERMAL_STATUS_NONE
        }
    }

    fun isPowerSaveMode(): Boolean =
        runCatching { powerManager?.isPowerSaveMode == true }.getOrDefault(false)

    fun start(listener: (thermalStatus: Int, isPowerSaveMode: Boolean) -> Unit) {
        release()
        onStateChanged = listener
        listener(currentThermalStatus(), isPowerSaveMode())

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && powerManager != null) {
            val tl = PowerManager.OnThermalStatusChangedListener { status ->
                onStateChanged?.invoke(status, isPowerSaveMode())
            }
            thermalListener = tl
            runCatching { powerManager.addThermalStatusListener(tl) }
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) {
                    onStateChanged?.invoke(currentThermalStatus(), isPowerSaveMode())
                }
            }
        }
        powerSaveReceiver = receiver
        runCatching {
            ContextCompat.registerReceiver(
                context.applicationContext,
                receiver,
                IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
    }

    fun release() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            thermalListener?.let { tl ->
                runCatching { powerManager?.removeThermalStatusListener(tl) }
            }
        }
        thermalListener = null
        powerSaveReceiver?.let { r ->
            runCatching { context.applicationContext.unregisterReceiver(r) }
        }
        powerSaveReceiver = null
        onStateChanged = null
    }

    companion object {
        fun resolveEffectivePreset(
            requested: FidelityPreset,
            thermalStatus: Int,
            isPowerSaveMode: Boolean,
        ): ThermalCasResolution {
            if (requested == FidelityPreset.ORIGINAL) {
                return ThermalCasResolution(FidelityPreset.ORIGINAL, throttled = false)
            }
            if (isPowerSaveMode) {
                return ThermalCasResolution(
                    effectivePreset = FidelityPreset.ORIGINAL,
                    throttled = true,
                    reason = "Battery Saver",
                )
            }
            if (thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) {
                return ThermalCasResolution(
                    effectivePreset = FidelityPreset.ORIGINAL,
                    throttled = true,
                    reason = "Thermal Guard",
                )
            }
            if (thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE &&
                requested == FidelityPreset.CINEMA_VIVID
            ) {
                return ThermalCasResolution(
                    effectivePreset = FidelityPreset.CRISP_360P,
                    throttled = true,
                    reason = "Warm Device",
                )
            }
            return ThermalCasResolution(requested, throttled = false)
        }
    }
}
