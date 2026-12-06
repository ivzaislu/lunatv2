package app.lunatv.core

object PlaybackSpeedPolicy {
    val rates = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
    fun normalize(value: Float): Float = value.takeIf { it.isFinite() && it in rates } ?: 1f
    fun supported(kind: PlaybackKind, seekable: Boolean, durationMs: Long?, commandAvailable: Boolean): Boolean =
        (kind == PlaybackKind.VOD || kind == PlaybackKind.RECORDING) && seekable && (durationMs ?: 0L) > 0L && commandAvailable
    fun effective(value: Float, supported: Boolean): Float = if (supported) normalize(value) else 1f
    fun allowAfr(enabled: Boolean, actualSpeed: Float): Boolean = enabled && actualSpeed == 1f
}
