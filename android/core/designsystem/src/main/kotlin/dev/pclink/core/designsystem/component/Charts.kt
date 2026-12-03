package dev.pclink.core.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.pclink.core.designsystem.R
import dev.pclink.core.designsystem.theme.PcLinkTheme

/**
 * Real-time sparkline / area chart drawn on Canvas. When a new sample arrives the line slides
 * left by one slot (never redraws from zero). Values are clamped to [min]..[max]; nulls create gaps.
 */
@Composable
fun Sparkline(
    values: List<Float?>,
    label: String,
    latestText: String?,
    modifier: Modifier = Modifier,
    capacity: Int = 60,
    min: Float = 0f,
    max: Float = 100f,
    height: Dp = 48.dp,
    filled: Boolean = true,
    color: Color = PcLinkTheme.colors.primary,
) {
    val reduced = PcLinkTheme.reducedMotion
    val shift = remember { Animatable(0f) }
    LaunchedEffect(values.size, values.lastOrNull()) {
        if (!reduced && values.size > 1) {
            shift.snapTo(1f)
            shift.animateTo(0f, tween(durationMillis = 300, easing = LinearEasing))
        }
    }
    val description = if (latestText != null) stringResource(R.string.ds_chart_summary, label, latestText)
    else stringResource(R.string.ds_chart_empty, label)
    val gridColor = PcLinkTheme.colors.border
    Canvas(
        modifier
            .fillMaxWidth()
            .height(height)
            .semantics { contentDescription = description },
    ) {
        val pts = values.takeLast(capacity)
        val slots = (capacity - 1).coerceAtLeast(1)
        val step = size.width / slots
        val range = (max - min).takeIf { it > 0f } ?: 1f
        drawLine(gridColor, Offset(0f, size.height - 0.5f), Offset(size.width, size.height - 0.5f), 1f)
        if (pts.isEmpty()) return@Canvas
        val startIndex = capacity - pts.size
        val offsetX = shift.value * step
        clipRect {
            var path: Path? = null
            var area: Path? = null
            var firstX = 0f
            var lastX = 0f
            fun flush() {
                path?.let { p ->
                    if (filled) {
                        area?.let { a ->
                            a.lineTo(lastX, size.height); a.lineTo(firstX, size.height); a.close()
                            drawPath(a, color.copy(alpha = 0.12f))
                        }
                    }
                    drawPath(p, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                path = null; area = null
            }
            pts.forEachIndexed { i, v ->
                if (v == null) { flush(); return@forEachIndexed }
                val x = (startIndex + i) * step + offsetX
                val y = size.height - ((v.coerceIn(min, max) - min) / range) * size.height
                if (path == null) {
                    path = Path().apply { moveTo(x, y) }
                    area = Path().apply { moveTo(x, y) }
                    firstX = x
                } else {
                    path!!.lineTo(x, y); area!!.lineTo(x, y)
                }
                lastX = x
            }
            flush()
        }
    }
}
