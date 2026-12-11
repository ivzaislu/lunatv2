package app.lunatv.player.playback

import android.app.Application
import android.view.SurfaceView
import app.lunatv.core.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackOwnerTest {
    private class Engine : PlaybackEngine {
        override val state = MutableStateFlow(PlaybackState())
        val streams = mutableListOf<String>()
        var releases = 0
        override fun attach(surface: SurfaceView?) = Unit
        override fun play(stream: PlayableStream, kind: PlaybackKind, preferences: PlaybackPreferences, startMs: Long) {
            streams.add(stream.url)
            state.value = PlaybackState(PlayPhase.PLAYING, kind, playbackExpected = true,
                positionMs = startMs, durationMs = if (kind == PlaybackKind.ARCHIVE) 120_000L else null,
                seekable = kind == PlaybackKind.ARCHIVE)
        }
        override fun pause() = Unit
        override fun resume() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun refreshState() = Unit
        override fun stop() { state.value = PlaybackState() }
        override fun release() { releases++; stop() }
    }

    private fun row(i: Int, generation: String = "g") =
        PlaylistListing(PlaylistRef("source", generation, i, "id$i"), "Channel $i", null, "group")

    @Test fun visibilityRebasesActiveQueueWithoutRestartAndStopsIfCurrentHidden() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = Engine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val owner = PlaybackOwner(session) { _, _ -> }
        val base = PlaylistIndex.build("source", "g", (0..3).map {
            PlaylistSeed(it, "Channel $it", "Group", null, "tvg-$it", "key-$it")
        })
        val catalog = app.lunatv.player.data.CatalogSource("source", "TV", "g", 4)
        val initial = LiveQueueVisibility(listOf(catalog), emptyMap()).updated(emptyMap())
        val refs = base.snapshotRows().map { it.ref }
        val queue = LiveZap(base.snapshotRows(), "TV", {
            PlayableStream("https://example.test/live/" + it.ordinal)
        }, groups = base.groups, sourceIndex = base, visibility = initial)
        try {
            val first = queue.launch(1, PlaybackPreferences())!!
            owner.open(first, PlaybackMode.FULLSCREEN)
            runCurrent()
            val hidden = PlaylistGroupPolicy().setChannelVisible(refs[0].stableId, false)
            val policy = initial.updated(mapOf("source" to hidden))
            owner.applyVisibility(first, queue.reproject(base.withGroups(hidden), policy, refs[1]))
            val refreshed = requireNotNull(owner.launch)
            assertSame(first.request, refreshed.request)
            assertEquals(1, engine.streams.size)
            assertEquals(0, refreshed.liveTarget!!.index)
            assertEquals(listOf(1, 2, 3), refreshed.liveTarget!!.queue.rows.map { it.ref.ordinal })
            owner.applyVisibility(first, null)
            assertSame(refreshed, owner.launch)
            // Re-enable from original catalogue, not the already filtered queue.
            owner.applyVisibility(refreshed, refreshed.liveTarget!!.queue.reproject(base, initial, refs[1]))
            val restored = requireNotNull(owner.launch)
            assertEquals(4, restored.liveTarget!!.queue.rows.size)
            assertEquals(1, engine.streams.size)
            val hideCurrent = hidden.setChannelVisible(refs[1].stableId, false)
            owner.applyVisibility(restored, restored.liveTarget!!.queue.reproject(base.withGroups(hideCurrent),
                initial.updated(mapOf("source" to hideCurrent)), refs[1]))
            assertNull(owner.launch)
            assertEquals(PlayPhase.IDLE, engine.state.value.phase)
        } finally { owner.release() }
    }

    @Test fun favoritesReprojectionNeverExpandsToOrdinaryChannels() {
        val base = PlaylistIndex.build("source", "g", (0..4).map {
            PlaylistSeed(it, "Channel $it", "Group", null, "tvg-$it", "key-$it")
        })
        val rows = base.snapshotRows()
        val saved = listOf(rows[3], rows[1], rows[4])
        val catalog = app.lunatv.player.data.CatalogSource("source", "TV", "g", 5)
        val visibility = LiveQueueVisibility(listOf(catalog), emptyMap(), useGroups = false,
            favoriteOrder = saved.map(LibraryKey::live)).updated(emptyMap())
        val queue = LiveZap(saved, "TV", { PlayableStream("https://example.test/live") }, visibility = visibility)
        val hidden = PlaylistGroupPolicy().setChannelVisible(rows[3].ref.stableId, false)
        val target = queue.reproject(base.withGroups(hidden), visibility.updated(mapOf("source" to hidden)), rows[1].ref)!!
        assertEquals(listOf(1, 4), target.queue.rows.map { it.ref.ordinal })
        val restored = target.queue.reproject(base, visibility, rows[1].ref)!!
        assertEquals(listOf(3, 1, 4), restored.queue.rows.map { it.ref.ordinal })
        assertNull(queue.reproject(base.withGroups(hidden), visibility.updated(mapOf("source" to hidden)), rows[3].ref))
    }

    @Test fun fullscreenLiveReturnsFromBackgroundWithoutLosingChannelOrQueue() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = Engine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val owner = PlaybackOwner(session) { _, _ -> }
        var resolves = 0
        val queue = LiveZap(listOf(row(0), row(1)), "TV", {
            resolves++
            PlayableStream("https://example.test/live/" + it.ordinal)
        })
        try {
            val launch = queue.launch(1, PlaybackPreferences())!!
            owner.open(launch, PlaybackMode.FULLSCREEN)
            runCurrent()
            assertEquals(1, resolves)
            owner.suspendForBackground()
            owner.suspendForBackground()
            advanceTimeBy(30000); runCurrent()
            assertEquals(1, resolves)
            assertEquals(PlayPhase.IDLE, engine.state.value.phase)
            assertSame(launch, owner.launch)
            assertEquals(PlaybackMode.FULLSCREEN, owner.mode)
            owner.resumeFromBackground()
            owner.resumeFromBackground()
            runCurrent()
            assertEquals(2, resolves)
            assertSame(queue, owner.launch?.liveTarget?.queue)
            assertEquals("id1", owner.launch?.liveTarget?.ref?.stableId)
            assertEquals(PlayPhase.PLAYING, engine.state.value.phase)
            owner.suspendForBackground()
            owner.stop()
            owner.resumeFromBackground()
            runCurrent()
            assertEquals(2, resolves)
            assertNull(owner.launch)
        } finally { owner.release() }
    }

    @Test fun episodeQueueAdvancesOnlyOnNaturalEndAndStopsAtSeasonBoundary() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = Engine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val owner = PlaybackOwner(session) { _, _ -> }
        val series = VodKey("source", MediaKind.SERIES, "series")
        fun episode(season: Int, number: Int) = VodItem(
            VodKey("source", MediaKind.EPISODE, "$season:$number"), "Episode $number",
            parentSeriesId = series.mediaId, season = season, episode = number)
        val first = episode(1, 1)
        val second = episode(1, 2)
        val requests = mutableListOf<Int>()
        val repo = object : PlayableVodRepository {
            override val sourceId = series.sourceId
            override suspend fun categories(kind: MediaKind) = emptyList<VodCategory>()
            override suspend fun page(kind: MediaKind, categoryId: String?, cursor: PageCursor?) = VodPage(emptyList())
            override suspend fun details(key: VodKey): VodItem = error("not needed")
            override suspend fun seasons(series: VodKey) = listOf(VodSeason(1), VodSeason(2))
            override suspend fun episodes(series: VodKey, season: Int, cursor: PageCursor?): VodPage {
                requests += season
                return VodPage(if (season == 1) listOf(first, second) else listOf(episode(2, 1)))
            }
            override suspend fun resolve(key: VodKey) = PlayableStream("https://example.test/" + key.mediaId)
        }
        val started = mutableListOf<VodKey>()
        val queue = SeriesPlaybackQueue(repo, "Source", dispatcher) { started += it.key }
        val prefs = PlaybackPreferences()
        try {
            val launch = queue.launch(first, prefs)
            owner.open(launch, PlaybackMode.FULLSCREEN)
            runCurrent()
            assertFalse(owner.advanceSeries(launch, prefs))
            assertTrue(requests.isEmpty())
            engine.state.value = engine.state.value.copy(phase = PlayPhase.ENDED, playbackExpected = false)
            advanceTimeBy(300); runCurrent()
            assertTrue(owner.advanceSeries(launch, prefs))
            runCurrent()
            val next = owner.launch!!
            assertEquals(second.key, next.seriesTarget?.item?.key)
            assertFalse(owner.advanceSeries(launch, prefs))
            engine.state.value = engine.state.value.copy(phase = PlayPhase.ENDED, playbackExpected = false)
            advanceTimeBy(300); runCurrent()
            assertFalse(owner.advanceSeries(next, prefs))
            assertEquals(listOf(1, 1), requests)
            assertEquals(listOf(first.key, second.key), started)
            assertEquals(2, engine.streams.size)
            owner.stop()
            assertFalse(owner.advanceSeries(next, prefs))
        } finally { owner.release() }
    }

    @Test fun indexedQueueReusesGroupRowsAndRejectsStaleReferences() {
        val index = PlaylistIndex.build("source", "g", (0..5).map {
            PlaylistSeed(it, "Channel $it", if (it % 2 == 0) "A" else "B", null, "id-$it", "key-$it")
        })
        val all = index.snapshotRows()
        val queue = LiveZap(all, "Source", { error("No playback") }, groups = index.groups, sourceIndex = index)
        val group = index.groups.first().id
        val selected = requireNotNull(queue.forGroup(group))
        assertSame(index.filtered(group, CatalogQuery()), selected.rows)
        assertSame(all, selected.sourceRows)
        assertSame(selected, selected.forGroup(group))
        assertSame(all, selected.forGroup(null)?.rows)
        assertEquals(2, selected.positionOf(all[4].ref))
        assertEquals(-1, selected.positionOf(all[3].ref))
        assertEquals(-1, selected.positionOf(PlaylistRef("source", "old", 4, all[4].ref.stableId)))
    }

    @Test fun combinedQueueAllowsCrossPlaylistGroupSelectionButNotForeignQueue() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = Engine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val owner = PlaybackOwner(session) { _, _ -> }
        val first = row(0)
        val second = PlaylistListing(PlaylistRef("other", "g2", 0, "other0"), "Other", null, "other-group")
        val rows = listOf(first, second)
        val selected = mutableListOf<PlaylistRef>()
        val queue = LiveZap(rows, "First", { PlayableStream("https://test.example/" + it.sourceId) },
            groups = listOf(PlaylistGroup("group", "Group", 1), PlaylistGroup("other-group", "Other", 1)),
            sourceNames = mapOf("source" to "First", "other" to "Second"), onRefSelected = { selected.add(it) })
        val prefs = PlaybackPreferences()
        try {
            owner.open(queue.launch(0, prefs)!!, PlaybackMode.FULLSCREEN)
            runCurrent()
            assertTrue(owner.selectLive(queue.forGroup("other-group")!!, 0, prefs))
            runCurrent()
            assertSame(second.ref, owner.launch!!.liveTarget!!.ref)
            assertEquals("Second", owner.launch!!.info!!.sourceName)
            assertEquals(listOf(first.ref, second.ref), selected)
            val foreign = LiveZap(listOf(first), "First", { error("Unrelated queue") })
            assertFalse(owner.selectLive(foreign, 0, prefs))
            assertTrue(owner.selectLive(queue, 0, prefs))
            runCurrent()
            assertSame(first.ref, owner.launch!!.liveTarget!!.ref)
        } finally { owner.release() }
    }

    @Test fun archiveLifecycleFlushesLatestCheckpointAndRejectsStaleProgrammeSelection() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = Engine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val history = mutableListOf<Pair<ArchiveHistoryItem, WatchProgress>>()
        val liveHistory = mutableListOf<LibraryKey>()
        val owner = PlaybackOwner(session, nowMs = { testScheduler.currentTime },
            recordArchive = { item, progress -> history.add(item to progress) }) { item, _ -> liveHistory.add(item.key) }
        val channel = row(0)
        val other = row(1)
        val queue = LiveZap(listOf(channel, other), "Source", { PlayableStream("https://test.example/live") })
        val key = GuideChannelKey.live(channel)
        val first = GuideProgramme(key, "first", 1_000L, 301_000L, "First")
        val second = GuideProgramme(key, "second", 301_000L, 601_000L, "Second")
        val prefs = PlaybackPreferences()
        val offsets = mutableListOf<Long>()
        try {
            owner.open(queue.launch(0, prefs)!!, PlaybackMode.FULLSCREEN)
            runCurrent()
            owner.observe(session.state.value)
            val liveCount = liveHistory.size
            assertTrue(owner.selectArchive(queue, 0, first, prefs,
                segmentResolver = { _, _, offset ->
                    offsets.add(offset)
                    ResolvedArchiveSegment(PlayableStream("https://test.example/first"), true)
                }) { _, _ -> error("Segment resolver must be used") })
            runCurrent()
            owner.observe(session.state.value)
            session.seekTo(180_000L)
            runCurrent()
            assertEquals(listOf(0L, 180_000L), offsets)
            engine.state.value = engine.state.value.copy(positionMs = 25_000L)
            advanceTimeBy(300); runCurrent()
            // Intentionally do not deliver this sample via owner.observe.
            val before = owner.launch
            assertFalse(owner.selectArchive(queue, 1, first, prefs) { _, _ -> error("Wrong channel") })
            val stale = LiveZap(listOf(row(0, "old")), "Source", { error("Stale generation") })
            assertFalse(owner.selectArchive(stale, 0, first, prefs) { _, _ -> error("Stale generation") })
            assertSame(before, owner.launch)
            assertTrue(owner.selectArchive(queue, 0, second, prefs) { _, _ -> PlayableStream("https://test.example/second") })
            runCurrent()
            assertEquals(205_000L, history.last { it.first.key.programmeId == "first" }.second.positionMs)
            owner.observe(session.state.value)
            engine.state.value = engine.state.value.copy(positionMs = 40_000L)
            advanceTimeBy(300); runCurrent()
            assertEquals(liveCount, liveHistory.size)
            assertTrue(owner.returnToLive(prefs))
            runCurrent()
            assertEquals(40_000L, history.last { it.first.key.programmeId == "second" }.second.positionMs)
            assertEquals(PlaybackKind.LIVE, session.state.value.playback.kind)
            assertEquals(0L, session.state.value.archiveOffsetMs)
            assertEquals(PlaybackMode.FULLSCREEN, owner.mode)
            assertSame(session, owner.session)
        } finally { owner.release() }
        assertEquals(1, engine.releases)
    }

    @Test fun archiveUsesSameSessionAndReturningToSameChannelActuallyReconnects() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = Engine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val saved = mutableListOf<LibraryKey>()
        val owner = PlaybackOwner(session, nowMs = { testScheduler.currentTime }) { item, _ -> saved.add(item.key) }
        val channel = row(0)
        val queue = LiveZap(listOf(channel), "Source", { PlayableStream("https://test.example/live") })
        val programme = GuideProgramme(GuideChannelKey.live(channel), "past", 1000, 2000, "Past")
        val prefs = PlaybackPreferences()
        try {
            owner.open(queue.launch(0, prefs)!!, PlaybackMode.FULLSCREEN)
            runCurrent()
            owner.observe(session.state.value)
            val historyCount = saved.size
            assertTrue(owner.selectArchive(queue, 0, programme, prefs) { _, _ ->
                PlayableStream("https://test.example/archive")
            })
            runCurrent()
            assertEquals(PlaybackKind.ARCHIVE, session.state.value.playback.kind)
            assertFalse(owner.returnToPreview())
            assertFalse(owner.zap(1, prefs))
            owner.observe(session.state.value)
            assertEquals(historyCount, saved.size)
            assertTrue(owner.returnToLive(prefs))
            runCurrent()
            assertEquals(PlaybackKind.LIVE, session.state.value.playback.kind)
            assertEquals(listOf("https://test.example/live", "https://test.example/archive",
                "https://test.example/live"), engine.streams)
        } finally { owner.release() }
    }

    @Test fun promotionDoesNotReconnectAndPreviewDoesNotRecordHistory() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = Engine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val saved = mutableListOf<LibraryKey>()
        val selected = mutableListOf<String>()
        val owner = PlaybackOwner(session, nowMs = { testScheduler.currentTime }) { item, _ -> saved.add(item.key) }
        val queue = LiveZap(listOf(row(0), row(1)), "Source", { ref -> PlayableStream("https://test.example/${ref.ordinal}") },
            { selected.add(it) })
        try {
            owner.open(queue.launch(0, PlaybackPreferences())!!, PlaybackMode.PREVIEW)
            runCurrent()
            owner.observe(session.state.value)
            assertTrue(saved.isEmpty())
            owner.promote()
            runCurrent()
            assertEquals(PlaybackMode.FULLSCREEN, owner.mode)
            assertEquals(listOf("https://test.example/0"), engine.streams)
            assertEquals(listOf("id0"), saved.map { it.mediaId })
            assertTrue(owner.zap(1, PlaybackPreferences()))
            runCurrent()
            owner.observe(session.state.value)
            assertFalse(owner.zap(1, PlaybackPreferences()))
            assertEquals(listOf("https://test.example/0", "https://test.example/1"), engine.streams)
            assertEquals(listOf("id0", "id1"), saved.map { it.mediaId })
            assertEquals(listOf("id0", "id1"), selected)
            owner.stop()
            assertNull(owner.mode)
            assertNull(owner.launch)
        } finally { owner.release() }
        assertEquals(1, engine.releases)
    }

    @Test fun lastChannelTogglesAndZapCrossesOldPageBoundary() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = Engine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val owner = PlaybackOwner(session, nowMs = { testScheduler.currentTime }) { _, _ -> }
        val queue = LiveZap((0..100).map { row(it) }, "Source",
            { ref -> PlayableStream("https://test.example/${ref.ordinal}") })
        try {
            owner.open(queue.launch(49, PlaybackPreferences())!!, PlaybackMode.FULLSCREEN)
            runCurrent()
            assertTrue(owner.zap(1, PlaybackPreferences()))
            runCurrent()
            assertEquals(50, owner.launch?.liveTarget?.index)
            assertTrue(owner.lastLive(PlaybackPreferences()))
            runCurrent()
            assertEquals(49, owner.launch?.liveTarget?.index)
            assertTrue(owner.lastLive(PlaybackPreferences()))
            runCurrent()
            assertEquals(50, owner.launch?.liveTarget?.index)
            assertTrue(owner.selectLive(100, PlaybackPreferences()))
            runCurrent()
            assertFalse(owner.zap(1, PlaybackPreferences()))
            assertEquals(50, queue.nearby(100).size)
            assertEquals(listOf(49, 50, 49, 50, 100).map { "https://test.example/$it" }, engine.streams)
        } finally { owner.release() }
    }

    @Test fun switchingToAnotherGroupRebuildsZapAndKeepsPreviousChannel() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = Engine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val owner = PlaybackOwner(session, nowMs = { testScheduler.currentTime }) { _, _ -> }
        val rows = (0..3).map { i ->
            PlaylistListing(PlaylistRef("source", "g", i, "id$i"), "Channel $i", null, if (i < 2) "a" else "b")
        }
        val queue = LiveZap(rows.take(2), "Source", { ref -> PlayableStream("https://test.example/${ref.ordinal}") },
            groups = listOf(PlaylistGroup("a", "A", 2), PlaylistGroup("b", "B", 2)), sourceRows = rows, groupId = "a")
        try {
            owner.open(queue.launch(0, PlaybackPreferences())!!, PlaybackMode.FULLSCREEN)
            runCurrent()
            assertTrue(owner.selectLive(queue.forGroup("a")!!, 0, PlaybackPreferences()))
            runCurrent()
            assertEquals(1, engine.streams.size)
            assertTrue(owner.selectLive(queue.forGroup("b")!!, 0, PlaybackPreferences()))
            runCurrent()
            assertEquals("id2", owner.launch?.liveTarget?.ref?.stableId)
            assertTrue(owner.zap(1, PlaybackPreferences()))
            runCurrent()
            assertEquals("id3", owner.launch?.liveTarget?.ref?.stableId)
            assertTrue(owner.lastLive(PlaybackPreferences()))
            runCurrent()
            assertEquals("id2", owner.launch?.liveTarget?.ref?.stableId)
            assertNull(queue.forGroup("missing"))
        } finally { owner.release() }
    }

    @Test fun generationChangeDoesNotPromoteStaleStream() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = Engine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val owner = PlaybackOwner(session, nowMs = { testScheduler.currentTime }) { _, _ -> }
        fun launch(generation: String) = LiveZap(listOf(row(0, generation)), "Source",
            { ref -> PlayableStream("https://test.example/${ref.generation}") }).launch(0, PlaybackPreferences())!!
        try {
            owner.open(launch("old"), PlaybackMode.PREVIEW)
            runCurrent()
            owner.open(launch("new"), PlaybackMode.FULLSCREEN)
            runCurrent()
            assertEquals(listOf("https://test.example/old", "https://test.example/new"), engine.streams)
        } finally { owner.release() }
    }
    @Test fun backToPreviewKeepsLatestLiveSessionAndCanPromoteAgainWithoutReconnect() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = Engine()
        val session = PlaybackSession(engine, dispatcher, dispatcher)
        val saved = mutableListOf<LibraryKey>()
        val owner = PlaybackOwner(session, nowMs = { testScheduler.currentTime }) { item, _ -> saved.add(item.key) }
        val queue = LiveZap(listOf(row(0), row(1)), "Source",
            { ref -> PlayableStream("https://test.example/${ref.ordinal}") })
        try {
            owner.open(queue.launch(0, PlaybackPreferences())!!, PlaybackMode.PREVIEW)
            runCurrent()
            owner.promote()
            runCurrent()
            assertTrue(owner.zap(1, PlaybackPreferences()))
            runCurrent()
            owner.observe(session.state.value)
            val playing = owner.launch
            assertTrue(owner.returnToPreview())
            runCurrent()
            assertSame(playing, owner.launch)
            assertEquals(PlaybackMode.PREVIEW, owner.mode)
            assertEquals("id1", owner.launch?.liveTarget?.ref?.stableId)
            assertEquals(PlayPhase.PLAYING, engine.state.value.phase)
            val historyCount = saved.size
            owner.observe(session.state.value)
            assertEquals(historyCount, saved.size)
            assertEquals(listOf("https://test.example/0", "https://test.example/1"), engine.streams)
            assertFalse(owner.returnToPreview())
            owner.promote()
            runCurrent()
            assertEquals(PlaybackMode.FULLSCREEN, owner.mode)
            assertEquals(2, engine.streams.size)
            assertTrue(owner.returnToPreview())
            owner.closePreview()
            assertNull(owner.mode)
            assertNull(owner.launch)
        } finally { owner.release() }
    }
}
