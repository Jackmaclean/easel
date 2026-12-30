package io.github.xororz.localdream

import io.github.xororz.localdream.data.EaselRecolor as R
import java.io.File
import javax.imageio.ImageIO
import org.junit.Assert.*
import org.junit.Test

class EaselRecolor238Test {
    private val C = io.github.xororz.localdream.service.EaselEdit.COLORS
    private fun a(s: String) = R.ask(s, C)
    @Test fun colourOnlyWordsAreUnderstood() {
        for ((s, w, c) in listOf(Triple("Make shirt green", "shirt", "green"), Triple("change her red dress to blue", "dress", "blue"), Triple("Turn the pants into black pants", "pants", "black"),
            Triple("make the shoes dark red please", "shoes", "dark red"), Triple("I want the jacket to be navy", "jacket", "navy"), Triple("color the man's hat yellow", "hat", "yellow"), Triple("make the shirt a green shirt", "shirt", "green"))) {
            val x = a(s); assertNotNull(s, x); assertEquals(s, w, x!!.word); assertEquals(s, c, x.colour) }
        assertEquals("left", a("make the left woman's shirt pink")!!.who); assertTrue(a("make the shirt plain green")!!.noPrint)
    }
    @Test fun everythingElseGoesToThePainter() {
        for (s in listOf("give her a green shirt", "make the shirt a green dress", "make the shirt green leather", "make the shirt green and white", "green shirt", "remove the green shirt", "make the shirt green with stripes", "make the car red", "make the shirt longer", "put her in a red gown", "make the shirt green and the pants red", "make the shirt see through"))
            assertNull(s, a(s))
    }
    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    @Test fun labRoundTrip() { val v = FloatArray(3); for (p in listOf(rgb(10, 20, 30), rgb(200, 30, 90), rgb(255, 255, 255), rgb(128, 128, 128))) { R.lab(p, v); val q = R.rgb(v[0], v[1], v[2]); for (s in listOf(16, 8, 0)) assertEquals((p shr s and 255).toFloat(), (q shr s and 255).toFloat(), 1.5f) } }
    @Test fun printStaysAndSurroundingsStay() {
        val w = 300; val h = 300; val lab = ByteArray(w * h); val px = IntArray(w * h)
        for (i in px.indices) { val x = i % w; val y = i / w; val on = x in 80..220 && y in 60..240; val dot = on && (x / 12 + y / 12) % 3 == 0
            lab[i] = if (on) 4 else if (x in 40..79) 14 else 0
            val f = 0.7f + 0.3f * kotlin.math.sin(x / 15f)      // folds
            px[i] = when { dot -> rgb(230, 150, 70); on -> rgb((30 * f).toInt(), (60 * f).toInt(), (150 * f).toInt()); x < 80 -> rgb(214, 160, 130); else -> rgb(32, 62, 150) } }   // the wall has the colour of the cloth
        val o = R.recolor(px, w, h, lab, setOf(4), 0x2E8B3A)!!
        val g = o.px[150 * w + 150 + 6]; var green = 0; var n = 0; var dots = 0; var moved = 0; var out = 0
        for (i in px.indices) { val x = i % w; val y = i / w; val p = o.px[i]
            if (lab[i].toInt() == 4) { if ((x / 12 + y / 12) % 3 == 0) { dots++; if (Math.abs((p shr 16 and 255) - 230) > 25) moved++ } else { n++; if ((p shr 8 and 255) > (p and 255) + 15) green++ } }
            else if (x !in 72..228 || y !in 52..248) if (p != px[i]) out++ }
        assertTrue("green ${green / n.toFloat()}", green > n * 0.95); assertTrue("print moved $moved of $dots", moved < dots * 0.05); assertEquals("outside untouched", 0, out); assertFalse(o.plain)
    }
    @Test fun theRealPhoto() {
        val f = File("/tmp/parse/photo.png"); org.junit.Assume.assumeTrue(f.exists()); val im = ImageIO.read(f); val lm = ImageIO.read(File("/tmp/parse/labels.png")); val w = im.width; val h = im.height
        val px = IntArray(w * h); im.getRGB(0, 0, w, h, px, 0, w); val lb = ByteArray(w * h) { lm.raster.getSample(it % w, it / w, 0).toByte() }
        for (s in listOf("make shirt green", "make the shirt plain green", "make the pants red", "make the shoes white", "make the shirt black", "make the shirt light pink")) {
            val k = a(s)!!; val t = System.nanoTime(); val o = R.recolor(px, w, h, lb, k.labels.first { c -> lb.count { it.toInt() in c } > 150 }, k.rgb, k.shade, k.noPrint)!!
            println("$s: ${(System.nanoTime() - t) / 1_000_000} ms, area ${o.area}, plain ${o.plain}")
            val r = java.awt.image.BufferedImage(w, h, 1); r.setRGB(0, 0, w, h, o.px, 0, w); ImageIO.write(r, "png", File("/tmp/parse/k_${s.replace(' ', '_')}.png")) }
    }
}
