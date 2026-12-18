package md.thomas.openoura.cards.heart

import md.thomas.openoura.aggregations.RawRingTelemetry
import md.thomas.openoura.aggregations.decodeHourlyHr
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.Cardio
import md.thomas.openoura.data.Fitness
import md.thomas.openoura.data.Profile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class HeartNightFitnessEngineTest {

    // ── 10. Resting Heart Rate Level & NHANES Norms (Ostchega 2011) ──────────────────────────

    @Test
    fun restingHrEmptyInputNeedsOneNight() {
        val res = computeRestingHrHistory(HeartTestFixtures.summary())
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(0, (res.state as CardState.NeedsData).have)
        assertEquals(1, (res.state as CardState.NeedsData).need)
        assertNull(res.latestRhrBpm)
        assertNull(res.nhanesPercentile)
    }

    @Test
    fun restingHrSingleNightExactlyAtGateAndPicksLongestPrimaryNight() {
        // Two sleep sessions waking on 2026-04-10: a 1.5h nap (rhr=64) and an 8h main night (rhr=55)
        val summary = HeartTestFixtures.summary(
            nights = listOf(
                HeartTestFixtures.night(ymd = "2026-04-10", start = "14:00", end = "15:30", inBedH = 1.5, rhr = 64.0),
                HeartTestFixtures.night(ymd = "2026-04-09", start = "23:00", end = "07:00", inBedH = 8.0, rhr = 55.0),
            ),
            profile = Profile(age = 35.0, sex = "M"),
        )
        val res = computeRestingHrHistory(summary)

        assertEquals(CardState.Ready, res.state)
        assertEquals(1, res.nightCount)
        assertEquals(55.0, res.latestRhrBpm!!, 1e-9)
        assertEquals(55.0, res.medianRhrBpm!!, 1e-9)
        // Ostchega 2011 Men 20-39: exact p10 = 55 bpm!
        assertEquals(10.0, res.nhanesPercentile!!, 1e-6)
        assertNull(res.slopeBpmPer30d) // needs 7+ nights
    }

    @Test
    fun restingHrMultiNightHistoryMedianSlopeAndNhanesPercentile() {
        // 10 consecutive nights dropping linearly by -0.5 bpm/day (from 60.0 to 55.5) -> slope = -15 bpm/30d
        val base = LocalDate.of(2026, 4, 1)
        val nights = (0 until 10).map { i ->
            HeartTestFixtures.night(
                ymd = base.plusDays(i.toLong()).toString(),
                start = "00:30",
                end = "07:30",
                inBedH = 7.0,
                rhr = 60.0 - i * 0.5,
            )
        }
        val summary = HeartTestFixtures.summary(nights = nights, profile = Profile(age = 35.0, sex = "F"))
        val res = computeRestingHrHistory(summary)

        assertEquals(CardState.Ready, res.state)
        assertEquals(10, res.nightCount)
        assertEquals(55.5, res.latestRhrBpm!!, 1e-9)
        assertEquals(57.75, res.medianRhrBpm!!, 1e-9)
        assertEquals(-15.0, res.slopeBpmPer30d!!, 1e-6)
        // Ostchega 2011 Women 20-39: p5=57, p10=61 -> median 57.75 interpolates to 5 + (0.75/4)*5 = 5.9375
        assertEquals(5.9375, res.nhanesPercentile!!, 1e-4)
    }

    @Test
    fun restingHrFiltersNaNNegativeAndOutOfRangeNights() {
        val summary = HeartTestFixtures.summary(
            nights = listOf(
                HeartTestFixtures.night(ymd = "2026-04-01", start = "01:00", end = "08:00", rhr = Double.NaN),
                HeartTestFixtures.night(ymd = "2026-04-02", start = "01:00", end = "08:00", rhr = -10.0),
                HeartTestFixtures.night(ymd = "2026-04-03", start = "01:00", end = "08:00", rhr = 250.0),
                HeartTestFixtures.night(ymd = "2026-04-04", start = "01:00", end = "08:00", rhr = 61.0),
            ),
            profile = Profile(age = 45.0, sex = "M"),
        )
        val res = computeRestingHrHistory(summary)
        assertEquals(CardState.Ready, res.state)
        assertEquals(1, res.nightCount)
        assertEquals(61.0, res.latestRhrBpm!!, 1e-9)
        // Men 40-59 exact p25 = 61 bpm
        assertEquals(25.0, res.nhanesPercentile!!, 1e-6)
    }

    // ── 11. Nocturnal HR Dipping (O'Brien 1988 / Ben-Dov 2007) ───────────────────────────────

    @Test
    fun nocturnalDipEmptyAndUnmatchedGateCorrectly() {
        val empty = computeNocturnalHrDip(HeartTestFixtures.summary(), null, RawRingTelemetry.EMPTY)
        assertTrue(empty.state is CardState.NeedsData)
        assertEquals(0, (empty.state as CardState.NeedsData).have)

        // Night present, but only 1 daytime hourly bin (below MIN_DAYTIME_HOURS_FOR_MATCH = 2)
        val summary = HeartTestFixtures.summary(
            nights = listOf(HeartTestFixtures.night(ymd = "2026-04-09", start = "23:00", end = "07:00", rhr = 56.0)),
        )
        val hourly = decodeHourlyHr(HeartTestFixtures.hourlyHrJson(listOf(Triple("2026-04-10", 12, 70.0))))
        val unmet = computeNocturnalHrDip(summary, hourly, RawRingTelemetry.EMPTY)
        assertTrue(unmet.state is CardState.NeedsData)
        assertEquals(1, (unmet.state as CardState.NeedsData).have)
        assertEquals(2, (unmet.state as CardState.NeedsData).need)
    }

    @Test
    fun nocturnalDipCrossMidnightWakeDatePairsWithDaytimeBins() {
        // Sleep starts 2026-04-09 23:00 -> wakes 2026-04-10 07:00 (wake date = 2026-04-10)
        // Sleeping mean HR = 60 bpm; daytime bins on 2026-04-10 (hours 10, 14, 18) mean = 75 bpm
        // Exact dip = (75 - 60) / 75 * 100 = 20.0% ("typical dip")
        val summary = HeartTestFixtures.summary(
            nights = listOf(
                HeartTestFixtures.night(
                    ymd = "2026-04-09",
                    start = "23:00",
                    end = "07:00",
                    hrSeries = listOf(64.0, 60.0, 56.0, 58.0, 60.0, 62.0), // exact mean 60.0
                )
            )
        )
        val hourly = decodeHourlyHr(
            HeartTestFixtures.hourlyHrJson(
                listOf(
                    Triple("2026-04-10", 3, 52.0),  // night hour -> excluded from daytime!
                    Triple("2026-04-10", 10, 72.0),
                    Triple("2026-04-10", 14, 78.0),
                    Triple("2026-04-10", 18, 75.0),
                )
            )
        )
        val res = computeNocturnalHrDip(summary, hourly, RawRingTelemetry.EMPTY)

        assertEquals(CardState.Ready, res.state)
        assertTrue(res.isDateMatched)
        assertEquals(1, res.pairCount)
        assertEquals(75.0, res.meanDaytimeBpm!!, 1e-9)
        assertEquals(60.0, res.meanSleepingBpm!!, 1e-9)
        assertEquals(15.0, res.meanDropBpm!!, 1e-9)
        assertEquals(20.0, res.latestDipPct!!, 1e-9)
        assertEquals("typical dip", res.dipPattern)
    }

    @Test
    fun nocturnalDipClassifiesReverseBluntedTypicalAndDeepDip() {
        fun dipFor(dayHr: Double, sleepHr: Double): String {
            val s = HeartTestFixtures.summary(
                nights = listOf(HeartTestFixtures.night(ymd = "2026-04-10", start = "01:00", end = "07:00", rhr = sleepHr))
            )
            val h = decodeHourlyHr(
                HeartTestFixtures.hourlyHrJson(
                    listOf(Triple("2026-04-10", 10, dayHr), Triple("2026-04-10", 14, dayHr))
                )
            )
            return computeNocturnalHrDip(s, h, RawRingTelemetry.EMPTY).dipPattern!!
        }

        assertEquals("reverse dip", dipFor(dayHr = 70.0, sleepHr = 74.0)) // -5.7%
        assertEquals("blunted dip", dipFor(dayHr = 70.0, sleepHr = 65.0)) // +7.1%
        assertEquals("typical dip", dipFor(dayHr = 80.0, sleepHr = 68.0)) // +15.0%
        assertEquals("deep dip", dipFor(dayHr = 80.0, sleepHr = 60.0))    // +25.0%
    }

    @Test
    fun nocturnalDipAggregateFallbackWhenDatesDoNotOverlap() {
        val summary = HeartTestFixtures.summary(
            nights = listOf(HeartTestFixtures.night(ymd = "2026-04-01", start = "01:00", end = "07:00", rhr = 56.0)),
        )
        val telemetry = RawRingTelemetry(hrBpmSamples = List(25) { 70.0 })
        val res = computeNocturnalHrDip(summary, null, telemetry)

        assertEquals(CardState.Ready, res.state)
        assertFalse(res.isDateMatched)
        assertEquals(20.0, res.meanDipPct!!, 1e-9) // (70 - 56) / 70 = 20%
        assertEquals("typical dip", res.dipPattern)
    }

    // ── 12. Nocturnal HR Curve & Nadir Timing (Trinder 2001 / Boudreau 2013) ─────────────────

    @Test
    fun nocturnalCurveEmptyAndShortTraceGateCorrectly() {
        val empty = computeNocturnalHrCurve(HeartTestFixtures.summary())
        assertTrue(empty.state is CardState.NeedsData)

        // Only 5 valid samples (below NOCTURNAL_CURVE_MIN_SAMPLES = 6)
        val shortSummary = HeartTestFixtures.summary(
            nights = listOf(
                HeartTestFixtures.night(ymd = "2026-04-10", hrSeries = listOf(64.0, 60.0, 56.0, 58.0, 62.0))
            )
        )
        val shortRes = computeNocturnalHrCurve(shortSummary)
        assertTrue(shortRes.state is CardState.NeedsData)
        assertEquals(0, (shortRes.state as CardState.NeedsData).have)
    }

    @Test
    fun nocturnalCurveClassifiesHammockWithExactCrossMidnightNadirClock() {
        // Sleep 23:00 -> 07:00 (8.0h exact duration).
        // 9 points -> index 4 is exactly 50% in -> 23:00 + 4h = 03:00!
        // Drops from 66 down to 52 at mid-night, rises back to 62 by wake -> classic "hammock"!
        val trace = listOf(66.0, 60.0, 56.0, 54.0, 52.0, 54.0, 57.0, 60.0, 62.0)
        val summary = HeartTestFixtures.summary(
            nights = listOf(
                HeartTestFixtures.night(ymd = "2026-04-09", start = "23:00", end = "07:00", inBedH = 8.0, hrSeries = trace)
            )
        )
        val res = computeNocturnalHrCurve(summary)

        assertEquals(CardState.Ready, res.state)
        assertEquals(50.0, res.nadirProgressPct!!, 1e-9)
        assertEquals("03:00", res.nadirClockLabel)
        assertEquals(52.0, res.nadirBpm!!, 1e-9)
        assertEquals("hammock", res.shape)
        assertEquals(20, res.curvePoints.size)
        // First half [66,60,56,54] mean=59.0; second half [52,54,57,60,62] mean=57.0
        assertEquals(59.0, res.firstHalfMeanBpm!!, 1e-9)
        assertEquals(57.0, res.secondHalfMeanBpm!!, 1e-9)
    }

    @Test
    fun nocturnalCurveClassifiesDownwardSlopeEarlyDropAndFlat() {
        fun shapeOf(trace: List<Double>): String {
            val s = HeartTestFixtures.summary(
                nights = listOf(HeartTestFixtures.night(ymd = "2026-04-10", start = "00:00", end = "08:00", hrSeries = trace))
            )
            return computeNocturnalHrCurve(s).shape!!
        }

        // Monotonic decline -> nadir at 100% -> "downward slope"
        assertEquals("downward slope", shapeOf(listOf(72.0, 69.0, 66.0, 63.0, 60.0, 57.0, 54.0)))
        // Immediate lowest point at index 0 -> 0% (<20%) -> "early drop"
        assertEquals("early drop", shapeOf(listOf(52.0, 55.0, 58.0, 60.0, 62.0, 64.0, 66.0)))
        // Range < 4 bpm -> "flat"
        assertEquals("flat", shapeOf(listOf(60.0, 61.0, 59.0, 60.5, 61.5, 60.0, 59.5)))
    }

    @Test
    fun nocturnalCurveMultiNightBuildsMedianAndIqrEnvelopeAt3PlusNights() {
        val nights = listOf(
            HeartTestFixtures.night(ymd = "2026-04-08", start = "23:00", end = "07:00", hrSeries = listOf(64.0, 58.0, 54.0, 56.0, 58.0, 62.0)),
            HeartTestFixtures.night(ymd = "2026-04-09", start = "23:00", end = "07:00", hrSeries = listOf(68.0, 62.0, 58.0, 60.0, 62.0, 66.0)),
            HeartTestFixtures.night(ymd = "2026-04-10", start = "23:00", end = "07:00", hrSeries = listOf(72.0, 66.0, 62.0, 64.0, 66.0, 70.0)),
        )
        val res = computeNocturnalHrCurve(HeartTestFixtures.summary(nights = nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.nightCount)
        assertNotNull(res.curvePoints.first().medianBpm)
        assertEquals(68.0, res.curvePoints.first().medianBpm!!, 1e-9)
        assertEquals(66.0, res.curvePoints.first().p25Bpm!!, 1e-9)
        assertEquals(70.0, res.curvePoints.first().p75Bpm!!, 1e-9)
    }

    // ── 13. VO2max Cardiovascular Fitness vs FRIEND Registry (Kaminsky 2015) ─────────────────

    @Test
    fun vo2MaxEmptyAndInvalidValuesGateCleanly() {
        val empty = computeVo2MaxFitness(HeartTestFixtures.summary())
        assertTrue(empty.state is CardState.NeedsData)
        assertNull(empty.vo2Max)

        val invalid = computeVo2MaxFitness(HeartTestFixtures.summary(fitness = Fitness(vo2max = Double.NaN)))
        assertTrue(invalid.state is CardState.NeedsData)

        val negative = computeVo2MaxFitness(HeartTestFixtures.summary(fitness = Fitness(vo2max = -12.0)))
        assertTrue(negative.state is CardState.NeedsData)
    }

    @Test
    fun vo2MaxFriendRegistryExactKnotsAndLinearInterpolationMenAndWomen() {
        // Men 30-39 FRIEND knots: p50 = 42.4, p75 = 49.2, p90 = 56.5
        val manMedian = computeVo2MaxFitness(
            HeartTestFixtures.summary(profile = Profile(age = 34.0, sex = "M"), fitness = Fitness(vo2max = 42.4))
        )
        assertEquals(CardState.Ready, manMedian.state)
        assertEquals(50.0, manMedian.percentile!!, 1e-6)
        assertEquals("good", manMedian.tier)
        assertEquals(42.4 / 3.5, manMedian.maxMets!!, 1e-9)

        // Halfway between p50 (42.4) and p75 (49.2) = 45.8 -> exact 62.5th percentile!
        val manMid = computeVo2MaxFitness(
            HeartTestFixtures.summary(profile = Profile(age = 34.0, sex = "M"), fitness = Fitness(vo2max = 45.8))
        )
        assertEquals(62.5, manMid.percentile!!, 1e-6)

        // Women 40-49 FRIEND knots: p90 = 38.4 -> "superior"
        val womanSup = computeVo2MaxFitness(
            HeartTestFixtures.summary(profile = Profile(age = 44.0, sex = "F"), fitness = Fitness(vo2max = 38.4))
        )
        assertEquals(90.0, womanSup.percentile!!, 1e-6)
        assertEquals("superior", womanSup.tier)
    }

    @Test
    fun vo2MaxUnknownSexAveragesMaleAndFemaleNormsAndComputesMets() {
        // 30-39 Men p50=42.4, Women p50=30.2 -> Average p50 = 36.3
        val unknown = computeVo2MaxFitness(
            HeartTestFixtures.summary(profile = Profile(age = 35.0, sex = "O"), fitness = Fitness(vo2max = 36.3))
        )
        assertEquals(CardState.Ready, unknown.state)
        assertEquals("Adults", unknown.bracket.sexLabel)
        assertEquals(36.3, unknown.bracket.p50, 1e-9)
        assertEquals(50.0, unknown.percentile!!, 1e-6)
    }

    // ── 14. Vascular Age & PWV (Arterial Stiffness Collaboration 2010) ───────────────────────

    @Test
    fun vascularAgeEmptyAndOutOfRangeGateCleanly() {
        val empty = computeVascularAgeSummary(HeartTestFixtures.summary())
        assertTrue(empty.state is CardState.NeedsData)
        assertNull(empty.vascularAgeYears)

        val bad = computeVascularAgeSummary(
            HeartTestFixtures.summary(cardio = Cardio(vascularAge = Double.NaN, pwvMs = -2.0))
        )
        assertTrue(bad.state is CardState.NeedsData)
    }

    @Test
    fun vascularAgeComputesAgeGapAndEhjPwvDecadeStanding() {
        // Age 35 -> EHJ 30-39 norm: median = 6.4 m/s, p10 = 5.2, p90 = 8.0
        val youngRes = computeVascularAgeSummary(
            HeartTestFixtures.summary(
                cardio = Cardio(vascularAge = 31.5, chronologicalAge = 35.0, pwvMs = 6.0, segments = 14)
            )
        )
        assertEquals(CardState.Ready, youngRes.state)
        assertEquals(-3.5, youngRes.ageGapYears!!, 1e-9)
        assertEquals("30-39", youngRes.ageNorm!!.ageLabel)
        assertEquals(6.4, youngRes.ageNorm!!.medianMs, 1e-9)
        assertEquals("below age median", youngRes.pwvStanding)
        assertEquals(14, youngRes.segments)

        // Elevated PWV above 90th norm (8.0 m/s for 30-39)
        val highRes = computeVascularAgeSummary(
            HeartTestFixtures.summary(
                cardio = Cardio(vascularAge = 42.0, chronologicalAge = 35.0, pwvMs = 8.8, segments = 10)
            )
        )
        assertEquals(7.0, highRes.ageGapYears!!, 1e-9)
        assertEquals("above 90th norm", highRes.pwvStanding)
    }

    @Test
    fun vascularAgeSupportsPwvOnlyOrVascularAgeOnlyGracefully() {
        val pwvOnly = computeVascularAgeSummary(
            HeartTestFixtures.summary(
                profile = Profile(age = 52.0),
                cardio = Cardio(vascularAge = null, pwvMs = 8.5),
            )
        )
        assertEquals(CardState.Ready, pwvOnly.state)
        assertNull(pwvOnly.vascularAgeYears)
        assertEquals(52.0, pwvOnly.chronologicalAgeYears!!, 1e-9)
        // EHJ 50-59 norm: median=8.1, p90=10.0 -> 8.5 is within 10th-90th norm
        assertEquals("within 10th-90th norm", pwvOnly.pwvStanding)

        val ageOnly = computeVascularAgeSummary(
            HeartTestFixtures.summary(
                profile = Profile(age = 40.0),
                cardio = Cardio(vascularAge = 37.0, pwvMs = null),
            )
        )
        assertEquals(CardState.Ready, ageOnly.state)
        assertEquals(-3.0, ageOnly.ageGapYears!!, 1e-9)
        assertNull(ageOnly.pwvStanding)
    }

    @Test
    fun nocturnalDipFallsBackToPrecedingOnsetDayWhenWakeDayHasNoDaytimeBinsYet() {
        // Just woke up on 2026-04-10 at 07:00; daytime bins exist from 2026-04-09 (preceding day)
        val summary = HeartTestFixtures.summary(
            nights = listOf(
                HeartTestFixtures.night(ymd = "2026-04-09", start = "23:00", end = "07:00", rhr = 54.0)
            )
        )
        val hourly = decodeHourlyHr(
            HeartTestFixtures.hourlyHrJson(
                listOf(
                    Triple("2026-04-09", 11, 70.0),
                    Triple("2026-04-09", 16, 74.0),
                )
            )
        )
        val res = computeNocturnalHrDip(summary, hourly, RawRingTelemetry.EMPTY)
        assertEquals(CardState.Ready, res.state)
        assertTrue(res.isDateMatched)
        assertEquals(72.0, res.meanDaytimeBpm!!, 1e-9)
        assertEquals(54.0, res.meanSleepingBpm!!, 1e-9)
        assertEquals(25.0, res.latestDipPct!!, 1e-9)
        assertEquals("deep dip", res.dipPattern)
    }

    @Test
    fun referenceTablesCoverAllAdultAgeBracketsAndSexModes() {
        // Ostchega 2011 older brackets and unknown sex
        val rhrOlder = ostchegaRhrNorms(ageYears = 82.0, sex = "M")
        assertEquals("80+", rhrOlder.ageGroupLabel)
        assertEquals(68.0, rhrOlder.p50, 1e-9)
        val rhrUnknown = ostchegaRhrNorms(ageYears = 65.0, sex = null)
        assertEquals("Adults", rhrUnknown.sexLabel)
        assertEquals((67.0 + 70.0) / 2.0, rhrUnknown.p50, 1e-9)

        // FRIEND 2015 youngest and oldest brackets
        assertEquals(48.0, friendVo2Norms(22.0, "M").p50, 1e-9)
        assertEquals(18.3, friendVo2Norms(74.0, "F").p50, 1e-9)

        // Arterial Stiffness 2010 boundary decades
        assertEquals(6.1, pwvNormForAge(24.0).medianMs, 1e-9)
        assertEquals(10.6, pwvNormForAge(75.0).medianMs, 1e-9)
    }

    @Test
    fun interpolatePercentileClampsExtremesMonotonically() {
        val knots = doubleArrayOf(20.0, 25.0, 30.0, 40.0, 50.0, 60.0, 65.0)
        assertTrue(interpolatePercentile(5.0, knots) in 1.0..5.0)
        assertTrue(interpolatePercentile(90.0, knots) in 95.0..99.0)
        assertEquals(50.0, interpolatePercentile(40.0, knots), 1e-9)
    }

    @Test
    fun cardContextIntegrationComputesAllHeartEnginesWithoutCrashingOnEmptyContext() {
        val empty = HeartTestFixtures.context()
        assertTrue(computeLiveHeartRate(empty).state is CardState.NeedsData)
        assertTrue(computeHrDistribution(empty).state is CardState.NeedsData)
        assertTrue(computeHrZones(empty).state is CardState.NeedsData)
        assertTrue(computeTimeDomainHrv(empty).state is CardState.NeedsData)
        assertTrue(computeLombScargleHrv(empty).state is CardState.NeedsData)
        assertTrue(computeDfaAlpha1(empty).state is CardState.NeedsData)
        assertTrue(computePrsaCapacity(empty).state is CardState.NeedsData)
        assertTrue(computeRestingHrHistory(empty.summary).state is CardState.NeedsData)
        assertTrue(computeNocturnalHrDip(empty).state is CardState.NeedsData)
        assertTrue(computeNocturnalHrCurve(empty.summary).state is CardState.NeedsData)
        assertTrue(computeVo2MaxFitness(empty.summary).state is CardState.NeedsData)
        assertTrue(computeVascularAgeSummary(empty.summary).state is CardState.NeedsData)
    }
}
