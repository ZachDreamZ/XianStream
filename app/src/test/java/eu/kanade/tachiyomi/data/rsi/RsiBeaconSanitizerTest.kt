package eu.kanade.tachiyomi.data.rsi

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RsiBeaconSanitizerTest {

    @Test
    fun `stripSensitivePatterns redacts urls emails and ipv4 addresses`() {
        val raw = "Failed at https://secret.example.com/ep1?token=xyz mail user@domain.com from 10.20.30.40"
        val cleaned = RsiBeaconSanitizer.stripSensitivePatterns(raw, maxLen = 200)
        assertFalse(cleaned.contains("https://"))
        assertFalse(cleaned.contains("user@domain.com"))
        assertFalse(cleaned.contains("10.20.30.40"))
        assertTrue(cleaned.contains("[redacted-url]"))
        assertTrue(cleaned.contains("[redacted-email]"))
        assertTrue(cleaned.contains("[redacted-ip]"))
    }

    @Test
    fun `sanitizeSourceTag strips language suffixes urls and spaces`() {
        assertEquals("donghuastream", RsiBeaconSanitizer.sanitizeSourceTag("DonghuaStream (EN)"))
        assertEquals("mister_donghua", RsiBeaconSanitizer.sanitizeSourceTag("Mister Donghua"))
        assertEquals("", RsiBeaconSanitizer.sanitizeSourceTag("https://secret.site/watch"))
    }

    @Test
    fun `buildTelemetryPayloadJson enforces strict property allowlist`() {
        val jsonText = RsiBeaconSanitizer.buildTelemetryPayloadJson(
            buildVersion = "0.21.3.129",
            versionCode = 40,
            edition = "android",
            apiLevel = 34,
            anonId = "abcdefghijklmnop",
            sessionId = "sessabcdef",
            baseSeq = 3,
            events = listOf(
                RsiQueuedEvent(
                    type = RsiEventType.PLAY_FAIL,
                    tSec = 14.26,
                    props = mapOf(
                        "src" to "AnimeXin (EN)",
                        "cat" to "HTTP",
                        "http" to 403,
                        "off" to false,
                        "title" to "Battle Through The Heavens Ep 5",
                        "url" to "https://cdn.secret/master.m3u8",
                    ),
                ),
            ),
        )
        val root = Json.parseToJsonElement(jsonText).jsonObject
        assertEquals("xianstream", root["app"]?.jsonPrimitive?.content)
        assertEquals("0.21.3.129", root["b"]?.jsonPrimitive?.content)
        val ev = root["ev"]!!.jsonArray[0].jsonObject
        assertEquals("play_fail", ev["e"]?.jsonPrimitive?.content)
        assertEquals("animexin", ev["src"]?.jsonPrimitive?.content)
        assertEquals("403", ev["http"]?.jsonPrimitive?.content)
        assertEquals("0", ev["off"]?.jsonPrimitive?.content)
        assertFalse(ev.containsKey("title"))
        assertFalse(ev.containsKey("url"))
        assertFalse(jsonText.contains("Battle Through"))
        assertFalse(jsonText.contains("cdn.secret"))
    }

    @Test
    fun `buildFeedbackPayloadJson and github fallback redact urls and carry diagnostics`() {
        val jsonText = RsiBeaconSanitizer.buildFeedbackPayloadJson(
            buildVersion = "0.21.3.129",
            versionCode = 40,
            edition = "android",
            apiLevel = 34,
            category = RsiFeedbackCategory.PLAYBACK,
            message = "Video stalls at 15s https://example.com/private",
            sourceTag = "DonghuaFans (EN)",
            diagnostics = listOf("Error: HTTP (online)", "Recovery: SOURCE_FALLBACK"),
        )
        assertFalse(jsonText.contains("example.com/private"))
        assertTrue(jsonText.contains("donghuafans"))
        assertTrue(jsonText.contains("Error: HTTP (online)"))

        val issueUrl = RsiBeaconSanitizer.buildGitHubIssueFallbackUrl(
            buildVersion = "0.21.3.129",
            apiLevel = 34,
            category = RsiFeedbackCategory.PLAYBACK,
            message = "Video stalls at 15s https://example.com/private",
            sourceTag = "DonghuaFans (EN)",
            diagnostics = listOf("Error: HTTP (online)"),
        )
        assertTrue(issueUrl.startsWith("https://github.com/ZachDreamZ/XianStream/issues/new?labels=rsi-feedback"))
        assertFalse(issueUrl.contains("example.com"))
    }

    @Test
    fun `sanitizeEndpointUrl allows https and local dev hosts only`() {
        assertEquals(
            "https://rsi.xianstream.workers.dev",
            RsiBeaconSanitizer.sanitizeEndpointUrl("https://rsi.xianstream.workers.dev/"),
        )
        assertEquals(
            "http://127.0.0.1:8787",
            RsiBeaconSanitizer.sanitizeEndpointUrl("http://127.0.0.1:8787/"),
        )
        assertEquals("", RsiBeaconSanitizer.sanitizeEndpointUrl("http://evil.example.com"))
        assertEquals("", RsiBeaconSanitizer.sanitizeEndpointUrl("javascript:alert(1)"))
    }

    @Test
    fun `generateBase32Token produces valid length and alphabet`() {
        val token = RsiBeaconSanitizer.generateBase32Token(16)
        assertEquals(16, token.length)
        assertTrue(token.all { it in "abcdefghijklmnopqrstuvwxyz234567" })
    }
}
