package md.thomas.openoura.cards.body

import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import md.thomas.openoura.trends.parseStoredLocalDay
import java.time.LocalDate
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Pure JVM statistical and calendar helpers shared across the Body domain engines.
 *
 * ZERO Android UI imports so all engines stay deterministic and directly testable under JUnit 4.
 */

internal const val MIN_PHYSIO_SKIN_TEMP_C = 20.0
internal const val MAX_PHYSIO_SKIN_TEMP_C = 43.0

internal const val MIN_PHYSIO_BREATH_RPM = 6.0
internal const val MAX_PHYSIO_BREATH_RPM = 40.0

internal const val MIN_PHYSIO_SPO2_PCT = 70.0
internal const val MAX_PHYSIO_SPO2_PCT = 100.0

internal const val SQ_FT_PER_SQ_M = 10.763910416709722
internal const val US_GALLONS_PER_LITER = 0.2641720523581484
internal const val CM_PER_INCH = 2.54
internal const val CLINICAL_REF_BSA_M2 = 1.73
internal const val MAD_TO_SD_SCALE = 1.4826

/**
 * One primary night per wake calendar date (longest in-bed duration wins over same-morning naps),
 * returned chronologically oldest-first.
 */
internal fun primaryNightsByWakeDate(summary: Summary): List<Pair<LocalDate, NightRow>> {
    val best = TreeMap<LocalDate, NightRow>()
    for (night in summary.nights) {
        val wakeStr = summary.wakeYmd(night) ?: night.ymd ?: continue
        val wakeDate = parseStoredLocalDay(wakeStr) ?: continue
        val prev = best[wakeDate]
        val curDur = night.inBedH?.takeIf { it.isFinite() && it >= 0.0 } ?: -1.0
        val prevDur = prev?.inBedH?.takeIf { it.isFinite() && it >= 0.0 } ?: -1.0
        if (prev == null || curDur > prevDur) {
            best[wakeDate] = night
        }
    }
    return best.entries.map { it.key to it.value }
}

/** Exact median of finite values, or `null` when none exist. */
internal fun bodyMedian(values: List<Double>): Double? {
    val sorted = values.filter { it.isFinite() }.sorted()
    if (sorted.isEmpty()) return null
    val mid = sorted.size / 2
    return if (sorted.size % 2 == 0) (sorted[mid - 1] + sorted[mid]) / 2.0 else sorted[mid]
}

/** Hyndman-Fan Type 7 linear quantile on a pre-sorted finite list. */
internal fun bodyQuantileR7(sortedFinite: List<Double>, p: Double): Double? {
    if (sortedFinite.isEmpty()) return null
    val n = sortedFinite.size
    if (n == 1) return sortedFinite[0]
    val h = (n - 1) * p.coerceIn(0.0, 1.0)
    val lo = floor(h).toInt().coerceIn(0, n - 1)
    val hi = ceil(h).toInt().coerceIn(0, n - 1)
    val frac = h - lo
    return sortedFinite[lo] + frac * (sortedFinite[hi] - sortedFinite[lo])
}

/** Interquartile range (`Q75 - Q25`) over at least 2 finite observations. */
internal fun bodyIqr(values: List<Double>): Double? {
    val sorted = values.filter { it.isFinite() }.sorted()
    if (sorted.size < 2) return null
    val q75 = bodyQuantileR7(sorted, 0.75) ?: return null
    val q25 = bodyQuantileR7(sorted, 0.25) ?: return null
    return max(0.0, q75 - q25)
}

/** Bessel-corrected sample standard deviation over at least 2 finite observations. */
internal fun bodySampleSd(values: List<Double>): Double? {
    val finite = values.filter { it.isFinite() }
    val n = finite.size
    if (n < 2) return null
    val mean = finite.sum() / n.toDouble()
    var sumSq = 0.0
    for (v in finite) {
        val d = v - mean
        sumSq += d * d
    }
    return sqrt(sumSq / (n - 1).toDouble()).takeIf { it.isFinite() }
}

/**
 * Robust standard deviation via scaled Median Absolute Deviation (`1.4826 * MAD`).
 * Returns `null` when fewer than 3 finite values exist or dispersion is zero.
 */
internal fun bodyRobustSd(values: List<Double>, center: Double? = null): Double? {
    val finite = values.filter { it.isFinite() }
    if (finite.size < 3) return null
    val med = center ?: bodyMedian(finite) ?: return null
    val mad = bodyMedian(finite.map { abs(it - med) }) ?: return null
    val scaled = mad * MAD_TO_SD_SCALE
    return scaled.takeIf { it.isFinite() && it > 1e-9 }
}

/**
 * Ordinary least-squares slope `dy / dx` and intercept `b` (`y = slope * x + intercept`).
 * Returns `null` when fewer than 2 points exist, any input is non-finite, or `x` has zero variance.
 */
internal data class LinearFit(val slope: Double, val intercept: Double)

internal fun fitLinearRegression(xs: List<Double>, ys: List<Double>): LinearFit? {
    val n = xs.size
    if (n != ys.size || n < 2) return null
    if (xs.any { !it.isFinite() } || ys.any { !it.isFinite() }) return null
    val meanX = xs.sum() / n.toDouble()
    val meanY = ys.sum() / n.toDouble()
    var num = 0.0
    var den = 0.0
    for (i in 0 until n) {
        val dx = xs[i] - meanX
        val dy = ys[i] - meanY
        num += dx * dy
        den += dx * dx
    }
    if (den <= 1e-12) return null
    val slope = num / den
    if (!slope.isFinite()) return null
    val intercept = meanY - slope * meanX
    return if (intercept.isFinite()) LinearFit(slope, intercept) else null
}

/** Signed Fahrenheit delta formatter with explicit `+` / `-` sign (e.g. `+0.6°F`, `-0.3°F`). */
internal fun fmtSignedF(deltaF: Double?, decimals: Int = 1): String {
    if (deltaF == null || !deltaF.isFinite()) return "n/a"
    val normalized = if (abs(deltaF) < 1e-9) 0.0 else deltaF
    val sign = if (normalized >= 0.0) "+" else "-"
    return "$sign%.${decimals}f°F".format(abs(normalized))
}

/** Signed generic unit formatter (e.g. `+1.2 br/m`, `-0.4 br/m`). */
internal fun fmtSignedValue(delta: Double?, unit: String, decimals: Int = 1): String {
    if (delta == null || !delta.isFinite()) return "n/a"
    val normalized = if (abs(delta) < 1e-9) 0.0 else delta
    val sign = if (normalized >= 0.0) "+" else "-"
    return "$sign%.${decimals}f $unit".format(abs(normalized))
}
