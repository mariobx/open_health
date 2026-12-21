package md.thomas.openoura.cards.heart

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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DomainCard
import md.thomas.openoura.cards.core.DomainCardEntry
import md.thomas.openoura.cards.core.StatRow
import md.thomas.openoura.cards.core.WidgetMetadataBatchA
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.fmt
import md.thomas.openoura.ui.monotonePath
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Extended visual graph cards for the Heart domain:
 * - Widget 9 (`nocturnal_hrv_curve`): Overnight HRV gradient area horizon vs 14-night P25-P75 envelope.
 * - Widget 10 (`aerobic_efficiency`): Dual-band cardiac aerobic efficiency trend + baseline delta fill.
 */
fun buildExtraHeartCards(ctx: CardContext): List<DomainCardEntry> = listOf(
    DomainCardEntry("nocturnal_hrv_curve", HEART_SECTION_NIGHT) { NocturnalHrvCurveCard(ctx) },
    DomainCardEntry("aerobic_efficiency", HEART_SECTION_FITNESS) { AerobicEfficiencyCard(ctx) },
)

private fun fmtSignedHeart(value: Double?, decimals: Int = 1, suffix: String = ""): String {
    if (value == null || !value.isFinite()) return "-"
    val clean = if (abs(value) < 1e-9) 0.0 else value
    val sign = if (clean >= 0.0) "+" else "-"
    return "$sign${fmt(abs(clean), decimals)}$suffix"
}

// Widget 9: Overnight HRV Curve

@Composable
fun NocturnalHrvCurveCard(ctx: CardContext, modifier: Modifier = Modifier) {
    val data = remember(ctx.summary) { computeNocturnalHrvCurve(ctx.summary) }
    val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("heart:nocturnal_hrv_curve", ctx) }
    val headline = data.peakHrvMs?.let { "Peak ${it.roundToInt()} ms" }

    DomainCard(
        title = "Overnight HRV Curve",
        question = "Did your overnight recovery ramp up early after bedtime, or stay muted until morning?",
        state = data.state,
        source = "Overnight RMSSD trace (summary.nights.series.hrv) with sleep start and wake timestamps.",
        method = "Filters finite overnight RMSSD readings in 5 to 300 ms, resamples each qualifying night onto 21 sleep progress steps from 0% to 100%, and compares your latest night against a 14 night 25th to 75th percentile normal band once at least 3 prior nights exist.",
        citation = "Shaffer & Ginsberg 2017 · Herzig 2018",
        headline = headline,
        allTimeSeries = inspector,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            NocturnalHrvHorizonChart(data)
            val halfDelta = if (data.firstHalfMeanMs != null && data.secondHalfMeanMs != null) {
                data.secondHalfMeanMs - data.firstHalfMeanMs
            } else {
                null
            }
            StatRow(
                listOf(
                    "avg" to (data.meanHrvMs?.let { "${it.roundToInt()} ms" } ?: "n/a"),
                    "peak" to (data.peakHrvMs?.let { "${it.roundToInt()} ms" } ?: "n/a"),
                    "2nd vs 1st" to fmtSignedHeart(halfDelta, 0, " ms"),
                    "pattern" to (data.pattern?.label ?: "n/a"),
                )
            )
            val footer = if (data.envelopeNightCount >= HRV_CURVE_MIN_ENVELOPE_NIGHTS) {
                "Compared against your ${data.envelopeNightCount} night P25 to P75 band (${fmtSignedHeart(data.vsEnvelopeMedianMs, 0, " ms")} vs median). Drag across the curve to inspect."
            } else {
                "Showing your latest night (${data.latestDate ?: "n/a"}). Personal P25 to P75 band appears after 3 prior nights."
            }
            Text(
                text = footer,
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = Obs.colors.muted,
            )
        }
    }
}

@Composable
private fun NocturnalHrvHorizonChart(
    data: NocturnalHrvCurveSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val pts = data.points
    if (pts.size < 2) return

    var selectedIdx by remember(data.latestDate, pts.size) { mutableStateOf<Int?>(null) }

    val allVals = buildList {
        for (p in pts) {
            if (p.latestMs.isFinite()) add(p.latestMs)
            p.p25Ms?.takeIf { it.isFinite() }?.let(::add)
            p.p75Ms?.takeIf { it.isFinite() }?.let(::add)
        }
    }
    if (allVals.isEmpty()) return

    val rawLo = allVals.min()
    val rawHi = allVals.max()
    val span = max(rawHi - rawLo, 16.0)
    val domLo = max(0.0, rawLo - span * 0.14)
    val domHi = rawHi + span * 0.16
    val domRange = max(domHi - domLo, 1.0)
    val domMid = (domLo + domHi) / 2.0

    val activeIdx = selectedIdx?.coerceIn(0, pts.lastIndex)
    val activePoint = activeIdx?.let { pts[it] }

    val curveAccent = when (data.pattern) {
        NocturnalHrvPattern.SUPPRESSED -> colors.bad
        NocturnalHrvPattern.EARLY_SURGE, NocturnalHrvPattern.STEADY_CLIMB -> colors.good
        else -> colors.ink
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Callout strip above canvas
        val calloutText = if (activePoint != null) {
            val envText = activePoint.medianMs?.let { med ->
                val diff = activePoint.latestMs - med
                " · typical ${med.roundToInt()} ms (${fmtSignedHeart(diff, 0)})"
            } ?: ""
            "${activePoint.clockLabel} · ${activePoint.latestMs.roundToInt()} ms$envText"
        } else {
            val peakLabel = data.peakClockLabel ?: "-"
            val peakVal = data.peakHrvMs?.roundToInt()?.let { "$it ms" } ?: "-"
            "Peak $peakVal at $peakLabel · mean ${data.meanHrvMs?.roundToInt() ?: 0} ms"
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(5.dp))
                .background(colors.rule.copy(alpha = 0.35f))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = calloutText,
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (activeIdx != null) {
                Text(
                    text = "reset",
                    fontFamily = Obs.mono,
                    fontSize = 9.sp,
                    color = colors.link,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .clickable { selectedIdx = null },
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Left Y ticks
            Column(
                modifier = Modifier
                    .width(34.dp)
                    .height(156.dp)
                    .padding(end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                HeartVisualTick("${domHi.roundToInt()}")
                HeartVisualTick("${domMid.roundToInt()}")
                HeartVisualTick("${domLo.roundToInt()}")
            }

            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .height(156.dp)
                    .pointerInput(pts.size) {
                        detectTapGestures { offset ->
                            val w = max(1f, size.width.toFloat())
                            val padX = 10.dp.toPx()
                            val innerW = max(1f, w - 2f * padX)
                            val frac = ((offset.x - padX) / innerW).coerceIn(0f, 1f)
                            selectedIdx = (frac * (pts.size - 1)).roundToInt().coerceIn(0, pts.lastIndex)
                        }
                    }
                    .pointerInput(pts.size) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                val w = max(1f, size.width.toFloat())
                                val padX = 10.dp.toPx()
                                val innerW = max(1f, w - 2f * padX)
                                val frac = ((offset.x - padX) / innerW).coerceIn(0f, 1f)
                                selectedIdx = (frac * (pts.size - 1)).roundToInt().coerceIn(0, pts.lastIndex)
                            },
                            onHorizontalDrag = { change, _ ->
                                val w = max(1f, size.width.toFloat())
                                val padX = 10.dp.toPx()
                                val innerW = max(1f, w - 2f * padX)
                                val frac = ((change.position.x - padX) / innerW).coerceIn(0f, 1f)
                                selectedIdx = (frac * (pts.size - 1)).roundToInt().coerceIn(0, pts.lastIndex)
                            },
                        )
                    },
            ) {
                val r = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                drawRoundRect(color = colors.paper, topLeft = Offset.Zero, size = size, cornerRadius = r)
                drawRoundRect(
                    color = colors.rule.copy(alpha = 0.70f),
                    topLeft = Offset.Zero,
                    size = size,
                    cornerRadius = r,
                    style = Stroke(width = 0.75.dp.toPx()),
                )

                val padX = 10.dp.toPx()
                val padTop = 12.dp.toPx()
                val padBot = 12.dp.toPx()
                val plotW = max(1f, size.width - 2f * padX)
                val plotH = max(1f, size.height - padTop - padBot)
                val baseY = padTop + plotH

                fun xFor(idx: Int): Float {
                    val f = idx.toFloat() / max(1, pts.size - 1).toFloat()
                    return (padX + f * plotW).coerceIn(padX, padX + plotW)
                }

                fun yFor(v: Double): Float {
                    if (!v.isFinite()) return baseY
                    val norm = ((v - domLo) / domRange).toFloat().coerceIn(0f, 1f)
                    return padTop + (1f - norm) * plotH
                }

                // Horizontal guide grid
                for (f in listOf(0f, 0.5f, 1f)) {
                    val gy = padTop + plotH * f
                    drawLine(
                        color = colors.rule.copy(alpha = 0.55f),
                        start = Offset(padX, gy),
                        end = Offset(padX + plotW, gy),
                        strokeWidth = 0.65.dp.toPx(),
                    )
                }

                // Vertical midpoint divider separating 1st half vs 2nd half of sleep
                val midX = padX + plotW * 0.5f
                drawLine(
                    color = colors.muted.copy(alpha = 0.45f),
                    start = Offset(midX, padTop),
                    end = Offset(midX, baseY),
                    strokeWidth = 0.85.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
                )

                // 14-night P25-P75 ghost envelope polygon + dashed personal median
                val hasEnv = pts.all { it.p25Ms != null && it.p75Ms != null && it.medianMs != null }
                if (hasEnv) {
                    val envPath = Path().apply {
                        moveTo(xFor(0), yFor(pts[0].p75Ms!!))
                        for (i in 1 until pts.size) {
                            lineTo(xFor(i), yFor(pts[i].p75Ms!!))
                        }
                        for (i in pts.lastIndex downTo 0) {
                            lineTo(xFor(i), yFor(pts[i].p25Ms!!))
                        }
                        close()
                    }
                    drawPath(envPath, color = colors.chart.copy(alpha = 0.16f))

                    val medOffsets = pts.indices.map { i -> Offset(xFor(i), yFor(pts[i].medianMs!!)) }
                    drawPath(
                        path = monotonePath(medOffsets),
                        color = colors.muted.copy(alpha = 0.72f),
                        style = Stroke(
                            width = 1.2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())),
                        ),
                    )
                } else {
                    data.meanHrvMs?.takeIf { it.isFinite() }?.let { avgMs ->
                        val avgY = yFor(avgMs)
                        drawLine(
                            color = colors.muted.copy(alpha = 0.72f),
                            start = Offset(padX, avgY),
                            end = Offset(padX + plotW, avgY),
                            strokeWidth = 1.0.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())),
                        )
                    }
                }

                // Last night smooth curve + vertical gradient area fill
                val latestOffsets = pts.indices.map { i -> Offset(xFor(i), yFor(pts[i].latestMs)) }
                val curvePath = monotonePath(latestOffsets)
                val areaPath = Path().apply {
                    addPath(curvePath)
                    lineTo(latestOffsets.last().x, baseY)
                    lineTo(latestOffsets.first().x, baseY)
                    close()
                }
                drawPath(
                    path = areaPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            curveAccent.copy(alpha = 0.24f),
                            colors.paper.copy(alpha = 0.0f),
                        ),
                        startY = padTop,
                        endY = baseY,
                    ),
                )

                // Color each curve segment relative to the personal envelope when present
                if (hasEnv) {
                    for (i in 0 until latestOffsets.lastIndex) {
                        val a = latestOffsets[i]
                        val b = latestOffsets[i + 1]
                        val midVal = (pts[i].latestMs + pts[i + 1].latestMs) / 2.0
                        val midMed = (pts[i].medianMs!! + pts[i + 1].medianMs!!) / 2.0
                        val midP25 = (pts[i].p25Ms!! + pts[i + 1].p25Ms!!) / 2.0
                        val segColor = when {
                            midVal >= midMed -> colors.good
                            midVal < midP25 -> colors.bad
                            else -> colors.ink
                        }
                        drawLine(
                            color = segColor,
                            start = a,
                            end = b,
                            strokeWidth = 2.2.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }
                } else {
                    drawPath(
                        path = curvePath,
                        color = curveAccent,
                        style = Stroke(
                            width = 2.2.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        ),
                    )
                }

                // Peak callout pin
                val peakIdx = data.peakGridIndex.coerceIn(0, latestOffsets.lastIndex)
                val peakPt = latestOffsets[peakIdx]
                drawCircle(color = colors.paper, radius = 5.dp.toPx(), center = peakPt)
                drawCircle(color = colors.good, radius = 3.5.dp.toPx(), center = peakPt)

                // Active scrub crosshair & dot
                if (activeIdx != null) {
                    val selPt = latestOffsets[activeIdx]
                    drawLine(
                        color = colors.ink.copy(alpha = 0.65f),
                        start = Offset(selPt.x, padTop),
                        end = Offset(selPt.x, baseY),
                        strokeWidth = 1.dp.toPx(),
                    )
                    drawCircle(color = colors.ink.copy(alpha = 0.18f), radius = 8.dp.toPx(), center = selPt)
                    drawCircle(color = colors.paper, radius = 4.5.dp.toPx(), center = selPt)
                    drawCircle(color = colors.ink, radius = 3.dp.toPx(), center = selPt)
                }
            }
        }

        // X-axis clock labels (Start / Midpoint / Wake)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 34.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            HeartVisualTick(pts.first().clockLabel, align = TextAlign.Start)
            HeartVisualTick("1st / 2nd half (${pts[pts.size / 2].clockLabel})", align = TextAlign.Center)
            HeartVisualTick(pts.last().clockLabel, align = TextAlign.End)
        }

        // Compact legend
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 34.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HeartVisualLegendDot(colors.good, "above median")
            HeartVisualLegendDot(colors.bad, "below P25")
            if (data.envelopeNightCount >= HRV_CURVE_MIN_ENVELOPE_NIGHTS) {
                HeartVisualLegendDot(colors.chart.copy(alpha = 0.45f), "14d P25-P75")
            }
        }
    }
}

// Widget 10: Cardiac Aerobic Efficiency Trend

@Composable
fun AerobicEfficiencyCard(ctx: CardContext, modifier: Modifier = Modifier) {
    val data = remember(ctx) { computeAerobicEfficiency(ctx) }
    val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("heart:aerobic_efficiency", ctx) }
    val headline = data.deltaVs30dPct?.let { "${fmtSignedHeart(it, 1, "%")} eff" }
        ?: data.latestCei?.let { "${it.roundToInt()} ${data.unitLabel}" }

    DomainCard(
        title = "Aerobic Efficiency",
        question = "Are you covering more daily steps for each extra heartbeat above your resting pulse?",
        state = data.state,
        source = "summary.activityDaily (steps, activeKcal), hourlyHrRaw or tag 128/96 waking heart rate (07:00 to 22:00), and summary.nights.rhr.",
        method = "Divides daily movement (${if (data.usesKcalFallback) "active calories" else "steps"}) by excess waking heart rate above resting HR (floored at 4 bpm), excluding sparse wear days. Plots daily points beneath a 7 day smoothed curve shaded green above and amber below your dashed 30 day baseline.",
        citation = "Coyle & González-Alonso 2001 · Spathis 2022",
        headline = headline,
        allTimeSeries = inspector,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AerobicEfficiencyTrendChart(data)
            StatRow(
                listOf(
                    "7d med" to (data.recent7dCei?.let { "${it.roundToInt()}" } ?: "n/a"),
                    "30d avg" to (data.baseline30dCei?.let { "${it.roundToInt()}" } ?: "n/a"),
                    "vs 30d" to fmtSignedHeart(data.deltaVs30dPct, 1, "%"),
                    "28d trend" to fmtSignedHeart(data.slope28dPctPerMonth, 1, "%"),
                )
            )
            Text(
                text = "Units: ${data.unitLabel} · 7d avg wake HR ${data.meanWakingHrBpm?.roundToInt() ?: 0} bpm vs RHR ${data.meanRhrBpm?.roundToInt() ?: 0} bpm (n = ${data.pairedDayCount} days).",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = Obs.colors.muted,
            )
        }
    }
}

@Composable
private fun AerobicEfficiencyTrendChart(
    data: AerobicEfficiencySummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    var range by remember { mutableStateOf(AerobicEfficiencyRange.D30) }
    val visible = remember(data.points, range) { sliceAerobicEfficiencyPoints(data.points, range) }
    if (visible.size < 2) return

    var selectedIdx by remember(range, visible.size) { mutableStateOf<Int?>(null) }
    val baseline = data.baseline30dCei?.takeIf { it.isFinite() } ?: visible.map { it.cei }.average()

    val allVals = buildList {
        add(baseline)
        for (p in visible) {
            if (p.cei.isFinite()) add(p.cei)
            if (p.smoothedCei.isFinite()) add(p.smoothedCei)
        }
    }
    if (allVals.isEmpty()) return

    val rawLo = allVals.min()
    val rawHi = allVals.max()
    val span = max(rawHi - rawLo, max(20.0, baseline * 0.15))
    val domLo = max(0.0, rawLo - span * 0.14)
    val domHi = rawHi + span * 0.16
    val domRange = max(domHi - domLo, 1.0)
    val domMid = (domLo + domHi) / 2.0

    val activeIdx = selectedIdx?.coerceIn(0, visible.lastIndex)
    val activePoint = activeIdx?.let { visible[it] }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Range switcher row + legend
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (opt in AerobicEfficiencyRange.entries) {
                    val active = opt == range
                    Text(
                        text = opt.label,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(if (active) colors.ink else colors.paper)
                            .border(
                                BorderStroke(1.dp, if (active) colors.ink else colors.rule),
                                RoundedCornerShape(5.dp),
                            )
                            .clickable {
                                range = opt
                                selectedIdx = null
                            }
                            .padding(horizontal = 9.dp, vertical = 3.dp),
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                        color = if (active) colors.paper else colors.ink2,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HeartVisualLegendDot(colors.good, "gain")
                HeartVisualLegendDot(colors.bad, "drift")
            }
        }

        // Scrub callout strip
        val calloutText = if (activePoint != null) {
            "${activePoint.date.takeLast(5)} · ${activePoint.cei.roundToInt()} ${data.unitLabel} (${fmtSignedHeart(activePoint.deltaVsBaselinePct, 1, "%")}) · ${activePoint.wakingHrBpm.roundToInt()}/${activePoint.rhrBpm.roundToInt()} bpm"
        } else {
            val latest = visible.last()
            "Latest ${latest.date.takeLast(5)}: ${latest.smoothedCei.roundToInt()} 7d smoothed vs ${baseline.roundToInt()} base"
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(5.dp))
                .background(colors.rule.copy(alpha = 0.35f))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = calloutText,
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (activeIdx != null) {
                Text(
                    text = "reset",
                    fontFamily = Obs.mono,
                    fontSize = 9.sp,
                    color = colors.link,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .clickable { selectedIdx = null },
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .width(36.dp)
                    .height(158.dp)
                    .padding(end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                HeartVisualTick("${domHi.roundToInt()}")
                HeartVisualTick("${domMid.roundToInt()}")
                HeartVisualTick("${domLo.roundToInt()}")
            }

            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .height(158.dp)
                    .pointerInput(visible.size) {
                        detectTapGestures { offset ->
                            val w = max(1f, size.width.toFloat())
                            val padX = 10.dp.toPx()
                            val innerW = max(1f, w - 2f * padX)
                            val frac = ((offset.x - padX) / innerW).coerceIn(0f, 1f)
                            selectedIdx = (frac * (visible.size - 1)).roundToInt().coerceIn(0, visible.lastIndex)
                        }
                    }
                    .pointerInput(visible.size) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                val w = max(1f, size.width.toFloat())
                                val padX = 10.dp.toPx()
                                val innerW = max(1f, w - 2f * padX)
                                val frac = ((offset.x - padX) / innerW).coerceIn(0f, 1f)
                                selectedIdx = (frac * (visible.size - 1)).roundToInt().coerceIn(0, visible.lastIndex)
                            },
                            onHorizontalDrag = { change, _ ->
                                val w = max(1f, size.width.toFloat())
                                val padX = 10.dp.toPx()
                                val innerW = max(1f, w - 2f * padX)
                                val frac = ((change.position.x - padX) / innerW).coerceIn(0f, 1f)
                                selectedIdx = (frac * (visible.size - 1)).roundToInt().coerceIn(0, visible.lastIndex)
                            },
                        )
                    },
            ) {
                val r = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                drawRoundRect(color = colors.paper, topLeft = Offset.Zero, size = size, cornerRadius = r)
                drawRoundRect(
                    color = colors.rule.copy(alpha = 0.70f),
                    topLeft = Offset.Zero,
                    size = size,
                    cornerRadius = r,
                    style = Stroke(width = 0.75.dp.toPx()),
                )

                val padX = 10.dp.toPx()
                val padTop = 12.dp.toPx()
                val padBot = 12.dp.toPx()
                val plotW = max(1f, size.width - 2f * padX)
                val plotH = max(1f, size.height - padTop - padBot)
                val bottomY = padTop + plotH

                fun xFor(idx: Int): Float {
                    val f = idx.toFloat() / max(1, visible.size - 1).toFloat()
                    return (padX + f * plotW).coerceIn(padX, padX + plotW)
                }

                fun yFor(v: Double): Float {
                    if (!v.isFinite()) return bottomY
                    val norm = ((v - domLo) / domRange).toFloat().coerceIn(0f, 1f)
                    return padTop + (1f - norm) * plotH
                }

                // Faint horizontal gridlines
                for (f in listOf(0f, 0.5f, 1f)) {
                    val gy = padTop + plotH * f
                    drawLine(
                        color = colors.rule.copy(alpha = 0.45f),
                        start = Offset(padX, gy),
                        end = Offset(padX + plotW, gy),
                        strokeWidth = 0.65.dp.toPx(),
                    )
                }

                val baseY = yFor(baseline)

                // Shaded dual-band positive/negative delta fill between 7-day curve and baseline
                val smoothPts = visible.indices.map { i -> Offset(xFor(i), yFor(visible[i].smoothedCei)) }
                for (i in 0 until smoothPts.lastIndex) {
                    val p0 = smoothPts[i]
                    val p1 = smoothPts[i + 1]
                    val d0 = visible[i].smoothedCei - baseline
                    val d1 = visible[i + 1].smoothedCei - baseline

                    if ((d0 >= 0.0 && d1 >= 0.0) || (d0 <= 0.0 && d1 <= 0.0)) {
                        val fillColor = if (d0 + d1 >= 0.0) {
                            colors.good.copy(alpha = 0.22f)
                        } else {
                            colors.bad.copy(alpha = 0.22f)
                        }
                        val quad = Path().apply {
                            moveTo(p0.x, baseY)
                            lineTo(p0.x, p0.y)
                            lineTo(p1.x, p1.y)
                            lineTo(p1.x, baseY)
                            close()
                        }
                        drawPath(quad, color = fillColor)
                    } else {
                        // Exact crossing point where smoothed curve intersects baseline
                        val denom = d0 - d1
                        val t = if (abs(denom) > 1e-9) (d0 / denom).toFloat().coerceIn(0f, 1f) else 0.5f
                        val crossX = p0.x + (p1.x - p0.x) * t
                        val firstColor = if (d0 >= 0.0) colors.good.copy(alpha = 0.22f) else colors.bad.copy(alpha = 0.22f)
                        val secondColor = if (d1 >= 0.0) colors.good.copy(alpha = 0.22f) else colors.bad.copy(alpha = 0.22f)
                        val tri1 = Path().apply {
                            moveTo(p0.x, baseY)
                            lineTo(p0.x, p0.y)
                            lineTo(crossX, baseY)
                            close()
                        }
                        val tri2 = Path().apply {
                            moveTo(crossX, baseY)
                            lineTo(p1.x, p1.y)
                            lineTo(p1.x, baseY)
                            close()
                        }
                        drawPath(tri1, color = firstColor)
                        drawPath(tri2, color = secondColor)
                    }
                }

                // Dashed 30-day median baseline
                drawLine(
                    color = colors.muted.copy(alpha = 0.78f),
                    start = Offset(padX, baseY),
                    end = Offset(padX + plotW, baseY),
                    strokeWidth = 1.1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())),
                )

                // Individual daily CEI dots
                for (i in visible.indices) {
                    val dot = Offset(xFor(i), yFor(visible[i].cei))
                    drawCircle(
                        color = colors.chart.copy(alpha = 0.55f),
                        radius = 2.5.dp.toPx(),
                        center = dot,
                    )
                }

                // Bold 7-day smoothed curve
                drawPath(
                    path = monotonePath(smoothPts),
                    color = colors.ink,
                    style = Stroke(
                        width = 2.2.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )

                // Latest endpoint dot
                val lastPt = smoothPts.last()
                val lastTone = if (visible.last().smoothedCei >= baseline) colors.good else colors.bad
                drawCircle(color = colors.paper, radius = 4.5.dp.toPx(), center = lastPt)
                drawCircle(color = lastTone, radius = 3.2.dp.toPx(), center = lastPt)

                // Scrub crosshair & highlight
                if (activeIdx != null) {
                    val selSmooth = smoothPts[activeIdx]
                    val selRaw = Offset(xFor(activeIdx), yFor(visible[activeIdx].cei))
                    drawLine(
                        color = colors.ink.copy(alpha = 0.65f),
                        start = Offset(selSmooth.x, padTop),
                        end = Offset(selSmooth.x, bottomY),
                        strokeWidth = 1.dp.toPx(),
                    )
                    drawCircle(color = colors.paper, radius = 4.5.dp.toPx(), center = selRaw)
                    drawCircle(color = colors.ink, radius = 3.2.dp.toPx(), center = selRaw)
                }
            }
        }

        // X-axis date ticks
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 36.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            HeartVisualTick(visible.first().date.takeLast(5), align = TextAlign.Start)
            HeartVisualTick(visible[visible.size / 2].date.takeLast(5), align = TextAlign.Center)
            HeartVisualTick(visible.last().date.takeLast(5), align = TextAlign.End)
        }
    }
}

@Composable
private fun HeartVisualTick(
    text: String,
    modifier: Modifier = Modifier,
    align: TextAlign = TextAlign.End,
) {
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
private fun HeartVisualLegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(7.dp).background(color, CircleShape))
        Text(label, fontFamily = Obs.mono, fontSize = 9.sp, color = Obs.colors.ink2, maxLines = 1)
    }
}
