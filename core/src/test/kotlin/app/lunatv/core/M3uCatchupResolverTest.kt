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

    @Test fun shiftUsesExplicitSipStyleQueryWithoutGuessingOtherModes() {
        val result = ready(resolve("shift", null))
        assertEquals("$live&utc=${start / 1000}&lutc=${now / 1000}", result.url)
        assertEquals(CatchupUnavailable.UNSUPPORTED_MODE, reason(resolve("xc", null)))
        assertEquals(CatchupUnavailable.UNSUPPORTED_MODE, reason(resolve("fs", null)))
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
