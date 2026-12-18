package md.thomas.openoura.cards.ring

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
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsColors
import md.thomas.openoura.ui.fmt
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Quiet Ink dependency-free Jetpack Compose Canvas charts for the Ring & Data domain.
 *
 * Uses `Obs.colors`, `Obs.mono`, and `Obs.prose` strictly with semantic color restraint.
 */

private fun DrawScope.drawRingPlotBox(colors: ObsColors) {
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
private fun RingLegendDot(color: Color, label: String) {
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

private val SESSION_DATE_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM/dd")
private val CLOCK_HM_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

// ── Charge Cycles Range Bars (start% to end% per charge session) ──────────────────────────────

@Composable
fun ChargeSessionsChart(
    summary: ChargeCyclesSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val sessions = summary.recentSessions
    if (sessions.isEmpty()) return
    val zone = ZoneId.systemDefault()

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(34.dp)
                    .height(108.dp)
                    .padding(top = 6.dp, bottom = 6.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("100%")
                AxisTick("50%")
                AxisTick("0%")
            }

            Canvas(Modifier.weight(1f).height(108.dp)) {
                drawRingPlotBox(colors)
                val padX = 10.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                for (refPct in listOf(100f, 50f, 20f)) {
                    val y = bottom - plotH * (refPct / 100f)
                    drawLine(
                        color = if (refPct == 20f) colors.bad.copy(alpha = 0.35f) else colors.rule.copy(alpha = 0.55f),
                        start = Offset(left, y),
                        end = Offset(right, y),
                        strokeWidth = 0.7.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)),
                    )
                }

                val n = sessions.size
                val slotW = plotW / max(n, 1).toFloat()
                val barW = min(18.dp.toPx(), max(6.dp.toPx(), slotW * 0.50f))
                val radius = CornerRadius(3.dp.toPx(), 3.dp.toPx())

                sessions.forEachIndexed { idx, s ->
                    val cx = left + slotW * (idx + 0.5f)
                    val x0 = cx - barW / 2f
                    val yStart = bottom - plotH * (s.startPct.coerceIn(0, 100) / 100f)
                    val yEnd = bottom - plotH * (s.endPct.coerceIn(0, 100) / 100f)
                    val barH = max(4.dp.toPx(), abs(yStart - yEnd))

                    // Faint track from 0% to start% showing pre-charge level
                    if (yStart < bottom) {
                        drawRoundRect(
                            color = colors.rule.copy(alpha = 0.45f),
                            topLeft = Offset(x0, yStart),
                            size = Size(barW, bottom - yStart),
                            cornerRadius = radius,
                        )
                    }
                    // Highlighted charge gain segment
                    drawRoundRect(
                        color = if (idx == sessions.lastIndex) colors.good else colors.good.copy(alpha = 0.72f),
                        topLeft = Offset(x0, min(yEnd, yStart)),
                        size = Size(barW, barH),
                        cornerRadius = radius,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 34.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val firstLabel = Instant.ofEpochSecond(sessions.first().endUnix).atZone(zone).format(SESSION_DATE_FMT)
            val lastLabel = Instant.ofEpochSecond(sessions.last().endUnix).atZone(zone).format(SESSION_DATE_FMT)
            AxisTick(firstLabel, align = TextAlign.Start)
            if (sessions.size > 1) {
                AxisTick(lastLabel, align = TextAlign.End)
            }
        }
    }
}

// ── Battery Voltage vs Charge % Curve (OCV-SOC scatter + bin median) ─────────────────────────

@Composable
fun BatteryVoltageChart(
    summary: BatteryVoltageSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val pts = summary.scatterPoints
    if (pts.isEmpty()) return

    val minMv = min(3400, (summary.minVoltageMv ?: 3500) - 60)
    val maxMv = max(4350, (summary.maxVoltageMv ?: 4200) + 60)
    val domLo = (minMv / 50) * 50.0
    val domHi = ((maxMv + 49) / 50) * 50.0
    val domSpan = max(domHi - domLo, 200.0)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(42.dp)
                    .height(114.dp)
                    .padding(top = 6.dp, bottom = 6.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("${domHi.roundToInt()}")
                AxisTick("${((domHi + domLo) / 2.0).roundToInt()}")
                AxisTick("${domLo.roundToInt()}")
            }

            Canvas(Modifier.weight(1f).height(114.dp)) {
                drawRingPlotBox(colors)
                val padX = 10.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                fun xOf(pct: Double): Float = left + plotW * (pct.coerceIn(0.0, 100.0) / 100.0).toFloat()
                fun yOf(mv: Double): Float {
                    val f = ((mv - domLo) / domSpan).coerceIn(0.0, 1.0)
                    return bottom - (plotH * f).toFloat()
                }

                // 3400 mV radio brownout cutoff guide + 4000 mV nominal guide
                for (refMv in listOf(4000.0, 3400.0)) {
                    if (refMv in domLo..domHi) {
                        val y = yOf(refMv)
                        drawLine(
                            color = if (refMv <= 3450.0) colors.bad.copy(alpha = 0.50f) else colors.rule.copy(alpha = 0.65f),
                            start = Offset(left, y),
                            end = Offset(right, y),
                            strokeWidth = 0.8.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)),
                        )
                    }
                }

                // Scatter readings (pct, mV)
                val rDot = 2.4.dp.toPx()
                pts.forEachIndexed { idx, (pct, mv) ->
                    val isLatest = idx == pts.lastIndex
                    val center = Offset(xOf(pct.toDouble()), yOf(mv.toDouble()))
                    drawCircle(
                        color = if (isLatest) colors.good else colors.chart.copy(alpha = 0.50f),
                        radius = if (isLatest) 3.6.dp.toPx() else rDot,
                        center = center,
                    )
                }

                // Binned median curve across 10% SOC buckets
                if (summary.bins.size >= 2) {
                    val path = Path()
                    summary.bins.forEachIndexed { i, bin ->
                        val p = Offset(xOf(bin.pctCenter), yOf(bin.medianMv))
                        if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
                    }
                    drawPath(
                        path = path,
                        color = colors.ink.copy(alpha = 0.85f),
                        style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 42.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            for (tick in listOf("0%", "25%", "50%", "75%", "100%")) {
                AxisTick(tick, align = TextAlign.Center)
            }
        }
    }
}

// ── Optical PPG Signal Quality Bar + Hourly Clean-Yield Timeline ──────────────────────────────

@Composable
fun PpgSignalQualityChart(
    summary: PpgSignalQualitySummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val total = max(summary.totalSamples, 1)
    val cleanFrac = (summary.cleanSampleCount.toFloat() / total).coerceIn(0f, 1f)
    val fwFlagFrac = (summary.firmwareFlaggedCount.toFloat() / total).coerceIn(0f, 1f - cleanFrac)
    val otherArtFrac = max(0f, 1f - cleanFrac - fwFlagFrac)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Composition strip: clean vs firmware-flagged vs out-of-range/jump artifacts
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RingLegendDot(colors.good, "clean")
            RingLegendDot(colors.bad, "fw flagged")
            RingLegendDot(colors.alert, "range / jump")
        }

        Canvas(Modifier.fillMaxWidth().height(10.dp)) {
            val r = CornerRadius(4.dp.toPx(), 4.dp.toPx())
            drawRoundRect(color = colors.rule.copy(alpha = 0.45f), size = size, cornerRadius = r)
            var x = 0f
            val wClean = size.width * cleanFrac
            if (wClean > 0.5f) {
                drawRoundRect(
                    color = colors.good,
                    topLeft = Offset(x, 0f),
                    size = Size(wClean, size.height),
                    cornerRadius = r,
                )
                x += wClean
            }
            val wFw = size.width * fwFlagFrac
            if (wFw > 0.5f) {
                drawRect(
                    color = colors.bad,
                    topLeft = Offset(x, 0f),
                    size = Size(wFw, size.height),
                )
                x += wFw
            }
            val wArt = max(0f, size.width - x)
            if (otherArtFrac > 0.001f && wArt > 0.5f) {
                drawRoundRect(
                    color = colors.alert,
                    topLeft = Offset(x, 0f),
                    size = Size(wArt, size.height),
                    cornerRadius = r,
                )
            }
        }

        // Hourly clean-yield bars when timestamped buckets exist
        val hours = summary.hourlyBuckets
        if (hours.isNotEmpty()) {
            Canvas(Modifier.fillMaxWidth().height(84.dp)) {
                drawRingPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 8.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                // 85% clean-fit reference line
                val refY = bottom - plotH * 0.85f
                drawLine(
                    color = colors.good.copy(alpha = 0.45f),
                    start = Offset(left, refY),
                    end = Offset(right, refY),
                    strokeWidth = 0.8.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)),
                )

                val n = hours.size
                val slotW = plotW / max(n, 1).toFloat()
                val barW = min(16.dp.toPx(), max(4.dp.toPx(), slotW * 0.58f))
                val corner = CornerRadius(2.dp.toPx(), 2.dp.toPx())

                hours.forEachIndexed { idx, bucket ->
                    val cx = left + slotW * (idx + 0.5f)
                    val x0 = cx - barW / 2f
                    val frac = (bucket.cleanPct / 100.0).toFloat().coerceIn(0f, 1f)
                    val h = max(2.dp.toPx(), plotH * frac)
                    val barTone = when {
                        bucket.cleanPct >= 85.0 -> colors.good
                        bucket.cleanPct >= 65.0 -> colors.chart
                        else -> colors.bad
                    }
                    drawRoundRect(
                        color = barTone.copy(alpha = 0.85f),
                        topLeft = Offset(x0, bottom - h),
                        size = Size(barW, h),
                        cornerRadius = corner,
                    )
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                AxisTick(hours.first().label, align = TextAlign.Start)
                if (hours.size > 1) {
                    AxisTick(hours.last().label, align = TextAlign.End)
                }
            }
        }
    }
}

// ── Feature Sessions Horizontal Stacked Bars ──────────────────────────────────────────────────

@Composable
fun FeatureSessionsChart(
    summary: FeatureSessionsSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val rows = summary.byFeature.take(6)
    if (rows.isEmpty()) return
    val maxCount = max(rows.maxOf { it.totalCount }, 1).toFloat()

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RingLegendDot(colors.chart, "start")
            RingLegendDot(colors.good, "normal end")
            RingLegendDot(colors.bad, "interrupted")
            if (summary.errorCount > 0) RingLegendDot(colors.alert, "error")
        }

        for (row in rows) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = row.label,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        color = colors.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${row.totalCount} (${row.normalEndCount} ok / ${row.interruptedCount} int)",
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = colors.muted,
                        maxLines = 1,
                    )
                }
                Canvas(Modifier.fillMaxWidth().height(7.dp)) {
                    val r = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                    drawRoundRect(color = colors.rule.copy(alpha = 0.45f), size = size, cornerRadius = r)
                    val totalW = max(4.dp.toPx(), size.width * (row.totalCount / maxCount))
                    val denom = max(row.totalCount, 1).toFloat()
                    var x = 0f
                    val segments = listOf(
                        row.startCount / denom to colors.chart.copy(alpha = 0.70f),
                        row.normalEndCount / denom to colors.good,
                        row.interruptedCount / denom to colors.bad,
                        row.errorCount / denom to colors.alert,
                    )
                    for ((frac, col) in segments) {
                        val w = totalW * frac
                        if (w > 0.5f) {
                            drawRect(color = col, topLeft = Offset(x, 0f), size = Size(w, size.height))
                            x += w
                        }
                    }
                }
            }
        }
    }
}

// ── Wear Time & Ring State Segmented Timeline ─────────────────────────────────────────────────

@Composable
fun WearTimelineChart(
    summary: WearStateTimelineSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val segments = summary.segments
    val zone = ZoneId.systemDefault()

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            RingLegendDot(colors.good, "worn")
            RingLegendDot(colors.rule, "off finger")
            RingLegendDot(colors.bad, "charger")
        }

        if (segments.isNotEmpty()) {
            val startU = segments.first().startUnix
            val endU = max(startU + 1L, segments.last().endUnix)
            val span = (endU - startU).toFloat()

            Canvas(Modifier.fillMaxWidth().height(22.dp)) {
                val r = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                drawRoundRect(color = colors.rule.copy(alpha = 0.40f), size = size, cornerRadius = r)
                for (seg in segments) {
                    val x0 = ((seg.startUnix - startU).toFloat() / span).coerceIn(0f, 1f) * size.width
                    val x1 = ((seg.endUnix - startU).toFloat() / span).coerceIn(0f, 1f) * size.width
                    val w = max(2.dp.toPx(), x1 - x0)
                    val col = when (seg.phase) {
                        WearPhase.WORN -> colors.good
                        WearPhase.OFF_FINGER -> colors.muted.copy(alpha = 0.35f)
                        WearPhase.CHARGER -> colors.bad
                        WearPhase.OTHER -> colors.chart.copy(alpha = 0.60f)
                    }
                    drawRect(color = col, topLeft = Offset(x0, 0f), size = Size(w, size.height))
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val sLabel = Instant.ofEpochSecond(startU).atZone(zone).format(CLOCK_HM_FMT)
                val eLabel = Instant.ofEpochSecond(endU).atZone(zone).format(CLOCK_HM_FMT)
                AxisTick(sLabel, align = TextAlign.Start)
                AxisTick("${summary.targetDate ?: ""} (${formatCompactDurationMin(summary.observedSpanMin)})", align = TextAlign.Center)
                AxisTick(eLabel, align = TextAlign.End)
            }
        }
    }
}

// ── Hourly Data Coverage Heatmap (Days x 24 Hours) ────────────────────────────────────────────

@Composable
fun HourlyCoverageHeatmapChart(
    summary: HourlyCoverageSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val days = summary.days
    if (days.isEmpty()) return

    val logMax = ln(max(summary.maxHourlyEvents, 1).toDouble() + 1.0).coerceAtLeast(1.0)
    val rowHeightDp = 15.dp
    val canvasHeight = (days.size * 15 + 8).coerceIn(32, 230).dp

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier.width(38.dp).padding(end = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                for (day in days) {
                    Box(
                        modifier = Modifier.height(rowHeightDp),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        AxisTick(day.shortDate, align = TextAlign.End)
                    }
                }
            }

            Canvas(Modifier.weight(1f).height(canvasHeight)) {
                drawRingPlotBox(colors)
                val padX = 5.dp.toPx()
                val padY = 4.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                val nRows = days.size
                val cellW = plotW / 24f
                val cellH = plotH / max(nRows, 1).toFloat()
                val gap = 1.2.dp.toPx()
                val corner = CornerRadius(1.8.dp.toPx(), 1.8.dp.toPx())

                days.forEachIndexed { rIdx, row ->
                    val y = top + rIdx * cellH + gap * 0.5f
                    val h = max(2f, cellH - gap)
                    for (hIdx in 0..23) {
                        val count = row.hourlyCounts.getOrElse(hIdx) { 0 }
                        val x = left + hIdx * cellW + gap * 0.5f
                        val w = max(2f, cellW - gap)
                        val fill = if (count <= 0) {
                            colors.rule.copy(alpha = 0.28f)
                        } else {
                            val intensity = (ln(count.toDouble() + 1.0) / logMax).toFloat().coerceIn(0.18f, 1f)
                            colors.ink.copy(alpha = 0.16f + intensity * 0.74f)
                        }
                        drawRoundRect(
                            color = fill,
                            topLeft = Offset(x, y),
                            size = Size(w, h),
                            cornerRadius = corner,
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 38.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            for (tick in listOf("00", "06", "12", "18", "23")) {
                AxisTick(tick, align = TextAlign.Center)
            }
        }
    }
}

// ── Storage Decoded Proportion Bar ────────────────────────────────────────────────────────────

@Composable
fun StorageDecodedBar(
    decodedPct: Double,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val frac = (decodedPct / 100.0).toFloat().coerceIn(0f, 1f)
    Canvas(modifier.fillMaxWidth().height(7.dp)) {
        val r = CornerRadius(3.dp.toPx(), 3.dp.toPx())
        drawRoundRect(color = colors.rule.copy(alpha = 0.45f), size = size, cornerRadius = r)
        if (frac > 0f) {
            drawRoundRect(
                color = colors.ink.copy(alpha = 0.85f),
                size = Size(max(4.dp.toPx(), size.width * frac), size.height),
                cornerRadius = r,
            )
        }
    }
}

// ── BLE Sync Inter-Session Gap Bars ───────────────────────────────────────────────────────────

@Composable
fun BleSyncCadenceChart(
    summary: BleSyncCadenceSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val intervals = summary.recentIntervalsMin
    if (intervals.isEmpty()) return

    val maxGap = max(intervals.max(), 10.0)
    val medGap = summary.medianIntervalMin

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(38.dp)
                    .height(86.dp)
                    .padding(top = 6.dp, bottom = 6.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick(formatCompactDurationMin(maxGap))
                AxisTick("0m")
            }

            Canvas(Modifier.weight(1f).height(86.dp)) {
                drawRingPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 8.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                if (medGap != null && medGap.isFinite()) {
                    val yMed = bottom - plotH * (medGap / (maxGap * 1.1)).toFloat().coerceIn(0f, 1f)
                    drawLine(
                        color = colors.ink2.copy(alpha = 0.50f),
                        start = Offset(left, yMed),
                        end = Offset(right, yMed),
                        strokeWidth = 0.9.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                    )
                }

                val n = intervals.size
                val slotW = plotW / max(n, 1).toFloat()
                val barW = min(16.dp.toPx(), max(5.dp.toPx(), slotW * 0.56f))
                val r = CornerRadius(2.5.dp.toPx(), 2.5.dp.toPx())

                intervals.forEachIndexed { idx, gapMin ->
                    val cx = left + slotW * (idx + 0.5f)
                    val x0 = cx - barW / 2f
                    val h = max(3.dp.toPx(), plotH * (gapMin / (maxGap * 1.1)).toFloat().coerceIn(0f, 1f))
                    val barCol = if (idx == intervals.lastIndex) colors.ink else colors.chart.copy(alpha = 0.72f)
                    drawRoundRect(
                        color = barCol,
                        topLeft = Offset(x0, bottom - h),
                        size = Size(barW, h),
                        cornerRadius = r,
                    )
                }
            }
        }
    }
}

// ── RTC Clock Drift Stem Plot (s/day around 0) ────────────────────────────────────────────────

@Composable
fun RtcDriftChart(
    summary: RtcClockHealthSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val intervals = summary.driftIntervals
    if (intervals.isEmpty()) return

    val maxAbs = max(intervals.maxOf { abs(it.driftSecPerDay) }, 5.0) * 1.15

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(42.dp)
                    .height(86.dp)
                    .padding(top = 6.dp, bottom = 6.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                AxisTick("+${fmt(maxAbs, 0)}s")
                AxisTick("0s")
                AxisTick("-${fmt(maxAbs, 0)}s")
            }

            Canvas(Modifier.weight(1f).height(86.dp)) {
                drawRingPlotBox(colors)
                val padX = 10.dp.toPx()
                val padY = 8.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val midY = (top + bottom) / 2f
                val halfH = (bottom - top) / 2f

                // Zero drift baseline
                drawLine(
                    color = colors.muted.copy(alpha = 0.60f),
                    start = Offset(left, midY),
                    end = Offset(right, midY),
                    strokeWidth = 0.8.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)),
                )

                val n = intervals.size
                val slotW = plotW / max(n, 1).toFloat()
                intervals.forEachIndexed { idx, item ->
                    val cx = left + slotW * (idx + 0.5f)
                    val norm = (item.driftSecPerDay / maxAbs).toFloat().coerceIn(-1f, 1f)
                    val py = midY - norm * halfH
                    val tone = if (abs(item.driftPpm) <= 500.0) colors.good else colors.bad
                    drawLine(
                        color = tone.copy(alpha = 0.70f),
                        start = Offset(cx, midY),
                        end = Offset(cx, py),
                        strokeWidth = 1.6.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawCircle(color = tone, radius = 3.dp.toPx(), center = Offset(cx, py))
                }
            }
        }
    }
}

// ── Self-Test Subtype Horizontal Bars ─────────────────────────────────────────────────────────

@Composable
fun SelfTestSubtypeBars(
    subtypes: List<SelfTestSubtypeRow>,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val rows = subtypes.take(6)
    if (rows.isEmpty()) return
    val maxCount = max(rows.maxOf { it.count }, 1).toFloat()

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (row in rows) {
            val frac = (row.count / maxCount).coerceIn(0.03f, 1f)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "sub ${row.hexLabel}",
                    modifier = Modifier.width(64.dp),
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink2,
                    maxLines = 1,
                )
                Canvas(Modifier.weight(1f).height(6.dp)) {
                    val r = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                    drawRoundRect(color = colors.rule.copy(alpha = 0.45f), size = size, cornerRadius = r)
                    drawRoundRect(
                        color = colors.chart.copy(alpha = 0.80f),
                        size = Size(max(4.dp.toPx(), size.width * frac), size.height),
                        cornerRadius = r,
                    )
                }
                Text(
                    text = "${row.count}",
                    modifier = Modifier.width(34.dp),
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = colors.muted,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                )
            }
        }
    }
}
