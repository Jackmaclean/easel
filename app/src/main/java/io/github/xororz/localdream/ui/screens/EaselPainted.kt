package io.github.xororz.localdream.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import io.github.xororz.localdream.R
import kotlin.math.roundToInt

// Painted UI pieces made by Easel itself (gold plate, walnut plate, wooden frame).

/** Draw a pill plate in 3 slices: left cap, stretched middle, right cap. Caps keep their shape at any width. */
private fun DrawScope.drawPill(img: ImageBitmap) {
    val h = size.height
    val scale = h / img.height
    val capSrc = (img.height * 0.55f).roundToInt().coerceAtMost(img.width / 2 - 1)
    val capDst = (capSrc * scale).roundToInt().coerceAtMost((size.width / 2).toInt())
    val w = size.width.roundToInt(); val hi = h.roundToInt()
    fun part(sx: Int, sw: Int, dx: Int, dw: Int) = drawImage(
        img, srcOffset = IntOffset(sx, 0), srcSize = IntSize(sw, img.height),
        dstOffset = IntOffset(dx, 0), dstSize = IntSize(dw, hi), filterQuality = FilterQuality.High,
    )
    part(0, capSrc, 0, capDst)
    part(capSrc, img.width - 2 * capSrc, capDst, w - 2 * capDst)
    part(img.width - capSrc, capSrc, w - capDst, capDst)
}

@Composable
private fun PlateButton(res: Int, text: String, textColor: Color, enabled: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val img = ImageBitmap.imageResource(res)
    Box(
        modifier
            .height(48.dp)
            .alpha(if (enabled) 1f else 0.42f)
            .clip(RoundedCornerShape(24.dp))
            .drawBehind { drawPill(img) }
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = textColor, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

/** Main action: painted gold plate, dark brown text (high contrast). */
@Composable
fun EaselGoldButton(text: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) =
    PlateButton(R.drawable.easel_btn_gold, text, Color(0xFF2A1806), enabled, onClick, modifier)

/** Second action: painted walnut plate with gold rim, warm white text. */
@Composable
fun EaselWoodButton(text: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) =
    PlateButton(R.drawable.easel_btn_wood, text, Color(0xFFF7EBD6), enabled, onClick, modifier)

/** Wooden picture frame drawn around the content with nine-slice (corners never stretch). */
@Composable
fun Modifier.easelFrame(border: Dp = 16.dp): Modifier {
    val img = ImageBitmap.imageResource(R.drawable.easel_frame)
    return this.padding(border).drawWithContent {
        drawContent()
        val b = border.toPx().roundToInt()
        val s = 70 // source slice in px (frame + gold line)
        val W = size.width.roundToInt() + 2 * b; val H = size.height.roundToInt() + 2 * b
        val ox = -b; val oy = -b
        val iw = img.width; val ih = img.height
        fun p(sx: Int, sy: Int, sw: Int, sh: Int, dx: Int, dy: Int, dw: Int, dh: Int) = drawImage(
            img, IntOffset(sx, sy), IntSize(sw, sh), IntOffset(ox + dx, oy + dy), IntSize(dw, dh), filterQuality = FilterQuality.High,
        )
        p(0, 0, s, s, 0, 0, b, b); p(iw - s, 0, s, s, W - b, 0, b, b)
        p(0, ih - s, s, s, 0, H - b, b, b); p(iw - s, ih - s, s, s, W - b, H - b, b, b)
        p(s, 0, iw - 2 * s, s, b, 0, W - 2 * b, b); p(s, ih - s, iw - 2 * s, s, b, H - b, W - 2 * b, b)
        p(0, s, s, ih - 2 * s, 0, b, b, H - 2 * b); p(iw - s, s, s, ih - 2 * s, W - b, b, b, H - 2 * b)
    }
}
