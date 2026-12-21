package md.thomas.openoura.cards.rhythm

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.geometry.Rect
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
import md.thomas.openoura.cards.core.WidgetMetadataBatchB
import md.thomas.openoura.ui.EmptyNote
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsColors
import java.time.ZoneId
import java.time.format.TextStyle as JavaTextStyle
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Builds the 2 Rhythm visual graph cards (`polar_energy_rose` and `consistency_calendar_grid`),
 * computing each pure JVM engine lazily when composed.
 */
fun buildExtraRhythmCards(ctx: CardContext): List<DomainCardEntry> = listOf(
    DomainCardEntry(key = "polar_energy_rose", section = "Clocks") {
        val zone = remember { ZoneId.systemDefault() }
        val rose = remember(ctx.events, ctx.hourlyHrRaw, ctx.summary, ctx.nowUnix, zone) {
            computePolarEnergyRose(ctx, zone)
        }
        val activeSnap = rose.snapshotFor(rose.defaultMode)
        val headline = when {
            activeSnap.dominantWindow != null && activeSnap.peakHour != null ->
                "${activeSnap.dominantWindow} · ${formatWholeHour(activeSnap.peakHour)}"
            activeSnap.peakHour != null -> "Peak ${formatWholeHour(activeSnap.peakHour)}"
            else -> null
        }
        val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("rhythm:polar_energy_rose", ctx) }
        DomainCard(
            title = "24h Energy Clock",
            question = "Which hours of the 24 hour clock carry most of your movement and heart rate load?",
            state = rose.state,
            source = "Raw ring tag 80 live MET stream, summary.activity_profile, Core.hourlyHr or tag 128 pulse, and primary sleep hours.",
            method = "Groups your movement above rest into 24 clock hours and sizes each petal with square root radius scaling so petal area matches true hourly energy share. Color shows heart rate effort above resting pulse, the inner arc marks your usual sleep window, and tapping any petal inspects that hour.",
            citation = "Refinetti 2007 · Windred 2024",
            headline = headline,
            allTimeSeries = allTime,
        ) {
            PolarEnergyRoseCardBody(rose = rose)
        }
    },

    DomainCardEntry(key = "consistency_calendar_grid", section = "Calendar") {
        val calendar = remember(ctx.summary) { computeConsistencyCalendar(ctx.summary) }
        val allTime = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("rhythm:consistency_calendar_grid", ctx) }
        val headline = calendar.default30dAll3.hitRatePct?.let { pct ->
            "${pct.roundToInt()}% hit · ${calendar.default30dAll3.currentStreak}d streak"
        }
        DomainCard(
            title = "Consistency Calendar",
            question = "How steadily are you hitting your daily sleep, HRV, and step targets week after week?",
            state = calendar.state,
            source = "summary.nights (in_bed_h, hrv_ms), summary.sleep_debt (need_h), summary.vitals.hrv.baseline, and summary.activity_daily (verified steps).",
            method = "Scores each calendar day from 0 (no data) to 4 (strong) against your personal sleep need, baseline HRV, and 7,500 verified steps, combining recorded metrics into an All 3 score without penalizing days where verified steps are null.",
            citation = "Phillips 2017 · Windred 2024",
            headline = headline,
            allTimeSeries = allTime,
        ) {
            ConsistencyCalendarCardBody(calendar = calendar)
        }
    },
)

// ── Widget 4: 24-Petal Nightingale / Coxcomb Polar Rose Clock ───────────────────────────────

@Composable
private fun PolarEnergyRoseCardBody(rose: PolarEnergyRoseResult) {
    val colors = Obs.colors
    var mode by remember(rose.defaultMode, rose.avg14d != null) { mutableStateOf(rose.defaultMode) }
    val snap = rose.snapshotFor(mode)

    if (snap.activeHoursCount < POLAR_ROSE_MIN_HOURS) {
        EmptyNote("Waiting for at least 4 clock hours with movement data.")
        return
    }

    var selectedHour by remember(mode, snap.peakHour) {
        mutableIntStateOf((snap.peakHour ?: rose.nowHour.toInt()).coerceIn(0, 23))
    }
    val petal = snap.petals[selectedHour.coerceIn(0, 23)]
    val nextH = (petal.hour + 1) % 24
    val callout = buildList {
        add("${"%02d:00".format(petal.hour)} to ${"%02d:00".format(nextH)}")
        if (petal.meanActiveMet != null) {
            add("${"%.2f".format(petal.meanActiveMet)} active MET")
        } else {
            add("no movement")
        }
        petal.medianHrBpm?.let { add("${it.roundToInt()} bpm") }
        add("${petal.energySharePct.roundToInt()}% share")
    }.joinToString(" · ")

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (rose.avg14d != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RhythmVisualChip(
                    label = PolarRoseMode.TODAY.label,
                    active = mode == PolarRoseMode.TODAY,
                    onClick = { mode = PolarRoseMode.TODAY },
                )
                RhythmVisualChip(
                    label = "${PolarRoseMode.AVG_14D.label} (${rose.avg14d.daysCount}d)",
                    active = mode == PolarRoseMode.AVG_14D,
                    onClick = { mode = PolarRoseMode.AVG_14D },
                )
            }
        }

        RhythmCalloutStrip(
            text = callout,
            accent = petalTierColor(petal.tier, colors),
        )

        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            PolarEnergyRoseCanvas(
                snap = snap,
                selectedHour = selectedHour,
                nowHour = rose.nowHour,
                sleepStartHour = rose.sleepStartHour,
                sleepEndHour = rose.sleepEndHour,
                onSelectHour = { selectedHour = it },
            )
        }

        // Compact intensity legend
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            RoseLegendItem(colors.deep, "Rest")
            RoseLegendItem(colors.light, "Calm")
            RoseLegendItem(colors.good, "Active")
            RoseLegendItem(colors.bad, "Peak")
        }

        StatRow(
            items = listOf(
                "morning" to "${snap.morningPct.roundToInt()}%",
                "afternoon" to "${snap.afternoonPct.roundToInt()}%",
                "evening" to "${snap.eveningPct.roundToInt()}%",
                "peak hour" to formatWholeHour(snap.peakHour),
            )
        )
    }
}

@Composable
private fun PolarEnergyRoseCanvas(
    snap: PolarRoseSnapshot,
    selectedHour: Int,
    nowHour: Double,
    sleepStartHour: Double?,
    sleepEndHour: Double?,
    onSelectHour: (Int) -> Unit,
) {
    val colors = Obs.colors
    var canvasPx by remember { mutableStateOf(Size.Zero) }

    Box(
        modifier = Modifier.size(252.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .size(220.dp)
                .onSizeChanged { canvasPx = Size(it.width.toFloat(), it.height.toFloat()) }
                .pointerInput(snap, canvasPx) {
                    detectTapGestures(onTap = { tap ->
                        if (canvasPx.width <= 1f || canvasPx.height <= 1f) return@detectTapGestures
                        val cx = canvasPx.width / 2f
                        val cy = canvasPx.height / 2f
                        val dx = tap.x - cx
                        val dy = tap.y - cy
                        if (hypot(dx, dy) < 12.dp.toPx()) return@detectTapGestures
                        // 00:00 at 12 o'clock (-PI/2), clockwise 15 deg per hour.
                        var angle = atan2(dy.toDouble(), dx.toDouble()) + PI / 2.0
                        if (angle < 0.0) angle += 2.0 * PI
                        val hour = floor((angle / (2.0 * PI)) * 24.0).toInt().coerceIn(0, 23)
                        onSelectHour(hour)
                    })
                },
        ) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val outerR = max(12f, min(cx, cy) - 6.dp.toPx())
            val innerR = outerR * 0.30f
            val usableR = max(1f, outerR - innerR)

            // Concentric guide rings
            val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
            for (frac in listOf(0.35f, 0.70f, 1.0f)) {
                drawCircle(
                    color = colors.rule.copy(alpha = if (frac >= 0.99f) 0.9f else 0.55f),
                    radius = innerR + usableR * frac,
                    center = Offset(cx, cy),
                    style = Stroke(
                        width = if (frac >= 0.99f) 1.dp.toPx() else 0.75.dp.toPx(),
                        pathEffect = if (frac < 0.99f) dash else null,
                    ),
                )
            }
            drawCircle(
                color = colors.rule.copy(alpha = 0.8f),
                radius = innerR,
                center = Offset(cx, cy),
                style = Stroke(width = 0.9.dp.toPx()),
            )

            // 24 radial petals (13 deg wide, 2 deg gap)
            val gapDeg = 2.0f
            val sweepDeg = 15.0f - gapDeg
            for (petal in snap.petals) {
                val normR = petal.normalizedRadius.toFloat().takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 0f
                val isSelected = petal.hour == selectedHour
                val startDeg = petal.hour * 15f - 90f + gapDeg / 2f

                if (petal.meanActiveMet != null && normR > 0.01f) {
                    val petalOuterR = innerR + max(4.dp.toPx(), usableR * normR)
                    val outerRect = Rect(cx - petalOuterR, cy - petalOuterR, cx + petalOuterR, cy + petalOuterR)
                    val innerRect = Rect(cx - innerR, cy - innerR, cx + innerR, cy + innerR)

                    val wedge = Path().apply {
                        arcTo(outerRect, startDeg, sweepDeg, forceMoveTo = true)
                        arcTo(innerRect, startDeg + sweepDeg, -sweepDeg, forceMoveTo = false)
                        close()
                    }
                    val fillTone = petalTierColor(petal.tier, colors)
                    drawPath(
                        path = wedge,
                        color = fillTone.copy(alpha = if (isSelected) 0.96f else 0.74f),
                    )
                    if (isSelected) {
                        drawPath(
                            path = wedge,
                            color = colors.ink,
                            style = Stroke(width = 1.6.dp.toPx()),
                        )
                    }
                } else if (isSelected) {
                    // Subtle wedge highlight if user tapped a zero/unobserved hour
                    val stubR = innerR + 10.dp.toPx()
                    val outerRect = Rect(cx - stubR, cy - stubR, cx + stubR, cy + stubR)
                    val innerRect = Rect(cx - innerR, cy - innerR, cx + innerR, cy + innerR)
                    val wedge = Path().apply {
                        arcTo(outerRect, startDeg, sweepDeg, forceMoveTo = true)
                        arcTo(innerRect, startDeg + sweepDeg, -sweepDeg, forceMoveTo = false)
                        close()
                    }
                    drawPath(path = wedge, color = colors.ink.copy(alpha = 0.2f), style = Stroke(width = 1.2.dp.toPx()))
                }
            }

            // Inner sleep arc hugging inside of inner ring
            if (sleepStartHour != null && sleepEndHour != null) {
                val startDeg = ((sleepStartHour / 24.0) * 360.0 - 90.0).toFloat()
                val sweep = (forwardClockDiffHours(sleepStartHour, sleepEndHour) / 24.0 * 360.0).toFloat()
                val arcR = max(6f, innerR - 6.dp.toPx())
                if (startDeg.isFinite() && sweep.isFinite() && sweep > 0f) {
                    drawArc(
                        color = colors.deep.copy(alpha = 0.30f),
                        startAngle = startDeg,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = Offset(cx - arcR, cy - arcR),
                        size = Size(arcR * 2f, arcR * 2f),
                        style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }

            // Live "Now" clock needle
            val safeNow = if (nowHour.isFinite()) nowHour else 12.0
            val nowAngle = (safeNow / 24.0) * 2.0 * PI - PI / 2.0
            val handEnd = Offset(
                cx + (outerR * 0.96f * cos(nowAngle)).toFloat(),
                cy + (outerR * 0.96f * sin(nowAngle)).toFloat(),
            )
            drawLine(
                color = colors.ink,
                start = Offset(cx, cy),
                end = handEnd,
                strokeWidth = 1.6.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawCircle(color = colors.paper, radius = 3.6.dp.toPx(), center = handEnd)
            drawCircle(color = colors.ink, radius = 2.4.dp.toPx(), center = handEnd)
            drawCircle(color = colors.ink, radius = 3.dp.toPx(), center = Offset(cx, cy))
        }

        // Cardinal clock labels
        Text("00", Modifier.align(Alignment.TopCenter), fontFamily = Obs.mono, fontSize = 10.sp, color = colors.muted)
        Text("12", Modifier.align(Alignment.BottomCenter), fontFamily = Obs.mono, fontSize = 10.sp, color = colors.muted)
        Text("18", Modifier.align(Alignment.CenterStart), fontFamily = Obs.mono, fontSize = 10.sp, color = colors.muted)
        Text("06", Modifier.align(Alignment.CenterEnd), fontFamily = Obs.mono, fontSize = 10.sp, color = colors.muted)
    }
}

private fun petalTierColor(tier: PolarIntensityTier, colors: ObsColors): Color = when (tier) {
    PolarIntensityTier.SLEEP_REST -> colors.deep
    PolarIntensityTier.CALM -> colors.light
    PolarIntensityTier.ACTIVE -> colors.good
    PolarIntensityTier.PEAK -> colors.bad
}

// ── Widget 5: Multi-Week Consistency Heatmap Grid (30D / 90D / ALL) ─────────────────────────

@Composable
private fun ConsistencyCalendarCardBody(calendar: ConsistencyCalendarResult) {
    val colors = Obs.colors
    var metric by remember { mutableStateOf(ConsistencyMetric.ALL_3) }
    var window by remember { mutableStateOf(CalendarWindow.D30) }

    val slice = remember(calendar, window, metric) {
        sliceConsistencyCalendar(calendar, window, metric)
    }
    if (slice.weeks.isEmpty()) {
        EmptyNote("Waiting for at least 5 days of ring history.")
        return
    }

    var selectedDateStr by remember(slice.latestCell?.dateStr) {
        mutableStateOf(slice.latestCell?.dateStr)
    }
    val selectedCell = remember(slice.weeks, selectedDateStr) {
        slice.weeks.asSequence()
            .flatMap { it.days.asSequence() }
            .firstOrNull { it.dateStr == selectedDateStr }
            ?: slice.latestCell
    }

    val calloutText = selectedCell?.let { c ->
        val dow = c.date.dayOfWeek.getDisplayName(JavaTextStyle.SHORT, Locale.US)
        val mmDd = if (c.dateStr.length >= 10) c.dateStr.substring(5) else c.dateStr
        val sleepPart = c.sleepHours?.let { "${"%.1f".format(it)}h sleep" } ?: "no sleep"
        val hrvPart = c.hrvMs?.let { "${it.roundToInt()} ms HRV" } ?: "no HRV"
        val stepsPart = c.steps?.let { "${formatStepsCompact(it)} steps" } ?: "no steps"
        "$dow $mmDd · $sleepPart · $hrvPart · $stepsPart (${c.goalsHit}/${max(c.metricsPresent, 1)})"
    } ?: "Tap a calendar tile to inspect that day"

    val selectedLevel = selectedCell?.levelFor(metric) ?: 0

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Row 1: Metric selector chips + Window selector chips
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (m in ConsistencyMetric.entries) {
                    RhythmVisualChip(
                        label = m.label,
                        active = m == metric,
                        onClick = { metric = m },
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (w in CalendarWindow.entries) {
                    val chipLabel = if (w == CalendarWindow.ALL && calendar.totalWeeks > 13) {
                        "ALL (${calendar.totalWeeks}w)"
                    } else {
                        w.label
                    }
                    RhythmVisualChip(
                        label = chipLabel,
                        active = w == window,
                        onClick = { window = w },
                    )
                }
            }
            if (slice.weeks.size > 13) {
                Text(
                    text = "scroll left",
                    fontFamily = Obs.mono,
                    fontSize = 9.sp,
                    color = colors.muted,
                )
            }
        }

        RhythmCalloutStrip(
            text = calloutText,
            accent = heatmapLevelAccent(selectedLevel, colors),
        )

        ConsistencyHeatmapMatrix(
            weeks = slice.weeks,
            metric = metric,
            selectedDateStr = selectedCell?.dateStr,
            window = window,
            onSelectCell = { cell ->
                if (!cell.isFuture) selectedDateStr = cell.dateStr
            },
        )

        // Compact 5-step color legend
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text("less", fontFamily = Obs.mono, fontSize = 9.sp, color = colors.muted)
                for (lvl in 0..4) {
                    val swatchShape = RoundedCornerShape(3.dp)
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(swatchShape)
                            .background(heatmapLevelFill(lvl, colors))
                            .then(
                                if (lvl == 0) Modifier.border(BorderStroke(0.8.dp, colors.rule), swatchShape)
                                else Modifier
                            ),
                    )
                }
                Text("strong", fontFamily = Obs.mono, fontSize = 9.sp, color = colors.muted)
            }
            Text(
                text = "target ${"%.1f".format(calendar.sleepTargetH)}h · ${calendar.stepsTarget.roundToInt()} stp",
                fontFamily = Obs.mono,
                fontSize = 9.sp,
                color = colors.muted,
            )
        }

        StatRow(
            items = listOf(
                "hit rate" to (slice.hitRatePct?.let { "${it.roundToInt()}%" } ?: "n/a"),
                "streak" to "${slice.currentStreak}d",
                "best" to "${slice.longestStreak}d",
                "days" to "${slice.recordedDays}",
            )
        )
    }
}

@Composable
private fun ConsistencyHeatmapMatrix(
    weeks: List<CalendarWeekColumn>,
    metric: ConsistencyMetric,
    selectedDateStr: String?,
    window: CalendarWindow,
    onSelectCell: (CalendarDayCell) -> Unit,
) {
    val colors = Obs.colors
    val textMeasurer = rememberTextMeasurer()
    val scrollState = rememberScrollState()

    // Auto-scroll to the latest (rightmost) weeks whenever window switches or weeks change.
    LaunchedEffect(window, weeks.size) {
        scrollState.scrollTo(scrollState.maxValue)
    }

    val cellSizeDp = when {
        weeks.size <= 6 -> 22.dp
        weeks.size <= 14 -> 15.dp
        else -> 13.dp
    }
    val gapDp = if (weeks.size <= 6) 4.dp else 3.dp
    val headerHeightDp = 16.dp
    val gridHeightDp = headerHeightDp + cellSizeDp * 7 + gapDp * 6 + 4.dp
    val totalWidthDp = (cellSizeDp + gapDp) * weeks.size + 4.dp

    val monthStyle = TextStyle(
        fontFamily = Obs.mono,
        fontSize = 9.sp,
        color = colors.muted,
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        // Pinned weekday labels (Mon, Wed, Fri, Sun) stay stationary while scrolling across months/years
        Column(
            modifier = Modifier
                .width(18.dp)
                .padding(top = headerHeightDp),
            verticalArrangement = Arrangement.spacedBy(gapDp),
        ) {
            val labels = listOf("M", "", "W", "", "F", "", "S")
            for (lbl in labels) {
                Box(
                    modifier = Modifier.height(cellSizeDp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (lbl.isNotEmpty()) {
                        Text(
                            text = lbl,
                            fontFamily = Obs.mono,
                            fontSize = 9.sp,
                            color = colors.muted,
                        )
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(scrollState),
        ) {
            Canvas(
                modifier = Modifier
                    .width(totalWidthDp)
                    .height(gridHeightDp)
                    .pointerInput(weeks, cellSizeDp, gapDp) {
                        detectTapGestures(onTap = { tap ->
                            val cellPx = cellSizeDp.toPx()
                            val gapPx = gapDp.toPx()
                            val stepPx = cellPx + gapPx
                            val topOffset = headerHeightDp.toPx()
                            if (stepPx <= 0f || tap.y < topOffset) return@detectTapGestures
                            val colIdx = floor(tap.x / stepPx).toInt()
                            val rowIdx = floor((tap.y - topOffset) / stepPx).toInt()
                            if (colIdx in weeks.indices && rowIdx in 0..6) {
                                onSelectCell(weeks[colIdx].days[rowIdx])
                            }
                        })
                    },
            ) {
                val cellPx = cellSizeDp.toPx()
                val gapPx = gapDp.toPx()
                val stepPx = cellPx + gapPx
                val topOffset = headerHeightDp.toPx()
                val corner = CornerRadius(3.5.dp.toPx(), 3.5.dp.toPx())
                var lastLabelRight = -100f

                for (colIdx in weeks.indices) {
                    val col = weeks[colIdx]
                    val x = colIdx * stepPx

                    // Draw month header without colliding with previous month header
                    col.monthHeader?.let { hdr ->
                        if (x >= lastLabelRight + 4.dp.toPx()) {
                            val measured = textMeasurer.measure(hdr, style = monthStyle)
                            if (x + measured.size.width <= size.width + 2f) {
                                drawText(measured, topLeft = Offset(x, 0f))
                                lastLabelRight = x + measured.size.width
                            }
                        }
                    }

                    for (rowIdx in 0..6) {
                        val cell = col.days[rowIdx]
                        if (cell.isFuture) continue
                        val y = topOffset + rowIdx * stepPx
                        val level = cell.levelFor(metric)
                        val fill = heatmapLevelFill(level, colors)
                        val topLeft = Offset(x, y)
                        val tileSize = Size(cellPx, cellPx)

                        drawRoundRect(
                            color = fill,
                            topLeft = topLeft,
                            size = tileSize,
                            cornerRadius = corner,
                        )
                        if (level == 0) {
                            drawRoundRect(
                                color = colors.rule.copy(alpha = 0.55f),
                                topLeft = topLeft,
                                size = tileSize,
                                cornerRadius = corner,
                                style = Stroke(width = 0.75.dp.toPx()),
                            )
                        }

                        val isSelected = cell.dateStr == selectedDateStr
                        if (isSelected) {
                            drawRoundRect(
                                color = colors.ink,
                                topLeft = topLeft,
                                size = tileSize,
                                cornerRadius = corner,
                                style = Stroke(width = 1.8.dp.toPx()),
                            )
                        } else if (cell.isLatestRecorded) {
                            drawRoundRect(
                                color = colors.ink2.copy(alpha = 0.75f),
                                topLeft = topLeft,
                                size = tileSize,
                                cornerRadius = corner,
                                style = Stroke(width = 1.2.dp.toPx()),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun heatmapLevelFill(level: Int, colors: ObsColors): Color = when (level) {
    0 -> colors.paper
    1 -> colors.bad.copy(alpha = 0.38f)
    2 -> colors.chart.copy(alpha = 0.36f)
    3 -> colors.good.copy(alpha = 0.56f)
    else -> colors.good
}

private fun heatmapLevelAccent(level: Int, colors: ObsColors): Color = when (level) {
    0 -> colors.muted
    1 -> colors.bad
    2 -> colors.chart
    else -> colors.good
}

// ── Shared Quiet Ink helpers for Rhythm visual cards ────────────────────────────────────────

@Composable
private fun RhythmVisualChip(label: String, active: Boolean, onClick: () -> Unit) {
    val colors = Obs.colors
    val shape = RoundedCornerShape(5.dp)
    Text(
        text = label,
        modifier = Modifier
            .clip(shape)
            .background(if (active) colors.ink else colors.paper)
            .border(BorderStroke(1.dp, if (active) colors.ink else colors.rule), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        fontFamily = Obs.mono,
        fontSize = 10.sp,
        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
        color = if (active) colors.paper else colors.ink2,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun RhythmCalloutStrip(text: String, accent: Color) {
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
private fun RoseLegendItem(color: Color, label: String) {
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
