package md.thomas.openoura.cards.activity

import md.thomas.openoura.aggregations.CircadianActivityShowcase
import md.thomas.openoura.aggregations.buildCircadianActivity
import md.thomas.openoura.aggregations.parseClockHour
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import md.thomas.openoura.data.WorkoutSession
import md.thomas.openoura.trends.exactMedian
import md.thomas.openoura.trends.parseStoredLocalDay
import java.time.LocalDate
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Pure JVM analytics engines for Activity Intensity & Bouts cards:
 * - Daily Intensity Zones (4-zone breakdown supplementing inherited `buildCircadianActivity`)
 * - WHO 2020 Movement Guidelines & IPAQ Weekly MET-Minutes (Bull 2020, Craig 2003)
 * - Peak Intensity MX Profile: M15 / M30 / M60 / M120 (Rowlands 2019)
 * - Waking Sitting Bouts & Sedentary Breaks (Tremblay 2017 SBRN, Diaz 2017)
 * - Active Waking Hours (Move >= 1.5 MET, Brisk >= 3.0 MET)
 * - Detected Workouts & Activity Mix (`summary.workouts`, cleanly gated in `lite`)
 *
 * ZERO Android UI imports.
 */

private const val WHO_MIN_WINDOW_DAYS = 3
private const val MX_MIN_DAYS = 2
private const val DEFAULT_WAKE_HOUR = 7.0
private const val DEFAULT_BED_HOUR = 23.0
private const val ACTIVE_HOURS_TARGET = 12

// ── Shared Valid Profile & Waking Window Helpers ─────────────────────────────────────────────

private data class ValidProfileDay(
    val dateStr: String,
    val date: LocalDate,
    val bins: List<Double>,
    val bucketMin: Double,
)

private fun sortedValidProfiles(summary: Summary): List<ValidProfileDay> {
    val out = ArrayList<ValidProfileDay>(summary.activityProfile.size)
    for ((rawDay, profile) in summary.activityProfile) {
        val date = parseStoredLocalDay(rawDay) ?: continue
        if (profile.isEmpty()) continue
        val hasFinite = profile.any { it.isFinite() && it >= 0.0 }
        if (!hasFinite) continue
        out.add(
            ValidProfileDay(
                dateStr = rawDay,
                date = date,
                bins = profile,
                bucketMin = 1440.0 / profile.size.toDouble(),
            )
        )
    }
    out.sortBy { it.date }
    return out
}

private class WakingWindowLookup(summary: Summary) {
    private val wakeEndByDay = HashMap<String, Pair<Double, Double?>>() // day -> (inBedH, endHour)
    private val legacyNoYmdNights = ArrayList<Pair<String, Double?>>()
    private val eveningBedByDay = HashMap<String, Pair<Double, Double>>() // day -> (inBedH, startHour)
    private val medianWake: Double?
    private val medianBedRaw: Double?

    init {
        val mainWakeHours = ArrayList<Double>()
        val mainBedHours = ArrayList<Double>()
        for (n in summary.nights) {
            val dur = n.inBedH?.takeIf { it.isFinite() && it >= 0.0 } ?: -1.0
            val endHour = parseClockHour(n.end)
            val startHour = parseClockHour(n.start)

            val wakeDay = summary.wakeYmd(n)
            if (wakeDay != null) {
                val prev = wakeEndByDay[wakeDay]
                if (prev == null || dur > prev.first) {
                    wakeEndByDay[wakeDay] = dur to endHour
                }
            }
            if (n.ymd == null) {
                legacyNoYmdNights.add((n.date ?: "") to endHour)
            }
            if (dur >= 3.0) {
                if (endHour != null) mainWakeHours.add(endHour)
                if (startHour != null) {
                    mainBedHours.add(if (startHour < 12.0) startHour + 24.0 else startHour)
                    val ymd = n.ymd
                    if (ymd != null && startHour >= 12.0) {
                        val prevEv = eveningBedByDay[ymd]
                        if (prevEv == null || dur > prevEv.first) {
                            eveningBedByDay[ymd] = dur to startHour
                        }
                    }
                }
            }
        }
        medianWake = exactMedian(mainWakeHours)
        medianBedRaw = exactMedian(mainBedHours)
    }

    fun resolve(dayStr: String): Pair<Double, Double> {
        val observedWake = wakeEndByDay[dayStr]?.second
            ?: if (legacyNoYmdNights.isNotEmpty()) {
                val suffix = dayStr.takeLast(5)
                legacyNoYmdNights.firstOrNull { it.first.endsWith(suffix) }?.second
            } else {
                null
            }
        val wake = (observedWake ?: medianWake ?: DEFAULT_WAKE_HOUR).coerceIn(0.0, 18.0)
        val observedBedRaw = eveningBedByDay[dayStr]?.second
        val bedUnwrapped = when {
            observedBedRaw != null -> if (observedBedRaw <= wake) observedBedRaw + 24.0 else observedBedRaw
            medianBedRaw != null -> if (medianBedRaw <= wake) medianBedRaw + 24.0 else medianBedRaw
            else -> DEFAULT_BED_HOUR
        }
        val bed = min(24.0, max(wake + 4.0, bedUnwrapped))
        return wake to bed
    }
}

/**
 * Resolves the waking clock interval `[wakeHour, bedHour]` within `[0.0, 24.0]` for [dayStr]
 * so waking-only sedentary & active-hour metrics never count overnight sleep as sitting.
 */
internal fun resolveWakingWindow(summary: Summary, dayStr: String): Pair<Double, Double> =
    WakingWindowLookup(summary).resolve(dayStr)

// ── 8. Daily Intensity Zones (Inherited Stacked Chart + 4-Zone Breakdown) ────────────────────

data class FourZoneDay(
    val date: LocalDate,
    val sedentaryMin: Double, // < 1.5 MET
    val lightMin: Double,     // 1.5 ..< 3.0 MET
    val moderateMin: Double,  // 3.0 ..< 6.0 MET
    val vigorousMin: Double,  // >= 6.0 MET
) {
    val activeMin: Double get() = moderateMin + vigorousMin
}

data class IntensityZonesResult(
    val state: CardState,
    val inherited: CircadianActivityShowcase,
    val latestDay: FourZoneDay?,
    val avg7dSedentaryMin: Double?,
    val avg7dLightMin: Double?,
    val avg7dModerateMin: Double?,
    val avg7dVigorousMin: Double?,
    val avg7dDays: Int,
    val rolling7dVerifiedSteps: Double? = null,
    val rolling7dVerifiedMiles: Double? = null,
)

fun computeIntensityZonesDetail(summary: Summary): IntensityZonesResult {
    val showcase = buildCircadianActivity(summary)
    val profiles = sortedValidProfiles(summary)
    val gate = CardState.gate("day with MET profile", profiles.size, 1)

    val validDaily = summary.activityDaily.entries
        .mapNotNull { (k, v) ->
            val d = parseStoredLocalDay(k) ?: return@mapNotNull null
            val hasAny = (v.steps?.let { it.isFinite() && it >= 0.0 } == true) ||
                (v.distanceM?.let { it.isFinite() && it >= 0.0 } == true) ||
                (v.activeKcal?.let { it.isFinite() && it >= 0.0 } == true)
            if (hasAny) d to v else null
        }
        .sortedBy { it.first }
    val dailyAnchor = validDaily.lastOrNull()?.first
    val rollingDailySlice = if (dailyAnchor != null) {
        val cutoff = dailyAnchor.minusDays(6)
        validDaily.filter { !it.first.isBefore(cutoff) && !it.first.isAfter(dailyAnchor) }
    } else {
        emptyList()
    }
    val verifiedStepsValues = rollingDailySlice.mapNotNull { (_, stat) ->
        stat.steps?.takeIf { it.isFinite() && it >= 0.0 }
    }
    val verifiedDistanceValues = rollingDailySlice.mapNotNull { (_, stat) ->
        stat.distanceM?.takeIf { it.isFinite() && it >= 0.0 }
    }
    val verifiedSteps7d = if (verifiedStepsValues.isNotEmpty()) verifiedStepsValues.sum() else null
    val verifiedMiles7d = if (verifiedDistanceValues.isNotEmpty()) {
        Units.mToMiles(verifiedDistanceValues.sum())
    } else {
        null
    }

    if (profiles.isEmpty()) {
        return IntensityZonesResult(
            state = gate,
            inherited = showcase,
            latestDay = null,
            avg7dSedentaryMin = null,
            avg7dLightMin = null,
            avg7dModerateMin = null,
            avg7dVigorousMin = null,
            avg7dDays = 0,
            rolling7dVerifiedSteps = verifiedSteps7d,
            rolling7dVerifiedMiles = verifiedMiles7d,
        )
    }

    val days = profiles.map { p ->
        var sed = 0.0
        var light = 0.0
        var mod = 0.0
        var vig = 0.0
        for (met in p.bins) {
            if (!met.isFinite() || met < 0.0) continue
            when {
                met >= 6.0 -> vig += p.bucketMin
                met >= 3.0 -> mod += p.bucketMin
                met >= 1.5 -> light += p.bucketMin
                else -> sed += p.bucketMin
            }
        }
        FourZoneDay(
            date = p.date,
            sedentaryMin = sed,
            lightMin = light,
            moderateMin = mod,
            vigorousMin = vig,
        )
    }

    val latest = days.last()
    val cutoff7 = latest.date.minusDays(6)
    val win7 = days.filter { !it.date.isBefore(cutoff7) }
    val n = win7.size.toDouble()

    return IntensityZonesResult(
        state = gate,
        inherited = showcase,
        latestDay = latest,
        avg7dSedentaryMin = if (win7.isNotEmpty()) win7.sumOf { it.sedentaryMin } / n else null,
        avg7dLightMin = if (win7.isNotEmpty()) win7.sumOf { it.lightMin } / n else null,
        avg7dModerateMin = if (win7.isNotEmpty()) win7.sumOf { it.moderateMin } / n else null,
        avg7dVigorousMin = if (win7.isNotEmpty()) win7.sumOf { it.vigorousMin } / n else null,
        avg7dDays = win7.size,
        rolling7dVerifiedSteps = verifiedSteps7d,
        rolling7dVerifiedMiles = verifiedMiles7d,
    )
}

// ── 9. Weekly WHO 2020 Movement Guidelines & IPAQ MET-Minutes ────────────────────────────────

enum class WhoGoalTier(val label: String) {
    BELOW("Below 150m Target"),
    MEETING("Meeting WHO Goal"),
    OPTIMAL("Optimal 300m+ Band"),
}

enum class IpaqTier(val label: String) {
    LOW("Low (<600)"),
    MODERATE("Moderate (600+)"),
    HIGH("High (3,000+)"),
}

data class DailyWhoContribution(
    val date: LocalDate,
    val moderateMin: Double,
    val vigorousMin: Double,
    val weightedMvpaMin: Double, // moderate + 2 * vigorous
    val activeMetMinutes: Double,
)

data class WhoGuidelinesResult(
    val state: CardState,
    val windowDays: Int,
    val anchorDate: LocalDate?,
    val weeklyModerateMin: Double,
    val weeklyVigorousMin: Double,
    val weightedMvpaMin: Double,
    val whoMinTargetPct: Double,     // % of 150 min
    val whoOptimalTargetPct: Double, // % of 300 min
    val whoTier: WhoGoalTier?,
    val weeklyMetMinutes: Double,
    val ipaqTier: IpaqTier?,
    val dailyBreakdown: List<DailyWhoContribution>,
)

fun computeWhoGuidelines(summary: Summary): WhoGuidelinesResult {
    val profiles = sortedValidProfiles(summary)
    val anchor = profiles.lastOrNull()?.date
    val winProfiles = if (anchor != null) {
        val cutoff = anchor.minusDays(6)
        profiles.filter { !it.date.isBefore(cutoff) }
    } else {
        emptyList()
    }

    val gate = CardState.gate("days with MET profiles", winProfiles.size, WHO_MIN_WINDOW_DAYS)
    if (winProfiles.isEmpty() || anchor == null) {
        return WhoGuidelinesResult(
            state = gate,
            windowDays = 0,
            anchorDate = null,
            weeklyModerateMin = 0.0,
            weeklyVigorousMin = 0.0,
            weightedMvpaMin = 0.0,
            whoMinTargetPct = 0.0,
            whoOptimalTargetPct = 0.0,
            whoTier = null,
            weeklyMetMinutes = 0.0,
            ipaqTier = null,
            dailyBreakdown = emptyList(),
        )
    }

    val contributions = winProfiles.map { p ->
        var mod = 0.0
        var vig = 0.0
        var metMin = 0.0
        for (met in p.bins) {
            if (!met.isFinite() || met < 0.0) continue
            when {
                met >= 6.0 -> {
                    vig += p.bucketMin
                    metMin += met * p.bucketMin
                }
                met >= 3.0 -> {
                    mod += p.bucketMin
                    metMin += met * p.bucketMin
                }
            }
        }
        DailyWhoContribution(
            date = p.date,
            moderateMin = mod,
            vigorousMin = vig,
            weightedMvpaMin = mod + 2.0 * vig,
            activeMetMinutes = metMin,
        )
    }

    val totalMod = contributions.sumOf { it.moderateMin }
    val totalVig = contributions.sumOf { it.vigorousMin }
    val weighted = totalMod + 2.0 * totalVig
    val totalMetMin = contributions.sumOf { it.activeMetMinutes }

    val whoTier = when {
        weighted >= 300.0 -> WhoGoalTier.OPTIMAL
        weighted >= 150.0 -> WhoGoalTier.MEETING
        else -> WhoGoalTier.BELOW
    }
    val ipaqTier = when {
        totalMetMin >= 3_000.0 -> IpaqTier.HIGH
        totalMetMin >= 600.0 -> IpaqTier.MODERATE
        else -> IpaqTier.LOW
    }

    return WhoGuidelinesResult(
        state = gate,
        windowDays = winProfiles.size,
        anchorDate = anchor,
        weeklyModerateMin = totalMod,
        weeklyVigorousMin = totalVig,
        weightedMvpaMin = weighted,
        whoMinTargetPct = (weighted / 150.0) * 100.0,
        whoOptimalTargetPct = (weighted / 300.0) * 100.0,
        whoTier = whoTier,
        weeklyMetMinutes = totalMetMin,
        ipaqTier = ipaqTier,
        dailyBreakdown = contributions,
    )
}

// ── 10. Peak Intensity MX Profile (Rowlands et al. 2019: M15, M30, M60, M120) ────────────────

data class DailyMxProfile(
    val date: LocalDate,
    val m15: Double,
    val m30: Double,
    val m60: Double,
    val m120: Double,
)

data class PeakIntensityMxResult(
    val state: CardState,
    val observedDays: Int,
    val latest: DailyMxProfile?,
    val median7dM15: Double?,
    val median7dM30: Double?,
    val median7dM60: Double?,
    val median7dM120: Double?,
    val median7dDays: Int,
    val recentDays: List<DailyMxProfile>,
)

fun computePeakIntensityMx(summary: Summary): PeakIntensityMxResult {
    val profiles = sortedValidProfiles(summary)
    val gate = CardState.gate("days with MET profiles", profiles.size, MX_MIN_DAYS)

    if (profiles.isEmpty()) {
        return PeakIntensityMxResult(
            state = gate,
            observedDays = 0,
            latest = null,
            median7dM15 = null,
            median7dM30 = null,
            median7dM60 = null,
            median7dM120 = null,
            median7dDays = 0,
            recentDays = emptyList(),
        )
    }

    val dailyMx = profiles.mapNotNull { p ->
        val validDesc = p.bins
            .filter { it.isFinite() && it >= 0.0 }
            .sortedDescending()
        if (validDesc.isEmpty()) return@mapNotNull null
        fun mx(minutes: Double): Double {
            val k = ceil(minutes / p.bucketMin).toInt().coerceIn(1, validDesc.size)
            return validDesc[k - 1]
        }
        DailyMxProfile(
            date = p.date,
            m15 = mx(15.0),
            m30 = mx(30.0),
            m60 = mx(60.0),
            m120 = mx(120.0),
        )
    }

    if (dailyMx.isEmpty()) {
        return PeakIntensityMxResult(
            state = CardState.gate("days with MET profiles", 0, MX_MIN_DAYS),
            observedDays = 0,
            latest = null,
            median7dM15 = null,
            median7dM30 = null,
            median7dM60 = null,
            median7dM120 = null,
            median7dDays = 0,
            recentDays = emptyList(),
        )
    }

    val latest = dailyMx.last()
    val cutoff7 = latest.date.minusDays(6)
    val win7 = dailyMx.filter { !it.date.isBefore(cutoff7) }

    return PeakIntensityMxResult(
        state = CardState.gate("days with MET profiles", dailyMx.size, MX_MIN_DAYS),
        observedDays = dailyMx.size,
        latest = latest,
        median7dM15 = exactMedian(win7.map { it.m15 }),
        median7dM30 = exactMedian(win7.map { it.m30 }),
        median7dM60 = exactMedian(win7.map { it.m60 }),
        median7dM120 = exactMedian(win7.map { it.m120 }),
        median7dDays = win7.size,
        recentDays = dailyMx.takeLast(14),
    )
}

// ── 11. Waking Sitting Bouts & Sedentary Breaks (Tremblay 2017 SBRN + Diaz 2017) ─────────────

data class WakingBinState(
    val hour: Double,
    val isSedentary: Boolean,
)

data class DailySittingSummary(
    val date: LocalDate,
    val wakingSedentaryMin: Double,
    val wakingTotalMin: Double,
    val sedentaryPct: Double,
    val longestBoutMin: Double,
    val bouts30Plus: Int,
    val bouts60Plus: Int,
    val sedentaryBreaks: Int,
)

data class SittingBoutsResult(
    val state: CardState,
    val observedDays: Int,
    val latest: DailySittingSummary?,
    val avg7dLongestBoutMin: Double?,
    val avg7dSedentaryMin: Double?,
    val avg7dBreaks: Double?,
    val avg7dDays: Int,
    val latestWakingStrip: List<WakingBinState>,
    val latestWakeHour: Double?,
    val latestBedHour: Double?,
    val recentDays: List<DailySittingSummary>,
)

fun computeSittingBouts(summary: Summary): SittingBoutsResult {
    val profiles = sortedValidProfiles(summary)
    val wakingLookup = WakingWindowLookup(summary)
    val daily = ArrayList<DailySittingSummary>(profiles.size)
    var latestStrip: List<WakingBinState> = emptyList()
    var latestWake: Double? = null
    var latestBed: Double? = null

    for (p in profiles) {
        val (wakeH, bedH) = wakingLookup.resolve(p.dateStr)
        val n = p.bins.size
        val bucketH = 24.0 / n.toDouble()
        val wakingBins = ArrayList<WakingBinState>()

        for (i in 0 until n) {
            val met = p.bins[i]
            if (!met.isFinite() || met < 0.0) continue
            val midH = (i + 0.5) * bucketH
            if (midH >= wakeH && midH <= bedH) {
                wakingBins.add(WakingBinState(hour = midH, isSedentary = met < 1.5))
            }
        }
        if (wakingBins.isEmpty()) continue

        var sedBins = 0
        var runBins = 0
        var longestMin = 0.0
        var bouts30 = 0
        var bouts60 = 0
        var breaks = 0

        fun finishRun() {
            if (runBins > 0) {
                val dur = runBins * p.bucketMin
                if (dur > longestMin) longestMin = dur
                if (dur >= 30.0 - 1e-6) bouts30++
                if (dur >= 60.0 - 1e-6) bouts60++
                runBins = 0
            }
        }

        for (idx in wakingBins.indices) {
            val sed = wakingBins[idx].isSedentary
            if (sed) {
                sedBins++
                runBins++
            } else {
                if (runBins > 0) {
                    breaks++
                    finishRun()
                }
            }
        }
        finishRun()

        val totalWakingMin = wakingBins.size * p.bucketMin
        val totalSedMin = sedBins * p.bucketMin
        daily.add(
            DailySittingSummary(
                date = p.date,
                wakingSedentaryMin = totalSedMin,
                wakingTotalMin = totalWakingMin,
                sedentaryPct = if (totalWakingMin > 0.0) (totalSedMin / totalWakingMin) * 100.0 else 0.0,
                longestBoutMin = longestMin,
                bouts30Plus = bouts30,
                bouts60Plus = bouts60,
                sedentaryBreaks = breaks,
            )
        )
        latestStrip = wakingBins
        latestWake = wakeH
        latestBed = bedH
    }

    val gate = CardState.gate("day with MET profile", daily.size, 1)
    if (daily.isEmpty()) {
        return SittingBoutsResult(
            state = gate,
            observedDays = 0,
            latest = null,
            avg7dLongestBoutMin = null,
            avg7dSedentaryMin = null,
            avg7dBreaks = null,
            avg7dDays = 0,
            latestWakingStrip = emptyList(),
            latestWakeHour = null,
            latestBedHour = null,
            recentDays = emptyList(),
        )
    }

    val latest = daily.last()
    val cutoff7 = latest.date.minusDays(6)
    val win7 = daily.filter { !it.date.isBefore(cutoff7) }
    val n7 = win7.size.toDouble()

    return SittingBoutsResult(
        state = gate,
        observedDays = daily.size,
        latest = latest,
        avg7dLongestBoutMin = if (win7.isNotEmpty()) win7.sumOf { it.longestBoutMin } / n7 else null,
        avg7dSedentaryMin = if (win7.isNotEmpty()) win7.sumOf { it.wakingSedentaryMin } / n7 else null,
        avg7dBreaks = if (win7.isNotEmpty()) win7.sumOf { it.sedentaryBreaks } / n7 else null,
        avg7dDays = win7.size,
        latestWakingStrip = latestStrip,
        latestWakeHour = latestWake,
        latestBedHour = latestBed,
        recentDays = daily.takeLast(14),
    )
}

// ── 12. Active Waking Hours (Move >= 1.5 MET, Brisk >= 3.0 MET) ──────────────────────────────

data class DailyActiveHoursPoint(
    val date: LocalDate,
    val moveHours: Int,   // distinct waking hours with >= 1 bin >= 1.5 MET
    val briskHours: Int,  // distinct waking hours with >= 1 bin >= 3.0 MET
    val wakingHours: Int, // total distinct waking hours observed
)

data class ActiveHoursResult(
    val state: CardState,
    val observedDays: Int,
    val targetMoveHours: Int,
    val latest: DailyActiveHoursPoint?,
    val avg7dMoveHours: Double?,
    val avg7dBriskHours: Double?,
    val avg7dDays: Int,
    val targetHitDays7d: Int,
    val recentDays: List<DailyActiveHoursPoint>,
)

fun computeActiveHours(summary: Summary): ActiveHoursResult {
    val profiles = sortedValidProfiles(summary)
    val wakingLookup = WakingWindowLookup(summary)
    val daily = ArrayList<DailyActiveHoursPoint>(profiles.size)

    for (p in profiles) {
        val (wakeH, bedH) = wakingLookup.resolve(p.dateStr)
        val n = p.bins.size
        val bucketH = 24.0 / n.toDouble()
        val hourMaxMet = HashMap<Int, Double>()

        for (i in 0 until n) {
            val met = p.bins[i]
            if (!met.isFinite() || met < 0.0) continue
            val midH = (i + 0.5) * bucketH
            if (midH >= wakeH && midH <= bedH) {
                val h = floor(midH).toInt().coerceIn(0, 23)
                val prev = hourMaxMet[h]
                if (prev == null || met > prev) hourMaxMet[h] = met
            }
        }
        if (hourMaxMet.isEmpty()) continue

        val moveH = hourMaxMet.values.count { it >= 1.5 }
        val briskH = hourMaxMet.values.count { it >= 3.0 }
        daily.add(
            DailyActiveHoursPoint(
                date = p.date,
                moveHours = moveH,
                briskHours = briskH,
                wakingHours = hourMaxMet.size,
            )
        )
    }

    val gate = CardState.gate("day with MET profile", daily.size, 1)
    if (daily.isEmpty()) {
        return ActiveHoursResult(
            state = gate,
            observedDays = 0,
            targetMoveHours = ACTIVE_HOURS_TARGET,
            latest = null,
            avg7dMoveHours = null,
            avg7dBriskHours = null,
            avg7dDays = 0,
            targetHitDays7d = 0,
            recentDays = emptyList(),
        )
    }

    val latest = daily.last()
    val cutoff7 = latest.date.minusDays(6)
    val win7 = daily.filter { !it.date.isBefore(cutoff7) }
    val n7 = win7.size.toDouble()

    return ActiveHoursResult(
        state = gate,
        observedDays = daily.size,
        targetMoveHours = ACTIVE_HOURS_TARGET,
        latest = latest,
        avg7dMoveHours = if (win7.isNotEmpty()) win7.sumOf { it.moveHours } / n7 else null,
        avg7dBriskHours = if (win7.isNotEmpty()) win7.sumOf { it.briskHours } / n7 else null,
        avg7dDays = win7.size,
        targetHitDays7d = win7.count { it.moveHours >= ACTIVE_HOURS_TARGET },
        recentDays = daily.takeLast(14),
    )
}

// ── 13. Detected Workouts & Weekly Exercise Volume ───────────────────────────────────────────

data class WorkoutTypeMix(
    val label: String,
    val sessions: Int,
    val totalMinutes: Int,
    val sharePct: Double,
)

data class DetectedWorkoutsResult(
    val state: CardState,
    val totalSessions: Int,
    val totalMinutes: Int,
    val weeklySessions: Int,
    val weeklyMinutes: Int,
    val avgDurationMin: Double?,
    val longestSessionMin: Int?,
    val latestDay: LocalDate?,
    val typeMix: List<WorkoutTypeMix>,
    val recentSessions: List<WorkoutSession>,
)

fun computeDetectedWorkouts(summary: Summary): DetectedWorkoutsResult {
    data class ValidWorkout(val date: LocalDate, val session: WorkoutSession)

    val valid = summary.workouts.mapNotNull { w ->
        if (!w.isWorkout.isFinite() || w.isWorkout < 0.5) return@mapNotNull null
        if (w.durationMin <= 0 || w.label.isBlank()) return@mapNotNull null
        val date = parseStoredLocalDay(w.dayLabel) ?: return@mapNotNull null
        ValidWorkout(date, w)
    }.sortedWith(compareBy<ValidWorkout> { it.date }.thenBy { it.session.start })

    val gate = CardState.gate("detected workout", valid.size, 1)
    if (valid.isEmpty()) {
        return DetectedWorkoutsResult(
            state = gate,
            totalSessions = 0,
            totalMinutes = 0,
            weeklySessions = 0,
            weeklyMinutes = 0,
            avgDurationMin = null,
            longestSessionMin = null,
            latestDay = null,
            typeMix = emptyList(),
            recentSessions = emptyList(),
        )
    }

    val latestDate = valid.last().date
    val cutoff7 = latestDate.minusDays(6)
    val win7 = valid.filter { !it.date.isBefore(cutoff7) }

    val totalMin = valid.sumOf { it.session.durationMin }
    val weeklyMin = win7.sumOf { it.session.durationMin }
    val avgDur = totalMin.toDouble() / valid.size.toDouble()
    val longest = valid.maxOf { it.session.durationMin }

    val grouped = LinkedHashMap<String, Pair<Int, Int>>() // normalized label -> (count, minutes)
    for (item in valid) {
        val norm = item.session.label.trim().lowercase()
        val prev = grouped[norm] ?: (0 to 0)
        grouped[norm] = (prev.first + 1) to (prev.second + item.session.durationMin)
    }
    val mix = grouped.entries
        .sortedWith(compareByDescending<Map.Entry<String, Pair<Int, Int>>> { it.value.second }.thenBy { it.key })
        .map { (label, pair) ->
            WorkoutTypeMix(
                label = label,
                sessions = pair.first,
                totalMinutes = pair.second,
                sharePct = if (totalMin > 0) (pair.second.toDouble() / totalMin.toDouble()) * 100.0 else 0.0,
            )
        }

    return DetectedWorkoutsResult(
        state = gate,
        totalSessions = valid.size,
        totalMinutes = totalMin,
        weeklySessions = win7.size,
        weeklyMinutes = weeklyMin,
        avgDurationMin = avgDur,
        longestSessionMin = longest,
        latestDay = latestDate,
        typeMix = mix,
        recentSessions = valid.takeLast(6).reversed().map { it.session },
    )
}
