package io.github.xororz.localdream

import io.github.xororz.localdream.data.EaselCloth as K
import io.github.xororz.localdream.data.EaselRecolor as R
import java.io.File
import javax.imageio.ImageIO
import org.junit.Assert.*
import org.junit.Test

class EaselCloth239Test {
    private val C = io.github.xororz.localdream.service.EaselEdit.COLORS
    private fun a(s: String) = K.ask(s, C)
    @Test fun looksAreUnderstood() {
        fun ck(s: String, pat: String?, mat: String?, base: String?, second: String?) { val x = a(s); assertNotNull(s, x); assertEquals(s, pat, x!!.look.pattern); assertEquals(s, mat, x.look.material); assertEquals(s, base?.let { C[it] }, x.look.base); assertEquals(s, second?.let { C[it] }, x.look.second) }
        ck("Make the shirt plaid", "plaid", null, null, null); ck("make the shirt red and white striped", "stripes", null, "red", "white"); ck("make the shirt white with red polka dots", "polka dots", null, "white", "red")
        ck("put black stripes on the shirt", "stripes", null, null, "black"); ck("make the jacket black leather", null, "leather", "black", null); ck("turn the red dress into blue satin", null, "satin", "blue", null)
        ck("make the pants camo", "camo", null, null, null); ck("make the shirt blue with vertical white stripes", "vertical stripes", null, "blue", "white"); ck("change the shirt to a floral print", "flowers", null, null, null)
        assertTrue(a("put my logo on the shirt")!!.picture); assertTrue(a("Add our company logo to the jacket")!!.picture)
    }
    @Test fun otherThingsAreNot() {
        for (s in listOf("make the shirt green", "make the shirt a leather jacket", "put her in a striped dress", "make the shirt lace", "make the shirt see through", "make the dress sheer silk", "remove the striped shirt", "make the wall striped", "make the shirt shorter with stripes", "put a hat on the man", "make her leather")) assertNull(s, a(s))
        assertNull(R.ask("turn the shirt into a green jacket", C)); assertNotNull(R.ask("turn the shirt into a green shirt", C))
    }
    @Test fun onlyClothChanges() {
        val w = 240; val h = 240; val lab = ByteArray(w * h); val px = IntArray(w * h) { val x = it % w; val y = it / w; if (x in 60..180 && y in 40..200) { lab[it] = 4; (0xFF shl 24) or 0x3060A0 } else (0xFF shl 24) or 0xD6A082 }
        val logo = K.Logo(IntArray(64) { (0xFF shl 24) or 0xFF0000 }, 8, 8)
        for (l in K.PATTERNS.map { K.Look(pattern = it) } + K.MATERIALS.map { K.Look(material = it) } + K.Look(logo = logo)) {
            val o = K.apply(px, w, h, lab, setOf(4), l, null)!!; var inside = 0
            for (i in px.indices) { val x = i % w; val y = i / w
                if (lab[i].toInt() != 0) { if (o[i] != px[i]) inside++ } else if (x !in 56..184 || y !in 36..204) assertEquals(px[i], o[i])
            }
            assertTrue("${l.pattern} ${l.material} $inside", inside > 1500 || l.material == "satin" /* flat light has no shine */)
        }
        val o = K.apply(px, w, h, lab, setOf(4), K.Look(logo = logo), null)!!; assertEquals("cloth away from the logo stays", px[190 * w + 70], o[190 * w + 70])
    }
    @Test fun backgroundOfALogoIsCut() {
        val w = 40; val px = IntArray(w * w) { val x = it % w - 20; val y = it / w - 20; val r = x * x + y * y; (0xFF shl 24) or (if (r in 50..200) 0x204080 else 0xFFFFFF) }
        assertTrue(K.plainBack(px, w, w))
        val o = K.cutBack(px, w, w); assertEquals(0, o[0] ushr 24); assertEquals(255, o[20 * w + 20] ushr 24); assertEquals(255, o[20 * w + 30] ushr 24)
    }
    @Test fun theRealPhoto() {
        val f = File("/tmp/parse/photo.png"); org.junit.Assume.assumeTrue(f.exists()); val im = ImageIO.read(f); val lm = ImageIO.read(File("/tmp/parse/labels.png")); val w = im.width; val h = im.height
        val px = IntArray(w * h); im.getRGB(0, 0, w, h, px, 0, w); val lb = ByteArray(w * h) { lm.raster.getSample(it % w, it / w, 0).toByte() }
        val z = floatArrayOf(0f, 0f, 0f)
        fun p(x: Int, y: Int): FloatArray { return floatArrayOf(x.toFloat(), y.toFloat(), 0.9f) }
        val kp = Array(17) { z }; kp[5] = p(420, 440); kp[6] = p(175, 440); kp[11] = p(360, 700); kp[12] = p(240, 700)
        val L = 200; val lg = java.awt.image.BufferedImage(L, L, 2); lg.createGraphics().apply { setRenderingHint(java.awt.RenderingHints.KEY_ANTIALIASING, java.awt.RenderingHints.VALUE_ANTIALIAS_ON); color = java.awt.Color(0xF4B400); fillOval(4, 4, 192, 192); color = java.awt.Color(0x1A3A6B); fillOval(24, 24, 152, 152); color = java.awt.Color.WHITE; font = java.awt.Font("SansSerif", 1, 90); drawString("T1", 45, 132) }
        val lp = IntArray(L * L); lg.getRGB(0, 0, L, L, lp, 0, L)
        val all = K.PATTERNS.map { it to K.Look(pattern = it) } + K.MATERIALS.map { it to K.Look(material = it) } + listOf("red satin" to K.Look(base = 0xC62828, material = "satin"), "black leather" to K.Look(base = 0x1A1A1A, material = "leather"), "white logo" to K.Look(base = 0xF2F2F2, logo = K.Logo(lp, L, L)), "logo" to K.Look(logo = K.Logo(lp, L, L)))
        val bw = 390; val bh = 460; val cols = 6; val sheet = java.awt.image.BufferedImage(bw * cols, bh * ((all.size + cols - 1) / cols), 1); val g = sheet.createGraphics()
        all.forEachIndexed { i, (n, l) -> val t = System.nanoTime(); val o = K.apply(px, w, h, lb, setOf(4), l, kp)!!; if (i == 0) println("one look: ${(System.nanoTime() - t) / 1_000_000} ms")
            val r = java.awt.image.BufferedImage(w, h, 1); r.setRGB(0, 0, w, h, o, 0, w); g.drawImage(r.getSubimage(90, 330, bw, bh), i % cols * bw, i / cols * bh, null); g.color = java.awt.Color.YELLOW; g.font = g.font.deriveFont(24f); g.drawString(n, i % cols * bw + 8, i / cols * bh + 26) }
        ImageIO.write(sheet, "png", File("/tmp/parse/sheet.png"))
    }
}
