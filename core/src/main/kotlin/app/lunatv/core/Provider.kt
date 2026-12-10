package app.lunatv.core

enum class ProviderFailure { NETWORK, AUTHENTICATION, INVALID_RESPONSE, INCOMPLETE, UNSUPPORTED, RATE_LIMIT, STORAGE }
class ProviderException(val reason: ProviderFailure, val allowAutomaticRetry: Boolean = true) : Exception(reason.name)
data class Capabilities(val live: Boolean, val movies: Boolean, val series: Boolean, val serverSearch: Boolean = false)
data class Category(val id: String, val name: String, val parentId: String? = null)
class Media(
    val id: String,
    val kind: MediaKind,
    val title: String,
    val categoryId: String?,
    val artwork: String? = null,
    val description: String? = null,
    val seriesId: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
) {
    override fun toString() = "Media(redacted)"
}
class PlaybackLocator(val opaque: String) {
    override fun toString() = "PlaybackLocator(redacted)"
}
class CatalogEntry(val media: Media, val locator: PlaybackLocator?) {
    override fun toString() = "CatalogEntry(redacted)"
}
class PageCursor(val opaque: String) {
    override fun toString() = "PageCursor(redacted)"
}
data class CatalogPage(val entries: List<CatalogEntry>, val next: PageCursor?, val total: Long? = null)
class PlayableStream(val url: String, val headers: Map<String, String> = emptyMap(), val mimeType: String? = null,
                     val refreshableLink: Boolean = false) {
    override fun toString() = "PlayableStream(redacted)"
}

/** Connection-scoped provider. Network work is cancellable and off the main thread.
 * Null next means the provider has reached the end; failures must throw, not return an empty page.
 * Episode pages are scoped to a series ID; locators are resolved at play time.
 */
interface Provider {
    val capabilities: Capabilities
    suspend fun validateAccess()
    suspend fun categories(kind: MediaKind): List<Category>
    suspend fun page(kind: MediaKind, categoryId: String? = null, parentId: String? = null, cursor: PageCursor? = null): CatalogPage
    suspend fun resolve(locator: PlaybackLocator): PlayableStream
}
fun interface ProviderFactory {
    fun open(source: Source, connection: Connection): Provider
}
