package io.github.xororz.localdream.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xororz.localdream.data.EaselControl
import io.github.xororz.localdream.data.EaselMotion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Background installs of ControlNet types (survive leaving the screen). */
object EaselAddOnJob {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val status = MutableStateFlow<String?>(null)
    val busy = MutableStateFlow(false)
    val tick = MutableStateFlow(0)
    fun installControl(c: android.content.Context, t: EaselControl.Type) {
        if (busy.value) return
        busy.value = true; status.value = "Starting ${t.name}…"
        val app = c.applicationContext
        scope.launch {
            runCatching { EaselControl.install(app, t) { status.value = it } }
                .onFailure { status.value = "Install failed: ${it.message}" }
                .onSuccess { status.value = "${t.name} installed" }
            busy.value = false; tick.value++
        }
    }
}

/** Fraction from a status line like "Downloading Canny: 312 MB of ~720" (null when unknown). */
fun easelInstallFraction(status: String?): Float? {
    val m = Regex("(\\d+) MB of ~(\\d+)").find(status ?: return null) ?: return null
    val a = m.groupValues[1].toFloat(); val b = m.groupValues[2].toFloat()
    return if (b > 0f) (a / b).coerceIn(0f, 1f) else null
}

/** Which ControlNet type is installing now (from the status line), or null. */
private fun installingName(status: String?, busy: Boolean): String? =
    if (!busy) null else EaselControl.types.firstOrNull { status?.contains(it.name) == true }?.name

/** Models tab > Add-ons: everything Easel can download, in one place. */
@Composable
fun EaselAddOns() {
    val context = LocalContext.current
    val ink = Color(0xFF1A1410); val soft = Color(0xFF4A3F35); val teal = Color(0xFF145F74)
    val busy by EaselAddOnJob.busy.collectAsState()
    val status by EaselAddOnJob.status.collectAsState()
    val tick by EaselAddOnJob.tick.collectAsState()
    val mBusy by EaselMotionJob.running.collectAsState()
    val mStatus by EaselMotionJob.status.collectAsState()
    val mInstalled by EaselMotionJob.installedFlow.collectAsState()
    remember { EaselMotionJob.refresh(context); 0 }

    @Composable
    fun row(title: String, desc: String, size: String, installed: Boolean, installing: Boolean, line: String?, enabled: Boolean, onInstall: () -> Unit) {
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (installing) Color(0xFFE3F0F3) else Color.White).padding(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title, fontWeight = FontWeight.SemiBold, color = ink, fontSize = 15.sp)
                    Text(desc, color = soft, fontSize = 12.sp)
                    Text(
                        when { installed -> "✓ Installed"; installing -> "Installing…"; else -> "Needs download ($size)" },
                        color = if (installed) Color(0xFF2E7D32) else if (installing) teal else Color(0xFF8A5A00), fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    )
                }
                if (!installed && !installing) TextButton(onClick = {
                    onInstall()
                    android.widget.Toast.makeText(context, "Installing $title. You can leave this screen; it keeps going.", android.widget.Toast.LENGTH_LONG).show()
                }, enabled = enabled) { Text(if (enabled) "Install" else "Wait", color = teal, fontWeight = FontWeight.Bold) }
            }
            if (installing) {
                val f = easelInstallFraction(line)
                if (f != null) androidx.compose.material3.LinearProgressIndicator(progress = { f }, modifier = Modifier.fillMaxWidth(), color = teal)
                else androidx.compose.material3.LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = teal)
                Text((line ?: "Starting…") + (f?.let { "  ·  ${(it * 100).toInt()}%" } ?: ""), color = teal, fontSize = 12.sp)
            }
        }
    }

    // Video and Keep layout were removed in 1.13: offer to delete their downloads
    var tick2 by remember { mutableIntStateOf(0) }
    val leftovers = remember(tick2) {
        listOf(EaselMotion.dir(context)) + EaselControl.types.map { EaselControl.dir(context, it.id) }
    }.filter { it.exists() && (it.listFiles()?.isNotEmpty() == true) }
    val mb = remember(tick2) { leftovers.sumOf { d -> d.walkTopDown().filter { it.isFile }.sumOf { it.length() } } / 1_000_000 }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Video and Keep layout (ControlNet) were removed: they did not work well on a phone GPU.", color = soft, fontSize = 13.sp)
        if (leftovers.isNotEmpty()) {
            Text("Their downloads still use about ${mb} MB.", color = ink, fontSize = 14.sp)
            androidx.compose.material3.Button(onClick = {
                leftovers.forEach { it.deleteRecursively() }
                tick2++
                android.widget.Toast.makeText(context, "Freed about $mb MB", android.widget.Toast.LENGTH_LONG).show()
            }, colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = teal)) { Text("Delete them and free the space") }
        } else Text("Nothing left to delete.", color = soft, fontSize = 13.sp)
    }
}
