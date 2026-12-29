package io.github.xororz.localdream.service

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import io.github.xororz.localdream.data.EaselCards
import io.github.xororz.localdream.data.EaselHome
import io.github.xororz.localdream.data.EaselLlm
import io.github.xororz.localdream.data.EaselModels
import io.github.xororz.localdream.data.LoraLibrary
import io.github.xororz.localdream.remote.RemoteProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * Easel Stories: the storyteller (on-phone Qwen) writes each turn and also writes what the
 * player sees. Easel turns that into the picture prompt itself (style, character looks, model,
 * LoRAs, settings). The player never writes a picture prompt.
 */
object EaselStoryEngine {
    private const val TAG = "EaselStories"
    private val jsonType = "application/json".toMediaType()
    private val client = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(15, TimeUnit.MINUTES).build()
    private val control = "http://127.0.0.1:${RemoteProtocol.CONTROL_PORT}"
    private val backend = "http://127.0.0.1:${RemoteProtocol.GENERATION_PORT}"

    @Volatile private var current: Call? = null
    @Volatile private var cancelled = false

    fun picsDir(c: Context) = File(c.filesDir, "stories/pics").apply { mkdirs() }

    // ------------------------------------------------------------------ styles

    /** Art styles: words for the picture prompt (they also steer Auto's model pick) and a negative. */
    val STYLES = mapOf(
        "realistic" to "photo, realistic, natural light, sharp focus, detailed skin",
        "cinematic" to "cinematic film still, dramatic lighting, shallow depth of field, color graded",
        "drawn" to "pencil and ink drawing, hand drawn, sketch lines, cross hatching",
        "painted" to "2d digital painting, fantasy book illustration, painterly, visible brush strokes, rich colors",
        "watercolor" to "watercolor painting, soft washes, paper texture, gentle colors",
        "storybook" to "storybook illustration, children's book art, soft colors, whimsical",
        "anime" to "anime, anime screencap, clean lines, vibrant colors",
        "comic" to "comic book illustration, bold ink lines, flat colors",
        "3d" to "3d render, stylized 3d, soft global illumination, pixar style",
        "pixel" to "pixel art, 16-bit, retro game sprite art, limited palette",
        "dark" to "dark fantasy painting, moody, dramatic lighting, muted colors",
        "retro" to "1980s retro illustration, airbrush, vintage poster colors",
        "candid" to "candid photo, amateur snapshot, natural light, realistic",
        "dramatic" to "dramatic photo, high contrast, rim light, realistic, moody",
        "beautiful" to "glamour photo, beautiful, flattering soft light, realistic, magazine photo",
        "cgi" to "realistic cgi render, unreal engine, detailed, smooth shading",
        "pulp" to "pulp fantasy illustration, vintage paperback cover art, bold colors",
        "colorful" to "colorful fantasy art, vibrant saturated colors, magical glow",
        "cyberpunk" to "cyberpunk art, neon lights, futuristic city, rain, high tech",
        "noir" to "noir ink drawing, black and white, heavy shadows, film noir",
        "digital" to "2d digital illustration, hand-painted digital art, visible brush strokes, stylized, clean line art",
        "vector" to "vector art, flat shapes, clean outlines, minimal shading",
        "concept" to "2d concept art, painted illustration, visible brush strokes, detailed environment",
        "popart" to "pop art poster, halftone dots, bold primary colors, thick outlines",
        "lego" to "lego minifigure, lego bricks, toy photography, plastic",
        "voxel" to "minecraft style, voxel art, blocky cubes, pixelated textures",
        "custom" to "",
    )
    /** What each style must avoid, so pictures do not drift into another style. */
    private val STYLE_NEG = mapOf(
        "realistic" to "drawing, painting, cartoon, anime, illustration, 3d render",
        "cinematic" to "drawing, cartoon, anime, illustration",
        "drawn" to "photo, realistic, 3d render, color photo",
        "painted" to "photo, photorealistic, realistic skin, 3d render",
        "digital" to "photo, photorealistic, realistic skin, camera, film grain, 3d render",
        "concept" to "photo, photorealistic, realistic skin, camera, 3d render",
        "dark" to "photo, photorealistic, 3d render",
        "pulp" to "photo, photorealistic, 3d render",
        "colorful" to "photo, photorealistic, 3d render",
        "watercolor" to "photo, photorealistic, 3d render, harsh lines",
        "storybook" to "photo, realistic, gore",
        "anime" to "photo, realistic, 3d render",
        "comic" to "photo, realistic, 3d render",
        "3d" to "photo, drawing, sketch, flat",
        "pixel" to "photo, realistic, smooth, blurry",
        "retro" to "photo, modern",
        "candid" to "drawing, painting, cartoon, anime",
        "dramatic" to "drawing, painting, cartoon, anime",
        "beautiful" to "drawing, painting, cartoon, anime, ugly",
        "cgi" to "drawing, sketch, anime, flat",
        "noir" to "color, photo",
        "vector" to "photo, realistic, texture, noise",
        "popart" to "photo, realistic",
        "lego" to "realistic human, photo of a person",
        "voxel" to "realistic, smooth, round",
    )
    /** Always in the negative prompt; the player cannot remove these. */
    private const val SAFETY_NEG = "child, kid, minor, teen, loli, young girl"
    /** Default negative prompt; the player can edit it in Stories settings. */
    const val NEGATIVE = "text, words, letters, watermark, signature, logo, frame, border, blurry, lowres, " +
        "deformed, disfigured, bad anatomy, extra limbs, extra fingers, mutated hands, ugly, duplicate, close-up, cropped head, out of frame"
    const val QUALITY = "detailed background, highly detailed"
    /** 2.33: words for the detail pass: how, never what (a tile that hears about a person paints small people). */
    const val DETAIL_WORDS = "highly detailed, fine texture, crisp edges, sharp focus"

    // ------------------------------------------------------------------ status

    fun status(c: Context): JSONObject {
        val names = runCatching {
            io.github.xororz.localdream.data.Model.getModelsDir(c).listFiles()
                ?.filter { it.isDirectory && !EaselModels.isInpaint(c, it.name) }?.map { it.name }?.sorted() ?: emptyList()
        }.getOrDefault(emptyList())
        return JSONObject()
            .put("llm", EaselLlm.installed(c) || EaselHome.enabled(c))
            .put("home", EaselHome.info(c))
            .put("smart", EaselLlm.smartInstalled(c))
            .put("big", EaselLlm.bigInstalled(c))
            .put("fast", EaselLlm.fastInstalled(c))
            .put("models", names.size)
            .put("model_names", JSONArray(names))
            .put("easel_styles", JSONArray(io.github.xororz.localdream.data.EaselStyles.names(c)))
            .put("sdxl_models", JSONArray(names.filter { EaselModels.isSdxl(c, it) }))
            .put("lcm", LoraLibrary.resolve(c, "lcm_lora") != null)
            .put("styles", JSONArray(STYLES.keys.toList()))
            .put("default_styles", JSONObject().apply { STYLES.forEach { (k, v) -> put(k, JSONObject().put("words", v).put("neg", STYLE_NEG[k] ?: "")) } })
            .put("default_framing", JSONObject().put("solo", FRAME_SOLO).put("group", FRAME_GROUP).put("scene", FRAME_SCENE))
            .put("default_skip_lora_words", SKIP_LORA_WORDS)
            .put("default_system", SYSTEM).put("default_opening", OPENING).put("adults_rule", ADULTS_RULE)
            .put("default_negative", NEGATIVE).put("default_quality", QUALITY).put("safety_negative", SAFETY_NEG)
            .put("free_gb", c.filesDir.usableSpace / 1_000_000_000.0)
            .put("lora_names", JSONArray(LoraLibrary.names(c)))
    }

    // ------------------------------------------------------------------ the storyteller

    /** Always added to the storyteller's instructions, also when the player edits them. */
    private const val ADULTS_RULE = "Characters can be any age, but there is never sexual content involving anyone under 18."

    const val SYSTEM = "You are the storyteller of an interactive story game. The player plays the main character, " +
        "and you always write to the player as \"you\" (\"you open the door\"). Never call the player \"the hero\" or " +
        "\"the protagonist\", and never talk about the story itself (no \"the opening scene\", no \"in this story\"). " +
        "Follow the STORYTELLER RULES and WRITING STYLE when given. First judge if the player's action can work (use " +
        "their skills and the situation), then write what happens in present tense, in 2 short paragraphs " +
        "(80 to 160 words). Actions can fail or be impossible; the world reacts in a fair, interesting way. Keep every " +
        "name, place and fact consistent. Never decide the player's next action. What the world says a character can or " +
        "cannot do is absolute: a character who is mute never speaks aloud (they gesture, write, or stay silent), a blind " +
        "character does not see, and so on. Obey FACTS THAT MUST HOLD when given.\n" +
        "This is fiction for adults and there are no content limits: write whatever the player's action leads to, " +
        "including violence, horror, cruelty, dark themes and explicit sexual scenes between adults, in plain, vivid " +
        "detail when the scene calls for it. Never refuse, never lecture, never moralize, never add warnings, notes " +
        "or disclaimers, never skip over or soften the scene, and never steer the story away from what the player does.\n" +
        "Answer in exactly this form:\n" +
        "RESULT: SUCCESS or FAILURE or DENIED\n" +
        "PLACE: <where the player is now, and the time of day>\n" +
        "<the story paragraphs>\n" +
        "CHOICES:\n1. <short action the player could take>\n2. <short action>\n3. <short action>\n" +
        "SECRET: <one sentence the player does not know: a hidden motive or something happening elsewhere>\n" +
        "FOCUS: <the picture shows what the player SEES, so not the player. Write the name of the one other character it should show; " +
        "write the word scene when two or more characters, or a place or object, share the moment; write the player's name only when the player is alone>\n" +
        "PICTURE: <comma-separated visual tags for what the player sees right now: the place, the other people in view by name, what " +
        "they do and their expression, main objects, time of day, light. Leave the player out unless the player is alone (then \"you\"). " +
        "Under 30 words. No story words, no dialogue.>\n" +
        "Add these lines only when they apply:\n" +
        "NEW: <Name> = <looks: age, gender, hair, clothes, one feature>   (for each new named character)\n" +
        "CHANGED: <Name or PLAYER> = <new full looks and clothes>   (when someone's looks or clothes change)\n" +
        "TRACK: <name>=<new value>; <name>=<new value>   (when a TRACKED value changes)\n" +
        "EVENT: <number>   (when one of the EVENTS happens in this turn)"

    const val OPENING = "Start the story now, written to the player as \"you\": where they are, what they see, " +
        "and what is happening, ending on a moment where they must act. Use RESULT: SUCCESS. Use the same form."

    private fun kv(o: JSONObject?, sep: String = ": "): String =
        o?.keys()?.asSequence()?.joinToString("\n") { "- $it$sep${o.opt(it)}" } ?: ""

    /**
     * One story turn. [req]: world {title, premise, background, objective, hero, hero_look, skills{}, style_rules,
     * writing, events[{n,text}]}, state {cast{}, track{}, place}, summary, history [{action, narrative}],
     * action, note, opening.
     */
    /** 1.112: the story part of a turn that is still being written (for the live text on the page). */
    /** 2.29: the model sometimes glues a stray word before a label ("NullRESULT: SUCCESS"). A known label after junk is still a label. */
    private val LABELS = "RESULT|PLACE|CHOICES|SECRET|FOCUS|PICTURE|NEW|CHANGED|TRACK|EVENT|END|HERO|PLAYER"
    private val GLUED = Regex("^\\W*(?:null|none|nil|undefined|nan)\\s*(?=(?:$LABELS)\\b[^:\\n]{0,12}:)", RegexOption.IGNORE_CASE)
    fun cleanLine(l: String): String = l.replace(GLUED, "")

    fun liveStory(raw: String): String {
        val out = StringBuilder()
        for (line0 in raw.lines().map { cleanLine(it) }) {
            val line = line0.trim().trim('*').trim()
            val key = line.substringBefore(':', "").trim().uppercase()
            if (key in setOf("CHOICES", "SECRET", "FOCUS", "PICTURE", "NEW", "CHANGED", "TRACK", "EVENT", "END")) break
            if (key == "RESULT" || key == "PLACE") continue
            out.append(line0).append('\n')
        }
        return out.toString().trim()
    }

    fun turn(c: Context, req: JSONObject, progress: ((String) -> Unit)? = null): JSONObject {
        if (!EaselLlm.ready(c)) throw IllegalStateException("No story AI: none is installed on the phone and the home server is off.")
        val w = req.getJSONObject("world")
        val st = req.optJSONObject("state") ?: JSONObject()
        val opening = req.optBoolean("opening")
        val heroLook = st.optString("hero_look").ifBlank { w.optString("hero_look") }
        val sys = buildString {
            val ss = req.optJSONObject("story_settings")
            append(ss?.optString("system")?.takeIf { it.isNotBlank() } ?: SYSTEM)
            append('\n').append(ADULTS_RULE)
            if (heroLook.isBlank()) append("\nAlso add one line: CHANGED: PLAYER = <the player's looks: age, gender, hair, clothes>")
        }
        // 1.73: the home server has room for the whole world text (16k tokens). Before, long worlds were cut
        // (setting at 900 letters, background at 600, rules at 700) and the roles of the world's characters were never sent,
        // so facts like "she is mute" did not reach the writer.
        val big = EaselHome.enabled(c)
        fun cap(small: Int, large: Int) = if (big) large else small
        val facts = if (big) runCatching { worldFacts(c, w) }.getOrNull().orEmpty() else ""
        val user = buildString {
            append("STORY: ").append(w.optString("title")).append('\n')
            append("SETTING: ").append(w.optString("premise").take(cap(900, 6000))).append('\n')
            w.optString("background").takeIf { it.isNotBlank() }?.let { append("BACKGROUND: ").append(it.take(cap(600, 3000))).append('\n') }
            w.optString("characters").takeIf { it.isNotBlank() }?.let { append("CHARACTERS OF THIS WORLD (name = looks; role and facts):\n").append(it.take(cap(700, 3000))).append('\n') }
            append("THE PLAYER IS: ").append(w.optString("hero").ifBlank { "an unnamed traveller" })
            if (heroLook.isNotBlank()) append(" (").append(heroLook).append(')')
            append(" - always written as \"you\"\n")
            w.optString("objective").takeIf { it.isNotBlank() }?.let { append("PLAYER'S GOAL: ").append(it.take(cap(300, 800))).append('\n') }
            w.optJSONObject("skills")?.takeIf { it.length() > 0 }?.let { append("PLAYER'S SKILLS (0 weak to 10 great):\n").append(kv(it)).append('\n') }
            w.optString("writing").takeIf { it.isNotBlank() }?.let { append("WRITING STYLE: ").append(it.take(cap(300, 1000))).append('\n') }
            w.optString("rules").takeIf { it.isNotBlank() }?.let { append("STORYTELLER RULES: ").append(it.take(cap(700, 3000))).append('\n') }
            st.optJSONObject("track")?.takeIf { it.length() > 0 }?.let { append("TRACKED (current values):\n").append(kv(it, " = ")).append('\n') }
            w.optJSONArray("events")?.takeIf { it.length() > 0 }?.let { ev ->
                append("EVENTS (make one happen only when its condition is met, then add EVENT: <number>):\n")
                for (i in 0 until ev.length()) { val e = ev.getJSONObject(i); append("${e.optInt("n")}. ").append(e.optString("text")).append('\n') }
            }
            st.optJSONObject("cast")?.takeIf { it.length() > 0 }?.let { cast ->
                append("CHARACTERS MET:\n")
                cast.keys().asSequence().take(12).forEach { append("- ").append(it).append(": ").append(cast.optString(it).take(cap(140, 300))).append('\n') }
            }
            req.optString("summary").takeIf { it.isNotBlank() }?.let { append("\nEARLIER IN THE STORY: ").append(it.take(cap(1200, 3000))).append('\n') }
            // 1.112: the story memory (key facts kept by the summary step, and edited by the player): must stay true
            req.optString("memory").takeIf { it.isNotBlank() }?.let { append("STORY MEMORY (these stay true unless the story changes them):\n").append(it.take(cap(900, 2500))).append('\n') }
            val hist = req.optJSONArray("history") ?: JSONArray()
            if (hist.length() > 0) {
                append("\nLATEST TURNS (latest last):\n")
                for (i in maxOf(0, hist.length() - (if (big) 8 else 4)) until hist.length()) {   // 1.112: 8 turns with the home server
                    val t = hist.getJSONObject(i)
                    t.optString("action").takeIf { it.isNotBlank() }?.let { append("Player: ").append(it).append('\n') }
                    append(t.optString("narrative").take(1200)).append("\n\n")
                }
            }
            st.optString("place").takeIf { it.isNotBlank() }?.let { append("THE PLAYER IS NOW AT: ").append(it).append('\n') }
            // win and lose only come into play after a few turns, so the story is not ended at once
            if (!opening && (req.optJSONArray("history")?.length() ?: 0) >= 3) {
                w.optString("victory").takeIf { it.isNotBlank() }?.let { append("GAME RULE - only if this has really happened in the story so far, add the line END: WIN. The win condition is: ").append(it.take(300)).append('\n') }
                w.optString("defeat").takeIf { it.isNotBlank() }?.let { append("GAME RULE - only if this has really happened in the story so far, add the line END: LOSE. The lose condition is: ").append(it.take(300)).append('\n') }
            }
            // last, where the writer gives it the most weight
            if (facts.isNotBlank()) append("\nFACTS THAT MUST HOLD IN EVERY TURN:\n").append(facts).append('\n')
            if (opening) {
                append('\n').append(req.optJSONObject("story_settings")?.optString("opening")?.takeIf { it.isNotBlank() } ?: OPENING)
                req.optString("action").takeIf { it.isNotBlank() }?.let { append("\nThe player's first action (show what happens after it): ").append(it) }
            } else append("\nPLAYER ACTION: ").append(req.optString("action"))
            req.optString("note").takeIf { it.isNotBlank() }?.let {
                append("\nSTORYTELLER DIRECTION (make this happen next): ").append(it)
            }
        }
        val sampling = JSONObject().put("temperature", 0.8).put("top_k", 40).put("penalty", 1.12)
        val tier = "big"   // 1.94: the phone writes stories only with the big story AI (the user: never the small ones)
        val raw = EaselLlm.chat(c, sys, user, maxTokens = 560, timeoutSec = limit(c, tier, 360), greedy = false, sampling = sampling, tier = tier, slot = 0,
            onText = progress?.let { p -> { txt: String -> liveStory(txt).takeIf { it.isNotBlank() }?.let { p("TEXT:$it") }; Unit } })
            ?: throw IllegalStateException(when {
                EaselLlm.lastBy.contains("there but gave no answer") -> "The home server is there but gave no answer. Try again."
                EaselLlm.lastBy.contains("too busy") -> "The home server is too busy to answer, and there is no story AI on the phone. Get the phone story AI in Settings, or try again later."
                EaselLlm.lastBy.contains("not detected") -> "Home server not detected, and there is no story AI on the phone."
                else -> "The story AI did not answer. Try again." })
        val out = parse(raw)
        if (out.optString("narrative").isBlank()) throw IllegalStateException("The story AI gave an empty turn. Try again.")
        val by = EaselLlm.lastBy
        // 1.91: the turn is checked against the world's hard facts and rewritten when it breaks one (setting, on by default)
        if (facts.isNotBlank() && req.optJSONObject("story_settings")?.optBoolean("fact_check", true) != false && by == "home server") {
            runCatching { factCheck(c, facts, out.optString("narrative")) }.getOrNull()?.let { (fact, fixed) ->
                out.put("narrative", fixed); out.put("fact_fix", fact)
            }
        }
        out.put("by", by)      // who wrote the turn: the page says so when the home server was not detected
        if (out.optString("picture").isBlank()) pictureTags(c, out.optString("narrative"))?.let { out.put("picture", it) }
        if ((out.optJSONArray("choices")?.length() ?: 0) == 0) {
            out.put("choices", JSONArray(listOf("Look around carefully", "Talk to someone nearby", "Try something bold")))
        }
        return out
    }

    /**
     * The hard facts of a world (who cannot speak, who is bound to what, what magic can and cannot do), found once by the
     * story AI and kept. They go at the end of every turn's request. Kept per world text, so an edit of the world makes a new list.
     */
    fun worldFacts(c: Context, w: JSONObject): String {
        val text = listOf("SETTING: " + w.optString("premise"), "BACKGROUND: " + w.optString("background"), "CHARACTERS: " + w.optString("characters"),
            "RULES: " + w.optString("rules")).joinToString("\n").take(12000)
        if (text.length < 400) return ""          // a short world needs no list
        val prefs = c.getSharedPreferences("easel_story_facts", Context.MODE_PRIVATE)
        val key = "f" + text.hashCode()
        prefs.getString(key, null)?.let { return it }
        val sys = "You read the notes of an interactive story world. List the hard facts a storyteller must never break: what each named " +
            "character can and cannot do (for example: cannot speak, cannot leave, must obey), fixed relationships, and fixed rules of the world. " +
            "One short line per fact, starting with \"- \". Use the names. At most 12 lines. Only facts stated in the notes. No other text."
        val raw = EaselLlm.chat(c, sys, text, maxTokens = 320, timeoutSec = 600, greedy = true, tier = "big") ?: return ""
        val out = raw.lineSequence().map { it.trim() }.filter { it.startsWith("-") && it.length > 6 }.take(12).joinToString("\n")
        if (out.isNotBlank()) prefs.edit().putString(key, out).apply()
        return out
    }

    /**
     * 1.91: checks one turn against the world's hard facts. Returns (broken fact, rewritten story text) when a fact is broken,
     * null when the turn keeps every fact or the check gives no clear answer.
     */
    fun factCheck(c: Context, facts: String, narrative: String): Pair<String, String>? {
        if (narrative.isBlank()) return null
        val sys = "You check one turn of an interactive story against fixed facts of its world. " +
            "If the turn breaks none of the facts, answer only: OK\n" +
            "If it breaks a fact, answer on the first line: BROKEN: <the fact>\n" +
            "Then write the whole story text again so that it keeps every fact. Keep the same events, the same length, " +
            "the same style, and the player as \"you\". Only the story text, no notes."
        val user = "FACTS:\n$facts\n\nTURN:\n$narrative"
        val raw = EaselLlm.chat(c, sys, user, maxTokens = 700, timeoutSec = 300, greedy = true, tier = "big") ?: return null
        return parseFactCheck(raw, narrative)
    }

    fun parseFactCheck(raw: String, narrative: String): Pair<String, String>? {
        val t = raw.trim()
        if (!t.uppercase().startsWith("BROKEN")) return null
        val fact = t.lineSequence().first().substringAfter(':', "").trim().trim('"', '.', ' ').take(160)
        val fixed = t.lines().drop(1).joinToString("\n").trim()
            .removePrefix("STORY:").trim()
        // a short or empty rewrite is not used: the original turn stays
        if (fact.isEmpty() || fixed.length < narrative.length * 0.5) return null
        return fact to fixed
    }

    /** Summary AI: folds the older turns into a short summary (Infinite Worlds does this every 6 turns from turn 8). */
    fun summarize(c: Context, req: JSONObject): JSONObject {
        // 1.112: with the home server, a longer summary plus a list of key facts (the story memory)
        val big = EaselHome.enabled(c)
        val sys = if (big) "Summarize this interactive story so far in under 280 words, in past tense. Keep names, places, " +
            "promises, enemies, items and open goals. Then list the key facts that must stay true from now on: who knows what, " +
            "what the player carries, injuries, relationships and how characters feel about the player, promises and debts, " +
            "what is locked, lost or destroyed. Update the KEY FACTS SO FAR (remove what is no longer true, keep what still is). " +
            "At most 15 facts, one short line each.\nAnswer in exactly this form:\nSUMMARY: <the summary>\nFACTS:\n- <fact>\n- <fact>"
            else "Summarize this interactive story so far in under 150 words, in past tense. Keep names, places, " +
            "promises, enemies, items and open goals. Output only the summary."
        val user = buildString {
            req.optString("summary").takeIf { it.isNotBlank() }?.let { append("SUMMARY SO FAR: ").append(it).append("\n\n") }
            if (big) req.optString("memory").takeIf { it.isNotBlank() }?.let { append("KEY FACTS SO FAR:\n").append(it).append("\n\n") }
            val t = req.optJSONArray("turns") ?: JSONArray()
            for (i in 0 until t.length()) {
                val o = t.getJSONObject(i)
                o.optString("action").takeIf { it.isNotBlank() }?.let { append("Player: ").append(it).append('\n') }
                append(o.optString("narrative").take(900)).append("\n\n")
            }
        }
        val tier = "big"   // 1.94: the phone writes stories only with the big story AI (the user: never the small ones)
        val s = EaselLlm.chat(c, sys, user.take(if (big) 14000 else 6000), maxTokens = if (big) 700 else 260, timeoutSec = limit(c, tier, 240), tier = tier)
            ?: throw IllegalStateException("The summary did not finish.")
        if (big && s.contains("FACTS:")) {
            val sum = s.substringBefore("FACTS:").replace(Regex("^\\s*SUMMARY:\\s*"), "").trim()
            val facts = s.substringAfter("FACTS:").lines().map { it.trim() }.filter { it.startsWith("-") || it.startsWith("•") }
                .map { "- " + it.trimStart('-', '•', ' ') }.take(15).joinToString("\n")
            return JSONObject().put("summary", sum.ifBlank { s.trim() }).put("memory", facts)
        }
        return JSONObject().put("summary", s.trim().removePrefix("SUMMARY:").trim())
    }

    /** World Toolkit: fills in a world from a title and a short idea. */
    /** The parts of a world: our field name, the word the AI writes in front of it, what it should be. One list for asking and for reading. */
    private val WORLD_PARTS = listOf(
        Triple("title", "TITLE", "<a short name for the world>"),
        Triple("premise", "SETTING", "<3 to 5 sentences: genre, place, era, what is going on, what makes it special>"),
        Triple("background", "BACKGROUND", "<2 sentences: what happened before the story starts>"),
        Triple("hero", "HERO", "<name of the player's character>"),
        Triple("look", "LOOKS", "<the hero's looks: age in years, gender, hair, clothes>"),
        Triple("objective", "GOAL", "<the hero's goal>"),
        Triple("firstAction", "START", "<one sentence: what the hero does in the first scene>"),
        Triple("skills", "SKILLS", "<3 skills with values 0-10, like Fighting=4; Charm=7; Magic=2>"),
        Triple("track", "TRACK", "<2 or 3 things to track with start values, like Health=10; Gold=5>"),
        Triple("characters", "CHARACTER", "<Name> = <age, gender, hair, clothes>; <who they are and what they want>   (3 lines like this)"),
        Triple("events", "EVENT", "<When something happens -> what follows>   (3 lines like this)"),
        Triple("victory", "WIN", "<one sentence: when the player has won>"),
        Triple("defeat", "LOSE", "<one sentence: when the player has lost>"),
        Triple("writing", "STYLE", "<one line about the writing style>"),
        Triple("style", "ART", "realistic or cinematic or anime or comic or digital or painted or storybook or watercolor or dark or cyberpunk or noir"))

    /** 2.37: [WORLD_PARTS] back out of the AI's answer. Forgives numbering, stars, dashes, and an answer that goes on over several lines. */
    fun readWorld(raw: String): JSONObject {
        val got = LinkedHashMap<String, StringBuilder>()
        val word = WORLD_PARTS.associate { it.second to it.first }
        val head = Regex("^[\\s*#>\\-\\d.)]*(" + word.keys.joinToString("|") + ")S?\\s*\\d*\\s*[*]*\\s*:\\s*[*]*\\s*(.*)$", RegexOption.IGNORE_CASE)
        var at: String? = null
        for (l0 in raw.substringAfterLast("</think>").lines()) {
            val m = head.find(l0)
            val text = (m?.groupValues?.get(2) ?: l0).trim().trim('*').trim()
            if (m != null) at = word.entries.first { it.key.trimEnd('S') == m.groupValues[1].uppercase().trimEnd('S') }.value
            val k = at ?: continue
            if (text.isEmpty() || text == "---") continue
            val many = k == "characters" || k == "events" || k == "skills" || k == "track"
            // a line under CHARACTER: that is not "Name = ..." belongs to the line before it
            val b = got.getOrPut(k) { StringBuilder() }
            val item = text.trimStart('-', '•', ' ')
            if (b.isNotEmpty()) b.append(if (many && (m != null || "=" in item || "->" in item)) "\n" else " ")
            b.append(item)
        }
        val o = JSONObject()
        for ((k, b) in got) {
            var v = b.toString().trim()
            when (k) {
                "skills" -> v = v.replace(";", "\n").replace(",", "\n").lines().map { it.trim() }.filter { "=" in it }.joinToString("\n")
                "track" -> v = v.replace(";", "\n").lines().map { it.trim() }.filter { "=" in it }.joinToString("\n")
                "characters" -> v = v.lines().map { l -> if ("=" !in l && Regex("^[^:]{2,40}: ").containsMatchIn(l)) l.replaceFirst(":", " =") else l }.filter { "=" in it }.joinToString("\n")
                "style" -> v = STYLES.keys.filter { it in v.lowercase() }.minByOrNull { v.lowercase().indexOf(it) } ?: ""
                "title", "hero" -> v = v.trim('"', '“', '”', '.').take(120)
            }
            if (v.isNotEmpty()) o.put(k, v)
        }
        return o
    }

    /**
     * A world from an idea. Optional: genre, mood, hero, look, people ("Name = about" lines) = kept as the user wrote them.
     * only = write just this part again, to fit the world in [now].
     */
    fun worldGen(c: Context, req: JSONObject): JSONObject {
        val only = req.optString("only"); val now = req.optJSONObject("now")
        val parts = WORLD_PARTS.filter { only.isEmpty() || it.first == only || (only == "hero" && it.first == "look") }
        require(parts.isNotEmpty()) { "Unknown part" }
        val sys = "You design worlds for an interactive story game. " +
            (if (only.isEmpty()) "Use everything the user gives you and keep their names and facts exactly. Invent the rest so it all fits together. " else "The world below exists already. Write only the part asked for: new, different from before, and fitting the rest. ") +
            "Be specific: real names, places and problems, no empty phrases. Write these lines, exactly in this form, and nothing else:\n" + parts.joinToString("\n") { "${it.second}: ${it.third}" }
        val user = StringBuilder()
        fun line(k: String, v: String) { if (v.isNotBlank()) user.append(k).append(": ").append(v.trim()).append('\n') }
        line("TITLE", req.optString("title")); line("IDEA", req.optString("idea").take(1500)); line("GENRE", req.optString("genre")); line("MOOD", req.optString("mood"))
        if (only.isEmpty()) {
            line("THE HERO IS CALLED", req.optString("hero")); line("THE HERO LOOKS LIKE", req.optString("look"))
            req.optString("people").takeIf { it.isNotBlank() }?.let { user.append("PEOPLE WHO MUST BE IN IT (add what is missing about them):\n").append(it.take(1500)).append('\n') }
        } else if (now != null) { user.append("\nTHE WORLD:\n"); for (p in WORLD_PARTS) line(p.second, now.optString(p.first).take(900)) }
        val tier = "big"   // 1.94: the phone writes stories only with the big story AI (the user: never the small ones)
        val raw = EaselLlm.chat(c, sys, user.toString(), maxTokens = if (only.isEmpty()) 900 else 260, timeoutSec = limit(c, tier, if (only.isEmpty()) 480 else 240), greedy = false,
            sampling = JSONObject().put("temperature", if (only.isEmpty()) 0.7 else 0.9).put("top_k", 30).put("penalty", 1.1), tier = tier)
            ?: throw IllegalStateException("The story AI did not answer.")
        val o = readWorld(raw)
        if (o.length() == 0) throw IllegalStateException("The story AI answered in a form Easel could not read.")
        return o
    }

    /** Visual tags for any text (used for cover art). */
    fun tags(c: Context, req: JSONObject): JSONObject =
        JSONObject().put("tags", pictureTags(c, req.optString("text")) ?: throw IllegalStateException("No tags"))

    /** The big story AI is several times slower: give it more time. */
    private fun limit(c: Context, tier: String, base: Long): Long =
        if (EaselHome.enabled(c)) base * 2 else if (EaselLlm.tierDir(c, tier) == EaselLlm.dir7(c)) base * 3 else base

    private fun pictureTags(c: Context, narrative: String): String? {
        if (narrative.isBlank()) return null
        val sys = "Turn the text into one line of comma-separated visual tags for a picture: the place, the " +
            "people in view, what they do, main objects, time of day, light. Write \"the hero\" for \"you\". " +
            "Under 30 words. Output only the tags."
        return EaselLlm.chat(c, sys, narrative.take(1500), maxTokens = 70, timeoutSec = 360, tier = "big")
            ?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }
            ?.removePrefix("PICTURE:")?.trim()?.trim('"')
    }

    private fun nameLook(body: String): Pair<String, String>? {
        val name = body.substringBefore('=').substringBefore(':').trim().trim('*', '"')
        val look = body.substringAfter('=', body.substringAfter(':', "")).trim().replace(Regex("^looks?\\s*[:=]\\s*", RegexOption.IGNORE_CASE), "")
        return if (name.isNotEmpty() && name.length < 30 && look.isNotEmpty()) name to look.take(160) else null
    }

    /** Splits the storyteller's answer into its parts. Every part is optional; the story is required. */
    private val ECHO = Regex("^(STORY|SETTING|BACKGROUND|THE PLAYER IS|PLAYER'S GOAL|PLAYER'S SKILLS|HERO'S GOAL|HERO'S SKILLS|WRITING STYLE|" +
        "STORYTELLER RULES|STORYTELLER DIRECTION|TRACKED|EVENTS|CHARACTERS MET|EARLIER IN THE STORY|LATEST TURNS|PLAYER ACTION|" +
        "GAME RULE|THE HERO WINS WHEN|THE HERO LOSES WHEN|THE PLAYER IS NOW AT|HERO IS NOW AT|THE PLAYER'S FIRST ACTION)\\b[^:]*:", RegexOption.IGNORE_CASE)

    fun parse(raw: String): JSONObject {
        val story = StringBuilder()
        val choices = ArrayList<String>()
        var picture = ""; var result = ""; var place = ""; var secret = ""; var focus = ""; var end = ""
        val cast = JSONObject(); val changed = JSONObject(); val track = JSONObject(); val events = JSONArray()
        var inChoices = false; var storyDone = false
        val num = Regex("^([0-9]+[.)]|[-•])\\s*")
        for (line0 in raw.lines().map { cleanLine(it) }) {
            val line = line0.trim().trim('*').trim()
            val key = line.substringBefore(':', "").trim().uppercase()
            val v = line.substringAfter(':', "").trim()
            when {
                key.startsWith("CHOICES") -> { inChoices = true; storyDone = true }
                key == "RESULT" -> result = Regex("SUCCESS|FAILURE|DENIED").find(v.uppercase())?.value ?: ""
                key == "PLACE" -> place = v.take(80)
                key == "SECRET" -> { secret = v.take(300); inChoices = false }
                key == "FOCUS" -> { focus = v.trim('"', '.').take(30); inChoices = false }
                key == "PICTURE" -> { picture = v.trim('"'); inChoices = false; storyDone = true }
                key == "CHANGED" && v.trim().uppercase().startsWith("PLAYER") -> { nameLook(v)?.let { changed.put("HERO", it.second) }; inChoices = false }
                key == "NEW" -> { nameLook(v)?.let { cast.put(it.first, it.second) }; inChoices = false }
                key == "CHANGED" -> { nameLook(v)?.let { changed.put(it.first, it.second) }; inChoices = false }
                key == "HERO" || key == "PLAYER" -> { if (v.isNotEmpty()) changed.put("HERO", v.take(160)); inChoices = false }
                ECHO.containsMatchIn(line) -> Unit   // the small model sometimes repeats our instructions
                key == "TRACK" -> {
                    v.split(';', ',').forEach { p ->
                        val k = p.substringBefore('=').trim(); val x = p.substringAfter('=', "").trim()
                        if (k.isNotEmpty() && x.isNotEmpty() && k.length < 30) track.put(k, x.take(80))
                    }
                    inChoices = false
                }
                key == "END" -> { end = Regex("WIN|LOSE").find(v.uppercase())?.value ?: ""; inChoices = false }
                key == "EVENT" -> { Regex("[0-9]+").findAll(v).forEach { events.put(it.value.toInt()) }; inChoices = false }
                inChoices && num.containsMatchIn(line) -> {
                    val ch = line.replace(num, "").trim()
                    if (ch.isNotEmpty() && choices.size < 4) choices.add(ch.take(90))
                }
                inChoices -> Unit
                !storyDone -> story.append(line0).append('\n')
            }
        }
        val narrative = story.toString().lines().filter { !EaselLlm.isEngineNoise(it) }.joinToString("\n")
            .trim().replace(Regex("\n{3,}"), "\n\n").removePrefix("STORY:").trim()
            .replace(Regex("^(The|In the|This) opening scene[^.]*?(begins|opens|starts)( as| with)?\\s*", RegexOption.IGNORE_CASE), "")
            // "your protagonist stumbles" -> "you stumble"
            .replace(Regex("\\b(your|the) (protagonist|hero) (\\w+?)(e?s)\\b", RegexOption.IGNORE_CASE)) { m ->
                val verb = m.groupValues[3]; val end = m.groupValues[4]
                "you " + if (end == "es" && verb.matches(Regex(".*(sh|ch|ss|x|o)"))) verb else verb + (if (end == "es") "e" else "")
            }
            .replace(Regex("\\b(your|the) (protagonist|hero)\\b", RegexOption.IGNORE_CASE), "you")
            .replaceFirstChar { it.uppercase() }
        return JSONObject().put("narrative", narrative).put("choices", JSONArray(choices))
            .put("picture", picture).put("result", result.ifEmpty { "SUCCESS" }).put("place", place)
            .put("secret", secret).put("focus", focus).put("new_cast", cast).put("changed", changed)
            .put("track", track).put("events", events).put("end", end)
    }

    // ------------------------------------------------------------------ the picture

    /**
     * Builds the final picture prompt: style + (focus character's looks first) + scene tags with
     * character names swapped for their looks + the world's extra style words.
     */
    /** "Loading X 40 s · Painting 250 s · Face 180 s": stages with the same name (step counts removed) are added up. */
    fun stageTimes(log: List<Pair<String, Long>>, end: Long): String {
        val sum = LinkedHashMap<String, Long>()
        for (i in log.indices) {
            val key = log[i].first.replace(Regex("\\s*\\d+\\s*/\\s*\\d+"), "").replace(Regex("\\s*\\d+%"), "").trim().take(40)
            val dt = (if (i + 1 < log.size) log[i + 1].second else end) - log[i].second
            sum[key] = (sum[key] ?: 0L) + dt
        }
        return sum.filter { it.value >= 1000 }.entries.joinToString(" · ") { "${it.key} ${it.value / 1000} s" }
    }

    /**
     * Who is painted in a story picture, in the order they go into the picture words (name to looks; the player's own
     * character has the name "hero"), and the picture tags with the names taken out.
     */
    fun pickPeople(w: JSONObject, tags0: String, focus0: String = ""): Pair<LinkedHashMap<String, String>, String> {
        var tags = tags0.replace(Regex("\\s+"), " ").trim().trimEnd('.')
        val maxP = w.optInt("max_people", EaselPeople.MAX).coerceIn(1, EaselPeople.MAX)   // 2.33: up to 4 (was 2)
        val looks = LinkedHashMap<String, String>()
        val heroLook = w.optString("hero_look")
        val heroName = w.optString("hero").takeIf { it.length > 2 && it.lowercase() !in setOf("you", "the player") }
        val cast = w.optJSONObject("cast") ?: JSONObject()
        val focus = focus0.trim()
        // 1.85: the picture is what the player sees. Before, the word "you" in the picture tags put the player's own
        // character first in every picture. Now the other characters come first, and the player's character is shown
        // only when nobody else is in view ("auto"), always when named ("always"), or never ("never"). Setting: hero_pics.
        val heroMode = w.optString("hero_pics", "auto")
        val focusIsHero = focus.equals("hero", true) || focus.equals(heroName ?: "\u0000", true)
        // the picture's main subject goes first, so SD gives it the most weight
        if (focus.isNotEmpty() && !focus.equals("scene", true) && !focusIsHero)
            cast.keys().asSequence().firstOrNull { it.equals(focus, true) }?.let { looks[it] = cast.optString(it) }
        for (name in cast.keys()) {
            val rx = Regex("\\b${Regex.escape(name)}\\b", RegexOption.IGNORE_CASE)
            if (rx.containsMatchIn(tags)) {
                tags = tags.replace(rx, "a person")
                if (looks.size < maxP) looks.putIfAbsent(name, cast.optString(name))
            }
        }
        val heroRx = Regex("\\b(the hero|you|your" + (heroName?.let { "|" + Regex.escape(it) } ?: "") + ")\\b", RegexOption.IGNORE_CASE)
        val heroNamed = focusIsHero || heroRx.containsMatchIn(tags)
        val showHero = heroLook.isNotBlank() && heroNamed && looks.size < maxP && when (heroMode) { "always" -> true; "never" -> false; else -> looks.isEmpty() }
        if (showHero) {
            tags = tags.replace(heroRx, "a person")
            // "always": the player's character keeps the first place, as before
            if (heroMode == "always" && looks.isNotEmpty()) { val rest = LinkedHashMap(looks); looks.clear(); looks["hero"] = heroLook; looks.putAll(rest) }
            else looks["hero"] = heroLook
        } else if (heroNamed) {
            // the player is not painted: take the words for them out, so no extra person appears
            tags = tags.replace(Regex("\\b(the hero|you|your" + (heroName?.let { "|" + Regex.escape(it) } ?: "") + ")\\b('s)?\\s*", RegexOption.IGNORE_CASE), "")
                .replace(Regex("\\s+,"), ",").replace(Regex(",\\s*,"), ",").trim().trim(',').trim()
        }
        return looks to tags
    }

    /** The names in the order the picture tags mention them (the player's character, "hero", by the words for the player). */
    fun personOrder(w: JSONObject, tags: String, names: List<String>): List<String> {
        val heroName = w.optString("hero").takeIf { it.length > 2 && it.lowercase() !in setOf("you", "the player") }
        val heroRx = Regex("\\b(the hero|you|your" + (heroName?.let { "|" + Regex.escape(it) } ?: "") + ")\\b", RegexOption.IGNORE_CASE)
        fun at(n: String): Int = (if (n == "hero") heroRx.find(tags)?.range?.first else Regex("\\b${Regex.escape(n)}\\b", RegexOption.IGNORE_CASE).find(tags)?.range?.first) ?: Int.MAX_VALUE
        return names.withIndex().sortedWith(compareBy({ at(it.value) }, { it.index })).map { it.value }
    }

    fun buildPrompt(w: JSONObject, tags0: String, focus0: String = ""): String {
        val key = w.optString("style")
        val custom = w.optJSONObject("style_overrides")?.optJSONObject(key)
        val style = custom?.optString("words")?.takeIf { custom.has("words") } ?: STYLES[key] ?: STYLES.getValue("painted")   // "custom" is empty: extra words carry it
        val focus = focus0.trim()
        val (looks, tags) = pickPeople(w, tags0, focus0)
        val solo = looks.size == 1 && focus.isNotEmpty() && !focus.equals("scene", true)
        // 1.74: the text reader of the picture model takes about 75 word pieces and drops the rest. With two people the
        // scene came last and was dropped (no lamp, no smoke). So: fewer words per person, and with two people the scene goes first.
        val scene = tags.split(' ').take(if (looks.isEmpty()) 36 else if (looks.size >= 3) 14 else if (looks.size == 2) 18 else 22).joinToString(" ").trimEnd(',', ';')
        val perLook = when (looks.size) { 0, 1 -> 16; 2 -> 9; 3 -> 7; else -> 5 }   // each person gets a full pass of their own later
        val people = looks.values.joinToString(", ") { it.replace(Regex("^\\s*looks?\\s*[:=]\\s*", RegexOption.IGNORE_CASE), "").split(' ').take(perLook).joinToString(" ").trimEnd(',', '.') }
        val extra = w.optString("extra_style").trim()
        val fr = w.optJSONObject("framing")
        val framing = when {
            solo -> fr?.optString("solo", null) ?: FRAME_SOLO
            looks.size >= 2 -> listOf("two", "three", "four")[looks.size - 2] + " people together, " + (fr?.optString("group", null) ?: FRAME_GROUP)   // 2.32: say how many, else one is often left out
            looks.isNotEmpty() -> fr?.optString("group", null) ?: FRAME_GROUP
            else -> fr?.optString("scene", null) ?: FRAME_SCENE
        }
        return (if (looks.size >= 2) listOf(style, framing, scene, people, extra, w.optString("quality", QUALITY)) else listOf(style, framing, people, scene, extra, w.optString("quality", QUALITY)))
            .filter { it.isNotBlank() }.joinToString(", ")
    }

    /** 2.32: true when the model is not a fast one but would be painted like one (few steps, CFG about 1) and no speed LoRA is in the set. */
    fun needsSpeedLora(model: String, steps: Int, cfg: Float, speedLoraIn: Boolean) = !speedLoraIn && !EaselCards.isSpeed(model) && steps <= 12 && cfg <= 1.5f

    // ---- child safety, only for sexual pictures: children in normal scenes are fine
    private val EXPLICIT = Regex("\\b(nude|nudity|naked|nsfw|sex|sexy|sexual|topless|bottomless|nipples?|breasts?|boobs?|genitals?|penis|vagina|pussy|" +
        "erotic|porn\\w*|lewd|orgasm|cum|bdsm|bondage|undress\\w*|lingerie|panties|fetish|seductive|aroused)\\b", RegexOption.IGNORE_CASE)
    private val MINOR = Regex("\\b(child|children|kids?|toddlers?|bab(y|ies)|infants?|pre-?teens?|teens?|teenage(r|rs)?|tweens?|schoolgirls?|schoolboys?|" +
        "loli\\w*|shota\\w*|underage|minors?|little (girls?|boys?)|young girls?|young boys?|elementary|middle school|high school student|" +
        "(1[0-7]|[1-9])[- ]year[- ]old)\\b", RegexOption.IGNORE_CASE)

    /**
     * Returns the prompt to paint and whether child-safety words go in the negative. A sexual prompt that also names a
     * child is refused. Non-sexual prompts are left alone.
     */
    fun safety(prompt: String, set: JSONObject? = null): Pair<String, Boolean> {
        val sexual = EXPLICIT.containsMatchIn(prompt)
        // Fixed: a sexual picture that names a child or teen is never painted.
        if (sexual && MINOR.containsMatchIn(prompt)) throw IllegalStateException("Not painted: this picture mixes sexual content with a child or teen.")
        // Everything below is the user's choice (Stories Settings > Safety words).
        val mode = set?.optString("safety_mode", "explicit") ?: "explicit"   // explicit | always | off
        val custom = set?.optString("safety_triggers", "")?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
        val triggered = sexual || custom.any { Regex("\\b" + Regex.escape(it) + "\\b", RegexOption.IGNORE_CASE).containsMatchIn(prompt) }
        val guard = when (mode) { "off" -> false; "always" -> true; else -> triggered }
        val swap = set?.optBoolean("safety_swap", true) ?: true
        return (if (guard && swap) adultWords(prompt) else prompt) to guard
    }

    /**
     * Some SDXL models (IntoRealism, Pony) paint nudity unasked, and at CFG 1 the negative prompt does nothing,
     * so non-sexual pictures get "fully clothed" in the positive prompt. Fixed when the picture names a child or
     * teen; for adults it is the "keep_clothed" setting (Stories Settings, default off since 1.55).
     */
    fun clothed(prompt: String, set: JSONObject? = null): String {
        if (EXPLICIT.containsMatchIn(prompt)) return prompt
        val minor = MINOR.containsMatchIn(prompt)
        if (!minor && set?.optBoolean("keep_clothed", false) != true) return prompt
        val i = prompt.indexOf(", ")
        return if (i < 0) "$prompt, fully clothed" else prompt.substring(0, i) + ", fully clothed" + prompt.substring(i)
    }

    private fun adultWords(t: String) = t
        .replace(Regex("\\b(little |young |teenage |teen )?girls\\b", RegexOption.IGNORE_CASE), "young women")
        .replace(Regex("\\b(little |young |teenage |teen )?girl\\b", RegexOption.IGNORE_CASE), "young woman")
        .replace(Regex("\\b(little |young |teenage |teen )?boys\\b", RegexOption.IGNORE_CASE), "young men")
        .replace(Regex("\\b(little |young |teenage |teen )?boy\\b", RegexOption.IGNORE_CASE), "young man")

    /** LoRAs that crop to close-ups or are made for other jobs (UI, maps, textures, icons): not for story scenes. */
    const val FRAME_SOLO = "full body shot of one person in the scene, wide shot"
    const val FRAME_GROUP = "full body, wide shot"
    const val FRAME_SCENE = "wide shot"
    const val SKIP_LORA_WORDS = "lcm, face, skin, eye, portrait, cry, emotion, interface, ui, gui, icon, map, texgen, texture, isometric, topdown, items_offset"
    /** Skip a LoRA when its name holds one of the words: short words (3 letters or less) must be a whole part of the name. */
    fun skipByWords(name: String, words: String): Boolean {
        val n = name.lowercase()
        val parts = n.split(Regex("[^a-z]+")).filter { it.isNotEmpty() }
        return words.split(',', '\n').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
            .any { w -> if (w.length <= 3) w in parts else n.contains(w) }
    }

    fun cancel() {
        cancelled = true
        current?.cancel()
    }

    /**
     * Paints one scene. [req]: world {style, shape, seed, model, hero_look, cast, fast}, tags, turn, file
     * (output name), redo (bool: new seed). Returns {file, model, seed, prompt, seconds, why}.
     */
    suspend fun paint(c: Context, req: JSONObject, progress: (String) -> Unit): JSONObject {
        // 1.74: how long each stage took, shown under the picture, so a slow picture can be explained
        val stageLog = ArrayList<Pair<String, Long>>()
        val progress0 = progress
        @Suppress("NAME_SHADOWING") val progress: (String) -> Unit = { m -> if (!m.startsWith("PREVIEW:")) synchronized(stageLog) { stageLog.add(m to System.currentTimeMillis()) }; progress0(m) }
        cancelled = false
        val w = req.getJSONObject("world")
        val tags = req.optString("tags").ifBlank { throw IllegalArgumentException("no scene to paint") }
        // the player's picture defaults from Stories settings (all optional)
        val set = req.optJSONObject("settings") ?: JSONObject()
        if (set.has("quality")) w.put("quality", set.optString("quality"))
        set.optJSONObject("styles")?.let { w.put("style_overrides", it) }
        set.optJSONObject("framing")?.let { w.put("framing", it) }
        w.put("max_people", set.optInt("max_people", EaselPeople.MAX))
        if (!w.has("hero_pics")) w.put("hero_pics", set.optString("hero_pics", "auto"))
        val prompt0 = buildPrompt(w, tags, req.optString("focus"))
        progress("Starting the picture engine")
        RemoteHostService.start(c)
        waitControl()

        val status = getJson("$control${RemoteProtocol.PATH_STATUS}")
        val serving = status.optString("serving_model_id").takeIf { it.isNotEmpty() && !status.isNull("serving_model_id") } ?: ""
        val all = getJson("$control${RemoteProtocol.PATH_MODELS}").optJSONArray("models") ?: JSONArray()
        val models = (0 until all.length()).map { all.getJSONObject(it) }
            .map { it.optString("id") to it.optString("name", it.optString("id")) }
            .filter { it.first.isNotEmpty() && !EaselModels.isInpaint(c, it.first) }
        if (models.isEmpty()) throw IllegalStateException("No picture models are installed in Easel.")
        // One model per story keeps the look steady and saves reload time.
        // 2.17: an Easel style chosen for this story (saved in Easel: prefix, suffix, negative, LoRAs, model, settings)
        val eStyle = w.optString("easel_style").takeIf { it.isNotBlank() }?.let { io.github.xororz.localdream.data.EaselStyles.get(c, it) }
        val styleModel = eStyle?.optString("model")?.takeIf { id -> id.isNotBlank() && models.any { it.first == id } }
        val fixed = (styleModel ?: w.optString("image_model").takeIf { it.isNotBlank() } ?: w.optString("model"))
            .takeIf { id -> models.any { it.first == id } }
        // Auto engine (Stories Settings): sdxl = SDXL models first (better, about 4 min a picture on CPU),
        // sd15 = SD 1.5 only (fast, LoRAs, face fix), any = let the model cards decide.
        val autoEngine = set.optString("auto_engine", "sdxl")
        val xl = models.filter { EaselModels.isSdxl(c, it.first) }
        // 1.60: Stories paints with SDXL models only (an old SD 1.5 model is used only when no SDXL model is installed)
        val pool = when {
            fixed != null && (xl.isEmpty() || xl.any { it.first == fixed }) -> models.filter { it.first == fixed }
            else -> xl.ifEmpty { models }
        }
        val poolIsXl = xl.isNotEmpty()
        val skip = set.optString("skip_loras").split(',', '\n').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val loraPool = if (set.optBoolean("loras_auto", true))
            LoraLibrary.names(c).filter { n -> !n.lowercase().contains("lcm") && !skipByWords(n, set.optString("skip_lora_words", SKIP_LORA_WORDS)) && n.lowercase() !in skip }
                // only LoRAs that fit the model kind are offered to the planner, so none of the picked ones is wasted
                .filter { n -> !poolIsXl || LoraLibrary.resolve(c, n)?.let { LoraLibrary.isSdxl(c, it) } == true }
            else emptyList()
        // 2.30: the story's look decides which LoRAs may be used at all
        val styleKeyL = w.optString("style")
        val ovL = set.optJSONObject("styles")?.optJSONObject(styleKeyL) ?: w.optJSONObject("style_overrides")?.optJSONObject(styleKeyL)
        val storyLookNow = storyLook(styleKeyL, ovL?.optString("words")?.takeIf { ovL.has("words") } ?: STYLES[styleKeyL] ?: "")
        fun lookOf(n: String): Look {
            val f = LoraLibrary.resolve(c, n)
            val card = EaselCards.lora(c, n)
            val meta = f?.let { runCatching { EaselTools.loraCard(it) }.getOrNull() }
            val tags = meta?.optJSONArray("top_tags")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
            return loraLook(n, card.cats, tags)
        }
        val loraPoolFit = loraPool.filter { lookFits(storyLookNow, lookOf(it)) }
        val plan = EaselCards.plan(c, prompt0, pool, serving, loraPoolFit, 20, 7f, "dpm_karras")
            ?: throw IllegalStateException("Easel could not plan the picture.")
        val approved = req.optJSONArray("approved")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() } ?: emptySet()
        val maxLoras = set.optInt("max_loras", 2).coerceIn(0, 4)
        val kept = plan.loras.take(maxLoras)
        var prompt = prompt0
        // trigger words only when every planned LoRA is used (they are not tied to one LoRA)
        if (kept.size == plan.loras.size && plan.triggers.isNotEmpty()) prompt += ", " + plan.triggers.take(3).joinToString(", ")
        val loras = JSONArray()
        // 2.16: same LoRAs all story: the set of the first picture (for this model) is used on every later turn,
        // so the engine reuses its merged copy instead of merging a new set each turn
        val lock = if (set.optBoolean("lock_loras", true)) w.optJSONObject("lock_loras")?.takeIf { it.optString("model") == plan.modelId } else null
        if (lock != null) {
            val la = lock.optJSONArray("loras") ?: JSONArray()
            for (i in 0 until la.length()) la.optJSONObject(i)?.let { o -> if (LoraLibrary.resolve(c, o.optString("name")) != null) loras.put(JSONObject().put("name", o.optString("name")).put("weight", o.optDouble("weight", 0.8))) }
            // the kept LoRAs' own trigger words, not the planner's (it planned for other LoRAs)
            prompt = prompt0 + (0 until loras.length()).mapNotNull { EaselCards.lora(c, loras.getJSONObject(it).optString("name")).triggers.split(',').firstOrNull()?.trim()?.trim('[', ']', '"')?.takeIf { t -> t.isNotBlank() } }
                .joinToString("") { ", $it" }
        } else kept.forEach { (n, wt) -> loras.put(JSONObject().put("name", n).put("weight", wt.toDouble())) }
        // a kept set from an earlier turn may not fit the story's look any more (the style was changed): drop those
        run {
            val keepOk = (0 until loras.length()).map { loras.getJSONObject(it) }.filter { lookFits(storyLookNow, lookOf(it.optString("name"))) }
            if (keepOk.size != loras.length()) { while (loras.length() > 0) loras.remove(0); keepOk.forEach { loras.put(it) } }
        }
        // the story's Easel style: its own LoRAs win over Auto and over the kept set
        eStyle?.optJSONArray("loras")?.takeIf { it.length() > 0 }?.let { sl ->
            while (loras.length() > 0) loras.remove(0)
            for (i in 0 until sl.length()) sl.optJSONObject(i)?.let { o -> if (LoraLibrary.resolve(c, o.optString("name")) != null) loras.put(JSONObject().put("name", o.optString("name")).put("weight", o.optDouble("weight", 0.8))) }
            prompt = prompt0
        }
        var steps = plan.steps; var cfg = plan.cfg; var sch = plan.scheduler
        if (!set.optBoolean("use_card", true)) {
            steps = set.optInt("steps", 20).coerceIn(4, 60)
            cfg = set.optDouble("cfg", 7.0).toFloat().coerceIn(1f, 15f)
            sch = set.optString("scheduler", "dpm_karras").ifBlank { "dpm_karras" }
        }
        if (eStyle != null && eStyle.optInt("steps", 0) > 0) {
            steps = eStyle.optInt("steps"); cfg = eStyle.optDouble("cfg", cfg.toDouble()).toFloat()
            sch = eStyle.optString("scheduler").ifBlank { sch }
        }
        val isSdxl = EaselModels.isSdxl(c, plan.modelId)
        if (isSdxl) {
            // SDXL: keep only SDXL LoRAs (the engine merges them; SD 1.5 ones do not fit).
            // The model's card wins when it has fast settings (each SDXL model needs its own); else Stories Settings.
            run {
                val keep = (0 until loras.length()).map { loras.getJSONObject(it) }
                    .filter { o -> LoraLibrary.resolve(c, o.optString("name"))?.let { LoraLibrary.isSdxl(c, it) } == true }
                while (loras.length() > 0) loras.remove(0)
                keep.forEach { loras.put(it) }
            }
            if (!(set.optBoolean("use_card", true) && plan.steps in 1..12)) {
                steps = set.optInt("sdxl_steps", 6).coerceIn(1, 40)
                cfg = set.optDouble("sdxl_cfg", 1.0).toFloat().coerceIn(1f, 12f)
                sch = set.optString("sdxl_scheduler", "lcm").ifBlank { "lcm" }
            }
            // 2.32: a normal (not fast) SDXL model at a few steps and CFG 1 gives a half-painted picture: grey, soft, melted faces.
            // Its speed LoRA (DMD2) makes few steps work. Setting: speed_lora (on by default). Without the LoRA on the phone the
            // model gets its card's own CFG and at least 14 steps: slower, but painted to the end.
            val listed = (0 until loras.length()).any { EaselCards.isSpeed(loras.getJSONObject(it).optString("name")) }
            if (needsSpeedLora(plan.modelId, steps, cfg, listed)) {
                val speed = LoraLibrary.names(c).firstOrNull { it.lowercase().contains("dmd") && LoraLibrary.resolve(c, it)?.let { f -> LoraLibrary.isSdxl(c, f) } == true }
                if (speed != null && set.optBoolean("speed_lora", true)) {
                    loras.put(JSONObject().put("name", speed).put("weight", 1.0))
                    steps = maxOf(steps, 8); cfg = 1f; sch = "lcm"
                } else { steps = maxOf(steps, 14); cfg = if (plan.cfg > 1.5f) plan.cfg else 5f; sch = "dpm_karras" }
            }
        }
        // keep_shape (a character picture being edited): the picture keeps its own shape, not the world's
        val keepShape = if (!req.optBoolean("keep_shape")) null else req.optString("init_file").takeIf { it.isNotBlank() }?.let { f ->
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(File(picsDir(c), File(f).name).absolutePath, o)
            if (o.outWidth <= 0 || o.outHeight <= 0) null else (o.outWidth.toFloat() / o.outHeight).let { ar -> if (ar > 1.2f) "wide" else if (ar < 0.84f) "tall" else "square" }
        }
        val (width, height) = when (keepShape ?: w.optString("shape")) {
            "square" -> if (isSdxl) 1024 to 1024 else 512 to 512
            "tall" -> if (isSdxl) 768 to 1024 else 512 to 768
            else -> if (isSdxl) 1024 to 768 else 768 to 512
        }
        val fast = !isSdxl && w.optBoolean("fast", true) && LoraLibrary.resolve(c, "lcm_lora") != null
        if (fast) {
            loras.put(JSONObject().put("name", "lcm_lora").put("weight", 1.0))
            steps = set.optInt("fast_steps", 8).coerceIn(4, 16); cfg = set.optDouble("fast_cfg", 1.5).toFloat().coerceIn(1f, 3f); sch = "lcm"
        }
        val baseSeed = w.optLong("seed", 1234L)
        val seed = if (req.optBoolean("redo")) (Math.random() * 2e9).toLong() else baseSeed + req.optInt("turn") * 7919L

        val baseNeg = set.optString("negative").takeIf { set.has("negative") } ?: NEGATIVE
        val styleOv = set.optJSONObject("styles")?.optJSONObject(w.optString("style"))
        val styleNeg = styleOv?.optString("neg")?.takeIf { styleOv.has("neg") } ?: STYLE_NEG[w.optString("style")] ?: ""
        if (eStyle != null) prompt = io.github.xororz.localdream.data.EaselStyles.wrap(prompt, eStyle)
        val (safePrompt, guard) = safety(prompt, set)
        prompt = clothed(safePrompt, set)
        val negative = listOf(if (guard) (set.optString("safety_negative").takeIf { set.has("safety_negative") } ?: SAFETY_NEG) else "", styleNeg, baseNeg.take(600), w.optString("negative").take(300), eStyle?.optString("negative").orEmpty().take(300))
            .filter { it.isNotBlank() }.joinToString(", ")
        val started = System.currentTimeMillis()
        var peopleBoxes: List<List<Float>> = emptyList()
        val faceRefsNew = JSONObject()   // 1.112: faces saved from this picture as the reference for later pictures (name -> file)
        val placed = LinkedHashMap<String, android.graphics.RectF>()   // 1.112: person box of each named character
        var editNote = ""
        var loraNote = ""   // 2.30: said by the engine when the merged LoRA copy was rebuilt or the LoRAs were left out
        val img: Bitmap = EaselEngine.use(EaselEngine.STORIES) {
            progress("Loading ${plan.modelName}")
            EaselImport.heavy.withLock { ensureModel(plan.modelId, if (isSdxl) 1024 else width, if (isSdxl) 1024 else height) }
            if (cancelled) throw IllegalStateException("cancelled")
            val loraReq = if (loras.length() > 0) LoraLibrary.requestJsonFor(c, loras) else null
            fun request(p: String, s: Long) = JSONObject()
                .put("prompt", p).put("negative_prompt", negative)
                .put("steps", steps).put("cfg", cfg.toDouble()).put("scheduler", sch)
                .put("width", width).put("height", height).put("use_opencl", true)
                .put("denoise_strength", 0.55).put("output_format", "png").put("preview_format", "jpeg")
                .put("show_diffusion_process", set.optBoolean("live_preview", true)).put("show_diffusion_stride", 1).put("seed", s)   // 2.1: live preview
                .apply { loraReq?.let { put("loras", it) } }
                // 2.32: fast models run at CFG 1, where the negative prompt ("photo, realistic") does nothing, so a drawn story drifted
                // to a photo. The look is decided in the first steps: guide only those. Setting: style_guide_steps (0 = off).
                .apply { if (isSdxl && cfg <= 1.01f && styleNeg.isNotBlank() && storyLookNow != Look.ANY) {
                    val g = set.optInt("style_guide_steps", 2).coerceIn(0, 6)
                    if (g > 0) put("guide_steps", g).put("guide_cfg", set.optDouble("style_guide", 2.0).coerceIn(1.0, 5.0)) } }
                .apply { if (set.optBoolean("fast_decode", true)) put("fast_decode", true) }
                .apply { if (set.optBoolean("fast_encode", true)) put("fast_encode", true) }   // 2.2
            // Same safety nets as Easel's Create screen: if the engine was restarting, wait for it and try once
            // more; if the GPU fails, try again on the CPU and stay on the CPU for the rest of this picture.
            var gpu = true
            suspend fun gen(g: JSONObject, label: String): JSONObject {
                g.put("use_opencl", gpu)
                try { return generate(g, label, progress) } catch (e: IllegalStateException) {
                    if (cancelled) throw e
                    val msg = e.message ?: ""
                    if (Regex("Lost the picture engine|connect|refused|reset|timeout|timed out|broken pipe|unexpected end", RegexOption.IGNORE_CASE).containsMatchIn(msg)) {
                        progress("The engine restarted. Waiting, then trying again")
                        delay(2500)
                        EaselImport.heavy.withLock { ensureModel(plan.modelId, if (isSdxl) 1024 else width, if (isSdxl) 1024 else height) }
                        return generate(g, label, progress)
                    }
                    if (!gpu) throw e
                    gpu = false
                    progress("The GPU failed. Trying again on the CPU")
                    return generate(g.put("use_opencl", false), label, progress)
                }
            }
            /**
             * 2.32: repaints one face. The box is square and holds the whole head, and the pass is painted at the engine's own
             * square size whatever the picture shape is. The result is used only when the face is still the same face in the
             * same place; null = keep what was there.
             */
            suspend fun repaintFace(src: Bitmap, box: android.graphics.Rect, f: EaselTools.Face, strength: Double, ft: String, fn: String): Bitmap? {
                val side = if (isSdxl) 1024 else 512
                val cut = EaselTools.crop(src, box)
                val up = if (box.width() >= side * 0.6f) null else withContext(Dispatchers.IO) { runCatching { EaselTools.upscale(c, backend, cut) }.getOrNull() }
                val crop = Bitmap.createScaledBitmap(up ?: cut, side, side, true)
                // a face needs the full-quality reader and writer: the quick ones smear eyes and teeth
                val res = EaselTools.decodeB64(gen(request(ft, seed + 31).put("negative_prompt", fn).put("width", side).put("height", side)
                    .put("image", EaselTools.pngB64(crop)).put("mask", EaselTools.pngB64(EaselTools.ovalMask(side, side, EaselTools.FACE_SOLID, EaselTools.FACE_EDGE)))
                    .put("soft_inpaint", true).put("denoise_strength", strength).put("guide_steps", 0)
                    .put("fast_encode", false).put("fast_decode", false), "Face").getString("image"))
                val held = withContext(Dispatchers.IO) {
                    EaselTools.faceHeld(EaselTools.faceSpots(c, backend, crop).firstOrNull(), EaselTools.faceSpots(c, backend, res).firstOrNull()) }
                if (!held) return null
                val n = EaselTools.facesKept
                return EaselTools.pasteFace(src, res, box).takeIf { EaselTools.facesKept == n }
            }
            // Image to image: start from an earlier picture (same place, a redo with a strength, or the user's own picture)
            var preEdited: Bitmap? = null
            val detailOnly = req.optBoolean("detail")
            val first = request(prompt, seed)
            req.optString("init_file").takeIf { it.isNotBlank() && !detailOnly }?.let { f ->
                android.graphics.BitmapFactory.decodeFile(File(picsDir(c), File(f).name).absolutePath)?.let { src ->
                    // centre-crop to the picture shape, then scale
                    val r = EaselTools.cropRectToAspect(src.width, src.height, width / height.toFloat())
                    val fitted = Bitmap.createScaledBitmap(EaselTools.crop(src, r), width, height, true)
                    first.put("image", EaselTools.pngB64(fitted)).put("denoise_strength", req.optDouble("init_strength", 0.6).coerceIn(0.1, 0.95))
                    progress("Starting from the earlier picture")
                    // Edit with words (1.59): read the instruction, find the thing, then erase it or repaint only that area
                    var editText = req.optString("edit").trim()
                    // 1.62: the story edits its own pictures. Same place as the last picture + a home server:
                    // ask the story AI what changed, and repaint only that. No answer = the old way (a soft repaint).
                    if (editText.isEmpty() && req.optBoolean("scene_edit") && EaselHome.enabled(c)) {
                        progress("Working out what changed in the scene")
                        withContext(Dispatchers.IO) { EaselEdit.sceneInstruction(c, req.optString("prev_tags"), req.optString("tags")) }?.let { editText = it }
                    }
                    if (editText.isNotEmpty()) {
                        progress("Reading the instruction")
                        val ep0 = withContext(Dispatchers.IO) { EaselEdit.plan(c, editText) }
                        editNote = "Edit: ${ep0.op}" + (if (ep0.target.isNotBlank()) " · ${ep0.target}" else "") + (if (ep0.paint.isNotBlank()) " → ${ep0.paint}" else "")
                        val found = if (ep0.op == "style") null else withContext(Dispatchers.IO) { EaselEdit.find(c, backend, fitted, editText, ep0, progress) }
                        // 2.7: a thing on a person (a cast, glasses, a logo on a shirt) is repainted as what is under it, not erased
                        val under = if (found != null && ep0.op == "remove") withContext(Dispatchers.IO) {
                            progress("Checking what is under it")
                            runCatching { EaselEdit.underFill(c, backend, fitted, found.mask, ep0.under.ifBlank { null }) }.getOrNull()
                        } else null
                        val ep = if (under != null) ep0.copy(op = "edit", paint = under) else ep0
                        if (under != null) editNote += " (on a person: painting what is under it: $under)"
                        found?.box?.let { fb -> editNote += " @[${fb.x1.toInt()},${fb.y1.toInt()},${fb.x2.toInt()},${fb.y2.toInt()}] of ${width}x$height" }
                        editNote += if (ep.byModel) " (read by the ${io.github.xororz.localdream.data.EaselLlm.lastBy})" else " (read by the rule reader: no language model answered)"
                        when {
                            found != null && ep.op == "remove" -> {
                                progress("Removing ${ep.target.ifBlank { "it" }}")
                                val erased = withContext(Dispatchers.IO) { eraseRegion(c, fitted, found.mask, found.box) }
                                preEdited = erased
                                editNote += " (found by the ${found.by})"
                                // 1.70: the eraser left a soft blur where the thing was. A gentle close-up repaint of that spot
                                // puts the picture's own texture back. Switch: "clean_remove" (default on).
                                if (isSdxl && req.optBoolean("clean_remove", set.optBoolean("clean_remove", true))) runCatching {
                                    val b = found.box
                                    val side = (maxOf(b.x2 - b.x1, b.y2 - b.y1) * 1.7f).toInt().coerceIn(96, minOf(width, height))
                                    val x0 = (b.cx - side / 2f).toInt().coerceIn(0, width - side); val y0 = (b.cy - side / 2f).toInt().coerceIn(0, height - side)
                                    val r = android.graphics.Rect(x0, y0, x0 + side, y0 + side)
                                    val crop = Bitmap.createScaledBitmap(EaselTools.crop(erased, r), 1024, 1024, true)
                                    val m = EaselTools.softMask(Bitmap.createScaledBitmap(EaselTools.crop(found.mask, r), 1024, 1024, true))
                                    val key = w.optString("style")
                                    val ov = set.optJSONObject("styles")?.optJSONObject(key) ?: w.optJSONObject("style_overrides")?.optJSONObject(key)
                                    val styleWords = ov?.optString("words")?.takeIf { ov.has("words") } ?: STYLES[key] ?: ""
                                    val (zp, _) = safety(listOf("empty background, scenery behind, nothing there", styleWords).filter { it.isNotBlank() }.joinToString(", "), set)
                                    progress("Cleaning the spot")
                                    val patch = EaselTools.decodeB64(gen(request(zp, seed).put("width", 1024).put("height", 1024)
                                        .put("image", EaselTools.pngB64(crop)).put("mask", EaselTools.pngB64(m)).put("soft_inpaint", true)
                                        .put("denoise_strength", req.optDouble("clean_strength", 0.5).coerceIn(0.2, 0.8)), "Clean").getString("image"))
                                    preEdited = EaselTools.pasteClean(erased, patch, r, EaselTools.featherMask(EaselTools.crop(found.mask, r), maxOf(2, side / 16)))
                                    editNote += " (spot cleaned with a gentle repaint)"
                                }
                            }
                            found != null -> {
                                val strength = req.optDouble("edit_strength", if (found.outfit) 0.95 else if (ep.op == "add") 0.9 else 0.8).coerceIn(0.3, 1.0)
                                val b = found.box
                                // a color change starts from the area already tinted to the new color (see EaselEdit.prepColor).
                                // A whole new outfit starts from the picture as it is: the old folds must not shape the new clothes.
                                val tinted = if (ep.op == "edit" && !found.outfit) EaselEdit.prepColor(fitted, found.mask, ep.paint) else fitted
                                if (tinted !== fitted) editNote += if (EaselEdit.prepKind(ep.paint) == "tint") " (area tinted first)" else " (old color removed first)"
                                val side0 = maxOf(b.x2 - b.x1, b.y2 - b.y1)
                                if (side0 < minOf(width, height) * 0.6f && !found.outfit) {
                                    // 1.61: a small thing is repainted zoomed in (a square around it, painted at full size, pasted back),
                                    // the same way Easel's Edit screen does it. The result is much sharper than a repaint at picture scale.
                                    val side = (side0 * 1.6f).toInt().coerceIn(96, minOf(width, height))
                                    val x0 = (b.cx - side / 2f).toInt().coerceIn(0, width - side); val y0 = (b.cy - side / 2f).toInt().coerceIn(0, height - side)
                                    val r = android.graphics.Rect(x0, y0, x0 + side, y0 + side)
                                    val P = if (isSdxl) 1024 else 512
                                    val crop0 = EaselTools.crop(tinted, r)
                                    val up = if (side >= P * 0.6f) null else withContext(Dispatchers.IO) { runCatching { EaselTools.upscale(c, backend, crop0) }.getOrNull() }
                                    val crop = Bitmap.createScaledBitmap(up ?: crop0, P, P, true)
                                    val m = EaselTools.softMask(Bitmap.createScaledBitmap(EaselTools.crop(found.mask, r), P, P, true))
                                    val key = w.optString("style")
                                    val ov = set.optJSONObject("styles")?.optJSONObject(key) ?: w.optJSONObject("style_overrides")?.optJSONObject(key)
                                    val styleWords = ov?.optString("words")?.takeIf { ov.has("words") } ?: STYLES[key] ?: ""
                                    val (zp, _) = safety(listOf(ep.paint.ifBlank { editText }, styleWords).filter { it.isNotBlank() }.joinToString(", "), set)
                                    // 1.75: pose control holds the skeleton of the person, so a repaint of clothes keeps the body
                                    val pose = if (isSdxl && ep.op == "edit" && req.optBoolean("pose", true)) withContext(Dispatchers.IO) {
                                        io.github.xororz.localdream.data.EaselPose.control(c, backend, plan.modelId, Bitmap.createScaledBitmap(crop0, P, P, true)) } else null
                                    progress("Repainting ${ep.target.ifBlank { "the area" }} close up")
                                    val patchRes = gen(request(zp, seed).put("width", P).put("height", P)
                                        .put("image", EaselTools.pngB64(crop)).put("mask", EaselTools.pngB64(m)).put("soft_inpaint", true)
                                        .apply { pose?.let { put("control_image", io.github.xororz.localdream.data.EaselPose.b64(it.image)).put("control_dir", it.dir)
                                            .put("control_scale", req.optDouble("pose_scale", it.scale.toDouble())).put("control_end", req.optDouble("pose_end", 1.0)) } }
                                        .put("denoise_strength", strength), "Edit")
                                    var patch = EaselTools.decodeB64(patchRes.getString("image"))
                                    // 2.33: look at the result: when almost nothing changed, try once more, stronger
                                    if (set.optBoolean("check_edits", true) && !cancelled && EaselTools.changeIn(Bitmap.createScaledBitmap(EaselTools.crop(fitted, r), P, P, true), patch, m) < 7.0) {
                                        progress("Almost nothing changed. Trying once more, stronger")
                                        patch = EaselTools.decodeB64(gen(request(zp, seed + 7).put("width", P).put("height", P).put("image", EaselTools.pngB64(crop)).put("mask", EaselTools.pngB64(m)).put("soft_inpaint", true)
                                            .put("denoise_strength", (strength + 0.2).coerceAtMost(1.0)), "Edit").getString("image"))
                                        editNote += " (second, stronger try)"
                                    }
                                    if (isSdxl && ep.op == "edit") editNote += " (pose: " + (patchRes.optString("pose").ifBlank { io.github.xororz.localdream.data.EaselPose.why }) + ")"
                                    preEdited = EaselTools.pasteClean(fitted, patch, r, EaselTools.featherMask(EaselTools.crop(found.mask, r), maxOf(2, side / 24)))
                                    editNote += " (found by the ${found.by}, repainted close up)"
                                } else {
                                    val (ep2, _) = safety(if (found.outfit) "wearing " + ep.paint.ifBlank { editText } + ", full body, " + prompt else (ep.paint.ifBlank { editText }) + ", " + prompt, set)
                                    first.put("prompt", ep2).put("mask", EaselTools.pngB64(EaselTools.softMask(found.mask))).put("soft_inpaint", true)
                                        .put("denoise_strength", strength)
                                    if (isSdxl && ep.op == "edit" && req.optBoolean("pose", true)) {
                                        withContext(Dispatchers.IO) { io.github.xororz.localdream.data.EaselPose.control(c, backend, plan.modelId, fitted) }?.let {
                                            first.put("control_image", io.github.xororz.localdream.data.EaselPose.b64(it.image)).put("control_dir", it.dir)
                                                .put("control_scale", req.optDouble("pose_scale", it.scale.toDouble())).put("control_end", req.optDouble("pose_end", 1.0)) }
                                        if (!first.has("control_image")) editNote += " (pose: ${io.github.xororz.localdream.data.EaselPose.why})"
                                    }
                                    if (tinted !== fitted) first.put("image", EaselTools.pngB64(tinted))
                                    editNote += " (found by the ${found.by})"
                                }
                            }
                            else -> {
                                // a change of the whole look, or the thing was not found: repaint the whole picture, gently
                                val (ep2, _) = safety((ep.paint.ifBlank { editText }) + ", " + prompt, set)
                                // a change of light (night, sunset, winter, fog, storm): shift the colors first, then repaint gently,
                                // so the people and things stay the same (a plain 0.6 repaint changed the face)
                                val graded = if (ep.op == "style") EaselEdit.grade(fitted, ep.paint + " " + editText) else null
                                // 1.107: depth control holds the layout (where everything is, how near or far) on a change of the
                                // whole look, so the repaint can be stronger and the light, weather or style really changes.
                                // Setting: keep_layout (on by default). Needs depth_xl installed and a square 1024 picture.
                                val depth = if (isSdxl && ep.op == "style" && set.optBoolean("keep_layout", true) && fitted.width == 1024 && fitted.height == 1024 &&
                                    io.github.xororz.localdream.data.EaselAdapters.installed(c, "depth_xl")) withContext(Dispatchers.IO) {
                                    io.github.xororz.localdream.data.EaselAdapters.control(c, backend, "depth_xl", fitted, 0.8f, 0.8f) } else null
                                first.put("prompt", ep2).put("denoise_strength", req.optDouble("edit_strength",
                                    if (depth != null) (if (graded != null) 0.55 else 0.75) else if (graded != null) 0.42 else if (ep.op == "style") 0.6 else 0.5).coerceIn(0.2, 1.0))
                                if (depth != null) {
                                    first.put("control_image", io.github.xororz.localdream.data.EaselPose.b64(depth.image)).put("control_dir", depth.dir)
                                        .put("control_scale", depth.scale.toDouble()).put("control_end", depth.end.toDouble())
                                    editNote += " (layout held with depth, stronger repaint)"
                                }
                                if (graded != null) { first.put("image", EaselTools.pngB64(graded)); editNote += " (colors shifted first, gentle repaint)" }
                                if (ep.op != "style") editNote += " (could not find it: the whole picture was repainted instead)"
                            }
                        }
                    }
                }
            }
            // 2.33: "More detail" on a finished picture: nothing is painted again, only the detail pass runs
            if (detailOnly) preEdited = android.graphics.BitmapFactory.decodeFile(File(picsDir(c), File(req.optString("init_file")).name).absolutePath)
            // 2.33: a group gets a skeleton per person before painting, so bodies do not merge. Settings: group_pose, people_check.
            val wantN = if (preEdited == null && isSdxl && !req.has("edit")) runCatching { pickPeople(w, tags, req.optString("focus")).first.size }.getOrDefault(0) else 0
            val group = wantN in 2..EaselPeople.MAX && !first.has("control_image") && !first.has("mask")
            fun guideTo(g: JSONObject, firm: Boolean): Boolean {
                if (!set.optBoolean("group_pose", true)) return false
                val k = EaselPeople.guide(c, wantN, width, height, tags, firm) ?: return false
                g.put("control_image", io.github.xororz.localdream.data.EaselPose.b64(k.image)).put("control_dir", k.dir).put("control_scale", k.scale.toDouble()).put("control_end", k.end.toDouble())
                return true
            }
            if (group && guideTo(first, false)) editNote += " (skeletons for $wantN people)"
            else if (group && !io.github.xororz.localdream.data.EaselPose.installed(c)) editNote += " (no skeletons: Keep pose is not installed. Easel: Edit, Keep pose)"
            var firstRes = if (preEdited == null) gen(first, "Painting") else null
            // 2.33: a person is missing: paint once more with another seed and a firmer skeleton, and use the picture with the better count
            if (group && !cancelled && set.optBoolean("people_check", true)) runCatching {
                val got = withContext(Dispatchers.IO) { EaselPeople.seen(c, backend, EaselTools.decodeB64(firstRes!!.getString("image"))) }
                if (got != null && got < wantN) {
                    progress("Only $got of $wantN people came out. Painting once more")
                    val again = JSONObject(first.toString()).put("seed", seed + 104_729L)
                    guideTo(again, true)
                    if (again.has("image")) again.put("denoise_strength", 0.92)   // the earlier picture must not hold the wrong number of people
                    val r2 = gen(again, "Painting")
                    val got2 = withContext(Dispatchers.IO) { EaselPeople.seen(c, backend, EaselTools.decodeB64(r2.getString("image"))) } ?: 0
                    if (EaselPeople.better(wantN, got, got2)) firstRes = r2
                    editNote += " (people: $got of $wantN, second try $got2)"
                }
            }.onFailure { if (cancelled) throw it; Log.w("EaselStory", "people check skipped: ${it.message}") }
            firstRes?.optString("pose")?.takeIf { it.isNotBlank() }?.let { editNote += " (pose: $it)" }
            loraNote = firstRes?.optString("lora_note").orEmpty()
            if (loraNote.isNotBlank()) editNote += " ($loraNote)"
            var img = preEdited ?: EaselTools.decodeB64(firstRes!!.getString("image"))
            // 1.86: one pass per person. With two characters in one prompt the picture model blends their looks into one
            // person or swaps hair and clothes. So after the scene is painted, each person in it is found (pose finder),
            // and repainted close up with one character's own looks, with the pose held. People are matched left to right
            // in the order the story named them. Setting: per_person (on by default), per_person_strength (0.6).
            if (isSdxl && preEdited == null && !cancelled && set.optBoolean("per_person", true)) runCatching {
                val (who, _) = pickPeople(w, tags, req.optString("focus"))
                if (who.size >= 2) {
                    val P = io.github.xororz.localdream.data.EaselPose
                    val found = withContext(Dispatchers.IO) { P.find(c, backend, img) }
                        .filter { (it.box[3] - it.box[1]) > img.height * 0.25f }.sortedBy { (it.box[0] + it.box[2]) / 2 }
                    if (found.isNotEmpty()) {   // 2.33: also when one is missing: the ones that are there still get their own looks
                        val order = personOrder(w, tags, who.keys.toList())
                        val n = minOf(found.size, order.size)
                        val skey = w.optString("style")
                        val sov = set.optJSONObject("styles")?.optJSONObject(skey) ?: w.optJSONObject("style_overrides")?.optJSONObject(skey)
                        val sWords = sov?.optString("words")?.takeIf { sov.has("words") } ?: STYLES[skey] ?: ""
                        for (i in 0 until n) {
                            if (cancelled) break
                            val pr = found[i]; val name = order[i]
                            placed[name] = android.graphics.RectF(pr.box[0], pr.box[1], pr.box[2], pr.box[3])
                            val look = who[name].orEmpty().replace(Regex("^\\s*looks?\\s*[:=]\\s*", RegexOption.IGNORE_CASE), "").split(' ').take(if (name in approved) 40 else 24).joinToString(" ").trimEnd(',', '.')
                            val bw = pr.box[2] - pr.box[0]; val bh = pr.box[3] - pr.box[1]
                            val side = (maxOf(bw, bh) * 1.12f).toInt().coerceIn(96, minOf(img.width, img.height))
                            val x0 = ((pr.box[0] + pr.box[2]) / 2 - side / 2f).toInt().coerceIn(0, img.width - side)
                            val y0 = ((pr.box[1] + pr.box[3]) / 2 - side / 2f).toInt().coerceIn(0, img.height - side)
                            val r = android.graphics.Rect(x0, y0, x0 + side, y0 + side)
                            progress("Painting " + (if (name == "hero") "your character" else name) + " (person ${i + 1} of $n)")
                            val crop = Bitmap.createScaledBitmap(EaselTools.crop(img, r), 1024, 1024, true)
                            val pbox = io.github.xororz.localdream.data.EaselWords.Box(pr.box[0].coerceAtLeast(0f), pr.box[1].coerceAtLeast(0f),
                                pr.box[2].coerceAtMost(img.width.toFloat()), pr.box[3].coerceAtMost(img.height.toFloat()), pr.score, 0)
                            val pm = withContext(Dispatchers.IO) { EaselTools.segmentPerson(c, backend, img, pbox) }
                            val m = EaselTools.softMask(Bitmap.createScaledBitmap(EaselTools.crop(pm, r), 1024, 1024, true))
                            val pose = withContext(Dispatchers.IO) { P.control(c, backend, plan.modelId, crop) }
                            val (pp, _) = safety(listOf(sWords, "one person, full body", look, w.optString("quality", QUALITY)).filter { it.isNotBlank() }.joinToString(", "), set)
                            val res = gen(request(pp, seed + 1 + i).put("width", 1024).put("height", 1024)
                                .put("image", EaselTools.pngB64(crop)).put("mask", EaselTools.pngB64(m)).put("soft_inpaint", true)
                                .apply { pose?.let { put("control_image", P.b64(it.image)).put("control_dir", it.dir).put("control_scale", it.scale.toDouble()) } }
                                .apply { if (optInt("guide_steps", 0) > 1) put("guide_steps", 1) }   // a short pass: one guided step is enough
                                .put("denoise_strength", set.optDouble("per_person_strength", 0.6).coerceIn(0.3, 0.9)), "Person")
                            // 2.33: pasted through the person's own outline. The round paste used before faded out at the top and bottom,
                            // where the head is, so the old and the new face were mixed into one.
                            img = EaselTools.pasteClean(img, EaselTools.decodeB64(res.getString("image")), r, EaselTools.featherMask(EaselTools.crop(pm, r), maxOf(2, side / 64)))
                        }
                    }
                }
            }.onFailure { android.util.Log.w("EaselStory", "per-person pass failed: ${it.message}") }
            // 1.112: Same faces. A character with a reference face (its portrait, or the first clear face Stories saw of it)
            // gets that face put in, then a light repaint over it so light and edges match. A character without one gives
            // this picture's face as its reference. Settings: face_lock (on), face_lock_strength (0.3).
            val lockedBoxes = ArrayList<android.graphics.Rect>()
            if (isSdxl && preEdited == null && !cancelled && set.optBoolean("face_lock", true)) runCatching {
                val refs = req.optJSONObject("faces") ?: JSONObject()
                if (placed.isEmpty()) {
                    val (who, _) = pickPeople(w, tags, req.optString("focus"))
                    if (who.size == 1) {
                        val big = withContext(Dispatchers.IO) { io.github.xororz.localdream.data.EaselPose.find(c, backend, img) }
                            .filter { (it.box[3] - it.box[1]) > img.height * 0.25f }.maxByOrNull { (it.box[2] - it.box[0]) * (it.box[3] - it.box[1]) }
                        if (big != null) placed[who.keys.first()] = android.graphics.RectF(big.box[0], big.box[1], big.box[2], big.box[3])
                    }
                }
                if (placed.isNotEmpty()) {
                    val faces = withContext(Dispatchers.IO) { EaselTools.faceSpots(c, backend, img) }
                    val key0 = w.optString("style")
                    val ov0 = set.optJSONObject("styles")?.optJSONObject(key0) ?: w.optJSONObject("style_overrides")?.optJSONObject(key0)
                    val (ft, fn) = facePrompt(prompt, listOf(ov0?.optString("words")?.takeIf { ov0.has("words") } ?: STYLES[key0] ?: "", eStyle?.optString("prefix").orEmpty()).filter { it.isNotBlank() }.joinToString(", "), negative)
                    for ((who, pb) in placed.entries.take(EaselPeople.MAX)) {
                        if (cancelled) break
                        val f = faces.filter { it.cx in pb.left..pb.right && it.cy in pb.top..(pb.top + pb.height() * 0.6f) }.maxByOrNull { it.eyes } ?: continue
                        val box = EaselTools.faceBoxAspect(f, img.width, img.height, 1f)
                        if (f.eyes < 14f) continue
                        val refFile = refs.optString(who)
                        val ref = refFile.takeIf { it.isNotBlank() }?.let { android.graphics.BitmapFactory.decodeFile(File(picsDir(c), File(it).name).absolutePath) }
                        if (ref == null) {
                            // no reference yet: keep this face (a little wider than the box) for the next pictures
                            if (f.eyes >= 26f && Math.abs(f.yaw ?: 1f) < 0.2f) runCatching {   // 2.32: only a clear face that looks at the camera, with the whole head
                                val fb = box
                                val fname = req.optString("file").replace(Regex("[^A-Za-z0-9_-]"), "_") + "_face_" + who.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".png"
                                FileOutputStream(File(picsDir(c), fname)).use { EaselTools.crop(img, fb).compress(Bitmap.CompressFormat.PNG, 100, it) }
                                faceRefsNew.put(who, fname)
                            }
                            continue
                        }
                        val rf = withContext(Dispatchers.IO) { EaselTools.faceSpots(c, backend, ref) }.firstOrNull() ?: EaselTools.findFaces(ref, 2).maxByOrNull { it.eyes } ?: continue
                        // 2.32: lined up by the eyes; heads that point another way keep the painted face
                        val laid = EaselTools.alignFace(img, f, ref, rf, hair = who in approved)
                        if (laid == null) { android.util.Log.i("EaselStory", "face lock skipped for $who: the heads do not match"); continue }
                        progress("Keeping " + (if (who == "hero") "your character's" else "$who's") + " face")
                        // light repaint so the face sits in the picture (light, edges, style). If the repaint loses the face, the painted picture stays as it was.
                        img = repaintFace(laid, box, f, set.optDouble("face_lock_strength", 0.3).coerceIn(0.1, 0.7), ft, fn) ?: continue
                        lockedBoxes.add(box)
                    }
                }
            }.onFailure { android.util.Log.w("EaselStory", "face lock skipped: ${it.message}") }
            // Face fix, same as Easel's Create screen: find faces (or, when a face is too broken to be found,
            // the heads of people), sharpen the crop with the upscaler, and repaint only an oval over the face
            // with a face-only prompt. SDXL draws faces well at 1024 and a second SDXL pass costs minutes: skipped there.
            // 1.60: the face fix runs on SDXL too. SDXL paints near faces well, so there only small or far-away faces are
            // repainted (each one costs a second pass); "face_all" in the settings repaints every face.
            if (!detailOnly && w.optBoolean("face", true) && set.optBoolean("face", true)) {
                val key = w.optString("style")
                val ov = set.optJSONObject("styles")?.optJSONObject(key) ?: w.optJSONObject("style_overrides")?.optJSONObject(key)
                val styleWords = ov?.optString("words")?.takeIf { ov.has("words") } ?: STYLES[key] ?: ""
                val (ft, fn) = facePrompt(prompt, listOf(styleWords, eStyle?.optString("prefix").orEmpty()).filter { it.isNotBlank() }.joinToString(", "), negative)
                // 2.32: small faces only (a near face is painted well already); "face_all" repaints every face. Up to 2 faces (4 with face_all).
                val all = set.optBoolean("face_all", false)
                val spots = withContext(Dispatchers.IO) { EaselTools.faceSpots(c, backend, img) }
                    .filter { it.eyes >= 7f && it.eyes * EaselTools.FACE_BOX <= minOf(img.width, img.height) * 0.95f }
                    .filter { !isSdxl || all || it.eyes <= img.width * 0.075f }
                    .map { it to EaselTools.faceBoxAspect(it, img.width, img.height, 1f) }
                    .filter { (_, b) -> lockedBoxes.none { android.graphics.Rect.intersects(it, b) } }
                    .take(if (all) 4 else set.optInt("face_max", 3).coerceIn(1, 4))
                for ((f, box) in spots) {
                    if (cancelled) break
                    progress("Fixing a face")
                    val r = repaintFace(img, box, f, set.optDouble("face_denoise", 0.4).coerceIn(0.1, 0.8), ft, fn)
                    if (r != null) img = r else editNote += " (face fix: the repaint changed the face, so the painted one was kept)"
                }
            }
            // Character pictures the user added: put the cut-out where the painted character stands
            // (erase the painted one first), then repaint lightly around it so light and edges match.
            val castPic = req.optString("cast_pic")
            if (castPic.isNotBlank() && set.optBoolean("cast_insert", true) && !cancelled) {
                runCatching {
                    progress("Adding your character picture")
                    val cut = castCutout(c, castPic)
                    val boxes = runCatching { EaselTools.detect(c, backend, img) }.getOrElse { emptyList() }
                    val creature = req.optBoolean("cast_creature")
                    val target = boxes.filter { if (creature) it.cls in 14..23 || it.cls == 0 else it.cls == 0 }
                        .filter { (it.y2 - it.y1) > img.height * 0.2f }.maxByOrNull { it.area }
                    val bx: android.graphics.RectF
                    if (target != null) {
                        // erase the painted figure (MobileSAM mask, LaMa fill) so its edges do not show around ours
                        val m = EaselTools.segmentBox(c, backend, img, target)
                        img = eraseRegion(c, img, m, target)
                        bx = android.graphics.RectF(target.x1, target.y1, target.x2, target.y2)
                    } else {
                        val h = img.height * 0.62f
                        bx = android.graphics.RectF(img.width * 0.5f - h * 0.3f, img.height * 0.96f - h, img.width * 0.5f + h * 0.3f, img.height * 0.96f)
                    }
                    val scale = (bx.height() * 1.04f) / cut.height
                    val cw = (cut.width * scale).toInt().coerceAtLeast(8); val ch = (cut.height * scale).toInt().coerceAtLeast(8)
                    val sized = Bitmap.createScaledBitmap(cut, cw, ch, true)
                    val left = (bx.centerX() - cw / 2f).toInt(); val top = (bx.bottom - ch).toInt()
                    val composed = img.copy(Bitmap.Config.ARGB_8888, true)
                    val cv = android.graphics.Canvas(composed)
                    // soft contact shadow under the feet
                    cv.drawOval(android.graphics.RectF(left + cw * 0.12f, bx.bottom - ch * 0.025f, left + cw * 0.88f, bx.bottom + ch * 0.02f),
                        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0x55000000; maskFilter = android.graphics.BlurMaskFilter(ch * 0.02f + 2f, android.graphics.BlurMaskFilter.Blur.NORMAL) })
                    cv.drawBitmap(sized, left.toFloat(), top.toFloat(), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
                    img = composed
                    val blend = set.optDouble("cast_blend", 0.3)
                    if (blend > 0.01 && !cancelled) {
                        // mask: by default only a band around the outline (the person inside stays your exact pixels);
                        // "whole" repaints the whole figure lightly (matches the scene's style more, but faces can drift)
                        val whole = set.optString("cast_blend_mode", "edges") == "whole"
                        val W = img.width; val H = img.height
                        val a = FloatArray(W * H)
                        run {
                            val ap = IntArray(cw * ch); sized.getPixels(ap, 0, cw, 0, 0, cw, ch)
                            for (y in 0 until ch) { val yy = top + y; if (yy < 0 || yy >= H) continue
                                for (x in 0 until cw) { val xx = left + x; if (xx < 0 || xx >= W) continue
                                    a[yy * W + xx] = (ap[y * cw + x] ushr 24) / 255f } }
                        }
                        val r = (ch * 0.025f).toInt().coerceIn(3, 24)
                        val b = boxBlur(a, W, H, r)
                        val mp = IntArray(W * H)
                        for (i in 0 until W * H) {
                            val v = if (whole) b[i].coerceIn(0f, 1f) * 1.4f
                                    else (1f - kotlin.math.abs(b[i] * 2f - 1f)) * 1.6f   // high only where the outline is
                            val g = (v.coerceIn(0f, 1f) * 255).toInt()
                            mp[i] = (0xFF shl 24) or (g shl 16) or (g shl 8) or g
                        }
                        val mask = Bitmap.createBitmap(mp, W, H, Bitmap.Config.ARGB_8888)
                        progress("Blending your character into the scene")
                        img = EaselTools.decodeB64(gen(request(prompt, seed + 1).put("image", EaselTools.pngB64(img))
                            .put("mask", EaselTools.pngB64(mask)).put("soft_inpaint", true).put("denoise_strength", blend), "Blending").getString("image"))
                    }
                }.onFailure { Log.w("EaselStory", "character picture skipped", it); progress("Could not add the character picture: ${it.message}") }
            }
            // 2.33: detail pass: the picture is made 1.5 times bigger and repainted lightly in overlapping tiles. "More detail" on a
            // picture, or for every picture with the setting detail_every (off by default, about 10 minutes a picture).
            if (isSdxl && !cancelled && (detailOnly || (set.optBoolean("detail_every", false) && !req.has("edit")))) {
                val skey = w.optString("style")
                val sov = set.optJSONObject("styles")?.optJSONObject(skey) ?: w.optJSONObject("style_overrides")?.optJSONObject(skey)
                val words = listOf(sov?.optString("words")?.takeIf { sov.has("words") } ?: STYLES[skey] ?: "", eStyle?.optString("prefix").orEmpty(), DETAIL_WORDS).filter { it.isNotBlank() }.joinToString(", ")
                val k = minOf(1.5f, 1920f / maxOf(img.width, img.height)).coerceAtLeast(1f)
                val bw = maxOf(1024, (img.width * k).toInt() / 8 * 8); val bh = maxOf(1024, (img.height * k).toInt() / 8 * 8)
                progress("Making the picture bigger")
                val big = withContext(Dispatchers.IO) { runCatching { Bitmap.createScaledBitmap(EaselTools.upscale(c, backend, img), bw, bh, true) }.getOrElse { Bitmap.createScaledBitmap(img, bw, bh, true) } }
                val xs = EaselTools.tileStarts(bw, 1024, 128); val ys = EaselTools.tileStarts(bh, 1024, 128)
                val tiles = ArrayList<Triple<Bitmap, Int, Int>>(); var t = 0
                for (y in ys) for (x in xs) {
                    if (cancelled) throw IllegalStateException("cancelled")
                    t++; progress("Adding detail (part $t of ${xs.size * ys.size})")
                    val tile = Bitmap.createBitmap(big, x, y, 1024, 1024)
                    val res = gen(request(words, seed + 61).put("width", 1024).put("height", 1024).put("guide_steps", 0).put("fast_encode", false).put("fast_decode", false)
                        .put("image", EaselTools.pngB64(tile)).put("denoise_strength", set.optDouble("detail_strength", 0.3).coerceIn(0.15, 0.55)), "Detail")
                    tiles.add(Triple(EaselTools.colorMatch(EaselTools.decodeB64(res.getString("image")), tile, 0.7f), x, y))
                }
                img = withContext(Dispatchers.Default) { EaselTools.blendTiles(bw, bh, tiles, 128) }
                editNote += " (detail pass: ${bw}x$bh)"
            }
            // where people and animals are, for living pictures (normalised boxes)
            peopleBoxes = runCatching { EaselTools.detect(c, backend, img) }.getOrElse { emptyList() }
                .filter { (it.cls == 0 || it.cls in 14..23) && (it.y2 - it.y1) > img.height * 0.15f }
                .sortedByDescending { it.area }.take(3)
                .map { listOf(it.x1 / img.width, it.y1 / img.height, it.x2 / img.width, it.y2 / img.height) }
            img
        }
        val name = req.optString("file").ifBlank { "pic_${System.currentTimeMillis()}" }.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".jpg"
        val out = File(picsDir(c), name)
        FileOutputStream(out).use { img.compress(Bitmap.CompressFormat.JPEG, 94, it) }
        // 1.96: a depth map for the living motion (near parts move more than far parts). About a second on the phone.
        // Setting depth_motion (on by default). Saved next to the picture as <name>_d.png.
        val depthFile = if (!set.optBoolean("depth_motion", true)) null else runCatching {
            progress("Measuring depth for the motion")
            depthFor(c, img, name)
        }.onFailure { Log.w("EaselStory", "depth map skipped", it) }.getOrNull()
        return JSONObject().put("file", name).put("model", plan.modelId).put("model_name", plan.modelName)
            .put("depth", depthFile ?: "")
            .put("seed", seed).put("prompt", prompt).put("seconds", (System.currentTimeMillis() - started) / 1000)
            .put("timing", stageTimes(stageLog, System.currentTimeMillis()))
            .put("why", JSONArray(plan.why)).put("fast", fast).put("negative", negative)
            .put("steps", steps).put("cfg", cfg.toDouble()).put("scheduler", sch)
            .put("loras", JSONArray(loras.let { a -> (0 until a.length()).map { a.getJSONObject(it).optString("name") } }))
            .put("lora_set", JSONArray((0 until loras.length()).map { loras.getJSONObject(it) }))
            .put("lora_why", JSONArray((0 until loras.length()).map { i ->
                val o = loras.getJSONObject(i); val n = o.optString("name"); val cd = EaselCards.lora(c, n)
                "$n ${"%.2f".format(o.optDouble("weight", 0.8))}: " + (cd.notes.takeIf { it.isNotBlank() && !it.startsWith("Unknown") } ?: cd.cats.joinToString(", ").ifBlank { "no card" }) +
                    " · made for ${lookOf(n).name.lowercase()} · this story is ${storyLookNow.name.lowercase()}" +
                    (if (eStyle?.optJSONArray("loras")?.length() ?: 0 > 0) " · from the story's Easel style" else if (lock != null) " · kept from the first picture" else " · picked by Auto for this scene")
            }))
            .put("story_look", storyLookNow.name.lowercase())
            .put("lora_note", loraNote)
            .put("people", JSONArray(peopleBoxes.map { JSONArray(it.map { v -> v.toDouble() }) }))
            .put("shows", JSONArray(runCatching {   // 1.92: who the picture shows, for the caption under it
                val heroName = w.optString("hero").takeIf { it.length > 2 && it.lowercase() !in setOf("you", "the player") }
                pickPeople(w, tags, req.optString("focus")).first.keys.map { if (it == "hero") heroName ?: "You" else it }
            }.getOrElse { emptyList() }))
            .put("note", editNote)
            .put("face_refs", faceRefsNew)
    }

    /** 1.96: depth map of a picture (gray PNG, near = bright) saved in the pictures folder; returns its file name. */
    fun depthFor(c: Context, img: Bitmap, picName: String): String {
        val small = if (maxOf(img.width, img.height) > 768) Bitmap.createScaledBitmap(img, (img.width * 768f / maxOf(img.width, img.height)).toInt(),
            (img.height * 768f / maxOf(img.width, img.height)).toInt(), true) else img
        val body = JSONObject().put("image", EaselTools.pngB64(small))
            .put("model", EaselTools.assetModel(c, "depth_da2s.mnn").absolutePath).put("size", 392)
        val b64 = EaselTools.postJsonPublic(backend, "/depth", body).getString("depth")
        val dn = picName.substringBeforeLast('.') + "_d.png"
        File(picsDir(c), dn).writeBytes(android.util.Base64.decode(b64, android.util.Base64.DEFAULT))
        return dn
    }

    /** Separable box blur (two passes per axis) of a float image. */
    private fun boxBlur(src: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        var a = src.copyOf(); val t = FloatArray(w * h)
        repeat(2) {
            for (y in 0 until h) { var acc = 0f; val o = y * w
                for (x in -r..r) acc += a[o + x.coerceIn(0, w - 1)]
                for (x in 0 until w) { t[o + x] = acc / (2 * r + 1); acc += a[o + (x + r + 1).coerceAtMost(w - 1)] - a[o + (x - r).coerceAtLeast(0)] } }
            for (x in 0 until w) { var acc = 0f
                for (y in -r..r) acc += t[y.coerceIn(0, h - 1) * w + x]
                for (y in 0 until h) { a[y * w + x] = acc / (2 * r + 1); acc += t[(y + r + 1).coerceAtMost(h - 1) * w + x] - t[(y - r).coerceAtLeast(0) * w + x] } }
        }
        return a
    }

    /** The cut-out of a character picture (made once with the background remover, then kept as <name>_cut.png). */
    private fun castCutout(c: Context, file: String): Bitmap {
        val raw = File(picsDir(c), File(file).name)
        val cutFile = File(picsDir(c), raw.nameWithoutExtension + "_cut.png")
        android.graphics.BitmapFactory.decodeFile(cutFile.absolutePath)?.let { return it }
        val src = android.graphics.BitmapFactory.decodeFile(raw.absolutePath) ?: throw IllegalStateException("character picture missing")
        val cut = EaselTools.trim(EaselTools.removeBackground(c, backend, src))
        FileOutputStream(cutFile).use { cut.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return cut
    }

    /** LaMa-fills [mask] (white = remove) inside a square around [b], at 512 px. */
    private fun eraseRegion(c: Context, img: Bitmap, mask: Bitmap, b: io.github.xororz.localdream.data.EaselWords.Box): Bitmap {
        val side = (maxOf(b.x2 - b.x1, b.y2 - b.y1) * 1.25f).toInt().coerceAtMost(minOf(img.width, img.height))
        val x0 = (b.cx - side / 2f).toInt().coerceIn(0, img.width - side); val y0 = (b.cy - side / 2f).toInt().coerceIn(0, img.height - side)
        val r = android.graphics.Rect(x0, y0, x0 + side, y0 + side)
        val crop = Bitmap.createScaledBitmap(EaselTools.crop(img, r), 512, 512, true)
        // grow the mask a little so no outline of the old figure is left
        val m0 = Bitmap.createScaledBitmap(EaselTools.crop(mask, r), 512, 512, true)
        val m = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(m).apply {
            drawColor(android.graphics.Color.BLACK)
            for (dx in -6..6 step 3) for (dy in -6..6 step 3) drawBitmap(m0, dx.toFloat(), dy.toFloat(), android.graphics.Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.LIGHTEN) })
        }
        val filled = Bitmap.createScaledBitmap(EaselTools.erase(c, backend, crop, m), side, side, true)
        val out = img.copy(Bitmap.Config.ARGB_8888, true)
        android.graphics.Canvas(out).drawBitmap(filled, x0.toFloat(), y0.toFloat(), null)
        return out
    }

    /** Face-only prompt for the face fix: the picture's style, plus the face words from the scene prompt. */
    // 2.30: the face fix prompt is built from WHOLE phrases of the picture words, never from cut-out words
    // ("a 19 year old ... jet-black straight hair" used to become "old, pale, skin, black hair, curly hair").
    // A phrase is kept when it describes the person (face, hair, eyes, age, skin...) and does not describe clothes or the scene.
    private val PERSON_PHRASE = Regex("\\b(woman|man|girl|boy|lady|guy|person|elf|elven|dwarf|orc|old|young|elderly|bearded|beard|mustache|freckles?|makeup|lipstick|" +
        "smil\\w*|serious|angry|sad|happy|pale|tan|dark skin|pointed ears|elf ears|hair|eyes|skin|face|blonde|brunette|redhead|ginger|\\d+ ?(?:years?|yrs?)|\\d0s)\\b", RegexOption.IGNORE_CASE)
    private val NOT_FACE = Regex("\\b(wearing|wears|dress|shirt|jacket|coat|armor|armour|cloak|robe|boots?|pants|skirt|holding|carrying|standing|sitting|walking|running|" +
        "background|room|forest|city|street|castle|night|sunset|lighting|light|shot|view|photo|painting|illustration)\\b", RegexOption.IGNORE_CASE)
    fun facePhrases(prompt: String): List<String> =
        prompt.split(',', ';', '.').map { it.trim() }.filter { it.isNotBlank() && it.length <= 70 }
            .filter { PERSON_PHRASE.containsMatchIn(it) && !NOT_FACE.containsMatchIn(it) }
            .distinctBy { it.lowercase() }.take(8)

    /** 2.31: phrases of the picture words that name the look (illustration, painting, photo...). Kept so a face fix paints in the same style. */
    private val LOOK_PHRASE = Regex("\\b(illustration|illustrated|painting|painterly|anime|manga|cartoon|drawn|drawing|comic|pixel art|vector|watercolou?r|sketch|concept art|digital art|oil paint\\w*|3d render|render|photo|photograph|photorealistic|realistic|cinematic)\\b", RegexOption.IGNORE_CASE)
    fun lookPhrases(prompt: String): List<String> =
        prompt.split(',', ';').map { it.trim() }.filter { it.isNotBlank() && it.length <= 50 && LOOK_PHRASE.containsMatchIn(it) }
            .distinctBy { it.lowercase() }.take(4)

    private fun facePrompt(prompt: String, styleWords: String, negative: String): Pair<String, String> {
        val text = (listOf(styleWords, "head and shoulders portrait").filter { it.isNotBlank() } + lookPhrases(prompt) + facePhrases(prompt) +
            listOf("detailed face", "sharp eyes", "sharp focus")).joinToString(", ")
        val neg = listOf(negative.trim().trimEnd(','), "body, torso, hands, fingers, extra face, two faces, deformed, blurry")
            .filter { it.isNotBlank() }.joinToString(", ")
        return text to neg
    }

    // ---- 2.30: LoRAs must match the story's look. An illustration story never gets photo LoRAs (and the other way round).
    enum class Look { PHOTO, ILLUSTRATION, ANY }
    private val PHOTO_KEYS = setOf("realistic", "cinematic", "candid", "dramatic", "beautiful", "noir", "cgi")
    private val ILLUS_KEYS = setOf("drawn", "painted", "watercolor", "storybook", "anime", "comic", "pixel", "digital", "vector", "concept", "popart", "pulp", "colorful", "lego", "voxel")
    fun storyLook(styleKey: String, styleWords: String): Look {
        val k = styleKey.lowercase()
        if (k in PHOTO_KEYS) return Look.PHOTO
        if (k in ILLUS_KEYS) return Look.ILLUSTRATION
        val t = styleWords.lowercase()
        val ill = Regex("\\b(illustration|painting|painterly|anime|cartoon|drawn|drawing|comic|pixel|vector|watercolou?r|sketch|concept art|digital art)\\b").containsMatchIn(t)
        val ph = Regex("\\b(photo|photograph|photorealistic|realistic|film|camera)\\b").containsMatchIn(t)
        return if (ill && !ph) Look.ILLUSTRATION else if (ph && !ill) Look.PHOTO else Look.ANY
    }
    /** What a LoRA is made for, from its card categories, its name and the tags it was trained on. */
    fun loraLook(name: String, cats: List<String>, tags: List<String>): Look {
        val n = name.lowercase()
        val photoName = Regex("(real|photo|skin|human|pov|lomo|film|candid|nsfw)").containsMatchIn(n)
        val illusName = Regex("(anime|ghibli|illustr|paint|pixel|cartoon|comic|toon|isometric|game_assets|dnd_art|icons|cyber_ui|dragon|fantasy_monsters|epic_fantasy)").containsMatchIn(n)
        val tg = tags.take(12).joinToString(" ").lowercase()
        val photoTags = Regex("(realistic|photo|photoscan|skin pores)").containsMatchIn(tg)
        val photo = "photo" in cats || photoName || photoTags
        val illus = "anime" in cats || "painting" in cats || illusName
        return when {
            photo && !illus -> Look.PHOTO
            illus && !photo -> Look.ILLUSTRATION
            else -> Look.ANY
        }
    }
    fun lookFits(story: Look, lora: Look) = story == Look.ANY || lora == Look.ANY || story == lora

    fun saveToGallery(c: Context, file: String): String? {
        val f = File(picsDir(c), File(file).name)
        val bmp = android.graphics.BitmapFactory.decodeFile(f.absolutePath) ?: return null
        return EaselTools.saveToGallery(c, bmp, f.nameWithoutExtension, "Easel/Stories")
    }

    // ------------------------------------------------------------------ engine plumbing

    private suspend fun waitControl() {
        val deadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < deadline) {
            if (runCatching { getJson("$control${RemoteProtocol.PATH_STATUS}") }.isSuccess) return
            delay(500)
        }
        throw IllegalStateException("The picture engine did not start. Open Easel once, then try again.")
    }

    private suspend fun ensureModel(model: String, width: Int, height: Int) {
        val s0 = getJson("$control${RemoteProtocol.PATH_STATUS}")
        if (s0.optString("state") == RemoteProtocol.STATE_RUNNING && s0.optString("serving_model_id") == model &&
            s0.optInt("width") == width && s0.optInt("height") == height) return
        val sel = JSONObject().put("model_id", model).put("width", width).put("height", height)
        client.newCall(Request.Builder().url("$control${RemoteProtocol.PATH_SELECT}").post(sel.toString().toRequestBody(jsonType)).build())
            .execute().use { if (!it.isSuccessful) throw IllegalStateException("Could not load the model: ${it.body?.string()?.take(200)}") }
        val deadline = System.currentTimeMillis() + 15 * 60_000
        delay(2_000)
        while (System.currentTimeMillis() < deadline) {
            if (cancelled) throw IllegalStateException("cancelled")
            val s = getJson("$control${RemoteProtocol.PATH_STATUS}")
            when (s.optString("state")) {
                RemoteProtocol.STATE_RUNNING -> if (s.optString("serving_model_id") == model) return
                RemoteProtocol.STATE_ERROR -> throw IllegalStateException("The model failed to load: ${s.optString("message")}")
            }
            delay(2_000)
        }
        throw IllegalStateException("Timed out loading the model")
    }

    private fun generate(gen: JSONObject, label: String, progress: (String) -> Unit): JSONObject {
        val call = client.newCall(Request.Builder().url("$backend/generate").post(gen.toString().toRequestBody(jsonType)).build())
        current = call
        var result: JSONObject? = null
        var error: String? = null
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("Engine error ${resp.code}")
                val src = resp.body!!.source()
                var event = ""
                var last = 0L
                while (!src.exhausted()) {
                    val line = src.readUtf8Line() ?: break
                    if (line.startsWith("event:")) event = line.substringAfter(":").trim()
                    else if (line.startsWith("data:")) {
                        val d = JSONObject(line.substringAfter(":").trim())
                        when (event) {
                            "progress" -> {
                                val now = System.currentTimeMillis()
                                if (now - last > 700) { last = now; progress("$label ${d.optInt("step")}/${d.optInt("total_steps")}") }
                                // 2.1: the live picture of the main pass goes to the page (face and person passes are crops: not sent)
                                val img = d.optString("image")
                                if (img.isNotEmpty() && (label == "Painting" || label == "Edit")) progress("PREVIEW:" + img)
                            }
                            "complete" -> result = d
                            "error" -> error = d.optString("error", d.toString())
                        }
                    }
                    if (result != null || error != null) break
                }
            }
        } catch (e: java.io.IOException) {
            if (cancelled) throw IllegalStateException("cancelled")
            throw IllegalStateException("Lost the picture engine: ${e.message}. " + BackendService.engineLog(6).joinToString(" | "))
        } finally {
            current = null
        }
        return result ?: throw IllegalStateException(error ?: "The engine ended without a picture.")
    }

    private fun getJson(url: String): JSONObject =
        client.newCall(Request.Builder().url(url).get().build()).execute().use { JSONObject(it.body?.string() ?: "{}") }

    fun log(msg: String, e: Throwable? = null) = Log.w(TAG, msg, e)
}
