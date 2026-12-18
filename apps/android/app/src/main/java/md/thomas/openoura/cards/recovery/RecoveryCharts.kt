package md.thomas.openoura.cards.recovery

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsColors
import md.thomas.openoura.ui.fmt
import md.thomas.openoura.ui.monotonePath
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Quiet Ink Compose `Canvas` visualisations for the Recovery domain.
 * Zero external charting dependencies; guards against empty, constant, or single-point series.
 */

// ── Shared Quiet Ink Plot Primitives ─────────────────────────────────────────────────────────

private fun DrawScope.drawRecoveryPlotBox(colors: ObsColors) {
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

@Composable
internal fun RecoveryStatusPill(text: String, color: Color, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(5.dp)
    Text(
        text = text,
        modifier = modifier
            .background(color.copy(alpha = 0.11f), shape)
            .border(BorderStroke(0.75.dp, color.copy(alpha = 0.35f)), shape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        fontFamily = Obs.mono,
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium,
        color = color,
        maxLines = 1,
        softWrap = false,
    )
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
private fun LegendItem(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(7.dp).background(color, CircleShape))
        Text(label, fontFamily = Obs.mono, fontSize = 9.sp, color = Obs.colors.ink2, maxLines = 1)
    }
}

// ── 1. Open Readiness Gauge + Transparent Factor Breakdown ───────────────────────────────────

@Composable
fun OpenReadinessChart(
    readiness: OpenReadinessSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val score = readiness.score ?: return
    val dayType = readiness.dayType ?: return
    val tone = when (dayType) {
        DayTypeRecommendation.PUSH -> colors.good
        DayTypeRecommendation.NORMAL -> colors.ink
        DayTypeRecommendation.EASY -> colors.bad
        DayTypeRecommendation.REST -> colors.alert
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RecoveryStatusPill(text = "Day type: ${dayType.label}", color = tone)
            Text(
                text = "open formula",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = colors.muted,
            )
        }

        // 0..100 segmented readiness track with 40 / 60 / 80 tier ticks
        Canvas(Modifier.fillMaxWidth().height(34.dp)) {
            val inset = 4.dp.toPx()
            val barW = max(1f, size.width - inset * 2f)
            val barH = 14.dp.toPx()
            val barTop = 10.dp.toPx()
            val r = CornerRadius(4.dp.toPx(), 4.dp.toPx())

            fun xOf(v: Double): Float = inset + barW * (v.coerceIn(0.0, 100.0) / 100.0).toFloat()

            drawRoundRect(colors.rule.copy(alpha = 0.55f), Offset(inset, barTop), Size(barW, barH), r)
            // Subtle tier bands: 0-40 alert, 40-60 bad, 80-100 good
            drawRect(colors.alert.copy(alpha = 0.16f), Offset(xOf(0.0), barTop), Size(xOf(40.0) - xOf(0.0), barH))
            drawRect(colors.bad.copy(alpha = 0.16f), Offset(xOf(40.0), barTop), Size(xOf(60.0) - xOf(40.0), barH))
            drawRect(colors.good.copy(alpha = 0.18f), Offset(xOf(80.0), barTop), Size(xOf(100.0) - xOf(80.0), barH))

            for (tick in listOf(40.0, 60.0, 80.0)) {
                val tx = xOf(tick)
                drawLine(
                    colors.ink2.copy(alpha = 0.5f),
                    Offset(tx, barTop - 3.dp.toPx()),
                    Offset(tx, barTop + barH + 3.dp.toPx()),
                    strokeWidth = 0.9.dp.toPx(),
                )
            }

            val mx = xOf(score)
            drawLine(
                tone,
                Offset(mx, barTop - 6.dp.toPx()),
                Offset(mx, barTop + barH + 6.dp.toPx()),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawCircle(colors.paper, 5.dp.toPx(), Offset(mx, barTop + barH / 2f))
            drawCircle(tone, 3.6.dp.toPx(), Offset(mx, barTop + barH / 2f))
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            AxisTick("0 Rest", align = TextAlign.Start)
            AxisTick("40 Easy", align = TextAlign.Center)
            AxisTick("60 Normal", align = TextAlign.Center)
            AxisTick("80 Push", align = TextAlign.End)
        }

        Text(
            text = dayType.guidance,
            fontFamily = Obs.prose,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = colors.ink2,
        )

        // Transparent weight + subscore rows
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (f in readiness.factors) {
                val weightPct = (f.effectiveWeight * 100.0).roundToInt()
                val basePct = (f.baseWeight * 100.0).roundToInt()
                val sub = f.subscore
                val barTone = when {
                    sub == null -> colors.rule
                    sub >= 78.0 -> colors.good
                    sub >= 55.0 -> colors.chart
                    else -> colors.bad
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            text = "${f.label} (${if (f.available) "${weightPct}%" else "off / ${basePct}%"})",
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = if (f.available) colors.ink2 else colors.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = if (sub != null) "${f.detail} · ${sub.roundToInt()}" else f.detail,
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = if (f.available) colors.ink else colors.muted,
                        )
                    }
                    Canvas(Modifier.fillMaxWidth().height(5.dp)) {
                        val corner = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())
                        drawRoundRect(colors.rule.copy(alpha = 0.45f), Offset.Zero, size, corner)
                        if (sub != null) {
                            val frac = (sub / 100.0).toFloat().coerceIn(0.03f, 1f)
                            drawRoundRect(barTone, Offset.Zero, Size(size.width * frac, size.height), corner)
                        }
                    }
                }
            }
        }
    }
}

// ── 2. Overnight HR Drop Curve & Nadir Timing ────────────────────────────────────────────────

@Composable
fun OvernightHrDropChart(
    drop: OvernightHrDropSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val curve = drop.latestCurveBpm
    val latest = drop.latest ?: return
    if (curve.size < 2) return

    val loRaw = curve.min()
    val hiRaw = curve.max()
    val span = max(hiRaw - loRaw, 6.0)
    val domLo = loRaw - span * 0.14
    val domHi = hiRaw + span * 0.14
    val domSpan = max(domHi - domLo, 1.0)

    val shapeColor = when (latest.shape) {
        HrDropShape.EARLY, HrDropShape.HAMMOCK -> colors.good
        HrDropShape.DOWNWARD -> colors.bad
        HrDropShape.FLAT -> colors.alert
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RecoveryStatusPill(text = latest.shape.label, color = shapeColor)
            Text(
                text = "nadir at ${latest.nadirPct.roundToInt()}% of night",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = colors.ink2,
            )
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.width(34.dp).height(116.dp).padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("${hiRaw.roundToInt()}")
                AxisTick("${((hiRaw + loRaw) / 2.0).roundToInt()}")
                AxisTick("${loRaw.roundToInt()}")
            }

            Canvas(Modifier.weight(1f).height(116.dp)) {
                drawRecoveryPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                // Shaded ideal first-half settling window (0%..55%)
                drawRect(
                    color = colors.good.copy(alpha = 0.06f),
                    topLeft = Offset(left, top),
                    size = Size(plotW * 0.55f, plotH),
                )

                val midX = left + plotW * 0.5f
                drawLine(
                    color = colors.rule,
                    start = Offset(midX, top),
                    end = Offset(midX, bottom),
                    strokeWidth = 0.8.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)),
                )

                fun xFor(i: Int): Float = left + plotW * (i.toFloat() / (curve.size - 1).toFloat())
                fun yFor(bpm: Double): Float {
                    val norm = ((bpm - domLo) / domSpan).toFloat().coerceIn(0f, 1f)
                    return bottom - plotH * norm
                }

                val pts = curve.mapIndexed { idx, bpm -> Offset(xFor(idx), yFor(bpm)) }
                val linePath = monotonePath(pts)
                drawPath(
                    linePath,
                    colors.ink.copy(alpha = 0.88f),
                    style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )

                drop.latestNadirIndex?.let { idx ->
                    val pt = pts[idx.coerceIn(0, pts.lastIndex)]
                    drawLine(
                        shapeColor.copy(alpha = 0.65f),
                        Offset(pt.x, top),
                        Offset(pt.x, bottom),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3f)),
                    )
                    drawCircle(colors.paper, 5.dp.toPx(), pt)
                    drawCircle(shapeColor, 3.6.dp.toPx(), pt)
                }
            }
        }

        Row(Modifier.fillMaxWidth().padding(start = 34.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            AxisTick("Sleep start", align = TextAlign.Start)
            AxisTick("Mid-night", align = TextAlign.Center)
            AxisTick("Wake", align = TextAlign.End)
        }
    }
}

// ── 3. HRV Adaptation Stability (7d Rolling CV% Curve) ───────────────────────────────────────

@Composable
fun HrvStabilityChart(
    stability: HrvStabilitySummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val pts = stability.recentPoints
    if (pts.isEmpty()) return

    val maxCv = max(
        max(pts.maxOf { it.cv7Pct }, stability.baselineCvPct ?: 0.0) * 1.18,
        6.5,
    )
    val stateTone = when (stability.state) {
        HrvStabilityState.ADAPTING_WELL -> colors.good
        HrvStabilityState.STEADY -> colors.ink
        HrvStabilityState.UNABSORBED_STRESS -> colors.bad
        HrvStabilityState.OVERLOAD_WATCH -> colors.alert
        null -> colors.muted
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            stability.state?.let { RecoveryStatusPill(it.label, stateTone) }
            stability.meanDirection?.let {
                Text("7d HRV mean: $it", fontFamily = Obs.mono, fontSize = 10.sp, color = colors.ink2)
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.width(36.dp).height(112.dp).padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("%.0f%%".format(maxCv))
                AxisTick("%.0f%%".format(maxCv / 2.0))
                AxisTick("0%")
            }

            Canvas(Modifier.weight(1f).height(112.dp)) {
                drawRecoveryPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                fun yFor(cv: Double): Float {
                    val norm = (cv / max(maxCv, 1e-6)).toFloat().coerceIn(0f, 1f)
                    return bottom - plotH * norm
                }

                // Shaded calm adaptation zone (<= 4.0% CV)
                val yCalm = yFor(4.0)
                drawRect(
                    color = colors.good.copy(alpha = 0.08f),
                    topLeft = Offset(left, yCalm),
                    size = Size(plotW, max(0f, bottom - yCalm)),
                )

                // Causal personal baseline CV% dashed line
                stability.baselineCvPct?.let { base ->
                    val yb = yFor(base)
                    drawLine(
                        colors.ink2.copy(alpha = 0.55f),
                        Offset(left, yb),
                        Offset(right, yb),
                        strokeWidth = 0.9.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                    )
                }

                val coords = pts.mapIndexed { i, p ->
                    val x = if (pts.size == 1) left + plotW / 2f else left + plotW * (i.toFloat() / (pts.size - 1).toFloat())
                    Offset(x, yFor(p.cv7Pct))
                }
                if (coords.size >= 2) {
                    drawPath(
                        monotonePath(coords),
                        stateTone.copy(alpha = 0.90f),
                        style = Stroke(1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
                for (i in coords.indices) {
                    val isLast = i == coords.lastIndex
                    drawCircle(
                        color = if (isLast) stateTone else colors.chart.copy(alpha = 0.65f),
                        radius = if (isLast) 3.6.dp.toPx() else 2.dp.toPx(),
                        center = coords[i],
                    )
                }
            }
        }

        Row(Modifier.fillMaxWidth().padding(start = 36.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            AxisTick(pts.first().date.takeLast(5), align = TextAlign.Start)
            AxisTick("shaded <= 4% calm", align = TextAlign.Center)
            AxisTick(pts.last().date.takeLast(5), align = TextAlign.End)
        }
    }
}

// ── 4. Resting HR Zero-Centered Deviation Bars ───────────────────────────────────────────────

@Composable
fun RhrDeviationChart(
    rhr: RhrDeviationSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val pts = rhr.recentPoints
    if (pts.isEmpty()) return

    val maxAbs = max(pts.maxOf { abs(it.delta60Bpm) } * 1.2, 4.0)
    val stateTone = when (rhr.state) {
        RhrDeviationState.RESTED -> colors.good
        RhrDeviationState.NORMAL -> colors.ink
        RhrDeviationState.ELEVATED -> colors.bad
        RhrDeviationState.HIGH_STRAIN -> colors.alert
        null -> colors.muted
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            rhr.state?.let { RecoveryStatusPill(it.label, stateTone) }
            rhr.latestZ?.let {
                Text("%+.1f SD vs 60d base".format(it), fontFamily = Obs.mono, fontSize = 10.sp, color = colors.ink2)
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.width(38.dp).height(118.dp).padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("+%.0f".format(maxAbs))
                AxisTick("0")
                AxisTick("-%.0f".format(maxAbs))
            }

            Canvas(Modifier.weight(1f).height(118.dp)) {
                drawRecoveryPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top
                val midY = top + plotH / 2f
                val halfH = plotH / 2f

                // ±1 SD band when scale is known
                rhr.scale60Bpm?.let { sc ->
                    val hBand = (halfH * (sc / maxAbs).coerceIn(0.0, 1.0)).toFloat()
                    drawRect(
                        color = colors.rule.copy(alpha = 0.40f),
                        topLeft = Offset(left, midY - hBand),
                        size = Size(plotW, hBand * 2f),
                    )
                }

                // Zero baseline
                drawLine(colors.ink2.copy(alpha = 0.55f), Offset(left, midY), Offset(right, midY), strokeWidth = 0.9.dp.toPx())

                val slotW = plotW / max(pts.size, 1).toFloat()
                val barW = min(13.dp.toPx(), max(4.dp.toPx(), slotW * 0.62f))
                val radius = CornerRadius(2.dp.toPx(), 2.dp.toPx())

                pts.forEachIndexed { idx, p ->
                    val cx = left + slotW * (idx + 0.5f)
                    val x0 = cx - barW / 2f
                    val mag = (halfH * (abs(p.delta60Bpm) / maxAbs).coerceIn(0.0, 1.0)).toFloat()
                    val tone = when {
                        p.zScore >= 2.0 -> colors.alert
                        p.zScore >= 1.0 -> colors.bad
                        p.zScore <= -0.5 -> colors.good
                        else -> colors.chart.copy(alpha = 0.72f)
                    }
                    if (mag < 1.5.dp.toPx()) {
                        drawCircle(tone, 1.8.dp.toPx(), Offset(cx, midY))
                    } else if (p.delta60Bpm >= 0.0) {
                        drawRoundRect(tone, Offset(x0, midY - mag), Size(barW, mag), radius)
                    } else {
                        drawRoundRect(tone, Offset(x0, midY), Size(barW, mag), radius)
                    }
                }
            }
        }

        Row(Modifier.fillMaxWidth().padding(start = 38.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            AxisTick(pts.first().date.takeLast(5), align = TextAlign.Start)
            AxisTick("bpm vs causal 60d median", align = TextAlign.Center)
            AxisTick(pts.last().date.takeLast(5), align = TextAlign.End)
        }
    }
}

// ── 5. Foster Training Monotony & 7-Day Load Contrast Bars ───────────────────────────────────

@Composable
fun FosterMonotonyChart(
    foster: FosterMonotonySummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val loads = foster.windowLoads
    val monotony = foster.latestMonotony ?: return
    if (loads.isEmpty()) return

    val tone = when (foster.state) {
        MonotonyState.WELL_VARIED -> colors.good
        MonotonyState.MODERATE -> colors.bad
        MonotonyState.HIGH_MONOTONY -> colors.alert
        null -> colors.muted
    }

    val maxLoad = max(loads.maxOf { it.load } * 1.15, 1.0)
    val meanLoad = foster.latestMeanLoad ?: 0.0

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            foster.state?.let { RecoveryStatusPill(it.label, tone) }
            Text(
                text = if (foster.isConstantLoad) "constant load (> 2.0)" else "warn > 2.0 (Foster)",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = colors.muted,
            )
        }

        // 7-day load contrast bars with mean dashed line
        Canvas(Modifier.fillMaxWidth().height(92.dp)) {
            drawRecoveryPlotBox(colors)
            val padX = 10.dp.toPx()
            val padY = 10.dp.toPx()
            val left = padX
            val right = max(left + 1f, size.width - padX)
            val top = padY
            val bottom = max(top + 1f, size.height - padY)
            val plotW = right - left
            val plotH = bottom - top

            val meanY = bottom - (plotH * (meanLoad / maxLoad).coerceIn(0.0, 1.0)).toFloat()
            drawLine(
                colors.ink2.copy(alpha = 0.5f),
                Offset(left, meanY),
                Offset(right, meanY),
                strokeWidth = 0.9.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
            )

            val slotW = plotW / max(loads.size, 1).toFloat()
            val barW = min(24.dp.toPx(), max(8.dp.toPx(), slotW * 0.58f))
            val radius = CornerRadius(3.dp.toPx(), 3.dp.toPx())

            loads.forEachIndexed { idx, d ->
                val cx = left + slotW * (idx + 0.5f)
                val h = max(2.dp.toPx(), (plotH * (d.load / maxLoad).coerceIn(0.0, 1.0)).toFloat())
                val barColor = if (d.load >= meanLoad * 1.15) colors.ink else colors.chart.copy(alpha = 0.65f)
                drawRoundRect(barColor, Offset(cx - barW / 2f, bottom - h), Size(barW, h), radius)
            }
        }

        // Monotony gauge (0.0 .. 3.0+) with 1.5 and 2.0 ticks
        Canvas(Modifier.fillMaxWidth().height(26.dp)) {
            val inset = 4.dp.toPx()
            val barW = max(1f, size.width - inset * 2f)
            val barH = 10.dp.toPx()
            val barTop = 8.dp.toPx()
            val r = CornerRadius(3.dp.toPx(), 3.dp.toPx())

            fun xOf(m: Double): Float = inset + barW * (m.coerceIn(0.0, 3.0) / 3.0).toFloat()

            drawRoundRect(colors.rule.copy(alpha = 0.55f), Offset(inset, barTop), Size(barW, barH), r)
            drawRect(colors.good.copy(alpha = 0.22f), Offset(xOf(0.0), barTop), Size(xOf(1.5) - xOf(0.0), barH))
            drawRect(colors.bad.copy(alpha = 0.22f), Offset(xOf(1.5), barTop), Size(xOf(2.0) - xOf(1.5), barH))
            drawRect(colors.alert.copy(alpha = 0.24f), Offset(xOf(2.0), barTop), Size(xOf(3.0) - xOf(2.0), barH))

            val xWarn = xOf(2.0)
            drawLine(colors.alert, Offset(xWarn, barTop - 3.dp.toPx()), Offset(xWarn, barTop + barH + 3.dp.toPx()), 1.2.dp.toPx())

            val mx = xOf(monotony)
            drawCircle(colors.paper, 4.8.dp.toPx(), Offset(mx, barTop + barH / 2f))
            drawCircle(tone, 3.5.dp.toPx(), Offset(mx, barTop + barH / 2f))
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            AxisTick("0.0 varied", align = TextAlign.Start)
            AxisTick("1.5", align = TextAlign.Center)
            AxisTick("2.0 limit", align = TextAlign.Center)
            AxisTick("3.0+", align = TextAlign.End)
        }
    }
}

// ── 6. Banister / Coggan Fitness (CTL), Fatigue (ATL) & Form (TSB) PMC Chart ─────────────────

@Composable
fun BanisterPmcChart(
    pmc: BanisterPmcSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val pts = pmc.recentPoints
    if (pts.size < 2) return

    val allVals = pts.flatMap { listOf(it.ctl, it.atl) }
    val loRaw = allVals.min()
    val hiRaw = allVals.max()
    val span = max(hiRaw - loRaw, 10.0)
    val domLo = max(0.0, loRaw - span * 0.14)
    val domHi = hiRaw + span * 0.14
    val domSpan = max(domHi - domLo, 1.0)

    val formTone = when (pmc.formState) {
        PmcFormState.FRESH, PmcFormState.RACE_READY -> colors.good
        PmcFormState.NEUTRAL -> colors.ink
        PmcFormState.PRODUCTIVE -> colors.deep
        PmcFormState.HEAVY_FATIGUE -> colors.alert
        null -> colors.muted
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            pmc.formState?.let { RecoveryStatusPill(it.label, formTone) }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LegendItem(colors.deep, "CTL 42d")
                LegendItem(colors.bad, "ATL 7d")
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.width(34.dp).height(126.dp).padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("${domHi.roundToInt()}")
                AxisTick("${((domHi + domLo) / 2.0).roundToInt()}")
                AxisTick("${domLo.roundToInt()}")
            }

            Canvas(Modifier.weight(1f).height(126.dp)) {
                drawRecoveryPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                fun xFor(i: Int): Float = left + plotW * (i.toFloat() / (pts.size - 1).toFloat())
                fun yFor(v: Double): Float {
                    val norm = ((v - domLo) / domSpan).toFloat().coerceIn(0f, 1f)
                    return bottom - plotH * norm
                }

                val ctlCoords = pts.mapIndexed { i, p -> Offset(xFor(i), yFor(p.ctl)) }
                val atlCoords = pts.mapIndexed { i, p -> Offset(xFor(i), yFor(p.atl)) }

                // Subtle segment fill between CTL and ATL (green when CTL >= ATL, orange when ATL > CTL)
                for (i in 0 until pts.lastIndex) {
                    val seg = Path().apply {
                        moveTo(ctlCoords[i].x, ctlCoords[i].y)
                        lineTo(ctlCoords[i + 1].x, ctlCoords[i + 1].y)
                        lineTo(atlCoords[i + 1].x, atlCoords[i + 1].y)
                        lineTo(atlCoords[i].x, atlCoords[i].y)
                        close()
                    }
                    val fresh = (pts[i].ctl + pts[i + 1].ctl) >= (pts[i].atl + pts[i + 1].atl)
                    drawPath(seg, (if (fresh) colors.good else colors.bad).copy(alpha = 0.14f))
                }

                drawPath(
                    monotonePath(ctlCoords),
                    colors.deep,
                    style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                drawPath(
                    monotonePath(atlCoords),
                    colors.bad,
                    style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                drawCircle(colors.deep, 3.dp.toPx(), ctlCoords.last())
                drawCircle(colors.bad, 3.dp.toPx(), atlCoords.last())
            }
        }

        Row(Modifier.fillMaxWidth().padding(start = 34.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            AxisTick(pts.first().date.takeLast(5), align = TextAlign.Start)
            AxisTick(if (pmc.highRampWarning) "high 7d ramp (> +7)" else "load index (${pmc.loadSource.label})", align = TextAlign.Center)
            AxisTick(pts.last().date.takeLast(5), align = TextAlign.End)
        }
    }
}

// ── 7. Strain vs Recovery Diverging Z-Score Bars ─────────────────────────────────────────────

@Composable
fun StrainRecoveryChart(
    balance: StrainRecoverySummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val strainZ = balance.strain3dZ ?: return
    val recZ = balance.recovery3dZ ?: return
    val state = balance.state ?: return

    val stateTone = when (state) {
        StrainRecoveryState.SUPERCOMPENSATED, StrainRecoveryState.ABSORBING_WELL -> colors.good
        StrainRecoveryState.BALANCED -> colors.ink
        StrainRecoveryState.UNABSORBED_LOAD -> colors.alert
        StrainRecoveryState.NON_TRAINING_STRAIN -> colors.bad
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RecoveryStatusPill(state.label, stateTone)
            Text("3d window vs 28d base", fontFamily = Obs.mono, fontSize = 10.sp, color = colors.muted)
        }

        DivergingZBarRow(
            label = "External strain (${balance.loadSource.label})",
            z = strainZ,
            positiveColor = colors.bad,
            negativeColor = colors.chart,
        )
        DivergingZBarRow(
            label = "Internal recovery (HRV + RHR)",
            z = recZ,
            positiveColor = colors.good,
            negativeColor = colors.alert,
        )

        // Compact 14-day balance gap dots
        val pts = balance.recentPoints
        if (pts.size >= 2) {
            Canvas(Modifier.fillMaxWidth().height(34.dp)) {
                val padX = 6.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val midY = size.height / 2f
                val maxAmp = size.height * 0.38f

                drawLine(colors.rule, Offset(left, midY), Offset(right, midY), strokeWidth = 0.8.dp.toPx())
                val slotW = (right - left) / max(pts.size - 1, 1).toFloat()
                pts.forEachIndexed { i, p ->
                    val cx = left + slotW * i
                    val cy = midY - (p.balanceGap.coerceIn(-2.5, 2.5) / 2.5).toFloat() * maxAmp
                    val dotColor = when {
                        p.balanceGap >= 0.4 -> colors.good
                        p.balanceGap <= -0.6 -> colors.alert
                        else -> colors.chart
                    }
                    drawLine(dotColor.copy(alpha = 0.45f), Offset(cx, midY), Offset(cx, cy), strokeWidth = 1.5.dp.toPx())
                    drawCircle(dotColor, if (i == pts.lastIndex) 3.4.dp.toPx() else 2.2.dp.toPx(), Offset(cx, cy))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                AxisTick(pts.first().date.takeLast(5), align = TextAlign.Start)
                AxisTick("daily recovery minus strain", align = TextAlign.Center)
                AxisTick(pts.last().date.takeLast(5), align = TextAlign.End)
            }
        }
    }
}

@Composable
private fun DivergingZBarRow(
    label: String,
    z: Double,
    positiveColor: Color,
    negativeColor: Color,
) {
    val colors = Obs.colors
    val tone = if (z >= 0.0) positiveColor else negativeColor
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, fontFamily = Obs.mono, fontSize = 10.sp, color = colors.ink2)
            Text("%+.2f SD".format(z), fontFamily = Obs.mono, fontSize = 11.sp, fontWeight = FontWeight.Medium, color = tone)
        }
        Canvas(Modifier.fillMaxWidth().height(12.dp)) {
            val midX = size.width / 2f
            val r = CornerRadius(3.dp.toPx(), 3.dp.toPx())
            drawRoundRect(colors.rule.copy(alpha = 0.45f), Offset.Zero, size, r)
            drawLine(colors.ink2.copy(alpha = 0.6f), Offset(midX, 0f), Offset(midX, size.height), strokeWidth = 1.dp.toPx())

            val frac = (abs(z).coerceIn(0.0, 2.5) / 2.5).toFloat()
            val barW = max(3.dp.toPx(), (size.width / 2f) * frac)
            val startX = if (z >= 0.0) midX else midX - barW
            drawRoundRect(tone.copy(alpha = 0.85f), Offset(startX, 1.dp.toPx()), Size(barW, size.height - 2.dp.toPx()), r)
        }
    }
}

// ── 8. Recovery Streaks 21-Night Tile Strip ──────────────────────────────────────────────────

@Composable
fun RecoveryStreaksChart(
    streaks: RecoveryStreaksSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val nights = streaks.recentNights
    if (nights.isEmpty()) return

    val statusText = when {
        streaks.currentStreak > 0 -> "${streaks.currentStreak} night recovered streak"
        streaks.currentStrainStreak >= 2 -> "${streaks.currentStrainStreak} strained nights in a row"
        else -> "Strained last night"
    }
    val statusTone = when {
        streaks.currentStreak >= 3 -> colors.good
        streaks.currentStreak > 0 -> colors.ink
        streaks.currentStrainStreak >= 3 -> colors.alert
        else -> colors.bad
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RecoveryStatusPill(statusText, statusTone)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LegendItem(colors.good, "on base")
                LegendItem(colors.bad, "strained")
            }
        }

        Canvas(Modifier.fillMaxWidth().height(34.dp)) {
            drawRecoveryPlotBox(colors)
            val padX = 8.dp.toPx()
            val padY = 7.dp.toPx()
            val left = padX
            val plotW = max(1f, size.width - padX * 2f)
            val tileH = max(4f, size.height - padY * 2f)
            val n = nights.size
            val gap = 3.dp.toPx()
            val tileW = max(4.dp.toPx(), (plotW - gap * (n - 1)) / n.toFloat())
            val radius = CornerRadius(3.dp.toPx(), 3.dp.toPx())

            nights.forEachIndexed { i, night ->
                val x = left + i * (tileW + gap)
                val tone = when {
                    night.recovered -> colors.good.copy(alpha = if (i == nights.lastIndex) 0.95f else 0.72f)
                    !night.hrvOk && !night.rhrOk -> colors.alert.copy(alpha = 0.88f)
                    else -> colors.bad.copy(alpha = 0.78f)
                }
                drawRoundRect(tone, Offset(x, padY), Size(tileW, tileH), radius)
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            AxisTick(nights.first().date.takeLast(5), align = TextAlign.Start)
            AxisTick("each block = 1 night (causal SWC + RHR)", align = TextAlign.Center)
            AxisTick(nights.last().date.takeLast(5), align = TextAlign.End)
        }
    }
}

// ── 9. Parasympathetic Rebound Impulse-Response Curve ────────────────────────────────────────

@Composable
fun ReboundCurveChart(
    rebound: ReboundSpeedSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val d1 = rebound.avgDay1Pct ?: return
    val state = rebound.state ?: return

    val tone = when (state) {
        ReboundSpeedState.FAST -> colors.good
        ReboundSpeedState.TYPICAL -> colors.ink
        ReboundSpeedState.SLOW -> colors.bad
        ReboundSpeedState.DELAYED -> colors.alert
    }

    val steps = buildList {
        add("Base" to 100.0)
        add("D+1" to d1)
        rebound.avgDay2Pct?.let { add("D+2" to it) }
        rebound.avgDay3Pct?.let { add("D+3" to it) }
    }

    val vals = steps.map { it.second }
    val lo = min(vals.min() - 6.0, 82.0)
    val hi = max(vals.max() + 6.0, 108.0)
    val span = max(hi - lo, 12.0)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RecoveryStatusPill(state.label, tone)
            Text("n = ${rebound.eventCount} high-load events", fontFamily = Obs.mono, fontSize = 10.sp, color = colors.muted)
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.width(36.dp).height(112.dp).padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("%.0f%%".format(hi))
                AxisTick("100%")
                AxisTick("%.0f%%".format(lo))
            }

            Canvas(Modifier.weight(1f).height(112.dp)) {
                drawRecoveryPlotBox(colors)
                val padX = 16.dp.toPx()
                val padY = 12.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                fun yFor(pct: Double): Float {
                    val norm = ((pct - lo) / span).toFloat().coerceIn(0f, 1f)
                    return bottom - plotH * norm
                }

                // 100% baseline and 95% recovery threshold
                val y100 = yFor(100.0)
                val y95 = yFor(95.0)
                drawRect(
                    color = colors.good.copy(alpha = 0.08f),
                    topLeft = Offset(left, top),
                    size = Size(plotW, max(0f, y95 - top)),
                )
                drawLine(
                    colors.ink2.copy(alpha = 0.55f),
                    Offset(left, y100),
                    Offset(right, y100),
                    strokeWidth = 0.9.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                )

                val coords = steps.mapIndexed { i, (_, v) ->
                    val x = if (steps.size == 1) left + plotW / 2f else left + plotW * (i.toFloat() / (steps.size - 1).toFloat())
                    Offset(x, yFor(v))
                }

                if (coords.size >= 2) {
                    val path = Path().apply {
                        moveTo(coords[0].x, coords[0].y)
                        for (i in 1 until coords.size) lineTo(coords[i].x, coords[i].y)
                    }
                    drawPath(
                        path,
                        tone.copy(alpha = 0.90f),
                        style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
                coords.forEachIndexed { i, pt ->
                    val dotColor = if (steps[i].second >= 95.0) colors.good else colors.bad
                    drawCircle(colors.paper, 5.dp.toPx(), pt)
                    drawCircle(if (i == 0) colors.ink else dotColor, 3.6.dp.toPx(), pt)
                }
            }
        }

        Row(Modifier.fillMaxWidth().padding(start = 36.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            for ((lbl, v) in steps) {
                AxisTick("$lbl ${v.roundToInt()}%", align = TextAlign.Center)
            }
        }
    }
}
