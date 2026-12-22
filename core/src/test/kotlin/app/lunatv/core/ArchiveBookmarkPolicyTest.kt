package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class ArchiveBookmarkPolicyTest {
    @Test fun stalkerCapabilityUsesExplicitFlagsWithoutGuessing() {
        assertEquals(true, stalkerArchiveHint("1", null))
        assertEquals(false, stalkerArchiveHint("0", "7"))
        assertEquals(true, stalkerArchiveHint(null, "7"))
        assertEquals(false, stalkerArchiveHint(null, "0"))
        assertNull(stalkerArchiveHint(null, null))
    }

    @Test fun m3uCapabilityDoesNotNeedFutureRecordingId() {
        assertTrue(M3uCatchupResolver.advertisesArchive(M3uCatchup("vod", "{catchup-id}", 3, null)))
        assertFalse(M3uCatchupResolver.advertisesArchive(M3uCatchup("none", null, 3, null)))
        assertFalse(M3uCatchupResolver.advertisesArchive(M3uCatchup("append", null, 3, null)))
        assertFalse(M3uCatchupResolver.advertisesArchive(M3uCatchup("append", "?utc={utc}", null, null)))
    }
}
