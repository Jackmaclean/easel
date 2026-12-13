package io.github.xororz.localdream.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.documentfile.provider.DocumentFile
import io.github.xororz.localdream.R
import io.github.xororz.localdream.data.LoraLibrary
import io.github.xororz.localdream.data.Model
import io.github.xororz.localdream.ui.screens.convertCustomModel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Easel: getting models and LoRAs into the app without the import screens.
 *  - Watch folder: the user picks a folder once; files in its "models" and
 *    "loras" subfolders are imported automatically.
 *  - Downloads (for Claude's install requests, after the user approves).
 */
object EaselImport {
    private const val TAG = "EaselImport"
    const val PREFS = "easel_import"
    const val KEY_TREE = "watch_tree"
    private const val KEY_DONE = "watch_done"
    private const val CHANNEL = "easel_import"

    /** Only one heavy import (model conversion) at a time. */
    val heavy = Mutex()

    /** Live import list for the UI: queued, importing (with step text), failed. */
    data class ImportItem(val id: String, val state: String, val message: String, val startedAt: Long = 0L)
    private val _imports = kotlinx.coroutines.flow.MutableStateFlow<List<ImportItem>>(emptyList())
    val imports: kotlinx.coroutines.flow.StateFlow<List<ImportItem>> = _imports

    private fun upsert(item: ImportItem) {
        _imports.value = _imports.value.filter { it.id != item.id } + item
    }
    private fun remove(id: String) { _imports.value = _imports.value.filter { it.id != id } }
    fun dismissFailed() { _imports.value = _imports.value.filter { it.state != "failed" } }
    private val bg = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO + kotlinx.coroutines.SupervisorJob())

    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.MINUTES)
        .followRedirects(true)
        .build()

    fun modelIdFor(name: String) = name.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9_-]"), "")

    fun modelExists(context: Context, id: String) =
        File(File(Model.getModelsDir(context), id), "finished").exists()

    private fun notify(context: Context, id: Int, title: String, text: String, ongoing: Boolean = false) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Easel imports", NotificationManager.IMPORTANCE_LOW))
        nm.notify(
            id,
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(text)
                .setOngoing(ongoing)
                .setOnlyAlertOnce(true)
                .build(),
        )
    }

    /** Header keys of a .safetensors file (empty when unreadable). */
    fun headerKeys(context: Context, uri: Uri): List<String> = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val lenBytes = ByteArray(8)
            if (input.read(lenBytes) != 8) return@use emptyList<String>()
            var n = 0L
            for (i in 7 downTo 0) n = (n shl 8) or (lenBytes[i].toLong() and 0xFF)
            if (n <= 0 || n > 100_000_000) return@use emptyList<String>()
            val hb = ByteArray(n.toInt()); var off = 0
            while (off < hb.size) { val r = input.read(hb, off, hb.size - off); if (r < 0) break; off += r }
            org.json.JSONObject(String(hb, 0, off)).keys().asSequence().toList()
        } ?: emptyList()
    }.getOrDefault(emptyList())

    /** Converts a .safetensors checkpoint (SD 1.5, or SDXL through EaselSdxlImport) into an Easel model. */
    suspend fun convertModel(context: Context, name: String, uri: Uri, clipSkip: Int = 1): Result<String> {
        val id = modelIdFor(name)
        if (modelExists(context, id)) return Result.success(id)
        val nid = 5000 + (id.hashCode() and 0xFFF)
        val t0 = System.currentTimeMillis()
        if (EaselSdxlImport.isSdxl(headerKeys(context, uri))) {
            upsert(ImportItem(id, "importing", "Starting SDXL import…", t0))
            notify(context, nid, "Importing SDXL model $id", "Starting…", ongoing = true)
            val file = if (uri.scheme == "file") uri.path?.let { java.io.File(it) } else null
            val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                EaselSdxlImport.convert(context, id, file, if (file == null) uri else null) { msg ->
                    upsert(ImportItem(id, "importing", msg.take(90), t0))
                    notify(context, nid, "Importing SDXL model $id", msg.take(80), ongoing = true)
                }
            }
            notify(context, nid, if (r.isSuccess) "SDXL model $id ready" else "SDXL model $id failed", r.exceptionOrNull()?.message ?: "Imported")
            if (r.isSuccess) remove(id) else upsert(ImportItem(id, "failed", r.exceptionOrNull()?.message ?: "failed", t0))
            return r
        }
        upsert(ImportItem(id, "importing", "Starting…", t0))
        notify(context, nid, "Importing model $id", "Starting…", ongoing = true)
        var r: Result<String> = Result.failure(Exception("conversion gave no result"))
        try {
            convertCustomModel(
                context = context,
                modelName = id,
                fileUri = uri,
                clipSkip = clipSkip,
                loraFiles = emptyList(),
                onProgress = { msg ->
                    upsert(ImportItem(id, "importing", msg.take(90), t0))
                    notify(context, nid, "Importing model $id", msg.take(80), ongoing = true)
                },
                onStart = {},
                onSuccess = { r = Result.success(id) },
                onError = { e -> r = Result.failure(Exception(e)) },
            )
        } catch (e: Exception) {
            r = Result.failure(e)
        }
        notify(
            context, nid,
            if (r.isSuccess) "Model $id ready" else "Model $id failed",
            r.exceptionOrNull()?.message ?: "Imported",
        )
        if (r.isSuccess) remove(id) else upsert(ImportItem(id, "failed", r.exceptionOrNull()?.message ?: "failed", t0))
        return r
    }

    /** Downloads a URL to a file (no size limit). Calls progress with MB done. */
    fun download(url: String, target: File, progress: (Long) -> Unit = {}) {
        val rb = Request.Builder().url(url).header("User-Agent", "Easel/0.4")
        // Civitai: some files need a login. The user's own API key (Stories Settings) is sent to civitai.com only.
        val civitai = runCatching { java.net.URI(url).host.orEmpty().let { it == "civitai.com" || it.endsWith(".civitai.com") } }.getOrDefault(false)
        if (civitai && io.github.xororz.localdream.data.EaselKeys.civitai.isNotEmpty()) rb.header("Authorization", "Bearer " + io.github.xororz.localdream.data.EaselKeys.civitai)
        http.newCall(rb.get().build()).execute().use { r ->
            if (r.code == 401 && civitai) throw IllegalStateException(if (io.github.xororz.localdream.data.EaselKeys.civitai.isEmpty()) "download failed: HTTP 401 (this Civitai file needs a login: add your Civitai API key in Easel Stories > Settings)" else "download failed: HTTP 401 (Civitai refused the saved API key)")
            if (!r.isSuccessful) throw IllegalStateException("download failed: HTTP ${r.code}")
            val body = r.body ?: throw IllegalStateException("empty download")
            val ct = r.header("Content-Type") ?: ""
            if (ct.startsWith("text/html")) throw IllegalStateException("link returned a web page, not a file (login or API key needed?)")
            target.parentFile?.mkdirs()
            val tmp = File(target.path + ".part" + System.nanoTime())  // own temp file, so a repeated download never clashes
            body.byteStream().use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(1 shl 16)
                    var total = 0L
                    var last = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        total += n
                        if (total - last > 25_000_000) { last = total; progress(total / 1_000_000) }
                    }
                }
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) { tmp.copyTo(target, overwrite = true); tmp.delete() }
        }
    }

    // ------------------------------------------------------------ watch folder

    /** Marks a watch-folder file as handled so scans skip it. */
    fun markDone(context: Context, name: String) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        p.edit().putStringSet(KEY_DONE, (p.getStringSet(KEY_DONE, emptySet()) ?: emptySet()) + name).apply()
    }

    fun watchTree(context: Context): Uri? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TREE, null)?.let(Uri::parse)

    fun setWatchTree(context: Context, uri: Uri) {
        val flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
            android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { context.contentResolver.takePersistableUriPermission(uri, flags) }
            .onFailure {
                context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_TREE, uri.toString()).apply()
    }

    enum class Kind { LORA, MODEL, SKIP }

    /** Reads the safetensors header to tell a LoRA from a checkpoint. */
    fun classify(context: Context, f: DocumentFile): Pair<Kind, String> {
        val size = f.length()
        return try {
            context.contentResolver.openInputStream(f.uri)?.use { input ->
                val lenBytes = ByteArray(8)
                if (input.read(lenBytes) != 8) return Kind.SKIP to "unreadable"
                var n = 0L
                for (i in 7 downTo 0) n = (n shl 8) or (lenBytes[i].toLong() and 0xFF)
                if (n <= 0 || n > 100_000_000) return Kind.SKIP to "not a safetensors file"
                val hb = ByteArray(n.toInt())
                var off = 0
                while (off < hb.size) {
                    val r = input.read(hb, off, hb.size - off)
                    if (r < 0) break
                    off += r
                }
                val hj = org.json.JSONObject(String(hb, 0, off))
                val keys = hj.keys().asSequence().toList()
                val inpaint = runCatching {
                    hj.getJSONObject("model.diffusion_model.input_blocks.0.0.weight").getJSONArray("shape").getInt(1) == 9
                }.getOrDefault(false)
                when {
                    keys.any { it.startsWith("lora_") || it.contains("lora_down") || it.contains("lora_A") || it.contains(".lora.") } ->
                        Kind.LORA to "LoRA"
                    keys.any { it.startsWith("cond_stage_model.model.") } ->
                        Kind.SKIP to "SD 2.x model (Easel runs SD 1.5)"
                    EaselSdxlImport.isSdxl(keys) && size > 3_000_000_000L ->
                        Kind.MODEL to "SDXL model"
                    keys.any { it.startsWith("conditioner.embedders.1") } ->
                        Kind.SKIP to "SDXL file without a full model in it"
                    keys.any { it.startsWith("model.diffusion_model.") } && size > 1_000_000_000L ->
                        Kind.MODEL to (if (inpaint) "SD inpainting model" else "SD model")
                    else -> Kind.SKIP to "not an SD 1.5 model or LoRA"
                }
            } ?: (Kind.SKIP to "unreadable")
        } catch (e: Exception) {
            Kind.SKIP to (e.message ?: "unreadable")
        }
    }

    /** Imports one picked file (model or LoRA). Returns a short message right away. */
    fun importPicked(context: Context, uri: Uri): String {
        val f = DocumentFile.fromSingleUri(context, uri) ?: return "Cannot read that file"
        val n = f.name ?: "model.safetensors"
        if (!n.endsWith(".safetensors", true)) return "Pick a .safetensors file"
        val (kind, why) = classify(context, f)
        return when (kind) {
            Kind.LORA -> runCatching { "LoRA ${LoraLibrary.import(context, uri).nameWithoutExtension} added" }
                .getOrElse { "Could not add LoRA: ${it.message}" }
            Kind.MODEL -> {
                val id = modelIdFor(n)
                if (modelExists(context, id)) return "$id is already in Easel"
                upsert(ImportItem(id, "queued", "Waiting to import"))
                bg.launch {
                    heavy.withLock { convertModel(context, n, uri) }
                    runCatching {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                            io.github.xororz.localdream.data.ModelRepository.getInstance(context).refreshAllModels()
                        }
                    }
                }
                "Importing $id"
            }
            Kind.SKIP -> "Skipped $n: $why"
        }
    }

    /** All .safetensors files in the folder and its subfolders (2 levels). */
    private fun findFiles(dir: DocumentFile, depth: Int = 0): List<DocumentFile> {
        val out = ArrayList<DocumentFile>()
        for (f in dir.listFiles()) {
            if (f.isDirectory && depth < 2) out.addAll(findFiles(f, depth + 1))
            else if (f.isFile && (f.name ?: "").endsWith(".safetensors", true)) out.add(f)
        }
        return out
    }

    /** Scans the watch folder (any layout). Returns a short report. */
    suspend fun scanWatchFolder(context: Context): String {
        val tree = watchTree(context) ?: return "no watch folder"
        val root = DocumentFile.fromTreeUri(context, tree) ?: return "watch folder not readable"
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val done = prefs.getStringSet(KEY_DONE, emptySet())!!.toMutableSet()
        val files = findFiles(root)
        if (files.isEmpty()) return "no .safetensors files found in ${root.name ?: "the folder"}"
        val report = StringBuilder()
        var newLoras = 0
        val models = ArrayList<DocumentFile>()
        val skipped = ArrayList<String>()
        for (f in files) {
            val n = f.name ?: continue
            val (kind, why) = classify(context, f)
            when (kind) {
                Kind.LORA -> if (LoraLibrary.resolve(context, n) == null) {
                    try {
                        LoraLibrary.import(context, f.uri)
                        newLoras++
                    } catch (e: Exception) {
                        skipped.add("$n (${e.message})")
                    }
                }
                Kind.MODEL -> if (!done.contains(n) && !modelExists(context, modelIdFor(n))) models.add(f)
                Kind.SKIP -> skipped.add("$n ($why)")
            }
        }
        report.append("found ${files.size} file(s). ")
        if (newLoras > 0) report.append("$newLoras LoRA(s) added. ")
        if (models.isNotEmpty()) report.append("${models.size} model(s) importing (see notifications). ")
        if (skipped.isNotEmpty()) report.append("Skipped: ").append(skipped.joinToString("; ")).append(". ")
        for (f in models) upsert(ImportItem(modelIdFor(f.name!!), "queued", "Waiting to import"))
        if (models.isNotEmpty()) {
            // Conversions take minutes each: run them in the background with
            // notifications, so the scan answers right away.
            bg.launch {
                for (f in models) {
                    val n = f.name!!
                    heavy.withLock {
                        convertModel(context, n, f.uri)
                        done.add(n)
                        prefs.edit().putStringSet(KEY_DONE, HashSet(done)).apply()
                    }
                    runCatching {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                            io.github.xororz.localdream.data.ModelRepository.getInstance(context).refreshAllModels()
                        }
                    }
                }
            }
        }
        return report.toString()
    }
}
