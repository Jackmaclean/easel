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
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.shadow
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

// 1.112 "Bright studio": the painted gold and walnut plates and the wooden frame are replaced by clean modern pieces.

@Composable
private fun StudioButton(text: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier, brush: Brush?, fill: Color, textColor: Color, border: Color?) {
    Box(
        modifier
            .height(48.dp)
            .alpha(if (enabled) 1f else 0.45f)
            .shadow(if (brush != null && enabled) 6.dp else 0.dp, RoundedCornerShape(24.dp), ambientColor = Color(0xFF1D3FBF), spotColor = Color(0xFF1D3FBF))
            .clip(RoundedCornerShape(24.dp))
            .then(if (brush != null) Modifier.background(brush) else Modifier.background(fill))
            .then(if (border != null) Modifier.border(1.5.dp, border, RoundedCornerShape(24.dp)) else Modifier)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = textColor, fontWeight = FontWeight.Bold, fontSize = 15.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}

/** Main action: deep blue to indigo, white text. */
@Composable
fun EaselGoldButton(text: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) =
    StudioButton(text, enabled, onClick, modifier, Brush.horizontalGradient(listOf(Color(0xFF1D3FBF), Color(0xFF4F46E5))), Color(0xFF1D3FBF), Color.White, null)

/** Second action: white with a coral edge and coral text. */
@Composable
fun EaselWoodButton(text: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) =
    StudioButton(text, enabled, onClick, modifier, null, Color.White, Color(0xFFE5533F), Color(0xFFFF8A75))

/** The picture's frame: a white card with a soft shadow and rounded corners. */
@Composable
fun Modifier.easelFrame(border: Dp = 16.dp): Modifier =
    this.padding(border / 2)
        .shadow(10.dp, RoundedCornerShape(18.dp), ambientColor = Color(0xFF1D3FBF), spotColor = Color(0xFF0F172A))
        .clip(RoundedCornerShape(18.dp))
        .background(Color.White)
        .border(1.dp, Color(0xFFE2E8F0), RoundedCornerShape(18.dp))
        .padding(border / 2)
