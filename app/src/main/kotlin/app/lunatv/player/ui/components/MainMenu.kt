package app.lunatv.player.ui.components

import android.view.KeyEvent as NativeKey
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import androidx.tv.material3.LocalContentColor
import app.lunatv.player.R
import app.lunatv.player.navigation.Section
import app.lunatv.player.navigation.menuSections
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.theme.LunaColors as C
import app.lunatv.player.ui.theme.LunaDimensions as D
import app.lunatv.player.ui.theme.LunaTypography as T

internal val LocalOpenMainMenu = staticCompositionLocalOf<(() -> Unit)?> { null }
internal val LocalLeftDrawer = staticCompositionLocalOf<LeftDrawerState?> { null }
internal enum class LeftLevel { GROUPS, MAIN }
internal data class DrawerCategory(val id: String?, val title: String)
internal data class DrawerCategories(val title: String, val rows: List<DrawerCategory>,
    val selected: String?, val onSelect: (String?) -> Unit,
    val loading: Boolean = false, val failed: Boolean = false, val retry: () -> Unit = {},
    val sources: List<DrawerCategory> = emptyList(), val selectedSource: String? = null,
    val onSourceSelect: ((String?) -> Unit)? = null, val summary: String? = null)

internal class LeftDrawerState {
    var level by mutableStateOf<LeftLevel?>(null)
        private set
    var provider by mutableStateOf<(() -> DrawerCategories?)?>(null)
        private set
    fun main() { level = LeftLevel.MAIN }
    fun groups() { level = if (provider?.invoke() != null) LeftLevel.GROUPS else LeftLevel.MAIN }
    fun close() { level = null }
    fun register(value: () -> DrawerCategories?) { provider = value }
    fun unregister(value: () -> DrawerCategories?) {
        if (provider === value) {
            provider = null
            if (level == LeftLevel.GROUPS) close()
        }
    }
}

@Composable
internal fun RegisterDrawerCategories(model: DrawerCategories?) {
    val drawer = LocalLeftDrawer.current
    val current by rememberUpdatedState(model)
    DisposableEffect(drawer, model != null) {
        val provider: () -> DrawerCategories? = { current }
        if (model != null) drawer?.register(provider)
        onDispose { drawer?.unregister(provider) }
    }
}

internal fun Modifier.openMenuOnLeft(open: (() -> Unit)?): Modifier = if (open == null) this else
    onPreviewKeyEvent { event ->
        if (event.key != Key.DirectionLeft) false
        else {
            if (event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) open()
            true
        }
    }

/** A single modal panel; changing level replaces its contents, not its window. */
@Composable
internal fun MainMenu(drawer: LeftDrawerState, section: Section,
                      hasVPortal: Boolean = false,
                      label: @Composable (Section) -> String, onSelect: (Section) -> Unit) {
    val model = drawer.provider?.invoke()
    val main = drawer.level == LeftLevel.MAIN || model == null
    var pending by remember { mutableStateOf<Section?>(null) }
    var closing by remember { mutableStateOf(false) }
    SidePanel(right = false, onClosed = {
        val selection = pending
        drawer.close()
        if (selection != null) onSelect(selection)
    }, onBack = if (main && model != null && !closing) drawer::groups else null) { close ->
        fun dismiss(selection: Section? = null) {
            if (closing) return
            pending = selection
            closing = true
            close()
        }
        Box(Modifier.fillMaxSize().testTag("main_drawer").onPreviewKeyEvent { event ->
            val left = event.key == Key.DirectionLeft
            val right = event.key == Key.DirectionRight
            val menu = event.nativeKeyEvent.keyCode == NativeKey.KEYCODE_MENU
            if (!left && !right && !menu) false
            else {
                if (!closing && event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) {
                    when {
                        menu -> dismiss()
                        left && !main -> drawer.main()
                        right && main && model != null -> drawer.groups()
                        right -> dismiss()
                    }
                }
                true
            }
        }) {
            // Only the active level exists in the focus tree.
            if (main) {
                val focus = remember { FocusRequester() }
                val entries = remember(hasVPortal) { menuSections(hasVPortal).filterNot { it == Section.SETTINGS } }
                val focusSection = if (section in entries || section == Section.SETTINGS) section else Section.TV
                val list = rememberLazyListState()
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.PanelGap)) {
                    Text(stringResource(R.string.brand), color = C.Accent, style = T.Brand)
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        // Two tile pitches below the brand on a normal TV viewport.
                        // Compact heights reduce the empty gap before sacrificing usable rows.
                        val pitch = D.ButtonHeight + D.MenuRowGap
                        val rowsHeight = D.ButtonHeight * entries.size + D.MenuRowGap * (entries.size - 1)
                        val offset = (maxHeight - rowsHeight).coerceIn(0.dp, pitch * 2)
                        LazyColumn(Modifier.fillMaxSize(), state = list,
                            contentPadding = PaddingValues(top = offset),
                            verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                            items(entries, key = { it.name }) { item ->
                                MainMenuRow(item, label(item), item == section, { dismiss(item) },
                                    Modifier.then(if (item == focusSection) Modifier.focusRequester(focus) else Modifier))
                            }
                        }
                    }
                    MainMenuRow(Section.SETTINGS, label(Section.SETTINGS), section == Section.SETTINGS,
                        { dismiss(Section.SETTINGS) }, Modifier.then(if (section == Section.SETTINGS)
                            Modifier.focusRequester(focus) else Modifier))
                }
                LaunchedEffect(focusSection, entries) {
                    val index = entries.indexOf(focusSection)
                    repeat(10) { attempt ->
                        withFrameNanos {}
                        if (attempt == 0 && index >= 0 &&
                            list.layoutInfo.visibleItemsInfo.none { it.index == index }) list.scrollToItem(index)
                        if (runCatching { val result: Any? = focus.requestFocus(); result != false }.getOrDefault(false))
                            return@LaunchedEffect
                    }
                }
            } else if (model != null) {
                val focus = remember { FocusRequester() }
                val list = rememberLazyListState()
                var choosingSource by remember { mutableStateOf(false) }
                val showSources = choosingSource && model.sources.isNotEmpty()
                val displayed = if (showSources) model.sources else model.rows
                val selected = if (showSources) model.selectedSource else model.selected
                val active = displayed.indexOfFirst { it.id == selected }.coerceAtLeast(0)
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(D.PanelGap)) {
                    Text(model.title, color = C.Text, style = T.PanelTitle)
                    if (model.sources.isNotEmpty()) {
                        val sourceTitle = model.sources.firstOrNull { it.id == model.selectedSource }?.title.orEmpty()
                        TvButton(sourceTitle.take(60) + if (showSources) "  ⌃" else "  ⌄", { choosingSource = !choosingSource },
                            Modifier.fillMaxWidth().testTag("catalog_playlist_selector"))
                    }
                    if (!showSources) model.summary?.let { Text(it, color = C.Secondary, style = T.MenuHint) }
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list,
                        verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                        items(displayed, key = { (if (showSources) "source:" else "group:") + (it.id?.let { id -> "id:$id" } ?: "all") }) { row ->
                            TvButton(row.title.take(100), { if (!closing) { if (showSources) { model.onSourceSelect?.invoke(row.id); choosingSource = false } else { model.onSelect(row.id); dismiss() } } },
                                Modifier.fillMaxWidth().then(if (row.id == displayed.getOrNull(active)?.id)
                                    Modifier.focusRequester(focus) else Modifier),
                                selected = row.id == selected)
                        }
                        if (!showSources && model.loading) item { Text(stringResource(R.string.ui_loading), color = C.Secondary) }
                        if (!showSources && model.failed) item { TvButton(stringResource(R.string.catalog_reload), model.retry) }
                    }
                }
                // The selected stable ID, not its index, controls explicit focus.
                // A background category reorder must not steal focus from the user.
                LaunchedEffect(selected, showSources, model.selectedSource) {
                    if (displayed.isNotEmpty()) {
                        list.scrollToItem(active)
                        repeat(10) { withFrameNanos {}; if (runCatching { focus.requestFocus() }.isSuccess) return@LaunchedEffect }
                    }
                }
            }
        }
    }
}


/** One focus target per tile. Icons are passive, local vector resources tinted
 * by the same TV Material content color as the label. */
@Composable
private fun MainMenuRow(section: Section, title: String, selected: Boolean,
                        onClick: () -> Unit, modifier: Modifier = Modifier) {
    val icon = when (section) {
        Section.TV -> R.drawable.nav_tv
        Section.MOVIES -> R.drawable.nav_movies
        Section.SERIES -> R.drawable.nav_series
        Section.VPORTAL -> R.drawable.nav_movies
        Section.FAVORITES -> R.drawable.nav_favorites
        Section.HISTORY -> R.drawable.nav_history
        Section.SETTINGS -> R.drawable.nav_settings
    }
    TvActionSurface(onClick = onClick, selected = selected,
        modifier = modifier.fillMaxWidth().testTag("nav_" + section.name.lowercase()).returnFocus()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(D.PanelPadding)) {
            Image(painterResource(icon), contentDescription = null, modifier = Modifier.size(22.dp),
                colorFilter = ColorFilter.tint(LocalContentColor.current))
            Text(title, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = if (selected) T.MenuSelected else T.MenuLabel)
        }
    }
}
