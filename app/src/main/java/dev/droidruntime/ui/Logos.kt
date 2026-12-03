package dev.droidruntime.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.sin

/**
 * Small recognisable marks for the software DroidRuntime manages, drawn with Canvas in each
 * project's colours so they need no image assets. Unknown ids fall back to a neutral badge.
 */
object LogoColors {
    val ChromiumLight = Color(0xFF8AB4F8); val ChromiumMid = Color(0xFF4285F4); val ChromiumDark = Color(0xFF1A73E8)
    val Node = Color(0xFF5FA04E); val PythonBlue = Color(0xFF3776AB); val PythonYellow = Color(0xFFFFD43B)
    val Postgres = Color(0xFF336791); val Redis = Color(0xFFDC382D); val Nginx = Color(0xFF009639)
    val Playwright = Color(0xFF2EAD33); val Termux = Color(0xFF1E1E1E); val TermuxGreen = Color(0xFF3DDC84)
}

/** An extension's own icon from its manifest, or a puzzle-piece badge when it has none. */
@Composable
fun ExtensionLogo(icon: androidx.compose.ui.graphics.ImageBitmap?, name: String, size: Dp = 40.dp) {
    if (icon == null) { IconBadge(androidx.compose.material.icons.Icons.Outlined.Extension); return }
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(Color.White.copy(alpha = 0.92f)),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Image(icon, "$name icon", Modifier.size(size * 0.72f),
            filterQuality = androidx.compose.ui.graphics.FilterQuality.High)
    }
}

@Composable
fun BrandLogo(id: String, modifier: Modifier = Modifier, size: Dp = 40.dp) {
    val text = rememberTextMeasurer()
    Box(
        modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(Color.White.copy(alpha = 0.92f))
            .semantics { contentDescription = "$id logo" },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(size).padding(size * 0.14f)) {
            when (id) {
                "chromium" -> chromium()
                "x11" -> window()
                "nodejs" -> hexagon(LogoColors.Node, "JS", text)
                "nginx" -> hexagon(LogoColors.Nginx, "N", text)
                "python" -> python()
                "postgresql" -> database(LogoColors.Postgres)
                "redis" -> layers(LogoColors.Redis)
                "playwright" -> play(LogoColors.Playwright)
                "termux", "base" -> terminal()
                else -> drawCircle(Color.Gray)
            }
        }
    }
}

private fun DrawScope.chromium() {
    val r = size.minDimension / 2
    val c = center
    // Three 120° segments, then a white ring and a blue core: the Chromium wheel.
    listOf(LogoColors.ChromiumDark, LogoColors.ChromiumMid, LogoColors.ChromiumLight).forEachIndexed { i, col ->
        drawArc(col, -90f + i * 120f, 120f, true, topLeft = Offset(c.x - r, c.y - r), size = Size(2 * r, 2 * r))
    }
    drawCircle(Color.White, r * 0.48f, c)
    drawCircle(LogoColors.ChromiumMid, r * 0.36f, c)
}

private fun DrawScope.window() {
    val w = size.width; val h = size.height
    drawRoundRect(LogoColors.ChromiumDark, Offset(0f, h * 0.1f), Size(w, h * 0.8f), CornerRadius(w * 0.12f))
    drawRect(Color.White, Offset(w * 0.08f, h * 0.3f), Size(w * 0.84f, h * 0.52f))
    for (i in 0..2) drawCircle(Color.White, w * 0.05f, Offset(w * (0.14f + i * 0.13f), h * 0.2f))
}

private fun DrawScope.hexagon(color: Color, label: String, text: TextMeasurer) {
    val r = size.minDimension / 2
    val p = Path()
    for (i in 0..5) {
        val a = Math.toRadians((60.0 * i) - 90.0)
        val x = center.x + r * cos(a).toFloat(); val y = center.y + r * sin(a).toFloat()
        if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
    }
    p.close()
    drawPath(p, color)
    val layout = text.measure(label, TextStyle(color = Color.White, fontWeight = FontWeight.Bold, fontFamily = FontFamily.SansSerif,
        fontSize = (r * (if (label.length > 1) 0.62f else 0.9f) / density).sp))
    drawText(layout, topLeft = Offset(center.x - layout.size.width / 2f, center.y - layout.size.height / 2f))
}

private fun DrawScope.python() {
    val w = size.width; val h = size.height; val cr = CornerRadius(w * 0.16f)
    drawRoundRect(LogoColors.PythonBlue, Offset(0f, 0f), Size(w * 0.62f, h * 0.62f), cr)
    drawRoundRect(LogoColors.PythonYellow, Offset(w * 0.38f, h * 0.38f), Size(w * 0.62f, h * 0.62f), cr)
    drawCircle(Color.White, w * 0.06f, Offset(w * 0.18f, h * 0.16f))
    drawCircle(Color.White, w * 0.06f, Offset(w * 0.82f, h * 0.84f))
}

private fun DrawScope.database(color: Color) {
    val w = size.width; val h = size.height; val eh = h * 0.26f
    drawRect(color, Offset(0f, eh / 2), Size(w, h - eh))
    drawOval(color, Offset(0f, h - eh), Size(w, eh))
    for (y in listOf(h * 0.42f, h * 0.66f)) drawArc(Color.White, 0f, 180f, false, Offset(0f, y - eh / 2), Size(w, eh), style = Stroke(w * 0.05f))
    drawOval(Color.White, Offset(0f, 0f), Size(w, eh))
    drawOval(color, Offset(w * 0.06f, eh * 0.15f), Size(w * 0.88f, eh * 0.7f))
}

private fun DrawScope.layers(color: Color) {
    val w = size.width; val h = size.height
    for ((i, alpha) in listOf(0.55f, 0.75f, 1f).withIndex()) {
        val top = h * (0.5f - i * 0.2f)
        val p = Path().apply {
            moveTo(w / 2, top); lineTo(w, top + h * 0.15f); lineTo(w / 2, top + h * 0.3f); lineTo(0f, top + h * 0.15f); close()
        }
        drawPath(p, color.copy(alpha = alpha))
    }
}

private fun DrawScope.play(color: Color) {
    drawCircle(color)
    val r = size.minDimension / 2
    val p = Path().apply {
        moveTo(center.x - r * 0.3f, center.y - r * 0.45f); lineTo(center.x + r * 0.5f, center.y); lineTo(center.x - r * 0.3f, center.y + r * 0.45f); close()
    }
    drawPath(p, Color.White)
}

private fun DrawScope.terminal() {
    val w = size.width; val h = size.height
    drawRoundRect(LogoColors.Termux, Offset.Zero, size, CornerRadius(w * 0.18f))
    val s = Stroke(w * 0.09f, cap = StrokeCap.Round)
    val p = Path().apply { moveTo(w * 0.22f, h * 0.32f); lineTo(w * 0.42f, h * 0.5f); lineTo(w * 0.22f, h * 0.68f) }
    drawPath(p, LogoColors.TermuxGreen, style = s)
    drawLine(LogoColors.TermuxGreen, Offset(w * 0.5f, h * 0.7f), Offset(w * 0.78f, h * 0.7f), w * 0.09f, StrokeCap.Round)
}
