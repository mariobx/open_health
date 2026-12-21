package md.thomas.openoura.cards.activity

import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.Profile
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ActivityEngineVolumeTest {

    // ── 4. Steps & Tudor-Locke Step Tier ─────────────────────────────────────────────────────

    @Test
    fun stepsTier_emptySummaryNeedsOneDay() {
        val res = computeStepsAndTier(Summary())
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(0, (res.state as CardState.NeedsData).have)
        assertEquals(1, (res.state as CardState.NeedsData).need)
        assertNull(res.latestSteps)
        assertNull(res.latestTier)
    }

    @Test
    fun stepsTier_classifiesAllFiveTudorLockeBoundariesExactly() {
        assertEquals(StepTier.SEDENTARY, classifyStepTier(0.0))
        assertEquals(StepTier.SEDENTARY, classifyStepTier(4_999.9))
        assertEquals(StepTier.LOW_ACTIVE, classifyStepTier(5_000.0))
        assertEquals(StepTier.LOW_ACTIVE, classifyStepTier(7_499.9))
        assertEquals(StepTier.SOMEWHAT_ACTIVE, classifyStepTier(7_500.0))
        assertEquals(StepTier.SOMEWHAT_ACTIVE, classifyStepTier(9_999.9))
        assertEquals(StepTier.ACTIVE, classifyStepTier(10_000.0))
        assertEquals(StepTier.ACTIVE, classifyStepTier(12_499.9))
        assertEquals(StepTier.HIGHLY_ACTIVE, classifyStepTier(12_500.0))
        assertEquals(StepTier.HIGHLY_ACTIVE, classifyStepTier(22_000.0))
    }

    @Test
    fun stepsTier_computesRolling7dAnd30dAveragesOverObservedDaysOnly() {
        val summary = Summary(
            activityDaily = mapOf(
                // 40 days before anchor -> excluded from 30d and 7d
                "2026-02-20" to DailyStat(steps = 50_000.0),
                // Inside 30d but outside 7d ending 2026-04-01
                "2026-03-15" to DailyStat(steps = 6_000.0),
                // Inside 7d [2026-03-26..2026-04-01]: 3 observed days (never imputing missing days as 0!)
                "2026-03-28" to DailyStat(steps = 8_000.0),
                "2026-03-30" to DailyStat(steps = 10_000.0),
                "2026-04-01" to DailyStat(steps = 12_000.0),
            )
        )
        val res = computeStepsAndTier(summary)
        assertEquals(CardState.Ready, res.state)
        assertEquals(5, res.observedDays)
        assertEquals(LocalDate.of(2026, 4, 1), res.latestDay)
        assertEquals(12_000.0, res.latestSteps!!, 1e-9)
        assertEquals(StepTier.ACTIVE, res.latestTier)
        assertEquals(3, res.avg7dDays)
        assertEquals(10_000.0, res.avg7d!!, 1e-9)
        assertEquals(4, res.avg30dDays)
        assertEquals(9_000.0, res.avg30d!!, 1e-9)
        // delta vs 7d = (12000 - 10000) / 10000 = +20%
        assertEquals(20.0, res.deltaVs7dPct!!, 1e-9)
    }

    @Test
    fun stepsTier_appliesPaluchAgeThresholdAt60() {
        val younger = computeStepsAndTier(Summary(profile = Profile(age = 32.0)))
        assertEquals(8_000, younger.paluchTargetLow)
        assertEquals(10_000, younger.paluchTargetHigh)

        val older = computeStepsAndTier(Summary(profile = Profile(age = 62.0)))
        assertEquals(6_000, older.paluchTargetLow)
        assertEquals(8_000, older.paluchTargetHigh)
    }

    @Test
    fun stepsTier_ignoresMalformedDatesNegativeAndNaNSteps() {
        val summary = Summary(
            activityDaily = mapOf(
                "not-a-date" to DailyStat(steps = 9_000.0),
                "2026-04-01" to DailyStat(steps = -100.0),
                "2026-04-02" to DailyStat(steps = Double.NaN),
                "2026-04-03" to DailyStat(steps = 7_500.0),
            )
        )
        val res = computeStepsAndTier(summary)
        assertEquals(CardState.Ready, res.state)
        assertEquals(1, res.observedDays)
        assertEquals(7_500.0, res.latestSteps!!, 1e-9)
        assertEquals(StepTier.SOMEWHAT_ACTIVE, res.latestTier)
    }

    // ── 5. Distance & Stride Volume in US Imperial Miles ─────────────────────────────────────

    @Test
    fun distanceMiles_emptyNeedsOneDay() {
        val res = computeDistanceMiles(Summary())
        assertTrue(res.state is CardState.NeedsData)
        assertNull(res.latestMiles)
        assertEquals(0.0, res.rolling7dMiles, 1e-9)
    }

    @Test
    fun distanceMiles_convertsMetersToUsMilesComputes7dTotalAndStrideFeet() {
        // 0.762 m/step == exactly 2.5 ft/step
        val summary = Summary(
            activityDaily = mapOf(
                "2026-03-01" to DailyStat(distanceM = 1609.344 * 10.0, steps = 20_000.0), // outside 7d
                "2026-03-20" to DailyStat(distanceM = 1609.344 * 3.0, steps = 6_336.0),   // 3.0 mi, 2.5 ft/step
                "2026-03-21" to DailyStat(distanceM = 1609.344 * 4.5, steps = 9_504.0),   // 4.5 mi, 2.5 ft/step
            )
        )
        val res = computeDistanceMiles(summary)
        assertEquals(CardState.Ready, res.state)
        assertEquals(4.5, res.latestMiles!!, 1e-6)
        assertEquals(7.5, res.rolling7dMiles, 1e-6)
        assertEquals(2, res.rolling7dDays)
        assertEquals(3.75, res.avg7dMilesPerDay!!, 1e-6)
        assertEquals(17.5, res.rolling30dMiles, 1e-6)
        assertEquals(2.5, res.avgStrideFeet!!, 1e-4)
        assertEquals(Units.mToMiles(1609.344 * 4.5), res.latestMiles!!, 1e-9)
    }

    @Test
    fun distanceMiles_filtersExtremeStrideAndNegativeDistance() {
        val summary = Summary(
            activityDaily = mapOf(
                "2026-03-20" to DailyStat(distanceM = -50.0, steps = 100.0),     // rejected
                "2026-03-21" to DailyStat(distanceM = 10_000.0, steps = 10.0),   // stride 3280 ft -> stride ignored, miles kept
            )
        )
        val res = computeDistanceMiles(summary)
        assertEquals(CardState.Ready, res.state)
        assertEquals(1, res.observedDays)
        assertEquals(Units.mToMiles(10_000.0), res.latestMiles!!, 1e-6)
        assertNull(res.avgStrideFeet)
    }

    // ── 6. Energy Expenditure & PAL (FAO/WHO/UNU 2004) ──────────────────────────────────────

    @Test
    fun energyPal_emptyNeedsOneDay() {
        val res = computeEnergyPal(Summary())
        assertTrue(res.state is CardState.NeedsData)
        assertNull(res.latestPal)
        assertNull(res.latestBand)
    }

    @Test
    fun energyPal_classifiesAllFiveFaoWhoUnuPalBands() {
        assertEquals(PalBand.VERY_LOW, classifyPalBand(1.25))
        assertEquals(PalBand.VERY_LOW, classifyPalBand(1.39))
        assertEquals(PalBand.SEDENTARY_LIGHT, classifyPalBand(1.40))
        assertEquals(PalBand.SEDENTARY_LIGHT, classifyPalBand(1.69))
        assertEquals(PalBand.MODERATELY_ACTIVE, classifyPalBand(1.70))
        assertEquals(PalBand.MODERATELY_ACTIVE, classifyPalBand(1.99))
        assertEquals(PalBand.VIGOROUSLY_ACTIVE, classifyPalBand(2.00))
        assertEquals(PalBand.VIGOROUSLY_ACTIVE, classifyPalBand(2.40))
        assertEquals(PalBand.EXTREME, classifyPalBand(2.45))
    }

    @Test
    fun energyPal_computesExactRestingPalActiveShareAnd7dAvg() {
        // Day 1: active 600, total 2100 -> resting 1500, PAL = 2100/1500 = 1.40
        // Day 2: active 1200, total 2700 -> resting 1500, PAL = 2700/1500 = 1.80 (Moderately Active)
        // Active share day 2 = 1200 / 2700 * 100 = 44.444...%
        // 7d avg PAL = 1.60
        val summary = Summary(
            activityDaily = mapOf(
                "2026-04-01" to DailyStat(activeKcal = 600.0, totalKcal = 2_100.0),
                "2026-04-02" to DailyStat(activeKcal = 1_200.0, totalKcal = 2_700.0),
            )
        )
        val res = computeEnergyPal(summary)
        assertEquals(CardState.Ready, res.state)
        assertEquals(1_200.0, res.latestActiveCal!!, 1e-9)
        assertEquals(1_500.0, res.latestRestingCal!!, 1e-9)
        assertEquals(2_700.0, res.latestTotalCal!!, 1e-9)
        assertEquals(1.80, res.latestPal!!, 1e-9)
        assertEquals(PalBand.MODERATELY_ACTIVE, res.latestBand)
        assertEquals(1200.0 / 2700.0 * 100.0, res.latestActiveSharePct!!, 1e-6)
        assertEquals(1.60, res.avg7dPal!!, 1e-9)
        assertEquals(900.0, res.avg7dActiveCal!!, 1e-9)
    }

    @Test
    fun energyPal_rejectsInvalidTotalsLessThanOrEqualActive() {
        val summary = Summary(
            activityDaily = mapOf(
                "2026-04-01" to DailyStat(activeKcal = 500.0, totalKcal = 500.0),  // resting == 0 -> rejected
                "2026-04-02" to DailyStat(activeKcal = 800.0, totalKcal = 600.0),  // resting < 0 -> rejected
                "2026-04-03" to DailyStat(activeKcal = Double.NaN, totalKcal = 2_000.0),
            )
        )
        val res = computeEnergyPal(summary)
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(0, res.observedDays)
    }

    // ── 7. Streaks & All-Time Personal Bests ─────────────────────────────────────────────────

    @Test
    fun streaksAndBests_belowGateAtTwoDaysAndReadyAtThree() {
        val s2 = Summary(
            activityDaily = mapOf(
                "2026-04-01" to DailyStat(steps = 8_000.0),
                "2026-04-02" to DailyStat(steps = 9_000.0),
            )
        )
        val r2 = computeStreaksAndBests(s2)
        assertTrue(r2.state is CardState.NeedsData)
        assertEquals(2, (r2.state as CardState.NeedsData).have)
        assertEquals(3, (r2.state as CardState.NeedsData).need)

        val s3 = Summary(
            activityDaily = s2.activityDaily + ("2026-04-03" to DailyStat(steps = 10_000.0))
        )
        val r3 = computeStreaksAndBests(s3)
        assertEquals(CardState.Ready, r3.state)
        assertEquals(3, r3.currentStreak7500)
        assertEquals(3, r3.longestStreak7500)
        assertEquals(1, r3.currentStreak10000)
    }

    @Test
    fun streaksAndBests_breaksStreakOnMissingCalendarDay() {
        val summary = Summary(
            activityDaily = mapOf(
                "2026-04-01" to DailyStat(steps = 8_500.0),
                "2026-04-02" to DailyStat(steps = 9_000.0),
                "2026-04-03" to DailyStat(steps = 11_000.0),
                // 2026-04-04 is MISSING -> breaks consecutive calendar streak!
                "2026-04-05" to DailyStat(steps = 10_500.0),
                "2026-04-06" to DailyStat(steps = 8_000.0),
            )
        )
        val res = computeStreaksAndBests(summary)
        assertEquals(CardState.Ready, res.state)
        assertEquals(2, res.currentStreak7500)
        assertEquals(3, res.longestStreak7500)
        assertEquals(0, res.currentStreak10000)
        assertEquals(1, res.longestStreak10000)
        assertEquals(100.0, res.hitRate7500Pct!!, 1e-9)
    }

    @Test
    fun streaksAndBests_separatesCurrentFromLongestAcross7500And10000() {
        val summary = Summary(
            activityDaily = mapOf(
                "2026-04-01" to DailyStat(steps = 12_000.0),
                "2026-04-02" to DailyStat(steps = 11_000.0),
                "2026-04-03" to DailyStat(steps = 10_200.0),
                "2026-04-04" to DailyStat(steps = 4_000.0), // below 7.5k resets current streak to 0
            )
        )
        val res = computeStreaksAndBests(summary)
        assertEquals(0, res.currentStreak7500)
        assertEquals(3, res.longestStreak7500)
        assertEquals(0, res.currentStreak10000)
        assertEquals(3, res.longestStreak10000)
        assertEquals(75.0, res.hitRate7500Pct!!, 1e-9)
    }

    @Test
    fun streaksAndBests_findsExactPersonalBestsAndBuilds14DayCalendarStrip() {
        val summary = Summary(
            activityDaily = mapOf(
                "2026-04-01" to DailyStat(steps = 14_000.0, distanceM = 1609.344 * 6.5, activeKcal = 550.0),
                "2026-04-02" to DailyStat(steps = 6_000.0, distanceM = 1609.344 * 2.8, activeKcal = 820.0),
                "2026-04-04" to DailyStat(steps = 9_500.0, distanceM = 1609.344 * 7.2, activeKcal = 410.0),
            )
        )
        val res = computeStreaksAndBests(summary)
        assertEquals(LocalDate.of(2026, 4, 1), res.bestSteps!!.date)
        assertEquals(14_000.0, res.bestSteps!!.value, 1e-9)
        assertEquals(LocalDate.of(2026, 4, 4), res.bestMiles!!.date)
        assertEquals(7.2, res.bestMiles!!.value, 1e-6)
        assertEquals(LocalDate.of(2026, 4, 2), res.bestActiveCal!!.date)
        assertEquals(820.0, res.bestActiveCal!!.value, 1e-9)

        assertEquals(14, res.calendarStrip.size)
        val byDate = res.calendarStrip.associateBy { it.date }
        assertEquals(StreakDayStatus.HIT_10000, byDate[LocalDate.of(2026, 4, 1)]!!.status)
        assertEquals(StreakDayStatus.BELOW_7500, byDate[LocalDate.of(2026, 4, 2)]!!.status)
        assertEquals(StreakDayStatus.MISSING, byDate[LocalDate.of(2026, 4, 3)]!!.status)
        assertEquals(StreakDayStatus.HIT_7500, byDate[LocalDate.of(2026, 4, 4)]!!.status)
    }

    // ── Unverified Null Steps & Tag 126/127 Gait Packets Accuracy Enforcement ────────────────

    @Test
    fun nullSteps_degradesGracefullyWithoutFabricatingZeroStepsAndNotesTag126And127() {
        val summaryWithNullSteps = Summary(
            activityProfile = mapOf(
                "2026-04-01" to List(96) { 2.0 },
                "2026-04-02" to List(96) { 3.2 },
                "2026-04-03" to List(96) { 1.8 },
            ),
            activityDaily = mapOf(
                "2026-04-01" to DailyStat(activeKcal = 420.0, totalKcal = 2_120.0, steps = null, distanceM = null),
                "2026-04-02" to DailyStat(activeKcal = 560.0, totalKcal = 2_260.0, steps = null, distanceM = null),
                "2026-04-03" to DailyStat(activeKcal = 390.0, totalKcal = 2_090.0, steps = null, distanceM = null),
            ),
        )
        val rawStepEvents = listOf(
            EventStore.Ev(ds = 100L, tag = TAG_REAL_STEP_FEATURE_1, json = null, cu = 1_750_000_000L, body = byteArrayOf(1, 2)),
            EventStore.Ev(ds = 130L, tag = TAG_REAL_STEP_FEATURE_2, json = null, cu = 1_750_000_030L, body = byteArrayOf(3, 4)),
        )
        val ctx = CardContext(summary = summaryWithNullSteps, events = rawStepEvents)
        val rawCount = countRawStepFeaturePackets(ctx)
        assertEquals(2, rawCount)

        val stepsRes = computeStepsAndTier(summaryWithNullSteps, rawCount)
        assertTrue(stepsRes.state is CardState.NeedsData)
        val stepsNeed = stepsRes.state as CardState.NeedsData
        assertTrue("Expected tag 126/127 explanation, got: ${stepsNeed.what}", stepsNeed.what.contains("126/127"))
        assertNull(stepsRes.latestSteps)
        assertNull(stepsRes.avg7d)

        val distRes = computeDistanceMiles(summaryWithNullSteps, rawCount)
        assertTrue(distRes.state is CardState.NeedsData)
        assertTrue((distRes.state as CardState.NeedsData).what.contains("126/127"))
        assertNull(distRes.latestMiles)

        val streaksRes = computeStreaksAndBests(summaryWithNullSteps)
        assertEquals(CardState.Ready, streaksRes.state)
        assertEquals(0, streaksRes.observedStepDays)
        assertNull(streaksRes.bestSteps)
        assertNull(streaksRes.bestMiles)
        assertEquals(560.0, streaksRes.bestActiveCal!!.value, 1e-9)

        val zonesRes = computeIntensityZonesDetail(summaryWithNullSteps)
        assertEquals(CardState.Ready, zonesRes.state)
        assertNull("Null steps must never sum to 0.0 verified steps", zonesRes.rolling7dVerifiedSteps)
        assertNull("Null distance must never sum to 0.0 verified miles", zonesRes.rolling7dVerifiedMiles)
        assertFalse(zonesRes.inherited.rolling7dActiveCal <= 0.0)
    }
}
