package io.github.xororz.localdream.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Easel learns from Geoffrey's corrections, on the phone, with no training run:
 *  - Model and LoRA scores per subject: changing Auto's pick, unticking a LoRA, or a thumbs up / down
 *    moves the score. Auto adds the score when it plans the next picture.
 *  - Plan examples: when a plan from Ask Easel is corrected before Go, the corrected plan is kept and
 *    shown to the language helper as an example next time (newest 6).
 */
object EaselLearn {
    private fun file(c: Context) = File(c.filesDir, "easel_learn.json")
    private fun load(c: Context): JSONObject = runCatching { JSONObject(file(c).readText()) }.getOrDefault(JSONObject())
    private fun save(c: Context, o: JSONObject) = runCatching { file(c).writeText(o.toString()) }

    /** kind: "model" or "lora". Adds [delta] for each subject in [cats] (or "any" when none). */
    fun boost(c: Context, kind: String, cats: Collection<String>, id: String, delta: Float) {
        val o = load(c)
        val k = o.optJSONObject(kind) ?: JSONObject().also { o.put(kind, it) }
        for (cat in cats.ifEmpty { listOf("any") }) {
            val m = k.optJSONObject(cat) ?: JSONObject().also { k.put(cat, it) }
            m.put(id, (m.optDouble(id, 0.0) + delta).coerceIn(-3.0, 3.0))
        }
        save(c, o)
    }

    fun score(c: Context, kind: String, cats: Collection<String>, id: String): Float {
        val k = load(c).optJSONObject(kind) ?: return 0f
        return cats.ifEmpty { listOf("any") }.sumOf { k.optJSONObject(it)?.optDouble(id, 0.0) ?: 0.0 }.toFloat()
    }

    fun addExample(c: Context, request: String, hasPicture: Boolean, steps: List<EaselDirector.Step>) {
        val o = load(c)
        val a = o.optJSONArray("examples") ?: JSONArray()
        val arr = JSONArray()
        steps.forEach { s -> arr.put(JSONObject().put("tool", toolName(s.tool)).put("text", s.text).put("clause", s.clause)) }
        val keep = JSONArray()
        val start = maxOf(0, a.length() - 5)
        for (i in start until a.length()) keep.put(a.get(i))
        keep.put(JSONObject().put("req", request).put("pic", hasPicture).put("steps", JSONObject().put("steps", arr)))
        o.put("examples", keep); save(c, o)
    }

    /** Extra examples for the helper's instructions, in the same form as the built-in ones. */
    fun examplesText(c: Context): String {
        val a = load(c).optJSONArray("examples") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until a.length()) {
            val e = a.optJSONObject(i) ?: continue
            sb.append("\nExample: ").append(if (e.optBoolean("pic")) "has picture" else "no picture").append(". User: ").append(e.optString("req"))
                .append("\n").append(e.optJSONObject("steps")?.toString() ?: continue)
        }
        return sb.toString()
    }

    fun count(c: Context): Int {
        val o = load(c)
        var n = o.optJSONArray("examples")?.length() ?: 0
        for (kind in listOf("model", "lora")) o.optJSONObject(kind)?.let { k -> k.keys().forEach { n += k.optJSONObject(it)?.length() ?: 0 } }
        return n
    }

    fun reset(c: Context) { file(c).delete() }

    private fun toolName(t: EaselDirector.Tool) = when (t) {
        EaselDirector.Tool.CREATE -> "create"; EaselDirector.Tool.EDIT -> "edit"; EaselDirector.Tool.REMOVE -> "remove"
        EaselDirector.Tool.BACKGROUND -> "background"; EaselDirector.Tool.RESTYLE -> "style"; EaselDirector.Tool.FIX_FACE -> "fix_face"
        EaselDirector.Tool.DETAIL -> "detail"; EaselDirector.Tool.UPSCALE -> "upscale"
    }
}
