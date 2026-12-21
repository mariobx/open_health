package md.thomas.openoura.cards.recovery

import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import md.thomas.openoura.trends.parseStoredLocalDay
import java.time.LocalDate
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Pure JVM statistical and data-extraction helpers shared across Recovery domain engines.
 *
 * ZERO Android / Compose dependencies so every Recovery calculation runs fast and
 * deterministically in JVM unit tests.
 */
internal object RecoveryMath {

    const val MIN_HRV_MS = 1.0
    const val MAX_HRV_MS = 500.0
    const val MIN_RHR_BPM = 25.0
    const val MAX_RHR_BPM = 150.0
    const val MIN_HR_SAMPLE_BPM = 25.0
    const val MAX_HR_SAMPLE_BPM = 220.0
    const val MAD_TO_SIGMA = 1.4826

    /**
     * Primary sleep night keyed by wake calendar date (longest in-bed night wins over
     * same-morning naps, matching `Summary.nightForDay` and `Summary.wakeYmd`).
     */
    fun primaryNightsByWakeDay(summary: Summary): TreeMap<LocalDate, NightRow> {
        val best = TreeMap<LocalDate, Pair<Double, NightRow>>()
        for (night in summary.nights) {
            val wakeStr = summary.wakeYmd(night) ?: night.ymd ?: continue
            val wakeDate = parseStoredLocalDay(wakeStr) ?: continue
            val dur = night.inBedH?.takeIf { it.isFinite() && it > 0.0 && it <= 24.0 }
                ?: night.metrics?.asleepMin?.takeIf { it.isFinite() && it in 1.0..1440.0 }?.div(60.0)
                ?: -1.0
            val prev = best[wakeDate]
            if (prev == null || dur > prev.first || (dur == prev.first && hasValidVitals(night) && !hasValidVitals(prev.second))) {
                best[wakeDate] = dur to night
            }
        }
        val out = TreeMap<LocalDate, NightRow>()
        for ((d, pair) in best) out[d] = pair.second
        return out
    }

    private fun hasValidVitals(night: NightRow): Boolean =
        validHrv(night.hrvMs) != null || validRhr(night.rhr) != null

    fun validHrv(v: Double?): Double? =
        v?.takeIf { it.isFinite() && it in MIN_HRV_MS..MAX_HRV_MS }

    fun validRhr(v: Double?): Double? =
        v?.takeIf { it.isFinite() && it in MIN_RHR_BPM..MAX_RHR_BPM }

    fun validInBedH(v: Double?): Double? =
        v?.takeIf { it.isFinite() && it > 0.0 && it <= 24.0 }

    fun meanOf(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        var sum = 0.0
        for (v in values) {
            if (!v.isFinite()) return null
            sum += v
        }
        return sum / values.size.toDouble()
    }

    fun medianOf(values: List<Double>): Double? {
        if (values.isEmpty()) return null
        val clean = values.filter { it.isFinite() }.sorted()
        if (clean.isEmpty()) return null
        val mid = clean.size / 2
        return if (clean.size % 2 == 0) (clean[mid - 1] + clean[mid]) / 2.0 else clean[mid]
    }

    fun sampleStdDev(values: List<Double>): Double? {
        if (values.size < 2) return null
        val mean = meanOf(values) ?: return null
        var sumSq = 0.0
        for (v in values) {
            val d = v - mean
            sumSq += d * d
        }
        return sqrt(sumSq / (values.size - 1).toDouble())
    }

    fun madOf(values: List<Double>, center: Double): Double? {
        if (values.isEmpty() || !center.isFinite()) return null
        val devs = values.mapNotNull { v -> if (v.isFinite()) abs(v - center) else null }
        return medianOf(devs)
    }

    /**
     * Robust dispersion scale: `1.4826 * MAD` when MAD is positive, falling back to sample SD
     * when MAD collapses to zero on integer-quantized vitals, bounded below by [floor].
     */
    fun robustScale(values: List<Double>, floor: Double): Double {
        val med = medianOf(values) ?: return floor
        val mad = madOf(values, med) ?: 0.0
        val robust = if (mad > 1e-9) {
            MAD_TO_SIGMA * mad
        } else {
            sampleStdDev(values) ?: 0.0
        }
        return max(robust, floor)
    }

    /**
     * Causal prior window: values strictly BEFORE [anchor] within `[anchor - lookbackDays, anchor - 1]`.
     */
    fun <T> priorWindow(
        series: List<Pair<LocalDate, T>>,
        anchor: LocalDate,
        lookbackDays: Long,
    ): List<T> {
        if (series.isEmpty()) return emptyList()
        val start = anchor.minusDays(lookbackDays)
        var lo = 0
        var hi = series.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (series[mid].first.isBefore(start)) lo = mid + 1 else hi = mid
        }
        val out = ArrayList<T>()
        var idx = lo
        while (idx < series.size) {
            val (d, v) = series[idx]
            if (!d.isBefore(anchor)) break
            out.add(v)
            idx++
        }
        return out
    }

    /**
     * Linear OLS slope (units per day) over a chronological list of `(LocalDate, value)` points.
     * Returns null when fewer than 2 points or zero day span.
     */
    fun linearSlopePerDay(points: List<Pair<LocalDate, Double>>): Double? {
        if (points.size < 2) return null
        val origin = points.first().first.toEpochDay()
        val xs = points.map { (it.first.toEpochDay() - origin).toDouble() }
        val ys = points.map { it.second }
        if (ys.any { !it.isFinite() }) return null
        val meanX = meanOf(xs) ?: return null
        val meanY = meanOf(ys) ?: return null
        var num = 0.0
        var den = 0.0
        for (i in xs.indices) {
            val dx = xs[i] - meanX
            num += dx * (ys[i] - meanY)
            den += dx * dx
        }
        if (den <= 1e-12) return null
        return (num / den).takeIf { it.isFinite() }
    }

    /** Natural log of valid HRV ms, or null. */
    fun lnHrv(hrvMs: Double?): Double? = validHrv(hrvMs)?.let { ln(it) }

    /** Uniformly downsample a list while preserving first and last points. */
    fun <T> downsampleUniform(items: List<T>, maxPoints: Int): List<T> {
        if (maxPoints <= 0) return emptyList()
        if (items.size <= maxPoints) return items
        if (maxPoints == 1) return listOf(items.last())
        val out = ArrayList<T>(maxPoints)
        val step = (items.size - 1).toDouble() / (maxPoints - 1).toDouble()
        for (i in 0 until maxPoints) {
            val idx = (i * step).toInt().coerceIn(0, items.lastIndex)
            out.add(items[idx])
        }
        return out
    }
}

/** External daily workload proxy chosen consistently across a user's history. */
enum class ExternalLoadSource(
    val label: String,
    val unit: String,
    val pmcDivisor: Double,
) {
    ACTIVE_CAL(label = "active cal", unit = "cal", pmcDivisor = 10.0),
    MET_MIN(label = "MET-min", unit = "MET-min", pmcDivisor = 6.0),
    STEPS(label = "steps", unit = "steps", pmcDivisor = 200.0),
}

data class DailyExternalLoad(
    val date: LocalDate,
    val value: Double,
)

data class ExternalLoadSeries(
    val source: ExternalLoadSource,
    val days: List<DailyExternalLoad>,
) {
    val byDate: Map<LocalDate, Double> by lazy { days.associate { it.date to it.value } }
}

/**
 * Extracts a single consistent daily external workload series from [Summary].
 *
 * Priority prefers `activityDaily.activeKcal` (displayed as US Imperial `cal`), then daily
 * MET-minutes above rest from `activityProfile` (96 x 15 min buckets), then `activityDaily.steps`.
 * Never mixes different load units across days.
 */
fun extractDailyExternalLoads(summary: Summary): ExternalLoadSeries {
    val calMap = TreeMap<LocalDate, Double>()
    val stepMap = TreeMap<LocalDate, Double>()
    for ((rawDay, stat) in summary.activityDaily) {
        val date = parseStoredLocalDay(rawDay) ?: continue
        stat.activeKcal?.takeIf { it.isFinite() && it >= 0.0 }?.let { calMap[date] = it }
        stat.steps?.takeIf { it.isFinite() && it >= 0.0 }?.let { stepMap[date] = it }
    }

    val metMap = TreeMap<LocalDate, Double>()
    for ((rawDay, profile) in summary.activityProfile) {
        val date = parseStoredLocalDay(rawDay) ?: continue
        if (profile.isEmpty()) continue
        val bucketMin = 1440.0 / profile.size.toDouble()
        var validBuckets = 0
        var metMinSum = 0.0
        for (v in profile) {
            if (v.isFinite() && v >= 0.0) {
                validBuckets += 1
                metMinSum += v * bucketMin
            }
        }
        if (validBuckets > 0) {
            metMap[date] = metMinSum
        }
    }

    val calHasPos = calMap.values.any { it > 0.0 }
    val metHasPos = metMap.values.any { it > 0.0 }
    val stepHasPos = stepMap.values.any { it > 0.0 }

    val chosen: Pair<ExternalLoadSource, TreeMap<LocalDate, Double>> = when {
        calMap.isNotEmpty() && (calHasPos || (!metHasPos && !stepHasPos)) &&
            calMap.size >= metMap.size && calMap.size >= stepMap.size ->
            ExternalLoadSource.ACTIVE_CAL to calMap

        calMap.isNotEmpty() && calHasPos && calMap.size >= 7 ->
            ExternalLoadSource.ACTIVE_CAL to calMap

        metMap.isNotEmpty() && (metHasPos || !stepHasPos) && metMap.size >= stepMap.size ->
            ExternalLoadSource.MET_MIN to metMap

        stepMap.isNotEmpty() ->
            ExternalLoadSource.STEPS to stepMap

        metMap.isNotEmpty() ->
            ExternalLoadSource.MET_MIN to metMap

        else ->
            ExternalLoadSource.ACTIVE_CAL to calMap
    }

    val days = chosen.second.entries.map { (d, v) -> DailyExternalLoad(d, v) }
    return ExternalLoadSeries(source = chosen.first, days = days)
}
