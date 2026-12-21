package md.thomas.openoura.cards.sleep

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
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
import md.thomas.openoura.ui.EmptyNote
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsColors
import md.thomas.openoura.ui.fmtHours
import md.thomas.openoura.ui.fmtMinutes
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Builds the 3 Sleep visual graph cards (`sleep_architecture_stream`, `sleep_stage_transitions`,
 * and `overnight_restlessness`), computing each pure JVM engine lazily when composed.
 */
fun buildExtraSleepCards(ctx: CardContext): List<DomainCardEntry> = listOf(
    DomainCardEntry(key = "sleep_architecture_stream", section = "Stages") {
        val stream = remember(ctx.summary) { computeSleepArchitectureStream(ctx.summary) }
        val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("sleep:sleep_architecture_stream", ctx) }
        val headline = stream.recent7RestorativePct?.let { "${it.roundToInt()}% Deep+REM" }
        DomainCard(
            title = "Sleep Stage Stream",
            question = "How have your Deep, REM, Light, and Awake layers shifted over recent weeks?",
            state = stream.state,
            source = "summary.nights (deep_pct, rem_pct, light_pct, wake_pct, in_bed_h, stages)",
            method = "Stacks normalized Deep, REM, Light, and Awake layers across your staged primary nights. Switch between Hours (showing total duration against your sleep need and average) and Share % (showing stage mix), and use 7D, 30D, 90D, or ALL to inspect shifts over time.",
            citation = "Carskadon 2011 · Ohayon 2004",
            headline = headline,
            allTimeSeries = inspector,
        ) {
            SleepArchitectureStreamCardBody(stream = stream)
        }
    },

    DomainCardEntry(key = "sleep_stage_transitions", section = "Continuity") {
        val transitions = remember(ctx.summary) { computeSleepStageTransitions(ctx.summary) }
        val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("sleep:sleep_stage_transitions", ctx) }
        val latest = transitions.latestNight
        val headline = latest?.meanUnbrokenSleepBoutMin?.let { "${it.roundToInt()}m avg bout" }
            ?: latest?.let { "${it.wakePullPct.roundToInt()}% wake pull" }
        DomainCard(
            title = "Stage Transitions",
            question = "Do you hold Deep and REM sleep in steady stretches, or keep bouncing back awake?",
            state = transitions.state,
            source = "summary.nights[].stages (30 second stage sequence trimmed from sleep onset to final sleep)",
            method = "Counts stage to stage shifts across Deep, Light, REM, and Wake and measures average unbroken bout length for each stage. Ribbon thickness scales with shift count; amber and red ribbons mark jumps back into Wake. Tap any stage circle to isolate its outgoing arrows.",
            citation = "Bianchi 2010 · Dijk 2009",
            headline = headline,
            allTimeSeries = inspector,
        ) {
            SleepStageTransitionsCardBody(result = transitions)
        }
    },

    DomainCardEntry(key = "overnight_restlessness", section = "Continuity") {
        val restlessness = remember(ctx.summary) { computeOvernightRestlessness(ctx.summary) }
        val inspector = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("sleep:overnight_restlessness", ctx) }
        val headline = restlessness.stillnessPct?.let { "${it.roundToInt()}% still" }
        DomainCard(
            title = "Overnight Restlessness",
            question = "How still did you sleep overnight, and what clock times had tossing and turning?",
            state = restlessness.state,
            source = "summary.nights[].series.motion (seconds of movement per overnight epoch, start, end, in_bed_h)",
            method = "Pairs a top stillness strip (unbroken calm blocks versus restless bursts) with a movement spike barcode across your night. Calm periods sit at or below your quiet floor (2 to 4 seconds of movement) and restless bursts exceed 10 seconds. Works after your first night without needing sleep staging.",
            citation = "Cole 1992 · Sadeh 2011",
            headline = headline,
            allTimeSeries = inspector,
        ) {
            OvernightRestlessnessCardBody(result = restlessness)
        }
    },
)

// ── Widget 6: Multi-Night Sleep Architecture Stacked Area / Streamgraph ─────────────────────

@Composable
private fun SleepArchitectureStreamCardBody(stream: SleepArchitectureStreamResult) {
    val colors = Obs.colors
    var mode by remember { mutableStateOf(SleepStreamMode.HOURS) }
    var window by remember(stream.stagedNightsCount) {
        val defaultWin = when {
            stream.stagedNightsCount >= 30 -> SleepStreamWindow.D30
            else -> SleepStreamWindow.D7
        }
        mutableStateOf(defaultWin)
    }

    val slice = remember(stream, window) { sliceArchitectureStream(stream, window) }
    val pts = slice.points
    if (pts.isEmpty()) {
        EmptyNote("Waiting for at least 3 staged nights.")
        return
    }

    var selectedIdx by remember(window, pts.size) { mutableIntStateOf(pts.lastIndex) }
    val safeIdx = selectedIdx.coerceIn(0, pts.lastIndex)
    val sel = pts[safeIdx]

    val bucketNote = if (sel.nightsInBucket > 1) " (${sel.nightsInBucket}n)" else ""
    val callout = "${sel.shortLabel}$bucketNote · ${"%.1f".format(sel.totalHours)}h · " +
        "Deep ${"%.1f".format(sel.deepHours)}h (${sel.deepPct.roundToInt()}%) · " +
        "REM ${"%.1f".format(sel.remHours)}h (${sel.remPct.roundToInt()}%) · " +
        "Wake ${(sel.wakeHours * 60.0).roundToInt()}m"

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Controls: Hours / Share % + 7D / 30D / 90D / ALL
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (m in SleepStreamMode.entries) {
                    SleepVisualChip(m.label, active = m == mode, onClick = { mode = m })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (w in SleepStreamWindow.entries) {
                    SleepVisualChip(w.label, active = w == window, onClick = { window = w })
                }
            }
        }

        SleepCalloutStrip(
            text = callout,
            accent = colors.deep,
        )

        val maxHours = max(slice.maxTotalHours, stream.sleepNeedHours) * 1.12
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(
                modifier = Modifier
                    .width(34.dp)
                    .height(172.dp)
                    .padding(top = 8.dp, bottom = 8.dp, end = 5.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                if (mode == SleepStreamMode.HOURS) {
                    SleepAxisTick("${"%.0f".format(maxHours)}h")
                    SleepAxisTick("${"%.0f".format(maxHours / 2.0)}h")
                    SleepAxisTick("0h")
                } else {
                    SleepAxisTick("100%")
                    SleepAxisTick("50%")
                    SleepAxisTick("0%")
                }
            }

            SleepStreamCanvas(
                points = pts,
                mode = mode,
                maxHours = maxHours,
                sleepNeedHours = stream.sleepNeedHours,
                selectedIdx = safeIdx,
                onSelect = { selectedIdx = it },
                modifier = Modifier
                    .weight(1f)
                    .height(172.dp),
            )
        }

        // X-axis date ticks
        val midPt = pts[pts.size / 2]
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 34.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            SleepAxisTick(pts.first().shortLabel)
            if (pts.size >= 3) SleepAxisTick(midPt.shortLabel)
            SleepAxisTick(pts.last().shortLabel)
        }

        // Stage color legend
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            SleepLegendDot(colors.deep, "Deep")
            SleepLegendDot(colors.rem, "REM")
            SleepLegendDot(colors.light, "Light")
            SleepLegendDot(colors.wake, "Awake")
        }

        StatRow(
            items = listOf(
                "deep+rem" to "${slice.meanRestorativePct.roundToInt()}%",
                "deep" to "${slice.meanDeepPct.roundToInt()}%",
                "rem" to "${slice.meanRemPct.roundToInt()}%",
                "avg total" to fmtHours(slice.meanTotalHours),
            )
        )
    }
}

@Composable
private fun SleepStreamCanvas(
    points: List<SleepStreamPoint>,
    mode: SleepStreamMode,
    maxHours: Double,
    sleepNeedHours: Double,
    selectedIdx: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    var canvasWidthPx by remember { mutableStateOf(1f) }

    fun indexForX(x: Float): Int {
        if (points.size <= 1) return 0
        val pad = 8f
        val usable = max(1f, canvasWidthPx - pad * 2f)
        val frac = ((x - pad) / usable).coerceIn(0f, 1f)
        return (frac * points.lastIndex).roundToInt().coerceIn(0, points.lastIndex)
    }

    Canvas(
        modifier = modifier
            .onSizeChanged { canvasWidthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(points, canvasWidthPx) {
                detectTapGestures(onTap = { off -> onSelect(indexForX(off.x)) })
            }
            .pointerInput(points, canvasWidthPx) {
                detectHorizontalDragGestures(
                    onDragStart = { off -> onSelect(indexForX(off.x)) },
                    onHorizontalDrag = { change, _ -> onSelect(indexForX(change.position.x)) },
                )
            },
    ) {
        val corner = CornerRadius(6.dp.toPx(), 6.dp.toPx())
        drawRoundRect(color = colors.paper, topLeft = Offset.Zero, size = size, cornerRadius = corner)

        val padX = 8.dp.toPx()
        val padY = 8.dp.toPx()
        val plotW = max(1f, size.width - padX * 2f)
        val plotH = max(1f, size.height - padY * 2f)
        val baseY = padY + plotH
        val yCap = max(1.0, if (mode == SleepStreamMode.HOURS) maxHours else 100.0)

        fun xOf(idx: Int): Float =
            if (points.size <= 1) padX + plotW / 2f
            else padX + plotW * (idx.toFloat() / points.lastIndex.toFloat())

        fun yOf(v: Double): Float {
            if (!v.isFinite()) return baseY
            val norm = (v / yCap).coerceIn(0.0, 1.0)
            return padY + ((1.0 - norm) * plotH).toFloat()
        }

        // Build cumulative stacked boundaries: 0 -> Deep -> Deep+REM -> Deep+REM+Light -> Total
        val b0 = ArrayList<Offset>(points.size)
        val b1 = ArrayList<Offset>(points.size)
        val b2 = ArrayList<Offset>(points.size)
        val b3 = ArrayList<Offset>(points.size)
        val b4 = ArrayList<Offset>(points.size)

        for (i in points.indices) {
            val p = points[i]
            val x = xOf(i)
            val v1: Double
            val v2: Double
            val v3: Double
            val v4: Double
            if (mode == SleepStreamMode.HOURS) {
                v1 = p.deepHours
                v2 = v1 + p.remHours
                v3 = v2 + p.lightHours
                v4 = v3 + p.wakeHours
            } else {
                v1 = p.deepPct
                v2 = v1 + p.remPct
                v3 = v2 + p.lightPct
                v4 = 100.0
            }
            b0.add(Offset(x, baseY))
            b1.add(Offset(x, yOf(v1)))
            b2.add(Offset(x, yOf(v2)))
            b3.add(Offset(x, yOf(v3)))
            b4.add(Offset(x, yOf(v4)))
        }

        if (points.size >= 2) {
            drawPath(buildSmoothBandPath(b1, b0), color = colors.deep)
            drawPath(buildSmoothBandPath(b2, b1), color = colors.rem)
            drawPath(buildSmoothBandPath(b3, b2), color = colors.light.copy(alpha = 0.86f))
            drawPath(buildSmoothBandPath(b4, b3), color = colors.wake.copy(alpha = 0.80f))
        } else {
            val barW = min(36.dp.toPx(), plotW * 0.4f)
            val left = padX + (plotW - barW) / 2f
            drawRect(colors.deep, Offset(left, b1[0].y), Size(barW, max(0f, b0[0].y - b1[0].y)))
            drawRect(colors.rem, Offset(left, b2[0].y), Size(barW, max(0f, b1[0].y - b2[0].y)))
            drawRect(colors.light.copy(alpha = 0.86f), Offset(left, b3[0].y), Size(barW, max(0f, b2[0].y - b3[0].y)))
            drawRect(colors.wake.copy(alpha = 0.80f), Offset(left, b4[0].y), Size(barW, max(0f, b3[0].y - b4[0].y)))
        }

        // Personal sleep need and window average dashed lines in Hours mode
        if (mode == SleepStreamMode.HOURS) {
            if (sleepNeedHours.isFinite() && sleepNeedHours <= maxHours) {
                val ny = yOf(sleepNeedHours)
                drawLine(
                    color = colors.ink.copy(alpha = 0.55f),
                    start = Offset(padX, ny),
                    end = Offset(padX + plotW, ny),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())),
                )
            }
            val avgH = points.map { it.totalHours }.average()
            if (avgH.isFinite() && avgH <= maxHours && points.size >= 2) {
                val ay = yOf(avgH)
                drawLine(
                    color = colors.good.copy(alpha = 0.70f),
                    start = Offset(padX, ay),
                    end = Offset(padX + plotW, ay),
                    strokeWidth = 0.95.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx())),
                )
            }
        }

        // Vertical scrub hairline + stage markers at selected column
        val safeSel = selectedIdx.coerceIn(0, points.lastIndex)
        val sx = xOf(safeSel)
        drawLine(
            color = colors.ink,
            start = Offset(sx, padY),
            end = Offset(sx, baseY),
            strokeWidth = 1.25.dp.toPx(),
        )
        for (markerY in listOf(b1[safeSel].y, b2[safeSel].y, b4[safeSel].y)) {
            drawCircle(color = colors.paper, radius = 3.6.dp.toPx(), center = Offset(sx, markerY))
            drawCircle(color = colors.ink, radius = 2.2.dp.toPx(), center = Offset(sx, markerY))
        }

        drawRoundRect(
            color = colors.rule.copy(alpha = 0.7f),
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = corner,
            style = Stroke(width = 0.75.dp.toPx()),
        )
    }
}

/**
 * Builds a closed smooth polygon between a monotone cubic upper curve and lower curve.
 * Fritsch-Carlson slope limiting prevents overshoot so stacked layers never cross.
 */
private fun buildSmoothBandPath(upper: List<Offset>, lower: List<Offset>): Path {
    val path = Path()
    val n = min(upper.size, lower.size)
    if (n < 2) return path

    val upperTangents = computeFritschTangents(upper)
    val lowerTangents = computeFritschTangents(lower)

    path.moveTo(upper[0].x, upper[0].y)
    for (i in 0 until n - 1) {
        val dx = upper[i + 1].x - upper[i].x
        if (abs(dx) <= 1e-4f) {
            path.lineTo(upper[i + 1].x, upper[i + 1].y)
        } else {
            path.cubicTo(
                upper[i].x + dx / 3f, upper[i].y + upperTangents[i] * dx / 3f,
                upper[i + 1].x - dx / 3f, upper[i + 1].y - upperTangents[i + 1] * dx / 3f,
                upper[i + 1].x, upper[i + 1].y,
            )
        }
    }

    path.lineTo(lower[n - 1].x, lower[n - 1].y)
    for (i in n - 1 downTo 1) {
        val dx = lower[i].x - lower[i - 1].x
        if (abs(dx) <= 1e-4f) {
            path.lineTo(lower[i - 1].x, lower[i - 1].y)
        } else {
            path.cubicTo(
                lower[i].x - dx / 3f, lower[i].y - lowerTangents[i] * dx / 3f,
                lower[i - 1].x + dx / 3f, lower[i - 1].y + lowerTangents[i - 1] * dx / 3f,
                lower[i - 1].x, lower[i - 1].y,
            )
        }
    }
    path.close()
    return path
}

private fun computeFritschTangents(pts: List<Offset>): FloatArray {
    val n = pts.size
    val tangents = FloatArray(n)
    if (n < 2) return tangents

    val deltas = FloatArray(n - 1)
    for (i in 0 until n - 1) {
        val dx = pts[i + 1].x - pts[i].x
        deltas[i] = if (abs(dx) <= 1e-5f) 0f else (pts[i + 1].y - pts[i].y) / dx
    }
    tangents[0] = deltas[0]
    tangents[n - 1] = deltas[n - 2]
    for (i in 1 until n - 1) {
        tangents[i] = if (deltas[i - 1] * deltas[i] <= 0f) 0f else (deltas[i - 1] + deltas[i]) / 2f
    }
    for (i in 0 until n - 1) {
        val d = deltas[i]
        if (abs(d) <= 1e-6f) {
            tangents[i] = 0f
            tangents[i + 1] = 0f
        } else {
            val a = tangents[i] / d
            val b = tangents[i + 1] / d
            val mag = a * a + b * b
            if (mag > 9f) {
                val scale = 3f / sqrt(mag)
                tangents[i] = scale * a * d
                tangents[i + 1] = scale * b * d
            }
        }
    }
    return tangents
}

// ── Widget 7: 4-Node Directed Markov Flow Chord + Unbroken Bout Persistence Bars ────────────

@Composable
private fun SleepStageTransitionsCardBody(result: SleepStageTransitionsResult) {
    val colors = Obs.colors
    var poolMode by remember(result.pool7Nights != null) {
        mutableStateOf(TransitionPoolMode.LATEST)
    }
    val pool = if (poolMode == TransitionPoolMode.POOL_7 && result.pool7Nights != null) {
        result.pool7Nights
    } else {
        result.latestNight
    }

    if (pool == null) {
        EmptyNote("Waiting for at least 1 staged sleep night.")
        return
    }

    var selectedNode by remember(poolMode, pool.latestDate) { mutableStateOf<StageNode?>(null) }

    val calloutText = if (selectedNode != null) {
        val sum = pool.summaryFor(selectedNode!!)
        if (sum.outgoingEdges.isEmpty()) {
            "From ${selectedNode!!.label}: no outgoing shifts recorded"
        } else {
            val parts = sum.outgoingEdges.joinToString(", ") { e ->
                "${(e.probability * 100.0).roundToInt()}% to ${e.to.label}"
            }
            "From ${selectedNode!!.label}: $parts"
        }
    } else {
        "All ${pool.totalTransitions} shifts · ${pool.wakePullPct.roundToInt()}% end in Wake (tap a stage)"
    }

    val calloutAccent = selectedNode?.let { stageNodeColor(it, colors) }
        ?: if (pool.wakePullPct >= 30.0) colors.bad else colors.deep

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (result.pool7Nights != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SleepVisualChip(
                    label = TransitionPoolMode.LATEST.label,
                    active = poolMode == TransitionPoolMode.LATEST,
                    onClick = { poolMode = TransitionPoolMode.LATEST },
                )
                SleepVisualChip(
                    label = "${TransitionPoolMode.POOL_7.label} (${result.pool7Nights.nightsCount}n)",
                    active = poolMode == TransitionPoolMode.POOL_7,
                    onClick = { poolMode = TransitionPoolMode.POOL_7 },
                )
            }
        }

        SleepCalloutStrip(text = calloutText, accent = calloutAccent)

        StageTransitionChordCanvas(
            pool = pool,
            selectedNode = selectedNode,
            onToggleNode = { tapped ->
                selectedNode = if (selectedNode == tapped) null else tapped
            },
        )

        // Part 2: Unbroken bout persistence bars for Deep, REM, Light
        val persistenceStages = listOf(StageNode.DEEP, StageNode.REM, StageNode.LIGHT)
        val maxBoutMin = persistenceStages
            .mapNotNull { pool.summaryFor(it).meanBoutMin }
            .maxOrNull()
            ?.coerceAtLeast(10.0) ?: 20.0

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "UNBROKEN BOUT PERSISTENCE (MEAN)",
                fontFamily = Obs.mono,
                fontSize = 9.sp,
                letterSpacing = 0.7.sp,
                color = colors.muted,
            )
            for (stage in persistenceStages) {
                val stSum = pool.summaryFor(stage)
                val meanM = stSum.meanBoutMin
                val frac = if (meanM != null && meanM.isFinite()) {
                    (meanM / maxBoutMin).toFloat().coerceIn(0.05f, 1f)
                } else {
                    0f
                }
                val tone = stageNodeColor(stage, colors)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stage.label,
                        modifier = Modifier.width(42.dp),
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink2,
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(10.dp)
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.rule.copy(alpha = 0.45f)),
                    ) {
                        if (frac > 0f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(frac)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(tone),
                            )
                        }
                    }
                    Text(
                        text = meanM?.let { "${it.roundToInt()}m" } ?: "n/a",
                        modifier = Modifier.width(34.dp),
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink,
                    )
                }
            }
        }

        StatRow(
            items = listOf(
                "avg bout" to fmtMinutes(pool.meanUnbrokenSleepBoutMin),
                "wake pull" to "${pool.wakePullPct.roundToInt()}%",
                "shifts" to "${pool.totalTransitions}",
                "nights" to "${pool.nightsCount}",
            )
        )
    }
}

@Composable
private fun StageTransitionChordCanvas(
    pool: StageTransitionPool,
    selectedNode: StageNode?,
    onToggleNode: (StageNode) -> Unit,
) {
    val colors = Obs.colors
    val textMeasurer = rememberTextMeasurer()
    var canvasPx by remember { mutableStateOf(Size.Zero) }

    val nodeLabelStyle = TextStyle(
        fontFamily = Obs.mono,
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
    )

    fun nodeCenters(w: Float, h: Float, nodeR: Float): Map<StageNode, Offset> {
        val padX = max(nodeR + 18f, w * 0.22f)
        val padY = max(nodeR + 12f, h * 0.22f)
        return mapOf(
            StageNode.LIGHT to Offset(padX, padY),
            StageNode.REM to Offset(w - padX, padY),
            StageNode.DEEP to Offset(padX, h - padY),
            StageNode.WAKE to Offset(w - padX, h - padY),
        )
    }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(194.dp)
            .onSizeChanged { canvasPx = Size(it.width.toFloat(), it.height.toFloat()) }
            .pointerInput(pool, canvasPx) {
                detectTapGestures(onTap = { tap ->
                    if (canvasPx.width <= 1f || canvasPx.height <= 1f) return@detectTapGestures
                    val nodeR = 23.dp.toPx()
                    val centers = nodeCenters(canvasPx.width, canvasPx.height, nodeR)
                    var hitNode: StageNode? = null
                    var bestD = Float.MAX_VALUE
                    for ((node, center) in centers) {
                        val d = hypot(tap.x - center.x, tap.y - center.y)
                        if (d < bestD) {
                            bestD = d
                            hitNode = node
                        }
                    }
                    if (hitNode != null && bestD <= 40.dp.toPx()) {
                        onToggleNode(hitNode)
                    }
                })
            },
    ) {
        val corner = CornerRadius(6.dp.toPx(), 6.dp.toPx())
        drawRoundRect(color = colors.paper, topLeft = Offset.Zero, size = size, cornerRadius = corner)

        val nodeR = 23.dp.toPx()
        val centers = nodeCenters(size.width, size.height, nodeR)
        val cx = size.width / 2f
        val cy = size.height / 2f

        val maxEdgeCount = pool.edges.maxOfOrNull { it.count }?.coerceAtLeast(1) ?: 1

        // Draw directed curved ribbons (dim non-selected edges when a stage is pinned)
        for (edge in pool.edges) {
            val pFrom = centers[edge.from] ?: continue
            val pTo = centers[edge.to] ?: continue
            val dx = pTo.x - pFrom.x
            val dy = pTo.y - pFrom.y
            val dist = hypot(dx, dy)
            if (dist <= nodeR * 2f + 2f) continue

            val ux = dx / dist
            val uy = dy / dist
            // Perpendicular left-hand normal separates A -> B from B -> A cleanly!
            val nx = -uy
            val ny = ux

            val startRim = Offset(pFrom.x + ux * (nodeR + 2.dp.toPx()) + nx * 3.dp.toPx(), pFrom.y + uy * (nodeR + 2.dp.toPx()) + ny * 3.dp.toPx())
            val endRim = Offset(pTo.x - ux * (nodeR + 4.dp.toPx()) + nx * 3.dp.toPx(), pTo.y - uy * (nodeR + 4.dp.toPx()) + ny * 3.dp.toPx())

            val midX = (startRim.x + endRim.x) / 2f
            val midY = (startRim.y + endRim.y) / 2f
            val bow = 18.dp.toPx()
            val ctrl = Offset(
                x = midX * 0.80f + cx * 0.20f + nx * bow,
                y = midY * 0.80f + cy * 0.20f + ny * bow,
            )

            val isHighlighted = selectedNode == null || edge.from == selectedNode
            val weightFrac = (edge.count.toFloat() / maxEdgeCount.toFloat()).coerceIn(0f, 1f)
            val strokeW = (1.3f + 5.2f * weightFrac).dp.toPx()

            val baseTone = when {
                edge.to == StageNode.WAKE && (edge.from == StageNode.DEEP || edge.from == StageNode.REM) -> colors.alert
                edge.to == StageNode.WAKE -> colors.wake
                else -> stageNodeColor(edge.from, colors)
            }
            val alpha = when {
                selectedNode == null -> 0.35f + 0.48f * weightFrac
                isHighlighted -> 0.88f
                else -> 0.09f
            }

            val curve = Path().apply {
                moveTo(startRim.x, startRim.y)
                quadraticTo(ctrl.x, ctrl.y, endRim.x, endRim.y)
            }
            drawPath(
                path = curve,
                color = baseTone.copy(alpha = alpha),
                style = Stroke(width = strokeW, cap = StrokeCap.Round),
            )

            // Small directional chevron near endRim
            if (isHighlighted && (selectedNode != null || weightFrac >= 0.20f)) {
                val tx = endRim.x - ctrl.x
                val ty = endRim.y - ctrl.y
                val angle = atan2(ty.toDouble(), tx.toDouble())
                val wing = max(4.5.dp.toPx(), strokeW * 0.9f)
                val lWing = Offset(
                    endRim.x - (wing * cos(angle - 0.55)).toFloat(),
                    endRim.y - (wing * sin(angle - 0.55)).toFloat(),
                )
                val rWing = Offset(
                    endRim.x - (wing * cos(angle + 0.55)).toFloat(),
                    endRim.y - (wing * sin(angle + 0.55)).toFloat(),
                )
                val arrowW = max(1.3.dp.toPx(), strokeW * 0.42f)
                drawLine(baseTone.copy(alpha = min(1f, alpha + 0.12f)), endRim, lWing, strokeWidth = arrowW, cap = StrokeCap.Round)
                drawLine(baseTone.copy(alpha = min(1f, alpha + 0.12f)), endRim, rWing, strokeWidth = arrowW, cap = StrokeCap.Round)
            }
        }

        // Draw 4 stage nodes on top
        for ((node, center) in centers) {
            val tone = stageNodeColor(node, colors)
            val isSel = selectedNode == node
            if (isSel) {
                drawCircle(color = tone.copy(alpha = 0.22f), radius = nodeR + 5.dp.toPx(), center = center)
            }
            drawCircle(color = colors.paper, radius = nodeR, center = center)
            drawCircle(
                color = tone.copy(alpha = if (isSel) 0.26f else 0.14f),
                radius = nodeR,
                center = center,
            )
            drawCircle(
                color = if (isSel) colors.ink else tone,
                radius = nodeR,
                center = center,
                style = Stroke(width = if (isSel) 2.2.dp.toPx() else 1.6.dp.toPx()),
            )

            val measured = textMeasurer.measure(
                text = node.label,
                style = nodeLabelStyle.copy(color = colors.ink),
            )
            drawText(
                measured,
                topLeft = Offset(
                    center.x - measured.size.width / 2f,
                    center.y - measured.size.height / 2f,
                ),
            )
        }

        drawRoundRect(
            color = colors.rule.copy(alpha = 0.7f),
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = corner,
            style = Stroke(width = 0.75.dp.toPx()),
        )
    }
}

private fun stageNodeColor(node: StageNode, colors: ObsColors): Color = when (node) {
    StageNode.DEEP -> colors.deep
    StageNode.LIGHT -> colors.light
    StageNode.REM -> colors.rem
    StageNode.WAKE -> colors.wake
}

// ── Widget 8: Overnight Movement Spike Barcode + Stillness Consolidation Strip ──────────────

@Composable
private fun OvernightRestlessnessCardBody(result: OvernightRestlessnessResult) {
    val colors = Obs.colors
    val bins = result.bins
    if (bins.isEmpty()) {
        EmptyNote("Waiting for an overnight motion trace.")
        return
    }

    val defaultIdx = remember(result.latestDate, bins.size) {
        bins.indices.maxByOrNull { bins[it].motionSeconds } ?: 0
    }
    var selectedIdx by remember(result.latestDate, bins.size) { mutableIntStateOf(defaultIdx) }
    val safeIdx = selectedIdx.coerceIn(0, bins.lastIndex)
    val sel = bins[safeIdx]

    val callout = "${sel.clockLabel} · ${sel.motionSeconds.roundToInt()}s motion · ${sel.tier.label}"

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SleepCalloutStrip(
            text = callout,
            accent = motionTierColor(sel.tier, colors),
        )

        OvernightRestlessnessCanvas(
            bins = bins,
            selectedIdx = safeIdx,
            onSelect = { selectedIdx = it },
        )

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            SleepAxisTick(result.startClockLabel)
            SleepAxisTick(result.midClockLabel)
            SleepAxisTick(result.endClockLabel)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            SleepLegendDot(colors.deep.copy(alpha = 0.75f), "Calm")
            SleepLegendDot(colors.light, "Minor")
            SleepLegendDot(colors.wake, "Restless")
            SleepLegendDot(colors.alert, "Spike")
        }

        val fourthStat = if (result.stillnessDeltaPct != null) {
            "vs base" to "%+.0f%%".format(result.stillnessDeltaPct)
        } else {
            "nights" to "${result.qualifyingNightsCount}"
        }

        StatRow(
            items = listOf(
                "longest still" to fmtMinutes(result.longestStillStretchMin),
                "bursts" to "${result.restlessBursts}",
                "2nd half" to (result.secondHalfMotionPct?.let { "${it.roundToInt()}%" } ?: "n/a"),
                fourthStat,
            )
        )
    }
}

@Composable
private fun OvernightRestlessnessCanvas(
    bins: List<RestlessnessBin>,
    selectedIdx: Int,
    onSelect: (Int) -> Unit,
) {
    val colors = Obs.colors
    val textMeasurer = rememberTextMeasurer()
    var canvasWidthPx by remember { mutableStateOf(1f) }
    val maxMotion = max(15.0, bins.maxOfOrNull { it.motionSeconds } ?: 15.0)

    val qLabelStyle = TextStyle(
        fontFamily = Obs.mono,
        fontSize = 8.sp,
        color = colors.muted,
    )

    fun indexForX(x: Float): Int {
        if (bins.size <= 1) return 0
        val pad = 8f
        val usable = max(1f, canvasWidthPx - pad * 2f)
        val frac = ((x - pad) / usable).coerceIn(0f, 1f)
        return (frac * bins.lastIndex).roundToInt().coerceIn(0, bins.lastIndex)
    }

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(148.dp)
            .onSizeChanged { canvasWidthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(bins, canvasWidthPx) {
                detectTapGestures(onTap = { off -> onSelect(indexForX(off.x)) })
            }
            .pointerInput(bins, canvasWidthPx) {
                detectHorizontalDragGestures(
                    onDragStart = { off -> onSelect(indexForX(off.x)) },
                    onHorizontalDrag = { change, _ -> onSelect(indexForX(change.position.x)) },
                )
            },
    ) {
        val corner = CornerRadius(6.dp.toPx(), 6.dp.toPx())
        drawRoundRect(color = colors.paper, topLeft = Offset.Zero, size = size, cornerRadius = corner)

        val padX = 8.dp.toPx()
        val padTop = 8.dp.toPx()
        val padBot = 8.dp.toPx()
        val plotW = max(1f, size.width - padX * 2f)

        val stripH = 20.dp.toPx()
        val laneGap = 12.dp.toPx()
        val barTop = padTop + stripH + laneGap
        val barBot = max(barTop + 12f, size.height - padBot)
        val barAreaH = max(1f, barBot - barTop)

        val n = bins.size
        val slotW = plotW / max(1, n).toFloat()

        // Quarter-night dividers (Q1..Q4)
        val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
        for (q in 1..3) {
            val qx = padX + plotW * (q / 4f)
            drawLine(
                color = colors.rule.copy(alpha = 0.75f),
                start = Offset(qx, padTop),
                end = Offset(qx, barBot),
                strokeWidth = 0.75.dp.toPx(),
                pathEffect = dash,
            )
        }
        for (q in 0..3) {
            val qCenter = padX + plotW * ((q + 0.5f) / 4f)
            val measured = textMeasurer.measure("Q${q + 1}", style = qLabelStyle)
            drawText(
                measured,
                topLeft = Offset(qCenter - measured.size.width / 2f, padTop + stripH + 1.dp.toPx()),
            )
        }

        // Top lane: Stillness consolidation strip
        for (i in bins.indices) {
            val bin = bins[i]
            val bx = padX + i * slotW
            val stripColor = when (bin.tier) {
                MotionTier.QUIET -> colors.deep.copy(alpha = 0.72f)
                MotionTier.MINOR -> colors.light.copy(alpha = 0.58f)
                MotionTier.RESTLESS -> colors.wake.copy(alpha = 0.88f)
                MotionTier.SPIKE -> colors.alert.copy(alpha = 0.92f)
            }
            drawRect(
                color = stripColor,
                topLeft = Offset(bx, padTop),
                size = Size(slotW + 0.5f, stripH),
            )
        }

        // Main lane: Vertical movement spike barcode
        val barW = max(1.4.dp.toPx(), slotW * 0.72f)
        val barCorner = CornerRadius(min(2.dp.toPx(), barW / 2f), min(2.dp.toPx(), barW / 2f))
        for (i in bins.indices) {
            val bin = bins[i]
            val norm = (bin.motionSeconds / maxMotion).coerceIn(0.0, 1.0)
            val h = max(2.dp.toPx(), (norm * barAreaH).toFloat())
            val bx = padX + i * slotW + (slotW - barW) / 2f
            val by = barBot - h
            val tint = when (bin.tier) {
                MotionTier.QUIET -> colors.rule.copy(alpha = 0.85f)
                MotionTier.MINOR -> colors.light
                MotionTier.RESTLESS -> colors.wake
                MotionTier.SPIKE -> colors.alert
            }
            drawRoundRect(
                color = tint,
                topLeft = Offset(bx, by),
                size = Size(barW, h),
                cornerRadius = barCorner,
            )
        }

        // Dashed average movement guide across the barcode lane
        if (bins.size >= 2) {
            val avgMot = bins.map { it.motionSeconds }.average()
            if (avgMot.isFinite()) {
                val ay = barBot - ((avgMot / maxMotion).coerceIn(0.0, 1.0) * barAreaH).toFloat()
                drawLine(
                    color = colors.ink2.copy(alpha = 0.55f),
                    start = Offset(padX, ay),
                    end = Offset(padX + plotW, ay),
                    strokeWidth = 0.85.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
                )
            }
        }

        // Scrub hairline spanning both lanes
        val safeSel = selectedIdx.coerceIn(0, bins.lastIndex)
        val sx = padX + (safeSel + 0.5f) * slotW
        drawLine(
            color = colors.ink,
            start = Offset(sx, padTop),
            end = Offset(sx, barBot),
            strokeWidth = 1.3.dp.toPx(),
        )

        drawRoundRect(
            color = colors.rule.copy(alpha = 0.7f),
            topLeft = Offset.Zero,
            size = size,
            cornerRadius = corner,
            style = Stroke(width = 0.75.dp.toPx()),
        )
    }
}

private fun motionTierColor(tier: MotionTier, colors: ObsColors): Color = when (tier) {
    MotionTier.QUIET -> colors.deep
    MotionTier.MINOR -> colors.light
    MotionTier.RESTLESS -> colors.wake
    MotionTier.SPIKE -> colors.alert
}

// ── Shared Quiet Ink UI helpers for Sleep visual cards ──────────────────────────────────────

@Composable
private fun SleepVisualChip(label: String, active: Boolean, onClick: () -> Unit) {
    val colors = Obs.colors
    val shape = RoundedCornerShape(5.dp)
    Text(
        text = label,
        modifier = Modifier
            .clip(shape)
            .background(if (active) colors.ink else colors.paper)
            .border(BorderStroke(1.dp, if (active) colors.ink else colors.rule), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        fontFamily = Obs.mono,
        fontSize = 10.sp,
        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
        color = if (active) colors.paper else colors.ink2,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun SleepCalloutStrip(text: String, accent: Color) {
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
private fun SleepAxisTick(text: String) {
    Text(
        text = text,
        fontFamily = Obs.mono,
        fontSize = 9.sp,
        color = Obs.colors.muted,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun SleepLegendDot(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.size(7.dp).background(color, CircleShape))
        Text(
            text = label,
            fontFamily = Obs.mono,
            fontSize = 9.sp,
            color = Obs.colors.ink2,
        )
    }
}
