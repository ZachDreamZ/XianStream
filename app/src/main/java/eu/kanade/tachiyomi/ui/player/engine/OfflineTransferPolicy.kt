package eu.kanade.tachiyomi.ui.player.engine

import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest

enum class OfflineTransferBlock(val message: String) {
    NO_NETWORK("Paused: no network connection"),
    WIFI_REQUIRED("Paused: waiting for unmetered Wi-Fi"),
    LOW_STORAGE("Paused: free up storage to continue"),
}

class OfflineTransferPaused(val reason: OfflineTransferBlock) : IOException(reason.message)

object OfflineTransferPolicy {
    const val STORAGE_RESERVE_BYTES = 128L * 1024L * 1024L

    fun checkpointIdentity(vararg parts: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        parts.forEach { part ->
            val bytes = part.toByteArray(Charsets.UTF_8)
            digest.update(ByteBuffer.allocate(4).putInt(bytes.size).array())
            digest.update(bytes)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private val CONTENT_RANGE_REGEX = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)", RegexOption.IGNORE_CASE)

    fun matchesContentRange(value: String?, start: Long, end: Long, size: Long): Boolean {
        if (value == null) return false
        val match = CONTENT_RANGE_REGEX.matchEntire(value.trim()) ?: return false
        return match.groupValues[1].toLongOrNull() == start &&
            match.groupValues[2].toLongOrNull() == end &&
            match.groupValues[3].toLongOrNull() == size
    }

    fun completedChunkIndices(
        checkpoint: List<String>,
        identity: String,
        partLength: Long,
        expectedLength: Long,
        chunkCount: Int,
    ): Set<Int>? {
        if (partLength != expectedLength || checkpoint.firstOrNull() != identity) return null
        return checkpoint.drop(1).mapNotNull { it.toIntOrNull() }.filter { it in 0 until chunkCount }.toSet()
    }

    fun networkBlock(
        connected: Boolean,
        wifi: Boolean,
        metered: Boolean,
        wifiOnly: Boolean,
    ): OfflineTransferBlock? = when {
        !connected -> OfflineTransferBlock.NO_NETWORK
        wifiOnly && (!wifi || metered) -> OfflineTransferBlock.WIFI_REQUIRED
        else -> null
    }

    fun storageBlock(availableBytes: Long, additionalBytes: Long = 0L): OfflineTransferBlock? =
        if (availableBytes < STORAGE_RESERVE_BYTES ||
            additionalBytes.coerceAtLeast(0L) > availableBytes - STORAGE_RESERVE_BYTES
        ) {
            OfflineTransferBlock.LOW_STORAGE
        } else {
            null
        }

    fun requireSpace(availableBytes: Long, additionalBytes: Long = 0L) {
        storageBlock(availableBytes, additionalBytes)?.let { throw OfflineTransferPaused(it) }
    }

    fun <T> writeWithReserve(
        availableBytes: () -> Long,
        additionalBytes: Long,
        write: () -> T,
    ): T {
        requireSpace(availableBytes(), additionalBytes)
        return write()
    }
}

/**
 * Evaluates [guard] immediately on first check, caches `true` for [intervalMs] to avoid
 * per-read Binder/statvfs IPC in tight prefetch loops, and latches `false` once blocked.
 */
internal fun throttledGuard(
    intervalMs: Long = 250L,
    clockMs: () -> Long = System::currentTimeMillis,
    guard: () -> Boolean,
): () -> Boolean {
    var checked = false
    var blocked = false
    var lastCheckMs = 0L
    return {
        if (blocked) {
            false
        } else {
            val now = clockMs()
            if (!checked || now - lastCheckMs >= intervalMs) {
                checked = true
                lastCheckMs = now
                if (!guard()) {
                    blocked = true
                }
            }
            !blocked
        }
    }
}

/** Background prefetch only; a partial or disallowed response is never cached. */
internal fun readGuardedPrefetch(
    input: java.io.InputStream,
    mayRead: () -> Boolean,
    maxBytes: Int,
    expectedBytes: Long = -1L,
): ByteArray? {
    val initialCapacity = if (expectedBytes in 1L..maxBytes.toLong()) {
        expectedBytes.toInt()
    } else {
        maxBytes.coerceAtMost(64 * 1024)
    }
    val output = java.io.ByteArrayOutputStream(initialCapacity)
    val buffer = ByteArray(32 * 1024)
    while (mayRead()) {
        val read = input.read(buffer)
        if (read < 0) return if (mayRead()) output.toByteArray() else null
        if (read > maxBytes - output.size()) return null
        output.write(buffer, 0, read)
    }
    return null
}
