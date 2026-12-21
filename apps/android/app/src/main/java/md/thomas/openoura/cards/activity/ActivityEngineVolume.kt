package md.thomas.openoura.cards.activity

import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import md.thomas.openoura.trends.parseStoredLocalDay
import java.time.LocalDate
import kotlin.math.max

/**
 * Pure JVM analytics engines for Activity Volume cards:
 * - Steps & Tudor-Locke (2004/2011) Step Tier + Paluch (2022) longevity context
 * - Distance & Stride Volume in US Imperial miles (`Units.mToMiles`)
 * - Energy Expenditure & Physical Activity Level (PAL = TEE / BMR, FAO/WHO/UNU 2004)
 * - Step Streaks & All-Time Personal Bests
 *
 * ZERO Android UI imports. Never imputes missing days as zero, and never fabricates steps
 * from MET thresholds or undecoded tag 126/127 gait feature bytes.
 */

const val TAG_REAL_STEP_FEATURE_1 = 126
const val TAG_REAL_STEP_FEATURE_2 = 127

/** Counts raw Ring 5 encoded gait packets (`real_step_event_feature_1`/`2`, tags 126/127). */
fun countRawStepFeaturePackets(ctx: CardContext): Int =
    ctx.events.count { it.tag == TAG_REAL_STEP_FEATURE_1 || it.tag == TAG_REAL_STEP_FEATURE_2 }

private const val FEET_PER_METER = 3.280839895013123
private const val STREAK_MIN_DAYS = 3
private const val SOMEWHAT_ACTIVE_STEPS = 7_500.0
private const val ACTIVE_STEPS = 10_000.0

// ── 4. Steps & Tudor-Locke Step Tier ─────────────────────────────────────────────────────────

enum class StepTier(val label: String, val rangeLabel: String) {
    SEDENTARY("Sedentary", "< 5k"),
    LOW_ACTIVE("Low Active", "5k to 7.5k"),
    SOMEWHAT_ACTIVE("Somewhat Active", "7.5k to 10k"),
    ACTIVE("Active", "10k to 12.5k"),
    HIGHLY_ACTIVE("Highly Active", "12.5k+"),
}

fun classifyStepTier(steps: Double): StepTier = when {
    steps < 5_000.0 -> StepTier.SEDENTARY
    steps < 7_500.0 -> StepTier.LOW_ACTIVE
    steps < 10_000.0 -> StepTier.SOMEWHAT_ACTIVE
    steps < 12_500.0 -> StepTier.ACTIVE
    else -> StepTier.HIGHLY_ACTIVE
}

data class DailyStepsPoint(
    val date: LocalDate,
    val steps: Double,
    val tier: StepTier,
)

data class StepsTierResult(
    val state: CardState,
    val observedDays: Int,
    val latestDay: LocalDate?,
    val latestSteps: Double?,
    val latestTier: StepTier?,
    val avg7d: Double?,
    val avg7dDays: Int,
    val avg30d: Double?,
    val avg30dDays: Int,
    val deltaVs7dPct: Double?,
    val paluchTargetLow: Int,
    val paluchTargetHigh: Int,
    val recentDays: List<DailyStepsPoint>, // up to 14 latest observed days
)

fun computeStepsAndTier(
    summary: Summary,
    rawStepPacketCount: Int = 0,
): StepsTierResult {
    val age = summary.profile?.age?.takeIf { it.isFinite() && it > 0.0 }
    val paluchLow = if (age != null && age >= 60.0) 6_000 else 8_000
    val paluchHigh = if (age != null && age >= 60.0) 8_000 else 10_000

    val valid = summary.activityDaily.entries
        .mapNotNull { (rawDay, stat) ->
            val date = parseStoredLocalDay(rawDay) ?: return@mapNotNull null
            val steps = stat.steps?.takeIf { it.isFinite() && it >= 0.0 } ?: return@mapNotNull null
            DailyStepsPoint(date = date, steps = steps, tier = classifyStepTier(steps))
        }
        .sortedBy { it.date }

    val missingWhat = when {
        rawStepPacketCount > 0 ->
            "verified step day ($rawStepPacketCount raw tag 126/127 gait packets stored; verified step decoding is not enabled yet)"
        summary.activityDaily.isNotEmpty() ->
            "verified step day (ring tags 126/127 store encoded gait packets; verified step decoding is not enabled yet)"
        else -> "day with verified step data"
    }
    val gate = CardState.gate(missingWhat, valid.size, 1)
    if (valid.isEmpty()) {
        return StepsTierResult(
            state = gate,
            observedDays = 0,
            latestDay = null,
            latestSteps = null,
            latestTier = null,
            avg7d = null,
            avg7dDays = 0,
            avg30d = null,
            avg30dDays = 0,
            deltaVs7dPct = null,
            paluchTargetLow = paluchLow,
            paluchTargetHigh = paluchHigh,
            recentDays = emptyList(),
        )
    }

    val latest = valid.last()
    val cutoff7 = latest.date.minusDays(6)
    val cutoff30 = latest.date.minusDays(29)

    val win7 = valid.filter { !it.date.isBefore(cutoff7) }
    val win30 = valid.filter { !it.date.isBefore(cutoff30) }

    val avg7 = if (win7.isNotEmpty()) win7.sumOf { it.steps } / win7.size.toDouble() else null
    val avg30 = if (win30.isNotEmpty()) win30.sumOf { it.steps } / win30.size.toDouble() else null
    val deltaPct = if (avg7 != null && avg7 > 0.0) {
        ((latest.steps - avg7) / avg7) * 100.0
    } else {
        null
    }

    return StepsTierResult(
        state = gate,
        observedDays = valid.size,
        latestDay = latest.date,
        latestSteps = latest.steps,
        latestTier = latest.tier,
        avg7d = avg7,
        avg7dDays = win7.size,
        avg30d = avg30,
        avg30dDays = win30.size,
        deltaVs7dPct = deltaPct,
        paluchTargetLow = paluchLow,
        paluchTargetHigh = paluchHigh,
        recentDays = valid.takeLast(14),
    )
}

// ── 5. Distance & Stride Volume in US Imperial Miles ─────────────────────────────────────────

data class DailyDistancePoint(
    val date: LocalDate,
    val miles: Double,
    val meters: Double,
    val strideFeet: Double?,
)

data class DistanceMilesResult(
    val state: CardState,
    val observedDays: Int,
    val latestDay: LocalDate?,
    val latestMiles: Double?,
    val rolling7dMiles: Double,
    val rolling7dDays: Int,
    val avg7dMilesPerDay: Double?,
    val rolling30dMiles: Double,
    val rolling30dDays: Int,
    val avgStrideFeet: Double?,
    val recentDays: List<DailyDistancePoint>,
)

fun computeDistanceMiles(
    summary: Summary,
    rawStepPacketCount: Int = 0,
): DistanceMilesResult {
    val valid = summary.activityDaily.entries
        .mapNotNull { (rawDay, stat) ->
            val date = parseStoredLocalDay(rawDay) ?: return@mapNotNull null
            val meters = stat.distanceM?.takeIf { it.isFinite() && it >= 0.0 } ?: return@mapNotNull null
            val steps = stat.steps?.takeIf { it.isFinite() && it > 0.0 }
            val strideFt = if (steps != null && meters > 0.0) {
                ((meters / steps) * FEET_PER_METER).takeIf { it in 0.5..8.0 }
            } else {
                null
            }
            DailyDistancePoint(
                date = date,
                miles = Units.mToMiles(meters),
                meters = meters,
                strideFeet = strideFt,
            )
        }
        .sortedBy { it.date }

    val missingWhat = when {
        rawStepPacketCount > 0 ->
            "verified distance day ($rawStepPacketCount raw tag 126/127 gait packets stored; verified step decoding is not enabled yet)"
        summary.activityDaily.isNotEmpty() ->
            "verified distance day (miles depend on verified step decoding from ring tags 126/127)"
        else -> "day with distance data"
    }
    val gate = CardState.gate(missingWhat, valid.size, 1)
    if (valid.isEmpty()) {
        return DistanceMilesResult(
            state = gate,
            observedDays = 0,
            latestDay = null,
            latestMiles = null,
            rolling7dMiles = 0.0,
            rolling7dDays = 0,
            avg7dMilesPerDay = null,
            rolling30dMiles = 0.0,
            rolling30dDays = 0,
            avgStrideFeet = null,
            recentDays = emptyList(),
        )
    }

    val latest = valid.last()
    val cutoff7 = latest.date.minusDays(6)
    val cutoff30 = latest.date.minusDays(29)
    val win7 = valid.filter { !it.date.isBefore(cutoff7) }
    val win30 = valid.filter { !it.date.isBefore(cutoff30) }

    val sum7 = win7.sumOf { it.miles }
    val sum30 = win30.sumOf { it.miles }
    val avg7 = if (win7.isNotEmpty()) sum7 / win7.size.toDouble() else null
    val strides = win7.mapNotNull { it.strideFeet }
    val avgStride = if (strides.isNotEmpty()) strides.sum() / strides.size.toDouble() else null

    return DistanceMilesResult(
        state = gate,
        observedDays = valid.size,
        latestDay = latest.date,
        latestMiles = latest.miles,
        rolling7dMiles = sum7,
        rolling7dDays = win7.size,
        avg7dMilesPerDay = avg7,
        rolling30dMiles = sum30,
        rolling30dDays = win30.size,
        avgStrideFeet = avgStride,
        recentDays = valid.takeLast(14),
    )
}

// ── 6. Energy Expenditure: Active vs Resting Calories & PAL (FAO/WHO/UNU 2004) ──────────────

enum class PalBand(val label: String, val rangeLabel: String) {
    VERY_LOW("Very Low", "< 1.40"),
    SEDENTARY_LIGHT("Sedentary / Light", "1.40 to 1.69"),
    MODERATELY_ACTIVE("Moderately Active", "1.70 to 1.99"),
    VIGOROUSLY_ACTIVE("Vigorously Active", "2.00 to 2.40"),
    EXTREME("Extreme Output", "> 2.40"),
}

fun classifyPalBand(pal: Double): PalBand = when {
    pal < 1.40 -> PalBand.VERY_LOW
    pal < 1.70 -> PalBand.SEDENTARY_LIGHT
    pal < 2.00 -> PalBand.MODERATELY_ACTIVE
    pal <= 2.40 -> PalBand.VIGOROUSLY_ACTIVE
    else -> PalBand.EXTREME
}

data class DailyEnergyPoint(
    val date: LocalDate,
    val activeCal: Double,
    val restingCal: Double,
    val totalCal: Double,
    val pal: Double,
    val activeSharePct: Double,
)

data class EnergyPalResult(
    val state: CardState,
    val observedDays: Int,
    val latestDay: LocalDate?,
    val latestActiveCal: Double?,
    val latestRestingCal: Double?,
    val latestTotalCal: Double?,
    val latestPal: Double?,
    val latestBand: PalBand?,
    val latestActiveSharePct: Double?,
    val avg7dPal: Double?,
    val avg7dActiveCal: Double?,
    val avg7dTotalCal: Double?,
    val avg7dDays: Int,
    val recentDays: List<DailyEnergyPoint>,
)

fun computeEnergyPal(summary: Summary): EnergyPalResult {
    val valid = summary.activityDaily.entries
        .mapNotNull { (rawDay, stat) ->
            val date = parseStoredLocalDay(rawDay) ?: return@mapNotNull null
            val active = stat.activeKcal?.takeIf { it.isFinite() && it >= 0.0 } ?: return@mapNotNull null
            val total = stat.totalKcal?.takeIf { it.isFinite() && it > 0.0 } ?: return@mapNotNull null
            val resting = total - active
            if (resting <= 0.0) return@mapNotNull null
            val pal = total / resting
            if (!pal.isFinite() || pal < 1.0 || pal > 6.0) return@mapNotNull null
            val activeShare = (active / total) * 100.0
            DailyEnergyPoint(
                date = date,
                activeCal = active,
                restingCal = resting,
                totalCal = total,
                pal = pal,
                activeSharePct = activeShare,
            )
        }
        .sortedBy { it.date }

    val gate = CardState.gate("day with calorie totals", valid.size, 1)
    if (valid.isEmpty()) {
        return EnergyPalResult(
            state = gate,
            observedDays = 0,
            latestDay = null,
            latestActiveCal = null,
            latestRestingCal = null,
            latestTotalCal = null,
            latestPal = null,
            latestBand = null,
            latestActiveSharePct = null,
            avg7dPal = null,
            avg7dActiveCal = null,
            avg7dTotalCal = null,
            avg7dDays = 0,
            recentDays = emptyList(),
        )
    }

    val latest = valid.last()
    val cutoff7 = latest.date.minusDays(6)
    val win7 = valid.filter { !it.date.isBefore(cutoff7) }
    val avg7Pal = if (win7.isNotEmpty()) win7.sumOf { it.pal } / win7.size.toDouble() else null
    val avg7Active = if (win7.isNotEmpty()) win7.sumOf { it.activeCal } / win7.size.toDouble() else null
    val avg7Total = if (win7.isNotEmpty()) win7.sumOf { it.totalCal } / win7.size.toDouble() else null

    return EnergyPalResult(
        state = gate,
        observedDays = valid.size,
        latestDay = latest.date,
        latestActiveCal = latest.activeCal,
        latestRestingCal = latest.restingCal,
        latestTotalCal = latest.totalCal,
        latestPal = latest.pal,
        latestBand = classifyPalBand(latest.pal),
        latestActiveSharePct = latest.activeSharePct,
        avg7dPal = avg7Pal,
        avg7dActiveCal = avg7Active,
        avg7dTotalCal = avg7Total,
        avg7dDays = win7.size,
        recentDays = valid.takeLast(14),
    )
}

// ── 7. Step Streaks & All-Time Personal Bests ────────────────────────────────────────────────

enum class StreakDayStatus {
    MISSING,
    BELOW_7500,
    HIT_7500,
    HIT_10000,
}

data class StreakCalendarCell(
    val date: LocalDate,
    val status: StreakDayStatus,
    val steps: Double?,
)

data class PersonalBest(
    val date: LocalDate,
    val value: Double,
)

data class StreaksAndBestsResult(
    val state: CardState,
    val observedDays: Int,
    val currentStreak7500: Int,
    val longestStreak7500: Int,
    val currentStreak10000: Int,
    val longestStreak10000: Int,
    val hitRate7500Pct: Double?,
    val bestSteps: PersonalBest?,
    val bestMiles: PersonalBest?,
    val bestActiveCal: PersonalBest?,
    val calendarStrip: List<StreakCalendarCell>, // last 14 calendar days ending at latest recorded day
    val observedStepDays: Int = 0,
)

fun computeStreaksAndBests(summary: Summary): StreaksAndBestsResult {
    data class ValidActivityDay(
        val date: LocalDate,
        val steps: Double?,
        val miles: Double?,
        val activeCal: Double?,
    )

    val valid = summary.activityDaily.entries
        .mapNotNull { (rawDay, stat) ->
            val date = parseStoredLocalDay(rawDay) ?: return@mapNotNull null
            val steps = stat.steps?.takeIf { it.isFinite() && it >= 0.0 }
            val miles = stat.distanceM?.takeIf { it.isFinite() && it >= 0.0 }?.let(Units::mToMiles)
            val activeCal = stat.activeKcal?.takeIf { it.isFinite() && it >= 0.0 }
            if (steps == null && miles == null && activeCal == null) return@mapNotNull null
            ValidActivityDay(date, steps, miles, activeCal)
        }
        .sortedBy { it.date }

    val gate = CardState.gate("days of activity history", valid.size, STREAK_MIN_DAYS)
    if (valid.isEmpty()) {
        return StreaksAndBestsResult(
            state = gate,
            observedDays = 0,
            currentStreak7500 = 0,
            longestStreak7500 = 0,
            currentStreak10000 = 0,
            longestStreak10000 = 0,
            hitRate7500Pct = null,
            bestSteps = null,
            bestMiles = null,
            bestActiveCal = null,
            calendarStrip = emptyList(),
        )
    }

    val stepsByDate = HashMap<LocalDate, Double>()
    for (d in valid) {
        if (d.steps != null) stepsByDate[d.date] = d.steps
    }

    val (cur7500, max7500) = computeThresholdStreaks(stepsByDate, SOMEWHAT_ACTIVE_STEPS, valid.last().date)
    val (cur10000, max10000) = computeThresholdStreaks(stepsByDate, ACTIVE_STEPS, valid.last().date)

    val hitRate7500 = if (stepsByDate.isNotEmpty()) {
        val hits = stepsByDate.values.count { it >= SOMEWHAT_ACTIVE_STEPS }
        (hits.toDouble() / stepsByDate.size.toDouble()) * 100.0
    } else {
        null
    }

    val bestSteps = valid.filter { it.steps != null }
        .maxWithOrNull(compareBy<ValidActivityDay> { it.steps!! }.thenBy { it.date })
        ?.let { PersonalBest(it.date, it.steps!!) }

    val bestMiles = valid.filter { it.miles != null }
        .maxWithOrNull(compareBy<ValidActivityDay> { it.miles!! }.thenBy { it.date })
        ?.let { PersonalBest(it.date, it.miles!!) }

    val bestCal = valid.filter { it.activeCal != null }
        .maxWithOrNull(compareBy<ValidActivityDay> { it.activeCal!! }.thenBy { it.date })
        ?.let { PersonalBest(it.date, it.activeCal!!) }

    val latestDate = valid.last().date
    val strip = (13 downTo 0).map { offset ->
        val d = latestDate.minusDays(offset.toLong())
        val s = stepsByDate[d]
        val status = when {
            s == null -> StreakDayStatus.MISSING
            s >= ACTIVE_STEPS -> StreakDayStatus.HIT_10000
            s >= SOMEWHAT_ACTIVE_STEPS -> StreakDayStatus.HIT_7500
            else -> StreakDayStatus.BELOW_7500
        }
        StreakCalendarCell(date = d, status = status, steps = s)
    }

    return StreaksAndBestsResult(
        state = gate,
        observedDays = valid.size,
        currentStreak7500 = cur7500,
        longestStreak7500 = max7500,
        currentStreak10000 = cur10000,
        longestStreak10000 = max10000,
        hitRate7500Pct = hitRate7500,
        bestSteps = bestSteps,
        bestMiles = bestMiles,
        bestActiveCal = bestCal,
        calendarStrip = strip,
        observedStepDays = stepsByDate.size,
    )
}

private fun computeThresholdStreaks(
    stepsByDate: Map<LocalDate, Double>,
    threshold: Double,
    anchorDate: LocalDate,
): Pair<Int, Int> {
    if (stepsByDate.isEmpty()) return 0 to 0
    val hitDates = stepsByDate.entries
        .filter { it.value >= threshold }
        .map { it.key }
        .sorted()

    if (hitDates.isEmpty()) return 0 to 0

    var longest = 1
    var run = 1
    for (i in 1 until hitDates.size) {
        if (hitDates[i] == hitDates[i - 1].plusDays(1)) {
            run++
            longest = max(longest, run)
        } else {
            run = 1
        }
    }

    var current = 0
    var cursor = anchorDate
    while (true) {
        val steps = stepsByDate[cursor]
        if (steps != null && steps >= threshold) {
            current++
            cursor = cursor.minusDays(1)
        } else {
            break
        }
    }

    return current to longest
}
