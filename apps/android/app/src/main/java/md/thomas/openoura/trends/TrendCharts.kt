package md.thomas.openoura.trends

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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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

/** Maps the decoupled 4-state [Assessment] scale to Quiet Ink semantic tones. */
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
 * Quiet Ink 10-layer evidence-bounded trend chart (Section 20.10):
 * 1. Persistent plot background (`colors.paper`) with crisp hairline border.
 * 2. Light horizontal guide lines (`colors.rule`) with US-unit numeric Y-axis ticks.
 * 3. Low-opacity `P25–P75` personal reference band split across missing-day gaps.
 * 4. Restrained dashed prior rolling baseline line split across missing-day gaps.
 * 5. Gap-preserving Catmull–Rom cubic Bézier curves via [buildCubicBezierSegments] +
 *    [splitContiguousRuns] using [normalizeY].
 * 6. Crisp solid circles for measured/observed days distinct from the geometric guide curve.
 * 7. Missing-date gap shading so absences stay visually honest (never fabricated as zero).
 * 8. Discovery markers (`↑` / `↓`) colored strictly by independent [Assessment].
 * 9. Interactive tap/drag scrubber showing date, raw US value, baseline median, signed deviation,
 *    `robust_z`, and prior sample count (`n`).
 * 10. Footer row showing resolved `[startDate → endDate]`, `observed/eligible days (coverage %)`,
 *     and observed-day mean.
 */
@Composable
fun LayeredTrendChart(
    bundle: TrendBundle,
    bezierIntensity: Float = 0.25f,
    showDeviationMode: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val density = LocalDensity.current
    val days = bundle.baselinePoints
    val discoveryByDay = remember(bundle.discoveries) {
        bundle.discoveries.associateBy { it.day }
    }
    val domain = remember(days, showDeviationMode) {
        computeChartDomain(days, showDeviationMode)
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
    var canvasWidthPx by remember { mutableFloatStateOf(0f) }

    val inspectedIndex = selectedIndex ?: lastPlottedIndex.takeIf { it >= 0 }
    val inspectedDay = inspectedIndex?.let { days.getOrNull(it) }

    Column(
        modifier = modifier.fillMaxWidth().obsCard(padding = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // ── Layer 9: Interactive Scrubber Readout Header ─────────────────────────────────────
        ScrubberReadout(
            metric = bundle.metric,
            day = inspectedDay,
            discovery = inspectedDay?.let { discoveryByDay[it.date] },
            isPinned = selectedIndex != null,
            showDeviationMode = showDeviationMode,
            onClearPin = { selectedIndex = null },
        )

        if (!domain.hasAnyPlottedValue) {
            EmptyNote(
                text = if (showDeviationMode) {
                    "Not enough prior history yet to compute signed deviations against the rolling baseline (requires ≥ 5 prior observed days)."
                } else {
                    "No valid ${bundle.metric.title.lowercase()} observations recorded in ${bundle.window.startDate} → ${bundle.window.endDate}."
                },
                modifier = Modifier.padding(vertical = 24.dp),
            )
        } else {
            // ── Layers 1–8: Axis + 10-Layer Compose Canvas ───────────────────────────────────
            val leftInsetPx = with(density) { 8.dp.toPx() }
            val topInsetPx = with(density) { 18.dp.toPx() }
            val bottomInsetPx = with(density) { 10.dp.toPx() }

            fun resolveScrubIndex(xPx: Float): Int {
                if (days.size <= 1 || canvasWidthPx <= 0f) return 0
                val rightPx = max(leftInsetPx + 1f, canvasWidthPx - leftInsetPx)
                val plotW = max(1f, rightPx - leftInsetPx)
                return (((xPx - leftInsetPx) / plotW) * (days.size - 1))
                    .roundToInt()
                    .coerceIn(0, days.size - 1)
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Layer 2 numeric Y-axis labels aligned with plot top / mid / bottom.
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
                        .onSizeChanged { canvasWidthPx = it.width.toFloat() }
                        .pointerInput(days.size, canvasWidthPx) {
                            detectTapGestures(onTap = { offset ->
                                selectedIndex = resolveScrubIndex(offset.x)
                            })
                        }
                        .pointerInput(days.size, canvasWidthPx) {
                            detectHorizontalDragGestures(
                                onDragStart = { offset ->
                                    selectedIndex = resolveScrubIndex(offset.x)
                                },
                                onHorizontalDrag = { change, _ ->
                                    selectedIndex = resolveScrubIndex(change.position.x)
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

                    // ── Layer 7 (underlay): Missing-date gap shading ─────────────────────────
                    // Drawn beneath guide lines and series so missing spans remain visually
                    // legible as honest absences without obscuring measured ink.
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

                    // ── Layer 3: Low-opacity P25–P75 personal reference band (gap-split) ─────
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
                    val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f), 0f)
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
                                color = colors.ink2.copy(alpha = 0.55f),
                                style = Stroke(
                                    width = 1.1.dp.toPx(),
                                    cap = StrokeCap.Round,
                                    pathEffect = dashEffect,
                                ),
                            )
                        } else if (run.size == 1) {
                            val item = run[0].second
                            val cx = xForIndex(item.first)
                            val cy = yForValue(item.second)
                            drawLine(
                                color = colors.ink2.copy(alpha = 0.55f),
                                start = Offset(cx - 4.dp.toPx(), cy),
                                end = Offset(cx + 4.dp.toPx(), cy),
                                strokeWidth = 1.1.dp.toPx(),
                            )
                        }
                    }

                    // ── Layer 5: Gap-preserving Catmull–Rom cubic Bézier curves ──────────────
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
                                    color = colors.ink.copy(alpha = 0.85f),
                                    style = Stroke(
                                        width = 1.5.dp.toPx(),
                                        cap = StrokeCap.Round,
                                        join = StrokeJoin.Round,
                                    ),
                                )
                            }
                        }
                    }

                    // ── Layer 9 (crosshair): Vertical scrub hairline on inspected day ────────
                    selectedIndex?.let { selIdx ->
                        val sx = xForIndex(selIdx)
                        drawLine(
                            color = colors.ink2.copy(alpha = 0.45f),
                            start = Offset(sx, top),
                            end = Offset(sx, bottom),
                            strokeWidth = 0.9.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                        )
                    }

                    // ── Layer 6: Crisp solid circles for measured/observed days ──────────────
                    days.forEachIndexed { idx, bp ->
                        val v = plottedValueOf(bp) ?: return@forEachIndexed
                        val center = Offset(xForIndex(idx), yForValue(v))
                        val isLatest = idx == lastPlottedIndex
                        val isSelected = idx == selectedIndex
                        val marker = discoveryByDay[bp.date]

                        val dotColor = when {
                            marker != null -> assessmentColor(marker.assessment, colors)
                            isSelected || isLatest -> colors.ink
                            else -> colors.ink.copy(alpha = 0.82f)
                        }
                        val dotRadius = when {
                            isSelected -> 4.8.dp.toPx()
                            isLatest -> 4.2.dp.toPx()
                            else -> 3.2.dp.toPx()
                        }

                        // Paper halo keeps observations crisp above the geometric guide line.
                        drawCircle(
                            color = colors.paper,
                            radius = dotRadius + 1.2.dp.toPx(),
                            center = center,
                        )
                        drawCircle(
                            color = dotColor,
                            radius = dotRadius,
                            center = center,
                        )

                        // ── Layer 8: Discovery markers (↑ / ↓) colored by Assessment ─────────
                        if (marker != null) {
                            val badgeY = max(7.dp.toPx(), center.y - 11.dp.toPx())
                            drawDiscoveryArrow(
                                center = Offset(center.x, badgeY),
                                direction = marker.direction,
                                color = assessmentColor(marker.assessment, colors),
                            )
                        }
                    }
                }
            }
        }

        // ── Layer 10: Footer row (resolved dates, coverage ratio, observed-day mean) ─────────
        val cov = bundle.coverage
        val covPct = (cov.coverageRatio * 100.0).roundToInt()
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "${bundle.window.startDate} → ${bundle.window.endDate}",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${cov.observedDays}/${cov.eligibleDays}d ($covPct%) · obs mean ${bundle.metric.formatValue(cov.observedDayMean)}",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = colors.ink2,
                textAlign = TextAlign.End,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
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
    isPinned: Boolean,
    showDeviationMode: Boolean,
    onClearPin: () -> Unit,
) {
    val colors = Obs.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.rule.copy(alpha = 0.22f), RoundedCornerShape(6.dp))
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
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = day?.date?.toString() ?: "—",
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                )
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
                    text = if (showDeviationMode) "deviation · tap/drag" else "latest · tap/drag",
                    fontFamily = Obs.mono,
                    fontSize = 9.sp,
                    color = colors.muted,
                )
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
                text = "Missing day — no observation recorded (prior n = ${day.sampleCount})",
                fontFamily = Obs.mono,
                fontSize = 11.sp,
                color = colors.muted,
            )
        } else {
            val deviation = if (day.baselineMedian != null) day.observed - day.baselineMedian else null
            val zLabel = when {
                day.zeroSpread -> "0-spread"
                day.robustZ != null -> {
                    val sign = if (day.robustZ >= 0.0) "+" else ""
                    "$sign${"%.2f".format(day.robustZ)}z"
                }
                else -> "—"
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
                Text(
                    text = "base ${metric.formatValue(day.baselineMedian)} · Δ ${metric.formatSignedDelta(deviation)}",
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = colors.ink2,
                )
            }
            Text(
                text = "robust z: $zLabel · prior samples n = ${day.sampleCount}",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = colors.muted,
            )
        }
    }
}

/**
 * Compact Quiet Ink provenance legend distinguishing stored measurements, locally derived
 * analytics, and geometric guide curves (Section 21.7).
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
            text = "Solid marks indicate stored/derived observations. Dashed baseline and P25–P75 band use strictly prior days; the Bézier curve is a geometric guide only.",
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
 * alongside the currently active [SleepDailyReducer] policy (Section 21.2).
 */
@Composable
fun SleepSessionsBarView(
    nights: List<NightRow>,
    day: LocalDate,
    reducer: SleepDailyReducer,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val daySessions = remember(nights, day) {
        nights
            .filter { (wakeDayForNight(it) ?: parseStoredLocalDay(it.ymd)) == day }
            .sortedByDescending { it.inBedH ?: 0.0 }
    }

    Column(
        modifier = modifier.fillMaxWidth().obsCard(padding = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ObsTag("sleep sessions · $day")
            Text(
                text = reducer.label,
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = colors.ink2,
            )
        }

        if (daySessions.isEmpty()) {
            EmptyNote("No individual sleep sessions found for $day.")
        } else {
            val durations = daySessions.map { (it.inBedH ?: 0.0).coerceAtLeast(0.0) }
            val totalRaw = durations.sum()
            val maxDur = durations.maxOrNull() ?: 0.0

            // Proportional horizontal session strip.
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
                        "${night.start}–${night.end}"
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
}
