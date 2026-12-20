package com.bitlakelab.cavchat.ui.tools

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import com.bitlakelab.cavchat.tools.esp32.BoardLook

/** The light on the board and the glow around it, for each look. */
internal fun lookColor(look: BoardLook, error: Color, muted: Color): Color = when (look) {
    BoardLook.Unplugged -> muted
    BoardLook.Connected -> Color(0xFF3B82F6)
    BoardLook.Working -> Color(0xFFF59E0B)
    BoardLook.Ready -> Color(0xFF22C55E)
    BoardLook.Problem -> error
}

/**
 * An ESP32 dev board as it is on the desk: unplugged (its cable apart, the light off), connected
 * (blue), working (amber, pulsing, data running up the cable), ready (green) or in trouble (red).
 */
@Composable
fun Esp32BoardArt(look: BoardLook, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    val transition = rememberInfiniteTransition(label = "board")
    val pulse by transition.animateFloat(0.35f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "pulse")
    val flow by transition.animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "flow")
    val text = rememberTextMeasurer()
    val label = TextStyle(color = Color(0xFF4B5563), fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
    Canvas(modifier.clipToBounds()) {
        val light = lookColor(look, c.error, c.outline)
        val working = look == BoardLook.Working
        drawBoard(
            look = look,
            light = light,
            lightAlpha = if (working) pulse else 1f,
            flow = if (working) flow else null,
            cable = c.onSurfaceVariant,
            halo = if (look == BoardLook.Unplugged) null else light.copy(alpha = if (working) 0.16f + 0.14f * pulse else 0.22f),
        ) { origin, width ->
            val measured = text.measure("ESP32", label.copy(fontSize = (width / 9f).toSp()))
            drawText(measured, topLeft = Offset(origin.x - measured.size.width / 2f, origin.y - measured.size.height / 2f))
        }
    }
}

/** The ESP32 card's picture on the Tools page: a board plugged in and ready. */
@Composable
fun Esp32CardArt(modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    Canvas(modifier) {
        drawBoard(BoardLook.Ready, lookColor(BoardLook.Ready, c.error, c.outline), 1f, null, c.onSurfaceVariant, null, landscape = true) { _, _ -> }
    }
}

/**
 * The board, fitted to the canvas: upright (the wizard) or lying on its side ([landscape], the
 * card). [label] writes on the module's shield, centred on a point, as wide as the shield.
 */
private fun DrawScope.drawBoard(
    look: BoardLook,
    light: Color,
    lightAlpha: Float,
    flow: Float?,
    cable: Color,
    halo: Color?,
    landscape: Boolean = false,
    label: DrawScope.(Offset, Float) -> Unit,
) {
    // the board is 3.2 × 6 units; the cable takes 2.6 more below it
    val u = if (landscape) minOf(size.width / 9.8f, size.height / 5.4f) else minOf(size.width / 5.6f, size.height / 10.4f)
    val cx = size.width / 2f
    val cy = size.height / 2f
    if (landscape) {
        // turned a quarter: the cable comes in from the right
        withTransform(cx, cy) {
            drawUpright(look, light, lightAlpha, flow, cable, halo, u, Offset(cx, cy - u * 1.5f), label, curl = -1f)
        }
    } else {
        drawUpright(look, light, lightAlpha, flow, cable, halo, u, Offset(cx, cy - u * 1.5f), label)
    }
}

private inline fun DrawScope.withTransform(cx: Float, cy: Float, block: DrawScope.() -> Unit) {
    drawContext.transform.rotate(-90f, Offset(cx, cy))
    block()
    drawContext.transform.rotate(90f, Offset(cx, cy))
}

private fun DrawScope.drawUpright(
    look: BoardLook,
    light: Color,
    lightAlpha: Float,
    flow: Float?,
    cableColor: Color,
    halo: Color?,
    u: Float,
    center: Offset,
    label: DrawScope.(Offset, Float) -> Unit,
    /** Which way the lead curls: 1 to the right, -1 to the left. */
    curl: Float = 1f,
) {
    val w = u * 3.2f
    val h = u * 6f
    val left = center.x - w / 2f
    val top = center.y - h / 2f
    val bottom = top + h
    val unplugged = look == BoardLook.Unplugged

    if (halo != null) {
        drawCircle(
            Brush.radialGradient(listOf(halo, halo.copy(alpha = 0f)), center = center, radius = u * 4.6f),
            radius = u * 4.6f, center = center,
        )
    }

    // the cable: a plug under the USB port and a lead that curls away; apart when unplugged
    val gap = if (unplugged) u * 0.9f else 0f
    val plugTop = bottom + u * 0.12f + gap
    val plugW = u * 0.95f
    val plugH = u * 0.95f
    val lead = Path().apply {
        moveTo(center.x, plugTop + plugH)
        cubicTo(center.x, plugTop + plugH + u * 1.4f, center.x + curl * u * 2.4f, plugTop + plugH + u * 0.6f, center.x + curl * u * 2.2f, plugTop + plugH + u * 2.2f)
    }
    val leadColor = if (unplugged) cableColor.copy(alpha = 0.45f) else Color(0xFF374151)
    drawPath(lead, leadColor, style = Stroke(u * 0.28f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawRoundRect(leadColor, Offset(center.x - plugW / 2f, plugTop), Size(plugW, plugH), CornerRadius(u * 0.18f))
    // the plug's metal tip
    drawRect(Color(0xFFB8BEC7), Offset(center.x - u * 0.32f, plugTop - u * 0.2f), Size(u * 0.64f, u * 0.22f))
    if (flow != null) {
        // data running up the cable
        for (i in 0 until 3) {
            val t = ((flow + i / 3f) % 1f)
            val y = plugTop + plugH + u * 1.6f * (1f - t)
            drawCircle(light.copy(alpha = 0.9f * (1f - t * 0.6f)), u * 0.1f, Offset(center.x, y))
        }
    }

    // the board
    val pcb = Color(0xFF1E4A5A)
    drawRoundRect(Color.Black.copy(alpha = 0.18f), Offset(left + u * 0.08f, top + u * 0.14f), Size(w, h), CornerRadius(u * 0.22f))
    drawRoundRect(pcb, Offset(left, top), Size(w, h), CornerRadius(u * 0.22f))
    drawRoundRect(Color.White.copy(alpha = 0.08f), Offset(left, top), Size(w, h), CornerRadius(u * 0.22f), style = Stroke(u * 0.05f))

    // header pins down both sides
    val pinTop = top + u * 0.55f
    val pins = 15
    val step = (h - u * 1.2f) / (pins - 1)
    for (i in 0 until pins) {
        val y = pinTop + i * step
        for (x in listOf(left + u * 0.24f, left + w - u * 0.24f)) {
            drawCircle(Color(0xFFD4A537), u * 0.1f, Offset(x, y))
            drawCircle(Color(0xFF3F2E0A), u * 0.045f, Offset(x, y))
        }
    }

    // the module: an antenna on top, a metal shield under it
    val mw = u * 2.2f
    val mLeft = center.x - mw / 2f
    val mTop = top + u * 0.25f
    drawRoundRect(Color(0xFF111827), Offset(mLeft, mTop), Size(mw, u * 3.3f), CornerRadius(u * 0.1f))
    val antenna = Path().apply {
        val y0 = mTop + u * 0.22f
        val y1 = mTop + u * 0.72f
        var x = mLeft + u * 0.25f
        moveTo(x, y1)
        var up = true
        while (x < mLeft + mw - u * 0.45f) {
            lineTo(x, if (up) y0 else y1)
            x += u * 0.22f
            lineTo(x, if (up) y0 else y1)
            up = !up
        }
    }
    drawPath(antenna, Color(0xFFD4A537), style = Stroke(u * 0.06f, join = StrokeJoin.Round))
    val shieldTop = mTop + u * 0.95f
    val shield = Size(mw - u * 0.2f, u * 2.2f)
    drawRoundRect(
        Brush.linearGradient(listOf(Color(0xFFE5E7EB), Color(0xFFB8BEC7)), Offset(mLeft, shieldTop), Offset(mLeft + mw, shieldTop + shield.height)),
        Offset(mLeft + u * 0.1f, shieldTop), shield, CornerRadius(u * 0.08f),
    )
    label(Offset(center.x, shieldTop + shield.height * 0.42f), shield.width)
    drawLine(Color(0xFF9CA3AF), Offset(mLeft + u * 0.4f, shieldTop + shield.height * 0.72f), Offset(mLeft + mw - u * 0.4f, shieldTop + shield.height * 0.72f), u * 0.05f)

    // the light, with its glow
    val led = Offset(left + u * 0.85f, bottom - u * 1.45f)
    if (!unplugged) drawCircle(light.copy(alpha = 0.35f * lightAlpha), u * 0.42f, led)
    drawRoundRect(
        if (unplugged) Color(0xFF6B7280) else light.copy(alpha = 0.55f + 0.45f * lightAlpha),
        Offset(led.x - u * 0.14f, led.y - u * 0.09f), Size(u * 0.28f, u * 0.18f), CornerRadius(u * 0.04f),
    )

    // the two buttons (EN, BOOT)
    for (x in listOf(left + u * 0.85f, left + w - u * 0.85f)) {
        val b = Offset(x, bottom - u * 0.75f)
        drawRoundRect(Color(0xFFD1D5DB), Offset(b.x - u * 0.24f, b.y - u * 0.2f), Size(u * 0.48f, u * 0.4f), CornerRadius(u * 0.05f))
        drawCircle(Color(0xFF4B5563), u * 0.11f, b)
    }
    // a chip between them (the USB bridge)
    drawRoundRect(Color(0xFF111827), Offset(center.x - u * 0.3f, bottom - u * 1.75f), Size(u * 0.6f, u * 0.6f), CornerRadius(u * 0.05f))

    // the USB port at the bottom edge
    drawRoundRect(Color(0xFF9CA3AF), Offset(center.x - u * 0.42f, bottom - u * 0.42f), Size(u * 0.84f, u * 0.52f), CornerRadius(u * 0.08f))
    drawRoundRect(Color(0xFF4B5563), Offset(center.x - u * 0.3f, bottom - u * 0.3f), Size(u * 0.6f, u * 0.2f), CornerRadius(u * 0.04f))
}
