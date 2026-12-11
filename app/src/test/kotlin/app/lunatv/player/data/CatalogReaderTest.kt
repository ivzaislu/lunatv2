package app.lunatv.player.data

import android.app.Application
import androidx.room.Room
import app.lunatv.core.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class CatalogReaderTest {
    private lateinit var db: LunaDatabase
    private lateinit var store: CatalogStore
    private lateinit var epgDb: EpgCacheDatabase
    private val source = Source("source", "Playlist", SourceKind.M3U)

    @Before fun setup() {
        db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), LunaDatabase::class.java)
            .allowMainThreadQueries().build()
        store = CatalogStore(db)
        epgDb = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), EpgCacheDatabase::class.java).build()
        runBlocking {
            db.sources().insert(SourceRow.from(source))
            db.sources().insertConnection(ConnectionRow(source.id, "https://list.test/m3u", userAgent = "Playlist UA"))
        }
    }
    @After fun close() { epgDb.close(); db.close() }

    private fun entry(i: Int, headers: Map<String, String> = emptyMap(), logo: String? = null) = M3uChannel(
        "Channel $i", "https://stream.test/$i?token=private", if (i % 2 == 0) "Even" else null,
        "id-$i", null, logo, "$i", headers, M3uCatchup("default", "https://archive.test/template", 3, null), emptyMap())

    private fun publish(entries: List<M3uChannel>, header: String? = null): CatalogTicket {
        val ticket = store.begin(source.id)
        entries.chunked(100).forEach { batch ->
            val start = ticket.nextOrdinal
            store.append(ticket, batch.mapIndexed { i, entry ->
                CatalogPayload.entry(ticket, start + i, entry)
            })
        }
        store.publish(ticket, entries.size, 0, 0, header)
        return ticket
    }
    private fun reader() = CatalogReader(db)

    @Test fun bindingIssuePagesAreBoundedEvenWhenFilterFindsNothing() = runBlocking {
        val url = "https://example.test/guide.xml"
        val reader = CatalogReader(db) { listOf(url) }
        val ticket = publish((0 until 61).map { entry(it) })
        val catalog = reader.sources.first().single()
        assertEquals(ticket.generation, catalog.generation)
        val cache = EpgCacheStore(epgDb)
        val fingerprint = requireNotNull(reader.globalGuideInput()).fingerprint(null)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val generation = cache.begin(GLOBAL_EPG_SCOPE)
            cache.append(listOf(EpgProgrammeRow(GLOBAL_EPG_SCOPE, generation, "unrelated", 100, "show", 200, "Show", null)))
            cache.publish(EpgSnapshot(GLOBAL_EPG_SCOPE, fingerprint, generation, 0, 1000, 100)) {}
        }
        val epg = EpgService(reader, cache)
        val first = requireNotNull(epg.bindingIssues(catalog, EpgIssueFilter.ALL, "does not exist"))
        assertEquals(0, first.checked)
        assertTrue(first.rows.isEmpty())
        assertNull(first.nextPage)
        val late = requireNotNull(epg.bindingIssues(catalog, EpgIssueFilter.ALL, "Channel 60"))
        assertEquals(1, late.checked)
        assertEquals("Channel 60", late.rows.single().row.title)
        assertNull(late.nextPage)
        val second = requireNotNull(epg.bindingIssues(catalog, EpgIssueFilter.MISSING, "", 1))
        assertEquals(25, second.checked)
        assertEquals(25, second.rows.size)
        assertEquals(2, second.nextPage)
        val last = requireNotNull(epg.bindingIssues(catalog, EpgIssueFilter.ALL, "", 2))
        assertEquals(11, last.checked)
        assertEquals(11, last.rows.size)
        assertNull(last.nextPage)
    }

    @Test fun bindingManagerShowsMatchedChannelsAndDetectsGapsInCurrentWindow() = runBlocking {
        val url = "https://example.test/guide.xml"
        val reader = CatalogReader(db) { listOf(url) }
        publish((0 until 3).map { entry(it) })
        val catalog = reader.sources.first().single()
        val cache = EpgCacheStore(epgDb)
        val fingerprint = requireNotNull(reader.globalGuideInput()).fingerprint(null)
        val now = GuideTimeline.halfHourStart(System.currentTimeMillis())
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val generation = cache.begin(GLOBAL_EPG_SCOPE)
            cache.append(listOf(
                EpgProgrammeRow(GLOBAL_EPG_SCOPE, generation, "id-0", now, "current", now + GuideTimeline.WINDOW_MS, "Current", null),
                EpgProgrammeRow(GLOBAL_EPG_SCOPE, generation, "id-1", now + 6 * 3600000L, "later", now + 7 * 3600000L, "Later", null)))
            cache.publish(EpgSnapshot(GLOBAL_EPG_SCOPE, fingerprint, generation, now, now + 24 * 3600000L, now)) {}
        }
        val epg = EpgService(reader, cache)
        val all = requireNotNull(epg.bindingIssues(catalog, EpgIssueFilter.ALL_CHANNELS, ""))
        assertEquals(3, all.rows.size)
        assertTrue(all.rows[0].hasProgramme)
        assertEquals(EpgMatchKind.EXACT, all.rows[1].match.kind)
        assertFalse(all.rows[1].hasProgramme)
        assertEquals(EpgMatchKind.MISSING, all.rows[2].match.kind)
        val problems = requireNotNull(epg.bindingIssues(catalog, EpgIssueFilter.ALL, ""))
        assertEquals(listOf("Channel 1", "Channel 2"), problems.rows.map { it.row.title })
        val single = requireNotNull(epg.bindingIssues(catalog, EpgIssueFilter.ALL_CHANNELS, "Channel 0"))
        assertEquals("id-0", single.rows.single().match.id)
        assertEquals(single.rows.single(), epg.bindingStatus(single.rows.single().row))
    }

    @Test fun maintenanceIdentityProjectionIncludesDisabledSourcesAndIgnoresRenames() = runBlocking {
        val dao = db.sources()
        assertEquals(listOf(source.id), dao.observeIds().first())
        dao.update(SourceRow.from(source.copy(name = "Renamed")))
        dao.setEnabled(source.id, false)
        assertEquals(listOf(source.id), dao.observeIds().first())
        dao.delete(source.id)
        assertTrue(dao.observeIds().first().isEmpty())
    }

    @Test fun archiveIdIsUsedForBothMarksAndPlaybackWithoutForwardingCrossOriginHeaders() = runBlocking {
        val channel = M3uChannel("Archive", "https://stream.test/live", null, "id", null,
            null, null, mapOf("Authorization" to "Bearer private"),
            M3uCatchup("vod", null, 3, null), emptyMap())
        val ticket = publish(listOf(channel))
        val reader = reader()
        val row = reader.index(CatalogSource(source.id, source.name, ticket.generation, 1)).page(null, 0).single()
        val key = GuideChannelKey.live(row)
        val now = 1_800_000_000_000L
        val programme = GuideProgramme(key, "past", now - 7_200_000L, now - 3_600_000L, "Past",
            catchupId = "https://archive.test/recording?token=private")
        assertEquals(mapOf(key to setOf("past")), reader.archiveProgrammeIds(
            listOf(row.ref), listOf(GuideSchedule(key, listOf(programme))), now))
        val segment = reader.resolveArchiveSegment(row.ref, programme, 0L, now)
        assertEquals(programme.catchupId, segment.stream.url)
        assertTrue(segment.stream.headers.isEmpty())
        assertFalse(segment.serverSeek)
        assertTrue(reader.archiveProgrammeIds(listOf(row.ref),
            listOf(GuideSchedule(key, listOf(programme.copy(catchupId = null)))), now).isEmpty())
    }

    @Test fun archiveDiagnosticDistinguishesMissingDepthTemplateAndRetentionWithoutSecrets() = runBlocking {
        val metadata = listOf(
            M3uCatchup("append", "?utc={utc}&key=private", null, null),
            M3uCatchup("unknown", null, 3, null),
            M3uCatchup("default", "https://archive.test/{unsupported}", 3, null),
            M3uCatchup("append", "?utc={utc}", 1, null),
            M3uCatchup(null, null, null, null),
            M3uCatchup("append", "?utc={utc}", 0, null))
        val ticket = publish(metadata.mapIndexed { i, catchup ->
            M3uChannel("Channel $i", "https://stream.test/$i?key=private", null, "id-$i", null,
                null, null, emptyMap(), catchup, emptyMap())
        })
        val reader = reader()
        val rows = reader.index(CatalogSource(source.id, source.name, ticket.generation, metadata.size)).page(null, 0)
        val now = 1_800_000_000_000L
        suspend fun check(i: Int, at: Long = now): ArchiveDiagnostic {
            val row = rows[i]
            return reader.archiveDiagnostic(row.ref, GuideProgramme(GuideChannelKey.live(row), "past",
                now - 7_200_000L, now - 3_600_000L, "Past"), at)
        }
        assertEquals(ArchiveDiagnostic.UNKNOWN_DEPTH, check(0))
        assertEquals(ArchiveDiagnostic.UNSUPPORTED_MODE, check(1))
        assertEquals(ArchiveDiagnostic.INVALID_TEMPLATE, check(2))
        assertEquals(ArchiveDiagnostic.READY, check(3))
        assertEquals(ArchiveDiagnostic.OUTSIDE_WINDOW, check(3, now + 86_400_000L))
        assertEquals(ArchiveDiagnostic.NOT_FINISHED, check(3, now - 7_200_000L))
        assertEquals(ArchiveDiagnostic.NO_METADATA, check(4))
        assertEquals(ArchiveDiagnostic.NO_METADATA, check(5))
        assertFalse(check(0).toString().contains("private"))
    }

    @Test fun futureArchiveBookmarkDependsOnChannelNotProgrammeEndTime() = runBlocking {
        val metadata = listOf(M3uCatchup("append", "?utc={utc}", 3, null),
            M3uCatchup(null, null, null, null), M3uCatchup("none", null, 3, null),
            M3uCatchup("unknown", null, 3, null), M3uCatchup("vod", "{catchup-id}", 3, null))
        val ticket = publish(metadata.mapIndexed { i, catchup ->
            M3uChannel("Channel $i", "https://stream.test/$i", null, "id-$i", null,
                null, null, emptyMap(), catchup, emptyMap())
        })
        val reader = reader()
        val rows = reader.index(CatalogSource(source.id, source.name, ticket.generation, metadata.size)).page(null, 0)
        val now = 1_800_000_000_000L
        suspend fun can(i: Int, start: Long = now + 10_800_000L): Boolean {
            val row = rows[i]
            return reader.canBookmarkArchive(row.ref, GuideProgramme(GuideChannelKey.live(row), "future",
                start, start + 3_600_000L, "Future"), now)
        }
        assertTrue(can(0))
        assertTrue(can(0, now - 1_000L))
        assertFalse(can(1))
        assertFalse(can(2))
        assertFalse(can(3))
        assertTrue(can(4)) // Future recording ID is not yet available.
        val programme = GuideProgramme(GuideChannelKey.live(rows[0]), "future",
            now + 10_800_000L, now + 14_400_000L, "Future")
        assertEquals(ArchiveDiagnostic.NOT_FINISHED, reader.archiveDiagnostic(rows[0].ref, programme, now))
        assertFalse(reader.canBookmarkArchive(rows[1].ref, programme, now))
        assertFalse(CatalogReader(db, archiveAllowed = { false }).canBookmarkArchive(rows[0].ref, programme, now))
    }

    @Test fun staticArchiveMarksDoNotOutliveRetentionOrAppearBeforeProgrammeEnds() = runBlocking {
        val channel = M3uChannel("Archive", "https://stream.test/live", null, "id", null,
            null, null, emptyMap(), M3uCatchup("default", "https://archive.test/{utc}", 1, null), emptyMap())
        val ticket = publish(listOf(channel))
        val reader = reader()
        val row = reader.index(CatalogSource(source.id, source.name, ticket.generation, 1)).page(null, 0).single()
        val key = GuideChannelKey.live(row)
        val start = 1_800_000_000_000L
        val programme = GuideProgramme(key, "record", start, start + 3_600_000L, "Record")
        suspend fun marks(now: Long) = reader.archiveProgrammeIds(
            listOf(row.ref), listOf(GuideSchedule(key, listOf(programme))), now)
        assertTrue(marks(programme.endMs - 1).isEmpty())
        assertEquals(mapOf(key to setOf("record")), marks(programme.endMs))
        assertEquals(mapOf(key to setOf("record")), marks(start + 86_400_000L))
        assertTrue(marks(start + 86_400_001L).isEmpty())
        // Wall-clock adjustment must not reuse expired eligibility.
        assertEquals(mapOf(key to setOf("record")), marks(programme.endMs))
        assertTrue(marks(programme.endMs - 1).isEmpty())
    }

    @Test fun archiveResolveChecksProgrammeAndDoesNotLeakCrossOriginHeaders() = runBlocking {
        fun channel(i: Int, metadata: M3uCatchup) = M3uChannel(
            "Archive channel $i", "https://stream.test/$i?token=private", null, "id-$i", null,
            null, null, mapOf("Authorization" to "Bearer private", "Cookie" to "session=private"), metadata, emptyMap())
        val ticket = publish(listOf(
            channel(0, M3uCatchup("append", "?utc={utc}&duration={duration}", 3, null)),
            channel(1, M3uCatchup("default", "https://archive.test/{utc}", 3, null))))
        val reader = reader()
        val rows = reader.index(CatalogSource(source.id, source.name, ticket.generation, 2)).page(null, 0)
        val now = 1_800_000_000_000L
        fun programme(row: PlaylistListing) = GuideProgramme(GuideChannelKey.live(row), "past",
            now - 7_200_000L, now - 3_600_000L, "Past")
        val first = reader.resolveArchive(rows[0].ref, programme(rows[0]), now)
        assertEquals("https://stream.test/0?token=private&utc=" + (now - 7_200_000L) / 1000L + "&duration=3600", first.url)
        assertEquals("Bearer private", first.headers["Authorization"])
        assertEquals("Playlist UA", first.headers["User-Agent"])
        val second = reader.resolveArchive(rows[1].ref, programme(rows[1]), now)
        assertTrue(second.headers.isEmpty())
        try {
            reader.resolveArchive(rows[0].ref, programme(rows[1]), now)
            fail("Wrong channel")
        } catch (e: ProviderException) { assertEquals(ProviderFailure.UNSUPPORTED, e.reason) }
        publish(listOf(channel(0, M3uCatchup("append", "?utc={utc}", 3, null))))
        try {
            reader.resolveArchive(rows[0].ref, programme(rows[0]), now)
            fail("Stale generation")
        } catch (e: ProviderException) { assertEquals(ProviderFailure.UNSUPPORTED, e.reason) }
    }

    @Test fun archiveMarksRequireSupportedMetadataFinishedProgrammeAndPublishedGeneration() = runBlocking {
        fun channel(i: Int, metadata: M3uCatchup) = M3uChannel(
            "Archive channel $i", "https://stream.test/$i", null, "id-$i", null,
            null, null, emptyMap(), metadata, emptyMap())
        val valid = M3uCatchup("append", "?utc={utc}&duration={duration}", 3, null)
        val invalid = M3uCatchup("default", "https://archive.test/static", 3, null)
        val ticket = publish(listOf(channel(0, valid), channel(1, invalid)))
        val reader = reader()
        val rows = reader.index(CatalogSource(source.id, source.name, ticket.generation, 2)).page(null, 0)
        val keys = rows.map(GuideChannelKey::live)
        val now = 1_800_000_000_000L
        fun schedule(key: GuideChannelKey) = GuideSchedule(key, listOf(
            GuideProgramme(key, "past", now - 7_200_000L, now - 3_600_000L, "Past"),
            GuideProgramme(key, "current", now - 1_000L, now + 1_000L, "Current"),
            GuideProgramme(key, "future", now + 1_000L, now + 2_000L, "Future"),
            GuideProgramme(key, "expired", now - 4 * 86_400_000L, now - 4 * 86_400_000L + 3_600_000L, "Expired")
        ))
        val refs = rows.map { it.ref }
        val schedules = keys.map(::schedule)
        assertEquals(mapOf(keys[0] to setOf("past")), reader.archiveProgrammeIds(refs, schedules, now))
        assertTrue(reader.archiveProgrammeIds(refs, emptyList(), now).isEmpty())
        publish(listOf(channel(2, valid)))
        try {
            reader.archiveProgrammeIds(refs, schedules, now)
            fail("Superseded archive references must be rejected")
        } catch (_: CatalogChanged) {}
    }

    @Test fun scansAcrossPagesAndNeverReturnsStagingMetadata() = runBlocking {
        val old = publish((0..100).map { entry(it) })
        val next = store.begin(source.id)
        store.append(next, listOf(CatalogPayload.entry(next, 0, entry(999))))
        val index = reader().index(CatalogSource(source.id, source.name, old.generation, 101))
        assertEquals(101, index.count)
        assertEquals("Channel 100", index.page(null, 2).single().title)
        assertTrue(index.page(null, 0).all { it.ref.generation == old.generation })
        assertEquals(listOf("Even", ""), index.groups.map { it.name })
        assertFalse(index.page(null, 0).toString().contains("private"))
    }

    @Test fun resolvesFreshPayloadAndPreservesEntryHeadersWithUserAgentPrecedence() = runBlocking {
        val ticket = publish(listOf(entry(0, mapOf("Authorization" to "Bearer private", "Cookie" to "session=value")),
            entry(1, mapOf("User-Agent" to "Entry UA", "Referer" to "https://referer.test/"))))
        val reader = reader()
        val rows = reader.index(CatalogSource(source.id, source.name, ticket.generation, 2)).page(null, 0)
        val first = reader.resolve(rows[0].ref)
        assertEquals("https://stream.test/0?token=private", first.url)
        assertEquals("Bearer private", first.headers["Authorization"])
        assertEquals("Playlist UA", first.headers["User-Agent"])
        reader.resolve(rows[0].ref)
        val second = reader.resolve(rows[1].ref)
        assertEquals("Entry UA", second.headers["User-Agent"])
    }

    @Test fun nonStalkerRowsDoNotUseNativeGuide() = runBlocking {
        val ticket = publish(listOf(entry(0), entry(1)))
        val reader = reader()
        val rows = reader.index(CatalogSource(source.id, source.name, ticket.generation, 2)).page(null, 0)
        val repository = XmltvGuideRepository(reader, rows, EpgCacheStore(epgDb))
        val window = GuideWindow(1_800_000_000_000L, 1_800_003_600_000L)
        for (row in rows) {
            assertFalse(reader.mayHaveNativeGuide(row.ref))
            assertNull(repository.nativeCached(GuideChannelKey.live(row), window))
            assertNull(repository.nativeOnDemand(GuideChannelKey.live(row), window, force = true))
        }
    }

    @Test fun playlistLogoPreloadCachesOnlyPublishedUrlMetadataIncludingAbsentUrls() = runBlocking {
        publish(listOf(entry(0, logo = "https://img.test/one.png"), entry(1)))
        val reader = reader()
        val source = reader.sources.first().single()
        val rows = reader.index(source).page(null, 0)
        assertEquals(2, reader.preloadLogoMetadata(source, listOf(0, 1)))
        assertEquals(0, reader.preloadLogoMetadata(source, listOf(0, 1)))
        val hits = reader.logoMetadataHits()
        assertEquals("https://img.test/one.png", reader.logo(rows[0].ref))
        assertNull(reader.logo(rows[1].ref))
        assertEquals(hits + 2, reader.logoMetadataHits())
        reader.trimMemory()
        assertEquals(2, reader.preloadLogoMetadata(source, listOf(0, 1)))
        publish(listOf(entry(0, logo = "https://img.test/new.png")))
        assertNull(reader.logo(rows[0].ref))
        val latest = reader.sources.first().single()
        assertEquals(1, reader.preloadLogoMetadata(latest, listOf(0)))
        assertEquals("https://img.test/new.png", reader.logo(reader.index(latest).page(null, 0).single().ref))
    }

    @Test fun logoIsReadOnDemandAndOldGenerationCannotResolveIt() = runBlocking {
        val ticket = publish(listOf(entry(0, logo = "https://img.test/logo.png?token=private")))
        val reader = reader()
        val row = reader.index(CatalogSource(source.id, source.name, ticket.generation, 1)).page(null, 0).single()
        assertFalse(row.toString().contains("private"))
        assertEquals("https://img.test/logo.png?token=private", reader.logo(row.ref))
        val hits = reader.logoMetadataHits()
        assertEquals("https://img.test/logo.png?token=private", reader.logo(row.ref))
        assertEquals(hits + 1, reader.logoMetadataHits())
        publish(listOf(entry(1, logo = "https://img.test/other.png")))
        assertNull(reader.logo(row.ref))
    }

    @Test fun logoRouteValidationRejectsChangedConnectionAndDisabledOrReimportedSource() = runBlocking {
        val ticket = publish(listOf(entry(0)))
        val reader = CatalogReader(db)
        val ref = reader.index(CatalogSource(source.id, source.name, ticket.generation, 1))
            .page(null, 0).single().ref
        val version = db.catalog().logoVersions().first().single()
        assertTrue(reader.isPublished(ref, version.revision))
        assertFalse(reader.isPublished(ref, null))
        db.sources().updateConnection(ConnectionRow(source.id, "https://list.test/m3u", revision = "changed"))
        assertFalse(reader.isPublished(ref, version.revision))
        assertTrue(reader.isPublished(ref, "changed"))
        db.sources().setEnabled(source.id, false)
        assertFalse(reader.isPublished(ref, "changed"))
        assertTrue(db.catalog().logoVersions().first().isEmpty())
        db.sources().setEnabled(source.id, true)
        publish(listOf(entry(0)))
        assertFalse(reader.isPublished(ref, "changed"))
    }

    @Test fun guideMetadataIsSharedByBatchAndSingleChannelReads() = runBlocking {
        val ticket = publish(listOf(entry(0), entry(1)))
        val reader = CatalogReader(db) { listOf("https://example.test/guide.xml") }
        val rows = reader.index(CatalogSource(source.id, source.name, ticket.generation, 2)).page(null, 0)
        val refs = rows.map { it.ref }
        val batch = requireNotNull(reader.guideInput(refs))
        val hits = reader.guideMetadataHits()
        val key = GuideChannelKey.live(rows[1])
        val single = requireNotNull(reader.guideInput(listOf(refs[1])))
        assertEquals(batch.ids[key], single.ids[key])
        assertEquals(batch.names[key], single.names[key])
        assertEquals(hits + 1, reader.guideMetadataHits())
        reader.trimMemory()
        assertEquals(batch.ids[key], reader.guideInput(listOf(refs[1]))!!.ids[key])
        assertEquals(hits + 1, reader.guideMetadataHits())
        publish(listOf(entry(0)))
        assertTrue(runCatching { reader.guideInput(refs) }.exceptionOrNull() is CatalogChanged)
    }

    @Test fun disabledLiveUnselectedAndSupersededReferencesCannotPlayAnotherEntry() = runBlocking {
        val ticket = publish(listOf(entry(0)))
        val reader = reader()
        val old = reader.index(CatalogSource(source.id, source.name, ticket.generation, 1)).page(null, 0).single().ref
        db.sources().setEnabled(source.id, false)
        try { reader.resolve(old); fail("Disabled source must be rejected") }
        catch (e: ProviderException) { assertEquals(ProviderFailure.UNSUPPORTED, e.reason) }
        db.sources().update(SourceRow.from(source.copy(loadLive = false)))
        try { reader.resolve(old); fail("Live selection is required") }
        catch (e: ProviderException) { assertEquals(ProviderFailure.UNSUPPORTED, e.reason) }
        db.sources().update(SourceRow.from(source))
        publish(listOf(entry(999)))
        try { reader.resolve(old); fail("Old ordinal must never target a new generation") }
        catch (e: ProviderException) { assertEquals(ProviderFailure.UNSUPPORTED, e.reason) }
        try { reader.index(CatalogSource(source.id, source.name, ticket.generation, 1)); fail("Old index") }
        catch (_: CatalogChanged) { }
    }

    @Test fun indexUsesOnlyMetadataAndMalformedHeadersDoNotLeakSecrets() = runBlocking {
        val ticket = publish(listOf(entry(0, mapOf("Authorization" to "Bearer private"))))
        db.openHelper.writableDatabase.execSQL("UPDATE catalog_entries SET headersJson = ?",
            arrayOf("https://private.test/?token=secret"))
        val reader = CatalogReader(db)
        val index = reader.index(CatalogSource(source.id, source.name, ticket.generation, 1))
        assertEquals(1, index.count)
        try { reader.resolve(index.page(null, 0).single().ref); fail("Unreadable auth") }
        catch (e: ProviderException) {
            assertEquals(ProviderFailure.STORAGE, e.reason)
            assertFalse(e.stackTraceToString().contains("private.test"))
            assertFalse(e.stackTraceToString().contains("token=secret"))
        }
        val invalid = publish(listOf(entry(1, mapOf("Host" to "other.test"))))
        val ref = reader.index(CatalogSource(source.id, source.name, invalid.generation, 1)).page(null, 0).single().ref
        try { reader.resolve(ref); fail("Invalid header") }
        catch (e: ProviderException) { assertEquals(ProviderFailure.STORAGE, e.reason) }
    }

    @Test fun availableSourcesRespectEnabledKindAndLiveFlags() = runBlocking {
        publish(listOf(entry(0)))
        val reader = reader()
        assertEquals(source.id, reader.sources.first().single().sourceId)
        db.sources().setEnabled(source.id, false)
        assertTrue(reader.sources.first().isEmpty())
        db.sources().update(SourceRow.from(source.copy(loadLive = false)))
        assertTrue(reader.sources.first().isEmpty())
        db.sources().update(SourceRow.from(source.copy(kind = SourceKind.STALKER)))
        assertEquals(source.id, reader.sources.first().single().sourceId)
        db.sources().update(SourceRow.from(source.copy(kind = SourceKind.STALKER, loadLive = false)))
        assertTrue(reader.sources.first().isEmpty())
        db.sources().update(SourceRow.from(source.copy(kind = SourceKind.VPORTAL)))
        assertTrue(reader.sources.first().isEmpty())
        db.sources().update(SourceRow.from(source.copy(kind = SourceKind.XTREAM)))
        assertEquals(source.id, reader.sources.first().single().sourceId)
    }

    @Test fun guideLoadsRealProgrammesWithExactIdsAndCachesAdjacentWindow() = runBlocking {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            val from = XmltvTime.parse("20261206120000")!!
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""<tv>
                <programme channel="id-0" start="20261206120000" stop="20261206130000"><title>News</title></programme>
                <programme channel="id-0" start="20261206140000" stop="20261206150000"><title>Later</title></programme>
                <programme channel="ID-1" start="20261206120000" stop="20261206130000"><title>Wrong match</title></programme>
            </tv>"""))
            val header = CatalogPayload.header(M3uHeader(listOf(server.url("/xmltv").toString()), emptyMap()))
            val ticket = publish(listOf(entry(0), entry(1)), header)
            val reader = reader()
            val rows = reader.index(CatalogSource(source.id, source.name, ticket.generation, 2)).page(null, 0)
            val keys = rows.map(GuideChannelKey::live)
            val store = EpgCacheStore(epgDb)
            val guide = XmltvGuideRepository(reader, rows, store) { from }
            val first = guide.schedules(keys, GuideWindow(from, from + 7200000))
            assertEquals("News", first[0].programmes.single().title)
            assertTrue(first[1].programmes.isEmpty())
            val later = XmltvGuideRepository(reader, rows, store) { from }.schedules(listOf(keys[0]), GuideWindow(from + 7200000, from + 14400000))
            assertEquals("Later", later[0].programmes.single().title)
            assertEquals(1, server.requestCount)
            server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(503))
            guide.requestRefresh()
            val fallback = guide.schedules(keys, GuideWindow(from, from + 7200000))
            assertEquals("News", fallback[0].programmes.single().title)
            assertEquals(GuideCacheStatus.STALE, guide.status.value)
            assertEquals(2, server.requestCount)
            val stale = XmltvGuideRepository(reader, rows, store) { from + 7 * 3600000L }
            assertEquals("News", stale.schedules(keys, GuideWindow(from, from + 7200000))[0].programmes.single().title)
            assertEquals(GuideCacheStatus.STALE, stale.status.value)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun guideOverrideAndShiftTakePrecedenceAndOldGenerationFails() = runBlocking {
        val header = CatalogPayload.header(M3uHeader(listOf("https://guide.test/header"), emptyMap()))
        val ticket = publish(listOf(entry(0)), header)
        val reader = reader()
        val ref = reader.index(CatalogSource(source.id, source.name, ticket.generation, 1)).page(null, 0).single().ref
        assertEquals("https://guide.test/header", reader.guideInput(listOf(ref))?.urls?.single())
        db.sources().updateConnection(ConnectionRow(source.id, "https://list.test/m3u",
            epgUrl = "https://guide.test/override", epgShiftMinutes = 60))
        val input = reader.guideInput(listOf(ref))!!
        assertEquals("https://guide.test/override", input.urls.single())
        assertEquals(60, input.shiftMinutes)
        assertEquals("id-0", input.ids[GuideChannelKey(source.id, ref.stableId)])
        publish(listOf(entry(999)), header)
        try { reader.guideInput(listOf(ref)); fail("Old generation must not read EPG") }
        catch (_: CatalogChanged) {}
    }

    @Test fun sourceRefreshPopulatesAllChannelsAndNowNextNeverDownloads() = runBlocking {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            val from = XmltvTime.parse("20261206120000")!!
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""<tv>
                <programme channel="id-0" start="20261206110000" stop="20261206120000"><title>Previous</title></programme>
                <programme channel="id-0" start="20261206120000" stop="20261206130000"><title>Current</title></programme>
                <programme channel="id-0" start="20261206130000" stop="20261206140000"><title>Next</title></programme>
                <programme channel="id-1" start="20261206120000" stop="20261206130000"><title>Other channel</title></programme>
            </tv>"""))
            val header = CatalogPayload.header(M3uHeader(listOf(server.url("/xmltv").toString()), emptyMap()))
            val ticket = publish(listOf(entry(0), entry(1)), header)
            val reader = reader()
            val source = CatalogSource(source.id, source.name, ticket.generation, 2)
            val rows = reader.index(source).page(null, 0)
            val cache = EpgCacheStore(epgDb)
            val service = EpgService(reader, cache)
            assertNull(service.nowNext(rows[0].ref, from))
            assertEquals(0, server.requestCount)
            val refresh = XmltvGuideRepository(reader, emptyList(), cache) { from }
            refresh.refreshSource(source)
            refresh.refreshSource(source)
            val now = service.nowNext(rows[0].ref, from)!!
            assertEquals("Current", now.current?.title)
            assertEquals("Next", now.next?.title)
            assertEquals("Next", service.nowNext(rows[0].ref, from + 3600000)?.current?.title)
            assertEquals("Other channel", service.nowNext(rows[1].ref, from)?.current?.title)
            assertEquals(1, server.requestCount)

            // Published data remains visible during an unpublished import.
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val staging = cache.begin(source.sourceId)
                cache.append(listOf(EpgProgrammeRow(source.sourceId, staging, "id-0", from,
                    "staging", from + 3600000L, "Unpublished", null)))
                assertEquals("Current", service.nowNext(rows[0].ref, from)?.current?.title)
                cache.discard(source.sourceId, staging)
            }
            publish(listOf(entry(0), entry(1)), header)
            assertNull(service.nowNext(rows[0].ref, from))
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun initialRefreshFailureIsThrottledButManualRetryWorks() = runBlocking {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            val from = XmltvTime.parse("20261206120000")!!
            server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(503))
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""<tv>
                <programme channel="id-0" start="20261206120000" stop="20261206130000"><title>Recovered</title></programme>
            </tv>"""))
            val ticket = publish(listOf(entry(0)), CatalogPayload.header(M3uHeader(
                listOf(server.url("/xmltv").toString()), emptyMap())))
            val reader = reader()
            val source = CatalogSource(source.id, source.name, ticket.generation, 1)
            val rows = reader.index(source).page(null, 0)
            val cache = EpgCacheStore(epgDb)
            val guide = XmltvGuideRepository(reader, rows, cache) { from }
            val keys = rows.map(GuideChannelKey::live)
            val window = GuideWindow(from, from + 3600000)
            assertTrue(runCatching { guide.schedules(keys, window) }.isFailure)
            assertTrue(runCatching { guide.schedules(keys, window) }.isFailure)
            assertEquals(1, server.requestCount)
            guide.requestRefresh()
            assertEquals("Recovered", guide.schedules(keys, window).single().programmes.single().title)
            assertEquals(2, server.requestCount)
        }
    }

    @Test fun multipleFeedsFillMissingChannelsWithFirstFeedPriorityAndAtomicFailure() = runBlocking {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            val from = XmltvTime.parse("20261206120000")!!
            val one = """<tv><programme channel="id-0" start="20261206120000" stop="20261206130000"><title>First feed</title></programme></tv>"""
            val two = """<tv>
                <programme channel="id-0" start="20261206120000" stop="20261206130000"><title>Conflicting feed</title></programme>
                <programme channel="id-1" start="20261206120000" stop="20261206130000"><title>Second feed</title></programme>
            </tv>"""
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody(one))
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody(two))
            val first = server.url("/one").toString()
            val second = server.url("/two").toString()
            val header = CatalogPayload.header(M3uHeader(listOf(first, first, second), emptyMap()))
            val ticket = publish(listOf(entry(0), entry(1)), header)
            val reader = reader()
            val rows = reader.index(CatalogSource(source.id, source.name, ticket.generation, 2)).page(null, 0)
            val keys = rows.map(GuideChannelKey::live)
            assertEquals(listOf(first, second), reader.guideInput(rows.map { it.ref })!!.urls)
            val guide = XmltvGuideRepository(reader, rows, EpgCacheStore(epgDb)) { from }
            val window = GuideWindow(from, from + 3600000)
            val data = guide.schedules(keys, window)
            assertEquals("First feed", data[0].programmes.single().title)
            assertEquals("Second feed", data[1].programmes.single().title)
            assertEquals(2, server.requestCount)
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody(one.replace("First feed", "New first feed")))
            server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(503))
            guide.requestRefresh()
            val saved = guide.schedules(keys, window)
            assertEquals("First feed", saved[0].programmes.single().title)
            assertEquals("Second feed", saved[1].programmes.single().title)
            assertEquals(GuideCacheStatus.STALE, guide.status.value)
            assertEquals(4, server.requestCount)
        }
    }
    @Test fun configuredFreshnessManualRefreshAndCacheClear() = runBlocking {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            val from = XmltvTime.parse("20261206120000")!!
            val body = """<tv><programme channel="id-0" start="20261206120000" stop="20261206150000"><title>Show</title></programme></tv>"""
            repeat(3) { server.enqueue(okhttp3.mockwebserver.MockResponse().setBody(body)) }
            val ticket = publish(listOf(entry(0)), CatalogPayload.header(M3uHeader(
                listOf(server.url("/xmltv").toString()), emptyMap())))
            val reader = reader()
            val source = CatalogSource(source.id, source.name, ticket.generation, 1)
            val rows = reader.index(source).page(null, 0)
            val cache = EpgCacheStore(epgDb)
            var now = from
            var prefs = GuidePreferences(automaticRefresh = false, refreshHours = 1)
            val repo = XmltvGuideRepository(reader, rows, cache, preferences = { prefs }, clock = { now })
            assertEquals(GuideCacheStatus.READY, repo.refreshSource(source))
            now += 3600000L
            prefs = prefs.copy(refreshHours = 3)
            assertEquals(GuideCacheStatus.READY, repo.refreshSource(source))
            assertEquals(1, server.requestCount)
            prefs = prefs.copy(refreshHours = 1)
            assertEquals(GuideCacheStatus.READY, repo.refreshSource(source))
            assertEquals(2, server.requestCount)
            assertEquals(GuideCacheStatus.READY, repo.refreshSource(source, force = true))
            assertEquals(3, server.requestCount)
            val service = EpgService(reader, cache, kotlinx.coroutines.flow.flowOf(prefs))
            assertEquals(now, service.lastUpdated(source))
            assertNotNull(service.nowNext(rows.single().ref, now))
            service.clearCache(source.sourceId)
            assertNull(service.lastUpdated(source))
            assertNull(service.nowNext(rows.single().ref, now))
            assertEquals(1, reader.index(source).count)
        }
    }
    @Test fun globalGuideWorksBeforeCatalogAndSurvivesCatalogReimport() = runBlocking {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            val from = XmltvTime.parse("20261206120000")!!
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""<tv>
                <programme channel="id-0" start="20261206120000" stop="20261206130000"><title>Shared</title></programme>
                <programme channel="id-1" start="20261206120000" stop="20261206130000"><title>Other</title></programme>
            </tv>"""))
            val urls = listOf(server.url("/shared.xml").toString())
            val reader = CatalogReader(db) { urls }
            val cache = EpgCacheStore(epgDb)
            val repo = XmltvGuideRepository(reader, emptyList(), cache) { from }
            assertEquals(GuideCacheStatus.READY, repo.refreshGlobal())
            assertEquals(1, server.requestCount)
            val ticket = publish(listOf(entry(0)))
            val catalog = CatalogSource(source.id, source.name, ticket.generation, 1)
            val rows = reader.index(catalog).page(null, 0)
            val key = GuideChannelKey.live(rows.single())
            val guide = XmltvGuideRepository(reader, rows, cache) { from }
            val window = GuideWindow(from, from + 3600000L)
            assertEquals("Shared", guide.schedules(listOf(key), window).single().programmes.single().title)
            val second = Source("second", "Second playlist", SourceKind.M3U)
            db.sources().insert(SourceRow.from(second))
            db.sources().insertConnection(ConnectionRow(second.id, "https://list.test/second", epgShiftMinutes = 60))
            val secondTicket = store.begin(second.id)
            store.append(secondTicket, listOf(CatalogPayload.entry(secondTicket, 0, entry(0))))
            store.publish(secondTicket, 1, 0, 0)
            val secondRows = reader.index(CatalogSource(second.id, second.name, secondTicket.generation, 1)).page(null, 0)
            val service = EpgService(reader, cache)
            assertEquals("Shared", service.nowNext(secondRows.single().ref, from + 3600000L)?.current?.title)
            assertEquals(from + 3600000L, service.nowNext(secondRows.single().ref, from + 3600000L)?.current?.startMs)
            db.sources().delete(second.id)
            assertEquals(1, server.requestCount)
            val oldFingerprint = reader.guideInput(listOf(rows.single().ref))!!.fingerprint(rows.single().ref)
            val replacement = publish(listOf(entry(1)))
            val newCatalog = CatalogSource(source.id, source.name, replacement.generation, 1)
            val newRows = reader.index(newCatalog).page(null, 0)
            val newRef = newRows.single().ref
            val newInput = reader.guideInput(listOf(newRef))!!
            assertEquals(GLOBAL_EPG_SCOPE, newInput.scope(newRef))
            assertEquals(oldFingerprint, newInput.fingerprint(newRef))
            val newGuide = XmltvGuideRepository(reader, newRows, cache) { from }
            assertEquals("Other", newGuide.schedules(newRows.map(GuideChannelKey::live), window).single().programmes.single().title)
            assertEquals(1, server.requestCount)
        }
    }
    @Test fun sharedGuideNameMatchingRejectsAmbiguityAndManualChoiceOverridesExactId() = runBlocking {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            val from = XmltvTime.parse("20261206120000")!!
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""<tv>
                <channel id="correct"><display-name>Channel-0</display-name></channel>
                <channel id="a"><display-name>Channel 1</display-name></channel>
                <channel id="b"><display-name>CHANNEL 1</display-name></channel>
                <channel id="id-2"><display-name>Unrelated</display-name></channel>
                <channel id="c"><display-name>Channel 2</display-name></channel>
                <programme channel="correct" start="20261206120000" stop="20261206130000"><title>By name</title></programme>
                <programme channel="a" start="20261206120000" stop="20261206130000"><title>A</title></programme>
                <programme channel="b" start="20261206120000" stop="20261206130000"><title>B</title></programme>
                <programme channel="id-2" start="20261206120000" stop="20261206130000"><title>By ID</title></programme>
                <programme channel="c" start="20261206120000" stop="20261206130000"><title>Override</title></programme>
            </tv>"""))
            val urls = listOf(server.url("/guide").toString())
            val reader = CatalogReader(db) { urls }
            val ticket = publish(listOf(entry(0), entry(1), entry(2)))
            val rows = reader.index(CatalogSource(source.id, source.name, ticket.generation, 3)).page(null, 0)
            val cache = EpgCacheStore(epgDb)
            val manual = kotlinx.coroutines.flow.MutableStateFlow(emptyMap<String, String>())
            val service = EpgService(reader, cache, mappings = manual)
            val guide = XmltvGuideRepository(reader, rows, cache, mappings = { manual.value }) { from }
            val window = GuideWindow(from, from + 3600000L)
            val keys = rows.map(GuideChannelKey::live)
            val result = guide.schedules(keys, window)
            assertEquals("By name", result[0].programmes.single().title)
            assertTrue(result[1].programmes.isEmpty())
            assertEquals("By ID", result[2].programmes.single().title)
            assertEquals(setOf("a", "b"), service.searchChannels("channel 1").map { it.channelId }.toSet())
            manual.value = mapOf(rows[2].ref.stableId to "c")
            assertEquals("Override", service.nowNext(rows[2].ref, from)?.current?.title)
            assertEquals("Override", guide.schedules(keys, window)[2].programmes.single().title)
            manual.value = mapOf(rows[2].ref.stableId to "missing")
            assertNull(service.nowNext(rows[2].ref, from))
            manual.value = emptyMap()
            assertEquals("By ID", service.nowNext(rows[2].ref, from)?.current?.title)
            assertEquals(1, server.requestCount)
        }
    }
    @Test fun directGuideRefsReadInVisibleOrderWithoutCatalogueLookup() = runBlocking {
        val from = XmltvTime.parse("20261206120000")!!
        val url = "https://example.test/guide.xml"
        val reader = CatalogReader(db) { listOf(url) }
        val ticket = publish(listOf(entry(0), entry(1), entry(2)))
        val rows = reader.index(CatalogSource(source.id, source.name, ticket.generation, 3)).page(null, 0)
        val cache = EpgCacheStore(epgDb)
        // The direct path does not need the legacy key-to-ref catalogue map.
        val guide = XmltvGuideRepository(reader, emptyList(), cache) { from }
        val requested = listOf(rows[2].ref, rows[0].ref)
        val window = GuideWindow(from, from + 3600000L)
        val fingerprint = reader.globalGuideInput()!!.fingerprint(null)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val generation = cache.begin(GLOBAL_EPG_SCOPE)
            cache.append(listOf(
                EpgProgrammeRow(GLOBAL_EPG_SCOPE, generation, "id-0", from, "a", from + 3600000L, "Zero", null),
                EpgProgrammeRow(GLOBAL_EPG_SCOPE, generation, "id-2", from, "b", from + 3600000L, "Two", null)))
            cache.publish(EpgSnapshot(GLOBAL_EPG_SCOPE, fingerprint, generation, from, from + 3600000L, from)) {}
        }
        val saved = guide.cachedSchedulesForRefs(requested, window)!!
        assertEquals(requested.map { it.stableId }, saved.map { it.channel.mediaId })
        assertEquals(listOf("Two", "Zero"), saved.map { it.programmes.single().title })
        assertNull(guide.nativeCached(requested.first(), window))
        try {
            guide.cachedSchedulesForRefs(listOf(requested.first(), requested.first()), window)
            fail("Duplicate requested channels")
        } catch (_: IllegalArgumentException) {}
        publish(listOf(entry(3)))
        try {
            guide.cachedSchedulesForRefs(requested, window)
            fail("Old generation must not read the new catalogue")
        } catch (_: CatalogChanged) {}
    }

    @Test fun openingXmltvGuideDoesNotFetchUntilExplicitRefresh() = runBlocking {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            val from = XmltvTime.parse("20261206120000")!!
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody(
                """<tv><channel id="id-0"><display-name>Channel 0</display-name></channel><programme channel="id-0" start="20261206120000 +0000" stop="20261206130000 +0000"><title>Show</title></programme></tv>"""))
            val reader = CatalogReader(db) { listOf(server.url("/guide.xml").toString()) }
            val ticket = publish(listOf(entry(0)))
            val rows = reader.index(CatalogSource(source.id, source.name, ticket.generation, 1)).page(null, 0)
            val guide = XmltvGuideRepository(reader, rows, EpgCacheStore(epgDb)) { from }
            val refs = rows.map { it.ref }
            val window = GuideWindow(from, from + 3600000L)
            assertNull(guide.cachedSchedulesForRefs(refs, window))
            guide.refreshXmltvForRefs(refs, window)
            assertEquals(0, server.requestCount)
            guide.requestRefresh()
            guide.refreshXmltvForRefs(refs, window)
            assertEquals("Show", guide.cachedSchedulesForRefs(refs, window)!!.single().programmes.single().title)
            guide.refreshXmltvForRefs(refs, window)
            assertEquals(1, server.requestCount)
        }
    }

    @Test fun disabledSharedFeedsChangePriorityWithoutRedownloadingOrLosingAssignments() = runBlocking {
        val a = "https://example.test/first.xml"
        val b = "https://example.test/second.xml"
        var config = GuideFeedConfiguration(listOf(a, b))
        var selected: Set<String>? = null
        val ticket = publish(listOf(entry(0)), CatalogPayload.header(M3uHeader(
            listOf("https://example.test/provider.xml"), emptyMap())))
        val reader = CatalogReader(db, playlistGuide = { selected }, feedConfiguration = { config })
        val ref = reader.index(CatalogSource(source.id, source.name, ticket.generation, 1)).page(null, 0).single().ref
        val cache = EpgCacheStore(epgDb)
        val epg = EpgService(reader, cache)
        val repo = XmltvGuideRepository(reader, emptyList(), cache)
        val now = GuideTimeline.halfHourStart(System.currentTimeMillis())
        val window = GuideWindow(now, now + GuideTimeline.WINDOW_MS)
        val scopes = listOf(a, b).map(::epgFeedScope)
        val generations = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            scopes.mapIndexed { i, scope ->
                val generation = cache.begin(scope)
                cache.append(listOf(EpgProgrammeRow(scope, generation, "id-0", now, "show",
                    window.endMs, "Feed $i", null)))
                cache.appendNames(listOf(EpgChannelNameRow(scope, generation, "id-0", "", "Channel 0")))
                cache.publish(EpgSnapshot(scope, scope, generation, now - 3_600_000L,
                    window.endMs + 3_600_000L, now), notify = false) {}
                generation
            }
        }
        suspend fun title() = repo.cachedSchedulesForRefs(listOf(ref), window)
            ?.singleOrNull()?.programmes?.singleOrNull()?.title
        epg.reconcileSavedFeeds()
        assertEquals("Feed 0", title())
        config = config.copy(disabledScopes = setOf(scopes[0]))
        epg.reconcileSavedFeeds()
        assertEquals("Feed 1", title())
        selected = setOf(scopes[0])
        assertNull(reader.guideConfiguration(ref))
        assertFalse(reader.allowsNativeGuideFallback(ref))
        selected = null
        config = config.copy(disabledScopes = scopes.toSet())
        epg.reconcileSavedFeeds()
        assertNull(reader.globalGuideInput())
        assertNull(reader.guideConfiguration(ref))
        assertFalse(reader.allowsNativeGuideFallback(ref))
        assertNull(title())
        assertEquals(GuideCacheStatus.NO_SOURCE, epg.refreshFeed(a))
        assertEquals(2, epg.feedUpdates().size)
        selected = emptySet()
        assertEquals(listOf("https://example.test/provider.xml"), reader.guideConfiguration(ref)?.urls)
        selected = setOf(scopes[0])
        config = config.copy(disabledScopes = setOf(scopes[1]))
        epg.reconcileSavedFeeds()
        assertEquals("Feed 0", title())
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            assertEquals(generations, scopes.map { cache.snapshot(it)?.generation })
        }
    }

    @Test fun combinedCatalogueKeepsCachedGuideWhenAnotherSourceHasNoPublication() = runBlocking {
        val from = XmltvTime.parse("20261206120000")!!
        val second = Source("second", "Second playlist", SourceKind.M3U)
        db.sources().insert(SourceRow.from(second))
        db.sources().insertConnection(ConnectionRow(second.id, "https://list.test/second"))
        val ticket = publish(listOf(entry(0)))
        val secondTicket = store.begin(second.id)
        store.append(secondTicket, listOf(CatalogPayload.entry(secondTicket, 0, entry(1))))
        store.publish(secondTicket, 1, 0, 0,
            CatalogPayload.header(M3uHeader(listOf("https://example.test/other.xml"), emptyMap())))
        val reader = CatalogReader(db, playlistGuide = { if (it == second.id) emptySet() else null }) {
            listOf("https://example.test/global.xml")
        }
        val a = reader.index(CatalogSource(source.id, source.name, ticket.generation, 1)).page(null, 0).single()
        val b = reader.index(CatalogSource(second.id, second.name, secondTicket.generation, 1)).page(null, 0).single()
        val cache = EpgCacheStore(epgDb)
        val window = GuideWindow(from, from + GuideTimeline.WINDOW_MS)
        val fingerprint = reader.globalGuideInput()!!.fingerprint(null)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val generation = cache.begin(GLOBAL_EPG_SCOPE)
            cache.append(listOf(EpgProgrammeRow(GLOBAL_EPG_SCOPE, generation, "id-0", from, "show",
                window.endMs, "Saved", null)))
            cache.publish(EpgSnapshot(GLOBAL_EPG_SCOPE, fingerprint, generation, from, window.endMs, from)) {}
        }
        val repo = XmltvGuideRepository(reader, emptyList(), cache)
        assertNull(repo.cachedSchedulesForRefs(listOf(b.ref), window))
        val schedules = repo.cachedVisibleSchedules(listOf(b.ref, a.ref), 0, window) {}
        assertEquals(listOf(GuideChannelKey.live(a)), schedules!!.map { it.channel })
        assertEquals("Saved", schedules.single().programmes.single().title)
    }

    @Test fun nowNextUsesGridWindowAndFindsNextAfterLongProgramme() = runBlocking {
        val at = XmltvTime.parse("20261206121200")!!
        val start = GuideTimeline.halfHourStart(at)
        val window = GuideWindow(start, start + GuideTimeline.WINDOW_MS)
        val reader = CatalogReader(db) { listOf("https://example.test/guide.xml") }
        val ticket = publish(listOf(entry(0)))
        val row = reader.index(CatalogSource(source.id, source.name, ticket.generation, 1)).page(null, 0).single()
        val cache = EpgCacheStore(epgDb)
        val fingerprint = reader.globalGuideInput()!!.fingerprint(null)
        val later = start + 3 * 3600000L
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val generation = cache.begin(GLOBAL_EPG_SCOPE)
            cache.append(listOf(
                EpgProgrammeRow(GLOBAL_EPG_SCOPE, generation, "id-0", start, "long", later, "Long", null),
                EpgProgrammeRow(GLOBAL_EPG_SCOPE, generation, "id-0", later, "next", later + 3600000L, "Next", null)))
            cache.publish(EpgSnapshot(GLOBAL_EPG_SCOPE, fingerprint, generation, start, later + 3600000L, at)) {}
        }
        val guide = XmltvGuideRepository(reader, emptyList(), cache)
        assertNotNull(guide.cachedSchedulesForRefs(listOf(row.ref), window))
        val hits = cache.windowStats().hits
        val nowNext = EpgService(reader, cache).nowNext(row.ref, at + 30_000L)!!
        assertEquals("Long", nowNext.current?.title)
        assertEquals("Next", nowNext.next?.title)
        assertEquals(hits + 1, cache.windowStats().hits)
    }

    @Test fun fullscreenLocalWarmupAndReopenedChannelListShareGuideWindow() = runBlocking {
        val at = XmltvTime.parse("20261206121200")!!
        val start = app.lunatv.player.ui.guide.halfHourStart(at)
        assertEquals(start, app.lunatv.player.ui.guide.halfHourStart(at + 30_000L))
        val window = GuideWindow(start, start + GuideTimeline.WINDOW_MS)
        val url = "https://example.test/guide.xml"
        val reader = CatalogReader(db) { listOf(url) }
        val ticket = publish(listOf(entry(0)))
        val rows = reader.index(CatalogSource(source.id, source.name, ticket.generation, 1)).page(null, 0)
        val refs = rows.map { it.ref }
        val cache = EpgCacheStore(epgDb)
        val fingerprint = reader.globalGuideInput()!!.fingerprint(null)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val generation = cache.begin(GLOBAL_EPG_SCOPE)
            cache.append(listOf(EpgProgrammeRow(GLOBAL_EPG_SCOPE, generation, "id-0",
                start, "programme", window.endMs, "Current show", null)))
            cache.publish(EpgSnapshot(GLOBAL_EPG_SCOPE, fingerprint, generation, start, window.endMs, at)) {}
        }
        // Neither the warm-up nor the panel needs a catalogue-wide reference map.
        val warm = XmltvGuideRepository(reader, emptyList(), cache)
        assertEquals("Current show", warm.cachedSchedulesForRefs(refs, window)!!.single().programmes.single().title)
        val hits = cache.windowStats().hits
        val reopened = XmltvGuideRepository(reader, emptyList(), cache)
        val schedule = reopened.cachedSchedulesForRefs(refs, window)!!.single()
        assertEquals("Current show", GuidePolicy.current(schedule, at + 30_000L)?.title)
        assertEquals(hits + 1L, cache.windowStats().hits)
    }

    @Test fun cachedGuideReadsPublishedGenerationEvenWhileImportMutexIsHeld() = runBlocking {
        val from = XmltvTime.parse("20261206120000")!!
        val url = "https://example.test/guide.xml"
        val reader = CatalogReader(db) { listOf(url) }
        val ticket = publish(listOf(entry(0)))
        val rows = reader.index(CatalogSource(source.id, source.name, ticket.generation, 1)).page(null, 0)
        val cache = EpgCacheStore(epgDb)
        val guide = XmltvGuideRepository(reader, rows, cache) { from }
        val keys = rows.map(GuideChannelKey::live)
        val window = GuideWindow(from, from + 3600000L)
        val input = reader.globalGuideInput()!!
        val fingerprint = input.fingerprint(null)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            cache.mutex.lock()
            try {
                assertNull(guide.cachedSchedules(keys, window))
                val old = cache.begin(GLOBAL_EPG_SCOPE)
                cache.append(listOf(EpgProgrammeRow(GLOBAL_EPG_SCOPE, old, "id-0", from, "old",
                    from + 3600000L, "Old", null)))
                cache.publish(EpgSnapshot(GLOBAL_EPG_SCOPE, fingerprint, old, from, from + 3600000L, from)) {}
                val revision = guide.cacheRevision.value
                val stage = cache.begin(GLOBAL_EPG_SCOPE)
                cache.append(listOf(EpgProgrammeRow(GLOBAL_EPG_SCOPE, stage, "id-0", from, "new",
                    from + 3600000L, "New", null)))
                assertEquals(revision, guide.cacheRevision.value)
                val saved = kotlinx.coroutines.withTimeout(5000) { guide.cachedSchedules(keys, window) }
                assertEquals("Old", saved!!.single().programmes.single().title)
                cache.publish(EpgSnapshot(GLOBAL_EPG_SCOPE, fingerprint, stage, from, from + 3600000L, from)) {}
                assertTrue(guide.cacheRevision.value > revision)
                assertEquals("New", guide.cachedSchedules(keys, window)!!.single().programmes.single().title)
                cache.clear()
                assertNull(guide.cachedSchedules(keys, window))
            } finally { cache.mutex.unlock() }
        }
    }
    @Test fun emptyGlobalImportIsFailureNotFreshCache() = runBlocking {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("<tv/>"))
            val from = XmltvTime.parse("20261206120000")!!
            val reader = CatalogReader(db) { listOf(server.url("/empty").toString()) }
            val cache = EpgCacheStore(epgDb)
            val repository = XmltvGuideRepository(reader, emptyList(), cache) { from }
            assertTrue(runCatching { repository.refreshGlobal() }.isFailure)
            assertNull(kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { cache.snapshot(GLOBAL_EPG_SCOPE) })
            assertEquals(EpgImportStage.FAILED, cache.progress.value?.stage)
            assertEquals(10, cache.progress.value?.errorCode)
        }
    }
    @Test fun bulkProgrammeInsertPreservesDuplicatesNullsAndTail() = runBlocking {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val cache = EpgCacheStore(epgDb)
            val generation = cache.begin(GLOBAL_EPG_SCOPE)
            val from = XmltvTime.parse("20261206120000")!!
            val rows = (0 until 251).map { i ->
                EpgProgrammeRow(GLOBAL_EPG_SCOPE, generation, "id-0", from + i * 1000L,
                    "programme-$i", from + (i + 1) * 1000L, "Title $i",
                    if (i % 2 == 0) null else "Description $i")
            }
            cache.append(rows + rows.take(7))
            val snapshot = EpgSnapshot(GLOBAL_EPG_SCOPE, "fingerprint", generation, from, from + 3600000, from)
            cache.publish(snapshot) {}
            assertEquals(251L, cache.counts(GLOBAL_EPG_SCOPE, "fingerprint")!!.first)
            val result = cache.programmes(snapshot, "id-0", from, from + 3600000)
            assertEquals(rows.map { it.programmeId }, result.map { it.programmeId })
            assertEquals(rows.map { it.description }, result.map { it.description })
        }
    }
    @Test fun matchingAuditDistinguishesCaseMismatchAndMissingCurrentProgrammes() = runBlocking {
        val from = XmltvTime.parse("20261206120000")!!
        val reader = CatalogReader(db) { listOf("https://example.test/guide") }
        val ticket = publish(listOf(entry(0), entry(1), entry(2), entry(3)))
        val rows = reader.index(CatalogSource(source.id, source.name, ticket.generation, 4)).page(null, 0)
        val input = reader.guideInput(rows.map { it.ref })!!
        val cache = EpgCacheStore(epgDb)
        val keys = rows.map(GuideChannelKey::live)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val generation = cache.begin(GLOBAL_EPG_SCOPE)
            val snapshot = EpgSnapshot(GLOBAL_EPG_SCOPE, input.fingerprint(null), generation,
                from - 86400000L, from + 86400000L, from)
            fun programme(id: String, start: Long) = EpgProgrammeRow(GLOBAL_EPG_SCOPE, generation, id,
                start, id, start + 3600000, "Test", null)
            cache.append(listOf(programme("ID-0", from), programme("id-1", from - 7200000),
                programme("other", from), programme("another", from)))
            cache.appendNames(listOf(
                EpgChannelNameRow(GLOBAL_EPG_SCOPE, generation, "ID-0", "", "ID-0"),
                EpgChannelNameRow(GLOBAL_EPG_SCOPE, generation, "id-1", "", "id-1"),
                EpgChannelNameRow(GLOBAL_EPG_SCOPE, generation, "other", "channel 2", "Channel 2"),
                EpgChannelNameRow(GLOBAL_EPG_SCOPE, generation, "another", "channel 2", "Channel 2")))
            cache.publish(snapshot) {}
            val stats = cache.matchingStats(snapshot, keys, input, mapOf(keys[3].mediaId to "missing"), from)
            assertEquals(4, stats.total)
            assertEquals(2, stats.matched)
            assertEquals(1, stats.withProgramme)
            assertEquals(1, stats.exact)
            assertEquals(1, stats.foldedId)
            assertEquals(1, stats.ambiguous)
            assertEquals(1, stats.invalidManual)
            assertEquals(from - 7200000, cache.coverage(snapshot).firstMs)
            assertEquals(from + 3600000, cache.coverage(snapshot).lastMs)
            assertEquals("ID-0", cache.resolveChannel(snapshot, "id-0", emptyList(), null))
        }
        val service = EpgService(reader, cache)
        assertEquals("Test", service.nowNext(rows[0].ref, from)?.current?.title)
        assertNull(service.nowNext(rows[1].ref, from))
    }
    @Test fun independentGlobalFeedsKeepLastGoodAndReuseOnReorderAndAddition() = runBlocking {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            val from = XmltvTime.parse("20261206120000")!!
            fun body(id: String, title: String) = """<tv><channel id="$id"><display-name>$id</display-name></channel>
                <programme channel="$id" start="20261206120000" stop="20261206130000"><title>$title</title></programme></tv>"""
            fun enqueue(xml: String) = server.enqueue(okhttp3.mockwebserver.MockResponse().setBody(xml))
            val first = server.url("/one").toString()
            val second = server.url("/two").toString()
            val third = server.url("/three").toString()
            var urls = listOf(first, second)
            val reader = CatalogReader(db) { urls }
            val ticket = publish(listOf(entry(0), entry(1), entry(2)))
            val rows = reader.index(CatalogSource(source.id, source.name, ticket.generation, 3)).page(null, 0)
            val cache = EpgCacheStore(epgDb)
            val guide = XmltvGuideRepository(reader, rows, cache) { from }
            val keys = rows.map(GuideChannelKey::live)
            val window = GuideWindow(from, from + 3600000L)
            enqueue(body("id-0", "First"))
            enqueue(body("id-1", "Second"))
            assertEquals(GuideCacheStatus.READY, guide.refreshGlobal())
            assertEquals(2, server.requestCount)
            enqueue(body("id-0", "First updated"))
            server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(503))
            assertEquals(GuideCacheStatus.STALE, guide.refreshGlobal(force = true))
            val saved = guide.cachedSchedules(keys, window)!!
            assertEquals("First updated", saved[0].programmes.single().title)
            assertEquals("Second", saved[1].programmes.single().title)
            assertEquals(4, server.requestCount)
            enqueue(body("id-1", "Second updated"))
            assertEquals(GuideCacheStatus.READY, guide.refreshGlobal(force = true, onlyUrl = second))
            assertEquals(5, server.requestCount)
            urls = listOf(second, first)
            assertEquals(GuideCacheStatus.READY, guide.refreshGlobal())
            assertEquals(5, server.requestCount)
            urls = listOf(second, first, third)
            enqueue(body("id-2", "Third"))
            assertEquals(GuideCacheStatus.READY, guide.refreshGlobal())
            assertEquals(6, server.requestCount)
            val final = guide.cachedSchedules(keys, window)!!
            assertEquals(listOf("First updated", "Second updated", "Third"),
                final.map { it.programmes.single().title })
            urls = listOf(third, second)
            assertEquals(GuideCacheStatus.READY, guide.refreshGlobal())
            assertEquals(6, server.requestCount)
            assertTrue(guide.cachedSchedules(keys, window)!![0].programmes.isEmpty())
        }
    }
    @Test fun automaticXtreamGuideReadsAndFreshnessChecksDoNotOpenCredentials() = runBlocking {
        okhttp3.mockwebserver.MockWebServer().use { server ->
            val from = XmltvTime.parse("20261206120000")!!
            val endpoint = server.url("/").toString()
            db.sources().update(SourceRow.from(source.copy(kind = SourceKind.XTREAM)))
            db.sources().updateConnection(ConnectionRow(source.id, endpoint, revision = "connection-one"))
            val ticket = store.begin(source.id, SourceKind.XTREAM)
            store.append(ticket, listOf(CatalogPayload.entry(ticket, 0, entry(0))))
            store.publish(ticket, 1, 0, 0)
            val catalog = CatalogSource(source.id, source.name, ticket.generation, 1)
            var opens = 0
            val reader = CatalogReader(db, openXtreamConnection = { row ->
                opens++
                Connection(row.endpoint, "user", "password")
            })
            val row = reader.index(catalog).page(null, 0).single()
            val ref = row.ref
            val input = reader.guideInput(listOf(ref))!!
            assertTrue(input.authenticatedXmltv)
            assertEquals("connection-one", input.automaticRevision)
            assertTrue(input.urls.isEmpty())
            assertEquals(0, opens)
            val window = GuideWindow(from, from + 7200000L)
            val cache = EpgCacheStore(epgDb)
            val repo = XmltvGuideRepository(reader, emptyList(), cache) { from }
            val service = EpgService(reader, cache)
            assertNull(repo.cachedSchedulesForRefs(listOf(ref), window))
            assertNull(service.nowNext(ref, from))
            assertEquals(0, opens)
            server.enqueue(okhttp3.mockwebserver.MockResponse().setBody("""<tv>
                <channel id="id-0"><icon src="https://img.test/logo.png"/></channel>
                <programme channel="id-0" start="20261206120000" stop="20261206130000"><title>Current</title></programme>
                <programme channel="id-0" start="20261206130000" stop="20261206140000"><title>Next</title></programme>
            </tv>"""))
            assertEquals(GuideCacheStatus.READY, repo.refreshSource(catalog))
            assertEquals(1, opens)
            assertEquals(1, server.requestCount)
            repeat(3) {
                assertEquals("Current", repo.cachedSchedulesForRefs(listOf(ref), window)!!.single().programmes.first().title)
                assertEquals("Next", service.nowNext(ref, from)?.next?.title)
                assertEquals(from, service.lastUpdated(catalog))
                service.channelIcon(ref)
                assertTrue(reader.guideStillCurrent(ref, input))
                assertEquals(GuideCacheStatus.READY, repo.refreshSource(catalog))
            }
            assertEquals(1, opens)
            assertEquals(1, server.requestCount)
            db.sources().updateConnection(ConnectionRow(source.id, endpoint, revision = "connection-two"))
            assertFalse(reader.guideStillCurrent(ref, input))
            assertNull(repo.cachedSchedulesForRefs(listOf(ref), window))
            assertNull(service.nowNext(ref, from))
            assertEquals(1, opens)
        }
    }

    @Test fun legacyAutomaticSnapshotIsAdoptedWithoutDownloadingOrRewritingProgrammes() = runBlocking {
        val from = XmltvTime.parse("20261206120000")!!
        val endpoint = "https://provider.test"
        db.sources().update(SourceRow.from(source.copy(kind = SourceKind.XTREAM)))
        db.sources().updateConnection(ConnectionRow(source.id, endpoint, revision = "connection-one"))
        val ticket = store.begin(source.id, SourceKind.XTREAM)
        store.append(ticket, listOf(CatalogPayload.entry(ticket, 0, entry(0))))
        store.publish(ticket, 1, 0, 0)
        val catalog = CatalogSource(source.id, source.name, ticket.generation, 1)
        val connection = Connection(endpoint, "user", "password")
        var opens = 0
        fun reader() = CatalogReader(db, openXtreamConnection = { opens++; connection })
        val ref = reader().index(catalog).page(null, 0).single().ref
        val oldInput = GuideInput(listOf(XtreamApi(connection).xmltvUrl()), 0, emptyMap(), authenticatedXmltv = true)
        val oldFingerprint = oldInput.fingerprint(ref)
        val window = GuideWindow(from, from + 7200000L)
        val cache = EpgCacheStore(epgDb)
        val generation = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val generation = cache.begin(source.id)
            cache.append(listOf(EpgProgrammeRow(source.id, generation, "id-0", from, "show", window.endMs, "Saved", null)))
            cache.publish(EpgSnapshot(source.id, oldFingerprint, generation, from, window.endMs, from)) {}
            generation
        }
        val first = reader()
        val repo = XmltvGuideRepository(first, emptyList(), cache)
        assertEquals("Saved", repo.cachedSchedulesForRefs(listOf(ref), window)!!.single().programmes.single().title)
        assertEquals(1, opens)
        // New reader/store simulates losing all in-memory configuration and migration state.
        val reopened = reader()
        val reopenedCache = EpgCacheStore(epgDb)
        val after = XmltvGuideRepository(reopened, emptyList(), reopenedCache)
        assertEquals("Saved", after.cachedSchedulesForRefs(listOf(ref), window)!!.single().programmes.single().title)
        assertEquals(1, opens)
        val snapshot = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { reopenedCache.snapshot(source.id)!! }
        assertEquals(generation, snapshot.generation)
        assertEquals(from, snapshot.loadedMs)
        assertEquals(reopened.guideInput(listOf(ref))!!.fingerprint(ref), snapshot.fingerprint)
    }

    @Test fun explicitPlaylistGuideSelectionPreservesSharedCacheAndProviderChoice() = runBlocking {
        val header = JSONObject().put("epgUrls", org.json.JSONArray(listOf("https://provider.test/epg.xml"))).toString()
        val ticket = publish(listOf(entry(0)), header)
        val urls = listOf("https://a.test/epg.xml", "https://b.test/epg.xml")
        var selection: Set<String>? = null
        val reader = CatalogReader(db, playlistGuide = { selection }) { urls }
        val ref = reader.index(CatalogSource(source.id, source.name, ticket.generation, 1))
            .page(null, 0).single().ref
        val auto = reader.guideInput(listOf(ref))!!
        assertTrue(auto.shared)
        assertNull(auto.selectedScopes)
        selection = setOf(epgFeedScope(urls[1]))
        val selected = reader.guideInput(listOf(ref))!!
        assertTrue(selected.shared)
        assertEquals(auto.fingerprint(ref), selected.fingerprint(ref))
        assertEquals(selection, selected.selectedScopes)
        selection = emptySet()
        val provider = reader.guideInput(listOf(ref))!!
        assertFalse(provider.shared)
        assertEquals(listOf("https://provider.test/epg.xml"), provider.urls)
    }

}
