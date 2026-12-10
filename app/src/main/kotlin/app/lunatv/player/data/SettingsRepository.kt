package app.lunatv.player.data

import android.content.Context
import androidx.datastore.preferences.core.*
import app.lunatv.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import org.json.JSONArray
import org.json.JSONObject

private val Context.lunaSettings by preferencesDataStore(name = "luna_settings")

enum class StartSection { TV, MOVIES, SERIES, SETTINGS }
internal enum class PlaylistSort { NAME, NAME_DESC, TYPE }

/** The same immutable settings emission is read by many row collectors.
 * Decode its large JSON/maps once, without caching a previous editable value. */
private class PreferenceProjection<T>(private val decode: (Preferences) -> T) {
    private var last: Pair<Preferences, T>? = null
    @Synchronized fun read(value: Preferences): T {
        val cached = last
        if (cached != null && cached.first === value) return cached.second
        return decode(value).also { last = value to it }
    }
}

internal data class LiveLogoSettings(
    val appearance: AppearancePreferences, val logos: Map<String, ChannelLogoSource>,
    val feeds: List<String>, val mappings: Map<String, String>, val selections: Map<String, Set<String>>
) {
    fun policy(source: String) = logos[source] ?: appearance.channelLogoSource
    override fun toString() = "LiveLogoSettings(redacted)"
}

internal data class GuideFeedConfiguration(val saved: List<String>, val disabledScopes: Set<String> = emptySet()) {
    val active: List<String> = saved.filterNot { epgFeedScope(it) in disabledScopes }
    override fun toString() = "GuideFeedConfiguration(redacted)"
}

class SettingsRepository(context: Context) {
    private val store = context.applicationContext.lunaSettings
    /** Local change signal only; never export the preferences themselves to LAN. */
    internal val lanChangeSignal = store.data.map { Unit }
    private val lanServerEnabledKey = booleanPreferencesKey("lan_server_enabled_v1")
    internal val lanServerEnabled = store.data.map { it[lanServerEnabledKey] ?: false }.distinctUntilChanged()
    internal suspend fun setLanServerEnabled(enabled: Boolean) {
        store.edit { it[lanServerEnabledKey] = enabled }
    }
    private val playlistSortKey = stringPreferencesKey("playlist_sort_v1")
    internal val playlistSort = store.data.map { p ->
        PlaylistSort.entries.firstOrNull { it.name == p[playlistSortKey] } ?: PlaylistSort.NAME
    }.distinctUntilChanged()
    internal suspend fun setPlaylistSort(value: PlaylistSort) {
        store.edit { it[playlistSortKey] = value.name }
    }

    private val playlistLogoPrefix = "playlist_logo_v1_"
    private val archiveDisabledKey = stringSetPreferencesKey("playlist_archive_disabled_v1")
    internal val archiveDisabled = store.data.map { it[archiveDisabledKey].orEmpty() }.distinctUntilChanged()
    internal suspend fun setArchiveEnabled(id: String, enabled: Boolean) {
        require(id.isNotBlank() && id.length <= 128)
        store.edit { p ->
            val old = p[archiveDisabledKey].orEmpty()
            p[archiveDisabledKey] = if (enabled) old - id else old + id
        }
    }
    private val logoProjection = PreferenceProjection { p ->
        p.asMap().entries.mapNotNull { (key, value) ->
            if (key.name.startsWith(playlistLogoPrefix) && value is String)
                ChannelLogoSource.entries.firstOrNull { it.name == value }
                    ?.let { key.name.removePrefix(playlistLogoPrefix) to it } else null
        }.toMap()
    }
    internal val playlistLogos = store.data.map(logoProjection::read).distinctUntilChanged()
    internal suspend fun setPlaylistLogo(id: String, value: ChannelLogoSource?) {
        require(id.isNotBlank() && id.length <= 128)
        val key = stringPreferencesKey(playlistLogoPrefix + id)
        store.edit { p -> if (value == null) p.remove(key) else p[key] = value.name }
    }

    private val groupKeyPrefix = "playlist_groups_v1_"
    private fun groupKey(id: String) = stringPreferencesKey(groupKeyPrefix + id)
    private fun decodeGroupPolicy(raw: String?): PlaylistGroupPolicy = runCatching {
        if (raw == null) return@runCatching PlaylistGroupPolicy()
        val json = JSONObject(raw)
        val overrides = json.getJSONObject("overrides")
        require(overrides.length() <= 20_000)
        val prefixes = json.optJSONArray("disabledPrefixes")
        val disabled = if (prefixes == null) emptySet() else {
            require(prefixes.length() <= 20_000)
            (0 until prefixes.length()).map { prefixes.getString(it) }.filter(GroupPrefix::valid).toSet()
        }
        val channels = json.optJSONArray("hiddenChannels")
        val hidden = if (channels == null) emptySet() else {
            require(channels.length() <= 20_000)
            (0 until channels.length()).map { channels.getString(it) }
                .filter { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }.toSet()
        }
        PlaylistGroupPolicy(json.optBoolean("alphabetical"), json.optBoolean("showNew", true),
            overrides.keys().asSequence().associateWith { overrides.getBoolean(it) }, disabled, hidden)
    }.getOrDefault(PlaylistGroupPolicy())

    internal val playlistGroups = store.data.map { p ->
        p.asMap().entries.mapNotNull { (key, value) ->
            if (key.name.startsWith(groupKeyPrefix) && value is String)
                key.name.removePrefix(groupKeyPrefix) to decodeGroupPolicy(value)
            else null
        }.toMap()
    }.distinctUntilChanged()

    private suspend fun updateGroups(key: Preferences.Key<String>, change: (PlaylistGroupPolicy) -> PlaylistGroupPolicy) {
        store.edit { p ->
            val next = change(decodeGroupPolicy(p[key]))
            require(next.overrides.size <= 20_000 && next.overrides.keys.all { it.length == 64 })
            require(next.disabledPrefixes.size <= 20_000 && next.disabledPrefixes.all(GroupPrefix::valid))
            require(next.hiddenChannels.size <= 20_000 && next.hiddenChannels.all {
                it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' }
            })
            p[key] = JSONObject().put("alphabetical", next.alphabetical).put("showNew", next.showNew)
                .put("overrides", JSONObject(next.overrides))
                .put("disabledPrefixes", JSONArray(next.disabledPrefixes.sorted()))
                .put("hiddenChannels", JSONArray(next.hiddenChannels.sorted())).toString()
        }
    }

    internal suspend fun updatePlaylistGroups(id: String, change: (PlaylistGroupPolicy) -> PlaylistGroupPolicy) {
        require(id.isNotBlank() && id.length <= 128)
        updateGroups(groupKey(id), change)
    }

    private val vodGroupPrefix = "vod_groups_v1_"
    private fun vodGroupKey(id: String, kind: MediaKind) = stringPreferencesKey(vodGroupPrefix + kind.name + ":" + id)
    internal val vodGroupPolicies = store.data.map { p ->
        p.asMap().entries.mapNotNull { (key, value) ->
            if (!key.name.startsWith(vodGroupPrefix) || value !is String) return@mapNotNull null
            val parts = key.name.removePrefix(vodGroupPrefix).split(':', limit = 2)
            val kind = MediaKind.entries.firstOrNull { it.name == parts.firstOrNull() } ?: return@mapNotNull null
            if (parts.size == 2 && (kind == MediaKind.MOVIE || kind == MediaKind.SERIES))
                (kind to parts[1]) to decodeGroupPolicy(value)
            else null
        }.toMap()
    }.distinctUntilChanged()

    internal suspend fun updateVodGroups(id: String, kind: MediaKind, change: (PlaylistGroupPolicy) -> PlaylistGroupPolicy) {
        require(id.isNotBlank() && id.length <= 128 && (kind == MediaKind.MOVIE || kind == MediaKind.SERIES))
        updateGroups(vodGroupKey(id, kind), change)
    }

    internal suspend fun removePlaylistGroups(id: String) {
        store.edit { p ->
            p.remove(groupKey(id))
            p.remove(vodGroupKey(id, MediaKind.MOVIE))
            p.remove(vodGroupKey(id, MediaKind.SERIES))
            p.remove(playlistGuideKey(id))
            p.remove(stringPreferencesKey(playlistLogoPrefix + id))
            p[archiveDisabledKey] = p[archiveDisabledKey].orEmpty() - id
        }
    }
    // Absent: existing automatic policy. Empty set: provider only.
    // Nonempty: selected saved feed scopes; no duplicate URLs or downloads.
    private val playlistGuidePrefix = "playlist_guide_v1_"
    private fun playlistGuideKey(id: String) = stringSetPreferencesKey(playlistGuidePrefix + id)
    private val selectionProjection = PreferenceProjection { p ->
        p.asMap().entries.mapNotNull { (key, value) ->
            if (key.name.startsWith(playlistGuidePrefix) && value is Set<*>)
                key.name.removePrefix(playlistGuidePrefix) to value.filterIsInstance<String>().toSet()
            else null
        }.toMap()
    }
    internal val playlistGuideSelections = store.data.map(selectionProjection::read).distinctUntilChanged()
    internal suspend fun setPlaylistGuide(id: String, selected: Set<String>?) {
        require(id.isNotBlank() && id.length <= 128)
        store.edit { p ->
            val key = playlistGuideKey(id)
            if (selected == null) p.remove(key)
            else {
                require(selected.size <= GuideFeeds.MAX_URLS &&
                    selected.all { scope -> decodeFeeds(p).any { epgFeedScope(it) == scope } })
                p[key] = selected
            }
        }
    }
    internal suspend fun addPlaylistGuide(id: String, url: String, name: String = "") {
        require(id.isNotBlank() && id.length <= 128)
        val valid = GuideFeeds.validate(listOf(url)).single()
        store.edit { p ->
            val urls = GuideFeeds.validate((decodeFeeds(p) + valid).distinct())
            writeGuideFeeds(p, urls)
            val names = decodeFeedNames(p).toMutableMap()
            val feedScope = epgFeedScope(valid)
            if (feedScope !in names && name.isNotBlank()) {
                names[feedScope] = validateFeedName(name)
                writeFeedNames(p, names)
            }
            val key = playlistGuideKey(id)
            p[key] = (p[key].orEmpty().filter { scope -> urls.any { epgFeedScope(it) == scope } } +
                epgFeedScope(valid)).toSet()
        }
    }
    private val guideFeedsKey = stringPreferencesKey("guide_global_feeds_v2")
    private val oldGuideFeedsKey = stringPreferencesKey("guide_manual_feeds_v1")
    private fun decodeFeeds(p: Preferences): List<String> {
        p[guideFeedsKey]?.let { raw ->
            val list = JSONArray(raw)
            return GuideFeeds.validate((0 until list.length()).map { list.getString(it) })
        }
        // Preserve previously entered URLs, now as one ordered app-wide list.
        val old = JSONObject(p[oldGuideFeedsKey] ?: "{}")
        return GuideFeeds.validate(old.keys().asSequence().sorted().flatMap { id ->
            val list = old.getJSONArray(id)
            (0 until list.length()).asSequence().map { list.getString(it) }
        }.distinct().take(GuideFeeds.MAX_URLS).toList())
    }
    private val feedsProjection = PreferenceProjection(::decodeFeeds)
    internal val guideFeeds = store.data.map(feedsProjection::read).distinctUntilChanged()
    private val disabledGuideFeedsKey = stringSetPreferencesKey("guide_disabled_feeds_v1")
    private val guideFeedConfigurationProjection = PreferenceProjection { p ->
        GuideFeedConfiguration(feedsProjection.read(p), p[disabledGuideFeedsKey].orEmpty())
    }
    internal val guideFeedConfiguration = store.data.map(guideFeedConfigurationProjection::read).distinctUntilChanged()
    internal val activeGuideFeeds = guideFeedConfiguration.map { it.active }.distinctUntilChanged()
    internal suspend fun setGuideFeedEnabled(url: String, enabled: Boolean) {
        store.edit { p ->
            require(url in decodeFeeds(p))
            val scope = epgFeedScope(url)
            val disabled = p[disabledGuideFeedsKey].orEmpty()
            p[disabledGuideFeedsKey] = if (enabled) disabled - scope else disabled + scope
        }
    }
    // Optional display names are independent of URLs, so renaming never changes
    // the cache fingerprint or triggers a download. Existing URLs need no migration.
    private val guideFeedNamesKey = stringPreferencesKey("guide_feed_names_v1")
    private fun decodeFeedNames(p: Preferences): Map<String, String> {
        val json = JSONObject(p[guideFeedNamesKey] ?: "{}")
        return json.keys().asSequence().associateWith { json.getString(it) }
    }
    private fun writeFeedNames(p: MutablePreferences, names: Map<String, String>) {
        p[guideFeedNamesKey] = JSONObject(names).toString()
    }
    private fun validateFeedName(name: String): String = name.trim().also {
        require(it.length <= 120 && it.none(Char::isISOControl))
    }
    internal val guideFeedNames = store.data.map(::decodeFeedNames).distinctUntilChanged()

    private fun writeGuideFeeds(p: MutablePreferences, urls: List<String>,
                                replacement: Pair<String, String>? = null) {
        p[guideFeedsKey] = JSONArray(urls).toString()
        p.remove(oldGuideFeedsKey)
        val scopes = urls.map(::epgFeedScope).toSet()
        for ((key, value) in p.asMap().toMap()) {
            if (key.name.startsWith(playlistGuidePrefix) && value is Set<*>) {
                // An address edit retains explicit assignments to the edited feed.
                val next = value.filterIsInstance<String>()
                    .map { scope -> if (replacement != null && scope == replacement.first) replacement.second else scope }
                    .filter { it in scopes }.toSet()
                p[stringSetPreferencesKey(key.name)] = next
            }
        }
        writeFeedNames(p, decodeFeedNames(p).filterKeys { it in scopes })
        p[disabledGuideFeedsKey] = p[disabledGuideFeedsKey].orEmpty().map { scope ->
            if (replacement != null && scope == replacement.first) replacement.second else scope
        }.filter { it in scopes }.toSet()
    }

    internal suspend fun setGuideFeeds(urls: List<String>) {
        val validated = GuideFeeds.validate(urls)
        store.edit { p -> writeGuideFeeds(p, validated) }
    }

    /** Edit the ordered URL list and its label/assignments in one transaction. */
    internal suspend fun saveGuideFeed(original: String?, url: String, name: String) {
        val valid = GuideFeeds.validate(listOf(url)).single()
        val title = validateFeedName(name)
        store.edit { p ->
            val urls = decodeFeeds(p).toMutableList()
            if (original == null) urls.add(valid)
            else {
                val index = urls.indexOf(original)
                require(index >= 0)
                urls[index] = valid
            }
            val validated = GuideFeeds.validate(urls)
            val scope = epgFeedScope(valid)
            val replacement = original?.let { epgFeedScope(it) to scope }
            // Avoid touching the ordered URL setting on a name-only edit.
            if (original != valid) writeGuideFeeds(p, validated, replacement)
            val names = decodeFeedNames(p).toMutableMap()
            if (original != null && original != valid) names.remove(epgFeedScope(original))
            if (title.isBlank()) names.remove(scope) else names[scope] = title
            writeFeedNames(p, names)
        }
    }

    internal suspend fun moveGuideFeed(url: String, position: Int) {
        store.edit { p ->
            val urls = decodeFeeds(p).toMutableList()
            require(position in urls.indices && urls.remove(url))
            urls.add(position, url)
            writeGuideFeeds(p, GuideFeeds.validate(urls))
        }
    }

    internal suspend fun removeGuideFeed(url: String) {
        store.edit { p ->
            val urls = decodeFeeds(p).toMutableList()
            require(urls.remove(url))
            writeGuideFeeds(p, urls)
        }
    }

    internal suspend fun addGuideFeed(url: String) {
        val valid = GuideFeeds.validate(listOf(url)).single()
        store.edit { p ->
            val next = GuideFeeds.validate((decodeFeeds(p) + valid).distinct())
            writeGuideFeeds(p, next)
        }
    }
    private val guideMappingsKey = stringPreferencesKey("guide_channel_mappings_v1")
    private fun decodeMappings(p: Preferences): Map<String, String> {
        val json = JSONObject(p[guideMappingsKey] ?: "{}")
        return json.keys().asSequence().associateWith { json.getString(it) }
    }
    private val mappingProjection = PreferenceProjection(::decodeMappings)
    internal val guideMappings = store.data.map(mappingProjection::read).distinctUntilChanged()
    internal suspend fun setGuideMapping(mediaId: String, channelId: String?) {
        require(mediaId.length == 64 && mediaId.all { it in '0'..'9' || it in 'a'..'f' })
        require(channelId == null || channelId.isNotBlank() && channelId.length <= 8192)
        store.edit { p ->
            val next = decodeMappings(p).toMutableMap()
            if (channelId == null) next.remove(mediaId) else next[mediaId] = channelId
            require(next.size <= 10_000)
            p[guideMappingsKey] = JSONObject(next as Map<*, *>).toString()
        }
    }
    private val guideAutoKey = booleanPreferencesKey("guide_auto_refresh")
    private val guideHoursKey = intPreferencesKey("guide_refresh_hours")
    private val guideNowNextKey = booleanPreferencesKey("guide_show_now_next")
    private val guideProgressKey = booleanPreferencesKey("guide_show_progress")
    private fun decodeGuide(p: Preferences) = GuidePreferences(
        p[guideAutoKey] ?: true, p[guideHoursKey] ?: 6,
        p[guideNowNextKey] ?: true, p[guideProgressKey] ?: true
    ).normalized()
    val guide = store.data.map(::decodeGuide)
    suspend fun updateGuide(change: (GuidePreferences) -> GuidePreferences) {
        store.edit { p ->
            val next = change(decodeGuide(p)).normalized()
            p[guideAutoKey] = next.automaticRefresh
            p[guideHoursKey] = next.refreshHours
            p[guideNowNextKey] = next.showNowNext
            p[guideProgressKey] = next.showProgress
        }
    }

    private val diagnosticsKey = booleanPreferencesKey("diagnostics_enabled")
    val diagnosticsEnabled = store.data.map { it[diagnosticsKey] ?: false }
    suspend fun setDiagnosticsEnabled(enabled: Boolean) {
        store.edit { it[diagnosticsKey] = enabled }
        Diagnostics.enabled = enabled
    }
    private val columnsKey = intPreferencesKey("vod_grid_columns")
    private val yearKey = booleanPreferencesKey("appearance_year")
    private val ratingKey = booleanPreferencesKey("appearance_rating")
    private val logosKey = booleanPreferencesKey("appearance_logos")
    private val logoSourceKey = stringPreferencesKey("appearance_logo_source")
    private val previewKey = booleanPreferencesKey("appearance_preview")
    private val previewAutomaticKey = booleanPreferencesKey("appearance_preview_automatic")
    private val previewDelayKey = intPreferencesKey("appearance_preview_delay")
    private val numbersKey = booleanPreferencesKey("appearance_channel_numbers")
    private val clockKey = booleanPreferencesKey("appearance_osd_clock")
    private val technicalKey = booleanPreferencesKey("appearance_osd_technical")
    private val osdOrderKey = stringPreferencesKey("appearance_osd_order")
    private val osdHiddenKey = stringSetPreferencesKey("appearance_osd_hidden")
    private fun decodeAppearance(p: Preferences) = AppearancePreferences(
        p[columnsKey] ?: 8, p[yearKey] ?: true, p[ratingKey] ?: true, p[logosKey] ?: true, p[previewKey] ?: true,
        p[previewAutomaticKey] ?: false, p[previewDelayKey] ?: 1500, p[numbersKey] ?: true,
        p[clockKey] ?: true, p[technicalKey] ?: true,
        OsdLayout(p[osdOrderKey]?.split(',') ?: OsdLayout.DEFAULT_ORDER, p[osdHiddenKey].orEmpty()), ChannelLogoSource.fromStored(p[logoSourceKey])).normalized()
    private val appearanceProjection = PreferenceProjection(::decodeAppearance)
    val appearance = store.data.map(appearanceProjection::read)
    internal val liveLogoSettings: Flow<LiveLogoSettings> = store.data.map { p ->
        LiveLogoSettings(appearanceProjection.read(p), logoProjection.read(p), guideFeedConfigurationProjection.read(p).active,
            mappingProjection.read(p), selectionProjection.read(p))
    }.distinctUntilChanged()
    val vodColumns = appearance.map { it.posterColumns }
    suspend fun setVodColumns(value: Int) = updateAppearance { it.copy(posterColumns = value) }
    suspend fun updateAppearance(change: (AppearancePreferences) -> AppearancePreferences) {
        store.edit { p ->
            val next = change(decodeAppearance(p)).normalized()
            p[columnsKey] = next.posterColumns
            p[yearKey] = next.showYear
            p[ratingKey] = next.showRating
            p[logosKey] = next.showChannelLogos
            p[logoSourceKey] = next.channelLogoSource.name
            p[previewKey] = next.previewEnabled
            p[previewAutomaticKey] = next.previewAutomatic
            p[previewDelayKey] = next.previewDelayMs
            p[numbersKey] = next.showChannelNumbers
            p[clockKey] = next.showOsdClock
            p[technicalKey] = next.showOsdTechnical
            p[osdOrderKey] = next.osdLayout.order.joinToString(",")
            p[osdHiddenKey] = next.osdLayout.hidden
        }
    }
    private val resumeLiveKey = booleanPreferencesKey("start_last_live_v1")
    internal val resumeLastLive = store.data.map { it[resumeLiveKey] ?: true }.distinctUntilChanged()
    internal suspend fun setResumeLastLive(enabled: Boolean) { store.edit { it[resumeLiveKey] = enabled } }
    private val start = stringPreferencesKey("start_section")
    val startSection = store.data.map { prefs ->
        StartSection.entries.firstOrNull { it.name == prefs[start] } ?: StartSection.TV
    }
    private object P {
        val menuAction = stringPreferencesKey("remote_menu_action")
        val infoAction = stringPreferencesKey("remote_info_action")
        val menuDoubleAction = stringPreferencesKey("remote_menuDoubleAction")
        val menuHoldAction = stringPreferencesKey("remote_menuHoldAction")
        val infoDoubleAction = stringPreferencesKey("remote_infoDoubleAction")
        val infoHoldAction = stringPreferencesKey("remote_infoHoldAction")
        val vodSpeed = floatPreferencesKey("play_vod_speed")
        val subtitleSize = stringPreferencesKey("play_subtitle_text_size")
        val buffer = stringPreferencesKey("play_buffer")
        val picture = stringPreferencesKey("play_picture")
        val quality = stringPreferencesKey("play_quality")
        val audio = stringPreferencesKey("play_audio_language")
        val subtitles = stringPreferencesKey("play_subtitles")
        val output = stringPreferencesKey("play_audio_output")
        val videoDecoder = stringPreferencesKey("play_video_decoder")
        val audioDecoder = stringPreferencesKey("play_audio_decoder")
        val afr = booleanPreferencesKey("play_auto_frame_rate")
        val fallback = booleanPreferencesKey("play_decoder_fallback")
        val osd = intPreferencesKey("play_osd_seconds")
        val opacity = intPreferencesKey("play_osd_opacity")
        val showOsd = booleanPreferencesKey("play_osd_on_start")
    }
    val playback = store.data.map { decode(it) }
    private inline fun <reified T : Enum<T>> enum(value: String?, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == value } ?: fallback
    private val extraButtons = RemoteButton.entries.filter { it != RemoteButton.MENU && it != RemoteButton.INFO }
    private fun remoteKey(button: RemoteButton, gesture: RemoteGesture) = stringPreferencesKey("remote_extra_" + button.name + "_" + gesture.name)
    private fun extraActions(p: Preferences) = extraButtons.associateWith { button ->
        fun optional(gesture: RemoteGesture) =
            RemoteBindings.decodeOptional(button, gesture, p[remoteKey(button, gesture)])
        RemotePressActions(RemoteBindings.decode(button, p[remoteKey(button, RemoteGesture.SINGLE)]),
            optional(RemoteGesture.DOUBLE), optional(RemoteGesture.HOLD))
    }
    private fun decode(p: Preferences) = PlaybackPreferences(
        vodSpeed = p[P.vodSpeed] ?: 1f,
        subtitleTextSize = SubtitleTextSize.fromStoredName(p[P.subtitleSize]),
        buffer = enum(p[P.buffer], BufferProfile.BALANCED),
        picture = enum(p[P.picture], PictureMode.FIT),
        quality = enum(p[P.quality], VideoQuality.AUTO),
        audioLanguage = enum(p[P.audio], AudioLanguage.AUTO),
        subtitleLanguage = enum(p[P.subtitles], SubtitleLanguage.OFF),
        decoderFallback = p[P.fallback] ?: true,
        osdSeconds = p[P.osd] ?: 5,
        osdOpacity = p[P.opacity] ?: 90,
        osdOnStart = p[P.showOsd] ?: true,
        autoFrameRate = p[P.afr] ?: false,
        audioOutput = enum(p[P.output], AudioOutput.AUTO),
        videoDecoder = enum(p[P.videoDecoder], VideoDecoder.AUTO),
        audioDecoder = enum(p[P.audioDecoder], AudioDecoder.AUTO),
        menuAction = RemoteBindings.decode(RemoteButton.MENU, p[P.menuAction]),
        infoAction = RemoteBindings.decode(RemoteButton.INFO, p[P.infoAction]),
        menuDoubleAction = RemoteBindingAction.entries.firstOrNull { it.name == p[P.menuDoubleAction] },
        menuHoldAction = RemoteBindingAction.entries.firstOrNull { it.name == p[P.menuHoldAction] },
        infoDoubleAction = RemoteBindingAction.entries.firstOrNull { it.name == p[P.infoDoubleAction] },
        infoHoldAction = RemoteBindingAction.entries.firstOrNull { it.name == p[P.infoHoldAction] },
        extraRemoteActions = extraActions(p)
    ).normalized()
    suspend fun updatePlayback(change: (PlaybackPreferences) -> PlaybackPreferences) {
        store.edit { p -> writePlayback(p, change(decode(p)).normalized()) }
    }
    private fun writePlayback(p: MutablePreferences, next: PlaybackPreferences) {
        extraButtons.forEach { button ->
            val actions = next.remoteActions(button)
            p[remoteKey(button, RemoteGesture.SINGLE)] = actions.single.name
            actions.double?.let { p[remoteKey(button, RemoteGesture.DOUBLE)] = it.name } ?: p.remove(remoteKey(button, RemoteGesture.DOUBLE))
            // Persist an explicit disabled hold even when the button has a default hold.
            if (actions.hold != null || button.defaultHold != null)
                p[remoteKey(button, RemoteGesture.HOLD)] = (actions.hold ?: RemoteBindingAction.NONE).name
            else p.remove(remoteKey(button, RemoteGesture.HOLD))
        }
        p[P.vodSpeed] = next.vodSpeed
        p[P.subtitleSize] = next.subtitleTextSize.name
        p[P.buffer] = next.buffer.name
        p[P.picture] = next.picture.name
        p[P.quality] = next.quality.name
        p[P.audio] = next.audioLanguage.name
        p[P.subtitles] = next.subtitleLanguage.name
        p[P.fallback] = next.decoderFallback
        p[P.osd] = next.osdSeconds
        p[P.opacity] = next.osdOpacity
        p[P.showOsd] = next.osdOnStart
        p[P.afr] = next.autoFrameRate
        p[P.output] = next.audioOutput.name
        p[P.videoDecoder] = next.videoDecoder.name
        p[P.audioDecoder] = next.audioDecoder.name
        p[P.menuAction] = next.menuAction.name
        p[P.infoAction] = next.infoAction.name
        next.menuDoubleAction?.let { p[P.menuDoubleAction] = it.name } ?: p.remove(P.menuDoubleAction)
        next.menuHoldAction?.let { p[P.menuHoldAction] = it.name } ?: p.remove(P.menuHoldAction)
        next.infoDoubleAction?.let { p[P.infoDoubleAction] = it.name } ?: p.remove(P.infoDoubleAction)
        next.infoHoldAction?.let { p[P.infoHoldAction] = it.name } ?: p.remove(P.infoHoldAction)
    }

    /** Reset playback and its moved preview/OSD controls in one edit. Keep
     * unrelated appearance options and all remote bindings intact. */
    internal suspend fun resetPlaybackSettings() {
        store.edit { p ->
            writePlayback(p, decode(p).resetPlaybackOnly().normalized())
            p.remove(resumeLiveKey)
            p.remove(previewKey)
            p.remove(previewAutomaticKey)
            p.remove(previewDelayKey)
            p.remove(clockKey)
            p.remove(technicalKey)
            p.remove(osdOrderKey)
            p.remove(osdHiddenKey)
        }
    }
    suspend fun setStartSection(value: StartSection) { store.edit { it[start] = value.name } }
}
