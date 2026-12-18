package md.thomas.openoura.cards.recovery

import md.thomas.openoura.aggregations.PhysiologyShowcase
import md.thomas.openoura.aggregations.computeAcwr
import md.thomas.openoura.cards.recovery.RecoveryMath.lnHrv
import md.thomas.openoura.cards.recovery.RecoveryMath.meanOf
import md.thomas.openoura.cards.recovery.RecoveryMath.medianOf
import md.thomas.openoura.cards.recovery.RecoveryMath.primaryNightsByWakeDay
import md.thomas.openoura.cards.recovery.RecoveryMath.priorWindow
import md.thomas.openoura.cards.recovery.RecoveryMath.robustScale
import md.thomas.openoura.cards.recovery.RecoveryMath.sampleStdDev
import md.thomas.openoura.cards.recovery.RecoveryMath.validHrv
import md.thomas.openoura.cards.recovery.RecoveryMath.validInBedH
import md.thomas.openoura.cards.recovery.RecoveryMath.validRhr
import md.thomas.openoura.data.Summary
import java.time.LocalDate
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * Pure JVM engines for Recovery Readiness and Autonomic cards:
 * 1. Open Transparent Readiness Estimate & Suggested Day Type
 * 2. Overnight HR Drop (nocturnal HR nadir timing & settling shape)
 * 3. HRV Stability (7-day rolling ln(RMSSD) CV% & adaptation direction)
 * 4. Resting HR Shift (causal 14d/60d baseline deviation & z-score)
 * 5. Autonomic Balance quadrant classification (wraps inherited PhysiologyShowcase)
 */

// ═══════════════════════════════════════════════════════════════════════════════════════
// 1. Open Transparent Readiness Estimate & Suggested Day Type
// ═══════════════════════════════════════════════════════════════════════════════════════

enum class DayTypeRecommendation(val label: String, val guidance: String) {
    PUSH("Push", "Autonomic markers sit above usual range for harder training."),
    NORMAL("Normal", "Vitals are within usual range for planned training."),
    EASY("Easy", "Moderate recovery strain; favor lighter aerobic movement."),
    REST("Rest", "Multiple recovery markers sit outside your usual range."),
}

data class ReadinessFactor(
    val id: String,
    val label: String,
    val baseWeight: Double,
    val effectiveWeight: Double,
    val subscore: Double?, // 0..100 when available
    val detail: String,
    val available: Boolean,
)

data class OpenReadinessSummary(
    val pairedNights: Int,
    val score: Double?, // 0..100 transparent weighted estimate
    val dayType: DayTypeRecommendation?,
    val latestDate: String?,
    val hrvZ: Double?,
    val rhrZ: Double?,
    val sleepDeltaH: Double?,
    val loadRatio: Double?,
    val factors: List<ReadinessFactor>,
)

const val OPEN_READINESS_MIN_NIGHTS = 8
private const val WEIGHT_HRV = 0.35
private const val WEIGHT_RHR = 0.30
private const val WEIGHT_SLEEP = 0.20
private const val WEIGHT_LOAD = 0.15

fun computeOpenReadiness(summary: Summary): OpenReadinessSummary {
    val nights = primaryNightsByWakeDay(summary)
    val paired = nights.entries.mapNotNull { (date, row) ->
        val hrv = validHrv(row.hrvMs) ?: return@mapNotNull null
        val rhr = validRhr(row.rhr) ?: return@mapNotNull null
        Triple(date, hrv, rhr)
    }

    if (paired.size < OPEN_READINESS_MIN_NIGHTS) {
        return OpenReadinessSummary(
            pairedNights = paired.size,
            score = null,
            dayType = null,
            latestDate = paired.lastOrNull()?.first?.toString(),
            hrvZ = null,
            rhrZ = null,
            sleepDeltaH = null,
            loadRatio = null,
            factors = emptyList(),
        )
    }

    val latest = paired.last()
    val latestDate = latest.first
    val lnSeries = paired.map { it.first to ln(it.second) }
    val rhrSeries = paired.map { it.first to it.third }

    // Causal prior 60-day baseline (falling back to all prior nights if span > 60d has < 7)
    val priorLn60 = priorWindow(lnSeries, latestDate, 60L).ifEmpty {
        lnSeries.dropLast(1).map { it.second }
    }.let { win -> if (win.size >= 7) win else lnSeries.dropLast(1).takeLast(60).map { it.second } }

    val priorRhr60 = priorWindow(rhrSeries, latestDate, 60L).ifEmpty {
        rhrSeries.dropLast(1).map { it.second }
    }.let { win -> if (win.size >= 7) win else rhrSeries.dropLast(1).takeLast(60).map { it.second } }

    val baseLn = medianOf(priorLn60)!!
    val scaleLn = robustScale(priorLn60, floor = 0.08)
    val hrvZ = ((ln(latest.second) - baseLn) / scaleLn).coerceIn(-3.0, 3.0)
    val hrvScore = (70.0 + 15.0 * hrvZ).coerceIn(0.0, 100.0)

    val baseRhr = medianOf(priorRhr60)!!
    val scaleRhr = robustScale(priorRhr60, floor = 1.5)
    val rhrZ = ((latest.third - baseRhr) / scaleRhr).coerceIn(-3.0, 3.0)
    val rhrScore = (70.0 - 15.0 * rhrZ).coerceIn(0.0, 100.0)

    // Sleep balance factor (optional)
    val latestNightRow = nights[latestDate]
    val curInBed = validInBedH(latestNightRow?.inBedH)
    val inBedSeries = nights.entries.mapNotNull { (d, r) -> validInBedH(r.inBedH)?.let { d to it } }
    val priorInBed14 = priorWindow(inBedSeries, latestDate, 14L)
    val sleepTargetH = when {
        summary.sleepDebt?.valid == true && summary.sleepDebt.needH in 4.0..12.0 -> summary.sleepDebt.needH
        priorInBed14.size >= 4 -> medianOf(priorInBed14)!!
        else -> 8.0
    }
    val sleepDeltaH = curInBed?.let { it - sleepTargetH }
    val sleepScore = sleepDeltaH?.let { delta ->
        if (delta >= 0.0) {
            (80.0 + min(20.0, delta * 15.0)).coerceIn(0.0, 100.0)
        } else {
            (80.0 + delta * 25.0).coerceIn(0.0, 100.0)
        }
    }

    // Recent load factor (optional, prefers EWMA ACWR)
    val acwr = computeAcwr(summary)
    val loadRatio = acwr.latestAcwr ?: acwr.activeCalAcwr
    val loadScore = loadRatio?.let { r ->
        when {
            r < 0.8 -> (85.0 - (0.8 - r) * 25.0).coerceIn(60.0, 85.0)
            r <= 1.2 -> 85.0
            r <= 1.5 -> (85.0 - (r - 1.2) * 100.0).coerceIn(55.0, 85.0)
            else -> (55.0 - (r - 1.5) * 90.0).coerceIn(10.0, 55.0)
        }
    }

    data class RawFactor(
        val id: String,
        val label: String,
        val baseWeight: Double,
        val subscore: Double?,
        val detail: String,
    )

    val rawFactors = listOf(
        RawFactor(
            id = "hrv",
            label = "HRV vs base",
            baseWeight = WEIGHT_HRV,
            subscore = hrvScore,
            detail = "%+.1f SD".format(hrvZ),
        ),
        RawFactor(
            id = "rhr",
            label = "RHR vs base",
            baseWeight = WEIGHT_RHR,
            subscore = rhrScore,
            detail = "%+.1f bpm".format(latest.third - baseRhr),
        ),
        RawFactor(
            id = "sleep",
            label = "Sleep balance",
            baseWeight = WEIGHT_SLEEP,
            subscore = sleepScore,
            detail = sleepDeltaH?.let { "%+.1fh".format(it) } ?: "no data",
        ),
        RawFactor(
            id = "load",
            label = "Recent load",
            baseWeight = WEIGHT_LOAD,
            subscore = loadScore,
            detail = loadRatio?.let { "%.2fx".format(it) } ?: "needs 7d",
        ),
    )

    val activeWeightSum = rawFactors.filter { it.subscore != null }.sumOf { it.baseWeight }
    val factors = rawFactors.map { rf ->
        val eff = if (rf.subscore != null && activeWeightSum > 0.0) rf.baseWeight / activeWeightSum else 0.0
        ReadinessFactor(
            id = rf.id,
            label = rf.label,
            baseWeight = rf.baseWeight,
            effectiveWeight = eff,
            subscore = rf.subscore,
            detail = rf.detail,
            available = rf.subscore != null,
        )
    }

    val totalScore = factors
        .filter { it.subscore != null }
        .sumOf { it.effectiveWeight * it.subscore!! }
        .coerceIn(0.0, 100.0)

    val dayType = when {
        totalScore >= 80.0 -> DayTypeRecommendation.PUSH
        totalScore >= 60.0 -> DayTypeRecommendation.NORMAL
        totalScore >= 40.0 -> DayTypeRecommendation.EASY
        else -> DayTypeRecommendation.REST
    }

    return OpenReadinessSummary(
        pairedNights = paired.size,
        score = totalScore,
        dayType = dayType,
        latestDate = latestDate.toString(),
        hrvZ = hrvZ,
        rhrZ = rhrZ,
        sleepDeltaH = sleepDeltaH,
        loadRatio = loadRatio,
        factors = factors,
    )
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// 2. Overnight HR Drop (Nocturnal HR Nadir Timing & Settling Shape)
// ═══════════════════════════════════════════════════════════════════════════════════════

enum class HrDropShape(val label: String) {
    EARLY("Early nadir"),
    HAMMOCK("Hammock"),
    DOWNWARD("Downward slope"),
    FLAT("Elevated / flat"),
}

data class OvernightHrDropNight(
    val date: String,
    val nadirPct: Double, // 0..100% through sleep window
    val nadirHours: Double?,
    val nadirBpm: Double,
    val dropFromStartBpm: Double,
    val reboundToWakeBpm: Double,
    val shape: HrDropShape,
)

data class OvernightHrDropSummary(
    val qualifyingNights: Int,
    val latest: OvernightHrDropNight?,
    val latestCurveBpm: List<Double>,
    val latestNadirIndex: Int?,
    val priorMedianNadirPct: Double?,
    val deltaFromMedianPct: Double?,
    val recentNights: List<OvernightHrDropNight>,
)

const val OVERNIGHT_HR_DROP_MIN_NIGHTS = 3
private const val MIN_CURVE_SAMPLES = 6

fun computeOvernightHrDrop(summary: Summary): OvernightHrDropSummary {
    val primary = primaryNightsByWakeDay(summary)
    val analyzed = ArrayList<Triple<LocalDate, OvernightHrDropNight, List<Double>>>()

    for ((date, night) in primary) {
        val raw = night.series?.hr.orEmpty()
            .filter { it.isFinite() && it in RecoveryMath.MIN_HR_SAMPLE_BPM..RecoveryMath.MAX_HR_SAMPLE_BPM }
        if (raw.size < MIN_CURVE_SAMPLES) continue

        // 3-point centered moving average to reject single-beat noise
        val smooth = DoubleArray(raw.size)
        for (i in raw.indices) {
            val lo = max(0, i - 1)
            val hi = min(raw.lastIndex, i + 1)
            var sum = 0.0
            for (k in lo..hi) sum += raw[k]
            smooth[i] = sum / (hi - lo + 1).toDouble()
        }

        var nadirIdx = 0
        var nadirVal = smooth[0]
        for (i in 1 until smooth.size) {
            if (smooth[i] < nadirVal - 1e-9) {
                nadirVal = smooth[i]
                nadirIdx = i
            }
        }

        val nadirPct = (nadirIdx.toDouble() / (smooth.size - 1).toDouble()) * 100.0
        val inBed = validInBedH(night.inBedH)
        val nadirHours = inBed?.let { it * nadirPct / 100.0 }

        val qSize = max(1, smooth.size / 4)
        val firstQ = medianOf(smooth.take(qSize)) ?: smooth.first()
        val lastQ = medianOf(smooth.takeLast(qSize)) ?: smooth.last()
        val dropFromStart = firstQ - nadirVal
        val reboundToWake = lastQ - nadirVal

        val shape = when {
            dropFromStart < 2.0 && nadirPct > 55.0 -> HrDropShape.FLAT
            nadirPct < 25.0 -> HrDropShape.EARLY
            nadirPct <= 65.0 -> HrDropShape.HAMMOCK
            else -> HrDropShape.DOWNWARD
        }

        val item = OvernightHrDropNight(
            date = date.toString(),
            nadirPct = nadirPct,
            nadirHours = nadirHours,
            nadirBpm = nadirVal,
            dropFromStartBpm = dropFromStart,
            reboundToWakeBpm = reboundToWake,
            shape = shape,
        )
        analyzed.add(Triple(date, item, smooth.toList()))
    }

    if (analyzed.isEmpty()) {
        return OvernightHrDropSummary(
            qualifyingNights = 0,
            latest = null,
            latestCurveBpm = emptyList(),
            latestNadirIndex = null,
            priorMedianNadirPct = null,
            deltaFromMedianPct = null,
            recentNights = emptyList(),
        )
    }

    val lastEntry = analyzed.last()
    val latestDate = lastEntry.first
    val latestNight = lastEntry.second
    val latestCurve = RecoveryMath.downsampleUniform(lastEntry.third, 48)
    val latestNadirIdx = latestCurve.indices.minByOrNull { latestCurve[it] }

    val priorNadirSeries = analyzed.map { it.first to it.second.nadirPct }
    val prior14 = priorWindow(priorNadirSeries, latestDate, 14L)
    val priorMed = if (prior14.size >= 2) medianOf(prior14) else null
    val deltaMed = priorMed?.let { latestNight.nadirPct - it }

    return OvernightHrDropSummary(
        qualifyingNights = analyzed.size,
        latest = latestNight,
        latestCurveBpm = latestCurve,
        latestNadirIndex = latestNadirIdx,
        priorMedianNadirPct = priorMed,
        deltaFromMedianPct = deltaMed,
        recentNights = analyzed.takeLast(14).map { it.second },
    )
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// 3. HRV Adaptation Stability (7d Rolling ln(RMSSD) CV%, Plews 2012 / Flatt & Esco 2016)
// ═══════════════════════════════════════════════════════════════════════════════════════

enum class HrvStabilityState(val label: String) {
    ADAPTING_WELL("Adapting well"),
    STEADY("Steady"),
    UNABSORBED_STRESS("Unabsorbed stress"),
    OVERLOAD_WATCH("Overload watch"),
}

data class HrvStabilityPoint(
    val date: String,
    val mean7Ln: Double,
    val cv7Pct: Double,
)

data class HrvStabilitySummary(
    val validNights: Int,
    val latestCv7Pct: Double?,
    val baselineCvPct: Double?,
    val latestMean7Ln: Double?,
    val mean7DeltaLn: Double?,
    val meanDirection: String?, // "rising" | "stable" | "falling"
    val state: HrvStabilityState?,
    val recentPoints: List<HrvStabilityPoint>,
)

const val HRV_STABILITY_MIN_NIGHTS = 7
private const val HRV_CV_MIN_WINDOW_NIGHTS = 4

fun computeHrvStability(summary: Summary): HrvStabilitySummary {
    val primary = primaryNightsByWakeDay(summary)
    val lnNights = primary.entries.mapNotNull { (date, row) ->
        lnHrv(row.hrvMs)?.let { date to it }
    }

    if (lnNights.isEmpty()) {
        return HrvStabilitySummary(
            validNights = 0,
            latestCv7Pct = null,
            baselineCvPct = null,
            latestMean7Ln = null,
            mean7DeltaLn = null,
            meanDirection = null,
            state = null,
            recentPoints = emptyList(),
        )
    }

    val rolled = ArrayList<Pair<LocalDate, HrvStabilityPoint>>()
    for (i in lnNights.indices) {
        val (curDate, _) = lnNights[i]
        val winStart = curDate.minusDays(6)
        val vals = ArrayList<Double>()
        for (j in 0..i) {
            val (d, v) = lnNights[j]
            if (!d.isBefore(winStart) && !d.isAfter(curDate)) vals.add(v)
        }
        if (vals.size >= HRV_CV_MIN_WINDOW_NIGHTS) {
            val m = meanOf(vals)
            val sd = sampleStdDev(vals)
            if (m != null && sd != null && m > 1e-9) {
                val cv = (sd / m) * 100.0
                if (cv.isFinite()) {
                    rolled.add(curDate to HrvStabilityPoint(curDate.toString(), m, cv))
                }
            }
        }
    }

    if (lnNights.size < HRV_STABILITY_MIN_NIGHTS || rolled.isEmpty()) {
        return HrvStabilitySummary(
            validNights = lnNights.size,
            latestCv7Pct = rolled.lastOrNull()?.second?.cv7Pct,
            baselineCvPct = null,
            latestMean7Ln = rolled.lastOrNull()?.second?.mean7Ln,
            mean7DeltaLn = null,
            meanDirection = null,
            state = null,
            recentPoints = rolled.takeLast(21).map { it.second },
        )
    }

    val latestEntry = rolled.last()
    val latestDate = latestEntry.first
    val latestPt = latestEntry.second

    val priorCvSeries = rolled.map { it.first to it.second.cv7Pct }
    val priorCv28 = priorWindow(priorCvSeries, latestDate, 28L)
    val baselineCv = if (priorCv28.size >= 3) medianOf(priorCv28) else null

    // Compare latest 7d mean against 7d mean from ~7 days earlier (at least 3 days earlier)
    val targetPrevDate = latestDate.minusDays(7)
    val refPrev = rolled.dropLast(1)
        .filter { !it.first.isAfter(latestDate.minusDays(3)) }
        .minByOrNull { kotlin.math.abs(it.first.toEpochDay() - targetPrevDate.toEpochDay()) }
    val meanDelta = refPrev?.let { latestPt.mean7Ln - it.second.mean7Ln }
    val direction = meanDelta?.let {
        when {
            it > 0.03 -> "rising"
            it < -0.03 -> "falling"
            else -> "stable"
        }
    } ?: "stable"

    val highCvThreshold = max(4.5, (baselineCv ?: 4.0) + 1.2)
    val deltaVal = meanDelta ?: 0.0
    val state = when {
        (latestPt.cv7Pct < 1.8 && deltaVal < -0.05) ||
            (latestPt.cv7Pct > highCvThreshold && deltaVal < -0.05) -> HrvStabilityState.OVERLOAD_WATCH
        latestPt.cv7Pct > highCvThreshold -> HrvStabilityState.UNABSORBED_STRESS
        latestPt.cv7Pct <= 4.0 && deltaVal >= -0.03 -> HrvStabilityState.ADAPTING_WELL
        else -> HrvStabilityState.STEADY
    }

    return HrvStabilitySummary(
        validNights = lnNights.size,
        latestCv7Pct = latestPt.cv7Pct,
        baselineCvPct = baselineCv,
        latestMean7Ln = latestPt.mean7Ln,
        mean7DeltaLn = meanDelta,
        meanDirection = direction,
        state = state,
        recentPoints = rolled.takeLast(21).map { it.second },
    )
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// 4. Resting HR Baseline Deviation (Causal 14d/60d Median & Robust Z-Score)
// ═══════════════════════════════════════════════════════════════════════════════════════

enum class RhrDeviationState(val label: String) {
    RESTED("Rested"),
    NORMAL("Normal"),
    ELEVATED("Elevated"),
    HIGH_STRAIN("High strain"),
}

data class RhrDeviationPoint(
    val date: String,
    val rhrBpm: Double,
    val baseline60Bpm: Double,
    val delta60Bpm: Double,
    val zScore: Double,
)

data class RhrDeviationSummary(
    val validNights: Int,
    val latestRhrBpm: Double?,
    val baseline14Bpm: Double?,
    val baseline60Bpm: Double?,
    val delta14Bpm: Double?,
    val delta60Bpm: Double?,
    val scale60Bpm: Double?,
    val latestZ: Double?,
    val state: RhrDeviationState?,
    val recentPoints: List<RhrDeviationPoint>,
)

const val RHR_DEVIATION_MIN_NIGHTS = 8
private const val RHR_MIN_PRIOR_60D = 7
private const val RHR_MIN_PRIOR_14D = 5

fun computeRhrDeviation(summary: Summary): RhrDeviationSummary {
    val primary = primaryNightsByWakeDay(summary)
    val rhrSeries = primary.entries.mapNotNull { (date, row) ->
        validRhr(row.rhr)?.let { date to it }
    }

    if (rhrSeries.size < RHR_DEVIATION_MIN_NIGHTS) {
        return RhrDeviationSummary(
            validNights = rhrSeries.size,
            latestRhrBpm = rhrSeries.lastOrNull()?.second,
            baseline14Bpm = null,
            baseline60Bpm = null,
            delta14Bpm = null,
            delta60Bpm = null,
            scale60Bpm = null,
            latestZ = null,
            state = null,
            recentPoints = emptyList(),
        )
    }

    val causalPoints = ArrayList<RhrDeviationPoint>()
    var latestBase14: Double? = null
    var latestScale60: Double? = null

    for (i in rhrSeries.indices) {
        val (date, rhr) = rhrSeries[i]
        val prior60 = priorWindow(rhrSeries, date, 60L)
        if (prior60.size < RHR_MIN_PRIOR_60D) continue
        val med60 = medianOf(prior60) ?: continue
        val scale60 = robustScale(prior60, floor = 1.5)
        val delta60 = rhr - med60
        val z = delta60 / scale60

        causalPoints.add(
            RhrDeviationPoint(
                date = date.toString(),
                rhrBpm = rhr,
                baseline60Bpm = med60,
                delta60Bpm = delta60,
                zScore = z,
            )
        )

        if (i == rhrSeries.lastIndex) {
            val prior14 = priorWindow(rhrSeries, date, 14L)
            latestBase14 = if (prior14.size >= RHR_MIN_PRIOR_14D) medianOf(prior14) else null
            latestScale60 = scale60
        }
    }

    val latest = causalPoints.lastOrNull()
    val state = latest?.zScore?.let { z ->
        when {
            z <= -0.5 -> RhrDeviationState.RESTED
            z < 1.0 -> RhrDeviationState.NORMAL
            z < 2.0 -> RhrDeviationState.ELEVATED
            else -> RhrDeviationState.HIGH_STRAIN
        }
    }

    return RhrDeviationSummary(
        validNights = rhrSeries.size,
        latestRhrBpm = latest?.rhrBpm ?: rhrSeries.last().second,
        baseline14Bpm = latestBase14,
        baseline60Bpm = latest?.baseline60Bpm,
        delta14Bpm = if (latest != null && latestBase14 != null) latest.rhrBpm - latestBase14 else null,
        delta60Bpm = latest?.delta60Bpm,
        scale60Bpm = latestScale60,
        latestZ = latest?.zScore,
        state = state,
        recentPoints = causalPoints.takeLast(21),
    )
}

// ═══════════════════════════════════════════════════════════════════════════════════════
// 5. Autonomic Balance Quadrant Classification (Wraps inherited PhysiologyShowcase)
// ═══════════════════════════════════════════════════════════════════════════════════════

enum class AutonomicQuadrant(val label: String, val note: String) {
    PRIMED("Primed", "Lower RHR and higher HRV than your median."),
    ACTIVE_RECOVERY("Active recovery", "Higher HRV alongside slightly elevated RHR."),
    VAGAL_SATURATION("Low HR / low HRV", "Low RHR with compressed HRV; check fatigue vs saturation."),
    STRAINED("Strained", "Higher RHR and lower HRV than your median."),
}

data class AutonomicBalanceSummary(
    val pairedNights: Int,
    val latestQuadrant: AutonomicQuadrant?,
    val latestRhrBpm: Double?,
    val latestHrvMs: Double?,
    val medianRhrBpm: Double?,
    val medianHrvMs: Double?,
    val primedPct14d: Double?,
    val strainedPct14d: Double?,
)

const val AUTONOMIC_QUADRANT_MIN_NIGHTS = 5

fun classifyAutonomicQuadrant(phys: PhysiologyShowcase): AutonomicBalanceSummary {
    val pts = phys.autonomicPoints
    val medRhr = phys.medianRhr
    val medHrv = phys.medianHrv
    if (pts.size < AUTONOMIC_QUADRANT_MIN_NIGHTS || medRhr == null || medHrv == null) {
        return AutonomicBalanceSummary(
            pairedNights = pts.size,
            latestQuadrant = null,
            latestRhrBpm = pts.lastOrNull()?.rhrBpm,
            latestHrvMs = pts.lastOrNull()?.hrvMs,
            medianRhrBpm = medRhr,
            medianHrvMs = medHrv,
            primedPct14d = null,
            strainedPct14d = null,
        )
    }

    fun quadrantOf(rhr: Double, hrv: Double): AutonomicQuadrant = when {
        rhr <= medRhr && hrv >= medHrv -> AutonomicQuadrant.PRIMED
        rhr > medRhr && hrv >= medHrv -> AutonomicQuadrant.ACTIVE_RECOVERY
        rhr <= medRhr && hrv < medHrv -> AutonomicQuadrant.VAGAL_SATURATION
        else -> AutonomicQuadrant.STRAINED
    }

    val latest = pts.last()
    val recent14 = pts.takeLast(14)
    val primedCount = recent14.count { quadrantOf(it.rhrBpm, it.hrvMs) == AutonomicQuadrant.PRIMED }
    val strainedCount = recent14.count { quadrantOf(it.rhrBpm, it.hrvMs) == AutonomicQuadrant.STRAINED }

    return AutonomicBalanceSummary(
        pairedNights = pts.size,
        latestQuadrant = quadrantOf(latest.rhrBpm, latest.hrvMs),
        latestRhrBpm = latest.rhrBpm,
        latestHrvMs = latest.hrvMs,
        medianRhrBpm = medRhr,
        medianHrvMs = medHrv,
        primedPct14d = 100.0 * primedCount / recent14.size.toDouble(),
        strainedPct14d = 100.0 * strainedCount / recent14.size.toDouble(),
    )
}
