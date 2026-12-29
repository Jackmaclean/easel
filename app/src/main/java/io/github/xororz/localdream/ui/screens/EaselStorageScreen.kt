package io.github.xororz.localdream.ui.screens

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.xororz.localdream.data.EaselModels
import io.github.xororz.localdream.data.EaselStorage
import io.github.xororz.localdream.data.ModelRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val SInk = Color(0xFF121826)
private val SSoft = Color(0xFF64748B)
private val SPaper = Color(0xFFF6F8FC)
private val SCard = Color(0xFFFFFFFF)
private val SAccent = Color(0xFF1D3FBF)
private val SBar = Color(0xFFF5B83D)
private val SDanger = Color(0xFFB3261E)

/** Storage: what Easel keeps on the phone, with sizes and delete buttons. Light theme. */
@Composable
fun EaselStorageDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var groups by remember { mutableStateOf<List<EaselStorage.Group>?>(null) }
    var total by remember { mutableStateOf(0L) }
    var free by remember { mutableStateOf(0L) }
    var tick by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf<EaselStorage.Item?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(tick) {
        groups = null
        withContext(Dispatchers.IO) {
            val g = EaselStorage.scan(context)
            val t = EaselStorage.appTotal(context)
            val f = context.filesDir.usableSpace
            withContext(Dispatchers.Main) { groups = g; total = t; free = f }
        }
    }

    fun doDelete(item: EaselStorage.Item) {
        busy = true
        scope.launch {
            val freed = withContext(Dispatchers.IO) {
                val b = EaselStorage.delete(item)
                item.modelId?.let { EaselModels.unhide(context, it) }
                b
            }
            item.modelId?.let { ModelRepository.getInstance(context).refreshAllModels() }
            busy = false
            Toast.makeText(context, "Freed ${EaselStorage.mb(freed)}", Toast.LENGTH_SHORT).show()
            tick++
        }
    }

    confirm?.let { item ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text("Delete ${item.label}?") },
            text = {
                Text(
                    "This frees ${EaselStorage.mb(item.bytes)}. " +
                        (if (item.note.isNotBlank()) "${item.note}. " else "") + "It cannot be undone.",
                )
            },
            confirmButton = { TextButton(onClick = { confirm = null; doDelete(item) }) { Text("Delete", color = SDanger) } },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Cancel") } },
        )
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(SPaper).statusBarsPadding().navigationBarsPadding()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().background(SCard).padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text("Storage", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = SInk, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("Close", color = SAccent) }
            }
            val g = groups
            if (g == null || busy) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = SBar)
                        Spacer(Modifier.height(10.dp))
                        Text(if (busy) "Deleting…" else "Measuring…", color = SSoft)
                    }
                }
                return@Column
            }
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                // summary
                Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(SCard).padding(16.dp)) {
                    Text("Easel uses ${EaselStorage.mb(total)}", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = SInk)
                    Text("Free on the phone: ${EaselStorage.mb(free)}", color = SSoft, fontSize = 13.sp)
                    Spacer(Modifier.height(10.dp))
                    val maxG = (g.maxOfOrNull { it.bytes } ?: 1L).coerceAtLeast(1L)
                    g.forEach { grp ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 3.dp)) {
                            Text(grp.title, fontSize = 13.sp, color = SInk, modifier = Modifier.weight(0.42f))
                            LinearProgressIndicator(
                                progress = { grp.bytes.toFloat() / maxG },
                                color = SBar, trackColor = Color(0xFFEEF2FB),
                                modifier = Modifier.weight(0.38f).height(6.dp).clip(RoundedCornerShape(3.dp)),
                            )
                            Text(EaselStorage.mb(grp.bytes), fontSize = 12.sp, color = SSoft, modifier = Modifier.weight(0.2f).padding(start = 8.dp))
                        }
                    }
                    val leftovers = g.firstOrNull { it.title == "Leftovers" }?.bytes ?: 0L
                    if (leftovers > 1_000_000) {
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = {
                                busy = true
                                scope.launch {
                                    val freed = withContext(Dispatchers.IO) { EaselStorage.cleanLeftovers(context) }
                                    busy = false
                                    Toast.makeText(context, "Cleaned up ${EaselStorage.mb(freed)}", Toast.LENGTH_SHORT).show()
                                    tick++
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = SAccent),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Clean up leftovers") }
                    }
                    // one tap to drop every SD 1.5 model (Easel now runs SDXL); LoRAs and ControlNets stay
                    val sd15 = g.flatMap { it.items }.filter { it.note.startsWith("SD 1.5") }
                    val sd15Models = sd15.count { it.modelId != null }
                    if (sd15.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = {
                                confirm = EaselStorage.Item(
                                    "everything made for SD 1.5 ($sd15Models models, ${sd15.size - sd15Models} LoRAs, ControlNets and embeddings)", sd15.sumOf { it.bytes }, sd15.flatMap { it.files },
                                    "SDXL models and SDXL LoRAs stay. Easel then runs on SDXL only",
                                    modelId = sd15.firstOrNull { it.modelId != null }?.modelId, whole = true,
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Remove everything SD 1.5 (${sd15.size} items, ${EaselStorage.mb(sd15.sumOf { it.bytes })})", color = SDanger) }
                    }
                }
                g.forEach { grp ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(SCard).padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(grp.title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = SInk, modifier = Modifier.weight(1f))
                            Text(EaselStorage.mb(grp.bytes), color = SSoft, fontSize = 13.sp)
                        }
                        if (grp.hint.isNotBlank()) Text(grp.hint, color = SSoft, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp, bottom = 4.dp))
                        grp.items.forEach { item ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(item.label, color = SInk, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val sub = listOf(EaselStorage.mb(item.bytes), item.note.takeIf { grp.title == "Picture models" || grp.title == "Story AIs" } ?: "")
                                        .filter { it.isNotBlank() }.joinToString(" · ")
                                    Text(sub, color = SSoft, fontSize = 12.sp)
                                }
                                if (item.files.isNotEmpty()) Text(
                                    "Delete", color = SDanger, fontSize = 13.sp,
                                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { confirm = item }.padding(horizontal = 10.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
                Text(
                    "Files you downloaded yourself (in Downloads or your watch folder) are not counted here. " +
                        "After Easel imports them you can delete them in your Files app.",
                    color = SSoft, fontSize = 12.sp, modifier = Modifier.padding(4.dp),
                )
            }
        }
    }
}
