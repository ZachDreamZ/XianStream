package eu.kanade.tachiyomi.data.rsi

import android.os.Build
import android.os.SystemClock
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

sealed interface RsiFeedbackResult {
    data object Sent : RsiFeedbackResult
    data class OpenFallback(val githubIssueUrl: String, val reason: String? = null) : RsiFeedbackResult
    data class Invalid(val message: String) : RsiFeedbackResult
}

/**
 * Privacy-first, zero-SDK client for XianStream's Recursive Self-Improvement (RSI) loop.
 *
 * - Background friction beacons (`record`) are strictly opt-in (OFF by default) and automatically
 *   muted in Incognito mode or when no collector endpoint is configured.
 * - Explicit user-submitted feedback (`submitFeedback`) posts to `/api/f` when a collector
 *   endpoint is configured, or falls back to a pre-filled sanitized GitHub issue URL so 1-tap
 *   feedback always works even with zero external backend configured.
 */
@Inject
@SingleIn(AppScope::class)
class RsiSignalClient(
    private val basePreferences: BasePreferences,
    private val networkHelper: NetworkHelper,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val startedAtMs = SystemClock.elapsedRealtime()
    private val sessionId = RsiBeaconSanitizer.generateBase32Token(12)
    private val seqCounter = AtomicInteger(0)
    private val lock = Any()
    private val pendingEvents = ArrayDeque<RsiQueuedEvent>(20)

    private val shortTimeoutClient by lazy {
        networkHelper.client.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .callTimeout(7, TimeUnit.SECONDS)
            .build()
    }

    private val edition: String = when {
        BuildConfig.DEBUG -> "dev"
        BuildConfig.VERSION_NAME.contains("nightly", ignoreCase = true) -> "nightly"
        else -> "android"
    }

    fun isOptedIn(): Boolean = basePreferences.rsiAnonymousSignalsEnabled.get()

    fun setOptIn(enabled: Boolean) {
        basePreferences.rsiAnonymousSignalsEnabled.set(enabled)
        if (!enabled) {
            basePreferences.rsiAnonymousToken.set("")
            synchronized(lock) { pendingEvents.clear() }
        } else if (basePreferences.rsiAnonymousToken.get().isBlank()) {
            basePreferences.rsiAnonymousToken.set(RsiBeaconSanitizer.generateBase32Token(16))
        }
    }

    fun activeEndpointUrl(): String {
        val override = RsiBeaconSanitizer.sanitizeEndpointUrl(basePreferences.rsiEndpointOverride.get())
        if (override.isNotEmpty()) return override
        return RsiBeaconSanitizer.sanitizeEndpointUrl(BuildConfig.RSI_ENDPOINT_URL)
    }

    fun record(
        type: RsiEventType,
        props: Map<String, Any?> = emptyMap(),
        flushImmediately: Boolean = false,
    ) {
        if (!basePreferences.rsiAnonymousSignalsEnabled.get()) return
        if (basePreferences.incognitoMode.get()) return
        val endpoint = activeEndpointUrl()
        if (endpoint.isEmpty()) return

        val elapsedSec = ((SystemClock.elapsedRealtime() - startedAtMs).coerceAtLeast(0L)) / 1000.0
        val batchToSend: List<RsiQueuedEvent>? = synchronized(lock) {
            if (pendingEvents.size >= 20) pendingEvents.removeFirst()
            pendingEvents.addLast(RsiQueuedEvent(type = type, tSec = elapsedSec, props = props))
            if (flushImmediately || pendingEvents.size >= 5 || type.shouldFlushSoon()) {
                pendingEvents.toList().also { pendingEvents.clear() }
            } else {
                null
            }
        }
        if (batchToSend != null) {
            flushBatchAsync(endpoint, batchToSend)
        }
    }

    fun flush() {
        if (!basePreferences.rsiAnonymousSignalsEnabled.get()) return
        if (basePreferences.incognitoMode.get()) return
        val endpoint = activeEndpointUrl()
        if (endpoint.isEmpty()) return
        val batch = synchronized(lock) {
            if (pendingEvents.isEmpty()) return
            pendingEvents.toList().also { pendingEvents.clear() }
        }
        flushBatchAsync(endpoint, batch)
    }

    suspend fun submitFeedback(
        category: RsiFeedbackCategory,
        message: String,
        sourceTag: String? = null,
        diagnostics: List<String> = emptyList(),
    ): RsiFeedbackResult {
        val cleanMessage = RsiBeaconSanitizer.stripSensitivePatterns(message, maxLen = 600)
        if (cleanMessage.length < 3) {
            return RsiFeedbackResult.Invalid("Please enter a short description (at least 3 characters).")
        }

        val fallbackUrl = RsiBeaconSanitizer.buildGitHubIssueFallbackUrl(
            buildVersion = BuildConfig.VERSION_NAME,
            apiLevel = Build.VERSION.SDK_INT,
            category = category,
            message = cleanMessage,
            sourceTag = sourceTag,
            diagnostics = diagnostics,
        )

        val endpoint = activeEndpointUrl()
        if (endpoint.isEmpty()) {
            return RsiFeedbackResult.OpenFallback(githubIssueUrl = fallbackUrl)
        }

        val jsonBody = RsiBeaconSanitizer.buildFeedbackPayloadJson(
            buildVersion = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            edition = edition,
            apiLevel = Build.VERSION.SDK_INT,
            category = category,
            message = cleanMessage,
            sourceTag = sourceTag,
            diagnostics = diagnostics,
        )

        return withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder()
                    .url("$endpoint/api/f")
                    .header("User-Agent", USER_AGENT)
                    .post(jsonBody.toRequestBody(JSON_MEDIA_TYPE))
                    .build()
                shortTimeoutClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        RsiFeedbackResult.Sent
                    } else {
                        RsiFeedbackResult.OpenFallback(
                            githubIssueUrl = fallbackUrl,
                            reason = "Collector returned HTTP ${response.code}",
                        )
                    }
                }
            }.getOrElse {
                RsiFeedbackResult.OpenFallback(
                    githubIssueUrl = fallbackUrl,
                    reason = "Collector unreachable offline",
                )
            }
        }
    }

    private fun getOrCreateAnonToken(): String {
        val existing = basePreferences.rsiAnonymousToken.get()
        if (existing.length >= 8) return existing
        val created = RsiBeaconSanitizer.generateBase32Token(16)
        basePreferences.rsiAnonymousToken.set(created)
        return created
    }

    private fun flushBatchAsync(endpoint: String, batch: List<RsiQueuedEvent>) {
        if (batch.isEmpty()) return
        val baseSeq = seqCounter.getAndAdd(batch.size)
        val anonId = getOrCreateAnonToken()
        val payload = RsiBeaconSanitizer.buildTelemetryPayloadJson(
            buildVersion = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE,
            edition = edition,
            apiLevel = Build.VERSION.SDK_INT,
            anonId = anonId,
            sessionId = sessionId,
            baseSeq = baseSeq,
            events = batch,
        )
        scope.launch {
            try {
                val request = Request.Builder()
                    .url("$endpoint/api/t")
                    .header("User-Agent", USER_AGENT)
                    .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                    .build()
                shortTimeoutClient.newCall(request).execute().close()
            } catch (_: Throwable) {
                // Best-effort fire-and-forget beacon; never affect user flow.
            }
        }
    }

    private fun RsiEventType.shouldFlushSoon(): Boolean = when (this) {
        RsiEventType.SETUP_DONE,
        RsiEventType.SETUP_QUIT,
        RsiEventType.PLAY_FAIL,
        RsiEventType.PLAY_STALL,
        RsiEventType.DL_FAIL,
        RsiEventType.APP_CRASH,
        -> true
        else -> false
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val USER_AGENT = "XianStream-Android/${BuildConfig.VERSION_NAME}"
    }
}
