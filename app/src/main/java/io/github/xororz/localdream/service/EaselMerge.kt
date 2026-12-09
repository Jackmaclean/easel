package io.github.xororz.localdream.service

import android.content.Context
import android.net.Uri
import android.util.Half
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Mix models: weighted blend of 2-3 SD 1.5 .safetensors checkpoints into one new checkpoint.
 * Streams tensor by tensor (low memory). Tensors that are not in every file with the same
 * shape (for example the 9-channel input of an inpainting model) come from the first file.
 * Output is fp16, then imported as a normal Easel model.
 */
object EaselMerge {
    private class Src(val ch: FileChannel, val dataStart: Long, val header: JSONObject, val close: () -> Unit)

    private fun open(context: Context, uri: Uri): Src {
        val pfd = context.contentResolver.openFileDescriptor(uri, "r") ?: error("cannot open $uri")
        val fis = java.io.FileInputStream(pfd.fileDescriptor)
        val ch = fis.channel
        val lb = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        ch.read(lb, 0); lb.flip()
        val hlen = lb.long
        require(hlen in 2..100_000_000) { "not a safetensors file" }
        val hb = ByteBuffer.allocate(hlen.toInt()); ch.read(hb, 8); hb.flip()
        val header = JSONObject(String(hb.array(), Charsets.UTF_8))
        return Src(ch, 8 + hlen, header, { runCatching { fis.close(); pfd.close() } })
    }

    private fun numel(shape: JSONArray): Long { var n = 1L; for (i in 0 until shape.length()) n *= shape.getLong(i); return n }
    private fun sameShape(a: JSONArray, b: JSONArray): Boolean {
        if (a.length() != b.length()) return false
        for (i in 0 until a.length()) if (a.getLong(i) != b.getLong(i)) return false
        return true
    }
    private val floatTypes = setOf("F16", "BF16", "F32")

    private fun readBytes(s: Src, info: JSONObject): ByteBuffer {
        val off = info.getJSONArray("data_offsets")
        val start = off.getLong(0); val end = off.getLong(1)
        val buf = ByteBuffer.allocate((end - start).toInt()).order(ByteOrder.LITTLE_ENDIAN)
        var pos = s.dataStart + start
        while (buf.hasRemaining()) { val n = s.ch.read(buf, pos); if (n <= 0) break; pos += n }
        buf.flip()
        return buf
    }

    /** Adds w * tensor into acc. */
    private fun accumulate(acc: FloatArray, b: ByteBuffer, dtype: String, w: Float) {
        when (dtype) {
            "F32" -> { val f = b.asFloatBuffer(); for (i in acc.indices) acc[i] += w * f.get(i) }
            "F16" -> { val s = b.asShortBuffer(); for (i in acc.indices) acc[i] += w * Half.toFloat(s.get(i)) }
            "BF16" -> { val s = b.asShortBuffer(); for (i in acc.indices) acc[i] += w * java.lang.Float.intBitsToFloat((s.get(i).toInt() and 0xFFFF) shl 16) }
            else -> error("dtype $dtype")
        }
    }

    /**
     * Writes the blend to [out]. [weights] are normalised to sum 1.
     * [progress] gets 0..1. Returns the number of blended tensors.
     */
    fun merge(context: Context, uris: List<Uri>, weights: List<Float>, out: File, progress: (Float) -> Unit): Int {
        require(uris.size in 2..3 && uris.size == weights.size)
        val sum = weights.sum().takeIf { it > 0f } ?: 1f
        val w = weights.map { it / sum }
        val srcs = uris.map { open(context, it) }
        try {
            val a = srcs[0]
            val names = a.header.keys().asSequence().filter { it != "__metadata__" }.toList()
            // plan: name -> (blend?, out dtype, byte size)
            data class Plan(val name: String, val blend: Boolean, val dtype: String, val shape: JSONArray, val bytes: Long)
            val plans = names.map { n ->
                val ia = a.header.getJSONObject(n)
                val dt = ia.getString("dtype"); val shape = ia.getJSONArray("shape")
                val off = ia.getJSONArray("data_offsets")
                val blend = dt in floatTypes && srcs.drop(1).all { s ->
                    s.header.optJSONObject(n)?.let { it.getString("dtype") in floatTypes && sameShape(it.getJSONArray("shape"), shape) } == true
                }
                if (dt in floatTypes) Plan(n, blend, "F16", shape, numel(shape) * 2)
                else Plan(n, false, dt, shape, off.getLong(1) - off.getLong(0))   // integer tensors copied as-is
            }
            // header with offsets
            val h = JSONObject()
            h.put("__metadata__", JSONObject().put("format", "pt").put("easel_mix", weights.joinToString(",")))
            var o = 0L
            for (p in plans) {
                h.put(p.name, JSONObject().put("dtype", p.dtype).put("shape", p.shape).put("data_offsets", JSONArray().put(o).put(o + p.bytes)))
                o += p.bytes
            }
            var hb = h.toString().toByteArray(Charsets.UTF_8)
            val pad = (8 - hb.size % 8) % 8
            if (pad > 0) hb += ByteArray(pad) { ' '.code.toByte() }
            var blended = 0
            out.outputStream().buffered(1 shl 20).use { os ->
                os.write(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(hb.size.toLong()).array())
                os.write(hb)
                val total = plans.sumOf { it.bytes }.toFloat()
                var done = 0L
                for (p in plans) {
                    val ia = a.header.getJSONObject(p.name)
                    if (p.dtype != "F16") {
                        val b = readBytes(a, ia); os.write(b.array(), 0, b.limit())
                    } else {
                        val acc = FloatArray(numel(p.shape).toInt())
                        if (p.blend) {
                            srcs.forEachIndexed { i, s ->
                                val info = s.header.getJSONObject(p.name)
                                accumulate(acc, readBytes(s, info), info.getString("dtype"), w[i])
                            }
                            blended++
                        } else accumulate(acc, readBytes(a, ia), ia.getString("dtype"), 1f)
                        val ob = ByteBuffer.allocate(acc.size * 2).order(ByteOrder.LITTLE_ENDIAN)
                        val sb = ob.asShortBuffer()
                        for (v in acc) sb.put(Half.toHalf(v))
                        os.write(ob.array())
                    }
                    done += p.bytes
                    progress(done / total)
                }
            }
            return blended
        } finally {
            srcs.forEach { it.close() }
        }
    }
}
