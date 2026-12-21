package md.thomas.openoura.cards.sleep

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
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsColors
import md.thomas.openoura.ui.StageBar
import md.thomas.openoura.ui.fmt
import md.thomas.openoura.ui.fmtHours
import md.thomas.openoura.ui.fmtMinutes
import md.thomas.openoura.ui.monotonePath
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// ── Quiet Ink Compose Canvas charts for the Sleep domain ────────────────────────────────────

private fun DrawScope.drawSleepPlotBox(colors: ObsColors) {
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
private fun SleepLegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(7.dp).background(color, CircleShape))
        Text(text = label, fontFamily = Obs.mono, fontSize = 9.sp, color = Obs.colors.ink2, maxLines = 1)
    }
}

@Composable
private fun DateBoundsRow(
    firstDate: String?,
    lastDate: String?,
    leftPadDp: Int = 0,
    centerLabel: String? = null,
) {
    if (firstDate == null) return
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = leftPadDp.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        AxisTick(firstDate.takeLast(5), align = TextAlign.Start)
        if (!centerLabel.isNullOrBlank()) {
            AxisTick(centerLabel, align = TextAlign.Center)
        }
        if (lastDate != null && lastDate != firstDate) {
            AxisTick(lastDate.takeLast(5), align = TextAlign.End)
        }
    }
}

// ── 1. Sleep Duration vs Need Bars ──────────────────────────────────────────────────────────

@Composable
fun SleepDurationNeedChart(
    result: SleepDurationNeedResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val days = result.days
    if (days.isEmpty()) return

    val maxObs = max(days.maxOf { it.hours }, max(result.needHours, result.band.recommendedHighH))
    val domainMax = max(10.0, kotlin.math.ceil(maxObs + 0.5))
    val domainMin = 0.0

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SleepLegendDot(colors.good, "met need")
            SleepLegendDot(colors.chart, ">= ${fmt(result.band.recommendedLowH, 0)}h")
            SleepLegendDot(colors.bad, "< ${fmt(result.band.recommendedLowH, 0)}h")
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(30.dp)
                    .height(126.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 5.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("${domainMax.roundToInt()}h")
                AxisTick("${(domainMax / 2.0).roundToInt()}h")
                AxisTick("0h")
            }

            Canvas(Modifier.weight(1f).height(126.dp)) {
                drawSleepPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                fun yForH(h: Double): Float {
                    val frac = ((h - domainMin) / max(domainMax - domainMin, 1e-6)).coerceIn(0.0, 1.0)
                    return bottom - (plotH * frac).toFloat()
                }

                // Shaded recommended duration band (e.g. 7 to 9 h)
                val yRecHi = yForH(result.band.recommendedHighH)
                val yRecLo = yForH(result.band.recommendedLowH)
                drawRect(
                    color = colors.good.copy(alpha = 0.09f),
                    topLeft = Offset(left, min(yRecHi, yRecLo)),
                    size = Size(plotW, abs(yRecLo - yRecHi)),
                )

                // Dashed personal need line
                val yNeed = yForH(result.needHours)
                drawLine(
                    color = colors.ink2.copy(alpha = 0.70f),
                    start = Offset(left, yNeed),
                    end = Offset(right, yNeed),
                    strokeWidth = 1.0.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                )

                // Dashed observed average sleep duration line
                result.meanHours?.takeIf { it.isFinite() && days.size >= 2 }?.let { avgH ->
                    val yAvg = yForH(avgH)
                    drawLine(
                        color = colors.ink.copy(alpha = 0.80f),
                        start = Offset(left, yAvg),
                        end = Offset(right, yAvg),
                        strokeWidth = 1.0.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 4f)),
                    )
                }

                val n = days.size
                val slotW = plotW / max(n, 1).toFloat()
                val barW = min(16.dp.toPx(), max(4.dp.toPx(), slotW * 0.60f))
                val cr = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())

                days.forEachIndexed { idx, pt ->
                    val cx = left + slotW * (idx + 0.5f)
                    val yTop = yForH(pt.hours)
                    val h = max(2.dp.toPx(), bottom - yTop)
                    val barColor = when {
                        pt.hours >= result.needHours - 1e-9 -> colors.good
                        pt.hours >= result.band.recommendedLowH - 1e-9 -> colors.chart.copy(alpha = 0.78f)
                        else -> colors.bad
                    }
                    drawRoundRect(
                        color = barColor,
                        topLeft = Offset(cx - barW / 2f, bottom - h),
                        size = Size(barW, h),
                        cornerRadius = cr,
                    )
                }
            }
        }

        DateBoundsRow(
            firstDate = days.firstOrNull()?.date,
            lastDate = days.lastOrNull()?.date,
            leftPadDp = 30,
            centerLabel = result.meanHours?.let { "Avg ${fmtHours(it)}" },
        )
    }
}

// ── 2. Rolling 14-Day Sleep Debt Curve + Daily Shortfall Strip ──────────────────────────────

@Composable
fun SleepDebtCurveChart(
    result: SleepDebtCardResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val days = result.days
    if (days.isEmpty()) return

    val accent = colors.debt(result.debtState ?: "none")
    val cumVals = days.mapNotNull { it.cumulativeDebtMin }
    val maxDebt = max(max(cumVals.maxOrNull() ?: 0.0, 240.0), 60.0)
    val domMax = min(660.0, kotlin.math.ceil(maxDebt / 60.0) * 60.0)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Upper panel: cumulative debt curve with 3h / 6h / 9h state boundaries
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(34.dp)
                    .height(106.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 5.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("${(domMax / 60.0).roundToInt()}h")
                AxisTick("${(domMax / 120.0).roundToInt()}h")
                AxisTick("0h")
            }

            Canvas(Modifier.weight(1f).height(106.dp)) {
                drawSleepPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                fun xFor(idx: Int): Float =
                    if (days.size == 1) left + plotW * 0.5f
                    else left + plotW * idx.toFloat() / (days.size - 1).toFloat()

                fun yFor(minVal: Double): Float {
                    val frac = (minVal / max(domMax, 1e-6)).coerceIn(0.0, 1.0)
                    return bottom - (plotH * frac).toFloat()
                }

                // State threshold lines (180m = low, 360m = moderate, 540m = high)
                val dash = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))
                for (thresh in listOf(180.0, 360.0, 540.0)) {
                    if (thresh <= domMax * 0.96) {
                        val ty = yFor(thresh)
                        val tc = when {
                            thresh >= 540.0 -> colors.alert.copy(alpha = 0.45f)
                            thresh >= 360.0 -> colors.bad.copy(alpha = 0.40f)
                            else -> colors.rule
                        }
                        drawLine(tc, Offset(left, ty), Offset(right, ty), strokeWidth = 0.85.dp.toPx(), pathEffect = dash)
                    }
                }

                val pts = days.mapIndexedNotNull { idx, d ->
                    d.cumulativeDebtMin?.let { Offset(xFor(idx), yFor(it)) }
                }
                if (pts.size >= 2) {
                    val curve = monotonePath(pts)
                    val area = Path().apply {
                        addPath(curve)
                        lineTo(pts.last().x, bottom)
                        lineTo(pts.first().x, bottom)
                        close()
                    }
                    drawPath(area, accent.copy(alpha = 0.12f))
                    drawPath(
                        curve,
                        accent.copy(alpha = 0.92f),
                        style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    if (cumVals.size >= 2) {
                        val yAvgDebt = yFor(cumVals.average())
                        drawLine(
                            colors.ink2.copy(alpha = 0.60f),
                            Offset(left, yAvgDebt),
                            Offset(right, yAvgDebt),
                            strokeWidth = 0.9.dp.toPx(),
                            pathEffect = dash,
                        )
                    }
                    drawCircle(colors.paper, radius = 4.dp.toPx(), center = pts.last())
                    drawCircle(accent, radius = 2.8.dp.toPx(), center = pts.last())
                } else if (pts.size == 1) {
                    drawCircle(accent, radius = 3.2.dp.toPx(), center = pts[0])
                }
            }
        }

        // Lower panel: daily shortfall (+) vs surplus (-) bars
        val shortfalls = days.mapNotNull { it.shortfallMin }
        if (shortfalls.isNotEmpty()) {
            val maxAbs = max(shortfalls.maxOf { abs(it) } * 1.15, 45.0)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(
                    modifier = Modifier
                        .width(34.dp)
                        .height(54.dp)
                        .padding(top = 4.dp, bottom = 4.dp, end = 5.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.End,
                ) {
                    AxisTick("short")
                    AxisTick("0")
                    AxisTick("extra")
                }

                Canvas(Modifier.weight(1f).height(54.dp)) {
                    drawSleepPlotBox(colors)
                    val padX = 8.dp.toPx()
                    val padY = 6.dp.toPx()
                    val left = padX
                    val right = max(left + 1f, size.width - padX)
                    val top = padY
                    val bottom = max(top + 1f, size.height - padY)
                    val plotW = right - left
                    val midY = (top + bottom) / 2f
                    val halfH = (bottom - top) / 2f

                    drawLine(colors.ink2.copy(alpha = 0.45f), Offset(left, midY), Offset(right, midY), strokeWidth = 0.8.dp.toPx())

                    val slotW = plotW / max(days.size, 1).toFloat()
                    val barW = min(14.dp.toPx(), max(3.5.dp.toPx(), slotW * 0.58f))
                    val cr = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())

                    days.forEachIndexed { idx, d ->
                        val sf = d.shortfallMin ?: return@forEachIndexed
                        val cx = left + slotW * (idx + 0.5f)
                        val magH = (halfH * (abs(sf) / maxAbs).coerceIn(0.0, 1.0)).toFloat()
                        val col = if (sf > 0.0) colors.bad else colors.good
                        if (magH < 1.5.dp.toPx()) {
                            drawCircle(colors.chart, radius = 1.4.dp.toPx(), center = Offset(cx, midY))
                        } else if (sf > 0.0) {
                            drawRoundRect(col, Offset(cx - barW / 2f, midY - magH), Size(barW, magH), cr)
                        } else {
                            drawRoundRect(col, Offset(cx - barW / 2f, midY), Size(barW, magH), cr)
                        }
                    }
                }
            }
        }

        DateBoundsRow(
            firstDate = days.firstOrNull()?.date,
            lastDate = days.lastOrNull()?.date,
            leftPadDp = 34,
            centerLabel = if (cumVals.isNotEmpty()) "Avg ${fmtMinutes(cumVals.average()).replace("\u2014", "n/a")}" else null,
        )
    }
}

// ── 3. Duration Spread Bands + Range Boxplot Strip ──────────────────────────────────────────

@Composable
fun DurationSpreadChart(
    result: DurationSpreadResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val n = result.nightCount
    if (n <= 0) return

    val loBound = min(4.5, (result.shortest?.hours ?: 6.0) - 0.5)
    val hiBound = max(10.5, (result.longest?.hours ?: 9.0) + 0.5)
    val span = max(hiBound - loBound, 2.0)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Proportional 4-band stacked distribution bar
        Canvas(Modifier.fillMaxWidth().height(12.dp)) {
            val parts = listOf(
                result.shortCount to colors.bad,
                result.borderlineCount to colors.wake,
                result.targetCount to colors.good,
                result.longCount to colors.light,
            ).filter { it.first > 0 }
            val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())
            drawRoundRect(colors.rule, Offset.Zero, size, corner)
            var x = 0f
            for ((cnt, col) in parts) {
                val w = size.width * (cnt.toFloat() / n.toFloat())
                drawRect(col, Offset(x, 0f), Size(w, size.height))
                x += w
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            SleepLegendDot(colors.bad, "<${fmt(result.band.shortCutoffH, 0)}h (${result.shortCount})")
            SleepLegendDot(colors.wake, "${fmt(result.band.shortCutoffH, 0)}-${fmt(result.band.recommendedLowH, 0)}h (${result.borderlineCount})")
            SleepLegendDot(colors.good, "${fmt(result.band.recommendedLowH, 0)}-${fmt(result.band.recommendedHighH, 0)}h (${result.targetCount})")
            SleepLegendDot(colors.light, ">${fmt(result.band.recommendedHighH, 0)}h (${result.longCount})")
        }

        // Box-and-whisker range strip against recommended target corridor
        Canvas(Modifier.fillMaxWidth().height(42.dp)) {
            drawSleepPlotBox(colors)
            val padX = 10.dp.toPx()
            val left = padX
            val right = max(left + 1f, size.width - padX)
            val plotW = right - left
            val midY = size.height / 2f

            fun xFor(h: Double): Float {
                val frac = ((h - loBound) / span).coerceIn(0.0, 1.0)
                return left + (plotW * frac).toFloat()
            }

            // Shaded recommended band
            val xRecLo = xFor(result.band.recommendedLowH)
            val xRecHi = xFor(result.band.recommendedHighH)
            drawRect(
                color = colors.good.copy(alpha = 0.14f),
                topLeft = Offset(xRecLo, 4.dp.toPx()),
                size = Size(max(2f, xRecHi - xRecLo), size.height - 8.dp.toPx()),
            )

            // Full min..max whisker
            val minH = result.shortest?.hours
            val maxH = result.longest?.hours
            if (minH != null && maxH != null) {
                val xMin = xFor(minH)
                val xMax = xFor(maxH)
                drawLine(colors.ink2, Offset(xMin, midY), Offset(xMax, midY), strokeWidth = 1.4.dp.toPx())
                drawLine(colors.ink2, Offset(xMin, midY - 5.dp.toPx()), Offset(xMin, midY + 5.dp.toPx()), strokeWidth = 1.4.dp.toPx())
                drawLine(colors.ink2, Offset(xMax, midY - 5.dp.toPx()), Offset(xMax, midY + 5.dp.toPx()), strokeWidth = 1.4.dp.toPx())
            }

            // IQR box (P25..P75)
            val p25 = result.p25Hours
            val p75 = result.p75Hours
            if (p25 != null && p75 != null) {
                val x25 = xFor(p25)
                val x75 = xFor(p75)
                val boxH = 14.dp.toPx()
                drawRoundRect(
                    color = colors.deep.copy(alpha = 0.28f),
                    topLeft = Offset(x25, midY - boxH / 2f),
                    size = Size(max(3.dp.toPx(), x75 - x25), boxH),
                    cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                )
            }

            // Median marker
            result.medianHours?.let { med ->
                val xm = xFor(med)
                drawCircle(colors.paper, radius = 4.6.dp.toPx(), center = Offset(xm, midY))
                drawCircle(colors.ink, radius = 3.2.dp.toPx(), center = Offset(xm, midY))
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            AxisTick("${fmt(loBound, 1)}h", align = TextAlign.Start)
            AxisTick("median ${fmtHours(result.medianHours)}", align = TextAlign.Center)
            AxisTick("${fmt(hiBound, 1)}h", align = TextAlign.End)
        }
    }
}

// ── 4. Daytime Naps Duration Strip ──────────────────────────────────────────────────────────

@Composable
fun DaytimeNapsChart(
    result: DaytimeNapsResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val naps = result.recentNaps

    if (naps.isEmpty()) {
        Text(
            text = "No daytime naps recorded across ${result.primaryNightCount} nights (0% daytime share).",
            fontFamily = Obs.prose,
            fontSize = 12.sp,
            color = colors.muted,
            modifier = modifier.fillMaxWidth(),
        )
        return
    }

    val maxMin = max(naps.maxOf { it.durationMin } * 1.15, 75.0)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SleepLegendDot(colors.good, "10-30m power (${result.powerNapCount})")
            SleepLegendDot(colors.wake, "31-60m inertia (${result.inertiaNapCount})")
            SleepLegendDot(colors.deep, ">60m (${result.extendedNapCount})")
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(34.dp)
                    .height(104.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 5.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("${maxMin.roundToInt()}m")
                AxisTick("30m")
                AxisTick("0m")
            }

            Canvas(Modifier.weight(1f).height(104.dp)) {
                drawSleepPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                fun yFor(m: Double): Float {
                    val frac = (m / max(maxMin, 1e-6)).coerceIn(0.0, 1.0)
                    return bottom - (plotH * frac).toFloat()
                }

                // Shaded 10 to 30 min power nap band
                val y30 = yFor(30.0)
                val y10 = yFor(10.0)
                drawRect(colors.good.copy(alpha = 0.09f), Offset(left, y30), Size(plotW, abs(y10 - y30)))
                drawLine(
                    colors.good.copy(alpha = 0.45f),
                    Offset(left, y30),
                    Offset(right, y30),
                    strokeWidth = 0.85.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)),
                )
                result.meanNapMin?.takeIf { it.isFinite() && naps.size >= 2 }?.let { avgNap ->
                    val yAvg = yFor(avgNap)
                    drawLine(
                        colors.ink2.copy(alpha = 0.65f),
                        Offset(left, yAvg),
                        Offset(right, yAvg),
                        strokeWidth = 0.9.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                    )
                }

                val slotW = plotW / max(naps.size, 1).toFloat()
                val barW = min(16.dp.toPx(), max(5.dp.toPx(), slotW * 0.56f))
                val cr = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())

                naps.forEachIndexed { idx, nap ->
                    val cx = left + slotW * (idx + 0.5f)
                    val yTop = yFor(nap.durationMin)
                    val h = max(3.dp.toPx(), bottom - yTop)
                    val col = when (nap.zone) {
                        NapLengthZone.POWER -> colors.good
                        NapLengthZone.INERTIA -> colors.wake
                        NapLengthZone.EXTENDED -> colors.deep
                    }
                    drawRoundRect(col, Offset(cx - barW / 2f, bottom - h), Size(barW, h), cr)
                    if (nap.isLateAfternoon) {
                        drawCircle(colors.bad, radius = 2.2.dp.toPx(), center = Offset(cx, max(top + 2f, yTop - 4.dp.toPx())))
                    }
                }
            }
        }

        DateBoundsRow(naps.firstOrNull()?.date, naps.lastOrNull()?.date, leftPadDp = 34)
    }
}

// ── 6. Schedule Consistency 24h Circular Clock Dial + Twin SD Strips ────────────────────────

@Composable
fun ScheduleClockDialChart(
    result: ScheduleConsistencyResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SleepLegendDot(colors.deep, "bedtime")
            SleepLegendDot(colors.good, "wake time")
            Text(
                text = result.rating ?: "",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = when (result.rating) {
                    "tight" -> colors.good
                    "moderate" -> colors.chart
                    else -> colors.bad
                },
            )
        }

        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(164.dp)) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                val outerR = min(size.width, size.height) * 0.43f
                val innerR = outerR * 0.68f

                // Outer dial ring & inner ring
                drawCircle(colors.rule, radius = outerR, center = Offset(cx, cy), style = Stroke(1.0.dp.toPx()))
                drawCircle(colors.rule.copy(alpha = 0.45f), radius = innerR, center = Offset(cx, cy), style = Stroke(0.7.dp.toPx()))

                // 00:00 at top (-90 deg), clockwise 15 deg per hour
                fun ptAt(hour: Double, radius: Float): Offset {
                    val rad = (hour / 24.0) * 2.0 * PI - PI / 2.0
                    return Offset(cx + (radius * cos(rad)).toFloat(), cy + (radius * sin(rad)).toFloat())
                }

                // 8 clock tick spokes (every 3h)
                for (h in listOf(0, 3, 6, 9, 12, 15, 18, 21)) {
                    val major = h % 6 == 0
                    val p0 = ptAt(h.toDouble(), outerR * (if (major) 0.86f else 0.92f))
                    val p1 = ptAt(h.toDouble(), outerR * 1.03f)
                    drawLine(
                        color = if (major) colors.ink2.copy(alpha = 0.65f) else colors.rule,
                        start = p0,
                        end = p1,
                        strokeWidth = if (major) 1.2.dp.toPx() else 0.7.dp.toPx(),
                    )
                }

                // Individual bedtime dots on outer track
                for (bh in result.recentBedHours) {
                    drawCircle(
                        color = colors.deep.copy(alpha = 0.42f),
                        radius = 2.6.dp.toPx(),
                        center = ptAt(bh, outerR * 0.92f),
                    )
                }
                // Individual wake dots on inner track
                for (wh in result.recentWakeHours) {
                    drawCircle(
                        color = colors.good.copy(alpha = 0.48f),
                        radius = 2.6.dp.toPx(),
                        center = ptAt(wh, innerR * 0.92f),
                    )
                }

                // Bedtime circular resultant vector
                result.bedtime?.meanHour?.let { mh ->
                    val len = outerR * (0.30f + 0.62f * result.bedtime.resultantR.toFloat())
                    val tip = ptAt(mh, len)
                    drawLine(colors.deep, Offset(cx, cy), tip, strokeWidth = 2.0.dp.toPx(), cap = StrokeCap.Round)
                    drawCircle(colors.paper, radius = 4.2.dp.toPx(), center = tip)
                    drawCircle(colors.deep, radius = 3.0.dp.toPx(), center = tip)
                }

                // Wake circular resultant vector
                result.wakeTime?.meanHour?.let { mh ->
                    val len = innerR * (0.30f + 0.62f * result.wakeTime.resultantR.toFloat())
                    val tip = ptAt(mh, len)
                    drawLine(colors.good, Offset(cx, cy), tip, strokeWidth = 2.0.dp.toPx(), cap = StrokeCap.Round)
                    drawCircle(colors.paper, radius = 4.2.dp.toPx(), center = tip)
                    drawCircle(colors.good, radius = 3.0.dp.toPx(), center = tip)
                }

                drawCircle(colors.ink, radius = 2.4.dp.toPx(), center = Offset(cx, cy))
            }

            // Cardinal clock labels around dial
            Box(Modifier.size(192.dp)) {
                AxisTick("00:00", Modifier.align(Alignment.TopCenter), TextAlign.Center)
                AxisTick("12:00", Modifier.align(Alignment.BottomCenter), TextAlign.Center)
                AxisTick("18", Modifier.align(Alignment.CenterStart), TextAlign.Start)
                AxisTick("06", Modifier.align(Alignment.CenterEnd), TextAlign.End)
            }
        }

        // Twin circular SD strips (0..90 min scale with 30m and 60m markers)
        SdGaugeRow("BED SD", result.bedtime?.circularSdMin, colors.deep)
        SdGaugeRow("WAKE SD", result.wakeTime?.circularSdMin, colors.good)
    }
}

@Composable
private fun SdGaugeRow(label: String, sdMin: Double?, accent: Color) {
    val colors = Obs.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.width(56.dp), fontFamily = Obs.mono, fontSize = 9.sp, color = colors.muted)
        Canvas(Modifier.weight(1f).height(12.dp)) {
            val cr = CornerRadius(3.dp.toPx(), 3.dp.toPx())
            drawRoundRect(colors.rule.copy(alpha = 0.6f), Offset.Zero, size, cr)
            for (mark in listOf(30.0, 60.0)) {
                val mx = size.width * (mark / 90.0).toFloat()
                drawLine(colors.ink2.copy(alpha = 0.4f), Offset(mx, 0f), Offset(mx, size.height), strokeWidth = 0.8.dp.toPx())
            }
            sdMin?.takeIf { it.isFinite() }?.let { v ->
                val w = max(4.dp.toPx(), size.width * (v / 90.0).toFloat().coerceIn(0f, 1f))
                val tone = when {
                    v <= 30.0 -> accent
                    v <= 60.0 -> colors.chart
                    else -> colors.bad
                }
                drawRoundRect(tone.copy(alpha = 0.82f), Offset.Zero, Size(w, size.height), cr)
            }
        }
        Text(
            text = sdMin?.let { "+/-${fmtMinutes(it).replace("\u2014", "n/a")}" } ?: "n/a",
            modifier = Modifier.width(48.dp),
            fontFamily = Obs.mono,
            fontSize = 10.sp,
            color = colors.ink,
            textAlign = TextAlign.End,
        )
    }
}

// ── 7. Sleep Regularity Index (Phillips 2017 — SRI ONLY) ────────────────────────────────────

@Composable
fun SleepRegularityChart(
    result: SleepRegularityCardResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val score = result.sriScore
    val sriTone = when {
        score == null -> colors.muted
        score >= 75.0 -> colors.good
        score >= 60.0 -> colors.chart
        else -> colors.bad
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // 0..100 horizontal gauge bar with 60, 75, 85 clinical ticks
        Canvas(Modifier.fillMaxWidth().height(26.dp)) {
            val inset = 4.dp.toPx()
            val barW = max(1f, size.width - inset * 2f)
            val barH = 12.dp.toPx()
            val barTop = (size.height - barH) / 2f
            val cr = CornerRadius(4.dp.toPx(), 4.dp.toPx())

            drawRoundRect(colors.rule.copy(alpha = 0.65f), Offset(inset, barTop), Size(barW, barH), cr)
            for (mark in listOf(60f, 75f, 85f)) {
                val mx = inset + barW * (mark / 100f)
                drawLine(colors.ink2.copy(alpha = 0.45f), Offset(mx, barTop - 3.dp.toPx()), Offset(mx, barTop + barH + 3.dp.toPx()), 0.9.dp.toPx())
            }
            score?.takeIf { it.isFinite() }?.let { s ->
                val frac = (s / 100.0).toFloat().coerceIn(0f, 1f)
                val fillW = max(3.dp.toPx(), barW * frac)
                drawRoundRect(sriTone.copy(alpha = 0.85f), Offset(inset, barTop), Size(fillW, barH), cr)
                drawCircle(colors.paper, radius = 4.5.dp.toPx(), center = Offset(inset + fillW, barTop + barH / 2f))
                drawCircle(sriTone, radius = 3.2.dp.toPx(), center = Offset(inset + fillW, barTop + barH / 2f))
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (lbl in listOf("0", "60", "75", "85", "100")) {
                Text(lbl, fontFamily = Obs.mono, fontSize = 9.sp, color = if (lbl == "75" || lbl == "85") colors.good else colors.muted)
            }
        }

        // Consecutive-day pair SRI mini bars when >= 2 pairs exist
        val pairs = result.dailyPairs
        if (pairs.size >= 2) {
            Canvas(Modifier.fillMaxWidth().height(64.dp)) {
                drawSleepPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 8.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                fun yFor(v: Double): Float {
                    val frac = (v / 100.0).coerceIn(0.0, 1.0)
                    return bottom - (plotH * frac).toFloat()
                }

                val y75 = yFor(75.0)
                drawLine(
                    colors.good.copy(alpha = 0.50f),
                    Offset(left, y75),
                    Offset(right, y75),
                    strokeWidth = 0.85.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)),
                )
                val pairAvg = pairs.map { it.sriScore }.average()
                if (pairAvg.isFinite()) {
                    val yAvg = yFor(pairAvg)
                    drawLine(
                        colors.ink2.copy(alpha = 0.65f),
                        Offset(left, yAvg),
                        Offset(right, yAvg),
                        strokeWidth = 0.9.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                    )
                }

                val slotW = plotW / pairs.size.toFloat()
                val barW = min(14.dp.toPx(), max(4.dp.toPx(), slotW * 0.58f))
                val cr = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                pairs.forEachIndexed { idx, p ->
                    val cx = left + slotW * (idx + 0.5f)
                    val yTop = yFor(p.sriScore)
                    val h = max(2.dp.toPx(), bottom - yTop)
                    val col = when {
                        p.sriScore >= 75.0 -> colors.good
                        p.sriScore >= 60.0 -> colors.chart.copy(alpha = 0.78f)
                        else -> colors.bad
                    }
                    drawRoundRect(col, Offset(cx - barW / 2f, bottom - h), Size(barW, h), cr)
                }
            }
            DateBoundsRow(pairs.first().date, pairs.last().date)
        }
    }
}

// ── 8. Sleep Efficiency Trend + Asleep vs In-Bed Strip ──────────────────────────────────────

@Composable
fun SleepEfficiencyChart(
    result: SleepEfficiencyResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val pts = result.recentPoints
    if (pts.isEmpty()) return

    val minObs = pts.minOf { it.efficiencyPct }
    val domLo = min(65.0, kotlin.math.floor(minObs / 5.0) * 5.0 - 5.0).coerceAtLeast(0.0)
    val domHi = 100.0
    val domSpan = max(domHi - domLo, 10.0)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(34.dp)
                    .height(114.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 5.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("100%")
                AxisTick("85%")
                AxisTick("${domLo.roundToInt()}%")
            }

            Canvas(Modifier.weight(1f).height(114.dp)) {
                drawSleepPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                fun xFor(idx: Int): Float =
                    if (pts.size == 1) left + plotW * 0.5f
                    else left + plotW * idx.toFloat() / (pts.size - 1).toFloat()

                fun yFor(pct: Double): Float {
                    val frac = ((pct - domLo) / domSpan).coerceIn(0.0, 1.0)
                    return bottom - (plotH * frac).toFloat()
                }

                // Shaded >= 85% clinical target band
                val y85 = yFor(85.0)
                drawRect(colors.good.copy(alpha = 0.09f), Offset(left, top), Size(plotW, max(1f, y85 - top)))
                val dash = PathEffect.dashPathEffect(floatArrayOf(5f, 4f))
                drawLine(colors.good.copy(alpha = 0.65f), Offset(left, y85), Offset(right, y85), 1.0.dp.toPx(), pathEffect = dash)

                if (75.0 > domLo) {
                    val y75 = yFor(75.0)
                    drawLine(colors.bad.copy(alpha = 0.45f), Offset(left, y75), Offset(right, y75), 0.85.dp.toPx(), pathEffect = dash)
                }

                result.meanEfficiencyPct?.takeIf { it.isFinite() && pts.size >= 2 }?.let { avgEff ->
                    val yAvg = yFor(avgEff)
                    drawLine(colors.ink2.copy(alpha = 0.65f), Offset(left, yAvg), Offset(right, yAvg), 0.95.dp.toPx(), pathEffect = dash)
                }

                val coords = pts.mapIndexed { idx, p -> Offset(xFor(idx), yFor(p.efficiencyPct)) }
                if (coords.size >= 2) {
                    val path = monotonePath(coords)
                    drawPath(
                        path,
                        colors.ink.copy(alpha = 0.85f),
                        style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
                pts.forEachIndexed { idx, p ->
                    val dotCol = when {
                        p.efficiencyPct >= 85.0 -> colors.good
                        p.efficiencyPct >= 75.0 -> colors.chart
                        else -> colors.bad
                    }
                    drawCircle(colors.paper, radius = 3.8.dp.toPx(), center = coords[idx])
                    drawCircle(dotCol, radius = 2.6.dp.toPx(), center = coords[idx])
                }
            }
        }

        DateBoundsRow(
            firstDate = pts.firstOrNull()?.date,
            lastDate = pts.lastOrNull()?.date,
            leftPadDp = 34,
            centerLabel = result.meanEfficiencyPct?.let { "Avg ${fmt(it, 0)}%" },
        )

        // Proportion strip: average asleep vs awake in bed
        val asleep = result.meanAsleepMin
        val inBed = result.meanInBedMin
        if (asleep != null && inBed != null && inBed > 0.0) {
            val frac = (asleep / inBed).toFloat().coerceIn(0f, 1f)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Canvas(Modifier.fillMaxWidth().height(8.dp)) {
                    val cr = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                    drawRoundRect(colors.wake.copy(alpha = 0.45f), Offset.Zero, size, cr)
                    drawRoundRect(colors.deep.copy(alpha = 0.85f), Offset.Zero, Size(size.width * frac, size.height), cr)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    AxisTick("asleep ${fmtMinutes(asleep)}", align = TextAlign.Start)
                    AxisTick("awake in bed ${fmtMinutes(result.meanAwakeInBedMin)}", align = TextAlign.End)
                }
            }
        }
    }
}

// ── 9. Latency (SOL) & WASO Stacked Bars ────────────────────────────────────────────────────

@Composable
fun LatencyWasoChart(
    result: LatencyAndWasoResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val pts = result.recentPoints
    if (pts.isEmpty()) return

    val targetCombined = result.solIdealLimitMin + result.wasoGoodLimitMin
    val maxTotal = max(pts.maxOf { it.totalWakeMin } * 1.15, targetCombined * 1.4)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            SleepLegendDot(colors.light, "SOL (onset)")
            SleepLegendDot(colors.wake, "WASO (mid-night)")
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(34.dp)
                    .height(116.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 5.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("${maxTotal.roundToInt()}m")
                AxisTick("${(maxTotal / 2.0).roundToInt()}m")
                AxisTick("0m")
            }

            Canvas(Modifier.weight(1f).height(116.dp)) {
                drawSleepPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                fun hFor(minVal: Double): Float =
                    (plotH * (minVal / max(maxTotal, 1e-6)).coerceIn(0.0, 1.0)).toFloat()

                // Combined NSF target line (e.g. 15m SOL + 20m WASO = 35m)
                val yTarget = bottom - hFor(targetCombined)
                drawLine(
                    colors.good.copy(alpha = 0.60f),
                    Offset(left, yTarget),
                    Offset(right, yTarget),
                    strokeWidth = 0.9.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                )

                // Personal average total wake line
                if (pts.size >= 2) {
                    val avgWake = pts.map { it.totalWakeMin }.average()
                    if (avgWake.isFinite()) {
                        val yAvg = bottom - hFor(avgWake)
                        drawLine(
                            colors.ink2.copy(alpha = 0.65f),
                            Offset(left, yAvg),
                            Offset(right, yAvg),
                            strokeWidth = 0.9.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 4f)),
                        )
                    }
                }

                val slotW = plotW / max(pts.size, 1).toFloat()
                val barW = min(16.dp.toPx(), max(4.dp.toPx(), slotW * 0.58f))
                val cr = CornerRadius(2.dp.toPx(), 2.dp.toPx())

                pts.forEachIndexed { idx, p ->
                    val cx = left + slotW * (idx + 0.5f)
                    val x0 = cx - barW / 2f
                    val solH = hFor(p.solMin)
                    val wasoH = hFor(p.wasoMin)
                    if (solH > 0.5f) {
                        drawRoundRect(colors.light, Offset(x0, bottom - solH), Size(barW, solH), cr)
                    }
                    if (wasoH > 0.5f) {
                        val yTop = max(top, bottom - solH - wasoH)
                        drawRoundRect(colors.wake, Offset(x0, yTop), Size(barW, max(1f, bottom - solH - yTop)), cr)
                    }
                }
            }
        }

        val avgTotalWake = pts.map { it.totalWakeMin }.average()
        DateBoundsRow(
            firstDate = pts.firstOrNull()?.date,
            lastDate = pts.lastOrNull()?.date,
            leftPadDp = 34,
            centerLabel = if (avgTotalWake.isFinite()) "Avg ${fmtMinutes(avgTotalWake).replace("\u2014", "n/a")}" else null,
        )
    }
}

// ── 10. Sleep Fragmentation Index & Awakenings ──────────────────────────────────────────────

@Composable
fun SleepFragmentationChart(
    result: SleepFragmentationResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val pts = result.recentPoints
    if (pts.isEmpty()) return

    val maxFrag = max(pts.maxOf { it.fragIndex } * 1.18, result.normHigh * 1.25)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(36.dp)
                    .height(112.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 5.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("${fmt(maxFrag, 0)}/h")
                AxisTick("${fmt(maxFrag / 2.0, 0)}/h")
                AxisTick("0")
            }

            Canvas(Modifier.weight(1f).height(112.dp)) {
                drawSleepPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                fun xFor(idx: Int): Float =
                    if (pts.size == 1) left + plotW * 0.5f
                    else left + plotW * idx.toFloat() / (pts.size - 1).toFloat()

                fun yFor(v: Double): Float {
                    val frac = (v / max(maxFrag, 1e-6)).coerceIn(0.0, 1.0)
                    return bottom - (plotH * frac).toFloat()
                }

                // Shaded Swihart 2008 / Laffan 2010 community IQR (7.7 to 13.5 transitions/h)
                val yNormHi = yFor(result.normHigh)
                val yNormLo = yFor(result.normLow)
                drawRect(
                    color = colors.chart.copy(alpha = 0.13f),
                    topLeft = Offset(left, min(yNormHi, yNormLo)),
                    size = Size(plotW, abs(yNormLo - yNormHi)),
                )
                val dash = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))
                drawLine(colors.chart.copy(alpha = 0.45f), Offset(left, yNormHi), Offset(right, yNormHi), 0.85.dp.toPx(), pathEffect = dash)
                drawLine(colors.good.copy(alpha = 0.45f), Offset(left, yNormLo), Offset(right, yNormLo), 0.85.dp.toPx(), pathEffect = dash)
                result.meanFragIndex?.takeIf { it.isFinite() && pts.size >= 2 }?.let { avgFrag ->
                    val yAvg = yFor(avgFrag)
                    drawLine(colors.ink2.copy(alpha = 0.68f), Offset(left, yAvg), Offset(right, yAvg), 0.95.dp.toPx(), pathEffect = dash)
                }

                val coords = pts.mapIndexed { idx, p -> Offset(xFor(idx), yFor(p.fragIndex)) }
                if (coords.size >= 2) {
                    val curve = monotonePath(coords)
                    drawPath(curve, colors.ink.copy(alpha = 0.82f), style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
                pts.forEachIndexed { idx, p ->
                    val col = when {
                        p.fragIndex < 8.0 -> colors.good
                        p.fragIndex <= 13.5 -> colors.ink
                        else -> colors.bad
                    }
                    drawCircle(colors.paper, radius = 3.8.dp.toPx(), center = coords[idx])
                    drawCircle(col, radius = 2.6.dp.toPx(), center = coords[idx])
                }
            }
        }

        // Compact awakenings per night bar row underneath
        val maxAwak = max(pts.maxOf { it.awakenings }, 4).toDouble()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AxisTick("wake", Modifier.width(36.dp).padding(end = 5.dp), TextAlign.End)
            Canvas(Modifier.weight(1f).height(34.dp)) {
                drawSleepPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 5.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val bottom = max(padY + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - padY
                val slotW = plotW / max(pts.size, 1).toFloat()
                val barW = min(14.dp.toPx(), max(3.5.dp.toPx(), slotW * 0.55f))
                val cr = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx())
                pts.forEachIndexed { idx, p ->
                    val cx = left + slotW * (idx + 0.5f)
                    val h = max(2.dp.toPx(), (plotH * (p.awakenings / maxAwak).coerceIn(0.0, 1.0)).toFloat())
                    val col = if (p.awakenings <= 2) colors.good.copy(alpha = 0.75f) else colors.wake
                    drawRoundRect(col, Offset(cx - barW / 2f, bottom - h), Size(barW, h), cr)
                }
            }
        }

        DateBoundsRow(
            firstDate = pts.firstOrNull()?.date,
            lastDate = pts.lastOrNull()?.date,
            leftPadDp = 36,
            centerLabel = result.meanFragIndex?.let { "Avg ${fmt(it, 1)}/h" },
        )
    }
}

// ── 11. Sleep Architecture Mix vs Age Norms ─────────────────────────────────────────────────

@Composable
fun StageAgeNormsChart(
    result: SleepArchitectureResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    if (result.rows.isEmpty()) return

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        StageBar(
            deep = result.meanDeepPct,
            light = result.meanLightPct,
            rem = result.meanRemPct,
            wake = result.meanWakePct,
            height = 12.dp,
        )

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in result.rows) {
                val stageColor = colors.stage(row.norm.code)
                val scaleMax = if (row.norm.code == 2) 80.0 else 45.0
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = row.norm.label.uppercase(),
                        modifier = Modifier.width(42.dp),
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink2,
                    )
                    Canvas(Modifier.weight(1f).height(18.dp)) {
                        val midY = size.height / 2f
                        fun xFor(pct: Double): Float =
                            (size.width * (pct / scaleMax).coerceIn(0.0, 1.0)).toFloat()

                        drawLine(colors.rule, Offset(0f, midY), Offset(size.width, midY), 1.2.dp.toPx())

                        // Age-norm shaded reference band
                        val xLo = xFor(row.norm.lowPct)
                        val xHi = xFor(row.norm.highPct)
                        val bandH = 10.dp.toPx()
                        drawRoundRect(
                            color = stageColor.copy(alpha = 0.22f),
                            topLeft = Offset(xLo, midY - bandH / 2f),
                            size = Size(max(3.dp.toPx(), xHi - xLo), bandH),
                            cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                        )

                        // Observed average dot
                        val xm = xFor(row.actualPct)
                        drawCircle(colors.paper, radius = 5.dp.toPx(), center = Offset(xm, midY))
                        drawCircle(stageColor, radius = 3.6.dp.toPx(), center = Offset(xm, midY))
                    }
                    Text(
                        text = "${fmt(row.actualPct, 0)}% (${fmt(row.norm.lowPct, 0)}-${fmt(row.norm.highPct, 0)}%)",
                        modifier = Modifier.width(86.dp),
                        fontFamily = Obs.mono,
                        fontSize = 9.sp,
                        color = if (row.status == "within norm") colors.ink else colors.muted,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

// ── 12. Restorative Share & Night Half Ultradian Balance ────────────────────────────────────

@Composable
fun UltradianBalanceChart(
    result: UltradianBalanceResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // First-half vs second-half split bars
        result.meanDeepFirstHalfPct?.let { deepFirst ->
            HalfSplitBar(
                label = "DEEP",
                leftPct = deepFirst,
                leftLabel = "1st half ${fmt(deepFirst, 0)}%",
                rightLabel = "2nd half ${fmt(100.0 - deepFirst, 0)}%",
                leftColor = colors.deep,
                rightColor = colors.deep.copy(alpha = 0.20f),
                targetXFrac = 0.60f,
            )
        }
        result.meanRemSecondHalfPct?.let { remSecond ->
            val remFirst = (100.0 - remSecond).coerceIn(0.0, 100.0)
            HalfSplitBar(
                label = "REM",
                leftPct = remFirst,
                leftLabel = "1st half ${fmt(remFirst, 0)}%",
                rightLabel = "2nd half ${fmt(remSecond, 0)}%",
                leftColor = colors.rem.copy(alpha = 0.20f),
                rightColor = colors.rem,
                targetXFrac = 0.40f,
            )
        }

        // Nightly restorative share (Deep + REM %) bar row
        val restPts = result.recentPoints.filter { it.restorativePct != null }
        if (restPts.size >= 2) {
            val maxPct = max(restPts.maxOf { it.restorativePct!! } * 1.15, 55.0).coerceAtMost(100.0)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AxisTick("NIGHTLY RESTORATIVE SHARE (DEEP + REM %)", align = TextAlign.Start)
                Canvas(Modifier.fillMaxWidth().height(60.dp)) {
                    drawSleepPlotBox(colors)
                    val padX = 8.dp.toPx()
                    val padY = 8.dp.toPx()
                    val left = padX
                    val right = max(left + 1f, size.width - padX)
                    val top = padY
                    val bottom = max(top + 1f, size.height - padY)
                    val plotW = right - left
                    val plotH = bottom - top

                    fun yFor(v: Double): Float {
                        val frac = (v / max(maxPct, 1e-6)).coerceIn(0.0, 1.0)
                        return bottom - (plotH * frac).toFloat()
                    }

                    // 35% restorative guide + personal average guide
                    val y35 = yFor(35.0)
                    drawLine(
                        colors.good.copy(alpha = 0.55f),
                        Offset(left, y35),
                        Offset(right, y35),
                        0.85.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)),
                    )
                    result.meanRestorativePct?.takeIf { it.isFinite() }?.let { avgRest ->
                        val yAvg = yFor(avgRest)
                        drawLine(
                            colors.ink2.copy(alpha = 0.65f),
                            Offset(left, yAvg),
                            Offset(right, yAvg),
                            0.9.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                        )
                    }

                    val slotW = plotW / restPts.size.toFloat()
                    val barW = min(14.dp.toPx(), max(4.dp.toPx(), slotW * 0.58f))
                    val cr = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                    restPts.forEachIndexed { idx, p ->
                        val v = p.restorativePct ?: return@forEachIndexed
                        val cx = left + slotW * (idx + 0.5f)
                        val yTop = yFor(v)
                        val h = max(2.dp.toPx(), bottom - yTop)
                        val col = if (v >= 35.0) colors.deep.copy(alpha = 0.78f) else colors.chart.copy(alpha = 0.65f)
                        drawRoundRect(col, Offset(cx - barW / 2f, bottom - h), Size(barW, h), cr)
                    }
                }
                DateBoundsRow(restPts.first().date, restPts.last().date)
            }
        }
    }
}

@Composable
private fun HalfSplitBar(
    label: String,
    leftPct: Double,
    leftLabel: String,
    rightLabel: String,
    leftColor: Color,
    rightColor: Color,
    targetXFrac: Float,
) {
    val colors = Obs.colors
    val frac = (leftPct / 100.0).toFloat().coerceIn(0f, 1f)
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("$label · $leftLabel", fontFamily = Obs.mono, fontSize = 10.sp, color = colors.ink2)
            Text(rightLabel, fontFamily = Obs.mono, fontSize = 10.sp, color = colors.muted)
        }
        Canvas(Modifier.fillMaxWidth().height(12.dp)) {
            val cr = CornerRadius(3.dp.toPx(), 3.dp.toPx())
            drawRoundRect(rightColor, Offset.Zero, size, cr)
            drawRoundRect(leftColor, Offset.Zero, Size(size.width * frac, size.height), cr)
            // Midpoint 50% tick
            drawLine(colors.paper, Offset(size.width * 0.5f, 0f), Offset(size.width * 0.5f, size.height), 1.2.dp.toPx())
            // Physiological 60% target guide
            val tx = size.width * targetXFrac
            drawLine(colors.ink2.copy(alpha = 0.55f), Offset(tx, 0f), Offset(tx, size.height), 0.9.dp.toPx())
        }
    }
}

// ── 13. Ultradian Sleep Cycles & REM Latency ────────────────────────────────────────────────

@Composable
fun CyclesRemLatencyChart(
    result: CyclesAndRemLatencyResult,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val pts = result.recentPoints
    if (pts.isEmpty()) return

    val remLatVals = pts.mapNotNull { it.remLatencyMin }
    val maxLat = max(max(remLatVals.maxOrNull() ?: 120.0, 140.0) * 1.12, 150.0)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Upper panel: REM latency over shaded 70..120 min typical band
        if (remLatVals.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(
                    modifier = Modifier
                        .width(36.dp)
                        .height(104.dp)
                        .padding(top = 8.dp, bottom = 8.dp, end = 5.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.End,
                ) {
                    AxisTick("${maxLat.roundToInt()}m")
                    AxisTick("90m")
                    AxisTick("0m")
                }

                Canvas(Modifier.weight(1f).height(104.dp)) {
                    drawSleepPlotBox(colors)
                    val padX = 8.dp.toPx()
                    val padY = 10.dp.toPx()
                    val left = padX
                    val right = max(left + 1f, size.width - padX)
                    val top = padY
                    val bottom = max(top + 1f, size.height - padY)
                    val plotW = right - left
                    val plotH = bottom - top

                    fun xFor(idx: Int): Float =
                        if (pts.size == 1) left + plotW * 0.5f
                        else left + plotW * idx.toFloat() / (pts.size - 1).toFloat()

                    fun yFor(m: Double): Float {
                        val frac = (m / max(maxLat, 1e-6)).coerceIn(0.0, 1.0)
                        return bottom - (plotH * frac).toFloat()
                    }

                    // Shaded 70..120 min typical REM latency band (Carskadon & Dement 2011)
                    val y120 = yFor(120.0)
                    val y70 = yFor(70.0)
                    drawRect(colors.rem.copy(alpha = 0.12f), Offset(left, y120), Size(plotW, abs(y70 - y120)))
                    val dash = PathEffect.dashPathEffect(floatArrayOf(4f, 4f))
                    drawLine(colors.rem.copy(alpha = 0.50f), Offset(left, y120), Offset(right, y120), 0.85.dp.toPx(), pathEffect = dash)
                    drawLine(colors.rem.copy(alpha = 0.50f), Offset(left, y70), Offset(right, y70), 0.85.dp.toPx(), pathEffect = dash)
                    result.meanRemLatencyMin?.takeIf { it.isFinite() && remLatVals.size >= 2 }?.let { avgLat ->
                        val yAvg = yFor(avgLat)
                        drawLine(colors.ink2.copy(alpha = 0.68f), Offset(left, yAvg), Offset(right, yAvg), 0.95.dp.toPx(), pathEffect = dash)
                    }

                    val latCoords = pts.mapIndexedNotNull { idx, p ->
                        p.remLatencyMin?.let { idx to Offset(xFor(idx), yFor(it)) }
                    }
                    if (latCoords.size >= 2) {
                        val path = monotonePath(latCoords.map { it.second })
                        drawPath(path, colors.ink.copy(alpha = 0.78f), style = Stroke(1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                    for ((idx, coord) in latCoords) {
                        val v = pts[idx].remLatencyMin ?: continue
                        val dotCol = if (v in 70.0..120.0) colors.rem else colors.bad
                        drawCircle(colors.paper, radius = 3.8.dp.toPx(), center = coord)
                        drawCircle(dotCol, radius = 2.6.dp.toPx(), center = coord)
                    }
                }
            }
        }

        // Lower panel: Ultradian cycle count bars (target 4 to 6 cycles)
        val maxCyc = max(pts.maxOf { it.cycles }, 6).toDouble()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AxisTick("cyc", Modifier.width(36.dp).padding(end = 5.dp), TextAlign.End)
            Canvas(Modifier.weight(1f).height(42.dp)) {
                drawSleepPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 6.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val bottom = max(padY + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - padY

                val y4 = bottom - (plotH * (4.0 / maxCyc).coerceIn(0.0, 1.0)).toFloat()
                drawLine(
                    colors.good.copy(alpha = 0.50f),
                    Offset(left, y4),
                    Offset(right, y4),
                    0.8.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)),
                )

                val slotW = plotW / max(pts.size, 1).toFloat()
                val barW = min(14.dp.toPx(), max(4.dp.toPx(), slotW * 0.56f))
                val cr = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                pts.forEachIndexed { idx, p ->
                    val cx = left + slotW * (idx + 0.5f)
                    val h = max(2.dp.toPx(), (plotH * (p.cycles / maxCyc).coerceIn(0.0, 1.0)).toFloat())
                    val col = if (p.cycles in 4..6) colors.good else colors.chart.copy(alpha = 0.72f)
                    drawRoundRect(col, Offset(cx - barW / 2f, bottom - h), Size(barW, h), cr)
                }
            }
        }

        DateBoundsRow(
            firstDate = pts.firstOrNull()?.date,
            lastDate = pts.lastOrNull()?.date,
            leftPadDp = 36,
            centerLabel = result.meanCycles?.let { "Avg ${fmt(it, 1)} cyc" },
        )
    }
}
