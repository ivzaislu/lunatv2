package app.lunatv.core

/** A resolved archive request and the template's local capability, not a server guarantee. */
class ResolvedArchiveSegment(val stream: PlayableStream, val serverSeek: Boolean, val serverSeekStepMs: Long = 1000L) {
    override fun toString() = "ResolvedArchiveSegment(redacted)"
}
