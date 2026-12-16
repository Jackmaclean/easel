package io.github.xororz.localdream.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.xororz.localdream.data.EaselCards
import kotlin.math.roundToInt

private val CInk = Color(0xFF121826)
private val CSoft = Color(0xFF4B5565)
private val CTeal = Color(0xFF1D3FBF)
private val CCream = Color(0xFFF6F8FC)

/** Edit the Auto card of one model or LoRA. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EaselCardDialog(kind: String, id: String, title: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val card = remember(kind, id) { if (kind == "lora") EaselCards.lora(context, id) else EaselCards.model(context, id) }
    val cats = remember { mutableStateListOf<String>().apply { addAll(card.cats) } }
    var steps by remember { mutableIntStateOf(card.steps) }
    var cfg by remember { mutableFloatStateOf(card.cfg) }
    var sch by remember { mutableStateOf(card.scheduler) }
    var weight by remember { mutableFloatStateOf(card.weight) }
    var triggers by remember { mutableStateOf(card.triggers) }
    var notes by remember { mutableStateOf(card.notes) }
    var shownName by remember { mutableStateOf(card.shown) }
    var allCats by remember { mutableStateOf(EaselCards.allCats(context)) }
    var newName by remember { mutableStateOf("") }
    var newWords by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onClose, containerColor = CCream,
        title = { Text("Auto card: $title", color = CInk, fontWeight = FontWeight.Bold, fontSize = 17.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    (if (card.guessed) "Guessed from the file name. " else "") + "Auto uses this card to pick ${if (kind == "lora") "this LoRA" else "this model"} for a prompt.",
                    fontSize = 12.sp, color = CSoft,
                )
                Text("Good at", fontWeight = FontWeight.SemiBold, color = CInk)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    allCats.forEach { c -> FilterChip(selected = c in cats, onClick = { if (c in cats) cats.remove(c) else cats.add(c) }, label = { Text(c) }) }
                }
                Text("New subject", fontWeight = FontWeight.SemiBold, color = CInk, fontSize = 13.sp)
                Text("For things the list doesn't have (food, a car brand, a game's look). Give it a name and the words in a prompt that mean it.", fontSize = 12.sp, color = CSoft)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = newName, onValueChange = { newName = it }, singleLine = true, label = { Text("Name") }, modifier = Modifier.weight(0.8f))
                    OutlinedTextField(value = newWords, onValueChange = { newWords = it }, singleLine = true, label = { Text("Words, comma separated") }, modifier = Modifier.weight(1.2f))
                }
                TextButton(onClick = {
                    EaselCards.addSubject(context, newName, newWords.split(','))
                    val n = newName.trim().lowercase().replace(Regex("[^a-z0-9 -]"), "").take(24)
                    allCats = EaselCards.allCats(context); if (n in allCats && n !in cats) cats.add(n)
                    newName = ""; newWords = ""
                }, enabled = newName.isNotBlank()) { Text("Add subject", color = CTeal) }
                if (kind == "lora") {
                    Text("Weight ${"%.2f".format(weight)}", color = CInk)
                    Slider(value = weight, onValueChange = { weight = (it * 20).roundToInt() / 20f }, valueRange = -1f..1.5f)
                    OutlinedTextField(value = triggers, onValueChange = { triggers = it }, label = { Text("Trigger words (comma separated)") },
                        placeholder = { Text("Auto suggests them; it never adds them by itself") }, modifier = Modifier.fillMaxWidth())
                } else {
                    Text(if (steps == 0) "Steps: keep my setting" else "Steps: $steps", color = CInk)
                    Slider(value = steps.toFloat(), onValueChange = { steps = it.roundToInt() }, valueRange = 0f..50f)
                    Text(if (cfg == 0f) "CFG: keep my setting" else "CFG: ${"%.1f".format(cfg)}", color = CInk)
                    Slider(value = cfg, onValueChange = { cfg = (it * 2).roundToInt() / 2f }, valueRange = 0f..12f)
                    Text("Sampler", color = CInk)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (listOf("") + listOf("dpm_karras", "dpm", "euler_a", "euler", "dpm_sde_karras")).forEach { s ->
                            FilterChip(selected = sch == s, onClick = { sch = s }, label = { Text(s.ifBlank { "keep mine" }) })
                        }
                    }
                }
                OutlinedTextField(value = shownName, onValueChange = { shownName = it.take(60) }, label = { Text("Name shown in Easel (file stays the same)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(onClick = {
                EaselCards.save(context, card.copy(cats = allCats.filter { it in cats }, steps = steps, cfg = cfg, scheduler = sch, weight = weight, triggers = triggers.trim(), notes = notes.trim(),
                    title = if (shownName.trim() == (EaselCards.TITLES["${card.kind}:${card.id}"] ?: card.id)) "" else shownName.trim()))
                onClose()
            }, colors = ButtonDefaults.buttonColors(containerColor = CTeal)) { Text("Save") }
        },
        dismissButton = {
            Row {
                if (!card.guessed) TextButton(onClick = { EaselCards.reset(context, kind, id); onClose() }) { Text("Reset", color = CSoft) }
                TextButton(onClick = onClose) { Text("Cancel", color = CSoft) }
            }
        },
    )
}

/** Shows the Auto plan before painting. You can change the model and LoRAs; Easel learns from the changes. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EaselAutoPlanDialog(
    plan: EaselCards.Plan,
    prompt: String,
    models: List<Pair<String, String>>,
    allLoras: List<String>,
    embeddings: List<String>,
    helperReady: Boolean,
    onPaint: (EaselCards.Plan, Boolean, String?) -> Unit,   // plan as changed, use clean-up embeddings, new prompt (null = keep mine)
    onPaintMyWay: () -> Unit,
    mine: String = "",
    onAddWords: (String) -> Unit,
    onTurnOff: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var modelId by remember { mutableStateOf(plan.modelId) }
    val loras = remember { mutableStateListOf<Pair<String, Float>>().apply { addAll(plan.loras) } }
    var pickModel by remember { mutableStateOf(false) }
    var addLora by remember { mutableStateOf(false) }
    var useEmb by remember { mutableStateOf(embeddings.isNotEmpty()) }
    var helperText by remember { mutableStateOf<String?>(null) }
    var useHelper by remember { mutableStateOf(false) }
    var helperBusy by remember { mutableStateOf(false) }
    val modelName = models.firstOrNull { it.first == modelId }?.second ?: modelId
    AlertDialog(
        onDismissRequest = onClose, containerColor = CCream,
        title = { Text("Auto plan", color = CInk, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                plan.why.filter { !it.startsWith("Model:") && !it.startsWith("LoRAs:") && !it.startsWith("No LoRA") && !it.startsWith("Your LoRA") }.forEach { Text("• $it", color = CSoft, fontSize = 13.sp) }
                // model
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Model", fontSize = 12.sp, color = CSoft)
                        Text(EaselCards.model(context, modelId).shown + if (modelId != plan.modelId) "  (your pick)" else "", fontWeight = FontWeight.SemiBold, color = CInk)
                    }
                    TextButton(onClick = { pickModel = !pickModel }) { Text(if (pickModel) "Close" else "Change", color = CTeal) }
                }
                // 2.3: models ranked for this prompt, each with what it is best at
                if (pickModel) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White).padding(6.dp)) {
                    val order = plan.modelScores.map { it.first }
                    val top = order.firstOrNull()
                    models.sortedBy { (id, _) -> order.indexOf(id).let { if (it < 0) 999 else it } }.forEach { (id, name) ->
                        val card = EaselCards.model(context, id)
                        Column(Modifier.fillMaxWidth().clickable { modelId = id; pickModel = false }.padding(vertical = 8.dp, horizontal = 6.dp)) {
                            Text((if (id == modelId) "✓ " else "") + card.shown + if (id == top) "  ★ best fit for this prompt" else "",
                                color = CInk, fontSize = 14.sp, fontWeight = if (id == modelId) FontWeight.SemiBold else FontWeight.Normal)
                            Text("Best for: " + (card.cats.takeIf { it.isNotEmpty() }?.joinToString(", ") ?: "not set (edit its card in Models)"),
                                color = CSoft, fontSize = 12.sp)
                        }
                    }
                }
                // LoRAs
                Text("LoRAs", fontSize = 12.sp, color = CSoft)
                if (loras.isEmpty()) Text("None", color = CInk, fontSize = 14.sp)
                loras.forEachIndexed { i, (n, w) ->
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(EaselCards.lora(context, n).shown + "  ${"%.2f".format(w)}" + if (n in plan.yours) "  (your pick)" else "  (suggested)", color = CInk, fontSize = 14.sp)
                            EaselCards.misfit(n, modelId)?.let { Text("⚠ $it", color = Color(0xFFC2410C), fontSize = 12.sp) }
                        }
                        TextButton(onClick = { loras.removeAt(i) }) { Text("✕", color = CSoft) }
                    }
                }
                TextButton(onClick = { addLora = !addLora }) { Text(if (addLora) "Close" else "+ Add a LoRA", color = CTeal) }
                if (addLora) Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White).padding(6.dp)) {
                    allLoras.filter { n -> loras.none { it.first == n } }.forEach { n ->
                        Text(n, color = CInk, fontSize = 14.sp, modifier = Modifier.fillMaxWidth().clickable {
                            loras.add(n to EaselCards.lora(context, n).weight); addLora = false
                        }.padding(vertical = 8.dp, horizontal = 6.dp))
                    }
                }
                Text("Settings: ${plan.steps} steps, CFG ${"%.1f".format(plan.cfg)}, ${plan.scheduler}" + if (plan.faceFix) ", face fix" else "", color = CSoft, fontSize = 12.sp)
                if (embeddings.isNotEmpty()) Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(checked = useEmb, onCheckedChange = { useEmb = it })
                    Text("Clean-up words in the negative prompt (${embeddings.joinToString(", ")})", fontSize = 13.sp, color = CInk)
                }
                // wording
                if (helperReady) {
                    if (helperText == null) OutlinedButton(onClick = {
                        helperBusy = true
                        scope.launch {
                            val p = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { io.github.xororz.localdream.data.EaselDirector.plan(context, prompt, false) }
                            helperText = p.steps.firstOrNull { it.tool == io.github.xororz.localdream.data.EaselDirector.Tool.CREATE }?.text
                            helperBusy = false
                        }
                    }, enabled = !helperBusy) { Text(if (helperBusy) "Helper is writing… (20–60 s)" else "Let the helper improve my wording", color = CTeal) }
                    helperText?.let { h ->
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White).padding(10.dp)) {
                            Text("Helper's wording (starts with your words):", fontSize = 12.sp, color = CSoft)
                            Text(h, fontSize = 13.sp, color = CInk)
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                androidx.compose.material3.Checkbox(checked = useHelper, onCheckedChange = { useHelper = it })
                                Text("Use this wording", fontSize = 13.sp, color = CInk)
                            }
                        }
                    }
                } else Text("Your prompt is used exactly as you wrote it.", color = CSoft, fontSize = 12.sp)
                if (plan.triggers.isNotEmpty()) {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color.White).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("The LoRAs work best with these words:", fontSize = 13.sp, color = CInk)
                        Text(plan.triggers.joinToString(", "), fontSize = 13.sp, color = CTeal, fontWeight = FontWeight.SemiBold)
                        OutlinedButton(onClick = { onAddWords(plan.triggers.joinToString(", ")) }) { Text("Add them to my prompt", color = CTeal) }
                    }
                }
                if (modelId != plan.modelId || loras.toList() != plan.loras) Text("Easel will remember this change for prompts like this one.", fontSize = 12.sp, color = CTeal)
                TextButton(onClick = onTurnOff) { Text("Turn Auto off", color = CSoft) }
            }
        },
        confirmButton = {
            Button(onClick = {
                onPaint(plan.copy(modelId = modelId, modelName = modelName, loras = loras.toList()), useEmb, if (useHelper) helperText else null)
            }, colors = ButtonDefaults.buttonColors(containerColor = CTeal)) { Text("Paint") }
        },
        dismissButton = { TextButton(onClick = onPaintMyWay) { Text(if (mine.isBlank()) "Paint my way" else "Paint my way ($mine)", color = CTeal) } },
    )
}
