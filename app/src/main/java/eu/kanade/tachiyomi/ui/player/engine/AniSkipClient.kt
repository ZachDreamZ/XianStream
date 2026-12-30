package eu.kanade.tachiyomi.ui.player.engine

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class AniSkipInterval(
    val startMs: Long,
    val endMs: Long,
) {
    val durationSeconds: Int
        get() = ((endMs - startMs) / 1000.0).roundToInt().coerceAtLeast(1)
}

data class AniSkipTimestamps(
    val op: AniSkipInterval? = null,
    val ed: AniSkipInterval? = null,
) {
    val hasAny: Boolean
        get() = op != null || ed != null
}

/**
 * Crowdsourced OP/ED skip-timestamp client backed by AniSkip API v2 (`api.aniskip.com`).
 *
 * Uses a fast 4-second timeout and two-tier (memory + SharedPreferences) cache so playback
 * is never blocked and offline episodes reuse previously fetched timestamps.
 */
object AniSkipClient {

    private const val PREFS_NAME = "xianstream_aniskip_cache"
    private const val API_BASE = "https://api.aniskip.com/v2/skip-times"
    private val json = Json { ignoreUnknownKeys = true }
    private val memoryCache = ConcurrentHashMap<String, AniSkipTimestamps>()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .callTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Fetches OP/ED skip timestamps for a MyAnimeList ID and 1-based episode number.
     * Returns an empty [AniSkipTimestamps] on miss or network error.
     */
    suspend fun fetchSkipTimes(
        context: Context,
        malId: Long,
        episodeNumber: Int,
        episodeLengthSec: Double = 0.0,
    ): AniSkipTimestamps {
        if (malId <= 0L || episodeNumber <= 0) return AniSkipTimestamps()
        val key = "${malId}_$episodeNumber"

        memoryCache[key]?.let { return it }

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cachedRaw = prefs.getString(key, null)
        if (cachedRaw != null) {
            val parsed = decodeCachedEntry(cachedRaw)
            memoryCache[key] = parsed
            return parsed
        }

        return withContext(Dispatchers.IO) {
            val url = buildRequestUrl(malId, episodeNumber, episodeLengthSec)
            val result = runCatching {
                val request = Request.Builder()
                    .url(url)
                    .header("Accept", "application/json")
                    .header("User-Agent", "XianStream/6.4")
                    .get()
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        AniSkipTimestamps()
                    } else {
                        parseSkipTimesJson(response.body.string())
                    }
                }
            }.getOrDefault(AniSkipTimestamps())

            memoryCache[key] = result
            if (result.hasAny) {
                prefs.edit().putString(key, encodeCachedEntry(result)).apply()
            }
            result
        }
    }

    fun buildRequestUrl(
        malId: Long,
        episodeNumber: Int,
        episodeLengthSec: Double = 0.0,
    ): String {
        val lengthParam = episodeLengthSec.coerceAtLeast(0.0).roundToInt()
        return "$API_BASE/$malId/$episodeNumber?types=op&types=ed&episodeLength=$lengthParam"
    }

    /**
     * Parses an AniSkip v2 JSON response into validated OP/ED intervals in milliseconds.
     */
    fun parseSkipTimesJson(rawJson: String): AniSkipTimestamps {
        if (rawJson.isBlank()) return AniSkipTimestamps()
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull()
            ?: return AniSkipTimestamps()
        val found = root["found"]?.jsonPrimitive?.booleanOrNull ?: false
        if (!found) return AniSkipTimestamps()

        val results = root["results"]?.jsonArray ?: return AniSkipTimestamps()
        var op: AniSkipInterval? = null
        var ed: AniSkipInterval? = null

        for (element in results) {
            val obj = runCatching { element.jsonObject }.getOrNull() ?: continue
            val skipType = obj["skipType"]?.jsonPrimitive?.content?.lowercase() ?: continue
            val interval = runCatching { obj["interval"]?.jsonObject }.getOrNull() ?: continue
            val startSec = interval["startTime"]?.jsonPrimitive?.doubleOrNull ?: continue
            val endSec = interval["endTime"]?.jsonPrimitive?.doubleOrNull ?: continue
            if (startSec < 0.0 || endSec <= startSec) continue

            val startMs = (startSec * 1000.0).roundToLong()
            val endMs = (endSec * 1000.0).roundToLong()
            if (endMs - startMs < 5_000L) continue

            when (skipType) {
                "op", "mixed-op" -> if (op == null) op = AniSkipInterval(startMs, endMs)
                "ed", "mixed-ed" -> if (ed == null) ed = AniSkipInterval(startMs, endMs)
            }
        }
        return AniSkipTimestamps(op = op, ed = ed)
    }

    internal fun encodeCachedEntry(ts: AniSkipTimestamps): String {
        val opPart = ts.op?.let { "${it.startMs}:${it.endMs}" }.orEmpty()
        val edPart = ts.ed?.let { "${it.startMs}:${it.endMs}" }.orEmpty()
        return "$opPart|$edPart"
    }

    internal fun decodeCachedEntry(raw: String): AniSkipTimestamps {
        val parts = raw.split("|")
        fun parsePart(part: String?): AniSkipInterval? {
            if (part.isNullOrBlank()) return null
            val nums = part.split(":")
            if (nums.size != 2) return null
            val start = nums[0].toLongOrNull() ?: return null
            val end = nums[1].toLongOrNull() ?: return null
            return if (start >= 0L && end > start) AniSkipInterval(start, end) else null
        }
        return AniSkipTimestamps(
            op = parsePart(parts.getOrNull(0)),
            ed = parsePart(parts.getOrNull(1)),
        )
    }
}
