package io.github.xororz.localdream.data

import android.content.Context
import io.github.xororz.localdream.service.BackendService
import io.github.xororz.localdream.service.EaselDiag
import io.github.xororz.localdream.service.EaselTools
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * 2.36: "Manage everything": every log, setting and file Easel keeps, to look at, change or clear.
 * Settings are read from the settings files themselves, so a new setting shows up here without extra work.
 */
object EaselManage {
    // ---------------------------------------------------------------- logs
    class LogItem(val name: String, val about: String, val text: String, val clear: () -> Unit)

    private fun tail(f: File, max: Int = 40_000): String = runCatching {
        if (!f.exists()) "" else java.io.RandomAccessFile(f, "r").use { r -> val from = maxOf(0L, r.length() - max); r.seek(from); ByteArray((r.length() - from).toInt()).also { r.readFully(it) }.decodeToString() }
    }.getOrDefault("")

    fun logs(c: Context): List<LogItem> {
        val crash = File(c.filesDir, "easel_crash.txt"); val llm = File(c.cacheDir, "easel_llm.log"); val jobs = File(c.filesDir, "story_jobs")
        val last = EaselDiag.engineLogFile(c)
        return listOf(
            LogItem("Picture engine", "What the painter did since Easel started", BackendService.engineLog(200).joinToString("\n")) { BackendService.clearLogs() },
            LogItem("Picture engine, before the last restart", "Kept on the phone so a crash can be read later", tail(last)) { last.delete() },
            LogItem("LoRA merging", "The last LoRA merges and their times", BackendService.loraLog().joinToString("\n")) { BackendService.clearLoraLog() },
            LogItem("Edits", "What each edit was understood as, and who found the thing", EaselTools.EditLog.all().joinToString("\n")) { EaselTools.EditLog.clear() },
            LogItem("Engine stops", "When and how the painter ended", lines(EaselDiag.engineExits(c))) { EaselDiag.clearEngineExits(c) },
            LogItem("App stops (Android)", "Android's own list of why Easel was closed. Android keeps it; Clear hides the entries up to now", lines(EaselDiag.exitHistory(c, 10))) { EaselDiag.hideExitsUntilNow(c) },
            LogItem("Last crash", "", tail(crash)) { crash.delete() },
            LogItem("Story AI", "Output of the AI on the phone", tail(llm)) { runCatching { llm.writeText("") } },
            LogItem("Finished story jobs", "Results kept until the story has read them", jobs.listFiles().orEmpty().sortedBy { it.lastModified() }.joinToString("\n") { "${it.name}  ${it.length() / 1000} KB" }) {
                // a job that still runs has its result in memory; files older than an hour are done or dead
                jobs.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 3_600_000 }?.forEach { it.delete() } },
        )
    }
    private fun lines(a: JSONArray) = (0 until a.length()).joinToString("\n") { a.optJSONObject(it)?.let { o -> o.keys().asSequence().filter { k -> k != "trace" }.joinToString("  ") { k -> "$k: ${o.opt(k)}" } } ?: a.optString(it) }
    fun clearAllLogs(c: Context) = logs(c).forEach { l -> runCatching { l.clear() } }

    // ---------------------------------------------------------------- settings
    /** Friendly names; a settings file without one is shown by its own name. */
    private val TITLES = mapOf(
        "easel_flags" to "Painting rules", "easel_home" to "Easel (general, home server, connection)", "easel_styles" to "Styles", "easel_keys" to "Download site keys",
        "easel_prompt_history" to "Prompt history", "easel_diag" to "Diagnostics", "easel_engine" to "Engine choices", "easel_lora_base" to "LoRA types", "easel_story_facts" to "Story facts",
        "app_prefs" to "App settings", "brush_prefs" to "Brush", "inpaint_prefs" to "Inpaint", "upscaler_prefs" to "Upscaler", "model_storage" to "Where models are kept")
    /** Not editable by hand: a wrong value hides every model or breaks a running move. It has its own switch in Settings. */
    private val LOCKED = setOf("model_storage")
    class Store(val file: String, val title: String, val count: Int, val locked: Boolean)

    fun stores(c: Context): List<Store> = File(c.dataDir, "shared_prefs").listFiles().orEmpty().filter { it.name.endsWith(".xml") }.map { it.name.removeSuffix(".xml") }
        .filter { !it.startsWith("WebView") && !it.startsWith("com.google") && !it.startsWith("androidx") }
        .map { n -> Store(n, TITLES[n] ?: if (n.startsWith("easel_studio_")) "Create settings: ${n.removePrefix("easel_studio_")}" else n, prefs(c, n).all.size, n in LOCKED) }
        .filter { it.count > 0 }.sortedWith(compareBy({ it.file !in TITLES }, { it.title }))
    private fun prefs(c: Context, n: String) = c.getSharedPreferences(n, Context.MODE_PRIVATE)
    fun values(c: Context, store: String): List<Pair<String, Any?>> = prefs(c, store).all.entries.sortedBy { it.key }.map { it.key to it.value }

    private val SECRET = Regex("(key|token|secret|password|civitai|relay_url)", RegexOption.IGNORE_CASE)
    fun secret(store: String, key: String) = store == "easel_keys" || SECRET.containsMatchIn(key)
    fun typeName(v: Any?) = when (v) { is Boolean -> "on / off"; is Int, is Long -> "whole number"; is Float -> "number"; is Set<*> -> "list, one per line"; else -> "text" }
    fun show(v: Any?): String = if (v is Set<*>) v.joinToString("\n") else v?.toString().orEmpty()

    /** Turns typed text into the same type as the old value. Null = it does not fit. */
    fun parse(old: Any?, text: String): Any? = when (old) {
        is Boolean -> when (text.trim().lowercase()) { "true", "on", "yes", "1" -> true; "false", "off", "no", "0" -> false; else -> null }
        is Int -> text.trim().toIntOrNull(); is Long -> text.trim().toLongOrNull(); is Float -> text.trim().replace(',', '.').toFloatOrNull()?.takeIf { it.isFinite() }
        is Set<*> -> text.lines().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        else -> {
            // text that was JSON must stay JSON, or the list behind it (styles, history) is lost
            val was = old?.toString()?.trim().orEmpty()
            when { was.startsWith("{") && was.length > 1 -> text.takeIf { runCatching { JSONObject(it) }.isSuccess }; was.startsWith("[") -> text.takeIf { runCatching { JSONArray(it) }.isSuccess }; else -> text }
        }
    }
    @Suppress("UNCHECKED_CAST")
    private fun android.content.SharedPreferences.Editor.putAny(k: String, v: Any?) = when (v) {
        is Boolean -> putBoolean(k, v); is Int -> putInt(k, v); is Long -> putLong(k, v); is Float -> putFloat(k, v); is Set<*> -> putStringSet(k, v as Set<String>); null -> remove(k); else -> putString(k, v.toString())
    }
    fun put(c: Context, store: String, key: String, v: Any?) { if (store in LOCKED) return
        if (store == "easel_keys" && key == "civitai") EaselKeys.saveCivitai(c, v?.toString().orEmpty()) else prefs(c, store).edit().putAny(key, v).commit()
        reload(c) }
    fun clearStore(c: Context, store: String) { if (store in LOCKED) return
        if (store == "easel_keys") EaselKeys.saveCivitai(c, "")
        prefs(c, store).edit().clear().commit(); reload(c) }
    private fun reload(c: Context) { EaselFlags.load(c); EaselKeys.load(c); EaselHome.forget() }

    // ---------------------------------------------------------------- files
    fun roots(c: Context): List<Pair<String, File>> {
        val pub = ModelStorage.rootFor(c, ModelStorage.Location.DOWNLOADS)
        return listOfNotNull("Easel (private)" to c.dataDir, c.getExternalFilesDir(null)?.let { "Easel (shared)" to it }, if (pub.exists()) "Downloads/${pub.name}" to pub else null)
    }
    fun isText(f: File): Boolean {
        if (!f.isFile || f.length() > 400_000) return false
        if (f.length() == 0L || f.extension.lowercase() in setOf("json", "txt", "log", "tsv", "csv", "md")) return true
        val b = ByteArray(512); val n = f.inputStream().use { it.read(b) }
        return (0 until maxOf(0, n)).none { b[it].toInt() == 0 }
    }
    /** Why a file cannot be deleted now, or null. */
    fun blocked(c: Context, f: File): String? {
        val p = f.absolutePath; val base = c.dataDir.absolutePath
        if (roots(c).any { it.second.absolutePath == p } || p == "$base/files" || p == "$base/shared_prefs" || p == "$base/databases") return "This folder is Easel itself. Open it and delete what is inside."
        if (p.startsWith("$base/shared_prefs")) return "Use the Settings tab for this: Easel would write the old file again."
        if (p.endsWith("/lib") || "/runtime_libs" in p) return "Easel needs this to run."
        val r = ModelStorage.root(c).absolutePath
        if (ModelStorage.isBusy() && listOf("models", "loras", "lora_work", "embeddings", "temp_downloads").any { p.startsWith("$r/$it") }) return "The picture engine is using these files. Stop it first (button at the top)."
        return null
    }
    fun checkText(f: File, text: String): Boolean = when {
        f.extension.lowercase() != "json" || text.isBlank() -> true
        text.trim().startsWith("[") -> runCatching { JSONArray(text) }.isSuccess
        else -> runCatching { JSONObject(text) }.isSuccess
    }

    // ---------------------------------------------------------------- save / load my setup
    private val SETUP_FILES = listOf("easel_cards.json", "easel_subjects.json", "easel_learn.json")
    private val NOT_SAVED = setOf("model_storage", "easel_diag")
    /** Settings, styles, cards and word lists as one text. Keys and passwords are left out. */
    fun exportSetup(c: Context): String {
        val p = JSONObject()
        for (s in stores(c)) if (s.file !in NOT_SAVED) {
            val o = JSONObject()
            for ((k, v) in values(c, s.file)) if (!secret(s.file, k)) o.put(k, JSONObject().put("t", tag(v)).put("v", if (v is Set<*>) JSONArray(v.toList()) else v))
            if (o.length() > 0) p.put(s.file, o)
        }
        val f = JSONObject()
        for (n in SETUP_FILES) File(c.filesDir, n).takeIf { it.exists() }?.let { f.put(n, it.readText()) }
        return JSONObject().put("easel_setup", 1).put("prefs", p).put("files", f).toString(1)
    }
    private fun tag(v: Any?) = when (v) { is Boolean -> "b"; is Int -> "i"; is Long -> "l"; is Float -> "f"; is Set<*> -> "s"; else -> "t" }
    fun fromTag(t: String, o: JSONObject): Any? = when (t) { "b" -> o.getBoolean("v"); "i" -> o.getInt("v"); "l" -> o.getLong("v"); "f" -> o.getDouble("v").toFloat()
        "s" -> o.getJSONArray("v").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }; else -> o.optString("v") }

    /** Styles are added to the ones that are there; other settings replace the same setting. Returns what was loaded. */
    fun importSetup(c: Context, text: String): String {
        val o = JSONObject(text)
        require(o.has("easel_setup")) { "This is not an Easel setup file" }
        var n = 0; var st = 0
        val p = o.optJSONObject("prefs") ?: JSONObject()
        for (s in p.keys()) { if (s in NOT_SAVED || s == "easel_keys") continue
            val m = p.getJSONObject(s); val e = prefs(c, s).edit()
            for (k in m.keys()) { val v = fromTag(m.getJSONObject(k).optString("t"), m.getJSONObject(k))
                if (s == "easel_styles" && k == "styles") { val all = EaselStyles.all(c); val add = JSONObject(v.toString()); for (x in add.keys()) { all.put(x, add.get(x)); st++ }; e.putString("styles", all.toString()) }
                else { e.putAny(k, v); n++ } }
            e.commit()
        }
        val f = o.optJSONObject("files") ?: JSONObject()
        val got = SETUP_FILES.filter { f.has(it) }.onEach { name ->
            val file = File(c.filesDir, name); val add = JSONObject(f.getString(name))
            val now = runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject()); for (x in add.keys()) now.put(x, add.get(x)); file.writeText(now.toString(1)) }
        reload(c)
        return "Loaded $st styles, $n settings" + (if ("easel_cards.json" in got) " and the model and LoRA cards" else "")
    }
}
