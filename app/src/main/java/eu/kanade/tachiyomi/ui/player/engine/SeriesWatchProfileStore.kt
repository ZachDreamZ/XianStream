package eu.kanade.tachiyomi.ui.player.engine

import android.content.Context
import java.util.Locale

data class SeriesWatchProfile(
    val mangaId: Long,
    val preferredQualityHint: String? = null,
    val playbackSpeed: Float? = null,
    val skipIntroSeconds: Int? = null,
    val subtitleOffsetMs: Int? = null,
    val preferredAudioLabel: String? = null,
    val preferredSubtitleLabel: String? = null,
)

/**
 * Per-series watch profile persistence so each donghua remembers its own speed,
 * skip-OP length, quality preference, audio/subtitle track, and subtitle sync offset.
 */
object SeriesWatchProfileStore {

    private const val PREFS_NAME = "xianstream_series_profiles"
    private const val KEY_PREFIX = "series_"

    fun getProfile(context: Context, mangaId: Long?): SeriesWatchProfile? {
        if (mangaId == null || mangaId <= 0L) return null
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString("$KEY_PREFIX$mangaId", null)
            ?: return null
        return deserialize(mangaId, raw)
    }

    fun updateProfile(
        context: Context,
        mangaId: Long?,
        transform: (SeriesWatchProfile) -> SeriesWatchProfile,
    ): SeriesWatchProfile? {
        if (mangaId == null || mangaId <= 0L) return null
        val current = getProfile(context, mangaId) ?: SeriesWatchProfile(mangaId = mangaId)
        val updated = transform(current)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("$KEY_PREFIX$mangaId", serialize(updated))
            .apply()
        return updated
    }

    fun serialize(profile: SeriesWatchProfile): String {
        val q = sanitize(profile.preferredQualityHint)
        val spd = profile.playbackSpeed?.let { String.format(Locale.US, "%.2f", it) }.orEmpty()
        val op = profile.skipIntroSeconds?.toString().orEmpty()
        val subOff = profile.subtitleOffsetMs?.toString().orEmpty()
        val aud = sanitize(profile.preferredAudioLabel)
        val sub = sanitize(profile.preferredSubtitleLabel)
        return listOf(q, spd, op, subOff, aud, sub).joinToString("|")
    }

    fun deserialize(mangaId: Long, raw: String): SeriesWatchProfile? {
        if (raw.isBlank()) return null
        val parts = raw.split('|')
        if (parts.size < 6) return null
        return SeriesWatchProfile(
            mangaId = mangaId,
            preferredQualityHint = parts[0].ifBlank { null },
            playbackSpeed = parts[1].toFloatOrNull()?.coerceIn(0.5f, 2.0f),
            skipIntroSeconds = parts[2].toIntOrNull()?.coerceIn(15, 180),
            subtitleOffsetMs = parts[3].toIntOrNull()?.let { SyncOffsetController.clampSubtitleOffsetMs(it) },
            preferredAudioLabel = parts[4].ifBlank { null },
            preferredSubtitleLabel = parts[5].ifBlank { null },
        )
    }

    private fun sanitize(input: String?): String =
        input.orEmpty().replace('|', ' ').replace('\n', ' ').trim().take(36)
}
