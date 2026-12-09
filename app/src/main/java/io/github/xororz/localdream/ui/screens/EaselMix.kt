package io.github.xororz.localdream.ui.screens

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import io.github.xororz.localdream.service.EaselImport
import io.github.xororz.localdream.service.EaselMerge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

/** Runs a model mix in the background (survives closing the dialog). */
object EaselMixJob {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val status = MutableStateFlow<String?>(null)
    val progress = MutableStateFlow(0f)
    val running = MutableStateFlow(false)

    fun start(context: Context, name: String, uris: List<Uri>, weights: List<Float>) {
        if (running.value) return
        running.value = true; progress.value = 0f; status.value = "Mixing…"
        val app = context.applicationContext
        scope.launch {
            val out = File(app.getExternalFilesDir(null) ?: app.filesDir, "$name.safetensors")
            try {
                val n = EaselMerge.merge(app, uris, weights, out) { p ->
                    progress.value = p * 0.5f; status.value = "Mixing… ${(p * 100).roundToInt()}%"
                }
                status.value = "Mixed $n parts. Importing as $name…"
                progress.value = 0.5f
                val r = EaselImport.convertModel(app, "$name.safetensors", Uri.fromFile(out))
                status.value = r.fold({ "Ready: $it is in Models/LoRAs" }, { "Import failed: ${it.message}" })
                progress.value = 1f
            } catch (e: Throwable) {
                status.value = "Mix failed: ${e.message}"
            } finally {
                out.delete()
                running.value = false
            }
        }
    }
}

@Composable
fun EaselMixDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val picked = remember { mutableStateListOf<Pair<Uri, String>>() }
    val weights = remember { mutableStateListOf<Float>() }
    var name by remember { mutableStateOf("") }
    val running by EaselMixJob.running.collectAsState()
    val status by EaselMixJob.status.collectAsState()
    val progress by EaselMixJob.progress.collectAsState()
    val ink = Color(0xFF1A1410); val soft = Color(0xFF4A3F35); val teal = Color(0xFF145F74)

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && picked.size < 3) {
            val n = DocumentFile.fromSingleUri(context, uri)?.name ?: "model.safetensors"
            picked.add(uri to n); weights.add(1f)
            if (name.isBlank() || name.startsWith("Mix_")) {
                name = "Mix_" + picked.joinToString("_") { it.second.substringBeforeLast('.').take(10).replace(Regex("[^A-Za-z0-9]"), "") }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onClose,
        containerColor = Color.White,
        title = { Text("Mix models", fontWeight = FontWeight.Bold, color = ink) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Blend 2 or 3 SD 1.5 model files (.safetensors) into a new model. Pick the original files you downloaded.", color = soft, fontSize = 13.sp)
                val total = weights.sum().takeIf { it > 0f } ?: 1f
                picked.forEachIndexed { i, (_, n) ->
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(n, color = ink, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1)
                            Text("${(weights[i] / total * 100).roundToInt()}%", color = teal, fontWeight = FontWeight.Bold)
                            TextButton(onClick = { picked.removeAt(i); weights.removeAt(i) }, enabled = !running) { Text("✕", color = soft) }
                        }
                        Slider(value = weights[i], onValueChange = { weights[i] = it }, valueRange = 0.05f..1f, enabled = !running)
                    }
                }
                if (picked.size < 3) TextButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !running) {
                    Text(if (picked.isEmpty()) "+ Pick the first model file" else "+ Add another model file", color = teal, fontWeight = FontWeight.SemiBold)
                }
                OutlinedTextField(
                    value = name, onValueChange = { name = it.replace(Regex("[^A-Za-z0-9_-]"), "").take(40) },
                    label = { Text("New model name") }, singleLine = true, enabled = !running, modifier = Modifier.fillMaxWidth(),
                )
                if (status != null) {
                    if (running) LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = teal)
                    Text(status ?: "", color = ink, fontSize = 13.sp)
                }
                Text("Takes about 5–10 minutes and needs about 4 GB of free space while it works. You can close this box, but keep Easel open until it is ready.", color = soft, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(
                onClick = { EaselMixJob.start(context, name, picked.map { it.first }, weights.toList()) },
                enabled = !running && picked.size >= 2 && name.length >= 3,
            ) { Text("Mix", color = teal, fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(if (running) "Hide" else "Close", color = soft) } },
    )
}
