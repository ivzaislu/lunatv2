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
import app.lunatv.player.ui.components.CatalogSearch
import app.lunatv.player.ui.components.LocalOpenMainMenu
import app.lunatv.player.ui.components.SidePanel
import androidx.compose.foundation.lazy.rememberLazyListState
import app.lunatv.player.ui.components.openMenuOnLeft
import androidx.compose.foundation.border
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.graphics.Color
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
    val openMenu = LocalOpenMainMenu.current
    var categoriesOpen by remember(repository, kind) { mutableStateOf(false) }
    var category by remember(repository, kind) { mutableStateOf<String?>(null) }
    var query by remember(repository, kind) { mutableStateOf(VodQuery()) }
    var searching by remember(repository, kind) { mutableStateOf(false) }
    var yearPicker by remember(repository, kind) { mutableStateOf(false) }
    var cursors by remember(repository, kind, category, query) { mutableStateOf(listOf<PageCursor?>(null)) }
    var revision by remember(repository, kind) { mutableIntStateOf(0) }
    var selected by remember(repository, kind) { mutableStateOf<VodKey?>(null) }
    var restore by remember(repository, kind) { mutableStateOf<VodKey?>(null) }
    val categoryLoad = loadVod(repository, kind, revision) { repository.categories(kind) }
    val cursor = cursors.last()
    val pageLoad = loadVod(repository, kind, category, query, cursor, revision) {
        VodPagePolicy.catalog(repository.sourceId, kind, repository.queryPage(kind, category, query, cursor))
    }

    fun back() {
        if (categoriesOpen) categoriesOpen = false
        else if (selected != null) { restore = selected; selected = null }
        else if (searching) searching = false
        else if (yearPicker) yearPicker = false
        else if (cursors.size > 1) { cursors = cursors.dropLast(1); restore = null }
        else if (query != VodQuery()) { query = VodQuery(); restore = null }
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
        val page = when (pageLoad) {
            is VodLoad.Ready -> pageLoad.data
            else -> null
        }
        val next = page?.next?.takeUnless { n -> cursors.any { it?.opaque == n.opaque } }
        if (searching) {
            CatalogSearch(query.text, onApply = { query = query.copy(text = it); restore = null; searching = false },
                onCancel = { searching = false })
        } else if (yearPicker) {
            YearFilter(query.year, onApply = { query = query.copy(year = it); restore = null; yearPicker = false },
                onCancel = { yearPicker = false })
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                item {
                    val label = when (categoryLoad) {
                        is VodLoad.Ready -> categoryLoad.data.firstOrNull { it.id == category }?.title
                        else -> null
                    } ?: stringResource(R.string.ui_all)
                    TvButton(stringResource(R.string.ui_categories) + " · " + label.take(32),
                        { categoriesOpen = true }, Modifier.openMenuOnLeft { categoriesOpen = true })
                }
                item { TvButton("‹", { cursors = cursors.dropLast(1); restore = null }, enabled = cursors.size > 1) }
                item { Text(stringResource(R.string.ui_page_number, cursors.size), color = C.Secondary, fontSize = 12.sp) }
                item { TvButton("›", { if (next != null) { cursors = cursors + next; restore = null } }, enabled = next != null) }
                page?.total?.let { total -> item { Text(stringResource(R.string.ui_catalog_total, total), color = C.Secondary, fontSize = 12.sp) } }
                if (repository.supportsSearch) item {
                    TvButton(stringResource(R.string.ui_search), { searching = true }, selected = query.text.isNotEmpty())
                }
                if (repository.supportedOrders.size > 1) item {
                    val orders = VodOrder.entries.filter { it in repository.supportedOrders }
                    TvButton(stringResource(when (query.order) {
                        VodOrder.SOURCE -> R.string.ui_order_source
                        VodOrder.TITLE_ASC -> R.string.ui_order_asc
                        VodOrder.TITLE_DESC -> R.string.ui_order_desc
                        VodOrder.YEAR_DESC -> R.string.ui_order_year
                        VodOrder.RATING_DESC -> R.string.ui_order_rating
                    }), { query = query.copy(order = orders[(orders.indexOf(query.order) + 1) % orders.size]); restore = null })
                }
                if (repository.supportsYearFilter) item {
                    TvButton(query.year?.toString() ?: stringResource(R.string.ui_year), { yearPicker = true },
                        selected = query.year != null)
                }
                if (query != VodQuery()) item {
                    TvButton(stringResource(R.string.ui_clear), { query = VodQuery(); restore = null })
                }
            }
            if (query.text.isNotEmpty()) Text(query.text, color = C.Accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!searching && !yearPicker) Box(Modifier.weight(1f).fillMaxWidth()) {
            when (val load = pageLoad) {
                VodLoad.Loading -> Text(stringResource(R.string.ui_loading), color = C.Secondary)
                VodLoad.Failed -> RetryVod { revision++ }
                is VodLoad.Ready -> {
                    if (load.data.items.isEmpty()) Text(stringResource(R.string.ui_vod_empty), color = C.Secondary)
                    else VodGrid(load.data.items, restore, onSelect = { selected = it }, onCategories = { categoriesOpen = true })
                }
            }
        }
    }
    if (categoriesOpen) {
        var nextMenu by remember { mutableStateOf(false) }
        SidePanel(right = false, width = 236.dp, dismissOnRightKey = true, onClosed = {
            categoriesOpen = false
            if (nextMenu) openMenu?.invoke()
        }) { close ->
            val rows = when (categoryLoad) {
                is VodLoad.Ready -> categoryLoad.data.distinctBy { it.id }
                else -> emptyList()
            }
            val focus = remember { FocusRequester() }
            val list = rememberLazyListState()
            val active = rows.indexOfFirst { it.id == category } + 1
            fun main() { if (openMenu != null) { nextMenu = true; close() } }
            Text(stringResource(R.string.ui_categories), color = C.Text, fontSize = 21.sp)
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list,
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                item {
                    TvButton(stringResource(R.string.ui_all), {
                        if (category != null) { category = null; restore = null }; close()
                    }, Modifier.fillMaxWidth().then(if (active == 0) Modifier.focusRequester(focus) else Modifier)
                        .openMenuOnLeft(::main), selected = category == null)
                }
                items(rows, key = { it.id }) { row ->
                    TvButton(row.title.take(100), {
                        if (category != row.id) { category = row.id; restore = null }; close()
                    }, Modifier.fillMaxWidth().then(if (row.id == category) Modifier.focusRequester(focus) else Modifier)
                        .openMenuOnLeft(::main), selected = category == row.id)
                }
                if (categoryLoad == VodLoad.Loading) item { Text(stringResource(R.string.ui_loading), color = C.Secondary) }
                if (categoryLoad == VodLoad.Failed) item { TvButton(stringResource(R.string.catalog_reload), { revision++ }) }
                item { TvButton(stringResource(R.string.back), close, Modifier.fillMaxWidth().openMenuOnLeft(::main)) }
            }
            LaunchedEffect(active) {
                list.scrollToItem(active)
                repeat(10) { withFrameNanos {}; if (runCatching { focus.requestFocus() }.isSuccess) return@LaunchedEffect }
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
private fun VodGrid(rows: List<VodItem>, restore: VodKey?, onSelect: (VodKey) -> Unit, onCategories: () -> Unit) {
    val grid = rememberLazyGridState()
    val focus = remember { FocusRequester() }
    val target = rows.firstOrNull { it.key == restore }?.key ?: rows.first().key
    LazyVerticalGrid(columns = GridCells.Adaptive(D.PosterWidth), modifier = Modifier.fillMaxSize(),
        state = grid, horizontalArrangement = Arrangement.spacedBy(D.CardGap),
        verticalArrangement = Arrangement.spacedBy(D.CardGap), contentPadding = PaddingValues(4.dp)) {
        items(rows, key = { it.key.mediaId }) { item ->
            PosterCard(item, (if (item.key == target) Modifier.focusRequester(focus) else Modifier)
                .onPreviewKeyEvent { event ->
                    val leftEdge = event.key == Key.DirectionLeft &&
                        grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == item.key.mediaId }?.column == 0
                    if (leftEdge && event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) onCategories()
                    leftEdge
                }) { onSelect(item.key) }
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
    var focused by remember { mutableStateOf(false) }
    Button(onClick = onClick, modifier = modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused }
        .border(2.dp, if (focused) C.Accent else Color.Transparent, D.PosterShape).testTag("vod_" + item.key.mediaId),
        shape = ButtonDefaults.shape(shape = D.PosterShape),
        colors = ButtonDefaults.colors(containerColor = C.Surface, contentColor = C.Text,
            focusedContainerColor = C.Focus, focusedContentColor = C.Text),
        scale = ButtonDefaults.scale(focusedScale = 1f), contentPadding = PaddingValues(5.dp)) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            VodPoster(item, Modifier.fillMaxWidth().aspectRatio(2f / 3f))
            Text(item.title, modifier = Modifier.height(34.dp), maxLines = 2,
                overflow = TextOverflow.Ellipsis, fontSize = 13.sp, lineHeight = 17.sp)
            val facts = listOfNotNull(item.year?.toString(),
                item.rating?.takeIf { it.isFinite() && it in 0.0..10.0 }?.let {
                    "★ " + java.text.NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(it)
                })
            Text(facts.joinToString(" · "), color = C.Secondary, fontSize = 11.sp, maxLines = 1)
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

@Composable
private fun YearFilter(initial: Int?, onApply: (Int?) -> Unit, onCancel: () -> Unit) {
    var draft by remember(initial) { mutableIntStateOf(initial ?: java.util.Calendar.getInstance().get(java.util.Calendar.YEAR).coerceIn(1800, 2200)) }
    BackHandler { onCancel() }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.ui_year), color = C.Text)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TvButton("−", { draft-- }, enabled = draft > 1800)
            Text(draft.toString(), color = C.Text)
            TvButton("+", { draft++ }, enabled = draft < 2200)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TvButton(stringResource(R.string.ui_apply), { onApply(draft) })
            TvButton(stringResource(R.string.ui_all), { onApply(null) })
            TvButton(stringResource(R.string.back), onCancel)
        }
    }
}
