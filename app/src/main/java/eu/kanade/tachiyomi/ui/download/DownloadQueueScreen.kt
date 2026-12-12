package eu.kanade.tachiyomi.ui.download

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.animateFloatingActionButton
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.components.DropdownMenu
import eu.kanade.presentation.components.NestedMenuItem
import eu.kanade.presentation.download.DownloadQueueList
import eu.kanade.tachiyomi.ui.player.DonghuaPlayerActivity
import kotlinx.coroutines.delay
import mihon.core.navigation.LocalNavigator
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.automirroredrounded.Sort
import mihon.icons.materialsymbols.roundedfilled.Pause
import mihon.icons.materialsymbols.roundedfilled.PlayArrow
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.components.Pill
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.EmptyScreen
import java.util.Locale

@Composable
fun DownloadQueueScreen() {
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val viewModel = metroViewModel<DownloadQueueViewModel>()
    val downloadList by viewModel.state.collectAsStateWithLifecycle()
    val offlineEpisodes by viewModel.offlineEpisodes.collectAsStateWithLifecycle()
    val exportStatus by viewModel.exportStatus.collectAsStateWithLifecycle()

    LaunchedEffect(exportStatus) {
        if (exportStatus != null) {
            delay(4_000L)
            viewModel.clearExportStatus()
        }
    }

    val downloadCount by remember {
        derivedStateOf { downloadList.sumOf { it.downloads.size } }
    }
    val totalOfflineBytes by remember {
        derivedStateOf { offlineEpisodes.sumOf { it.sizeBytes } }
    }

    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior(rememberTopAppBarState())
    var fabExpanded by remember { mutableStateOf(true) }
    val nestedScrollConnection = remember {
        // All this lines just for fab state :/
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                fabExpanded = available.y >= 0
                return scrollBehavior.nestedScrollConnection.onPreScroll(available, source)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                return scrollBehavior.nestedScrollConnection.onPostScroll(consumed, available, source)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                return scrollBehavior.nestedScrollConnection.onPreFling(available)
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                return scrollBehavior.nestedScrollConnection.onPostFling(consumed, available)
            }
        }
    }

    Scaffold(
        topBar = {
            AppBar(
                titleContent = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(MR.strings.label_download_queue),
                            maxLines = 1,
                            modifier = Modifier.weight(1f, false),
                            overflow = TextOverflow.Ellipsis,
                        )
                        val badgeCount = if (downloadCount > 0) downloadCount else offlineEpisodes.size
                        if (badgeCount > 0) {
                            val pillAlpha = if (isSystemInDarkTheme()) 0.12f else 0.08f
                            Pill(
                                text = "$badgeCount",
                                modifier = Modifier.padding(start = 4.dp),
                                color = MaterialTheme.colorScheme.onBackground
                                    .copy(alpha = pillAlpha),
                                fontSize = 14.sp,
                            )
                        }
                    }
                },
                navigateUp = navigator::pop,
                actions = {
                    if (downloadList.isNotEmpty()) {
                        var sortExpanded by remember { mutableStateOf(false) }
                        val onDismissRequest = { sortExpanded = false }
                        DropdownMenu(
                            expanded = sortExpanded,
                            onDismissRequest = onDismissRequest,
                        ) {
                            NestedMenuItem(
                                text = { Text(text = stringResource(MR.strings.action_order_by_upload_date)) },
                                children = { closeMenu ->
                                    DropdownMenuItem(
                                        text = { Text(text = stringResource(MR.strings.action_newest)) },
                                        onClick = {
                                            viewModel.reorderQueue(
                                                { it.chapter.dateUpload },
                                                true,
                                            )
                                            closeMenu()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(text = stringResource(MR.strings.action_oldest)) },
                                        onClick = {
                                            viewModel.reorderQueue(
                                                { it.chapter.dateUpload },
                                                false,
                                            )
                                            closeMenu()
                                        },
                                    )
                                },
                            )
                            NestedMenuItem(
                                text = { Text(text = stringResource(MR.strings.action_order_by_chapter_number)) },
                                children = { closeMenu ->
                                    DropdownMenuItem(
                                        text = { Text(text = stringResource(MR.strings.action_asc)) },
                                        onClick = {
                                            viewModel.reorderQueue(
                                                { it.chapter.chapterNumber },
                                                false,
                                            )
                                            closeMenu()
                                        },
                                    )
                                    DropdownMenuItem(
                                        text = { Text(text = stringResource(MR.strings.action_desc)) },
                                        onClick = {
                                            viewModel.reorderQueue(
                                                { it.chapter.chapterNumber },
                                                true,
                                            )
                                            closeMenu()
                                        },
                                    )
                                },
                            )
                        }

                        AppBarActions(
                            listOf(
                                AppBar.Action(
                                    title = stringResource(MR.strings.action_sort),
                                    icon = MaterialSymbols.AutoMirroredRounded.Sort,
                                    onClick = { sortExpanded = true },
                                ),
                                AppBar.OverflowAction(
                                    title = stringResource(MR.strings.action_cancel_all),
                                    onClick = { viewModel.clearQueue() },
                                ),
                            ),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        floatingActionButton = {
            val isRunning by viewModel.isDownloaderRunning.collectAsStateWithLifecycle()
            SmallExtendedFloatingActionButton(
                text = {
                    val id = if (isRunning) {
                        MR.strings.action_pause
                    } else {
                        MR.strings.action_resume
                    }
                    Text(text = stringResource(id))
                },
                icon = {
                    val icon = if (isRunning) {
                        MaterialSymbols.RoundedFilled.Pause
                    } else {
                        MaterialSymbols.RoundedFilled.PlayArrow
                    }
                    Icon(imageVector = icon, contentDescription = null)
                },
                onClick = {
                    if (isRunning) {
                        viewModel.pauseDownloads()
                    } else {
                        viewModel.startDownloads()
                    }
                },
                expanded = fabExpanded,
                modifier = Modifier.animateFloatingActionButton(
                    visible = downloadList.isNotEmpty(),
                    alignment = Alignment.BottomEnd,
                ),
            )
        },
    ) { contentPadding ->
        if (downloadList.isEmpty() && offlineEpisodes.isEmpty()) {
            EmptyScreen(
                stringRes = MR.strings.information_no_downloads,
                modifier = Modifier.padding(contentPadding),
            )
            return@Scaffold
        }

        if (downloadList.isNotEmpty()) {
            DownloadQueueList(
                sections = downloadList,
                lazyListState = rememberLazyListState(),
                contentPadding = contentPadding,
                onReorder = viewModel::reorder,
                onMove = viewModel::move,
                onMoveSeries = viewModel::moveSeries,
                onCancel = { viewModel.cancel(listOf(it)) },
                onCancelSeries = viewModel::cancelSeries,
                modifier = Modifier.nestedScroll(nestedScrollConnection),
            )
        } else {
            OfflineVaultList(
                entries = offlineEpisodes,
                totalBytes = totalOfflineBytes,
                exportStatus = exportStatus,
                contentPadding = contentPadding,
                onPlay = { entry ->
                    val intent = DonghuaPlayerActivity.newIntent(
                        context = context,
                        mangaId = entry.mangaId,
                        chapterId = entry.episodeId,
                    )
                    context.startActivity(intent)
                },
                onExport = viewModel::exportOfflineEpisode,
                onDelete = { viewModel.deleteOfflineEpisode(it.episodeId) },
                modifier = Modifier.nestedScroll(nestedScrollConnection),
            )
        }
    }
}

@Composable
private fun OfflineVaultList(
    entries: List<OfflineVaultEntry>,
    totalBytes: Long,
    exportStatus: String?,
    contentPadding: PaddingValues,
    onPlay: (OfflineVaultEntry) -> Unit,
    onExport: (OfflineVaultEntry) -> Unit,
    onDelete: (OfflineVaultEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = contentPadding.calculateTopPadding() + 12.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "vault_header") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color(0xFF0E1B19),
                border = BorderStroke(1.dp, Color(0x555EEAD4)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(
                        text = "Offline Vault",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFF5EEAD4),
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "${entries.size} saved episode${if (entries.size == 1) "" else "s"} · ${formatVaultBytes(
                            totalBytes,
                        )}",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFFE8C06A),
                    )
                    if (!exportStatus.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = exportStatus,
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                        )
                    }
                }
            }
        }

        items(entries, key = { it.episodeId }) { entry ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text(
                        text = entry.seriesTitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color(0xFF5EEAD4),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = entry.episodeName,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${entry.formatExt} · ${formatVaultBytes(entry.sizeBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = { onPlay(entry) }) {
                            Text("Play Offline", color = Color(0xFF5EEAD4))
                        }
                        TextButton(onClick = { onExport(entry) }) {
                            Text("Export MP4", color = Color(0xFFE8C06A))
                        }
                        TextButton(onClick = { onDelete(entry) }) {
                            Text("Delete", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}

private fun formatVaultBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 MB"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1024.0) {
        String.format(Locale.US, "%.2f GB", mb / 1024.0)
    } else {
        String.format(Locale.US, "%.1f MB", mb)
    }
}
