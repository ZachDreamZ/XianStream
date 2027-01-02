package eu.kanade.tachiyomi.data.rsi

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import kotlin.math.roundToLong

enum class RsiEventType(val wireName: String) {
    SETUP_STEP("setup_step"),
    SETUP_DONE("setup_done"),
    SETUP_QUIT("setup_quit"),
    PLAY_OK("play_ok"),
    PLAY_FAIL("play_fail"),
    PLAY_STALL("play_stall"),
    NEXUS_RECOVER("nexus_recover"),
    DL_OK("dl_ok"),
    DL_FAIL("dl_fail"),
    APP_CRASH("app_crash"),
}

enum class RsiFeedbackCategory(val wireName: String, val label: String) {
    PLAYBACK("playback", "Playback"),
    EXTENSION("extension", "Source / Extension"),
    DOWNLOAD("download", "Offline Download"),
    SETUP("setup", "Setup Wizard"),
    UI("ui", "UI / Display"),
    FEATURE("feature", "Feature Idea"),
    OTHER("other", "Other"),
}

data class RsiQueuedEvent(
    val type: RsiEventType,
    val tSec: Double,
    val props: Map<String, Any?> = emptyMap(),
)

/**
 * Pure, deterministic sanitizer & wire serializer for XianStream's RSI loop.
 *
 * Privacy contract:
 * - Never serializes series titles, episode names, watch history, URLs, emails, or IPs.
 * - Strict allowlist on both event types and property keys (mirrors rsi-collector/src/core.mjs).
 */
object RsiBeaconSanitizer {
    private const val BASE32_ALPHABET = "abcdefghijklmnopqrstuvwxyz234567"
    private val secureRandom = SecureRandom()

    private val urlRegex = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
    private val emailRegex = Regex("""[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}""", RegexOption.IGNORE_CASE)
    private val ipv4Regex = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""")
    private val whitespaceRegex = Regex("""\s+""")
    private val tokenSafeRegex = Regex("""[^a-z0-9_.:-]""")
    private val multiUnderscoreRegex = Regex("""_+""")
    private val versionSafeRegex = Regex("""[0-9][0-9A-Za-z._+-]{0,31}""")

    private val allowedStringProps = mapOf(
        "step" to 24,
        "src" to 32,
        "cat" to 24,
        "mode" to 24,
        "installer" to 20,
        "sig" to 64,
    )

    private val allowedIntProps = mapOf(
        "http" to (0..999),
        "off" to (0..1),
        "ok" to (0..1),
        "rec" to (0..1),
        "hls" to (0..1),
        "storage" to (0..1),
        "ttff" to (0..120_000),
        "secs" to (0..86_400),
        "cnt" to (0..1_000),
        "mb" to (0..100_000),
    )

    fun generateBase32Token(length: Int): String {
        val safeLen = length.coerceIn(6, 32)
        val bytes = ByteArray(safeLen)
        secureRandom.nextBytes(bytes)
        return buildString(safeLen) {
            for (b in bytes) {
                append(BASE32_ALPHABET[b.toInt() and 31])
            }
        }
    }

    fun stripSensitivePatterns(value: String?, maxLen: Int = 120): String {
        if (value.isNullOrBlank()) return ""
        return value
            .replace(urlRegex, "[redacted-url]")
            .replace(emailRegex, "[redacted-email]")
            .replace(ipv4Regex, "[redacted-ip]")
            .replace(whitespaceRegex, " ")
            .trim()
            .take(maxLen)
    }

    fun sanitizeSourceTag(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val withoutLang = raw
            .replace(urlRegex, "")
            .replace(Regex("""\([^)]*\)"""), "")
            .lowercase()
            .replace(tokenSafeRegex, "_")
            .replace(multiUnderscoreRegex, "_")
            .trim('_')
        return withoutLang.take(32)
    }

    fun sanitizeBuildVersion(raw: String?): String {
        val candidate = raw?.trim().orEmpty()
        return if (versionSafeRegex.matches(candidate)) candidate else "0.0.0"
    }

    fun sanitizeEndpointUrl(raw: String?): String {
        val trimmed = raw?.trim()?.trimEnd('/').orEmpty()
        if (trimmed.isEmpty()) return ""
        val allowedScheme = trimmed.startsWith("https://") ||
            trimmed.startsWith("http://127.0.0.1") ||
            trimmed.startsWith("http://10.0.2.2")
        return if (allowedScheme && !trimmed.contains(' ')) trimmed else ""
    }

    fun sanitizeEventJson(event: RsiQueuedEvent): JsonObject = buildJsonObject {
        put("e", event.type.wireName)
        val tRounded = (event.tSec.coerceIn(0.0, 86_400.0) * 10.0).roundToLong() / 10.0
        put("t", tRounded)
        for ((key, value) in event.props) {
            if (value == null) continue
            val strLimit = allowedStringProps[key]
            if (strLimit != null) {
                val cleaned = if (key == "src") {
                    sanitizeSourceTag(value.toString()).take(strLimit)
                } else {
                    value.toString()
                        .replace(urlRegex, "")
                        .lowercase()
                        .replace(tokenSafeRegex, "_")
                        .replace(multiUnderscoreRegex, "_")
                        .trim('_')
                        .take(strLimit)
                }
                if (cleaned.isNotEmpty()) put(key, cleaned)
                continue
            }
            val intRange = allowedIntProps[key]
            if (intRange != null) {
                val num = when (value) {
                    is Boolean -> if (value) 1 else 0
                    is Number -> value.toInt()
                    else -> value.toString().toIntOrNull()
                }
                if (num != null) {
                    put(key, num.coerceIn(intRange.first, intRange.last))
                }
            }
        }
    }

    fun buildTelemetryPayloadJson(
        buildVersion: String,
        versionCode: Int,
        edition: String,
        apiLevel: Int,
        anonId: String,
        sessionId: String,
        baseSeq: Int,
        events: List<RsiQueuedEvent>,
    ): String {
        val safeEd = when (edition.lowercase()) {
            "android", "dev", "nightly", "beta" -> edition.lowercase()
            else -> "android"
        }
        val payload = buildJsonObject {
            put("app", "xianstream")
            put("b", sanitizeBuildVersion(buildVersion))
            put("c", versionCode.coerceAtLeast(1))
            put("ed", safeEd)
            put("api", apiLevel.coerceIn(21, 60))
            put("p", anonId.lowercase().filter { it in BASE32_ALPHABET }.take(24).ifEmpty { "anon0000" })
            put("s", sessionId.lowercase().filter { it in BASE32_ALPHABET }.take(20).ifEmpty { "sess00" })
            put("i", baseSeq.coerceAtLeast(0))
            put(
                "ev",
                buildJsonArray {
                    events.take(20).forEach { add(sanitizeEventJson(it)) }
                },
            )
        }
        return payload.toString()
    }

    fun buildFeedbackPayloadJson(
        buildVersion: String,
        versionCode: Int,
        edition: String,
        apiLevel: Int,
        category: RsiFeedbackCategory,
        message: String,
        sourceTag: String? = null,
        diagnostics: List<String> = emptyList(),
    ): String {
        val safeEd = when (edition.lowercase()) {
            "android", "dev", "nightly", "beta" -> edition.lowercase()
            else -> "android"
        }
        val cleanMsg = stripSensitivePatterns(message, maxLen = 600)
        val cleanSrc = sanitizeSourceTag(sourceTag)
        val cleanDiag: JsonArray = buildJsonArray {
            diagnostics.take(8)
                .map { stripSensitivePatterns(it, maxLen = 120) }
                .filter { it.isNotEmpty() }
                .forEach { add(JsonPrimitive(it)) }
        }
        val payload = buildJsonObject {
            put("app", "xianstream")
            put("b", sanitizeBuildVersion(buildVersion))
            put("c", versionCode.coerceAtLeast(0))
            put("ed", safeEd)
            put("api", apiLevel.coerceIn(0, 60))
            put("cat", category.wireName)
            put("src", cleanSrc)
            put("msg", cleanMsg)
            put("diag", cleanDiag)
        }
        return payload.toString()
    }

    fun buildGitHubIssueFallbackUrl(
        buildVersion: String,
        apiLevel: Int,
        category: RsiFeedbackCategory,
        message: String,
        sourceTag: String? = null,
        diagnostics: List<String> = emptyList(),
    ): String {
        val cleanVersion = sanitizeBuildVersion(buildVersion)
        val cleanSrc = sanitizeSourceTag(sourceTag)
        val cleanMsg = stripSensitivePatterns(message, maxLen = 600)
        val titlePrefix = if (cleanSrc.isNotEmpty()) {
            "[RSI ${category.label}] ($cleanSrc) "
        } else {
            "[RSI ${category.label}] "
        }
        val title = (titlePrefix + cleanMsg.take(64)).trim()
        val body = buildString {
            appendLine("## User Report")
            appendLine(cleanMsg)
            appendLine()
            appendLine("## Environment")
            appendLine("- App build: `$cleanVersion`")
            appendLine("- Android API: `$apiLevel`")
            appendLine("- Category: `${category.wireName}`")
            if (cleanSrc.isNotEmpty()) {
                appendLine("- Source: `$cleanSrc`")
            }
            val cleanDiag = diagnostics.take(8)
                .map { stripSensitivePatterns(it, maxLen = 120) }
                .filter { it.isNotEmpty() }
            if (cleanDiag.isNotEmpty()) {
                appendLine()
                appendLine("## Sanitized Diagnostics")
                cleanDiag.forEach { appendLine("- $it") }
            }
        }
        val encTitle = URLEncoder.encode(title, StandardCharsets.UTF_8.name())
        val encBody = URLEncoder.encode(body, StandardCharsets.UTF_8.name())
        return "https://github.com/ZachDreamZ/XianStream/issues/new?labels=rsi-feedback&title=$encTitle&body=$encBody"
    }
}
