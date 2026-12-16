package io.github.xororz.localdream

import io.github.xororz.localdream.data.EaselMaskOps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EaselFloodTest {
    private fun c(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    // the real colours of the test photo: white top, a strip of skin, pink pants with dark folds, grey wall each side
    private fun picture(w: Int, h: Int) = IntArray(w * h) { i ->
        val x = i % w; val y = i / w
        when {
            x < 10 || x >= w - 10 -> c(160, 160, 165)
            y < 30 -> c(212, 217, 237)
            y < 36 -> c(184, 126, 104)
            (x / 7) % 3 == 0 -> c(95, 38, 53)
            else -> c(164, 94, 113)
        }
    }
    @Test fun pantsByColour() {
        val w = 60; val h = 100; val px = picture(w, h)
        val m = EaselMaskOps.garmentFlood(px, w, h, listOf(30 to 80), BooleanArray(w * h) { it / w >= 20 })
        // every pants pixel, the dark folds too, from the waistband (row 36) down
        for (y in 36 until h) for (x in 10 until w - 10) assertTrue("pants $x,$y", m[y * w + x])
        // no skin, no top, no wall
        for (y in 0 until 36) for (x in 0 until w) assertTrue(!m[y * w + x])
        for (y in 0 until h) { assertTrue(!m[y * w + 2]); assertTrue(!m[y * w + w - 2]) }
    }
    @Test fun seedOnSkinIsSkipped() {
        val w = 60; val h = 100; val px = picture(w, h)
        assertEquals(0, EaselMaskOps.garmentFlood(px, w, h, listOf(30 to 33), BooleanArray(w * h) { true }).count { it })
    }
    @Test fun whiteTopByNearColour() {
        val w = 60; val h = 100; val px = picture(w, h)
        val m = EaselMaskOps.garmentFlood(px, w, h, listOf(30 to 10), BooleanArray(w * h) { true })
        assertTrue(m[5 * w + 30]); assertTrue(!m[33 * w + 30]); assertTrue(!m[60 * w + 30]); assertTrue(!m[50 * w + 2])
    }
    @Test fun pinkIsNotSkin() { assertTrue(!EaselMaskOps.skinLike(c(164, 94, 113))); assertTrue(EaselMaskOps.skinLike(c(184, 126, 104))) }
}
