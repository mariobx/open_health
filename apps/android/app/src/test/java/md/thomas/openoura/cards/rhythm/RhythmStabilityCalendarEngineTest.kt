package md.thomas.openoura.cards.rhythm

import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

class RhythmStabilityCalendarEngineTest {

    // ── 8. NPCRA M10, L5 & Relative Amplitude (Van Someren 1999 / Witting 1990) ──────────────

    @Test
    fun npcraGatesAtThreeFullDays() {
        assertTrue(computeNpcraAmplitude(Summary()).state is CardState.NeedsData)

        val base = LocalDate.of(2026, 4, 1)
        val profile = RhythmTestFixtures.cosineProfile96(2.0, 1.0, 14.0)
        val twoDays = computeNpcraAmplitude(
            Summary(activityProfile = RhythmTestFixtures.repeatedActivityProfiles(base, 2) { profile })
        )
        val need = twoDays.state as CardState.NeedsData
        assertEquals(2, need.have)
        assertEquals(NPCRA_MIN_DAYS, need.need)
        assertEquals("full 24h activity day", need.what)
    }

    @Test
    fun npcraComputesExactM10L5AndRelativeAmplitudeWithMidnightWrap() {
        // Construct a 96-bin profile:
        // Quietest 5h (20 bins) wraps across midnight: bins 94..95 (23:30..00:00) and bins 0..17 (00:00..04:30) = 0.2 MET
        // Most active 10h (40 bins): bins 36..75 (09:00..19:00) = 3.8 MET
        // All other bins = 1.5 MET
        val profile = MutableList(96) { 1.5 }
        for (i in 94..95) profile[i] = 0.2
        for (i in 0..17) profile[i] = 0.2
        for (i in 36..75) profile[i] = 3.8

        val base = LocalDate.of(2026, 4, 1)
        val res = computeNpcraAmplitude(
            Summary(activityProfile = RhythmTestFixtures.repeatedActivityProfiles(base, 3) { profile })
        )

        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.daysCount)
        assertEquals(3.8, res.m10MeanMet!!, 1e-9)
        assertEquals(9.0, res.m10OnsetHour!!, 1e-9)       // 09:00
        assertEquals(14.0, res.m10MidpointHour!!, 1e-9)   // 14:00
        assertEquals(0.2, res.l5MeanMet!!, 1e-9)
        assertEquals(23.5, res.l5OnsetHour!!, 1e-9)       // 23:30 (wraps across midnight!)
        assertEquals(2.0, res.l5MidpointHour!!, 1e-9)     // 02:00

        // RA = (3.8 - 0.2) / (3.8 + 0.2) = 3.6 / 4.0 = 0.90 ("strong")
        assertEquals(0.90, res.relativeAmplitude!!, 1e-9)
        assertEquals("strong", res.amplitudeLabel)
    }

    @Test
    fun npcraHandlesAllZeroFlatPositiveAndIsolatedNaN() {
        val base = LocalDate.of(2026, 4, 1)

        // All zeros -> denom == 0 -> RA is null, safely gated NeedsData
        val zeros = List(96) { 0.0 }
        val zeroRes = computeNpcraAmplitude(
            Summary(activityProfile = RhythmTestFixtures.repeatedActivityProfiles(base, 3) { zeros })
        )
        assertNull(zeroRes.relativeAmplitude)
        assertTrue(zeroRes.state is CardState.NeedsData)

        // Flat constant positive -> M10 == L5 -> RA == 0.0 ("blunted")
        val flat = List(96) { 1.5 }
        val flatRes = computeNpcraAmplitude(
            Summary(activityProfile = RhythmTestFixtures.repeatedActivityProfiles(base, 3) { flat })
        )
        assertEquals(CardState.Ready, flatRes.state)
        assertEquals(0.0, flatRes.relativeAmplitude!!, 1e-9)
        assertEquals("blunted", flatRes.amplitudeLabel)

        // Single NaN in one 15-min slot is repaired cleanly using its clock hour's valid slots
        val withNaN = MutableList(96) { if (it in 36..75) 3.0 else 1.0 }
        withNaN[40] = Double.NaN
        val nanRes = computeNpcraAmplitude(
            Summary(activityProfile = RhythmTestFixtures.repeatedActivityProfiles(base, 3) { withNaN })
        )
        assertEquals(CardState.Ready, nanRes.state)
        assertEquals(3.0, nanRes.m10MeanMet!!, 1e-9)
        assertEquals(1.0, nanRes.l5MeanMet!!, 1e-9)
        assertEquals(0.5, nanRes.relativeAmplitude!!, 1e-9)
    }

    // ── 9. Interdaily Stability (IS) & Intradaily Variability (IV) (Van Someren 1999) ────────

    @Test
    fun stabilityFragmentationGatesAtThreeDaysAndClassifiesSmoothVsFragmented() {
        val base = LocalDate.of(2026, 4, 1)
        val smooth = RhythmTestFixtures.cosineProfile96(2.0, 1.2, 14.0)

        // 2 days -> IS is null, card stays gated
        val twoDays = computeStabilityFragmentation(
            Summary(activityProfile = RhythmTestFixtures.repeatedActivityProfiles(base, 2) { smooth })
        )
        assertTrue(twoDays.state is CardState.NeedsData)
        assertNull(twoDays.interdailyStability)

        // 3 identical smooth cosine days -> IS == 1.0 ("high"), IV low ("smooth")
        val threeSmooth = computeStabilityFragmentation(
            Summary(activityProfile = RhythmTestFixtures.repeatedActivityProfiles(base, 3) { smooth })
        )
        assertEquals(CardState.Ready, threeSmooth.state)
        assertEquals(1.0, threeSmooth.interdailyStability!!, 1e-9)
        assertEquals("high", threeSmooth.stabilityLabel)
        assertTrue(threeSmooth.intradailyVariability!! < 0.20)
        assertEquals("smooth", threeSmooth.fragmentationLabel)
        assertEquals(4, threeSmooth.blockTransitions.size)
        assertEquals(100.0, threeSmooth.blockTransitions.sumOf { it.sharePct }, 1e-6)

        // Jagged hour-by-hour alternating activity (1.0, 4.0, 1.0, 4.0...) -> extreme IV (> 1.5, "fragmented")
        val jaggedHourly = List(24) { h -> if (h % 2 == 0) 1.0 else 4.0 }
        val jagged96 = RhythmTestFixtures.profile96FromHourly(jaggedHourly)
        val fragRes = computeStabilityFragmentation(
            Summary(activityProfile = RhythmTestFixtures.repeatedActivityProfiles(base, 3) { jagged96 })
        )
        assertEquals(CardState.Ready, fragRes.state)
        assertTrue("Expected IV > 1.5 on alternating signal, got ${fragRes.intradailyVariability}", fragRes.intradailyVariability!! > 1.5)
        assertEquals("fragmented", fragRes.fragmentationLabel)
    }

    @Test
    fun stabilityFragmentationIdentifiesHighestTransitionBlock() {
        val base = LocalDate.of(2026, 4, 1)
        // Flat overnight/morning/evening (1.0), sharp swings only in Afternoon (hours 12..17)
        val afternoonSpikes = List(24) { h ->
            when (h) {
                12, 14, 16 -> 5.0
                else -> 1.0
            }
        }
        val res = computeStabilityFragmentation(
            Summary(
                activityProfile = RhythmTestFixtures.repeatedActivityProfiles(base, 3) {
                    RhythmTestFixtures.profile96FromHourly(afternoonSpikes)
                }
            )
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals("Afternoon", res.highestSwitchBlock)
    }

    // ── 10. Daily Peak Activity Timing & Phase Drift (Batschelet 1981) ───────────────────────

    @Test
    fun dailyPeakDriftGatesAtFourDaysAndDetectsLockedSchedule() {
        val base = LocalDate.of(2026, 4, 1)
        val p15 = RhythmTestFixtures.cosineProfile96(2.0, 1.2, 15.0)

        val threeDays = computeDailyPeakDrift(
            Summary(activityProfile = RhythmTestFixtures.repeatedActivityProfiles(base, 3) { p15 })
        )
        assertEquals(3, (threeDays.state as CardState.NeedsData).have)

        val fourDays = computeDailyPeakDrift(
            Summary(activityProfile = RhythmTestFixtures.repeatedActivityProfiles(base, 4) { p15 })
        )
        assertEquals(CardState.Ready, fourDays.state)
        assertEquals(15.0, fourDays.circularMeanHour!!, 1e-6)
        assertEquals(1.0, fourDays.resultantR!!, 1e-9)
        assertEquals(0.0, fourDays.circularSdHours!!, 1e-9)
        assertEquals(0.0, fourDays.medianDailyShiftMin!!, 1e-9)
        assertEquals("locked", fourDays.stabilityLabel)
        assertNull(fourDays.recentDriftMin) // needs >= 7 days
    }

    @Test
    fun dailyPeakDriftWrapsAcrossMidnightAndDetectsRecentLateDrift() {
        val base = LocalDate.of(2026, 4, 1)

        // Alternating 23:30 and 00:30 peaks -> circular mean is 00:00 (NOT 12:00!), daily shift = 60 min
        val crossMap = RhythmTestFixtures.repeatedActivityProfiles(base, 4) { idx ->
            val peak = if (idx % 2 == 0) 23.5 else 0.5
            RhythmTestFixtures.cosineProfile96(2.0, 1.0, peak)
        }
        val crossRes = computeDailyPeakDrift(Summary(activityProfile = crossMap))
        assertEquals(CardState.Ready, crossRes.state)
        assertEquals(0.0, crossRes.circularMeanHour!!, 1e-6)
        assertEquals(60.0, crossRes.medianDailyShiftMin!!, 1e-4)
        assertTrue(crossRes.circularSdHours!! < 1.0)
        assertEquals("locked", crossRes.stabilityLabel)

        // 8 days: first 5 days peak at 14:00, latest 3 days shift later to 16:00 -> recentDriftMin = +120 min
        val driftMap = RhythmTestFixtures.repeatedActivityProfiles(base, 8) { idx ->
            val peak = if (idx < 5) 14.0 else 16.0
            RhythmTestFixtures.cosineProfile96(2.0, 1.0, peak)
        }
        val driftRes = computeDailyPeakDrift(Summary(activityProfile = driftMap))
        assertEquals(CardState.Ready, driftRes.state)
        assertEquals(120.0, driftRes.recentDriftMin!!, 1e-4)
    }

    @Test
    fun dailyPeakDriftHandlesOppositePhaseAndFlatDaysSafely() {
        val base = LocalDate.of(2026, 4, 1)
        // Exactly opposing daily peaks (06:00 and 18:00) -> resultant vector R == 0 -> meanHour null -> NeedsData
        val oppMap = RhythmTestFixtures.repeatedActivityProfiles(base, 4) { idx ->
            RhythmTestFixtures.cosineProfile96(2.0, 1.0, if (idx % 2 == 0) 6.0 else 18.0)
        }
        val oppRes = computeDailyPeakDrift(Summary(activityProfile = oppMap))
        assertNull(oppRes.circularMeanHour)
        assertTrue(oppRes.state is CardState.NeedsData)

        // Flat days are skipped cleanly (zero amplitude -> undefined acrophase)
        val flatMap = RhythmTestFixtures.repeatedActivityProfiles(base, 5) { List(96) { 1.0 } }
        val flatRes = computeDailyPeakDrift(Summary(activityProfile = flatMap))
        assertEquals(0, flatRes.daysCount)
        assertTrue(flatRes.state is CardState.NeedsData)
    }

    // ── 11. Chronotype Estimate MSFsc (Roenneberg 2004 / 2012 MCTQ) ──────────────────────────

    @Test
    fun chronotypeMctqGatesSeparatelyOnWeekdaysAndWeekends() {
        // 2026-04-06 is Monday
        val sunApr5 = LocalDate.of(2026, 4, 5) // onset Sun Apr 5 -> wakes Mon Apr 6 (weekday)
        assertEquals(DayOfWeek.MONDAY, sunApr5.plusDays(1).dayOfWeek)

        // 2 weekday nights only -> gated on weekday night (2/3)
        val twoWk = listOf(
            RhythmTestFixtures.night(sunApr5, "23:00", "07:00", 8.0),
            RhythmTestFixtures.night(sunApr5.plusDays(1), "23:00", "07:00", 8.0),
        )
        val resWk = computeChronotypeMctq(Summary(nights = twoWk))
        val needWk = resWk.state as CardState.NeedsData
        assertEquals(2, needWk.have)
        assertEquals(CHRONOTYPE_MIN_WEEKDAY_NIGHTS, needWk.need)
        assertEquals("weekday night", needWk.what)

        // 3 weekday nights + 1 weekend night -> gated on weekend night (1/2)
        val threeWkOneWe = twoWk + listOf(
            RhythmTestFixtures.night(sunApr5.plusDays(2), "23:00", "07:00", 8.0), // wakes Wed
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 11), "00:00", "08:00", 8.0), // wakes Sat Apr 11
        )
        val resWe = computeChronotypeMctq(Summary(nights = threeWkOneWe))
        val needWe = resWe.state as CardState.NeedsData
        assertEquals(1, needWe.have)
        assertEquals(CHRONOTYPE_MIN_WEEKEND_NIGHTS, needWe.need)
        assertEquals("weekend night", needWe.what)
    }

    @Test
    fun chronotypeMctqAppliesExactSleepDebtCorrectionWhenFreeDaysLonger() {
        // Hand-checked Roenneberg (2012) MCTQ calculation:
        // Workdays (3 nights waking Mon/Tue/Wed): 23:00 -> 06:00 (SDw = 7.0h, MSW = 02:30)
        // Free days (2 nights waking Sat/Sun):    00:00 -> 09:00 (SDf = 9.0h, MSF = 04:30)
        // SDweek = (5 * 7.0 + 2 * 9.0) / 7.0 = 53/7 = 7.57142857h
        // Since SDf > SDw: correction = (9.0 - 53/7) / 2 = 5/7 h = 42.85714286 min
        // MSFsc = 4.5 - 5/7 = 3.78571429h (03:47 -> Moderately early)
        val nights = listOf(
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 5), "23:00", "06:00", 7.0), // wakes Mon
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 6), "23:00", "06:00", 7.0), // wakes Tue
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 7), "23:00", "06:00", 7.0), // wakes Wed
            // Short afternoon nap (1h) on Mon must be ignored!
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 6), "14:00", "15:00", 1.0),
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 11), "00:00", "09:00", 9.0), // wakes Sat Apr 11
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 12), "00:00", "09:00", 9.0), // wakes Sun Apr 12
        )

        val res = computeChronotypeMctq(Summary(nights = nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.weekdayCount)
        assertEquals(2, res.weekendCount)
        assertEquals(7.0, res.weekdayDurationH!!, 1e-9)
        assertEquals(9.0, res.weekendDurationH!!, 1e-9)
        assertEquals(53.0 / 7.0, res.weeklyWeightedDurationH!!, 1e-9)
        assertEquals(2.5, res.mswHour!!, 1e-9)
        assertEquals(4.5, res.msfRawHour!!, 1e-9)
        assertEquals((5.0 / 7.0) * 60.0, res.debtCorrectionMin!!, 1e-6)
        assertEquals(4.5 - 5.0 / 7.0, res.msfscHour!!, 1e-9)
        assertEquals(ChronotypeCategory.MODERATELY_EARLY, res.category)
        // Natural sleep start = MSFsc - SDweek/2 = (0 + SDweek/2) - SDweek/2 = 00:00!
        assertEquals(0.0, res.naturalSleepStartHour!!, 1e-6)
    }

    @Test
    fun chronotypeMctqSkipsCorrectionWhenFreeDaysNotLongerAndClassifiesPreMidnightEarly() {
        // Workdays: 20:00 -> 04:00 (8h); Free days: 20:00 -> 03:00 (7h, SDf <= SDw -> no correction!)
        // MSF = 23:30 (noonShifted = 11.5 < 15.0 -> EARLY, not LATE!)
        val nights = listOf(
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 5), "20:00", "04:00", 8.0), // Mon
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 6), "20:00", "04:00", 8.0), // Tue
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 7), "20:00", "04:00", 8.0), // Wed
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 10), "20:00", "03:00", 7.0), // Sat
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 11), "20:00", "03:00", 7.0), // Sun
        )
        val res = computeChronotypeMctq(Summary(nights = nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(0.0, res.debtCorrectionMin!!, 1e-9)
        assertEquals(23.5, res.msfscHour!!, 1e-9)
        assertEquals(ChronotypeCategory.EARLY, res.category)

        // Verify all 5 MCTQ category thresholds
        assertEquals(ChronotypeCategory.EARLY, classifyChronotypeNoonShifted(14.5))            // 02:30
        assertEquals(ChronotypeCategory.MODERATELY_EARLY, classifyChronotypeNoonShifted(15.5)) // 03:30
        assertEquals(ChronotypeCategory.INTERMEDIATE, classifyChronotypeNoonShifted(16.5))     // 04:30
        assertEquals(ChronotypeCategory.MODERATELY_LATE, classifyChronotypeNoonShifted(17.5))  // 05:30
        assertEquals(ChronotypeCategory.LATE, classifyChronotypeNoonShifted(18.5))             // 06:30
    }

    // ── 12. Social Jetlag (Wittmann 2006 + Jankowski 2017 SJLsc, NO SRI) ─────────────────────

    @Test
    fun socialJetlagComputesExactWittmannAndJankowskiSleepCorrectedShift() {
        // Workdays (Mon, Tue): 23:00 -> 06:00 (SDw = 7h, SOw = 23:00, MSW = 02:30)
        // Weekend (Sat):       00:00 -> 09:00 (SDf = 9h, SOf = 00:00, MSF = 04:30)
        // Wittmann SJL = |04:30 - 02:30| = 120 min (signed +120m, "large shift")
        // Jankowski SJLsc (SDf > SDw) = |SOf - SOw| = |00:00 - 23:00| = 60 min!
        val nights = listOf(
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 5), "23:00", "06:00", 7.0), // Mon
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 6), "23:00", "06:00", 7.0), // Tue
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 11), "00:00", "09:00", 9.0), // Sat
        )
        val res = computeSocialJetlagSummary(Summary(nights = nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(2, res.weekdayCount)
        assertEquals(1, res.weekendCount)
        assertEquals(2.5, res.weekdayMidpointHour!!, 1e-6)
        assertEquals(4.5, res.weekendMidpointHour!!, 1e-6)
        assertEquals(120.0, res.socialJetlagMin!!, 1e-6)
        assertEquals(120.0, res.signedShiftMin!!, 1e-6)
        assertEquals(60.0, res.sleepCorrectedJetlagMin!!, 1e-6)
        assertEquals("large shift", res.severityLabel)
    }

    @Test
    fun socialJetlagHandlesEarlierWeekendsAndShorterFreeDaysAndGates() {
        // Empty -> gated on weekday nights
        assertTrue(computeSocialJetlagSummary(Summary()).state is CardState.NeedsData)

        // Earlier & shorter weekend sleep:
        // Workdays (Mon, Tue): 00:00 -> 08:00 (SDw = 8h, SEw = 08:00, MSW = 04:00)
        // Weekend (Sat):       23:30 -> 06:30 (SDf = 7h, SEf = 06:30, MSF = 03:00)
        // Wittmann SJL = 60m, signed = -60m ("moderate shift")
        // Jankowski SJLsc (SDf < SDw) = |SEf - SEw| = |06:30 - 08:00| = 90 min
        val nights = listOf(
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 6), "00:00", "08:00", 8.0), // Mon
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 7), "00:00", "08:00", 8.0), // Tue
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 10), "23:30", "06:30", 7.0), // Sat
        )
        val res = computeSocialJetlagSummary(Summary(nights = nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(60.0, res.socialJetlagMin!!, 1e-6)
        assertEquals(-60.0, res.signedShiftMin!!, 1e-6)
        assertEquals(90.0, res.sleepCorrectedJetlagMin!!, 1e-6)
        assertEquals("moderate shift", res.severityLabel)

        // Aligned schedule (shift < 60m -> "aligned")
        val alignedNights = listOf(
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 5), "23:00", "07:00", 8.0), // Mon
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 6), "23:00", "07:00", 8.0), // Tue
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 10), "23:30", "07:30", 8.0), // Sat (+30m)
        )
        val aligned = computeSocialJetlagSummary(Summary(nights = alignedNights))
        assertEquals(30.0, aligned.socialJetlagMin!!, 1e-6)
        assertEquals(30.0, aligned.sleepCorrectedJetlagMin!!, 1e-6)
        assertEquals("aligned", aligned.severityLabel)
    }

    // ── 13. Weekly Rhythm (Mon-Sun, Inherited buildDayOfWeekRhythm) ──────────────────────────

    @Test
    fun weeklyRhythmGatesAtFourDaysOfWeekAndConvertsMilesAndSelectsPopulatedDefault() {
        val mon = LocalDate.of(2026, 4, 6)
        assertEquals(DayOfWeek.MONDAY, mon.dayOfWeek)

        // 3 days only -> gated (3/4)
        val threeDays = mapOf(
            mon to DailyStat(steps = 7000.0, distanceM = 1609.344 * 3.0),
            mon.plusDays(1) to DailyStat(steps = 8000.0, distanceM = 1609.344 * 4.0),
            mon.plusDays(2) to DailyStat(steps = 9000.0, distanceM = 1609.344 * 5.0),
        )
        val below = computeWeeklyRhythmSummary(RhythmTestFixtures.weekSummary(mon, dailyStats = threeDays))
        val need = below.state as CardState.NeedsData
        assertEquals(3, need.have)
        assertEquals(WEEKLY_RHYTHM_MIN_DAYS_OF_WEEK, need.need)

        // 4 days -> Ready, exact miles via Units.mToMiles
        val fourDays = threeDays + (mon.plusDays(5) to DailyStat(steps = 12000.0, distanceM = 1609.344 * 6.0)) // Sat
        val ready = computeWeeklyRhythmSummary(RhythmTestFixtures.weekSummary(mon, dailyStats = fourDays))
        assertEquals(CardState.Ready, ready.state)
        assertEquals(WeeklyMetricKind.STEPS, ready.defaultMetric)
        assertEquals(4, ready.populatedDaysByMetric[WeeklyMetricKind.STEPS])
        val satBucket = ready.showcase.buckets.first { it.dayOfWeek == DayOfWeek.SATURDAY }
        assertEquals(12000.0, satBucket.avgSteps!!, 1e-9)
        assertEquals(6.0, satBucket.avgDistanceMi!!, 1e-6)

        // No steps, only 4 nights with Sleep -> defaultMetric automatically picks SLEEP!
        val sleepOnlyNights = (0 until 4).map { i ->
            NightRow(ymd = mon.plusDays(i.toLong()).toString(), start = "23:00", end = "07:00", inBedH = 7.5 + i * 0.2)
        }
        val sleepOnly = computeWeeklyRhythmSummary(Summary(nights = sleepOnlyNights))
        assertEquals(CardState.Ready, sleepOnly.state)
        assertEquals(WeeklyMetricKind.SLEEP, sleepOnly.defaultMetric)
    }

    // ── 14. Weekday vs Weekend Contrast ──────────────────────────────────────────────────────

    @Test
    fun weekdayWeekendContrastComputesAllFourRowsAndOmitsMissingMetrics() {
        val mon = LocalDate.of(2026, 4, 6)

        // Empty -> gated
        assertTrue(computeWeekdayWeekendContrast(Summary()).state is CardState.NeedsData)

        // 2 weekdays (Mon/Tue) + 1 weekend day (Sat) across all 4 metrics
        val dailyStats = mapOf(
            mon to DailyStat(steps = 8000.0),
            mon.plusDays(1) to DailyStat(steps = 10000.0), // weekday avg = 9000
            mon.plusDays(5) to DailyStat(steps = 13500.0), // Sat = 13500 (+50%)
        )
        val nights = listOf(
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 5), "23:00", "07:00", 8.0, hrvMs = 50.0), // wakes Mon
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 6), "23:00", "07:00", 8.0, hrvMs = 54.0), // wakes Tue (wk avg HRV = 52)
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 11), "00:00", "09:00", 9.0, hrvMs = 62.0), // wakes Sat (HRV +10 ms, sleep +60m, mid +90m)
        )
        val full = computeWeekdayWeekendContrast(
            RhythmTestFixtures.weekSummary(mon, dailyStats = dailyStats, nights = nights)
        )
        assertEquals(CardState.Ready, full.state)
        assertEquals(4, full.rows.size)

        val midRow = full.rows.first { it.key == ContrastMetricKey.SLEEP_MIDPOINT }
        assertEquals("03:00", midRow.weekdayDisplay)
        assertEquals("04:30", midRow.weekendDisplay)
        assertEquals("+1h 30m", midRow.deltaDisplay)

        val durRow = full.rows.first { it.key == ContrastMetricKey.SLEEP_DURATION }
        assertEquals("8h 00m", durRow.weekdayDisplay)
        assertEquals("9h 00m", durRow.weekendDisplay)
        assertEquals("+1h 00m", durRow.deltaDisplay)

        val stepRow = full.rows.first { it.key == ContrastMetricKey.STEPS }
        assertEquals("9.0k", stepRow.weekdayDisplay)
        assertEquals("13.5k", stepRow.weekendDisplay)
        assertEquals("+50%", stepRow.deltaDisplay)

        val hrvRow = full.rows.first { it.key == ContrastMetricKey.HRV }
        assertEquals("52 ms", hrvRow.weekdayDisplay)
        assertEquals("62 ms", hrvRow.weekendDisplay)
        assertEquals("+10 ms", hrvRow.deltaDisplay)

        // Steps-only data -> only STEPS row emitted (no fabricated zeros for sleep/HRV)
        val stepsOnly = computeWeekdayWeekendContrast(
            RhythmTestFixtures.weekSummary(mon, dailyStats = dailyStats)
        )
        assertEquals(CardState.Ready, stepsOnly.state)
        assertEquals(1, stepsOnly.rows.size)
        assertEquals(ContrastMetricKey.STEPS, stepsOnly.rows[0].key)

        // Verify Units conversion consistency
        assertEquals(1.0, Units.mToMiles(1609.344), 1e-9)
    }
}
