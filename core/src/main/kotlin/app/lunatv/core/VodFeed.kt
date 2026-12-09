package app.lunatv.core

/** Merge validated pages in provider order, with stable identities and cursor loop protection. */
data class VodFeed(val items: List<VodItem> = emptyList(), val next: PageCursor? = null,
    val total: Long? = null, val started: Boolean = false, val seen: Set<String> = emptySet()) {
    val hasMore get() = !started || next != null
    fun append(request: PageCursor?, page: VodPage, allowDuplicateContinuation: Boolean = false): VodFeed {
        require(hasMore && request == next)
        require(page.items.size <= 1000)
        val known = items.mapTo(HashSet()) { it.key }
        val added = page.items.filter { known.add(it.key) }
        val cursors = seen + listOfNotNull(request?.opaque)
        val continuation = page.next?.takeUnless { it.opaque in cursors || (added.isEmpty() && !allowDuplicateContinuation) }
        return VodFeed(items + added, continuation, page.total ?: total, true, cursors)
    }
}
