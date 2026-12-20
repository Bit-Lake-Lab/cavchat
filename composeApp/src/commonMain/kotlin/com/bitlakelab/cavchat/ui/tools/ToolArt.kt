package com.bitlakelab.cavchat.ui.tools

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

/**
 * The converter's picture: a model's files on the left, an arrow, and a CAVS DB repository (a
 * stack of disks) on the right.
 */
@Composable
fun ConverterArt(modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    Canvas(modifier) {
        val u = minOf(size.width / 10f, size.height / 5f)
        val cx = size.width / 2f
        val cy = size.height / 2f
        // the files: two sheets, the front one with lines of "weights"
        val sheet = Size(u * 2.3f, u * 3f)
        val back = Offset(cx - u * 4.2f, cy - sheet.height / 2f - u * 0.25f)
        drawRoundRect(c.surfaceContainerHighest, back, sheet, CornerRadius(u * 0.3f))
        val front = Offset(back.x + u * 0.45f, back.y + u * 0.5f)
        drawRoundRect(c.surface, front, sheet, CornerRadius(u * 0.3f))
        drawRoundRect(c.outline.copy(alpha = 0.5f), front, sheet, CornerRadius(u * 0.3f), style = Stroke(u * 0.06f))
        val colors = listOf(c.primary, c.tertiary, c.primary.copy(alpha = 0.55f), c.tertiary.copy(alpha = 0.6f), c.primary)
        colors.forEachIndexed { i, col ->
            val y = front.y + u * 0.55f + i * u * 0.45f
            val w = sheet.width * (0.75f - (i % 3) * 0.12f)
            drawLine(col, Offset(front.x + u * 0.35f, y), Offset(front.x + u * 0.35f + w - u * 0.35f, y), strokeWidth = u * 0.16f, cap = StrokeCap.Round)
        }
        // the arrow
        val a0 = Offset(cx - u * 0.9f, cy)
        val a1 = Offset(cx + u * 0.9f, cy)
        drawLine(c.primary, a0, a1, strokeWidth = u * 0.22f, cap = StrokeCap.Round)
        val head = Path().apply {
            moveTo(a1.x + u * 0.15f, a1.y)
            lineTo(a1.x - u * 0.45f, a1.y - u * 0.45f)
            lineTo(a1.x - u * 0.45f, a1.y + u * 0.45f)
            close()
        }
        drawPath(head, c.primary)
        // the repository: three disks
        drawDatabase(Offset(cx + u * 3.1f, cy), u, c.primary, c.primaryContainer, c.onPrimaryContainer)
    }
}

/** A database cylinder of three disks centred on [center]. */
internal fun DrawScope.drawDatabase(center: Offset, u: Float, edge: Color, fill: Color, mark: Color) {
    val w = u * 2.6f
    val disk = u * 0.8f
    val gap = u * 0.95f
    for (i in 2 downTo 0) {
        val top = center.y - gap * 1.5f + i * gap
        val left = center.x - w / 2f
        drawRect(fill, Offset(left, top + disk / 2f), Size(w, gap))
        drawOval(fill, Offset(left, top + gap), Size(w, disk))
        drawOval(edge, Offset(left, top + gap), Size(w, disk), style = Stroke(u * 0.08f))
        drawLine(edge, Offset(left, top + disk / 2f), Offset(left, top + gap + disk / 2f), strokeWidth = u * 0.08f)
        drawLine(edge, Offset(left + w, top + disk / 2f), Offset(left + w, top + gap + disk / 2f), strokeWidth = u * 0.08f)
        drawOval(fill, Offset(left, top), Size(w, disk))
        drawOval(edge, Offset(left, top), Size(w, disk), style = Stroke(u * 0.08f))
        drawCircle(mark, u * 0.1f, Offset(left + w * 0.8f, top + disk + gap * 0.45f))
    }
}
