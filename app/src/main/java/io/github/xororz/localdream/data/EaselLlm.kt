package io.github.xororz.localdream.data

import android.content.Context
import android.util.Log
import io.github.xororz.localdream.service.EaselImport
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Easel offline AI prompt enhancer: a small instruction LLM (Qwen2.5 0.5B,
 * MNN format, ~540 MB) run by the bundled libeasel_llm.so executable.
 * It only rewrites when the user has the enhancer switched on.
 */
object EaselLlm {
    private const val TAG = "EaselLlm"
    // Qwen2.5 1.5B Instruct, MNN export that matches the bundled MNN 3.6.1 engine.
    private const val REPO = "https://huggingface.co/taobao-mnn/Qwen2.5-1.5B-Instruct-MNN/resolve/4ed860971cc9268355e31e26e6034e2d28e3dc7a/"
    private val FILES = listOf("config.json", "llm_config.json", "llm.mnn", "tokenizer.txt", "llm.mnn.weight")
    const val SIZE_MB = 875

    private const val SYSTEM = "You improve prompts for the Stable Diffusion 1.5 image model. Rewrite the user's " +
        "prompt as one line of short comma-separated keyword tags, most important first, at most 40 words. Keep " +
        "every subject and detail the user wrote. Never add a new subject, person, animal, object, clothing or " +
        "story. Never change the framing or how much of the subject is shown: no portrait, close-up, " +
        "headshot, full body, bokeh or depth of field unless the user wrote it. Only add quality, lighting, " +
        "color and art-medium words. Output only the tags.\n\n" +
        "Example input: a red fox in a forest\n" +
        "Example output: red fox, forest, detailed fur, soft natural light, sharp focus, high quality"

    /** Words an added tag may use (besides the user's own words). Anything else is cut. */
    private val ALLOWED = (
        "masterpiece best quality high highly detailed detail details intricate sharp focus crisp clean 4k 8k hd uhd " +
            "resolution professional award winning beautiful stunning elegant aesthetic " +
            "light lighting lit soft hard warm cool cold natural dramatic cinematic volumetric rim back golden hour " +
            "sunlight moonlight ambient studio glow glowing bright dim low-light low key high-key contrast shadows " +
            "shadow highlights highlight vibrant vivid saturated muted pastel colors colorful color palette tones " +
            "mood moody atmosphere atmospheric serene peaceful calm cozy epic " +
            // No framing words (portrait, close-up, 85mm, bokeh, depth of field, full body...):
            // they change how much of a person shows. The user's own words still pass.
            "focus dslr photo photograph " +
            "photography photorealistic realistic hyperrealistic texture textures textured " +
            "illustration painting painted oil watercolor digital art artwork concept render rendered 3d octane unreal " +
            "engine clay flat vector minimal minimalist simple style stylized anime cartoon icon game ui sticker " +
            "line lines lineart outline bold smooth glossy matte polished isometric pixel trending artstation " +
            "of and with the a in on at by"
        ).split(' ').toSet()

    private val WEAK = setOf("of", "and", "with", "the", "a", "in", "on", "at", "by", "camera", "style", "view", "shot", "art")

    /**
     * Keeps every user tag, then adds only model tags made of allowed words or
     * the user's own words. This enforces "add nothing I didn't ask for".
     */
    fun guard(original: String, enhanced: String): String {
        val userTags = original.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val userWords = original.lowercase().split(Regex("[^a-z0-9-]+")).filter { it.isNotEmpty() }.toSet()
        val seen = userTags.map { it.lowercase() }.toMutableSet()
        val extra = ArrayList<String>()
        for (raw in enhanced.split(',', '\t', ';')) {
            val t = raw.trim().trim('.', '"').lowercase()
            if (t.isEmpty() || t.length > 40 || !seen.add(t)) continue
            val words = t.split(Regex("[^a-z0-9-]+")).filter { it.isNotEmpty() }
            if (words.isEmpty()) continue
            val adds = words.any { it in ALLOWED && it !in userWords && it !in WEAK }
            if (adds && words.all { it in ALLOWED || it in userWords }) extra.add(t)
            if (extra.size >= 10) break
        }
        return (userTags + extra).joinToString(", ")
    }

    fun dir(c: Context) = File(c.filesDir, "easel/llm")
    fun installed(c: Context) = FILES.all { File(dir(c), it).let { f -> f.exists() && f.length() > 0 } } || smartInstalled(c) || bigInstalled(c)

    // ---- Smart helper: Qwen2.5 3B Instruct (MNN, same format the engine reads). Better plans, ~2.4 GB.
    // pinned: the newer refreshed exports need MNN 3.6.2; the bundled engine is 3.6.1
    // 1.55: the story AI tiers are now the unrestricted (abliterated) Qwen 2.5 builds, exported with MNN 3.2.1 like the old ones.
    // The old standard builds stay on disk in "easel/llm3b" and "easel/llm7b" until the user removes them in Storage; they are no longer used.
    private const val REPO3 = "https://huggingface.co/aibroapp/Josiefied-Qwen2.5-3B-Instruct-abliterated-v1-MNN-plus/resolve/1e3fb81fff6a5bb124a1c2c5db3da5f7accc0089/"
    private val FILES3 = listOf("config.json", "llm_config.json", "llm.mnn", "llm.mnn.json", "tokenizer.txt", "llm.mnn.weight")   // this build has no separate embeddings file
    const val SMART_MB = 2200
    fun dir3(c: Context) = File(c.filesDir, "easel/llm3u")
    fun legacyDir3(c: Context) = File(c.filesDir, "easel/llm3b")
    fun smartInstalled(c: Context) = FILES3.all { File(dir3(c), it).let { f -> f.exists() && f.length() > 0 } }
    fun fastInstalled(c: Context) = FILES.all { File(dir(c), it).let { f -> f.exists() && f.length() > 0 } }
    /** Downloads the smart helper. progress: 0..100 */
    fun downloadSmart(c: Context, progress: (Int) -> Unit) {
        val d = dir3(c).apply { mkdirs() }
        FILES3.forEachIndexed { i, f ->
            val target = File(d, f)
            if (!target.exists() || target.length() == 0L) EaselImport.download(REPO3 + f, target) { mb ->
                if (f == "llm.mnn.weight") progress((10 + mb * 89 / 1990).toInt().coerceAtMost(99))
            }
            progress(((i + 1) * 100) / FILES3.size)
        }
    }
    /** Who answered the last chat request: "home server", "phone", … (shown to the user so nothing is hidden). */
    @Volatile var lastBy: String = ""
    /** A language model can be used: the phone has one, or the home server is switched on. */
    fun ready(c: Context) = installed(c) || EaselHome.enabled(c)

    fun deleteSmart(c: Context) = dir3(c).deleteRecursively()

    // ---- Big story AI: Qwen2.5 7B Instruct (MNN, 2024 export = same format as the 3B). Best writing, ~5.1 GB, slow.
    private const val REPO7 = "https://huggingface.co/aibroapp/Josiefied-Qwen2.5-7B-Instruct-abliterated-v2-MNN-plus/resolve/1a0c50a51e74a30537db9c8b120b058a6dacb8e9/"
    private val FILES7 = listOf("config.json", "llm_config.json", "llm.mnn", "llm.mnn.json", "tokenizer.txt", "embeddings_bf16.bin", "llm.mnn.weight")
    const val BIG_MB = 5500
    fun dir7(c: Context) = File(c.filesDir, "easel/llm7u")
    fun legacyDir7(c: Context) = File(c.filesDir, "easel/llm7b")
    fun bigInstalled(c: Context) = FILES7.all { File(dir7(c), it).let { f -> f.exists() && f.length() > 0 } }
    /** Downloads the big story AI. progress: 0..100 */
    fun downloadBig(c: Context, progress: (Int) -> Unit) {
        val d = dir7(c).apply { mkdirs() }
        FILES7.forEachIndexed { i, f ->
            val target = File(d, f)
            if (!target.exists() || target.length() == 0L) EaselImport.download(REPO7 + f, target) { mb ->
                if (f == "llm.mnn.weight") progress((25 + mb * 74 / 4216).toInt().coerceAtMost(99))
                else if (f == "embeddings_bf16.bin") progress((2 + mb * 23 / 1090).toInt().coerceAtMost(25))
            }
            progress(((i + 1) * 100) / FILES7.size)
        }
    }
    fun deleteBig(c: Context) = dir7(c).deleteRecursively()

    /** Story AI sizes: "fast" 1.5B, "smart" 3B, "big" 7B. Picks the asked one if installed, else the best installed. */
    fun tierDir(c: Context, tier: String?): File? = when {
        tier == "big" && bigInstalled(c) -> dir7(c)
        tier == "smart" && smartInstalled(c) -> dir3(c)
        tier == "fast" && fastInstalled(c) -> dir(c)
        bigInstalled(c) && tier == "best" -> dir7(c)
        smartInstalled(c) -> dir3(c)
        fastInstalled(c) -> dir(c)
        bigInstalled(c) -> dir7(c)
        else -> null
    }
    /** The folder of the best installed helper (smart first). */
    private fun bestDir(c: Context): File = tierDir(c, "helper") ?: dir(c)

    private fun prefs(c: Context) = c.getSharedPreferences("easel_styles", Context.MODE_PRIVATE)
    fun enabled(c: Context) = prefs(c).getBoolean("ai_enhance", false)
    fun setEnabled(c: Context, on: Boolean) = prefs(c).edit().putBoolean("ai_enhance", on).apply()

    /** Downloads the model files (user-started). progress: 0..100 */
    fun download(c: Context, progress: (Int) -> Unit) {
        val d = dir(c).apply { mkdirs() }
        FILES.forEachIndexed { i, f ->
            val target = File(d, f)
            if (!target.exists() || target.length() == 0L) EaselImport.download(REPO + f, target)
            progress(((i + 1) * 100) / FILES.size)
        }
    }

    fun delete(c: Context) = dir(c).deleteRecursively()

    /** Runs the model once with any system prompt; returns its raw text, or null when unavailable. */
    /** The MNN runtime prints CPU and device info on stdout; it is not part of the answer. */
    private val NOISE = Regex("^\\s*(The device supports|CPU Group:|\\(last_midr|cpuinfo|CPUINFO_|load .*\\.mnn|Can't open|\\[?MNN|Use backend|mmap|Load Cache)|_getInfoArm|CPUINFO_ARM_MIDR", RegexOption.IGNORE_CASE)
    fun isEngineNoise(line: String) = NOISE.containsMatchIn(line)

    fun chat(c: Context, system: String, user: String, maxTokens: Int = 200, timeoutSec: Long = 180, greedy: Boolean = true,
             sampling: JSONObject? = null, tier: String? = null, slot: Int = 1, onText: ((String) -> Unit)? = null): String? {
        if (user.isBlank()) return null
        // 1.56: the home server (the user's computer) first; the phone's own model is the fallback
        // 1.83: the home server is the default. The phone's own model is used only when the home server is not detected.
        // A server that is there but fails to answer is an error to show, not a reason to change models silently.
        // 1.87: a home server that is there but too busy to answer in time is skipped for 15 minutes; the phone's model
        // (or, without one, the simple rule reader) does the job meanwhile, and the message says so.
        var why = ""
        if (EaselHome.enabled(c)) {
            if (EaselHome.busy()) why = "home server too busy, skipped for ${EaselHome.busyMinutesLeft()} more minutes"
            else if (EaselHome.detect(c)) {
                EaselHome.chat(c, system, user, maxTokens, timeoutSec, greedy, sampling, slot, onText)?.let { lastBy = "home server"; return it }
                if (!EaselHome.busy()) { lastBy = "nobody (the home server is there but gave no answer)"; return null }
                why = "home server too busy, skipped for ${EaselHome.busyMinutesLeft()} minutes"
            } else why = "home server not detected"
            if (!installed(c)) { lastBy = "nobody ($why, and the phone has no language model)"; return null }
        }
        if (!installed(c)) return null
        lastBy = if (why.isNotEmpty()) "phone ($why)" else "phone"
        val exe = File(c.applicationInfo.nativeLibraryDir, "libeasel_llm.so")
        if (!exe.exists()) return null
        // the Easel helpers (prompt help, Ask Easel) keep using the fast/smart one; Stories asks for a tier
        val d = tierDir(c, tier ?: "helper") ?: run {
            lastBy = "nobody (" + (why.ifEmpty { "home server off" }) + ", and the big story AI is not on the phone)"; return null }
        return try {
            val p = ProcessBuilder(exe.absolutePath, File(d, "config.json").absolutePath)
                .directory(d)
                .redirectError(File(c.cacheDir, "easel_llm.log"))
                .start()
            val req = JSONObject().put("system", system).put("user", user).put("max_tokens", maxTokens)
            // plans want the single most likely answer: no word penalty (JSON repeats its keys)
            if (greedy) req.put("penalty", 1.0).put("top_k", 1).put("temperature", 0.0)
            // story writing wants some variety: the caller gives its own sampling
            sampling?.keys()?.forEach { k -> req.put(k, sampling.get(k)) }
            // the 3B helper reads its weights from storage instead of copying them into memory, so the picture model can stay loaded
            if (d == dir3(c) || d == dir7(c)) req.put("use_mmap", true)
            p.outputStream.use { it.write(req.toString().toByteArray()) }
            // watchdog: reading blocks until the helper exits, so stop it if it runs past the time limit
            val killer = Thread { try { Thread.sleep(timeoutSec * 1000); if (p.isAlive) p.destroyForcibly() } catch (_: InterruptedException) {} }
            killer.isDaemon = true; killer.start()
            val out = p.inputStream.bufferedReader().readText()
            killer.interrupt()
            if (!p.waitFor(5, TimeUnit.SECONDS) || p.exitValue() != 0 && out.isBlank()) { p.destroyForcibly(); return null }
            out.replace(Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL), "")
                .lineSequence().filter { !isEngineNoise(it) }.joinToString("\n").trim()
        } catch (e: Exception) {
            Log.w(TAG, "chat failed", e); null
        }
    }

    /** Returns the rewritten prompt, or null if the enhancer is unavailable or fails. */
    fun enhance(c: Context, prompt: String, timeoutSec: Long = 90): String? {
        if (!installed(c) || prompt.isBlank()) return null
        val exe = File(c.applicationInfo.nativeLibraryDir, "libeasel_llm.so")
        if (!exe.exists()) return null
        return try {
            val p = ProcessBuilder(exe.absolutePath, File(bestDir(c), "config.json").absolutePath)
                .directory(bestDir(c))
                .redirectError(File(c.cacheDir, "easel_llm.log"))
                .start()
            p.outputStream.use {
                it.write(JSONObject().put("system", SYSTEM).put("user", prompt).put("max_tokens", 110).toString().toByteArray())
            }
            val out = p.inputStream.bufferedReader().readText()
            if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                return null
            }
            clean(out).takeIf { it.length >= 3 }?.let { guard(prompt, it) }
        } catch (e: Exception) {
            Log.w(TAG, "enhance failed", e)
            null
        }
    }

    private fun clean(s: String): String =
        s.replace(Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL), "")
            .lineSequence().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("The device supports") }
            .firstOrNull().orEmpty()
            .removePrefix("Prompt:").removePrefix("Tags:").trim().trim('"')
}
