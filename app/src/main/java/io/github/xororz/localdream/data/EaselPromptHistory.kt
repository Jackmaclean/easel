package io.github.xororz.localdream.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** The last 60 prompts used in the studio, with favourites kept on top. */
object EaselPromptHistory {
    data class Item(val prompt: String, val negative: String, val model: String, val time: Long, val fav: Boolean)
    private const val P = "easel_prompt_history"

    private fun read(c: Context): MutableList<Item> {
        val raw = c.getSharedPreferences(P, Context.MODE_PRIVATE).getString("items", "[]") ?: "[]"
        val a = runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            Item(it.optString("p"), it.optString("n"), it.optString("m"), it.optLong("t"), it.optBoolean("f"))
        }.toMutableList()
    }

    private fun write(c: Context, items: List<Item>) {
        val a = JSONArray()
        items.forEach { a.put(JSONObject().put("p", it.prompt).put("n", it.negative).put("m", it.model).put("t", it.time).put("f", it.fav)) }
        c.getSharedPreferences(P, Context.MODE_PRIVATE).edit().putString("items", a.toString()).apply()
    }

    fun add(c: Context, prompt: String, negative: String, model: String) {
        if (prompt.isBlank()) return
        val items = read(c)
        val old = items.firstOrNull { it.prompt == prompt }
        items.removeAll { it.prompt == prompt }
        items.add(0, Item(prompt, negative, model, System.currentTimeMillis(), old?.fav ?: false))
        val favs = items.filter { it.fav }; val rest = items.filter { !it.fav }.take(60)
        write(c, favs + rest)
    }

    fun list(c: Context): List<Item> = read(c).sortedWith(compareByDescending<Item> { it.fav }.thenByDescending { it.time })

    fun toggleFav(c: Context, prompt: String) = write(c, read(c).map { if (it.prompt == prompt) it.copy(fav = !it.fav) else it })

    fun remove(c: Context, prompt: String) = write(c, read(c).filter { it.prompt != prompt })
}
