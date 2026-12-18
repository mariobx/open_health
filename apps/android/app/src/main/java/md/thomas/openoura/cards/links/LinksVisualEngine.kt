package md.thomas.openoura.cards.links

import md.thomas.openoura.aggregations.formatClockHour
import md.thomas.openoura.aggregations.parseClockHour
import md.thomas.openoura.aggregations.pearsonCorrelation
import md.thomas.openoura.aggregations.shiftBedtimeHour
import md.thomas.openoura.aggregations.spearmanCorrelation
import md.thomas.openoura.aggregations.wrapClockHour
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import md.thomas.openoura.trends.linearQuantile
import md.thomas.openoura.trends.parseStoredLocalDay
import java.time.LocalDate
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Pure JVM analytics engines for the Links domain's extended visual graph cards:
 * - Widget 12 (`nocturnal_temp_hr_curve`): Dual-axis overnight skin temp vs HR divergence curve,
 *   strictly honoring `NightSeries.tempSpan` coverage and converting temperatures to °F via [Units].
 * - Widget 13 (`bedtime_sweet_spot`): Non-linear Nadaraya-Watson Gaussian kernel-smoothed bedtime
 *   sweet-spot arch with weighted IQR ribbon and optimal 60-minute bedtime window.
 *
 * ZERO Android or Compose imports so every statistical calculation is deterministic and JVM testable.
 */

// ── Shared Night Deduplication Helper ─────────────────────────────────────────────────────────

private fun primaryNightsSorted(summary: Summary): List<Pair<LocalDate, NightRow>> {
    val byDay = TreeMap<LocalDate, NightRow>()
    for (night in summary.nights) {
        val wakeStr = summary.wakeYmd(night) ?: night.ymd ?: continue
        val wakeDate = parseStoredLocalDay(wakeStr) ?: continue
        val prev = byDay[wakeDate]
        val curDur = night.inBedH?.takeIf { it.isFinite() && it >= 0.0 } ?: -1.0
        val prevDur = prev?.inBedH?.takeIf { it.isFinite() && it >= 0.0 } ?: -1.0
        if (prev == null || curDur > prevDur) {
            byDay[wakeDate] = night
        }
    }
    return byDay.entries.map { it.key to it.value }
}

private fun resolveNightSpanHours(night: NightRow, startHour: Double?, endHour: Double?): Double {
    val inBed = night.inBedH?.takeIf { it.isFinite() && it in 0.5..18.0 }
    if (inBed != null) return inBed
    if (startHour != null && endHour != null) {
        var span = endHour - startHour
        if (span <= 0.0) span += 24.0
        if (span in 0.5..18.0) return span
    }
    return 8.0
}

// ── Widget 12: Dual-Axis Overnight Temp-HR Divergence Curve ───────────────────────────────────

internal const val TEMP_HR_MIN_SAMPLES = 12
internal const val TEMP_HR_GRID_POINTS = 41 // 0.00, 0.025, ..., 1.00
private const val TEMP_HR_MIN_C = 20.0
private const val TEMP_HR_MAX_C = 43.0
private const val TEMP_HR_MIN_BPM = 25.0
private const val TEMP_HR_MAX_BPM = 220.0

data class TempHrCurvePoint(
    val progressFrac: Double,          // 0.0 .. 1.0 across full night window
    val clockLabel: String,            // e.g. "01:30"
    val hrBpm: Double,                 // smoothed HR across full night
    val tempF: Double?,                // smoothed skin temp (°F) ONLY within tempSpan, null outside
    val tempDeltaFromOnsetF: Double?,  // tempF - onsetTempF
    val hrDeltaFromOnsetBpm: Double,   // hrBpm - onsetHrBpm
    val isThermoregulatoryDivergence: Boolean, // skin warmed above onset while HR dropped below onset
)

data class NocturnalTempHrSummary(
    val state: CardState,
    val qualifyingNightCount: Int,
    val nightDate: String?,
    val startLabel: String,
    val endLabel: String,
    val tempSpanStart: Double,
    val tempSpanEnd: Double,
    val points: List<TempHrCurvePoint>,
    val pearsonR: Double?,
    val spearmanRho: Double?,
    val onsetTempF: Double?,
    val peakTempF: Double?,
    val peakTempClockLabel: String?,
    val peakTempPointIndex: Int?,
    val skinWarmingF: Double?,
    val onsetHrBpm: Double?,
    val nadirHrBpm: Double?,
    val nadirHrClockLabel: String?,
    val nadirHrPointIndex: Int?,
    val hrDropBpm: Double?,
    val lagMinutes: Double?, // t(hrNadir) - t(tempPeak) in minutes
    val divergenceSharePct: Double,
)

/**
 * Aligns overnight heart rate (`series.hr`) and finger skin temperature (`series.temp` converted
 * to °F via [Units.cToF]) strictly honoring `series.tempSpan` coverage, computing within-night
 * coupling (Pearson r, Spearman rho), onset-to-peak warming, HR drop, and peak-to-nadir lag.
 */
fun computeNocturnalTempHrCurve(summary: Summary): NocturnalTempHrSummary {
    data class ValidPairNight(
        val date: LocalDate,
        val night: NightRow,
        val hrClean: List<Double>,
        val tempCleanF: List<Double>,
        val spanStart: Double,
        val spanEnd: Double,
    )

    val validNights = ArrayList<ValidPairNight>()
    for ((date, night) in primaryNightsSorted(summary)) {
        val hr = night.series?.hr
            ?.filter { it.isFinite() && it in TEMP_HR_MIN_BPM..TEMP_HR_MAX_BPM }
            .orEmpty()
        val tempC = night.series?.temp
            ?.filter { it.isFinite() && it in TEMP_HR_MIN_C..TEMP_HR_MAX_C }
            .orEmpty()
        if (hr.size < TEMP_HR_MIN_SAMPLES || tempC.size < TEMP_HR_MIN_SAMPLES) continue

        val rawSpan = night.series?.tempSpan
        val (s0, s1) = if (
            rawSpan != null &&
            rawSpan.size == 2 &&
            rawSpan[0].isFinite() &&
            rawSpan[1].isFinite() &&
            rawSpan[0] >= 0.0 &&
            rawSpan[1] <= 1.0 &&
            rawSpan[1] - rawSpan[0] >= 0.05
        ) {
            rawSpan[0] to rawSpan[1]
        } else {
            0.0 to 1.0
        }

        validNights.add(
            ValidPairNight(
                date = date,
                night = night,
                hrClean = hr,
                tempCleanF = tempC.map(Units::cToF),
                spanStart = s0,
                spanEnd = s1,
            )
        )
    }

    val gate = CardState.gate("night with HR and temp curves", have = validNights.size, need = 1)
    if (validNights.isEmpty()) {
        return NocturnalTempHrSummary(
            state = gate,
            qualifyingNightCount = 0,
            nightDate = null,
            startLabel = "0%",
            endLabel = "100%",
            tempSpanStart = 0.0,
            tempSpanEnd = 1.0,
            points = emptyList(),
            pearsonR = null,
            spearmanRho = null,
            onsetTempF = null,
            peakTempF = null,
            peakTempClockLabel = null,
            peakTempPointIndex = null,
            skinWarmingF = null,
            onsetHrBpm = null,
            nadirHrBpm = null,
            nadirHrClockLabel = null,
            nadirHrPointIndex = null,
            hrDropBpm = null,
            lagMinutes = null,
            divergenceSharePct = 0.0,
        )
    }

    val latest = validNights.last()
    val smoothHr = smooth3Point(latest.hrClean)
    val smoothTempF = smooth3Point(latest.tempCleanF)

    val startHour = parseClockHour(latest.night.start)
    val endHour = parseClockHour(latest.night.end)
    val durationHours = resolveNightSpanHours(latest.night, startHour, endHour)

    val spanStart = latest.spanStart
    val spanEnd = latest.spanEnd
    val spanLen = max(1e-6, spanEnd - spanStart)

    val onsetHr = interpolateSeriesAt(smoothHr, 0.0)
    val onsetTempF = interpolateSeriesAt(smoothTempF, 0.0)

    val points = ArrayList<TempHrCurvePoint>(TEMP_HR_GRID_POINTS)
    var peakTempVal = Double.NEGATIVE_INFINITY
    var peakTempIdx: Int? = null
    var nadirHrVal = Double.POSITIVE_INFINITY
    var nadirHrIdx: Int? = null
    var coveredCount = 0
    var divergenceCount = 0

    for (i in 0 until TEMP_HR_GRID_POINTS) {
        val frac = i.toDouble() / (TEMP_HR_GRID_POINTS - 1).toDouble()
        val clockLabel = if (startHour != null) {
            formatClockHour(wrapClockHour(startHour + frac * durationHours))
        } else {
            "${(frac * 100.0).toInt()}%"
        }
        val hrVal = interpolateSeriesAt(smoothHr, frac)
        val inTempSpan = frac >= spanStart - 1e-9 && frac <= spanEnd + 1e-9
        val tempVal = if (inTempSpan) {
            val localFrac = ((frac - spanStart) / spanLen).coerceIn(0.0, 1.0)
            interpolateSeriesAt(smoothTempF, localFrac)
        } else {
            null
        }

        val tempDelta = tempVal?.let { it - onsetTempF }
        val hrDelta = hrVal - onsetHr
        val isDiv = tempVal != null && tempVal > onsetTempF && hrVal < onsetHr
        if (tempVal != null) {
            coveredCount++
            if (isDiv) divergenceCount++
            if (tempVal > peakTempVal) {
                peakTempVal = tempVal
                peakTempIdx = i
            }
        }
        if (hrVal < nadirHrVal) {
            nadirHrVal = hrVal
            nadirHrIdx = i
        }

        points.add(
            TempHrCurvePoint(
                progressFrac = frac,
                clockLabel = clockLabel,
                hrBpm = hrVal,
                tempF = tempVal,
                tempDeltaFromOnsetF = tempDelta,
                hrDeltaFromOnsetBpm = hrDelta,
                isThermoregulatoryDivergence = isDiv,
            )
        )
    }

    // Evaluate correlation across 40 evenly spaced aligned points strictly inside [spanStart, spanEnd]
    val corrN = 40
    val alignedTemp = ArrayList<Double>(corrN)
    val alignedHr = ArrayList<Double>(corrN)
    for (k in 0 until corrN) {
        val local = k.toDouble() / (corrN - 1).toDouble()
        val nightFrac = (spanStart + local * spanLen).coerceIn(0.0, 1.0)
        alignedTemp.add(interpolateSeriesAt(smoothTempF, local))
        alignedHr.add(interpolateSeriesAt(smoothHr, nightFrac))
    }

    val pearsonR = pearsonCorrelation(alignedTemp, alignedHr)?.takeIf { it.isFinite() }
    val spearmanRho = spearmanCorrelation(alignedTemp, alignedHr)?.takeIf { it.isFinite() }

    val peakTempPt = peakTempIdx?.let { points[it] }
    val nadirHrPt = nadirHrIdx?.let { points[it] }
    val lagMinutes = if (peakTempPt != null && nadirHrPt != null) {
        (nadirHrPt.progressFrac - peakTempPt.progressFrac) * durationHours * 60.0
    } else {
        null
    }
    val divSharePct = if (coveredCount > 0) {
        (divergenceCount.toDouble() / coveredCount.toDouble()) * 100.0
    } else {
        0.0
    }

    return NocturnalTempHrSummary(
        state = CardState.Ready,
        qualifyingNightCount = validNights.size,
        nightDate = latest.date.toString(),
        startLabel = points.first().clockLabel,
        endLabel = points.last().clockLabel,
        tempSpanStart = spanStart,
        tempSpanEnd = spanEnd,
        points = points,
        pearsonR = pearsonR,
        spearmanRho = spearmanRho,
        onsetTempF = onsetTempF,
        peakTempF = peakTempPt?.tempF,
        peakTempClockLabel = peakTempPt?.clockLabel,
        peakTempPointIndex = peakTempIdx,
        skinWarmingF = peakTempPt?.tempF?.let { it - onsetTempF },
        onsetHrBpm = onsetHr,
        nadirHrBpm = nadirHrPt?.hrBpm,
        nadirHrClockLabel = nadirHrPt?.clockLabel,
        nadirHrPointIndex = nadirHrIdx,
        hrDropBpm = nadirHrPt?.hrBpm?.let { onsetHr - it },
        lagMinutes = lagMinutes,
        divergenceSharePct = divSharePct,
    )
}

private fun smooth3Point(values: List<Double>): List<Double> {
    if (values.size <= 2) return values
    val out = ArrayList<Double>(values.size)
    out.add((values[0] * 2.0 + values[1]) / 3.0)
    for (i in 1 until values.lastIndex) {
        out.add((values[i - 1] + values[i] + values[i + 1]) / 3.0)
    }
    out.add((values[values.lastIndex - 1] + values.last() * 2.0) / 3.0)
    return out
}

private fun interpolateSeriesAt(values: List<Double>, frac: Double): Double {
    if (values.isEmpty()) return 0.0
    if (values.size == 1) return values[0]
    val clamped = frac.coerceIn(0.0, 1.0)
    val pos = clamped * (values.size - 1).toDouble()
    val lo = floor(pos).toInt().coerceIn(0, values.lastIndex)
    val hi = min(lo + 1, values.lastIndex)
    val alpha = pos - lo.toDouble()
    return values[lo] * (1.0 - alpha) + values[hi] * alpha
}

// ── Widget 13: Non-Linear Bedtime Sweet-Spot Arch ─────────────────────────────────────────────

internal const val SWEET_SPOT_MIN_NIGHTS = 10
internal const val SWEET_SPOT_KERNEL_SIGMA_H = 0.55 // 33-minute Gaussian kernel bandwidth
internal const val SWEET_SPOT_WINDOW_H = 1.0        // 60-minute optimal bedtime window
private const val SWEET_SPOT_GRID_STEP_H = 0.25     // 15-minute evaluation grid
private const val SWEET_SPOT_MIN_EFF_WEIGHT = 2.0

enum class SweetSpotMetric(val label: String, val unit: String, val decimals: Int) {
    HRV("HRV ms", "ms", 0),
    DEEP("Deep %", "%", 0),
    EFFICIENCY("Efficiency %", "%", 0),
}

data class BedtimeScatterPoint(
    val date: String,
    val shiftedHour: Double, // unwrapped around noon: <12 -> +24
    val clockLabel: String,
    val value: Double,
    val isLatest: Boolean,
)

data class SweetSpotArchPoint(
    val shiftedHour: Double,
    val clockLabel: String,
    val smoothedY: Double,
    val q25Y: Double,
    val q75Y: Double,
    val effectiveWeight: Double,
    val inSweetSpot: Boolean,
)

data class SweetSpotBinSummary(
    val startHour: Double,
    val endHour: Double,
    val rangeLabel: String,
    val meanValue: Double,
    val count: Int,
)

data class BedtimeSweetSpotMetricModel(
    val metric: SweetSpotMetric,
    val available: Boolean,
    val nightCount: Int,
    val scatterPoints: List<BedtimeScatterPoint>,
    val archPoints: List<SweetSpotArchPoint>,
    val bins30m: List<SweetSpotBinSummary>,
    val optimalStartHour: Double?,
    val optimalEndHour: Double?,
    val optimalWindowLabel: String?,
    val sweetSpotMean: Double?,
    val outsideMean: Double?,
    val gainVsOutside: Double?,
    val latestNight: BedtimeScatterPoint?,
    val latestInSweetSpot: Boolean,
)

data class BedtimeSweetSpotSummary(
    val state: CardState,
    val hrv: BedtimeSweetSpotMetricModel,
    val deep: BedtimeSweetSpotMetricModel,
    val efficiency: BedtimeSweetSpotMetricModel,
) {
    fun modelFor(metric: SweetSpotMetric): BedtimeSweetSpotMetricModel = when (metric) {
        SweetSpotMetric.HRV -> hrv
        SweetSpotMetric.DEEP -> deep
        SweetSpotMetric.EFFICIENCY -> efficiency
    }
}

/**
 * Fits a Nadaraya-Watson Gaussian kernel-smoothed bedtime arch with weighted IQR ribbon across
 * HRV, Deep %, and Efficiency %, identifying the 60-minute bedtime window that maximizes recovery.
 */
fun computeBedtimeSweetSpot(summary: Summary): BedtimeSweetSpotSummary {
    val nights = primaryNightsSorted(summary)

    val hrvModel = buildSweetSpotMetricModel(nights, SweetSpotMetric.HRV) { n ->
        n.hrvMs?.takeIf { it.isFinite() && it in 5.0..300.0 }
    }
    val deepModel = buildSweetSpotMetricModel(nights, SweetSpotMetric.DEEP) { n ->
        n.deepPct?.takeIf { it.isFinite() && it in 0.1..80.0 }
    }
    val effModel = buildSweetSpotMetricModel(nights, SweetSpotMetric.EFFICIENCY) { n ->
        n.efficiency?.takeIf { it.isFinite() && it in 20.0..100.0 }
    }

    val gate = CardState.gate("nights with bedtime and HRV", have = hrvModel.nightCount, need = SWEET_SPOT_MIN_NIGHTS)
    return BedtimeSweetSpotSummary(
        state = gate,
        hrv = hrvModel,
        deep = deepModel,
        efficiency = effModel,
    )
}

private fun buildSweetSpotMetricModel(
    nights: List<Pair<LocalDate, NightRow>>,
    metric: SweetSpotMetric,
    pick: (NightRow) -> Double?,
): BedtimeSweetSpotMetricModel {
    val rawPairs = ArrayList<Triple<LocalDate, Double, Double>>()
    for ((date, night) in nights) {
        val rawClock = parseClockHour(night.start) ?: continue
        val shifted = shiftBedtimeHour(rawClock)
        val y = pick(night) ?: continue
        if (shifted.isFinite() && y.isFinite()) {
            rawPairs.add(Triple(date, shifted, y))
        }
    }

    if (rawPairs.size < SWEET_SPOT_MIN_NIGHTS) {
        return BedtimeSweetSpotMetricModel(
            metric = metric,
            available = false,
            nightCount = rawPairs.size,
            scatterPoints = emptyList(),
            archPoints = emptyList(),
            bins30m = emptyList(),
            optimalStartHour = null,
            optimalEndHour = null,
            optimalWindowLabel = null,
            sweetSpotMean = null,
            outsideMean = null,
            gainVsOutside = null,
            latestNight = null,
            latestInSweetSpot = false,
        )
    }

    val latestDate = rawPairs.last().first
    val scatter = rawPairs.map { (d, h, y) ->
        BedtimeScatterPoint(
            date = d.toString(),
            shiftedHour = h,
            clockLabel = formatClockHour(wrapClockHour(h)),
            value = y,
            isLatest = d == latestDate,
        )
    }

    val sortedHours = rawPairs.map { it.second }.sorted()
    val rawLo = linearQuantile(sortedHours, 0.05) ?: sortedHours.first()
    val rawHi = linearQuantile(sortedHours, 0.95) ?: sortedHours.last()
    val gridLo: Double
    val gridHi: Double
    if (rawHi - rawLo < SWEET_SPOT_WINDOW_H) {
        val mid = (rawLo + rawHi) / 2.0
        gridLo = floor((mid - 0.75) * 4.0) / 4.0
        gridHi = gridLo + 1.5
    } else {
        gridLo = floor(rawLo * 4.0) / 4.0
        gridHi = (floor(rawHi * 4.0) / 4.0).coerceAtLeast(gridLo + SWEET_SPOT_WINDOW_H)
    }

    data class RawArchEval(
        val hour: Double,
        val yHat: Double,
        val q25: Double,
        val q75: Double,
        val sumW: Double,
    )

    // Pre-sort once by Y so every grid step evaluates weightedQuartiles in O(N) instead of O(N log N).
    val pairsByY = rawPairs.sortedBy { it.third }
    val evals = ArrayList<RawArchEval>()
    val weightedY = DoubleArray(pairsByY.size)
    val weightedW = DoubleArray(pairsByY.size)
    var t = gridLo
    while (t <= gridHi + 1e-6) {
        var sumW = 0.0
        var sumWY = 0.0
        var count = 0
        for ((_, hi, yi) in pairsByY) {
            val z = (t - hi) / SWEET_SPOT_KERNEL_SIGMA_H
            val w = exp(-0.5 * z * z)
            if (w > 1e-9) {
                sumW += w
                sumWY += w * yi
                weightedY[count] = yi
                weightedW[count] = w
                count++
            }
        }
        if (sumW > 1e-6) {
            val yHat = sumWY / sumW
            val (q25, q75) = weightedQuartilesSorted(weightedY, weightedW, count, sumW, yHat)
            evals.add(RawArchEval(t, yHat, q25, q75, sumW))
        }
        t += SWEET_SPOT_GRID_STEP_H
    }

    // Keep grid points with effective weight >= 2.0; fall back gracefully if widely dispersed
    val kept = evals.filter { it.sumW >= SWEET_SPOT_MIN_EFF_WEIGHT }.let { strong ->
        if (strong.size >= 5) strong else evals.filter { it.sumW >= 1.0 }.ifEmpty { evals }
    }

    // Find 60-minute contiguous window [t*, t* + 1.0] maximizing average smoothedY
    var bestStart: Double? = null
    var bestEnd: Double? = null
    var bestMean = Double.NEGATIVE_INFINITY

    if (kept.size >= 2) {
        val maxEnd = kept.last().hour
        for (candidate in kept) {
            val startH = candidate.hour
            val endH = startH + SWEET_SPOT_WINDOW_H
            if (endH > maxEnd + 1e-6) continue
            val inWin = kept.filter { it.hour >= startH - 1e-6 && it.hour <= endH + 1e-6 }
            if (inWin.size >= 2) {
                val meanY = inWin.map { it.yHat }.average()
                if (meanY > bestMean) {
                    bestMean = meanY
                    bestStart = startH
                    bestEnd = endH
                }
            }
        }
        if (bestStart == null) {
            val peak = kept.maxByOrNull { it.yHat }!!
            bestStart = peak.hour - 0.5
            bestEnd = peak.hour + 0.5
            bestMean = peak.yHat
        }
    }

    val archPoints = kept.map { e ->
        val inSpot = bestStart != null && bestEnd != null &&
            e.hour >= bestStart - 1e-6 && e.hour <= bestEnd + 1e-6
        SweetSpotArchPoint(
            shiftedHour = e.hour,
            clockLabel = formatClockHour(wrapClockHour(e.hour)),
            smoothedY = e.yHat,
            q25Y = e.q25,
            q75Y = e.q75,
            effectiveWeight = e.sumW,
            inSweetSpot = inSpot,
        )
    }

    val insideActual = if (bestStart != null && bestEnd != null) {
        scatter.filter { it.shiftedHour >= bestStart - 1e-6 && it.shiftedHour <= bestEnd + 1e-6 }
    } else {
        emptyList()
    }
    val outsideActual = if (bestStart != null && bestEnd != null) {
        scatter.filter { it.shiftedHour < bestStart - 1e-6 || it.shiftedHour > bestEnd + 1e-6 }
    } else {
        emptyList()
    }

    val sweetSpotMean = when {
        insideActual.isNotEmpty() -> insideActual.map { it.value }.average()
        bestMean.isFinite() -> bestMean
        else -> null
    }
    val outsideMean = if (outsideActual.isNotEmpty()) outsideActual.map { it.value }.average() else null
    val gainVsOutside = if (sweetSpotMean != null && outsideMean != null) sweetSpotMean - outsideMean else null

    // 30-minute bedtime bins for interactive inspection
    val groupedBins = TreeMap<Double, MutableList<Double>>()
    for (pt in scatter) {
        val binStart = floor(pt.shiftedHour * 2.0) / 2.0
        groupedBins.getOrPut(binStart) { ArrayList() }.add(pt.value)
    }
    val bins30m = groupedBins.entries.map { (startH, vals) ->
        val endH = startH + 0.5
        val label = "${formatClockHour(wrapClockHour(startH))} to ${formatClockHour(wrapClockHour(endH))}"
        SweetSpotBinSummary(
            startHour = startH,
            endHour = endH,
            rangeLabel = label,
            meanValue = vals.average(),
            count = vals.size,
        )
    }

    val latestPt = scatter.lastOrNull()
    val latestInSpot = latestPt != null && bestStart != null && bestEnd != null &&
        latestPt.shiftedHour >= bestStart - 1e-6 && latestPt.shiftedHour <= bestEnd + 1e-6

    val windowLabel = if (bestStart != null && bestEnd != null) {
        "${formatClockHour(wrapClockHour(bestStart))}-${formatClockHour(wrapClockHour(bestEnd))}"
    } else {
        null
    }

    return BedtimeSweetSpotMetricModel(
        metric = metric,
        available = true,
        nightCount = scatter.size,
        scatterPoints = scatter,
        archPoints = archPoints,
        bins30m = bins30m,
        optimalStartHour = bestStart,
        optimalEndHour = bestEnd,
        optimalWindowLabel = windowLabel,
        sweetSpotMean = sweetSpotMean,
        outsideMean = outsideMean,
        gainVsOutside = gainVsOutside,
        latestNight = latestPt,
        latestInSweetSpot = latestInSpot,
    )
}

private fun weightedQuartilesSorted(
    sortedY: DoubleArray,
    weights: DoubleArray,
    count: Int,
    totalWeight: Double,
    fallback: Double,
): Pair<Double, Double> {
    if (count <= 0 || totalWeight <= 1e-9) return fallback to fallback
    fun quantile(p: Double): Double {
        val target = p * totalWeight
        var cum = 0.0
        for (i in 0 until count) {
            val v = sortedY[i]
            val w = weights[i]
            val prevCum = cum
            cum += w
            if (cum >= target) {
                if (i == 0 || w <= 1e-12) return v
                val frac = ((target - prevCum) / w).coerceIn(0.0, 1.0)
                return sortedY[i - 1] + frac * (v - sortedY[i - 1])
            }
        }
        return sortedY[count - 1]
    }
    val q25 = quantile(0.25)
    val q75 = quantile(0.75)
    return min(q25, q75) to max(q25, q75)
}
