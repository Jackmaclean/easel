package io.github.xororz.localdream.ui.screens

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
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
        context.getSharedPreferences("easel_home", android.content.Context.MODE_PRIVATE).edit().putBoolean("loras_by_user", true).apply()   // 2.3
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

    // 2.3: a full-screen LoRA page: search, filters, what each LoRA is for and whether it fits the model.
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("all") }
    var showMore by remember { mutableStateOf(false) }
    var cardsVer by remember { mutableStateOf(0) }
    var renaming by remember { mutableStateOf<String?>(null) }
    val cards = remember(names, cardsVer) { names.associateWith { io.github.xororz.localdream.data.EaselCards.lora(context, it) } }
    val subjects = remember(cards) { cards.values.flatMap { it.cats }.distinct().sorted() }
    val shown = names.filter { n ->
        val card = cards[n]
        val q = query.trim().lowercase()
        (q.isEmpty() || n.lowercase().contains(q) || card?.shown?.lowercase()?.contains(q) == true || card?.notes?.lowercase()?.contains(q) == true || card?.triggers?.lowercase()?.contains(q) == true ||
            card?.cats?.any { it.contains(q) } == true) &&
            when (filter) {
                "all" -> true
                "ticked" -> selection.containsKey(n)
                "fits" -> modelId == null || io.github.xororz.localdream.data.EaselCards.misfit(n, modelId) == null
                "fam:sdxl", "fam:pony", "fam:illustrious" -> io.github.xororz.localdream.data.EaselCards.loraFamily(n) == filter.removePrefix("fam:")
                "untagged" -> card?.cats.isNullOrEmpty()
                else -> card?.cats?.contains(filter) == true
            }
    }.sortedWith(compareBy({ !selection.containsKey(it) }, { (cards[it]?.shown ?: it).lowercase() }))
    renaming?.let { rn ->
        val c0 = io.github.xororz.localdream.data.EaselCards.lora(context, rn)
        var t by remember(rn) { mutableStateOf(c0.shown) }
        var nt by remember(rn) { mutableStateOf(c0.notes.takeIf { !it.startsWith("Unknown LoRA") }.orEmpty()) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Name and notes") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("File: $rn (stays the same, so saved styles and Claude still find it)", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(value = t, onValueChange = { t = it.take(60) }, label = { Text("Name shown in Easel") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = nt, onValueChange = { nt = it }, label = { Text("What it does") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = { TextButton(onClick = {
                io.github.xororz.localdream.data.EaselCards.save(context, c0.copy(title = if (t.trim() == (io.github.xororz.localdream.data.EaselCards.TITLES["lora:$rn"] ?: rn)) "" else t.trim(), notes = nt.trim()))
                cardsVer++; renaming = null
            }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } },
        )
    }
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        androidx.compose.material3.Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("LoRAs", style = MaterialTheme.typography.headlineSmall)
                        Text("${selection.size} ticked of ${names.size}" + (modelId?.let { " · model: $it" } ?: ""),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (selection.isNotEmpty()) TextButton(onClick = { update(emptyMap()) }) { Text("Untick all") }
                    androidx.compose.material3.Button(onClick = onDismiss) { Text("Done") }
                }
                OutlinedTextField(value = query, onValueChange = { query = it }, singleLine = true, label = { Text("Search name, subject, trigger or note") },
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val chips = buildList {
                        add("all" to "All"); add("ticked" to "Ticked (${selection.size})")
                        if (modelId != null) add("fits" to "Fits this model")
                        add("fam:sdxl" to "SDXL"); add("fam:pony" to "Pony"); add("fam:illustrious" to "Illustrious")
                        subjects.forEach { add(it to it.replaceFirstChar { c -> c.uppercase() }) }
                        add("untagged" to "No card")
                    }
                    chips.forEach { (k, label) -> androidx.compose.material3.FilterChip(selected = filter == k, onClick = { filter = k }, label = { Text(label) }) }
                }
                androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (shown.isEmpty()) item { Text(if (names.isEmpty()) "No LoRAs yet. Add a .safetensors LoRA file (More, below)." else "No LoRA matches.", modifier = Modifier.padding(12.dp)) }
                    items(shown.size, key = { shown[it] }) { idx ->
                        val name = shown[idx]
                        val card = cards[name]
                        val on = selection.containsKey(name)
                        val w = selection[name] ?: (card?.weight ?: 0.8f)
                        val fam = io.github.xororz.localdream.data.EaselCards.loraFamily(name)
                        val bad = modelId?.let { io.github.xororz.localdream.data.EaselCards.misfit(name, it) }
                        androidx.compose.material3.Card(
                            onClick = { update(if (on) selection - name else selection + (name to w)) },
                            colors = androidx.compose.material3.CardDefaults.cardColors(
                                containerColor = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = on, onCheckedChange = { c -> update(if (c) selection + (name to w) else selection - name) })
                                    Column(Modifier.weight(1f)) {
                                        Text(card?.shown ?: name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        if ((card?.shown ?: name) != name) Text("File: $name", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(fam.replaceFirstChar { it.uppercase() } + (card?.cats?.takeIf { it.isNotEmpty() }?.let { " · good for: " + it.joinToString(", ") } ?: " · no card yet"),
                                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    IconButton(onClick = { renaming = name }) { Icon(Icons.Default.Edit, contentDescription = "rename $name") }
                                    IconButton(onClick = {
                                        LoraLibrary.delete(context, name)
                                        names = LoraLibrary.names(context)
                                        selection = LoraLibrary.selection(context)
                                    }) { Icon(Icons.Default.Delete, contentDescription = "delete $name") }
                                }
                                card?.notes?.takeIf { it.isNotBlank() && !it.startsWith("Unknown LoRA") }?.let {
                                    Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                card?.triggers?.takeIf { it.isNotBlank() && it != "[]" }?.let {
                                    Text("Trigger words: " + it.trim('[', ']').replace("\"", ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                if (bad != null) Text("⚠ Not for this model: $bad", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                if (on) Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("Strength", style = MaterialTheme.typography.bodySmall)
                                    Slider(value = w, onValueChange = { v -> update(selection + (name to (Math.round(v * 20) / 20f))) },
                                        valueRange = -1f..2f, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
                                    Text(String.format(Locale.US, "%.2f", w))
                                }
                            }
                        }
                    }
                    item {
                        TextButton(onClick = { showMore = !showMore }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (showMore) "Hide: styles, bake, enhance, add a LoRA file ▴" else "More: styles, bake, enhance, add a LoRA file ▾")
                        }
                    }
                    if (showMore) item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 24.dp)) {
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
                OutlinedButton(
                    onClick = { picker.launch(arrayOf("*/*")) },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (busy) "Copying…" else "Add LoRA file") }
                        }
                    }
                }
            }
        }
    }
}
