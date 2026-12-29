package io.github.xororz.localdream.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.xororz.localdream.data.EaselManage
import io.github.xororz.localdream.data.EaselStorage
import io.github.xororz.localdream.data.ModelStorage
import io.github.xororz.localdream.service.BackendService
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val MInk = Color(0xFF1F2430)
private val MSoft = Color(0xFF5B6475)
private val MCard = Color(0xFFFFFFFF)
private val MBack = Color(0xFFF4F6FB)
private val MBlue = Color(0xFF2F6FDE)
private val MRed = Color(0xFFB3261E)

/** One question before anything is deleted. */
private class Ask(val title: String, val text: String, val button: String, val run: suspend () -> Unit)
private class Editor(val title: String, val hint: String, val text: String, val save: (String) -> String?)

/** 2.36: Manage everything: logs, settings and files, to look at, change or clear. Light theme. */
@Composable
fun EaselManageDialog(onStorage: () -> Unit, onClose: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var tick by remember { mutableIntStateOf(0) }
    var ask by remember { mutableStateOf<Ask?>(null) }
    var editor by remember { mutableStateOf<Editor?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun say(t: String) = Toast.makeText(c, t, Toast.LENGTH_LONG).show()
    fun copy(t: String) { c.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Easel", t)); say("Copied") }

    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch { val r = withContext(Dispatchers.IO) { runCatching { c.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(EaselManage.exportSetup(c).toByteArray()) } } }
            say(if (r.isSuccess) "Your setup is saved" else "Could not save: ${r.exceptionOrNull()?.message}") }
    }
    val loader = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { val r = withContext(Dispatchers.IO) { runCatching { EaselManage.importSetup(c, c.contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() }) } }
            say(r.getOrElse { "Could not load: ${it.message}" }); tick++ }
    }

    ask?.let { a -> AlertDialog(onDismissRequest = { ask = null }, title = { Text(a.title) }, text = { Text(a.text) },
        confirmButton = { TextButton(onClick = { ask = null; busy = true; scope.launch { runCatching { a.run() }.onFailure { say("Failed: ${it.message}") }; busy = false; tick++ } }) { Text(a.button, color = MRed) } },
        dismissButton = { TextButton(onClick = { ask = null }) { Text("Cancel") } }) }
    editor?.let { e ->
        var t by remember(e) { mutableStateOf(e.text) }; var err by remember(e) { mutableStateOf<String?>(null) }
        AlertDialog(onDismissRequest = { editor = null }, title = { Text(e.title) },
            text = { Column { if (e.hint.isNotBlank()) Text(e.hint, fontSize = 12.sp, color = MSoft)
                OutlinedTextField(t, { t = it; err = null }, modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp), textStyle = LocalTextStyle.current.copy(fontSize = 13.sp))
                err?.let { Text(it, color = MRed, fontSize = 12.sp) } } },
            confirmButton = { TextButton(onClick = { err = e.save(t); if (err == null) { editor = null; tick++ } }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { editor = null }) { Text("Cancel") } })
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(MBack).systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Manage everything", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = MInk, modifier = Modifier.weight(1f))
                TextButton(onClick = onClose) { Text("Close", color = MBlue) }
            }
            val state by BackendService.backendState.collectAsState()
            if (state is BackendService.BackendState.Running) Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("The picture engine is running.", fontSize = 12.sp, color = MSoft, modifier = Modifier.weight(1f))
                TextButton(onClick = { c.startService(android.content.Intent(c, BackendService::class.java).setAction(BackendService.ACTION_STOP)); say("Stopping. Wait a few seconds.") }) { Text("Stop it", color = MRed) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Logs", "Settings", "Files", "Save / load").forEachIndexed { i, t -> FilterChip(selected = tab == i, onClick = { tab = i }, label = { Text(t) }) }
                FilterChip(selected = false, onClick = onStorage, label = { Text("Models and space") })
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            when (tab) {
                0 -> LogsTab(tick, { copy(it) }, { ask = it })
                1 -> SettingsTab(tick, { ask = it }, { editor = it })
                2 -> FilesTab(tick, { ask = it }, { editor = it }, { say(it) })
                else -> Column(Modifier.verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Panel { Text("Save my setup", fontWeight = FontWeight.SemiBold, color = MInk)
                        Text("One small file with your styles, model and LoRA cards, word lists and settings. Keep it in Drive or Downloads: it is not lost when Easel is removed. Not in it: models, LoRAs, pictures, stories and keys.", fontSize = 13.sp, color = MSoft)
                        Button(onClick = { saver.launch("easel_setup.json") }, colors = ButtonDefaults.buttonColors(containerColor = MBlue)) { Text("Save to a file") } }
                    Panel { Text("Load a setup", fontWeight = FontWeight.SemiBold, color = MInk)
                        Text("Styles are added to the ones you have. A style with the same name is replaced, and so are settings with the same name.", fontSize = 13.sp, color = MSoft)
                        Button(onClick = { loader.launch(arrayOf("application/json", "text/*", "application/octet-stream")) }, colors = ButtonDefaults.buttonColors(containerColor = MBlue)) { Text("Load from a file") } }
                }
            }
        }
    }
}

@Composable private fun Panel(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MCard).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)

@Composable private fun LogsTab(tick: Int, copy: (String) -> Unit, ask: (Ask) -> Unit) {
    val c = LocalContext.current
    val logs by produceState<List<EaselManage.LogItem>>(emptyList(), tick) { value = withContext(Dispatchers.IO) { EaselManage.logs(c) } }
    var open by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { ask(Ask("Clear all logs?", "Claude can then not read what went wrong before now. Logs use very little space.", "Clear all") { withContext(Dispatchers.IO) { EaselManage.clearAllLogs(c) } }) }) { Text("Clear all logs", color = MRed) }
            OutlinedButton(onClick = { copy(logs.filter { it.text.isNotBlank() }.joinToString("\n\n") { "== ${it.name} ==\n${it.text}" }.takeLast(90_000)) }) { Text("Copy all") } } }
        items(logs) { l -> Panel {
            Row(Modifier.fillMaxWidth().clickable(enabled = l.text.isNotBlank()) { open = if (open == l.name) null else l.name }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text(l.name, fontWeight = FontWeight.SemiBold, color = MInk); if (l.about.isNotBlank()) Text(l.about, fontSize = 12.sp, color = MSoft) }
                Text(if (l.text.isBlank()) "empty" else "${l.text.lines().size} lines ${if (open == l.name) "▴" else "▾"}", fontSize = 12.sp, color = MSoft)
            }
            if (open == l.name && l.text.isNotBlank()) {
                SelectionContainer { Text(l.text, fontSize = 11.sp, fontFamily = FontFamily.Monospace, color = MInk, modifier = Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) }
                Row { TextButton(onClick = { copy(l.text) }) { Text("Copy") }
                    TextButton(onClick = { ask(Ask("Clear \"${l.name}\"?", "", "Clear") { withContext(Dispatchers.IO) { l.clear() } }) }) { Text("Clear", color = MRed) } }
            }
        } }
    }
}

@Composable private fun SettingsTab(tick: Int, ask: (Ask) -> Unit, edit: (Editor) -> Unit) {
    val c = LocalContext.current
    var store by remember { mutableStateOf<EaselManage.Store?>(null) }
    val s = store
    if (s == null) {
        val list = remember(tick) { EaselManage.stores(c) }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text("Every setting Easel keeps. Most have a normal switch too, which is safer. Close and open Easel after a change. Easel Stories has its own settings inside Stories.", fontSize = 12.sp, color = MSoft) }
            items(list) { st -> Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(MCard).clickable { store = st }.padding(12.dp)) {
                Text(st.title, color = MInk, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f)); Text("${st.count} ›", color = MSoft) } }
        }
        return
    }
    androidx.activity.compose.BackHandler { store = null }
    var flips by remember { mutableIntStateOf(0) }
    val values = remember(tick, s, flips) { EaselManage.values(c, s.file) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item { Row(verticalAlignment = Alignment.CenterVertically) { TextButton(onClick = { store = null }) { Text("‹ All") }; Text(s.title, fontWeight = FontWeight.Bold, color = MInk, modifier = Modifier.weight(1f))
            if (!s.locked) TextButton(onClick = { ask(Ask("Reset \"${s.title}\"?", "All ${values.size} values in it are deleted. Easel uses its defaults.", "Reset") { EaselManage.clearStore(c, s.file) }) }) { Text("Reset", color = MRed) } } }
        if (s.locked) item { Text("Only to look at: a wrong value here hides all your models. Change it in Settings, Model storage.", fontSize = 12.sp, color = MSoft) }
        items(values) { (k, v) ->
            val hide = EaselManage.secret(s.file, k) && v?.toString()?.isNotEmpty() == true && v !is Boolean
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MCard).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable(enabled = !s.locked && v !is Boolean) {
                    edit(Editor(k, "Type: ${EaselManage.typeName(v)}." + if (hide) " The old value is hidden; type a new one." else "", if (hide) "" else EaselManage.show(v)) { t ->
                        val nv = EaselManage.parse(v, t); if (nv == null) "This does not fit. It must be: ${EaselManage.typeName(v)}." else { EaselManage.put(c, s.file, k, nv); null } })
                }.padding(vertical = 10.dp)) {
                    Text(k, fontSize = 13.sp, color = MInk)
                    if (v !is Boolean) Text(if (hide) "•••••• (hidden)" else EaselManage.show(v).ifEmpty { "(empty)" }.take(160), fontSize = 12.sp, color = MSoft, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (v is Boolean) Switch(v, { EaselManage.put(c, s.file, k, it); flips++ }, enabled = !s.locked)
                if (!s.locked) TextButton(onClick = { ask(Ask("Delete \"$k\"?", "Easel uses its default for it.", "Delete") { EaselManage.put(c, s.file, k, null) }) }) { Text("✕", color = MRed) }
            }
        }
    }
}

@Composable private fun FilesTab(tick: Int, ask: (Ask) -> Unit, edit: (Editor) -> Unit, say: (String) -> Unit) {
    val c = LocalContext.current
    var dir by remember { mutableStateOf<File?>(null) }
    val roots = remember(tick) { EaselManage.roots(c) }
    val list by produceState<List<Triple<String, File, Long>>?>(null, tick, dir) { value = null
        value = withContext(Dispatchers.IO) { (dir?.listFiles()?.map { it.name to it } ?: if (dir == null) roots else emptyList()).map { (n, f) -> Triple(n, f, EaselStorage.size(f)) }.sortedByDescending { it.third } } }
    val up = { dir = if (roots.any { it.second == dir }) null else dir?.parentFile }
    androidx.activity.compose.BackHandler(enabled = dir != null) { up() }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item { if (dir == null) Text("All files of Easel, biggest first. For models and LoRAs, \"Models and space\" is easier. Pictures you saved to the phone gallery are not here.", fontSize = 12.sp, color = MSoft)
            else Row(verticalAlignment = Alignment.CenterVertically) { TextButton(onClick = up) { Text("‹ Back") }; Text(dir!!.name, fontWeight = FontWeight.Bold, color = MInk) } }
        if (list == null) item { Text("Measuring…", color = MSoft) }
        if (list?.isEmpty() == true) item { Text("Empty", color = MSoft) }
        items(list.orEmpty()) { (n, f, b) ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MCard).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable {
                    if (f.isDirectory) dir = f
                    else if ("shared_prefs" in f.path) say("Use the Settings tab for this file")
                    else if (EaselManage.isText(f)) edit(Editor(n, "", runCatching { f.readText() }.getOrDefault("")) { t -> if (!EaselManage.checkText(f, t)) "This is not correct JSON, so Easel could not read it. Not saved." else runCatching { f.writeText(t) }.exceptionOrNull()?.message })
                    else say("This is not a text file")
                }.padding(vertical = 10.dp)) { Text(n + if (f.isDirectory) " ›" else "", color = MInk, fontSize = 14.sp)
                    Text(if (b >= 1_000_000) EaselStorage.mb(b) else "${(b + 999) / 1000} KB", fontSize = 12.sp, color = MSoft) }
                if (dir != null) TextButton(onClick = {
                    val why = EaselManage.blocked(c, f)
                    if (why != null) say(why) else ask(Ask("Delete \"$n\"?", "This cannot be undone. It frees ${EaselStorage.mb(b)}." + (when { "databases" in f.path -> " This is the list behind your Gallery."; "app_webview" in f.path -> " YOUR STORIES ARE IN HERE."; else -> "" }), "Delete") {
                        val ok = withContext(Dispatchers.IO) { f.deleteRecursively() }; say(if (ok) "Deleted" else "Some files could not be deleted") })
                }) { Text("✕", color = MRed) }
            }
        }
    }
}
