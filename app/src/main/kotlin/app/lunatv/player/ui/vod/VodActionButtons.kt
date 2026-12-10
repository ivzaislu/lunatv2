package app.lunatv.player.ui.vod

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Text
import app.lunatv.core.*
import app.lunatv.player.LunaApplication
import app.lunatv.player.R
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.theme.LunaColors as C
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun VodActionButtons(item: VodItem, first: FocusRequester, enabled: Boolean,
                             onWatch: ((VodKey) -> Unit)?, favoritesEnabled: Boolean,
                             modifier: Modifier = Modifier, downFocus: FocusRequester? = null) {
    val context = LocalContext.current
    val graph = (context.applicationContext as LunaApplication).graph
    val entries by graph.library.entries.collectAsStateWithLifecycle(initialValue = emptyList())
    val key = LibraryKey.vod(item.key)
    val favorite = entries.any { it.item.key == key && it.favoriteAt != null }
    val trailer = (item.enrichment?.trailerYoutubeId ?: item.providerMetadata.trailerYoutubeId)
        ?.takeIf { TmdbMetadataRepository.isYoutubeTrailerId(it) }
    val scope = rememberCoroutineScope()
    var busy by remember(item.key) { mutableStateOf(false) }
    var error by remember(item.key) { mutableStateOf(false) }
    val canWatch = onWatch != null
    val canTrailer = trailer != null
    val firstTrailer = !canWatch && canTrailer
    val firstFavorite = !canWatch && !canTrailer && favoritesEnabled
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvButton(stringResource(R.string.ui_watch), { onWatch?.invoke(item.key) },
                Modifier.then(if (canWatch) Modifier.focusRequester(first) else Modifier)
                    .focusProperties { canFocus = enabled && canWatch; down = downFocus ?: FocusRequester.Default },
                enabled = enabled && canWatch)
            TvButton(stringResource(R.string.vod_trailer), {
                if (trailer != null) error = !runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$trailer")))
                }.isSuccess
            }, Modifier.then(if (firstTrailer) Modifier.focusRequester(first) else Modifier)
                .focusProperties { canFocus = enabled && canTrailer; down = downFocus ?: FocusRequester.Default }, enabled = enabled && canTrailer)
            TvButton(stringResource(R.string.nav_favorites), {
                if (!busy) {
                    busy = true
                    error = false
                    scope.launch {
                        try { graph.library.toggle(LibraryItem(key, if (item.providerRoute != null) item.providerTitle else item.title)) }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { error = true }
                        finally { busy = false }
                    }
                }
            }, Modifier.then(if (firstFavorite) Modifier.focusRequester(first) else Modifier)
                .focusProperties { canFocus = enabled && favoritesEnabled; down = downFocus ?: FocusRequester.Default }, selected = favorite,
                enabled = enabled && favoritesEnabled)
        }
        if (error) Text(stringResource(R.string.ui_load_failed), color = C.Secondary, fontSize = 13.sp)
    }
}
