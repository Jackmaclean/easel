package io.github.xororz.localdream

import android.annotation.SuppressLint
import android.content.Intent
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
import io.github.xororz.localdream.data.EaselLlm
import io.github.xororz.localdream.service.EaselStoryEngine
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
        setContentView(web)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            textZoom = 100
        }
        web.addJavascriptInterface(Bridge(), "EaselStories")
        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val u = request.url
                if (u.host != HOST) return null
                val path = u.path.orEmpty().trimStart('/')
                return try {
                    if (path.startsWith("pic/")) {
                        val f = File(EaselStoryEngine.picsDir(this@StoriesActivity), File(path).name)
                        if (!f.exists()) return WebResourceResponse("text/plain", "utf-8", 404, "Not found", null, null)
                        WebResourceResponse("image/jpeg", null, FileInputStream(f))
                    } else {
                        val name = path.ifEmpty { "index.html" }.substringAfterLast('/')
                        val mime = when {
                            name.endsWith(".html") -> "text/html"
                            name.endsWith(".css") -> "text/css"
                            name.endsWith(".js") -> "application/javascript"
                            name.endsWith(".svg") -> "image/svg+xml"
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
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                web.evaluateJavascript("window.easelBack ? easelBack() : false") { r ->
                    if (r != "true") finish()
                }
            }
        })
        web.loadUrl("https://$HOST/index.html")
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }

    private fun send(fn: String, vararg args: String) {
        val js = "window.$fn && $fn(" + args.joinToString(",") { JSONObject.quote(it) } + ")"
        runOnUiThread { if (!isDestroyed) web.evaluateJavascript(js, null) }
    }

    private fun work(id: String, block: suspend ((String) -> Unit) -> JSONObject) {
        busy++
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        lifecycleScope.launch {
            try {
                val r = withContext(Dispatchers.IO) { block { msg -> send("easelProgress", id, msg) } }
                send("easelDone", id, "ok", r.toString())
            } catch (e: Throwable) {
                EaselStoryEngine.log("job $id failed", e)
                send("easelDone", id, "error", JSONObject().put("error", e.message ?: e.javaClass.simpleName).toString())
            } finally {
                busy--
                if (busy <= 0) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    inner class Bridge {
        @JavascriptInterface fun status(): String = EaselStoryEngine.status(this@StoriesActivity).toString()

        @JavascriptInterface fun turn(id: String, json: String) =
            work(id) { EaselStoryEngine.turn(this@StoriesActivity, JSONObject(json)) }

        @JavascriptInterface fun paint(id: String, json: String) =
            work(id) { p -> EaselStoryEngine.paint(this@StoriesActivity, JSONObject(json), p) }

        @JavascriptInterface fun cancel() = EaselStoryEngine.cancel()

        @JavascriptInterface fun installLlm(id: String, smart: Boolean) = work(id) { p ->
            val c = this@StoriesActivity
            if (smart) EaselLlm.downloadSmart(c) { p("Downloading the smart story AI: $it%") }
            else EaselLlm.download(c) { p("Downloading the story AI: $it%") }
            EaselStoryEngine.status(c)
        }

        @JavascriptInterface fun saveToGallery(file: String): Boolean =
            EaselStoryEngine.saveToGallery(this@StoriesActivity, file) != null

        @JavascriptInterface fun deletePic(file: String) {
            File(EaselStoryEngine.picsDir(this@StoriesActivity), File(file).name).delete()
        }

        @JavascriptInterface fun openEasel() {
            startActivity(Intent(this@StoriesActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    companion object { const val HOST = "stories.easel" }
}
