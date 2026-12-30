package com.pocketmind.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * PocketMind's own lightweight line icon set.
 * Drawn with Compose Canvas so the app does not depend on a platform icon font
 * or a third-party icon pack.
 */
enum class PocketIconKind {
    MENU, HOME, INBOX, CLOCK, SPARKLES, SETTINGS, WAND, BOOKMARK, ATTENTION,
    CHECK, DATABASE, CLIPBOARD, MAIL, PHONE, MIC, STOP, SEND, CHART,
    PLUS, ARROW_RIGHT, CLOSE, DOCUMENTS
}

@Composable
fun PocketIcon(
    kind: PocketIconKind,
    tint: Color,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp
) {
    Canvas(modifier = modifier.size(size)) {
        val unit = this.size.minDimension / 24f
        fun point(x: Float, y: Float) = Offset(x * unit, y * unit)
        val stroke = Stroke(width = 1.9f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) {
            drawLine(tint, point(x1,y1), point(x2,y2), stroke.width, cap = StrokeCap.Round)
        }
        fun circle(x: Float, y: Float, r: Float) {
            drawCircle(tint, r * unit, point(x,y), style = stroke)
        }
        fun poly(vararg xy: Float) {
            val p = Path()
            p.moveTo(xy[0] * unit, xy[1] * unit)
            var i = 2
            while (i < xy.size) { p.lineTo(xy[i] * unit, xy[i + 1] * unit); i += 2 }
            drawPath(p, tint, style = stroke)
        }
        when (kind) {
            PocketIconKind.MENU -> { line(4f,6f,20f,6f); line(4f,12f,20f,12f); line(4f,18f,20f,18f) }
            PocketIconKind.HOME -> { poly(3f,11f,12f,3.5f,21f,11f); line(5.5f,10f,5.5f,20f); line(18.5f,10f,18.5f,20f); line(5.5f,20f,18.5f,20f); line(10f,20f,10f,14f); line(10f,14f,14f,14f); line(14f,14f,14f,20f) }
            PocketIconKind.INBOX -> { poly(4f,5f,20f,5f,20f,18f,4f,18f,4f,5f); poly(4f,12f,9f,12f,11f,15f,13f,15f,15f,12f,20f,12f) }
            PocketIconKind.CLOCK -> { circle(12f,12f,8.5f); line(12f,7f,12f,12f); line(12f,12f,16f,14.5f) }
            PocketIconKind.SPARKLES -> { poly(12f,3f,13.8f,9.2f,20f,11f,13.8f,12.8f,12f,19f,10.2f,12.8f,4f,11f,10.2f,9.2f,12f,3f); line(19f,3f,19f,6f); line(17.5f,4.5f,20.5f,4.5f) }
            PocketIconKind.SETTINGS -> { circle(12f,12f,4f); circle(12f,12f,9f); line(12f,1.8f,12f,4f); line(12f,20f,12f,22.2f); line(1.8f,12f,4f,12f); line(20f,12f,22.2f,12f); line(4.8f,4.8f,6.4f,6.4f); line(17.6f,17.6f,19.2f,19.2f); line(19.2f,4.8f,17.6f,6.4f); line(6.4f,17.6f,4.8f,19.2f) }
            PocketIconKind.WAND -> { line(5f,19f,17f,7f); line(14f,4f,20f,10f); line(4f,5f,4f,8f); line(2.5f,6.5f,5.5f,6.5f); line(19f,16f,19f,19f); line(17.5f,17.5f,20.5f,17.5f) }
            PocketIconKind.BOOKMARK -> { poly(6f,3f,18f,3f,18f,21f,12f,17f,6f,21f,6f,3f) }
            PocketIconKind.ATTENTION -> { circle(12f,12f,9f); line(12f,7f,12f,13f); drawCircle(tint, 1.1f * unit, point(12f,17f)) }
            PocketIconKind.CHECK -> { circle(12f,12f,9f); poly(7.5f,12.5f,10.5f,15.5f,16.8f,8.5f) }
            PocketIconKind.DATABASE -> { poly(4f,6f,4f,18f,12f,21f,20f,18f,20f,6f); poly(4f,6f,12f,9f,20f,6f); poly(4f,12f,12f,15f,20f,12f); poly(4f,6f,12f,3f,20f,6f) }
            PocketIconKind.CLIPBOARD -> { poly(7f,5f,4.5f,5f,4.5f,21f,19.5f,21f,19.5f,5f,17f,5f); poly(9f,3f,15f,3f,16f,6f,8f,6f,9f,3f); line(8f,11f,16f,11f); line(8f,15f,16f,15f) }
            PocketIconKind.MAIL -> { poly(3f,6f,21f,6f,21f,19f,3f,19f,3f,6f); poly(3.5f,7f,12f,14f,20.5f,7f) }
            PocketIconKind.PHONE -> { poly(7f,3.5f,4.5f,6f,5.5f,12f,12f,18.5f,18f,19.5f,20.5f,17f,16f,13.5f,13.5f,15.5f,8.5f,10.5f,10.5f,8.5f,7f,3.5f) }
            PocketIconKind.MIC -> { drawRoundRect(tint, point(9f,3f), androidx.compose.ui.geometry.Size(6f*unit,11f*unit), CornerRadius(3f*unit), style=stroke); circle(12f,14f,6f); line(12f,20f,12f,22f); line(9f,22f,15f,22f) }
            PocketIconKind.STOP -> { drawRoundRect(tint, point(5f,5f), androidx.compose.ui.geometry.Size(14f*unit,14f*unit), CornerRadius(2f*unit)) }
            PocketIconKind.SEND -> { poly(3f,4f,21f,12f,3f,20f,6f,12f,3f,4f); line(6f,12f,14f,12f) }
            PocketIconKind.CHART -> { line(4f,20f,20f,20f); drawLine(tint, point(6f,17f), point(6f,12f), 3f*unit, cap=StrokeCap.Round); drawLine(tint, point(12f,17f), point(12f,7f), 3f*unit, cap=StrokeCap.Round); drawLine(tint, point(18f,17f), point(18f,4f), 3f*unit, cap=StrokeCap.Round) }
            PocketIconKind.PLUS -> { line(12f,4f,12f,20f); line(4f,12f,20f,12f) }
            PocketIconKind.ARROW_RIGHT -> { line(4f,12f,20f,12f); poly(14f,6f,20f,12f,14f,18f) }
            PocketIconKind.CLOSE -> { line(5f,5f,19f,19f); line(19f,5f,5f,19f) }
            PocketIconKind.DOCUMENTS -> { poly(5f,3f,15f,3f,20f,8f,20f,21f,5f,21f,5f,3f); line(15f,3f,15f,8f); line(15f,8f,20f,8f); line(8f,12f,17f,12f); line(8f,16f,17f,16f) }
        }
    }
}
