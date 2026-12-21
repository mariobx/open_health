package md.thomas.openoura.cards.rhythm

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.ui.EmptyNote
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsColors
import md.thomas.openoura.ui.fmt
import md.thomas.openoura.ui.monotonePath
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Quiet Ink dependency-free Jetpack Compose `Canvas` visualisations for the Rhythm domain.
 * Every chart keeps paper-and-ink restraint (`Obs.colors`, `Obs.mono`, `Obs.prose`), handles
 * sparse/partial clocks honestly without fabricating zeros, and displays US Imperial units.
 */

// ── Shared Quiet Ink Plot Helpers ────────────────────────────────────────────────────────────

private fun DrawScope.drawRhythmPlotBox(colors: ObsColors) {
    val r = CornerRadius(6.dp.toPx(), 6.dp.toPx())
    drawRoundRect(color = colors.paper, topLeft = Offset.Zero, size = size, cornerRadius = r)
    drawRoundRect(
        color = colors.rule.copy(alpha = 0.65f),
        topLeft = Offset.Zero,
        size = size,
        cornerRadius = r,
        style = Stroke(width = 0.75.dp.toPx()),
    )
}

private fun DrawScope.drawHorizontalGuides(
    left: Float,
    right: Float,
    top: Float,
    bottom: Float,
    color: Color,
    fractions: List<Float> = listOf(0f, 0.5f, 1f),
) {
    val h = bottom - top
    for (f in fractions) {
        val y = top + h * f
        drawLine(
            color = color.copy(alpha = 0.45f),
            start = Offset(left, y),
            end = Offset(right, y),
            strokeWidth = 0.7.dp.toPx(),
        )
    }
}

@Composable
private fun AxisTick(text: String, modifier: Modifier = Modifier, align: TextAlign = TextAlign.End) {
    Text(
        text = text,
        modifier = modifier,
        fontFamily = Obs.mono,
        fontSize = 9.sp,
        color = Obs.colors.muted,
        textAlign = align,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun ClockLegendDot(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(Modifier.size(7.dp).background(color, CircleShape))
        Text(
            text = label,
            fontFamily = Obs.mono,
            fontSize = 9.sp,
            color = Obs.colors.ink2,
            maxLines = 1,
        )
    }
}

@Composable
private fun ClockHourTicksRow(startPaddingDp: Int = 36) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = startPaddingDp.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        for (tick in listOf("00", "06", "12", "18", "24")) {
            AxisTick(tick, align = TextAlign.Center)
        }
    }
}

private fun <T> splitContiguousRuns(items: List<T>, present: (T) -> Boolean): List<List<T>> {
    val runs = ArrayList<List<T>>()
    var current = ArrayList<T>()
    for (item in items) {
        if (present(item)) {
            current.add(item)
        } else if (current.isNotEmpty()) {
            runs.add(current)
            current = ArrayList()
        }
    }
    if (current.isNotEmpty()) runs.add(current)
    return runs
}

// ── 1. 24-Hour Skin Temperature Clock Chart (°F, Kräuchi 2007) ──────────────────────────────

@Composable
fun CircadianTempClockChart(
    profile: CircadianTempProfile,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val populated = profile.buckets.filter { it.medianF != null }
    if (populated.size < 2) {
        EmptyNote("Waiting for more clock hours of skin temperature.", modifier)
        return
    }

    val avgTempF = populated.mapNotNull { it.medianF }.average()
    val allVals = populated.flatMap { listOfNotNull(it.p25F, it.medianF, it.p75F) }
    val rawMin = allVals.min()
    val rawMax = allVals.max()
    val span = max(rawMax - rawMin, 1.2)
    val domLo = rawMin - span * 0.14
    val domHi = rawMax + span * 0.14
    val domMid = (domLo + domHi) / 2.0

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ClockLegendDot(colors.ink, "median °F")
            ClockLegendDot(colors.deep.copy(alpha = 0.45f), "night 20 to 06h")
            if (avgTempF.isFinite()) {
                ClockLegendDot(colors.muted, "Avg ${"%.1f".format(avgTempF)}°F")
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(40.dp)
                    .height(128.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("%.1f°".format(domHi))
                AxisTick("%.1f°".format(domMid))
                AxisTick("%.1f°".format(domLo))
            }

            Canvas(Modifier.weight(1f).height(128.dp)) {
                drawRhythmPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                fun xHour(h: Float): Float = left + plotW * (h / 23f).coerceIn(0f, 1f)
                fun yTemp(tf: Double): Float {
                    val frac = ((tf - domLo) / max(domHi - domLo, 1e-6)).coerceIn(0.0, 1.0)
                    return bottom - (plotH * frac).toFloat()
                }

                // Subtle night/evening shading (00..06 and 20..23) where distal vasodilation occurs.
                drawRect(
                    color = colors.deep.copy(alpha = 0.06f),
                    topLeft = Offset(left, top),
                    size = Size(xHour(6f) - left, plotH),
                )
                drawRect(
                    color = colors.deep.copy(alpha = 0.06f),
                    topLeft = Offset(xHour(20f), top),
                    size = Size(right - xHour(20f), plotH),
                )

                drawHorizontalGuides(left, right, top, bottom, colors.rule)
                if (avgTempF.isFinite() && avgTempF in domLo..domHi) {
                    val yAvg = yTemp(avgTempF)
                    drawLine(
                        color = colors.ink2.copy(alpha = 0.62f),
                        start = Offset(left, yAvg),
                        end = Offset(right, yAvg),
                        strokeWidth = 0.95.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                    )
                }

                val runs = splitContiguousRuns(profile.buckets) { it.medianF != null }
                for (run in runs) {
                    if (run.size >= 2) {
                        val band = Path().apply {
                            val first = run.first()
                            moveTo(xHour(first.hour.toFloat()), yTemp(first.p75F ?: first.medianF!!))
                            for (i in 1 until run.size) {
                                val b = run[i]
                                lineTo(xHour(b.hour.toFloat()), yTemp(b.p75F ?: b.medianF!!))
                            }
                            for (i in run.size - 1 downTo 0) {
                                val b = run[i]
                                lineTo(xHour(b.hour.toFloat()), yTemp(b.p25F ?: b.medianF!!))
                            }
                            close()
                        }
                        drawPath(band, colors.chart.copy(alpha = 0.16f))

                        val pts = run.map { Offset(xHour(it.hour.toFloat()), yTemp(it.medianF!!)) }
                        val curve = monotonePath(pts)
                        drawPath(
                            curve,
                            colors.ink.copy(alpha = 0.88f),
                            style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                    }
                    for (b in run) {
                        val cx = xHour(b.hour.toFloat())
                        val cy = yTemp(b.medianF!!)
                        val isPeak = b.hour == profile.peakHour
                        val isTrough = b.hour == profile.troughHour
                        val dotColor = when {
                            isPeak -> colors.bad
                            isTrough -> colors.deep
                            else -> colors.ink
                        }
                        val radius = if (isPeak || isTrough) 3.2.dp.toPx() else 2.0.dp.toPx()
                        if (isPeak || isTrough) {
                            drawCircle(color = colors.paper, radius = radius + 1.2.dp.toPx(), center = Offset(cx, cy))
                        }
                        drawCircle(color = dotColor, radius = radius, center = Offset(cx, cy))
                    }
                }
            }
        }

        ClockHourTicksRow(startPaddingDp = 40)
    }
}

// ── 2. Heart Rate 24-Hour Cosinor Chart (Refinetti 2007 + Bowman 2021) ──────────────────────

@Composable
fun HrCosinorChart(
    summary: HrCosinorSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val fit = summary.fit
    if (fit == null) {
        EmptyNote("Need at least 18 clock hours of heart rate across the day.", modifier)
        return
    }

    val obsValues = summary.observedHourlyBpm.filterNotNull()
    val allVals = obsValues + listOf(fit.mesor + fit.amplitude, fit.mesor - fit.amplitude)
    val rawMin = allVals.min()
    val rawMax = allVals.max()
    val span = max(rawMax - rawMin, 8.0)
    val domLo = max(30.0, rawMin - span * 0.14)
    val domHi = rawMax + span * 0.14
    val domMid = (domLo + domHi) / 2.0

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ClockLegendDot(colors.ink, "fitted wave")
            ClockLegendDot(colors.muted, "Avg ${fit.mesor.roundToInt()} bpm")
            ClockLegendDot(colors.bad, "peak")
            ClockLegendDot(colors.deep, "low")
            if (summary.activityAcrophaseHour != null) {
                ClockLegendDot(colors.good, "activity peak")
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(36.dp)
                    .height(132.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("${domHi.roundToInt()}")
                AxisTick("${domMid.roundToInt()}")
                AxisTick("${domLo.roundToInt()}")
            }

            Canvas(Modifier.weight(1f).height(132.dp)) {
                drawRhythmPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                drawHorizontalGuides(left, right, top, bottom, colors.rule)

                fun xHour(h: Double): Float = left + plotW * (h / 24.0).toFloat().coerceIn(0f, 1f)
                fun yBpm(bpm: Double): Float {
                    val frac = ((bpm - domLo) / max(domHi - domLo, 1e-6)).coerceIn(0.0, 1.0)
                    return bottom - (plotH * frac).toFloat()
                }

                // Dashed MESOR midline
                val yMesor = yBpm(fit.mesor)
                drawLine(
                    color = colors.muted.copy(alpha = 0.65f),
                    start = Offset(left, yMesor),
                    end = Offset(right, yMesor),
                    strokeWidth = 0.9.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                )

                // Optional activity acrophase reference line
                summary.activityAcrophaseHour?.let { actH ->
                    val ax = xHour(actH)
                    drawLine(
                        color = colors.good.copy(alpha = 0.60f),
                        start = Offset(ax, top),
                        end = Offset(ax, bottom),
                        strokeWidth = 1.1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3f)),
                    )
                }

                // Observed hourly HR stems and dots
                summary.observedHourlyBpm.forEachIndexed { h, bpm ->
                    if (bpm != null) {
                        val cx = xHour(h.toDouble())
                        val cy = yBpm(bpm)
                        drawLine(
                            color = colors.chart.copy(alpha = 0.30f),
                            start = Offset(cx, yMesor),
                            end = Offset(cx, cy),
                            strokeWidth = 2.0.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                        drawCircle(color = colors.chart.copy(alpha = 0.85f), radius = 2.2.dp.toPx(), center = Offset(cx, cy))
                    }
                }

                // Fitted smooth 24h cosine curve
                val curve = Path()
                val steps = 96
                for (k in 0..steps) {
                    val t = 24.0 * k / steps
                    val y = fit.mesor + fit.amplitude * cos(OMEGA_24H * (t - fit.acrophaseHour))
                    val px = xHour(t)
                    val py = yBpm(y)
                    if (k == 0) curve.moveTo(px, py) else curve.lineTo(px, py)
                }
                drawPath(
                    curve,
                    colors.ink.copy(alpha = 0.92f),
                    style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )

                // Cardiac acrophase (peak) marker
                val peakX = xHour(fit.acrophaseHour)
                val peakY = yBpm(fit.mesor + fit.amplitude)
                drawCircle(color = colors.paper, radius = 4.6.dp.toPx(), center = Offset(peakX, peakY))
                drawCircle(color = colors.bad, radius = 3.2.dp.toPx(), center = Offset(peakX, peakY))

                // Cardiac nadir (trough) marker
                summary.nadirHour?.let { nH ->
                    val nadirX = xHour(nH)
                    val nadirY = yBpm(fit.mesor - fit.amplitude)
                    drawCircle(color = colors.paper, radius = 4.6.dp.toPx(), center = Offset(nadirX, nadirY))
                    drawCircle(color = colors.deep, radius = 3.2.dp.toPx(), center = Offset(nadirX, nadirY))
                }
            }
        }

        ClockHourTicksRow(startPaddingDp = 36)
    }
}

// ── 3. Biphasic 24h + 12h Harmonic Rhythm Chart (Cornelissen 2014 + Monk 2005) ──────────────

@Composable
fun BiphasicHarmonicChart(
    summary: BiphasicHarmonicSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    if (summary.observedHourly.size != 24 || summary.fittedCombinedCurve96.isEmpty()) {
        EmptyNote("Need at least 3 full activity days for a 12 hour rhythm fit.", modifier)
        return
    }

    val allVals = summary.observedHourly + summary.fitted24Curve96 + summary.fittedCombinedCurve96
    val yMin = min(0.0, allVals.min())
    val yMax = max(allVals.max() * 1.14, 0.5)
    val ySpan = max(yMax - yMin, 0.5)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ClockLegendDot(colors.ink, "24h + 12h fit")
            ClockLegendDot(colors.muted, "24h only")
            summary.mesor?.let { avgM ->
                ClockLegendDot(colors.good, "Avg ${"%.2f".format(avgM)} MET")
            }
            if (summary.middayDipHour != null) {
                ClockLegendDot(colors.bad, "midday dip")
            }
        }

        Canvas(Modifier.fillMaxWidth().height(132.dp)) {
            drawRhythmPlotBox(colors)
            val padX = 8.dp.toPx()
            val padY = 10.dp.toPx()
            val left = padX
            val right = max(left + 1f, size.width - padX)
            val top = padY
            val bottom = max(top + 1f, size.height - padY)
            val plotW = right - left
            val plotH = bottom - top

            drawHorizontalGuides(left, right, top, bottom, colors.rule)

            fun xHour(h: Double): Float = left + plotW * (h / 24.0).toFloat().coerceIn(0f, 1f)
            fun yVal(v: Double): Float {
                val frac = ((v - yMin) / ySpan).coerceIn(0.0, 1.0)
                return bottom - (plotH * frac).toFloat()
            }

            summary.mesor?.let { avgM ->
                if (avgM in yMin..yMax) {
                    val yAvg = yVal(avgM)
                    drawLine(
                        color = colors.good.copy(alpha = 0.55f),
                        start = Offset(left, yAvg),
                        end = Offset(right, yAvg),
                        strokeWidth = 0.9.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)),
                    )
                }
            }

            // Observed hourly MET bars
            val slotW = plotW / 24f
            val barW = max(2f, slotW * 0.56f)
            val zeroY = yVal(0.0)
            for (h in 0 until 24) {
                val topY = yVal(summary.observedHourly[h])
                val x0 = left + h * slotW + (slotW - barW) / 2f
                drawRect(
                    color = colors.chart.copy(alpha = 0.22f),
                    topLeft = Offset(x0, min(topY, zeroY)),
                    size = Size(barW, max(1f, abs(zeroY - topY))),
                )
            }

            // 24h-only dashed baseline cosine
            val path24 = Path()
            summary.fitted24Curve96.forEachIndexed { idx, v ->
                val px = xHour(idx * 0.25)
                val py = yVal(v)
                if (idx == 0) path24.moveTo(px, py) else path24.lineTo(px, py)
            }
            drawPath(
                path24,
                colors.muted.copy(alpha = 0.72f),
                style = Stroke(1.2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f))),
            )

            // Combined 24h + 12h solid curve
            val pathComb = Path()
            summary.fittedCombinedCurve96.forEachIndexed { idx, v ->
                val px = xHour(idx * 0.25)
                val py = yVal(v)
                if (idx == 0) pathComb.moveTo(px, py) else pathComb.lineTo(px, py)
            }
            drawPath(
                pathComb,
                colors.ink.copy(alpha = 0.92f),
                style = Stroke(1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )

            // Midday dip callout pin when detected
            summary.middayDipHour?.let { dipH ->
                val dipIdx = (dipH * 4.0).roundToInt().coerceIn(0, summary.fittedCombinedCurve96.lastIndex)
                val dx = xHour(dipH)
                val dy = yVal(summary.fittedCombinedCurve96[dipIdx])
                drawLine(
                    color = colors.bad.copy(alpha = 0.70f),
                    start = Offset(dx, dy),
                    end = Offset(dx, bottom),
                    strokeWidth = 1.1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3f)),
                )
                drawCircle(color = colors.paper, radius = 4.5.dp.toPx(), center = Offset(dx, dy))
                drawCircle(color = colors.bad, radius = 3.1.dp.toPx(), center = Offset(dx, dy))
            }
        }

        ClockHourTicksRow(startPaddingDp = 0)
    }
}

// ── 4. Circadian Phase Alignment 24-Hour Polar Dial ─────────────────────────────────────────

@Composable
fun CircadianPhaseDialChart(
    phase: PhaseAlignmentSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    if (phase.sleepMidpointHour == null || phase.activityAcrophaseHour == null) {
        EmptyNote("Waiting for sleep timing and activity peak data.", modifier)
        return
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ClockLegendDot(colors.deep, "sleep mid")
            ClockLegendDot(colors.good, "activity peak")
            if (phase.l5MidpointHour != null) ClockLegendDot(colors.light, "L5 rest")
            if (phase.hrNadirHour != null) ClockLegendDot(colors.bad, "HR nadir")
        }

        Box(
            modifier = Modifier.size(216.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(180.dp)) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val outerR = min(cx, cy) - 10.dp.toPx()
                val innerR = outerR - 14.dp.toPx()

                // 00:00 at 12 o'clock (-90 deg), clockwise 15 deg per hour.
                fun angleRad(hour: Double): Double = ((hour / 24.0) * 2.0 * PI) - (PI / 2.0)
                fun pointAt(hour: Double, radius: Float): Offset {
                    val a = angleRad(hour)
                    return Offset(cx + (radius * cos(a)).toFloat(), cy + (radius * sin(a)).toFloat())
                }

                // Dial ring & 24 hour ticks
                drawCircle(
                    color = colors.rule,
                    radius = outerR,
                    center = Offset(cx, cy),
                    style = Stroke(width = 1.2.dp.toPx()),
                )
                drawCircle(
                    color = colors.rule.copy(alpha = 0.45f),
                    radius = innerR,
                    center = Offset(cx, cy),
                    style = Stroke(width = 0.8.dp.toPx()),
                )

                for (h in 0 until 24) {
                    val isCardinal = h % 6 == 0
                    val tickInner = if (isCardinal) outerR - 8.dp.toPx() else outerR - 4.dp.toPx()
                    drawLine(
                        color = if (isCardinal) colors.ink2 else colors.rule,
                        start = pointAt(h.toDouble(), tickInner),
                        end = pointAt(h.toDouble(), outerR),
                        strokeWidth = if (isCardinal) 1.3.dp.toPx() else 0.7.dp.toPx(),
                    )
                }

                // Typical sleep window arc on the dial track
                val onset = phase.sleepOnsetHour
                val offset = phase.sleepOffsetHour
                if (onset != null && offset != null) {
                    val startDeg = ((onset / 24.0) * 360.0 - 90.0).toFloat()
                    val sweepDeg = (forwardClockDiffHours(onset, offset) / 24.0 * 360.0).toFloat()
                    val trackR = (outerR + innerR) / 2f
                    drawArc(
                        color = colors.deep.copy(alpha = 0.22f),
                        startAngle = startDeg,
                        sweepAngle = sweepDeg,
                        useCenter = false,
                        topLeft = Offset(cx - trackR, cy - trackR),
                        size = Size(trackR * 2f, trackR * 2f),
                        style = Stroke(width = 11.dp.toPx(), cap = StrokeCap.Round),
                    )
                }

                // Phase-angle chord from sleep midpoint to activity acrophase
                val sleepPt = pointAt(phase.sleepMidpointHour, outerR)
                val actPt = pointAt(phase.activityAcrophaseHour, outerR)
                drawLine(
                    color = colors.ink2.copy(alpha = 0.40f),
                    start = Offset(cx, cy),
                    end = sleepPt,
                    strokeWidth = 1.4.dp.toPx(),
                )
                drawLine(
                    color = colors.good.copy(alpha = 0.75f),
                    start = Offset(cx, cy),
                    end = actPt,
                    strokeWidth = 1.6.dp.toPx(),
                )

                // L5 center marker (inner ring)
                phase.l5MidpointHour?.let { l5H ->
                    val p = pointAt(l5H, innerR)
                    drawCircle(color = colors.paper, radius = 4.6.dp.toPx(), center = p)
                    drawCircle(color = colors.light, radius = 3.2.dp.toPx(), center = p)
                }

                // HR nadir marker (inner ring)
                phase.hrNadirHour?.let { hrH ->
                    val p = pointAt(hrH, innerR - 8.dp.toPx())
                    drawLine(
                        color = colors.bad.copy(alpha = 0.45f),
                        start = Offset(cx, cy),
                        end = p,
                        strokeWidth = 1.0.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3f)),
                    )
                    drawCircle(color = colors.paper, radius = 4.2.dp.toPx(), center = p)
                    drawCircle(color = colors.bad, radius = 2.9.dp.toPx(), center = p)
                }

                // Primary markers: sleep midpoint & activity acrophase
                drawCircle(color = colors.paper, radius = 5.4.dp.toPx(), center = sleepPt)
                drawCircle(color = colors.deep, radius = 3.8.dp.toPx(), center = sleepPt)

                drawCircle(color = colors.paper, radius = 5.4.dp.toPx(), center = actPt)
                drawCircle(color = colors.good, radius = 3.8.dp.toPx(), center = actPt)

                drawCircle(color = colors.ink, radius = 2.4.dp.toPx(), center = Offset(cx, cy))
            }

            // Cardinal clock labels around the dial
            Text("00", Modifier.align(Alignment.TopCenter), fontFamily = Obs.mono, fontSize = 10.sp, color = colors.muted)
            Text("12", Modifier.align(Alignment.BottomCenter), fontFamily = Obs.mono, fontSize = 10.sp, color = colors.muted)
            Text("18", Modifier.align(Alignment.CenterStart), fontFamily = Obs.mono, fontSize = 10.sp, color = colors.muted)
            Text("06", Modifier.align(Alignment.CenterEnd), fontFamily = Obs.mono, fontSize = 10.sp, color = colors.muted)

            // Center phase-angle readout
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "${fmt(phase.sleepToActivityAngleH, 1).replace('\u2014'.toString(), "n/a")}h",
                    fontFamily = Obs.mono,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                )
                Text(
                    text = phase.alignmentLabel?.uppercase() ?: "PHASE",
                    fontFamily = Obs.mono,
                    fontSize = 8.sp,
                    letterSpacing = 0.8.sp,
                    color = if (phase.alignmentLabel == "aligned") colors.good else colors.muted,
                )
            }
        }
    }
}

// ── 5. Nonparametric M10 / L5 Relative Amplitude Chart (Van Someren 1999) ───────────────────

@Composable
fun NpcraM10L5Chart(
    npcra: NpcraAmplitudeSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val bins = npcra.meanProfile96
    if (bins.size != BINS_15MIN_PER_DAY) {
        EmptyNote("Need at least 3 full 24h activity profiles.", modifier)
        return
    }

    val yMax = max(bins.max() * 1.15, 1.5)
    val m10Start = npcra.m10StartBin ?: 0
    val l5Start = npcra.l5StartBin ?: 0

    fun inCircularWindow(idx: Int, start: Int, len: Int): Boolean {
        val offset = (idx - start + BINS_15MIN_PER_DAY) % BINS_15MIN_PER_DAY
        return offset < len
    }

    val avgBinMet = bins.average()
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ClockLegendDot(colors.good, "M10 active 10h")
            ClockLegendDot(colors.deep, "L5 quiet 5h")
            if (avgBinMet.isFinite()) {
                ClockLegendDot(colors.muted, "Avg ${"%.2f".format(avgBinMet)} MET")
            }
        }

        Canvas(Modifier.fillMaxWidth().height(124.dp)) {
            drawRhythmPlotBox(colors)
            val padX = 8.dp.toPx()
            val padY = 10.dp.toPx()
            val left = padX
            val right = max(left + 1f, size.width - padX)
            val top = padY
            val bottom = max(top + 1f, size.height - padY)
            val plotW = right - left
            val plotH = bottom - top

            drawHorizontalGuides(left, right, top, bottom, colors.rule)

            val binW = plotW / BINS_15MIN_PER_DAY.toFloat()

            // Background band highlighting M10 (active 10h) and L5 (quietest 5h), wrapping across midnight.
            for (i in 0 until BINS_15MIN_PER_DAY) {
                val x = left + i * binW
                val inM10 = inCircularWindow(i, m10Start, 40)
                val inL5 = inCircularWindow(i, l5Start, 20)
                if (inM10) {
                    drawRect(colors.good.copy(alpha = 0.13f), Offset(x, top), Size(binW + 0.5f, plotH))
                } else if (inL5) {
                    drawRect(colors.deep.copy(alpha = 0.14f), Offset(x, top), Size(binW + 0.5f, plotH))
                }
            }

            // 96 activity bars colored by window membership
            for (i in 0 until BINS_15MIN_PER_DAY) {
                val v = bins[i]
                val frac = (v / yMax).coerceIn(0.0, 1.0)
                val barH = max(1.5f, (plotH * frac).toFloat())
                val x = left + i * binW
                val barColor = when {
                    inCircularWindow(i, m10Start, 40) -> colors.good.copy(alpha = 0.85f)
                    inCircularWindow(i, l5Start, 20) -> colors.deep.copy(alpha = 0.82f)
                    else -> colors.chart.copy(alpha = 0.50f)
                }
                drawRect(
                    color = barColor,
                    topLeft = Offset(x, bottom - barH),
                    size = Size(max(1.2f, binW * 0.78f), barH),
                )
            }
            if (avgBinMet.isFinite() && avgBinMet > 0.0 && avgBinMet < yMax * 0.98) {
                val yAvg = bottom - (plotH * (avgBinMet / yMax).coerceIn(0.0, 1.0)).toFloat()
                drawLine(
                    color = colors.ink2.copy(alpha = 0.65f),
                    start = Offset(left, yAvg),
                    end = Offset(right, yAvg),
                    strokeWidth = 0.95.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                )
            }
        }

        ClockHourTicksRow(startPaddingDp = 0)
    }
}

// ── 6. IS / IV Dual Normative Gauge + 4-Block Transition Breakdown (Van Someren 1999) ───────

@Composable
fun IsIvGaugeChart(
    summary: StabilityFragmentationSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val isVal = summary.interdailyStability
    val ivVal = summary.intradailyVariability

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Track 1: Interdaily Stability IS (0.0 .. 1.0, higher = steadier coupling)
        GaugeTrackRow(
            title = "Interdaily stability (IS)",
            valueText = isVal?.let { "${fmt(it, 2).replace('\u2014'.toString(), "n/a")} · ${summary.stabilityLabel}" } ?: "n/a",
            value = isVal,
            minVal = 0.0,
            maxVal = 1.0,
            goodStart = 0.60,
            goodEnd = 1.0,
            warnStart = 0.0,
            warnEnd = 0.45,
            ticks = listOf("0.0", "0.45", "0.60", "1.0"),
            accent = when (summary.stabilityLabel) {
                "high" -> colors.good
                "low" -> colors.bad
                else -> colors.ink
            },
        )

        // Track 2: Intradaily Variability IV (0.0 .. 2.0, lower = smoother rest and activity)
        GaugeTrackRow(
            title = "Intradaily variability (IV)",
            valueText = ivVal?.let { "${fmt(it, 2).replace('\u2014'.toString(), "n/a")} · ${summary.fragmentationLabel}" } ?: "n/a",
            value = ivVal,
            minVal = 0.0,
            maxVal = 2.0,
            goodStart = 0.0,
            goodEnd = 0.70,
            warnStart = 1.10,
            warnEnd = 2.0,
            ticks = listOf("0.0", "0.70", "1.10", "2.0"),
            accent = when (summary.fragmentationLabel) {
                "smooth" -> colors.good
                "fragmented" -> colors.bad
                else -> colors.ink
            },
        )

        // 4-block transition share strip showing which 6-hour period has the sharpest transitions
        if (summary.blockTransitions.isNotEmpty()) {
            val maxStep = max(summary.blockTransitions.maxOf { it.meanHourlyStepMet }, 1e-6)
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    text = "ACTIVITY CHANGES BY 6H BLOCK",
                    fontFamily = Obs.mono,
                    fontSize = 9.sp,
                    letterSpacing = 0.8.sp,
                    color = colors.muted,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (block in summary.blockTransitions) {
                        val isPeak = block.label == summary.highestSwitchBlock
                        val frac = (block.meanHourlyStepMet / maxStep).toFloat().coerceIn(0.08f, 1f)
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Canvas(Modifier.fillMaxWidth().height(6.dp)) {
                                val r = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                                drawRoundRect(colors.rule.copy(alpha = 0.45f), Offset.Zero, size, r)
                                drawRoundRect(
                                    color = if (isPeak) colors.ink else colors.chart.copy(alpha = 0.65f),
                                    topLeft = Offset.Zero,
                                    size = Size(size.width * frac, size.height),
                                    cornerRadius = r,
                                )
                            }
                            Text(
                                text = "${block.label} ${"%.0f".format(block.sharePct)}%",
                                fontFamily = Obs.mono,
                                fontSize = 9.sp,
                                color = if (isPeak) colors.ink else colors.muted,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GaugeTrackRow(
    title: String,
    valueText: String,
    value: Double?,
    minVal: Double,
    maxVal: Double,
    goodStart: Double,
    goodEnd: Double,
    warnStart: Double,
    warnEnd: Double,
    ticks: List<String>,
    accent: Color,
) {
    val colors = Obs.colors
    val span = max(maxVal - minVal, 1e-6)

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, fontFamily = Obs.prose, fontSize = 11.sp, color = colors.ink2)
            Text(valueText, fontFamily = Obs.mono, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = accent)
        }
        Canvas(Modifier.fillMaxWidth().height(20.dp)) {
            val inset = 4.dp.toPx()
            val barW = max(1f, size.width - inset * 2f)
            val barH = 10.dp.toPx()
            val barTop = (size.height - barH) / 2f
            val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())

            fun xOf(v: Double): Float = inset + barW * ((v - minVal) / span).toFloat().coerceIn(0f, 1f)

            drawRoundRect(colors.rule.copy(alpha = 0.55f), Offset(inset, barTop), Size(barW, barH), corner)
            drawRect(
                color = colors.good.copy(alpha = 0.24f),
                topLeft = Offset(xOf(goodStart), barTop),
                size = Size(max(0f, xOf(goodEnd) - xOf(goodStart)), barH),
            )
            drawRect(
                color = colors.bad.copy(alpha = 0.18f),
                topLeft = Offset(xOf(warnStart), barTop),
                size = Size(max(0f, xOf(warnEnd) - xOf(warnStart)), barH),
            )

            value?.takeIf { it.isFinite() }?.let { v ->
                val mx = xOf(v)
                drawLine(
                    color = accent,
                    start = Offset(mx, barTop - 3.dp.toPx()),
                    end = Offset(mx, barTop + barH + 3.dp.toPx()),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                drawCircle(colors.paper, 4.4.dp.toPx(), Offset(mx, barTop + barH / 2f))
                drawCircle(accent, 3.1.dp.toPx(), Offset(mx, barTop + barH / 2f))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (t in ticks) {
                AxisTick(t, align = TextAlign.Center)
            }
        }
    }
}

// ── 7. Daily Peak Activity Timing & Circular Drift Chart (Batschelet 1981) ──────────────────

@Composable
fun DailyPeakDriftChart(
    drift: DailyPeakDriftSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val recent = drift.points.takeLast(21)
    val meanH = drift.circularMeanHour
    if (recent.isEmpty() || meanH == null) {
        EmptyNote("Need at least 4 full activity days to track peak timing drift.", modifier)
        return
    }

    // Center y-axis on the circular mean using signed offsets so cross-midnight peaks never wrap wildly.
    val offsetsH = recent.map { signedCircularDiffHours(meanH, it.acrophaseHour) }
    val sdH = drift.circularSdHours ?: 0.0
    val maxDev = max(max(offsetsH.maxOf { abs(it) }, sdH), 1.5)
    val domHalf = min(12.0, maxDev * 1.25)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(42.dp)
                    .height(126.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick(formatClockHm(meanH + domHalf))
                AxisTick(formatClockHm(meanH))
                AxisTick(formatClockHm(meanH - domHalf))
            }

            Canvas(Modifier.weight(1f).height(126.dp)) {
                drawRhythmPlotBox(colors)
                val padX = 10.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                fun xFor(idx: Int): Float =
                    if (recent.size == 1) left + plotW / 2f
                    else left + plotW * idx.toFloat() / (recent.size - 1).toFloat()

                fun yOffset(offH: Double): Float {
                    val norm = ((offH + domHalf) / (2.0 * domHalf)).coerceIn(0.0, 1.0)
                    return bottom - (plotH * norm).toFloat()
                }

                // Shaded +/- 1 circular SD corridor
                if (sdH > 0.02) {
                    val yTopSd = yOffset(sdH)
                    val yBotSd = yOffset(-sdH)
                    drawRect(
                        color = colors.good.copy(alpha = 0.12f),
                        topLeft = Offset(left, min(yTopSd, yBotSd)),
                        size = Size(plotW, abs(yBotSd - yTopSd)),
                    )
                }

                // Dashed circular mean clock line
                val yMean = yOffset(0.0)
                drawLine(
                    color = colors.ink2.copy(alpha = 0.55f),
                    start = Offset(left, yMean),
                    end = Offset(right, yMean),
                    strokeWidth = 1.0.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                )

                val pts = offsetsH.mapIndexed { idx, off -> Offset(xFor(idx), yOffset(off)) }
                if (pts.size >= 2) {
                    val line = Path().apply {
                        moveTo(pts[0].x, pts[0].y)
                        for (i in 1 until pts.size) lineTo(pts[i].x, pts[i].y)
                    }
                    drawPath(
                        line,
                        colors.chart.copy(alpha = 0.55f),
                        style = Stroke(1.3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }

                pts.forEachIndexed { idx, pt ->
                    val isLatest = idx == pts.lastIndex
                    val outside = sdH > 0.02 && abs(offsetsH[idx]) > sdH * 1.25
                    val dotColor = when {
                        outside -> colors.bad
                        isLatest -> colors.ink
                        else -> colors.chart
                    }
                    val r = if (isLatest) 3.6.dp.toPx() else 2.6.dp.toPx()
                    drawCircle(colors.paper, r + 1.dp.toPx(), pt)
                    drawCircle(dotColor, r, pt)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 42.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AxisTick(recent.first().date.takeLast(5), align = TextAlign.Start)
            AxisTick("Avg ${formatClockHm(meanH)}", align = TextAlign.Center)
            if (recent.size > 1) {
                AxisTick(recent.last().date.takeLast(5), align = TextAlign.End)
            }
        }
    }
}

// ── 8. Chronotype Spectrum Chart (Roenneberg 2012 MSFsc) ────────────────────────────────────

@Composable
fun ChronotypeSpectrumChart(
    chrono: ChronotypeMctqSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val msfscNoon = chrono.msfscNoonShifted
    val msfRawNoon = chrono.msfRawNoonShifted
    if (msfscNoon == null) {
        EmptyNote("Need at least 3 weekday and 2 weekend nights to estimate chronotype.", modifier)
        return
    }

    // Noon-shifted display domain: 13.0 (01:00) to 19.0 (07:00), expanding if user sits outside.
    val domMin = min(13.0, min(msfscNoon, msfRawNoon ?: msfscNoon) - 0.5)
    val domMax = max(19.0, max(msfscNoon, msfRawNoon ?: msfscNoon) + 0.5)
    val domSpan = max(domMax - domMin, 1.0)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ClockLegendDot(colors.ink, "MSFsc (corrected)")
            if ((chrono.debtCorrectionMin ?: 0.0) >= 5.0) {
                ClockLegendDot(colors.muted, "raw MSF")
            }
        }

        Canvas(Modifier.fillMaxWidth().height(48.dp)) {
            val inset = 6.dp.toPx()
            val barW = max(1f, size.width - inset * 2f)
            val barTop = 14.dp.toPx()
            val barH = 16.dp.toPx()
            val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())

            fun xNoon(noonH: Double): Float =
                inset + barW * ((noonH - domMin) / domSpan).toFloat().coerceIn(0f, 1f)

            // Early (<15.0 = 03:00), Intermediate (15..17 = 03:00..05:00), Late (>17.0 = 05:00)
            drawRoundRect(colors.rule.copy(alpha = 0.55f), Offset(inset, barTop), Size(barW, barH), corner)

            val x15 = xNoon(15.0)
            val x16 = xNoon(16.0)
            val x17 = xNoon(17.0)
            val x18 = xNoon(18.0)

            drawRect(colors.light.copy(alpha = 0.25f), Offset(inset, barTop), Size(max(0f, x15 - inset), barH))
            drawRect(colors.good.copy(alpha = 0.20f), Offset(x16, barTop), Size(max(0f, x17 - x16), barH))
            drawRect(colors.deep.copy(alpha = 0.22f), Offset(x18, barTop), Size(max(0f, inset + barW - x18), barH))

            for (cut in listOf(15.0, 16.0, 17.0, 18.0)) {
                val tx = xNoon(cut)
                drawLine(
                    color = colors.ink2.copy(alpha = 0.45f),
                    start = Offset(tx, barTop - 3.dp.toPx()),
                    end = Offset(tx, barTop + barH + 3.dp.toPx()),
                    strokeWidth = 0.9.dp.toPx(),
                )
            }

            // Show debt correction connector when weekend catch-up sleep shifts MSFsc earlier than raw MSF
            if (msfRawNoon != null && abs(msfRawNoon - msfscNoon) > 0.08) {
                val xRaw = xNoon(msfRawNoon)
                val xCorr = xNoon(msfscNoon)
                val midY = barTop + barH / 2f
                drawLine(
                    color = colors.ink2.copy(alpha = 0.70f),
                    start = Offset(xRaw, midY),
                    end = Offset(xCorr, midY),
                    strokeWidth = 2.0.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                drawCircle(colors.paper, 4.2.dp.toPx(), Offset(xRaw, midY))
                drawCircle(colors.muted, 3.0.dp.toPx(), Offset(xRaw, midY), style = Stroke(1.5.dp.toPx()))
            }

            // Primary MSFsc marker
            val xPin = xNoon(msfscNoon)
            val midY = barTop + barH / 2f
            drawLine(
                color = colors.ink,
                start = Offset(xPin, barTop - 7.dp.toPx()),
                end = Offset(xPin, barTop + barH + 7.dp.toPx()),
                strokeWidth = 2.0.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawCircle(colors.paper, 5.2.dp.toPx(), Offset(xPin, midY))
            drawCircle(colors.ink, 3.8.dp.toPx(), Offset(xPin, midY))
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            AxisTick("Early (<03:00)", align = TextAlign.Start)
            AxisTick("Mid (04 to 05)", align = TextAlign.Center)
            AxisTick("Late (>06:00)", align = TextAlign.End)
        }
    }
}

// ── 9. Social Jetlag Clock Shift Chart (Wittmann 2006 + Jankowski 2017) ─────────────────────

@Composable
fun SocialJetlagShiftChart(
    sjl: SocialJetlagSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val wkMid = sjl.weekdayMidpointHour
    val weMid = sjl.weekendMidpointHour
    val absMin = sjl.socialJetlagMin
    if (wkMid == null || weMid == null || absMin == null) {
        EmptyNote("Need weekday and weekend sleep midpoints.", modifier)
        return
    }

    val tone = when (sjl.severityLabel) {
        "aligned" -> colors.good
        "moderate shift" -> colors.chart
        else -> colors.bad
    }

    val wkNoon = toNoonShiftedHour(wkMid)
    val weNoon = toNoonShiftedHour(weMid)
    val domMin = min(13.0, min(wkNoon, weNoon) - 0.75)
    val domMax = max(19.0, max(wkNoon, weNoon) + 0.75)
    val domSpan = max(domMax - domMin, 1.0)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Panel A: MSW -> MSF midpoint shift track on the overnight clock
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ClockLegendDot(colors.ink, "workday mid (MSW)")
                ClockLegendDot(colors.deep, "weekend mid (MSF)")
            }
            Canvas(Modifier.fillMaxWidth().height(42.dp)) {
                drawRhythmPlotBox(colors)
                val padX = 12.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val w = right - left
                val cy = size.height / 2f

                fun xNoon(h: Double): Float = left + w * ((h - domMin) / domSpan).toFloat().coerceIn(0f, 1f)

                drawLine(colors.rule, Offset(left, cy), Offset(right, cy), strokeWidth = 1.2.dp.toPx())

                val xW = xNoon(wkNoon)
                val xF = xNoon(weNoon)

                // Connecting shift bar
                drawLine(
                    color = tone.copy(alpha = 0.85f),
                    start = Offset(xW, cy),
                    end = Offset(xF, cy),
                    strokeWidth = 4.5.dp.toPx(),
                    cap = StrokeCap.Round,
                )

                // MSW & MSF pins
                drawCircle(colors.paper, 5.5.dp.toPx(), Offset(xW, cy))
                drawCircle(colors.ink, 4.0.dp.toPx(), Offset(xW, cy))

                drawCircle(colors.paper, 5.5.dp.toPx(), Offset(xF, cy))
                drawCircle(colors.deep, 4.0.dp.toPx(), Offset(xF, cy))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                AxisTick(formatClockHm(fromNoonShiftedHour(domMin)), align = TextAlign.Start)
                AxisTick(formatClockHm(fromNoonShiftedHour((domMin + domMax) / 2.0)), align = TextAlign.Center)
                AxisTick(formatClockHm(fromNoonShiftedHour(domMax)), align = TextAlign.End)
            }
        }

        // Panel B: 0..180 min jetlag severity gauge (60m / 120m clinical reference thresholds)
        GaugeTrackRow(
            title = "Jetlag magnitude",
            valueText = "${formatUnsignedMinutes(absMin)} · ${sjl.severityLabel}",
            value = min(absMin, 180.0),
            minVal = 0.0,
            maxVal = 180.0,
            goodStart = 0.0,
            goodEnd = 60.0,
            warnStart = 120.0,
            warnEnd = 180.0,
            ticks = listOf("0m", "1h", "2h", "3h+"),
            accent = tone,
        )
    }
}

// ── 10. Weekday vs Weekend Side-by-Side Contrast Chart ──────────────────────────────────────

@Composable
fun WeekdayWeekendContrastChart(
    contrast: WeekdayWeekendContrastSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    if (contrast.rows.isEmpty()) {
        EmptyNote("Waiting for weekday and weekend data to compare.", modifier)
        return
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Column header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("METRIC", Modifier.weight(1.3f), fontFamily = Obs.mono, fontSize = 9.sp, letterSpacing = 0.8.sp, color = colors.muted)
            Text("WEEKDAY", Modifier.weight(0.9f), fontFamily = Obs.mono, fontSize = 9.sp, letterSpacing = 0.8.sp, color = colors.muted, textAlign = TextAlign.End)
            Text("WEEKEND", Modifier.weight(0.9f), fontFamily = Obs.mono, fontSize = 9.sp, letterSpacing = 0.8.sp, color = colors.deep, textAlign = TextAlign.End)
            Text("SHIFT", Modifier.weight(0.9f), fontFamily = Obs.mono, fontSize = 9.sp, letterSpacing = 0.8.sp, color = colors.muted, textAlign = TextAlign.End)
        }

        for (row in contrast.rows) {
            val deltaColor = when {
                abs(row.normalizedDelta) < 0.12 -> colors.ink2
                row.key == ContrastMetricKey.SLEEP_MIDPOINT -> if (abs(row.normalizedDelta) >= 0.5) colors.bad else colors.chart
                row.normalizedDelta > 0 -> colors.good
                else -> colors.bad
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = row.key.label,
                        modifier = Modifier.weight(1.3f),
                        fontFamily = Obs.prose,
                        fontSize = 12.sp,
                        color = colors.ink,
                        maxLines = 1,
                    )
                    Text(
                        text = row.weekdayDisplay,
                        modifier = Modifier.weight(0.9f),
                        fontFamily = Obs.mono,
                        fontSize = 12.sp,
                        color = colors.ink2,
                        textAlign = TextAlign.End,
                    )
                    Text(
                        text = row.weekendDisplay,
                        modifier = Modifier.weight(0.9f),
                        fontFamily = Obs.mono,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.deep,
                        textAlign = TextAlign.End,
                    )
                    Text(
                        text = row.deltaDisplay,
                        modifier = Modifier.weight(0.9f),
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = deltaColor,
                        textAlign = TextAlign.End,
                    )
                }

                // Centered diverging shift bar (left = lower/earlier on weekend, right = higher/later)
                Canvas(Modifier.fillMaxWidth().height(7.dp)) {
                    val corner = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                    drawRoundRect(colors.rule.copy(alpha = 0.45f), Offset.Zero, size, corner)
                    val midX = size.width / 2f
                    val halfW = size.width / 2f
                    val barLen = (halfW * abs(row.normalizedDelta).toFloat()).coerceAtLeast(2.dp.toPx())
                    val startX = if (row.normalizedDelta >= 0.0) midX else midX - barLen
                    drawRoundRect(
                        color = deltaColor.copy(alpha = 0.78f),
                        topLeft = Offset(startX, 0f),
                        size = Size(barLen, size.height),
                        cornerRadius = corner,
                    )
                    drawLine(
                        color = colors.ink2.copy(alpha = 0.55f),
                        start = Offset(midX, 0f),
                        end = Offset(midX, size.height),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
            }
        }
    }
}
