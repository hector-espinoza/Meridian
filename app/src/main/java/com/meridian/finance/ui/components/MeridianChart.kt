package com.meridian.finance.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.meridian.finance.domain.model.ChartPoint
import com.meridian.finance.ui.theme.LocalMeridianColors
import kotlin.math.roundToInt

/**
 * Interactive animated area/spline chart supporting:
 * - Smooth path reveal animation when series or range changes
 * - Optional horizontal dashed period-open reference baseline (`showBaseline`)
 * - Optional normalized benchmark dashed comparison line (`benchmarkPoints`, e.g. S&P 500)
 * - Optional conservative/optimistic shaded confidence band (Forecast screen)
 * - Touch/drag scrubbing with vertical crosshair, glowing indicator, and subtle haptic feedback
 * - Optional pulsing live terminal dot when viewing Live data
 */
@Composable
fun MeridianLineChart(
    points: List<ChartPoint>,
    lineColor: Color,
    modifier: Modifier = Modifier,
    height: Dp = 216.dp,
    showConfidenceBand: Boolean = false,
    showLivePulse: Boolean = false,
    showBaseline: Boolean = false,
    benchmarkPoints: List<ChartPoint> = emptyList(),
    benchmarkColor: Color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
    animationKey: Any = points.size,
    onScrubPointChanged: (ChartPoint?) -> Unit = {}
) {
    val extended = LocalMeridianColors.current
    val surfaceColor = MaterialTheme.colorScheme.surface
    val haptics = LocalHapticFeedback.current
    var scrubbedIndex by remember(points) { mutableStateOf<Int?>(null) }

    val revealProgress = remember { Animatable(0f) }
    LaunchedEffect(animationKey, points.size) {
        revealProgress.snapTo(0f)
        revealProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 520, easing = FastOutSlowInEasing)
        )
    }

    val infiniteTransition = rememberInfiniteTransition(label = "live_dot")
    val pulseRadiusFactor by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 2.4f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse_radius"
    )
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.55f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulse_alpha"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height),
        contentAlignment = Alignment.Center
    ) {
        if (points.size < 2) {
            Text(
                text = "Add assets to visualize performance",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            return@Box
        }

        val hasBenchmark = benchmarkPoints.size == points.size && benchmarkPoints.size >= 2
        val minVal = remember(points, benchmarkPoints, showConfidenceBand) {
            val mainMin = points.minOf { pt ->
                if (showConfidenceBand && pt.lowBand != null) minOf(pt.value, pt.lowBand) else pt.value
            }
            if (hasBenchmark) minOf(mainMin, benchmarkPoints.minOf { it.value }) else mainMin
        }
        val maxVal = remember(points, benchmarkPoints, showConfidenceBand) {
            val mainMax = points.maxOf { pt ->
                if (showConfidenceBand && pt.highBand != null) maxOf(pt.value, pt.highBand) else pt.value
            }
            if (hasBenchmark) maxOf(mainMax, benchmarkPoints.maxOf { it.value }) else mainMax
        }
        val range = (maxVal - minVal).takeIf { it > 1e-6 } ?: (maxVal.coerceAtLeast(1.0) * 0.1)

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(points) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            val idx = xToIndex(offset.x, size.width.toFloat(), points.size)
                            scrubbedIndex = idx
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onScrubPointChanged(points[idx])
                        },
                        onHorizontalDrag = { change, _ ->
                            val idx = xToIndex(change.position.x, size.width.toFloat(), points.size)
                            if (scrubbedIndex != idx) {
                                scrubbedIndex = idx
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onScrubPointChanged(points[idx])
                            }
                        },
                        onDragEnd = {
                            scrubbedIndex = null
                            onScrubPointChanged(null)
                        },
                        onDragCancel = {
                            scrubbedIndex = null
                            onScrubPointChanged(null)
                        }
                    )
                }
                .pointerInput(points) {
                    detectTapGestures(
                        onPress = { offset ->
                            val idx = xToIndex(offset.x, size.width.toFloat(), points.size)
                            scrubbedIndex = idx
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onScrubPointChanged(points[idx])
                            tryAwaitRelease()
                            scrubbedIndex = null
                            onScrubPointChanged(null)
                        }
                    )
                }
        ) {
            val horizontalPad = 8.dp.toPx()
            val topPad = 14.dp.toPx()
            val bottomPad = 16.dp.toPx()
            val chartWidth = (size.width - horizontalPad * 2).coerceAtLeast(1f)
            val chartHeight = (size.height - topPad - bottomPad).coerceAtLeast(1f)

            fun xAt(index: Int): Float {
                return horizontalPad + (index.toFloat() / (points.size - 1).toFloat()) * chartWidth
            }

            fun yAt(value: Double): Float {
                val normalized = ((value - minVal) / range).toFloat().coerceIn(0f, 1f)
                return topPad + chartHeight * (1f - normalized)
            }

            // Subtle horizontal reference gridlines
            val gridCount = 3
            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 10f), 0f)
            for (g in 0..gridCount) {
                val y = topPad + (chartHeight / gridCount) * g
                drawLine(
                    color = extended.chartGrid.copy(alpha = 0.7f),
                    start = Offset(horizontalPad, y),
                    end = Offset(size.width - horizontalPad, y),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = if (g == gridCount) null else dashEffect
                )
            }

            // Optional period-open reference baseline so gains/losses vs start are immediately clear
            if (showBaseline) {
                val baselineY = yAt(points.first().value)
                drawLine(
                    color = lineColor.copy(alpha = 0.32f),
                    start = Offset(horizontalPad, baselineY),
                    end = Offset(size.width - horizontalPad, baselineY),
                    strokeWidth = 1.2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                )
            }

            val coords = points.mapIndexed { idx, pt -> Offset(xAt(idx), yAt(pt.value)) }
            val linePath = buildSmoothPath(coords)

            val fillPath = Path().apply {
                addPath(linePath)
                lineTo(coords.last().x, topPad + chartHeight)
                lineTo(coords.first().x, topPad + chartHeight)
                close()
            }

            val clipRight = horizontalPad + chartWidth * revealProgress.value

            clipRect(right = clipRight) {
                // Optional forecast confidence band
                if (showConfidenceBand && points.all { it.lowBand != null && it.highBand != null }) {
                    val highCoords = points.mapIndexed { idx, pt ->
                        Offset(xAt(idx), yAt(pt.highBand ?: pt.value))
                    }
                    val lowCoords = points.mapIndexed { idx, pt ->
                        Offset(xAt(idx), yAt(pt.lowBand ?: pt.value))
                    }.reversed()

                    val bandPath = Path().apply {
                        moveTo(highCoords.first().x, highCoords.first().y)
                        for (i in 1 until highCoords.size) {
                            val prev = highCoords[i - 1]
                            val curr = highCoords[i]
                            val midX = (prev.x + curr.x) / 2f
                            cubicTo(midX, prev.y, midX, curr.y, curr.x, curr.y)
                        }
                        lineTo(lowCoords.first().x, lowCoords.first().y)
                        for (i in 1 until lowCoords.size) {
                            val prev = lowCoords[i - 1]
                            val curr = lowCoords[i]
                            val midX = (prev.x + curr.x) / 2f
                            cubicTo(midX, prev.y, midX, curr.y, curr.x, curr.y)
                        }
                        close()
                    }
                    drawPath(
                        path = bandPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                lineColor.copy(alpha = 0.16f),
                                lineColor.copy(alpha = 0.04f)
                            ),
                            startY = topPad,
                            endY = topPad + chartHeight
                        )
                    )
                }

                // Soft gradient area under main line
                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            lineColor.copy(alpha = 0.24f),
                            lineColor.copy(alpha = 0.01f)
                        ),
                        startY = topPad,
                        endY = topPad + chartHeight
                    )
                )

                // Optional normalized S&P 500 benchmark dashed overlay line
                if (hasBenchmark) {
                    val benchCoords = benchmarkPoints.mapIndexed { idx, pt ->
                        Offset(xAt(idx), yAt(pt.value))
                    }
                    val benchPath = buildSmoothPath(benchCoords)
                    drawPath(
                        path = benchPath,
                        color = benchmarkColor,
                        style = Stroke(
                            width = 1.8.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f)
                        )
                    )
                }

                // Crisp primary line
                drawPath(
                    path = linePath,
                    color = lineColor,
                    style = Stroke(
                        width = 2.6.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round
                    )
                )
            }

            // Pulsing live terminal dot
            if (showLivePulse && scrubbedIndex == null && revealProgress.value > 0.96f) {
                val end = coords.last()
                drawCircle(
                    color = lineColor.copy(alpha = pulseAlpha),
                    radius = 5.dp.toPx() * pulseRadiusFactor,
                    center = end
                )
                drawCircle(
                    color = lineColor,
                    radius = 4.dp.toPx(),
                    center = end
                )
            }

            // Active touch scrub crosshair and glowing point
            scrubbedIndex?.let { idx ->
                val target = coords[idx]
                drawLine(
                    color = lineColor.copy(alpha = 0.45f),
                    start = Offset(target.x, topPad),
                    end = Offset(target.x, topPad + chartHeight),
                    strokeWidth = 1.2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
                )
                drawCircle(
                    color = lineColor.copy(alpha = 0.25f),
                    radius = 11.dp.toPx(),
                    center = target
                )
                drawCircle(
                    color = surfaceColor,
                    radius = 5.5.dp.toPx(),
                    center = target
                )
                drawCircle(
                    color = lineColor,
                    radius = 3.5.dp.toPx(),
                    center = target
                )
            }
        }
    }
}

private fun xToIndex(x: Float, width: Float, count: Int): Int {
    if (count <= 1 || width <= 0f) return 0
    val ratio = (x / width).coerceIn(0f, 1f)
    return (ratio * (count - 1)).roundToInt().coerceIn(0, count - 1)
}

private fun buildSmoothPath(coords: List<Offset>): Path {
    val path = Path()
    if (coords.isEmpty()) return path
    path.moveTo(coords.first().x, coords.first().y)
    for (i in 1 until coords.size) {
        val prev = coords[i - 1]
        val curr = coords[i]
        val midX = (prev.x + curr.x) / 2f
        path.cubicTo(midX, prev.y, midX, curr.y, curr.x, curr.y)
    }
    return path
}
