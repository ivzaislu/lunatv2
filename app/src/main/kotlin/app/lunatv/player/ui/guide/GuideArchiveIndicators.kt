package app.lunatv.player.ui.guide

import androidx.compose.runtime.*
import app.lunatv.core.GuideChannelKey
import app.lunatv.core.GuideSchedule
import app.lunatv.core.PlaylistRef
import app.lunatv.player.data.CatalogReader
import kotlinx.coroutines.CancellationException

/** Asynchronous cache-only capability lookup; never exposes URLs to composables. */
@Composable
internal fun rememberArchiveIndicators(reader: CatalogReader, refs: List<PlaylistRef>,
                                       schedules: List<GuideSchedule>, now: Long, revision: Long): Map<GuideChannelKey, Set<String>> {
    var indicators by remember(reader, refs, schedules, revision) {
        mutableStateOf<Map<GuideChannelKey, Set<String>>>(emptyMap())
    }
    LaunchedEffect(reader, refs, schedules, now, revision) {
        indicators = try { reader.archiveProgrammeIds(refs, schedules, now) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { emptyMap() }
    }
    return indicators
}
