package app.lunatv.core

/** null = legacy playlist override/header; empty = header only; nonempty = ordered manual URLs. */
object GuideFeeds {
    const val MAX_URLS = 32
    fun validate(urls: List<String>): List<String> {
        require(urls.size <= MAX_URLS)
        val clean = urls.map { it.trim() }
        require(clean.all { it.length <= 8192 && PlaylistStreamPolicy.validUrl(it) })
        require(clean.distinct().size == clean.size)
        return clean
    }
    fun resolve(manual: List<String>?, legacy: String, header: List<String>): List<String> =
        if (manual != null && manual.isNotEmpty()) validate(manual)
        else if (manual == null && legacy.isNotBlank()) validate(listOf(legacy))
        else header.filter { it.length <= 8192 && PlaylistStreamPolicy.validUrl(it) }
            .distinct().take(MAX_URLS)
}
