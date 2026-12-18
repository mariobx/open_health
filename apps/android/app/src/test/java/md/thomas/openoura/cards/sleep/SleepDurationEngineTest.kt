package md.thomas.openoura.cards.sleep

import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.sleep.SleepTestFixtures.debtSummary
import md.thomas.openoura.cards.sleep.SleepTestFixtures.nap
import md.thomas.openoura.cards.sleep.SleepTestFixtures.night
import md.thomas.openoura.cards.sleep.SleepTestFixtures.stageRun
import md.thomas.openoura.cards.sleep.SleepTestFixtures.summaryOf
import md.thomas.openoura.data.NightMetrics
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.SleepDebtDay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SleepDurationEngineTest {

    // ── Card 1: Sleep Duration vs Personal Need ─────────────────────────────────────────────

    @Test
    fun durationNeedEmptyReturnsNeedsData() {
        val res = computeSleepDurationNeed(summaryOf())
        assertEquals(CardState.NeedsData("sleep nights", 0, 3), res.state)
        assertNull(res.meanHours)
        assertEquals(0, res.days.size)
    }

    @Test
    fun durationNeedBelowAndExactlyAtGate() {
        val twoNights = listOf(
            night("2026-04-01", inBedH = 7.5),
            night("2026-04-02", inBedH = 8.0),
        )
        val below = computeSleepDurationNeed(summaryOf(twoNights))
        assertEquals(CardState.NeedsData("sleep nights", 2, 3), below.state)

        val threeNights = twoNights + night("2026-04-03", inBedH = 8.5)
        val atGate = computeSleepDurationNeed(summaryOf(threeNights))
        assertEquals(CardState.Ready, atGate.state)
        assertEquals(8.0, atGate.meanHours!!, 1e-9)
        assertEquals("in bed", atGate.basis)
        assertEquals(3, atGate.nightsMeetingFloor)
    }

    @Test
    fun durationNeedPrefersAsleepMetricsAndPersonalNeed() {
        val nights = listOf(
            night("2026-04-01", inBedH = 8.5, metrics = NightMetrics(asleepMin = 450.0)), // 7.5h
            night("2026-04-02", inBedH = 8.0, metrics = NightMetrics(asleepMin = 420.0)), // 7.0h
            night("2026-04-03", inBedH = 7.0, metrics = NightMetrics(asleepMin = 390.0)), // 6.5h
            night("2026-04-04", inBedH = 9.0, metrics = NightMetrics(asleepMin = 480.0)), // 8.0h
        )
        val res = computeSleepDurationNeed(
            summaryOf(nights, sleepDebt = debtSummary(needH = 7.5))
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals("asleep", res.basis)
        assertEquals("personal 90d", res.needSource)
        assertEquals(7.5, res.needHours, 1e-9)
        // Mean of [7.5, 7.0, 6.5, 8.0] = 7.25h -> gap = -15.0 min
        assertEquals(7.25, res.meanHours!!, 1e-9)
        assertEquals(-15.0, res.meanGapMin!!, 1e-9)
        assertEquals(3, res.nightsMeetingFloor) // >= 7.0h
        assertEquals(2, res.nightsMeetingNeed)  // >= 7.5h
    }

    @Test
    fun durationNeedSumsSameWakeDayNapAndFiltersInvalidRows() {
        val nights = listOf(
            night("2026-04-01", inBedH = 6.5),
            nap("2026-04-01", start = "14:00", end = "14:30", inBedH = 0.5), // day total = 7.0h
            night("2026-04-02", inBedH = 8.0),
            night("2026-04-03", inBedH = 9.0),
            NightRow(ymd = "2026-04-04", inBedH = Double.NaN),
            NightRow(ymd = "2026-04-05", inBedH = -2.0),
            NightRow(ymd = "2026-04-06", inBedH = 0.05), // < 10 min noise -> ignored
        )
        val res = computeSleepDurationNeed(summaryOf(nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.days.size)
        assertEquals(7.0, res.days[0].hours, 1e-9)
        assertEquals(8.0, res.meanHours!!, 1e-9)
    }

    @Test
    fun durationNeedCapsToLatest14DaysAndAdjustsForAge() {
        val anchor = LocalDate.parse("2026-04-20")
        // 16 nights: oldest 2 are 4h, latest 14 are 7.5h
        val nights = (15 downTo 0).map { back ->
            val h = if (back >= 14) 4.0 else 7.5
            night(anchor.minusDays(back.toLong()).toString(), inBedH = h)
        }
        val olderAdult = computeSleepDurationNeed(summaryOf(nights, age = 70.0))
        assertEquals(14, olderAdult.days.size)
        assertEquals(16, olderAdult.totalObservedDays)
        assertEquals(7.5, olderAdult.meanHours!!, 1e-9)
        assertEquals(7.5, olderAdult.needHours, 1e-9)
        assertEquals(7.0, olderAdult.band.recommendedLowH, 1e-9)
        assertEquals(8.0, olderAdult.band.recommendedHighH, 1e-9)
    }

    // ── Card 2: Rolling 14-Day Sleep Debt ───────────────────────────────────────────────────

    @Test
    fun sleepDebtEmptyAndBelowGate() {
        val empty = computeSleepDebtCard(summaryOf())
        assertEquals(CardState.NeedsData("staged sleep days", 0, 5), empty.state)
        assertNull(empty.debtMin)

        val invalidDebt = debtSummary(valid = false, validDays = 3, debtMin = 0.0)
        val below = computeSleepDebtCard(summaryOf(sleepDebt = invalidDebt))
        assertEquals(CardState.NeedsData("staged sleep days", 3, 5), below.state)
        assertNull(below.debtMin)
    }

    @Test
    fun sleepDebtValidComputesRecoveryAndTrendChange() {
        val days = listOf(
            SleepDebtDay("2026-04-10", 420.0, 480.0, 60.0, 90.0, 5),
            SleepDebtDay("2026-04-11", 420.0, 480.0, 60.0, 135.0, 6),
            SleepDebtDay("2026-04-12", 420.0, 480.0, 60.0, 180.0, 7),
        )
        val d = debtSummary(
            debtMin = 180.0, // 3 hours
            recentShortfallMin = 60.0,
            valid = true,
            needH = 8.0,
            validDays = 7,
            state = "low",
            days = days,
        )
        val res = computeSleepDebtCard(summaryOf(sleepDebt = d))
        assertEquals(CardState.Ready, res.state)
        assertEquals(180.0, res.debtMin!!, 1e-9)
        assertEquals("low", res.debtState)
        assertEquals(60.0, res.recentShortfallMin!!, 1e-9)
        // Kitamura 2016: 3h * 4 days/h = 12 days
        assertEquals(12, res.recoveryDaysEstimate)
        assertEquals(180.0 / 7.0, res.extraMinPerNight7d!!, 1e-9)
        assertEquals(90.0, res.debtChangeMin!!, 1e-9) // 180 - 90
    }

    @Test
    fun sleepDebtZeroHasZeroRecoveryAndFallsBackToStagedSleepDebt() {
        val anchor = LocalDate.parse("2026-04-14")
        val stagedNights = (0 until 6).map { back ->
            night(
                wakeYmd = anchor.minusDays(back.toLong()).toString(),
                inBedH = 8.0,
                stages = stageRun(1 to 960),
            )
        }
        // summary.sleepDebt is null -> falls back to summary.stagedSleepDebt()
        val res = computeSleepDebtCard(summaryOf(nights = stagedNights, sleepDebt = null))
        assertEquals(CardState.Ready, res.state)
        assertEquals(0.0, res.debtMin!!, 1e-9)
        assertEquals("none", res.debtState)
        assertEquals(0, res.recoveryDaysEstimate)
        assertEquals(0.0, res.extraMinPerNight7d!!, 1e-9)
    }

    // ── Card 3: Duration Spread & Consistency Bands ─────────────────────────────────────────

    @Test
    fun durationSpreadGatesAtFiveNights() {
        val four = (1..4).map { d -> night("2026-04-0$d", inBedH = 7.5) }
        val below = computeDurationSpread(summaryOf(four))
        assertEquals(CardState.NeedsData("sleep nights", 4, 5), below.state)

        val five = four + night("2026-04-05", inBedH = 8.0)
        val atGate = computeDurationSpread(summaryOf(five))
        assertEquals(CardState.Ready, atGate.state)
    }

    @Test
    fun durationSpreadClassifiesBandsMedianIqrAndExtremes() {
        // 5 nights: 5.5h (short), 6.5h (borderline), 7.5h (target), 8.5h (target), 9.5h (long)
        val nights = listOf(
            night("2026-04-01", inBedH = 5.5),
            night("2026-04-02", inBedH = 6.5),
            night("2026-04-03", inBedH = 7.5),
            night("2026-04-04", inBedH = 8.5),
            night("2026-04-05", inBedH = 9.5),
        )
        val res = computeDurationSpread(summaryOf(nights, age = 35.0))
        assertEquals(CardState.Ready, res.state)
        assertEquals(1, res.shortCount)
        assertEquals(1, res.borderlineCount)
        assertEquals(2, res.targetCount)
        assertEquals(1, res.longCount)
        assertEquals(40.0, res.targetPct!!, 1e-9)
        assertEquals(7.5, res.medianHours!!, 1e-9)
        // Sorted [5.5, 6.5, 7.5, 8.5, 9.5] -> P25 = 6.5, P75 = 8.5 -> IQR = 2.0h = 120m
        assertEquals(6.5, res.p25Hours!!, 1e-9)
        assertEquals(8.5, res.p75Hours!!, 1e-9)
        assertEquals(120.0, res.iqrMin!!, 1e-9)
        assertEquals("2026-04-01", res.shortest!!.date)
        assertEquals(5.5, res.shortest!!.hours, 1e-9)
        assertEquals("2026-04-05", res.longest!!.date)
        assertEquals(9.5, res.longest!!.hours, 1e-9)
    }

    @Test
    fun durationSpreadIgnoresStandaloneShortNapsUnder60Min() {
        val nights = listOf(
            night("2026-04-01", inBedH = 7.5),
            night("2026-04-02", inBedH = 7.5),
            night("2026-04-03", inBedH = 7.5),
            night("2026-04-04", inBedH = 7.5),
            night("2026-04-05", inBedH = 7.5),
            nap("2026-04-06", start = "14:00", end = "14:25", inBedH = 25.0 / 60.0),
        )
        val res = computeDurationSpread(summaryOf(nights))
        assertEquals(5, res.nightCount)
        assertEquals(7.5, res.shortest!!.hours, 1e-9)
        assertEquals(0.0, res.iqrMin!!, 1e-9)
    }

    // ── Card 4: Daytime Naps & Sleep Share ──────────────────────────────────────────────────

    @Test
    fun daytimeNapsGatesAtThreePrimaryNightsAndHandlesZeroNaps() {
        val two = listOf(
            night("2026-04-01", inBedH = 8.0),
            night("2026-04-02", inBedH = 8.0),
        )
        assertEquals(CardState.NeedsData("sleep nights", 2, 3), computeDaytimeNaps(summaryOf(two)).state)

        val three = two + night("2026-04-03", inBedH = 8.0)
        val res = computeDaytimeNaps(summaryOf(three))
        assertEquals(CardState.Ready, res.state)
        assertEquals(0, res.napCount)
        assertEquals(0.0, res.daytimeSharePct, 1e-9)
        assertNull(res.meanNapMin)
    }

    @Test
    fun daytimeNapsSeparatesNapZonesShareAndLateAfternoon() {
        // 7 primary nights of 7.5h (= 450m each -> 3150m total primary)
        val primaries = (1..7).map { d -> night("2026-04-0$d", inBedH = 7.5) }
        // 3 naps:
        // - 20m at 13:00 (power, not late)
        // - 45m at 15:30 (inertia, late)
        // - 90m at 16:00 (extended, late)
        // Total nap = 155m; total sleep = 3305m; share = 155 / 3305 * 100
        val naps = listOf(
            nap("2026-04-02", start = "13:00", end = "13:20", inBedH = 20.0 / 60.0),
            nap("2026-04-04", start = "15:30", end = "16:15", inBedH = 45.0 / 60.0),
            nap("2026-04-06", start = "16:00", end = "17:30", inBedH = 90.0 / 60.0),
        )
        val res = computeDaytimeNaps(summaryOf(primaries + naps))
        assertEquals(CardState.Ready, res.state)
        assertEquals(7, res.primaryNightCount)
        assertEquals(3, res.napCount)
        assertEquals(1, res.powerNapCount)
        assertEquals(1, res.inertiaNapCount)
        assertEquals(1, res.extendedNapCount)
        assertEquals(2, res.lateNapCount)
        assertEquals(3.0, res.napsPerWeek!!, 1e-9) // 3 naps across 7 observed days
        assertEquals(155.0 / 3.0, res.meanNapMin!!, 1e-6)
        assertEquals(155.0 * 100.0 / 3305.0, res.daytimeSharePct, 1e-6)
    }

    @Test
    fun daytimeNapsDoesNotMisclassifyShortOvernightSleepAsNap() {
        val nights = listOf(
            night("2026-04-01", start = "23:00", end = "07:00", inBedH = 8.0),
            night("2026-04-02", start = "23:00", end = "07:00", inBedH = 8.0),
            night("2026-04-03", start = "01:00", end = "03:30", inBedH = 2.5), // short overnight, NOT daytime nap
        )
        val res = computeDaytimeNaps(summaryOf(nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.primaryNightCount)
        assertEquals(0, res.napCount)
        assertTrue(res.recentNaps.isEmpty())
    }

    @Test
    fun durationNeedUsesEfficiencyDerivedAsleepTimeWhenMetricsAbsent() {
        // 8h in bed * 90% efficiency = 7.2h asleep; mixed with 1 unstaged night
        val nights = listOf(
            night("2026-04-01", inBedH = 8.0, efficiency = 90.0), // 7.2h asleep
            night("2026-04-02", inBedH = 8.0, efficiency = 85.0), // 6.8h asleep
            night("2026-04-03", inBedH = 8.0),                    // 8.0h in-bed fallback
        )
        val res = computeSleepDurationNeed(summaryOf(nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals("mixed", res.basis)
        assertEquals((7.2 + 6.8 + 8.0) / 3.0, res.meanHours!!, 1e-6)
    }

    @Test
    fun sleepDebtStaysGatedWhenValidFlagIsFalseDespiteFiveValidDays() {
        // E.g. 6 prior nights valid in window, but anchor day missing -> Rust sets valid = false
        val d = debtSummary(valid = false, validDays = 6, debtMin = 0.0)
        val res = computeSleepDebtCard(summaryOf(sleepDebt = d))
        assertEquals(CardState.NeedsData("staged sleep days", 4, 5), res.state)
        assertNull(res.debtMin)
    }

    @Test
    fun daytimeNapsDetectsStandaloneDaytimeNapWithoutMainSleep() {
        val nights = listOf(
            night("2026-04-01", inBedH = 8.0),
            night("2026-04-02", inBedH = 8.0),
            night("2026-04-03", inBedH = 8.0),
            nap("2026-04-04", start = "14:00", end = "14:20", inBedH = 20.0 / 60.0),
        )
        val res = computeDaytimeNaps(summaryOf(nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.primaryNightCount)
        assertEquals(1, res.napCount)
        assertEquals(1, res.powerNapCount)
        assertEquals(0, res.lateNapCount)
        assertEquals(20.0, res.meanNapMin!!, 1e-6)
    }
}
