package md.thomas.openoura.aggregations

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
import md.thomas.openoura.ui.EmptyNote
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsColors
import md.thomas.openoura.ui.fmt
import md.thomas.openoura.ui.fmtHours
import md.thomas.openoura.ui.monotonePath
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Quiet Ink dependency-free Jetpack Compose `Canvas` visualisations for the Aggregations tab.
 *
 * Every chart preserves paper-and-ink restraint (`Obs.colors`, `Obs.mono`, `Obs.prose`), handles
 * Day-1 sparse datasets gracefully without fabricating zeros, and displays US Imperial units.
 */

// ── Shared Quiet Ink Plot Helpers ────────────────────────────────────────────────────────────

private fun DrawScope.drawPlotBox(colors: ObsColors) {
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
private fun SmallAxisTick(text: String, modifier: Modifier = Modifier, align: TextAlign = TextAlign.End) {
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
private fun LegendDot(color: Color, label: String) {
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

private fun formatCompactCount(n: Long): String = when {
    n >= 1_000_000L -> "%.1fM".format(n / 1_000_000.0)
    n >= 10_000L -> "%.1fk".format(n / 1_000.0)
    else -> "%,d".format(n)
}

// ── 1. Sensor Stream Breakdown Bars (Live Telemetry) ─────────────────────────────────────────

@Composable
fun SensorStreamBars(
    breakdown: SensorStreamBreakdown,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    if (breakdown.streams.isEmpty()) {
        EmptyNote("No sensor events synced yet.", modifier)
        return
    }

    val maxRows = 8
    val displayRows = if (breakdown.streams.size <= maxRows) {
        breakdown.streams
    } else {
        val head = breakdown.streams.take(maxRows - 1)
        val tail = breakdown.streams.drop(maxRows - 1)
        val otherCount = tail.sumOf { it.count }
        val otherShare = tail.sumOf { it.sharePct }
        head + SensorStreamRow(
            kind = "_other",
            label = "Other (${tail.size} streams)",
            count = otherCount,
            sharePct = otherShare,
        )
    }
    val maxCount = max(displayRows.maxOf { it.count }, 1L).toDouble()

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        displayRows.forEachIndexed { idx, row ->
            val frac = (row.count.toDouble() / maxCount).toFloat().coerceIn(0.02f, 1f)
            val barColor = if (idx == 0) colors.ink else colors.chart.copy(alpha = 0.78f)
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
                        fontWeight = if (idx == 0) FontWeight.Medium else FontWeight.Normal,
                        color = if (idx == 0) colors.ink else colors.ink2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${formatCompactCount(row.count)} · ${"%.0f".format(row.sharePct)}%",
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = colors.muted,
                        maxLines = 1,
                    )
                }
                Canvas(Modifier.fillMaxWidth().height(6.dp)) {
                    val corner = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                    drawRoundRect(
                        color = colors.rule.copy(alpha = 0.45f),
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

// ── 2. Hourly Heart-Rate Range Chart (Whiskers + IQR/P5-P95 Box + Median Dot) ────────────────

@Composable
fun HourlyHrRangeChart(
    bins: List<HourlyHrBin>,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val valid = bins.filter { b ->
        listOfNotNull(b.min, b.low, b.median, b.high, b.max).any { it.isFinite() && it > 0.0 }
    }
    if (valid.isEmpty()) {
        EmptyNote("No hourly heart rate bins yet.", modifier)
        return
    }

    val allVals = valid.flatMap { b ->
        listOfNotNull(b.min, b.low, b.median, b.high, b.max).filter { it.isFinite() && it > 0.0 }
    }
    val rawMin = allVals.min()
    val rawMax = allVals.max()
    val span = max(rawMax - rawMin, 10.0)
    val domainLo = max(30.0, rawMin - span * 0.12)
    val domainHi = rawMax + span * 0.12
    val domainMid = (domainLo + domainHi) / 2.0

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(36.dp)
                    .height(148.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                SmallAxisTick("${domainHi.roundToInt()}")
                SmallAxisTick("${domainMid.roundToInt()}")
                SmallAxisTick("${domainLo.roundToInt()}")
            }

            Canvas(Modifier.weight(1f).height(148.dp)) {
                drawPlotBox(colors)
                val padX = 10.dp.toPx()
                val padY = 12.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                drawHorizontalGuides(left, right, top, bottom, colors.rule)

                fun yOf(bpm: Double): Float {
                    val frac = ((bpm - domainLo) / max(domainHi - domainLo, 1e-6)).coerceIn(0.0, 1.0)
                    return bottom - (plotH * frac).toFloat()
                }

                val n = valid.size
                val slotW = plotW / max(n, 1).toFloat()
                val boxHalfW = min(5.dp.toPx(), max(2.dp.toPx(), slotW * 0.28f))

                // Subtle connecting hairline across medians so diurnal flow reads clearly.
                val medPoints = ArrayList<Offset>(n)
                valid.forEachIndexed { idx, bin ->
                    val cx = if (n == 1) left + plotW / 2f else left + slotW * (idx + 0.5f)
                    val med = bin.median?.takeIf { it.isFinite() && it > 0.0 }
                        ?: ((bin.min ?: bin.low ?: 0.0) + (bin.max ?: bin.high ?: 0.0)) / 2.0
                    if (med > 0.0) medPoints.add(Offset(cx, yOf(med)))
                }
                if (medPoints.size >= 2) {
                    val connect = Path().apply {
                        moveTo(medPoints[0].x, medPoints[0].y)
                        for (i in 1 until medPoints.size) lineTo(medPoints[i].x, medPoints[i].y)
                    }
                    drawPath(
                        path = connect,
                        color = colors.chart.copy(alpha = 0.28f),
                        style = Stroke(width = 1.dp.toPx(), join = StrokeJoin.Round),
                    )
                }

                valid.forEachIndexed { idx, bin ->
                    val cx = if (n == 1) left + plotW / 2f else left + slotW * (idx + 0.5f)
                    val isLatest = idx == valid.lastIndex

                    val loExtreme = listOfNotNull(bin.min, bin.low, bin.median).firstOrNull { it.isFinite() && it > 0.0 }
                    val hiExtreme = listOfNotNull(bin.max, bin.high, bin.median).firstOrNull { it.isFinite() && it > 0.0 }
                    val boxLo = bin.low?.takeIf { it.isFinite() && it > 0.0 } ?: loExtreme
                    val boxHi = bin.high?.takeIf { it.isFinite() && it > 0.0 } ?: hiExtreme
                    val med = bin.median?.takeIf { it.isFinite() && it > 0.0 }
                        ?: if (loExtreme != null && hiExtreme != null) (loExtreme + hiExtreme) / 2.0 else null

                    // 1. Vertical min–max whisker
                    if (loExtreme != null && hiExtreme != null) {
                        drawLine(
                            color = colors.chart.copy(alpha = if (isLatest) 0.85f else 0.55f),
                            start = Offset(cx, yOf(hiExtreme)),
                            end = Offset(cx, yOf(loExtreme)),
                            strokeWidth = 1.2.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }

                    // 2. Thicker IQR / P5–P95 range box
                    if (boxLo != null && boxHi != null) {
                        val yTop = yOf(boxHi)
                        val yBot = yOf(boxLo)
                        drawRoundRect(
                            color = if (isLatest) colors.ink.copy(alpha = 0.24f) else colors.chart.copy(alpha = 0.26f),
                            topLeft = Offset(cx - boxHalfW, min(yTop, yBot)),
                            size = Size(boxHalfW * 2f, max(2.dp.toPx(), abs(yBot - yTop))),
                            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                        )
                    }

                    // 3. Median dot
                    if (med != null) {
                        val center = Offset(cx, yOf(med))
                        val r = if (isLatest) 3.8.dp.toPx() else 2.6.dp.toPx()
                        drawCircle(color = colors.paper, radius = r + 1.dp.toPx(), center = center)
                        drawCircle(
                            color = if (isLatest) colors.good else colors.ink,
                            radius = r,
                            center = center,
                        )
                    }
                }
            }
        }

        // Hour axis labels aligned with the canvas area (skip left 36dp tick column)
        val labelIndices = when {
            valid.size <= 5 -> valid.indices.toList()
            else -> listOf(
                0,
                valid.size / 4,
                valid.size / 2,
                (valid.size * 3) / 4,
                valid.lastIndex,
            ).distinct()
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 36.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            for (idx in labelIndices) {
                val b = valid[idx]
                SmallAxisTick("%02d:00".format(b.hour), align = TextAlign.Center)
            }
        }
    }
}

/** Compact 24-hour circadian HR band chart across clock hours 00..23 when multi-day HR bins exist. */
@Composable
fun CircadianHrRangeChart(
    buckets: List<CircadianHrBucket>,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val populated = buckets.filter { it.medianBpm != null }
    if (populated.size < 2) return

    val allVals = populated.flatMap { listOfNotNull(it.minBpm, it.medianBpm, it.maxBpm) }
    val rawMin = allVals.min()
    val rawMax = allVals.max()
    val span = max(rawMax - rawMin, 10.0)
    val lo = max(30.0, rawMin - span * 0.12)
    val hi = rawMax + span * 0.12

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(36.dp)
                    .height(104.dp)
                    .padding(top = 6.dp, bottom = 6.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                SmallAxisTick("${hi.roundToInt()}")
                SmallAxisTick("${((hi + lo) / 2.0).roundToInt()}")
                SmallAxisTick("${lo.roundToInt()}")
            }
            Canvas(Modifier.weight(1f).height(104.dp)) {
                drawPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                drawHorizontalGuides(left, right, top, bottom, colors.rule)

                fun xForHour(h: Int): Float = left + plotW * (h / 23f)
                fun yForBpm(v: Double): Float {
                    val frac = ((v - lo) / max(hi - lo, 1e-6)).coerceIn(0.0, 1.0)
                    return bottom - (plotH * frac).toFloat()
                }

                // Min-max whiskers per observed hour
                for (b in populated) {
                    val x = xForHour(b.hour)
                    val bMin = b.minBpm ?: b.medianBpm!!
                    val bMax = b.maxBpm ?: b.medianBpm!!
                    drawLine(
                        color = colors.chart.copy(alpha = 0.28f),
                        start = Offset(x, yForBpm(bMax)),
                        end = Offset(x, yForBpm(bMin)),
                        strokeWidth = 2.5.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }

                // Contiguous median runs (preserve gaps for unobserved clock hours)
                val runs = splitHourRuns(buckets) { it.medianBpm != null }
                for (run in runs) {
                    val pts = run.map { Offset(xForHour(it.hour), yForBpm(it.medianBpm!!)) }
                    if (pts.size >= 2) {
                        val path = monotonePath(pts)
                        drawPath(
                            path = path,
                            color = colors.ink.copy(alpha = 0.85f),
                            style = Stroke(1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                    }
                    for (pt in pts) {
                        drawCircle(color = colors.ink, radius = 2.1.dp.toPx(), center = pt)
                    }
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 36.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            for (tick in listOf("00", "06", "12", "18", "24")) {
                SmallAxisTick(tick, align = TextAlign.Center)
            }
        }
    }
}

private fun <T> splitHourRuns(items: List<T>, present: (T) -> Boolean): List<List<T>> {
    val runs = ArrayList<List<T>>()
    var cur = ArrayList<T>()
    for (item in items) {
        if (present(item)) {
            cur.add(item)
        } else if (cur.isNotEmpty()) {
            runs.add(cur)
            cur = ArrayList()
        }
    }
    if (cur.isNotEmpty()) runs.add(cur)
    return runs
}

// ── 3. Circadian 24h MET Band + Median Curve ─────────────────────────────────────────────────

@Composable
fun CircadianMetChart(
    buckets: List<CircadianMetBucket>,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val populated = buckets.filter { it.medianMet != null && it.sampleDays > 0 }
    if (populated.isEmpty()) {
        EmptyNote("No 24h activity profiles recorded yet.", modifier)
        return
    }

    val peakRaw = populated.maxOf { max(it.p75Met ?: 0.0, it.medianMet ?: 0.0) }
    val domainHi = max(peakRaw * 1.15, 2.0)
    val domainMid = domainHi / 2.0

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(36.dp)
                    .height(136.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                SmallAxisTick("%.1f".format(domainHi))
                SmallAxisTick("%.1f".format(domainMid))
                SmallAxisTick("0.0")
            }

            Canvas(Modifier.weight(1f).height(136.dp)) {
                drawPlotBox(colors)
                val padX = 8.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                drawHorizontalGuides(left, right, top, bottom, colors.rule)

                fun xForHour(h: Int): Float = left + plotW * (h / 23f)
                fun yForMet(met: Double): Float {
                    val frac = (met / max(domainHi, 1e-6)).coerceIn(0.0, 1.0)
                    return bottom - (plotH * frac).toFloat()
                }

                // Subtle dashed light (1.5 MET) and active (3.0 MET) zone thresholds when in view.
                val dash = PathEffect.dashPathEffect(floatArrayOf(5f, 5f))
                for (threshold in listOf(1.5, 3.0)) {
                    if (threshold < domainHi * 0.96) {
                        val ty = yForMet(threshold)
                        drawLine(
                            color = (if (threshold >= 3.0) colors.good else colors.light).copy(alpha = 0.45f),
                            start = Offset(left, ty),
                            end = Offset(right, ty),
                            strokeWidth = 0.85.dp.toPx(),
                            pathEffect = dash,
                        )
                    }
                }

                val runs = splitHourRuns(buckets) { it.medianMet != null && it.sampleDays > 0 }
                for (run in runs) {
                    // P25–P75 interquartile band
                    if (run.size >= 2) {
                        val band = Path().apply {
                            val first = run.first()
                            moveTo(xForHour(first.hour), yForMet(first.p75Met ?: first.medianMet!!))
                            for (i in 1 until run.size) {
                                val b = run[i]
                                lineTo(xForHour(b.hour), yForMet(b.p75Met ?: b.medianMet!!))
                            }
                            for (i in run.size - 1 downTo 0) {
                                val b = run[i]
                                lineTo(xForHour(b.hour), yForMet(b.p25Met ?: b.medianMet!!))
                            }
                            close()
                        }
                        drawPath(band, color = colors.chart.copy(alpha = 0.16f))
                    }

                    // Median curve
                    val pts = run.map { Offset(xForHour(it.hour), yForMet(it.medianMet!!)) }
                    if (pts.size >= 2) {
                        val curve = monotonePath(pts)
                        drawPath(
                            path = curve,
                            color = colors.ink.copy(alpha = 0.10f),
                            style = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                        drawPath(
                            path = curve,
                            color = colors.ink.copy(alpha = 0.88f),
                            style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                    }
                    for (pt in pts) {
                        drawCircle(color = colors.ink, radius = 1.9.dp.toPx(), center = pt)
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 36.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            for (tick in listOf("00", "06", "12", "18", "24")) {
                SmallAxisTick(tick, align = TextAlign.Center)
            }
        }
    }
}

// ── 4. Daily Activity Intensity Zones Stacked Bars (Active / Light / Sedentary) ──────────────

@Composable
fun ActivityZonesStackedChart(
    days: List<DailyIntensityMix>,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    if (days.isEmpty()) {
        EmptyNote("No daily activity profiles yet.", modifier)
        return
    }

    val maxTotal = max(
        days.maxOf { it.activeMin + it.lightMin + it.sedentaryMin },
        60.0,
    )

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            LegendDot(colors.good, "active ≥3")
            LegendDot(colors.light, "light 1.5 to 3")
            LegendDot(colors.rule, "sedentary <1.5")
        }

        Canvas(Modifier.fillMaxWidth().height(116.dp)) {
            drawPlotBox(colors)
            val padX = 10.dp.toPx()
            val padY = 10.dp.toPx()
            val left = padX
            val right = max(left + 1f, size.width - padX)
            val top = padY
            val bottom = max(top + 1f, size.height - padY)
            val plotW = right - left
            val plotH = bottom - top

            val n = days.size
            val slotW = plotW / max(n, 1).toFloat()
            val barW = min(18.dp.toPx(), max(5.dp.toPx(), slotW * 0.62f))
            val radius = CornerRadius(2.dp.toPx(), 2.dp.toPx())

            days.forEachIndexed { idx, mix ->
                val cx = left + slotW * (idx + 0.5f)
                val x0 = cx - barW / 2f

                val activeH = (plotH * (mix.activeMin / maxTotal)).toFloat().coerceAtLeast(0f)
                val lightH = (plotH * (mix.lightMin / maxTotal)).toFloat().coerceAtLeast(0f)
                val sedH = (plotH * (mix.sedentaryMin / maxTotal)).toFloat().coerceAtLeast(0f)

                var cursorY = bottom
                if (activeH > 0.5f) {
                    drawRoundRect(
                        color = colors.good,
                        topLeft = Offset(x0, cursorY - activeH),
                        size = Size(barW, activeH),
                        cornerRadius = radius,
                    )
                    cursorY -= activeH
                }
                if (lightH > 0.5f) {
                    drawRect(
                        color = colors.light,
                        topLeft = Offset(x0, cursorY - lightH),
                        size = Size(barW, lightH),
                    )
                    cursorY -= lightH
                }
                if (sedH > 0.5f) {
                    drawRoundRect(
                        color = colors.rule.copy(alpha = 0.85f),
                        topLeft = Offset(x0, max(top, cursorY - sedH)),
                        size = Size(barW, max(0f, cursorY - max(top, cursorY - sedH))),
                        cornerRadius = radius,
                    )
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            SmallAxisTick(days.first().day.takeLast(5), align = TextAlign.Start)
            if (days.size > 1) {
                SmallAxisTick(days.last().day.takeLast(5), align = TextAlign.End)
            }
        }
    }
}

// ── 5. Day-of-Week Bars Chart (Mon–Sun) ──────────────────────────────────────────────────────

@Composable
fun DayOfWeekBarsChart(
    buckets: List<WeekdayBucket>,
    unit: String,
    decimals: Int,
    valueOf: (WeekdayBucket) -> Double?,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val values = buckets.map { valueOf(it)?.takeIf { v -> v.isFinite() && v >= 0.0 } }
    val validValues = values.filterNotNull()
    if (validValues.isEmpty()) {
        EmptyNote("No weekday data for $unit yet.", modifier)
        return
    }

    val maxVal = max(validValues.max(), 1e-6)
    val meanVal = validValues.sum() / validValues.size.toDouble()
    val maxIdx = values.indices.maxByOrNull { values[it] ?: -1.0 } ?: -1

    fun compactBarLabel(v: Double?): String {
        if (v == null || !v.isFinite()) return "—"
        return when {
            decimals == 0 && v >= 10_000.0 -> "%.1fk".format(v / 1000.0)
            decimals == 0 && v >= 1_000.0 -> "%.1fk".format(v / 1000.0)
            else -> fmt(v, decimals)
        }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Value labels row above bars
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            buckets.forEachIndexed { idx, _ ->
                val isPeak = idx == maxIdx
                Text(
                    text = compactBarLabel(values[idx]),
                    modifier = Modifier.weight(1f),
                    fontFamily = Obs.mono,
                    fontSize = 9.sp,
                    fontWeight = if (isPeak) FontWeight.Medium else FontWeight.Normal,
                    color = if (isPeak) colors.ink else colors.muted,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
        }

        // Bar chart Canvas with dashed observed-mean reference line
        Canvas(Modifier.fillMaxWidth().height(110.dp)) {
            drawPlotBox(colors)
            val padX = 8.dp.toPx()
            val padY = 10.dp.toPx()
            val left = padX
            val right = max(left + 1f, size.width - padX)
            val top = padY
            val bottom = max(top + 1f, size.height - padY)
            val plotW = right - left
            val plotH = bottom - top

            val n = max(buckets.size, 1)
            val slotW = plotW / n.toFloat()
            val barW = min(22.dp.toPx(), max(8.dp.toPx(), slotW * 0.56f))
            val radius = CornerRadius(3.dp.toPx(), 3.dp.toPx())

            // Observed mean reference hairline
            val meanY = bottom - (plotH * (meanVal / (maxVal * 1.12)).coerceIn(0.0, 1.0)).toFloat()
            drawLine(
                color = colors.ink2.copy(alpha = 0.45f),
                start = Offset(left, meanY),
                end = Offset(right, meanY),
                strokeWidth = 0.9.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f)),
            )

            buckets.forEachIndexed { idx, bucket ->
                val v = values[idx]
                val cx = left + slotW * (idx + 0.5f)
                val x0 = cx - barW / 2f
                if (v == null) {
                    // Honest empty slot tick at baseline
                    drawLine(
                        color = colors.rule,
                        start = Offset(x0, bottom - 1.dp.toPx()),
                        end = Offset(x0 + barW, bottom - 1.dp.toPx()),
                        strokeWidth = 1.5.dp.toPx(),
                    )
                } else {
                    val frac = (v / (maxVal * 1.12)).coerceIn(0.0, 1.0)
                    val h = max(3.dp.toPx(), (plotH * frac).toFloat())
                    val isWeekend = bucket.dayOfWeek.value >= 6
                    val barColor = when {
                        idx == maxIdx -> colors.ink
                        isWeekend -> colors.deep.copy(alpha = 0.72f)
                        else -> colors.chart.copy(alpha = 0.65f)
                    }
                    drawRoundRect(
                        color = barColor,
                        topLeft = Offset(x0, bottom - h),
                        size = Size(barW, h),
                        cornerRadius = radius,
                    )
                }
            }
        }

        // Day initials row below bars
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            buckets.forEachIndexed { idx, bucket ->
                val isWeekend = bucket.dayOfWeek.value >= 6
                Text(
                    text = bucket.initial,
                    modifier = Modifier.weight(1f),
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    fontWeight = if (idx == maxIdx) FontWeight.Medium else FontWeight.Normal,
                    color = if (isWeekend) colors.deep else colors.ink2,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                )
            }
        }
    }
}

// ── 6. Sleep Timing Horizontal Window Bars (20:00 → 12:00) ───────────────────────────────────

@Composable
fun SleepTimingBarsChart(
    showcase: SleepTimingShowcase,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val windows = showcase.windows
    if (windows.isEmpty()) {
        EmptyNote("Need 1+ recorded sleep window (n=0).", modifier)
        return
    }

    // Fixed nocturnal window 20:00 (20.0) → 12:00 (36.0) so tick labels match vertical gridlines 1:1.
    val axisStart = 20.0
    val axisEnd = 36.0
    val axisSpan = axisEnd - axisStart

    val medBedShifted = showcase.medianBedHour?.let(::shiftBedtimeHour)
    val medWakeShifted = showcase.medianWakeHour?.let { h ->
        val w = wrapClockHour(h)
        if (w < 18.0) w + 24.0 else w
    }

    val rows = windows.asReversed() // newest night at top
    val rowHeight = 20.dp
    val canvasHeight = (rowHeight * rows.size) + 12.dp

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            // Left MM-DD labels
            Column(
                modifier = Modifier.width(38.dp).padding(top = 6.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                for (w in rows) {
                    Box(Modifier.height(rowHeight), contentAlignment = Alignment.CenterStart) {
                        SmallAxisTick(w.day.takeLast(5), align = TextAlign.Start)
                    }
                }
            }

            // Center horizontal sleep bars + median guides
            Canvas(Modifier.weight(1f).height(canvasHeight)) {
                drawPlotBox(colors)
                val padX = 6.dp.toPx()
                val padY = 6.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left

                fun xForHour(h: Double): Float {
                    val frac = ((h - axisStart) / axisSpan).coerceIn(0.0, 1.0)
                    return left + (plotW * frac).toFloat()
                }

                // Vertical grid guides at 20:00, 00:00, 04:00, 08:00, 12:00
                for (gridHour in listOf(20.0, 24.0, 28.0, 32.0, 36.0)) {
                    if (gridHour in axisStart..axisEnd) {
                        val gx = xForHour(gridHour)
                        drawLine(
                            color = colors.rule.copy(alpha = 0.55f),
                            start = Offset(gx, top),
                            end = Offset(gx, bottom),
                            strokeWidth = 0.7.dp.toPx(),
                        )
                    }
                }

                // Dashed median bedtime & wake guides
                val dash = PathEffect.dashPathEffect(floatArrayOf(5f, 4f))
                if (medBedShifted != null && medBedShifted in axisStart..axisEnd) {
                    val bx = xForHour(medBedShifted)
                    drawLine(
                        color = colors.deep.copy(alpha = 0.7f),
                        start = Offset(bx, top),
                        end = Offset(bx, bottom),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = dash,
                    )
                }
                if (medWakeShifted != null && medWakeShifted in axisStart..axisEnd) {
                    val wx = xForHour(medWakeShifted)
                    drawLine(
                        color = colors.good.copy(alpha = 0.75f),
                        start = Offset(wx, top),
                        end = Offset(wx, bottom),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = dash,
                    )
                }

                // Sleep window bars
                val rowPx = rowHeight.toPx()
                val barH = 9.dp.toPx()
                val radius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                rows.forEachIndexed { idx, w ->
                    val cy = top + rowPx * (idx + 0.5f)
                    val x0 = xForHour(w.bedHourShifted)
                    val x1 = xForHour(w.wakeHourShifted)
                    val barColor = if (idx == 0) colors.deep else colors.deep.copy(alpha = 0.62f)
                    drawRoundRect(
                        color = barColor,
                        topLeft = Offset(min(x0, x1), cy - barH / 2f),
                        size = Size(max(4.dp.toPx(), abs(x1 - x0)), barH),
                        cornerRadius = radius,
                    )
                }
            }

            // Right duration labels
            Column(
                modifier = Modifier.width(44.dp).padding(start = 6.dp, top = 6.dp, bottom = 6.dp),
            ) {
                for (w in rows) {
                    Box(Modifier.height(rowHeight).fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                        SmallAxisTick(fmtHours(w.inBedH), align = TextAlign.End)
                    }
                }
            }
        }

        // Bottom clock axis labels aligned with center canvas
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 38.dp, end = 44.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            for (tick in listOf("20:00", "00:00", "04:00", "08:00", "12:00")) {
                SmallAxisTick(tick, align = TextAlign.Center)
            }
        }
    }
}

// ── 7. Autonomic Quadrant Scatter Chart (RHR vs HRV with Median Crosshairs) ──────────────────

@Composable
fun AutonomicQuadrantChart(
    points: List<AutonomicPoint>,
    medianRhr: Double?,
    medianHrv: Double?,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    if (points.isEmpty()) {
        EmptyNote("Need 1+ night with paired RHR & HRV (n=0).", modifier)
        return
    }

    val rhrs = points.map { it.rhrBpm }
    val hrvs = points.map { it.hrvMs }
    val minRhrRaw = rhrs.min()
    val maxRhrRaw = rhrs.max()
    val minHrvRaw = hrvs.min()
    val maxHrvRaw = hrvs.max()

    val rhrPad = max((maxRhrRaw - minRhrRaw) * 0.16, 3.0)
    val hrvPad = max((maxHrvRaw - minHrvRaw) * 0.16, 5.0)
    val rhrLo = max(30.0, minRhrRaw - rhrPad)
    val rhrHi = maxRhrRaw + rhrPad
    val hrvLo = max(0.0, minHrvRaw - hrvPad)
    val hrvHi = maxHrvRaw + hrvPad

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 38.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "↖ lower rhr · higher hrv",
                fontFamily = Obs.mono,
                fontSize = 9.sp,
                color = colors.good,
            )
            Text(
                text = "latest ●",
                fontFamily = Obs.mono,
                fontSize = 9.sp,
                color = colors.ink,
            )
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(38.dp)
                    .height(152.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                SmallAxisTick("${hrvHi.roundToInt()}")
                SmallAxisTick("${((hrvHi + hrvLo) / 2.0).roundToInt()}")
                SmallAxisTick("${hrvLo.roundToInt()}")
            }

            Canvas(Modifier.weight(1f).height(152.dp)) {
                drawPlotBox(colors)
                val pad = 12.dp.toPx()
                val left = pad
                val right = max(left + 1f, size.width - pad)
                val top = pad
                val bottom = max(top + 1f, size.height - pad)
                val plotW = right - left
                val plotH = bottom - top

                fun xForRhr(bpm: Double): Float {
                    val frac = ((bpm - rhrLo) / max(rhrHi - rhrLo, 1e-6)).coerceIn(0.0, 1.0)
                    return left + (plotW * frac).toFloat()
                }
                fun yForHrv(ms: Double): Float {
                    val frac = ((ms - hrvLo) / max(hrvHi - hrvLo, 1e-6)).coerceIn(0.0, 1.0)
                    return bottom - (plotH * frac).toFloat()
                }

                // Subtle quadrant tinting when median crosshairs exist
                val mx = medianRhr?.let(::xForRhr)
                val my = medianHrv?.let(::yForHrv)
                if (mx != null && my != null) {
                    // Top-left recovery quadrant
                    drawRect(
                        color = colors.good.copy(alpha = 0.05f),
                        topLeft = Offset(left, top),
                        size = Size(max(0f, mx - left), max(0f, my - top)),
                    )
                    // Bottom-right strain quadrant
                    drawRect(
                        color = colors.bad.copy(alpha = 0.05f),
                        topLeft = Offset(mx, my),
                        size = Size(max(0f, right - mx), max(0f, bottom - my)),
                    )
                }

                val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 5f))
                if (mx != null) {
                    drawLine(
                        color = colors.ink2.copy(alpha = 0.45f),
                        start = Offset(mx, top),
                        end = Offset(mx, bottom),
                        strokeWidth = 0.9.dp.toPx(),
                        pathEffect = dash,
                    )
                }
                if (my != null) {
                    drawLine(
                        color = colors.ink2.copy(alpha = 0.45f),
                        start = Offset(left, my),
                        end = Offset(right, my),
                        strokeWidth = 0.9.dp.toPx(),
                        pathEffect = dash,
                    )
                }

                // Plot all historical points, then latest night on top
                points.forEachIndexed { idx, pt ->
                    val center = Offset(xForRhr(pt.rhrBpm), yForHrv(pt.hrvMs))
                    val isLatest = idx == points.lastIndex
                    if (!isLatest) {
                        drawCircle(
                            color = colors.chart.copy(alpha = 0.58f),
                            radius = 3.2.dp.toPx(),
                            center = center,
                        )
                    } else {
                        drawCircle(
                            color = colors.ink.copy(alpha = 0.16f),
                            radius = 8.dp.toPx(),
                            center = center,
                        )
                        drawCircle(
                            color = colors.paper,
                            radius = 5.4.dp.toPx(),
                            center = center,
                        )
                        drawCircle(
                            color = colors.ink,
                            radius = 4.2.dp.toPx(),
                            center = center,
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 38.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            SmallAxisTick("${rhrLo.roundToInt()} bpm", align = TextAlign.Start)
            SmallAxisTick("RHR →", align = TextAlign.Center)
            SmallAxisTick("${rhrHi.roundToInt()} bpm", align = TextAlign.End)
        }
    }
}

// ── 8. Thermal Drift Zero-Centered ±°F Deviation Bars ────────────────────────────────────────

@Composable
fun ThermalDriftBarsChart(
    points: List<ThermalDriftPoint>,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    if (points.isEmpty()) {
        EmptyNote("Need 1+ night with skin temperature (n=0).", modifier)
        return
    }

    val recent = points.takeLast(21)
    val maxAbs = max(recent.maxOf { abs(it.deltaF) } * 1.18, 0.6)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(44.dp)
                    .height(126.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                SmallAxisTick("+%.1f°F".format(maxAbs))
                SmallAxisTick("0.0°F")
                SmallAxisTick("-%.1f°F".format(maxAbs))
            }

            Canvas(Modifier.weight(1f).height(126.dp)) {
                drawPlotBox(colors)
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

                // Outer top/bottom guides + crisp zero baseline
                drawHorizontalGuides(left, right, top, bottom, colors.rule, listOf(0f, 1f))
                drawLine(
                    color = colors.ink2.copy(alpha = 0.55f),
                    start = Offset(left, midY),
                    end = Offset(right, midY),
                    strokeWidth = 0.9.dp.toPx(),
                )

                val n = recent.size
                val slotW = plotW / max(n, 1).toFloat()
                val barW = min(14.dp.toPx(), max(4.dp.toPx(), slotW * 0.62f))
                val radius = CornerRadius(2.dp.toPx(), 2.dp.toPx())

                recent.forEachIndexed { idx, pt ->
                    val cx = left + slotW * (idx + 0.5f)
                    val x0 = cx - barW / 2f
                    val magH = (halfH * (abs(pt.deltaF) / maxAbs).coerceIn(0.0, 1.0)).toFloat()
                    val barColor = when {
                        pt.deltaF >= 0.5 -> colors.bad
                        pt.deltaF <= -0.5 -> colors.deep.copy(alpha = 0.72f)
                        else -> colors.chart.copy(alpha = 0.75f)
                    }
                    if (magH < 1.5.dp.toPx()) {
                        drawCircle(color = barColor, radius = 1.6.dp.toPx(), center = Offset(cx, midY))
                    } else if (pt.deltaF >= 0.0) {
                        drawRoundRect(
                            color = barColor,
                            topLeft = Offset(x0, midY - magH),
                            size = Size(barW, magH),
                            cornerRadius = radius,
                        )
                    } else {
                        drawRoundRect(
                            color = barColor,
                            topLeft = Offset(x0, midY),
                            size = Size(barW, magH),
                            cornerRadius = radius,
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 44.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            SmallAxisTick(recent.first().day.takeLast(5), align = TextAlign.Start)
            if (recent.size > 1) {
                SmallAxisTick(recent.last().day.takeLast(5), align = TextAlign.End)
            }
        }
    }
}
