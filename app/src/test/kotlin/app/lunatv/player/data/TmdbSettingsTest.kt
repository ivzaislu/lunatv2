package app.lunatv.player.data

import android.app.Application
import app.lunatv.core.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30], application = Application::class)
class TmdbSettingsTest {
    @Test fun tokenIsWriteOnlyAndActivationRequiresExplicitOptIn() = runBlocking {
        var encryptedCalls = 0
        val cipher = ConnectionCipher(
            encryptPayload = { aad, data ->
                assertEquals("luna.tmdb.token.v1", aad)
                encryptedCalls++
                EncryptedPayload(byteArrayOf(1, 2, 3), data.map { (it.toInt() xor 0x55).toByte() }.toByteArray())
            },
            decryptPayload = { _, _, _ -> error("Inactive service must not decrypt") })
        val context = RuntimeEnvironment.getApplication()
        val settings = TmdbSettings(context, cipher)
        try {
            settings.clearToken()
            assertFalse(settings.preferences.first().hasToken)
            settings.saveToken("private-test-token")
            val first = settings.preferences.first()
            assertTrue(first.hasToken)
            assertFalse(first.active)
            assertFalse(first.enabled)
            assertFalse(first.toString().contains("private-test-token"))
            val persisted = java.io.File(context.filesDir, "datastore/luna_tmdb.preferences_pb")
            assertTrue(persisted.exists())
            assertFalse(persisted.readBytes().toString(Charsets.UTF_8).contains("private-test-token"))
            settings.setLanguage(TmdbLanguage.DE)
            assertEquals(TmdbLanguage.DE, settings.preferences.first().language)
            settings.saveToken("replacement-token")
            val changed = settings.preferences.first()
            assertNotEquals(first.revision, changed.revision)
            assertEquals(2, encryptedCalls)
            assertTrue(TmdbAttribution.ready)
            settings.setEnabled(true)
            assertTrue(settings.preferences.first().active)
            settings.setEnabled(false)
            assertFalse(settings.preferences.first().active)
            val item = VodItem(VodKey("source", MediaKind.MOVIE, "42"), "Film",
                VodMetadata(externalIds = ExternalMediaIds(MetadataKind.MOVIE, 42)))
            assertNull(settings.enrich(item, settings.preferences.first(), "de-DE"))
            settings.setEnabled(true)
            settings.saveToken("third-token")
            assertFalse(settings.preferences.first().active)
            settings.saveToken("a".repeat(32), activate = true)
            assertTrue(settings.preferences.first().hasToken)
            assertTrue(settings.preferences.first().active)
            settings.clearToken()
            assertFalse(settings.preferences.first().hasToken)
            assertFalse(settings.preferences.first().active)
        } finally { settings.clearToken() }
    }
}
