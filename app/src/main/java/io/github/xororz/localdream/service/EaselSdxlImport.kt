package io.github.xororz.localdream.service

import android.content.Context
import android.net.Uri
import android.util.Log
import io.github.xororz.localdream.data.EaselCards
import io.github.xororz.localdream.data.Model
import java.io.File

/**
 * Imports a plain SDXL checkpoint (.safetensors, e.g. from Civitai) as an Easel SDXL model.
 *
 * The engine does the work (SdxlImport.hpp): an SDXL package that is already installed is the template
 * (same layout for every SDXL model), and assets/sdxl/sdxl_recipe.tsv says which checkpoint weight goes
 * in each slot. Needs: one cuio-layout SDXL package installed (mopMix, Pony Turbo or P-Master), free space
 * for the checkpoint plus about 3 GB.
 */
object EaselSdxlImport {
    private const val TAG = "EaselSdxlImport"
    private const val UNET_W = 1773960076L
    private const val CLIP2_W = 635218438L
    private const val UNET_G = 3205792L
    private const val CLIP_G = 156309984L
    private const val OUT_BYTES = 3_200_000_000L
    private val PREFER = listOf("mopMix_LomoXL", "PonyV6_Turbo_XL", "PMaster_Lightning_XL")

    /** Puts the recipe in an SDXL model folder (the engine needs it for LoRAs). */
    fun ensureRecipe(c: Context, modelDir: File) {
        if (!File(modelDir, "SDXL").exists()) return
        val f = File(modelDir, "sdxl_recipe.tsv")
        val bytes = c.assets.open("sdxl/sdxl_recipe.tsv").use { it.readBytes() }
        if (!f.exists() || f.length() != bytes.size.toLong()) runCatching { f.writeBytes(bytes) }
        // 1.62: the fast decoder (TAESDXL, 2 MB) goes into every SDXL model folder; the engine uses it when a request asks
        // the fast decoder, and since 2.2 the fast encoder, go next to the model
        for (name in listOf("taesdxl_decoder.mnn", "taesdxl_encoder.mnn")) {
            val d = File(modelDir, name)
            val size = runCatching { c.assets.openFd("sdxl/$name").length }.getOrDefault(-1L)
            if (!d.exists() || (size > 0 && d.length() != size)) runCatching { c.assets.open("sdxl/$name").use { i -> d.outputStream().use { i.copyTo(it) } } }
        }
    }
    // 2.2: fast encoder, on by default (img2img, face fix and edits start in seconds instead of 20-50 s)
    fun fastEncode(c: Context) = c.getSharedPreferences("easel_engine", Context.MODE_PRIVATE).getBoolean("fast_encode", true)
    fun setFastEncode(c: Context, on: Boolean) = c.getSharedPreferences("easel_engine", Context.MODE_PRIVATE).edit().putBoolean("fast_encode", on).apply()
    fun fastDecode(c: Context) = c.getSharedPreferences("easel_engine", Context.MODE_PRIVATE).getBoolean("fast_decode", false)
    fun setFastDecode(c: Context, on: Boolean) = c.getSharedPreferences("easel_engine", Context.MODE_PRIVATE).edit().putBoolean("fast_decode", on).apply()

    /** True when the safetensors header keys are an SDXL checkpoint. */
    fun isSdxl(keys: Collection<String>) =
        keys.any { it.startsWith("conditioner.embedders.1") } && keys.any { it.startsWith("model.diffusion_model.label_emb") }

    /** An installed SDXL package with the layout the recipe was made from. */
    fun templateDir(c: Context): File? =
        (Model.getModelsDir(c).listFiles() ?: emptyArray()).filter {
            File(it, "SDXL").exists() && File(it, "unet.mnn.weight").length() == UNET_W &&
                File(it, "clip_2.mnn.weight").length() == CLIP2_W && File(it, "unet.mnn").length() == UNET_G &&
                File(it, "clip.mnn").length() == CLIP_G && File(it, "vae_decoder.mnn").exists() && File(it, "tokenizer.json").exists()
        }.sortedBy { d -> PREFER.indexOf(d.name).let { if (it < 0) 99 else it } }.firstOrNull()

    /** Fast (distilled) models get 8 steps at CFG 1; normal SDXL needs 25 steps at CFG 5 (very slow on a phone). */
    fun guessCard(id: String): EaselCards.Card {
        val n = id.lowercase()
        val fast = listOf("dmd", "lightning", "hyper", "turbo", "lcm", "4step", "8step", "fast", "flash").any { it in n }
        val anime = listOf("anime", "illustrious", "noob", "wai", "animagine").any { it in n }
        return EaselCards.Card(
            id = id, kind = "model", cats = if (anime) listOf("anime", "people") else listOf("painting", "people"),
            steps = if (fast) 8 else 25, cfg = if (fast) 1f else 5f,
            scheduler = if (fast) (if ("lightning" in n) "euler" else "lcm") else "dpm_karras",
            notes = "SDXL imported from a checkpoint. " + (if (fast) "Fast model: 8 steps, CFG 1." else "Normal SDXL: 25 steps, CFG 5 (about 30 min a picture on CPU). Check the model page for its settings.") +
                " CPU only, no LoRAs.",
        )
    }

    /**
     * Converts [src] (moved into the work folder, or copied from [uri]) into models/<id>.
     * [progress] gets short status lines.
     */
    fun convert(c: Context, id: String, src: File?, uri: Uri?, progress: (String) -> Unit): Result<String> {
        val models = Model.getModelsDir(c).apply { mkdirs() }
        val tpl = templateDir(c) ?: return Result.failure(Exception(
            "SDXL import needs one ready-made SDXL package installed first (mopMix LomoXL, Pony V6 Turbo or P-Master). Ask Claude to install one."))
        val work = File(models, "$id.sdxlimport")
        val out = File(models, id)
        if (out.exists()) return Result.failure(Exception("$id is already in Easel"))
        return try {
            work.deleteRecursively(); work.mkdirs()
            val model = File(work, "model.safetensors")
            val srcBytes = src?.length() ?: uri?.let { u -> c.contentResolver.openFileDescriptor(u, "r")?.use { it.statSize } } ?: 0L
            val need = (if (src != null && src.parentFile?.let { it.absolutePath.startsWith(models.absolutePath) || it.absolutePath.startsWith(c.cacheDir.absolutePath) } == true) 0L else srcBytes) + OUT_BYTES
            if (models.usableSpace < need) throw Exception("Not enough space: needs about ${need / 1_000_000_000 + 1} GB free")
            when {
                src != null -> if (!src.renameTo(model)) { src.copyTo(model, overwrite = true); src.delete() }
                uri != null -> {
                    progress("Copying the checkpoint")
                    c.contentResolver.openInputStream(uri)?.use { i -> model.outputStream().use { o -> i.copyTo(o, 1 shl 20) } }
                        ?: throw Exception("Cannot open the file")
                }
                else -> throw Exception("No file")
            }
            c.assets.open("sdxl/sdxl_recipe.tsv").use { i -> File(work, "sdxl_recipe.tsv").outputStream().use { i.copyTo(it) } }
            File(work, "sdxl_template.txt").writeText(tpl.absolutePath)
            progress("Converting (uses ${tpl.name} as the template)")
            val nativeDir = c.applicationInfo.nativeLibraryDir
            val pb = ProcessBuilder(File(nativeDir, "libstable_diffusion_core.so").absolutePath, "--convert", work.absolutePath).apply {
                directory(File(nativeDir)); redirectErrorStream(true)
                environment()["LD_LIBRARY_PATH"] = listOf(nativeDir, "/system/lib64", "/vendor/lib64").joinToString(":")
            }
            val p = pb.start()
            var fail: String? = null
            var done = false
            p.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { l ->
                    Log.i(TAG, l)
                    when {
                        l.startsWith("SDXLPROG ") -> { val pct = l.split(' ')[1]; progress("Converting $pct% · " + l.split(' ', limit = 3).getOrElse(2) { "" }) }
                        l.startsWith("SDXLDONE") -> done = true
                        l.startsWith("SDXLFAIL ") -> fail = l.removePrefix("SDXLFAIL ")
                        l.startsWith("SDXL import:") -> progress(l)
                    }
                }
            }
            val code = p.waitFor()
            if (!done || code != 0) throw Exception(fail ?: "conversion stopped (code $code)")
            listOf("model.safetensors", "sdxl_recipe.tsv", "sdxl_template.txt").forEach { File(work, it).delete() }
            val needFiles = listOf("SDXL", "unet.mnn", "unet.mnn.weight", "clip.mnn", "clip_2.mnn", "clip_2.mnn.weight",
                "vae_decoder.mnn", "vae_encoder.mnn", "token_emb.bin", "token_emb_2.bin", "pos_emb.bin", "pos_emb_2.bin", "tokenizer.json")
            needFiles.firstOrNull { !File(work, it).exists() }?.let { throw Exception("conversion left out $it") }
            if (!work.renameTo(out)) throw Exception("could not move the model into place")
            // 2.37: a card the user already has (from before a reinstall, or a loaded setup) stays as it is
            if (!EaselCards.hasSaved(c, "model", id)) EaselCards.save(c, guessCard(id))
            Result.success(id)
        } catch (e: Exception) {
            Log.w(TAG, "SDXL import failed", e)
            work.deleteRecursively()
            Result.failure(e)
        }
    }
}
