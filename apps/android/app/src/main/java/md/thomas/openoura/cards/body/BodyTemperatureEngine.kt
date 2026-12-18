package md.thomas.openoura.cards.body

import md.thomas.openoura.aggregations.RawThermalSummary
import md.thomas.openoura.aggregations.ThermalDriftPoint
import md.thomas.openoura.aggregations.computeRawThermalStats
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.core.isValidEpochSec
import md.thomas.openoura.cards.core.safeInstantOfEpochSecond
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure JVM temperature analytics engines for the Body domain.
 *
 * Covers:
 * 1. Live Skin Temp & Today's Range (Day-1 live from raw `tempsC`)
 * 2. Continuous Raw Thermal Trace gate (wraps inherited `computeRawThermalStats`)
 * 3. Nightly Skin Temperature Deviation vs Causal Personal Baseline (Mason 2022 TemPredict)
 * 4. Thermal Stability & 7-Day Slope (Maijala 2019; Mason 2022)
 * 5. Overnight Skin Temperature Curve (Krauchi 2007)
 */

// ── 1. Live Skin Temperature Now & Today's Range (°F) ───────────────────────────────────────

const val DISTAL_TYPICAL_LOW_F = 89.6   // 32.0°C — typical distal finger lower bound
const val DISTAL_TYPICAL_HIGH_F = 98.6  // 37.0°C — typical distal finger upper bound
private const val RATE_WINDOW_SEC = 3600L
private const val MIN_RATE_SPAN_SEC = 300L

data class LiveSkinTempResult(
    val state: CardState,
    val sampleCountTotal: Int,
    val daySampleCount: Int,
    val dayLabel: String?,
    val isToday: Boolean,
    val latestUnix: Long?,
    val latestF: Double?,
    val dayMinF: Double?,
    val dayMedianF: Double?,
    val dayMaxF: Double?,
    val deltaFromDayMedianF: Double?,
    val rateFPerHour: Double?,
    val ageMinutes: Double?,
    val peripheralBand: String?, // "cool periphery" | "typical range" | "warm periphery"
)

fun computeLiveSkinTemp(
    tempsC: List<Pair<Long, Double>>,
    nowUnix: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): LiveSkinTempResult {
    val validF = tempsC
        .asSequence()
        .filter { (ts, c) -> isValidEpochSec(ts) && c.isFinite() && c in MIN_PHYSIO_SKIN_TEMP_C..MAX_PHYSIO_SKIN_TEMP_C }
        .sortedBy { it.first }
        .map { (ts, c) -> ts to Units.cToF(c) }
        .toList()

    if (validF.isEmpty()) {
        return LiveSkinTempResult(
            state = CardState.gate("skin temperature readings", 0, 1),
            sampleCountTotal = 0,
            daySampleCount = 0,
            dayLabel = null,
            isToday = false,
            latestUnix = null,
            latestF = null,
            dayMinF = null,
            dayMedianF = null,
            dayMaxF = null,
            deltaFromDayMedianF = null,
            rateFPerHour = null,
            ageMinutes = null,
            peripheralBand = null,
        )
    }

    val todayDate = safeInstantOfEpochSecond(nowUnix).atZone(zone).toLocalDate()
    val todayReadings = validF.filter { (ts, _) ->
        safeInstantOfEpochSecond(ts).atZone(zone).toLocalDate() == todayDate
    }

    val targetDate: LocalDate
    val dayReadings: List<Pair<Long, Double>>
    val isToday: Boolean
    if (todayReadings.isNotEmpty()) {
        targetDate = todayDate
        dayReadings = todayReadings
        isToday = true
    } else {
        targetDate = safeInstantOfEpochSecond(validF.last().first).atZone(zone).toLocalDate()
        dayReadings = validF.filter { (ts, _) ->
            safeInstantOfEpochSecond(ts).atZone(zone).toLocalDate() == targetDate
        }
        isToday = false
    }

    val dayVals = dayReadings.map { it.second }
    val latestUnix = dayReadings.last().first
    val latestF = dayReadings.last().second
    val dayMinF = dayVals.min()
    val dayMaxF = dayVals.max()
    val dayMedianF = bodyMedian(dayVals)!!
    val deltaFromMedian = latestF - dayMedianF

    // Short-term warming/cooling velocity over the trailing up-to-60-minute window.
    val recentWindow = dayReadings.filter { (ts, _) -> ts >= latestUnix - RATE_WINDOW_SEC }
    val rateFPerHour = if (recentWindow.size >= 2 &&
        recentWindow.last().first - recentWindow.first().first >= MIN_RATE_SPAN_SEC
    ) {
        val t0 = recentWindow.first().first
        val xs = recentWindow.map { (ts, _) -> (ts - t0).toDouble() / 3600.0 }
        val ys = recentWindow.map { it.second }
        fitLinearRegression(xs, ys)?.slope
    } else {
        null
    }

    val ageMinutes = if (isValidEpochSec(nowUnix) && latestUnix.toDouble() <= nowUnix.toDouble() + 300.0) {
        max(0.0, (nowUnix.toDouble() - latestUnix.toDouble()) / 60.0)
    } else {
        null
    }

    val band = when {
        latestF < DISTAL_TYPICAL_LOW_F -> "cool periphery"
        latestF > DISTAL_TYPICAL_HIGH_F -> "warm periphery"
        else -> "typical range"
    }

    return LiveSkinTempResult(
        state = CardState.Ready,
        sampleCountTotal = validF.size,
        daySampleCount = dayReadings.size,
        dayLabel = targetDate.toString(),
        isToday = isToday,
        latestUnix = latestUnix,
        latestF = latestF,
        dayMinF = dayMinF,
        dayMedianF = dayMedianF,
        dayMaxF = dayMaxF,
        deltaFromDayMedianF = deltaFromMedian,
        rateFPerHour = rateFPerHour,
        ageMinutes = ageMinutes,
        peripheralBand = band,
    )
}

// ── 2. Continuous Raw Thermal Trace Gate (Inherited Engine Wrapper) ─────────────────────────

data class RawThermalCardData(
    val state: CardState,
    val summary: RawThermalSummary,
)

fun buildRawThermalCardData(tempsC: List<Pair<Long, Double>>): RawThermalCardData {
    val summary = computeRawThermalStats(tempsC)
    return RawThermalCardData(
        state = CardState.gate("skin temperature readings", summary.sampleCount, 2),
        summary = summary,
    )
}

// ── 3. Nightly Skin Temperature Deviation vs Causal Personal Baseline ───────────────────────

private const val TEMP_BASELINE_LOOKBACK_DAYS = 30L
private const val TEMP_DEV_MIN_NIGHTS = 4
private const val TEMP_OUTSIDE_ABS_F = 0.9    // +0.5°C
private const val TEMP_SHIFT_ABS_F = 0.5      // ~+0.28°C
private const val TEMP_ROBUST_Z_LIMIT = 2.0
private const val TEMP_MATURE_PRIOR_NIGHTS = 14

data class CausalTempNight(
    val date: String,
    val tempF: Double,
    val baselineF: Double?,
    val deltaF: Double?,
    val priorCount: Int,
    val robustSdF: Double?,
    val robustZ: Double?,
)

data class NightlyTempDeviationResult(
    val state: CardState,
    val validNights: Int,
    val nights: List<CausalTempNight>,
    val driftPoints: List<ThermalDriftPoint>,
    val latestTempF: Double?,
    val latestBaselineF: Double?,
    val latestDeltaF: Double?,
    val latestPriorCount: Int,
    val latestRobustZ: Double?,
    val baselineMature: Boolean,
    val status: String?, // "within usual range" | "slightly warm" | "slightly cool" | "outside usual range (warm)" | "outside usual range (cool)"
    val outsideUsualRange: Boolean,
)

fun computeNightlyTempDeviation(summary: Summary): NightlyTempDeviationResult {
    val raw = primaryNightsByWakeDate(summary).mapNotNull { (date, night) ->
        val c = night.skinTemp?.takeIf { it.isFinite() && it in MIN_PHYSIO_SKIN_TEMP_C..MAX_PHYSIO_SKIN_TEMP_C }
            ?: return@mapNotNull null
        date to Units.cToF(c)
    }

    if (raw.isEmpty()) {
        return NightlyTempDeviationResult(
            state = CardState.gate("nights with skin temp", 0, TEMP_DEV_MIN_NIGHTS),
            validNights = 0,
            nights = emptyList(),
            driftPoints = emptyList(),
            latestTempF = null,
            latestBaselineF = null,
            latestDeltaF = null,
            latestPriorCount = 0,
            latestRobustZ = null,
            baselineMature = false,
            status = null,
            outsideUsualRange = false,
        )
    }

    val causalNights = ArrayList<CausalTempNight>(raw.size)
    val driftPoints = ArrayList<ThermalDriftPoint>(raw.size)

    for (i in raw.indices) {
        val (curDate, tempF) = raw[i]
        val cutoff = curDate.minusDays(TEMP_BASELINE_LOOKBACK_DAYS)
        val priors = ArrayList<Double>()
        for (j in i - 1 downTo 0) {
            val (pDate, pTempF) = raw[j]
            if (pDate.isBefore(cutoff)) break
            if (pDate.isBefore(curDate)) {
                priors.add(pTempF)
            }
        }
        val baseline = bodyMedian(priors)
        val delta = baseline?.let { tempF - it }
        val rSd = if (priors.size >= 5 && baseline != null) bodyRobustSd(priors, baseline) else null
        val rZ = if (delta != null && rSd != null) delta / rSd else null

        causalNights.add(
            CausalTempNight(
                date = curDate.toString(),
                tempF = tempF,
                baselineF = baseline,
                deltaF = delta,
                priorCount = priors.size,
                robustSdF = rSd,
                robustZ = rZ,
            )
        )
        if (delta != null) {
            driftPoints.add(
                ThermalDriftPoint(
                    day = curDate.toString(),
                    tempF = tempF,
                    deltaF = delta,
                )
            )
        }
    }

    val latest = causalNights.last()
    val effectiveNights = min(raw.size, latest.priorCount + 1)
    val state = CardState.gate("nights with skin temp in 30d", effectiveNights, TEMP_DEV_MIN_NIGHTS)

    val delta = latest.deltaF
    val z = latest.robustZ
    val zFlagWarm = z != null && z >= TEMP_ROBUST_Z_LIMIT && latest.priorCount >= 7
    val zFlagCool = z != null && z <= -TEMP_ROBUST_Z_LIMIT && latest.priorCount >= 7

    val outsideWarm = delta != null && (delta >= TEMP_OUTSIDE_ABS_F || zFlagWarm)
    val outsideCool = delta != null && (delta <= -TEMP_OUTSIDE_ABS_F || zFlagCool)
    val status = when {
        state !is CardState.Ready || delta == null -> null
        outsideWarm -> "outside usual range (warm)"
        outsideCool -> "outside usual range (cool)"
        delta >= TEMP_SHIFT_ABS_F -> "slightly warm"
        delta <= -TEMP_SHIFT_ABS_F -> "slightly cool"
        else -> "within usual range"
    }

    return NightlyTempDeviationResult(
        state = state,
        validNights = raw.size,
        nights = causalNights,
        driftPoints = driftPoints,
        latestTempF = latest.tempF,
        latestBaselineF = latest.baselineF,
        latestDeltaF = latest.deltaF,
        latestPriorCount = latest.priorCount,
        latestRobustZ = latest.robustZ,
        baselineMature = latest.priorCount >= TEMP_MATURE_PRIOR_NIGHTS,
        status = status,
        outsideUsualRange = outsideWarm || outsideCool,
    )
}

// ── 4. Thermal Stability & 7-Day Temperature Slope ──────────────────────────────────────────

private const val THERMAL_STABILITY_MIN_NIGHTS = 5
private const val THERMAL_SLOPE_MIN_7D_NIGHTS = 4

data class ThermalStabilityPoint(
    val date: String,
    val tempF: Double,
    val in7dWindow: Boolean,
)

data class ThermalStabilityResult(
    val state: CardState,
    val validNights: Int,
    val points: List<ThermalStabilityPoint>,
    val meanF: Double?,
    val sdF: Double?,
    val iqrF: Double?,
    val slopeFPerWeek: Double?,
    val slope7dCount: Int,
    val trendStartIndex: Int?,
    val trendEndIndex: Int?,
    val trendStartF: Double?,
    val trendEndF: Double?,
    val warmStreakNights: Int,
    val stabilityLabel: String?, // "very steady" | "typical" | "variable"
)

fun computeThermalStability(summary: Summary): ThermalStabilityResult {
    val raw = primaryNightsByWakeDate(summary).mapNotNull { (date, night) ->
        val c = night.skinTemp?.takeIf { it.isFinite() && it in MIN_PHYSIO_SKIN_TEMP_C..MAX_PHYSIO_SKIN_TEMP_C }
            ?: return@mapNotNull null
        date to Units.cToF(c)
    }

    if (raw.size < THERMAL_STABILITY_MIN_NIGHTS) {
        return ThermalStabilityResult(
            state = CardState.gate("nights with skin temp", raw.size, THERMAL_STABILITY_MIN_NIGHTS),
            validNights = raw.size,
            points = emptyList(),
            meanF = null,
            sdF = null,
            iqrF = null,
            slopeFPerWeek = null,
            slope7dCount = 0,
            trendStartIndex = null,
            trendEndIndex = null,
            trendStartF = null,
            trendEndF = null,
            warmStreakNights = 0,
            stabilityLabel = null,
        )
    }

    val recent14 = raw.takeLast(14)
    val latestDate = recent14.last().first
    val win7Start = latestDate.minusDays(6)

    val points = recent14.map { (d, tf) ->
        ThermalStabilityPoint(
            date = d.toString(),
            tempF = tf,
            in7dWindow = !d.isBefore(win7Start) && !d.isAfter(latestDate),
        )
    }

    val vals14 = recent14.map { it.second }
    val meanF = vals14.sum() / vals14.size.toDouble()
    val sdF = bodySampleSd(vals14)
    val iqrF = bodyIqr(vals14)

    val indexed7d = recent14.withIndex().filter { (_, pair) ->
        !pair.first.isBefore(win7Start) && !pair.first.isAfter(latestDate)
    }

    val slopeFPerWeek: Double?
    val trendStartIndex: Int?
    val trendEndIndex: Int?
    val trendStartF: Double?
    val trendEndF: Double?
    if (indexed7d.size >= THERMAL_SLOPE_MIN_7D_NIGHTS) {
        val origin = indexed7d.first().value.first
        val xs = indexed7d.map { (_, pair) -> ChronoUnit.DAYS.between(origin, pair.first).toDouble() }
        val ys = indexed7d.map { (_, pair) -> pair.second }
        val fit = fitLinearRegression(xs, ys)
        if (fit != null) {
            slopeFPerWeek = fit.slope * 7.0
            trendStartIndex = indexed7d.first().index
            trendEndIndex = indexed7d.last().index
            trendStartF = fit.intercept + fit.slope * xs.first()
            trendEndF = fit.intercept + fit.slope * xs.last()
        } else {
            slopeFPerWeek = null
            trendStartIndex = null
            trendEndIndex = null
            trendStartF = null
            trendEndF = null
        }
    } else {
        slopeFPerWeek = null
        trendStartIndex = null
        trendEndIndex = null
        trendStartF = null
        trendEndF = null
    }

    // Count consecutive recent nights at or above +0.5°F over causal baseline.
    val dev = computeNightlyTempDeviation(summary)
    var streak = 0
    for (n in dev.nights.asReversed()) {
        val d = n.deltaF
        if (d != null && d >= TEMP_SHIFT_ABS_F) {
            streak++
        } else {
            break
        }
    }

    val stabilityLabel = sdF?.let {
        when {
            it < 0.4 -> "very steady"
            it <= 0.8 -> "typical"
            else -> "variable"
        }
    }

    return ThermalStabilityResult(
        state = CardState.Ready,
        validNights = raw.size,
        points = points,
        meanF = meanF,
        sdF = sdF,
        iqrF = iqrF,
        slopeFPerWeek = slopeFPerWeek,
        slope7dCount = indexed7d.size,
        trendStartIndex = trendStartIndex,
        trendEndIndex = trendEndIndex,
        trendStartF = trendStartF,
        trendEndF = trendEndF,
        warmStreakNights = streak,
        stabilityLabel = stabilityLabel,
    )
}

// ── 5. Within-Night Skin Temperature Curve (Krauchi 2007) ───────────────────────────────────

private const val OVERNIGHT_TEMP_MIN_SAMPLES = 6
private const val COMPOSITE_BINS = 20
private const val COMPOSITE_MIN_NIGHTS = 3

data class OvernightTempCurveResult(
    val state: CardState,
    val qualifyingNights: Int,
    val nightDate: String?,
    val startLabel: String?,
    val endLabel: String?,
    val tempsF: List<Double>,
    val spanStart: Double,
    val spanEnd: Double,
    val onsetChangeF: Double?,
    val plateauMedianF: Double?,
    val preWakeChangeF: Double?,
    val minF: Double?,
    val maxF: Double?,
    val amplitudeF: Double?,
    val peakFraction: Double?,
    val compositeMedianF: List<Double>, // 20 normalized bins when >= 3 nights qualify
)

fun computeOvernightTempCurve(summary: Summary): OvernightTempCurveResult {
    data class CurveNight(
        val date: String,
        val start: String?,
        val end: String?,
        val tempsF: List<Double>,
        val spanStart: Double,
        val spanEnd: Double,
    )

    val qualifying = primaryNightsByWakeDate(summary).mapNotNull { (date, night) ->
        val rawSeries = night.series?.temp.orEmpty()
        val validF = rawSeries
            .filter { it.isFinite() && it in MIN_PHYSIO_SKIN_TEMP_C..MAX_PHYSIO_SKIN_TEMP_C }
            .map(Units::cToF)
        if (validF.size < OVERNIGHT_TEMP_MIN_SAMPLES) return@mapNotNull null

        val rawSpan = night.series?.tempSpan
        val (s0, s1) = if (rawSpan != null && rawSpan.size == 2 &&
            rawSpan[0].isFinite() && rawSpan[1].isFinite()
        ) {
            val a = rawSpan[0].coerceIn(0.0, 1.0)
            val b = rawSpan[1].coerceIn(0.0, 1.0)
            if (b > a + 0.01) a to b else 0.0 to 1.0
        } else {
            0.0 to 1.0
        }
        CurveNight(date.toString(), night.start, night.end, validF, s0, s1)
    }

    if (qualifying.isEmpty()) {
        return OvernightTempCurveResult(
            state = CardState.gate("nights with overnight temp curve", 0, 1),
            qualifyingNights = 0,
            nightDate = null,
            startLabel = null,
            endLabel = null,
            tempsF = emptyList(),
            spanStart = 0.0,
            spanEnd = 1.0,
            onsetChangeF = null,
            plateauMedianF = null,
            preWakeChangeF = null,
            minF = null,
            maxF = null,
            amplitudeF = null,
            peakFraction = null,
            compositeMedianF = emptyList(),
        )
    }

    val latest = qualifying.last()
    val vals = latest.tempsF
    val m = vals.size

    // Krauchi (2007) 3-phase split: first 25% onset warming, middle 50% plateau, final 25% pre-wake.
    val q1End = max(2, (m * 0.25).roundToInt())
    val q3Start = min(m - 2, max(q1End, (m * 0.75).roundToInt()))
    val onsetSlice = vals.subList(0, q1End)
    val plateauSlice = if (q3Start > q1End) vals.subList(q1End, q3Start) else vals.subList(1, m - 1)
    val preWakeSlice = vals.subList(q3Start, m)

    val onsetChange = onsetSlice.last() - onsetSlice.first()
    val plateauMedian = bodyMedian(plateauSlice)!!
    val preWakeChange = preWakeSlice.last() - plateauMedian
    val minF = vals.min()
    val maxF = vals.max()
    val peakIdx = vals.indexOfFirst { it == maxF }.coerceAtLeast(0)
    val peakFraction = latest.spanStart +
        (latest.spanEnd - latest.spanStart) * (peakIdx.toDouble() / (m - 1).toDouble())

    // Optional multi-night composite median on 20 normalized sleep-window positions when >= 3 nights exist.
    val composite = if (qualifying.size >= COMPOSITE_MIN_NIGHTS) {
        val recent = qualifying.takeLast(14)
        val bins = Array(COMPOSITE_BINS) { ArrayList<Double>(recent.size) }
        for (n in recent) {
            val samples = n.tempsF
            for (k in 0 until COMPOSITE_BINS) {
                val frac = k.toDouble() / (COMPOSITE_BINS - 1).toDouble()
                val pos = frac * (samples.size - 1).toDouble()
                val lo = floor(pos).toInt().coerceIn(0, samples.size - 1)
                val hi = min(samples.size - 1, lo + 1)
                val w = pos - lo
                bins[k].add(samples[lo] + w * (samples[hi] - samples[lo]))
            }
        }
        bins.mapNotNull { bodyMedian(it) }
    } else {
        emptyList()
    }

    return OvernightTempCurveResult(
        state = CardState.Ready,
        qualifyingNights = qualifying.size,
        nightDate = latest.date,
        startLabel = latest.start,
        endLabel = latest.end,
        tempsF = vals,
        spanStart = latest.spanStart,
        spanEnd = latest.spanEnd,
        onsetChangeF = onsetChange,
        plateauMedianF = plateauMedian,
        preWakeChangeF = preWakeChange,
        minF = minF,
        maxF = maxF,
        amplitudeF = maxF - minF,
        peakFraction = peakFraction,
        compositeMedianF = composite,
    )
}
