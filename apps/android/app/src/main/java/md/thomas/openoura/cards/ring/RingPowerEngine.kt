package md.thomas.openoura.cards.ring

import md.thomas.openoura.aggregations.BatteryForecastSummary
import md.thomas.openoura.aggregations.BatterySample
import md.thomas.openoura.aggregations.computeBatteryForecast
import md.thomas.openoura.cards.core.CardState
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure JVM power and battery telemetry engines for the Ring & Data domain.
 *
 * Covers three non-overlapping views of ring power health:
 * 1. Battery Drain Forecast (reusing [computeBatteryForecast])
 * 2. Charge Cycles & Charging Sessions (upward SOC climb detection + equivalent full cycles)
 * 3. Battery Voltage Curve (terminal mV vs charge % and brownout headroom, Plett 2015)
 */

// ── 1. Battery Status & Drain Forecast (inherited engine wrapper) ─────────────────────────────

data class RingBatteryDrainModel(
    val forecast: BatteryForecastSummary,
    val estimatedHoursLeft: Double?,
    val headline: String?,
    val state: CardState,
)

fun computeRingBatteryCard(samples: List<BatterySample>): RingBatteryDrainModel {
    val forecast = computeBatteryForecast(samples)
    val hoursLeft = forecast.estimatedDaysLeft
        ?.takeIf { it.isFinite() && it >= 0.0 }
        ?.times(24.0)
    val headline = when {
        forecast.estimatedDaysLeft != null && forecast.estimatedDaysLeft < 1.0 && hoursLeft != null ->
            "${hoursLeft.roundToInt()}h left"
        forecast.estimatedDaysLeft != null ->
            "${"%.1f".format(forecast.estimatedDaysLeft)} d"
        forecast.latestPct != null ->
            "${forecast.latestPct}%"
        else -> null
    }
    return RingBatteryDrainModel(
        forecast = forecast,
        estimatedHoursLeft = hoursLeft,
        headline = headline,
        state = CardState.gate("battery reading", forecast.samplesCount, 1),
    )
}

// ── 2. Charge Cycles & Charging Sessions ──────────────────────────────────────────────────────

private const val MIN_CHARGE_GAIN_PCT = 3
private const val MAX_CHARGE_STEP_GAP_SEC = 4L * 3600L
private const val MAX_MEASURED_CHARGE_DURATION_SEC = 3L * 3600L
private const val MAX_DISPLAY_CHARGE_SESSIONS = 10

data class ChargeSession(
    val startUnix: Long,
    val endUnix: Long,
    val startPct: Int,
    val endPct: Int,
    val gainPct: Int,
    /** Measured duration in minutes when sample spacing is tight enough to trust (<= 3h). */
    val durationMin: Double?,
    val startVoltageMv: Int? = null,
    val endVoltageMv: Int? = null,
)

data class ChargeCyclesSummary(
    val sampleCount: Int,
    val sessionCount: Int,
    val totalGainPct: Int,
    /** Cumulative equivalent full cycles: totalGainPct / 100.0 (Plett 2015). */
    val equivalentFullCycles: Double,
    val avgGainPct: Double?,
    val avgDurationMin: Double?,
    val measuredDurationCount: Int,
    val lastChargeEndUnix: Long?,
    val hoursSinceLastCharge: Double?,
    val recentSessions: List<ChargeSession>,
    val state: CardState,
)

fun computeChargeCycles(
    samples: List<BatterySample>,
    nowUnix: Long,
): ChargeCyclesSummary {
    val sorted = samples
        .filter { it.pct in 0..100 && it.unixSec > 0L }
        .sortedBy { it.unixSec }

    // Collapse identical timestamps keeping the latest reading so zero-width jumps don't jitter.
    val valid = ArrayList<BatterySample>(sorted.size)
    for (s in sorted) {
        if (valid.isNotEmpty() && valid.last().unixSec == s.unixSec) {
            valid[valid.lastIndex] = s
        } else {
            valid.add(s)
        }
    }

    if (valid.size < 2) {
        return ChargeCyclesSummary(
            sampleCount = valid.size,
            sessionCount = 0,
            totalGainPct = 0,
            equivalentFullCycles = 0.0,
            avgGainPct = null,
            avgDurationMin = null,
            measuredDurationCount = 0,
            lastChargeEndUnix = null,
            hoursSinceLastCharge = null,
            recentSessions = emptyList(),
            state = CardState.gate("charge session", 0, 1),
        )
    }

    val sessions = ArrayList<ChargeSession>()
    var i = 1
    while (i < valid.size) {
        val prev = valid[i - 1]
        val curr = valid[i]
        if (curr.pct > prev.pct) {
            val startIdx = i - 1
            val firstGap = curr.unixSec - prev.unixSec
            if (firstGap > MAX_CHARGE_STEP_GAP_SEC) {
                // Charge happened across a large telemetry gap: count capacity gained, but do not
                // treat the multi-hour gap as an active charging duration.
                val gain = curr.pct - prev.pct
                if (gain >= MIN_CHARGE_GAIN_PCT) {
                    sessions.add(
                        ChargeSession(
                            startUnix = prev.unixSec,
                            endUnix = curr.unixSec,
                            startPct = prev.pct,
                            endPct = curr.pct,
                            gainPct = gain,
                            durationMin = null,
                            startVoltageMv = prev.voltageMv?.takeIf { it > 0 },
                            endVoltageMv = curr.voltageMv?.takeIf { it > 0 },
                        )
                    )
                }
                i += 1
                continue
            }

            // Continuous climb: extend across monotonic non-decreasing steps within 4h,
            // then trim any trailing flat plateau after the final actual increase.
            var lastRiseIdx = i
            var scan = i + 1
            while (scan < valid.size) {
                val gap = valid[scan].unixSec - valid[scan - 1].unixSec
                if (gap > MAX_CHARGE_STEP_GAP_SEC || valid[scan].pct < valid[scan - 1].pct) {
                    break
                }
                if (valid[scan].pct > valid[scan - 1].pct) {
                    lastRiseIdx = scan
                }
                scan += 1
            }

            val startSample = valid[startIdx]
            val endSample = valid[lastRiseIdx]
            val gain = endSample.pct - startSample.pct
            if (gain >= MIN_CHARGE_GAIN_PCT) {
                val durSec = (endSample.unixSec - startSample.unixSec).coerceAtLeast(0L)
                val durMin = if (durSec in 1L..MAX_MEASURED_CHARGE_DURATION_SEC) {
                    durSec.toDouble() / 60.0
                } else {
                    null
                }
                sessions.add(
                    ChargeSession(
                        startUnix = startSample.unixSec,
                        endUnix = endSample.unixSec,
                        startPct = startSample.pct,
                        endPct = endSample.pct,
                        gainPct = gain,
                        durationMin = durMin,
                        startVoltageMv = startSample.voltageMv?.takeIf { it > 0 },
                        endVoltageMv = endSample.voltageMv?.takeIf { it > 0 },
                    )
                )
            }
            i = max(scan, lastRiseIdx + 1)
        } else {
            i += 1
        }
    }

    val totalGain = sessions.sumOf { it.gainPct }
    val efc = totalGain / 100.0
    val avgGain = if (sessions.isNotEmpty()) totalGain.toDouble() / sessions.size else null
    val measuredDurs = sessions.mapNotNull { it.durationMin }
    val avgDur = if (measuredDurs.isNotEmpty()) measuredDurs.sum() / measuredDurs.size else null
    val lastEnd = sessions.lastOrNull()?.endUnix
    val hoursSince = if (lastEnd != null && nowUnix > 0L) {
        max(0.0, (nowUnix - lastEnd).toDouble() / 3600.0)
    } else {
        null
    }

    return ChargeCyclesSummary(
        sampleCount = valid.size,
        sessionCount = sessions.size,
        totalGainPct = totalGain,
        equivalentFullCycles = efc,
        avgGainPct = avgGain,
        avgDurationMin = avgDur,
        measuredDurationCount = measuredDurs.size,
        lastChargeEndUnix = lastEnd,
        hoursSinceLastCharge = hoursSince,
        recentSessions = sessions.takeLast(MAX_DISPLAY_CHARGE_SESSIONS),
        state = CardState.gate("charge session", sessions.size, 1),
    )
}

// ── 3. Battery Voltage Curve (Terminal mV vs SOC & Brownout Headroom) ─────────────────────────

private const val MIN_VALID_VOLTAGE_MV = 2500
private const val MAX_VALID_VOLTAGE_MV = 4600
private const val LIPO_CUTOFF_MV = 3400
private const val VOLTAGE_CURVE_MIN_SAMPLES = 3
private const val MIN_SOC_SPAN_FOR_SLOPE = 5
private const val MAX_VOLTAGE_SCATTER_POINTS = 120

data class SocVoltageBin(
    val binIndex: Int, // 0..9 (0..9%, ..., 90..100%)
    val pctCenter: Double,
    val medianMv: Double,
    val minMv: Int,
    val maxMv: Int,
    val count: Int,
)

data class BatteryVoltageSummary(
    val sampleCount: Int,
    val latestPct: Int?,
    val latestVoltageMv: Int?,
    val minVoltageMv: Int?,
    val maxVoltageMv: Int?,
    val medianVoltageMv: Double?,
    /** Latest voltage minus 3400 mV BLE radio brownout reference. */
    val headroomMv: Int?,
    /** OLS slope in mV per +10% SOC when observed charge spans at least 5%. */
    val mvPer10Pct: Double?,
    val socSpanPct: Int,
    val bins: List<SocVoltageBin>,
    val scatterPoints: List<Pair<Int, Int>>,
    val state: CardState,
)

fun computeBatteryVoltageCurve(samples: List<BatterySample>): BatteryVoltageSummary {
    val valid = samples
        .filter { s ->
            s.pct in 0..100 &&
                s.voltageMv != null &&
                s.voltageMv in MIN_VALID_VOLTAGE_MV..MAX_VALID_VOLTAGE_MV
        }
        .sortedBy { it.unixSec }

    if (valid.isEmpty()) {
        return BatteryVoltageSummary(
            sampleCount = 0,
            latestPct = null,
            latestVoltageMv = null,
            minVoltageMv = null,
            maxVoltageMv = null,
            medianVoltageMv = null,
            headroomMv = null,
            mvPer10Pct = null,
            socSpanPct = 0,
            bins = emptyList(),
            scatterPoints = emptyList(),
            state = CardState.gate("voltage readings", 0, VOLTAGE_CURVE_MIN_SAMPLES),
        )
    }

    val mvs = valid.map { it.voltageMv!! }
    val minMv = mvs.min()
    val maxMv = mvs.max()
    val medMv = exactMedianDouble(mvs.map { it.toDouble() })
    val latest = valid.last()
    val latestMv = latest.voltageMv!!
    val headroom = latestMv - LIPO_CUTOFF_MV

    val minPct = valid.minOf { it.pct }
    val maxPct = valid.maxOf { it.pct }
    val socSpan = maxPct - minPct

    val mvPer10Pct = if (valid.size >= VOLTAGE_CURVE_MIN_SAMPLES && socSpan >= MIN_SOC_SPAN_FOR_SLOPE) {
        val meanX = valid.sumOf { it.pct.toDouble() } / valid.size
        val meanY = valid.sumOf { it.voltageMv!!.toDouble() } / valid.size
        var num = 0.0
        var den = 0.0
        for (s in valid) {
            val dx = s.pct.toDouble() - meanX
            val dy = s.voltageMv!!.toDouble() - meanY
            num += dx * dy
            den += dx * dx
        }
        if (den > 1e-9) {
            val slope = (num / den) * 10.0
            slope.takeIf { it.isFinite() }
        } else {
            null
        }
    } else {
        null
    }

    val grouped = valid.groupBy { (it.pct / 10).coerceIn(0, 9) }
    val bins = grouped.entries
        .sortedBy { it.key }
        .map { (binIdx, items) ->
            val binMvs = items.map { it.voltageMv!! }
            val center = if (binIdx == 9) 95.0 else binIdx * 10.0 + 5.0
            SocVoltageBin(
                binIndex = binIdx,
                pctCenter = center,
                medianMv = exactMedianDouble(binMvs.map { it.toDouble() }) ?: binMvs.first().toDouble(),
                minMv = binMvs.min(),
                maxMv = binMvs.max(),
                count = items.size,
            )
        }

    val allPairs = valid.map { it.pct to it.voltageMv!! }
    val scatter = downsampleList(allPairs, MAX_VOLTAGE_SCATTER_POINTS)

    return BatteryVoltageSummary(
        sampleCount = valid.size,
        latestPct = latest.pct,
        latestVoltageMv = latestMv,
        minVoltageMv = minMv,
        maxVoltageMv = maxMv,
        medianVoltageMv = medMv,
        headroomMv = headroom,
        mvPer10Pct = mvPer10Pct,
        socSpanPct = socSpan,
        bins = bins,
        scatterPoints = scatter,
        state = CardState.gate("voltage readings", valid.size, VOLTAGE_CURVE_MIN_SAMPLES),
    )
}

internal fun exactMedianDouble(values: List<Double>): Double? {
    val clean = values.filter { it.isFinite() }.sorted()
    if (clean.isEmpty()) return null
    val mid = clean.size / 2
    return if (clean.size % 2 == 0) (clean[mid - 1] + clean[mid]) / 2.0 else clean[mid]
}

internal fun <T> downsampleList(items: List<T>, maxPoints: Int): List<T> {
    if (maxPoints <= 0) return emptyList()
    if (items.size <= maxPoints) return items
    if (maxPoints == 1) return listOf(items.last())
    val out = ArrayList<T>(maxPoints)
    val lastIdx = items.lastIndex.toDouble()
    for (i in 0 until maxPoints) {
        val idx = ((i.toDouble() * lastIdx) / (maxPoints - 1).toDouble()).roundToInt()
            .coerceIn(0, items.lastIndex)
        out.add(items[idx])
    }
    return out
}

internal fun formatCompactDurationMin(minutes: Double?): String {
    if (minutes == null || !minutes.isFinite() || minutes < 0.0) return "-"
    val totalMin = abs(minutes).roundToInt()
    return when {
        totalMin < 60 -> "${totalMin}m"
        totalMin < 24 * 60 -> {
            val h = totalMin / 60
            val m = totalMin % 60
            if (m == 0) "${h}h" else "${h}h ${"%02d".format(m)}m"
        }
        else -> {
            val d = totalMin / (24 * 60)
            val h = (totalMin % (24 * 60)) / 60
            if (h == 0) "${d}d" else "${d}d ${h}h"
        }
    }
}
