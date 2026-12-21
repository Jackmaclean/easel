package io.github.xororz.localdream.data

import android.content.Context
import android.os.Environment
import org.json.JSONObject
import java.io.File

/**
 * Keys the user typed in for download sites (1.61). Kept on the phone only; never sent anywhere but to that site.
 * 2.30: loaded when the app starts (before, only the relay and Stories loaded it, so an import from the app itself saw no key),
 * and a copy is kept in Downloads/<folder>/easel_keys.json so a reinstall or a version drop (which needs an uninstall)
 * does not lose it. The copy is plain text in a shared folder: delete the file to remove it.
 */
object EaselKeys {
    @Volatile var civitai: String = ""
        private set
    @Volatile private var app: Context? = null
    private fun prefs(c: Context) = c.getSharedPreferences("easel_keys", Context.MODE_PRIVATE)
    private fun backup() = File(File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), ModelStorage.PUBLIC_FOLDER), "easel_keys.json")

    fun init(c: Context) { app = c.applicationContext; load(c) }
    fun load(c: Context) {
        var k = prefs(c).getString("civitai", "")!!.trim()
        if (k.isEmpty()) {   // a fresh install: take the key back from the copy
            val r = runCatching { JSONObject(backup().readText()).optString("civitai").trim() }.getOrDefault("")
            if (r.isNotEmpty()) { k = r; prefs(c).edit().putString("civitai", k).apply() }
        }
        civitai = k
    }
    fun saveCivitai(c: Context, key: String) {
        prefs(c).edit().putString("civitai", key.trim()).apply()
        civitai = key.trim()
        runCatching {
            val f = backup()
            if (key.isBlank()) f.delete() else { f.parentFile?.mkdirs(); f.writeText(JSONObject().put("civitai", key.trim()).toString()) }
        }
    }
    fun hasCivitai(c: Context): Boolean { load(c); return civitai.isNotEmpty() }
}
