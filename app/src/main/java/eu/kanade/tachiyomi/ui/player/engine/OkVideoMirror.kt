package eu.kanade.tachiyomi.ui.player.engine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup

internal object OkVideoMirror {
    fun embedId(url: String): String? {
        val parsed = url.toHttpUrlOrNull() ?: return null
        if (!parsed.isHttps || parsed.host !in setOf("ok.ru", "www.ok.ru")) return null
        val parts = parsed.pathSegments
        if (parts.size != 2 || parts.first() != "videoembed") return null
        return parts.last().takeIf { it.isNotEmpty() && it.all(Char::isDigit) }
    }

    data class Streams(val playlist: String, val files: Map<String, String>) {
        fun direct(master: String, quality: Int?): String? {
            val variants = master.lineSequence().filter { it.startsWith("#EXT-X-STREAM-INF:") }.mapNotNull {
                val attrs = OfflineDownloadHelpers.attributes(it)
                val height = attrs["RESOLUTION"]?.substringAfter('x')?.toIntOrNull() ?: return@mapNotNull null
                height to attrs["QUALITY"]
            }
            val selected = variants.filter { quality == null || it.first == quality }.maxByOrNull { it.first }
            return files[selected?.second]
        }
    }

    private fun trusted(raw: String?): String? {
        val url = raw?.toHttpUrlOrNull() ?: return null
        return url.takeIf { it.isHttps && (it.host.endsWith(".vkuser.net") || it.host.endsWith(".ok.ru")) }
            ?.toString()
    }

    fun parse(html: String, id: String): Streams? {
        val options = Jsoup.parse(html).selectFirst("[data-module=OKVideo][data-options]")
            ?.attr("data-options") ?: return null
        return runCatching {
            val metadata = Json.parseToJsonElement(options).jsonObject["flashvars"]
                ?.jsonObject?.get("metadata")?.jsonObject ?: return null
            if (metadata["movie"]?.jsonObject?.get("id")?.jsonPrimitive?.content != id) return null
            val playlist = trusted(metadata["hlsManifestUrl"]?.jsonPrimitive?.content) ?: return null
            val files = metadata["videos"]?.jsonArray.orEmpty().mapNotNull {
                val name = it.jsonObject["name"]?.jsonPrimitive?.content ?: return@mapNotNull null
                val url = trusted(it.jsonObject["url"]?.jsonPrimitive?.content) ?: return@mapNotNull null
                name to url
            }.toMap()
            Streams(playlist, files)
        }.getOrNull()
    }
}
