package io.github.xororz.localdream.data

/**
 * 2.11: mask rules for removing a thing that sits on a person. Pure arrays (row by row, w*h) so they can be tested.
 * [px] = ARGB pixels; masks = BooleanArray (true = in the mask).
 *
 * Precision rules (the reason each check exists):
 *  - Growth only reaches pixels of the thing's own color, inside the person's outline, and only in SMALL pieces.
 *    A thumb wrap is a small piece of cast color; a black shirt next to a black cast is one big piece and is left alone.
 *  - Skin that is not under the thing is kept exactly (the hand next to the cast stays hers).
 */
object EaselMaskOps {
    data class Thing(val r: Int, val g: Int, val b: Int, val tol: Int)

    private fun dist(p: Int, t: Thing): Int {
        val dr = (p shr 16 and 255) - t.r; val dg = (p shr 8 and 255) - t.g; val db = (p and 255) - t.b
        return kotlin.math.sqrt((dr * dr + dg * dg + db * db).toDouble()).toInt()
    }

    /** The thing's median color and a tolerance from its own spread (a textured cast is wider than a flat sticker). */
    fun thingColor(px: IntArray, mask: BooleanArray): Thing? {
        val rs = ArrayList<Int>(); val gs = ArrayList<Int>(); val bs = ArrayList<Int>()
        for (i in px.indices) if (mask[i]) { val p = px[i]; rs.add(p shr 16 and 255); gs.add(p shr 8 and 255); bs.add(p and 255) }
        if (rs.size < 20) return null
        rs.sort(); gs.sort(); bs.sort(); val k = rs.size / 2
        val t0 = Thing(rs[k], gs[k], bs[k], 0)
        val ds = IntArray(rs.size); var j = 0
        for (i in px.indices) if (mask[i]) ds[j++] = dist(px[i], t0)
        ds.sort()
        val spread = ds[(ds.size * 0.75).toInt().coerceAtMost(ds.size - 1)]   // 75th percentile: covers the folds, not the outliers
        return t0.copy(tol = (spread * 1.2).toInt().coerceIn(22, 60))
    }

    fun dilate(m: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
        if (r <= 0) return m.copyOf()
        // two passes of a square max (separable): fast and exact for a square
        val tmp = BooleanArray(w * h); val out = BooleanArray(w * h)
        for (y in 0 until h) { var last = -1_000_000; for (x in 0 until w) { if (m[y * w + x]) last = x; if (x - last <= r) tmp[y * w + x] = true }
            last = 1_000_000; for (x in w - 1 downTo 0) { if (m[y * w + x]) last = x; if (last - x <= r) tmp[y * w + x] = true } }
        for (x in 0 until w) { var last = -1_000_000; for (y in 0 until h) { if (tmp[y * w + x]) last = y; if (y - last <= r) out[y * w + x] = true }
            last = 1_000_000; for (y in h - 1 downTo 0) { if (tmp[y * w + x]) last = y; if (last - y <= r) out[y * w + x] = true } }
        return out
    }

    private fun bboxMax(m: BooleanArray, w: Int, h: Int): Int {
        var x1 = w; var y1 = h; var x2 = -1; var y2 = -1
        for (i in m.indices) if (m[i]) { val x = i % w; val y = i / w; if (x < x1) x1 = x; if (x > x2) x2 = x; if (y < y1) y1 = y; if (y > y2) y2 = y }
        return if (x2 < 0) 0 else maxOf(x2 - x1, y2 - y1) + 1
    }

    /**
     * Thing-colored pieces just outside [mask] (inside [person], within reach) that are small next to the mask.
     * Returns the pieces only (not the mask).
     */
    fun smallPieces(px: IntArray, w: Int, h: Int, mask: BooleanArray, person: BooleanArray, t: Thing, maxFrac: Float = 0.15f): BooleanArray {
        val reach = maxOf(4, (bboxMax(mask, w, h) * 0.35f).toInt())
        val near = dilate(mask, w, h, reach)
        val cand = BooleanArray(w * h) { !mask[it] && person[it] && near[it] && dist(px[it], t) <= t.tol }
        // pieces must touch the mask: the band right around it
        val touch = dilate(mask, w, h, 1)
        val mArea = mask.count { it }
        val out = BooleanArray(w * h); val seen = BooleanArray(w * h)
        val q = IntArray(w * h)
        for (s in cand.indices) {
            if (!cand[s] || seen[s]) continue
            var head = 0; var tail = 0; q[tail++] = s; seen[s] = true
            var touches = false; var escapes = false
            while (head < tail) {
                val i = q[head++]; if (touch[i]) touches = true
                val x = i % w; val y = i / w
                // a piece that runs out of reach is part of something big (the shirt): not the thing
                if (!near[i]) escapes = true
                for (j in intArrayOf(if (x > 0) i - 1 else -1, if (x < w - 1) i + 1 else -1, if (y > 0) i - w else -1, if (y < h - 1) i + w else -1)) {
                    if (j < 0 || seen[j]) continue
                    // follow the same color beyond the reach too, to see how big the piece really is
                    if (person[j] && !mask[j] && dist(px[j], t) <= t.tol) { seen[j] = true; q[tail++] = j }
                }
            }
            if (touches && !escapes && tail <= mArea * maxFrac) for (k in 0 until tail) out[q[k]] = true
        }
        return out
    }

    /** The mask grown over the thin ends of the thing (thumb wraps, straps), see [smallPieces]. */
    fun growLike(px: IntArray, w: Int, h: Int, mask: BooleanArray, person: BooleanArray, t: Thing): BooleanArray {
        val pieces = smallPieces(px, w, h, mask, person, t)
        // a 1 px seam so the grown part joins the mask with no gap
        val d = dilate(pieces, w, h, 1)
        return BooleanArray(w * h) { mask[it] || pieces[it] || (d[it] && person[it]) }
    }

    fun isSkin(p: Int): Boolean {
        val r = p shr 16 and 255; val g = p shr 8 and 255; val b = p and 255
        return r > 95 && g > 40 && b > 20 && r > g && r > b && r - g > 15 && maxOf(r, g, b) - minOf(r, g, b) > 15
    }

    /** Skin of the person that is not under the thing: kept exactly. A 2 px gap next to the mask lets the new skin join. */
    fun keepSkin(px: IntArray, w: Int, h: Int, grown: BooleanArray, person: BooleanArray): BooleanArray {
        val gap = dilate(grown, w, h, 2)
        return BooleanArray(w * h) { person[it] && !gap[it] && isSkin(px[it]) }
    }

    /**
     * After painting: pixels that are still the thing's color where they were the thing before (inside the grown mask),
     * plus thing-colored pieces just outside it in the result. Null when there is too little to bother (under 1.5%).
     */
    fun leftover(orig: IntArray, out: IntArray, w: Int, h: Int, grown: BooleanArray, person: BooleanArray, t: Thing): BooleanArray? {
        val tight = t.copy(tol = (t.tol * 0.8f).toInt())
        val inside = BooleanArray(w * h) { grown[it] && dist(out[it], tight) <= tight.tol && dist(orig[it], t) <= t.tol }
        val outside = smallPieces(out, w, h, grown, person, tight, maxFrac = 0.10f)
        val left = BooleanArray(w * h) { inside[it] || outside[it] }
        val n = left.count { it }
        val area = grown.count { it }
        // scattered dark pixels (shadows, folds of the new sleeve) are normal: only a real patch counts
        if (n < maxOf(40, (area * 0.015f).toInt())) return null
        return dilate(left, w, h, maxOf(2, bboxMax(grown, w, h) / 40))
    }

    /** Background side of the blend: no wide soft edge outside the person (no blurred bark halo). */
    fun capOutside(soft: IntArray, small: IntArray, person: BooleanArray): IntArray =
        IntArray(soft.size) { i -> if (person[i]) soft[i] else { val a = soft[i] shr 16 and 255; val b = small[i] shr 16 and 255; val v = minOf(a, b); (0xFF shl 24) or (v shl 16) or (v shl 8) or v } }
}
