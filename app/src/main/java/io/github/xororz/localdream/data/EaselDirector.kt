package io.github.xororz.localdream.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * The director: turns a plain-English request into a short list of steps for Easel's specialists.
 *  - With the on-phone language model installed, the model writes the plan (fixed JSON form).
 *  - Every plan is checked; a bad or missing answer falls back to the rule reader below.
 *  - Nothing runs until the user sees the plan and taps Go. Prompts in the plan can be edited.
 */
object EaselDirector {
    enum class Tool(val label: String) {
        CREATE("Paint a new picture"),
        EDIT("Change one part"),
        REMOVE("Remove something"),
        BACKGROUND("New background"),
        RESTYLE("Restyle the whole picture"),
        FIX_FACE("Fix faces"),
        DETAIL("Add detail (×2 size)"),
        UPSCALE("Upscale ×4"),
    }

    data class Step(
        val tool: Tool,
        val text: String,       // CREATE / RESTYLE: SD prompt. BACKGROUND: the new scene. EDIT: what to paint.
        val clause: String,     // the user's words for this step (EDIT / REMOVE use them to find the thing)
    )

    data class Plan(val steps: List<Step>, val byModel: Boolean, val note: String)

    private const val SYSTEM = """You plan picture jobs for an offline image app that uses Stable Diffusion XL.
Reply with JSON only, in this form:
{"steps":[{"tool":"...","text":"...","clause":"..."}]}
Tools:
create = paint a new picture. text = Stable Diffusion prompt: short comma-separated tags, main subject first, keep every detail the user gave, add only style, light and quality words.
edit = change one part of the current picture. clause = the user's words for it. text = what to paint there, 1 to 4 words.
remove = take something out of the current picture. clause = the user's words.
background = new background behind the main subject. text = the new scene as tags.
style = change the look of the whole picture (night, winter, watercolor, anime). text = prompt tags for the whole new look.
fix_face = repaint faces sharper. detail = add fine detail. upscale = make bigger.
Every text is at most 10 words. Tool names are exactly: create, edit, remove, background, style, fix_face, detail, upscale.
Rules: use create only when there is no current picture or the user asks for a new one. Keep the user's order. Never add people, animals or objects the user did not ask for.
Example: no picture. User: a cozy cabin in the snow at night, painted
{"steps":[{"tool":"create","text":"cozy wooden cabin, snow, night, warm window light, painting, detailed","clause":""}]}
Example: has picture. User: make her shirt a bikini and put her on a beach at sunset
{"steps":[{"tool":"edit","text":"bikini","clause":"make her shirt a bikini"},{"tool":"background","text":"beach, sunset, ocean, golden light","clause":"put her on a beach at sunset"}]}
Example: has picture. User: remove her pants, give her shorts
{"steps":[{"tool":"edit","text":"denim shorts, bare legs","clause":"her pants"}]}
(Changing clothes is always ONE edit step: clause names the clothing in the picture, text is what she wears after. Use remove only for whole people, animals and objects.)
Example: has picture. User: remove the man on the left then make it winter
{"steps":[{"tool":"remove","text":"","clause":"remove the man on the left"},{"tool":"style","text":"winter, snow, cold light","clause":"make it winter"}]}"""

    /** Tool names from the model, forgiving small spelling slips ("styreline" -> style). */
    private fun tool(s0: String): Tool? {
        val s = s0.trim().lowercase().replace("-", "_").replace(" ", "_")
        return when {
            s in setOf("create", "new", "paint", "generate") -> Tool.CREATE
            s.startsWith("edit") || s in setOf("change", "repaint", "replace") -> Tool.EDIT
            s.startsWith("remov") || s in setOf("erase", "delete") -> Tool.REMOVE
            s.startsWith("backg") || s == "bg" -> Tool.BACKGROUND
            "sty" in s || s.startsWith("look") -> Tool.RESTYLE
            "face" in s -> Tool.FIX_FACE
            s.startsWith("detail") -> Tool.DETAIL
            s.startsWith("upsc") || s == "enlarge" -> Tool.UPSCALE
            else -> null
        }
    }
    private val FILLER = Regex("^(?:(?:i want|i'd like|i would like|give me|can you|could you|please|make me|make|draw|paint|create|generate|show me)\\s+)*(?:(?:a|an) )?(?:(?:picture|image|photo|painting|drawing|render) of\\s+)?", RegexOption.IGNORE_CASE)
    /** The user's own words as the start of the prompt, then up to 8 of the model's extra tags. */
    fun keepUserWords(req: String, model: String): String {
        val mine = req.trim().replace(FILLER, "").replace(Regex("\\b(kind of|sort of|like a|i guess)\\b", RegexOption.IGNORE_CASE), "").replace(Regex("\\s+"), " ").trim().trim(',', '.')
        val have = mine.lowercase()
        // the helper may add light, detail and quality words, but never a look (that is the user's choice and decides the model)
        val looks = Regex("\\b(painting|painted|oil|watercolou?r|illustration|anime|manga|cartoon|photo|photograph|realistic|photorealistic|3d|render|sketch|drawing|concept art|digital art|pixel)\\b", RegexOption.IGNORE_CASE)
        val extra = model.split(',').map { it.trim().trim('.') }.filter { it.isNotBlank() && it.length <= 40 && !have.contains(it.lowercase()) && !looks.containsMatchIn(it) }.take(8)
        return (listOf(mine) + extra).joinToString(", ")
    }
    private fun words(s: String, n: Int) = s.split(' ').filter { it.isNotBlank() }.take(n).joinToString(" ")

    /** Builds a plan. Runs the language model when installed (call off the main thread). */
    fun plan(c: Context, request: String, hasPicture: Boolean, useModel: Boolean = true): Plan {
        val req = request.trim()
        // 1.64: the home server counts as a language model (before, a phone without its own model never asked it)
        if (useModel && EaselLlm.ready(c)) {
            val raw = EaselLlm.chat(c, SYSTEM + EaselLearn.examplesText(c), (if (hasPicture) "Has picture. " else "No picture. ") + "User: " + req, maxTokens = 260)
            val p = raw?.let { parseModel(it, req, hasPicture) }
            if (p != null) return p.copy(note = "Planned by the ${EaselLlm.lastBy}.")
            return rules(req, hasPicture).copy(note = if (raw == null) (when {
                EaselLlm.lastBy.contains("there but gave no answer") -> "The home server is there but did not answer in time (it may be busy with other work), so Easel used its simple rule reader."
                EaselLlm.lastBy.contains("too busy") -> "The home server is too busy to answer (it is skipped for the next minutes), and the phone has no language model, so Easel used its simple rule reader."
                EaselLlm.lastBy.contains("not detected") -> "Home server not detected and no language model on the phone, so Easel used its simple rule reader."
                else -> "No language model answered, so Easel used its simple rule reader." })
                else "The answer from the ${EaselLlm.lastBy} did not make sense, so Easel used its rule reader.")
        }
        return rules(req, hasPicture).copy(note = if (EaselLlm.ready(c)) "" else "Rule reader (no language model: none on the phone and the home server is off).")
    }

    /** Reads the model's JSON. Returns null when it is not a usable plan. */
    fun parseModel(raw: String, req: String, hasPicture: Boolean): Plan? {
        // read each {"tool": ..., "text": ..., "clause": ...} on its own, so a broken ending does not lose the plan
        val items = ArrayList<Triple<String, String, String>>()
        val strict = runCatching {
            val a = raw.indexOf('{'); val b = raw.lastIndexOf('}')
            JSONObject(raw.substring(a, b + 1)).getJSONArray("steps")
        }.getOrNull()
        if (strict != null) for (i in 0 until strict.length()) strict.optJSONObject(i)?.let { o -> items.add(Triple(o.optString("tool"), o.optString("text"), o.optString("clause"))) }
        else {
            val obj = Regex("\\{[^{}]*\"tool\"[^{}]*\\}?").findAll(raw)
            for (m in obj) {
                val t = m.value
                fun field(k: String) = Regex("\"$k\"\\s*:\\s*\"([^\"]*)").find(t)?.groupValues?.get(1) ?: ""
                items.add(Triple(field("tool"), field("text"), field("clause")))
            }
        }
        val out = ArrayList<Step>()
        for ((tn, tx, cl) in items.take(6)) {
            val t = tool(tn) ?: continue
            var text = tx.trim().trim('"', ',', ' ')
            var clause = cl.trim().trim(',', '.', ' ')
            when (t) {
                Tool.CREATE -> text = keepUserWords(req, text)
                Tool.RESTYLE, Tool.BACKGROUND -> {
                    if (text.isBlank()) text = rules(clause.ifBlank { req }, true).steps.firstOrNull { it.tool == t }?.text ?: clause
                    text = words(text, 16)
                }
                Tool.EDIT -> { if (clause.isBlank()) clause = req; if (text.isBlank()) text = EaselWords.parse(clause).newText; text = words(text, 8) }
                Tool.REMOVE -> if (clause.isBlank()) clause = req
                else -> {}
            }
            if (t in setOf(Tool.CREATE, Tool.RESTYLE, Tool.BACKGROUND) && text.isBlank()) return null
            out.add(Step(t, text, clause))
        }
        if (out.isEmpty()) return null
        mergeClothing(out).let { m -> out.clear(); out.addAll(m) }
        if (!hasPicture && out.first().tool != Tool.CREATE) out.add(0, Step(Tool.CREATE, req, ""))
        if (hasPicture && out.all { it.tool == Tool.CREATE } && !Regex("\\bnew (picture|image|one|photo)\\b", RegexOption.IGNORE_CASE).containsMatchIn(req)) return null  // asked to edit, planned a new picture: distrust
        return Plan(out, true, "")
    }

    /**
     * 1.63: "remove her pants, give her shorts" is ONE change of clothes, not an erase followed by a new item.
     * (Run as two steps, the erase wiped the legs and the second step repainted the whole body.)
     * A "remove <clothing>" step followed by a step that names clothing for the same body area becomes one EDIT:
     * found by the first step's words, painted with the second step's text.
     */
    fun mergeClothing(steps: List<Step>): List<Step> {
        val out = ArrayList<Step>(); var i = 0
        while (i < steps.size) {
            val s = steps[i]; val next = steps.getOrNull(i + 1)
            val g1 = if (s.tool == Tool.REMOVE) EaselWords.garmentOf(s.clause) else null
            val g2 = if (g1 != null && next != null && next.tool == Tool.EDIT) EaselWords.garmentOf(next.text + " " + next.clause) else null
            if (g1 != null && g2 != null && (g1 == g2 || g1 == EaselWords.Garment.FULL || g2 == EaselWords.Garment.FULL)) {
                out.add(Step(Tool.EDIT, next!!.text.ifBlank { EaselWords.parse(next.clause).newText }, s.clause)); i += 2
            } else { out.add(s); i += 1 }
        }
        return out
    }

    private val SPLIT = Regex("\\s*(?:,\\s*)?(?:\\band then\\b|\\bthen\\b|\\balso\\b|;|\\band\\b(?=\\s+(?:make|turn|change|remove|delete|erase|put|give|add|fix|upscale|restyle|set)\\b))\\s*")

    /** The offline rule reader: splits "X and then Y" and maps each part to a tool. */
    fun rules(req: String, hasPicture: Boolean): Plan {
        if (!hasPicture) return Plan(listOf(Step(Tool.CREATE, req, "")), false, "")
        val out = ArrayList<Step>()
        for (part in req.split(SPLIT).map { it.trim().trim(',', '.') }.filter { it.isNotBlank() }) {
            val t = " " + part.lowercase() + " "
            fun after(vararg keys: String): String {
                for (k in keys) { val i = t.indexOf(k); if (i >= 0) return t.substring(i + k.length).trim() }
                return part
            }
            when {
                Regex(" (new|change the|replace the) background").containsMatchIn(t) || t.contains(" background to ") || t.contains(" background with ") ->
                    out.add(Step(Tool.BACKGROUND, after(" background to ", " background with ", " background of ", " background "), part))
                Regex(" (put|place|move) (her|him|them|it|the [a-z]+) (on|in|at|into|onto) ").containsMatchIn(t) ->
                    out.add(Step(Tool.BACKGROUND, Regex(" (on|in|at|into|onto) (a |an |the )?(.+)$").find(t)?.groupValues?.get(3)?.trim() ?: part, part))
                Regex(" (make|turn) (it|this|the picture|the image|everything) ").containsMatchIn(t) || Regex(" (in the style of|as a|style) ").containsMatchIn(t) && !t.contains(" her ") && !t.contains(" his ") ->
                    out.add(Step(Tool.RESTYLE, after(" into ", " look like ", " it ", " this ", " style of ", " as a "), part))
                Regex(" fix (her|his|the|their)? ?faces? ").containsMatchIn(t) || t.contains(" sharper face") -> out.add(Step(Tool.FIX_FACE, "", part))
                Regex(" (upscale|bigger|enlarge|higher resolution) ").containsMatchIn(t) -> out.add(Step(Tool.UPSCALE, "", part))
                Regex(" (more detail|add detail|sharpen|sharper) ").containsMatchIn(t) -> out.add(Step(Tool.DETAIL, "", part))
                else -> {
                    val e = EaselWords.parse(part)
                    if (e.action == EaselWords.Action.REMOVE && !e.asksFill) out.add(Step(Tool.REMOVE, "", part))
                    else out.add(Step(Tool.EDIT, e.newText, part))
                }
            }
        }
        if (out.isEmpty()) out.add(Step(Tool.EDIT, EaselWords.parse(req).newText, req))
        return Plan(mergeClothing(out), false, "")
    }
}
