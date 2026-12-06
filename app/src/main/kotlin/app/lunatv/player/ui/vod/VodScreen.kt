package app.lunatv.player.ui.vod

import android.content.pm.ApplicationInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Text
import app.lunatv.core.*
import app.lunatv.player.R
import app.lunatv.player.navigation.Section
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaDimensions as D

/** Same composables for both kinds. The preview has no locators, persistence or network calls. */
@Composable
internal fun VodScreen(section: Section, onManage: () -> Unit) {
    val context = LocalContext.current
    val debug = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    val series = section == Section.SERIES
    val kind = if (series) MediaKind.SERIES else MediaKind.MOVIE
    var demo by rememberSaveable(section) { mutableStateOf(false) }
    var selected by rememberSaveable(section) { mutableStateOf<String?>(null) }
    var category by rememberSaveable(section) { mutableStateOf<Int?>(null) }
    var season by rememberSaveable(section) { mutableIntStateOf(1) }
    val grid = rememberLazyGridState()
    val returnFocus = remember { FocusRequester() }
    val first = remember { FocusRequester() }
    val items = if (debug && demo) (1..18).map { n ->
        VodItem(VodKey("debug-preview", kind, n.toString()),
            stringResource(if (series) R.string.ui_demo_series else R.string.ui_demo_movie, n),
            providerMetadata = VodMetadata(overview = stringResource(R.string.ui_demo_description)),
            categoryId = ((n - 1) % 3 + 1).toString())
    } else emptyList()
    val rows = items.filter { category == null || it.categoryId == category.toString() }
    val detail = items.firstOrNull { it.key.mediaId == selected }
    var restore by remember { mutableStateOf<String?>(null) }
    BackHandler(enabled = debug && (detail != null || demo)) {
        if (detail != null) { restore = selected; selected = null }
        else { demo = false; category = null; restore = null }
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.PanelGap)) {
        if (debug && demo) Text(stringResource(R.string.ui_demo_banner), color = C.Accent, fontSize = 13.sp)
        if (detail != null) {
            VodDetails(detail, season, { season = it }) {
                restore = selected
                selected = null
            }
        } else if (items.isEmpty()) {
            Text(stringResource(R.string.ui_vod_pending), color = C.Secondary, fontSize = 16.sp)
            TvButton(stringResource(R.string.playlists), onManage)
            if (debug) TvButton(stringResource(R.string.ui_demo_open), { demo = true })
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvButton(stringResource(R.string.ui_demo_close), { demo = false; category = null; restore = null })
                Text(stringResource(R.string.ui_catalog_count, rows.size), color = C.Secondary,
                    modifier = Modifier.align(Alignment.CenterVertically))
            }
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(D.PanelGap)) {
                Column(Modifier.width(D.GroupWidth).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.ui_groups), color = C.Secondary, fontSize = 12.sp)
                    TvButton(stringResource(R.string.ui_all), { category = null; restore = null },
                        Modifier.fillMaxWidth(), selected = category == null)
                    (1..3).forEach { n ->
                        TvButton(stringResource(R.string.ui_demo_category, n), { category = n; restore = null },
                            Modifier.fillMaxWidth(), selected = category == n)
                    }
                }
                LazyVerticalGrid(columns = GridCells.Adaptive(D.PosterWidth),
                    modifier = Modifier.weight(1f).fillMaxHeight(), state = grid,
                    horizontalArrangement = Arrangement.spacedBy(D.CardGap),
                    verticalArrangement = Arrangement.spacedBy(D.CardGap),
                    contentPadding = PaddingValues(4.dp)) {
                    items(rows, key = { it.key.mediaId }) { item ->
                        PosterCard(item, Modifier.then(if (restore == item.key.mediaId)
                            Modifier.focusRequester(returnFocus) else if (item == rows.firstOrNull())
                            Modifier.focusRequester(first) else Modifier)) {
                            selected = item.key.mediaId
                            season = 1
                        }
                    }
                }
                LaunchedEffect(restore, category, demo) {
                    val index = rows.indexOfFirst { it.key.mediaId == restore }
                    if (index >= 0) {
                        grid.scrollToItem(index)
                        repeat(10) {
                            withFrameNanos { }
                            if (runCatching { returnFocus.requestFocus() }.isSuccess) return@LaunchedEffect
                        }
                    } else if (rows.isNotEmpty()) {
                        grid.scrollToItem(0)
                        repeat(10) {
                            withFrameNanos { }
                            if (runCatching { first.requestFocus() }.isSuccess) return@LaunchedEffect
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PosterCard(item: VodItem, modifier: Modifier, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = modifier.fillMaxWidth().testTag("vod_" + item.key.mediaId),
        colors = ButtonDefaults.colors(containerColor = C.Surface, contentColor = C.Text,
            focusedContainerColor = C.Focus, focusedContentColor = C.Text),
        scale = ButtonDefaults.scale(focusedScale = 1.03f),
        contentPadding = PaddingValues(6.dp)) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).background(C.Raised, RoundedCornerShape(4.dp)),
                contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.ui_no_poster), color = C.Secondary, fontSize = 12.sp)
            }
            Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
        }
    }
}

@Composable
private fun VodDetails(item: VodItem, season: Int, onSeason: (Int) -> Unit, back: () -> Unit) {
    val series = item.key.kind == MediaKind.SERIES
    val first = remember { FocusRequester() }
    LaunchedEffect(item.key) { runCatching { first.requestFocus() } }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { TvButton(stringResource(R.string.back), back, Modifier.focusRequester(first)) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.width(110.dp).aspectRatio(2f / 3f).background(C.Raised, RoundedCornerShape(5.dp)),
                    contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.ui_no_poster), color = C.Secondary, fontSize = 12.sp)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(item.title, color = C.Text, fontSize = 25.sp)
                    Text(item.overview.orEmpty(), color = C.Secondary, fontSize = 15.sp)
                    Text(stringResource(R.string.ui_metadata_pending), color = C.Secondary, fontSize = 13.sp)
                    if (!series) TvButton(stringResource(R.string.ui_watch), {}, enabled = false)
                }
            }
        }
        if (series) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    (1..2).forEach { n ->
                        TvButton(stringResource(R.string.ui_season, n), { onSeason(n) }, selected = season == n)
                    }
                }
            }
            items(availableEpisodes(item.key, (1..4).map { n ->
                VodItem(VodKey(item.key.sourceId, MediaKind.EPISODE, "${item.key.mediaId}:$season:$n"),
                    "", parentSeriesId = item.key.mediaId, season = season, episode = n)
            }, season), key = { it.key.mediaId }) { episode ->
                Row(Modifier.fillMaxWidth().background(C.Surface, RoundedCornerShape(5.dp)).padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.width(68.dp).aspectRatio(16f / 9f).background(C.Raised))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.ui_episode, season, episode.episode ?: 0), color = C.Text)
                        Text(stringResource(R.string.ui_demo_banner), color = C.Secondary, fontSize = 12.sp)
                    }
                    TvButton(stringResource(R.string.ui_watch), {}, enabled = false)
                }
            }
        }
    }
}
