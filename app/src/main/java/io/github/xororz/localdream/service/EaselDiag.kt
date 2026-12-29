package io.github.xororz.localdream.service

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Easel diagnostics for jobs from Claude:
 * - why the app process died last time (Android's own exit records: low memory, native crash, ...);
 * - the engine log kept on disk, so it survives the app being killed;
 * - the job that was running when the app died, so it can be failed instead of hanging.
 */
object EaselDiag {
    private const val PREFS = "easel_diag"
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    private fun reasonName(r: Int) = when (r) {
        ApplicationExitInfo.REASON_LOW_MEMORY -> "low_memory (Android killed Easel to free memory)"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "native_crash"
        ApplicationExitInfo.REASON_CRASH -> "app_crash"
        ApplicationExitInfo.REASON_ANR -> "not_responding"
        ApplicationExitInfo.REASON_SIGNALED -> "signaled (killed by a signal)"
        ApplicationExitInfo.REASON_EXIT_SELF -> "exited"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "user_force_stop"
        ApplicationExitInfo.REASON_USER_STOPPED -> "user_stopped"
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "app_updated"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "excessive_resource_usage"
        ApplicationExitInfo.REASON_FREEZER -> "frozen"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "dependency_died"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "permission_change"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "init_failure"
        ApplicationExitInfo.REASON_OTHER -> "other"
        else -> "unknown($r)"
    }

    /** The last few times Easel's process ended, newest first. */
    fun exitHistory(c: Context, n: Int = 5): JSONArray {
        val out = JSONArray()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return out
        val am = c.getSystemService(ActivityManager::class.java) ?: return out
        runCatching {
            for (e in am.getHistoricalProcessExitReasons(c.packageName, 0, n)) {
                if (e.timestamp <= c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong("exits_after", 0L)) continue
                val o = JSONObject()
                    .put("time", fmt.format(Date(e.timestamp)))
                    .put("process", e.processName)
                    .put("reason", reasonName(e.reason))
                    .put("status", e.status)
                    .put("description", e.description ?: JSONObject.NULL)
                    .put("pss_mb", e.pss / 1024)
                    .put("rss_mb", e.rss / 1024)
                    .put("importance", e.importance)
                if (e.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) {
                    runCatching { e.traceInputStream?.use { it.readBytes().decodeToString().take(1500) } }
                        .getOrNull()?.let { o.put("trace", it) }
                }
                out.put(o)
            }
        }
        return out
    }

    private fun logFile(c: Context) = File(c.filesDir, "engine_log_last.txt")

    fun engineLogFile(c: Context) = logFile(c)
    fun clearEngineExits(c: Context) { c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove("engine_exits").apply() }
    /** Android keeps its own list and an app cannot delete it, so the old entries are only hidden. */
    fun hideExitsUntilNow(c: Context) { c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("exits_after", System.currentTimeMillis()).apply() }

    /** Writes the current engine log to disk (cheap; called at job start and on progress). */
    fun saveEngineLog(c: Context) {
        runCatching { logFile(c).writeText(BackendService.engineLog(80).joinToString("\n")) }
    }

    fun savedEngineLog(c: Context): List<String> =
        runCatching { logFile(c).readLines().takeLast(40) }.getOrDefault(emptyList())

    fun markJob(c: Context, id: String?) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply {
            if (id == null) remove("job") else putString("job", id).putLong("job_at", System.currentTimeMillis())
        }.commit()
    }

    /** The job that was running when the app last died, if any (and clears it). */
    fun takeOrphanJob(c: Context): String? {
        val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val id = p.getString("job", null)
        p.edit().remove("job").commit()
        return id
    }

    // 1.99: every time the picture engine process ends, with its exit code and how Android saw Easel at that moment
    // (importance 100 = on screen, 125 = foreground service, 400 = cached). Exit code 137 = killed by Android (signal 9).
    fun engineExit(c: Context, code: Int, crash: Boolean) {
        runCatching {
            val info = ActivityManager.RunningAppProcessInfo().also { ActivityManager.getMyMemoryState(it) }
            val p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val arr = runCatching { JSONArray(p.getString("engine_exits", "[]")) }.getOrDefault(JSONArray())
            arr.put(JSONObject().put("time", fmt.format(Date())).put("code", code).put("unexpected", crash)
                .put("app_importance", info.importance).put("app_screen", if (info.importance <= 100) "on screen" else "in background"))
            val keep = JSONArray(); for (k in maxOf(0, arr.length() - 8) until arr.length()) keep.put(arr.get(k))
            p.edit().putString("engine_exits", keep.toString()).apply()
        }
    }
    fun engineExits(c: Context): JSONArray =
        runCatching { JSONArray(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("engine_exits", "[]")) }.getOrDefault(JSONArray())
}
