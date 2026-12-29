package io.github.xororz.localdream.service

import android.content.Context
import io.github.xororz.localdream.data.EaselCards
import io.github.xororz.localdream.data.EaselPose
import io.github.xororz.localdream.data.LoraLibrary
import org.json.JSONObject

/**
 * 2.33: groups of people, for every painter in the app (Create, Stories, the connector):
 *  - how many people the words ask for,
 *  - a skeleton for each of them before painting, so bodies do not merge,
 *  - the count after painting, so a missing person is noticed.
 */
object EaselPeople {
    const val MAX = 4
    private val NUM = mapOf("two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "both" to 2)
    private const val PLURAL = "women|men|people|persons|girls|boys|ladies|guys|friends|sisters|brothers|soldiers|knights|warriors|guards|adventurers|characters|figures|travell?ers|elves|dwarves|orcs|wizards|witches|pirates|thieves|dancers|children|kids|adults"
    private const val SINGLE = "woman|man|girl|boy|lady|guy|person|soldier|knight|warrior|guard|adventurer|elf|dwarf|orc|wizard|witch|pirate|thief|dancer|child|king|queen|prince|princess|priest|monk|merchant|bartender|barbarian|ranger|samurai|ninja"
    private val CROWD = Regex("\\b(crowd|crowded|army|armies|audience|group of|many people|dozens|hundreds|villagers|passers-?by|mob|troops|busy (street|market))\\b", RegexOption.IGNORE_CASE)
    private val CLOSE = Regex("\\b(close[- ]?up|headshots?|portrait|bust|upper body|waist up|face only|head and shoulders|selfie)\\b", RegexOption.IGNORE_CASE)
    /** Bodies that touch or lie down: a side-by-side skeleton would fight the words. */
    private val TOUCH = Regex("\\b(hug\\w*|embrac\\w*|kiss\\w*|danc\\w*|fight\\w*|wrestl\\w*|duel\\w*|grappl\\w*|carry\\w*|rid(e|es|ing)|lying|lies|asleep|sleep\\w*|swim\\w*|fly\\w*|falling|climb\\w*|back to back|on (his|her|their) (back|lap|shoulders)|holding (each other|hands)|cuddl\\w*|massag\\w*|in bed|sex\\w*|nude|naked)\\b", RegexOption.IGNORE_CASE)

    /** How many people the words ask for. 0 = none, a crowd, or not clear (then nothing is checked). */
    fun count(prompt: String): Int {
        val t = " " + prompt.lowercase().replace(Regex("\\s+"), " ") + " "
        if (CROWD.containsMatchIn(t)) return 0
        // tag style: 2girls, 1boy
        val tags = Regex("\\b(\\d)\\s?(girl|boy|other)s?\\b").findAll(t).toList()
        if (tags.isNotEmpty()) return tags.distinctBy { it.value.trim() }.sumOf { it.groupValues[1].toInt() }
        if (Regex("\\bsolo\\b").containsMatchIn(t)) return 1
        Regex("\\b(two|three|four|five|six|[2-6])\\s+(?:[a-z'-]+\\s+){0,3}?($PLURAL)\\b(?: together)?").find(t)?.let { m ->
            return NUM[m.groupValues[1]] ?: m.groupValues[1].toInt()
        }
        if (Regex("\\b(a|the|young|old|elderly|married|happy) (?:[a-z-]+ )?couple\\b|\\b(twins|duo)\\b|\\bpair of (?:[a-z-]+ )?($PLURAL)\\b").containsMatchIn(t)) return 2
        if (Regex("\\btrio\\b").containsMatchIn(t)) return 3
        // "a tall woman ... a bearded man": each person noun once; the same noun again counts only after "another" / "and a"
        val seen = ArrayList<String>()
        for (m in Regex("\\b(and (?:a|an)|another|a|an|one)\\s+(?:[a-z0-9'-]+\\s+){0,5}?($SINGLE)\\b").findAll(t)) {
            val noun = m.groupValues[2]
            if (noun !in seen || m.groupValues[1] == "another" || m.groupValues[1].startsWith("and")) seen.add(noun)
        }
        return seen.size
    }

    /** Skeletons (COCO-17 points, picture pixels) for [n] people side by side in a [w] x [h] picture, or null when the words ask for something a line-up cannot show. */
    fun layout(n: Int, w: Int, h: Int, words: String): List<Array<FloatArray>>? {
        if (n !in 2..MAX || TOUCH.containsMatchIn(words) || CLOSE.containsMatchIn(words)) return null
        val asked = EaselPose.fromWords(words)
        val all = asked?.takeIf { it.second == "all" && it.first in setOf("sit", "kneel", "walk", "run", "squat", "stand", "cross_legs") }?.first
        val ids = if (all != null) List(n) { all } else {
            val base = mutableListOf("stand", "hips", "stand", "cross")
            if (asked != null && asked.second != "all") base[0] = asked.first
            base.take(n)
        }
        val s = minOf(h * 1.0f, w / (n * 0.37f))
        return ids.mapIndexed { i, id ->
            val pts = EaselPose.presets.first { it.id == id }.pts
            val flip = i % 2 == 1                    // every second person mirrored: they turn to each other
            val low = pts.filter { it[0] >= 0f }.maxOf { it[1] }
            val cx = w * (i + 0.5f) / n
            val oy = h * 0.95f - low * s
            Array(17) { k ->
                // a mirrored person swaps left and right points, so the skeleton colours stay right
                val src = if (flip && k > 0) (if (k % 2 == 1) k + 1 else k - 1) else k
                val q = pts[src]
                if (q[0] < 0f) floatArrayOf(0f, 0f, 0f) else floatArrayOf(cx + (if (flip) 0.5f - q[0] else q[0] - 0.5f) * s, oy + q[1] * s, 1f)
            }
        }
    }

    /**
     * The pose guide for a group, on the engine's 1024 square (a wide or tall picture is the middle part of that square).
     * [firm] = second try after a person was missing: the skeleton is held harder and longer.
     */
    fun guide(c: Context, n: Int, w: Int, h: Int, words: String, firm: Boolean = false): EaselPose.Control? {
        if (!EaselPose.installed(c)) return null
        val people = layout(n, w, h, words) ?: return null
        val dx = (1024 - w) / 2f; val dy = (1024 - h) / 2f
        val moved = people.map { kp -> EaselPose.Person(floatArrayOf(0f, 0f, 1024f, 1024f), 1f, Array(17) { k -> if (kp[k][2] <= 0f) kp[k] else floatArrayOf(kp[k][0] + dx, kp[k][1] + dy, 1f) }) }
        val img = EaselPose.draw(moved, 1024, 1024) ?: return null
        return EaselPose.Control(img, EaselPose.dir(c).absolutePath, if (firm) 0.95f else 0.7f, if (firm) 0.8f else 0.5f)
    }

    /** People in a painted picture that are big enough to be meant (not far-away background figures). Null = could not look. */
    fun seen(c: Context, backend: String, img: android.graphics.Bitmap): Int? =
        runCatching { EaselPose.find(c, backend, img).count { it.box[3] - it.box[1] > img.height * 0.22f } }.getOrNull()

    /** Is [b] people closer to the wanted number than [a]? */
    fun better(want: Int, a: Int, b: Int) = Math.abs(want - b) < Math.abs(want - a)
}

/** 2.33: the same model rules for every painter: a normal model painted fast gets its speed LoRA, a drawn picture is held to its look. */
object EaselTune {
    /** 2.34: true while a part of a picture (an edit, a face) is painted, not a whole picture. */
    @Volatile var partPass = false
    private val DRAWN_NEG = "photo, photorealistic, realistic skin, camera, film grain"
    private val PHOTO_NEG = "drawing, painting, cartoon, anime, illustration, 3d render"

    fun speedLora(c: Context): String? = LoraLibrary.names(c).firstOrNull { n -> n.lowercase().contains("dmd") && LoraLibrary.resolve(c, n)?.let { LoraLibrary.isSdxl(c, it) } == true }

    /**
     * Changes a finished /generate request for an SDXL model. [loraNames] = the LoRAs already in it. Returns what was changed, for the note.
     * Weak repaints (faces, detail tiles) are left alone: the picture they start from already has the look.
     */
    fun apply(c: Context, model: String, req: JSONObject, loraNames: List<String>): String {
        val F = io.github.xororz.localdream.data.EaselFlags
        val done = ArrayList<String>()
        if (F.speedLora && EaselStoryEngine.needsSpeedLora(model, req.optInt("steps", 20), req.optDouble("cfg", 7.0).toFloat(), loraNames.any { EaselCards.isSpeed(it) })) {
            speedLora(c)?.let { n -> LoraLibrary.resolve(c, n) }?.let { f ->
                val a = req.optJSONArray("loras") ?: org.json.JSONArray()
                a.put(JSONObject().put("path", f.absolutePath).put("weight", 1.0))
                req.put("loras", a).put("steps", maxOf(req.optInt("steps"), 8)).put("cfg", 1.0).put("scheduler", "lcm")
                done.add("speed LoRA added (this model needs it at few steps)")
            }
        }
        val whole = !req.has("image") || req.optDouble("denoise_strength", 1.0) >= 0.5
        if (whole && F.guideSteps > 0 && !req.has("guide_steps") && req.optDouble("cfg", 7.0) <= 1.01) {
            val look = EaselStoryEngine.storyLook("", req.optString("prompt"))
            if (look != EaselStoryEngine.Look.ANY) {
                val neg = req.optString("negative_prompt")
                val add = if (look == EaselStoryEngine.Look.ILLUSTRATION) DRAWN_NEG else PHOTO_NEG
                req.put("negative_prompt", listOf(add, neg).filter { it.isNotBlank() }.joinToString(", ")).put("guide_steps", F.guideSteps).put("guide_cfg", 2.0)
                done.add("look held in the first ${F.guideSteps} steps")
            }
        }
        return done.joinToString(", ")
    }

    private val PHOTO_WORDS = Regex(",?\\s*\\b(natural skin texture|realistic anatomy|photorealistic|realistic|photo)\\b", RegexOption.IGNORE_CASE)
    /**
     * The words for an edit, in the look of the picture. [own] = the prompt the picture was painted with (empty for an opened photo),
     * [seen] = the look the vision model saw ("photo", "painting", "anime", "pixel") or null.
     * A drawn picture gets its own look words, and no "photo" words from the edit tools.
     */
    fun editWords(text: String, own: String, seen: String?): String {
        val look = when (seen) { "photo" -> EaselStoryEngine.Look.PHOTO; "painting", "anime", "pixel" -> EaselStoryEngine.Look.ILLUSTRATION; else -> EaselStoryEngine.storyLook("", own) }
        if (EaselStoryEngine.storyLook("", text) == EaselStoryEngine.Look.ILLUSTRATION) return text   // the user names a look: that wins
        val add = when {
            seen == null || own.isNotBlank() && EaselStoryEngine.lookPhrases(own).isNotEmpty() -> EaselStoryEngine.lookPhrases(own).take(2).joinToString(", ")
            seen == "photo" -> "photo"; seen == "anime" -> "anime illustration"; seen == "pixel" -> "pixel art"; else -> "digital painting"
        }
        val base = if (look == EaselStoryEngine.Look.ILLUSTRATION) text.replace(PHOTO_WORDS, "").trim().trim(',').trim() else text
        val fresh = add.split(", ").filter { it.isNotBlank() && !base.contains(it, ignoreCase = true) }.joinToString(", ")
        return listOf(base, fresh).filter { it.isNotBlank() }.joinToString(", ")
    }
}
