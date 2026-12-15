package io.github.xororz.localdream.service

import android.content.Context
import android.content.Intent
import io.github.xororz.localdream.data.EaselCards
import io.github.xororz.localdream.data.LoraLibrary
import io.github.xororz.localdream.data.Model
import java.io.File
import kotlinx.coroutines.launch

/**
 * 1.111: merges LoRAs into an SDXL model's UNet for good ("bake"), so a picture with them costs no merge time.
 *
 * With [copyAs] the original model stays untouched: the new model folder gets hard links to every file of the
 * original (no extra space), then the bake writes a new UNet weight file and renames it over the copy's link.
 * So the copy costs about one UNet weight file of space, and the original keeps its own file.
 */
object EaselBake {
    class Result(val model: String, val seconds: Long, val patched: Int, val log: String)

    /** Progress or last result of a bake started from the app (shown in the LoRA window). */
    val status = androidx.compose.runtime.mutableStateOf<String?>(null)
    @Volatile var running = false

    /** Starts a bake that keeps going when the window is closed. */
    fun startInBackground(c: Context, model: String, loras: List<Pair<String, Float>>, copyAs: String?) {
        if (running) return
        running = true; status.value = "Starting the bake…"
        val app = c.applicationContext
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            try {
                val r = EaselEngine.use(EaselEngine.STUDIO) { bake(app, model, loras, copyAs) { status.value = it } }
                status.value = "Done: ${r.model} is ready (${r.seconds} s). Pick it in Change model. It has the LoRAs built in, so untick them there."
            } catch (e: Exception) {
                status.value = "Bake failed: ${e.message}"
            } finally { running = false }
        }
    }

    private val SAFE_NAME = Regex("[^A-Za-z0-9_\\-]")
    fun cleanName(s: String) = s.trim().replace(' ', '_').replace(SAFE_NAME, "").take(60)

    /** Free bytes in the models folder. */
    fun freeBytes(c: Context) = Model.getModelsDir(c).usableSpace

    /** Size of the file a bake writes new (the UNet weights). */
    fun weightBytes(c: Context, model: String) = File(File(Model.getModelsDir(c), model), "unet.mnn.weight").length()

    /**
     * Bakes [loras] (name to weight) into [model], or into a new model [copyAs] made from it.
     * Blocking: call from a background thread. [say] gets progress lines.
     */
    fun bake(c: Context, model: String, loras: List<Pair<String, Float>>, copyAs: String?, say: (String) -> Unit): Result {
        val root = Model.getModelsDir(c)
        val src = File(root, model)
        if (!File(src, "unet.mnn.weight").exists() || !File(src, "SDXL").exists()) throw IllegalArgumentException("$model is not an SDXL model on this phone")
        if (loras.isEmpty()) throw IllegalArgumentException("pick at least one LoRA")
        val files = loras.map { (n, w) -> (LoraLibrary.resolve(c, n) ?: throw IllegalArgumentException("unknown LoRA $n")) to w }
        val need = weightBytes(c, model) + 200_000_000L
        if (freeBytes(c) < need) throw IllegalStateException("not enough space: need ${need / 1_000_000_000.0} GB free, have ${freeBytes(c) / 1_000_000_000.0} GB")

        val t0 = System.currentTimeMillis()
        val target: File
        if (copyAs.isNullOrBlank()) target = src
        else {
            val name = cleanName(copyAs)
            if (name.isEmpty()) throw IllegalArgumentException("the copy needs a name")
            target = File(root, name)
            if (target.exists()) throw IllegalArgumentException("a model named $name already exists")
            say("Making the copy $name…")
            try { linkTree(src, target) } catch (e: Exception) { target.deleteRecursively(); throw e }
        }
        // the engine must not be painting with this model while its weights are replaced
        runCatching { c.startService(Intent(c, BackendService::class.java).setAction(BackendService.ACTION_STOP)) }
        Thread.sleep(3000)
        EaselSdxlImport.ensureRecipe(c, target)
        File(target, "bake_lora.txt").writeText(files.joinToString("") { (f, w) -> f.absolutePath + "\t" + w + "\n" })
        val exe = File(c.applicationInfo.nativeLibraryDir, "libstable_diffusion_core.so")
        val pb = ProcessBuilder(listOf(exe.absolutePath, "--convert", target.absolutePath)).apply {
            directory(File(c.applicationInfo.nativeLibraryDir)); redirectErrorStream(true)
            environment()["LD_LIBRARY_PATH"] = listOf(c.applicationInfo.nativeLibraryDir, "/system/lib64", "/vendor/lib64").joinToString(":")
        }
        val proc = pb.start()
        val lines = java.util.Collections.synchronizedList(ArrayList<String>())
        val reader = Thread { runCatching { proc.inputStream.bufferedReader().forEachLine { l ->
            lines.add(l); if (l.startsWith("BAKE status")) say(l.removePrefix("BAKE status ").trim()) } } }.apply { start() }
        val done = proc.waitFor(3600, java.util.concurrent.TimeUnit.SECONDS)
        if (!done) proc.destroyForcibly()
        reader.join(3000)
        File(target, "bake_lora.txt").delete()
        val res = lines.lastOrNull { it.startsWith("BAKE result") } ?: "no result line"
        val log = lines.filterNot { it.startsWith("BAKE") }.takeLast(8).joinToString(" | ").takeLast(1200)
        if (!res.contains("result=ok")) {
            if (target != src) target.deleteRecursively()    // a failed copy is removed; the original was never changed
            throw IllegalStateException("bake failed: $res $log")
        }
        val patched = Regex("patched=(\\d+)").find(res)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        // the copy gets the original's card, with the baked LoRAs noted
        val what = loras.joinToString { "${it.first} ${"%.2f".format(it.second)}" }
        val base = EaselCards.model(c, model)
        EaselCards.save(c, base.copy(id = target.name, guessed = false,
            notes = (if (target == src) base.notes + " " else "Copy of $model. ${base.notes} ") + "Baked LoRAs: $what (${java.time.LocalDate.now()})."))
        return Result(target.name, (System.currentTimeMillis() - t0) / 1000, patched, log)
    }

    /** Hard links every file of [from] into [to] (same folders). Falls back to a copy if the phone refuses links. */
    private fun linkTree(from: File, to: File) {
        to.mkdirs()
        from.listFiles()?.forEach { f ->
            val d = File(to, f.name)
            if (f.isDirectory && f.name == "cache") Unit   // prompt and latent caches: written in place by the engine, so not shared
            else if (f.isDirectory) linkTree(f, d)
            else if (f.name.startsWith("set_") || f.name.endsWith(".state") || f.name == "bake_lora.txt") Unit   // caches made from the old weights
            else try { android.system.Os.link(f.absolutePath, d.absolutePath) } catch (e: Exception) { f.copyTo(d, overwrite = true) }
        }
    }
}
