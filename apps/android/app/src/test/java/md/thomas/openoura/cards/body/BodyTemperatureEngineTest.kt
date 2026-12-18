package md.thomas.openoura.cards.body

import md.thomas.openoura.aggregations.extractRawTelemetry
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.Units
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.sqrt

class BodyTemperatureEngineTest {

    // ── 1. Live Skin Temperature Now & Today's Range ────────────────────────────────────────

    @Test
    fun liveSkinTempEmptyInputGatesAtOneReading() {
        val res = computeLiveSkinTemp(emptyList(), nowUnix = 1_750_000_000L, zone = ZoneId.of("UTC"))
        assertTrue(res.state is CardState.NeedsData)
        val need = res.state as CardState.NeedsData
        assertEquals(0, need.have)
        assertEquals(1, need.need)
        assertNull(res.latestF)
        assertNull(res.rateFPerHour)
    }

    @Test
    fun liveSkinTempExactGateSingleReadingWorksOnDayOne() {
        val zone = ZoneId.of("UTC")
        val now = Instant.parse("2026-06-15T15:00:00Z").epochSecond
        val res = computeLiveSkinTemp(listOf((now - 120L) to 35.0), nowUnix = now, zone = zone)

        assertEquals(CardState.Ready, res.state)
        assertTrue(res.isToday)
        assertEquals("2026-06-15", res.dayLabel)
        assertEquals(95.0, res.latestF!!, 1e-9)
        assertEquals(95.0, res.dayMinF!!, 1e-9)
        assertEquals(95.0, res.dayMedianF!!, 1e-9)
        assertEquals(95.0, res.dayMaxF!!, 1e-9)
        assertEquals(0.0, res.deltaFromDayMedianF!!, 1e-9)
        assertEquals(2.0, res.ageMinutes!!, 1e-9)
        assertNull(res.rateFPerHour) // single sample cannot compute slope
        assertEquals("typical range", res.peripheralBand)
    }

    @Test
    fun liveSkinTempComputesExactDayRangeWarmingSlopeAndTimezoneBoundary() {
        val ny = ZoneId.of("America/New_York") // EDT = UTC-4 in June
        // 2026-06-14 23:30 EDT = 2026-06-15 03:30 UTC (previous local day in NY!)
        val prevDaySample = Instant.parse("2026-06-15T03:30:00Z").epochSecond
        // 2026-06-15 10:00, 10:30, 11:00 EDT -> 34.0, 35.0, 36.0 °C (93.2, 95.0, 96.8 °F)
        val t1 = Instant.parse("2026-06-15T14:00:00Z").epochSecond
        val t2 = t1 + 1800L
        val t3 = t1 + 3600L
        val now = t3 + 300L

        val samples = listOf(
            prevDaySample to 31.0, // previous NY day -> excluded from today's min!
            t2 to 35.0,
            t1 to 34.0,
            t3 to 36.0,
            (t3 + 10L) to Double.NaN, // filtered out
            (t3 + 20L) to 15.0,       // below 20°C -> filtered out
            (t3 + 30L) to 46.0,       // above 43°C -> filtered out
        )

        val res = computeLiveSkinTemp(samples, nowUnix = now, zone = ny)
        assertEquals(CardState.Ready, res.state)
        assertTrue(res.isToday)
        assertEquals("2026-06-15", res.dayLabel)
        assertEquals(4, res.sampleCountTotal)
        assertEquals(3, res.daySampleCount)
        assertEquals(93.2, res.dayMinF!!, 1e-9)
        assertEquals(95.0, res.dayMedianF!!, 1e-9)
        assertEquals(96.8, res.dayMaxF!!, 1e-9)
        assertEquals(96.8, res.latestF!!, 1e-9)
        assertEquals(1.8, res.deltaFromDayMedianF!!, 1e-9)
        // Exact +3.6°F across 1.0 hour -> slope == +3.6°F/hr
        assertEquals(3.6, res.rateFPerHour!!, 1e-9)
        assertEquals("typical range", res.peripheralBand)
    }

    @Test
    fun liveSkinTempFallsBackToLatestDayAndClassifiesCoolWarmPeriphery() {
        val utc = ZoneId.of("UTC")
        val yesterday = Instant.parse("2026-06-14T20:00:00Z").epochSecond
        val now = Instant.parse("2026-06-15T08:00:00Z").epochSecond

        val cool = computeLiveSkinTemp(listOf(yesterday to 30.0), nowUnix = now, zone = utc)
        assertEquals(CardState.Ready, cool.state)
        assertFalse(cool.isToday)
        assertEquals("2026-06-14", cool.dayLabel)
        assertEquals(86.0, cool.latestF!!, 1e-9)
        assertEquals("cool periphery", cool.peripheralBand)

        val warm = computeLiveSkinTemp(listOf(now to 37.5), nowUnix = now, zone = utc)
        assertEquals(99.5, warm.latestF!!, 1e-9)
        assertEquals("warm periphery", warm.peripheralBand)
    }

    @Test
    fun liveSkinTempAndRawThermalWorkDirectlyFromDecodedRingEvents() {
        val t0 = Instant.parse("2026-06-15T12:00:00Z").epochSecond
        val events = listOf(
            BodyTestFixtures.timeSyncEvent(ds = 1000L, unixTime = t0),
            BodyTestFixtures.tempEvent(ds = 1000L, cu = t0, 34.33, 36.0, 36.19),
            BodyTestFixtures.tempEvent(ds = 7000L, cu = t0 + 600L, 34.10, 35.80, 36.39),
        )
        val telemetry = extractRawTelemetry(events)
        val live = computeLiveSkinTemp(telemetry.tempsC, nowUnix = t0 + 700L, zone = ZoneId.of("UTC"))
        val raw = buildRawThermalCardData(telemetry.tempsC)

        assertEquals(CardState.Ready, live.state)
        assertEquals(CardState.Ready, raw.state)
        assertEquals(Units.cToF(36.39), live.latestF!!, 1e-6)
        assertEquals(2, raw.summary.sampleCount)
    }

    // ── 2. Raw Thermal Trace Gate ───────────────────────────────────────────────────────────

    @Test
    fun rawThermalGateRequiresTwoReadings() {
        val below = buildRawThermalCardData(listOf(1000L to 35.5))
        assertTrue(below.state is CardState.NeedsData)
        assertEquals(1, (below.state as CardState.NeedsData).have)
        assertEquals(2, (below.state as CardState.NeedsData).need)

        val atGate = buildRawThermalCardData(listOf(1000L to 35.5, 1600L to 36.0))
        assertEquals(CardState.Ready, atGate.state)
        assertEquals(2, atGate.summary.sampleCount)
    }

    // ── 3. Nightly Skin Temperature Deviation vs Causal Personal Baseline ───────────────────

    @Test
    fun nightlyTempDeviationGatesBelowFourNights() {
        val start = LocalDate.of(2026, 6, 1)
        val nights = (0 until 3).map { i -> BodyTestFixtures.night(start.plusDays(i.toLong()), skinTempC = 35.0) }
        val res = computeNightlyTempDeviation(BodyTestFixtures.summary(nights))
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(3, (res.state as CardState.NeedsData).have)
        assertEquals(4, (res.state as CardState.NeedsData).need)
    }

    @Test
    fun nightlyTempDeviationUsesStrictlyCausalBaselineAndFlagsWarmShift() {
        val start = LocalDate.of(2026, 6, 1)
        // 10 steady baseline nights at 35.0°C (95.0°F), followed by +1.0°C (+1.8°F) spike on day 11
        val nights = (0 until 10).map { i ->
            val wobble = if (i % 2 == 0) 0.05 else -0.05
            BodyTestFixtures.night(start.plusDays(i.toLong()), skinTempC = 35.0 + wobble)
        } + BodyTestFixtures.night(start.plusDays(10), skinTempC = 36.0)

        val res = computeNightlyTempDeviation(BodyTestFixtures.summary(nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(11, res.validNights)
        assertEquals(10, res.latestPriorCount)
        assertFalse(res.baselineMature) // needs 14 prior nights

        // Baseline must be 95.0°F (purely from prior 10 nights, NOT pulled up by tonight's 96.8°F!)
        assertEquals(95.0, res.latestBaselineF!!, 1e-9)
        assertEquals(96.8, res.latestTempF!!, 1e-9)
        assertEquals(1.8, res.latestDeltaF!!, 1e-9)
        assertTrue(res.outsideUsualRange)
        assertEquals("outside usual range (warm)", res.status)
        // Drift points for ThermalDriftBarsChart exist for nights 2..11 (10 points)
        assertEquals(10, res.driftPoints.size)
        assertEquals(1.8, res.driftPoints.last().deltaF, 1e-9)
    }

    @Test
    fun nightlyTempDeviationDeduplicatesSameMorningNapAndFiltersInvalidTemps() {
        val start = LocalDate.of(2026, 6, 1)
        val nights = listOf(
            BodyTestFixtures.night(start, skinTempC = 35.0, inBedH = 8.0),
            BodyTestFixtures.night(start.plusDays(1), skinTempC = 35.0, inBedH = 8.0),
            BodyTestFixtures.night(start.plusDays(2), skinTempC = 35.0, inBedH = 8.0),
            // Same wake day: short nap (37.0°C) vs main sleep (35.0°C) -> main sleep must win
            BodyTestFixtures.night(start.plusDays(3), skinTempC = 37.0, inBedH = 1.5, crossMidnight = false),
            BodyTestFixtures.night(start.plusDays(3), skinTempC = 35.0, inBedH = 7.5),
            // Out of bounds / NaN nights ignored
            BodyTestFixtures.night(start.plusDays(4), skinTempC = Double.NaN, inBedH = 8.0),
            BodyTestFixtures.night(start.plusDays(5), skinTempC = 12.0, inBedH = 8.0),
        )
        val res = computeNightlyTempDeviation(BodyTestFixtures.summary(nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(4, res.validNights)
        assertEquals(0.0, res.latestDeltaF!!, 1e-9)
        assertEquals("within usual range", res.status)
    }

    @Test
    fun nightlyTempDeviationFlagsMatureBaselineAndCoolShift() {
        val start = LocalDate.of(2026, 5, 1)
        val nights = (0 until 15).map { i ->
            BodyTestFixtures.night(start.plusDays(i.toLong()), skinTempC = 35.5)
        } + BodyTestFixtures.night(start.plusDays(15), skinTempC = 34.8) // -0.7°C = -1.26°F

        val res = computeNightlyTempDeviation(BodyTestFixtures.summary(nights))
        assertEquals(CardState.Ready, res.state)
        assertTrue(res.baselineMature)
        assertEquals(15, res.latestPriorCount)
        assertEquals(-1.26, res.latestDeltaF!!, 1e-6)
        assertTrue(res.outsideUsualRange)
        assertEquals("outside usual range (cool)", res.status)
    }

    // ── 4. Thermal Stability & 7-Day Slope ──────────────────────────────────────────────────

    @Test
    fun thermalStabilityGatesBelowFiveNights() {
        val start = LocalDate.of(2026, 6, 1)
        val nights = (0 until 4).map { i -> BodyTestFixtures.night(start.plusDays(i.toLong()), skinTempC = 35.0) }
        val res = computeThermalStability(BodyTestFixtures.summary(nights))
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(4, (res.state as CardState.NeedsData).have)
        assertEquals(5, (res.state as CardState.NeedsData).need)
    }

    @Test
    fun thermalStabilityComputesExactSdIqrAndCalendarOlsSlopeWithGaps() {
        val d0 = LocalDate.of(2026, 6, 1)
        // Exact +0.1°C/day = +0.18°F/day -> +1.26°F/week across days 0, 2, 4, 5, 6 (with calendar gaps!)
        val dayOffsets = listOf(0L, 2L, 4L, 5L, 6L)
        val nights = dayOffsets.map { off ->
            BodyTestFixtures.night(d0.plusDays(off), skinTempC = 35.0 + 0.1 * off)
        }
        val res = computeThermalStability(BodyTestFixtures.summary(nights))

        assertEquals(CardState.Ready, res.state)
        assertEquals(5, res.validNights)
        assertEquals(5, res.slope7dCount)
        // Exact slope = 0.18°F/day * 7 = 1.26°F/week
        assertEquals(1.26, res.slopeFPerWeek!!, 1e-9)
        assertEquals(0, res.trendStartIndex)
        assertEquals(4, res.trendEndIndex)
        assertEquals(95.0, res.trendStartF!!, 1e-9)
        assertEquals(95.0 + 6 * 0.18, res.trendEndF!!, 1e-9)

        // Hand-checked sample SD of [95.0, 95.36, 95.72, 95.90, 96.08]: mean = 95.612
        val vals = dayOffsets.map { 95.0 + 0.18 * it }
        val mean = vals.average()
        val expectedSd = sqrt(vals.sumOf { (it - mean) * (it - mean) } / 4.0)
        assertEquals(expectedSd, res.sdF!!, 1e-9)
        assertEquals("typical", res.stabilityLabel)
    }

    @Test
    fun thermalStabilityCountsConsecutiveWarmStreakAndHandlesConstantSeries() {
        val d0 = LocalDate.of(2026, 6, 1)
        val constantNights = (0 until 6).map { i -> BodyTestFixtures.night(d0.plusDays(i.toLong()), skinTempC = 35.0) }
        val steady = computeThermalStability(BodyTestFixtures.summary(constantNights))
        assertEquals(CardState.Ready, steady.state)
        assertEquals(0.0, steady.sdF!!, 1e-9)
        assertEquals(0.0, steady.iqrF!!, 1e-9)
        assertEquals(0.0, steady.slopeFPerWeek!!, 1e-9)
        assertEquals(0, steady.warmStreakNights)
        assertEquals("very steady", steady.stabilityLabel)

        // 5 baseline nights at 35.0°C followed by 3 warm nights at 35.6°C (+1.08°F >= +0.5°F)
        val warmNights = (0 until 5).map { i -> BodyTestFixtures.night(d0.plusDays(i.toLong()), skinTempC = 35.0) } +
            (5 until 8).map { i -> BodyTestFixtures.night(d0.plusDays(i.toLong()), skinTempC = 35.6) }
        val warmRes = computeThermalStability(BodyTestFixtures.summary(warmNights))
        assertEquals(3, warmRes.warmStreakNights)
    }

    // ── 5. Overnight Skin Temperature Curve (Krauchi 2007) ──────────────────────────────────

    @Test
    fun overnightTempCurveGatesWhenSeriesTooShort() {
        val d0 = LocalDate.of(2026, 6, 1)
        val shortNight = BodyTestFixtures.night(d0, tempSeriesC = listOf(34.5, 35.0, 35.2, 35.1, 34.8)) // 5 < 6
        val res = computeOvernightTempCurve(BodyTestFixtures.summary(listOf(shortNight)))
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(0, (res.state as CardState.NeedsData).have)
        assertEquals(1, (res.state as CardState.NeedsData).need)
    }

    @Test
    fun overnightTempCurveComputesKrauchiPhasesAndHonorsTempSpan() {
        val d0 = LocalDate.of(2026, 6, 1)
        // 8 samples in °C:
        // Onset (indices 0..1): 34.0 -> 35.0 (+1.0°C = +1.8°F warming)
        // Plateau (indices 2..5): 35.5, 36.0, 36.0, 35.5 -> median = 35.75°C (96.35°F)
        // Pre-wake (indices 6..7): 35.0, 34.75 -> final 34.75 - 35.75 = -1.0°C = -1.8°F cooling
        val curveC = listOf(34.0, 35.0, 35.5, 36.0, 36.0, 35.5, 35.0, 34.75)
        val night = BodyTestFixtures.night(d0, tempSeriesC = curveC, tempSpan = listOf(0.0, 0.80))
        val res = computeOvernightTempCurve(BodyTestFixtures.summary(listOf(night)))

        assertEquals(CardState.Ready, res.state)
        assertEquals(1, res.qualifyingNights)
        assertEquals(0.0, res.spanStart, 1e-9)
        assertEquals(0.80, res.spanEnd, 1e-9)
        assertEquals(1.8, res.onsetChangeF!!, 1e-9)
        assertEquals(Units.cToF(35.75), res.plateauMedianF!!, 1e-9)
        assertEquals(-1.8, res.preWakeChangeF!!, 1e-9)
        assertEquals(Units.cToF(36.0) - Units.cToF(34.0), res.amplitudeF!!, 1e-9)
        assertTrue(res.compositeMedianF.isEmpty()) // needs >= 3 nights for composite
    }

    @Test
    fun overnightTempCurveBuildsCompositeMedianAtThreeNightsAndGuardsBadTempSpan() {
        val d0 = LocalDate.of(2026, 6, 1)
        val c1 = listOf(34.0, 35.0, 35.5, 35.5, 35.0, 34.5)
        val c2 = listOf(34.2, 35.2, 35.7, 35.7, 35.2, 34.7)
        val c3 = listOf(34.4, 35.4, 35.9, 35.9, 35.4, 34.9)
        val nights = listOf(
            BodyTestFixtures.night(d0, tempSeriesC = c1),
            BodyTestFixtures.night(d0.plusDays(1), tempSeriesC = c2),
            // Inverted/invalid tempSpan should safely fall back to [0.0, 1.0]
            BodyTestFixtures.night(d0.plusDays(2), tempSeriesC = c3, tempSpan = listOf(0.9, 0.2)),
        )
        val res = computeOvernightTempCurve(BodyTestFixtures.summary(nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.qualifyingNights)
        assertEquals(0.0, res.spanStart, 1e-9)
        assertEquals(1.0, res.spanEnd, 1e-9)
        assertEquals(20, res.compositeMedianF.size)
        // Median of [34.0, 34.2, 34.4] at start bin is 34.2°C = 93.56°F
        assertEquals(Units.cToF(34.2), res.compositeMedianF.first(), 1e-9)
        // Median of [34.5, 34.7, 34.9] at end bin is 34.7°C = 94.46°F
        assertEquals(Units.cToF(34.7), res.compositeMedianF.last(), 1e-9)
        assertNotNull(res.peakFraction)
    }
}
