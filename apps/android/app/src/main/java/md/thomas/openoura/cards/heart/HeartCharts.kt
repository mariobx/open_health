package md.thomas.openoura.cards.heart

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
import md.thomas.openoura.ui.fmt
import md.thomas.openoura.ui.monotonePath
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Quiet Ink Compose Canvas charts for the Heart domain.
// Dependency-free, null/constant/single-point safe, strictly using Obs.colors and Obs.mono.

private fun DrawScope.drawHeartPlotFrame(colors: ObsColors) {
    val r = CornerRadius(6.dp.toPx(), 6.dp.toPx())
    drawRoundRect(color = colors.paper, topLeft = Offset.Zero, size = size, cornerRadius = r)
    drawRoundRect(
        color = colors.rule.copy(alpha = 0.70f),
        topLeft = Offset.Zero,
        size = size,
        cornerRadius = r,
        style = Stroke(width = 0.75.dp.toPx()),
    )
}

private fun DrawScope.drawHeartGrid(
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
            strokeWidth = 0.65.dp.toPx(),
        )
    }
}

@Composable
private fun HeartTick(text: String, modifier: Modifier = Modifier, align: TextAlign = TextAlign.End) {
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
private fun HeartLegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(7.dp).background(color, CircleShape))
        Text(label, fontFamily = Obs.mono, fontSize = 9.sp, color = Obs.colors.ink2, maxLines = 1)
    }
}

// ── 1. Live Pulse Strip Chart ────────────────────────────────────────────────────────────────

@Composable
fun LivePulseStripChart(summary: LiveHeartRateSummary, modifier: Modifier = Modifier) {
    val colors = Obs.colors
    val trace = summary.recentTrace
    if (trace.isEmpty()) return

    val loRaw = trace.min()
    val hiRaw = trace.max()
    val avgBpm = trace.average()
    val span = max(hiRaw - loRaw, 12.0)
    val domLo = max(30.0, loRaw - span * 0.16)
    val domHi = hiRaw + span * 0.16
    val domMid = (domLo + domHi) / 2.0

    val accent = when (summary.rangeBand) {
        "elevated pulse" -> colors.bad
        "low resting" -> colors.good
        else -> colors.ink
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(32.dp)
                    .height(92.dp)
                    .padding(top = 6.dp, bottom = 6.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                HeartTick("${domHi.roundToInt()}")
                HeartTick("${domMid.roundToInt()}")
                HeartTick("${domLo.roundToInt()}")
            }
            Canvas(Modifier.weight(1f).height(92.dp)) {
                drawHeartPlotFrame(colors)
                val padX = 10.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                drawHeartGrid(left, right, top, bottom, colors.rule)

                fun yOf(bpm: Double): Float {
                    val frac = ((bpm - domLo) / max(domHi - domLo, 1e-6)).coerceIn(0.0, 1.0)
                    return bottom - (plotH * frac).toFloat()
                }

                // Dashed average reference line across recent readings
                if (trace.size >= 2 && avgBpm.isFinite()) {
                    val ay = yOf(avgBpm)
                    drawLine(
                        color = colors.ink2.copy(alpha = 0.60f),
                        start = Offset(left, ay),
                        end = Offset(right, ay),
                        strokeWidth = 0.9.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                    )
                }

                if (trace.size == 1) {
                    val p = Offset(left + plotW * 0.5f, yOf(trace[0]))
                    drawCircle(color = accent, radius = 3.8.dp.toPx(), center = p)
                } else {
                    val pts = trace.mapIndexed { idx, bpm ->
                        val x = left + plotW * idx.toFloat() / (trace.size - 1).toFloat()
                        Offset(x, yOf(bpm))
                    }
                    val curve = monotonePath(pts)
                    val area = Path().apply {
                        addPath(curve)
                        lineTo(pts.last().x, bottom)
                        lineTo(pts.first().x, bottom)
                        close()
                    }
                    drawPath(area, color = colors.chart.copy(alpha = 0.11f))
                    drawPath(
                        path = curve,
                        color = colors.ink.copy(alpha = 0.85f),
                        style = Stroke(1.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    for (i in 0 until pts.lastIndex) {
                        drawCircle(color = colors.chart.copy(alpha = 0.55f), radius = 1.6.dp.toPx(), center = pts[i])
                    }
                    drawCircle(color = colors.paper, radius = 4.6.dp.toPx(), center = pts.last())
                    drawCircle(color = accent, radius = 3.4.dp.toPx(), center = pts.last())
                }
            }
        }
        if (trace.size >= 2 && avgBpm.isFinite()) {
            Row(Modifier.fillMaxWidth().padding(start = 32.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                HeartTick("oldest", align = TextAlign.Start)
                HeartTick("Avg ${avgBpm.roundToInt()} bpm", align = TextAlign.Center)
                HeartTick("latest", align = TextAlign.End)
            }
        }
    }
}

// ── 3. Daytime HR Distribution Histogram ─────────────────────────────────────────────────────

@Composable
fun HrDistributionHistogramChart(summary: HrDistributionSummary, modifier: Modifier = Modifier) {
    val colors = Obs.colors
    val bins = summary.bins
    if (bins.isEmpty()) return

    val maxCount = max(bins.maxOf { it.count }, 1).toDouble()
    val startBpm = bins.first().startBpm.toDouble()
    val endBpm = bins.last().endBpm.toDouble()
    val spanBpm = max(endBpm - startBpm, 5.0)
    val peakBin = summary.modeBin

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Canvas(Modifier.fillMaxWidth().height(118.dp)) {
            drawHeartPlotFrame(colors)
            val padX = 10.dp.toPx()
            val padY = 10.dp.toPx()
            val left = padX
            val right = max(left + 1f, size.width - padX)
            val top = padY
            val bottom = max(top + 1f, size.height - padY)
            val plotW = right - left
            val plotH = bottom - top

            drawHeartGrid(left, right, top, bottom, colors.rule)

            fun xOfBpm(bpm: Double): Float {
                val frac = ((bpm - startBpm) / spanBpm).coerceIn(0.0, 1.0)
                return left + plotW * frac.toFloat()
            }

            // Shaded P25-P75 interquartile range band
            val p25 = summary.p25Bpm
            val p75 = summary.p75Bpm
            if (p25 != null && p75 != null && p75 > p25) {
                val xLo = xOfBpm(p25)
                val xHi = xOfBpm(p75)
                drawRect(
                    color = colors.chart.copy(alpha = 0.12f),
                    topLeft = Offset(xLo, top),
                    size = Size(max(1f, xHi - xLo), plotH),
                )
            }

            val slotW = plotW / bins.size.toFloat()
            val gap = min(2.dp.toPx(), slotW * 0.18f)
            val barW = max(1.5.dp.toPx(), slotW - gap)
            val corner = CornerRadius(2.dp.toPx(), 2.dp.toPx())

            bins.forEachIndexed { idx, bin ->
                if (bin.count <= 0) return@forEachIndexed
                val x = left + idx * slotW + gap * 0.5f
                val h = max(2.dp.toPx(), (plotH * (bin.count / maxCount)).toFloat())
                val isMode = peakBin != null && bin.startBpm == peakBin.startBpm
                drawRoundRect(
                    color = if (isMode) colors.ink else colors.chart.copy(alpha = 0.65f),
                    topLeft = Offset(x, bottom - h),
                    size = Size(barW, h),
                    cornerRadius = corner,
                )
            }

            // Dashed vertical median marker
            summary.medianBpm?.let { med ->
                val xm = xOfBpm(med)
                drawLine(
                    color = colors.ink,
                    start = Offset(xm, top),
                    end = Offset(xm, bottom),
                    strokeWidth = 1.2.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                )
            }
        }

        val midBpm = ((startBpm + endBpm) / 2.0).roundToInt()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            HeartTick("${startBpm.roundToInt()} bpm", align = TextAlign.Start)
            HeartTick("$midBpm bpm", align = TextAlign.Center)
            HeartTick("${endBpm.roundToInt()} bpm", align = TextAlign.End)
        }
    }
}

// ── 4. Heart Rate Zones Breakdown ────────────────────────────────────────────────────────────

@Composable
fun HrZonesChart(summary: HrZonesSummary, modifier: Modifier = Modifier) {
    val colors = Obs.colors
    val zones = summary.zones
    if (zones.isEmpty()) return

    val maxShare = max(zones.maxOf { it.sharePct }, 1.0)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        for (z in zones) {
            val frac = (z.sharePct / maxShare).toFloat().coerceIn(0f, 1f)
            val barColor = when (z.zoneIndex) {
                0 -> colors.chart.copy(alpha = 0.55f)
                1 -> colors.light
                2 -> colors.good
                3 -> colors.deep
                4 -> colors.bad
                else -> colors.alert
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${z.code} · ${z.label} (${formatBpmRange(z.minBpm, z.maxBpm)})",
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        fontWeight = if (z.count > 0 && z.zoneIndex >= 1) FontWeight.Medium else FontWeight.Normal,
                        color = if (z.count > 0) colors.ink else colors.muted,
                        maxLines = 1,
                    )
                    Text(
                        text = "${fmt(z.sharePct, 0)}% (${z.count})",
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = colors.ink2,
                        maxLines = 1,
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
                    if (z.count > 0) {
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
}

// ── 5. Task Force 1996 7.8125 ms NN Histogram + TINN Triangle Overlay ────────────────────────

@Composable
fun IbiTriangularHistogramChart(summary: TimeDomainHrvSummary, modifier: Modifier = Modifier) {
    val colors = Obs.colors
    val bins = summary.histogramBins
    if (bins.isEmpty()) return

    val maxCount = max(bins.maxOf { it.count }, 1).toDouble()
    val rawMinMs = min(bins.first().centerMs, summary.tinnLeftMs ?: bins.first().centerMs)
    val rawMaxMs = max(bins.last().centerMs, summary.tinnRightMs ?: bins.last().centerMs)
    val spanMs = max(rawMaxMs - rawMinMs, HTI_BIN_WIDTH_MS * 2.0)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Canvas(Modifier.fillMaxWidth().height(118.dp)) {
            drawHeartPlotFrame(colors)
            val padX = 10.dp.toPx()
            val padY = 10.dp.toPx()
            val left = padX
            val right = max(left + 1f, size.width - padX)
            val top = padY
            val bottom = max(top + 1f, size.height - padY)
            val plotW = right - left
            val plotH = bottom - top

            drawHeartGrid(left, right, top, bottom, colors.rule)

            fun xOfMs(ms: Double): Float {
                val frac = ((ms - rawMinMs) / spanMs).coerceIn(0.0, 1.0)
                return left + plotW * frac.toFloat()
            }

            fun yOfCount(c: Double): Float {
                val frac = (c / maxCount).coerceIn(0.0, 1.0)
                return bottom - plotH * frac.toFloat()
            }

            val barW = max(1.5.dp.toPx(), min(8.dp.toPx(), plotW * (HTI_BIN_WIDTH_MS / spanMs).toFloat() * 0.85f))
            for (bin in bins) {
                if (bin.count <= 0) continue
                val cx = xOfMs(bin.centerMs)
                val yTop = yOfCount(bin.count.toDouble())
                val isMode = summary.modeMs != null && abs(bin.centerMs - summary.modeMs) < 1e-3
                drawRect(
                    color = if (isMode) colors.ink else colors.chart.copy(alpha = 0.55f),
                    topLeft = Offset(cx - barW / 2f, yTop),
                    size = Size(barW, max(1.5.dp.toPx(), bottom - yTop)),
                )
            }

            // Overlaid least-squares TINN triangle
            val tL = summary.tinnLeftMs
            val tR = summary.tinnRightMs
            val modeMs = summary.modeMs
            if (tL != null && tR != null && modeMs != null && summary.modeCount > 0) {
                val pLeft = Offset(xOfMs(tL), bottom)
                val pApex = Offset(xOfMs(modeMs), yOfCount(summary.modeCount.toDouble()))
                val pRight = Offset(xOfMs(tR), bottom)
                val triPath = Path().apply {
                    moveTo(pLeft.x, pLeft.y)
                    lineTo(pApex.x, pApex.y)
                    lineTo(pRight.x, pRight.y)
                    close()
                }
                drawPath(triPath, color = colors.good.copy(alpha = 0.12f))
                drawPath(
                    triPath,
                    color = colors.good.copy(alpha = 0.88f),
                    style = Stroke(width = 1.4.dp.toPx(), join = StrokeJoin.Round),
                )
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            HeartTick("${rawMinMs.roundToInt()} ms", align = TextAlign.Start)
            HeartTick("7.8125 ms bins · TINN triangle", align = TextAlign.Center)
            HeartTick("${rawMaxMs.roundToInt()} ms", align = TextAlign.End)
        }
    }
}

// ── 7. Lomb-Scargle Autonomic Power Spectrum (LF / HF) ───────────────────────────────────────

@Composable
fun LombScargleSpectrumChart(summary: LombScargleHrvSummary, modifier: Modifier = Modifier) {
    val colors = Obs.colors
    val spectrum = summary.spectrum
    if (spectrum.size < 2) return

    val maxPsd = max(spectrum.maxOf { it.psdMs2PerHz }, 1e-6)

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            HeartLegendDot(colors.chart, "LF 0.04-0.15 Hz")
            HeartLegendDot(colors.good, "HF 0.15-0.40 Hz")
        }

        Canvas(Modifier.fillMaxWidth().height(118.dp)) {
            drawHeartPlotFrame(colors)
            val padX = 10.dp.toPx()
            val padY = 10.dp.toPx()
            val left = padX
            val right = max(left + 1f, size.width - padX)
            val top = padY
            val bottom = max(top + 1f, size.height - padY)
            val plotW = right - left
            val plotH = bottom - top

            drawHeartGrid(left, right, top, bottom, colors.rule)

            fun xOfHz(hz: Double): Float {
                val frac = ((hz - LF_MIN_HZ) / (HF_MAX_HZ - LF_MIN_HZ)).coerceIn(0.0, 1.0)
                return left + plotW * frac.toFloat()
            }

            fun yOfPsd(psd: Double): Float {
                val frac = (psd / (maxPsd * 1.08)).coerceIn(0.0, 1.0)
                return bottom - plotH * frac.toFloat()
            }

            // Fill LF band area
            val lfBins = spectrum.filter { it.freqHz <= LF_MAX_HZ + 1e-9 }
            if (lfBins.size >= 2) {
                val lfArea = Path().apply {
                    moveTo(xOfHz(lfBins.first().freqHz), bottom)
                    for (b in lfBins) lineTo(xOfHz(b.freqHz), yOfPsd(b.psdMs2PerHz))
                    lineTo(xOfHz(lfBins.last().freqHz), bottom)
                    close()
                }
                drawPath(lfArea, color = colors.chart.copy(alpha = 0.24f))
            }

            // Fill HF band area
            val hfBins = spectrum.filter { it.freqHz >= LF_MAX_HZ - 1e-9 }
            if (hfBins.size >= 2) {
                val hfArea = Path().apply {
                    moveTo(xOfHz(hfBins.first().freqHz), bottom)
                    for (b in hfBins) lineTo(xOfHz(b.freqHz), yOfPsd(b.psdMs2PerHz))
                    lineTo(xOfHz(hfBins.last().freqHz), bottom)
                    close()
                }
                drawPath(hfArea, color = colors.good.copy(alpha = 0.22f))
            }

            // Vertical dashed LF/HF boundary at 0.15 Hz
            val xSplit = xOfHz(LF_MAX_HZ)
            drawLine(
                color = colors.ink2.copy(alpha = 0.55f),
                start = Offset(xSplit, top),
                end = Offset(xSplit, bottom),
                strokeWidth = 0.9.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)),
            )

            // Continuous spectrum outline
            val outline = Path().apply {
                moveTo(xOfHz(spectrum[0].freqHz), yOfPsd(spectrum[0].psdMs2PerHz))
                for (i in 1 until spectrum.size) {
                    lineTo(xOfHz(spectrum[i].freqHz), yOfPsd(spectrum[i].psdMs2PerHz))
                }
            }
            drawPath(
                path = outline,
                color = colors.ink.copy(alpha = 0.88f),
                style = Stroke(width = 1.4.dp.toPx(), join = StrokeJoin.Round),
            )
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            HeartTick("0.04 Hz", align = TextAlign.Start)
            HeartTick("0.15 Hz", align = TextAlign.Center)
            HeartTick("0.40 Hz", align = TextAlign.End)
        }
    }
}

// ── 8. DFA Alpha1 Log-Log Scaling Plot & Threshold Scale ─────────────────────────────────────

@Composable
fun DfaAlpha1Chart(summary: DfaAlpha1Summary, modifier: Modifier = Modifier) {
    val colors = Obs.colors
    val scales = summary.scales
    val alpha = summary.alpha1
    if (scales.size < 2 || alpha == null) return

    val xs = scales.map { ln(it.boxSize.toDouble()) }
    val ys = scales.map { ln(it.fluctuation) }
    val xLo = xs.min()
    val xHi = max(xs.max(), xLo + 1e-6)
    val yRawLo = ys.min()
    val yRawHi = ys.max()
    val ySpan = max(yRawHi - yRawLo, 0.2)
    val yLo = yRawLo - ySpan * 0.14
    val yHi = yRawHi + ySpan * 0.14

    val meanX = xs.sum() / xs.size
    val meanY = ys.sum() / ys.size
    val intercept = meanY - alpha * meanX

    val pinTone = when (summary.regime) {
        "fractal correlated" -> colors.good
        "above aerobic threshold" -> colors.bad
        "anti-correlated" -> colors.alert
        else -> colors.chart
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Log-log F(n) vs n plot
        Canvas(Modifier.fillMaxWidth().height(104.dp)) {
            drawHeartPlotFrame(colors)
            val padX = 12.dp.toPx()
            val padY = 10.dp.toPx()
            val left = padX
            val right = max(left + 1f, size.width - padX)
            val top = padY
            val bottom = max(top + 1f, size.height - padY)
            val plotW = right - left
            val plotH = bottom - top

            drawHeartGrid(left, right, top, bottom, colors.rule)

            fun toPt(lx: Double, ly: Double): Offset {
                val fx = ((lx - xLo) / (xHi - xLo)).coerceIn(0.0, 1.0)
                val fy = ((ly - yLo) / max(yHi - yLo, 1e-6)).coerceIn(0.0, 1.0)
                return Offset(left + plotW * fx.toFloat(), bottom - plotH * fy.toFloat())
            }

            // Fitted log-log regression line
            val fitStart = toPt(xLo, intercept + alpha * xLo)
            val fitEnd = toPt(xHi, intercept + alpha * xHi)
            drawLine(
                color = pinTone.copy(alpha = 0.85f),
                start = fitStart,
                end = fitEnd,
                strokeWidth = 1.6.dp.toPx(),
                cap = StrokeCap.Round,
            )

            // Observed scale points (n = 4..16)
            for (i in scales.indices) {
                val p = toPt(xs[i], ys[i])
                drawCircle(color = colors.paper, radius = 3.2.dp.toPx(), center = p)
                drawCircle(color = colors.ink, radius = 2.2.dp.toPx(), center = p)
            }
        }

        // Compact alpha1 threshold gauge (0.3 to 1.4, highlighting 0.50 VT2 and 0.75 VT1)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Canvas(Modifier.fillMaxWidth().height(18.dp)) {
                val loG = 0.30
                val hiG = 1.40
                fun gx(v: Double): Float = size.width * ((v - loG) / (hiG - loG)).toFloat().coerceIn(0f, 1f)

                val trackY = size.height / 2f
                val trackH = 6.dp.toPx()
                val corner = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                drawRoundRect(
                    color = colors.rule.copy(alpha = 0.7f),
                    topLeft = Offset(0f, trackY - trackH / 2f),
                    size = Size(size.width, trackH),
                    cornerRadius = corner,
                )
                // Aerobic fractal zone (0.75..1.15)
                drawRect(
                    color = colors.good.copy(alpha = 0.26f),
                    topLeft = Offset(gx(0.75), trackY - trackH / 2f),
                    size = Size(gx(1.15) - gx(0.75), trackH),
                )
                // Threshold ticks at 0.50 and 0.75
                for (mark in listOf(0.50, 0.75, 1.00)) {
                    val mx = gx(mark)
                    drawLine(
                        color = colors.muted,
                        start = Offset(mx, 2.dp.toPx()),
                        end = Offset(mx, size.height - 2.dp.toPx()),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
                val px = gx(alpha)
                drawCircle(color = colors.paper, radius = 5.5.dp.toPx(), center = Offset(px, trackY))
                drawCircle(color = pinTone, radius = 4.0.dp.toPx(), center = Offset(px, trackY))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                HeartTick("0.50 random", align = TextAlign.Start)
                HeartTick("0.75 aerobic", align = TextAlign.Center)
                HeartTick("1.00 fractal", align = TextAlign.End)
            }
        }
    }
}

// ── 9. PRSA Deceleration / Acceleration Waveform Chart ───────────────────────────────────────

@Composable
fun PrsaWaveformChart(summary: PrsaCapacitySummary, modifier: Modifier = Modifier) {
    val colors = Obs.colors
    val wave = summary.waveform
    if (wave.size < 2) return

    val allVals = wave.flatMap { listOfNotNull(it.decelDeltaMs, it.accelDeltaMs) }
    if (allVals.isEmpty()) return
    val maxAbs = max(allVals.maxOf { abs(it) }, 10.0) * 1.18

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            HeartLegendDot(colors.good, "Deceleration (vagal)")
            HeartLegendDot(colors.bad, "Acceleration")
        }

        Canvas(Modifier.fillMaxWidth().height(112.dp)) {
            drawHeartPlotFrame(colors)
            val padX = 12.dp.toPx()
            val padY = 10.dp.toPx()
            val left = padX
            val right = max(left + 1f, size.width - padX)
            val top = padY
            val bottom = max(top + 1f, size.height - padY)
            val plotW = right - left
            val plotH = bottom - top

            val minOff = wave.first().beatOffset.toDouble()
            val maxOff = max(wave.last().beatOffset.toDouble(), minOff + 1.0)

            fun xOf(offset: Int): Float = left + plotW * ((offset - minOff) / (maxOff - minOff)).toFloat()
            fun yOf(deltaMs: Double): Float {
                val frac = ((deltaMs + maxAbs) / (2.0 * maxAbs)).coerceIn(0.0, 1.0)
                return bottom - plotH * frac.toFloat()
            }

            // Horizontal 0 ms baseline
            val yZero = yOf(0.0)
            drawLine(
                color = colors.rule,
                start = Offset(left, yZero),
                end = Offset(right, yZero),
                strokeWidth = 0.9.dp.toPx(),
            )
            // Vertical anchor line at beat offset 0
            val xAnchor = xOf(0)
            drawLine(
                color = colors.muted.copy(alpha = 0.6f),
                start = Offset(xAnchor, top),
                end = Offset(xAnchor, bottom),
                strokeWidth = 0.9.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)),
            )

            val decelPts = wave.mapNotNull { pt -> pt.decelDeltaMs?.let { Offset(xOf(pt.beatOffset), yOf(it)) } }
            val accelPts = wave.mapNotNull { pt -> pt.accelDeltaMs?.let { Offset(xOf(pt.beatOffset), yOf(it)) } }

            if (decelPts.size >= 2) {
                drawPath(
                    path = monotonePath(decelPts),
                    color = colors.good,
                    style = Stroke(1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
            for (p in decelPts) drawCircle(color = colors.good, radius = 2.2.dp.toPx(), center = p)

            if (accelPts.size >= 2) {
                drawPath(
                    path = monotonePath(accelPts),
                    color = colors.bad,
                    style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }
            for (p in accelPts) drawCircle(color = colors.bad, radius = 2.0.dp.toPx(), center = p)
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            HeartTick("-4 beats", align = TextAlign.Start)
            HeartTick("anchor (0)", align = TextAlign.Center)
            HeartTick("+4 beats", align = TextAlign.End)
        }
    }
}

// ── 10. Resting HR History + NHANES Norm Track ───────────────────────────────────────────────

@Composable
fun RestingHrHistoryChart(summary: RestingHrHistorySummary, modifier: Modifier = Modifier) {
    val colors = Obs.colors
    val pts = summary.points
    if (pts.isEmpty()) return

    val vals = pts.map { it.rhrBpm }
    val loRaw = vals.min()
    val hiRaw = vals.max()
    val span = max(hiRaw - loRaw, 8.0)
    val domLo = max(30.0, loRaw - span * 0.16)
    val domHi = hiRaw + span * 0.16
    val domMid = (domLo + domHi) / 2.0

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(32.dp)
                    .height(104.dp)
                    .padding(top = 6.dp, bottom = 6.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                HeartTick("${domHi.roundToInt()}")
                HeartTick("${domMid.roundToInt()}")
                HeartTick("${domLo.roundToInt()}")
            }
            Canvas(Modifier.weight(1f).height(104.dp)) {
                drawHeartPlotFrame(colors)
                val padX = 10.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                drawHeartGrid(left, right, top, bottom, colors.rule)

                fun yOf(bpm: Double): Float {
                    val frac = ((bpm - domLo) / max(domHi - domLo, 1e-6)).coerceIn(0.0, 1.0)
                    return bottom - plotH * frac.toFloat()
                }

                // Dashed personal median line
                summary.medianRhrBpm?.let { med ->
                    val ym = yOf(med)
                    drawLine(
                        color = colors.muted.copy(alpha = 0.65f),
                        start = Offset(left, ym),
                        end = Offset(right, ym),
                        strokeWidth = 0.9.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                    )
                }

                val coords = pts.mapIndexed { idx, p ->
                    val x = if (pts.size == 1) left + plotW * 0.5f
                    else left + plotW * idx.toFloat() / (pts.size - 1).toFloat()
                    Offset(x, yOf(p.rhrBpm))
                }

                if (coords.size >= 2) {
                    val curve = monotonePath(coords)
                    drawPath(
                        path = curve,
                        color = colors.ink.copy(alpha = 0.85f),
                        style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
                coords.forEachIndexed { idx, c ->
                    val isLast = idx == coords.lastIndex
                    drawCircle(
                        color = if (isLast) colors.ink else colors.chart,
                        radius = if (isLast) 3.4.dp.toPx() else 2.0.dp.toPx(),
                        center = c,
                    )
                }
            }
        }

        val avgRhr = vals.average()
        Row(Modifier.fillMaxWidth().padding(start = 32.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            HeartTick(pts.first().date.takeLast(5), align = TextAlign.Start)
            HeartTick("Avg ${avgRhr.roundToInt()} bpm", align = TextAlign.Center)
            if (pts.size > 1) {
                HeartTick(pts.last().date.takeLast(5), align = TextAlign.End)
            }
        }

        // NHANES adult percentile reference track
        val refRhr = summary.medianRhrBpm ?: summary.latestRhrBpm
        val norm = summary.normBracket
        if (refRhr != null) {
            val scaleLo = min(norm.p5 - 4.0, refRhr - 3.0)
            val scaleHi = max(norm.p95 + 4.0, refRhr + 3.0)
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Canvas(Modifier.fillMaxWidth().height(16.dp)) {
                    fun gx(v: Double): Float = size.width * ((v - scaleLo) / max(scaleHi - scaleLo, 1.0)).toFloat().coerceIn(0f, 1f)
                    val cy = size.height / 2f
                    val h = 6.dp.toPx()
                    drawRoundRect(
                        color = colors.rule.copy(alpha = 0.7f),
                        topLeft = Offset(0f, cy - h / 2f),
                        size = Size(size.width, h),
                        cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                    )
                    // 25th-75th NHANES IQR band
                    drawRect(
                        color = colors.chart.copy(alpha = 0.25f),
                        topLeft = Offset(gx(norm.p25), cy - h / 2f),
                        size = Size(max(1f, gx(norm.p75) - gx(norm.p25)), h),
                    )
                    // 50th percentile tick
                    val xm = gx(norm.p50)
                    drawLine(colors.muted, Offset(xm, 2.dp.toPx()), Offset(xm, size.height - 2.dp.toPx()), 1.dp.toPx())

                    val px = gx(refRhr)
                    val tone = if (refRhr <= norm.p50) colors.good else if (refRhr <= norm.p90) colors.ink else colors.bad
                    drawCircle(color = colors.paper, radius = 5.dp.toPx(), center = Offset(px, cy))
                    drawCircle(color = tone, radius = 3.6.dp.toPx(), center = Offset(px, cy))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    HeartTick("p10 ${norm.p10.roundToInt()}", align = TextAlign.Start)
                    HeartTick("NHANES ${norm.sexLabel} ${norm.ageGroupLabel} (p50 ${norm.p50.roundToInt()})", align = TextAlign.Center)
                    HeartTick("p90 ${norm.p90.roundToInt()}", align = TextAlign.End)
                }
            }
        }
    }
}

// ── 11. Nocturnal HR Dip Paired Dumbbell Chart ───────────────────────────────────────────────

@Composable
fun NocturnalDipChart(summary: NocturnalHrDipSummary, modifier: Modifier = Modifier) {
    val colors = Obs.colors
    val pairs = summary.pairs
    if (pairs.isEmpty()) return

    val allVals = pairs.flatMap { listOf(it.daytimeHrBpm, it.sleepingHrBpm) }
    val loRaw = allVals.min()
    val hiRaw = allVals.max()
    val span = max(hiRaw - loRaw, 12.0)
    val domLo = max(30.0, loRaw - span * 0.16)
    val domHi = hiRaw + span * 0.16
    val domMid = (domLo + domHi) / 2.0

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            HeartLegendDot(colors.ink, "Daytime HR")
            HeartLegendDot(colors.good, "Sleep HR (>=10% dip)")
            HeartLegendDot(colors.bad, "Blunted (<10%)")
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(32.dp)
                    .height(114.dp)
                    .padding(top = 6.dp, bottom = 6.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                HeartTick("${domHi.roundToInt()}")
                HeartTick("${domMid.roundToInt()}")
                HeartTick("${domLo.roundToInt()}")
            }

            Canvas(Modifier.weight(1f).height(114.dp)) {
                drawHeartPlotFrame(colors)
                val padX = 12.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                drawHeartGrid(left, right, top, bottom, colors.rule)

                fun yOf(bpm: Double): Float {
                    val frac = ((bpm - domLo) / max(domHi - domLo, 1e-6)).coerceIn(0.0, 1.0)
                    return bottom - plotH * frac.toFloat()
                }

                if (pairs.size >= 2) {
                    val dash = PathEffect.dashPathEffect(floatArrayOf(5f, 4f))
                    summary.meanDaytimeBpm?.takeIf { it.isFinite() }?.let { dayAvg ->
                        val yd = yOf(dayAvg)
                        drawLine(colors.ink2.copy(alpha = 0.45f), Offset(left, yd), Offset(right, yd), 0.85.dp.toPx(), pathEffect = dash)
                    }
                    summary.meanSleepingBpm?.takeIf { it.isFinite() }?.let { slpAvg ->
                        val ys = yOf(slpAvg)
                        drawLine(colors.good.copy(alpha = 0.50f), Offset(left, ys), Offset(right, ys), 0.85.dp.toPx(), pathEffect = dash)
                    }
                }

                val slotW = plotW / max(pairs.size, 1).toFloat()
                pairs.forEachIndexed { idx, p ->
                    val cx = if (pairs.size == 1) left + plotW * 0.5f else left + slotW * (idx + 0.5f)
                    val yDay = yOf(p.daytimeHrBpm)
                    val ySleep = yOf(p.sleepingHrBpm)
                    val dipTone = if (p.dipPct >= 10.0) colors.good else colors.bad

                    drawLine(
                        color = dipTone.copy(alpha = 0.72f),
                        start = Offset(cx, yDay),
                        end = Offset(cx, ySleep),
                        strokeWidth = 2.6.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawCircle(color = colors.ink, radius = 3.2.dp.toPx(), center = Offset(cx, yDay))
                    drawCircle(color = colors.paper, radius = 4.0.dp.toPx(), center = Offset(cx, ySleep))
                    drawCircle(color = dipTone, radius = 3.0.dp.toPx(), center = Offset(cx, ySleep))
                }
            }
        }

        Row(Modifier.fillMaxWidth().padding(start = 32.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            HeartTick(pairs.first().date.takeLast(5), align = TextAlign.Start)
            summary.meanDipPct?.let {
                HeartTick("Avg dip ${fmt(it, 1)}%", align = TextAlign.Center)
            }
            if (pairs.size > 1) {
                HeartTick(pairs.last().date.takeLast(5), align = TextAlign.End)
            }
        }
    }
}

// ── 12. Nocturnal HR Curve & Nadir Timing ────────────────────────────────────────────────────

@Composable
fun NocturnalHrCurveChart(summary: NocturnalHrCurveSummary, modifier: Modifier = Modifier) {
    val colors = Obs.colors
    val pts = summary.curvePoints
    if (pts.size < 2) return

    val allVals = ArrayList<Double>()
    for (p in pts) {
        allVals.add(p.latestBpm)
        p.p25Bpm?.let { allVals.add(it) }
        p.p75Bpm?.let { allVals.add(it) }
        p.medianBpm?.let { allVals.add(it) }
    }
    val loRaw = allVals.min()
    val hiRaw = allVals.max()
    val span = max(hiRaw - loRaw, 8.0)
    val domLo = max(30.0, loRaw - span * 0.16)
    val domHi = hiRaw + span * 0.16
    val domMid = (domLo + domHi) / 2.0

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(32.dp)
                    .height(114.dp)
                    .padding(top = 6.dp, bottom = 6.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                HeartTick("${domHi.roundToInt()}")
                HeartTick("${domMid.roundToInt()}")
                HeartTick("${domLo.roundToInt()}")
            }

            Canvas(Modifier.weight(1f).height(114.dp)) {
                drawHeartPlotFrame(colors)
                val padX = 10.dp.toPx()
                val padY = 10.dp.toPx()
                val left = padX
                val right = max(left + 1f, size.width - padX)
                val top = padY
                val bottom = max(top + 1f, size.height - padY)
                val plotW = right - left
                val plotH = bottom - top

                drawHeartGrid(left, right, top, bottom, colors.rule)

                fun xOfPct(pct: Double): Float = left + plotW * (pct / 100.0).toFloat().coerceIn(0f, 1f)
                fun yOfBpm(bpm: Double): Float {
                    val frac = ((bpm - domLo) / max(domHi - domLo, 1e-6)).coerceIn(0.0, 1.0)
                    return bottom - plotH * frac.toFloat()
                }

                // Multi-night IQR band when >= 3 nights exist
                if (pts.all { it.p25Bpm != null && it.p75Bpm != null }) {
                    val band = Path().apply {
                        moveTo(xOfPct(pts[0].progressPct), yOfBpm(pts[0].p75Bpm!!))
                        for (i in 1 until pts.size) {
                            lineTo(xOfPct(pts[i].progressPct), yOfBpm(pts[i].p75Bpm!!))
                        }
                        for (i in pts.lastIndex downTo 0) {
                            lineTo(xOfPct(pts[i].progressPct), yOfBpm(pts[i].p25Bpm!!))
                        }
                        close()
                    }
                    drawPath(band, color = colors.chart.copy(alpha = 0.14f))
                }

                // Multi-night median curve, or single-night dashed average guide
                if (pts.all { it.medianBpm != null }) {
                    val medOffsets = pts.map { Offset(xOfPct(it.progressPct), yOfBpm(it.medianBpm!!)) }
                    drawPath(
                        path = monotonePath(medOffsets),
                        color = colors.muted.copy(alpha = 0.70f),
                        style = Stroke(
                            width = 1.1.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                        ),
                    )
                } else {
                    val avgNightBpm = pts.map { it.latestBpm }.average()
                    if (avgNightBpm.isFinite()) {
                        val ya = yOfBpm(avgNightBpm)
                        drawLine(
                            color = colors.muted.copy(alpha = 0.65f),
                            start = Offset(left, ya),
                            end = Offset(right, ya),
                            strokeWidth = 0.95.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                        )
                    }
                }

                // Latest night HR curve
                val latestOffsets = pts.map { Offset(xOfPct(it.progressPct), yOfBpm(it.latestBpm)) }
                drawPath(
                    path = monotonePath(latestOffsets),
                    color = colors.ink,
                    style = Stroke(1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )

                // Vertical guide and nadir highlight dot
                val nadirPct = summary.nadirProgressPct
                val nadirBpm = summary.nadirBpm
                if (nadirPct != null && nadirBpm != null) {
                    val nx = xOfPct(nadirPct)
                    val ny = yOfBpm(nadirBpm)
                    drawLine(
                        color = colors.good.copy(alpha = 0.65f),
                        start = Offset(nx, top),
                        end = Offset(nx, bottom),
                        strokeWidth = 1.0.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)),
                    )
                    drawCircle(color = colors.paper, radius = 5.0.dp.toPx(), center = Offset(nx, ny))
                    drawCircle(color = colors.good, radius = 3.6.dp.toPx(), center = Offset(nx, ny))
                }
            }
        }

        val latestAvgBpm = pts.map { it.latestBpm }.average()
        Row(Modifier.fillMaxWidth().padding(start = 32.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            HeartTick("Sleep onset", align = TextAlign.Start)
            HeartTick("Avg ${latestAvgBpm.roundToInt()} bpm", align = TextAlign.Center)
            HeartTick("Wake", align = TextAlign.End)
        }
    }
}

// ── 13. VO2max FRIEND Registry Percentile Scale ──────────────────────────────────────────────

@Composable
fun Vo2MaxNormChart(summary: Vo2MaxFitnessSummary, modifier: Modifier = Modifier) {
    val colors = Obs.colors
    val vo2 = summary.vo2Max ?: return
    val b = summary.bracket
    val lo = min(b.p5 - 3.0, vo2 - 3.0)
    val hi = max(b.p95 + 3.0, vo2 + 3.0)
    val span = max(hi - lo, 10.0)

    val pinColor = when (summary.tier) {
        "superior", "excellent", "good" -> colors.good
        "fair" -> colors.ink
        else -> colors.bad
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Canvas(Modifier.fillMaxWidth().height(34.dp)) {
            fun gx(v: Double): Float = size.width * ((v - lo) / span).toFloat().coerceIn(0f, 1f)
            val cy = size.height / 2f
            val h = 10.dp.toPx()
            val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())

            // Full reference track
            drawRoundRect(
                color = colors.rule.copy(alpha = 0.75f),
                topLeft = Offset(0f, cy - h / 2f),
                size = Size(size.width, h),
                cornerRadius = corner,
            )
            // P25-P75 central band
            drawRect(
                color = colors.chart.copy(alpha = 0.22f),
                topLeft = Offset(gx(b.p25), cy - h / 2f),
                size = Size(max(1f, gx(b.p75) - gx(b.p25)), h),
            )
            // P75-P95 upper fitness band
            drawRect(
                color = colors.good.copy(alpha = 0.24f),
                topLeft = Offset(gx(b.p75), cy - h / 2f),
                size = Size(max(1f, gx(b.p95) - gx(b.p75)), h),
            )
            // Percentile tick marks
            for (k in listOf(b.p10, b.p25, b.p50, b.p75, b.p90)) {
                val tx = gx(k)
                drawLine(
                    color = colors.muted,
                    start = Offset(tx, cy - h * 0.85f),
                    end = Offset(tx, cy + h * 0.85f),
                    strokeWidth = if (k == b.p50) 1.3.dp.toPx() else 0.8.dp.toPx(),
                )
            }
            // User VO2max pin
            val ux = gx(vo2)
            drawCircle(color = colors.paper, radius = 7.dp.toPx(), center = Offset(ux, cy))
            drawCircle(color = pinColor, radius = 5.2.dp.toPx(), center = Offset(ux, cy))
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            HeartTick("p10 ${fmt(b.p10, 0)}", align = TextAlign.Start)
            HeartTick("FRIEND ${b.sexLabel} ${b.decadeLabel} · p50 ${fmt(b.p50, 0)}", align = TextAlign.Center)
            HeartTick("p90 ${fmt(b.p90, 0)}", align = TextAlign.End)
        }
    }
}

// ── 14. Vascular Age & Arterial Stiffness PWV Age Curve ──────────────────────────────────────

@Composable
fun VascularPwvChart(summary: VascularAgeSummary, modifier: Modifier = Modifier) {
    val colors = Obs.colors
    val pwv = summary.pwvMs
    val age = summary.chronologicalAgeYears

    if (pwv != null && age != null) {
        val norms = ARTERIAL_STIFFNESS_PWV_NORMS
        val minAge = 20.0
        val maxAge = 80.0
        val minPwv = min(4.0, pwv - 1.0)
        val maxPwv = max(15.5, pwv + 1.2)
        val midPwv = (minPwv + maxPwv) / 2.0

        val pinColor = when (summary.pwvStanding) {
            "below age median" -> colors.good
            "above 90th norm" -> colors.bad
            else -> colors.ink
        }

        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(
                    modifier = Modifier
                        .width(34.dp)
                        .height(114.dp)
                        .padding(top = 6.dp, bottom = 6.dp, end = 6.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                    horizontalAlignment = Alignment.End,
                ) {
                    HeartTick("%.0f".format(maxPwv))
                    HeartTick("%.0f".format(midPwv))
                    HeartTick("%.0f".format(minPwv))
                }

                Canvas(Modifier.weight(1f).height(114.dp)) {
                    drawHeartPlotFrame(colors)
                    val padX = 10.dp.toPx()
                    val padY = 10.dp.toPx()
                    val left = padX
                    val right = max(left + 1f, size.width - padX)
                    val top = padY
                    val bottom = max(top + 1f, size.height - padY)
                    val plotW = right - left
                    val plotH = bottom - top

                    drawHeartGrid(left, right, top, bottom, colors.rule)

                    fun xOfAge(a: Double): Float = left + plotW * ((a - minAge) / (maxAge - minAge)).toFloat().coerceIn(0f, 1f)
                    fun yOfPwv(v: Double): Float = bottom - plotH * ((v - minPwv) / max(maxPwv - minPwv, 1.0)).toFloat().coerceIn(0f, 1f)

                    // 10th-90th normal arterial stiffness envelope
                    val band = Path().apply {
                        moveTo(xOfAge(norms[0].midpointAge), yOfPwv(norms[0].p90Ms))
                        for (i in 1 until norms.size) lineTo(xOfAge(norms[i].midpointAge), yOfPwv(norms[i].p90Ms))
                        for (i in norms.lastIndex downTo 0) lineTo(xOfAge(norms[i].midpointAge), yOfPwv(norms[i].p10Ms))
                        close()
                    }
                    drawPath(band, color = colors.chart.copy(alpha = 0.16f))

                    // Published healthy median PWV curve
                    val medPts = norms.map { Offset(xOfAge(it.midpointAge), yOfPwv(it.medianMs)) }
                    drawPath(
                        path = monotonePath(medPts),
                        color = colors.ink2.copy(alpha = 0.78f),
                        style = Stroke(
                            width = 1.4.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 4f)),
                        ),
                    )

                    // User (age, pwv) marker
                    val pt = Offset(xOfAge(age), yOfPwv(pwv))
                    drawCircle(color = colors.paper, radius = 5.5.dp.toPx(), center = pt)
                    drawCircle(color = pinColor, radius = 4.0.dp.toPx(), center = pt)
                }
            }

            Row(Modifier.fillMaxWidth().padding(start = 34.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                HeartTick("Age 25", align = TextAlign.Start)
                HeartTick("Age 50 (m/s norm band)", align = TextAlign.Center)
                HeartTick("Age 75", align = TextAlign.End)
            }
        }
        return
    }

    // Fallback track when vascular age exists without PWV value
    val vAge = summary.vascularAgeYears ?: return
    val cAge = age ?: vAge
    val lo = min(vAge, cAge) - 8.0
    val hi = max(vAge, cAge) + 8.0
    val tone = if (vAge <= cAge) colors.good else colors.bad

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(26.dp)) {
            fun gx(a: Double): Float = size.width * ((a - lo) / max(hi - lo, 1.0)).toFloat().coerceIn(0f, 1f)
            val cy = size.height / 2f
            drawLine(colors.rule, Offset(0f, cy), Offset(size.width, cy), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
            drawLine(tone.copy(alpha = 0.7f), Offset(gx(cAge), cy), Offset(gx(vAge), cy), strokeWidth = 4.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(colors.muted, radius = 3.8.dp.toPx(), center = Offset(gx(cAge), cy))
            drawCircle(tone, radius = 4.8.dp.toPx(), center = Offset(gx(vAge), cy))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            HeartTick("Age ${fmt(cAge, 0)}", align = TextAlign.Start)
            HeartTick("Vascular ${fmt(vAge, 1)} yr", align = TextAlign.End)
        }
    }
}
