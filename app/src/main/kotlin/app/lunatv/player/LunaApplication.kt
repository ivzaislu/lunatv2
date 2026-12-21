package app.lunatv.player

import android.app.Application
import androidx.room.Room
import app.lunatv.player.data.*
import app.lunatv.player.data.artwork.ArtworkLoader
import app.lunatv.player.data.artwork.ArtworkDiskCache
import app.lunatv.player.ui.sources.*
import app.lunatv.core.SourceKind
import app.lunatv.core.XtreamApi
import app.lunatv.core.VPortalApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.flow.distinctUntilChanged
import app.lunatv.core.PlaylistListing
import app.lunatv.core.MediaKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CancellationException

/** Cache maintenance depends on identities, not presentation metadata or order. */
internal fun <T, K> Flow<List<T>>.maintenanceKeys(key: (T) -> K): Flow<Set<K>> =
    map<List<T>, Set<K>> { rows -> rows.mapTo(HashSet<K>(), key) }.distinctUntilChanged()

class LunaApplication : Application() {
    private val graphDelegate = lazy { AppGraph(this) }
    val graph: AppGraph by graphDelegate
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (graphDelegate.isInitialized() && (level == android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)) graph.trimMemory()
    }
}
class AppGraph(app: Application) {
    internal val startup = StartupTrace(android.os.SystemClock::elapsedRealtime) { android.util.Log.i("LunaStartup", it) }
    private val database by lazy { Room.databaseBuilder(app, LunaDatabase::class.java, "luna.db").addMigrations(CredentialsMigration.fromV4()).fallbackToDestructiveMigrationFrom(1, 2, 3).build() }
    private val cipher by lazy { ConnectionCipher() }
    private val sourcesDelegate = lazy { SourceRepository(database, cipher) }
    val sources by sourcesDelegate
    internal val catalog by lazy {
        M3uCatalogImporter(CatalogStore(database), cipher, historyScope, stalkerSession = sources::stalkerSession)
    }
    internal val sourceOperations by lazy {
        val scope = kotlinx.coroutines.CoroutineScope(historyScope.coroutineContext + kotlinx.coroutines.Dispatchers.Main.immediate)
        val checker = M3uSourceChecker(scope)
        val checks = SourceCheckController(scope, sources::open, checker::check,
            xtreamCheck = { connection -> XtreamApi(connection).validateAccess(); Unit },
            stalkerCheck = { id -> sources.stalkerSession(id).validateAccess(refresh = true) },
            stalkerImport = { id -> catalog.importStalker(id).let { PlaylistCounts(it.entries, it.skipped, it.unsupported, it.partial) } },
            vportalCheck = { connection -> VPortalApi(connection).validateAccess() },
            vportalSummary = { source, connection ->
                val kinds = buildSet {
                    if (source.loadMovies) add(MediaKind.MOVIE)
                    if (source.loadSeries) add(MediaKind.SERIES)
                }
                val expected = sources.vportalSummarySource(source.id, kinds.first())
                vodCategories.refreshVPortal(expected, kinds) { VPortalApi(connection).categorySummaries() }
            })
        SourceOperations(scope, checks, { sources.sources.first() }, { source, _ ->
            val result = if (source.kind == SourceKind.XTREAM) catalog.importXtream(source.id) else catalog.import(source.id)
            PlaylistCounts(result.entries, result.skipped, result.unsupported, result.partial)
        }, onCanceled = catalog::clearCanceledProgress)
    }
    private val catalogReaderDelegate = lazy {
        CatalogReader(database, cipher::open, stalkerSession = sources::stalkerSession,
            archiveAllowed = { id -> id !in settings.archiveDisabled.first() },
            playlistGuide = { id -> settings.playlistGuideSelections.first()[id] },
            indexCache = CatalogIndexCache(java.io.File(app.cacheDir, "channel-index"),
                if ((app.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager).isLowRamDevice) 4L * 1024 * 1024 else 12L * 1024 * 1024),
            nativeDisk = NativeGuideDisk(java.io.File(app.cacheDir, "native-epg")),
            feedConfiguration = { settings.guideFeedConfiguration.first() })
    }
    internal val catalogReader by catalogReaderDelegate
    private val epgDatabase by lazy {
        Room.databaseBuilder(app, EpgCacheDatabase::class.java, "luna-epg.db")
            .addMigrations(EpgCacheDatabase.MIGRATION_2_3, EpgCacheDatabase.MIGRATION_3_4, EpgCacheDatabase.MIGRATION_4_5, EpgCacheDatabase.MIGRATION_5_6, EpgCacheDatabase.MIGRATION_6_7, EpgCacheDatabase.MIGRATION_7_8, EpgCacheDatabase.MIGRATION_8_9).fallbackToDestructiveMigration().build()
    }
    private val epgImportScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    private val epgCacheDelegate = lazy { EpgCacheStore(epgDatabase, java.io.File(app.cacheDir, "epg-download"), epgImportScope) }
    internal val epgCache by epgCacheDelegate
    internal val epg by lazy { EpgService(catalogReader, epgCache, settings.guide, settings.activeGuideFeeds,
        settings.guideMappings, logoSettings = { settings.liveLogoSettings.first() }) }
    internal fun guideRepository(rows: List<PlaylistListing>) =
        XmltvGuideRepository(catalogReader, rows, epgCache, preferences = { settings.guide.first() }, mappings = { settings.guideMappings.first() })
    private val artworkDelegate = lazy {
        val lowRam = (app.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager).isLowRamDevice
        ArtworkLoader(disk = ArtworkDiskCache(
            java.io.File(app.cacheDir, "artwork-v1"),
            logoLimit = (if (lowRam) 24L else 32L) * 1024 * 1024),
            ramBytes = (if (lowRam) 8 else 16) * 1024 * 1024)
    }
    internal val artwork by artworkDelegate
    internal val library by lazy { LibraryRepository(database) }
    internal val vodCategories by lazy {
        VodCategoryCache(VodCategoryStore(app), load = { source, kind ->
            val repository = if (kind == MediaKind.SERIES) seriesRepository(source, sources)
                else movieBrowseRepository(source, sources)
            repository.categorySummary(kind)
        }, verify = sources::checkVodSummarySource)
    }
    internal val historyScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    val settings by lazy { SettingsRepository(app) }
    internal val liveLogoSettings: StateFlow<LiveLogoSettings?> by lazy {
        settings.liveLogoSettings.stateIn(historyScope, SharingStarted.Eagerly, null)
    }
    internal val liveLogoVersions: StateFlow<Map<String, CatalogLogoVersion>> by lazy {
        database.catalog().logoVersions().map { rows -> rows.associateBy { it.sourceId } }
            .distinctUntilChanged().stateIn(historyScope, SharingStarted.WhileSubscribed(), emptyMap())
    }
    internal val tmdb by lazy { TmdbSettings(app, cipher) }
    internal val lanServer by lazy { LanServerController(app, this, historyScope) }
    private val trimming = java.util.concurrent.atomic.AtomicBoolean()
    private val maintenance = Mutex()

    /** Serialize optional disk maintenance, not foreground cache reads or imports. */
    private suspend fun maintenanceAttempt(action: suspend () -> Unit) {
        try { action() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Disposable cache; retry on a subsequent maintenance pass. */ }
    }
    private suspend fun maintain(action: suspend () -> Unit) =
        maintenance.withLock { maintenanceAttempt(action) }

    // EPG already serializes its own writes. Never hold the unrelated disk
    // maintenance gate while a long XMLTV import owns the EPG mutex.
    private suspend fun maintainEpg(action: suspend () -> Unit) =
        maintenanceAttempt { epgCache.mutex.withLock { action() } }
    /** Never initialize a cache just to discard it. No disk or player teardown. */
    internal fun trimMemory() {
        if (!trimming.compareAndSet(false, true)) return
        historyScope.launch {
            try {
                if (artworkDelegate.isInitialized()) artwork.trimMemory()
                if (sourcesDelegate.isInitialized()) sources.xtreamVodSnapshots.trimInactiveMemory()
                if (catalogReaderDelegate.isInitialized()) {
                    try { catalogReader.trimMemory() }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* Continue releasing independent caches. */ }
                }
                if (epgCacheDelegate.isInitialized()) epgCache.trimMemory()
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { /* Disposable RAM only. */ }
            finally { trimming.set(false) }
        }
    }
    init {
        historyScope.launch {
            // App-owned, not tied to the settings drawer's composition/lifecycle:
            // the persisted lanServerEnabled state must be honored process-wide,
            // even if the settings screen is never composed. Constructing the
            // controller only allocates and launches an IO-scope collector, so
            // touching it here keeps that guarantee while removing the lazy
            // initialization from the synchronous main-thread init path.
            lanServer
        }
        historyScope.launch {
            // Warm exactly the default source using local data, never start a network import.
            // Deliberately NOT deferred with delay(3_000): this pre-warm is what makes
            // CHANNELS_READY fast on the ordinary-browser path, so a delay would regress
            // the startup mark. Revisit only if profiling shows IO contention.
            try {
                // Startup playback owns the selected source. Do not warm a second large index.
                if (settings.resumeLastLive.first() && library.lastLive() != null) return@launch
                val available = catalogReader.sources.first()
                val sort = settings.playlistSort.first()
                val first = if (sort == PlaylistSort.NAME_DESC) available.maxByOrNull { it.name.lowercase(java.util.Locale.ROOT) } else available.firstOrNull()
                first?.let { catalogReader.index(it) }
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { /* UI can retry normally. */ }
        }
        historyScope.launch {
            // Defer disposable-file maintenance, not source validation or UI reads.
            delay(3_000)
            catalogReader.sources.maintenanceKeys { it.sourceId to it.generation }.collect {
                maintain { catalogReader.trimIndexes(catalogReader.sources.first().map { it.sourceId to it.generation }.toSet()) }
            }
        }
        historyScope.launch {
            // Eager logo settings flow: consumers (LiveLogo, loadLiveLogo,
            // LiveLogoLookahead) read .value with null fallbacks, so it must
            // be populated before the first Live screen reads it. Start it
            // here, off the synchronous main-thread init path, instead of
            // touching the lazy in init{}.
            // liveLogoVersions is deliberately NOT touched here: it is
            // WhileSubscribed, so its Room query starts on the first
            // collectAsStateWithLifecycle subscription (LiveLogo,
            // LiveProgrammeColumns, LivePlayerPanels) instead of at startup.
            // .value-only readers (loadLiveLogo, LiveLogoLookahead) run only
            // while a LiveLogo subscriber is composed and tolerate the
            // emptyMap initializer (early return / placeholder), so no
            // startup Room query is needed for them.
            liveLogoSettings
            // NOT deferred with delay(3_000): guideSelectionChanged() bumps the EPG
            // cache revision that GuideScreen / LiveProgrammeColumns / LivePlayerPanels
            // use to invalidate cached reads, so delaying it could let a stale guide
            // cache serve up to 3s after a selection change made during startup
            // (a UI-read dependency, like source validation). The collector is
            // cheap; only the epgCache lazy touch (Room open) is startup work, and
            // it is already off the synchronous main-thread init path here.
            settings.playlistGuideSelections.collect { epgCache.guideSelectionChanged() }
        }
        historyScope.launch {
            delay(3_000)
            // Retire old VOD files without initializing artwork or scanning live picons.
            maintain { ArtworkDiskCache(java.io.File(app.cacheDir, "artwork-v1")).clearLegacyVod() }
            while (true) {
                maintain { vodCategories.prune() }
                delay(VodCategoryStore.DAY)
            }
        }
        historyScope.launch {
            delay(3_000)
            // One observer for both source-owned caches. Name/status/order changes
            // do not require disk scans. A failed cleanup does not skip the other.
            sources.sourceIds.collect {
                maintain { vodCategories.pruneSources(sources.sourceIds.first()) }
                maintainEpg {
                    val keep = sources.sourceIds.first()
                    epgCache.prune(keep + GLOBAL_EPG_SCOPE)
                }
            }
        }
        historyScope.launch {
            delay(3_000)
            settings.guideFeedConfiguration.collect {
                maintenanceAttempt { epg.reconcileSavedFeeds() }
            }
        }
        historyScope.launch {
            // NOT deferred with delay(3_000): this mirrors the persisted diagnostics
            // flag onto the logger, and a delay would silently drop diagnostic events
            // emitted during the first 3s of startup (exactly the window the
            // LunaStartup / LunaDiagnostics measurement procedure captures). The
            // collector only touches the already-initialized settings lazy and is
            // cheap; no deferral benefit exists.
            settings.diagnosticsEnabled.catch { Diagnostics.enabled = false }.collect { Diagnostics.enabled = it }
        }
    }
}
