package io.github.xororz.localdream.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * 2.29: long Stories jobs (turn, picture, summary, world, tags) belong to the APP, not to the screen.
 * A job keeps running when the screen closes. Its last progress and its result are kept (also on disk), until the
 * page picks them up with [ack]. A page that opens later asks [snapshot] for everything still running or finished.
 */
object StoryJobs {
    class Job(val id: String, val kind: String) {
        @Volatile var msg = ""
        @Volatile var status = "running"        // running | ok | error
        @Volatile var result: String? = null
        val started = System.currentTimeMillis()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()

    /** The open page, if any: (function, args). Set by the screen while it is shown. */
    @Volatile private var sink: ((String, Array<String>) -> Unit)? = null
    fun attach(s: (String, Array<String>) -> Unit) { sink = s }
    fun detach(s: (String, Array<String>) -> Unit) { if (sink === s) sink = null }
    fun runningCount() = jobs.values.count { it.status == "running" }

    private fun dir(c: Context) = File(c.filesDir, "story_jobs").apply { mkdirs() }

    fun start(c: Context, id: String, kind: String, block: suspend ((String) -> Unit) -> JSONObject) {
        val app = c.applicationContext
        val job = Job(id, kind)
        jobs[id] = job
        runCatching { app.startForegroundService(Intent(app, StoryJobService::class.java)) }
        scope.launch {
            try {
                val r = block { m -> if (!m.startsWith("PREVIEW:")) job.msg = m; sink?.invoke("easelProgress", arrayOf(id, m)) }
                job.result = r.toString(); job.status = "ok"
            } catch (e: Throwable) {
                EaselStoryEngine.log("job $id failed", e)
                job.result = JSONObject().put("error", e.message ?: e.javaClass.simpleName).toString(); job.status = "error"
            }
            runCatching { File(dir(app), "$id.json").writeText(JSONObject().put("id", id).put("kind", kind).put("status", job.status).put("result", job.result).toString()) }
            val s = sink
            if (s != null) s("easelDone", arrayOf(id, job.status, job.result!!))
            // with no page open the result waits (memory + disk) until a page asks for it
            if (runningCount() == 0) runCatching { app.stopService(Intent(app, StoryJobService::class.java)) }
        }
    }

    /** Everything the page may have missed: still running, or finished while it was away. */
    fun snapshot(c: Context): JSONArray {
        val out = JSONArray()
        jobs.values.forEach { j -> out.put(JSONObject().put("id", j.id).put("kind", j.kind).put("status", j.status).put("msg", j.msg).put("result", j.result ?: JSONObject.NULL)) }
        // finished results from an earlier run of the app (the process was closed before the page read them)
        dir(c).listFiles()?.forEach { f ->
            runCatching {
                val o = JSONObject(f.readText())
                if (!jobs.containsKey(o.getString("id"))) out.put(JSONObject().put("id", o.getString("id")).put("kind", o.optString("kind")).put("status", o.getString("status")).put("msg", "").put("result", o.optString("result")))
            }
        }
        return out
    }

    fun ack(c: Context, id: String) {
        jobs[id]?.let { if (it.status != "running") jobs.remove(id) }
        runCatching { File(dir(c), "$id.json").delete() }
    }

    /** A job the page has given up on (the story was deleted): drop its saved result. */
    fun forget(c: Context, id: String) = ack(c, id)
}

/** Keeps the app alive while a Stories job runs with the screen closed. */
class StoryJobService : Service() {
    override fun onBind(i: Intent?): IBinder? = null
    override fun onStartCommand(i: Intent?, f: Int, s: Int): Int {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("story_jobs", "Stories", NotificationManager.IMPORTANCE_LOW))
        val n: Notification = NotificationCompat.Builder(this, "story_jobs")
            .setSmallIcon(android.R.drawable.stat_notify_sync).setContentTitle("Easel Stories").setContentText("Writing and painting your story")
            .setOngoing(true).build()
        if (android.os.Build.VERSION.SDK_INT >= 29) startForeground(77, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(77, n)
        return START_NOT_STICKY
    }
}
