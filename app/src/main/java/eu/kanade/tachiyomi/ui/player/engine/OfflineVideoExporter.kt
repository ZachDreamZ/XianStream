package eu.kanade.tachiyomi.ui.player.engine

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class VideoExportResult(
    val success: Boolean,
    val displayPath: String,
    val errorMessage: String? = null,
)

/**
 * Exports downloaded offline XianStream episodes into the public `Movies/XianStream/<Series>/`
 * directory via MediaStore (Android 10+) or direct public Movies storage (Android 9 and below),
 * requiring zero extra runtime permissions on Android 10+.
 */
object OfflineVideoExporter {

    private val INVALID_FILENAME_CHARS = Regex("""[\\/:*?"<>|\u0000-\u001F]""")
    private val MULTI_SPACE = Regex("""\s+""")

    fun sanitizeFilename(raw: String, maxLength: Int = 72): String {
        val cleaned = raw
            .replace(INVALID_FILENAME_CHARS, " ")
            .replace(MULTI_SPACE, " ")
            .trim()
            .trim('.')
            .ifBlank { "XianStream_Episode" }
        return if (cleaned.length > maxLength) {
            cleaned.take(maxLength).trimEnd('.', ' ')
        } else {
            cleaned
        }
    }

    fun buildExportFileName(
        seriesTitle: String,
        episodeName: String,
        sourceExtension: String,
    ): String {
        val ext = sourceExtension.lowercase().trimStart('.').let {
            if (it in setOf("mp4", "ts", "mkv", "webm")) it else "mp4"
        }
        val cleanSeries = sanitizeFilename(seriesTitle, maxLength = 42)
        val cleanEpisode = sanitizeFilename(episodeName, maxLength = 42)
        val base = if (cleanEpisode.contains(cleanSeries, ignoreCase = true)) {
            cleanEpisode
        } else {
            "$cleanSeries - $cleanEpisode"
        }
        return "$base.$ext"
    }

    suspend fun exportToMovies(
        context: Context,
        sourceFile: File,
        seriesTitle: String,
        episodeName: String,
    ): VideoExportResult = withContext(Dispatchers.IO) {
        if (!OfflineDownloadHelpers.isValidDownloadedVideoFile(sourceFile)) {
            return@withContext VideoExportResult(
                success = false,
                displayPath = "",
                errorMessage = "Offline video file is missing or incomplete",
            )
        }

        val ext = sourceFile.extension.lowercase().ifBlank { "mp4" }
        val mimeType = when (ext) {
            "ts" -> "video/mp2t"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            else -> "video/mp4"
        }
        val folderName = sanitizeFilename(seriesTitle, maxLength = 48)
        val fileName = buildExportFileName(seriesTitle, episodeName, ext)
        val relativeDir = "${Environment.DIRECTORY_MOVIES}/XianStream/$folderName"

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Video.Media.MIME_TYPE, mimeType)
                    put(MediaStore.Video.Media.RELATIVE_PATH, relativeDir)
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val uri: Uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("Could not create MediaStore video entry")

                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        sourceFile.inputStream().use { input ->
                            input.copyTo(out, bufferSize = 64 * 1024)
                        }
                    } ?: error("Could not open MediaStore output stream")

                    val readyValues = ContentValues().apply {
                        put(MediaStore.Video.Media.IS_PENDING, 0)
                    }
                    resolver.update(uri, readyValues, null, null)
                } catch (e: Throwable) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw e
                }
                VideoExportResult(
                    success = true,
                    displayPath = "$relativeDir/$fileName",
                )
            } else {
                @Suppress("DEPRECATION")
                val moviesRoot = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
                val targetDir = File(moviesRoot, "XianStream/$folderName").apply { mkdirs() }
                val targetFile = File(targetDir, fileName)
                sourceFile.copyTo(targetFile, overwrite = true)
                VideoExportResult(
                    success = true,
                    displayPath = targetFile.absolutePath,
                )
            }
        }.getOrElse { err ->
            VideoExportResult(
                success = false,
                displayPath = "",
                errorMessage = err.message ?: "Export failed",
            )
        }
    }
}
