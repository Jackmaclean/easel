package io.github.xororz.localdream.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.xororz.localdream.data.EaselStyles
import io.github.xororz.localdream.data.LoraLibrary
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** Easel: pick LoRAs (and strengths) from the shared library. */
@Composable
fun LoraDialog(onDismiss: () -> Unit, modelId: String? = null, isSdxl: Boolean = false) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var names by remember { mutableStateOf(LoraLibrary.names(context)) }
    var selection by remember { mutableStateOf(LoraLibrary.selection(context)) }
    var busy by remember { mutableStateOf(false) }
    var enhance by remember { mutableStateOf(EaselStyles.enhance(context)) }
    var styles by remember { mutableStateOf(EaselStyles.names(context)) }
    var activeStyle by remember { mutableStateOf(EaselStyles.active(context)) }
    var newStyleName by remember { mutableStateOf("") }

    fun update(sel: Map<String, Float>) {
        selection = sel
        LoraLibrary.saveSelection(context, sel)
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val msg = withContext(Dispatchers.IO) {
                try {
                    "Added ${LoraLibrary.import(context, uri).nameWithoutExtension}"
                } catch (e: Exception) {
                    "Could not add LoRA: ${e.message}"
                }
            }
            names = LoraLibrary.names(context)
            busy = false
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Style & LoRAs") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Enhance prompt", style = MaterialTheme.typography.titleSmall)
                        Text(
                            if (enhance) "On: tidies tags, adds LoRA trigger words, quality tags and face/hand fixes to Leave out"
                            else "Off: your prompt is sent exactly as typed",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = enhance, onCheckedChange = { enhance = it; EaselStyles.setEnhance(context, it) })
                }
                if (enhance) {
                    var aiOn by remember { mutableStateOf(io.github.xororz.localdream.data.EaselLlm.enabled(context)) }
                    var aiInstalled by remember { mutableStateOf(io.github.xororz.localdream.data.EaselLlm.ready(context)) }
                    var aiProgress by remember { mutableStateOf(-1) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Offline AI enhancer", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                when {
                                    aiProgress in 0..99 -> "Downloading… $aiProgress%"
                                    aiInstalled -> "Small on-phone AI rewrites your prompt. Adds no new subjects."
                                    else -> "Needs a one-time ${io.github.xororz.localdream.data.EaselLlm.SIZE_MB} MB download."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (aiInstalled) {
                            Switch(checked = aiOn, onCheckedChange = {
                                aiOn = it
                                io.github.xororz.localdream.data.EaselLlm.setEnabled(context, it)
                            })
                        } else {
                            TextButton(enabled = aiProgress < 0, onClick = {
                                aiProgress = 0
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        runCatching {
                                            io.github.xororz.localdream.data.EaselLlm.download(context) { aiProgress = it }
                                        }.isSuccess
                                    }
                                    aiProgress = -1
                                    aiInstalled = io.github.xororz.localdream.data.EaselLlm.installed(context)
                                    if (aiInstalled) {
                                        aiOn = true
                                        io.github.xororz.localdream.data.EaselLlm.setEnabled(context, true)
                                    }
                                    Toast.makeText(context, if (ok) "AI enhancer ready" else "Download failed", Toast.LENGTH_SHORT).show()
                                }
                            }) { Text("Download") }
                        }
                    }
                }
                HorizontalDivider()
                Text("Styles", style = MaterialTheme.typography.titleSmall)
                if (styles.isEmpty()) {
                    Text(
                        "No styles yet. Save your ticked LoRAs as a style below, or ask Claude to make one.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                styles.forEach { sn ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(
                            selected = activeStyle == sn,
                            onClick = {
                                val next = if (activeStyle == sn) null else sn
                                activeStyle = next
                                EaselStyles.setActive(context, next)
                            },
                        )
                        Text(sn, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        IconButton(onClick = {
                            EaselStyles.delete(context, sn)
                            styles = EaselStyles.names(context)
                            activeStyle = EaselStyles.active(context)
                        }) { Icon(Icons.Default.Delete, contentDescription = "delete style $sn") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newStyleName,
                        onValueChange = { newStyleName = it },
                        label = { Text("New style name") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        enabled = newStyleName.isNotBlank(),
                        onClick = {
                            val loras = org.json.JSONArray()
                            selection.forEach { (n, w) -> loras.put(org.json.JSONObject().put("name", n).put("weight", w.toDouble())) }
                            EaselStyles.save(context, newStyleName.trim(), org.json.JSONObject().put("loras", loras))
                            styles = EaselStyles.names(context)
                            newStyleName = ""
                        },
                    ) { Text("Save") }
                }
                // 1.111: bake the ticked LoRAs into a copy of this model (the original is not changed)
                if (modelId != null && isSdxl) {
                    HorizontalDivider()
                    Text("Bake into a copy of this model", style = MaterialTheme.typography.titleSmall)
                    val bakeStatus by io.github.xororz.localdream.service.EaselBake.status
                    val sel = selection.filter { it.value != 0f }
                    val gb = io.github.xororz.localdream.service.EaselBake.weightBytes(context, modelId) / 1_000_000_000.0
                    val free = io.github.xororz.localdream.service.EaselBake.freeBytes(context) / 1_000_000_000.0
                    Text(
                        "Makes a new model: $modelId with the ticked LoRAs built in for good. Pictures with it skip the LoRA merge. " +
                            "The original model stays as it is. Uses about ${"%.1f".format(gb)} GB (free: ${"%.1f".format(free)} GB). Takes a few minutes; you can close this window.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (sel.isNotEmpty()) Text("Will bake: " + sel.entries.joinToString { "${it.key} ${"%.2f".format(it.value)}" }, style = MaterialTheme.typography.bodySmall)
                    var copyName by remember { mutableStateOf("") }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(value = copyName, onValueChange = { copyName = it }, label = { Text("Name of the copy") }, singleLine = true, modifier = Modifier.weight(1f))
                        TextButton(
                            enabled = sel.isNotEmpty() && copyName.isNotBlank() && !io.github.xororz.localdream.service.EaselBake.running,
                            onClick = { io.github.xororz.localdream.service.EaselBake.startInBackground(context, modelId, sel.map { it.key to it.value }, copyName) },
                        ) { Text("Bake") }
                    }
                    bakeStatus?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                }
                HorizontalDivider()
                Text("LoRAs", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Tick LoRAs to use. SDXL, Pony and Illustrious LoRAs work with your SDXL models; old SD 1.5 LoRAs are skipped. " +
                        "Changing the set takes a few seconds before the next image.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(
                    modifier = Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
                ) {
                    if (names.isEmpty()) {
                        Text("No LoRAs yet. Add a .safetensors LoRA file.", modifier = Modifier.padding(8.dp))
                    }
                    names.forEach { name ->
                        val on = selection.containsKey(name)
                        val w = selection[name] ?: 0.8f
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = on,
                                onCheckedChange = { c -> update(if (c) selection + (name to w) else selection - name) },
                            )
                            Text(
                                name,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            IconButton(onClick = {
                                LoraLibrary.delete(context, name)
                                names = LoraLibrary.names(context)
                                selection = LoraLibrary.selection(context)
                            }) { Icon(Icons.Default.Delete, contentDescription = "delete $name") }
                        }
                        if (on) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Slider(
                                    value = w,
                                    onValueChange = { v ->
                                        update(selection + (name to (Math.round(v * 20) / 20f)))
                                    },
                                    valueRange = -1f..2f,
                                    modifier = Modifier.weight(1f).padding(start = 12.dp),
                                )
                                Text(String.format(Locale.US, "%.2f", w), modifier = Modifier.padding(start = 8.dp))
                            }
                        }
                        HorizontalDivider()
                    }
                }
                OutlinedButton(
                    onClick = { picker.launch(arrayOf("*/*")) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (busy) "Copying…" else "Add LoRA file") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}
