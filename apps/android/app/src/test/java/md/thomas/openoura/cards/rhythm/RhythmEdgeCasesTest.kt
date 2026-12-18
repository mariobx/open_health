package md.thomas.openoura.cards.rhythm

import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.rhythm.RhythmTestFixtures.HrBinSpec
import md.thomas.openoura.cards.rhythm.RhythmTestFixtures.UTC
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.cos

/**
 * Edge-case, boundary, NaN/negative filtering, timezone, and partial-data JUnit 4 tests
 * across all 14 Rhythm domain engines.
 */
class RhythmEdgeCasesTest {

    @Test
    fun hrClockFiltersMalformedJsonErrorPayloadAndInvalidBpm() {
        assertTrue(computeHrClockSummary("{not valid json").state is CardState.NeedsData)
        assertTrue(computeHrClockSummary("""{"error":"db locked"}""").state is CardState.NeedsData)

        val raw = RhythmTestFixtures.hourlyHrJson(
            listOf(
                HrBinSpec("2026-04-01", 8, -10.0, min = -20.0, max = -5.0), // invalid negative
                HrBinSpec("2026-04-01", 9, 0.0, min = 0.0, max = 0.0),       // invalid zero
                HrBinSpec("2026-04-01", 25, 70.0),                           // invalid hour > 23
                HrBinSpec("2026-04-01", 10, 62.0),
                HrBinSpec("2026-04-01", 11, 68.0),
                HrBinSpec("2026-04-01", 12, 74.0),
            )
        )
        val res = computeHrClockSummary(raw)
        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.populatedHours)
        assertEquals(12, res.peakHour)
        assertEquals(10, res.lowestHour)
        assertEquals(12.0, res.diurnalSwingBpm!!, 1e-9)
    }

    @Test
    fun activityClockFiltersNegativeAndNaNMetWithoutFabricatingZeros() {
        val base = LocalDate.of(2026, 4, 1)
        val dirty = MutableList(96) { 1.5 }
        // Corrupt all 4 buckets of hour 0 with NaN/negative -> hour 0 must stay null (not 0.0)
        dirty[0] = Double.NaN
        dirty[1] = -2.0
        dirty[2] = Double.NEGATIVE_INFINITY
        dirty[3] = Double.POSITIVE_INFINITY
        // Put genuine peak at hour 18
        for (i in 72..75) dirty[i] = 4.2

        val res = computeActivityClockSummary(
            Summary(activityProfile = RhythmTestFixtures.repeatedActivityProfiles(base, 2) { dirty })
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals(23, res.populatedHours)
        assertNull(res.showcase.circadianHours[0].medianMet)
        assertEquals(18, res.peakHour)
        assertEquals(4.2, res.peakMedianMet!!, 1e-9)
    }

    @Test
    fun tempClockLeavesEveningRiseNullWhenOnlyDaytimeHoursExist() {
        val dayOnly = listOf(
            RhythmTestFixtures.utcUnix(2026, 4, 1, 9) to 32.0,
            RhythmTestFixtures.utcUnix(2026, 4, 1, 11) to 32.5,
            RhythmTestFixtures.utcUnix(2026, 4, 1, 13) to 33.0,
            RhythmTestFixtures.utcUnix(2026, 4, 1, 15) to 33.5,
        )
        val res = computeCircadianTempProfile(dayOnly, UTC)
        assertEquals(CardState.Ready, res.state)
        assertNull(res.eveningRiseF)
        assertEquals(15, res.peakHour)
        assertEquals(9, res.troughHour)
        assertEquals(Units.deltaCToF(1.5), res.diurnalRangeF!!, 1e-9)
    }

    @Test
    fun tempClockSingleSamplePerHourHasDegenerateQuartilesWithoutCrash() {
        val singlePerHour = listOf(
            RhythmTestFixtures.utcUnix(2026, 4, 1, 1) to 35.0,
            RhythmTestFixtures.utcUnix(2026, 4, 1, 2) to 35.0,
            RhythmTestFixtures.utcUnix(2026, 4, 1, 3) to 35.0,
            RhythmTestFixtures.utcUnix(2026, 4, 1, 4) to 35.0,
        )
        val res = computeCircadianTempProfile(singlePerHour, UTC)
        assertEquals(CardState.Ready, res.state)
        assertEquals(0.0, res.diurnalRangeF!!, 1e-9)
        val b1 = res.buckets[1]
        assertEquals(Units.cToF(35.0), b1.medianF!!, 1e-9)
        assertEquals(b1.medianF, b1.p25F)
        assertEquals(b1.medianF, b1.p75F)
    }

    @Test
    fun activityCosinorSkipsIncompleteDaysAndHandlesConstantProfile() {
        val base = LocalDate.of(2026, 4, 1)
        val incomplete = List(12) { 2.0 } // < 24 bins -> ignored
        val flat = List(96) { 2.0 }

        val onlyIncomplete = computeActivityCosinorCard(
            Summary(activityProfile = mapOf("2026-04-01" to incomplete, "2026-04-02" to incomplete))
        )
        assertEquals(0, onlyIncomplete.daysCount)
        assertTrue(onlyIncomplete.state is CardState.NeedsData)

        val flatTwoDays = computeActivityCosinorCard(
            Summary(activityProfile = RhythmTestFixtures.repeatedActivityProfiles(base, 2) { flat })
        )
        assertEquals(CardState.Ready, flatTwoDays.state)
        assertEquals(0.0, flatTwoDays.fit!!.amplitude, 1e-9)
        assertNull(flatTwoDays.fit!!.rSquared)
    }

    @Test
    fun hrCosinorHandlesConstantBpmAndCrossMidnightCardiacActivityLag() {
        // Constant 65 bpm across 24 hours -> amplitude 0, rSquared null, lag null
        val flatBins = (0 until 24).map { h -> HrBinSpec("2026-04-01", h, 65.0) }
        val actProfile = RhythmTestFixtures.cosineProfile96(2.0, 1.0, 23.0) // peak 23:00
        val flatRes = computeHrCosinor(
            RhythmTestFixtures.hourlyHrJson(flatBins),
            Summary(activityProfile = mapOf("2026-04-01" to actProfile)),
        )
        assertEquals(CardState.Ready, flatRes.state)
        assertEquals(0.0, flatRes.fit!!.amplitude, 1e-9)
        assertNull(flatRes.fit!!.rSquared)
        assertNull(flatRes.cardiacVsActivityLagMin)

        // HR peaks at 01:00 vs Activity at 23:00 -> signed circular lag = +120 min (2 hours later across midnight)
        val crossBins = (0 until 24).map { h ->
            HrBinSpec("2026-04-01", h, 68.0 + 10.0 * cos(2.0 * PI * (h - 1.0) / 24.0))
        }
        val crossRes = computeHrCosinor(
            RhythmTestFixtures.hourlyHrJson(crossBins),
            Summary(activityProfile = mapOf("2026-04-01" to actProfile)),
        )
        assertEquals(CardState.Ready, crossRes.state)
        assertEquals(1.0, crossRes.acrophaseHour!!, 1e-6)
        assertEquals(13.0, crossRes.nadirHour!!, 1e-6)
        assertEquals(120.0, crossRes.cardiacVsActivityLagMin!!, 1e-4)
    }

    @Test
    fun biphasicHarmonicClassifiesMildDipCorrectly() {
        val base = LocalDate.of(2026, 4, 1)
        // Moderate 12h harmonic (amp12/amp24 = 0.30, below 0.35 biphasic threshold, >= 0.25 mild dip)
        val mildProfile = RhythmTestFixtures.harmonicProfile96(
            mesor = 2.0,
            amp24 = 1.0,
            acro24 = 14.0,
            amp12 = 0.30,
            acro12 = 10.0,
        )
        val res = computeBiphasicHarmonic(
            Summary(activityProfile = RhythmTestFixtures.repeatedActivityProfiles(base, 3) { mildProfile })
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals(0.30, res.harmonicRatio!!, 1e-9)
        assertEquals("mild dip", res.patternLabel)
    }

    @Test
    fun phaseAlignmentDetectsEarlyPeakAndComputesL5OffsetAcrossMidnight() {
        val mon = LocalDate.of(2026, 4, 6)
        // Sleep 23:00 -> 07:00 (midpoint 03:00)
        val nights = (0 until 3).map { i ->
            RhythmTestFixtures.night(mon.plusDays(i.toLong()), "23:00", "07:00", 8.0)
        }
        // Activity peaks early at 11:00 -> forward angle 03:00 -> 11:00 = 8.0h (< 9.5h -> "early peak")
        // L5 trough centered around 23:00 -> signed offset from 03:00 = -4h = -240 min
        val earlyProfile = RhythmTestFixtures.cosineProfile96(2.0, 1.2, 11.0)
        val res = computePhaseAlignment(
            Summary(
                nights = nights,
                activityProfile = RhythmTestFixtures.repeatedActivityProfiles(mon, 3) { earlyProfile },
            ),
            null,
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals(8.0, res.sleepToActivityAngleH!!, 1e-6)
        assertEquals("early peak", res.alignmentLabel)
        assertNull(res.hrNadirHour)
        assertTrue(res.l5VsSleepOffsetMin!! < -180.0)
    }

    @Test
    fun npcraAccepts24HourlyProfilesAndRejectsDayWithMissingHour() {
        val base = LocalDate.of(2026, 4, 1)
        val hourly24 = List(24) { h ->
            when (h) {
                in 1..5 -> 0.5   // L5 = 0.5, onset 01:00
                in 10..19 -> 4.5 // M10 = 4.5, onset 10:00
                else -> 2.0
            }
        }
        val missingHour96 = MutableList(96) { 2.0 }.apply {
            for (i in 0..3) this[i] = Double.NaN // entire hour 0 missing -> rejected!
        }

        val profiles = mapOf(
            base.toString() to hourly24,
            base.plusDays(1).toString() to hourly24,
            base.plusDays(2).toString() to hourly24,
            base.plusDays(3).toString() to missingHour96, // rejected
        )
        val res = computeNpcraAmplitude(Summary(activityProfile = profiles))
        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.daysCount) // bad day rejected
        assertEquals(4.5, res.m10MeanMet!!, 1e-9)
        assertEquals(0.5, res.l5MeanMet!!, 1e-9)
        assertEquals(0.80, res.relativeAmplitude!!, 1e-9)
        assertEquals(10.0, res.m10OnsetHour!!, 1e-9)
        assertEquals(1.0, res.l5OnsetHour!!, 1e-9)
    }

    @Test
    fun stabilityFragmentationGuardsFlatZeroVarianceDays() {
        val base = LocalDate.of(2026, 4, 1)
        val flat = List(96) { 1.2 }
        val res = computeStabilityFragmentation(
            Summary(activityProfile = RhythmTestFixtures.repeatedActivityProfiles(base, 4) { flat })
        )
        assertNull(res.interdailyStability)
        assertNull(res.intradailyVariability)
        assertTrue(res.state is CardState.NeedsData)
    }

    @Test
    fun dailyPeakDriftHandlesNonContiguousCalendarGapsCleanly() {
        val base = LocalDate.of(2026, 4, 1)
        // Non-contiguous dates (every 3rd day) alternating 14:00 and 15:00 -> fallback adjacent shift = 60 min
        val sparse = mapOf(
            base.toString() to RhythmTestFixtures.cosineProfile96(2.0, 1.0, 14.0),
            base.plusDays(3).toString() to RhythmTestFixtures.cosineProfile96(2.0, 1.0, 15.0),
            base.plusDays(6).toString() to RhythmTestFixtures.cosineProfile96(2.0, 1.0, 14.0),
            base.plusDays(9).toString() to RhythmTestFixtures.cosineProfile96(2.0, 1.0, 15.0),
        )
        val res = computeDailyPeakDrift(Summary(activityProfile = sparse))
        assertEquals(CardState.Ready, res.state)
        assertEquals(14.5, res.circularMeanHour!!, 1e-4)
        assertEquals(60.0, res.medianDailyShiftMin!!, 1e-4)
    }

    @Test
    fun chronotypeMctqPicksLongestSleepWhenMultipleEpisodesWakeSameDay() {
        // Two episodes waking on Sat Apr 11: a 4h late sleep (04:00->08:00) and an 8h primary sleep (00:00->08:00).
        // Longest (8h, mid 04:00) must win!
        val nights = listOf(
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 5), "23:00", "07:00", 8.0), // Mon
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 6), "23:00", "07:00", 8.0), // Tue
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 7), "23:00", "07:00", 8.0), // Wed
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 11), "04:00", "08:00", 4.0), // shorter Sat
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 11), "00:00", "08:00", 8.0), // longer Sat (wins)
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 12), "00:00", "08:00", 8.0), // Sun
        )
        val res = computeChronotypeMctq(Summary(nights = nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(4.0, res.msfscHour!!, 1e-9)
        assertEquals(ChronotypeCategory.INTERMEDIATE, res.category)
    }

    @Test
    fun socialJetlagGatesSeparatelyOnWeekdaysAndWeekends() {
        val oneWkTwoWe = listOf(
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 5), "23:00", "07:00", 8.0), // Mon
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 11), "00:00", "08:00", 8.0), // Sat
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 12), "00:00", "08:00", 8.0), // Sun
        )
        val needWk = computeSocialJetlagSummary(Summary(nights = oneWkTwoWe)).state as CardState.NeedsData
        assertEquals(1, needWk.have)
        assertEquals(SJL_MIN_WEEKDAYS, needWk.need)
        assertEquals("weekday night", needWk.what)

        val twoWkNoWe = listOf(
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 5), "23:00", "07:00", 8.0), // Mon
            RhythmTestFixtures.night(LocalDate.of(2026, 4, 6), "23:00", "07:00", 8.0), // Tue
        )
        val needWe = computeSocialJetlagSummary(Summary(nights = twoWkNoWe)).state as CardState.NeedsData
        assertEquals(0, needWe.have)
        assertEquals(SJL_MIN_WEEKENDS, needWe.need)
        assertEquals("weekend night", needWe.what)
    }

    @Test
    fun weeklyRhythmIgnoresInvalidDatesAndNegativeValues() {
        val summary = Summary(
            activityDaily = mapOf(
                "2026-02-30" to DailyStat(steps = 10_000.0), // invalid calendar date
                "not-a-date" to DailyStat(steps = 9_000.0),
                "2026-04-06" to DailyStat(steps = -500.0),   // negative steps ignored
                "2026-04-07" to DailyStat(steps = Double.NaN),
                "2026-04-08" to DailyStat(steps = 8_000.0),
            )
        )
        val res = computeWeeklyRhythmSummary(summary)
        val need = res.state as CardState.NeedsData
        assertEquals(1, need.have)
        assertEquals(WEEKLY_RHYTHM_MIN_DAYS_OF_WEEK, need.need)
    }

    @Test
    fun weekdayWeekendContrastGatesAndSupportsNightsWithoutClockStrings() {
        // 3 weekdays, 0 weekends -> gated on weekend day
        val mon = LocalDate.of(2026, 4, 6)
        val wkOnly = computeWeekdayWeekendContrast(
            Summary(
                activityDaily = mapOf(
                    mon.toString() to DailyStat(steps = 8000.0),
                    mon.plusDays(1).toString() to DailyStat(steps = 8500.0),
                    mon.plusDays(2).toString() to DailyStat(steps = 9000.0),
                )
            )
        )
        assertEquals("weekend day with data", (wkOnly.state as CardState.NeedsData).what)

        // Nights with inBedH & hrvMs ONLY (no start/end clock strings) still produce Sleep Duration & HRV contrast!
        val nightsNoClock = listOf(
            NightRow(ymd = "2026-04-06", inBedH = 7.5, hrvMs = 50.0), // Mon
            NightRow(ymd = "2026-04-07", inBedH = 7.5, hrvMs = 50.0), // Tue
            NightRow(ymd = "2026-04-11", inBedH = 8.5, hrvMs = 60.0), // Sat
        )
        val res = computeWeekdayWeekendContrast(Summary(nights = nightsNoClock))
        assertEquals(CardState.Ready, res.state)
        assertEquals(2, res.rows.size)
        assertTrue(res.rows.any { it.key == ContrastMetricKey.SLEEP_DURATION })
        assertTrue(res.rows.any { it.key == ContrastMetricKey.HRV })
    }
}
