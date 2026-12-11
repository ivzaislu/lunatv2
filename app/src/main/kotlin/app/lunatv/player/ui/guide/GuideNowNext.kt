package app.lunatv.player.ui.guide

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.lunatv.core.GuidePreferences
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.lunatv.core.PlaylistRef
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.data.EpgNowNext
import app.lunatv.player.ui.theme.LunaColors as C
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
internal fun GuideNowNextBlock(ref: PlaylistRef, compact: Boolean = false, showEmpty: Boolean = false,
                               largeText: Boolean = false, warmNative: Boolean = true) {
    val graph = (LocalContext.current.applicationContext as LunaApplication).graph
    val prefs by graph.settings.guide.collectAsStateWithLifecycle(initialValue = GuidePreferences())
    if (!prefs.showNowNext) return
    val service = graph.epg
    val mappingFlow = remember(graph, ref.stableId) { graph.settings.guideMappings.map { it[ref.stableId] }.distinctUntilChanged() }
    val mapping by mappingFlow.collectAsStateWithLifecycle(initialValue = null)
    val feeds by graph.settings.activeGuideFeeds.collectAsStateWithLifecycle(initialValue = emptyList())
    val publication by graph.epgCache.revision.collectAsStateWithLifecycle()
    // A changed channel must immediately clear metadata from the previous stream.
    var value by remember(service, ref.sourceId, ref.generation, ref.stableId, ref.ordinal, mapping, feeds, publication) {
        mutableStateOf<EpgNowNext?>(null)
    }
    var loaded by remember(service, ref.sourceId, ref.generation, ref.stableId, ref.ordinal, mapping, feeds, publication) { mutableStateOf(false) }
    var failed by remember(service, ref.sourceId, ref.generation, ref.stableId, ref.ordinal, mapping, feeds, publication) { mutableStateOf(false) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(service, lifecycle, ref.sourceId, ref.generation, ref.stableId, ref.ordinal, mapping, feeds, publication) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = System.currentTimeMillis()
                try {
                    value = service.nowNext(ref, now)
                    if (warmNative && (value?.current == null || value?.next == null) && graph.catalogReader.mayHaveNativeGuide(ref)) {
                        // Debounce zapping: the previous channel's effect is cancelled.
                        delay(250)
                        value = service.nowNext(ref, now, warmNative = true) ?: value
                    }
                    failed = false
                    loaded = true
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { failed = true; loaded = true }
                delay(15_000)
            }
        }
    }
    val data = value
    if (data == null) {
        if (showEmpty && loaded) Text(stringResource(if (failed) R.string.ui_load_failed else R.string.guide_now_next_empty), color = C.Secondary, fontSize = 12.sp)
        return
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        data.current?.let {
            Text(stringResource(R.string.guide_current, it.title), color = C.Accent,
                fontSize = if (largeText) 16.sp else if (compact) 12.sp else 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (prefs.showProgress && now >= it.startMs && now < it.endMs) {
                val fraction = ((now - it.startMs).toDouble() / (it.endMs - it.startMs)).toFloat().coerceIn(0f, 1f)
                Box(Modifier.fillMaxWidth().height(3.dp).background(C.Raised)) {
                    Box(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(C.Accent))
                }
            }
        }
        data.next?.let {
            Text(stringResource(R.string.guide_next, it.title), color = C.Secondary,
                fontSize = if (largeText) 16.sp else 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
