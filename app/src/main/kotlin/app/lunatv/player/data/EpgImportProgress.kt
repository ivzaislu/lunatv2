package app.lunatv.player.data

internal enum class EpgImportStage { CONNECTING, DOWNLOADING, PARSING, PUBLISHING, DONE, FAILED, CANCELED }
internal data class EpgImportProgress(
    val operation: Long, val stage: EpgImportStage,
    val feed: Int = 0, val feeds: Int = 0,
    val bytes: Long = 0, val totalBytes: Long = -1,
    val entries: Long = 0, val channels: Int = 0,
    val httpCode: Int = 0, val errorCode: Int = 0
)
