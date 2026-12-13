package io.github.xororz.localdream.data

import android.content.Context

/** Keys the user typed in for download sites (1.61). Kept on the phone only; never sent anywhere but to that site. */
object EaselKeys {
    @Volatile var civitai: String = ""
        private set
    private fun prefs(c: Context) = c.getSharedPreferences("easel_keys", Context.MODE_PRIVATE)
    fun load(c: Context) { civitai = prefs(c).getString("civitai", "")!!.trim() }
    fun saveCivitai(c: Context, key: String) { prefs(c).edit().putString("civitai", key.trim()).apply(); load(c) }
    fun hasCivitai(c: Context): Boolean { load(c); return civitai.isNotEmpty() }
}
