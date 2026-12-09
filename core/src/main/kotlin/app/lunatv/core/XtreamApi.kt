package app.lunatv.core

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException
import okio.ForwardingSource
import okio.Buffer
import okio.buffer
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/** API responses never supply the destination of credential-bearing playback requests. */
class XtreamApi(connection: Connection) {
    private val saved = SourceInput.validate(SourceKind.XTREAM, connection)
    private val api: HttpUrl = saved.endpoint.toHttpUrlOrNull()!!.let { url ->
        require(url.query == null) { "Use the server address without query parameters" }
        val builder = url.newBuilder()
        when (url.pathSegments.last()) {
            "player_api.php" -> Unit
            "get.php", "" -> builder.setPathSegment(url.pathSegments.lastIndex, "player_api.php")
            else -> builder.addPathSegment("player_api.php")
        }
        builder.build()
    }

    init { require(saved.userAgent.all { it.code in 32..126 }) }

    class Access(val allowedFormats: Set<String>) {
        override fun toString() = "XtreamAccess(redacted)"
    }

    suspend fun validateAccess(): Access = request(null) { reader ->
        var access: Access? = null
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "user_info" -> {
                    if (access != null) invalid()
                    access = readAccess(reader)
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
        access ?: invalid()
    }

    suspend fun categories(kind: MediaKind): List<Category> {
        val action = when (kind) {
            MediaKind.LIVE -> "get_live_categories"
            MediaKind.MOVIE -> "get_vod_categories"
            MediaKind.SERIES -> "get_series_categories"
            MediaKind.EPISODE -> throw ProviderException(ProviderFailure.UNSUPPORTED)
        }
        return request(action) { reader ->
            val rows = LinkedHashMap<String, Category>()
            reader.beginArray()
            while (reader.hasNext()) {
                if (rows.size >= MAX_CATEGORIES) invalid()
                var id: String? = null
                var name: String? = null
                var parent: String? = null
                reader.beginObject()
                while (reader.hasNext()) when (reader.nextName()) {
                    "category_id" -> id = scalar(reader)
                    "category_name" -> name = scalar(reader)
                    "parent_id" -> parent = scalar(reader)
                    else -> reader.skipValue()
                }
                reader.endObject()
                val categoryId = validId(id) ?: invalid()
                val title = name?.trim()?.takeIf {
                    it.isNotEmpty() && it.length <= 512 && it.none(Char::isISOControl)
                } ?: invalid()
                val parentId = parent?.takeUnless { it.isBlank() || it == "0" }?.let { validId(it) ?: invalid() }
                val category = Category(categoryId, title, parentId)
                if (rows.put(categoryId, category) != null) invalid()
            }
            reader.endArray()
            rows.values.toList()
        }
    }

    class LiveChannel(val id: String, val title: String, val categoryId: String?,
                      val number: String?, val epgId: String?, val logo: String?, val archiveDays: Int?) {
        override fun toString() = "XtreamLiveChannel(redacted)"
    }

    /** Respect explicit format and advertised formats. AUTO prefers TS when both are available. */
    fun liveExtension(access: Access): String {
        val requested = when (saved.liveFormat) { "TS" -> "ts"; "HLS" -> "m3u8"; else -> null }
        if (requested != null) {
            if (access.allowedFormats.isNotEmpty() && requested !in access.allowedFormats)
                throw ProviderException(ProviderFailure.UNSUPPORTED)
            return requested
        }
        return if ("m3u8" in access.allowedFormats && "ts" !in access.allowedFormats) "m3u8" else "ts"
    }

    /** The panel may return arbitrary direct_source values. Ignore them. */
    fun liveStream(id: String, extension: String): PlayableStream {
        require(validId(id) != null && extension in setOf("ts", "m3u8"))
        require(saved.username !in setOf(".", "..") && saved.password !in setOf(".", ".."))
        val url = api.newBuilder().removePathSegment(api.pathSegments.lastIndex)
            .addPathSegment("live").addPathSegment(saved.username).addPathSegment(saved.password)
            .addPathSegment("$id.$extension").build()
        return PlayableStream(url.toString(),
            if (saved.userAgent.isBlank()) emptyMap() else mapOf("User-Agent" to saved.userAgent))
    }

    /** Automatic XMLTV address is generated only when needed, never persisted. */
    fun xmltvUrl(): String = api.newBuilder()
        .setPathSegment(api.pathSegments.lastIndex, "xmltv.php")
        .addQueryParameter("username", saved.username)
        .addQueryParameter("password", saved.password).build().toString()

    fun archiveStream(locator: String, days: Int?, startMs: Long, endMs: Long,
                      nowMs: Long, shift: Int, offsetMs: Long): ResolvedArchiveSegment {
        val result = archiveCheck(locator, days, startMs, endMs, nowMs, shift, offsetMs)
            as? CatchupResult.Ready ?: throw ProviderException(ProviderFailure.UNSUPPORTED)
        val route = result.url.toHttpUrlOrNull()?.pathSegments ?: error("Invalid archive route")
        require(route.size == 6 && route.first() == "timeshift")
        require(saved.username !in setOf(".", "..") && saved.password !in setOf(".", ".."))
        val url = api.newBuilder().removePathSegment(api.pathSegments.lastIndex)
            .addPathSegment("timeshift").addPathSegment(saved.username).addPathSegment(saved.password)
            .addPathSegment(route[3]).addPathSegment(route[4]).addPathSegment(route[5]).build()
        return ResolvedArchiveSegment(PlayableStream(url.toString(),
            if (saved.userAgent.isBlank()) emptyMap() else mapOf("User-Agent" to saved.userAgent)),
            result.serverSeek, result.serverSeekStepMs)
    }

    suspend fun liveChannels(): List<LiveChannel> = request("get_live_streams", MAX_LIVE_BYTES) { reader ->
        val rows = ArrayList<LiveChannel>()
        val ids = HashSet<String>()
        reader.beginArray()
        while (reader.hasNext()) {
            if (rows.size >= 100_000) invalid()
            var id: String? = null
            var name: String? = null
            var category: String? = null
            var number: String? = null
            var epg: String? = null
            var logo: String? = null
            var archive: String? = null
            var days: String? = null
            reader.beginObject()
            while (reader.hasNext()) when (reader.nextName()) {
                "stream_id" -> id = scalar(reader)
                "name" -> name = scalar(reader)
                "category_id" -> category = scalar(reader)
                "num" -> number = scalar(reader)
                "epg_channel_id" -> epg = scalar(reader)
                "stream_icon" -> logo = scalar(reader)
                "tv_archive" -> archive = scalar(reader)
                "tv_archive_duration" -> days = scalar(reader)
                else -> reader.skipValue()
            }
            reader.endObject()
            val streamId = validId(id) ?: invalid()
            if (!ids.add(streamId)) invalid()
            val title = name?.trim()?.takeIf {
                it.isNotEmpty() && it.length <= 512 && it.none(Char::isISOControl)
            } ?: invalid()
            val epgId = epg?.trim()?.takeIf { it.isNotEmpty() && it != "null" &&
                it.length <= 512 && it.none(Char::isISOControl) }
            val safeLogo = logo?.trim()?.takeIf { it.isNotEmpty() && it != "null" &&
                it.length <= 8192 && it.none(Char::isISOControl) }
                ?.let { api.resolve(it) }?.toString()?.let(ArtworkPolicy::url)?.takeIf { value ->
                val url = value.toHttpUrlOrNull() ?: return@takeIf false
                // Avoid persisting logos containing the saved credential pair.
                val parts = url.pathSegments + (0 until url.querySize).mapNotNull { url.queryParameterValue(it) }
                !(saved.username in parts || saved.password in parts ||
                    url.queryParameterNames.any { it.equals("username", true) || it.equals("password", true) })
            }
            val archiveDays = if (archive in setOf("1", "true")) days?.toIntOrNull()?.takeIf { it in 1..365 } else null
            rows.add(LiveChannel(streamId, title, validId(category), validId(number), epgId, safeLogo, archiveDays))
        }
        reader.endArray()
        rows
    }

    class Movie(val id: String, val name: String, val category: String?, val metadata: VodMetadata,
                val extension: String?) {
        fun item(sourceId: String) = VodItem(VodKey(sourceId, MediaKind.MOVIE, id), name, metadata, categoryId = category)
        override fun toString() = "XtreamMovie(redacted)"
    }

    private fun clean(value: String?, limit: Int): String? = value?.trim()?.takeIf {
        it.isNotEmpty() && it != "null" && it.length <= limit && it.none { c -> c.isISOControl() && c !in "\n\r\t" }
    }
    private fun movieArtwork(value: String?): String? = ArtworkPolicy.url(value)?.takeIf {
        val url = it.toHttpUrlOrNull() ?: return@takeIf false
        val parts = url.pathSegments + (0 until url.querySize).mapNotNull { i -> url.queryParameterValue(i) }
        saved.username !in parts && saved.password !in parts &&
            url.queryParameterNames.none { n -> n.equals("username", true) || n.equals("password", true) }
    }
    private fun extension(value: String?) = value?.lowercase(java.util.Locale.ROOT)?.takeIf { it in MOVIE_EXTENSIONS }
    private fun year(value: String?): Int? = value?.take(4)?.toIntOrNull()?.takeIf { it in 1800..2200 }

    suspend fun movies(categoryId: String? = null): List<Movie> {
        require(categoryId == null || validId(categoryId) == categoryId)
        return request("get_vod_streams", MAX_LIVE_BYTES,
            categoryId?.let { mapOf("category_id" to it) }.orEmpty()) { reader ->
        val rows = ArrayList<Movie>()
        val ids = HashSet<String>()
        reader.beginArray()
        while (reader.hasNext()) {
            if (rows.size >= 100_000) invalid()
            var id: String? = null
            var name: String? = null
            var category: String? = null
            var poster: String? = null
            var overview: String? = null
            var rating: Double? = null
            var releaseYear: Int? = null
            var explicitYear: Int? = null
            var ext: String? = null
            var tmdb: Long? = null
            var imdb: String? = null
            reader.beginObject()
            while (reader.hasNext()) when (reader.nextName()) {
                "stream_id" -> id = scalar(reader)
                "name" -> name = scalar(reader)
                "category_id" -> category = scalar(reader)
                "stream_icon" -> poster = scalar(reader)
                "plot" -> overview = scalar(reader)
                "rating" -> rating = scalar(reader)?.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..10.0 }
                "year" -> explicitYear = year(scalar(reader))
                "release_date", "releasedate" -> releaseYear = year(scalar(reader))
                "container_extension" -> ext = extension(scalar(reader))
                "tmdb", "tmdb_id" -> tmdb = externalTmdb(scalar(reader))
                "imdb_id", "imdb" -> imdb = externalImdb(scalar(reader))
                else -> reader.skipValue()
            }
            reader.endObject()
            val streamId = validId(id) ?: invalid()
            if (!ids.add(streamId)) invalid()
            val title = clean(name, 512)?.takeIf { it.none(Char::isISOControl) } ?: invalid()
            // Some panels ignore category_id. Do not silently filter a full
            // response and present it as a correctly scoped server catalogue.
            if (categoryId != null && validId(category) != categoryId) invalid()
            rows.add(Movie(streamId, title, validId(category),
                VodMetadata(overview = clean(overview, 4096), year = explicitYear ?: releaseYear,
                    rating = rating, poster = movieArtwork(poster),
                    externalIds = externalIds(MetadataKind.MOVIE, tmdb, imdb)), ext))
        }
        reader.endArray()
        rows
        }
    }

    /** Fetch the actual movie record; ignore direct_source and never guess a container. */
    suspend fun movieInfo(id: String): Movie {
        require(validId(id) != null)
        return request("get_vod_info", MAX_BYTES, mapOf("vod_id" to id)) { reader ->
            var found: String? = null
            var title: String? = null
            var category: String? = null
            var ext: String? = null
            var poster: String? = null
            var backdrop: String? = null
            var plot: String? = null
            var infoTitle: String? = null
            var releaseYear: Int? = null
            var rating: Double? = null
            var genre: String? = null
            var cast: String? = null
            var director: String? = null
            var runtime: Int? = null
            var tmdb: Long? = null
            var imdb: String? = null
            var dataTmdb: Long? = null
            var dataImdb: String? = null
            reader.beginObject()
            while (reader.hasNext()) when (reader.nextName()) {
                "movie_data" -> {
                    reader.beginObject()
                    while (reader.hasNext()) when (reader.nextName()) {
                        "stream_id" -> found = scalar(reader)
                        "name" -> title = scalar(reader)
                        "category_id" -> category = scalar(reader)
                        "container_extension" -> ext = extension(scalar(reader))
                        "tmdb", "tmdb_id" -> dataTmdb = externalTmdb(scalar(reader))
                        "imdb_id", "imdb" -> dataImdb = externalImdb(scalar(reader))
                        else -> reader.skipValue()
                    }
                    reader.endObject()
                }
                "info" -> {
                    if (reader.peek() == JsonToken.NULL) reader.nextNull()
                    else {
                        reader.beginObject()
                        while (reader.hasNext()) when (reader.nextName()) {
                            "name", "title" -> infoTitle = scalar(reader)
                            "tmdb", "tmdb_id" -> tmdb = externalTmdb(scalar(reader))
                            "imdb_id", "imdb" -> imdb = externalImdb(scalar(reader))
                            "movie_image", "cover_big" -> poster = scalar(reader)
                            "plot", "description" -> plot = scalar(reader)
                            "releasedate", "release_date", "year" -> releaseYear = year(scalar(reader))
                            "rating" -> rating = scalar(reader)?.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..10.0 }
                            "genre" -> genre = scalar(reader)
                            "cast", "actors" -> cast = scalar(reader)
                            "director" -> director = scalar(reader)
                            "duration_secs" -> runtime = scalar(reader)?.toIntOrNull()?.takeIf { it in 60..86400 }?.div(60)
                            "backdrop_path" -> {
                                if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                    reader.beginArray()
                                    while (reader.hasNext()) {
                                        val value = scalar(reader)
                                        if (backdrop == null) backdrop = movieArtwork(value)
                                    }
                                    reader.endArray()
                                } else backdrop = movieArtwork(scalar(reader))
                            }
                            else -> reader.skipValue()
                        }
                        reader.endObject()
                    }
                }
                else -> reader.skipValue()
            }
            reader.endObject()
            if (found != id) invalid()
            val name = clean(title, 512)?.takeIf { it.none(Char::isISOControl) }
                ?: clean(infoTitle, 512)?.takeIf { it.none(Char::isISOControl) } ?: invalid()
            Movie(id, name, validId(category), VodMetadata(
                overview = clean(plot, 4096), year = releaseYear, runtimeMinutes = runtime,
                poster = movieArtwork(poster), backdrop = backdrop, genres = names(genre),
                rating = rating, cast = names(cast), directors = names(director),
                externalIds = externalIds(MetadataKind.MOVIE, tmdb, imdb)
                    ?: externalIds(MetadataKind.MOVIE, dataTmdb, dataImdb)), ext)
        }
    }

    fun movieStream(movie: Movie): PlayableStream {
        require(validId(movie.id) != null)
        val ext = extension(movie.extension) ?: throw ProviderException(ProviderFailure.UNSUPPORTED)
        require(saved.username !in setOf(".", "..") && saved.password !in setOf(".", ".."))
        val url = api.newBuilder().removePathSegment(api.pathSegments.lastIndex)
            .addPathSegment("movie").addPathSegment(saved.username).addPathSegment(saved.password)
            .addPathSegment("${movie.id}.$ext").build()
        return PlayableStream(url.toString(),
            if (saved.userAgent.isBlank()) emptyMap() else mapOf("User-Agent" to saved.userAgent))
    }

    class Series(val id: String, val name: String, val category: String?, val metadata: VodMetadata) {
        fun item(source: String) = VodItem(VodKey(source, MediaKind.SERIES, id), name, metadata, categoryId = category)
        override fun toString() = "XtreamSeries(redacted)"
    }

    class Episode(val seriesId: String, val id: String, val season: Int, val number: Int,
                  val title: String, val extension: String?, val metadata: VodMetadata) {
        // The parent series is part of the stable key: history can re-resolve
        // the episode after process death without persisting an URL.
        fun item(source: String) = VodItem(VodKey(source, MediaKind.EPISODE, "$seriesId:$id"), title,
            metadata, parentSeriesId = seriesId, season = season, episode = number)
        override fun toString() = "XtreamEpisode(redacted)"
    }

    class SeriesInfo(val series: Series, val episodes: List<Episode>) {
        override fun toString() = "XtreamSeriesInfo(redacted)"
    }

    private fun readSeries(reader: JsonReader, expectedId: String? = null): Series {
        var id: String? = null
        var name: String? = null
        var category: String? = null
        var poster: String? = null
        var plot: String? = null
        var backdrop: String? = null
        var rating: Double? = null
        var releaseYear: Int? = null
        var explicitYear: Int? = null
        var genre: String? = null
        var cast: String? = null
        var director: String? = null
        var tmdb: Long? = null
        var imdb: String? = null
        reader.beginObject()
        while (reader.hasNext()) when (reader.nextName()) {
            "series_id" -> id = scalar(reader)
            "name", "title" -> name = scalar(reader)
            "category_id" -> category = scalar(reader)
            "cover" -> poster = scalar(reader)
            "plot", "description" -> plot = scalar(reader)
            "year" -> explicitYear = year(scalar(reader))
            "releaseDate", "release_date", "releasedate" -> releaseYear = year(scalar(reader))
            "rating" -> rating = scalar(reader)?.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..10.0 }
            "genre" -> genre = scalar(reader)
            "cast" -> cast = scalar(reader)
            "director" -> director = scalar(reader)
            "tmdb", "tmdb_id" -> tmdb = externalTmdb(scalar(reader))
            "imdb_id", "imdb" -> imdb = externalImdb(scalar(reader))
            "backdrop_path" -> {
                if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                    reader.beginArray()
                    while (reader.hasNext()) {
                        val value = scalar(reader)
                        if (backdrop == null) backdrop = movieArtwork(value)
                    }
                    reader.endArray()
                } else backdrop = movieArtwork(scalar(reader))
            }
            else -> reader.skipValue()
        }
        reader.endObject()
        if (id != null && expectedId != null && id != expectedId) invalid()
        val key = validId(id ?: expectedId) ?: invalid()
        val title = clean(name, 512)?.takeIf { it.none(Char::isISOControl) } ?: invalid()
        return Series(key, title, validId(category), VodMetadata(overview = clean(plot, 4096),
            year = explicitYear ?: releaseYear, poster = movieArtwork(poster), backdrop = backdrop,
            rating = rating, genres = names(genre), cast = names(cast), directors = names(director),
            externalIds = externalIds(MetadataKind.TV, tmdb, imdb)))
    }

    suspend fun series(categoryId: String? = null): List<Series> {
        require(categoryId == null || validId(categoryId) == categoryId)
        return request("get_series", MAX_LIVE_BYTES,
            categoryId?.let { mapOf("category_id" to it) }.orEmpty()) { reader ->
        val rows = ArrayList<Series>()
        val ids = HashSet<String>()
        reader.beginArray()
        while (reader.hasNext()) {
            if (rows.size >= 100_000) invalid()
            val item = readSeries(reader)
            if (categoryId != null && item.category != categoryId) invalid()
            if (!ids.add(item.id)) invalid()
            rows.add(item)
        }
        reader.endArray()
        rows
        }
    }

    private fun names(value: String?) = clean(value, 4096)?.split(',')?.mapNotNull { clean(it, 128) }?.take(40).orEmpty()

    private fun readEpisode(reader: JsonReader, seriesId: String, season: Int): Episode {
        var id: String? = null
        var number: Int? = null
        var explicitSeason: Int? = null
        var name: String? = null
        var ext: String? = null
        var plot: String? = null
        var image: String? = null
        var runtime: Int? = null
        var releaseYear: Int? = null
        var rating: Double? = null
        var cast: String? = null
        var director: String? = null
        reader.beginObject()
        while (reader.hasNext()) when (reader.nextName()) {
            "id" -> id = scalar(reader)
            "episode_num" -> number = scalar(reader)?.toIntOrNull()
            "season" -> explicitSeason = scalar(reader)?.toIntOrNull() ?: invalid()
            "title" -> name = scalar(reader)
            "container_extension" -> ext = extension(scalar(reader))
            "info" -> {
                if (reader.peek() == JsonToken.NULL) reader.nextNull()
                else if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                    // Some panels use [] for absent episode metadata.
                    reader.beginArray()
                    if (reader.hasNext()) invalid()
                    reader.endArray()
                } else {
                    reader.beginObject()
                    while (reader.hasNext()) when (reader.nextName()) {
                        "plot" -> plot = scalar(reader)
                        "movie_image" -> image = scalar(reader)
                        "releasedate", "release_date", "air_date", "year" -> releaseYear = year(scalar(reader))
                        "rating" -> rating = scalar(reader)?.toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..10.0 }
                        "cast", "actors" -> cast = scalar(reader)
                        "director" -> director = scalar(reader)
                        "duration_secs" -> runtime = scalar(reader)?.toIntOrNull()?.takeIf { it in 60..86400 }?.div(60)
                        else -> reader.skipValue()
                    }
                    reader.endObject()
                }
            }
            else -> reader.skipValue()
        }
        reader.endObject()
        if (explicitSeason != null && explicitSeason != season) invalid()
        val key = validId(id) ?: invalid()
        val episode = number?.takeIf { it in 0..100_000 } ?: invalid()
        val title = clean(name, 512)?.takeIf { it.none(Char::isISOControl) } ?: invalid()
        return Episode(seriesId, key, season, episode, title, ext,
            VodMetadata(overview = clean(plot, 4096), backdrop = movieArtwork(image), runtimeMinutes = runtime,
                year = releaseYear, rating = rating, cast = names(cast), directors = names(director)))
    }

    suspend fun seriesInfo(id: String): SeriesInfo {
        require(validId(id) != null)
        return request("get_series_info", MAX_LIVE_BYTES, mapOf("series_id" to id)) { reader ->
            var series: Series? = null
            var episodesSeen = false
            val rows = ArrayList<Episode>()
            val ids = HashSet<String>()
            fun seasonRows(season: Int) {
                if (season !in 0..10_000) invalid()
                reader.beginArray()
                while (reader.hasNext()) {
                    if (rows.size >= 20_000) invalid()
                    val row = readEpisode(reader, id, season)
                    if (!ids.add(row.id)) invalid()
                    rows.add(row)
                }
                reader.endArray()
            }
            reader.beginObject()
            while (reader.hasNext()) when (reader.nextName()) {
                "info" -> {
                    if (series != null) invalid()
                    series = readSeries(reader, id)
                }
                "episodes" -> {
                    if (episodesSeen) invalid()
                    episodesSeen = true
                    if (reader.peek() == JsonToken.BEGIN_OBJECT) {
                        reader.beginObject()
                        val seasons = HashSet<Int>()
                        while (reader.hasNext()) {
                            val season = reader.nextName().toIntOrNull() ?: invalid()
                            if (!seasons.add(season)) invalid()
                            seasonRows(season)
                        }
                        reader.endObject()
                    } else {
                        // PHP panels may emit a sequential array of season arrays.
                        reader.beginArray()
                        var season = 0
                        while (reader.hasNext()) seasonRows(season++)
                        reader.endArray()
                    }
                }
                else -> reader.skipValue()
            }
            reader.endObject()
            if (!episodesSeen) invalid()
            SeriesInfo(series ?: invalid(), rows.sortedWith(compareBy<Episode> { it.season }.thenBy { it.number }))
        }
    }

    fun episodeStream(episode: Episode): PlayableStream {
        require(validId(episode.id) != null)
        val ext = extension(episode.extension) ?: throw ProviderException(ProviderFailure.UNSUPPORTED)
        require(saved.username !in setOf(".", "..") && saved.password !in setOf(".", ".."))
        val url = api.newBuilder().removePathSegment(api.pathSegments.lastIndex)
            .addPathSegment("series").addPathSegment(saved.username).addPathSegment(saved.password)
            .addPathSegment("${episode.id}.$ext").build()
        return PlayableStream(url.toString(),
            if (saved.userAgent.isBlank()) emptyMap() else mapOf("User-Agent" to saved.userAgent))
    }

    private fun externalTmdb(raw: String?): Long? = raw?.toLongOrNull()?.takeIf { it in 1..Int.MAX_VALUE.toLong() }
    private fun externalImdb(raw: String?): String? = raw?.takeIf { it.matches(Regex("tt[0-9]{7,12}")) }
    private fun externalIds(kind: MetadataKind, tmdb: Long?, imdb: String?): ExternalMediaIds? =
        if (tmdb == null && imdb == null) null else ExternalMediaIds(kind, tmdb, imdb)

    private fun readAccess(reader: JsonReader): Access {
        var auth: String? = null
        var status: String? = null
        val formats = linkedSetOf<String>()
        reader.beginObject()
        while (reader.hasNext()) when (reader.nextName()) {
            "auth" -> auth = scalar(reader)
            "status" -> status = scalar(reader)
            "allowed_output_formats" -> {
                if (reader.peek() == JsonToken.NULL) reader.nextNull()
                else {
                    reader.beginArray()
                    while (reader.hasNext()) {
                        val value = scalar(reader)
                        if (value == "ts" || value == "m3u8") formats.add(value)
                    }
                    reader.endArray()
                }
            }
            else -> reader.skipValue()
        }
        reader.endObject()
        when (auth) {
            "0", "false" -> throw ProviderException(ProviderFailure.AUTHENTICATION)
            "1", "true" -> Unit
            else -> invalid()
        }
        if (status != null && !status.equals("Active", ignoreCase = true))
            throw ProviderException(ProviderFailure.AUTHENTICATION)
        return Access(formats.toSet())
    }

    private fun scalar(reader: JsonReader): String? = when (reader.peek()) {
        JsonToken.STRING, JsonToken.NUMBER -> reader.nextString()
        JsonToken.BOOLEAN -> reader.nextBoolean().toString()
        JsonToken.NULL -> { reader.nextNull(); null }
        else -> invalid()
    }

    private fun validId(value: String?) = value?.takeIf { it.matches(ID) }
    private fun invalid(): Nothing = throw ProviderException(ProviderFailure.INVALID_RESPONSE)

    private suspend fun <T> request(action: String?, maxBytes: Long = MAX_BYTES,
                                    parameters: Map<String, String> = emptyMap(), parse: (JsonReader) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val url = api.newBuilder()
                .addQueryParameter("username", saved.username)
                .addQueryParameter("password", saved.password)
                .apply {
                    if (action != null) addQueryParameter("action", action)
                    parameters.forEach { (key, value) -> addQueryParameter(key, value) }
                }
                .build()
            val request = Request.Builder().url(url).header("Accept", "application/json")
                .header("User-Agent", saved.userAgent.ifBlank { "LunaTV" }).build()
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(ProviderException(ProviderFailure.NETWORK))
                }

                override fun onResponse(call: Call, response: Response) {
                    val result = try {
                        response.use {
                            when (it.code) {
                                401, 403 -> throw ProviderException(ProviderFailure.AUTHENTICATION)
                                429 -> throw ProviderException(ProviderFailure.RATE_LIMIT)
                                408, in 500..599 -> throw ProviderException(ProviderFailure.NETWORK)
                                200 -> Unit
                                else -> invalid()
                            }
                            val body = it.body ?: invalid()
                            val source = object : ForwardingSource(body.source()) {
                                private var received = 0L
                                override fun read(sink: Buffer, byteCount: Long): Long {
                                    if (call.isCanceled()) throw IOException("Request canceled")
                                    val count = super.read(sink, minOf(byteCount, maxBytes - received + 1L))
                                    if (count > 0) {
                                        received += count
                                        if (received > maxBytes) invalid()
                                    }
                                    return count
                                }
                            }.buffer()
                            JsonReader(source.inputStream().reader(Charsets.UTF_8)).use { reader ->
                                reader.strictness = Strictness.STRICT
                                val value = parse(reader)
                                if (reader.peek() != JsonToken.END_DOCUMENT) invalid()
                                value
                            }
                        }.let { Result.success(it) }
                    } catch (e: ProviderException) {
                        Result.failure(e)
                    } catch (_: com.google.gson.stream.MalformedJsonException) {
                        Result.failure(ProviderException(ProviderFailure.INVALID_RESPONSE))
                    } catch (_: java.io.EOFException) {
                        Result.failure(ProviderException(ProviderFailure.INCOMPLETE))
                    } catch (_: IOException) {
                        Result.failure(ProviderException(ProviderFailure.NETWORK))
                    } catch (_: Exception) {
                        Result.failure(ProviderException(ProviderFailure.INVALID_RESPONSE))
                    }
                    continuation.resumeWith(result)
                }
            })
        }

    override fun toString() = "XtreamApi(redacted)"

    companion object {
        private const val MAX_BYTES = 2L * 1024 * 1024
        private const val MAX_LIVE_BYTES = 32L * 1024 * 1024
        private const val MAX_CATEGORIES = 10_000
        private val ID = Regex("[0-9]{1,32}")
        private val MOVIE_EXTENSIONS = setOf("mp4", "mkv", "ts", "m3u8", "avi", "mov", "webm", "m4v", "mpeg", "mpg", "flv", "wmv", "3gp")
        private val LOCATOR = Regex("xtream:([0-9]{1,32}):(ts|m3u8)")

        /** Pure eligibility check: synthetic origin, no access to credentials. */
        fun archiveCheck(locator: String, days: Int?, startMs: Long, endMs: Long,
                         nowMs: Long, shift: Int, offsetMs: Long = 0L): CatchupResult {
            if (days == null || days == 0) return CatchupResult.Unavailable(CatchupUnavailable.NO_METADATA)
            val match = LOCATOR.matchEntire(locator)
                ?: return CatchupResult.Unavailable(CatchupUnavailable.INVALID_TEMPLATE)
            val stub = "https://xtream.invalid/live/u/p/${match.groupValues[1]}.${match.groupValues[2]}"
            return M3uCatchupResolver.resolve(stub, M3uCatchup("xc", null, days, null),
                startMs, endMs, nowMs, shift, offsetMs)
        }
        // Query credentials must never be forwarded to a redirected endpoint.
        private val http = OkHttpClient.Builder()
            .followRedirects(false).followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS).build()
    }
}
