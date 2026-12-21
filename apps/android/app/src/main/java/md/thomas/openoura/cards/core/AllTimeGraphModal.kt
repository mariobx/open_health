package md.thomas.openoura.cards.core

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import md.thomas.openoura.data.Summary
import md.thomas.openoura.trends.IncreaseEffect
import md.thomas.openoura.trends.SummaryTrendAdapter
import md.thomas.openoura.trends.TrendMetric
import md.thomas.openoura.trends.TrendTimeRange
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.monotonePath
import md.thomas.openoura.ui.obsCard
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

enum class AllTimeRange(val label: String, val days: Int?) {
    D7("7D", 7),
    D30("30D", 30),
    D90("90D", 90),
    Y1("1Y", 365),
    ALL("ALL", null),
}

data class AllTimePoint(
    val day: String,
    val value: Double,
    val label: String? = null,
)

data class AllTimeSeriesData(
    val title: String,
    val unit: String,
    val points: List<AllTimePoint>,
    val higherIsBetter: Boolean? = null,
    val accentHex: Long? = null,
    val showAverageLine: Boolean = true,
    val detailRows: List<WidgetInspectorRow> = emptyList(),
    val emptyHint: String? = null,
)

data class AllTimeWindowStats(
    val visible: List<AllTimePoint>,
    val min: Double,
    val max: Double,
    val mean: Double,
    val median: Double,
    val p25: Double,
    val p75: Double,
    val startDay: String,
    val endDay: String,
    val totalRecordedDays: Int,
)

/**
 * Convenience extractors building full all-time [AllTimeSeriesData] directly from [Summary]
 * so Domain cards and Trend widgets can offer 1-tap full-screen 7D / 30D / 90D / 1Y / ALL zoom.
 */
object SummaryAllTimeSeries {

    fun forTrend(summary: Summary, metric: TrendMetric): AllTimeSeriesData? {
        val full = SummaryTrendAdapter.buildBundle(
            summary = summary,
            metric = metric,
            range = TrendTimeRange.ALL,
        )
        val pts = full.points.mapNotNull { pt ->
            val v = pt.value
            if (v.isFinite()) {
                AllTimePoint(
                    day = pt.localDay.toString(),
                    value = v,
                    label = metric.formatValue(v),
                )
            } else {
                null
            }
        }
        if (pts.isEmpty()) return null
        return AllTimeSeriesData(
            title = "${metric.title} All Time",
            unit = metric.unit,
            points = pts,
            higherIsBetter = metric.increaseEffect == IncreaseEffect.GOOD,
        )
    }

    fun sleepEfficiency(summary: Summary): AllTimeSeriesData? {
        val byDay = linkedMapOf<String, Pair<Double, Double>>()
        for (night in summary.nights) {
            val day = summary.wakeYmd(night) ?: night.ymd ?: continue
            val eff = night.efficiency?.takeIf { it.isFinite() && it in 1.0..100.0 } ?: continue
            val weight = night.inBedH?.takeIf { it.isFinite() && it >= 0.0 } ?: -1.0
            val prev = byDay[day]
            if (prev == null || weight > prev.first) {
                byDay[day] = weight to eff
            }
        }
        val pts = byDay.entries
            .sortedBy { it.key }
            .map { (day, pair) -> AllTimePoint(day = day, value = pair.second, label = "${pair.second.roundToInt()}%") }
        if (pts.isEmpty()) return null
        return AllTimeSeriesData(
            title = "Sleep Efficiency All Time",
            unit = "%",
            points = pts,
            higherIsBetter = true,
        )
    }

    fun breathRate(summary: Summary): AllTimeSeriesData? {
        val byDay = linkedMapOf<String, Pair<Double, Double>>()
        for (night in summary.nights) {
            val day = summary.wakeYmd(night) ?: night.ymd ?: continue
            val br = night.breathRate?.takeIf { it.isFinite() && it in 5.0..40.0 } ?: continue
            val weight = night.inBedH?.takeIf { it.isFinite() && it >= 0.0 } ?: -1.0
            val prev = byDay[day]
            if (prev == null || weight > prev.first) {
                byDay[day] = weight to br
            }
        }
        val pts = byDay.entries
            .sortedBy { it.key }
            .map { (day, pair) ->
                AllTimePoint(day = day, value = pair.second, label = String.format(Locale.US, "%.1f br/m", pair.second))
            }
        if (pts.isEmpty()) return null
        return AllTimeSeriesData(
            title = "Breath Rate All Time",
            unit = "br/m",
            points = pts,
            higherIsBetter = false,
        )
    }
}

/**
 * Pure-JVM windowing, percentile summary, and peak-preserving downsampling engine
 * backing the Tap-to-Expand All-Time Graph Explorer.
 */
object AllTimeGraphEngine {

    fun slice(points: List<AllTimePoint>, range: AllTimeRange): AllTimeWindowStats? {
        val clean = points
            .filter { it.value.isFinite() && it.day.isNotBlank() }
            .sortedBy { it.day }
        if (clean.isEmpty()) return null

        val totalRecordedDays = clean.map { it.day }.distinct().size
        val visible = sliceChronological(clean, range.days)
        if (visible.isEmpty()) return null

        val sortedValues = visible.map { it.value }.sorted()
        val minVal = sortedValues.first()
        val maxVal = sortedValues.last()
        val medianVal = percentile(sortedValues, 0.50)
        val rawMean = sortedValues.sum() / sortedValues.size.toDouble()
        val meanVal = if (rawMean.isFinite()) rawMean else {
            // Overflow-safe mean for extreme finite magnitudes (e.g. -1e308..+1e308)
            val n = sortedValues.size.toDouble()
            var m = 0.0
            for (v in sortedValues) {
                m += v / n
            }
            if (m.isFinite()) m else medianVal
        }

        return AllTimeWindowStats(
            visible = visible,
            min = minVal,
            max = maxVal,
            mean = meanVal,
            median = medianVal,
            p25 = percentile(sortedValues, 0.25),
            p75 = percentile(sortedValues, 0.75),
            startDay = visible.first().day,
            endDay = visible.last().day,
            totalRecordedDays = totalRecordedDays,
        )
    }

    /**
     * Downsamples long multi-year series (such as 3,650+ days) down to at most [maxBuckets]
     * chronological samples while preserving endpoints plus exact local and global extrema
     * in every bucket.
     */
    fun downsampleForRender(
        points: List<AllTimePoint>,
        maxBuckets: Int = 240,
    ): List<AllTimePoint> {
        val clean = points.filter { it.value.isFinite() && it.day.isNotBlank() }
        if (clean.isEmpty()) return emptyList()

        val budget = maxBuckets.coerceAtLeast(2)
        if (clean.size <= budget) return clean
        if (budget == 2) return listOf(clean.first(), clean.last())
        if (budget == 3) {
            val mean = clean.sumOf { it.value / clean.size.toDouble() }
            var extremeIdx = 1
            var extremeDist = -1.0
            for (i in 1 until clean.size - 1) {
                val dist = abs(clean[i].value - mean)
                if (dist > extremeDist) {
                    extremeDist = dist
                    extremeIdx = i
                }
            }
            return listOf(clean.first(), clean[extremeIdx], clean.last())
        }

        val out = ArrayList<AllTimePoint>(budget)
        out.add(clean.first())

        val interiorStart = 1
        val interiorCount = clean.size - 2
        val numBuckets = (budget - 2) / 2

        for (b in 0 until numBuckets) {
            val start = interiorStart + ((b.toLong() * interiorCount) / numBuckets).toInt()
            val end = interiorStart + (((b + 1).toLong() * interiorCount) / numBuckets).toInt()
            if (start >= end) continue

            var minIdx = start
            var maxIdx = start
            var minVal = clean[start].value
            var maxVal = clean[start].value

            for (i in (start + 1) until end) {
                val v = clean[i].value
                if (v < minVal) {
                    minVal = v
                    minIdx = i
                }
                if (v > maxVal) {
                    maxVal = v
                    maxIdx = i
                }
            }

            when {
                minIdx == maxIdx -> out.add(clean[minIdx])
                minIdx < maxIdx -> {
                    out.add(clean[minIdx])
                    out.add(clean[maxIdx])
                }
                else -> {
                    out.add(clean[maxIdx])
                    out.add(clean[minIdx])
                }
            }
        }

        out.add(clean.last())
        return out
    }

    private fun sliceChronological(clean: List<AllTimePoint>, days: Int?): List<AllTimePoint> {
        if (days == null || days <= 0) return clean
        val parsed = clean.map { parseIsoDateOrNull(it.day) }
        if (parsed.all { it != null }) {
            val endDate = parsed.last()!!
            val cutoff = runCatching { endDate.minusDays((days - 1).toLong()) }.getOrNull() ?: return clean
            val window = ArrayList<AllTimePoint>(clean.size.coerceAtMost(days + 8))
            for (i in clean.indices) {
                if (!parsed[i]!!.isBefore(cutoff)) {
                    window.add(clean[i])
                }
            }
            return window.ifEmpty { listOf(clean.last()) }
        }
        return clean.takeLast(days)
    }

    private fun parseIsoDateOrNull(day: String): LocalDate? = try {
        LocalDate.parse(day.trim())
    } catch (_: Throwable) {
        null
    }

    private fun percentile(sorted: List<Double>, p: Double): Double {
        if (sorted.isEmpty()) return Double.NaN
        if (sorted.size == 1) return sorted[0]
        val clamped = p.coerceIn(0.0, 1.0)
        val idx = clamped * (sorted.size - 1)
        val lo = floor(idx).toInt().coerceIn(0, sorted.lastIndex)
        val hi = ceil(idx).toInt().coerceIn(0, sorted.lastIndex)
        if (lo == hi) return sorted[lo]
        val frac = idx - lo
        val interp = sorted[lo] * (1.0 - frac) + sorted[hi] * frac
        return if (interp.isFinite()) interp else sorted[lo]
    }
}

/**
 * Full-screen All-Time Graph Explorer modal supporting 7D, 30D, 90D, 1Y, and ALL history,
 * P25 to P75 baseline band, smooth or raw curves, and interactive drag/tap scrubbing.
 */
@Composable
fun AllTimeGraphDialog(
    data: AllTimeSeriesData,
    onDismiss: () -> Unit,
) {
    val colors = Obs.colors
    val isRingDark = Obs.isRingDark
    val accent = remember(data.accentHex, colors.chart) {
        data.accentHex?.let { Color(it) } ?: colors.chart
    }

    var selectedRange by remember(data.title) { mutableStateOf(AllTimeRange.ALL) }
    var smoothCurve by remember { mutableStateOf(true) }

    val fullStats = remember(data.points) { AllTimeGraphEngine.slice(data.points, AllTimeRange.ALL) }
    val windowStats = remember(data.points, selectedRange) { AllTimeGraphEngine.slice(data.points, selectedRange) }
    val renderPoints = remember(windowStats) {
        windowStats?.let { AllTimeGraphEngine.downsampleForRender(it.visible, maxBuckets = 240) } ?: emptyList()
    }
    var scrubIndex by remember(selectedRange, data.points) { mutableStateOf<Int?>(null) }

    val decimals = remember(windowStats) { inferDisplayDecimals(windowStats) }
    val tabularStyle = remember { TextStyle(fontFeatureSettings = "tnum") }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.paper)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Top bar: metric title, stored span badge, close button.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        text = data.title,
                        fontFamily = Obs.serif,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val spanBadge = if (fullStats != null) {
                        val dayWord = if (fullStats.totalRecordedDays == 1) "day" else "days"
                        if (fullStats.startDay == fullStats.endDay) {
                            "${fullStats.startDay} · 1 day stored"
                        } else {
                            "${fullStats.startDay} to ${fullStats.endDay} · ${fullStats.totalRecordedDays} $dayWord stored"
                        }
                    } else {
                        "No recorded days yet"
                    }
                    Text(
                        text = spanBadge,
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        color = colors.muted,
                        style = tabularStyle,
                    )
                }

                val closeShape = RoundedCornerShape(if (isRingDark) 10.dp else 6.dp)
                Text(
                    text = "Close",
                    modifier = Modifier
                        .clip(closeShape)
                        .background(if (isRingDark) colors.surfaceElevated else colors.paper)
                        .border(
                            BorderStroke(1.dp, if (isRingDark) colors.borderGlow else colors.rule),
                            closeShape,
                        )
                        .clickable(role = Role.Button, onClick = onDismiss)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    fontFamily = Obs.mono,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                    maxLines = 1,
                    softWrap = false,
                )
            }

            // Range pills (7D | 30D | 90D | 1Y | ALL) + Smooth / Raw curve toggle.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for (range in AllTimeRange.entries) {
                    val active = range == selectedRange
                    ExplorerPill(
                        label = range.label,
                        active = active,
                        onClick = {
                            selectedRange = range
                            scrubIndex = null
                        },
                    )
                }
                Spacer(Modifier.size(6.dp))
                ExplorerPill(
                    label = if (smoothCurve) "Smooth" else "Raw",
                    active = false,
                    accentBorder = isRingDark,
                    onClick = { smoothCurve = !smoothCurve },
                )
            }

            if (windowStats == null || renderPoints.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .obsCard(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "No history available for this metric yet.",
                        fontFamily = Obs.prose,
                        fontSize = 14.sp,
                        color = colors.ink2,
                    )
                    Text(
                        text = "Sync your ring to build your local history.",
                        fontFamily = Obs.prose,
                        fontSize = 12.sp,
                        color = colors.muted,
                    )
                }
            } else {
                val activePoint = scrubIndex?.let { renderPoints.getOrNull(it) } ?: renderPoints.last()
                val isScrubbing = scrubIndex != null

                // Interactive chart card.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .obsCard(padding = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Floating tabular readout strip above the Canvas.
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(if (isRingDark) 10.dp else 6.dp))
                            .background(if (isRingDark) colors.surfaceElevated else colors.ink.copy(alpha = 0.04f))
                            .border(
                                BorderStroke(
                                    0.75.dp,
                                    if (isScrubbing) accent.copy(alpha = 0.55f) else colors.rule,
                                ),
                                RoundedCornerShape(if (isRingDark) 10.dp else 6.dp),
                            )
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .background(accent, CircleShape),
                            )
                            val primaryReadout = buildString {
                                append(activePoint.day)
                                append(" · ")
                                append(formatValueWithUnit(activePoint.value, data.unit, decimals))
                                activePoint.label?.takeIf { it.isNotBlank() }?.let { note ->
                                    append(" · ")
                                    append(note)
                                }
                            }
                            Text(
                                text = primaryReadout,
                                fontFamily = Obs.mono,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.ink,
                                style = tabularStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            text = if (isScrubbing) "Selected" else "Drag to scrub",
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = if (isScrubbing) accent else colors.muted,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }

                    // Band legend + Y scale header.
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Max ${formatValueWithUnit(windowStats.max, data.unit, decimals)}",
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = colors.muted,
                            style = tabularStyle,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 12.dp, height = 6.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(accent.copy(alpha = if (isRingDark) 0.24f else 0.18f)),
                            )
                            Text(
                                text = "P25 to P75 (${formatNumber(windowStats.p25, decimals)} to ${formatNumber(windowStats.p75, decimals)})",
                                fontFamily = Obs.mono,
                                fontSize = 10.sp,
                                color = colors.muted,
                                style = tabularStyle,
                            )
                        }
                    }

                    AllTimeInteractiveCanvas(
                        points = renderPoints,
                        stats = windowStats,
                        accent = accent,
                        smoothCurve = smoothCurve,
                        scrubIndex = scrubIndex,
                        onScrubIndexChange = { scrubIndex = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = windowStats.startDay,
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = colors.muted,
                            style = tabularStyle,
                        )
                        Text(
                            text = "Min ${formatValueWithUnit(windowStats.min, data.unit, decimals)}",
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = colors.muted,
                            style = tabularStyle,
                        )
                        Text(
                            text = windowStats.endDay,
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = colors.muted,
                            style = tabularStyle,
                        )
                    }
                }

                // Bottom 4-stat summary row: Min, Avg, Median, Max.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .obsCard(padding = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SummaryStatTile(
                        label = "Min",
                        value = formatNumber(windowStats.min, decimals),
                        unit = data.unit,
                        tabularStyle = tabularStyle,
                        modifier = Modifier.weight(1f),
                    )
                    SummaryStatTile(
                        label = "Avg",
                        value = formatNumber(windowStats.mean, decimals),
                        unit = data.unit,
                        tabularStyle = tabularStyle,
                        modifier = Modifier.weight(1f),
                    )
                    SummaryStatTile(
                        label = "Median",
                        value = formatNumber(windowStats.median, decimals),
                        unit = data.unit,
                        tabularStyle = tabularStyle,
                        modifier = Modifier.weight(1f),
                    )
                    SummaryStatTile(
                        label = "Max",
                        value = formatNumber(windowStats.max, decimals),
                        unit = data.unit,
                        tabularStyle = tabularStyle,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Text(
                text = "Showing all locally stored history from your ring database.",
                fontFamily = Obs.prose,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                color = colors.muted,
            )
        }
    }
}

@Composable
private fun AllTimeInteractiveCanvas(
    points: List<AllTimePoint>,
    stats: AllTimeWindowStats,
    accent: Color,
    smoothCurve: Boolean,
    scrubIndex: Int?,
    onScrubIndexChange: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val isRingDark = Obs.isRingDark
    val latestScrubIndex by rememberUpdatedState(scrubIndex)
    val latestOnScrubChange by rememberUpdatedState(onScrubIndexChange)

    Canvas(
        modifier = modifier
            .pointerInput(points) {
                if (points.isEmpty()) return@pointerInput
                fun indexForX(x: Float): Int {
                    if (points.size == 1) return 0
                    val inset = 12.dp.toPx()
                    val plotW = max(1f, size.width - inset * 2f)
                    val frac = ((x - inset) / plotW).coerceIn(0f, 1f)
                    return (frac * (points.size - 1)).roundToInt().coerceIn(0, points.lastIndex)
                }
                detectTapGestures { offset ->
                    val tapped = indexForX(offset.x)
                    latestOnScrubChange(if (latestScrubIndex == tapped) null else tapped)
                }
            }
            .pointerInput(points) {
                if (points.isEmpty()) return@pointerInput
                fun indexForX(x: Float): Int {
                    if (points.size == 1) return 0
                    val inset = 12.dp.toPx()
                    val plotW = max(1f, size.width - inset * 2f)
                    val frac = ((x - inset) / plotW).coerceIn(0f, 1f)
                    return (frac * (points.size - 1)).roundToInt().coerceIn(0, points.lastIndex)
                }
                detectHorizontalDragGestures(
                    onDragStart = { offset -> latestOnScrubChange(indexForX(offset.x)) },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        latestOnScrubChange(indexForX(change.position.x))
                    },
                )
            },
    ) {
        if (points.isEmpty()) return@Canvas

        val padX = 12.dp.toPx()
        val padY = 14.dp.toPx()
        val plotW = max(1f, size.width - padX * 2f)
        val plotH = max(1f, size.height - padY * 2f)

        val rawSpan = stats.max - stats.min
        val isConstant = !rawSpan.isFinite() || rawSpan <= 1e-9
        val domainPad = if (isConstant) max(abs(stats.min) * 0.1, 1.0) else rawSpan * 0.14
        val domainMin = stats.min - domainPad
        val domainMax = stats.max + domainPad
        val rawDomainSpan = domainMax - domainMin
        val domainSpan = if (rawDomainSpan.isFinite()) max(rawDomainSpan, 1e-6) else 1.0

        fun yFor(v: Double): Float {
            val norm = if (isConstant || !rawDomainSpan.isFinite()) {
                0.5
            } else {
                ((v - domainMin) / domainSpan).let { if (it.isFinite()) it.coerceIn(0.0, 1.0) else 0.5 }
            }
            return padY + plotH * (1f - norm.toFloat())
        }

        fun xFor(index: Int): Float {
            if (points.size == 1) return padX + plotW * 0.5f
            return padX + plotW * (index.toFloat() / (points.size - 1).toFloat())
        }

        // Subtle horizontal gridlines.
        for (frac in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
            val y = padY + plotH * frac
            drawLine(
                color = colors.rule.copy(alpha = if (isRingDark) 0.45f else 0.55f),
                start = Offset(padX, y),
                end = Offset(size.width - padX, y),
                strokeWidth = 0.75.dp.toPx(),
            )
        }

        // P25 to P75 baseline band.
        val yP75 = yFor(stats.p75)
        val yP25 = yFor(stats.p25)
        val bandTop = minOf(yP75, yP25)
        val bandHeight = max(2.dp.toPx(), abs(yP25 - yP75))
        drawRect(
            color = accent.copy(alpha = if (isRingDark) 0.14f else 0.10f),
            topLeft = Offset(padX, bandTop),
            size = Size(plotW, bandHeight),
        )
        val medianY = yFor(stats.median)
        drawLine(
            color = accent.copy(alpha = if (isRingDark) 0.45f else 0.35f),
            start = Offset(padX, medianY),
            end = Offset(size.width - padX, medianY),
            strokeWidth = 0.9.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
        )

        val offsets = points.mapIndexed { idx, pt -> Offset(xFor(idx), yFor(pt.value)) }

        if (offsets.size == 1) {
            val pt = offsets[0]
            drawCircle(accent.copy(alpha = 0.24f), radius = 12.dp.toPx(), center = pt)
            drawCircle(accent, radius = 5.dp.toPx(), center = pt)
            drawCircle(colors.paper, radius = 2.dp.toPx(), center = pt)
        } else {
            val linePath = if (smoothCurve) {
                monotonePath(offsets)
            } else {
                Path().apply {
                    moveTo(offsets[0].x, offsets[0].y)
                    for (i in 1 until offsets.size) {
                        lineTo(offsets[i].x, offsets[i].y)
                    }
                }
            }

            val baselineY = padY + plotH
            val areaPath = Path().apply {
                addPath(linePath)
                lineTo(offsets.last().x, baselineY)
                lineTo(offsets.first().x, baselineY)
                close()
            }

            drawPath(
                path = areaPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        accent.copy(alpha = if (isRingDark) 0.28f else 0.16f),
                        Color.Transparent,
                    ),
                    startY = padY,
                    endY = baselineY,
                ),
            )

            if (isRingDark) {
                drawPath(
                    path = linePath,
                    color = accent.copy(alpha = 0.22f),
                    style = Stroke(width = 5.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }

            drawPath(
                path = linePath,
                color = accent,
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )

            // Draw individual points softly when the series is sparse enough to see each day.
            if (offsets.size <= 35) {
                for (pt in offsets) {
                    drawCircle(accent.copy(alpha = 0.85f), radius = 2.2.dp.toPx(), center = pt)
                }
            }
        }

        // Scrubber vertical hairline + glowing selection dot.
        val highlightIndex = scrubIndex?.coerceIn(0, offsets.lastIndex)
        if (highlightIndex != null) {
            val pt = offsets[highlightIndex]
            drawLine(
                color = colors.ink.copy(alpha = if (isRingDark) 0.65f else 0.55f),
                start = Offset(pt.x, padY),
                end = Offset(pt.x, padY + plotH),
                strokeWidth = 1.dp.toPx(),
            )
            drawCircle(accent.copy(alpha = 0.28f), radius = 10.dp.toPx(), center = pt)
            drawCircle(accent, radius = 4.5.dp.toPx(), center = pt)
            drawCircle(colors.paper, radius = 2.dp.toPx(), center = pt)
        }
    }
}

@Composable
private fun ExplorerPill(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    accentBorder: Boolean = false,
) {
    val colors = Obs.colors
    val isRingDark = Obs.isRingDark
    val shape = RoundedCornerShape(if (isRingDark) 10.dp else 6.dp)
    val bg = when {
        active && isRingDark -> colors.accentAction
        active -> colors.ink
        isRingDark -> colors.surfaceElevated
        else -> colors.paper
    }
    val borderColor = when {
        active && isRingDark -> colors.accentAction
        active -> colors.ink
        accentBorder -> colors.borderGlow
        else -> colors.rule
    }
    val textColor = when {
        active -> colors.paper
        else -> colors.ink2
    }

    Text(
        text = label,
        modifier = Modifier
            .clip(shape)
            .background(bg)
            .border(BorderStroke(1.dp, borderColor), shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        fontFamily = Obs.mono,
        fontSize = 11.sp,
        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
        color = textColor,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun SummaryStatTile(
    label: String,
    value: String,
    unit: String,
    tabularStyle: TextStyle,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = label.uppercase(Locale.US),
            fontFamily = Obs.mono,
            fontSize = 9.sp,
            letterSpacing = 1.sp,
            color = colors.muted,
            maxLines = 1,
        )
        Text(
            text = value,
            fontFamily = Obs.mono,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.ink,
            style = tabularStyle,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (unit.isNotBlank()) {
            Text(
                text = unit,
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = colors.muted,
                maxLines = 1,
            )
        }
    }
}

private fun inferDisplayDecimals(stats: AllTimeWindowStats?): Int {
    if (stats == null) return 0
    val hasFractional = stats.visible.any { v ->
        val rounded = Math.round(v.value).toDouble()
        abs(v.value - rounded) > 1e-4
    }
    val span = stats.max - stats.min
    return when {
        !hasFractional && abs(stats.max) >= 20.0 -> 0
        span < 2.0 && hasFractional -> 2
        hasFractional -> 1
        else -> 0
    }
}

private fun formatNumber(value: Double, decimals: Int): String {
    if (!value.isFinite()) return "n/a"
    return if (decimals > 0) {
        String.format(Locale.US, "%.${decimals}f", value)
    } else {
        String.format(Locale.US, "%,d", Math.round(value))
    }
}

private fun formatValueWithUnit(value: Double, unit: String, decimals: Int): String {
    val num = formatNumber(value, decimals)
    if (unit.isBlank()) return num
    return if (unit == "%" || unit.startsWith("°")) "$num$unit" else "$num $unit"
}
