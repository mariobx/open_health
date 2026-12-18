package md.thomas.openoura.cards.heart

import md.thomas.openoura.aggregations.RawRingTelemetry
import md.thomas.openoura.aggregations.buildHourlyHrShowcase
import md.thomas.openoura.aggregations.decodeHourlyHr
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.LatestVital
import md.thomas.openoura.data.Profile
import md.thomas.openoura.data.Trend
import md.thomas.openoura.data.Vitals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class HeartRateEngineTest {

    // ── Quality HR Extraction ────────────────────────────────────────────────────────────────

    @Test
    fun extractQualityHrSamplesPrefersTag128AndFiltersLowQuality() {
        val t0 = 1_760_000_000L
        val events = listOf(
            HeartTestFixtures.timeSyncEvent(ds = 0L, unixSec = t0),
            HeartTestFixtures.greenIbiEvent(
                ds = 100L,
                cu = t0 + 10L,
                hrs = listOf(72.0, 185.0, 74.0, 15.0), // 185 rejected by quality=0, 15 out-of-range
                qualities = listOf(1, 0, 1, 1),
            ),
            HeartTestFixtures.greenIbiEvent(
                ds = 200L,
                cu = t0 + 20L,
                hrs = listOf(76.0, 310.0), // 310 out-of-range
                qualities = listOf(1, 1),
            ),
        )
        val ctx = HeartTestFixtures.context(
            telemetry = RawRingTelemetry(hrBpmSamples = listOf(99.0, 98.0)),
            events = events,
        )
        val samples = extractQualityHrSamples(ctx.events, ctx.ringClock, ctx.telemetry, null)
        assertEquals(listOf(72.0, 74.0, 76.0), samples.map { it.bpm })
        assertEquals(t0 + 10L, samples[0].unixSec)
        assertEquals(t0 + 20L, samples[2].unixSec)
    }

    @Test
    fun extractQualityHrSamplesFallsBackToTelemetryAndHourly() {
        val telOnly = extractQualityHrSamples(
            events = emptyList(),
            ringClock = null,
            telemetry = RawRingTelemetry(hrBpmSamples = listOf(Double.NaN, -5.0, 62.0, 68.0, 260.0)),
            hourly = null,
        )
        assertEquals(listOf(62.0, 68.0), telOnly.map { it.bpm })

        val hourly = decodeHourlyHr(
            HeartTestFixtures.hourlyHrJson(
                bins = listOf(
                    Triple("2026-04-10", 9, 66.0),
                    Triple("2026-04-10", 10, 74.0),
                )
            )
        )
        val hourlyFallback = extractQualityHrSamples(
            events = emptyList(),
            ringClock = null,
            telemetry = RawRingTelemetry.EMPTY,
            hourly = hourly,
        )
        assertEquals(listOf(66.0, 74.0), hourlyFallback.map { it.bpm })
    }

    // ── 1. Live Heart Rate ───────────────────────────────────────────────────────────────────

    @Test
    fun liveHeartRateEmptyInputNeedsOneReading() {
        val ctx = HeartTestFixtures.context()
        val res = computeLiveHeartRate(ctx, ZoneOffset.UTC)
        assertTrue(res.state is CardState.NeedsData)
        val need = res.state as CardState.NeedsData
        assertEquals(0, need.have)
        assertEquals(1, need.need)
        assertNull(res.latestBpm)
        assertEquals(0, res.beatsToday)
    }

    @Test
    fun liveHeartRateExactlyAtGateWithSingleReading() {
        val now = 1_760_050_000L
        val ctx = HeartTestFixtures.context(
            livePulse = Core.LivePulse(latestBpm = 58.0, latestHrUnix = now - 180L, beatsToday = 1),
            nowUnix = now,
        )
        val res = computeLiveHeartRate(ctx, ZoneOffset.UTC)
        assertEquals(CardState.Ready, res.state)
        assertEquals(58.0, res.latestBpm!!, 1e-9)
        assertEquals(3L, res.ageMinutes)
        assertEquals(1, res.beatsToday)
        assertEquals("low resting", res.rangeBand)
        assertEquals(listOf(58.0), res.recentTrace)
    }

    @Test
    fun liveHeartRateHappyPathResolvesLatestBeatsTodayAgeAndRangeBands() {
        val now = 1_760_050_000L
        val samples = (0 until 40).map { 65.0 + (it % 10) * 2.0 } // 65..83
        val ctx = HeartTestFixtures.context(
            livePulse = Core.LivePulse(latestBpm = 104.0, latestHrUnix = now - 600L, beatsToday = 412),
            telemetry = RawRingTelemetry(hrBpmSamples = samples),
            nowUnix = now,
        )
        val res = computeLiveHeartRate(ctx, ZoneOffset.UTC)
        assertEquals(CardState.Ready, res.state)
        assertEquals(104.0, res.latestBpm!!, 1e-9)
        assertEquals(10L, res.ageMinutes)
        assertEquals(412, res.beatsToday)
        assertEquals("elevated pulse", res.rangeBand)
        assertEquals(32, res.recentTrace.size) // capped at 32 recent readings
        assertEquals(65.0, res.recentMinBpm!!, 1e-9)
        assertEquals(83.0, res.recentMaxBpm!!, 1e-9)
    }

    @Test
    fun liveHeartRateCrossMidnightTimezoneCountsOnlyTodayBeats() {
        // 2026-04-11T01:00:00Z -> in UTC it is 2026-04-11, in UTC-5 it is still 2026-04-10 20:00.
        val tApr10Late = Instant.parse("2026-04-10T23:30:00Z").epochSecond
        val tApr11Early = Instant.parse("2026-04-11T00:30:00Z").epochSecond
        val now = Instant.parse("2026-04-11T01:00:00Z").epochSecond

        val events = listOf(
            HeartTestFixtures.timeSyncEvent(ds = 0L, unixSec = tApr10Late),
            HeartTestFixtures.greenIbiEvent(ds = 0L, cu = tApr10Late, hrs = listOf(64.0, 66.0), qualities = listOf(1, 1)),
            HeartTestFixtures.greenIbiEvent(ds = 36_000L, cu = tApr11Early, hrs = listOf(60.0, 61.0, 62.0), qualities = listOf(1, 1, 1)),
        )
        val ctx = HeartTestFixtures.context(events = events, nowUnix = now)

        val utcRes = computeLiveHeartRate(ctx, ZoneOffset.UTC)
        assertEquals(3, utcRes.beatsToday) // only the 3 beats after UTC midnight

        val nyRes = computeLiveHeartRate(ctx, ZoneOffset.ofHours(-5))
        assertEquals(5, nyRes.beatsToday) // both events fall on 2026-04-10 in UTC-5
    }

    @Test
    fun liveHeartRateFiltersNaNNegativeAndOutOfRangeValues() {
        val now = 1_760_050_000L
        val ctx = HeartTestFixtures.context(
            livePulse = Core.LivePulse(latestBpm = Double.NaN, latestHrUnix = now),
            summary = HeartTestFixtures.summary(
                vitals = Vitals(hr = LatestVital(latest = 72.0, atUnix = now - 120L)),
            ),
            telemetry = RawRingTelemetry(hrBpmSamples = listOf(-10.0, 0.0, 29.0, 250.0, Double.POSITIVE_INFINITY)),
            nowUnix = now,
        )
        val res = computeLiveHeartRate(ctx, ZoneOffset.UTC)
        assertEquals(CardState.Ready, res.state)
        assertEquals(72.0, res.latestBpm!!, 1e-9)
        assertEquals(2L, res.ageMinutes)
        assertEquals("typical resting", res.rangeBand)
    }

    // ── 2. Inherited Hourly Heart Rate ───────────────────────────────────────────────────────

    @Test
    fun inheritedHourlyHrShowcaseIntegratesWithCardContext() {
        val raw = HeartTestFixtures.hourlyHrJson(
            bins = listOf(
                Triple("2026-04-10", 8, 62.0),
                Triple("2026-04-10", 9, 78.0),
                Triple("2026-04-10", 10, 70.0),
            ),
            latestBpm = 71.0,
            latestUnix = 1_760_010_000L,
            beatsPerBin = 120,
        )
        val showcase = buildHourlyHrShowcase(decodeHourlyHr(raw))
        assertEquals(3, showcase.recentBins.size)
        assertEquals(70.0, showcase.overallMedian!!, 1e-9)
        assertEquals(360, showcase.totalBeats)
    }

    // ── 3. Daytime HR Distribution ───────────────────────────────────────────────────────────

    @Test
    fun hrDistributionEmptyAndBelowGateNeeds20Samples() {
        val empty = computeHrDistributionFromValues(emptyList())
        assertTrue(empty.state is CardState.NeedsData)
        assertEquals(0, (empty.state as CardState.NeedsData).have)
        assertEquals(20, (empty.state as CardState.NeedsData).need)

        val below = computeHrDistributionFromValues(List(19) { 70.0 })
        assertTrue(below.state is CardState.NeedsData)
        assertEquals(19, (below.state as CardState.NeedsData).have)
        assertEquals(1, (below.state as CardState.NeedsData).remaining)
        assertTrue(below.bins.isEmpty())
    }

    @Test
    fun hrDistributionExactlyAtGateProducesExactHistogramAndQuantiles() {
        // 20 samples: 50, 52, 54, ..., 88 (step +2 bpm)
        val vals = List(20) { i -> 50.0 + i * 2.0 }
        val res = computeHrDistributionFromValues(vals)
        assertEquals(CardState.Ready, res.state)
        assertEquals(20, res.sampleCount)
        assertEquals(50.0, res.minBpm!!, 1e-9)
        assertEquals(88.0, res.maxBpm!!, 1e-9)
        assertEquals(69.0, res.medianBpm!!, 1e-9)
        assertEquals(69.0, res.meanBpm!!, 1e-9)
        // Type-7 quantiles on 0..19 linear ramp: pos(0.25) = 4.75 -> 50 + 9.5 = 59.5; pos(0.75) = 14.25 -> 78.5
        assertEquals(59.5, res.p25Bpm!!, 1e-9)
        assertEquals(78.5, res.p75Bpm!!, 1e-9)
        assertEquals(19.0, res.iqrBpm!!, 1e-9)
        // Bins span 50..90 in 5 bpm steps = 8 bins, total counts sum to 20
        assertEquals(8, res.bins.size)
        assertEquals(20, res.bins.sumOf { it.count })
        assertEquals(100.0, res.bins.sumOf { it.sharePct }, 1e-6)
    }

    @Test
    fun hrDistributionFiltersInvalidValuesAndHandlesConstantRate() {
        val mixed = listOf(Double.NaN, -5.0, 20.0, 260.0) + List(25) { 72.0 }
        val res = computeHrDistributionFromValues(mixed)
        assertEquals(CardState.Ready, res.state)
        assertEquals(25, res.sampleCount)
        assertEquals(72.0, res.medianBpm!!, 1e-9)
        assertEquals(0.0, res.iqrBpm!!, 1e-9)
        assertEquals(1, res.bins.size)
        assertEquals(70, res.bins[0].startBpm)
        assertEquals(75, res.bins[0].endBpm)
        assertEquals(25, res.bins[0].count)
    }

    // ── 4. Heart Rate Zones (Tanaka 2001 / Karvonen 1957) ────────────────────────────────────

    @Test
    fun hrZonesTanakaPercentHrMaxWhenNoRestingHrKnown() {
        // Age 40 -> Tanaka HRmax = 208 - 0.7*40 = 180 bpm
        // %HRmax thresholds: <90 (Rest), 90-108 (Z1), 108-126 (Z2), 126-144 (Z3), 144-162 (Z4), >=162 (Z5)
        val samples = listOf(
            60.0, 70.0, 80.0, 89.0,             // 4 Rest
            90.0, 95.0, 100.0, 107.0,           // 4 Z1
            108.0, 115.0, 120.0, 125.0,         // 4 Z2
            126.0, 135.0, 143.0,                // 3 Z3
            144.0, 155.0, 161.0,                // 3 Z4
            162.0, 175.0,                       // 2 Z5
        )
        val summary = HeartTestFixtures.summary(profile = Profile(age = 40.0, sex = "M"))
        val res = computeHrZones(samples, summary)

        assertEquals(CardState.Ready, res.state)
        assertEquals(HrZoneMethod.PERCENT_HR_MAX, res.method)
        assertFalse(res.usedDefaultAge)
        assertEquals(180.0, res.estimatedHrMax, 1e-9)
        assertNull(res.restingHrUsed)
        assertEquals(listOf(4, 4, 4, 3, 3, 2), res.zones.map { it.count })
        assertEquals(80.0, res.activeZoneSharePct, 1e-9)     // 16 / 20
        assertEquals(60.0, res.aerobicPlusSharePct, 1e-9)    // 12 / 20
        assertEquals(175.0, res.peakBpm!!, 1e-9)
    }

    @Test
    fun hrZonesKarvonenHrrExactBoundaryMathWithProfileAgeAndRhr() {
        // Age 40 -> HRmax = 180, RHR = 60 -> HRR = 120
        // Karvonen bounds: <120 (Rest), 120-132 (Z1), 132-144 (Z2), 144-156 (Z3), 156-168 (Z4), >=168 (Z5)
        val samples = listOf(
            65.0, 80.0, 100.0, 119.5, 119.9,   // 5 Rest
            120.0, 125.0, 131.9,               // 3 Z1
            132.0, 138.0, 143.9,               // 3 Z2
            144.0, 150.0, 155.9,               // 3 Z3
            156.0, 162.0, 167.9,               // 3 Z4
            168.0, 174.0, 182.0,               // 3 Z5
        )
        val summary = HeartTestFixtures.summary(
            profile = Profile(age = 40.0),
            vitals = Vitals(rhr = Trend(baseline = 60.0)),
        )
        val res = computeHrZones(samples, summary)

        assertEquals(CardState.Ready, res.state)
        assertEquals(HrZoneMethod.KARVONEN_HRR, res.method)
        assertEquals(60.0, res.restingHrUsed!!, 1e-9)
        assertEquals(120.0, res.zones[1].minBpm!!, 1e-9)
        assertEquals(132.0, res.zones[2].minBpm!!, 1e-9)
        assertEquals(144.0, res.zones[3].minBpm!!, 1e-9)
        assertEquals(156.0, res.zones[4].minBpm!!, 1e-9)
        assertEquals(168.0, res.zones[5].minBpm!!, 1e-9)
        assertEquals(listOf(5, 3, 3, 3, 3, 3), res.zones.map { it.count })
        assertEquals(75.0, res.activeZoneSharePct, 1e-9)  // 15 / 20
        assertEquals(60.0, res.aerobicPlusSharePct, 1e-9) // 12 / 20
    }

    @Test
    fun hrZonesBelowGateAndExactlyAtGate() {
        val summary = HeartTestFixtures.summary(profile = Profile(age = 30.0))
        val below = computeHrZones(List(19) { 75.0 }, summary)
        assertTrue(below.state is CardState.NeedsData)
        assertEquals(19, (below.state as CardState.NeedsData).have)

        val exact = computeHrZones(List(20) { 75.0 }, summary)
        assertEquals(CardState.Ready, exact.state)
    }

    @Test
    fun hrZonesFallsBackToDefaultAge30WhenProfileMissingOrInvalid() {
        val summary = HeartTestFixtures.summary(profile = Profile(age = -5.0))
        val res = computeHrZones(List(20) { 100.0 }, summary)
        assertTrue(res.usedDefaultAge)
        assertEquals(30.0, res.ageYears, 1e-9)
        assertEquals(187.0, res.estimatedHrMax, 1e-9) // 208 - 0.7 * 30
    }

    @Test
    fun hrZonesFiltersInvalidBpmAndHandlesExtremeHighValuesInZ5() {
        val samples = listOf(Double.NaN, -1.0, 29.0, 250.0) + List(19) { 70.0 } + listOf(210.0)
        val summary = HeartTestFixtures.summary(profile = Profile(age = 30.0))
        val res = computeHrZones(samples, summary)
        assertEquals(CardState.Ready, res.state)
        assertEquals(20, res.sampleCount)
        assertEquals(1, res.zones[5].count) // 210 bpm lands cleanly in Z5
        assertEquals(210.0, res.peakBpm!!, 1e-9)
    }

    @Test
    fun hrZonesDerivesRestingHrFromNightsWhenVitalsBaselineAbsent() {
        // Age 30 -> HRmax = 187. Nights RHR = [54, 58, 60] -> median 58 -> Karvonen HRR = 129
        // Z1 starts at 58 + 0.5 * 129 = 122.5 bpm
        val summary = HeartTestFixtures.summary(
            profile = Profile(age = 30.0),
            nights = listOf(
                HeartTestFixtures.night(ymd = "2026-04-01", start = "00:30", end = "07:30", rhr = 54.0),
                HeartTestFixtures.night(ymd = "2026-04-02", start = "00:30", end = "07:30", rhr = 60.0),
                HeartTestFixtures.night(ymd = "2026-04-03", start = "00:30", end = "07:30", rhr = 58.0),
            ),
        )
        val res = computeHrZones(List(20) { 125.0 }, summary)
        assertEquals(CardState.Ready, res.state)
        assertEquals(HrZoneMethod.KARVONEN_HRR, res.method)
        assertEquals(58.0, res.restingHrUsed!!, 1e-9)
        assertEquals(122.5, res.zones[1].minBpm!!, 1e-9)
        assertEquals(20, res.zones[1].count) // 125 bpm sits in Z1 (122.5..135.4)
    }
}
