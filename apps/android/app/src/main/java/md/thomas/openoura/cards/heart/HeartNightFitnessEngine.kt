package md.thomas.openoura.cards.heart

import md.thomas.openoura.aggregations.HourlyHrPayload
import md.thomas.openoura.aggregations.RawRingTelemetry
import md.thomas.openoura.aggregations.decodeHourlyHr
import md.thomas.openoura.aggregations.formatClockHour
import md.thomas.openoura.aggregations.parseClockHour
import md.thomas.openoura.aggregations.shiftBedtimeHour
import md.thomas.openoura.aggregations.wrapClockHour
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import md.thomas.openoura.trends.parseStoredLocalDay
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Pure JVM engines for the Heart domain's Night and Fitness sections:
// 10. Resting Heart Rate Level & NHANES Norms (Ostchega et al. 2011)
// 11. Nocturnal HR Dipping Percentage (O'Brien 1988 / Ben-Dov 2007)
// 12. Nocturnal HR Curve & Nadir Timing (Trinder 2001 / Boudreau 2013)
// 13. VO2max Cardiovascular Fitness vs FRIEND Registry (Kaminsky et al. 2015)
// 14. Vascular Age & Pulse Wave Velocity Norms (Arterial Stiffness Collaboration 2010)

private val PERCENTILE_KNOTS = doubleArrayOf(5.0, 10.0, 25.0, 50.0, 75.0, 90.0, 95.0)

/** Piecewise-linear percentile interpolation over monotonically increasing knot values. */
internal fun interpolatePercentile(value: Double, knots: DoubleArray): Double {
    require(knots.size == PERCENTILE_KNOTS.size)
    if (value <= knots.first()) {
        val step = max(knots[1] - knots[0], 1e-6)
        val frac = (knots[0] - value) / step
        return (PERCENTILE_KNOTS[0] - frac * 5.0).coerceIn(1.0, 5.0)
    }
    if (value >= knots.last()) {
        val last = knots.lastIndex
        val step = max(knots[last] - knots[last - 1], 1e-6)
        val frac = (value - knots[last]) / step
        return (PERCENTILE_KNOTS[last] + frac * 5.0).coerceIn(95.0, 99.0)
    }
    for (i in 0 until knots.lastIndex) {
        val lo = knots[i]
        val hi = knots[i + 1]
        if (value <= hi) {
            val frac = if (hi - lo > 1e-9) (value - lo) / (hi - lo) else 0.5
            return PERCENTILE_KNOTS[i] + frac * (PERCENTILE_KNOTS[i + 1] - PERCENTILE_KNOTS[i])
        }
    }
    return 50.0
}

/** Selects the longest primary night per wake date, chronologically oldest first. */
internal fun primaryNightsChronological(summary: Summary): List<Pair<LocalDate, NightRow>> {
    val best = TreeMap<LocalDate, Pair<Double, NightRow>>()
    for (night in summary.nights) {
        val wakeStr = summary.wakeYmd(night) ?: night.ymd ?: continue
        val wakeDate = parseStoredLocalDay(wakeStr) ?: continue
        val curDur = night.inBedH?.takeIf { it.isFinite() && it > 0.0 && it <= 24.0 }
            ?: night.metrics?.asleepMin?.takeIf { it.isFinite() && it in 1.0..1440.0 }?.div(60.0)
            ?: -1.0
        val prev = best[wakeDate]
        if (prev == null || curDur > prev.first) {
            best[wakeDate] = curDur to night
        }
    }
    return best.entries.map { it.key to it.value.second }
}

private fun normalizeSexCode(sex: String?): Char {
    val c = sex?.trim()?.firstOrNull()?.uppercaseChar() ?: return 'U'
    return when (c) {
        'M' -> 'M'
        'F' -> 'F'
        else -> 'U'
    }
}

private fun averageArrays(a: DoubleArray, b: DoubleArray): DoubleArray =
    DoubleArray(a.size) { i -> (a[i] + b[i]) / 2.0 }

// ── 10. Resting Heart Rate Level & NHANES Norms (Ostchega et al. 2011) ───────────────────────

data class RestingHrPoint(
    val date: String,
    val rhrBpm: Double,
)

data class RhrNormBracket(
    val ageGroupLabel: String,
    val sexLabel: String,
    val p5: Double,
    val p10: Double,
    val p25: Double,
    val p50: Double,
    val p75: Double,
    val p90: Double,
    val p95: Double,
) {
    val knots: DoubleArray get() = doubleArrayOf(p5, p10, p25, p50, p75, p90, p95)
}

data class RestingHrHistorySummary(
    val state: CardState,
    val nightCount: Int,
    val points: List<RestingHrPoint>,
    val latestRhrBpm: Double?,
    val medianRhrBpm: Double?,
    val minRhrBpm: Double?,
    val maxRhrBpm: Double?,
    val recent7dMeanBpm: Double?,
    val slopeBpmPer30d: Double?, // OLS slope over up to 30 recent nights when >= 7 nights exist
    val normBracket: RhrNormBracket,
    val nhanesPercentile: Double?, // Lower percentile = slower resting HR than adult peers
    val allPoints: List<RestingHrPoint> = points,
)

/**
 * Ostchega et al. (2011) NHANES 1999-2008 resting pulse percentiles (bpm) for U.S. adults.
 * Averages male and female reference brackets when sex is unspecified.
 */
fun ostchegaRhrNorms(ageYears: Double?, sex: String?): RhrNormBracket {
    val age = ageYears?.takeIf { it.isFinite() && it > 0.0 } ?: HEART_DEFAULT_AGE_YEARS
    val sexCode = normalizeSexCode(sex)

    val (ageLabel, male, female) = when {
        age < 40.0 -> Triple(
            "20-39",
            doubleArrayOf(52.0, 55.0, 61.0, 69.0, 76.0, 84.0, 89.0),
            doubleArrayOf(57.0, 61.0, 66.0, 74.0, 82.0, 89.0, 95.0),
        )
        age < 60.0 -> Triple(
            "40-59",
            doubleArrayOf(52.0, 55.0, 61.0, 68.0, 77.0, 85.0, 90.0),
            doubleArrayOf(56.0, 60.0, 64.0, 71.0, 79.0, 86.0, 92.0),
        )
        age < 80.0 -> Triple(
            "60-79",
            doubleArrayOf(50.0, 54.0, 60.0, 67.0, 75.0, 84.0, 91.0),
            doubleArrayOf(56.0, 60.0, 64.0, 70.0, 78.0, 86.0, 92.0),
        )
        else -> Triple(
            "80+",
            doubleArrayOf(51.0, 54.0, 61.0, 68.0, 78.0, 86.0, 94.0),
            doubleArrayOf(56.0, 59.0, 64.0, 71.0, 77.0, 86.0, 93.0),
        )
    }

    val (sexLabel, knots) = when (sexCode) {
        'M' -> "Men" to male
        'F' -> "Women" to female
        else -> "Adults" to averageArrays(male, female)
    }

    return RhrNormBracket(
        ageGroupLabel = ageLabel,
        sexLabel = sexLabel,
        p5 = knots[0],
        p10 = knots[1],
        p25 = knots[2],
        p50 = knots[3],
        p75 = knots[4],
        p90 = knots[5],
        p95 = knots[6],
    )
}

/**
 * Computes nightly lowest resting heart rate history, summary level, 30-day drift slope, and
 * standing relative to Ostchega (2011) NHANES adult reference norms.
 */
fun computeRestingHrHistory(summary: Summary): RestingHrHistorySummary {
    val normBracket = ostchegaRhrNorms(summary.profile?.age, summary.profile?.sex)

    val series = primaryNightsChronological(summary).mapNotNull { (day, night) ->
        val rhr = night.rhr?.takeIf { it.isFinite() && it in 30.0..140.0 } ?: return@mapNotNull null
        day to rhr
    }

    val n = series.size
    val state = CardState.gate("nights with resting HR", have = n, need = 1)
    if (n == 0) {
        return RestingHrHistorySummary(
            state = state,
            nightCount = 0,
            points = emptyList(),
            latestRhrBpm = null,
            medianRhrBpm = null,
            minRhrBpm = null,
            maxRhrBpm = null,
            recent7dMeanBpm = null,
            slopeBpmPer30d = null,
            normBracket = normBracket,
            nhanesPercentile = null,
        )
    }

    val vals = series.map { it.second }.sorted()
    val latest = series.last().second
    val median = heartQuantile(vals, 0.50)

    val recent7 = series.takeLast(7).map { it.second }
    val recent7dMean = if (recent7.size >= 3) heartMean(recent7) else null

    val recent30 = series.takeLast(30)
    val slopePer30d = if (recent30.size >= 7) {
        val d0 = recent30.first().first
        val xs = recent30.map { ChronoUnit.DAYS.between(d0, it.first).toDouble() }
        val ys = recent30.map { it.second }
        val mx = xs.sum() / xs.size
        val my = ys.sum() / ys.size
        var sXX = 0.0
        var sXY = 0.0
        for (i in xs.indices) {
            val dx = xs[i] - mx
            sXX += dx * dx
            sXY += dx * (ys[i] - my)
        }
        if (sXX > 1e-6) ((sXY / sXX) * 30.0).takeIf { it.isFinite() } else null
    } else {
        null
    }

    val refForNorm = median ?: latest
    val pct = interpolatePercentile(refForNorm, normBracket.knots)

    return RestingHrHistorySummary(
        state = state,
        nightCount = n,
        points = recent30.map { (day, rhr) -> RestingHrPoint(day.toString(), rhr) },
        latestRhrBpm = latest,
        medianRhrBpm = median,
        minRhrBpm = vals.first(),
        maxRhrBpm = vals.last(),
        recent7dMeanBpm = recent7dMean,
        slopeBpmPer30d = slopePer30d,
        normBracket = normBracket,
        nhanesPercentile = pct,
        allPoints = series.map { (day, rhr) -> RestingHrPoint(day.toString(), rhr) },
    )
}

// ── 11. Nocturnal HR Dipping Percentage (O'Brien 1988 / Ben-Dov 2007) ────────────────────────

data class NocturnalDipPair(
    val date: String,
    val daytimeHrBpm: Double,
    val sleepingHrBpm: Double,
    val dropBpm: Double,
    val dipPct: Double, // (daytime - sleep) / daytime * 100
)

data class NocturnalHrDipSummary(
    val state: CardState,
    val pairCount: Int,
    val isDateMatched: Boolean,
    val pairs: List<NocturnalDipPair>,
    val latestDipPct: Double?,
    val meanDipPct: Double?,
    val meanDaytimeBpm: Double?,
    val meanSleepingBpm: Double?,
    val meanDropBpm: Double?,
    val dipPattern: String?, // "reverse dip" | "blunted dip" | "typical dip" | "deep dip" | null
    val allPairs: List<NocturnalDipPair> = pairs,
)

private val DAYTIME_HOURS = 8..21
private const val MIN_DAYTIME_HOURS_FOR_MATCH = 2
private const val MIN_DAYTIME_SAMPLES_AGGREGATE = 20

/**
 * Computes nocturnal heart rate dipping percentage (`(daytime - sleeping) / daytime * 100`) per
 * O'Brien (1988) and Ben-Dov et al. (2007), where >= 10% decline defines normal cardiac dipping.
 *
 * Matches each primary night's sleeping HR against daytime waking hours (`08:00-21:59`) from
 * `hourlyHrRaw` on the same wake or onset calendar day. Falls back to an aggregate daytime vs
 * sleeping comparison when dates do not overlap yet but both daytime samples and nights exist.
 */
fun computeNocturnalHrDip(ctx: CardContext): NocturnalHrDipSummary = computeNocturnalHrDip(
    summary = ctx.summary,
    hourly = decodeHourlyHr(ctx.hourlyHrRaw),
    telemetry = ctx.telemetry,
)

fun computeNocturnalHrDip(
    summary: Summary,
    hourly: HourlyHrPayload?,
    telemetry: RawRingTelemetry,
): NocturnalHrDipSummary {
    val nights = primaryNightsChronological(summary)

    // Group valid daytime hourly bins by calendar date (ymd).
    val daytimeByDay = HashMap<LocalDate, MutableList<Double>>()
    val allDaytimeBinMedians = ArrayList<Double>()
    if (hourly != null) {
        for (bin in hourly.bins) {
            if (bin.hour !in DAYTIME_HOURS) continue
            val med = bin.median?.takeIf { it.isFinite() && it in HEART_MIN_BPM..HEART_MAX_BPM }
                ?: continue
            allDaytimeBinMedians.add(med)
            val d = parseStoredLocalDay(bin.ymd) ?: continue
            daytimeByDay.getOrPut(d) { ArrayList() }.add(med)
        }
    }

    val matchedPairs = ArrayList<NocturnalDipPair>()
    val nightMeans = ArrayList<Pair<LocalDate, Double>>()

    for ((wakeDate, night) in nights) {
        val sleepHr = sleepingMeanHr(night) ?: continue
        nightMeans.add(wakeDate to sleepHr)

        // Pair night with daytime waking hours of the wake day, else the preceding onset day.
        val wakeDayBins = daytimeByDay[wakeDate]?.takeIf { it.size >= MIN_DAYTIME_HOURS_FOR_MATCH }
        val prevDayBins = daytimeByDay[wakeDate.minusDays(1)]
            ?.takeIf { it.size >= MIN_DAYTIME_HOURS_FOR_MATCH }
        val dayBins = wakeDayBins ?: prevDayBins ?: continue

        val dayHr = heartMean(dayBins) ?: continue
        if (dayHr <= 1e-6) continue
        val drop = dayHr - sleepHr
        val dipPct = (drop / dayHr) * 100.0
        matchedPairs.add(
            NocturnalDipPair(
                date = wakeDate.toString(),
                daytimeHrBpm = dayHr,
                sleepingHrBpm = sleepHr,
                dropBpm = drop,
                dipPct = dipPct,
            )
        )
    }

    if (matchedPairs.isNotEmpty()) {
        val recent = matchedPairs.takeLast(14)
        val meanDip = heartMean(recent.map { it.dipPct })
        val latestDip = recent.last().dipPct
        return NocturnalHrDipSummary(
            state = CardState.Ready,
            pairCount = matchedPairs.size,
            isDateMatched = true,
            pairs = recent,
            latestDipPct = latestDip,
            meanDipPct = meanDip,
            meanDaytimeBpm = heartMean(recent.map { it.daytimeHrBpm }),
            meanSleepingBpm = heartMean(recent.map { it.sleepingHrBpm }),
            meanDropBpm = heartMean(recent.map { it.dropBpm }),
            dipPattern = classifyDipPattern(meanDip ?: latestDip),
            allPairs = matchedPairs,
        )
    }

    // Aggregate fallback when both sleeping nights and daytime HR exist on non-overlapping dates.
    val aggDayHr: Double? = when {
        allDaytimeBinMedians.size >= MIN_DAYTIME_HOURS_FOR_MATCH -> heartMean(allDaytimeBinMedians)
        else -> {
            val raw = telemetry.hrBpmSamples.filter { it.isFinite() && it in HEART_MIN_BPM..HEART_MAX_BPM }
            if (raw.size >= MIN_DAYTIME_SAMPLES_AGGREGATE) heartMean(raw) else null
        }
    }
    val aggSleepHr = heartMean(nightMeans.map { it.second })

    if (aggDayHr != null && aggSleepHr != null && aggDayHr > 1e-6 && nightMeans.isNotEmpty()) {
        val drop = aggDayHr - aggSleepHr
        val dipPct = (drop / aggDayHr) * 100.0
        val singlePair = NocturnalDipPair(
            date = nightMeans.last().first.toString(),
            daytimeHrBpm = aggDayHr,
            sleepingHrBpm = aggSleepHr,
            dropBpm = drop,
            dipPct = dipPct,
        )
        return NocturnalHrDipSummary(
            state = CardState.Ready,
            pairCount = 1,
            isDateMatched = false,
            pairs = listOf(singlePair),
            latestDipPct = dipPct,
            meanDipPct = dipPct,
            meanDaytimeBpm = aggDayHr,
            meanSleepingBpm = aggSleepHr,
            meanDropBpm = drop,
            dipPattern = classifyDipPattern(dipPct),
        )
    }

    val gateState = if (nightMeans.isEmpty()) {
        CardState.gate("nights with sleeping HR", have = 0, need = 1)
    } else {
        CardState.gate("daytime HR hours to pair with sleep", have = allDaytimeBinMedians.size, need = MIN_DAYTIME_HOURS_FOR_MATCH)
    }

    return NocturnalHrDipSummary(
        state = gateState,
        pairCount = 0,
        isDateMatched = false,
        pairs = emptyList(),
        latestDipPct = null,
        meanDipPct = null,
        meanDaytimeBpm = aggDayHr,
        meanSleepingBpm = aggSleepHr,
        meanDropBpm = null,
        dipPattern = null,
    )
}

private fun sleepingMeanHr(night: NightRow): Double? {
    val trace = night.series?.hr
        ?.filter { it.isFinite() && it in HEART_MIN_BPM..200.0 }
        .orEmpty()
    if (trace.isNotEmpty()) return heartMean(trace)
    return night.rhr?.takeIf { it.isFinite() && it in HEART_MIN_BPM..200.0 }
}

private fun classifyDipPattern(dipPct: Double): String = when {
    dipPct < 0.0 -> "reverse dip"
    dipPct < 10.0 -> "blunted dip"
    dipPct <= 20.0 -> "typical dip"
    else -> "deep dip"
}

// ── 12. Nocturnal HR Curve & Nadir Timing (Trinder 2001 / Boudreau 2013) ─────────────────────

data class NocturnalCurvePoint(
    val progressPct: Double, // 0.0 .. 100.0 across sleep window
    val latestBpm: Double,
    val medianBpm: Double?,
    val p25Bpm: Double?,
    val p75Bpm: Double?,
)

data class NocturnalHrCurveSummary(
    val state: CardState,
    val nightCount: Int,
    val latestDate: String?,
    val nadirProgressPct: Double?, // 0..100% through the night
    val nadirClockLabel: String?,  // Estimated wall-clock time of nadir (e.g. "02:45")
    val nadirBpm: Double?,
    val firstHalfMeanBpm: Double?,
    val secondHalfMeanBpm: Double?,
    val shape: String?, // "hammock" | "downward slope" | "early drop" | "flat" | null
    val medianNadirProgressPct: Double?,
    val curvePoints: List<NocturnalCurvePoint>,
    val allNadirPoints: List<Pair<String, Double>> = emptyList(),
)

internal const val NOCTURNAL_CURVE_MIN_SAMPLES = 6
private const val NOCTURNAL_CURVE_BINS = 20

/**
 * Maps each night's `NightRow.series.hr` onto a normalized 0-100% sleep-progress axis to pinpoint
 * the overnight heart rate nadir, classify the nocturnal autonomic trajectory (hammock, downward
 * slope, early drop, or flat), and build a multi-night median curve.
 */
fun computeNocturnalHrCurve(summary: Summary): NocturnalHrCurveSummary {
    data class ValidNightTrace(
        val date: LocalDate,
        val night: NightRow,
        val hr: List<Double>,
        val resampled: DoubleArray,
        val nadirPct: Double,
        val nadirBpm: Double,
    )

    val validNights = ArrayList<ValidNightTrace>()
    for ((date, night) in primaryNightsChronological(summary)) {
        val trace = night.series?.hr
            ?.filter { it.isFinite() && it in HEART_MIN_BPM..200.0 }
            .orEmpty()
        if (trace.size < NOCTURNAL_CURVE_MIN_SAMPLES) continue

        var minIdx = 0
        var minVal = trace[0]
        for (i in 1 until trace.size) {
            if (trace[i] < minVal) {
                minVal = trace[i]
                minIdx = i
            }
        }
        val nadirPct = 100.0 * minIdx.toDouble() / (trace.size - 1).toDouble()
        val resampled = resampleLinear(trace, NOCTURNAL_CURVE_BINS)
        validNights.add(ValidNightTrace(date, night, trace, resampled, nadirPct, minVal))
    }

    val n = validNights.size
    val state = CardState.gate("nights with HR trace", have = n, need = 1)
    if (n == 0) {
        return NocturnalHrCurveSummary(
            state = state,
            nightCount = 0,
            latestDate = null,
            nadirProgressPct = null,
            nadirClockLabel = null,
            nadirBpm = null,
            firstHalfMeanBpm = null,
            secondHalfMeanBpm = null,
            shape = null,
            medianNadirProgressPct = null,
            curvePoints = emptyList(),
        )
    }

    val latest = validNights.last()
    val halfSplit = latest.hr.size / 2
    val firstHalfMean = heartMean(latest.hr.subList(0, halfSplit))
    val secondHalfMean = heartMean(latest.hr.subList(halfSplit, latest.hr.size))

    val spanBpm = latest.hr.max() - latest.nadirBpm
    val tailStart = max(0, (latest.hr.size * 3) / 4)
    val lateMean = heartMean(latest.hr.subList(tailStart, latest.hr.size)) ?: latest.nadirBpm
    val lateRise = lateMean - latest.nadirBpm

    val shape = when {
        spanBpm < 4.0 -> "flat"
        latest.nadirPct > 65.0 -> "downward slope"
        latest.nadirPct < 20.0 -> "early drop"
        lateRise >= 2.0 -> "hammock"
        else -> "downward slope"
    }

    val nadirClock = estimateNadirClockLabel(latest.night, latest.nadirPct / 100.0)
    val recentTraces = validNights.takeLast(14)
    val multiNight = recentTraces.size >= 3

    val curvePoints = (0 until NOCTURNAL_CURVE_BINS).map { idx ->
        val progress = 100.0 * idx.toDouble() / (NOCTURNAL_CURVE_BINS - 1).toDouble()
        val col = recentTraces.map { it.resampled[idx] }.sorted()
        NocturnalCurvePoint(
            progressPct = progress,
            latestBpm = latest.resampled[idx],
            medianBpm = if (multiNight) heartQuantile(col, 0.50) else null,
            p25Bpm = if (multiNight) heartQuantile(col, 0.25) else null,
            p75Bpm = if (multiNight) heartQuantile(col, 0.75) else null,
        )
    }

    val medianNadirPct = heartQuantile(recentTraces.map { it.nadirPct }.sorted(), 0.50)

    return NocturnalHrCurveSummary(
        state = state,
        nightCount = n,
        latestDate = latest.date.toString(),
        nadirProgressPct = latest.nadirPct,
        nadirClockLabel = nadirClock,
        nadirBpm = latest.nadirBpm,
        firstHalfMeanBpm = firstHalfMean,
        secondHalfMeanBpm = secondHalfMean,
        shape = shape,
        medianNadirProgressPct = medianNadirPct,
        curvePoints = curvePoints,
        allNadirPoints = validNights.map { it.date.toString() to it.nadirPct },
    )
}

private fun resampleLinear(values: List<Double>, outSize: Int): DoubleArray {
    if (values.size == 1 || outSize <= 1) return DoubleArray(max(outSize, 1)) { values.first() }
    val out = DoubleArray(outSize)
    val lastIn = values.lastIndex
    for (i in 0 until outSize) {
        val pos = i.toDouble() * lastIn.toDouble() / (outSize - 1).toDouble()
        val lo = floor(pos).toInt().coerceIn(0, lastIn)
        val hi = min(lastIn, lo + 1)
        val frac = pos - lo
        out[i] = values[lo] * (1.0 - frac) + values[hi] * frac
    }
    return out
}

private fun estimateNadirClockLabel(night: NightRow, fraction: Double): String? {
    val startH = parseClockHour(night.start) ?: return null
    val endH = parseClockHour(night.end)
    val bedShifted = shiftBedtimeHour(startH)
    val durationH = if (endH != null) {
        var wakeShifted = wrapClockHour(endH)
        while (wakeShifted <= bedShifted) wakeShifted += 24.0
        wakeShifted - bedShifted
    } else {
        night.inBedH?.takeIf { it.isFinite() && it > 0.0 } ?: return null
    }
    if (durationH <= 0.0 || durationH > 20.0) return null
    val nadirHour = wrapClockHour(bedShifted + durationH * fraction.coerceIn(0.0, 1.0))
    return formatClockHour(nadirHour)
}

// ── 13. VO2max Cardiovascular Fitness vs FRIEND Registry (Kaminsky et al. 2015) ──────────────

data class FriendVo2Bracket(
    val decadeLabel: String,
    val sexLabel: String,
    val p5: Double,
    val p10: Double,
    val p25: Double,
    val p50: Double,
    val p75: Double,
    val p90: Double,
    val p95: Double,
) {
    val knots: DoubleArray get() = doubleArrayOf(p5, p10, p25, p50, p75, p90, p95)
}

data class Vo2MaxFitnessSummary(
    val state: CardState,
    val vo2Max: Double?,
    val maxMets: Double?,
    val ageYears: Double,
    val usedDefaultAge: Boolean,
    val bracket: FriendVo2Bracket,
    val percentile: Double?, // 1..99 relative to FRIEND registry treadmill norms
    val tier: String?,       // "superior" | "excellent" | "good" | "fair" | "below average" | null
)

/**
 * FRIEND Registry treadmill VO2max reference percentiles (mL/kg/min) by age decade and sex
 * from Kaminsky, Arena & Myers (2015), *Mayo Clinic Proceedings*.
 */
fun friendVo2Norms(ageYears: Double?, sex: String?): FriendVo2Bracket {
    val age = ageYears?.takeIf { it.isFinite() && it > 0.0 } ?: HEART_DEFAULT_AGE_YEARS
    val sexCode = normalizeSexCode(sex)

    val (decade, male, female) = when {
        age < 30.0 -> Triple(
            "20-29",
            doubleArrayOf(29.0, 32.1, 40.1, 48.0, 55.2, 61.8, 66.3),
            doubleArrayOf(21.7, 23.9, 30.5, 37.6, 44.7, 51.3, 56.0),
        )
        age < 40.0 -> Triple(
            "30-39",
            doubleArrayOf(27.2, 30.2, 35.9, 42.4, 49.2, 56.5, 59.8),
            doubleArrayOf(19.0, 20.9, 25.3, 30.2, 36.1, 41.4, 45.4),
        )
        age < 50.0 -> Triple(
            "40-49",
            doubleArrayOf(24.2, 26.8, 31.9, 37.8, 45.0, 52.1, 55.6),
            doubleArrayOf(16.5, 18.8, 22.1, 26.7, 32.4, 38.4, 41.9),
        )
        age < 60.0 -> Triple(
            "50-59",
            doubleArrayOf(20.9, 22.8, 27.1, 32.6, 39.7, 45.6, 50.7),
            doubleArrayOf(14.8, 17.3, 19.9, 23.4, 27.6, 32.0, 35.5),
        )
        age < 70.0 -> Triple(
            "60-69",
            doubleArrayOf(17.4, 19.8, 23.7, 28.2, 34.5, 40.3, 43.0),
            doubleArrayOf(12.5, 14.6, 17.2, 20.0, 23.8, 27.0, 30.4),
        )
        else -> Triple(
            "70-79",
            doubleArrayOf(16.3, 17.1, 20.4, 24.4, 30.4, 36.6, 39.7),
            doubleArrayOf(11.2, 13.6, 15.6, 18.3, 20.8, 23.1, 25.4),
        )
    }

    val (sexLabel, knots) = when (sexCode) {
        'M' -> "Men" to male
        'F' -> "Women" to female
        else -> "Adults" to averageArrays(male, female)
    }

    return FriendVo2Bracket(
        decadeLabel = decade,
        sexLabel = sexLabel,
        p5 = knots[0],
        p10 = knots[1],
        p25 = knots[2],
        p50 = knots[3],
        p75 = knots[4],
        p90 = knots[5],
        p95 = knots[6],
    )
}

/**
 * Evaluates `summary.fitness.vo2max` against age- and sex-specific FRIEND registry norms
 * (Kaminsky et al. 2015) and calculates peak aerobic MET capacity (`VO2max / 3.5`).
 */
fun computeVo2MaxFitness(summary: Summary): Vo2MaxFitnessSummary {
    val rawAge = summary.profile?.age?.takeIf { it.isFinite() && it in 13.0..110.0 }
    val age = rawAge ?: HEART_DEFAULT_AGE_YEARS
    val bracket = friendVo2Norms(age, summary.profile?.sex)

    val vo2 = summary.fitness?.vo2max?.takeIf { it.isFinite() && it in 10.0..95.0 }
    val state = CardState.gate("VO2max estimate", have = if (vo2 != null) 1 else 0, need = 1)
    if (vo2 == null) {
        return Vo2MaxFitnessSummary(
            state = state,
            vo2Max = null,
            maxMets = null,
            ageYears = age,
            usedDefaultAge = rawAge == null,
            bracket = bracket,
            percentile = null,
            tier = null,
        )
    }

    val pct = interpolatePercentile(vo2, bracket.knots)
    val tier = when {
        pct >= 90.0 -> "superior"
        pct >= 75.0 -> "excellent"
        pct >= 50.0 -> "good"
        pct >= 25.0 -> "fair"
        else -> "below average"
    }

    return Vo2MaxFitnessSummary(
        state = state,
        vo2Max = vo2,
        maxMets = vo2 / 3.5,
        ageYears = age,
        usedDefaultAge = rawAge == null,
        bracket = bracket,
        percentile = pct,
        tier = tier,
    )
}

// ── 14. Vascular Age & PWV Arterial Stiffness (Arterial Stiffness Collaboration 2010) ────────

data class PwvDecadeNorm(
    val ageLabel: String,
    val midpointAge: Double,
    val p10Ms: Double,
    val medianMs: Double,
    val p90Ms: Double,
)

/**
 * Table 4 normal-population carotid-femoral PWV reference values (m/s) from
 * Reference Values for Arterial Stiffness' Collaboration (2010), *European Heart Journal*.
 */
val ARTERIAL_STIFFNESS_PWV_NORMS: List<PwvDecadeNorm> = listOf(
    PwvDecadeNorm("<30", 25.0, p10Ms = 5.3, medianMs = 6.1, p90Ms = 7.1),
    PwvDecadeNorm("30-39", 35.0, p10Ms = 5.2, medianMs = 6.4, p90Ms = 8.0),
    PwvDecadeNorm("40-49", 45.0, p10Ms = 5.9, medianMs = 6.9, p90Ms = 8.6),
    PwvDecadeNorm("50-59", 55.0, p10Ms = 6.3, medianMs = 8.1, p90Ms = 10.0),
    PwvDecadeNorm("60-69", 65.0, p10Ms = 7.9, medianMs = 9.7, p90Ms = 13.1),
    PwvDecadeNorm("70+", 75.0, p10Ms = 8.0, medianMs = 10.6, p90Ms = 14.6),
)

fun pwvNormForAge(ageYears: Double): PwvDecadeNorm = when {
    ageYears < 30.0 -> ARTERIAL_STIFFNESS_PWV_NORMS[0]
    ageYears < 40.0 -> ARTERIAL_STIFFNESS_PWV_NORMS[1]
    ageYears < 50.0 -> ARTERIAL_STIFFNESS_PWV_NORMS[2]
    ageYears < 60.0 -> ARTERIAL_STIFFNESS_PWV_NORMS[3]
    ageYears < 70.0 -> ARTERIAL_STIFFNESS_PWV_NORMS[4]
    else -> ARTERIAL_STIFFNESS_PWV_NORMS[5]
}

data class VascularAgeSummary(
    val state: CardState,
    val vascularAgeYears: Double?,
    val chronologicalAgeYears: Double?,
    val ageGapYears: Double?, // vascular - chronological (negative = younger)
    val pwvMs: Double?,
    val segments: Int?,
    val ageNorm: PwvDecadeNorm?,
    val pwvStanding: String?, // "below age median" | "within 10th-90th norm" | "above 90th norm" | null
)

/**
 * Evaluates `summary.cardio` vascular age and pulse wave velocity (`pwvMs`) alongside the
 * 2010 European Heart Journal normal arterial stiffness age curve.
 */
fun computeVascularAgeSummary(summary: Summary): VascularAgeSummary {
    val cardio = summary.cardio
    val vAge = cardio?.vascularAge?.takeIf { it.isFinite() && it in 10.0..120.0 }
    val pwv = cardio?.pwvMs?.takeIf { it.isFinite() && it in 2.0..25.0 }
    val cAge = cardio?.chronologicalAge?.takeIf { it.isFinite() && it in 13.0..110.0 }
        ?: summary.profile?.age?.takeIf { it.isFinite() && it in 13.0..110.0 }
    val segments = cardio?.segments?.takeIf { it >= 0 }

    val available = vAge != null || pwv != null
    val state = CardState.gate("cardiovascular age analysis", have = if (available) 1 else 0, need = 1)
    if (!available) {
        return VascularAgeSummary(
            state = state,
            vascularAgeYears = null,
            chronologicalAgeYears = cAge,
            ageGapYears = null,
            pwvMs = null,
            segments = segments,
            ageNorm = cAge?.let(::pwvNormForAge),
            pwvStanding = null,
        )
    }

    val ageGap = if (vAge != null && cAge != null) vAge - cAge else null
    val norm = cAge?.let(::pwvNormForAge)
    val standing = if (pwv != null && norm != null) {
        when {
            pwv <= norm.medianMs -> "below age median"
            pwv <= norm.p90Ms -> "within 10th-90th norm"
            else -> "above 90th norm"
        }
    } else {
        null
    }

    return VascularAgeSummary(
        state = state,
        vascularAgeYears = vAge,
        chronologicalAgeYears = cAge,
        ageGapYears = ageGap,
        pwvMs = pwv,
        segments = segments,
        ageNorm = norm,
        pwvStanding = standing,
    )
}
