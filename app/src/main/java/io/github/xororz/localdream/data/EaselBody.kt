package io.github.xororz.localdream.data

import kotlin.math.hypot
import kotlin.math.max

/**
 * 2.37: the body's own shape, drawn from the skeleton (COCO-17 points: x, y, confidence). Two sizes:
 *  - [shape] = the body itself, close to the limbs. Fills in for a person outline that missed most of the person.
 *  - [reach] = how far clothes on that body can go (loose sleeves, a wide skirt). Nothing outside it is clothing of this person,
 *    whatever its colour is.
 * Pure arrays (row by row, w*h), so it can be tested.
 */
object EaselBody {
    private val LIMBS = arrayOf(   // from, to, radius as a part of the body scale
        Triple(5, 7, 0.15f), Triple(7, 9, 0.11f), Triple(6, 8, 0.15f), Triple(8, 10, 0.11f),
        Triple(11, 13, 0.21f), Triple(13, 15, 0.15f), Triple(12, 14, 0.21f), Triple(14, 16, 0.15f))

    private fun ok(k: Array<FloatArray>, i: Int) = i < k.size && k[i][2] >= 0.3f
    private fun d(a: FloatArray, b: FloatArray) = hypot(a[0] - b[0], a[1] - b[1])
    private fun mid(k: Array<FloatArray>, a: Int, b: Int): FloatArray? = when {
        ok(k, a) && ok(k, b) -> floatArrayOf((k[a][0] + k[b][0]) / 2, (k[a][1] + k[b][1]) / 2); ok(k, a) -> k[a]; ok(k, b) -> k[b]; else -> null }

    /** The body's size in pixels: the longest of torso and shoulder width, so a side view or a bent body keeps its scale. 0 = not enough points. */
    fun scale(k: Array<FloatArray>): Float {
        val s = mid(k, 5, 6) ?: return 0f; val h = mid(k, 11, 12) ?: return 0f
        return max(d(s, h), if (ok(k, 5) && ok(k, 6)) d(k[5], k[6]) * 1.2f else 0f)
    }

    private fun capsule(m: BooleanArray, w: Int, h: Int, ax: Float, ay: Float, bx: Float, by: Float, r0: Float, r1: Float = r0) {
        val rm = max(r0, r1); val dx = bx - ax; val dy = by - ay; val l2 = (dx * dx + dy * dy).coerceAtLeast(1e-3f)
        for (y in (minOf(ay, by) - rm).toInt().coerceIn(0, h) until (max(ay, by) + rm + 1).toInt().coerceIn(0, h))
            for (x in (minOf(ax, bx) - rm).toInt().coerceIn(0, w) until (max(ax, bx) + rm + 1).toInt().coerceIn(0, w)) {
                val t = (((x - ax) * dx + (y - ay) * dy) / l2).coerceIn(0f, 1f); val r = r0 + (r1 - r0) * t
                val ex = x - (ax + dx * t); val ey = y - (ay + dy * t)
                if (ex * ex + ey * ey <= r * r) m[y * w + x] = true
            }
    }

    private fun draw(k: Array<FloatArray>, w: Int, h: Int, f: Float, head: Boolean): BooleanArray? {
        val s = scale(k); if (s < 8f) return null
        val m = BooleanArray(w * h); val sh = mid(k, 5, 6)!!; val hp = mid(k, 11, 12)!!
        // torso: both sides and the middle, so a front view is as wide as the shoulders and a side view is not
        for ((a, b) in listOf(5 to 11, 6 to 12)) if (ok(k, a) && ok(k, b)) capsule(m, w, h, k[a][0], k[a][1], k[b][0], k[b][1], s * 0.13f * f)
        val half = if (ok(k, 5) && ok(k, 6)) d(k[5], k[6]) / 2 else 0f
        val halfH = if (ok(k, 11) && ok(k, 12)) d(k[11], k[12]) / 2 else half * 0.8f
        capsule(m, w, h, sh[0], sh[1], hp[0], hp[1], max(half * 0.9f, s * 0.2f) + s * 0.1f * (f - 1), max(halfH, s * 0.2f) + s * 0.1f * (f - 1))
        for ((a, b, r) in LIMBS) if (ok(k, a) && ok(k, b)) capsule(m, w, h, k[a][0], k[a][1], k[b][0], k[b][1], s * r * f)
        // hands and feet go on past the last point
        for ((a, b) in listOf(7 to 9, 8 to 10)) if (ok(k, a) && ok(k, b)) { val ex = k[b][0] + (k[b][0] - k[a][0]) * 0.35f; val ey = k[b][1] + (k[b][1] - k[a][1]) * 0.35f; capsule(m, w, h, k[b][0], k[b][1], ex, ey, s * 0.11f * f) }
        for (a in intArrayOf(15, 16)) if (ok(k, a)) capsule(m, w, h, k[a][0], k[a][1], k[a][0], k[a][1] + s * 0.12f, s * 0.15f * f)
        if (head && ok(k, 0)) { capsule(m, w, h, sh[0], sh[1], k[0][0], k[0][1], s * 0.12f * f); capsule(m, w, h, k[0][0], k[0][1] - s * 0.05f, k[0][0], k[0][1] - s * 0.05f, s * 0.26f * f) }
        return m
    }

    /** The body itself. */
    fun shape(k: Array<FloatArray>, w: Int, h: Int): BooleanArray? = draw(k, w, h, 1f, true)

    /** How far this person's clothes can go. [skirt] = a dress, skirt or wide trousers can hang between and beside the legs, down to [bottom]. */
    fun reach(k: Array<FloatArray>, w: Int, h: Int, skirt: Boolean, bottom: Float): BooleanArray? {
        val m = draw(k, w, h, 1.9f, false) ?: return null
        if (skirt) {
            val s = scale(k); val hp = mid(k, 11, 12)!!
            val foot = mid(k, 15, 16) ?: mid(k, 13, 14)?.let { floatArrayOf(it[0], max(it[1], bottom)) } ?: floatArrayOf(hp[0], bottom)
            capsule(m, w, h, hp[0], hp[1], foot[0], foot[1], s * 0.55f, s * 0.85f)
        }
        return m
    }

    /** How good a person outline is: [inside] = part of the body it covers, [spill] = part of the outline that is far from the body. */
    class Fit(val inside: Float, val spill: Float) { val score get() = inside - spill; val good get() = inside >= 0.7f && spill <= 0.2f }
    fun fit(mask: BooleanArray, k: Array<FloatArray>, w: Int, h: Int, bottom: Float): Fit? {
        val body = shape(k, w, h) ?: return null; val far = reach(k, w, h, true, bottom) ?: return null
        val s = scale(k); val nose = if (ok(k, 0)) k[0] else null
        var b = 0; var hit = 0; var on = 0; var out = 0
        for (i in mask.indices) {
            if (body[i]) { b++; if (mask[i]) hit++ }
            // hair and hats are far from the points but still the person
            if (mask[i]) { on++; if (!far[i] && (nose == null || hypot(i % w - nose[0], i / w - nose[1]) > s * 0.8f)) out++ }
        }
        return if (b == 0) null else Fit(hit.toFloat() / b, if (on == 0) 0f else out.toFloat() / on)
    }

    /** Where a colour fill for clothes may go, and why. */
    class Limit(val area: BooleanArray, val strict: Boolean, val why: String)

    /**
     * [person] = the outline, [good] = it can be trusted. [like] = pixel looks like the cloth. When that colour is also in the surroundings
     * (a red dress before a red wall), colour cannot tell them apart: only the outline (or the body itself) counts then.
     */
    fun clothesLimit(person: BooleanArray, good: Boolean, body: BooleanArray, reach: BooleanArray, wide: BooleanArray, w: Int, h: Int, s: Float, like: (Int) -> Boolean): Limit {
        val near = EaselMaskOps.dilate(person, w, h, max(2, (s * 0.03f).toInt()))
        val ring = EaselMaskOps.dilate(reach, w, h, max(6, (s * 0.35f).toInt()))
        var n = 0; var same = 0
        for (i in wide.indices) if (ring[i] && !reach[i] && !(good && near[i])) { n++; if (like(i)) same++ }
        val share = if (n < 50) 0f else same.toFloat() / n
        val clash = share > 0.04f
        val pct = "%.0f".format(share * 100)
        return when {
            !clash -> Limit(BooleanArray(w * h) { reach[it] || (good && near[it]) }, false, "kept within reach of the body")
            good -> Limit(person, true, "same colour in $pct% of the background: kept inside the person outline")
            else -> { val b2 = EaselMaskOps.dilate(body, w, h, max(2, (s * 0.05f).toInt())); Limit(BooleanArray(w * h) { b2[it] || (near[it] && reach[it]) }, true, "same colour in $pct% of the background and a weak outline: kept on the body shape") }
        }
    }
}
