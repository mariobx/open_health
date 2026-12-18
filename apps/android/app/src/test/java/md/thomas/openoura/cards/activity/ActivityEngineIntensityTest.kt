package md.thomas.openoura.cards.activity

import md.thomas.openoura.cards.activity.ActivityTestFixtures.profile96
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.WorkoutSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ActivityEngineIntensityTest {

    // ── 8. Daily Intensity Zones (Inherited + 4-Zone Split) ──────────────────────────────────

    @Test
    fun intensityZones_emptyNeedsOneDay() {
        val res = computeIntensityZonesDetail(Summary())
        assertTrue(res.state is CardState.NeedsData)
        assertNull(res.latestDay)
        assertEquals(0, res.inherited.profileDayCount)
    }

    @Test
    fun intensityZones_computesFourZonesInheritedStackedAnd7dTotals() {
        // Day 1: 2 vigorous bins (30m @ 6.5), 4 moderate bins (60m @ 4.0), 6 light bins (90m @ 2.0), 84 sed (1260m)
        val p1 = profile96(0.5, 32..33 to 6.5, 36..39 to 4.0, 44..49 to 2.0)
        val summary = Summary(
            activityProfile = mapOf("2026-04-10" to p1),
            activityDaily = mapOf(
                "2026-04-10" to DailyStat(steps = 9_000.0, distanceM = 1609.344 * 4.2, activeKcal = 520.0)
            ),
        )
        val res = computeIntensityZonesDetail(summary)
        assertEquals(CardState.Ready, res.state)
        val latest = res.latestDay!!
        assertEquals(30.0, latest.vigorousMin, 1e-9)
        assertEquals(60.0, latest.moderateMin, 1e-9)
        assertEquals(90.0, latest.activeMin, 1e-9)
        assertEquals(90.0, latest.lightMin, 1e-9)
        assertEquals(1260.0, latest.sedentaryMin, 1e-9)
        assertEquals(1, res.inherited.dailyIntensity.size)
        assertEquals(4.2, res.inherited.rolling7dMiles, 1e-6)
        assertEquals(520.0, res.inherited.rolling7dActiveCal, 1e-9)
    }

    // ── 9. WHO 2020 Movement Guidelines & IPAQ Weekly MET-Minutes ────────────────────────────

    @Test
    fun whoGuidelines_belowGateAtTwoDaysAndReadyAtThree() {
        val p = profile96(0.5, 40..41 to 4.0)
        val r2 = computeWhoGuidelines(
            Summary(activityProfile = mapOf("2026-04-01" to p, "2026-04-02" to p))
        )
        assertTrue(r2.state is CardState.NeedsData)
        assertEquals(2, (r2.state as CardState.NeedsData).have)
        assertEquals(3, (r2.state as CardState.NeedsData).need)

        val r3 = computeWhoGuidelines(
            Summary(
                activityProfile = mapOf(
                    "2026-04-01" to p,
                    "2026-04-02" to p,
                    "2026-04-03" to p,
                )
            )
        )
        assertEquals(CardState.Ready, r3.state)
        assertEquals(3, r3.windowDays)
    }

    @Test
    fun whoGuidelines_computesExactWeightedMvpaAndIpaqMetMinutes() {
        // 3 days, each with:
        // - 2 moderate bins @ 4.0 MET = 30 min -> 30 * 4.0 = 120 MET-min/day
        // - 1 vigorous bin @ 7.0 MET = 15 min -> 15 * 7.0 = 105 MET-min/day
        // Weekly totals: moderate = 90m, vigorous = 45m
        // Weighted WHO = 90 + 2 * 45 = 180m (120% of 150m -> MEETING)
        // Weekly MET-min = 3 * 225 = 675 MET-min (>= 600 -> MODERATE IPAQ)
        val p = profile96(0.5, 40..41 to 4.0, 42..42 to 7.0)
        val summary = Summary(
            activityProfile = mapOf(
                "2026-04-01" to p,
                "2026-04-02" to p,
                "2026-04-03" to p,
            )
        )
        val res = computeWhoGuidelines(summary)
        assertEquals(CardState.Ready, res.state)
        assertEquals(90.0, res.weeklyModerateMin, 1e-9)
        assertEquals(45.0, res.weeklyVigorousMin, 1e-9)
        assertEquals(180.0, res.weightedMvpaMin, 1e-9)
        assertEquals(120.0, res.whoMinTargetPct, 1e-9)
        assertEquals(60.0, res.whoOptimalTargetPct, 1e-9)
        assertEquals(WhoGoalTier.MEETING, res.whoTier)
        assertEquals(675.0, res.weeklyMetMinutes, 1e-9)
        assertEquals(IpaqTier.MODERATE, res.ipaqTier)
    }

    @Test
    fun whoGuidelines_classifiesAllWhoAndIpaqTierBoundaries() {
        // Low: 3 days * 1 mod bin @ 3.0 MET = 45m weighted (<150 BELOW), 135 MET-min (<600 LOW)
        val lowP = profile96(0.5, 40..40 to 3.0)
        val lowRes = computeWhoGuidelines(
            Summary(activityProfile = mapOf("2026-04-01" to lowP, "2026-04-02" to lowP, "2026-04-03" to lowP))
        )
        assertEquals(WhoGoalTier.BELOW, lowRes.whoTier)
        assertEquals(IpaqTier.LOW, lowRes.ipaqTier)

        // High/Optimal: 7 days * 4 vig bins @ 8.0 MET = 420 vig min -> 840 weighted (>=300 OPTIMAL), 3360 MET-min (>=3000 HIGH)
        val highP = profile96(0.5, 40..43 to 8.0)
        val highMap = (1..7).associate { d -> "2026-04-%02d".format(d) to highP }
        val highRes = computeWhoGuidelines(Summary(activityProfile = highMap))
        assertEquals(WhoGoalTier.OPTIMAL, highRes.whoTier)
        assertEquals(IpaqTier.HIGH, highRes.ipaqTier)
        assertEquals(840.0, highRes.weightedMvpaMin, 1e-9)
        assertEquals(3_360.0, highRes.weeklyMetMinutes, 1e-9)
    }

    @Test
    fun whoGuidelines_excludesDaysOlderThanSevenDayWindow() {
        val heavyOld = profile96(0.5, 32..47 to 8.0)
        val lightRecent = profile96(0.5, 40..40 to 4.0)
        val summary = Summary(
            activityProfile = mapOf(
                "2026-03-20" to heavyOld, // outside 7d window ending 2026-04-10
                "2026-04-08" to lightRecent,
                "2026-04-09" to lightRecent,
                "2026-04-10" to lightRecent,
            )
        )
        val res = computeWhoGuidelines(summary)
        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.windowDays)
        assertEquals(45.0, res.weightedMvpaMin, 1e-9)
    }

    // ── 10. Peak Intensity MX (Rowlands 2019) ────────────────────────────────────────────────

    @Test
    fun peakIntensityMx_belowGateAtOneDayAndReadyAtTwo() {
        val p = profile96(0.5, 40..47 to 3.0)
        val r1 = computePeakIntensityMx(Summary(activityProfile = mapOf("2026-04-01" to p)))
        assertTrue(r1.state is CardState.NeedsData)
        assertEquals(1, (r1.state as CardState.NeedsData).have)
        assertEquals(2, (r1.state as CardState.NeedsData).need)

        val r2 = computePeakIntensityMx(
            Summary(activityProfile = mapOf("2026-04-01" to p, "2026-04-02" to p))
        )
        assertEquals(CardState.Ready, r2.state)
    }

    @Test
    fun peakIntensityMx_computesExactM15M30M60M120And7dMedians() {
        // Day 1 top 8 bins: [8.0, 6.0, 5.0, 4.0, 3.0, 2.5, 2.0, 1.5], rest 0.5
        // -> M15=8.0, M30=6.0, M60=4.0 (4th), M120=1.5 (8th)
        val d1 = MutableList(96) { 0.5 }
        listOf(8.0, 6.0, 5.0, 4.0, 3.0, 2.5, 2.0, 1.5).forEachIndexed { idx, v -> d1[30 + idx] = v }

        // Day 2 top 8 bins: [6.0, 4.0, 3.5, 3.0, 2.5, 2.0, 1.8, 1.0], rest 0.4
        // -> M15=6.0, M30=4.0, M60=3.0, M120=1.0
        val d2 = MutableList(96) { 0.4 }
        listOf(6.0, 4.0, 3.5, 3.0, 2.5, 2.0, 1.8, 1.0).forEachIndexed { idx, v -> d2[40 + idx] = v }

        val res = computePeakIntensityMx(
            Summary(activityProfile = mapOf("2026-04-01" to d1, "2026-04-02" to d2))
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals(6.0, res.latest!!.m15, 1e-9)
        assertEquals(4.0, res.latest!!.m30, 1e-9)
        assertEquals(3.0, res.latest!!.m60, 1e-9)
        assertEquals(1.0, res.latest!!.m120, 1e-9)
        // 7d medians of day1 & day2:
        assertEquals(7.0, res.median7dM15!!, 1e-9)
        assertEquals(5.0, res.median7dM30!!, 1e-9)
        assertEquals(3.5, res.median7dM60!!, 1e-9)
        assertEquals(1.25, res.median7dM120!!, 1e-9)
    }

    @Test
    fun peakIntensityMx_handlesNon96BucketResolutionsAndFiltersNaN() {
        // 48 x 30-min buckets: M15 -> idx 0, M30 -> idx 0, M60 -> idx 1, M120 -> idx 3
        val p1 = MutableList(48) { 0.5 }.apply {
            this[10] = Double.NaN
            this[11] = -3.0
            this[12] = 5.0
            this[13] = 4.0
            this[14] = 3.0
            this[15] = 2.0
        }
        val res = computePeakIntensityMx(
            Summary(activityProfile = mapOf("2026-04-01" to p1, "2026-04-02" to p1))
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals(5.0, res.latest!!.m15, 1e-9)
        assertEquals(5.0, res.latest!!.m30, 1e-9)
        assertEquals(4.0, res.latest!!.m60, 1e-9)
        assertEquals(2.0, res.latest!!.m120, 1e-9)
    }

    // ── 11. Waking Sitting Bouts & Sedentary Breaks (Tremblay 2017 + Diaz 2017) ──────────────

    @Test
    fun sittingBouts_emptyNeedsOneDay() {
        val res = computeSittingBouts(Summary())
        assertTrue(res.state is CardState.NeedsData)
        assertNull(res.latest)
    }

    @Test
    fun sittingBouts_usesObservedSleepWindowToExcludeOvernightSleep() {
        // Overnight bins 0..31 (00:00..08:00) are 0.0 MET (sleep), waking 08:00..22:00 (bins 32..87) are ALL 2.5 MET!
        // Because waking window is [08:00, 22:00], waking sedentary time MUST be 0 min, not 8 hours!
        val profile = profile96(0.0, 32..87 to 2.5)
        val summary = Summary(
            nights = listOf(
                NightRow(ymd = "2026-04-09", start = "22:00", end = "08:00", inBedH = 10.0),
                NightRow(ymd = "2026-04-10", start = "22:00", end = "07:00", inBedH = 9.0),
            ),
            activityProfile = mapOf("2026-04-10" to profile),
        )
        val res = computeSittingBouts(summary)
        assertEquals(CardState.Ready, res.state)
        assertEquals(0.0, res.latest!!.wakingSedentaryMin, 1e-9)
        assertEquals(0.0, res.latest!!.longestBoutMin, 1e-9)
        assertEquals(0, res.latest!!.bouts30Plus)
        assertEquals(0, res.latest!!.bouts60Plus)
        assertEquals(0, res.latest!!.sedentaryBreaks)
    }

    @Test
    fun sittingBouts_handlesPostMidnightSleepOnsetWithoutCorruptingBedtime() {
        // User fell asleep at 00:30 on Apr 10 (woke 07:30), then went to bed at 22:30 on Apr 10 (woke 06:30 Apr 11).
        // resolveWakingWindow("2026-04-10") MUST return (7.5, 22.5), NOT treat 00:30 as bedtime!
        val summary = Summary(
            nights = listOf(
                NightRow(ymd = "2026-04-10", start = "00:30", end = "07:30", inBedH = 7.0),
                NightRow(ymd = "2026-04-10", start = "22:30", end = "06:30", inBedH = 8.0),
            )
        )
        val (wake, bed) = resolveWakingWindow(summary, "2026-04-10")
        assertEquals(7.5, wake, 1e-9)
        assertEquals(22.5, bed, 1e-9)
    }

    @Test
    fun sittingBouts_computesExactLongestBoutProlongedCountsAndBreaks() {
        // Default waking window without nights is 07:00..23:00 -> bins 28..91 (64 bins = 960 min).
        // Make all waking bins active (2.0 MET), then inject three exact sedentary stretches:
        // - bins 30..30 (1 bin = 15m, followed by active -> break #1)
        // - bins 40..41 (2 bins = 30m -> >=30m #1, followed by active -> break #2)
        // - bins 50..54 (5 bins = 75m -> >=30m #2 & >=60m #1, longest=75m, followed by active -> break #3)
        // - bins 90..91 (2 bins = 30m at end of waking window -> >=30m #3, NO trailing break!)
        val p = profile96(
            2.0,
            30..30 to 0.5,
            40..41 to 0.8,
            50..54 to 1.0,
            90..91 to 0.6,
        )
        val res = computeSittingBouts(Summary(activityProfile = mapOf("2026-04-10" to p)))
        assertEquals(CardState.Ready, res.state)
        val d = res.latest!!
        assertEquals(150.0, d.wakingSedentaryMin, 1e-9) // 10 sedentary bins * 15m
        assertEquals(960.0, d.wakingTotalMin, 1e-9)     // 64 waking bins * 15m
        assertEquals(75.0, d.longestBoutMin, 1e-9)
        assertEquals(3, d.bouts30Plus)
        assertEquals(1, d.bouts60Plus)
        assertEquals(3, d.sedentaryBreaks)
    }

    @Test
    fun sittingBouts_zeroSedentaryBinsProducesZeroLongestBout() {
        val p = profile96(2.5)
        val res = computeSittingBouts(Summary(activityProfile = mapOf("2026-04-10" to p)))
        assertEquals(CardState.Ready, res.state)
        assertEquals(0.0, res.latest!!.longestBoutMin, 1e-9)
        assertEquals(0.0, res.latest!!.sedentaryPct, 1e-9)
    }

    // ── 12. Active Waking Hours ──────────────────────────────────────────────────────────────

    @Test
    fun activeHours_countsDistinctWakingMoveAndBriskHoursAndGoalHits() {
        // Default waking window 07:00..23:00 (hours 7..22 -> 16 waking hours).
        // Day 1: 12 hours have >=1.5 MET (hours 8..19, 1 bin each), 3 of those hours have >=3.5 MET (hours 9, 13, 18).
        // Plus add a bin at hour 03:00 with 4.0 MET (outside waking window -> MUST NOT count!).
        val d1 = MutableList(96) { 0.5 }.apply {
            this[12] = 4.0 // 03:00 asleep -> excluded
            for (h in 8..19) this[h * 4] = 2.0
            this[9 * 4 + 1] = 4.0
            this[13 * 4 + 2] = 3.2
            this[18 * 4] = 6.2
        }
        // Day 2: 6 move hours (hours 10..15), 1 brisk hour (hour 12)
        val d2 = MutableList(96) { 0.5 }.apply {
            for (h in 10..15) this[h * 4] = 1.8
            this[12 * 4] = 3.5
        }
        val res = computeActiveHours(
            Summary(activityProfile = mapOf("2026-04-10" to d1, "2026-04-11" to d2))
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals(6, res.latest!!.moveHours)
        assertEquals(1, res.latest!!.briskHours)
        assertEquals(16, res.latest!!.wakingHours)
        assertEquals(9.0, res.avg7dMoveHours!!, 1e-9)
        assertEquals(2.0, res.avg7dBriskHours!!, 1e-9)
        assertEquals(1, res.targetHitDays7d) // day 1 hit 12h target, day 2 did not
    }

    // ── 13. Detected Workouts ────────────────────────────────────────────────────────────────

    @Test
    fun detectedWorkouts_emptyInLiteFlavorGatesCleanly() {
        val res = computeDetectedWorkouts(Summary(workouts = emptyList()))
        assertTrue(res.state is CardState.NeedsData)
        val need = res.state as CardState.NeedsData
        assertEquals(0, need.have)
        assertEquals(1, need.need)
        assertEquals(0, res.weeklyMinutes)
    }

    @Test
    fun detectedWorkouts_filtersLowConfidenceAndZeroDurationSessions() {
        val summary = Summary(
            workouts = listOf(
                WorkoutSession("2026-04-10 08:00", "2026-04-10 08:30", 30, "running", isWorkout = 0.49),
                WorkoutSession("2026-04-10 09:00", "2026-04-10 09:00", 0, "walking", isWorkout = 0.90),
                WorkoutSession("2026-04-10 10:00", "2026-04-10 10:20", 20, "   ", isWorkout = 0.90),
                WorkoutSession("2026-04-10 12:00", "2026-04-10 12:40", 40, "cycling", isWorkout = 0.85),
            )
        )
        val res = computeDetectedWorkouts(summary)
        assertEquals(CardState.Ready, res.state)
        assertEquals(1, res.totalSessions)
        assertEquals(40, res.weeklyMinutes)
        assertEquals("cycling", res.typeMix.first().label)
    }

    @Test
    fun detectedWorkouts_computes7dVolumeActivityMixAndRecentOrder() {
        val summary = Summary(
            workouts = listOf(
                // Old session outside 7d ending 2026-04-15 -> counts in total/mix, NOT weekly
                WorkoutSession("2026-04-01 07:00", "2026-04-01 08:00", 60, "Running", isWorkout = 0.92),
                // Inside 7d [2026-04-09..2026-04-15]
                WorkoutSession("2026-04-11 08:00", "2026-04-11 08:30", 30, "running", isWorkout = 0.88),
                WorkoutSession("2026-04-14 17:30", "2026-04-14 18:15", 45, "Cycling", isWorkout = 0.95),
                WorkoutSession("2026-04-15 07:15", "2026-04-15 07:45", 30, "Walking", isWorkout = 0.70),
            )
        )
        val res = computeDetectedWorkouts(summary)
        assertEquals(CardState.Ready, res.state)
        assertEquals(4, res.totalSessions)
        assertEquals(165, res.totalMinutes)
        assertEquals(3, res.weeklySessions)
        assertEquals(105, res.weeklyMinutes)
        assertEquals(41.25, res.avgDurationMin!!, 1e-9)
        assertEquals(60, res.longestSessionMin)
        assertEquals(LocalDate.of(2026, 4, 15), res.latestDay)

        // Activity mix sorted by total minutes desc: running (90m), cycling (45m), walking (30m)
        assertEquals(3, res.typeMix.size)
        assertEquals("running", res.typeMix[0].label)
        assertEquals(2, res.typeMix[0].sessions)
        assertEquals(90, res.typeMix[0].totalMinutes)
        assertEquals(90.0 / 165.0 * 100.0, res.typeMix[0].sharePct, 1e-6)

        // Recent sessions newest first
        assertEquals("2026-04-15", res.recentSessions.first().dayLabel)
        assertEquals("2026-04-01", res.recentSessions.last().dayLabel)
    }
}
