package io.github.xororz.localdream.data

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pixel clean-up for game art, on plain ARGB int arrays (no Android types, so it is testable on the JVM).
 * - [borderColor]: the background colour and how even it is.
 * - [defringe]: removes the light halo that background removal leaves on cut-out edges.
 * - [cleanCorners]: removes small detached marks (fake signatures) in the corners.
 * - [linesControl]: dark ink on a light page -> white lines on black, the input a line-art ControlNet expects.
 */
object EaselClean {
    private fun a(c: Int) = c ushr 24
    private fun r(c: Int) = c shr 16 and 0xFF
    private fun g(c: Int) = c shr 8 and 0xFF
    private fun b(c: Int) = c and 0xFF
    private fun argb(a: Int, r: Int, g: Int, b: Int) = (a shl 24) or (r shl 16) or (g shl 8) or b
    private fun dist(c: Int, bg: Int) = maxOf(abs(r(c) - r(bg)), abs(g(c) - g(bg)), abs(b(c) - b(bg)))

    /** Median colour of the outer 2 px frame, and the share of frame pixels within 24 of it (1.0 = perfectly even). */
    fun borderColor(px: IntArray, w: Int, h: Int): Pair<Int, Float> {
        val rs = ArrayList<Int>(); val gs = ArrayList<Int>(); val bs = ArrayList<Int>(); val all = ArrayList<Int>()
        for (y in 0 until h) for (x in 0 until w) {
            if (x < 2 || y < 2 || x >= w - 2 || y >= h - 2) {
                val c = px[y * w + x]; rs.add(r(c)); gs.add(g(c)); bs.add(b(c)); all.add(c)
            }
        }
        rs.sort(); gs.sort(); bs.sort()
        val bg = argb(255, rs[rs.size / 2], gs[gs.size / 2], bs[bs.size / 2])
        val even = all.count { dist(it, bg) <= 24 } / all.size.toFloat()
        return bg to even
    }

    /**
     * Fixes the halo on a cut-out. [px] is RGBA after background removal (colour still mixed with [bg] at the edges).
     * 1. Un-mixes edge colour: C = aF + (1-a)B  ->  F = (C - (1-a)B) / a.
     * 2. Edge pixels that still look like the background lose their alpha (1 px choke).
     * 3. Very faint alpha is cleared.
     */
    fun defringe(px: IntArray, w: Int, h: Int, bg: Int): IntArray {
        val out = px.copyOf()
        val br = r(bg); val bgg = g(bg); val bb = b(bg)
        for (i in out.indices) {
            val c = out[i]; val al = a(c)
            if (al == 0 || al == 255) continue
            val f = al / 255f
            fun un(v: Int, bv: Int) = ((v - (1 - f) * bv) / f).roundToInt().coerceIn(0, 255)
            out[i] = argb(al, un(r(c), br), un(g(c), bgg), un(b(c), bb))
        }
        // choke: an edge pixel (touches transparency) that is close to the background colour goes away
        val alpha = IntArray(out.size) { a(out[it]) }
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            if (alpha[i] == 0) continue
            var edge = false
            loop@ for (dy in -1..1) for (dx in -1..1) {
                val xx = x + dx; val yy = y + dy
                if (xx !in 0 until w || yy !in 0 until h || alpha[yy * w + xx] == 0) { edge = true; break@loop }
            }
            if (!edge) continue
            val d = dist(px[i], bg)
            if (d < 40) out[i] = 0
            else if (d < 80) out[i] = argb((a(out[i]) * (d - 40) / 40f).roundToInt(), r(out[i]), g(out[i]), b(out[i]))
        }
        for (i in out.indices) if (a(out[i]) < 16) out[i] = 0
        return out
    }

    /**
     * Removes small marks in the four corners that are not joined to the main subject (fake signatures, stray scribbles).
     * Works on a cut-out (uses alpha) or on a picture with an even background (uses distance from [bg]).
     * Returns the cleaned pixels and how many marks were removed. Pictures with a busy background are left alone.
     */
    fun cleanCorners(px: IntArray, w: Int, h: Int, hasAlpha: Boolean): Pair<IntArray, Int> {
        val (bg, even) = borderColor(px, w, h)
        if (!hasAlpha && even < 0.85f) return px to 0
        val fg = BooleanArray(px.size) { if (hasAlpha) a(px[it]) > 32 else dist(px[it], bg) > 40 }
        // connected parts (8-way)
        val label = IntArray(px.size) { -1 }
        val sizes = ArrayList<Int>(); val boxes = ArrayList<IntArray>()
        val stack = IntArray(px.size)
        for (s in px.indices) {
            if (!fg[s] || label[s] >= 0) continue
            val id = sizes.size; var n = 0; var sp = 0
            val box = intArrayOf(w, h, -1, -1)
            stack[sp++] = s; label[s] = id
            while (sp > 0) {
                val i = stack[--sp]; n++
                val x = i % w; val y = i / w
                box[0] = min(box[0], x); box[1] = min(box[1], y); box[2] = max(box[2], x); box[3] = max(box[3], y)
                for (dy in -1..1) for (dx in -1..1) {
                    val xx = x + dx; val yy = y + dy
                    if (xx !in 0 until w || yy !in 0 until h) continue
                    val j = yy * w + xx
                    if (fg[j] && label[j] < 0) { label[j] = id; stack[sp++] = j }
                }
            }
            sizes.add(n); boxes.add(box)
        }
        if (sizes.isEmpty()) return px to 0
        val main = sizes.indices.maxBy { sizes[it] }
        val cw = (w * 0.30f).toInt(); val ch = (h * 0.22f).toInt()
        val maxArea = (w * h * 0.015f).toInt()
        val drop = BooleanArray(sizes.size)
        var removed = 0
        for (k in sizes.indices) {
            if (k == main || sizes[k] > maxArea) continue
            val bx = boxes[k]
            val inLeft = bx[2] < cw; val inRight = bx[0] >= w - cw
            val inTop = bx[3] < ch; val inBottom = bx[1] >= h - ch
            if ((inLeft || inRight) && (inTop || inBottom)) { drop[k] = true; removed++ }
        }
        if (removed == 0) return px to 0
        // marks are often several strokes: also drop tiny bits sitting right next to a dropped mark
        val out = px.copyOf()
        for (i in px.indices) {
            val l = label[i]
            if (l >= 0 && drop[l]) out[i] = if (hasAlpha) 0 else bg
        }
        // grow 1 px to take the anti-aliased rim with it
        if (!hasAlpha) {
            val copy = out.copyOf()
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x
                if (label[i] >= 0) continue
                var near = false
                for (dy in -1..1) for (dx in -1..1) {
                    val xx = x + dx; val yy = y + dy
                    if (xx in 0 until w && yy in 0 until h) { val l = label[yy * w + xx]; if (l >= 0 && drop[l]) near = true }
                }
                if (near) copy[i] = bg
            }
            return copy to removed
        }
        return out to removed
    }

    /**
     * Cut-out shape from a drawn guide: everything inside the guide's outer outline.
     * Lines are thickened by [close] px first so small gaps do not leak; the shape then grows by
     * [grow] px (the model rarely paints exactly on the line) and gets a [feather] px soft edge.
     * Returns alpha 0..255 per pixel.
     */
    fun guideAlpha(guide: IntArray, w: Int, h: Int, close: Int = 2, grow: Int = 4, feather: Int = 2): IntArray {
        val ink = BooleanArray(guide.size) { val c = guide[it]; (0.299f * r(c) + 0.587f * g(c) + 0.114f * b(c)) < 200f && a(c) > 0 }
        fun dilate(m: BooleanArray, rad: Int): BooleanArray {
            if (rad <= 0) return m
            // separable square dilation
            val t = BooleanArray(m.size)
            for (y in 0 until h) { var last = -100000
                for (x in 0 until w) { if (m[y * w + x]) last = x; if (x - last <= rad) t[y * w + x] = true }
                last = 100000
                for (x in w - 1 downTo 0) { if (m[y * w + x]) last = x; if (last - x <= rad) t[y * w + x] = true } }
            val o = BooleanArray(m.size)
            for (x in 0 until w) { var last = -100000
                for (y in 0 until h) { if (t[y * w + x]) last = y; if (y - last <= rad) o[y * w + x] = true }
                last = 100000
                for (y in h - 1 downTo 0) { if (t[y * w + x]) last = y; if (last - y <= rad) o[y * w + x] = true } }
            return o
        }
        val wall = dilate(ink, close)
        val outside = BooleanArray(guide.size)
        val stack = IntArray(guide.size); var sp = 0
        fun seed(i: Int) { if (!wall[i] && !outside[i]) { outside[i] = true; stack[sp++] = i } }
        for (x in 0 until w) { seed(x); seed((h - 1) * w + x) }
        for (y in 0 until h) { seed(y * w); seed(y * w + w - 1) }
        while (sp > 0) {
            val i = stack[--sp]; val x = i % w; val y = i / w
            if (x > 0) seed(i - 1); if (x < w - 1) seed(i + 1); if (y > 0) seed(i - w); if (y < h - 1) seed(i + w)
        }
        val inside = dilate(BooleanArray(guide.size) { !outside[it] }, grow)
        var alpha = IntArray(guide.size) { if (inside[it]) 255 else 0 }
        if (feather > 0) {
            val t = IntArray(alpha.size); val d = 2 * feather + 1
            for (y in 0 until h) for (x in 0 until w) { var s2 = 0; for (k in -feather..feather) s2 += alpha[y * w + (x + k).coerceIn(0, w - 1)]; t[y * w + x] = s2 / d }
            val o = IntArray(alpha.size)
            for (y in 0 until h) for (x in 0 until w) { var s2 = 0; for (k in -feather..feather) s2 += t[(y + k).coerceIn(0, h - 1) * w + x]; o[y * w + x] = s2 / d }
            alpha = o
        }
        return alpha
    }

    /** Multiplies the picture's alpha by [alpha] (keeps the smaller of the two). */
    fun applyAlpha(px: IntArray, alpha: IntArray): IntArray =
        IntArray(px.size) { val m = minOf(a(px[it]), alpha[it]); if (m == 0) 0 else argb(m, r(px[it]), g(px[it]), b(px[it])) }

    /** Share of pixels that are dark ink (luma < 128). */
    fun inkShare(px: IntArray): Float {
        var n = 0
        for (c in px) { val l = 0.299f * r(c) + 0.587f * g(c) + 0.114f * b(c); if (l < 128f) n++ }
        return n / px.size.toFloat()
    }

    /**
     * Line guide -> ControlNet input: dark strokes on a light page become white lines on black.
     * [thicken] grows the lines by that many pixels (scribble likes thick lines).
     */
    fun linesControl(px: IntArray, w: Int, h: Int, thicken: Int = 0): IntArray {
        var v = IntArray(px.size) {
            val c = px[it]; val l = 0.299f * r(c) + 0.587f * g(c) + 0.114f * b(c)
            ((215f - l) * 1.6f).roundToInt().coerceIn(0, 255)
        }
        if (thicken > 0) {
            val o = IntArray(v.size)
            for (y in 0 until h) for (x in 0 until w) {
                var m = 0
                for (dy in -thicken..thicken) for (dx in -thicken..thicken) {
                    if (dx * dx + dy * dy > thicken * thicken) continue
                    val xx = x + dx; val yy = y + dy
                    if (xx in 0 until w && yy in 0 until h) m = max(m, v[yy * w + xx])
                }
                o[y * w + x] = m
            }
            v = o
        }
        return IntArray(v.size) { argb(255, v[it], v[it], v[it]) }
    }

}
