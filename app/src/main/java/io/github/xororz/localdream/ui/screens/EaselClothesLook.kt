package io.github.xororz.localdream.ui.screens

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.xororz.localdream.data.EaselCloth
import io.github.xororz.localdream.data.EaselRecolor
import io.github.xororz.localdream.service.EaselEdit
import io.github.xororz.localdream.service.EaselTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val CInk = Color(0xFF1F2430)
private val CSoft = Color(0xFF5B6475)
private val CBack = Color(0xFFF4F6FB)
private val CBlue = Color(0xFF2F6FDE)
private val CRed = Color(0xFFB3261E)

/** A smaller copy of the read clothes, so the preview follows the sliders. */
private fun shrink(c: EaselTools.Clothes, side: Int): Pair<EaselTools.Clothes, Float> {
    val f = maxOf(1f, maxOf(c.w, c.h) / side.toFloat()); if (f <= 1.01f) return c to 1f
    val w = (c.w / f).toInt(); val h = (c.h / f).toInt()
    val b = Bitmap.createScaledBitmap(Bitmap.createBitmap(c.px, c.w, c.h, Bitmap.Config.ARGB_8888), w, h, true); val px = IntArray(w * h); b.getPixels(px, 0, w, 0, 0, w, h)
    val lb = ByteArray(w * h) { c.labels[minOf(c.h - 1, (it / w * f).toInt()) * c.w + minOf(c.w - 1, (it % w * f).toInt())] }
    val n = IntArray(18); for (l in lb) if (l in 0..17) n[l.toInt()]++
    return EaselTools.Clothes(w, h, px, lb, n, c.kp?.map { floatArrayOf(it[0] / f, it[1] / f, it[2]) }?.toTypedArray()) to f
}

/**
 * 2.39: Clothes look: a colour, a pattern, a material or an own picture on the clothes a person already wears, with a live preview.
 * The garment itself always stays.
 */
@Composable
fun EaselClothesLook(img: Bitmap, backend: String, start: EaselCloth.Ask, onClose: () -> Unit, onDone: (Bitmap, String) -> Unit) {
    val c = LocalContext.current; val scope = rememberCoroutineScope()
    var clothes by remember { mutableStateOf<EaselTools.Clothes?>(null) }; var small by remember { mutableStateOf<EaselTools.Clothes?>(null) }
    var fail by remember { mutableStateOf<String?>(null) }; var busy by remember { mutableStateOf(false) }
    var who by remember { mutableStateOf(start.who) }
    var piece by remember { mutableStateOf<Pair<String, Set<Int>>?>(null) }
    var base by remember { mutableStateOf(start.look.base) }; var second by remember { mutableStateOf(start.look.second) }
    var pattern by remember { mutableStateOf(start.look.pattern) }; var material by remember { mutableStateOf(start.look.material) }; var scale by remember { mutableFloatStateOf(1f) }
    var raw by remember { mutableStateOf<Bitmap?>(null) }; var cut by remember { mutableStateOf(false) }
    var lx by remember { mutableFloatStateOf(0f) }; var ly by remember { mutableFloatStateOf(0f) }; var ls by remember { mutableFloatStateOf(.5f) }; var lt by remember { mutableFloatStateOf(0f) }
    var view by remember { mutableStateOf(img) }

    LaunchedEffect(who) {
        clothes = null; small = null; fail = null
        val r = withContext(Dispatchers.IO) { runCatching { EaselTools.readClothes(c, backend, img, who) } }
        r.onSuccess { k ->
            val s = withContext(Dispatchers.Default) { shrink(k, 900).first }
            val have = EaselRecolor.PIECES.mapNotNull { (n, sets) -> k.pick(sets)?.let { n to it } }
            if (have.isEmpty()) fail = "Easel found no clothes in this picture." else { clothes = k; small = s; piece = k.pick(start.labels)?.let { (start.word.replaceFirstChar { x -> x.uppercase() }) to it } ?: have.maxByOrNull { k.share(it.second) } }
        }.onFailure { fail = "Could not look at the clothes: ${it.message}. A picture model must be loaded." }
    }
    val logoPx = remember(raw, cut) { raw?.let { b -> val p = IntArray(b.width * b.height); b.getPixels(p, 0, b.width, 0, 0, b.width, b.height); Triple(if (cut) EaselCloth.cutBack(p, b.width, b.height) else p, b.width, b.height) } }
    fun look() = EaselCloth.Look(base, second, null, pattern, material, scale, logoPx?.let { EaselCloth.Logo(it.first, it.second, it.third, ls, lx, ly, lt) })
    fun empty() = base == null && pattern == null && material == null && logoPx == null
    // a plain colour keeps the print: that is the colour change of 2.38
    fun render(k: EaselTools.Clothes, cls: Set<Int>): Bitmap? {
        var src = k.px; val l = look()
        if (base != null && pattern == null && material == null) {
            src = EaselRecolor.recolor(k.px, k.w, k.h, k.labels, cls, base!!)?.px ?: return null
            if (l.logo != null) src = EaselCloth.apply(src, k.w, k.h, k.labels, cls, EaselCloth.Look(logo = l.logo), k.kp) ?: return null
        } else src = EaselCloth.apply(k.px, k.w, k.h, k.labels, cls, l, k.kp) ?: return null
        return Bitmap.createBitmap(src, k.w, k.h, Bitmap.Config.ARGB_8888)
    }
    LaunchedEffect(small, piece, base, second, pattern, material, scale, logoPx, lx, ly, ls, lt) {
        val k = small ?: return@LaunchedEffect; val p = piece ?: return@LaunchedEffect
        if (empty()) { view = img; return@LaunchedEffect }
        delay(60)
        withContext(Dispatchers.Default) { runCatching { render(k, p.second) }.getOrNull() }?.let { view = it }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val b = withContext(Dispatchers.IO) { runCatching {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; c.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, o) }
                val s = BitmapFactory.Options().apply { inSampleSize = maxOf(1, Integer.highestOneBit(maxOf(1, maxOf(o.outWidth, o.outHeight) / 1000))) }
                c.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, s) }!!.let { if (it.config == Bitmap.Config.ARGB_8888) it else it.copy(Bitmap.Config.ARGB_8888, false) } }.getOrNull() }
            if (b == null) fail = "Easel cannot open that picture." else {
                fail = null; val p = IntArray(b.width * b.height); b.getPixels(p, 0, b.width, 0, 0, b.width, b.height); cut = EaselCloth.plainBack(p, b.width, b.height); raw = b }
        }
    }

    LaunchedEffect(Unit) { if (start.picture) runCatching { pick.launch("image/*") } }   // "put my logo on the shirt"

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Column(Modifier.fillMaxSize().background(CBack).systemBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Clothes look", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = CInk, modifier = Modifier.weight(1f))
                TextButton(onClick = { base = null; second = null; pattern = null; material = null; scale = 1f; raw = null; lx = 0f; ly = 0f; ls = .5f; lt = 0f }) { Text("Reset", color = CSoft) }
                TextButton(onClick = onClose) { Text("Cancel", color = CSoft) }
            }
            // drag on the picture moves the logo
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                val k = small; val p = piece
                val an = remember(k, p) { if (k == null || p == null) null else EaselRecolor.read(k.px, k.w, k.h, k.labels, p.second)?.let { EaselCloth.anchor(it, k.kp, 4 in p.second || 7 in p.second) } }
                val fit = if (k == null) 1f else minOf(constraints.maxWidth / k.w.toFloat(), constraints.maxHeight / k.h.toFloat())
                Image(view.asImageBitmap(), "Preview", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().pointerInput(an, fit, raw != null) {
                    if (an != null && raw != null) detectDragGestures { ch, d -> ch.consume(); lx = (lx + d.x / fit / an.width).coerceIn(-1.5f, 1.5f); ly = (ly + d.y / fit / an.width).coerceIn(-1.5f, 2.5f) } })
                if (k == null && fail == null) CircularProgressIndicator(color = CBlue)
            }
            fail?.let { Text(it, color = CRed, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
            Column(Modifier.fillMaxWidth().heightIn(max = 330.dp).verticalScroll(rememberScrollState()).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                clothes?.let { k ->
                    Line("Clothes") { EaselRecolor.PIECES.forEach { (n, sets) -> k.pick(sets)?.let { s -> Pick(n, piece?.second == s) { piece = n to s } } } }
                    Line("Person") { listOf("" to "Biggest", "left" to "Left", "middle" to "Middle", "right" to "Right").forEach { (v, n) -> Pick(n, who == v) { who = v } } }
                    Line("Color") { Swatch(null, base == null) { base = null }; EaselEdit.COLORS.values.distinct().forEach { v -> Swatch(v, base == v) { base = v } } }
                    Line("Pattern") { Pick("None", pattern == null) { pattern = null }; EaselCloth.PATTERNS.forEach { v -> Pick(v.replaceFirstChar { it.uppercase() }, pattern == v) { pattern = v } } }
                    if (pattern != null) {
                        Line("Pattern color") { Swatch(null, second == null) { second = null }; EaselEdit.COLORS.values.distinct().forEach { v -> Swatch(v, second == v) { second = v } } }
                        Slide("Pattern size", scale, .4f..3f) { scale = it }
                    }
                    Line("Material") { Pick("As it is", material == null) { material = null }; EaselCloth.MATERIALS.forEach { v -> Pick(v.replaceFirstChar { it.uppercase() }, material == v) { material = v } } }
                    Line("Your picture") { OutlinedButton(onClick = { pick.launch("image/*") }) { Text(if (raw == null) "Pick a logo or picture" else "Pick another", color = CBlue) }; if (raw != null) TextButton(onClick = { raw = null }) { Text("Take off", color = CRed) } }
                    if (raw != null) {
                        Text("Drag it on the picture to move it.", fontSize = 12.sp, color = CSoft)
                        Slide("Size", ls, .08f..1.6f) { ls = it }; Slide("Turn", lt, -180f..180f) { lt = it }
                        Row(verticalAlignment = Alignment.CenterVertically) { Text("Remove its plain background", color = CInk, fontSize = 14.sp, modifier = Modifier.weight(1f)); Switch(cut, { cut = it }) }
                    }
                }
            }
            Button(enabled = !busy && clothes != null && piece != null && !empty(), colors = ButtonDefaults.buttonColors(containerColor = CBlue), modifier = Modifier.fillMaxWidth().padding(14.dp).height(50.dp), onClick = {
                val k = clothes!!; val p = piece!!; busy = true
                scope.launch {
                    val o = withContext(Dispatchers.Default) { runCatching { render(k, p.second) }.getOrNull() }; busy = false
                    if (o == null) fail = "There is too little of this in the picture." else {
                        val what = listOfNotNull(material, pattern, if (base != null && pattern == null && material == null) "new color" else null, if (raw != null) "your picture" else null).joinToString(", ")
                        EaselTools.EditLog.add("clothes look: ${p.first} -> $what, ${k.share(p.second)}% of the person; same garment, nothing was painted"); onDone(o, "${p.first}: $what.") }
                }
            }) { Text(if (busy) "Working…" else "Use this look", fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable private fun Line(name: String, content: @Composable RowScope.() -> Unit) = Column {
    Text(name, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = CSoft)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically, content = content)
}
@Composable private fun Pick(name: String, on: Boolean, tap: () -> Unit) = FilterChip(selected = on, onClick = tap, label = { Text(name) })
@Composable private fun Swatch(rgb: Int?, on: Boolean, tap: () -> Unit) = Box(Modifier.padding(vertical = 5.dp).size(38.dp).clip(CircleShape).background(if (rgb == null) Color.White else Color(0xFF000000 or rgb.toLong()))
    .border(if (on) 3.dp else 1.dp, if (on) CBlue else Color(0xFFB8C0CE), CircleShape).clickable(onClick = tap), contentAlignment = Alignment.Center) { if (rgb == null) Text("Auto", fontSize = 10.sp, color = CInk) }
@Composable private fun Slide(name: String, v: Float, r: ClosedFloatingPointRange<Float>, set: (Float) -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) { Text(name, fontSize = 13.sp, color = CInk, modifier = Modifier.width(88.dp)); Slider(v, set, valueRange = r, modifier = Modifier.weight(1f)) }
