package md.thomas.openoura.cards.core

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.platform.LocalDensity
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
import kotlinx.coroutines.launch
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
import java.time.format.DateTimeFormatter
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

enum class TrendAggregationMode(val label: String, val shortLabel: String) {
    NONE("None", "Off"),
    SMA("Moving Avg (SMA)", "SMA"),
    EMA("Exp. Avg (EMA)", "EMA"),
    ROLLING_MEDIAN("Rolling Median", "Median"),
    ROLLING_IQR("Rolling IQR Band", "IQR"),
    LINEAR_OLS("Linear Trend", "Linear"),
    MIN_MAX_ENVELOPE("Peak / Floor Band", "Min/Max"),
}

data class TrendOverlayResult(
    val line: List<Double?>,
    val lowerBand: List<Double?> = emptyList(),
    val upperBand: List<Double?> = emptyList(),
    val slopePerWeek: Double? = null,
    val windowLabel: String = "",
)

private val ZOOM_STEPS = listOf(0.5f, 1f, 2f, 4f, 8f)
private val DATE_JUMP_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d", Locale.US)
private val TREND_GOLD = Color(0xFFE6C27A)

internal fun recommendedTrendWindow(resolution: String, sampleCount: Int): Int {
    val base = when (resolution.lowercase(Locale.US)) {
        "raw" -> 25
        "1m" -> 30
        "5m" -> 12
        "15m" -> 16
        "1h" -> 24
        "1d" -> 7
        else -> 12
    }
    return base.coerceAtMost((sampleCount / 3).coerceAtLeast(3)).coerceAtLeast(3)
}

internal object TrendOverlayEngine {
    fun compute(
        timestampsSec: List<Long>,
        values: List<Double>,
        mode: TrendAggregationMode,
        windowCount: Int,
    ): TrendOverlayResult {
        if (mode == TrendAggregationMode.NONE || values.isEmpty() || timestampsSec.size != values.size) {
            return TrendOverlayResult(emptyList())
        }
        val n = values.size
        val w = windowCount.coerceIn(3, 45)
        val minRequired = minOf(3, n)
        return when (mode) {
            TrendAggregationMode.NONE -> TrendOverlayResult(emptyList())
            TrendAggregationMode.SMA -> {
                val line = arrayOfNulls<Double>(n)
                var sum = 0.0
                var count = 0
                val ring = ArrayDeque<Double>()
                for (i in 0 until n) {
                    val v = values[i]
                    if (v.isFinite()) {
                        ring.addLast(v)
                        sum += v
                        count++
                        if (ring.size > w) {
                            sum -= ring.removeFirst()
                            count--
                        }
                    }
                    if (count >= minRequired) {
                        line[i] = sum / count.toDouble()
                    }
                }
                TrendOverlayResult(line = line.toList(), windowLabel = "SMA($w)")
            }
            TrendAggregationMode.EMA -> {
                val line = arrayOfNulls<Double>(n)
                val alpha = 2.0 / (w.toDouble() + 1.0)
                var prev: Double? = null
                for (i in 0 until n) {
                    val v = values[i]
                    if (!v.isFinite()) continue
                    val next = if (prev == null) v else alpha * v + (1.0 - alpha) * prev
                    prev = next
                    line[i] = next
                }
                TrendOverlayResult(line = line.toList(), windowLabel = "EMA($w)")
            }
            TrendAggregationMode.ROLLING_MEDIAN,
            TrendAggregationMode.ROLLING_IQR,
            TrendAggregationMode.MIN_MAX_ENVELOPE,
            -> {
                val line = arrayOfNulls<Double>(n)
                val lower = if (mode == TrendAggregationMode.ROLLING_MEDIAN) emptyList() else MutableList<Double?>(n) { null }
                val upper = if (mode == TrendAggregationMode.ROLLING_MEDIAN) emptyList() else MutableList<Double?>(n) { null }
                val buf = ArrayList<Double>(w)
                for (i in 0 until n) {
                    val start = (i - w + 1).coerceAtLeast(0)
                    buf.clear()
                    for (j in start..i) {
                        val v = values[j]
                        if (v.isFinite()) buf.add(v)
                    }
                    if (buf.size < minRequired) continue
                    buf.sort()
                    line[i] = pctSorted(buf, 50.0)
                    if (mode == TrendAggregationMode.ROLLING_IQR) {
                        (lower as MutableList<Double?>)[i] = pctSorted(buf, 25.0)
                        (upper as MutableList<Double?>)[i] = pctSorted(buf, 75.0)
                    } else if (mode == TrendAggregationMode.MIN_MAX_ENVELOPE) {
                        (lower as MutableList<Double?>)[i] = buf.first()
                        (upper as MutableList<Double?>)[i] = buf.last()
                    }
                }
                val lbl = when (mode) {
                    TrendAggregationMode.ROLLING_MEDIAN -> "Median($w)"
                    TrendAggregationMode.ROLLING_IQR -> "IQR($w)"
                    else -> "Min/Max($w)"
                }
                TrendOverlayResult(line = line.toList(), lowerBand = lower, upperBand = upper, windowLabel = lbl)
            }
            TrendAggregationMode.LINEAR_OLS -> {
                val validIdx = ArrayList<Int>(n)
                for (i in 0 until n) {
                    if (values[i].isFinite()) validIdx.add(i)
                }
                if (validIdx.size < 3) return TrendOverlayResult(emptyList(), windowLabel = "Linear")
                val t0 = timestampsSec[validIdx.first()]
                val spanDays = (timestampsSec[validIdx.last()] - t0).toDouble() / 86_400.0
                if (spanDays < 0.25) return TrendOverlayResult(emptyList(), windowLabel = "Linear")
                var sumX = 0.0
                var sumY = 0.0
                for (idx in validIdx) {
                    sumX += (timestampsSec[idx] - t0).toDouble() / 86_400.0
                    sumY += values[idx]
                }
                val m = validIdx.size.toDouble()
                val mx = sumX / m
                val my = sumY / m
                var num = 0.0
                var den = 0.0
                for (idx in validIdx) {
                    val dx = (timestampsSec[idx] - t0).toDouble() / 86_400.0 - mx
                    num += dx * (values[idx] - my)
                    den += dx * dx
                }
                if (den <= 1e-9) return TrendOverlayResult(emptyList(), windowLabel = "Linear")
                val slopePerDay = num / den
                val intercept = my - slopePerDay * mx
                val line = List(n) { i ->
                    val x = (timestampsSec[i] - t0).toDouble() / 86_400.0
                    intercept + slopePerDay * x
                }
                TrendOverlayResult(line = line, slopePerWeek = slopePerDay * 7.0, windowLabel = "Linear OLS")
            }
        }
    }

    private fun pctSorted(sorted: List<Double>, p: Double): Double {
        if (sorted.isEmpty()) return 0.0
        if (sorted.size == 1) return sorted[0]
        val idx = (p / 100.0) * (sorted.size - 1)
        val lo = floor(idx).toInt().coerceIn(0, sorted.lastIndex)
        val hi = ceil(idx).toInt().coerceIn(0, sorted.lastIndex)
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (idx - lo)
    }
}

private fun dpPerDayForResolution(resolution: String): Float = when (resolution.lowercase(Locale.US)) {
    "raw" -> 420f
    "1m" -> 420f
    "5m" -> 280f
    "15m" -> 180f
    "1h" -> 96f
    "1d" -> 42f
    else -> 180f
}

private fun gapThresholdForResolution(resolution: String): Long = when (resolution.lowercase(Locale.US)) {
    "raw" -> 1_800L
    "1m" -> 900L
    "5m" -> 2_700L
    "15m" -> 7_200L
    "1h" -> 14_400L
    "1d" -> 172_800L
    else -> 7_200L
}

private fun parseCatalogBounds(rawJson: String): Pair<Long, Long>? = runCatching {
    val root = SummaryJson.parseToJsonElement(rawJson) as? JsonObject ?: return null
    val e = (root["earliest_unix"] as? JsonPrimitive)?.longOrNull ?: return null
    val l = (root["latest_unix"] as? JsonPrimitive)?.longOrNull ?: return null
    if (e > 0L && l >= e) e to l else null
}.getOrNull()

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
    var trendMode by remember(data.title) { mutableStateOf(TrendAggregationMode.NONE) }
    var zoomStepIdx by remember(data.title) { mutableStateOf(1) } // 1x un-squished timeline
    val zoomScale = ZOOM_STEPS[zoomStepIdx]
    var drillDay by remember(data.title) { mutableStateOf<String?>(null) }
    var smoothCurve by remember { mutableStateOf(false) }
    var showAllTableRows by remember(viewRange, data.title) { mutableStateOf(false) }

    val selectedRange = viewRange.legacyRange
    val fullStats = remember(data.points) { AllTimeGraphEngine.slice(data.points, AllTimeRange.ALL) }
    val windowStats = remember(data.points, selectedRange) { AllTimeGraphEngine.slice(data.points, selectedRange) }
    val renderPoints = remember(windowStats) {
        windowStats?.let { AllTimeGraphEngine.downsampleForRender(it.visible, maxBuckets = 2000) } ?: emptyList()
    }
    var scrubIndex by remember(viewRange, drillDay, resChoice, data.points) { mutableStateOf<Int?>(null) }

    var catalogBounds by remember(metricKey) { mutableStateOf<Pair<Long, Long>?>(null) }
    LaunchedEffect(metricKey) {
        if (metricKey != null) {
            catalogBounds = withContext(Dispatchers.IO) {
                parseCatalogBounds(Core.biometricsCatalog(context))
            }
        } else {
            catalogBounds = null
        }
    }

    var nativeSeries by remember(data.title, viewRange, drillDay, resChoice) {
        mutableStateOf<NativeBiometricSeries?>(null)
    }
    var nativeLoading by remember(data.title, viewRange, drillDay, resChoice) {
        mutableStateOf(false)
    }

    val wantsNative = metricKey != null

    LaunchedEffect(metricKey, wantsNative, viewRange, drillDay, resChoice, catalogBounds) {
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
                val daysBack = viewRange.days
                if (daysBack != null) {
                    val anchorEnd = catalogBounds?.second ?: Instant.now().epochSecond
                    val rawStart = anchorEnd - daysBack.toLong() * 86_400L
                    val clampedStart = catalogBounds?.first?.let { maxOf(it, rawStart) } ?: rawStart
                    clampedStart to anchorEnd
                } else {
                    (catalogBounds?.first ?: 0L) to (catalogBounds?.second ?: 0L)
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
                maxPoints = 12_000u,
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
                // Row 1: Range pills (24H | 7D | 30D | 90D | 1Y | ALL) + Sharp/Smooth toggle.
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
                    ExplorerPill(
                        label = if (smoothCurve) "Smooth" else "Sharp",
                        active = false,
                        accentBorder = isNightSpec,
                        onClick = { smoothCurve = !smoothCurve },
                    )
                }

                // Row 2: Direct Granularity pills (native sensors) + Horizontal Timeline Zoom pills.
                val showZoomControls = metricKey != null || renderPoints.size > 21
                if (metricKey != null || showZoomControls) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (metricKey != null) {
                            for (choice in BiometricsResolutionChoice.entries) {
                                val label = if (choice == BiometricsResolutionChoice.AUTO && activeNative != null && resChoice == BiometricsResolutionChoice.AUTO) {
                                    "AUTO (${activeNative.resolution})"
                                } else {
                                    choice.badge
                                }
                                ExplorerPill(
                                    label = label,
                                    active = resChoice == choice,
                                    accentBorder = resChoice == choice,
                                    onClick = {
                                        resChoice = choice
                                        scrubIndex = null
                                    },
                                )
                            }
                        }
                        if (showZoomControls) {
                            ExplorerPill(
                                label = "−",
                                active = false,
                                onClick = { zoomStepIdx = (zoomStepIdx - 1).coerceAtLeast(0) },
                            )
                            val zoomLabel = if (zoomScale == 0.5f) "0.5×" else "${zoomScale.toInt()}×"
                            ExplorerPill(
                                label = zoomLabel,
                                active = true,
                                onClick = { zoomStepIdx = 1 },
                            )
                            ExplorerPill(
                                label = "+",
                                active = false,
                                onClick = { zoomStepIdx = (zoomStepIdx + 1).coerceAtMost(ZOOM_STEPS.lastIndex) },
                            )
                        }
                    }
                }

                // Row 3: Trend Aggregation Overlay pills (works for both native and daily charts).
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Trend:",
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = colors.muted,
                        maxLines = 1,
                    )
                    for (mode in TrendAggregationMode.entries) {
                        ExplorerPill(
                            label = mode.shortLabel,
                            active = trendMode == mode,
                            accentBorder = trendMode == mode && mode != TrendAggregationMode.NONE,
                            onClick = { trendMode = mode },
                        )
                    }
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
                val activeIdx = scrubIndex?.coerceIn(0, samples.lastIndex)
                val activeSample = activeIdx?.let { samples[it] } ?: samples.last()
                val isScrubbing = activeIdx != null
                val nativeDec = if (activeNative.unit == "°F" || activeNative.unit == "°C") 1 else inferDecimalsFromValues(nMin, nMax)
                val trendOverlay = remember(samples, trendMode, activeNative.resolution) {
                    val w = recommendedTrendWindow(activeNative.resolution, samples.size)
                    TrendOverlayEngine.compute(
                        timestampsSec = samples.map { it.t },
                        values = samples.map { it.median },
                        mode = trendMode,
                        windowCount = w,
                    )
                }
                val overlayAtActive = activeIdx?.let { trendOverlay.line.getOrNull(it) } ?: trendOverlay.line.lastOrNull()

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
                            if (trendOverlay.slopePerWeek != null) {
                                val sl = trendOverlay.slopePerWeek
                                val sign = if (sl >= 0.0) "+" else ""
                                Text(
                                    text = "$sign${formatNumber(sl, 2)} ${activeNative.unit}/wk",
                                    fontFamily = Obs.mono,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isNightSpec) TREND_GOLD else colors.ink2,
                                    style = tabularStyle,
                                    maxLines = 1,
                                )
                            } else {
                                Text(
                                    text = if (isScrubbing) "Inspecting" else "${activeNative.mode.uppercase(Locale.US)} · ${activeNative.resolution}",
                                    fontFamily = Obs.mono,
                                    fontSize = 10.sp,
                                    color = if (isScrubbing) accent else colors.muted,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                        val subLine = buildString {
                            if (activeNative.mode == "bucketed" && activeSample.count > 1) {
                                append("${activeSample.localLabel} · min ${formatNumber(activeSample.min, nativeDec)} · max ${formatNumber(activeSample.max, nativeDec)} (n=${activeSample.count})")
                            } else {
                                append("${activeSample.localLabel} · ${activeNative.totalSamples} native pts")
                            }
                            if (trendMode != TrendAggregationMode.NONE && overlayAtActive != null && overlayAtActive.isFinite()) {
                                append(" · ${trendOverlay.windowLabel} ${formatValueWithUnit(overlayAtActive, activeNative.unit, nativeDec)}")
                            }
                        }
                        Text(
                            text = subLine,
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = colors.muted,
                            style = tabularStyle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    ScrollableNativeBiometricChart(
                        series = activeNative,
                        mean = nMean,
                        overallMin = nMin,
                        overallMax = nMax,
                        decimals = nativeDec,
                        accent = accent,
                        smoothCurve = smoothCurve,
                        drawProgress = drawProgress.value,
                        zoomScale = zoomScale,
                        trendOverlay = trendOverlay,
                        scrubIndex = scrubIndex,
                        onScrubIndexChange = { scrubIndex = it },
                        modifier = Modifier.fillMaxWidth(),
                    )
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
                val activePointIdx = scrubIndex?.coerceIn(0, renderPoints.lastIndex)
                val activePoint = activePointIdx?.let { renderPoints[it] } ?: renderPoints.last()
                val isScrubbing = activePointIdx != null
                val activeDelta = remember(activePoint, windowStats.mean, decimals) {
                    AllTimeGraphEngine.deltaVsAverage(activePoint.value, windowStats.mean, decimals)
                }
                val dailyTrendOverlay = remember(renderPoints, trendMode) {
                    val zone = ZoneId.systemDefault()
                    val ts = renderPoints.mapIndexed { idx, p ->
                        runCatching { LocalDate.parse(p.day).atStartOfDay(zone).toEpochSecond() }
                            .getOrElse { idx.toLong() * 86_400L }
                    }
                    val w = recommendedTrendWindow("1d", renderPoints.size)
                    TrendOverlayEngine.compute(ts, renderPoints.map { it.value }, trendMode, w)
                }
                val dailyOverlayAtActive = activePointIdx?.let { dailyTrendOverlay.line.getOrNull(it) } ?: dailyTrendOverlay.line.lastOrNull()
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
                                text = if (isScrubbing) "Inspecting" else if (renderPoints.size > 21) "Swipe ↔ · Tap" else "Tap / hold",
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
                            val summaryLine = buildString {
                                append(activeDelta.summaryText)
                                if (trendMode != TrendAggregationMode.NONE && dailyOverlayAtActive != null && dailyOverlayAtActive.isFinite()) {
                                    append(" · ${dailyTrendOverlay.windowLabel} ${formatValueWithUnit(dailyOverlayAtActive, data.unit, decimals)}")
                                }
                            }
                            Text(
                                text = summaryLine,
                                fontFamily = Obs.mono,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = deltaColor,
                                style = tabularStyle,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (dailyTrendOverlay.slopePerWeek != null) {
                                val sl = dailyTrendOverlay.slopePerWeek
                                val sign = if (sl >= 0.0) "+" else ""
                                Text(
                                    text = "$sign${formatNumber(sl, 2)} ${data.unit}/wk",
                                    fontFamily = Obs.mono,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isNightSpec) TREND_GOLD else colors.ink2,
                                    style = tabularStyle,
                                    maxLines = 1,
                                )
                            } else {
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

                    ScrollableDailyChart(
                        points = renderPoints,
                        stats = windowStats,
                        unit = data.unit,
                        decimals = decimals,
                        accent = accent,
                        smoothCurve = smoothCurve,
                        showAverageLine = data.showAverageLine,
                        drawProgress = drawProgress.value,
                        zoomScale = zoomScale,
                        trendOverlay = dailyTrendOverlay,
                        scrubIndex = scrubIndex,
                        onScrubIndexChange = { scrubIndex = it },
                        modifier = Modifier.fillMaxWidth(),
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
private fun ScrollableNativeBiometricChart(
    series: NativeBiometricSeries,
    mean: Double,
    overallMin: Double,
    overallMax: Double,
    decimals: Int,
    accent: Color,
    smoothCurve: Boolean,
    drawProgress: Float,
    zoomScale: Float,
    trendOverlay: TrendOverlayResult,
    scrubIndex: Int?,
    onScrubIndexChange: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val samples = series.samples
    if (samples.isEmpty()) return
    val colors = Obs.colors
    val isNightSpec = Obs.isNightSpec
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    val zone = remember { ZoneId.systemDefault() }
    val latestScrub by rememberUpdatedState(scrubIndex)
    val latestOnScrub by rememberUpdatedState(onScrubIndexChange)

    val minT = samples.first().t
    val maxT = maxOf(samples.last().t, minT + 60L)
    val tSpan = (maxT - minT).toDouble().coerceAtLeast(60.0)
    val spanDays = (tSpan / 86_400.0).coerceAtLeast(0.25)
    val dpPerDay = dpPerDayForResolution(series.resolution) * zoomScale
    val gapThreshold = gapThresholdForResolution(series.resolution)

    val span = (overallMax - overallMin).let { if (it.isFinite() && it > 1e-6) it else max(abs(overallMin) * 0.1, 1.0) }
    val domMin = overallMin - span * 0.12
    val domMax = overallMax + span * 0.12
    val domSpan = max(1e-6, domMax - domMin)

    val dayAnchors = remember(samples, zone) {
        val seen = LinkedHashMap<LocalDate, Long>()
        for (s in samples) {
            val ld = Instant.ofEpochSecond(s.t).atZone(zone).toLocalDate()
            seen.putIfAbsent(ld, s.t)
        }
        seen.entries.toList()
    }

    val chartHeight = 252.dp
    val yAxisWidth = 44.dp
    val topPadDp = 18.dp
    val botPadDp = 26.dp

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val viewportPlotDp = (maxWidth - yAxisWidth).coerceAtLeast(160.dp)
            val canvasWidthDp = (spanDays * dpPerDay).toFloat().dp.coerceIn(viewportPlotDp, 28_000.dp)
            val canvasWidthPx = with(density) { canvasWidthDp.toPx() }.coerceAtLeast(1f)
            val viewportPx = with(density) { viewportPlotDp.toPx() }.coerceAtLeast(1f)

            LaunchedEffect(series.metricKey, series.resolution, series.totalSamples, samples.size, zoomScale) {
                if (scrollState.maxValue > 0) {
                    scrollState.scrollTo(scrollState.maxValue)
                }
            }

            fun xForTime(t: Long): Float = (((t - minT).toDouble() / tSpan).toFloat().coerceIn(0f, 1f)) * canvasWidthPx

            fun nearestSampleIndex(localX: Float): Int {
                val targetT = minT + ((localX / canvasWidthPx).coerceIn(0f, 1f) * tSpan).toLong()
                var lo = 0
                var hi = samples.lastIndex
                while (lo < hi) {
                    val mid = (lo + hi) ushr 1
                    if (samples[mid].t < targetT) lo = mid + 1 else hi = mid
                }
                if (lo > 0 && abs(samples[lo - 1].t - targetT) <= abs(samples[lo].t - targetT)) {
                    return lo - 1
                }
                return lo
            }

            Row(modifier = Modifier.fillMaxWidth()) {
                // Pinned left Y-axis ticks (always visible while scrolling dates).
                Box(
                    modifier = Modifier
                        .width(yAxisWidth)
                        .height(chartHeight),
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val topPad = topPadDp.toPx()
                        val botPad = botPadDp.toPx()
                        val plotH = max(1f, size.height - topPad - botPad)
                        val tickStyle = TextStyle(color = colors.muted, fontSize = 9.sp, fontFamily = Obs.mono, fontFeatureSettings = "tnum")
                        for (frac in listOf(0f, 0.5f, 1f)) {
                            val y = topPad + plotH * frac
                            val v = domMax - domSpan * frac
                            val measured = textMeasurer.measure(formatNumber(v, decimals), style = tickStyle)
                            drawText(
                                measured,
                                topLeft = Offset((size.width - measured.size.width - 5.dp.toPx()).coerceAtLeast(0f), y - measured.size.height / 2f),
                            )
                        }
                    }
                }

                // Horizontally scrollable lossless timeline canvas with binary-search culling.
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(chartHeight)
                        .horizontalScroll(scrollState),
                ) {
                    Canvas(
                        modifier = Modifier
                            .width(canvasWidthDp)
                            .height(chartHeight)
                            .pointerInput(samples, canvasWidthPx) {
                                detectTapGestures { offset ->
                                    val tapped = nearestSampleIndex(offset.x)
                                    latestOnScrub(if (latestScrub == tapped) null else tapped)
                                }
                            }
                            .pointerInput(samples, canvasWidthPx) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { offset -> latestOnScrub(nearestSampleIndex(offset.x)) },
                                    onDrag = { change, _ ->
                                        change.consume()
                                        latestOnScrub(nearestSampleIndex(change.position.x))
                                    },
                                )
                            },
                    ) {
                        val topPad = topPadDp.toPx()
                        val botPad = botPadDp.toPx()
                        val plotH = max(1f, size.height - topPad - botPad)
                        val scrollX = scrollState.value.toFloat()
                        val visLeft = (scrollX - 60f).coerceAtLeast(0f)
                        val visRight = (scrollX + viewportPx + 60f).coerceAtMost(size.width)
                        val visMinT = minT + ((visLeft / canvasWidthPx) * tSpan).toLong()
                        val visMaxT = minT + ((visRight / canvasWidthPx) * tSpan).toLong()

                        fun yFor(v: Double): Float =
                            topPad + plotH * (1f - ((v - domMin) / domSpan).toFloat().coerceIn(0f, 1f))

                        // Horizontal gridlines clipped to visible window.
                        for (frac in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
                            val y = topPad + plotH * frac
                            drawLine(
                                color = colors.rule.copy(alpha = if (isNightSpec) 0.35f else 0.55f),
                                start = Offset(visLeft, y),
                                end = Offset(visRight, y),
                                strokeWidth = 0.75.dp.toPx(),
                            )
                        }

                        // Local midnight date dividers & time ticks inside visible range.
                        val labelStyle = TextStyle(color = colors.muted, fontSize = 9.sp, fontFamily = Obs.mono, fontFeatureSettings = "tnum")
                        val startDate = Instant.ofEpochSecond(visMinT).atZone(zone).toLocalDate()
                        val endDate = Instant.ofEpochSecond(visMaxT).atZone(zone).toLocalDate().plusDays(1)
                        val totalDates = java.time.temporal.ChronoUnit.DAYS.between(startDate, endDate).coerceAtLeast(1)
                        val dayStep = when {
                            dpPerDay >= 42f -> 1L
                            dpPerDay >= 18f -> 2L
                            dpPerDay >= 8f -> 7L
                            else -> (totalDates / 6L).coerceAtLeast(7L)
                        }
                        var dCur = startDate
                        while (!dCur.isAfter(endDate)) {
                            val midnight = dCur.atStartOfDay(zone).toEpochSecond()
                            if (midnight in visMinT..visMaxT) {
                                val mx = xForTime(midnight)
                                drawLine(
                                    color = colors.rule.copy(alpha = 0.65f),
                                    start = Offset(mx, topPad),
                                    end = Offset(mx, topPad + plotH),
                                    strokeWidth = 0.9.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5f, 5f)),
                                )
                                val lbl = textMeasurer.measure(dCur.format(DATE_JUMP_FMT), style = labelStyle)
                                drawText(lbl, topLeft = Offset((mx + 3.dp.toPx()).coerceAtMost(size.width - lbl.size.width), topPad + plotH + 6.dp.toPx()))
                            }
                            if (dpPerDay >= 180f) {
                                for (hr in listOf(6, 12, 18)) {
                                    val ht = dCur.atTime(hr, 0).atZone(zone).toEpochSecond()
                                    if (ht in visMinT..visMaxT) {
                                        val hx = xForTime(ht)
                                        val hText = if (hr == 12) "12p" else if (hr < 12) "${hr}a" else "${hr - 12}p"
                                        val hm = textMeasurer.measure(hText, style = labelStyle.copy(fontSize = 8.sp))
                                        drawText(hm, topLeft = Offset((hx - hm.size.width / 2f).coerceIn(0f, size.width - hm.size.width), topPad + plotH + 6.dp.toPx()))
                                    }
                                }
                            }
                            dCur = dCur.plusDays(dayStep)
                        }

                        // Dashed overall mean line.
                        if (mean.isFinite()) {
                            val my = yFor(mean)
                            drawLine(
                                color = if (isNightSpec) NIGHT_SPEC_AVERAGE_LINE else colors.ink2.copy(alpha = 0.55f),
                                start = Offset(visLeft, my),
                                end = Offset(visRight, my),
                                strokeWidth = 1.dp.toPx(),
                                pathEffect = PathEffect.dashPathEffect(floatArrayOf(9f, 6f)),
                            )
                        }

                        // Binary-search visible sample range with 1-sample bleed on each side.
                        var loIdx = 0
                        var hiIdx = samples.lastIndex
                        while (loIdx < hiIdx) {
                            val mid = (loIdx + hiIdx) ushr 1
                            if (samples[mid].t < visMinT) loIdx = mid + 1 else hiIdx = mid
                        }
                        val firstVis = (loIdx - 1).coerceAtLeast(0)
                        loIdx = firstVis
                        hiIdx = samples.lastIndex
                        while (loIdx < hiIdx) {
                            val mid = (loIdx + hiIdx + 1) ushr 1
                            if (samples[mid].t > visMaxT) hiIdx = mid - 1 else loIdx = mid
                        }
                        val lastVis = (loIdx + 1).coerceAtMost(samples.lastIndex)

                        val clipRight = (visLeft + (visRight - visLeft) * drawProgress.coerceIn(0f, 1f) + 6.dp.toPx()).coerceAtMost(size.width)
                        clipRect(left = visLeft, top = 0f, right = clipRight, bottom = size.height) {
                            // Partition visible slice into contiguous non-gapped segments.
                            val segments = ArrayList<IntRange>()
                            var segStart = firstVis
                            for (i in (firstVis + 1)..lastVis) {
                                if (samples[i].t - samples[i - 1].t > gapThreshold) {
                                    segments.add(segStart until i)
                                    segStart = i
                                }
                            }
                            if (firstVis <= lastVis) {
                                segments.add(segStart..lastVis)
                            }

                            for (seg in segments) {
                                if (seg.isEmpty()) continue
                                val sFirst = seg.first
                                val sLast = seg.last
                                if (series.mode == "bucketed" && sLast > sFirst) {
                                    val mmPath = Path().apply {
                                        moveTo(xForTime(samples[sFirst].t), yFor(samples[sFirst].max))
                                        for (i in (sFirst + 1)..sLast) lineTo(xForTime(samples[i].t), yFor(samples[i].max))
                                        for (i in sLast downTo sFirst) lineTo(xForTime(samples[i].t), yFor(samples[i].min))
                                        close()
                                    }
                                    drawPath(mmPath, color = accent.copy(alpha = 0.14f))

                                    val iqrPath = Path().apply {
                                        moveTo(xForTime(samples[sFirst].t), yFor(samples[sFirst].p75))
                                        for (i in (sFirst + 1)..sLast) lineTo(xForTime(samples[i].t), yFor(samples[i].p75))
                                        for (i in sLast downTo sFirst) lineTo(xForTime(samples[i].t), yFor(samples[i].p25))
                                        close()
                                    }
                                    drawPath(iqrPath, color = accent.copy(alpha = 0.28f))
                                }

                                val offsets = ArrayList<Offset>(sLast - sFirst + 1)
                                for (i in sFirst..sLast) offsets.add(Offset(xForTime(samples[i].t), yFor(samples[i].median)))
                                if (offsets.size == 1) {
                                    drawCircle(accent, radius = 3.5.dp.toPx(), center = offsets[0])
                                } else {
                                    val linePath = if (smoothCurve) monotonePath(offsets) else Path().apply {
                                        moveTo(offsets[0].x, offsets[0].y)
                                        for (k in 1 until offsets.size) lineTo(offsets[k].x, offsets[k].y)
                                    }
                                    drawPath(linePath, color = accent, style = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                                }
                            }

                            // Render Trend Overlay band + line (gold in Night Spec, crisp ink in Classic).
                            val overlayColor = if (isNightSpec) TREND_GOLD else colors.ink
                            if (trendOverlay.lowerBand.size == samples.size && trendOverlay.upperBand.size == samples.size) {
                                val bandRun = ArrayList<Int>()
                                fun flushBand() {
                                    if (bandRun.size >= 2) {
                                        val bp = Path().apply {
                                            moveTo(xForTime(samples[bandRun.first()].t), yFor(trendOverlay.upperBand[bandRun.first()]!!))
                                            for (k in 1 until bandRun.size) {
                                                val idx = bandRun[k]
                                                lineTo(xForTime(samples[idx].t), yFor(trendOverlay.upperBand[idx]!!))
                                            }
                                            for (k in bandRun.lastIndex downTo 0) {
                                                val idx = bandRun[k]
                                                lineTo(xForTime(samples[idx].t), yFor(trendOverlay.lowerBand[idx]!!))
                                            }
                                            close()
                                        }
                                        drawPath(bp, color = overlayColor.copy(alpha = if (isNightSpec) 0.20f else 0.14f))
                                    }
                                    bandRun.clear()
                                }
                                for (i in firstVis..lastVis) {
                                    val lo = trendOverlay.lowerBand[i]
                                    val hi = trendOverlay.upperBand[i]
                                    if (lo != null && hi != null && (bandRun.isEmpty() || samples[i].t - samples[i - 1].t <= gapThreshold)) {
                                        bandRun.add(i)
                                    } else {
                                        flushBand()
                                        if (lo != null && hi != null) bandRun.add(i)
                                    }
                                }
                                flushBand()
                            }
                            if (trendOverlay.line.size == samples.size) {
                                val tPath = Path()
                                var started = false
                                for (i in firstVis..lastVis) {
                                    val tv = trendOverlay.line[i]
                                    if (tv == null || !tv.isFinite()) {
                                        started = false
                                        continue
                                    }
                                    if (started && i > firstVis && samples[i].t - samples[i - 1].t > gapThreshold) {
                                        started = false
                                    }
                                    val pt = Offset(xForTime(samples[i].t), yFor(tv))
                                    if (!started) {
                                        tPath.moveTo(pt.x, pt.y)
                                        started = true
                                    } else {
                                        tPath.lineTo(pt.x, pt.y)
                                    }
                                }
                                drawPath(tPath, color = overlayColor, style = Stroke(width = 2.1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                            }
                        }

                        // Inspection crosshair + clamped callout bubble.
                        val hi = scrubIndex?.coerceIn(0, samples.lastIndex)
                        if (hi != null) {
                            val s = samples[hi]
                            val px = xForTime(s.t)
                            val py = yFor(s.median)
                            drawLine(colors.ink.copy(alpha = 0.65f), Offset(px, topPad), Offset(px, topPad + plotH), 1.dp.toPx())
                            drawCircle(accent.copy(alpha = 0.30f), radius = 10.dp.toPx(), center = Offset(px, py))
                            drawCircle(accent, radius = 4.2.dp.toPx(), center = Offset(px, py))
                            drawCircle(colors.paper, radius = 1.8.dp.toPx(), center = Offset(px, py))

                            val labelText = formatValueWithUnit(s.median, series.unit, decimals)
                            val measured = textMeasurer.measure(labelText, TextStyle(color = colors.ink, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, fontFamily = Obs.mono))
                            val bw = measured.size.width + 12.dp.toPx()
                            val bh = measured.size.height + 6.dp.toPx()
                            val bx = (px - bw / 2f).coerceIn(scrollX.coerceAtLeast(0f), (scrollX + viewportPx - bw).coerceAtLeast(scrollX.coerceAtLeast(0f)))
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
            }

            // Footer showing currently visible date/time span as user scrolls.
            val visStartT = minT + ((scrollState.value.toFloat() / canvasWidthPx).coerceIn(0f, 1f) * tSpan).toLong()
            val visEndT = minT + (((scrollState.value.toFloat() + viewportPx) / canvasWidthPx).coerceIn(0f, 1f) * tSpan).toLong()
            val centerT = (visStartT + visEndT) / 2L
            val activeJumpDate = Instant.ofEpochSecond(centerT).atZone(zone).toLocalDate()
            val fmtShort = remember { DateTimeFormatter.ofPattern("MMM d HH:mm", Locale.US) }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = chartHeight + 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${Instant.ofEpochSecond(visStartT).atZone(zone).format(fmtShort)} → ${Instant.ofEpochSecond(visEndT).atZone(zone).format(fmtShort)}",
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = colors.muted,
                        style = tabularStyleOrDefault(),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "Swipe dates ↔ · Tap or hold",
                        fontFamily = Obs.mono,
                        fontSize = 9.sp,
                        color = colors.muted,
                        maxLines = 1,
                    )
                }

                // Interactive Date-Jump Strip.
                if (dayAnchors.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for ((ld, ts) in dayAnchors) {
                            ExplorerPill(
                                label = ld.format(DATE_JUMP_FMT),
                                active = ld == activeJumpDate,
                                onClick = {
                                    val targetPx = (xForTime(ts) - viewportPx * 0.15f)
                                        .roundToInt()
                                        .coerceIn(0, scrollState.maxValue)
                                    scope.launch { scrollState.animateScrollTo(targetPx) }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun tabularStyleOrDefault(): TextStyle = TextStyle(fontFeatureSettings = "tnum")

@Composable
private fun ScrollableDailyChart(
    points: List<AllTimePoint>,
    stats: AllTimeWindowStats,
    unit: String,
    decimals: Int,
    accent: Color,
    smoothCurve: Boolean,
    showAverageLine: Boolean,
    drawProgress: Float,
    zoomScale: Float,
    trendOverlay: TrendOverlayResult,
    scrubIndex: Int?,
    onScrubIndexChange: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (points.isEmpty()) return
    val colors = Obs.colors
    val isNightSpec = Obs.isNightSpec
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val scrollState = rememberScrollState()
    val latestScrub by rememberUpdatedState(scrubIndex)
    val latestOnScrub by rememberUpdatedState(onScrubIndexChange)

    val rawSpan = stats.max - stats.min
    val isConstant = !rawSpan.isFinite() || rawSpan <= 1e-9
    val domainPad = if (isConstant) max(abs(stats.min) * 0.1, 1.0) else rawSpan * 0.14
    val domainMin = stats.min - domainPad
    val domainMax = stats.max + domainPad
    val rawDomainSpan = domainMax - domainMin
    val domainSpan = if (rawDomainSpan.isFinite()) max(rawDomainSpan, 1e-6) else 1.0

    val chartHeight = 252.dp
    val yAxisWidth = 44.dp
    val topPadDp = 18.dp
    val botPadDp = 18.dp

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val viewportPlotDp = (maxWidth - yAxisWidth).coerceAtLeast(160.dp)
        val shouldScroll = points.size > 21 || zoomScale > 1f
        val canvasWidthDp = if (shouldScroll) {
            (points.size * 26f * zoomScale).dp.coerceIn(viewportPlotDp, 24_000.dp)
        } else {
            viewportPlotDp
        }
        val canvasWidthPx = with(density) { canvasWidthDp.toPx() }.coerceAtLeast(1f)
        val viewportPx = with(density) { viewportPlotDp.toPx() }.coerceAtLeast(1f)

        LaunchedEffect(points.size, zoomScale) {
            if (scrollState.maxValue > 0) {
                scrollState.scrollTo(scrollState.maxValue)
            }
        }

        Row(modifier = Modifier.fillMaxWidth()) {
            // Pinned left Y-axis.
            Box(modifier = Modifier.width(yAxisWidth).height(chartHeight)) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val topPad = topPadDp.toPx()
                    val botPad = botPadDp.toPx()
                    val plotH = max(1f, size.height - topPad - botPad)
                    val tickStyle = TextStyle(color = colors.muted, fontSize = 9.sp, fontFamily = Obs.mono, fontFeatureSettings = "tnum")
                    for (frac in listOf(0f, 0.5f, 1f)) {
                        val y = topPad + plotH * frac
                        val v = domainMax - domainSpan * frac
                        val m = textMeasurer.measure(formatNumber(v, decimals), style = tickStyle)
                        drawText(m, topLeft = Offset((size.width - m.size.width - 5.dp.toPx()).coerceAtLeast(0f), y - m.size.height / 2f))
                    }
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(chartHeight)
                    .horizontalScroll(scrollState),
            ) {
                Canvas(
                    modifier = Modifier
                        .width(canvasWidthDp)
                        .height(chartHeight)
                        .pointerInput(points, canvasWidthPx) {
                            fun idxForX(x: Float): Int {
                                if (points.size == 1) return 0
                                val frac = (x / canvasWidthPx).coerceIn(0f, 1f)
                                return (frac * (points.size - 1)).roundToInt().coerceIn(0, points.lastIndex)
                            }
                            detectTapGestures { offset ->
                                val tapped = idxForX(offset.x)
                                latestOnScrub(if (latestScrub == tapped) null else tapped)
                            }
                        }
                        .pointerInput(points, canvasWidthPx) {
                            fun idxForX(x: Float): Int {
                                if (points.size == 1) return 0
                                val frac = (x / canvasWidthPx).coerceIn(0f, 1f)
                                return (frac * (points.size - 1)).roundToInt().coerceIn(0, points.lastIndex)
                            }
                            detectDragGesturesAfterLongPress(
                                onDragStart = { offset -> latestOnScrub(idxForX(offset.x)) },
                                onDrag = { change, _ ->
                                    change.consume()
                                    latestOnScrub(idxForX(change.position.x))
                                },
                            )
                        },
                ) {
                    val topPad = topPadDp.toPx()
                    val botPad = botPadDp.toPx()
                    val plotW = max(1f, size.width)
                    val plotH = max(1f, size.height - topPad - botPad)
                    val scrollX = scrollState.value.toFloat()

                    fun yFor(v: Double): Float {
                        val norm = if (isConstant || !rawDomainSpan.isFinite()) 0.5
                        else ((v - domainMin) / domainSpan).let { if (it.isFinite()) it.coerceIn(0.0, 1.0) else 0.5 }
                        return topPad + plotH * (1f - norm.toFloat())
                    }
                    fun xFor(i: Int): Float = if (points.size == 1) plotW * 0.5f else plotW * (i.toFloat() / (points.size - 1).toFloat())

                    for (frac in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) {
                        val y = topPad + plotH * frac
                        drawLine(
                            color = colors.rule.copy(alpha = if (isNightSpec) 0.40f else 0.55f),
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 0.75.dp.toPx(),
                        )
                    }

                    val yP75 = yFor(stats.p75)
                    val yP25 = yFor(stats.p25)
                    drawRect(
                        color = accent.copy(alpha = if (isNightSpec) 0.15f else 0.10f),
                        topLeft = Offset(0f, minOf(yP75, yP25)),
                        size = Size(plotW, max(2.dp.toPx(), abs(yP25 - yP75))),
                    )

                    if (showAverageLine && stats.mean.isFinite()) {
                        val my = yFor(stats.mean)
                        drawLine(
                            color = if (isNightSpec) NIGHT_SPEC_AVERAGE_LINE else colors.ink2.copy(alpha = 0.65f),
                            start = Offset(0f, my),
                            end = Offset(size.width, my),
                            strokeWidth = 1.4.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 7f)),
                        )
                    }

                    val offsets = points.mapIndexed { idx, pt -> Offset(xFor(idx), yFor(pt.value)) }
                    val clipRight = plotW * drawProgress.coerceIn(0f, 1f) + 6.dp.toPx()
                    clipRect(left = 0f, top = 0f, right = clipRight.coerceAtMost(size.width), bottom = size.height) {
                        if (offsets.size == 1) {
                            drawCircle(accent, radius = 5.dp.toPx(), center = offsets[0])
                        } else {
                            val linePath = if (smoothCurve) monotonePath(offsets) else Path().apply {
                                moveTo(offsets[0].x, offsets[0].y)
                                for (i in 1 until offsets.size) lineTo(offsets[i].x, offsets[i].y)
                            }
                            val areaPath = Path().apply {
                                addPath(linePath)
                                lineTo(offsets.last().x, topPad + plotH)
                                lineTo(offsets.first().x, topPad + plotH)
                                close()
                            }
                            drawPath(
                                path = areaPath,
                                brush = Brush.verticalGradient(
                                    colors = listOf(accent.copy(alpha = if (isNightSpec) 0.28f else 0.16f), Color.Transparent),
                                    startY = topPad,
                                    endY = topPad + plotH,
                                ),
                            )
                            drawPath(linePath, color = accent, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                            if (offsets.size <= 60) {
                                for (pt in offsets) drawCircle(accent.copy(alpha = 0.88f), radius = 2.2.dp.toPx(), center = pt)
                            }
                        }

                        // Trend aggregation overlay.
                        val overlayColor = if (isNightSpec) TREND_GOLD else colors.ink
                        if (trendOverlay.lowerBand.size == points.size && trendOverlay.upperBand.size == points.size) {
                            val bandRun = ArrayList<Int>()
                            fun flush() {
                                if (bandRun.size >= 2) {
                                    val bp = Path().apply {
                                        moveTo(xFor(bandRun.first()), yFor(trendOverlay.upperBand[bandRun.first()]!!))
                                        for (k in 1 until bandRun.size) lineTo(xFor(bandRun[k]), yFor(trendOverlay.upperBand[bandRun[k]]!!))
                                        for (k in bandRun.lastIndex downTo 0) lineTo(xFor(bandRun[k]), yFor(trendOverlay.lowerBand[bandRun[k]]!!))
                                        close()
                                    }
                                    drawPath(bp, color = overlayColor.copy(alpha = if (isNightSpec) 0.20f else 0.14f))
                                }
                                bandRun.clear()
                            }
                            for (i in points.indices) {
                                if (trendOverlay.lowerBand[i] != null && trendOverlay.upperBand[i] != null) bandRun.add(i) else flush()
                            }
                            flush()
                        }
                        if (trendOverlay.line.size == points.size) {
                            val tp = Path()
                            var started = false
                            for (i in points.indices) {
                                val tv = trendOverlay.line[i]
                                if (tv == null || !tv.isFinite()) { started = false; continue }
                                val pt = Offset(xFor(i), yFor(tv))
                                if (!started) { tp.moveTo(pt.x, pt.y); started = true } else tp.lineTo(pt.x, pt.y)
                            }
                            drawPath(tp, color = overlayColor, style = Stroke(width = 2.1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                    }

                    val hi = scrubIndex?.coerceIn(0, offsets.lastIndex)
                    if (hi != null) {
                        val pt = offsets[hi]
                        val p = points[hi]
                        drawLine(colors.ink.copy(alpha = 0.72f), Offset(pt.x, topPad), Offset(pt.x, topPad + plotH), 1.1.dp.toPx())
                        drawCircle(accent.copy(alpha = 0.30f), radius = 10.dp.toPx(), center = pt)
                        drawCircle(accent, radius = 4.4.dp.toPx(), center = pt)
                        drawCircle(colors.paper, radius = 1.8.dp.toPx(), center = pt)

                        val lbl = textMeasurer.measure(formatValueWithUnit(p.value, unit, decimals), TextStyle(color = colors.ink, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, fontFamily = Obs.mono))
                        val bw = lbl.size.width + 12.dp.toPx()
                        val bh = lbl.size.height + 6.dp.toPx()
                        val bx = (pt.x - bw / 2f).coerceIn(scrollX.coerceAtLeast(0f), (scrollX + viewportPx - bw).coerceAtLeast(scrollX.coerceAtLeast(0f)))
                        val by = (topPad - bh - 2.dp.toPx()).coerceAtLeast(0f)
                        drawRoundRect(
                            color = if (isNightSpec) colors.surfaceElevated else colors.paper,
                            topLeft = Offset(bx, by),
                            size = Size(bw, bh),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(6.dp.toPx(), 6.dp.toPx()),
                        )
                        drawText(lbl, topLeft = Offset(bx + 6.dp.toPx(), by + 3.dp.toPx()))
                    }
                }
            }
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
        val total = (seriesObj["native_count"] as? JsonPrimitive)?.longOrNull
            ?: (seriesObj["total_samples"] as? JsonPrimitive)?.longOrNull
            ?: 0L
        val decimated = (seriesObj["decimated"] as? JsonPrimitive)?.content == "true"
        val resolution = (seriesObj["resolution"] as? JsonPrimitive)?.content
            ?: (root["resolution"] as? JsonPrimitive)?.content
            ?: "raw"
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
