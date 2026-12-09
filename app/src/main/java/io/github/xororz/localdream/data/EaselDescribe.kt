package io.github.xororz.localdream.data

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import io.github.xororz.localdream.service.EaselTools
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Auto-describe a picture as an SD prompt, offline: MobileCLIP-S0 image embedding scored
 * against a pre-computed phrase vocabulary (subject, setting, style, lighting, mood, details),
 * plus the object finder's people count.
 */
object EaselDescribe {
    private class Cat(val phrases: List<String>, val emb: FloatArray)
    private var vocab: Map<String, Cat>? = null

    private fun load(c: Context): Map<String, Cat> {
        vocab?.let { return it }
        val j = JSONObject(c.assets.open("easel/describe_vocab.json").bufferedReader().use { it.readText() })
        val cats = j.getJSONObject("categories")
        val out = HashMap<String, Cat>()
        for (k in cats.keys()) {
            val o = cats.getJSONObject(k)
            val ph = o.getJSONArray("phrases").let { a -> (0 until a.length()).map { a.getString(it) } }
            val raw = Base64.decode(o.getString("emb"), Base64.DEFAULT)
            val bb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val f = FloatArray(bb.remaining()) { halfToFloat(bb.get(it)) }
            out[k] = Cat(ph, f)
        }
        vocab = out
        return out
    }

    private fun halfToFloat(h: Short): Float {
        val bits = h.toInt() and 0xFFFF
        val s = bits ushr 15; val e = (bits ushr 10) and 0x1F; val m = bits and 0x3FF
        val v = when (e) {
            0 -> m / 1024f * Math.pow(2.0, -14.0).toFloat()
            31 -> if (m == 0) Float.POSITIVE_INFINITY else Float.NaN
            else -> (1 + m / 1024f) * Math.pow(2.0, (e - 15).toDouble()).toFloat()
        }
        return if (s == 1) -v else v
    }

    private fun rank(cat: Cat, e: FloatArray): List<Pair<String, Float>> {
        val d = e.size
        return cat.phrases.indices.map { i ->
            var s = 0f; val o = i * d
            for (k in 0 until d) s += cat.emb[o + k] * e[k]
            cat.phrases[i] to s
        }.sortedByDescending { it.second }
    }

    private val NUM = listOf("", "one", "two", "three", "four", "five", "six", "seven", "eight")

    /** Returns an SD-style prompt for [bmp]. */
    fun describe(context: Context, backend: String, bmp: Bitmap): String {
        val v = load(context)
        val e = EaselTools.embed(context, backend, bmp)
        val subj = rank(v.getValue("subject"), e)
        val style = rank(v.getValue("style"), e).first().first
        val setting = rank(v.getValue("setting"), e).first().first
        val light = rank(v.getValue("lighting"), e).first().first
        val mood = rank(v.getValue("mood"), e).first().first
        val det = rank(v.getValue("details"), e)
        // people count from the object finder beats a guessed subject
        val people = runCatching { EaselTools.detect(context, backend, bmp, 0.45f).count { it.cls == 0 } }.getOrDefault(0)
        val subject = when {
            people >= 2 -> "${NUM.getOrElse(people) { "$people" }} people"
            people == 1 -> subj.firstOrNull { it.first.matches(Regex("an? (young |old )?(woman|man|girl|boy|child|baby|knight.*|wizard|warrior|elf|princess|soldier|superhero|clown|astronaut)")) }?.first ?: "a person"
            else -> subj.first().first
        }
        val details = det.take(3).filter { it.second >= det.first().second * 0.9f }.map { it.first }
        return (listOf(style, subject, setting) + details + listOf(light, mood))
            .map { it.removePrefix("a ").removePrefix("an ").trim() }
            .distinct().joinToString(", ")
    }
}
