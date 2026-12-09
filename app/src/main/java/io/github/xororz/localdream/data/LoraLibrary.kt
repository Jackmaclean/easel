package io.github.xororz.localdream.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Easel LoRA library: one shared folder of SD 1.5 LoRA files (.safetensors)
 * that every SD 1.5 CPU/GPU model can use at generate time.
 * The user's picks (name -> strength) are kept in shared preferences.
 */
object LoraLibrary {
    private const val PREFS = "easel_loras"
    private const val KEY_SELECTED = "selected"

    fun dir(context: Context): File = ModelStorage.loraDir(context)

    fun list(context: Context): List<File> =
        dir(context).listFiles { f -> f.isFile && f.name.endsWith(".safetensors", true) }
            ?.sortedBy { it.name.lowercase() } ?: emptyList()

    fun names(context: Context): List<String> = list(context).map { it.nameWithoutExtension }

    /** Finds a library LoRA by name (case-insensitive, with or without extension). */
    fun resolve(context: Context, name: String): File? {
        val n = name.removeSuffix(".safetensors").lowercase()
        return list(context).firstOrNull { it.nameWithoutExtension.lowercase() == n }
    }

    fun selection(context: Context): Map<String, Float> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SELECTED, "{}") ?: "{}"
        return try {
            val o = JSONObject(raw)
            o.keys().asSequence().associateWith { o.getDouble(it).toFloat() }
        } catch (e: Exception) {
            emptyMap()
        }
    }

    fun saveSelection(context: Context, sel: Map<String, Float>) {
        val o = JSONObject()
        sel.forEach { (k, v) -> o.put(k, v.toDouble()) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SELECTED, o.toString()).apply()
    }

    /** Backend "loras" array for the user's current picks (only files that exist). */
    fun selectedRequestJson(context: Context): JSONArray {
        val arr = JSONArray()
        selection(context).forEach { (name, w) ->
            val f = resolve(context, name) ?: return@forEach
            if (w != 0f) arr.put(JSONObject().put("path", f.absolutePath).put("weight", w.toDouble()))
        }
        return arr
    }

    /** Backend "loras" array from a job's list of {name, weight} (or plain names). */
    fun requestJsonFor(context: Context, items: JSONArray): JSONArray {
        val arr = JSONArray()
        for (i in 0 until items.length()) {
            val item = items.get(i)
            val name: String
            val weight: Double
            if (item is JSONObject) {
                name = item.optString("name")
                weight = item.optDouble("weight", 0.8)
            } else {
                name = item.toString()
                weight = 0.8
            }
            val f = resolve(context, name)
                ?: throw IllegalArgumentException("LoRA not in library: $name (have: ${names(context)})")
            arr.put(JSONObject().put("path", f.absolutePath).put("weight", weight))
        }
        return arr
    }

    fun import(context: Context, uri: Uri): File {
        var name = "lora_${System.currentTimeMillis()}.safetensors"
        context.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx)?.let { name = it }
        }
        require(name.endsWith(".safetensors", true)) { "Pick a .safetensors LoRA file" }
        name = name.replace(Regex("[^A-Za-z0-9._ -]"), "_")
        val target = File(dir(context), name)
        val tmp = File(dir(context), "$name.part")
        context.contentResolver.openInputStream(uri)?.use { input ->
            tmp.outputStream().use { input.copyTo(it) }
        } ?: throw IllegalStateException("Cannot open file")
        if (target.exists()) target.delete()
        tmp.renameTo(target)
        return target
    }

    fun delete(context: Context, name: String) {
        resolve(context, name)?.delete()
        saveSelection(context, selection(context) - name)
    }
}
