package md.thomas.openoura.ui.ringdark

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.data.WakingActivityTimeline
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.monotonePath
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

// 1. Glowing Radial Score Arc (250 degree sweep)

@Composable
fun RadialScoreArc(
    score: Int?,
    tier: ScoreTier,
    label: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
    size: Dp = 90.dp,
    strokeWidth: Dp = 5.dp,
    calibratingProgress: Float? = null,
    showLabel: Boolean = true,
    showTierLabel: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val targetFraction = when {
        score != null -> (score.coerceIn(0, 100) / 100f)
        calibratingProgress != null && calibratingProgress.isFinite() -> calibratingProgress.coerceIn(0f, 1f)
        else -> 0f
    }
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(durationMillis = 600),
        label = "radialScoreSweep",
    )
    val activeAccent = if (score != null) accentColor else RingDarkTokens.muted

    Column(
        modifier = modifier
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier.size(size),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val strokePx = strokeWidth.toPx()
                val pad = strokePx * 1.6f
                val arcDiameter = (min(this.size.width, this.size.height) - pad * 2f).coerceAtLeast(1f)
                val topLeft = Offset(
                    (this.size.width - arcDiameter) / 2f,
                    (this.size.height - arcDiameter) / 2f,
                )
                val arcSize = Size(arcDiameter, arcDiameter)
                val startAngle = 145f
                val totalSweep = 250f

                // Track arc
                drawArc(
                    color = RingDarkTokens.arcTrack,
                    startAngle = startAngle,
                    sweepAngle = totalSweep,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )

                val sweep = (totalSweep * animatedFraction).coerceIn(0f, totalSweep)
                if (sweep > 0.5f) {
                    // Outer soft halo glow
                    drawArc(
                        color = activeAccent.copy(alpha = 0.20f),
                        startAngle = startAngle,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokePx * 2.4f, cap = StrokeCap.Round),
                    )
                    // Mid glow pass
                    drawArc(
                        color = activeAccent.copy(alpha = 0.34f),
                        startAngle = startAngle,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokePx * 1.45f, cap = StrokeCap.Round),
                    )
                    // Foreground crisp arc
                    drawArc(
                        color = activeAccent,
                        startAngle = startAngle,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = strokePx, cap = StrokeCap.Round),
                    )

                    // Subtle bright endpoint highlight
                    val endRad = (startAngle + sweep) * (PI / 180.0)
                    val radius = arcDiameter / 2f
                    val cx = this.size.width / 2f + (radius * cos(endRad)).toFloat()
                    val cy = this.size.height / 2f + (radius * sin(endRad)).toFloat()
                    drawCircle(
                        color = RingDarkTokens.ink.copy(alpha = 0.90f),
                        radius = strokePx * 0.42f,
                        center = Offset(cx, cy),
                    )
                }
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val scoreFontSize = when {
                    size >= 110.dp -> 36.sp
                    size >= 86.dp -> 26.sp
                    else -> 22.sp
                }
                Text(
                    text = score?.toString() ?: "...",
                    style = RingDarkTokens.tabularStyle,
                    fontFamily = Obs.prose,
                    fontSize = scoreFontSize,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.5).sp,
                    color = if (score != null) RingDarkTokens.ink else RingDarkTokens.muted,
                    maxLines = 1,
                )
                if (showTierLabel && size >= 104.dp) {
                    Text(
                        text = tier.label,
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = RingDarkTokens.tierColor(tier),
                        maxLines = 1,
                    )
                }
            }
        }

        if (showLabel) {
            Text(
                text = label,
                fontFamily = Obs.prose,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = RingDarkTokens.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (showTierLabel && size < 104.dp) {
            Text(
                text = tier.label,
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = RingDarkTokens.tierColor(tier),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// 2. Oura Style 4-Tier Contributor Status Bar Row

@Composable
fun ContributorBarRow(
    contributor: ContributorMetric,
    modifier: Modifier = Modifier,
) {
    var expanded by remember(contributor.id) { mutableStateOf(false) }
    val fillTarget = (contributor.score?.coerceIn(0, 100)?.toFloat() ?: 0f) / 100f
    val animatedFill by animateFloatAsState(
        targetValue = fillTarget,
        animationSpec = tween(durationMillis = 520),
        label = "contributorFill",
    )
    val barColor = RingDarkTokens.tierColor(contributor.tier)
    val rowShape = RoundedCornerShape(12.dp)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(rowShape)
            .background(RingDarkTokens.surfaceElevated.copy(alpha = 0.65f), rowShape)
            .clickable { expanded = !expanded }
            .padding(horizontal = 12.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = contributor.label,
                fontFamily = Obs.prose,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = RingDarkTokens.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = contributor.valueText,
                    style = RingDarkTokens.tabularStyle,
                    fontFamily = Obs.mono,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = RingDarkTokens.ink,
                    maxLines = 1,
                )
                Text(
                    text = contributor.tier.label,
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = barColor,
                    maxLines = 1,
                )
            }
        }

        // Sleek 7dp rounded progress bar
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(7.dp),
        ) {
            val radius = size.height / 2f
            val corner = CornerRadius(radius, radius)
            drawRoundRect(
                color = RingDarkTokens.trackDark,
                topLeft = Offset.Zero,
                size = size,
                cornerRadius = corner,
            )
            val fillWidth = (size.width * animatedFill).coerceIn(0f, size.width)
            if (fillWidth > 1f) {
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(barColor.copy(alpha = 0.72f), barColor),
                        startX = 0f,
                        endX = fillWidth,
                    ),
                    topLeft = Offset.Zero,
                    size = Size(fillWidth, size.height),
                    cornerRadius = corner,
                )
            }
        }

        AnimatedVisibility(visible = expanded) {
            Text(
                text = contributor.detail,
                fontFamily = Obs.prose,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = RingDarkTokens.ink2,
            )
        }
    }
}

// 3. Interactive 24-Hour Heart Rate & Physiological State Timeline Chart

@Composable
fun InteractiveDaytimeHrStressChart(
    model: DaytimeTimelineModel,
    modifier: Modifier = Modifier,
) {
    var scrubFrac by remember(model.day, model.points.size) { mutableStateOf<Float?>(null) }
    val selectedPoint = remember(scrubFrac, model.points) {
        val f = scrubFrac ?: return@remember null
        if (model.points.isEmpty()) return@remember null
        val targetHour = (f * 24f).toDouble()
        model.points.minByOrNull { abs(it.hourFraction - targetHour) }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Dynamic scrubber readout bar (tabular figures prevent jitter)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(RingDarkTokens.surfaceElevated, RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (selectedPoint != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = selectedPoint.clockLabel,
                        style = RingDarkTokens.tabularStyle,
                        fontFamily = Obs.mono,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = RingDarkTokens.ink,
                    )
                    selectedPoint.bpm?.takeIf { it.isFinite() }?.let { bpm ->
                        val rangeSuffix = if (
                            selectedPoint.minBpm != null &&
                            selectedPoint.maxBpm != null &&
                            selectedPoint.minBpm.isFinite() &&
                            selectedPoint.maxBpm.isFinite() &&
                            (selectedPoint.maxBpm - selectedPoint.minBpm) >= 3.0
                        ) {
                            " (${selectedPoint.minBpm.roundToInt()} to ${selectedPoint.maxBpm.roundToInt()})"
                        } else {
                            ""
                        }
                        Text(
                            text = "${bpm.roundToInt()} bpm$rangeSuffix",
                            style = RingDarkTokens.tabularStyle,
                            fontFamily = Obs.mono,
                            fontSize = 12.sp,
                            color = RingDarkTokens.ink2,
                        )
                    }
                    selectedPoint.met?.takeIf { it.isFinite() && it >= 1.5 }?.let { met ->
                        Text(
                            text = String.format(Locale.US, "%.1f MET", met),
                            style = RingDarkTokens.tabularStyle,
                            fontFamily = Obs.mono,
                            fontSize = 11.sp,
                            color = RingDarkTokens.accentActivity,
                        )
                    }
                }
                RingDarkStatusPill(
                    text = selectedPoint.zone.shortLabel,
                    accent = RingDarkTokens.zoneColor(selectedPoint.zone),
                )
            } else {
                val rangeText = when {
                    model.minBpm != null && model.maxBpm != null ->
                        "Range ${model.minBpm.roundToInt()} to ${model.maxBpm.roundToInt()} bpm"
                    model.latestBpm != null -> "Latest ${model.latestBpm.roundToInt()} bpm"
                    else -> "Waiting for heart rate samples"
                }
                Text(
                    text = rangeText,
                    style = RingDarkTokens.tabularStyle,
                    fontFamily = Obs.mono,
                    fontSize = 12.sp,
                    color = RingDarkTokens.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (model.points.isNotEmpty()) {
                    Text(
                        text = "Drag to inspect",
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = RingDarkTokens.muted,
                        maxLines = 1,
                    )
                }
            }
        }

        // Main 24-hour Canvas
        if (model.points.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .background(RingDarkTokens.surfaceElevated.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Sync your ring to view your 24 hour timeline.",
                    fontFamily = Obs.prose,
                    fontSize = 13.sp,
                    color = RingDarkTokens.muted,
                )
            }
        } else {
            val finiteBpms = remember(model.points) {
                model.points.flatMap { p ->
                    listOfNotNull(p.bpm, p.minBpm, p.maxBpm).filter { it.isFinite() && it in 25.0..240.0 }
                }
            }
            val rawMin = finiteBpms.minOrNull() ?: 48.0
            val rawMax = finiteBpms.maxOrNull() ?: 120.0
            val span = max(24.0, rawMax - rawMin)
            val domainLo = max(30.0, rawMin - span * 0.14)
            val domainHi = min(230.0, max(domainLo + 20.0, rawMax + span * 0.14))
            val domainSpan = max(1.0, domainHi - domainLo)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(176.dp)
                    .pointerInput(model.day, model.points.size) {
                        detectTapGestures { pos ->
                            if (size.width > 0) {
                                val next = (pos.x / size.width.toFloat()).coerceIn(0f, 1f)
                                scrubFrac = if (scrubFrac != null && abs(scrubFrac!! - next) < 0.03f) null else next
                            }
                        }
                    }
                    .pointerInput(model.day, model.points.size) {
                        detectHorizontalDragGestures(
                            onDragStart = { pos ->
                                if (size.width > 0) {
                                    scrubFrac = (pos.x / size.width.toFloat()).coerceIn(0f, 1f)
                                }
                            },
                            onHorizontalDrag = { change, _ ->
                                if (size.width > 0) {
                                    scrubFrac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                                }
                            },
                            onDragCancel = { scrubFrac = null },
                        )
                    },
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    if (size.width <= 1f || size.height <= 1f) return@Canvas
                    val padTop = 10.dp.toPx()
                    val padBottom = 10.dp.toPx()
                    val plotH = max(1f, size.height - padTop - padBottom)

                    fun xForHour(hour: Double): Float =
                        ((hour / 24.0) * size.width).toFloat().coerceIn(0f, size.width)

                    fun yForBpm(bpm: Double): Float {
                        val norm = ((bpm - domainLo) / domainSpan).coerceIn(0.0, 1.0)
                        return padTop + (1f - norm.toFloat()) * plotH
                    }

                    // Horizontal reference lines
                    for (frac in listOf(0.0f, 0.33f, 0.66f, 1.0f)) {
                        val y = padTop + plotH * frac
                        drawLine(
                            color = RingDarkTokens.rule.copy(alpha = 0.55f),
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 0.7.dp.toPx(),
                        )
                    }

                    // Resting HR baseline dashed line
                    model.restingBaselineBpm?.takeIf { it.isFinite() && it in domainLo..domainHi }?.let { base ->
                        val y = yForBpm(base)
                        drawLine(
                            color = RingDarkTokens.muted.copy(alpha = 0.40f),
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 0.9.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
                        )
                    }

                    // Translucent vertical physiological state columns + top accent cap
                    val bucketW = max(2.dp.toPx(), size.width * (model.bucketMinutes / 1440f))
                    val capH = 3.dp.toPx()
                    for (pt in model.points) {
                        val cx = xForHour(pt.hourFraction)
                        val left = (cx - bucketW * 0.46f).coerceAtLeast(0f)
                        val w = min(bucketW * 0.92f, size.width - left).coerceAtLeast(1f)
                        val zColor = RingDarkTokens.zoneColor(pt.zone)
                        val colTop = if (pt.bpm != null && pt.bpm.isFinite()) {
                            yForBpm(pt.bpm)
                        } else {
                            padTop + plotH * 0.65f
                        }
                        val colHeight = max(capH, padTop + plotH - colTop)
                        drawRoundRect(
                            color = zColor.copy(alpha = 0.18f),
                            topLeft = Offset(left, colTop),
                            size = Size(w, colHeight),
                            cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
                        )
                        drawRoundRect(
                            color = zColor.copy(alpha = 0.78f),
                            topLeft = Offset(left, colTop),
                            size = Size(w, capH),
                            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                        )
                    }

                    // Min to max vertical whiskers per bin
                    for (pt in model.points) {
                        val lo = pt.minBpm?.takeIf { it.isFinite() } ?: continue
                        val hi = pt.maxBpm?.takeIf { it.isFinite() } ?: continue
                        if (hi - lo < 2.0) continue
                        val x = xForHour(pt.hourFraction)
                        drawLine(
                            color = RingDarkTokens.chart.copy(alpha = 0.36f),
                            start = Offset(x, yForBpm(hi)),
                            end = Offset(x, yForBpm(lo)),
                            strokeWidth = 1.4.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    }

                    // Contiguous monotone HR trace segments (break across > 2.5h gaps)
                    val hrPoints = model.points.filter { it.bpm != null && it.bpm.isFinite() }
                    val segments = ArrayList<ArrayList<Offset>>()
                    var prevHour: Double? = null
                    for (pt in hrPoints) {
                        val offset = Offset(xForHour(pt.hourFraction), yForBpm(pt.bpm!!))
                        if (segments.isEmpty() || (prevHour != null && pt.hourFraction - prevHour > 2.5)) {
                            segments.add(arrayListOf(offset))
                        } else {
                            segments.last().add(offset)
                        }
                        prevHour = pt.hourFraction
                    }

                    for (seg in segments) {
                        if (seg.size >= 2) {
                            val path = monotonePath(seg)
                            drawPath(
                                path = path,
                                color = RingDarkTokens.chart.copy(alpha = 0.24f),
                                style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                            drawPath(
                                path = path,
                                color = RingDarkTokens.ink.copy(alpha = 0.92f),
                                style = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                            )
                        } else if (seg.size == 1) {
                            drawCircle(
                                color = RingDarkTokens.ink,
                                radius = 3.dp.toPx(),
                                center = seg[0],
                            )
                        }
                    }

                    // Scrubber crosshair and highlighted glow dot
                    selectedPoint?.let { sp ->
                        val sx = xForHour(sp.hourFraction)
                        drawLine(
                            color = RingDarkTokens.ink.copy(alpha = 0.85f),
                            start = Offset(sx, 0f),
                            end = Offset(sx, size.height),
                            strokeWidth = 1.1.dp.toPx(),
                        )
                        val sy = sp.bpm?.takeIf { it.isFinite() }?.let(::yForBpm) ?: (padTop + plotH * 0.5f)
                        val zColor = RingDarkTokens.zoneColor(sp.zone)
                        drawCircle(color = zColor.copy(alpha = 0.30f), radius = 10.dp.toPx(), center = Offset(sx, sy))
                        drawCircle(color = zColor, radius = 4.5.dp.toPx(), center = Offset(sx, sy))
                        drawCircle(color = RingDarkTokens.ink, radius = 2.dp.toPx(), center = Offset(sx, sy))
                    }
                }

                // Subtle top/bottom BPM scale labels in top-left and bottom-left corners
                Text(
                    text = "${domainHi.roundToInt()}",
                    style = RingDarkTokens.tabularStyle,
                    fontFamily = Obs.mono,
                    fontSize = 9.sp,
                    color = RingDarkTokens.muted.copy(alpha = 0.8f),
                    modifier = Modifier.align(Alignment.TopStart).padding(start = 2.dp, top = 2.dp),
                )
                Text(
                    text = "${domainLo.roundToInt()}",
                    style = RingDarkTokens.tabularStyle,
                    fontFamily = Obs.mono,
                    fontSize = 9.sp,
                    color = RingDarkTokens.muted.copy(alpha = 0.8f),
                    modifier = Modifier.align(Alignment.BottomStart).padding(start = 2.dp, bottom = 2.dp),
                )
            }

            // Time axis labels
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                for (tick in listOf("00:00", "06:00", "12:00", "18:00", "24:00")) {
                    Text(
                        text = tick,
                        style = RingDarkTokens.tabularStyle,
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = RingDarkTokens.muted,
                    )
                }
            }
        }

        // 4-item zone summary strip
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ZoneStatChip(
                label = "Restorative",
                minutes = model.restorativeMin,
                color = RingDarkTokens.accentRestorative,
                modifier = Modifier.weight(1f),
            )
            ZoneStatChip(
                label = "Elevated",
                minutes = model.elevatedMin,
                color = RingDarkTokens.accentStress,
                modifier = Modifier.weight(1f),
            )
            ZoneStatChip(
                label = "Active",
                minutes = model.activeMin,
                color = RingDarkTokens.accentActivity,
                modifier = Modifier.weight(1f),
            )
            ZoneStatChip(
                label = "Sleep",
                minutes = model.sleepMin,
                color = RingDarkTokens.accentSleep,
                modifier = Modifier.weight(1f),
            )
        }

        Text(
            text = model.methodNote,
            fontFamily = Obs.mono,
            fontSize = 10.sp,
            color = RingDarkTokens.muted,
        )
    }
}

@Composable
private fun ZoneStatChip(
    label: String,
    minutes: Int,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(RingDarkTokens.surfaceElevated.copy(alpha = 0.75f), RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(Modifier.size(6.dp).background(color, CircleShape))
            Text(
                text = label,
                fontFamily = Obs.mono,
                fontSize = 9.sp,
                color = RingDarkTokens.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = if (minutes > 0) formatMinutesShort(minutes.toDouble()) else "0m",
            style = RingDarkTokens.tabularStyle,
            fontFamily = Obs.mono,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = RingDarkTokens.ink,
            maxLines = 1,
        )
    }
}

// 4. Interactive Sleep Architecture Hypnogram with + HR Overlay

@Composable
fun InteractiveSleepHypnogram(
    model: SleepArchitectureModel,
    modifier: Modifier = Modifier,
) {
    var scrubFrac by remember(model.day, model.smoothedStages.size, model.hrSeries.size) {
        mutableStateOf<Float?>(null)
    }
    var showHrOverlay by remember(model.day) { mutableStateOf(model.smoothedStages.isEmpty() && model.hrSeries.size > 1) }

    val hasStages = model.smoothedStages.size > 1
    val hasHr = model.hrSeries.size > 1

    val scrubClock = remember(scrubFrac, model.startHm, model.endHm) {
        val f = scrubFrac ?: return@remember null
        computeClockForNightFrac(model.startHm, model.endHm, f.toDouble())
    }
    val scrubStageCode = remember(scrubFrac, model.smoothedStages) {
        val f = scrubFrac ?: return@remember null
        if (model.smoothedStages.isEmpty()) return@remember null
        val idx = (f * (model.smoothedStages.size - 1)).roundToInt().coerceIn(0, model.smoothedStages.lastIndex)
        model.smoothedStages[idx]
    }
    val scrubHr = remember(scrubFrac, model.hrSeries) {
        val f = scrubFrac ?: return@remember null
        if (model.hrSeries.isEmpty()) return@remember null
        val idx = (f * (model.hrSeries.size - 1)).roundToInt().coerceIn(0, model.hrSeries.lastIndex)
        model.hrSeries[idx].takeIf { it.isFinite() }
    }
    val scrubHrv = remember(scrubFrac, model.hrvSeries) {
        val f = scrubFrac ?: return@remember null
        if (model.hrvSeries.isEmpty()) return@remember null
        val idx = (f * (model.hrvSeries.size - 1)).roundToInt().coerceIn(0, model.hrvSeries.lastIndex)
        model.hrvSeries[idx].takeIf { it.isFinite() }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Scrubber readout + "+ HR" toggle pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .background(RingDarkTokens.surfaceElevated, RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (scrubFrac != null) {
                    Text(
                        text = scrubClock ?: "",
                        style = RingDarkTokens.tabularStyle,
                        fontFamily = Obs.mono,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = RingDarkTokens.ink,
                    )
                    scrubStageCode?.let { code ->
                        Box(Modifier.size(7.dp).background(RingDarkTokens.stageColor(code), CircleShape))
                        Text(
                            text = stageLabelForCode(code),
                            fontFamily = Obs.mono,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = RingDarkTokens.stageColor(code),
                        )
                    }
                    scrubHr?.let { hr ->
                        Text(
                            text = "${hr.roundToInt()} bpm",
                            style = RingDarkTokens.tabularStyle,
                            fontFamily = Obs.mono,
                            fontSize = 11.sp,
                            color = RingDarkTokens.accentStress,
                        )
                    }
                    scrubHrv?.let { hrv ->
                        Text(
                            text = "${hrv.roundToInt()} ms",
                            style = RingDarkTokens.tabularStyle,
                            fontFamily = Obs.mono,
                            fontSize = 11.sp,
                            color = RingDarkTokens.good,
                        )
                    }
                } else {
                    val windowLabel = if (model.startHm != null && model.endHm != null) {
                        "${model.startHm} to ${model.endHm}"
                    } else {
                        "Overnight window"
                    }
                    Text(
                        text = windowLabel,
                        style = RingDarkTokens.tabularStyle,
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        color = RingDarkTokens.ink2,
                        maxLines = 1,
                    )
                    if (hasStages || hasHr) {
                        Text(
                            text = "Drag to inspect",
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = RingDarkTokens.muted,
                            maxLines = 1,
                        )
                    }
                }
            }

            if (hasHr) {
                Spacer(Modifier.width(8.dp))
                val hrChipShape = RoundedCornerShape(10.dp)
                val hrActive = showHrOverlay
                Text(
                    text = "+ HR",
                    modifier = Modifier
                        .clip(hrChipShape)
                        .background(
                            if (hrActive) RingDarkTokens.accentStress.copy(alpha = 0.22f)
                            else RingDarkTokens.surfaceElevated,
                            hrChipShape,
                        )
                        .border(
                            BorderStroke(
                                1.dp,
                                if (hrActive) RingDarkTokens.accentStress.copy(alpha = 0.70f)
                                else RingDarkTokens.rule,
                            ),
                            hrChipShape,
                        )
                        .clickable { showHrOverlay = !showHrOverlay }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (hrActive) RingDarkTokens.accentStress else RingDarkTokens.ink2,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        if (!hasStages && !hasHr) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(104.dp)
                    .background(RingDarkTokens.surfaceElevated.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (model.hasNight) {
                        "Sleep duration is recorded; detailed stage trace requires the full staging model."
                    } else {
                        "No overnight sleep recording for this day."
                    },
                    fontFamily = Obs.prose,
                    fontSize = 12.sp,
                    color = RingDarkTokens.muted,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        } else {
            // Hypnogram canvas with left stage labels and interactive drag scrubber
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(148.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (hasStages) {
                    Column(
                        modifier = Modifier
                            .width(44.dp)
                            .height(148.dp)
                            .padding(vertical = 10.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        for (lbl in listOf("Awake", "REM", "Light", "Deep")) {
                            Text(
                                text = lbl,
                                fontFamily = Obs.mono,
                                fontSize = 9.sp,
                                color = RingDarkTokens.muted,
                                maxLines = 1,
                            )
                        }
                    }
                }

                Canvas(
                    modifier = Modifier
                        .weight(1f)
                        .height(148.dp)
                        .pointerInput(model.day, model.smoothedStages.size, model.hrSeries.size) {
                            detectTapGestures { pos ->
                                if (size.width > 0) {
                                    val next = (pos.x / size.width.toFloat()).coerceIn(0f, 1f)
                                    scrubFrac = if (scrubFrac != null && abs(scrubFrac!! - next) < 0.03f) null else next
                                }
                            }
                        }
                        .pointerInput(model.day, model.smoothedStages.size, model.hrSeries.size) {
                            detectHorizontalDragGestures(
                                onDragStart = { pos ->
                                    if (size.width > 0) {
                                        scrubFrac = (pos.x / size.width.toFloat()).coerceIn(0f, 1f)
                                    }
                                },
                                onHorizontalDrag = { change, _ ->
                                    if (size.width > 0) {
                                        scrubFrac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                                    }
                                },
                                onDragCancel = { scrubFrac = null },
                            )
                        },
                ) {
                    if (size.width <= 1f || size.height <= 1f) return@Canvas
                    val padY = 14.dp.toPx()
                    val plotH = max(1f, size.height - padY * 2f)

                    fun laneY(code: Int): Float {
                        val level = when (code) {
                            4 -> 0f // Awake top
                            3 -> 1f // REM
                            2 -> 2f // Light
                            else -> 3f // Deep bottom
                        }
                        return padY + (level / 3f) * plotH
                    }

                    // 4 horizontal lane guides
                    for (lvl in 0..3) {
                        val y = padY + (lvl / 3f) * plotH
                        drawLine(
                            color = RingDarkTokens.rule.copy(alpha = 0.55f),
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 0.7.dp.toPx(),
                        )
                    }

                    // Glowing rounded stage step bars
                    if (hasStages) {
                        val stages = model.smoothedStages
                        val n = stages.size
                        val barH = 12.dp.toPx()
                        val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                        var i = 0
                        var prevCenterY: Float? = null
                        while (i < n) {
                            val code = stages[i]
                            var j = i
                            while (j < n && stages[j] == code) j++
                            val x1 = size.width * (i.toFloat() / n.toFloat())
                            val x2 = size.width * (j.toFloat() / n.toFloat())
                            val cy = laneY(code)
                            val stColor = RingDarkTokens.stageColor(code)

                            prevCenterY?.let { py ->
                                drawLine(
                                    color = RingDarkTokens.muted.copy(alpha = 0.35f),
                                    start = Offset(x1, py),
                                    end = Offset(x1, cy),
                                    strokeWidth = 1.dp.toPx(),
                                )
                            }

                            val segW = max(2.dp.toPx(), x2 - x1)
                            // Soft glow behind bar
                            drawRoundRect(
                                color = stColor.copy(alpha = 0.22f),
                                topLeft = Offset(x1, cy - barH * 0.78f),
                                size = Size(segW, barH * 1.56f),
                                cornerRadius = corner,
                            )
                            // Main rounded stage bar
                            drawRoundRect(
                                color = stColor,
                                topLeft = Offset(x1, cy - barH / 2f),
                                size = Size(segW, barH),
                                cornerRadius = corner,
                            )
                            prevCenterY = cy
                            i = j
                        }
                    }

                    // Optional overnight heart rate overlay
                    if (showHrOverlay && hasHr) {
                        val hr = model.hrSeries
                        val lo = hr.min()
                        val hi = hr.max()
                        val span = max(8.0, hi - lo)
                        val domLo = lo - span * 0.10
                        val domSpan = max(1.0, span * 1.20)
                        val pts = hr.mapIndexed { idx, v ->
                            val x = size.width * idx.toFloat() / (hr.size - 1).toFloat()
                            val norm = ((v - domLo) / domSpan).coerceIn(0.0, 1.0)
                            val y = padY + (1f - norm.toFloat()) * plotH
                            Offset(x, y)
                        }
                        val path = monotonePath(pts)
                        drawPath(
                            path = path,
                            color = RingDarkTokens.accentStress.copy(alpha = 0.25f),
                            style = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                        drawPath(
                            path = path,
                            color = RingDarkTokens.accentStress.copy(alpha = 0.92f),
                            style = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                        )
                    }

                    // Active scrubber crosshair
                    scrubFrac?.let { f ->
                        val sx = size.width * f
                        drawLine(
                            color = RingDarkTokens.ink.copy(alpha = 0.85f),
                            start = Offset(sx, 0f),
                            end = Offset(sx, size.height),
                            strokeWidth = 1.1.dp.toPx(),
                        )
                        scrubStageCode?.let { code ->
                            val cy = laneY(code)
                            val sc = RingDarkTokens.stageColor(code)
                            drawCircle(color = sc.copy(alpha = 0.30f), radius = 9.dp.toPx(), center = Offset(sx, cy))
                            drawCircle(color = RingDarkTokens.ink, radius = 3.5.dp.toPx(), center = Offset(sx, cy))
                        }
                    }
                }
            }

            // Start/End clock labels
            if (model.startHm != null || model.endHm != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = if (hasStages) 44.dp else 0.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = model.startHm ?: "",
                        style = RingDarkTokens.tabularStyle,
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = RingDarkTokens.muted,
                    )
                    Text(
                        text = model.endHm ?: "",
                        style = RingDarkTokens.tabularStyle,
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = RingDarkTokens.muted,
                    )
                }
            }
        }

        // Rounded proportional StageBar + 4 stage tiles when percentages exist
        val hasStageShares = listOf(model.deepPct, model.lightPct, model.remPct, model.wakePct)
            .any { it != null && it.isFinite() && it > 0.0 }
        if (hasStageShares) {
            DarkRoundedStageBar(
                deep = model.deepPct,
                light = model.lightPct,
                rem = model.remPct,
                wake = model.wakePct,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StageTile("Deep", model.deepMin, model.deepPct, RingDarkTokens.deep, Modifier.weight(1f))
                StageTile("REM", model.remMin, model.remPct, RingDarkTokens.rem, Modifier.weight(1f))
                StageTile("Light", model.lightMin, model.lightPct, RingDarkTokens.light, Modifier.weight(1f))
                StageTile("Awake", model.wakeMin, model.wakePct, RingDarkTokens.wake, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun DarkRoundedStageBar(
    deep: Double?,
    light: Double?,
    rem: Double?,
    wake: Double?,
    modifier: Modifier = Modifier,
) {
    val parts = listOf(1 to deep, 3 to rem, 2 to light, 4 to wake)
        .mapNotNull { (code, pct) -> pct?.takeIf { it.isFinite() && it > 0.0 }?.let { code to it } }
    val total = parts.sumOf { it.second }
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(9.dp)
            .clip(RoundedCornerShape(999.dp)),
    ) {
        if (total <= 0.0) {
            drawRect(RingDarkTokens.trackDark, size = size)
            return@Canvas
        }
        var x = 0f
        for ((code, pct) in parts) {
            val w = (size.width * (pct / total)).toFloat()
            drawRect(
                color = RingDarkTokens.stageColor(code),
                topLeft = Offset(x, 0f),
                size = Size(w + 0.5f, size.height),
            )
            x += w
        }
    }
}

@Composable
private fun StageTile(
    name: String,
    minutes: Double?,
    pct: Double?,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(RingDarkTokens.surfaceElevated.copy(alpha = 0.72f), RoundedCornerShape(10.dp))
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(Modifier.size(6.dp).background(color, CircleShape))
            Text(
                text = name,
                fontFamily = Obs.mono,
                fontSize = 9.sp,
                color = RingDarkTokens.muted,
                maxLines = 1,
            )
        }
        Text(
            text = minutes?.let(::formatMinutesShort) ?: "N/A",
            style = RingDarkTokens.tabularStyle,
            fontFamily = Obs.mono,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = RingDarkTokens.ink,
            maxLines = 1,
        )
        Text(
            text = pct?.takeIf { it.isFinite() }?.let { "${it.roundToInt()}%" } ?: "",
            style = RingDarkTokens.tabularStyle,
            fontFamily = Obs.mono,
            fontSize = 10.sp,
            color = color,
            maxLines = 1,
        )
    }
}

// 5. Apple Vitals Style Personal Baseline Corridor Track

@Composable
fun VitalRangeCorridorTrack(
    item: VitalBaselineItem,
    modifier: Modifier = Modifier,
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(14.dp),
    ) {
        if (size.width <= 1f || size.height <= 1f) return@Canvas
        val trackH = 6.dp.toPx()
        val midY = size.height / 2f
        val corner = CornerRadius(trackH / 2f, trackH / 2f)

        // Full dark pill track
        drawRoundRect(
            color = RingDarkTokens.trackDark,
            topLeft = Offset(0f, midY - trackH / 2f),
            size = Size(size.width, trackH),
            cornerRadius = corner,
        )

        val typLo = item.typicalLow?.takeIf { it.isFinite() }
        val typHi = item.typicalHigh?.takeIf { it.isFinite() }
        val latest = item.latestValue?.takeIf { it.isFinite() }

        if (!item.calibrated || typLo == null || typHi == null) {
            if (latest != null) {
                drawCircle(
                    color = RingDarkTokens.chart.copy(alpha = 0.25f),
                    radius = 6.dp.toPx(),
                    center = Offset(size.width * 0.5f, midY),
                )
                drawCircle(
                    color = RingDarkTokens.chart,
                    radius = 3.2.dp.toPx(),
                    center = Offset(size.width * 0.5f, midY),
                )
            }
            return@Canvas
        }

        val outLo = item.outerLow?.takeIf { it.isFinite() } ?: typLo
        val outHi = item.outerHigh?.takeIf { it.isFinite() } ?: typHi
        val baseSpan = max(1e-3, max(outHi - outLo, typHi - typLo))
        val pad = max(baseSpan * 0.65, 0.5)
        var domLo = min(outLo, typLo) - pad
        var domHi = max(outHi, typHi) + pad
        if (latest != null) {
            domLo = min(domLo, latest - pad * 0.35)
            domHi = max(domHi, latest + pad * 0.35)
        }
        val domSpan = max(1e-3, domHi - domLo)

        fun xFor(v: Double): Float =
            (((v - domLo) / domSpan) * size.width).toFloat().coerceIn(4.dp.toPx(), size.width - 4.dp.toPx())

        val bandLeft = xFor(typLo)
        val bandRight = max(bandLeft + 10.dp.toPx(), xFor(typHi)).coerceAtMost(size.width - 2.dp.toPx())
        val bandH = 9.dp.toPx()
        val bandCorner = CornerRadius(bandH / 2f, bandH / 2f)

        // Glowing personal typical corridor (P25 to P75)
        drawRoundRect(
            color = RingDarkTokens.chart.copy(alpha = 0.26f),
            topLeft = Offset(bandLeft, midY - bandH / 2f),
            size = Size(max(4f, bandRight - bandLeft), bandH),
            cornerRadius = bandCorner,
        )
        drawRoundRect(
            color = RingDarkTokens.chart.copy(alpha = 0.55f),
            topLeft = Offset(bandLeft, midY - bandH / 2f),
            size = Size(max(4f, bandRight - bandLeft), bandH),
            cornerRadius = bandCorner,
            style = Stroke(width = 0.9.dp.toPx()),
        )

        // Glowing indicator dot for latest observation
        if (latest != null) {
            val dx = xFor(latest)
            val dotColor = if (item.isOutlier) RingDarkTokens.alert else RingDarkTokens.good
            drawCircle(
                color = dotColor.copy(alpha = 0.28f),
                radius = 6.8.dp.toPx(),
                center = Offset(dx, midY),
            )
            drawCircle(
                color = dotColor,
                radius = 3.8.dp.toPx(),
                center = Offset(dx, midY),
            )
            drawCircle(
                color = RingDarkTokens.ink,
                radius = 1.6.dp.toPx(),
                center = Offset(dx, midY),
            )
        }
    }
}

// 6. Glowing Monotone Gradient-Filled Area Sparkline

@Composable
fun GlowingAreaSparkline(
    series: List<Double>,
    accent: Color,
    modifier: Modifier = Modifier,
    baseline: Double? = null,
    height: Dp = 44.dp,
) {
    val clean = remember(series) { series.filter { it.isFinite() } }
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(height),
    ) {
        if (clean.size < 2 || size.width <= 1f || size.height <= 1f) return@Canvas
        val lo = clean.min()
        val hi = clean.max()
        val observedSpan = hi - lo
        val padVal = max(observedSpan, 1e-6) * 0.14
        val domLo = lo - padVal
        val domSpan = max(observedSpan + padVal * 2.0, 1e-6)
        val insetX = 3.dp.toPx()
        val insetY = 4.dp.toPx()
        val plotW = max(1f, size.width - insetX * 2f)
        val plotH = max(1f, size.height - insetY * 2f)

        val points = clean.mapIndexed { idx, v ->
            val norm = if (observedSpan <= 1e-6) 0.5 else ((v - domLo) / domSpan).coerceIn(0.0, 1.0)
            Offset(
                insetX + plotW * (idx.toFloat() / (clean.size - 1).toFloat()),
                insetY + plotH * (1f - norm.toFloat()),
            )
        }

        // Optional dashed baseline when inside observed range
        if (baseline != null && baseline.isFinite() && baseline in lo..hi && observedSpan > 1e-6) {
            val norm = ((baseline - domLo) / domSpan).coerceIn(0.0, 1.0)
            val by = insetY + plotH * (1f - norm.toFloat())
            drawLine(
                color = RingDarkTokens.muted.copy(alpha = 0.45f),
                start = Offset(insetX, by),
                end = Offset(size.width - insetX, by),
                strokeWidth = 0.8.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f)),
            )
        }

        val linePath = monotonePath(points)
        val areaPath = Path().apply {
            addPath(linePath)
            lineTo(points.last().x, size.height)
            lineTo(points.first().x, size.height)
            close()
        }

        drawPath(
            path = areaPath,
            brush = Brush.verticalGradient(
                colors = listOf(accent.copy(alpha = 0.24f), Color.Transparent),
                startY = insetY,
                endY = size.height,
            ),
        )
        // Soft halo behind curve
        drawPath(
            path = linePath,
            color = accent.copy(alpha = 0.18f),
            style = Stroke(width = 4.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        // Crisp foreground stroke
        drawPath(
            path = linePath,
            color = accent,
            style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )

        // Glowing latest point dot
        val latestPt = points.last()
        drawCircle(color = accent.copy(alpha = 0.30f), radius = 5.5.dp.toPx(), center = latestPt)
        drawCircle(color = accent, radius = 2.8.dp.toPx(), center = latestPt)
        drawCircle(color = RingDarkTokens.ink, radius = 1.2.dp.toPx(), center = latestPt)
    }
}

// 7. Interactive Scrubbable Waking-Day MET Activity Curve

@Composable
fun InteractiveWakingMetChart(
    timeline: WakingActivityTimeline,
    modifier: Modifier = Modifier,
) {
    val validPts = remember(timeline) {
        timeline.points.filter { it.hour.isFinite() && it.met.isFinite() && it.met >= 0.0 }
    }
    var scrubFrac by remember(timeline.startHour, timeline.endHour, validPts.size) {
        mutableStateOf<Float?>(null)
    }
    val span = max(0.1, timeline.endHour - timeline.startHour)
    val selectedPt = remember(scrubFrac, validPts, timeline.startHour, span) {
        val f = scrubFrac ?: return@remember null
        if (validPts.isEmpty()) return@remember null
        val targetHour = timeline.startHour + f * span
        validPts.minByOrNull { abs(it.hour - targetHour) }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Scrubber readout bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(RingDarkTokens.surfaceElevated, RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (selectedPt != null) {
                val intensityLabel = when {
                    selectedPt.met >= 6.0 -> "Vigorous"
                    selectedPt.met >= 3.0 -> "Moderate"
                    selectedPt.met >= 1.5 -> "Light"
                    else -> "Sedentary"
                }
                val intensityColor = when {
                    selectedPt.met >= 6.0 -> RingDarkTokens.alert
                    selectedPt.met >= 3.0 -> RingDarkTokens.accentActivity
                    selectedPt.met >= 1.5 -> RingDarkTokens.good
                    else -> RingDarkTokens.muted
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = formatClockFromHours(selectedPt.hour),
                        style = RingDarkTokens.tabularStyle,
                        fontFamily = Obs.mono,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = RingDarkTokens.ink,
                    )
                    Text(
                        text = String.format(Locale.US, "%.1f MET", selectedPt.met),
                        style = RingDarkTokens.tabularStyle,
                        fontFamily = Obs.mono,
                        fontSize = 12.sp,
                        color = RingDarkTokens.ink2,
                    )
                }
                RingDarkStatusPill(text = intensityLabel, accent = intensityColor)
            } else {
                val peak = validPts.maxOfOrNull { it.met }
                Text(
                    text = peak?.let { String.format(Locale.US, "Peak %.1f MET", it) } ?: "No movement curve yet",
                    style = RingDarkTokens.tabularStyle,
                    fontFamily = Obs.mono,
                    fontSize = 12.sp,
                    color = RingDarkTokens.ink2,
                )
                if (validPts.size >= 2) {
                    Text(
                        text = "Drag to inspect",
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = RingDarkTokens.muted,
                    )
                }
            }
        }

        if (validPts.size < 2) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .background(RingDarkTokens.surfaceElevated.copy(alpha = 0.45f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "Waking movement curve appears once activity intervals sync.",
                    fontFamily = Obs.prose,
                    fontSize = 12.sp,
                    color = RingDarkTokens.muted,
                )
            }
        } else {
            val peakY = max(3.6, validPts.maxOf { it.met } * 1.12)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(148.dp)
                    .pointerInput(timeline.startHour, timeline.endHour, validPts.size) {
                        detectTapGestures { pos ->
                            if (size.width > 0) {
                                val next = (pos.x / size.width.toFloat()).coerceIn(0f, 1f)
                                scrubFrac = if (scrubFrac != null && abs(scrubFrac!! - next) < 0.03f) null else next
                            }
                        }
                    }
                    .pointerInput(timeline.startHour, timeline.endHour, validPts.size) {
                        detectHorizontalDragGestures(
                            onDragStart = { pos ->
                                if (size.width > 0) {
                                    scrubFrac = (pos.x / size.width.toFloat()).coerceIn(0f, 1f)
                                }
                            },
                            onHorizontalDrag = { change, _ ->
                                if (size.width > 0) {
                                    scrubFrac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                                }
                            },
                            onDragCancel = { scrubFrac = null },
                        )
                    },
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    if (size.width <= 1f || size.height <= 1f) return@Canvas
                    val padTop = 10.dp.toPx()
                    val padBottom = 8.dp.toPx()
                    val plotH = max(1f, size.height - padTop - padBottom)

                    fun xForHour(h: Double): Float =
                        (((h - timeline.startHour) / span) * size.width).toFloat().coerceIn(0f, size.width)

                    fun yForMet(m: Double): Float {
                        val norm = (m / peakY).coerceIn(0.0, 1.0)
                        return padTop + (1f - norm.toFloat()) * plotH
                    }

                    // Horizontal guides
                    for (frac in listOf(0f, 0.5f, 1f)) {
                        val y = padTop + plotH * frac
                        drawLine(
                            color = RingDarkTokens.rule.copy(alpha = 0.5f),
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 0.7.dp.toPx(),
                        )
                    }

                    // Horizontal 3.0 MET moderate threshold line
                    val modY = yForMet(3.0)
                    drawLine(
                        color = RingDarkTokens.good.copy(alpha = 0.55f),
                        start = Offset(0f, modY),
                        end = Offset(size.width, modY),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f)),
                    )

                    val pts = validPts.map { Offset(xForHour(it.hour), yForMet(it.met)) }
                    val linePath = monotonePath(pts)
                    val areaPath = Path().apply {
                        addPath(linePath)
                        lineTo(pts.last().x, padTop + plotH)
                        lineTo(pts.first().x, padTop + plotH)
                        close()
                    }

                    drawPath(
                        path = areaPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                RingDarkTokens.accentActivity.copy(alpha = 0.28f),
                                Color.Transparent,
                            ),
                            startY = padTop,
                            endY = padTop + plotH,
                        ),
                    )
                    drawPath(
                        path = linePath,
                        color = RingDarkTokens.accentActivity.copy(alpha = 0.20f),
                        style = Stroke(width = 4.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    drawPath(
                        path = linePath,
                        color = RingDarkTokens.accentActivity,
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )

                    selectedPt?.let { sp ->
                        val sx = xForHour(sp.hour)
                        val sy = yForMet(sp.met)
                        drawLine(
                            color = RingDarkTokens.ink.copy(alpha = 0.85f),
                            start = Offset(sx, 0f),
                            end = Offset(sx, size.height),
                            strokeWidth = 1.1.dp.toPx(),
                        )
                        drawCircle(
                            color = RingDarkTokens.accentActivity.copy(alpha = 0.30f),
                            radius = 9.dp.toPx(),
                            center = Offset(sx, sy),
                        )
                        drawCircle(color = RingDarkTokens.accentActivity, radius = 4.2.dp.toPx(), center = Offset(sx, sy))
                        drawCircle(color = RingDarkTokens.ink, radius = 1.8.dp.toPx(), center = Offset(sx, sy))
                    }
                }

                // 3.0 MET badge in top-right
                Text(
                    text = "3.0 MET moderate",
                    fontFamily = Obs.mono,
                    fontSize = 9.sp,
                    color = RingDarkTokens.good.copy(alpha = 0.85f),
                    modifier = Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 2.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = timeline.startCaption,
                    style = RingDarkTokens.tabularStyle,
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = RingDarkTokens.muted,
                )
                Text(
                    text = timeline.endCaption,
                    style = RingDarkTokens.tabularStyle,
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = RingDarkTokens.muted,
                )
            }
        }
    }
}

private fun stageLabelForCode(code: Int): String = when (code) {
    1 -> "Deep"
    2 -> "Light"
    3 -> "REM"
    else -> "Awake"
}

private fun computeClockForNightFrac(startHm: String?, endHm: String?, frac: Double): String {
    val s = parseHmHour(startHm) ?: return ""
    val e = parseHmHour(endHm) ?: return ""
    val endUnwrapped = if (e <= s) e + 24.0 else e
    val span = max(0.1, endUnwrapped - s)
    return formatClockFromHours((s + span * frac.coerceIn(0.0, 1.0)) % 24.0)
}
