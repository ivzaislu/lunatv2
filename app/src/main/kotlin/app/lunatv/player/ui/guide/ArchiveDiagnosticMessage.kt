package app.lunatv.player.ui.guide

import androidx.compose.runtime.*
import app.lunatv.core.GuideProgramme
import app.lunatv.core.PlaylistRef
import app.lunatv.player.R
import app.lunatv.player.data.ArchiveDiagnostic
import app.lunatv.player.data.CatalogReader

/** Called only after OK on an unmarked past programme. No network or raw metadata. */
@Composable
internal fun archiveDiagnosticMessage(reader: CatalogReader, ref: PlaylistRef, programme: GuideProgramme,
                                      now: Long, revision: Long): Int {
    var status by remember(reader, ref, programme, revision) { mutableStateOf<ArchiveDiagnostic?>(null) }
    LaunchedEffect(reader, ref, programme, now, revision) {
        status = reader.archiveDiagnostic(ref, programme, now)
    }
    return when (status) {
        null -> R.string.ui_loading
        ArchiveDiagnostic.READY -> R.string.archive_diag_ready
        ArchiveDiagnostic.NO_METADATA -> R.string.archive_diag_no_metadata
        ArchiveDiagnostic.UNKNOWN_DEPTH -> R.string.archive_diag_unknown_depth
        ArchiveDiagnostic.OUTSIDE_WINDOW -> R.string.archive_diag_outside_window
        ArchiveDiagnostic.NOT_FINISHED -> R.string.archive_diag_not_finished
        ArchiveDiagnostic.UNSUPPORTED_MODE -> R.string.archive_diag_unsupported_mode
        ArchiveDiagnostic.INVALID_TEMPLATE -> R.string.archive_diag_invalid_template
        ArchiveDiagnostic.INVALID_TIME -> R.string.archive_diag_invalid_time
        ArchiveDiagnostic.UNSAFE_URL -> R.string.archive_diag_unsafe_url
        ArchiveDiagnostic.SOURCE_CHANGED -> R.string.archive_diag_source_changed
        ArchiveDiagnostic.READ_FAILED -> R.string.archive_diag_read_failed
    }
}
