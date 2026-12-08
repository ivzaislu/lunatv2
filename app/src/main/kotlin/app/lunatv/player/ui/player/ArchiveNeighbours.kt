package app.lunatv.player.ui.player

import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lunatv.core.*
import app.lunatv.player.data.CatalogReader
import app.lunatv.player.data.XmltvGuideRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** Cache-only lookup around the original programme boundaries. No EPG network refresh. */
@Composable
internal fun rememberArchiveNeighbours(reader: CatalogReader, repository: XmltvGuideRepository?,
                                       ref: PlaylistRef?, programme: GuideProgramme?): ArchiveNeighbours {
    if (repository == null || ref == null || programme == null) return ArchiveNeighbours()
    val revision by repository.cacheRevision.collectAsStateWithLifecycle()
    var result by remember(reader, repository, ref, programme, revision) { mutableStateOf(ArchiveNeighbours()) }
    LaunchedEffect(reader, repository, ref, programme, revision) {
        while (true) {
            result = try {
                val key = programme.channel
                val radius = 6 * 60 * 60 * 1000L
                val before = if (programme.startMs > 0L)
                    repository.cachedSchedules(listOf(key), GuideWindow((programme.startMs - radius).coerceAtLeast(0L),
                        programme.startMs))?.firstOrNull()?.programmes.orEmpty()
                    else emptyList()
                val after = if (programme.endMs < Long.MAX_VALUE)
                    repository.cachedSchedules(listOf(key), GuideWindow(programme.endMs,
                        programme.endMs + minOf(radius, Long.MAX_VALUE - programme.endMs)))?.firstOrNull()?.programmes.orEmpty()
                    else emptyList()
                val nearest = ArchiveNeighbourPolicy.nearest(programme, before, after)
                val candidates = listOfNotNull(nearest.previous, nearest.next)
                val now = System.currentTimeMillis()
                val ids = reader.archiveProgrammeIds(listOf(ref), listOf(GuideSchedule(key, candidates)), now)[key].orEmpty()
                ArchiveNeighbourPolicy.available(nearest, ids, now)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { ArchiveNeighbours() }
            delay(60_000L)
        }
    }
    return result
}
