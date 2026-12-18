package md.thomas.openoura.cards.body

import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.Summary
import kotlin.math.max
import kotlin.math.min

/**
 * Pure JVM respiration and blood oxygen (SpO2) analytics engines for the Body domain.
 *
 * Covers:
 * 6. Nocturnal Respiratory Rate & Personal Baseline (Natarajan 2021; Chourpiliadis 2023)
 * 7. Respiratory Rate Stability & Variability (Miller 2020; Natarajan 2021)
 * 8. Nightly Blood Oxygen (SpO2) Mean, Nadir & Band Exposure (Gries & Brooks 1996)
 * 9. Overnight Oxygen Dip Estimate >= 3% (Berry 2012 AASM; Chung 2012 — wearable estimate only)
 */

// ── 6. Nocturnal Respiratory Rate & Personal Baseline ───────────────────────────────────────

const val ADULT_SLEEP_RR_LOW_RPM = 12.0
const val ADULT_SLEEP_RR_HIGH_RPM = 20.0
private const val RR_BASELINE_LOOKBACK_DAYS = 30L
private const val RR_MIN_NIGHTS = 3
const val RR_SHIFT_THRESHOLD_RPM = 1.5

data class BreathRateNight(
    val date: String,
    val breathRate: Double,
    val causalBaseline: Double?,
    val deltaFromBaseline: Double?,
)

data class RespiratoryRateResult(
    val state: CardState,
    val validNights: Int,
    val points: List<BreathRateNight>,
    val latestRpm: Double?,
    val causalBaselineRpm: Double?,
    val deltaFromBaselineRpm: Double?,
    val minRpm: Double?,
    val maxRpm: Double?,
    val inAdultBand: Boolean?,
    val status: String?, // "within usual range" | "above personal baseline" | "below personal baseline" | "outside typical adult range"
)

fun computeRespiratoryRate(summary: Summary): RespiratoryRateResult {
    val raw = primaryNightsByWakeDate(summary).mapNotNull { (date, night) ->
        val rr = night.breathRate?.takeIf { it.isFinite() && it in MIN_PHYSIO_BREATH_RPM..MAX_PHYSIO_BREATH_RPM }
            ?: return@mapNotNull null
        date to rr
    }

    if (raw.isEmpty()) {
        return RespiratoryRateResult(
            state = CardState.gate("nights with breath rate", 0, RR_MIN_NIGHTS),
            validNights = 0,
            points = emptyList(),
            latestRpm = null,
            causalBaselineRpm = null,
            deltaFromBaselineRpm = null,
            minRpm = null,
            maxRpm = null,
            inAdultBand = null,
            status = null,
        )
    }

    val allPoints = ArrayList<BreathRateNight>(raw.size)
    for (i in raw.indices) {
        val (curDate, rr) = raw[i]
        val cutoff = curDate.minusDays(RR_BASELINE_LOOKBACK_DAYS)
        val priors = ArrayList<Double>()
        for (j in i - 1 downTo 0) {
            val (pDate, pRr) = raw[j]
            if (pDate.isBefore(cutoff)) break
            if (pDate.isBefore(curDate)) {
                priors.add(pRr)
            }
        }
        val base = bodyMedian(priors)
        allPoints.add(
            BreathRateNight(
                date = curDate.toString(),
                breathRate = rr,
                causalBaseline = base,
                deltaFromBaseline = base?.let { rr - it },
            )
        )
    }

    val state = CardState.gate("nights with breath rate", raw.size, RR_MIN_NIGHTS)
    val recent = allPoints.takeLast(21)
    val latest = recent.last()
    val inAdult = latest.breathRate in ADULT_SLEEP_RR_LOW_RPM..ADULT_SLEEP_RR_HIGH_RPM
    val delta = latest.deltaFromBaseline

    val status = if (state is CardState.Ready) {
        when {
            !inAdult -> "outside typical adult range"
            delta != null && delta >= RR_SHIFT_THRESHOLD_RPM -> "above personal baseline"
            delta != null && delta <= -RR_SHIFT_THRESHOLD_RPM -> "below personal baseline"
            else -> "within usual range"
        }
    } else {
        null
    }

    return RespiratoryRateResult(
        state = state,
        validNights = raw.size,
        points = recent,
        latestRpm = latest.breathRate,
        causalBaselineRpm = latest.causalBaseline,
        deltaFromBaselineRpm = delta,
        minRpm = recent.minOf { it.breathRate },
        maxRpm = recent.maxOf { it.breathRate },
        inAdultBand = inAdult,
        status = status,
    )
}

// ── 7. Respiratory Rate Stability & Night-to-Night Variability ──────────────────────────────

private const val RR_STABILITY_MIN_NIGHTS = 5

data class BreathDeltaBar(
    val date: String,
    val deltaRpm: Double,
)

data class RespiratoryStabilityResult(
    val state: CardState,
    val validNights: Int,
    val meanRpm: Double?,
    val sdRpm: Double?,
    val iqrRpm: Double?,
    val cvPct: Double?,
    val recent3NightShiftRpm: Double?,
    val sustainedShift: Boolean,
    val deltaBars: List<BreathDeltaBar>,
    val status: String?, // "very steady" | "steady" | "variable" | "shifted above usual"
)

fun computeRespiratoryStability(summary: Summary): RespiratoryStabilityResult {
    val raw = primaryNightsByWakeDate(summary).mapNotNull { (date, night) ->
        val rr = night.breathRate?.takeIf { it.isFinite() && it in MIN_PHYSIO_BREATH_RPM..MAX_PHYSIO_BREATH_RPM }
            ?: return@mapNotNull null
        date to rr
    }

    if (raw.size < RR_STABILITY_MIN_NIGHTS) {
        return RespiratoryStabilityResult(
            state = CardState.gate("nights with breath rate", raw.size, RR_STABILITY_MIN_NIGHTS),
            validNights = raw.size,
            meanRpm = null,
            sdRpm = null,
            iqrRpm = null,
            cvPct = null,
            recent3NightShiftRpm = null,
            sustainedShift = false,
            deltaBars = emptyList(),
            status = null,
        )
    }

    val recent14 = raw.takeLast(14)
    val vals14 = recent14.map { it.second }
    val meanRpm = vals14.sum() / vals14.size.toDouble()
    val sdRpm = bodySampleSd(vals14)
    val iqrRpm = bodyIqr(vals14)
    val cvPct = if (sdRpm != null && meanRpm > 1e-6) (sdRpm / meanRpm) * 100.0 else null

    // Causal per-night deltas against prior 30-day median for the delta corridor bars.
    val deltaBars = ArrayList<BreathDeltaBar>(recent14.size)
    val startIdx = raw.size - recent14.size
    for (k in recent14.indices) {
        val globalIdx = startIdx + k
        val (curDate, rr) = raw[globalIdx]
        val cutoff = curDate.minusDays(RR_BASELINE_LOOKBACK_DAYS)
        val priors = ArrayList<Double>()
        for (j in globalIdx - 1 downTo 0) {
            val (pDate, pRr) = raw[j]
            if (pDate.isBefore(cutoff)) break
            if (pDate.isBefore(curDate)) {
                priors.add(pRr)
            }
        }
        val base = bodyMedian(priors)
        if (base != null) {
            deltaBars.add(BreathDeltaBar(date = curDate.toString(), deltaRpm = rr - base))
        }
    }

    // 3-night rolling shift compared against the causal baseline strictly preceding those 3 nights.
    val last3Start = raw.size - 3
    val last3Mean = raw.subList(last3Start, raw.size).map { it.second }.average()
    val firstOfLast3Date = raw[last3Start].first
    val priorCutoff = firstOfLast3Date.minusDays(RR_BASELINE_LOOKBACK_DAYS)
    val priorsBeforeLast3 = raw.subList(0, last3Start)
        .filter { (d, _) -> !d.isBefore(priorCutoff) && d.isBefore(firstOfLast3Date) }
        .map { it.second }
    val priorBaseline = if (priorsBeforeLast3.size >= 2) bodyMedian(priorsBeforeLast3) else null
    val shift3d = priorBaseline?.let { last3Mean - it }

    val twoConsecutiveHigh = deltaBars.size >= 2 &&
        deltaBars[deltaBars.lastIndex].deltaRpm >= RR_SHIFT_THRESHOLD_RPM &&
        deltaBars[deltaBars.lastIndex - 1].deltaRpm >= RR_SHIFT_THRESHOLD_RPM
    val sustainedShift = (shift3d != null && shift3d >= RR_SHIFT_THRESHOLD_RPM) || twoConsecutiveHigh

    val status = when {
        sustainedShift -> "shifted above usual"
        sdRpm != null && sdRpm <= 0.5 -> "very steady"
        sdRpm != null && sdRpm <= 1.0 -> "steady"
        else -> "variable"
    }

    return RespiratoryStabilityResult(
        state = CardState.Ready,
        validNights = raw.size,
        meanRpm = meanRpm,
        sdRpm = sdRpm,
        iqrRpm = iqrRpm,
        cvPct = cvPct,
        recent3NightShiftRpm = shift3d,
        sustainedShift = sustainedShift,
        deltaBars = deltaBars,
        status = status,
    )
}

// ── 8. Nightly Blood Oxygen (SpO2) Mean, Minimum & Time-in-Band ─────────────────────────────

data class Spo2NightSummary(
    val date: String,
    val meanPct: Double,
    val minPct: Double?,
    val maxPct: Double?,
    val pctAtOrAbove95: Double?,
    val t90Pct: Double?,
)

data class BloodOxygenSummaryResult(
    val state: CardState,
    val validNights: Int,
    val nights: List<Spo2NightSummary>,
    val latestMeanPct: Double?,
    val latestMinPct: Double?,
    val personalMedianPct: Double?,
    val latestPctAtOrAbove95: Double?,
    val latestT90Pct: Double?,
    val status: String?, // "typical nocturnal range" | "slightly below typical" | "below typical range"
)

fun computeBloodOxygenSummary(summary: Summary): BloodOxygenSummaryResult {
    val nights = primaryNightsByWakeDate(summary).mapNotNull { (date, night) ->
        val validSeries = night.series?.spo2.orEmpty()
            .filter { it.isFinite() && it in MIN_PHYSIO_SPO2_PCT..MAX_PHYSIO_SPO2_PCT }
        val explicitMean = night.spo2Mean?.takeIf { it.isFinite() && it in MIN_PHYSIO_SPO2_PCT..MAX_PHYSIO_SPO2_PCT }
        val meanPct = explicitMean ?: if (validSeries.isNotEmpty()) validSeries.average() else null
            ?: return@mapNotNull null

        val minPct = validSeries.minOrNull()
        val maxPct = validSeries.maxOrNull()
        val pct95 = if (validSeries.isNotEmpty()) {
            100.0 * validSeries.count { it >= 95.0 } / validSeries.size.toDouble()
        } else {
            null
        }
        val t90 = if (validSeries.isNotEmpty()) {
            100.0 * validSeries.count { it < 90.0 } / validSeries.size.toDouble()
        } else {
            null
        }

        Spo2NightSummary(
            date = date.toString(),
            meanPct = meanPct,
            minPct = minPct,
            maxPct = maxPct,
            pctAtOrAbove95 = pct95,
            t90Pct = t90,
        )
    }

    if (nights.isEmpty()) {
        return BloodOxygenSummaryResult(
            state = CardState.gate("nights with SpO2", 0, 1),
            validNights = 0,
            nights = emptyList(),
            latestMeanPct = null,
            latestMinPct = null,
            personalMedianPct = null,
            latestPctAtOrAbove95 = null,
            latestT90Pct = null,
            status = null,
        )
    }

    val latest = nights.last()
    val personalMed = bodyMedian(nights.map { it.meanPct })
    val status = when {
        latest.meanPct >= 95.0 -> "typical nocturnal range"
        latest.meanPct >= 92.0 -> "slightly below typical"
        else -> "below typical range"
    }

    return BloodOxygenSummaryResult(
        state = CardState.Ready,
        validNights = nights.size,
        nights = nights.takeLast(14),
        latestMeanPct = latest.meanPct,
        latestMinPct = latest.minPct,
        personalMedianPct = personalMed,
        latestPctAtOrAbove95 = latest.pctAtOrAbove95,
        latestT90Pct = latest.t90Pct,
        status = status,
    )
}

// ── 9. Overnight Oxygen Dip Estimate (>= 3% Drops — Wearable Estimate Only) ─────────────────

private const val SPO2_DIP_MIN_SAMPLES = 10
private const val SPO2_DIP_THRESHOLD_PCT = 3.0
private const val SPO2_RECOVERY_REBOUND_PCT = 2.0
private const val SPO2_RECOVERY_TO_BASELINE_MARGIN = 1.5
private const val SPO2_BASELINE_WINDOW = 10

data class OxygenDipEvent(
    val nadirIndex: Int,
    val baselinePct: Double,
    val nadirPct: Double,
    val dropPct: Double,
)

data class OvernightOxygenDipsResult(
    val state: CardState,
    val qualifyingNights: Int,
    val nightDate: String?,
    val durationHours: Double?,
    val samples: List<Double>,
    val dips: List<OxygenDipEvent>,
    val dipCount: Int,
    val dipsPerHour: Double?,
    val deepestDropPct: Double?,
    val lowestNadirPct: Double?,
)

fun computeOvernightOxygenDips(summary: Summary): OvernightOxygenDipsResult {
    data class Spo2SeriesNight(
        val date: String,
        val durationHours: Double?,
        val samples: List<Double>,
    )

    val qualifying = primaryNightsByWakeDate(summary).mapNotNull { (date, night) ->
        val valid = night.series?.spo2.orEmpty()
            .filter { it.isFinite() && it in MIN_PHYSIO_SPO2_PCT..MAX_PHYSIO_SPO2_PCT }
        if (valid.size < SPO2_DIP_MIN_SAMPLES) return@mapNotNull null
        val hours = night.inBedH?.takeIf { it.isFinite() && it >= 0.5 }
        Spo2SeriesNight(date.toString(), hours, valid)
    }

    if (qualifying.isEmpty()) {
        return OvernightOxygenDipsResult(
            state = CardState.gate("nights with overnight SpO2 curve", 0, 1),
            qualifyingNights = 0,
            nightDate = null,
            durationHours = null,
            samples = emptyList(),
            dips = emptyList(),
            dipCount = 0,
            dipsPerHour = null,
            deepestDropPct = null,
            lowestNadirPct = null,
        )
    }

    val latest = qualifying.last()
    val dips = detectOxygenDips(latest.samples)
    val dipsPerHour = latest.durationHours?.let { dips.size.toDouble() / it }

    return OvernightOxygenDipsResult(
        state = CardState.Ready,
        qualifyingNights = qualifying.size,
        nightDate = latest.date,
        durationHours = latest.durationHours,
        samples = latest.samples,
        dips = dips,
        dipCount = dips.size,
        dipsPerHour = dipsPerHour,
        deepestDropPct = dips.maxOfOrNull { it.dropPct },
        lowestNadirPct = latest.samples.minOrNull(),
    )
}

/**
 * State-machine detector for discrete >= 3% SpO2 drops relative to a trailing 90th-percentile
 * baseline. Prevents flat or prolonged troughs from being double-counted as multiple dips.
 * Explicitly a consumer wearable estimate, NOT a clinical ODI or sleep apnea diagnostic metric.
 */
internal fun detectOxygenDips(samples: List<Double>): List<OxygenDipEvent> {
    if (samples.size < 2) return emptyList()
    val events = ArrayList<OxygenDipEvent>()

    var inDip = false
    var dipBaseline = 0.0
    var dipNadirIdx = -1
    var dipNadirVal = 100.0

    for (i in 1 until samples.size) {
        val v = samples[i]
        if (!inDip) {
            val winStart = max(0, i - SPO2_BASELINE_WINDOW)
            val preceding = samples.subList(winStart, i).sorted()
            val base = bodyQuantileR7(preceding, 0.90) ?: preceding.last()
            if (base - v >= SPO2_DIP_THRESHOLD_PCT - 1e-9) {
                inDip = true
                dipBaseline = base
                dipNadirIdx = i
                dipNadirVal = v
            }
        } else {
            if (v < dipNadirVal) {
                dipNadirVal = v
                dipNadirIdx = i
            }
            val recoveredNearBaseline = v >= dipBaseline - SPO2_RECOVERY_TO_BASELINE_MARGIN
            val reboundedFromNadir = v >= dipNadirVal + SPO2_RECOVERY_REBOUND_PCT
            if (recoveredNearBaseline || reboundedFromNadir) {
                events.add(
                    OxygenDipEvent(
                        nadirIndex = dipNadirIdx,
                        baselinePct = dipBaseline,
                        nadirPct = dipNadirVal,
                        dropPct = max(0.0, dipBaseline - dipNadirVal),
                    )
                )
                inDip = false
            }
        }
    }

    if (inDip && dipNadirIdx >= 0) {
        events.add(
            OxygenDipEvent(
                nadirIndex = dipNadirIdx,
                baselinePct = dipBaseline,
                nadirPct = dipNadirVal,
                dropPct = max(0.0, dipBaseline - dipNadirVal),
            )
        )
    }

    return events
}
