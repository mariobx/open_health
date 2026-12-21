package md.thomas.openoura.cards.body

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsColors
import md.thomas.openoura.ui.fmt
import md.thomas.openoura.ui.monotonePath
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Quiet Ink dependency-free Compose `Canvas` visualizations for the Body domain.
 *
 * All readouts use US Imperial units (`°F`, `±°F`, `lbs`, `ft/in`, `ft²`, `gal`, `kcal`) and
 * handle sparse, single point, or flat series without dividing by zero.
 */

private fun DrawScope.drawBodyPlotBox(colors: ObsColors) {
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

private fun DrawScope.drawBodyGuides(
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

// ── 1. Live Skin Temperature Range Gauge (°F) ───────────────────────────────────────────────

@Composable
fun LiveSkinTempGaugeChart(
    data: LiveSkinTempResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val latest = data.latestF ?: return
    val minF = data.dayMinF ?: latest
    val maxF = data.dayMaxF ?: latest
    val medF = data.dayMedianF ?: latest

    val domLo = floor(min(86.0, minF - 1.5))
    val domHi = max(100.0, maxF + 1.5)
    val domSpan = max(domHi - domLo, 4.0)

    val dotColor = when (data.peripheralBand) {
        "warm periphery" -> colors.bad
        "cool periphery" -> colors.deep
        else -> colors.ink
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Canvas(Modifier.fillMaxWidth().height(36.dp)) {
            val padX = 8.dp.toPx()
            val left = padX
            val right = max(left + 1f, size.width - padX)
            val plotW = right - left
            val midY = size.height / 2f

            fun xOf(tempF: Double): Float {
                val frac = ((tempF - domLo) / domSpan).coerceIn(0.0, 1.0)
                return left + (plotW * frac).toFloat()
            }

            // Full track hairline
            drawLine(
                color = colors.rule,
                start = Offset(left, midY),
                end = Offset(right, midY),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round,
            )

            // Typical distal finger skin range (89.6 to 98.6°F)
            val typX0 = xOf(DISTAL_TYPICAL_LOW_F)
            val typX1 = xOf(DISTAL_TYPICAL_HIGH_F)
            drawRoundRect(
                color = colors.chart.copy(alpha = 0.14f),
                topLeft = Offset(typX0, midY - 7.dp.toPx()),
                size = Size(max(2f, typX1 - typX0), 14.dp.toPx()),
                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
            )

            // Today's observed min to max span
            val obsX0 = xOf(minF)
            val obsX1 = xOf(maxF)
            val barH = 6.dp.toPx()
            drawRoundRect(
                color = colors.ink2.copy(alpha = 0.42f),
                topLeft = Offset(obsX0, midY - barH / 2f),
                size = Size(max(3.dp.toPx(), obsX1 - obsX0), barH),
                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
            )

            // Today's median tick
            val mx = xOf(medF)
            drawLine(
                color = colors.ink,
                start = Offset(mx, midY - 8.dp.toPx()),
                end = Offset(mx, midY + 8.dp.toPx()),
                strokeWidth = 1.4.dp.toPx(),
                cap = StrokeCap.Round,
            )

            // Latest reading dot
            val lx = xOf(latest)
            drawCircle(color = colors.paper, radius = 6.dp.toPx(), center = Offset(lx, midY))
            drawCircle(color = dotColor, radius = 4.6.dp.toPx(), center = Offset(lx, midY))
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            AxisTick("${"%.0f".format(domLo)}°F", align = TextAlign.Start)
            AxisTick("typical 89.6 to 98.6°F", align = TextAlign.Center)
            AxisTick("${"%.0f".format(domHi)}°F", align = TextAlign.End)
        }
    }
}

// ── 4. Thermal Stability & 7-Day Slope Chart (°F) ───────────────────────────────────────────

@Composable
fun ThermalStabilityChart(
    data: ThermalStabilityResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val pts = data.points
    if (pts.isEmpty()) return

    val mean = data.meanF ?: pts.map { it.tempF }.average()
    val sd = data.sdF ?: 0.0
    val allY = pts.map { it.tempF } + listOfNotNull(
        mean - sd,
        mean + sd,
        data.trendStartF,
        data.trendEndF,
    )
    val rawLo = allY.min()
    val rawHi = allY.max()
    val span = max(rawHi - rawLo, 1.0)
    val domLo = rawLo - span * 0.16
    val domHi = rawHi + span * 0.16
    val domSpan = max(domHi - domLo, 1.0)

    val slopeColor = when {
        data.slopeFPerWeek != null && data.slopeFPerWeek >= 0.7 -> colors.bad
        data.slopeFPerWeek != null && data.slopeFPerWeek <= -0.7 -> colors.deep
        else -> colors.ink
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(42.dp)
                    .height(118.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("%.1f°".format(domHi))
                AxisTick("%.1f°".format((domHi + domLo) / 2.0))
                AxisTick("%.1f°".format(domLo))
            }

            Canvas(Modifier.weight(1f).height(118.dp)) {
                drawBodyPlotBox(colors)
                val padX = 10.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                drawBodyGuides(left, right, top, bottom, colors.rule)

                fun xFor(idx: Int): Float =
                    if (pts.size == 1) left + plotW / 2f
                    else left + plotW * (idx.toFloat() / (pts.size - 1).toFloat())

                fun yFor(tempF: Double): Float {
                    val frac = ((tempF - domLo) / domSpan).coerceIn(0.0, 1.0)
                    return bottom - (plotH * frac).toFloat()
                }

                // ±1 SD stability envelope
                if (sd > 1e-6) {
                    val yHi = yFor(mean + sd)
                    val yLo = yFor(mean - sd)
                    drawRect(
                        color = colors.chart.copy(alpha = 0.12f),
                        topLeft = Offset(left, min(yHi, yLo)),
                        size = Size(plotW, max(1f, abs(yLo - yHi))),
                    )
                }

                // Dashed 14-night mean line
                val yMean = yFor(mean)
                drawLine(
                    color = colors.muted.copy(alpha = 0.6f),
                    start = Offset(left, yMean),
                    end = Offset(right, yMean),
                    strokeWidth = 0.9.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                )

                // Nightly curve + points
                val offsets = pts.mapIndexed { i, p -> Offset(xFor(i), yFor(p.tempF)) }
                if (offsets.size >= 2) {
                    drawPath(
                        path = monotonePath(offsets),
                        color = colors.chart.copy(alpha = 0.65f),
                        style = Stroke(1.3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
                offsets.forEachIndexed { idx, pt ->
                    val in7d = pts[idx].in7dWindow
                    drawCircle(
                        color = if (in7d) colors.ink else colors.chart.copy(alpha = 0.65f),
                        radius = if (idx == offsets.lastIndex) 3.4.dp.toPx() else 2.2.dp.toPx(),
                        center = pt,
                    )
                }

                // Fitted 7-day OLS slope line
                val sIdx = data.trendStartIndex
                val eIdx = data.trendEndIndex
                val sVal = data.trendStartF
                val eVal = data.trendEndF
                if (sIdx != null && eIdx != null && sVal != null && eVal != null &&
                    sIdx in pts.indices && eIdx in pts.indices && eIdx > sIdx
                ) {
                    drawLine(
                        color = slopeColor,
                        start = Offset(xFor(sIdx), yFor(sVal)),
                        end = Offset(xFor(eIdx), yFor(eVal)),
                        strokeWidth = 2.0.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 42.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AxisTick(pts.first().date.takeLast(5), align = TextAlign.Start)
            AxisTick("Avg ${"%.1f".format(mean)}°F (±1 SD band)", align = TextAlign.Center)
            AxisTick(pts.last().date.takeLast(5), align = TextAlign.End)
        }
    }
}

// ── 5. Overnight Skin Temperature Curve (Krauchi 2007) ──────────────────────────────────────

@Composable
fun OvernightTempCurveChart(
    data: OvernightTempCurveResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val vals = data.tempsF
    if (vals.size < 2) return

    val allY = vals + data.compositeMedianF
    val rawLo = allY.min()
    val rawHi = allY.max()
    val span = max(rawHi - rawLo, 0.8)
    val domLo = rawLo - span * 0.14
    val domHi = rawHi + span * 0.14
    val domSpan = max(domHi - domLo, 0.8)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 42.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AxisTick("onset", align = TextAlign.Start)
            AxisTick("plateau", align = TextAlign.Center)
            AxisTick("pre wake", align = TextAlign.End)
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(42.dp)
                    .height(118.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("%.1f°".format(domHi))
                AxisTick("%.1f°".format((domHi + domLo) / 2.0))
                AxisTick("%.1f°".format(domLo))
            }

            Canvas(Modifier.weight(1f).height(118.dp)) {
                drawBodyPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                drawBodyGuides(left, right, top, bottom, colors.rule)

                fun xForFrac(f: Double): Float = left + (plotW * f.coerceIn(0.0, 1.0)).toFloat()
                fun yFor(tempF: Double): Float {
                    val frac = ((tempF - domLo) / domSpan).coerceIn(0.0, 1.0)
                    return bottom - (plotH * frac).toFloat()
                }

                // Vertical phase guides at 25% and 75% of the observed span
                val spanW = max(0.01, data.spanEnd - data.spanStart)
                val dash = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))
                for (q in listOf(0.25, 0.75)) {
                    val qx = xForFrac(data.spanStart + spanW * q)
                    drawLine(
                        color = colors.rule.copy(alpha = 0.8f),
                        start = Offset(qx, top),
                        end = Offset(qx, bottom),
                        strokeWidth = 0.8.dp.toPx(),
                        pathEffect = dash,
                    )
                }

                // Plateau median horizontal guide
                data.plateauMedianF?.let { pMed ->
                    val py = yFor(pMed)
                    drawLine(
                        color = colors.muted.copy(alpha = 0.55f),
                        start = Offset(xForFrac(data.spanStart), py),
                        end = Offset(xForFrac(data.spanEnd), py),
                        strokeWidth = 0.9.dp.toPx(),
                        pathEffect = dash,
                    )
                }

                // Optional multi-night composite median overlay
                if (data.compositeMedianF.size >= 2) {
                    val cPts = data.compositeMedianF.mapIndexed { i, v ->
                        val frac = i.toDouble() / (data.compositeMedianF.size - 1).toDouble()
                        Offset(xForFrac(frac), yFor(v))
                    }
                    drawPath(
                        path = monotonePath(cPts),
                        color = colors.muted.copy(alpha = 0.55f),
                        style = Stroke(
                            width = 1.1.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                        ),
                    )
                }

                // Latest night curve placed inside [spanStart, spanEnd]
                val pts = vals.mapIndexed { i, v ->
                    val frac = data.spanStart + spanW * (i.toDouble() / (vals.size - 1).toDouble())
                    Offset(xForFrac(frac), yFor(v))
                }
                val curve = monotonePath(pts)
                val area = Path().apply {
                    addPath(curve)
                    lineTo(pts.last().x, bottom)
                    lineTo(pts.first().x, bottom)
                    close()
                }
                drawPath(area, colors.chart.copy(alpha = 0.12f))
                drawPath(
                    path = curve,
                    color = colors.ink.copy(alpha = 0.9f),
                    style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                drawCircle(color = colors.ink, radius = 2.6.dp.toPx(), center = pts.first())
                drawCircle(color = colors.ink, radius = 2.8.dp.toPx(), center = pts.last())
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 42.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AxisTick(data.startLabel ?: "bed", align = TextAlign.Start)
            AxisTick(data.nightDate?.takeLast(5) ?: "", align = TextAlign.Center)
            AxisTick(data.endLabel ?: "wake", align = TextAlign.End)
        }
    }
}

// ── 6. Nocturnal Respiratory Rate Trend Chart ───────────────────────────────────────────────

@Composable
fun RespiratoryRateTrendChart(
    data: RespiratoryRateResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val pts = data.points
    if (pts.isEmpty()) return

    val allY = pts.map { it.breathRate } + listOfNotNull(
        data.causalBaselineRpm,
        ADULT_SLEEP_RR_LOW_RPM,
        ADULT_SLEEP_RR_HIGH_RPM,
    )
    val domLo = max(6.0, floor(allY.min() - 1.0))
    val domHi = min(40.0, allY.max() + 1.0)
    val domSpan = max(domHi - domLo, 4.0)

    val latestAccent = when (data.status) {
        "outside typical adult range", "above personal baseline" -> colors.bad
        "below personal baseline" -> colors.deep
        else -> colors.ink
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(34.dp)
                    .height(118.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("%.0f".format(domHi))
                AxisTick("%.0f".format((domHi + domLo) / 2.0))
                AxisTick("%.0f".format(domLo))
            }

            Canvas(Modifier.weight(1f).height(118.dp)) {
                drawBodyPlotBox(colors)
                val padX = 10.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                drawBodyGuides(left, right, top, bottom, colors.rule)

                fun xFor(idx: Int): Float =
                    if (pts.size == 1) left + plotW / 2f
                    else left + plotW * (idx.toFloat() / (pts.size - 1).toFloat())

                fun yFor(rpm: Double): Float {
                    val frac = ((rpm - domLo) / domSpan).coerceIn(0.0, 1.0)
                    return bottom - (plotH * frac).toFloat()
                }

                // Healthy adult sleep reference band (12 to 20 br/min)
                val bandTop = yFor(ADULT_SLEEP_RR_HIGH_RPM)
                val bandBot = yFor(ADULT_SLEEP_RR_LOW_RPM)
                drawRect(
                    color = colors.good.copy(alpha = 0.08f),
                    topLeft = Offset(left, min(bandTop, bandBot)),
                    size = Size(plotW, max(1f, abs(bandBot - bandTop))),
                )

                // Causal personal baseline or multi night average guide
                val avgRpmGuide = data.causalBaselineRpm ?: pts.map { it.breathRate }.average()
                if (avgRpmGuide.isFinite()) {
                    val by = yFor(avgRpmGuide)
                    drawLine(
                        color = colors.ink2.copy(alpha = 0.58f),
                        start = Offset(left, by),
                        end = Offset(right, by),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                    )
                }

                val offsets = pts.mapIndexed { i, p -> Offset(xFor(i), yFor(p.breathRate)) }
                if (offsets.size >= 2) {
                    drawPath(
                        path = monotonePath(offsets),
                        color = colors.ink.copy(alpha = 0.82f),
                        style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
                offsets.forEachIndexed { idx, pt ->
                    val isLast = idx == offsets.lastIndex
                    if (isLast) {
                        drawCircle(color = colors.paper, radius = 4.6.dp.toPx(), center = pt)
                        drawCircle(color = latestAccent, radius = 3.6.dp.toPx(), center = pt)
                    } else {
                        drawCircle(color = colors.chart, radius = 2.1.dp.toPx(), center = pt)
                    }
                }
            }
        }

        val avgRpm = pts.map { it.breathRate }.average()
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 34.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AxisTick(pts.first().date.takeLast(5), align = TextAlign.Start)
            AxisTick("Avg ${"%.1f".format(avgRpm)} br/m (adult 12 to 20)", align = TextAlign.Center)
            AxisTick(pts.last().date.takeLast(5), align = TextAlign.End)
        }
    }
}

// ── 7. Respiratory Rate Delta Corridor Bars (±br/min) ───────────────────────────────────────

@Composable
fun RespiratoryDeltaCorridorChart(
    data: RespiratoryStabilityResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val bars = data.deltaBars
    if (bars.isEmpty()) return

    val maxAbs = max(bars.maxOf { abs(it.deltaRpm) } * 1.18, 2.0)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(40.dp)
                    .height(114.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("+%.1f".format(maxAbs))
                AxisTick("0.0")
                AxisTick("-%.1f".format(maxAbs))
            }

            Canvas(Modifier.weight(1f).height(114.dp)) {
                drawBodyPlotBox(colors)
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

                // ±1.5 br/min shift threshold dashed guides
                val dash = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))
                val threshOff = (halfH * (RR_SHIFT_THRESHOLD_RPM / maxAbs).coerceIn(0.0, 1.0)).toFloat()
                drawLine(
                    color = colors.bad.copy(alpha = 0.45f),
                    start = Offset(left, midY - threshOff),
                    end = Offset(right, midY - threshOff),
                    strokeWidth = 0.9.dp.toPx(),
                    pathEffect = dash,
                )
                drawLine(
                    color = colors.deep.copy(alpha = 0.35f),
                    start = Offset(left, midY + threshOff),
                    end = Offset(right, midY + threshOff),
                    strokeWidth = 0.9.dp.toPx(),
                    pathEffect = dash,
                )

                // Zero baseline + average delta line
                drawLine(
                    color = colors.ink2.copy(alpha = 0.55f),
                    start = Offset(left, midY),
                    end = Offset(right, midY),
                    strokeWidth = 0.9.dp.toPx(),
                )
                val avgDelta = bars.map { it.deltaRpm }.average()
                if (avgDelta.isFinite() && abs(avgDelta) > 0.03) {
                    val avgOff = (halfH * (avgDelta / maxAbs).coerceIn(-1.0, 1.0)).toFloat()
                    drawLine(
                        color = colors.ink.copy(alpha = 0.60f),
                        start = Offset(left, midY - avgOff),
                        end = Offset(right, midY - avgOff),
                        strokeWidth = 0.95.dp.toPx(),
                        pathEffect = dash,
                    )
                }

                val n = bars.size
                val slotW = plotW / max(n, 1).toFloat()
                val barW = min(14.dp.toPx(), max(4.dp.toPx(), slotW * 0.58f))
                val corner = CornerRadius(2.dp.toPx(), 2.dp.toPx())

                bars.forEachIndexed { idx, item ->
                    val cx = left + slotW * (idx + 0.5f)
                    val x0 = cx - barW / 2f
                    val magH = (halfH * (abs(item.deltaRpm) / maxAbs).coerceIn(0.0, 1.0)).toFloat()
                    val barColor = when {
                        item.deltaRpm >= RR_SHIFT_THRESHOLD_RPM -> colors.bad
                        item.deltaRpm <= -RR_SHIFT_THRESHOLD_RPM -> colors.deep.copy(alpha = 0.75f)
                        else -> colors.chart.copy(alpha = 0.75f)
                    }
                    if (magH < 1.5.dp.toPx()) {
                        drawCircle(color = barColor, radius = 1.6.dp.toPx(), center = Offset(cx, midY))
                    } else if (item.deltaRpm >= 0.0) {
                        drawRoundRect(
                            color = barColor,
                            topLeft = Offset(x0, midY - magH),
                            size = Size(barW, magH),
                            cornerRadius = corner,
                        )
                    } else {
                        drawRoundRect(
                            color = barColor,
                            topLeft = Offset(x0, midY),
                            size = Size(barW, magH),
                            cornerRadius = corner,
                        )
                    }
                }
            }
        }

        val avgDelta = bars.map { it.deltaRpm }.average()
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 40.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AxisTick(bars.first().date.takeLast(5), align = TextAlign.Start)
            AxisTick("Avg ${"%+.2f".format(avgDelta)} · dashed ±1.5 br/m", align = TextAlign.Center)
            AxisTick(bars.last().date.takeLast(5), align = TextAlign.End)
        }
    }
}

// ── 8. Nightly Blood Oxygen (SpO2) Mean + Nadir Range Chart ─────────────────────────────────

@Composable
fun BloodOxygenRangeChart(
    data: BloodOxygenSummaryResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val nights = data.nights
    if (nights.isEmpty()) return

    val minObserved = nights.minOf { it.minPct ?: it.meanPct }
    val domLo = max(70.0, min(88.0, floor(minObserved - 2.0)))
    val domHi = 100.0
    val domSpan = max(domHi - domLo, 6.0)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(36.dp)
                    .height(118.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("100%")
                AxisTick("${((domHi + domLo) / 2.0).roundToInt()}%")
                AxisTick("${domLo.roundToInt()}%")
            }

            Canvas(Modifier.weight(1f).height(118.dp)) {
                drawBodyPlotBox(colors)
                val padX = 10.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                fun yFor(pct: Double): Float {
                    val frac = ((pct - domLo) / domSpan).coerceIn(0.0, 1.0)
                    return bottom - (plotH * frac).toFloat()
                }

                val dash = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))
                val avgSpo2 = nights.map { it.meanPct }.average()
                if (avgSpo2.isFinite() && avgSpo2 in domLo..domHi) {
                    val yAvg = yFor(avgSpo2)
                    drawLine(
                        color = colors.ink2.copy(alpha = 0.72f),
                        start = Offset(left, yAvg),
                        end = Offset(right, yAvg),
                        strokeWidth = 1.05.dp.toPx(),
                        pathEffect = dash,
                    )
                }
                val y95 = yFor(95.0)
                drawLine(
                    color = colors.good.copy(alpha = 0.35f),
                    start = Offset(left, y95),
                    end = Offset(right, y95),
                    strokeWidth = 0.85.dp.toPx(),
                    pathEffect = dash,
                )
                if (90.0 >= domLo) {
                    val y90 = yFor(90.0)
                    drawLine(
                        color = colors.bad.copy(alpha = 0.38f),
                        start = Offset(left, y90),
                        end = Offset(right, y90),
                        strokeWidth = 0.85.dp.toPx(),
                        pathEffect = dash,
                    )
                }

                val n = nights.size
                val slotW = plotW / max(n, 1).toFloat()

                nights.forEachIndexed { idx, night ->
                    val cx = if (n == 1) left + plotW / 2f else left + slotW * (idx + 0.5f)
                    val isLast = idx == nights.lastIndex

                    // Min-max overnight whisker when series data is present
                    if (night.minPct != null && night.maxPct != null) {
                        drawLine(
                            color = colors.chart.copy(alpha = if (isLast) 0.85f else 0.50f),
                            start = Offset(cx, yFor(night.maxPct)),
                            end = Offset(cx, yFor(night.minPct)),
                            strokeWidth = 2.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }

                    val dotTone = when {
                        night.meanPct < 92.0 -> colors.alert
                        night.meanPct < 95.0 -> colors.bad
                        isLast -> colors.good
                        else -> colors.ink
                    }
                    val center = Offset(cx, yFor(night.meanPct))
                    if (isLast) {
                        drawCircle(color = colors.paper, radius = 4.6.dp.toPx(), center = center)
                    }
                    drawCircle(
                        color = dotTone,
                        radius = if (isLast) 3.6.dp.toPx() else 2.5.dp.toPx(),
                        center = center,
                    )
                }
            }
        }

        val avgSpo2 = nights.map { it.meanPct }.average()
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 36.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AxisTick(nights.first().date.takeLast(5), align = TextAlign.Start)
            AxisTick("Avg ${"%.1f".format(avgSpo2)}% (uncalibrated)", align = TextAlign.Center)
            if (nights.size > 1) {
                AxisTick(nights.last().date.takeLast(5), align = TextAlign.End)
            } else {
                AxisTick("n = 1 night", align = TextAlign.End)
            }
        }
    }
}

// ── 9. Overnight Oxygen Dip Trace Chart (>= 3% Drops Highlighted) ───────────────────────────

@Composable
fun OvernightOxygenDipsChart(
    data: OvernightOxygenDipsResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val samples = data.samples
    if (samples.size < 2) return

    val minVal = samples.min()
    val domLo = max(70.0, min(88.0, floor(minVal - 2.0)))
    val domHi = 100.0
    val domSpan = max(domHi - domLo, 6.0)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(36.dp)
                    .height(114.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("100%")
                AxisTick("95%")
                AxisTick("${domLo.roundToInt()}%")
            }

            Canvas(Modifier.weight(1f).height(114.dp)) {
                drawBodyPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                fun xFor(idx: Int): Float =
                    left + plotW * (idx.toFloat() / (samples.size - 1).toFloat())

                fun yFor(pct: Double): Float {
                    val frac = ((pct - domLo) / domSpan).coerceIn(0.0, 1.0)
                    return bottom - (plotH * frac).toFloat()
                }

                // Overnight personal average dashed guide
                val dash = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))
                val avgSample = samples.average()
                if (avgSample.isFinite() && avgSample in domLo..domHi) {
                    val yAvg = yFor(avgSample)
                    drawLine(
                        color = colors.ink2.copy(alpha = 0.65f),
                        start = Offset(left, yAvg),
                        end = Offset(right, yAvg),
                        strokeWidth = 0.95.dp.toPx(),
                        pathEffect = dash,
                    )
                }

                // SpO2 trace polyline + subtle area fill
                val trace = Path()
                val area = Path()
                samples.forEachIndexed { idx, v ->
                    val x = xFor(idx)
                    val y = yFor(v)
                    if (idx == 0) {
                        trace.moveTo(x, y)
                        area.moveTo(x, bottom)
                        area.lineTo(x, y)
                    } else {
                        trace.lineTo(x, y)
                        area.lineTo(x, y)
                    }
                }
                area.lineTo(xFor(samples.lastIndex), bottom)
                area.close()
                drawPath(area, colors.chart.copy(alpha = 0.10f))
                drawPath(
                    path = trace,
                    color = colors.ink.copy(alpha = 0.85f),
                    style = Stroke(1.35.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )

                // Highlight detected >= 3% dip nadirs
                for (dip in data.dips) {
                    if (dip.nadirIndex !in samples.indices) continue
                    val x = xFor(dip.nadirIndex)
                    val yBase = yFor(dip.baselinePct)
                    val yNadir = yFor(dip.nadirPct)
                    drawLine(
                        color = colors.bad.copy(alpha = 0.65f),
                        start = Offset(x, yBase),
                        end = Offset(x, yNadir),
                        strokeWidth = 1.4.dp.toPx(),
                    )
                    drawCircle(color = colors.paper, radius = 3.8.dp.toPx(), center = Offset(x, yNadir))
                    drawCircle(color = colors.bad, radius = 2.8.dp.toPx(), center = Offset(x, yNadir))
                }
            }
        }

        val avgSample = samples.average()
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 36.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AxisTick("start", align = TextAlign.Start)
            AxisTick("Avg ${"%.1f".format(avgSample)}% ${data.nightDate?.takeLast(5) ?: ""}".trim(), align = TextAlign.Center)
            AxisTick("wake", align = TextAlign.End)
        }
    }
}

// ── 11. WHO BMI Scale Bar ───────────────────────────────────────────────────────────────────

@Composable
fun WhoBmiScaleBar(
    data: BodyMassRangeResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val bmi = data.bmi ?: return
    val domLo = 15.0
    val domHi = 38.0
    val domSpan = domHi - domLo

    val markerColor = when (data.bmiBand) {
        WhoBmiBand.HEALTHY -> colors.good
        WhoBmiBand.UNDERWEIGHT -> colors.light
        WhoBmiBand.OVERWEIGHT -> colors.bad
        WhoBmiBand.OBESE -> colors.alert
        null -> colors.ink
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Canvas(Modifier.fillMaxWidth().height(30.dp)) {
            val padX = 6.dp.toPx()
            val left = padX
            val right = max(left + 1f, size.width - padX)
            val plotW = right - left
            val midY = size.height / 2f
            val barH = 10.dp.toPx()
            val topY = midY - barH / 2f

            fun xOf(v: Double): Float {
                val frac = ((v - domLo) / domSpan).coerceIn(0.0, 1.0)
                return left + (plotW * frac).toFloat()
            }

            val segments = listOf(
                Triple(domLo, 18.5, colors.light.copy(alpha = 0.48f)),
                Triple(18.5, 25.0, colors.good.copy(alpha = 0.45f)),
                Triple(25.0, 30.0, colors.bad.copy(alpha = 0.45f)),
                Triple(30.0, domHi, colors.alert.copy(alpha = 0.45f)),
            )
            for ((a, b, segColor) in segments) {
                val x0 = xOf(a)
                val x1 = xOf(b)
                drawRect(
                    color = segColor,
                    topLeft = Offset(x0, topY),
                    size = Size(max(1f, x1 - x0), barH),
                )
            }

            // Cut-point divider hairlines
            for (cut in listOf(18.5, 25.0, 30.0)) {
                val cx = xOf(cut)
                drawLine(
                    color = colors.paper,
                    start = Offset(cx, topY),
                    end = Offset(cx, topY + barH),
                    strokeWidth = 1.5.dp.toPx(),
                )
            }

            // Current BMI marker
            val bx = xOf(bmi)
            drawLine(
                color = colors.ink,
                start = Offset(bx, midY - 10.dp.toPx()),
                end = Offset(bx, midY + 10.dp.toPx()),
                strokeWidth = 1.8.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawCircle(color = colors.paper, radius = 5.4.dp.toPx(), center = Offset(bx, midY))
            drawCircle(color = markerColor, radius = 4.2.dp.toPx(), center = Offset(bx, midY))
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            AxisTick("<18.5 under", align = TextAlign.Start)
            AxisTick("18.5 to 24.9 healthy", align = TextAlign.Center)
            AxisTick("25+ over", align = TextAlign.End)
        }
    }
}

// ── 12. Body Surface Area Clinical Reference Gauge (ft² / m²) ───────────────────────────────

@Composable
fun BsaReferenceGauge(
    data: RestingMetabolismResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val bsaFt2 = data.bsaFt2 ?: return
    val refFt2 = CLINICAL_REF_BSA_M2 * SQ_FT_PER_SQ_M // ~18.62 ft²
    val domLo = min(13.0, floor(bsaFt2 - 1.5))
    val domHi = max(27.0, bsaFt2 + 1.5)
    val domSpan = max(domHi - domLo, 6.0)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Canvas(Modifier.fillMaxWidth().height(28.dp)) {
            val padX = 6.dp.toPx()
            val left = padX
            val right = max(left + 1f, size.width - padX)
            val plotW = right - left
            val midY = size.height / 2f

            fun xOf(ft2: Double): Float {
                val frac = ((ft2 - domLo) / domSpan).coerceIn(0.0, 1.0)
                return left + (plotW * frac).toFloat()
            }

            // Track
            drawRoundRect(
                color = colors.rule.copy(alpha = 0.65f),
                topLeft = Offset(left, midY - 3.dp.toPx()),
                size = Size(plotW, 6.dp.toPx()),
                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
            )

            // Clinical 1.73 m² (18.6 ft²) reference tick
            val rx = xOf(refFt2)
            drawLine(
                color = colors.muted,
                start = Offset(rx, midY - 9.dp.toPx()),
                end = Offset(rx, midY + 9.dp.toPx()),
                strokeWidth = 1.3.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 2f)),
            )

            // User BSA dot
            val ux = xOf(bsaFt2)
            drawCircle(color = colors.paper, radius = 5.4.dp.toPx(), center = Offset(ux, midY))
            drawCircle(color = colors.ink, radius = 4.2.dp.toPx(), center = Offset(ux, midY))
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            AxisTick("${"%.0f".format(domLo)} ft²", align = TextAlign.Start)
            AxisTick("ref 18.6 ft²", align = TextAlign.Center)
            AxisTick("${"%.0f".format(domHi)} ft²", align = TextAlign.End)
        }
    }
}

// ── 13. Body Compartment Proportion Bars ────────────────────────────────────────────────────

@Composable
fun BodyCompartmentBars(
    data: BodyCompartmentsResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val rows = buildList {
        data.leanMassPct?.let { pct ->
            add(
                Triple(
                    "Lean mass (Boer)",
                    "${fmt(data.leanMassLbs, 0).replace('\u2014'.toString(), "n/a")} lbs · ${fmt(pct, 0).replace('\u2014'.toString(), "n/a")}%",
                    Pair(pct / 100.0, colors.ink),
                )
            )
        }
        data.totalBodyWaterPct?.let { pct ->
            add(
                Triple(
                    "Body water (Watson)",
                    "${fmt(data.totalBodyWaterGallons, 1).replace('\u2014'.toString(), "n/a")} gal · ${fmt(pct, 0).replace('\u2014'.toString(), "n/a")}%",
                    Pair(pct / 100.0, colors.deep.copy(alpha = 0.80f)),
                )
            )
        }
        data.deurenbergBodyFatPct?.let { pct ->
            add(
                Triple(
                    "Body fat est. (Deurenberg)",
                    "${fmt(pct, 1).replace('\u2014'.toString(), "n/a")}%",
                    Pair(pct / 100.0, colors.chart),
                )
            )
        }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((label, readout, barSpec) in rows) {
            val (fracRaw, barColor) = barSpec
            val frac = fracRaw.toFloat().coerceIn(0.02f, 1f)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = label,
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        color = colors.ink2,
                    )
                    Text(
                        text = readout,
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink,
                    )
                }
                Canvas(Modifier.fillMaxWidth().height(6.dp)) {
                    val corner = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                    drawRoundRect(
                        color = colors.rule.copy(alpha = 0.55f),
                        topLeft = Offset.Zero,
                        size = size,
                        cornerRadius = corner,
                    )
                    drawRoundRect(
                        color = barColor,
                        topLeft = Offset.Zero,
                        size = Size(max(4.dp.toPx(), size.width * frac), size.height),
                        cornerRadius = corner,
                    )
                }
            }
        }
    }
}
