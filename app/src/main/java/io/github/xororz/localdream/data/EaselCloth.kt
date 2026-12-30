package io.github.xororz.localdream.data

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 2.39: a new surface on the same garment: a pattern, a material, or the user's own picture. Like the colour change, nothing is painted by the
 * model: the garment keeps its shape, its folds and its light, and only cloth pixels change. It cannot take anything off or uncover anything.
 * Pure arrays, so it can be tested.
 */
object EaselCloth {
    val PATTERNS = listOf("stripes", "vertical stripes", "diagonal stripes", "pinstripes", "plaid", "gingham", "checkered", "polka dots", "stars", "hearts", "zigzag", "camo", "flowers", "leopard")
    val MATERIALS = listOf("leather", "denim", "satin", "knit", "velvet", "suede")

    /** The picture to put on. Pixels are ARGB. x, y = where, in chest widths from the middle of the chest; size = width in chest widths; turn in degrees. */
    class Logo(val px: IntArray, val w: Int, val h: Int, val size: Float = .5f, val x: Float = 0f, val y: Float = 0f, val turn: Float = 0f)
    /** null = keep what the garment has. */
    class Look(val base: Int? = null, val second: Int? = null, val third: Int? = null, val pattern: String? = null, val material: String? = null, val scale: Float = 1f, val logo: Logo? = null, val shade: Float = 0f)
    /** The middle of the chest (or of the piece), the width of the body there, and how much it leans (radians). */
    class Anchor(val cx: Float, val cy: Float, val width: Float, val turn: Float)

    /** From the skeleton for clothes on the upper body; else from the piece itself. */
    fun anchor(c: EaselRecolor.Cloth, kp: Array<FloatArray>?, upper: Boolean): Anchor {
        if (upper && kp != null && kp[5][2] >= .3f && kp[6][2] >= .3f && kp[11][2] >= .3f && kp[12][2] >= .3f) {
            val sx = (kp[5][0] + kp[6][0]) / 2; val sy = (kp[5][1] + kp[6][1]) / 2; val hx = (kp[11][0] + kp[12][0]) / 2; val hy = (kp[11][1] + kp[12][1]) / 2
            val torso = hypot(hx - sx, hy - sy); val sw = hypot(kp[5][0] - kp[6][0], kp[5][1] - kp[6][1])
            val turn = atan2(sx - hx, hy - sy).coerceIn(-.7f, .7f)   // the line from the hips to the shoulders
            return Anchor(sx + (hx - sx) * .38f, sy + (hy - sy) * .38f, max(sw * 1.1f, torso * .6f), turn)
        }
        val rows = (c.ch * 15 / 100..c.ch * 60 / 100); val ws = ArrayList<Int>(); var sx = 0f; var n = 0
        for (y in rows) { var k = 0; for (x in 0 until c.cw) if (c.m[y * c.cw + x]) { k++; sx += x; n++ }; if (k > 0) ws.add(k) }
        val wide = if (ws.isEmpty()) c.cw * .6f else ws.sorted()[ws.size / 2].toFloat()
        return Anchor(c.x1 + (if (n > 0) sx / n else c.cw / 2f), c.y1 + c.ch * .36f, max(8f, wide * .85f), 0f)
    }

    // ---------------------------------------------------------------- small helpers
    private fun fr(x: Float) = x - floor(x)
    private fun rnd(i: Int, j: Int, s: Int): Float { var h = i * 374761393 + j * 668265263 + s * 1274126177; h = (h xor (h ushr 13)) * 1274126177; return ((h xor (h ushr 16)) and 0xFFFFFF) / 16777216f }
    private fun noise(x: Float, y: Float, s: Int): Float {
        val i = floor(x).toInt(); val j = floor(y).toInt(); val u = x - i; val v = y - j; val a = u * u * (3 - 2 * u); val b = v * v * (3 - 2 * v)
        return (rnd(i, j, s) * (1 - a) + rnd(i + 1, j, s) * a) * (1 - b) + (rnd(i, j + 1, s) * (1 - a) + rnd(i + 1, j + 1, s) * a) * b
    }
    private fun lerp(a: FloatArray, b: FloatArray, t: Float, o: FloatArray) { for (i in 0..2) o[i] = a[i] + (b[i] - a[i]) * t }

    /** The colour of the pattern at (u, v), in chest widths. c = the colours in Lab. */
    private fun patternAt(name: String, u: Float, v: Float, c: Array<FloatArray>, o: FloatArray) {
        fun set(i: Int) { o[0] = c[i][0]; o[1] = c[i][1]; o[2] = c[i][2] }
        /** A shape on a brick grid: calls f(dx, dy in cells, random numbers) */
        fun grid(cells: Float, f: (Float, Float, Int, Int) -> Unit) { val y = v * cells; val j = floor(y).toInt(); val x = u * cells + (if (j and 1 == 0) 0f else .5f); val i = floor(x).toInt(); f(x - i - .5f, y - j - .5f, i, j) }
        set(0)
        when (name) {
            "stripes" -> if (fr(v * 6) < .5f) set(1)
            "vertical stripes" -> if (fr(u * 6 + .25f) < .5f) set(1)
            "diagonal stripes" -> if (fr((u + v) * 4.5f) < .5f) set(1)
            "pinstripes" -> if (fr(u * 12) < .11f) set(1)
            "gingham" -> { val a = fr(u * 7) < .5f; val b = fr(v * 7) < .5f; if (a && b) set(1) else if (a || b) lerp(c[0], c[1], .5f, o) }
            "checkered" -> if ((fr(u * 3.5f) < .5f) != (fr(v * 3.5f) < .5f)) set(1)
            "plaid" -> {
                val a = fr(u * 2.6f + .1f); val b = fr(v * 2.6f); val twill = fr((u + v) * 60) < .5f
                val wa = a < .42f; val wb = b < .42f
                if (wa && wb) set(1) else if (wa || wb) lerp(c[0], c[1], if (twill) .62f else .42f, o)
                val thin = { x: Float -> x in 0.68f..0.72f || x in 0.19f..0.22f }
                if (thin(a) || thin(b)) { val t = o.copyOf(); lerp(t, c[2], if (twill) .85f else .6f, o) }
            }
            "polka dots" -> grid(6.5f) { x, y, _, _ -> if (hypot(x, y) < .27f) set(1) }
            "stars" -> grid(4.5f) { x, y, i, j -> val a = atan2(y, x) + rnd(i, j, 1) * 6.28f; val r = hypot(x, y); val k = abs(fr(a / (2 * PI.toFloat() / 5)) - .5f) * 2; if (r < .15f + .2f * k * k) set(1) }
            "hearts" -> grid(5f) { x, y, _, _ -> val hx = x * 3.4f; val hy = -y * 3.4f + .15f; val q = hx * hx + hy * hy - 1; if (q * q * q - hx * hx * hy * hy * hy < 0) set(1) }
            "zigzag" -> if (fr(v * 6 + abs(fr(u * 4) - .5f) * 1.4f) < .5f) set(1)
            "camo" -> {
                val x = u * 3.2f; val y = v * 4.2f
                fun f(s: Int) = noise(x + s * 7, y, s) * .6f + noise(x * 2.3f, y * 2.3f + s * 5, s + 9) * .3f + noise(x * 5, y * 5, s + 17) * .1f
                if (f(1) > .56f) set(1); if (f(2) > .6f) set(2); if (f(3) > .65f) set(3)
            }
            "flowers" -> for (di in -1..1) for (dj in -1..1) {
                val gx = u * 3.4f; val gy = v * 3.4f; val i = floor(gx).toInt() + di; val j = floor(gy).toInt() + dj
                val x = gx - i - .5f - (rnd(i, j, 1) - .5f) * .5f; val y = gy - j - .5f - (rnd(i, j, 2) - .5f) * .5f
                val z = .28f + rnd(i, j, 3) * .16f; val a = atan2(y, x) + rnd(i, j, 4) * 6.28f; val r = hypot(x, y) / z
                val petal = .62f + .38f * abs(cos(a * 2.5f))
                if (r < .26f) set(2) else if (r < petal) { if (rnd(i, j, 5) < .65f) lerp(c[1], c[0], (1 - r) * .12f, o) else lerp(c[1], c[2], .45f, o) }
                else if (r < 1.5f) { val la = fr(a / 6.2832f * 2) - .5f; if (abs(la) * r < .09f * (1.6f - r) * 1.6f && r > .8f) set(3) }
            }
            "leopard" -> {
                val gx = u * 6.5f; val gy = v * 6.5f; var d1 = 9f; var ci = 0; var cj = 0; var bx = 0f; var by = 0f
                for (di in -1..1) for (dj in -1..1) { val i = floor(gx).toInt() + di; val j = floor(gy).toInt() + dj; val x = gx - i - .2f - rnd(i, j, 1) * .6f; val y = gy - j - .2f - rnd(i, j, 2) * .6f; val d = hypot(x, y * 1.15f); if (d < d1) { d1 = d; ci = i; cj = j; bx = x; by = y } }
                val wob = (noise(gx * 2.5f, gy * 2.5f, 5) - .5f) * .16f; val r0 = .24f + rnd(ci, cj, 3) * .1f; val d = d1 + wob
                val gap = noise(atan2(by, bx) * 1.3f + 9 + ci * 3.1f, cj * 2.7f, 6) > .66f
                if (d < r0 && d > r0 * .55f && !gap) set(1) else if (d < r0 * .7f) set(2)
            }
        }
    }

    /** Colours the user did not choose. */
    private fun colours(look: Look, ground: FloatArray): Array<FloatArray> {
        fun l(rgb: Int) = FloatArray(3).also { EaselRecolor.lab(rgb, it) }
        val chosen = look.base != null
        val base = when { chosen -> l(look.base!!).also { it[0] = (it[0] + look.shade).coerceIn(6f, 97f) }
            look.pattern == "camo" -> l(0x6B7248); look.pattern == "leopard" -> l(0xC9995A); look.pattern == "plaid" && look.second == null -> l(0xB3202A)
            look.material == "denim" -> l(0x3D5F8C); else -> ground.copyOf() }
        fun shift(d: Float, k: Float = 1f) = floatArrayOf((base[0] + d).coerceIn(5f, 97f), base[1] * k, base[2] * k)
        val second = look.second?.let { l(it) } ?: when (look.pattern) {
            "camo" -> if (chosen) shift(-14f) else l(0x3F4A2B); "leopard" -> l(0x1E1510); "plaid" -> if (base[0] < 28) l(0xB3202A) else l(0x1B1B20)
            "flowers" -> if (base[0] > 70) l(0xD9527E) else l(0xF3E3E6); else -> if (base[0] > 62) l(0x23304F) else l(0xF2F0EA) }
        val third = look.third?.let { l(it) } ?: when (look.pattern) {
            "camo" -> if (chosen) shift(-28f) else l(0x59452F); "leopard" -> shift(-16f, 1.1f); "plaid" -> l(0xF0E6C8); "flowers" -> l(0xE8B830); else -> second }
        val fourth = when (look.pattern) { "camo" -> if (chosen) shift(16f) else l(0xA8A078); "flowers" -> if (base[0] in 35f..60f && base[1] < -20) l(0x1F4A2A) else l(0x4C8A4A); else -> third }
        return arrayOf(base, second, third, fourth)
    }

    /** Null = too little cloth. */
    fun apply(px: IntArray, w: Int, h: Int, labels: ByteArray, cls: Set<Int>, look: Look, kp: Array<FloatArray>?, cloth: EaselRecolor.Cloth? = null): IntArray? {
        val c = cloth ?: EaselRecolor.read(px, w, h, labels, cls) ?: return null
        val R = EaselRecolor; val an = anchor(c, kp, 4 in cls || 7 in cls)
        val surface = look.pattern != null || look.material != null || look.base != null
        // light read between the prints is patchy, so on a printed cloth it is smoothed and its bright spots are held down
        val shade = R.shadeOf(px, w, c, if (c.plain) -40f else -14f, if (c.plain) 40f else 5f).let { if (c.plain) it else R.box(it, c.cw, c.ch, max(1, c.size / 45)) }
        val shine = if (c.plain) 1f else .5f
        // folds move the pattern a little, as they do on real cloth
        val bend = R.box(shade, c.cw, c.ch, max(1, c.size / (if (c.plain) 90 else 35)))
        val col = colours(look, floatArrayOf(c.gl, c.ga, c.gb)); val base = col[0]
        val ca = cos(-an.turn); val sa = sin(-an.turn); val W = an.width; val sc = look.scale.coerceIn(.3f, 4f)
        val round = 4 in cls || 7 in cls || 5 in cls
        val lg = look.logo; val la = (lg?.turn ?: 0f) * PI.toFloat() / 180f; val lc = cos(-la); val ls = sin(-la)
        val out = px.copyOf(); val v = FloatArray(3); val o = FloatArray(3); val acc = FloatArray(3); val uv = FloatArray(2)
        fun where(x: Float, y: Float, b: Float) {
            val dx = (x - an.cx) / W; val dy = (y - an.cy) / W
            var u = dx * ca - dy * sa; val vv = dx * sa + dy * ca
            // the body is round: the pattern gets closer together near its sides
            if (round && abs(u) < .75f) u = asin(u * 1.1f) / 1.1f else if (round) u += (if (u > 0) 1 else -1) * (asin(.825f) / 1.1f - .75f)
            uv[0] = u + b * .0022f; uv[1] = vv + b * .0016f
        }
        // the folds of a dark cloth are weak in the picture; on a lighter surface they must be as strong as they really are
        val lift = if (base[0] > c.gl) (1f + (base[0] - c.gl) / 90f).coerceAtMost(1.5f) else .85f
        for (k in c.m.indices) {
            val edge = R.sm(c.blur[k], .2f, .6f)
            if (edge <= 0f && !c.dil[k]) continue
            val xx = c.x1 + k % c.cw; val yy = c.y1 + k / c.cw; val i = yy * w + xx; val p = px[i]; R.lab(p, v)
            val other = labels[i].toInt() != 0 && !c.m[k]
            var al = edge
            if (c.dil[k] && !c.m[k]) al = if (other) min(edge * .5f, edge) else max(edge * c.like(v[0], v[1], v[2], false), c.like(v[0], v[1], v[2], true))
            if (al < .01f) continue
            val t = c.like(v[0], v[1], v[2], !c.plain); val fine = (v[0] - c.gl - shade[k])
            val dl = shade[k] + (if (c.plain) fine.coerceIn(-45f, 45f) else fine.coerceIn(-4f, 4f)) * t
            var nl: Float; var na: Float; var nb: Float
            if (surface) {
                if (look.pattern == null) { acc[0] = base[0]; acc[1] = base[1]; acc[2] = base[2] }
                else { acc.fill(0f); for (q in 0..3) { where(xx + .25f + .5f * (q and 1), yy + .25f + .5f * (q shr 1), bend[k]); patternAt(look.pattern, uv[0] / sc, uv[1] / sc, col, o); for (z in 0..2) acc[z] += o[z] / 4 } }
                where(xx + .5f, yy + .5f, bend[k])
                var d = dl * lift; var gloss = 0f; val tl = acc[0]
                when (look.material) {
                    "leather" -> { d = d * 1.5f + (noise(uv[0] * 70, uv[1] * 70, 3) - .5f) * 5; gloss = R.sm(dl, 1.5f, 11f) * 24 + R.sm(noise(uv[0] * 5, uv[1] * 9, 8), .62f, .9f) * 7 }
                    "denim" -> d = d * .9f + (if (fr((uv[0] - uv[1]) * 75) < .5f) 2.6f else -2.6f) + (noise(uv[0] * 90, uv[1] * 14, 4) - .5f) * 8 + (noise(uv[0] * 4, uv[1] * 4, 5) - .5f) * 7
                    "satin" -> { d = (shade[k] + (dl - shade[k]) * .4f) * lift * 2.1f; gloss = R.sm(shade[k], .5f, 8f) * 20 }
                    "knit" -> { val a = fr(uv[0] * 26); val b = fr(uv[1] * 34 + abs(a - .5f) * 1.5f); d = d * .85f + (if (b < .3f) -8f else 2.5f) - (if (a < .1f || a > .9f) 5f else 0f) }
                    "velvet" -> { val e = 1 - R.sm(c.blur[k], .5f, 1f); d = -8f + abs(dl) * 1.5f + e * 14 + (noise(uv[0] * 30, uv[1] * 30, 6) - .5f) * 3 }
                    "suede" -> d = d * .75f + (noise(uv[0] * 26, uv[1] * 26, 7) - .5f) * 9 + (noise(uv[0] * 90, uv[1] * 90, 8) - .5f) * 6
                }
                val room = if (d > 0) min(1f, (99 - tl) / 14f).coerceAtLeast(.35f) else 1f
                nl = (tl + d * room).coerceIn(1f, 99f)
                val s = if (d > 0) 1 - min(d, 60f) / 60 * .35f else (nl / max(tl, 1f)).coerceIn(.35f, 1.1f)
                na = acc[1] * s; nb = acc[2] * s
                if (gloss > 0) { val g = min(gloss * shine, (97 - nl) * .6f).coerceAtLeast(0f); nl += g; na *= 1 - g / 60; nb *= 1 - g / 60 }
            } else { nl = v[0]; na = v[1]; nb = v[2] }
            if (lg != null) {
                acc.fill(0f); var cov = 0f
                for (q in 0..3) {
                    where(xx + .25f + .5f * (q and 1), yy + .25f + .5f * (q shr 1), bend[k])
                    val dx = uv[0] - lg.x; val dy = uv[1] - lg.y; val lx = ((dx * lc - dy * ls) / lg.size + .5f) * lg.w; val ly = (dx * ls + dy * lc) / lg.size * lg.w + lg.h / 2f
                    if (lx < 0 || ly < 0 || lx >= lg.w || ly >= lg.h) continue
                    sample(lg, lx - .5f, ly - .5f, o)?.let { a -> cov += a / 4; for (z in 0..2) acc[z] += o[z] * a / 4 }
                }
                if (cov > .004f) {
                    for (z in 0..2) acc[z] /= cov
                    val lt = (acc[0] + dl * (if (acc[0] > c.gl) (1f + (acc[0] - c.gl) / 90f).coerceAtMost(1.5f) else .85f) * (if (dl > 0) min(1f, (99 - acc[0]) / 14f).coerceAtLeast(.35f) else 1f)).coerceIn(1f, 99f)
                    val s = (lt / max(acc[0], 1f)).coerceIn(.4f, 1.05f)
                    nl += (lt - nl) * cov; na += (acc[1] * s - na) * cov; nb += (acc[2] * s - nb) * cov
                } else if (!surface) continue
            }
            val r = R.rgb(nl, na, nb)
            fun mix(sh: Int) = ((p shr sh and 255) * (1 - al) + (r shr sh and 255) * al + .5f).toInt().coerceIn(0, 255)
            out[i] = (p and -0x1000000) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
        }
        return out
    }

    /** Smooth sample of the picture in Lab; the answer is how solid it is there. */
    private fun sample(g: Logo, x: Float, y: Float, o: FloatArray): Float? {
        val i = floor(x).toInt(); val j = floor(y).toInt(); val u = x - i; val v = y - j; var a = 0f; var r = 0f; var gg = 0f; var b = 0f
        for (dj in 0..1) for (di in 0..1) { val p = g.px[(j + dj).coerceIn(0, g.h - 1) * g.w + (i + di).coerceIn(0, g.w - 1)]; val k = (if (di == 0) 1 - u else u) * (if (dj == 0) 1 - v else v) * (p ushr 24) / 255f; a += k; r += k * (p shr 16 and 255); gg += k * (p shr 8 and 255); b += k * (p and 255) }
        if (a < .004f) return null
        EaselRecolor.lab((0xFF shl 24) or ((r / a + .5f).toInt().coerceIn(0, 255) shl 16) or ((gg / a + .5f).toInt().coerceIn(0, 255) shl 8) or (b / a + .5f).toInt().coerceIn(0, 255), o); return a
    }

    /** Has the picture a plain background (all four corners the same solid colour)? */
    fun plainBack(px: IntArray, w: Int, h: Int): Boolean { val k = intArrayOf(px[0], px[w - 1], px[(h - 1) * w], px[h * w - 1]); return k.all { it ushr 24 > 250 && far(it, k[0]) < 24 } }
    private fun far(a: Int, b: Int) = max(abs((a shr 16 and 255) - (b shr 16 and 255)), max(abs((a shr 8 and 255) - (b shr 8 and 255)), abs((a and 255) - (b and 255))))
    /** Takes away the plain background, from the edges inward, so white inside the logo stays. */
    fun cutBack(px: IntArray, w: Int, h: Int): IntArray {
        val o = px.copyOf(); val back = px[0]; val q = IntArray(w * h); val seen = BooleanArray(w * h); var a = 0; var b = 0
        fun add(i: Int) { if (!seen[i] && far(px[i], back) < 60) { seen[i] = true; q[b++] = i } }
        for (x in 0 until w) { add(x); add((h - 1) * w + x) }; for (y in 0 until h) { add(y * w); add(y * w + w - 1) }
        while (a < b) { val i = q[a++]; val x = i % w; val d = far(px[i], back); o[i] = (px[i] and 0xFFFFFF) or (((d - 20).coerceIn(0, 40) * 255 / 40) shl 24)
            if (x > 0) add(i - 1); if (x < w - 1) add(i + 1); if (i >= w) add(i - w); if (i < (h - 1) * w) add(i + w) }
        return o
    }

    // ---------------------------------------------------------------- words
    /** [word] = the garment as said. [picture] = the user wants an own picture on it: ask which one. */
    class Ask(val word: String, val labels: List<Set<Int>>, val look: Look, val name: String, val who: String, val picture: Boolean)
    private val PW = mapOf("striped" to "stripes", "stripes" to "stripes", "stripe" to "stripes", "pinstripe" to "pinstripes", "pinstripes" to "pinstripes", "pinstriped" to "pinstripes", "plaid" to "plaid", "tartan" to "plaid", "flannel" to "plaid",
        "gingham" to "gingham", "checkered" to "checkered", "checked" to "checkered", "checkerboard" to "checkered", "polka" to "polka dots", "dots" to "polka dots", "dot" to "polka dots", "dotted" to "polka dots", "camo" to "camo", "camouflage" to "camo",
        "floral" to "flowers", "flowers" to "flowers", "flower" to "flowers", "flowery" to "flowers", "leopard" to "leopard", "cheetah" to "leopard", "zigzag" to "zigzag", "chevron" to "zigzag", "stars" to "stars", "star" to "stars", "hearts" to "hearts", "heart" to "hearts")
    private val MW = mapOf("leather" to "leather", "denim" to "denim", "satin" to "satin", "silk" to "satin", "silky" to "satin", "knit" to "knit", "knitted" to "knit", "wool" to "knit", "woolen" to "knit", "velvet" to "velvet", "suede" to "suede")
    private val LW = setOf("logo", "picture", "image", "photo", "emblem", "badge", "graphic")
    private val EXTRA = setOf("with", "and", "pattern", "patterned", "print", "printed", "put", "add", "made", "look", "like", "material", "fabric", "some", "our", "company", "own")

    /** Reads "make the jacket black leather", "put red stripes on the shirt", "put my logo on the shirt". Null = something else. */
    fun ask(raw: String, colours: Map<String, Int>): Ask? {
        val R = EaselRecolor
        val t = raw.lowercase().replace('’', '\'').split(Regex("[^a-z'-]+")).filter { it.isNotBlank() }
        if (t.none { it in R.VERBS || it == "put" || it == "add" }) return null
        if ("put" in t && "in" in t) return null   // "put her in a striped dress" is another dress
        val dir = t.firstOrNull { it == "vertical" || it == "horizontal" || it == "diagonal" }
        if (t.any { it !in R.THINGS && it !in R.VERBS && it !in R.FILL && it !in R.WHO && it !in R.SHADES && it !in colours && it !in PW && it !in MW && it !in LW && it !in EXTRA && it != dir }) return null
        val things = t.filter { it in R.THINGS }.map { it.replace("tshirt", "shirt").replace("t-shirt", "shirt") }.distinct(); if (things.size != 1) return null
        val pats = t.mapNotNull { PW[it] }.distinct(); val mats = t.mapNotNull { MW[it] }.distinct(); val pic = t.any { it in LW }
        if (pats.size > 1 || mats.size > 1 || (pats.isEmpty() && mats.isEmpty() && !pic)) return null
        val who = t.firstNotNullOfOrNull { R.WHO[it]?.takeIf { w -> w.isNotEmpty() } } ?: ""
        val at = t.indexOfFirst { it in R.THINGS }; val sets = R.THINGS[t[at]]!!
        if (pic) return if (pats.isEmpty() && mats.isEmpty() && t.none { it in colours }) Ask(things[0], sets, Look(), "", who, true) else null
        var pattern = pats.firstOrNull(); if (pattern == "stripes" && dir != null && dir != "horizontal") pattern = "$dir stripes" else if (dir != null && pattern != "stripes") return null
        val pi = t.indexOfFirst { it in PW || it in MW }
        var cols = t.withIndex().filter { it.value in colours }
        // "turn the red shirt into blue plaid": the colour before the garment is the old one, when there is a new one or a new look after it
        if (pi > at) cols.filter { it.index > at }.let { after -> cols = after }
        if (cols.size > 3) return null
        fun rgb(x: IndexedValue<String>?) = x?.let { colours[it.value] }
        fun sh(x: IndexedValue<String>?) = x?.takeIf { it.index > 0 }?.let { R.SHADES[t[it.index - 1]] } ?: 0f
        val cut = t.indexOf("with"); val put = t.any { it == "put" || it == "add" }
        val (b, s) = when {
            pattern == null -> cols.take(1) to emptyList()
            put -> emptyList<IndexedValue<String>>() to cols
            cut in 0 until pi && cols.any { it.index > cut } -> cols.filter { it.index < cut } to cols.filter { it.index > cut }
            else -> cols.take(1) to cols.drop(1) }
        if (pattern == null && cols.size > 1) return null
        val name = listOf(cols.joinToString(" and ") { it.value }, mats.firstOrNull() ?: "", pattern ?: "").filter { it.isNotEmpty() }.joinToString(" ")
        return Ask(things[0], sets, Look(rgb(b.firstOrNull()), rgb(s.getOrNull(0)), rgb(s.getOrNull(1)), pattern, mats.firstOrNull(), shade = sh(b.firstOrNull())), name, who, false)
    }
}
