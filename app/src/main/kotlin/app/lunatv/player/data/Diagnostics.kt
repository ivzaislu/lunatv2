package app.lunatv.player.data

import android.util.Log

/** Closed event vocabulary and numeric metrics only; never log raw exceptions, URLs or credentials. */
internal enum class DiagnosticEvent {
    IMPORT_START, IMPORT_PROGRESS, IMPORT_PUBLISH, IMPORT_DONE, IMPORT_FAILED, IMPORT_CANCELED,
    INDEX_START, INDEX_DONE, INDEX_FAILED, INDEX_CANCELED, RESOLVE_DONE, RESOLVE_FAILED,
    CHECK_START, CHECK_DONE, CHECK_FAILED, CHECK_CANCELED
}
internal enum class DiagnosticField { OPERATION, ENTRIES, BYTES, ELAPSED_MS, CRYPTO_MS, STORAGE_MS, HTTP_CODE, ERROR_CODE }
internal class DiagnosticLogger(private val sink: (String) -> Unit) {
    @Volatile var enabled = false
    fun event(event: DiagnosticEvent, vararg fields: Pair<DiagnosticField, Long>) {
        if (!enabled) return
        val message = buildString {
            append(event.name)
            fields.forEach { (key, value) -> append(' '); append(key.name); append('='); append(value) }
        }
        sink(message)
    }
}
internal val Diagnostics = DiagnosticLogger { Log.i("LunaDiagnostics", it) }
