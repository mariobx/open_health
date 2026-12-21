package md.thomas.openoura.cards.recovery

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DomainCard
import md.thomas.openoura.cards.core.DomainCardEntry
import md.thomas.openoura.cards.core.StatRow
import md.thomas.openoura.cards.core.WidgetMetadataBatchA
import md.thomas.openoura.data.Units
import md.thomas.openoura.ui.EmptyNote
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsColors
import md.thomas.openoura.ui.monotonePath
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Builds the 3 Recovery visual graph cards (`biometric_radar`, `daytime_restorative_ribbon`,
 * and `training_quadrant_trail`), computing each pure JVM engine lazily when composed.
 */
fun buildExtraRecoveryCards(ctx: CardContext): List<DomainCardEntry> = listOf(
    DomainCardEntry(key = "biometric_radar", section = "Readiness") {
        val radar = remember(ctx.summary) { computeBiometricRadar(ctx.summary) }
        val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("recovery:biometric_radar", ctx) }
        DomainCard(
            title = "Biometric Balance",
            question = "Which daily recovery pillars are strong today, and which spoke is pulling you down?",
            state = radar.state,
            source = "summary.nights (in_bed_h, hrv_ms, rhr, skin_temp, efficiency) and summary.activity_daily (steps or active_kcal)",
            method = "Compares each recovery pillar from your latest night against your prior 28 day personal median and spread. The dashed middle ring marks your personal baseline at 50%; outward points sit stronger than baseline and inward points sit below it. Tap any spoke to inspect its exact offset.",
            citation = "Plews 2013 · Kellmann 2018",
            headline = radar.balanceScorePct?.let { "${it.roundToInt()}% balanced" },
            allTimeSeries = inspector,
        ) {
            BiometricRadarCardBody(radar = radar)
        }
    },

    DomainCardEntry(key = "daytime_restorative_ribbon", section = "Balance") {
        val zone = remember { ZoneId.systemDefault() }
        val ribbon = remember(ctx.events, ctx.hourlyHrRaw, ctx.summary, ctx.telemetry, ctx.nowUnix, zone) {
            computeDaytimeRestorativeRibbon(ctx, zone)
        }
        val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("recovery:daytime_restorative_ribbon", ctx) }
        DomainCard(
            title = "Daytime Restorative State",
            question = "When were you quietly recharging today versus physically active or sitting under tension?",
            state = ribbon.state,
            source = "Raw ring events (tags 128 and 96 pulse and beat intervals, tag 70 finger temperature, tags 80 and 71 movement) with hourly HR and activity profile fallbacks",
            method = "Groups waking readings into 15 minute slices and separates normal exercise heart rate from sitting heart rate elevation, drops in local HRV, and fingertip cooling. Active movement (2.2 MET or higher) stays in the Engaged band so workouts do not trigger false stress alerts.",
            citation = "Verkuil 2016 · Kistler 1998 · Shaffer & Ginsberg 2017",
            headline = "${formatMinutesCompact(ribbon.restoredMin)} restored",
            allTimeSeries = inspector,
        ) {
            DaytimeRestorativeCardBody(ribbon = ribbon)
        }
    },

    DomainCardEntry(key = "training_quadrant_trail", section = "Balance") {
        val trail = remember(ctx.summary) { computeTrainingQuadrantTrail(ctx.summary) }
        val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("recovery:training_quadrant_trail", ctx) }
        DomainCard(
            title = "Training Zone Trail",
            question = "How have your 3 day workload and overnight recovery traveled together over the last two weeks?",
            state = trail.state,
            source = "summary.activity_daily or activity_profile paired with primary summary.nights (hrv_ms, rhr)",
            method = "Plots your 3 day rolling physical load on the horizontal axis against your overnight recovery (combined log HRV and inverted resting HR) on the vertical axis, both scaled against your prior 28 day baseline. The comet trail links up to 14 recent days toward today's dot.",
            citation = "Impellizzeri 2019 · Kellmann 2018",
            headline = trail.latestZone?.label,
            allTimeSeries = inspector,
        ) {
            TrainingQuadrantCardBody(result = trail)
        }
    },
)

// ── Widget 1: 6-Axis Biometric Balance Radar ────────────────────────────────────────────────

@Composable
private fun BiometricRadarCardBody(radar: BiometricRadarResult) {
    val colors = Obs.colors
    if (radar.axes.size < 3) {
        EmptyNote("Waiting for at least 3 recovery pillars with baseline history.")
        return
    }

    var selectedIdx by remember(radar.latestDate, radar.axes.size) {
        val defaultIdx = radar.limitingAxis?.let { lim -> radar.axes.indexOfFirst { it.kind == lim.kind } } ?: 0
        mutableIntStateOf(defaultIdx.coerceIn(0, radar.axes.lastIndex))
    }
    val selectedAxis = radar.axes.getOrNull(selectedIdx) ?: radar.axes.first()

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        VisualCalloutStrip(
            text = selectedAxis.detailText,
            accent = radarTierColor(selectedAxis.tier, colors),
        )

        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            BiometricRadarCanvas(
                axes = radar.axes,
                strainAlert = radar.strainAlert,
                selectedIdx = selectedIdx,
                onSelect = { selectedIdx = it },
            )
        }

        StatRow(
            items = listOf(
                "balance" to (radar.balanceScorePct?.let { "${it.roundToInt()}%" } ?: "n/a"),
                "strongest" to (radar.strongestAxis?.kind?.shortLabel ?: "n/a"),
                "limiting" to (radar.limitingAxis?.kind?.shortLabel ?: "n/a"),
                "nights" to "${radar.validNights}",
            )
        )
    }
}

@Composable
private fun BiometricRadarCanvas(
    axes: List<BiometricRadarAxis>,
    strainAlert: Boolean,
    selectedIdx: Int,
    onSelect: (Int) -> Unit,
) {
    val colors = Obs.colors
    val textMeasurer = rememberTextMeasurer()
    var canvasPx by remember { mutableStateOf(Size.Zero) }
    val count = axes.size
    if (count < 3) return

    val labelStyle = TextStyle(
        fontFamily = Obs.mono,
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium,
    )

    Canvas(
        modifier = Modifier
            .size(252.dp)
            .onSizeChanged { canvasPx = Size(it.width.toFloat(), it.height.toFloat()) }
            .pointerInput(axes, canvasPx) {
                detectTapGestures(onTap = { tap ->
                    if (canvasPx.width <= 1f || canvasPx.height <= 1f) return@detectTapGestures
                    val cx = canvasPx.width / 2f
                    val cy = canvasPx.height / 2f
                    val maxR = max(1f, min(cx, cy) - 34.dp.toPx())
                    var bestIdx = -1
                    var bestDist = Float.MAX_VALUE
                    for (i in axes.indices) {
                        val angle = (-PI / 2.0) + (2.0 * PI * i / count.toDouble())
                        val rVertex = (axes[i].radial.coerceIn(0.08, 0.98) * maxR).toFloat()
                        val vx = cx + (rVertex * cos(angle)).toFloat()
                        val vy = cy + (rVertex * sin(angle)).toFloat()
                        val lx = cx + ((maxR + 18.dp.toPx()) * cos(angle)).toFloat()
                        val ly = cy + ((maxR + 18.dp.toPx()) * sin(angle)).toFloat()
                        val d = min(hypot(tap.x - vx, tap.y - vy), hypot(tap.x - lx, tap.y - ly))
                        if (d < bestDist) {
                            bestDist = d
                            bestIdx = i
                        }
                    }
                    if (bestIdx >= 0 && bestDist <= 56.dp.toPx()) {
                        onSelect(bestIdx)
                    }
                })
            },
    ) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val maxR = max(1f, min(cx, cy) - 34.dp.toPx())

        fun pointAt(index: Int, radiusFrac: Float): Offset {
            val angle = (-PI / 2.0) + (2.0 * PI * index / count.toDouble())
            val r = (radiusFrac.coerceIn(0f, 1.4f)) * maxR
            return Offset(
                x = cx + (r * cos(angle)).toFloat(),
                y = cy + (r * sin(angle)).toFloat(),
            )
        }

        // Concentric guide polygons (25%, 50% personal baseline, 75%, 100%)
        val rings = listOf(0.25f, 0.50f, 0.75f, 1.00f)
        val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))
        for (ringFrac in rings) {
            val poly = Path()
            for (i in 0 until count) {
                val pt = pointAt(i, ringFrac)
                if (i == 0) poly.moveTo(pt.x, pt.y) else poly.lineTo(pt.x, pt.y)
            }
            poly.close()
            val isBaseline = abs(ringFrac - 0.50f) < 0.01f
            drawPath(
                path = poly,
                color = if (isBaseline) colors.ink2.copy(alpha = 0.65f) else colors.rule,
                style = Stroke(
                    width = if (isBaseline) 1.25.dp.toPx() else 0.85.dp.toPx(),
                    pathEffect = if (isBaseline) dash else null,
                ),
            )
        }

        // Radial spokes
        for (i in 0 until count) {
            val outer = pointAt(i, 1.0f)
            val isSelected = i == selectedIdx
            drawLine(
                color = if (isSelected) colors.ink2.copy(alpha = 0.55f) else colors.rule.copy(alpha = 0.8f),
                start = Offset(cx, cy),
                end = outer,
                strokeWidth = if (isSelected) 1.25.dp.toPx() else 0.75.dp.toPx(),
            )
        }

        // Data polygon fill + crisp ink outline
        val dataPath = Path()
        val vertices = ArrayList<Offset>(count)
        for (i in axes.indices) {
            val frac = axes[i].radial.toFloat().takeIf { it.isFinite() }?.coerceIn(0.08f, 0.98f) ?: 0.50f
            val pt = pointAt(i, frac)
            vertices.add(pt)
            if (i == 0) dataPath.moveTo(pt.x, pt.y) else dataPath.lineTo(pt.x, pt.y)
        }
        dataPath.close()

        val fillTone = if (strainAlert) colors.bad else colors.good
        drawPath(path = dataPath, color = fillTone.copy(alpha = 0.20f))
        drawPath(
            path = dataPath,
            color = colors.ink,
            style = Stroke(width = 2.dp.toPx(), join = StrokeJoin.Round),
        )

        // Vertices and outer spoke labels
        for (i in axes.indices) {
            val axis = axes[i]
            val pt = vertices[i]
            val tone = radarTierColor(axis.tier, colors)
            val isSelected = i == selectedIdx

            if (isSelected) {
                drawCircle(color = tone.copy(alpha = 0.25f), radius = 10.dp.toPx(), center = pt)
            }
            drawCircle(color = colors.paper, radius = if (isSelected) 6.5.dp.toPx() else 5.5.dp.toPx(), center = pt)
            drawCircle(color = tone, radius = if (isSelected) 4.8.dp.toPx() else 4.0.dp.toPx(), center = pt)

            val labelPt = pointAt(i, 1.24f)
            val measured = textMeasurer.measure(
                text = axis.kind.shortLabel,
                style = labelStyle.copy(
                    color = if (isSelected) colors.ink else colors.ink2,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                ),
            )
            val tx = (labelPt.x - measured.size.width / 2f).coerceIn(0f, max(0f, size.width - measured.size.width))
            val ty = (labelPt.y - measured.size.height / 2f).coerceIn(0f, max(0f, size.height - measured.size.height))
            drawText(measured, topLeft = Offset(tx, ty))
        }

        drawCircle(color = colors.muted.copy(alpha = 0.5f), radius = 2.dp.toPx(), center = Offset(cx, cy))
    }
}

private fun radarTierColor(tier: RadarAxisTier, colors: ObsColors): Color = when (tier) {
    RadarAxisTier.STRONG -> colors.good
    RadarAxisTier.STEADY -> colors.chart
    RadarAxisTier.WATCH -> colors.bad
    RadarAxisTier.LOW -> colors.alert
}

// ── Widget 2: Daytime Restorative State Ribbon ──────────────────────────────────────────────

@Composable
private fun DaytimeRestorativeCardBody(ribbon: DaytimeRestorativeResult) {
    val colors = Obs.colors
    val buckets = ribbon.buckets
    if (buckets.isEmpty()) {
        EmptyNote("Waiting for daytime wear intervals.")
        return
    }

    var selectedIdx by remember(ribbon.targetDate, buckets.size) {
        mutableIntStateOf(buckets.lastIndex)
    }
    val safeIdx = selectedIdx.coerceIn(0, buckets.lastIndex)
    val selected = buckets[safeIdx]

    val calloutParts = buildList {
        add(selected.timeLabel)
        add(selected.zone.label)
        add("${selected.hrBpm.roundToInt()} bpm")
        selected.rmssdMs?.let { add("${it.roundToInt()} ms") }
        selected.met?.let { add("${"%.1f".format(it)} MET") }
        selected.tempC?.let { add(Units.fmtTempF(it, 1)) }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        VisualCalloutStrip(
            text = calloutParts.joinToString(" · "),
            accent = restorativeZoneColor(selected.zone, colors),
        )

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(50.dp)
                    .height(160.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                ZoneAxisLabel("High", colors.alert)
                ZoneAxisLabel("Engaged", colors.wake)
                ZoneAxisLabel("Relaxed", colors.light)
                ZoneAxisLabel("Restored", colors.good)
            }

            RestorativeRiverCanvas(
                buckets = buckets,
                selectedIdx = safeIdx,
                onSelect = { selectedIdx = it },
                modifier = Modifier
                    .weight(1f)
                    .height(160.dp),
            )
        }

        // X-axis clock ticks + daytime average HR readout aligned under plot
        val startHour = buckets.first().startHour
        val endHour = max(startHour + 1.0, buckets.last().startHour)
        val avgDayHr = buckets.map { it.hrBpm }.average()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 50.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            AxisMonoLabel(formatDecimalHourHm(startHour))
            AxisMonoLabel(if (avgDayHr.isFinite()) "Avg ${avgDayHr.roundToInt()} bpm" else formatDecimalHourHm((startHour + endHour) / 2.0))
            AxisMonoLabel(formatDecimalHourHm(endHour))
        }

        // 4-segment proportional duration strip
        val totalMin = max(1, ribbon.totalObservedMin)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(colors.rule.copy(alpha = 0.45f)),
        ) {
            val shares = listOf(
                ribbon.restoredMin to colors.good,
                ribbon.relaxedMin to colors.light,
                ribbon.engagedMin to colors.wake,
                ribbon.highLoadMin to colors.alert,
            )
            for ((mins, tint) in shares) {
                if (mins > 0) {
                    Box(
                        modifier = Modifier
                            .weight(mins.toFloat() / totalMin.toFloat())
                            .fillMaxHeight()
                            .background(tint),
                    )
                }
            }
        }

        StatRow(
            items = listOf(
                "restored" to formatMinutesCompact(ribbon.restoredMin),
                "relaxed" to formatMinutesCompact(ribbon.relaxedMin),
                "engaged" to formatMinutesCompact(ribbon.engagedMin),
                "high load" to formatMinutesCompact(ribbon.highLoadMin),
            )
        )
    }
}

@Composable
private fun RestorativeRiverCanvas(
    buckets: List<RestorativeBucket>,
    selectedIdx: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    var canvasWidthPx by remember { mutableStateOf(1f) }
    val minHour = buckets.first().startHour
    val maxHour = max(minHour + 0.5, buckets.last().startHour)
    val spanH = max(0.5, maxHour - minHour)

    fun indexForX(x: Float): Int {
        val pad = 8f
        val usable = max(1f, canvasWidthPx - pad * 2f)
        val frac = ((x - pad) / usable).coerceIn(0f, 1f)
        val targetH = minHour + frac * spanH
        var best = 0
        var bestDist = Double.MAX_VALUE
        for (i in buckets.indices) {
            val d = abs(buckets[i].startHour - targetH)
            if (d < bestDist) {
                bestDist = d
                best = i
            }
        }
        return best
    }

    Canvas(
        modifier = modifier
            .onSizeChanged { canvasWidthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(buckets, canvasWidthPx) {
                detectTapGestures(onTap = { off -> onSelect(indexForX(off.x)) })
            }
            .pointerInput(buckets, canvasWidthPx) {
                detectHorizontalDragGestures(
                    onDragStart = { off -> onSelect(indexForX(off.x)) },
                    onHorizontalDrag = { change, _ -> onSelect(indexForX(change.position.x)) },
                )
            },
    ) {
        val corner = CornerRadius(6.dp.toPx(), 6.dp.toPx())
        drawRoundRect(color = colors.paper, topLeft = Offset.Zero, size = size, cornerRadius = corner)

        val padX = 8.dp.toPx()
        val padY = 6.dp.toPx()
        val plotW = max(1f, size.width - padX * 2f)
        val plotH = max(1f, size.height - padY * 2f)

        fun xOf(hour: Double): Float {
            if (!hour.isFinite()) return padX
            return padX + (((hour - minHour) / spanH).coerceIn(0.0, 1.0) * plotW).toFloat()
        }

        fun yOf(score: Double): Float {
            if (!score.isFinite()) return padY + plotH * 0.5f
            val norm = (score / 100.0).coerceIn(0.0, 1.0)
            return padY + ((1.0 - norm) * plotH).toFloat()
        }

        // Four softly tinted horizontal arousal bands (0..28, 28..50, 50..74, 74..100)
        val bands = listOf(
            Triple(74.0, 100.0, colors.alert.copy(alpha = 0.13f)),
            Triple(50.0, 74.0, colors.wake.copy(alpha = 0.12f)),
            Triple(28.0, 50.0, colors.light.copy(alpha = 0.10f)),
            Triple(0.0, 28.0, colors.good.copy(alpha = 0.14f)),
        )
        for ((lo, hi, bandColor) in bands) {
            val yTop = yOf(hi)
            val yBot = yOf(lo)
            drawRect(
                color = bandColor,
                topLeft = Offset(0f, yTop),
                size = Size(size.width, max(1f, yBot - yTop)),
            )
        }

        // Subtle boundary hairlines at 28, 50, 74 + dashed daytime average arousal line
        for (level in listOf(28.0, 50.0, 74.0)) {
            val y = yOf(level)
            drawLine(
                color = colors.rule.copy(alpha = 0.7f),
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = 0.65.dp.toPx(),
            )
        }
        if (buckets.size >= 2) {
            val avgScore = buckets.map { it.arousalScore }.average()
            if (avgScore.isFinite()) {
                val ya = yOf(avgScore)
                drawLine(
                    color = colors.ink2.copy(alpha = 0.55f),
                    start = Offset(padX, ya),
                    end = Offset(padX + plotW, ya),
                    strokeWidth = 0.9.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())),
                )
            }
        }

        // Split into contiguous runs when gap exceeds 1.5h (preserves off-finger gaps honestly)
        val runs = ArrayList<List<RestorativeBucket>>()
        var currRun = ArrayList<RestorativeBucket>()
        for (b in buckets) {
            val prev = currRun.lastOrNull()
            val maxGapH = if (b.durationMin >= 60) 2.1 else 0.85
            if (prev != null && (b.startHour - prev.startHour) > maxGapH) {
                runs.add(currRun)
                currRun = ArrayList()
            }
            currRun.add(b)
        }
        if (currRun.isNotEmpty()) runs.add(currRun)

        val baselineY = padY + plotH
        for (run in runs) {
            if (run.size == 1) {
                val b = run.first()
                val pt = Offset(xOf(b.startHour), yOf(b.arousalScore))
                drawCircle(color = restorativeZoneColor(b.zone, colors), radius = 3.5.dp.toPx(), center = pt)
                continue
            }

            // Per-segment soft gradient area fill colored by active zone
            for (i in 0 until run.lastIndex) {
                val a = run[i]
                val b = run[i + 1]
                val pa = Offset(xOf(a.startHour), yOf(a.arousalScore))
                val pb = Offset(xOf(b.startHour), yOf(b.arousalScore))
                val segColor = restorativeZoneColor(
                    if (a.arousalScore >= b.arousalScore) a.zone else b.zone,
                    colors,
                )
                val segFill = Path().apply {
                    moveTo(pa.x, pa.y)
                    lineTo(pb.x, pb.y)
                    lineTo(pb.x, baselineY)
                    lineTo(pa.x, baselineY)
                    close()
                }
                drawPath(
                    path = segFill,
                    brush = Brush.verticalGradient(
                        colors = listOf(segColor.copy(alpha = 0.34f), segColor.copy(alpha = 0.04f)),
                        startY = min(pa.y, pb.y),
                        endY = baselineY,
                    ),
                )
            }

            // Smooth monotone curve across the run
            val pts = run.map { Offset(xOf(it.startHour), yOf(it.arousalScore)) }
            val curve = monotonePath(pts)
            drawPath(
                path = curve,
                color = colors.ink,
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }

        // Scrub crosshair + highlighted dot
        val sel = buckets[selectedIdx.coerceIn(0, buckets.lastIndex)]
        val sx = xOf(sel.startHour)
        val sy = yOf(sel.arousalScore)
        val selTone = restorativeZoneColor(sel.zone, colors)
        drawLine(
            color = colors.ink.copy(alpha = 0.55f),
            start = Offset(sx, padY),
            end = Offset(sx, baselineY),
            strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())),
        )
        drawCircle(color = selTone.copy(alpha = 0.28f), radius = 8.5.dp.toPx(), center = Offset(sx, sy))
        drawCircle(color = colors.paper, radius = 5.dp.toPx(), center = Offset(sx, sy))
        drawCircle(color = selTone, radius = 3.5.dp.toPx(), center = Offset(sx, sy))

        // Crisp border frame
        drawRoundRect(
            color = colors.rule.copy(alpha = 0.7f),
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = corner,
            style = Stroke(width = 0.75.dp.toPx()),
        )
    }
}

private fun restorativeZoneColor(zone: RestorativeZone, colors: ObsColors): Color = when (zone) {
    RestorativeZone.RESTORED -> colors.good
    RestorativeZone.RELAXED -> colors.light
    RestorativeZone.ENGAGED -> colors.wake
    RestorativeZone.HIGH_LOAD -> colors.alert
}

// ── Widget 3: 2D Training Zone Quadrant Map + 14-Day Comet Trail ────────────────────────────

@Composable
private fun TrainingQuadrantCardBody(result: TrainingQuadrantResult) {
    val colors = Obs.colors
    val trail = result.trail
    if (trail.isEmpty()) {
        EmptyNote("Waiting for paired load and recovery days.")
        return
    }

    var selectedIdx by remember(trail.last().date, trail.size) {
        mutableIntStateOf(trail.lastIndex)
    }
    val safeIdx = selectedIdx.coerceIn(0, trail.lastIndex)
    val sel = trail[safeIdx]

    val mmDd = if (sel.date.length >= 10) sel.date.substring(5) else sel.date
    val callout = "$mmDd · ${sel.zone.label} · Load ${"%+.1f".format(sel.strainZ)} SD · Rec ${"%+.1f".format(sel.recoveryZ)} SD"

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        VisualCalloutStrip(
            text = callout,
            accent = trainingZoneColor(sel.zone, colors),
        )

        result.latestZone?.let { latest ->
            Text(
                text = latest.guidance,
                fontFamily = Obs.prose,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = colors.ink2,
            )
        }

        TrainingQuadrantCanvas(
            trail = trail,
            selectedIdx = safeIdx,
            onSelect = { selectedIdx = it },
        )

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            AxisMonoLabel("lower load (-2.5 SD)")
            AxisMonoLabel("3 day load")
            AxisMonoLabel("higher load (+2.5 SD)")
        }

        val driftText = if (result.driftStrain7d != null && result.driftRecovery7d != null) {
            "L${"%+.1f".format(result.driftStrain7d)} R${"%+.1f".format(result.driftRecovery7d)}"
        } else {
            "n/a"
        }

        StatRow(
            items = listOf(
                "load z" to "%+.1f SD".format(trail.last().strainZ),
                "recov z" to "%+.1f SD".format(trail.last().recoveryZ),
                "7d drift" to driftText,
                "primed/build" to "${result.primedDays + result.buildDays}/${trail.size}d",
            )
        )
    }
}

@Composable
private fun TrainingQuadrantCanvas(
    trail: List<TrainingTrailPoint>,
    selectedIdx: Int,
    onSelect: (Int) -> Unit,
) {
    val colors = Obs.colors
    val textMeasurer = rememberTextMeasurer()
    var canvasPx by remember { mutableStateOf(Size.Zero) }

    val badgeStyle = TextStyle(
        fontFamily = Obs.mono,
        fontSize = 9.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.6.sp,
    )

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(216.dp)
            .onSizeChanged { canvasPx = Size(it.width.toFloat(), it.height.toFloat()) }
            .pointerInput(trail, canvasPx) {
                detectTapGestures(onTap = { tap ->
                    if (canvasPx.width <= 1f || canvasPx.height <= 1f) return@detectTapGestures
                    val pad = 12.dp.toPx()
                    val plotW = max(1f, canvasPx.width - pad * 2f)
                    val plotH = max(1f, canvasPx.height - pad * 2f)
                    var bestIdx = -1
                    var bestDist = Float.MAX_VALUE
                    for (i in trail.indices) {
                        val pt = trail[i]
                        val px = pad + (((pt.strainZ + 2.5) / 5.0).coerceIn(0.0, 1.0) * plotW).toFloat()
                        val py = pad + ((1.0 - ((pt.recoveryZ + 2.5) / 5.0).coerceIn(0.0, 1.0)) * plotH).toFloat()
                        val d = hypot(tap.x - px, tap.y - py)
                        if (d < bestDist) {
                            bestDist = d
                            bestIdx = i
                        }
                    }
                    if (bestIdx >= 0 && bestDist <= 42.dp.toPx()) {
                        onSelect(bestIdx)
                    }
                })
            },
    ) {
        val corner = CornerRadius(6.dp.toPx(), 6.dp.toPx())
        drawRoundRect(color = colors.paper, topLeft = Offset.Zero, size = size, cornerRadius = corner)

        val pad = 12.dp.toPx()
        val plotW = max(1f, size.width - pad * 2f)
        val plotH = max(1f, size.height - pad * 2f)
        val midX = pad + plotW / 2f
        val midY = pad + plotH / 2f

        // 4 softly tinted quadrants
        drawRect(colors.good.copy(alpha = 0.10f), Offset(0f, 0f), Size(midX, midY))
        drawRect(colors.light.copy(alpha = 0.12f), Offset(midX, 0f), Size(size.width - midX, midY))
        drawRect(colors.wake.copy(alpha = 0.10f), Offset(0f, midY), Size(midX, size.height - midY))
        drawRect(colors.alert.copy(alpha = 0.12f), Offset(midX, midY), Size(size.width - midX, size.height - midY))

        // Center zero crosshairs
        drawLine(colors.rule, Offset(midX, 0f), Offset(midX, size.height), strokeWidth = 1.dp.toPx())
        drawLine(colors.rule, Offset(0f, midY), Offset(size.width, midY), strokeWidth = 1.dp.toPx())

        // Corner quadrant badges
        val badgePad = 8.dp.toPx()
        val primedTxt = textMeasurer.measure("PRIMED", badgeStyle.copy(color = colors.good))
        drawText(primedTxt, topLeft = Offset(badgePad, badgePad))

        val buildTxt = textMeasurer.measure("BUILD", badgeStyle.copy(color = colors.deep))
        drawText(buildTxt, topLeft = Offset(max(0f, size.width - buildTxt.size.width - badgePad), badgePad))

        val recTxt = textMeasurer.measure("RECOVER", badgeStyle.copy(color = colors.wake))
        drawText(recTxt, topLeft = Offset(badgePad, max(0f, size.height - recTxt.size.height - badgePad)))

        val overTxt = textMeasurer.measure("OVERREACH", badgeStyle.copy(color = colors.alert))
        drawText(
            overTxt,
            topLeft = Offset(
                max(0f, size.width - overTxt.size.width - badgePad),
                max(0f, size.height - overTxt.size.height - badgePad),
            ),
        )

        fun pointOf(pt: TrainingTrailPoint): Offset {
            val sx = if (pt.strainZ.isFinite()) pt.strainZ else 0.0
            val ry = if (pt.recoveryZ.isFinite()) pt.recoveryZ else 0.0
            return Offset(
                x = pad + (((sx + 2.5) / 5.0).coerceIn(0.0, 1.0) * plotW).toFloat(),
                y = pad + ((1.0 - ((ry + 2.5) / 5.0).coerceIn(0.0, 1.0)) * plotH).toFloat(),
            )
        }

        val coords = trail.map(::pointOf)
        val n = coords.size

        // Progressive comet trail segments (faint & thin oldest -> crisp & bold newest)
        if (n >= 2) {
            for (i in 0 until n - 1) {
                val prog = (i + 1).toFloat() / (n - 1).toFloat()
                val alpha = 0.16f + 0.76f * prog
                val widthPx = (1.0f + 1.4f * prog).dp.toPx()
                val p1 = coords[i]
                val p2 = coords[i + 1]
                drawLine(
                    color = colors.ink.copy(alpha = alpha),
                    start = p1,
                    end = p2,
                    strokeWidth = widthPx,
                    cap = StrokeCap.Round,
                )

                // Directional arrowhead on the most recent 3 segments
                if (i >= n - 4) {
                    val dx = p2.x - p1.x
                    val dy = p2.y - p1.y
                    val len = hypot(dx, dy)
                    if (len >= 12.dp.toPx()) {
                        val angle = atan2(dy.toDouble(), dx.toDouble())
                        val tipOffset = if (i == n - 2) 8.dp.toPx() else 4.dp.toPx()
                        val tip = Offset(
                            p2.x - (tipOffset * cos(angle)).toFloat(),
                            p2.y - (tipOffset * sin(angle)).toFloat(),
                        )
                        val wing = 5.dp.toPx()
                        val leftWing = Offset(
                            tip.x - (wing * cos(angle - 0.55)).toFloat(),
                            tip.y - (wing * sin(angle - 0.55)).toFloat(),
                        )
                        val rightWing = Offset(
                            tip.x - (wing * cos(angle + 0.55)).toFloat(),
                            tip.y - (wing * sin(angle + 0.55)).toFloat(),
                        )
                        drawLine(colors.ink.copy(alpha = alpha), tip, leftWing, strokeWidth = 1.4.dp.toPx(), cap = StrokeCap.Round)
                        drawLine(colors.ink.copy(alpha = alpha), tip, rightWing, strokeWidth = 1.4.dp.toPx(), cap = StrokeCap.Round)
                    }
                }
            }
        }

        // Older trail dots
        for (i in 0 until max(0, n - 1)) {
            val prog = if (n > 1) i.toFloat() / (n - 1).toFloat() else 1f
            val pt = coords[i]
            val tone = trainingZoneColor(trail[i].zone, colors)
            val isSel = i == selectedIdx
            if (isSel) {
                drawCircle(color = colors.ink.copy(alpha = 0.20f), radius = 8.dp.toPx(), center = pt)
                drawCircle(color = colors.paper, radius = 5.dp.toPx(), center = pt)
                drawCircle(color = tone, radius = 3.5.dp.toPx(), center = pt)
            } else {
                drawCircle(
                    color = tone.copy(alpha = 0.28f + 0.55f * prog),
                    radius = (2.2f + 1.0f * prog).dp.toPx(),
                    center = pt,
                )
            }
        }

        // Glowing Today target dot
        val todayPt = coords.last()
        val todayTone = trainingZoneColor(trail.last().zone, colors)
        drawCircle(color = todayTone.copy(alpha = 0.24f), radius = 10.dp.toPx(), center = todayPt)
        drawCircle(color = colors.paper, radius = 5.5.dp.toPx(), center = todayPt)
        drawCircle(color = todayTone, radius = 3.8.dp.toPx(), center = todayPt)
        if (selectedIdx == n - 1) {
            drawCircle(
                color = colors.ink,
                radius = 7.dp.toPx(),
                center = todayPt,
                style = Stroke(width = 1.1.dp.toPx()),
            )
        }

        // Frame border
        drawRoundRect(
            color = colors.rule.copy(alpha = 0.7f),
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = corner,
            style = Stroke(width = 0.75.dp.toPx()),
        )
    }
}

private fun trainingZoneColor(zone: TrainingZone, colors: ObsColors): Color = when (zone) {
    TrainingZone.PRIMED -> colors.good
    TrainingZone.BUILD -> colors.deep
    TrainingZone.RECOVER -> colors.wake
    TrainingZone.OVERREACH -> colors.alert
}

// ── Shared Quiet Ink UI helpers for Recovery visual cards ───────────────────────────────────

@Composable
private fun VisualCalloutStrip(text: String, accent: Color) {
    val colors = Obs.colors
    val shape = RoundedCornerShape(6.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(accent.copy(alpha = 0.08f))
            .border(BorderStroke(0.75.dp, colors.rule), shape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(Modifier.size(7.dp).background(accent, CircleShape))
        Text(
            text = text,
            fontFamily = Obs.mono,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = colors.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ZoneAxisLabel(text: String, tint: Color) {
    Text(
        text = text,
        fontFamily = Obs.mono,
        fontSize = 9.sp,
        fontWeight = FontWeight.Medium,
        color = tint,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun AxisMonoLabel(text: String) {
    Text(
        text = text,
        fontFamily = Obs.mono,
        fontSize = 9.sp,
        color = Obs.colors.muted,
        maxLines = 1,
        softWrap = false,
    )
}

private fun formatDecimalHourHm(hour: Double): String {
    if (!hour.isFinite()) return "00:00"
    val totalMin = (hour * 60.0).roundToInt().coerceIn(0, 1439)
    return "%02d:%02d".format(totalMin / 60, totalMin % 60)
}
