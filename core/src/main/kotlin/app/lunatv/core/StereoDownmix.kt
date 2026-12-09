package app.lunatv.core

/**
 * PCM channel positions follow Android's conventional channel order:
 * mono, FL/FR, FL/FR/FC, quad, 5.0, 5.1, 6.1, 7.1.
 * Keep center/dialogue and surrounds; omit LFE (not full-range).
 * Normalize each output column to avoid overload even for correlated signals.
 * No processing for an already-stereo source.
 */
object StereoDownmix {
    fun coefficients(channels: Int): FloatArray {
        val c = 0.70710677f
        val matrix = when (channels) {
            1 -> floatArrayOf(1f, 1f)
            2 -> floatArrayOf(1f, 0f, 0f, 1f)
            3 -> floatArrayOf(1f, 0f, 0f, 1f, c, c)
            4 -> floatArrayOf(1f, 0f, 0f, 1f, c, 0f, 0f, c)
            5 -> floatArrayOf(1f, 0f, 0f, 1f, c, c, c, 0f, 0f, c)
            6 -> floatArrayOf(1f, 0f, 0f, 1f, c, c, 0f, 0f, c, 0f, 0f, c)
            7 -> floatArrayOf(1f, 0f, 0f, 1f, c, c, 0f, 0f, c, c, c, 0f, 0f, c)
            8 -> floatArrayOf(1f, 0f, 0f, 1f, c, c, 0f, 0f, c, 0f, 0f, c, c, 0f, 0f, c)
            else -> throw IllegalArgumentException("Unsupported PCM layout: $channels")
        }
        for (out in 0..1) {
            var sum = 0f
            for (i in 0 until channels) sum += matrix[i * 2 + out]
            val scale = maxOf(1f, sum)
            for (i in 0 until channels) matrix[i * 2 + out] /= scale
        }
        return matrix
    }
}
