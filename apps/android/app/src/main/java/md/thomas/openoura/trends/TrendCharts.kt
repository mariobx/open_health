package md.thomas.openoura.trends

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.cards.core.AllTimeGraphDialog
import md.thomas.openoura.cards.core.AllTimeSeriesData
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.ui.EmptyNote
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsColors
import md.thomas.openoura.ui.ObsTag
import md.thomas.openoura.ui.fmtHours
import md.thomas.openoura.ui.obsCard
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Maps the 4-state [Assessment] scale to Quiet Ink semantic tones. */
fun assessmentColor(assessment: Assessment, colors: ObsColors): Color = when (assessment) {
    Assessment.OPTIMAL -> colors.good
    Assessment.PAY_ATTENTION -> colors.bad
    Assessment.GOOD -> colors.chart
    Assessment.FAIR -> colors.muted
}

private data class ChartDomain(
    val lower: Double,
    val upper: Double,
    val mid: Double,
    val hasAnyPlottedValue: Boolean,
)

private fun computeChartDomain(
    days: List<BaselinePoint>,
    showDeviationMode: Boolean,
    periodMean: Double?,
): ChartDomain {
    val samples = ArrayList<Double>()
    var hasObservedPlot = false

    for (bp in days) {
        if (showDeviationMode) {
            val obs = bp.observed
            val med = bp.baselineMedian
            if (obs != null && med != null && obs.isFinite() && med.isFinite()) {
                samples.add(obs - med)
                hasObservedPlot = true
                bp.lowerBand?.takeIf { it.isFinite() }?.let { samples.add(it - med) }
                bp.upperBand?.takeIf { it.isFinite() }?.let { samples.add(it - med) }
            }
        } else {
            val obs = bp.observed
            if (obs != null && obs.isFinite()) {
                samples.add(obs)
                hasObservedPlot = true
                bp.lowerBand?.takeIf { it.isFinite() }?.let { samples.add(it) }
                bp.upperBand?.takeIf { it.isFinite() }?.let { samples.add(it) }
                bp.baselineMedian?.takeIf { it.isFinite() }?.let { samples.add(it) }
            }
        }
    }

    if (!hasObservedPlot || samples.isEmpty()) {
        return ChartDomain(0.0, 1.0, 0.5, hasAnyPlottedValue = false)
    }

    if (periodMean != null && periodMean.isFinite()) {
        samples.add(periodMean)
    }
    if (showDeviationMode) {
        samples.add(0.0)
    }

    val rawMin = samples.min()
    val rawMax = samples.max()
    val span = rawMax - rawMin
    val pad = if (span <= 1e-6) {
        max(abs(rawMax) * 0.08, 1.0)
    } else {
        span * 0.14
    }
    val lower = rawMin - pad
    val upper = rawMax + pad
    return ChartDomain(
        lower = lower,
        upper = upper,
        mid = (lower + upper) / 2.0,
        hasAnyPlottedValue = true,
    )
}

/**
 * Quiet Ink multi-layer evidence-bounded trend chart:
 * 1. Persistent plot background (`colors.paper`) with crisp hairline border.
 * 2. Light horizontal guide lines (`colors.rule`) with US unit numeric Y-axis ticks.
 * 3. Low-opacity P25 to P75 personal reference band split across missing day gaps.
 * 4. Restrained dashed prior rolling baseline line split across missing day gaps.
 * 5. Prominent period Average line with an inline numeric `"Avg ..."` pill badge.
 * 6. Gap-preserving Catmull-Rom cubic Bezier curves.
 * 7. Crisp solid circles for recorded days distinct from the smooth guide curve.
 * 8. Missing date gap shading so absences stay visually honest (never fabricated as zero).
 * 9. Discovery markers (`↑` / `↓`) colored by independent [Assessment].
 * 10. Interactive tap/drag scrubber with haptic ticks, delta vs Avg and baseline, and optional
 *     1-tap full-screen All-Time Graph modal expansion via [allTimeSeries].
 */
@Composable
fun LayeredTrendChart(
    bundle: TrendBundle,
    bezierIntensity: Float = 0.25f,
    showDeviationMode: Boolean = false,
    allTimeSeries: AllTimeSeriesData? = null,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val isNightSpec = Obs.isNightSpec
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val textMeasurer = rememberTextMeasurer()
    val days = bundle.baselinePoints
    var allTimeOpen by remember { mutableStateOf(false) }

    val discoveryByDay = remember(bundle.discoveries) {
        bundle.discoveries.associateBy { it.day }
    }

    val periodMean = remember(days, bundle.coverage.observedDayMean, showDeviationMode) {
        if (showDeviationMode) {
            val devs = days.mapNotNull { bp ->
                val obs = bp.observed
                val med = bp.baselineMedian
                if (obs != null && med != null && obs.isFinite() && med.isFinite()) obs - med else null
            }
            if (devs.isNotEmpty()) devs.average().takeIf { it.isFinite() } else null
        } else {
            bundle.coverage.observedDayMean?.takeIf { it.isFinite() }
        }
    }

    val avgBadgeText = remember(periodMean, bundle.metric, showDeviationMode) {
        periodMean?.let { m ->
            if (showDeviationMode) "Avg ${bundle.metric.formatSignedDelta(m)}"
            else "Avg ${bundle.metric.formatValue(m)}"
        }
    }

    val domain = remember(days, showDeviationMode, periodMean) {
        computeChartDomain(days, showDeviationMode, periodMean)
    }

    val lastPlottedIndex = remember(days, showDeviationMode) {
        days.indexOfLast { bp ->
            if (showDeviationMode) bp.observed != null && bp.baselineMedian != null
            else bp.observed != null
        }
    }

    var selectedIndex by remember(
        bundle.metric,
        bundle.range,
        bundle.window.startDate,
        bundle.window.endDate,
        showDeviationMode,
    ) {
        mutableStateOf<Int?>(null)
    }

    val latestDaysCount by rememberUpdatedState(days.size)
    val latestSelectedIdx by rememberUpdatedState(selectedIndex)

    val inspectedIndex = selectedIndex ?: lastPlottedIndex.takeIf { it >= 0 }
    val inspectedDay = inspectedIndex?.let { days.getOrNull(it) }

    val avgLabelStyle = remember(colors.chart) {
        TextStyle(
            fontFamily = Obs.mono,
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.chart,
            fontFeatureSettings = "tnum",
        )
    }

    Column(
        modifier = modifier.fillMaxWidth().obsCard(padding = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // ── Interactive Scrubber Readout Header + Avg Badge + All-Time Expand ────────────────
        ScrubberReadout(
            metric = bundle.metric,
            day = inspectedDay,
            discovery = inspectedDay?.let { discoveryByDay[it.date] },
            periodMean = periodMean,
            avgBadgeText = avgBadgeText,
            isPinned = selectedIndex != null,
            showDeviationMode = showDeviationMode,
            hasAllTime = allTimeSeries != null,
            onOpenAllTime = { allTimeOpen = true },
            onClearPin = { selectedIndex = null },
        )

        if (!domain.hasAnyPlottedValue) {
            EmptyNote(
                text = if (showDeviationMode) {
                    "Needs at least 5 prior recorded days before offsets against your rolling 14 day baseline can be drawn."
                } else {
                    "No ${bundle.metric.title.lowercase()} readings recorded between ${bundle.window.startDate} and ${bundle.window.endDate}."
                },
                modifier = Modifier.padding(vertical = 24.dp),
            )
        } else {
            val leftInsetPx = with(density) { 8.dp.toPx() }
            val topInsetPx = with(density) { 18.dp.toPx() }
            val bottomInsetPx = with(density) { 10.dp.toPx() }

            fun resolveScrubIndex(xPx: Float, widthPx: Float): Int {
                val count = latestDaysCount
                if (count <= 1 || widthPx <= 0f) return 0
                val rightPx = max(leftInsetPx + 1f, widthPx - leftInsetPx)
                val plotW = max(1f, rightPx - leftInsetPx)
                return (((xPx - leftInsetPx) / plotW) * (count - 1))
                    .roundToInt()
                    .coerceIn(0, count - 1)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .width(50.dp)
                        .height(196.dp)
                        .padding(top = 12.dp, bottom = 4.dp, end = 6.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.End,
                ) {
                    val fmtTick: (Double) -> String = { v ->
                        if (showDeviationMode) {
                            val sign = if (v >= 0.0) "+" else "-"
                            "$sign${bundle.metric.formatAxisTick(abs(v))}"
                        } else {
                            bundle.metric.formatAxisTick(v)
                        }
                    }
                    AxisTickText(fmtTick(domain.upper))
                    AxisTickText(fmtTick(domain.mid))
                    AxisTickText(fmtTick(domain.lower))
                }

                Canvas(
                    modifier = Modifier
                        .weight(1f)
                        .height(196.dp)
                        .pointerInput(days.size) {
                            detectTapGestures(onTap = { offset ->
                                val next = resolveScrubIndex(offset.x, size.width.toFloat())
                                if (next != latestSelectedIdx) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                                selectedIndex = if (latestSelectedIdx == next) null else next
                            })
                        }
                        .pointerInput(days.size) {
                            detectHorizontalDragGestures(
                                onDragStart = { offset ->
                                    val next = resolveScrubIndex(offset.x, size.width.toFloat())
                                    if (next != latestSelectedIdx) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                    selectedIndex = next
                                },
                                onHorizontalDrag = { change, _ ->
                                    change.consume()
                                    val next = resolveScrubIndex(change.position.x, size.width.toFloat())
                                    if (next != latestSelectedIdx) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        selectedIndex = next
                                    }
                                },
                            )
                        },
                ) {
                    val left = leftInsetPx
                    val right = max(left + 1f, size.width - leftInsetPx)
                    val top = topInsetPx
                    val bottom = max(top + 1f, size.height - bottomInsetPx)
                    val plotW = right - left
                    val plotH = bottom - top
                    val totalDays = max(days.size, 1)

                    fun xForIndex(idx: Int): Float =
                        if (totalDays <= 1) left + plotW / 2f
                        else left + plotW * (idx.toFloat() / (totalDays - 1).toFloat())

                    fun yForValue(v: Double): Float =
                        top + normalizeY(v, domain.lower, domain.upper, plotH)

                    fun plottedValueOf(bp: BaselinePoint): Double? =
                        if (showDeviationMode) {
                            val obs = bp.observed
                            val med = bp.baselineMedian
                            if (obs != null && med != null) obs - med else null
                        } else {
                            bp.observed
                        }

                    // ── Layer 1: Persistent plot background & subtle hairline frame ──────────
                    drawRoundRect(
                        color = colors.paper,
                        topLeft = Offset.Zero,
                        size = size,
                        cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                    )
                    drawRoundRect(
                        color = colors.rule.copy(alpha = 0.65f),
                        topLeft = Offset.Zero,
                        size = size,
                        cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                        style = Stroke(width = 0.75.dp.toPx()),
                    )

                    // ── Layer 8 (underlay): Missing-date gap shading ─────────────────────────
                    val stepPx = if (totalDays > 1) plotW / (totalDays - 1).toFloat() else plotW
                    var gapStart: Int? = null
                    for (i in 0..days.size) {
                        val isMissing = i < days.size && plottedValueOf(days[i]) == null
                        if (isMissing && gapStart == null) {
                            gapStart = i
                        } else if (!isMissing && gapStart != null) {
                            val gapEnd = i - 1
                            val gx0 = max(left, xForIndex(gapStart) - stepPx * 0.42f)
                            val gx1 = min(right, xForIndex(gapEnd) + stepPx * 0.42f)
                            if (gx1 > gx0) {
                                drawRect(
                                    color = colors.rule.copy(alpha = 0.36f),
                                    topLeft = Offset(gx0, top),
                                    size = Size(gx1 - gx0, plotH),
                                )
                                drawLine(
                                    color = colors.rule.copy(alpha = 0.7f),
                                    start = Offset(gx0, top),
                                    end = Offset(gx0, bottom),
                                    strokeWidth = 0.6.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)),
                                )
                                drawLine(
                                    color = colors.rule.copy(alpha = 0.7f),
                                    start = Offset(gx1, top),
                                    end = Offset(gx1, bottom),
                                    strokeWidth = 0.6.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)),
                                )
                            }
                            gapStart = null
                        }
                    }

                    // ── Layer 2: Light horizontal guide lines ────────────────────────────────
                    val guideColor = colors.rule.copy(alpha = 0.45f)
                    for (frac in listOf(0f, 0.5f, 1f)) {
                        val y = top + plotH * frac
                        drawLine(
                            color = guideColor,
                            start = Offset(left, y),
                            end = Offset(right, y),
                            strokeWidth = 0.75.dp.toPx(),
                        )
                    }
                    if (showDeviationMode && 0.0 in domain.lower..domain.upper) {
                        val zeroY = yForValue(0.0)
                        drawLine(
                            color = colors.ink2.copy(alpha = 0.35f),
                            start = Offset(left, zeroY),
                            end = Offset(right, zeroY),
                            strokeWidth = 0.85.dp.toPx(),
                        )
                    }

                    // ── Layer 3: Low-opacity P25 to P75 personal reference band (gap-split) ──
                    val datedBandEntries = days.mapIndexedNotNull { idx, bp ->
                        if (plottedValueOf(bp) == null) return@mapIndexedNotNull null
                        val lo = bp.lowerBand ?: return@mapIndexedNotNull null
                        val hi = bp.upperBand ?: return@mapIndexedNotNull null
                        val med = bp.baselineMedian
                        if (showDeviationMode) {
                            if (med == null) return@mapIndexedNotNull null
                            bp.date to Triple(idx, lo - med, hi - med)
                        } else {
                            bp.date to Triple(idx, lo, hi)
                        }
                    }
                    val bandRuns = splitContiguousRuns(datedBandEntries, maxGapDays = 1L)
                    for (run in bandRuns) {
                        if (run.size >= 2) {
                            val bandPath = Path().apply {
                                val first = run.first().second
                                moveTo(xForIndex(first.first), yForValue(first.third))
                                for (k in 1 until run.size) {
                                    val entry = run[k].second
                                    lineTo(xForIndex(entry.first), yForValue(entry.third))
                                }
                                for (k in run.size - 1 downTo 0) {
                                    val entry = run[k].second
                                    lineTo(xForIndex(entry.first), yForValue(entry.second))
                                }
                                close()
                            }
                            drawPath(bandPath, color = colors.chart.copy(alpha = 0.14f))
                        } else if (run.size == 1) {
                            val entry = run[0].second
                            val cx = xForIndex(entry.first)
                            val yTop = yForValue(entry.third)
                            val yBot = yForValue(entry.second)
                            val halfW = 3.dp.toPx()
                            drawRect(
                                color = colors.chart.copy(alpha = 0.18f),
                                topLeft = Offset(cx - halfW, min(yTop, yBot)),
                                size = Size(halfW * 2f, max(1.5.dp.toPx(), abs(yBot - yTop))),
                            )
                        }
                    }

                    // ── Layer 4: Restrained dashed personal rolling baseline (gap-split) ─────
                    val datedBaselineEntries = days.mapIndexedNotNull { idx, bp ->
                        if (plottedValueOf(bp) == null) return@mapIndexedNotNull null
                        val base = if (showDeviationMode) {
                            if (bp.baselineMedian != null) 0.0 else null
                        } else {
                            bp.baselineMedian
                        } ?: return@mapIndexedNotNull null
                        bp.date to Pair(idx, base)
                    }
                    val baseRuns = splitContiguousRuns(datedBaselineEntries, maxGapDays = 1L)
                    val dashEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                    for (run in baseRuns) {
                        if (run.size >= 2) {
                            val path = Path().apply {
                                val first = run.first().second
                                moveTo(xForIndex(first.first), yForValue(first.second))
                                for (k in 1 until run.size) {
                                    val item = run[k].second
                                    lineTo(xForIndex(item.first), yForValue(item.second))
                                }
                            }
                            drawPath(
                                path = path,
                                color = colors.ink2.copy(alpha = 0.45f),
                                style = Stroke(
                                    width = 1.dp.toPx(),
                                    cap = StrokeCap.Round,
                                    pathEffect = dashEffect,
                                ),
                            )
                        } else if (run.size == 1) {
                            val item = run[0].second
                            val cx = xForIndex(item.first)
                            val cy = yForValue(item.second)
                            drawLine(
                                color = colors.ink2.copy(alpha = 0.45f),
                                start = Offset(cx - 4.dp.toPx(), cy),
                                end = Offset(cx + 4.dp.toPx(), cy),
                                strokeWidth = 1.dp.toPx(),
                            )
                        }
                    }

                    // ── Layer 5: Prominent Period Average Line across the window ─────────────
                    val avgY = periodMean?.let(::yForValue)
                    if (avgY != null) {
                        drawLine(
                            color = colors.chart.copy(alpha = if (isNightSpec) 0.90f else 0.82f),
                            start = Offset(left, avgY),
                            end = Offset(right, avgY),
                            strokeWidth = 1.35.dp.toPx(),
                            cap = StrokeCap.Round,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 6f), 0f),
                        )
                    }

                    // ── Layer 6: Gap-preserving Catmull-Rom cubic Bezier curves ──────────────
                    val datedCoords = days.mapIndexedNotNull { idx, bp ->
                        val v = plottedValueOf(bp) ?: return@mapIndexedNotNull null
                        bp.date to Point2D(xForIndex(idx), yForValue(v))
                    }
                    val curveRuns = splitContiguousRuns(datedCoords, maxGapDays = 1L)
                    val bezierConfig = BezierConfig(
                        intensity = bezierIntensity,
                        clampControlPoints = true,
                        clampMinY = top,
                        clampMaxY = bottom,
                    )
                    for (run in curveRuns) {
                        if (run.size >= 2) {
                            val segments = buildCubicBezierSegments(run.map { it.second }, bezierConfig)
                            if (segments.isNotEmpty()) {
                                val curvePath = Path().apply {
                                    moveTo(segments.first().p0.x, segments.first().p0.y)
                                    for (seg in segments) {
                                        cubicTo(
                                            seg.c1.x, seg.c1.y,
                                            seg.c2.x, seg.c2.y,
                                            seg.p3.x, seg.p3.y,
                                        )
                                    }
                                }
                                drawPath(
                                    path = curvePath,
                                    color = colors.ink.copy(alpha = 0.08f),
                                    style = Stroke(
                                        width = 4.dp.toPx(),
                                        cap = StrokeCap.Round,
                                        join = StrokeJoin.Round,
                                    ),
                                )
                                drawPath(
                                    path = curvePath,
                                    color = colors.ink.copy(alpha = 0.88f),
                                    style = Stroke(
                                        width = 1.65.dp.toPx(),
                                        cap = StrokeCap.Round,
                                        join = StrokeJoin.Round,
                                    ),
                                )
                            }
                        }
                    }

                    // ── Layer 10 (crosshair): Crisp vertical & horizontal scrub hairlines ────
                    selectedIndex?.let { selIdx ->
                        val sx = xForIndex(selIdx)
                        drawLine(
                            color = colors.chart.copy(alpha = if (isNightSpec) 0.72f else 0.62f),
                            start = Offset(sx, top),
                            end = Offset(sx, bottom),
                            strokeWidth = 1.15.dp.toPx(),
                        )
                        days.getOrNull(selIdx)?.let(::plottedValueOf)?.let { sv ->
                            val sy = yForValue(sv)
                            drawLine(
                                color = colors.chart.copy(alpha = 0.35f),
                                start = Offset(left, sy),
                                end = Offset(sx, sy),
                                strokeWidth = 0.85.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)),
                            )
                        }
                    }

                    // ── Layer 7: Crisp solid circles for recorded days ───────────────────────
                    days.forEachIndexed { idx, bp ->
                        val v = plottedValueOf(bp) ?: return@forEachIndexed
                        val center = Offset(xForIndex(idx), yForValue(v))
                        val isLatest = idx == lastPlottedIndex
                        val isSelected = idx == selectedIndex
                        val marker = discoveryByDay[bp.date]

                        val dotColor = when {
                            marker != null -> assessmentColor(marker.assessment, colors)
                            isSelected -> colors.chart
                            isLatest -> colors.ink
                            else -> colors.ink.copy(alpha = 0.82f)
                        }
                        val dotRadius = when {
                            isSelected -> 5.2.dp.toPx()
                            isLatest -> 4.2.dp.toPx()
                            else -> 3.2.dp.toPx()
                        }

                        if (isSelected) {
                            drawCircle(
                                color = dotColor.copy(alpha = 0.24f),
                                radius = dotRadius + 5.5.dp.toPx(),
                                center = center,
                            )
                        }
                        drawCircle(
                            color = colors.paper,
                            radius = dotRadius + 1.4.dp.toPx(),
                            center = center,
                        )
                        drawCircle(
                            color = dotColor,
                            radius = dotRadius,
                            center = center,
                        )
                        if (isSelected) {
                            drawCircle(
                                color = colors.paper,
                                radius = 1.8.dp.toPx(),
                                center = center,
                            )
                        }

                        // ── Layer 9: Discovery markers (↑ / ↓) colored by Assessment ─────────
                        if (marker != null) {
                            val badgeY = max(7.dp.toPx(), center.y - 11.dp.toPx())
                            drawDiscoveryArrow(
                                center = Offset(center.x, badgeY),
                                direction = marker.direction,
                                color = assessmentColor(marker.assessment, colors),
                            )
                        }
                    }

                    // ── Inline Numeric "Avg ..." Pill Badge on Canvas ────────────────────────
                    if (avgY != null && avgBadgeText != null) {
                        val layout = textMeasurer.measure(text = avgBadgeText, style = avgLabelStyle)
                        val padH = 5.dp.toPx()
                        val padV = 2.dp.toPx()
                        val pillW = layout.size.width + padH * 2f
                        val pillH = layout.size.height + padV * 2f
                        val activeIdx = selectedIndex ?: lastPlottedIndex
                        val scrubInRightSide = totalDays > 1 && activeIdx >= (totalDays * 0.62f).toInt()
                        val pillX = if (scrubInRightSide) {
                            left + 4.dp.toPx()
                        } else {
                            max(left + 4.dp.toPx(), right - pillW - 4.dp.toPx())
                        }
                        val pillY = (avgY - pillH - 2.dp.toPx()).coerceIn(2.dp.toPx(), max(2.dp.toPx(), size.height - pillH - 2.dp.toPx()))
                        val pillCorner = CornerRadius(4.dp.toPx(), 4.dp.toPx())

                        drawRoundRect(
                            color = colors.paper.copy(alpha = 0.94f),
                            topLeft = Offset(pillX, pillY),
                            size = Size(pillW, pillH),
                            cornerRadius = pillCorner,
                        )
                        drawRoundRect(
                            color = colors.chart.copy(alpha = 0.60f),
                            topLeft = Offset(pillX, pillY),
                            size = Size(pillW, pillH),
                            cornerRadius = pillCorner,
                            style = Stroke(width = 0.85.dp.toPx()),
                        )
                        drawText(
                            textLayoutResult = layout,
                            topLeft = Offset(pillX + padH, pillY + padV),
                        )
                    }
                }
            }
        }

        // ── Footer row (resolved dates, coverage ratio, prominent Avg stat) ──────────────────
        val cov = bundle.coverage
        val covPct = (cov.coverageRatio * 100.0).roundToInt()
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${bundle.window.startDate} to ${bundle.window.endDate}",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${cov.observedDays}/${cov.eligibleDays}d ($covPct%) · Avg ${bundle.metric.formatValue(cov.observedDayMean)}",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink2,
                textAlign = TextAlign.End,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    if (allTimeOpen && allTimeSeries != null) {
        AllTimeGraphDialog(
            data = allTimeSeries,
            onDismiss = { allTimeOpen = false },
        )
    }
}

private fun DrawScope.drawDiscoveryArrow(
    center: Offset,
    direction: TrendDirection,
    color: Color,
) {
    val pillRadius = 6.dp.toPx()
    drawCircle(
        color = color.copy(alpha = 0.16f),
        radius = pillRadius,
        center = center,
    )
    val halfH = 3.2.dp.toPx()
    val arm = 2.2.dp.toPx()
    val strokeW = 1.4.dp.toPx()
    val tipY = if (direction == TrendDirection.UP) center.y - halfH else center.y + halfH
    val tailY = if (direction == TrendDirection.UP) center.y + halfH else center.y - halfH
    val armY = if (direction == TrendDirection.UP) tipY + arm else tipY - arm

    drawLine(
        color = color,
        start = Offset(center.x, tailY),
        end = Offset(center.x, tipY),
        strokeWidth = strokeW,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = color,
        start = Offset(center.x - arm, armY),
        end = Offset(center.x, tipY),
        strokeWidth = strokeW,
        cap = StrokeCap.Round,
    )
    drawLine(
        color = color,
        start = Offset(center.x + arm, armY),
        end = Offset(center.x, tipY),
        strokeWidth = strokeW,
        cap = StrokeCap.Round,
    )
}

@Composable
private fun AxisTickText(text: String) {
    Text(
        text = text,
        fontFamily = Obs.mono,
        fontSize = 9.sp,
        color = Obs.colors.muted,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun ScrubberReadout(
    metric: TrendMetric,
    day: BaselinePoint?,
    discovery: TrendDiscoveryMarker?,
    periodMean: Double?,
    avgBadgeText: String?,
    isPinned: Boolean,
    showDeviationMode: Boolean,
    hasAllTime: Boolean,
    onOpenAllTime: () -> Unit,
    onClearPin: () -> Unit,
) {
    val colors = Obs.colors
    val isNightSpec = Obs.isNightSpec
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (isNightSpec) colors.surfaceElevated else colors.rule.copy(alpha = 0.22f),
                RoundedCornerShape(6.dp),
            )
            .border(
                BorderStroke(
                    0.75.dp,
                    if (isPinned) colors.chart.copy(alpha = 0.55f) else colors.rule.copy(alpha = 0.55f),
                ),
                RoundedCornerShape(6.dp),
            )
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Text(
                    text = day?.date?.toString() ?: "n/a",
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                )
                if (avgBadgeText != null) {
                    val badgeShape = RoundedCornerShape(4.dp)
                    Text(
                        text = avgBadgeText,
                        modifier = Modifier
                            .clip(badgeShape)
                            .background(colors.chart.copy(alpha = 0.14f))
                            .border(BorderStroke(0.75.dp, colors.chart.copy(alpha = 0.45f)), badgeShape)
                            .padding(horizontal = 6.dp, vertical = 1.5.dp),
                        fontFamily = Obs.mono,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.chart,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                if (discovery != null) {
                    val accent = assessmentColor(discovery.assessment, colors)
                    Text(
                        text = "${discovery.direction.symbol} ${discovery.assessment.label.uppercase()}",
                        fontFamily = Obs.mono,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Medium,
                        color = accent,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (isPinned) {
                    Text(
                        text = "reset",
                        modifier = Modifier.clickable(onClick = onClearPin),
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = colors.link,
                    )
                } else {
                    Text(
                        text = if (showDeviationMode) "offset · drag" else "drag to scrub",
                        fontFamily = Obs.mono,
                        fontSize = 9.sp,
                        color = colors.muted,
                    )
                }
                if (hasAllTime) {
                    val pillShape = RoundedCornerShape(5.dp)
                    Text(
                        text = "↗ All time",
                        modifier = Modifier
                            .clip(pillShape)
                            .background(colors.paper)
                            .border(BorderStroke(0.8.dp, colors.rule), pillShape)
                            .clickable(role = Role.Button, onClick = onOpenAllTime)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                        fontFamily = Obs.mono,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.link,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        if (day == null) {
            Text(
                text = "No observations in window",
                fontFamily = Obs.mono,
                fontSize = 11.sp,
                color = colors.muted,
            )
        } else if (day.observed == null) {
            Text(
                text = "Missing day: no reading recorded (prior days n = ${day.sampleCount})",
                fontFamily = Obs.mono,
                fontSize = 11.sp,
                color = colors.muted,
            )
        } else {
            val deviation = if (day.baselineMedian != null) day.observed - day.baselineMedian else null
            val vsAvg = if (!showDeviationMode && periodMean != null) day.observed - periodMean else null
            val zLabel = when {
                day.zeroSpread -> "no spread"
                day.robustZ != null -> {
                    val sign = if (day.robustZ >= 0.0) "+" else ""
                    "$sign${"%.2f".format(day.robustZ)}z"
                }
                else -> "n/a"
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                Text(
                    text = metric.formatValue(day.observed),
                    fontFamily = Obs.mono,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                )
                val rightSummary = buildString {
                    if (vsAvg != null) {
                        append("vs Avg ")
                        append(metric.formatSignedDelta(vsAvg))
                        append(" · ")
                    }
                    append("14d base ")
                    append(metric.formatValue(day.baselineMedian))
                    if (deviation != null) {
                        append(" (")
                        append(metric.formatSignedDelta(deviation))
                        append(")")
                    }
                }
                Text(
                    text = rightSummary,
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = colors.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = "Shift z: $zLabel · prior 14d sample n = ${day.sampleCount}",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = colors.muted,
            )
        }
    }
}

/**
 * Compact Quiet Ink provenance legend distinguishing stored measurements, locally derived
 * analytics, and geometric guide curves.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProvenanceLegend(
    provenances: Set<DataProvenance>,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val ordered = DataProvenance.entries.filter { it in provenances }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, colors.rule, RoundedCornerShape(8.dp))
            .background(colors.paper, RoundedCornerShape(8.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ObsTag("data provenance")
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (item in ordered) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    ProvenanceGlyph(item)
                    Text(
                        text = item.label,
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = colors.ink2,
                    )
                }
            }
        }
        Text(
            text = "Solid dots are recorded days. The long dashed Avg line marks the window average, the faint dashed line and P25 to P75 band use only prior 14 days, and missing days stay blank.",
            fontFamily = Obs.prose,
            fontSize = 11.sp,
            color = colors.muted,
        )
    }
}

@Composable
private fun ProvenanceGlyph(provenance: DataProvenance) {
    val colors = Obs.colors
    when (provenance) {
        DataProvenance.MEASURED_STORED -> {
            Box(Modifier.size(7.dp).background(colors.ink, CircleShape))
        }
        DataProvenance.STORED_DERIVED -> {
            Box(
                Modifier
                    .size(8.dp)
                    .border(1.5.dp, colors.ink, CircleShape)
                    .padding(2.dp)
                    .background(colors.ink, CircleShape)
            )
        }
        DataProvenance.LOCALLY_DERIVED -> {
            Canvas(Modifier.width(12.dp).height(6.dp)) {
                drawLine(
                    color = colors.ink2,
                    start = Offset(0f, size.height / 2f),
                    end = Offset(size.width, size.height / 2f),
                    strokeWidth = 1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 3f)),
                )
            }
        }
        DataProvenance.MODEL_DERIVED -> {
            Text("◆", fontFamily = Obs.mono, fontSize = 9.sp, color = colors.chart)
        }
        DataProvenance.IMPUTED -> {
            Box(Modifier.size(7.dp).border(1.dp, colors.muted, RoundedCornerShape(1.dp)))
        }
        DataProvenance.GEOMETRIC_GUIDE -> {
            Canvas(Modifier.width(14.dp).height(8.dp)) {
                val p = Path().apply {
                    moveTo(0f, size.height * 0.75f)
                    cubicTo(
                        size.width * 0.35f, 0f,
                        size.width * 0.65f, size.height,
                        size.width, size.height * 0.25f,
                    )
                }
                drawPath(p, color = colors.ink.copy(alpha = 0.7f), style = Stroke(1.3.dp.toPx()))
            }
        }
    }
}

/**
 * Visual strip inspecting individual sleep sessions assigned to a single wake date [day]
 * alongside the currently active [SleepDailyReducer] policy. Tappable when [allTimeSeries]
 * is provided to expand into full-screen sleep history.
 */
@Composable
fun SleepSessionsBarView(
    nights: List<NightRow>,
    day: LocalDate,
    reducer: SleepDailyReducer,
    allTimeSeries: AllTimeSeriesData? = null,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    var allTimeOpen by remember { mutableStateOf(false) }
    val daySessions = remember(nights, day) {
        nights
            .filter { (wakeDayForNight(it) ?: parseStoredLocalDay(it.ymd)) == day }
            .sortedByDescending { it.inBedH ?: 0.0 }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .obsCard(padding = 12.dp)
            .let { base ->
                if (allTimeSeries != null) base.clickable { allTimeOpen = true } else base
            },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ObsTag("sleep sessions · $day")
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = reducer.label,
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = colors.ink2,
                )
                if (allTimeSeries != null) {
                    Text(
                        text = "↗ All time",
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.link,
                    )
                }
            }
        }

        if (daySessions.isEmpty()) {
            EmptyNote("No individual sleep sessions found for $day.")
        } else {
            val durations = daySessions.map { (it.inBedH ?: 0.0).coerceAtLeast(0.0) }
            val totalRaw = durations.sum()
            val maxDur = durations.maxOrNull() ?: 0.0

            Canvas(Modifier.fillMaxWidth().height(14.dp)) {
                if (totalRaw <= 0.0) {
                    drawRect(colors.rule, size = size)
                    return@Canvas
                }
                var x = 0f
                val gap = 2.dp.toPx()
                daySessions.forEachIndexed { idx, night ->
                    val dur = (night.inBedH ?: 0.0).coerceAtLeast(0.0)
                    val w = max(2f, (size.width * (dur / totalRaw)).toFloat() - if (idx < daySessions.lastIndex) gap else 0f)
                    val isMain = idx == 0 && dur >= maxDur
                    val included = reducer == SleepDailyReducer.OVERLAP_MERGED_SUM || isMain
                    val barColor = when {
                        isMain -> colors.deep
                        included -> colors.light
                        else -> colors.rule
                    }
                    drawRoundRect(
                        color = barColor,
                        topLeft = Offset(x, 0f),
                        size = Size(w, size.height),
                        cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                    )
                    x += w + gap
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                daySessions.forEachIndexed { idx, night ->
                    val isMain = idx == 0
                    val included = reducer == SleepDailyReducer.OVERLAP_MERGED_SUM || isMain
                    val timeSpan = if (night.start != null && night.end != null) {
                        "${night.start} to ${night.end}"
                    } else {
                        "session ${idx + 1}"
                    }
                    val role = if (isMain) "main" else "secondary"
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(7.dp)
                                    .background(
                                        color = when {
                                            isMain -> colors.deep
                                            included -> colors.light
                                            else -> colors.rule
                                        },
                                        shape = CircleShape,
                                    )
                            )
                            Text(
                                text = "$timeSpan ($role)",
                                fontFamily = Obs.mono,
                                fontSize = 11.sp,
                                color = if (included) colors.ink else colors.muted,
                            )
                        }
                        Text(
                            text = if (included) fmtHours(night.inBedH) else "${fmtHours(night.inBedH)} · excluded",
                            fontFamily = Obs.mono,
                            fontSize = 11.sp,
                            color = if (included) colors.ink2 else colors.muted,
                        )
                    }
                }
            }
        }
    }

    if (allTimeOpen && allTimeSeries != null) {
        AllTimeGraphDialog(
            data = allTimeSeries,
            onDismiss = { allTimeOpen = false },
        )
    }
}
