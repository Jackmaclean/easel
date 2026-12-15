package io.github.xororz.localdream.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * 2.9: Move or resize. Tap the thing to select it (outline by the phone's outline tool), then drag it with one finger
 * and pinch to make it bigger or smaller. Place: Easel erases it where it was, puts it at the new place and blends the edge.
 */
@Composable
fun EaselMoveScreen(
    img: Bitmap,
    select: suspend (x: Float, y: Float) -> Bitmap?,
    onPlace: (mask: Bitmap, dx: Float, dy: Float, scale: Float) -> Unit,
    onCancel: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var mask by remember { mutableStateOf<Bitmap?>(null) }
    var cut by remember { mutableStateOf<Pair<Bitmap, android.graphics.Rect>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("Tap the person or thing you want to move.") }
    var boxW by remember { mutableFloatStateOf(1f) }
    var off by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    var scale by remember { mutableFloatStateOf(1f) }
    val density = LocalDensity.current
    val ds = boxW / img.width   // screen pixels per picture pixel

    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color(0xFF101418)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Move or resize", color = Color.White, fontSize = 20.sp)
            Text(msg, color = Color(0xFFCBD5E1), fontSize = 13.sp)
            Box(
                Modifier.fillMaxWidth().aspectRatio(img.width / img.height.toFloat()).onSizeChanged { boxW = it.width.toFloat() }
                    .pointerInput(cut == null) {
                        if (cut == null) detectTapGestures { p ->
                            if (busy) return@detectTapGestures
                            busy = true; msg = "Selecting…"
                            scope.launch {
                                val m = select(p.x / ds, p.y / ds)
                                busy = false
                                val b = m?.let { io.github.xororz.localdream.service.EaselTools.maskBounds(it) }
                                if (m == null || b == null) { msg = "Nothing found there. Tap again, right on it."; return@launch }
                                // the cut-out: picture pixels inside the outline, clear elsewhere
                                val c = Bitmap.createBitmap(b.width(), b.height(), Bitmap.Config.ARGB_8888)
                                val ip = IntArray(b.width() * b.height()); img.getPixels(ip, 0, b.width(), b.left, b.top, b.width(), b.height())
                                val mp = IntArray(b.width() * b.height()); m.getPixels(mp, 0, b.width(), b.left, b.top, b.width(), b.height())
                                for (i in ip.indices) ip[i] = ((mp[i] shr 16 and 255) shl 24) or (ip[i] and 0x00FFFFFF)
                                c.setPixels(ip, 0, b.width(), 0, 0, b.width(), b.height())
                                mask = m; cut = c to b; off = androidx.compose.ui.geometry.Offset.Zero; scale = 1f
                                msg = "Drag it with one finger. Pinch to resize. Then tap Place."
                            }
                        } else detectTransformGestures { _, pan, zoom, _ ->
                            off += pan; scale = (scale * zoom).coerceIn(0.2f, 4f)
                        }
                    },
            ) {
                Image(img.asImageBitmap(), null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize(), alpha = if (cut != null) 0.75f else 1f)
                cut?.let { (c, b) ->
                    val wPx = b.width() * ds * scale; val hPx = b.height() * ds * scale
                    val cx = b.exactCenterX() * ds + off.x; val cy = b.exactCenterY() * ds + off.y
                    with(density) {
                        Image(c.asImageBitmap(), "selected", contentScale = ContentScale.FillBounds,
                            modifier = Modifier.offset { IntOffset((cx - wPx / 2).roundToInt(), (cy - hPx / 2).roundToInt()) }.size(wPx.toDp(), hPx.toDp()))
                    }
                }
                if (busy) CircularProgressIndicator(Modifier.align(Alignment.Center))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onCancel) { Text("Cancel", color = Color.White) }
                if (cut != null) TextButton(onClick = { cut = null; mask = null; msg = "Tap the person or thing you want to move." }) { Text("Pick again", color = Color.White) }
                if (cut != null) TextButton(onClick = { off = androidx.compose.ui.geometry.Offset.Zero; scale = 1f }) { Text("Reset", color = Color.White) }
                Box(Modifier.weight(1f))
                Button(onClick = { mask?.let { onPlace(it, off.x / ds, off.y / ds, scale) } }, enabled = cut != null && !busy) { Text("Place") }
            }
            Text("Size ${(scale * 100).roundToInt()}%", color = Color(0xFF94A3B8), fontSize = 12.sp)
        }
    }
}
