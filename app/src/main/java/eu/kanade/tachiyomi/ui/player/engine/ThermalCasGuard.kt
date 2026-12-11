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
            try {
                powerManager?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE
            } catch (_: Throwable) {
                PowerManager.THERMAL_STATUS_NONE
            }
        } else {
            PowerManager.THERMAL_STATUS_NONE
        }
    }

    fun isPowerSaveMode(): Boolean = try {
        powerManager?.isPowerSaveMode == true
    } catch (_: Throwable) {
        false
    }

    fun start(listener: (thermalStatus: Int, isPowerSaveMode: Boolean) -> Unit) {
        release()
        onStateChanged = listener
        listener(currentThermalStatus(), isPowerSaveMode())

        val pm = powerManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && pm != null) {
            val tl = PowerManager.OnThermalStatusChangedListener { status ->
                onStateChanged?.invoke(status, isPowerSaveMode())
            }
            thermalListener = tl
            try {
                pm.addThermalStatusListener(tl)
            } catch (_: Throwable) {
                // Ignore if device denies thermal listener registration.
            }
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) {
                    onStateChanged?.invoke(currentThermalStatus(), isPowerSaveMode())
                }
            }
        }
        powerSaveReceiver = receiver
        try {
            ContextCompat.registerReceiver(
                context.applicationContext,
                receiver,
                IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        } catch (_: Throwable) {
            // Ignore receiver registration failure.
        }
    }

    fun release() {
        val pm = powerManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && pm != null) {
            val tl = thermalListener
            if (tl != null) {
                try {
                    pm.removeThermalStatusListener(tl)
                } catch (_: Throwable) {
                    // Ignore cleanup errors.
                }
            }
        }
        thermalListener = null
        val receiver = powerSaveReceiver
        if (receiver != null) {
            try {
                context.applicationContext.unregisterReceiver(receiver)
            } catch (_: Throwable) {
                // Ignore cleanup errors.
            }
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
