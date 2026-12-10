package app.lunatv.player.playback

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.lunatv.core.*
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class PlaybackMode { PREVIEW, FULLSCREEN }

/** Single main-thread playback owner across catalog and fullscreen. Preview never records history. */
internal class PlaybackOwner(val session: PlaybackSession,
    private val nowMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    private val recordArchive: (ArchiveHistoryItem, WatchProgress) -> Unit = { _, _ -> },
    private val record: (LibraryItem, WatchProgress) -> Unit) {
    var launch by mutableStateOf<PlaybackLaunch?>(null)
        private set
    var mode by mutableStateOf<PlaybackMode?>(null)
        private set
    private var tracker: HistoryTracker? = null
    private var archiveTracker: ArchiveHistoryTracker? = null
    var previousLive by mutableStateOf<LiveTarget?>(null)
        private set

    fun open(value: PlaybackLaunch, destination: PlaybackMode) {
        require(destination != PlaybackMode.PREVIEW || value.request.kind == PlaybackKind.LIVE)
        val current = launch
        val oldTarget = current?.liveTarget
        val newTarget = value.liveTarget
        if (destination == PlaybackMode.FULLSCREEN && mode == PlaybackMode.FULLSCREEN &&
            current?.request?.kind == PlaybackKind.LIVE && value.request.kind == PlaybackKind.LIVE &&
            oldTarget != null && newTarget != null && !oldTarget.sameChannel(newTarget)) previousLive = oldTarget
        val reusable = mode == PlaybackMode.PREVIEW && current?.request?.kind == PlaybackKind.LIVE &&
            value.request.kind == PlaybackKind.LIVE && current.liveTarget?.sameChannel(value.liveTarget) == true &&
            session.state.value.stage != ConnectionStage.FINISHED
        if (!reusable) {
            flushHistory()
            flushArchive()
            session.start(value)
        }
        launch = value
        mode = destination
        if (destination == PlaybackMode.FULLSCREEN) {
            value.seriesTarget?.let { it.queue.started(it.item) }
            tracker = value.libraryItem?.let { item -> HistoryTracker(item) { record(item, it) } }
            archiveTracker = value.archiveProgramme?.let { programme ->
                val item = ArchiveHistoryItem.from(programme, value.info?.sourceName.orEmpty())
                ArchiveHistoryTracker(item) { recordArchive(item, it) }
            }
            observe(session.state.value)
        }
    }

    /** Only replace navigation, never the running request/history tracker.
     * If the playing channel is itself hidden, close it rather than keeping
     * an invisible channel as a zap target. A late result must not close a new launch. */
    internal fun applyVisibility(expected: PlaybackLaunch, target: LiveTarget?) {
        if (launch !== expected) return
        val current = expected.liveTarget ?: return
        if (target == null) { stop(); return }
        require(current.sameChannel(target))
        launch = expected.withLiveTarget(target)
    }

    internal fun invalidatePreviousVisibility(policies: Map<String, PlaylistGroupPolicy>) {
        val old = previousLive?.queue?.visibility ?: return
        if (old.updated(policies) != old) previousLive = null
    }

    fun observe(state: SessionState) {
        if (mode == PlaybackMode.FULLSCREEN) {
            val now = nowMs()
            tracker?.observe(state.playback, now)
            archiveTracker?.observe(state, now)
        }
    }
    fun promote() { if (mode == PlaybackMode.PREVIEW) launch?.let { open(it, PlaybackMode.FULLSCREEN) } }

    /** Return a live session to its existing catalog without reopening the stream.
     * The preview VideoHost will attach a new surface to the same engine. */
    fun returnToPreview(): Boolean {
        if (mode != PlaybackMode.FULLSCREEN || launch?.request?.kind != PlaybackKind.LIVE ||
            launch?.liveTarget == null || session.state.value.stage == ConnectionStage.FINISHED) return false
        tracker?.close()
        tracker = null
        mode = PlaybackMode.PREVIEW
        return true
    }
    fun zap(direction: Int, preferences: PlaybackPreferences): Boolean {
        if (mode != PlaybackMode.FULLSCREEN || launch?.request?.kind != PlaybackKind.LIVE) return false
        val next = launch?.liveTarget?.move(direction, preferences) ?: return false
        open(next, PlaybackMode.FULLSCREEN)
        return true
    }
    fun selectLive(index: Int, preferences: PlaybackPreferences): Boolean {
        if (mode != PlaybackMode.FULLSCREEN) return false
        val current = launch?.liveTarget ?: return false
        if (launch?.request?.kind == PlaybackKind.LIVE && current.index == index &&
            session.state.value.stage != ConnectionStage.FINISHED) return true
        val next = current.queue.launch(index, preferences) ?: return false
        open(next, PlaybackMode.FULLSCREEN)
        return true
    }
    fun selectLive(queue: LiveZap, index: Int, preferences: PlaybackPreferences): Boolean {
        if (mode != PlaybackMode.FULLSCREEN) return false
        val current = launch?.liveTarget ?: return false
        if (queue.visibility?.policies != current.queue.visibility?.policies) return false
        val row = queue.rows.getOrNull(index) ?: return false
        if (queue.sourceRows !== current.queue.sourceRows &&
            (row.ref.sourceId != current.ref.sourceId || row.ref.generation != current.ref.generation)) return false
        if (queue === current.queue) return selectLive(index, preferences)
        val next = queue.launch(index, preferences) ?: return false
        if (launch?.request?.kind == PlaybackKind.LIVE && current.sameChannel(next.liveTarget) &&
            session.state.value.stage != ConnectionStage.FINISHED) {
            // Change the navigation queue without restarting the current stream or history tracker.
            launch = next
        } else open(next, PlaybackMode.FULLSCREEN)
        return true
    }
    fun selectArchive(queue: LiveZap, index: Int, programme: GuideProgramme, preferences: PlaybackPreferences,
                      segmentResolver: (suspend (PlaylistRef, GuideProgramme, Long) -> ResolvedArchiveSegment)? = null,
                      resolveArchive: suspend (PlaylistRef, GuideProgramme) -> PlayableStream): Boolean {
        if (mode != PlaybackMode.FULLSCREEN) return false
        val current = launch?.liveTarget ?: return false
        if (queue.visibility?.policies != current.queue.visibility?.policies) return false
        val row = queue.rows.getOrNull(index) ?: return false
        if (queue.sourceRows !== current.queue.sourceRows &&
            (row.ref.sourceId != current.ref.sourceId || row.ref.generation != current.ref.generation)) return false
        val next = queue.archiveLaunch(index, programme, preferences, segmentResolver, resolveArchive = resolveArchive) ?: return false
        open(next, PlaybackMode.FULLSCREEN)
        return true
    }
    fun returnToLive(preferences: PlaybackPreferences): Boolean {
        if (launch?.request?.kind != PlaybackKind.ARCHIVE) return false
        val target = launch?.liveTarget ?: return false
        return selectLive(target.index, preferences)
    }
    fun lastLive(preferences: PlaybackPreferences): Boolean {
        if (mode != PlaybackMode.FULLSCREEN) return false
        val previous = previousLive ?: return false
        val next = previous.queue.launch(previous.index, preferences) ?: return false
        open(next, PlaybackMode.FULLSCREEN)
        return true
    }
    /** Natural end only; an async lookup must never reopen a player closed by Back. */
    suspend fun advanceSeries(expected: PlaybackLaunch, preferences: PlaybackPreferences): Boolean {
        fun ended() = mode == PlaybackMode.FULLSCREEN && launch === expected &&
            session.state.value.stage == ConnectionStage.FINISHED &&
            session.state.value.playback.phase == PlayPhase.ENDED
        if (!ended()) return false
        val target = expected.seriesTarget ?: return false
        val next = target.queue.next(target.item, preferences) ?: return false
        currentCoroutineContext().ensureActive()
        if (!ended()) return false
        open(next, PlaybackMode.FULLSCREEN)
        return true
    }

    /** Lifecycle exit is distinct from Back/Stop. Keep the existing fullscreen
     * live queue, but never keep its stream, retries or decoder running offscreen. */
    fun suspendForBackground() {
        if (mode == PlaybackMode.FULLSCREEN && launch?.liveTarget != null &&
            launch?.request?.kind == PlaybackKind.LIVE) {
            // Observe the last sample before stopping: the PLAYING history event
            // may not have reached the ordinary collector yet.
            observe(session.state.value)
            if (session.suspendLiveForBackground()) return
        }
        stop()
    }

    fun resumeFromBackground() {
        if (mode == PlaybackMode.FULLSCREEN && launch?.liveTarget != null &&
            launch?.request?.kind == PlaybackKind.LIVE) session.resumeLiveFromBackground()
    }

    fun closePreview() { if (mode == PlaybackMode.PREVIEW) stop() }
    // StateFlow delivery is asynchronous. A switch/Back can happen before the
    // history collector observes the most recent session sample.
    private fun flushArchive() {
        archiveTracker?.let {
            it.observe(session.state.value, nowMs())
            it.close()
        }
        archiveTracker = null
    }
    private fun flushHistory() {
        tracker?.let {
            it.observe(session.state.value.playback, nowMs())
            it.close()
        }
        tracker = null
    }
    fun stop() {
        flushHistory()
        flushArchive()
        mode = null
        launch = null
        previousLive = null
        session.stop()
    }
    fun release() { stop(); session.release() }
}
