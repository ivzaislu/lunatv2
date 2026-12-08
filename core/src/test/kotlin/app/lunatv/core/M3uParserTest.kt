package app.lunatv.core

import java.io.IOException
import java.io.Reader
import java.io.StringReader
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class M3uParserTest {
    private fun read(text: String, base: String? = "https://provider.test/list/channels.m3u", limits: M3uLimits = M3uLimits()): Pair<M3uParseResult, List<M3uChannel>> {
        val entries = mutableListOf<M3uChannel>()
        val result = M3uParser.parse(StringReader(text), base, limits, onEntry = { entries.add(it) })
        return result to entries
    }
    private fun fails(reason: M3uFailure, block: () -> Unit) {
        try { block(); fail("Expected parse failure") }
        catch (e: M3uParseException) { assertEquals(reason, e.reason) }
    }

    @Test fun quotedCommasBomCrLfAttributesAndRelativeResources() {
        val text = "\uFEFF#EXTM3U URL-TVG=\"../epg.xml,https://guide.test/epg.xml\" catchup=\"append\" catchup-days=\"7\"\r\n" +
            "#EXTINF:-1 tvg-id = 'news.id' tvg-name=\"News, HD\" tvg-logo=\"../logo.png\" group-title=\"World, News\" tvg-chno=001,Actual, title tvg-id=not-an-attribute\r\n" +
            "../live/news.ts?token=secret\r\n"
        val (result, entries) = read(text)
        assertEquals(1, result.entries)
        assertEquals(listOf("https://provider.test/epg.xml", "https://guide.test/epg.xml"), result.header.epgUrls)
        val channel = entries.single()
        assertEquals("Actual, title tvg-id=not-an-attribute", channel.name)
        assertEquals("news.id", channel.tvgId)
        assertEquals("News, HD", channel.tvgName)
        assertEquals("World, News", channel.group)
        assertEquals("001", channel.number)
        assertEquals("https://provider.test/logo.png", channel.logo)
        assertEquals("https://provider.test/live/news.ts?token=secret", channel.url)
        assertEquals(7, channel.catchup.days)
        assertEquals("append", channel.catchup.type)
    }

    @Test fun headersHaveDefinedPrecedenceAndNeverLeakToAnotherEntry() {
        val (result, channels) = read("""
            #EXTM3U user-agent="global"
            #EXTINF:-1 user-agent="channel",One
            #EXTVLCOPT:http-user-agent=vlc
            #EXTVLCOPT:http-origin=https://site.test
            https://cdn.test/one|User-Agent=pipe%20agent&Cookie=session%3Dsecret
            #EXTINF:-1,Two
            #EXTGRP:Second group
            https://cdn.test/two
        """.trimIndent())
        assertEquals(2, result.entries)
        assertEquals("pipe agent", channels[0].headers["User-Agent"])
        assertEquals("session=secret", channels[0].headers["Cookie"])
        assertEquals("https://site.test", channels[0].headers["Origin"])
        assertEquals(mapOf("User-Agent" to "global"), channels[1].headers)
        assertEquals("Second group", channels[1].group)
        assertNull(channels[1].tvgId)
    }

    @Test fun malformedEntryAndHeadersDoNotContaminateNextChannel() {
        val (result, channels) = read("""
            #EXTM3U
            #EXTINF:-1 tvg-id="missing,broken
            #EXTVLCOPT:http-user-agent=secret
            https://cdn.test/bad
            #EXTINF:-1,Injected
            https://cdn.test/no|Cookie=a%0D%0AX-Test%3Aevil
            #EXTINF:-1,Invalid encoding
            https://cdn.test/no|User-Agent=%ZZ
            #EXTINF:-1,Good
            https://cdn.test/good
        """.trimIndent())
        assertEquals(3, result.skipped)
        assertEquals("Good", channels.single().name)
        assertTrue(channels.single().headers.isEmpty())
    }

    @Test fun unsupportedDirectivesBeforeAndAfterExtinfAreNotAdvertisedPlayable() {
        val (result, channels) = read("""
            #EXTM3U
            #KODIPROP:inputstream.adaptive.license_key=secret
            #EXTINF:-1,DRM
            https://cdn.test/drm
            #EXTINF:-1,Cookie JSON
            #EXTHTTP:{"Cookie":"secret"}
            https://cdn.test/json
            #EXTINF:-1,Unknown header
            https://cdn.test/no|Host=other.test
            #EXTINF:-1,Good
            https://cdn.test/good
        """.trimIndent())
        assertEquals(3, result.unsupported)
        assertEquals(3, result.skipped)
        assertEquals("Good", channels.single().name)
    }

    @Test fun bareAbsoluteUrlsDuplicatesAndUnresolvedRelativeUrls() {
        val (result, channels) = read("""
            #EXTM3U
            https://cdn.test/stream?token=one
            https://cdn.test/stream?token=one
            #EXTINF:-1,Local relative
            stream.ts
            #EXTINF:-1,Unsupported
            file:///etc/passwd
            not a channel
        """.trimIndent(), base = null)
        assertEquals(2, result.entries)
        assertEquals(3, result.skipped)
        assertEquals(channels[0].url, channels[1].url)
        assertEquals("", channels[0].name) // UI supplies a localized fallback, never URL-derived credentials
    }

    @Test fun catchupMetadataRemainsOpaqueAndChannelZeroOverridesHeaderDays() {
        val (_, channels) = read("""
            #EXTM3U catchup="append" catchup-days="7" catchup-source="?utc={utc}&duration={duration}"
            #EXTINF:-1 catchup-days="0" tvg-shift="-2.5",Live only
            https://cdn.test/one
            #EXTINF:-1 catchup-days="999",Unknown window
            https://cdn.test/two
        """.trimIndent())
        assertEquals(0, channels[0].catchup.days)
        assertEquals("?utc={utc}&duration={duration}", channels[0].catchup.sourceTemplate)
        assertEquals("-2.5", channels[0].attributes["tvg-shift"])
        assertNull(channels[1].catchup.days)
    }

    @Test fun legacyTimeshiftInfersShiftOnlyFromSelectedDepthTag() {
        val (_, channels) = read("""
            #EXTM3U timeshift="3"
            #EXTINF:-1,Inherited legacy
            https://cdn.test/one
            #EXTINF:-1 timeshift="0",Disabled
            https://cdn.test/two
            #EXTINF:-1 catchup-days="4",Depth only
            https://cdn.test/three
            #EXTINF:-1 tvg-rec="5",Recording hint only
            https://cdn.test/four
            #EXTINF:-1 catchup="none" timeshift="7",Explicit opt out
            https://cdn.test/five
            #EXTINF:-1 catchup="fs" timeshift="7",Explicit Flussonic
            https://cdn.test/six
            #EXTINF:-1 timeshift="3" catchup-source="?utc={utc}",Explicit template
            https://cdn.test/seven
            #EXTINF:-1 timeshift="bad",Malformed depth
            https://cdn.test/eight
        """.trimIndent())
        assertEquals(listOf("shift", "shift", null, null, "none", "fs", null, "shift"),
            channels.map { it.catchup.type })
        assertEquals(listOf(3, 0, 4, 5, 7, 7, 3, null), channels.map { it.catchup.days })
    }

    @Test fun rejectsHtmlEmptyInputAndHlsIncludingLateTags() {
        fails(M3uFailure.INVALID_HEADER) { read("<html>login required</html>") }
        fails(M3uFailure.INVALID_HEADER) { read("") }
        fails(M3uFailure.INVALID_HEADER) { read("#EXTM3U_WRONG\nhttps://cdn.test/a") }
        fails(M3uFailure.HLS_MANIFEST) { read("#EXTM3U\n#EXT-X-TARGETDURATION:10\n#EXTINF:10,\nsegment.ts") }
        fails(M3uFailure.HLS_MANIFEST) { read("#EXTM3U\n#EXTINF:-1,One\nhttps://cdn.test/a\n#EXT-X-STREAM-INF:BANDWIDTH=200") }
    }

    @Test fun hardLimitsFailInsteadOfReturningTruncatedSuccess() {
        fails(M3uFailure.LINE_LIMIT) { read("#EXTM3U\n#EXTINF:-1,too long", limits = M3uLimits(maxLineChars = 12)) }
        fails(M3uFailure.INPUT_LIMIT) { read("#EXTM3U\n", limits = M3uLimits(maxInputChars = 7)) }
        fails(M3uFailure.ENTRY_LIMIT) {
            read("#EXTM3U\nhttps://cdn.test/a\nhttps://cdn.test/b", limits = M3uLimits(maxEntries = 1))
        }
        fails(M3uFailure.ATTRIBUTE_LIMIT) {
            read("#EXTM3U a=1 b=2", limits = M3uLimits(maxAttributes = 1))
        }
    }

    @Test fun cancellationAndCallbackFailurePropagateAndReaderIsCallerOwned() {
        var closed = false
        val reader = object : StringReader("#EXTM3U\nhttps://cdn.test/a\n") { override fun close() { closed = true; super.close() } }
        var entries = 0
        M3uParser.parse(reader, onEntry = { entries++ })
        assertEquals(1, entries)
        assertFalse(closed)
        val canceled = CancellationException("cancelled")
        try {
            M3uParser.parse(StringReader("#EXTM3U\nhttps://cdn.test/a"), checkCanceled = { throw canceled }, onEntry = {})
            fail("Expected cancellation")
        } catch (e: CancellationException) { assertSame(canceled, e) }
        val callbackFailure = IllegalStateException("storage")
        try {
            M3uParser.parse(StringReader("#EXTM3U\nhttps://cdn.test/a"), onEntry = { throw callbackFailure })
            fail("Expected callback failure")
        } catch (e: IllegalStateException) { assertSame(callbackFailure, e) }
    }

    @Test fun secretValuesAreRedactedAndIoCauseDoesNotLeakInput() {
        val (result, channels) = read("#EXTM3U catchup-source=\"https://private.test/?token=secret\"\n#EXTINF:-1,Secret\nhttps://private.test/live?token=secret|Cookie=session%3Dsecret")
        for (value in listOf(result, result.header, channels.single(), channels.single().catchup)) {
            assertFalse(value.toString().contains("secret", true))
            assertFalse(value.toString().contains("private.test"))
        }
        val failingReader = object : Reader() {
            override fun read(buffer: CharArray, offset: Int, length: Int): Int { throw IOException("https://private.test/?secret") }
            override fun close() = Unit
        }
        try {
            M3uParser.parse(failingReader, onEntry = {})
            fail("Expected IO")
        } catch (e: M3uParseException) {
            assertEquals(M3uFailure.IO, e.reason)
            assertNull(e.cause)
            assertFalse(e.message.orEmpty().contains("secret"))
        }
    }

    @Test fun streamsLargeCatalogWithoutCollectingAllEntriesAndHandlesDanglingMetadata() {
        val source = buildString {
            append("#EXTM3U\n")
            repeat(10_000) { append("#EXTINF:-1,Channel\nhttps://cdn.test/live\n") }
            append("#EXTINF:-1,Dangling")
        }
        var count = 0
        val result = M3uParser.parse(StringReader(source), onEntry = { count++ })
        assertEquals(10_000, count)
        assertEquals(10_000, result.entries)
        assertEquals(1, result.skipped)
    }
}
