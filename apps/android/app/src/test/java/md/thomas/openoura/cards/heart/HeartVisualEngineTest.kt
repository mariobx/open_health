package md.thomas.openoura.cards.heart

import md.thomas.openoura.aggregations.HourlyHrBin
import md.thomas.openoura.aggregations.HourlyHrPayload
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.NightSeries
import md.thomas.openoura.data.Summary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class HeartVisualEngineTest {

    // ── Widget 9: Overnight HRV Curve ─────────────────────────────────────────────────────────

    @Test
    fun nocturnalHrvCurveGatesWhenZeroQualifyingNights() {
        val sparse = NightRow(
            ymd = "2026-12-10",
            start = "23:00",
            end = "07:00",
            inBedH = 8.0,
            series = NightSeries(hrv = listOf(50.0, 55.0, 60.0)), // < 8 samples
        )
        val res = computeNocturnalHrvCurve(Summary(nights = listOf(sparse)))
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(0, res.qualifyingNightCount)
        assertTrue(res.points.isEmpty())
    }

    @Test
    fun nocturnalHrvCurveWorksOnSingleNightAndClassifiesSteadyClimb() {
        // Monotonically rising overnight RMSSD from 40 to 100 ms
        val rising = List(16) { i -> 40.0 + i * 4.0 }
        val night = NightRow(
            ymd = "2026-12-10",
            start = "23:00",
            end = "07:00",
            inBedH = 8.0,
            hrvMs = 70.0,
            series = NightSeries(hrv = rising),
        )
        val res = computeNocturnalHrvCurve(Summary(nights = listOf(night)))
        assertEquals(CardState.Ready, res.state)
        assertEquals(HRV_CURVE_GRID_COUNT, res.points.size)
        assertEquals(0, res.envelopeNightCount)
        assertNull(res.points[0].p25Ms) // No envelope yet on night 1
        assertEquals(100.0, res.peakHrvMs!!, 1e-6)
        assertEquals("07:00", res.peakClockLabel)
        assertEquals("23:00", res.startLabel)
        assertEquals("07:00", res.endLabel)
        assertTrue(res.secondHalfMeanMs!! > res.firstHalfMeanMs!!)
        assertTrue(res.overnightSlopeMsPerHr!! > 5.0)
        assertEquals(NocturnalHrvPattern.LATE_RECOVERY, res.pattern)
    }

    @Test
    fun nocturnalHrvCurveBuilds14NightGhostEnvelopeAndFlagsSuppressedNight() {
        val baseDate = LocalDate.of(2026, 11, 20)
        val nights = ArrayList<NightRow>()
        // 6 prior nights with high HRV (70..90 ms)
        for (d in 0 until 6) {
            val offset = (d - 2) * 3.0
            nights.add(
                NightRow(
                    ymd = baseDate.plusDays(d.toLong()).toString(),
                    start = "23:00",
                    end = "07:00",
                    inBedH = 8.0,
                    hrvMs = 80.0 + offset,
                    series = NightSeries(hrv = List(12) { 80.0 + offset }),
                )
            )
        }
        // Latest night suppressed at 45 ms with NaN/out-of-range noise injected
        val latestTrace = listOf(Double.NaN, 45.0, 44.0, 46.0, 45.0, 46.0, 44.0, 45.0, 46.0, 500.0, 1.0)
        nights.add(
            NightRow(
                ymd = baseDate.plusDays(6).toString(),
                start = "23:30",
                end = "07:30",
                inBedH = 8.0,
                hrvMs = 45.0,
                series = NightSeries(hrv = latestTrace),
            )
        )

        val res = computeNocturnalHrvCurve(Summary(nights = nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(7, res.qualifyingNightCount)
        assertEquals(6, res.envelopeNightCount)
        assertEquals(NocturnalHrvPattern.SUPPRESSED, res.pattern)
        assertTrue(res.vsEnvelopeMedianMs!! < -20.0)
        for (p in res.points) {
            assertNotNull(p.p25Ms)
            assertNotNull(p.medianMs)
            assertNotNull(p.p75Ms)
            assertTrue(p.p25Ms!! <= p.medianMs!! && p.medianMs!! <= p.p75Ms!!)
            assertTrue(p.latestMs.isFinite())
        }
    }

    @Test
    fun nocturnalHrvCurveClassifiesEarlySurgePattern() {
        val trace = listOf(95.0, 92.0, 88.0, 84.0, 80.0, 74.0, 68.0, 62.0, 58.0, 56.0, 54.0, 52.0)
        val night = NightRow(
            ymd = "2026-12-12",
            start = "22:30",
            end = "06:30",
            inBedH = 8.0,
            series = NightSeries(hrv = trace),
        )
        val res = computeNocturnalHrvCurve(Summary(nights = listOf(night)))
        assertEquals(CardState.Ready, res.state)
        assertEquals(NocturnalHrvPattern.EARLY_SURGE, res.pattern)
        assertEquals(0, res.peakGridIndex)
        assertTrue(res.overnightSlopeMsPerHr!! < -3.0)
    }

    // ── Widget 10: Cardiac Aerobic Efficiency Trend ───────────────────────────────────────────

    private fun makeWakingBins(day: String, bpm: Double, hours: IntRange = 8..17): List<HourlyHrBin> =
        hours.map { h -> HourlyHrBin(ymd = day, hour = h, median = bpm, count = 12, beats = 12) }

    @Test
    fun aerobicEfficiencyGatesBelowFivePairedDays() {
        val base = LocalDate.of(2026, 12, 1)
        val nights = (0 until 4).map { i ->
            NightRow(ymd = base.plusDays(i.toLong()).toString(), start = "23:00", end = "07:00", inBedH = 8.0, rhr = 55.0)
        }
        val daily = (0 until 4).associate { i ->
            base.plusDays(i.toLong()).toString() to DailyStat(steps = 8000.0, activeKcal = 400.0)
        }
        val bins = (0 until 4).flatMap { i -> makeWakingBins(base.plusDays(i.toLong()).toString(), 75.0) }

        val res = computeAerobicEfficiency(Summary(nights = nights, activityDaily = daily), HourlyHrPayload(bins = bins))
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(4, res.pairedDayCount)
    }

    @Test
    fun aerobicEfficiencyDetectsPositiveFitnessGainAndSlicesRanges() {
        val start = LocalDate.of(2026, 10, 1)
        val nights = ArrayList<NightRow>()
        val daily = LinkedHashMap<String, DailyStat>()
        val bins = ArrayList<HourlyHrBin>()

        // 45 days: steps rise from 6,000 to 10,400 while waking HR stays 74 bpm and RHR stays 54 bpm (+20 bpm excess)
        for (i in 0 until 45) {
            val d = start.plusDays(i.toLong())
            val ymd = d.toString()
            // wakeYmd for start 01:00 -> 08:00 stays on same date
            nights.add(NightRow(ymd = ymd, start = "01:00", end = "08:00", inBedH = 7.0, rhr = 54.0))
            daily[ymd] = DailyStat(steps = 6000.0 + i * 100.0, activeKcal = 350.0 + i * 5.0)
            bins.addAll(makeWakingBins(ymd, 74.0))
        }

        val res = computeAerobicEfficiency(
            summary = Summary(nights = nights, activityDaily = daily),
            hourly = HourlyHrPayload(bins = bins),
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals(45, res.pairedDayCount)
        assertFalse(res.usesKcalFallback)
        assertEquals("stp/+bpm", res.unitLabel)
        // Day 44: 10400 / (74 - 54) = 520 stp/+bpm
        assertEquals(520.0, res.latestCei!!, 1e-6)
        assertTrue("Expected positive delta vs 30d base", res.deltaVs30dPct!! > 5.0)
        assertTrue("Expected positive 28d trend", res.slope28dPctPerMonth!! > 5.0)

        val d30 = sliceAerobicEfficiencyPoints(res.points, AerobicEfficiencyRange.D30)
        val d90 = sliceAerobicEfficiencyPoints(res.points, AerobicEfficiencyRange.D90)
        val all = sliceAerobicEfficiencyPoints(res.points, AerobicEfficiencyRange.ALL)
        assertEquals(30, d30.size)
        assertEquals(45, d90.size)
        assertEquals(45, all.size)
    }

    @Test
    fun aerobicEfficiencyFallsBackToActiveKcalAndFloorsExcessHr() {
        val start = LocalDate.of(2026, 12, 1)
        val nights = ArrayList<NightRow>()
        val daily = LinkedHashMap<String, DailyStat>()
        val bins = ArrayList<HourlyHrBin>()

        for (i in 0 until 6) {
            val ymd = start.plusDays(i.toLong()).toString()
            nights.add(NightRow(ymd = ymd, start = "01:00", end = "08:00", inBedH = 7.0, rhr = 60.0))
            // No steps recorded, only activeKcal; waking HR = 61 (excess < 4 bpm floor -> must floor at 4.0!)
            daily[ymd] = DailyStat(steps = null, activeKcal = 400.0)
            bins.addAll(makeWakingBins(ymd, 61.0))
        }

        val res = computeAerobicEfficiency(
            summary = Summary(nights = nights, activityDaily = daily),
            hourly = HourlyHrPayload(bins = bins),
        )
        assertEquals(CardState.Ready, res.state)
        assertTrue(res.usesKcalFallback)
        assertEquals("cal/+bpm", res.unitLabel)
        // 400 / 4.0 = 100.0 cal/+bpm
        assertEquals(100.0, res.latestCei!!, 1e-6)
    }
}
