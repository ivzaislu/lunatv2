package app.lunatv.player.data

import android.content.Context
import android.app.ActivityManager
import android.os.Build
import android.os.Debug
import app.lunatv.player.data.artwork.LogoSource
import java.net.URLEncoder
import app.lunatv.player.ui.settings.label as remoteLabel
import app.lunatv.player.ui.sources.CheckPhase
import app.lunatv.player.ui.sources.CheckMode
import app.lunatv.player.ui.sources.CheckFailure
import app.lunatv.player.ui.settings.messageRes
import app.lunatv.core.*
import app.lunatv.player.AppGraph
import app.lunatv.player.R
import app.lunatv.player.playback.FfmpegAudioSupport
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import java.util.concurrent.atomic.AtomicLong

/** Browser paths carry only the safe digest, never the internal scope prefix or URL. */
internal fun lanGuideFeedId(url: String): String = epgFeedScope(url).removePrefix(EPG_FEED_SCOPE_PREFIX)
internal fun lanGuideFeedUrl(feeds: List<String>, id: String): String? =
    feeds.firstOrNull { lanGuideFeedId(it) == id }

/** Browser adapter over the TV repositories. Connection secrets are write-only in
 * HTML; partial edits merge with the current stored values under the repository lock. */
internal class LanSettingsBackend(private val context: Context, private val graph: AppGraph,
                                  private val scope: CoroutineScope, private val importer: M3uCatalogImporter) : LanSettingsPanel {
    private val settings get() = graph.settings
    private val operations get() = graph.sourceOperations
    private val changes = AtomicLong()
    init {
        scope.launch { settings.lanChangeSignal.collect { changes.incrementAndGet() } }
        scope.launch { graph.sources.sources.collect { changes.incrementAndGet() } }
        scope.launch { graph.sources.summarySources.collect { changes.incrementAndGet() } }
        scope.launch { graph.tmdb.preferences.collect { changes.incrementAndGet() } }
        scope.launch { graph.tmdb.sourcePolicies.collect { changes.incrementAndGet() } }
        scope.launch { operations.states.collect { changes.incrementAndGet() } }
        scope.launch { operations.busy.collect { changes.incrementAndGet() } }
        scope.launch { operations.updatingAll.collect { changes.incrementAndGet() } }
        scope.launch { operations.storageFailed.collect { changes.incrementAndGet() } }
        scope.launch { graph.epg.manualBusy.collect { changes.incrementAndGet() } }
        scope.launch { graph.epg.revision.collect { changes.incrementAndGet() } }
    }
    override fun revision(section: String): String? = if (validRoute(section) && rootSection(section) in
        setOf("playlists", "playback", "guide", "appearance", "tmdb", "remote")) changes.get().toString() else null
    override fun autoRefresh(section: String): Boolean = section.startsWith("playback") || section == "appearance" ||
        section.startsWith("remote") || section.startsWith("source/") || section in setOf("playlists", "guide", "guide/bindings", "guide/feeds")
    private val supportedKinds = SourceKind.entries.toList()
    private val vodKinds = setOf(SourceKind.XTREAM, SourceKind.STALKER, SourceKind.VPORTAL)
    private fun supportsLive(source: Source) = source.loadLive && source.kind != SourceKind.VPORTAL
    private fun supportsVod(source: Source) = source.kind in vodKinds && (source.loadMovies || source.loadSeries)

    /** Read only saved category counts. Category memberships may overlap and
     * are not unique movie/series totals. No provider requests from rendering. */
    private fun vportalCounts(source: Source, pair: Pair<VodCategorySummary?, VodCategorySummary?>?): List<String> = buildList {
        val movies = pair?.first?.endpointCounts?.get("vod")
        val series = pair?.second?.endpointCounts?.get("series")
        val memberships = (if (source.loadMovies) pair?.first else pair?.second)
            ?.endpointCounts?.get("vportal_memberships")
        if (source.loadMovies && movies != null) add(context.getString(R.string.playlist_movies, movies.toString()))
        if (source.loadSeries && series != null) add(context.getString(R.string.playlist_series, series.toString()))
        if (memberships != null || isEmpty())
            add(context.getString(R.string.vportal_memberships, memberships?.toString() ?: "—"))
    }
    // EPG already has its own cache import mutex. Playlist operations are app-owned.
    @Volatile private var guideJob: Job? = null
    @Volatile private var guideStatus: String? = null
    @Volatile private var guideTarget: String? = null
    private fun guideBusy() = guideJob?.isActive == true || graph.epg.manualBusy.value
    private fun refreshGuide(section: String = "guide", url: String? = null) {
        require(!guideBusy())
        guideTarget = section
        guideStatus = "RUNNING · " + label(R.string.ui_loading)
        guideJob = scope.launch {
            try {
                val result = when {
                    url != null -> graph.epg.refreshFeed(url)
                    section == "guide/feeds" -> graph.epg.refreshSavedFeeds()
                    else -> graph.epg.refreshAll()
                }
                guideStatus = label(result.messageRes())
            }
            catch (e: CancellationException) { guideStatus = label(R.string.epg_stage_cancel); throw e }
            catch (_: Exception) { guideStatus = label(R.string.ui_load_failed) }
            finally { changes.incrementAndGet() }
        }
    }
    private fun feedUpdateLabel(time: Long?): String =
        time?.let { context.getString(R.string.guide_last_update, app.lunatv.player.ui.settings.guideDate(it)) }
            ?: label(R.string.guide_no_information)
    private suspend fun startSource(source: Source) = withContext(Dispatchers.Main.immediate) {
        require(operations.start(source, if (supportsLive(source)) CheckMode.IMPORT else CheckMode.CHECK))
    }
    private fun label(id: Int) = context.getString(id)
    override val sections: Map<String, String> get() = linkedMapOf(
        "playlists" to label(R.string.playlists), "lan" to label(R.string.lan_import_title), "playback" to label(R.string.playback_settings),
        "guide" to label(R.string.settings_guide), "appearance" to label(R.string.settings_appearance),
        "tmdb" to label(R.string.settings_tmdb), "remote" to label(R.string.settings_remote),
        "diagnostics" to label(R.string.settings_diagnostics), "about" to label(R.string.settings_about))
    override fun chrome(): LanPanelChrome = LanPanelChrome(
        title = label(R.string.nav_settings),
        language = context.resources.configuration.locales[0].language,
        back = label(R.string.lan_web_back), refresh = label(R.string.catalog_reload),
        disconnect = label(R.string.lan_web_disconnect), connected = label(R.string.lan_web_connected),
        warning = label(R.string.lan_web_credentials_tv), login = label(R.string.lan_web_connect),
        pin = label(R.string.lan_web_pin), session = label(R.string.lan_web_session),
        changed = label(R.string.lan_web_changed), expired = label(R.string.lan_web_expired),
        unavailable = label(R.string.lan_web_unavailable))
    override fun rootSection(section: String): String = when (section.substringBefore('/')) {
        "source", "policy", "connection", "add", "groups", "group-types", "groupblock", "sourceguide", "advanced", "channels" -> "playlists"
        "feed", "bindings", "mapping" -> "guide"
        "logos" -> "diagnostics"
        else -> section.substringBefore('/')
    }
    override fun parentSection(section: String): String? {
        val p = parts(section)
        return when(p[0]) {
            "add" -> if (p.size == 1) "playlists" else "add"
            "source" -> "playlists"
            "connection", "sourceguide", "advanced", "group-types", "channels" -> "source/${p[1]}"
            "policy" -> "advanced/${p[1]}"
            "groups" -> "group-types/${p[1]}"
            "groupblock" -> "groups/${p[1]}/${p[2]}/0"
            "feed" -> "guide/feeds"
            "bindings" -> "guide/bindings"
            "mapping" -> "bindings/${p[1]}"
            "logos" -> "diagnostics/logos"
            "diagnostics" -> if (p.size > 1) "diagnostics" else null
            "remote" -> if (p.size == 3) "remote/${p[1]}" else if (p.size == 2) "remote" else null
            "playback" -> if (section == "playback/osd/actions") "playback/osd" else if (p.size > 1) "playback" else null
            "guide" -> if (p.size > 1) "guide" else null
            else -> null
        }
    }
    private fun esc(s: String) = LanSettingsPanel.escape(s)
    private fun encode(s: String) = URLEncoder.encode(s, "UTF-8")
    private val audioDecoders get() = if (FfmpegAudioSupport.available()) AudioDecoder.entries
        else listOf(AudioDecoder.AUTO, AudioDecoder.SYSTEM)

    private inner class Page(val section: String, val csrf: String) {
        private val body = StringBuilder()
        fun heading(s: String) { body.append("<h2>${esc(s)}</h2>") }
        fun group(s: String) { body.append("<h3>${esc(s)}</h3>") }
        fun metric(title: String, value: String) { body.append("<div class='metric'><span>${esc(title)}</span><span>${esc(value)}</span></div>") }
        fun info(s: String) { body.append("<p class='hint'>${esc(s)}</p>") }
        fun link(path: String, text: String, value: String? = null) {
            require(LanSettingsPanel.validSection(path))
            body.append("<a class='link-row' href='/panel/$path'><span>${esc(text)}</span>")
            value?.let { body.append("<span class='value'>${esc(it)}</span>") }
            body.append("<span class='chevron' aria-hidden='true'>›</span></a>")
        }
        fun field(title: String, key: String, current: String, options: List<Pair<String, String>>, auto: Boolean = true) {
            body.append("<form class='setting'${if (auto) " data-auto" else ""} method='post' action='/panel/$section'>")
            hidden("form_token", csrf)
            hidden("field", key)
            body.append("<label><span>${esc(title)}</span><select name='value'>")
            options.forEach { (value, name) ->
                body.append("<option value='${esc(value)}'${if (current == value) " selected" else ""}>${esc(name)}</option>")
            }
            body.append("</select></label><button class='apply'>${esc(label(R.string.ui_apply))}</button></form>")
        }
        fun flag(title: String, key: String, current: Boolean, returnQuery: Map<String, String> = emptyMap()) {
            body.append("<form class='toggle-form' method='post' action='/panel/$section'>")
            hidden("form_token", csrf)
            hidden("field", key)
            hidden("value", (!current).toString())
            returnQuery.forEach { (name, value) -> hidden(name, value) }
            body.append("<button class='toggle' aria-pressed='$current'><span>${esc(title)}</span><span class='switch' aria-hidden='true'></span></button></form>")
        }
        fun numbers(title: String, key: String, current: Int, options: List<Int>) =
            field(title, key, current.toString(), options.map { it.toString() to it.toString() })
        fun <E : Enum<E>> enums(title: String, key: String, current: E, options: List<E>) =
            field(title, key, current.name, options.map { it.name to enumLabel(it) })
        fun textField(title: String, key: String, current: String) {
            body.append("<form class='setting' method='post' action='/panel/$section'>")
            body.append("""<input type="hidden" name="form_token" value="$csrf"><input type="hidden" name="field" value="${esc(key)}">
<label><span>${esc(title)}</span><input name="value" maxlength="120" required value="${esc(current)}"></label><button class="apply">${esc(label(R.string.ui_apply))}</button></form>""")
        }
        fun beginForm() {
            body.append("<form class='editor' method='post' action='/panel/$section' autocomplete='off'><input type='hidden' name='form_token' value='$csrf'>")
        }
        fun input(title: String, key: String, current: String = "", password: Boolean = false,
                  required: Boolean = false, max: Int = 8192) {
            body.append("<label>${esc(title)}<input name='${esc(key)}' type='${if (password) "password" else "text"}' maxlength='$max' autocomplete='off' spellcheck='false'${if (required) " required" else ""} value='${esc(current)}'></label>")
        }
        fun check(title: String, key: String, checked: Boolean = false, required: Boolean = false) {
            body.append("<label><input type='checkbox' name='${esc(key)}' value='1'${if (checked) " checked" else ""}${if (required) " required" else ""}> ${esc(title)}</label>")
        }
        fun select(title: String, key: String, current: String, options: List<String>) {
            body.append("<label>${esc(title)}<select name='${esc(key)}'>")
            options.forEach { v -> body.append("<option value='${esc(v)}'${if (v == current) " selected" else ""}>${esc(v)}</option>") }
            body.append("</select></label>")
        }
        fun endForm(title: String = label(R.string.save_source)) {
            body.append("<button>${esc(title)}</button></form>")
        }
        fun acknowledge() {
            check(label(R.string.lan_web_credentials_tv), "ack", required = true)
        }
        fun confirm(title: String, key: String) {
            body.append("<details class='confirm'><summary>${esc(title)}</summary><form method='post' action='/panel/$section'>")
            hidden("form_token", csrf)
            hidden("field", key)
            hidden("value", "confirm")
            body.append("<button>${esc(title)}</button></form></details>")
        }
        fun action(title: String, key: String) {
            body.append("<form class='toggle-form' method='post' action='/panel/$section'>")
            hidden("form_token", csrf); hidden("field", key); hidden("value", "confirm")
            body.append("<button class='toggle'>${esc(title)}</button></form>")
        }
        fun connectionForm(kind: SourceKind, source: Source?, previous: Connection?) {
            heading(source?.name ?: label(R.string.add_source))
            info(kind.name)
            if (source != null) info(label(R.string.lan_web_keep_values))
            beginForm()
            input(label(R.string.source_name), "name", source?.name.orEmpty(), max = 120)
            val keys = LanSourceInput.fields(kind)
            val titles = linkedMapOf(
                "endpoint" to label(R.string.source_address),
                "fullLink" to if (kind == SourceKind.VPORTAL) label(R.string.vportal_cabinet_link) else "Xtream URL",
                "portalKey" to label(R.string.portal_key),
                "username" to label(R.string.source_username), "password" to label(R.string.source_password),
                "mac" to "MAC", "serial" to "Serial", "deviceId" to "Device ID 1",
                "deviceId2" to "Device ID 2", "signature" to "Signature", "userAgent" to "User-Agent",
                "epgUrl" to label(R.string.guide_feed_url))
            val primary = when(kind) {
                SourceKind.M3U -> setOf("endpoint")
                SourceKind.XTREAM -> setOf("endpoint", "fullLink", "username", "password")
                SourceKind.STALKER -> setOf("endpoint", "mac")
                SourceKind.VPORTAL -> setOf("endpoint", "portalKey", "fullLink")
            }
            fun renderFields(fields: Set<String>) = titles.forEach { (key, title) ->
                if (key in keys && key in fields) {
                    input(title, key, password = key in setOf("password", "signature", "portalKey", "fullLink"))
                    if (source != null && LanSourceInput.canClear(kind, key))
                        check(label(R.string.lan_web_clear_field) + ": " + title, "clear_$key")
                }
            }
            renderFields(primary)
            if (kind != SourceKind.VPORTAL) {
                body.append("<details><summary>${esc(label(R.string.settings_group_advanced))}</summary>")
                renderFields(keys - primary)
                if (kind == SourceKind.XTREAM) select(label(R.string.playlist_stream_format), "format",
                    previous?.liveFormat ?: "AUTO", listOf("AUTO", "TS", "HLS"))
                input(label(R.string.epg_shift), "shift", (previous?.epgShiftMinutes ?: 0).toString(), max = 5)
                body.append("</details>")
            }
            if (kind == SourceKind.M3U) hidden("live", "1") else {
                if (kind != SourceKind.VPORTAL) check(label(R.string.nav_tv), "live", source?.loadLive ?: true)
                check(label(R.string.nav_movies), "movies", source?.loadMovies ?: true)
                check(label(R.string.nav_series), "series", source?.loadSeries ?: true)
            }
            acknowledge()
            endForm()
        }
        fun progress() {
            val value = status(section) ?: return
            body.append("<p role='status'${if (value.startsWith("RUNNING")) " data-status='/status/$section'" else ""}>${esc(value.removePrefix("RUNNING · "))}</p>")
        }
        fun queryLink(path: String, query: Map<String, String>, title: String) {
            require(LanSettingsPanel.validSection(path))
            val params = query.entries.joinToString("&") { encode(it.key) + "=" + encode(it.value) }
            body.append("<a class='link-row' href='/panel/$path?${esc(params)}'><span>${esc(title)}</span><span class='chevron'>›</span></a>")
        }
        fun searchForm(q: String, filter: EpgIssueFilter? = null) {
            body.append("<form class='editor' method='get' action='/panel/$section'>")
            input(label(R.string.ui_search), "q", q, max = 120)
            if (filter != null) {
                body.append("<label>${esc(label(R.string.epg_binding_filter))}<select name='filter'>")
                EpgIssueFilter.entries.forEach { f ->
                    body.append("<option value='${f.name}'${if (f == filter) " selected" else ""}>${esc(issueLabel(f))}</option>")
                }
                body.append("</select></label>")
            }
            endForm(label(R.string.ui_search))
        }
        fun mappingForm(row: PlaylistListing, current: String?, q: String, choices: List<EpgChannelChoice>) {
            beginForm()
            hidden("generation", row.ref.generation)
            hidden("q", q)
            body.append("<label>${esc(label(R.string.guide_mapping_title))}<select name='value' required>")
            body.append("<option value='' disabled selected>—</option>")
            body.append("<option value='auto'>${esc(label(R.string.guide_mapping_auto))}</option>")
            choices.forEach { choice ->
                body.append("<option value='id:${esc(choice.channelId)}'>${esc(choice.label.take(160))} · ${esc(choice.channelId.take(160))}${if (choice.channelId == current) " · ${esc(label(R.string.epg_binding_manual))}" else ""}</option>")
            }
            body.append("</select></label>")
            endForm()
        }
        fun hidden(key: String, value: String) {
            body.append("<input type='hidden' name='${esc(key)}' value='${esc(value)}'>")
        }
        override fun toString() = body.toString()
    }

    private fun osdLabel(id: String): String = when (id) {
        "backward" -> "−10 s"
        "forward" -> "+10 s"
        else -> label(when (id) {
            "transport" -> R.string.remote_play_pause
            "channels" -> R.string.osd_channels
            "guide" -> R.string.guide_title
            "last" -> R.string.osd_last_channel
            "audio" -> R.string.osd_audio
            "subtitles" -> R.string.osd_subtitles
            "picture" -> R.string.picture_mode
            "quality" -> R.string.osd_quality
            "speed" -> R.string.vod_speed
            "stats" -> R.string.osd_stats
            "favorite" -> R.string.ui_add_favorite
            "reconnect" -> R.string.osd_reconnect
            "settings" -> R.string.nav_settings
            else -> R.string.test_stop
        })
    }
    private fun tmdbFieldLabel(field: TmdbField): String = label(when(field) {
        TmdbField.TITLE -> R.string.tmdb_field_title
        TmdbField.POSTER -> R.string.tmdb_field_poster
        TmdbField.BACKDROP -> R.string.tmdb_field_backdrop
        TmdbField.OVERVIEW -> R.string.tmdb_field_overview
        TmdbField.RATING -> R.string.tmdb_field_rating
        TmdbField.YEAR -> R.string.ui_year
        TmdbField.GENRES -> R.string.tmdb_field_genres
        TmdbField.RUNTIME -> R.string.tmdb_field_runtime
        TmdbField.CAST -> R.string.ui_cast
        TmdbField.DIRECTORS -> R.string.tmdb_field_directors
        TmdbField.TRAILER -> R.string.vod_trailer
        TmdbField.EPISODE_STILL -> R.string.tmdb_field_episode_still
    })
    private fun enumLabel(value: Enum<*>): String = when (value) {
        BufferProfile.FAST -> label(R.string.buffer_fast)
        BufferProfile.BALANCED -> label(R.string.buffer_balanced)
        BufferProfile.STABLE -> label(R.string.buffer_stable)
        PictureMode.FIT -> label(R.string.picture_fit)
        PictureMode.FILL -> label(R.string.picture_fill)
        PictureMode.ZOOM -> label(R.string.picture_zoom)
        VideoQuality.AUTO -> label(R.string.play_auto)
        is VideoQuality -> "${value.maxHeight}p"
        TmdbFieldMode.PROVIDER -> label(R.string.tmdb_mode_provider)
        TmdbFieldMode.MISSING -> label(R.string.tmdb_mode_missing)
        TmdbFieldMode.PREFER -> label(R.string.tmdb_mode_prefer)
        TmdbLanguage.SYSTEM -> label(R.string.tmdb_language_system)
        TmdbLanguage.RU -> label(R.string.tmdb_language_ru)
        TmdbLanguage.DE -> label(R.string.tmdb_language_de)
        TmdbLanguage.EN -> label(R.string.tmdb_language_en)
        ChannelLogoSource.PLAYLIST_FIRST -> label(R.string.logo_playlist_first)
        ChannelLogoSource.EPG_FIRST -> label(R.string.logo_epg_first)
        ChannelLogoSource.PLAYLIST_ONLY -> label(R.string.logo_playlist_only)
        ChannelLogoSource.EPG_ONLY -> label(R.string.logo_epg_only)
        is RemoteBindingAction -> label(value.remoteLabel())
        is RemoteButton -> label(value.remoteLabel())
        VideoDecoder.AUTO, AudioDecoder.AUTO, AudioOutput.AUTO, AudioLanguage.AUTO, SubtitleLanguage.AUTO, PreviewMode.AUTOMATIC -> label(R.string.play_auto)
        VideoDecoder.HARDWARE -> label(R.string.decoder_hardware)
        VideoDecoder.SOFTWARE -> label(R.string.decoder_video_software)
        AudioDecoder.SYSTEM -> label(R.string.decoder_system)
        AudioDecoder.SOFTWARE -> label(R.string.decoder_audio_software)
        AudioOutput.PCM -> label(R.string.audio_output_pcm)
        AudioOutput.STEREO -> label(R.string.audio_output_stereo)
        AudioLanguage.RUSSIAN, SubtitleLanguage.RUSSIAN -> label(R.string.lang_ru)
        AudioLanguage.GERMAN, SubtitleLanguage.GERMAN -> label(R.string.lang_de)
        AudioLanguage.ENGLISH, SubtitleLanguage.ENGLISH -> label(R.string.lang_en)
        SubtitleLanguage.OFF, PreviewMode.OFF -> label(R.string.play_off)
        PreviewMode.MANUAL -> label(R.string.preview_manual)
        is SubtitleTextSize -> value.percent.toString() + "%"
        else -> value.name.replace('_', ' ')
    }

    private fun boolean(v: String): Boolean = when (v) { "true" -> true; "false" -> false; else -> errorValue() }
    private fun errorValue(): Nothing = throw IllegalArgumentException("Invalid setting")
    private fun number(v: String, options: List<Int>): Int = v.toIntOrNull()?.takeIf { it in options } ?: errorValue()
    private fun <E : Enum<E>> choice(v: String, options: List<E>): E = options.firstOrNull { it.name == v } ?: errorValue()
    private suspend fun source(id: String): Source = graph.sources.sources.first().firstOrNull { it.id == id } ?: errorValue()
    private fun kinds(s: Source): List<MediaKind> = buildList {
        if (supportsLive(s)) add(MediaKind.LIVE)
        if (s.kind in vodKinds) {
            if (s.loadMovies) add(MediaKind.MOVIE)
            if (s.loadSeries) add(MediaKind.SERIES)
        }
    }
    private fun kindLabel(kind: MediaKind) = label(when (kind) {
        MediaKind.LIVE -> R.string.nav_tv; MediaKind.MOVIE -> R.string.nav_movies; else -> R.string.nav_series
    })
    private data class Group(val id: String, val name: String)
    private suspend fun groups(s: Source, kind: MediaKind): List<Group> {
        require(kind in kinds(s))
        if (kind == MediaKind.LIVE) return graph.sources.liveGroups(s.id).first().map { Group(it.id, it.name) }
        val revisions = graph.sources.summarySources.first().filter { it.id == s.id }
        val pair = graph.vodCategories.peek(revisions)[s.id]
        return (if (kind == MediaKind.MOVIE) pair?.first else pair?.second)?.categories.orEmpty()
            .map { Group(vodGroupId(s.id, kind, it.id), it.title) }
    }
    private suspend fun policy(id: String, kind: MediaKind) = if (kind == MediaKind.LIVE)
        settings.playlistGroups.first()[id] ?: PlaylistGroupPolicy()
        else settings.vodGroupPolicies.first()[kind to id] ?: PlaylistGroupPolicy()
    private suspend fun editGroups(id: String, kind: MediaKind, change: (PlaylistGroupPolicy) -> PlaylistGroupPolicy) {
        if (kind == MediaKind.LIVE) settings.updatePlaylistGroups(id, change)
        else settings.updateVodGroups(id, kind, change)
    }
    override fun status(section: String): String? {
        if (section == "tmdb") {
            val status = graph.tmdb.connectionStatus.value
            return if (status == TmdbStatus.CHECKING) "RUNNING · TMDB" else "TMDB · ${status.name}"
        }
        if (section == "guide/feeds" || section.startsWith("feed/")) {
            if (guideBusy()) return "RUNNING · " + label(R.string.ui_loading)
            return guideStatus.takeIf { guideTarget == section || (section == "guide/feeds" && guideTarget?.startsWith("feed/") == true) }
        }
        if (section == "guide") {
            val p = graph.epg.progress.value
            if (p != null && p.stage in setOf(EpgImportStage.CONNECTING, EpgImportStage.DOWNLOADING,
                    EpgImportStage.PARSING, EpgImportStage.PUBLISHING)) {
                val title = label(when (p.stage) {
                    EpgImportStage.CONNECTING -> R.string.epg_stage_connect
                    EpgImportStage.DOWNLOADING -> R.string.epg_stage_download
                    EpgImportStage.PARSING -> R.string.epg_stage_parse
                    else -> R.string.epg_stage_publish
                })
                return "RUNNING · $title · ${p.feed}/${p.feeds} · ${p.entries}"
            }
            if (graph.epg.manualBusy.value) return "RUNNING · " + label(R.string.ui_loading)
            if (guideJob?.isActive == true) return "RUNNING · " + label(R.string.ui_loading)
            return guideStatus.takeIf { guideTarget == "guide" }
                ?: graph.epg.manualResult.value?.let { label(it.messageRes()) }
        }
        val id = section.takeIf { it.startsWith("source/") }?.substringAfter('/')
        if (section != "playlists" && id == null) return null
        val last = operations.lastSource.value
        if (operations.busy.value && !operations.mutating.value && (id == null || id == last)) {
            val p = importer.progress.value?.takeIf { it.sourceId == last && it.stage !in setOf(ImportStage.DONE, ImportStage.FAILED) }
            val title = label(when {
                operations.updatingAll.value -> R.string.playlist_update_all
                last?.let { operations.states.value[it]?.mode } == CheckMode.CHECK -> R.string.source_check_running
                else -> R.string.source_import_running
            })
            return "RUNNING · $title" + (p?.let { " · ${it.entries}" } ?: "")
        }
        if (id == null && operations.storageFailed.value) return label(R.string.source_storage_error)
        val key = id ?: last ?: return null
        val state = operations.states.value[key] ?: return if (key == last) label(R.string.epg_stage_cancel) else null
        val title = when (state.phase) {
            CheckPhase.CHECKING -> return "RUNNING · " + label(if (state.mode == CheckMode.IMPORT) R.string.source_import_running else R.string.source_check_running)
            CheckPhase.PARTIAL -> R.string.playlist_partial_saved
            CheckPhase.VERIFIED -> if (state.mode == CheckMode.IMPORT) R.string.source_import_done else R.string.source_check_verified
            CheckPhase.ERROR -> when (state.failure) {
                CheckFailure.STORAGE -> R.string.source_storage_error
                CheckFailure.ACCESS -> R.string.source_check_access_error
                CheckFailure.NETWORK -> R.string.source_check_network_error
                CheckFailure.LIMIT -> R.string.source_check_limit_error
                else -> if (state.mode == CheckMode.IMPORT) R.string.source_import_error else R.string.source_check_error
            }
        }
        return label(title) + (state.counts?.let { " · ${it.entries}" } ?: "") +
            (if (state.detail == "VPORTAL_SUMMARY_INCOMPLETE") " · " + label(R.string.vportal_summary_incomplete) else "")
    }
    private fun issueLabel(filter: EpgIssueFilter) = label(when (filter) {
        EpgIssueFilter.ALL_CHANNELS -> R.string.epg_binding_channels
        EpgIssueFilter.ALL -> R.string.epg_binding_all
        EpgIssueFilter.MISSING -> R.string.epg_binding_missing
        EpgIssueFilter.AMBIGUOUS -> R.string.epg_binding_ambiguous
        EpgIssueFilter.INVALID_MANUAL -> R.string.epg_binding_invalid
        EpgIssueFilter.NO_PROGRAMME -> R.string.epg_binding_no_programme
        EpgIssueFilter.MANUAL -> R.string.epg_binding_manual
    })
    private suspend fun bindingSources(): List<CatalogSource> {
        val active = settings.activeGuideFeeds.first().map(::epgFeedScope).toSet()
        if (active.isEmpty()) return emptyList()
        val selections = settings.playlistGuideSelections.first()
        return graph.epg.sources.first().filter { source ->
            selections[source.sourceId]?.any { it in active } != false
        }
    }
    private suspend fun bindingSource(id: String): CatalogSource =
        bindingSources().firstOrNull { it.sourceId == id } ?: errorValue()
    private fun parts(section: String) = section.split('/')
    private fun validRoute(section: String): Boolean {
        val p = parts(section)
        return section in sections || section in setOf("add", "playback/preview", "playback/audio", "playback/subtitles",
            "playback/osd", "playback/osd/actions", "guide/feeds", "guide/bindings", "remote/live", "remote/buttons",
            "diagnostics/device", "diagnostics/memory", "diagnostics/playback", "diagnostics/playlists", "diagnostics/guide", "diagnostics/logos", "diagnostics/tmdb") ||
            p.size == 3 && p[0] == "remote" && p[1] in setOf("live", "buttons") &&
                RemoteButton.entries.any { it.name == p[2] && it.liveOnly == (p[1] == "live") } ||
            p.size == 2 && p[0] == "feed" && p[1].matches(Regex("[a-f0-9]{64}")) ||
            p.size == 2 && p[0] in setOf("source", "policy", "connection", "add", "bindings", "logos", "sourceguide", "advanced", "group-types", "channels") ||
            p.size == 3 && p[0] == "mapping" && p[2].matches(Regex("[a-f0-9]{64}")) ||
            p.size == 4 && p[0] == "groups" && p[3].toIntOrNull()?.let { it in 0..1000 } == true ||
            p.size == 5 && p[0] == "groupblock" && (p[3] == "OTHER" || GroupPrefix.valid(p[3])) &&
                p[4].toIntOrNull()?.let { it in 0..1000 } == true
    }

    override fun render(section: String, csrf: String): String = renderQuery(section, csrf, emptyMap())
    override fun renderQuery(section: String, csrf: String, query: Map<String, String>): String = runBlocking(scope.coroutineContext) {
        withTimeout(7000L) {
            require(validRoute(section))
            require(query.isEmpty() || section.startsWith("bindings/") || section.startsWith("mapping/") || section.startsWith("channels/"))
            Page(section, csrf).apply {
                when (section) {
                    "playlists" -> {
                        heading(label(R.string.playlists))
                        if (!operations.busy.value) {
                            link("add", label(R.string.add_source))
                            action(label(R.string.playlist_update_all), "updateAll")
                        } else if (!operations.mutating.value) action(label(R.string.cancel), "cancel")
                        progress()
                        val sort = settings.playlistSort.first()
                        field(label(R.string.playlist_sort), "sort", sort.name, listOf(
                            "NAME" to label(R.string.playlist_sort_name), "NAME_DESC" to label(R.string.playlist_sort_desc), "TYPE" to label(R.string.playlist_sort_type)))
                        val sources = graph.sources.sources.first().let { rows ->
                            when(sort) {
                                PlaylistSort.NAME -> rows.sortedBy { it.name.lowercase(java.util.Locale.ROOT) }
                                PlaylistSort.NAME_DESC -> rows.sortedByDescending { it.name.lowercase(java.util.Locale.ROOT) }
                                PlaylistSort.TYPE -> rows.sortedWith(compareBy<Source> { it.kind.name }.thenBy { it.name.lowercase(java.util.Locale.ROOT) })
                            }
                        }
                        val portals = sources.take(200).filter { it.kind == SourceKind.VPORTAL }.map { it.id }.toSet()
                        val vod = if (portals.isEmpty()) emptyMap() else
                            graph.vodCategories.peek(graph.sources.summarySources.first().filter { it.id in portals })
                        sources.take(200).forEach { s ->
                            val detail = listOf(s.kind.name, label(if (s.enabled) R.string.source_enabled else R.string.source_disabled)) +
                                if (s.kind == SourceKind.VPORTAL) vportalCounts(s, vod[s.id]) else emptyList()
                            link("source/${s.id}", s.name, detail.joinToString(" · "))
                        }
                        if (sources.isEmpty()) info(label(R.string.diag_no_playlists))
                        if (sources.size > 200) info("Only the first 200 playlists are shown.")
                    }
                    "add" -> {
                        heading(label(R.string.add_source))
                        supportedKinds.forEach { kind ->
                            val title = label(when(kind) {
                                SourceKind.M3U -> R.string.source_m3u
                                SourceKind.XTREAM -> R.string.source_xtream
                                SourceKind.STALKER -> R.string.source_stalker
                                SourceKind.VPORTAL -> R.string.source_vportal
                            })
                            link("add/${kind.name}", title)
                        }
                    }
                    "lan" -> {
                        heading(label(R.string.lan_import_title))
                        info(label(R.string.lan_web_connected))
                        info(label(R.string.lan_server_open))
                        info(label(R.string.lan_web_credentials_tv))
                        info(label(R.string.lan_web_session))
                    }
                    "playback" -> {
                        heading(label(R.string.playback_settings))
                        val p = settings.playback.first()
                        val a = settings.appearance.first()
                        enums(label(R.string.buffer_profile), "buffer", p.buffer, BufferProfile.entries)
                        enums(label(R.string.picture_mode), "picture", p.picture, PictureMode.entries)
                        enums(label(R.string.video_quality), "quality", p.quality, VideoQuality.entries)
                        enums(label(R.string.video_decoder), "videoDecoder", p.videoDecoder, VideoDecoder.entries)
                        enums(label(R.string.audio_decoder), "audioDecoder", p.audioDecoder, audioDecoders)
                        flag(label(R.string.decoder_fallback), "decoderFallback", p.decoderFallback)
                        flag(label(R.string.auto_frame_rate), "autoFrameRate", p.autoFrameRate)
                        link("playback/preview", label(R.string.settings_preview_enabled), enumLabel(a.previewMode))
                        link("playback/audio", label(R.string.osd_audio))
                        link("playback/subtitles", label(R.string.osd_subtitles))
                        link("playback/osd", label(R.string.settings_group_osd))
                        confirm(label(R.string.reset_playback), "reset")
                    }
                    "playback/preview" -> {
                        heading(label(R.string.settings_preview_enabled))
                        val a = settings.appearance.first()
                        enums(label(R.string.settings_preview_enabled), "previewMode", a.previewMode, PreviewMode.entries)
                        if (a.previewMode == PreviewMode.AUTOMATIC)
                            numbers(label(R.string.preview_delay), "previewDelay", a.previewDelayMs, listOf(1000, 1500, 2000))
                    }
                    "playback/audio" -> {
                        heading(label(R.string.osd_audio))
                        val p = settings.playback.first()
                        enums(label(R.string.audio_output), "audioOutput", p.audioOutput, AudioOutput.entries)
                        enums(label(R.string.audio_language), "audioLanguage", p.audioLanguage, AudioLanguage.entries)
                    }
                    "playback/subtitles" -> {
                        heading(label(R.string.osd_subtitles))
                        val p = settings.playback.first()
                        enums(label(R.string.subtitle_language), "subtitleLanguage", p.subtitleLanguage, SubtitleLanguage.entries)
                        enums(label(R.string.subtitle_text_size), "subtitleTextSize", p.subtitleTextSize, SubtitleTextSize.entries)
                    }
                    "playback/osd" -> {
                        heading(label(R.string.settings_group_osd))
                        val p = settings.playback.first()
                        val a = settings.appearance.first()
                        numbers(label(R.string.osd_timeout), "osdSeconds", p.osdSeconds, listOf(2, 3, 5, 7, 10, 15, 20))
                        numbers(label(R.string.osd_opacity), "osdOpacity", p.osdOpacity, listOf(50, 60, 70, 80, 90, 100))
                        flag(label(R.string.osd_on_start), "osdOnStart", p.osdOnStart)
                        flag(label(R.string.settings_osd_clock), "osdClock", a.showOsdClock)
                        flag(label(R.string.settings_osd_technical), "osdTechnical", a.showOsdTechnical)
                        link("playback/osd/actions", label(R.string.settings_osd_actions))
                    }
                    "playback/osd/actions" -> {
                        heading(label(R.string.settings_osd_actions))
                        val a = settings.appearance.first()
                        a.osdLayout.order.forEach { id ->
                            if (id !in OsdLayout.REQUIRED) flag(osdLabel(id), "osd:$id", id !in a.osdLayout.hidden)
                            else metric(osdLabel(id), label(R.string.settings_osd_required))
                            field(osdLabel(id), "move:$id", "0", listOf("0" to "—", "-1" to label(R.string.settings_move_up), "1" to label(R.string.settings_move_down)))
                        }
                        confirm(label(R.string.settings_osd_reset), "resetOsd")
                    }
                    "appearance" -> {
                        heading(label(R.string.settings_appearance))
                        val a = settings.appearance.first()
                        val g = settings.guide.first()
                        group(label(R.string.settings_group_vod))
                numbers(label(R.string.ui_poster_columns), "posterColumns", a.posterColumns, (5..8).toList())
                flag(label(R.string.settings_show_year), "showYear", a.showYear)
                flag(label(R.string.settings_show_rating), "showRating", a.showRating)
                        group(label(R.string.nav_tv))
                flag(label(R.string.settings_show_logos), "showLogos", a.showChannelLogos)
                if (a.showChannelLogos) enums(label(R.string.settings_logo_source), "logoSource", a.channelLogoSource, ChannelLogoSource.entries)
                flag(label(R.string.settings_show_numbers), "showNumbers", a.showChannelNumbers)
                flag(label(R.string.guide_show_now_next), "showNowNext", g.showNowNext)
                flag(label(R.string.guide_show_progress), "showProgress", g.showProgress)
                    }
                    "guide" -> {
                        heading(label(R.string.settings_guide))
                        val g = settings.guide.first()
                        link("guide/feeds", label(R.string.guide_manage_sources), settings.guideFeeds.first().size.toString())
                        flag(label(R.string.guide_auto_refresh), "automaticRefresh", g.automaticRefresh)
                        if (g.automaticRefresh) numbers(label(R.string.guide_interval), "refreshHours", g.refreshHours, GuidePreferences.HOURS)
                        link("guide/bindings", label(R.string.epg_binding_manager))
                        graph.epg.lastUpdated()?.let { metric(label(R.string.guide_refresh), app.lunatv.player.ui.settings.guideDate(it)) }
                        if (!graph.epg.manualBusy.value && guideJob?.isActive != true) {
                            action(label(R.string.guide_refresh), "refresh")
                            confirm(label(R.string.guide_clear_cache), "clear")
                        }
                        progress()
                    }
                    "guide/bindings" -> {
                        heading(label(R.string.epg_binding_manager))
                        val eligible = bindingSources()
                        if (eligible.isEmpty()) info(label(R.string.guide_no_catalog))
                        eligible.forEach { link("bindings/${it.sourceId}", it.name) }
                    }
                    "guide/feeds" -> {
                        heading(label(R.string.guide_manage_sources))
                        val configuration = settings.guideFeedConfiguration.first()
                        val feeds = configuration.saved
                        val names = settings.guideFeedNames.first()
                        val updated = graph.epg.feedUpdates()
                        if (feeds.isEmpty()) info(label(R.string.guide_feed_auto))
                        feeds.forEachIndexed { index, url ->
                            val name = guideFeedDisplayName(url, names)
                            link("feed/${lanGuideFeedId(url)}",
                                context.getString(R.string.guide_feed_item, index + 1, name),
                                "${label(if (url in configuration.active) R.string.source_enabled else R.string.source_disabled)} · ${guideFeedHost(url)} · ${feedUpdateLabel(updated[url])}")
                        }
                        if (configuration.active.isNotEmpty() && !guideBusy())
                            action(label(R.string.guide_refresh_saved), "refreshSaved")
                        progress()
                        if (!guideBusy() && feeds.size < GuideFeeds.MAX_URLS) {
                            group(label(R.string.guide_feed_add))
                            beginForm()
                            input(label(R.string.source_name), "name", max = 120)
                            input(label(R.string.guide_feed_url), "url", required = true)
                            acknowledge()
                            endForm()
                        }
                    }
                    "tmdb" -> {
                        heading(label(R.string.settings_tmdb))
                        val p = graph.tmdb.preferences.first()
                        info(label(if (p.hasToken) R.string.tmdb_token_saved else R.string.tmdb_token_missing))
                        if (p.hasToken) flag(label(R.string.tmdb_enable), "enabled", p.enabled)
                        enums(label(R.string.tmdb_language), "language", p.language, TmdbLanguage.entries)
                        progress()
                        beginForm()
                        input(label(R.string.tmdb_token), "token", password = true, required = true)
                        acknowledge()
                        endForm(label(R.string.tmdb_save_token))
                        if (p.hasToken) confirm(label(R.string.tmdb_remove_token), "removeToken")
                    }
                    "remote" -> {
                        heading(label(R.string.settings_remote))
                        link("remote/live", label(R.string.remote_live_controls))
                        link("remote/buttons", label(R.string.remote_button_mapping))
                        confirm(label(R.string.remote_reset), "reset")
                    }
                    "remote/live", "remote/buttons" -> {
                        val live = section == "remote/live"
                        heading(label(if (live) R.string.remote_live_controls else R.string.remote_button_mapping))
                        val p = settings.playback.first()
                        RemoteButton.entries.filter { it.liveOnly == live }.forEach { button ->
                            link("$section/${button.name}", label(button.remoteLabel()), enumLabel(p.remoteActions(button).single))
                        }
                    }
                    "diagnostics" -> {
                        heading(label(R.string.settings_diagnostics))
                        listOf("device" to R.string.diag_device, "memory" to R.string.diag_memory,
                            "playback" to R.string.diag_playback, "playlists" to R.string.diag_playlists,
                            "guide" to R.string.epg_diagnostics, "logos" to R.string.diag_logos,
                            "tmdb" to R.string.tmdb_stats_title).forEach { (id, name) ->
                            link("diagnostics/$id", label(name))
                        }
                        flag(label(R.string.diagnostics_logging), "logging", settings.diagnosticsEnabled.first())
                    }
                    "diagnostics/device", "diagnostics/memory" -> {
                        val device = section.endsWith("/device")
                        heading(label(if (device) R.string.diag_device else R.string.diag_memory))
                        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                        val mem = ActivityManager.MemoryInfo().also { manager.getMemoryInfo(it) }
                        val runtime = Runtime.getRuntime()
                        if (device) {
                            metric(label(R.string.diag_model), "${Build.MANUFACTURER} ${Build.MODEL}")
                            metric("Android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                            metric("ABI", Build.SUPPORTED_ABIS.joinToString(" · "))
                            metric(label(R.string.diag_processors), runtime.availableProcessors().toString())
                            metric(label(R.string.diag_ram_total), "${mem.totalMem / 1048576} MiB")
                        } else {
                            val memory = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
                            metric(label(R.string.diag_pss), "${memory.totalPss / 1024} MiB")
                            metric(label(R.string.diag_heap), "${(runtime.totalMemory() - runtime.freeMemory()) / 1048576} / ${runtime.maxMemory() / 1048576} MiB")
                            metric(label(R.string.diag_ram_available), "${mem.availMem / 1048576} / ${mem.totalMem / 1048576} MiB")
                            val cache = graph.artwork.cacheUsage()
                            metric(label(R.string.diag_artwork_cache), "${cache.bytes / 1048576} / ${cache.maxBytes / 1048576} MiB")
                            metric(label(R.string.diag_memory_pressure), label(if (mem.lowMemory) R.string.diag_low else R.string.diag_normal))
                            metric(label(R.string.diag_artwork_disk), "${cache.diskBytes / 1048576} / ${cache.diskMaxBytes / 1048576} MiB")
                            metric(label(R.string.diag_artwork_disk_hits), cache.diskHits.toString())
                            metric(label(R.string.diag_artwork_network), cache.networkRequests.toString())
                            for ((title, work) in listOf(R.string.diag_artwork_live to cache.live, R.string.diag_artwork_vod to cache.vod)) {
                                group(label(title))
                                metric(label(R.string.diag_artwork_ram_returns), work.ramReturns.toString())
                                metric(label(R.string.diag_artwork_network), work.httpStarts.toString())
                                metric(label(R.string.diag_artwork_decodes), "${work.decodeSuccesses} / ${work.decodeAttempts}")
                                metric(label(R.string.diag_artwork_decode_ms), work.decodeMs.toString())
                            }
                            val index = graph.catalogReader.indexStats()
                            val guide = graph.epgCache.windowStats()
                            metric(label(R.string.diag_index_ram_hits), index.ramHits.toString())
                            metric(label(R.string.diag_index_disk_hits), index.diskHits.toString())
                            metric(label(R.string.diag_index_builds), index.builds.toString())
                            metric(label(R.string.diag_index_last_ms), index.lastMs.toString())
                            metric(label(R.string.diag_epg_window_hits), guide.hits.toString())
                            metric(label(R.string.diag_epg_window_ram), "${guide.bytes / 1024} KiB")
                            group(label(R.string.diag_epg_disk))
                            val disk = graph.epgCache.diskDiagnostics(context.getDatabasePath("luna-epg.db"))
                            if (disk == null) info(label(R.string.diag_epg_disk_unavailable))
                            else {
                                metric(label(R.string.diag_epg_db_file), "${disk.fileBytes / 1048576} MiB")
                                metric(label(R.string.diag_epg_wal), "${disk.walBytes / 1048576} MiB")
                                metric(label(R.string.diag_epg_pages), "${disk.pages} × ${disk.pageSize} B")
                                metric(label(R.string.diag_epg_free_pages), "${disk.freePages} · ${disk.freeBytes / 1048576} MiB (${disk.freePercent}%)")
                                metric(label(R.string.diag_epg_occupied_pages), "${disk.occupiedBytes / 1048576} MiB")
                                metric(label(R.string.diag_epg_entries), disk.knownEntries.toString() + if (disk.unknownCounts > 0) " + ?" else "")
                                metric(label(R.string.diag_epg_snapshots), "${disk.snapshots} / ${disk.unknownCounts}")
                                metric(label(R.string.diag_epg_retired), disk.retired.toString())
                                metric(label(R.string.diag_epg_auto_vacuum), disk.autoVacuum.toString())
                                metric(label(R.string.diag_epg_disk_available), "${disk.availableBytes / 1048576} MiB")
                            }
                        }
                    }
                    "diagnostics/playback" -> {
                        heading(label(R.string.diag_playback))
                        metric("Media3", androidx.media3.common.MediaLibraryInfo.VERSION)
                        metric("FFmpeg", FfmpegAudioSupport.version() ?: "—")
                        val p = settings.playback.first()
                        metric(label(R.string.video_decoder), enumLabel(p.videoDecoder))
                        metric(label(R.string.audio_decoder), enumLabel(p.audioDecoder))
                        info(label(R.string.diag_decoders_hint))
                        val codecs = android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).codecInfos.filterNot { it.isEncoder }
                        codecs.take(200).forEach { c ->
                            metric(c.name, c.supportedTypes.joinToString(" · "))
                        }
                    }
                    "diagnostics/playlists" -> {
                        heading(label(R.string.diag_playlists))
                        val summaries = importer.summaries.first().associateBy { it.sourceId }
                        val revisions = graph.sources.summarySources.first().take(200)
                        val vod = graph.vodCategories.peek(revisions)
                        graph.sources.sources.first().take(200).forEach { source ->
                            val summary = summaries[source.id]
                            group(source.name)
                            if (source.kind != SourceKind.VPORTAL)
                                metric(label(R.string.diag_catalog_status), if (summary == null) "—" else
                                    label(if (summary.partial) R.string.playlist_partial_saved else R.string.source_import_done))
                            if (summary != null) {
                                metric(label(R.string.diag_import_entries), summary.entries.toString())
                                metric(label(R.string.diag_skipped), summary.skipped.toString())
                                metric(label(R.string.diag_unsupported), summary.unsupported.toString())
                            }
                            val pair = vod[source.id]
                            if (source.kind == SourceKind.VPORTAL) vportalCounts(source, pair).forEach(::info)
                            if (source.kind != SourceKind.M3U && source.kind != SourceKind.VPORTAL && source.loadMovies) info(context.getString(
                                if (source.kind == SourceKind.STALKER) R.string.vod_summary_vod_rows else R.string.playlist_movies,
                                pair?.first?.endpointCounts?.get("vod")?.toString() ?: "—"))
                            if (source.kind != SourceKind.M3U && source.kind != SourceKind.VPORTAL && source.loadSeries) info(context.getString(
                                if (source.kind == SourceKind.STALKER) R.string.vod_summary_series_rows else R.string.playlist_series,
                                pair?.second?.endpointCounts?.get("series")?.toString() ?: "—"))
                            importer.progress.value?.takeIf { it.sourceId == source.id }?.let { progress ->
                                metric(label(R.string.diag_import_duration), context.getString(R.string.diag_seconds, progress.elapsedMs / 1000L))
                                progress.failedPage?.let { page -> info(context.getString(R.string.playlist_failed_page, page, progress.failure?.name.orEmpty())) }
                            }
                            operations.states.value[source.id]?.let { status("source/${source.id}")?.let(::info) }
                        }
                    }
                    "diagnostics/guide" -> {
                        heading(label(R.string.epg_diagnostics))
                        graph.epg.globalCounts()?.let { info(context.getString(R.string.epg_cached_counts, it.first, it.second)) }
                            ?: info(label(R.string.epg_no_published_cache))
                        graph.epg.lastUpdated()?.let { metric(label(R.string.guide_refresh), app.lunatv.player.ui.settings.guideDate(it)) }
                        graph.epg.progress.value?.let { p ->
                            info(context.getString(R.string.epg_feed_progress, p.feed, p.feeds, p.bytes / 1024, p.entries, p.channels))
                            if (p.stage == EpgImportStage.FAILED) info(context.getString(R.string.epg_error_code, p.errorCode, p.httpCode))
                        }
                        link("guide/bindings", label(R.string.epg_binding_manager))
                    }
                    "diagnostics/tmdb" -> {
                        heading(label(R.string.tmdb_stats_title))
                        val sources = graph.sources.sources.first().associateBy { it.id }
                        graph.tmdb.diagnostics.sources.value.forEach { (id, stat) ->
                            val source = sources[id] ?: return@forEach
                            group(source.name)
                            listOf(R.string.tmdb_stats_lookups to stat.lookups, R.string.tmdb_stats_found to stat.found,
                                R.string.tmdb_stats_no_match to stat.noMatch, R.string.tmdb_stats_no_id to stat.noId,
                                R.string.tmdb_stats_http to stat.http, R.string.tmdb_stats_cache to stat.cacheHits,
                                R.string.tmdb_stats_errors to stat.errors, R.string.tmdb_stats_seasons to stat.seasonLookups,
                                R.string.tmdb_stats_seasons_found to stat.seasonsFound, R.string.tmdb_stats_fields to stat.fieldsApplied,
                                R.string.tmdb_stats_fallbacks to stat.artworkFallbacks).forEach { (key, value) ->
                                metric(label(key), value.toString())
                            }
                        }
                    }
                    "diagnostics/logos" -> {
                        heading(label(R.string.diag_logos))
                        group(label(R.string.diag_logo_coverage))
                        graph.sources.sources.first().filter { it.loadLive }.take(200).forEach {
                            link("logos/${it.id}", it.name)
                        }
                        LogoSource.entries.forEach { origin ->
                            group(label(if (origin == LogoSource.PLAYLIST) R.string.diag_logo_playlist_events else R.string.diag_logo_epg_events))
                            graph.artwork.diagnostics.snapshot(origin).forEach { (event, count) -> metric(event.name, count.toString()) }
                        }
                    }
                    "about" -> {
                        heading("LunaTV")
                        @Suppress("DEPRECATION")
                        val packageInfo = context.packageManager.getPackageInfo(context.packageName, 0)
                        info(packageInfo.versionName ?: "—")
                        info("Media3 ${androidx.media3.common.MediaLibraryInfo.VERSION}")
                        info("FFmpeg ${FfmpegAudioSupport.version() ?: "—"}")
                        info(label(R.string.tmdb_attribution_notice))
                    }
                    else -> {
                        val parts = parts(section)
                        when (parts[0]) {
                            "remote" -> {
                                val button = choice(parts[2], RemoteButton.entries)
                                heading(label(button.remoteLabel()))
                                val a = settings.playback.first().remoteActions(button)
                                listOf(RemoteGesture.SINGLE to a.single, RemoteGesture.DOUBLE to a.double,
                                    RemoteGesture.HOLD to a.hold).forEach { (gesture, action) ->
                                    enums(label(gesture.remoteLabel()), "${button.name}:${gesture.name}",
                                        action ?: RemoteBindingAction.NONE, RemoteBindingAction.entries)
                                }
                            }
                            "logos" -> {
                                val source = source(parts[1])
                                require(source.loadLive)
                                heading(source.name)
                                val counts = graph.catalogReader.logoCounts(source.id)
                                info(label(R.string.diag_logo_total) + ": " + counts.total)
                                info(label(R.string.diag_logo_with_url) + ": " + counts.withUrl)
                                info(label(R.string.diag_logo_without_url) + ": " + (counts.total - counts.withUrl))
                            }
                            "bindings" -> {
                                val source = bindingSource(parts[1])
                                heading(label(R.string.epg_binding_manager) + " · " + source.name)
                                val filter = query["filter"]?.let { choice(it, EpgIssueFilter.entries) } ?: EpgIssueFilter.ALL_CHANNELS
                                val q = query["q"].orEmpty().take(120)
                                val start = query["page"]?.let { it.toIntOrNull()?.takeIf { n -> n in 0..100_000 } ?: errorValue() } ?: 0
                                searchForm(q, filter)
                                info(label(R.string.epg_binding_page_hint))
                                val result = try {
                                    kotlinx.coroutines.withTimeout(4_500L) { graph.epg.bindingIssues(source, filter, q, start) }
                                } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                                    info(label(R.string.ui_load_failed))
                                    queryLink(section, mapOf("q" to q, "filter" to filter.name, "page" to start.toString()),
                                        label(R.string.catalog_reload))
                                    return@apply
                                } catch (_: CatalogChanged) {
                                    info(label(R.string.ui_load_failed))
                                    queryLink(section, mapOf("q" to q, "filter" to filter.name, "page" to start.toString()),
                                        label(R.string.catalog_reload))
                                    return@apply
                                }
                                if (result == null) info(label(R.string.epg_no_published_cache))
                                else {
                                    info(context.getString(R.string.epg_binding_page, start + 1, result.rows.size, result.checked))
                                    if (result.rows.isEmpty()) info(label(R.string.epg_binding_empty))
                                    result.rows.forEach { issue ->
                                        link("mapping/${source.sourceId}/${issue.row.ref.stableId}",
                                            issue.row.title.take(160) + " · " + label(issue.statusRes()),
                                            issue.match.id?.take(120))
                                    }
                                    val params = mapOf("q" to q, "filter" to filter.name)
                                    if (start > 0) queryLink(section, params + ("page" to (start - 1).coerceAtLeast(0).toString()),
                                        label(R.string.epg_binding_previous))
                                    result.nextPage?.let { queryLink(section, params + ("page" to it.toString()),
                                        label(R.string.epg_binding_next)) }
                                }
                            }
                            "mapping" -> {
                                val source = bindingSource(parts[1])
                                val row = graph.epg.bindingRow(source, parts[2]) ?: errorValue()
                                heading(row.title.take(160))
                                link("bindings/${source.sourceId}", label(R.string.epg_binding_manager))
                                graph.epg.channelMetadata(row.ref)?.let { (id, names) ->
                                    info("tvg-id: " + (id?.take(160) ?: "—"))
                                    info("tvg-name / title: " + names.distinct().joinToString(" · ").take(240))
                                }
                                graph.epg.bindingStatus(row)?.let { issue ->
                                    info(label(issue.statusRes()) + " · " + (issue.match.id?.take(120) ?: "—"))
                                }
                                val current = settings.guideMappings.first()[row.ref.stableId]
                                if (current != null) info(context.getString(R.string.guide_mapping_selected, current.take(120)))
                                val q = query["q"]?.take(120) ?: GuideChannelNames.searchHint(row.title).take(120)
                                searchForm(q)
                                val choices = graph.epg.searchChannels(q, row.ref)
                                if (choices.isEmpty()) info(label(R.string.guide_mapping_empty))
                                mappingForm(row, current, q, choices)
                            }
                            "add" -> connectionForm(choice(parts[1], supportedKinds), null, null)
                            "connection" -> {
                                val (s, previous) = checkNotNull(graph.sources.open(parts[1]))
                                require(s.kind in supportedKinds)
                                connectionForm(s.kind, s, previous)
                            }
                            "feed" -> {
                                val configuration = settings.guideFeedConfiguration.first()
                                val feeds = configuration.saved
                                val url = lanGuideFeedUrl(feeds, parts[1]) ?: errorValue()
                                val names = settings.guideFeedNames.first()
                                val name = names[epgFeedScope(url)].orEmpty()
                                heading(guideFeedDisplayName(url, names))
                                metric(label(R.string.guide_feed_url), guideFeedHost(url))
                                info(feedUpdateLabel(graph.epg.feedUpdates()[url]))
                                metric(label(R.string.guide_feed_order), "${feeds.indexOf(url) + 1} / ${feeds.size}")
                                progress()
                                if (!guideBusy()) {
                                    val active = url in configuration.active
                                    flag(label(R.string.source_enabled), "enabled", active)
                                    if (active) action(label(R.string.guide_feed_refresh), "refresh")
                                    info(label(R.string.lan_web_keep_values))
                                    beginForm()
                                    input(label(R.string.source_name), "name", name, max = 120)
                                    input(label(R.string.guide_feed_url), "url")
                                    acknowledge()
                                    endForm(label(R.string.guide_feed_save))
                                    if (feeds.size > 1)
                                        field(label(R.string.guide_feed_order), "position", feeds.indexOf(url).toString(),
                                            feeds.indices.map { it.toString() to (it + 1).toString() })
                                    info(label(R.string.guide_feed_priority))
                                    info(label(R.string.guide_feed_delete_confirm))
                                    confirm(label(R.string.guide_feed_remove), "remove")
                                }
                            }
                            else -> {
                        val s = source(parts[1])
                        when (parts[0]) {
                            "source" -> {
                                heading(s.name)
                                info(s.kind.name)
                                if (s.kind == SourceKind.VPORTAL) {
                                    val revisions = graph.sources.summarySources.first().filter { it.id == s.id }
                                    vportalCounts(s, graph.vodCategories.peek(revisions)[s.id]).forEach(::info)
                                }
                                flag(label(R.string.playlist_enable), "enabled", s.enabled)
                                textField(label(R.string.source_name), "name", s.name)
                                if (s.kind in supportedKinds) {
                                    link("connection/${s.id}", label(R.string.lan_web_edit_connection))
                                    if (supportsLive(s)) {
                                        val selection = settings.playlistGuideSelections.first()[s.id]
                                        val value = when {
                                            selection == null -> label(R.string.playlist_auto)
                                            selection.isEmpty() -> label(R.string.playlist_epg_provider)
                                            else -> context.getString(R.string.epg_source_count, selection.size)
                                        }
                                        link("sourceguide/${s.id}", label(R.string.playlist_epg_sources), value)
                                        if (s.enabled) link("channels/${s.id}", label(R.string.playlist_manage_channels))
                                    }
                                    val kinds = kinds(s)
                                    if (kinds.isNotEmpty())
                                        link(if (kinds.size == 1) "groups/${s.id}/${kinds.single().name}/0" else "group-types/${s.id}",
                                            label(R.string.playlist_manage_groups))
                                    link("advanced/${s.id}", label(R.string.advanced_options))
                                    if (s.enabled && !operations.busy.value) action(label(if (supportsLive(s)) R.string.playlist_update else R.string.playlist_check), "refresh")
                                    else if (operations.busy.value && !operations.mutating.value && operations.lastSource.value == s.id)
                                        action(label(R.string.cancel), "cancel")
                                }
                                progress()
                                if (!operations.busy.value) confirm(label(R.string.delete_source), "delete")
                            }
                            "sourceguide" -> {
                                require(supportsLive(s) && s.kind in supportedKinds)
                                heading(label(R.string.playlist_epg_sources))
                                val configuration = settings.guideFeedConfiguration.first()
                                val feeds = configuration.saved
                                val names = settings.guideFeedNames.first()
                                val selection = settings.playlistGuideSelections.first()[s.id]
                                field(label(R.string.playlist_epg_sources), "guideMode",
                                    if (selection == null) "AUTO" else if (selection.isEmpty()) "PROVIDER" else "SELECTED",
                                    listOf("AUTO" to label(R.string.playlist_auto),
                                        "PROVIDER" to label(R.string.playlist_epg_provider)) +
                                        if (feeds.isEmpty()) emptyList() else listOf("SELECTED" to label(R.string.playlist_saved_epg)))
                                if (!selection.isNullOrEmpty()) feeds.forEachIndexed { index, url ->
                                    val key = epgFeedScope(url)
                                    val name = guideFeedDisplayName(url, names)
                                    val title = if (url in configuration.active) name else "$name · ${label(R.string.source_disabled)}"
                                    flag(context.getString(R.string.guide_feed_item, index + 1, title),
                                        "guide:$key", selection.contains(key))
                                }
                                link("guide/feeds", label(R.string.guide_manage_sources))
                            }
                            "advanced" -> {
                                require(s.kind in supportedKinds)
                                heading(label(R.string.advanced_options))
                                if (supportsLive(s)) {
                                    field(label(R.string.settings_logo_source), "logo",
                                        settings.playlistLogos.first()[s.id]?.name ?: "GLOBAL",
                                        listOf("GLOBAL" to label(R.string.playlist_logo_global)) + ChannelLogoSource.entries.map { it.name to enumLabel(it) })
                                    flag(label(R.string.library_archive), "archive", s.id !in settings.archiveDisabled.first())
                                }
                                link("connection/${s.id}", label(R.string.lan_web_edit_connection))
                                if (supportsVod(s))
                                    link("policy/${s.id}", label(R.string.tmdb_source_policy))
                            }
                            "channels" -> {
                                require(s.enabled && supportsLive(s))
                                heading(s.name + " · " + label(R.string.playlist_manage_channels))
                                val catalog = graph.catalogReader.sources.first().firstOrNull { it.sourceId == s.id }
                                if (catalog == null) info(label(R.string.guide_no_catalog))
                                else {
                                    val index = graph.catalogReader.index(catalog)
                                    val p = policy(s.id, MediaKind.LIVE)
                                    val q = query["q"].orEmpty().take(120)
                                    val hidden = query["filter"] == "hidden"
                                    val page = query["page"]?.toIntOrNull()?.takeIf { it in 0..2000 } ?: 0
                                    val params = mapOf("q" to q, "filter" to if (hidden) "hidden" else "all")
                                    searchForm(q)
                                    queryLink(section, params + ("filter" to if (hidden) "all" else "hidden"),
                                        label(if (hidden) R.string.epg_binding_channels else R.string.playlist_hidden_channels))
                                    val names = index.groups.associate { it.id to it.name }
                                    val rows = index.snapshotRows().asSequence().filter {
                                        (!hidden || !p.channelVisible(it.ref.stableId)) &&
                                            (q.isBlank() || it.title.contains(q, ignoreCase = true) ||
                                                names[it.groupId].orEmpty().contains(q, ignoreCase = true))
                                    }.drop(page * 50).take(51).toList()
                                    rows.take(50).forEach { row ->
                                        flag(row.title + " · " + names[row.groupId].orEmpty(), "channel:${row.ref.stableId}",
                                            p.channelVisible(row.ref.stableId), params + ("page" to page.toString()))
                                    }
                                    if (rows.isEmpty()) info(label(R.string.epg_binding_empty))
                                    if (page > 0) queryLink(section, params + ("page" to (page - 1).toString()), label(R.string.epg_binding_previous))
                                    if (rows.size > 50) queryLink(section, params + ("page" to (page + 1).toString()), label(R.string.epg_binding_next))
                                }
                            }
                            "group-types" -> {
                                heading(label(R.string.playlist_manage_groups))
                                kinds(s).forEach { kind -> link("groups/${s.id}/${kind.name}/0", kindLabel(kind)) }
                            }
                            "policy" -> {
                                require(supportsVod(s))
                                heading(s.name + " · TMDB")
                                val p = graph.tmdb.sourcePolicies.first()[s.id] ?: TmdbEnrichmentPolicy()
                                flag(label(R.string.tmdb_enable), "enabled", p.enabled)
                                TmdbField.entries.filter { it != TmdbField.EPISODE_STILL || s.loadSeries }.forEach { field ->
                                    enums(tmdbFieldLabel(field), field.name, p.configuredMode(field), TmdbFieldMode.entries)
                                }
                                confirm(label(R.string.tmdb_reset_policy), "resetPolicy")
                            }
                            "groups", "groupblock" -> {
                                val kind = choice(parts[2], MediaKind.entries)
                                val index = parts.last().toInt()
                                val rows = groups(s, kind)
                                val p = policy(s.id, kind)
                                val block = if (parts[0] == "groupblock") parts[3] else null
                                val blocks = rows.groupBy { GroupPrefix.code(it.name) }
                                val prefixes = blocks.keys.filterNotNull().sorted()
                                heading(s.name + " · " + kindLabel(kind) + (block?.let { " · " + if (it == "OTHER") label(R.string.groups_other) else it } ?: ""))
                                if (block == null && rows.isNotEmpty()) {
                                    flag(label(R.string.playlist_show_new_groups), "new", p.showNew)
                                    flag(label(R.string.playlist_group_sort), "alphabetical", p.alphabetical)
                                    field(label(R.string.ui_groups), "all", "none", listOf("none" to "—",
                                        "show" to label(R.string.playlist_show_all_groups),
                                        "hide" to label(R.string.playlist_hide_all_groups)))
                                }
                                if (block == null && prefixes.isNotEmpty()) {
                                    prefixes.forEach { code ->
                                        val children = blocks[code].orEmpty()
                                        flag(code, "block:$code", p.prefixEnabled(code))
                                        link("groupblock/${s.id}/${kind.name}/$code/0",
                                            context.getString(R.string.groups_open_block, code),
                                            "${children.count { p.visible(it.id, it.name) }}/${children.size}")
                                    }
                                    if (!blocks[null].isNullOrEmpty())
                                        link("groupblock/${s.id}/${kind.name}/OTHER/0", label(R.string.groups_other),
                                            blocks[null].orEmpty().size.toString())
                                } else {
                                    val children = when (block) {
                                        null -> rows
                                        "OTHER" -> blocks[null].orEmpty()
                                        else -> blocks[block].orEmpty()
                                    }
                                    val enabled = block == null || block == "OTHER" || p.prefixEnabled(block)
                                    if (block != null && block != "OTHER")
                                        flag(label(R.string.groups_enable_block), "block:$block", enabled)
                                    val sorted = if (p.alphabetical) children.sortedBy { it.name.lowercase(java.util.Locale.ROOT) } else children
                                    sorted.drop(index * 100).take(100).forEach { row ->
                                        if (enabled) flag(row.name, "group:${row.id}", p.visible(row.id, row.name))
                                        else metric(row.name, label(R.string.source_disabled))
                                    }
                                    if (children.isEmpty()) info(label(R.string.lan_web_no_groups))
                                    val base = section.substringBeforeLast('/')
                                    if (index > 0) link("$base/${index-1}", label(R.string.epg_binding_previous))
                                    if ((index + 1) * 100 < children.size) link("$base/${index+1}", label(R.string.epg_binding_next))
                                }
                            }
                        }
                            }
                        }
                    }
                }
            }.toString()
        }
    }

    override fun update(section: String, fields: Map<String, String>): Boolean = runBlocking(scope.coroutineContext) {
        withTimeout(7000L) {
            require(validRoute(section))
            val route = parts(section)
            if (route[0] == "mapping") {
                require(fields.keys == setOf("generation", "q", "value"))
                val source = bindingSource(route[1])
                require(source.generation == fields["generation"])
                val row = graph.epg.bindingRow(source, route[2]) ?: errorValue()
                val q = fields.getValue("q")
                val value = fields.getValue("value")
                require(q.length <= 120 && value.length <= 8195)
                val id = if (value == "auto") null else {
                    require(value.startsWith("id:"))
                    value.removePrefix("id:").also { id ->
                        require(id.isNotBlank() && graph.epg.searchChannels(q, row.ref).any { it.channelId == id })
                    }
                }
                settings.setGuideMapping(row.ref.stableId, id)
                return@withTimeout true
            }
            if (route[0] in setOf("add", "connection")) {
                require(route.size == 2)
                if (route[0] == "add") {
                    val kind = choice(route[1], supportedKinds)
                    val connection = LanSourceInput.parse(kind, fields)
                    val name = LanSourceInput.name(fields["name"], connection)
                    val selection = LanSourceInput.selection(Source.create(name, kind), fields)
                    operations.mutate(startAfter = { it }) {
                        graph.sources.add(name, kind, connection, selection.loadLive, selection.loadMovies, selection.loadSeries)
                    }
                } else operations.mutate {
                    graph.sources.patch(route[1]) { current, previous ->
                        require(current.kind in supportedKinds)
                        val connection = LanSourceInput.parse(current.kind, fields, previous)
                        val name = fields["name"].orEmpty().ifBlank { current.name }
                        LanSourceInput.selection(current.copy(name = name), fields) to connection
                    }
                    operations.invalidate(route[1])
                }
                return@withTimeout true
            }
            if (section == "tmdb" && fields.keys == setOf("token", "ack")) {
                require(fields["ack"] == "1")
                graph.tmdb.submitBrowserKey(fields.getValue("token"))
                return@withTimeout true
            }
            if ((section == "guide/feeds" || route[0] == "feed") && fields.keys == setOf("name", "url", "ack")) {
                require(fields["ack"] == "1" && !guideBusy())
                val old = if (route[0] == "feed") lanGuideFeedUrl(settings.guideFeeds.first(), route[1]) ?: errorValue() else null
                val url = fields.getValue("url").ifBlank { old.orEmpty() }
                settings.saveGuideFeed(old, url, fields.getValue("name"))
                return@withTimeout true
            }
            if (route[0] == "channels") {
                require(fields.keys == setOf("field", "value", "q", "filter", "page"))
                require(fields.getValue("q").length <= 120 && fields.getValue("filter") in setOf("all", "hidden") &&
                    fields.getValue("page").toIntOrNull()?.let { it in 0..2000 } == true)
                val catalog = graph.catalogReader.sources.first().firstOrNull { it.sourceId == route[1] } ?: errorValue()
                val field = fields.getValue("field")
                require(field.startsWith("channel:"))
                val id = field.removePrefix("channel:")
                require(graph.catalogReader.index(catalog).find(id) != null)
                settings.updatePlaylistGroups(catalog.sourceId) { it.setChannelVisible(id, boolean(fields.getValue("value"))) }
                return@withTimeout true
            }
            require(fields.keys == setOf("field", "value"))
            val field = fields.getValue("field")
            val value = fields.getValue("value")
            require(field.length <= 160 && value.length <= 160)
            when (rootSection(section).takeIf { route[0] in setOf("playback", "remote", "guide") } ?: section) {
                "playback" -> if (field == "reset") { require(section == "playback" && value == "confirm"); settings.resetPlaybackSettings() }
                    else {
                        val allowed = when(section) {
                            "playback" -> field in setOf("buffer", "picture", "quality", "videoDecoder", "audioDecoder", "decoderFallback", "autoFrameRate")
                            "playback/preview" -> field in setOf("previewMode", "previewDelay")
                            "playback/audio" -> field in setOf("audioOutput", "audioLanguage")
                            "playback/subtitles" -> field in setOf("subtitleLanguage", "subtitleTextSize")
                            "playback/osd" -> field in setOf("osdSeconds", "osdOpacity", "osdOnStart", "osdClock", "osdTechnical")
                            "playback/osd/actions" -> field == "resetOsd" || field.startsWith("osd:") || field.startsWith("move:")
                            else -> false
                        }
                        require(allowed)
                        if (field == "resetOsd") { require(value == "confirm"); settings.updateAppearance { it.copy(osdLayout = OsdLayout()) } }
                        else updatePlayback(field, value)
                    }
                "playlists" -> when(field) {
                    "sort" -> settings.setPlaylistSort(choice(value, PlaylistSort.entries))
                    "updateAll" -> { require(value == "confirm"); withContext(Dispatchers.Main.immediate) { require(operations.updateAll()) } }
                    "cancel" -> { require(value == "confirm"); withContext(Dispatchers.Main.immediate) { require(operations.cancel()) } }
                    else -> errorValue()
                }
                "appearance" -> when(field) {
            "posterColumns" -> settings.updateAppearance { it.copy(posterColumns = number(value, (5..8).toList())) }
            "showYear" -> settings.updateAppearance { it.copy(showYear = boolean(value)) }
            "showRating" -> settings.updateAppearance { it.copy(showRating = boolean(value)) }
            "showLogos" -> settings.updateAppearance { it.copy(showChannelLogos = boolean(value)) }
            "logoSource" -> settings.updateAppearance { it.copy(channelLogoSource = choice(value, ChannelLogoSource.entries)) }
            "showNumbers" -> settings.updateAppearance { it.copy(showChannelNumbers = boolean(value)) }
            "showNowNext" -> settings.updateGuide { it.copy(showNowNext = boolean(value)) }
            "showProgress" -> settings.updateGuide { it.copy(showProgress = boolean(value)) }
                    else -> errorValue()
                }
                "guide" -> when(field) {
            "automaticRefresh" -> settings.updateGuide { it.copy(automaticRefresh = boolean(value)) }
            "refreshHours" -> settings.updateGuide { it.copy(refreshHours = number(value, GuidePreferences.HOURS)) }
                    "refresh" -> { require(section == "guide" && value in setOf("no", "confirm")); if (value == "confirm") refreshGuide() }
                    "refreshSaved" -> {
                        require(section == "guide/feeds" && value == "confirm" && settings.activeGuideFeeds.first().isNotEmpty())
                        refreshGuide(section)
                    }
                    "clear" -> { require(value == "confirm" && guideJob?.isActive != true); graph.epg.clearCache(); guideStatus = label(R.string.guide_cache_cleared) }
                    else -> errorValue()
                }
                "tmdb" -> when(field) {
                    "enabled" -> { require(graph.tmdb.preferences.first().hasToken); graph.tmdb.setEnabled(boolean(value)) }
                    "language" -> graph.tmdb.setLanguage(choice(value, TmdbLanguage.entries))
                    "removeToken" -> { require(value in setOf("no", "confirm")); if (value == "confirm") graph.tmdb.clearToken() }
                    else -> errorValue()
                }
                "remote" -> {
                    if (field == "reset") {
                        require(section == "remote" && value == "confirm")
                        settings.updatePlayback { it.resetRemoteActions() }
                        return@withTimeout true
                    }
                    val parts = field.split(':')
                    require(parts.size == 2)
                    val button = choice(parts[0], RemoteButton.entries)
                    require(route.size == 3 && route[2] == button.name)
                    val gesture = choice(parts[1], RemoteGesture.entries)
                    val action = choice(value, RemoteBindingAction.entries)
                    settings.updatePlayback { it.withRemoteAction(button, gesture,
                        action.takeUnless { gesture != RemoteGesture.SINGLE && it == RemoteBindingAction.NONE }) }
                }
                "diagnostics" -> { require(field == "logging"); settings.setDiagnosticsEnabled(boolean(value)) }
                else -> {
                    val parts = parts(section)
                    require(parts.size >= 2)
                    if (parts[0] == "feed") {
                        val feeds = settings.guideFeeds.first()
                        val url = lanGuideFeedUrl(feeds, parts[1]) ?: errorValue()
                        require(!guideBusy())
                        when(field) {
                            "enabled" -> settings.setGuideFeedEnabled(url, boolean(value))
                            "refresh" -> { require(value == "confirm" && url in settings.activeGuideFeeds.first()); refreshGuide(section, url) }
                            "position" -> settings.moveGuideFeed(url, number(value, feeds.indices.toList()))
                            "remove" -> { require(value in setOf("no", "confirm")); if (value == "confirm") settings.removeGuideFeed(url) }
                            else -> errorValue()
                        }
                        return@withTimeout true
                    }
                    val s = source(parts[1])
                    when(parts[0]) {
                        "source", "sourceguide", "advanced" -> when(field) {
                            "name" -> { require(parts[0] == "source"); operations.mutate { graph.sources.rename(s.id, SourceInput.name(value)) } }
                            "enabled" -> { require(parts[0] == "source"); operations.mutate { graph.sources.setEnabled(s.id, boolean(value)); operations.invalidate(s.id) } }
                            "refresh" -> {
                                require(parts[0] == "source" && value in setOf("no", "confirm") && s.enabled && s.kind in supportedKinds)
                                if (value == "confirm") startSource(s)
                            }
                            "cancel" -> {
                                require(parts[0] == "source" && value == "confirm")
                                withContext(Dispatchers.Main.immediate) {
                                    require(operations.lastSource.value == s.id)
                                    require(operations.cancel(if (operations.updatingAll.value) null else s.id))
                                }
                            }
                            "delete" -> {
                                require(parts[0] == "source" && value in setOf("no", "confirm"))
                                if (value == "confirm") operations.mutate {
                                    graph.sources.delete(s.id)
                                    operations.invalidate(s.id)
                                    graph.tmdb.removeSourcePolicy(s.id)
                                    settings.removePlaylistGroups(s.id)
                                }
                            }
                            "archive" -> { require(parts[0] == "advanced" && supportsLive(s)); settings.setArchiveEnabled(s.id, boolean(value)) }
                            "logo" -> { require(parts[0] == "advanced" && supportsLive(s)); settings.setPlaylistLogo(s.id,
                                if (value == "GLOBAL") null else choice(value, ChannelLogoSource.entries)) }
                            "guideMode" -> {
                                require(parts[0] == "sourceguide" && supportsLive(s) && s.kind in supportedKinds)
                                when (value) {
                                    "AUTO" -> settings.setPlaylistGuide(s.id, null)
                                    "PROVIDER" -> settings.setPlaylistGuide(s.id, emptySet())
                                    "SELECTED" -> {
                                        val all = settings.guideFeeds.first().map(::epgFeedScope).toSet()
                                        require(all.isNotEmpty())
                                        val previous = settings.playlistGuideSelections.first()[s.id].orEmpty().intersect(all)
                                        settings.setPlaylistGuide(s.id, previous.ifEmpty { all })
                                    }
                                    else -> errorValue()
                                }
                            }
                            else -> {
                                require(parts[0] == "sourceguide" && supportsLive(s) && s.kind in supportedKinds && field.startsWith("guide:"))
                                val key = field.removePrefix("guide:")
                                val available = settings.guideFeeds.first().map(::epgFeedScope).toSet()
                                require(key in available)
                                val current = settings.playlistGuideSelections.first()[s.id].orEmpty().intersect(available)
                                settings.setPlaylistGuide(s.id, if (boolean(value)) current + key else current - key)
                            }
                        }
                        "policy" -> {
                            require(supportsVod(s))
                            if (field == "enabled") graph.tmdb.updateSourcePolicy(s.id) { it.copy(enabled = boolean(value)) }
                            else if (field == "resetPolicy") { require(value == "confirm"); graph.tmdb.updateSourcePolicy(s.id) { TmdbEnrichmentPolicy() } }
                            else {
                                val key = choice(field, TmdbField.entries)
                                require(key != TmdbField.EPISODE_STILL || s.loadSeries)
                                val mode = choice(value, TmdbFieldMode.entries)
                                graph.tmdb.updateSourcePolicy(s.id) { it.copy(modes = it.modes + (key to mode)) }
                            }
                        }
                        "groups", "groupblock" -> {
                            val kind = choice(parts[2], MediaKind.entries)
                            val rows = groups(s, kind)
                            val block = if (parts[0] == "groupblock") parts[3] else null
                            val enabled = if (field == "all") false else boolean(value)
                            when {
                                field == "all" -> {
                                    require(block == null && rows.isNotEmpty() && value in setOf("none", "show", "hide"))
                                    if (value != "none") editGroups(s.id, kind) { it.setAll(rows.map(Group::id), value == "show") }
                                }
                                field == "new" -> { require(block == null && rows.isNotEmpty()); editGroups(s.id, kind) { it.setShowNew(rows.map(Group::id), enabled) } }
                                field == "alphabetical" -> { require(block == null); editGroups(s.id, kind) { it.copy(alphabetical = enabled) } }
                                field.startsWith("block:") -> {
                                    val code = field.removePrefix("block:")
                                    require((block == null || block == code) && rows.any { GroupPrefix.code(it.name) == code })
                                    editGroups(s.id, kind) { it.setPrefix(code, enabled) }
                                }
                                field.startsWith("group:") -> {
                                    val id = field.removePrefix("group:")
                                    val row = rows.firstOrNull { it.id == id } ?: errorValue()
                                    val code = GroupPrefix.code(row.name)
                                    require(block == null || block == (code ?: "OTHER"))
                                    editGroups(s.id, kind) { policy ->
                                        require(code == null || policy.prefixEnabled(code))
                                        policy.setVisible(id, enabled)
                                    }
                                }
                                else -> errorValue()
                            }
                        }
                        else -> errorValue()
                    }
                }
            }
            true
        }
    }

    private suspend fun updatePlayback(field: String, value: String) {
        when(field) {
            "buffer" -> settings.updatePlayback { it.copy(buffer = choice(value, BufferProfile.entries)) }
            "picture" -> settings.updatePlayback { it.copy(picture = choice(value, PictureMode.entries)) }
            "quality" -> settings.updatePlayback { it.copy(quality = choice(value, VideoQuality.entries)) }
            "videoDecoder" -> settings.updatePlayback { it.copy(videoDecoder = choice(value, VideoDecoder.entries)) }
            "audioDecoder" -> settings.updatePlayback { it.copy(audioDecoder = choice(value, audioDecoders)) }
            "decoderFallback" -> settings.updatePlayback { it.copy(decoderFallback = boolean(value)) }
            "autoFrameRate" -> settings.updatePlayback { it.copy(autoFrameRate = boolean(value)) }
            "audioOutput" -> settings.updatePlayback { it.copy(audioOutput = choice(value, AudioOutput.entries)) }
            "audioLanguage" -> settings.updatePlayback { it.copy(audioLanguage = choice(value, AudioLanguage.entries)) }
            "subtitleLanguage" -> settings.updatePlayback { it.copy(subtitleLanguage = choice(value, SubtitleLanguage.entries)) }
            "subtitleTextSize" -> settings.updatePlayback { it.copy(subtitleTextSize = choice(value, SubtitleTextSize.entries)) }
            "osdSeconds" -> settings.updatePlayback { it.copy(osdSeconds = number(value, listOf(2, 3, 5, 7, 10, 15, 20))) }
            "osdOpacity" -> settings.updatePlayback { it.copy(osdOpacity = number(value, listOf(50, 60, 70, 80, 90, 100))) }
            "osdOnStart" -> settings.updatePlayback { it.copy(osdOnStart = boolean(value)) }
            "previewDelay" -> settings.updateAppearance { require(it.previewMode == PreviewMode.AUTOMATIC); it.copy(previewDelayMs = number(value, listOf(1000, 1500, 2000))) }
            "osdClock" -> settings.updateAppearance { it.copy(showOsdClock = boolean(value)) }
            "osdTechnical" -> settings.updateAppearance { it.copy(showOsdTechnical = boolean(value)) }
            "previewMode" -> settings.updateAppearance { it.withPreviewMode(choice(value, PreviewMode.entries)) }
            else -> {
                val id = field.substringAfter(':', "")
                require(id in OsdLayout.DEFAULT_ORDER)
                if (field.startsWith("osd:")) {
                    require(id !in OsdLayout.REQUIRED)
                    val enabled = boolean(value)
                    settings.updateAppearance { it.copy(osdLayout = it.osdLayout.copy(
                        hidden = if (enabled) it.osdLayout.hidden - id else it.osdLayout.hidden + id)) }
                } else if (field.startsWith("move:")) {
                    val delta = number(value, listOf(-1, 0, 1))
                    if (delta != 0) settings.updateAppearance { it.copy(osdLayout = it.osdLayout.move(id, delta)) }
                } else errorValue()
            }
        }
    }
}
