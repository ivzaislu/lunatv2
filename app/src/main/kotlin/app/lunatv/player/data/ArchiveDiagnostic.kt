package app.lunatv.player.data

/** Redacted, shareable result of local archive metadata validation. */
internal enum class ArchiveDiagnostic {
    READY, NO_METADATA, UNKNOWN_DEPTH, OUTSIDE_WINDOW, NOT_FINISHED, UNSUPPORTED_MODE,
    INVALID_TEMPLATE, INVALID_TIME, UNSAFE_URL, SOURCE_CHANGED, READ_FAILED
}
