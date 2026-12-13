package io.github.xororz.localdream.data

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Easel home server (1.56): the story writer and the Easel helpers can run on the user's own computer
 * (llama.cpp "llama-server", OpenAI-style /v1/chat/completions) instead of on the phone. Reached over the home Wi-Fi or
 * Tailscale. If the server does not answer, [EaselLlm.chat] falls back to the model on the phone.
 */
object EaselHome {
    private const val TAG = "EaselHome"
    private fun prefs(c: Context) = c.getSharedPreferences("easel_home", Context.MODE_PRIVATE)

    private fun norm(x: String): String {
        var u = x.trim().trimEnd('/')
        if (u.isNotEmpty() && !u.startsWith("http://") && !u.startsWith("https://")) u = "http://$u"
        return u
    }
    /** All saved addresses (1.57: several allowed, e.g. home Wi-Fi and Tailscale). */
    fun urls(c: Context): List<String> =
        prefs(c).getString("url", "")!!.split(Regex("[\\s,;]+")).map { norm(it) }.filter { it.isNotEmpty() }.distinct()

    @Volatile private var picked: String? = null
    @Volatile private var pickedAt = 0L
    private fun forget() { picked = null; pickedAt = 0L }

    /** The address that answers right now: the last good one first, then the others. Any HTTP answer counts. */
    fun url(c: Context): String {
        val all = urls(c)
        if (all.size <= 1) return all.firstOrNull() ?: ""
        picked?.let { if (it in all && System.currentTimeMillis() - pickedAt < 120_000) return it }
        val last = prefs(c).getString("last_ok", "")
        val order = all.sortedBy { if (it == last) 0 else 1 }
        for (u in order) {
            try {
                val conn = URL("$u/v1/models").openConnection() as HttpURLConnection
                conn.connectTimeout = 2500; conn.readTimeout = 5000
                if (key(c).isNotEmpty()) conn.setRequestProperty("Authorization", "Bearer " + key(c))
                conn.responseCode
                conn.disconnect()
                picked = u; pickedAt = System.currentTimeMillis()
                prefs(c).edit().putString("last_ok", u).apply()
                return u
            } catch (e: Exception) { Log.i(TAG, "no answer from $u: ${e.message}") }
        }
        return order.first()
    }
    fun key(c: Context) = prefs(c).getString("key", "")!!.trim()
    fun model(c: Context) = prefs(c).getString("model", "")!!.trim()
    fun enabled(c: Context) = prefs(c).getBoolean("on", false) && urls(c).isNotEmpty()

    fun save(c: Context, url: String, key: String, model: String, on: Boolean) {
        prefs(c).edit().putString("url", url.trim()).putString("key", key.trim()).putString("model", model.trim()).putBoolean("on", on).apply()
        forget()
    }

    /** Settings for the page (the key is never sent back, only whether one is set). */
    fun info(c: Context): JSONObject = JSONObject()
        .put("on", prefs(c).getBoolean("on", false)).put("url", prefs(c).getString("url", "") ?: "")
        .put("model", model(c)).put("has_key", key(c).isNotEmpty()).put("enabled", enabled(c))

    private fun open(c: Context, path: String, connectMs: Int, readMs: Int): HttpURLConnection {
        val conn = URL(url(c) + path).openConnection() as HttpURLConnection
        conn.connectTimeout = connectMs; conn.readTimeout = readMs
        if (key(c).isNotEmpty()) conn.setRequestProperty("Authorization", "Bearer " + key(c))
        return conn
    }

    /** One chat answer from the server, or null when it cannot be reached or fails. */
    fun chat(c: Context, system: String, user: String, maxTokens: Int, timeoutSec: Long, greedy: Boolean, sampling: JSONObject?): String? {
        if (!enabled(c)) return null
        return try {
            val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", user))
            val req = JSONObject().put("model", model(c).ifEmpty { "local" }).put("messages", msgs)
                .put("max_tokens", maxTokens).put("stream", false)
            if (greedy) req.put("temperature", 0.0)
            else {
                req.put("temperature", sampling?.optDouble("temperature", 0.8) ?: 0.8)
                sampling?.let { s ->
                    if (s.has("top_k")) req.put("top_k", s.optInt("top_k"))
                    if (s.has("penalty")) req.put("repeat_penalty", s.optDouble("penalty"))
                    if (s.has("top_p")) req.put("top_p", s.optDouble("top_p"))
                }
            }
            // a home computer without a graphics card is slower than a phone at reading a long prompt: wait at least 10 minutes
            val conn = open(c, "/v1/chat/completions", 6000, (maxOf(timeoutSec, 600L) * 1000).toInt())
            conn.requestMethod = "POST"; conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(req.toString().toByteArray()) }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) { Log.w(TAG, "server answered $code: ${body.take(200)}"); return null }
            val text = JSONObject(body).getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content", "")
            text.replace(Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL), "").trim().ifEmpty { null }
        } catch (e: Exception) {
            Log.w(TAG, "home server chat failed: ${e.message}"); forget(); null
        }
    }

    /** Checks the saved server: reachable, key accepted, a short answer, and the speed. */
    fun test(c: Context): JSONObject {
        val out = JSONObject()
        if (urls(c).isEmpty()) return out.put("ok", false).put("error", "No server address saved yet.")
        forget()
        try {
            out.put("via", url(c))
            val t0 = System.currentTimeMillis()
            val conn = open(c, "/v1/models", 6000, 15000)
            val code = conn.responseCode
            if (code == 401 || code == 403) return out.put("ok", false).put("error", "The server answered, but the key was refused.")
            if (code !in 200..299) return out.put("ok", false).put("error", "The server answered with error $code.")
            val body = conn.inputStream.bufferedReader().readText()
            val name = runCatching { JSONObject(body).getJSONArray("data").getJSONObject(0).optString("id") }.getOrDefault("")
            out.put("model", name).put("ping_ms", System.currentTimeMillis() - t0)
            val t1 = System.currentTimeMillis()
            val a = chat(c, "Answer in one short sentence.", "Say hello and name the story genre you like best.", 40, 120, true, null)
                ?: return out.put("ok", false).put("error", "The server is reachable but did not answer a chat request.")
            return out.put("ok", true).put("reply", a.take(160)).put("chat_ms", System.currentTimeMillis() - t1)
        } catch (e: Exception) {
            return out.put("ok", false).put("error", "No answer from " + urls(c).joinToString(" or ") + " (${e.message}). At home: is the PC awake? Away: is Tailscale on?")
        }
    }
}
