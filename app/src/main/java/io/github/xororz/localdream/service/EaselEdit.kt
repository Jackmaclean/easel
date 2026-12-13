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
Keep every detail the user gave: every color, material and pattern goes into paint. Never refuse. Never add things the user did not ask for.
Image models do not understand "no", "without" or "nothing": say what IS seen instead ("chainmail with nothing underneath" -> "chainmail over bare skin").
Example: make her coat red
{"op":"edit","target":"her coat","paint":"red coat"}
Example: get rid of the car in the background
{"op":"remove","target":"car in the background","paint":""}
Example: give her a red and teal suit
{"op":"edit","target":"her clothes","paint":"red and teal suit, two-tone"}
Example: make his armor leather
{"op":"edit","target":"his armor","paint":"brown leather armor, stitched leather"}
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

    private val COLORS = mapOf(
        "red" to 0xC62828, "crimson" to 0xB71C1C, "scarlet" to 0xD32F2F, "blue" to 0x1E56B8, "navy" to 0x1A237E, "green" to 0x2E8B3A, "yellow" to 0xE8C51C,
        "orange" to 0xE87A1C, "purple" to 0x7B2FA8, "violet" to 0x7B2FA8, "pink" to 0xE86FA5, "brown" to 0x6B4423, "black" to 0x1A1A1A, "white" to 0xF2F2F2,
        "grey" to 0x8A8A8A, "gray" to 0x8A8A8A, "silver" to 0xB8BCC2, "gold" to 0xD4A72C, "golden" to 0xD4A72C, "teal" to 0x1E8C8C, "cyan" to 0x28B8C8,
        "turquoise" to 0x28B8A8, "magenta" to 0xC22F9A, "beige" to 0xD8C7A0, "tan" to 0xC8A878, "maroon" to 0x7A1F2B, "blonde" to 0xE0C878, "ginger" to 0xC2581F,
    )
    /** The first color word in the text as RGB, or null. */
    fun colorOf(text: String): Int? = text.lowercase().split(Regex("[^a-z]+")).firstNotNullOfOrNull { COLORS[it] }

    /**
     * 1.66: a repaint that starts from the old picture keeps the old color (a green tunic stayed green when asked for red).
     * So, when the wanted look names a color, the area is first tinted to that color, keeping its light and shade;
     * the repaint then has the right color to start from. No color word = the picture is returned unchanged.
     */
    private val MANY = setOf("rainbow", "multicolor", "multicolored", "multicoloured", "colorful", "colourful", "iridescent", "holographic", "striped", "plaid", "patterned", "tie-dye", "camo", "camouflage")
    private val MATERIAL = setOf("leather", "chainmail", "chain", "mail", "metal", "steel", "iron", "plate", "armor", "armour", "lace", "silk", "satin", "velvet", "fur", "denim",
        "wool", "linen", "cotton", "glass", "crystal", "stone", "wood", "wooden", "bone", "scale", "scales", "latex", "rubber", "plastic", "mesh", "sheer", "transparent", "bronze", "copper", "chrome")
    /** How the area is prepared: "tint" (one color named), "grey" (several colors, a pattern, or a new material), "" (left as it is). */
    fun prepKind(paint: String): String {
        val words = paint.lowercase().split(Regex("[^a-z-]+")).filter { it.isNotBlank() }
        val colors = words.filter { it in COLORS }.distinct()
        return when {
            colors.size >= 2 || words.any { it in MANY } -> "grey"
            colors.size == 1 -> "tint"
            words.any { it in MATERIAL } -> "grey"
            else -> ""
        }
    }

    fun prepColor(img: Bitmap, mask: Bitmap, paint: String, amount: Float = 0.85f): Bitmap {
        // 1.67: one color = tint to it. Two or more colors, a pattern (rainbow, striped) or a new material (leather, chainmail,
        // lace) = take the old color OUT (grey, shading kept), so the old color does not leak into the new look and the
        // model is free to place the colors itself.
        val kind = prepKind(paint)
        if (kind.isEmpty()) return img
        val col = if (kind == "tint") colorOf(paint)!! else 0x9A9A9A
        @Suppress("NAME_SHADOWING") val amount = if (kind == "tint") amount else 0.75f
        val w = img.width; val h = img.height
        val m = if (mask.width == w && mask.height == h) mask else Bitmap.createScaledBitmap(mask, w, h, true)
        val px = IntArray(w * h); val mk = IntArray(w * h)
        img.getPixels(px, 0, w, 0, 0, w, h); m.getPixels(mk, 0, w, 0, 0, w, h)
        val cr = (col shr 16) and 255; val cg = (col shr 8) and 255; val cb = col and 255
        for (i in px.indices) {
            val a = ((mk[i] shr 16) and 255) / 255f * amount
            if (a < 0.02f) continue
            val p = px[i]; val r = (p shr 16) and 255; val g = (p shr 8) and 255; val b = p and 255
            val lum = (0.299f * r + 0.587f * g + 0.114f * b) / 255f
            val k = 0.25f + 1.1f * lum                      // keep folds, shadows and highlights
            val tr = (cr * k).coerceAtMost(255f); val tg = (cg * k).coerceAtMost(255f); val tb = (cb * k).coerceAtMost(255f)
            val nr = (r + (tr - r) * a).toInt(); val ng = (g + (tg - g) * a).toInt(); val nb = (b + (tb - b) * a).toInt()
            px[i] = (p and 0xFF000000.toInt()) or (nr shl 16) or (ng shl 8) or nb
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w, 0, 0, w, h) }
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
