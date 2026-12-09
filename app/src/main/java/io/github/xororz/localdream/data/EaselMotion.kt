package io.github.xororz.localdream.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import io.github.xororz.localdream.service.EaselImport
import io.github.xororz.localdream.service.EaselTools
import io.github.xororz.localdream.service.EaselVideo
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit

/**
 * Easel Motion: AnimateDiff-Lightning (ByteDance, 4-step) on the phone.
 * - install(): downloads the official motion module and converts it to motion.weight
 *   (recipe proven byte-identical to MNNConvert).
 * - ensureModel(): per model, builds unet_motion.mnn (template + the model's 60 small weights)
 *   and unet_motion.mnn.weight (the model's unet weights + motion weights). Only the last
 *   used model keeps its big file, to save space.
 * - make(): asks the engine for 16 frames and encodes an MP4.
 */
object EaselMotion {
    const val URL = "https://huggingface.co/ByteDance/AnimateDiff-Lightning/resolve/main/animatediff_lightning_4step_diffusers.safetensors"
    private const val BASE_UNET_BYTES = 908_377_536L
    private const val MOTION_BYTES = 513_897_812L

    fun dir(c: Context) = File(Model.getModelsDir(c), "motion").apply { mkdirs() }
    fun installed(c: Context) = File(dir(c), "motion.weight").length() == MOTION_BYTES

    fun install(c: Context, progress: (String) -> Unit) {
        val d = dir(c)
        val st = File(d, "motion.safetensors")
        if (st.length() < 900_000_000L) {
            val tmp = File(d, "motion.safetensors.part")
            EaselImport.download(URL, tmp) { mb -> progress("Downloading motion: $mb MB of ~908") }
            tmp.renameTo(st)
        }
        for (n in listOf("motion_recipe.json", "motion_pe.bin"))
            c.assets.open("easel/$n").use { i -> File(d, n).outputStream().use { i.copyTo(it) } }
        progress("Converting motion…")
        val exe = File(c.applicationInfo.nativeLibraryDir, "libstable_diffusion_core.so")
        val pb = ProcessBuilder(listOf(exe.absolutePath, "--convert", d.absolutePath)).apply {
            directory(File(c.applicationInfo.nativeLibraryDir)); redirectErrorStream(true)
            environment()["LD_LIBRARY_PATH"] = listOf(c.applicationInfo.nativeLibraryDir, "/system/lib64", "/vendor/lib64").joinToString(":")
        }
        val p = pb.start()
        val log = StringBuilder()
        p.inputStream.bufferedReader().forEachLine { line -> log.appendLine(line); if (line.startsWith("Motion")) progress(line) }
        val code = p.waitFor()
        if (code != 0 || !installed(c)) throw IllegalStateException("motion convert failed: ${log.toString().takeLast(300)}")
        st.delete()
        progress("Motion ready")
    }

    /** Returns (graph, weight) for this model, building them if needed. */
    fun ensureModel(c: Context, modelId: String, progress: (String) -> Unit): Pair<File, File> {
        val md = File(Model.getModelsDir(c), modelId)
        val unet = File(md, "unet.mnn"); val unetW = File(md, "unet.mnn.weight")
        if (!unet.exists() || unetW.length() != BASE_UNET_BYTES)
            throw IllegalStateException("this model type cannot make motion videos")
        val g = File(md, "unet_motion.mnn"); val w = File(md, "unet_motion.mnn.weight")
        if (!g.exists() || g.lastModified() < unet.lastModified()) {
            val tmp = File(md, "unet_motion.mnn.tmp")
            c.assets.open("easel/unet_motion_tpl.mnn").use { i -> tmp.outputStream().use { i.copyTo(it) } }
            val table = JSONArray(c.assets.open("easel/unet_motion_table.json").bufferedReader().use { it.readText() })
            RandomAccessFile(unet, "r").use { from ->
                RandomAccessFile(tmp, "rw").use { to ->
                    for (i in 0 until table.length()) {
                        val e = table.getJSONArray(i)
                        val buf = ByteArray(e.getInt(3)); from.seek(e.getLong(1)); from.readFully(buf); to.seek(e.getLong(2)); to.write(buf)
                    }
                }
            }
            tmp.renameTo(g)
        }
        val motion = File(dir(c), "motion.weight")
        if (w.length() != BASE_UNET_BYTES + MOTION_BYTES || w.lastModified() < motion.lastModified()) {
            // keep only one big motion file on the phone
            Model.getModelsDir(c).listFiles()?.forEach { m -> File(m, "unet_motion.mnn.weight").takeIf { it != w }?.delete() }
            progress("Preparing $modelId for motion (one time, ~1.4 GB)…")
            val tmp = File(md, "unet_motion.mnn.weight.tmp")
            tmp.outputStream().buffered(1 shl 20).use { o ->
                unetW.inputStream().use { it.copyTo(o, 1 shl 20) }
                motion.inputStream().use { it.copyTo(o, 1 shl 20) }
            }
            tmp.renameTo(w)
        }
        return g to w
    }

    private val http by lazy { OkHttpClient.Builder().readTimeout(40, TimeUnit.MINUTES).callTimeout(45, TimeUnit.MINUTES).build() }

    /**
     * Makes a motion video with the model the engine has loaded. [start] = optional picture
     * (photo to video, [keep] 0..1 = how much of it to keep). Returns the saved video Uri.
     */
    fun make(
        c: Context, backend: String, modelId: String, prompt: String, negative: String,
        size: Int, seed: Long, start: Bitmap?, keep: Float, useGpu: Boolean,
        progress: (String) -> Unit,
    ): Uri? {
        val (g, w) = ensureModel(c, modelId, progress)
        progress("Animating 16 frames… (a few minutes)")
        val body = JSONObject()
            .put("prompt", prompt).put("negative_prompt", negative)
            .put("steps", 4).put("cfg", 1.0).put("seed", seed)
            .put("width", size).put("height", size)
            .put("use_opencl", useGpu)
            .put("num_frames", 16)
            .put("motion_graph", g.absolutePath).put("motion_weight", w.absolutePath)
        if (start != null) {
            val r = EaselTools.cropRectToAspect(start.width, start.height, 1f)
            val sq = Bitmap.createScaledBitmap(Bitmap.createBitmap(start, r.left, r.top, r.width(), r.height()), size, size, true)
            body.put("image", EaselTools.pngB64(sq)).put("denoise_strength", (1f - keep).coerceIn(0.25f, 1f))
        }
        val req = Request.Builder().url("$backend/motion")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        val res = http.newCall(req).execute().use { r ->
            val txt = r.body?.string() ?: ""
            if (!r.isSuccessful) throw IllegalStateException(runCatching { JSONObject(txt).getString("error") }.getOrDefault("motion failed (${r.code})"))
            JSONObject(txt)
        }
        val arr = res.getJSONArray("frames")
        val frames = (0 until arr.length()).map { i ->
            val b = Base64.decode(arr.getString(i), Base64.DEFAULT)
            BitmapFactory.decodeByteArray(b, 0, b.size)
        }
        progress("Saving video…")
        return EaselVideo.framesVideo(c, frames, fps = 8, name = "easel_motion_${System.currentTimeMillis()}")
    }
}
