package eu.kanade.tachiyomi.ui.reader.viewer

import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import okio.BufferedSource

/**
 * Legacy manga image-optimization hooks stripped for XianStream.
 * All media optimization is now handled by the Media3 video pipeline in
 * `eu.kanade.tachiyomi.ui.player.engine.VideoOptimizationEngine`.
 */
fun DualPageSettings.processPagedImage(
    page: ReaderPage,
    imageSource: BufferedSource,
    isLeftToRight: Boolean,
    onPageSplit: (InsertPage) -> Unit,
): BufferedSource = imageSource

fun DualPageSettings.processStripImage(imageSource: BufferedSource): BufferedSource = imageSource
