package md.thomas.openoura.cards.links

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
import androidx.compose.ui.geometry.Size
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
import md.thomas.openoura.aggregations.formatClockHour
import md.thomas.openoura.aggregations.wrapClockHour
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DomainCard
import md.thomas.openoura.cards.core.DomainCardEntry
import md.thomas.openoura.cards.core.StatRow
import md.thomas.openoura.cards.core.WidgetMetadataBatchC
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.fmt
import md.thomas.openoura.ui.monotonePath
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Extended visual graph cards for the Links domain:
 * - Widget 12 (`nocturnal_temp_hr_curve`): Dual-axis overnight skin temp vs HR divergence curve.
 * - Widget 13 (`bedtime_sweet_spot`): Non-linear kernel-smoothed bedtime sweet-spot arch.
 */
fun buildExtraLinksCards(ctx: CardContext): List<DomainCardEntry> = listOf(
    DomainCardEntry("nocturnal_temp_hr_curve", "Dynamics") { NocturnalTempHrCurveCard(ctx) },
    DomainCardEntry("bedtime_sweet_spot", "Drivers") { BedtimeSweetSpotCard(ctx) },
)

private fun fmtSignedLinks(value: Double?, decimals: Int = 1, suffix: String = ""): String {
    if (value == null || !value.isFinite()) return "-"
    val clean = if (abs(value) < 1e-9) 0.0 else value
    val sign = if (clean >= 0.0) "+" else "-"
    return "$sign${fmt(abs(clean), decimals)}$suffix"
}

// ── Widget 12: Dual-Axis Overnight Temp & Pulse Curve ─────────────────────────────────────────

@Composable
fun NocturnalTempHrCurveCard(ctx: CardContext, modifier: Modifier = Modifier) {
    val data = remember(ctx.summary) { computeNocturnalTempHrCurve(ctx.summary) }
    val allTimeSeries = remember(ctx.summary) {
        WidgetMetadataBatchC.buildInspectorSeries("links:nocturnal_temp_hr_curve", ctx)
    }
    val headline = when {
        data.pearsonR != null && data.skinWarmingF != null ->
            "r ${fmtSignedLinks(data.pearsonR, 2)} · ${fmtSignedLinks(data.skinWarmingF, 1, "°F")}"
        data.pearsonR != null -> "r ${fmtSignedLinks(data.pearsonR, 2)}"
        else -> null
    }

    DomainCard(
        title = "Overnight Temp & Pulse",
        question = "How closely did finger warming at bedtime pair with your heart rate dropping overnight?",
        state = data.state,
        source = "Per night series.hr, series.temp (converted to °F via Units), and series.tempSpan coverage bounds from summary.nights.",
        method = "Smooths overnight pulse and finger skin temperature with a 3 point average, draws temperature strictly inside series.tempSpan so missing end of night segments stay blank, shades hours where finger warmth rises above bedtime while pulse drops below bedtime, and computes within night r and rho.",
        citation = "Kräuchi 2007 · Harding 2019",
        headline = headline,
        allTimeSeries = allTimeSeries,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            NocturnalTempHrChart(data)
            val lagText = data.lagMinutes?.let { lag ->
                val sign = if (lag >= 0.0) "+" else "-"
                "$sign${abs(lag).roundToInt()}m"
            } ?: "-"
            StatRow(
                listOf(
                    "warming" to fmtSignedLinks(data.skinWarmingF, 1, "°F"),
                    "hr drop" to (data.hrDropBpm?.let { "-${it.roundToInt()} bpm" } ?: "-"),
                    "r / rho" to "${fmtSignedLinks(data.pearsonR, 2)} / ${fmtSignedLinks(data.spearmanRho, 2)}",
                    "low lag" to lagText,
                )
            )
            val spanNote = if (data.tempSpanEnd < 0.98 || data.tempSpanStart > 0.02) {
                "Temp lane trimmed to verified coverage (${(data.tempSpanStart * 100).roundToInt()}% to ${(data.tempSpanEnd * 100).roundToInt()}%). "
            } else {
                ""
            }
            Text(
                text = "${spanNote}Green fill marks hours where hands warm while pulse drops (${data.divergenceSharePct.roundToInt()}% of covered night). Drag to scrub.",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = Obs.colors.muted,
            )
        }
    }
}

@Composable
private fun NocturnalTempHrChart(
    data: NocturnalTempHrSummary,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val pts = data.points
    if (pts.size < 2) return

    var selectedIdx by remember(data.nightDate, pts.size) { mutableStateOf<Int?>(null) }

    val hrVals = pts.map { it.hrBpm }.filter { it.isFinite() }
    val tempVals = pts.mapNotNull { it.tempF }.filter { it.isFinite() }
    if (hrVals.isEmpty() || tempVals.isEmpty()) return

    val hrLoRaw = hrVals.min()
    val hrHiRaw = hrVals.max()
    val hrSpan = max(hrHiRaw - hrLoRaw, 8.0)
    val hrLo = max(25.0, hrLoRaw - hrSpan * 0.14)
    val hrHi = hrHiRaw + hrSpan * 0.14
    val hrRange = max(hrHi - hrLo, 1.0)

    val tempLoRaw = tempVals.min()
    val tempHiRaw = tempVals.max()
    val tempSpan = max(tempHiRaw - tempLoRaw, 1.2)
    val tempLo = tempLoRaw - tempSpan * 0.14
    val tempHi = tempHiRaw + tempSpan * 0.14
    val tempRange = max(tempHi - tempLo, 0.5)

    val activeIdx = selectedIdx?.coerceIn(0, pts.lastIndex)
    val activePt = activeIdx?.let { pts[it] }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Callout strip above chart
        val calloutText = if (activePt != null) {
            val tempPart = if (activePt.tempF != null) {
                "${fmt(activePt.tempF, 1)}°F (${fmtSignedLinks(activePt.tempDeltaFromOnsetF, 1, "°F")})"
            } else {
                "temp outside coverage"
            }
            "${activePt.clockLabel} · ${activePt.hrBpm.roundToInt()} bpm · $tempPart"
        } else {
            val peakStr = data.peakTempF?.let { "${fmt(it, 1)}°F at ${data.peakTempClockLabel ?: "-"}" } ?: "-"
            val nadirStr = data.nadirHrBpm?.let { "${it.roundToInt()} bpm at ${data.nadirHrClockLabel ?: "-"}" } ?: "-"
            "Peak warmth $peakStr · HR nadir $nadirStr"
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
            // Left axis: Heart Rate (bpm)
            Column(
                modifier = Modifier
                    .width(30.dp)
                    .height(164.dp)
                    .padding(end = 3.dp, top = 6.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                LinksVisualTick("${hrHi.roundToInt()}", color = colors.deep)
                LinksVisualTick("${((hrLo + hrHi) / 2.0).roundToInt()}", color = colors.deep)
                LinksVisualTick("${hrLo.roundToInt()}", color = colors.deep)
            }

            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .height(164.dp)
                    .pointerInput(pts.size) {
                        detectTapGestures { offset ->
                            val w = max(1f, size.width.toFloat())
                            val padX = 8.dp.toPx()
                            val innerW = max(1f, w - 2f * padX)
                            val frac = ((offset.x - padX) / innerW).coerceIn(0f, 1f)
                            selectedIdx = (frac * (pts.size - 1)).roundToInt().coerceIn(0, pts.lastIndex)
                        }
                    }
                    .pointerInput(pts.size) {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                val w = max(1f, size.width.toFloat())
                                val padX = 8.dp.toPx()
                                val innerW = max(1f, w - 2f * padX)
                                val frac = ((offset.x - padX) / innerW).coerceIn(0f, 1f)
                                selectedIdx = (frac * (pts.size - 1)).roundToInt().coerceIn(0, pts.lastIndex)
                            },
                            onHorizontalDrag = { change, _ ->
                                val w = max(1f, size.width.toFloat())
                                val padX = 8.dp.toPx()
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

                val padX = 8.dp.toPx()
                val padTop = 12.dp.toPx()
                val padBot = 12.dp.toPx()
                val plotW = max(1f, size.width - 2f * padX)
                val plotH = max(1f, size.height - padTop - padBot)
                val baseY = padTop + plotH

                fun xFor(idx: Int): Float {
                    val f = idx.toFloat() / max(1, pts.size - 1).toFloat()
                    return (padX + f * plotW).coerceIn(padX, padX + plotW)
                }

                fun yHr(v: Double): Float {
                    if (!v.isFinite()) return baseY
                    val norm = ((v - hrLo) / hrRange).toFloat().coerceIn(0f, 1f)
                    return padTop + (1f - norm) * plotH
                }

                fun yTemp(v: Double): Float {
                    if (!v.isFinite()) return baseY
                    val norm = ((v - tempLo) / tempRange).toFloat().coerceIn(0f, 1f)
                    return padTop + (1f - norm) * plotH
                }

                // Faint horizontal guide lines
                for (f in listOf(0f, 0.5f, 1f)) {
                    val gy = padTop + plotH * f
                    drawLine(
                        color = colors.rule.copy(alpha = 0.45f),
                        start = Offset(padX, gy),
                        end = Offset(padX + plotW, gy),
                        strokeWidth = 0.65.dp.toPx(),
                    )
                }

                // Shaded thermoregulatory divergence ribbon where finger warms above onset while HR drops below onset
                for (i in 0 until pts.lastIndex) {
                    val p0 = pts[i]
                    val p1 = pts[i + 1]
                    if (p0.tempF != null && p1.tempF != null && (p0.isThermoregulatoryDivergence || p1.isThermoregulatoryDivergence)) {
                        val x0 = xFor(i)
                        val x1 = xFor(i + 1)
                        val quad = Path().apply {
                            moveTo(x0, yTemp(p0.tempF))
                            lineTo(x1, yTemp(p1.tempF))
                            lineTo(x1, yHr(p1.hrBpm))
                            lineTo(x0, yHr(p0.hrBpm))
                            close()
                        }
                        drawPath(quad, color = colors.good.copy(alpha = 0.16f))
                    }
                }

                // Subtle vertical cutoff line when tempSpan terminates before end of night
                if (data.tempSpanEnd < 0.98) {
                    val cutX = padX + (data.tempSpanEnd.toFloat().coerceIn(0f, 1f)) * plotW
                    drawLine(
                        color = colors.bad.copy(alpha = 0.35f),
                        start = Offset(cutX, padTop),
                        end = Offset(cutX, baseY),
                        strokeWidth = 0.9.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())),
                    )
                }

                // Full-night HR curve (cool deep ink)
                val hrOffsets = pts.indices.map { i -> Offset(xFor(i), yHr(pts[i].hrBpm)) }
                drawPath(
                    path = monotonePath(hrOffsets),
                    color = colors.deep,
                    style = Stroke(width = 2.1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )

                // Covered-span Skin Temp curve (warm bad/amber)
                val tempOffsets = pts.indices.mapNotNull { i ->
                    pts[i].tempF?.let { tf -> Offset(xFor(i), yTemp(tf)) }
                }
                if (tempOffsets.size >= 2) {
                    drawPath(
                        path = monotonePath(tempOffsets),
                        color = colors.bad,
                        style = Stroke(width = 2.1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }

                // Peak finger warmth + HR nadir callout markers and lag connector
                val peakIdx = data.peakTempPointIndex?.coerceIn(0, pts.lastIndex)
                val nadirIdx = data.nadirHrPointIndex?.coerceIn(0, pts.lastIndex)

                if (peakIdx != null && nadirIdx != null && abs(nadirIdx - peakIdx) >= 2) {
                    val bx0 = xFor(peakIdx)
                    val bx1 = xFor(nadirIdx)
                    val bracketY = padTop + 4.dp.toPx()
                    drawLine(
                        color = colors.muted.copy(alpha = 0.7f),
                        start = Offset(bx0, bracketY),
                        end = Offset(bx1, bracketY),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx())),
                    )
                }

                if (peakIdx != null && pts[peakIdx].tempF != null) {
                    val pOff = Offset(xFor(peakIdx), yTemp(pts[peakIdx].tempF!!))
                    drawCircle(color = colors.paper, radius = 4.8.dp.toPx(), center = pOff)
                    drawCircle(color = colors.bad, radius = 3.4.dp.toPx(), center = pOff)
                }
                if (nadirIdx != null) {
                    val nOff = Offset(xFor(nadirIdx), yHr(pts[nadirIdx].hrBpm))
                    drawCircle(color = colors.paper, radius = 4.8.dp.toPx(), center = nOff)
                    drawCircle(color = colors.deep, radius = 3.4.dp.toPx(), center = nOff)
                }

                // Active scrub crosshair & dual dots
                if (activeIdx != null) {
                    val sx = xFor(activeIdx)
                    drawLine(
                        color = colors.ink.copy(alpha = 0.65f),
                        start = Offset(sx, padTop),
                        end = Offset(sx, baseY),
                        strokeWidth = 1.dp.toPx(),
                    )
                    val hrDot = Offset(sx, yHr(pts[activeIdx].hrBpm))
                    drawCircle(color = colors.paper, radius = 4.5.dp.toPx(), center = hrDot)
                    drawCircle(color = colors.deep, radius = 3.dp.toPx(), center = hrDot)
                    pts[activeIdx].tempF?.let { tf ->
                        val tDot = Offset(sx, yTemp(tf))
                        drawCircle(color = colors.paper, radius = 4.5.dp.toPx(), center = tDot)
                        drawCircle(color = colors.bad, radius = 3.dp.toPx(), center = tDot)
                    }
                }
            }

            // Right axis: Skin Temp (°F)
            Column(
                modifier = Modifier
                    .width(34.dp)
                    .height(164.dp)
                    .padding(start = 3.dp, top = 6.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.Start,
            ) {
                LinksVisualTick("${fmt(tempHi, 1)}°", align = TextAlign.Start, color = colors.bad)
                LinksVisualTick("${fmt((tempLo + tempHi) / 2.0, 1)}°", align = TextAlign.Start, color = colors.bad)
                LinksVisualTick("${fmt(tempLo, 1)}°", align = TextAlign.Start, color = colors.bad)
            }
        }

        // X-axis clock bounds
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 30.dp, end = 34.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            LinksVisualTick(data.startLabel, align = TextAlign.Start)
            LinksVisualTick(pts[pts.size / 2].clockLabel, align = TextAlign.Center)
            LinksVisualTick(data.endLabel, align = TextAlign.End)
        }

        // Legend
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 30.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LinksVisualLegendDot(colors.deep, "HR bpm")
            LinksVisualLegendDot(colors.bad, "Temp °F")
            LinksVisualLegendDot(colors.good.copy(alpha = 0.45f), "coupling zone")
        }
    }
}

// ── Widget 13: Non-Linear Bedtime Sweet-Spot Arch ─────────────────────────────────────────────

@Composable
fun BedtimeSweetSpotCard(ctx: CardContext, modifier: Modifier = Modifier) {
    val data = remember(ctx.summary) { computeBedtimeSweetSpot(ctx.summary) }
    val allTimeSeries = remember(ctx.summary) {
        WidgetMetadataBatchC.buildInspectorSeries("links:bedtime_sweet_spot", ctx)
    }
    var metric by remember { mutableStateOf(SweetSpotMetric.HRV) }
    val activeModel = if (data.modelFor(metric).available) data.modelFor(metric) else data.hrv

    DomainCard(
        title = "Bedtime Sweet Spot",
        question = "Which 60 minute bedtime window brings your highest overnight recovery?",
        state = data.state,
        source = "Primary night start time (continuous across midnight), hrvMs, deepPct, and efficiency from summary.nights.",
        method = "Fits a smooth weighted curve (33 minute window) with middle 50% bands across your recorded bedtimes, then locates the 60 minute bedtime range with your highest average recovery.",
        citation = "Lavie 1986 · Nikbakhtian 2021",
        headline = activeModel.optimalWindowLabel,
        allTimeSeries = allTimeSeries,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Metric switcher chips
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (opt in SweetSpotMetric.entries) {
                    val optModel = data.modelFor(opt)
                    val active = opt == activeModel.metric
                    val enabled = optModel.available
                    Text(
                        text = opt.label,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(
                                when {
                                    active -> Obs.colors.ink
                                    enabled -> Obs.colors.paper
                                    else -> Obs.colors.rule.copy(alpha = 0.25f)
                                }
                            )
                            .border(
                                BorderStroke(1.dp, if (active) Obs.colors.ink else Obs.colors.rule),
                                RoundedCornerShape(5.dp),
                            )
                            .clickable(enabled = enabled) { metric = opt }
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                        color = when {
                            active -> Obs.colors.paper
                            enabled -> Obs.colors.ink2
                            else -> Obs.colors.muted.copy(alpha = 0.55f)
                        },
                    )
                }
            }

            BedtimeSweetSpotArchChart(activeModel)

            val unit = activeModel.metric.unit
            val latestStatus = when {
                activeModel.latestNight == null -> "-"
                activeModel.latestInSweetSpot -> "in band"
                else -> "outside"
            }
            StatRow(
                listOf(
                    "sweet avg" to (activeModel.sweetSpotMean?.let { "${it.roundToInt()} $unit" } ?: "-"),
                    "outside" to (activeModel.outsideMean?.let { "${it.roundToInt()} $unit" } ?: "-"),
                    "gain" to fmtSignedLinks(activeModel.gainVsOutside, 1, " $unit"),
                    "last night" to latestStatus,
                )
            )
            Text(
                text = "Tap any dot or bedtime slot on the curve to compare individual nights (n = ${activeModel.nightCount}).",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = Obs.colors.muted,
            )
        }
    }
}

@Composable
private fun BedtimeSweetSpotArchChart(
    model: BedtimeSweetSpotMetricModel,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val scatter = model.scatterPoints
    val arch = model.archPoints
    if (scatter.isEmpty() || arch.size < 2) return

    var selectedNightIdx by remember(model.metric, scatter.size) { mutableStateOf<Int?>(null) }

    val xLo = min(scatter.minOf { it.shiftedHour }, arch.first().shiftedHour) - 0.15
    val xHi = max(scatter.maxOf { it.shiftedHour }, arch.last().shiftedHour) + 0.15
    val xRange = max(xHi - xLo, 1.0)

    val allY = buildList {
        for (p in scatter) add(p.value)
        for (a in arch) {
            add(a.q25Y)
            add(a.q75Y)
            add(a.smoothedY)
        }
    }.filter { it.isFinite() }
    if (allY.isEmpty()) return

    val yLoRaw = allY.min()
    val yHiRaw = allY.max()
    val ySpan = max(yHiRaw - yLoRaw, 8.0)
    val yLo = max(0.0, yLoRaw - ySpan * 0.12)
    val yHi = yHiRaw + ySpan * 0.15
    val yRange = max(yHi - yLo, 1.0)
    val yMid = (yLo + yHi) / 2.0

    val activeNight = selectedNightIdx?.coerceIn(0, scatter.lastIndex)?.let { scatter[it] }
    val unit = model.metric.unit

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Monospace callout strip
        val calloutText = if (activeNight != null) {
            val inBand = model.optimalStartHour != null && model.optimalEndHour != null &&
                activeNight.shiftedHour >= model.optimalStartHour - 1e-6 &&
                activeNight.shiftedHour <= model.optimalEndHour + 1e-6
            val tag = if (inBand) "in sweet spot" else "outside band"
            "${activeNight.date.takeLast(5)} · ${activeNight.clockLabel} bed · ${activeNight.value.roundToInt()} $unit ($tag)"
        } else {
            val lastStr = model.latestNight?.let {
                "Last night ${it.clockLabel} (${it.value.roundToInt()} $unit)"
            } ?: "Sweet spot ${model.optimalWindowLabel ?: "-"}"
            "$lastStr · peak ${model.optimalWindowLabel ?: "-"}"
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
            if (selectedNightIdx != null) {
                Text(
                    text = "reset",
                    fontFamily = Obs.mono,
                    fontSize = 9.sp,
                    color = colors.link,
                    modifier = Modifier
                        .padding(start = 8.dp)
                        .clickable { selectedNightIdx = null },
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .width(34.dp)
                    .height(168.dp)
                    .padding(end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                LinksVisualTick("${yHi.roundToInt()}")
                LinksVisualTick("${yMid.roundToInt()}")
                LinksVisualTick("${yLo.roundToInt()}")
            }

            Canvas(
                modifier = Modifier
                    .weight(1f)
                    .height(168.dp)
                    .pointerInput(scatter, xLo, xRange, yLo, yRange) {
                        detectTapGestures { tap ->
                            val padX = 10.dp.toPx()
                            val padTop = 12.dp.toPx()
                            val padBot = 12.dp.toPx()
                            val plotW = max(1f, size.width.toFloat() - 2f * padX)
                            val plotH = max(1f, size.height.toFloat() - padTop - padBot)
                            var bestIdx = 0
                            var bestDist = Float.POSITIVE_INFINITY
                            for (i in scatter.indices) {
                                val p = scatter[i]
                                val px = padX + ((p.shiftedHour - xLo) / xRange).toFloat().coerceIn(0f, 1f) * plotW
                                val py = padTop + (1f - ((p.value - yLo) / yRange).toFloat().coerceIn(0f, 1f)) * plotH
                                val dist = hypot(tap.x - px, tap.y - py)
                                if (dist < bestDist) {
                                    bestDist = dist
                                    bestIdx = i
                                }
                            }
                            selectedNightIdx = bestIdx
                        }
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

                fun xFor(h: Double): Float {
                    if (!h.isFinite()) return padX
                    val norm = ((h - xLo) / xRange).toFloat().coerceIn(0f, 1f)
                    return padX + norm * plotW
                }

                fun yFor(v: Double): Float {
                    if (!v.isFinite()) return baseY
                    val norm = ((v - yLo) / yRange).toFloat().coerceIn(0f, 1f)
                    return padTop + (1f - norm) * plotH
                }

                // Horizontal guide grid
                for (f in listOf(0f, 0.5f, 1f)) {
                    val gy = padTop + plotH * f
                    drawLine(
                        color = colors.rule.copy(alpha = 0.45f),
                        start = Offset(padX, gy),
                        end = Offset(padX + plotW, gy),
                        strokeWidth = 0.65.dp.toPx(),
                    )
                }

                // Glowing 60-minute sweet-spot vertical highlight band
                if (model.optimalStartHour != null && model.optimalEndHour != null) {
                    val sx0 = xFor(model.optimalStartHour)
                    val sx1 = xFor(model.optimalEndHour)
                    val bandW = max(2f, sx1 - sx0)
                    drawRect(
                        color = colors.good.copy(alpha = 0.16f),
                        topLeft = Offset(sx0, padTop),
                        size = Size(bandW, plotH),
                    )
                    drawLine(
                        color = colors.good.copy(alpha = 0.50f),
                        start = Offset(sx0, padTop),
                        end = Offset(sx0, baseY),
                        strokeWidth = 1.dp.toPx(),
                    )
                    drawLine(
                        color = colors.good.copy(alpha = 0.50f),
                        start = Offset(sx1, padTop),
                        end = Offset(sx1, baseY),
                        strokeWidth = 1.dp.toPx(),
                    )
                }

                // Weighted IQR ribbon around smoothed kernel arch
                val iqrPath = Path().apply {
                    moveTo(xFor(arch[0].shiftedHour), yFor(arch[0].q75Y))
                    for (i in 1 until arch.size) {
                        lineTo(xFor(arch[i].shiftedHour), yFor(arch[i].q75Y))
                    }
                    for (i in arch.lastIndex downTo 0) {
                        lineTo(xFor(arch[i].shiftedHour), yFor(arch[i].q25Y))
                    }
                    close()
                }
                drawPath(iqrPath, color = colors.light.copy(alpha = 0.20f))

                // Individual historical night scatter dots
                for (i in scatter.indices) {
                    val p = scatter[i]
                    if (p.isLatest) continue
                    val ptOff = Offset(xFor(p.shiftedHour), yFor(p.value))
                    drawCircle(
                        color = colors.chart.copy(alpha = 0.55f),
                        radius = 3.dp.toPx(),
                        center = ptOff,
                    )
                }

                // Smooth Gaussian kernel arch line
                val archOffsets = arch.map { Offset(xFor(it.shiftedHour), yFor(it.smoothedY)) }
                drawPath(
                    path = monotonePath(archOffsets),
                    color = colors.ink,
                    style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )

                // Latest night vertical dashed pin + ringed dot
                model.latestNight?.let { latest ->
                    val lx = xFor(latest.shiftedHour)
                    val ly = yFor(latest.value)
                    val latestColor = if (model.latestInSweetSpot) colors.good else colors.bad
                    drawLine(
                        color = latestColor.copy(alpha = 0.55f),
                        start = Offset(lx, padTop),
                        end = Offset(lx, baseY),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
                    )
                    drawCircle(color = colors.paper, radius = 5.2.dp.toPx(), center = Offset(lx, ly))
                    drawCircle(color = latestColor, radius = 3.6.dp.toPx(), center = Offset(lx, ly))
                }

                // Tapped night highlight ring
                activeNight?.let { sel ->
                    val sx = xFor(sel.shiftedHour)
                    val sy = yFor(sel.value)
                    drawCircle(color = colors.ink.copy(alpha = 0.20f), radius = 8.dp.toPx(), center = Offset(sx, sy))
                    drawCircle(color = colors.paper, radius = 4.8.dp.toPx(), center = Offset(sx, sy))
                    drawCircle(color = colors.ink, radius = 3.2.dp.toPx(), center = Offset(sx, sy))
                }
            }
        }

        // X-axis bedtime labels
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 34.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val midH = (xLo + xHi) / 2.0
            LinksVisualTick(formatClockHour(wrapClockHour(xLo)), align = TextAlign.Start)
            LinksVisualTick(formatClockHour(wrapClockHour(midH)), align = TextAlign.Center)
            LinksVisualTick(formatClockHour(wrapClockHour(xHi)), align = TextAlign.End)
        }

        // Legend
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 34.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LinksVisualLegendDot(colors.good.copy(alpha = 0.55f), "60m sweet spot")
            LinksVisualLegendDot(colors.light.copy(alpha = 0.55f), "IQR band")
            LinksVisualLegendDot(if (model.latestInSweetSpot) colors.good else colors.bad, "last night")
        }
    }
}

@Composable
private fun LinksVisualTick(
    text: String,
    modifier: Modifier = Modifier,
    align: TextAlign = TextAlign.End,
    color: Color = Obs.colors.muted,
) {
    Text(
        text = text,
        modifier = modifier,
        fontFamily = Obs.mono,
        fontSize = 9.sp,
        color = color,
        textAlign = align,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun LinksVisualLegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(7.dp).background(color, CircleShape))
        Text(label, fontFamily = Obs.mono, fontSize = 9.sp, color = Obs.colors.ink2, maxLines = 1)
    }
}
