package md.thomas.openoura.aggregations

import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

class AggregationsEngineTest {

    // ── 1. JSON Decoders (hourly_hr_json & quick_summary_json) ───────────────────────────────

    @Test
    fun decodeHourlyHr_decodesBinsAndRustHoursKeySafely() {
        val binsJson = """
            {
              "tz_offset": -5.0,
              "minutes": 60,
              "bins": [
                {"ymd":"2026-03-02","hour":9,"minute":0,"unix":1772460000,"count":42,"beats":42,"min":54.0,"low":56.0,"median":62.0,"high":74.0,"max":81.0,"unknown_field":"ignored"}
              ],
              "latest": {"bpm": 64.5, "unix": 1772463500}
            }
        """.trimIndent()

        val decodedBins = decodeHourlyHr(binsJson)
        assertNotNull(decodedBins)
        assertEquals(-5.0, decodedBins!!.tzOffset, 1e-9)
        assertEquals(60, decodedBins.minutes)
        assertEquals(1, decodedBins.bins.size)
        assertEquals(62.0, decodedBins.bins[0].median!!, 1e-9)
        assertEquals(42, decodedBins.bins[0].beats)
        assertEquals(64.5, decodedBins.latest!!.bpm!!, 1e-9)

        // Rust's hourly_hr_json() emits "hours" instead of "bins".
        val rustHoursJson = """
            {
              "tz_offset": -5.0,
              "minutes": 60,
              "hours": [
                {"ymd":"2026-03-02","hour":10,"minute":0,"unix":1772463600,"count":18,"beats":12,"averages":6,"min":58.0,"low":60.0,"median":66.0,"high":72.0,"max":79.0}
              ],
              "latest": {"bpm": 67.0, "unix": 1772467100}
            }
        """.trimIndent()

        val decodedHours = decodeHourlyHr(rustHoursJson)
        assertNotNull(decodedHours)
        assertEquals(1, decodedHours!!.bins.size)
        assertEquals(10, decodedHours.bins[0].hour)
        assertEquals(66.0, decodedHours.bins[0].median!!, 1e-9)
    }

    @Test
    fun decodeHourlyHr_handlesNullMalformedAndErrorOnlyGracefully() {
        assertNull(decodeHourlyHr(null))
        assertNull(decodeHourlyHr(""))
        assertNull(decodeHourlyHr("   "))
        assertNull(decodeHourlyHr("{not valid json"))
        assertNull(decodeHourlyHr("[1, 2, 3]"))
        assertNull(decodeHourlyHr("""{"error":"db missing"}"""))
    }

    @Test
    fun decodeQuickSummary_decodesValidAndHandlesInvalidSafely() {
        val validJson = """
            {
              "serials": ["RING-001"],
              "device": {
                "serial": "RING-001",
                "firmware": "3.2.1",
                "last_sync_unix": 1772470000,
                "next_cursor": 4812,
                "mac": "AA:BB:CC:DD:EE:FF"
              },
              "event_counts": [
                {"kind": "green_ibi_quality_event", "count": 320},
                {"kind": "temp_event", "count": 80}
              ],
              "total_events": 400,
              "decoded_events": 400
            }
        """.trimIndent()

        val decoded = decodeQuickSummary(validJson)
        assertNotNull(decoded)
        assertEquals("RING-001", decoded!!.device?.serial)
        assertEquals("3.2.1", decoded.device?.firmware)
        assertEquals(1772470000L, decoded.device?.lastSyncUnix)
        assertEquals(4812L, decoded.device?.nextCursor)
        assertEquals(400L, decoded.decodedEvents)
        assertEquals(2, decoded.eventCounts.size)

        val errDecoded = decodeQuickSummary("""{"error":"locked"}""")
        assertNotNull(errDecoded)
        assertEquals("locked", errDecoded!!.error)

        assertNull(decodeQuickSummary(null))
        assertNull(decodeQuickSummary("   "))
        assertNull(decodeQuickSummary("{broken"))
        assertNull(decodeQuickSummary("[]"))
    }

    // ── 2. Sensor Stream Breakdown ───────────────────────────────────────────────────────────

    @Test
    fun buildSensorStreamBreakdown_totalsSharesAndDescendingSort() {
        val payload = QuickSummaryPayload(
            device = QuickDeviceInfo(
                serial = "O4-123",
                firmware = "2.9.0",
                lastSyncUnix = 1772470000L,
                nextCursor = 9001L,
            ),
            eventCounts = listOf(
                EventKindCount("temp_event", 100L),
                EventKindCount("green_ibi_quality_event", 600L),
                EventKindCount("motion_event", 300L),
                EventKindCount("zero_ignored", 0L),
                EventKindCount("negative_ignored", -5L),
            ),
            decodedEvents = 1000L,
        )

        val breakdown = buildSensorStreamBreakdown(payload)
        assertEquals(1000L, breakdown.totalEvents)
        assertEquals(1000L, breakdown.decodedEvents)
        assertEquals(9001L, breakdown.nextCursor)
        assertEquals(1772470000L, breakdown.lastSyncUnix)
        assertEquals(3, breakdown.streams.size)

        // Sorted descending by count
        assertEquals("green_ibi_quality_event", breakdown.streams[0].kind)
        assertEquals("Daytime Heart Beats", breakdown.streams[0].label)
        assertEquals(600L, breakdown.streams[0].count)
        assertEquals(60.0, breakdown.streams[0].sharePct, 1e-6)

        assertEquals("motion_event", breakdown.streams[1].kind)
        assertEquals("Motion & Posture", breakdown.streams[1].label)
        assertEquals(30.0, breakdown.streams[1].sharePct, 1e-6)

        assertEquals("temp_event", breakdown.streams[2].kind)
        assertEquals("Skin Temperature", breakdown.streams[2].label)
        assertEquals(10.0, breakdown.streams[2].sharePct, 1e-6)

        val totalShare = breakdown.streams.sumOf { it.sharePct }
        assertEquals(100.0, totalShare, 1e-6)

        // Null payload is safely empty
        val empty = buildSensorStreamBreakdown(null)
        assertEquals(0L, empty.totalEvents)
        assertTrue(empty.streams.isEmpty())
    }

    // ── 3. Hourly & Circadian HR Showcase ────────────────────────────────────────────────────

    @Test
    fun buildHourlyHrShowcase_aggregatesMultiDayCircadianPeakLowestAndBeats() {
        val bins = listOf(
            // Day 1
            HourlyHrBin(ymd = "2026-03-01", hour = 3, unix = 1772334000L, count = 12, beats = 10, min = 46.0, low = 48.0, median = 50.0, high = 54.0, max = 56.0),
            HourlyHrBin(ymd = "2026-03-01", hour = 14, unix = 1772373600L, count = 80, beats = 80, min = 68.0, low = 72.0, median = 84.0, high = 96.0, max = 110.0),
            // Day 2
            HourlyHrBin(ymd = "2026-03-02", hour = 3, unix = 1772420400L, count = 12, beats = 15, min = 44.0, low = 46.0, median = 52.0, high = 55.0, max = 58.0),
            HourlyHrBin(ymd = "2026-03-02", hour = 14, unix = 1772460000L, count = 90, beats = 90, min = 70.0, low = 74.0, median = 90.0, high = 104.0, max = 120.0),
            HourlyHrBin(ymd = "2026-03-02", hour = 18, unix = 1772474400L, count = 40, beats = 40, min = 60.0, low = 64.0, median = 70.0, high = 78.0, max = 82.0),
        )
        val payload = HourlyHrPayload(
            bins = bins.reversed(), // shuffled input should be sorted chronologically
            latest = HourlyHrLatest(bpm = 71.0, unix = 1772476000L),
            minutes = 60,
            tzOffset = -5.0,
        )

        val showcase = buildHourlyHrShowcase(payload)
        assertEquals(71.0, showcase.latestBpm!!, 1e-9)
        assertEquals(1772476000L, showcase.latestUnix)
        assertEquals(5, showcase.recentBins.size)
        assertEquals(1772334000L, showcase.recentBins.first().unix)
        assertEquals(1772474400L, showcase.recentBins.last().unix)
        assertEquals(24, showcase.circadianHours.size)

        // Hour 3 across 2 days: medians [50, 52] -> 51, min 44, max 58, beats 25, days 2
        val h3 = showcase.circadianHours[3]
        assertEquals(51.0, h3.medianBpm!!, 1e-9)
        assertEquals(44.0, h3.minBpm!!, 1e-9)
        assertEquals(58.0, h3.maxBpm!!, 1e-9)
        assertEquals(25, h3.totalBeats)
        assertEquals(2, h3.observedDays)

        // Hour 14 across 2 days: medians [84, 90] -> 87, min 68, max 120, beats 170, days 2
        val h14 = showcase.circadianHours[14]
        assertEquals(87.0, h14.medianBpm!!, 1e-9)
        assertEquals(68.0, h14.minBpm!!, 1e-9)
        assertEquals(120.0, h14.maxBpm!!, 1e-9)
        assertEquals(170, h14.totalBeats)
        assertEquals(2, h14.observedDays)

        // Unobserved hour remains null (never 0)
        assertNull(showcase.circadianHours[10].medianBpm)
        assertEquals(0, showcase.circadianHours[10].observedDays)

        assertEquals(14, showcase.peakHour)
        assertEquals(3, showcase.lowestHour)
        assertEquals(235, showcase.totalBeats)
        assertEquals(44.0, showcase.overallMin!!, 1e-9)
        assertEquals(120.0, showcase.overallMax!!, 1e-9)
        // Overall median of [50, 52, 70, 84, 90] = 70
        assertEquals(70.0, showcase.overallMedian!!, 1e-9)
    }

    @Test
    fun buildHourlyHrShowcase_capsRecentBinsAt24() {
        val bins = (0 until 30).map { i ->
            HourlyHrBin(
                ymd = if (i < 24) "2026-03-01" else "2026-03-02",
                hour = i % 24,
                unix = 1772323200L + i * 3600L,
                beats = 10,
                min = 55.0,
                median = 60.0 + i,
                max = 75.0,
            )
        }
        val showcase = buildHourlyHrShowcase(HourlyHrPayload(bins = bins))
        assertEquals(24, showcase.recentBins.size)
        assertEquals(66.0, showcase.recentBins.first().median!!, 1e-9)
        assertEquals(89.0, showcase.recentBins.last().median!!, 1e-9)
        assertEquals(300, showcase.totalBeats)
    }

    // ── 4. Circadian Activity & Rolling 7d Totals ────────────────────────────────────────────

    @Test
    fun buildCircadianActivity_buckets96To24IntensityMinutesAnd7dImperialTotals() {
        // 96 buckets per day (4 x 15-min per hour):
        // Day 1: hour 10 (indices 40..43) = 4.0 MET (active), hour 11 (44..47) = 2.0 MET (light), rest = 1.0 (sedentary)
        // Day 2: hour 10 (indices 40..43) = 6.0 MET (active), hour 11 (44..47) = 2.5 MET (light), rest = 1.0 (sedentary)
        val day1Profile = MutableList(96) { 1.0 }.apply {
            for (i in 40..43) this[i] = 4.0
            for (i in 44..47) this[i] = 2.0
        }
        val day2Profile = MutableList(96) { 1.0 }.apply {
            for (i in 40..43) this[i] = 6.0
            for (i in 44..47) this[i] = 2.5
        }

        val dailyStats = mapOf(
            // Old day outside 7-day rolling window ending 2026-03-10
            "2026-03-01" to DailyStat(activeKcal = 999.0, steps = 99_999.0, distanceM = 50_000.0),
            // Inside 7-day rolling window [2026-03-04 .. 2026-03-10]
            "2026-03-08" to DailyStat(activeKcal = 400.0, steps = 8_000.0, distanceM = 1609.344 * 3.0),
            "2026-03-09" to DailyStat(activeKcal = 500.0, steps = 10_000.0, distanceM = 1609.344 * 4.5),
            "2026-03-10" to DailyStat(activeKcal = 350.0, steps = 7_000.0, distanceM = 1609.344 * 2.5),
        )

        val summary = Summary(
            activityProfile = mapOf(
                "2026-03-09" to day1Profile,
                "2026-03-10" to day2Profile,
            ),
            activityDaily = dailyStats,
        )

        val act = buildCircadianActivity(summary)
        assertEquals(24, act.circadianHours.size)
        assertEquals(10, act.peakActiveHour)

        // Hour 10 across 2 days: [4.0, 6.0] -> median 5.0, p25 4.5, p75 5.5, sampleDays 2
        val h10 = act.circadianHours[10]
        assertEquals(5.0, h10.medianMet!!, 1e-9)
        assertEquals(4.5, h10.p25Met!!, 1e-9)
        assertEquals(5.5, h10.p75Met!!, 1e-9)
        assertEquals(2, h10.sampleDays)

        // Intensity zones per day: 4 active buckets (60m), 4 light buckets (60m), 88 sedentary (1320m)
        assertEquals(2, act.dailyIntensity.size)
        assertEquals("2026-03-09", act.dailyIntensity[0].day)
        assertEquals("2026-03-10", act.dailyIntensity[1].day)
        assertEquals(60.0, act.dailyIntensity[0].activeMin, 1e-9)
        assertEquals(60.0, act.dailyIntensity[0].lightMin, 1e-9)
        assertEquals(1320.0, act.dailyIntensity[0].sedentaryMin, 1e-9)
        assertEquals(
            1440.0,
            act.dailyIntensity[0].activeMin + act.dailyIntensity[0].lightMin + act.dailyIntensity[0].sedentaryMin,
            1e-9,
        )

        // Rolling 7d excludes 2026-03-01 and sums 2026-03-08..10 in US Imperial miles & cal
        assertEquals(3, act.rolling7dDays)
        assertEquals(25_000.0, act.rolling7dSteps, 1e-9)
        assertEquals(10.0, act.rolling7dMiles, 1e-6)
        assertEquals(1250.0, act.rolling7dActiveCal, 1e-9)
    }

    // ── 5. Day-of-Week Rhythm ────────────────────────────────────────────────────────────────

    @Test
    fun buildDayOfWeekRhythm_mapsMonToSunAndExcludesMissingOrNonPositiveValues() {
        // Verify calendar anchor: 2026-03-02 is Monday, 2026-03-07 is Saturday, 2026-03-08 is Sunday.
        assertEquals(DayOfWeek.MONDAY, LocalDate.of(2026, 3, 2).dayOfWeek)
        assertEquals(DayOfWeek.SATURDAY, LocalDate.of(2026, 3, 7).dayOfWeek)
        assertEquals(DayOfWeek.SUNDAY, LocalDate.of(2026, 3, 8).dayOfWeek)

        val summary = Summary(
            activityDaily = mapOf(
                "2026-03-02" to DailyStat(activeKcal = 400.0, steps = 8_000.0, distanceM = 1609.344 * 4.0), // Mon
                "2026-03-09" to DailyStat(activeKcal = 600.0, steps = 10_000.0, distanceM = 1609.344 * 5.0), // Mon
                "2026-03-04" to DailyStat(activeKcal = 500.0, steps = 9_000.0, distanceM = 1609.344 * 4.5), // Wed
                "2026-03-07" to DailyStat(activeKcal = 700.0, steps = 14_000.0, distanceM = 1609.344 * 7.0), // Sat
                "2026-03-08" to DailyStat(activeKcal = 500.0, steps = 12_000.0, distanceM = 1609.344 * 6.0), // Sun
            ),
            nights = listOf(
                // Wakes Mon 2026-03-02
                NightRow(ymd = "2026-03-01", start = "23:00", end = "06:30", inBedH = 7.5, hrvMs = 50.0, rhr = 56.0),
                // Wakes Wed 2026-03-04 (hrvMs = 0 must be excluded, never treated as 0!)
                NightRow(ymd = "2026-03-03", start = "23:00", end = "06:00", inBedH = 7.0, hrvMs = 0.0, rhr = 58.0),
                // Wakes Sat 2026-03-07
                NightRow(ymd = "2026-03-06", start = "23:30", end = "08:30", inBedH = 9.0, hrvMs = 70.0, rhr = 52.0),
                // Wakes Sun 2026-03-08
                NightRow(ymd = "2026-03-07", start = "23:30", end = "08:00", inBedH = 8.5, hrvMs = 66.0, rhr = 54.0),
            ),
        )

        val rhythm = buildDayOfWeekRhythm(summary)
        assertEquals(7, rhythm.buckets.size)
        assertEquals(DayOfWeek.MONDAY, rhythm.buckets[0].dayOfWeek)
        assertEquals(DayOfWeek.SUNDAY, rhythm.buckets[6].dayOfWeek)

        // Monday has 2 activity days: mean steps = 9000, mean miles = 4.5
        val mon = rhythm.buckets[0]
        assertEquals(2, mon.stepsCount)
        assertEquals(9_000.0, mon.avgSteps!!, 1e-9)
        assertEquals(4.5, mon.avgDistanceMi!!, 1e-6)
        assertEquals(500.0, mon.avgActiveCal!!, 1e-9)
        assertEquals(1, mon.inBedCount)
        assertEquals(7.5, mon.avgInBedH!!, 1e-9)

        // Tuesday has zero observed days -> all averages must be null (never 0)
        val tue = rhythm.buckets[1]
        assertEquals(0, tue.stepsCount)
        assertNull(tue.avgSteps)
        assertNull(tue.avgInBedH)
        assertNull(tue.avgHrvMs)

        // Wednesday had hrvMs = 0 -> excluded!
        val wed = rhythm.buckets[2]
        assertEquals(0, wed.hrvCount)
        assertNull(wed.avgHrvMs)
        assertEquals(58.0, wed.avgRhrBpm!!, 1e-9)

        // Weekday vs weekend means over observed days
        // Weekdays steps: [8000, 10000, 9000] -> 9000; Weekend steps: [14000, 12000] -> 13000
        assertEquals(9_000.0, rhythm.weekdayAvgSteps!!, 1e-9)
        assertEquals(13_000.0, rhythm.weekendAvgSteps!!, 1e-9)
        // Weekday sleep: [7.5, 7.0] -> 7.25; Weekend sleep: [9.0, 8.5] -> 8.75
        assertEquals(7.25, rhythm.weekdayAvgSleepH!!, 1e-9)
        assertEquals(8.75, rhythm.weekendAvgSleepH!!, 1e-9)
        // Weekday HRV: [50.0] (0.0 excluded!) -> 50.0; Weekend HRV: [70.0, 66.0] -> 68.0
        assertEquals(50.0, rhythm.weekdayAvgHrv!!, 1e-9)
        assertEquals(68.0, rhythm.weekendAvgHrv!!, 1e-9)
    }

    // ── 6. Sleep Timing & Cross-Midnight Circular Regularity ─────────────────────────────────

    @Test
    fun buildSleepTimingShowcase_crossMidnightBedtimeMedianIsMidnightAndMadIs30Min() {
        val summary = Summary(
            nights = listOf(
                // Bed 23:30 (crosses midnight -> wakes 2026-03-02 at 07:00)
                NightRow(ymd = "2026-03-01", start = "23:30", end = "07:00", inBedH = 7.5),
                // Shorter daytime nap on same wake day 2026-03-02 — must lose to primary 7.5h night!
                NightRow(ymd = "2026-03-02", start = "14:00", end = "14:45", inBedH = 0.75),
                // Bed 00:30 (post-midnight -> wakes 2026-03-03 at 08:00)
                NightRow(ymd = "2026-03-03", start = "00:30", end = "08:00", inBedH = 7.5),
            )
        )

        val timing = buildSleepTimingShowcase(summary)
        assertEquals(2, timing.nightCount)
        assertEquals(2, timing.windows.size)

        // Cross-midnight circular median of 23:30 & 00:30 is 00:00 (0.0), NEVER 12:00!
        assertNotNull(timing.medianBedHour)
        assertEquals(0.0, timing.medianBedHour!!, 1e-9)
        assertEquals("00:00", formatClockHour(timing.medianBedHour))
        assertEquals(30.0, timing.bedtimeMadMin!!, 1e-9)

        // Wake times 07:00 & 08:00 -> median 07:30 (7.5), MAD 30 min
        assertEquals(7.5, timing.medianWakeHour!!, 1e-9)
        assertEquals("07:30", formatClockHour(timing.medianWakeHour))
        assertEquals(30.0, timing.wakeMadMin!!, 1e-9)
        assertEquals(7.5, timing.avgInBedH!!, 1e-9)

        // Verify unwrapped timeline bars: 23:30 -> 31:00 and 24:30 -> 32:00
        assertEquals(23.5, timing.windows[0].bedHourShifted, 1e-9)
        assertEquals(31.0, timing.windows[0].wakeHourShifted, 1e-9)
        assertEquals(24.5, timing.windows[1].bedHourShifted, 1e-9)
        assertEquals(32.0, timing.windows[1].wakeHourShifted, 1e-9)
    }

    // ── 7. Physiology (Autonomic Quadrant, Thermal Drift °F) & Correlations ──────────────────

    @Test
    fun buildPhysiologyAndCorrelations_computesExactQuadrantThermalDriftAndLinearMonotonicLinks() {
        // 6 consecutive days 2026-03-01 .. 2026-03-06
        // Construct exact mathematical relationships:
        // - Skin temp (°C) strictly linearly increasing vs RHR -> Pearson r = +1.0, Spearman ρ = +1.0
        // - Active cal strictly linearly DECREASING vs same-day RHR -> Pearson r = -1.0, Spearman ρ = -1.0
        // - In-bed hours (1..6) vs Nightly HRV = inBed^3 (strictly monotonic nonlinear!) ->
        //   Spearman ρ = +1.0 while Pearson r < 1.0!
        // - Steps on day D (D = Mar 1..5) vs Next-night HRV (wake day D+1 = Mar 2..6):
        //   steps = [1000, 2000, 3000, 4000, 5000] vs next-night HRV = [8, 27, 64, 125, 216] ->
        //   5 paired days -> sufficientData = true, Spearman ρ = +1.0!
        val nights = listOf(
            NightRow(ymd = "2026-03-01", start = "00:10", end = "07:10", inBedH = 1.0, hrvMs = 1.0, rhr = 50.0, skinTemp = 36.0),
            NightRow(ymd = "2026-03-02", start = "00:10", end = "07:10", inBedH = 2.0, hrvMs = 8.0, rhr = 52.0, skinTemp = 36.2),
            NightRow(ymd = "2026-03-03", start = "00:10", end = "07:10", inBedH = 3.0, hrvMs = 27.0, rhr = 54.0, skinTemp = 36.4),
            NightRow(ymd = "2026-03-04", start = "00:10", end = "07:10", inBedH = 4.0, hrvMs = 64.0, rhr = 56.0, skinTemp = 36.6),
            NightRow(ymd = "2026-03-05", start = "00:10", end = "07:10", inBedH = 5.0, hrvMs = 125.0, rhr = 58.0, skinTemp = 36.8),
            NightRow(ymd = "2026-03-06", start = "00:10", end = "07:10", inBedH = 6.0, hrvMs = 216.0, rhr = 60.0, skinTemp = 37.0),
        )
        val activity = mapOf(
            "2026-03-01" to DailyStat(activeKcal = 600.0, steps = 1_000.0),
            "2026-03-02" to DailyStat(activeKcal = 550.0, steps = 2_000.0),
            "2026-03-03" to DailyStat(activeKcal = 500.0, steps = 3_000.0),
            "2026-03-04" to DailyStat(activeKcal = 450.0, steps = 4_000.0),
            "2026-03-05" to DailyStat(activeKcal = 400.0, steps = 5_000.0),
            "2026-03-06" to DailyStat(activeKcal = 350.0, steps = 6_000.0),
        )

        val phys = buildPhysiologyAndCorrelations(Summary(nights = nights, activityDaily = activity))

        // Autonomic quadrant medians: RHR [50,52,54,56,58,60] -> 55.0; HRV [1,8,27,64,125,216] -> 45.5
        assertEquals(6, phys.autonomicPoints.size)
        assertEquals(55.0, phys.medianRhr!!, 1e-9)
        assertEquals(45.5, phys.medianHrv!!, 1e-9)

        // Thermal drift in °F: 36.0°C = 96.8°F, 37.0°C = 98.6°F, median 36.5°C = 97.7°F
        assertEquals(6, phys.thermalPoints.size)
        assertEquals(Units.cToF(36.5), phys.medianTempF!!, 1e-9)
        assertEquals(Units.cToF(36.0), phys.minTempF!!, 1e-9)
        assertEquals(Units.cToF(37.0), phys.maxTempF!!, 1e-9)
        assertEquals(-0.9, phys.thermalPoints.first().deltaF, 1e-9)
        assertEquals(+0.9, phys.thermalPoints.last().deltaF, 1e-9)

        // Verify all 4 correlation pairs
        assertEquals(4, phys.correlations.size)
        val byLabel = phys.correlations.associateBy { it.label }

        val stepsNextHrv = byLabel.getValue("Steps → Next-night HRV")
        assertTrue(stepsNextHrv.sufficientData)
        assertEquals(5, stepsNextHrv.nPairs)
        assertEquals(1.0, stepsNextHrv.spearmanRho!!, 1e-9)
        assertTrue(stepsNextHrv.pearsonR!! > 0.9 && stepsNextHrv.pearsonR!! < 1.0)
        assertEquals("strong", stepsNextHrv.strength)

        val activeCalRhr = byLabel.getValue("Active cal → Resting HR")
        assertTrue(activeCalRhr.sufficientData)
        assertEquals(6, activeCalRhr.nPairs)
        assertEquals(-1.0, activeCalRhr.pearsonR!!, 1e-9)
        assertEquals(-1.0, activeCalRhr.spearmanRho!!, 1e-9)
        assertEquals("strong", activeCalRhr.strength)

        val inBedHrv = byLabel.getValue("In-bed → Nightly HRV")
        assertTrue(inBedHrv.sufficientData)
        assertEquals(6, inBedHrv.nPairs)
        assertEquals(1.0, inBedHrv.spearmanRho!!, 1e-9)
        assertTrue(inBedHrv.pearsonR!! < 1.0)
        assertEquals("strong", inBedHrv.strength)

        val tempRhr = byLabel.getValue("Skin temp (°F) → Resting HR")
        assertTrue(tempRhr.sufficientData)
        assertEquals(6, tempRhr.nPairs)
        assertEquals(1.0, tempRhr.pearsonR!!, 1e-9)
        assertEquals(1.0, tempRhr.spearmanRho!!, 1e-9)
        assertEquals("strong", tempRhr.strength)
    }

    @Test
    fun buildPhysiologyAndCorrelations_fewerThan5PairsReturnsInsufficientAndNullCorrelations() {
        // Only 4 nights -> every correlation pair has <= 4 pairs -> sufficientData = false, null r & ρ
        val nights = (1..4).map { d ->
            NightRow(
                ymd = "2026-03-0$d",
                start = "00:15",
                end = "07:15",
                inBedH = 7.0 + d * 0.2,
                hrvMs = 40.0 + d * 5.0,
                rhr = 52.0 + d,
                skinTemp = 36.2 + d * 0.1,
            )
        }
        val activity = (1..4).associate { d ->
            "2026-03-0$d" to DailyStat(activeKcal = 300.0 + d * 50.0, steps = 5_000.0 + d * 1_000.0)
        }

        val phys = buildPhysiologyAndCorrelations(Summary(nights = nights, activityDaily = activity))
        for (pair in phys.correlations) {
            assertFalse("Expected insufficient data for ${pair.label}", pair.sufficientData)
            assertNull(pair.pearsonR)
            assertNull(pair.spearmanRho)
            assertEquals("none", pair.strength)
        }
        assertEquals(3, phys.correlations.first { it.label == "Steps → Next-night HRV" }.nPairs)
        assertEquals(4, phys.correlations.first { it.label == "In-bed → Nightly HRV" }.nPairs)
    }

    @Test
    fun correlationHelpers_handleTiesAndConstantSeriesSafely() {
        // Constant series -> zero variance -> null (never NaN)
        assertNull(pearsonCorrelation(listOf(5.0, 5.0, 5.0, 5.0, 5.0), listOf(1.0, 2.0, 3.0, 4.0, 5.0)))
        assertNull(spearmanCorrelation(listOf(5.0, 5.0, 5.0, 5.0, 5.0), listOf(1.0, 2.0, 3.0, 4.0, 5.0)))

        // Mid-ranks with ties: [10, 20, 20, 30] -> [1.0, 2.5, 2.5, 4.0]
        assertEquals(listOf(1.0, 2.5, 2.5, 4.0), averageRanks(listOf(10.0, 20.0, 20.0, 30.0)))

        // Perfect negative linear correlation
        val negR = pearsonCorrelation(listOf(1.0, 2.0, 3.0, 4.0, 5.0), listOf(10.0, 8.0, 6.0, 4.0, 2.0))
        assertEquals(-1.0, negR!!, 1e-9)

        // Perfect positive monotonic nonlinear correlation (exponential)
        val monoRho = spearmanCorrelation(listOf(1.0, 2.0, 3.0, 4.0, 5.0), listOf(1.0, 4.0, 16.0, 64.0, 256.0))
        assertEquals(1.0, monoRho!!, 1e-9)
    }
}
