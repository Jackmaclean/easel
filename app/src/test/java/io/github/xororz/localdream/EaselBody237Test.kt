package io.github.xororz.localdream

import io.github.xororz.localdream.data.EaselBody as B
import io.github.xororz.localdream.data.EaselMaskOps as M
import org.junit.Assert.*
import org.junit.Test

/** 2.37: clothes found by colour stay on the person, whatever is behind them. */
class EaselBody237Test {
    private val w = 400; private val h = 600
    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    private fun p(x: Int, y: Int) = floatArrayOf(x.toFloat(), y.toFloat(), 0.9f)
    /** Standing, front view, arms down. Torso 130 px. */
    private val kp = arrayOf(p(200, 90), p(208, 84), p(192, 84), p(215, 88), p(185, 88), p(238, 150), p(162, 150), p(250, 215), p(150, 215), p(255, 275), p(145, 275),
        p(224, 280), p(176, 280), p(226, 390), p(174, 390), p(226, 500), p(174, 500))
    /** A dress from the shoulders to the knees, wider to the hem. */
    private fun inDress(x: Int, y: Int) = y in 150..400 && Math.abs(x - 200) < (if (y < 230) 42 else 42 + (y - 230) * 40 / 170)
    private val body = B.shape(kp, w, h)!!
    private fun picture(cloth: Int, back: Int) = IntArray(w * h) { val x = it % w; val y = it / w
        when { inDress(x, y) -> cloth; body[it] -> rgb(214, 160, 130); else -> back } }
    private val dress = BooleanArray(w * h) { inDress(it % w, it / w) }
    private fun person(): BooleanArray { val b = B.shape(kp, w, h)!!; return BooleanArray(w * h) { b[it] || dress[it] } }
    private val seeds = listOf(200 to 200, 200 to 280, 200 to 335)

    private class R(val cover: Float, val extra: Float, val why: String)
    private fun run(px: IntArray, outline: BooleanArray): R {
        val wide = BooleanArray(w * h) { it / w >= 130 }
        val cl = seeds.mapNotNull { M.clothAt(px, w, h, it.first, it.second) }
        val good = B.fit(outline, kp, w, h, 520f)!!.good
        val l = B.clothesLimit(outline, good, B.shape(kp, w, h)!!, B.reach(kp, w, h, true, 520f)!!, wide, w, h, B.scale(kp)) { i -> cl.any { c -> c(px[i]) } }
        val f = M.garmentFlood(px, w, h, seeds, BooleanArray(w * h) { wide[it] && l.area[it] }, l.strict)
        val d = dress.count { it }.toFloat()
        println("${l.why}: covers ${f.indices.count { f[it] && dress[it] } / d}, extra ${f.indices.count { f[it] && !dress[it] } / d}")
        return R(f.indices.count { f[it] && dress[it] } / d, f.indices.count { f[it] && !dress[it] } / d, l.why)
    }
    private fun old(px: IntArray): Float { val f = M.garmentFlood(px, w, h, seeds, BooleanArray(w * h) { it / w >= 130 && it % w in 100..300 }); return f.count { it } / dress.count { it }.toFloat() }

    @Test fun sameColourBehindGoodOutline() {
        for ((c, b) in listOf(rgb(190, 30, 40) to rgb(172, 36, 48), rgb(30, 60, 170) to rgb(50, 80, 180), rgb(25, 25, 28) to rgb(35, 33, 36), rgb(235, 235, 235) to rgb(225, 225, 222), rgb(40, 120, 50) to rgb(50, 135, 60))) {
            val px = picture(c, b); val o = old(px); println("old way ${(o * 100).toInt()}%"); assertTrue("the old way spilled: $o", o > 1.5f)
            val r = run(px, person()); assertTrue("cover ${r.cover}", r.cover > 0.95f); assertTrue("extra ${r.extra}", r.extra < 0.15f) }
    }
    @Test fun sameColourBehindWeakOutline() {
        val weak = BooleanArray(w * h) { val x = it % w; val y = it / w; y in 60..120 && x in 170..230 }   // only the head
        assertFalse(B.fit(weak, kp, w, h, 520f)!!.good)
        val r = run(picture(rgb(190, 30, 40), rgb(172, 36, 48)), weak)
        assertTrue("cover ${r.cover}", r.cover > 0.75f); assertTrue("extra ${r.extra}", r.extra < 0.4f)
    }
    @Test fun otherColourBehindKeepsTheWholeDress() {
        val weak = BooleanArray(w * h) { val x = it % w; val y = it / w; y in 60..120 && x in 170..230 }
        for (o in listOf(person(), weak)) { val r = run(picture(rgb(190, 30, 40), rgb(120, 130, 125)), o); assertTrue("cover ${r.cover}", r.cover > 0.98f); assertTrue(r.extra < 0.02f) }
    }
    @Test fun outlineOnTheWallIsNotGood() {
        assertTrue(B.fit(person(), kp, w, h, 520f)!!.good)
        assertFalse(B.fit(BooleanArray(w * h) { true }, kp, w, h, 520f)!!.good)
        assertNull("no hips, no shape", B.shape(Array(17) { i -> if (i in 11..12) floatArrayOf(0f, 0f, 0f) else kp[i] }, w, h))
    }
    @Test fun sittingAndSideViewsKeepTheirSize() {
        val side = Array(17) { kp[it].copyOf() }; side[5][0] = 204f; side[6][0] = 198f; side[11][0] = 203f; side[12][0] = 199f
        assertTrue(B.scale(side) > 120f); assertTrue(B.shape(side, w, h)!!.count { it } > 15000)
        val far = B.reach(kp, w, h, true, 520f)!!; assertFalse(far[300 * w + 20]); assertFalse(far[300 * w + 390])
    }
}
