package app.lunatv.player.data

import app.lunatv.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.withContext

/** EPG warm-pass identity excludes names and display order. */
internal fun List<CatalogSource>.bindingWarmSources(): List<CatalogSource> =
    map { it.copy(name = "") }.sortedBy { it.sourceId }

internal class EpgNowNext(val current: GuideProgramme?, val next: GuideProgramme?) {
    override fun toString() = "EpgNowNext(redacted)"
}

/** Read-only now/next queries never trigger networking or wait for the import mutex.
 * Auto refresh is scheduled while the host activity is STARTED. An in-flight import
 * is process-owned and continues independently of Activity or screen cancellation.
 */
internal class EpgService(
    private val reader: CatalogReader, private val cache: EpgCacheStore,
    private val preferences: Flow<GuidePreferences> = flowOf(GuidePreferences()),
    private val feeds: Flow<List<String>> = flowOf(emptyList()),
    private val mappings: Flow<Map<String, String>> = flowOf(emptyMap()),
    private val logoSettings: suspend () -> LiveLogoSettings? = { null }
) {
    val sources = reader.sources
    val progress = cache.progress
    val revision = cache.revision
    private val manualMutex = Mutex()
    private val mutableManualBusy = MutableStateFlow(false)
    val manualBusy = mutableManualBusy.asStateFlow()
    private val mutableManualResult = MutableStateFlow<GuideCacheStatus?>(null)
    val manualResult = mutableManualResult.asStateFlow()
    suspend fun globalCounts(): Pair<Long, Int>? = withContext(Dispatchers.IO) {
        val input = reader.globalGuideInput() ?: return@withContext null
        cache.counts(GLOBAL_EPG_SCOPE, input.fingerprint(null))
    }

    suspend fun matchingStats(): EpgMatchingReport? = withContext(Dispatchers.IO) {
        val global = reader.globalGuideInput() ?: return@withContext null
        val fingerprint = global.fingerprint(null)
        val snapshot = cache.snapshot(GLOBAL_EPG_SCOPE)?.takeIf { it.fingerprint == fingerprint }
            ?: return@withContext null
        val started = System.nanoTime()
        val now = System.currentTimeMillis()
        val overrides = mappings.first()
        val catalogs = sources.first()
        EpgDiagnostics.event(DiagnosticEvent.EPG_MATCH_START, DiagnosticField.CHANNELS to catalogs.sumOf { it.entries.toLong() })
        val results = ArrayList<EpgPlaylistMatching>()
        val coverage = cache.coverage(snapshot)
        for (source in catalogs) {
            currentCoroutineContext().ensureActive()
            val probe = reader.guideConfiguration(PlaylistRef(source.sourceId, source.generation, 0, "epg-source-probe"))
            if (probe?.shared != true) continue
            val index = reader.index(source)
            var stats = EpgMatchingStats()
            var page = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val rows = index.page(null, page++)
                if (rows.isEmpty()) break
                val input = reader.guideInput(rows.map { it.ref }) ?: throw CatalogChanged()
                if (!input.shared || input.fingerprint(null) != fingerprint) throw CatalogChanged()
                stats += cache.matchingStats(snapshot, rows.map(GuideChannelKey::live), input, overrides, now)
            }
            results.add(EpgPlaylistMatching(source, stats))
        }
        if (cache.snapshot(GLOBAL_EPG_SCOPE)?.generation != snapshot.generation ||
            reader.globalGuideInput()?.fingerprint(null) != fingerprint || sources.first() != catalogs ||
            mappings.first() != overrides) throw CatalogChanged()
        val total = results.fold(EpgMatchingStats()) { acc, item -> acc + item.stats }
        EpgDiagnostics.event(DiagnosticEvent.EPG_MATCH_DONE, DiagnosticField.CHANNELS to total.total.toLong(),
            DiagnosticField.MATCHED to total.matched.toLong(), DiagnosticField.UNMATCHED to total.unmatched.toLong(),
            DiagnosticField.WITH_PROGRAMME to total.withProgramme.toLong(), DiagnosticField.EXACT to total.exact.toLong(),
            DiagnosticField.FOLDED_ID to total.foldedId.toLong(), DiagnosticField.NAME to total.name.toLong(),
            DiagnosticField.MANUAL to total.manual.toLong(), DiagnosticField.RELAXED to total.relaxed.toLong(),
            DiagnosticField.WITH_ID to total.withId.toLong(), DiagnosticField.TEXT_ID to total.textualId.toLong(),
            DiagnosticField.ID_ALIAS to total.idAlias.toLong(), DiagnosticField.CACHE_HITS to total.cacheHits,
            DiagnosticField.CACHE_MISSES to total.cacheMisses, DiagnosticField.AMBIGUOUS to total.ambiguous.toLong(),
            DiagnosticField.INVALID_MANUAL to total.invalidManual.toLong(), DiagnosticField.NOW_MS to now,
            DiagnosticField.FIRST_MS to (coverage.firstMs ?: 0L), DiagnosticField.LAST_MS to (coverage.lastMs ?: 0L),
            DiagnosticField.ELAPSED_MS to ((System.nanoTime() - started) / 1_000_000L))
        EpgMatchingReport(results, coverage)
    }

    /** Inspect a small, fixed catalogue slice even when the filter finds no
     * results. The next page is the next catalogue slice, not the next 200 issues.
     * Searching by channel title happens before any EPG matching or coverage read.
     * No downloads are performed here. */
    suspend fun bindingIssues(source: CatalogSource, filter: EpgIssueFilter, query: String,
                              startPage: Int = 0): EpgIssuePage? = withContext(Dispatchers.IO) {
        require(startPage >= 0)
        val trace = EpgWorkTrace(EpgWorkKind.BINDINGS, 25)
        var processed = 0L
        var outcome = EpgWorkOutcome.SKIPPED
        try {
            trace.step(EpgWorkPhase.PREPARE, processed)
            val global = reader.globalGuideInput() ?: return@withContext null
            val fingerprint = global.fingerprint(null)
            val snapshot = cache.snapshot(GLOBAL_EPG_SCOPE)?.takeIf { it.fingerprint == fingerprint }
                ?: return@withContext null
            val overrides = mappings.first()
            if (source !in sources.first()) throw CatalogChanged()
            val index = reader.index(source)
            val pageSize = 25
            val needle = query.trim().take(120)
            // Search the existing immutable title index, not just the current page.
            // Retain at most one page plus a lookahead row; no catalogue-wide copy.
            val context = currentCoroutineContext()
            val window = if (needle.isEmpty()) index.page(null, startPage, pageSize)
                else index.snapshotRows().asSequence().filterIndexed { i, row ->
                    if (i % 128 == 0) context.ensureActive()
                    row.title.contains(needle, ignoreCase = true)
                }.drop((startPage.toLong() * pageSize).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                    .take(pageSize + 1).toList()
            val candidates = window.take(pageSize)
            val found = ArrayList<EpgBindingIssue>(candidates.size)
            val now = GuideTimeline.halfHourStart(System.currentTimeMillis())
            // The issue manager describes the current grid window. The separate
            // full matching audit still reports its original 24-hour coverage.
            // Release the database between small groups, even on a cold binding cache.
            for (batch in candidates.chunked(5)) {
                currentCoroutineContext().ensureActive()
                val input = reader.guideInput(batch.map { it.ref }) ?: return@withContext null
                if (!input.shared) return@withContext null
                if (input.fingerprint(null) != fingerprint) throw CatalogChanged()
                trace.step(EpgWorkPhase.SQL, processed)
                cache.matchingStats(snapshot, batch.map(GuideChannelKey::live), input, overrides, now,
                    coverageMs = GuideTimeline.WINDOW_MS) { i, match, available ->
                    if (filter.accepts(match, available)) found.add(EpgBindingIssue(batch[i], match, available))
                }
                processed += batch.size
                kotlinx.coroutines.yield()
            }
            if (cache.snapshot(GLOBAL_EPG_SCOPE)?.generation != snapshot.generation ||
                reader.globalGuideInput()?.fingerprint(null) != fingerprint || source !in sources.first() ||
                mappings.first() != overrides) throw CatalogChanged()
            val next = (startPage + 1).takeIf {
                if (needle.isEmpty()) candidates.size == pageSize && index.page(null, it, pageSize).isNotEmpty()
                else window.size > pageSize
            }
            outcome = EpgWorkOutcome.COMPLETE
            EpgIssuePage(found, next, candidates.size)
        } catch (e: CancellationException) {
            outcome = EpgWorkOutcome.CANCELED
            throw e
        } catch (e: CatalogChanged) {
            outcome = EpgWorkOutcome.CHANGED
            throw e
        } catch (e: Exception) {
            outcome = EpgWorkOutcome.FAILED
            throw e
        } finally { trace.finish(outcome, processed) }
    }

    /** Metadata-only lookup of a current, shared-guide channel. */
    suspend fun bindingRow(source: CatalogSource, stableId: String): PlaylistListing? = withContext(Dispatchers.IO) {
        if (source !in sources.first()) return@withContext null
        val row = reader.index(source).find(stableId) ?: return@withContext null
        row.takeIf { reader.guideInput(listOf(row.ref))?.shared == true }
    }

    suspend fun channelIcon(ref: PlaylistRef): String? = withContext(Dispatchers.IO) {
        val input = reader.guideInput(listOf(ref)) ?: return@withContext null
        val key = GuideChannelKey(ref.sourceId, ref.stableId)
        val override = if (input.shared) mappings.first()[key.mediaId] else null
        reader.prepareGuideSnapshot(cache, ref, input)
        val icon = cache.channelIcon(input.scope(ref), input.fingerprint(ref), input.ids[key], input.names[key].orEmpty(), override,
            input.shared, input.selectedScopes)
        if (!reader.guideStillCurrent(ref, input)) null else icon
    }

    suspend fun channelMetadata(ref: PlaylistRef): Pair<String?, List<String>>? = withContext(Dispatchers.IO) {
        val input = reader.guideInput(listOf(ref)) ?: return@withContext null
        val key = GuideChannelKey(ref.sourceId, ref.stableId)
        input.ids[key] to input.names[key].orEmpty()
    }

    suspend fun bindingStatus(row: PlaylistListing): EpgBindingIssue? = withContext(Dispatchers.IO) {
        val input = reader.guideInput(listOf(row.ref))?.takeIf { it.shared } ?: return@withContext null
        val snapshot = cache.snapshot(GLOBAL_EPG_SCOPE)?.takeIf { it.fingerprint == input.fingerprint(null) }
            ?: return@withContext null
        var issue: EpgBindingIssue? = null
        val now = GuideTimeline.halfHourStart(System.currentTimeMillis())
        cache.matchingStats(snapshot, listOf(GuideChannelKey.live(row)), input, mappings.first(), now,
            coverageMs = GuideTimeline.WINDOW_MS) { _, match, available ->
            issue = EpgBindingIssue(row, match, available)
        }
        issue.takeIf { reader.guideStillCurrent(row.ref, input) }
    }

    suspend fun searchChannels(query: String, ref: PlaylistRef? = null): List<EpgChannelChoice> = withContext(Dispatchers.IO) {
        val input = if (ref == null) reader.globalGuideInput()
            else reader.guideConfiguration(ref)?.takeIf { it.shared }
        if (input == null) return@withContext emptyList()
        val hosts = input.urls.associate { epgFeedScope(it) to guideFeedHost(it) }
        val choices = cache.searchChannels(GLOBAL_EPG_SCOPE, input.fingerprint(null), query, input.selectedScopes)
        if (ref != null && !reader.guideStillCurrent(ref, input)) return@withContext emptyList()
        choices.map { choice ->
            val host = hosts[choice.feedScope]
            EpgChannelChoice(choice.channelId, if (host == null) choice.label else "${choice.label} · $host", choice.feedScope)
        }
    }

    suspend fun refresh(source: CatalogSource): GuideCacheStatus =
        XmltvGuideRepository(reader, emptyList(), cache, preferences = { preferences.first() })
            .refreshSource(source, force = true)

    suspend fun feedUpdates(): Map<String, Long> = withContext(Dispatchers.IO) {
        reader.globalFeedConfiguration().saved.mapNotNull { url ->
            val scope = epgFeedScope(url)
            cache.snapshot(scope)?.takeIf { it.fingerprint == scope }?.let { url to it.loadedMs }
        }.toMap()
    }

    suspend fun refreshFeed(url: String): GuideCacheStatus {
        if (url !in reader.globalFeedConfiguration().active) return GuideCacheStatus.NO_SOURCE
        return XmltvGuideRepository(reader, emptyList(), cache, preferences = { preferences.first() })
            .refreshGlobal(force = true, onlyUrl = url)
    }

    /** Publish only active members using existing snapshots; never download here.
     * Disabled snapshots remain reusable and count against the existing budget. */
    suspend fun reconcileSavedFeeds() = withContext(Dispatchers.IO) {
        val trace = EpgWorkTrace(EpgWorkKind.RECONCILE)
        var outcome = EpgWorkOutcome.COMPLETE
        try {
            trace.step(EpgWorkPhase.WAIT_MUTEX, 0)
            cache.mutex.withLock {
                trace.step(EpgWorkPhase.SQL, 0)
                val config = reader.globalFeedConfiguration()
                if (config.saved.isEmpty()) {
                    cache.clearUnusedGlobal()
                    return@withLock
                }
                val keep = config.saved.map(::epgFeedScope).toSet()
                cache.pruneFeeds(keep)
                if (config.active.isEmpty()) {
                    cache.clearGlobalManifest()
                    return@withLock
                }
                val input = GuideInput(config.active, 0, emptyMap(), shared = true)
                val fingerprint = input.fingerprint(null)
                if (cache.snapshot(GLOBAL_EPG_SCOPE)?.fingerprint == fingerprint) return@withLock
                val now = GuideTimeline.halfHourStart(System.currentTimeMillis()).coerceAtLeast(0)
                val ready = config.active.mapIndexedNotNull { index, url ->
                    val scope = epgFeedScope(url)
                    cache.snapshot(scope)?.takeIf { it.covers(scope, now, now + GuideTimeline.WINDOW_MS) }?.let { index to it }
                }
                if (reader.globalFeedConfiguration() != config) {
                    outcome = EpgWorkOutcome.CHANGED
                    return@withLock
                }
                if (ready.isEmpty()) cache.clearGlobalManifest()
                else {
                    val context = currentCoroutineContext()
                    cache.publishManifest(fingerprint, ready) { context.ensureActive() }
                }
            }
        } catch (e: CancellationException) {
            outcome = EpgWorkOutcome.CANCELED
            throw e
        } catch (e: Exception) {
            outcome = EpgWorkOutcome.FAILED
            throw e
        } finally { trace.finish(outcome, 0) }
    }

    suspend fun refreshSavedFeeds(): GuideCacheStatus =
        XmltvGuideRepository(reader, emptyList(), cache, preferences = { preferences.first() })
            .refreshGlobal(force = true)

    suspend fun refreshAll(): GuideCacheStatus {
        if (!manualMutex.tryLock()) return GuideCacheStatus.UPDATING
        mutableManualBusy.value = true
        mutableManualResult.value = null
        try {
            EpgDiagnostics.event(DiagnosticEvent.EPG_MANUAL_REQUEST)
            val repo = XmltvGuideRepository(reader, emptyList(), cache, preferences = { preferences.first() })
            var result = if (reader.globalGuideInput() != null) repo.refreshGlobal(force = true) else GuideCacheStatus.NO_SOURCE
            for (source in sources.first()) {
                val input = reader.guideConfiguration(PlaylistRef(source.sourceId, source.generation, 0, "epg-source-probe"))
                if (input?.shared != false) continue
                val status = repo.refreshSource(source, force = true)
                if (status == GuideCacheStatus.STALE || result != GuideCacheStatus.STALE && status == GuideCacheStatus.READY)
                    result = status
            }
            mutableManualResult.value = result
            return result
        } finally {
            mutableManualBusy.value = false
            manualMutex.unlock()
        }
    }

    suspend fun lastUpdated(): Long? = withContext(Dispatchers.IO) {
        val input = reader.globalGuideInput()
        if (input != null) cache.snapshot(GLOBAL_EPG_SCOPE)?.takeIf { it.fingerprint == input.fingerprint(null) }?.loadedMs
        else sources.first().mapNotNull { lastUpdated(it) }.maxOrNull()
    }

    suspend fun clearCache(source: String? = null) = withContext(Dispatchers.IO) {
        require(manualMutex.tryLock()) { "Guide refresh in progress" }
        mutableManualBusy.value = true
        try {
            reader.clearNativeGuide(source)
            cache.mutex.withLock { cache.clear(source) }
            mutableManualResult.value = null
            EpgDiagnostics.event(DiagnosticEvent.EPG_CACHE_CLEAR)
        } finally {
            mutableManualBusy.value = false
            manualMutex.unlock()
        }
    }

    suspend fun lastUpdated(source: CatalogSource): Long? = withContext(Dispatchers.IO) {
        val ref = PlaylistRef(source.sourceId, source.generation, 0, "epg-source-probe")
        val input = reader.guideConfiguration(ref) ?: return@withContext null
        reader.prepareGuideSnapshot(cache, ref, input)
        cache.snapshot(input.scope(ref))?.takeIf { it.fingerprint == input.fingerprint(ref) }?.loadedMs
    }

    suspend fun nowNext(ref: PlaylistRef, now: Long = System.currentTimeMillis(), warmNative: Boolean = false): EpgNowNext? =
        withContext(Dispatchers.IO) {
            val input = try { reader.guideInput(listOf(ref)) }
            catch (_: CatalogChanged) { return@withContext null }
            if (input == null) {
                if (!reader.allowsNativeGuideFallback(ref)) return@withContext null
                val schedule = try { reader.nativeNowNext(ref, GuideWindow(now, now + 2 * 3600000L), warmNative) }
                    catch (_: CatalogChanged) { null } ?: return@withContext null
                val current = GuidePolicy.current(schedule, now)
                val next = GuidePolicy.next(schedule, now)
                return@withContext if (current == null && next == null) null else EpgNowNext(current, next)
            }
            val key = GuideChannelKey(ref.sourceId, ref.stableId)
            val id = input.ids[key]
            val manual = if (input.shared) mappings.first()[key.mediaId] else null
            if (!input.shared && id == null) return@withContext null
            val fingerprint = input.fingerprint(ref)
            reader.prepareGuideSnapshot(cache, ref, input)
            val start = GuideTimeline.halfHourStart(now).coerceAtLeast(0)
            val raw = input.rawWindow(GuideWindow(start, start + GuideTimeline.WINDOW_MS))
            val rows = cache.readNowNext(input.scope(ref), fingerprint, id, input.names[key].orEmpty(),
                manual, input.shared, input.selectedScopes, now - input.offsetMs, raw.startMs, raw.endMs)
                ?: return@withContext null
            fun programme(row: EpgProgrammeRow?) = row?.let {
                GuideProgramme(key, it.programmeId, it.startMs + input.offsetMs, it.endMs + input.offsetMs,
                    it.title, it.description, it.catchupId)
            }
            currentCoroutineContext().ensureActive()
            val current = try { reader.guideStillCurrent(ref, input) }
            catch (_: CatalogChanged) { false }
            if (!current) return@withContext null
            EpgNowNext(programme(rows.first), programme(rows.second))
        }

    /** Separate from refresh: no HTTP, no programme reads and no full catalogue index.
     * A completed source/version is skipped after process restart and after
     * schedule-only refresh. The UI can use the same persistent cache immediately. */
    suspend fun warmBindingsWhileStarted(preferredSourceId: String? = null) = withContext(Dispatchers.IO) {
        // An incomplete optional warm pass must not restart on every schedule
        // publication of the same matching revision. No persistent false
        // completion marker: lazy matching always remains available.
        val attempted = LinkedHashSet<Triple<String, String, String>>()
        val preloaded = LinkedHashSet<Triple<String, String, String>>()
        val logoPreloaded = LinkedHashSet<Pair<String, String>>()
        sources.map { it.bindingWarmSources() }.distinctUntilChanged()
            .combine(revision) { catalogs, published -> catalogs to published }
            .combine(feeds) { pair, urls -> Triple(pair.first, pair.second, urls) }
            .distinctUntilChanged().collectLatest { (catalogs, _, urls) ->
                // Leave cold playback and the first visible guide read alone.
                delay(5_000)
                val deadline = System.nanoTime() + 8_000_000_000L
                // Prefer the startup/resumed channel's source. With no startup
                // channel use the first published source, not every catalogue.
                val preferred = preferredSourceId ?: sources.first().firstOrNull()?.sourceId
                val target = catalogs.firstOrNull { it.sourceId == preferred }
                if (target != null) {
                    try { preloadSourceBindings(target, minOf(deadline, System.nanoTime() + 2_500_000_000L),
                        preloaded, logoPreloaded, urls.isNotEmpty()) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* Ordinary demand lookup remains authoritative. */ }
                }
                if (urls.isEmpty()) return@collectLatest
                for (source in catalogs) {
                    currentCoroutineContext().ensureActive()
                    if (System.nanoTime() >= deadline) break
                    try { warmSourceBindings(source, deadline, attempted) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* Lazy read path remains available. */ }
                }
            }
    }

    /** One bounded local pass for ready automatic bindings and logo URL metadata.
     * No images, new matching, network or persistent writes. */
    private suspend fun preloadSourceBindings(source: CatalogSource, deadline: Long,
                                              attempted: MutableSet<Triple<String, String, String>>,
                                              logoAttempted: MutableSet<Pair<String, String>>,
                                              sharedFeeds: Boolean) {
        if (source.entries <= 0) return
        fun ref(ordinal: Int) = PlaylistRef(source.sourceId, source.generation, ordinal, "epg-preload-$ordinal")
        val origins = logoSettings()?.takeIf { it.appearance.showChannelLogos }?.policy(source.sourceId)?.origins.orEmpty()
        val playlistIdentity = source.sourceId to source.generation
        val playlistLogos = LogoOrigin.PLAYLIST in origins && logoAttempted.add(playlistIdentity)
        if (logoAttempted.size > 256) logoAttempted.remove(logoAttempted.first())
        val probe = if (sharedFeeds) reader.guideConfiguration(ref(0))?.takeIf { it.shared } else null
        val fingerprint = probe?.fingerprint(null)
        val scopes = probe?.selectedScopes
        val readyVersion = if (fingerprint != null && cache.mutex.tryLock()) {
            try { cache.bindingPreloadRevision(fingerprint, scopes) }
            finally { cache.mutex.unlock() }
        } else null
        val version = readyVersion?.takeIf { attempted.add(Triple(source.sourceId, source.generation, it)) }
        if (attempted.size > 256) attempted.remove(attempted.first())
        if (!playlistLogos && version == null) return
        val epgLogos = version != null && LogoOrigin.EPG in origins
        val started = System.nanoTime()
        var scanned = 0
        var bindingScanned = 0
        var loaded = 0
        var playlistCount = 0
        var epgCount = 0
        val limit = minOf(source.entries, 2_000)
        try {
            while (scanned < limit && System.nanoTime() < deadline) {
                currentCoroutineContext().ensureActive()
                val batch = (scanned until minOf(scanned + 50, limit)).map(::ref)
                if (version != null && fingerprint != null) {
                    val input = reader.guideInput(batch)?.takeIf {
                        it.shared && it.fingerprint(null) == fingerprint && it.selectedScopes == scopes
                    } ?: break
                    if (System.nanoTime() >= deadline || !cache.mutex.tryLock()) break
                    val result = try {
                        cache.preloadBindingAndIconBatch(version, fingerprint, input,
                            batch.map { GuideChannelKey(it.sourceId, it.stableId) }, epgLogos)
                    } finally { cache.mutex.unlock() } ?: break
                    loaded += result.bindings
                    epgCount += result.icons
                    bindingScanned += batch.size
                }
                if (playlistLogos && System.nanoTime() < deadline)
                    playlistCount += reader.preloadLogoMetadata(source, batch.map { it.ordinal })
                scanned += batch.size
                if (scanned < limit) delay(25)
            }
        } finally {
            val elapsed = (System.nanoTime() - started) / 1_000_000L
            if (version != null)
                EpgDiagnostics.event(DiagnosticEvent.EPG_BINDING_PRELOAD, DiagnosticField.CHANNELS to limit.toLong(),
                    DiagnosticField.SCANNED to bindingScanned.toLong(), DiagnosticField.CACHE_HITS to loaded.toLong(),
                    DiagnosticField.ELAPSED_MS to elapsed)
            if (playlistLogos || epgLogos)
                EpgDiagnostics.event(DiagnosticEvent.EPG_LOGO_PRELOAD, DiagnosticField.CHANNELS to limit.toLong(),
                    DiagnosticField.SCANNED to scanned.toLong(), DiagnosticField.PLAYLIST_URLS to playlistCount.toLong(),
                    DiagnosticField.EPG_URLS to epgCount.toLong(), DiagnosticField.ELAPSED_MS to elapsed)
        }
    }

    private suspend fun warmSourceBindings(source: CatalogSource, deadline: Long,
                                           attempted: MutableSet<Triple<String, String, String>>) {
        // Synthetic keys are used only for the existing metadata projection.
        // Automatic matches are keyed by actual ID/names, not these ordinal keys.
        // Manual overrides use a separate exact input key on their normal read path.
        fun ref(ordinal: Int) = PlaylistRef(source.sourceId, source.generation, ordinal, "epg-warm-$ordinal")
        val trace = EpgWorkTrace(EpgWorkKind.WARM, source.entries.toLong())
        var outcome = EpgWorkOutcome.SKIPPED
        var offset = 0
        try {
            trace.step(EpgWorkPhase.PREPARE, 0)
            val probe = reader.guideConfiguration(ref(0))?.takeIf { it.shared } ?: return
            val fingerprint = probe.fingerprint(null)
            val scopes = probe.selectedScopes
            trace.step(EpgWorkPhase.WAIT_MUTEX, 0)
            val version = cache.mutex.withLock {
                trace.step(EpgWorkPhase.SQL, 0)
                if (System.nanoTime() >= deadline || !cache.allowsBackgroundBindingPass(source, fingerprint))
                    null else cache.pendingBindingPass(source, fingerprint, scopes)
            } ?: return
            val identity = Triple(source.sourceId, source.generation, version)
            if (!attempted.add(identity)) return
            if (attempted.size > 256) attempted.remove(attempted.first())
            val started = System.nanoTime()
            while (offset < source.entries) {
                currentCoroutineContext().ensureActive()
                if (System.nanoTime() >= deadline) {
                    outcome = EpgWorkOutcome.BUDGET
                    EpgDiagnostics.event(DiagnosticEvent.EPG_BINDING_WARM, DiagnosticField.CHANNELS to offset.toLong(),
                        DiagnosticField.SKIPPED to 1L, DiagnosticField.ELAPSED_MS to ((System.nanoTime() - started) / 1_000_000L))
                    return
                }
                val batch = (offset until minOf(offset + 5, source.entries)).map(::ref)
                // Wait cancellably for an active import; hold the gate only for
                // this bounded local batch, never for the whole warm pass or its yield.
                trace.step(EpgWorkPhase.WAIT_MUTEX, offset.toLong())
                val done = cache.mutex.withLock {
                    if (System.nanoTime() >= deadline) {
                        outcome = EpgWorkOutcome.BUDGET
                        return@withLock false
                    }
                    trace.step(EpgWorkPhase.SQL, offset.toLong())
                    val input = reader.guideInput(batch)?.takeIf {
                        it.shared && it.fingerprint(null) == fingerprint && it.selectedScopes == scopes
                    } ?: return@withLock false
                    val keys = batch.map { GuideChannelKey(it.sourceId, it.stableId) }
                    cache.warmBindingBatch(version, fingerprint, input, keys)
                }
                if (!done) {
                    if (outcome != EpgWorkOutcome.BUDGET) outcome = EpgWorkOutcome.CHANGED
                    return
                }
                offset += batch.size
                // Yield between small database transactions, not while holding one.
                delay(50)
            }
            val fresh = reader.guideConfiguration(ref(0)) ?: return
            if (!fresh.shared || fresh.fingerprint(null) != fingerprint || fresh.selectedScopes != scopes) return
            trace.step(EpgWorkPhase.WAIT_MUTEX, offset.toLong())
            if (cache.mutex.withLock {
                    trace.step(EpgWorkPhase.SQL, offset.toLong())
                    cache.completeBindingPass(source, version, fingerprint, scopes)
                }) {
                outcome = EpgWorkOutcome.COMPLETE
                EpgDiagnostics.event(DiagnosticEvent.EPG_BINDING_WARM, DiagnosticField.CHANNELS to offset.toLong(),
                    DiagnosticField.ELAPSED_MS to ((System.nanoTime() - started) / 1_000_000L))
            } else outcome = EpgWorkOutcome.CHANGED
        } catch (e: CancellationException) {
            outcome = EpgWorkOutcome.CANCELED
            throw e
        } catch (e: Exception) {
            outcome = EpgWorkOutcome.FAILED
            throw e
        } finally { trace.finish(outcome, offset.toLong()) }
    }

    suspend fun refreshWhileStarted() = withContext(Dispatchers.IO) {
        val repository = XmltvGuideRepository(reader, emptyList(), cache, preferences = { preferences.first() })
        reader.sources.retryWhen { cause, _ ->
            if (cause is CancellationException) false else { delay(60_000); true }
        }.combine(preferences.map { it.automaticRefresh to it.refreshHours }.distinctUntilChanged()) { sources, policy ->
            sources to policy
        }.combine(feeds) { pair, urls ->
            // Global EPG is independent of playlist generation; don't cancel a global import
            // when a playlist is added, deleted, or re-imported.
            Triple(pair.first, pair.second, urls)
        }.distinctUntilChanged().collectLatest { (sources, policy, urls) ->
            EpgDiagnostics.event(DiagnosticEvent.EPG_AUTO_POLICY, DiagnosticField.AUTO to if (policy.first) 1L else 0L,
                DiagnosticField.TTL_HOURS to policy.second.toLong(), DiagnosticField.FEEDS to urls.size.toLong(),
                DiagnosticField.GLOBAL to if (urls.isNotEmpty()) 1L else 0L)
            if (!policy.first) return@collectLatest
            // Avoid competing with startup/playback initialization. Stopping this scheduler
            // only cancels its waiter, not a process-owned import. Config is revalidated before publish.
            delay(3000)
            while (true) {
                EpgDiagnostics.event(DiagnosticEvent.EPG_AUTO_PASS, DiagnosticField.FEEDS to urls.size.toLong(),
                    DiagnosticField.GLOBAL to if (urls.isNotEmpty()) 1L else 0L)
                if (urls.isNotEmpty()) {
                    try { repository.refreshGlobal() }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* Bounded retry. */ }
                }
                for (source in sources) {
                    currentCoroutineContext().ensureActive()
                    try {
                        val input = reader.guideConfiguration(PlaylistRef(source.sourceId, source.generation, 0, "epg-source-probe"))
                        if (input?.shared == false) repository.refreshSource(source)
                    }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* EPG must never interrupt playback; retry is bounded. */ }
                }
                delay(15 * 60 * 1000L)
            }
        }
    }
}
