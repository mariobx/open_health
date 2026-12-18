package md.thomas.openoura.cards.sleep

import md.thomas.openoura.aggregations.computeSleepChronobiology
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.sleep.SleepTestFixtures.night
import md.thomas.openoura.cards.sleep.SleepTestFixtures.summaryOf
import md.thomas.openoura.data.NightRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sqrt

class SleepTimingEngineTest {

    // ── Card 5: Bed & Wake Window (Inherited) ───────────────────────────────────────────────

    @Test
    fun bedWakeWindowGatesAtTwoNightsAndWrapsMidnight() {
        val empty = computeBedWakeWindow(summaryOf())
        assertEquals(CardState.NeedsData("nights with bed and wake times", 0, 2), empty.state)

        val one = computeBedWakeWindow(summaryOf(listOf(night("2026-04-01", "23:30", "07:00", 7.5))))
        assertEquals(CardState.NeedsData("nights with bed and wake times", 1, 2), one.state)

        val two = computeBedWakeWindow(
            summaryOf(
                listOf(
                    night("2026-04-01", "23:30", "07:00", 7.5),
                    night("2026-04-02", "00:30", "08:00", 7.5),
                )
            )
        )
        assertEquals(CardState.Ready, two.state)
        // Cross-midnight median of 23:30 (23.5) and 00:30 (24.5) is 00:00
        assertEquals("00:00", two.medianBedLabel)
        assertEquals("07:30", two.medianWakeLabel)
        assertEquals(7.5, two.avgInBedHours!!, 1e-9)
    }

    // ── Card 6: Schedule Consistency (Circular Mean & Circular SD) ──────────────────────────

    @Test
    fun circularClockStatsHandlesCrossMidnightExactly() {
        // 23:30 (-7.5 deg) and 00:30 (+7.5 deg) -> circular mean = 00:00 (0.0h)
        val stats = computeCircularClockStats(listOf(23.5, 0.5))!!
        assertEquals(0.0, stats.meanHour!!, 1e-9)
        val expectedR = cos(PI / 24.0)
        assertEquals(expectedR, stats.resultantR, 1e-9)
        val expectedSdMin = sqrt(-2.0 * ln(expectedR)) * (1440.0 / (2.0 * PI))
        assertEquals(expectedSdMin, stats.circularSdMin!!, 1e-6)
        // Close to 30 min linear distance from midnight
        assertEquals(30.04, stats.circularSdMin!!, 0.1)
    }

    @Test
    fun circularClockStatsIdenticalTimesGiveZeroSdAndAntipodalGivesNull() {
        val identical = computeCircularClockStats(listOf(23.25, 23.25, 23.25, 23.25))!!
        assertEquals(23.25, identical.meanHour!!, 1e-9)
        assertEquals(1.0, identical.resultantR, 1e-9)
        assertEquals(0.0, identical.circularSdMin!!, 1e-9)

        // Exactly opposite clock times (00:00 and 12:00) -> R == 0 -> undefined mean/SD
        val antipodal = computeCircularClockStats(listOf(0.0, 12.0))!!
        assertEquals(0.0, antipodal.resultantR, 1e-9)
        assertNull(antipodal.meanHour)
        assertNull(antipodal.circularSdMin)
    }

    @Test
    fun circularClockStatsFiltersNonFiniteAndEmpty() {
        assertNull(computeCircularClockStats(emptyList()))
        assertNull(computeCircularClockStats(listOf(Double.NaN, Double.POSITIVE_INFINITY)))
        val single = computeCircularClockStats(listOf(Double.NaN, 7.5))!!
        assertEquals(1, single.sampleCount)
        assertEquals(7.5, single.meanHour!!, 1e-9)
        assertEquals(0.0, single.circularSdMin!!, 1e-9)
    }

    @Test
    fun scheduleConsistencyGatesAtFiveAndComputesSequentialShifts() {
        val four = (1..4).map { d -> night("2026-04-0$d", "23:00", "07:00", 8.0) }
        val below = computeScheduleConsistency(summaryOf(four))
        assertEquals(CardState.NeedsData("nights with bed and wake times", 4, 5), below.state)

        // 5 consecutive nights alternating 23:30 / 00:30 bed (60m consecutive shift) and 07:00 / 07:30 wake (30m shift)
        val five = listOf(
            night("2026-04-01", "23:30", "07:00", 7.5),
            night("2026-04-02", "00:30", "07:30", 7.0),
            night("2026-04-03", "23:30", "07:00", 7.5),
            night("2026-04-04", "00:30", "07:30", 7.0),
            night("2026-04-05", "23:30", "07:00", 7.5),
        )
        val res = computeScheduleConsistency(summaryOf(five))
        assertEquals(CardState.Ready, res.state)
        assertEquals(5, res.nightCount)
        assertEquals(4, res.consecutivePairs)
        assertEquals(60.0, res.bedDayToDayShiftMin!!, 1e-6)
        assertEquals(30.0, res.wakeDayToDayShiftMin!!, 1e-6)
        assertEquals("tight", res.rating) // avg circular SD ~ (30 + 15) / 2 = 22.5m <= 30m
    }

    @Test
    fun scheduleConsistencyDetectsVariableScheduleAndSkipsGappedShiftPairs() {
        val nights = listOf(
            night("2026-04-01", "21:30", "05:30", 8.0),
            night("2026-04-03", "01:30", "09:30", 8.0), // gap of 2 days -> not consecutive
            night("2026-04-05", "22:00", "06:00", 8.0),
            night("2026-04-07", "02:00", "10:00", 8.0),
            night("2026-04-09", "23:00", "07:00", 8.0),
        )
        val res = computeScheduleConsistency(summaryOf(nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(0, res.consecutivePairs)
        assertNull(res.bedDayToDayShiftMin)
        assertTrue(res.combinedSdMin!! > 60.0)
        assertEquals("variable", res.rating)
    }

    // ── Card 7: Sleep Regularity Index (Phillips 2017 — SRI ONLY) ───────────────────────────

    @Test
    fun sleepRegularityEmptyAndBelowGate() {
        val empty = computeSleepRegularityCard(summaryOf())
        assertEquals(CardState.NeedsData("nights with sleep times", 0, 3), empty.state)
        assertNull(empty.sriScore)

        val two = computeSleepRegularityCard(
            summaryOf(
                listOf(
                    night("2026-04-01", "23:00", "07:00", 8.0),
                    night("2026-04-02", "23:00", "07:00", 8.0),
                )
            )
        )
        assertEquals(CardState.NeedsData("nights with sleep times", 2, 3), two.state)
    }

    @Test
    fun sleepRegularityNonConsecutiveDaysWaitForConsecutivePair() {
        // 3 nights with 2-day gaps -> 0 consecutive day pairs -> NeedsData("consecutive sleep days", 0, 2)
        val gapped = listOf(
            night("2026-04-01", "23:00", "07:00", 8.0),
            night("2026-04-03", "23:00", "07:00", 8.0),
            night("2026-04-05", "23:00", "07:00", 8.0),
        )
        val res = computeSleepRegularityCard(summaryOf(gapped))
        assertEquals(CardState.NeedsData("consecutive sleep days", 0, 2), res.state)
        assertNull(res.sriScore)
        assertEquals(0, res.consecutivePairs)
    }

    @Test
    fun sleepRegularityIdenticalScheduleGives100AndMatchesCanonicalChronobiology() {
        val nights = (1..6).map { d -> night("2026-04-0$d", "23:00", "07:00", 8.0) }
        val summary = summaryOf(nights)
        val res = computeSleepRegularityCard(summary)
        val canonical = computeSleepChronobiology(summary)

        assertEquals(CardState.Ready, res.state)
        assertEquals(100.0, res.sriScore!!, 1e-9)
        assertEquals(canonical.sriScore!!, res.sriScore!!, 1e-9)
        assertEquals("highly regular", res.sriState)
        assertEquals(5, res.consecutivePairs)
        assertEquals(5, res.dailyPairs.size)
        assertTrue(res.dailyPairs.all { it.sriScore == 100.0 })
    }

    @Test
    fun sleepRegularityShiftedScheduleDailyPairsAverageEqualsCanonicalSri() {
        val nights = listOf(
            night("2026-04-01", "23:00", "07:00", 8.0),
            night("2026-04-02", "00:00", "08:00", 8.0), // shifted +1h -> 4 mismatched slots / 48 -> 200*(44/48)-100 = 83.333
            night("2026-04-03", "23:30", "07:30", 8.0), // shifted -0.5h -> 2 mismatched slots / 48 -> 200*(46/48)-100 = 91.667
            night("2026-04-04", "01:00", "09:00", 8.0), // shifted +1.5h -> 6 mismatched slots / 48 -> 200*(42/48)-100 = 75.0
        )
        val summary = summaryOf(nights)
        val res = computeSleepRegularityCard(summary)
        val canonical = computeSleepChronobiology(summary)

        assertEquals(CardState.Ready, res.state)
        assertNotNull(res.sriScore)
        assertEquals(canonical.sriScore!!, res.sriScore!!, 1e-9)
        assertEquals(3, res.dailyPairs.size)
        val meanOfPairs = res.dailyPairs.map { it.sriScore }.average()
        assertEquals(res.sriScore!!, meanOfPairs, 1e-9)
    }

    @Test
    fun sleepRegularityIgnoresMalformedNightsCleanly() {
        val nights = listOf(
            night("2026-04-01", "23:00", "07:00", 8.0),
            night("2026-04-02", "23:00", "07:00", 8.0),
            night("2026-04-03", "23:00", "07:00", 8.0),
            NightRow(ymd = "bad-date", start = "99:99", end = "07:00", inBedH = 8.0),
        )
        val res = computeSleepRegularityCard(summaryOf(nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(100.0, res.sriScore!!, 1e-9)
    }

    @Test
    fun scheduleConsistencySortsUnsortedNightsAndIgnoresBadClockStrings() {
        val unsorted = listOf(
            night("2026-04-05", "23:10", "07:10", 8.0),
            night("2026-04-01", "23:00", "07:00", 8.0),
            night("2026-04-03", "23:00", "07:00", 8.0),
            night("2026-04-02", "23:10", "07:10", 8.0),
            night("2026-04-04", "23:00", "07:00", 8.0),
            NightRow(ymd = "2026-04-06", start = "25:00", end = "07:00", inBedH = 8.0),
        )
        val res = computeScheduleConsistency(summaryOf(unsorted))
        assertEquals(CardState.Ready, res.state)
        assertEquals(5, res.nightCount)
        assertEquals(4, res.consecutivePairs)
        // Shifts: (1->2: 10m), (2->3: 10m), (3->4: 0m), (4->5: 10m) => mean = 7.5m
        assertEquals(7.5, res.bedDayToDayShiftMin!!, 1e-6)
        assertEquals(7.5, res.wakeDayToDayShiftMin!!, 1e-6)
        assertEquals("tight", res.rating)
    }
}
