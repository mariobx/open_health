package md.thomas.openoura.cards.links

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import md.thomas.openoura.aggregations.decodeHourlyHr
import md.thomas.openoura.aggregations.parseClockHour
import md.thomas.openoura.aggregations.shiftBedtimeHour
import md.thomas.openoura.aggregations.wrapClockHour
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import md.thomas.openoura.trends.exactMedian
import md.thomas.openoura.trends.parseStoredLocalDay
import java.time.LocalDate
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure JVM analytics engines for all 13 cards in the Links domain.
 *
 * ZERO Android or Compose imports. All daily/nightly relationships align explicitly by wake date
 * (`Summary.wakeYmd`), keep SI internally and convert temperature deltas and absolute temperatures
 * to US Imperial (`°F`, `±°F`) via [Units], and gate every card honestly with [CardState].
 */

// ── Shared Data Structures ──────────────────────────────────────────────────────────────────

data class ScatterDatum(
    val label: String,
    val x: Double,
    val y: Double,
)

private data class AlignedData(
    val primaryNights: TreeMap<LocalDate, NightRow>,
    val activityByDay: TreeMap<LocalDate, DailyStat>,
    val metMinByDay: TreeMap<LocalDate, Double>,
    val medianTempF: Double?,
)

private const val MIN_PHYSIO_TEMP_C = 20.0
private const val MAX_PHYSIO_TEMP_C = 43.0
private const val MIN_PHYSIO_BPM = 25.0
private const val MAX_PHYSIO_BPM = 240.0
private const val MIN_PHYSIO_IBI_MS = 300.0
private const val MAX_PHYSIO_IBI_MS = 2000.0
private const val INTRADAY_BUCKET_SEC = 300L // 5-minute paired bins for Day-1 live telemetry
private const val MAX_SCATTER_POINTS = 120
const val MIN_EXPERIMENT_PER_GROUP = 3
const val SLEEP_FULL_THRESHOLD_H = 7.0
const val KARJALAINEN_BPM_PER_DEG_C = 8.5
const val KARJALAINEN_BPM_PER_DEG_F = KARJALAINEN_BPM_PER_DEG_C / 1.8 // ~4.72 bpm per +1°F

private const val TAG_TEMP_EVENT = 70
private const val TAG_MOTION_EVENT = 71
private const val TAG_ACTIVITY_INFO = 80
private const val TAG_IBI_EVENT = 96
private const val TAG_TEMP_PERIOD = 105
private const val TAG_GREEN_IBI_QUALITY = 128

private fun isPosFinite(v: Double?): Boolean = v != null && v.isFinite() && v > 0.0
private fun isNonNegFinite(v: Double?): Boolean = v != null && v.isFinite() && v >= 0.0

private fun validTempF(night: NightRow): Double? =
    night.skinTemp?.takeIf { it.isFinite() && it in MIN_PHYSIO_TEMP_C..MAX_PHYSIO_TEMP_C }?.let(Units::cToF)

private fun validTempC(night: NightRow): Double? =
    night.skinTemp?.takeIf { it.isFinite() && it in MIN_PHYSIO_TEMP_C..MAX_PHYSIO_TEMP_C }

private fun validEfficiency(night: NightRow): Double? =
    night.efficiency?.takeIf { it.isFinite() && it in 1.0..100.0 }

private fun validBedtimeShifted(night: NightRow): Double? =
    parseClockHour(night.start)?.let(::shiftBedtimeHour)

private fun buildAlignedData(summary: Summary): AlignedData {
    val primaryNights = TreeMap<LocalDate, NightRow>()
    for (night in summary.nights) {
        val wakeStr = summary.wakeYmd(night) ?: night.ymd ?: continue
        val wakeDate = parseStoredLocalDay(wakeStr) ?: continue
        val prev = primaryNights[wakeDate]
        val curDur = night.inBedH?.takeIf { it.isFinite() && it >= 0.0 } ?: -1.0
        val prevDur = prev?.inBedH?.takeIf { it.isFinite() && it >= 0.0 } ?: -1.0
        if (prev == null || curDur > prevDur) {
            primaryNights[wakeDate] = night
        }
    }

    val activityByDay = TreeMap<LocalDate, DailyStat>()
    for ((rawDay, stat) in summary.activityDaily) {
        val day = parseStoredLocalDay(rawDay) ?: continue
        activityByDay[day] = stat
    }

    val metMinByDay = TreeMap<LocalDate, Double>()
    for ((rawDay, profile) in summary.activityProfile) {
        val day = parseStoredLocalDay(rawDay) ?: continue
        if (profile.isEmpty()) continue
        val bucketMin = 1440.0 / profile.size.toDouble()
        var sum = 0.0
        var validCount = 0
        for (m in profile) {
            if (m.isFinite() && m >= 0.0) {
                sum += m * bucketMin
                validCount++
            }
        }
        if (validCount > 0) {
            metMinByDay[day] = sum
        }
    }

    val tempFs = primaryNights.values.mapNotNull(::validTempF)
    val medianTempF = exactMedian(tempFs)

    return AlignedData(
        primaryNights = primaryNights,
        activityByDay = activityByDay,
        metMinByDay = metMinByDay,
        medianTempF = medianTempF,
    )
}

private fun <T> downsampleUniform(items: List<T>, maxPoints: Int): List<T> {
    if (items.size <= maxPoints || maxPoints < 2) return items
    val out = ArrayList<T>(maxPoints)
    val step = (items.size - 1).toDouble() / (maxPoints - 1).toDouble()
    for (i in 0 until maxPoints) {
        out.add(items[(i * step).roundToInt().coerceIn(0, items.lastIndex)])
    }
    return out
}

// ── 1. Strongest Links Ranked Summary (Benjamini-Hochberg 1995 FDR) ─────────────────────────

data class RankedLinkItem(
    val id: String,
    val label: String,
    val alignmentDetail: String,
    val directionText: String,
    val n: Int,
    val pearsonR: Double?,
    val spearmanRho: Double?,
    val fisherCi95: ConfidenceInterval?,
    val rawP: Double?,
    val fdrQ: Double?,
    val strength: String,
    val fdrSignificant: Boolean, // fdrQ < 0.10
)

data class StrongestLinksResult(
    val state: CardState,
    val rankedLinks: List<RankedLinkItem>,
    val testedCount: Int,
    val fdrVerifiedCount: Int,
    val maxPairN: Int,
)

fun buildStrongestLinks(summary: Summary): StrongestLinksResult =
    buildStrongestLinks(buildAlignedData(summary))

private fun buildStrongestLinks(data: AlignedData): StrongestLinksResult {
    data class CandidateSpec(
        val id: String,
        val label: String,
        val detail: String,
        val posDirection: String,
        val negDirection: String,
        val pairs: List<Pair<Double, Double>>,
    )

    val stepsNextHrv = ArrayList<Pair<Double, Double>>()
    val stepsNextRhr = ArrayList<Pair<Double, Double>>()
    val calMorningRhr = ArrayList<Pair<Double, Double>>()
    val calNextSleep = ArrayList<Pair<Double, Double>>()
    val sleepSameHrv = ArrayList<Pair<Double, Double>>()
    val tempSameRhr = ArrayList<Pair<Double, Double>>()
    val tempSameHrv = ArrayList<Pair<Double, Double>>()
    val bedSameHrv = ArrayList<Pair<Double, Double>>()
    val bedSameSleep = ArrayList<Pair<Double, Double>>()
    val sleepDaySteps = ArrayList<Pair<Double, Double>>()
    val effSameHrv = ArrayList<Pair<Double, Double>>()
    val hrvDaySteps = ArrayList<Pair<Double, Double>>()

    for ((day, stat) in data.activityByDay) {
        val steps = stat.steps?.takeIf(::isNonNegFinite)
        val cal = stat.activeKcal?.takeIf(::isNonNegFinite)
        val sameMorning = data.primaryNights[day]
        val nextMorning = data.primaryNights[day.plusDays(1)]

        if (steps != null && nextMorning != null) {
            nextMorning.hrvMs?.takeIf(::isPosFinite)?.let { stepsNextHrv.add(steps to it) }
            nextMorning.rhr?.takeIf(::isPosFinite)?.let { stepsNextRhr.add(steps to it) }
        }
        if (cal != null && sameMorning != null) {
            sameMorning.rhr?.takeIf(::isPosFinite)?.let { calMorningRhr.add(cal to it) }
        }
        if (cal != null && nextMorning != null) {
            nextMorning.inBedH?.takeIf(::isPosFinite)?.let { calNextSleep.add(cal to it) }
        }
        if (steps != null && sameMorning != null) {
            sameMorning.inBedH?.takeIf(::isPosFinite)?.let { sleepDaySteps.add(it to steps) }
            sameMorning.hrvMs?.takeIf(::isPosFinite)?.let { hrvDaySteps.add(it to steps) }
        }
    }

    for ((_, night) in data.primaryNights) {
        val inBed = night.inBedH?.takeIf(::isPosFinite)
        val hrv = night.hrvMs?.takeIf(::isPosFinite)
        val rhr = night.rhr?.takeIf(::isPosFinite)
        val tempF = validTempF(night)
        val bedH = validBedtimeShifted(night)
        val eff = validEfficiency(night)

        if (inBed != null && hrv != null) sleepSameHrv.add(inBed to hrv)
        if (tempF != null && rhr != null) tempSameRhr.add(tempF to rhr)
        if (tempF != null && hrv != null) tempSameHrv.add(tempF to hrv)
        if (bedH != null && hrv != null) bedSameHrv.add(bedH to hrv)
        if (bedH != null && inBed != null) bedSameSleep.add(bedH to inBed)
        if (eff != null && hrv != null) effSameHrv.add(eff to hrv)
    }

    val specs = listOf(
        CandidateSpec(
            id = "steps_next_hrv",
            label = "Steps -> Tonight HRV",
            detail = "Day D steps vs night waking D+1",
            posDirection = "Higher steps linked with higher tonight HRV",
            negDirection = "Higher steps linked with lower tonight HRV",
            pairs = stepsNextHrv,
        ),
        CandidateSpec(
            id = "steps_next_rhr",
            label = "Steps -> Tonight RHR",
            detail = "Day D steps vs night waking D+1",
            posDirection = "Higher steps linked with higher tonight RHR",
            negDirection = "Higher steps linked with lower tonight RHR",
            pairs = stepsNextRhr,
        ),
        CandidateSpec(
            id = "cal_morning_rhr",
            label = "Active cal -> Morning RHR",
            detail = "Day D active cal vs morning D RHR",
            posDirection = "Higher active cal linked with higher morning RHR",
            negDirection = "Higher active cal linked with lower morning RHR",
            pairs = calMorningRhr,
        ),
        CandidateSpec(
            id = "cal_next_sleep",
            label = "Active cal -> Tonight Sleep",
            detail = "Day D active cal vs night waking D+1",
            posDirection = "Higher active cal linked with longer sleep",
            negDirection = "Higher active cal linked with shorter sleep",
            pairs = calNextSleep,
        ),
        CandidateSpec(
            id = "sleep_same_hrv",
            label = "Sleep Length -> Nightly HRV",
            detail = "Same primary night",
            posDirection = "Longer sleep linked with higher HRV",
            negDirection = "Longer sleep linked with lower HRV",
            pairs = sleepSameHrv,
        ),
        CandidateSpec(
            id = "temp_same_rhr",
            label = "Skin Temp -> Resting HR",
            detail = "Same primary night (°F vs bpm)",
            posDirection = "Warmer skin linked with higher resting HR",
            negDirection = "Warmer skin linked with lower resting HR",
            pairs = tempSameRhr,
        ),
        CandidateSpec(
            id = "temp_same_hrv",
            label = "Skin Temp -> Nightly HRV",
            detail = "Same primary night (°F vs ms)",
            posDirection = "Warmer skin linked with higher HRV",
            negDirection = "Warmer skin linked with lower HRV",
            pairs = tempSameHrv,
        ),
        CandidateSpec(
            id = "bedtime_same_hrv",
            label = "Bedtime -> Nightly HRV",
            detail = "Same primary night (later bedtime)",
            posDirection = "Later bedtime linked with higher HRV",
            negDirection = "Later bedtime linked with lower HRV",
            pairs = bedSameHrv,
        ),
        CandidateSpec(
            id = "bedtime_same_sleep",
            label = "Bedtime -> Sleep Length",
            detail = "Same primary night (later bedtime)",
            posDirection = "Later bedtime linked with longer sleep",
            negDirection = "Later bedtime linked with shorter sleep",
            pairs = bedSameSleep,
        ),
        CandidateSpec(
            id = "sleep_day_steps",
            label = "Last Sleep -> Day Steps",
            detail = "Morning D sleep vs day D steps",
            posDirection = "Longer sleep linked with more next-day steps",
            negDirection = "Longer sleep linked with fewer next-day steps",
            pairs = sleepDaySteps,
        ),
        CandidateSpec(
            id = "eff_same_hrv",
            label = "Efficiency -> Nightly HRV",
            detail = "Same primary night (% vs ms)",
            posDirection = "Higher sleep efficiency linked with higher HRV",
            negDirection = "Higher sleep efficiency linked with lower HRV",
            pairs = effSameHrv,
        ),
        CandidateSpec(
            id = "hrv_day_steps",
            label = "Morning HRV -> Day Steps",
            detail = "Morning D HRV vs day D steps",
            posDirection = "Higher morning HRV linked with more day steps",
            negDirection = "Higher morning HRV linked with fewer day steps",
            pairs = hrvDaySteps,
        ),
    )

    val computed = specs.map { spec -> spec to computeBivariateLink(spec.pairs, MIN_LINK_PAIRS) }
    val maxPairN = computed.maxOfOrNull { it.second.n } ?: 0
    val rawPs = computed.map { (_, st) -> if (st.n >= MIN_LINK_PAIRS) st.pValue else null }
    val adjQs = benjaminiHochberg(rawPs)

    val ranked = ArrayList<RankedLinkItem>()
    computed.forEachIndexed { idx, (spec, st) ->
        if (st.n < MIN_LINK_PAIRS) return@forEachIndexed
        val primaryCorr = st.spearmanRho ?: st.pearsonR
        val dirText = when {
            primaryCorr == null -> "No variation across observed days"
            abs(primaryCorr) < 0.15 -> "No clear linear or rank link yet"
            primaryCorr > 0.0 -> spec.posDirection
            else -> spec.negDirection
        }
        val q = adjQs[idx]
        ranked.add(
            RankedLinkItem(
                id = spec.id,
                label = spec.label,
                alignmentDetail = spec.detail,
                directionText = dirText,
                n = st.n,
                pearsonR = st.pearsonR,
                spearmanRho = st.spearmanRho,
                fisherCi95 = st.fisherCi95,
                rawP = st.pValue,
                fdrQ = q,
                strength = st.strength,
                fdrSignificant = q != null && q < 0.10,
            )
        )
    }

    ranked.sortWith(
        compareByDescending<RankedLinkItem> { it.fdrSignificant }
            .thenByDescending { abs(it.spearmanRho ?: it.pearsonR ?: -1.0) }
            .thenByDescending { it.n }
            .thenBy { it.id }
    )

    val state = CardState.gate("paired days or nights", maxPairN, MIN_LINK_PAIRS)
    return StrongestLinksResult(
        state = state,
        rankedLinks = ranked,
        testedCount = ranked.size,
        fdrVerifiedCount = ranked.count { it.fdrSignificant },
        maxPairN = maxPairN,
    )
}

// ── 2. Cross-Metric Correlation Matrix Heatmap (8x8 Symmetric Spearman rho) ─────────────────

data class MatrixMetricDef(
    val id: String,
    val shortLabel: String,
    val fullName: String,
    val unit: String,
)

data class MatrixCell(
    val row: Int,
    val col: Int,
    val n: Int,
    val spearmanRho: Double?,
    val pearsonR: Double?,
    val ready: Boolean,
)

data class MatrixHighlightPair(
    val rowLabel: String,
    val colLabel: String,
    val rho: Double,
    val n: Int,
)

data class CorrelationMatrixResult(
    val state: CardState,
    val metrics: List<MatrixMetricDef>,
    val cells: List<List<MatrixCell>>, // 8x8 symmetric matrix
    val readyOffDiagonalPairs: Int,
    val maxOffDiagonalN: Int,
    val strongestPair: MatrixHighlightPair?,
)

val MATRIX_METRICS: List<MatrixMetricDef> = listOf(
    MatrixMetricDef("hrv", "HRV", "Nightly HRV", "ms"),
    MatrixMetricDef("rhr", "RHR", "Resting HR", "bpm"),
    MatrixMetricDef("sleep", "Slp", "Sleep length", "h"),
    MatrixMetricDef("eff", "Eff", "Efficiency", "%"),
    MatrixMetricDef("temp", "Tmp", "Skin temp delta", "°F"),
    MatrixMetricDef("steps", "Stp", "Daily steps", "steps"),
    MatrixMetricDef("cal", "Cal", "Active cal", "cal"),
    MatrixMetricDef("bed", "Bed", "Bedtime hour", "h"),
)

fun buildCorrelationMatrix(summary: Summary): CorrelationMatrixResult =
    buildCorrelationMatrix(buildAlignedData(summary))

private fun buildCorrelationMatrix(data: AlignedData): CorrelationMatrixResult {
    val allDays = TreeMap<LocalDate, DoubleArray>()
    val unionDates = (data.primaryNights.keys + data.activityByDay.keys).toSortedSet()
    val k = MATRIX_METRICS.size

    for (day in unionDates) {
        val night = data.primaryNights[day]
        val act = data.activityByDay[day]
        val vec = DoubleArray(k) { Double.NaN }
        vec[0] = night?.hrvMs?.takeIf(::isPosFinite) ?: Double.NaN
        vec[1] = night?.rhr?.takeIf(::isPosFinite) ?: Double.NaN
        vec[2] = night?.inBedH?.takeIf(::isPosFinite) ?: Double.NaN
        vec[3] = night?.let(::validEfficiency) ?: Double.NaN
        vec[4] = if (night != null && data.medianTempF != null) {
            validTempF(night)?.let { it - data.medianTempF } ?: Double.NaN
        } else {
            Double.NaN
        }
        vec[5] = act?.steps?.takeIf(::isNonNegFinite) ?: Double.NaN
        vec[6] = act?.activeKcal?.takeIf(::isNonNegFinite) ?: Double.NaN
        vec[7] = night?.let(::validBedtimeShifted) ?: Double.NaN
        allDays[day] = vec
    }

    val rows = allDays.values.toList()
    val grid = Array(k) { r ->
        Array(k) { c ->
            MatrixCell(r, c, 0, null, null, false)
        }
    }

    var maxOffN = 0
    var readyOffPairs = 0
    var strongest: MatrixHighlightPair? = null

    for (i in 0 until k) {
        val countI = rows.count { it[i].isFinite() }
        grid[i][i] = MatrixCell(i, i, countI, 1.0, 1.0, countI >= MIN_LINK_PAIRS)
        for (j in i + 1 until k) {
            val pairs = ArrayList<Pair<Double, Double>>()
            for (row in rows) {
                val a = row[i]
                val b = row[j]
                if (a.isFinite() && b.isFinite()) pairs.add(a to b)
            }
            val n = pairs.size
            if (n > maxOffN) maxOffN = n
            val stats = computeBivariateLink(pairs, MIN_LINK_PAIRS)
            val ready = n >= MIN_LINK_PAIRS && stats.spearmanRho != null
            val cellIJ = MatrixCell(i, j, n, stats.spearmanRho, stats.pearsonR, ready)
            val cellJI = MatrixCell(j, i, n, stats.spearmanRho, stats.pearsonR, ready)
            grid[i][j] = cellIJ
            grid[j][i] = cellJI
            if (ready) {
                readyOffPairs++
                val rho = stats.spearmanRho!!
                if (strongest == null || abs(rho) > abs(strongest.rho)) {
                    strongest = MatrixHighlightPair(
                        rowLabel = MATRIX_METRICS[i].shortLabel,
                        colLabel = MATRIX_METRICS[j].shortLabel,
                        rho = rho,
                        n = n,
                    )
                }
            }
        }
    }

    return CorrelationMatrixResult(
        state = CardState.gate("paired days across two metrics", maxOffN, MIN_LINK_PAIRS),
        metrics = MATRIX_METRICS,
        cells = grid.map { it.toList() },
        readyOffDiagonalPairs = readyOffPairs,
        maxOffDiagonalN = maxOffN,
        strongestPair = strongest,
    )
}

// ── 3. Activity Load -> Tonight's HRV & RHR ─────────────────────────────────────────────────

data class ActivityToRecoveryResult(
    val state: CardState,
    val primaryXLabel: String, // "Steps" or "Active cal"
    val points: List<ScatterDatum>,
    val primaryToHrv: BivariateLinkStats,
    val slopeHrvPerUnit: Double?, // ms per +1,000 steps (or per +100 cal)
    val slopeUnitLabel: String, // "+1k steps" or "+100 cal"
    val stepsToRhr: BivariateLinkStats,
    val slopeRhrPer1kSteps: Double?,
    val calToHrv: BivariateLinkStats,
    val calToRhr: BivariateLinkStats,
)

fun buildActivityToRecovery(summary: Summary): ActivityToRecoveryResult =
    buildActivityToRecovery(buildAlignedData(summary))

private fun buildActivityToRecovery(data: AlignedData): ActivityToRecoveryResult {
    val stepsHrvPoints = ArrayList<ScatterDatum>()
    val stepsRhrPairs = ArrayList<Pair<Double, Double>>()
    val calHrvPoints = ArrayList<ScatterDatum>()
    val calRhrPairs = ArrayList<Pair<Double, Double>>()

    for ((day, stat) in data.activityByDay) {
        val nextNight = data.primaryNights[day.plusDays(1)] ?: continue
        val hrv = nextNight.hrvMs?.takeIf(::isPosFinite)
        val rhr = nextNight.rhr?.takeIf(::isPosFinite)
        val steps = stat.steps?.takeIf(::isNonNegFinite)
        val cal = stat.activeKcal?.takeIf(::isNonNegFinite)

        if (steps != null && hrv != null) stepsHrvPoints.add(ScatterDatum(day.toString(), steps, hrv))
        if (steps != null && rhr != null) stepsRhrPairs.add(steps to rhr)
        if (cal != null && hrv != null) calHrvPoints.add(ScatterDatum(day.toString(), cal, hrv))
        if (cal != null && rhr != null) calRhrPairs.add(cal to rhr)
    }

    val stepsToHrv = computeBivariateLink(stepsHrvPoints.map { it.x to it.y }, MIN_LINK_PAIRS)
    val stepsToRhr = computeBivariateLink(stepsRhrPairs, MIN_LINK_PAIRS)
    val calToHrv = computeBivariateLink(calHrvPoints.map { it.x to it.y }, MIN_LINK_PAIRS)
    val calToRhr = computeBivariateLink(calRhrPairs, MIN_LINK_PAIRS)

    val useCalFallback = stepsToHrv.n < MIN_LINK_PAIRS && calToHrv.n > stepsToHrv.n
    val primaryPoints = if (useCalFallback) calHrvPoints else stepsHrvPoints
    val primaryLink = if (useCalFallback) calToHrv else stepsToHrv
    val slopeScale = if (useCalFallback) 100.0 else 1000.0

    return ActivityToRecoveryResult(
        state = CardState.gate("active days paired with tonight HRV", primaryLink.n, MIN_LINK_PAIRS),
        primaryXLabel = if (useCalFallback) "Active cal" else "Steps",
        points = downsampleUniform(primaryPoints, MAX_SCATTER_POINTS),
        primaryToHrv = primaryLink,
        slopeHrvPerUnit = primaryLink.ols?.slope?.times(slopeScale),
        slopeUnitLabel = if (useCalFallback) "+100 cal" else "+1k steps",
        stepsToRhr = stepsToRhr,
        slopeRhrPer1kSteps = stepsToRhr.ols?.slope?.times(1000.0),
        calToHrv = calToHrv,
        calToRhr = calToRhr,
    )
}

// ── 4. Activity Load -> Tonight's Sleep Duration & Efficiency ───────────────────────────────

data class ActivityToSleepResult(
    val state: CardState,
    val primaryXLabel: String, // "Active cal" | "Steps" | "MET-min"
    val points: List<ScatterDatum>,
    val primaryToSleep: BivariateLinkStats,
    val sleepMinPerUnit: Double?, // minutes per +100 cal, +1k steps, or +100 MET-min
    val slopeUnitLabel: String,
    val stepsToSleep: BivariateLinkStats,
    val metMinToSleep: BivariateLinkStats,
    val activeToEfficiency: BivariateLinkStats,
)

fun buildActivityToSleep(summary: Summary): ActivityToSleepResult =
    buildActivityToSleep(buildAlignedData(summary))

private fun buildActivityToSleep(data: AlignedData): ActivityToSleepResult {
    val calSleepPts = ArrayList<ScatterDatum>()
    val stepsSleepPts = ArrayList<ScatterDatum>()
    val metSleepPts = ArrayList<ScatterDatum>()
    val calEffPairs = ArrayList<Pair<Double, Double>>()

    val activityDates = (data.activityByDay.keys + data.metMinByDay.keys).toSortedSet()
    for (day in activityDates) {
        val nextNight = data.primaryNights[day.plusDays(1)] ?: continue
        val sleepH = nextNight.inBedH?.takeIf(::isPosFinite)
        val eff = validEfficiency(nextNight)
        val stat = data.activityByDay[day]
        val cal = stat?.activeKcal?.takeIf(::isNonNegFinite)
        val steps = stat?.steps?.takeIf(::isNonNegFinite)
        val metMin = data.metMinByDay[day]?.takeIf(::isNonNegFinite)

        if (sleepH != null) {
            if (cal != null) calSleepPts.add(ScatterDatum(day.toString(), cal, sleepH))
            if (steps != null) stepsSleepPts.add(ScatterDatum(day.toString(), steps, sleepH))
            if (metMin != null) metSleepPts.add(ScatterDatum(day.toString(), metMin, sleepH))
        }
        if (cal != null && eff != null) {
            calEffPairs.add(cal to eff)
        }
    }

    val calLink = computeBivariateLink(calSleepPts.map { it.x to it.y }, MIN_LINK_PAIRS)
    val stepsLink = computeBivariateLink(stepsSleepPts.map { it.x to it.y }, MIN_LINK_PAIRS)
    val metLink = computeBivariateLink(metSleepPts.map { it.x to it.y }, MIN_LINK_PAIRS)
    val effLink = computeBivariateLink(calEffPairs, MIN_LINK_PAIRS)

    val (label, pts, link, scale, unitLabel) = when {
        calLink.n >= MIN_LINK_PAIRS -> Quintuple("Active cal", calSleepPts, calLink, 100.0, "+100 cal")
        stepsLink.n >= MIN_LINK_PAIRS -> Quintuple("Steps", stepsSleepPts, stepsLink, 1000.0, "+1k steps")
        metLink.n >= MIN_LINK_PAIRS -> Quintuple("MET-min", metSleepPts, metLink, 100.0, "+100 MET-min")
        else -> {
            val best = listOf(
                Quintuple("Active cal", calSleepPts, calLink, 100.0, "+100 cal"),
                Quintuple("Steps", stepsSleepPts, stepsLink, 1000.0, "+1k steps"),
                Quintuple("MET-min", metSleepPts, metLink, 100.0, "+100 MET-min"),
            ).maxBy { it.c.n }
            best
        }
    }

    return ActivityToSleepResult(
        state = CardState.gate("active days paired with tonight sleep", link.n, MIN_LINK_PAIRS),
        primaryXLabel = label,
        points = downsampleUniform(pts, MAX_SCATTER_POINTS),
        primaryToSleep = link,
        sleepMinPerUnit = link.ols?.slope?.times(60.0 * scale),
        slopeUnitLabel = unitLabel,
        stepsToSleep = stepsLink,
        metMinToSleep = metLink,
        activeToEfficiency = effLink,
    )
}

private data class Quintuple<A, B, C, D, E>(val a: A, val b: B, val c: C, val d: D, val e: E)

// ── 5. Bedtime Timing -> Tonight's HRV & Sleep Length ───────────────────────────────────────

data class BedtimeToRecoveryResult(
    val state: CardState,
    val points: List<ScatterDatum>, // x = noon-shifted bedtime hour (22.5 = 22:30, 24.5 = 00:30), y = HRV ms
    val bedtimeToHrv: BivariateLinkStats,
    val hrvMsPerLaterHour: Double?,
    val bedtimeToSleep: BivariateLinkStats,
    val sleepMinPerLaterHour: Double?,
    val bedtimeToRhr: BivariateLinkStats,
    val rhrBpmPerLaterHour: Double?,
    val medianBedHourWrapped: Double?,
)

fun buildBedtimeToRecovery(summary: Summary): BedtimeToRecoveryResult =
    buildBedtimeToRecovery(buildAlignedData(summary))

private fun buildBedtimeToRecovery(data: AlignedData): BedtimeToRecoveryResult {
    val bedHrvPoints = ArrayList<ScatterDatum>()
    val bedSleepPairs = ArrayList<Pair<Double, Double>>()
    val bedRhrPairs = ArrayList<Pair<Double, Double>>()
    val allBedShifted = ArrayList<Double>()

    for ((day, night) in data.primaryNights) {
        val bedH = validBedtimeShifted(night) ?: continue
        allBedShifted.add(bedH)
        night.hrvMs?.takeIf(::isPosFinite)?.let { hrv ->
            bedHrvPoints.add(ScatterDatum(day.toString(), bedH, hrv))
        }
        night.inBedH?.takeIf(::isPosFinite)?.let { inBed ->
            bedSleepPairs.add(bedH to inBed)
        }
        night.rhr?.takeIf(::isPosFinite)?.let { rhr ->
            bedRhrPairs.add(bedH to rhr)
        }
    }

    val hrvLink = computeBivariateLink(bedHrvPoints.map { it.x to it.y }, MIN_LINK_PAIRS)
    val sleepLink = computeBivariateLink(bedSleepPairs, MIN_LINK_PAIRS)
    val rhrLink = computeBivariateLink(bedRhrPairs, MIN_LINK_PAIRS)
    val medBed = exactMedian(allBedShifted)?.let(::wrapClockHour)

    return BedtimeToRecoveryResult(
        state = CardState.gate("nights with bedtime and HRV", hrvLink.n, MIN_LINK_PAIRS),
        points = downsampleUniform(bedHrvPoints, MAX_SCATTER_POINTS),
        bedtimeToHrv = hrvLink,
        hrvMsPerLaterHour = hrvLink.ols?.slope,
        bedtimeToSleep = sleepLink,
        sleepMinPerLaterHour = sleepLink.ols?.slope?.times(60.0),
        bedtimeToRhr = rhrLink,
        rhrBpmPerLaterHour = rhrLink.ols?.slope,
        medianBedHourWrapped = medBed,
    )
}

// ── 6. Last Night's Sleep -> Next-Day Activity & Steps ──────────────────────────────────────

data class SleepToNextActivityResult(
    val state: CardState,
    val points: List<ScatterDatum>, // x = morning inBedH, y = same wake-day steps
    val sleepToSteps: BivariateLinkStats,
    val stepsPerExtraHour: Double?,
    val sleepToActiveCal: BivariateLinkStats,
    val calPerExtraHour: Double?,
)

fun buildSleepToNextActivity(summary: Summary): SleepToNextActivityResult =
    buildSleepToNextActivity(buildAlignedData(summary))

private fun buildSleepToNextActivity(data: AlignedData): SleepToNextActivityResult {
    val sleepStepsPts = ArrayList<ScatterDatum>()
    val sleepCalPairs = ArrayList<Pair<Double, Double>>()

    for ((day, night) in data.primaryNights) {
        val inBed = night.inBedH?.takeIf(::isPosFinite) ?: continue
        val stat = data.activityByDay[day] ?: continue
        stat.steps?.takeIf(::isNonNegFinite)?.let { steps ->
            sleepStepsPts.add(ScatterDatum(day.toString(), inBed, steps))
        }
        stat.activeKcal?.takeIf(::isNonNegFinite)?.let { cal ->
            sleepCalPairs.add(inBed to cal)
        }
    }

    val stepsLink = computeBivariateLink(sleepStepsPts.map { it.x to it.y }, MIN_LINK_PAIRS)
    val calLink = computeBivariateLink(sleepCalPairs, MIN_LINK_PAIRS)

    return SleepToNextActivityResult(
        state = CardState.gate("mornings paired with daytime steps", stepsLink.n, MIN_LINK_PAIRS),
        points = downsampleUniform(sleepStepsPts, MAX_SCATTER_POINTS),
        sleepToSteps = stepsLink,
        stepsPerExtraHour = stepsLink.ols?.slope,
        sleepToActiveCal = calLink,
        calPerExtraHour = calLink.ols?.slope,
    )
}

// ── 7. Skin Temperature Deviation -> Nightly Heart Rate & HRV Coupling (Karjalainen 1986) ───

data class ThermalCardiacResult(
    val state: CardState,
    val points: List<ScatterDatum>, // x = skin temp delta °F vs personal median, y = RHR bpm
    val medianTempF: Double?,
    val tempToRhr: BivariateLinkStats,
    val bpmPerDegF: Double?,
    val bpmPerDegC: Double?,
    val tempToHrv: BivariateLinkStats,
    val hrvMsPerDegF: Double?,
    val q10: Double?,
)

fun buildThermalCardiacCoupling(summary: Summary): ThermalCardiacResult =
    buildThermalCardiacCoupling(buildAlignedData(summary))

private fun buildThermalCardiacCoupling(data: AlignedData): ThermalCardiacResult {
    val medianTempF = data.medianTempF
    val deltaRhrPoints = ArrayList<ScatterDatum>()
    val deltaHrvPairs = ArrayList<Pair<Double, Double>>()
    val tempCsForQ10 = ArrayList<Double>()
    val lnRhrsForQ10 = ArrayList<Double>()

    if (medianTempF != null) {
        for ((day, night) in data.primaryNights) {
            val tempC = validTempC(night) ?: continue
            val tempF = Units.cToF(tempC)
            val deltaF = tempF - medianTempF
            night.rhr?.takeIf(::isPosFinite)?.let { rhr ->
                deltaRhrPoints.add(ScatterDatum(day.toString(), deltaF, rhr))
                tempCsForQ10.add(tempC)
                lnRhrsForQ10.add(ln(rhr))
            }
            night.hrvMs?.takeIf(::isPosFinite)?.let { hrv ->
                deltaHrvPairs.add(deltaF to hrv)
            }
        }
    }

    val rhrLink = computeBivariateLink(deltaRhrPoints.map { it.x to it.y }, MIN_LINK_PAIRS)
    val hrvLink = computeBivariateLink(deltaHrvPairs, MIN_LINK_PAIRS)
    val bpmPerDegF = rhrLink.ols?.slope
    val bpmPerDegC = bpmPerDegF?.times(1.8)

    // Van 't Hoff Q10 from log-linear slope: HR(T) = HR_0 * Q10^((T - T_0)/10).
    // Guard against tiny temperature span (< 0.05°C) where exp(10 * slope) explodes.
    val q10 = if (tempCsForQ10.size >= MIN_LINK_PAIRS) {
        val tempSpanC = (tempCsForQ10.maxOrNull() ?: 0.0) - (tempCsForQ10.minOrNull() ?: 0.0)
        if (tempSpanC >= 0.05) {
            val logFit = olsLinearFit(tempCsForQ10, lnRhrsForQ10)
            val exponent = logFit?.slope?.times(10.0)
            if (exponent != null && exponent.isFinite() && exponent in -4.0..4.0) {
                exp(exponent).takeIf { it.isFinite() && it > 0.0 }
            } else {
                null
            }
        } else {
            null
        }
    } else {
        null
    }

    return ThermalCardiacResult(
        state = CardState.gate("nights with skin temp and RHR", rhrLink.n, MIN_LINK_PAIRS),
        points = downsampleUniform(deltaRhrPoints, MAX_SCATTER_POINTS),
        medianTempF = medianTempF,
        tempToRhr = rhrLink,
        bpmPerDegF = bpmPerDegF,
        bpmPerDegC = bpmPerDegC,
        tempToHrv = hrvLink,
        hrvMsPerDegF = hrvLink.ols?.slope,
        q10 = q10,
    )
}

// ── 8, 9, 10. N-of-1 Personal Split Experiments (Hedges 1981 + Efron & Tibshirani 1993) ─────

data class ExperimentOutcomeRow(
    val metricLabel: String,
    val unit: String,
    val decimals: Int,
    val goodWhenPositive: Boolean,
    val effect: TwoGroupEffect,
)

data class Nof1ExperimentResult(
    val state: CardState,
    val splitThresholdLabel: String?,
    val groupALabel: String,
    val groupBLabel: String,
    val nGroupA: Int,
    val nGroupB: Int,
    val totalPairs: Int,
    val outcomes: List<ExperimentOutcomeRow>,
)

/**
 * Splits `(x, payload)` pairs around the sample median of `x` without placing identical `x`
 * values in opposite arms. Picks whichever of (`<= med` vs `> med`) or (`< med` vs `>= med`)
 * yields the larger minimum arm size. Returns null when `x` has zero spread.
 */
private fun <T> tieSafeMedianSplit(items: List<Pair<Double, T>>): Triple<Double, List<T>, List<T>>? {
    if (items.size < 2) return null
    val xs = items.map { it.first }
    val minX = xs.min()
    val maxX = xs.max()
    if (maxX - minX <= 1e-9) return null
    val med = exactMedian(xs) ?: return null

    val lowA = items.filter { it.first <= med }.map { it.second }
    val highA = items.filter { it.first > med }.map { it.second }
    val lowB = items.filter { it.first < med }.map { it.second }
    val highB = items.filter { it.first >= med }.map { it.second }

    return if (min(lowB.size, highB.size) > min(lowA.size, highA.size)) {
        Triple(med, lowB, highB)
    } else {
        Triple(med, lowA, highA)
    }
}

/** Card 8: High vs Low Activity Days on Tonight's Recovery (Day D steps -> Night D+1 HRV & RHR). */
fun buildActivityRecoveryExperiment(
    summary: Summary,
    bootstrapIterations: Int = DEFAULT_BOOTSTRAP_ITERS,
): Nof1ExperimentResult = buildActivityRecoveryExperiment(buildAlignedData(summary), bootstrapIterations)

private fun buildActivityRecoveryExperiment(
    data: AlignedData,
    bootstrapIterations: Int,
): Nof1ExperimentResult {
    data class Row(val hrv: Double, val rhr: Double?)

    val paired = ArrayList<Pair<Double, Row>>()
    for ((day, stat) in data.activityByDay) {
        val steps = stat.steps?.takeIf(::isNonNegFinite) ?: continue
        val nextNight = data.primaryNights[day.plusDays(1)] ?: continue
        val hrv = nextNight.hrvMs?.takeIf(::isPosFinite) ?: continue
        val rhr = nextNight.rhr?.takeIf(::isPosFinite)
        paired.add(steps to Row(hrv, rhr))
    }

    val minTotal = MIN_EXPERIMENT_PER_GROUP * 2
    if (paired.size < minTotal) {
        return Nof1ExperimentResult(
            state = CardState.gate("paired activity and recovery days", paired.size, minTotal),
            splitThresholdLabel = null,
            groupALabel = "High steps",
            groupBLabel = "Low steps",
            nGroupA = 0,
            nGroupB = 0,
            totalPairs = paired.size,
            outcomes = emptyList(),
        )
    }

    val split = tieSafeMedianSplit(paired)
    if (split == null) {
        return Nof1ExperimentResult(
            state = CardState.NeedsData("days with varied step counts", 1, MIN_EXPERIMENT_PER_GROUP),
            splitThresholdLabel = null,
            groupALabel = "High steps",
            groupBLabel = "Low steps",
            nGroupA = 0,
            nGroupB = paired.size,
            totalPairs = paired.size,
            outcomes = emptyList(),
        )
    }

    val (medSteps, lowRows, highRows) = split
    val minArm = min(highRows.size, lowRows.size)
    if (minArm < MIN_EXPERIMENT_PER_GROUP) {
        return Nof1ExperimentResult(
            state = CardState.gate("balanced high and low step days per arm", minArm, MIN_EXPERIMENT_PER_GROUP),
            splitThresholdLabel = "${"%,d".format(Math.round(medSteps))} steps",
            groupALabel = "High steps",
            groupBLabel = "Low steps",
            nGroupA = highRows.size,
            nGroupB = lowRows.size,
            totalPairs = paired.size,
            outcomes = emptyList(),
        )
    }

    val outcomes = ArrayList<ExperimentOutcomeRow>()
    computeTwoGroupEffect(
        groupALabel = "High steps",
        groupA = highRows.map { it.hrv },
        groupBLabel = "Low steps",
        groupB = lowRows.map { it.hrv },
        minPerGroup = MIN_EXPERIMENT_PER_GROUP,
        iterations = bootstrapIterations,
        seed = 0xA17101L,
    )?.let { eff ->
        outcomes.add(ExperimentOutcomeRow("Tonight HRV", "ms", 1, goodWhenPositive = true, effect = eff))
    }

    val highRhr = highRows.mapNotNull { it.rhr }
    val lowRhr = lowRows.mapNotNull { it.rhr }
    computeTwoGroupEffect(
        groupALabel = "High steps",
        groupA = highRhr,
        groupBLabel = "Low steps",
        groupB = lowRhr,
        minPerGroup = MIN_EXPERIMENT_PER_GROUP,
        iterations = bootstrapIterations,
        seed = 0xA17102L,
    )?.let { eff ->
        outcomes.add(ExperimentOutcomeRow("Tonight RHR", "bpm", 1, goodWhenPositive = false, effect = eff))
    }

    return Nof1ExperimentResult(
        state = CardState.Ready,
        splitThresholdLabel = "median ${"%,d".format(Math.round(medSteps))} steps",
        groupALabel = "High steps",
        groupBLabel = "Low steps",
        nGroupA = highRows.size,
        nGroupB = lowRows.size,
        totalPairs = paired.size,
        outcomes = outcomes,
    )
}

/** Card 9: Early vs Late Bedtime Nights on Recovery (same-night median bedtime split). */
fun buildBedtimeRecoveryExperiment(
    summary: Summary,
    bootstrapIterations: Int = DEFAULT_BOOTSTRAP_ITERS,
): Nof1ExperimentResult = buildBedtimeRecoveryExperiment(buildAlignedData(summary), bootstrapIterations)

private fun buildBedtimeRecoveryExperiment(
    data: AlignedData,
    bootstrapIterations: Int,
): Nof1ExperimentResult {
    data class Row(val hrv: Double, val rhr: Double?, val sleepH: Double?)

    val paired = ArrayList<Pair<Double, Row>>()
    for ((_, night) in data.primaryNights) {
        val bedH = validBedtimeShifted(night) ?: continue
        val hrv = night.hrvMs?.takeIf(::isPosFinite) ?: continue
        paired.add(
            bedH to Row(
                hrv = hrv,
                rhr = night.rhr?.takeIf(::isPosFinite),
                sleepH = night.inBedH?.takeIf(::isPosFinite),
            )
        )
    }

    val minTotal = MIN_EXPERIMENT_PER_GROUP * 2
    if (paired.size < minTotal) {
        return Nof1ExperimentResult(
            state = CardState.gate("nights with bedtime and HRV", paired.size, minTotal),
            splitThresholdLabel = null,
            groupALabel = "Early bed",
            groupBLabel = "Late bed",
            nGroupA = 0,
            nGroupB = 0,
            totalPairs = paired.size,
            outcomes = emptyList(),
        )
    }

    val split = tieSafeMedianSplit(paired)
    if (split == null) {
        return Nof1ExperimentResult(
            state = CardState.NeedsData("nights with varied bedtimes", 1, MIN_EXPERIMENT_PER_GROUP),
            splitThresholdLabel = null,
            groupALabel = "Early bed",
            groupBLabel = "Late bed",
            nGroupA = 0,
            nGroupB = paired.size,
            totalPairs = paired.size,
            outcomes = emptyList(),
        )
    }

    val (medBed, earlyRows, lateRows) = split
    val minArm = min(earlyRows.size, lateRows.size)
    val medLabel = formatClockHourCompact(medBed)
    if (minArm < MIN_EXPERIMENT_PER_GROUP) {
        return Nof1ExperimentResult(
            state = CardState.gate("balanced early and late nights per arm", minArm, MIN_EXPERIMENT_PER_GROUP),
            splitThresholdLabel = "median $medLabel",
            groupALabel = "Early bed",
            groupBLabel = "Late bed",
            nGroupA = earlyRows.size,
            nGroupB = lateRows.size,
            totalPairs = paired.size,
            outcomes = emptyList(),
        )
    }

    val outcomes = ArrayList<ExperimentOutcomeRow>()
    computeTwoGroupEffect(
        groupALabel = "Early bed",
        groupA = earlyRows.map { it.hrv },
        groupBLabel = "Late bed",
        groupB = lateRows.map { it.hrv },
        minPerGroup = MIN_EXPERIMENT_PER_GROUP,
        iterations = bootstrapIterations,
        seed = 0xB27101L,
    )?.let { eff ->
        outcomes.add(ExperimentOutcomeRow("Nightly HRV", "ms", 1, goodWhenPositive = true, effect = eff))
    }

    computeTwoGroupEffect(
        groupALabel = "Early bed",
        groupA = earlyRows.mapNotNull { it.rhr },
        groupBLabel = "Late bed",
        groupB = lateRows.mapNotNull { it.rhr },
        minPerGroup = MIN_EXPERIMENT_PER_GROUP,
        iterations = bootstrapIterations,
        seed = 0xB27102L,
    )?.let { eff ->
        outcomes.add(ExperimentOutcomeRow("Resting HR", "bpm", 1, goodWhenPositive = false, effect = eff))
    }

    computeTwoGroupEffect(
        groupALabel = "Early bed",
        groupA = earlyRows.mapNotNull { it.sleepH },
        groupBLabel = "Late bed",
        groupB = lateRows.mapNotNull { it.sleepH },
        minPerGroup = MIN_EXPERIMENT_PER_GROUP,
        iterations = bootstrapIterations,
        seed = 0xB27103L,
    )?.let { eff ->
        outcomes.add(ExperimentOutcomeRow("Sleep length", "h", 2, goodWhenPositive = true, effect = eff))
    }

    return Nof1ExperimentResult(
        state = CardState.Ready,
        splitThresholdLabel = "median $medLabel",
        groupALabel = "Early bed",
        groupBLabel = "Late bed",
        nGroupA = earlyRows.size,
        nGroupB = lateRows.size,
        totalPairs = paired.size,
        outcomes = outcomes,
    )
}

/** Card 10: Short (<7h) vs Full (>=7h) Sleep on Next-Day Movement & Autonomic State (Watson 2015). */
fun buildSleepThresholdExperiment(
    summary: Summary,
    bootstrapIterations: Int = DEFAULT_BOOTSTRAP_ITERS,
): Nof1ExperimentResult = buildSleepThresholdExperiment(buildAlignedData(summary), bootstrapIterations)

private fun buildSleepThresholdExperiment(
    data: AlignedData,
    bootstrapIterations: Int,
): Nof1ExperimentResult {
    val fullSteps = ArrayList<Double>()
    val shortSteps = ArrayList<Double>()
    val fullCal = ArrayList<Double>()
    val shortCal = ArrayList<Double>()
    val fullHrv = ArrayList<Double>()
    val shortHrv = ArrayList<Double>()
    val fullRhr = ArrayList<Double>()
    val shortRhr = ArrayList<Double>()

    var nFullAll = 0
    var nShortAll = 0

    for ((day, night) in data.primaryNights) {
        val inBed = night.inBedH?.takeIf(::isPosFinite) ?: continue
        val isFull = inBed >= SLEEP_FULL_THRESHOLD_H
        if (isFull) nFullAll++ else nShortAll++

        val stat = data.activityByDay[day]
        stat?.steps?.takeIf(::isNonNegFinite)?.let { if (isFull) fullSteps.add(it) else shortSteps.add(it) }
        stat?.activeKcal?.takeIf(::isNonNegFinite)?.let { if (isFull) fullCal.add(it) else shortCal.add(it) }
        night.hrvMs?.takeIf(::isPosFinite)?.let { if (isFull) fullHrv.add(it) else shortHrv.add(it) }
        night.rhr?.takeIf(::isPosFinite)?.let { if (isFull) fullRhr.add(it) else shortRhr.add(it) }
    }

    val outcomes = ArrayList<ExperimentOutcomeRow>()
    computeTwoGroupEffect(
        groupALabel = "Full (>=7h)",
        groupA = fullSteps,
        groupBLabel = "Short (<7h)",
        groupB = shortSteps,
        minPerGroup = MIN_EXPERIMENT_PER_GROUP,
        iterations = bootstrapIterations,
        seed = 0xC37101L,
    )?.let { eff ->
        outcomes.add(ExperimentOutcomeRow("Day steps", "steps", 0, goodWhenPositive = true, effect = eff))
    }

    computeTwoGroupEffect(
        groupALabel = "Full (>=7h)",
        groupA = fullCal,
        groupBLabel = "Short (<7h)",
        groupB = shortCal,
        minPerGroup = MIN_EXPERIMENT_PER_GROUP,
        iterations = bootstrapIterations,
        seed = 0xC37102L,
    )?.let { eff ->
        outcomes.add(ExperimentOutcomeRow("Active cal", "cal", 0, goodWhenPositive = true, effect = eff))
    }

    computeTwoGroupEffect(
        groupALabel = "Full (>=7h)",
        groupA = fullHrv,
        groupBLabel = "Short (<7h)",
        groupB = shortHrv,
        minPerGroup = MIN_EXPERIMENT_PER_GROUP,
        iterations = bootstrapIterations,
        seed = 0xC37103L,
    )?.let { eff ->
        outcomes.add(ExperimentOutcomeRow("Morning HRV", "ms", 1, goodWhenPositive = true, effect = eff))
    }

    computeTwoGroupEffect(
        groupALabel = "Full (>=7h)",
        groupA = fullRhr,
        groupBLabel = "Short (<7h)",
        groupB = shortRhr,
        minPerGroup = MIN_EXPERIMENT_PER_GROUP,
        iterations = bootstrapIterations,
        seed = 0xC37104L,
    )?.let { eff ->
        outcomes.add(ExperimentOutcomeRow("Morning RHR", "bpm", 1, goodWhenPositive = false, effect = eff))
    }

    val state = when {
        outcomes.isNotEmpty() -> CardState.Ready
        nShortAll < MIN_EXPERIMENT_PER_GROUP && nFullAll < MIN_EXPERIMENT_PER_GROUP ->
            CardState.gate("nights split across <7h and >=7h", nShortAll + nFullAll, MIN_EXPERIMENT_PER_GROUP * 2)
        nShortAll < MIN_EXPERIMENT_PER_GROUP ->
            CardState.gate("short (<7h) nights", nShortAll, MIN_EXPERIMENT_PER_GROUP)
        nFullAll < MIN_EXPERIMENT_PER_GROUP ->
            CardState.gate("full (>=7h) nights", nFullAll, MIN_EXPERIMENT_PER_GROUP)
        else ->
            CardState.gate("paired days with steps or HRV per sleep arm", min(fullSteps.size, shortSteps.size), MIN_EXPERIMENT_PER_GROUP)
    }

    return Nof1ExperimentResult(
        state = state,
        splitThresholdLabel = "7h threshold (Watson 2015)",
        groupALabel = "Full (>=7h)",
        groupBLabel = "Short (<7h)",
        nGroupA = nFullAll,
        nGroupB = nShortAll,
        totalPairs = nFullAll + nShortAll,
        outcomes = outcomes,
    )
}

// ── 11 & 12. Day-1 Live Intraday Sensor Couplings (HR vs Motion & HR vs Skin Temp) ──────────

data class LiveCouplingResult(
    val state: CardState,
    val sourceMode: String, // e.g., "5-min raw MET + HR", "5-min raw motion + HR", "hourly summary", "night series"
    val xLabel: String,
    val xUnit: String,
    val yLabel: String,
    val yUnit: String,
    val slopeUnitLabel: String, // e.g. "bpm / +1 MET" | "bpm / +10s" | "bpm / +1°F"
    val slopeValue: Double?,
    val baselineInterceptBpm: Double?,
    val points: List<ScatterDatum>,
    val stats: BivariateLinkStats,
)

private fun extractJsonDoubles(json: JsonObject, vararg keys: String): List<Double> {
    for (key in keys) {
        val elem: JsonElement = json[key] ?: continue
        when (elem) {
            is JsonArray -> {
                val out = ArrayList<Double>(elem.size)
                for (item in elem) {
                    val v = (item as? JsonPrimitive)?.doubleOrNull
                    if (v != null && v.isFinite()) out.add(v)
                }
                if (out.isNotEmpty()) return out
            }
            is JsonPrimitive -> {
                val v = elem.doubleOrNull
                if (v != null && v.isFinite()) return listOf(v)
            }
            else -> Unit
        }
    }
    return emptyList()
}

private fun extractIntradayHrBins(ctx: CardContext, bucketSec: Long = INTRADAY_BUCKET_SEC): TreeMap<Long, Double> {
    val rawBuckets = HashMap<Long, ArrayList<Double>>()
    for (ev in ctx.events) {
        if (ev.tag != TAG_GREEN_IBI_QUALITY && ev.tag != TAG_IBI_EVENT) continue
        val json = ev.json ?: continue
        val unix = ctx.unixOf(ev) ?: continue
        val bucket = Math.floorDiv(unix, bucketSec)

        val hrs = extractJsonDoubles(json, "hr_bpm", "bpm", "hr")
            .filter { it in MIN_PHYSIO_BPM..MAX_PHYSIO_BPM }
        if (hrs.isNotEmpty()) {
            rawBuckets.getOrPut(bucket) { ArrayList() }.addAll(hrs)
        } else {
            val ibis = extractJsonDoubles(json, "ibi_ms", "ibi", "ibis")
                .filter { it in MIN_PHYSIO_IBI_MS..MAX_PHYSIO_IBI_MS }
            if (ibis.isNotEmpty()) {
                val list = rawBuckets.getOrPut(bucket) { ArrayList() }
                for (ibi in ibis) {
                    val bpm = 60_000.0 / ibi
                    if (bpm in MIN_PHYSIO_BPM..MAX_PHYSIO_BPM) list.add(bpm)
                }
            }
        }
    }

    val medians = TreeMap<Long, Double>()
    for ((bucket, vals) in rawBuckets) {
        exactMedian(vals)?.let { medians[bucket] = it }
    }
    return medians
}

/**
 * Card 11: Intraday Live HR vs Motion Coupling (works on Day 1!).
 * Priority:
 * 1. Raw 5-min bins: tag 128/96 HR paired with tag 80 MET (`met[]`, 60s per sample)
 * 2. Raw 5-min bins: tag 128/96 HR paired with tag 71 motion (`motion_seconds`, fallback `low_intensity`)
 * 3. Summary fallback: `hourlyHrRaw` hourly median HR paired with `summary.activityProfile` hourly mean MET
 */
fun buildLiveHrMotionCoupling(ctx: CardContext): LiveCouplingResult {
    val hrBins = extractIntradayHrBins(ctx)

    // 1. Tag 80 activity_information MET array
    val metBuckets = HashMap<Long, ArrayList<Double>>()
    for (ev in ctx.events) {
        if (ev.tag != TAG_ACTIVITY_INFO) continue
        val json = ev.json ?: continue
        val unix = ctx.unixOf(ev) ?: continue
        val mets = extractJsonDoubles(json, "met")
        mets.forEachIndexed { idx, met ->
            if (met.isFinite() && met in 0.5..25.0) {
                val sampleUnix = unix + idx * 60L
                val bucket = Math.floorDiv(sampleUnix, INTRADAY_BUCKET_SEC)
                metBuckets.getOrPut(bucket) { ArrayList() }.add(met)
            }
        }
    }
    val metPairs = ArrayList<ScatterDatum>()
    for ((bucket, hr) in hrBins) {
        val vals = metBuckets[bucket] ?: continue
        if (vals.isNotEmpty()) {
            metPairs.add(ScatterDatum("b$bucket", vals.sum() / vals.size.toDouble(), hr))
        }
    }
    if (metPairs.size >= MIN_LINK_PAIRS) {
        val stats = computeBivariateLink(metPairs.map { it.x to it.y }, MIN_LINK_PAIRS)
        val baselineAtRest = stats.ols?.let { it.intercept + it.slope * 1.0 }
        return LiveCouplingResult(
            state = CardState.Ready,
            sourceMode = "5-min raw MET + HR",
            xLabel = "Activity MET",
            xUnit = "MET",
            yLabel = "Heart rate",
            yUnit = "bpm",
            slopeUnitLabel = "bpm / +1 MET",
            slopeValue = stats.ols?.slope,
            baselineInterceptBpm = baselineAtRest,
            points = downsampleUniform(metPairs, MAX_SCATTER_POINTS),
            stats = stats,
        )
    }

    // 2. Tag 71 motion_event motion_seconds (or low_intensity)
    val motionSecBuckets = HashMap<Long, ArrayList<Double>>()
    val lowIntBuckets = HashMap<Long, ArrayList<Double>>()
    for (ev in ctx.events) {
        if (ev.tag != TAG_MOTION_EVENT) continue
        val unix = ctx.unixOf(ev) ?: continue
        val bucket = Math.floorDiv(unix, INTRADAY_BUCKET_SEC)
        ev.num("motion_seconds")?.takeIf { it.isFinite() && it in 0.0..60.0 }?.let {
            motionSecBuckets.getOrPut(bucket) { ArrayList() }.add(it)
        }
        ev.num("low_intensity")?.takeIf { it.isFinite() && it >= 0.0 }?.let {
            lowIntBuckets.getOrPut(bucket) { ArrayList() }.add(it)
        }
    }
    val motionPairs = ArrayList<ScatterDatum>()
    for ((bucket, hr) in hrBins) {
        val vals = motionSecBuckets[bucket] ?: continue
        if (vals.isNotEmpty()) {
            motionPairs.add(ScatterDatum("b$bucket", vals.sum() / vals.size.toDouble(), hr))
        }
    }
    if (motionPairs.size >= MIN_LINK_PAIRS) {
        val stats = computeBivariateLink(motionPairs.map { it.x to it.y }, MIN_LINK_PAIRS)
        return LiveCouplingResult(
            state = CardState.Ready,
            sourceMode = "5-min raw motion + HR",
            xLabel = "Motion sec / 30s",
            xUnit = "s",
            yLabel = "Heart rate",
            yUnit = "bpm",
            slopeUnitLabel = "bpm / +10s motion",
            slopeValue = stats.ols?.slope?.times(10.0),
            baselineInterceptBpm = stats.ols?.intercept,
            points = downsampleUniform(motionPairs, MAX_SCATTER_POINTS),
            stats = stats,
        )
    }

    val lowIntPairs = ArrayList<ScatterDatum>()
    for ((bucket, hr) in hrBins) {
        val vals = lowIntBuckets[bucket] ?: continue
        if (vals.isNotEmpty()) {
            lowIntPairs.add(ScatterDatum("b$bucket", vals.sum() / vals.size.toDouble(), hr))
        }
    }
    if (lowIntPairs.size >= MIN_LINK_PAIRS) {
        val stats = computeBivariateLink(lowIntPairs.map { it.x to it.y }, MIN_LINK_PAIRS)
        return LiveCouplingResult(
            state = CardState.Ready,
            sourceMode = "5-min raw intensity + HR",
            xLabel = "Motion intensity",
            xUnit = "idx",
            yLabel = "Heart rate",
            yUnit = "bpm",
            slopeUnitLabel = "bpm / +10 idx",
            slopeValue = stats.ols?.slope?.times(10.0),
            baselineInterceptBpm = stats.ols?.intercept,
            points = downsampleUniform(lowIntPairs, MAX_SCATTER_POINTS),
            stats = stats,
        )
    }

    // 3. Fallback: hourlyHrRaw median HR paired with summary.activityProfile hourly mean MET-above-rest
    val hourlyPairs = ArrayList<ScatterDatum>()
    val decodedHr = decodeHourlyHr(ctx.hourlyHrRaw)
    if (decodedHr != null && ctx.summary.activityProfile.isNotEmpty()) {
        val profileByDayHour = HashMap<Pair<String, Int>, Double>()
        for ((day, prof) in ctx.summary.activityProfile) {
            if (prof.isEmpty()) continue
            val sums = DoubleArray(24)
            val cnts = IntArray(24)
            for (i in prof.indices) {
                val m = prof[i]
                if (!m.isFinite() || m < 0.0) continue
                val h = ((i * 24) / prof.size).coerceIn(0, 23)
                sums[h] += m
                cnts[h]++
            }
            for (h in 0..23) {
                if (cnts[h] > 0) profileByDayHour[day to h] = sums[h] / cnts[h].toDouble()
            }
        }
        val sortedBins = decodedHr.bins.sortedWith(compareBy({ it.ymd }, { it.hour }, { it.minute }))
        for (bin in sortedBins) {
            val bpm = bin.median?.takeIf { it.isFinite() && it in MIN_PHYSIO_BPM..MAX_PHYSIO_BPM } ?: continue
            val metAbove = profileByDayHour[bin.ymd to bin.hour] ?: continue
            hourlyPairs.add(ScatterDatum("${bin.ymd} %02d:00".format(bin.hour), metAbove, bpm))
        }
    }
    if (hourlyPairs.size >= MIN_LINK_PAIRS) {
        val stats = computeBivariateLink(hourlyPairs.map { it.x to it.y }, MIN_LINK_PAIRS)
        return LiveCouplingResult(
            state = CardState.Ready,
            sourceMode = "hourly HR + activity profile",
            xLabel = "Active MET above rest",
            xUnit = "MET",
            yLabel = "Heart rate",
            yUnit = "bpm",
            slopeUnitLabel = "bpm / +1 MET",
            slopeValue = stats.ols?.slope,
            baselineInterceptBpm = stats.ols?.intercept,
            points = downsampleUniform(hourlyPairs, MAX_SCATTER_POINTS),
            stats = stats,
        )
    }

    val bestHave = maxOf(metPairs.size, motionPairs.size, lowIntPairs.size, hourlyPairs.size)
    return LiveCouplingResult(
        state = CardState.gate("paired 5-min HR and motion windows", bestHave, MIN_LINK_PAIRS),
        sourceMode = "waiting for live HR + motion",
        xLabel = "Activity MET",
        xUnit = "MET",
        yLabel = "Heart rate",
        yUnit = "bpm",
        slopeUnitLabel = "bpm / +1 MET",
        slopeValue = null,
        baselineInterceptBpm = null,
        points = emptyList(),
        stats = computeBivariateLink(emptyList(), MIN_LINK_PAIRS),
    )
}

/**
 * Card 12: Intraday Live Heart Rate vs Skin Temperature Coupling (works on Day 1!).
 * Priority:
 * 1. Raw 5-min bins: tag 128/96 HR paired with tag 70 (`temp_event` warmest valid thermistor) and
 *    tag 105 (`temp_period`) converted to °F via [Units.cToF]
 * 2. Overnight series fallback: latest primary [NightRow.series] aligned `hr` and `temp` lanes
 */
fun buildLiveHrTempCoupling(ctx: CardContext): LiveCouplingResult {
    val hrBins = extractIntradayHrBins(ctx)
    val tempBucketsF = HashMap<Long, ArrayList<Double>>()

    for (ev in ctx.events) {
        val json = ev.json ?: continue
        when (ev.tag) {
            TAG_TEMP_EVENT -> {
                val unix = ctx.unixOf(ev) ?: continue
                val maxSkinC = extractJsonDoubles(json, "temps_c", "temp_c", "temp", "temperature")
                    .filter { it in MIN_PHYSIO_TEMP_C..MAX_PHYSIO_TEMP_C }
                    .maxOrNull() ?: continue
                val bucket = Math.floorDiv(unix, INTRADAY_BUCKET_SEC)
                tempBucketsF.getOrPut(bucket) { ArrayList() }.add(Units.cToF(maxSkinC))
            }
            TAG_TEMP_PERIOD -> {
                val unix = ctx.unixOf(ev) ?: continue
                val readings = extractJsonDoubles(json, "temps_c", "temp_c", "temp", "temperature")
                readings.forEachIndexed { idx, c ->
                    if (c in MIN_PHYSIO_TEMP_C..MAX_PHYSIO_TEMP_C) {
                        val bucket = Math.floorDiv(unix + idx.toLong(), INTRADAY_BUCKET_SEC)
                        tempBucketsF.getOrPut(bucket) { ArrayList() }.add(Units.cToF(c))
                    }
                }
            }
        }
    }

    val rawPairs = ArrayList<ScatterDatum>()
    for ((bucket, hr) in hrBins) {
        val temps = tempBucketsF[bucket] ?: continue
        val medF = exactMedian(temps) ?: continue
        rawPairs.add(ScatterDatum("b$bucket", medF, hr))
    }

    if (rawPairs.size >= MIN_LINK_PAIRS) {
        val stats = computeBivariateLink(rawPairs.map { it.x to it.y }, MIN_LINK_PAIRS)
        return LiveCouplingResult(
            state = CardState.Ready,
            sourceMode = "5-min raw skin temp + HR",
            xLabel = "Skin temperature",
            xUnit = "°F",
            yLabel = "Heart rate",
            yUnit = "bpm",
            slopeUnitLabel = "bpm / +1°F",
            slopeValue = stats.ols?.slope,
            baselineInterceptBpm = stats.ols?.let { it.intercept + it.slope * 95.0 },
            points = downsampleUniform(rawPairs, MAX_SCATTER_POINTS),
            stats = stats,
        )
    }

    // Fallback: latest primary night with paired raw NightSeries hr & temp lanes
    val data = buildAlignedData(ctx.summary)
    val seriesNight = data.primaryNights.values.lastOrNull { n ->
        val s = n.series
        s != null && s.hr.size >= MIN_LINK_PAIRS && s.temp.size >= MIN_LINK_PAIRS
    }
    val nightSeriesPairs = ArrayList<ScatterDatum>()
    if (seriesNight?.series != null) {
        val hrs = seriesNight.series.hr
        val temps = seriesNight.series.temp
        val m = min(hrs.size, temps.size)
        for (i in 0 until m) {
            val hIdx = if (m == hrs.size) i else ((i.toDouble() / (m - 1)) * (hrs.size - 1)).roundToInt()
            val tIdx = if (m == temps.size) i else ((i.toDouble() / (m - 1)) * (temps.size - 1)).roundToInt()
            val hr = hrs[hIdx]
            val tc = temps[tIdx]
            if (hr.isFinite() && hr in MIN_PHYSIO_BPM..MAX_PHYSIO_BPM &&
                tc.isFinite() && tc in MIN_PHYSIO_TEMP_C..MAX_PHYSIO_TEMP_C
            ) {
                nightSeriesPairs.add(ScatterDatum("s$i", Units.cToF(tc), hr))
            }
        }
    }

    if (nightSeriesPairs.size >= MIN_LINK_PAIRS) {
        val stats = computeBivariateLink(nightSeriesPairs.map { it.x to it.y }, MIN_LINK_PAIRS)
        return LiveCouplingResult(
            state = CardState.Ready,
            sourceMode = "latest night HR + temp lanes",
            xLabel = "Skin temperature",
            xUnit = "°F",
            yLabel = "Heart rate",
            yUnit = "bpm",
            slopeUnitLabel = "bpm / +1°F",
            slopeValue = stats.ols?.slope,
            baselineInterceptBpm = stats.ols?.let { it.intercept + it.slope * 95.0 },
            points = downsampleUniform(nightSeriesPairs, MAX_SCATTER_POINTS),
            stats = stats,
        )
    }

    val bestHave = max(rawPairs.size, nightSeriesPairs.size)
    return LiveCouplingResult(
        state = CardState.gate("paired 5-min HR and skin temp windows", bestHave, MIN_LINK_PAIRS),
        sourceMode = "waiting for live HR + skin temp",
        xLabel = "Skin temperature",
        xUnit = "°F",
        yLabel = "Heart rate",
        yUnit = "bpm",
        slopeUnitLabel = "bpm / +1°F",
        slopeValue = null,
        baselineInterceptBpm = null,
        points = emptyList(),
        stats = computeBivariateLink(emptyList(), MIN_LINK_PAIRS),
    )
}

// ── 13. Lag-0 vs Lag-1 Cross-Correlation Explorer ───────────────────────────────────────────

data class LagPairComparison(
    val id: String,
    val label: String,
    val lag0Detail: String,
    val lag1Detail: String,
    val lag0: BivariateLinkStats,
    val lag1: BivariateLinkStats,
    val dominantLag: String, // "same day" | "next day" | "similar" | "insufficient"
)

data class LagExplorerResult(
    val state: CardState,
    val pairs: List<LagPairComparison>,
    val readyPairCount: Int,
    val maxMinLagN: Int,
)

fun buildLagExplorer(summary: Summary): LagExplorerResult =
    buildLagExplorer(buildAlignedData(summary))

private fun buildLagExplorer(data: AlignedData): LagExplorerResult {
    val stepsHrv0 = ArrayList<Pair<Double, Double>>()
    val stepsHrv1 = ArrayList<Pair<Double, Double>>()
    val stepsRhr0 = ArrayList<Pair<Double, Double>>()
    val stepsRhr1 = ArrayList<Pair<Double, Double>>()
    val calSleep0 = ArrayList<Pair<Double, Double>>()
    val calSleep1 = ArrayList<Pair<Double, Double>>()
    val sleepSteps0 = ArrayList<Pair<Double, Double>>()
    val sleepSteps1 = ArrayList<Pair<Double, Double>>()

    for ((day, stat) in data.activityByDay) {
        val steps = stat.steps?.takeIf(::isNonNegFinite)
        val cal = stat.activeKcal?.takeIf(::isNonNegFinite)
        val tonight = data.primaryNights[day.plusDays(1)]
        val nextNight = data.primaryNights[day.plusDays(2)]

        if (steps != null) {
            tonight?.hrvMs?.takeIf(::isPosFinite)?.let { stepsHrv0.add(steps to it) }
            nextNight?.hrvMs?.takeIf(::isPosFinite)?.let { stepsHrv1.add(steps to it) }
            tonight?.rhr?.takeIf(::isPosFinite)?.let { stepsRhr0.add(steps to it) }
            nextNight?.rhr?.takeIf(::isPosFinite)?.let { stepsRhr1.add(steps to it) }
        }
        if (cal != null) {
            tonight?.inBedH?.takeIf(::isPosFinite)?.let { calSleep0.add(cal to it) }
            nextNight?.inBedH?.takeIf(::isPosFinite)?.let { calSleep1.add(cal to it) }
        }
    }

    for ((day, night) in data.primaryNights) {
        val inBed = night.inBedH?.takeIf(::isPosFinite) ?: continue
        data.activityByDay[day]?.steps?.takeIf(::isNonNegFinite)?.let { sleepSteps0.add(inBed to it) }
        data.activityByDay[day.plusDays(1)]?.steps?.takeIf(::isNonNegFinite)?.let { sleepSteps1.add(inBed to it) }
    }

    fun makeComparison(
        id: String,
        label: String,
        lag0Detail: String,
        lag1Detail: String,
        p0: List<Pair<Double, Double>>,
        p1: List<Pair<Double, Double>>,
    ): LagPairComparison {
        val s0 = computeBivariateLink(p0, MIN_LINK_PAIRS)
        val s1 = computeBivariateLink(p1, MIN_LINK_PAIRS)
        val r0 = s0.spearmanRho ?: s0.pearsonR
        val r1 = s1.spearmanRho ?: s1.pearsonR
        val dominant = when {
            r0 == null || r1 == null -> "insufficient"
            abs(r0) >= abs(r1) + 0.08 -> "same day"
            abs(r1) >= abs(r0) + 0.08 -> "next day"
            else -> "similar"
        }
        return LagPairComparison(id, label, lag0Detail, lag1Detail, s0, s1, dominant)
    }

    val comparisons = listOf(
        makeComparison(
            id = "steps_hrv",
            label = "Steps -> HRV",
            lag0Detail = "Tonight (D+1)",
            lag1Detail = "Carry-over (D+2)",
            p0 = stepsHrv0,
            p1 = stepsHrv1,
        ),
        makeComparison(
            id = "steps_rhr",
            label = "Steps -> RHR",
            lag0Detail = "Tonight (D+1)",
            lag1Detail = "Carry-over (D+2)",
            p0 = stepsRhr0,
            p1 = stepsRhr1,
        ),
        makeComparison(
            id = "cal_sleep",
            label = "Active cal -> Sleep",
            lag0Detail = "Tonight (D+1)",
            lag1Detail = "Carry-over (D+2)",
            p0 = calSleep0,
            p1 = calSleep1,
        ),
        makeComparison(
            id = "sleep_steps",
            label = "Sleep -> Steps",
            lag0Detail = "Same day (D)",
            lag1Detail = "Following day (D+1)",
            p0 = sleepSteps0,
            p1 = sleepSteps1,
        ),
    )

    val maxMinLagN = comparisons.maxOfOrNull { min(it.lag0.n, it.lag1.n) } ?: 0
    val readyCount = comparisons.count { min(it.lag0.n, it.lag1.n) >= MIN_LINK_PAIRS }

    return LagExplorerResult(
        state = CardState.gate("lagged day pairs", maxMinLagN, MIN_LINK_PAIRS),
        pairs = comparisons,
        readyPairCount = readyCount,
        maxMinLagN = maxMinLagN,
    )
}

// ── Unified Screen Bundle ───────────────────────────────────────────────────────────────────

data class LinksBundle(
    val strongestLinks: StrongestLinksResult,
    val correlationMatrix: CorrelationMatrixResult,
    val activityToRecovery: ActivityToRecoveryResult,
    val activityToSleep: ActivityToSleepResult,
    val bedtimeToRecovery: BedtimeToRecoveryResult,
    val sleepToNextActivity: SleepToNextActivityResult,
    val thermalCardiac: ThermalCardiacResult,
    val activityExperiment: Nof1ExperimentResult,
    val bedtimeExperiment: Nof1ExperimentResult,
    val sleepThresholdExperiment: Nof1ExperimentResult,
    val liveHrMotion: LiveCouplingResult,
    val liveHrTemp: LiveCouplingResult,
    val lagExplorer: LagExplorerResult,
)

/** Builds all 13 Links domain engines in one aligned pass over [CardContext]. */
fun buildLinksBundle(ctx: CardContext): LinksBundle {
    val aligned = buildAlignedData(ctx.summary)
    return LinksBundle(
        strongestLinks = buildStrongestLinks(aligned),
        correlationMatrix = buildCorrelationMatrix(aligned),
        activityToRecovery = buildActivityToRecovery(aligned),
        activityToSleep = buildActivityToSleep(aligned),
        bedtimeToRecovery = buildBedtimeToRecovery(aligned),
        sleepToNextActivity = buildSleepToNextActivity(aligned),
        thermalCardiac = buildThermalCardiacCoupling(aligned),
        activityExperiment = buildActivityRecoveryExperiment(aligned, DEFAULT_BOOTSTRAP_ITERS),
        bedtimeExperiment = buildBedtimeRecoveryExperiment(aligned, DEFAULT_BOOTSTRAP_ITERS),
        sleepThresholdExperiment = buildSleepThresholdExperiment(aligned, DEFAULT_BOOTSTRAP_ITERS),
        liveHrMotion = buildLiveHrMotionCoupling(ctx),
        liveHrTemp = buildLiveHrTempCoupling(ctx),
        lagExplorer = buildLagExplorer(aligned),
    )
}

internal fun formatClockHourCompact(shiftedHour: Double): String {
    val wrapped = wrapClockHour(shiftedHour)
    val totalMin = (wrapped * 60.0).roundToInt() % (24 * 60)
    return "%02d:%02d".format(totalMin / 60, totalMin % 60)
}
