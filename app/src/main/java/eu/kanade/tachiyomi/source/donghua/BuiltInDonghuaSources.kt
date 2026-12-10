package eu.kanade.tachiyomi.source.donghua

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.source.Source

/**
 * Registry of native Donghua video sources compiled directly into XianStream.
 * Registered automatically by [eu.kanade.tachiyomi.source.AndroidSourceManager]
 * so they appear immediately under Browse → Sources without external APK installs.
 */
@Inject
@SingleIn(AppScope::class)
class BuiltInDonghuaSources(
    private val selfHostedSource: SelfHostedDonghuaSource,
    private val customM3uSource: CustomM3uDonghuaSource,
) {
    fun getAll(): List<Source> = listOf(
        selfHostedSource,
        customM3uSource,
    )
}
