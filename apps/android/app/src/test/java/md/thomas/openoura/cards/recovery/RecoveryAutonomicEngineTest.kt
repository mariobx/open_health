package md.thomas.openoura.cards.recovery

import md.thomas.openoura.aggregations.buildPhysiologyAndCorrelations
import md.thomas.openoura.cards.recovery.RecoveryTestFixtures.BASE_DATE
import md.thomas.openoura.cards.recovery.RecoveryTestFixtures.dailyActivity
import md.thomas.openoura.cards.recovery.RecoveryTestFixtures.dayOneLiveContext
import md.thomas.openoura.cards.recovery.RecoveryTestFixtures.flatMetProfile
import md.thomas.openoura.cards.recovery.RecoveryTestFixtures.night
import md.thomas.openoura.cards.recovery.RecoveryTestFixtures.nightsSequence
import md.thomas.openoura.cards.recovery.RecoveryTestFixtures.validSleepDebt
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.Summary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.ln
import kotlin.math.sqrt

class RecoveryAutonomicEngineTest {

    // ── Shared Math & Deduplication ──────────────────────────────────────────────────────────

    @Test
    fun primaryNightsResolvesCrossMidnightAndPicksLongestSleepOverNap() {
        val day = BASE_DATE.plusDays(1) // 2026-04-02 wake date
        val mainSleep = night(wakeDate = day, hrvMs = 64.0, rhr = 48.0, inBedH = 8.0, crossMidnight = true)
        val nap = night(wakeDate = day, hrvMs = 30.0, rhr = 68.0, inBedH = 1.2, crossMidnight = false)
        val map = RecoveryMath.primaryNightsByWakeDay(Summary(nights = listOf(nap, mainSleep)))

        assertEquals(1, map.size)
        assertEquals(day, map.firstKey())
        assertEquals(64.0, map[day]!!.hrvMs!!, 1e-9)
        assertEquals(48.0, map[day]!!.rhr!!, 1e-9)
    }

    @Test
    fun extractDailyExternalLoadsRespectsFallbackHierarchyAndFiltersInvalid() {
        // 1. Prefers activeKcal (US Imperial cal) when present with full coverage, filtering invalid rows
        val calSummary = Summary(
            activityDaily = mapOf(
                "2026-04-01" to DailyStat(activeKcal = 450.0, steps = 9000.0),
                "2026-04-02" to DailyStat(activeKcal = -50.0, steps = -10.0), // negative rejected
                "2026-04-03" to DailyStat(activeKcal = Double.NaN, steps = Double.NaN), // NaN rejected
                "2026-04-04" to DailyStat(activeKcal = 620.0, steps = 11000.0),
            ),
            activityProfile = mapOf("2026-04-01" to flatMetProfile(0.5)),
        )
        val calSeries = extractDailyExternalLoads(calSummary)
        assertEquals(ExternalLoadSource.ACTIVE_CAL, calSeries.source)
        assertEquals("cal", calSeries.source.unit)
        assertEquals(2, calSeries.days.size)
        assertEquals(450.0, calSeries.days[0].value, 1e-9)
        assertEquals(620.0, calSeries.days[1].value, 1e-9)

        // 1b. When activeKcal only exists on 2 days while steps exist on 4 days, wider coverage wins
        val sparseCalSummary = Summary(
            activityDaily = mapOf(
                "2026-04-01" to DailyStat(activeKcal = 450.0, steps = 9000.0),
                "2026-04-02" to DailyStat(activeKcal = -50.0, steps = 8000.0),
                "2026-04-03" to DailyStat(activeKcal = Double.NaN, steps = 7000.0),
                "2026-04-04" to DailyStat(activeKcal = 620.0, steps = 11000.0),
            ),
        )
        val sparseCalRes = extractDailyExternalLoads(sparseCalSummary)
        assertEquals(ExternalLoadSource.STEPS, sparseCalRes.source)
        assertEquals(4, sparseCalRes.days.size)

        // 2. Falls back to MET-minutes from activityProfile when activeKcal absent
        val metSummary = Summary(
            activityProfile = mapOf(
                "2026-04-01" to flatMetProfile(0.5), // 96 * 15 min * 0.5 = 720 MET-min
            )
        )
        val metSeries = extractDailyExternalLoads(metSummary)
        assertEquals(ExternalLoadSource.MET_MIN, metSeries.source)
        assertEquals(720.0, metSeries.days.single().value, 1e-9)

        // 3. Falls back to steps when both activeKcal and activityProfile absent
        val stepSummary = Summary(
            activityDaily = mapOf("2026-04-01" to DailyStat(steps = 10_000.0))
        )
        val stepSeries = extractDailyExternalLoads(stepSummary)
        assertEquals(ExternalLoadSource.STEPS, stepSeries.source)
        assertEquals(10_000.0, stepSeries.days.single().value, 1e-9)
    }

    // ── 1. Open Transparent Readiness Estimate ───────────────────────────────────────────────

    @Test
    fun openReadinessHandlesEmptyAndDayOneLiveDataWithoutCrashing() {
        val ctx = dayOneLiveContext()
        val res = computeOpenReadiness(ctx.summary)
        assertEquals(0, res.pairedNights)
        assertNull(res.score)
        assertNull(res.dayType)
        assertTrue(res.factors.isEmpty())
    }

    @Test
    fun openReadinessGatesBelowEightNightsAndActivatesAtExactlyEight() {
        val below = computeOpenReadiness(Summary(nights = nightsSequence(7)))
        assertEquals(7, below.pairedNights)
        assertNull(below.score)
        assertNull(below.dayType)

        val atGate = computeOpenReadiness(Summary(nights = nightsSequence(8)))
        assertEquals(8, atGate.pairedNights)
        assertNotNull(atGate.score)
        assertNotNull(atGate.dayType)
    }

    @Test
    fun openReadinessExactHandCheckedNormalBaselineScore() {
        // 14 constant prior nights (HRV=50, RHR=55, inBed=8.0) + 15th night identical + constant 8k steps
        val nights = nightsSequence(
            count = 15,
            hrvAt = { 50.0 },
            rhrAt = { 55.0 },
            inBedAt = { 8.0 },
        )
        val act = dailyActivity(15, activeKcalAt = { 500.0 }, stepsAt = { 8000.0 })
        val summary = Summary(nights = nights, activityDaily = act, sleepDebt = validSleepDebt(8.0))
        val res = computeOpenReadiness(summary)

        // Exact math:
        // zHrv = 0 -> subscore 70 (weight 0.35 -> 24.5)
        // zRhr = 0 -> subscore 70 (weight 0.30 -> 21.0)
        // sleep delta = 0 -> subscore 80 (weight 0.20 -> 16.0)
        // ACWR = 1.0 -> subscore 85 (weight 0.15 -> 12.75)
        // Total = 74.25 -> Normal
        assertEquals(15, res.pairedNights)
        assertEquals(0.0, res.hrvZ!!, 1e-9)
        assertEquals(0.0, res.rhrZ!!, 1e-9)
        assertEquals(0.0, res.sleepDeltaH!!, 1e-9)
        assertEquals(1.0, res.loadRatio!!, 1e-9)
        assertEquals(74.25, res.score!!, 1e-6)
        assertEquals(DayTypeRecommendation.NORMAL, res.dayType)
        assertEquals(1.0, res.factors.sumOf { it.effectiveWeight }, 1e-9)
    }

    @Test
    fun openReadinessDistinguishesPushEasyAndRestDayTypes() {
        val baseNights = nightsSequence(14, hrvAt = { 50.0 }, rhrAt = { 55.0 }, inBedAt = { 8.0 })
        val baseAct = dailyActivity(14, activeKcalAt = { 500.0 }, stepsAt = { 8000.0 })

        // Primed morning: high HRV (75 ms), low RHR (49 bpm), 8.5h sleep, ACWR ~ 1.0
        val push = computeOpenReadiness(
            Summary(
                nights = baseNights + night(BASE_DATE.plusDays(14), hrvMs = 75.0, rhr = 49.0, inBedH = 8.5),
                activityDaily = baseAct + (BASE_DATE.plusDays(14).toString() to DailyStat(activeKcal = 500.0, steps = 8000.0)),
                sleepDebt = validSleepDebt(8.0),
            )
        )
        assertTrue("Expected Push >= 80, got ${push.score}", push.score!! >= 80.0)
        assertEquals(DayTypeRecommendation.PUSH, push.dayType)

        // Strained morning: dropped HRV (35 ms), high RHR (63 bpm), short sleep (5.0h), 2x load spike
        val spikeAct = LinkedHashMap(baseAct)
        for (i in 10 until 15) {
            spikeAct[BASE_DATE.plusDays(i.toLong()).toString()] = DailyStat(activeKcal = 1100.0, steps = 18_000.0)
        }
        val rest = computeOpenReadiness(
            Summary(
                nights = baseNights + night(BASE_DATE.plusDays(14), hrvMs = 35.0, rhr = 63.0, inBedH = 5.0),
                activityDaily = spikeAct,
                sleepDebt = validSleepDebt(8.0),
            )
        )
        assertTrue("Expected Rest < 40, got ${rest.score}", rest.score!! < 40.0)
        assertEquals(DayTypeRecommendation.REST, rest.dayType)
    }

    @Test
    fun openReadinessRenormalizesWeightsWhenOptionalSleepAndLoadMissing() {
        val nights = nightsSequence(10, hrvAt = { 50.0 }, rhrAt = { 55.0 }, inBedAt = { null })
        val res = computeOpenReadiness(Summary(nights = nights))

        // Only HRV (0.35) and RHR (0.30) active -> sum = 0.65 -> normalized weights 7/13 and 6/13
        assertEquals(70.0, res.score!!, 1e-6)
        assertEquals(1.0, res.factors.sumOf { it.effectiveWeight }, 1e-9)
        assertEquals(0.35 / 0.65, res.factors.first { it.id == "hrv" }.effectiveWeight, 1e-9)
        assertEquals(0.30 / 0.65, res.factors.first { it.id == "rhr" }.effectiveWeight, 1e-9)
        assertFalse(res.factors.first { it.id == "sleep" }.available)
        assertFalse(res.factors.first { it.id == "load" }.available)
    }

    @Test
    fun openReadinessFiltersNanAndOutOfRangeBiometrics() {
        val nights = nightsSequence(8, hrvAt = { 50.0 }, rhrAt = { 55.0 }) + listOf(
            night(BASE_DATE.plusDays(8), hrvMs = Double.NaN, rhr = 55.0),
            night(BASE_DATE.plusDays(9), hrvMs = -10.0, rhr = 55.0),
            night(BASE_DATE.plusDays(10), hrvMs = 50.0, rhr = 5.0), // below 25 bpm rejected
        )
        val res = computeOpenReadiness(Summary(nights = nights))
        assertEquals(8, res.pairedNights)
        assertNotNull(res.score)
    }

    // ── 2. Overnight HR Drop ─────────────────────────────────────────────────────────────────

    @Test
    fun overnightHrDropEmptyAndBelowGate() {
        assertEquals(0, computeOvernightHrDrop(Summary()).qualifyingNights)
        val two = nightsSequence(2, hrCurveAt = { listOf(64.0, 58.0, 52.0, 50.0, 51.0, 55.0, 60.0) })
        val res = computeOvernightHrDrop(Summary(nights = two))
        assertEquals(2, res.qualifyingNights)
        assertNotNull(res.latest) // computed, card gates on qualifyingNights >= 3
    }

    @Test
    fun overnightHrDropClassifiesHammockEarlyDownwardAndFlatShapes() {
        // Hammock: drops to nadir at index 5/10 (50% of night) then rises into wake
        val hammockCurve = listOf(66.0, 62.0, 58.0, 54.0, 51.0, 48.0, 50.0, 53.0, 56.0, 59.0, 62.0)
        // Early nadir: drops fast to index 1/10 (10%)
        val earlyCurve = listOf(64.0, 48.0, 49.0, 50.0, 52.0, 53.0, 55.0, 56.0, 58.0, 60.0, 62.0)
        // Downward slope: keeps falling until index 9-10 (90-100%)
        val downwardCurve = listOf(72.0, 70.0, 68.0, 65.0, 63.0, 60.0, 58.0, 55.0, 52.0, 49.0, 47.0)
        // Flat / elevated: minimal drop (< 2 bpm) and minimum near end
        val flatCurve = listOf(64.0, 64.5, 65.0, 65.0, 64.5, 64.0, 63.8, 63.5, 63.2, 63.0, 63.0)

        val hRes = computeOvernightHrDrop(
            Summary(nights = listOf(night(BASE_DATE, inBedH = 8.0, hrSeries = hammockCurve)))
        )
        assertEquals(HrDropShape.HAMMOCK, hRes.latest!!.shape)
        assertEquals(50.0, hRes.latest!!.nadirPct, 1e-6)
        assertEquals(4.0, hRes.latest!!.nadirHours!!, 1e-6)
        assertTrue(hRes.latest!!.dropFromStartBpm > 10.0)
        assertTrue(hRes.latest!!.reboundToWakeBpm > 5.0)

        val eRes = computeOvernightHrDrop(
            Summary(nights = listOf(night(BASE_DATE, inBedH = 8.0, hrSeries = earlyCurve)))
        )
        assertEquals(HrDropShape.EARLY, eRes.latest!!.shape)
        assertTrue(eRes.latest!!.nadirPct < 25.0)

        val dRes = computeOvernightHrDrop(
            Summary(nights = listOf(night(BASE_DATE, inBedH = 8.0, hrSeries = downwardCurve)))
        )
        assertEquals(HrDropShape.DOWNWARD, dRes.latest!!.shape)
        assertTrue(dRes.latest!!.nadirPct > 65.0)

        val fRes = computeOvernightHrDrop(
            Summary(nights = listOf(night(BASE_DATE, inBedH = 8.0, hrSeries = flatCurve)))
        )
        assertEquals(HrDropShape.FLAT, fRes.latest!!.shape)
    }

    @Test
    fun overnightHrDropFiltersShortOrCorruptedTracesAndComputesCausalMedian() {
        val goodCurve = listOf(65.0, 60.0, 55.0, 50.0, 48.0, 50.0, 54.0, 58.0, 62.0) // nadir at 50%
        val lateCurve = listOf(70.0, 68.0, 65.0, 62.0, 59.0, 56.0, 53.0, 50.0, 48.0) // nadir at 100%
        val nights = listOf(
            night(BASE_DATE, hrSeries = listOf(60.0, 55.0, 50.0)), // < 6 samples -> ignored
            night(BASE_DATE.plusDays(1), hrSeries = goodCurve + listOf(Double.NaN, -5.0, 300.0)),
            night(BASE_DATE.plusDays(2), hrSeries = goodCurve),
            night(BASE_DATE.plusDays(3), hrSeries = lateCurve),
        )
        val res = computeOvernightHrDrop(Summary(nights = nights))
        assertEquals(3, res.qualifyingNights)
        // Causal prior median uses nights 1 & 2 (both 50%), NOT night 3 (100%)
        assertEquals(50.0, res.priorMedianNadirPct!!, 1e-6)
        assertEquals(50.0, res.deltaFromMedianPct!!, 1e-6)
    }

    // ── 3. HRV Adaptation Stability (CV%) ────────────────────────────────────────────────────

    @Test
    fun hrvStabilityEmptyAndBelowGate() {
        assertEquals(0, computeHrvStability(Summary()).validNights)
        val six = computeHrvStability(Summary(nights = nightsSequence(6)))
        assertEquals(6, six.validNights)
        assertNull(six.state)
    }

    @Test
    fun hrvStabilityHandCheckedCvPercentAndAdaptingWellState() {
        // 14 calm nights alternating 50 and 52 ms
        val nights = nightsSequence(14, hrvAt = { i -> if (i % 2 == 0) 50.0 else 52.0 })
        val res = computeHrvStability(Summary(nights = nights))

        // Latest 7 nights: indices 7..13 -> four 52.0 and three 50.0 (or vice versa)
        val last7 = (7..13).map { i -> ln(if (i % 2 == 0) 50.0 else 52.0) }
        val mean = last7.average()
        val sd = sqrt(last7.sumOf { (it - mean) * (it - mean) } / 6.0)
        val expectedCv = (sd / mean) * 100.0

        assertEquals(14, res.validNights)
        assertEquals(expectedCv, res.latestCv7Pct!!, 1e-9)
        assertTrue(expectedCv < 1.0)
        assertEquals(HrvStabilityState.ADAPTING_WELL, res.state)
    }

    @Test
    fun hrvStabilityFlagsUnabsorbedStressAndOverloadWatch() {
        // 14 calm baseline nights (50-52 ms), then 7 wildly swinging nights around stable mean
        val base = nightsSequence(14, hrvAt = { 52.0 })
        val wild = listOf(90.0, 28.0, 88.0, 30.0, 92.0, 29.0, 85.0).mapIndexed { i, h ->
            night(BASE_DATE.plusDays(14L + i), hrvMs = h)
        }
        val stressRes = computeHrvStability(Summary(nights = base + wild))
        assertTrue("Expected high CV% > 6%, got ${stressRes.latestCv7Pct}", stressRes.latestCv7Pct!! > 6.0)
        assertEquals(HrvStabilityState.UNABSORBED_STRESS, stressRes.state)

        // Overload watch: compressed flatlining CV% (< 1.8%) coupled with falling HRV mean (Plews 2012 NFOR)
        val highBase = nightsSequence(10, hrvAt = { 65.0 })
        val flatDrop = (0 until 7).map { i -> night(BASE_DATE.plusDays(10L + i), hrvMs = 42.0) }
        val nforRes = computeHrvStability(Summary(nights = highBase + flatDrop))
        assertEquals(0.0, nforRes.latestCv7Pct!!, 1e-9)
        assertEquals("falling", nforRes.meanDirection)
        assertEquals(HrvStabilityState.OVERLOAD_WATCH, nforRes.state)
    }

    // ── 4. Resting HR Baseline Deviation ─────────────────────────────────────────────────────

    @Test
    fun rhrDeviationEmptyAndGateBoundary() {
        assertNull(computeRhrDeviation(Summary()).state)
        val seven = computeRhrDeviation(Summary(nights = nightsSequence(7, rhrAt = { 52.0 })))
        assertEquals(7, seven.validNights)
        assertNull(seven.state)

        val eight = computeRhrDeviation(Summary(nights = nightsSequence(8, rhrAt = { 52.0 })))
        assertEquals(8, eight.validNights)
        assertEquals(RhrDeviationState.NORMAL, eight.state)
        assertEquals(0.0, eight.delta60Bpm!!, 1e-9)
    }

    @Test
    fun rhrDeviationStrictCausalityAndExactRobustZScore() {
        // 14 prior nights with RHR alternating [50, 52, 54] -> median = 52.0
        val priors = (0 until 14).map { i ->
            val rhr = when (i % 3) {
                0 -> 50.0
                1 -> 52.0
                else -> 54.0
            }
            night(BASE_DATE.plusDays(i.toLong()), rhr = rhr)
        }

        val normal = computeRhrDeviation(Summary(nights = priors + night(BASE_DATE.plusDays(14), rhr = 52.0)))
        val spike = computeRhrDeviation(Summary(nights = priors + night(BASE_DATE.plusDays(14), rhr = 62.0)))
        val rested = computeRhrDeviation(Summary(nights = priors + night(BASE_DATE.plusDays(14), rhr = 48.0)))

        // Strict causality: baseline60 and baseline14 MUST NOT move when night 15 changes!
        assertEquals(normal.baseline60Bpm!!, spike.baseline60Bpm!!, 1e-12)
        assertEquals(normal.baseline60Bpm!!, rested.baseline60Bpm!!, 1e-12)
        assertEquals(normal.baseline14Bpm!!, spike.baseline14Bpm!!, 1e-12)
        assertEquals(normal.scale60Bpm!!, spike.scale60Bpm!!, 1e-12)

        assertEquals(RhrDeviationState.NORMAL, normal.state)
        assertEquals(RhrDeviationState.HIGH_STRAIN, spike.state)
        assertEquals(10.0, spike.delta60Bpm!!, 1e-9)
        assertEquals(RhrDeviationState.RESTED, rested.state)
        assertEquals(-4.0, rested.delta60Bpm!!, 1e-9)
    }

    @Test
    fun rhrDeviationGuardsZeroMadOnConstantNights() {
        // All 10 prior nights at exact 52 bpm -> MAD = 0, SD = 0 -> floor = 1.5 bpm prevents div-by-zero
        val priors = nightsSequence(10, rhrAt = { 52.0 })
        val res = computeRhrDeviation(Summary(nights = priors + night(BASE_DATE.plusDays(10), rhr = 55.0)))
        assertEquals(1.5, res.scale60Bpm!!, 1e-9)
        assertEquals(2.0, res.latestZ!!, 1e-9)
        assertEquals(RhrDeviationState.HIGH_STRAIN, res.state)
    }

    // ── 5. Autonomic Quadrant Classification (Inherited Physiology) ──────────────────────────

    @Test
    fun autonomicQuadrantGatesBelowFiveAndClassifiesAllFourQuadrants() {
        val below = classifyAutonomicQuadrant(buildPhysiologyAndCorrelations(Summary(nights = nightsSequence(4))))
        assertEquals(4, below.pairedNights)
        assertNull(below.latestQuadrant)

        // 8 baseline nights centered at RHR=54, HRV=55
        val base = listOf(
            night(BASE_DATE.plusDays(0), rhr = 52.0, hrvMs = 52.0),
            night(BASE_DATE.plusDays(1), rhr = 53.0, hrvMs = 53.0),
            night(BASE_DATE.plusDays(2), rhr = 54.0, hrvMs = 55.0),
            night(BASE_DATE.plusDays(3), rhr = 54.0, hrvMs = 55.0),
            night(BASE_DATE.plusDays(4), rhr = 55.0, hrvMs = 57.0),
            night(BASE_DATE.plusDays(5), rhr = 56.0, hrvMs = 58.0),
        )

        val primed = classifyAutonomicQuadrant(
            buildPhysiologyAndCorrelations(Summary(nights = base + night(BASE_DATE.plusDays(6), rhr = 48.0, hrvMs = 70.0)))
        )
        assertEquals(AutonomicQuadrant.PRIMED, primed.latestQuadrant)

        val strained = classifyAutonomicQuadrant(
            buildPhysiologyAndCorrelations(Summary(nights = base + night(BASE_DATE.plusDays(6), rhr = 62.0, hrvMs = 35.0)))
        )
        assertEquals(AutonomicQuadrant.STRAINED, strained.latestQuadrant)

        val activeRec = classifyAutonomicQuadrant(
            buildPhysiologyAndCorrelations(Summary(nights = base + night(BASE_DATE.plusDays(6), rhr = 60.0, hrvMs = 68.0)))
        )
        assertEquals(AutonomicQuadrant.ACTIVE_RECOVERY, activeRec.latestQuadrant)

        val saturation = classifyAutonomicQuadrant(
            buildPhysiologyAndCorrelations(Summary(nights = base + night(BASE_DATE.plusDays(6), rhr = 46.0, hrvMs = 40.0)))
        )
        assertEquals(AutonomicQuadrant.VAGAL_SATURATION, saturation.latestQuadrant)
        assertNotNull(saturation.primedPct14d)
        assertNotNull(saturation.strainedPct14d)
    }

    // ── Additional Math, Causality & Edge-Case Tests ─────────────────────────────────────────

    @Test
    fun recoveryMathMedianMadMeanSlopeAndDownsampleEdgeCases() {
        assertNull(RecoveryMath.medianOf(emptyList()))
        assertNull(RecoveryMath.meanOf(listOf(1.0, Double.NaN)))
        assertNull(RecoveryMath.sampleStdDev(listOf(42.0)))
        assertEquals(3.0, RecoveryMath.medianOf(listOf(5.0, 1.0, 3.0))!!, 1e-9)
        assertEquals(3.5, RecoveryMath.medianOf(listOf(1.0, 2.0, 5.0, 6.0))!!, 1e-9)
        assertEquals(2.0, RecoveryMath.robustScale(listOf(50.0, 50.0, 50.0), floor = 2.0), 1e-9)

        // Linear slope across non-contiguous dates: +0.1 per day over 4 days
        val slope = RecoveryMath.linearSlopePerDay(
            listOf(
                BASE_DATE to 4.0,
                BASE_DATE.plusDays(2) to 4.2,
                BASE_DATE.plusDays(4) to 4.4,
            )
        )
        assertEquals(0.1, slope!!, 1e-9)

        // Uniform downsample keeps exact first and last values
        val sampled = RecoveryMath.downsampleUniform((0..99).toList(), 10)
        assertEquals(10, sampled.size)
        assertEquals(0, sampled.first())
        assertEquals(99, sampled.last())
    }

    @Test
    fun openReadinessStrictCausalityAndCrossMidnightSupport() {
        val baseNights = nightsSequence(12, hrvAt = { 50.0 }, rhrAt = { 54.0 }, inBedAt = { 7.5 }, crossMidnight = true)
        val lowLatest = computeOpenReadiness(
            Summary(nights = baseNights + night(BASE_DATE.plusDays(12), hrvMs = 38.0, rhr = 60.0, inBedH = 7.5, crossMidnight = true))
        )
        val highLatest = computeOpenReadiness(
            Summary(nights = baseNights + night(BASE_DATE.plusDays(12), hrvMs = 70.0, rhr = 48.0, inBedH = 7.5, crossMidnight = true))
        )
        // Changing night 13 changes score dramatically, while baseline remains constant (50 ms / 54 bpm):
        // lowLatest hrvZ = (ln(38) - ln(50)) / 0.08 clamped to -3.0, rhrZ = (60 - 54) / 1.5 = +4 clamped to +3.0
        assertEquals(BASE_DATE.plusDays(12).toString(), lowLatest.latestDate)
        assertEquals(3.0, lowLatest.rhrZ!!, 1e-9)
        assertEquals(-3.0, highLatest.rhrZ!!, 1e-9)
        assertTrue(highLatest.score!! > lowLatest.score!! + 40.0)
    }

    @Test
    fun openReadinessEasyDayTypeUnderloadAcwrAndPriorMedianSleepTarget() {
        // 14 nights of 8.0h sleep (no SleepDebtSummary -> uses causal 14d median target = 8.0h)
        // Final night: mild strain (HRV 44 ms, RHR 57 bpm, 6.8h sleep) + underload ACWR (< 0.8)
        val baseNights = nightsSequence(14, hrvAt = { 50.0 }, rhrAt = { 54.0 }, inBedAt = { 8.0 })
        val act = LinkedHashMap<String, DailyStat>()
        for (i in 0 until 12) act[BASE_DATE.plusDays(i.toLong()).toString()] = DailyStat(steps = 10_000.0)
        for (i in 12 until 15) act[BASE_DATE.plusDays(i.toLong()).toString()] = DailyStat(steps = 3_000.0)

        val res = computeOpenReadiness(
            Summary(
                nights = baseNights + night(BASE_DATE.plusDays(14), hrvMs = 43.0, rhr = 57.5, inBedH = 6.5),
                activityDaily = act,
            )
        )
        assertTrue("Expected underload ACWR < 0.8, got ${res.loadRatio}", res.loadRatio!! < 0.8)
        assertEquals(-1.5, res.sleepDeltaH!!, 1e-9)
        assertEquals(DayTypeRecommendation.EASY, res.dayType)
        assertTrue("Expected Easy score in 40..59.99, got ${res.score}", res.score!! in 40.0..59.99)
    }

    @Test
    fun overnightHrDropHandlesConstantTraceAndDownsamplesLongCurves() {
        val constant = List(12) { 58.0 }
        val constRes = computeOvernightHrDrop(
            Summary(nights = listOf(night(BASE_DATE, inBedH = 7.0, hrSeries = constant)))
        )
        assertEquals(0.0, constRes.latest!!.nadirPct, 1e-9)
        assertEquals(0.0, constRes.latest!!.dropFromStartBpm, 1e-9)
        assertEquals(58.0, constRes.latest!!.nadirBpm, 1e-9)

        val longTrace = List(200) { i -> 64.0 - 12.0 * kotlin.math.sin(Math.PI * i / 199.0) }
        val longRes = computeOvernightHrDrop(
            Summary(nights = listOf(night(BASE_DATE, inBedH = 8.0, hrSeries = longTrace)))
        )
        assertEquals(48, longRes.latestCurveBpm.size)
        assertNotNull(longRes.latestNadirIndex)
        assertEquals(HrDropShape.HAMMOCK, longRes.latest!!.shape)
    }

    @Test
    fun hrvStabilityHandlesConstantSeriesSparseGapsAndRisingDirection() {
        // Constant 55 ms over 10 nights -> CV% == 0.0, stable direction, adapting well
        val constRes = computeHrvStability(Summary(nights = nightsSequence(10, hrvAt = { 55.0 })))
        assertEquals(0.0, constRes.latestCv7Pct!!, 1e-9)
        assertEquals("stable", constRes.meanDirection)
        assertEquals(HrvStabilityState.ADAPTING_WELL, constRes.state)

        // Rising trend: 7 nights at 45 ms followed by 7 nights climbing to 62 ms
        val risingNights = (0 until 14).map { i ->
            val hrv = if (i < 7) 45.0 else 58.0 + (i - 7) * 0.5
            night(BASE_DATE.plusDays(i.toLong()), hrvMs = hrv)
        }
        val riseRes = computeHrvStability(Summary(nights = risingNights))
        assertEquals("rising", riseRes.meanDirection)
        assertTrue(riseRes.mean7DeltaLn!! > 0.03)

        // Sparse calendar: 8 nights spaced 5 days apart -> 7-day rolling window never reaches 4 nights
        val sparseNights = (0 until 8).map { i -> night(BASE_DATE.plusDays(i * 5L), hrvMs = 55.0) }
        val sparseRes = computeHrvStability(Summary(nights = sparseNights))
        assertEquals(8, sparseRes.validNights)
        assertNull(sparseRes.state)
    }

    @Test
    fun rhrDeviationFiltersInvalidValuesAndRespectsSixtyDayCutoff() {
        // 10 ancient nights 90 days ago with RHR = 70 bpm (outside 60d window)
        // + 10 recent nights with RHR = 50 bpm + latest night 54 bpm
        val ancient = (0 until 10).map { i -> night(BASE_DATE.minusDays(90L - i), rhr = 70.0) }
        val recent = (0 until 10).map { i -> night(BASE_DATE.plusDays(i.toLong()), rhr = 50.0) }
        val invalid = listOf(
            night(BASE_DATE.plusDays(11), rhr = Double.POSITIVE_INFINITY),
            night(BASE_DATE.plusDays(12), rhr = 200.0), // > 150 rejected
            night(BASE_DATE.plusDays(13), rhr = -10.0), // negative rejected
        )
        val latest = night(BASE_DATE.plusDays(10), rhr = 54.0)

        val res = computeRhrDeviation(Summary(nights = ancient + recent + invalid + latest))
        // 60-day median must reflect recent 50.0 bpm, NOT ancient 70.0 bpm!
        assertEquals(50.0, res.baseline60Bpm!!, 1e-9)
        assertEquals(50.0, res.baseline14Bpm!!, 1e-9)
        assertEquals(4.0, res.delta60Bpm!!, 1e-9)
        assertEquals(RhrDeviationState.HIGH_STRAIN, res.state)
    }
}
