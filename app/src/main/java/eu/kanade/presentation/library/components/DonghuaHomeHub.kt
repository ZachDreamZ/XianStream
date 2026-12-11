package eu.kanade.presentation.library.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.manga.components.MangaCover
import eu.kanade.tachiyomi.ui.player.engine.AiringScheduleDay
import eu.kanade.tachiyomi.ui.player.engine.ContinueWatchingEntry
import eu.kanade.tachiyomi.ui.player.engine.DonghuaScheduleHelper
import eu.kanade.tachiyomi.ui.player.engine.WatchStatsSnapshot
import eu.kanade.tachiyomi.ui.player.engine.WatchStatsStore
import tachiyomi.domain.library.model.LibraryManga
import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Flagship Donghua Home Hub displayed above the Library grid:
 * 1. "Continue Watching" Hero Rail with episode progress bars & 1-tap direct-to-player resume.
 * 2. Toggleable Mon–Sun "Airing Calendar" strip grouping ongoing library donghua by release day.
 */
@Composable
fun DonghuaHomeHub(
    allLibraryManga: List<LibraryManga>,
    onClickDonghua: (Long) -> Unit,
    onContinueWatching: ((LibraryManga) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val watchStats = remember(allLibraryManga) {
        WatchStatsStore.getSnapshot(context)
    }
    val continueItems = remember(allLibraryManga) {
        DonghuaScheduleHelper.buildContinueWatchingList(allLibraryManga, limit = 8)
    }
    val weeklySchedule = remember(allLibraryManga) {
        DonghuaScheduleHelper.buildWeeklyAiringSchedule(allLibraryManga)
    }
    val hasOngoingSchedule = remember(weeklySchedule) {
        weeklySchedule.any { it.entries.isNotEmpty() }
    }

    if (continueItems.isEmpty() && !hasOngoingSchedule) return

    var showSchedule by rememberSaveable { mutableStateOf(false) }
    val today = remember { LocalDate.now().dayOfWeek }
    var selectedDay by rememberSaveable { mutableStateOf(today) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (watchStats.totalWatchMs > 0L || watchStats.episodesCompleted > 0) {
            CultivationRealmStrip(
                stats = watchStats,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (continueItems.isNotEmpty()) "Continue Watching" else "Donghua Hub",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            if (hasOngoingSchedule) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (showSchedule) Color(0xFF0E513D) else MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (showSchedule) Color(0xFFE8C06A) else Color(0x335EEAD4),
                    ),
                    modifier = Modifier.clickable { showSchedule = !showSchedule },
                ) {
                    Text(
                        text = if (showSchedule) "Hide Schedule" else "Airing Calendar",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (showSchedule) Color(0xFFE8C06A) else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }

        if (continueItems.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(continueItems, key = { it.libraryManga.id }) { entry ->
                    ContinueWatchingCard(
                        entry = entry,
                        onOpenDetails = { onClickDonghua(entry.libraryManga.id) },
                        onResume = {
                            if (onContinueWatching != null) {
                                onContinueWatching(entry.libraryManga)
                            } else {
                                onClickDonghua(entry.libraryManga.id)
                            }
                        },
                    )
                }
            }
        }

        AnimatedVisibility(visible = showSchedule && hasOngoingSchedule) {
            WeeklyAiringSchedulePanel(
                schedule = weeklySchedule,
                today = today,
                selectedDay = selectedDay,
                onSelectDay = { selectedDay = it },
                onClickDonghua = onClickDonghua,
            )
        }
    }
}

@Composable
private fun ContinueWatchingCard(
    entry: ContinueWatchingEntry,
    onOpenDetails: () -> Unit,
    onResume: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF10181A),
        border = BorderStroke(1.dp, Color(0x335EEAD4)),
        modifier = Modifier
            .width(226.dp)
            .clickable(onClick = onOpenDetails),
    ) {
        Row(
            modifier = Modifier.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MangaCover.Book(
                data = entry.libraryManga.manga,
                modifier = Modifier.width(46.dp),
                shape = RoundedCornerShape(8.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = entry.libraryManga.manga.title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "Ep. ${entry.watchedEpisodes} / ${entry.totalEpisodes}",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF9EB5B0),
                )
                LinearProgressIndicator(
                    progress = { entry.progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = Color(0xFF5EEAD4),
                    trackColor = Color(0x33FFFFFF),
                )
                Spacer(modifier = Modifier.height(1.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xDD0F6B50))
                        .clickable(onClick = onResume)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = "Resume Ep. ${entry.nextEpisodeNumber}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFE8C06A),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun WeeklyAiringSchedulePanel(
    schedule: List<AiringScheduleDay>,
    today: DayOfWeek,
    selectedDay: DayOfWeek,
    onSelectDay: (DayOfWeek) -> Unit,
    onClickDonghua: (Long) -> Unit,
) {
    val activeDay = schedule.firstOrNull { it.dayOfWeek == selectedDay }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(schedule, key = { it.dayOfWeek.name }) { day ->
                val isSelected = day.dayOfWeek == selectedDay
                val isToday = day.dayOfWeek == today
                val badgeCount = day.entries.size
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = when {
                        isSelected -> Color(0xDD0F6B50)
                        isToday -> Color(0xFF182624)
                        else -> Color(0xFF10181A)
                    },
                    border = BorderStroke(
                        width = 1.dp,
                        color = when {
                            isSelected -> Color(0xFFE8C06A)
                            isToday -> Color(0x885EEAD4)
                            else -> Color(0x22FFFFFF)
                        },
                    ),
                    modifier = Modifier.clickable { onSelectDay(day.dayOfWeek) },
                ) {
                    Text(
                        text = if (badgeCount > 0) "${day.shortLabel} ($badgeCount)" else day.shortLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (isSelected || isToday) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) Color(0xFFE8C06A) else Color.White,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }

        val dayEntries = activeDay?.entries.orEmpty()
        if (dayEntries.isEmpty()) {
            Text(
                text = "No ongoing donghua tracked for ${activeDay?.shortLabel ?: "this day"}.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(dayEntries, key = { it.id }) { lm ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xFF141C1F),
                        modifier = Modifier
                            .width(156.dp)
                            .clickable { onClickDonghua(lm.id) },
                    ) {
                        Row(
                            modifier = Modifier.padding(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MangaCover.Book(
                                data = lm.manga,
                                modifier = Modifier.width(34.dp),
                                shape = RoundedCornerShape(6.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = lm.manga.title,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = if (lm.unreadCount > 0L) {
                                        "${lm.unreadCount} unwatched"
                                    } else {
                                        "Caught up"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (lm.unreadCount > 0L) Color(0xFF5EEAD4) else Color(0xFF8FA8A2),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CultivationRealmStrip(
    stats: WatchStatsSnapshot,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF0E1618),
        border = BorderStroke(1.dp, Color(0x44E8C06A)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stats.realm.title.uppercase(),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFE8C06A),
                )
                val streakPart = if (stats.currentStreakDays > 0) {
                    " · ${stats.currentStreakDays}d streak"
                } else {
                    ""
                }
                Text(
                    text = "${stats.formattedHours()} · ${stats.episodesCompleted} eps$streakPart",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = Color(0xFF5EEAD4),
                )
            }
            LinearProgressIndicator(
                progress = { stats.progressToNextRealm },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = Color(0xFFE8C06A),
                trackColor = Color(0x285EEAD4),
            )
        }
    }
}
