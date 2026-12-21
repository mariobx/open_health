package md.thomas.openoura.cards.dna

import md.thomas.openoura.aggregations.formatClockHour
import md.thomas.openoura.aggregations.parseClockHour
import md.thomas.openoura.aggregations.shiftBedtimeHour
import md.thomas.openoura.aggregations.wrapClockHour
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import md.thomas.openoura.dna.DnaPanelsEngine
import md.thomas.openoura.dna.DnaRepository
import md.thomas.openoura.trends.exactMedian
import md.thomas.openoura.trends.parseStoredLocalDay
import java.time.LocalDate
import java.util.Locale
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Pure JVM analytics engine for Widget 14 (`dna_ring_synergy`):
 * Nature vs Nurture Mirrored Dumbbell Alignment Spectrum comparing genetic tendencies from
 * [DnaPanelsEngine.DnaSuiteSnapshot] against observed ring biometrics from [Summary] across
 * 5 physiological tracks (Chronotype, Sleep Need, Aerobic Potential, Stress & HRV, Vascular Age).
 *
 * Works immediately on Day 1 whenever a DNA report is loaded; individual tracks gracefully show
 * "Waiting for ring baseline" until enough ring nights or vitals arrive.
 *
 * ZERO Android or Compose imports. Never logs personal genotypes.
 */

internal const val SYNERGY_ALIGNED_THRESHOLD = 0.22
internal const val SYNERGY_SHIFTED_THRESHOLD = 0.40
internal const val SYNERGY_CHRONOTYPE_MIN_NIGHTS = 4
internal const val SYNERGY_SLEEP_MIN_NIGHTS = 3
internal const val SYNERGY_HRV_MIN_NIGHTS = 3
internal const val SYNERGY_STEPS_MIN_DAYS = 3
internal const val SYNERGY_RHR_MIN_NIGHTS = 3

enum class SynergyAlignment(val label: String) {
    ALIGNED("Aligned"),
    SHIFTED("Shifted"),
    DIVERGENT("Divergent"),
    WAITING_RING("Waiting for ring baseline"),
    WAITING_DNA("DNA marker missing"),
}

data class DnaSynergyTrack(
    val id: String,
    val title: String,
    val leftPole: String,
    val rightPole: String,
    val dnaPosition: Double?,       // 0.0 .. 1.0 (left pole to right pole)
    val ringPosition: Double?,      // 0.0 .. 1.0 (left pole to right pole)
    val dnaValueLabel: String,
    val ringValueLabel: String,
    val alignment: SynergyAlignment,
    val alignmentScore: Double?,    // 1.0 - |dna - ring|, null when either side missing
    val insight: String,
    val ringRequirementHint: String?,
)

data class DnaRingSynergyModel(
    val state: CardState,
    val tracks: List<DnaSynergyTrack>,
    val dnaReadyTrackCount: Int,
    val matchedTrackCount: Int,
    val alignedTrackCount: Int,
    val concordancePct: Double?,
    val headline: String,
)

/**
 * Computes all 5 Nature vs Nurture synergy tracks pairing [dnaSuite] with [summary].
 */
fun computeDnaRingSynergy(
    dnaSuite: DnaPanelsEngine.DnaSuiteSnapshot?,
    summary: Summary,
): DnaRingSynergyModel {
    val gate = CardState.gate("DNA report loaded", have = if (dnaSuite != null) 1 else 0, need = 1)
    if (dnaSuite == null) {
        return DnaRingSynergyModel(
            state = gate,
            tracks = emptyList(),
            dnaReadyTrackCount = 0,
            matchedTrackCount = 0,
            alignedTrackCount = 0,
            concordancePct = null,
            headline = "No DNA",
        )
    }

    val primaryNights = primaryNightsOrdered(summary)
    val recent14Nights = primaryNights.takeLast(14).map { it.second }

    val tracks = listOf(
        buildChronotypeTrack(dnaSuite, recent14Nights),
        buildSleepNeedTrack(dnaSuite, recent14Nights),
        buildAerobicTrack(dnaSuite, summary, recent14Nights),
        buildStressHrvTrack(dnaSuite, summary, recent14Nights),
        buildVascularTrack(dnaSuite, summary, recent14Nights),
    )

    val dnaReady = tracks.count { it.dnaPosition != null }
    val matched = tracks.filter { it.alignmentScore != null }
    val aligned = matched.count { it.alignment == SynergyAlignment.ALIGNED }
    val concordancePct = if (matched.isNotEmpty()) {
        matched.mapNotNull { it.alignmentScore }.average() * 100.0
    } else {
        null
    }

    val headline = when {
        matched.isNotEmpty() -> "$aligned/${matched.size} aligned"
        else -> "DNA loaded"
    }

    return DnaRingSynergyModel(
        state = CardState.Ready,
        tracks = tracks,
        dnaReadyTrackCount = dnaReady,
        matchedTrackCount = matched.size,
        alignedTrackCount = aligned,
        concordancePct = concordancePct,
        headline = headline,
    )
}

// ── Track 1: Chronotype ───────────────────────────────────────────────────────────────────────

private fun buildChronotypeTrack(
    dna: DnaPanelsEngine.DnaSuiteSnapshot,
    recentNights: List<NightRow>,
): DnaSynergyTrack {
    val dnaPos = dna.sleep.chronotypePosition?.takeIf { it.isFinite() }?.coerceIn(0.04, 0.96)
    val dnaLabel = if (dnaPos != null) dna.sleep.chronotypeLabel else "Not called"

    val midpoints = ArrayList<Double>()
    for (n in recentNights) {
        val s = parseClockHour(n.start)?.let(::shiftBedtimeHour) ?: continue
        val eRaw = parseClockHour(n.end) ?: continue
        var e = eRaw
        while (e <= s) e += 24.0
        val dur = e - s
        if (dur in 2.5..15.0) {
            midpoints.add((s + e) / 2.0) // typically 25.0 (01:00) .. 30.0 (06:00)
        }
    }

    val ringPos: Double?
    val ringLabel: String
    val hint: String?
    if (midpoints.size >= SYNERGY_CHRONOTYPE_MIN_NIGHTS) {
        val medMid = exactMedian(midpoints)!!
        // Map 06:00 (30.0) -> 0.0 (Night Owl) and 01:30 (25.5) -> 1.0 (Morning Lark)
        ringPos = linearMap(medMid, 30.0, 25.5).coerceIn(0.04, 0.96)
        ringLabel = "${formatClockHour(wrapClockHour(medMid))} midpoint"
        hint = null
    } else {
        ringPos = null
        ringLabel = "Waiting for ring baseline"
        hint = "Needs $SYNERGY_CHRONOTYPE_MIN_NIGHTS sleep nights (${midpoints.size}/$SYNERGY_CHRONOTYPE_MIN_NIGHTS)."
    }

    val (alignment, score) = scoreAlignment(dnaPos, ringPos)
    val insight = when (alignment) {
        SynergyAlignment.ALIGNED -> "Your sleep midpoint matches your genetic chronotype timing."
        SynergyAlignment.SHIFTED -> "Your observed sleep schedule sits slightly offset from your genetic clock tendency."
        SynergyAlignment.DIVERGENT -> "Your current sleep timing runs opposite to your genetic chronotype; light timing and routine dominate."
        SynergyAlignment.WAITING_RING -> "Your chronotype genetics are ready. Wear the ring for $SYNERGY_CHRONOTYPE_MIN_NIGHTS nights to compare against your real sleep midpoint."
        SynergyAlignment.WAITING_DNA -> "No chronotype markers were called in this genome report."
    }

    return DnaSynergyTrack(
        id = "chronotype",
        title = "Chronotype",
        leftPole = "Night Owl",
        rightPole = "Morning Lark",
        dnaPosition = dnaPos,
        ringPosition = ringPos,
        dnaValueLabel = dnaLabel,
        ringValueLabel = ringLabel,
        alignment = alignment,
        alignmentScore = score,
        insight = insight,
        ringRequirementHint = hint,
    )
}

// ── Track 2: Sleep Need & Depth ───────────────────────────────────────────────────────────────

private fun buildSleepNeedTrack(
    dna: DnaPanelsEngine.DnaSuiteSnapshot,
    recentNights: List<NightRow>,
): DnaSynergyTrack {
    val sleepTraits = dna.sleep.subgroups.flatMap { it.traits }.filter { DnaPanelsEngine.isMatched(it) }
    val targetRsids = setOf("rs73598374", "rs11046205", "rs1823125", "rs2653349")
    val focused = sleepTraits.filter { it.rsid.trim().lowercase(Locale.US) in targetRsids }

    val dnaPos: Double? = when {
        focused.isNotEmpty() -> {
            val scores = focused.map { t ->
                val rsid = t.rsid.trim().lowercase(Locale.US)
                val geno = DnaPanelsEngine.normalizeDiploidAlleles(t.genotype)
                when {
                    rsid == "rs73598374" && geno != null -> {
                        // ADA G22A: A allele increases slow-wave sleep depth
                        val aCount = geno.count { it == 'A' }
                        when (aCount) {
                            2 -> 0.90
                            1 -> 0.78
                            else -> 0.45
                        }
                    }
                    else -> when (DnaRepository.normalizeMagnitude(t.interp?.magnitude)) {
                        "good" -> 0.76
                        "watch" -> 0.28
                        else -> 0.52
                    }
                }
            }
            scores.average().coerceIn(0.08, 0.92)
        }
        dna.sleep.matchedTraits > 0 -> {
            val total = dna.sleep.matchedTraits.toDouble()
            val neutral = (dna.sleep.matchedTraits - dna.sleep.goodCount - dna.sleep.watchCount).coerceAtLeast(0)
            ((dna.sleep.goodCount * 0.8 + neutral * 0.5 + dna.sleep.watchCount * 0.2) / total).coerceIn(0.12, 0.88)
        }
        else -> null
    }

    val dnaLabel = when {
        dnaPos == null -> "Not called"
        dnaPos >= 0.65 -> "Deeper / longer need"
        dnaPos <= 0.35 -> "Lighter / shorter tendency"
        else -> "Typical sleep need"
    }

    val durations = recentNights.mapNotNull { it.inBedH?.takeIf { h -> h.isFinite() && h in 2.0..15.0 } }
    val deeps = recentNights.mapNotNull { it.deepPct?.takeIf { d -> d.isFinite() && d in 1.0..70.0 } }

    val ringPos: Double?
    val ringLabel: String
    val hint: String?
    if (durations.size >= SYNERGY_SLEEP_MIN_NIGHTS) {
        val medDur = exactMedian(durations)!!
        val durPos = linearMap(medDur, 5.5, 9.0).coerceIn(0.04, 0.96)
        if (deeps.size >= SYNERGY_SLEEP_MIN_NIGHTS) {
            val medDeep = exactMedian(deeps)!!
            val deepPos = linearMap(medDeep, 8.0, 26.0).coerceIn(0.04, 0.96)
            ringPos = (0.5 * durPos + 0.5 * deepPos).coerceIn(0.04, 0.96)
            ringLabel = "${"%.1f".format(Locale.US, medDur)}h · ${medDeep.roundToInt()}% deep"
        } else {
            ringPos = durPos
            ringLabel = "${"%.1f".format(Locale.US, medDur)}h median"
        }
        hint = null
    } else {
        ringPos = null
        ringLabel = "Waiting for ring baseline"
        hint = "Needs $SYNERGY_SLEEP_MIN_NIGHTS nights of sleep (${durations.size}/$SYNERGY_SLEEP_MIN_NIGHTS)."
    }

    val (alignment, score) = scoreAlignment(dnaPos, ringPos)
    val insight = when (alignment) {
        SynergyAlignment.ALIGNED -> "Your recorded sleep duration and depth align with your sleep architecture variants."
        SynergyAlignment.SHIFTED -> "Your observed sleep depth differs modestly from your genetic baseline."
        SynergyAlignment.DIVERGENT -> "Your actual sleep hours diverge from your genetic tendency; schedule pressure or recovery load may be steering it."
        SynergyAlignment.WAITING_RING -> "Sleep variants are loaded. Record $SYNERGY_SLEEP_MIN_NIGHTS nights on the ring to populate your observed marker."
        SynergyAlignment.WAITING_DNA -> "No sleep architecture variants were called in this report."
    }

    return DnaSynergyTrack(
        id = "sleep_need",
        title = "Sleep Need",
        leftPole = "Lighter / Shorter",
        rightPole = "Deep / Longer",
        dnaPosition = dnaPos,
        ringPosition = ringPos,
        dnaValueLabel = dnaLabel,
        ringValueLabel = ringLabel,
        alignment = alignment,
        alignmentScore = score,
        insight = insight,
        ringRequirementHint = hint,
    )
}

// ── Track 3: Aerobic Potential ────────────────────────────────────────────────────────────────

private fun buildAerobicTrack(
    dna: DnaPanelsEngine.DnaSuiteSnapshot,
    summary: Summary,
    recentNights: List<NightRow>,
): DnaSynergyTrack {
    val dnaPos = dna.athletic.spectrumPosition?.takeIf { it.isFinite() }?.coerceIn(0.04, 0.96)
    val dnaLabel = if (dnaPos != null) dna.athletic.spectrumLabel else "Not called"

    val vo2 = summary.fitness?.vo2max?.takeIf { it.isFinite() && it in 15.0..85.0 }
    val rhrs = recentNights.mapNotNull { it.rhr?.takeIf { r -> r.isFinite() && r in 30.0..110.0 } }
    val medRhr = if (rhrs.size >= SYNERGY_RHR_MIN_NIGHTS) {
        exactMedian(rhrs)
    } else {
        summary.vitals.rhr.baseline?.takeIf { it.isFinite() && it in 30.0..110.0 }
    }
    val stepVals = summary.activityDaily.entries
        .mapNotNull { (k, v) -> parseStoredLocalDay(k)?.let { d -> v.steps?.takeIf { it.isFinite() && it > 0.0 }?.let { d to it } } }
        .sortedBy { it.first }
        .takeLast(14)
        .map { it.second }
    val medSteps = if (stepVals.size >= SYNERGY_STEPS_MIN_DAYS) exactMedian(stepVals) else null

    var weightSum = 0.0
    var weightedPos = 0.0
    val labelParts = ArrayList<String>()

    if (vo2 != null) {
        weightedPos += 0.50 * linearMap(vo2, 28.0, 58.0).coerceIn(0.04, 0.96)
        weightSum += 0.50
        labelParts.add("VO2 ${vo2.roundToInt()}")
    }
    if (medRhr != null) {
        weightedPos += 0.30 * linearMap(medRhr, 72.0, 44.0).coerceIn(0.04, 0.96)
        weightSum += 0.30
        labelParts.add("${medRhr.roundToInt()} RHR")
    }
    if (medSteps != null) {
        weightedPos += 0.20 * linearMap(medSteps, 3000.0, 12000.0).coerceIn(0.04, 0.96)
        weightSum += 0.20
        labelParts.add("${"%.1fk".format(Locale.US, medSteps / 1000.0)} stp")
    }

    val ringPos = if (weightSum > 0.0) (weightedPos / weightSum).coerceIn(0.04, 0.96) else null
    val ringLabel = if (labelParts.isNotEmpty()) labelParts.take(2).joinToString(" · ") else "Waiting for ring baseline"
    val hint = if (ringPos == null) "Needs VO2max estimate, 3 days of steps, or 3 nights of RHR." else null

    val (alignment, score) = scoreAlignment(dnaPos, ringPos)
    val insight = when (alignment) {
        SynergyAlignment.ALIGNED -> "Your cardiorespiratory fitness markers line up well with your power vs endurance allele profile."
        SynergyAlignment.SHIFTED -> "Your conditioning sits slightly away from your genetic tilt because of your current training mix."
        SynergyAlignment.DIVERGENT -> "Your observed aerobic fitness diverges from your genetic lean; consistent endurance training easily overrides single gene effects."
        SynergyAlignment.WAITING_RING -> "Your athletic spectrum is ready. Sync activity days or sleep nights to compare aerobic conditioning."
        SynergyAlignment.WAITING_DNA -> "No power or endurance markers were called in this report."
    }

    return DnaSynergyTrack(
        id = "aerobic_potential",
        title = "Aerobic Potential",
        leftPole = "Power / Burst",
        rightPole = "Endurance / Aerobic",
        dnaPosition = dnaPos,
        ringPosition = ringPos,
        dnaValueLabel = dnaLabel,
        ringValueLabel = ringLabel,
        alignment = alignment,
        alignmentScore = score,
        insight = insight,
        ringRequirementHint = hint,
    )
}

// ── Track 4: Stress & HRV Resilience ──────────────────────────────────────────────────────────

private fun buildStressHrvTrack(
    dna: DnaPanelsEngine.DnaSuiteSnapshot,
    summary: Summary,
    recentNights: List<NightRow>,
): DnaSynergyTrack {
    val comt = dna.neuro.comt
    val comtPos = comt?.position?.toDouble()?.takeIf { it.isFinite() }
    val dnaPos: Double? = when {
        comtPos != null -> (1.0 - comtPos).coerceIn(0.08, 0.92) // Val/Val Warrior (0.15) -> 0.85 Steady
        dna.neuro.matchedTraits > 0 -> {
            val total = dna.neuro.matchedTraits.toDouble()
            val neutral = (dna.neuro.matchedTraits - dna.neuro.goodCount - dna.neuro.watchCount).coerceAtLeast(0)
            ((dna.neuro.goodCount * 0.8 + neutral * 0.5 + dna.neuro.watchCount * 0.2) / total).coerceIn(0.12, 0.88)
        }
        else -> null
    }
    val dnaLabel = when {
        comt != null -> "COMT ${comt.label}"
        dnaPos != null -> "${dna.neuro.goodCount} favorable / ${dna.neuro.watchCount} watch"
        else -> "Not called"
    }

    val hrvs = recentNights.mapNotNull { it.hrvMs?.takeIf { h -> h.isFinite() && h in 5.0..300.0 } }
    val obsHrv = when {
        hrvs.size >= SYNERGY_HRV_MIN_NIGHTS -> exactMedian(hrvs)
        summary.vitals.hrv.baseline?.let { it.isFinite() && it in 5.0..300.0 } == true -> summary.vitals.hrv.baseline
        else -> null
    }

    val ringPos: Double?
    val ringLabel: String
    val hint: String?
    if (obsHrv != null) {
        val age = summary.profile?.age?.takeIf { it.isFinite() && it in 18.0..95.0 } ?: 35.0
        val expectedNorm = (65.0 * exp(-0.015 * (age - 25.0))).coerceIn(25.0, 75.0)
        val logRatio = ln(obsHrv / expectedNorm)
        ringPos = linearMap(logRatio, -0.80, 0.80).coerceIn(0.04, 0.96)
        ringLabel = "${obsHrv.roundToInt()} ms HRV"
        hint = null
    } else {
        ringPos = null
        ringLabel = "Waiting for ring baseline"
        hint = "Needs $SYNERGY_HRV_MIN_NIGHTS nights with HRV (${hrvs.size}/$SYNERGY_HRV_MIN_NIGHTS)."
    }

    val (alignment, score) = scoreAlignment(dnaPos, ringPos)
    val insight = when (alignment) {
        SynergyAlignment.ALIGNED -> "Your overnight HRV recovery lines up with your stress clearance genetics."
        SynergyAlignment.SHIFTED -> "Your resting HRV sits moderately offset from your genetic reactivity lean."
        SynergyAlignment.DIVERGENT -> "Your measured HRV recovery differs clearly from your COMT baseline, pointing to daily sleep, training, or stress load."
        SynergyAlignment.WAITING_RING -> "Stress genetics are loaded. Collect $SYNERGY_HRV_MIN_NIGHTS nights of HRV to compare against your resting baseline."
        SynergyAlignment.WAITING_DNA -> "No COMT or stress signaling variants were called."
    }

    return DnaSynergyTrack(
        id = "stress_hrv",
        title = "Stress & HRV",
        leftPole = "High Reactivity",
        rightPole = "Steady HRV",
        dnaPosition = dnaPos,
        ringPosition = ringPos,
        dnaValueLabel = dnaLabel,
        ringValueLabel = ringLabel,
        alignment = alignment,
        alignmentScore = score,
        insight = insight,
        ringRequirementHint = hint,
    )
}

// ── Track 5: Vascular Age & Cardiometabolic Profile ───────────────────────────────────────────

private fun buildVascularTrack(
    dna: DnaPanelsEngine.DnaSuiteSnapshot,
    summary: Summary,
    recentNights: List<NightRow>,
): DnaSynergyTrack {
    val cardio = dna.cardio
    var dnaWeight = 0.0
    var dnaAccum = 0.0
    val dnaParts = ArrayList<String>()

    // For cardiometabolic-lipids, low gaugeFraction = lower genetic load (favorable -> right side)
    cardio.lipidsScore?.gaugeFraction?.takeIf { it.isFinite() }?.let { frac ->
        dnaAccum += 0.45 * (1.0 - frac.coerceIn(0.0, 1.0))
        dnaWeight += 0.45
        cardio.lipidsScore.bandLabel?.let { dnaParts.add(it) }
    }
    cardio.apoe?.let { apoe ->
        val apoePos = when (DnaRepository.normalizeMagnitude(apoe.magnitude)) {
            "good" -> 0.85
            "watch" -> 0.18
            else -> 0.55
        }
        dnaAccum += 0.35 * apoePos
        dnaWeight += 0.35
        dnaParts.add(apoe.haplotype)
    }
    if (cardio.matchedTraits > 0) {
        val total = cardio.matchedTraits.toDouble()
        val neutral = (cardio.matchedTraits - cardio.goodCount - cardio.watchCount).coerceAtLeast(0)
        val ratioPos = (cardio.goodCount * 0.85 + neutral * 0.55 + cardio.watchCount * 0.15) / total
        dnaAccum += 0.20 * ratioPos
        dnaWeight += 0.20
    }

    val dnaPos = if (dnaWeight > 0.0) (dnaAccum / dnaWeight).coerceIn(0.06, 0.94) else null
    val dnaLabel = when {
        dnaParts.isNotEmpty() -> dnaParts.take(2).joinToString(" · ")
        dnaPos != null -> "${cardio.goodCount} good / ${cardio.watchCount} watch"
        else -> "Not called"
    }

    val vascAge = summary.cardio?.vascularAge?.takeIf { it.isFinite() && it in 15.0..110.0 }
    val chronoAge = (summary.cardio?.chronologicalAge ?: summary.profile?.age)
        ?.takeIf { it.isFinite() && it in 15.0..110.0 }
    val rhrs = recentNights.mapNotNull { it.rhr?.takeIf { r -> r.isFinite() && r in 30.0..110.0 } }

    val ringPos: Double?
    val ringLabel: String
    val hint: String?
    if (vascAge != null && chronoAge != null) {
        val yearsYounger = chronoAge - vascAge // positive = younger arteries = favorable
        ringPos = linearMap(yearsYounger, -8.0, 8.0).coerceIn(0.04, 0.96)
        ringLabel = when {
            abs(yearsYounger) < 0.4 -> "Matches age (${vascAge.roundToInt()} yr)"
            yearsYounger > 0.0 -> "${"%.1f".format(Locale.US, yearsYounger)} yr younger"
            else -> "${"%.1f".format(Locale.US, abs(yearsYounger))} yr older"
        }
        hint = null
    } else if (rhrs.size >= SYNERGY_RHR_MIN_NIGHTS) {
        val medRhr = exactMedian(rhrs)!!
        ringPos = linearMap(medRhr, 74.0, 46.0).coerceIn(0.04, 0.96)
        ringLabel = "${medRhr.roundToInt()} bpm RHR"
        hint = null
    } else {
        ringPos = null
        ringLabel = "Waiting for ring baseline"
        hint = "Needs vascular age estimate or $SYNERGY_RHR_MIN_NIGHTS nights of resting HR (${rhrs.size}/$SYNERGY_RHR_MIN_NIGHTS)."
    }

    val (alignment, score) = scoreAlignment(dnaPos, ringPos)
    val insight = when (alignment) {
        SynergyAlignment.ALIGNED -> "Your vascular and resting cardiac profile tracks closely with your genetic cardiometabolic profile."
        SynergyAlignment.SHIFTED -> "Your measured vascular standing sits slightly ahead or behind your genetic baseline."
        SynergyAlignment.DIVERGENT -> "Your observed arterial health stands far apart from your genetic risk baseline, which shows how strongly daily habits shape vascular aging."
        SynergyAlignment.WAITING_RING -> "Cardiometabolic variants are ready. Sync vascular age or $SYNERGY_RHR_MIN_NIGHTS nights of RHR to compare."
        SynergyAlignment.WAITING_DNA -> "No cardiometabolic variants were called in this genome report."
    }

    return DnaSynergyTrack(
        id = "vascular_age",
        title = "Vascular Age",
        leftPole = "Watch Closely",
        rightPole = "Favorable",
        dnaPosition = dnaPos,
        ringPosition = ringPos,
        dnaValueLabel = dnaLabel,
        ringValueLabel = ringLabel,
        alignment = alignment,
        alignmentScore = score,
        insight = insight,
        ringRequirementHint = hint,
    )
}

// ── Pure Math Helpers ─────────────────────────────────────────────────────────────────────────

private fun scoreAlignment(dnaPos: Double?, ringPos: Double?): Pair<SynergyAlignment, Double?> {
    if (dnaPos == null) return SynergyAlignment.WAITING_DNA to null
    if (ringPos == null) return SynergyAlignment.WAITING_RING to null
    val diff = abs(dnaPos - ringPos)
    val score = (1.0 - diff).coerceIn(0.0, 1.0)
    val state = when {
        diff <= SYNERGY_ALIGNED_THRESHOLD -> SynergyAlignment.ALIGNED
        diff <= SYNERGY_SHIFTED_THRESHOLD -> SynergyAlignment.SHIFTED
        else -> SynergyAlignment.DIVERGENT
    }
    return state to score
}

private fun linearMap(value: Double, start: Double, end: Double): Double {
    val span = end - start
    if (abs(span) <= 1e-9 || !value.isFinite()) return 0.5
    return ((value - start) / span).coerceIn(0.0, 1.0)
}

private fun primaryNightsOrdered(summary: Summary): List<Pair<LocalDate, NightRow>> {
    val best = TreeMap<LocalDate, NightRow>()
    for (night in summary.nights) {
        val wakeStr = summary.wakeYmd(night) ?: night.ymd ?: continue
        val wakeDate = parseStoredLocalDay(wakeStr) ?: continue
        val prev = best[wakeDate]
        val curDur = night.inBedH?.takeIf { it.isFinite() && it >= 0.0 } ?: -1.0
        val prevDur = prev?.inBedH?.takeIf { it.isFinite() && it >= 0.0 } ?: -1.0
        if (prev == null || curDur > prevDur) {
            best[wakeDate] = night
        }
    }
    return best.entries.map { it.key to it.value }
}
