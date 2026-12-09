package app.lunatv.player.data

import android.content.Context
import android.app.ActivityManager
import android.os.Build
import android.os.Debug
import app.lunatv.core.*
import app.lunatv.player.AppGraph
import app.lunatv.player.R
import app.lunatv.player.playback.FfmpegAudioSupport
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

/** Browser adapter over the same repositories as TV. No credential reads or serialized
 * Connection objects. Each form applies exactly one validated value, not a stale snapshot. */
internal class LanSettingsBackend(private val context: Context, private val graph: AppGraph,
                                  private val scope: CoroutineScope) : LanSettingsPanel {
    private val settings get() = graph.settings
    private fun label(id: Int) = context.getString(id)
    override val sections: Map<String, String> get() = linkedMapOf(
        "playlists" to label(R.string.playlists), "playback" to label(R.string.playback_settings),
        "guide" to label(R.string.settings_guide), "appearance" to label(R.string.settings_appearance),
        "tmdb" to label(R.string.settings_tmdb), "remote" to label(R.string.settings_remote),
        "diagnostics" to label(R.string.settings_diagnostics), "about" to label(R.string.settings_about))
    private fun esc(s: String) = LanSettingsPanel.escape(s)
    private val audioDecoders get() = if (FfmpegAudioSupport.available()) AudioDecoder.entries
        else listOf(AudioDecoder.AUTO, AudioDecoder.SYSTEM)

    private inner class Page(val section: String, val csrf: String) {
        private val body = StringBuilder()
        fun heading(s: String) { body.append("<h2>${esc(s)}</h2>") }
        fun info(s: String) { body.append("<p>${esc(s)}</p>") }
        fun link(path: String, text: String) {
            require(LanSettingsPanel.validSection(path))
            body.append("<p><a href='/panel/$path'>${esc(text)}</a></p>")
        }
        fun field(title: String, key: String, current: String, options: List<Pair<String, String>>) {
            body.append("<form class='setting' method='post' action='/panel/$section'>")
            body.append("""<input type="hidden" name="form_token" value="$csrf"><input type="hidden" name="field" value="${esc(key)}">""")
            body.append("<label>${esc(title)}<select name='value'>")
            options.forEach { (value, name) ->
                body.append("<option value='${esc(value)}'${if (current == value) " selected" else ""}>${esc(name)}</option>")
            }
            body.append("</select></label><button>${esc(label(R.string.ui_apply))}</button></form>")
        }
        fun flag(title: String, key: String, current: Boolean) = field(title, key, current.toString(),
            listOf("true" to label(R.string.source_enabled), "false" to label(R.string.source_disabled)))
        fun numbers(title: String, key: String, current: Int, options: List<Int>) =
            field(title, key, current.toString(), options.map { it.toString() to it.toString() })
        fun <E : Enum<E>> enums(title: String, key: String, current: E, options: List<E>) =
            field(title, key, current.name, options.map { it.name to enumLabel(it) })
        fun textField(title: String, key: String, current: String) {
            body.append("<form class='setting' method='post' action='/panel/$section'>")
            body.append("""<input type="hidden" name="form_token" value="$csrf"><input type="hidden" name="field" value="${esc(key)}">
<label>${esc(title)}<input name="value" maxlength="120" required value="${esc(current)}"></label><button>${esc(label(R.string.ui_apply))}</button></form>""")
        }
        override fun toString() = body.toString()
    }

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
        RemoteBindingAction.NONE -> label(R.string.remote_unassigned)
        else -> value.name.replace('_', ' ')
    }

    private fun boolean(v: String): Boolean = when (v) { "true" -> true; "false" -> false; else -> errorValue() }
    private fun errorValue(): Nothing = throw IllegalArgumentException("Invalid setting")
    private fun number(v: String, options: List<Int>): Int = v.toIntOrNull()?.takeIf { it in options } ?: errorValue()
    private fun <E : Enum<E>> choice(v: String, options: List<E>): E = options.firstOrNull { it.name == v } ?: errorValue()
    private suspend fun source(id: String): Source = graph.sources.sources.first().firstOrNull { it.id == id } ?: errorValue()
    private fun kinds(s: Source): List<MediaKind> = buildList {
        if (s.loadLive && s.kind != SourceKind.VPORTAL) add(MediaKind.LIVE)
        if (s.kind in setOf(SourceKind.XTREAM, SourceKind.STALKER)) {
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
    private fun parts(section: String) = section.split('/')
    private fun validRoute(section: String): Boolean {
        val p = parts(section)
        return section in sections || p.size == 2 && p[0] in setOf("source", "policy") ||
            p.size == 4 && p[0] == "groups" && p[3].toIntOrNull()?.let { it in 0..1000 } == true
    }

    override fun render(section: String, csrf: String): String = runBlocking(scope.coroutineContext) {
        withTimeout(7000L) {
            require(validRoute(section))
            Page(section, csrf).apply {
                when (section) {
                    "playlists" -> {
                        heading(label(R.string.playlists))
                        val sources = graph.sources.sources.first()
                        sources.take(200).forEach { s ->
                            link("source/${s.id}", "${s.name} · ${s.kind.name} · " +
                                label(if (s.enabled) R.string.source_enabled else R.string.source_disabled))
                        }
                        if (sources.isEmpty()) info(label(R.string.diag_no_playlists))
                        if (sources.size > 200) info("Only the first 200 playlists are shown.")
                        info(label(R.string.lan_web_credentials_tv))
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
                enums(label(R.string.audio_output), "audioOutput", p.audioOutput, AudioOutput.entries)
                enums(label(R.string.audio_language), "audioLanguage", p.audioLanguage, AudioLanguage.entries)
                enums(label(R.string.subtitle_language), "subtitleLanguage", p.subtitleLanguage, SubtitleLanguage.entries)
                enums(label(R.string.subtitle_text_size), "subtitleTextSize", p.subtitleTextSize, SubtitleTextSize.entries)
                numbers(label(R.string.osd_timeout), "osdSeconds", p.osdSeconds, listOf(2, 3, 5, 7, 10, 15, 20))
                numbers(label(R.string.osd_opacity), "osdOpacity", p.osdOpacity, listOf(50, 60, 70, 80, 90, 100))
                flag(label(R.string.osd_on_start), "osdOnStart", p.osdOnStart)
                        enums(label(R.string.settings_preview_enabled), "previewMode", a.previewMode, PreviewMode.entries)
                numbers(label(R.string.preview_delay), "previewDelay", a.previewDelayMs, listOf(1000, 1500, 2000))
                flag(label(R.string.settings_osd_clock), "osdClock", a.showOsdClock)
                flag(label(R.string.settings_osd_technical), "osdTechnical", a.showOsdTechnical)
                        heading(label(R.string.settings_osd_actions))
                        a.osdLayout.order.forEach { id ->
                            if (id !in OsdLayout.REQUIRED) flag(id, "osd:$id", id !in a.osdLayout.hidden)
                            field(id, "move:$id", "0", listOf("0" to "—", "-1" to label(R.string.settings_move_up), "1" to label(R.string.settings_move_down)))
                        }
                    }
                    "appearance" -> {
                        heading(label(R.string.settings_appearance))
                        val a = settings.appearance.first()
                        val g = settings.guide.first()
                numbers(label(R.string.ui_poster_columns), "posterColumns", a.posterColumns, (5..8).toList())
                flag(label(R.string.settings_show_year), "showYear", a.showYear)
                flag(label(R.string.settings_show_rating), "showRating", a.showRating)
                flag(label(R.string.settings_show_logos), "showLogos", a.showChannelLogos)
                enums(label(R.string.settings_logo_source), "logoSource", a.channelLogoSource, ChannelLogoSource.entries)
                flag(label(R.string.settings_show_numbers), "showNumbers", a.showChannelNumbers)
                flag(label(R.string.guide_show_now_next), "showNowNext", g.showNowNext)
                flag(label(R.string.guide_show_progress), "showProgress", g.showProgress)
                    }
                    "guide" -> {
                        heading(label(R.string.settings_guide))
                        val g = settings.guide.first()
                flag(label(R.string.guide_auto_refresh), "automaticRefresh", g.automaticRefresh)
                numbers(label(R.string.guide_interval), "refreshHours", g.refreshHours, GuidePreferences.HOURS)
                        val feeds = settings.guideFeeds.first()
                        val names = settings.guideFeedNames.first()
                        heading(label(R.string.guide_manage_sources))
                        feeds.forEachIndexed { index, url -> info("${index + 1}. ${names[epgFeedScope(url)] ?: label(R.string.guide_manage_sources)}") }
                        info(label(R.string.lan_web_credentials_tv))
                    }
                    "tmdb" -> {
                        heading(label(R.string.settings_tmdb))
                        val p = graph.tmdb.preferences.first()
                        info(label(if (p.hasToken) R.string.tmdb_token_saved else R.string.tmdb_token_missing))
                        if (p.hasToken) flag(label(R.string.tmdb_enable), "enabled", p.enabled)
                        enums(label(R.string.tmdb_language), "language", p.language, TmdbLanguage.entries)
                        info(label(R.string.lan_web_credentials_tv))
                    }
                    "remote" -> {
                        heading(label(R.string.settings_remote))
                        val p = settings.playback.first()
                        RemoteButton.entries.forEach { button ->
                            heading(button.name)
                            val a = p.remoteActions(button)
                            listOf(RemoteGesture.SINGLE to a.single, RemoteGesture.DOUBLE to a.double,
                                RemoteGesture.HOLD to a.hold).forEach { (gesture, action) ->
                                val title = label(when (gesture) {
                                    RemoteGesture.SINGLE -> R.string.remote_single
                                    RemoteGesture.DOUBLE -> R.string.remote_double
                                    RemoteGesture.HOLD -> R.string.remote_hold
                                })
                                enums(title, "${button.name}:${gesture.name}", action ?: RemoteBindingAction.NONE, RemoteBindingAction.entries)
                            }
                        }
                    }
                    "diagnostics" -> {
                        heading(label(R.string.settings_diagnostics))
                        flag(label(R.string.diagnostics_logging), "logging", settings.diagnosticsEnabled.first())
                        info("${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}")
                        val memory = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }
                        info("PSS: ${memory.totalPss / 1024} MiB")
                        val runtime = Runtime.getRuntime()
                        info("Java Heap: ${(runtime.totalMemory() - runtime.freeMemory()) / 1048576} / ${runtime.maxMemory() / 1048576} MiB")
                        val cache = graph.artwork.cacheUsage()
                        info("${label(R.string.diag_artwork_cache)}: ${cache.bytes / 1048576} / ${cache.maxBytes / 1048576} MiB")
                        graph.epg.globalCounts()?.let { info(context.getString(R.string.epg_cached_counts, it.first, it.second)) }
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
                        val s = source(parts[1])
                        when (parts[0]) {
                            "source" -> {
                                heading(s.name)
                                info(s.kind.name)
                                textField(label(R.string.source_name), "name", s.name)
                                flag(label(R.string.playlist_enable), "enabled", s.enabled)
                                if (s.loadLive && s.kind != SourceKind.VPORTAL) {
                                    flag(label(R.string.playlist_archive_provider), "archive", s.id !in settings.archiveDisabled.first())
                                    val feeds = settings.guideFeeds.first()
                                    val names = settings.guideFeedNames.first()
                                    val selection = settings.playlistGuideSelections.first()[s.id]
                                    field(label(R.string.playlist_epg_sources), "guideMode",
                                        if (selection == null) "AUTO" else if (selection.isEmpty()) "PROVIDER" else "SELECTED",
                                        listOf("AUTO" to label(R.string.playlist_auto),
                                            "PROVIDER" to label(R.string.playlist_epg_provider)) +
                                            if (feeds.isEmpty()) emptyList() else listOf("SELECTED" to label(R.string.playlist_saved_epg)))
                                    feeds.forEachIndexed { index, url ->
                                        val key = epgFeedScope(url)
                                        flag("${index + 1}. ${names[key] ?: label(R.string.guide_manage_sources)}",
                                            "guide:$key", selection?.contains(key) == true)
                                    }
                                    field(label(R.string.settings_logo_source), "logo",
                                        settings.playlistLogos.first()[s.id]?.name ?: "GLOBAL",
                                        listOf("GLOBAL" to label(R.string.playlist_logo_global)) + ChannelLogoSource.entries.map { it.name to enumLabel(it) })
                                }
                                kinds(s).forEach { kind -> link("groups/${s.id}/${kind.name}/0", kindLabel(kind) + " · " + label(R.string.ui_groups)) }
                                if (s.kind in setOf(SourceKind.XTREAM, SourceKind.STALKER) && (s.loadMovies || s.loadSeries))
                                    link("policy/${s.id}", label(R.string.tmdb_source_policy))
                                info(label(R.string.lan_web_credentials_tv))
                            }
                            "policy" -> {
                                require(s.kind in setOf(SourceKind.XTREAM, SourceKind.STALKER) && (s.loadMovies || s.loadSeries))
                                heading(s.name + " · TMDB")
                                val p = graph.tmdb.sourcePolicies.first()[s.id] ?: TmdbEnrichmentPolicy()
                                flag(label(R.string.tmdb_enable), "enabled", p.enabled)
                                TmdbField.entries.filter { it != TmdbField.EPISODE_STILL || s.loadSeries }.forEach { field ->
                                    enums(field.name, field.name, p.configuredMode(field), TmdbFieldMode.entries)
                                }
                            }
                            "groups" -> {
                                val kind = choice(parts[2], MediaKind.entries)
                                val index = parts[3].toInt()
                                val rows = groups(s, kind)
                                val p = policy(s.id, kind)
                                heading(s.name + " · " + kindLabel(kind))
                                link("source/${s.id}", s.name)
                                if (rows.isNotEmpty()) {
                                    flag(label(R.string.playlist_show_new_groups), "new", p.showNew)
                                    flag(label(R.string.playlist_group_sort), "alphabetical", p.alphabetical)
                                    field(label(R.string.ui_groups), "all", "none", listOf("none" to "—",
                                        "show" to label(R.string.playlist_show_all_groups),
                                        "hide" to label(R.string.playlist_hide_all_groups)))
                                }
                                val blocks = rows.mapNotNull { GroupPrefix.code(it.name) }.distinct().sorted()
                                if (index == 0) blocks.forEach { code -> flag(code, "block:$code", p.prefixEnabled(code)) }
                                val sorted = if (p.alphabetical) rows.sortedBy { it.name.lowercase(java.util.Locale.ROOT) } else rows
                                sorted.drop(index * 100).take(100).forEach { row ->
                                    val code = GroupPrefix.code(row.name)
                                    if (code == null || p.prefixEnabled(code)) flag(row.name, "group:${row.id}", p.visible(row.id))
                                    else info(row.name + " · " + label(R.string.source_disabled))
                                }
                                if (rows.isEmpty()) info(label(R.string.lan_web_no_groups))
                                if (index > 0) link("groups/${s.id}/${kind.name}/${index-1}", "←")
                                if ((index + 1) * 100 < rows.size) link("groups/${s.id}/${kind.name}/${index+1}", "→")
                            }
                        }
                    }
                }
            }.toString()
        }
    }

    override fun update(section: String, fields: Map<String, String>): Boolean = runBlocking(scope.coroutineContext) {
        withTimeout(7000L) {
            require(validRoute(section) && fields.keys == setOf("field", "value"))
            val field = fields.getValue("field")
            val value = fields.getValue("value")
            require(field.length <= 160 && value.length <= 160)
            when (section) {
                "playback" -> updatePlayback(field, value)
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
                    else -> errorValue()
                }
                "tmdb" -> when(field) {
                    "enabled" -> { require(graph.tmdb.preferences.first().hasToken); graph.tmdb.setEnabled(boolean(value)) }
                    "language" -> graph.tmdb.setLanguage(choice(value, TmdbLanguage.entries))
                    else -> errorValue()
                }
                "remote" -> {
                    val parts = field.split(':')
                    require(parts.size == 2)
                    val button = choice(parts[0], RemoteButton.entries)
                    val gesture = choice(parts[1], RemoteGesture.entries)
                    val action = choice(value, RemoteBindingAction.entries)
                    settings.updatePlayback { it.withRemoteAction(button, gesture,
                        action.takeUnless { gesture != RemoteGesture.SINGLE && it == RemoteBindingAction.NONE }) }
                }
                "diagnostics" -> { require(field == "logging"); settings.setDiagnosticsEnabled(boolean(value)) }
                else -> {
                    val parts = parts(section)
                    require(parts.size >= 2)
                    val s = source(parts[1])
                    when(parts[0]) {
                        "source" -> when(field) {
                            "name" -> graph.sources.rename(s.id, SourceInput.name(value))
                            "enabled" -> graph.sources.setEnabled(s.id, boolean(value))
                            "archive" -> { require(s.loadLive); settings.setArchiveEnabled(s.id, boolean(value)) }
                            "logo" -> { require(s.loadLive); settings.setPlaylistLogo(s.id,
                                if (value == "GLOBAL") null else choice(value, ChannelLogoSource.entries)) }
                            "guideMode" -> {
                                require(s.loadLive && s.kind != SourceKind.VPORTAL)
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
                                require(s.loadLive && s.kind != SourceKind.VPORTAL && field.startsWith("guide:"))
                                val key = field.removePrefix("guide:")
                                val available = settings.guideFeeds.first().map(::epgFeedScope).toSet()
                                require(key in available)
                                val current = settings.playlistGuideSelections.first()[s.id].orEmpty().intersect(available)
                                settings.setPlaylistGuide(s.id, if (boolean(value)) current + key else current - key)
                            }
                        }
                        "policy" -> {
                            require(s.kind in setOf(SourceKind.XTREAM, SourceKind.STALKER) && (s.loadMovies || s.loadSeries))
                            if (field == "enabled") graph.tmdb.updateSourcePolicy(s.id) { it.copy(enabled = boolean(value)) }
                            else {
                                val key = choice(field, TmdbField.entries)
                                require(key != TmdbField.EPISODE_STILL || s.loadSeries)
                                val mode = choice(value, TmdbFieldMode.entries)
                                graph.tmdb.updateSourcePolicy(s.id) { it.copy(modes = it.modes + (key to mode)) }
                            }
                        }
                        "groups" -> {
                            val kind = choice(parts[2], MediaKind.entries)
                            val rows = groups(s, kind)
                            val enabled = if (field == "all") false else boolean(value)
                            when {
                                field == "all" -> {
                                    require(rows.isNotEmpty() && value in setOf("none", "show", "hide"))
                                    if (value != "none") editGroups(s.id, kind) { it.setAll(rows.map(Group::id), value == "show") }
                                }
                                field == "new" -> { require(rows.isNotEmpty()); editGroups(s.id, kind) { it.setShowNew(rows.map(Group::id), enabled) } }
                                field == "alphabetical" -> editGroups(s.id, kind) { it.copy(alphabetical = enabled) }
                                field.startsWith("block:") -> {
                                    val code = field.removePrefix("block:")
                                    require(rows.any { GroupPrefix.code(it.name) == code })
                                    editGroups(s.id, kind) { it.setPrefix(code, enabled) }
                                }
                                field.startsWith("group:") -> {
                                    val id = field.removePrefix("group:")
                                    require(rows.any { it.id == id })
                                    editGroups(s.id, kind) { it.setVisible(id, enabled) }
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
            "previewDelay" -> settings.updateAppearance { it.copy(previewDelayMs = number(value, listOf(1000, 1500, 2000))) }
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
