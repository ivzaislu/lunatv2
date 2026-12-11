package app.lunatv.player.ui.library

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import app.lunatv.player.ui.vod.EpisodeBrowser
import app.lunatv.player.ui.vod.VodEpisodePosition
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.lunatv.core.*
import app.lunatv.player.R
import app.lunatv.player.LunaApplication
import app.lunatv.player.ui.theme.lunaFocusFrame
import app.lunatv.player.data.LibraryEntry
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.components.*
import app.lunatv.player.ui.guide.GuideNowNextBlock
import app.lunatv.player.ui.theme.LunaColors as C
import java.text.DateFormat
import java.util.Date

@Composable
private fun ProgressInfo(progress: WatchProgress) {
    val duration = progress.durationMs?.takeIf { it > 0L } ?: return
    val fraction = (progress.positionMs.toDouble() / duration).toFloat().coerceIn(0f, 1f)
    if (fraction <= 0f && !progress.completed) return
    Text(stringResource(if (progress.completed) R.string.ui_library_watched else R.string.ui_library_progress,
        (fraction * 100).toInt()), color = C.Secondary, fontSize = 12.sp)
    Box(Modifier.fillMaxWidth().height(3.dp).background(C.Raised)) {
        Box(Modifier.fillMaxWidth(if (progress.completed) 1f else fraction).fillMaxHeight().background(C.Accent))
    }
}
@Composable
private fun Facts(meta: VodMetadata?) {
    if (meta == null) return
    val facts = listOfNotNull(meta.year?.toString(),
        meta.runtimeMinutes?.let { stringResource(R.string.ui_runtime, it) },
        meta.rating?.let { stringResource(R.string.ui_rating, it) },
        meta.genres.takeIf { it.isNotEmpty() }?.joinToString(", "))
    if (facts.isNotEmpty()) Text(facts.joinToString(" · "), color = C.Accent, fontSize = 14.sp)
}
@Composable
private fun EpisodeInfo(recent: LibraryEntry?) {
    if (recent == null) return
    val item = recent.item
    val episode = listOfNotNull(item.season?.let { "S$it" }, item.episode?.let { "E$it" }).joinToString(" · ")
    Text(stringResource(R.string.library_last_episode, listOf(episode, item.metadata?.title ?: item.title)
        .filter { it.isNotBlank() }.joinToString(" · ")), color = C.Secondary, fontSize = 13.sp)
    ProgressInfo(recent.progress)
}

@Composable
internal fun FavoriteChannelRow(entry: LibraryEntry, channel: PlaylistListing?, loaded: Boolean,
                                modifier: Modifier, showNumbers: Boolean, showLogos: Boolean,
                                onWatch: () -> Unit, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TvActionSurface(onWatch, modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (showLogos) {
                    if (channel != null) LiveLogo(channel.ref, Modifier.size(60.dp, 44.dp))
                    else Spacer(Modifier.size(60.dp, 44.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(listOfNotNull(channel?.number?.takeIf { showNumbers }, channel?.title ?: entry.item.title).joinToString(" · "),
                        color = C.Text, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (channel != null) GuideNowNextBlock(channel.ref, compact = true, showEmpty = true, warmNative = false)
                    else Text(stringResource(if (loaded) R.string.library_unavailable else R.string.ui_loading),
                        color = C.Secondary, fontSize = 12.sp)
                }
                Text("★", color = C.Accent)
            }
        }
        CompactAction("×", stringResource(R.string.ui_remove_favorite), onRemove)
    }
}

@Composable
internal fun FavoriteArchiveRow(item: ArchiveHistoryItem, progress: WatchProgress, channel: PlaylistListing?,
                                timeState: ArchiveBookmarkTime, unavailable: Boolean, modifier: Modifier,
                                onWatch: () -> Unit, onRemove: () -> Unit) {
    val start = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(item.key.startMs))
    val end = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(item.key.endMs))
    val status = when {
        unavailable -> R.string.library_unavailable
        timeState == ArchiveBookmarkTime.UPCOMING -> R.string.library_archive_upcoming
        timeState == ArchiveBookmarkTime.ON_AIR -> R.string.library_archive_on_air
        else -> R.string.library_archive_check_on_play
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TvActionSurface({ if (timeState == ArchiveBookmarkTime.FINISHED) onWatch() }, modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (channel != null) LiveLogo(channel.ref, Modifier.size(60.dp, 44.dp))
                else Spacer(Modifier.size(60.dp, 44.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(item.title, color = C.Text, fontSize = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${item.channelTitle} · $start – $end", color = C.Secondary, fontSize = 13.sp)
                    Text(stringResource(status), color = C.Accent, fontSize = 13.sp)
                    item.description?.let { Text(it, color = C.Text, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                    ProgressInfo(progress)
                }
                Text(if (timeState == ArchiveBookmarkTime.FINISHED) "▶" else "◷", color = C.Accent)
            }
        }
        CompactAction("×", stringResource(R.string.ui_remove_favorite), onRemove)
    }
}

/** Reuse the normal shared VOD RAM cache by digest before loading a
 * safe public or freshly resolved URL. Never pin a bitmap for a favorite. */
@Composable
private fun FavoriteArtwork(item: LibraryItem, urls: List<String?>, cacheKey: String?,
                            side: Int, modifier: Modifier, contentScale: ContentScale = ContentScale.Fit,
                            showBackdrop: Boolean = true, placeholder: @Composable () -> Unit = {}) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val scope = "vod:${item.key.sourceId}"
    fun cached() = graph.artwork.cachedVodKey(cacheKey) ?: graph.artwork.cachedCandidate(scope, urls, side)
    ArtworkImage(Triple(item.key, cacheKey, urls), modifier, contentScale,
        initial = ::cached, load = { cached() ?: graph.artwork.load(scope, urls, side) },
        showBackdrop = showBackdrop, placeholder = placeholder)
}

@Composable
internal fun FavoriteVodRow(entry: LibraryEntry, recent: LibraryEntry?, modifier: Modifier,
                            onOpen: () -> Unit, onRemove: () -> Unit) {
    val item = entry.item
    val meta = item.metadata
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TvActionSurface(onOpen, modifier.weight(1f)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FavoriteArtwork(item, listOf(meta?.poster), item.posterCacheKey, LibraryMetadataPolicy.POSTER_SIDE,
                    Modifier.width(70.dp).aspectRatio(2f / 3f)) {
                    Text(stringResource(R.string.ui_no_poster), color = C.Secondary, fontSize = 11.sp)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(meta?.title ?: item.title, color = C.Text, fontSize = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Facts(meta)
                    meta?.overview?.let { Text(it, color = C.Text, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                    if (recent != null) EpisodeInfo(recent) else ProgressInfo(entry.progress)
                }
                Text("›", color = C.Accent)
            }
        }
        CompactAction("×", stringResource(R.string.ui_remove_favorite), onRemove)
    }
}

@Composable
internal fun FavoriteVodDetails(entry: LibraryEntry, fresh: VodItem?, loading: Boolean,
                                recent: LibraryEntry?, seriesRoute: LibrarySeriesRoute?, seriesOpening: Boolean,
                                position: VodEpisodePosition?, onPosition: (VodEpisodePosition) -> Unit,
                                onEpisodePlay: (VodKey) -> Unit, onWatch: () -> Unit, onRefresh: () -> Unit,
                                onRemove: () -> Unit, error: Boolean, onDismissError: () -> Unit) {
    val item = entry.item
    val meta = LibraryMetadataPolicy.merge(fresh?.enrichment, LibraryMetadataPolicy.merge(fresh?.providerMetadata, item.metadata))
    val context = LocalContext.current
    val first = remember(item.key) { FocusRequester() }
    val seasonFocus = remember(item.key) { FocusRequester() }
    val expanded = seriesRoute != null || seriesOpening
    var seasonsReady by remember(item.key, seriesRoute) { mutableStateOf(false) }
    var trailerFailed by remember(item.key) { mutableStateOf(false) }
    val trailer = meta?.trailerYoutubeId
    // The backdrop is a stationary, non-focusable layer of the detail container.
    // Only the foreground scrolls; no second image strip or extra bitmap cache.
    Box(Modifier.fillMaxSize().clipToBounds().background(C.Background)) {
        if (meta?.backdrop != null || fresh?.backdrop != null || item.backdropCacheKey != null) {
            FavoriteArtwork(item, listOf(fresh?.backdrop, meta?.backdrop),
                fresh?.let { LibraryMetadataPolicy.artworkKey(item.key, it.backdrop, LibraryMetadataPolicy.BACKDROP_SIDE) }
                    ?: item.backdropCacheKey, LibraryMetadataPolicy.BACKDROP_SIDE,
                Modifier.matchParentSize(), ContentScale.Crop, showBackdrop = false)
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                0f to C.Background.copy(alpha = .94f),
                .45f to C.Background.copy(alpha = .86f),
                .72f to C.Background.copy(alpha = .66f),
                1f to C.Background.copy(alpha = .40f))))
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                FavoriteArtwork(item, listOf(fresh?.poster, meta?.poster),
                    fresh?.let { LibraryMetadataPolicy.artworkKey(item.key, it.poster, LibraryMetadataPolicy.POSTER_SIDE) }
                        ?: item.posterCacheKey, LibraryMetadataPolicy.POSTER_SIDE,
                    Modifier.width(145.dp).aspectRatio(2f / 3f)) {
                    Text(stringResource(R.string.ui_no_poster), color = C.Secondary)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(meta?.title ?: item.title, color = C.Text, fontSize = 25.sp)
                    meta?.originalTitle?.takeIf { it != (meta.title ?: item.title) }?.let {
                        Text(it, color = C.Secondary, fontSize = 15.sp)
                    }
                    Facts(meta)
                    meta?.directors?.takeIf { it.isNotEmpty() }?.let {
                        Text(stringResource(R.string.vod_preview_director, it.joinToString(", ")),
                            modifier = Modifier.fillMaxWidth().lunaFocusFrame().focusable(), color = C.Secondary)
                    }
                    // Full description remains accessible with the remote even when it
                    // exceeds the viewport. All text starts beside the poster.
                    val overview = meta?.overview ?: stringResource(R.string.ui_no_description)
                    overview.chunked(600).forEach { paragraph ->
                        Text(paragraph, modifier = Modifier.fillMaxWidth().lunaFocusFrame().focusable(),
                            color = C.Text, fontSize = 16.sp)
                    }
                    meta?.cast?.takeIf { it.isNotEmpty() }?.let {
                        Text(stringResource(R.string.ui_cast) + ": " + it.joinToString(", "),
                            modifier = Modifier.fillMaxWidth().lunaFocusFrame().focusable(), color = C.Secondary)
                    }
                    meta?.externalIds?.let { ids ->
                        Text(listOfNotNull(ids.tmdbId?.let { "TMDB $it" }, ids.imdbId?.let { "IMDb $it" }).joinToString(" · "),
                            color = C.Secondary, fontSize = 13.sp)
                    }
                    if (recent != null) EpisodeInfo(recent) else ProgressInfo(entry.progress)
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TvButton(stringResource(if (entry.progress.resumeMs > 0L) R.string.library_resume else R.string.ui_watch),
                            onWatch, Modifier.focusRequester(first).returnFocus().focusProperties {
                                if (seasonsReady) down = seasonFocus
                            }, selected = expanded)
                        if (trailer != null) TvButton(stringResource(R.string.vod_trailer), {
                            trailerFailed = !runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$trailer")))
                            }.isSuccess
                        })
                        TvButton(stringResource(R.string.library_refresh_details), onRefresh, enabled = !loading)
                        TvButton(stringResource(R.string.ui_remove_favorite), onRemove)
                    }
                    if (loading) Text(stringResource(R.string.ui_loading), color = C.Secondary)
                    if (error || trailerFailed) {
                        Text(stringResource(R.string.ui_load_failed), color = C.Secondary)
                        TvButton(stringResource(R.string.ui_clear), { trailerFailed = false; onDismissError() })
                    }
                }
            }
            if (seriesOpening && seriesRoute == null)
                Text(stringResource(R.string.ui_loading), color = C.Secondary)
            if (seriesRoute != null) {
                // Same foreground scroll and same stationary background. No new
                // detail page, provider-wide load or duplicate series artwork.
                val parent = remember(seriesRoute, item) {
                    VodItem(seriesRoute.key, item.lookupTitle ?: item.title,
                        providerMetadata = item.metadata ?: VodMetadata(), categoryId = item.lookupCategoryId)
                }
                Box(Modifier.fillMaxWidth().background(C.Background.copy(alpha = .80f)).padding(8.dp)) {
                    EpisodeBrowser(seriesRoute.repository, seriesRoute.key, onEpisodePlay,
                        first, seasonFocus, directPlay = true, favoriteEmbedded = true,
                        position = position, onPosition = onPosition, seriesItem = parent) { seasonsReady = it }
                }
            }
        }
    }
    LaunchedEffect(item.key, expanded) {
        if (expanded) return@LaunchedEffect
        repeat(10) {
            withFrameNanos {}
            if (runCatching { val result: Any? = first.requestFocus(); result != false }.getOrDefault(false))
                return@LaunchedEffect
        }
    }
}
