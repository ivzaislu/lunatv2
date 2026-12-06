package app.lunatv.player.data

import android.app.Application
import app.lunatv.core.Connection
import org.junit.Assert.*
import org.json.JSONObject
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
    @Test fun devicePortalAndTransportFieldsNeverNeedKeystore() {
        val cipher = ConnectionCipher(encryptPayload = { _, _ -> error("Only login/password may be encrypted") })
        val connection = Connection("https://list.test/m3u?token=value", mac = "00:11:22:33:44:55",
            portalKey = "portal-key", userAgent = "Luna", epgUrl = "https://guide.test/epg", serial = "serial",
            deviceId = "device", deviceId2 = "device2", signature = "signature")
        val row = cipher.seal("source", connection)
        assertNull(row.nonce); assertNull(row.ciphertext)
        val restored = cipher.open(row)
        assertEquals(connection.mac, row.mac)
        assertEquals(connection.portalKey, restored.portalKey)
        assertEquals(connection.serial, restored.serial)
        assertEquals(connection.deviceId, restored.deviceId)
        assertEquals(connection.deviceId2, restored.deviceId2)
        assertEquals(connection.signature, restored.signature)
        assertEquals(connection.endpoint, restored.endpoint)
    }

    @Test fun encryptedPayloadContainsExactlyLoginAndPassword() {
        var captured: JSONObject? = null
        val cipher = ConnectionCipher(
            encryptPayload = { aad, bytes ->
                assertEquals("credentials.v4\u0000source", aad)
                captured = JSONObject(bytes.toString(Charsets.UTF_8))
                EncryptedPayload(byteArrayOf(1), bytes.copyOf())
            },
            decryptPayload = { _, _, bytes -> bytes.copyOf() })
        val connection = Connection("https://portal.test", "login", "password", "mac", "portal-key",
            "Luna", "https://guide.test", "serial", "device", "device2", "signature")
        val row = cipher.seal("source", connection)
        assertEquals(setOf("username", "password"), captured!!.keys().asSequence().toSet())
        assertEquals("login", captured!!.getString("username"))
        assertEquals("password", captured!!.getString("password"))
        assertEquals("portal-key", row.portalKey)
        val restored = cipher.open(row)
        assertEquals(connection.username, restored.username)
        assertEquals(connection.password, restored.password)
        assertEquals(connection.mac, restored.mac)
        assertEquals(connection.signature, restored.signature)
    }
}
