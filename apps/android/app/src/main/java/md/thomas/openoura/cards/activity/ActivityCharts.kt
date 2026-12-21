package md.thomas.openoura.cards.activity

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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.aggregations.formatClockHour
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsColors
import md.thomas.openoura.ui.actLabel
import md.thomas.openoura.ui.fmt
import md.thomas.openoura.ui.fmtMinutes
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Quiet Ink dependency-free Compose `Canvas` charts for the Activity domain.
 * Every visual uses [Obs.colors], [Obs.mono], and US Imperial display units.
 */

private fun DrawScope.drawActivityPlotBox(colors: ObsColors) {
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

private fun DrawScope.drawActivityGuides(
    left: Float,
    right: Float,
    top: Float,
    bottom: Float,
    color: Color,
) {
    val h = bottom - top
    for (f in listOf(0f, 0.5f, 1f)) {
        val y = top + h * f
        drawLine(
            color = color.copy(alpha = 0.42f),
            start = Offset(left, y),
            end = Offset(right, y),
            strokeWidth = 0.7.dp.toPx(),
        )
    }
}

@Composable
private fun AxisTick(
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
private fun ChartLegendItem(color: Color, label: String) {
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

// ── 1. Live MET Stream Timeline (Tag 80) ─────────────────────────────────────────────────────

@Composable
fun LiveMetTimelineChart(
    result: LiveMetStreamResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val pts = result.trace
    if (pts.isEmpty()) return

    val maxMet = max((result.peakMet ?: 2.0) * 1.15, 3.5)
    val midMet = maxMet / 2.0

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ChartLegendItem(colors.light, "1.5 light")
            ChartLegendItem(colors.good, "3.0 mod")
            ChartLegendItem(colors.bad, "6.0 vig")
            result.meanMet?.let { avg ->
                ChartLegendItem(colors.ink2, "Avg ${"%.2f".format(avg)}")
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(34.dp)
                    .height(126.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("%.1f".format(maxMet))
                AxisTick("%.1f".format(midMet))
                AxisTick("0.0")
            }

            Canvas(Modifier.weight(1f).height(126.dp)) {
                drawActivityPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                drawActivityGuides(left, right, top, bottom, colors.rule)

                fun yFor(met: Double): Float {
                    val frac = (met / max(maxMet, 1e-6)).coerceIn(0.0, 1.0)
                    return bottom - (plotH * frac).toFloat()
                }

                val dash = PathEffect.dashPathEffect(floatArrayOf(5f, 4f))
                for ((thr, tone) in listOf(1.5 to colors.light, 3.0 to colors.good, 6.0 to colors.bad)) {
                    if (thr < maxMet * 0.96) {
                        val y = yFor(thr)
                        drawLine(
                            color = tone.copy(alpha = 0.50f),
                            start = Offset(left, y),
                            end = Offset(right, y),
                            strokeWidth = 0.85.dp.toPx(),
                            pathEffect = dash,
                        )
                    }
                }
                result.meanMet?.let { avg ->
                    if (avg in 0.1..(maxMet * 0.98)) {
                        val yAvg = yFor(avg)
                        drawLine(
                            color = colors.ink2.copy(alpha = 0.65f),
                            start = Offset(left, yAvg),
                            end = Offset(right, yAvg),
                            strokeWidth = 1.0.dp.toPx(),
                            pathEffect = dash,
                        )
                    }
                }

                if (pts.size == 1) {
                    val c = Offset(left + plotW * 0.5f, yFor(pts[0].met))
                    drawCircle(color = colors.ink, radius = 3.2.dp.toPx(), center = c)
                } else {
                    val hStart = pts.first().localHour
                    val hEnd = pts.last().localHour
                    val hSpan = hEnd - hStart
                    val useHourAxis = hSpan > 1e-4

                    val coords = pts.mapIndexed { idx, p ->
                        val frac = if (useHourAxis) {
                            ((p.localHour - hStart) / hSpan).toFloat().coerceIn(0f, 1f)
                        } else {
                            idx.toFloat() / (pts.size - 1).toFloat()
                        }
                        Offset(left + plotW * frac, yFor(p.met))
                    }

                    val line = Path().apply {
                        moveTo(coords[0].x, coords[0].y)
                        for (i in 1 until coords.size) lineTo(coords[i].x, coords[i].y)
                    }
                    val area = Path().apply {
                        addPath(line)
                        lineTo(coords.last().x, bottom)
                        lineTo(coords.first().x, bottom)
                        close()
                    }
                    drawPath(area, colors.chart.copy(alpha = 0.14f))
                    drawPath(
                        line,
                        colors.ink.copy(alpha = 0.88f),
                        style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )

                    val latest = coords.last()
                    val latestTone = when {
                        pts.last().met >= 6.0 -> colors.bad
                        pts.last().met >= 3.0 -> colors.good
                        else -> colors.ink
                    }
                    drawCircle(color = colors.paper, radius = 4.2.dp.toPx(), center = latest)
                    drawCircle(color = latestTone, radius = 3.0.dp.toPx(), center = latest)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 34.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AxisTick(formatClockHour(result.startHour), align = TextAlign.Start)
            AxisTick("${result.observedMinutes} min", align = TextAlign.Center)
            AxisTick(formatClockHour(result.endHour), align = TextAlign.End)
        }
    }
}

// ── 2. Live Motion Seconds & Level Bars (Tag 71 + Tag 107) ───────────────────────────────────

@Composable
fun LiveMotionTimelineChart(
    result: LiveMotionResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val bars = result.bars
    if (bars.isEmpty()) return

    val ceiling = if (result.usesLevelBars) {
        max((result.peakMotionLevel ?: 4.0) * 1.15, 4.0)
    } else {
        30.0
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (result.usesLevelBars) {
                ChartLegendItem(colors.ink, "motion level (tag 107)")
            } else {
                ChartLegendItem(colors.good, "motion sec / 30s")
                ChartLegendItem(colors.light, "low intensity")
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(34.dp)
                    .height(110.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick(if (result.usesLevelBars) "%.0f".format(ceiling) else "30s")
                AxisTick(if (result.usesLevelBars) "%.0f".format(ceiling / 2.0) else "15s")
                AxisTick("0")
            }

            Canvas(Modifier.weight(1f).height(110.dp)) {
                drawActivityPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 8.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                drawActivityGuides(left, right, top, bottom, colors.rule)

                val n = bars.size
                val slotW = plotW / max(n, 1).toFloat()
                val barW = min(14.dp.toPx(), max(2.5.dp.toPx(), slotW * 0.64f))
                val radius = CornerRadius(2.dp.toPx(), 2.dp.toPx())

                bars.forEachIndexed { idx, bin ->
                    val cx = left + slotW * (idx + 0.5f)
                    val x0 = cx - barW / 2f
                    val totalFrac = (bin.motionSeconds / max(ceiling, 1e-6)).coerceIn(0.0, 1.0)
                    val totalH = (plotH * totalFrac).toFloat()
                    if (totalH > 0.5f) {
                        drawRoundRect(
                            color = if (result.usesLevelBars) colors.ink.copy(alpha = 0.78f) else colors.good.copy(alpha = 0.80f),
                            topLeft = Offset(x0, bottom - totalH),
                            size = Size(barW, totalH),
                            cornerRadius = radius,
                        )
                    } else {
                        drawLine(
                            color = colors.rule,
                            start = Offset(x0, bottom - 1.dp.toPx()),
                            end = Offset(x0 + barW, bottom - 1.dp.toPx()),
                            strokeWidth = 1.dp.toPx(),
                        )
                    }
                    if (!result.usesLevelBars && bin.lowIntensitySeconds > 0.0) {
                        val lowFrac = (min(bin.lowIntensitySeconds, bin.motionSeconds) / max(ceiling, 1e-6)).coerceIn(0.0, 1.0)
                        val lowH = (plotH * lowFrac).toFloat()
                        if (lowH > 0.5f) {
                            drawRoundRect(
                                color = colors.light.copy(alpha = 0.85f),
                                topLeft = Offset(x0, bottom - lowH),
                                size = Size(barW, lowH),
                                cornerRadius = radius,
                            )
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 34.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AxisTick(formatClockHour(result.startHour), align = TextAlign.Start)
            AxisTick(formatClockHour(result.endHour), align = TextAlign.End)
        }
    }
}

// ── 3. Vigorous Bursts (VILPA) Progress & Timeline ───────────────────────────────────────────

@Composable
fun VilpaProgressChart(
    result: VigorousBurstsResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val target = max(result.targetVilpaBouts, 1)
    val frac = (result.vilpaBoutCount.toFloat() / target.toFloat()).coerceIn(0f, 1f)
    val barTone = if (result.vilpaBoutCount >= target) colors.good else colors.ink

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = "DAILY VILPA TARGET (3 TO 4 BURSTS)",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = colors.muted,
            )
            Text(
                text = "${result.vilpaBoutCount} / $target",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = barTone,
            )
        }

        Canvas(Modifier.fillMaxWidth().height(10.dp)) {
            val r = CornerRadius(5.dp.toPx(), 5.dp.toPx())
            drawRoundRect(color = colors.rule.copy(alpha = 0.65f), size = size, cornerRadius = r)
            if (frac > 0f) {
                drawRoundRect(
                    color = barTone,
                    size = Size(max(8.dp.toPx(), size.width * frac), size.height),
                    cornerRadius = r,
                )
            }
            // Segmented ticks for 1, 2, 3 bouts
            for (step in 1 until target) {
                val x = size.width * (step.toFloat() / target.toFloat())
                drawLine(
                    color = colors.paper,
                    start = Offset(x, 0f),
                    end = Offset(x, size.height),
                    strokeWidth = 1.5.dp.toPx(),
                )
            }
        }

        // Compact burst dot timeline across 0..24h when any brisk or vigorous bursts occurred
        Canvas(Modifier.fillMaxWidth().height(34.dp)) {
            drawActivityPlotBox(colors)
            val padX = 10.dp.toPx()
            val left = padX
            val right = max(left + 1f, size.width - padX)
            val cy = size.height * 0.5f
            drawLine(
                color = colors.rule,
                start = Offset(left, cy),
                end = Offset(right, cy),
                strokeWidth = 1.dp.toPx(),
            )
            for (b in result.bouts) {
                val fx = (b.startHour / 24.0).toFloat().coerceIn(0f, 1f)
                val x = left + (right - left) * fx
                val tone = when {
                    b.isVilpa -> colors.good
                    b.isVigorous -> colors.bad
                    else -> colors.light
                }
                val r = if (b.isVigorous) 5.dp.toPx() else 3.5.dp.toPx()
                drawCircle(color = tone, radius = r, center = Offset(x, cy))
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            ChartLegendItem(colors.good, "VILPA 1 to 2m (>=6)")
            ChartLegendItem(colors.bad, "vig >=3m")
            ChartLegendItem(colors.light, "brisk 3 to 6 MET")
        }
    }
}

// ── 4. Steps Bar Chart & Tudor-Locke 5-Tier Scale ────────────────────────────────────────────

@Composable
fun StepsTierChart(
    result: StepsTierResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val days = result.recentDays
    if (days.isEmpty()) return

    val maxSteps = max(days.maxOf { it.steps } * 1.12, 11_000.0)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Daily steps bar chart with 7.5k and 10k guides
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(34.dp)
                    .height(116.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("%.0fk".format(maxSteps / 1000.0))
                AxisTick("%.0fk".format(maxSteps / 2000.0))
                AxisTick("0")
            }

            Canvas(Modifier.weight(1f).height(116.dp)) {
                drawActivityPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                fun yFor(steps: Double): Float {
                    val f = (steps / max(maxSteps, 1.0)).coerceIn(0.0, 1.0)
                    return bottom - (plotH * f).toFloat()
                }

                val dash = PathEffect.dashPathEffect(floatArrayOf(5f, 4f))
                for ((ref, tone) in listOf(7_500.0 to colors.light, 10_000.0 to colors.good)) {
                    if (ref < maxSteps * 0.98) {
                        val y = yFor(ref)
                        drawLine(
                            color = tone.copy(alpha = 0.55f),
                            start = Offset(left, y),
                            end = Offset(right, y),
                            strokeWidth = 0.85.dp.toPx(),
                            pathEffect = dash,
                        )
                    }
                }
                result.avg7d?.let { avg ->
                    if (avg in 1.0..(maxSteps * 0.98)) {
                        val yAvg = yFor(avg)
                        drawLine(
                            color = colors.ink2.copy(alpha = 0.72f),
                            start = Offset(left, yAvg),
                            end = Offset(right, yAvg),
                            strokeWidth = 1.05.dp.toPx(),
                            pathEffect = dash,
                        )
                    }
                }

                val n = days.size
                val slotW = plotW / max(n, 1).toFloat()
                val barW = min(18.dp.toPx(), max(5.dp.toPx(), slotW * 0.60f))
                val radius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())

                days.forEachIndexed { idx, d ->
                    val cx = left + slotW * (idx + 0.5f)
                    val x0 = cx - barW / 2f
                    val h = max(2.dp.toPx(), bottom - yFor(d.steps))
                    val isLatest = idx == days.lastIndex
                    val tone = when {
                        d.steps >= 10_000.0 -> colors.good
                        d.steps >= 7_500.0 -> if (isLatest) colors.ink else colors.deep.copy(alpha = 0.72f)
                        isLatest -> colors.ink
                        else -> colors.chart.copy(alpha = 0.55f)
                    }
                    drawRoundRect(
                        color = tone,
                        topLeft = Offset(x0, bottom - h),
                        size = Size(barW, h),
                        cornerRadius = radius,
                    )
                }
            }
        }

        val avgLabel = result.avg7d?.let { "Avg ${"%,d".format(it.roundToInt())}" } ?: "dashed 7.5k / 10k"
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 34.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AxisTick(days.first().date.toString().takeLast(5), align = TextAlign.Start)
            AxisTick(avgLabel, align = TextAlign.Center)
            AxisTick(days.last().date.toString().takeLast(5), align = TextAlign.End)
        }

        // Segmented Tudor-Locke 5-tier strip (0..15,000 steps)
        val latestSteps = result.latestSteps ?: 0.0
        val avg7 = result.avg7d
        Canvas(Modifier.fillMaxWidth().height(20.dp)) {
            val scaleMax = 15_000.0
            val bandH = 8.dp.toPx()
            val yTop = (size.height - bandH) * 0.5f
            val bands = listOf(
                Triple(0.0, 5_000.0, colors.rule),
                Triple(5_000.0, 7_500.0, colors.chart.copy(alpha = 0.45f)),
                Triple(7_500.0, 10_000.0, colors.light.copy(alpha = 0.75f)),
                Triple(10_000.0, 12_500.0, colors.good.copy(alpha = 0.72f)),
                Triple(12_500.0, 15_000.0, colors.good),
            )
            for ((lo, hi, col) in bands) {
                val x0 = size.width * (lo / scaleMax).toFloat()
                val x1 = size.width * (hi / scaleMax).toFloat()
                drawRect(
                    color = col,
                    topLeft = Offset(x0, yTop),
                    size = Size(max(1f, x1 - x0 - 1.5.dp.toPx()), bandH),
                )
            }
            if (avg7 != null) {
                val ax = size.width * (avg7 / scaleMax).toFloat().coerceIn(0f, 1f)
                drawCircle(
                    color = colors.paper,
                    radius = 5.dp.toPx(),
                    center = Offset(ax, size.height * 0.5f),
                )
                drawCircle(
                    color = colors.ink2,
                    radius = 3.5.dp.toPx(),
                    center = Offset(ax, size.height * 0.5f),
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            }
            val lx = size.width * (latestSteps / scaleMax).toFloat().coerceIn(0f, 1f)
            drawCircle(color = colors.paper, radius = 6.dp.toPx(), center = Offset(lx, size.height * 0.5f))
            drawCircle(color = colors.ink, radius = 4.2.dp.toPx(), center = Offset(lx, size.height * 0.5f))
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            AxisTick("<5k", align = TextAlign.Start)
            AxisTick("7.5k", align = TextAlign.Center)
            AxisTick("10k", align = TextAlign.Center)
            AxisTick("12.5k+", align = TextAlign.End)
        }
    }
}

// ── 5. Distance in US Imperial Miles Bar Chart ───────────────────────────────────────────────

@Composable
fun DistanceMilesBarChart(
    result: DistanceMilesResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val days = result.recentDays
    if (days.isEmpty()) return

    val maxMi = max(days.maxOf { it.miles } * 1.15, 2.0)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(34.dp)
                    .height(112.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("%.1f".format(maxMi))
                AxisTick("%.1f".format(maxMi / 2.0))
                AxisTick("0.0")
            }

            Canvas(Modifier.weight(1f).height(112.dp)) {
                drawActivityPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                drawActivityGuides(left, right, top, bottom, colors.rule)

                fun yFor(mi: Double): Float {
                    val f = (mi / max(maxMi, 1e-6)).coerceIn(0.0, 1.0)
                    return bottom - (plotH * f).toFloat()
                }

                result.avg7dMilesPerDay?.let { avg ->
                    val yAvg = yFor(avg)
                    drawLine(
                        color = colors.ink2.copy(alpha = 0.55f),
                        start = Offset(left, yAvg),
                        end = Offset(right, yAvg),
                        strokeWidth = 0.9.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                    )
                }

                val n = days.size
                val slotW = plotW / max(n, 1).toFloat()
                val barW = min(18.dp.toPx(), max(5.dp.toPx(), slotW * 0.58f))
                val radius = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())

                days.forEachIndexed { idx, d ->
                    val cx = left + slotW * (idx + 0.5f)
                    val x0 = cx - barW / 2f
                    val h = max(2.dp.toPx(), bottom - yFor(d.miles))
                    val tone = if (idx == days.lastIndex) colors.ink else colors.chart.copy(alpha = 0.68f)
                    drawRoundRect(
                        color = tone,
                        topLeft = Offset(x0, bottom - h),
                        size = Size(barW, h),
                        cornerRadius = radius,
                    )
                }
            }
        }

        val avgMiText = result.avg7dMilesPerDay?.let { "Avg ${"%.1f".format(it)} mi/d" } ?: "mi / day"
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 34.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AxisTick(days.first().date.toString().takeLast(5), align = TextAlign.Start)
            AxisTick(avgMiText, align = TextAlign.Center)
            AxisTick(days.last().date.toString().takeLast(5), align = TextAlign.End)
        }
    }
}

// ── 6. Energy Expenditure Stacked Bars & FAO/WHO/UNU PAL Band Gauge ─────────────────────────

@Composable
fun EnergyPalChart(
    result: EnergyPalResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val days = result.recentDays
    if (days.isEmpty()) return

    val maxCal = max(days.maxOf { it.totalCal } * 1.12, 1800.0)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ChartLegendItem(colors.good, "active kcal")
            ChartLegendItem(colors.rule, "resting kcal")
            result.avg7dTotalCal?.let { avgTot ->
                ChartLegendItem(colors.ink2, "Avg ${"%,d".format(avgTot.roundToInt())} kcal")
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(38.dp)
                    .height(106.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("%.1fk".format(maxCal / 1000.0))
                AxisTick("%.1fk".format(maxCal / 2000.0))
                AxisTick("0")
            }

            Canvas(Modifier.weight(1f).height(106.dp)) {
                drawActivityPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 8.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                val n = days.size
                val slotW = plotW / max(n, 1).toFloat()
                val barW = min(18.dp.toPx(), max(5.dp.toPx(), slotW * 0.58f))
                val radius = CornerRadius(2.dp.toPx(), 2.dp.toPx())

                days.forEachIndexed { idx, d ->
                    val cx = left + slotW * (idx + 0.5f)
                    val x0 = cx - barW / 2f
                    val restH = (plotH * (d.restingCal / maxCal)).toFloat().coerceAtLeast(0f)
                    val actH = (plotH * (d.activeCal / maxCal)).toFloat().coerceAtLeast(0f)
                    if (restH > 0.5f) {
                        drawRoundRect(
                            color = colors.rule.copy(alpha = 0.90f),
                            topLeft = Offset(x0, bottom - restH),
                            size = Size(barW, restH),
                            cornerRadius = radius,
                        )
                    }
                    if (actH > 0.5f) {
                        val yAct = max(top, bottom - restH - actH)
                        drawRoundRect(
                            color = if (idx == days.lastIndex) colors.good else colors.good.copy(alpha = 0.68f),
                            topLeft = Offset(x0, yAct),
                            size = Size(barW, max(1f, bottom - restH - yAct)),
                            cornerRadius = radius,
                        )
                    }
                }
                result.avg7dTotalCal?.let { avgTot ->
                    if (avgTot in 1.0..(maxCal * 0.98)) {
                        val yAvg = bottom - (plotH * (avgTot / maxCal)).toFloat().coerceIn(0f, plotH)
                        drawLine(
                            color = colors.ink2.copy(alpha = 0.70f),
                            start = Offset(left, yAvg),
                            end = Offset(right, yAvg),
                            strokeWidth = 1.0.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                        )
                    }
                }
            }
        }

        // FAO/WHO/UNU PAL scale gauge (1.20 .. 2.50)
        val loPal = 1.20
        val hiPal = 2.50
        val spanPal = hiPal - loPal
        Canvas(Modifier.fillMaxWidth().height(20.dp)) {
            val bandH = 8.dp.toPx()
            val yTop = (size.height - bandH) * 0.5f
            val palBands = listOf(
                Triple(1.20, 1.40, colors.rule),
                Triple(1.40, 1.70, colors.chart.copy(alpha = 0.45f)),
                Triple(1.70, 2.00, colors.good.copy(alpha = 0.72f)),
                Triple(2.00, 2.40, colors.deep.copy(alpha = 0.78f)),
                Triple(2.40, 2.50, colors.bad.copy(alpha = 0.78f)),
            )
            for ((lo, hi, col) in palBands) {
                val x0 = size.width * ((lo - loPal) / spanPal).toFloat()
                val x1 = size.width * ((hi - loPal) / spanPal).toFloat()
                drawRect(
                    color = col,
                    topLeft = Offset(x0, yTop),
                    size = Size(max(1f, x1 - x0 - 1.5.dp.toPx()), bandH),
                )
            }
            result.avg7dPal?.let { avgP ->
                val ax = size.width * ((avgP - loPal) / spanPal).toFloat().coerceIn(0f, 1f)
                drawCircle(color = colors.paper, radius = 5.dp.toPx(), center = Offset(ax, size.height * 0.5f))
                drawCircle(
                    color = colors.ink2,
                    radius = 3.5.dp.toPx(),
                    center = Offset(ax, size.height * 0.5f),
                    style = Stroke(width = 1.5.dp.toPx()),
                )
            }
            result.latestPal?.let { curP ->
                val lx = size.width * ((curP - loPal) / spanPal).toFloat().coerceIn(0f, 1f)
                drawCircle(color = colors.paper, radius = 6.dp.toPx(), center = Offset(lx, size.height * 0.5f))
                drawCircle(color = colors.ink, radius = 4.2.dp.toPx(), center = Offset(lx, size.height * 0.5f))
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            AxisTick("1.2", align = TextAlign.Start)
            AxisTick("1.4 sed", align = TextAlign.Center)
            AxisTick("1.7 act", align = TextAlign.Center)
            AxisTick("2.0 vig", align = TextAlign.Center)
            AxisTick("2.4+", align = TextAlign.End)
        }
    }
}

// ── 7. 14-Day Streak Strip ───────────────────────────────────────────────────────────────────

@Composable
fun StreakStripChart(
    cells: List<StreakCalendarCell>,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    if (cells.isEmpty()) return

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ChartLegendItem(colors.good, "10k+")
            ChartLegendItem(colors.light, "7.5k+")
            ChartLegendItem(colors.rule, "<7.5k")
        }

        Canvas(Modifier.fillMaxWidth().height(26.dp)) {
            val n = cells.size
            val gap = 4.dp.toPx()
            val cellW = max(4.dp.toPx(), (size.width - gap * (n - 1)) / max(n, 1))
            val cellH = min(20.dp.toPx(), size.height)
            val y0 = (size.height - cellH) * 0.5f
            val r = CornerRadius(4.dp.toPx(), 4.dp.toPx())

            cells.forEachIndexed { idx, cell ->
                val x0 = idx * (cellW + gap)
                when (cell.status) {
                    StreakDayStatus.HIT_10000 -> drawRoundRect(
                        color = colors.good,
                        topLeft = Offset(x0, y0),
                        size = Size(cellW, cellH),
                        cornerRadius = r,
                    )
                    StreakDayStatus.HIT_7500 -> drawRoundRect(
                        color = colors.light,
                        topLeft = Offset(x0, y0),
                        size = Size(cellW, cellH),
                        cornerRadius = r,
                    )
                    StreakDayStatus.BELOW_7500 -> drawRoundRect(
                        color = colors.rule.copy(alpha = 0.85f),
                        topLeft = Offset(x0, y0),
                        size = Size(cellW, cellH),
                        cornerRadius = r,
                    )
                    StreakDayStatus.MISSING -> drawRoundRect(
                        color = colors.muted.copy(alpha = 0.45f),
                        topLeft = Offset(x0, y0),
                        size = Size(cellW, cellH),
                        cornerRadius = r,
                        style = Stroke(
                            width = 1.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 3f)),
                        ),
                    )
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            AxisTick(cells.first().date.toString().takeLast(5), align = TextAlign.Start)
            AxisTick("last ${cells.size} calendar days", align = TextAlign.Center)
            AxisTick(cells.last().date.toString().takeLast(5), align = TextAlign.End)
        }
    }
}

// ── 8. Compact 4-Zone Share Bar (Supplements Inherited ActivityZonesStackedChart) ───────────

@Composable
fun FourZoneProportionBar(
    day: FourZoneDay,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val total = max(day.sedentaryMin + day.lightMin + day.moderateMin + day.vigorousMin, 1.0)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ChartLegendItem(colors.bad, "vig >=6 (${day.vigorousMin.roundToInt()}m)")
            ChartLegendItem(colors.good, "mod 3 to 6 (${day.moderateMin.roundToInt()}m)")
            ChartLegendItem(colors.light, "light (${day.lightMin.roundToInt()}m)")
        }
        Canvas(Modifier.fillMaxWidth().height(9.dp)) {
            val r = CornerRadius(4.dp.toPx(), 4.dp.toPx())
            drawRoundRect(color = colors.rule, size = size, cornerRadius = r)
            val vigW = size.width * (day.vigorousMin / total).toFloat()
            val modW = size.width * (day.moderateMin / total).toFloat()
            val lightW = size.width * (day.lightMin / total).toFloat()
            var x = 0f
            if (vigW > 0.5f) {
                drawRect(color = colors.bad, topLeft = Offset(x, 0f), size = Size(vigW, size.height))
                x += vigW
            }
            if (modW > 0.5f) {
                drawRect(color = colors.good, topLeft = Offset(x, 0f), size = Size(modW, size.height))
                x += modW
            }
            if (lightW > 0.5f) {
                drawRect(color = colors.light, topLeft = Offset(x, 0f), size = Size(lightW, size.height))
            }
        }
    }
}

// ── 9. WHO 2020 & IPAQ Weekly Progress Tracks ────────────────────────────────────────────────

@Composable
fun WhoProgressChart(
    result: WhoGuidelinesResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val whoTone = when (result.whoTier) {
        WhoGoalTier.OPTIMAL, WhoGoalTier.MEETING -> colors.good
        WhoGoalTier.BELOW -> colors.ink
        null -> colors.muted
    }
    val ipaqTone = when (result.ipaqTier) {
        IpaqTier.HIGH, IpaqTier.MODERATE -> colors.good
        IpaqTier.LOW -> colors.ink
        null -> colors.muted
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Track 1: WHO Weighted MVPA (0..360 min scale with ticks at 150m & 300m)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("WHO WEIGHTED MVPA", fontFamily = Obs.mono, fontSize = 10.sp, color = colors.muted)
                Text(
                    "${result.weightedMvpaMin.roundToInt()} / 150m (300m opt)",
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    color = whoTone,
                )
            }
            Canvas(Modifier.fillMaxWidth().height(12.dp)) {
                val maxScale = 360.0
                val r = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                drawRoundRect(color = colors.rule.copy(alpha = 0.7f), size = size, cornerRadius = r)
                val fillFrac = (result.weightedMvpaMin / maxScale).toFloat().coerceIn(0f, 1f)
                if (fillFrac > 0f) {
                    drawRoundRect(
                        color = whoTone,
                        size = Size(max(4.dp.toPx(), size.width * fillFrac), size.height),
                        cornerRadius = r,
                    )
                }
                for (mark in listOf(150.0, 300.0)) {
                    val mx = size.width * (mark / maxScale).toFloat()
                    drawLine(
                        color = colors.ink,
                        start = Offset(mx, 0f),
                        end = Offset(mx, size.height),
                        strokeWidth = 1.4.dp.toPx(),
                    )
                }
            }
        }

        // Track 2: Weekly Active MET-Minutes vs IPAQ 600 / 3,000 thresholds
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("IPAQ WEEKLY MET-MIN", fontFamily = Obs.mono, fontSize = 10.sp, color = colors.muted)
                Text(
                    "${result.weeklyMetMinutes.roundToInt()} MET-min",
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    color = ipaqTone,
                )
            }
            Canvas(Modifier.fillMaxWidth().height(10.dp)) {
                val maxScale = 3_600.0
                val r = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                drawRoundRect(color = colors.rule.copy(alpha = 0.7f), size = size, cornerRadius = r)
                val fillFrac = (result.weeklyMetMinutes / maxScale).toFloat().coerceIn(0f, 1f)
                if (fillFrac > 0f) {
                    drawRoundRect(
                        color = ipaqTone,
                        size = Size(max(4.dp.toPx(), size.width * fillFrac), size.height),
                        cornerRadius = r,
                    )
                }
                for (mark in listOf(600.0, 3_000.0)) {
                    val mx = size.width * (mark / maxScale).toFloat()
                    drawLine(
                        color = colors.ink,
                        start = Offset(mx, 0f),
                        end = Offset(mx, size.height),
                        strokeWidth = 1.4.dp.toPx(),
                    )
                }
            }
        }

        // Daily weighted MVPA contributions in the rolling 7-day window
        if (result.dailyBreakdown.isNotEmpty()) {
            val avgDailyWeighted = result.dailyBreakdown.map { it.weightedMvpaMin }.average()
            val maxDay = max(result.dailyBreakdown.maxOf { it.weightedMvpaMin } * 1.15, 30.0)
            Canvas(Modifier.fillMaxWidth().height(72.dp)) {
                drawActivityPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 8.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                if (avgDailyWeighted.isFinite() && avgDailyWeighted > 0.5 && avgDailyWeighted < maxDay * 0.98) {
                    val yAvg = bottom - (plotH * (avgDailyWeighted / maxDay)).toFloat()
                    drawLine(
                        color = colors.ink2.copy(alpha = 0.65f),
                        start = Offset(left, yAvg),
                        end = Offset(right, yAvg),
                        strokeWidth = 0.95.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                    )
                }

                val n = result.dailyBreakdown.size
                val slotW = plotW / max(n, 1).toFloat()
                val barW = min(22.dp.toPx(), max(8.dp.toPx(), slotW * 0.56f))
                val r = CornerRadius(2.dp.toPx(), 2.dp.toPx())

                result.dailyBreakdown.forEachIndexed { idx, d ->
                    val cx = left + slotW * (idx + 0.5f)
                    val x0 = cx - barW / 2f
                    val modH = (plotH * (d.moderateMin / maxDay)).toFloat().coerceAtLeast(0f)
                    val vigWeightedH = (plotH * ((2.0 * d.vigorousMin) / maxDay)).toFloat().coerceAtLeast(0f)
                    var yCur = bottom
                    if (modH > 0.5f) {
                        drawRoundRect(
                            color = colors.good.copy(alpha = 0.78f),
                            topLeft = Offset(x0, yCur - modH),
                            size = Size(barW, modH),
                            cornerRadius = r,
                        )
                        yCur -= modH
                    }
                    if (vigWeightedH > 0.5f) {
                        val yTop = max(top, yCur - vigWeightedH)
                        drawRoundRect(
                            color = colors.bad.copy(alpha = 0.85f),
                            topLeft = Offset(x0, yTop),
                            size = Size(barW, max(1f, yCur - yTop)),
                            cornerRadius = r,
                        )
                    }
                    if (modH <= 0.5f && vigWeightedH <= 0.5f) {
                        drawLine(
                            color = colors.rule,
                            start = Offset(x0, bottom - 1.dp.toPx()),
                            end = Offset(x0 + barW, bottom - 1.dp.toPx()),
                            strokeWidth = 1.5.dp.toPx(),
                        )
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                ChartLegendItem(colors.good, "moderate")
                ChartLegendItem(colors.bad, "2x vigorous")
                AxisTick("Avg ${avgDailyWeighted.roundToInt()}m/d (${result.windowDays}/7d)", align = TextAlign.End)
            }
        }
    }
}

// ── 10. Peak Intensity MX Profile Chart (Rowlands 2019: M15, M30, M60, M120) ─────────────────

@Composable
fun PeakIntensityMxChart(
    result: PeakIntensityMxResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val latest = result.latest ?: return

    val items = listOf(
        Triple("M15", latest.m15, result.median7dM15),
        Triple("M30", latest.m30, result.median7dM30),
        Triple("M60", latest.m60, result.median7dM60),
        Triple("M120", latest.m120, result.median7dM120),
    )
    val maxVal = max(
        items.flatMap { listOfNotNull(it.second, it.third) }.maxOrNull()?.times(1.18) ?: 4.0,
        3.5,
    )

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ChartLegendItem(colors.ink, "latest day")
            ChartLegendItem(colors.good, "7d median")
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(34.dp)
                    .height(114.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("%.1f".format(maxVal))
                AxisTick("%.1f".format(maxVal / 2.0))
                AxisTick("0.0")
            }

            Canvas(Modifier.weight(1f).height(114.dp)) {
                drawActivityPlotBox(colors)
                val padX = 12.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                fun yFor(v: Double): Float {
                    val f = (v / max(maxVal, 1e-6)).coerceIn(0.0, 1.0)
                    return bottom - (plotH * f).toFloat()
                }

                val dash = PathEffect.dashPathEffect(floatArrayOf(5f, 4f))
                for ((thr, tone) in listOf(1.5 to colors.light, 3.0 to colors.good, 6.0 to colors.bad)) {
                    if (thr < maxVal * 0.96) {
                        val y = yFor(thr)
                        drawLine(
                            color = tone.copy(alpha = 0.48f),
                            start = Offset(left, y),
                            end = Offset(right, y),
                            strokeWidth = 0.85.dp.toPx(),
                            pathEffect = dash,
                        )
                    }
                }

                val slotW = plotW / items.size.toFloat()
                val barW = min(28.dp.toPx(), slotW * 0.44f)
                val r = CornerRadius(3.dp.toPx(), 3.dp.toPx())

                val medPts = ArrayList<Offset>(items.size)
                items.forEachIndexed { idx, (_, curVal, medVal) ->
                    val cx = left + slotW * (idx + 0.5f)
                    val x0 = cx - barW / 2f
                    val h = max(2.dp.toPx(), bottom - yFor(curVal))
                    drawRoundRect(
                        color = colors.ink.copy(alpha = 0.78f),
                        topLeft = Offset(x0, bottom - h),
                        size = Size(barW, h),
                        cornerRadius = r,
                    )
                    if (medVal != null) {
                        medPts.add(Offset(cx, yFor(medVal)))
                    }
                }

                if (medPts.size >= 2) {
                    val path = Path().apply {
                        moveTo(medPts[0].x, medPts[0].y)
                        for (i in 1 until medPts.size) lineTo(medPts[i].x, medPts[i].y)
                    }
                    drawPath(
                        path,
                        color = colors.good,
                        style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
                for (pt in medPts) {
                    drawCircle(color = colors.paper, radius = 4.2.dp.toPx(), center = pt)
                    drawCircle(color = colors.good, radius = 3.0.dp.toPx(), center = pt)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 34.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            for ((label, cur, _) in items) {
                AxisTick("$label (${fmt(cur, 1)})", modifier = Modifier.weight(1f), align = TextAlign.Center)
            }
        }
    }
}

// ── 11. Sitting Bouts & Waking Strip (Tremblay 2017 + Diaz 2017) ─────────────────────────────

@Composable
fun SittingBoutsChart(
    result: SittingBoutsResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val days = result.recentDays
    if (days.isEmpty()) return

    val maxBout = max(days.maxOf { it.longestBoutMin } * 1.15, 75.0)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Waking sitting vs break strip for the latest day
        if (result.latestWakingStrip.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    AxisTick("waking ${formatClockHour(result.latestWakeHour)}", align = TextAlign.Start)
                    AxisTick("sitting vs breaks", align = TextAlign.Center)
                    AxisTick(formatClockHour(result.latestBedHour), align = TextAlign.End)
                }
                Canvas(Modifier.fillMaxWidth().height(14.dp)) {
                    val bins = result.latestWakingStrip
                    val w = size.width / max(bins.size, 1).toFloat()
                    bins.forEachIndexed { idx, b ->
                        drawRect(
                            color = if (b.isSedentary) colors.rule else colors.good.copy(alpha = 0.85f),
                            topLeft = Offset(idx * w, 0f),
                            size = Size(max(1f, w - 0.5f), size.height),
                        )
                    }
                }
            }
        }

        // Daily longest unbroken sitting bout bars with 30m and 60m Diaz 2017 guides
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(38.dp)
                    .height(104.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick(fmtMinutes(maxBout))
                AxisTick("30m")
                AxisTick("0m")
            }

            Canvas(Modifier.weight(1f).height(104.dp)) {
                drawActivityPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 8.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                fun yFor(mins: Double): Float {
                    val f = (mins / max(maxBout, 1.0)).coerceIn(0.0, 1.0)
                    return bottom - (plotH * f).toFloat()
                }

                val dash = PathEffect.dashPathEffect(floatArrayOf(5f, 4f))
                for ((thr, tone) in listOf(30.0 to colors.good, 60.0 to colors.bad)) {
                    if (thr < maxBout * 0.98) {
                        val y = yFor(thr)
                        drawLine(
                            color = tone.copy(alpha = 0.60f),
                            start = Offset(left, y),
                            end = Offset(right, y),
                            strokeWidth = 0.9.dp.toPx(),
                            pathEffect = dash,
                        )
                    }
                }
                result.avg7dLongestBoutMin?.let { avgB ->
                    if (avgB in 1.0..(maxBout * 0.98)) {
                        val yAvg = yFor(avgB)
                        drawLine(
                            color = colors.ink2.copy(alpha = 0.72f),
                            start = Offset(left, yAvg),
                            end = Offset(right, yAvg),
                            strokeWidth = 1.0.dp.toPx(),
                            pathEffect = dash,
                        )
                    }
                }

                val n = days.size
                val slotW = plotW / max(n, 1).toFloat()
                val barW = min(18.dp.toPx(), max(5.dp.toPx(), slotW * 0.58f))
                val r = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())

                days.forEachIndexed { idx, d ->
                    val cx = left + slotW * (idx + 0.5f)
                    val x0 = cx - barW / 2f
                    val h = max(2.dp.toPx(), bottom - yFor(d.longestBoutMin))
                    val tone = when {
                        d.longestBoutMin >= 60.0 -> colors.bad
                        d.longestBoutMin >= 30.0 -> colors.chart.copy(alpha = 0.78f)
                        else -> colors.good
                    }
                    drawRoundRect(
                        color = tone,
                        topLeft = Offset(x0, bottom - h),
                        size = Size(barW, h),
                        cornerRadius = r,
                    )
                }
            }
        }

        val avgBoutLabel = result.avg7dLongestBoutMin?.let { "Avg ${fmtMinutes(it).replace('\u2014'.toString(), "n/a")}" } ?: "dashed 30m / 60m"
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 38.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AxisTick(days.first().date.toString().takeLast(5), align = TextAlign.Start)
            AxisTick(avgBoutLabel, align = TextAlign.Center)
            AxisTick(days.last().date.toString().takeLast(5), align = TextAlign.End)
        }
    }
}

// ── 12. Active Waking Hours Bar Chart ────────────────────────────────────────────────────────

@Composable
fun ActiveHoursBarChart(
    result: ActiveHoursResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val days = result.recentDays
    if (days.isEmpty()) return

    val maxHours = max(
        max(days.maxOf { it.moveHours }, result.targetMoveHours).toDouble() + 2.0,
        14.0,
    )

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ChartLegendItem(colors.light, "move hrs (>=1.5)")
            ChartLegendItem(colors.good, "brisk hrs (>=3.0)")
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(34.dp)
                    .height(108.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("${maxHours.roundToInt()}h")
                AxisTick("${result.targetMoveHours}h")
                AxisTick("0h")
            }

            Canvas(Modifier.weight(1f).height(108.dp)) {
                drawActivityPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 8.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                fun yFor(hrs: Double): Float {
                    val f = (hrs / max(maxHours, 1.0)).coerceIn(0.0, 1.0)
                    return bottom - (plotH * f).toFloat()
                }

                val targetY = yFor(result.targetMoveHours.toDouble())
                drawLine(
                    color = colors.ink2.copy(alpha = 0.55f),
                    start = Offset(left, targetY),
                    end = Offset(right, targetY),
                    strokeWidth = 0.9.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                )
                result.avg7dMoveHours?.let { avgH ->
                    if (avgH in 0.5..(maxHours * 0.98)) {
                        val avgY = yFor(avgH)
                        drawLine(
                            color = colors.ink.copy(alpha = 0.65f),
                            start = Offset(left, avgY),
                            end = Offset(right, avgY),
                            strokeWidth = 1.0.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3f)),
                        )
                    }
                }

                val n = days.size
                val slotW = plotW / max(n, 1).toFloat()
                val barW = min(18.dp.toPx(), max(5.dp.toPx(), slotW * 0.58f))
                val r = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())

                days.forEachIndexed { idx, d ->
                    val cx = left + slotW * (idx + 0.5f)
                    val x0 = cx - barW / 2f
                    val moveH = (bottom - yFor(d.moveHours.toDouble())).coerceAtLeast(0f)
                    val briskH = (bottom - yFor(d.briskHours.toDouble())).coerceAtLeast(0f)
                    if (moveH > 0.5f) {
                        drawRoundRect(
                            color = colors.light.copy(alpha = 0.80f),
                            topLeft = Offset(x0, bottom - moveH),
                            size = Size(barW, moveH),
                            cornerRadius = r,
                        )
                    }
                    if (briskH > 0.5f) {
                        drawRoundRect(
                            color = colors.good,
                            topLeft = Offset(x0, bottom - briskH),
                            size = Size(barW, briskH),
                            cornerRadius = r,
                        )
                    }
                }
            }
        }

        val avgHrsLabel = result.avg7dMoveHours?.let { "Avg ${"%.1f".format(it)}h · ${result.targetMoveHours}h goal" } ?: "dashed ${result.targetMoveHours}h goal"
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 34.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AxisTick(days.first().date.toString().takeLast(5), align = TextAlign.Start)
            AxisTick(avgHrsLabel, align = TextAlign.Center)
            AxisTick(days.last().date.toString().takeLast(5), align = TextAlign.End)
        }
    }
}

// ── 13. Detected Workouts Mix Bars ───────────────────────────────────────────────────────────

@Composable
fun WorkoutMixBars(
    mix: List<WorkoutTypeMix>,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    if (mix.isEmpty()) return

    val topRows = mix.take(5)
    val maxMin = max(topRows.maxOf { it.totalMinutes }, 1).toDouble()

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        topRows.forEachIndexed { idx, row ->
            val frac = (row.totalMinutes.toDouble() / maxMin).toFloat().coerceIn(0.04f, 1f)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = actLabel(row.label),
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        fontWeight = if (idx == 0) FontWeight.Medium else FontWeight.Normal,
                        color = if (idx == 0) colors.ink else colors.ink2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${row.sessions}x · ${row.totalMinutes}m (${"%.0f".format(row.sharePct)}%)",
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = colors.muted,
                        maxLines = 1,
                    )
                }
                Canvas(Modifier.fillMaxWidth().height(6.dp)) {
                    val r = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                    drawRoundRect(color = colors.rule.copy(alpha = 0.5f), size = size, cornerRadius = r)
                    drawRoundRect(
                        color = if (idx == 0) colors.ink else colors.chart.copy(alpha = 0.78f),
                        size = Size(max(4.dp.toPx(), size.width * frac), size.height),
                        cornerRadius = r,
                    )
                }
            }
        }
    }
}
