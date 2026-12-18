package md.thomas.openoura.cards.rhythm

import md.thomas.openoura.aggregations.CircadianActivityShowcase
import md.thomas.openoura.aggregations.CircadianBiomarkersSummary
import md.thomas.openoura.aggregations.CosinorFit
import md.thomas.openoura.aggregations.HourlyHrShowcase
import md.thomas.openoura.aggregations.buildCircadianActivity
import md.thomas.openoura.aggregations.buildHourlyHrShowcase
import md.thomas.openoura.aggregations.computeCircadianBiomarkers
import md.thomas.openoura.aggregations.decodeHourlyHr
import md.thomas.openoura.aggregations.wrapClockHour
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.core.isValidEpochSec
import md.thomas.openoura.cards.core.safeInstantOfEpochSecond
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure JVM engines for the Rhythm domain's `Clocks` and `Circadian` sections.
 * Zero Android or Compose imports so every calculation runs deterministically on the JVM.
 */

// ── 1. 24-Hour Heart Rate Clock (Inherited CircadianHrRangeChart) ───────────────────────────

const val HR_CLOCK_MIN_HOURS = 3

data class HrClockSummary(
    val showcase: HourlyHrShowcase,
    val populatedHours: Int,
    val observedDays: Int,
    val peakHour: Int?,
    val lowestHour: Int?,
    val peakMedianBpm: Double?,
    val lowestMedianBpm: Double?,
    val diurnalSwingBpm: Double?,
    val state: CardState,
)

fun computeHrClockSummary(hourlyHrRaw: String?): HrClockSummary {
    val showcase = buildHourlyHrShowcase(decodeHourlyHr(hourlyHrRaw))
    val populated = showcase.circadianHours.filter { it.medianBpm != null && it.medianBpm.isFinite() }
    val peak = populated.maxByOrNull { it.medianBpm!! }
    val low = populated.minByOrNull { it.medianBpm!! }
    val swing = if (peak?.medianBpm != null && low?.medianBpm != null) {
        max(0.0, peak.medianBpm - low.medianBpm)
    } else {
        null
    }
    return HrClockSummary(
        showcase = showcase,
        populatedHours = populated.size,
        observedDays = showcase.observedDayCount,
        peakHour = peak?.hour,
        lowestHour = low?.hour,
        peakMedianBpm = peak?.medianBpm,
        lowestMedianBpm = low?.medianBpm,
        diurnalSwingBpm = swing,
        state = rhythmGate(
            singular = "clock hour of heart rate",
            plural = "clock hours of heart rate",
            have = populated.size,
            need = HR_CLOCK_MIN_HOURS,
        ),
    )
}

// ── 2. 24-Hour Activity Clock (Inherited CircadianMetChart, strictly no intensity zones) ────

const val ACTIVITY_CLOCK_MIN_DAYS = 2

data class ActivityClockSummary(
    val showcase: CircadianActivityShowcase,
    val profileDays: Int,
    val populatedHours: Int,
    val peakHour: Int?,
    val quietestHour: Int?,
    val peakMedianMet: Double?,
    val quietMedianMet: Double?,
    val state: CardState,
)

fun computeActivityClockSummary(summary: Summary): ActivityClockSummary {
    val showcase = buildCircadianActivity(summary)
    val populated = showcase.circadianHours.filter { it.medianMet != null && it.sampleDays > 0 }
    val peak = populated.maxByOrNull { it.medianMet!! }
    val quiet = populated.minByOrNull { it.medianMet!! }

    val state = if (showcase.profileDayCount < ACTIVITY_CLOCK_MIN_DAYS) {
        rhythmGate("day of activity profile", "days of activity profiles", showcase.profileDayCount, ACTIVITY_CLOCK_MIN_DAYS)
    } else if (populated.size < 2) {
        rhythmGate("clock hour of activity", "clock hours of activity", populated.size, 2)
    } else {
        CardState.Ready
    }

    return ActivityClockSummary(
        showcase = showcase,
        profileDays = showcase.profileDayCount,
        populatedHours = populated.size,
        peakHour = peak?.hour,
        quietestHour = quiet?.hour,
        peakMedianMet = peak?.medianMet,
        quietMedianMet = quiet?.medianMet,
        state = state,
    )
}

// ── 3. 24-Hour Skin Temperature Rhythm (Kräuchi 2007, °C -> °F display) ─────────────────────

const val TEMP_CLOCK_MIN_HOURS = 4
private const val MIN_PHYSIO_SKIN_TEMP_C = 20.0
private const val MAX_PHYSIO_SKIN_TEMP_C = 43.0

data class CircadianTempBucket(
    val hour: Int, // 0..23
    val medianF: Double?,
    val p25F: Double?,
    val p75F: Double?,
    val minF: Double?,
    val maxF: Double?,
    val sampleCount: Int,
    val dayCount: Int,
)

data class CircadianTempProfile(
    val buckets: List<CircadianTempBucket>,
    val populatedHours: Int,
    val totalSamples: Int,
    val observedDays: Int,
    val peakHour: Int?,
    val troughHour: Int?,
    val peakMedianF: Double?,
    val troughMedianF: Double?,
    val diurnalRangeF: Double?,
    /** Mean evening/night median (20:00..05:59) minus daytime median (09:00..17:59), in °F. */
    val eveningRiseF: Double?,
    val state: CardState,
)

/**
 * Aggregates continuous distal finger skin temperature readings (`tempsC`: unix seconds to °C)
 * by local clock hour (`0..23`) and converts to US Imperial °F via [Units.cToF].
 *
 * When multiple days exist for a clock hour, computes per-(day, hour) medians first so a single
 * high-density day never dominates multi-day hourly medians.
 */
fun computeCircadianTempProfile(
    tempsC: List<Pair<Long, Double>>,
    zone: ZoneId = ZoneId.systemDefault(),
): CircadianTempProfile {
    val samplesByHour = Array(HOURS_PER_DAY) { ArrayList<Double>() }
    val perDayHour = Array(HOURS_PER_DAY) { HashMap<LocalDate, ArrayList<Double>>() }
    val allDates = HashSet<LocalDate>()
    var validSamples = 0

    for ((unixSec, tempC) in tempsC) {
        if (!isValidEpochSec(unixSec) || !tempC.isFinite()) continue
        if (tempC !in MIN_PHYSIO_SKIN_TEMP_C..MAX_PHYSIO_SKIN_TEMP_C) continue
        val zdt = safeInstantOfEpochSecond(unixSec).atZone(zone)
        val date = zdt.toLocalDate()
        val hour = zdt.hour
        val tempF = Units.cToF(tempC)

        allDates.add(date)
        samplesByHour[hour].add(tempF)
        perDayHour[hour].getOrPut(date) { ArrayList() }.add(tempF)
        validSamples++
    }

    val buckets = (0 until HOURS_PER_DAY).map { h ->
        val raw = samplesByHour[h]
        val dayMap = perDayHour[h]
        if (raw.isEmpty()) {
            CircadianTempBucket(
                hour = h,
                medianF = null,
                p25F = null,
                p75F = null,
                minF = null,
                maxF = null,
                sampleCount = 0,
                dayCount = 0,
            )
        } else {
            val statsSource = if (dayMap.size >= 2) {
                dayMap.values.mapNotNull(::medianFinite)
            } else {
                raw
            }
            CircadianTempBucket(
                hour = h,
                medianF = medianFinite(statsSource),
                p25F = quantileR7Finite(statsSource, 0.25),
                p75F = quantileR7Finite(statsSource, 0.75),
                minF = raw.minOrNull(),
                maxF = raw.maxOrNull(),
                sampleCount = raw.size,
                dayCount = dayMap.size,
            )
        }
    }

    val populated = buckets.filter { it.medianF != null }
    val peak = populated.maxByOrNull { it.medianF!! }
    val trough = populated.minByOrNull { it.medianF!! }
    val rangeF = if (peak?.medianF != null && trough?.medianF != null) {
        max(0.0, peak.medianF - trough.medianF)
    } else {
        null
    }

    // Kräuchi (2007) distal evening/night vasodilation plateau (20:00..05:59) vs daytime trough (09:00..17:59).
    val nightVals = populated
        .filter { it.hour >= 20 || it.hour <= 5 }
        .mapNotNull { it.medianF }
    val dayVals = populated
        .filter { it.hour in 9..17 }
        .mapNotNull { it.medianF }
    val eveningRiseF = if (nightVals.size >= 2 && dayVals.size >= 2) {
        val nMean = meanFinite(nightVals)
        val dMean = meanFinite(dayVals)
        if (nMean != null && dMean != null) nMean - dMean else null
    } else {
        null
    }

    return CircadianTempProfile(
        buckets = buckets,
        populatedHours = populated.size,
        totalSamples = validSamples,
        observedDays = allDates.size,
        peakHour = peak?.hour,
        troughHour = trough?.hour,
        peakMedianF = peak?.medianF,
        troughMedianF = trough?.medianF,
        diurnalRangeF = rangeF,
        eveningRiseF = eveningRiseF,
        state = rhythmGate(
            singular = "clock hour of skin temp",
            plural = "clock hours of skin temp",
            have = populated.size,
            need = TEMP_CLOCK_MIN_HOURS,
        ),
    )
}

// ── 4. Activity Cosinor Fit (Inherited Refinetti 2007 CosinorClockChart) ────────────────────

const val ACTIVITY_COSINOR_MIN_DAYS = 2

data class ActivityCosinorCardData(
    val circadian: CircadianBiomarkersSummary,
    val daysCount: Int,
    val fit: CosinorFit?,
    val bathyphaseHour: Double?,
    val state: CardState,
)

fun computeActivityCosinorCard(summary: Summary): ActivityCosinorCardData {
    val circadian = computeCircadianBiomarkers(summary)
    val fit = circadian.cosinor
    val bathy = fit?.let { wrapClockHour(it.acrophaseHour + 12.0) }
    val state = when {
        circadian.daysCount < ACTIVITY_COSINOR_MIN_DAYS -> rhythmGate(
            singular = "full 24h activity day",
            plural = "full 24h activity days",
            have = circadian.daysCount,
            need = ACTIVITY_COSINOR_MIN_DAYS,
        )
        fit == null -> CardState.NeedsData("full 24h activity days", circadian.daysCount, ACTIVITY_COSINOR_MIN_DAYS)
        else -> CardState.Ready
    }
    return ActivityCosinorCardData(
        circadian = circadian,
        daysCount = circadian.daysCount,
        fit = fit,
        bathyphaseHour = bathy,
        state = state,
    )
}

// ── 5. Heart Rate Cosinor Phase & Amplitude (Refinetti 2007 + Bowman 2021) ──────────────────

const val HR_COSINOR_MIN_HOURS = 18
const val HR_COSINOR_REQUIRED_BLOCKS = 4

data class HrCosinorSummary(
    val observedHourlyBpm: List<Double?>, // length 24
    val populatedHours: Int,
    val coveredBlocks: Int,
    val observedDays: Int,
    val fit: CosinorFit?,
    val acrophaseHour: Double?,
    val nadirHour: Double?,
    val peakToTroughBpm: Double?,
    val activityAcrophaseHour: Double?,
    /** Signed circular lag (HR acrophase minus Activity acrophase) in minutes. */
    val cardiacVsActivityLagMin: Double?,
    val state: CardState,
)

fun computeHrCosinor(hourlyHrRaw: String?, summary: Summary): HrCosinorSummary {
    val showcase = buildHourlyHrShowcase(decodeHourlyHr(hourlyHrRaw))
    val observedList = showcase.circadianHours.map { b ->
        b.medianBpm?.takeIf { it.isFinite() && it > 0.0 }
    }
    val observedMap = LinkedHashMap<Int, Double>()
    observedList.forEachIndexed { h, v ->
        if (v != null) observedMap[h] = v
    }

    val populatedHours = observedMap.size
    val coveredBlocks = (0 until HR_COSINOR_REQUIRED_BLOCKS).count { block ->
        val start = block * 6
        val end = start + 5
        (start..end).any { it in observedMap }
    }

    val fit = if (populatedHours >= HR_COSINOR_MIN_HOURS && coveredBlocks >= HR_COSINOR_REQUIRED_BLOCKS) {
        fitGeneralCosinor24h(observedMap)
    } else {
        null
    }

    val actCircadian = computeCircadianBiomarkers(summary)
    val actAcro = actCircadian.cosinor
        ?.takeIf { actCircadian.daysCount >= 1 && it.amplitude > 1e-6 }
        ?.acrophaseHour

    val lagMin = if (fit != null && fit.amplitude > 1e-6 && actAcro != null) {
        signedCircularDiffHours(actAcro, fit.acrophaseHour) * 60.0
    } else {
        null
    }

    val state = when {
        populatedHours < HR_COSINOR_MIN_HOURS -> rhythmGate(
            singular = "clock hour of heart rate",
            plural = "clock hours of heart rate",
            have = populatedHours,
            need = HR_COSINOR_MIN_HOURS,
        )
        coveredBlocks < HR_COSINOR_REQUIRED_BLOCKS -> rhythmGate(
            singular = "6-hour clock block of heart rate",
            plural = "6-hour clock blocks of heart rate",
            have = coveredBlocks,
            need = HR_COSINOR_REQUIRED_BLOCKS,
        )
        fit == null -> CardState.NeedsData("clock hours of heart rate", populatedHours, HR_COSINOR_MIN_HOURS)
        else -> CardState.Ready
    }

    return HrCosinorSummary(
        observedHourlyBpm = observedList,
        populatedHours = populatedHours,
        coveredBlocks = coveredBlocks,
        observedDays = showcase.observedDayCount,
        fit = fit,
        acrophaseHour = fit?.acrophaseHour,
        nadirHour = fit?.let { wrapClockHour(it.acrophaseHour + 12.0) },
        peakToTroughBpm = fit?.let { it.amplitude * 2.0 },
        activityAcrophaseHour = actAcro,
        cardiacVsActivityLagMin = lagMin,
        state = state,
    )
}

// ── 6. Biphasic 12-Hour Harmonic Rhythm (Cornelissen 2014 + Monk 2005) ──────────────────────

const val BIPHASIC_MIN_DAYS = 3

data class BiphasicHarmonicSummary(
    val daysCount: Int,
    val observedHourly: List<Double>, // length 24 when daysCount > 0
    val mesor: Double?,
    val amp24: Double?,
    val acrophase24Hour: Double?,
    val amp12: Double?,
    val acrophase12Hour: Double?,
    val harmonicRatio: Double?, // amp12 / amp24
    val r2Circadian: Double?,
    val r2Harmonic12: Double?,
    val r2Combined: Double?,
    val fitted24Curve96: List<Double>,       // 96 points (15-min steps 0.0..23.75)
    val fittedCombinedCurve96: List<Double>, // 96 points (24h + 12h harmonic)
    val morningPeakHour: Double?,
    val middayDipHour: Double?,
    val eveningPeakHour: Double?,
    val middayDipDepthMet: Double?,
    val patternLabel: String?, // "biphasic" | "mild dip" | "single peak"
    val state: CardState,
)

/**
 * Fits a two-component orthogonal Fourier harmonic cosinor (`24h + 12h`, Cornelissen 2014) to the
 * multi-day 24-hour mean MET curve to quantify biphasic structure and the afternoon post-lunch dip
 * (Monk 2005).
 */
fun computeBiphasicHarmonic(summary: Summary): BiphasicHarmonicSummary {
    val days = extractCompleteHourlyMetDays(summary)
    val d = days.size
    if (d == 0) {
        return BiphasicHarmonicSummary(
            daysCount = 0,
            observedHourly = emptyList(),
            mesor = null,
            amp24 = null,
            acrophase24Hour = null,
            amp12 = null,
            acrophase12Hour = null,
            harmonicRatio = null,
            r2Circadian = null,
            r2Harmonic12 = null,
            r2Combined = null,
            fitted24Curve96 = emptyList(),
            fittedCombinedCurve96 = emptyList(),
            morningPeakHour = null,
            middayDipHour = null,
            eveningPeakHour = null,
            middayDipDepthMet = null,
            patternLabel = null,
            state = rhythmGate("full 24h activity day", "full 24h activity days", 0, BIPHASIC_MIN_DAYS),
        )
    }

    val hourly = List(HOURS_PER_DAY) { h ->
        var s = 0.0
        for (row in days) s += row.hours[h]
        s / d
    }

    var sumY = 0.0
    var sumC1 = 0.0
    var sumS1 = 0.0
    var sumC2 = 0.0
    var sumS2 = 0.0
    for (h in 0 until HOURS_PER_DAY) {
        val y = hourly[h]
        val w1 = OMEGA_24H * h
        val w2 = 2.0 * w1
        sumY += y
        sumC1 += y * cos(w1)
        sumS1 += y * sin(w1)
        sumC2 += y * cos(w2)
        sumS2 += y * sin(w2)
    }

    val mesor = sumY / HOURS_PER_DAY
    val beta24 = (2.0 / HOURS_PER_DAY) * sumC1
    val gamma24 = (2.0 / HOURS_PER_DAY) * sumS1
    val beta12 = (2.0 / HOURS_PER_DAY) * sumC2
    val gamma12 = (2.0 / HOURS_PER_DAY) * sumS2

    val amp24 = sqrt(beta24 * beta24 + gamma24 * gamma24)
    val amp12 = sqrt(beta12 * beta12 + gamma12 * gamma12)

    var phi24 = atan2(gamma24, beta24)
    if (phi24 < 0.0) phi24 += 2.0 * PI
    val acro24 = wrapClockHour((phi24 / (2.0 * PI)) * 24.0)

    var phi12 = atan2(gamma12, beta12)
    if (phi12 < 0.0) phi12 += 2.0 * PI
    val acro12 = ((phi12 / (2.0 * PI)) * 12.0) % 12.0

    var ssTot = 0.0
    for (h in 0 until HOURS_PER_DAY) {
        val dy = hourly[h] - mesor
        ssTot += dy * dy
    }

    val r2Circ: Double?
    val r2Harm: Double?
    val r2Comb: Double?
    if (ssTot > 1e-12) {
        val reg24 = 12.0 * amp24 * amp24
        val reg12 = 12.0 * amp12 * amp12
        r2Circ = (reg24 / ssTot).coerceIn(0.0, 1.0)
        r2Harm = (reg12 / ssTot).coerceIn(0.0, 1.0)
        r2Comb = ((reg24 + reg12) / ssTot).coerceIn(0.0, 1.0)
    } else {
        r2Circ = null
        r2Harm = null
        r2Comb = null
    }

    val harmonicRatio = if (amp24 > 1e-6) amp12 / amp24 else null

    val curve24 = List(BINS_15MIN_PER_DAY) { idx ->
        val t = idx * 0.25
        val w1 = OMEGA_24H * t
        mesor + beta24 * cos(w1) + gamma24 * sin(w1)
    }
    val curveComb = List(BINS_15MIN_PER_DAY) { idx ->
        val t = idx * 0.25
        val w1 = OMEGA_24H * t
        val w2 = 2.0 * w1
        mesor + beta24 * cos(w1) + gamma24 * sin(w1) + beta12 * cos(w2) + gamma12 * sin(w2)
    }

    // Detect daytime midday dip (11:00..17:00 = indices 44..68) flanked by a morning peak (06:00..dip)
    // and an afternoon/evening peak (dip..22:00).
    var bestDipIdx: Int? = null
    var bestMorningIdx: Int? = null
    var bestEveningIdx: Int? = null
    var bestDipDepth = 0.0

    for (idx in 44..68) {
        val v = curveComb[idx]
        if (v <= curveComb[idx - 1] && v <= curveComb[idx + 1] &&
            (v < curveComb[idx - 1] || v < curveComb[idx + 1])
        ) {
            var mIdx = 24
            var mVal = Double.NEGATIVE_INFINITY
            for (i in 24 until idx) {
                if (curveComb[i] > mVal) {
                    mVal = curveComb[i]
                    mIdx = i
                }
            }
            var eIdx = idx + 1
            var eVal = Double.NEGATIVE_INFINITY
            for (i in (idx + 1)..88) {
                if (curveComb[i] > eVal) {
                    eVal = curveComb[i]
                    eIdx = i
                }
            }
            val depth = min(mVal, eVal) - v
            if (depth > 0.02 && depth > bestDipDepth) {
                bestDipDepth = depth
                bestDipIdx = idx
                bestMorningIdx = mIdx
                bestEveningIdx = eIdx
            }
        }
    }

    val patternLabel = when {
        bestDipIdx != null && (harmonicRatio ?: 0.0) >= 0.35 -> "biphasic"
        bestDipIdx != null || (harmonicRatio ?: 0.0) >= 0.25 -> "mild dip"
        else -> "single peak"
    }

    val state = rhythmGate("full 24h activity day", "full 24h activity days", d, BIPHASIC_MIN_DAYS)

    return BiphasicHarmonicSummary(
        daysCount = d,
        observedHourly = hourly,
        mesor = mesor,
        amp24 = amp24,
        acrophase24Hour = acro24,
        amp12 = amp12,
        acrophase12Hour = acro12,
        harmonicRatio = harmonicRatio,
        r2Circadian = r2Circ,
        r2Harmonic12 = r2Harm,
        r2Combined = r2Comb,
        fitted24Curve96 = curve24,
        fittedCombinedCurve96 = curveComb,
        morningPeakHour = bestMorningIdx?.let { it * 0.25 },
        middayDipHour = bestDipIdx?.let { it * 0.25 },
        eveningPeakHour = bestEveningIdx?.let { it * 0.25 },
        middayDipDepthMet = if (bestDipIdx != null) bestDipDepth else null,
        patternLabel = patternLabel,
        state = state,
    )
}

// ── 7. Circadian Phase Alignment (Sleep Midpoint vs L5 vs Activity Peak vs HR Nadir) ────────

const val PHASE_ALIGN_MIN_NIGHTS = 3
const val PHASE_ALIGN_MIN_ACTIVITY_DAYS = 3

data class PhaseAlignmentSummary(
    val nightsCount: Int,
    val activityDaysCount: Int,
    val sleepOnsetHour: Double?,
    val sleepOffsetHour: Double?,
    val sleepMidpointHour: Double?,
    val l5MidpointHour: Double?,
    val activityAcrophaseHour: Double?,
    val hrNadirHour: Double?,
    /** Forward hours from median sleep midpoint to activity acrophase (typical entrained: 9.5..14.0h). */
    val sleepToActivityAngleH: Double?,
    /** Signed circular offset (L5 center minus sleep midpoint) in minutes. */
    val l5VsSleepOffsetMin: Double?,
    /** Signed circular offset (HR nadir minus sleep midpoint) in minutes, when HR cosinor is ready. */
    val hrNadirVsSleepOffsetMin: Double?,
    val alignmentLabel: String?, // "aligned" | "early peak" | "late peak"
    val state: CardState,
)

fun computePhaseAlignment(summary: Summary, hourlyHrRaw: String?): PhaseAlignmentSummary {
    val sleeps = extractPrimarySleepEpisodes(summary)
    val nightsCount = sleeps.size

    val medOnsetNoon = medianFinite(sleeps.map { it.onsetNoonShifted })
    val medOffsetNoon = medianFinite(sleeps.map { it.offsetNoonShifted })
    val medMidNoon = medianFinite(sleeps.map { it.midpointNoonShifted })

    val sleepOnset = medOnsetNoon?.let(::fromNoonShiftedHour)
    val sleepOffset = medOffsetNoon?.let(::fromNoonShiftedHour)
    val sleepMid = medMidNoon?.let(::fromNoonShiftedHour)

    val circadian = computeCircadianBiomarkers(summary)
    val actDays = circadian.daysCount
    val actAcro = circadian.cosinor
        ?.takeIf { actDays >= 1 && it.amplitude > 1e-6 }
        ?.acrophaseHour

    val npcra = computeNpcraAmplitude(summary)
    val l5Mid = npcra.l5MidpointHour

    val hrCosinor = computeHrCosinor(hourlyHrRaw, summary)
    val hrNadir = if (hrCosinor.state is CardState.Ready) hrCosinor.nadirHour else null

    val angleH = if (sleepMid != null && actAcro != null) {
        forwardClockDiffHours(sleepMid, actAcro)
    } else {
        null
    }

    val l5OffsetMin = if (sleepMid != null && l5Mid != null) {
        signedCircularDiffHours(sleepMid, l5Mid) * 60.0
    } else {
        null
    }

    val hrNadirOffsetMin = if (sleepMid != null && hrNadir != null) {
        signedCircularDiffHours(sleepMid, hrNadir) * 60.0
    } else {
        null
    }

    val alignmentLabel = angleH?.let {
        when {
            it in 9.5..14.0 -> "aligned"
            it < 9.5 -> "early peak"
            else -> "late peak"
        }
    }

    val state = when {
        nightsCount < PHASE_ALIGN_MIN_NIGHTS -> rhythmGate(
            singular = "night with sleep timing",
            plural = "nights with sleep timing",
            have = nightsCount,
            need = PHASE_ALIGN_MIN_NIGHTS,
        )
        actDays < PHASE_ALIGN_MIN_ACTIVITY_DAYS -> rhythmGate(
            singular = "full 24h activity day",
            plural = "full 24h activity days",
            have = actDays,
            need = PHASE_ALIGN_MIN_ACTIVITY_DAYS,
        )
        angleH == null -> CardState.NeedsData("full 24h activity days", actDays, PHASE_ALIGN_MIN_ACTIVITY_DAYS)
        else -> CardState.Ready
    }

    return PhaseAlignmentSummary(
        nightsCount = nightsCount,
        activityDaysCount = actDays,
        sleepOnsetHour = sleepOnset,
        sleepOffsetHour = sleepOffset,
        sleepMidpointHour = sleepMid,
        l5MidpointHour = l5Mid,
        activityAcrophaseHour = actAcro,
        hrNadirHour = hrNadir,
        sleepToActivityAngleH = angleH,
        l5VsSleepOffsetMin = l5OffsetMin,
        hrNadirVsSleepOffsetMin = hrNadirOffsetMin,
        alignmentLabel = alignmentLabel,
        state = state,
    )
}
