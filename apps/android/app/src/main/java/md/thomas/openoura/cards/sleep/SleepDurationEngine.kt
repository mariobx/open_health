package md.thomas.openoura.cards.sleep

import md.thomas.openoura.aggregations.formatClockHour
import md.thomas.openoura.aggregations.parseClockHour
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Sleep
import md.thomas.openoura.data.SleepDebtDay
import md.thomas.openoura.data.SleepDebtSummary
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.stagedSleepDebt
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.TreeMap
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// ── Shared pure-JVM Sleep helpers & Section 1 (Duration) engines ────────────────────────────
// Zero Android or Compose imports so every engine runs deterministically under plain JVM tests.

internal const val MAIN_SLEEP_MIN_HOURS = 3.0
internal const val MIN_VALID_SESSION_MIN = 10.0
internal const val MAX_VALID_SESSION_MIN = 1440.0

/** Resolved clinical sleep metrics for a night (prefers Rust `NightRow.metrics`, falls back to smoothed stages). */
internal data class ResolvedNightMetrics(
    val asleepMin: Double?,
    val solMin: Double?,
    val remLatencyMin: Double?,
    val wasoMin: Double?,
    val awakenings: Int?,
    val cycles: Int?,
    val fragIndex: Double?,
    val deepFirstHalfPct: Double?,
    val remFirstHalfPct: Double?,
    val longAwakenings5m: Int?,
    val fromRustMetrics: Boolean,
)

internal data class DatedNightSession(
    val wakeDate: LocalDate,
    val wakeYmd: String,
    val night: NightRow,
    val durationMin: Double,
    val isAsleepMeasured: Boolean,
    val inBedMin: Double?,
    val startHour: Double?,
)

internal fun parseIsoDay(raw: String?): LocalDate? {
    val trimmed = raw?.trim()
    if (trimmed.isNullOrEmpty()) return null
    return try {
        LocalDate.parse(trimmed)
    } catch (_: DateTimeParseException) {
        null
    }
}

internal fun resolveWakeDate(summary: Summary, night: NightRow): LocalDate? {
    val raw = summary.wakeYmd(night) ?: night.ymd
    return parseIsoDay(raw)
}

internal fun resolveNightMetrics(night: NightRow): ResolvedNightMetrics? {
    val rust = night.metrics
    val validStages = night.stages?.takeIf { it.size > 1 && it.all { c -> c in 1..4 } }
    val inBedS = night.inBedH?.takeIf { it.isFinite() && it > 0.0 && it <= 24.0 }?.times(3600.0)
    val smoothed = if (validStages != null && inBedS != null) Sleep.smooth(validStages, 5) else null
    val fallback = if (smoothed != null && inBedS != null) Sleep.metrics(smoothed, inBedS) else null

    if (rust == null && fallback == null) return null

    val longAwak5m = if (smoothed != null && inBedS != null) {
        countLongAwakenings(smoothed, inBedS, minMinutes = 5.0)
    } else {
        null
    }

    val asleep = rust?.asleepMin?.takeIf { it.isFinite() && it > 0.0 && it <= MAX_VALID_SESSION_MIN }
        ?: fallback?.asleepMin?.takeIf { it.isFinite() && it > 0.0 && it <= MAX_VALID_SESSION_MIN }
    val sol = rust?.solMin?.takeIf { it.isFinite() && it in 0.0..720.0 }
        ?: fallback?.solMin?.takeIf { it.isFinite() && it in 0.0..720.0 }
    val remLat = rust?.remLatencyMin?.takeIf { it.isFinite() && it in 0.0..720.0 }
        ?: fallback?.remLatencyMin?.takeIf { it.isFinite() && it in 0.0..720.0 }
    val waso = rust?.wasoMin?.takeIf { it.isFinite() && it in 0.0..720.0 }
        ?: fallback?.wasoMin?.takeIf { it.isFinite() && it in 0.0..720.0 }
    val awak = rust?.awakenings?.takeIf { it >= 0 } ?: fallback?.awakenings?.takeIf { it >= 0 }
    val cyc = rust?.cycles?.takeIf { it >= 0 } ?: fallback?.cycles?.takeIf { it >= 0 }
    val frag = rust?.fragIndex?.takeIf { it.isFinite() && it >= 0.0 }
        ?: fallback?.fragIndex?.takeIf { it.isFinite() && it >= 0.0 }
    val deepFirst = rust?.deepFirstHalfPct?.takeIf { it.isFinite() && it in 0.0..100.0 }
        ?: fallback?.deepFirstHalfPct?.takeIf { it.isFinite() && it in 0.0..100.0 }
    val remFirst = rust?.remFirstHalfPct?.takeIf { it.isFinite() && it in 0.0..100.0 }
        ?: fallback?.remFirstHalfPct?.takeIf { it.isFinite() && it in 0.0..100.0 }

    return ResolvedNightMetrics(
        asleepMin = asleep,
        solMin = sol,
        remLatencyMin = remLat,
        wasoMin = waso,
        awakenings = awak,
        cycles = cyc,
        fragIndex = frag,
        deepFirstHalfPct = deepFirst,
        remFirstHalfPct = remFirst,
        longAwakenings5m = longAwak5m,
        fromRustMetrics = rust != null,
    )
}

/** Counts discrete wake runs >= [minMinutes] inside the sleep span (onset..finalSleep). */
internal fun countLongAwakenings(stages: List<Int>, inBedS: Double, minMinutes: Double): Int? {
    val n = stages.size
    if (n < 2 || inBedS <= 0.0) return null
    val epochMin = inBedS / 60.0 / n
    if (epochMin <= 0.0) return null
    val onset = stages.indexOfFirst { it in 1..3 }
    val finalSleep = stages.indexOfLast { it in 1..3 }
    if (onset < 0 || finalSleep < onset) return null
    val span = stages.subList(onset, finalSleep + 1)
    val minEpochs = max(1, ceil(minMinutes / epochMin).toInt())
    var count = 0
    var run = 0
    for (c in span) {
        if (c == 4) {
            run++
        } else {
            if (run >= minEpochs) count++
            run = 0
        }
    }
    if (run >= minEpochs) count++
    return count
}

/** Resolves effective duration in minutes (asleep if available, else in-bed) and whether it is asleep time. */
internal fun resolveDurationMin(night: NightRow): Pair<Double, Boolean>? {
    val metrics = resolveNightMetrics(night)
    val asleepFromMetrics = metrics?.asleepMin
    if (asleepFromMetrics != null && asleepFromMetrics >= MIN_VALID_SESSION_MIN) {
        return asleepFromMetrics to true
    }
    val inBedMin = night.inBedH?.takeIf { it.isFinite() && it > 0.0 && it <= 24.0 }?.times(60.0)
        ?: return null
    val eff = night.efficiency?.takeIf { it.isFinite() && it in 1.0..100.0 }
    if (eff != null) {
        val asleepFromEff = inBedMin * eff / 100.0
        if (asleepFromEff >= MIN_VALID_SESSION_MIN) {
            return asleepFromEff to true
        }
    }
    return if (inBedMin >= MIN_VALID_SESSION_MIN) inBedMin to false else null
}

/** Extracts all valid dated sleep sessions sorted chronologically by wake date, deduplicating exact re-sync duplicates. */
internal fun extractValidSessions(summary: Summary): List<DatedNightSession> {
    val deduped = LinkedHashMap<String, DatedNightSession>()
    var untimedCounter = 0
    for (night in summary.nights) {
        val wakeDate = resolveWakeDate(summary, night) ?: continue
        val (durMin, isAsleep) = resolveDurationMin(night) ?: continue
        val inBedMin = night.inBedH?.takeIf { it.isFinite() && it > 0.0 && it <= 24.0 }?.times(60.0)
        val candidate = DatedNightSession(
            wakeDate = wakeDate,
            wakeYmd = wakeDate.toString(),
            night = night,
            durationMin = durMin,
            isAsleepMeasured = isAsleep,
            inBedMin = inBedMin,
            startHour = parseClockHour(night.start),
        )
        val startClean = night.start?.trim()?.takeIf { it.isNotEmpty() }
        val endClean = night.end?.trim()?.takeIf { it.isNotEmpty() }
        val dsStart = night.startDs?.takeIf { it > 0L }
        val dsEnd = night.endDs?.takeIf { it > 0L }
        val key = when {
            dsStart != null && dsEnd != null -> "ds:$wakeDate:$dsStart:$dsEnd"
            startClean != null && endClean != null -> "hm:$wakeDate:$startClean:$endClean"
            else -> "raw:$wakeDate:${untimedCounter++}"
        }
        val prev = deduped[key]
        val candRank = (if (candidate.isAsleepMeasured) 10_000.0 else 0.0) + (candidate.inBedMin ?: candidate.durationMin)
        val prevRank = prev?.let { (if (it.isAsleepMeasured) 10_000.0 else 0.0) + (it.inBedMin ?: it.durationMin) } ?: -1.0
        if (prev == null || candRank > prevRank) {
            deduped[key] = candidate
        }
    }
    val sorted = ArrayList(deduped.values)
    sorted.sortWith(compareBy<DatedNightSession>({ it.wakeDate }, { -(it.inBedMin ?: it.durationMin) }))

    // Collapse progressive/overlapping windows on the same wakeDate (e.g. 01:17-06:01,
    // 01:17-07:48, 01:17-11:12) while preserving distinct non-overlapping daytime naps.
    val out = ArrayList<DatedNightSession>(sorted.size)
    val acceptedIntervalsByDay = HashMap<LocalDate, ArrayList<Pair<Double, Double>>>()
    for (cand in sorted) {
        val spanMin = (cand.inBedMin ?: cand.durationMin).coerceAtLeast(1.0)
        val interval: Pair<Double, Double>? = cand.night.startDs?.let { sDs ->
            val eDs = cand.night.endDs
            if (sDs > 0L && eDs != null && eDs > sDs) {
                (sDs / 600.0) to (eDs / 600.0)
            } else {
                null
            }
        } ?: cand.startHour?.let { sh ->
            // Anchor evening bedtimes (>= 18:00) prior to midnight on the wake date's timeline.
            val startMin = (if (sh >= 18.0) sh - 24.0 else sh) * 60.0
            startMin to (startMin + spanMin)
        }
        val dayIntervals = acceptedIntervalsByDay.getOrPut(cand.wakeDate) { ArrayList() }
        val overlapsExisting = interval != null && dayIntervals.any { (a0, a1) ->
            val overlap = min(a1, interval.second) - max(a0, interval.first)
            overlap >= 15.0
        }
        if (!overlapsExisting) {
            if (interval != null) dayIntervals.add(interval)
            out.add(cand)
        }
    }
    return out
}

/** Selects the single longest sleep session per wake date (chronological). */
internal fun primaryNightsChronological(summary: Summary): TreeMap<LocalDate, NightRow> {
    val best = TreeMap<LocalDate, Pair<Double, NightRow>>()
    for (night in summary.nights) {
        val wakeDate = resolveWakeDate(summary, night) ?: continue
        val metricDur = night.inBedH?.takeIf { it.isFinite() && it > 0.0 && it <= 24.0 }?.times(60.0)
            ?: night.metrics?.asleepMin?.takeIf { it.isFinite() && it > 0.0 && it <= MAX_VALID_SESSION_MIN }
            ?: continue
        val prev = best[wakeDate]
        if (prev == null || metricDur > prev.first) {
            best[wakeDate] = metricDur to night
        }
    }
    val out = TreeMap<LocalDate, NightRow>()
    for ((day, pair) in best) out[day] = pair.second
    return out
}

/** Age-based NSF recommended sleep duration band in hours (Hirshkowitz 2015, Watson 2015). */
data class DurationRecommendationBand(
    val shortCutoffH: Double,
    val recommendedLowH: Double,
    val recommendedHighH: Double,
    val midpointH: Double,
    val ageLabel: String,
)

fun recommendedDurationBandForAge(age: Double?): DurationRecommendationBand {
    val a = age?.takeIf { it.isFinite() && it in 5.0..120.0 }
    return when {
        a == null -> DurationRecommendationBand(6.0, 7.0, 9.0, 8.0, "adult")
        a < 14.0 -> DurationRecommendationBand(7.0, 9.0, 11.0, 10.0, "school age")
        a < 18.0 -> DurationRecommendationBand(7.0, 8.0, 10.0, 9.0, "teen")
        a < 65.0 -> DurationRecommendationBand(6.0, 7.0, 9.0, 8.0, "adult")
        else -> DurationRecommendationBand(5.5, 7.0, 8.0, 7.5, "older adult")
    }
}

internal fun sleepMean(values: List<Double>): Double? =
    if (values.isEmpty()) null else values.sum() / values.size.toDouble()

internal fun sleepMedian(values: List<Double>): Double? {
    if (values.isEmpty()) return null
    val s = values.sorted()
    val m = s.size / 2
    return if (s.size % 2 == 0) (s[m - 1] + s[m]) / 2.0 else s[m]
}

internal fun sleepQuantile(sorted: List<Double>, p: Double): Double? {
    if (sorted.isEmpty()) return null
    if (sorted.size == 1) return sorted[0]
    val idx = p.coerceIn(0.0, 1.0) * (sorted.size - 1)
    val lo = floor(idx).toInt().coerceIn(0, sorted.size - 1)
    val hi = min(lo + 1, sorted.size - 1)
    return sorted[lo] + (idx - lo) * (sorted[hi] - sorted[lo])
}

internal fun sleepSampleSd(values: List<Double>): Double? {
    if (values.size < 2) return null
    val m = sleepMean(values) ?: return null
    var sq = 0.0
    for (v in values) {
        val d = v - m
        sq += d * d
    }
    return sqrt(sq / (values.size - 1)).takeIf { it.isFinite() }
}

// ── Card 1: Sleep Duration vs Personal Need (Watson 2015 / Hirshkowitz 2015) ────────────────

data class DailyDurationPoint(
    val date: String,
    val hours: Double,
    val gapMin: Double,
    val isAsleepMeasured: Boolean,
)

data class SleepDurationNeedResult(
    val state: CardState,
    val days: List<DailyDurationPoint>,
    val totalObservedDays: Int,
    val meanHours: Double?,
    val needHours: Double,
    val needSource: String, // "personal 90d" | "age norm"
    val band: DurationRecommendationBand,
    val meanGapMin: Double?,
    val nightsMeetingFloor: Int,
    val nightsMeetingNeed: Int,
    val basis: String, // "asleep" | "mixed" | "in bed"
    val allDays: List<DailyDurationPoint> = days,
)

fun computeSleepDurationNeed(summary: Summary): SleepDurationNeedResult {
    val sessions = extractValidSessions(summary)
    val band = recommendedDurationBandForAge(summary.profile?.age)

    val effectiveDebt = resolveEffectiveSleepDebt(summary)
    val debtNeed = effectiveDebt?.takeIf { it.valid || it.days.isNotEmpty() }
        ?.needH?.takeIf { it.isFinite() && it in 5.0..12.0 }
    val needH = debtNeed ?: band.midpointH
    val needSource = if (debtNeed != null) "personal 90d" else "age norm"

    val byDay = TreeMap<LocalDate, Pair<Double, Boolean>>() // day -> (totalMin, allAsleep)
    for (s in sessions) {
        val prev = byDay[s.wakeDate]
        if (prev == null) {
            byDay[s.wakeDate] = s.durationMin to s.isAsleepMeasured
        } else {
            val capped = min(MAX_VALID_SESSION_MIN, prev.first + s.durationMin)
            byDay[s.wakeDate] = capped to (prev.second && s.isAsleepMeasured)
        }
    }

    val allPoints = byDay.entries.map { (day, pair) ->
        val hours = pair.first / 60.0
        DailyDurationPoint(
            date = day.toString(),
            hours = hours,
            gapMin = (hours - needH) * 60.0,
            isAsleepMeasured = pair.second,
        )
    }

    val recent = allPoints.takeLast(14)
    val meanH = sleepMean(recent.map { it.hours })
    val meanGap = meanH?.let { (it - needH) * 60.0 }
    val asleepDays = recent.count { it.isAsleepMeasured }
    val basis = when {
        recent.isEmpty() -> "in bed"
        asleepDays == recent.size -> "asleep"
        asleepDays == 0 -> "in bed"
        else -> "mixed"
    }

    return SleepDurationNeedResult(
        state = CardState.gate("sleep nights", have = allPoints.size, need = 3),
        days = recent,
        totalObservedDays = allPoints.size,
        meanHours = meanH,
        needHours = needH,
        needSource = needSource,
        band = band,
        meanGapMin = meanGap,
        nightsMeetingFloor = recent.count { it.hours >= band.recommendedLowH - 1e-9 },
        nightsMeetingNeed = recent.count { it.hours >= needH - 1e-9 },
        basis = basis,
        allDays = allPoints,
    )
}

// ── Card 2: Rolling 14-Day Sleep Debt (Migrated Sleep Debt + Kitamura 2016 recovery) ────────

data class SleepDebtPoint(
    val date: String,
    val totalSleepMin: Double?,
    val sleepNeedMin: Double,
    val shortfallMin: Double?, // positive = short of need, negative = surplus
    val cumulativeDebtMin: Double?,
)

data class SleepDebtCardResult(
    val state: CardState,
    val debtMin: Double?,
    val recentShortfallMin: Double?,
    val needHours: Double?,
    val debtState: String?, // "none" | "low" | "moderate" | "high" | null
    val validDays: Int,
    val windowDays: Int,
    val recoveryDaysEstimate: Int?,
    val extraMinPerNight7d: Double?,
    val debtChangeMin: Double?,
    val days: List<SleepDebtPoint>,
)

internal fun resolveEffectiveSleepDebt(summary: Summary): SleepDebtSummary? {
    val raw = summary.sleepDebt
    if (raw != null && (raw.valid || raw.validDays > 0 || raw.days.isNotEmpty())) {
        return raw
    }
    return summary.stagedSleepDebt() ?: raw
}

fun computeSleepDebtCard(summary: Summary): SleepDebtCardResult {
    val debt = resolveEffectiveSleepDebt(summary)
    if (debt == null) {
        return SleepDebtCardResult(
            state = CardState.gate("staged sleep days", have = 0, need = 5),
            debtMin = null,
            recentShortfallMin = null,
            needHours = null,
            debtState = null,
            validDays = 0,
            windowDays = 14,
            recoveryDaysEstimate = null,
            extraMinPerNight7d = null,
            debtChangeMin = null,
            days = emptyList(),
        )
    }

    val safeValidDays = debt.validDays.coerceAtLeast(0)
    val gateHave = if (debt.valid) max(safeValidDays, 5) else min(safeValidDays, 4)
    val cardState = CardState.gate("staged sleep days", have = gateHave, need = 5)

    val fallbackNeedMin = debt.needH.takeIf { it.isFinite() && it > 0.0 }?.times(60.0) ?: 480.0
    val points = debt.days.map { d: SleepDebtDay ->
        SleepDebtPoint(
            date = d.date,
            totalSleepMin = d.totalSleepMin?.takeIf { it.isFinite() && it >= 0.0 },
            sleepNeedMin = d.sleepNeedMin.takeIf { it.isFinite() && it > 0.0 } ?: fallbackNeedMin,
            shortfallMin = d.shortfallMin?.takeIf { it.isFinite() },
            cumulativeDebtMin = d.cumulativeDebtMin?.takeIf { it.isFinite() && it >= 0.0 },
        )
    }

    if (!debt.valid) {
        return SleepDebtCardResult(
            state = cardState,
            debtMin = null,
            recentShortfallMin = null,
            needHours = debt.needH.takeIf { it.isFinite() && it > 0.0 },
            debtState = null,
            validDays = safeValidDays,
            windowDays = debt.windowDays.coerceAtLeast(1),
            recoveryDaysEstimate = null,
            extraMinPerNight7d = null,
            debtChangeMin = null,
            days = points,
        )
    }

    val cleanDebtMin = debt.debtMin.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
    val cleanRecent = debt.recentShortfallMin.takeIf { it.isFinite() } ?: 0.0
    val cleanNeedH = debt.needH.takeIf { it.isFinite() && it > 0.0 } ?: 8.0

    // Kitamura et al. (2016): ~4 days of optimal sleep required per 1 hour of accumulated sleep debt.
    val recoveryDays = if (cleanDebtMin <= 0.0) 0 else ceil((cleanDebtMin / 60.0) * 4.0).toInt()
    val extraPerNight = if (cleanDebtMin <= 0.0) 0.0 else cleanDebtMin / 7.0

    val validCum = points.mapNotNull { it.cumulativeDebtMin }
    val change = if (validCum.size >= 2) validCum.last() - validCum.first() else null

    val normalizedState = when (debt.state.lowercase()) {
        "none", "low", "moderate", "high" -> debt.state.lowercase()
        else -> when {
            cleanDebtMin >= 540.0 -> "high"
            cleanDebtMin >= 360.0 -> "moderate"
            cleanDebtMin >= 180.0 -> "low"
            else -> "none"
        }
    }

    return SleepDebtCardResult(
        state = cardState,
        debtMin = cleanDebtMin,
        recentShortfallMin = cleanRecent,
        needHours = cleanNeedH,
        debtState = normalizedState,
        validDays = safeValidDays,
        windowDays = debt.windowDays.coerceAtLeast(1),
        recoveryDaysEstimate = recoveryDays,
        extraMinPerNight7d = extraPerNight,
        debtChangeMin = change,
        days = points,
    )
}

// ── Card 3: Sleep Duration Spread & Bands (Hirshkowitz 2015) ────────────────────────────────

data class ExtremeNight(
    val date: String,
    val hours: Double,
)

data class DurationSpreadResult(
    val state: CardState,
    val nightCount: Int,
    val band: DurationRecommendationBand,
    val shortCount: Int,      // < shortCutoffH (e.g. < 6h)
    val borderlineCount: Int, // shortCutoffH ..< recommendedLowH (e.g. 6..7h)
    val targetCount: Int,     // recommendedLowH .. recommendedHighH (e.g. 7..9h)
    val longCount: Int,       // > recommendedHighH (e.g. > 9h)
    val targetPct: Double?,
    val medianHours: Double?,
    val p25Hours: Double?,
    val p75Hours: Double?,
    val iqrMin: Double?,
    val sdMin: Double?,
    val shortest: ExtremeNight?,
    val longest: ExtremeNight?,
)

fun computeDurationSpread(summary: Summary): DurationSpreadResult {
    val band = recommendedDurationBandForAge(summary.profile?.age)
    val primaries = primaryNightsChronological(summary)

    val validNights = ArrayList<ExtremeNight>()
    for ((day, night) in primaries) {
        val (durMin, _) = resolveDurationMin(night) ?: continue
        // Ignore lone sub-60 min naps so a missing main sleep does not fabricate a 20m "shortest night".
        if (durMin < 60.0) continue
        validNights.add(ExtremeNight(day.toString(), durMin / 60.0))
    }

    val n = validNights.size
    if (n == 0) {
        return DurationSpreadResult(
            state = CardState.gate("sleep nights", have = 0, need = 5),
            nightCount = 0,
            band = band,
            shortCount = 0,
            borderlineCount = 0,
            targetCount = 0,
            longCount = 0,
            targetPct = null,
            medianHours = null,
            p25Hours = null,
            p75Hours = null,
            iqrMin = null,
            sdMin = null,
            shortest = null,
            longest = null,
        )
    }

    var shortCnt = 0
    var borderCnt = 0
    var targetCnt = 0
    var longCnt = 0
    for (item in validNights) {
        val h = item.hours
        when {
            h < band.shortCutoffH - 1e-9 -> shortCnt++
            h < band.recommendedLowH - 1e-9 -> borderCnt++
            h <= band.recommendedHighH + 1e-9 -> targetCnt++
            else -> longCnt++
        }
    }

    val sortedH = validNights.map { it.hours }.sorted()
    val med = sleepMedian(sortedH)
    val p25 = sleepQuantile(sortedH, 0.25)
    val p75 = sleepQuantile(sortedH, 0.75)
    val iqrMin = if (p25 != null && p75 != null) max(0.0, (p75 - p25) * 60.0) else null
    val sdMin = sleepSampleSd(validNights.map { it.hours * 60.0 })

    val shortest = validNights.minWithOrNull(compareBy<ExtremeNight>({ it.hours }, { it.date }))
    val longest = validNights.maxWithOrNull(compareBy<ExtremeNight>({ it.hours }, { it.date }))

    return DurationSpreadResult(
        state = CardState.gate("sleep nights", have = n, need = 5),
        nightCount = n,
        band = band,
        shortCount = shortCnt,
        borderlineCount = borderCnt,
        targetCount = targetCnt,
        longCount = longCnt,
        targetPct = (targetCnt * 100.0) / n.toDouble(),
        medianHours = med,
        p25Hours = p25,
        p75Hours = p75,
        iqrMin = iqrMin,
        sdMin = sdMin,
        shortest = shortest,
        longest = longest,
    )
}

// ── Card 4: Naps & Daytime Sleep Share (Lovato & Lack 2010 / Milner & Cote 2009) ────────────

enum class NapLengthZone(val label: String) {
    POWER("10-30m"),
    INERTIA("31-60m"),
    EXTENDED("61-179m"),
}

data class NapEpisode(
    val date: String,
    val startLabel: String,
    val startHour: Double?,
    val durationMin: Double,
    val zone: NapLengthZone,
    val isLateAfternoon: Boolean, // started at or after 15:00
)

data class DaytimeNapsResult(
    val state: CardState,
    val primaryNightCount: Int,
    val napCount: Int,
    val napsPerWeek: Double?,
    val meanNapMin: Double?,
    val totalNapMin: Double,
    val daytimeSharePct: Double,
    val powerNapCount: Int,
    val inertiaNapCount: Int,
    val extendedNapCount: Int,
    val lateNapCount: Int,
    val recentNaps: List<NapEpisode>,
    val allNaps: List<NapEpisode> = recentNaps,
)

fun computeDaytimeNaps(summary: Summary): DaytimeNapsResult {
    val sessions = extractValidSessions(summary)
    val byDay = TreeMap<LocalDate, ArrayList<DatedNightSession>>()
    for (s in sessions) {
        byDay.getOrPut(s.wakeDate) { ArrayList() }.add(s)
    }

    var primaryNightCount = 0
    var totalPrimaryMin = 0.0
    val naps = ArrayList<NapEpisode>()

    for ((_, daySessions) in byDay) {
        // Longest session on that wake date is candidate primary sleep.
        val sorted = daySessions.sortedByDescending { it.inBedMin ?: it.durationMin }
        val longest = sorted.first()
        val longestDurMin = longest.inBedMin ?: longest.durationMin
        val longestIsDaytimeShort = longestDurMin < MAIN_SLEEP_MIN_HOURS * 60.0 &&
            (longest.startHour != null && longest.startHour in 8.0..<21.0)

        val primary: DatedNightSession? = if (!longestIsDaytimeShort && longestDurMin >= 60.0) {
            primaryNightCount++
            totalPrimaryMin += longest.durationMin
            longest
        } else {
            null
        }

        for (s in sorted) {
            if (s === primary) continue
            val rawMin = s.inBedMin ?: s.durationMin
            if (rawMin < MIN_VALID_SESSION_MIN || rawMin >= MAIN_SLEEP_MIN_HOURS * 60.0) continue
            val zone = when {
                s.durationMin <= 30.0 -> NapLengthZone.POWER
                s.durationMin <= 60.0 -> NapLengthZone.INERTIA
                else -> NapLengthZone.EXTENDED
            }
            val late = s.startHour != null && s.startHour >= 15.0 && s.startHour < 21.0
            naps.add(
                NapEpisode(
                    date = s.wakeYmd,
                    startLabel = s.startHour?.let(::formatClockHour) ?: "—",
                    startHour = s.startHour,
                    durationMin = s.durationMin,
                    zone = zone,
                    isLateAfternoon = late,
                )
            )
        }
    }

    val totalNapMin = naps.sumOf { it.durationMin }
    val totalAllMin = totalPrimaryMin + totalNapMin
    val sharePct = if (totalAllMin > 0.0) (totalNapMin * 100.0 / totalAllMin) else 0.0
    val observedDays = byDay.size
    val napsPerWeek = if (observedDays > 0) naps.size * 7.0 / observedDays.toDouble() else null

    return DaytimeNapsResult(
        state = CardState.gate("sleep nights", have = primaryNightCount, need = 3),
        primaryNightCount = primaryNightCount,
        napCount = naps.size,
        napsPerWeek = napsPerWeek,
        meanNapMin = sleepMean(naps.map { it.durationMin }),
        totalNapMin = totalNapMin,
        daytimeSharePct = sharePct,
        powerNapCount = naps.count { it.zone == NapLengthZone.POWER },
        inertiaNapCount = naps.count { it.zone == NapLengthZone.INERTIA },
        extendedNapCount = naps.count { it.zone == NapLengthZone.EXTENDED },
        lateNapCount = naps.count { it.isLateAfternoon },
        recentNaps = naps.takeLast(14),
        allNaps = naps,
    )
}
