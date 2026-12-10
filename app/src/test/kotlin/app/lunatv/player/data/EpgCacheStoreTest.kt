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
