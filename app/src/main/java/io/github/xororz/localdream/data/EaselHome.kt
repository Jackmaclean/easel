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
    // 1.83: with an address saved, the home server is the default (it was off until switched on)
    fun enabled(c: Context) = prefs(c).getBoolean("on", true) && urls(c).isNotEmpty()

    // 1.87: a home server that fails to answer in time is skipped for a while (15 minutes; pref "skip_minutes", 0 = never
    // skip). The home computer can be busy with other work for hours; without this every job waited minutes and then failed.
    @Volatile private var busyUntil = 0L
    fun busy() = System.currentTimeMillis() < busyUntil
    fun busyMinutesLeft() = ((busyUntil - System.currentTimeMillis()) / 60_000L + 1).coerceAtLeast(0)
    // 1.93: default 0 = never skip (the user wants the home server whenever it is detected).
    fun markBusy(c: Context) { val m = prefs(c).getInt("skip_minutes", 0); if (m > 0) busyUntil = System.currentTimeMillis() + m * 60_000L }
    fun clearBusy() { busyUntil = 0L }

    @Volatile private var detectedOk = false
    @Volatile private var detectedAt = 0L
    /**
     * Is the home server there right now? Asks each saved address for /health (answers at once, also when the server
     * is busy). A yes is kept for 20 seconds, a no for 5.
     */
    fun detect(c: Context): Boolean {
        if (!enabled(c)) return false
        val age = System.currentTimeMillis() - detectedAt
        if (age < (if (detectedOk) 20_000 else 5_000)) return detectedOk
        val all = urls(c); val last = prefs(c).getString("last_ok", "")
        var ok = false
        for (u in all.sortedBy { if (it == last) 0 else 1 }) {
            try {
                val conn = URL("$u/health").openConnection() as HttpURLConnection
                conn.connectTimeout = 2500; conn.readTimeout = 4000
                conn.responseCode; conn.disconnect()
                picked = u; pickedAt = System.currentTimeMillis()
                if (u != last) prefs(c).edit().putString("last_ok", u).apply()
                ok = true; break
            } catch (e: Exception) { Log.i(TAG, "home server not at $u: ${e.message}") }
        }
        detectedOk = ok; detectedAt = System.currentTimeMillis()
        return ok
    }

    @Volatile private var warmedAt = 0L
    /**
     * NOT CALLED since 1.84: the user wants the home server touched only when a job needs it, not when an app is open.
     * Wakes the home server: one tiny question to the language model and one to the vision model, in the background.
     * The keeper on the home computer then holds the models in memory for its warm time. At most once in 4 minutes.
     */
    fun warm(c: Context) {
        if (!enabled(c) || System.currentTimeMillis() - warmedAt < 240_000) return
        warmedAt = System.currentTimeMillis()
        val app = c.applicationContext
        Thread {
            try {
                if (!detect(app)) return@Thread
                for ((base, model) in listOf(url(app) to model(app).ifEmpty { "local" }, visionUrl(app) to "vision")) {
                    try {
                        val conn = URL("$base/v1/chat/completions").openConnection() as HttpURLConnection
                        conn.connectTimeout = 4000; conn.readTimeout = 180_000
                        conn.requestMethod = "POST"; conn.doOutput = true
                        conn.setRequestProperty("Content-Type", "application/json")
                        if (key(app).isNotEmpty()) conn.setRequestProperty("Authorization", "Bearer " + key(app))
                        val req = JSONObject().put("model", model).put("max_tokens", 1).put("stream", false).put("temperature", 0.0)
                            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", "hi")))
                        conn.outputStream.use { it.write(req.toString().toByteArray()) }
                        conn.responseCode; conn.disconnect()
                    } catch (e: Exception) { Log.i(TAG, "warm call to $base failed: ${e.message}") }
                }
            } catch (_: Exception) {}
        }.apply { isDaemon = true }.start()
    }

    fun save(c: Context, url: String, key: String, model: String, on: Boolean) {
        prefs(c).edit().putString("url", url.trim()).putString("key", key.trim()).putString("model", model.trim()).putBoolean("on", on).apply()
        forget(); clearBusy(); detectedAt = 0L; slotsKnown = -1   // saving the settings makes Easel try the home server again at once
    }

    /** Settings for the page (the key is never sent back, only whether one is set). */
    fun info(c: Context): JSONObject = JSONObject()
        .put("on", prefs(c).getBoolean("on", true)).put("url", prefs(c).getString("url", "") ?: "")
        .put("model", model(c)).put("has_key", key(c).isNotEmpty()).put("enabled", enabled(c))
        .put("vision_port", prefs(c).getInt("vision_port", 8081))

    private fun open(c: Context, path: String, connectMs: Int, readMs: Int): HttpURLConnection {
        val conn = URL(url(c) + path).openConnection() as HttpURLConnection
        conn.connectTimeout = connectMs; conn.readTimeout = readMs
        if (key(c).isNotEmpty()) conn.setRequestProperty("Authorization", "Bearer " + key(c))
        return conn
    }

    /** One chat answer from the server, or null when it cannot be reached or fails. */
    @Volatile private var slotsKnown = -1
    @Volatile private var slotsAt = 0L
    /** 1.91: how many answer slots the home server has (llama-server /props). Asked at most once in 10 minutes. */
    fun slots(c: Context): Int {
        if (slotsKnown >= 0 && System.currentTimeMillis() - slotsAt < 600_000) return slotsKnown
        slotsKnown = try {
            val conn = open(c, "/props", 2500, 4000)
            if (conn.responseCode in 200..299) JSONObject(conn.inputStream.bufferedReader().readText()).optInt("total_slots", 1) else 1
        } catch (e: Exception) { 1 }
        slotsAt = System.currentTimeMillis()
        return slotsKnown
    }

    /**
     * slot: 1.91. With two slots on the home server, story turns always use slot 0 and every other job uses slot 1, so the
     * long world text of a story stays read in slot 0 and the next turn reads only the new part. With one slot, every
     * short job between two turns pushed the world text out, and each turn read about 3000 tokens again.
     */
    fun chat(c: Context, system: String, user: String, maxTokens: Int, timeoutSec: Long, greedy: Boolean, sampling: JSONObject?, slot: Int = 1,
             onText: ((String) -> Unit)? = null): String? {
        if (!enabled(c)) return null
        return try {
            val msgs = JSONArray().put(JSONObject().put("role", "system").put("content", system))
                .put(JSONObject().put("role", "user").put("content", user))
            val req = JSONObject().put("model", model(c).ifEmpty { "local" }).put("messages", msgs)
                .put("max_tokens", maxTokens).put("stream", onText != null)   // 1.112: a story turn streams, so the text shows while written
                // 1.91: no hidden "thinking" text before the answer (Qwen3 thinks by default; that costs time and tokens)
                .put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
                .put("cache_prompt", true)
            if (slots(c) >= 2) req.put("id_slot", if (slot == 0) 0 else 1)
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
            // 1.86: a short job (picture tags, an edit plan) waits at most 4 minutes: a cold start took about 1 minute in
            // tests, and a 9-minute wait was seen when the home computer was short of memory. A long job (a story turn)
            // keeps the 10-minute limit. Before, every job waited up to 10 minutes.
            val conn = open(c, "/v1/chat/completions", 6000, ((if (maxTokens <= 220) 120L else maxOf(timeoutSec, 600L)) * 1000).toInt())   // 1.87: 2 minutes for a short job (a cold start took 1)
            conn.requestMethod = "POST"; conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            conn.outputStream.use { it.write(req.toString().toByteArray()) }
            val code = conn.responseCode
            if (code in 200..299 && onText != null) {
                // server-sent events: "data: {choices:[{delta:{content}}]}" lines, then "data: [DONE]"
                val acc = StringBuilder(); var last = 0L
                conn.inputStream.bufferedReader().useLines { lines ->
                    for (l in lines) {
                        if (!l.startsWith("data:")) continue
                        val d = l.removePrefix("data:").trim()
                        if (d == "[DONE]") break
                        val piece = runCatching { JSONObject(d).getJSONArray("choices").getJSONObject(0).optJSONObject("delta")?.optString("content", "") }.getOrNull().orEmpty()
                        if (piece.isEmpty()) continue
                        acc.append(piece)
                        val now = System.currentTimeMillis()
                        if (now - last > 250) { last = now; runCatching { onText(acc.toString()) } }
                    }
                }
                return acc.toString().replace(Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL), "").trim().ifEmpty { null }
            }
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) { Log.w(TAG, "server answered $code: ${body.take(200)}"); return null }
            val text = JSONObject(body).getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content", "")
            text.replace(Regex("<think>.*?</think>", RegexOption.DOT_MATCHES_ALL), "").trim().ifEmpty { null }
        } catch (e: Exception) {
            Log.w(TAG, "home server chat failed: ${e.message}"); forget()
            if (e is java.net.SocketTimeoutException) markBusy(c)
            null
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
            return out.put("ok", true).put("reply", a.take(160)).put("chat_ms", System.currentTimeMillis() - t1).put("vision", visionOk(c))
        } catch (e: Exception) {
            return out.put("ok", false).put("error", "No answer from " + urls(c).joinToString(" or ") + " (${e.message}). At home: is the PC awake? Away: is Tailscale on?")
        }
    }

    // ---- Vision (1.59): a second, small model on the same computer that can look at a picture and point at things.
    fun visionUrl(c: Context): String {
        val b = url(c); if (b.isEmpty()) return ""
        return Regex(":\\d+$").replace(b, "") + ":" + prefs(c).getInt("vision_port", 8081)
    }
    @Volatile private var visionDownUntil = 0L

    /** Is the vision model reachable right now? (for the settings page) */
    fun visionOk(c: Context): Boolean = try {
        val conn = URL(visionUrl(c) + "/v1/models").openConnection() as HttpURLConnection
        conn.connectTimeout = 3000; conn.readTimeout = 6000
        if (key(c).isNotEmpty()) conn.setRequestProperty("Authorization", "Bearer " + key(c))
        val ok = conn.responseCode in 200..299; conn.disconnect(); if (ok) visionDownUntil = 0L; ok
    } catch (e: Exception) { false }

    /**
     * Asks the vision model where the thing is that an edit instruction is about.
     * Returns x1, y1, x2, y2 as fractions of the picture (0..1), or null when there is no vision model or no answer.
     */
    /**
     * The picture as the vision model gets it. 1.82: 640 px on the long side (was 896). Measured on the home server: reading
     * the picture took about 39 s at 896 and 23 s at 640, and the areas found were as good. The style check uses the very
     * same picture bytes, so the server already has the picture and answers in a few seconds.
     */
    fun visionSide(c: Context) = prefs(c).getInt("vision_side", 640).coerceIn(384, 1024)
    private fun pictureData(c: Context, bmp: android.graphics.Bitmap): String {
        val k = visionSide(c).toFloat() / maxOf(bmp.width, bmp.height)
        val small = if (k < 1f) android.graphics.Bitmap.createScaledBitmap(bmp, (bmp.width * k).toInt(), (bmp.height * k).toInt(), true) else bmp
        val bytes = java.io.ByteArrayOutputStream().also { small.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
        return "data:image/jpeg;base64," + android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
    }

    /** The look of a picture, asked of the vision model: "photo", "painting", "anime" or "pixel". Null when it cannot say. */
    fun look(c: Context, bmp: android.graphics.Bitmap): String? {
        if (!enabled(c) || System.currentTimeMillis() < visionDownUntil || busy() || !detect(c)) return null
        return try {
            val data = pictureData(c, bmp)
            val ask = "What is the visual style of this picture? Reply with one word only, from this list: photo, painting, anime, pixel." +
                " photo = a real photograph or photorealistic render. painting = digital painting, illustration, concept art, 3D game art." +
                " anime = anime, manga or cartoon drawing. pixel = pixel art."
            val content = JSONArray()
                .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", data)))
                .put(JSONObject().put("type", "text").put("text", ask))
            val req = JSONObject().put("model", "vision").put("temperature", 0.0).put("max_tokens", 8).put("stream", false)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
            val conn = URL(visionUrl(c) + "/v1/chat/completions").openConnection() as HttpURLConnection
            conn.connectTimeout = 4000; conn.readTimeout = 90_000
            conn.requestMethod = "POST"; conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            if (key(c).isNotEmpty()) conn.setRequestProperty("Authorization", "Bearer " + key(c))
            conn.outputStream.use { it.write(req.toString().toByteArray()) }
            if (conn.responseCode !in 200..299) return null
            val text = JSONObject(conn.inputStream.bufferedReader().readText()).getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content", "").lowercase()
            Log.i(TAG, "look: ${text.take(40)}")
            parseLook(text)
        } catch (e: Exception) { Log.w(TAG, "look failed: ${e.message}"); null }
    }
    /** 2.33: the looks of the person in a picture as short picture words (hair, face, clothes with colours), read by the vision model. Null when it cannot answer. */
    fun describePerson(c: Context, bmp: android.graphics.Bitmap): String? {
        if (!enabled(c) || busy() || !detect(c)) return null
        return try {
            val ask = "Describe the person in this picture for a painter, as one line of short phrases separated by commas. Order: age group and sex, hair colour, length and style, eye colour, skin, " +
                "marks on the face, then each piece of clothing with its colour. No background, no pose, no mood, no names. At most 35 words."
            val content = JSONArray()
                .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", pictureData(c, bmp))))
                .put(JSONObject().put("type", "text").put("text", ask))
            val req = JSONObject().put("model", "vision").put("temperature", 0.0).put("max_tokens", 90).put("stream", false)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
            val conn = URL(visionUrl(c) + "/v1/chat/completions").openConnection() as HttpURLConnection
            conn.connectTimeout = 4000; conn.readTimeout = 120_000
            conn.requestMethod = "POST"; conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            if (key(c).isNotEmpty()) conn.setRequestProperty("Authorization", "Bearer " + key(c))
            conn.outputStream.use { it.write(req.toString().toByteArray()) }
            if (conn.responseCode !in 200..299) return null
            cleanLooks(JSONObject(conn.inputStream.bufferedReader().readText()).getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content", ""))
        } catch (e: Exception) { Log.w(TAG, "describe failed: ${e.message}"); null }
    }
    fun cleanLooks(text: String): String? = text.substringAfterLast("</think>").replace(Regex("[\\n\\r*\"`]+"), " ").replace(Regex("^\\s*(sure|here|the person|description)[^:]{0,40}:\\s*", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s+"), " ").trim().trimEnd('.', ',').split(' ').take(40).joinToString(" ").takeIf { it.length > 8 && it.contains(',') }
    fun parseLook(text: String): String? = listOf("photo", "painting", "anime", "pixel").map { it to text.lowercase().indexOf(it) }.filter { it.second >= 0 }.minByOrNull { it.second }?.first

    fun locate(c: Context, bmp: android.graphics.Bitmap, instruction: String, target: String, adding: String = ""): FloatArray? {
        if (!enabled(c) || System.currentTimeMillis() < visionDownUntil || busy() || !detect(c)) return null
        return try {
            val data = pictureData(c, bmp)
            // 1.69: adding a thing is a different question. Asked "where is it", the model boxed the thing the new object
            // hangs on (a whole tree for "a lantern hanging from the tree"). So for an add it is asked for the spot, at object size.
            val ask = if (adding.isNotBlank())
                "A user wants to ADD something new to this picture: " + adding.take(200) + ". Instruction: \"" + instruction.take(300) + "\"." +
                " Choose the place where the new object should be painted. Give a box about the size the new object should have in this picture" +
                " (usually small), in a sensible free spot that fits the instruction. Do NOT box an object that is already in the picture." +
                " Reply with JSON only: {\"bbox_2d\":[x1,y1,x2,y2],\"label\":\"place\"}." +
                " Coordinates are whole numbers from 0 to 1000, relative to the picture width and height."
            else "A user wants to edit this picture. Instruction: \"" + instruction.take(300) + "\"." +
                (if (target.isNotBlank()) " The thing to find: " + target + "." else "") +
                " Find the one object or area that must be changed." +
                " Reply with JSON only: {\"bbox_2d\":[x1,y1,x2,y2],\"label\":\"name\"}." +
                " Coordinates are whole numbers from 0 to 1000, relative to the picture width and height. If it is not in the picture, reply {\"bbox_2d\":null}."
            val content = JSONArray()
                .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", data)))
                .put(JSONObject().put("type", "text").put("text", ask))
            val req = JSONObject().put("model", "vision").put("temperature", 0.0).put("max_tokens", 120).put("stream", false)
                .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
            val conn = URL(visionUrl(c) + "/v1/chat/completions").openConnection() as HttpURLConnection
            conn.connectTimeout = 4000; conn.readTimeout = 90_000
            conn.requestMethod = "POST"; conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            if (key(c).isNotEmpty()) conn.setRequestProperty("Authorization", "Bearer " + key(c))
            conn.outputStream.use { it.write(req.toString().toByteArray()) }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
            if (code !in 200..299) { Log.w(TAG, "vision answered $code: ${body.take(200)}"); return null }
            val text = JSONObject(body).getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content", "")
            Log.i(TAG, "vision: ${text.take(200)}")
            val kk = visionSide(c).toFloat() / maxOf(bmp.width, bmp.height)   // the size the picture was sent at
            parseBox(text, if (kk < 1f) (bmp.width * kk).toInt() else bmp.width, if (kk < 1f) (bmp.height * kk).toInt() else bmp.height)
        } catch (e: java.net.ConnectException) { visionDownUntil = System.currentTimeMillis() + 60_000; Log.i(TAG, "no vision model: ${e.message}"); null
        } catch (e: java.net.SocketTimeoutException) { visionDownUntil = System.currentTimeMillis() + 60_000; markBusy(c); Log.i(TAG, "vision timeout: ${e.message}"); null
        } catch (e: Exception) { Log.w(TAG, "vision failed: ${e.message}"); null }
    }

    /** Reads four numbers from the model's answer. Accepts 0..1, 0..1000 (asked for) and pixels of the sent picture. */
    fun parseBox(text: String, w: Int, h: Int): FloatArray? {
        // start at the bracket after "bbox_2d" (the 2 in that name is not a coordinate)
        val key = text.indexOf("bbox")
        val from = if (key < 0) 0 else text.indexOf('[', key).let { if (it < 0) (key + 7).coerceAtMost(text.length) else it }
        val n = Regex("-?\\d+(?:\\.\\d+)?").findAll(text.substring(from)).map { it.value.toFloat() }.take(4).toList()
        if (n.size < 4) return null
        val mx = n.max()
        val f = when {
            mx <= 1.0f -> floatArrayOf(n[0], n[1], n[2], n[3])
            mx <= 1000f -> floatArrayOf(n[0] / 1000f, n[1] / 1000f, n[2] / 1000f, n[3] / 1000f)
            else -> floatArrayOf(n[0] / w, n[1] / h, n[2] / w, n[3] / h)
        }
        val x1 = minOf(f[0], f[2]).coerceIn(0f, 1f); val x2 = maxOf(f[0], f[2]).coerceIn(0f, 1f)
        val y1 = minOf(f[1], f[3]).coerceIn(0f, 1f); val y2 = maxOf(f[1], f[3]).coerceIn(0f, 1f)
        val area = (x2 - x1) * (y2 - y1)
        if (x2 - x1 < 0.01f || y2 - y1 < 0.01f || area > 0.97f) return null
        return floatArrayOf(x1, y1, x2, y2)
    }
}
