package io.github.xororz.localdream

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import io.github.xororz.localdream.data.EaselManage
import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Save my setup -> Load my setup, on a pretend phone (settings kept in memory). */
class StorySetup236Test {
    class Prefs(val name: String, val dir: File) : SharedPreferences {
        val m = HashMap<String, Any?>()
        override fun getAll() = m
        override fun getString(k: String, d: String?) = m[k] as? String ?: d
        @Suppress("UNCHECKED_CAST") override fun getStringSet(k: String, d: MutableSet<String>?) = m[k] as? MutableSet<String> ?: d
        override fun getInt(k: String, d: Int) = m[k] as? Int ?: d
        override fun getLong(k: String, d: Long) = m[k] as? Long ?: d
        override fun getFloat(k: String, d: Float) = m[k] as? Float ?: d
        override fun getBoolean(k: String, d: Boolean) = m[k] as? Boolean ?: d
        override fun contains(k: String) = k in m
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun edit() = object : SharedPreferences.Editor {
            private fun p(k: String, v: Any?) = apply { m[k] = v }
            override fun putString(k: String, v: String?) = p(k, v)
            override fun putStringSet(k: String, v: MutableSet<String>?) = p(k, v)
            override fun putInt(k: String, v: Int) = p(k, v)
            override fun putLong(k: String, v: Long) = p(k, v)
            override fun putFloat(k: String, v: Float) = p(k, v)
            override fun putBoolean(k: String, v: Boolean) = p(k, v)
            override fun remove(k: String) = apply { m.remove(k) }
            override fun clear() = apply { m.clear() }
            override fun commit(): Boolean { File(dir, "$name.xml").writeText("x"); return true }
            override fun apply() { commit() }
        }
    }
    class Phone(val root: File) : ContextWrapper(null) {
        val all = HashMap<String, Prefs>(); val sp = File(root, "shared_prefs").apply { mkdirs() }
        override fun getSharedPreferences(n: String, mode: Int) = all.getOrPut(n) { Prefs(n, sp) }
        override fun getDataDir() = root
        override fun getFilesDir() = File(root, "files").apply { mkdirs() }
        override fun getCacheDir() = File(root, "cache").apply { mkdirs() }
        override fun getApplicationContext(): Context = this
    }
    private fun phone() = Phone(File.createTempFile("phone", "").apply { delete(); mkdirs() })

    @Test fun setupSurvivesANewPhone() {
        val a = phone()
        a.getSharedPreferences("easel_styles", 0).edit().putString("styles", """{"Oil":{"prefix":"oil","loras":[{"name":"x","weight":0.6}]}}""").commit()
        a.getSharedPreferences("easel_home", 0).edit().putInt("count", 3).putBoolean("wifi_only", true).putFloat("f", 0.25f).putString("relay_token", "VERYSECRET").commit()
        a.getSharedPreferences("easel_keys", 0).edit().putString("civitai", "VERYSECRET").commit()
        a.getSharedPreferences("model_storage", 0).edit().putString("location", "DOWNLOADS").commit()
        File(a.filesDir, "easel_cards.json").writeText("""{"lora:x":{"id":"x"}}""")
        val text = EaselManage.exportSetup(a)
        assertFalse("keys must not be in the file", "VERYSECRET" in text); assertFalse("model_storage" in text)
        val b = phone()
        b.getSharedPreferences("easel_styles", 0).edit().putString("styles", """{"Mine":{"prefix":"m"}}""").commit()
        println(EaselManage.importSetup(b, text))
        val st = JSONObject(b.getSharedPreferences("easel_styles", 0).getString("styles", "")!!)
        assertEquals(setOf("Oil", "Mine"), st.keys().asSequence().toSet())
        assertEquals(3, b.all["easel_home"]!!.m["count"]); assertEquals(true, b.all["easel_home"]!!.m["wifi_only"]); assertEquals(0.25f, b.all["easel_home"]!!.m["f"])
        assertTrue(JSONObject(File(b.filesDir, "easel_cards.json").readText()).has("lora:x"))
    }
    @Test fun theRestoreFileLoads() {
        val f = File("/tmp/easel_setup.json"); org.junit.Assume.assumeTrue(f.exists())
        val b = phone(); println("RESTORE " + EaselManage.importSetup(b, f.readText()))
        assertEquals(23, JSONObject(b.getSharedPreferences("easel_styles", 0).getString("styles", "")!!).length())
        assertEquals(29, JSONObject(File(b.filesDir, "easel_cards.json").readText()).length())
        assertEquals(2, io.github.xororz.localdream.data.EaselCards.customSubjects(b).size)
    }
    @Test fun clearingWorksAndLockedStaysLocked() {
        val a = phone(); a.getSharedPreferences("easel_flags", 0).edit().putBoolean("x", true).commit(); a.getSharedPreferences("model_storage", 0).edit().putString("location", "D").commit()
        EaselManage.clearStore(a, "easel_flags"); EaselManage.clearStore(a, "model_storage")
        assertFalse(a.all["easel_flags"]!!.m.containsKey("x")); assertEquals("D", a.all["model_storage"]!!.m["location"])
    }
}
