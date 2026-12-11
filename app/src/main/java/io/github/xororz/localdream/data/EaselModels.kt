package io.github.xororz.localdream.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.documentfile.provider.DocumentFile
import io.github.xororz.localdream.service.EaselImport
import java.io.File

/** Easel model housekeeping: hide, delete (with source file), thumbnails. */
object EaselModels {
    private const val PREFS = "easel_models"
    private const val KEY_HIDDEN = "hidden"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun hidden(c: Context): Set<String> = prefs(c).getStringSet(KEY_HIDDEN, emptySet()) ?: emptySet()
    fun hide(c: Context, id: String) = prefs(c).edit().putStringSet(KEY_HIDDEN, hidden(c) + id).apply()
    fun unhide(c: Context, id: String) = prefs(c).edit().putStringSet(KEY_HIDDEN, hidden(c) - id).apply()

    fun dir(c: Context, id: String) = File(Model.getModelsDir(c), id)
    fun sizeBytes(c: Context, id: String): Long = dir(c, id).walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun thumbFile(c: Context, id: String) = File(dir(c, id), "easel_thumb.png")

    /** Models no longer show an example picture (Geoffrey's choice); old ones are cleaned up. */
    fun thumb(c: Context, id: String): Bitmap? {
        runCatching { thumbFile(c, id).takeIf { it.exists() }?.delete() }
        return null
    }

    fun saveThumb(c: Context, id: String, bmp: Bitmap, force: Boolean = false) {
        return  // no example pictures on models
        @Suppress("UNREACHABLE_CODE")
        val f = thumbFile(c, id)
        if (!dir(c, id).isDirectory || (f.exists() && !force)) return
        val side = minOf(bmp.width, bmp.height)
        val sq = Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side)
        val small = Bitmap.createScaledBitmap(sq, 256, 256, true)
        runCatching { f.outputStream().use { small.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    /**
     * Deletes Easel's converted copy and, if found, the original .safetensors in
     * the watch folder. Returns a short report.
     */
    suspend fun deleteFiles(c: Context, model: Model): String {
        val freed = sizeBytes(c, model.id)
        val ok = model.deleteModel(c, keepHistory = true)
        unhide(c, model.id)
        val report = StringBuilder(if (ok) "Deleted Easel's copy (${freed / 1_000_000} MB)." else "Could not delete Easel's copy.")
        val tree = EaselImport.watchTree(c)
        if (tree != null) {
            val root = DocumentFile.fromTreeUri(c, tree)
            val src = root?.let { findSource(it, model.id) }
            if (src != null) {
                val name = src.name ?: ""
                val gone = runCatching { src.delete() }.getOrDefault(false)
                if (gone) report.append(" Deleted the original $name.")
                else {
                    EaselImport.markDone(c, name)
                    report.append(" Could not delete the original $name (no write access); it will not be imported again.")
                }
            }
        }
        return report.toString()
    }

    private fun findSource(dir: DocumentFile, id: String, depth: Int = 0): DocumentFile? {
        for (f in dir.listFiles()) {
            if (f.isDirectory && depth < 2) findSource(f, id, depth + 1)?.let { return it }
            else if (f.isFile && (f.name ?: "").endsWith(".safetensors", true) &&
                EaselImport.modelIdFor(f.name!!).equals(id, true)
            ) return f
        }
        return null
    }

    /** True for SD 1.5 inpainting checkpoints (the converter leaves an "inpaint" marker). */
    fun isSdxl(context: Context, id: String): Boolean =
        java.io.File(io.github.xororz.localdream.data.Model.getModelsDir(context), "$id/SDXL").exists()

    fun isInpaint(context: Context, id: String): Boolean =
        java.io.File(io.github.xororz.localdream.data.Model.getModelsDir(context), "$id/inpaint").exists()
}
