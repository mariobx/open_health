package md.thomas.openoura.cards.rhythm

import md.thomas.openoura.aggregations.extractRawTelemetry
import md.thomas.openoura.aggregations.fitCosinor24h
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.rhythm.RhythmTestFixtures.HrBinSpec
import md.thomas.openoura.cards.rhythm.RhythmTestFixtures.UTC
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sqrt

class RhythmClocksEngineTest {

    // ── RhythmMath: Circular Stats, General Cosinor & Formatters ─────────────────────────────

    @Test
    fun circularHourStatsHandlesIdenticalCrossMidnightAndOppositeAngles() {
        // Identical hours -> R = 1.0, SD = 0.0
        val same = computeCircularHourStats(listOf(14.0, 14.0, 14.0, 14.0))
        assertEquals(4, same.count)
        assertEquals(14.0, same.meanHour!!, 1e-9)
        assertEquals(1.0, same.resultantLengthR, 1e-9)
        assertEquals(0.0, same.circularSdHours!!, 1e-9)

        // Cross-midnight 23:00 and 01:00 -> circular mean 00:00, R = cos(15 deg), exact Batschelet SD
        val cross = computeCircularHourStats(listOf(23.0, 1.0))
        val expectedR = cos(PI / 12.0) // cos(15 degrees)
        val expectedSdH = (24.0 / (2.0 * PI)) * sqrt(-2.0 * ln(expectedR))
        assertEquals(0.0, cross.meanHour!!, 1e-9)
        assertEquals(expectedR, cross.resultantLengthR, 1e-9)
        assertEquals(expectedSdH, cross.circularSdHours!!, 1e-9)

        // Exact opposite hours (06:00 and 18:00) -> R = 0.0, undefined mean and SD
        val opp = computeCircularHourStats(listOf(6.0, 18.0))
        assertEquals(0.0, opp.resultantLengthR, 1e-9)
        assertNull(opp.meanHour)
        assertNull(opp.circularSdHours)

        // Non-finite filtered safely
        val empty = computeCircularHourStats(listOf(Double.NaN, Double.POSITIVE_INFINITY))
        assertEquals(0, empty.count)
        assertNull(empty.meanHour)
    }

    @Test
    fun signedAndForwardCircularDifferencesWrapCorrectlyAcrossMidnight() {
        assertEquals(2.0, signedCircularDiffHours(23.0, 1.0), 1e-9)
        assertEquals(-2.0, signedCircularDiffHours(1.0, 23.0), 1e-9)
        assertEquals(12.0, signedCircularDiffHours(3.0, 15.0), 1e-9)
        assertEquals(0.0, signedCircularDiffHours(24.0, 0.0), 1e-9)

        assertEquals(12.0, forwardClockDiffHours(3.0, 15.0), 1e-9)
        assertEquals(2.0, forwardClockDiffHours(23.0, 1.0), 1e-9)
        assertEquals(22.0, forwardClockDiffHours(1.0, 23.0), 1e-9)
    }

    @Test
    fun generalCosinorMatchesExact24hAndRecoversFromIncompleteClock() {
        // y(t) = 68 + 12 * cos(2*pi*(t - 15.5)/24)
        val full24 = List(24) { h -> 68.0 + 12.0 * cos(2.0 * PI * (h - 15.5) / 24.0) }
        val refFit = fitCosinor24h(full24)!!
        val map24 = full24.indices.associateWith { full24[it] }
        val gen24 = fitGeneralCosinor24h(map24)!!

        assertEquals(refFit.mesor, gen24.mesor, 1e-9)
        assertEquals(refFit.amplitude, gen24.amplitude, 1e-9)
        assertEquals(refFit.acrophaseHour, gen24.acrophaseHour, 1e-9)
        assertEquals(refFit.rSquared!!, gen24.rSquared!!, 1e-9)

        // Drop 4 charging hours (7, 8, 9, 10) -> 20 hours remaining, exact OLS still recovers parameters
        val partial20 = map24.filterKeys { it !in 7..10 }
        val gen20 = fitGeneralCosinor24h(partial20)!!
        assertEquals(68.0, gen20.mesor, 1e-6)
        assertEquals(12.0, gen20.amplitude, 1e-6)
        assertEquals(15.5, gen20.acrophaseHour, 1e-6)
        assertEquals(1.0, gen20.rSquared!!, 1e-6)

        // Fewer than 3 observations -> null
        assertNull(fitGeneralCosinor24h(mapOf(0 to 60.0, 12 to 80.0)))
    }

    @Test
    fun formattersAndSingularPluralGateProduceCleanStrings() {
        assertEquals("00:00", formatClockHm(0.0))
        assertEquals("14:30", formatClockHm(14.5))
        assertEquals("--:--", formatClockHm(null))
        assertEquals("--:--", formatClockHm(Double.NaN))
        assertEquals("+45m", formatSignedMinutes(45.0))
        assertEquals("-1h 15m", formatSignedMinutes(-75.0))
        assertEquals("0m", formatSignedMinutes(-0.1))
        assertEquals("+1.8°F", formatSignedDeltaF(1.8))
        assertEquals("-0.5°F", formatSignedDeltaF(-0.5))

        val oneLeft = rhythmGate("weekday night", "weekday nights", have = 2, need = 3) as CardState.NeedsData
        assertEquals("weekday night", oneLeft.what)
        assertEquals(1, oneLeft.remaining)
        val twoLeft = rhythmGate("weekday night", "weekday nights", have = 1, need = 3) as CardState.NeedsData
        assertEquals("weekday nights", twoLeft.what)
        assertEquals(CardState.Ready, rhythmGate("weekday night", "weekday nights", have = 3, need = 3))
    }

    // ── 1. 24-Hour Heart Rate Clock ──────────────────────────────────────────────────────────

    @Test
    fun hrClockEmptyAndBelowGateReturnNeedsData() {
        val empty = computeHrClockSummary(null)
        assertTrue(empty.state is CardState.NeedsData)
        assertEquals(0, empty.populatedHours)

        val twoHoursJson = RhythmTestFixtures.hourlyHrJson(
            listOf(
                HrBinSpec("2026-04-01", 10, 68.0),
                HrBinSpec("2026-04-01", 11, 74.0),
            )
        )
        val below = computeHrClockSummary(twoHoursJson)
        val need = below.state as CardState.NeedsData
        assertEquals(2, need.have)
        assertEquals(HR_CLOCK_MIN_HOURS, need.need)
        assertEquals("clock hour of heart rate", need.what)
    }

    @Test
    fun hrClockReadyAtGateAndComputesMultiDayPeakLowestAndSwing() {
        val json = RhythmTestFixtures.hourlyHrJson(
            listOf(
                HrBinSpec("2026-04-01", 3, 50.0, min = 46.0, max = 54.0),
                HrBinSpec("2026-04-02", 3, 54.0, min = 48.0, max = 58.0), // hour 3 median = 52
                HrBinSpec("2026-04-01", 12, 70.0),
                HrBinSpec("2026-04-01", 16, 82.0),
                HrBinSpec("2026-04-02", 16, 86.0), // hour 16 median = 84
            )
        )
        val res = computeHrClockSummary(json)
        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.populatedHours)
        assertEquals(2, res.observedDays)
        assertEquals(16, res.peakHour)
        assertEquals(3, res.lowestHour)
        assertEquals(84.0, res.peakMedianBpm!!, 1e-9)
        assertEquals(52.0, res.lowestMedianBpm!!, 1e-9)
        assertEquals(32.0, res.diurnalSwingBpm!!, 1e-9)
    }

    // ── 2. 24-Hour Activity Clock ────────────────────────────────────────────────────────────

    @Test
    fun activityClockGatesAtTwoDaysAndFindsPeakAndQuietestHour() {
        val empty = computeActivityClockSummary(Summary())
        assertTrue(empty.state is CardState.NeedsData)

        val base = LocalDate.of(2026, 4, 1)
        val profile = RhythmTestFixtures.cosineProfile96(mesor = 2.0, amplitude = 1.2, acrophaseHour = 14.0)

        val oneDay = computeActivityClockSummary(
            Summary(activityProfile = mapOf(base.toString() to profile))
        )
        val need = oneDay.state as CardState.NeedsData
        assertEquals(1, need.have)
        assertEquals(ACTIVITY_CLOCK_MIN_DAYS, need.need)

        val twoDays = computeActivityClockSummary(
            Summary(activityProfile = RhythmTestFixtures.repeatedActivityProfiles(base, 2) { profile })
        )
        assertEquals(CardState.Ready, twoDays.state)
        assertEquals(2, twoDays.profileDays)
        assertEquals(24, twoDays.populatedHours)
        assertEquals(14, twoDays.peakHour)
        assertEquals(2, twoDays.quietestHour)
        assertEquals(3.2, twoDays.peakMedianMet!!, 1e-6)
        assertEquals(0.8, twoDays.quietMedianMet!!, 1e-6)
    }

    // ── 3. 24-Hour Skin Temperature Rhythm (Kräuchi 2007) ────────────────────────────────────

    @Test
    fun tempClockConvertsToFahrenheitComputesEveningRiseAndFiltersInvalid() {
        // Empty and below gate (3 hours)
        assertTrue(computeCircadianTempProfile(emptyList(), UTC).state is CardState.NeedsData)
        val threeHours = listOf(
            RhythmTestFixtures.utcUnix(2026, 4, 1, 10) to 33.0,
            RhythmTestFixtures.utcUnix(2026, 4, 1, 11) to 33.5,
            RhythmTestFixtures.utcUnix(2026, 4, 1, 12) to 34.0,
        )
        val below = computeCircadianTempProfile(threeHours, UTC)
        assertEquals(3, (below.state as CardState.NeedsData).have)

        // Realistic distal skin temp pattern: cooler daytime (32.0 C = 89.6 F), warmer evening/night (35.5 C = 95.9 F)
        val samples = listOf(
            RhythmTestFixtures.utcUnix(2026, 4, 1, 10) to 32.0,
            RhythmTestFixtures.utcUnix(2026, 4, 1, 14) to 31.5, // coolest trough = 88.7 F
            RhythmTestFixtures.utcUnix(2026, 4, 1, 22) to 35.5, // night
            RhythmTestFixtures.utcUnix(2026, 4, 2, 2) to 36.0,  // warmest peak = 96.8 F
            // Out-of-bounds and NaN readings must be ignored
            RhythmTestFixtures.utcUnix(2026, 4, 1, 16) to 15.0,
            RhythmTestFixtures.utcUnix(2026, 4, 1, 17) to 46.0,
            RhythmTestFixtures.utcUnix(2026, 4, 1, 18) to Double.NaN,
            0L to 35.0,
        )
        val res = computeCircadianTempProfile(samples, UTC)
        assertEquals(CardState.Ready, res.state)
        assertEquals(4, res.populatedHours)
        assertEquals(4, res.totalSamples)
        assertEquals(2, res.peakHour)
        assertEquals(14, res.troughHour)
        assertEquals(Units.cToF(36.0), res.peakMedianF!!, 1e-9)
        assertEquals(Units.cToF(31.5), res.troughMedianF!!, 1e-9)
        assertEquals(Units.deltaCToF(4.5), res.diurnalRangeF!!, 1e-9)

        // Night mean (hours 22 & 2): mean(35.5, 36.0) C = 35.75 C; Day mean (hours 10 & 14): mean(32.0, 31.5) C = 31.75 C
        // Evening vasodilation rise = +4.0 C = +7.2 F
        assertEquals(Units.deltaCToF(4.0), res.eveningRiseF!!, 1e-9)
    }

    @Test
    fun tempClockRespectsTimezoneEqualDayWeightingAndRawRingEvents() {
        // Day 1 has 10 burst readings of 32.0 C at UTC hour 14; Day 2 has 1 reading of 34.0 C at UTC hour 14.
        // Equal-weight daily-hour median must average 32.0 and 34.0 -> 33.0 C (NOT 32.0 C!).
        val burst = List(10) { i -> (RhythmTestFixtures.utcUnix(2026, 4, 1, 14) + i * 60L) to 32.0 } +
            listOf(
                RhythmTestFixtures.utcUnix(2026, 4, 2, 14) to 34.0,
                RhythmTestFixtures.utcUnix(2026, 4, 1, 15) to 33.0,
                RhythmTestFixtures.utcUnix(2026, 4, 1, 16) to 33.0,
                RhythmTestFixtures.utcUnix(2026, 4, 1, 17) to 33.0,
            )
        val utcRes = computeCircadianTempProfile(burst, UTC)
        assertEquals(Units.cToF(33.0), utcRes.buckets[14].medianF!!, 1e-9)
        assertEquals(2, utcRes.buckets[14].dayCount)
        assertEquals(11, utcRes.buckets[14].sampleCount)

        // Shift to America/New_York (EDT = UTC-4 in April): UTC 14:00 maps to local hour 10!
        val nyRes = computeCircadianTempProfile(burst, ZoneId.of("America/New_York"))
        assertEquals(Units.cToF(33.0), nyRes.buckets[10].medianF!!, 1e-9)
        assertNull(nyRes.buckets[14].medianF)

        // End-to-end from EventStore.Ev tag 70 + extractRawTelemetry
        val baseUnix = RhythmTestFixtures.utcUnix(2026, 4, 5, 18) // 18:00 UTC
        val events = RhythmTestFixtures.rawTempEvents(
            baseUnix = baseUnix,
            hourlyTempsC = listOf(
                0 to listOf(31.0, 34.0), // 18:00 -> warmest thermistor 34.0 C
                1 to listOf(34.5),       // 19:00
                2 to listOf(35.0),       // 20:00
                3 to listOf(35.5),       // 21:00
            ),
        )
        val telemetry = extractRawTelemetry(events)
        val fromRaw = computeCircadianTempProfile(telemetry.tempsC, UTC)
        assertEquals(CardState.Ready, fromRaw.state)
        assertEquals(21, fromRaw.peakHour)
        assertEquals(Units.cToF(35.5), fromRaw.peakMedianF!!, 1e-9)
    }

    // ── 4. Activity Cosinor Fit (Refinetti 2007) ─────────────────────────────────────────────

    @Test
    fun activityCosinorGatesAtTwoFullDaysAndRecoversExactParameters() {
        val base = LocalDate.of(2026, 4, 1)
        val profile = RhythmTestFixtures.cosineProfile96(mesor = 1.8, amplitude = 1.1, acrophaseHour = 15.0)

        val oneDay = computeActivityCosinorCard(Summary(activityProfile = mapOf(base.toString() to profile)))
        assertEquals(1, (oneDay.state as CardState.NeedsData).have)

        val twoDays = computeActivityCosinorCard(
            Summary(activityProfile = RhythmTestFixtures.repeatedActivityProfiles(base, 2) { profile })
        )
        assertEquals(CardState.Ready, twoDays.state)
        assertEquals(1.8, twoDays.fit!!.mesor, 1e-9)
        assertEquals(1.1, twoDays.fit!!.amplitude, 1e-9)
        assertEquals(15.0, twoDays.fit!!.acrophaseHour, 1e-9)
        assertEquals(3.0, twoDays.bathyphaseHour!!, 1e-9)
        assertEquals(1.0, twoDays.fit!!.rSquared!!, 1e-9)
    }

    // ── 5. Heart Rate Cosinor (Refinetti 2007 + Bowman 2021) ─────────────────────────────────

    @Test
    fun hrCosinorGatesOnHoursAndClockBlocks() {
        // 17 hours -> NeedsData (17/18)
        val bins17 = (0 until 17).map { h -> HrBinSpec("2026-04-01", h, 60.0 + h) }
        val res17 = computeHrCosinor(RhythmTestFixtures.hourlyHrJson(bins17), Summary())
        val need17 = res17.state as CardState.NeedsData
        assertEquals(17, need17.have)
        assertEquals(HR_COSINOR_MIN_HOURS, need17.need)

        // 18 hours all in 06..23 (missing overnight 00..05 block) -> gated on 4 six-hour blocks!
        val binsDayOnly = (6..23).map { h -> HrBinSpec("2026-04-01", h, 65.0 + 10.0 * cos(2.0 * PI * (h - 15) / 24.0)) }
        val resDayOnly = computeHrCosinor(RhythmTestFixtures.hourlyHrJson(binsDayOnly), Summary())
        val needBlock = resDayOnly.state as CardState.NeedsData
        assertEquals(18, resDayOnly.populatedHours)
        assertEquals(3, needBlock.have)
        assertEquals(HR_COSINOR_REQUIRED_BLOCKS, needBlock.need)
        assertNull(resDayOnly.fit)
    }

    @Test
    fun hrCosinorRecoversFull24hIncomplete20hAndCardiacActivityLag() {
        // HR peaks at 16:00 (nadir at 04:00), MESOR = 66 bpm, amplitude = 10 bpm
        val hrBins24 = (0 until 24).map { h ->
            val bpm = 66.0 + 10.0 * cos(2.0 * PI * (h - 16.0) / 24.0)
            HrBinSpec("2026-04-01", h, bpm)
        }
        // Activity peaks at 14:30 -> cardiac lag = +90 min after activity!
        val actProfile = RhythmTestFixtures.cosineProfile96(mesor = 2.0, amplitude = 1.0, acrophaseHour = 14.5)
        val summary = Summary(activityProfile = mapOf("2026-04-01" to actProfile))

        val res24 = computeHrCosinor(RhythmTestFixtures.hourlyHrJson(hrBins24), summary)
        assertEquals(CardState.Ready, res24.state)
        assertEquals(66.0, res24.fit!!.mesor, 1e-6)
        assertEquals(10.0, res24.fit!!.amplitude, 1e-6)
        assertEquals(20.0, res24.peakToTroughBpm!!, 1e-6)
        assertEquals(16.0, res24.acrophaseHour!!, 1e-6)
        assertEquals(4.0, res24.nadirHour!!, 1e-6)
        assertEquals(1.0, res24.fit!!.rSquared!!, 1e-6)
        assertEquals(90.0, res24.cardiacVsActivityLagMin!!, 1e-4)

        // Drop 4 hours (2, 8, 14, 20 — 1 per block) -> 20 hours across all 4 blocks still recovers exactly!
        val hrBins20 = hrBins24.filter { it.hour !in setOf(2, 8, 14, 20) }
        val res20 = computeHrCosinor(RhythmTestFixtures.hourlyHrJson(hrBins20), summary)
        assertEquals(CardState.Ready, res20.state)
        assertEquals(20, res20.populatedHours)
        assertEquals(16.0, res20.acrophaseHour!!, 1e-5)
        assertEquals(4.0, res20.nadirHour!!, 1e-5)
        assertEquals(66.0, res20.fit!!.mesor, 1e-5)
    }

    // ── 6. Biphasic 12-Hour Harmonic Rhythm (Cornelissen 2014 + Monk 2005) ──────────────────

    @Test
    fun biphasicHarmonicSeparatesPureUnimodalFromPostLunchDipAndObeysParseval() {
        val base = LocalDate.of(2026, 4, 1)

        // Below gate (2 days)
        val pure24 = RhythmTestFixtures.cosineProfile96(2.0, 1.2, 14.0)
        val below = computeBiphasicHarmonic(
            Summary(activityProfile = RhythmTestFixtures.repeatedActivityProfiles(base, 2) { pure24 })
        )
        assertEquals(2, (below.state as CardState.NeedsData).have)

        // Pure 24h cosine (3 days): amp12 == 0, r2Circadian == 1.0, single peak, no midday dip
        val uni = computeBiphasicHarmonic(
            Summary(activityProfile = RhythmTestFixtures.repeatedActivityProfiles(base, 3) { pure24 })
        )
        assertEquals(CardState.Ready, uni.state)
        assertEquals(1.2, uni.amp24!!, 1e-9)
        assertEquals(0.0, uni.amp12!!, 1e-9)
        assertEquals(1.0, uni.r2Circadian!!, 1e-9)
        assertEquals(0.0, uni.r2Harmonic12!!, 1e-9)
        assertEquals(1.0, uni.r2Combined!!, 1e-9)
        assertNull(uni.middayDipHour)
        assertEquals("single peak", uni.patternLabel)

        // Strong biphasic signal: 24h peak at 14:00 (amp 1.0) + 12h harmonic peaking at 08:00 & 20:00 (trough at 14:00, amp 0.8)
        val biProfile = RhythmTestFixtures.harmonicProfile96(
            mesor = 2.0,
            amp24 = 1.0,
            acro24 = 14.0,
            amp12 = 0.8,
            acro12 = 8.0, // 12h cosine peaks at 08:00 and 20:00, troughs at 02:00 and 14:00!
        )
        val bi = computeBiphasicHarmonic(
            Summary(activityProfile = RhythmTestFixtures.repeatedActivityProfiles(base, 3) { biProfile })
        )
        assertEquals(CardState.Ready, bi.state)
        assertEquals(1.0, bi.amp24!!, 1e-9)
        assertEquals(0.8, bi.amp12!!, 1e-9)
        assertEquals(0.8, bi.harmonicRatio!!, 1e-9)
        // Exact Parseval decomposition: R^2_24 + R^2_12 == R^2_combined == 1.0
        assertEquals(1.0, bi.r2Combined!!, 1e-9)
        assertEquals(bi.r2Combined!!, bi.r2Circadian!! + bi.r2Harmonic12!!, 1e-9)
        assertNotNull(bi.middayDipHour)
        assertEquals(14.0, bi.middayDipHour!!, 0.25)
        assertEquals("biphasic", bi.patternLabel)
        assertTrue(bi.morningPeakHour!! in 7.0..12.0)
        assertTrue(bi.eveningPeakHour!! in 16.0..21.5)

        // Constant profile does not divide by zero
        val flat = List(96) { 1.0 }
        val flatRes = computeBiphasicHarmonic(
            Summary(activityProfile = RhythmTestFixtures.repeatedActivityProfiles(base, 3) { flat })
        )
        assertNull(flatRes.r2Combined)
        assertNull(flatRes.harmonicRatio)
    }

    // ── 7. Circadian Phase Alignment ─────────────────────────────────────────────────────────

    @Test
    fun phaseAlignmentGatesOnBothNightsAndActivityAndComputesPhaseAngles() {
        val mon = LocalDate.of(2026, 4, 6)
        // 3 nights sleeping 23:00 -> 07:00 (midpoint 03:00)
        val nights = (0 until 3).map { i ->
            RhythmTestFixtures.night(mon.plusDays(i.toLong()), "23:00", "07:00", 8.0)
        }
        // Only 2 nights -> gated on nights
        val needNights = computePhaseAlignment(Summary(nights = nights.take(2)), null)
        assertEquals("night with sleep timing", (needNights.state as CardState.NeedsData).what)

        // 3 nights, 2 activity days -> gated on activity days
        val actProfile = RhythmTestFixtures.cosineProfile96(2.0, 1.2, 14.5) // peak 14:30, trough 02:30
        val needAct = computePhaseAlignment(
            Summary(
                nights = nights,
                activityProfile = RhythmTestFixtures.repeatedActivityProfiles(mon, 2) { actProfile },
            ),
            null,
        )
        assertEquals("full 24h activity day", (needAct.state as CardState.NeedsData).what)

        // 3 nights + 3 activity days + 24h HR (nadir at 03:30)
        val hrBins = (0 until 24).map { h ->
            HrBinSpec("2026-04-06", h, 65.0 + 10.0 * cos(2.0 * PI * (h - 15.5) / 24.0)) // peak 15:30, nadir 03:30
        }
        val ready = computePhaseAlignment(
            Summary(
                nights = nights,
                activityProfile = RhythmTestFixtures.repeatedActivityProfiles(mon, 3) { actProfile },
            ),
            RhythmTestFixtures.hourlyHrJson(hrBins),
        )
        assertEquals(CardState.Ready, ready.state)
        assertEquals(3.0, ready.sleepMidpointHour!!, 1e-6)
        assertEquals(14.5, ready.activityAcrophaseHour!!, 1e-6)
        assertEquals(11.5, ready.sleepToActivityAngleH!!, 1e-6)
        assertEquals("aligned", ready.alignmentLabel)
        assertEquals(3.5, ready.hrNadirHour!!, 1e-6)
        assertEquals(30.0, ready.hrNadirVsSleepOffsetMin!!, 1e-4)

        // Late evening peak (18:00 vs sleep mid 03:00 -> 15.0h -> "late peak")
        val lateAct = RhythmTestFixtures.cosineProfile96(2.0, 1.2, 18.0)
        val lateRes = computePhaseAlignment(
            Summary(
                nights = nights,
                activityProfile = RhythmTestFixtures.repeatedActivityProfiles(mon, 3) { lateAct },
            ),
            null,
        )
        assertEquals(15.0, lateRes.sleepToActivityAngleH!!, 1e-6)
        assertEquals("late peak", lateRes.alignmentLabel)
    }
}
