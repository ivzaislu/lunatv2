package app.lunatv.player.ui.player

import android.view.KeyEvent as NativeKey
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.input.key.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.lunatv.core.*
import app.lunatv.player.R
import app.lunatv.player.playback.*
import app.lunatv.player.ui.TvButton
import app.lunatv.player.ui.components.RemoteGestureDriver
import app.lunatv.player.ui.components.remoteButton
import app.lunatv.player.navigation.Section
import androidx.compose.ui.platform.LocalContext
import app.lunatv.player.ui.theme.LunaColors as C
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

private enum class Overlay { NONE, INFO, OPTIONS }
private enum class Picker { AUDIO, SUBTITLE, PICTURE, QUALITY, SPEED, AUDIO_LANGUAGE, SUBTITLE_LANGUAGE, SUBTITLE_SIZE }

@Composable
internal fun PlayerSurface(session: PlaybackSession, prefs: PlaybackPreferences, onSettings: ((PlaybackPreferences) -> PlaybackPreferences) -> Unit, info: PlaybackInfo? = null, onZap: ((Int) -> Boolean)? = null, onOpenSettings: (() -> Unit)? = null,
                           liveTarget: LiveTarget? = null, onSelectLive: (LiveZap, Int) -> Unit = { _, _ -> },
                           onNavigate: ((Section) -> Unit)? = null, onLastLive: (() -> Boolean)? = null,
                           isFavorite: Boolean = false, onFavorite: (() -> Unit)? = null,
                           appearance: AppearancePreferences = AppearancePreferences(),
                           onArchive: ((LiveZap, Int, GuideProgramme) -> Unit)? = null,
                           onReturnLive: (() -> Boolean)? = null, archiveProgramme: GuideProgramme? = null,
                           archiveNeighbours: ArchiveNeighbours = ArchiveNeighbours(),
                           onArchiveNeighbour: ((GuideProgramme) -> Unit)? = null, onExit: () -> Unit) {
    var overlay by remember { mutableStateOf(if (prefs.osdOnStart) Overlay.INFO else Overlay.NONE) }
    var interaction by remember { mutableIntStateOf(0) }
    var picker by remember { mutableStateOf<Picker?>(null) }
    var stats by remember { mutableStateOf(false) }
    var channels by remember { mutableStateOf(false) }
    var guide by remember { mutableStateOf(false) }
    val motionVisible = !channels && !guide && (stats || overlay != Overlay.NONE)
    val uiFlow = remember(session, motionVisible) {
        session.state.map { if (motionVisible) it else it.withoutMotion() }.distinctUntilChanged()
    }
    val sessionState by uiFlow.collectAsStateWithLifecycle(
        initialValue = session.state.value.let { if (motionVisible) it else it.withoutMotion() })
    val state = sessionState.playback
    val waiting = sessionState.waiting
    val ended = sessionState.stage == ConnectionStage.FINISHED && state.phase == PlayPhase.ENDED
    val error = sessionState.stage == ConnectionStage.FINISHED && state.phase == PlayPhase.ERROR
    // Natural completion is handled by FullscreenPlayer. No end/Stop dialog,
    // even while the next episode is being resolved.
    val terminal = error || ended
    fun openChannels() { if (liveTarget != null) { guide = false; channels = true; overlay = Overlay.NONE } }
    fun openGuide() { if (liveTarget != null) { channels = false; guide = true; overlay = Overlay.NONE } }
    val picture = prefs.picture
    var lastCard by remember(archiveProgramme, liveTarget?.ref?.stableId) { mutableStateOf<String?>(null) }
    val screen = remember { FocusRequester() }
    val controls = remember { FocusRequester() }
    val timeline = remember { FocusRequester() }
    var timelineFocused by remember(archiveProgramme) { mutableStateOf(false) }
    var focusTimeline by remember(archiveProgramme) { mutableStateOf(false) }
    var pendingSeek by remember(archiveProgramme) { mutableStateOf<Long?>(null) }
    var lastSeekEvent by remember { mutableLongStateOf(0L) }
    val finite = SeekPolicy.showMediaSeek(state.kind)
    val archive = archiveProgramme?.takeIf { state.kind == PlaybackKind.ARCHIVE }
    val archiveOffset = sessionState.archiveOffsetMs
    val serverSeek = archive != null && sessionState.archiveServerSeek
    val serverStep = sessionState.archiveServerSeekStepMs
    val nativeEnd = archive?.let { ArchiveSeekPolicy.segmentLimit(it, archiveOffset, state.durationMs,
        state.seekable, state.dynamicWindow)?.let { limit -> archiveOffset + limit } }
    val seekLimit = if (archive != null) {
        if (serverSeek) maxOf(ArchiveSeekPolicy.serverLimit(archive, serverStep), nativeEnd ?: 0L) else nativeEnd
    } else state.durationMs?.takeIf { finite && state.seekable && it > 0 }
    // Read the real session position at the moment of a remote action.
    // The hidden-OSD projection intentionally omits fast-moving counters.
    fun currentSeekPosition(): Long {
        val actual = session.state.value
        val playback = actual.playback
        return if (archive != null) {
            val offset = actual.archiveOffsetMs
            val local = if (!playback.dynamicWindow && (playback.durationMs ?: 0L) > 0L)
                playback.positionMs.coerceIn(0L, ArchiveSeekPolicy.duration(archive) - offset) else 0L
            offset + local
        } else playback.positionMs
    }
    val canSeek = seekLimit != null && !waiting && !terminal
    val options = overlay == Overlay.OPTIONS
    val showControls = !ended && (options || error)
    val gestureScope = rememberCoroutineScope()
    val gestureKeys = remember { mutableSetOf<Key>() }
    val gestureDispatch = remember { mutableStateOf<(RemoteBindingAction) -> Unit>({}) }
    val gestures = remember(gestureScope) { RemoteGestureDriver(gestureScope) { gestureDispatch.value(it) } }
    fun cancelRemote() { gestures.cancel() }
    fun show(mode: Overlay) { overlay = mode; interaction++ }
    fun back() {
        // Cancel any hold/double before closing panels or exiting.
        cancelRemote()
        if (channels) { channels = false; show(Overlay.INFO); return }
        if (guide) { guide = false; show(Overlay.INFO); return }
        if (pendingSeek != null) { pendingSeek = null; interaction++; return }
        if (picker != null) { picker = null; interaction++; return }
        if (overlay != Overlay.NONE && !terminal && !waiting) overlay = Overlay.NONE
        else if (stats && !waiting && !terminal) stats = false
        else if (onReturnLive?.invoke() == true) show(Overlay.INFO)
        else onExit()
    }
    fun toggle() {
        if (state.phase == PlayPhase.PLAYING || state.phase == PlayPhase.BUFFERING) session.pause() else session.resume()
        interaction++
    }
    val window = androidx.compose.ui.platform.LocalWindowInfo.current
    val windowFocused = window.isWindowFocused
    BackHandler { back() }
    LaunchedEffect(overlay, interaction, state.phase, prefs.osdSeconds, picker, pendingSeek, timelineFocused, windowFocused) {
        if (windowFocused && picker == null && pendingSeek == null && !timelineFocused && overlay != Overlay.NONE && state.phase == PlayPhase.PLAYING) {
            delay(prefs.osdSeconds * 1000L)
            overlay = Overlay.NONE
        }
    }
    LaunchedEffect(showControls, terminal, waiting, picker, focusTimeline, canSeek, channels, guide, windowFocused) {
        if (picker != null || channels || guide || !windowFocused) return@LaunchedEffect
        val target = if (focusTimeline && canSeek && options) timeline else if (showControls && !waiting) controls else screen
        repeat(10) { withFrameNanos { }; if (runCatching { target.requestFocus() }.isSuccess) return@LaunchedEffect }
    }
    LaunchedEffect(canSeek, overlay, picker) {
        if (!canSeek || overlay != Overlay.OPTIONS || picker != null) {
            pendingSeek = null; focusTimeline = false; timelineFocused = false
        }
    }
    val liveControl = state.kind == PlaybackKind.LIVE && liveTarget != null
    val allowGestures = RemoteBindings.acceptsPlayerBindings(windowFocused, channels || guide || picker != null,
        options || showControls, pendingSeek != null, waiting, terminal, liveControl, overlay == Overlay.INFO)
    fun executeRemote(action: RemoteBindingAction) {
        when (action) {
            RemoteBindingAction.OPTIONS -> show(Overlay.OPTIONS)
            RemoteBindingAction.SETTINGS -> onOpenSettings?.invoke()
            RemoteBindingAction.CHANNEL_LIST -> openChannels()
            RemoteBindingAction.GUIDE -> openGuide()
            RemoteBindingAction.LAST_CHANNEL -> { if (onLastLive?.invoke() == true) show(Overlay.INFO) }
            RemoteBindingAction.NEXT_CHANNEL -> { if (liveControl && onZap?.invoke(1) == true) show(Overlay.INFO) }
            RemoteBindingAction.PREVIOUS_CHANNEL -> { if (liveControl && onZap?.invoke(-1) == true) show(Overlay.INFO) }
            RemoteBindingAction.INFO -> show(Overlay.INFO)
            RemoteBindingAction.PLAY_PAUSE -> { toggle(); show(Overlay.INFO) }
            RemoteBindingAction.STATISTICS -> { stats = !stats; interaction++ }
            RemoteBindingAction.AUDIO -> { show(Overlay.OPTIONS); picker = Picker.AUDIO }
            RemoteBindingAction.SUBTITLES -> { show(Overlay.OPTIONS); picker = Picker.SUBTITLE }
            RemoteBindingAction.NONE -> Unit
        }
    }
    val dispatchRemote by rememberUpdatedState<(RemoteBindingAction) -> Unit> {
        if (allowGestures) executeRemote(it)
    }
    SideEffect { gestureDispatch.value = { dispatchRemote(it) } }
    LaunchedEffect(allowGestures, state.kind, prefs.menuAction, prefs.infoAction,
        prefs.menuDoubleAction, prefs.infoDoubleAction, prefs.menuHoldAction, prefs.infoHoldAction, prefs.extraRemoteActions) {
        gestures.cancel()
    }
    DisposableEffect(gestures) { onDispose { gestures.cancel() } }
    val captured = remember { mutableSetOf<Key>() }
    Box(Modifier.fillMaxSize().background(Color.Black).onPreviewKeyEvent { event ->
        val gestureButton = remoteButton(event.nativeKeyEvent.keyCode, liveControl)
        // A fresh down after a lost up starts a new physical press instead of swallowing it.
        if (event.key in gestureKeys && event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
            gestureKeys.remove(event.key)
            gestures.cancel()
        }
        if (event.key in gestureKeys) {
            if (event.type == KeyEventType.KeyUp) {
                gestureKeys.remove(event.key)
                if (gestureButton != null && !event.nativeKeyEvent.isCanceled && allowGestures)
                    gestures.up(gestureButton)
                else gestures.cancel()
            }
            return@onPreviewKeyEvent true
        }
        if (gestureButton != null && allowGestures && event.nativeKeyEvent.repeatCount > 0) return@onPreviewKeyEvent true
        if (gestureButton != null && allowGestures && event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
            gestureKeys.add(event.key)
            gestures.down(gestureButton, prefs.remoteActions(gestureButton))
            return@onPreviewKeyEvent true
        }
        // A modal guide owns its keys even during a transient window focus handoff.
        if (channels || guide) return@onPreviewKeyEvent true
        // A lost key-up must not permanently suppress later presses of this key.
        if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0)
            captured.remove(event.key)
        if (event.type == KeyEventType.KeyDown) gestures.cancel()
        val horizontal = event.key == Key.DirectionLeft || event.key == Key.DirectionRight
        val seekKey = horizontal && canSeek && picker == null && (timelineFocused || focusTimeline || !options)
        if (seekKey) {
            if (event.type == KeyEventType.KeyDown) {
                val native = event.nativeKeyEvent
                if (native.repeatCount == 0 || native.eventTime - lastSeekEvent >= 250L) {
                    lastSeekEvent = native.eventTime
                    val direction = if (event.key == Key.DirectionRight) 1 else -1
                    pendingSeek = if (archive != null && serverSeek && serverStep > 1000L)
                        ArchiveSeekPolicy.moveTarget(archive, pendingSeek ?: currentSeekPosition(), direction, (native.eventTime - native.downTime).coerceAtLeast(0L), archiveOffset, nativeEnd, serverStep)
                    else SeekPolicy.move(pendingSeek ?: currentSeekPosition(), seekLimit ?: 0L,
                        direction, (native.eventTime - native.downTime).coerceAtLeast(0L))
                    show(Overlay.OPTIONS)
                    focusTimeline = true
                }
                captured.add(event.key)
            } else if (event.type == KeyEventType.KeyUp) captured.remove(event.key)
            return@onPreviewKeyEvent true
        }
        if (event.type == KeyEventType.KeyUp && captured.remove(event.key)) return@onPreviewKeyEvent true
        if (event.key in captured) return@onPreviewKeyEvent true
        if (options && canSeek && picker == null && !timelineFocused && event.key == Key.DirectionUp) {
            if (event.type == KeyEventType.KeyDown) {
                focusTimeline = true
                interaction++
                captured.add(event.key)
            }
            return@onPreviewKeyEvent true
        }
        if (timelineFocused && (event.key == Key.DirectionCenter || event.key == Key.Enter)) {
            if (event.type == KeyEventType.KeyDown) {
                captured.add(event.key)
                pendingSeek?.let { session.seekTo(it) }
                pendingSeek = null
                interaction++
            }
            return@onPreviewKeyEvent true
        }
        if (timelineFocused && (event.key == Key.DirectionUp || event.key == Key.DirectionDown)) {
            if (event.type == KeyEventType.KeyDown) {
                if (event.key == Key.DirectionDown) {
                    pendingSeek = null
                    focusTimeline = false
                    timelineFocused = false
                    interaction++
                    runCatching { controls.requestFocus() }
                }
                captured.add(event.key)
            }
            return@onPreviewKeyEvent true
        }
        val code = event.nativeKeyEvent.keyCode
        val action: (() -> Unit)? = when {
            // Preserve legacy informational OSD behavior for finite media;
            // LIVE INFO is handled by the configured binding above.
            !liveControl && code == NativeKey.KEYCODE_GUIDE && liveTarget != null -> ({ openGuide() })
            !liveControl && code == NativeKey.KEYCODE_INFO && !terminal -> ({ show(Overlay.INFO) })
            !liveControl && code == NativeKey.KEYCODE_SETTINGS && onOpenSettings != null -> onOpenSettings
            !liveControl && (code == NativeKey.KEYCODE_MENU || code == NativeKey.KEYCODE_SETTINGS) && !terminal && !waiting -> ({ show(Overlay.OPTIONS) })
            code == NativeKey.KEYCODE_MEDIA_STOP -> onExit
            terminal || waiting -> null
            event.key == Key.MediaPlayPause -> ({ toggle(); if (!options) show(Overlay.INFO) })
            event.key == Key.MediaPlay -> ({ session.resume(); if (!options) show(Overlay.INFO) })
            event.key == Key.MediaPause -> ({ session.pause(); if (!options) show(Overlay.INFO) })
            options -> null
            liveControl && gestureButton?.liveOnly == true -> null
            event.key == Key.DirectionCenter || event.key == Key.Enter || event.key == Key.DirectionDown -> ({ show(Overlay.OPTIONS) })
            event.key == Key.DirectionUp -> ({ if (liveTarget != null) openChannels() else show(Overlay.INFO) })
            event.key == Key.DirectionLeft || event.key == Key.DirectionRight -> ({
                show(Overlay.INFO)
            })
            else -> null
        }
        if (action == null) {
            if (options && event.type == KeyEventType.KeyDown) interaction++
            false
        } else {
            if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) { captured.add(event.key); action() }
            true
        }
    }.focusRequester(screen).focusable()) {
        VideoHost(session.engine, state.videoAspectRatio(), picture, Modifier.fillMaxSize(), subtitleSize = prefs.subtitleTextSize)
        if (!waiting && !terminal && overlay != Overlay.NONE) {
            val largeLiveInfo = overlay == Overlay.INFO && state.kind == PlaybackKind.LIVE && liveTarget != null
            OsdCanvas(prefs.osdOpacity, Modifier.align(Alignment.BottomCenter), vod = finite, raisedInfo = largeLiveInfo) {
                OsdInfo(state, info, compact = finite, appearance = appearance, liveRef = liveTarget?.ref,
                    largeLiveInfo = largeLiveInfo)
                if (canSeek || archive != null) {
                    PlaybackTimeline(state, pendingSeek, canSeek && options && picker == null, timeline, programme = archive,
                        archiveOffsetMs = archiveOffset, serverSeek = serverSeek, serverSeekStepMs = serverStep) { focused ->
                        val wasFocused = timelineFocused
                        timelineFocused = focused
                        if (wasFocused && !focused) { pendingSeek = null; focusTimeline = false }
                    }
                    if (pendingSeek != null) Text(stringResource(R.string.seek_confirm_hint), color = C.Secondary, fontSize = 12.sp)
                    else if (timelineFocused) Text(stringResource(R.string.seek_arrow_hint), color = C.Secondary, fontSize = 12.sp)
                }
                if (options && picker == null) {
                    val playing = state.phase == PlayPhase.PLAYING || state.phase == PlayPhase.BUFFERING
                    val transportLabel = stringResource(if (playing) R.string.test_pause else R.string.test_play)
                    val pictureTitle = stringResource(R.string.picture_mode)
                    val pictureLabel = stringResource(when (picture) {
                        PictureMode.FIT -> R.string.picture_fit
                        PictureMode.FILL -> R.string.picture_fill
                        PictureMode.ZOOM -> R.string.picture_zoom
                    })
                    val stopLabel = stringResource(R.string.test_stop)
                    val audioLabel = stringResource(R.string.osd_audio)
                    val subtitleLabel = stringResource(R.string.osd_subtitles)
                    val qualityLabel = stringResource(R.string.osd_quality)
                    val speedLabel = stringResource(R.string.vod_speed)
                    val statsLabel = stringResource(R.string.osd_stats)
                    val automatic = stringResource(R.string.play_auto)
                    val off = stringResource(R.string.play_off)
                    val on = stringResource(R.string.source_enabled)
                    val selectedAudio = state.tracks.firstOrNull { it.kind == TrackKind.AUDIO && it.selected }?.label
                    val selectedSubtitle = state.tracks.firstOrNull { it.kind == TrackKind.SUBTITLE && it.selected }?.label
                    val items = buildList {
                        add(OsdItem("transport", transportLabel, null, if (playing) OsdIcon.PAUSE else OsdIcon.PLAY) { toggle() })
                        if (finite && state.seekable && !canSeek) {
                            add(OsdItem("backward", "−10 s", null, OsdIcon.BACKWARD) { session.seekTo(session.state.value.playback.positionMs - 10000); interaction++ })
                            add(OsdItem("forward", "+10 s", null, OsdIcon.FORWARD) { session.seekTo(session.state.value.playback.positionMs + 10000); interaction++ })
                        }
                        if (archive != null && onArchiveNeighbour != null) {
                            archiveNeighbours.previous?.let { entry ->
                                add(OsdItem("archive_previous", stringResource(R.string.archive_previous), entry.title, OsdIcon.BACKWARD) {
                                    onArchiveNeighbour(entry); show(Overlay.INFO)
                                })
                            }
                            archiveNeighbours.next?.let { entry ->
                                add(OsdItem("archive_next", stringResource(R.string.archive_next), entry.title, OsdIcon.FORWARD) {
                                    onArchiveNeighbour(entry); show(Overlay.INFO)
                                })
                            }
                        }
                        if (liveTarget != null) {
                            if (onReturnLive != null) add(OsdItem("return_live", stringResource(R.string.guide_return_live), null, OsdIcon.PLAY) {
                                if (onReturnLive.invoke()) show(Overlay.INFO)
                            })
                            add(OsdItem("channels", stringResource(R.string.osd_channels), null, OsdIcon.CHANNELS) { openChannels() })
                            add(OsdItem("guide", stringResource(R.string.guide_title), null, OsdIcon.GUIDE) { openGuide() })
                            if (onLastLive != null) add(OsdItem("last", stringResource(R.string.osd_last_channel), null, OsdIcon.BACKWARD) {
                                if (onLastLive.invoke()) show(Overlay.INFO)
                            })
                        }
                        add(OsdItem("audio", audioLabel, selectedAudio ?: automatic, OsdIcon.AUDIO) { picker = Picker.AUDIO })
                        add(OsdItem("subtitles", subtitleLabel, selectedSubtitle ?: off, OsdIcon.SUBTITLE) { picker = Picker.SUBTITLE })
                        add(OsdItem("picture", pictureTitle, pictureLabel, OsdIcon.PICTURE) { picker = Picker.PICTURE })
                        add(OsdItem("quality", qualityLabel, if (prefs.quality == VideoQuality.AUTO) automatic else prefs.quality.maxHeight.toString() + "p",
                            OsdIcon.QUALITY) { picker = Picker.QUALITY })
                        if (state.canSetSpeed) add(OsdItem("speed", speedLabel,
                            java.text.NumberFormat.getInstance().format(state.speed.toDouble()) + "×", OsdIcon.PLAY) { picker = Picker.SPEED })
                        add(OsdItem("stats", statsLabel, if (stats) on else off, OsdIcon.INFO) { stats = !stats; interaction++ })
                        if (onFavorite != null) add(OsdItem("favorite", stringResource(if (isFavorite) R.string.ui_remove_favorite else R.string.ui_add_favorite), null, OsdIcon.FAVORITE, onFavorite))
                        if (liveTarget != null) add(OsdItem("reconnect", stringResource(R.string.osd_reconnect), null, OsdIcon.RECONNECT) { session.retryNow(); show(Overlay.INFO) })
                        if (onOpenSettings != null) add(OsdItem("settings", stringResource(R.string.nav_settings), null, OsdIcon.SETTINGS, onOpenSettings))
                        add(OsdItem("stop", stopLabel, null, OsdIcon.STOP, onExit))
                    }
                    val arranged = appearance.osdLayout.arrange(items) { it.id }
                    val archiveIds = setOf("archive_previous", "archive_next", "return_live")
                    val visible = if (archive != null) arranged.filter { it.id in archiveIds } +
                        arranged.filterNot { it.id in archiveIds } else arranged
                    if (finite) VodActions(visible, controls, lastCard) { lastCard = it; focusTimeline = false }
                    else OsdCards(visible, controls, lastCard) { lastCard = it; focusTimeline = false }
                }

            }
        }
        if (stats && !guide && !channels && !waiting && !terminal) {
            PlayerStatistics(state, sessionState.attempt, prefs.autoFrameRate,
                Modifier.align(Alignment.TopStart).padding(16.dp))
        }

        val activePicker = picker
        if (activePicker != null && !terminal && !waiting) {
            val auto = stringResource(R.string.play_auto)
            val off = stringResource(R.string.play_off)
            val title = stringResource(when (activePicker) {
                Picker.AUDIO -> R.string.osd_audio
                Picker.SUBTITLE -> R.string.osd_subtitles
                Picker.PICTURE -> R.string.picture_mode
                Picker.QUALITY -> R.string.osd_quality
                Picker.SPEED -> R.string.vod_speed
                Picker.AUDIO_LANGUAGE -> R.string.audio_language
                Picker.SUBTITLE_LANGUAGE -> R.string.subtitle_language
                Picker.SUBTITLE_SIZE -> R.string.subtitle_text_size
            })
            LaunchedEffect(activePicker, state.canSetSpeed) { if (activePicker == Picker.SPEED && !state.canSetSpeed) picker = null }
            val choices = when (activePicker) {
                Picker.AUDIO, Picker.SUBTITLE -> {
                    val type = if (activePicker == Picker.AUDIO) TrackKind.AUDIO else TrackKind.SUBTITLE
                    val tracks = state.tracks.filter { it.kind == type }
                    listOf(OsdChoice(stringResource(R.string.osd_default_language), false, closeAfterChoose = false) {
                        picker = if (type == TrackKind.AUDIO) Picker.AUDIO_LANGUAGE else Picker.SUBTITLE_LANGUAGE
                        interaction++
                    }) + (if (type == TrackKind.SUBTITLE) listOf(OsdChoice(
                        stringResource(R.string.subtitle_text_size_value, prefs.subtitleTextSize.percent), false, closeAfterChoose = false) {
                        picker = Picker.SUBTITLE_SIZE
                        interaction++
                    }) else emptyList()) + listOf(OsdChoice(if (type == TrackKind.AUDIO) auto else off,
                        if (type == TrackKind.AUDIO) TrackKind.AUDIO !in state.manualTracks else state.subtitlesDisabled) { session.selectTrack(type, null) }) +
                        tracks.map { track -> OsdChoice(track.label, track.selected && (type != TrackKind.AUDIO || type in state.manualTracks)) { session.selectTrack(type, track) } }
                }
                Picker.AUDIO_LANGUAGE -> AudioLanguage.entries.map { language ->
                    val label = when (language) {
                        AudioLanguage.AUTO -> R.string.play_auto
                        AudioLanguage.RUSSIAN -> R.string.lang_ru
                        AudioLanguage.GERMAN -> R.string.lang_de
                        AudioLanguage.ENGLISH -> R.string.lang_en
                    }
                    OsdChoice(stringResource(label), prefs.audioLanguage == language) {
                        session.setAudioLanguage(language, resetManual = true)
                        onSettings { it.copy(audioLanguage = language) }
                    }
                }
                Picker.SUBTITLE_LANGUAGE -> SubtitleLanguage.entries.map { language ->
                    val label = when (language) {
                        SubtitleLanguage.OFF -> R.string.play_off
                        SubtitleLanguage.AUTO -> R.string.play_auto
                        SubtitleLanguage.RUSSIAN -> R.string.lang_ru
                        SubtitleLanguage.GERMAN -> R.string.lang_de
                        SubtitleLanguage.ENGLISH -> R.string.lang_en
                    }
                    OsdChoice(stringResource(label), prefs.subtitleLanguage == language) {
                        session.setSubtitleLanguage(language, resetManual = true)
                        onSettings { it.copy(subtitleLanguage = language) }
                    }
                }
                Picker.SUBTITLE_SIZE -> SubtitleTextSize.entries.map { size ->
                    OsdChoice(size.percent.toString() + "%", prefs.subtitleTextSize == size) {
                        onSettings { it.copy(subtitleTextSize = size) }
                    }
                }
                Picker.PICTURE -> PictureMode.entries.map { mode ->
                    val label = when (mode) {
                        PictureMode.FIT -> R.string.picture_fit
                        PictureMode.FILL -> R.string.picture_fill
                        PictureMode.ZOOM -> R.string.picture_zoom
                    }
                    OsdChoice(stringResource(label), prefs.picture == mode) { onSettings { it.copy(picture = mode) } }
                }
                Picker.SPEED -> PlaybackSpeedPolicy.rates.map { rate ->
                    OsdChoice(java.text.NumberFormat.getInstance().format(rate.toDouble()) + "×", state.speed == rate) {
                        session.setPlaybackSpeed(rate)
                        onSettings { it.copy(vodSpeed = rate) }
                    }
                }
                Picker.QUALITY -> VideoQuality.entries.map { value ->
                    OsdChoice(if (value == VideoQuality.AUTO) auto else value.maxHeight.toString() + "p",
                        prefs.quality == value) { onSettings { it.copy(quality = value) } }
                }
            }
            key(activePicker) {
                OsdPicker(title, choices) {
                    picker = when (activePicker) {
                        Picker.AUDIO_LANGUAGE -> Picker.AUDIO
                        Picker.SUBTITLE_LANGUAGE, Picker.SUBTITLE_SIZE -> Picker.SUBTITLE
                        else -> null
                    }
                    interaction++
                }
            }
        }
        if (channels && liveTarget != null) LiveChannelPanel(liveTarget, onSelect = { queue, index ->
            onSelectLive(queue, index); show(Overlay.INFO)
        }, onNavigate = onNavigate, onClosed = { channels = false; show(Overlay.INFO) }, archiveProgramme = archiveProgramme, showNumbers = appearance.showChannelNumbers,
            showLogos = appearance.showChannelLogos, onArchive = onArchive?.let { watch -> { queue, index, programme ->
                watch(queue, index, programme); show(Overlay.INFO)
            } })
        if (guide && liveTarget != null) PlayerGuidePanel(liveTarget, onSelect = { index ->
            onSelectLive(liveTarget.queue, index); show(Overlay.INFO)
        }, onClosed = { guide = false; show(Overlay.INFO) }, archiveProgramme = archiveProgramme, showNumbers = appearance.showChannelNumbers,
            showLogos = appearance.showChannelLogos, isFavorite = { row -> isFavorite && row.ref === liveTarget.ref },
            onArchive = onArchive?.let { watch -> { index, programme ->
                watch(liveTarget.queue, index, programme); show(Overlay.INFO)
            } })
        // A programme ending behind an open guide must not dismiss the user's modal navigation.
        LaunchedEffect(waiting, terminal) { if (waiting || terminal) picker = null }
        if (waiting || (!terminal && state.phase == PlayPhase.BUFFERING)) {
            val message = when (sessionState.stage) {
                ConnectionStage.RESOLVING -> stringResource(R.string.play_connecting)
                ConnectionStage.RETRY_WAIT -> stringResource(R.string.play_retrying, sessionState.attempt)
                else -> null
            }
            if (message == null) BufferingSpinner(Modifier.align(Alignment.Center))
            // No separate rectangular plate over a connecting/retrying stream.
            // A small text shadow keeps the status readable over a retained frame.
            else Text(message, Modifier.align(Alignment.Center).padding(18.dp),
                color = C.Text, fontSize = 18.sp, textAlign = TextAlign.Center,
                style = TextStyle(shadow = Shadow(Color.Black, Offset(1f, 1f), 3f)))
        }
        if (error) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.65f)), contentAlignment = Alignment.Center) {
                Column(Modifier.widthIn(max = 520.dp).background(C.Surface, RoundedCornerShape(12.dp)).padding(26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(stringResource(R.string.play_error), color = C.Text, fontSize = 23.sp)
                    Text(stringResource(when (state.error) {
                        PlayError.AUTHENTICATION -> R.string.play_auth_error
                        PlayError.NETWORK -> R.string.play_network_error
                        PlayError.INVALID_STREAM -> R.string.play_invalid_error
                        PlayError.DECODER -> R.string.play_decoder_error
                        else -> R.string.play_error
                    }), color = C.Secondary)
                    if (archive != null && onArchiveNeighbour != null &&
                        (archiveNeighbours.previous != null || archiveNeighbours.next != null)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            archiveNeighbours.previous?.let { entry ->
                                TvButton(stringResource(R.string.archive_previous), { onArchiveNeighbour(entry); show(Overlay.INFO) })
                            }
                            archiveNeighbours.next?.let { entry ->
                                TvButton(stringResource(R.string.archive_next), { onArchiveNeighbour(entry); show(Overlay.INFO) })
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TvButton(stringResource(R.string.play_retry), { session.retryNow(); show(Overlay.INFO) }, Modifier.focusRequester(controls))
                        if (onReturnLive != null) TvButton(stringResource(R.string.guide_return_live),
                            { if (onReturnLive.invoke()) show(Overlay.INFO) })
                        TvButton(stringResource(R.string.back), { back() })
                    }
                }
            }
        }
    }
}
