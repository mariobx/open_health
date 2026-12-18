package md.thomas.openoura.cards.rhythm

import md.thomas.openoura.aggregations.CircadianBiomarkersSummary
import md.thomas.openoura.aggregations.DayOfWeekShowcase
import md.thomas.openoura.aggregations.SleepChronobiologySummary
import md.thomas.openoura.aggregations.WeekdayBucket
import md.thomas.openoura.aggregations.buildDayOfWeekRhythm
import md.thomas.openoura.aggregations.computeCircadianBiomarkers
import md.thomas.openoura.aggregations.computeSleepChronobiology
import md.thomas.openoura.aggregations.fitCosinor24h
import md.thomas.openoura.aggregations.wrapClockHour
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.Summary
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure JVM engines for the Rhythm domain's `Stability` and `Calendar` sections.
 * Zero Android or Compose imports so every calculation runs deterministically on the JVM.
 */

// ── 8. Nonparametric Circadian Rhythm Analysis: RA, M10 & L5 (Van Someren 1999 / Witting 1990) ─

const val NPCRA_MIN_DAYS = 3
private const val M10_BINS = 40 // 10 hours * 4 (15-min bins)
private const val L5_BINS = 20  // 5 hours * 4 (15-min bins)

data class NpcraAmplitudeSummary(
    val daysCount: Int,
    val meanProfile96: List<Double>, // 96 x 15-min mean MET across valid days
    val m10MeanMet: Double?,
    val m10StartBin: Int?,           // 0..95
    val m10OnsetHour: Double?,
    val m10MidpointHour: Double?,
    val l5MeanMet: Double?,
    val l5StartBin: Int?,            // 0..95
    val l5OnsetHour: Double?,
    val l5MidpointHour: Double?,
    /** Relative Amplitude `(M10 - L5) / (M10 + L5)` in `[0, 1]`. */
    val relativeAmplitude: Double?,
    val amplitudeLabel: String?, // "strong" | "moderate" | "blunted"
    val state: CardState,
)

/**
 * Resamples a day's activity MET array into 96 x 15-minute bins. Rejects days with fewer than
 * 24 bins or any completely unobserved clock hour.
 */
private fun normalizeProfileTo96(raw: List<Double>): DoubleArray? {
    if (raw.size < HOURS_PER_DAY) return null

    if (raw.size == BINS_15MIN_PER_DAY) {
        val out = DoubleArray(BINS_15MIN_PER_DAY)
        val hourValid = IntArray(HOURS_PER_DAY)
        val validFlags = BooleanArray(BINS_15MIN_PER_DAY)
        for (i in 0 until BINS_15MIN_PER_DAY) {
            val v = raw[i]
            if (v.isFinite() && v >= 0.0) {
                out[i] = v
                validFlags[i] = true
                hourValid[i / 4]++
            }
        }
        if (hourValid.any { it == 0 }) return null
        // Fill any isolated invalid 15-min slot using the same clock hour's valid mean.
        for (i in 0 until BINS_15MIN_PER_DAY) {
            if (!validFlags[i]) {
                val h = i / 4
                var s = 0.0
                var c = 0
                for (sub in 0 until 4) {
                    val idx = h * 4 + sub
                    if (validFlags[idx]) {
                        s += out[idx]
                        c++
                    }
                }
                out[i] = if (c > 0) s / c else return null
            }
        }
        return out
    }

    // General size >= 24 (e.g. 24 hourly or 48 half-hourly or >96 finer bins).
    val hourSums = DoubleArray(HOURS_PER_DAY)
    val hourCounts = IntArray(HOURS_PER_DAY)
    val binSums = DoubleArray(BINS_15MIN_PER_DAY)
    val binCounts = IntArray(BINS_15MIN_PER_DAY)

    for (i in raw.indices) {
        val v = raw[i]
        if (!v.isFinite() || v < 0.0) continue
        val h = ((i.toDouble() / raw.size) * HOURS_PER_DAY).toInt().coerceIn(0, HOURS_PER_DAY - 1)
        hourSums[h] += v
        hourCounts[h]++
        if (raw.size >= BINS_15MIN_PER_DAY) {
            val b = ((i.toDouble() / raw.size) * BINS_15MIN_PER_DAY).toInt().coerceIn(0, BINS_15MIN_PER_DAY - 1)
            binSums[b] += v
            binCounts[b]++
        }
    }
    if (hourCounts.any { it == 0 }) return null

    return DoubleArray(BINS_15MIN_PER_DAY) { b ->
        if (raw.size >= BINS_15MIN_PER_DAY && binCounts[b] > 0) {
            binSums[b] / binCounts[b]
        } else {
            val srcIdx = ((b * raw.size) / BINS_15MIN_PER_DAY).coerceIn(0, raw.lastIndex)
            val direct = raw[srcIdx]
            if (direct.isFinite() && direct >= 0.0) direct else hourSums[b / 4] / hourCounts[b / 4]
        }
    }
}

fun computeNpcraAmplitude(summary: Summary): NpcraAmplitudeSummary {
    val validDays = ArrayList<DoubleArray>()
    for (dayStr in summary.activityProfile.keys.sorted()) {
        val raw = summary.activityProfile[dayStr] ?: continue
        val norm = normalizeProfileTo96(raw) ?: continue
        validDays.add(norm)
    }

    val d = validDays.size
    if (d == 0) {
        return NpcraAmplitudeSummary(
            daysCount = 0,
            meanProfile96 = emptyList(),
            m10MeanMet = null,
            m10StartBin = null,
            m10OnsetHour = null,
            m10MidpointHour = null,
            l5MeanMet = null,
            l5StartBin = null,
            l5OnsetHour = null,
            l5MidpointHour = null,
            relativeAmplitude = null,
            amplitudeLabel = null,
            state = rhythmGate("full 24h activity day", "full 24h activity days", 0, NPCRA_MIN_DAYS),
        )
    }

    val mean96 = List(BINS_15MIN_PER_DAY) { b ->
        var s = 0.0
        for (arr in validDays) s += arr[b]
        s / d
    }

    // Circular prefix sums over doubled 96-bin profile so L5/M10 windows wrap cleanly across midnight.
    val prefix = DoubleArray(BINS_15MIN_PER_DAY * 2 + 1)
    for (i in 0 until BINS_15MIN_PER_DAY * 2) {
        prefix[i + 1] = prefix[i] + mean96[i % BINS_15MIN_PER_DAY]
    }

    var bestM10Start = 0
    var bestM10Mean = Double.NEGATIVE_INFINITY
    var bestL5Start = 0
    var bestL5Mean = Double.POSITIVE_INFINITY

    for (start in 0 until BINS_15MIN_PER_DAY) {
        val m10 = (prefix[start + M10_BINS] - prefix[start]) / M10_BINS
        if (m10 > bestM10Mean + 1e-12) {
            bestM10Mean = m10
            bestM10Start = start
        }
        val l5 = (prefix[start + L5_BINS] - prefix[start]) / L5_BINS
        if (l5 < bestL5Mean - 1e-12) {
            bestL5Mean = l5
            bestL5Start = start
        }
    }

    val denom = bestM10Mean + bestL5Mean
    val ra = if (denom > 1e-12) {
        ((bestM10Mean - bestL5Mean) / denom).coerceIn(0.0, 1.0)
    } else {
        null
    }

    val label = ra?.let {
        when {
            it >= 0.75 -> "strong"
            it >= 0.50 -> "moderate"
            else -> "blunted"
        }
    }

    val m10Onset = bestM10Start * 0.25
    val l5Onset = bestL5Start * 0.25

    val state = when {
        d < NPCRA_MIN_DAYS -> rhythmGate("full 24h activity day", "full 24h activity days", d, NPCRA_MIN_DAYS)
        ra == null -> CardState.NeedsData("active days with movement", d, NPCRA_MIN_DAYS)
        else -> CardState.Ready
    }

    return NpcraAmplitudeSummary(
        daysCount = d,
        meanProfile96 = mean96,
        m10MeanMet = bestM10Mean,
        m10StartBin = bestM10Start,
        m10OnsetHour = m10Onset,
        m10MidpointHour = wrapClockHour(m10Onset + 5.0),
        l5MeanMet = bestL5Mean,
        l5StartBin = bestL5Start,
        l5OnsetHour = l5Onset,
        l5MidpointHour = wrapClockHour(l5Onset + 2.5),
        relativeAmplitude = ra,
        amplitudeLabel = label,
        state = state,
    )
}

// ── 9. Interdaily Stability (IS) & Intradaily Variability (IV) (Van Someren 1999) ───────────

const val STABILITY_MIN_DAYS = 3

data class DayBlockFragmentation(
    val label: String, // "Night" | "Morning" | "Afternoon" | "Evening"
    val rangeLabel: String,
    val meanHourlyStepMet: Double,
    val sharePct: Double,
)

data class StabilityFragmentationSummary(
    val circadian: CircadianBiomarkersSummary,
    val daysCount: Int,
    val interdailyStability: Double?,
    val intradailyVariability: Double?,
    val stabilityLabel: String?,     // "high" | "moderate" | "low"
    val fragmentationLabel: String?, // "smooth" | "moderate" | "fragmented"
    val blockTransitions: List<DayBlockFragmentation>,
    val highestSwitchBlock: String?,
    val state: CardState,
)

fun computeStabilityFragmentation(summary: Summary): StabilityFragmentationSummary {
    val circadian = computeCircadianBiomarkers(summary)
    val days = extractCompleteHourlyMetDays(summary)

    val isVal = circadian.interdailyStability
    val ivVal = circadian.intradailyVariability

    val stabilityLabel = isVal?.let {
        when {
            it >= 0.60 -> "high"
            it >= 0.45 -> "moderate"
            else -> "low"
        }
    }

    val fragLabel = ivVal?.let {
        when {
            it <= 0.70 -> "smooth"
            it <= 1.10 -> "moderate"
            else -> "fragmented"
        }
    }

    // Quantify average hour-to-hour absolute MET transitions across four 6-hour clock blocks
    // to reveal which part of the 24-hour cycle drives rhythm switching/fragmentation.
    val blockSpecs = listOf(
        Triple("Night", "00-06", 0..5),
        Triple("Morning", "06-12", 6..11),
        Triple("Afternoon", "12-18", 12..17),
        Triple("Evening", "18-24", 18..23),
    )

    val blocks = if (days.isNotEmpty()) {
        val rawMeans = blockSpecs.map { (name, range, hours) ->
            var sum = 0.0
            var count = 0
            for (row in days) {
                for (h in hours) {
                    val prevH = if (h == 0) HOURS_PER_DAY - 1 else h - 1
                    sum += abs(row.hours[h] - row.hours[prevH])
                    count++
                }
            }
            Triple(name, range, if (count > 0) sum / count else 0.0)
        }
        val total = rawMeans.sumOf { it.third }
        rawMeans.map { (name, range, meanStep) ->
            DayBlockFragmentation(
                label = name,
                rangeLabel = range,
                meanHourlyStepMet = meanStep,
                sharePct = if (total > 1e-12) (meanStep / total) * 100.0 else 25.0,
            )
        }
    } else {
        emptyList()
    }

    val peakSwitch = blocks.maxByOrNull { it.meanHourlyStepMet }?.label

    val state = when {
        circadian.daysCount < STABILITY_MIN_DAYS -> rhythmGate(
            singular = "full 24h activity day",
            plural = "full 24h activity days",
            have = circadian.daysCount,
            need = STABILITY_MIN_DAYS,
        )
        isVal == null || ivVal == null -> CardState.NeedsData(
            "varied 24h activity days",
            circadian.daysCount,
            STABILITY_MIN_DAYS,
        )
        else -> CardState.Ready
    }

    return StabilityFragmentationSummary(
        circadian = circadian,
        daysCount = circadian.daysCount,
        interdailyStability = isVal,
        intradailyVariability = ivVal,
        stabilityLabel = stabilityLabel,
        fragmentationLabel = fragLabel,
        blockTransitions = blocks,
        highestSwitchBlock = peakSwitch,
        state = state,
    )
}

// ── 10. Daily Peak Activity Timing & Phase Drift (Batschelet 1981 + Refinetti 2007) ─────────

const val PEAK_DRIFT_MIN_DAYS = 4

data class DailyPeakPoint(
    val date: String,
    val acrophaseHour: Double,
    val amplitude: Double,
    val rawPeakHour: Int,
)

data class DailyPeakDriftSummary(
    val daysCount: Int,
    val points: List<DailyPeakPoint>,
    val circularMeanHour: Double?,
    /** Batschelet resultant vector length R in `[0, 1]` (1.0 = locked to one clock hour). */
    val resultantR: Double?,
    /** Batschelet circular SD in hours. */
    val circularSdHours: Double?,
    /** Median absolute day-to-day circular peak jump in minutes. */
    val medianDailyShiftMin: Double?,
    /** Circular mean of recent window minus prior window in minutes (+ = drifting later). */
    val recentDriftMin: Double?,
    val stabilityLabel: String?, // "locked" | "steady" | "drifting"
    val state: CardState,
)

fun computeDailyPeakDrift(summary: Summary): DailyPeakDriftSummary {
    val completeDays = extractCompleteHourlyMetDays(summary)
    val points = ArrayList<DailyPeakPoint>()
    val dates = ArrayList<LocalDate?>()

    for (row in completeDays) {
        val fit = fitCosinor24h(row.hours) ?: continue
        if (fit.amplitude <= 1e-6) continue
        val rawPeak = row.hours.indices.maxByOrNull { row.hours[it] } ?: 0
        points.add(
            DailyPeakPoint(
                date = row.dateStr,
                acrophaseHour = fit.acrophaseHour,
                amplitude = fit.amplitude,
                rawPeakHour = rawPeak,
            )
        )
        dates.add(row.date)
    }

    val count = points.size
    if (count == 0) {
        return DailyPeakDriftSummary(
            daysCount = 0,
            points = emptyList(),
            circularMeanHour = null,
            resultantR = null,
            circularSdHours = null,
            medianDailyShiftMin = null,
            recentDriftMin = null,
            stabilityLabel = null,
            state = rhythmGate("full 24h activity day", "full 24h activity days", 0, PEAK_DRIFT_MIN_DAYS),
        )
    }

    val circ = computeCircularHourStats(points.map { it.acrophaseHour })

    val consecutiveShiftsMin = ArrayList<Double>()
    for (i in 1 until count) {
        val prevD = dates[i - 1]
        val currD = dates[i]
        val contiguous = prevD == null || currD == null || currD == prevD.plusDays(1)
        if (contiguous) {
            val diffH = abs(signedCircularDiffHours(points[i - 1].acrophaseHour, points[i].acrophaseHour))
            consecutiveShiftsMin.add(diffH * 60.0)
        }
    }
    // Fall back to adjacent recorded days when no calendar-consecutive pair exists.
    if (consecutiveShiftsMin.isEmpty() && count >= 2) {
        for (i in 1 until count) {
            val diffH = abs(signedCircularDiffHours(points[i - 1].acrophaseHour, points[i].acrophaseHour))
            consecutiveShiftsMin.add(diffH * 60.0)
        }
    }
    val medShiftMin = medianFinite(consecutiveShiftsMin)

    val recentDriftMin = if (count >= 7) {
        val recentLen = if (count >= 14) 7 else 3
        val recentMean = computeCircularHourStats(points.takeLast(recentLen).map { it.acrophaseHour }).meanHour
        val priorMean = computeCircularHourStats(points.dropLast(recentLen).map { it.acrophaseHour }).meanHour
        if (recentMean != null && priorMean != null) {
            signedCircularDiffHours(priorMean, recentMean) * 60.0
        } else {
            null
        }
    } else {
        null
    }

    val label = circ.circularSdHours?.let { sdH ->
        when {
            sdH <= 1.0 -> "locked"
            sdH <= 2.0 -> "steady"
            else -> "drifting"
        }
    }

    val state = when {
        count < PEAK_DRIFT_MIN_DAYS -> rhythmGate(
            singular = "full 24h activity day",
            plural = "full 24h activity days",
            have = count,
            need = PEAK_DRIFT_MIN_DAYS,
        )
        circ.meanHour == null -> CardState.NeedsData("consistent activity days", count, PEAK_DRIFT_MIN_DAYS)
        else -> CardState.Ready
    }

    return DailyPeakDriftSummary(
        daysCount = count,
        points = points,
        circularMeanHour = circ.meanHour,
        resultantR = circ.resultantLengthR,
        circularSdHours = circ.circularSdHours,
        medianDailyShiftMin = medShiftMin,
        recentDriftMin = recentDriftMin,
        stabilityLabel = label,
        state = state,
    )
}

// ── 11. Chronotype Estimate (MSFsc, Roenneberg 2004 / 2012 MCTQ Wearable Adaptation) ────────

const val CHRONOTYPE_MIN_WEEKDAY_NIGHTS = 3
const val CHRONOTYPE_MIN_WEEKEND_NIGHTS = 2

enum class ChronotypeCategory(val label: String) {
    EARLY("Early"),
    MODERATELY_EARLY("Moderately early"),
    INTERMEDIATE("Intermediate"),
    MODERATELY_LATE("Moderately late"),
    LATE("Late"),
}

data class ChronotypeMctqSummary(
    val weekdayCount: Int,
    val weekendCount: Int,
    val weekdayDurationH: Double?,
    val weekendDurationH: Double?,
    val weeklyWeightedDurationH: Double?,
    val mswHour: Double?,
    val msfRawHour: Double?,
    val msfscHour: Double?,
    /** Noon-shifted `MSFsc` (`12.0 = 00:00`, `16.0 = 04:00`) for wrap-free ordering. */
    val msfscNoonShifted: Double?,
    val msfRawNoonShifted: Double?,
    val debtCorrectionMin: Double?,
    val category: ChronotypeCategory?,
    val naturalSleepStartHour: Double?,
    val naturalSleepEndHour: Double?,
    val state: CardState,
)

/**
 * Classifies noon-shifted `MSFsc` (`12.0 = 00:00`, `15.0 = 03:00`, `16.0 = 04:00`, `17.0 = 05:00`,
 * `18.0 = 06:00`) using standard Roenneberg MCTQ cutpoints so pre-midnight midpoints classify as Early.
 */
fun classifyChronotypeNoonShifted(msfscNoonShifted: Double): ChronotypeCategory = when {
    msfscNoonShifted < 15.0 -> ChronotypeCategory.EARLY
    msfscNoonShifted < 16.0 -> ChronotypeCategory.MODERATELY_EARLY
    msfscNoonShifted < 17.0 -> ChronotypeCategory.INTERMEDIATE
    msfscNoonShifted < 18.0 -> ChronotypeCategory.MODERATELY_LATE
    else -> ChronotypeCategory.LATE
}

fun computeChronotypeMctq(summary: Summary): ChronotypeMctqSummary {
    val episodes = extractPrimarySleepEpisodes(summary)
    val weekdayEps = episodes.filter {
        it.wakeDate.dayOfWeek != DayOfWeek.SATURDAY && it.wakeDate.dayOfWeek != DayOfWeek.SUNDAY
    }
    val weekendEps = episodes.filter {
        it.wakeDate.dayOfWeek == DayOfWeek.SATURDAY || it.wakeDate.dayOfWeek == DayOfWeek.SUNDAY
    }

    val sdW = medianFinite(weekdayEps.map { it.durationHours })
    val sdF = medianFinite(weekendEps.map { it.durationHours })
    val mswNoon = medianFinite(weekdayEps.map { it.midpointNoonShifted })
    val msfNoon = medianFinite(weekendEps.map { it.midpointNoonShifted })

    val sdWeek = if (sdW != null && sdF != null) (5.0 * sdW + 2.0 * sdF) / 7.0 else null

    val correctionH: Double?
    val msfscNoon: Double?
    if (msfNoon != null && sdW != null && sdF != null && sdWeek != null) {
        if (sdF > sdW) {
            val corr = (sdF - sdWeek) / 2.0
            correctionH = corr
            msfscNoon = msfNoon - corr
        } else {
            correctionH = 0.0
            msfscNoon = msfNoon
        }
    } else {
        correctionH = null
        msfscNoon = null
    }

    val msfscClock = msfscNoon?.let(::fromNoonShiftedHour)
    val category = msfscNoon?.let(::classifyChronotypeNoonShifted)
    val natStart = if (msfscNoon != null && sdWeek != null) fromNoonShiftedHour(msfscNoon - sdWeek / 2.0) else null
    val natEnd = if (msfscNoon != null && sdWeek != null) fromNoonShiftedHour(msfscNoon + sdWeek / 2.0) else null

    val state = when {
        weekdayEps.size < CHRONOTYPE_MIN_WEEKDAY_NIGHTS -> rhythmGate(
            singular = "weekday night",
            plural = "weekday nights",
            have = weekdayEps.size,
            need = CHRONOTYPE_MIN_WEEKDAY_NIGHTS,
        )
        weekendEps.size < CHRONOTYPE_MIN_WEEKEND_NIGHTS -> rhythmGate(
            singular = "weekend night",
            plural = "weekend nights",
            have = weekendEps.size,
            need = CHRONOTYPE_MIN_WEEKEND_NIGHTS,
        )
        msfscClock == null -> CardState.NeedsData("weekend nights", weekendEps.size, CHRONOTYPE_MIN_WEEKEND_NIGHTS)
        else -> CardState.Ready
    }

    return ChronotypeMctqSummary(
        weekdayCount = weekdayEps.size,
        weekendCount = weekendEps.size,
        weekdayDurationH = sdW,
        weekendDurationH = sdF,
        weeklyWeightedDurationH = sdWeek,
        mswHour = mswNoon?.let(::fromNoonShiftedHour),
        msfRawHour = msfNoon?.let(::fromNoonShiftedHour),
        msfscHour = msfscClock,
        msfscNoonShifted = msfscNoon,
        msfRawNoonShifted = msfNoon,
        debtCorrectionMin = correctionH?.times(60.0),
        category = category,
        naturalSleepStartHour = natStart,
        naturalSleepEndHour = natEnd,
        state = state,
    )
}

// ── 12. Social Jetlag (Inherited computeSleepChronobiology jetlag ONLY + Jankowski SJLsc) ───

const val SJL_MIN_WEEKDAYS = 2
const val SJL_MIN_WEEKENDS = 1

data class SocialJetlagSummary(
    val weekdayCount: Int,
    val weekendCount: Int,
    val weekdayMidpointHour: Double?,
    val weekendMidpointHour: Double?,
    /** Absolute Wittmann (2006) social jetlag `|MSF - MSW|` in minutes (from [computeSleepChronobiology]). */
    val socialJetlagMin: Double?,
    /** Signed circular weekend shift `MSF - MSW` in minutes (+ = later on weekends). */
    val signedShiftMin: Double?,
    /** Jankowski (2017) sleep-corrected social jetlag `SJLsc` in minutes. */
    val sleepCorrectedJetlagMin: Double?,
    val severityLabel: String?, // "aligned" | "moderate shift" | "large shift"
    val state: CardState,
)

fun computeSocialJetlagSummary(summary: Summary): SocialJetlagSummary {
    // Inherit ONLY social jetlag fields from computeSleepChronobiology (SRI belongs to Sleep!).
    val chrono: SleepChronobiologySummary = computeSleepChronobiology(summary)
    val wkMid = chrono.weekdayMidpointHour
    val weMid = chrono.weekendMidpointHour
    val sjlMin = chrono.socialJetlagMin

    val signedShiftMin = if (wkMid != null && weMid != null && sjlMin != null) {
        signedCircularDiffHours(wkMid, weMid) * 60.0
    } else {
        null
    }

    // Compute Jankowski (2017) sleep-corrected social jetlag SJLsc:
    // if SDf > SDw -> |SOf - SOw|; if SDf < SDw -> |SEf - SEw|; else |MSF - MSW|.
    val episodes = extractPrimarySleepEpisodes(summary)
    val wkEps = episodes.filter {
        it.wakeDate.dayOfWeek != DayOfWeek.SATURDAY && it.wakeDate.dayOfWeek != DayOfWeek.SUNDAY
    }
    val weEps = episodes.filter {
        it.wakeDate.dayOfWeek == DayOfWeek.SATURDAY || it.wakeDate.dayOfWeek == DayOfWeek.SUNDAY
    }

    val sjlScMin = if (wkEps.size >= SJL_MIN_WEEKDAYS && weEps.size >= SJL_MIN_WEEKENDS) {
        val sdW = medianFinite(wkEps.map { it.durationHours })
        val sdF = medianFinite(weEps.map { it.durationHours })
        val soW = medianFinite(wkEps.map { it.onsetNoonShifted })
        val soF = medianFinite(weEps.map { it.onsetNoonShifted })
        val seW = medianFinite(wkEps.map { it.offsetNoonShifted })
        val seF = medianFinite(weEps.map { it.offsetNoonShifted })
        if (sdW != null && sdF != null && soW != null && soF != null && seW != null && seF != null) {
            val rawHours = when {
                sdF > sdW + 1e-6 -> abs(soF - soW)
                sdF < sdW - 1e-6 -> abs(seF - seW)
                else -> (sjlMin ?: 0.0) / 60.0
            }
            min(rawHours, 24.0 - rawHours) * 60.0
        } else {
            null
        }
    } else {
        null
    }

    val severity = sjlMin?.let {
        when {
            it < 60.0 -> "aligned"
            it < 120.0 -> "moderate shift"
            else -> "large shift"
        }
    }

    val state = when {
        chrono.weekdayCount < SJL_MIN_WEEKDAYS -> rhythmGate(
            singular = "weekday night",
            plural = "weekday nights",
            have = chrono.weekdayCount,
            need = SJL_MIN_WEEKDAYS,
        )
        chrono.weekendCount < SJL_MIN_WEEKENDS -> rhythmGate(
            singular = "weekend night",
            plural = "weekend nights",
            have = chrono.weekendCount,
            need = SJL_MIN_WEEKENDS,
        )
        sjlMin == null -> CardState.NeedsData("weekend nights", chrono.weekendCount, SJL_MIN_WEEKENDS)
        else -> CardState.Ready
    }

    return SocialJetlagSummary(
        weekdayCount = chrono.weekdayCount,
        weekendCount = chrono.weekendCount,
        weekdayMidpointHour = wkMid,
        weekendMidpointHour = weMid,
        socialJetlagMin = sjlMin,
        signedShiftMin = signedShiftMin,
        sleepCorrectedJetlagMin = sjlScMin,
        severityLabel = severity,
        state = state,
    )
}

// ── 13. Monday-to-Sunday Weekly Rhythm (Inherited buildDayOfWeekRhythm + DayOfWeekBarsChart) ─

const val WEEKLY_RHYTHM_MIN_DAYS_OF_WEEK = 4

enum class WeeklyMetricKind(
    val label: String,
    val unit: String,
    val decimals: Int,
) {
    STEPS("Steps", "steps", 0),
    MILES("Miles", "mi", 1),
    SLEEP("Sleep", "h", 1),
    HRV("HRV", "ms", 0);

    fun valueOf(bucket: WeekdayBucket): Double? = when (this) {
        STEPS -> bucket.avgSteps
        MILES -> bucket.avgDistanceMi
        SLEEP -> bucket.avgInBedH
        HRV -> bucket.avgHrvMs
    }

    fun countOf(bucket: WeekdayBucket): Int = when (this) {
        STEPS -> bucket.stepsCount
        MILES -> bucket.distanceCount
        SLEEP -> bucket.inBedCount
        HRV -> bucket.hrvCount
    }
}

data class WeeklyRhythmSummary(
    val showcase: DayOfWeekShowcase,
    val populatedDaysByMetric: Map<WeeklyMetricKind, Int>,
    val maxPopulatedDaysOfWeek: Int,
    val defaultMetric: WeeklyMetricKind,
    val state: CardState,
)

fun computeWeeklyRhythmSummary(summary: Summary): WeeklyRhythmSummary {
    val showcase = buildDayOfWeekRhythm(summary)
    val counts = WeeklyMetricKind.entries.associateWith { kind ->
        showcase.buckets.count { bucket ->
            kind.valueOf(bucket)?.let { it.isFinite() && it >= 0.0 } == true && kind.countOf(bucket) > 0
        }
    }
    val maxDays = counts.values.maxOrNull() ?: 0
    val defaultMetric = WeeklyMetricKind.entries.firstOrNull { (counts[it] ?: 0) >= WEEKLY_RHYTHM_MIN_DAYS_OF_WEEK }
        ?: WeeklyMetricKind.entries.maxByOrNull { counts[it] ?: 0 }
        ?: WeeklyMetricKind.STEPS

    return WeeklyRhythmSummary(
        showcase = showcase,
        populatedDaysByMetric = counts,
        maxPopulatedDaysOfWeek = maxDays,
        defaultMetric = defaultMetric,
        state = rhythmGate(
            singular = "day of the week with data",
            plural = "days of the week with data",
            have = maxDays,
            need = WEEKLY_RHYTHM_MIN_DAYS_OF_WEEK,
        ),
    )
}

// ── 14. Weekday vs Weekend Contrast Card (Mon-Fri vs Sat-Sun across 4 rhythm metrics) ───────

const val CONTRAST_MIN_WEEKDAYS = 2
const val CONTRAST_MIN_WEEKENDS = 1

enum class ContrastMetricKey(val label: String) {
    SLEEP_MIDPOINT("Sleep midpoint"),
    SLEEP_DURATION("Time in bed"),
    STEPS("Daily steps"),
    HRV("Nightly HRV"),
}

data class ContrastMetricRow(
    val key: ContrastMetricKey,
    val weekdayValue: Double,
    val weekendValue: Double,
    val weekdayDisplay: String,
    val weekendDisplay: String,
    val deltaDisplay: String,
    /** Normalized signed relative change `[-1.0, +1.0]` for symmetric contrast bar rendering. */
    val normalizedDelta: Double,
    val weekdayN: Int,
    val weekendN: Int,
)

data class WeekdayWeekendContrastSummary(
    val rows: List<ContrastMetricRow>,
    val weekdayDaysCount: Int,
    val weekendDaysCount: Int,
    val state: CardState,
)

fun computeWeekdayWeekendContrast(summary: Summary): WeekdayWeekendContrastSummary {
    val dow = buildDayOfWeekRhythm(summary)
    val episodes = extractPrimarySleepEpisodes(summary)

    val wkEps = episodes.filter {
        it.wakeDate.dayOfWeek != DayOfWeek.SATURDAY && it.wakeDate.dayOfWeek != DayOfWeek.SUNDAY
    }
    val weEps = episodes.filter {
        it.wakeDate.dayOfWeek == DayOfWeek.SATURDAY || it.wakeDate.dayOfWeek == DayOfWeek.SUNDAY
    }

    val wkBuckets = dow.buckets.filter { it.dayOfWeek.value <= 5 }
    val weBuckets = dow.buckets.filter { it.dayOfWeek.value >= 6 }

    val wkStepN = wkBuckets.sumOf { it.stepsCount }
    val weStepN = weBuckets.sumOf { it.stepsCount }
    val wkSleepN = wkBuckets.sumOf { it.inBedCount }
    val weSleepN = weBuckets.sumOf { it.inBedCount }
    val wkHrvN = wkBuckets.sumOf { it.hrvCount }
    val weHrvN = weBuckets.sumOf { it.hrvCount }

    val rows = ArrayList<ContrastMetricRow>()

    // 1. Sleep midpoint (clock time)
    if (wkEps.size >= CONTRAST_MIN_WEEKDAYS && weEps.size >= CONTRAST_MIN_WEEKENDS) {
        val wkMidNoon = medianFinite(wkEps.map { it.midpointNoonShifted })
        val weMidNoon = medianFinite(weEps.map { it.midpointNoonShifted })
        if (wkMidNoon != null && weMidNoon != null) {
            val wkClock = fromNoonShiftedHour(wkMidNoon)
            val weClock = fromNoonShiftedHour(weMidNoon)
            val shiftMin = signedCircularDiffHours(wkClock, weClock) * 60.0
            rows.add(
                ContrastMetricRow(
                    key = ContrastMetricKey.SLEEP_MIDPOINT,
                    weekdayValue = wkClock,
                    weekendValue = weClock,
                    weekdayDisplay = formatClockHm(wkClock),
                    weekendDisplay = formatClockHm(weClock),
                    deltaDisplay = formatSignedMinutes(shiftMin),
                    normalizedDelta = (shiftMin / 120.0).coerceIn(-1.0, 1.0),
                    weekdayN = wkEps.size,
                    weekendN = weEps.size,
                )
            )
        }
    }

    // 2. Time in bed (hours)
    val wkSleepH = dow.weekdayAvgSleepH
    val weSleepH = dow.weekendAvgSleepH
    if (wkSleepH != null && weSleepH != null && wkSleepN >= CONTRAST_MIN_WEEKDAYS && weSleepN >= CONTRAST_MIN_WEEKENDS) {
        val diffMin = (weSleepH - wkSleepH) * 60.0
        rows.add(
            ContrastMetricRow(
                key = ContrastMetricKey.SLEEP_DURATION,
                weekdayValue = wkSleepH,
                weekendValue = weSleepH,
                weekdayDisplay = formatHoursShort(wkSleepH),
                weekendDisplay = formatHoursShort(weSleepH),
                deltaDisplay = formatSignedMinutes(diffMin),
                normalizedDelta = (diffMin / 120.0).coerceIn(-1.0, 1.0),
                weekdayN = wkSleepN,
                weekendN = weSleepN,
            )
        )
    }

    // 3. Daily steps
    val wkSteps = dow.weekdayAvgSteps
    val weSteps = dow.weekendAvgSteps
    if (wkSteps != null && weSteps != null && wkStepN >= CONTRAST_MIN_WEEKDAYS && weStepN >= CONTRAST_MIN_WEEKENDS) {
        val diff = weSteps - wkSteps
        val base = max(wkSteps, 1.0)
        val pct = (diff / base) * 100.0
        val roundedPct = pct.roundToInt()
        val deltaText = when {
            roundedPct == 0 -> "0%"
            roundedPct > 0 -> "+$roundedPct%"
            else -> "$roundedPct%"
        }
        rows.add(
            ContrastMetricRow(
                key = ContrastMetricKey.STEPS,
                weekdayValue = wkSteps,
                weekendValue = weSteps,
                weekdayDisplay = formatCompactSteps(wkSteps),
                weekendDisplay = formatCompactSteps(weSteps),
                deltaDisplay = deltaText,
                normalizedDelta = (pct / 50.0).coerceIn(-1.0, 1.0),
                weekdayN = wkStepN,
                weekendN = weStepN,
            )
        )
    }

    // 4. Nightly HRV
    val wkHrv = dow.weekdayAvgHrv
    val weHrv = dow.weekendAvgHrv
    if (wkHrv != null && weHrv != null && wkHrvN >= CONTRAST_MIN_WEEKDAYS && weHrvN >= CONTRAST_MIN_WEEKENDS) {
        val diff = weHrv - wkHrv
        val roundedDiff = diff.roundToInt()
        val deltaText = when {
            roundedDiff == 0 -> "0 ms"
            roundedDiff > 0 -> "+$roundedDiff ms"
            else -> "$roundedDiff ms"
        }
        rows.add(
            ContrastMetricRow(
                key = ContrastMetricKey.HRV,
                weekdayValue = wkHrv,
                weekendValue = weHrv,
                weekdayDisplay = "${wkHrv.roundToInt()} ms",
                weekendDisplay = "${weHrv.roundToInt()} ms",
                deltaDisplay = deltaText,
                normalizedDelta = (diff / max(wkHrv * 0.25, 10.0)).coerceIn(-1.0, 1.0),
                weekdayN = wkHrvN,
                weekendN = weHrvN,
            )
        )
    }

    // Count distinct weekday and weekend dates across activityDaily and nights for honest gating.
    val allWkDates = HashSet<LocalDate>()
    val allWeDates = HashSet<LocalDate>()
    for (raw in summary.activityDaily.keys) {
        val d = parseIsoDate(raw) ?: continue
        if (d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY) allWeDates.add(d)
        else allWkDates.add(d)
    }
    for (night in summary.nights) {
        val d = parseIsoDate(summary.wakeYmd(night) ?: night.ymd) ?: continue
        if (d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY) allWeDates.add(d)
        else allWkDates.add(d)
    }

    val state = when {
        allWkDates.size < CONTRAST_MIN_WEEKDAYS -> rhythmGate(
            singular = "weekday with data",
            plural = "weekdays with data",
            have = allWkDates.size,
            need = CONTRAST_MIN_WEEKDAYS,
        )
        allWeDates.size < CONTRAST_MIN_WEEKENDS -> rhythmGate(
            singular = "weekend day with data",
            plural = "weekend days with data",
            have = allWeDates.size,
            need = CONTRAST_MIN_WEEKENDS,
        )
        rows.isEmpty() -> CardState.NeedsData("paired weekday and weekend days", 0, 1)
        else -> CardState.Ready
    }

    return WeekdayWeekendContrastSummary(
        rows = rows,
        weekdayDaysCount = allWkDates.size,
        weekendDaysCount = allWeDates.size,
        state = state,
    )
}

private fun formatHoursShort(hours: Double): String {
    val totalMin = (hours * 60.0).roundToInt()
    val h = totalMin / 60
    val m = totalMin % 60
    return "${h}h ${"%02d".format(m)}m"
}

private fun formatCompactSteps(steps: Double): String = when {
    steps >= 1_000.0 -> "%.1fk".format(steps / 1000.0)
    else -> "${steps.roundToInt()}"
}
