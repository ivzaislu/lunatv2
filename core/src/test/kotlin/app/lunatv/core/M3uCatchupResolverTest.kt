package app.lunatv.core

import java.io.StringReader
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class M3uCatchupResolverTest {
    private val now = Instant.parse("2026-12-08T18:00:00Z").toEpochMilli()
    private val start = Instant.parse("2026-12-08T15:00:00Z").toEpochMilli()
    private val end = start + 3_600_000L
    private val live = "https://provider.test/live/42.ts?token=secret"
    private fun resolve(type: String? = "default", template: String? = "https://provider.test/archive/{utc}/{duration}.ts",
                        days: Int? = 3, correction: String? = null, from: Long = start, to: Long = end,
                        shift: Int = 0, url: String = live): CatchupResult =
        M3uCatchupResolver.resolve(url, M3uCatchup(type, template, days, correction), from, to, now, shift)
    private fun ready(result: CatchupResult) = result as CatchupResult.Ready
    private fun reason(result: CatchupResult) = (result as CatchupResult.Unavailable).reason

    @Test fun staticArchiveMarkCacheNeverIncludesClockDependentTemplates() {
        fun static(mode: String, template: String?) =
            M3uCatchupResolver.hasStaticArchiveUrl(M3uCatchup(mode, template, 3, null))
        assertTrue(static("default", "https://archive.test/{utc}/{duration}"))
        assertTrue(static("append", "?id={catchup-id}&duration={duration:60}"))
        assertTrue(static("fs", null))
        assertTrue(static("xc", null))
        assertTrue(static("vod", null))
        assertFalse(static("shift", null))
        assertTrue(static("archive", null))
        assertFalse(static("timeshift", null))
        assertFalse(static("timeshift", "https://archive.test/base"))
        assertFalse(static("", null))
        for (placeholder in listOf("lutc", "now", "timestamp", "offset:60", "unknown"))
            assertFalse(static("append", "?utc={utc}&t={$placeholder}"))
        assertFalse(static("unknown", "?utc={utc}"))
    }

    @Test fun serverSeekMovesStartAndShortensDurationWithoutChangingOriginalProgramme() {
        val metadata = M3uCatchup("append", "?utc={utc}&end={end}&duration={duration}", 3, null)
        val result = ready(M3uCatchupResolver.resolve(live, metadata, start, end, now, offsetMs = 600_000L))
        assertTrue(result.serverSeek)
        assertEquals("$live&utc=" + (start + 600_000L) / 1000L + "&end=" + end / 1000L + "&duration=3000", result.url)
        assertEquals(start, result.programmeStartMs)
        assertEquals(end, result.programmeEndMs)
        assertEquals(CatchupUnavailable.INVALID_TIME,
            reason(M3uCatchupResolver.resolve(live, metadata, start, end, now, offsetMs = 3_600_000L)))
        assertEquals(CatchupUnavailable.INVALID_TIME,
            reason(M3uCatchupResolver.resolve(live, metadata, start, end, now, offsetMs = 500L)))
    }

    @Test fun coarseTemplatesDoNotOfferServerSeekAndOriginalRetentionStillApplies() {
        val coarse = M3uCatchup("append", "?ago={offset:60}", 3, null)
        assertFalse(ready(M3uCatchupResolver.resolve(live, coarse, start, end, now)).serverSeek)
        assertEquals(CatchupUnavailable.UNSUPPORTED_MODE,
            reason(M3uCatchupResolver.resolve(live, coarse, start, end, now, offsetMs = 60_000L)))
        val precise = M3uCatchup("append", "?utc={utc}", 3, null)
        val expired = now - 3 * 86_400_000L - 1000L
        assertEquals(CatchupUnavailable.OUTSIDE_WINDOW,
            reason(M3uCatchupResolver.resolve(live, precise, expired, expired + 3600000, now, offsetMs = 60_000L)))
    }

    @Test fun xtreamUsesMinutesCorrectedUtcAndPreservesCredentialsAndQuery() {
        val url = "https://provider.test:8443/live/user%20name/p%40ss/42.ts?token=a%2Bb"
        val result = ready(resolve("xc", null, url = url))
        assertEquals("https://provider.test:8443/timeshift/user%20name/p%40ss/60/2026-12-08:15-00/42.ts?token=a%2Bb", result.url)
        assertTrue(result.sameOrigin)
        assertTrue(result.serverSeek)
        assertEquals(60_000L, result.serverSeekStepMs)
        val shifted = ready(M3uCatchupResolver.resolve(url, M3uCatchup("xc", null, 3, "-1.5"),
            start, end, now, 120, 600_000L))
        assertEquals("https://provider.test:8443/timeshift/user%20name/p%40ss/50/2026-12-08:14-40/42.ts?token=a%2Bb", shifted.url)
        assertEquals(start, shifted.programmeStartMs)
        assertEquals(end, shifted.programmeEndMs)
        assertEquals("https://provider.test/timeshift/u/p/60/2026-12-08:15-00/7.m3u8",
            ready(resolve("xc", null, url = "https://provider.test/u/p/7.m3u8")).url)
    }

    @Test fun xtreamRejectsUnalignedOrUnknownAndHonoursExplicitTemplates() {
        val url = "https://provider.test/live/u/p/42.ts"
        assertEquals(CatchupUnavailable.INVALID_TIME, reason(resolve("xc", null, from = start + 1000L, url = url)))
        assertEquals(CatchupUnavailable.INVALID_TIME, reason(M3uCatchupResolver.resolve(url, M3uCatchup("xc", null, 3, null),
            start, end, now, offsetMs = 10_000L)))
        assertEquals(CatchupUnavailable.INVALID_TEMPLATE, reason(resolve("xc", null, url = "https://provider.test/live/u/p/channel.ts")))
        assertEquals(CatchupUnavailable.INVALID_TEMPLATE, reason(resolve("xc", null, url = "https://provider.test/live/u%2Fp/p/42.ts")))
        assertEquals(CatchupUnavailable.UNKNOWN_DEPTH, reason(resolve("xc", null, days = null, url = url)))
        assertFalse(ready(resolve("xc", null, to = start + 60_000L, url = url)).serverSeek)
        assertEquals(1000L, ready(resolve("xc", "https://provider.test/archive/{utc}", url = url)).serverSeekStepMs)
    }

    @Test fun defaultUsesUtcAndOriginalProgrammeDuration() {
        val result = ready(resolve())
        assertEquals("https://provider.test/archive/${start / 1000}/3600.ts", result.url)
        assertEquals(start, result.programmeStartMs)
        assertEquals(end, result.programmeEndMs)
        assertTrue(result.sameOrigin)
        assertFalse(result.toString().contains(result.url))
    }

    @Test fun appendPreservesQueryAndSupportsDollarTokensAndUnits() {
        val result = ready(resolve("append", "?start=\${start}&end=\${end}&minutes={duration:60}&ago={offset:60}&now=\${now}"))
        assertEquals("$live&start=${start / 1000}&end=${end / 1000}&minutes=60&ago=180&now=${now / 1000}", result.url)
        val withoutQuery = ready(resolve("append", "&utc={utc}", url = "https://provider.test/live.ts"))
        assertEquals("https://provider.test/live.ts?utc=${start / 1000}", withoutQuery.url)
    }

    @Test fun archiveAndTimeshiftAreDistinctDocumentedQueryModes() {
        val archive = ready(resolve("archive", null))
        assertEquals("$live&archive=${start / 1000}&archive_end=${end / 1000}", archive.url)
        val timeshift = ready(resolve("TimeShift", null))
        assertEquals("$live&timeshift=${start / 1000}&timenow=${now / 1000}", timeshift.url)
        assertTrue(archive.sameOrigin)
        assertTrue(timeshift.serverSeek)
        val shifted = ready(M3uCatchupResolver.resolve(live, M3uCatchup("archive", null, 3, null),
            start, end, now, offsetMs = 60_000L))
        assertEquals("$live&archive=${start / 1000 + 60}&archive_end=${end / 1000}", shifted.url)
        assertEquals(start, shifted.programmeStartMs)
        assertEquals(end, shifted.programmeEndMs)
    }

    @Test fun explicitAlternateBaseAndTemplatesPreserveSecurityAndRetention() {
        val base = ready(resolve("timeshift", "https://archive.test/stream?key=test&timeshift=0"))
        assertEquals("https://archive.test/stream?key=test&timeshift=${start / 1000}&timenow=${now / 1000}", base.url)
        assertFalse(base.sameOrigin)
        assertEquals("$live&from=${start / 1000}", ready(resolve("archive", "?from={utc}")).url)
        assertEquals("https://archive.test/record/${start / 1000}", ready(resolve("timeshift", "https://archive.test/record/{utc}")).url)
        assertEquals(CatchupUnavailable.UNSAFE_URL, reason(resolve("archive", "http://archive.test/stream")))
        assertEquals(CatchupUnavailable.UNKNOWN_DEPTH, reason(resolve("timeshift", null, days = null)))
        assertEquals(CatchupUnavailable.NO_METADATA, reason(resolve("timeshift", null, days = 0)))
        assertEquals(CatchupUnavailable.UNSUPPORTED_MODE, reason(resolve("unknown", null)))
        assertEquals(CatchupUnavailable.NO_METADATA, reason(resolve(null, null, null)))
    }

    @Test fun shiftUsesExplicitSipStyleQueryWithoutGuessingOtherModes() {
        val result = ready(resolve("shift", null))
        assertEquals("$live&utc=${start / 1000}&lutc=${now / 1000}", result.url)
        assertEquals(CatchupUnavailable.INVALID_TEMPLATE, reason(resolve("xc", null)))
        assertEquals(CatchupUnavailable.INVALID_TEMPLATE, reason(resolve("fs", null)))
    }

    @Test fun flussonicDerivesBoundedManifestAndPreservesEncodedPathAndQuery() {
        val root = "https://provider.test:8443/group/Channel%20HD/"
        val query = "?token=a%2Bb&filter.tracks=v1a2&token=second"
        val utc = start / 1000
        val cases = mapOf(
            "index.m3u8" to "archive-$utc-3600.m3u8",
            "index.fmp4.m3u8" to "archive-$utc-3600.fmp4.m3u8",
            "index.mpd" to "archive-$utc-3600.mpd",
            "mono.m3u8" to "mono-$utc-3600.m3u8",
            "video.m3u8" to "video-$utc-3600.m3u8",
            "video2.m3u8" to "video2-$utc-3600.m3u8",
            "mpegts" to "archive-$utc-3600.ts",
            "mpegts.ts" to "archive-$utc-3600.ts")
        for (alias in listOf("fs", "Flussonic")) for ((input, output) in cases) {
            val result = ready(resolve(alias, null, url = root + input + query))
            assertEquals(root + output + query, result.url)
            assertTrue(result.sameOrigin)
            assertTrue(result.serverSeek)
            assertEquals(start, result.programmeStartMs)
            assertEquals(end, result.programmeEndMs)
        }
    }

    @Test fun flussonicSeekKeepsEndAndUsesCorrectedUtc() {
        val metadata = M3uCatchup("fs", null, 3, "-1.5")
        val url = "https://provider.test/channel/index.m3u8?token=secret"
        val result = ready(M3uCatchupResolver.resolve(url, metadata, start, end, now,
            epgShiftMinutes = 120, offsetMs = 600_000L))
        val utc = start / 1000 + 600 - 1800
        assertEquals("https://provider.test/channel/archive-$utc-3000.m3u8?token=secret", result.url)
        assertEquals(start, result.programmeStartMs)
        assertEquals(end, result.programmeEndMs)
        assertEquals(CatchupUnavailable.INVALID_TIME, reason(M3uCatchupResolver.resolve(
            url, metadata, start, end, now, offsetMs = 3_600_000L)))
        assertEquals(CatchupUnavailable.OUTSIDE_WINDOW, reason(M3uCatchupResolver.resolve(
            url, metadata, now - 4 * 86_400_000L, now - 4 * 86_400_000L + 3_600_000L, now, offsetMs = 600_000L)))
    }

    @Test fun flussonicHonoursExplicitTemplatesAndRejectsUnknownEndpoints() {
        val root = "https://provider.test/channel/"
        assertEquals(root + "custom/" + start / 1000,
            ready(resolve("fs", root + "custom/{utc}", url = root + "index.m3u8")).url)
        assertEquals(root + "index.m3u8?utc=" + start / 1000,
            ready(resolve("flussonic", "?utc={utc}", url = root + "index.m3u8")).url)
        for (suffix in listOf("unknown.m3u8", "42.ts", "timeshift_abs-1.ts", "index-1-60.m3u8", ""))
            assertEquals(CatchupUnavailable.INVALID_TEMPLATE, reason(resolve("fs", null, url = root + suffix)))
        assertEquals(CatchupUnavailable.INVALID_TEMPLATE, reason(resolve("fs", null, url = "https://provider.test/index.m3u8")))
        assertEquals(CatchupUnavailable.UNKNOWN_DEPTH, reason(resolve("fs", null, days = null, url = root + "index.m3u8")))
        assertEquals(CatchupUnavailable.NOT_FINISHED, reason(resolve("fs", null, to = now + 1000L, url = root + "index.m3u8")))
        assertEquals(CatchupUnavailable.UNSAFE_URL, reason(resolve("fs", null, url = "file:///channel/index.m3u8")))
        assertEquals(CatchupUnavailable.INVALID_TEMPLATE, reason(resolve("fs", root + "static.m3u8", url = root + "index.m3u8")))
    }

    @Test fun calendarTokensUseUtcAndUndoGuideAndProviderCorrection() {
        val result = ready(resolve(template = "https://provider.test/archive/{Y}-{m}-{d}/{H}-{M}-{S}/{duration:60}",
            correction = "-1.5", shift = 120))
        assertEquals("https://provider.test/archive/2026-12-08/14-30-00/60", result.url)
        assertEquals(start, result.programmeStartMs)
    }

    @Test fun requiresKnownRetentionAndFinishedProgrammeWithinWindow() {
        assertEquals(CatchupUnavailable.NO_METADATA, reason(resolve(days = 0)))
        assertEquals(CatchupUnavailable.NO_METADATA, reason(resolve(null, null, null)))
        assertEquals(CatchupUnavailable.UNKNOWN_DEPTH, reason(resolve(days = null)))
        assertEquals(CatchupUnavailable.UNKNOWN_DEPTH, reason(resolve(days = 366)))
        assertEquals(CatchupUnavailable.NOT_FINISHED, reason(resolve(from = now - 60_000, to = now + 60_000)))
        assertEquals(CatchupUnavailable.NOT_FINISHED, reason(resolve(from = now, to = now + 3600000)))
        val boundary = now - 3 * 86_400_000L
        assertTrue(resolve(from = boundary, to = boundary + 3600000) is CatchupResult.Ready)
        assertEquals(CatchupUnavailable.OUTSIDE_WINDOW, reason(resolve(from = boundary - 1, to = boundary + 3600000)))
        assertEquals(CatchupUnavailable.INVALID_TIME, reason(resolve(from = start, to = start)))
        assertEquals(CatchupUnavailable.INVALID_TIME, reason(resolve(correction = "NaN")))
    }

    @Test fun invalidTemplatesAndUnsafeUrlsNeverFallBackToLive() {
        for (template in listOf("https://provider.test/static.ts", "https://provider.test/{unknown}/{utc}",
            "https://provider.test/{utc}/{duration:0}", "https://provider.test/{utc}/{offset:-1}",
            "https://provider.test/{utc}/{catchup-id}", "https://provider.test/{utc}|Cookie=secret"))
            assertEquals(CatchupUnavailable.INVALID_TEMPLATE, reason(resolve(template = template)))
        assertEquals(CatchupUnavailable.INVALID_TEMPLATE, reason(resolve("append", "https://provider.test/{utc}")))
        for (template in listOf("http://provider.test/{utc}", "file:///tmp/{utc}", "https://a:b@provider.test/{utc}"))
            assertEquals(CatchupUnavailable.UNSAFE_URL, reason(resolve(template = template)))
        val crossOrigin = ready(resolve(template = "https://archive.test/{utc}"))
        assertFalse(crossOrigin.sameOrigin)
    }

    @Test fun xmltvIdInArchiveTemplateIsRequiredAndCannotInjectUrlSyntax() {
        val metadata = M3uCatchup("default", "https://archive.test/recording/{catchup-id}?utc={utc}", 3, null)
        fun request(id: String?, offset: Long = 0L) =
            M3uCatchupResolver.resolve(live, metadata, start, end, now, offsetMs = offset, catchupId = id)
        val result = ready(request("episode-42"))
        assertEquals("https://archive.test/recording/episode-42?utc=${start / 1000}", result.url)
        assertFalse(result.sameOrigin)
        assertFalse(result.serverSeek)
        assertEquals(CatchupUnavailable.UNSUPPORTED_MODE, reason(request("episode-42", 60_000L)))
        for (id in listOf(null, "", "..", "a/b", "x&token=y", "x%2Fz", "x?y", "x#y", "x".repeat(1025)))
            assertEquals(CatchupUnavailable.INVALID_TEMPLATE, reason(request(id)))
        val authority = M3uCatchup("default", "https://{catchup-id}.test/recording/{utc}", 3, null)
        assertEquals(CatchupUnavailable.INVALID_TEMPLATE, reason(M3uCatchupResolver.resolve(
            live, authority, start, end, now, catchupId = "host")))
        val append = M3uCatchup("append", "?record={catchup-id}", 3, null)
        assertEquals("$live&record=42", ready(M3uCatchupResolver.resolve(
            live, append, start, end, now, catchupId = "42")).url)
    }

    @Test fun vodCanUseFullXmltvRecordingUrlButNeverDowngradeOrUsePlugin() {
        val metadata = M3uCatchup("vod", null, 3, null)
        fun request(id: String?) = M3uCatchupResolver.resolve(live, metadata, start, end, now, catchupId = id)
        val archive = "https://archive.test/recording.m3u8?token=secret"
        val result = ready(request(archive))
        assertEquals(archive, result.url)
        assertFalse(result.sameOrigin)
        assertFalse(result.serverSeek)
        assertFalse(result.toString().contains("secret"))
        assertEquals(CatchupUnavailable.INVALID_TEMPLATE, reason(request(null)))
        assertEquals(CatchupUnavailable.INVALID_TEMPLATE, reason(request(live)))
        for (id in listOf("plugin://test/42", "http://archive.test/recording", "https://user:pass@archive.test/recording", "https://archive.test/recording#fragment"))
            assertEquals(CatchupUnavailable.UNSAFE_URL, reason(request(id)))
    }

    @Test fun timedVodUsesSeparateHttpResourceWithoutServerSeek() {
        val template = "https://archive.test/recording/{utc}/{duration}.m3u8"
        val result = ready(resolve("vod", template))
        assertEquals("https://archive.test/recording/${start / 1000}/3600.m3u8", result.url)
        assertFalse(result.sameOrigin)
        assertFalse(result.serverSeek)
        assertEquals(start, result.programmeStartMs)
        assertEquals(end, result.programmeEndMs)
        assertEquals(CatchupUnavailable.UNSUPPORTED_MODE, reason(M3uCatchupResolver.resolve(
            live, M3uCatchup("vod", template, 3, null), start, end, now, offsetMs = 60_000L)))
        assertEquals(CatchupUnavailable.INVALID_TEMPLATE, reason(resolve("vod", null)))
        assertEquals(CatchupUnavailable.INVALID_TEMPLATE, reason(resolve("vod", "{catchup-id}")))
        assertEquals(CatchupUnavailable.UNSAFE_URL, reason(resolve("vod", "plugin://test/{utc}")))
        assertEquals(CatchupUnavailable.UNKNOWN_DEPTH, reason(resolve("vod", template, days = null)))
        assertEquals(CatchupUnavailable.NOT_FINISHED, reason(resolve("vod", template, to = now + 1000L)))
    }

    @Test fun legacyTimeshiftAndDeclaredRetentionUseQueryConvention() {
        val rows = mutableListOf<M3uChannel>()
        M3uParser.parse(StringReader("""
            #EXTM3U
            #EXTINF:-1 timeshift="3",Legacy
            https://provider.test/live.ts?token=secret
            #EXTINF:-1 timeshift="0",Disabled
            https://provider.test/live.ts
            #EXTINF:-1 catchup-days="3",Depth only
            https://provider.test/live.ts
            #EXTINF:-1 tvg-rec="3",Recording hint
            https://provider.test/live.ts
        """.trimIndent()), onEntry = { rows.add(it) })
        fun entry(i: Int) = M3uCatchupResolver.resolve(rows[i].url, rows[i].catchup, start, end, now)
        assertEquals("https://provider.test/live.ts?token=secret&utc=${start / 1000}&lutc=${now / 1000}",
            ready(entry(0)).url)
        assertEquals(CatchupUnavailable.NO_METADATA, reason(entry(1)))
        for (i in 2..3) assertEquals("https://provider.test/live.ts?utc=${start / 1000}&lutc=${now / 1000}", ready(entry(i)).url)
    }

    @Test fun worksWithInheritedMetadataFromM3uParser() {
        val rows = mutableListOf<M3uChannel>()
        M3uParser.parse(StringReader("""
            #EXTM3U catchup="append" catchup-days="3" catchup-source="?utc={utc}&duration={duration}"
            #EXTINF:-1,One
            https://provider.test/one
            #EXTINF:-1 catchup-days="0",Two
            https://provider.test/two
        """.trimIndent()), onEntry = { rows.add(it) })
        assertEquals(2, rows.size)
        val first = rows.first()
        assertEquals("https://provider.test/one?utc=${start / 1000}&duration=3600",
            ready(M3uCatchupResolver.resolve(first.url, first.catchup, start, end, now)).url)
        val second = rows.last()
        assertEquals(CatchupUnavailable.NO_METADATA,
            reason(M3uCatchupResolver.resolve(second.url, second.catchup, start, end, now)))
    }
}
