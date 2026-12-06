package app.lunatv.player.data

import android.app.Application
import app.lunatv.core.Connection
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class ConnectionCipherTest {
    @Test fun ordinaryM3uConnectionDoesNotNeedAndroidKeystore() {
        val cipher = ConnectionCipher()
        val row = cipher.seal("source", Connection("https://list.test/m3u", userAgent = "Luna"))
        assertNull(row.nonce)
        assertNull(row.ciphertext)
        assertEquals("https://list.test/m3u", row.endpoint)
        assertEquals("Luna", cipher.open(row).userAgent)
    }
}
