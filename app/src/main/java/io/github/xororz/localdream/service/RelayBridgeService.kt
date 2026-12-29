package io.github.xororz.localdream.service

import android.app.Notification
import android.graphics.Bitmap
import io.github.xororz.localdream.data.LoraLibrary
import kotlinx.coroutines.sync.withLock
import java.io.File
import kotlin.math.max
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import io.github.xororz.localdream.MainActivity
import io.github.xororz.localdream.R
import io.github.xororz.localdream.remote.RemoteProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Easel "Claude link": pulls generation jobs from the relay (a small web
 * service Claude talks to) and runs them on this phone through the existing
 * host-mode control API (127.0.0.1:8808) and native backend (127.0.0.1:8081).
 * The phone only makes outgoing connections; nothing is opened to the internet.
 */
class RelayBridgeService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var loopJob: Job? = null
    private var watchJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private val jsonType = "application/json".toMediaType()
    private val relayClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(70, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()
    private val localClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.MINUTES)
        .build()

    private val control = "http://127.0.0.1:${RemoteProtocol.CONTROL_PORT}"
    private val backend = "http://127.0.0.1:${RemoteProtocol.GENERATION_PORT}"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        io.github.xororz.localdream.data.EaselKeys.load(this)
        super.onCreate()
        runCatching { io.github.xororz.localdream.data.EaselCards.refreshWear(this) }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Claude link", NotificationManager.IMPORTANCE_LOW),
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_APPROVE || intent?.action == ACTION_DENY) {
            val rid = intent.getIntExtra(EXTRA_RID, -1)
            pending[rid]?.complete(intent.action == ACTION_APPROVE)
            if (loopJob?.isActive == true) return START_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, false).apply()
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startForeground(
                NOTIFICATION_ID,
                notification("Connecting to Claude…"),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } catch (e: Exception) {
            // Never crash the app over this: stop quietly, the app restarts the link when opened.
            Log.e(TAG, "startForeground rejected", e)
            stopSelf()
            return START_NOT_STICKY
        }
        // Host mode provides the local control API the bridge drives.
        try {
            RemoteHostService.start(this)
        } catch (e: Exception) {
            Log.e(TAG, "could not start host mode", e)
        }
        if (wakeLock == null) {
            wakeLock = (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "easel:relay").apply {
                    setReferenceCounted(false)
                    acquire()
                }
        }
        if (loopJob?.isActive != true) loopJob = scope.launch { runLoop() }
        return START_STICKY
    }

    // Android may cap foreground time. If it ever does, stop cleanly instead of crashing.
    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "foreground time limit reached (type=$fgsType)")
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        _state.value = "Off"
        loopJob?.cancel()
        scope.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }

    // ------------------------------------------------------------------ loop

    private suspend fun runLoop() {
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val base = prefs.getString(KEY_URL, "")!!.trimEnd('/')
        val token = prefs.getString(KEY_TOKEN, "")!!.trim()
        if (base.isEmpty() || token.isEmpty()) {
            setState("Missing relay address or token")
            stopSelf()
            return
        }
        val relay = "$base/p/$token"
        var lastHello = 0L
        var failures = 0
        // Give host mode a moment to open its control port.
        delay(1500)
        // A job that was running when Easel died must end with an error, never hang.
        EaselDiag.takeOrphanJob(this)?.let { orphan ->
            val why = EaselDiag.exitHistory(this, 1).optJSONObject(0)
            val msg = "Easel restarted while this job was running" +
                (why?.let { " (last exit: ${it.optString("reason")}, ${it.optString("time")}, pss ${it.optInt("pss_mb")} MB)" } ?: "") +
                ". Engine log before the restart: " + EaselDiag.savedEngineLog(this).takeLast(12).joinToString(" | ")
            runCatching { post("$relay/result/$orphan", JSONObject().put("error", msg.take(1900))) }
        }
        // Status report on its own timer, so Claude still sees progress and the engine log
        // while a long job runs (the job loop below is busy then).
        scope.launch {
            while (isActive) {
                runCatching { sendHello(relay) }
                delay(30_000)
            }
        }
        while (scope.isActive) {
            try {
                if (System.currentTimeMillis() - lastHello > 60_000) {
                    lastHello = System.currentTimeMillis()
                    if (EaselImport.watchTree(this@RelayBridgeService) != null && watchJob?.isActive != true) {
                        watchJob = scope.launch {
                            runCatching { EaselImport.scanWatchFolder(this@RelayBridgeService) }
                                .onFailure { Log.w(TAG, "watch scan failed", it) }
                        }
                    }
                }
                setState("Online — waiting for Claude")
                val req = Request.Builder().url("$relay/next?wait=25").get().build()
                val job: JSONObject? = relayClient.newCall(req).execute().use { resp ->
                    when (resp.code) {
                        204 -> null
                        404 -> throw IllegalStateException("Relay rejected the token")
                        200 -> JSONObject(resp.body!!.string())
                        else -> throw RuntimeException("Relay HTTP ${resp.code}")
                    }
                }
                failures = 0
                if (job != null) runJob(relay, job)
            } catch (e: IllegalStateException) {
                prefs.edit().putBoolean(KEY_ENABLED, false).apply()
                setState(e.message ?: "Stopped")
                stopSelf()
                return
            } catch (e: Exception) {
                failures++
                Log.w(TAG, "relay loop error", e)
                setState("Reconnecting… (${e.javaClass.simpleName})")
                delay((5_000L * failures).coerceAtMost(60_000L))
            }
        }
    }

    private fun sendHello(relay: String) {
        val catalog = try {
            getJson("$control${RemoteProtocol.PATH_MODELS}")
        } catch (e: Exception) {
            JSONObject().put("error", "host mode not ready: ${e.message}")
        }
        val status = try {
            getJson("$control${RemoteProtocol.PATH_STATUS}")
        } catch (e: Exception) {
            JSONObject()
        }
        val models = JSONArray()
        catalog.optJSONArray("models")?.let { arr ->
            for (i in 0 until arr.length()) {
                val m = arr.getJSONObject(i)
                val mid = m.optString("id")
                models.put(
                    JSONObject()
                        .put("id", mid)
                        .put("name", m.optString("name"))
                        .put("custom", m.optBoolean("is_custom"))
                        .put("gpu_cpu", m.optBoolean("run_on_cpu"))
                        .put("inpaint", io.github.xororz.localdream.data.EaselModels.isInpaint(this, mid))
                        .put("size", m.optInt("generation_size", 512))
                        .put("note", EaselTools.modelNote(this, mid) ?: JSONObject.NULL)
                        .put("defaults", m.optJSONObject("defaults")),
                )
            }
        }
        val upscalers = JSONArray().put("easel")
        for (uid in listOf("upscaler_anime", "upscaler_realistic")) {
            if (io.github.xororz.localdream.data.Model.isUpscalerDownloaded(this, uid)) upscalers.put(uid)
        }
        val body = JSONObject()
            .put("app", "Easel ${io.github.xororz.localdream.BuildConfig.VERSION_NAME}")
            .put("models", models)
            .put("img2img", catalog.optBoolean("use_img2img", true))
            .put("controlnets", JSONArray(io.github.xororz.localdream.data.EaselControl.types.filter { io.github.xororz.localdream.data.EaselControl.installed(this, it.id) }.map { it.id }))
            .put("loaded", status)
            .put("engine_log", org.json.JSONArray(BackendService.engineLog(60)))
            .put("lora_log", org.json.JSONArray(BackendService.loraLog()))
            .put("edit_log", org.json.JSONArray(EaselTools.EditLog.all()))
            .put("exit_history", EaselDiag.exitHistory(this, 5))
            .put("engine_exits", EaselDiag.engineExits(this))
            .put("engine_log_before_restart", org.json.JSONArray(EaselDiag.savedEngineLog(this)))
            .put("schedulers", JSONArray(SCHEDULERS))
            .put("loras", EaselTools.loraCards(this))
            .put("upscalers", upscalers)
            .put("styles", io.github.xororz.localdream.data.EaselStyles.styleJsonForCatalog(this))
            .put("tools", JSONArray(EaselToolSchemas.JSON))
            .put(
                "note",
                "loras: pass [{name, weight}] using names above; top_tags are the LoRA's trained tags (use the " +
                    "first ones as trigger words). Changing the LoRA set adds ~30-40 s once. Every result is also " +
                    "kept inside Easel (Gallery, folder From Claude and Grok); not copied to the phone gallery unless Geoffrey saves them. SPEED (SDXL on this phone, CPU): about 28 s per step at CFG 1; CFG above 1 doubles it. A new LoRA set is merged once before painting (about 75 s per LoRA file); the same set again is fast. Pony LoRAs (*_pony) are made for Pony models and do little on other models. Non-square sizes still paint the full 1024x1024, so they are not faster.",
            )
        post("$relay/hello", body)
    }

    // ------------------------------------------------------------------ jobs

    private suspend fun runJob(relay: String, job: JSONObject) {
        val id = job.getString("id")
        val kind = job.optString("kind")
        val p = job.getJSONObject("params")
        val started = System.currentTimeMillis()
        EaselDiag.markJob(this, id)
        EaselDiag.saveEngineLog(this)
        val view = describe(id, kind, p)
        current.value = view
        var outcome = "done"
        try {
            if (cancelId == id) throw RuntimeException("cancelled")
            val (image, meta) = when (kind) {
                "install_lora", "install_model", "install_embedding" -> installJob(relay, id, kind, p)
                "install_controlnet" -> installControlJob(relay, id, p)
                "save_style" -> saveStyleJob(p)
                "get_cards" -> null to io.github.xororz.localdream.data.EaselCards.dump(this)
                "set_card" -> null to io.github.xororz.localdream.data.EaselCards.setFromJson(this, p)
                "edit_with_words" -> editWordsJob(id, p)   // takes the engine lock itself (inside the Stories painter)
                "speed_probe" -> speedProbeJob(relay, id, p)
                "bake_lora" -> bakeLoraJob(relay, id, p)
                else -> {
                    // engine jobs wait their turn if the studio is painting
                    if (EaselEngine.owner.value != null) setState("Job $id: waiting for the studio to finish")
                    EaselEngine.use(EaselEngine.CLAUDE) {
                        when (kind) {
                            "postprocess" -> postprocessJob(id, p)
                            "make_sheet" -> sheetJob(id, p)
                            else -> generateJob(relay, id, p, started)
                        }
                    }
                }
            }
            meta.put("total_time_s", (System.currentTimeMillis() - started) / 1000.0)
            val result = JSONObject().put("meta", meta)
            image?.let { result.put("png_b64", it) }
            post("$relay/result/$id", result)
            setState("Job $id: done")
        } catch (e: Exception) {
            val cancelledHere = cancelId == id
            Log.e(TAG, "job $id failed", e)
            outcome = if (cancelledHere) "cancelled by you" else "failed: " + (e.message ?: e.toString()).take(120)
            runCatching { post("$relay/result/$id", JSONObject().put("error", if (cancelledHere) "Cancelled on the phone by Geoffrey (Claude tab). Do not retry unless he asks." else e.message ?: e.toString())) }
            setState(if (cancelledHere) "Job $id: cancelled by you" else "Job $id failed: ${e.message}")
        } finally {
            if (cancelId == id) cancelId = null
            activeCall = null
            current.value = null
            recent.value = (listOf(view.copy(finished = System.currentTimeMillis(), outcome = outcome)) + recent.value).take(12)
            EaselDiag.markJob(this, null)
        }
    }

    private fun sourceImage(p: JSONObject, w: Int, h: Int): Bitmap? {
        p.optString("init_svg").takeIf { it.isNotBlank() }?.let { return EaselTools.renderSvg(it, w, h) }
        p.optString("init_url").takeIf { it.isNotBlank() }?.let { return EaselTools.fit(EaselTools.fetchImage(it), w, h) }
        p.optString("source_job_id").takeIf { it.isNotBlank() }?.let { sid ->
            return EaselTools.fit(
                EaselTools.cachedResult(this, sid) ?: throw IllegalArgumentException("unknown source_job_id $sid"), w, h,
            )
        }
        p.optString("init_image_b64").takeIf { it.isNotBlank() }?.let { return EaselTools.fit(EaselTools.decodeB64(it), w, h) }
        return null
    }

    /** Applies a saved style: explicit job params win; LoRAs are merged by name. */
    private fun applyStyle(pIn: JSONObject): JSONObject {
        val name = pIn.optString("style").takeIf { it.isNotBlank() } ?: return pIn
        val st = io.github.xororz.localdream.data.EaselStyles.get(this, name)
            ?: throw IllegalArgumentException("unknown style '$name' (have: ${io.github.xororz.localdream.data.EaselStyles.names(this)})")
        val p = JSONObject(pIn.toString())
        for (k in listOf("model", "steps", "cfg", "scheduler", "width", "height", "seed")) {
            if (!p.has(k) && st.has(k)) p.put(k, st.get(k))
        }
        p.put("prompt", io.github.xororz.localdream.data.EaselStyles.wrap(p.getString("prompt"), st))
        p.put("negative_prompt", io.github.xororz.localdream.data.EaselStyles.negative(p.optString("negative_prompt"), st))
        val merged = LinkedHashMap<String, JSONObject>()
        st.optJSONArray("loras")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { merged[it.optString("name").lowercase()] = it } }
        val own = when (val v = p.opt("loras")) { is JSONArray -> v; is String -> if (v.isBlank()) null else JSONArray(v); else -> null }
        own?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { merged[it.optString("name").lowercase()] = it } }
        if (merged.isNotEmpty()) p.put("loras", JSONArray(merged.values.toList()))
        return p
    }

    private fun saveStyleJob(p: JSONObject): Pair<String?, JSONObject> {
        val name = p.getString("name").trim()
        require(name.isNotEmpty()) { "style needs a name" }
        if (p.optBoolean("delete")) {
            io.github.xororz.localdream.data.EaselStyles.delete(this, name)
            return null to JSONObject().put("deleted", name)
        }
        val st = JSONObject()
        for (k in listOf("prefix", "suffix", "negative", "model", "steps", "cfg", "scheduler", "width", "height", "seed", "loras", "notes")) {
            if (p.has(k)) st.put(k, p.get(k))
        }
        io.github.xororz.localdream.data.EaselStyles.save(this, name, st)
        return null to JSONObject().put("saved", name).put("style", st)
    }

    private suspend fun generateJob(relay: String, id: String, pIn: JSONObject, started: Long): Pair<String?, JSONObject> {
        val p = applyStyle(pIn)
        val width = p.optInt("width", 512)
        val height = p.optInt("height", 512)
        val status = getJson("$control${RemoteProtocol.PATH_STATUS}")
        val serving = status.optString("serving_model_id").takeIf {
            it.isNotEmpty() && !status.isNull("serving_model_id")
        }
        val model = p.optString("model").takeIf { it.isNotEmpty() }
            ?: serving
            ?: firstModelId()
            ?: throw RuntimeException("No models installed on the phone")
        // Inpainting model with words only: paint the whole of a blank grey canvas (the proven Fix path)
        val src0 = sourceImage(p, width, height)
        val blankInpaint = io.github.xororz.localdream.data.EaselModels.isInpaint(this, model) && src0 == null
        if (blankInpaint) p.put("denoise_strength", 1.0)
        val init = if (blankInpaint) Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.rgb(128, 128, 128)) }
            else src0
        val mask = if (blankInpaint) Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.WHITE) }
            else p.optString("mask_svg").takeIf { it.isNotBlank() }
            ?.let { EaselTools.renderSvg(it, width, height, android.graphics.Color.BLACK) }
        // SDXL runs without LoRAs in this engine: leave them out instead of failing the job
        val sdxl = io.github.xororz.localdream.data.EaselModels.isSdxl(this, model)
        val loras = parseLoras(p)   // SDXL LoRAs are merged by the engine; SD 1.5 ones are skipped there
        var usedControlMode: String? = null
        // ControlNet: the source picture becomes the control picture (and only that, unless asked)
        val ctrlType = p.optString("control_type").takeIf { it.isNotBlank() }
        // 1.107: SDXL layout control (T2I-Adapter): sketch_xl, lineart_xl, canny_xl, depth_xl. Needs a square 1024 picture.
        val A = io.github.xororz.localdream.data.EaselAdapters
        val xlCtrl = if (ctrlType != null && ctrlType in A.ids) {
            if (!sdxl) throw RuntimeException("Control '$ctrlType' works only with SDXL models")
            if (init == null) throw RuntimeException("Control '$ctrlType' needs a source picture (init_image_b64, init_job_id or init_svg)")
            if (!A.installed(this, ctrlType)) throw RuntimeException("Control '$ctrlType' is not installed. Run install_control with types [\"$ctrlType\"] first")
            if (width != 1024 || height != 1024) throw RuntimeException("Control '$ctrlType' needs width 1024 and height 1024")
            A.control(this, "http://" + BackgroundGenerationService.LOCAL_BACKEND_HOST, ctrlType, init,
                p.optDouble("control_scale", Double.NaN).takeIf { !it.isNaN() }?.toFloat(),
                p.optDouble("control_end", Double.NaN).takeIf { !it.isNaN() }?.toFloat())
                ?: throw RuntimeException("Control '$ctrlType' failed: ${A.why}")
        } else null
        if (xlCtrl != null) usedControlMode = ctrlType
        val ctrlPng = if (xlCtrl != null) null else if (ctrlType != null && init != null) {
            if (!io.github.xororz.localdream.data.EaselControl.installed(this, ctrlType)) throw RuntimeException("Control '$ctrlType' is not installed in Easel (Control chip > Install)")
            io.github.xororz.localdream.data.EaselControl.ensureUnetCn(this, model)
            // A drawn line guide (init_svg, little dark ink) goes in as lines directly; edge-finding a
            // drawing would double every stroke. Photos and painted pictures still use edge finding.
            val mode = p.optString("control_mode", "auto").lowercase()
            val asLines = ctrlType in setOf("lineart", "scribble", "softedge") && when (mode) {
                "lines" -> true
                "edges" -> false
                else -> p.optString("init_svg").isNotBlank() && EaselTools.isLineGuide(init)
            }
            usedControlMode = if (ctrlType == "tile") "picture" else if (asLines) "lines" else "edges"
            EaselTools.pngB64(
                if (asLines) EaselTools.linesControl(init, if (ctrlType == "scribble") 2 else 0)
                else io.github.xororz.localdream.data.EaselControl.controlFrom(ctrlType, init),
            )
        } else null
        val initForGen = if ((ctrlPng != null || xlCtrl != null) && !p.optBoolean("control_also_img2img", false)) null else init
        setState("Job $id: loading $model")
        EaselImport.heavy.withLock {
            if (sdxl) ensureModel(model, 1024, 1024, status) else ensureModel(model, width, height, status)
        }

        val batch = p.optInt("batch_count", 1).coerceIn(1, 9)
        val baseSeed = if (p.has("seed") && !p.isNull("seed")) p.getLong("seed") else (Math.random() * 2e9).toLong()
        val images = ArrayList<Bitmap>()
        val seeds = ArrayList<Long>()
        val saved = ArrayList<String>()
        val notes = JSONArray()
        var genSeconds = 0.0
        for (i in 0 until batch) {
            val seed = baseSeed + i
            setState("Job $id: image ${i + 1}/$batch")
            val gen = baseRequest(p, width, height, seed, loras).apply {
                initForGen?.let { put("image", EaselTools.pngB64(it)) }
                (mask?.let { EaselTools.pngB64(it) } ?: p.optString("mask_b64").takeIf { it.isNotEmpty() }?.substringAfter("base64,"))
                    ?.let { if (initForGen != null) put("mask", it) }
                if (xlCtrl != null) {
                    put("control_image", io.github.xororz.localdream.data.EaselPose.b64(xlCtrl.image)).put("control_dir", xlCtrl.dir)
                        .put("control_scale", xlCtrl.scale.toDouble()).put("control_end", xlCtrl.end.toDouble())
                }
                if (ctrlPng != null) {
                    put("control_image", ctrlPng)
                    put("control_dir", io.github.xororz.localdream.data.EaselControl.dir(this@RelayBridgeService, ctrlType!!).absolutePath)
                    put("control_scale", p.optDouble("control_scale", 1.0))
                    for (k in listOf("cn_low_memory", "unet_low_memory", "cn_cpu", "cn_split")) if (p.has(k)) put(k, p.optBoolean(k))
                    for (k in listOf("cn_winograd", "unet_winograd")) if (p.has(k)) put(k, p.optInt(k))
                }
            }
            // 2.33: the same rules as Create and Stories. "tune": false switches them off for this job.
            var want = 0
            if (sdxl && p.optBoolean("tune", true)) {
                EaselTune.apply(this, model, gen, EaselTools.loraNames(p)).takeIf { it.isNotEmpty() && i == 0 }?.let { notes.put("tuned: $it") }
                want = if (p.has("people")) p.optInt("people") else if (initForGen == null) EaselPeople.count(p.getString("prompt")) else 0
                if (want in 2..EaselPeople.MAX && initForGen == null && !gen.has("control_image")) EaselPeople.guide(this, want, width, height, p.getString("prompt"))?.let {
                    gen.put("control_image", io.github.xororz.localdream.data.EaselPose.b64(it.image)).put("control_dir", it.dir).put("control_scale", it.scale.toDouble()).put("control_end", it.end.toDouble())
                    if (i == 0) notes.put("people: skeletons for $want people")
                }
            }
            var r = backendGenerate(relay, id, gen, started, "image ${i + 1}/$batch")
            genSeconds += r.optLong("generation_time_ms") / 1000.0
            if (want in 2..EaselPeople.MAX) EaselPeople.seen(this, backend, EaselTools.decodeB64(r.getString("image")))?.let { got ->
                // a second paint takes minutes: only when asked for ("people_check": true)
                if (got < want && p.optBoolean("people_check", false)) {
                    EaselPeople.guide(this, want, width, height, p.getString("prompt"), firm = true)?.let { gen.put("control_scale", it.scale.toDouble()).put("control_end", it.end.toDouble()) }
                    val r2 = backendGenerate(relay, id, gen.put("seed", seed + 104_729L), started, "second try (a person was missing)")
                    val got2 = EaselPeople.seen(this, backend, EaselTools.decodeB64(r2.getString("image"))) ?: 0
                    if (EaselPeople.better(want, got, got2)) r = r2
                    notes.put("people: $got of $want, second try $got2")
                } else notes.put("people: $got of $want seen")
            }
            var img = EaselTools.decodeB64(r.getString("image"))
            img = afterGenerate(relay, id, p, img, seed, loras, notes, started)
            images.add(img)
            seeds.add(r.optLong("seed", seed))
            val name = "easel_${id}_${i + 1}"
            EaselTools.cacheResult(this, if (batch == 1) id else "${id}_${i + 1}", img, p, r.optLong("seed", seed))
            p.optString("init_svg").takeIf { it.isNotBlank() }?.let { EaselTools.cacheGuide(this, if (batch == 1) id else "${id}_${i + 1}", it) }
            if ((init == null || blankInpaint) && i == 0) {
                io.github.xororz.localdream.data.EaselModels.saveThumb(this, model, img, force = p.optBoolean("set_thumbnail"))
            }
            galleryCopy(img, name)?.let { saved.add(it) }
        }
        val meta = JSONObject()
            .put("model", model)
            .apply { if (ctrlType != null) put("control", JSONObject().put("type", ctrlType).put("mode", usedControlMode ?: JSONObject.NULL).put("scale", p.optDouble("control_scale", 1.0))) }
            .put("seed", seeds.first())
            .put("width", images.first().width)
            .put("height", images.first().height)
            .put("steps", p.optInt("steps", 25))
            .put("cfg", p.optDouble("cfg", 7.0))
            .put("scheduler", p.optString("scheduler", "dpm_karras").ifEmpty { "dpm_karras" })
            .put("loras", p.opt("loras") ?: JSONArray())
            .put("generation_time_s", genSeconds)
            .put("saved_on_phone", JSONArray(saved))
        if (notes.length() > 0) meta.put("notes", notes)
        p.optString("style").takeIf { it.isNotBlank() }?.let { meta.put("style", it).put("final_prompt", p.getString("prompt")) }
        if (batch > 1) {
            meta.put("seeds", JSONArray(seeds))
            meta.put(
                "batch_note",
                "Contact sheet of $batch images, labelled by seed. Each one is cached as source_job_id " +
                    "'${id}_N' (N = 1..$batch) for postprocess or img2img, or re-run a seed at full settings.",
            )
            val sheet = EaselTools.contactSheet(images, seeds.mapIndexed { i, s -> "${i + 1}: $s" })
            return EaselTools.pngB64(sheet) to meta
        }
        return EaselTools.pngB64(images.first()) to meta
    }

    private fun parseLoras(p: JSONObject): JSONArray? {
        val jl = when (val v = p.opt("loras")) {
            is JSONArray -> v
            is String -> if (v.isBlank()) null else JSONArray(v)
            else -> null
        }
        return if (jl != null && jl.length() > 0) LoraLibrary.requestJsonFor(this, jl) else null
    }

    private fun baseRequest(p: JSONObject, w: Int, h: Int, seed: Long, loras: JSONArray?) = JSONObject().apply {
        put("prompt", p.getString("prompt"))
        put("negative_prompt", p.optString("negative_prompt", ""))
        put("steps", p.optInt("steps", 25))
        put("cfg", p.optDouble("cfg", 7.0))
        put("scheduler", p.optString("scheduler", "dpm_karras").ifEmpty { "dpm_karras" })
        put("width", w)
        put("height", h)
        put("use_opencl", p.optBoolean("use_gpu", true))
        if (p.optBoolean("fast_decode", EaselSdxlImport.fastDecode(this@RelayBridgeService))) put("fast_decode", true)
        if (p.optBoolean("fast_encode", EaselSdxlImport.fastEncode(this@RelayBridgeService))) put("fast_encode", true)
        put("denoise_strength", p.optDouble("denoise_strength", 0.6))
        put("output_format", "png")
        put("preview_format", "jpeg")
        put("show_diffusion_process", false)
        put("seed", seed)
        loras?.let { put("loras", it) }
    }

    /** Face fix, seamless tiling, then the shared post-processing steps. */
    private fun afterGenerate(
        relay: String, id: String, p: JSONObject, input: Bitmap, seed: Long, loras: JSONArray?,
        notes: JSONArray, started: Long,
    ): Bitmap {
        var img = input
        val w = img.width
        val h = img.height
        if (p.optBoolean("seamless")) {
            setState("Job $id: making it tile")
            val rolled = EaselTools.rollHalf(img)
            // Soft-edged cross mask and a fresh seed (same seed re-made the seams).
            val mask = EaselTools.softMask(EaselTools.crossMask(w, h, max(24, w / 8)))
            val gen = baseRequest(p, w, h, seed + 7919, loras).apply {
                put("image", EaselTools.pngB64(rolled))
                put("mask", EaselTools.pngB64(mask))
                put("denoise_strength", p.optDouble("seamless_denoise", 0.85))
            }
            img = EaselTools.decodeB64(backendGenerate(relay, id, gen, started, "seamless pass").getString("image"))
            val changed = EaselTools.meanDiff(rolled, img, w / 2 - 8, 0, 16, h)
            if (changed < 2.0) notes.put("seamless: WARNING centre seam barely changed (diff ${"%.1f".format(changed)})")
            notes.put("seamless: tiled pass done (image is shifted by half so its edges wrap)")
        }
        if (p.optBoolean("face_fix")) {
            // 2.32: any picture shape; the box holds the whole head; a repaint that moves or loses the face is not used
            val faces = EaselTools.faceSpots(this, backend, img)
            if (faces.isEmpty()) notes.put("face_fix: no face found")
            for (f in faces.take(3)) {
                val box = EaselTools.faceBoxAspect(f, img.width, img.height, 1f)
                if (box.width() > minOf(img.width, img.height) * 0.75f) { notes.put("face_fix: face already large, skipped"); continue }
                setState("Job $id: fixing a face")
                val side = maxOf(w, h)
                val cut = EaselTools.crop(img, box)
                val up = if (box.width() >= side * 0.6f) null else runCatching { EaselTools.upscale(this, backend, cut) }.getOrNull()
                val crop = Bitmap.createScaledBitmap(up ?: cut, side, side, true)
                val gen = baseRequest(p, side, side, seed + 31, loras).apply {
                    put("prompt", p.optString("face_prompt").ifBlank {
                        // 2.31: only the person and the look, never the whole scene (a scene prompt paints a small scene inside the face box)
                        val pr = p.getString("prompt")
                        (EaselStoryEngine.lookPhrases(pr) + listOf("head and shoulders portrait") + EaselStoryEngine.facePhrases(pr) + listOf("detailed face", "sharp eyes")).distinct().joinToString(", ")
                    })
                    put("image", EaselTools.pngB64(crop))
                    put("mask", EaselTools.pngB64(EaselTools.ovalMask(side, side, EaselTools.FACE_SOLID, EaselTools.FACE_EDGE)))
                    put("soft_inpaint", true)
                    put("denoise_strength", p.optDouble("face_denoise", 0.4))
                }
                val fixed = EaselTools.decodeB64(backendGenerate(relay, id, gen, started, "face fix").getString("image"))
                val held = EaselTools.faceHeld(EaselTools.faceSpots(this, backend, crop).firstOrNull(), EaselTools.faceSpots(this, backend, fixed).firstOrNull())
                val before = EaselTools.facesKept
                if (held) img = EaselTools.pasteFace(img, fixed, box)
                if (!held || EaselTools.facesKept > before) notes.put("face_fix: repaint at ${box.left},${box.top} changed the face, original kept")
                else notes.put("face_fix: repainted face at ${box.left},${box.top} size ${box.width()}")
            }
        }
        return postprocess(p, img, notes, p.optString("init_svg").takeIf { it.isNotBlank() })
    }

    /** Background removal by mode: ai (cut-out model), guide (the guide's outline) or both (keep what both agree on). */
    private fun cutOut(img0: Bitmap, mode: String, guide: String?, defringe: Boolean, notes: JSONArray?): Bitmap {
        var img = img0
        val m = if (mode in setOf("guide", "both") && guide == null) {
            notes?.put("cutout $mode: no guide drawing for this picture, used the AI cut-out")
            "ai"
        } else mode
        val bg = EaselTools.backgroundColor(img)
        if (m == "ai" || m == "both") img = EaselTools.removeBackground(this, backend, img)
        if (m == "guide" || m == "both") img = EaselTools.guideCut(img, guide!!, p0grow)
        if (defringe) img = EaselTools.defringe(img, bg)
        return img
    }
    private var p0grow = 0

    /** Shared post steps: upscale, transparent, trim, exact size, palette. */
    private fun postprocess(p: JSONObject, input: Bitmap, notes: JSONArray, guide: String? = null): Bitmap {
        var img = input
        p0grow = p.optInt("cutout_grow", 0).coerceIn(0, 32)
        val cutMode = p.optString("cutout", "").lowercase().ifBlank { if (p.optBoolean("transparent")) "ai" else "" }
        p.optString("upscale").takeIf { it.isNotBlank() && it != "false" }?.let { u ->
            val uid = if (u == "true" || u == "easel") null else u
            if (uid != null && io.github.xororz.localdream.data.Model.isUpscalerDownloaded(this, uid)) {
                img = kotlinx.coroutines.runBlocking {
                    io.github.xororz.localdream.utils.performUpscale(this@RelayBridgeService, img, uid)
                }
                notes.put("upscaled with $uid to ${img.width}x${img.height}")
            } else {
                img = EaselTools.upscale(this, backend, img)
                notes.put("upscaled with Easel's built-in upscaler to ${img.width}x${img.height}")
            }
        }
        if (p.optBoolean("clean_corners")) {
            val (c, n) = EaselTools.cleanCorners(img); img = c
            notes.put(if (n > 0) "clean_corners: removed $n small corner mark(s)" else "clean_corners: nothing removed (no detached corner marks, or the background is busy)")
        }
        if (cutMode in setOf("ai", "guide", "both")) {
            img = cutOut(img, cutMode, guide, p.optBoolean("defringe", true), notes)
            if (p.optBoolean("clean_corners")) img = EaselTools.cleanCorners(img).first
        }
        if (p.optBoolean("trim")) img = EaselTools.trim(img)
        val ow = p.optInt("out_width", 0)
        val oh = p.optInt("out_height", 0)
        if (ow > 0 || oh > 0) {
            img = EaselTools.fitInto(
                img, if (ow > 0) ow else oh, if (oh > 0) oh else ow,
                p.optDouble("pad", 0.0).toFloat().coerceIn(0f, 0.45f), p.optBoolean("pixel"),
            )
        }
        p.optJSONArray("palette")?.let { arr ->
            img = EaselTools.palette(img, (0 until arr.length()).map { arr.getString(it) })
        }
        p.optJSONArray("nine_patch")?.let { a ->
            if (a.length() == 4) {
                img = EaselTools.ninePatch(img, a.getInt(0), a.getInt(1), a.getInt(2), a.getInt(3))
                notes.put("nine_patch: 1 px marker border added; save the file as name.9.png")
            }
        }
        return img
    }

    /**
     * 1.65: the app's real edit pipeline, for testing from the relay. It is the same code path Easel Stories uses
     * (plan by the language model, find by the home server's vision model or the phone, erase / close-up repaint).
     */
    private suspend fun editWordsJob(id: String, p: JSONObject): Pair<String?, JSONObject> {
        val instruction = p.optString("instruction").trim().ifBlank { throw IllegalArgumentException("need an instruction") }
        val src = p.optString("source_job_id").takeIf { it.isNotBlank() }?.let { EaselTools.cachedResult(this, it) }
            ?: p.optString("image_url").takeIf { it.isNotBlank() }?.let { EaselTools.fetchImage(it) }
            ?: throw IllegalArgumentException("need source_job_id or image_url")
        val dir = EaselStoryEngine.picsDir(this)
        val inFile = java.io.File(dir, "relay_src_$id.png")
        inFile.outputStream().use { src.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        try {
            val world = JSONObject().put("model", p.optString("model").ifBlank { "auto" }).put("style", "").put("face", false).put("name", "relay edit")
            val req = JSONObject().put("world", world).put("tags", p.optString("description").ifBlank { "picture" }).put("turn", 0).put("redo", true)
                .put("file", "relay_edit_$id").put("init_file", inFile.name).put("init_strength", 0.6).put("keep_shape", true).put("edit", instruction)
                .apply { for (k in listOf("pose", "pose_scale", "pose_end", "edit_strength", "clean_remove")) if (p.has(k)) put(k, p.get(k)) }
                .put("settings", JSONObject().put("max_loras", 0).put("face", false).put("use_card", true))
            if (p.has("strength")) req.put("edit_strength", p.optDouble("strength"))
            val steps = JSONArray()
            val r = EaselStoryEngine.paint(this, req) { m -> if (steps.length() == 0 || steps.optString(steps.length() - 1) != m) steps.put(m); setState("Job $id: $m") }
            val outFile = java.io.File(dir, java.io.File(r.optString("file")).name)
            val out = android.graphics.BitmapFactory.decodeFile(outFile.absolutePath) ?: throw RuntimeException("the edit made no picture")
            EaselTools.cacheResult(this, id, out, p)
            val saved = galleryCopy(out, "easel_$id")
            outFile.delete()
            val meta = JSONObject().put("width", out.width).put("height", out.height).put("note", r.optString("note"))
                .put("language_model", io.github.xororz.localdream.data.EaselLlm.lastBy).put("home_server_on", io.github.xororz.localdream.data.EaselHome.enabled(this))
                .put("model", r.optString("model")).put("stages", steps).put("saved_on_phone", saved ?: JSONObject.NULL)
            return EaselTools.pngB64(out) to meta
        } finally { inFile.delete(); java.io.File(dir, inFile.nameWithoutExtension + "_cut.png").delete() }
    }

    private suspend fun postprocessJob(id: String, p: JSONObject): Pair<String?, JSONObject> {
        val src = p.optString("source_job_id").takeIf { it.isNotBlank() }?.let { EaselTools.cachedResult(this, it) }
            ?: p.optString("image_url").takeIf { it.isNotBlank() }?.let { EaselTools.fetchImage(it) }
            ?: p.optString("image_b64").takeIf { it.isNotBlank() }?.let { EaselTools.decodeB64(it) }
            ?: throw IllegalArgumentException("need source_job_id, image_url or image_b64")
        if (p.optBoolean("transparent") || p.optString("cutout").lowercase() in setOf("ai", "both")) {
            // remove_bg runs in the generation backend: make sure one is up.
            val st = getJson("$control${RemoteProtocol.PATH_STATUS}")
            if (st.optString("state") != RemoteProtocol.STATE_RUNNING) {
                val m = firstModelId() ?: throw RuntimeException("No models installed")
                EaselImport.heavy.withLock { ensureModel(m, 512, 512, st) }
            }
        }
        val notes = JSONArray()
        val srcId = p.optString("source_job_id")
        val guide = p.optString("guide_svg").takeIf { it.isNotBlank() }
            ?: srcId.takeIf { it.isNotBlank() }?.let { EaselTools.cachedGuide(this, it) }
        val out = postprocess(p, src, notes, guide)
        EaselTools.cacheResult(this, id, out)
        guide?.let { EaselTools.cacheGuide(this, id, it) }
        val saved = galleryCopy(out, "easel_$id")
        val meta = JSONObject().put("width", out.width).put("height", out.height)
            .put("saved_on_phone", saved ?: JSONObject.NULL)
        if (notes.length() > 0) meta.put("notes", notes)
        return EaselTools.pngB64(out) to meta
    }

    private suspend fun sheetJob(id: String, p: JSONObject): Pair<String?, JSONObject> {
        val ids = p.getJSONArray("job_ids")
        val cutMode = p.optString("cutout", "").lowercase().ifBlank { if (p.optBoolean("transparent")) "ai" else "" }
        val transparent = cutMode in setOf("ai", "guide", "both")
        p0grow = p.optInt("cutout_grow", 0).coerceIn(0, 32)
        val trim = p.optBoolean("trim")
        if (cutMode == "ai" || cutMode == "both") {
            val st = getJson("$control${RemoteProtocol.PATH_STATUS}")
            if (st.optString("state") != RemoteProtocol.STATE_RUNNING) {
                val m = firstModelId() ?: throw RuntimeException("No models installed")
                EaselImport.heavy.withLock { ensureModel(m, 512, 512, st) }
            }
        }
        val imgs = (0 until ids.length()).map { i ->
            val jid = ids.getString(i)
            var b = EaselTools.cachedResult(this, jid) ?: throw IllegalArgumentException("unknown job id $jid (not on the phone)")
            if (p.optBoolean("clean_corners")) b = EaselTools.cleanCorners(b).first
            if (transparent && !EaselTools.isCutOut(b)) {
                setState("Job $id: cutting out ${i + 1}/${ids.length()}")
                b = cutOut(b, cutMode, EaselTools.cachedGuide(this, jid), p.optBoolean("defringe", true), null)
            }
            if (trim) b = EaselTools.trim(b)
            jid to b
        }
        val names = p.optJSONArray("names")
        val named = imgs.mapIndexed { i, (jid, b) -> (names?.optString(i)?.takeIf { it.isNotBlank() } ?: jid) to b }
        val (sheet, map) = EaselTools.spriteSheet(
            named, p.optInt("columns", Math.ceil(Math.sqrt(named.size.toDouble())).toInt()),
            p.optInt("cell", 128), p.optInt("padding", 0),
        )
        EaselTools.cacheResult(this, id, sheet)
        val saved = galleryCopy(sheet, "easel_sheet_$id")
        return EaselTools.pngB64(sheet) to JSONObject().put("width", sheet.width).put("height", sheet.height)
            .put("atlas", map).put("saved_on_phone", saved ?: JSONObject.NULL)
    }

    // ------------------------------------------------------- installs (ask first)

    private suspend fun installJob(relay: String, id: String, kind: String, p: JSONObject): Pair<String?, JSONObject> {
        val url = p.getString("url")
        val isLora = kind == "install_lora"
        val isEmb = kind == "install_embedding"
        var name = p.optString("name").ifBlank { url.substringAfterLast('/').substringBefore('?') }
        // ready-made MNN packages (SDXL from Fancy AI, SD 1.5 from Local Dream): unpack while downloading
        if (!isLora && !isEmb && url.substringBefore('?').endsWith(".zip", true)) return installZipModel(relay, id, url, name)
        if (!name.endsWith(".safetensors", true)) name += ".safetensors"
        name = name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val what = if (isLora) "LoRA" else if (isEmb) "embedding" else "model"
        // Geoffrey's setting: installs from Claude go ahead without asking (on by default, his choice 2026-12-07)
        if (!getSharedPreferences("easel_home", MODE_PRIVATE).getBoolean("claude_install_auto", true)) {
            setState("Job $id: waiting for your OK")
            val ok = askUser(
                "Claude wants to install a $what",
                "$name\nfrom ${url.take(120)}" + (if (isLora || isEmb) "" else "\nModels use about 2 GB and take a few minutes to import."),
            )
            if (!ok) return null to JSONObject().put("installed", false).put("reason", "declined on phone (or no answer in 10 min)")
        }
        setState("Job $id: Claude is installing the $what $name")
        val target = when {
            isLora -> File(LoraLibrary.dir(this), name)
            isEmb -> File(io.github.xororz.localdream.data.ModelStorage.embeddingsDir(this).apply { mkdirs() }, name)
            else -> File(cacheDir, "easel_dl/$name")
        }
        EaselImport.download(url, target) { mb ->
            runCatching { post("$relay/progress/$id", JSONObject().put("downloaded_mb", mb)) }
        }
        if (isLora) {
            return null to JSONObject().put("installed", true).put("lora", target.nameWithoutExtension)
                .put("card", EaselTools.loraCard(target))
        }
        if (isEmb) {
            // the engine loads embeddings when a model starts: restart it so the new word works now
            return null to JSONObject().put("installed", true).put("embedding", target.nameWithoutExtension)
                .put("use", "write ${target.nameWithoutExtension} in the negative prompt (or prompt); takes effect after the next model load")
        }
        setState("Job $id: importing $name")
        val r = EaselImport.heavy.withLock {
            EaselImport.convertModel(this, name, android.net.Uri.fromFile(target), p.optInt("clip_skip", 1))
        }
        target.delete()
        // the model list only scans on refresh: without this the new model is "not found" until Easel restarts
        if (r.isSuccess) runCatching {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                io.github.xororz.localdream.data.ModelRepository.getInstance(this@RelayBridgeService).refreshAllModels()
            }
        }
        return null to JSONObject().put("installed", r.isSuccess).put("model_id", r.getOrNull() ?: JSONObject.NULL)
            .put("error", r.exceptionOrNull()?.message ?: JSONObject.NULL)
    }

    /**
     * Installs a ready-made MNN model package (.zip) by streaming it straight into the models folder, so it needs no
     * extra space for the zip. SDXL packages carry an "SDXL" marker; SD 1.5 CPU packages get a "finished" marker.
     */
    private suspend fun installZipModel(relay: String, id: String, url: String, name0: String): Pair<String?, JSONObject> {
        val modelId = EaselImport.modelIdFor(name0.removeSuffix(".zip").removeSuffix(".ZIP") + ".x")
        val dir = File(io.github.xororz.localdream.data.Model.getModelsDir(this), modelId)
        if (File(dir, "SDXL").exists() || File(dir, "finished").exists())
            return null to JSONObject().put("installed", true).put("model_id", modelId).put("note", "already installed")
        val tmp = File(dir.parentFile, "$modelId.part").apply { deleteRecursively(); mkdirs() }
        setState("Job $id: downloading and unpacking $modelId")
        var bytes = 0L; var lastPost = 0L
        try {
            EaselImport.heavy.withLock {
                val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 20_000; conn.readTimeout = 120_000; conn.instanceFollowRedirects = true
                conn.inputStream.use { raw ->
                    val counting = object : java.io.FilterInputStream(raw.buffered(1 shl 20)) {
                        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) bytes += it }
                    }
                    java.util.zip.ZipInputStream(counting).use { zip ->
                        var e = zip.nextEntry
                        while (e != null) {
                            val fname = e.name.substringAfterLast('/')
                            if (!e.isDirectory && fname.isNotEmpty() && !fname.startsWith(".") && !e.name.contains("__MACOSX")) {
                                File(tmp, fname).outputStream().buffered(1 shl 20).use { zip.copyTo(it) }
                            }
                            val now = System.currentTimeMillis()
                            if (now - lastPost > 3000) {
                                lastPost = now
                                runCatching { post("$relay/progress/$id", JSONObject().put("downloaded_mb", bytes / 1_000_000).put("file", fname)) }
                                setState("Job $id: $modelId ${bytes / 1_000_000} MB")
                            }
                            e = zip.nextEntry
                        }
                    }
                }
            }
            val sdxl = File(tmp, "SDXL").exists()
            if (!File(tmp, "unet.mnn").exists() && !sdxl) throw IllegalStateException("not an MNN model package (no unet.mnn)")
            if (!sdxl) File(tmp, "finished").createNewFile()
            dir.deleteRecursively()
            if (!tmp.renameTo(dir)) throw IllegalStateException("could not move the model into place")
            io.github.xororz.localdream.data.ModelRepository.getInstance(this).refreshAllModels()
            return null to JSONObject().put("installed", true).put("model_id", modelId).put("type", if (sdxl) "sdxl" else "sd15")
                .put("size_mb", io.github.xororz.localdream.data.EaselModels.sizeBytes(this, modelId) / 1_000_000)
                .put("note", if (sdxl) "SDXL runs on CPU here; SDXL LoRAs work (SD 1.5 ones are skipped); draw at 1024 (e.g. 1024x1024, 1024x768)" else "")
        } catch (e: Exception) {
            tmp.deleteRecursively()
            throw IllegalStateException("zip install failed after ${bytes / 1_000_000} MB: ${e.message}")
        }
    }

    /** Installs ControlNet types on the phone (download ~720 MB each, converted to ~400 MB 8-bit MNN). */
    /**
     * 1.80: measures one SDXL step in several engine settings (processor threads, graphics chip modes). Every mode runs in
     * its own process, so a crash of the graphics driver stops only that test. Nothing is changed on the phone.
     */
    private suspend fun speedProbeJob(relay: String, id: String, p: JSONObject): Pair<String?, JSONObject> {
        val model = p.optString("model").ifBlank { throw IllegalArgumentException("need a model") }
        val md = java.io.File(io.github.xororz.localdream.data.Model.getModelsDir(this), model)
        if (!java.io.File(md, "unet.mnn").exists()) throw IllegalArgumentException("no unet.mnn in $model")
        val modes = p.optJSONArray("modes")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: listOf("cpu4")
        val limit = p.optLong("timeout_s", 420L).coerceIn(30L, 1200L)
        val am = getSystemService(android.app.ActivityManager::class.java)
        val mi = android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val out = JSONObject().put("phone", android.os.Build.MODEL).put("soc", android.os.Build.SOC_MANUFACTURER + " " + android.os.Build.SOC_MODEL)
            .put("hardware", android.os.Build.HARDWARE).put("ram_total_mb", mi.totalMem / 1_000_000).put("ram_free_mb", mi.availMem / 1_000_000)
            .put("cores", Runtime.getRuntime().availableProcessors())
        val results = org.json.JSONArray()
        // 1.89: output of a test that did not end (crash, or Android restarted Easel) is still in this file
        val keep = java.io.File(md, "probe_out.txt")
        if (keep.exists()) { out.put("output_of_unfinished_earlier_test", org.json.JSONArray(keep.readLines().takeLast(60))); keep.delete() }
        java.io.File(md, "probe.txt").delete()
        if (modes == listOf("read_last")) return null to out
        val exe = java.io.File(applicationInfo.nativeLibraryDir, "libstable_diffusion_core.so")
        EaselEngine.use(EaselEngine.CLAUDE) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                for (mode in modes) {
                    setState("Job $id: speed test $mode")
                    runCatching { post("$relay/progress/$id", JSONObject().put("status", "speed test $mode")) }
                    java.io.File(md, "probe.txt").writeText(mode + "\n")
                    val r = JSONObject().put("mode", mode)
                    try {
                        val pb = ProcessBuilder(listOf(exe.absolutePath, "--convert", md.absolutePath)).apply {
                            directory(java.io.File(applicationInfo.nativeLibraryDir)); redirectErrorStream(true)
                            // 1.88: same library folders as the picture engine, so the graphics chip driver can load
                            val libs = mutableListOf(applicationInfo.nativeLibraryDir, "/system/lib64", "/vendor/lib64", "/vendor/lib64/egl")
                            runCatching {
                                val mali = java.io.File("/system/vendor/lib64/egl/libGLES_mali.so")
                                if (mali.exists()) { val parts = mali.canonicalPath.split("/"); parts.getOrNull(parts.size - 2)?.let { soc -> libs.add("/vendor/lib64/$soc"); libs.add("/vendor/lib64/egl/$soc") } }
                            }
                            environment()["LD_LIBRARY_PATH"] = libs.distinct().joinToString(":")
                            r.put("lib_path", libs.distinct().joinToString(":"))
                        }
                        val proc = pb.start()
                        val lines = java.util.Collections.synchronizedList(ArrayList<String>())
                        val reader = Thread { runCatching { proc.inputStream.bufferedReader().forEachLine { lines.add(it) } } }.apply { start() }
                        val done = proc.waitFor(limit, java.util.concurrent.TimeUnit.SECONDS)
                        if (!done) { proc.destroyForcibly(); r.put("timed_out_after_s", limit) }
                        reader.join(3000)
                        r.put("exit", if (done) proc.exitValue() else -1)
                        r.put("probe", org.json.JSONArray(lines.filter { it.startsWith("PROBE") }))
                        r.put("first_errors", org.json.JSONArray(lines.filter { !it.startsWith("PROBE") && it.contains("err", true) }.take(25).map { it.take(200) }))
                        r.put("other_output", lines.filterNot { it.startsWith("PROBE") }.takeLast(12).joinToString(" | ").takeLast(1500))
                    } catch (e: Exception) { r.put("error", e.message) }
                    finally {
                        java.io.File(md, "probe.txt").delete(); keep.delete()
                        md.listFiles { f -> f.name.startsWith("probe_") && f.name.endsWith(".mnnc") }?.forEach { it.delete() }
                    }
                    results.put(r)
                }
            }
        }
        return null to out.put("results", results)
    }

    /** 1.101: merges a LoRA into a model's own weights for good (for example a DMD2 speed LoRA). {model, lora, weight} */
    /**
     * 1.103: pictures made through the connector (Claude, Grok) stay inside Easel (the "Recent from AI" strip and the
     * job cache) and are NOT copied to the phone's Pictures folder, unless the setting connector_gallery is on.
     * Geoffrey: "I prefer them just on the app unless I download them."
     */
    private fun galleryCopy(b: Bitmap, name: String): String? =
        if (getSharedPreferences("easel_home", MODE_PRIVATE).getBoolean("connector_gallery", false)) EaselTools.saveToGallery(this, b, name) else null

    // 1.111: one or more LoRAs ("loras": [{name, weight}] or "lora" + "weight"); "copy_as" bakes into a new model
    private suspend fun bakeLoraJob(relay: String, id: String, p: JSONObject): Pair<String?, JSONObject> {
        val model = p.optString("model").ifBlank { throw IllegalArgumentException("need a model") }
        val loras = p.optJSONArray("loras")?.let { a -> (0 until a.length()).map { a.getJSONObject(it).let { o -> o.getString("name") to o.optDouble("weight", 1.0).toFloat() } } }
            ?: listOf(p.optString("lora") to p.optDouble("weight", 1.0).toFloat())
        val r = EaselEngine.use(EaselEngine.CLAUDE) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                EaselBake.bake(this@RelayBridgeService, model, loras, p.optString("copy_as").ifBlank { null }) { m ->
                    setState("Job $id: $m"); runCatching { post("$relay/progress/$id", JSONObject().put("status", m)) } }
            }
        }
        return null to JSONObject().put("model", r.model).put("from", model).put("loras", JSONArray(loras.map { JSONObject().put("name", it.first).put("weight", it.second.toDouble()) }))
            .put("patched", r.patched).put("seconds", r.seconds).put("result", "ok")
    }

    private suspend fun installControlJob(relay: String, id: String, p: JSONObject): Pair<String?, JSONObject> {
        val wanted = (p.optJSONArray("types")?.let { a -> (0 until a.length()).map { a.getString(it) } }
            ?: listOf(p.optString("type"))).map { it.trim().lowercase() }.filter { it.isNotBlank() }
        val all = io.github.xororz.localdream.data.EaselControl.types
        // 1.75: "pose_xl" is the SDXL pose control (T2I-Adapter), installed on its own path
        if (wanted == listOf("pose_xl")) {
            val t0 = System.currentTimeMillis()
            EaselImport.heavy.withLock {
                io.github.xororz.localdream.data.EaselPose.install(this) { line -> setState("Job $id: $line"); runCatching { post("$relay/progress/$id", JSONObject().put("status", line)) } }
            }
            val mb = io.github.xororz.localdream.data.EaselPose.dir(this).listFiles()?.sumOf { it.length() }?.div(1_000_000) ?: 0
            return null to JSONObject().put("pose_xl", "installed (${mb} MB on phone, ${(System.currentTimeMillis() - t0) / 1000} s)")
                .put("installed", io.github.xororz.localdream.data.EaselPose.installed(this))
        }
        // 1.107: SDXL layout controls (sketch_xl, lineart_xl, canny_xl, depth_xl), 316 MB each
        val A = io.github.xororz.localdream.data.EaselAdapters
        if (wanted.isNotEmpty() && wanted.all { it in A.ids || it == "pose_xl" }) {
            val out = JSONObject()
            for (w in wanted) {
                val t0 = System.currentTimeMillis()
                try {
                    EaselImport.heavy.withLock {
                        val say: (String) -> Unit = { line -> setState("Job $id: $line"); runCatching { post("$relay/progress/$id", JSONObject().put("status", line)) } }
                        if (w == "pose_xl") io.github.xororz.localdream.data.EaselPose.install(this, say) else A.install(this, w, say)
                    }
                    val ok = if (w == "pose_xl") io.github.xororz.localdream.data.EaselPose.installed(this) else A.installed(this, w)
                    out.put(w, if (ok) "installed (${(System.currentTimeMillis() - t0) / 1000} s)" else "not installed")
                } catch (e: Exception) { out.put(w, "failed: ${e.message}") }
            }
            return null to out
        }
        if (wanted.isEmpty()) throw IllegalArgumentException("give types, e.g. [\"lineart\", \"scribble\"]. Known: ${all.joinToString { it.id }}, pose_xl, ${A.ids.joinToString()}")
        val out = JSONObject()
        for (w in wanted) {
            val t = all.firstOrNull { it.id == w } ?: run { out.put(w, "unknown type (known: ${all.joinToString { it.id }})"); null } ?: continue
            if (io.github.xororz.localdream.data.EaselControl.installed(this, t.id)) { out.put(t.id, "already installed"); continue }
            val t0 = System.currentTimeMillis()
            try {
                EaselImport.heavy.withLock {
                    io.github.xororz.localdream.data.EaselControl.install(this, t) { line ->
                        setState("Job $id: $line")
                        runCatching { post("$relay/progress/$id", JSONObject().put("status", line)) }
                    }
                }
                val mb = io.github.xororz.localdream.data.EaselControl.dir(this, t.id).listFiles()?.sumOf { it.length() }?.div(1_000_000) ?: 0
                out.put(t.id, "installed (${mb} MB on phone, ${(System.currentTimeMillis() - t0) / 1000} s)")
            } catch (e: Exception) {
                out.put(t.id, "failed: ${e.message?.take(200)}")
            }
        }
        val installed = JSONArray(all.filter { io.github.xororz.localdream.data.EaselControl.installed(this, it.id) }.map { it.id })
        return null to JSONObject().put("results", out).put("installed_controlnets", installed)
    }

    private suspend fun askUser(title: String, text: String): Boolean {
        val rid = (System.currentTimeMillis() and 0xFFFFFF).toInt()
        val deferred = kotlinx.coroutines.CompletableDeferred<Boolean>()
        pending[rid] = deferred
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(ASK_CHANNEL, "Claude requests", NotificationManager.IMPORTANCE_HIGH))
        fun action(ok: Boolean) = PendingIntent.getService(
            this, rid * 2 + (if (ok) 1 else 0),
            Intent(this, RelayBridgeService::class.java).setAction(if (ok) ACTION_APPROVE else ACTION_DENY).putExtra(EXTRA_RID, rid),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        nm.notify(
            rid,
            NotificationCompat.Builder(this, ASK_CHANNEL)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentText(text.lineSequence().first())
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .addAction(0, "Install", action(true))
                .addAction(0, "No", action(false))
                .setAutoCancel(true)
                .build(),
        )
        ask.value = Ask(rid, title, text)
        val answer = kotlinx.coroutines.withTimeoutOrNull(10 * 60_000L) { deferred.await() } ?: false
        pending.remove(rid)
        if (ask.value?.rid == rid) ask.value = null
        nm.cancel(rid)
        return answer
    }

    /** Runs one backend /generate call, forwarding throttled progress. */
    private fun backendGenerate(relay: String, id: String, gen: JSONObject, started: Long, label: String): JSONObject {
        val req = Request.Builder().url("$backend/generate")
            .post(gen.toString().toRequestBody(jsonType)).build()
        var lastProgress = 0L
        var result: JSONObject? = null
        var error: String? = null
        val call = localClient.newCall(req)
        activeCall = call
        // Watchdog: if the engine stops while we wait, end the job with its log instead of hanging.
        val gone = java.util.concurrent.atomic.AtomicReference<String?>(null)
        val dog = Thread {
            var downSince = 0L
            while (!call.isCanceled()) {
                try { Thread.sleep(3000) } catch (_: InterruptedException) { break }
                val st = BackendService.backendState.value
                if (st is BackendService.BackendState.Running) { downSince = 0L; continue }
                if (downSince == 0L) downSince = System.currentTimeMillis()
                if (System.currentTimeMillis() - downSince > 9000) {
                    gone.set("The engine stopped during generation (state: ${st.javaClass.simpleName}" +
                        (if (st is BackendService.BackendState.Error) ": ${st.message}" else "") + "). Engine log: " +
                        BackendService.engineLog(12).joinToString(" | "))
                    call.cancel(); break
                }
            }
        }.apply { isDaemon = true; start() }
        try { call.execute().use { resp ->
            if (!resp.isSuccessful) {
                throw RuntimeException("Backend HTTP ${resp.code}: ${resp.body?.string()?.take(300)}")
            }
            val source = resp.body!!.source()
            var event = ""
            while (!source.exhausted()) {
                val line = source.readUtf8Line() ?: break
                when {
                    line.startsWith("event:") -> event = line.substringAfter(":").trim()
                    line.startsWith("data:") -> {
                        val data = JSONObject(line.substringAfter(":").trim())
                        when (event) {
                            "progress", "status" -> {
                                val now = System.currentTimeMillis()
                                if (now - lastProgress > 5_000) {
                                    lastProgress = now
                                    data.remove("image")
                                    data.put("elapsed_s", (now - started) / 1000)
                                    data.put("stage", label)
                                    setState("Job $id: $label ${data.optInt("step")}/${data.optInt("total_steps")}")
                                    runCatching { post("$relay/progress/$id", data) }
                                    EaselDiag.saveEngineLog(this@RelayBridgeService)
                                }
                            }
                            "complete" -> result = data
                            "error" -> error = data.optString("error", data.toString())
                        }
                    }
                }
                if (result != null || error != null) break
            }
        } } catch (e: java.io.IOException) {
            throw RuntimeException(gone.get() ?: "Engine connection lost: ${e.message}. Engine log: " + BackendService.engineLog(12).joinToString(" | "))
        } finally {
            dog.interrupt()
            EaselDiag.saveEngineLog(this)
        }
        return result ?: throw RuntimeException(gone.get() ?: error ?: ("Backend ended without an image. Engine log: " + BackendService.engineLog(12).joinToString(" | ")))
    }

    private fun firstModelId(): String? {
        val models = getJson("$control${RemoteProtocol.PATH_MODELS}").optJSONArray("models") ?: return null
        return if (models.length() > 0) models.getJSONObject(0).optString("id") else null
    }

    private suspend fun ensureModel(model: String, width: Int, height: Int, current: JSONObject) {
        val ready = current.optString("state") == RemoteProtocol.STATE_RUNNING &&
            current.optString("serving_model_id") == model &&
            current.optInt("width") == width && current.optInt("height") == height
        if (ready) return
        val sel = JSONObject().put("model_id", model).put("width", width).put("height", height)
        val req = Request.Builder().url("$control${RemoteProtocol.PATH_SELECT}")
            .post(sel.toString().toRequestBody(jsonType)).build()
        localClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw RuntimeException("Could not load model $model: ${resp.body?.string()?.take(200)}")
            }
        }
        // Loading (and first-time conversion) can take a few minutes.
        val deadline = System.currentTimeMillis() + 15 * 60_000
        delay(2_000)
        while (System.currentTimeMillis() < deadline) {
            val s = getJson("$control${RemoteProtocol.PATH_STATUS}")
            when (s.optString("state")) {
                RemoteProtocol.STATE_RUNNING ->
                    if (s.optString("serving_model_id") == model) return
                RemoteProtocol.STATE_ERROR ->
                    throw RuntimeException("Model $model failed to load: ${s.optString("message")}")
            }
            delay(2_000)
        }
        throw RuntimeException("Timed out loading model $model")
    }

    // --------------------------------------------------------------- helpers

    private fun getJson(url: String): JSONObject {
        val req = Request.Builder().url(url).get().build()
        localClient.newCall(req).execute().use { resp ->
            return JSONObject(resp.body?.string() ?: "{}")
        }
    }

    private fun post(url: String, body: JSONObject) {
        val req = Request.Builder().url(url).post(body.toString().toRequestBody(jsonType)).build()
        relayClient.newCall(req).execute().use { }
    }

    private fun setState(text: String) {
        _state.value = text
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, RelayBridgeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Claude link")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .build()
    }

    companion object {
        private const val TAG = "RelayBridge"
        private const val CHANNEL_ID = "claude_link"
        private const val NOTIFICATION_ID = 4711
        const val ACTION_STOP = "atelier.STOP_RELAY"
        const val ACTION_APPROVE = "easel.APPROVE"
        const val ACTION_DENY = "easel.DENY"
        const val EXTRA_RID = "rid"
        private const val ASK_CHANNEL = "claude_requests"
        const val APP_VERSION = "1.8"
        private val SCHEDULERS = listOf(
            "dpm", "dpm_karras", "dpm_sde", "dpm_sde_karras", "euler",
            "euler_karras", "euler_a", "euler_a_karras", "lcm",
        )
        private val pending = java.util.concurrent.ConcurrentHashMap<Int, kotlinx.coroutines.CompletableDeferred<Boolean>>()

        /** A request from Claude waiting for Geoffrey (shown as a dialog in the app as well as a notification). */
        data class Ask(val rid: Int, val title: String, val text: String)
        val ask = kotlinx.coroutines.flow.MutableStateFlow<Ask?>(null)

        /** Answers a pending request from the in-app dialog. */
        fun answer(rid: Int, ok: Boolean) {
            pending[rid]?.complete(ok)
            if (ask.value?.rid == rid) ask.value = null
        }
        const val PREFS = "atelier_relay"
        const val KEY_URL = "url"
        const val KEY_TOKEN = "token"
        const val KEY_ENABLED = "enabled"

        private val _state = MutableStateFlow("Off")
        val state: StateFlow<String> = _state

        // ---- 1.68: what Claude (any chat) is doing on this phone, for the Claude tab
        data class JobView(val id: String, val kind: String, val what: String, val model: String, val size: String, val started: Long,
                           val finished: Long = 0L, val outcome: String = "", val neg: String = "")
        val current = MutableStateFlow<JobView?>(null)
        val recent = MutableStateFlow<List<JobView>>(emptyList())
        @Volatile private var cancelId: String? = null
        @Volatile private var activeCall: okhttp3.Call? = null

        fun describe(id: String, kind: String, p: JSONObject): JobView {
            val what = when (kind) {
                "edit_with_words" -> "Edit: " + p.optString("instruction")
                "speed_probe" -> "Speed test: " + p.optString("modes")
                "bake_lora" -> "Baking LoRAs into " + p.optString("model") + (p.optString("copy_as").takeIf { it.isNotBlank() }?.let { " (copy: $it)" } ?: "")
                "install_lora", "install_model", "install_embedding", "install_controlnet" -> "Install " + p.optString("name").ifBlank { p.optString("url").substringAfterLast('/') }
                "postprocess" -> "Post-process a picture"
                "make_sheet" -> "Make a sheet"
                "get_cards", "set_card", "save_style" -> kind.replace('_', ' ')
                else -> p.optString("prompt")
            }
            val loras = p.optJSONArray("loras")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("name") }.joinToString(", ") }.orEmpty()
            val size = if (p.has("width")) "${p.optInt("width")}×${p.optInt("height")}" else ""
            return JobView(id, if (kind == "txt2img") "New picture" else if (kind == "img2img") "Picture from a picture" else kind.replace('_', ' '),
                what.take(4000), (p.optString("model") + if (loras.isNotEmpty()) " + $loras" else "").trim(), size, System.currentTimeMillis(),
                neg = p.optString("negative_prompt").take(4000))
        }

        /** Stops the job that is running now. The chat that asked for it is told it was cancelled on the phone. */
        fun cancelCurrent() {
            val c = current.value ?: return
            cancelId = c.id
            runCatching { activeCall?.cancel() }
            runCatching { EaselStoryEngine.cancel() }
        }

        private fun rpc(context: Context, tool: String): JSONObject? {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val base = prefs.getString(KEY_URL, "")!!.trimEnd('/'); val token = prefs.getString(KEY_TOKEN, "")!!.trim()
            if (base.isEmpty() || token.isEmpty()) return null
            val conn = java.net.URL("$base/mcp/$token").openConnection() as java.net.HttpURLConnection
            conn.connectTimeout = 8000; conn.readTimeout = 20000; conn.requestMethod = "POST"; conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json")
            val body = JSONObject().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call")
                .put("params", JSONObject().put("name", tool).put("arguments", JSONObject()))
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            if (conn.responseCode !in 200..299) return null
            val text = JSONObject(conn.inputStream.bufferedReader().readText()).optJSONObject("result")?.optJSONArray("content")?.optJSONObject(0)?.optString("text") ?: return null
            return runCatching { JSONObject(text) }.getOrNull()
        }
        /** How many jobs are waiting in line at the relay (-1 = could not ask). Call off the main thread. */
        fun waitingCount(context: Context): Int = runCatching { rpc(context, "phone_status")?.optInt("queued", -1) ?: -1 }.getOrDefault(-1)
        /** Removes every job that is waiting in line (not the running one). Returns how many, or -1. */
        fun cancelWaiting(context: Context): Int = runCatching { rpc(context, "cancel_jobs")?.optInt("cancelled", -1) ?: -1 }.getOrDefault(-1)

        fun start(context: Context) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, true).apply()
            context.startForegroundService(Intent(context, RelayBridgeService::class.java))
        }

        fun stop(context: Context) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, false).apply()
            context.startService(Intent(context, RelayBridgeService::class.java).setAction(ACTION_STOP))
        }
    }
}
