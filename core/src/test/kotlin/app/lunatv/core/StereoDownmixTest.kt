package app.lunatv.core

import org.junit.Assert.*
import org.junit.Test

class StereoDownmixTest {
    @Test fun matricesAreBoundedAndPreserveCenterAndSurround() {
        for (channels in 1..8) {
            val m = StereoDownmix.coefficients(channels)
            assertEquals(channels * 2, m.size)
            for (output in 0..1) {
                assertTrue((0 until channels).sumOf { m[it * 2 + output].toDouble() } <= 1.000001)
            }
        }
        val surround = StereoDownmix.coefficients(6)
        assertTrue(surround[4] > 0 && surround[5] > 0)
        assertTrue(surround[8] > 0 && surround[11] > 0)
        assertEquals(0f, surround[6], 0f)
        assertEquals(0f, surround[7], 0f)
        assertArrayEquals(floatArrayOf(1f, 0f, 0f, 1f), StereoDownmix.coefficients(2), 0f)
    }
}
