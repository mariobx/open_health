package md.thomas.openoura.aggregations

import kotlinx.serialization.json.JsonObject
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.SummaryJson
import md.thomas.openoura.data.Units
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sqrt

class ResearchMetricsEngineTest {

    // ── 1. Cardiology Beat-to-Beat HRV & Poincaré Suite ───────────────────────────────

    @Test
    fun cardiologyHrvComputesExactTimeDomainPoincareAndBaevsky() {
        val ibis = listOf(800.0, 860.0, 800.0, 860.0, 800.0, 860.0)
        val res = computeCardiologyHrv(ibis)

        assertEquals(6, res.beatCount)
        assertEquals(5, res.validPairCount)
        assertEquals(0, res.rejectedArtifacts)
        assertEquals(830.0, res.meanIbiMs!!, 1e-9)
        assertEquals(60_000.0 / 830.0, res.meanBpm!!, 1e-9)

        // All 5 successive diffs are ±60 ms -> RMSSD == 60.0, pNN50 == 100%
        assertEquals(60.0, res.rmssdMs!!, 1e-9)
        assertEquals(100.0, res.pnn50Pct!!, 1e-9)

        // Sample SD of [800, 860, ...] (n=6): sqrt(6 * 30^2 / 5) = sqrt(1080)
        val expectedSdnn = sqrt(1080.0)
        val expectedSd1 = 60.0 / sqrt(2.0)
        val expectedSd2 = sqrt(2.0 * 1080.0 - 0.5 * 3600.0) // sqrt(360)
        assertEquals(expectedSdnn, res.sdnnMs!!, 1e-9)
        assertEquals(expectedSd1, res.sd1Ms!!, 1e-9)
        assertEquals(expectedSd2, res.sd2Ms!!, 1e-9)
        assertEquals(expectedSd2 / expectedSd1, res.sd2OverSd1!!, 1e-9)

        // Baevsky SI: 50 ms bins -> bin [800,850) (center 825, closer to 830) has 3/6 = 50%
        // MxDMn = 60 ms = 0.06 s, Mo = 0.825 s -> SI = 50 / (2 * 0.825 * 0.06) = 505.0505...
        val expectedSi = 50.0 / (2.0 * 0.825 * 0.060)
        assertEquals(expectedSi, res.baevskyStressIndex!!, 1e-6)
        assertEquals("high stress", res.stressZone)
        assertEquals(5, res.poincarePairs.size)
    }

    @Test
    fun cardiologyHrvComputesNormalBaevskyZone() {
        val ibis = listOf(700.0, 750.0, 800.0, 810.0, 820.0, 830.0, 860.0, 900.0, 950.0, 1000.0)
        val res = computeCardiologyHrv(ibis)

        // Mode bin [800, 850) has 4/10 beats (AMo = 40%, Mo = 0.825 s), MxDMn = 0.300 s
        val expectedSi = 40.0 / (2.0 * 0.825 * 0.300)
        assertEquals(expectedSi, res.baevskyStressIndex!!, 1e-6)
        assertEquals("normal", res.stressZone)
    }

    @Test
    fun cardiologyHrvRejectsOutOfRangeAndEctopicJumpsOver30Percent() {
        // 120.0 and 2500.0 are non-physiological; 1400.0 creates >30% jumps on both sides
        val ibis = listOf(120.0, 800.0, 810.0, 1400.0, 805.0, 815.0, 2500.0)
        val res = computeCardiologyHrv(ibis)

        assertEquals(5, res.beatCount)
        assertEquals(2, res.validPairCount) // only (800, 810) and (805, 815) survive
        assertEquals(4, res.rejectedArtifacts) // 2 out-of-range + 2 ectopic pairs
        assertEquals(10.0, res.rmssdMs!!, 1e-9)
        assertEquals(0.0, res.pnn50Pct!!, 1e-9)
    }

    @Test
    fun cardiologyHrvGuardsZeroVariationAndCapsPoincarePoints() {
        val constant = computeCardiologyHrv(listOf(800.0, 800.0, 800.0, 800.0))
        assertNull(constant.baevskyStressIndex)
        assertNull(constant.stressZone)
        assertNull(constant.sd2OverSd1)
        assertEquals(0.0, constant.rmssdMs!!, 1e-9)

        val longSeries = List(500) { i -> 800.0 + (i % 5) * 8.0 }
        val capped = computeCardiologyHrv(longSeries)
        assertEquals(500, capped.beatCount)
        assertEquals(499, capped.validPairCount)
        assertEquals(300, capped.poincarePairs.size)
    }

    // ── 2. Continuous Raw Skin Temperature Trace (°C -> °F) ───────────────────────────

    @Test
    fun rawThermalConvertsToFahrenheitFiltersPhysiologicalBoundsAndCapsTrace() {
        val samples = listOf(
            300L to 37.0,
            100L to 35.0,
            200L to 36.0,
            400L to 12.0,       // below 20°C -> rejected
            500L to 47.5,       // above 43°C -> rejected
            600L to Double.NaN, // non-finite -> rejected
        )
        val res = computeRawThermalStats(samples)

        assertEquals(3, res.sampleCount)
        assertEquals(Units.cToF(35.0), res.minF!!, 1e-9)
        assertEquals(Units.cToF(36.0), res.medianF!!, 1e-9)
        assertEquals(Units.cToF(37.0), res.maxF!!, 1e-9)
        assertEquals(Units.cToF(37.0), res.latestF!!, 1e-9)
        // Sorted °F: [95.0, 96.8, 98.6] -> P25=95.9, P75=97.7 -> IQR=1.8°F
        assertEquals(1.8, res.iqrF!!, 1e-9)
        assertEquals(listOf(100L, 200L, 300L), res.traceF.map { it.first })

        val dense = List(200) { i -> (1000L + i * 60L) to (34.0 + (i % 10) * 0.1) }
        val denseRes = computeRawThermalStats(dense)
        assertEquals(200, denseRes.sampleCount)
        assertEquals(120, denseRes.traceF.size)
    }

    // ── 3. Ring Battery Health & Drain Forecast ───────────────────────────────────────

    @Test
    fun batteryForecastComputesExactDrainRateAndIsolatesLatestDischargeSegment() {
        val t0 = 1_700_000_000L
        val simple = listOf(
            BatterySample(t0, pct = 100, voltageMv = 4180),
            BatterySample(t0 + 43_200L, pct = 94, voltageMv = 4100),
            BatterySample(t0 + 86_400L, pct = 88, voltageMv = 4020),
        )
        val res = computeBatteryForecast(simple)

        assertEquals(3, res.samplesCount)
        assertEquals(88, res.latestPct)
        assertEquals(4020, res.latestVoltageMv)
        assertEquals(12.0, res.pctPerDay!!, 1e-9)
        assertEquals(88.0 / 12.0, res.estimatedDaysLeft!!, 1e-6)

        // Include an earlier discharge + recharge jump (+75% > +2%) prior to the 24h discharge
        val withRecharge = listOf(
            BatterySample(t0 - 10_000L, pct = 25, voltageMv = 3720),
            BatterySample(t0, pct = 100, voltageMv = 4180),
            BatterySample(t0 + 86_400L, pct = 88, voltageMv = 4020),
        )
        val resRecharge = computeBatteryForecast(withRecharge)
        assertEquals(12.0, resRecharge.pctPerDay!!, 1e-9)
        assertEquals(88.0 / 12.0, resRecharge.estimatedDaysLeft!!, 1e-6)

        // Insufficient span (< 1h) must return null forecast instead of extrapolating noise
        val shortSpan = listOf(
            BatterySample(t0, pct = 100, voltageMv = 4180),
            BatterySample(t0 + 1800L, pct = 98, voltageMv = 4160),
        )
        val resShort = computeBatteryForecast(shortSpan)
        assertEquals(98, resShort.latestPct)
        assertNull(resShort.pctPerDay)
        assertNull(resShort.estimatedDaysLeft)
    }

    // ── 4. Sports Science ln(RMSSD) & HRV CV% Causal SWC Corridor ─────────────────────

    @Test
    fun lnRmssdCorridorComputesRolling7dCvAndStrictCausalSwc() {
        val baseDate = LocalDate.of(2026, 4, 1)

        fun buildSummaryWithDay15(day15Hrv: Double): Summary {
            val nights = ArrayList<NightRow>()
            for (i in 0 until 14) {
                val ymd = baseDate.plusDays(i.toLong()).toString()
                val hrv = if (i % 2 == 0) 45.0 else 55.0
                nights.add(NightRow(ymd = ymd, start = "01:00", end = "08:00", inBedH = 7.0, hrvMs = hrv))
            }
            nights.add(
                NightRow(
                    ymd = baseDate.plusDays(14).toString(),
                    start = "01:00",
                    end = "08:00",
                    inBedH = 7.0,
                    hrvMs = day15Hrv,
                )
            )
            return Summary(nights = nights)
        }

        val normal = computeLnRmssdCorridor(buildSummaryWithDay15(50.0))
        val spike = computeLnRmssdCorridor(buildSummaryWithDay15(200.0))
        val crash = computeLnRmssdCorridor(buildSummaryWithDay15(12.0))

        // Alias parity check
        assertEquals(normal, computeLnRmsddCorridor(buildSummaryWithDay15(50.0)))

        assertEquals(15, normal.validNights)
        assertNull(normal.points[0].lnRmssd7d)
        assertNull(normal.points[2].lnRmssd7d)
        assertNotNull(normal.points[3].lnRmssd7d) // activates at >= 4 nights
        assertNotNull(normal.points[3].hrvCv7d)

        // Exact ln(50) on day 15
        assertEquals(ln(50.0), normal.latestLnRmssd!!, 1e-9)
        assertEquals("within SWC", normal.state)

        // Strict causality: prior-28d SWC corridor on day 15 MUST NOT move when day 15 changes!
        assertNotNull(normal.latestSwcLow)
        assertNotNull(normal.latestSwcHigh)
        assertEquals(normal.latestSwcLow!!, spike.latestSwcLow!!, 1e-12)
        assertEquals(normal.latestSwcHigh!!, spike.latestSwcHigh!!, 1e-12)
        assertEquals(normal.latestSwcLow!!, crash.latestSwcLow!!, 1e-12)
        assertEquals(normal.latestSwcHigh!!, crash.latestSwcHigh!!, 1e-12)

        assertEquals("above SWC", spike.state)
        assertEquals("below SWC", crash.state)
    }

    // ── 5. EWMA Acute:Chronic Workload Ratio ──────────────────────────────────────────

    @Test
    fun ewmaAcwrConstantLoadIsOneAndDetectsSpikesAndUnderload() {
        val base = LocalDate.of(2026, 3, 1)

        // Constant 8,000 steps/day for 14 days -> exact ACWR == 1.0 ("sweet spot")
        val constDaily = (0 until 14).associate { i ->
            base.plusDays(i.toLong()).toString() to DailyStat(steps = 8_000.0, activeKcal = 450.0)
        }
        val constRes = computeAcwr(Summary(activityDaily = constDaily))
        assertEquals(14, constRes.observedDays)
        assertEquals(1.0, constRes.latestAcwr!!, 1e-9)
        assertEquals(1.0, constRes.activeCalAcwr!!, 1e-9)
        assertEquals("sweet spot", constRes.zone)

        // 28 days @ 5,000 steps followed by 5 days @ 10,000 steps (2x spike -> ACWR > 1.3)
        val spikeDaily = LinkedHashMap<String, DailyStat>()
        for (i in 0 until 28) spikeDaily[base.plusDays(i.toLong()).toString()] = DailyStat(steps = 5_000.0)
        for (i in 28 until 33) spikeDaily[base.plusDays(i.toLong()).toString()] = DailyStat(steps = 10_000.0)
        val spikeRes = computeAcwr(Summary(activityDaily = spikeDaily))
        assertTrue("Expected ACWR > 1.3 on 2x load spike, got ${spikeRes.latestAcwr}", spikeRes.latestAcwr!! > 1.3)
        assertTrue(spikeRes.zone == "caution" || spikeRes.zone == "spike")

        // 28 days @ 10,000 steps followed by 5 days @ 2,000 steps -> underload (< 0.8)
        val dropDaily = LinkedHashMap<String, DailyStat>()
        for (i in 0 until 28) dropDaily[base.plusDays(i.toLong()).toString()] = DailyStat(steps = 10_000.0)
        for (i in 28 until 33) dropDaily[base.plusDays(i.toLong()).toString()] = DailyStat(steps = 2_000.0)
        val dropRes = computeAcwr(Summary(activityDaily = dropDaily))
        assertTrue("Expected ACWR < 0.8 on sudden unload, got ${dropRes.latestAcwr}", dropRes.latestAcwr!! < 0.8)
        assertEquals("underload", dropRes.zone)

        // Fewer than 7 observed days -> strictly null
        val shortDaily = (0 until 6).associate { i ->
            base.plusDays(i.toLong()).toString() to DailyStat(steps = 7_000.0)
        }
        val shortRes = computeAcwr(Summary(activityDaily = shortDaily))
        assertEquals(6, shortRes.observedDays)
        assertNull(shortRes.latestAcwr)
        assertNull(shortRes.zone)
    }

    // ── 6. Circadian Cosinor Fit + Non-Parametric IS / IV ─────────────────────────────

    @Test
    fun circadianCosinorRecoversExactParametersAndIsEqualsOneOnIdenticalDays() {
        // y(t) = 2.0 + 1.5 * cos(2π(t - 15) / 24)
        val hourly = List(24) { h -> 2.0 + 1.5 * cos(2.0 * PI * (h - 15.0) / 24.0) }
        val profile96 = hourly.flatMap { v -> listOf(v, v, v, v) }

        val base = LocalDate.of(2026, 4, 1)
        val fourDays = (0 until 4).associate { i -> base.plusDays(i.toLong()).toString() to profile96 }
        val res = computeCircadianBiomarkers(Summary(activityProfile = fourDays))

        assertEquals(4, res.daysCount)
        assertNotNull(res.cosinor)
        assertEquals(2.0, res.cosinor!!.mesor, 1e-9)
        assertEquals(1.5, res.cosinor!!.amplitude, 1e-9)
        assertEquals(15.0, res.cosinor!!.acrophaseHour, 1e-9)
        assertEquals(1.0, res.cosinor!!.rSquared!!, 1e-9)

        // Identical repeated days -> IS == 1.0; smooth 24h sine -> very low IV (~0.068)
        assertEquals(1.0, res.interdailyStability!!, 1e-9)
        assertTrue("Expected low IV for smooth sine wave, got ${res.intradailyVariability}", res.intradailyVariability!! < 0.15)

        // Verify strict day-count gates for IS (>= 3 days) and IV (>= 2 days)
        val oneDay = computeCircadianBiomarkers(Summary(activityProfile = mapOf("2026-04-01" to profile96)))
        assertNotNull(oneDay.cosinor)
        assertNull(oneDay.interdailyStability)
        assertNull(oneDay.intradailyVariability)

        val twoDays = computeCircadianBiomarkers(
            Summary(activityProfile = mapOf("2026-04-01" to profile96, "2026-04-02" to profile96))
        )
        assertNull(twoDays.interdailyStability)
        assertNotNull(twoDays.intradailyVariability)
    }

    // ── 7. Phillips SRI & Wittmann Social Jetlag ──────────────────────────────────────

    @Test
    fun sleepChronobiologyComputesExactSriAndSocialJetlag() {
        // 5 identical consecutive nights (23:00 -> 07:00) -> SRI == 100.0
        val startMon = LocalDate.of(2026, 4, 6)
        assertEquals(DayOfWeek.MONDAY, startMon.dayOfWeek)

        val identicalNights = (0 until 5).map { i ->
            NightRow(
                ymd = startMon.plusDays(i.toLong()).toString(),
                start = "23:00",
                end = "07:00",
                inBedH = 8.0,
            )
        }
        val identicalRes = computeSleepChronobiology(Summary(nights = identicalNights))
        assertEquals(100.0, identicalRes.sriScore!!, 1e-9)
        assertEquals("highly regular", identicalRes.sriState)

        // Alternating 23:00->07:00 and 01:00->09:00 (2h shift = 8/48 slots differ -> SRI = 66.6667)
        val alternatingNights = listOf(
            NightRow(ymd = "2026-04-06", start = "23:00", end = "07:00", inBedH = 8.0),
            NightRow(ymd = "2026-04-08", start = "01:00", end = "09:00", inBedH = 8.0),
            NightRow(ymd = "2026-04-08", start = "23:00", end = "07:00", inBedH = 8.0),
            NightRow(ymd = "2026-04-10", start = "01:00", end = "09:00", inBedH = 8.0),
        )
        val altRes = computeSleepChronobiology(Summary(nights = alternatingNights))
        assertEquals(200.0 * (40.0 / 48.0) - 100.0, altRes.sriScore!!, 1e-6)

        // Wittmann Social Jetlag: 3 weekday nights (wake Mon/Tue/Wed, 23:00->07:00, mid 03:00)
        // + 2 weekend nights (wake Sat/Sun, 01:00->09:00, mid 05:00) -> exact 120.0 min!
        val sjlNights = listOf(
            NightRow(ymd = "2026-04-05", start = "23:00", end = "07:00", inBedH = 8.0), // wakes Mon Apr 6
            NightRow(ymd = "2026-04-06", start = "23:00", end = "07:00", inBedH = 8.0), // wakes Tue Apr 7
            NightRow(ymd = "2026-04-07", start = "23:00", end = "07:00", inBedH = 8.0), // wakes Wed Apr 8
            NightRow(ymd = "2026-04-11", start = "01:00", end = "09:00", inBedH = 8.0), // wakes Sat Apr 11
            NightRow(ymd = "2026-04-12", start = "01:00", end = "09:00", inBedH = 8.0), // wakes Sun Apr 12
        )
        val sjlRes = computeSleepChronobiology(Summary(nights = sjlNights))
        assertEquals(3, sjlRes.weekdayCount)
        assertEquals(2, sjlRes.weekendCount)
        assertEquals(3.0, sjlRes.weekdayMidpointHour!!, 1e-6)
        assertEquals(5.0, sjlRes.weekendMidpointHour!!, 1e-6)
        assertEquals(120.0, sjlRes.socialJetlagMin!!, 1e-6)

        // Insufficient data (< 3 nights) -> strictly null
        val shortRes = computeSleepChronobiology(Summary(nights = identicalNights.take(2)))
        assertNull(shortRes.sriScore)
        assertNull(shortRes.socialJetlagMin)
    }

    // ── 8. Real Ring 5 Raw Event Parsing & Day-1 ResearchLabBundle ────────────────────

    @Test
    fun extractRawTelemetryParsesRealRing5TagsAndBuildsDay1Bundle() {
        val baseUnix = 1_760_000_000L

        fun ev(ds: Long, tag: Int, rawJson: String, cu: Long = baseUnix + ds / 10): EventStore.Ev =
            EventStore.Ev(
                ds = ds,
                tag = tag,
                json = SummaryJson.parseToJsonElement(rawJson) as JsonObject,
                cu = cu,
                body = null,
            )

        val events = listOf(
            ev(1_000L, 0x42, """{"unix_time":$baseUnix}""", baseUnix),
            ev(1_000L, 97, """{"battery_pct":66,"voltage_mv":4024,"kind":"battery_level_changed"}"""),
            ev(2_000L, 128, """{"hr_bpm":[66],"ibi_ms":[800,820,800,820],"quality":[2,2,2,2]}"""),
            ev(3_000L, 128, """{"ibi":[800,820]}"""),
            ev(4_000L, 70, """{"temps_c":[27.55, 29.79, 29.49]}"""),
            ev(5_000L, 105, """{"temps_c":[35.0, 36.0]}"""),
            ev(6_000L, 71, """{"avg_x":-736,"avg_y":-48,"avg_z":-624,"low_intensity":13,"motion_seconds":18}"""),
            ev(865_000L, 97, """{"battery_pct":54,"voltage_mv":3910,"kind":"battery_level_changed"}"""),
        )

        val telemetry = extractRawTelemetry(events)
        assertEquals(6, telemetry.ibiMs.size)
        assertEquals(3, telemetry.tempsC.size) // warmest of tag 70 (29.79) + 2 from tag 105
        assertEquals(2, telemetry.batterySamples.size)
        assertEquals(1, telemetry.motionSamples.size)

        val bundle = buildResearchLab(Summary(), telemetry)
        assertEquals(6, bundle.cardiology.beatCount)
        assertEquals(20.0, bundle.cardiology.rmssdMs!!, 1e-9)
        assertEquals(Units.cToF(29.79), bundle.rawThermal.minF!!, 1e-6)
        assertEquals(Units.cToF(36.0), bundle.rawThermal.maxF!!, 1e-6)
        assertEquals(12.0, bundle.battery.pctPerDay!!, 1e-3)
        assertEquals(54.0 / 12.0, bundle.battery.estimatedDaysLeft!!, 1e-2)
        // Multi-day summary metrics honestly stay null on Day 1 with empty Summary
        assertNull(bundle.lnRmssd.state)
        assertNull(bundle.acwr.latestAcwr)
        assertNull(bundle.chronobiology.sriScore)
    }
}
