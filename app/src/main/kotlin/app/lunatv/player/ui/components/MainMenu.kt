package app.lunatv.player.ui.components

import android.view.KeyEvent as NativeKey
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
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

/** The compact rail is a passive navigation hint, never a selected section.
 * Section selection is visible only in the fully opened main menu. */
internal fun railSectionSelected(level: LeftLevel?, current: Section, item: Section): Boolean =
    level == LeftLevel.MAIN && current == item

/** Left and Back share the inward navigation progression. Only Back
 * from the final MAIN level is an application exit. */
internal enum class DrawerBackAction { OPEN_GROUPS, OPEN_MAIN, EXIT_APPLICATION }
internal fun drawerBackAction(level: LeftLevel?, hasTree: Boolean): DrawerBackAction = when (level) {
    null -> if (hasTree) DrawerBackAction.OPEN_GROUPS else DrawerBackAction.OPEN_MAIN
    LeftLevel.GROUPS -> DrawerBackAction.OPEN_MAIN
    LeftLevel.MAIN -> DrawerBackAction.EXIT_APPLICATION
}
internal data class DrawerWidths(val rail: Dp, val tree: Dp) {
    val total: Dp get() = rail + tree
}
internal fun drawerWidths(level: LeftLevel?, hasTree: Boolean, available: Dp): DrawerWidths {
    val rail = (if (level == LeftLevel.MAIN) D.NavigationPanelWidth else D.CompactNavigationWidth)
        .coerceAtMost(available)
    val tree = if (level != null && hasTree)
        D.PlaylistTreeWidth.coerceAtMost((available * .65f - rail).coerceAtLeast(0.dp)) else 0.dp
    return DrawerWidths(rail, tree)
}
internal fun drawerContentShift(widths: DrawerWidths, reserved: Dp): Dp =
    (widths.total - reserved).coerceAtLeast(0.dp)

internal class DrawerMotion(val rail: State<Dp>, val tree: State<Dp>,
                            val targets: DrawerWidths, val available: Dp) {
    val widths: DrawerWidths get() = DrawerWidths(rail.value, tree.value)
}
@Composable
internal fun rememberDrawerMotion(level: LeftLevel?, hasTree: Boolean, available: Dp): DrawerMotion {
    val targets = drawerWidths(level, hasTree, available)
    val rail = animateDpAsState(targets.rail, tween(160), label = "navigation rail")
    val tree = animateDpAsState(targets.tree, tween(160), label = "playlist tree")
    return remember(rail, tree, targets, available) { DrawerMotion(rail, tree, targets, available) }
}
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
    fun back(onExit: () -> Unit) {
        when (drawerBackAction(level, provider?.invoke() != null)) {
            DrawerBackAction.OPEN_GROUPS -> groups()
            DrawerBackAction.OPEN_MAIN -> main()
            DrawerBackAction.EXIT_APPLICATION -> onExit()
        }
    }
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
internal fun drawerTreeRows(model: DrawerCategories, expanded: Boolean = true): List<DrawerTreeRow> = buildList {
    if (model.sources.isEmpty()) {
        model.rows.forEach { add(DrawerTreeRow(it, false)) }
    } else for (source in model.sources) {
        add(DrawerTreeRow(source, true))
        if (source.id == model.selectedSource && expanded)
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

/** Single inline surface anchored at the compact rail. Shared motion
 * translates the browse content by the extra width without resizing it. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun MainMenu(drawer: LeftDrawerState, section: Section, motion: DrawerMotion,
                      hasVPortal: Boolean = false, enabled: Boolean = true,
                      label: @Composable (Section) -> String, onSelect: (Section) -> Unit) {
    val level = drawer.level
    val opened = level != null && enabled
    val expanded = opened && level == LeftLevel.MAIN
    val model = drawer.provider?.invoke()
    // Expansion is UI state, not source selection. A repeated OK on the
    // selected source toggles only its children, without provider requests.
    var sourceExpanded by remember(section, model?.selectedSource) { mutableStateOf(true) }
    val mainFocus = remember { FocusRequester() }
    val treeFocus = remember { FocusRequester() }
    val entries = remember(hasVPortal) { menuSections(hasVPortal).filterNot { it == Section.SETTINGS } }
    val focusSection = if (section in entries || section == Section.SETTINGS) section else Section.TV
    val sectionList = rememberLazyListState()
    val treeList = rememberLazyListState()
    val tree = if (opened || motion.tree.value > 0.dp)
        model?.let { drawerTreeRows(it, sourceExpanded) }.orEmpty() else emptyList()
    val target = tree.indexOfFirst { row ->
        if (model?.sources?.isNotEmpty() == true) row.source && row.item.id == model.selectedSource
        else !row.source && row.item.id == model?.selected
    }.coerceAtLeast(0)
    val inTree = opened && level == LeftLevel.GROUPS && tree.isNotEmpty()
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    var menuHasFocus by remember { mutableStateOf(false) }
    fun dismiss(selection: Section? = null) {
        drawer.close()
        if (selection != null) onSelect(selection)
    }

    Box(Modifier.fillMaxHeight()) {
        val railWidth = motion.rail.value
        val treeWidth = motion.tree.value
        val showLabels = expanded || railWidth > D.CompactNavigationWidth
        val railTarget = if (showLabels) D.NavigationPanelWidth.coerceAtMost(motion.available)
            else motion.targets.rail
        val treeTarget = if (motion.targets.tree > 0.dp) motion.targets.tree
            else drawerWidths(LeftLevel.GROUPS, model != null, motion.available).tree
        Row(Modifier.width(railWidth + treeWidth).fillMaxHeight()
            .clipToBounds().background(C.Navigation)
            .testTag("main_drawer")
            .onFocusChanged { menuHasFocus = it.hasFocus }
            .focusProperties { exit = { if (opened) FocusRequester.Cancel else FocusRequester.Default } }
            .onPreviewKeyEvent { event ->
                if (!opened) return@onPreviewKeyEvent false
                val left = event.key == Key.DirectionLeft
                val right = event.key == Key.DirectionRight
                val menu = event.nativeKeyEvent.keyCode == NativeKey.KEYCODE_MENU
                if (!left && !right && !menu) false
                else {
                    if (event.type == KeyEventType.KeyUp && !event.nativeKeyEvent.isCanceled) {
                        when {
                            menu -> dismiss()
                            left && level == LeftLevel.GROUPS -> drawer.main()
                            left -> dismiss()
                            right && level == LeftLevel.MAIN && tree.isNotEmpty() -> drawer.groups()
                            right -> dismiss()
                        }
                    }
                    true
                }
            }.focusGroup()) {
            // The very same rail and icon rows are present in all three states.
            // Fixed child measurement plus clipping makes the labels slide out
            // without compressing the icons during width animation.
            // The rail is the only lighter zone. The shared browse shell
            // owns the outside shape; no internal corner, border or spacer.
            Box(Modifier.width(railWidth).fillMaxHeight()
                .clipToBounds().background(C.NavigationRail)) {
                Column(Modifier.wrapContentWidth(Alignment.Start, unbounded = true)
                    .width(railTarget).fillMaxHeight().padding(4.dp),
                    verticalArrangement = Arrangement.spacedBy(D.PanelGap)) {
                    Box(Modifier.fillMaxWidth().height(32.dp), contentAlignment = Alignment.CenterStart) {
                        if (showLabels) Text(stringResource(R.string.brand), color = C.Accent,
                            style = T.Brand, modifier = Modifier.padding(start = 8.dp))
                    }
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        val pitch = D.ButtonHeight + D.MenuRowGap
                        val rowsHeight = D.ButtonHeight * entries.size + D.MenuRowGap * (entries.size - 1)
                        val offset = (maxHeight - rowsHeight).coerceIn(0.dp, pitch * 2)
                        LazyColumn(Modifier.fillMaxSize(), state = sectionList,
                            contentPadding = PaddingValues(top = offset),
                            verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                            items(entries, key = { it.name }) { item ->
                                MainMenuRow(item, label(item), railSectionSelected(level.takeIf { enabled }, section, item),
                                    showLabels, expanded && enabled, enabled, {
                                    if (!expanded) {
                                        if (opened) drawer.main() else drawer.groups()
                                    } else if (item == section && tree.isNotEmpty()) drawer.groups()
                                    else dismiss(item)
                                }, Modifier.then(if (item == focusSection) Modifier.focusRequester(mainFocus) else Modifier))
                            }
                        }
                    }
                    MainMenuRow(Section.SETTINGS, label(Section.SETTINGS),
                        railSectionSelected(level.takeIf { enabled }, section, Section.SETTINGS),
                        showLabels, expanded && enabled, enabled, {
                            if (!expanded) {
                                if (opened) drawer.main() else drawer.groups()
                            } else dismiss(Section.SETTINGS)
                        }, Modifier.then(if (focusSection == Section.SETTINGS)
                            Modifier.focusRequester(mainFocus) else Modifier))
                }
            }
            if (model != null && treeTarget > 0.dp && (opened || treeWidth > 0.dp)) {
                Box(Modifier.width(treeWidth).fillMaxHeight()
                    .clipToBounds().background(C.Navigation)) {
                    Column(Modifier.wrapContentWidth(Alignment.Start, unbounded = true)
                        .width(treeTarget).fillMaxHeight().padding(D.DrawerPadding),
                        verticalArrangement = Arrangement.spacedBy(D.PanelGap)) {
                        Text(model.title, color = C.Text, style = T.PanelTitle)
                        model.summary?.let { Text(it, color = C.Secondary, style = T.MenuHint) }
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = treeList,
                            verticalArrangement = Arrangement.spacedBy(D.MenuRowGap)) {
                            items(tree, key = { it.key }) { row ->
                                val chosen = if (row.source) row.item.id == model.selectedSource else row.item.id == model.selected
                                TvButton(if (row.source) row.item.title.take(100) + if (chosen && sourceExpanded) "  ⌄" else "  ›"
                                    else row.item.title.take(100), {
                                    if (row.source) {
                                        if (chosen) sourceExpanded = !sourceExpanded
                                        else {
                                            sourceExpanded = true
                                            model.onSourceSelect?.invoke(row.item.id)
                                        }
                                        drawer.groups()
                                    } else {
                                        model.onSelect(row.item.id)
                                        dismiss()
                                    }
                                }, Modifier.fillMaxWidth()
                                    .focusProperties { canFocus = inTree }
                                    .then(if (!row.source && model.sources.isNotEmpty()) Modifier.padding(start = 16.dp) else Modifier)
                                    .then(if (row.key == tree.getOrNull(target)?.key) Modifier.focusRequester(treeFocus) else Modifier),
                                    selected = chosen)
                            }
                            if (model.loading) item { Text(stringResource(R.string.ui_loading), color = C.Secondary) }
                            if (model.failed) item {
                                TvButton(stringResource(R.string.catalog_reload), model.retry,
                                    Modifier.focusProperties { canFocus = inTree })
                            }
                        }
                    }
                }
            }
        }
        // The inline panel has no Dialog focus boundary. Explicitly reclaim
        // focus if an asynchronous catalogue update relocates it outside.
        LaunchedEffect(opened, level, focusSection, entries, model?.selectedSource,
            tree.isNotEmpty(), windowFocused, menuHasFocus) {
            if (!opened || !windowFocused) return@LaunchedEffect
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
                        expanded: Boolean, focusEnabled: Boolean, enabled: Boolean,
                        onClick: () -> Unit, modifier: Modifier = Modifier) {
    TvActionSurface(onClick = onClick, selected = selected, enabled = enabled,
        modifier = modifier.fillMaxWidth().testTag("nav_" + section.name.lowercase())
            .focusProperties { canFocus = focusEnabled },
        contentPadding = PaddingValues(horizontal = if (expanded) 8.dp else 4.dp,
            vertical = D.ListRowVerticalPadding)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = if (expanded) Arrangement.spacedBy(D.PanelPadding) else Arrangement.Center) {
            Image(painterResource(section.iconResource()), contentDescription = if (expanded) null else title,
                modifier = Modifier.size(22.dp), colorFilter = ColorFilter.tint(LocalContentColor.current))
            if (expanded) Text(title, modifier = Modifier.weight(1f), maxLines = 2,
                overflow = TextOverflow.Ellipsis, style = if (selected) T.MenuSelected else T.MenuLabel)
        }
    }
}
