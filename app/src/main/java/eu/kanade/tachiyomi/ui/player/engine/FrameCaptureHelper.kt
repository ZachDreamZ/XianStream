package eu.kanade.tachiyomi.ui.player.engine

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

/**
 * Captures clean, HUD-free decoded video frames from [PlayerView] via [PixelCopy]
 * and saves them losslessly to Pictures/XianStream via MediaStore.
 */
object FrameCaptureHelper {

    private val NON_SAFE_CHARS = Regex("[^A-Za-z0-9_-]+")

    fun buildCaptureFileName(
        seriesTitle: String?,
        episodeName: String?,
        positionMs: Long,
    ): String {
        val cleanSeries = sanitizeSegment(seriesTitle, "Donghua", maxLen = 28)
        val cleanEpisode = sanitizeSegment(episodeName, "Ep", maxLen = 18)
        val totalSec = (positionMs / 1000L).coerceAtLeast(0L)
        val min = totalSec / 60L
        val sec = totalSec % 60L
        return String.format(Locale.US, "XianStream_%s_%s_%dm%02ds.png", cleanSeries, cleanEpisode, min, sec)
    }

    private fun sanitizeSegment(raw: String?, fallback: String, maxLen: Int): String {
        val cleaned = raw
            .orEmpty()
            .trim()
            .replace(NON_SAFE_CHARS, "_")
            .trim('_')
            .take(maxLen)
            .trim('_')
        return cleaned.ifEmpty { fallback }
    }

    @OptIn(UnstableApi::class)
    fun captureFrame(
        context: Context,
        playerView: PlayerView?,
        seriesTitle: String?,
        episodeName: String?,
        positionMs: Long,
        scope: CoroutineScope,
        onResult: (success: Boolean, message: String) -> Unit,
    ) {
        val surfaceView = playerView?.videoSurfaceView
        if (surfaceView == null || surfaceView.width <= 0 || surfaceView.height <= 0) {
            onResult(false, "No active video frame")
            return
        }

        val fileName = buildCaptureFileName(seriesTitle, episodeName, positionMs)

        when (surfaceView) {
            is TextureView -> {
                val bitmap = surfaceView.bitmap
                if (bitmap == null) {
                    onResult(false, "Frame capture unavailable")
                    return
                }
                saveBitmapAsync(context, bitmap, fileName, scope, onResult)
            }
            is SurfaceView -> {
                val bitmap = runCatching {
                    Bitmap.createBitmap(
                        surfaceView.width,
                        surfaceView.height,
                        Bitmap.Config.ARGB_8888,
                    )
                }.getOrNull()
                if (bitmap == null) {
                    onResult(false, "Out of memory capturing frame")
                    return
                }
                runCatching {
                    PixelCopy.request(
                        surfaceView,
                        bitmap,
                        { copyResult ->
                            if (copyResult == PixelCopy.SUCCESS) {
                                saveBitmapAsync(context, bitmap, fileName, scope, onResult)
                            } else {
                                bitmap.recycle()
                                onResult(false, "Capture failed ($copyResult)")
                            }
                        },
                        Handler(Looper.getMainLooper()),
                    )
                }.onFailure {
                    bitmap.recycle()
                    onResult(false, "Capture unsupported on surface")
                }
            }
            else -> onResult(false, "Unsupported video surface")
        }
    }

    private fun saveBitmapAsync(
        context: Context,
        bitmap: Bitmap,
        fileName: String,
        scope: CoroutineScope,
        onResult: (Boolean, String) -> Unit,
    ) {
        val appContext = context.applicationContext
        scope.launch(Dispatchers.IO) {
            val saved = try {
                writePngToGallery(appContext, bitmap, fileName)
            } finally {
                if (!bitmap.isRecycled) {
                    bitmap.recycle()
                }
            }
            withContext(Dispatchers.Main) {
                if (saved) {
                    onResult(true, "Frame saved · Pictures/XianStream")
                } else {
                    onResult(false, "Failed to save frame")
                }
            }
        }
    }

    private fun writePngToGallery(
        context: Context,
        bitmap: Bitmap,
        fileName: String,
    ): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/XianStream")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: return@runCatching false
            val wrote = resolver.openOutputStream(uri)?.use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            } ?: false
            if (wrote) {
                val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            } else {
                resolver.delete(uri, null, null)
            }
            wrote
        } else {
            @Suppress("DEPRECATION")
            val dir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                "XianStream",
            )
            if (!dir.exists()) dir.mkdirs()
            val outFile = File(dir, fileName)
            FileOutputStream(outFile).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }
    }.getOrDefault(false)
}
