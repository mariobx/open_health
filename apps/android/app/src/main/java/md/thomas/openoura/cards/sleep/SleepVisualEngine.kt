package md.thomas.openoura.cards.sleep

import md.thomas.openoura.aggregations.parseClockHour
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import java.util.TreeMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// ── Pure JVM visual analytics engines for Sleep domain graphs ───────────────────────────────
// Zero Android or Compose imports so every model stays deterministic under JVM unit tests.

const val SLEEP_STREAM_MIN_NIGHTS = 3
const val SLEEP_TRANSITIONS_MIN_EPOCHS = 60
const val RESTLESSNESS_MIN_EPOCHS = 12

// ── Widget 6: Multi-Night Sleep Architecture Stacked Area / Streamgraph ─────────────────────
// Carskadon 2011 · Ohayon 2004

enum class SleepStreamWindow(val label: String) {
    D7("7D"),
    D30("30D"),
    D90("90D"),
    ALL("ALL"),
}

enum class SleepStreamMode(val label: String) {
    HOURS("Hours"),
    SHARE_PCT("Share %"),
}

data class SleepStreamPoint(
    val date: String,            // "YYYY-MM-DD" or bucket label e.g. "2024-03-04" / "2024-03"
    val shortLabel: String,      // compact label for callout / axis
    val nightsInBucket: Int,     // 1 for daily, >=1 for weekly/monthly aggregated ALL view
    val totalHours: Double,
    val deepHours: Double,
    val remHours: Double,
    val lightHours: Double,
    val wakeHours: Double,
    val deepPct: Double,         // normalized so deep + rem + light + wake == 100
    val remPct: Double,
    val lightPct: Double,
    val wakePct: Double,
) {
    val restorativeHours: Double get() = deepHours + remHours
    val restorativePct: Double get() = deepPct + remPct
}

data class SleepStreamSlice(
    val window: SleepStreamWindow,
    val points: List<SleepStreamPoint>,
    val totalNightsRepresented: Int,
    val isBucketed: Boolean,
    val bucketUnitLabel: String, // "night", "week", "month"
    val meanTotalHours: Double,
    val meanDeepPct: Double,
    val meanRemPct: Double,
    val meanLightPct: Double,
    val meanWakePct: Double,
    val meanRestorativePct: Double,
    val maxTotalHours: Double,
)

data class SleepArchitectureStreamResult(
    val state: CardState,
    val stagedNightsCount: Int,
    val sleepNeedHours: Double,
    val allNights: List<SleepStreamPoint>,
    val recent7RestorativePct: Double?,
    val recent7RestorativeHours: Double?,
    val restorativePctDeltaVsPrior7: Double?,
)

fun computeSleepArchitectureStream(summary: Summary): SleepArchitectureStreamResult {
    val primaries = primaryNightsChronological(summary)
    val points = ArrayList<SleepStreamPoint>(primaries.size)

    for ((wakeDate, night) in primaries) {
        val extracted = extractNormalizedStagePoint(wakeDate, night) ?: continue
        points.add(extracted)
    }

    val sleepNeedH = summary.sleepDebt
        ?.takeIf { it.valid && it.needH.isFinite() && it.needH in 5.0..11.0 }
        ?.needH ?: 8.0

    val gate = CardState.gate("staged nights", points.size, SLEEP_STREAM_MIN_NIGHTS)
    if (points.isEmpty()) {
        return SleepArchitectureStreamResult(
            state = gate,
            stagedNightsCount = 0,
            sleepNeedHours = sleepNeedH,
            allNights = emptyList(),
            recent7RestorativePct = null,
            recent7RestorativeHours = null,
            restorativePctDeltaVsPrior7 = null,
        )
    }

    val recent7 = points.takeLast(7)
    val recent7RestPct = sleepMean(recent7.map { it.restorativePct })
    val recent7RestH = sleepMean(recent7.map { it.restorativeHours })

    val prior7Delta = if (points.size >= 8 && recent7RestPct != null) {
        val priorSlice = points.dropLast(7).takeLast(7)
        val priorMean = sleepMean(priorSlice.map { it.restorativePct })
        if (priorMean != null) recent7RestPct - priorMean else null
    } else {
        null
    }

    return SleepArchitectureStreamResult(
        state = gate,
        stagedNightsCount = points.size,
        sleepNeedHours = sleepNeedH,
        allNights = points,
        recent7RestorativePct = recent7RestPct,
        recent7RestorativeHours = recent7RestH,
        restorativePctDeltaVsPrior7 = prior7Delta,
    )
}

fun sliceArchitectureStream(
    result: SleepArchitectureStreamResult,
    window: SleepStreamWindow,
): SleepStreamSlice {
    val all = result.allNights
    if (all.isEmpty()) {
        return SleepStreamSlice(
            window = window,
            points = emptyList(),
            totalNightsRepresented = 0,
            isBucketed = false,
            bucketUnitLabel = "night",
            meanTotalHours = 0.0,
            meanDeepPct = 0.0,
            meanRemPct = 0.0,
            meanLightPct = 0.0,
            meanWakePct = 0.0,
            meanRestorativePct = 0.0,
            maxTotalHours = 8.0,
        )
    }

    val rawSlice = when (window) {
        SleepStreamWindow.D7 -> all.takeLast(7)
        SleepStreamWindow.D30 -> all.takeLast(30)
        SleepStreamWindow.D90 -> all.takeLast(90)
        SleepStreamWindow.ALL -> all
    }

    val (displayPoints, isBucketed, unitLabel) = if (window == SleepStreamWindow.ALL && rawSlice.size > 120) {
        val weekly = bucketStreamPointsByWeek(rawSlice)
        if (weekly.size > 160) {
            Triple(bucketStreamPointsByMonth(rawSlice), true, "month")
        } else {
            Triple(weekly, true, "week")
        }
    } else {
        Triple(rawSlice, false, "night")
    }

    val meanTotal = sleepMean(rawSlice.map { it.totalHours }) ?: 0.0
    val meanDeep = sleepMean(rawSlice.map { it.deepPct }) ?: 0.0
    val meanRem = sleepMean(rawSlice.map { it.remPct }) ?: 0.0
    val meanLight = sleepMean(rawSlice.map { it.lightPct }) ?: 0.0
    val meanWake = sleepMean(rawSlice.map { it.wakePct }) ?: 0.0
    val maxTotal = displayPoints.maxOfOrNull { it.totalHours }?.coerceAtLeast(1.0) ?: 8.0

    return SleepStreamSlice(
        window = window,
        points = displayPoints,
        totalNightsRepresented = rawSlice.size,
        isBucketed = isBucketed,
        bucketUnitLabel = unitLabel,
        meanTotalHours = meanTotal,
        meanDeepPct = meanDeep,
        meanRemPct = meanRem,
        meanLightPct = meanLight,
        meanWakePct = meanWake,
        meanRestorativePct = meanDeep + meanRem,
        maxTotalHours = maxTotal,
    )
}

private fun extractNormalizedStagePoint(wakeDate: LocalDate, night: NightRow): SleepStreamPoint? {
    var deep = night.deepPct?.takeIf { it.isFinite() && it in 0.0..100.0 }
    var rem = night.remPct?.takeIf { it.isFinite() && it in 0.0..100.0 }
    var light = night.lightPct?.takeIf { it.isFinite() && it in 0.0..100.0 }
    var wake = night.wakePct?.takeIf { it.isFinite() && it in 0.0..100.0 }

    val hasPctFields = deep != null && rem != null && light != null && (deep + rem + light) > 0.5
    if (!hasPctFields) {
        val validStages = night.stages?.filter { it in 1..4 }
        if (validStages != null && validStages.size >= 20) {
            val n = validStages.size.toDouble()
            deep = validStages.count { it == 1 } * 100.0 / n
            light = validStages.count { it == 2 } * 100.0 / n
            rem = validStages.count { it == 3 } * 100.0 / n
            wake = validStages.count { it == 4 } * 100.0 / n
        } else {
            return null
        }
    }

    val dRaw = deep ?: 0.0
    val rRaw = rem ?: 0.0
    val lRaw = light ?: 0.0
    val wRaw = wake ?: 0.0
    val sumRaw = dRaw + rRaw + lRaw + wRaw
    if (sumRaw <= 1e-6) return null

    val totalH = night.inBedH?.takeIf { it.isFinite() && it in 0.5..24.0 }
        ?: night.metrics?.asleepMin?.takeIf { it.isFinite() && it > 10.0 }?.div(60.0)
        ?: night.stages?.takeIf { it.size >= 20 }?.let { it.size * 0.5 / 60.0 }
        ?: return null

    val deepPct = (dRaw / sumRaw) * 100.0
    val remPct = (rRaw / sumRaw) * 100.0
    val lightPct = (lRaw / sumRaw) * 100.0
    val wakePct = (wRaw / sumRaw) * 100.0

    val dateStr = wakeDate.toString()
    val shortLbl = if (dateStr.length >= 10) dateStr.substring(5) else dateStr

    return SleepStreamPoint(
        date = dateStr,
        shortLabel = shortLbl,
        nightsInBucket = 1,
        totalHours = totalH,
        deepHours = totalH * deepPct / 100.0,
        remHours = totalH * remPct / 100.0,
        lightHours = totalH * lightPct / 100.0,
        wakeHours = totalH * wakePct / 100.0,
        deepPct = deepPct,
        remPct = remPct,
        lightPct = lightPct,
        wakePct = wakePct,
    )
}

private fun bucketStreamPointsByWeek(points: List<SleepStreamPoint>): List<SleepStreamPoint> {
    val grouped = TreeMap<LocalDate, MutableList<SleepStreamPoint>>()
    for (p in points) {
        val d = parseIsoDay(p.date) ?: continue
        val monday = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        grouped.getOrPut(monday) { ArrayList() }.add(p)
    }
    return grouped.entries.map { (monday, list) ->
        averageStreamBucket(
            date = monday.toString(),
            shortLabel = "Wk ${monday.toString().substring(2, 10)}",
            items = list,
        )
    }
}

private fun bucketStreamPointsByMonth(points: List<SleepStreamPoint>): List<SleepStreamPoint> {
    val grouped = TreeMap<String, MutableList<SleepStreamPoint>>()
    for (p in points) {
        val ym = if (p.date.length >= 7) p.date.substring(0, 7) else p.date
        grouped.getOrPut(ym) { ArrayList() }.add(p)
    }
    return grouped.entries.map { (ym, list) ->
        averageStreamBucket(date = ym, shortLabel = ym, items = list)
    }
}

private fun averageStreamBucket(
    date: String,
    shortLabel: String,
    items: List<SleepStreamPoint>,
): SleepStreamPoint {
    val n = max(1, items.size).toDouble()
    val totalH = items.sumOf { it.totalHours } / n
    val deepH = items.sumOf { it.deepHours } / n
    val remH = items.sumOf { it.remHours } / n
    val lightH = items.sumOf { it.lightHours } / n
    val wakeH = items.sumOf { it.wakeHours } / n
    val sumH = max(1e-6, deepH + remH + lightH + wakeH)
    return SleepStreamPoint(
        date = date,
        shortLabel = shortLabel,
        nightsInBucket = items.size,
        totalHours = totalH,
        deepHours = deepH,
        remHours = remH,
        lightHours = lightH,
        wakeHours = wakeH,
        deepPct = deepH / sumH * 100.0,
        remPct = remH / sumH * 100.0,
        lightPct = lightH / sumH * 100.0,
        wakePct = wakeH / sumH * 100.0,
    )
}

// ── Widget 7: 4-Node Directed Markov Sleep Stage Transitions + Bout Persistence ─────────────
// Bianchi 2010 · Dijk 2009

enum class StageNode(val code: Int, val label: String) {
    DEEP(1, "Deep"),
    LIGHT(2, "Light"),
    REM(3, "REM"),
    WAKE(4, "Wake");

    val matrixIndex: Int get() = code - 1

    companion object {
        fun fromCode(code: Int): StageNode? = entries.firstOrNull { it.code == code }
    }
}

enum class TransitionPoolMode(val label: String) {
    LATEST("Latest"),
    POOL_7("7 Nights"),
}

data class StageTransitionEdge(
    val from: StageNode,
    val to: StageNode,
    val count: Int,
    val probability: Double,     // [0.0, 1.0] row-normalized P(to | from)
    val isWakeDisruption: Boolean,
)

data class StageBoutSummary(
    val stage: StageNode,
    val boutCount: Int,
    val meanBoutMin: Double?,
    val medianBoutMin: Double?,
    val longestBoutMin: Double?,
    val outgoingTransitions: Int,
    val outgoingEdges: List<StageTransitionEdge>, // sorted descending by probability
)

data class StageTransitionPool(
    val mode: TransitionPoolMode,
    val nightsCount: Int,
    val latestDate: String?,
    val totalTransitions: Int,
    val wakePullPct: Double,                 // % of all transitions ending in Wake
    val meanUnbrokenSleepBoutMin: Double?,   // mean contiguous NREM+REM run between wakes
    val edges: List<StageTransitionEdge>,    // all non-zero off-diagonal edges
    val stages: List<StageBoutSummary>,      // ordered DEEP, LIGHT, REM, WAKE
) {
    fun summaryFor(node: StageNode): StageBoutSummary =
        stages.first { it.stage == node }
}

data class SleepStageTransitionsResult(
    val state: CardState,
    val stagedNightsCount: Int,
    val latestNight: StageTransitionPool?,
    val pool7Nights: StageTransitionPool?,
    val allNightWakePulls: List<Pair<String, Double>> = emptyList(),
)

fun computeSleepStageTransitions(summary: Summary): SleepStageTransitionsResult {
    val primaries = primaryNightsChronological(summary)
    val qualifying = ArrayList<Pair<LocalDate, NightRow>>()

    for ((wakeDate, night) in primaries) {
        val raw = night.stages ?: continue
        val clean = raw.filter { it in 1..4 }
        if (clean.size < SLEEP_TRANSITIONS_MIN_EPOCHS) continue
        if (clean.count { it in 1..3 } < 2) continue
        qualifying.add(wakeDate to night)
    }

    val gate = CardState.gate("staged sleep night", qualifying.size, 1)
    if (qualifying.isEmpty()) {
        return SleepStageTransitionsResult(
            state = gate,
            stagedNightsCount = 0,
            latestNight = null,
            pool7Nights = null,
        )
    }

    val latest = buildTransitionPool(TransitionPoolMode.LATEST, listOf(qualifying.last()))
    val pool7 = if (qualifying.size >= 2) {
        buildTransitionPool(TransitionPoolMode.POOL_7, qualifying.takeLast(7))
    } else {
        null
    }

    val perNightWakePulls = qualifying.map { pair ->
        pair.first.toString() to buildTransitionPool(TransitionPoolMode.LATEST, listOf(pair)).wakePullPct
    }

    return SleepStageTransitionsResult(
        state = gate,
        stagedNightsCount = qualifying.size,
        latestNight = latest,
        pool7Nights = pool7,
        allNightWakePulls = perNightWakePulls,
    )
}

private fun buildTransitionPool(
    mode: TransitionPoolMode,
    nights: List<Pair<LocalDate, NightRow>>,
): StageTransitionPool {
    val matrix = Array(4) { IntArray(4) }
    val boutsByStage = Array(4) { ArrayList<Double>() }
    val asleepBouts = ArrayList<Double>()

    for ((_, night) in nights) {
        val clean = night.stages?.filter { it in 1..4 } ?: continue
        val firstSleep = clean.indexOfFirst { it in 1..3 }
        val lastSleep = clean.indexOfLast { it in 1..3 }
        if (firstSleep < 0 || lastSleep <= firstSleep) continue

        val inBedH = night.inBedH?.takeIf { it.isFinite() && it in 0.5..24.0 }
        val epochMin = if (inBedH != null && clean.isNotEmpty()) {
            (inBedH * 60.0 / clean.size.toDouble()).coerceIn(0.25, 2.0)
        } else {
            0.5
        }

        // Trim leading and trailing wake epochs (Bianchi 2010)
        val span = clean.subList(firstSleep, lastSleep + 1)

        var runStage = span[0]
        var runEpochs = 1
        var asleepRunEpochs = if (runStage in 1..3) 1 else 0

        for (i in 1 until span.size) {
            val code = span[i]
            if (code == runStage) {
                runEpochs++
            } else {
                boutsByStage[runStage - 1].add(runEpochs * epochMin)
                matrix[runStage - 1][code - 1]++
                runStage = code
                runEpochs = 1
            }

            if (code in 1..3) {
                asleepRunEpochs++
            } else if (asleepRunEpochs > 0) {
                asleepBouts.add(asleepRunEpochs * epochMin)
                asleepRunEpochs = 0
            }
        }
        boutsByStage[runStage - 1].add(runEpochs * epochMin)
        if (asleepRunEpochs > 0) {
            asleepBouts.add(asleepRunEpochs * epochMin)
        }
    }

    val allEdges = ArrayList<StageTransitionEdge>()
    var totalTransitions = 0
    var transitionsIntoWake = 0

    val summaries = StageNode.entries.map { fromNode ->
        val r = fromNode.matrixIndex
        var rowSum = 0
        for (c in 0..3) {
            if (c != r) rowSum += matrix[r][c]
        }
        totalTransitions += rowSum

        val outgoing = ArrayList<StageTransitionEdge>()
        for (toNode in StageNode.entries) {
            val c = toNode.matrixIndex
            if (c == r) continue
            val cnt = matrix[r][c]
            if (cnt > 0) {
                if (toNode == StageNode.WAKE) transitionsIntoWake += cnt
                val prob = if (rowSum > 0) cnt.toDouble() / rowSum.toDouble() else 0.0
                val edge = StageTransitionEdge(
                    from = fromNode,
                    to = toNode,
                    count = cnt,
                    probability = prob,
                    isWakeDisruption = toNode == StageNode.WAKE,
                )
                outgoing.add(edge)
                allEdges.add(edge)
            }
        }
        outgoing.sortByDescending { it.probability }

        val bouts = boutsByStage[r]
        StageBoutSummary(
            stage = fromNode,
            boutCount = bouts.size,
            meanBoutMin = sleepMean(bouts),
            medianBoutMin = sleepMedian(bouts),
            longestBoutMin = bouts.maxOrNull(),
            outgoingTransitions = rowSum,
            outgoingEdges = outgoing,
        )
    }

    val wakePullPct = if (totalTransitions > 0) {
        (transitionsIntoWake.toDouble() / totalTransitions.toDouble()) * 100.0
    } else {
        0.0
    }

    return StageTransitionPool(
        mode = mode,
        nightsCount = nights.size,
        latestDate = nights.lastOrNull()?.first?.toString(),
        totalTransitions = totalTransitions,
        wakePullPct = wakePullPct,
        meanUnbrokenSleepBoutMin = sleepMean(asleepBouts),
        edges = allEdges,
        stages = summaries,
    )
}

// ── Widget 8: Overnight Movement Spike Barcode + Stillness Consolidation Strip ──────────────
// Cole 1992 · Sadeh 2011

enum class MotionTier(val label: String) {
    QUIET("Calm stretch"),
    MINOR("Minor shift"),
    RESTLESS("Restless stir"),
    SPIKE("High motion spike"),
}

data class RestlessnessBin(
    val index: Int,
    val fractionOfNight: Double,  // [0.0, 1.0]
    val clockLabel: String,       // "HH:mm"
    val motionSeconds: Double,
    val tier: MotionTier,
)

data class OvernightRestlessnessResult(
    val state: CardState,
    val qualifyingNightsCount: Int,
    val latestDate: String?,
    val startClockLabel: String,
    val endClockLabel: String,
    val midClockLabel: String,
    val epochCount: Int,
    val epochDurationMin: Double,
    val quietThresholdSec: Double,
    val stillnessPct: Double?,
    val longestStillStretchMin: Double?,
    val restlessBursts: Int,
    val firstHalfMotionPct: Double?,
    val secondHalfMotionPct: Double?,
    val quarterMotionPcts: List<Double>, // length 4 (Q1..Q4)
    val peakMotionSec: Double?,
    val peakClockLabel: String?,
    val baselineStillnessPct: Double?,
    val stillnessDeltaPct: Double?,
    val bins: List<RestlessnessBin>,     // max-pooled <= 120 bars for crisp rendering
    val allNightStillness: List<Pair<String, Double>> = emptyList(),
)

fun computeOvernightRestlessness(summary: Summary): OvernightRestlessnessResult {
    val primaries = primaryNightsChronological(summary)
    val qualifying = ArrayList<Pair<LocalDate, NightRow>>()

    for ((wakeDate, night) in primaries) {
        val motion = night.series?.motion?.filter { it.isFinite() && it in 0.0..3600.0 } ?: continue
        if (motion.size < RESTLESSNESS_MIN_EPOCHS) continue
        qualifying.add(wakeDate to night)
    }

    val gate = CardState.gate("night with motion trace", qualifying.size, 1)
    if (qualifying.isEmpty()) {
        return OvernightRestlessnessResult(
            state = gate,
            qualifyingNightsCount = 0,
            latestDate = null,
            startClockLabel = "23:00",
            endClockLabel = "07:00",
            midClockLabel = "03:00",
            epochCount = 0,
            epochDurationMin = 0.0,
            quietThresholdSec = 2.0,
            stillnessPct = null,
            longestStillStretchMin = null,
            restlessBursts = 0,
            firstHalfMotionPct = null,
            secondHalfMotionPct = null,
            quarterMotionPcts = listOf(0.0, 0.0, 0.0, 0.0),
            peakMotionSec = null,
            peakClockLabel = null,
            baselineStillnessPct = null,
            stillnessDeltaPct = null,
            bins = emptyList(),
        )
    }

    val (latestDate, latestNight) = qualifying.last()
    val rawMotion = latestNight.series?.motion.orEmpty().filter { it.isFinite() && it in 0.0..3600.0 }
    val n = rawMotion.size

    val startHour = parseClockHour(latestNight.start) ?: 23.0
    val endHour = parseClockHour(latestNight.end)
    val inBedMin = latestNight.inBedH?.takeIf { it.isFinite() && it in 0.5..24.0 }?.times(60.0)
        ?: if (endHour != null) {
            var diffH = endHour - startHour
            if (diffH <= 0.0) diffH += 24.0
            diffH.coerceIn(0.5, 24.0) * 60.0
        } else {
            480.0
        }
    val dtMin = inBedMin / n.toDouble()

    val quietThreshold = computeQuietThreshold(rawMotion)
    val restlessThreshold = 10.0
    val spikeThreshold = 20.0

    var quietCount = 0
    var currQuietRun = 0
    var maxQuietRun = 0
    var restlessBursts = 0
    var inRestlessRun = false

    val quarterSums = DoubleArray(4)
    var totalMotionSum = 0.0
    var peakVal = -1.0
    var peakIdx = 0

    for (i in 0 until n) {
        val m = rawMotion[i]
        totalMotionSum += m
        val qIdx = ((i * 4) / n).coerceIn(0, 3)
        quarterSums[qIdx] += m

        if (m > peakVal) {
            peakVal = m
            peakIdx = i
        }

        if (m <= quietThreshold) {
            quietCount++
            currQuietRun++
            if (currQuietRun > maxQuietRun) maxQuietRun = currQuietRun
        } else {
            currQuietRun = 0
        }

        if (m > restlessThreshold) {
            if (!inRestlessRun) {
                restlessBursts++
                inRestlessRun = true
            }
        } else {
            inRestlessRun = false
        }
    }

    val stillnessPct = (quietCount.toDouble() / n.toDouble()) * 100.0
    val longestStillMin = maxQuietRun * dtMin
    val quarterPcts = if (totalMotionSum.isFinite() && totalMotionSum > 1e-9) {
        quarterSums.map { ((it / totalMotionSum) * 100.0).let { p -> if (p.isFinite()) p else 0.0 } }
    } else {
        listOf(0.0, 0.0, 0.0, 0.0)
    }
    val firstHalfPct = quarterPcts[0] + quarterPcts[1]
    val secondHalfPct = quarterPcts[2] + quarterPcts[3]

    // Strictly causal 14-night prior stillness baseline (when >= 5 total qualifying nights exist)
    val priorStillness = if (qualifying.size >= 5) {
        qualifying.dropLast(1).takeLast(14).mapNotNull { (_, priorNight) ->
            val pm = priorNight.series?.motion?.filter { it.isFinite() && it in 0.0..3600.0 }
            if (pm == null || pm.size < RESTLESSNESS_MIN_EPOCHS) null else computeStillnessPct(pm)
        }
    } else {
        emptyList()
    }
    val baselineStill = sleepMedian(priorStillness)
    val stillnessDelta = if (baselineStill != null) stillnessPct - baselineStill else null

    // Max-pool display bins to <= 120 bars so short tossing spikes are always visible
    val maxBins = 120
    val displayCount = min(n, maxBins)
    val bins = ArrayList<RestlessnessBin>(displayCount)
    for (b in 0 until displayCount) {
        val startI = (b * n) / displayCount
        val endI = max(startI + 1, ((b + 1) * n) / displayCount).coerceAtMost(n)
        var binPeak = 0.0
        for (i in startI until endI) {
            if (rawMotion[i] > binPeak) binPeak = rawMotion[i]
        }
        val frac = (b + 0.5) / displayCount.toDouble()
        val clockHm = formatHourOffsetHm(startHour, frac * inBedMin)
        bins.add(
            RestlessnessBin(
                index = b,
                fractionOfNight = frac,
                clockLabel = clockHm,
                motionSeconds = binPeak,
                tier = classifyMotionTier(binPeak, quietThreshold, restlessThreshold, spikeThreshold),
            )
        )
    }

    val peakFrac = (peakIdx + 0.5) / n.toDouble()

    val allNightStill = qualifying.mapNotNull { (d, qNight) ->
        val qMotion = qNight.series?.motion?.filter { it.isFinite() && it in 0.0..3600.0 }
        if (qMotion == null || qMotion.size < RESTLESSNESS_MIN_EPOCHS) null
        else d.toString() to computeStillnessPct(qMotion)
    }

    return OvernightRestlessnessResult(
        state = gate,
        qualifyingNightsCount = qualifying.size,
        latestDate = latestDate.toString(),
        startClockLabel = formatHourOffsetHm(startHour, 0.0),
        endClockLabel = formatHourOffsetHm(startHour, inBedMin),
        midClockLabel = formatHourOffsetHm(startHour, inBedMin * 0.5),
        epochCount = n,
        epochDurationMin = dtMin,
        quietThresholdSec = quietThreshold,
        stillnessPct = stillnessPct,
        longestStillStretchMin = longestStillMin,
        restlessBursts = restlessBursts,
        firstHalfMotionPct = firstHalfPct,
        secondHalfMotionPct = secondHalfPct,
        quarterMotionPcts = quarterPcts,
        peakMotionSec = peakVal.takeIf { it >= 0.0 },
        peakClockLabel = formatHourOffsetHm(startHour, peakFrac * inBedMin),
        baselineStillnessPct = baselineStill,
        stillnessDeltaPct = stillnessDelta,
        bins = bins,
        allNightStillness = allNightStill,
    )
}

private fun computeQuietThreshold(motion: List<Double>): Double {
    val sorted = motion.sorted()
    val p10 = sleepQuantile(sorted, 0.10) ?: 0.0
    return max(2.0, min(4.0, p10 + 1.5))
}

private fun computeStillnessPct(motion: List<Double>): Double {
    val thr = computeQuietThreshold(motion)
    val quiet = motion.count { it <= thr }
    return (quiet.toDouble() / motion.size.toDouble()) * 100.0
}

private fun classifyMotionTier(
    sec: Double,
    quietThr: Double,
    restlessThr: Double,
    spikeThr: Double,
): MotionTier = when {
    sec <= quietThr -> MotionTier.QUIET
    sec <= restlessThr -> MotionTier.MINOR
    sec <= spikeThr -> MotionTier.RESTLESS
    else -> MotionTier.SPIKE
}

private fun formatHourOffsetHm(startHour: Double, offsetMin: Double): String {
    if (!startHour.isFinite() || !offsetMin.isFinite()) return "--:--"
    val totalMin = Math.floorMod(Math.round(startHour * 60.0 + offsetMin), 1440L).toInt()
    return "%02d:%02d".format(totalMin / 60, totalMin % 60)
}
