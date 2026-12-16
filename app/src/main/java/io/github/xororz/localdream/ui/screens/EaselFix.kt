package io.github.xororz.localdream.ui.screens

import android.graphics.Bitmap
import android.graphics.Canvas as ACanvas
import android.graphics.Color as AColor
import android.graphics.Paint as APaint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** One brush stroke in image pixels. */
private class FixStroke(val radius: Float) { val points = mutableStateListOf<Offset>() }

private val FTeal = Color(0xFF1D3FBF)

/**
 * Fix a spot: rub over the bad area, say what should be there, repaint.
 * [busy]/[progress]/[preview] come from the studio while the engine runs.
 */
@Composable
fun EaselFixDialog(
    image: Bitmap,
    busy: Boolean,
    progress: Float,
    preview: Bitmap?,
    canUndo: Boolean,
    canRetry: Boolean,
    message: String?,
    onRepaint: (mask: Bitmap, text: String, strength: Float) -> Unit,
    onUndo: () -> Unit,
    onRetry: () -> Unit,
    onStop: () -> Unit,
    onClose: () -> Unit,
    keepMode: Boolean = false,
    initialMask: Bitmap? = null,
    defaultStrength: Float = 0.75f,
    onTapSelect: (suspend (List<Triple<Float, Float, Int>>) -> Bitmap?)? = null,
    onRemove: ((mask: Bitmap) -> Unit)? = null,
    initialText: String = "",
    canRedo: Boolean = false,
    onRedo: () -> Unit = {},
    original: Bitmap? = null,
) {
    // 2.25: hold the button to see the picture as it was before the edits
    var showOriginal by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = { if (!busy) onClose() }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val strokes = remember(image) { mutableStateListOf<FixStroke>() }
        var existing by remember(image) { mutableStateOf(initialMask) }
        // tap to select (MobileSAM)
        var tapMode by remember { mutableStateOf(onTapSelect != null) }
        var subtract by remember { mutableStateOf(false) }
        val taps = remember(image) { mutableStateListOf<Triple<Float, Float, Int>>() }
        var samMask by remember(image) { mutableStateOf<Bitmap?>(null) }
        var selecting by remember { mutableStateOf(false) }
        var selectMsg by remember { mutableStateOf<String?>(null) }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        fun runSelect() {
            val f = onTapSelect ?: return
            selecting = true; selectMsg = null
            scope.launch {
                val m = runCatching { f(taps.toList()) }.onFailure { selectMsg = "Select failed: ${it.message}" }.getOrNull()
                samMask = m
                selecting = false
            }
        }
        val samOverlay = remember(samMask) {
            samMask?.let { m ->
                val w = m.width; val h = m.height
                val px = IntArray(w * h); m.getPixels(px, 0, w, 0, 0, w, h)
                val col = if (keepMode) AColor.argb(255, 40, 200, 90) else AColor.argb(255, 230, 40, 40)
                for (i in px.indices) px[i] = if ((px[i] shr 16 and 0xFF) > 128) col else AColor.TRANSPARENT
                Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
            }
        }
        val existingOverlay = remember(existing) {
            existing?.let { m ->
                // green, see-through picture of the kept area
                val w = m.width; val h = m.height
                val px = IntArray(w * h); m.getPixels(px, 0, w, 0, 0, w, h)
                val col = if (keepMode) AColor.argb(255, 40, 200, 90) else AColor.argb(255, 230, 40, 40)
                for (i in px.indices) px[i] = if ((px[i] shr 16 and 0xFF) > 128) col else AColor.TRANSPARENT
                Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
            }
        }
        val ink = if (keepMode) Color(0xFF28C85A) else Color.Red
        var brush by remember { mutableIntStateOf(1) } // 0 small, 1 medium, 2 large
        var text by remember { mutableStateOf(initialText) }
        var strength by remember { mutableFloatStateOf(defaultStrength) }
        val bmpImage = remember(if (showOriginal && original != null) original else image) { (if (showOriginal && original != null) original else image).asImageBitmap() }
        val minSide = minOf(image.width, image.height)
        // 1.71: zoom. Two fingers pinch and move the picture; one finger paints or taps. The brush gets finer as you zoom in.
        var zoom by remember(image) { mutableFloatStateOf(1f) }
        var pan by remember(image) { mutableStateOf(Offset.Zero) }
        val radius = minSide * listOf(0.018f, 0.035f, 0.07f)[brush] / zoom
        var viewW by remember { mutableFloatStateOf(0f) }; var viewH by remember { mutableFloatStateOf(0f) }
        fun zoomAt(target: Float) {
            val z = target.coerceIn(1f, 6f); val cx = viewW / 2; val cy = viewH / 2
            val p = Offset(cx - (cx - pan.x) * z / zoom, cy - (cy - pan.y) * z / zoom)
            zoom = z; pan = Offset(p.x.coerceIn(viewW * (1 - z), 0f), p.y.coerceIn(viewH * (1 - z), 0f))
        }

        fun buildMask(): Bitmap {
            val m = Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888)
            val c = ACanvas(m); c.drawColor(AColor.BLACK)
            existing?.let { c.drawBitmap(Bitmap.createScaledBitmap(it, image.width, image.height, true), 0f, 0f, null) }
            samMask?.let { c.drawBitmap(Bitmap.createScaledBitmap(it, image.width, image.height, true), 0f, 0f, APaint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.LIGHTEN) }) }
            val p = APaint(APaint.ANTI_ALIAS_FLAG).apply {
                color = AColor.WHITE; style = APaint.Style.STROKE; strokeCap = APaint.Cap.ROUND; strokeJoin = APaint.Join.ROUND
            }
            val dot = APaint(APaint.ANTI_ALIAS_FLAG).apply { color = AColor.WHITE }
            for (s in strokes) {
                val pts = s.points.toList()
                if (pts.isEmpty()) continue
                if (pts.size == 1) { c.drawCircle(pts[0].x, pts[0].y, s.radius, dot); continue }
                p.strokeWidth = s.radius * 2
                val path = android.graphics.Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) } }
                c.drawPath(path, p)
            }
            return m
        }

        Column(
            Modifier.fillMaxSize().background(Color(0xFFEEF2FB)).statusBarsPadding().navigationBarsPadding().imePadding(),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
                IconButton(onClick = onClose, enabled = !busy) { Icon(Icons.Default.Close, "Close", tint = Color(0xFF121826)) }
                Text(if (keepMode) "Keep these parts" else "Fix a spot", color = Color(0xFF121826), fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = { if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex) }, enabled = strokes.isNotEmpty() && !busy) {
                    Icon(Icons.AutoMirrored.Filled.Undo, null, tint = Color(0xFF121826)); Spacer(Modifier.width(4.dp)); Text("Stroke", color = Color(0xFF121826))
                }
                TextButton(onClick = { strokes.clear(); existing = null; taps.clear(); samMask = null }, enabled = (strokes.isNotEmpty() || existing != null || samMask != null) && !busy) { Text("Clear", color = Color(0xFF121826)) }
            }

            Column(Modifier.weight(1f).verticalScroll(rememberScrollState(), enabled = true)) {
                // ---- picture + brush
                BoxWithConstraints(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                ) {
                    val boxW = constraints.maxWidth.toFloat()
                    val k = image.width / boxW // image px per screen px
                    val boxH = boxW * image.height / image.width
                    viewW = boxW; viewH = boxH
                    fun clampPan(p: Offset, z: Float) = Offset(p.x.coerceIn(boxW * (1 - z), 0f), p.y.coerceIn(boxH * (1 - z), 0f))
                    Box(Modifier.fillMaxWidth().aspectRatio(image.width / image.height.toFloat()).clip(RoundedCornerShape(12.dp))
                        .pointerInput(busy, brush, tapMode, subtract) {
                            if (busy) return@pointerInput
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                fun toImg(o: Offset) = Offset((o.x - pan.x) / zoom, (o.y - pan.y) / zoom) * k
                                var multi = false; var moved = false
                                var stroke: FixStroke? = null
                                if (!tapMode) { stroke = FixStroke(minSide * listOf(0.018f, 0.035f, 0.07f)[brush] / zoom).apply { points.add(toImg(down.position)) }; strokes.add(stroke); down.consume() }
                                while (true) {
                                    val ev = awaitPointerEvent()
                                    val pressed = ev.changes.filter { it.pressed }
                                    if (pressed.size >= 2) {
                                        if (!multi) { multi = true; stroke?.let { strokes.remove(it) }; stroke = null }
                                        val z0 = zoom
                                        val z = (z0 * ev.calculateZoom()).coerceIn(1f, 6f)
                                        val c = ev.calculateCentroid(useCurrent = false)
                                        // keep the point under the fingers in place, then follow the fingers
                                        val p = Offset(c.x - (c.x - pan.x) * z / z0, c.y - (c.y - pan.y) * z / z0) + ev.calculatePan()
                                        zoom = z; pan = clampPan(p, z)
                                        ev.changes.forEach { it.consume() }
                                    } else if (pressed.size == 1 && !multi) {
                                        val ch = pressed[0]
                                        if ((ch.position - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                                        if (!tapMode) { stroke?.points?.add(toImg(ch.position)); ch.consume() }
                                    }
                                    if (pressed.isEmpty()) break
                                }
                                if (tapMode && !multi && !moved) { val q = toImg(down.position); taps.add(Triple(q.x, q.y, if (subtract) 0 else 1)); runSelect() }
                            }
                        }) {
                      Box(Modifier.fillMaxSize().graphicsLayer(scaleX = zoom, scaleY = zoom, translationX = pan.x, translationY = pan.y, transformOrigin = TransformOrigin(0f, 0f))) {
                        Image(bmpImage, "Picture to fix", contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
                        existingOverlay?.let { Image(it, null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize().graphicsLayer(alpha = 0.5f)) }
                        samOverlay?.let { Image(it, null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize().graphicsLayer(alpha = 0.5f)) }
                        Canvas(
                            Modifier.fillMaxSize().graphicsLayer(alpha = 0.5f),
                        ) {
                            val inv = 1f / k
                            for (t in taps) {
                                drawCircle(Color.White, 9.dp.toPx() / zoom, Offset(t.first * inv, t.second * inv))
                                drawCircle(if (t.third == 1) Color(0xFF2E7D32) else Color(0xFFC62828), 6.dp.toPx() / zoom, Offset(t.first * inv, t.second * inv))
                            }
                            for (s in strokes) {
                                val pts = s.points
                                if (pts.isEmpty()) continue
                                if (pts.size == 1) { drawCircle(ink, s.radius * inv, pts[0] * inv); continue }
                                val path = Path().apply { moveTo(pts[0].x * inv, pts[0].y * inv); for (i in 1 until pts.size) lineTo(pts[i].x * inv, pts[i].y * inv) }
                                drawPath(path, ink, style = Stroke(width = s.radius * 2 * inv, cap = StrokeCap.Round, join = StrokeJoin.Round))
                            }
                        }
                      }
                        if (busy) {
                            Column(
                                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xCC1F1B16)).padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    preview?.let { Image(it.asImageBitmap(), null, modifier = Modifier.size(56.dp).clip(RoundedCornerShape(8.dp))) }
                                    Text(if (progress > 0f) "Repainting ${(progress * 100).roundToInt()}%" else "Starting…", color = Color.White, modifier = Modifier.weight(1f))
                                    TextButton(onClick = onStop) { Text("Stop", color = Color.White) }
                                }
                                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = Color(0xFF8FCDE3))
                            }
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Zoom ${(zoom * 100).roundToInt()}%", color = Color(0xFF121826), fontSize = 14.sp)
                        OutlinedButton(onClick = { zoomAt(zoom / 1.5f) }, enabled = zoom > 1f) { Text("−", color = Color(0xFF121826)) }
                        OutlinedButton(onClick = { zoomAt(zoom * 1.5f) }, enabled = zoom < 6f) { Text("+", color = Color(0xFF121826)) }
                        TextButton(onClick = { zoom = 1f; pan = Offset.Zero }, enabled = zoom > 1f) { Text("Fit", color = Color(0xFF1D3FBF)) }
                    }
                    Text("Pinch with two fingers to zoom in. Move with two fingers. One finger paints or taps.", color = Color(0xFF4B5565), fontSize = 12.sp)
                    Text(
                        message ?: if (keepMode) "Paint the parts that must stay exactly as they are: a person, the background, a sign. Everything else gets repainted."
                        else "Rub over the bad part: a hand, eyes, an extra finger, a strange object. Cover it fully, with a little margin.",
                        color = Color(0xFF4B5565), fontSize = 13.sp,
                    )
                    if (onTapSelect != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = tapMode, onClick = { tapMode = true }, label = { Text("Tap to select") })
                        FilterChip(selected = !tapMode, onClick = { tapMode = false }, label = { Text("Brush") })
                        if (tapMode) FilterChip(selected = subtract, onClick = { subtract = !subtract }, label = { Text(if (subtract) "Taking away" else "Adding") })
                    }
                    if (tapMode && onTapSelect != null) Text(
                        selectMsg ?: if (selecting) "Selecting…" else if (taps.isEmpty()) "Tap a person or object. Tap more spots to add to it, or switch to Taking away to remove parts." else "Selected. Tap more to adjust, or use Brush to touch up.",
                        color = Color(0xFF1D3FBF), fontSize = 13.sp,
                    )
                    if (!tapMode || onTapSelect == null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Brush", color = Color(0xFF121826), fontSize = 14.sp)
                        listOf("Small", "Medium", "Large").forEachIndexed { i, l ->
                            FilterChip(selected = brush == i, onClick = { brush = i }, label = { Text(l) })
                        }
                    }
                    if (!keepMode) OutlinedTextField(
                        value = text, onValueChange = { text = it }, minLines = 2, maxLines = 5,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("What should be here? (blank = your prompt)") },
                        placeholder = { Text("hand holding a cup, five fingers") },
                        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
                            focusedTextColor = Color(0xFF121826), unfocusedTextColor = Color(0xFF121826),
                            focusedLabelColor = Color(0xFF1D3FBF), unfocusedLabelColor = Color(0xFF4B5565),
                            unfocusedBorderColor = Color(0xFF94A3B8), focusedBorderColor = Color(0xFF1D3FBF),
                            unfocusedPlaceholderColor = Color(0xFF64748B), focusedPlaceholderColor = Color(0xFF64748B),
                        ),
                    )
                    if (!keepMode) Column {
                        Row {
                            Text("How much to change", color = Color(0xFF121826), fontSize = 14.sp, modifier = Modifier.weight(1f))
                            Text(
                                when { strength < 0.6f -> "A little"; strength < 0.85f -> "Medium"; else -> "Redraw" },
                                color = Color(0xFF1D3FBF), fontSize = 14.sp,
                            )
                        }
                        Slider(value = strength, onValueChange = { strength = it }, valueRange = 0.4f..1f)
                    }
                }
            }

            // ---- actions
            val hasMarks = strokes.isNotEmpty() || samMask != null || existing != null
            if (!keepMode) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth().background(Color(0xFFFFFFFF)).padding(horizontal = 8.dp)) {
                val on = Color(0xFF1D3FBF); val off = Color(0x664A3F35)
                TextButton(onClick = onUndo, enabled = canUndo && !busy) { Text("↶ Undo", color = if (canUndo && !busy) on else off, fontWeight = FontWeight.SemiBold) }
                TextButton(onClick = onRedo, enabled = canRedo && !busy) { Text("↷ Redo", color = if (canRedo && !busy) on else off, fontWeight = FontWeight.SemiBold) }
                if (original != null && canUndo) Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.height(48.dp).padding(horizontal = 8.dp).pointerInput(Unit) {
                        detectTapGestures(onPress = { showOriginal = true; try { tryAwaitRelease() } finally { showOriginal = false } })
                    },
                ) { Text(if (showOriginal) "Original" else "Hold: original", color = on, fontWeight = FontWeight.SemiBold) }
                TextButton(onClick = onRetry, enabled = canRetry && !busy) { Text("Try again", color = if (canRetry && !busy) on else off, fontWeight = FontWeight.SemiBold) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth().background(Color(0xFFFFFFFF)).padding(12.dp)) {
                if (!keepMode && onRemove != null) OutlinedButton(
                    onClick = { onRemove(buildMask()); strokes.clear(); taps.clear(); samMask = null; existing = null },
                    enabled = hasMarks && !busy,
                    modifier = Modifier.height(48.dp),
                ) { Text("Remove", color = if (hasMarks && !busy) Color(0xFF121826) else Color(0x664A3F35)) }
                Button(
                    onClick = { onRepaint(buildMask(), text.trim(), strength); strokes.clear(); taps.clear(); samMask = null; if (!keepMode) existing = null },
                    enabled = (hasMarks || keepMode) && !busy,
                    colors = ButtonDefaults.buttonColors(containerColor = FTeal),
                    modifier = Modifier.weight(1f).height(48.dp),
                ) { Text(if (keepMode) "Use" else "Repaint", fontWeight = FontWeight.Bold) }
            }
        }
    }
}
