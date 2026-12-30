package eu.kanade.tachiyomi.ui.player.engine

/** In-memory, bounded diagnostics. Never store raw error strings, URLs or source names. */
class PlaybackDiagnosticHistory {
    enum class Category { CONNECTION, HTTP, IO, DECODER, FORMAT, DRM, OTHER }
    enum class Recovery { MIRROR_SWITCH, SOURCE_FALLBACK, READY }
    private val events = ArrayDeque<String>()
    private var pending = false

    @Synchronized
    fun recordError(code: Int, offline: Boolean) {
        val category = when (code) {
            2001, 2002 -> Category.CONNECTION
            2003, 2004 -> Category.HTTP
            in 2000..2999 -> Category.IO
            in 3000..3999 -> Category.FORMAT
            in 4000..4999 -> Category.DECODER
            in 6000..6999 -> Category.DRM
            else -> Category.OTHER
        }
        pending = true
        add("Error: ${category.name} (${if (offline) "offline" else "online"})")
    }

    @Synchronized
    fun recordRecovery(recovery: Recovery) {
        if (!pending) return
        add("Recovery: ${recovery.name}")
        if (recovery == Recovery.READY) pending = false
    }

    private fun add(event: String) {
        if (events.size == LIMIT) events.removeFirst()
        events.addLast(event)
    }

    @Synchronized
    fun snapshot(): List<String> = events.toList()

    companion object {
        const val LIMIT = 6
        fun safeVersion(value: String?): String =
            value?.takeIf { it.matches(Regex("[0-9][0-9A-Za-z._+-]{0,39}")) } ?: "Unknown"
    }
}
