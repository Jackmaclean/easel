package io.github.xororz.localdream.service

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import io.github.xororz.localdream.data.EaselCards
import io.github.xororz.localdream.data.EaselLlm
import io.github.xororz.localdream.data.EaselModels
import io.github.xororz.localdream.data.LoraLibrary
import io.github.xororz.localdream.remote.RemoteProtocol
import kotlinx.coroutines.delay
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
        "painted" to "digital painting, fantasy illustration, painterly, rich colors",
        "realistic" to "photo, cinematic film still, realistic, natural light",
        "anime" to "anime, anime screencap, clean lines, vibrant colors",
        "comic" to "comic book illustration, bold ink lines, flat colors",
        "storybook" to "storybook illustration, watercolor, soft colors, whimsical",
        "dark" to "dark fantasy painting, moody, dramatic lighting, muted colors",
    )
    private const val NEGATIVE = "text, words, letters, watermark, signature, logo, frame, border, blurry, lowres, " +
        "deformed, disfigured, bad anatomy, extra limbs, extra fingers, mutated hands, ugly, duplicate"

    // ------------------------------------------------------------------ status

    fun status(c: Context): JSONObject {
        val models = runCatching {
            io.github.xororz.localdream.data.Model.getModelsDir(c).listFiles()
                ?.count { it.isDirectory && !EaselModels.isInpaint(c, it.name) } ?: 0
        }.getOrDefault(0)
        return JSONObject()
            .put("llm", EaselLlm.installed(c))
            .put("smart", EaselLlm.smartInstalled(c))
            .put("fast", EaselLlm.fastInstalled(c))
            .put("models", models)
            .put("lcm", LoraLibrary.resolve(c, "lcm_lora") != null)
            .put("styles", JSONArray(STYLES.keys.toList()))
    }

    // ------------------------------------------------------------------ the storyteller

    private const val SYSTEM = "You are the storyteller of an interactive story game. The player plays the hero. " +
        "Write in second person (\"you\") and present tense. Continue the story from the player's action in " +
        "2 short paragraphs (80 to 160 words). The player can fail; the world reacts in a fair, interesting way. " +
        "Keep every name, place and fact consistent with the story so far. Never decide the player's next action. " +
        "After the story write these lines, exactly in this form:\n" +
        "CHOICES:\n1. <short action the player could take>\n2. <short action>\n3. <short action>\n" +
        "PICTURE: <one line of comma-separated visual tags for what the player sees right now: the place, the " +
        "people in view (use their names), what they do, the main objects, the time of day and the light. Write " +
        "\"the hero\" if the player is in view. Under 30 words. No story words, no feelings, no dialogue.>\n" +
        "If a new named character appears, add one line for each: NEW: <Name> = <looks: age, gender, hair, " +
        "clothes, one feature>"

    private const val OPENING = "Write the opening scene of the story: where the hero is and what is happening, " +
        "ending on a moment where the hero must act. Use the same format: story, CHOICES, PICTURE, NEW lines."

    /**
     * One story turn. [req]: world {title, premise, hero, hero_look, cast{name:look}, facts[]}, history
     * [{action, narrative}], action, note (storyteller direction), opening (bool).
     */
    fun turn(c: Context, req: JSONObject): JSONObject {
        if (!EaselLlm.installed(c)) throw IllegalStateException("The story AI is not installed yet.")
        val w = req.getJSONObject("world")
        val opening = req.optBoolean("opening")
        val sys = buildString {
            append(SYSTEM)
            if (w.optString("hero_look").isBlank()) append("\nIn the opening, also add one line: HERO: <the hero's looks: age, gender, hair, clothes>")
        }
        val user = buildString {
            append("STORY: ").append(w.optString("title")).append('\n')
            append("SETTING: ").append(w.optString("premise").take(900)).append('\n')
            append("HERO: ").append(w.optString("hero").ifBlank { "the player" })
            w.optString("hero_look").takeIf { it.isNotBlank() }?.let { append(" (").append(it).append(')') }
            append('\n')
            w.optJSONObject("cast")?.let { cast ->
                if (cast.length() > 0) {
                    append("CHARACTERS:\n")
                    cast.keys().asSequence().take(10).forEach { append("- ").append(it).append(": ").append(cast.optString(it)).append('\n') }
                }
            }
            val hist = req.optJSONArray("history") ?: JSONArray()
            if (hist.length() > 0) {
                append("\nSTORY SO FAR (latest last):\n")
                for (i in maxOf(0, hist.length() - 4) until hist.length()) {
                    val t = hist.getJSONObject(i)
                    t.optString("action").takeIf { it.isNotBlank() }?.let { append("Player: ").append(it).append('\n') }
                    append(t.optString("narrative").take(1200)).append("\n\n")
                }
            }
            if (opening) append('\n').append(OPENING)
            else append("\nPLAYER ACTION: ").append(req.optString("action"))
            req.optString("note").takeIf { it.isNotBlank() }?.let {
                append("\nSTORYTELLER DIRECTION (make this happen): ").append(it)
            }
        }
        val sampling = JSONObject().put("temperature", 0.8).put("top_k", 40).put("penalty", 1.12)
        val raw = EaselLlm.chat(c, sys, user, maxTokens = 420, timeoutSec = 300, greedy = false, sampling = sampling)
            ?: throw IllegalStateException("The story AI did not answer. Try again.")
        val out = parse(raw)
        // the small helper sometimes forgets the picture line: ask for it on its own
        if (out.optString("picture").isBlank()) {
            pictureTags(c, out.optString("narrative"))?.let { out.put("picture", it) }
        }
        if (out.optJSONArray("choices")?.length() ?: 0 == 0) {
            out.put("choices", JSONArray(listOf("Look around carefully", "Talk to someone nearby", "Try something bold")))
        }
        out.put("raw_len", raw.length)
        return out
    }

    private fun pictureTags(c: Context, narrative: String): String? {
        if (narrative.isBlank()) return null
        val sys = "Turn the scene into one line of comma-separated visual tags for a picture: the place, the " +
            "people in view, what they do, main objects, time of day, light. Write \"the hero\" for \"you\". " +
            "Under 30 words. Output only the tags."
        return EaselLlm.chat(c, sys, narrative.take(1500), maxTokens = 70, timeoutSec = 120)
            ?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }
            ?.removePrefix("PICTURE:")?.trim()?.trim('"')
    }

    /** Splits the storyteller's answer into story, choices, picture tags, new characters and hero looks. */
    fun parse(raw: String): JSONObject {
        val story = StringBuilder()
        val choices = ArrayList<String>()
        var picture = ""
        var hero = ""
        val cast = JSONObject()
        var inChoices = false
        for (line0 in raw.lines()) {
            val line = line0.trim().trim('*').trim()
            val up = line.uppercase()
            when {
                up.startsWith("CHOICES") -> inChoices = true
                up.startsWith("PICTURE:") -> { picture = line.substringAfter(':').trim().trim('"'); inChoices = false }
                up.startsWith("HERO:") -> { hero = line.substringAfter(':').trim(); inChoices = false }
                up.startsWith("NEW:") -> {
                    val body = line.substringAfter(':')
                    val name = body.substringBefore('=').substringBefore(':').trim().trim('*')
                    val look = body.substringAfter('=', body.substringAfter(':', "")).trim()
                    if (name.isNotEmpty() && name.length < 30 && look.isNotEmpty()) cast.put(name, look.take(140))
                    inChoices = false
                }
                inChoices && Regex("^([0-9]+[.)]|[-•])\\s*").containsMatchIn(line) -> {
                    val ch = line.replace(Regex("^([0-9]+[.)]|[-•])\\s*"), "").trim()
                    if (ch.isNotEmpty() && choices.size < 4) choices.add(ch.take(90))
                }
                inChoices && line.isEmpty() -> Unit
                !inChoices -> if (picture.isEmpty() && choices.isEmpty()) story.append(line0).append('\n')
            }
        }
        val narrative = story.toString().trim().replace(Regex("\n{3,}"), "\n\n")
            .removePrefix("STORY:").trim()
        return JSONObject().put("narrative", narrative).put("choices", JSONArray(choices))
            .put("picture", picture).put("hero_look", hero).put("new_cast", cast)
    }

    // ------------------------------------------------------------------ the picture

    /** Builds the final picture prompt: style + scene tags with character names swapped for their looks. */
    fun buildPrompt(w: JSONObject, tags0: String): String {
        val style = STYLES[w.optString("style")] ?: STYLES.getValue("painted")
        var tags = tags0.replace(Regex("\\s+"), " ").trim().trimEnd('.')
        val looks = ArrayList<String>()
        val heroLook = w.optString("hero_look")
        if (heroLook.isNotBlank() && Regex("\\b(the hero|you|your)\\b", RegexOption.IGNORE_CASE).containsMatchIn(tags)) {
            tags = tags.replace(Regex("\\b(the hero|you)\\b", RegexOption.IGNORE_CASE), "a person")
            looks.add(heroLook)
        } else {
            tags = tags.replace(Regex("\\bthe hero\\b", RegexOption.IGNORE_CASE), "a person")
        }
        w.optJSONObject("cast")?.let { cast ->
            for (name in cast.keys()) {
                if (looks.size >= 3) break
                if (Regex("\\b${Regex.escape(name)}\\b", RegexOption.IGNORE_CASE).containsMatchIn(tags)) {
                    tags = tags.replace(Regex("\\b${Regex.escape(name)}\\b", RegexOption.IGNORE_CASE), "a person")
                    looks.add(cast.optString(name))
                }
            }
        }
        val scene = tags.split(' ').take(34).joinToString(" ")
        val people = looks.joinToString(", ") { it.split(' ').take(14).joinToString(" ").trimEnd(',', '.') }
        return listOf(style, scene, people, "highly detailed").filter { it.isNotBlank() }.joinToString(", ")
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
        cancelled = false
        val w = req.getJSONObject("world")
        val tags = req.optString("tags").ifBlank { throw IllegalArgumentException("no scene to paint") }
        val prompt0 = buildPrompt(w, tags)
        val (width, height) = when (w.optString("shape")) {
            "square" -> 512 to 512
            "tall" -> 512 to 768
            else -> 768 to 512
        }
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
        val fixed = w.optString("model").takeIf { id -> models.any { it.first == id } }
        val pool = if (fixed != null) models.filter { it.first == fixed } else models
        val plan = EaselCards.plan(c, prompt0, pool, serving, LoraLibrary.names(c).filter { !it.lowercase().contains("lcm") }, 20, 7f, "dpm_karras")
            ?: throw IllegalStateException("Easel could not plan the picture.")
        var prompt = prompt0
        if (plan.triggers.isNotEmpty()) prompt += ", " + plan.triggers.take(3).joinToString(", ")
        val loras = JSONArray()
        plan.loras.forEach { (n, wt) -> loras.put(JSONObject().put("name", n).put("weight", wt.toDouble())) }
        var steps = plan.steps; var cfg = plan.cfg; var sch = plan.scheduler
        val fast = w.optBoolean("fast", true) && LoraLibrary.resolve(c, "lcm_lora") != null
        if (fast) {
            loras.put(JSONObject().put("name", "lcm_lora").put("weight", 1.0))
            steps = 8; cfg = 1.5f; sch = "lcm"
        }
        val baseSeed = w.optLong("seed", 1234L)
        val seed = if (req.optBoolean("redo")) (Math.random() * 2e9).toLong() else baseSeed + req.optInt("turn") * 7919L

        val started = System.currentTimeMillis()
        val img: Bitmap = EaselEngine.use(EaselEngine.STORIES) {
            progress("Loading ${plan.modelName}")
            EaselImport.heavy.withLock { ensureModel(plan.modelId, width, height) }
            if (cancelled) throw IllegalStateException("cancelled")
            val loraReq = if (loras.length() > 0) LoraLibrary.requestJsonFor(c, loras) else null
            fun request(p: String, s: Long) = JSONObject()
                .put("prompt", p).put("negative_prompt", NEGATIVE)
                .put("steps", steps).put("cfg", cfg.toDouble()).put("scheduler", sch)
                .put("width", width).put("height", height).put("use_opencl", true)
                .put("denoise_strength", 0.55).put("output_format", "png").put("preview_format", "jpeg")
                .put("show_diffusion_process", false).put("seed", s)
                .apply { loraReq?.let { put("loras", it) } }
            var img = EaselTools.decodeB64(generate(request(prompt, seed), "Painting", progress).getString("image"))
            // Face fix: repaint small faces at full size (any picture shape).
            if (plan.faceFix && w.optString("style") != "anime") {
                for (f in EaselTools.findFaces(img).take(2)) {
                    if (cancelled) break
                    val box = EaselTools.faceBoxAspect(f, img.width, img.height)
                    if (box.width() > img.width * 0.6f) continue
                    progress("Fixing a face")
                    val crop = Bitmap.createScaledBitmap(EaselTools.crop(img, box), width, height, true)
                    val fixed2 = EaselTools.decodeB64(
                        generate(request("$prompt, detailed face, sharp eyes", seed).put("image", EaselTools.pngB64(crop))
                            .put("denoise_strength", 0.45), "Face", progress).getString("image"),
                    )
                    img = EaselTools.pasteFace(img, fixed2, box)
                }
            }
            img
        }
        val name = req.optString("file").ifBlank { "pic_${System.currentTimeMillis()}" }.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".jpg"
        val out = File(picsDir(c), name)
        FileOutputStream(out).use { img.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        return JSONObject().put("file", name).put("model", plan.modelId).put("model_name", plan.modelName)
            .put("seed", seed).put("prompt", prompt).put("seconds", (System.currentTimeMillis() - started) / 1000)
            .put("why", JSONArray(plan.why)).put("fast", fast)
    }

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
