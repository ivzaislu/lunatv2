package app.lunatv.player.ui.vod

import android.content.pm.ApplicationInfo
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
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
import app.lunatv.player.ui.components.RemoteArtwork
import androidx.compose.ui.layout.ContentScale
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaDimensions as D

@Composable
internal fun VodScreen(section: Section, onManage: () -> Unit) {
    val context = LocalContext.current
    val debug = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    var demo by rememberSaveable(section) { mutableStateOf(false) }
    val kind = if (section == Section.SERIES) MediaKind.SERIES else MediaKind.MOVIE
    if (debug && demo) {
        val repository = remember(context) { DemoVodRepository(context) }
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.ui_demo_banner), color = C.Accent, fontSize = 13.sp)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                VodCatalog(repository, kind, onExit = { demo = false })
            }
        }
    } else {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.ui_vod_pending), color = C.Secondary, fontSize = 16.sp)
            TvButton(stringResource(R.string.playlists), onManage)
            if (debug) TvButton(stringResource(R.string.ui_demo_open), { demo = true })
        }
    }
}

/** Source-independent browser. The repository, not Compose, owns catalog content. */
@Composable
internal fun VodCatalog(repository: VodCatalogRepository, kind: MediaKind, onExit: () -> Unit,
                        onPlay: ((VodKey) -> Unit)? = null) {
    var category by remember(repository, kind) { mutableStateOf<String?>(null) }
    var cursors by remember(repository, kind, category) { mutableStateOf(listOf<PageCursor?>(null)) }
    var revision by remember(repository, kind) { mutableIntStateOf(0) }
    var selected by remember(repository, kind) { mutableStateOf<VodKey?>(null) }
    var restore by remember(repository, kind) { mutableStateOf<VodKey?>(null) }
    val categoryLoad = loadVod(repository, kind, revision) { repository.categories(kind) }
    val cursor = cursors.last()
    val pageLoad = loadVod(repository, kind, category, cursor, revision) {
        VodPagePolicy.catalog(repository.sourceId, kind, repository.page(kind, category, cursor))
    }

    fun back() {
        if (selected != null) { restore = selected; selected = null }
        else if (cursors.size > 1) { cursors = cursors.dropLast(1); restore = null }
        else if (category != null) { category = null; restore = null }
        else onExit()
    }
    BackHandler { back() }
    val key = selected
    if (key != null) {
        VodDetails(repository, key, onPlay, back = ::back)
        return
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.PanelGap)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            TvButton(stringResource(R.string.back), ::back)
            val page = when (pageLoad) {
                is VodLoad.Ready -> pageLoad.data
                else -> null
            }
            val next = page?.next?.takeUnless { n -> cursors.any { it?.opaque == n.opaque } }
            TvButton("‹", { cursors = cursors.dropLast(1); restore = null }, enabled = cursors.size > 1)
            Text(stringResource(R.string.ui_page_number, cursors.size), color = C.Secondary, fontSize = 13.sp)
            TvButton("›", { if (next != null) { cursors = cursors + next; restore = null } }, enabled = next != null)
            page?.total?.let { Text(stringResource(R.string.ui_catalog_total, it), color = C.Secondary, fontSize = 13.sp) }
        }
        Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(D.PanelGap)) {
            LazyColumn(Modifier.width(D.GroupWidth).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Text(stringResource(R.string.ui_groups), color = C.Secondary, fontSize = 12.sp) }
                item {
                    TvButton(stringResource(R.string.ui_all), { category = null; restore = null },
                        Modifier.fillMaxWidth(), selected = category == null)
                }
                when (val load = categoryLoad) {
                    VodLoad.Loading -> item { Text(stringResource(R.string.ui_loading), color = C.Secondary) }
                    VodLoad.Failed -> item { TvButton(stringResource(R.string.catalog_reload), { revision++ }) }
                    is VodLoad.Ready -> items(load.data.distinctBy { it.id }, key = { it.id }) { row ->
                        TvButton(row.title.take(100), { category = row.id; restore = null },
                            Modifier.fillMaxWidth(), selected = category == row.id)
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                when (val load = pageLoad) {
                    VodLoad.Loading -> Text(stringResource(R.string.ui_loading), color = C.Secondary)
                    VodLoad.Failed -> RetryVod { revision++ }
                    is VodLoad.Ready -> {
                        if (load.data.items.isEmpty()) Text(stringResource(R.string.ui_vod_empty), color = C.Secondary)
                        else VodGrid(load.data.items, restore, onSelect = { selected = it })
                    }
                }
            }
        }
    }
}

@Composable
private fun RetryVod(retry: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.ui_load_failed), color = C.Secondary)
        TvButton(stringResource(R.string.catalog_reload), retry)
    }
}

@Composable
private fun VodGrid(rows: List<VodItem>, restore: VodKey?, onSelect: (VodKey) -> Unit) {
    val grid = rememberLazyGridState()
    val focus = remember { FocusRequester() }
    val target = rows.firstOrNull { it.key == restore }?.key ?: rows.first().key
    LazyVerticalGrid(columns = GridCells.Adaptive(D.PosterWidth), modifier = Modifier.fillMaxSize(),
        state = grid, horizontalArrangement = Arrangement.spacedBy(D.CardGap),
        verticalArrangement = Arrangement.spacedBy(D.CardGap), contentPadding = PaddingValues(4.dp)) {
        items(rows, key = { it.key.mediaId }) { item ->
            PosterCard(item, if (item.key == target) Modifier.focusRequester(focus) else Modifier) { onSelect(item.key) }
        }
    }
    LaunchedEffect(target) {
        grid.scrollToItem(rows.indexOfFirst { it.key == target })
        repeat(10) {
            withFrameNanos { }
            if (runCatching { focus.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }
}

@Composable
private fun PosterCard(item: VodItem, modifier: Modifier, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = modifier.fillMaxWidth().testTag("vod_" + item.key.mediaId),
        colors = ButtonDefaults.colors(containerColor = C.Surface, contentColor = C.Text,
            focusedContainerColor = C.Focus, focusedContentColor = C.Text),
        scale = ButtonDefaults.scale(focusedScale = 1.03f), contentPadding = PaddingValues(6.dp)) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            VodPoster(item, Modifier.fillMaxWidth().aspectRatio(2f / 3f))
            Text(item.title, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
            item.year?.let { Text(it.toString(), color = C.Secondary, fontSize = 12.sp) }
        }
    }
}

@Composable
private fun VodPoster(item: VodItem, modifier: Modifier) {
    RemoteArtwork("vod:${item.key.sourceId}", listOf(item.enrichment?.poster, item.providerMetadata.poster),
        384, modifier, ContentScale.Crop) {
        Text(stringResource(R.string.ui_no_poster), color = C.Secondary, fontSize = 12.sp)
    }
}

@Composable
private fun VodDetails(repository: VodCatalogRepository, key: VodKey, onPlay: ((VodKey) -> Unit)?, back: () -> Unit) {
    var revision by remember(repository, key) { mutableIntStateOf(0) }
    val load = loadVod(repository, key, revision) { VodPagePolicy.details(key, repository.details(key)) }
    val first = remember { FocusRequester() }
    LaunchedEffect(key) {
        repeat(10) {
            withFrameNanos { }
            if (runCatching { first.requestFocus() }.isSuccess) return@LaunchedEffect
        }
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TvButton(stringResource(R.string.back), back, Modifier.focusRequester(first))
        when (load) {
            VodLoad.Loading -> Text(stringResource(R.string.ui_loading), color = C.Secondary)
            VodLoad.Failed -> RetryVod { revision++ }
            is VodLoad.Ready -> {
                val item = load.data
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (item.backdrop != null) item {
                        RemoteArtwork("vod:${item.key.sourceId}", listOf(item.enrichment?.backdrop, item.providerMetadata.backdrop),
                            768, Modifier.fillMaxWidth().height(100.dp), ContentScale.Crop)
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            VodPoster(item, Modifier.width(110.dp).aspectRatio(2f / 3f))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(item.title, color = C.Text, fontSize = 25.sp)
                                val facts = listOfNotNull(item.year?.toString(),
                                    (item.enrichment?.runtimeMinutes ?: item.providerMetadata.runtimeMinutes)?.let {
                                        stringResource(R.string.ui_runtime, it)
                                    },
                                    item.rating?.takeIf { it.isFinite() && it in 0.0..10.0 }?.let {
                                        stringResource(R.string.ui_rating, it)
                                    })
                                if (facts.isNotEmpty()) Text(facts.joinToString(" · "), color = C.Accent)
                                val genres = item.enrichment?.genres?.takeIf { it.isNotEmpty() } ?: item.providerMetadata.genres
                                if (genres.isNotEmpty()) Text(genres.joinToString(" · "), color = C.Secondary)
                                Text(item.overview ?: stringResource(R.string.ui_no_description), color = C.Secondary, fontSize = 15.sp)
                                if (key.kind == MediaKind.MOVIE)
                                    TvButton(stringResource(R.string.ui_watch), { onPlay?.invoke(key) }, enabled = onPlay != null)
                            }
                        }
                    }
                    if (key.kind == MediaKind.SERIES) item { EpisodeBrowser(repository, key, onPlay) }
                }
            }
        }
    }
}

@Composable
private fun EpisodeBrowser(repository: VodCatalogRepository, series: VodKey, onPlay: ((VodKey) -> Unit)?) {
    var revision by remember(repository, series) { mutableIntStateOf(0) }
    val load = loadVod(repository, series, revision) { repository.seasons(series) }
    when (load) {
        VodLoad.Loading -> Text(stringResource(R.string.ui_loading), color = C.Secondary)
        VodLoad.Failed -> RetryVod { revision++ }
        is VodLoad.Ready -> {
            val seasons = load.data.distinctBy { it.number }.sortedBy { it.number }
            if (seasons.isEmpty()) { Text(stringResource(R.string.ui_vod_empty), color = C.Secondary); return }
            var number by remember(repository, series, seasons) { mutableIntStateOf(seasons.first().number) }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(seasons, key = { it.number }) { season ->
                        TvButton(season.title ?: stringResource(R.string.ui_season, season.number),
                            { number = season.number }, selected = number == season.number)
                    }
                }
                key(number) { EpisodePage(repository, series, number, onPlay) }
            }
        }
    }
}

@Composable
private fun EpisodePage(repository: VodCatalogRepository, series: VodKey, season: Int, onPlay: ((VodKey) -> Unit)?) {
    var cursors by remember(repository, series, season) { mutableStateOf(listOf<PageCursor?>(null)) }
    var revision by remember(repository, series, season) { mutableIntStateOf(0) }
    val cursor = cursors.last()
    val load = loadVod(repository, series, season, cursor, revision) {
        VodPagePolicy.episodes(series, season, repository.episodes(series, season, cursor))
    }
    when (load) {
        VodLoad.Loading -> Text(stringResource(R.string.ui_loading), color = C.Secondary)
        VodLoad.Failed -> RetryVod { revision++ }
        is VodLoad.Ready -> {
            val next = load.data.next?.takeUnless { n -> cursors.any { it?.opaque == n.opaque } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                TvButton("‹", { cursors = cursors.dropLast(1) }, enabled = cursors.size > 1)
                Text(stringResource(R.string.ui_page_number, cursors.size), color = C.Secondary, fontSize = 13.sp)
                TvButton("›", { if (next != null) cursors = cursors + next }, enabled = next != null)
            }
            if (load.data.items.isEmpty()) Text(stringResource(R.string.ui_vod_empty), color = C.Secondary)
            load.data.items.forEach { episode ->
                Row(Modifier.fillMaxWidth().background(C.Surface, RoundedCornerShape(5.dp)).padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    RemoteArtwork("vod:${episode.key.sourceId}", listOf(episode.enrichment?.backdrop, episode.providerMetadata.backdrop,
                        episode.enrichment?.poster, episode.providerMetadata.poster), 256,
                        Modifier.width(68.dp).aspectRatio(16f / 9f), ContentScale.Crop)
                    Column(Modifier.weight(1f)) {
                        Text(episode.title, color = C.Text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        episode.overview?.let { Text(it, color = C.Secondary, fontSize = 12.sp, maxLines = 2) }
                    }
                    TvButton(stringResource(R.string.ui_watch), { onPlay?.invoke(episode.key) }, enabled = onPlay != null)
                }
            }
        }
    }
}
