package md.thomas.openoura.cards.core

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.SummaryJson
import md.thomas.openoura.data.Units
import md.thomas.openoura.trends.IncreaseEffect
import md.thomas.openoura.trends.SummaryTrendAdapter
import md.thomas.openoura.trends.TrendMetric
import md.thomas.openoura.trends.TrendTimeRange
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.monotonePath
import md.thomas.openoura.ui.obsCard
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt

private val NIGHT_SPEC_AVERAGE_LINE = Color(0xFF727778)
private const val INITIAL_HISTORY_TABLE_ROWS = 30

enum class AllTimeRange(val label: String, val days: Int?) {
    D7("7D", 7),
    D30("30D", 30),
    D90("90D", 90),
    Y1("1Y", 365),
    ALL("ALL", null),
}

enum class BiometricsViewRange(val label: String, val days: Int?, val legacyRange: AllTimeRange) {
    H24("24H", 1, AllTimeRange.D7),
    D7("7D", 7, AllTimeRange.D7),
    D30("30D", 30, AllTimeRange.D30),
    D90("90D", 90, AllTimeRange.D90),
    Y1("1Y", 365, AllTimeRange.Y1),
    ALL("ALL", null, AllTimeRange.ALL),
}

enum class BiometricsResolutionChoice(val wire: String, val badge: String) {
    AUTO("auto", "AUTO"),
    RAW("raw", "RAW"),
    MIN1("1m", "1m"),
    MIN5("5m", "5m"),
    MIN15("15m", "15m"),
    HOUR1("1h", "1h"),
    DAY1("1d", "1d"),
}

data class NativeBiometricSample(
    val t: Long,
    val localLabel: String,
    val median: Double,
    val min: Double,
    val p25: Double,
    val p75: Double,
    val max: Double,
    val mean: Double,
    val count: Int,
)

data class NativeBiometricSeries(
    val metricKey: String,
    val label: String,
    val unit: String,
    val mode: String, // "raw" or "bucketed"
    val resolution: String,
    val totalSamples: Long,
    val decimated: Boolean,
    val samples: List<NativeBiometricSample>,
)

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
    val biometricMetric: String? = null,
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

data class AllTimeDeltaReadout(
    val deltaAbs: Double,
    val deltaPct: Double?,
    val summaryText: String,
    val shortPctText: String,
    val direction: Int,
)

/**
 * Convenience extractors building full all-time [AllTimeSeriesData] directly from [Summary]
 * so Domain cards and Trend widgets offer 1-tap full-screen 7D / 30D / 90D / 1Y / ALL zoom.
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

    fun deepSleep(summary: Summary): AllTimeSeriesData? {
        val pts = summary.nightlySeries { n ->
            val pct = n.deepPct?.takeIf { it.isFinite() && it in 0.0..100.0 } ?: return@nightlySeries null
            val asleepMin = n.metrics?.asleepMin?.takeIf { it.isFinite() && it > 0.0 }
                ?: n.inBedH?.takeIf { it.isFinite() && it > 0.0 }?.times(60.0)
                ?: return@nightlySeries null
            (asleepMin * (pct / 100.0)).takeIf { it.isFinite() }
        }.map { dv ->
            AllTimePoint(day = dv.date, value = dv.value, label = "${dv.value.roundToInt()} min")
        }
        if (pts.isEmpty()) return null
        return AllTimeSeriesData(
            title = "Deep Sleep All Time",
            unit = "min",
            points = pts,
            higherIsBetter = true,
        )
    }

    fun remSleep(summary: Summary): AllTimeSeriesData? {
        val pts = summary.nightlySeries { n ->
            val pct = n.remPct?.takeIf { it.isFinite() && it in 0.0..100.0 } ?: return@nightlySeries null
            val asleepMin = n.metrics?.asleepMin?.takeIf { it.isFinite() && it > 0.0 }
                ?: n.inBedH?.takeIf { it.isFinite() && it > 0.0 }?.times(60.0)
                ?: return@nightlySeries null
            (asleepMin * (pct / 100.0)).takeIf { it.isFinite() }
        }.map { dv ->
            AllTimePoint(day = dv.date, value = dv.value, label = "${dv.value.roundToInt()} min")
        }
        if (pts.isEmpty()) return null
        return AllTimeSeriesData(
            title = "REM Sleep All Time",
            unit = "min",
            points = pts,
            higherIsBetter = true,
        )
    }
}

/**
 * Pure-JVM windowing, percentile summary, delta vs average, and peak-preserving downsampling engine
 * backing the Tap-to-Expand All-Time Graph & Full-Data Inspector.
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
     * Computes finite absolute and percentage delta of [value] relative to window [mean].
     */
    fun deltaVsAverage(
        value: Double,
        mean: Double,
        decimals: Int = 1,
    ): AllTimeDeltaReadout {
        if (!value.isFinite() || !mean.isFinite()) {
            return AllTimeDeltaReadout(0.0, null, "At avg", "0.0%", 0)
        }
        val rawDiff = value - mean
        val diff = if (rawDiff.isFinite()) rawDiff else 0.0
        if (abs(diff) <= 1e-6) {
            return AllTimeDeltaReadout(0.0, 0.0, "At avg", "0.0%", 0)
        }
        val dir = if (diff > 0.0) 1 else -1
        if (abs(mean) > 1e-6) {
            val rawPct = (diff / abs(mean)) * 100.0
            if (rawPct.isFinite()) {
                if (abs(rawPct) < 0.05) {
                    return AllTimeDeltaReadout(diff, 0.0, "At avg", "0.0%", 0)
                }
                val mag = String.format(Locale.US, "%.1f", abs(rawPct))
                val summary = if (rawPct > 0.0) "+$mag% above avg" else "-$mag% below avg"
                val shortPct = if (rawPct > 0.0) "+$mag%" else "-$mag%"
                return AllTimeDeltaReadout(diff, rawPct, summary, shortPct, dir)
            }
        }
        val magAbs = formatNumber(abs(diff), decimals.coerceAtLeast(1))
        val summary = if (diff > 0.0) "+$magAbs above avg" else "-$magAbs below avg"
        val shortAbs = if (diff > 0.0) "+$magAbs" else "-$magAbs"
        return AllTimeDeltaReadout(diff, null, summary, shortAbs, dir)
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
 * Full-screen All-Time Graph & Full-Data Inspector modal supporting 7D, 30D, 90D, 1Y, and ALL
 * history, animated draw-in entry, dashed window Average line, P25 to P75 typical-range band,
 * live drag/tap scrubbing with `% vs Avg` delta readout, structured [AllTimeSeriesData.detailRows],
 * and an expandable newest-first Full History Data Table.
 */
@Composable
fun AllTimeGraphDialog(
    data: AllTimeSeriesData,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val colors = Obs.colors
    val isNightSpec = Obs.isNightSpec
    val accent = remember(data.accentHex, colors.chart) {
        data.accentHex?.let { Color(it) } ?: colors.chart
    }

    val metricKey = remember(data.biometricMetric, data.title, data.unit) {
        data.biometricMetric ?: inferBiometricMetricKey(data.title, data.unit)
    }

    var viewRange by remember(data.title) { mutableStateOf(BiometricsViewRange.ALL) }
    var resChoice by remember(data.title) { mutableStateOf(BiometricsResolutionChoice.AUTO) }
    var drillDay by remember(data.title) { mutableStateOf<String?>(null) }
    var smoothCurve by remember { mutableStateOf(true) }
    var showAllTableRows by remember(viewRange, data.title) { mutableStateOf(false) }

    val selectedRange = viewRange.legacyRange
    val fullStats = remember(data.points) { AllTimeGraphEngine.slice(data.points, AllTimeRange.ALL) }
    val windowStats = remember(data.points, selectedRange) { AllTimeGraphEngine.slice(data.points, selectedRange) }
    val renderPoints = remember(windowStats) {
        windowStats?.let { AllTimeGraphEngine.downsampleForRender(it.visible, maxBuckets = 240) } ?: emptyList()
    }
    var scrubIndex by remember(viewRange, drillDay, resChoice, data.points) { mutableStateOf<Int?>(null) }

    var nativeSeries by remember(data.title, viewRange, drillDay, resChoice) {
        mutableStateOf<NativeBiometricSeries?>(null)
    }
    var nativeLoading by remember(data.title, viewRange, drillDay, resChoice) {
        mutableStateOf(false)
    }

    val wantsNative = metricKey != null && (
        drillDay != null ||
            viewRange == BiometricsViewRange.H24 ||
            viewRange == BiometricsViewRange.D7 ||
            resChoice != BiometricsResolutionChoice.AUTO
        )

    LaunchedEffect(metricKey, wantsNative, viewRange, drillDay, resChoice, fullStats?.endDay) {
        val resolvedKey = if (wantsNative) metricKey else null
        if (resolvedKey == null) {
            nativeSeries = null
            nativeLoading = false
            return@LaunchedEffect
        }
        nativeLoading = true
        val loaded = withContext(Dispatchers.IO) {
            val zone = ZoneId.systemDefault()
            val (startUnix, endUnix) = if (drillDay != null) {
                val ld = runCatching { LocalDate.parse(drillDay) }.getOrNull()
                if (ld != null) {
                    val s = ld.atStartOfDay(zone).toEpochSecond()
                    val e = ld.plusDays(1).atStartOfDay(zone).toEpochSecond() - 1
                    s to e
                } else 0L to 0L
            } else {
                val endDay = fullStats?.endDay?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                val daysBack = viewRange.days
                if (daysBack != null && endDay != null) {
                    val e = endDay.plusDays(1).atStartOfDay(zone).toEpochSecond() - 1
                    val s = endDay.minusDays((daysBack - 1).toLong()).atStartOfDay(zone).toEpochSecond()
                    s to e
                } else {
                    0L to 0L
                }
            }
            val effectiveRes = if (resChoice == BiometricsResolutionChoice.AUTO) {
                when {
                    drillDay != null || viewRange == BiometricsViewRange.H24 -> "raw"
                    viewRange == BiometricsViewRange.D7 -> "5m"
                    else -> "auto"
                }
            } else {
                resChoice.wire
            }
            val raw = Core.biometricsRange(
                context = context,
                startUnix = startUnix,
                endUnix = endUnix,
                metricsCsv = resolvedKey,
                resolution = effectiveRes,
                maxPoints = 900u,
            )
            parseNativeBiometricSeries(raw, resolvedKey)
        }
        nativeSeries = loaded?.takeIf { it.samples.isNotEmpty() }
        nativeLoading = false
    }

    val drawProgress = remember(data.title) { Animatable(0f) }
    LaunchedEffect(viewRange, drillDay, data.title, renderPoints.size, nativeSeries?.samples?.size) {
        if (renderPoints.isNotEmpty() || nativeSeries != null) {
            drawProgress.snapTo(0f)
            drawProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
            )
        } else {
            drawProgress.snapTo(1f)
        }
    }

    val decimals = remember(windowStats, nativeSeries) {
        inferDisplayDecimals(windowStats)
    }
    val tabularStyle = remember { TextStyle(fontFeatureSettings = "tnum") }

    val activeNative = nativeSeries
    val activeResolutionBadge = when {
        activeNative != null -> activeNative.resolution.uppercase(Locale.US)
        resChoice != BiometricsResolutionChoice.AUTO -> resChoice.badge
        drillDay != null || viewRange == BiometricsViewRange.H24 -> "RAW"
        viewRange == BiometricsViewRange.D7 -> "5M"
        viewRange == BiometricsViewRange.D30 -> "15M"
        viewRange == BiometricsViewRange.D90 -> "1H"
        else -> "1D"
    }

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
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Top bar: metric title, stored span badge, close button.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = data.title,
                        fontFamily = if (isNightSpec) Obs.prose else Obs.serif,
                        fontSize = 22.sp,
                        fontWeight = if (isNightSpec) FontWeight.Bold else FontWeight.Medium,
                        color = colors.ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val spanBadge = when {
                        drillDay != null -> "Intraday day view · $drillDay"
                        fullStats != null -> {
                            val dayWord = if (fullStats.totalRecordedDays == 1) "day" else "days"
                            if (fullStats.startDay == fullStats.endDay) {
                                "${fullStats.startDay} · 1 day stored"
                            } else {
                                "${fullStats.startDay} to ${fullStats.endDay} · ${fullStats.totalRecordedDays} $dayWord"
                            }
                        }
                        data.detailRows.isNotEmpty() -> "${data.detailRows.size} inspector attributes"
                        else -> "No recorded days yet"
                    }
                    Text(
                        text = spanBadge,
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        color = colors.muted,
                        style = tabularStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                val closeShape = RoundedCornerShape(if (isNightSpec) 10.dp else 6.dp)
                Text(
                    text = "Close",
                    modifier = Modifier
                        .clip(closeShape)
                        .background(if (isNightSpec) colors.surfaceElevated else colors.paper)
                        .border(
                            BorderStroke(1.dp, if (isNightSpec) colors.borderGlow else colors.rule),
                            closeShape,
                        )
                        .clickable(role = Role.Button, onClick = onDismiss)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    fontFamily = Obs.mono,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                    maxLines = 1,
                    softWrap = false,
                )
            }

            if (drillDay != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ExplorerPill(
                        label = "← Back to All-Time",
                        active = true,
                        onClick = {
                            drillDay = null
                            scrubIndex = null
                        },
                    )
                    if (activeNative != null) {
                        Text(
                            text = "${activeNative.totalSamples} native pts",
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = colors.muted,
                            style = tabularStyle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (fullStats != null || metricKey != null) {
                // Range pills (24H | 7D | 30D | 90D | 1Y | ALL) + Resolution badge + Smooth/Raw toggle.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (range in BiometricsViewRange.entries) {
                        val active = drillDay == null && range == viewRange
                        ExplorerPill(
                            label = range.label,
                            active = active,
                            onClick = {
                                drillDay = null
                                viewRange = range
                                scrubIndex = null
                            },
                        )
                    }
                    if (metricKey != null) {
                        ExplorerPill(
                            label = "Res: $activeResolutionBadge",
                            active = resChoice != BiometricsResolutionChoice.AUTO,
                            accentBorder = true,
                            onClick = {
                                val nextIdx = (resChoice.ordinal + 1) % BiometricsResolutionChoice.entries.size
                                resChoice = BiometricsResolutionChoice.entries[nextIdx]
                                scrubIndex = null
                            },
                        )
                    }
                    ExplorerPill(
                        label = if (smoothCurve) "Smooth" else "Sharp",
                        active = false,
                        accentBorder = isNightSpec,
                        onClick = { smoothCurve = !smoothCurve },
                    )
                }
            }

            if (activeNative != null && activeNative.samples.isNotEmpty()) {
                val samples = activeNative.samples
                val nMin = remember(samples) { samples.minOf { it.min } }
                val nMax = remember(samples) { samples.maxOf { it.max } }
                val nMean = remember(samples) { samples.map { it.mean }.average() }
                val nMed = remember(samples) {
                    val s = samples.map { it.median }.sorted()
                    s[s.size / 2]
                }
                val activeSample = scrubIndex?.let { samples.getOrNull(it) } ?: samples.last()
                val isScrubbing = scrubIndex != null
                val nativeDec = if (activeNative.unit == "°C") 2 else inferDecimalsFromValues(nMin, nMax)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .obsCard(padding = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // Header readout
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isNightSpec) colors.surfaceElevated else colors.ink.copy(alpha = 0.04f))
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .background(accent, CircleShape),
                            )
                            Text(
                                text = formatValueWithUnit(activeSample.median, activeNative.unit, nativeDec),
                                fontFamily = Obs.mono,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.ink,
                                style = tabularStyle,
                                maxLines = 1,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = if (isScrubbing) "Scrubbing" else "${activeNative.mode.uppercase(Locale.US)} · ${activeNative.resolution}",
                                fontFamily = Obs.mono,
                                fontSize = 10.sp,
                                color = if (isScrubbing) accent else colors.muted,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        Text(
                            text = if (activeNative.mode == "bucketed" && activeSample.count > 1) {
                                "${activeSample.localLabel} · min ${formatNumber(activeSample.min, nativeDec)} · max ${formatNumber(activeSample.max, nativeDec)} (n=${activeSample.count})"
                            } else {
                                "${activeSample.localLabel} · ${activeNative.totalSamples} raw samples"
                            },
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = colors.muted,
                            style = tabularStyle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    NativeBiometricCanvas(
                        series = activeNative,
                        mean = nMean,
                        overallMin = nMin,
                        overallMax = nMax,
                        decimals = nativeDec,
                        accent = accent,
                        smoothCurve = smoothCurve,
                        drawProgress = drawProgress.value,
                        scrubIndex = scrubIndex,
                        onScrubIndexChange = { scrubIndex = it },
                        onPinchZoom = { zoom ->
                            if (zoom > 1.35f && viewRange != BiometricsViewRange.H24) {
                                viewRange = BiometricsViewRange.entries[(viewRange.ordinal - 1).coerceAtLeast(0)]
                                scrubIndex = null
                            } else if (zoom < 0.72f && viewRange != BiometricsViewRange.ALL) {
                                drillDay = null
                                viewRange = BiometricsViewRange.entries[(viewRange.ordinal + 1).coerceAtMost(BiometricsViewRange.entries.lastIndex)]
                                scrubIndex = null
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(264.dp),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = samples.first().localLabel.takeLast(8),
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = colors.muted,
                            style = tabularStyle,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "Avg ${formatValueWithUnit(nMean, activeNative.unit, nativeDec)}",
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = colors.ink2,
                            style = tabularStyle,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Text(
                            text = samples.last().localLabel.takeLast(8),
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = colors.muted,
                            style = tabularStyle,
                            textAlign = TextAlign.End,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // 2x2 stat grid for native stream
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .obsCard(padding = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SummaryStatTile("Min", formatNumber(nMin, nativeDec), activeNative.unit, tabularStyle, Modifier.weight(1f))
                        SummaryStatTile("Avg", formatNumber(nMean, nativeDec), activeNative.unit, tabularStyle, Modifier.weight(1f))
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SummaryStatTile("Median", formatNumber(nMed, nativeDec), activeNative.unit, tabularStyle, Modifier.weight(1f))
                        SummaryStatTile("Max", formatNumber(nMax, nativeDec), activeNative.unit, tabularStyle, Modifier.weight(1f))
                    }
                }
            } else if (nativeLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .obsCard(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Loading native sensor stream...",
                        fontFamily = Obs.mono,
                        fontSize = 12.sp,
                        color = colors.muted,
                    )
                }
            } else if (windowStats != null && renderPoints.isNotEmpty()) {
                val activePoint = scrubIndex?.let { renderPoints.getOrNull(it) } ?: renderPoints.last()
                val isScrubbing = scrubIndex != null
                val activeDelta = remember(activePoint, windowStats.mean, decimals) {
                    AllTimeGraphEngine.deltaVsAverage(activePoint.value, windowStats.mean, decimals)
                }
                val deltaColor = when {
                    activeDelta.direction == 0 || data.higherIsBetter == null -> colors.muted
                    (activeDelta.direction > 0) == data.higherIsBetter -> colors.good
                    else -> colors.bad
                }

                // Interactive chart card.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .obsCard(padding = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // Floating live readout header showing Date, Value, and Delta vs Window Average.
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(if (isNightSpec) 10.dp else 6.dp))
                            .background(if (isNightSpec) colors.surfaceElevated else colors.ink.copy(alpha = 0.04f))
                            .border(
                                BorderStroke(
                                    0.75.dp,
                                    if (isScrubbing) accent.copy(alpha = 0.65f) else colors.rule,
                                ),
                                RoundedCornerShape(if (isNightSpec) 10.dp else 6.dp),
                            )
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .background(accent, CircleShape),
                            )
                            Text(
                                text = "${activePoint.day} · ${formatValueWithUnit(activePoint.value, data.unit, decimals)}",
                                fontFamily = Obs.mono,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.ink,
                                style = tabularStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = if (isScrubbing) "Scrubbing" else "Drag / pinch",
                                fontFamily = Obs.mono,
                                fontSize = 10.sp,
                                color = if (isScrubbing) accent else colors.muted,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = activeDelta.summaryText,
                                fontFamily = Obs.mono,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = deltaColor,
                                style = tabularStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            val extraNote = activePoint.label?.takeIf {
                                it.isNotBlank() && it != formatValueWithUnit(activePoint.value, data.unit, decimals)
                            }
                            if (extraNote != null) {
                                Text(
                                    text = extraNote,
                                    fontFamily = Obs.mono,
                                    fontSize = 10.sp,
                                    color = colors.muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    // Band legend wrapped cleanly across two rows so narrow phones never collide.
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "Max ${formatValueWithUnit(windowStats.max, data.unit, decimals)}",
                                fontFamily = Obs.mono,
                                fontSize = 10.sp,
                                color = colors.muted,
                                style = tabularStyle,
                                maxLines = 1,
                                modifier = Modifier.weight(1f),
                            )
                            if (data.showAverageLine) {
                                val avgColor = if (isNightSpec) NIGHT_SPEC_AVERAGE_LINE else colors.ink2
                                val avgShape = RoundedCornerShape(5.dp)
                                Text(
                                    text = "Avg ${formatValueWithUnit(windowStats.mean, data.unit, decimals)}",
                                    modifier = Modifier
                                        .clip(avgShape)
                                        .background(avgColor.copy(alpha = if (isNightSpec) 0.24f else 0.12f))
                                        .border(BorderStroke(0.75.dp, avgColor.copy(alpha = 0.65f)), avgShape)
                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                    fontFamily = Obs.mono,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isNightSpec) colors.ink else colors.ink2,
                                    style = tabularStyle,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 10.dp, height = 6.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(accent.copy(alpha = if (isNightSpec) 0.24f else 0.18f)),
                            )
                            Text(
                                text = "Typical P25 to P75: ${formatNumber(windowStats.p25, decimals)} to ${formatNumber(windowStats.p75, decimals)}",
                                fontFamily = Obs.mono,
                                fontSize = 10.sp,
                                color = colors.muted,
                                style = tabularStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    AllTimeInteractiveCanvas(
                        points = renderPoints,
                        stats = windowStats,
                        unit = data.unit,
                        decimals = decimals,
                        accent = accent,
                        smoothCurve = smoothCurve,
                        showAverageLine = data.showAverageLine,
                        drawProgress = drawProgress.value,
                        scrubIndex = scrubIndex,
                        onScrubIndexChange = { scrubIndex = it },
                        onPinchZoom = { zoom ->
                            if (metricKey != null) {
                                if (zoom > 1.35f && viewRange != BiometricsViewRange.H24) {
                                    viewRange = BiometricsViewRange.entries[(viewRange.ordinal - 1).coerceAtLeast(0)]
                                    scrubIndex = null
                                } else if (zoom < 0.72f && viewRange != BiometricsViewRange.ALL) {
                                    viewRange = BiometricsViewRange.entries[(viewRange.ordinal + 1).coerceAtMost(BiometricsViewRange.entries.lastIndex)]
                                    scrubIndex = null
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = windowStats.startDay,
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = colors.muted,
                            style = tabularStyle,
                            maxLines = 1,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "Min ${formatValueWithUnit(windowStats.min, data.unit, decimals)}",
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = colors.muted,
                            style = tabularStyle,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Text(
                            text = windowStats.endDay,
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = colors.muted,
                            style = tabularStyle,
                            textAlign = TextAlign.End,
                            maxLines = 1,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                // 2x2 stat summary grid (replaces cramped 4-across tiles).
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .obsCard(padding = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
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
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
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
            }

            // Structured Full-Data Inspector rows (for DNA panels, Ring telemetry, Profile, or extra card metrics).
            if (data.detailRows.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .obsCard(padding = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "FULL DATA INSPECTOR",
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.sp,
                        color = colors.muted,
                    )
                    data.detailRows.forEachIndexed { idx, row ->
                        if (idx > 0) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(0.5.dp)
                                    .background(colors.rule.copy(alpha = 0.6f)),
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.Top,
                            ) {
                                Text(
                                    text = row.label,
                                    fontFamily = Obs.mono,
                                    fontSize = 12.sp,
                                    color = colors.ink2,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = row.value,
                                    fontFamily = Obs.mono,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.ink,
                                    style = tabularStyle,
                                    textAlign = TextAlign.End,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            row.detail?.takeIf { it.isNotBlank() }?.let { detail ->
                                Text(
                                    text = detail,
                                    fontFamily = Obs.prose,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                    color = colors.muted,
                                )
                            }
                        }
                    }
                }
            }

            // Empty state when neither time-series points nor inspector detailRows exist.
            if ((windowStats == null || renderPoints.isEmpty()) && data.detailRows.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .obsCard(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = data.emptyHint ?: "No history available for this metric yet.",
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
            }

            // Newest-first Full History Data Table below the chart.
            if (windowStats != null && windowStats.visible.isNotEmpty()) {
                val newestFirst = remember(windowStats.visible) { windowStats.visible.asReversed() }
                val totalRows = newestFirst.size
                val shownRows = if (showAllTableRows || totalRows <= INITIAL_HISTORY_TABLE_ROWS) {
                    newestFirst
                } else {
                    newestFirst.take(INITIAL_HISTORY_TABLE_ROWS)
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .obsCard(padding = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "RECORDED HISTORY ($totalRows)",
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 1.sp,
                            color = colors.muted,
                            maxLines = 1,
                        )
                        Text(
                            text = if (metricKey != null) {
                                "Newest first · Tap day for native sensor stream"
                            } else {
                                "Newest first · Tap row to inspect"
                            },
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = colors.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    for (pt in shownRows) {
                        val delta = AllTimeGraphEngine.deltaVsAverage(pt.value, windowStats.mean, decimals)
                        val rowDeltaColor = when {
                            delta.direction == 0 || data.higherIsBetter == null -> colors.muted
                            (delta.direction > 0) == data.higherIsBetter -> colors.good
                            else -> colors.bad
                        }
                        val matchingRenderIdx = renderPoints.indexOfFirst { it.day == pt.day }
                        val isRowSelected = scrubIndex != null && scrubIndex == matchingRenderIdx
                        val rowShape = RoundedCornerShape(6.dp)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(rowShape)
                                .background(
                                    if (isRowSelected) accent.copy(alpha = if (isNightSpec) 0.18f else 0.10f)
                                    else Color.Transparent
                                )
                                .clickable {
                                    if (metricKey != null) {
                                        drillDay = pt.day
                                        scrubIndex = null
                                    } else if (matchingRenderIdx >= 0) {
                                        scrubIndex = matchingRenderIdx
                                    }
                                }
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = pt.day,
                                fontFamily = Obs.mono,
                                fontSize = 12.sp,
                                color = if (isRowSelected) colors.ink else colors.ink2,
                                style = tabularStyle,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = formatValueWithUnit(pt.value, data.unit, decimals),
                                    fontFamily = Obs.mono,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.ink,
                                    style = tabularStyle,
                                )
                                Text(
                                    text = delta.shortPctText,
                                    fontFamily = Obs.mono,
                                    fontSize = 11.sp,
                                    color = rowDeltaColor,
                                    style = tabularStyle,
                                )
                            }
                        }
                    }

                    if (totalRows > INITIAL_HISTORY_TABLE_ROWS) {
                        val toggleShape = RoundedCornerShape(if (isNightSpec) 8.dp else 6.dp)
                        Text(
                            text = if (showAllTableRows) {
                                "Show latest $INITIAL_HISTORY_TABLE_ROWS rows"
                            } else {
                                "Show all $totalRows recorded rows"
                            },
                            modifier = Modifier
                                .clip(toggleShape)
                                .border(BorderStroke(1.dp, colors.rule), toggleShape)
                                .clickable(role = Role.Button) { showAllTableRows = !showAllTableRows }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            fontFamily = Obs.mono,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.link,
                        )
                    }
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
private fun NativeBiometricCanvas(
    series: NativeBiometricSeries,
    mean: Double,
    overallMin: Double,
    overallMax: Double,
    decimals: Int,
    accent: Color,
    smoothCurve: Boolean,
    drawProgress: Float,
    scrubIndex: Int?,
    onScrubIndexChange: (Int?) -> Unit,
    onPinchZoom: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val samples = series.samples
    val colors = Obs.colors
    val isNightSpec = Obs.isNightSpec
    val textMeasurer = rememberTextMeasurer()
    val latestScrub by rememberUpdatedState(scrubIndex)
    val latestOnScrub by rememberUpdatedState(onScrubIndexChange)
    val latestOnPinch by rememberUpdatedState(onPinchZoom)
    var pinchAccum by remember { mutableFloatStateOf(1f) }

    Canvas(
        modifier = modifier
            .pointerInput(samples) {
                if (samples.isEmpty()) return@pointerInput
                fun idxForX(x: Float): Int {
                    if (samples.size == 1) return 0
                    val leftPad = 42.dp.toPx()
                    val rightPad = 10.dp.toPx()
                    val plotW = max(1f, size.width - leftPad - rightPad)
                    val frac = ((x - leftPad) / plotW).coerceIn(0f, 1f)
                    return (frac * (samples.size - 1)).roundToInt().coerceIn(0, samples.lastIndex)
                }
                detectTapGestures { offset ->
                    val tapped = idxForX(offset.x)
                    latestOnScrub(if (latestScrub == tapped) null else tapped)
                }
            }
            .pointerInput(samples) {
                if (samples.isEmpty()) return@pointerInput
                fun idxForX(x: Float): Int {
                    if (samples.size == 1) return 0
                    val leftPad = 42.dp.toPx()
                    val rightPad = 10.dp.toPx()
                    val plotW = max(1f, size.width - leftPad - rightPad)
                    val frac = ((x - leftPad) / plotW).coerceIn(0f, 1f)
                    return (frac * (samples.size - 1)).roundToInt().coerceIn(0, samples.lastIndex)
                }
                detectHorizontalDragGestures(
                    onDragStart = { offset -> latestOnScrub(idxForX(offset.x)) },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        latestOnScrub(idxForX(change.position.x))
                    },
                )
            }
            .pointerInput(samples) {
                detectTransformGestures { _, _, zoom, _ ->
                    if (abs(zoom - 1f) > 0.02f) {
                        pinchAccum *= zoom
                        if (pinchAccum > 1.38f || pinchAccum < 0.70f) {
                            latestOnPinch(pinchAccum)
                            pinchAccum = 1f
                        }
                    }
                }
            },
    ) {
        if (samples.isEmpty()) return@Canvas
        val leftPad = 42.dp.toPx()
        val rightPad = 10.dp.toPx()
        val topPad = 18.dp.toPx()
        val botPad = 16.dp.toPx()
        val plotW = max(1f, size.width - leftPad - rightPad)
        val plotH = max(1f, size.height - topPad - botPad)

        val span = (overallMax - overallMin).let { if (it.isFinite() && it > 1e-6) it else max(abs(overallMin) * 0.1, 1.0) }
        val domMin = overallMin - span * 0.12
        val domMax = overallMax + span * 0.12
        val domSpan = max(1e-6, domMax - domMin)

        fun xFor(i: Int): Float = if (samples.size == 1) leftPad + plotW * 0.5f else leftPad + plotW * (i.toFloat() / samples.lastIndex.toFloat())
        fun yFor(v: Double): Float = topPad + plotH * (1f - ((v - domMin) / domSpan).toFloat().coerceIn(0f, 1f))

        // Horizontal gridlines + Y-axis labels
        val tickStyle = TextStyle(color = colors.muted, fontSize = 9.sp, fontFamily = Obs.mono, fontFeatureSettings = "tnum")
        for (frac in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
            val y = topPad + plotH * frac
            val valAtY = domMax - domSpan * frac
            drawLine(
                color = colors.rule.copy(alpha = if (isNightSpec) 0.35f else 0.55f),
                start = Offset(leftPad, y),
                end = Offset(size.width - rightPad, y),
                strokeWidth = 0.75.dp.toPx(),
            )
            if (frac == 0f || frac == 0.5f || frac == 1f) {
                val measured = textMeasurer.measure(formatNumber(valAtY, decimals), style = tickStyle)
                drawText(
                    textLayoutResult = measured,
                    topLeft = Offset((leftPad - measured.size.width - 5.dp.toPx()).coerceAtLeast(0f), y - measured.size.height / 2f),
                )
            }
        }

        // Mean dashed line
        if (mean.isFinite()) {
            val my = yFor(mean)
            drawLine(
                color = if (isNightSpec) NIGHT_SPEC_AVERAGE_LINE else colors.ink2.copy(alpha = 0.55f),
                start = Offset(leftPad, my),
                end = Offset(size.width - rightPad, my),
                strokeWidth = 1.1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(9f, 6f)),
            )
        }

        val clipRight = (leftPad + plotW * drawProgress.coerceIn(0f, 1f) + 6.dp.toPx()).coerceAtMost(size.width)
        val medOffsets = samples.mapIndexed { i, s -> Offset(xFor(i), yFor(s.median)) }

        clipRect(left = 0f, top = 0f, right = clipRight, bottom = size.height) {
            // Bucketed min-max outer ribbon + P25-P75 IQR ribbon
            if (series.mode == "bucketed" && samples.size >= 2) {
                val mmPath = Path().apply {
                    moveTo(xFor(0), yFor(samples[0].max))
                    for (i in 1 until samples.size) lineTo(xFor(i), yFor(samples[i].max))
                    for (i in samples.lastIndex downTo 0) lineTo(xFor(i), yFor(samples[i].min))
                    close()
                }
                drawPath(mmPath, color = accent.copy(alpha = 0.14f))

                val iqrPath = Path().apply {
                    moveTo(xFor(0), yFor(samples[0].p75))
                    for (i in 1 until samples.size) lineTo(xFor(i), yFor(samples[i].p75))
                    for (i in samples.lastIndex downTo 0) lineTo(xFor(i), yFor(samples[i].p25))
                    close()
                }
                drawPath(iqrPath, color = accent.copy(alpha = 0.28f))
            }

            if (medOffsets.size == 1) {
                val pt = medOffsets[0]
                drawCircle(accent.copy(alpha = 0.26f), radius = 11.dp.toPx(), center = pt)
                drawCircle(accent, radius = 4.5.dp.toPx(), center = pt)
            } else {
                val linePath = if (smoothCurve) monotonePath(medOffsets) else Path().apply {
                    moveTo(medOffsets[0].x, medOffsets[0].y)
                    for (i in 1 until medOffsets.size) lineTo(medOffsets[i].x, medOffsets[i].y)
                }
                if (series.mode != "bucketed") {
                    val areaPath = Path().apply {
                        addPath(linePath)
                        lineTo(medOffsets.last().x, topPad + plotH)
                        lineTo(medOffsets.first().x, topPad + plotH)
                        close()
                    }
                    drawPath(
                        path = areaPath,
                        brush = Brush.verticalGradient(
                            colors = listOf(accent.copy(alpha = 0.26f), Color.Transparent),
                            startY = topPad,
                            endY = topPad + plotH,
                        ),
                    )
                }
                drawPath(linePath, color = accent, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }

        // Crosshair + clamped floating callout bubble
        val hi = scrubIndex?.coerceIn(0, medOffsets.lastIndex)
        if (hi != null) {
            val pt = medOffsets[hi]
            val s = samples[hi]
            drawLine(colors.ink.copy(alpha = 0.65f), Offset(pt.x, topPad), Offset(pt.x, topPad + plotH), 1.dp.toPx())
            drawCircle(accent.copy(alpha = 0.30f), radius = 10.dp.toPx(), center = pt)
            drawCircle(accent, radius = 4.2.dp.toPx(), center = pt)
            drawCircle(colors.paper, radius = 1.8.dp.toPx(), center = pt)

            val labelText = "${formatNumber(s.median, decimals)} ${series.unit}".trim()
            val measured = textMeasurer.measure(labelText, TextStyle(color = colors.ink, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, fontFamily = Obs.mono))
            val bw = measured.size.width + 12.dp.toPx()
            val bh = measured.size.height + 6.dp.toPx()
            val bx = (pt.x - bw / 2f).coerceIn(leftPad, (size.width - rightPad - bw).coerceAtLeast(leftPad))
            val by = (topPad - bh - 2.dp.toPx()).coerceAtLeast(0f)
            drawRoundRect(
                color = if (isNightSpec) colors.surfaceElevated else colors.paper,
                topLeft = Offset(bx, by),
                size = Size(bw, bh),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(6.dp.toPx(), 6.dp.toPx()),
            )
            drawText(measured, topLeft = Offset(bx + 6.dp.toPx(), by + 3.dp.toPx()))
        }
    }
}

@Composable
private fun AllTimeInteractiveCanvas(
    points: List<AllTimePoint>,
    stats: AllTimeWindowStats,
    unit: String,
    decimals: Int,
    accent: Color,
    smoothCurve: Boolean,
    showAverageLine: Boolean,
    drawProgress: Float,
    scrubIndex: Int?,
    onScrubIndexChange: (Int?) -> Unit,
    onPinchZoom: (Float) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val isNightSpec = Obs.isNightSpec
    val textMeasurer = rememberTextMeasurer()
    val latestScrubIndex by rememberUpdatedState(scrubIndex)
    val latestOnScrubChange by rememberUpdatedState(onScrubIndexChange)
    val latestOnPinch by rememberUpdatedState(onPinchZoom)
    var pinchAccum by remember { mutableFloatStateOf(1f) }

    Canvas(
        modifier = modifier
            .pointerInput(points) {
                if (points.isEmpty()) return@pointerInput
                fun indexForX(x: Float): Int {
                    if (points.size == 1) return 0
                    val leftPad = 42.dp.toPx()
                    val rightPad = 10.dp.toPx()
                    val plotW = max(1f, size.width - leftPad - rightPad)
                    val frac = ((x - leftPad) / plotW).coerceIn(0f, 1f)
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
                    val leftPad = 42.dp.toPx()
                    val rightPad = 10.dp.toPx()
                    val plotW = max(1f, size.width - leftPad - rightPad)
                    val frac = ((x - leftPad) / plotW).coerceIn(0f, 1f)
                    return (frac * (points.size - 1)).roundToInt().coerceIn(0, points.lastIndex)
                }
                detectHorizontalDragGestures(
                    onDragStart = { offset -> latestOnScrubChange(indexForX(offset.x)) },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        latestOnScrubChange(indexForX(change.position.x))
                    },
                )
            }
            .pointerInput(points) {
                detectTransformGestures { _, _, zoom, _ ->
                    if (abs(zoom - 1f) > 0.02f) {
                        pinchAccum *= zoom
                        if (pinchAccum > 1.38f || pinchAccum < 0.70f) {
                            latestOnPinch(pinchAccum)
                            pinchAccum = 1f
                        }
                    }
                }
            },
    ) {
        if (points.isEmpty()) return@Canvas

        val leftPad = 42.dp.toPx()
        val rightPad = 10.dp.toPx()
        val padY = 18.dp.toPx()
        val plotW = max(1f, size.width - leftPad - rightPad)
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
            if (points.size == 1) return leftPad + plotW * 0.5f
            return leftPad + plotW * (index.toFloat() / (points.size - 1).toFloat())
        }

        // Horizontal gridlines + Y-axis labels.
        val tickStyle = TextStyle(color = colors.muted, fontSize = 9.sp, fontFamily = Obs.mono, fontFeatureSettings = "tnum")
        for (frac in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
            val y = padY + plotH * frac
            val valAtY = domainMax - domainSpan * frac
            drawLine(
                color = colors.rule.copy(alpha = if (isNightSpec) 0.40f else 0.55f),
                start = Offset(leftPad, y),
                end = Offset(size.width - rightPad, y),
                strokeWidth = 0.75.dp.toPx(),
            )
            if (frac == 0f || frac == 0.5f || frac == 1f) {
                val measured = textMeasurer.measure(formatNumber(valAtY, decimals), style = tickStyle)
                drawText(
                    textLayoutResult = measured,
                    topLeft = Offset((leftPad - measured.size.width - 5.dp.toPx()).coerceAtLeast(0f), y - measured.size.height / 2f),
                )
            }
        }

        // P25 to P75 typical-range band.
        val yP75 = yFor(stats.p75)
        val yP25 = yFor(stats.p25)
        val bandTop = minOf(yP75, yP25)
        val bandHeight = max(2.dp.toPx(), abs(yP25 - yP75))
        drawRect(
            color = accent.copy(alpha = if (isNightSpec) 0.15f else 0.10f),
            topLeft = Offset(leftPad, bandTop),
            size = Size(plotW, bandHeight),
        )

        // Prominent dashed Average line (#727778 in Night Spec, semantic rule/ink in Classic).
        if (showAverageLine && stats.mean.isFinite()) {
            val meanY = yFor(stats.mean)
            val avgLineColor = if (isNightSpec) NIGHT_SPEC_AVERAGE_LINE else colors.ink2.copy(alpha = 0.65f)
            drawLine(
                color = avgLineColor,
                start = Offset(leftPad, meanY),
                end = Offset(size.width - rightPad, meanY),
                strokeWidth = 1.4.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 7f)),
            )
        }

        val offsets = points.mapIndexed { idx, pt -> Offset(xFor(idx), yFor(pt.value)) }
        val clipRight = leftPad + plotW * drawProgress.coerceIn(0f, 1f) + 6.dp.toPx()

        clipRect(left = 0f, top = 0f, right = clipRight.coerceAtMost(size.width), bottom = size.height) {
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
                            accent.copy(alpha = if (isNightSpec) 0.28f else 0.16f),
                            Color.Transparent,
                        ),
                        startY = padY,
                        endY = baselineY,
                    ),
                )

                if (isNightSpec) {
                    drawPath(
                        path = linePath,
                        color = accent.copy(alpha = 0.22f),
                        style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }

                drawPath(
                    path = linePath,
                    color = accent,
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )

                if (offsets.size <= 35) {
                    for (pt in offsets) {
                        drawCircle(accent.copy(alpha = 0.88f), radius = 2.3.dp.toPx(), center = pt)
                    }
                }
            }
        }

        // Scrubber vertical crosshair + glowing selection dot + clamped callout bubble.
        val highlightIndex = scrubIndex?.coerceIn(0, offsets.lastIndex)
        if (highlightIndex != null) {
            val pt = offsets[highlightIndex]
            val p = points[highlightIndex]
            drawLine(
                color = colors.ink.copy(alpha = if (isNightSpec) 0.72f else 0.55f),
                start = Offset(pt.x, padY),
                end = Offset(pt.x, padY + plotH),
                strokeWidth = 1.1.dp.toPx(),
            )
            drawCircle(accent.copy(alpha = 0.30f), radius = 11.dp.toPx(), center = pt)
            drawCircle(accent, radius = 4.5.dp.toPx(), center = pt)
            drawCircle(colors.paper, radius = 2.dp.toPx(), center = pt)

            val labelText = formatValueWithUnit(p.value, unit, decimals)
            val measured = textMeasurer.measure(labelText, TextStyle(color = colors.ink, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, fontFamily = Obs.mono))
            val bw = measured.size.width + 12.dp.toPx()
            val bh = measured.size.height + 6.dp.toPx()
            val bx = (pt.x - bw / 2f).coerceIn(leftPad, (size.width - rightPad - bw).coerceAtLeast(leftPad))
            val by = (padY - bh - 2.dp.toPx()).coerceAtLeast(0f)
            drawRoundRect(
                color = if (isNightSpec) colors.surfaceElevated else colors.paper,
                topLeft = Offset(bx, by),
                size = Size(bw, bh),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(6.dp.toPx(), 6.dp.toPx()),
            )
            drawText(measured, topLeft = Offset(bx + 6.dp.toPx(), by + 3.dp.toPx()))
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
    val isNightSpec = Obs.isNightSpec
    val shape = RoundedCornerShape(if (isNightSpec) 10.dp else 6.dp)
    val bg = when {
        active && isNightSpec -> colors.accentAction
        active -> colors.ink
        isNightSpec -> colors.surfaceElevated
        else -> colors.paper
    }
    val borderColor = when {
        active && isNightSpec -> colors.accentAction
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

internal fun inferBiometricMetricKey(title: String, unit: String): String? {
    val t = title.lowercase(Locale.US)
    val u = unit.lowercase(Locale.US)
    val isTempDeltaOrDerived =
        "delta" in t || "offset" in t || "deviation" in t || "volatility" in t ||
            "drift" in t || "slope" in t || "spread" in t || "amplitude" in t ||
            "variability" in t || "q10" in t || "vs" in t || "change" in t ||
            "shift" in t || "±" in u || "/°" in u || "°f/" in u || "°c/" in u
    if (isTempDeltaOrDerived && ("temp" in t || "°c" in u || "°f" in u)) {
        return null
    }
    return when {
        "battery" in t -> "battery"
        "spo2" in t || "oxygen" in t || "blood oxygen" in t -> "spo2"
        "temp" in t || "°c" in u || "°f" in u -> "temp"
        "hrv" in t || "rmssd" in t -> "hrv"
        "ibi" in t || "inter-beat" in t -> "ibi"
        "workout" in t && ("hr" in t || "bpm" in u) -> "ehr"
        "heart rate" in t || "rhr" in t || "resting hr" in t || "lowest hr" in t || "bpm" in u -> "hr"
        "motion" in t || "movement" in t -> "motion"
        "met" in t -> "met"
        "sleep stage" in t -> "stages"
        else -> null
    }
}

internal fun parseNativeBiometricSeries(rawJson: String, metricKey: String): NativeBiometricSeries? {
    return try {
        val root = SummaryJson.parseToJsonElement(rawJson) as? JsonObject ?: return null
        val seriesObj = (root["series"] as? JsonObject)?.get(metricKey) as? JsonObject ?: return null
        val mode = (seriesObj["mode"] as? JsonPrimitive)?.content ?: return null
        val rawUnit = (seriesObj["unit"] as? JsonPrimitive)?.content ?: ""
        val isCelsiusTemp =
            metricKey == "temp" || rawUnit.equals("°C", ignoreCase = true) || rawUnit.equals("C", ignoreCase = true)
        val displayUnit = if (isCelsiusTemp) "°F" else rawUnit
        val conv: (Double) -> Double = if (isCelsiusTemp) { x -> Units.cToF(x) } else { x -> x }
        val label = (seriesObj["label"] as? JsonPrimitive)?.content ?: metricKey
        val total = (seriesObj["total_samples"] as? JsonPrimitive)?.longOrNull ?: 0L
        val decimated = (seriesObj["decimated"] as? JsonPrimitive)?.content == "true"
        val resolution = (root["resolution"] as? JsonPrimitive)?.content ?: "raw"
        val arr = seriesObj["points"] as? JsonArray ?: return null
        val samples = ArrayList<NativeBiometricSample>(arr.size)
        for (el in arr) {
            val o = el as? JsonObject ?: continue
            val t = (o["t"] as? JsonPrimitive)?.doubleOrNull?.toLong() ?: continue
            val local = (o["local"] as? JsonPrimitive)?.content ?: ""
            if (mode == "raw") {
                val v = (o["v"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }?.let(conv) ?: continue
                samples.add(NativeBiometricSample(t, local, v, v, v, v, v, v, 1))
            } else {
                val med = (o["median"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }?.let(conv) ?: continue
                val min = (o["min"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }?.let(conv) ?: med
                val p25 = (o["p25"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }?.let(conv) ?: min
                val p75 = (o["p75"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }?.let(conv) ?: med
                val max = (o["max"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }?.let(conv) ?: p75
                val mean = (o["mean"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() }?.let(conv) ?: med
                val count = (o["count"] as? JsonPrimitive)?.longOrNull?.toInt() ?: 1
                samples.add(NativeBiometricSample(t, local, med, min, p25, p75, max, mean, count))
            }
        }
        NativeBiometricSeries(metricKey, label, displayUnit, mode, resolution, total, decimated, samples)
    } catch (_: Throwable) {
        null
    }
}

private fun inferDecimalsFromValues(min: Double, max: Double): Int {
    val span = abs(max - min)
    return when {
        span < 2.0 -> 2
        span < 20.0 -> 1
        else -> 0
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
