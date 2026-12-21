package md.thomas.openoura.cards.recovery

import md.thomas.openoura.cards.recovery.RecoveryMath.linearSlopePerDay
import md.thomas.openoura.cards.recovery.RecoveryMath.lnHrv
import md.thomas.openoura.cards.recovery.RecoveryMath.meanOf
import md.thomas.openoura.cards.recovery.RecoveryMath.medianOf
import md.thomas.openoura.cards.recovery.RecoveryMath.primaryNightsByWakeDay
import md.thomas.openoura.cards.recovery.RecoveryMath.priorWindow
import md.thomas.openoura.cards.recovery.RecoveryMath.robustScale
import md.thomas.openoura.cards.recovery.RecoveryMath.sampleStdDev
import md.thomas.openoura.cards.recovery.RecoveryMath.validHrv
import md.thomas.openoura.cards.recovery.RecoveryMath.validRhr
import md.thomas.openoura.data.Summary
import java.time.LocalDate
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * Pure JVM engines for Recovery Training Load and Balance cards:
 * 6. Foster Training Monotony & Weekly Strain (Foster 1998)
 * 7. Banister / Coggan Fitness, Fatigue & Form PMC (Banister 1975 / Allen & Coggan 2006)
 * 8. Strain vs Recovery Balance (Bourdon 2017 / Meeusen 2013)
 * 9. Recovery Streaks & Stability Windows (Plews 2013)
 * 10. Parasympathetic Rebound Speed (Stanley 2013)
 */

// ═══════════════════════════════════════════════════════════════════════════════════════
// 6. Foster Training Monotony & Weekly Strain (Foster 1998)
// ═══════════════════════════════════════════════════════════════════════════════════════

enum class MonotonyState(val label: String) {
    WELL_VARIED("Well varied"),
    MODERATE("Moderate"),
    HIGH_MONOTONY("High monotony"),
}

data class FosterDayLoad(
    val date: String,
    val load: Double,
)

data class FosterMonotonySummary(
    val observedDays: Int,
    val loadSource: ExternalLoadSource,
    val latestMonotony: Double?,
    val latestWeeklyLoad: Double?,
    val latestWeeklyStrain: Double?,
    val latestMeanLoad: Double?,
    val latestSdLoad: Double?,
    val isConstantLoad: Boolean,
    val state: MonotonyState?,
    val windowLoads: List<FosterDayLoad>,
)

const val FOSTER_MIN_DAYS = 7
private const val FOSTER_MIN_WINDOW_DAYS = 5
private const val FOSTER_CONSTANT_CEILING = 10.0

fun computeFosterMonotony(summary: Summary): FosterMonotonySummary {
    val ext = extractDailyExternalLoads(summary)
    val days = ext.days
    if (days.size < FOSTER_MIN_DAYS) {
        return FosterMonotonySummary(
            observedDays = days.size,
            loadSource = ext.source,
            latestMonotony = null,
            latestWeeklyLoad = null,
            latestWeeklyStrain = null,
            latestMeanLoad = null,
            latestSdLoad = null,
            isConstantLoad = false,
            state = null,
            windowLoads = days.takeLast(7).map { FosterDayLoad(it.date.toString(), it.value) },
        )
    }

    val anchor = days.last().date
    val cutoff = anchor.minusDays(6)
    val calendarWindow = days.filter { !it.date.isBefore(cutoff) && !it.date.isAfter(anchor) }
    val activeWindow = if (calendarWindow.size >= FOSTER_MIN_WINDOW_DAYS) {
        calendarWindow
    } else {
        days.takeLast(7)
    }

    val vals = activeWindow.map { it.value }
    val weeklyLoad = vals.sum()
    val meanLoad = meanOf(vals)!!
    val sdLoad = sampleStdDev(vals) ?: 0.0

    val isConstant: Boolean
    val monotony: Double
    if (sdLoad <= 1e-6) {
        if (meanLoad <= 1e-6) {
            isConstant = false
            monotony = 0.0
        } else {
            isConstant = true
            monotony = FOSTER_CONSTANT_CEILING
        }
    } else {
        isConstant = false
        monotony = min(FOSTER_CONSTANT_CEILING, meanLoad / sdLoad)
    }

    val strain = weeklyLoad * monotony
    val state = when {
        monotony > 2.0 -> MonotonyState.HIGH_MONOTONY
        monotony >= 1.5 -> MonotonyState.MODERATE
        else -> MonotonyState.WELL_VARIED
    }

    return FosterMonotonySummary(
        observedDays = days.size,
        loadSource = ext.source,
        latestMonotony = monotony,
        latestWeeklyLoad = weeklyLoad,
        latestWeeklyStrain = strain,
        latestMeanLoad = meanLoad,
        latestSdLoad = sdLoad,
        isConstantLoad = isConstant,
        state = state,
        windowLoads = activeWindow.map { FosterDayLoad(it.date.toString(), it.value) },
    )
}

/**
 * Computes rolling 7-day Foster Training Monotony across all qualifying external load days.
 */
fun computeFosterMonotonySeries(summary: Summary): List<Pair<String, Double>> {
    val days = extractDailyExternalLoads(summary).days
    if (days.size < FOSTER_MIN_DAYS) return emptyList()
    val out = ArrayList<Pair<String, Double>>(days.size)
    for (i in (FOSTER_MIN_DAYS - 1) until days.size) {
        val anchor = days[i].date
        val cutoff = anchor.minusDays(6)
        val calWin = ArrayList<Double>(7)
        for (j in i downTo 0) {
            val d = days[j]
            if (d.date.isBefore(cutoff)) break
            calWin.add(d.value)
        }
        val vals = if (calWin.size >= FOSTER_MIN_WINDOW_DAYS) {
            calWin
        } else {
            days.subList(max(0, i - 6), i + 1).map { it.value }
        }
        val meanLoad = meanOf(vals) ?: continue
        val sdLoad = sampleStdDev(vals) ?: 0.0
        val monotony = if (sdLoad <= 1e-6) {
            if (meanLoad <= 1e-6) 0.0 else FOSTER_CONSTANT_CEILING
        } else {
            min(FOSTER_CONSTANT_CEILING, meanLoad / sdLoad)
        }
        if (monotony.isFinite()) {
            out.add(anchor.toString() to monotony)
        }
    }
    return out
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// 7. Banister / Coggan Fitness, Fatigue & Form PMC (Banister 1975 / Allen & Coggan 2006)
// ═══════════════════════════════════════════════════════════════════════════════════════

enum class PmcFormState(val label: String) {
    FRESH("Fresh"),
    RACE_READY("Race ready"),
    NEUTRAL("Neutral"),
    PRODUCTIVE("Productive load"),
    HEAVY_FATIGUE("Heavy fatigue"),
}

data class PmcDayPoint(
    val date: String,
    val dailyTli: Double,
    val ctl: Double, // 42d Fitness
    val atl: Double, // 7d Fatigue
    val tsb: Double, // Form = prior CTL - prior ATL
)

data class BanisterPmcSummary(
    val observedDays: Int,
    val loadSource: ExternalLoadSource,
    val latestCtl: Double?,
    val latestAtl: Double?,
    val latestTsb: Double?,
    val rampRate7d: Double?,
    val highRampWarning: Boolean,
    val formState: PmcFormState?,
    val recentPoints: List<PmcDayPoint>,
    val allPoints: List<PmcDayPoint> = recentPoints,
)

const val BANISTER_MIN_DAYS = 14
private const val CTL_TAU_DAYS = 42.0
private const val ATL_TAU_DAYS = 7.0
private const val PMC_MAX_CALENDAR_SPAN = 120L
private const val PMC_RAMP_WARN_THRESHOLD = 7.0

fun computeBanisterPmc(summary: Summary): BanisterPmcSummary {
    val ext = extractDailyExternalLoads(summary)
    val days = ext.days
    if (days.size < BANISTER_MIN_DAYS) {
        return BanisterPmcSummary(
            observedDays = days.size,
            loadSource = ext.source,
            latestCtl = null,
            latestAtl = null,
            latestTsb = null,
            rampRate7d = null,
            highRampWarning = false,
            formState = null,
            recentPoints = emptyList(),
        )
    }

    val tliByDate = ext.days.associate { it.date to (it.value / ext.source.pmcDivisor) }
    val lastDate = days.last().date
    val spanFloor = lastDate.minusDays(PMC_MAX_CALENDAR_SPAN - 1)
    val firstDate = if (days.first().date.isBefore(spanFloor)) spanFloor else days.first().date

    // Seed initial CTL and ATL from the first observed TLI in span so steady load has TSB == 0
    val seedLoad = days.firstOrNull { !it.date.isBefore(firstDate) }?.let { it.value / ext.source.pmcDivisor } ?: 0.0
    var ctl = seedLoad
    var atl = seedLoad

    val allPoints = ArrayList<PmcDayPoint>()
    var cursor = firstDate
    var isFirst = true
    while (!cursor.isAfter(lastDate)) {
        val dailyTli = tliByDate[cursor] ?: 0.0
        val tsb = if (isFirst) 0.0 else ctl - atl
        if (isFirst) {
            ctl = if (tliByDate.containsKey(cursor)) dailyTli else seedLoad
            atl = ctl
            isFirst = false
        } else {
            ctl += (dailyTli - ctl) / CTL_TAU_DAYS
            atl += (dailyTli - atl) / ATL_TAU_DAYS
        }
        allPoints.add(
            PmcDayPoint(
                date = cursor.toString(),
                dailyTli = dailyTli,
                ctl = ctl,
                atl = atl,
                tsb = tsb,
            )
        )
        cursor = cursor.plusDays(1)
    }

    val latest = allPoints.last()
    val rampRate = if (allPoints.size >= 8) {
        latest.ctl - allPoints[allPoints.lastIndex - 7].ctl
    } else {
        null
    }

    val formState = when {
        latest.tsb > 15.0 -> PmcFormState.FRESH
        latest.tsb > 5.0 -> PmcFormState.RACE_READY
        latest.tsb >= -10.0 -> PmcFormState.NEUTRAL
        latest.tsb >= -25.0 -> PmcFormState.PRODUCTIVE
        else -> PmcFormState.HEAVY_FATIGUE
    }

    return BanisterPmcSummary(
        observedDays = days.size,
        loadSource = ext.source,
        latestCtl = latest.ctl,
        latestAtl = latest.atl,
        latestTsb = latest.tsb,
        rampRate7d = rampRate,
        highRampWarning = (rampRate ?: 0.0) > PMC_RAMP_WARN_THRESHOLD,
        formState = formState,
        recentPoints = allPoints.takeLast(30),
        allPoints = allPoints,
    )
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// 8. Strain vs Recovery Balance (Bourdon 2017 / Meeusen 2013)
// ═══════════════════════════════════════════════════════════════════════════════════════

enum class StrainRecoveryState(val label: String) {
    SUPERCOMPENSATED("Supercompensated"),
    ABSORBING_WELL("Absorbing well"),
    BALANCED("Balanced"),
    UNABSORBED_LOAD("Unabsorbed load"),
    NON_TRAINING_STRAIN("Non-training strain"),
}

data class StrainRecoveryDayPoint(
    val date: String,
    val loadZ: Double,
    val recoveryZ: Double,
    val balanceGap: Double, // recoveryZ - loadZ
)

data class StrainRecoverySummary(
    val pairedDays: Int,
    val loadSource: ExternalLoadSource,
    val strain3dZ: Double?,
    val recovery3dZ: Double?,
    val balanceGap: Double?,
    val state: StrainRecoveryState?,
    val recentPoints: List<StrainRecoveryDayPoint>,
    val allPoints: List<StrainRecoveryDayPoint> = recentPoints,
)

const val STRAIN_RECOVERY_MIN_PAIRED_DAYS = 10
private const val STRAIN_RECOVERY_MIN_PRIOR = 7

fun computeStrainRecoveryBalance(summary: Summary): StrainRecoverySummary {
    val ext = extractDailyExternalLoads(summary)
    val loadMap = ext.byDate
    val primaryNights = primaryNightsByWakeDay(summary)

    // Pair morning wake date W's autonomic recovery with prior day (W - 1)'s external activity load
    data class PairedObs(val wakeDate: LocalDate, val load: Double, val lnHrv: Double, val rhr: Double)

    val paired = ArrayList<PairedObs>()
    for ((wakeDate, night) in primaryNights) {
        val hrvLn = lnHrv(night.hrvMs) ?: continue
        val rhr = validRhr(night.rhr) ?: continue
        val prevLoad = loadMap[wakeDate.minusDays(1)] ?: continue
        paired.add(PairedObs(wakeDate, prevLoad, hrvLn, rhr))
    }

    if (paired.size < STRAIN_RECOVERY_MIN_PAIRED_DAYS) {
        return StrainRecoverySummary(
            pairedDays = paired.size,
            loadSource = ext.source,
            strain3dZ = null,
            recovery3dZ = null,
            balanceGap = null,
            state = null,
            recentPoints = emptyList(),
        )
    }

    val loadSeries = paired.map { it.wakeDate to it.load }
    val lnSeries = paired.map { it.wakeDate to it.lnHrv }
    val rhrSeries = paired.map { it.wakeDate to it.rhr }

    val evalPoints = ArrayList<StrainRecoveryDayPoint>()
    for (obs in paired) {
        val priorLoads = priorWindow(loadSeries, obs.wakeDate, 28L)
        val priorLn = priorWindow(lnSeries, obs.wakeDate, 28L)
        val priorRhr = priorWindow(rhrSeries, obs.wakeDate, 28L)
        if (priorLoads.size < STRAIN_RECOVERY_MIN_PRIOR ||
            priorLn.size < STRAIN_RECOVERY_MIN_PRIOR ||
            priorRhr.size < STRAIN_RECOVERY_MIN_PRIOR
        ) {
            continue
        }

        val medLoad = medianOf(priorLoads)!!
        val scaleLoad = robustScale(priorLoads, floor = max(1.0, medLoad * 0.15))
        val loadZ = ((obs.load - medLoad) / scaleLoad).coerceIn(-3.0, 3.0)

        val medLn = medianOf(priorLn)!!
        val scaleLn = robustScale(priorLn, floor = 0.08)
        val hrvZ = ((obs.lnHrv - medLn) / scaleLn).coerceIn(-3.0, 3.0)

        val medRhr = medianOf(priorRhr)!!
        val scaleRhr = robustScale(priorRhr, floor = 1.5)
        val rhrZ = ((obs.rhr - medRhr) / scaleRhr).coerceIn(-3.0, 3.0)

        val recZ = (hrvZ - rhrZ) / 2.0
        evalPoints.add(
            StrainRecoveryDayPoint(
                date = obs.wakeDate.toString(),
                loadZ = loadZ,
                recoveryZ = recZ,
                balanceGap = recZ - loadZ,
            )
        )
    }

    if (evalPoints.size < 3) {
        return StrainRecoverySummary(
            pairedDays = paired.size,
            loadSource = ext.source,
            strain3dZ = null,
            recovery3dZ = null,
            balanceGap = null,
            state = null,
            recentPoints = evalPoints,
        )
    }

    val last3 = evalPoints.takeLast(3)
    val strain3d = meanOf(last3.map { it.loadZ })!!
    val rec3d = meanOf(last3.map { it.recoveryZ })!!
    val gap = rec3d - strain3d

    val state = when {
        strain3d >= 0.5 && rec3d >= -0.3 -> StrainRecoveryState.ABSORBING_WELL
        strain3d >= 0.5 && rec3d < -0.3 -> StrainRecoveryState.UNABSORBED_LOAD
        strain3d < 0.5 && rec3d >= 0.5 -> StrainRecoveryState.SUPERCOMPENSATED
        strain3d < -0.5 && rec3d < -0.5 -> StrainRecoveryState.NON_TRAINING_STRAIN
        else -> StrainRecoveryState.BALANCED
    }

    return StrainRecoverySummary(
        pairedDays = paired.size,
        loadSource = ext.source,
        strain3dZ = strain3d,
        recovery3dZ = rec3d,
        balanceGap = gap,
        state = state,
        recentPoints = evalPoints.takeLast(14),
        allPoints = evalPoints,
    )
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// 9. Recovery Streaks & Stability Windows (Plews 2013)
// ═══════════════════════════════════════════════════════════════════════════════════════

data class RecoveryStreakNight(
    val date: String,
    val recovered: Boolean,
    val hrvOk: Boolean,
    val rhrOk: Boolean,
)

data class RecoveryStreaksSummary(
    val pairedNights: Int,
    val evaluatedNights: Int,
    val currentStreak: Int,
    val currentStrainStreak: Int,
    val longestStreak: Int,
    val last14Recovered: Int,
    val last14Total: Int,
    val last14Pct: Double?,
    val recentNights: List<RecoveryStreakNight>,
    val allNights: List<RecoveryStreakNight> = recentNights,
)

const val RECOVERY_STREAKS_MIN_NIGHTS = 10
private const val STREAK_MIN_PRIOR = 7

fun computeRecoveryStreaks(summary: Summary): RecoveryStreaksSummary {
    val primary = primaryNightsByWakeDay(summary)
    val paired = primary.entries.mapNotNull { (date, row) ->
        val lnVal = lnHrv(row.hrvMs) ?: return@mapNotNull null
        val rhr = validRhr(row.rhr) ?: return@mapNotNull null
        Triple(date, lnVal, rhr)
    }

    if (paired.size < RECOVERY_STREAKS_MIN_NIGHTS) {
        return RecoveryStreaksSummary(
            pairedNights = paired.size,
            evaluatedNights = 0,
            currentStreak = 0,
            currentStrainStreak = 0,
            longestStreak = 0,
            last14Recovered = 0,
            last14Total = 0,
            last14Pct = null,
            recentNights = emptyList(),
        )
    }

    val lnSeries = paired.map { it.first to it.second }
    val rhrSeries = paired.map { it.first to it.third }
    val evaluated = ArrayList<RecoveryStreakNight>()

    for ((date, lnVal, rhr) in paired) {
        val priorLn = priorWindow(lnSeries, date, 28L)
        val priorRhr = priorWindow(rhrSeries, date, 28L)
        if (priorLn.size < STREAK_MIN_PRIOR || priorRhr.size < STREAK_MIN_PRIOR) continue

        val meanLn = meanOf(priorLn)!!
        val sdLn = sampleStdDev(priorLn) ?: 0.0
        val swcLow = meanLn - 0.5 * sdLn
        val hrvOk = lnVal >= swcLow - 1e-9

        val medRhr = medianOf(priorRhr)!!
        val scaleRhr = robustScale(priorRhr, floor = 1.5)
        val rhrUpper = medRhr + max(2.0, scaleRhr)
        val rhrOk = rhr <= rhrUpper + 1e-9

        evaluated.add(
            RecoveryStreakNight(
                date = date.toString(),
                recovered = hrvOk && rhrOk,
                hrvOk = hrvOk,
                rhrOk = rhrOk,
            )
        )
    }

    if (evaluated.isEmpty()) {
        return RecoveryStreaksSummary(
            pairedNights = paired.size,
            evaluatedNights = 0,
            currentStreak = 0,
            currentStrainStreak = 0,
            longestStreak = 0,
            last14Recovered = 0,
            last14Total = 0,
            last14Pct = null,
            recentNights = emptyList(),
        )
    }

    var currentStreak = 0
    for (i in evaluated.indices.reversed()) {
        if (evaluated[i].recovered) currentStreak++ else break
    }
    var currentStrainStreak = 0
    for (i in evaluated.indices.reversed()) {
        if (!evaluated[i].recovered) currentStrainStreak++ else break
    }
    var longest = 0
    var run = 0
    for (n in evaluated) {
        if (n.recovered) {
            run++
            if (run > longest) longest = run
        } else {
            run = 0
        }
    }

    val last14 = evaluated.takeLast(14)
    val last14Rec = last14.count { it.recovered }
    val last14Pct = 100.0 * last14Rec / last14.size.toDouble()

    return RecoveryStreaksSummary(
        pairedNights = paired.size,
        evaluatedNights = evaluated.size,
        currentStreak = currentStreak,
        currentStrainStreak = currentStrainStreak,
        longestStreak = longest,
        last14Recovered = last14Rec,
        last14Total = last14.size,
        last14Pct = last14Pct,
        recentNights = evaluated.takeLast(21),
        allNights = evaluated,
    )
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// 10. Parasympathetic Rebound Speed (Stanley et al. 2013)
// ═══════════════════════════════════════════════════════════════════════════════════════

enum class ReboundSpeedState(val label: String) {
    FAST("Fast (< 24h)"),
    TYPICAL("Typical (24-48h)"),
    SLOW("Slow (48-72h)"),
    DELAYED("Delayed (> 72h)"),
}

data class HighLoadReboundEpisode(
    val loadDate: String,
    val loadRatio: Double,
    val day1Pct: Double, // % of pre-load baseline HRV on wake date D+1
    val day2Pct: Double?,
    val day3Pct: Double?,
    val daysToBaseline: Int, // 1, 2, 3, or 4 meaning > 3 days
)

data class ReboundSpeedSummary(
    val eventCount: Int,
    val loadSource: ExternalLoadSource,
    val medianDaysToBaseline: Double?,
    val avgDay1Pct: Double?,
    val avgDay2Pct: Double?,
    val avgDay3Pct: Double?,
    val avgDay1DipPct: Double?, // avgDay1Pct - 100
    val latest3dLnSlope: Double?, // recent 3-night ln(RMSSD) slope per day
    val state: ReboundSpeedState?,
    val episodes: List<HighLoadReboundEpisode>,
    val allEpisodes: List<HighLoadReboundEpisode> = episodes,
)

const val REBOUND_MIN_EVENTS = 2
private const val HIGH_LOAD_RATIO_THRESHOLD = 1.25
private const val RECOVERED_HRV_PCT_THRESHOLD = 95.0

fun computeReboundSpeed(summary: Summary): ReboundSpeedSummary {
    val ext = extractDailyExternalLoads(summary)
    val primary = primaryNightsByWakeDay(summary)

    val hrvByWake = primary.entries.mapNotNull { (d, r) -> validHrv(r.hrvMs)?.let { d to it } }
    val hrvMap = hrvByWake.toMap()
    val lnSeries = hrvByWake.map { it.first to ln(it.second) }
    val latest3dSlope = if (lnSeries.size >= 3) linearSlopePerDay(lnSeries.takeLast(3)) else null

    val loadPairs = ext.days.map { it.date to it.value }
    val highLoadDates = ArrayList<Pair<LocalDate, Double>>()

    for ((date, load) in loadPairs) {
        val prior = priorWindow(loadPairs, date, 14L)
        if (prior.size < 7) continue
        val priorMed = medianOf(prior) ?: continue
        if (priorMed <= 1e-6) continue
        val ratio = load / priorMed
        if (ratio >= HIGH_LOAD_RATIO_THRESHOLD) {
            highLoadDates.add(date to ratio)
        }
    }

    // Collapse consecutive high-load days so rebound is measured from the final day of each block
    val blockEnds = ArrayList<Pair<LocalDate, Double>>()
    for (i in highLoadDates.indices) {
        val (d, ratio) = highLoadDates[i]
        val next = highLoadDates.getOrNull(i + 1)
        if (next != null && next.first == d.plusDays(1)) {
            continue
        }
        blockEnds.add(d to ratio)
    }

    val episodes = ArrayList<HighLoadReboundEpisode>()
    for ((loadDate, ratio) in blockEnds) {
        val d1Hrv = hrvMap[loadDate.plusDays(1)] ?: continue
        // Pre-load HRV baseline: wake dates in [loadDate - 13d, loadDate] (strictly before workout recovery)
        val preHrv = priorWindow(hrvByWake, loadDate.plusDays(1), 14L)
        if (preHrv.size < 5) continue
        val baseHrv = medianOf(preHrv) ?: continue
        if (baseHrv <= 1e-6) continue

        val d1Pct = (d1Hrv / baseHrv) * 100.0
        val d2Pct = hrvMap[loadDate.plusDays(2)]?.let { (it / baseHrv) * 100.0 }
        val d3Pct = hrvMap[loadDate.plusDays(3)]?.let { (it / baseHrv) * 100.0 }

        val daysToBase = when {
            d1Pct >= RECOVERED_HRV_PCT_THRESHOLD -> 1
            d2Pct != null && d2Pct >= RECOVERED_HRV_PCT_THRESHOLD -> 2
            d3Pct != null && d3Pct >= RECOVERED_HRV_PCT_THRESHOLD -> 3
            d3Pct != null -> 4
            else -> continue // episode still in progress without D+3 follow-up
        }

        episodes.add(
            HighLoadReboundEpisode(
                loadDate = loadDate.toString(),
                loadRatio = ratio,
                day1Pct = d1Pct,
                day2Pct = d2Pct,
                day3Pct = d3Pct,
                daysToBaseline = daysToBase,
            )
        )
    }

    if (episodes.size < REBOUND_MIN_EVENTS) {
        return ReboundSpeedSummary(
            eventCount = episodes.size,
            loadSource = ext.source,
            medianDaysToBaseline = null,
            avgDay1Pct = null,
            avgDay2Pct = null,
            avgDay3Pct = null,
            avgDay1DipPct = null,
            latest3dLnSlope = latest3dSlope,
            state = null,
            episodes = episodes,
        )
    }

    val medDays = medianOf(episodes.map { it.daysToBaseline.toDouble() })!!
    val avgD1 = meanOf(episodes.map { it.day1Pct })!!
    val avgD2 = meanOf(episodes.mapNotNull { it.day2Pct })
    val avgD3 = meanOf(episodes.mapNotNull { it.day3Pct })

    val state = when {
        medDays <= 1.0 -> ReboundSpeedState.FAST
        medDays <= 2.0 -> ReboundSpeedState.TYPICAL
        medDays <= 3.0 -> ReboundSpeedState.SLOW
        else -> ReboundSpeedState.DELAYED
    }

    return ReboundSpeedSummary(
        eventCount = episodes.size,
        loadSource = ext.source,
        medianDaysToBaseline = medDays,
        avgDay1Pct = avgD1,
        avgDay2Pct = avgD2,
        avgDay3Pct = avgD3,
        avgDay1DipPct = avgD1 - 100.0,
        latest3dLnSlope = latest3dSlope,
        state = state,
        episodes = episodes.takeLast(12),
        allEpisodes = episodes,
    )
}
