package eu.kanade.tachiyomi.ui.home

import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import coil3.BitmapImage
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.allowHardware
import dev.zacsweers.metrox.viewmodel.metroViewModel
import eu.kanade.tachiyomi.ui.reader.ReaderActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import mihon.core.navigation.LocalNavigator
import mihon.core.navigation.MangaRoute
import mihon.core.navigation.OnboardingRoute
import mihon.icons.materialsymbols.MaterialSymbols
import mihon.icons.materialsymbols.rounded.Refresh
import mihon.icons.materialsymbols.roundedfilled.PlayArrow
import tachiyomi.domain.manga.model.Manga
import kotlin.math.ceil

private val Ink = Color(0xFF080E10)
private val Jade = Color(0xFF72F1CE)
private val Gold = Color(0xFFF2CC87)
private val Mist = Color(0xFFB4C6C5)

@Composable
internal fun AscensionScreen(onHistory: () -> Unit, onBrowse: () -> Unit) {
    val vm = metroViewModel<AscensionViewModel>()
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var opening by remember { mutableStateOf(false) }
    val open: (Manga) -> Unit = { title ->
        if (!opening) {
            opening = true
            scope.launch {
                try {
                    navigator.push(MangaRoute(vm.localId(title)))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    Toast.makeText(context, "Could not open this series. Try again.", Toast.LENGTH_SHORT).show()
                } finally {
                    opening = false
                }
            }
        }
    }
    LazyColumn(
        Modifier.fillMaxSize().background(Ink).statusBarsPadding(),
        contentPadding = PaddingValues(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        item("header") {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("XIAN", color = Jade, fontSize = 19.sp, letterSpacing = 2.sp, fontWeight = FontWeight.Black)
                Text(
                    "STREAM",
                    color = Color.White,
                    fontSize = 19.sp,
                    letterSpacing = 2.sp,
                    fontWeight = FontWeight.Light,
                )
                Spacer(Modifier.weight(1f))
                if (state.loading) {
                    CircularProgressIndicator(Modifier.padding(14.dp).size(18.dp), color = Jade, strokeWidth = 2.dp)
                } else {
                    IconButton(onClick = vm::retry) {
                        Icon(MaterialSymbols.Rounded.Refresh, "Refresh home", tint = Mist)
                    }
                }
                IconButton(onClick = onHistory) {
                    Icon(TopLevelRoute.History.options(false).icon, "Watch history", tint = Color.White)
                }
            }
        }
        if (state.featured.isNotEmpty()) {
            item("spotlight") { Spotlight(state.featured, open) }
        }
        if (state.watching.isNotEmpty()) {
            item("watching") {
                ShelfTitle("Continue watching", onHistory)
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 18.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(state.watching, key = { it.manga.id }) { card ->
                        ContinueCard(card) {
                            context.startActivity(ReaderActivity.newIntent(context, card.manga.id, card.chapter.id))
                        }
                    }
                }
            }
        }
        items(state.shelves, key = { it.label }) { shelf ->
            ShelfTitle(shelf.label)
            LazyRow(
                contentPadding = PaddingValues(horizontal = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                itemsIndexed(shelf.titles, key = { _, title -> title.seriesKey() }) { index, title ->
                    Poster(title, if (shelf.label == "Trending now") index + 1 else null) { open(title) }
                }
            }
        }
        if (state.discoveryFailed || (!state.loading && !state.hasSources) || state.featured.isEmpty()) {
            item("empty") {
                Column(
                    Modifier.padding(horizontal = 18.dp).fillMaxWidth()
                        .background(Color(0xFF10201F), RoundedCornerShape(20.dp)).padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        when {
                            state.loading -> "Finding your next series…"
                            state.discoveryFailed -> "Couldn’t refresh your sources"
                            else -> "Make this space yours"
                        },
                        color = Color.White,
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        when {
                            state.loading -> "Checking your enabled sources."
                            state.discoveryFailed -> "Check your connection or open a source in Browse."
                            else -> "Enable a video source in Browse or add a series to your library."
                        },
                        color = Mist,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!state.loading && !state.hasSources) {
                            Button(
                                onClick = { navigator.push(OnboardingRoute) },
                                colors = ButtonDefaults.buttonColors(containerColor = Jade, contentColor = Ink),
                            ) {
                                Text("Run Setup Wizard", fontWeight = FontWeight.Bold)
                            }
                        }
                        TextButton(onClick = onBrowse) { Text("Browse sources  →", color = Jade) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Spotlight(titles: List<Manga>, open: (Manga) -> Unit) {
    val pager = rememberPagerState { titles.size }
    val dragging by pager.interactionSource.collectIsDraggedAsState()
    val owner = LocalLifecycleOwner.current
    val motion = LocalContext.current.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
        ?.isTouchExplorationEnabled != true
    LaunchedEffect(owner, titles.size, dragging, motion, pager.settledPage) {
        if (dragging || !motion || titles.size < 2) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            delay(8_000)
            pager.animateScrollToPage((pager.currentPage + 1) % titles.size)
        }
    }
    Box(
        Modifier.padding(
            horizontal = 14.dp,
        ).fillMaxWidth().heightIn(max = 420.dp).aspectRatio(1.04f).clip(RoundedCornerShape(24.dp)),
    ) {
        HorizontalPager(pager, Modifier.fillMaxSize()) { page ->
            val manga = titles[page]
            val context = LocalContext.current
            var tint by remember(manga.thumbnailUrl) { mutableStateOf(Color(0xFF103A36)) }
            val shade by animateColorAsState(tint)
            Box(Modifier.fillMaxSize().background(shade).clickable { open(manga) }) {
                val request = remember(manga) { ImageRequest.Builder(context).data(manga).allowHardware(false).build() }
                AsyncImage(
                    model = request,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alignment = androidx.compose.ui.BiasAlignment(0f, -0.48f),
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        val offset = pager.getOffsetDistanceInPages(page)
                        translationX = -size.width * offset * 0.18f
                        scaleX = 1.06f
                        scaleY = 1.06f
                    },
                    onSuccess = { result ->
                        val bitmap = (result.result.image as? BitmapImage)?.bitmap
                        if (bitmap != null && !bitmap.isRecycled) {
                            val sample = Color(bitmap.getPixel(bitmap.width / 2, bitmap.height / 3))
                            tint = androidx.compose.ui.graphics.lerp(Ink, sample, 0.28f)
                        }
                    },
                )
                Box(
                    Modifier.matchParentSize().background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.16f),
                            0.32f to Color.Transparent,
                            0.78f to shade.copy(alpha = 0.91f),
                            1f to Ink,
                        ),
                    ),
                )
                Column(Modifier.align(Alignment.BottomStart).padding(20.dp)) {
                    Text(
                        "SPOTLIGHT   /   0${page + 1}",
                        color = Gold,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.sp,
                    )
                    Text(
                        manga.title,
                        color = Color.White,
                        fontSize = 29.sp,
                        lineHeight = 33.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
                    if (!manga.genre.isNullOrEmpty()) {
                        Text(
                            manga.genre.orEmpty().take(3).joinToString("   ·   "),
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Button(
                        onClick = { open(manga) },
                        modifier = Modifier.padding(top = 10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Jade, contentColor = Ink),
                    ) {
                        Text("View series  →", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        Row(
            Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = 40.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            repeat(titles.size) { index ->
                val selected = index == pager.currentPage
                Box(
                    Modifier.size(
                        if (selected) 18.dp else 5.dp,
                        5.dp,
                    ).background(if (selected) Jade else Mist.copy(alpha = 0.45f), CircleShape),
                )
            }
        }
    }
}

@Composable
private fun ShelfTitle(title: String, onHistory: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title,
            color = Color.White,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        if (onHistory != null) {
            Text(
                "History  →",
                color = Jade,
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.clickable(onClick = onHistory).padding(6.dp),
            )
        }
    }
}

@Composable
private fun Poster(title: Manga, rank: Int?, onClick: () -> Unit) {
    Column(Modifier.width(126.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick)) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.7f).clip(RoundedCornerShape(12.dp)).background(Color(0xFF162C2B))) {
            Text(
                title.title.take(1),
                Modifier.align(Alignment.Center),
                color = Jade,
                style = MaterialTheme.typography.headlineLarge,
            )
            AsyncImage(
                model = title,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (rank != null) {
                Text(
                    rank.toString().padStart(2, '0'),
                    Modifier.padding(7.dp).background(Ink.copy(alpha = 0.86f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    color = Gold,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Text(
            title.title,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(top = 7.dp),
        )
    }
}

@Composable
private fun ContinueCard(card: WatchCard, play: () -> Unit) {
    val chapter = card.chapter
    val elapsed = chapter.lastPageRead.coerceAtLeast(0)
    val number = chapter.chapterNumber.toString().removeSuffix(".0")
    val episode = if (chapter.isRecognizedNumber) "Ep $number" else chapter.name
    val detail = when {
        elapsed == 0 -> "Up next"
        card.durationSeconds > elapsed -> "${ceil((card.durationSeconds - elapsed) / 60.0).toInt()} min left"
        else -> "%d:%02d watched".format(elapsed / 60, elapsed % 60)
    }
    Column(
        Modifier.width(240.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF142020)).clickable(onClick = play),
    ) {
        Box(Modifier.fillMaxWidth().height(118.dp)) {
            AsyncImage(
                model = card.manga,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Icon(
                MaterialSymbols.RoundedFilled.PlayArrow,
                "Resume",
                Modifier.align(Alignment.Center).size(44.dp)
                    .background(Ink.copy(alpha = 0.78f), CircleShape).padding(8.dp),
                tint = Jade,
            )
            if (card.durationSeconds > 0) {
                LinearProgressIndicator(
                    progress = { (elapsed.toFloat() / card.durationSeconds).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().align(Alignment.BottomStart),
                    color = Jade,
                    trackColor = Ink,
                )
            }
        }
        Text(
            card.manga.title,
            Modifier.padding(start = 12.dp, top = 10.dp, end = 12.dp),
            color = Color.White,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            "$episode   ·   $detail",
            Modifier.padding(start = 12.dp, top = 3.dp, bottom = 12.dp, end = 12.dp),
            color = Mist,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}
