package app.lunatv.player.data

import android.app.Application
import androidx.room.Room
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class EpgCacheStoreTest {
    private fun row(source: String, generation: String, title: String) =
        EpgProgrammeRow(source, generation, "channel", 100, title, 200, title, null)

    private inline fun <T> EpgCacheDatabase.closing(block: (EpgCacheDatabase) -> T): T =
        try { block(this) } finally { close() }

    @Test fun diskSnapshotUsesStoredCountsWithoutDoubleCountingManifestOrScanningLegacyRows() {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), EpgCacheDatabase::class.java)
            .allowMainThreadQueries().build().closing { db ->
                val cache = EpgCacheStore(db)
                val first = EpgSnapshot("first", "a", cache.begin("first"), 0, 1000, 100, 120, 10)
                val second = EpgSnapshot("second", "b", cache.begin("second"), 0, 1000, 100, 80, 5)
                cache.publish(first, notify = false) {}
                cache.publish(second, notify = false) {}
                cache.publishManifest("global", listOf(0 to first, 1 to second)) {}
                val legacy = EpgSnapshot("legacy", "c", cache.begin("legacy"), 0, 1000, 100)
                cache.publish(legacy, notify = false) {}
                cache.begin("staging")
                val info = requireNotNull(readEpgDiskSnapshot(db.openHelper.readableDatabase,
                    java.io.File(RuntimeEnvironment.getApplication().cacheDir, "not-a-real-epg-file")))
                assertEquals(200L, info.knownEntries)
                assertEquals(3L, info.snapshots)
                assertEquals(1L, info.unknownCounts)
                assertEquals(1L, info.retired)
                assertTrue(info.pageSize > 0)
                assertEquals(info.pages * info.pageSize, info.freeBytes + info.occupiedBytes)
                assertEquals(0L, info.fileBytes)
                assertEquals(0L, info.walBytes)
                assertEquals(0L, db.epg().countProgrammes("first", first.generation))
            }
    }

    @Test fun largeCatalogueSkipsOptionalWarmWithoutDisablingOnDemandMatches() {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), EpgCacheDatabase::class.java)
            .allowMainThreadQueries().build().closing { db ->
                val cache = EpgCacheStore(db)
                val generation = cache.begin(GLOBAL_EPG_SCOPE)
                cache.append(listOf(row(GLOBAL_EPG_SCOPE, generation, "Programme")))
                cache.appendNames(listOf(EpgChannelNameRow(GLOBAL_EPG_SCOPE, generation, "channel", "example", "Example")))
                val snapshot = EpgSnapshot(GLOBAL_EPG_SCOPE, "global", generation, 0, 1000, 100)
                cache.publish(snapshot) {}
                assertTrue(cache.allowsBackgroundBindingPass(CatalogSource("source", "TV", "g", 20), "global"))
                val big = CatalogSource("source", "TV", "g", 2_001)
                assertFalse(cache.allowsBackgroundBindingPass(big, "global"))
                assertNotNull(cache.pendingBindingPass(big, "global", null))
                assertEquals("channel", cache.resolveChannel(snapshot, null, listOf("Example"), null))
            }
    }

    @Test fun preloadReadsOnlySavedCurrentBindingsAndDoesNotCreateMissingOnes() {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), EpgCacheDatabase::class.java)
            .allowMainThreadQueries().build().closing { db ->
                val cache = EpgCacheStore(db)
                val generation = cache.begin(GLOBAL_EPG_SCOPE)
                cache.append(listOf(row(GLOBAL_EPG_SCOPE, generation, "Programme")))
                cache.appendNames(listOf(EpgChannelNameRow(GLOBAL_EPG_SCOPE, generation, "channel", "example", "Example")))
                val snapshot = EpgSnapshot(GLOBAL_EPG_SCOPE, "global", generation, 0, 1000, 100)
                cache.publish(snapshot) {}
                val matched = app.lunatv.core.GuideChannelKey("source", "matched")
                val negative = app.lunatv.core.GuideChannelKey("source", "negative")
                val unknown = app.lunatv.core.GuideChannelKey("source", "unknown")
                val input = GuideInput(emptyList(), 0, mapOf(matched to "channel"), shared = true,
                    names = mapOf(matched to listOf("Example"), negative to listOf("Absent"), unknown to listOf("Unknown")))
                val version = requireNotNull(cache.bindingPreloadRevision("global", null))
                assertTrue(cache.warmBindingBatch(version, "global", input, listOf(matched, negative)))
                val saved = db.epg().bindingCount()
                cache.trimMemory()
                assertEquals(2, cache.preloadBindingBatch(version, "global", input, listOf(matched, negative, unknown)))
                assertEquals(saved, db.epg().bindingCount())
                assertEquals(0, cache.preloadBindingBatch(version, "global", input, listOf(matched, negative, unknown)))
                assertNull(cache.preloadBindingBatch("stale", "global", input, listOf(matched)))
                assertNull(cache.preloadBindingBatch(version, "wrong", input, listOf(matched)))
                assertEquals("channel", cache.resolveChannel(snapshot, "channel", listOf("Example"), null))
                assertEquals(saved, db.epg().bindingCount())
            }
    }

    @Test fun savedBindingLogoPreloadPreservesFeedFallbackAndSkipsUnknownKeys() {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), EpgCacheDatabase::class.java)
            .allowMainThreadQueries().build().closing { db ->
                val cache = EpgCacheStore(db)
                fun publish(url: String, icon: String?): EpgSnapshot {
                    val scope = epgFeedScope(url)
                    val generation = cache.begin(scope)
                    cache.append(listOf(row(scope, generation, "Show")))
                    cache.appendNames(listOf(EpgChannelNameRow(scope, generation, "channel", "", "Channel", icon)))
                    return EpgSnapshot(scope, scope, generation, 0, 1000, 100)
                        .also { cache.publish(it, notify = false) {} }
                }
                val a = publish("https://a.test/guide", null)
                val b = publish("https://b.test/guide", "https://b.test/icon.png")
                cache.publishManifest("global", listOf(0 to a, 1 to b)) {}
                val matched = app.lunatv.core.GuideChannelKey("source", "matched")
                val unknown = app.lunatv.core.GuideChannelKey("source", "unknown")
                val input = GuideInput(emptyList(), 0, mapOf(matched to "channel", unknown to "missing"),
                    shared = true)
                val version = requireNotNull(cache.bindingPreloadRevision("global", null))
                assertTrue(cache.warmBindingBatch(version, "global", input, listOf(matched)))
                val saved = db.epg().bindingCount()
                cache.trimMemory()
                assertEquals(EpgBindingPreloadResult(1, 1), cache.preloadBindingAndIconBatch(
                    version, "global", input, listOf(matched, unknown), true))
                assertEquals(saved, db.epg().bindingCount())
                val hits = cache.iconCacheHits()
                assertEquals("https://b.test/icon.png", cache.channelIcon(GLOBAL_EPG_SCOPE, "global",
                    "channel", emptyList(), null, true))
                assertEquals(hits + 1, cache.iconCacheHits())
                assertEquals(EpgBindingPreloadResult(0, 0), cache.preloadBindingAndIconBatch(
                    version, "global", input, listOf(matched), true))
                val selected = GuideInput(emptyList(), 0, mapOf(matched to "channel"),
                    shared = true, selectedScopes = setOf(a.sourceId))
                val selectedVersion = requireNotNull(cache.bindingPreloadRevision("global", selected.selectedScopes))
                assertTrue(cache.warmBindingBatch(selectedVersion, "global", selected, listOf(matched)))
                assertEquals(1, cache.preloadBindingAndIconBatch(selectedVersion, "global", selected,
                    listOf(matched), true)?.icons)
                val selectedHits = cache.iconCacheHits()
                assertNull(cache.channelIcon(GLOBAL_EPG_SCOPE, "global", "channel", emptyList(), null, true, setOf(a.sourceId)))
                assertEquals(selectedHits + 1, cache.iconCacheHits())
            }
    }

    @Test fun unusedGlobalCleanupDoesNotInvalidateLocalWindows() {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), EpgCacheDatabase::class.java)
            .allowMainThreadQueries().build().closing { db ->
                val cache = EpgCacheStore(db)
                val generation = cache.begin("source")
                cache.append(listOf(row("source", generation, "Local")))
                cache.publish(EpgSnapshot("source", "key", generation, 0, 1000, 0)) {}
                cache.readPublished("source", "key", "channel", 100, 200)
                val hits = cache.windowStats().hits
                val revision = cache.revision.value
                cache.clearUnusedGlobal()
                assertEquals(revision, cache.revision.value)
                assertEquals(listOf("Local"), cache.readPublished("source", "key", "channel", 100, 200).map { it.title })
                assertEquals(hits + 1, cache.windowStats().hits)

                val scope = epgFeedScope("https://example.test/guide")
                val feedGeneration = cache.begin(scope)
                cache.append(listOf(row(scope, feedGeneration, "Global")))
                val feed = EpgSnapshot(scope, scope, feedGeneration, 0, 1000, 0)
                cache.publish(feed, notify = false) {}
                cache.publishManifest("global", listOf(0 to feed)) {}
                val publishedRevision = cache.revision.value
                cache.clearUnusedGlobal()
                assertEquals(publishedRevision + 1, cache.revision.value)
                assertNull(db.epg().snapshot(GLOBAL_EPG_SCOPE))
                assertNull(db.epg().snapshot(scope))
                assertEquals(generation, db.epg().snapshot("source")?.generation)
                cache.clearUnusedGlobal()
                assertEquals(publishedRevision + 1, cache.revision.value)
            }
    }

    @Test fun batchGridAndSingleChannelReadsReuseOverlappingWindows() {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), EpgCacheDatabase::class.java)
            .allowMainThreadQueries().build().closing { db ->
                val cache = EpgCacheStore(db)
                val generation = cache.begin("source")
                fun programme(start: Long, end: Long, id: String) =
                    EpgProgrammeRow("source", generation, "channel", start, id, end, id, null)
                cache.append(listOf(programme(90, 150, "a"), programme(150, 280, "b"),
                    programme(280, 350, "c"), programme(350, 450, "d")))
                cache.publish(EpgSnapshot("source", "key", generation, 0, 1000, 0)) {}
                val key = app.lunatv.core.GuideChannelKey("source", "stable")
                val input = GuideInput(emptyList(), 0, mapOf(key to "channel"))
                fun batch(from: Long, to: Long) =
                    cache.readSchedules("source", "key", from, to, listOf(key), input, emptyMap())!!
                        .second.single().programmes.map { it.title }
                assertEquals(listOf("a", "b", "c"), batch(100, 300))
                assertEquals(listOf("b", "c", "d"), batch(200, 400))
                val hits = cache.windowStats().hits
                assertEquals(listOf("a", "b", "c", "d"), cache.readPublished("source", "key", "channel", 100, 400).map { it.title })
                assertEquals(hits + 1, cache.windowStats().hits)
                assertEquals(listOf("b"), batch(200, 250))
                assertEquals(hits + 2, cache.windowStats().hits)
                cache.trimMemory()
                assertEquals(listOf("a", "b", "c", "d"), batch(100, 400))
            }
    }

    @Test fun origFallbackReplacesLegacyNegativeBindingWithoutReimport() {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), EpgCacheDatabase::class.java)
            .allowMainThreadQueries().build().closing { db ->
                val cache = EpgCacheStore(db)
                val scope = epgFeedScope("https://example.test/guide")
                val generation = cache.begin(scope)
                cache.append(listOf(row(scope, generation, "Film")))
                cache.appendNames(listOf(EpgChannelNameRow(scope, generation, "channel", "", "channel"),
                    EpgChannelNameRow(scope, generation, "channel", "viju tv1000", "Viju TV1000")))
                val feed = EpgSnapshot(scope, scope, generation, 0, 1000, 100,
                    bindingRevision = cache.bindingRevision(scope, generation) {})
                cache.publish(feed, notify = false) {}
                val manifest = cache.publishManifest("global", listOf(0 to feed)) {}
                val source = CatalogSource("playlist", "TV", "g", 1)
                val revision = requireNotNull(cache.pendingBindingPass(source, "global", null))
                val names = listOf("Viju TV1000 orig")
                val oldKey = app.lunatv.core.PlaylistIdentity.digest("epg.binding.input.v1",
                    "0", "", "0", "", "0", "", *names.toTypedArray())
                db.epg().putBinding(EpgStoredBinding(GLOBAL_EPG_SCOPE, revision, oldKey, null, "MISSING"))
                assertEquals("channel", cache.resolveChannel(manifest, null, names, null))
                assertEquals("Film", cache.readResolved(GLOBAL_EPG_SCOPE, "global", null, names, null,
                    100, 200, setOf(scope)).single().title)
                cache.trimMemory()
                assertEquals("channel", cache.resolveChannel(manifest, null, names, null))
                assertFalse(cache.aliasIndexReady())
                assertEquals(manifest.generation, cache.snapshot(GLOBAL_EPG_SCOPE)?.generation)
            }
    }

    @Test fun memberMetadataMigrationPreservesPublishedMember() {
        val helper = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(RuntimeEnvironment.getApplication())
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(8) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE epg_members (manifest TEXT NOT NULL, priority INTEGER NOT NULL, sourceId TEXT NOT NULL, generation TEXT NOT NULL, PRIMARY KEY(manifest,priority))")
                        db.execSQL("INSERT INTO epg_members VALUES ('manifest',0,'source','generation')")
                    }
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                }).build())
        try {
            val database = helper.writableDatabase
            EpgCacheDatabase.MIGRATION_8_9.migrate(database)
            database.query("SELECT generation,bindingRevision FROM epg_members").use {
                assertTrue(it.moveToFirst())
                assertEquals("generation", it.getString(0))
                assertTrue(it.isNull(1))
            }
        } finally { helper.close() }
    }

    @Test fun unrelatedFeedChangesKeepSelectedBindingsAndSurvivingExactIds() {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), EpgCacheDatabase::class.java)
            .allowMainThreadQueries().build().closing { db ->
                val cache = EpgCacheStore(db)
                val a = epgFeedScope("https://example.test/a")
                val b = epgFeedScope("https://example.test/b")
                fun publish(scope: String, id: String, alias: String, title: String): EpgSnapshot {
                    val generation = cache.begin(scope)
                    cache.append(listOf(EpgProgrammeRow(scope, generation, id, 100, title, 200, title, null)))
                    cache.appendNames(listOf(EpgChannelNameRow(scope, generation, id, "", id),
                        EpgChannelNameRow(scope, generation, id,
                            app.lunatv.core.GuideChannelNames.normalize(alias), alias)))
                    val snapshot = EpgSnapshot(scope, scope, generation, 0, 1000, 100,
                        bindingRevision = cache.bindingRevision(scope, generation) {})
                    cache.publish(snapshot, notify = false) {}
                    return snapshot
                }
                val first = publish(a, "news-a", "News", "A")
                val second = publish(b, "news-b", "News", "B")
                val manifest = cache.publishManifest("global", listOf(0 to first, 1 to second)) {}
                val source = CatalogSource("playlist", "Playlist", "catalog-one", 1)
                val selected = setOf(a)
                val version = requireNotNull(cache.pendingBindingPass(source, "global", selected))
                val key = app.lunatv.core.GuideChannelKey(source.sourceId, "channel")
                val input = GuideInput(emptyList(), 0, emptyMap(), shared = true,
                    names = mapOf(key to listOf("News")), selectedScopes = selected)
                assertTrue(cache.warmBindingBatch(version, "global", input, listOf(key)))
                assertTrue(cache.completeBindingPass(source, version, "global", selected))
                assertEquals("news-a", cache.resolveChannel(manifest, "news-a", emptyList(), null))
                assertEquals("news-b", cache.resolveChannel(manifest, null, emptyList(), "news-b"))
                assertEquals("news-a", cache.resolveChannel(manifest, null, listOf("News"), null))
                val third = publish(b, "other-b", "Different", "C")
                val next = cache.publishManifest("global", listOf(0 to first, 1 to third)) {}
                cache.trimMemory()
                assertNull(cache.pendingBindingPass(source, "global", selected))
                assertEquals(3, db.epg().bindingCount()) // selected match, selected pass, surviving exact
                assertEquals("news-a", cache.resolveChannel(next, "news-a", emptyList(), null))
                assertEquals("A", cache.readResolved(GLOBAL_EPG_SCOPE, "global", null,
                    listOf("News"), null, 100, 200, selected).single().title)
                assertFalse(cache.aliasIndexReady())
                assertEquals(3, db.epg().bindingCount())
                assertNull(cache.resolveChannel(next, null, emptyList(), "news-b"))
                val fourth = publish(a, "news-a", "Renamed", "D")
                cache.publishManifest("global", listOf(0 to fourth, 1 to third)) {}
                assertNotNull(cache.pendingBindingPass(source, "global", selected))
                assertFalse(cache.warmBindingBatch(version, "global", input, listOf(key)))
                assertTrue(cache.readResolved(GLOBAL_EPG_SCOPE, "global", null,
                    listOf("News"), null, 100, 200, selected).isEmpty())
            }
    }

    @Test fun completedWarmPassSurvivesMemoryTrimAndScheduleRefresh() {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), EpgCacheDatabase::class.java)
            .allowMainThreadQueries().build().closing { db ->
                val cache = EpgCacheStore(db)
                val url = "https://example.test/guide"
                val scope = epgFeedScope(url)
                val source = CatalogSource("playlist", "Playlist", "catalog-one", 2)
                val matched = app.lunatv.core.GuideChannelKey(source.sourceId, "epg-warm-0")
                val missing = app.lunatv.core.GuideChannelKey(source.sourceId, "epg-warm-1")
                val input = GuideInput(listOf(url), 0, emptyMap(), shared = true,
                    names = mapOf(matched to listOf("Example Channel"), missing to listOf("Unknown")))
                val fingerprint = input.fingerprint(null)
                fun publish(title: String, alias: String, at: Long): EpgSnapshot {
                    val generation = cache.begin(scope)
                    cache.append(listOf(row(scope, generation, title)))
                    cache.appendNames(listOf(
                        EpgChannelNameRow(scope, generation, "channel", "", "channel"),
                        EpgChannelNameRow(scope, generation, "channel",
                            app.lunatv.core.GuideChannelNames.normalize(alias), alias)))
                    val feed = EpgSnapshot(scope, scope, generation, 0, 1000, at,
                        bindingRevision = cache.bindingRevision(scope, generation) {})
                    cache.publish(feed, notify = false) {}
                    return cache.publishManifest(fingerprint, listOf(0 to feed)) {}
                }
                publish("Old show", "Example Channel", 100)
                val version = requireNotNull(cache.pendingBindingPass(source, fingerprint, null))
                assertTrue(cache.warmBindingBatch(version, fingerprint, input, listOf(matched, missing)))
                // Do not mark an interrupted pass complete.
                assertEquals(version, cache.pendingBindingPass(source, fingerprint, null))
                assertTrue(cache.completeBindingPass(source, version, fingerprint, null))
                assertNull(cache.pendingBindingPass(source, fingerprint, null))
                assertEquals(3, db.epg().bindingCount())
                cache.trimMemory()
                assertFalse(cache.aliasIndexReady())
                publish("New show", "Example Channel", 200)
                assertNull(cache.pendingBindingPass(source, fingerprint, null))
                assertEquals("New show", cache.readResolved(GLOBAL_EPG_SCOPE, fingerprint, null,
                    listOf("Example Channel"), null, 100, 200).single().title)
                assertTrue(cache.readResolved(GLOBAL_EPG_SCOPE, fingerprint, null,
                    listOf("Unknown"), null, 100, 200).isEmpty())
                assertFalse(cache.aliasIndexReady())
                assertNotNull(cache.pendingBindingPass(source.copy(generation = "catalog-two"), fingerprint, null))
                assertNotNull(cache.pendingBindingPass(source, fingerprint, setOf(scope)))
                publish("Third show", "Different Channel", 300)
                assertNotNull(cache.pendingBindingPass(source, fingerprint, null))
                assertFalse(cache.warmBindingBatch(version, fingerprint, input, listOf(matched)))
                assertFalse(cache.completeBindingPass(source, version, fingerprint, null))
            }
    }

    @Test fun savedBindingsSurviveProcessReopenAndScheduleOnlyRefresh() {
        val context = RuntimeEnvironment.getApplication()
        val name = "epg-binding-" + UUID.randomUUID() + ".db"
        fun open() = Room.databaseBuilder(context, EpgCacheDatabase::class.java, name)
            .allowMainThreadQueries().build()
        val scope = epgFeedScope("https://example.test/guide")
        fun publish(cache: EpgCacheStore, title: String, alias: String, at: Long): EpgSnapshot {
            val generation = cache.begin(scope)
            cache.append(listOf(row(scope, generation, title)))
            cache.appendNames(listOf(
                EpgChannelNameRow(scope, generation, "channel", "", "channel"),
                EpgChannelNameRow(scope, generation, "channel", app.lunatv.core.GuideChannelNames.normalize(alias), alias)))
            val feed = EpgSnapshot(scope, scope, generation, 0, 1000, at,
                bindingRevision = cache.bindingRevision(scope, generation) {})
            cache.publish(feed, notify = false) {}
            return cache.publishManifest("global", listOf(0 to feed)) {}
        }
        try {
            var revision: String? = null
            open().closing { db ->
                val cache = EpgCacheStore(db)
                val first = publish(cache, "Old show", "Example Channel", 100)
                revision = first.bindingRevision
                assertEquals("channel", cache.resolveChannel(first, null, listOf("Example Channel"), null))
                assertNull(cache.resolveChannel(first, null, listOf("Missing"), null))
                assertTrue(cache.aliasIndexReady())
                assertEquals(2, db.epg().bindingCount())
            }
            open().closing { db ->
                val cache = EpgCacheStore(db)
                val first = requireNotNull(cache.snapshot(GLOBAL_EPG_SCOPE))
                assertEquals("channel", cache.resolveChannel(first, null, listOf("Example Channel"), null))
                assertNull(cache.resolveChannel(first, null, listOf("Missing"), null))
                assertFalse(cache.aliasIndexReady())
                assertEquals(2, db.epg().bindingCount())
                val next = publish(cache, "New show", "Example Channel", 200)
                assertEquals(revision, next.bindingRevision)
                assertNotEquals(first.generation, next.generation)
                cache.trimMemory()
                assertEquals("New show", cache.readResolved(GLOBAL_EPG_SCOPE, "global", null,
                    listOf("Example Channel"), null, 100, 200).single().title)
                assertNull(cache.resolveChannel(next, null, listOf("Missing"), null))
                assertFalse(cache.aliasIndexReady())
                assertEquals(2, db.epg().bindingCount())
                val changed = publish(cache, "Third show", "Renamed Channel", 300)
                assertNotEquals(revision, changed.bindingRevision)
                assertEquals(0, db.epg().bindingCount())
                assertNull(cache.resolveChannel(changed, null, listOf("Example Channel"), null))
                assertEquals("channel", cache.resolveChannel(changed, null, listOf("Renamed Channel"), null))
                cache.clear(GLOBAL_EPG_SCOPE)
                assertEquals(0, db.epg().bindingCount())
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun selectedNamesUseQualityFallbackAndUniqueLaterExactName() {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), EpgCacheDatabase::class.java)
            .allowMainThreadQueries().build().closing { db ->
                val cache = EpgCacheStore(db)
                fun publish(url: String, channels: List<Pair<String, String>>): EpgSnapshot {
                    val scope = epgFeedScope(url)
                    val generation = cache.begin(scope)
                    for ((id, name) in channels) {
                        cache.append(listOf(EpgProgrammeRow(scope, generation, id, 100, id, 200, id, null)))
                        cache.appendNames(listOf(EpgChannelNameRow(scope, generation, id, "", id),
                            EpgChannelNameRow(scope, generation, id,
                                app.lunatv.core.GuideChannelNames.normalize(name), name)))
                    }
                    val feed = EpgSnapshot(scope, scope, generation, 0, 1000, 100,
                        bindingRevision = cache.bindingRevision(scope, generation) {})
                    cache.publish(feed, notify = false) {}
                    return feed
                }
                val a = publish("https://example.test/a", listOf("6252" to "Magic Thriller HD",
                    "5691" to "ТВ Центр International", "649" to "ТВ Центр International",
                    "shift" to "Magic Thriller +2"))
                val b = publish("https://example.test/b", listOf("tvci" to "ТВ Центр International",
                    "magic-thriller" to "Magic Thriller"))
                val manifest = cache.publishManifest("global", listOf(0 to a, 1 to b)) {}
                fun read(name: String, scopes: Set<String>? = null) =
                    cache.readResolved(GLOBAL_EPG_SCOPE, "global", null, listOf(name), null, 100, 200, scopes)
                        .singleOrNull()?.title
                assertEquals("6252", read("Magic Thriller FHD", setOf(a.sourceId)))
                assertEquals("magic-thriller", read("Magic Thriller HD", setOf(b.sourceId)))
                assertEquals("tvci", read("ТВ Центр International", setOf(a.sourceId, b.sourceId)))
                assertEquals("tvci", read("ТВ Центр International"))
                assertNull(read("ТВ Центр International", setOf(a.sourceId)))
                assertNull(read("Magic Thriller +3 HD", setOf(a.sourceId, b.sourceId)))
                assertNull(read("ТВ Центр", setOf(a.sourceId, b.sourceId)))
                assertEquals("6252", cache.resolveChannel(manifest, "6252", listOf("ТВ Центр International"), null))
            }
    }

    @Test fun selectedFeedAndManualOverrideAreIndependentSavedBindings() {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), EpgCacheDatabase::class.java)
            .allowMainThreadQueries().build().closing { db ->
                val cache = EpgCacheStore(db)
                fun publish(scope: String, id: String, title: String): EpgSnapshot {
                    val generation = cache.begin(scope)
                    cache.append(listOf(EpgProgrammeRow(scope, generation, id, 100, title, 200, title, null)))
                    cache.appendNames(listOf(EpgChannelNameRow(scope, generation, id, "", id),
                        EpgChannelNameRow(scope, generation, id, "news", "News")))
                    val snapshot = EpgSnapshot(scope, scope, generation, 0, 1000, 100,
                        bindingRevision = cache.bindingRevision(scope, generation) {})
                    cache.publish(snapshot, notify = false) {}
                    return snapshot
                }
                val a = publish(epgFeedScope("https://example.test/a"), "a", "A")
                val b = publish(epgFeedScope("https://example.test/b"), "b", "B")
                cache.publishManifest("global", listOf(0 to a, 1 to b)) {}
                fun read(scopes: Set<String>?, manual: String? = null) =
                    cache.readResolved(GLOBAL_EPG_SCOPE, "global", null, listOf("News"), manual, 100, 200, scopes)
                        .singleOrNull()?.title
                assertEquals("A", read(setOf(a.sourceId)))
                assertEquals("B", read(setOf(b.sourceId)))
                assertNull(read(setOf(a.sourceId), "b"))
                assertEquals("B", read(null, "b"))
                assertEquals(listOf("a"), cache.searchChannels(GLOBAL_EPG_SCOPE, "global", "News", setOf(a.sourceId)).map { it.channelId })
                assertEquals(listOf("b"), cache.searchChannels(GLOBAL_EPG_SCOPE, "global", "News", setOf(b.sourceId)).map { it.channelId })
                assertEquals(b.sourceId, cache.searchChannels(GLOBAL_EPG_SCOPE, "global", "News", setOf(b.sourceId)).single().feedScope)
                assertTrue(cache.searchChannels(GLOBAL_EPG_SCOPE, "global", "News", emptySet()).isEmpty())
                val count = db.epg().bindingCount()
                cache.trimMemory()
                assertEquals("A", read(setOf(a.sourceId)))
                assertEquals("B", read(setOf(b.sourceId)))
                assertNull(read(setOf(a.sourceId), "b"))
                assertEquals("B", read(null, "b"))
                assertEquals(count, db.epg().bindingCount())
                assertFalse(cache.aliasIndexReady())
            }
    }

    @Test fun migrationAddsBindingTableWithoutDeletingSnapshot() {
        val helper = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(RuntimeEnvironment.getApplication())
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(7) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE epg_snapshots (sourceId TEXT NOT NULL PRIMARY KEY, generation TEXT NOT NULL)")
                        db.execSQL("INSERT INTO epg_snapshots VALUES ('source','old')")
                    }
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                }).build())
        try {
            val database = helper.writableDatabase
            EpgCacheDatabase.MIGRATION_7_8.migrate(database)
            database.query("SELECT generation,bindingRevision FROM epg_snapshots").use {
                assertTrue(it.moveToFirst())
                assertEquals("old", it.getString(0))
                assertTrue(it.isNull(1))
            }
            database.execSQL("INSERT INTO epg_bindings VALUES ('source','revision','key',NULL,'MISSING')")
            database.query("SELECT COUNT(*) FROM epg_bindings").use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
            }
        } finally { helper.close() }
    }

    @Test fun exactAndManualMatchesDoNotBuildAliasIndexBeforeFirstGuideRead() {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), EpgCacheDatabase::class.java)
            .allowMainThreadQueries().build().closing { db ->
                val cache = EpgCacheStore(db)
                val generation = cache.begin("source")
                cache.append(listOf(row("source", generation, "Programme")))
                cache.appendNames(listOf(EpgChannelNameRow("source", generation, "channel", "", "Example Channel")))
                val snapshot = EpgSnapshot("source", "key", generation, 0, 1000, 100)
                cache.publish(snapshot) {}
                assertEquals("channel", cache.resolveChannel(snapshot, "channel", emptyList(), null))
                assertEquals("channel", cache.resolveChannel(snapshot, null, emptyList(), "channel"))
                assertFalse(cache.aliasIndexReady())
                assertEquals("channel", cache.resolveChannel(snapshot, null, listOf("Example Channel"), null))
                assertTrue(cache.aliasIndexReady())
                assertNull(cache.resolveChannel(snapshot, "channel", emptyList(), "missing"))
            }
    }

    @Test fun memoryTrimPreservesPublishedGuideAndMatching() {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), EpgCacheDatabase::class.java)
            .allowMainThreadQueries().build().closing { db ->
                val cache = EpgCacheStore(db)
                val generation = cache.begin("source")
                cache.append(listOf(row("source", generation, "Programme")))
                cache.appendNames(listOf(EpgChannelNameRow("source", generation, "channel", "", "channel")))
                val snapshot = EpgSnapshot("source", "key", generation, 0, 1000, 100)
                cache.publish(snapshot) {}
                val revision = cache.revision.value
                assertEquals("channel", cache.resolveChannel(snapshot, "channel", emptyList(), null))
                assertEquals("Programme", cache.programmes(snapshot, "channel", 100, 200).single().title)
                assertTrue(cache.windowStats().bytes > 0)
                cache.trimMemory()
                assertEquals(0L, cache.windowStats().bytes)
                assertEquals(revision, cache.revision.value)
                assertEquals(generation, cache.snapshot("source")!!.generation)
                assertEquals("channel", cache.resolveChannel(snapshot, "channel", emptyList(), null))
                assertEquals("Programme", cache.programmes(snapshot, "channel", 100, 200).single().title)
            }
    }

    @Test fun archiveIdsSurviveSingleAndBulkInsertsWithoutChangingProgrammeIdentity() {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), EpgCacheDatabase::class.java)
            .allowMainThreadQueries().build().closing { db ->
                val cache = EpgCacheStore(db)
                val generation = cache.begin("source")
                fun entry(i: Int) = EpgProgrammeRow("source", generation, "channel", 100L + i,
                    "p$i", 500L + i, "Title", null, if (i % 2 == 0) "record-$i" else null)
                cache.append(listOf(entry(0)))
                cache.append((1..105).map(::entry))
                val snapshot = EpgSnapshot("source", "key", generation, 0, 1000, 100)
                cache.publish(snapshot) {}
                val rows = cache.programmes(snapshot, "channel", 0, 1000)
                assertEquals(106, rows.size)
                assertEquals((0..105).map { if (it % 2 == 0) "record-$it" else null }, rows.map { it.catchupId })
                assertEquals((0..105).map { "p$it" }, rows.map { it.programmeId })
            }
    }

    @Test fun migrationAddsNullableIdWithoutDeletingOldRows() {
        val helper = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(RuntimeEnvironment.getApplication())
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(6) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE epg_programmes (programmeId TEXT NOT NULL PRIMARY KEY)")
                        db.execSQL("INSERT INTO epg_programmes VALUES ('old')")
                    }
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                }).build())
        try {
            val database = helper.writableDatabase
            EpgCacheDatabase.MIGRATION_6_7.migrate(database)
            database.query("SELECT programmeId,catchupId FROM epg_programmes").use {
                assertTrue(it.moveToFirst())
                assertEquals("old", it.getString(0))
                assertTrue(it.isNull(1))
            }
        } finally { helper.close() }
    }

    @Test fun stagingIsInvisibleAndFailedPublishPreservesLastGoodGeneration() {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), EpgCacheDatabase::class.java)
            .allowMainThreadQueries().build().closing { db ->
                val cache = EpgCacheStore(db)
                val first = cache.begin("source")
                cache.append(listOf(row("source", first, "first")))
                val old = EpgSnapshot("source", "key", first, 0, 1000, 100)
                cache.publish(old) {}
                val next = cache.begin("source")
                cache.append(listOf(row("source", next, "next")))
                assertEquals(first, cache.snapshot("source")!!.generation)
                assertEquals("first", cache.programmes(old, "channel", 100, 200).single().title)
                var checks = 0
                assertThrows(IllegalStateException::class.java) {
                    cache.publish(EpgSnapshot("source", "key", next, 0, 1000, 200)) {
                        if (++checks == 2) throw IllegalStateException("cancel before commit")
                    }
                }
                cache.discard("source", next)
                assertEquals(first, cache.snapshot("source")!!.generation)
                assertEquals("first", cache.programmes(old, "channel", 100, 200).single().title)
                val last = cache.begin("source")
                cache.append(listOf(row("source", last, "last"), row("source", last, "last")))
                cache.publish(EpgSnapshot("source", "key", last, 0, 1000, 300)) {}
                assertTrue(cache.programmes(old, "channel", 100, 200).isEmpty())
                assertEquals("last", cache.programmes(cache.snapshot("source")!!, "channel", 100, 200).single().title)
                assertTrue(cache.programmes(cache.snapshot("source")!!, "channel", 200, 300).isEmpty())
            }
    }

    @Test fun cacheSurvivesReopeningAndDeletedSourceCanBePruned() {
        val context = RuntimeEnvironment.getApplication()
        val name = "epg-test-" + UUID.randomUUID() + ".db"
        fun open() = Room.databaseBuilder(context, EpgCacheDatabase::class.java, name)
            .allowMainThreadQueries().build()
        try {
            open().closing { db ->
                val cache = EpgCacheStore(db)
                for (source in listOf("keep", "remove")) {
                    val generation = cache.begin(source)
                    cache.append(listOf(row(source, generation, source)))
                    cache.publish(EpgSnapshot(source, "key", generation, 0, 1000, 100)) {}
                }
            }
            open().closing { db ->
                val cache = EpgCacheStore(db)
                val old = cache.snapshot("keep")!!
                assertEquals("keep", cache.programmes(old, "channel", 100, 200).single().title)
                cache.prune(setOf("keep"))
                assertNull(cache.snapshot("remove"))
                assertEquals("keep", cache.programmes(old, "channel", 100, 200).single().title)
            }
        } finally { context.deleteDatabase(name) }
    }
    @Test fun channelIconUsesPublishedGenerationAndManualMapping() {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), EpgCacheDatabase::class.java)
            .allowMainThreadQueries().build().closing { db ->
                val cache = EpgCacheStore(db)
                val first = cache.begin("source")
                cache.append(listOf(row("source", first, "first")))
                cache.appendNames(listOf(EpgChannelNameRow("source", first, "channel", "", "channel", "https://example.test/one.png")))
                cache.publish(EpgSnapshot("source", "key", first, 0, 1000, 100)) {}
                assertEquals("https://example.test/one.png",
                    cache.channelIcon("source", "key", null, emptyList(), "channel", true))
                val hits = cache.iconCacheHits()
                assertEquals("https://example.test/one.png",
                    cache.channelIcon("source", "key", "channel", listOf("Different label"), null, true))
                assertEquals(hits + 1, cache.iconCacheHits())
                val next = cache.begin("source")
                cache.append(listOf(row("source", next, "next")))
                cache.appendNames(listOf(EpgChannelNameRow("source", next, "channel", "", "channel", "https://example.test/two.png")))
                assertEquals("https://example.test/one.png",
                    cache.channelIcon("source", "key", "channel", emptyList(), null, false))
                cache.publish(EpgSnapshot("source", "key", next, 0, 1000, 200)) {}
                assertEquals("https://example.test/two.png",
                    cache.channelIcon("source", "key", "channel", emptyList(), null, true))
                assertNull(cache.channelIcon("source", "other", "channel", emptyList(), null, true))
                cache.clear()
                assertNull(cache.channelIcon("source", "key", "channel", emptyList(), null, true))
            }
    }

    @Test fun publicationRetiresOldRowsWithoutDeletingThemAndCleanupIsBounded() {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), EpgCacheDatabase::class.java)
            .allowMainThreadQueries().build().closing { db ->
                val cache = EpgCacheStore(db)
                val old = cache.begin("source")
                cache.append((0 until 11).map { row("source", old, "old-$it") })
                cache.publish(EpgSnapshot("source", "key", old, 0, 1000, 100)) {}
                val next = cache.begin("source")
                cache.append(listOf(row("source", next, "new")))
                cache.publish(EpgSnapshot("source", "key", next, 0, 1000, 200)) {}
                assertEquals(11L, db.epg().countProgrammes("source", old))
                assertEquals("new", cache.readPublished("source", "key", "channel", 100, 200).single().title)
                assertEquals(3, cache.cleanupRetiredBatch(3))
                assertEquals(8L, db.epg().countProgrammes("source", old))
                while (cache.cleanupRetiredBatch(3) != null) { }
                assertEquals(0L, db.epg().countProgrammes("source", old))
                assertEquals(1L, db.epg().countProgrammes("source", next))
                val abandoned = cache.begin("source")
                cache.append(listOf(row("source", abandoned, "abandoned")))
                val reopened = EpgCacheStore(db)
                while (reopened.cleanupRetiredBatch(3) != null) { }
                assertEquals(0L, db.epg().countProgrammes("source", abandoned))
                assertEquals(1L, db.epg().countProgrammes("source", next))
            }
    }
    @Test fun manifestProtectsPreviousFeedGenerationUntilPointerSwitch() {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), EpgCacheDatabase::class.java)
            .allowMainThreadQueries().build().closing { db ->
                val cache = EpgCacheStore(db)
                val source = epgFeedScope("https://example.test/guide")
                fun stage(title: String): EpgSnapshot {
                    val generation = cache.begin(source)
                    cache.append(listOf(row(source, generation, title)))
                    cache.appendNames(listOf(EpgChannelNameRow(source, generation, "channel", "", "channel")))
                    return EpgSnapshot(source, source, generation, 0, 1000, 100, 1, 1, 100, 200)
                }
                val first = stage("old")
                cache.publish(first, notify = false) {}
                cache.publishManifest("global", listOf(0 to first)) {}
                val second = stage("new")
                cache.publish(second, notify = false) {}
                while (cache.cleanupRetiredBatch(3) != null) { }
                assertEquals(1L, db.epg().countProgrammes(source, first.generation))
                assertEquals("old", cache.readResolved(GLOBAL_EPG_SCOPE, "global", "channel", emptyList(), null, 100, 200).single().title)
                cache.publishManifest("global", listOf(0 to second)) {}
                while (cache.cleanupRetiredBatch(3) != null) { }
                assertEquals(0L, db.epg().countProgrammes(source, first.generation))
                assertEquals("new", cache.readResolved(GLOBAL_EPG_SCOPE, "global", "channel", emptyList(), null, 100, 200).single().title)
            }
    }
    @Test fun selectedFeedOwnsDuplicateChannelForSchedulesAndNowNext() {
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), EpgCacheDatabase::class.java)
            .allowMainThreadQueries().build().closing { db ->
                val cache = EpgCacheStore(db)
                fun publish(url: String, title: String, icon: String? = null): EpgSnapshot {
                    val scope = epgFeedScope(url)
                    val generation = cache.begin(scope)
                    cache.append(listOf(row(scope, generation, title)))
                    cache.appendNames(listOf(EpgChannelNameRow(scope, generation, "channel", "", "channel", icon)))
                    return EpgSnapshot(scope, scope, generation, 0, 1000, 100, 1, 1, 100, 200)
                        .also { cache.publish(it, notify = false) {} }
                }
                val a = publish("https://a.test/guide", "A")
                val b = publish("https://b.test/guide", "B", "https://b.test/icon.png")
                val manifest = cache.publishManifest("global", listOf(0 to a, 1 to b)) {}
                assertEquals("A", cache.readResolved(GLOBAL_EPG_SCOPE, "global", "channel",
                    emptyList(), null, 100, 200).single().title)
                assertEquals("B", cache.readResolved(GLOBAL_EPG_SCOPE, "global", "channel",
                    emptyList(), null, 100, 200, setOf(b.sourceId)).single().title)
                assertTrue(cache.readResolved(GLOBAL_EPG_SCOPE, "global", "channel",
                    emptyList(), null, 100, 200, setOf("missing")).isEmpty())
                assertEquals("https://b.test/icon.png", cache.channelIcon(GLOBAL_EPG_SCOPE, "global",
                    "channel", emptyList(), null, true))
                assertNull(cache.channelIcon(GLOBAL_EPG_SCOPE, "global", "channel",
                    emptyList(), null, true, setOf(a.sourceId)))
                val hits = cache.iconCacheHits()
                assertNull(cache.channelIcon(GLOBAL_EPG_SCOPE, "global", "channel",
                    emptyList(), null, true, setOf(a.sourceId)))
                assertEquals(hits + 1, cache.iconCacheHits())
                assertEquals("https://b.test/icon.png", cache.channelIcon(GLOBAL_EPG_SCOPE, "global",
                    "channel", emptyList(), null, true, setOf(b.sourceId)))
                val key = app.lunatv.core.GuideChannelKey("playlist", "channel")
                val input = GuideInput(listOf("https://a.test/guide", "https://b.test/guide"),
                    0, mapOf(key to "channel"), shared = true, selectedScopes = setOf(b.sourceId))
                assertEquals("B", cache.readSchedules(GLOBAL_EPG_SCOPE, "global", 100, 200,
                    listOf(key), input, emptyMap())!!.second.single().programmes.single().title)
                assertEquals(1L, db.epg().countProgrammes(a.sourceId, a.generation))
                assertEquals(1L, db.epg().countProgrammes(b.sourceId, b.generation))
                assertEquals(manifest.generation, cache.snapshot(GLOBAL_EPG_SCOPE)!!.generation)
            }
    }

}
