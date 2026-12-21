package app.lunatv.player.data

import app.lunatv.core.*
import java.util.concurrent.Callable
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class CatalogSource(val sourceId: String, val name: String, val generation: String, val entries: Int) {
    override fun toString() = "CatalogSource(redacted)"
}
internal class CatalogChanged : IllegalStateException("Catalog unavailable")
internal class CatalogUnreadable : IllegalStateException("Catalog unreadable")
internal class CatalogReader(
    private val db: LunaDatabase,
    private val openXtreamConnection: (ConnectionRow) -> Connection = ConnectionCipher()::open,
    private val stalkerSession: (suspend (String) -> StalkerApi)? = null,
    private val archiveAllowed: suspend (String) -> Boolean = { true },
    private val playlistGuide: suspend (String) -> Set<String>? = { null },
    private val indexCache: CatalogIndexCache = CatalogIndexCache(null),
    private val nativeDisk: NativeGuideDisk? = null,
    private val feedConfiguration: (suspend () -> GuideFeedConfiguration)? = null,
    private val globalFeeds: suspend () -> List<String> = { emptyList() }
) {
    private val dao = db.catalog()
    private val archiveMarks = ArchiveMarkCache()
    // A guide read and its picon read share the same immutable catalogue metadata.
    // The generation is part of the key; source/config validation is never cached.
    private data class MetadataKey(val sourceId: String, val generation: String, val ordinal: Int)
    private fun metadataKey(ref: PlaylistRef) = MetadataKey(ref.sourceId, ref.generation, ref.ordinal)
    private val guideMetadata = object : android.util.LruCache<MetadataKey, CatalogGuideRow>(512 * 1024) {
        override fun sizeOf(key: MetadataKey, value: CatalogGuideRow): Int = 128 + 2 * (
            key.sourceId.length + key.generation.length + value.title.length +
                (value.tvgId?.length ?: 0) + (value.tvgName?.length ?: 0))
    }
    private data class LogoMetadata(val url: String?)
    private val logoMetadata = object : android.util.LruCache<MetadataKey, LogoMetadata>(512 * 1024) {
        override fun sizeOf(key: MetadataKey, value: LogoMetadata): Int = 128 + 2 * (
            key.sourceId.length + key.generation.length + (value.url?.length ?: 0))
        fun putSpare(key: MetadataKey, value: LogoMetadata): Boolean = synchronized(this) {
            if (get(key) != null || sizeOf(key, value) > maxSize() - size()) false
            else { put(key, value); true }
        }
    }
    internal fun guideMetadataHits(): Int = guideMetadata.hitCount()
    internal fun logoMetadataHits(): Int = logoMetadata.hitCount()
    private val stalkerGuide = StalkerGuideCache(disk = nativeDisk)
    private val nativeSources = NativeGuideSourceCache { id, generation ->
        withContext(Dispatchers.IO) {
            transaction {
                validate(id, generation)
                dao.source(id)?.kind == "STALKER"
            }
        }
    }

    /** Source kind cannot change in-place; the cache is keyed by published generation.
     * This is only a capability hint. Native reads still validate the current catalog. */
    suspend fun mayHaveNativeGuide(ref: PlaylistRef): Boolean = nativeSources.get(ref.sourceId, ref.generation)

    private class NativeGuide(val channel: String, val shift: Int, val revision: String)
    private data class NativeChannel(val id: String?)
    private val nativeChannels = object : android.util.LruCache<MetadataKey, NativeChannel>(64 * 1024) {
        override fun sizeOf(key: MetadataKey, value: NativeChannel): Int = 128 + 2 *
            (key.sourceId.length + key.generation.length + (value.id?.length ?: 0))
    }

    private fun nativeGuide(ref: PlaylistRef): NativeGuide? = transaction {
        val source = guideSource(ref)
        if (source.kind != "STALKER") return@transaction null
        val key = metadataKey(ref)
        val saved = nativeChannels.get(key) ?: run {
            val attributes = dao.nativeAttributes(ref.sourceId, ref.generation, ref.ordinal) ?: throw CatalogChanged()
            NativeChannel(JSONObject(attributes).optString("stalker_channel_id").takeIf { it.isNotBlank() })
                .also { nativeChannels.put(key, it) }
        }
        val channel = saved.id ?: return@transaction null
        NativeGuide(channel, source.epgShiftMinutes, source.revision)
    }

    private fun nativeStillCurrent(ref: PlaylistRef, native: NativeGuide) {
        if (!dao.logoVersionValid(ref.sourceId, ref.generation, ref.ordinal, native.revision)) throw CatalogChanged()
    }

    suspend fun nativeCached(ref: PlaylistRef, window: GuideWindow): GuideSchedule? = withContext(Dispatchers.IO) {
        val native = nativeGuide(ref) ?: return@withContext null
        stalkerGuide.cached(ref, native.channel, window, native.shift)
    }

    suspend fun nativeSchedule(ref: PlaylistRef, window: GuideWindow, force: Boolean = false): GuideSchedule? =
        withContext(Dispatchers.IO) {
            val native = nativeGuide(ref) ?: return@withContext null
            if (!force) stalkerGuide.cached(ref, native.channel, window, native.shift, allowDisk = false)?.let {
                nativeStillCurrent(ref, native)
                return@withContext it
            }
            val api = stalkerSession?.invoke(ref.sourceId) ?: throw ProviderException(ProviderFailure.UNSUPPORTED)
            val now = System.currentTimeMillis()
            val preferBulk = !force && window.startMs >= now - 30 * 60_000L &&
                window.endMs <= now + 6 * 3600000L
            val result = stalkerGuide.load(ref, native.channel, window, native.shift, api, force, preferBulk)
            currentCoroutineContext().ensureActive()
            nativeStillCurrent(ref, native)
            result
        }

    suspend fun nativeNowNext(ref: PlaylistRef, window: GuideWindow, warm: Boolean = false): GuideSchedule? =
        withContext(Dispatchers.IO) {
            val native = nativeGuide(ref) ?: return@withContext null
            val local = stalkerGuide.cachedNowNext(ref, native.channel, window, native.shift, allowDisk = !warm)
            val complete = local?.programmes?.any { window.startMs in it.startMs until it.endMs } == true &&
                GuidePolicy.next(local, window.startMs) != null
            val result = if (warm && !complete) {
                val api = stalkerSession?.invoke(ref.sourceId) ?: return@withContext null
                stalkerGuide.warmNowNext(ref, native.channel, window, native.shift, api)
            } else local
            currentCoroutineContext().ensureActive()
            nativeStillCurrent(ref, native)
            result
        }

    suspend fun hasNativeGuide(ref: PlaylistRef): Boolean =
        mayHaveNativeGuide(ref) && withContext(Dispatchers.IO) { nativeGuide(ref) != null }
    fun clearNativeGuide(source: String?) = stalkerGuide.clear(source)

    private fun archiveWindow(programme: GuideProgramme): GuideWindow =
        GuideWindow(programme.startMs, minOf(programme.endMs, programme.startMs + 26 * 3600000L))

    private fun nativeMatch(schedule: GuideSchedule?, programme: GuideProgramme): GuideProgramme? =
        schedule?.programmes?.filter { it.startMs == programme.startMs && it.endMs == programme.endMs &&
            it.catchupId != null }?.singleOrNull()
    val sources = dao.available().distinctUntilChanged()
    private fun <T> transaction(action: () -> T): T = db.runInTransaction(Callable { action() })

    private fun validate(id: String, generation: String): CatalogRunRow {
        val source = dao.source(id) ?: throw CatalogChanged()
        val run = dao.run(id) ?: throw CatalogChanged()
        if (!source.enabled || !source.loadLive || source.kind !in setOf("M3U", "XTREAM", "STALKER") ||
            run.publishedGeneration != generation || run.entries !in 1..100_000) throw CatalogChanged()
        return run
    }
    private fun headers(row: CatalogEntryRow): Map<String, String> {
        fun read(json: JSONObject): Map<String, String> =
            json.keys().asSequence().associateWith { json.getString(it) }
        require(row.authNonce == null && row.authCiphertext == null)
        val values = read(JSONObject(row.headersJson))
        val allowed = setOf("user-agent", "referer", "origin", "cookie", "authorization")
        require(values.size <= allowed.size && values.keys.map { it.lowercase(Locale.ROOT) }.distinct().size == values.size)
        require(values.all { (key, value) -> key.lowercase(Locale.ROOT) in allowed &&
            value.isNotEmpty() && value.length <= 16_384 && value.all { it.code in 32..126 } })
        return values
    }

    /** Metadata-only SQL projection; no URL reads, JSON decoding or crypto on the index path. */
    fun indexStats() = indexCache.stats()
    suspend fun trimIndexes(keep: Set<Pair<String, String>>? = null) = withContext(Dispatchers.IO) { indexCache.trim(keep) }
    suspend fun trimMemory() = withContext(Dispatchers.IO) {
        stalkerGuide.trimMemory()
        archiveMarks.clear()
        guideMetadata.evictAll()
        logoMetadata.evictAll()
        nativeChannels.evictAll()
        indexCache.trim()
    }
    suspend fun index(source: CatalogSource): PlaylistIndex = withContext(Dispatchers.IO) {
        val total = transaction { validate(source.sourceId, source.generation).entries }
        if (total != source.entries) throw CatalogChanged()
        val result = indexCache.get(source) { buildIndex(source) }
        transaction { validate(source.sourceId, source.generation) }
        result
    }

    private suspend fun buildIndex(source: CatalogSource): PlaylistIndex = withContext(Dispatchers.IO) {
        val started = System.nanoTime()
        Diagnostics.event(DiagnosticEvent.INDEX_START, DiagnosticField.ENTRIES to source.entries.toLong())
        try {
            val context = currentCoroutineContext()
            val seeds = ArrayList<PlaylistSeed>(source.entries)
            var offset = 0
            val total = transaction { validate(source.sourceId, source.generation).entries }
            // Phase-3 tuning: one page-size expression; the per-page validate()
            // generation check and per-row ensureActive() below are unchanged.
            val pageSize = 1000
            while (offset < total) {
                context.ensureActive()
                val limit = minOf(pageSize, total - offset)
                val rows = transaction {
                    validate(source.sourceId, source.generation)
                    dao.seedPage(source.sourceId, source.generation, offset, limit)
                }
                if (rows.size != limit) throw CatalogUnreadable()
                rows.forEachIndexed { index, row ->
                    context.ensureActive()
                    if (row.ordinal != offset + index) throw CatalogChanged()
                    seeds.add(PlaylistSeed(row.ordinal, row.title, row.groupName, row.number, row.tvgId, row.streamKey))
                }
                offset += rows.size
            }
            val built = System.nanoTime()
            val index = PlaylistIndex.build(source.sourceId, source.generation, seeds) { context.ensureActive() }
            context.ensureActive()
            transaction { validate(source.sourceId, source.generation) }
            // Split ELAPSED_MS so §2.3 can attribute cold-build cost between the
            // paged SQLite reads (READ_MS) and PlaylistIndex.build + final validate (BUILD_MS).
            val done = System.nanoTime()
            Diagnostics.event(DiagnosticEvent.INDEX_DONE, DiagnosticField.ENTRIES to index.count.toLong(),
                DiagnosticField.ELAPSED_MS to (done - started) / 1_000_000,
                DiagnosticField.READ_MS to (built - started) / 1_000_000,
                DiagnosticField.BUILD_MS to (done - built) / 1_000_000)
            index
        } catch (e: CancellationException) { Diagnostics.event(DiagnosticEvent.INDEX_CANCELED); throw e }
          catch (e: CatalogChanged) { Diagnostics.event(DiagnosticEvent.INDEX_FAILED); throw e }
          catch (_: Exception) { Diagnostics.event(DiagnosticEvent.INDEX_FAILED); throw CatalogUnreadable() }
    }

    /** Read channel IDs for the entire published source, not just the visible group. */
    suspend fun guideIds(ref: PlaylistRef): Set<String> = withContext(Dispatchers.IO) {
        transaction {
            validate(ref.sourceId, ref.generation)
            dao.guideIds(ref.sourceId, ref.generation).mapNotNull { it.trim().takeIf(String::isNotEmpty) }.toSet()
        }
    }

    private fun headerFeeds(header: String?): List<String> =
        header?.let { json ->
            val values = JSONObject(json).optJSONArray("epgUrls")
            if (values == null) emptyList() else (0 until values.length()).map { values.optString(it) }
        }.orEmpty()

    /** Global sources are independent of any playlist or catalog generation. */
    suspend fun globalFeedConfiguration(): GuideFeedConfiguration =
        feedConfiguration?.invoke() ?: GuideFeedConfiguration(GuideFeeds.validate(globalFeeds()))

    suspend fun globalGuideInput(): GuideInput? =
        globalFeedConfiguration().active.takeIf { it.isNotEmpty() }?.let {
            GuideInput(it, 0, emptyMap(), shared = true)
        }

    private data class GuideSelection(val selected: Set<String>?, val global: GuideInput?, val sharedConfigured: Boolean)
    private suspend fun guideSelection(sourceId: String): GuideSelection {
        val selected = playlistGuide(sourceId)
        if (selected?.isEmpty() == true) return GuideSelection(selected, null, false)
        val config = globalFeedConfiguration()
        val global = config.active.takeIf { it.isNotEmpty() }?.let { GuideInput(it, 0, emptyMap(), shared = true) }
        return GuideSelection(selected, global, config.saved.isNotEmpty())
    }

    /** Do not implicitly switch to provider-native EPG when saved shared feeds
     * were deliberately disabled or an explicit selection has no active member. */
    suspend fun allowsNativeGuideFallback(ref: PlaylistRef): Boolean {
        val selection = guideSelection(ref.sourceId)
        return !selection.sharedConfigured && selection.selected.isNullOrEmpty()
    }
    private fun guideConfiguration(ref: PlaylistRef, selection: GuideSelection,
                                   row: CatalogGuideSourceRow): GuideInput? {
        val global = selection.global
        if (selection.sharedConfigured && global == null) return null
        val selected = selection.selected?.takeIf { it.isNotEmpty() }?.let { scopes ->
            global?.urls.orEmpty().map(::epgFeedScope).filter { it in scopes }.toSet()
        }
        if (selected != null && selected.isEmpty()) return null
        val legacy = if (selection.selected?.isEmpty() == true) "" else row.epgUrl
        val automatic = global == null && legacy.isBlank() && row.kind == "XTREAM"
        // Do not open credentials to find cached programmes or determine refresh age.
        val urls = if (automatic) emptyList() else global?.urls ?: GuideFeeds.resolve(null, legacy, headerFeeds(row.headerJson))
        if (!automatic && urls.isEmpty()) return null
        require(urls.size <= 32 && urls.all(PlaylistStreamPolicy::validUrl))
        return GuideInput(urls, row.epgShiftMinutes, emptyMap(), shared = global != null,
            authenticatedXmltv = automatic, selectedScopes = selected,
            automaticRevision = row.revision.takeIf { automatic })
    }
    private fun guideSource(ref: PlaylistRef): CatalogGuideSourceRow =
        (dao.guideSource(ref.sourceId, ref.generation) ?: throw CatalogChanged()).also {
            if (ref.ordinal !in 0 until it.entries) throw CatalogChanged()
        }

    /** Source-wide configuration probe: no channel projection or crypto. */
    suspend fun guideConfiguration(ref: PlaylistRef): GuideInput? = withContext(Dispatchers.IO) {
        val selection = guideSelection(ref.sourceId)
        transaction { guideConfiguration(ref, selection, guideSource(ref)) }
    }

    /** Published row metadata is immutable within its generation. Revalidate
     * only the current publication and settings, not the same 50 channel names. */
    suspend fun guideStillCurrent(ref: PlaylistRef, input: GuideInput): Boolean {
        val fresh = guideConfiguration(ref) ?: return false
        return fresh.fingerprint(ref) == input.fingerprint(ref) &&
            fresh.shiftMinutes == input.shiftMinutes && fresh.selectedScopes == input.selectedScopes
    }

    /** Only actual import (or a one-time legacy snapshot conversion) opens the
     * encrypted provider connection. The generated URL is not stored in a cache. */
    suspend fun guideDownloadUrls(ref: PlaylistRef?, input: GuideInput): List<String> = withContext(Dispatchers.IO) {
        val revision = input.automaticRevision ?: return@withContext input.urls
        val target = requireNotNull(ref)
        val connection = transaction {
            val row = guideSource(target)
            if (row.revision != revision || row.kind != "XTREAM") throw CatalogChanged()
            (dao.connection(target.sourceId) ?: throw CatalogUnreadable()).also {
                if (it.revision != revision) throw CatalogChanged()
            }
        }
        val url = XtreamApi(openXtreamConnection(connection)).xmltvUrl()
        require(PlaylistStreamPolicy.validUrl(url))
        if (!guideStillCurrent(target, input)) throw CatalogChanged()
        listOf(url)
    }

    suspend fun prepareGuideSnapshot(cache: EpgCacheStore, ref: PlaylistRef, input: GuideInput) {
        if (input.automaticRevision == null) return
        cache.adoptLegacyAutomatic(ref.sourceId, input.fingerprint(ref)) {
            val urls = guideDownloadUrls(ref, input)
            GuideInput(urls, input.shiftMinutes, emptyMap(), authenticatedXmltv = true).fingerprint(ref)
        }
    }

    /** Resolve XMLTV configuration and exact tvg-id from the published catalog. */
    suspend fun guideInput(refs: List<PlaylistRef>): GuideInput? = withContext(Dispatchers.IO) {
        if (refs.isEmpty()) return@withContext null
        require(refs.size <= 50)
        val first = refs.first()
        require(refs.all { it.sourceId == first.sourceId && it.generation == first.generation })
        val selection = guideSelection(first.sourceId)
        transaction {
            val run = guideSource(first)
            val config = guideConfiguration(first, selection, run) ?: return@transaction null
            val metadata = HashMap<Int, CatalogGuideRow>(refs.size)
            val missing = ArrayList<Int>()
            for (ref in refs) {
                if (ref.ordinal !in 0 until run.entries) throw CatalogChanged()
                val row = guideMetadata.get(metadataKey(ref))
                if (row == null) missing.add(ref.ordinal) else metadata[ref.ordinal] = row
            }
            if (missing.isNotEmpty()) for (row in dao.guideEntries(first.sourceId, first.generation, missing)) {
                metadata[row.ordinal] = row
                guideMetadata.put(MetadataKey(first.sourceId, first.generation, row.ordinal), row)
            }
            val rows = refs.associate { ref ->
                GuideChannelKey(ref.sourceId, ref.stableId) to
                    (metadata[ref.ordinal] ?: throw CatalogChanged())
            }
            val ids = rows.mapNotNull { (key, row) ->
                row.tvgId?.trim()?.takeIf { it.isNotEmpty() }?.let { key to it }
            }.toMap()
            val names = rows.mapValues { (_, row) -> listOfNotNull(row.tvgName, row.title) }
            config.withChannels(ids, names)
        }
    }

    /** Local capability only: return programme IDs, never stream URLs or templates to UI.
     * Read at most one page of metadata and validate its published generation.
     */
    /** Local diagnostic only: never return provider URLs, keys, templates or exceptions to UI. */
    suspend fun canBookmarkArchive(ref: PlaylistRef, programme: GuideProgramme, now: Long): Boolean =
        withContext(Dispatchers.IO) {
            if (programme.channel != GuideChannelKey(ref.sourceId, ref.stableId)) return@withContext false
            if (programme.endMs <= now)
                return@withContext archiveDiagnostic(ref, programme, now) == ArchiveDiagnostic.READY
            try {
                if (!archiveAllowed(ref.sourceId)) return@withContext false
                val row = transaction {
                    val run = validate(ref.sourceId, ref.generation)
                    if (ref.ordinal !in 0 until run.entries) throw CatalogChanged()
                    dao.archiveEntries(ref.sourceId, ref.generation, listOf(ref.ordinal)).singleOrNull()
                        ?: throw CatalogChanged()
                }
                val supported = when {
                    row.url.startsWith("stalker:") -> when (row.catchupType) {
                        "stalker" -> true
                        "none" -> false
                        // Previously imported portals may not have supplied a
                        // channel flag. Only explicit cached archive evidence
                        // for this channel is accepted; no new network request.
                        else -> if (now > 0L) nativeCached(ref,
                            GuideWindow((now - 86_400_000L).coerceAtLeast(0L), now))
                            ?.programmes?.any { it.endMs <= now && it.catchupId != null } == true else false
                    }
                    row.url.startsWith("xtream:") -> row.catchupDays?.let { it in 1..365 } == true
                    else -> M3uCatchupResolver.advertisesArchive(
                        M3uCatchup(row.catchupType, row.catchupSource, row.catchupDays, row.catchupCorrection))
                }
                currentCoroutineContext().ensureActive()
                transaction { validate(ref.sourceId, ref.generation) }
                supported
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { false }
        }

    suspend fun archiveDiagnostic(ref: PlaylistRef, programme: GuideProgramme, now: Long): ArchiveDiagnostic =
        withContext(Dispatchers.IO) {
            try {
                if (!archiveAllowed(ref.sourceId)) return@withContext ArchiveDiagnostic.NO_METADATA
                if (programme.channel != GuideChannelKey(ref.sourceId, ref.stableId)) throw CatalogChanged()
                val (row, shift) = transaction {
                    val run = validate(ref.sourceId, ref.generation)
                    if (ref.ordinal !in 0 until run.entries) throw CatalogChanged()
                    val row = dao.archiveEntries(ref.sourceId, ref.generation, listOf(ref.ordinal)).singleOrNull()
                        ?: throw CatalogChanged()
                    val connection = dao.connection(ref.sourceId) ?: throw CatalogUnreadable()
                    row to connection.epgShiftMinutes
                }
                if (row.url.startsWith("stalker:")) {
                    if (programme.endMs > now) return@withContext ArchiveDiagnostic.NOT_FINISHED
                    return@withContext if (nativeMatch(nativeCached(ref, archiveWindow(programme)), programme) != null)
                        ArchiveDiagnostic.READY else ArchiveDiagnostic.NO_METADATA
                }
                val result = if (row.url.startsWith("xtream:"))
                    XtreamApi.archiveCheck(row.url, row.catchupDays, programme.startMs, programme.endMs, now, shift)
                else M3uCatchupResolver.resolve(row.url,
                    M3uCatchup(row.catchupType, row.catchupSource, row.catchupDays, row.catchupCorrection),
                    programme.startMs, programme.endMs, now, shift, catchupId = programme.catchupId)
                currentCoroutineContext().ensureActive()
                transaction { validate(ref.sourceId, ref.generation) }
                when (result) {
                    is CatchupResult.Ready -> ArchiveDiagnostic.READY
                    is CatchupResult.Unavailable -> ArchiveDiagnostic.valueOf(result.reason.name)
                }
            } catch (e: CancellationException) { throw e }
              catch (_: CatalogChanged) { ArchiveDiagnostic.SOURCE_CHANGED }
              catch (_: Exception) { ArchiveDiagnostic.READ_FAILED }
        }

    suspend fun archiveProgrammeIds(refs: List<PlaylistRef>, schedules: List<GuideSchedule>,
                                    now: Long): Map<GuideChannelKey, Set<String>> = withContext(Dispatchers.IO) {
        require(refs.size <= 50)
        val byKey = refs.associateBy { GuideChannelKey(it.sourceId, it.stableId) }
        val candidates = schedules.filter { schedule ->
            schedule.channel in byKey && schedule.programmes.any { it.endMs <= now }
        }
        if (candidates.isEmpty()) return@withContext emptyMap()
        val context = currentCoroutineContext()
        val result = mutableMapOf<GuideChannelKey, Set<String>>()
        for ((source, batch) in candidates.groupBy {
            val ref = byKey.getValue(it.channel)
            ref.sourceId to ref.generation
        }) {
            context.ensureActive()
            val (id, generation) = source
            if (!archiveAllowed(id)) continue
            val (metadata, shift) = transaction {
                validate(id, generation)
                val connection = dao.connection(id) ?: throw CatalogUnreadable()
                dao.archiveEntries(id, generation, batch.map { byKey.getValue(it.channel).ordinal })
                    .associateBy { it.ordinal } to connection.epgShiftMinutes
            }
            for (schedule in batch) {
                val row = metadata[byKey.getValue(schedule.channel).ordinal] ?: continue
                if (row.url.startsWith("stalker:")) {
                    val ref = byKey.getValue(schedule.channel)
                    val matches = mutableSetOf<String>()
                    val native = nativeGuide(ref)
                    if (native != null) for (programme in schedule.programmes) {
                        if (programme.endMs <= now && nativeMatch(stalkerGuide.cached(
                            ref, native.channel, archiveWindow(programme), native.shift), programme) != null)
                            matches.add(programme.id)
                    }
                    if (matches.isNotEmpty()) result[schedule.channel] = matches
                    continue
                }
                val days = row.catchupDays?.takeIf { it in 1..365 } ?: continue
                val catchup = M3uCatchup(row.catchupType, row.catchupSource, days, row.catchupCorrection)
                val scope = if (M3uCatchupResolver.hasStaticArchiveUrl(catchup))
                    PlaylistIdentity.digest("archive.mark.v1", id, generation, row.ordinal.toString(),
                        row.url, row.catchupType.orEmpty(), row.catchupSource.orEmpty(),
                        days.toString(), row.catchupCorrection.orEmpty(), shift.toString()) else null
                val oldest = (now - days * 86_400_000L).coerceAtLeast(0L)
                val ids = schedule.programmes.filter {
                    context.ensureActive()
                    // Eligibility is always checked at the actual current time.
                    // Cache only the static template validation, never a playback URL.
                    if (now < 0L || it.endMs > now || it.startMs < oldest) false
                    else {
                        fun resolve() = (if (row.url.startsWith("xtream:"))
                            XtreamApi.archiveCheck(row.url, days, it.startMs, it.endMs, now, shift)
                        else M3uCatchupResolver.resolve(row.url, catchup,
                            it.startMs, it.endMs, now, shift, catchupId = it.catchupId)) is CatchupResult.Ready
                        if (scope == null) resolve()
                        else archiveMarks.getOrCompute(scope, it, ::resolve)
                    }
                }.mapTo(mutableSetOf()) { it.id }
                if (ids.isNotEmpty()) result[schedule.channel] = ids
            }
            transaction { validate(id, generation) }
        }
        context.ensureActive()
        result
    }

    /** Lightweight generation validation for a resolved RAM logo route. */
    suspend fun isPublished(ref: PlaylistRef, connectionRevision: String?): Boolean = withContext(Dispatchers.IO) {
        connectionRevision != null &&
            dao.logoVersionValid(ref.sourceId, ref.generation, ref.ordinal, connectionRevision)
    }

    /** Published rows only; no credential reads, channel list allocation or network. */
    suspend fun logoCounts(sourceId: String): CatalogLogoCounts = withContext(Dispatchers.IO) {
        dao.logoCounts(sourceId)
    }

    /** Published URL metadata only. Null/invalid URLs are cacheable too. */
    suspend fun preloadLogoMetadata(source: CatalogSource, ordinals: List<Int>): Int = withContext(Dispatchers.IO) {
        require(ordinals.size <= 50)
        if (ordinals.isEmpty()) return@withContext 0
        transaction {
            val run = validate(source.sourceId, source.generation)
            require(ordinals.all { it in 0 until run.entries })
            if (logoMetadata.size() >= logoMetadata.maxSize()) return@transaction 0
            dao.logoEntries(source.sourceId, source.generation, ordinals).count { row ->
                logoMetadata.putSpare(MetadataKey(source.sourceId, source.generation, row.ordinal),
                    LogoMetadata(ArtworkPolicy.url(row.logo)))
            }
        }
    }

    /** Read the logo on demand, never keep its URL in the channel index. */
    suspend fun logo(ref: PlaylistRef): String? = withContext(Dispatchers.IO) {
        try {
            val logo = transaction {
                val run = validate(ref.sourceId, ref.generation)
                if (ref.ordinal !in 0 until run.entries) throw CatalogChanged()
                val key = metadataKey(ref)
                logoMetadata.get(key)?.let { return@transaction it.url }
                val row = dao.logoEntry(ref.sourceId, ref.generation, ref.ordinal) ?: throw CatalogChanged()
                ArtworkPolicy.url(row.logo).also { logoMetadata.put(key, LogoMetadata(it)) }
            }
            currentCoroutineContext().ensureActive()
            transaction { validate(ref.sourceId, ref.generation) }
            logo
        } catch (e: CancellationException) { throw e }
          catch (_: Exception) { null }
    }

    /** Resolve fresh archive metadata on every attempt. Never forward live credentials
     * to a different origin, and never fall back silently to the live URL. */
    suspend fun resolveArchive(ref: PlaylistRef, programme: GuideProgramme,
                               now: Long = System.currentTimeMillis()): PlayableStream =
        resolveArchiveSegment(ref, programme, 0L, now).stream

    suspend fun resolveArchiveSegment(ref: PlaylistRef, programme: GuideProgramme, offsetMs: Long,
                                      now: Long = System.currentTimeMillis()): ResolvedArchiveSegment = withContext(Dispatchers.IO) {
        try {
            if (!archiveAllowed(ref.sourceId)) throw ProviderException(ProviderFailure.UNSUPPORTED)
            if (programme.channel != GuideChannelKey(ref.sourceId, ref.stableId)) throw CatalogChanged()
            val (row, connection) = transaction {
                val run = validate(ref.sourceId, ref.generation)
                if (ref.ordinal !in 0 until run.entries) throw CatalogChanged()
                (dao.publishedEntry(ref.sourceId, ref.generation, ref.ordinal) ?: throw CatalogChanged()) to
                    (dao.connection(ref.sourceId) ?: throw CatalogUnreadable())
            }
            if (row.url.startsWith("stalker:")) {
                if (programme.endMs > now) throw ProviderException(ProviderFailure.UNSUPPORTED)
                val match = nativeMatch(nativeSchedule(ref, archiveWindow(programme), force = true), programme)
                    ?: throw ProviderException(ProviderFailure.UNSUPPORTED)
                val api = stalkerSession?.invoke(ref.sourceId) ?: throw ProviderException(ProviderFailure.UNSUPPORTED)
                val stream = api.archiveStream(requireNotNull(match.catchupId))
                currentCoroutineContext().ensureActive()
                transaction { validate(ref.sourceId, ref.generation) }
                return@withContext ResolvedArchiveSegment(stream, false)
            }
            if (row.url.startsWith("xtream:")) {
                val segment = XtreamApi(openXtreamConnection(connection)).archiveStream(row.url, row.catchupDays,
                    programme.startMs, programme.endMs, now, connection.epgShiftMinutes, offsetMs)
                currentCoroutineContext().ensureActive()
                transaction { validate(ref.sourceId, ref.generation) }
                return@withContext segment
            }
            val metadata = M3uCatchup(row.catchupType, row.catchupSource, row.catchupDays, row.catchupCorrection)
            val archive = M3uCatchupResolver.resolve(row.url, metadata, programme.startMs,
                programme.endMs, now, connection.epgShiftMinutes, offsetMs, programme.catchupId) as? CatchupResult.Ready
                ?: throw CatalogChanged()
            val requestHeaders = if (archive.sameOrigin) headers(row).toMutableMap() else mutableMapOf()
            if (archive.sameOrigin && requestHeaders.keys.none { it.equals("User-Agent", true) }) {
                val agent = connection.userAgent
                if (agent.isNotBlank()) {
                    require(agent.all { it.code in 32..126 })
                    requestHeaders["User-Agent"] = agent
                }
            }
            currentCoroutineContext().ensureActive()
            transaction { validate(ref.sourceId, ref.generation) }
            ResolvedArchiveSegment(PlayableStream(archive.url, requestHeaders), archive.serverSeek, archive.serverSeekStepMs)
        } catch (e: CancellationException) { throw e }
          catch (_: CatalogChanged) { throw ProviderException(ProviderFailure.UNSUPPORTED) }
          catch (e: ProviderException) { throw e }
          catch (_: Exception) { throw ProviderException(ProviderFailure.STORAGE) }
    }

    /** Re-resolves an opaque reference on every player attempt, never an old URL captured by UI. */
    suspend fun resolve(ref: PlaylistRef): PlayableStream = withContext(Dispatchers.IO) {
        val started = System.nanoTime()
        try {
            val (row, connection, kind) = transaction {
                val run = validate(ref.sourceId, ref.generation)
                if (ref.ordinal !in 0 until run.entries) throw CatalogChanged()
                Triple(dao.publishedEntry(ref.sourceId, ref.generation, ref.ordinal) ?: throw CatalogChanged(),
                    dao.connection(ref.sourceId) ?: throw CatalogUnreadable(),
                    dao.source(ref.sourceId)?.kind ?: throw CatalogChanged())
            }
            currentCoroutineContext().ensureActive()
            if (kind == "STALKER") {
                if (!row.url.startsWith("stalker:")) throw CatalogUnreadable()
                val api = stalkerSession?.invoke(ref.sourceId) ?: throw ProviderException(ProviderFailure.UNSUPPORTED)
                val stream = api.liveStream(row.url.removePrefix("stalker:"))
                currentCoroutineContext().ensureActive()
                transaction { validate(ref.sourceId, ref.generation) }
                return@withContext stream
            }
            if (kind == "XTREAM") {
                val locator = Regex("xtream:([0-9]{1,32}):(ts|m3u8)").matchEntire(row.url) ?: throw CatalogUnreadable()
                val stream = XtreamApi(openXtreamConnection(connection)).liveStream(locator.groupValues[1], locator.groupValues[2])
                currentCoroutineContext().ensureActive()
                transaction { validate(ref.sourceId, ref.generation) }
                return@withContext stream
            }
            require(PlaylistStreamPolicy.validUrl(row.url))
            val headers = headers(row).toMutableMap()
            if (headers.keys.none { it.equals("User-Agent", true) }) {
                val agent = connection.userAgent
                if (agent.isNotBlank()) {
                    require(agent.all { it.code in 32..126 })
                    headers["User-Agent"] = agent
                }
            }
            currentCoroutineContext().ensureActive()
            transaction { validate(ref.sourceId, ref.generation) }
            Diagnostics.event(DiagnosticEvent.RESOLVE_DONE, DiagnosticField.ELAPSED_MS to (System.nanoTime() - started) / 1_000_000)
            PlayableStream(row.url, headers)
        } catch (e: CancellationException) { throw e }
          catch (_: CatalogChanged) { Diagnostics.event(DiagnosticEvent.RESOLVE_FAILED); throw ProviderException(ProviderFailure.UNSUPPORTED) }
          catch (e: ProviderException) { Diagnostics.event(DiagnosticEvent.RESOLVE_FAILED); throw e }
          catch (_: Exception) { Diagnostics.event(DiagnosticEvent.RESOLVE_FAILED); throw ProviderException(ProviderFailure.STORAGE) }
    }
}
