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
    /** LoRAs for the edit that runs now (name to weight), set by Easel's Edit screen. Null = the user's own LoRA picks. */
    @Volatile var loraOverride: Map<String, Float>? = null

    /** [wear]: "top", "bottom", "whole" when the language model says the edit is about worn clothing, "none" when it says it is not,
     *  "" when no model answered (then the word list in EaselWords decides). [swap]: the clothing becomes another kind of garment. */
    data class Plan(val op: String, val target: String, val paint: String, val byModel: Boolean, val wear: String = "", val swap: Boolean = false, val under: String = "") {
        /** The body area of the new clothing, or null when the edit is not about clothing. */
        fun garment(): EaselWords.Garment? = when (wear) {
            // the model said "bottom" for a bikini (test on the home server): when the word list knows the piece covers the
            // whole body, the larger area wins
            "top" -> if (EaselWords.widestGarment(paint) == EaselWords.Garment.FULL) EaselWords.Garment.FULL else EaselWords.Garment.UPPER
            "bottom" -> if (EaselWords.widestGarment(paint) == EaselWords.Garment.FULL) EaselWords.Garment.FULL else EaselWords.Garment.LOWER
            "whole" -> EaselWords.Garment.FULL
            "none" -> null
            else -> EaselWords.garmentOf(paint)
        }
        /** True when one kind of clothing is swapped for another kind. */
        fun outfitChange(): Boolean = op == "edit" && (if (wear.isNotEmpty()) wear != "none" && swap else EaselWords.isOutfitChange(target, paint))
    }
    data class Found(val box: EaselWords.Box, val mask: Bitmap, val by: String, val outfit: Boolean = false)

    private const val SYS = """You read one instruction for editing a picture and reply with JSON only:
{"op":"...","target":"...","paint":"...","wear":"...","swap":false,"under":"..."}
op is exactly one of:
edit = change one thing that is in the picture (its color, material, clothes, or swap it for another thing)
remove = take one thing out of the picture
add = put a new thing into the picture
style = change the whole picture (time of day, weather, season, art style, mood, the whole background)
target = the thing in the picture to find, 1 to 5 words ("the red coat", "man on the left"). For add: the place ("on the table"). For style: "".
paint = what that area must show after the edit, as short image-prompt tags, at most 12 words. For remove: "".
wear = only when the edit is about clothing a person wears: the part of the body the NEW clothing covers: "top" (shirt, jacket, breastplate), "bottom" (trousers, skirt, shorts), or "whole" (dress, gown, robe, suit, swimsuit, a full outfit). In every other case "none".
under = only for remove: what is seen where the thing was once it is gone, as short image-prompt tags. "background" when the thing stands on its own (a car, a tree, a person). When it is worn on or covers part of a body or another thing: what is under it ("bare forearm, natural skin" for a cast, "natural eyes and face" for glasses, "plain grey t-shirt" for a logo on a shirt, "wooden table top" for a cup on a table). Else "".
swap = true when the clothing becomes another kind of garment (trousers to a gown, a shirt to a jacket). false for a new color, pattern or material of the same garment.
Keep every detail the user gave: every color, material and pattern goes into paint. Never refuse. Never add things the user did not ask for.
Image models do not understand "no", "without" or "nothing": say what IS seen instead ("chainmail with nothing underneath" -> "chainmail over bare skin").
Example: make her coat red
{"op":"edit","target":"her coat","paint":"red coat","wear":"top","swap":false}
Example: get rid of the car in the background
{"op":"remove","target":"car in the background","paint":"","wear":"none","swap":false,"under":"background"}
Example: remove the cast on her arm
{"op":"remove","target":"the cast on her arm","paint":"","wear":"none","swap":false,"under":"bare forearm and wrist, natural skin"}
Example: give her a red and teal suit
{"op":"edit","target":"her clothes","paint":"red and teal suit, two-tone","wear":"whole","swap":true}
Example: make his armor leather
{"op":"edit","target":"his armor","paint":"brown leather armor, stitched leather","wear":"top","swap":false}
Example: give him a sword
{"op":"add","target":"his hand","paint":"hand holding a steel sword","wear":"none","swap":false}
Example: make it night and raining
{"op":"style","target":"","paint":"night, heavy rain, wet ground, dark sky","wear":"none","swap":false}"""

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
            val raw = EaselLlm.chat(c, SYS, text.take(400), maxTokens = 170, timeoutSec = 180, greedy = true) ?: return@runCatching
            val a = raw.indexOf('{'); val b = raw.lastIndexOf('}')
            if (a < 0 || b <= a) return@runCatching
            val o = JSONObject(raw.substring(a, b + 1))
            val op = o.optString("op").trim().lowercase().let {
                when { it.startsWith("rem") || it == "erase" || it == "delete" -> "remove"; it.startsWith("add") -> "add"
                    it.startsWith("sty") || it == "global" || it.startsWith("backg") -> "style"; it.startsWith("ed") || it == "change" || it == "replace" -> "edit"; else -> "" }
            }
            val wear = o.optString("wear").trim().lowercase().let { w -> when { w.startsWith("top") || w.startsWith("up") -> "top"; w.startsWith("bot") || w.startsWith("low") -> "bottom"
                w.startsWith("whole") || w.startsWith("full") -> "whole"; w.startsWith("none") || w == "no" -> "none"; else -> "" } }
            if (op.isNotEmpty()) return fixClothing(barePhrase(Plan(op, o.optString("target").trim().take(80), o.optString("paint").trim().take(200), true, wear, o.optBoolean("swap", false),
                o.optString("under").trim().take(120)), text), text)
        }
        return fixClothing(rules(text), text)
    }

    private val VERB_RX = Regex("^\\s*(please\\s+)?(make|change|turn|give|put|add|remove|delete|erase|take|get|replace|swap|dress|clothe|color|colour|paint|recolor|set|have|let|can|could|i want|i'd like|draw|fix|keep|convert|switch|lose|no more)\\b", RegexOption.IGNORE_CASE)
    /**
     * Only a piece of clothing is named, with no verb ("rainbow flowing sundress"): the user wants the person to wear it.
     * The model then gave the new piece as the thing to find, which is not in the picture (test on the home server).
     */
    fun barePhrase(p: Plan, instruction: String): Plan {
        if (p.wear.isEmpty() || p.wear == "none" || VERB_RX.containsMatchIn(instruction)) return p
        return Plan("edit", "the clothes", p.paint.ifBlank { instruction }.let { if (EaselWords.garmentNoun(it) == null) instruction.trim() + ", " + it else it }, p.byModel, p.wear, true)
    }

    private val WEAR_RX = Regex("\\b(give|put|dress|clothe)\\s+(her|him|them|the \\w+)\\b|\\bwear(s|ing)?\\b|\\bchange (her|his|their) (clothes|outfit)\\b", RegexOption.IGNORE_CASE)
    private val HOLD_RX = Regex("\\b(holding|holds|in (her|his|their) hands?|on the (table|floor|ground|wall|chair|bed)|hanging|next to|beside|behind)\\b", RegexOption.IGNORE_CASE)
    /**
     * 1.76: "give her a rainbow gown" was read as "add an object", and a small rainbow thing was painted in her hand.
     * Clothing that a person is given to wear is a change of their clothes, not a new object.
     */
    fun fixClothing(p: Plan, instruction: String): Plan {
        // 2.13: "put her in a raincoat", "dress him in a suit": the garment named is the NEW one, not in the picture yet.
        // Find the clothes worn now on that body area instead of searching for the new garment (which finds skin).
        if (p.op == "edit" && WEAR_RX.containsMatchIn(instruction) && !HOLD_RX.containsMatchIn(instruction)) {
            val newG = EaselWords.garmentNoun(p.paint) ?: EaselWords.garmentNoun(instruction)
            val tgtG = EaselWords.garmentNoun(p.target)
            val tgtIsNew = p.target.isBlank() || (tgtG != null && newG != null && tgtG == newG) ||
                (tgtG != null && p.paint.lowercase().contains(tgtG) && !Regex("\\b(her|his|their|the) $tgtG\\b", RegexOption.IGNORE_CASE).containsMatchIn(instruction))
            if (newG != null && tgtIsNew) {
                val who = Regex("\\b(her|him|them)\\b", RegexOption.IGNORE_CASE).find(instruction)?.value?.lowercase()
                val target = when (who) { "her" -> "her clothes"; "him" -> "his clothes"; "them" -> "their clothes"; else -> "the clothes" }
                val area = when (EaselWords.widestGarment(p.paint.ifBlank { instruction })) {
                    EaselWords.Garment.FULL -> "whole"; EaselWords.Garment.UPPER -> "top"; EaselWords.Garment.LOWER -> "bottom"; null -> "whole"
                }
                return p.copy(target = target, wear = area, swap = true, paint = p.paint.ifBlank { instruction })
            }
        }
        // 2.20: "change her pants to a skirt": the target is a garment worn now. Its body area comes from that garment,
        // so the clothing selection is used (not a box search that can land on skin).
        if (p.op == "edit") {
            val tg = EaselWords.garmentNoun(p.target)
            if (tg != null && (p.wear.isBlank() || p.wear == "none")) {
                val area = when (EaselWords.widestGarment(tg)) {
                    EaselWords.Garment.FULL -> "whole"; EaselWords.Garment.UPPER -> "top"; EaselWords.Garment.LOWER -> "bottom"; null -> ""
                }
                if (area.isNotEmpty()) return p.copy(wear = area, swap = EaselWords.garmentNoun(p.paint)?.let { it != tg } ?: p.swap)
            }
        }
        if (p.op != "add") return p
        val worn = if (p.wear.isNotEmpty()) p.wear != "none" else (EaselWords.garmentOf(p.paint) != null || EaselWords.garmentOf(instruction) != null)
        if (!worn) return p
        if (!WEAR_RX.containsMatchIn(instruction) || HOLD_RX.containsMatchIn(instruction)) return p
        val who = Regex("\\b(her|him|them)\\b", RegexOption.IGNORE_CASE).find(instruction)?.value?.lowercase()
        val target = when (who) { "her" -> "her clothes"; "him" -> "his clothes"; "them" -> "their clothes"; else -> "the clothes" }
        return Plan("edit", target, p.paint.ifBlank { instruction }, p.byModel, p.wear, true)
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
        // 2.6: "bare arm, natural skin": tint to the person's own skin, sampled next to the area (a dark cast came back as cloth)
        val skin = paint.contains("natural skin")
        val kind = if (skin) "skin" else prepKind(paint)
        if (kind.isEmpty()) return img
        val col = when (kind) { "skin" -> skinNear(img, mask); "tint" -> colorOf(paint)!!; else -> 0x9A9A9A }
        @Suppress("NAME_SHADOWING") val amount = when (kind) { "skin" -> 0.92f; "tint" -> amount; else -> 0.75f }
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
            // keep folds, shadows and highlights; for skin only a faint trace (the cast's dark wrap must not make the arm dark)
            val k = if (kind == "skin") (0.85f + 0.4f * (lum - 0.2f)).coerceIn(0.75f, 1.05f) else 0.25f + 1.1f * lum
            val tr = (cr * k).coerceAtMost(255f); val tg = (cg * k).coerceAtMost(255f); val tb = (cb * k).coerceAtMost(255f)
            val nr = (r + (tr - r) * a).toInt(); val ng = (g + (tg - g) * a).toInt(); val nb = (b + (tb - b) * a).toInt()
            px[i] = (p and 0xFF000000.toInt()) or (nr shl 16) or (ng shl 8) or nb
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w, 0, 0, w, h) }
    }

    /**
     * 2.7: what goes where a removed thing was. Null = it stands on its own: erase to the background (as before).
     * Else a repaint text: the thing sits on a person (a cast, a watch, glasses, a logo on a shirt), so the body or clothing
     * under it is painted, in the colors around it. [hint] is the language model's "under" answer, when there was one.
     * Works for anything: no word list. The picture decides (is the area inside a person's outline, and small next to it?).
     */
    /** 2.11: the outline of the person the last [underFill] found the thing on (full picture size), or null. */
    @Volatile var lastPerson: Bitmap? = null

    fun underFill(c: Context, backend: String, img: Bitmap, mask: Bitmap, hint: String? = null): String? {
        lastPerson = null
        val h = hint?.trim()?.trim('.', ',')?.lowercase().orEmpty()
        val w = img.width; val ht = img.height
        val m = if (mask.width == w && mask.height == ht) mask else Bitmap.createScaledBitmap(mask, w, ht, true)
        val mk = IntArray(w * ht); m.getPixels(mk, 0, w, 0, 0, w, ht)
        val mArea = mk.count { (it shr 16 and 255) > 127 }
        if (mArea == 0) return null
        if (h == "background" || h == "none") return null
        var onBody = false
        runCatching {
            val people = EaselTools.detect(c, backend, img).filter { it.cls == 0 }
            val mb = EaselTools.maskBounds(m) ?: return@runCatching
            for (p in people.sortedByDescending { it.area }) {
                if (p.x2 < mb.left || p.x1 > mb.right || p.y2 < mb.top || p.y1 > mb.bottom) continue
                val pm = EaselTools.segmentPerson(c, backend, img, p)
                val pk = IntArray(w * ht); pm.getPixels(pk, 0, w, 0, 0, w, ht)
                var both = 0; var pArea = 0
                for (i in pk.indices) { val inP = (pk[i] shr 16 and 255) > 127; if (inP) { pArea++; if ((mk[i] shr 16 and 255) > 127) both++ } }
                // mostly inside the person, and only a small part of them (removing the whole person is still an erase)
                if (both >= mArea * 0.55f && mArea < pArea * 0.35f) { onBody = true; lastPerson = pm; break }
            }
        }
        if (h.isNotEmpty() && (onBody || h.contains("skin") || h.contains("face") || h.contains("hair"))) return "$h, same pose"
        if (!onBody) return null
        val (skinFrac, med) = ringStats(img, m)
        // 2.7: around a cast the ring is mostly sleeve and background; 20% skin was measured on a real photo, a shirt spot 0%
        return if (skinFrac >= 0.12f) "natural skin, bare skin, same pose"
        else "plain ${nearestColor(med)} fabric, same clothing as around it, seamless, same pose"
    }

    /** Share of skin-colored pixels in a ring around the area, and the median color of the ring. */
    fun ringStats(img: Bitmap, m: Bitmap): Pair<Float, Int> {
        val w = img.width; val h = img.height
        val px = IntArray(w * h); val mk = IntArray(w * h)
        img.getPixels(px, 0, w, 0, 0, w, h); m.getPixels(mk, 0, w, 0, 0, w, h)
        var x1 = w; var y1 = h; var x2 = -1; var y2 = -1
        for (y in 0 until h) for (x in 0 until w) if ((mk[y * w + x] shr 16 and 255) > 127) { if (x < x1) x1 = x; if (x > x2) x2 = x; if (y < y1) y1 = y; if (y > y2) y2 = y }
        if (x2 < 0) return 0f to 0x808080
        val g = maxOf(x2 - x1, y2 - y1) / 4 + 6
        val rs = ArrayList<Int>(); val gs = ArrayList<Int>(); val bs = ArrayList<Int>(); var skin = 0
        for (y in maxOf(0, y1 - g) until minOf(h, y2 + g + 1) step 2) for (x in maxOf(0, x1 - g) until minOf(w, x2 + g + 1) step 2) {
            if ((mk[y * w + x] shr 16 and 255) > 30) continue
            val p = px[y * w + x]; val r = p shr 16 and 255; val gg = p shr 8 and 255; val b = p and 255
            rs.add(r); gs.add(gg); bs.add(b)
            if (r > 95 && gg > 40 && b > 20 && r > gg && r > b && r - gg > 15 && maxOf(r, gg, b) - minOf(r, gg, b) > 15) skin++
        }
        if (rs.isEmpty()) return 0f to 0x808080
        rs.sort(); gs.sort(); bs.sort(); val k = rs.size / 2
        return skin / rs.size.toFloat() to ((rs[k] shl 16) or (gs[k] shl 8) or bs[k])
    }

    /**
     * 2.9: the sky, found by color: blue or bright grey/white, smooth, and joined to the top edge. Null when there is
     * too little of it. Works at a small size, then scaled up with a soft edge.
     */
    fun skyMask(img: Bitmap): Bitmap? {
        val sc = 256f / maxOf(img.width, img.height)
        val w = maxOf(8, (img.width * sc).toInt()); val h = maxOf(8, (img.height * sc).toInt())
        val sm = Bitmap.createScaledBitmap(img, w, h, true)
        val px = IntArray(w * h); sm.getPixels(px, 0, w, 0, 0, w, h)
        val lum = IntArray(w * h) { val p = px[it]; ((p shr 16 and 255) * 299 + (p shr 8 and 255) * 587 + (p and 255) * 114) / 1000 }
        fun cand(i: Int): Boolean {
            val p = px[i]; val r = p shr 16 and 255; val g = p shr 8 and 255; val b = p and 255
            val mx = maxOf(r, g, b); val mn = minOf(r, g, b); val sat = if (mx == 0) 0f else (mx - mn) / mx.toFloat()
            val x = i % w; val y = i / w
            val gx = if (x in 1 until w - 1) kotlin.math.abs(lum[i + 1] - lum[i - 1]) else 0
            val gy = if (y in 1 until h - 1) kotlin.math.abs(lum[i + w] - lum[i - w]) else 0
            val smooth = gx + gy < 34
            val blue = b > r + 8 && b >= g - 12 && lum[i] >= 80
            val pale = sat < 0.18f && lum[i] >= 150
            val warm = lum[i] >= 120 && r > b && sat > 0.2f && y < h / 2   // sunset or sunrise sky near the top
            return smooth && (blue || pale || warm)
        }
        val seen = BooleanArray(w * h); val q = ArrayDeque<Int>()
        for (x in 0 until w) if (cand(x)) { seen[x] = true; q.add(x) }
        var n = 0
        while (q.isNotEmpty()) {
            val i = q.removeFirst(); n++
            val x = i % w; val y = i / w
            for ((xx, yy) in listOf(x - 1 to y, x + 1 to y, x to y - 1, x to y + 1)) {
                if (xx !in 0 until w || yy !in 0 until h) continue
                val j = yy * w + xx
                if (!seen[j] && cand(j)) { seen[j] = true; q.add(j) }
            }
        }
        if (n < w * h * 0.04f) return null
        val small = Bitmap.createBitmap(IntArray(w * h) { if (seen[it]) Color.WHITE else Color.BLACK }, w, h, Bitmap.Config.ARGB_8888)
        return EaselTools.hardMask(EaselTools.featherMask(Bitmap.createScaledBitmap(small, img.width, img.height, true), maxOf(2, img.width / 200)))
    }

    /** A color word by hue (a dark teal is "teal", not "black"). */
    fun nearestColor(rgb: Int): String {
        val r = rgb shr 16 and 255; val g = rgb shr 8 and 255; val b = rgb and 255
        val mx = maxOf(r, g, b); val mn = minOf(r, g, b)
        val v = mx / 255f; val sat = if (mx == 0) 0f else (mx - mn) / mx.toFloat()
        if (sat < 0.25f) return if (v < 0.3f) "black" else if (v < 0.75f) "grey" else "white"
        val d = (mx - mn).toFloat()
        var hue = when (mx) { r -> 60f * ((g - b) / d); g -> 60f * ((b - r) / d) + 120f; else -> 60f * ((r - g) / d) + 240f }
        if (hue < 0) hue += 360f
        val name = when {
            hue < 15f || hue >= 345f -> "red"; hue < 40f -> "orange"; hue < 65f -> "yellow"; hue < 160f -> "green"
            hue < 195f -> "teal"; hue < 250f -> "blue"; hue < 290f -> "purple"; else -> "pink"
        }
        return if (v < 0.4f && (name == "orange" || name == "red" || name == "yellow")) "brown" else name
    }

    /** The median skin color in a ring around the masked area (the fist and arm next to a cast). Falls back to a warm skin tone. */
    fun skinNear(img: Bitmap, mask: Bitmap): Int {
        val w = img.width; val h = img.height
        val m = if (mask.width == w && mask.height == h) mask else Bitmap.createScaledBitmap(mask, w, h, true)
        val px = IntArray(w * h); val mk = IntArray(w * h)
        img.getPixels(px, 0, w, 0, 0, w, h); m.getPixels(mk, 0, w, 0, 0, w, h)
        var x1 = w; var y1 = h; var x2 = -1; var y2 = -1
        for (y in 0 until h) for (x in 0 until w) if ((mk[y * w + x] shr 16 and 255) > 127) { if (x < x1) x1 = x; if (x > x2) x2 = x; if (y < y1) y1 = y; if (y > y2) y2 = y }
        if (x2 < 0) return 0xD9A587
        val g = maxOf(x2 - x1, y2 - y1) / 2 + 8
        val rs = ArrayList<Int>(); val gs = ArrayList<Int>(); val bs = ArrayList<Int>()
        for (y in maxOf(0, y1 - g) until minOf(h, y2 + g + 1) step 2) for (x in maxOf(0, x1 - g) until minOf(w, x2 + g + 1) step 2) {
            if ((mk[y * w + x] shr 16 and 255) > 30) continue
            val p = px[y * w + x]; val r = p shr 16 and 255; val gg = p shr 8 and 255; val b = p and 255
            // a common skin rule: warm, red above green above blue, not grey
            if (r > 95 && gg > 40 && b > 20 && r > gg && r > b && r - gg > 15 && maxOf(r, gg, b) - minOf(r, gg, b) > 15) { rs.add(r); gs.add(gg); bs.add(b) }
        }
        if (rs.size < 50) return 0xD9A587
        rs.sort(); gs.sort(); bs.sort()
        val k = rs.size / 2
        return (rs[k] shl 16) or (gs[k] shl 8) or bs[k]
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
            EaselHome.locate(c, img, instruction, plan.target, if (plan.op == "add") plan.paint.ifBlank { instruction } else "")?.let {
                box = EaselWords.Box(it[0] * img.width, it[1] * img.height, it[2] * img.width, it[3] * img.height, 1f, -1)
            }
            if (plan.op == "add") box = box?.let { addBox(it, img.width, img.height) }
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
        // 1.79: a change to another kind of clothing (trousers to a gown) takes the whole body below the face, so the new
        // piece is free to have its own shape. Pose control holds the body during that strong repaint.
        if (plan.outfitChange()) runCatching {
            val pb = personBox(c, backend, img, b) ?: b
            val person = EaselTools.segmentPerson(c, backend, img, pb)
            val g = plan.garment() ?: EaselWords.Garment.FULL
            val m = EaselTools.garmentMask(c, backend, img, person, pb, g)
            if (EaselTools.maskBounds(m) != null) return Found(pb, m, "$by, " + (when (g) { EaselWords.Garment.UPPER -> "whole top"; EaselWords.Garment.LOWER -> "whole bottom"; else -> "whole outfit" }), true)
        }
        var mask = if (plan.op == "add") ovalMask(img.width, img.height, b)
        else runCatching {
            // 1.70: the box alone often outlined only small parts (straps and a sash, not the tunic). Three points down the
            // middle of the box tell the outline tool which thing is meant.
            val bh = b.y2 - b.y1
            EaselTools.segment(c, backend, img, listOf(Triple(b.x1, b.y1, 2), Triple(b.x2, b.y2, 3),
                Triple(b.cx, b.cy, 1), Triple(b.cx, b.y1 + bh * 0.3f, 1), Triple(b.cx, b.y1 + bh * 0.7f, 1)))
        }.getOrNull()?.takeIf { EaselTools.maskBounds(it) != null } ?: ovalMask(img.width, img.height, b)
        if (plan.op == "remove") mask = removeMask(mask, b)
        else if (plan.op != "add" && coverage(mask, b) < 0.45f) {
            // still mostly outside the outline: the finder's box is the better guide, so most of the box is changed too
            mask = mask.copy(Bitmap.Config.ARGB_8888, true).also { m ->
                val gx = (b.x2 - b.x1) * 0.04f; val gy = (b.y2 - b.y1) * 0.04f
                Canvas(m).drawOval(RectF(b.x1 + gx, b.y1 + gy, b.x2 - gx, b.y2 - gy), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
            }
            by += ", box used because the outline was thin"
        }
        return Found(b, mask, by)
    }

    /** The box of the person that [b] (a piece of clothing, say) belongs to, from the pose finder. Null when no person is there. */
    fun personBox(c: Context, backend: String, img: Bitmap, b: EaselWords.Box): EaselWords.Box? {
        val people = runCatching { io.github.xororz.localdream.data.EaselPose.find(c, backend, img) }.getOrElse { return null }
        val p = people.filter { it.box[0] <= b.cx && b.cx <= it.box[2] && it.box[1] <= b.cy && b.cy <= it.box[3] }.maxByOrNull { it.score } ?: return null
        return EaselWords.Box(p.box[0].coerceAtLeast(0f), p.box[1].coerceAtLeast(0f), p.box[2].coerceAtMost(img.width.toFloat()), p.box[3].coerceAtMost(img.height.toFloat()), p.score, 0)
    }

    /** How much of the box the white part of the mask fills (0..1). */
    fun coverage(mask: Bitmap, b: EaselWords.Box): Float {
        val x1 = b.x1.toInt().coerceIn(0, mask.width - 1); val x2 = b.x2.toInt().coerceIn(x1 + 1, mask.width)
        val y1 = b.y1.toInt().coerceIn(0, mask.height - 1); val y2 = b.y2.toInt().coerceIn(y1 + 1, mask.height)
        val w = x2 - x1; val h = y2 - y1; val px = IntArray(w * h); mask.getPixels(px, 0, w, x1, y1, w, h)
        return px.count { ((it shr 16) and 255) > 100 }.toFloat() / (w * h)
    }

    /** A place for a new object: never a huge or very long box (the model sometimes boxes what the object goes on). */
    fun addBox(b: EaselWords.Box, w: Int, h: Int): EaselWords.Box {
        val m = minOf(w, h).toFloat()
        val bw = b.x2 - b.x1; val bh = b.y2 - b.y1
        val ok = bw <= m * 0.45f && bh <= m * 0.45f && bw / bh in 0.4f..2.5f
        if (ok) return b
        val side = kotlin.math.sqrt(bw * bh).coerceIn(m * 0.14f, m * 0.32f)
        val cx = b.cx.coerceIn(side / 2, w - side / 2); val cy = b.cy.coerceIn(side / 2, h - side / 2)
        return EaselWords.Box(cx - side / 2, cy - side / 2, cx + side / 2, cy + side / 2, b.score, b.cls)
    }

    /**
     * The area to erase: the found shape made a little bigger (thin parts and soft edges get missed), and, when the shape
     * covers little of its box (the finder saw more than the outline caught, e.g. arrows above a quiver), most of the box too.
     */
    fun removeMask(mask: Bitmap, b: EaselWords.Box): Bitmap {
        val w = mask.width; val h = mask.height
        val px = IntArray(w * h); mask.getPixels(px, 0, w, 0, 0, w, h)
        val s = 4; val sw = (w + s - 1) / s; val sh = (h + s - 1) / s
        val small = BooleanArray(sw * sh)
        for (y in 0 until h) for (x in 0 until w) if (((px[y * w + x] shr 16) and 255) > 100) small[(y / s) * sw + x / s] = true
        val bx1 = (b.x1 / s).toInt().coerceIn(0, sw - 1); val bx2 = (b.x2 / s).toInt().coerceIn(0, sw - 1)
        val by1 = (b.y1 / s).toInt().coerceIn(0, sh - 1); val by2 = (b.y2 / s).toInt().coerceIn(0, sh - 1)
        var inBox = 0
        for (y in by1..by2) for (x in bx1..bx2) if (small[y * sw + x]) inBox++
        val cover = inBox.toFloat() / ((bx2 - bx1 + 1) * (by2 - by1 + 1)).coerceAtLeast(1)
        if (cover < 0.55f) {
            val cx = (bx1 + bx2) / 2f; val cy = (by1 + by2) / 2f; val rx = (bx2 - bx1) / 2f * 0.92f; val ry = (by2 - by1) / 2f * 0.92f
            for (y in by1..by2) for (x in bx1..bx2) { val dx = (x - cx) / rx.coerceAtLeast(1f); val dy = (y - cy) / ry.coerceAtLeast(1f); if (dx * dx + dy * dy <= 1f) small[y * sw + x] = true }
        }
        val r = (minOf(w, h) * 0.02f / s).toInt().coerceAtLeast(1)
        val tmp = BooleanArray(sw * sh); val out = BooleanArray(sw * sh)
        for (y in 0 until sh) for (x in 0 until sw) { var v = false; var k = maxOf(0, x - r); while (!v && k <= minOf(sw - 1, x + r)) { v = small[y * sw + k]; k++ }; tmp[y * sw + x] = v }
        for (y in 0 until sh) for (x in 0 until sw) { var v = false; var k = maxOf(0, y - r); while (!v && k <= minOf(sh - 1, y + r)) { v = tmp[k * sw + x]; k++ }; out[y * sw + x] = v }
        for (y in 0 until h) for (x in 0 until w) px[y * w + x] = if (out[(y / s) * sw + x / s]) Color.WHITE else Color.BLACK
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w, 0, 0, w, h) }
    }

    /**
     * A change of light for the whole picture (night, sunset, winter, fog, storm): the colors are shifted first with plain
     * image math, so a gentle repaint is enough and the people and things stay the same. Returns null for other looks.
     * Values: brightness, saturation, then red / green / blue gains, and a lift of the darks (fog).
     */
    fun gradeFor(text: String): FloatArray? {
        val t = text.lowercase()
        fun has(vararg k: String) = k.any { Regex("\\b" + it + "\\b").containsMatchIn(t) }
        return when {
            has("night", "midnight", "moonlight", "moonlit", "moon") -> floatArrayOf(0.50f, 0.75f, 0.78f, 0.90f, 1.22f, 0f)
            has("sunset", "sunrise", "dusk", "dawn", "golden hour", "evening") -> floatArrayOf(0.85f, 1.10f, 1.18f, 0.97f, 0.78f, 0f)
            has("winter", "snow", "snowy", "snowing", "frost", "frozen") -> floatArrayOf(1.08f, 0.55f, 0.96f, 1.00f, 1.10f, 0.10f)
            has("fog", "foggy", "mist", "misty", "haze") -> floatArrayOf(1.00f, 0.60f, 1.00f, 1.00f, 1.02f, 0.22f)
            has("storm", "stormy", "rain", "raining", "rainy", "overcast", "thunderstorm") -> floatArrayOf(0.68f, 0.60f, 0.90f, 0.96f, 1.08f, 0.04f)
            else -> null
        }
    }
    fun grade(img: Bitmap, text: String): Bitmap? {
        val g = gradeFor(text) ?: return null
        val w = img.width; val h = img.height; val px = IntArray(w * h); img.getPixels(px, 0, w, 0, 0, w, h)
        for (i in px.indices) {
            val p = px[i]; var r = ((p shr 16) and 255) / 255f; var gg = ((p shr 8) and 255) / 255f; var b = (p and 255) / 255f
            val lum = 0.299f * r + 0.587f * gg + 0.114f * b
            r = lum + (r - lum) * g[1]; gg = lum + (gg - lum) * g[1]; b = lum + (b - lum) * g[1]
            r = (r * g[0] * g[2]) * (1 - g[5]) + g[5]; gg = (gg * g[0] * g[3]) * (1 - g[5]) + g[5]; b = (b * g[0] * g[4]) * (1 - g[5]) + g[5]
            px[i] = (p and 0xFF000000.toInt()) or ((r.coerceIn(0f, 1f) * 255).toInt() shl 16) or ((gg.coerceIn(0f, 1f) * 255).toInt() shl 8) or (b.coerceIn(0f, 1f) * 255).toInt()
        }
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setPixels(px, 0, w, 0, 0, w, h) }
    }
}
