package io.github.xororz.localdream

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import io.github.xororz.localdream.service.EaselTools

/**
 * 2.18: Android's Share menu -> "Easel: send to Claude/Grok". The picture is kept in Easel under a short ID
 * (pic-xxxxxx), the ID is copied, and Claude or Grok edit it by that ID (source_job_id). No link, no upload by hand.
 */
class ShareToEaselActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        val uri: Uri? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else intent.getParcelableExtra(Intent.EXTRA_STREAM)
        val id = runCatching {
            val bmp = contentResolver.openInputStream(uri!!)!!.use { BitmapFactory.decodeStream(it) }!!
            EaselTools.keepForAi(this, bmp)
        }.getOrNull()
        if (id == null) {
            AlertDialog.Builder(this).setTitle("Easel").setMessage("Could not read that picture.")
                .setPositiveButton("OK") { _, _ -> finish() }.setOnCancelListener { finish() }.show()
            return
        }
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Easel picture ID", id))
        AlertDialog.Builder(this).setTitle("Picture ID: $id")
            .setMessage("Copied. Paste it to Claude or Grok with what to change, for example:\n\n\"Edit $id: make the cliff black rock\"\n\nThe picture is also in Easel's Gallery (From Claude and Grok).")
            .setPositiveButton("OK") { _, _ -> finish() }.setOnCancelListener { finish() }.show()
    }
}
