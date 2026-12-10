package app.lunatv.player.ui.components

import android.view.KeyEvent as NativeKey
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.focus.focusProperties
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

/** Root Back opens full navigation, Back from the playlist tree expands
 * the same panel, and only Back from full navigation exits. */
internal enum class DrawerBackAction { OPEN_MAIN, EXIT_APPLICATION }
internal fun drawerBackAction(level: LeftLevel?): DrawerBackAction =
    if (level == LeftLevel.MAIN) DrawerBackAction.EXIT_APPLICATION else DrawerBackAction.OPEN_MAIN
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
    private var compactBlocker by mutableStateOf<Any?>(null)
    val compactVisible: Boolean get() = compactBlocker == null
    fun hideCompact(owner: Any) { compactBlocker = owner }
    fun restoreCompact(owner: Any) { if (compactBlocker === owner) compactBlocker = null }
    fun main() { level = LeftLevel.MAIN }
    fun groups() { level = if (provider?.invoke() != null) LeftLevel.GROUPS else LeftLevel.MAIN }
    fun close() { level = null }
    fun register(value: () -> DrawerCategories?) { provider = value }
    fun unregister(value: () -> DrawerCategories?) {
        if (provider === value) {
            provider = null
            if (level == LeftLevel.GROUPS) main()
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

/** Nested screens keep their full content width; only the active owner can
 * clear its compact navigation suppression. */
@Composable
internal fun HideCompactNavigation(hidden: Boolean) {
    val drawer = LocalLeftDrawer.current
    val token = remember { Any() }
    DisposableEffect(drawer, hidden) {
        if (hidden) drawer?.hideCompact(token)
        onDispose { drawer?.restoreCompact(token) }
    }
}

internal data class DrawerTreeRow(val item: DrawerCategory, val source: Boolean) {
    val key: String get() = (if (source) "source:" else "group:") +
        (item.id?.let { "id:$it" } ?: "all")
}

/** Only the selected source's existing category projection is expanded.
 * Merely drawing/focusing a source never switches the repository. */
internal fun drawerTreeRows(model: DrawerCategories): List<DrawerTreeRow> = buildList {
    if (model.sources.isEmpty()) {
        model.rows.forEach { add(DrawerTreeRow(it, false)) }
    } else for (source in model.sources) {
        add(DrawerTreeRow(source, true))
        if (source.id == model.selectedSource)
            model.rows.forEach { add(DrawerTreeRow(it, false)) }
    }
}

private fun Section.iconResource(): Int = when (this) {
    Section.TV -> R.drawable.nav_tv
    Section.MOVIES -> R.drawable.nav_movies
    Section.SERIES -> R.drawable.nav_series
    Section.VPORTAL -> R.drawable.nav_movies
    Section.FAVORITES -> R.drawable.nav_favorites
    Section.HISTORY -> R.drawable.nav_history
    Section.SETTINGS -> R.drawable.nav_settings
}

/** Passive rail: catalogue left-edge handlers enter the source tree first.
 * No extra focus stop during startup or restoration. Touch can expand it. */
@Composable
internal fun CompactMainMenu(section: Section, hasVPortal: Boolean,
                             label: @Composable (Section) -> String, onOpen: () -> Unit) {
    Column(Modifier.width(D.CompactNavigationWidth).fillMaxHeight()
        .background(C.Navigation, RoundedCornerShape(8.dp)).padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
        Spacer(Modifier.weight(1f))
        for (item in menuSections(hasVPortal).filterNot { it == Section.SETTINGS }) {
            Box(Modifier.fillMaxWidth().height(D.ButtonHeight)
                .background(if (item == section) C.Focus else C.Navigation, D.ButtonShape)
                .focusProperties { canFocus = false }.clickable(onClick = onOpen),
                contentAlignment = Alignment.Center) {
                Image(painterResource(item.iconResource()), contentDescription = label(item),
                    modifier = Modifier.size(22.dp),
                    colorFilter = ColorFilter.tint(if (item == section) C.Accent else C.Secondary))
            }
        }
        Spacer(Modifier.weight(1f))
        Box(Modifier.fillMaxWidth().height(D.ButtonHeight)
            .focusProperties { canFocus = false }.clickable(onClick = onOpen),
            contentAlignment = Alignment.Center) {
            Image(painterResource(Section.SETTINGS.iconResource()),
                contentDescription = label(Section.SETTINGS), modifier = Modifier.size(22.dp),
                colorFilter = ColorFilter.tint(C.Secondary))
        }
    }
}

/** One modal window: GROUPS shows a compact rail and active source tree;
 * MAIN expands the rail to labelled section rows in the same window. */
@Composable
internal fun MainMenu(drawer: LeftDrawerState, section: Section,
                      hasVPortal: Boolean = false,
                      label: @Composable (Section) -> String, onSelect: (Section) -> Unit,
                      onExitApplication: () -> Unit = {}) {
    val model = drawer.provider?.invoke()
    val compact = drawer.level == LeftLevel.GROUPS && model != null
    val mainFocus = remember { FocusRequester() }
    val treeFocus = remember { FocusRequester() }
    val entries = remember(hasVPortal) { menuSections(hasVPortal).filterNot { it == Section.SETTINGS } }
    val focusSection = if (section in entries || section == Section.SETTINGS) section else Section.TV
    val sectionList = rememberLazyListState()
    val treeList = rememberLazyListState()
    val tree = model?.let(::drawerTreeRows).orEmpty()
    val target = tree.indexOfFirst { row ->
        if (model?.sources?.isNotEmpty() == true) row.source && row.item.id == model.selectedSource
        else !row.source && row.item.id == model?.selected
    }.coerceAtLeast(0)
    var pending by remember { mutableStateOf<Section?>(null) }
    var closing by remember { mutableStateOf(false) }
    SidePanel(right = false, width = when {
        compact -> D.PlaylistNavigationWidth
        model == null -> D.NavigationPanelWidth
        else -> D.ExpandedNavigationWidth
    },
        onClosed = {
            val selection = pending
            drawer.close()
            if (selection != null) onSelect(selection)
        }, onBack = {
            if (!closing) {
                when (drawerBackAction(drawer.level)) {
                    DrawerBackAction.OPEN_MAIN -> drawer.main()
                    DrawerBackAction.EXIT_APPLICATION -> {
                        closing = true
                        onExitApplication()
                    }
                }
            }
        }) { close ->
        fun dismiss(selection: Section? = null) {
            if (closing) return
            pending = selection
            closing = true
            close()
        }
        Row(Modifier.fillMaxSize().testTag("main_drawer").onPreviewKeyEvent { event ->
            val left = event.key == Key.DirectionLeft
            val right = event.key == Key.DirectionRight
            val menu = event.nativeKeyEvent.keyCode == NativeKey.KEYCODE_MENU
            if (!left && !right && !menu) false
            else {
                if (!closing && event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) {
                    when {
                        menu -> dismiss()
                        left && drawer.level == LeftLevel.GROUPS -> drawer.main()
                        left -> dismiss()
                        right && drawer.level == LeftLevel.MAIN && model != null && tree.isNotEmpty() -> drawer.groups()
                        right -> dismiss()
                    }
                }
                true
            }
        }, horizontalArrangement = Arrangement.spacedBy(D.PanelGap)) {
            if (compact) {
                CompactMainMenu(section, hasVPortal, label, onOpen = drawer::main)
            } else Column(Modifier.weight(if (model == null) 1f else .43f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(D.PanelGap)) {
                Text(stringResource(R.string.brand), color = C.Accent, style = T.Brand)
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    val pitch = D.ButtonHeight + D.MenuRowGap
                    val rowsHeight = D.ButtonHeight * entries.size + D.MenuRowGap * (entries.size - 1)
                    val offset = (maxHeight - rowsHeight).coerceIn(0.dp, pitch * 2)
                    LazyColumn(Modifier.fillMaxSize(), state = sectionList,
                        contentPadding = PaddingValues(top = offset),
                        verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                        items(entries, key = { it.name }) { item ->
                            MainMenuRow(item, label(item), item == section, {
                                if (item == section && model != null && tree.isNotEmpty()) drawer.groups()
                                else dismiss(item)
                            }, Modifier.then(if (item == focusSection) Modifier.focusRequester(mainFocus) else Modifier))
                        }
                    }
                }
                MainMenuRow(Section.SETTINGS, label(Section.SETTINGS), section == Section.SETTINGS,
                    { dismiss(Section.SETTINGS) }, Modifier.then(if (focusSection == Section.SETTINGS)
                        Modifier.focusRequester(mainFocus) else Modifier))
            }
            if (model != null) {
                Column(Modifier.weight(if (compact) 1f else .57f).fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(D.PanelGap)) {
                    Text(model.title, color = C.Text, style = T.PanelTitle)
                    model.summary?.let { Text(it, color = C.Secondary, style = T.MenuHint) }
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = treeList,
                        verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                        items(tree, key = { it.key }) { row ->
                            val chosen = if (row.source) row.item.id == model.selectedSource else row.item.id == model.selected
                            TvButton(if (row.source) row.item.title.take(100) + if (chosen) "  ⌄" else "  ›"
                                else row.item.title.take(100), {
                                if (!closing) {
                                    if (row.source) {
                                        if (!chosen) model.onSourceSelect?.invoke(row.item.id)
                                        drawer.groups()
                                    } else {
                                        model.onSelect(row.item.id)
                                        dismiss()
                                    }
                                }
                            }, Modifier.fillMaxWidth()
                                .then(if (!row.source && model.sources.isNotEmpty()) Modifier.padding(start = 16.dp) else Modifier)
                                .then(if (row.key == tree.getOrNull(target)?.key) Modifier.focusRequester(treeFocus) else Modifier),
                                selected = chosen)
                        }
                        if (model.loading) item { Text(stringResource(R.string.ui_loading), color = C.Secondary) }
                        if (model.failed) item { TvButton(stringResource(R.string.catalog_reload), model.retry) }
                    }
                }
            }
        }
        LaunchedEffect(drawer.level, focusSection, entries, model?.selectedSource, tree.isNotEmpty()) {
            val inTree = drawer.level == LeftLevel.GROUPS && tree.isNotEmpty()
            val index = if (inTree) target else entries.indexOf(focusSection)
            val list = if (inTree) treeList else sectionList
            val requester = if (inTree) treeFocus else mainFocus
            if (index >= 0) list.scrollToItem(index)
            repeat(10) {
                withFrameNanos {}
                if (runCatching { val result: Any? = requester.requestFocus(); result != false }.getOrDefault(false))
                    return@LaunchedEffect
            }
        }
    }
}

@Composable
private fun MainMenuRow(section: Section, title: String, selected: Boolean,
                        onClick: () -> Unit, modifier: Modifier = Modifier) {
    val icon = section.iconResource()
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
