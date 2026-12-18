package md.thomas.openoura.cards.recovery

import md.thomas.openoura.aggregations.computeAcwr
import md.thomas.openoura.aggregations.computeLnRmssdCorridor
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.recovery.RecoveryTestFixtures.BASE_DATE
import md.thomas.openoura.cards.recovery.RecoveryTestFixtures.dailyActivity
import md.thomas.openoura.cards.recovery.RecoveryTestFixtures.dayOneLiveContext
import md.thomas.openoura.cards.recovery.RecoveryTestFixtures.flatMetProfile
import md.thomas.openoura.cards.recovery.RecoveryTestFixtures.night
import md.thomas.openoura.cards.recovery.RecoveryTestFixtures.nightsSequence
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.Summary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class RecoveryLoadEngineTest {

    // ── 6. Foster Training Monotony & Weekly Strain ──────────────────────────────────────────

    @Test
    fun fosterMonotonyEmptyAndBelowGate() {
        val empty = computeFosterMonotony(Summary())
        assertEquals(0, empty.observedDays)
        assertNull(empty.latestMonotony)
        assertNull(empty.state)

        val six = computeFosterMonotony(Summary(activityDaily = dailyActivity(6)))
        assertEquals(6, six.observedDays)
        assertNull(six.latestMonotony)
    }

    @Test
    fun fosterMonotonyHandCheckedVariedVsMonotonousAndConstantLoad() {
        // Varied hard/easy week: [200, 800, 250, 900, 200, 1000, 150]
        val variedLoads = listOf(200.0, 800.0, 250.0, 900.0, 200.0, 1000.0, 150.0)
        val variedMean = variedLoads.average() // 500.0
        val variedSd = sqrt(variedLoads.sumOf { (it - variedMean) * (it - variedMean) } / 6.0)
        val expectedMonotony = variedMean / variedSd
        val expectedStrain = variedLoads.sum() * expectedMonotony

        val variedRes = computeFosterMonotony(
            Summary(activityDaily = dailyActivity(7, activeKcalAt = { i -> variedLoads[i] }))
        )
        assertEquals(7, variedRes.observedDays)
        assertEquals(ExternalLoadSource.ACTIVE_CAL, variedRes.loadSource)
        assertEquals(variedLoads.sum(), variedRes.latestWeeklyLoad!!, 1e-9)
        assertEquals(expectedMonotony, variedRes.latestMonotony!!, 1e-9)
        assertEquals(expectedStrain, variedRes.latestWeeklyStrain!!, 1e-6)
        assertEquals(MonotonyState.WELL_VARIED, variedRes.state)
        assertFalse(variedRes.isConstantLoad)

        // Monotonous week (> 2.0 warning): [500, 520, 490, 510, 505, 495, 515]
        val monoLoads = listOf(500.0, 520.0, 490.0, 510.0, 505.0, 495.0, 515.0)
        val monoRes = computeFosterMonotony(
            Summary(activityDaily = dailyActivity(7, activeKcalAt = { i -> monoLoads[i] }))
        )
        assertTrue("Expected monotony > 2.0, got ${monoRes.latestMonotony}", monoRes.latestMonotony!! > 2.0)
        assertEquals(MonotonyState.HIGH_MONOTONY, monoRes.state)

        // Exact constant non-zero load -> SD == 0 -> capped cleanly at 10.0 without Infinity/NaN
        val constRes = computeFosterMonotony(Summary(activityDaily = dailyActivity(7, activeKcalAt = { 500.0 })))
        assertTrue(constRes.isConstantLoad)
        assertEquals(10.0, constRes.latestMonotony!!, 1e-9)
        assertEquals(35_000.0, constRes.latestWeeklyStrain!!, 1e-9)
        assertEquals(MonotonyState.HIGH_MONOTONY, constRes.state)

        // All-zero load -> monotony == 0.0, strain == 0.0
        val zeroRes = computeFosterMonotony(Summary(activityDaily = dailyActivity(7, activeKcalAt = { 0.0 }, stepsAt = { null })))
        assertEquals(0.0, zeroRes.latestMonotony!!, 1e-9)
        assertEquals(0.0, zeroRes.latestWeeklyStrain!!, 1e-9)
        assertFalse(zeroRes.isConstantLoad)
    }

    @Test
    fun fosterMonotonyFallsBackToActivityProfileMetMinutes() {
        val profiles = (0 until 7).associate { i ->
            val met = if (i % 2 == 0) 0.2 else 0.9
            BASE_DATE.plusDays(i.toLong()).toString() to flatMetProfile(met)
        }
        val res = computeFosterMonotony(Summary(activityProfile = profiles))
        assertEquals(ExternalLoadSource.MET_MIN, res.loadSource)
        assertNotNull(res.latestMonotony)
        assertTrue(res.latestMonotony!! < 2.0)
    }

    // ── 7. Banister / Coggan Fitness, Fatigue & Form (PMC) ───────────────────────────────────

    @Test
    fun banisterPmcEmptyAndGatesAtFourteenDays() {
        assertNull(computeBanisterPmc(Summary()).latestTsb)
        assertNull(computeBanisterPmc(Summary(activityDaily = dailyActivity(13))).latestTsb)

        val fourteen = computeBanisterPmc(Summary(activityDaily = dailyActivity(14, activeKcalAt = { 500.0 })))
        assertEquals(14, fourteen.observedDays)
        assertEquals(50.0, fourteen.latestCtl!!, 1e-9)
        assertEquals(50.0, fourteen.latestAtl!!, 1e-9)
        assertEquals(0.0, fourteen.latestTsb!!, 1e-9)
        assertEquals(0.0, fourteen.rampRate7d!!, 1e-9)
        assertEquals(PmcFormState.NEUTRAL, fourteen.formState)
        assertFalse(fourteen.highRampWarning)
    }

    @Test
    fun banisterPmcDetectsOverloadFatigueHighRampAndTaperFreshness() {
        // 28 steady days at 500 cal (50 TLI), then 7 heavy overload days at 1400 cal (140 TLI)
        val overload = LinkedHashMap<String, DailyStat>()
        for (i in 0 until 28) overload[BASE_DATE.plusDays(i.toLong()).toString()] = DailyStat(activeKcal = 500.0)
        for (i in 28 until 35) overload[BASE_DATE.plusDays(i.toLong()).toString()] = DailyStat(activeKcal = 1400.0)

        val overloadRes = computeBanisterPmc(Summary(activityDaily = overload))
        assertTrue("Expected ATL > CTL under overload", overloadRes.latestAtl!! > overloadRes.latestCtl!!)
        assertTrue("Expected negative TSB under overload, got ${overloadRes.latestTsb}", overloadRes.latestTsb!! < -25.0)
        assertEquals(PmcFormState.HEAVY_FATIGUE, overloadRes.formState)
        assertTrue("Expected high 7d ramp > +7, got ${overloadRes.rampRate7d}", overloadRes.highRampWarning)

        // Exact hand-check of CTL step on day 29 (first heavy day after steady 50):
        // Day 29 is index 28 in calendar span; recentPoints has last 30 days (indices 5..34), so day 29 is at index 23.
        val day29 = overloadRes.recentPoints.first { it.date == BASE_DATE.plusDays(28).toString() }
        assertEquals(50.0 + (140.0 - 50.0) / 42.0, day29.ctl, 1e-9)
        assertEquals(50.0 + (140.0 - 50.0) / 7.0, day29.atl, 1e-9)
        assertEquals(0.0, day29.tsb, 1e-9) // TSB on day 29 uses day 28 prior CTL - ATL

        // Taper: 28 heavy days at 1000 cal (100 TLI), then 7 rest/taper days at 200 cal (20 TLI)
        val taper = LinkedHashMap<String, DailyStat>()
        for (i in 0 until 28) taper[BASE_DATE.plusDays(i.toLong()).toString()] = DailyStat(activeKcal = 1000.0)
        for (i in 28 until 35) taper[BASE_DATE.plusDays(i.toLong()).toString()] = DailyStat(activeKcal = 200.0)

        val taperRes = computeBanisterPmc(Summary(activityDaily = taper))
        assertTrue("Expected positive fresh TSB > 15, got ${taperRes.latestTsb}", taperRes.latestTsb!! > 15.0)
        assertEquals(PmcFormState.FRESH, taperRes.formState)
    }

    @Test
    fun banisterPmcDecaysGracefullyAcrossMissingRestDays() {
        // 15 observed days with a 5-day gap (unlogged rest days) before the final day
        val act = LinkedHashMap<String, DailyStat>()
        for (i in 0 until 14) act[BASE_DATE.plusDays(i.toLong()).toString()] = DailyStat(activeKcal = 600.0)
        act[BASE_DATE.plusDays(19).toString()] = DailyStat(activeKcal = 600.0)
        val res = computeBanisterPmc(Summary(activityDaily = act))

        assertEquals(15, res.observedDays)
        // ATL decays much faster than CTL across the 5 zero-load days, so CTL > ATL (positive form)
        assertTrue(res.latestCtl!! > res.latestAtl!!)
        assertTrue(res.latestTsb!! > 0.0)
    }

    // ── 8. Strain vs Recovery Balance ────────────────────────────────────────────────────────

    @Test
    fun strainRecoveryEmptyAndBelowGate() {
        assertNull(computeStrainRecoveryBalance(Summary()).state)
        // 9 days of activity & nights -> pairs only W = D+1 -> 8 paired days < 10
        val nine = Summary(
            nights = nightsSequence(9),
            activityDaily = dailyActivity(9),
        )
        val res = computeStrainRecoveryBalance(nine)
        assertEquals(8, res.pairedDays)
        assertNull(res.state)
    }

    @Test
    fun strainRecoveryDetectsUnabsorbedLoadAbsorbingWellSupercompensatedAndNonTrainingStrain() {
        // Helper: 14 baseline days (activity days 0..13, nights waking days 1..14)
        // plus 3 final days (activity days 14..16, nights waking days 15..17)
        fun scenario(finalLoad: Double, finalHrv: Double, finalRhr: Double): StrainRecoverySummary {
            val act = LinkedHashMap<String, DailyStat>()
            val nights = ArrayList<md.thomas.openoura.data.NightRow>()
            for (i in 0 until 14) {
                act[BASE_DATE.plusDays(i.toLong()).toString()] = DailyStat(activeKcal = 500.0 + (i % 2) * 40.0)
                nights.add(night(BASE_DATE.plusDays(i.toLong() + 1), hrvMs = 55.0 + (i % 2) * 3.0, rhr = 52.0))
            }
            for (i in 14 until 17) {
                act[BASE_DATE.plusDays(i.toLong()).toString()] = DailyStat(activeKcal = finalLoad)
                nights.add(night(BASE_DATE.plusDays(i.toLong() + 1), hrvMs = finalHrv, rhr = finalRhr))
            }
            return computeStrainRecoveryBalance(Summary(nights = nights, activityDaily = act))
        }

        // High load + depressed HRV & elevated RHR -> Unabsorbed load
        val unabsorbed = scenario(finalLoad = 950.0, finalHrv = 38.0, finalRhr = 59.0)
        assertEquals(StrainRecoveryState.UNABSORBED_LOAD, unabsorbed.state)
        assertTrue(unabsorbed.strain3dZ!! > 0.5)
        assertTrue(unabsorbed.recovery3dZ!! < -0.3)
        assertTrue(unabsorbed.balanceGap!! < -1.0)

        // High load + strong HRV & low RHR -> Absorbing well
        val absorbing = scenario(finalLoad = 950.0, finalHrv = 60.0, finalRhr = 51.0)
        assertEquals(StrainRecoveryState.ABSORBING_WELL, absorbing.state)

        // Low/normal load + elevated HRV & low RHR -> Supercompensated
        val supercomp = scenario(finalLoad = 350.0, finalHrv = 72.0, finalRhr = 48.0)
        assertEquals(StrainRecoveryState.SUPERCOMPENSATED, supercomp.state)

        // Low physical load + depressed HRV & high RHR -> Non-training strain
        val nonTrain = scenario(finalLoad = 200.0, finalHrv = 36.0, finalRhr = 60.0)
        assertEquals(StrainRecoveryState.NON_TRAINING_STRAIN, nonTrain.state)

        // Baseline load + baseline vitals -> Balanced
        val balanced = scenario(finalLoad = 520.0, finalHrv = 56.0, finalRhr = 52.0)
        assertEquals(StrainRecoveryState.BALANCED, balanced.state)
    }

    // ── 9. Recovery Streaks & Stability Windows ──────────────────────────────────────────────

    @Test
    fun recoveryStreaksEmptyAndBelowGate() {
        val empty = computeRecoveryStreaks(Summary())
        assertEquals(0, empty.evaluatedNights)
        assertEquals(0, empty.currentStreak)
        assertNull(empty.last14Pct)

        val nine = computeRecoveryStreaks(Summary(nights = nightsSequence(9)))
        assertEquals(9, nine.pairedNights)
        assertEquals(0, nine.evaluatedNights)
    }

    @Test
    fun recoveryStreaksComputesCurrentLongestStrainStreakAndFourteenDayRate() {
        // 10 baseline nights (HRV=55, RHR=52), then:
        // 4 good nights, 2 strained nights (HRV crashed to 30, RHR spiked to 62), 3 good nights
        val nights = ArrayList<md.thomas.openoura.data.NightRow>()
        for (i in 0 until 10) nights.add(night(BASE_DATE.plusDays(i.toLong()), hrvMs = 55.0, rhr = 52.0))
        for (i in 10 until 14) nights.add(night(BASE_DATE.plusDays(i.toLong()), hrvMs = 58.0, rhr = 51.0))
        for (i in 14 until 16) nights.add(night(BASE_DATE.plusDays(i.toLong()), hrvMs = 30.0, rhr = 62.0))
        for (i in 16 until 19) nights.add(night(BASE_DATE.plusDays(i.toLong()), hrvMs = 57.0, rhr = 51.0))

        val res = computeRecoveryStreaks(Summary(nights = nights))
        // Evaluated starts at index 7 (after 7 prior nights): indices 7..18 -> 12 evaluated nights
        // 7..13 (7 good), 14..15 (2 strained), 16..18 (3 good)
        assertEquals(12, res.evaluatedNights)
        assertEquals(3, res.currentStreak)
        assertEquals(0, res.currentStrainStreak)
        assertEquals(7, res.longestStreak)
        assertEquals(10, res.last14Recovered)
        assertEquals(12, res.last14Total)
        assertEquals(100.0 * 10.0 / 12.0, res.last14Pct!!, 1e-6)

        // Ending on 2 strained nights -> currentStreak == 0, currentStrainStreak == 2
        val endStrained = computeRecoveryStreaks(Summary(nights = nights.dropLast(3)))
        assertEquals(0, endStrained.currentStreak)
        assertEquals(2, endStrained.currentStrainStreak)
        assertEquals(7, endStrained.longestStreak)
    }

    // ── 10. Parasympathetic Rebound Speed ────────────────────────────────────────────────────

    @Test
    fun reboundSpeedEmptyAndBelowTwoEvents() {
        val empty = computeReboundSpeed(Summary())
        assertEquals(0, empty.eventCount)
        assertNull(empty.medianDaysToBaseline)
        assertNull(empty.state)

        // Steady activity with no high-load days (>= 1.25x median) -> 0 events
        val steady = computeReboundSpeed(
            Summary(
                nights = nightsSequence(20, hrvAt = { 60.0 }),
                activityDaily = dailyActivity(20, activeKcalAt = { 500.0 }),
            )
        )
        assertEquals(0, steady.eventCount)
        assertNotNull(steady.latest3dLnSlope)
        assertEquals(0.0, steady.latest3dLnSlope!!, 1e-9)
    }

    @Test
    fun reboundSpeedDetectsFastTypicalSlowAndIgnoresInProgressEpisode() {
        // 25-day timeline: baseline 500 cal & 60 ms HRV.
        // High-load day 10 (900 cal): D+1 drops to 48 ms (80%), D+2 rebounds to 58 ms (96.7%) -> 2 days
        // High-load day 16 (950 cal): D+1 drops to 45 ms (75%), D+2 rebounds to 60 ms (100%) -> 2 days
        // High-load day 24 (900 cal, yesterday): D+1 drops to 48 ms (80%), no D+2/D+3 yet -> skipped as in-progress!
        val act = LinkedHashMap<String, DailyStat>()
        val nights = ArrayList<md.thomas.openoura.data.NightRow>()
        for (i in 0 until 26) {
            val load = when (i) {
                10 -> 900.0
                16 -> 950.0
                24 -> 900.0
                else -> 500.0
            }
            if (i < 25) act[BASE_DATE.plusDays(i.toLong()).toString()] = DailyStat(activeKcal = load)
            val hrv = when (i) {
                11 -> 48.0 // D+1 after day 10
                12 -> 58.0 // D+2 after day 10 -> 58/60 = 96.7% >= 95%
                17 -> 45.0 // D+1 after day 16
                18 -> 60.0 // D+2 after day 16 -> 100%
                25 -> 48.0 // D+1 after day 24 (in progress, no D+2/D+3)
                else -> 60.0
            }
            nights.add(night(BASE_DATE.plusDays(i.toLong()), hrvMs = hrv))
        }

        val res = computeReboundSpeed(Summary(nights = nights, activityDaily = act))
        assertEquals(2, res.eventCount) // day 24 skipped cleanly instead of false >3d!
        assertEquals(2.0, res.medianDaysToBaseline!!, 1e-9)
        assertEquals(ReboundSpeedState.TYPICAL, res.state)
        assertEquals((80.0 + 75.0) / 2.0, res.avgDay1Pct!!, 1e-6)
        assertEquals(-22.5, res.avgDay1DipPct!!, 1e-6)
    }

    @Test
    fun reboundSpeedCollapsesConsecutiveHardBlockAndMeasuresFastRebound() {
        // Two 2-day hard blocks (days 10-11 and 17-18) where HRV rebounds immediately on D+1 (>= 95%)
        val act = LinkedHashMap<String, DailyStat>()
        val nights = ArrayList<md.thomas.openoura.data.NightRow>()
        for (i in 0 until 22) {
            val load = if (i in listOf(10, 11, 17, 18)) 850.0 else 500.0
            act[BASE_DATE.plusDays(i.toLong()).toString()] = DailyStat(activeKcal = load)
            nights.add(night(BASE_DATE.plusDays(i.toLong()), hrvMs = 60.0))
        }
        val res = computeReboundSpeed(Summary(nights = nights, activityDaily = act))
        assertEquals(2, res.eventCount) // consecutive days collapsed into 2 block-end triggers
        assertEquals(1.0, res.medianDaysToBaseline!!, 1e-9)
        assertEquals(ReboundSpeedState.FAST, res.state)
    }

    // ── Inherited Engines & Card Wiring Verification ─────────────────────────────────────────

    @Test
    fun buildRecoveryCardsCoversAllFourteenUniqueKeysAndFourSections() {
        val ctx = dayOneLiveContext()
        val cards = buildRecoveryCards(ctx)

        assertEquals(14, cards.size)
        val keys = cards.map { it.key }.distinct()
        assertEquals(14, keys.size)
        assertTrue("Overnight HR Drop belongs in Heart, not Recovery", "overnight_hr_drop" !in keys)
        assertTrue("biometric_radar" in keys)
        assertTrue("daytime_restorative_ribbon" in keys)
        assertTrue("training_quadrant_trail" in keys)
        assertEquals(setOf("Readiness", "Autonomic", "Load", "Balance"), RECOVERY_SECTIONS.toSet())
        for (card in cards) {
            assertTrue("Unexpected section ${card.section}", card.section in RECOVERY_SECTIONS)
        }
        assertEquals(2, cards.count { it.section == "Readiness" })
        assertEquals(4, cards.count { it.section == "Autonomic" })
        assertEquals(3, cards.count { it.section == "Load" })
        assertEquals(5, cards.count { it.section == "Balance" })
    }

    @Test
    fun inheritedCorridorAndAcwrGateCleanlyOnSparseAndPopulatedSummaries() {
        val empty = Summary()
        assertNull(computeLnRmssdCorridor(empty).state)
        assertNull(computeAcwr(empty).latestAcwr)

        val populated = Summary(
            nights = nightsSequence(12, hrvAt = { i -> 50.0 + (i % 3) * 5.0 }),
            activityDaily = dailyActivity(12, stepsAt = { 8000.0 }),
        )
        assertNotNull(computeLnRmssdCorridor(populated).state)
        assertEquals(1.0, computeAcwr(populated).latestAcwr!!, 1e-9)
        assertTrue(CardState.gate("nights", 12, 8) is CardState.Ready)
        assertTrue(CardState.gate("nights", 3, 8) is CardState.NeedsData)
    }

    // ── Additional Load, Balance & Rebound Edge-Case Tests ───────────────────────────────────

    @Test
    fun fosterMonotonyModerateBandStepsFallbackAndMissingDayInSevenDaySpan() {
        // Moderate monotony (between 1.5 and 2.0): mean = 500, SD = 275.32 -> ratio = 1.816
        val modLoads = listOf(150.0, 180.0, 450.0, 500.0, 550.0, 820.0, 850.0)
        val modRes = computeFosterMonotony(
            Summary(activityDaily = dailyActivity(7, activeKcalAt = { i -> modLoads[i] }))
        )
        assertTrue("Expected monotony in 1.5..2.0, got ${modRes.latestMonotony}", modRes.latestMonotony!! in 1.5..2.0)
        assertEquals(MonotonyState.MODERATE, modRes.state)

        // Steps-only fallback with NaN/negative rejected and 6 observed days in final 7-day calendar span
        val stepMap = LinkedHashMap<String, DailyStat>()
        for (i in 0 until 8) {
            if (i == 4) continue // 1 missing day inside last 7-day calendar span
            stepMap[BASE_DATE.plusDays(i.toLong()).toString()] = DailyStat(steps = 6000.0 + (i % 2) * 4000.0)
        }
        stepMap[BASE_DATE.plusDays(8).toString()] = DailyStat(steps = -500.0)
        stepMap[BASE_DATE.plusDays(9).toString()] = DailyStat(steps = Double.NaN)

        val stepRes = computeFosterMonotony(Summary(activityDaily = stepMap))
        assertEquals(ExternalLoadSource.STEPS, stepRes.loadSource)
        assertEquals(7, stepRes.observedDays)
        assertEquals(6, stepRes.windowLoads.size) // 6 valid days in latest 7-day calendar window
        assertNotNull(stepRes.latestMonotony)
    }

    @Test
    fun banisterPmcRaceReadyProductiveLoadAndHistoryBounds() {
        // Productive load (-25 <= TSB < -10): 20 days at 500 cal (50 TLI) + 5 days at 800 cal (80 TLI)
        val prod = LinkedHashMap<String, DailyStat>()
        for (i in 0 until 20) prod[BASE_DATE.plusDays(i.toLong()).toString()] = DailyStat(activeKcal = 500.0)
        for (i in 20 until 25) prod[BASE_DATE.plusDays(i.toLong()).toString()] = DailyStat(activeKcal = 800.0)
        val prodRes = computeBanisterPmc(Summary(activityDaily = prod))
        assertTrue("Expected TSB in -25..-10, got ${prodRes.latestTsb}", prodRes.latestTsb!! in -25.0..-10.0)
        assertEquals(PmcFormState.PRODUCTIVE, prodRes.formState)

        // Race ready (5 < TSB <= 15): 25 days at 700 cal (70 TLI) + 4 days at 450 cal (45 TLI)
        val race = LinkedHashMap<String, DailyStat>()
        for (i in 0 until 25) race[BASE_DATE.plusDays(i.toLong()).toString()] = DailyStat(activeKcal = 700.0)
        for (i in 25 until 29) race[BASE_DATE.plusDays(i.toLong()).toString()] = DailyStat(activeKcal = 450.0)
        val raceRes = computeBanisterPmc(Summary(activityDaily = race))
        assertTrue("Expected TSB in 5..15, got ${raceRes.latestTsb}", raceRes.latestTsb!! in 5.0..15.0)
        assertEquals(PmcFormState.RACE_READY, raceRes.formState)

        // 180-day span caps chart output to last 30 days and supports MET_MIN source
        val met180 = (0 until 180).associate { i ->
            BASE_DATE.plusDays(i.toLong()).toString() to flatMetProfile(0.25) // 360 MET-min -> 60 TLI
        }
        val metRes = computeBanisterPmc(Summary(activityProfile = met180))
        assertEquals(ExternalLoadSource.MET_MIN, metRes.loadSource)
        assertEquals(30, metRes.recentPoints.size)
        assertEquals(60.0, metRes.latestCtl!!, 1e-6)
    }

    @Test
    fun strainRecoveryHandlesCrossMidnightPairingAndConstantInputs() {
        val act = LinkedHashMap<String, DailyStat>()
        val nights = ArrayList<md.thomas.openoura.data.NightRow>()
        for (i in 0 until 15) {
            act[BASE_DATE.plusDays(i.toLong()).toString()] = DailyStat(activeKcal = 500.0)
            nights.add(night(BASE_DATE.plusDays(i.toLong() + 1), hrvMs = 55.0, rhr = 52.0, crossMidnight = true))
        }
        val res = computeStrainRecoveryBalance(Summary(nights = nights, activityDaily = act))
        assertEquals(15, res.pairedDays)
        assertEquals(0.0, res.strain3dZ!!, 1e-9)
        assertEquals(0.0, res.recovery3dZ!!, 1e-9)
        assertEquals(0.0, res.balanceGap!!, 1e-9)
        assertEquals(StrainRecoveryState.BALANCED, res.state)
    }

    @Test
    fun recoveryStreaksSeparatesHrvVsRhrFailureFlags() {
        val base = (0 until 10).map { i -> night(BASE_DATE.plusDays(i.toLong()), hrvMs = 55.0, rhr = 52.0) }
        val hrvOnlyFail = night(BASE_DATE.plusDays(10), hrvMs = 30.0, rhr = 52.0) // HRV drops, RHR fine
        val rhrOnlyFail = night(BASE_DATE.plusDays(11), hrvMs = 56.0, rhr = 62.0) // RHR spikes, HRV fine

        val res = computeRecoveryStreaks(Summary(nights = base + hrvOnlyFail + rhrOnlyFail))
        val lastTwo = res.recentNights.takeLast(2)
        assertFalse(lastTwo[0].recovered)
        assertFalse(lastTwo[0].hrvOk)
        assertTrue(lastTwo[0].rhrOk)

        assertFalse(lastTwo[1].recovered)
        assertTrue(lastTwo[1].hrvOk)
        assertFalse(lastTwo[1].rhrOk)
        assertEquals(2, res.currentStrainStreak)
    }

    @Test
    fun reboundSpeedSlowDelayedAndSlopeDirections() {
        // Two high-load events where HRV stays depressed (< 95%) until D+3 (Slow = 3d)
        val actSlow = LinkedHashMap<String, DailyStat>()
        val nightsSlow = ArrayList<md.thomas.openoura.data.NightRow>()
        for (i in 0 until 26) {
            val load = if (i == 10 || i == 18) 900.0 else 500.0
            actSlow[BASE_DATE.plusDays(i.toLong()).toString()] = DailyStat(activeKcal = load)
            val hrv = when (i) {
                11, 12, 19, 20 -> 45.0 // D+1 and D+2 stay at 75% (< 95%)
                13, 21 -> 58.0         // D+3 recovers to 96.7% (>= 95%)
                else -> 60.0
            }
            nightsSlow.add(night(BASE_DATE.plusDays(i.toLong()), hrvMs = hrv))
        }
        val slowRes = computeReboundSpeed(Summary(nights = nightsSlow, activityDaily = actSlow))
        assertEquals(2, slowRes.eventCount)
        assertEquals(3.0, slowRes.medianDaysToBaseline!!, 1e-9)
        assertEquals(ReboundSpeedState.SLOW, slowRes.state)

        // Two high-load events where HRV stays depressed even on D+3 (Delayed > 72h -> daysToBaseline = 4)
        val nightsDelayed = nightsSlow.mapIndexed { idx, row ->
            when (idx) {
                13, 21 -> row.copy(hrvMs = 48.0) // still 80% on D+3
                24 -> row.copy(hrvMs = 54.0)     // declining final 3 nights
                25 -> row.copy(hrvMs = 46.0)
                else -> row
            }
        }
        val delayedRes = computeReboundSpeed(Summary(nights = nightsDelayed, activityDaily = actSlow))
        assertEquals(2, delayedRes.eventCount)
        assertEquals(4.0, delayedRes.medianDaysToBaseline!!, 1e-9)
        assertEquals(ReboundSpeedState.DELAYED, delayedRes.state)
        assertTrue("Expected negative 3d slope, got ${delayedRes.latest3dLnSlope}", delayedRes.latest3dLnSlope!! < 0.0)
    }
}
