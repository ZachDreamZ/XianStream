package eu.kanade.tachiyomi.source.donghua

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

data class DiscoveredMediaServer(
    val name: String,
    val address: String,
    val serverId: String,
)

/**
 * Automatic zero-config LAN server discovery for Jellyfin / Emby servers.
 *
 * Broadcasts the standard UDP discovery packet (`who is JellyfinServer?`) on port 7359
 * so users never have to type IP addresses manually.
 */
@Inject
@SingleIn(AppScope::class)
class LanDonghuaServerDiscovery(
    private val json: Json,
) {
    suspend fun discoverServers(timeoutMs: Int = 2500): List<DiscoveredMediaServer> = withContext(Dispatchers.IO) {
        val found = linkedMapOf<String, DiscoveredMediaServer>()
        runCatching {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.soTimeout = 700

                val queryBytes = DISCOVERY_QUERY.toByteArray(Charsets.UTF_8)
                val broadcastAddr = InetAddress.getByName("255.255.255.255")
                val sendPacket = DatagramPacket(queryBytes, queryBytes.size, broadcastAddr, DISCOVERY_PORT)
                socket.send(sendPacket)

                val deadline = System.currentTimeMillis() + timeoutMs
                val recvBuffer = ByteArray(2048)
                while (System.currentTimeMillis() < deadline) {
                    val recvPacket = DatagramPacket(recvBuffer, recvBuffer.size)
                    try {
                        socket.receive(recvPacket)
                        val payload = String(recvPacket.data, 0, recvPacket.length, Charsets.UTF_8)
                        val obj = json.parseToJsonElement(payload).jsonObject
                        val address = obj["Address"]?.jsonPrimitive?.content ?: continue
                        val name = obj["Name"]?.jsonPrimitive?.content ?: "Jellyfin / Emby Server"
                        val id = obj["Id"]?.jsonPrimitive?.content ?: address
                        found[id] = DiscoveredMediaServer(name = name, address = address, serverId = id)
                    } catch (_: Exception) {
                        // Timeout slice elapsed; continue until deadline
                    }
                }
            }
        }
        found.values.toList()
    }

    companion object {
        private const val DISCOVERY_PORT = 7359
        private const val DISCOVERY_QUERY = "who is JellyfinServer?"
    }
}
