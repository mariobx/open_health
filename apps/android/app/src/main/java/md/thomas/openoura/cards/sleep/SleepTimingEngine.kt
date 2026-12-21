package md.thomas.openoura.cards.sleep

import md.thomas.openoura.aggregations.SleepTimingShowcase
import md.thomas.openoura.aggregations.buildSleepTimingShowcase
import md.thomas.openoura.aggregations.computeSleepChronobiology
import md.thomas.openoura.aggregations.formatClockHour
import md.thomas.openoura.aggregations.parseClockHour
import md.thomas.openoura.aggregations.wrapClockHour
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

// ── Section 2 (Timing) pure-JVM engines ─────────────────────────────────────────────────────
// Strict Sleep charter: bed/wake timing windows, circular schedule consistency, and Phillips
// 2017 Sleep Regularity Index (SRI ONLY; chronotype & social jetlag belong to Rhythm).

private const val TWO_PI = 2.0 * PI
private const val MINUTES_PER_DAY = 1440.0
private const val SRI_EPOCH_MIN = 30
private const val SRI_SLOTS_PER_DAY = 48
private const val MIN_SRI_EPISODE_MIN = 30L

// ── Card 5: Bed & Wake Window (Inherited cross-midnight bars) ───────────────────────────────

data class BedWakeWindowResult(
    val state: CardState,
    val showcase: SleepTimingShowcase,
    val medianBedLabel: String,
    val medianWakeLabel: String,
    val avgInBedHours: Double?,
)

fun computeBedWakeWindow(summary: Summary): BedWakeWindowResult {
    val showcase = buildSleepTimingShowcase(summary)
    return BedWakeWindowResult(
        state = CardState.gate("nights with bed and wake times", have = showcase.windows.size, need = 2),
        showcase = showcase,
        medianBedLabel = formatClockHour(showcase.medianBedHour),
        medianWakeLabel = formatClockHour(showcase.medianWakeHour),
        avgInBedHours = showcase.avgInBedH,
    )
}

// ── Card 6: Schedule Consistency (Circular Mean & Circular SD, Mardia 2000 / Fischer 2021) ──

data class CircularClockStats(
    val meanHour: Double?,      // normalized wall clock in [0, 24)
    val circularSdMin: Double?, // minutes: sqrt(-2 ln R) * (1440 / 2pi)
    val resultantR: Double,     // 0..1 (1 = identical time every night)
    val sampleCount: Int,
)

/**
 * Computes circular mean clock hour and circular standard deviation (minutes) on a 24-hour dial
 * (Mardia & Jupp 2000; Fischer et al. 2021). Handles cross-midnight bedtimes cleanly with zero
 * wrap discontinuity.
 */
fun computeCircularClockStats(hours: List<Double>): CircularClockStats? {
    val clean = hours.filter { it.isFinite() }.map(::wrapClockHour)
    val n = clean.size
    if (n == 0) return null

    var sumCos = 0.0
    var sumSin = 0.0
    for (h in clean) {
        val theta = TWO_PI * (h / 24.0)
        sumCos += cos(theta)
        sumSin += sin(theta)
    }
    val c = sumCos / n.toDouble()
    val s = sumSin / n.toDouble()
    val r = sqrt(c * c + s * s).coerceIn(0.0, 1.0)

    if (r < 1e-9) {
        return CircularClockStats(
            meanHour = null,
            circularSdMin = null,
            resultantR = 0.0,
            sampleCount = n,
        )
    }

    var meanRad = atan2(s, c)
    if (meanRad < 0.0) meanRad += TWO_PI
    val meanHour = wrapClockHour((meanRad / TWO_PI) * 24.0)

    val sdMin = if (r >= 1.0 - 1e-12) {
        0.0
    } else {
        sqrt(-2.0 * ln(r)) * (MINUTES_PER_DAY / TWO_PI)
    }

    return CircularClockStats(
        meanHour = meanHour,
        circularSdMin = sdMin.takeIf { it.isFinite() },
        resultantR = r,
        sampleCount = n,
    )
}

/** Shortest circular clock difference in minutes between two wrapped hours (0..720 min). */
internal fun circularHourDiffMin(h1: Double, h2: Double): Double {
    val diff = abs(wrapClockHour(h1) - wrapClockHour(h2))
    return min(diff, 24.0 - diff) * 60.0
}

data class ScheduleConsistencyResult(
    val state: CardState,
    val nightCount: Int,
    val bedtime: CircularClockStats?,
    val wakeTime: CircularClockStats?,
    val combinedSdMin: Double?,
    val rating: String?, // "tight" | "moderate" | "variable" | null
    val bedDayToDayShiftMin: Double?,
    val wakeDayToDayShiftMin: Double?,
    val consecutivePairs: Int,
    val recentBedHours: List<Double>,
    val recentWakeHours: List<Double>,
    val allShiftPoints: List<Pair<String, Double>> = emptyList(),
)

fun computeScheduleConsistency(summary: Summary): ScheduleConsistencyResult {
    val primaries = primaryNightsChronological(summary)
    val timedNights = ArrayList<Triple<LocalDate, Double, Double>>() // (wakeDate, bedH, wakeH)

    for ((wakeDate, night) in primaries) {
        val bed = parseClockHour(night.start) ?: continue
        val wake = parseClockHour(night.end) ?: continue
        timedNights.add(Triple(wakeDate, bed, wake))
    }

    val n = timedNights.size
    if (n == 0) {
        return ScheduleConsistencyResult(
            state = CardState.gate("nights with bed and wake times", have = 0, need = 5),
            nightCount = 0,
            bedtime = null,
            wakeTime = null,
            combinedSdMin = null,
            rating = null,
            bedDayToDayShiftMin = null,
            wakeDayToDayShiftMin = null,
            consecutivePairs = 0,
            recentBedHours = emptyList(),
            recentWakeHours = emptyList(),
        )
    }

    val allBeds = timedNights.map { it.second }
    val allWakes = timedNights.map { it.third }
    val bedStats = computeCircularClockStats(allBeds)
    val wakeStats = computeCircularClockStats(allWakes)

    val combinedSd = when {
        bedStats?.circularSdMin != null && wakeStats?.circularSdMin != null ->
            (bedStats.circularSdMin + wakeStats.circularSdMin) / 2.0
        bedStats?.circularSdMin != null -> bedStats.circularSdMin
        wakeStats?.circularSdMin != null -> wakeStats.circularSdMin
        else -> null
    }

    val rating = combinedSd?.let {
        when {
            it <= 30.0 -> "tight"
            it <= 60.0 -> "moderate"
            else -> "variable"
        }
    }

    // Sequential night-to-night absolute shift across consecutive wake dates (Fischer 2021).
    val bedShifts = ArrayList<Double>()
    val wakeShifts = ArrayList<Double>()
    val shiftPoints = ArrayList<Pair<String, Double>>()
    for (i in 1 until timedNights.size) {
        val prev = timedNights[i - 1]
        val cur = timedNights[i]
        val bDiff = circularHourDiffMin(prev.second, cur.second)
        val wDiff = circularHourDiffMin(prev.third, cur.third)
        shiftPoints.add(cur.first.toString() to (bDiff + wDiff) / 2.0)
        if (cur.first == prev.first.plusDays(1)) {
            bedShifts.add(bDiff)
            wakeShifts.add(wDiff)
        }
    }

    return ScheduleConsistencyResult(
        state = CardState.gate("nights with bed and wake times", have = n, need = 5),
        nightCount = n,
        bedtime = bedStats,
        wakeTime = wakeStats,
        combinedSdMin = combinedSd,
        rating = rating,
        bedDayToDayShiftMin = sleepMean(bedShifts),
        wakeDayToDayShiftMin = sleepMean(wakeShifts),
        consecutivePairs = bedShifts.size,
        recentBedHours = allBeds.takeLast(30),
        recentWakeHours = allWakes.takeLast(30),
        allShiftPoints = shiftPoints,
    )
}

// ── Card 7: Sleep Regularity Index (Inherited Phillips 2017 — SRI ONLY, no social jetlag) ───

data class DailySriPairPoint(
    val date: String,    // second day of the consecutive pair (wake morning date)
    val sriScore: Double, // -100..100 for that 24h lag pair
)

data class SleepRegularityCardResult(
    val state: CardState,
    val sriScore: Double?,
    val sriState: String?, // "highly regular" | "regular" | "moderate" | "irregular" | null
    val consecutivePairs: Int,
    val nightsCount: Int,
    val dailyPairs: List<DailySriPairPoint>,
    val allDailyPairs: List<DailySriPairPoint> = dailyPairs,
)

private fun parseSriEpisode(night: NightRow): Pair<Long, Long>? {
    val onsetDate = parseIsoDay(night.ymd) ?: return null
    val startMin = parseClockMinutesStrict(night.start) ?: return null
    val endMin = parseClockMinutesStrict(night.end) ?: return null

    val onsetDayEpoch = onsetDate.toEpochDay()
    val startEpochMin = onsetDayEpoch * 1440L + startMin
    val finiteInBedH = night.inBedH?.takeIf { it.isFinite() && it > 0.0 && it <= 24.0 }
    val endEpochMin = when {
        endMin < startMin -> (onsetDayEpoch + 1L) * 1440L + endMin
        endMin == startMin && finiteInBedH != null ->
            startEpochMin + (finiteInBedH * 60.0).roundToLong()
        else -> onsetDayEpoch * 1440L + endMin
    }
    val duration = endEpochMin - startEpochMin
    if (duration < MIN_SRI_EPISODE_MIN || duration > 1440L) return null
    return startEpochMin to endEpochMin
}

private fun parseClockMinutesStrict(raw: String?): Int? {
    if (raw.isNullOrBlank()) return null
    val parts = raw.trim().split(":")
    if (parts.size < 2) return null
    val h = parts[0].toIntOrNull() ?: return null
    val m = parts[1].toIntOrNull() ?: return null
    if (h !in 0..23 || m !in 0..59) return null
    return h * 60 + m
}

/**
 * Computes Phillips et al. (2017) Sleep Regularity Index ONLY by delegating the canonical score
 * to [computeSleepChronobiology] and omitting all social jetlag fields (which belong to Rhythm).
 * Also produces per-consecutive-day-pair SRI values on the same noon-to-noon 30-min grid.
 */
fun computeSleepRegularityCard(summary: Summary): SleepRegularityCardResult {
    val chrono = computeSleepChronobiology(summary)

    val cardState = when {
        chrono.sriScore != null -> CardState.Ready
        chrono.nightsCount < 3 -> CardState.NeedsData("nights with sleep times", have = chrono.nightsCount, need = 3)
        else -> CardState.NeedsData("consecutive sleep days", have = 0, need = 2)
    }

    // Build per-pair daily SRI series using the exact same noon-to-noon 48-slot projection.
    val gridByNoonDay = HashMap<Long, BooleanArray>()
    for (night in summary.nights) {
        val (startEpochMin, endEpochMin) = parseSriEpisode(night) ?: continue
        val firstNoonDay = Math.floorDiv(startEpochMin - 720L, 1440L)
        val lastNoonDay = Math.floorDiv(endEpochMin - 1L - 720L, 1440L)
        for (noonDay in firstNoonDay..lastNoonDay) {
            val row = gridByNoonDay.getOrPut(noonDay) { BooleanArray(SRI_SLOTS_PER_DAY) }
            val dayStartMin = noonDay * 1440L + 720L
            for (slot in 0 until SRI_SLOTS_PER_DAY) {
                val slotStart = dayStartMin + slot * SRI_EPOCH_MIN
                val slotEnd = slotStart + SRI_EPOCH_MIN
                val overlap = min(endEpochMin, slotEnd) - max(startEpochMin, slotStart)
                if (overlap >= SRI_EPOCH_MIN / 2) {
                    row[slot] = true
                }
            }
        }
    }

    val sortedNoonDays = gridByNoonDay.keys.sorted()
    val dailyPairs = ArrayList<DailySriPairPoint>()
    if (sortedNoonDays.size >= 3) {
        for (i in 0 until sortedNoonDays.size - 1) {
            val d1 = sortedNoonDays[i]
            val d2 = sortedNoonDays[i + 1]
            if (d2 != d1 + 1L) continue
            val g1 = gridByNoonDay.getValue(d1)
            val g2 = gridByNoonDay.getValue(d2)
            var same = 0
            for (slot in 0 until SRI_SLOTS_PER_DAY) {
                if (g1[slot] == g2[slot]) same++
            }
            val pairSri = (200.0 * (same.toDouble() / SRI_SLOTS_PER_DAY) - 100.0).coerceIn(-100.0, 100.0)
            // Biological noonDay d2 runs from noon on d2 to noon on d2+1 -> morning wake date is d2+1.
            val wakeDate = LocalDate.ofEpochDay(d2 + 1L).toString()
            dailyPairs.add(DailySriPairPoint(date = wakeDate, sriScore = pairSri))
        }
    }

    return SleepRegularityCardResult(
        state = cardState,
        sriScore = chrono.sriScore,
        sriState = chrono.sriState,
        consecutivePairs = chrono.sriConsecutivePairs,
        nightsCount = chrono.nightsCount,
        dailyPairs = dailyPairs.takeLast(14),
        allDailyPairs = dailyPairs,
    )
}
