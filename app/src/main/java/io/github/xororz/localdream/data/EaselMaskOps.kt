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

    /** 2.24: skin colour (orange hue: red > green >= blue). Pink and red cloth (blue > green) is not skin. */
    fun skinLike(p: Int): Boolean { val g = p shr 8 and 255; val b = p and 255; return isSkin(p) && g >= b - 5 }
    private fun hsvPure(p: Int): FloatArray {
        val r = (p shr 16 and 255) / 255f; val g = (p shr 8 and 255) / 255f; val b = (p and 255) / 255f
        val mx = maxOf(r, g, b); val mn = minOf(r, g, b); val d = mx - mn
        val h = when { d == 0f -> 0f; mx == r -> 60f * (((g - b) / d) % 6f); mx == g -> 60f * ((b - r) / d + 2f); else -> 60f * ((r - g) / d + 4f) }
        return floatArrayOf(if (h < 0) h + 360f else h, if (mx == 0f) 0f else d / mx, mx)
    }
    /**
     * The look of the cloth at one point. Coloured cloth: same hue (shadows and folds keep their hue). Grey, white or black cloth: near the
     * seed colour. [strict] (2.37) = the same colour is also in the background, so only a close match counts. Null = skin, or outside.
     */
    fun clothAt(px: IntArray, w: Int, h: Int, sx: Int, sy: Int, strict: Boolean = false): ((Int) -> Boolean)? {
        if (sx !in 3 until w - 3 || sy !in 3 until h - 3) return null
        val patch = (-3..3).flatMap { dy -> (-3..3).map { dx -> px[(sy + dy) * w + sx + dx] } }
        val med = intArrayOf(16, 8, 0).map { sh -> patch.map { it shr sh and 255 }.sorted()[patch.size / 2] }
        val seed = (0xFF shl 24) or (med[0] shl 16) or (med[1] shl 8) or med[2]
        if (skinLike(seed)) return null
        val sh = hsvPure(seed)
        val coloured = sh[1] >= 0.18f && sh[2] >= 0.15f
        val sd = intArrayOf(16, 8, 0).sumOf { b -> val v = patch.map { (it shr b and 255).toDouble() }; val m = v.average(); v.sumOf { (it - m) * (it - m) } / v.size }.let { Math.sqrt(it) }
        val thr = maxOf(40.0, 2.5 * sd) * (if (strict) 0.75 else 1.0)
        val dHue = if (strict) 18f else 30f; val dSat = if (strict) 0.25f else 0.35f
        return fun(p: Int): Boolean {
            if (skinLike(p)) return false
            if (coloured) {
                val c = hsvPure(p)
                if (c[1] < 0.15f || c[2] < 0.1f) return false
                val dh = Math.abs(c[0] - sh[0]).let { minOf(it, 360f - it) }
                return dh < dHue && Math.abs(c[1] - sh[1]) < dSat
            }
            val dr = (p shr 16 and 255) - med[0]; val dg = (p shr 8 and 255) - med[1]; val db = (p and 255) - med[2]
            return Math.sqrt((dr * dr + dg * dg + db * db).toDouble()) < thr
        }
    }

    /** 2.24: the garment by its colour: grown from the seed points over cloth of the same colour, never over skin.
     *  allow = where it may grow. Seeds on skin or on nothing are skipped. */
    fun garmentFlood(px: IntArray, w: Int, h: Int, seeds: List<Pair<Int, Int>>, allow: BooleanArray, strict: Boolean = false): BooleanArray {
        val out = BooleanArray(w * h)
        val q = IntArray(w * h)
        for ((sx, sy) in seeds) {
            if (sx !in 3 until w - 3 || sy !in 3 until h - 3 || out[sy * w + sx]) continue
            val ok = clothAt(px, w, h, sx, sy, strict) ?: continue
            val s0 = sy * w + sx; if (!allow[s0]) continue
            var head = 0; var tail = 0; q[tail++] = s0; out[s0] = true
            while (head < tail) {
                val i = q[head++]; val x = i % w; val y = i / w
                for (n in intArrayOf(if (x > 0) i - 1 else -1, if (x < w - 1) i + 1 else -1, if (y > 0) i - w else -1, if (y < h - 1) i + w else -1)) {
                    if (n < 0 || out[n] || !allow[n] || !ok(px[n])) continue
                    out[n] = true; q[tail++] = n
                }
            }
        }
        return out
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

    // ---------------- 2.14

    /**
     * The mask grown past its old outline for "longer" / "bigger" edits. [down] = pixels added below every part of the
     * mask (hair or a dress reaching lower); [side] = pixels added on all sides first.
     */
    fun extend(mask: BooleanArray, w: Int, h: Int, down: Int, side: Int): BooleanArray {
        val d = dilate(mask, w, h, side)
        val out = d.copyOf()
        if (down <= 0) return out
        for (x in 0 until w) {
            var carry = 0
            for (y in 0 until h) {
                val i = y * w + x
                if (d[i]) carry = down else if (carry > 0) { out[i] = true; carry-- }
            }
        }
        return out
    }

    private fun lum(p: Int) = ((p shr 16 and 255) * 299 + (p shr 8 and 255) * 587 + (p and 255) * 114) / 1000

    /**
     * The shadow a removed thing leaves on the ground: pixels next to the lower part of the mask that are clearly darker
     * than the ground a little farther out, joined to the mask. At most as big as the mask itself.
     */
    fun shadow(px: IntArray, w: Int, h: Int, mask: BooleanArray): BooleanArray {
        var x1 = w; var y1 = h; var x2 = -1; var y2 = -1
        for (i in mask.indices) if (mask[i]) { val x = i % w; val y = i / w; if (x < x1) x1 = x; if (x > x2) x2 = x; if (y < y1) y1 = y; if (y > y2) y2 = y }
        val out = BooleanArray(w * h)
        if (x2 < 0) return out
        val bw = x2 - x1 + 1; val bh = y2 - y1 + 1
        // the foot of the thing: its lowest quarter
        val foot = BooleanArray(w * h) { mask[it] && it / w >= y2 - bh / 4 }
        // a shadow reaches about half the thing's height (low sun: longer), whatever its width
        val reach = maxOf(4, maxOf(bw * 0.6f, bh * 0.5f).toInt())
        val near = dilate(foot, w, h, reach)
        val far = dilate(foot, w, h, (reach * 1.8f).toInt())
        val ring = ArrayList<Int>()
        for (i in px.indices) if (far[i] && !near[i] && !mask[i] && i / w >= y2 - bh / 4) ring.add(lum(px[i]))
        if (ring.size < 30) return out
        ring.sort(); val ground = ring[ring.size / 2]
        val dark = (ground * 0.78f).toInt()
        val cand = BooleanArray(w * h) { near[it] && !mask[it] && lum(px[it]) < dark && it / w >= y2 - bh / 4 }
        // joined to the mask
        val q = ArrayDeque<Int>()
        val touch = dilate(mask, w, h, 1)
        for (i in cand.indices) if (cand[i] && touch[i]) { out[i] = true; q.add(i) }
        while (q.isNotEmpty()) {
            val i = q.removeFirst(); val x = i % w; val y = i / w
            for (j in intArrayOf(if (x > 0) i - 1 else -1, if (x < w - 1) i + 1 else -1, if (y > 0) i - w else -1, if (y < h - 1) i + w else -1))
                if (j >= 0 && cand[j] && !out[j]) { out[j] = true; q.add(j) }
        }
        val mArea = mask.count { it }
        return if (out.count { it } > mArea) BooleanArray(w * h) else out
    }

    /** A filled circle (the hand around a held thing). */
    fun disc(w: Int, h: Int, cx: Float, cy: Float, r: Float): BooleanArray =
        BooleanArray(w * h) { val x = it % w; val y = it / w; (x - cx) * (x - cx) + (y - cy) * (y - cy) <= r * r }

    /**
     * 2.15: body shape by warping (like a liquify tool), not repainting: her own pixels, narrower or wider.
     * Rows from [yStart] down: each row's body span is squeezed (k < 1) or widened (k > 1) about its centre, and the
     * background just outside is stretched to close the gap, back to no change at 1.7 x the half width.
     * Spans are smoothed over rows so arms and gaps do not make a jagged edge. Faces above [yStart] are not touched.
     */
    fun liquify(px: IntArray, w: Int, h: Int, person: BooleanArray, k: Float, yStart: Int): IntArray {
        val out = px.copyOf()
        val cs = FloatArray(h) { Float.NaN }; val hs = FloatArray(h) { Float.NaN }
        var y0 = -1; var y1 = -1
        for (y in 0 until h) {
            var l = -1; var r = -1
            for (x in 0 until w) if (person[y * w + x]) { if (l < 0) l = x; r = x }
            if (l >= 0) { cs[y] = (l + r) / 2f; hs[y] = (r - l) / 2f; if (y0 < 0) y0 = y; y1 = y }
        }
        if (y0 < 0) return out
        // smooth the centre and half width over rows (median of a window, then mean)
        val win = maxOf(3, (y1 - y0) / 25)
        fun smooth(a: FloatArray): FloatArray = FloatArray(h) { y ->
            val v = (maxOf(y0, y - win)..minOf(y1, y + win)).map { a[it] }.filter { !it.isNaN() }.sorted()
            if (v.isEmpty()) Float.NaN else v[v.size / 2]
        }
        val sc = smooth(cs); val sh = smooth(hs)
        val ramp = maxOf(4, (y1 - y0) / 20)
        for (y in maxOf(y0, yStart) .. y1) {
            val c = sc[y]; val half = sh[y]
            if (c.isNaN() || half < 2f) continue
            // fade in below yStart so the neck does not get a step
            val t = ((y - yStart).toFloat() / ramp).coerceIn(0f, 1f)
            val kk = 1f + (k - 1f) * t
            val r1 = half * kk; val r2 = half * 1.7f
            val row = y * w
            for (x in 0 until w) {
                val d = x - c; val ad = kotlin.math.abs(d)
                if (ad >= r2) continue
                // where this output pixel comes from
                val src = if (ad <= r1) ad / kk else half + (ad - r1) * (r2 - half) / (r2 - r1)
                val sx = c + if (d < 0) -src else src
                val x0 = sx.toInt().coerceIn(0, w - 1); val x1 = (x0 + 1).coerceAtMost(w - 1); val f = sx - x0
                val p0 = px[row + x0]; val p1 = px[row + x1]
                fun ch(sh2: Int) = (((p0 shr sh2 and 255) * (1 - f) + (p1 shr sh2 and 255) * f) + 0.5f).toInt().coerceIn(0, 255)
                out[row + x] = (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
            }
        }
        return out
    }
}
