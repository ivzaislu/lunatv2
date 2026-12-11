package app.lunatv.player.ui.guide

import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lunatv.core.ArchiveHistoryItem
import app.lunatv.core.GuideChannelKey
import app.lunatv.core.GuideProgramme
import app.lunatv.core.PlaylistListing
import app.lunatv.player.R
import app.lunatv.player.data.ArchiveDiagnostic
import app.lunatv.player.data.CatalogReader
import app.lunatv.player.data.LibraryRepository
import app.lunatv.player.ui.components.ContextAction
import app.lunatv.player.ui.library.LibraryViewModel

/** Resolve just the explicitly selected programme. No extra EPG scan or
 * playback URL lookup during ordinary browsing. A saved bookmark can still
 * be removed after its provider archive window expires. */
@Composable
internal fun rememberArchiveBookmarkAction(reader: CatalogReader, library: LibraryRepository,
                                            row: PlaylistListing?, programme: GuideProgramme?,
                                            vm: LibraryViewModel): ContextAction? {
    val item = remember(row, programme) {
        if (row == null || programme == null || programme.channel != GuideChannelKey.live(row)) null
        else runCatching { ArchiveHistoryItem.from(programme, row.title) }.getOrNull()
    } ?: return null
    if (row == null || programme == null) return null
    val favoriteFlow = remember(library, item.key) { library.archiveFavorite(item.key) }
    val favorite by favoriteFlow.collectAsStateWithLifecycle(initialValue = null)
    var ready by remember(row.ref, programme) { mutableStateOf(false) }
    LaunchedEffect(reader, row.ref, programme) {
        val now = System.currentTimeMillis()
        if (programme.endMs <= now)
            ready = reader.archiveDiagnostic(row.ref, programme, now) == ArchiveDiagnostic.READY
    }
    val saved = favorite ?: return null
    if (!saved && !ready) return null
    val label = stringResource(R.string.library_archive) + ": " +
        stringResource(if (saved) R.string.ui_remove_favorite else R.string.ui_add_favorite) +
        " — " + item.title.take(120)
    return ContextAction(label, { vm.toggleArchiveFavorite(item) })
}
