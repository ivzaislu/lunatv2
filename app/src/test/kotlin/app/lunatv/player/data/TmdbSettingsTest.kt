package app.lunatv.player.data

import android.app.Application
import app.lunatv.core.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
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
    @Test fun sourcePoliciesAreIndependentAndPersistedWithoutToken() = runBlocking {
        val settings = TmdbSettings(RuntimeEnvironment.getApplication(), ConnectionCipher(
            encryptPayload = { _, _ -> error("no token needed") },
            decryptPayload = { _, _, _ -> error("no token needed") }))
        try {
            settings.updateSourcePolicy("source-a") {
                it.copy(modes = mapOf(TmdbField.POSTER to TmdbFieldMode.PROVIDER))
            }
            settings.updateSourcePolicy("source-b") {
                it.copy(enabled = false, modes = mapOf(TmdbField.RATING to TmdbFieldMode.PREFER))
            }
            val saved = settings.sourcePolicies.first()
            assertEquals(TmdbFieldMode.PROVIDER, saved["source-a"]?.mode(TmdbField.POSTER))
            assertEquals(TmdbFieldMode.MISSING, saved["source-a"]?.mode(TmdbField.RATING))
            assertFalse(saved["source-b"]!!.enabled)
            assertEquals(TmdbFieldMode.PREFER, saved["source-b"]?.configuredMode(TmdbField.RATING))
            settings.removeSourcePolicy("source-a")
            assertFalse(settings.sourcePolicies.first().containsKey("source-a"))
            assertTrue(settings.sourcePolicies.first().containsKey("source-b"))
        } finally {
            settings.removeSourcePolicy("source-a")
            settings.removeSourcePolicy("source-b")
        }
    }

    @Test fun disabledOrChangedPlaylistPolicyPreventsCredentialAccess() = runBlocking {
        val settings = TmdbSettings(RuntimeEnvironment.getApplication(), ConnectionCipher(
            encryptPayload = { _, data -> EncryptedPayload(byteArrayOf(1, 2, 3), data.copyOf()) },
            decryptPayload = { _, _, _ -> error("Policy must be checked before decryption") }))
        val source = "audit-source"
        val item = VodItem(VodKey(source, MediaKind.MOVIE, "42"), "Film",
            VodMetadata(externalIds = ExternalMediaIds(MetadataKind.MOVIE, 42)))
        try {
            settings.saveToken("test-token", activate = true)
            val prefs = settings.preferences.first()
            settings.updateSourcePolicy(source) { it.copy(enabled = false) }
            assertEquals(TmdbStatus.DISABLED, settings.lookup(item, prefs, "en-US").status)
            settings.updateSourcePolicy(source) { TmdbEnrichmentPolicy(modes = mapOf(TmdbField.POSTER to TmdbFieldMode.PROVIDER)) }
            assertEquals(TmdbStatus.NOT_CHECKED,
                settings.lookup(item, prefs, "en-US", TmdbEnrichmentPolicy()).status)
            assertEquals(0L, settings.diagnostics.sources.value[source]?.http ?: 0L)
        } finally {
            settings.removeSourcePolicy(source)
            settings.clearToken()
        }
    }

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
        // The global Context delegate survives Robolectric test sandboxes.
        // This disk assertion must use a store owned by this test's context.
        val persisted = java.io.File(context.filesDir, "datastore/tmdb-write-only-test.preferences_pb")
        val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val store = PreferenceDataStoreFactory.create(scope = storeScope, produceFile = { persisted })
        val settings = TmdbSettings(context, cipher, store)
        try {
            settings.clearToken()
            assertFalse(settings.preferences.first().hasToken)
            settings.saveToken("private-test-token")
            val first = settings.preferences.first()
            assertTrue(first.hasToken)
            assertFalse(first.active)
            assertFalse(first.enabled)
            assertFalse(first.toString().contains("private-test-token"))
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
        } finally { settings.clearToken(); storeScope.cancel() }
    }

    @Test fun openingDisabledSettingsDoesNotActivateOrDecryptAndClearKeepsPolicies() = runBlocking {
        var decryptions = 0
        val settings = TmdbSettings(RuntimeEnvironment.getApplication(), ConnectionCipher(
            encryptPayload = { _, bytes -> EncryptedPayload(byteArrayOf(1, 2, 3), bytes.copyOf()) },
            decryptPayload = { _, _, _ -> decryptions++; error("Disabled key must not be decrypted") }))
        val source = "tmdb-disabled-recheck"
        try {
            settings.saveToken("a".repeat(32), activate = false)
            settings.setLanguage(TmdbLanguage.DE)
            settings.updateSourcePolicy(source) {
                it.copy(modes = mapOf(TmdbField.POSTER to TmdbFieldMode.PREFER))
            }
            settings.refreshConnection()
            assertFalse(settings.preferences.first().enabled)
            assertTrue(settings.preferences.first().hasToken)
            assertEquals(TmdbStatus.DISABLED, settings.connectionStatus.value)
            assertEquals(0, decryptions)
            settings.clearToken()
            settings.refreshConnection()
            assertEquals(TmdbStatus.NO_TOKEN, settings.connectionStatus.value)
            assertFalse(settings.preferences.first().active)
            assertEquals(TmdbLanguage.DE, settings.preferences.first().language)
            assertEquals(TmdbFieldMode.PREFER, settings.sourcePolicies.first()[source]?.configuredMode(TmdbField.POSTER))
        } finally {
            settings.removeSourcePolicy(source)
            settings.clearToken()
            settings.setLanguage(TmdbLanguage.SYSTEM)
        }
    }

}
