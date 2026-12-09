package io.github.xororz.localdream.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import io.github.xororz.localdream.service.EaselImport
import org.json.JSONArray
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * ControlNet for SD 1.5 (GPU/CPU models). The phone downloads the official
 * lllyasviel ControlNet (fp16 safetensors, ~720 MB) and converts it to an 8-bit MNN
 * model (~400 MB) with the engine's proven weight map.
 */
object EaselControl {
    data class Type(val id: String, val name: String, val repo: String, val what: String, val url: String? = null, val ldmNames: Boolean = false)

    val types = listOf(
        Type("canny", "Outlines (Canny)", "lllyasviel/control_v11p_sd15_canny", "Keeps the exact outlines of a picture. Best all-rounder for restyling."),
        Type("lineart", "Line art", "lllyasviel/control_v11p_sd15_lineart", "Follows clean lines, great for colouring sketches and drawings."),
        Type("scribble", "Scribble", "lllyasviel/control_v11p_sd15_scribble", "Turns a rough finger sketch into a picture."),
        Type("softedge", "Soft edges", "lllyasviel/control_v11p_sd15_softedge", "Keeps shapes loosely; more freedom than outlines."),
        // The official tile repo has only a .bin; use the fp16 safetensors copy (ldm names, renamed on the phone).
        Type("tile", "Tile (detail)", "lllyasviel/control_v11f1e_sd15_tile", "Adds detail while keeping the picture. Used by Detail ×2.",
            url = "https://huggingface.co/comfyanonymous/ControlNet-v1-1_fp16_safetensors/resolve/main/control_v11f1e_sd15_tile_fp16.safetensors",
            ldmNames = true),
    )

    fun dir(c: Context, id: String) = File(Model.getModelsDir(c), "controlnet/$id")
    fun installed(c: Context, id: String) = File(dir(c, id), "controlnet.mnn.weight").exists() && File(dir(c, id), "controlnet.mnn").exists()

    /** Downloads and converts one control type. [progress] gets short status lines. */
    fun install(c: Context, t: Type, progress: (String) -> Unit) {
        val d = dir(c, t.id); d.mkdirs()
        val st = File(d, "controlnet.safetensors")
        if (!st.exists() || st.length() < 600_000_000L) {
            val tmp = File(d, "controlnet.safetensors.part")
            EaselImport.download(t.url ?: "https://huggingface.co/${t.repo}/resolve/main/diffusion_pytorch_model.fp16.safetensors", tmp) { mb -> progress("Downloading ${t.name}: $mb MB of ~720") }
            if (t.ldmNames) {
                progress("Renaming ${t.name} weights…")
                val map = org.json.JSONObject(c.assets.open("easel/cn_ldm_to_diffusers.json").bufferedReader().readText())
                renameTensors(tmp, st, map); tmp.delete()
            } else tmp.renameTo(st)
        }
        progress("Converting ${t.name}…")
        c.assets.open("easel/controlnet_tpl.mnn").use { i -> File(d, "controlnet.mnn").outputStream().use { i.copyTo(it) } }
        val exe = File(c.applicationInfo.nativeLibraryDir, "libstable_diffusion_core.so")
        val pb = ProcessBuilder(listOf(exe.absolutePath, "--convert", d.absolutePath)).apply {
            directory(File(c.applicationInfo.nativeLibraryDir)); redirectErrorStream(true)
            environment()["LD_LIBRARY_PATH"] = listOf(c.applicationInfo.nativeLibraryDir, "/system/lib64", "/vendor/lib64").joinToString(":")
        }
        val p = pb.start()
        val log = StringBuilder()
        p.inputStream.bufferedReader().forEachLine { line -> log.appendLine(line); if (line.startsWith("ControlNet")) progress(line) }
        val code = p.waitFor()
        if (code != 0 || !File(d, "controlnet.mnn.weight").exists()) throw IllegalStateException("convert failed: ${log.toString().takeLast(300)}")
        st.delete()
        progress("${t.name} ready")
    }

    /** Copies a .safetensors file with its tensor names renamed by [map] (header only; data bytes unchanged). */
    fun renameTensors(src: File, dst: File, map: org.json.JSONObject) {
        java.io.RandomAccessFile(src, "r").use { raf ->
            val lb = ByteArray(8); raf.readFully(lb)
            val hlen = java.nio.ByteBuffer.wrap(lb).order(java.nio.ByteOrder.LITTLE_ENDIAN).long
            require(hlen in 2..100_000_000) { "not a safetensors file" }
            val hb = ByteArray(hlen.toInt()); raf.readFully(hb)
            val h = org.json.JSONObject(String(hb, Charsets.UTF_8))
            val out = org.json.JSONObject()
            var renamed = 0
            for (k in h.keys()) {
                val nk = if (k == "__metadata__") k else map.optString(k, "").ifEmpty { k }
                if (nk != k) renamed++
                out.put(nk, h.get(k))
            }
            require(renamed >= map.length() - 2) { "only $renamed of ${map.length()} names matched" }
            var nh = out.toString().toByteArray(Charsets.UTF_8)
            val pad = (8 - nh.size % 8) % 8
            if (pad > 0) nh = nh + ByteArray(pad) { ' '.code.toByte() }
            dst.outputStream().buffered(1 shl 20).use { o ->
                o.write(java.nio.ByteBuffer.allocate(8).order(java.nio.ByteOrder.LITTLE_ENDIAN).putLong(nh.size.toLong()).array())
                o.write(nh)
                val buf = ByteArray(1 shl 20)
                while (true) { val n = raf.read(buf); if (n <= 0) break; o.write(buf, 0, n) }
            }
        }
    }

    /**
     * Builds models/<id>/unet_cn.mnn: the ControlNet UNet graph with this model's 60 small
     * embedded weights copied in (the big weights stay shared in unet.mnn.weight).
     */
    fun ensureUnetCn(c: Context, modelId: String): File {
        val md = File(Model.getModelsDir(c), modelId)
        val out = File(md, "unet_cn.mnn")
        val src = File(md, "unet.mnn")
        if (out.exists() && out.lastModified() >= src.lastModified()) return out
        val tmp = File(md, "unet_cn.mnn.tmp")
        c.assets.open("easel/unet_cn.mnn").use { i -> tmp.outputStream().use { i.copyTo(it) } }
        val table = JSONArray(c.assets.open("easel/unet_cn_table.json").bufferedReader().use { it.readText() })
        RandomAccessFile(src, "r").use { from ->
            RandomAccessFile(tmp, "rw").use { to ->
                for (i in 0 until table.length()) {
                    val e = table.getJSONArray(i)
                    val oldOff = e.getLong(1); val newOff = e.getLong(2); val n = e.getInt(3)
                    val buf = ByteArray(n); from.seek(oldOff); from.readFully(buf); to.seek(newOff); to.write(buf)
                }
            }
        }
        tmp.renameTo(out)
        return out
    }

    // ------------------------------------------------------------ control pictures

    private fun gray(b: Bitmap): Triple<FloatArray, Int, Int> {
        val w = b.width; val h = b.height; val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
        return Triple(FloatArray(w * h) { val c = px[it]; 0.299f * (c shr 16 and 0xFF) + 0.587f * (c shr 8 and 0xFF) + 0.114f * (c and 0xFF) }, w, h)
    }

    private fun blur(g: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        val k = FloatArray(2 * r + 1) { val x = it - r; Math.exp(-(x * x) / (2.0 * (r / 2.0 + 0.5) * (r / 2.0 + 0.5))).toFloat() }
        val s = k.sum(); for (i in k.indices) k[i] /= s
        val t = FloatArray(w * h); val o = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) { var a = 0f; for (i in -r..r) a += g[y * w + (x + i).coerceIn(0, w - 1)] * k[i + r]; t[y * w + x] = a }
        for (y in 0 until h) for (x in 0 until w) { var a = 0f; for (i in -r..r) a += t[(y + i).coerceIn(0, h - 1) * w + x] * k[i + r]; o[y * w + x] = a }
        return o
    }

    private fun toBitmap(v: FloatArray, w: Int, h: Int): Bitmap {
        val px = IntArray(w * h) { val g = v[it].roundToInt().coerceIn(0, 255); Color.rgb(g, g, g) }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Canny edges: white lines on black. [low]/[high] are relative to the strongest edge. */
    fun canny(b: Bitmap, low: Float = 0.08f, high: Float = 0.2f): Bitmap {
        val (g0, w, h) = gray(b); val g = blur(g0, w, h, 2)
        val mag = FloatArray(w * h); val dir = IntArray(w * h)
        var mx = 1f
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            val gx = -g[i - w - 1] - 2 * g[i - 1] - g[i + w - 1] + g[i - w + 1] + 2 * g[i + 1] + g[i + w + 1]
            val gy = -g[i - w - 1] - 2 * g[i - w] - g[i - w + 1] + g[i + w - 1] + 2 * g[i + w] + g[i + w + 1]
            mag[i] = hypot(gx, gy); mx = max(mx, mag[i])
            val a = ((Math.toDegrees(atan2(gy, gx).toDouble()) + 180) % 180)
            dir[i] = when { a < 22.5 || a >= 157.5 -> 0; a < 67.5 -> 1; a < 112.5 -> 2; else -> 3 }
        }
        val nms = FloatArray(w * h)
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x; val m = mag[i]
            val (a, c) = when (dir[i]) { 0 -> mag[i - 1] to mag[i + 1]; 1 -> mag[i - w + 1] to mag[i + w - 1]; 2 -> mag[i - w] to mag[i + w]; else -> mag[i - w - 1] to mag[i + w + 1] }
            if (m >= a && m >= c) nms[i] = m
        }
        val hi = high * mx; val lo = low * mx
        val out = FloatArray(w * h); val stack = ArrayDeque<Int>()
        for (i in nms.indices) if (nms[i] >= hi && out[i] == 0f) { out[i] = 255f; stack.add(i) }
        while (stack.isNotEmpty()) {
            val i = stack.removeLast(); val x = i % w; val y = i / w
            for (dy in -1..1) for (dx in -1..1) {
                val xx = x + dx; val yy = y + dy
                if (xx !in 0 until w || yy !in 0 until h) continue
                val j = yy * w + xx
                if (out[j] == 0f && nms[j] >= lo) { out[j] = 255f; stack.add(j) }
            }
        }
        return toBitmap(out, w, h)
    }

    /** Thicker lines for scribble / line art from a picture. */
    fun thick(edges: Bitmap, r: Int): Bitmap {
        val (g, w, h) = gray(edges); val o = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var m = 0f
            for (dy in -r..r) for (dx in -r..r) { val xx = x + dx; val yy = y + dy; if (xx in 0 until w && yy in 0 until h) m = max(m, g[yy * w + xx]) }
            o[y * w + x] = m
        }
        return toBitmap(o, w, h)
    }

    /** Soft edges: blurred gradient strength, normalised. */
    fun softEdges(b: Bitmap): Bitmap {
        val (g0, w, h) = gray(b); val g = blur(g0, w, h, 2)
        val m = FloatArray(w * h); var mx = 1f
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x
            m[i] = abs(g[i + 1] - g[i - 1]) + abs(g[i + w] - g[i - w]); mx = max(mx, m[i])
        }
        val s = blur(m, w, h, 1)
        return toBitmap(FloatArray(w * h) { min(255f, s[it] / mx * 255f * 2.2f) }, w, h)
    }

    /** The control picture for [type] made from [b]. Tile uses the picture itself. */
    fun controlFrom(type: String, b: Bitmap): Bitmap = when (type) {
        "canny" -> canny(b)
        "lineart" -> thick(canny(b, 0.06f, 0.16f), 1)
        "scribble" -> thick(canny(b, 0.1f, 0.25f), 3)
        "softedge" -> softEdges(b)
        else -> b
    }

    fun writeControlPng(c: Context, control: Bitmap) {
        File(c.filesDir, "control.png").outputStream().use { control.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
