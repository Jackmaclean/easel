package io.github.xororz.localdream.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import io.github.xororz.localdream.MainActivity
import io.github.xororz.localdream.R

/**
 * Reconnects the Claude link after a reboot or an app update, if the user
 * left it switched on. If Android blocks the start (Android 15+ blocks this
 * service type at boot), it posts a "tap to reconnect" notification instead.
 */
class RelayAutoStart : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val prefs = context.getSharedPreferences(RelayBridgeService.PREFS, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(RelayBridgeService.KEY_ENABLED, !prefs.getString(RelayBridgeService.KEY_TOKEN, "").isNullOrEmpty())) return
        try {
            RelayBridgeService.start(context)
        } catch (e: Exception) {
            Log.w("RelayAutoStart", "could not auto-start Claude link", e)
            notifyTapToReconnect(context)
        }
    }

    private fun notifyTapToReconnect(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel("claude_link_restart", "Claude link reconnect", NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = PendingIntent.getActivity(
            context, 2,
            Intent(context, MainActivity::class.java).putExtra(EXTRA_RECONNECT, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        nm.notify(
            4712,
            NotificationCompat.Builder(context, "claude_link_restart")
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("Claude link is off")
                .setContentText("Tap to reconnect Easel to Claude")
                .setContentIntent(open)
                .setAutoCancel(true)
                .build(),
        )
    }

    companion object {
        const val EXTRA_RECONNECT = "easel_reconnect"
    }
}
