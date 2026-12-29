package io.github.xororz.localdream

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.print.PrintAttributes
import android.print.PrintManager
import android.provider.MediaStore
import androidx.activity.result.contract.ActivityResultContracts
import android.os.Bundle
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import io.github.xororz.localdream.data.EaselHome
import io.github.xororz.localdream.data.EaselLlm
import io.github.xororz.localdream.service.EaselStoryEngine
import io.github.xororz.localdream.service.StoryJobs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream

/**
 * Easel Stories: its own launcher icon, same app. A story page (assets/stories) in a WebView;
 * the storyteller and the pictures run on the phone through [EaselStoryEngine].
 */
class StoriesActivity : ComponentActivity() {
    private lateinit var web: WebView
    private var busy = 0

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        // Android 15+ draws apps under the status and navigation bars: keep the page between them,
        // and above the keyboard.
        val root = android.widget.FrameLayout(this)
        root.setBackgroundColor(0xFF0B1026.toInt())   // 1.112: Stories is dark (Cosmic); no white flash or white bars
        web.setBackgroundColor(0xFF0B1026.toInt())
        root.addView(web, android.widget.FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                androidx.core.view.WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            androidx.core.view.WindowInsetsCompat.CONSUMED
        }
        androidx.core.view.WindowCompat.getInsetsController(window, root).apply {
            isAppearanceLightStatusBars = false     // 1.112: light icons on the dark (Cosmic) bar
            isAppearanceLightNavigationBars = false
        }
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            textZoom = 100
        }
        web.addJavascriptInterface(Bridge(), "EaselStories")
        web.webViewClient = client()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                web.evaluateJavascript("window.easelBack ? easelBack() : false") { r ->
                    if (r != "true") finish()
                }
            }
        })
        web.loadUrl("https://$HOST/index.html")
    }

    // Android 17 blocks home Wi-Fi addresses until the user allows "nearby devices / local network" for the app
    private var lanPermId: String? = null
    private val lanPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val id = lanPermId ?: return@registerForActivityResult
        lanPermId = null
        send("easelDone", id, "ok", JSONObject().put("granted", ok).toString())
    }
    private fun lanAllowed() = android.os.Build.VERSION.SDK_INT < 37 ||
        checkSelfPermission("android.permission.ACCESS_LOCAL_NETWORK") == android.content.pm.PackageManager.PERMISSION_GRANTED

    private var importId: String? = null
    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val id = importId ?: return@registerForActivityResult
        importId = null
        if (uri == null) { send("easelDone", id, "error", JSONObject().put("error", "No file picked").toString()); return@registerForActivityResult }
        try {
            val text = contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }
            send("easelDone", id, "ok", JSONObject().put("text", text).toString())
        } catch (e: Exception) {
            send("easelDone", id, "error", JSONObject().put("error", e.message ?: "Could not read the file").toString())
        }
    }

    // character pictures: any image from the phone, saved (max 1536 px) into the story pictures folder
    private var castPickId: String? = null
    private val castPicker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val id = castPickId ?: return@registerForActivityResult
        castPickId = null
        if (uri == null) { send("easelDone", id, "error", JSONObject().put("error", "No picture picked").toString()); return@registerForActivityResult }
        Thread {
            try {
                var b = contentResolver.openInputStream(uri)!!.use { android.graphics.BitmapFactory.decodeStream(it) }
                    ?: throw IllegalStateException("That file is not a picture")
                val m = maxOf(b.width, b.height)
                if (m > 1536) b = android.graphics.Bitmap.createScaledBitmap(b, b.width * 1536 / m, b.height * 1536 / m, true)
                val name = "cast_${System.currentTimeMillis()}.png"
                java.io.FileOutputStream(File(EaselStoryEngine.picsDir(this), name)).use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                send("easelDone", id, "ok", JSONObject().put("file", name).toString())
            } catch (e: Exception) {
                send("easelDone", id, "error", JSONObject().put("error", e.message ?: "Could not read the picture").toString())
            }
        }.start()
    }

    private var printView: WebView? = null

    private fun client(onLoaded: ((WebView) -> Unit)? = null) = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String?) { onLoaded?.invoke(view) }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val u = request.url
                if (u.host != HOST) return null
                val path = u.path.orEmpty().trimStart('/')
                return try {
                    if (path.startsWith("pic/")) {
                        val f = File(EaselStoryEngine.picsDir(this@StoriesActivity), File(path).name)
                        if (!f.exists()) return WebResourceResponse("text/plain", "utf-8", 404, "Not found", null, null)
                        WebResourceResponse(if (f.name.endsWith(".png")) "image/png" else "image/jpeg", null, FileInputStream(f))
                    } else {
                        val name = path.ifEmpty { "index.html" }.substringAfterLast('/')
                        val mime = when {
                            name.endsWith(".html") -> "text/html"
                            name.endsWith(".css") -> "text/css"
                            name.endsWith(".js") -> "application/javascript"
                            name.endsWith(".svg") -> "image/svg+xml"
                            name.endsWith(".jpg") -> "image/jpeg"   // 1.112: the cosmic background
                            else -> "application/octet-stream"
                        }
                        WebResourceResponse(mime, "utf-8", assets.open("stories/$name"))
                    }
                } catch (e: Exception) {
                    WebResourceResponse("text/plain", "utf-8", 404, "Not found", null, null)
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = request.url.host != HOST
        }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }

    private fun send(fn: String, vararg args: String) {
        val js = "window.$fn && $fn(" + args.joinToString(",") { JSONObject.quote(it) } + ")"
        runOnUiThread { if (!isDestroyed) web.evaluateJavascript(js, null) }
    }

    // Called from the JavaScript bridge thread: anything that touches the window must run on the UI thread.
    private val sinkFn: (String, Array<String>) -> Unit = { fn, args -> send(fn, *args); keepScreen() }
    private fun keepScreen() = runOnUiThread {
        if (StoryJobs.runningCount() > 0) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    override fun onStart() { super.onStart(); StoryJobs.attach(sinkFn); keepScreen(); if (::web.isInitialized) web.evaluateJavascript("window.easelResync && easelResync()", null) }
    override fun onStop() { StoryJobs.detach(sinkFn); super.onStop() }

    // 2.29: the job belongs to the app (StoryJobs), not to this screen: it runs on if the screen closes.
    private fun work(id: String, kind: String = "job", run: suspend ((String) -> Unit) -> JSONObject) {
        StoryJobs.start(this, id, kind, run)
        keepScreen()
    }

    inner class Bridge {
        @JavascriptInterface fun status(): String = EaselStoryEngine.status(this@StoriesActivity).toString()

        @JavascriptInterface fun turn(id: String, json: String) =
            work(id, "turn") { p -> EaselStoryEngine.turn(this@StoriesActivity, JSONObject(json), p) }

        @JavascriptInterface fun paint(id: String, json: String) =
            work(id, "paint") { p -> EaselStoryEngine.paint(this@StoriesActivity, JSONObject(json), p) }

        @JavascriptInterface fun cancel() = EaselStoryEngine.cancel()

        /** 2.33: the looks of the person in a portrait, read by the home server's vision model ("" when it cannot answer). */
        @JavascriptInterface fun describe(id: String, json: String) = work(id, "describe") { p ->
            p("Looking at the portrait")
            val f = java.io.File(EaselStoryEngine.picsDir(this@StoriesActivity), java.io.File(JSONObject(json).optString("file")).name)
            val b = android.graphics.BitmapFactory.decodeFile(f.absolutePath) ?: throw IllegalStateException("The portrait file is missing")
            JSONObject().put("looks", io.github.xororz.localdream.data.EaselHome.describePerson(this@StoriesActivity, b) ?: "")
        }

        /** 2.29: every job still running, or finished while no page was open. */
        @JavascriptInterface fun pending(): String = StoryJobs.snapshot(this@StoriesActivity).toString()
        @JavascriptInterface fun ack(id: String) = StoryJobs.ack(this@StoriesActivity, id)

        @JavascriptInterface fun installLlm(id: String, smart: Boolean) = work(id) { p ->
            val c = this@StoriesActivity
            if (smart) EaselLlm.downloadSmart(c) { p("Downloading the smart story AI: $it%") }
            else EaselLlm.download(c) { p("Downloading the story AI: $it%") }
            EaselStoryEngine.status(c)
        }

        @JavascriptInterface fun installBigLlm(id: String) = work(id) { p ->
            val c = this@StoriesActivity
            val free = c.filesDir.usableSpace / (1024 * 1024)
            if (free < EaselLlm.BIG_MB + 800) throw IllegalStateException("Not enough free space: the big story AI needs about 6 GB, the phone has ${free / 1024} GB free.")
            EaselLlm.downloadBig(c) { p("Downloading the big story AI: $it%") }
            EaselStoryEngine.status(c)
        }

        @JavascriptInterface fun saveToGallery(file: String): Boolean =
            EaselStoryEngine.saveToGallery(this@StoriesActivity, file) != null

        @JavascriptInterface fun deletePic(file: String) {
            val f = File(EaselStoryEngine.picsDir(this@StoriesActivity), File(file).name)
            f.delete()
            File(f.parentFile, f.nameWithoutExtension + "_cut.png").delete()   // a character picture's cut-out
        }

        @JavascriptInterface fun summarize(id: String, json: String) =
            work(id, "summarize") { EaselStoryEngine.summarize(this@StoriesActivity, JSONObject(json)) }

        @JavascriptInterface fun worldGen(id: String, json: String) =
            work(id, "worldGen") { EaselStoryEngine.worldGen(this@StoriesActivity, JSONObject(json)) }

        @JavascriptInterface fun tags(id: String, json: String) =
            work(id, "tags") { EaselStoryEngine.tags(this@StoriesActivity, JSONObject(json)) }

        /** Download the story as a PDF: Android's print screen has "Save as PDF". */
        @JavascriptInterface fun printStory(title: String, html: String) = runOnUiThread {
            val pv = WebView(this@StoriesActivity)
            printView = pv
            pv.webViewClient = client { v ->
                val pm = getSystemService(PRINT_SERVICE) as PrintManager
                pm.print(title, v.createPrintDocumentAdapter(title), PrintAttributes.Builder().setMediaSize(PrintAttributes.MediaSize.NA_LETTER).build())
            }
            pv.loadDataWithBaseURL("https://$HOST/", html, "text/html", "utf-8", null)
        }

        /** Saves a world file to Downloads/EaselStories and opens the share sheet. */
        @JavascriptInterface fun exportWorld(name: String, json: String): String {
            val c = this@StoriesActivity
            val file = name.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().ifEmpty { "world" } + ".easelworld.json"
            val where = try {
                if (Build.VERSION.SDK_INT >= 29) {
                    val v = ContentValues().apply {
                        put(MediaStore.Downloads.DISPLAY_NAME, file)
                        put(MediaStore.Downloads.MIME_TYPE, "application/json")
                        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/EaselStories")
                    }
                    val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)!!
                    contentResolver.openOutputStream(uri)!!.use { it.write(json.toByteArray()) }
                    "Download/EaselStories/$file"
                } else {
                    val f = File(c.getExternalFilesDir(null), file); f.writeText(json); f.absolutePath
                }
            } catch (e: Exception) { "" }
            runOnUiThread {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, name).putExtra(Intent.EXTRA_TEXT, json), "Share world"))
            }
            return where
        }

        @JavascriptInterface fun homePermission(id: String, json: String) {
            if (lanAllowed()) { send("easelDone", id, "ok", JSONObject().put("granted", true).toString()); return }
            lanPermId = id
            runOnUiThread { lanPerm.launch("android.permission.ACCESS_LOCAL_NETWORK") }
        }

        @JavascriptInterface fun keysGet(): String = JSONObject().put("civitai", io.github.xororz.localdream.data.EaselKeys.hasCivitai(this@StoriesActivity)).toString()

        @JavascriptInterface fun keysSave(id: String, json: String) = work(id) {
            io.github.xororz.localdream.data.EaselKeys.saveCivitai(this@StoriesActivity, JSONObject(json).optString("civitai"))
            JSONObject().put("civitai", io.github.xororz.localdream.data.EaselKeys.hasCivitai(this@StoriesActivity))
        }

        @JavascriptInterface fun homeGet(): String = EaselHome.info(this@StoriesActivity).toString()

        @JavascriptInterface fun homeSave(id: String, json: String) = work(id) {
            val o = JSONObject(json)
            EaselHome.save(this@StoriesActivity, o.optString("url"), if (o.optBoolean("keep_key")) EaselHome.key(this@StoriesActivity) else o.optString("key"), o.optString("model"), o.optBoolean("on"))
            EaselStoryEngine.status(this@StoriesActivity)
        }

        @JavascriptInterface fun homeTest(id: String, json: String) = work(id) { EaselHome.test(this@StoriesActivity).put("lan_allowed", lanAllowed()) }

        @JavascriptInterface fun deleteBigLlm(): Boolean { EaselLlm.deleteBig(this@StoriesActivity); return true }

        @JavascriptInterface fun importWorld(id: String) = runOnUiThread { importId = id; picker.launch("*/*") }

        @JavascriptInterface fun pickCastPic(id: String) = runOnUiThread { castPickId = id; castPicker.launch("image/*") }

        @JavascriptInterface fun listPics(): String =
            org.json.JSONArray(EaselStoryEngine.picsDir(this@StoriesActivity).list()?.filter { !it.endsWith("_cut.png") }?.toList() ?: emptyList<String>()).toString()

        @JavascriptInterface fun openEasel() {
            startActivity(Intent(this@StoriesActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    companion object { const val HOST = "stories.easel" }
}
