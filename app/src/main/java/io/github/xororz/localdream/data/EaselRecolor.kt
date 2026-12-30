package io.github.xororz.localdream.data

import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * 2.38: "make the shirt green" changes only the COLOUR of the cloth. Nothing is painted: every fold, shadow, seam and print stays, and so do
 * the arms, the neck and what is behind. On a printed cloth the ground colour changes and the print keeps its own colours.
 * Pure arrays (row by row, w*h), so it can be tested.
 */
object EaselRecolor {
    /** What to recolour. [labels] = the clothes labels it can be, best first (a "top" can be labelled as a dress when there is no top). */
    class Ask(val word: String, val labels: List<Set<Int>>, val colour: String, val rgb: Int, val shade: Float, val who: String, val noPrint: Boolean = false)

    private val TOP = listOf(setOf(4), setOf(7)); private val DRESS = listOf(setOf(7), setOf(4, 5)); private val SKIRT = listOf(setOf(5), setOf(7)); private val LEGS = listOf(setOf(6), setOf(5))
    internal val THINGS: Map<String, List<Set<Int>>> = buildMap {
        for (x in "shirt tshirt t-shirt tee top blouse sweater jumper hoodie jacket coat blazer cardigan vest tunic polo scrubs sweatshirt pullover turtleneck".split(' ')) put(x, TOP)
        for (x in "dress gown sundress robe".split(' ')) put(x, DRESS)
        put("skirt", SKIRT)
        for (x in "pants trousers jeans leggings shorts slacks sweatpants joggers chinos".split(' ')) put(x, LEGS)
        for (x in "shoes shoe boots sneakers heels sandals trainers".split(' ')) put(x, listOf(setOf(9, 10)))
        for (x in "hat cap beanie".split(' ')) put(x, listOf(setOf(1)))
        for (x in "bag handbag purse backpack".split(' ')) put(x, listOf(setOf(16)))
        put("scarf", listOf(setOf(17))); put("belt", listOf(setOf(8)))
        for (x in "clothes outfit clothing".split(' ')) put(x, listOf(setOf(4, 5, 6, 7)))
    }
    internal val VERBS = "make change turn color colour recolor recolour paint dye set please can could you i want would like have be is".split(' ').toSet()
    internal val FILL = "the a an her his my their its this that to into in of colour color it all on from shade instead person".split(' ').toSet()
    internal val WHO = mapOf("left" to "left", "right" to "right", "middle" to "middle", "center" to "middle", "man" to "", "woman" to "", "boy" to "", "girl" to "", "guy" to "", "lady" to "", "man's" to "", "woman's" to "")
    private val PLAIN = setOf("plain", "solid", "print", "pattern", "without", "no")
    internal val SHADES = mapOf("dark" to -14f, "deep" to -10f, "light" to 16f, "pale" to 22f, "bright" to 6f, "pastel" to 22f)

    /** Reads the words. Null = not only a colour change (another garment, a pattern, a material, a word we do not know): the painter's job. */
    fun ask(raw: String, colours: Map<String, Int>): Ask? {
        val t = raw.lowercase().replace('’', '\'').split(Regex("[^a-z'-]+")).filter { it.isNotBlank() }
        if (t.none { it in VERBS }) return null
        val left = t.filter { it !in THINGS && it !in VERBS && it !in FILL && it !in WHO && it !in SHADES && it !in PLAIN && it !in colours }
        if (left.isNotEmpty()) return null
        val things = t.filter { it in THINGS }
        if (things.isEmpty() || things.map { it.replace("tshirt", "shirt").replace("t-shirt", "shirt") }.distinct().size != 1) return null   // "the shirt into a jacket" is another garment
        val at = t.indexOfFirst { it in THINGS }
        val cols = t.withIndex().filter { it.value in colours }
        // one colour = the new one. Two = the old one before the thing, the new one after it ("turn the red shirt blue")
        val pick = when { cols.size == 1 -> cols[0]; cols.size == 2 && cols[0].index < at && cols[1].index > at -> cols[1]; else -> return null }
        val shade = if (pick.index > 0) SHADES[t[pick.index - 1]] ?: 0f else 0f
        if (t.count { it in SHADES } > (if (shade != 0f) 1 else 0)) return null
        val name = (if (shade != 0f) t[pick.index - 1] + " " else "") + pick.value
        return Ask(things[0], THINGS[things[0]]!!, name, colours[pick.value]!!, shade, t.firstNotNullOfOrNull { WHO[it]?.takeIf { w -> w.isNotEmpty() } } ?: "", t.any { it in PLAIN })
    }

    /** The pieces a person can wear, for the clothes screen. */
    val PIECES = listOf("Top" to TOP, "Dress" to listOf(setOf(7)), "Skirt" to listOf(setOf(5)), "Pants" to listOf(setOf(6)), "Shoes" to listOf(setOf(9, 10)), "Hat" to listOf(setOf(1)), "Bag" to listOf(setOf(16)), "Scarf" to listOf(setOf(17)))

    // ---------------------------------------------------------------- colour maths (CIE Lab)
    private val LIN = FloatArray(256) { val c = it / 255f; if (c <= .04045f) c / 12.92f else ((c + .055f) / 1.055f).pow(2.4f) }
    private fun f(t: Float) = if (t > .008856f) cbrt(t) else 7.787f * t + 16f / 116
    private fun fi(f: Float) = if (f > .2069f) f * f * f else (f - 16f / 116) / 7.787f
    private fun enc(c: Float): Int { val x = c.coerceIn(0f, 1f); return ((if (x <= .0031308f) x * 12.92f else 1.055f * x.pow(1 / 2.4f) - .055f) * 255 + .5f).toInt().coerceIn(0, 255) }
    fun lab(p: Int, o: FloatArray) {
        val r = LIN[p shr 16 and 255]; val g = LIN[p shr 8 and 255]; val b = LIN[p and 255]
        val x = f((.4124f * r + .3576f * g + .1805f * b) / .9505f); val y = f(.2126f * r + .7152f * g + .0722f * b); val z = f((.0193f * r + .1192f * g + .9505f * b) / 1.089f)
        o[0] = 116 * y - 16; o[1] = 500 * (x - y); o[2] = 200 * (y - z)
    }
    fun rgb(l: Float, a: Float, b: Float): Int {
        val fy = (l + 16) / 116; val x = fi(fy + a / 500) * .9505f; val y = fi(fy); val z = fi(fy - b / 200) * 1.089f
        return (0xFF shl 24) or (enc(3.2406f * x - 1.5372f * y - .4986f * z) shl 16) or (enc(-.9689f * x + 1.8758f * y + .0415f * z) shl 8) or enc(.0557f * x - .2040f * y + 1.0570f * z)
    }
    internal fun sm(x: Float, a: Float, b: Float): Float { val t = ((x - a) / (b - a)).coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

    /** [area] = pixels changed as a part of the cloth. */
    class Result(val px: IntArray, val area: Float, val plain: Boolean)

    /**
     * One piece of cloth, read from the picture: a box at (x1, y1) of cw x ch, its pixels [m], its soft outline [blur], a thin ring [dil],
     * and its ground colour (gl, ga, gb in Lab). [like] = how much a colour is this cloth. Used for a new colour and for a new look (EaselCloth).
     */
    class Cloth(val x1: Int, val y1: Int, val cw: Int, val ch: Int, val n: Int, val size: Int, val m: BooleanArray, val blur: FloatArray, val dil: BooleanArray,
        val gl: Float, val ga: Float, val gb: Float, val gc: Float, val sL: Float, val plain: Boolean, val like: (Float, Float, Float, Boolean) -> Float)

    /** The light on the cloth without its print: how much lighter or darker than the ground each place is. */
    internal fun shadeOf(px: IntArray, w: Int, c: Cloth, lo: Float, hi: Float): FloatArray {
        val wt = FloatArray(c.m.size); val wl = FloatArray(c.m.size); val v = FloatArray(3)
        for (k in c.m.indices) if (c.m[k]) { lab(px[(c.y1 + k / c.cw) * w + c.x1 + k % c.cw], v); val x = c.like(v[0], v[1], v[2], true); wt[k] = x; wl[k] = x * (v[0] - c.gl) }
        val r = max(2, c.size / 40); val bt = box(wt, c.cw, c.ch, r); val bl = box(wl, c.cw, c.ch, r); val bt2 = box(bt, c.cw, c.ch, r); val bl2 = box(bl, c.cw, c.ch, r)
        return FloatArray(c.m.size) { if (bt2[it] > .002f) (bl2[it] / bt2[it]).coerceIn(lo, hi) else 0f }
    }

    /** [labels] = the clothes label of every pixel, [cls] = the labels of this piece. Null = too little cloth. */
    fun read(px: IntArray, w: Int, h: Int, labels: ByteArray, cls: Set<Int>): Cloth? {
        var x1 = w; var y1 = h; var x2 = -1; var y2 = -1; var n = 0
        for (i in labels.indices) if (labels[i].toInt() in cls) { n++; val x = i % w; val y = i / w; if (x < x1) x1 = x; if (x > x2) x2 = x; if (y < y1) y1 = y; if (y > y2) y2 = y }
        if (n < 150) return null
        val size = max(x2 - x1, y2 - y1); val ring = max(1, (size * .009f).toInt()); val soft = max(1, size / 300)
        val pad = ring + soft + 1
        x1 = max(0, x1 - pad); y1 = max(0, y1 - pad); x2 = min(w - 1, x2 + pad); y2 = min(h - 1, y2 + pad)
        val cw = x2 - x1 + 1; val ch = y2 - y1 + 1
        val m = BooleanArray(cw * ch) { labels[(y1 + it / cw) * w + x1 + it % cw].toInt() in cls }
        // 1. the ground colour: the most common colour of the cloth, whatever its light
        val hist = FloatArray(64 * 64); val v = FloatArray(3)
        fun at(k: Int) = px[(y1 + k / cw) * w + x1 + k % cw]
        val step = max(1, n / 60_000)
        val ls = FloatArray(n / step + 1); val aa = FloatArray(ls.size); val bb = FloatArray(ls.size); var c = 0; var q = 0
        for (k in m.indices) if (m[k] && c++ % step == 0 && q < ls.size) { lab(at(k), v); ls[q] = v[0]; aa[q] = v[1]; bb[q] = v[2]; q++
            hist[((v[1] + 128) / 4).toInt().coerceIn(0, 63) * 64 + ((v[2] + 128) / 4).toInt().coerceIn(0, 63)] += 1f }
        // Folds spread one cloth over many shades, and a flat print sits on one spot. So several spots are tried, and the one whose colour,
        // with all its light and dark shades, covers the most of the cloth is the ground.
        val sum = FloatArray(64 * 64)
        for (i in 1 until 63) for (j in 1 until 63) { var s = 0f; for (di in -1..1) for (dj in -1..1) s += hist[(i + di) * 64 + j + dj] * (if (di == 0 && dj == 0) 2f else 1f); sum[i * 64 + j] = s }
        var gl = 0f; var ga = 0f; var gb = 0f; var gc = 0f; var sL = 0f; var ua = 0f; var ub = 0f
        // 2. how much a pixel is ground cloth. A colour loses strength when it gets dark, so it is measured along the cloth's own shade line
        fun like(l: Float, a: Float, b: Float, strict: Boolean): Float {
            val dl = l - gl
            if (gc >= 12f) {
                val along = a * ua + b * ub; val across = abs(-a * ub + b * ua)
                val want = gc * ((l + 4) / (gl + 4)).coerceIn(.25f, 1.15f); val d = hypot(across, max(0f, want - along) * .9f)
                if (strict) return if (along > max(8f, gc * .3f)) 1 - sm(d, gc * .18f + 2, gc * .32f + 4) else 0f
                return (1 - sm(d, gc * .35f + 4, gc * .62f + 8)) * (1 - sm(dl, 38f, 60f))
            }
            val d = hypot(a - ga, b - gb)
            if (strict) return (1 - sm(d, 4f, 8f)) * (1 - sm(abs(dl), 12f, 22f))
            return (1 - sm(d, 9f, 18f)) * (1 - sm(abs(dl), max(28f, 2.2f * sL), max(45f, 3.2f * sL)))
        }
        var share = -1f; var best: FloatArray? = null
        fun use(g: FloatArray) { gl = g[0]; ga = g[1]; gb = g[2]; sL = g[3]; gc = hypot(ga, gb); ua = if (gc > 0) ga / gc else 0f; ub = if (gc > 0) gb / gc else 0f }
        for (turn in 0 until 6) {
            var bi = 0; for (i in sum.indices) if (sum[i] > sum[bi]) bi = i
            if (sum[bi] <= 0f) break
            val c0 = (bi / 64) * 4 - 126f; val c1 = (bi % 64) * 4 - 126f
            for (di in -4..4) for (dj in -4..4) { val i = bi / 64 + di; val j = bi % 64 + dj; if (i in 0..63 && j in 0..63) sum[i * 64 + j] = 0f }
            val near = (0 until q).filter { hypot(aa[it] - c0, bb[it] - c1) < 14f }
            if (near.size < 20) continue
            fun med(a: FloatArray) = near.map { a[it] }.sorted()[near.size / 2]
            val mean = near.map { ls[it] }.average().toFloat()
            use(floatArrayOf(med(ls), med(aa), med(bb), kotlin.math.sqrt(near.map { (ls[it] - mean) * (ls[it] - mean) }.average()).toFloat()))
            var x = 0f; for (i in 0 until q) x += like(ls[i], aa[i], bb[i], false) * (1 - sm(abs(ls[i] - gl), 20f, 34f)); x /= q   // a light print of the same hue is not the ground
            if (x > share * 1.15f) { share = x; best = floatArrayOf(gl, ga, gb, sL) }
        }
        use(best ?: return null)
        share = 0f; for (i in 0 until q) share += like(ls[i], aa[i], bb[i], false); share /= q
        val plain = share >= .88f
        // 3. soft edge of the outline, and a thin ring around it where only pixels that are clearly this cloth count
        val mi = FloatArray(cw * ch) { if (m[it]) 1f else 0f }
        val blur = box(mi, cw, ch, soft); val dil = EaselMaskOps.dilate(m, cw, ch, ring)
        return Cloth(x1, y1, cw, ch, n, size, m, blur, dil, gl, ga, gb, gc, sL, plain, ::like)
    }

    /** [target] = the new colour. Null = too little cloth. */
    fun recolor(px: IntArray, w: Int, h: Int, labels: ByteArray, cls: Set<Int>, target: Int, shade: Float = 0f, noPrint: Boolean = false): Result? {
        val c = read(px, w, h, labels, cls) ?: return null
        val m = c.m; val cw = c.cw; val x1 = c.x1; val y1 = c.y1; val gl = c.gl; val gc = c.gc; val sL = c.sL; val plain = c.plain; val blur = c.blur; val dil = c.dil; val n = c.n; val like = c.like
        val v = FloatArray(3)
        lab(target, v); val tl = (v[0] + shade).coerceIn(6f, 97f); val ta = v[1] * (if (shade > 10) .75f else 1f); val tb = v[2] * (if (shade > 10) .75f else 1f)
        val up = if (tl > gl) .9f else .75f; val room = min(1f, (98 - tl) / max(8f, 2 * sL))
        // "plain": where the print is, the light of the cloth around it is used, so the folds go on under it
        val shadeL = if (!noPrint || plain) null else shadeOf(px, w, c, -14f, 7f)
        val out = px.copyOf(); var done = 0f
        for (k in m.indices) {
            val edge = sm(blur[k], .2f, .6f)
            if (edge <= 0f && !dil[k]) continue
            val i = (y1 + k / cw) * w + x1 + k % cw; val p = px[i]; lab(p, v)
            val other = labels[i].toInt() != 0 && !m[k]
            var al = edge * like(v[0], v[1], v[2], false) * (if (!plain && gc >= 12f) 1 - sm(v[0] - gl, 18f, 32f) else 1f)
            if (dil[k] && !m[k]) al = if (other) min(al, edge * .5f) else max(al, like(v[0], v[1], v[2], true))
            var dl = v[0] - gl
            if (shadeL != null && m[k]) { dl = shadeL[k] + (dl - shadeL[k]).coerceIn(-4f, 4f) * like(v[0], v[1], v[2], true); al = edge }
            if (al < .01f) continue
            if (m[k]) done += al
            val nl = (tl + dl * (if (dl > 0) up * max(.35f, room) else up)).coerceIn(1f, 99f)
            val s = if (dl > 0) 1 - min(dl, 60f) / 60 * .35f else (nl / max(tl, 1f)).coerceIn(.35f, 1.2f)
            val r = rgb(nl, ta * s, tb * s)
            fun mix(sh: Int) = ((p shr sh and 255) * (1 - al) + (r shr sh and 255) * al + .5f).toInt().coerceIn(0, 255)
            out[i] = (p and -0x1000000) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
        }
        return Result(out, done / n, plain)
    }

    internal fun box(a: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        val t = FloatArray(a.size); val o = FloatArray(a.size); val n = 2 * r + 1
        for (y in 0 until h) { var s = 0f; for (x in -r..r) s += a[y * w + x.coerceIn(0, w - 1)]; for (x in 0 until w) { t[y * w + x] = s / n; s += a[y * w + min(w - 1, x + r + 1)] - a[y * w + max(0, x - r)] } }
        for (x in 0 until w) { var s = 0f; for (y in -r..r) s += t[y.coerceIn(0, h - 1) * w + x]; for (y in 0 until h) { o[y * w + x] = s / n; s += t[min(h - 1, y + r + 1) * w + x] - t[max(0, y - r) * w + x] } }
        return o
    }
}
