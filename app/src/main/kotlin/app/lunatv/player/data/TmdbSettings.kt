package app.lunatv.player.data

import android.content.Context
import android.util.Base64
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import app.lunatv.core.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val Context.tmdbStore by preferencesDataStore(name = "luna_tmdb")
internal enum class TmdbLanguage(val tag: String?) { SYSTEM(null), RU("ru-RU"), DE("de-DE"), EN("en-US") }
internal data class TmdbPreferences(val hasToken: Boolean = false, val enabled: Boolean = false,
    val language: TmdbLanguage = TmdbLanguage.SYSTEM, val revision: String = "") {
    val active get() = TmdbAttribution.ready && enabled && hasToken
}

/** Release gate: enabled together with bundled TMDB logo and required notice in About. */
internal object TmdbAttribution {
    const val ready = true
}

internal class TmdbSettings(context: Context, private val cipher: ConnectionCipher) {
    private val store = context.applicationContext.tmdbStore
    private val nonce = stringPreferencesKey("token_nonce")
    private val encrypted = stringPreferencesKey("token_ciphertext")
    private val revision = stringPreferencesKey("revision")
    private val enabled = booleanPreferencesKey("enabled")
    private val language = stringPreferencesKey("language")
    private val aad = "luna.tmdb.token.v1"
    private val mutex = Mutex()
    private var client: Pair<String, TmdbMetadataRepository>? = null

    private fun decode(p: Preferences) = TmdbPreferences(
        hasToken = !p[nonce].isNullOrEmpty() && !p[encrypted].isNullOrEmpty(),
        enabled = p[enabled] ?: false,
        language = TmdbLanguage.entries.firstOrNull { it.name == p[language] } ?: TmdbLanguage.SYSTEM,
        revision = p[revision].orEmpty())
    val preferences = store.data.map(::decode).distinctUntilChanged()

    suspend fun saveToken(value: String) = withContext(Dispatchers.IO) {
        val token = value.trim()
        require(token.length in 1..8192 && token.all { it.code in 33..126 })
        val bytes = token.toByteArray(Charsets.UTF_8)
        val payload = try { cipher.sealBytes(aad, bytes) } finally { bytes.fill(0) }
        store.edit {
            it[nonce] = Base64.encodeToString(payload.nonce, Base64.NO_WRAP)
            it[encrypted] = Base64.encodeToString(payload.ciphertext, Base64.NO_WRAP)
            it[revision] = java.util.UUID.randomUUID().toString()
            it[enabled] = false
        }
        mutex.withLock { client = null }
    }

    suspend fun clearToken() {
        store.edit {
            it.remove(nonce); it.remove(encrypted); it.remove(revision)
            it[enabled] = false
        }
        mutex.withLock { client = null }
    }

    suspend fun setLanguage(value: TmdbLanguage) { store.edit { it[language] = value.name } }

    suspend fun setEnabled(value: Boolean) {
        store.edit {
            require(!value || (TmdbAttribution.ready && decode(it).hasToken))
            it[enabled] = value
        }
        if (!value) mutex.withLock { client = null }
    }

    /** Fetch only for an open detail screen; configuration changes invalidate the result. */
    suspend fun enrich(item: VodItem, expected: TmdbPreferences, systemLocale: String): VodMetadata? =
        withContext(Dispatchers.IO) {
            if (!expected.active || item.providerMetadata.externalIds == null) return@withContext null
            try {
                val p = store.data.first()
                if (decode(p) != expected) return@withContext null
                val api = mutex.withLock {
                    if (preferences.first() != expected) return@withLock null
                    client?.takeIf { it.first == expected.revision }?.second ?: run {
                        val bytes = cipher.openBytes(aad,
                            Base64.decode(p[nonce], Base64.NO_WRAP),
                            Base64.decode(p[encrypted], Base64.NO_WRAP))
                        val token = try { bytes.toString(Charsets.UTF_8) } finally { bytes.fill(0) }
                        TmdbMetadataRepository(token).also { client = expected.revision to it }
                    }
                }
                val result = api?.find(item, expected.language.tag ?: systemLocale)
                if (preferences.first() == expected) result else null
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { null }
        }
}
