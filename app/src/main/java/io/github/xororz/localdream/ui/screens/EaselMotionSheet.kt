package io.github.xororz.localdream.ui.screens

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xororz.localdream.data.EaselMotion
import io.github.xororz.localdream.service.BackgroundGenerationService
import io.github.xororz.localdream.service.EaselEngine
import io.github.xororz.localdream.service.EaselVideo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Background job for install and for making a motion video (survives closing the sheet). */
object EaselMotionJob {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val status = MutableStateFlow<String?>(null)
    val running = MutableStateFlow(false)
    val installedFlow = MutableStateFlow(false)

    fun refresh(c: Context) { installedFlow.value = EaselMotion.installed(c) }

    fun install(c: Context) {
        if (running.value) return
        running.value = true; status.value = "Starting download…"
        val app = c.applicationContext
        scope.launch {
            runCatching { EaselMotion.install(app) { status.value = it } }
                .onFailure { status.value = "Install failed: ${it.message}" }
            refresh(app); running.value = false
        }
    }

    fun make(c: Context, modelId: String, prompt: String, negative: String, size: Int, start: Bitmap?, keep: Float, gpu: Boolean) {
        if (running.value) return
        running.value = true; status.value = "Waiting for the engine…"
        val app = c.applicationContext
        scope.launch {
            val r = runCatching {
                EaselEngine.use(EaselEngine.STUDIO) {
                    EaselMotion.make(app, "http://" + BackgroundGenerationService.LOCAL_BACKEND_HOST, modelId, prompt, negative,
                        size, (Math.random() * 1e9).toLong(), start, keep, useGpu = gpu) { status.value = it }
                }
            }
            r.onSuccess { u ->
                if (u != null) { status.value = "Saved to Movies/Easel"; withContext(Dispatchers.Main) { EaselVideo.play(app, u) } }
                else status.value = "Could not save the video"
            }.onFailure { status.value = "Motion failed: ${it.message}" }
            running.value = false
        }
    }
}

@Composable
fun EaselMotionDialog(modelId: String, prompt0: String, negative: String, picture: Bitmap?, onClose: () -> Unit) {
    val context = LocalContext.current
    remember { EaselMotionJob.refresh(context); 0 }
    val installed by EaselMotionJob.installedFlow.collectAsState()
    val running by EaselMotionJob.running.collectAsState()
    val status by EaselMotionJob.status.collectAsState()
    var prompt by remember { mutableStateOf(prompt0) }
    var usePic by remember { mutableStateOf(picture != null) }
    var keep by remember { mutableFloatStateOf(0.25f) }
    var size by remember { mutableIntStateOf(384) }
    var gpu by remember { mutableStateOf(true) }
    val ink = Color(0xFF1A1410); val soft = Color(0xFF4A3F35); val teal = Color(0xFF145F74)

    AlertDialog(
        onDismissRequest = onClose,
        containerColor = Color.White,
        title = { Text("Motion video (AI)", fontWeight = FontWeight.Bold, color = ink) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!installed) {
                    Text("Makes a 2-second clip with real motion (16 frames) using AnimateDiff-Lightning by ByteDance. " +
                        "One-time download of about 908 MB, which your phone converts to about 514 MB.", color = soft, fontSize = 13.sp)
                    TextButton(onClick = { EaselMotionJob.install(context) }, enabled = !running) {
                        Text(if (running) "Installing…" else "Install motion", color = teal, fontWeight = FontWeight.Bold)
                    }
                } else {
                    OutlinedTextField(value = prompt, onValueChange = { prompt = it }, label = { Text("What moves, and how") },
                        minLines = 2, modifier = Modifier.fillMaxWidth(), enabled = !running)
                    Text("Tip: describe the motion, for example \"dog wagging its tail, ears moving, gentle wind\".", color = soft, fontSize = 12.sp)
                    if (picture != null) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Image(picture.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)))
                            Text("Start from this picture", color = ink, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Switch(checked = usePic, onCheckedChange = { usePic = it }, enabled = !running)
                        }
                        if (usePic) {
                            // 4 steps: 0% runs all 4 (most motion), 25% runs the last 3 (stays closer to the picture)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(selected = keep >= 0.2f, onClick = { keep = 0.25f }, label = { Text("Closer to picture") }, enabled = !running)
                                FilterChip(selected = keep < 0.2f, onClick = { keep = 0f }, label = { Text("More motion") }, enabled = !running)
                            }
                            Text(if (keep >= 0.2f) "Keeps your picture's look; moderate motion." else "Strong motion; the picture is only a loose guide.", color = soft, fontSize = 12.sp)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(256 to "Fast", 384 to "Normal", 512 to "Best").forEach { (s, l) ->
                            FilterChip(selected = size == s, onClick = { size = s }, label = { Text("$l $s") }, enabled = !running)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Use GPU (faster; turn off if the video looks wrong)", color = ink, modifier = Modifier.weight(1f), fontSize = 14.sp)
                        Switch(checked = gpu, onCheckedChange = { gpu = it }, enabled = !running)
                    }
                    Text(if (gpu) "About 2–4 minutes." else "On CPU: about 5–8 minutes. Bigger sizes take longer and use more memory.", color = soft, fontSize = 12.sp)
                }
                if (status != null) {
                    if (running) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = teal)
                    Text(status ?: "", color = ink, fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            if (installed) TextButton(
                onClick = { EaselMotionJob.make(context, modelId, prompt, negative, size, if (usePic) picture else null, keep, gpu) },
                enabled = !running && prompt.isNotBlank(),
            ) { Text("Make video", color = teal, fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(if (running) "Hide" else "Close", color = soft) } },
    )
}
