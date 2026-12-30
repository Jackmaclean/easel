package io.github.xororz.localdream.service

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.media.FaceDetector
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import com.caverock.androidsvg.SVG
import io.github.xororz.localdream.data.LoraLibrary
import io.github.xororz.localdream.data.Model
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Easel: image helpers used by Claude jobs (and later by the app UI). */
object EaselTools {

    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.MINUTES)
        .build()

    // ------------------------------------------------------------ codecs

    fun decodeB64(b64: String): Bitmap {
        val bytes = Base64.decode(b64.substringAfter("base64,"), Base64.DEFAULT)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: throw IllegalArgumentException("cannot decode image")
    }

    fun pngB64(bmp: Bitmap): String {
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    fun jpegB64(bmp: Bitmap, q: Int = 88): String {
        val flat = if (bmp.hasAlpha()) onColor(bmp, Color.WHITE) else bmp
        val out = ByteArrayOutputStream()
        flat.compress(Bitmap.CompressFormat.JPEG, q, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    fun onColor(bmp: Bitmap, color: Int): Bitmap {
        val out = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
        Canvas(out).apply { drawColor(color); drawBitmap(bmp, 0f, 0f, null) }
        return out
    }

    // ------------------------------------------------------------ inputs

    /** Renders SVG markup to a bitmap of the given size (white background unless transparent). */
    fun renderSvg(svgText: String, w: Int, h: Int, background: Int = Color.WHITE): Bitmap {
        val svg = SVG.getFromString(svgText)
        svg.setDocumentWidth(w.toFloat())
        svg.setDocumentHeight(h.toFloat())
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        if (background != Color.TRANSPARENT) c.drawColor(background)
        svg.renderToCanvas(c, RectF(0f, 0f, w.toFloat(), h.toFloat()))
        return bmp
    }

    fun fetchImage(url: String): Bitmap {
        http.newCall(Request.Builder().url(url).get().build()).execute().use { r ->
            if (!r.isSuccessful) throw IllegalStateException("download failed: HTTP ${r.code}")
            val bytes = r.body!!.bytes()
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: throw IllegalArgumentException("not an image: $url")
        }
    }

    fun fit(bmp: Bitmap, w: Int, h: Int): Bitmap =
        if (bmp.width == w && bmp.height == h) bmp else Bitmap.createScaledBitmap(bmp, w, h, true)

    // ------------------------------------------------------------ background removal

    fun rembgModel(context: Context): File {
        val f = File(context.filesDir, "easel/u2netp.mnn")
        if (!f.exists()) {
            f.parentFile?.mkdirs()
            context.assets.open("easel/u2netp.mnn").use { i -> f.outputStream().use { i.copyTo(it) } }
        }
        return f
    }

    /** Bundled 4x upscaler (Real-ESRGAN general v3, weak-denoise weights, MNN fp16). Runs on GPU/CPU. */
    fun upscalerModel(context: Context): File {
        val f = File(context.filesDir, "easel/esr_x4_wdn.mnn")
        val size = runCatching { context.assets.openFd("easel/esr_x4_wdn.mnn").length }.getOrDefault(-1L)
        if (!f.exists() || (size > 0 && f.length() != size)) {
            f.parentFile?.mkdirs()
            context.assets.open("easel/esr_x4_wdn.mnn").use { i -> f.outputStream().use { i.copyTo(it) } }
        }
        return f
    }

    /** 4x upscale through the native /upscale endpoint with the bundled MNN model. GPU first, CPU if that fails. */
    fun upscale(context: Context, backend: String, bmp: Bitmap): Bitmap {
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h); bmp.getPixels(px, 0, w, 0, 0, w, h)
        val rgb = ByteArray(w * h * 3)
        for (i in px.indices) { val c = px[i]; rgb[i * 3] = (c shr 16).toByte(); rgb[i * 3 + 1] = (c shr 8).toByte(); rgb[i * 3 + 2] = c.toByte() }
        val model = upscalerModel(context).absolutePath
        var last: Exception? = null
        for (gpu in listOf(true, false)) {
            try {
                val req = Request.Builder().url("$backend/upscale")
                    .header("X-Image-Width", w.toString()).header("X-Image-Height", h.toString())
                    .header("X-Upscaler-Path", model).header("X-Use-OpenCL", gpu.toString())
                    .post(okhttp3.RequestBody.create(null, rgb)).build()
                slowHttp.newCall(req).execute().use { r ->
                    val bytes = r.body?.bytes() ?: ByteArray(0)
                    if (!r.isSuccessful) throw IllegalStateException("upscale failed: ${String(bytes).take(200)}")
                    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IllegalStateException("bad upscale image")
                }
            } catch (e: Exception) { last = e }
        }
        throw last ?: IllegalStateException("upscale failed")
    }
    private val slowHttp by lazy { OkHttpClient.Builder().readTimeout(10, TimeUnit.MINUTES).callTimeout(12, TimeUnit.MINUTES).build() }

    /** Copies a bundled model from assets/easel/ to app storage once (re-copies if the size changed). */
    fun assetModel(context: Context, name: String): File {
        val f = File(context.filesDir, "easel/$name")
        val size = runCatching { context.assets.openFd("easel/$name").length }.getOrDefault(-1L)
        if (!f.exists() || (size > 0 && f.length() != size)) {
            f.parentFile?.mkdirs()
            val tmp = File(f.path + ".tmp")
            context.assets.open("easel/$name").use { i -> tmp.outputStream().use { i.copyTo(it) } }
            tmp.renameTo(f)
        }
        return f
    }

    fun postJsonPublic(backend: String, path: String, body: JSONObject): JSONObject = postJson(backend, path, body)
    private fun postJson(backend: String, path: String, body: JSONObject): JSONObject {
        val req = Request.Builder().url("$backend$path")
            .post(okhttp3.RequestBody.create(null, body.toString().toByteArray()))
            .header("Content-Type", "application/json").build()
        slowHttp.newCall(req).execute().use { r ->
            val txt = r.body?.string() ?: ""
            if (!r.isSuccessful) throw IllegalStateException("$path failed: ${txt.take(200)}")
            return JSONObject(txt)
        }
    }

    /**
     * Tap to select (MobileSAM). points: x, y in [bmp] pixels and 1 = include / 0 = exclude.
     * Returns a mask the size of [bmp] (white = selected). Repeated calls on the same picture are fast.
     */
    fun segment(context: Context, backend: String, bmp: Bitmap, points: List<Triple<Float, Float, Int>>): Bitmap {
        val body = JSONObject()
            .put("image", pngB64(bmp))
            .put("enc", assetModel(context, "sam_enc.mnn").absolutePath)
            .put("dec", assetModel(context, "sam_dec.mnn").absolutePath)
            .put("points", JSONArray().apply { points.forEach { put(JSONArray().put(it.first.toDouble()).put(it.second.toDouble()).put(it.third)) } })
        val m = decodeB64(postJson(backend, "/segment", body).getString("mask"))
        return if (m.width == bmp.width && m.height == bmp.height) m else Bitmap.createScaledBitmap(m, bmp.width, bmp.height, true)
    }

    /** Finds everyday objects (YOLOv10n, COCO 80 classes). Boxes are in [bmp] pixels. */
    fun detect(context: Context, backend: String, bmp: Bitmap, minScore: Float = 0.3f): List<io.github.xororz.localdream.data.EaselWords.Box> {
        val body = JSONObject().put("image", pngB64(bmp)).put("model", assetModel(context, "yolo10n.mnn").absolutePath).put("min_score", minScore.toDouble())
        val arr = postJson(backend, "/detect", body).getJSONArray("detections")
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i); val b = o.getJSONArray("box")
            io.github.xororz.localdream.data.EaselWords.Box(b.getDouble(0).toFloat(), b.getDouble(1).toFloat(), b.getDouble(2).toFloat(), b.getDouble(3).toFloat(), o.getDouble("score").toFloat(), o.getInt("class"))
        }
    }

    /** MobileCLIP-S0 image embedding (512 floats, unit length). */
    fun embed(context: Context, backend: String, bmp: Bitmap): FloatArray {
        val body = JSONObject().put("image", pngB64(bmp)).put("model", assetModel(context, "mclip_vision.mnn").absolutePath)
        val a = postJson(backend, "/embed", body).getJSONArray("embedding")
        return FloatArray(a.length()) { a.getDouble(it).toFloat() }
    }

    /** The clothes of one person in a picture: which label each pixel has (EaselRecolor), and the skeleton when there is one. */
    class Clothes(val w: Int, val h: Int, val px: IntArray, val labels: ByteArray, val count: IntArray, val kp: Array<FloatArray>?) {
        val person = (1..17).sumOf { count[it] }
        fun pick(sets: List<Set<Int>>) = sets.firstOrNull { s -> s.sumOf { count[it] } >= maxOf(150, person / 200) }
        fun share(cls: Set<Int>) = cls.sumOf { count[it] } * 100 / maxOf(1, person)
        fun found() = count.withIndex().filter { it.value > 0 }.joinToString { "${it.index}=${it.value}" }
    }

    fun readClothes(context: Context, backend: String, img: Bitmap, who: String = ""): Clothes {
        val B = io.github.xororz.localdream.data.EaselBody
        val w = img.width; val h = img.height
        val people = runCatching { io.github.xororz.localdream.data.EaselPose.find(context, backend, img) }.getOrElse { emptyList() }.sortedBy { (it.box[0] + it.box[2]) / 2 }
        val one = when { people.isEmpty() -> null; who == "left" -> people.first(); who == "right" -> people.last(); who == "middle" -> people[people.size / 2]
            else -> people.maxByOrNull { (it.box[2] - it.box[0]) * (it.box[3] - it.box[1]) } }
        // a close look at the one person gives sharper edges than the whole picture
        val r = one?.box?.let { b -> val px = (b[2] - b[0]) * 0.12f + 8; val py = (b[3] - b[1]) * 0.06f + 8
            Rect((b[0] - px).toInt().coerceIn(0, w - 1), (b[1] - py).toInt().coerceIn(0, h - 1), (b[2] + px).toInt().coerceIn(1, w), (b[3] + py).toInt().coerceIn(1, h)) }?.takeIf { it.width() > 40 && it.height() > 40 } ?: Rect(0, 0, w, h)
        val small = Bitmap.createScaledBitmap(Bitmap.createBitmap(img, r.left, r.top, r.width(), r.height()), 768, 768, true)
        val j = postJson(backend, "/clothes", JSONObject().put("image", pngB64(small)).put("model", assetModel(context, "clothes_seg.mnn").absolutePath).put("width", r.width()).put("height", r.height()))
        val lm = decodeB64(j.getString("labels")); val lp = IntArray(r.width() * r.height()); lm.getPixels(lp, 0, r.width(), 0, 0, r.width(), r.height())
        val labels = ByteArray(w * h)
        // with more people: only the clothes within reach of this one
        val far = if (people.size > 1 && one != null) B.reach(one.kp, w, h, true, one.box[3]) else null
        for (y in 0 until r.height()) for (x in 0 until r.width()) { val i = (y + r.top) * w + x + r.left; if (far == null || far[i]) labels[i] = (lp[y * r.width() + x] and 255).toByte() }
        val count = IntArray(18); for (l in labels) if (l in 0..17) count[l.toInt()]++
        val px = IntArray(w * h); img.getPixels(px, 0, w, 0, 0, w, h)
        return Clothes(w, h, px, labels, count, one?.kp)
    }

    /** 2.38: changes only the colour of a piece of clothing. Null = no such clothing found, so the caller can go on another way. */
    fun recolorClothes(context: Context, backend: String, img: Bitmap, ask: io.github.xororz.localdream.data.EaselRecolor.Ask): Bitmap? {
        val c = readClothes(context, backend, img, ask.who)
        val cls = c.pick(ask.labels) ?: run { EditLog.add("colour change: no ${ask.word} found (labels: ${c.found()})"); return null }
        val o = io.github.xororz.localdream.data.EaselRecolor.recolor(c.px, c.w, c.h, c.labels, cls, ask.rgb, ask.shade, ask.noPrint) ?: return null
        EditLog.add("colour change: ${ask.word} -> ${ask.colour}, ${c.share(cls)}% of the person, ${"%.0f".format(o.area * 100)}% of the cloth changed (${if (o.plain) "plain cloth" else if (ask.noPrint) "print taken out" else "printed cloth, print kept"}); nothing was painted")
        if (o.area < 0.12f) return null
        return Bitmap.createBitmap(o.px, c.w, c.h, Bitmap.Config.ARGB_8888)
    }

    /** 2.39: a pattern or material on the same garment (EaselCloth). Null = no such clothing found. */
    fun clothLook(context: Context, backend: String, img: Bitmap, ask: io.github.xororz.localdream.data.EaselCloth.Ask): Bitmap? {
        val c = readClothes(context, backend, img, ask.who)
        val cls = c.pick(ask.labels) ?: run { EditLog.add("new look: no ${ask.word} found (labels: ${c.found()})"); return null }
        val o = io.github.xororz.localdream.data.EaselCloth.apply(c.px, c.w, c.h, c.labels, cls, ask.look, c.kp) ?: return null
        EditLog.add("new look: ${ask.word} -> ${ask.name}, ${c.share(cls)}% of the person; same garment, nothing was painted")
        return Bitmap.createBitmap(o, c.w, c.h, Bitmap.Config.ARGB_8888)
    }

    /** Tap-select from a box (MobileSAM box prompt). */
    fun segmentBox(context: Context, backend: String, bmp: Bitmap, b: io.github.xororz.localdream.data.EaselWords.Box): Bitmap =
        segment(context, backend, bmp, listOf(Triple(b.x1, b.y1, 2), Triple(b.x2, b.y2, 3)))

    /** 2.21: what the selection steps did, readable in phone_status (edit_log), so a wrong area can be traced. */
    object EditLog {
        private val lines = java.util.ArrayDeque<String>()
        @Synchronized fun add(s: String) {
            lines.addLast(java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date()) + " " + s)
            while (lines.size > 40) lines.removeFirst()
        }
        @Synchronized fun all(): List<String> = lines.toList()
        @Synchronized fun clear() = lines.clear()
    }

    /** 2.20: share of the box that a mask covers. */
    fun boxCoverage(mask: Bitmap, b: io.github.xororz.localdream.data.EaselWords.Box): Float {
        val w = mask.width; val h = mask.height
        val x1 = b.x1.toInt().coerceIn(0, w - 1); val x2 = b.x2.toInt().coerceIn(x1 + 1, w); val y1 = b.y1.toInt().coerceIn(0, h - 1); val y2 = b.y2.toInt().coerceIn(y1 + 1, h)
        val bw = x2 - x1; val px = IntArray(bw)
        var on = 0L
        for (y in y1 until y2) { mask.getPixels(px, 0, bw, x1, y, bw, 1); for (v in px) if ((v shr 16 and 255) > 127) on++ }
        return on.toFloat() / (bw.toLong() * (y2 - y1)).coerceAtLeast(1)
    }

    /**
     * 2.20: the whole person, not only the skin. The outline tool given only a box can pick the bare skin and leave out
     * dark or plain clothes (a black shirt and teal leggings against dark bark). Then everything built on it goes wrong:
     * the clothes area, clothing swaps, "on the body" checks. So the person's own skeleton points (shoulders, hips,
     * knees) are added as "this is part of them", and the outline that covers more of the box without spilling out of it
     * is kept. A person usually fills 40 to 75% of their box.
     */
    fun segmentPerson(context: Context, backend: String, img: Bitmap, b: io.github.xororz.localdream.data.EaselWords.Box): Bitmap {
        val m1 = segmentBox(context, backend, img, b)
        val c1 = boxCoverage(m1, b)
        if (c1 in 0.45f..0.9f) { EditLog.add("person outline: box only, covers ${"%.0f".format(c1 * 100)}% of the box (ok)"); return m1 }
        val P = io.github.xororz.localdream.data.EaselPose
        val pp = runCatching { P.find(context, backend, img) }.getOrNull().orEmpty().maxByOrNull { p ->
            val ix = maxOf(0f, minOf(p.box[2], b.x2) - maxOf(p.box[0], b.x1)); val iy = maxOf(0f, minOf(p.box[3], b.y2) - maxOf(p.box[1], b.y1)); ix * iy
        }
        val pts = ArrayList<Triple<Float, Float, Int>>()
        pts.add(Triple(b.x1, b.y1, 2)); pts.add(Triple(b.x2, b.y2, 3))
        if (pp != null) {
            val k = pp.kp
            fun ok(i: Int) = k[i][2] >= 0.3f && k[i][0] in b.x1..b.x2 && k[i][1] in b.y1..b.y2
            if (ok(5) && ok(6)) pts.add(Triple((k[5][0] + k[6][0]) / 2, (k[5][1] + k[6][1]) / 2 + (k[11][1] - k[5][1]).coerceAtLeast(0f) * 0.25f, 1))   // chest
            if (ok(11) && ok(12)) pts.add(Triple((k[11][0] + k[12][0]) / 2, (k[11][1] + k[12][1]) / 2, 1))                                            // hips
            for (i in intArrayOf(11, 12)) if (ok(i) && ok(i + 2)) pts.add(Triple((k[i][0] + k[i + 2][0]) / 2, (k[i][1] + k[i + 2][1]) / 2, 1))      // thighs
            for (i in intArrayOf(13, 14, 15, 16)) if (ok(i)) pts.add(Triple(k[i][0], k[i][1] - 4f, 1))                                                   // knees, ankles
        }
        if (pts.size == 2) {   // no skeleton: the middle line of the box
            val cx = (b.x1 + b.x2) / 2; val bh = b.y2 - b.y1
            pts.add(Triple(cx, b.y1 + bh * 0.35f, 1)); pts.add(Triple(cx, b.y1 + bh * 0.6f, 1))
        }
        // 2.37: with a skeleton, each try is measured against the body itself, not only against the box: how much of the body it covers and how
        // much of it is somewhere else (a wall). If the best try still misses much of the body, the body's own shape is added.
        val kp = pp?.kp; val W0 = img.width; val H0 = img.height
        val B = io.github.xororz.localdream.data.EaselBody
        if (kp != null && B.scale(kp) >= 8f) {
            val body = pts.filter { it.third == 1 }
            val tries = ArrayList<Pair<String, Bitmap>>(); tries.add("box" to m1)
            fun score(m: Bitmap) = B.fit(maskBools(m, W0, H0), kp, W0, H0, b.y2)
            fun add(n: String, p: List<Triple<Float, Float, Int>>) { runCatching { segment(context, backend, img, p) }.getOrNull()?.let { tries.add(n to it) } }
            add("box + body points", pts)
            if (tries.none { score(it.second)?.good == true } && body.isNotEmpty()) {
                add("body points", body)
                // "not this": just outside the reach of the body, left and right of the torso
                val s = B.scale(kp); val cy = body.first().second; val cx = body.first().first
                val off = listOf(cx - s * 1.5f, cx + s * 1.5f).filter { it > 4 && it < W0 - 4 }.map { Triple(it, cy, 0) }
                if (off.isNotEmpty()) add("body points + background points", pts + off)
            }
            val (name, best) = tries.maxByOrNull { score(it.second)?.score ?: -9f }!!
            val f = score(best)!!
            val head = "person outline: tried ${tries.size}, best is $name (covers ${"%.0f".format(f.inside * 100)}% of the body, ${"%.0f".format(f.spill * 100)}% outside it)"
            if (f.good) { EditLog.add(head); return best }
            val m = maskBools(best, W0, H0); val shape = B.shape(kp, W0, H0)!!; val far = B.reach(kp, W0, H0, true, b.y2)!!
            val cut = f.spill > 0.2f
            EditLog.add("$head -> body shape added" + if (cut) ", parts far from the body removed" else "")
            val s = B.scale(kp); val nose = kp[0]
            return boolsMask(BooleanArray(W0 * H0) { shape[it] || (m[it] && (!cut || far[it] || (nose[2] >= 0.3f && Math.hypot((it % W0 - nose[0]).toDouble(), (it / W0 - nose[1]).toDouble()) < s * 0.6))) }, W0, H0)
        }
        val m2 = runCatching { segment(context, backend, img, pts) }.getOrNull() ?: return m1.also { EditLog.add("person outline: box only, covers ${"%.0f".format(c1 * 100)}% (second try failed)") }
        val c2 = boxCoverage(m2, b)
        val use2 = c2 > c1 && c2 <= 0.95f
        EditLog.add("person outline: box only ${"%.0f".format(c1 * 100)}%, with ${pts.size - 2} body points ${"%.0f".format(c2 * 100)}% -> using " + if (use2) "body points" else "box only")
        return if (use2) m2 else m1
    }

    private fun maskBools(m: Bitmap, w: Int, h: Int): BooleanArray { val a = IntArray(w * h); (if (m.width == w && m.height == h) m else Bitmap.createScaledBitmap(m, w, h, true)).getPixels(a, 0, w, 0, 0, w, h); return BooleanArray(w * h) { (a[it] shr 16 and 255) > 127 } }
    private fun boolsMask(m: BooleanArray, w: Int, h: Int): Bitmap = Bitmap.createBitmap(IntArray(w * h) { if (m[it]) Color.WHITE else Color.BLACK }, w, h, Bitmap.Config.ARGB_8888)

    /** Keeps only the part of [mask] that a word edit is about (clothes, hair, face). */
    fun partMask(mask: Bitmap, img: Bitmap, b: io.github.xororz.localdream.data.EaselWords.Box, part: io.github.xororz.localdream.data.EaselWords.Part): Bitmap {
        if (part == io.github.xororz.localdream.data.EaselWords.Part.WHOLE) return mask
        val out = mask.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(out); val black = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        val faces = findFaces(img).filter { it.cx in b.x1..b.x2 && it.cy in b.y1..b.y2 }
        val bh = b.y2 - b.y1
        fun faceOval(f: Face, grow: Float) = RectF(f.cx - f.eyes * 1.7f * grow, f.cy - f.eyes * 1.9f * grow, f.cx + f.eyes * 1.7f * grow, f.cy + f.eyes * 2.3f * grow)
        when (part) {
            io.github.xororz.localdream.data.EaselWords.Part.CLOTHES -> {
                // drop the head: the face oval if found, else the top of the box
                if (faces.isNotEmpty()) faces.forEach { c.drawOval(faceOval(it, 1.25f), black); c.drawRect(b.x1, b.y1, b.x2, it.cy - it.eyes * 1.2f, black) }
                else c.drawRect(b.x1, b.y1, b.x2, b.y1 + bh * 0.2f, black)
            }
            io.github.xororz.localdream.data.EaselWords.Part.HAIR -> {
                val bottom = faces.firstOrNull()?.let { it.cy + it.eyes * 2.6f } ?: (b.y1 + bh * 0.35f)
                c.drawRect(0f, bottom, out.width.toFloat(), out.height.toFloat(), black)
                faces.forEach { c.drawOval(faceOval(it, 0.95f), black) }
            }
            io.github.xororz.localdream.data.EaselWords.Part.FACE -> {
                val m = Bitmap.createBitmap(out.width, out.height, Bitmap.Config.ARGB_8888)
                val mc = Canvas(m); mc.drawColor(Color.BLACK)
                faces.forEach { mc.drawOval(faceOval(it, 1f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }) }
                return m
            }
            else -> {}
        }
        return out
    }

    /**
     * Clothing only (not the whole body): taps MobileSAM on the garment (chest, hips or both,
     * found from the face) with the face as a "not this" point, then keeps the part inside the
     * person. Falls back to [partMask] when the result looks wrong.
     */
    fun garmentMask(context: Context, backend: String, img: Bitmap, person: Bitmap, b: io.github.xororz.localdream.data.EaselWords.Box,
                    g: io.github.xororz.localdream.data.EaselWords.Garment?): Bitmap {
        // 2.21: with a skeleton, the garment is held to its own band of the body (pants: waist down; shirt: shoulders
        // to hips), so a lower-body edit can never take the shirt, and the other way round.
        runCatching { garmentBySkeleton(context, backend, img, person, b, g) }.getOrNull()?.let { return it }
        EditLog.add("clothes: no skeleton, using face-size estimate")
        return garmentByFace(context, backend, img, person, b, g)
    }

    private fun garmentBySkeleton(context: Context, backend: String, img: Bitmap, person: Bitmap, b: io.github.xororz.localdream.data.EaselWords.Box,
                                  g: io.github.xororz.localdream.data.EaselWords.Garment?): Bitmap? {
        // two pieces: the top and the bottom, each in its own band, not the skin between
        if (g == io.github.xororz.localdream.data.EaselWords.Garment.TWO) {
            val up = garmentBySkeleton(context, backend, img, person, b, io.github.xororz.localdream.data.EaselWords.Garment.UPPER) ?: return null
            val lo = garmentBySkeleton(context, backend, img, person, b, io.github.xororz.localdream.data.EaselWords.Garment.LOWER) ?: return null
            val w = img.width; val h = img.height
            val a1 = IntArray(w * h); up.getPixels(a1, 0, w, 0, 0, w, h); val a2 = IntArray(w * h); lo.getPixels(a2, 0, w, 0, 0, w, h)
            return Bitmap.createBitmap(IntArray(w * h) { if ((a1[it] shr 16 and 255) > 127 || (a2[it] shr 16 and 255) > 127) Color.WHITE else Color.BLACK }, w, h, Bitmap.Config.ARGB_8888)
        }
        val P = io.github.xororz.localdream.data.EaselPose
        val pp = P.find(context, backend, img).maxByOrNull { p ->
            val ix = maxOf(0f, minOf(p.box[2], b.x2) - maxOf(p.box[0], b.x1)); val iy = maxOf(0f, minOf(p.box[3], b.y2) - maxOf(p.box[1], b.y1)); ix * iy
        }
        val k = pp?.kp
        fun ok(i: Int) = k != null && k[i][2] >= 0.3f
        fun avgY(a: Int, c: Int) = if (ok(a) && ok(c)) (k!![a][1] + k[c][1]) / 2 else if (ok(a)) k!![a][1] else k!![c][1]
        fun avgX(a: Int, c: Int) = if (ok(a) && ok(c)) (k!![a][0] + k[c][0]) / 2 else if (ok(a)) k!![a][0] else k!![c][0]
        val face = findFaces(img).filter { it.cx in b.x1..b.x2 && it.cy in b.y1..b.y2 }.maxByOrNull { it.eyes }
        val needsBody = g != io.github.xororz.localdream.data.EaselWords.Garment.HEAD && g != io.github.xororz.localdream.data.EaselWords.Garment.NECK
        if (needsBody && (!(ok(5) || ok(6)) || !(ok(11) || ok(12)))) return null
        if (!needsBody && face == null) return null
        val w = img.width; val h = img.height
        val shY = if (needsBody) avgY(5, 6) else 0f; val hipY = if (needsBody) avgY(11, 12) else 0f; val torso = (hipY - shY).coerceAtLeast(10f)
        // where the garment may be (true = allowed), the taps on it, and the "not this" taps
        val allow = BooleanArray(w * h)
        val pts = ArrayList<Triple<Float, Float, Int>>()
        fun band(y0: Float, y1: Float) { val ya = y0.toInt().coerceIn(0, h); val yb = y1.toInt().coerceIn(ya, h); for (y in ya until yb) for (x in 0 until w) allow[y * w + x] = true }
        fun oval(l: Float, t: Float, r: Float, bt: Float) {
            val cx = (l + r) / 2; val cy = (t + bt) / 2; val rx = (r - l) / 2; val ry = (bt - t) / 2
            for (y in t.toInt().coerceIn(0, h) until bt.toInt().coerceIn(0, h)) for (x in l.toInt().coerceIn(0, w) until r.toInt().coerceIn(0, w)) {
                val dx = (x - cx) / rx; val dy = (y - cy) / ry; if (dx * dx + dy * dy <= 1f) allow[y * w + x] = true
            }
        }
        val chest = if (needsBody) Triple(avgX(5, 6), shY + torso * 0.4f, 1) else null
        val hips = if (needsBody) Triple(avgX(11, 12), hipY, 1) else null
        val thighs = listOf(11 to 13, 12 to 14).filter { (a, c) -> ok(a) && ok(c) }.map { (a, c) -> Triple((k!![a][0] + k[c][0]) / 2, (k[a][1] + k[c][1]) / 2, 1) }
        var desc = ""
        when (g) {
            io.github.xororz.localdream.data.EaselWords.Garment.LOWER -> { band(shY + torso * 0.78f, b.y2 + 2); pts.add(hips!!); pts.addAll(thighs); pts.add(chest!!.copy(third = 0)); desc = "waist down" }
            io.github.xororz.localdream.data.EaselWords.Garment.FULL -> { band(shY - torso * 0.15f, b.y2 + 2); pts.add(chest!!); pts.add(hips!!); pts.addAll(thighs); desc = "shoulders down" }
            io.github.xororz.localdream.data.EaselWords.Garment.FEET -> {
                val ank = listOf(15, 16).filter { ok(it) }
                val top = if (ank.isNotEmpty()) ank.minOf { k!![it][1] } - torso * 0.22f else b.y2 - (b.y2 - b.y1) * 0.1f
                band(top, b.y2 + 2); ank.forEach { pts.add(Triple(k!![it][0], k[it][1] + torso * 0.06f, 1)) }
                listOf(13, 14).filter { ok(it) }.forEach { pts.add(Triple(k!![it][0], k[it][1], 0)) }; desc = "feet"
            }
            io.github.xororz.localdream.data.EaselWords.Garment.WAIST -> { band(hipY - torso * 0.2f, hipY + torso * 0.1f); pts.add(hips!!.copy(second = hipY - torso * 0.08f)); pts.add(chest!!.copy(third = 0)); thighs.forEach { pts.add(it.copy(third = 0)) }; desc = "waist" }
            io.github.xororz.localdream.data.EaselWords.Garment.HANDS -> {
                for ((el, wr) in listOf(7 to 9, 8 to 10)) {
                    if (!ok(el) || !ok(wr)) continue
                    val e0 = k!![el]; val w0 = k[wr]; val len = Math.hypot((e0[0] - w0[0]).toDouble(), (e0[1] - w0[1]).toDouble()).toFloat()
                    val cx = w0[0] + (w0[0] - e0[0]) * 0.35f; val cy = w0[1] + (w0[1] - e0[1]) * 0.35f; val r = len * 0.55f
                    oval(cx - r, cy - r, cx + r, cy + r); pts.add(Triple(cx, cy, 1))
                }
                if (pts.isEmpty()) return null; desc = "hands"
            }
            io.github.xororz.localdream.data.EaselWords.Garment.HEAD -> { val f = face!!; oval(f.cx - f.eyes * 2.2f, f.cy - f.eyes * 4.0f, f.cx + f.eyes * 2.2f, f.cy - f.eyes * 0.2f); pts.add(Triple(f.cx, f.cy - f.eyes * 2.3f, 1)); pts.add(Triple(f.cx, f.cy + f.eyes * 0.6f, 0)); desc = "top of the head" }
            io.github.xororz.localdream.data.EaselWords.Garment.NECK -> { val f = face!!; oval(f.cx - f.eyes * 1.7f, f.cy + f.eyes * 1.8f, f.cx + f.eyes * 1.7f, f.cy + f.eyes * 4.0f); pts.add(Triple(f.cx, f.cy + f.eyes * 2.8f, 1)); pts.add(Triple(f.cx, f.cy, 0)); desc = "neck" }
            else -> { band(shY - torso * 0.15f, hipY + torso * 0.12f); pts.add(chest!!); pts.add(Triple(avgX(5, 6), shY + torso * 0.7f, 1)); thighs.forEach { pts.add(it.copy(third = 0)) }; desc = "shoulders to hips" }
        }
        if (g != io.github.xororz.localdream.data.EaselWords.Garment.HEAD && g != io.github.xororz.localdream.data.EaselWords.Garment.NECK && ok(0)) pts.add(Triple(k!![0][0], k[0][1], 0))
        val pm = if (person.width == w && person.height == h) person else Bitmap.createScaledBitmap(person, w, h, true)
        val pp2 = IntArray(w * h); pm.getPixels(pp2, 0, w, 0, 0, w, h)
        val sam = runCatching { segment(context, backend, img, pts) }.getOrNull()
        val sp = IntArray(w * h)
        sam?.let { (if (it.width == w && it.height == h) it else Bitmap.createScaledBitmap(it, w, h, true)).getPixels(sp, 0, w, 0, 0, w, h) }
        val inPersonNeeded = g != io.github.xororz.localdream.data.EaselWords.Garment.HEAD     // a hat can stick out of the person's outline
        // 2.24: the garment by its colour, grown from the taps on it. Catches the waistband and folds the band
        // rules cut off ("waist down" started below a high waistband), and never takes skin.
        val img0 = IntArray(w * h); img.getPixels(img0, 0, w, 0, 0, w, h)
        val wide = BooleanArray(w * h)
        val gx1 = (b.x1 - (b.x2 - b.x1) * 0.05f).toInt().coerceIn(0, w); val gx2 = (b.x2 + (b.x2 - b.x1) * 0.05f).toInt().coerceIn(0, w)
        val (fy1, fy2) = when (g) {
            io.github.xororz.localdream.data.EaselWords.Garment.LOWER -> (shY + torso * 0.4f) to (b.y2 + 2)
            io.github.xororz.localdream.data.EaselWords.Garment.UPPER -> (shY - torso * 0.2f) to (hipY + torso * 0.35f)
            else -> -1f to -1f
        }
        for (y in 0 until h) for (x in gx1 until gx2) { val i = y * w + x; wide[i] = if (fy1 >= 0) y >= fy1 && y < fy2 else allow[i] }
        val seeds = pts.filter { it.third == 1 }.map { it.first.toInt() to it.second.toInt() }
        // 2.37: the fill also stops at the body. Before, only a rectangle stopped it, so a red dress ran on over a red wall.
        val B = io.github.xororz.localdream.data.EaselBody
        val bs = if (k != null && needsBody) B.scale(k) else 0f
        var limit: io.github.xororz.localdream.data.EaselBody.Limit? = null
        var bodyN = 0
        if (k != null && bs >= 8f) {
            val pb = BooleanArray(w * h) { (pp2[it] shr 16 and 255) > 127 }
            val skirt = g == io.github.xororz.localdream.data.EaselWords.Garment.LOWER || g == io.github.xororz.localdream.data.EaselWords.Garment.FULL
            val body = B.shape(k, w, h)!!; val reach = B.reach(k, w, h, skirt, b.y2)!!
            val cloths = seeds.mapNotNull { io.github.xororz.localdream.data.EaselMaskOps.clothAt(img0, w, h, it.first, it.second) }
            val l = B.clothesLimit(pb, B.fit(pb, k, w, h, b.y2)?.good == true, body, reach, wide, w, h, bs) { i -> cloths.any { c -> c(img0[i]) } }
            limit = l
            for (i in wide.indices) { if (body[i] && wide[i]) bodyN++; wide[i] = wide[i] && l.area[i] }
        }
        val flood = io.github.xororz.localdream.data.EaselMaskOps.garmentFlood(img0, w, h, seeds, wide, limit?.strict == true)
        val floodN = flood.count { it }
        var bandN = 0; for (i in 0 until w * h) if (allow[i] && (!inPersonNeeded || (pp2[i] shr 16 and 255) > 127)) bandN++
        if (floodN >= maxOf(200, bandN / 12)) {
            val samGood = sam != null && run { var hh = 0; var rr = 0; for (i in 0 until w * h) if (allow[i]) { rr++; if ((sp[i] shr 16 and 255) > 127) hh++ }; rr > 0 && hh >= rr / 2 }
            val m = BooleanArray(w * h) { flood[it] || (samGood && allow[it] && (limit == null || limit.area[it]) && (sp[it] shr 16 and 255) > 127 && !io.github.xororz.localdream.data.EaselMaskOps.skinLike(img0[it])) }
            val r = maxOf(2, (torso * 0.015f).toInt())
            var grown = io.github.xororz.localdream.data.EaselMaskOps.dilate(m, w, h, r)
            // 2.26: a bottom swap must not touch the top: where the grown edge overlaps the shirt hem, the model
            // continues the shirt downward (a longer torso). The top garment (found by its own colour) is cut out, with a 3 px margin.
            if (g == io.github.xororz.localdream.data.EaselWords.Garment.LOWER && chest != null) {
                val upAllow = BooleanArray(w * h) { (it / w) < (hipY + torso * 0.1f).toInt() }
                val up = io.github.xororz.localdream.data.EaselMaskOps.garmentFlood(img0, w, h, listOf(chest.first.toInt() to chest.second.toInt(), chest.first.toInt() to (shY + torso * 0.6f).toInt()), upAllow)
                val upN = up.count { it }
                if (upN > 500) {
                    val keep = io.github.xororz.localdream.data.EaselMaskOps.dilate(up, w, h, 3)
                    var cut = 0
                    grown = BooleanArray(w * h) { i -> (grown[i] && !keep[i]).also { if (grown[i] && keep[i]) cut++ } }
                    EditLog.add("clothes bottom: kept the top garment out of the area ($cut px cut where they overlapped)")
                }
            }
            val top = (0 until h).firstOrNull { y -> (0 until w).any { m[y * w + it] } } ?: 0
            EditLog.add("clothes ${io.github.xororz.localdream.data.EaselWords.wearName(g).ifEmpty { "top" }}: found by colour from ${seeds.size} tap(s), ${floodN * 100 / maxOf(1, bandN, bodyN)}% of the area, top edge y $top" + (limit?.let { ", " + it.why } ?: "") +
                (if (samGood) " + outline tool" else "") + (if (fy1 >= 0) " (band rule started at y ${(if (g == io.github.xororz.localdream.data.EaselWords.Garment.LOWER) shY + torso * 0.78f else shY - torso * 0.15f).toInt()})" else ""))
            return tidyMask(Bitmap.createBitmap(IntArray(w * h) { if (grown[it]) Color.WHITE else Color.BLACK }, w, h, Bitmap.Config.ARGB_8888))
        }
        EditLog.add("clothes: colour fill too small (${floodN} px), using the band rules")
        fun onFace(x: Int, y: Int) = face != null && g != io.github.xororz.localdream.data.EaselWords.Garment.HEAD && run { val dx = (x - face.cx) / (face.eyes * 1.9f); val dy = (y - face.cy) / (face.eyes * 2.3f); dx * dx + dy * dy <= 1f }
        val out = IntArray(w * h)
        var region = 0; var hit = 0
        for (i in 0 until w * h) {
            if (!allow[i]) continue
            if (inPersonNeeded && (pp2[i] shr 16 and 255) <= 127) continue
            if (onFace(i % w, i / w)) continue
            region++
            if ((sp[i] shr 16 and 255) > 127) { hit++; out[i] = Color.WHITE }
        }
        val usedRegion = region > 0 && hit < region * 0.5f
        if (usedRegion) for (i in 0 until w * h) {
            if (!allow[i] || (inPersonNeeded && (pp2[i] shr 16 and 255) <= 127) || onFace(i % w, i / w)) continue
            out[i] = Color.WHITE
        }
        EditLog.add("clothes ${io.github.xororz.localdream.data.EaselWords.wearName(g).ifEmpty { "top" }}: area $desc" +
            (if (needsBody) " (shoulders y ${shY.toInt()}, hips y ${hipY.toInt()})" else "") +
            ", outline tool covered ${if (region > 0) hit * 100 / region else 0}% of it -> " + if (usedRegion) "using the whole area" else "using the outline inside the area")
        if (region == 0) return null
        return tidyMask(Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888))
    }

    /** 2.23: a body part ("elbow", "eyelash", "belly button") placed from the skeleton, kept inside the person.
     *  side: "left"/"right" = that side of the picture; both = plural or "both"; else the side seen best. Null = no skeleton. */
    fun bodyPartMask(context: Context, backend: String, img: Bitmap, person: Bitmap?, b: io.github.xororz.localdream.data.EaselWords.Box, word: String, text: String): Bitmap? {
        val W = io.github.xororz.localdream.data.EaselWords
        val pl = W.placeOf(word) ?: return null
        val P = io.github.xororz.localdream.data.EaselPose
        val k = P.find(context, backend, img).maxByOrNull { p ->
            val ix = maxOf(0f, minOf(p.box[2], b.x2) - maxOf(p.box[0], b.x1)); val iy = maxOf(0f, minOf(p.box[3], b.y2) - maxOf(p.box[1], b.y1)); ix * iy
        }?.kp ?: return null
        fun pt(i: Int): FloatArray? = when (i) {
            17 -> mid(k, 5, 6); 18 -> mid(k, 11, 12); 19 -> mid(k, 1, 2)
            else -> k[i].takeIf { it[2] >= 0.3f }?.let { floatArrayOf(it[0], it[1], it[2]) }
        }
        val mirror = intArrayOf(0, 2, 1, 4, 3, 6, 5, 8, 7, 10, 9, 12, 11, 14, 13, 16, 15, 17, 18, 19)
        fun spot(m: Boolean): Triple<Float, Float, Float>? {
            fun i(x: Int) = if (m) mirror[x] else x
            val a = pt(i(pl.a)) ?: return null; val c = pt(i(pl.b)) ?: return null
            val ra = pt(i(pl.ra)) ?: pt(mirror[i(pl.ra)]) ?: return null; val rb = pt(i(pl.rb)) ?: pt(mirror[i(pl.rb)]) ?: return null
            val len = Math.hypot((ra[0] - rb[0]).toDouble(), (ra[1] - rb[1]).toDouble()).toFloat().coerceAtLeast(6f)
            return Triple(a[0] + (c[0] - a[0]) * pl.t, a[1] + (c[1] - a[1]) * pl.t, (pl.r * len).coerceAtLeast(4f))
        }
        val t = " ${text.lowercase()} "
        val plural = Regex(" (both|${Regex.escape(word)}s|${Regex.escape(word)}es) ").containsMatchIn(t) || word.endsWith("s") && W.placeOf(word.removeSuffix("s")) != null
        val sides = if (pl.center) listOfNotNull(spot(false)) else {
            val l = spot(false); val r = spot(true)
            when {
                plural -> listOfNotNull(l, r)
                " left " in t -> listOfNotNull(listOfNotNull(l, r).minByOrNull { it.first })
                " right " in t -> listOfNotNull(listOfNotNull(l, r).maxByOrNull { it.first })
                else -> listOfNotNull(listOfNotNull(l to (k[pl.a][2] + k[pl.b][2]), r to (k[mirror[pl.a]][2] + k[mirror[pl.b]][2])).filter { it.first != null }.maxByOrNull { it.second }?.first)
            }
        }
        if (sides.isEmpty()) return null
        val w = img.width; val h = img.height
        val pp = IntArray(w * h)
        person?.let { (if (it.width == w && it.height == h) it else Bitmap.createScaledBitmap(it, w, h, true)).getPixels(pp, 0, w, 0, 0, w, h) }
        val out = IntArray(w * h); var disc = 0; var inside = 0
        for ((cx, cy, r) in sides) for (y in (cy - r).toInt().coerceIn(0, h) until (cy + r).toInt().coerceIn(0, h)) for (x in (cx - r).toInt().coerceIn(0, w) until (cx + r).toInt().coerceIn(0, w)) {
            val dx = x - cx; val dy = y - cy; if (dx * dx + dy * dy > r * r) continue
            val i = y * w + x; if (out[i] != 0) continue
            disc++; out[i] = 1; if (person != null && (pp[i] shr 16 and 255) > 127) inside++
        }
        // keep it inside the person, unless the outline missed this part (then the circle alone)
        val clip = person != null && inside >= disc * 0.3f
        for (i in out.indices) out[i] = if (out[i] == 1 && (!clip || (pp[i] shr 16 and 255) > 127)) Color.WHITE else Color.BLACK
        EditLog.add("body part '$word'" + (pl.alias?.let { " (= $it)" } ?: "") + ": ${sides.size} spot(s) from the skeleton, radius ${sides.first().third.toInt()} px" +
            (if (clip) ", kept inside the person" else ", person outline missed it: circle only"))
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }
    private fun mid(k: Array<FloatArray>, a: Int, b: Int): FloatArray? {
        val p = k[a].takeIf { it[2] >= 0.3f }; val q = k[b].takeIf { it[2] >= 0.3f }
        return when { p != null && q != null -> floatArrayOf((p[0] + q[0]) / 2, (p[1] + q[1]) / 2, 1f); p != null -> p; else -> q }
    }

    private fun garmentByFace(context: Context, backend: String, img: Bitmap, person: Bitmap, b: io.github.xororz.localdream.data.EaselWords.Box,
                              g: io.github.xororz.localdream.data.EaselWords.Garment?): Bitmap {
        val W = io.github.xororz.localdream.data.EaselWords
        val fallback = { partMask(person, img, b, io.github.xororz.localdream.data.EaselWords.Part.CLOTHES) }
        val w = img.width; val h = img.height
        val pm = if (person.width == w && person.height == h) person else Bitmap.createScaledBitmap(person, w, h, true)
        val pp = IntArray(w * h); pm.getPixels(pp, 0, w, 0, 0, w, h)
        fun inPerson(x: Int, y: Int) = x in 0 until w && y in 0 until h && (pp[y * w + x] shr 16 and 0xFF) > 127
        fun rowCenter(y: Int): Int? {
            var sum = 0L; var n = 0
            for (x in b.x1.toInt().coerceAtLeast(0) until b.x2.toInt().coerceAtMost(w)) if (inPerson(x, y)) { sum += x; n++ }
            return if (n < 3) null else (sum / n).toInt()
        }
        val face = findFaces(img).filter { it.cx in b.x1..b.x2 && it.cy in b.y1..b.y2 }.maxByOrNull { it.eyes }
        val bh = b.y2 - b.y1
        val chin = face?.let { it.cy + it.eyes * 1.9f } ?: (b.y1 + bh * 0.15f)
        val head = face?.let { it.eyes * 3.6f } ?: (bh * 0.13f)
        val rows = when (g) {
            io.github.xororz.localdream.data.EaselWords.Garment.LOWER -> listOf(3.3f, 4.3f, 5.2f)
            io.github.xororz.localdream.data.EaselWords.Garment.FULL -> listOf(0.8f, 2.0f, 3.3f, 4.3f)
            else -> listOf(0.7f, 1.5f, 2.2f)
        }
        val pts = ArrayList<Triple<Float, Float, Int>>()
        for (r in rows) {
            val y = (chin + r * head).toInt()
            if (y >= b.y2 - 2 || y >= h) continue
            val x = rowCenter(y) ?: continue
            if (inPerson(x, y)) pts.add(Triple(x.toFloat(), y.toFloat(), 1))
        }
        if (pts.isEmpty()) return fallback()
        face?.let { pts.add(Triple(it.cx, it.cy, 0)) }
        val sam = runCatching { segment(context, backend, img, pts) }.getOrNull() ?: return fallback()
        val sm = if (sam.width == w && sam.height == h) sam else Bitmap.createScaledBitmap(sam, w, h, true)
        val sp = IntArray(w * h); sm.getPixels(sp, 0, w, 0, 0, w, h)
        // inside the person only, never the face
        val faceRect = face?.let { RectF(it.cx - it.eyes * 1.9f, it.cy - it.eyes * 2.2f, it.cx + it.eyes * 1.9f, it.cy + it.eyes * 2.4f) }
        var personArea = 0; var area = 0
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val inP = (pp[i] shr 16 and 0xFF) > 127
            if (inP) personArea++
            val onFace = faceRect?.let { fr ->
                val dx = (x - fr.centerX()) / (fr.width() / 2); val dy = (y - fr.centerY()) / (fr.height() / 2); dx * dx + dy * dy <= 1f
            } ?: false
            val on = inP && !onFace && (sp[i] shr 16 and 0xFF) > 127
            if (on) area++
            out[i] = if (on) Color.WHITE else Color.BLACK
        }
        if (personArea == 0 || area > personArea * 0.92f) return fallback()
        // 1.71: the outline tool often took only straps, a belt or a sash (the points land on them). When the result is thin,
        // use the body band of the garment instead: the person's shape between two heights, without the face.
        val (r0, r1) = when (g) {
            io.github.xororz.localdream.data.EaselWords.Garment.LOWER -> 2.7f to 99f
            io.github.xororz.localdream.data.EaselWords.Garment.FULL -> 0.15f to 99f
            else -> 0.15f to 3.0f
        }
        val y0 = (chin + r0 * head).toInt().coerceIn(0, h); val y1 = (chin + r1 * head).toInt().coerceIn(y0, minOf(h, b.y2.toInt().coerceAtLeast(y0)))
        var band = 0; var hit = 0
        for (y in y0 until y1) for (x in 0 until w) { val i = y * w + x; if ((pp[i] shr 16 and 0xFF) > 127) { band++; if (out[i] == Color.WHITE) hit++ } }
        if (band > 0 && hit < band * 0.6f) {
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x
                val onFace = faceRect?.let { fr -> val dx = (x - fr.centerX()) / (fr.width() / 2); val dy = (y - fr.centerY()) / (fr.height() / 2); dx * dx + dy * dy <= 1f } ?: false
                if (y in y0 until y1 && (pp[i] shr 16 and 0xFF) > 127 && !onFace) out[i] = Color.WHITE
            }
        }
        return tidyMask(Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888))
    }

    /** Fills small holes and speckles in a mask (white = selected), so a selection is one solid area. */
    fun tidyMask(mask: Bitmap, reach: Int = 3): Bitmap {
        val w = mask.width; val h = mask.height; val s = 4
        val sw = (w + s - 1) / s; val sh = (h + s - 1) / s
        val px = IntArray(w * h); mask.getPixels(px, 0, w, 0, 0, w, h)
        val cnt = IntArray(sw * sh)
        for (y in 0 until h) for (x in 0 until w) if ((px[y * w + x] shr 16 and 0xFF) > 127) cnt[(y / s) * sw + x / s]++
        var a = BooleanArray(sw * sh) { cnt[it] >= s * s / 4 }
        fun pass(src: BooleanArray, grow: Boolean): BooleanArray {
            val tmp = BooleanArray(sw * sh); val dst = BooleanArray(sw * sh)
            for (y in 0 until sh) for (x in 0 until sw) { var v = !grow; for (d in -reach..reach) { val xx = (x + d).coerceIn(0, sw - 1); if (src[y * sw + xx] == grow) { v = grow; break } }; tmp[y * sw + x] = v }
            for (y in 0 until sh) for (x in 0 until sw) { var v = !grow; for (d in -reach..reach) { val yy = (y + d).coerceIn(0, sh - 1); if (tmp[yy * sw + x] == grow) { v = grow; break } }; dst[y * sw + x] = v }
            return dst
        }
        a = pass(pass(a, true), false)
        // keep every pixel that was selected, add the filled holes
        for (y in 0 until h) for (x in 0 until w) if (a[(y / s) * sw + x / s]) px[y * w + x] = Color.WHITE
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Soft mask of every face in [img] (white = face). Used to put faces back exactly after an edit. */
    fun faceLock(img: Bitmap): Bitmap? {
        val faces = findFaces(img)
        if (faces.isEmpty()) return null
        return invertMask(keepFaceMask(img.width, img.height, faces))
    }

    /** Object removal (LaMa) on a crop. [mask] white = erase. Returns the crop with the area filled. */
    fun erase(context: Context, backend: String, crop: Bitmap, mask: Bitmap): Bitmap {
        val body = JSONObject()
            .put("image", pngB64(crop))
            .put("mask", pngB64(mask))
            .put("model", assetModel(context, "lama.mnn").absolutePath)
        return decodeB64(postJson(backend, "/erase", body).getString("image"))
    }

    /** Calls the native backend /remove_bg. Returns an RGBA bitmap. */
    fun removeBackground(context: Context, backend: String, bmp: Bitmap): Bitmap {
        val body = JSONObject()
            .put("image", pngB64(if (bmp.hasAlpha()) onColor(bmp, Color.WHITE) else bmp))
            .put("model", rembgModel(context).absolutePath)
        val req = Request.Builder().url("$backend/remove_bg")
            .post(okhttp3.RequestBody.create(null, body.toString().toByteArray()))
            .header("Content-Type", "application/json").build()
        http.newCall(req).execute().use { r ->
            val txt = r.body?.string() ?: ""
            if (!r.isSuccessful) throw IllegalStateException("remove_bg failed: ${txt.take(200)}")
            return decodeB64(JSONObject(txt).getString("image"))
        }
    }

    // ------------------------------------------------------------ post-processing

    private fun pixels(b: Bitmap): IntArray { val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height); return px }
    private fun fromPixels(px: IntArray, w: Int, h: Int): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w, 0, 0, w, h) }

    /** Background colour of an opaque picture (median of its outer frame). */
    fun backgroundColor(b: Bitmap): Int = io.github.xororz.localdream.data.EaselClean.borderColor(pixels(b), b.width, b.height).first

    /** Removes the light halo a cut-out keeps from its old background [bg]. */
    fun defringe(cut: Bitmap, bg: Int): Bitmap =
        fromPixels(io.github.xororz.localdream.data.EaselClean.defringe(pixels(cut), cut.width, cut.height, bg), cut.width, cut.height)

    /** Removes small detached marks in the corners (fake signatures). Returns the picture and how many marks went. */
    fun cleanCorners(b: Bitmap): Pair<Bitmap, Int> {
        val alpha = b.hasAlpha() && pixels(b).any { (it ushr 24) < 250 }
        val (px, n) = io.github.xororz.localdream.data.EaselClean.cleanCorners(pixels(b), b.width, b.height, alpha)
        return (if (n > 0) fromPixels(px, b.width, b.height) else b) to n
    }

    /** True when the picture already has see-through parts (a cut-out). */
    fun isCutOut(b: Bitmap): Boolean = b.hasAlpha() && pixels(b).any { (it ushr 24) < 250 }

    /** True when the picture looks like a line drawing (little dark ink on a light page). */
    fun isLineGuide(b: Bitmap): Boolean = io.github.xororz.localdream.data.EaselClean.inkShare(pixels(b)) < 0.25f

    /** Line drawing -> white lines on black for a line-art / scribble ControlNet. */
    fun linesControl(b: Bitmap, thicken: Int): Bitmap =
        fromPixels(io.github.xororz.localdream.data.EaselClean.linesControl(pixels(b), b.width, b.height, thicken), b.width, b.height)

    /** Crops to the visible (alpha) content. */
    fun trim(bmp: Bitmap, alphaMin: Int = 10): Bitmap {
        if (!bmp.hasAlpha()) return bmp
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        var x0 = w
        var y0 = h
        var x1 = -1
        var y1 = -1
        for (y in 0 until h) for (x in 0 until w) {
            if ((px[y * w + x] ushr 24) >= alphaMin) {
                if (x < x0) x0 = x
                if (x > x1) x1 = x
                if (y < y0) y0 = y
                if (y > y1) y1 = y
            }
        }
        if (x1 < 0) return bmp
        return Bitmap.createBitmap(bmp, x0, y0, x1 - x0 + 1, y1 - y0 + 1)
    }

    /** Fits content into an exact w x h canvas with padding, keeping aspect. */
    fun fitInto(bmp: Bitmap, w: Int, h: Int, padFrac: Float, pixel: Boolean): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val availW = w * (1 - 2 * padFrac)
        val availH = h * (1 - 2 * padFrac)
        val s = min(availW / bmp.width, availH / bmp.height)
        val dw = max(1, (bmp.width * s).roundToInt())
        val dh = max(1, (bmp.height * s).roundToInt())
        val scaled = if (pixel) downscalePixel(bmp, dw, dh) else Bitmap.createScaledBitmap(bmp, dw, dh, true)
        Canvas(out).drawBitmap(scaled, ((w - dw) / 2).toFloat(), ((h - dh) / 2).toFloat(), null)
        return out
    }

    /** Box-average downscale (crisp small icons / pixel art). */
    fun downscalePixel(bmp: Bitmap, w: Int, h: Int): Bitmap {
        if (w >= bmp.width || h >= bmp.height) return Bitmap.createScaledBitmap(bmp, w, h, false)
        val sw = bmp.width
        val sh = bmp.height
        val src = IntArray(sw * sh)
        bmp.getPixels(src, 0, sw, 0, 0, sw, sh)
        val dst = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val sx0 = x * sw / w
            val sx1 = max(sx0 + 1, (x + 1) * sw / w)
            val sy0 = y * sh / h
            val sy1 = max(sy0 + 1, (y + 1) * sh / h)
            var a = 0L
            var r = 0L
            var g = 0L
            var b = 0L
            var n = 0L
            for (yy in sy0 until sy1) for (xx in sx0 until sx1) {
                val p = src[yy * sw + xx]
                val pa = (p ushr 24).toLong()
                a += pa
                r += ((p shr 16) and 0xFF) * pa
                g += ((p shr 8) and 0xFF) * pa
                b += (p and 0xFF) * pa
                n++
            }
            val aa = (a / n).toInt()
            dst[y * w + x] = if (a == 0L) 0 else Color.argb(aa, (r / a).toInt(), (g / a).toInt(), (b / a).toInt())
        }
        return Bitmap.createBitmap(dst, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Snaps every visible pixel to the nearest palette color (hex list). */
    fun palette(bmp: Bitmap, hex: List<String>): Bitmap {
        val pal = hex.map { Color.parseColor(if (it.startsWith("#")) it else "#$it") }
        if (pal.isEmpty()) return bmp
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.copy(Bitmap.Config.ARGB_8888, false).getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val p = px[i]
            val a = p ushr 24
            if (a == 0) continue
            var best = pal[0]
            var bd = Int.MAX_VALUE
            for (c in pal) {
                val dr = ((p shr 16) and 0xFF) - Color.red(c)
                val dg = ((p shr 8) and 0xFF) - Color.green(c)
                val db = (p and 0xFF) - Color.blue(c)
                val d = 2 * dr * dr + 4 * dg * dg + 3 * db * db
                if (d < bd) {
                    bd = d
                    best = c
                }
            }
            px[i] = (a shl 24) or (best and 0xFFFFFF)
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Rolls the image by half (for seamless repair) and returns the cross mask to repaint. */
    fun rollHalf(bmp: Bitmap): Bitmap {
        val w = bmp.width
        val h = bmp.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val hw = w / 2
        val hh = h / 2
        c.drawBitmap(bmp, Rect(hw, hh, w, h), Rect(0, 0, w - hw, h - hh), null)
        c.drawBitmap(bmp, Rect(0, hh, hw, h), Rect(w - hw, 0, w, h - hh), null)
        c.drawBitmap(bmp, Rect(hw, 0, w, hh), Rect(0, h - hh, w - hw, h), null)
        c.drawBitmap(bmp, Rect(0, 0, hw, hh), Rect(w - hw, h - hh, w, h), null)
        return out
    }

    /** Blurs a hard mask (down/up scale) so the repaint blends in. */
    fun softMask(m: Bitmap): Bitmap {
        val small = Bitmap.createScaledBitmap(m, max(1, m.width / 16), max(1, m.height / 16), true)
        return Bitmap.createScaledBitmap(small, m.width, m.height, true)
    }

    /** Mean absolute RGB difference of two same-size bitmaps in a rectangle. */
    fun meanDiff(a: Bitmap, b: Bitmap, x: Int, y: Int, w: Int, h: Int): Double {
        val n = w * h
        val pa = IntArray(n)
        val pb = IntArray(n)
        a.getPixels(pa, 0, w, x, y, w, h)
        b.getPixels(pb, 0, w, x, y, w, h)
        var sum = 0L
        for (i in 0 until n) {
            sum += kotlin.math.abs(((pa[i] shr 16) and 0xFF) - ((pb[i] shr 16) and 0xFF)) +
                kotlin.math.abs(((pa[i] shr 8) and 0xFF) - ((pb[i] shr 8) and 0xFF)) +
                kotlin.math.abs((pa[i] and 0xFF) - (pb[i] and 0xFF))
        }
        return sum / (3.0 * n)
    }

    fun crossMask(w: Int, h: Int, band: Int): Bitmap {
        val m = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(m)
        c.drawColor(Color.BLACK)
        val p = Paint().apply { color = Color.WHITE }
        c.drawRect((w / 2 - band).toFloat(), 0f, (w / 2 + band).toFloat(), h.toFloat(), p)
        c.drawRect(0f, (h / 2 - band).toFloat(), w.toFloat(), (h / 2 + band).toFloat(), p)
        return m
    }

    /**
     * Android 9-patch: adds the 1 px marker border. insets = stretch borders
     * [left, top, right, bottom] in pixels (the corners keep their size).
     */
    fun ninePatch(bmp: Bitmap, l: Int, t: Int, r: Int, b: Int): Bitmap {
        val w = bmp.width
        val h = bmp.height
        val out = Bitmap.createBitmap(w + 2, h + 2, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawBitmap(bmp, 1f, 1f, null)
        val black = Color.BLACK
        for (x in (1 + l) until (1 + w - r)) { out.setPixel(x, 0, black); out.setPixel(x, h + 1, black) }
        for (y in (1 + t) until (1 + h - b)) { out.setPixel(0, y, black); out.setPixel(w + 1, y, black) }
        return out
    }

    /** Packs images into a grid atlas; returns the sheet and a frame map. */
    fun spriteSheet(images: List<Pair<String, Bitmap>>, cols: Int, cell: Int, pad: Int): Pair<Bitmap, JSONObject> {
        val n = images.size
        val c = cols.coerceIn(1, n.coerceAtLeast(1))
        val rows = ceil(n / c.toDouble()).toInt()
        val step = cell + pad
        val out = Bitmap.createBitmap(c * step - pad, rows * step - pad, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val frames = JSONObject()
        images.forEachIndexed { i, (name, b) ->
            val x = (i % c) * step
            val y = (i / c) * step
            val sc = min(cell / b.width.toFloat(), cell / b.height.toFloat())
            val dw = max(1, (b.width * sc).roundToInt())
            val dh = max(1, (b.height * sc).roundToInt())
            val sb = Bitmap.createScaledBitmap(b, dw, dh, true)
            canvas.drawBitmap(sb, (x + (cell - dw) / 2).toFloat(), (y + (cell - dh) / 2).toFloat(), null)
            frames.put(name, JSONObject().put("x", x).put("y", y).put("w", cell).put("h", cell))
        }
        return out to JSONObject().put("frames", frames).put("cell", cell).put("columns", c).put("padding", pad)
    }

    // ------------------------------------------------------------ faces

    /** [eyes] = distance between the eyes as seen from the front. [roll] in degrees, [yaw] = nose offset in eye distances (null = not known). */
    data class Face(val cx: Float, val cy: Float, val eyes: Float, val roll: Float = 0f, val yaw: Float? = null)

    /**
     * 2.32: one face from the pose finder's head points (nose, eyes, ears), or null when the head shows no face
     * (a person seen from behind). Works for turned and tilted heads: the size is the largest of the eye, ear and
     * nose-to-ear distances, each changed to the frontal eye distance. Android's own finder knows only frontal eyes and
     * often measures them wrong or sees a face in leaves.
     */
    fun faceFromPoints(kp: Array<FloatArray>, minScore: Float = 0.45f): Face? {
        fun ok(i: Int) = kp[i][2] >= minScore
        fun d(a: Int, b: Int) = Math.hypot((kp[a][0] - kp[b][0]).toDouble(), (kp[a][1] - kp[b][1]).toDouble()).toFloat()
        val twoEyes = ok(1) && ok(2)
        if (!ok(0) || !(ok(1) || ok(2))) return null
        var e = 0f
        if (twoEyes) e = maxOf(e, d(1, 2))
        if (ok(3) && ok(4)) e = maxOf(e, d(3, 4) / 2.3f)
        for (i in 3..4) if (ok(i)) e = maxOf(e, d(0, i) / 1.7f)
        if (e < 3f) return null
        val seen = (0..4).filter { ok(it) }
        val cx = (seen.minOf { kp[it][0] } + seen.maxOf { kp[it][0] }) / 2f
        val eyeY = if (twoEyes) (kp[1][1] + kp[2][1]) / 2f else kp[if (ok(1)) 1 else 2][1]
        if (!twoEyes) return Face(cx, eyeY, e, 0f, 1f)
        // the person's left eye (point 1) is on the right side of the picture
        val l = if (kp[1][0] <= kp[2][0]) 1 else 2; val r = 3 - l
        val roll = Math.toDegrees(Math.atan2((kp[r][1] - kp[l][1]).toDouble(), (kp[r][0] - kp[l][0]).toDouble())).toFloat()
        val ux = (kp[r][0] - kp[l][0]) / d(1, 2).coerceAtLeast(1f); val uy = (kp[r][1] - kp[l][1]) / d(1, 2).coerceAtLeast(1f)
        val mx = (kp[1][0] + kp[2][0]) / 2f; val my = eyeY
        return Face(if (seen.any { it >= 3 }) cx else mx, eyeY, e, roll, ((kp[0][0] - mx) * ux + (kp[0][1] - my) * uy) / e)
    }

    /** 2.32: the faces to repair. The pose finder decides; Android's finder is used only when the pose finder cannot run. Biggest first. */
    fun faceSpots(c: Context, backend: String, img: Bitmap): List<Face> {
        val people = runCatching { io.github.xororz.localdream.data.EaselPose.find(c, backend, img) }.getOrNull()
            ?: return findFacesOld(img).sortedByDescending { it.eyes }
        return people.mapNotNull { faceFromPoints(it.kp) }.sortedByDescending { it.eyes }
    }

    /** Part of the face box (short side) around the whole head: hair, chin and a little neck and background, so the model sees a head and not a cut-off piece. */
    const val FACE_BOX = 5.4f
    /** Solid and outer edge of the repaint oval in a face box: the face and hairline are inside, the box border is not touched. */
    const val FACE_SOLID = 0.62f
    const val FACE_EDGE = 0.93f

    /**
     * 2.32: is the repainted face still the same face in the same place? Checked with the pose finder on both crops:
     * the eyes must stay where they were and keep their distance and tilt.
     * True = keep it. When the finder saw no face before, there is nothing to compare (true).
     */
    fun faceHeld(before: Face?, after: Face?): Boolean {
        if (before == null) return true
        if (after == null) return false
        val move = Math.hypot((before.cx - after.cx).toDouble(), (before.cy - after.cy).toDouble())
        return move < before.eyes * 0.45 && after.eyes / before.eyes in 0.72f..1.38f && Math.abs(before.roll - after.roll) < 14f
    }

    /** LoRA names in a connector job ("loras" as a list of {name} or names, or as JSON text). */
    fun loraNames(p: JSONObject): List<String> = runCatching {
        val a = when (val v = p.opt("loras")) { is org.json.JSONArray -> v; is String -> org.json.JSONArray(v); else -> return emptyList() }
        (0 until a.length()).map { i -> (a.opt(i) as? JSONObject)?.optString("name") ?: a.optString(i) }
    }.getOrDefault(emptyList())

    /** Set when the app starts, so the face finder can use the pose model everywhere. */
    @Volatile var app: Context? = null
    @Volatile private var lastFaces: Triple<java.lang.ref.WeakReference<Bitmap>, Int, List<Face>>? = null

    /**
     * 2.33: the one face finder of the whole app (Create, Edit, Stories, the connector). It asks the pose model, which knows turned and
     * tilted heads and does not see faces in leaves. Android's old finder is used only when the pose model cannot answer.
     */
    fun findFaces(bmp: Bitmap, max: Int = 4): List<Face> {
        lastFaces?.let { (r, g, l) -> if (r.get() === bmp && g == bmp.generationId) return l.take(max) }
        val c = app
        val out = if (c == null) null else {
            var got: List<Face>? = null
            // some callers are on the screen's own thread, where a network call is not allowed
            val t = Thread { got = runCatching { io.github.xororz.localdream.data.EaselPose.find(c, "http://127.0.0.1:8081", bmp).mapNotNull { faceFromPoints(it.kp) }.sortedByDescending { it.eyes } }.getOrNull() }
            t.start(); t.join(if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) 3500L else 20_000L)
            got
        } ?: return findFacesOld(bmp, max)
        // a very close face may show no body to the pose model: for finding and protecting a face, the old finder may still answer
        if (out.isEmpty()) return findFacesOld(bmp, max)
        lastFaces = Triple(java.lang.ref.WeakReference(bmp), bmp.generationId, out)
        return out.take(max)
    }

    /**
     * 2.33: pastes a repainted area back through its mask. The engine's colours shift a little on every repaint; the part around the mask was
     * not meant to change, so it shows the shift, and the patch is corrected by it. No visible patch edge.
     */
    fun pasteClean(base: Bitmap, patch: Bitmap, rect: Rect, softCrop: Bitmap): Bitmap {
        val w = rect.width(); val h = rect.height(); val n = w * h
        val p = Bitmap.createScaledBitmap(patch, w, h, true).copy(Bitmap.Config.ARGB_8888, true)
        val m = if (softCrop.width == w && softCrop.height == h) softCrop else Bitmap.createScaledBitmap(softCrop, w, h, true)
        val a = IntArray(n); base.getPixels(a, 0, w, rect.left, rect.top, w, h)
        val b = IntArray(n); p.getPixels(b, 0, w, 0, 0, w, h)
        val k = IntArray(n); m.getPixels(k, 0, w, 0, 0, w, h)
        val off = ringShift(a, b, k) ?: return pasteMasked(base, p, rect, m)
        for (i in 0 until n) b[i] = Color.rgb(((b[i] shr 16 and 255) + off[0]).coerceIn(0, 255), ((b[i] shr 8 and 255) + off[1]).coerceIn(0, 255), ((b[i] and 255) + off[2]).coerceIn(0, 255))
        p.setPixels(b, 0, w, 0, 0, w, h)
        return pasteMasked(base, p, rect, m)
    }
    /** Mean colour shift (r, g, b) of the pixels outside the mask, or null when too few are outside. */
    fun ringShift(base: IntArray, patch: IntArray, mask: IntArray): IntArray? {
        var c = 0; val s = LongArray(3)
        for (i in base.indices) if ((mask[i] shr 16 and 255) < 8) { c++
            s[0] += ((base[i] shr 16 and 255) - (patch[i] shr 16 and 255)).toLong(); s[1] += ((base[i] shr 8 and 255) - (patch[i] shr 8 and 255)).toLong(); s[2] += ((base[i] and 255) - (patch[i] and 255)).toLong() }
        if (c < base.size / 33) return null
        return IntArray(3) { (s[it] / c).toInt().coerceIn(-20, 20) }
    }

    /** 2.33: mean colour change (0..255) inside the white part of a mask. */
    fun changeIn(a: Bitmap, b: Bitmap, mask: Bitmap): Double {
        val k = 256f / maxOf(a.width, a.height); val w = (a.width * k).toInt().coerceAtLeast(8); val h = (a.height * k).toInt().coerceAtLeast(8); val n = w * h
        fun px(x: Bitmap) = IntArray(n).also { Bitmap.createScaledBitmap(x, w, h, true).getPixels(it, 0, w, 0, 0, w, h) }
        val p = px(a); val q = px(b); val m = px(mask); var c = 0; var s = 0L
        for (i in 0 until n) if ((m[i] shr 16 and 255) > 127) { c++
            s += Math.abs((p[i] shr 16 and 255) - (q[i] shr 16 and 255)) + Math.abs((p[i] shr 8 and 255) - (q[i] shr 8 and 255)) + Math.abs((p[i] and 255) - (q[i] and 255)) }
        return if (c == 0) 255.0 else s / (3.0 * c)
    }

    /**
     * 2.33: did a body break in an edit? Joints that were clear before must still be there and near the same place.
     * Returns the part (0..1) of the joints that were lost or moved more than an eighth of the body.
     */
    fun bodyDrift(before: Array<FloatArray>, after: Array<FloatArray>?): Float {
        val clear = before.indices.filter { before[it][2] >= 0.6f }
        if (clear.size < 5) return 0f
        if (after == null) return 1f
        val size = maxOf(clear.maxOf { before[it][1] } - clear.minOf { before[it][1] }, clear.maxOf { before[it][0] } - clear.minOf { before[it][0] })
        return clear.count { after[it][2] < 0.25f || Math.hypot((after[it][0] - before[it][0]).toDouble(), (after[it][1] - before[it][1]).toDouble()) > size / 8.0 } / clear.size.toFloat()
    }

    private fun findFacesOld(bmp: Bitmap, max: Int = 4): List<Face> {
        val w = bmp.width and 1.inv()
        val src = if (w == bmp.width) bmp else Bitmap.createBitmap(bmp, 0, 0, w, bmp.height)
        val rgb565 = src.copy(Bitmap.Config.RGB_565, false)
        val found = arrayOfNulls<FaceDetector.Face>(max)
        val n = FaceDetector(rgb565.width, rgb565.height, max).findFaces(rgb565, found)
        val out = ArrayList<Face>()
        for (i in 0 until n) {
            val f = found[i] ?: continue
            if (f.confidence() < 0.4f) continue   // 2.31: 0.3 let trees and shadows through as "faces"
            val p = android.graphics.PointF()
            f.getMidPoint(p)
            out.add(Face(p.x, p.y, f.eyesDistance()))
        }
        return out
    }

    /** Inpaint mask that protects faces: white = repaint, black (soft) = keep. */
    fun keepFaceMask(w: Int, h: Int, faces: List<Face>): Bitmap {
        val m = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(m)
        c.drawColor(Color.WHITE)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        for (f in faces) {
            val cy = f.cy + f.eyes * 0.35f
            c.drawOval(RectF(f.cx - f.eyes * 1.7f, cy - f.eyes * 2.2f, f.cx + f.eyes * 1.7f, cy + f.eyes * 1.9f), p)
        }
        val small = Bitmap.createScaledBitmap(m, max(1, w / 6), max(1, h / 6), true)
        return Bitmap.createScaledBitmap(small, w, h, true)
    }

    /** Crop box around a face with the image's aspect ratio, clamped to the image. */
    fun faceBoxAspect(f: Face, w: Int, h: Int, aspect: Float = h / w.toFloat()): Rect {
        // 2.32: the SHORT side holds the whole head. Before, the width was fixed and the height followed the picture
        // shape, so on a wide picture the box cut off the chin and the forehead and the model squeezed a head into it.
        val short = (f.eyes * FACE_BOX).coerceAtLeast(64f)
        var bw = (if (aspect <= 1f) short / aspect else short).roundToInt()
        var bh = (if (aspect <= 1f) short else short * aspect).roundToInt()
        if (bw > w) { bw = w; bh = (bw * aspect).roundToInt().coerceAtMost(h) }
        if (bh > h) { bh = h; bw = (bh / aspect).roundToInt().coerceAtMost(w) }
        val cx = f.cx.roundToInt()
        val cy = (f.cy + f.eyes * 0.15f).roundToInt()
        val x0 = (cx - bw / 2).coerceIn(0, w - bw)
        val y0 = (cy - bh / 2).coerceIn(0, h - bh)
        return Rect(x0, y0, x0 + bw, y0 + bh)
    }

    /** Square crop box around a face, clamped to the image. */
    fun faceBox(f: Face, w: Int, h: Int): Rect {
        val size = min(min(w, h), (f.eyes * 3.4f).roundToInt().coerceAtLeast(48))
        val cx = f.cx.roundToInt()
        val cy = (f.cy + f.eyes * 0.35f).roundToInt()
        val x0 = (cx - size / 2).coerceIn(0, w - size)
        val y0 = (cy - size / 2).coerceIn(0, h - size)
        return Rect(x0, y0, x0 + size, y0 + size)
    }

    /** Pastes [patch] into [base] at [box] with a soft round edge. */
    fun pasteSoft(base: Bitmap, patch: Bitmap, box: Rect): Bitmap {
        val out = base.copy(Bitmap.Config.ARGB_8888, true)
        val sized = Bitmap.createScaledBitmap(patch, box.width(), box.height(), true)
        val layer = Bitmap.createBitmap(box.width(), box.height(), Bitmap.Config.ARGB_8888)
        val lc = Canvas(layer)
        lc.drawBitmap(sized, 0f, 0f, null)
        val r = box.width() / 2f
        val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                r, r, r, intArrayOf(Color.BLACK, Color.BLACK, Color.TRANSPARENT),
                floatArrayOf(0f, 0.72f, 1f), Shader.TileMode.CLAMP,
            )
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
        lc.drawRect(0f, 0f, box.width().toFloat(), box.height().toFloat(), maskPaint)
        Canvas(out).drawBitmap(layer, box.left.toFloat(), box.top.toFloat(), null)
        return out
    }

    /**
     * Soft oval mask of size [w] x [h] that fits the box (white = repaint). Solid in the middle and
     * fully black at every edge, so a pasted patch never shows a straight line.
     */
    fun ovalMask(w: Int, h: Int, solid: Float = 0.5f, edge: Float = 0.92f): Bitmap {
        val px = IntArray(w * h)
        val cx = (w - 1) / 2f; val cy = (h - 1) / 2f
        for (y in 0 until h) for (x in 0 until w) {
            val half = minOf(w, h) / 2f   // 2.32: round, never stretched by a wide box
            val dx = (x - cx) / half; val dy = (y - cy) / half
            val d = Math.sqrt((dx * dx + dy * dy).toDouble()).toFloat()
            val t = ((edge - d) / (edge - solid)).coerceIn(0f, 1f)
            val v = (t * t * (3 - 2 * t) * 255).roundToInt()   // smooth step
            px[y * w + x] = Color.rgb(v, v, v)
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * Puts a repainted face back: matches its colours to the original first, then blends it with an oval
     * that fades to nothing before the box edge.
     */
    @Volatile var facesKept = 0   // 2.31: repaints thrown away by the drift check (read by the callers for their notes)
    /**
     * 2.31: how much the repainted face still looks like the face that was there: correlation of the
     * brightness pattern on a coarse grid (1 = same layout, near 0 or below = a different picture).
     * A repaint that lost the layout (second face, melted features, a tree turned into a face) is not pasted.
     */
    fun faceSameness(orig: Bitmap, patch: Bitmap): Double {
        val n = 24
        fun grid(b: Bitmap): DoubleArray {
            val s = Bitmap.createScaledBitmap(b, n, n, true); val px = IntArray(n * n); s.getPixels(px, 0, n, 0, 0, n, n)
            return DoubleArray(n * n) { 0.299 * ((px[it] shr 16) and 255) + 0.587 * ((px[it] shr 8) and 255) + 0.114 * (px[it] and 255) }
        }
        val a = grid(orig); val c = grid(patch)
        val ma = a.average(); val mc = c.average()
        var sab = 0.0; var saa = 0.0; var scc = 0.0
        for (i in a.indices) { val x = a[i] - ma; val y = c[i] - mc; sab += x * y; saa += x * x; scc += y * y }
        return if (saa < 1e-6 || scc < 1e-6) 1.0 else sab / Math.sqrt(saa * scc)
    }
    fun pasteFace(base: Bitmap, patch: Bitmap, box: Rect, guard: Boolean = true): Bitmap {
        val orig = Bitmap.createBitmap(base, box.left, box.top, box.width(), box.height())
        val sized = Bitmap.createScaledBitmap(patch, box.width(), box.height(), true)
        if (guard) {
            // compare the middle only: the border is never repainted and would hide a lost face
            val mw = box.width() / 4; val mh = box.height() / 4
            val mid = Rect(mw, mh, box.width() - mw, box.height() - mh)
            if (faceSameness(crop(orig, mid), crop(sized, mid)) < 0.6) { facesKept++; return base }
        }
        val matched = colorMatch(sized, orig, 0.85f)
        return pasteMasked(base, matched, box, ovalMask(box.width(), box.height(), FACE_SOLID, FACE_EDGE))
    }

    /**
     * 2.32: puts a reference face onto a painted head, lined up by the eyes (place, size and tilt), inside a tight oval
     * so the painted hair and head shape stay. Null when the two heads do not point the same way: a front face on a
     * turned head is what gave a crooked double face.
     */
    fun alignFace(base: Bitmap, target: Face, ref: Bitmap, rf: Face, hair: Boolean = false): Bitmap? {
        if (Math.abs((target.yaw ?: 0f) - (rf.yaw ?: 0f)) > 0.18f || Math.abs(target.yaw ?: 0f) > 0.3f) return null
        if (rf.eyes < target.eyes * 0.6f) return null   // too small: it would be blurry
        // an approved character sheet also gives the hair: a wider oval, only when both heads look at the camera
        val withHair = hair && Math.abs(target.yaw ?: 1f) < 0.12f && Math.abs(rf.yaw ?: 1f) < 0.12f
        val half = (target.eyes * (if (withHair) 2.7f else 2.1f)).roundToInt()
        val box = Rect((target.cx - half).roundToInt(), (target.cy + target.eyes * 0.3f - half).roundToInt(), 0, 0)
        box.right = box.left + half * 2; box.bottom = box.top + half * 2
        if (box.left < 0 || box.top < 0 || box.right > base.width || box.bottom > base.height) return null
        val layer = Bitmap.createBitmap(half * 2, half * 2, Bitmap.Config.ARGB_8888)
        val s = target.eyes / rf.eyes
        val m = android.graphics.Matrix().apply {
            postTranslate(-rf.cx, -rf.cy); postScale(s, s); postRotate(target.roll - rf.roll)
            postTranslate(target.cx - box.left, target.cy - box.top)
        }
        val under = crop(base, box)
        Canvas(layer).apply { drawBitmap(under, 0f, 0f, null); drawBitmap(ref, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)) }
        return pasteMasked(base, colorMatch(layer, under, 0.9f), box, ovalMask(half * 2, half * 2, if (withHair) 0.6f else 0.42f, if (withHair) 0.95f else 0.86f))
    }

    // ------------------------------------------------------------ img2img helpers

    /** Centre crop to [aspect] (w/h) so a photo is never squashed. */
    fun cropRectToAspect(w: Int, h: Int, aspect: Float): Rect {
        return if (w / h.toFloat() > aspect) {
            val nw = (h * aspect).roundToInt().coerceIn(1, w); val x = (w - nw) / 2; Rect(x, 0, x + nw, h)
        } else {
            val nh = (w / aspect).roundToInt().coerceIn(1, h); val y = (h - nh) / 2; Rect(0, y, w, y + nh)
        }
    }

    fun crop(bmp: Bitmap, r: Rect): Bitmap = Bitmap.createBitmap(bmp, r.left, r.top, r.width(), r.height())

    /** Moves the colours of [img] toward [ref] (per-channel mean and spread), by [amount] 0..1. */
    fun colorMatch(img: Bitmap, ref: Bitmap, amount: Float = 0.8f): Bitmap {
        val w = img.width; val h = img.height
        val r = if (ref.width == w && ref.height == h) ref else Bitmap.createScaledBitmap(ref, w, h, true)
        val a = IntArray(w * h); img.getPixels(a, 0, w, 0, 0, w, h)
        val b = IntArray(w * h); r.getPixels(b, 0, w, 0, 0, w, h)
        val mA = DoubleArray(3); val mB = DoubleArray(3); val sA = DoubleArray(3); val sB = DoubleArray(3)
        val sh = intArrayOf(16, 8, 0)
        for (i in a.indices) for (c in 0..2) { mA[c] += (a[i] shr sh[c] and 0xFF).toDouble(); mB[c] += (b[i] shr sh[c] and 0xFF).toDouble() }
        for (c in 0..2) { mA[c] /= a.size; mB[c] /= a.size }
        for (i in a.indices) for (c in 0..2) {
            val da = (a[i] shr sh[c] and 0xFF) - mA[c]; val db = (b[i] shr sh[c] and 0xFF) - mB[c]
            sA[c] += da * da; sB[c] += db * db
        }
        val k = DoubleArray(3) { c -> (Math.sqrt(sB[c] / a.size) / Math.sqrt(sA[c] / a.size).coerceAtLeast(1.0)).coerceIn(0.6, 1.6) }
        for (i in a.indices) {
            val v = IntArray(3) { c ->
                val x = (a[i] shr sh[c] and 0xFF).toDouble()
                val t = (x - mA[c]) * k[c] + mB[c]
                (x + (t - x) * amount).roundToInt().coerceIn(0, 255)
            }
            a[i] = Color.rgb(v[0], v[1], v[2])
        }
        return Bitmap.createBitmap(a, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Engine mask (white = repaint) from a soft "keep" mask (white = keep). Null when nothing is kept. */
    fun repaintMaskFromKeep(keepSoft: Bitmap): Bitmap? {
        val w = keepSoft.width; val h = keepSoft.height
        val px = IntArray(w * h); keepSoft.getPixels(px, 0, w, 0, 0, w, h)
        var any = false
        for (i in px.indices) {
            val k = px[i] shr 16 and 0xFF
            if (k > 128) any = true
            px[i] = if (k > 128) Color.BLACK else Color.WHITE
        }
        return if (any) Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888) else null
    }

    /** Union (max) of two same-size grey masks. */
    fun maxMask(a: Bitmap, b: Bitmap): Bitmap {
        val w = a.width; val h = a.height
        val bb = if (b.width == w && b.height == h) b else Bitmap.createScaledBitmap(b, w, h, true)
        val pa = IntArray(w * h); a.getPixels(pa, 0, w, 0, 0, w, h)
        val pb = IntArray(w * h); bb.getPixels(pb, 0, w, 0, 0, w, h)
        for (i in pa.indices) { val v = maxOf(pa[i] shr 16 and 0xFF, pb[i] shr 16 and 0xFF); pa[i] = Color.rgb(v, v, v) }
        return Bitmap.createBitmap(pa, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Inverts a grey mask. */
    fun invertMask(m: Bitmap): Bitmap {
        val w = m.width; val h = m.height
        val p = IntArray(w * h); m.getPixels(p, 0, w, 0, 0, w, h)
        for (i in p.indices) { val v = 255 - (p[i] shr 16 and 0xFF); p[i] = Color.rgb(v, v, v) }
        return Bitmap.createBitmap(p, w, h, Bitmap.Config.ARGB_8888)
    }

    // ------------------------------------------------------------ Detail x2 (tiles)

    /** Top-left corners of overlapping tiles of size [t] covering [total]. */
    fun tileStarts(total: Int, t: Int, overlap: Int): List<Int> {
        if (total <= t) return listOf(0)
        val n = ceil((total - overlap).toDouble() / (t - overlap)).toInt().coerceAtLeast(2)
        val step = (total - t).toDouble() / (n - 1)
        return (0 until n).map { (it * step).roundToInt() }
    }

    /** Blends repainted tiles back into one picture with linear ramps in the overlaps. */
    fun blendTiles(w: Int, h: Int, tiles: List<Triple<Bitmap, Int, Int>>, overlap: Int): Bitmap {
        val acc = FloatArray(w * h * 3); val wsum = FloatArray(w * h)
        for ((bmp, x0, y0) in tiles) {
            val tw = bmp.width; val th = bmp.height
            val px = IntArray(tw * th); bmp.getPixels(px, 0, tw, 0, 0, tw, th)
            for (y in 0 until th) {
                val gy = y0 + y; if (gy !in 0 until h) continue
                val wy = minOf(1f, (minOf(y, th - 1 - y) + 1f) / overlap.coerceAtLeast(1))
                for (x in 0 until tw) {
                    val gx = x0 + x; if (gx !in 0 until w) continue
                    val wx = minOf(1f, (minOf(x, tw - 1 - x) + 1f) / overlap.coerceAtLeast(1))
                    val wt = wx * wy
                    val c = px[y * tw + x]; val i = gy * w + gx
                    acc[i * 3] += (c shr 16 and 0xFF) * wt; acc[i * 3 + 1] += (c shr 8 and 0xFF) * wt; acc[i * 3 + 2] += (c and 0xFF) * wt
                    wsum[i] += wt
                }
            }
        }
        val out = IntArray(w * h)
        for (i in out.indices) {
            val ws = wsum[i].coerceAtLeast(1e-6f)
            out[i] = Color.rgb((acc[i * 3] / ws).roundToInt().coerceIn(0, 255), (acc[i * 3 + 1] / ws).roundToInt().coerceIn(0, 255), (acc[i * 3 + 2] / ws).roundToInt().coerceIn(0, 255))
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Expand: puts [b] on a bigger canvas. Returns the canvas and a mask (white = new area, with a small overlap into the picture). */
    fun expandCanvas(b: Bitmap, cw: Int, ch: Int, dx: Int, dy: Int, dw: Int, dh: Int): Pair<Bitmap, Bitmap> {
        val canvas = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        val c = Canvas(canvas); c.drawColor(Color.rgb(128, 128, 128))
        c.drawBitmap(b, null, Rect(dx, dy, dx + dw, dy + dh), Paint(Paint.FILTER_BITMAP_FLAG))
        val mask = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        val mc = Canvas(mask); mc.drawColor(Color.WHITE)
        val ov = maxOf(6, minOf(dw, dh) / 40)
        val l = if (dx > 0) dx + ov else 0
        val t = if (dy > 0) dy + ov else 0
        val r = if (dx + dw < cw) dx + dw - ov else cw
        val btm = if (dy + dh < ch) dy + dh - ov else ch
        mc.drawRect(Rect(l, t, r, btm), Paint().apply { color = Color.BLACK })
        return canvas to mask
    }

    // ------------------------------------------------------------ Fix (spot inpaint)

    /** Bounding box of the white area in a mask, or null when it is empty. */
    fun maskBounds(mask: Bitmap): Rect? {
        val w = mask.width; val h = mask.height
        val px = IntArray(w * h); mask.getPixels(px, 0, w, 0, 0, w, h)
        var l = w; var t = h; var r = -1; var b = -1
        for (y in 0 until h) for (x in 0 until w) if ((px[y * w + x] shr 16 and 0xFF) > 127) {
            if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y
        }
        return if (r < 0) null else Rect(l, t, r + 1, b + 1)
    }

    /** Region to repaint around [b]: padded for context, at the engine's aspect, inside the image. */
    fun fixRegion(w: Int, h: Int, b: Rect, aspect: Float): Rect {
        val pad = maxOf(b.width(), b.height()) * 0.6f + 16f
        var cw = maxOf(b.width() + 2 * pad, minOf(w, h) * 0.3f)
        var ch = maxOf(b.height() + 2 * pad, minOf(w, h) * 0.3f)
        if (cw / ch < aspect) cw = ch * aspect else ch = cw / aspect
        if (cw > w) { cw = w.toFloat(); ch = cw / aspect }
        if (ch > h) { ch = h.toFloat(); cw = ch * aspect }
        val iw = cw.toInt().coerceIn(8, w); val ih = ch.toInt().coerceIn(8, h)
        val left = (b.centerX() - iw / 2).coerceIn(0, w - iw)
        val top = (b.centerY() - ih / 2).coerceIn(0, h - ih)
        return Rect(left, top, left + iw, top + ih)
    }

    /** Soft-edged copy of a mask: grows it a little and blurs the edge so repairs blend in. */
    fun featherMask(mask: Bitmap, radius: Int): Bitmap {
        val r = radius.coerceAtLeast(1)
        val sw = maxOf(1, mask.width / r); val sh = maxOf(1, mask.height / r)
        var m = Bitmap.createScaledBitmap(mask, sw, sh, true)
        // grow: max over 3x3 at the small size
        val px = IntArray(sw * sh); m.getPixels(px, 0, sw, 0, 0, sw, sh)
        val grown = IntArray(sw * sh)
        for (y in 0 until sh) for (x in 0 until sw) {
            var v = 0
            for (dy in -1..1) for (dx in -1..1) {
                val xx = (x + dx).coerceIn(0, sw - 1); val yy = (y + dy).coerceIn(0, sh - 1)
                v = maxOf(v, px[yy * sw + xx] shr 16 and 0xFF)
            }
            grown[y * sw + x] = Color.rgb(v, v, v)
        }
        m = Bitmap.createBitmap(grown, sw, sh, Bitmap.Config.ARGB_8888)
        return Bitmap.createScaledBitmap(m, mask.width, mask.height, true)
    }

    /** Hard black/white mask (white where [soft] is over a small threshold). */
    fun hardMask(soft: Bitmap): Bitmap {
        val w = soft.width; val h = soft.height
        val px = IntArray(w * h); soft.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) px[i] = if ((px[i] shr 16 and 0xFF) > 24) Color.WHITE else Color.BLACK
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Blends [patch] (scaled to [rect]) into [base] through the soft mask [softCrop] (rect-sized). */
    fun pasteMasked(base: Bitmap, patch: Bitmap, rect: Rect, softCrop: Bitmap): Bitmap {
        val out = base.copy(Bitmap.Config.ARGB_8888, true)
        val w = rect.width(); val h = rect.height()
        val p = Bitmap.createScaledBitmap(patch, w, h, true)
        val m = if (softCrop.width == w && softCrop.height == h) softCrop else Bitmap.createScaledBitmap(softCrop, w, h, true)
        val bp = IntArray(w * h); out.getPixels(bp, 0, w, rect.left, rect.top, w, h)
        val pp = IntArray(w * h); p.getPixels(pp, 0, w, 0, 0, w, h)
        val mp = IntArray(w * h); m.getPixels(mp, 0, w, 0, 0, w, h)
        for (i in bp.indices) {
            val a = (mp[i] shr 16 and 0xFF) / 255f
            if (a <= 0f) continue
            val b0 = bp[i]; val p0 = pp[i]
            fun mix(sh: Int) = (((b0 shr sh) and 0xFF) * (1 - a) + ((p0 shr sh) and 0xFF) * a).toInt()
            bp[i] = Color.rgb(mix(16), mix(8), mix(0))
        }
        out.setPixels(bp, 0, w, rect.left, rect.top, w, h)
        return out
    }

    // ------------------------------------------------------------ sheets + gallery

    /** Grid of thumbnails labelled with their seeds. */
    fun contactSheet(images: List<Bitmap>, labels: List<String>, cell: Int = 256): Bitmap {
        val n = images.size
        val cols = ceil(sqrt(n.toDouble())).toInt().coerceAtLeast(1)
        val rows = ceil(n / cols.toDouble()).toInt()
        val out = Bitmap.createBitmap(cols * cell, rows * cell, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.rgb(40, 40, 40))
        val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = cell / 11f }
        val bg = Paint().apply { color = Color.argb(170, 0, 0, 0) }
        images.forEachIndexed { i, b ->
            val x = (i % cols) * cell
            val y = (i / cols) * cell
            c.drawBitmap(Bitmap.createScaledBitmap(b, cell, cell, true), x.toFloat(), y.toFloat(), null)
            val label = labels.getOrElse(i) { "#$i" }
            c.drawRect(x.toFloat(), (y + cell - tp.textSize * 1.4f), (x + cell).toFloat(), (y + cell).toFloat(), bg)
            c.drawText(label, x + 6f, y + cell - tp.textSize * 0.4f, tp)
        }
        return out
    }

    /** Saves to Pictures/Easel/Claude. Best effort (returns null on failure). */
    fun saveToGallery(context: Context, bmp: Bitmap, name: String, folder: String = "Easel/Claude"): String? = try {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$name.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + folder)
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        uri?.let { u ->
            context.contentResolver.openOutputStream(u)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            "Pictures/$folder/$name.png"
        }
    } catch (e: Exception) {
        null
    }

    // ------------------------------------------------------------ result cache (for job ids)

    // 1.103: in the app's own files (not the cache Android may clear), since connector pictures are no longer copied to Pictures
    fun cacheDir(context: Context) = File(context.filesDir, "easel_results").apply { mkdirs() }

    /**
     * 2.18: keeps a picture for Claude and Grok under a short new ID (pic-xxxxxx) and returns it. They use it as
     * source_job_id. Long side capped at 2048 px. Also put in the Gallery folder like their own pictures.
     */
    fun keepForAi(context: Context, src: Bitmap): String {
        val m = maxOf(src.width, src.height)
        val bmp = if (m > 2048) Bitmap.createScaledBitmap(src, src.width * 2048 / m, src.height * 2048 / m, true) else src
        var id: String
        do { id = "pic-" + java.util.UUID.randomUUID().toString().replace("-", "").take(6) } while (File(cacheDir(context), "$id.png").exists())
        cacheResult(context, id, bmp, org.json.JSONObject().put("description", "Sent to Claude and Grok as $id"))
        return id
    }

    fun cacheResult(context: Context, id: String, bmp: Bitmap, p: org.json.JSONObject? = null, seed: Long? = null) {
        File(cacheDir(context), "$id.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // 1.106: every connector picture also goes into Easel's Gallery, folder "From Claude and Grok"
        runCatching { toAiFolder(context, bmp, p, seed, null) }
        runCatching { context.getSharedPreferences("easel_home", Context.MODE_PRIVATE).edit().putStringSet("ai_imported", (context.getSharedPreferences("easel_home", Context.MODE_PRIVATE).getStringSet("ai_imported", emptySet()) ?: emptySet()) + "$id.png").apply() }
        // Keep the newest 60 results (and their guides).
        cacheDir(context).listFiles()?.sortedByDescending { it.lastModified() }?.drop(120)?.forEach { it.delete() }
    }

    /** Saves one connector picture into the Gallery folder [HistoryManager.AI_FOLDER]. */
    fun toAiFolder(context: Context, bmp: Bitmap, p: org.json.JSONObject?, seed: Long?, at: Long?) {
        val model = p?.optString("model").orEmpty()
        val prompt = p?.optString("prompt").orEmpty().ifBlank { p?.optString("description").orEmpty() }
        val mode = if (p?.has("init_image_b64") == true || p?.has("init_job_id") == true) io.github.xororz.localdream.data.GenerationMode.IMG2IMG
            else io.github.xororz.localdream.data.GenerationMode.TXT2IMG
        val params = io.github.xororz.localdream.ui.screens.GenerationParameters(
            steps = p?.optInt("steps", 0) ?: 0, cfg = (p?.optDouble("cfg", 0.0) ?: 0.0).toFloat(), seed = seed,
            prompt = if (model.isNotBlank()) "[$model] $prompt" else prompt,
            negativePrompt = p?.optString("negative_prompt").orEmpty(), generationTime = null,
            width = bmp.width, height = bmp.height, runOnCpu = true,
            scheduler = p?.optString("scheduler").orEmpty().ifBlank { "-" }, mode = mode,
            loras = p?.optJSONArray("loras")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.joinToString(",") { o -> o.optString("name") + ":" + o.optDouble("weight", 0.8) } }.orEmpty(),
            modelUsed = model,
        )
        kotlinx.coroutines.runBlocking {
            io.github.xororz.localdream.data.HistoryManager(context).saveGeneratedImage(
                io.github.xororz.localdream.data.HistoryManager.AI_FOLDER, bmp, params, mode, at = at)
        }
    }

    /** One time: puts connector pictures made before 1.106 into the Gallery folder. */
    fun importOldAiPictures(context: Context): Int {
        val sp = context.getSharedPreferences("easel_home", Context.MODE_PRIVATE)
        val done = (sp.getStringSet("ai_imported", emptySet()) ?: emptySet()).toMutableSet()
        val files = listOf(cacheDir(context), File(context.cacheDir, "easel_results"))
            .flatMap { it.listFiles()?.toList() ?: emptyList() }
            .filter { it.name.endsWith(".png") && it.name !in done }
            .sortedBy { it.lastModified() }
        var n = 0
        for (f in files) {
            val b = android.graphics.BitmapFactory.decodeFile(f.absolutePath)
            if (b != null) { runCatching { toAiFolder(context, b, null, null, f.lastModified()); n++ }; b.recycle() }
            done += f.name
        }
        sp.edit().putStringSet("ai_imported", done).apply()
        return n
    }

    /** Remembers the guide drawing a result was made from, so later cut-outs can use its outline. */
    fun cacheGuide(context: Context, id: String, svg: String) {
        runCatching { File(cacheDir(context), "$id.svg").writeText(svg) }
    }

    /** The guide for a result id; batch items ("JOB_2") fall back to their job's guide. */
    fun cachedGuide(context: Context, id: String): String? {
        val d = cacheDir(context)
        File(d, "$id.svg").takeIf { it.exists() }?.let { return it.readText() }
        val base = id.substringBeforeLast('_', "")
        if (base.isNotEmpty()) File(d, "$base.svg").takeIf { it.exists() }?.let { return it.readText() }
        return null
    }

    /** Cuts [img] to the inside of the guide's outer outline (grown a few px, soft edge). */
    fun guideCut(img: Bitmap, svg: String, grow: Int = 4): Bitmap {
        val w = img.width; val h = img.height
        val g = renderSvg(svg, w, h)
        val gp = IntArray(w * h); g.getPixels(gp, 0, w, 0, 0, w, h)
        val s = maxOf(1, w / 512)
        val alpha = io.github.xororz.localdream.data.EaselClean.guideAlpha(gp, w, h, close = 2 * s, grow = grow * s, feather = 2 * s)
        val src = img.copy(Bitmap.Config.ARGB_8888, false)
        val px = IntArray(w * h); src.getPixels(px, 0, w, 0, 0, w, h)
        return fromPixels(io.github.xororz.localdream.data.EaselClean.applyAlpha(px, alpha), w, h)
    }

    fun cachedResult(context: Context, id: String): Bitmap? =
        File(cacheDir(context), "$id.png").takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.absolutePath) }

    // ------------------------------------------------------------ LoRA / model cards

    /** Reads kohya metadata: top trained tags (trigger words) and base model. */
    fun loraCard(f: File): JSONObject {
        val card = JSONObject().put("name", f.nameWithoutExtension).put("size_mb", f.length() / 1_000_000)
        try {
            RandomAccessFile(f, "r").use { raf ->
                val lenBytes = ByteArray(8)
                raf.readFully(lenBytes)
                var n = 0L
                for (i in 7 downTo 0) n = (n shl 8) or (lenBytes[i].toLong() and 0xFF)
                if (n <= 0 || n > 50_000_000) return card
                val hb = ByteArray(n.toInt())
                raf.readFully(hb)
                val header = JSONObject(String(hb))
                val meta = header.optJSONObject("__metadata__") ?: return card
                meta.optString("ss_sd_model_name").takeIf { it.isNotEmpty() }?.let { card.put("trained_on", it) }
                meta.optString("ss_network_dim").takeIf { it.isNotEmpty() }?.let { card.put("rank", it) }
                val freq = meta.optString("ss_tag_frequency")
                if (freq.isNotEmpty()) {
                    val counts = HashMap<String, Int>()
                    val o = JSONObject(freq)
                    for (ds in o.keys()) {
                        val tags = o.getJSONObject(ds)
                        for (t in tags.keys()) counts[t.trim()] = (counts[t.trim()] ?: 0) + tags.getInt(t)
                    }
                    val top = counts.entries.sortedByDescending { it.value }.take(10).map { it.key }
                    card.put("top_tags", JSONArray(top))
                }
                var hasTe = false
                for (k in header.keys()) if (k.startsWith("lora_te")) { hasTe = true; break }
                card.put("text_encoder", hasTe)
            }
        } catch (e: Exception) {
            card.put("card_error", e.message)
        }
        return card
    }

    fun loraCards(context: Context): JSONArray = JSONArray(LoraLibrary.list(context).map { loraCard(it) })

    /** Optional per-model note: models/<id>/easel_note.txt */
    fun modelNote(context: Context, id: String): String? =
        File(File(Model.getModelsDir(context), id), "easel_note.txt").takeIf { it.exists() }?.readText()?.trim()
}
