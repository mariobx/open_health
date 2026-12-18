package md.thomas.openoura.cards.ring

import md.thomas.openoura.cards.core.CardState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RingPowerEngineTest {

    // ── Battery Drain Wrapper ─────────────────────────────────────────────────────────────────

    @Test
    fun batteryDrainGatesOnEmptyAndInvalidSamples() {
        val empty = computeRingBatteryCard(emptyList())
        assertTrue(empty.state is CardState.NeedsData)
        val need = empty.state as CardState.NeedsData
        assertEquals(0, need.have)
        assertEquals(1, need.need)
        assertNull(empty.headline)

        val invalid = computeRingBatteryCard(
            listOf(
                RingTestFixtures.battery(1_700_000_000L, -5, 3900),
                RingTestFixtures.battery(1_700_000_100L, 140, 4200),
            )
        )
        assertTrue(invalid.state is CardState.NeedsData)
    }

    @Test
    fun batteryDrainSingleSampleActivatesAtGateWithoutForecast() {
        val res = computeRingBatteryCard(
            listOf(RingTestFixtures.battery(1_700_000_000L, 66, 4024))
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals("66%", res.headline)
        assertEquals(66, res.forecast.latestPct)
        assertEquals(4024, res.forecast.latestVoltageMv)
        assertNull(res.forecast.pctPerDay)
        assertNull(res.estimatedHoursLeft)
    }

    @Test
    fun batteryDrainComputesExactDrainDaysAndHoursRemaining() {
        val t0 = 1_700_000_000L
        // 12 hours discharge from 80% to 74% -> 6% / 0.5d = 12%/day -> 74/12 = 6.1667 days = 148h
        val res = computeRingBatteryCard(
            listOf(
                RingTestFixtures.battery(t0, 80, 4090),
                RingTestFixtures.battery(t0 + 6L * 3600L, 77, 4050),
                RingTestFixtures.battery(t0 + 12L * 3600L, 74, 4010),
            )
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals(12.0, res.forecast.pctPerDay!!, 1e-9)
        assertEquals(74.0 / 12.0, res.forecast.estimatedDaysLeft!!, 1e-6)
        assertEquals((74.0 / 12.0) * 24.0, res.estimatedHoursLeft!!, 1e-5)
        assertEquals("6.2 d", res.headline)
    }

    @Test
    fun batteryDrainSwitchesHeadlineToHoursUnderOneDayLeft() {
        val t0 = 1_700_000_000L
        // 2 hours discharge from 14% to 10% -> 48%/day -> 10/48 d = 5.0 hours left
        val res = computeRingBatteryCard(
            listOf(
                RingTestFixtures.battery(t0, 14, 3620),
                RingTestFixtures.battery(t0 + 2L * 3600L, 10, 3580),
            )
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals(5.0, res.estimatedHoursLeft!!, 1e-6)
        assertEquals("5h left", res.headline)
    }

    // ── Charge Cycles ─────────────────────────────────────────────────────────────────────────

    @Test
    fun chargeCyclesGatesWhenEmptyOrPureDischarge() {
        val t0 = 1_700_000_000L
        assertTrue(computeChargeCycles(emptyList(), t0).state is CardState.NeedsData)

        val dischargeOnly = computeChargeCycles(
            listOf(
                RingTestFixtures.battery(t0, 80, 4100),
                RingTestFixtures.battery(t0 + 3600L, 78, 4080),
                RingTestFixtures.battery(t0 + 7200L, 76, 4060),
            ),
            nowUnix = t0 + 9000L,
        )
        assertTrue(dischargeOnly.state is CardState.NeedsData)
        assertEquals(0, dischargeOnly.sessionCount)
        assertEquals(0.0, dischargeOnly.equivalentFullCycles, 1e-9)
    }

    @Test
    fun chargeCyclesIgnoresSmallTwoPercentFuelGaugeJitter() {
        val t0 = 1_700_000_000L
        // +2% bounce is below MIN_CHARGE_GAIN_PCT (3%)
        val res = computeChargeCycles(
            listOf(
                RingTestFixtures.battery(t0, 60, 3980),
                RingTestFixtures.battery(t0 + 600L, 62, 3995),
                RingTestFixtures.battery(t0 + 1800L, 59, 3975),
            ),
            nowUnix = t0 + 2400L,
        )
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(0, res.sessionCount)
    }

    @Test
    fun chargeCyclesDetectsSingleSessionTrimsTrailingPlateauAndComputesExactEfc() {
        val t0 = 1_700_000_000L
        val res = computeChargeCycles(
            listOf(
                RingTestFixtures.battery(t0, 40, 3810),
                RingTestFixtures.battery(t0 + 900L, 70, 4050),      // +15 min
                RingTestFixtures.battery(t0 + 1800L, 100, 4340),    // +30 min (peak reached)
                RingTestFixtures.battery(t0 + 5400L, 100, 4350),    // +90 min sitting on charger
                RingTestFixtures.battery(t0 + 9000L, 98, 4290),     // off charger
            ),
            nowUnix = t0 + 12_600L, // 3h after peak (1800s -> 12600s = 10800s = 3.0h)
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals(1, res.sessionCount)
        assertEquals(60, res.totalGainPct)
        assertEquals(0.60, res.equivalentFullCycles, 1e-9)
        assertEquals(60.0, res.avgGainPct!!, 1e-9)
        // Trailing 100% plateau trimmed so active charge duration is 30 min, not 90 min!
        assertEquals(30.0, res.avgDurationMin!!, 1e-9)
        assertEquals(1, res.measuredDurationCount)
        assertEquals(3.0, res.hoursSinceLastCharge!!, 1e-9)
    }

    @Test
    fun chargeCyclesHandlesMultipleSessionsAndLongSyncGapWithoutDistortingDuration() {
        val t0 = 1_700_000_000L
        val samples = listOf(
            // Session 1: continuous +40% in 20 minutes
            RingTestFixtures.battery(t0, 50),
            RingTestFixtures.battery(t0 + 1200L, 90),
            RingTestFixtures.battery(t0 + 3600L, 88),
            // Session 2: ring was offline for 6 hours while recharged from 25% to 95% (+70%)
            RingTestFixtures.battery(t0 + 20_000L, 25),
            RingTestFixtures.battery(t0 + 41_600L, 95), // 6h gap -> durationMin must be null
        )
        val res = computeChargeCycles(samples, nowUnix = t0 + 45_200L) // 1h after session 2
        assertEquals(CardState.Ready, res.state)
        assertEquals(2, res.sessionCount)
        assertEquals(110, res.totalGainPct)
        assertEquals(1.10, res.equivalentFullCycles, 1e-9)
        assertEquals(55.0, res.avgGainPct!!, 1e-9)
        assertEquals(1, res.measuredDurationCount)
        assertEquals(20.0, res.avgDurationMin!!, 1e-9)
        assertNull(res.recentSessions[1].durationMin)
        assertEquals(1.0, res.hoursSinceLastCharge!!, 1e-9)
    }

    @Test
    fun chargeCyclesSortsOutOfOrderInputAndDeduplicatesTimestamps() {
        val t0 = 1_700_000_000L
        val res = computeChargeCycles(
            listOf(
                RingTestFixtures.battery(t0 + 1800L, 85),
                RingTestFixtures.battery(t0, 45),
                RingTestFixtures.battery(t0, 40), // same timestamp -> collapses to 40
            ),
            nowUnix = t0 + 1800L,
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals(1, res.sessionCount)
        assertEquals(45, res.totalGainPct)
        assertEquals(0.0, res.hoursSinceLastCharge!!, 1e-9)
    }

    // ── Battery Voltage Curve ─────────────────────────────────────────────────────────────────

    @Test
    fun batteryVoltageCurveGatesBelowThreeAndActivatesAtThree() {
        val t0 = 1_700_000_000L
        val below = computeBatteryVoltageCurve(
            listOf(
                RingTestFixtures.battery(t0, 66, 4024),
                RingTestFixtures.battery(t0 + 600L, 65, 4018),
            )
        )
        assertTrue(below.state is CardState.NeedsData)
        assertEquals(2, (below.state as CardState.NeedsData).have)
        assertEquals(3, (below.state as CardState.NeedsData).need)

        val atGate = computeBatteryVoltageCurve(
            listOf(
                RingTestFixtures.battery(t0, 66, 4024),
                RingTestFixtures.battery(t0 + 600L, 65, 4018),
                RingTestFixtures.battery(t0 + 1200L, 64, 4012),
            )
        )
        assertEquals(CardState.Ready, atGate.state)
        assertEquals(4012, atGate.latestVoltageMv)
        assertEquals(612, atGate.headroomMv) // 4012 - 3400
        // Span is only 2% (< 5%), so linear slope must stay null
        assertNull(atGate.mvPer10Pct)
    }

    @Test
    fun batteryVoltageCurveComputesExactSlopeBinsAndFiltersOutOfRangeMv() {
        val t0 = 1_700_000_000L
        // Exact line: mV = 3500 + 7 * pct -> slope = 70 mV per 10% SOC
        val samples = listOf(
            RingTestFixtures.battery(t0, 20, 3640),
            RingTestFixtures.battery(t0 + 100L, 50, 3850),
            RingTestFixtures.battery(t0 + 200L, 80, 4060),
            RingTestFixtures.battery(t0 + 300L, 100, 4200),
            // Invalid readings to filter out:
            RingTestFixtures.battery(t0 + 400L, 90, 0),
            RingTestFixtures.battery(t0 + 500L, 90, 5200),
            RingTestFixtures.battery(t0 + 600L, 90, null),
        )
        val res = computeBatteryVoltageCurve(samples)
        assertEquals(CardState.Ready, res.state)
        assertEquals(4, res.sampleCount)
        assertEquals(3640, res.minVoltageMv)
        assertEquals(4200, res.maxVoltageMv)
        assertEquals(800, res.headroomMv) // 4200 - 3400
        assertEquals(70.0, res.mvPer10Pct!!, 1e-6)
        assertEquals(4, res.bins.size)
        assertNotNull(res.medianVoltageMv)
    }
}
