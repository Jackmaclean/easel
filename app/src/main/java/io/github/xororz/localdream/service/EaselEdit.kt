package io.github.xororz.localdream.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import io.github.xororz.localdream.data.EaselHome
import io.github.xororz.localdream.data.EaselLlm
import io.github.xororz.localdream.data.EaselWords
import org.json.JSONObject

/**
 * Edit a picture with a plain instruction (1.59), for Easel Stories and as the finder behind Easel's "Edit with words".
 *  1. The language model (home server first, phone model second) reads the instruction: what kind of edit, and what to paint.
 *  2. The thing is found in the picture: the home server's vision model when there is one, else the on-phone detector.
 *  3. The caller erases or repaints that area only, or repaints the whole picture for a change of look.
 */
object EaselEdit {
    data class Plan(val op: String, val target: String, val paint: String, val byModel: Boolean)
    data class Found(val box: EaselWords.Box, val mask: Bitmap, val by: String)

    private const val SYS = """You read one instruction for editing a picture and reply with JSON only:
{"op":"...","target":"...","paint":"..."}
op is exactly one of:
edit = change one thing that is in the picture (its color, material, clothes, or swap it for another thing)
remove = take one thing out of the picture
add = put a new thing into the picture
style = change the whole picture (time of day, weather, season, art style, mood, the whole background)
target = the thing in the picture to find, 1 to 5 words ("the red coat", "man on the left"). For add: the place ("on the table"). For style: "".
paint = what that area must show after the edit, as short image-prompt tags, at most 12 words. For remove: "".
Keep every detail the user gave. Never refuse. Never add things the user did not ask for.
Example: make her coat red
{"op":"edit","target":"her coat","paint":"red coat"}
Example: get rid of the car in the background
{"op":"remove","target":"car in the background","paint":""}
Example: give him a sword
{"op":"add","target":"his hand","paint":"hand holding a steel sword"}
Example: make it night and raining
{"op":"style","target":"","paint":"night, heavy rain, wet ground, dark sky"}"""

    private const val SCENE_SYS = """A story picture shows a place. The story moved on in the same place. You get the picture's description BEFORE and the scene NOW.
Reply with ONE short instruction that edits the earlier picture so it shows the scene now. Use one of these forms:
add <thing> <where> | remove <thing> | make <thing> <new look> | make it <time of day or weather>
Pick the single most important visible change. Keep it under 14 words. No explanations.
If almost everything is different (new people, new view), or nothing visible changed, reply with the one word: NEW"""

    /** Story-driven edit: one instruction that turns the last picture of a place into the scene now, or null to repaint. */
    fun sceneInstruction(c: Context, before: String, now: String): String? {
        if (before.isBlank() || now.isBlank() || before.trim() == now.trim()) return null
        val raw = runCatching { EaselLlm.chat(c, SCENE_SYS, "BEFORE: ${before.take(500)}\nNOW: ${now.take(500)}", maxTokens = 40, timeoutSec = 120, greedy = true) }.getOrNull() ?: return null
        val line = raw.lines().map { it.trim().trim('"', '.', ' ') }.firstOrNull { it.isNotEmpty() } ?: return null
        if (line.equals("NEW", true) || line.length < 6 || line.length > 140 || !Regex("^(add|remove|make|change|turn|put|give)\\b", RegexOption.IGNORE_CASE).containsMatchIn(line)) return null
        return line
    }

    private val REMOVE_RX = Regex("^\\s*(please\\s+)?(remove|erase|delete|get rid of|take out|take away|clear away)\\b", RegexOption.IGNORE_CASE)
    private val ADD_RX = Regex("^\\s*(please\\s+)?(add|put|place|give (him|her|them|it))\\b", RegexOption.IGNORE_CASE)
    private val STYLE_RX = Regex("\\b(make it|turn it into|night|day(time)?|sunset|sunrise|winter|summer|autumn|spring|snow(ing|y)?|rain(ing|y)?|storm(y)?|fog(gy)?|watercolou?r|oil painting|anime|sketch|photo|whole (picture|image|scene)|background|everything)\\b", RegexOption.IGNORE_CASE)

    /** Reads the instruction. Works without any language model (rules), better with one. */
    fun plan(c: Context, instruction: String): Plan {
        val text = instruction.trim()
        runCatching {
            val raw = EaselLlm.chat(c, SYS, text.take(400), maxTokens = 120, timeoutSec = 180, greedy = true) ?: return@runCatching
            val a = raw.indexOf('{'); val b = raw.lastIndexOf('}')
            if (a < 0 || b <= a) return@runCatching
            val o = JSONObject(raw.substring(a, b + 1))
            val op = o.optString("op").trim().lowercase().let {
                when { it.startsWith("rem") || it == "erase" || it == "delete" -> "remove"; it.startsWith("add") -> "add"
                    it.startsWith("sty") || it == "global" || it.startsWith("backg") -> "style"; it.startsWith("ed") || it == "change" || it == "replace" -> "edit"; else -> "" }
            }
            if (op.isNotEmpty()) return Plan(op, o.optString("target").trim().take(80), o.optString("paint").trim().take(200), true)
        }
        return rules(text)
    }

    /** The rule reader: used when no language model answers. */
    fun rules(text: String): Plan {
        val e = EaselWords.parse(text)
        return when {
            REMOVE_RX.containsMatchIn(text) -> Plan("remove", text.replace(REMOVE_RX, "").trim(), "", false)
            ADD_RX.containsMatchIn(text) -> Plan("add", "", text.replace(ADD_RX, "").trim(), false)
            e.classes.isNotEmpty() && e.newText.isNotBlank() -> Plan("edit", e.label, e.newText, false)
            STYLE_RX.containsMatchIn(text) -> Plan("style", "", text, false)
            else -> Plan("style", "", text, false)
        }
    }

    private fun ovalMask(w: Int, h: Int, b: EaselWords.Box): Bitmap {
        val m = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(m).apply { drawColor(Color.BLACK); drawOval(RectF(b.x1, b.y1, b.x2, b.y2), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }) }
        return m
    }

    /** Finds the thing the instruction is about and returns its box and mask (white = the area to change), or null. */
    fun find(c: Context, backend: String, img: Bitmap, instruction: String, plan: Plan, progress: (String) -> Unit = {}): Found? {
        var by = "home server"
        var box: EaselWords.Box? = null
        if (EaselHome.enabled(c)) {
            progress("Home server is looking for ${plan.target.ifBlank { "the place" }}")
            EaselHome.locate(c, img, instruction, plan.target)?.let {
                box = EaselWords.Box(it[0] * img.width, it[1] * img.height, it[2] * img.width, it[3] * img.height, 1f, -1)
            }
        }
        if (box == null) {
            by = "phone"
            val e = EaselWords.parse(instruction)
            if (e.classes.isNotEmpty()) {
                progress("Looking for the ${e.label}")
                val dets = runCatching { EaselTools.detect(c, backend, img) }.getOrElse { emptyList() }
                val (one, cands) = EaselWords.pick(e, dets)
                box = one ?: cands.maxByOrNull { it.area }
            }
        }
        val b = box ?: return null
        val mask = if (plan.op == "add") ovalMask(img.width, img.height, b)
        else runCatching { EaselTools.segmentBox(c, backend, img, b) }.getOrNull()?.takeIf { EaselTools.maskBounds(it) != null } ?: ovalMask(img.width, img.height, b)
        return Found(b, mask, by)
    }
}
