package io.github.xororz.localdream

import io.github.xororz.localdream.data.EaselMaskOps as M
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A 200x200 scene: bark background, a person = black shirt (left) + skin forearm (middle, rows 80..120) + a fist.
 * The cast is dark grey on the forearm (x 100..150); the user's mask misses its thumb wrap (x 151..158, rows 85..95).
 */
class EaselMaskOpsTest {
    val w = 200; val h = 200
    fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    val bark = rgb(70, 62, 55); val shirt = rgb(22, 22, 26); val skin = rgb(171, 116, 107); val cast = rgb(48, 48, 54)
    val px = IntArray(w * h) { bark }
    val person = BooleanArray(w * h)
    val mask = BooleanArray(w * h)
    val castAll = BooleanArray(w * h)
    init {
        fun fill(x1: Int, y1: Int, x2: Int, y2: Int, c: Int, inPerson: Boolean = true) { for (y in y1..y2) for (x in x1..x2) { px[y * w + x] = c; if (inPerson) person[y * w + x] = true } }
        fill(10, 40, 70, 190, shirt)                      // shirt, big
        fill(71, 80, 170, 120, skin)                      // arm
        fill(171, 70, 190, 125, skin)                     // fist
        fill(100, 80, 150, 120, cast)                     // cast, touching nothing black
        fill(151, 85, 158, 95, cast)                      // thumb wrap
        // some texture in the cast (folds)
        for (y in 80..120 step 4) for (x in 100..150) px[y * w + x] = rgb(62, 60, 66)
        for (y in 80..120) for (x in 100..150) mask[y * w + x] = true
        for (y in 80..120) for (x in 100..150) castAll[y * w + x] = true
        for (y in 85..95) for (x in 151..158) castAll[y * w + x] = true
    }

    @Test fun growCatchesThumbWrapNotShirtNotBark() {
        val t = M.thingColor(px, mask)!!
        val g = M.growLike(px, w, h, mask, person, t)
        // the whole thumb wrap is in
        for (y in 85..95) for (x in 151..158) assertTrue("wrap $x,$y", g[y * w + x])
        // shirt, fist skin and bark are not
        assertTrue(!g[100 * w + 40]); assertTrue(!g[100 * w + 180]); assertTrue(!g[30 * w + 120])
        // it grew only by about the wrap (plus a 1 px seam)
        val extra = g.count { it } - mask.count { it }
        assertTrue("extra $extra", extra in 88..140)
    }

    @Test fun shirtTouchingTheThingIsNotTaken() {
        // move the cast so it touches the black shirt: the shirt is one big piece of similar color
        val p2 = px.copyOf(); val m2 = BooleanArray(w * h)
        for (y in 80..120) for (x in 71..110) { p2[y * w + x] = cast; m2[y * w + x] = true }
        val t = M.thingColor(p2, m2)!!
        val g = M.growLike(p2, w, h, m2, person, t)
        assertTrue(!g[100 * w + 40]); assertTrue(!g[150 * w + 60])
        assertTrue(g.count { it } - m2.count { it } < 120)
    }

    @Test fun keepSkinKeepsTheFist() {
        val t = M.thingColor(px, mask)!!
        val g = M.growLike(px, w, h, mask, person, t)
        val k = M.keepSkin(px, w, h, g, person)
        assertTrue(k[100 * w + 185]); assertTrue(k[100 * w + 80])
        assertTrue(!k[100 * w + 120]); assertTrue(!k[100 * w + 40]); assertTrue(!k[30 * w + 120])
    }

    @Test fun leftoverFindsAMissedPatchOnly() {
        val t = M.thingColor(px, mask)!!
        val g = M.growLike(px, w, h, mask, person, t)
        // a good result: all skin
        val good = px.copyOf(); for (i in good.indices) if (g[i]) good[i] = skin
        assertNull(M.leftover(px, good, w, h, g, person, t))
        // a few shadow pixels are normal
        val shade = good.copyOf(); for (x in 110..125) shade[100 * w + x] = cast
        assertNull(M.leftover(px, shade, w, h, g, person, t))
        // a 10x10 patch of cast left: found, and only around there
        val bad = good.copyOf(); for (y in 85..94) for (x in 140..149) bad[y * w + x] = cast
        val lo = M.leftover(px, bad, w, h, g, person, t)
        assertNotNull(lo); assertTrue(lo!![90 * w + 145]); assertTrue(!lo[115 * w + 105])
    }

    @Test fun capOutsideKeepsPersonSoftAndTrimsBackground() {
        val soft = IntArray(4) { rgb(200, 200, 200) }; val small = IntArray(4) { rgb(30, 30, 30) }
        val out = M.capOutside(soft, small, booleanArrayOf(true, false, true, false))
        assertEquals(200, out[0] shr 16 and 255); assertEquals(30, out[1] shr 16 and 255)
    }

    @Test fun extendGoesDownOnly() {
        val m = BooleanArray(w * h); for (y in 20..40) for (x in 50..60) m[y * w + x] = true
        val e = M.extend(m, w, h, down = 30, side = 0)
        assertTrue(e[70 * w + 55]); assertTrue(!e[71 * w + 55]); assertTrue(!e[10 * w + 55]); assertTrue(!e[50 * w + 70])
    }
    @Test fun shadowUnderAThing() {
        val p2 = IntArray(w * h) { rgb(150, 150, 140) }          // light ground
        val m = BooleanArray(w * h)
        for (y in 60..140) for (x in 90..110) { p2[y * w + x] = rgb(200, 30, 30); m[y * w + x] = true }     // a red post
        for (y in 130..150) for (x in 111..150) p2[y * w + x] = rgb(80, 80, 75)                           // its shadow to the right
        for (y in 10..30) for (x in 150..190) p2[y * w + x] = rgb(70, 70, 70)                             // a dark thing far away
        val sh = M.shadow(p2, w, h, m)
        assertTrue(sh[140 * w + 125]); assertTrue(!sh[20 * w + 170]); assertTrue(!sh[100 * w + 60])
    }
    @Test fun noShadowNoAdd() {
        val p2 = IntArray(w * h) { rgb(150, 150, 140) }
        val m = BooleanArray(w * h); for (y in 60..140) for (x in 90..110) { p2[y * w + x] = rgb(200, 30, 30); m[y * w + x] = true }
        assertEquals(0, M.shadow(p2, w, h, m).count { it })
    }

    @Test fun liquifyThinnerAndFatter() {
        val W2 = 200; val H2 = 120
        val bg = rgb(20, 120, 20); val body = rgb(200, 50, 50)
        val p2 = IntArray(W2 * H2) { bg }; val pm = BooleanArray(W2 * H2)
        for (y in 0 until H2) for (x in 80..119) { p2[y * W2 + x] = body; pm[y * W2 + x] = true }   // 40 px wide
        fun width(a: IntArray, y: Int) = (0 until W2).count { a[y * W2 + it] shr 16 and 255 > 150 }
        val thin = M.liquify(p2, W2, H2, pm, 0.8f, 20)
        assertTrue("thin ${width(thin, 80)}", width(thin, 80) in 30..34)
        assertEquals(40, width(thin, 5))                                   // above yStart: untouched (face)
        assertEquals(bg, thin[80 * W2 + 5])                                // far background untouched
        val fat = M.liquify(p2, W2, H2, pm, 1.2f, 20)
        assertTrue("fat ${width(fat, 80)}", width(fat, 80) in 46..50)
    }
}
