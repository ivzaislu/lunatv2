package app.lunatv.player.data

import android.content.Context
import android.util.Base64
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import app.lunatv.core.*
import app.lunatv.player.R
import kotlinx.coroutines.*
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

internal class TmdbSettings(context: Context, private val cipher: ConnectionCipher,
    private val store: androidx.datastore.core.DataStore<Preferences> = context.applicationContext.tmdbStore) {
    private val nonce = stringPreferencesKey("token_nonce")
    private val encrypted = stringPreferencesKey("token_ciphertext")
    private val revision = stringPreferencesKey("revision")
    private val enabled = booleanPreferencesKey("enabled")
    private val language = stringPreferencesKey("language")
    private val aad = "luna.tmdb.token.v1"
    private val mutex = Mutex()
    private var client: Pair<String, TmdbMetadataRepository>? = null
    // Independent of the settings screen: navigating away cannot cancel a completed key entry.
    private val keyScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var keyJob: Job? = null
    private val connection = MutableStateFlow(TmdbStatus.NOT_CHECKED)
    val connectionStatus = connection.asStateFlow()
    val diagnostics = TmdbDiagnostics()

    /** Called after inline editing finishes. Validate a replacement before
     * touching the stored credential; do not activate a previously disabled key. */
    fun submitKey(raw: String) {
        keyJob?.cancel()
        val value = raw.trim()
        if (!TmdbMetadataRepository.isCompleteCredential(value)) {
            connection.value = TmdbStatus.NOT_CHECKED
            return
        }
        connection.value = TmdbStatus.CHECKING
        keyJob = keyScope.launch {
            try {
                delay(700)
                val before = preferences.first()
                val result = withContext(Dispatchers.IO) {
                    TmdbMetadataRepository(value).checkConnection()
                }
                if (result == TmdbStatus.CONNECTED && preferences.first() == before) {
                    // Initial successful connection keeps the existing automatic
                    // activation behaviour. Replacing a disabled key keeps it off.
                    saveToken(value, activate = !before.hasToken || before.enabled)
                    connection.value = if (preferences.first().enabled) result else TmdbStatus.DISABLED
                } else connection.value = result
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { connection.value = TmdbStatus.STORAGE_ERROR }
        }
    }

    internal suspend fun submitBrowserKey(value: String) = withContext(Dispatchers.Main.immediate) {
        require(TmdbMetadataRepository.isCompleteCredential(value.trim()))
        submitKey(value)
    }

    /** Opening settings must not enable a disabled service or make a request. */
    fun ensureConnection() {
        if (keyJob?.isActive == true) return
        keyJob = keyScope.launch {
            try { refreshConnection() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { connection.value = TmdbStatus.STORAGE_ERROR }
        }
    }

    internal suspend fun refreshConnection() {
        val prefs = preferences.first()
        if (!prefs.hasToken) {
            connection.value = TmdbStatus.NO_TOKEN
        } else if (!prefs.enabled) {
            connection.value = TmdbStatus.DISABLED
        } else {
            connection.value = TmdbStatus.CHECKING
            connection.value = checkConnection(prefs)
        }
    }

    private fun decode(p: Preferences) = TmdbPreferences(
        hasToken = !p[nonce].isNullOrEmpty() && !p[encrypted].isNullOrEmpty(),
        enabled = p[enabled] ?: false,
        language = TmdbLanguage.entries.firstOrNull { it.name == p[language] } ?: TmdbLanguage.SYSTEM,
        revision = p[revision].orEmpty())
    val preferences = store.data.map(::decode).distinctUntilChanged()
    private val policyPrefix = "source_policy_"
    private fun decodePolicies(p: Preferences): Map<String, TmdbEnrichmentPolicy> =
        p.asMap().mapNotNull { (key, value) ->
            if (key.name.startsWith(policyPrefix) && value is String)
                key.name.removePrefix(policyPrefix) to TmdbEnrichmentPolicy.decode(value)
            else null
        }.toMap()
    val sourcePolicies = store.data.map(::decodePolicies).distinctUntilChanged()

    suspend fun updateSourcePolicy(sourceId: String, update: (TmdbEnrichmentPolicy) -> TmdbEnrichmentPolicy) {
        require(sourceId.isNotBlank() && sourceId.length <= 128)
        val key = stringPreferencesKey(policyPrefix + sourceId)
        store.edit { p ->
            val old = p[key]?.let { TmdbEnrichmentPolicy.decode(it) } ?: TmdbEnrichmentPolicy()
            p[key] = update(old).encode()
        }
    }

    suspend fun removeSourcePolicy(sourceId: String) {
        store.edit { it.remove(stringPreferencesKey(policyPrefix + sourceId)) }
        diagnostics.reset(sourceId)
    }

    suspend fun saveToken(value: String, activate: Boolean = false) = withContext(Dispatchers.IO) {
        val token = value.trim()
        require(token.length in 1..8192 && token.all { it.code in 33..126 })
        val bytes = token.toByteArray(Charsets.UTF_8)
        val payload = try { cipher.sealBytes(aad, bytes) } finally { bytes.fill(0) }
        store.edit {
            it[nonce] = Base64.encodeToString(payload.nonce, Base64.NO_WRAP)
            it[encrypted] = Base64.encodeToString(payload.ciphertext, Base64.NO_WRAP)
            it[revision] = java.util.UUID.randomUUID().toString()
            it[enabled] = activate && TmdbAttribution.ready
        }
        mutex.withLock { client = null }
    }

    suspend fun clearToken() {
        store.edit {
            it.remove(nonce); it.remove(encrypted); it.remove(revision)
            it[enabled] = false
        }
        mutex.withLock { client = null }
        connection.value = TmdbStatus.NO_TOKEN
    }

    suspend fun setLanguage(value: TmdbLanguage) { store.edit { it[language] = value.name } }

    suspend fun setEnabled(value: Boolean) {
        store.edit {
            require(!value || (TmdbAttribution.ready && decode(it).hasToken))
            it[enabled] = value
        }
        if (!value) {
            mutex.withLock { client = null }
            connection.value = TmdbStatus.DISABLED
        } else connection.value = TmdbStatus.NOT_CHECKED
    }

    private suspend fun clientFor(expected: TmdbPreferences): TmdbMetadataRepository? {
        val p = store.data.first()
        if (decode(p) != expected || !expected.hasToken) return null
        return mutex.withLock {
            if (preferences.first() != expected) return@withLock null
            client?.takeIf { it.first == expected.revision }?.second ?: run {
                val bytes = cipher.openBytes(aad,
                    Base64.decode(p[nonce], Base64.NO_WRAP),
                    Base64.decode(p[encrypted], Base64.NO_WRAP))
                val token = try { bytes.toString(Charsets.UTF_8) } finally { bytes.fill(0) }
                TmdbMetadataRepository(token).also { client = expected.revision to it }
            }
        }
    }

    suspend fun checkConnection(expected: TmdbPreferences): TmdbStatus = withContext(Dispatchers.IO) {
        if (!expected.hasToken) return@withContext TmdbStatus.NO_TOKEN
        try {
            val api = clientFor(expected) ?: return@withContext TmdbStatus.NOT_CHECKED
            val result = api.checkConnection()
            if (preferences.first() == expected) result else TmdbStatus.NOT_CHECKED
        } catch (e: CancellationException) { throw e }
          catch (_: Exception) { TmdbStatus.STORAGE_ERROR }
    }

    suspend fun lookupSeason(series: VodItem, number: Int, expected: TmdbPreferences,
                             expectedPolicy: TmdbEnrichmentPolicy, systemLocale: String): TmdbSeasonMetadata? =
        withContext(Dispatchers.IO) {
            if (!expected.active || !expectedPolicy.enabled) return@withContext null
            try {
                fun policy(p: Map<String, TmdbEnrichmentPolicy>) = p[series.key.sourceId] ?: TmdbEnrichmentPolicy()
                if (policy(sourcePolicies.first()) != expectedPolicy) return@withContext null
                val api = clientFor(expected) ?: return@withContext null
                val result = api.lookupSeason(series, number, expected.language.tag ?: systemLocale) {
                    diagnostics.event(series.key.sourceId, it)
                }
                if (preferences.first() == expected && policy(sourcePolicies.first()) == expectedPolicy) result else null
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { null }
        }

    suspend fun enrich(item: VodItem, expected: TmdbPreferences, systemLocale: String): VodMetadata? =
        lookup(item, expected, systemLocale).metadata

    /** Reject a disabled or changed policy before decrypting the key or publishing a result. */
    suspend fun lookup(item: VodItem, expected: TmdbPreferences, systemLocale: String,
                       expectedPolicy: TmdbEnrichmentPolicy? = null): TmdbLookup =
        withContext(Dispatchers.IO) {
            if (!expected.active) return@withContext TmdbLookup(TmdbStatus.DISABLED)
            try {
                fun policy(p: Map<String, TmdbEnrichmentPolicy>) =
                    p[item.key.sourceId] ?: TmdbEnrichmentPolicy()
                val rule = policy(sourcePolicies.first())
                if (!rule.enabled) return@withContext TmdbLookup(TmdbStatus.DISABLED)
                if (expectedPolicy != null && rule != expectedPolicy)
                    return@withContext TmdbLookup(TmdbStatus.NOT_CHECKED)
                val api = clientFor(expected) ?: return@withContext TmdbLookup(TmdbStatus.NOT_CHECKED)
                val result = api.lookup(item, expected.language.tag ?: systemLocale) {
                    diagnostics.event(item.key.sourceId, it)
                }
                if (preferences.first() == expected && policy(sourcePolicies.first()) == rule) result
                else TmdbLookup(TmdbStatus.NOT_CHECKED)
            } catch (e: CancellationException) { throw e }
              catch (_: Exception) { TmdbLookup(TmdbStatus.STORAGE_ERROR) }
        }
}

internal fun TmdbStatus.messageRes(): Int = when (this) {
    TmdbStatus.NOT_CHECKED -> R.string.tmdb_not_checked
    TmdbStatus.CHECKING -> R.string.tmdb_checking
    TmdbStatus.DISABLED -> R.string.tmdb_status_disabled
    TmdbStatus.NO_TOKEN -> R.string.tmdb_token_missing
    TmdbStatus.CONNECTED -> R.string.tmdb_connected
    TmdbStatus.FOUND -> R.string.tmdb_found
    TmdbStatus.NO_ID -> R.string.tmdb_no_id
    TmdbStatus.NO_MATCH -> R.string.tmdb_no_match
    TmdbStatus.AUTH_ERROR -> R.string.tmdb_auth_error
    TmdbStatus.NETWORK_ERROR -> R.string.tmdb_network_error
    TmdbStatus.RATE_LIMIT -> R.string.tmdb_rate_limit
    TmdbStatus.INVALID_RESPONSE -> R.string.tmdb_invalid_response
    TmdbStatus.STORAGE_ERROR -> R.string.tmdb_storage_error
}
