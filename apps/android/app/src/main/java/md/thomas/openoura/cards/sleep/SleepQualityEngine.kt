package md.thomas.openoura.cards.sleep

import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import kotlin.math.max
import kotlin.math.min

// ── Sections 3 (Continuity) & 4 (Stages) pure-JVM engines ───────────────────────────────────
// Zero Android or Compose imports. Prefers Rust `NightRow.metrics` and falls back to smoothed
// `NightRow.stages` + `inBedH` cleanly whenever staging is present.

// ── Card 8: Sleep Efficiency & Time in Bed vs Asleep (Buysse 1989 / Ohayon 2017) ───────────

data class EfficiencyNightPoint(
    val date: String,
    val efficiencyPct: Double,
    val asleepMin: Double?,
    val inBedMin: Double?,
    val awakeInBedMin: Double?,
)

data class SleepEfficiencyResult(
    val state: CardState,
    val nightCount: Int,
    val meanEfficiencyPct: Double?,
    val latestEfficiencyPct: Double?,
    val meanAsleepMin: Double?,
    val meanInBedMin: Double?,
    val meanAwakeInBedMin: Double?,
    val meetingTargetCount: Int, // >= 85% (Ohayon 2017 / Buysse 1989)
    val lowEfficiencyCount: Int, // < 75%
    val status: String?, // "on target" | "borderline" | "below target" | null
    val recentPoints: List<EfficiencyNightPoint>,
    val allPoints: List<EfficiencyNightPoint> = recentPoints,
)

fun computeSleepEfficiency(summary: Summary): SleepEfficiencyResult {
    val primaries = primaryNightsChronological(summary)
    val points = ArrayList<EfficiencyNightPoint>()

    for ((wakeDate, night) in primaries) {
        val inBedMin = night.inBedH?.takeIf { it.isFinite() && it > 0.0 && it <= 24.0 }?.times(60.0)
        val metrics = resolveNightMetrics(night)
        val validStages = night.stages?.takeIf { it.size > 1 && it.all { c -> c in 1..4 } }

        val effPct: Double = when {
            night.efficiency != null && night.efficiency.isFinite() && night.efficiency in 1.0..100.0 ->
                night.efficiency
            metrics?.asleepMin != null && inBedMin != null && inBedMin > 0.0 ->
                ((metrics.asleepMin / inBedMin) * 100.0).coerceIn(0.0, 100.0)
            validStages != null -> {
                val asleepEpochs = validStages.count { it in 1..3 }
                ((asleepEpochs.toDouble() / validStages.size.toDouble()) * 100.0).coerceIn(0.0, 100.0)
            }
            else -> continue
        }

        val asleepMin = metrics?.asleepMin ?: inBedMin?.let { it * effPct / 100.0 }
        val awakeMin = if (inBedMin != null && asleepMin != null) {
            max(0.0, inBedMin - asleepMin)
        } else {
            null
        }

        points.add(
            EfficiencyNightPoint(
                date = wakeDate.toString(),
                efficiencyPct = effPct,
                asleepMin = asleepMin,
                inBedMin = inBedMin,
                awakeInBedMin = awakeMin,
            )
        )
    }

    val meanEff = sleepMean(points.map { it.efficiencyPct })
    val status = meanEff?.let {
        when {
            it >= 85.0 -> "on target"
            it >= 75.0 -> "borderline"
            else -> "below target"
        }
    }

    return SleepEfficiencyResult(
        state = CardState.gate("nights with sleep efficiency", have = points.size, need = 3),
        nightCount = points.size,
        meanEfficiencyPct = meanEff,
        latestEfficiencyPct = points.lastOrNull()?.efficiencyPct,
        meanAsleepMin = sleepMean(points.mapNotNull { it.asleepMin }),
        meanInBedMin = sleepMean(points.mapNotNull { it.inBedMin }),
        meanAwakeInBedMin = sleepMean(points.mapNotNull { it.awakeInBedMin }),
        meetingTargetCount = points.count { it.efficiencyPct >= 85.0 - 1e-9 },
        lowEfficiencyCount = points.count { it.efficiencyPct < 75.0 - 1e-9 },
        status = status,
        recentPoints = points.takeLast(14),
        allPoints = points,
    )
}

// ── Card 9: Sleep Onset Latency (SOL) & Wake After Sleep Onset (WASO) (Ohayon 2017) ─────────

data class SolWasoPoint(
    val date: String,
    val solMin: Double,
    val wasoMin: Double,
) {
    val totalWakeMin: Double get() = solMin + wasoMin
}

data class LatencyAndWasoResult(
    val state: CardState,
    val nightCount: Int,
    val meanSolMin: Double?,
    val meanWasoMin: Double?,
    val medianSolMin: Double?,
    val medianWasoMin: Double?,
    val solGoodLimitMin: Double,   // 30 min (Ohayon 2017 NSF consensus)
    val solIdealLimitMin: Double,  // 15 min
    val wasoGoodLimitMin: Double,  // 20 min (<65y) or 30 min (>=65y)
    val wasoElevatedMin: Double,   // 41 min (<65y) or 51 min (>=65y)
    val solWithinGoodCount: Int,
    val wasoWithinGoodCount: Int,
    val solStatus: String?,        // "fast" | "good" | "elevated" | null
    val wasoStatus: String?,       // "good" | "moderate" | "elevated" | null
    val recentPoints: List<SolWasoPoint>,
    val allPoints: List<SolWasoPoint> = recentPoints,
)

fun computeLatencyAndWaso(summary: Summary): LatencyAndWasoResult {
    val age = summary.profile?.age?.takeIf { it.isFinite() && it in 5.0..120.0 }
    val olderAdult = age != null && age >= 65.0
    val wasoGood = if (olderAdult) 30.0 else 20.0
    val wasoElevated = if (olderAdult) 51.0 else 41.0
    val solIdeal = 15.0
    val solGood = 30.0

    val primaries = primaryNightsChronological(summary)
    val points = ArrayList<SolWasoPoint>()

    for ((wakeDate, night) in primaries) {
        val m = resolveNightMetrics(night) ?: continue
        val sol = m.solMin ?: continue
        val waso = m.wasoMin ?: continue
        points.add(SolWasoPoint(date = wakeDate.toString(), solMin = sol, wasoMin = waso))
    }

    val meanSol = sleepMean(points.map { it.solMin })
    val meanWaso = sleepMean(points.map { it.wasoMin })

    val solStatus = meanSol?.let {
        when {
            it <= solIdeal -> "fast"
            it <= solGood -> "good"
            else -> "elevated"
        }
    }
    val wasoStatus = meanWaso?.let {
        when {
            it <= wasoGood -> "good"
            it < wasoElevated -> "moderate"
            else -> "elevated"
        }
    }

    return LatencyAndWasoResult(
        state = CardState.gate("staged nights", have = points.size, need = 3),
        nightCount = points.size,
        meanSolMin = meanSol,
        meanWasoMin = meanWaso,
        medianSolMin = sleepMedian(points.map { it.solMin }),
        medianWasoMin = sleepMedian(points.map { it.wasoMin }),
        solGoodLimitMin = solGood,
        solIdealLimitMin = solIdeal,
        wasoGoodLimitMin = wasoGood,
        wasoElevatedMin = wasoElevated,
        solWithinGoodCount = points.count { it.solMin <= solGood + 1e-9 },
        wasoWithinGoodCount = points.count { it.wasoMin <= wasoGood + 1e-9 },
        solStatus = solStatus,
        wasoStatus = wasoStatus,
        recentPoints = points.takeLast(14),
        allPoints = points,
    )
}

// ── Card 10: Sleep Continuity, Awakenings & Fragmentation (Swihart 2008 / Haba-Rubio 2004) ──

data class FragmentationNightPoint(
    val date: String,
    val fragIndex: Double,    // stage transitions per hour of asleep time
    val awakenings: Int,      // discrete wake bouts >= ~1 min inside sleep span
    val longAwakenings5m: Int?, // optional wake bouts >= 5 min when stages are present
)

data class SleepFragmentationResult(
    val state: CardState,
    val nightCount: Int,
    val meanFragIndex: Double?,
    val meanAwakenings: Double?,
    val meanLongAwakenings5m: Double?,
    val quietestNight: FragmentationNightPoint?,
    val mostFragmentedNight: FragmentationNightPoint?,
    val normLow: Double,  // 7.7 /h (Swihart 2008 / Laffan 2010 community IQR)
    val normHigh: Double, // 13.5 /h
    val status: String?,  // "consolidated" | "typical" | "elevated" | null
    val recentPoints: List<FragmentationNightPoint>,
    val allPoints: List<FragmentationNightPoint> = recentPoints,
)

fun computeSleepFragmentation(summary: Summary): SleepFragmentationResult {
    val primaries = primaryNightsChronological(summary)
    val points = ArrayList<FragmentationNightPoint>()

    for ((wakeDate, night) in primaries) {
        val m = resolveNightMetrics(night) ?: continue
        val frag = m.fragIndex ?: continue
        val awak = m.awakenings ?: continue
        points.add(
            FragmentationNightPoint(
                date = wakeDate.toString(),
                fragIndex = frag,
                awakenings = awak,
                longAwakenings5m = m.longAwakenings5m,
            )
        )
    }

    val meanFrag = sleepMean(points.map { it.fragIndex })
    val status = meanFrag?.let {
        when {
            it < 8.0 -> "consolidated"
            it <= 13.5 -> "typical"
            else -> "elevated"
        }
    }

    val quietest = points.minWithOrNull(compareBy<FragmentationNightPoint>({ it.fragIndex }, { it.date }))
    val mostFrag = points.maxWithOrNull(compareBy<FragmentationNightPoint>({ it.fragIndex }, { it.date }))

    return SleepFragmentationResult(
        state = CardState.gate("staged nights", have = points.size, need = 3),
        nightCount = points.size,
        meanFragIndex = meanFrag,
        meanAwakenings = sleepMean(points.map { it.awakenings.toDouble() }),
        meanLongAwakenings5m = sleepMean(points.mapNotNull { it.longAwakenings5m?.toDouble() }),
        quietestNight = quietest,
        mostFragmentedNight = mostFrag,
        normLow = 7.7,
        normHigh = 13.5,
        status = status,
        recentPoints = points.takeLast(14),
        allPoints = points,
    )
}

// ── Card 11: Sleep Architecture Mix vs Age Norms (Ohayon 2004 / Boulos 2019) ────────────────

data class StageNormRange(
    val code: Int, // 1=deep, 2=light, 3=rem, 4=wake
    val label: String,
    val lowPct: Double,
    val highPct: Double,
)

data class StageAgeNorms(
    val ageBandLabel: String,
    val deep: StageNormRange,
    val rem: StageNormRange,
    val light: StageNormRange,
    val wake: StageNormRange,
) {
    val all: List<StageNormRange> get() = listOf(deep, rem, light, wake)
}

fun sleepStageNormsForAge(age: Double?): StageAgeNorms {
    val a = age?.takeIf { it.isFinite() && it in 5.0..120.0 }
    return when {
        a != null && a < 26.0 -> StageAgeNorms(
            ageBandLabel = "18 to 25",
            deep = StageNormRange(1, "deep", 16.0, 25.0),
            rem = StageNormRange(3, "rem", 20.0, 26.0),
            light = StageNormRange(2, "light", 45.0, 55.0),
            wake = StageNormRange(4, "wake", 2.0, 10.0),
        )
        a == null || a < 50.0 -> StageAgeNorms(
            ageBandLabel = "26 to 49",
            deep = StageNormRange(1, "deep", 13.0, 23.0),
            rem = StageNormRange(3, "rem", 20.0, 25.0),
            light = StageNormRange(2, "light", 48.0, 58.0),
            wake = StageNormRange(4, "wake", 3.0, 12.0),
        )
        a < 65.0 -> StageAgeNorms(
            ageBandLabel = "50 to 64",
            deep = StageNormRange(1, "deep", 10.0, 20.0),
            rem = StageNormRange(3, "rem", 18.0, 24.0),
            light = StageNormRange(2, "light", 50.0, 62.0),
            wake = StageNormRange(4, "wake", 5.0, 15.0),
        )
        else -> StageAgeNorms(
            ageBandLabel = "65+",
            deep = StageNormRange(1, "deep", 7.0, 17.0),
            rem = StageNormRange(3, "rem", 16.0, 23.0),
            light = StageNormRange(2, "light", 53.0, 66.0),
            wake = StageNormRange(4, "wake", 8.0, 20.0),
        )
    }
}

data class StageComparisonRow(
    val norm: StageNormRange,
    val actualPct: Double,
    val meanMin: Double?,
    val status: String, // "within norm" | "below norm" | "above norm"
)

data class SleepArchitectureResult(
    val state: CardState,
    val nightCount: Int,
    val norms: StageAgeNorms,
    val meanDeepPct: Double?,
    val meanLightPct: Double?,
    val meanRemPct: Double?,
    val meanWakePct: Double?,
    val rows: List<StageComparisonRow>,
    val stagesInNormCount: Int,
)

private data class NightStageShares(
    val deepPct: Double,
    val lightPct: Double,
    val remPct: Double,
    val wakePct: Double,
    val inBedMin: Double?,
)

private fun resolveNightStageShares(night: NightRow): NightStageShares? {
    val inBedMin = night.inBedH?.takeIf { it.isFinite() && it > 0.0 && it <= 24.0 }?.times(60.0)
    val d = night.deepPct?.takeIf { it.isFinite() && it in 0.0..100.0 }
    val l = night.lightPct?.takeIf { it.isFinite() && it in 0.0..100.0 }
    val r = night.remPct?.takeIf { it.isFinite() && it in 0.0..100.0 }
    val w = night.wakePct?.takeIf { it.isFinite() && it in 0.0..100.0 }

    if (d != null && l != null && r != null) {
        val wakeVal = w ?: max(0.0, 100.0 - (d + l + r))
        val sum = d + l + r + wakeVal
        if (sum in 50.0..105.0) {
            val scale = 100.0 / sum
            return NightStageShares(
                deepPct = d * scale,
                lightPct = l * scale,
                remPct = r * scale,
                wakePct = wakeVal * scale,
                inBedMin = inBedMin,
            )
        }
    }

    val validStages = night.stages?.takeIf { it.size > 1 && it.all { c -> c in 1..4 } } ?: return null
    val total = validStages.size.toDouble()
    return NightStageShares(
        deepPct = validStages.count { it == 1 } * 100.0 / total,
        lightPct = validStages.count { it == 2 } * 100.0 / total,
        remPct = validStages.count { it == 3 } * 100.0 / total,
        wakePct = validStages.count { it == 4 } * 100.0 / total,
        inBedMin = inBedMin,
    )
}

fun computeSleepArchitecture(summary: Summary): SleepArchitectureResult {
    val norms = sleepStageNormsForAge(summary.profile?.age)
    val primaries = primaryNightsChronological(summary)
    val shares = primaries.values.mapNotNull(::resolveNightStageShares)

    if (shares.isEmpty()) {
        return SleepArchitectureResult(
            state = CardState.gate("staged nights", have = 0, need = 3),
            nightCount = 0,
            norms = norms,
            meanDeepPct = null,
            meanLightPct = null,
            meanRemPct = null,
            meanWakePct = null,
            rows = emptyList(),
            stagesInNormCount = 0,
        )
    }

    val deepMean = sleepMean(shares.map { it.deepPct })!!
    val lightMean = sleepMean(shares.map { it.lightPct })!!
    val remMean = sleepMean(shares.map { it.remPct })!!
    val wakeMean = sleepMean(shares.map { it.wakePct })!!

    val deepMin = sleepMean(shares.mapNotNull { s -> s.inBedMin?.let { it * s.deepPct / 100.0 } })
    val lightMin = sleepMean(shares.mapNotNull { s -> s.inBedMin?.let { it * s.lightPct / 100.0 } })
    val remMin = sleepMean(shares.mapNotNull { s -> s.inBedMin?.let { it * s.remPct / 100.0 } })
    val wakeMin = sleepMean(shares.mapNotNull { s -> s.inBedMin?.let { it * s.wakePct / 100.0 } })

    fun rowFor(norm: StageNormRange, actual: Double, mins: Double?): StageComparisonRow {
        val st = when {
            actual < norm.lowPct - 1e-9 -> "below norm"
            actual > norm.highPct + 1e-9 -> "above norm"
            else -> "within norm"
        }
        return StageComparisonRow(norm = norm, actualPct = actual, meanMin = mins, status = st)
    }

    val rows = listOf(
        rowFor(norms.deep, deepMean, deepMin),
        rowFor(norms.rem, remMean, remMin),
        rowFor(norms.light, lightMean, lightMin),
        rowFor(norms.wake, wakeMean, wakeMin),
    )

    return SleepArchitectureResult(
        state = CardState.gate("staged nights", have = shares.size, need = 3),
        nightCount = shares.size,
        norms = norms,
        meanDeepPct = deepMean,
        meanLightPct = lightMean,
        meanRemPct = remMean,
        meanWakePct = wakeMean,
        rows = rows,
        stagesInNormCount = rows.count { it.status == "within norm" },
    )
}

// ── Card 12: Restorative Share & Night Half Balance (Carskadon & Dement 2011) ───────────────

data class UltradianBalancePoint(
    val date: String,
    val deepFirstHalfPct: Double?,
    val remSecondHalfPct: Double?,
    val restorativePct: Double?, // deep% + rem%
    val restorativeMin: Double?,
)

data class UltradianBalanceResult(
    val state: CardState,
    val nightCount: Int,
    val meanDeepFirstHalfPct: Double?,
    val meanRemSecondHalfPct: Double?,
    val meanRestorativePct: Double?,
    val meanRestorativeMin: Double?,
    val frontLoadedDeepNights: Int, // deepFirstHalfPct >= 60%
    val backLoadedRemNights: Int,   // remSecondHalfPct >= 60%
    val patternLabel: String?,      // "typical split" | "partial split" | "shifted split" | null
    val recentPoints: List<UltradianBalancePoint>,
    val allPoints: List<UltradianBalancePoint> = recentPoints,
)

fun computeUltradianBalance(summary: Summary): UltradianBalanceResult {
    val primaries = primaryNightsChronological(summary)
    val points = ArrayList<UltradianBalancePoint>()

    for ((wakeDate, night) in primaries) {
        val m = resolveNightMetrics(night)
        val deepFirst = m?.deepFirstHalfPct
        val remSecond = m?.remFirstHalfPct?.let { (100.0 - it).coerceIn(0.0, 100.0) }
        val shares = resolveNightStageShares(night)
        val restPct = shares?.let { min(100.0, it.deepPct + it.remPct) }
        val restMin = if (shares != null && shares.inBedMin != null) {
            shares.inBedMin * (shares.deepPct + shares.remPct) / 100.0
        } else {
            null
        }

        if (deepFirst == null && remSecond == null) continue
        points.add(
            UltradianBalancePoint(
                date = wakeDate.toString(),
                deepFirstHalfPct = deepFirst,
                remSecondHalfPct = remSecond,
                restorativePct = restPct,
                restorativeMin = restMin,
            )
        )
    }

    val meanDeep1 = sleepMean(points.mapNotNull { it.deepFirstHalfPct })
    val meanRem2 = sleepMean(points.mapNotNull { it.remSecondHalfPct })
    val meanRestPct = sleepMean(points.mapNotNull { it.restorativePct })
    val meanRestMin = sleepMean(points.mapNotNull { it.restorativeMin })

    val pattern = if (meanDeep1 != null && meanRem2 != null) {
        when {
            meanDeep1 >= 60.0 && meanRem2 >= 60.0 -> "typical split"
            meanDeep1 >= 60.0 || meanRem2 >= 60.0 -> "partial split"
            else -> "shifted split"
        }
    } else {
        null
    }

    return UltradianBalanceResult(
        state = CardState.gate("staged nights", have = points.size, need = 3),
        nightCount = points.size,
        meanDeepFirstHalfPct = meanDeep1,
        meanRemSecondHalfPct = meanRem2,
        meanRestorativePct = meanRestPct,
        meanRestorativeMin = meanRestMin,
        frontLoadedDeepNights = points.count { (it.deepFirstHalfPct ?: -1.0) >= 60.0 - 1e-9 },
        backLoadedRemNights = points.count { (it.remSecondHalfPct ?: -1.0) >= 60.0 - 1e-9 },
        patternLabel = pattern,
        recentPoints = points.takeLast(14),
        allPoints = points,
    )
}

// ── Card 13: Ultradian Sleep Cycles & REM Latency (Carskadon & Dement 2011 / Boulos 2019) ───

data class CycleRemPoint(
    val date: String,
    val cycles: Int,
    val remLatencyMin: Double?,
    val estCycleLenMin: Double?,
)

data class CyclesAndRemLatencyResult(
    val state: CardState,
    val nightCount: Int,
    val meanCycles: Double?,
    val meanRemLatencyMin: Double?,
    val medianRemLatencyMin: Double?,
    val meanCycleLenMin: Double?,
    val normalCycleNights: Int,      // 4..6 cycles (Carskadon & Dement 2011)
    val normalRemLatencyNights: Int, // 70..120 min
    val remLatencyCount: Int,
    val remLatencyStatus: String?,   // "typical range" | "short" | "extended" | null
    val recentPoints: List<CycleRemPoint>,
    val allPoints: List<CycleRemPoint> = recentPoints,
)

fun computeCyclesAndRemLatency(summary: Summary): CyclesAndRemLatencyResult {
    val primaries = primaryNightsChronological(summary)
    val points = ArrayList<CycleRemPoint>()

    for ((wakeDate, night) in primaries) {
        val m = resolveNightMetrics(night) ?: continue
        val cycles = m.cycles ?: continue
        val remLat = m.remLatencyMin
        val estLen = if (cycles > 0 && m.asleepMin != null && m.asleepMin > 0.0) {
            m.asleepMin / cycles.toDouble()
        } else {
            null
        }
        points.add(
            CycleRemPoint(
                date = wakeDate.toString(),
                cycles = cycles,
                remLatencyMin = remLat,
                estCycleLenMin = estLen,
            )
        )
    }

    val remLatVals = points.mapNotNull { it.remLatencyMin }
    val meanRemLat = sleepMean(remLatVals)
    val remLatStatus = meanRemLat?.let {
        when {
            it < 70.0 -> "short"
            it <= 120.0 -> "typical range"
            else -> "extended"
        }
    }

    return CyclesAndRemLatencyResult(
        state = CardState.gate("staged nights", have = points.size, need = 3),
        nightCount = points.size,
        meanCycles = sleepMean(points.map { it.cycles.toDouble() }),
        meanRemLatencyMin = meanRemLat,
        medianRemLatencyMin = sleepMedian(remLatVals),
        meanCycleLenMin = sleepMean(points.mapNotNull { it.estCycleLenMin }),
        normalCycleNights = points.count { it.cycles in 4..6 },
        normalRemLatencyNights = remLatVals.count { it in 70.0..120.0 },
        remLatencyCount = remLatVals.size,
        remLatencyStatus = remLatStatus,
        recentPoints = points.takeLast(14),
        allPoints = points,
    )
}
