package md.thomas.openoura.cards.rhythm

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.core.WidgetMetadataBatchB
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.SleepDebtSummary
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Trend
import md.thomas.openoura.data.Vitals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.sqrt

class RhythmVisualEngineTest {

    private val utc = ZoneOffset.UTC

    // ── Widget 4: 24-Hour Polar Energy Rose (Day-1 Live) ────────────────────────────────────

    @Test
    fun polarEnergyRose_emptyContext_returnsNeedsData() {
        val res = computePolarEnergyRose(CardContext(summary = Summary()), utc)
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(0, res.today.activeHoursCount)
        assertNull(res.avg14d)
    }

    @Test
    fun polarEnergyRose_dayOneLiveTag80_computesNightingaleSqrtAreaAndPeakHour() {
        val day = LocalDate.of(2026, 7, 1)
        val dayStart = day.atStartOfDay(utc).toEpochSecond()
        val nowUnix = dayStart + 18 * 3600L

        val events = ArrayList<EventStore.Ev>()
        events.add(
            EventStore.Ev(
                ds = 1000L,
                tag = 66,
                json = buildJsonObject { put("unix_time", dayStart) },
                cu = nowUnix,
                body = ByteArray(0),
            )
        )

        // 6 clock hours on Day 1: 09:00 (2.0 MET -> 1.0 active), 10:00 (1.25 MET -> 0.25 active),
        // 13:00 (2.0 MET), 14:00 (5.0 MET -> 4.0 active = peak!), 15:00 (2.0 MET), 16:00 (1.5 MET)
        val hourMets = listOf(9 to 2.0, 10 to 1.25, 13 to 2.0, 14 to 5.0, 15 to 2.0, 16 to 1.5)
        for ((h, met) in hourMets) {
            val ds = 1000L + h * 3600L * 10L
            events.add(
                EventStore.Ev(
                    ds = ds,
                    tag = 80,
                    json = buildJsonObject {
                        putJsonArray("met") { repeat(10) { add(JsonPrimitive(met)) } }
                    },
                    cu = nowUnix,
                    body = ByteArray(0),
                )
            )
            events.add(
                EventStore.Ev(
                    ds = ds,
                    tag = 128,
                    json = buildJsonObject {
                        putJsonArray("hr_bpm") { add(JsonPrimitive(if (h == 14) 118.0 else 72.0)) }
                    },
                    cu = nowUnix,
                    body = ByteArray(0),
                )
            )
        }

        val res = computePolarEnergyRose(CardContext(summary = Summary(), events = events, nowUnix = nowUnix), utc)
        assertEquals(CardState.Ready, res.state)
        assertEquals(PolarRoseMode.TODAY, res.defaultMode)
        assertNull(res.avg14d) // only 1 day exists
        assertEquals(6, res.today.activeHoursCount)
        assertEquals(14, res.today.peakHour)
        assertEquals("Afternoon", res.today.dominantWindow)

        // Verify exact Nightingale square-root radius scaling: hour 9 has 1.0 / 4.0 = 0.25 -> sqrt = 0.50!
        val petal14 = res.today.petals[14]
        val petal9 = res.today.petals[9]
        assertEquals(1.0, petal14.normalizedRadius, 1e-6)
        assertEquals(sqrt(0.25), petal9.normalizedRadius, 1e-6)
        assertEquals(PolarIntensityTier.PEAK, petal14.tier)

        // Energy shares across all 24 petals sum to 100%.
        val sumShare = res.today.petals.sumOf { it.energySharePct }
        assertEquals(100.0, sumShare, 1e-4)
    }

    @Test
    fun polarEnergyRose_multiDayActivityProfile_enables14dAvgAndSleepArc() {
        val start = LocalDate.of(2026, 7, 1)
        val profiles = LinkedHashMap<String, List<Double>>()
        val nights = ArrayList<NightRow>()
        for (i in 0 until 7) {
            val d = start.plusDays(i.toLong())
            // Peak in morning hours 07:00..09:00
            val bins96 = List(96) { slot ->
                val h = slot / 4
                when (h) {
                    in 7..9 -> 2.4
                    in 12..14 -> 0.5
                    in 18..20 -> 0.4
                    else -> 0.05
                }
            }
            profiles[d.toString()] = bins96
            nights.add(
                NightRow(
                    date = d.minusDays(1).toString(),
                    ymd = d.minusDays(1).toString(),
                    start = "23:00",
                    end = "07:00",
                    inBedH = 8.0,
                    rhr = 52.0,
                )
            )
        }
        val res = computePolarEnergyRose(
            CardContext(summary = Summary(nights = nights, activityProfile = profiles)),
            utc,
        )
        assertEquals(CardState.Ready, res.state)
        assertNotNull(res.avg14d)
        assertEquals(7, res.avg14d!!.daysCount)
        assertEquals("Morning", res.avg14d!!.dominantWindow)
        assertNotNull(res.sleepStartHour)
        assertNotNull(res.sleepEndHour)
        assertTrue(abs(res.sleepStartHour!! - 23.0) < 0.1)
        assertTrue(abs(res.sleepEndHour!! - 7.0) < 0.1)
    }

    @Test
    fun polarEnergyRose_zeroActivityAndNonFiniteValues_neverProducesNaN() {
        val profiles = mapOf(
            "2026-07-01" to List(96) { idx -> if (idx % 3 == 0) Double.NaN else 0.0 },
        )
        val res = computePolarEnergyRose(CardContext(summary = Summary(activityProfile = profiles)), utc)
        assertEquals(CardState.Ready, res.state)
        assertTrue(res.today.petals.all { it.normalizedRadius.isFinite() && it.energySharePct.isFinite() })
    }

    // ── Widget 5: Consistency Calendar Heatmap Grid (30D / 90D / ALL) ───────────────────────

    @Test
    fun consistencyCalendar_fewerThanFiveDays_returnsNeedsData() {
        val empty = computeConsistencyCalendar(Summary())
        assertTrue(empty.state is CardState.NeedsData)

        val start = LocalDate.of(2026, 5, 1)
        val nights = (0 until 4).map { i ->
            val d = start.plusDays(i.toLong())
            NightRow(date = d.toString(), ymd = d.toString(), start = "01:00", end = "08:30", inBedH = 7.5, hrvMs = 60.0)
        }
        val res = computeConsistencyCalendar(Summary(nights = nights))
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(4, res.totalRecordedDays)
    }

    @Test
    fun consistencyCalendar_scoresAllThreeTargetsAndStreaksAccurately() {
        val start = LocalDate.of(2026, 5, 4) // Monday
        val nights = ArrayList<NightRow>()
        val daily = LinkedHashMap<String, DailyStat>()
        for (i in 0 until 14) {
            val d = start.plusDays(i.toLong())
            val isMissDay = i == 9 // day 9 misses all 3 -> streak resets, leaving 4-day current streak (10..13)
            nights.add(
                NightRow(
                    date = d.toString(),
                    ymd = d.toString(),
                    start = "00:30",
                    end = "08:30",
                    inBedH = if (isMissDay) 5.0 else 8.0,
                    hrvMs = if (isMissDay) 40.0 else 66.0,
                )
            )
            daily[d.toString()] = DailyStat(steps = if (isMissDay) 2500.0 else 10_500.0)
        }

        val summary = Summary(
            nights = nights,
            activityDaily = daily,
            vitals = Vitals(hrv = Trend(baseline = 60.0)),
            sleepDebt = SleepDebtSummary(valid = true, needH = 7.5, validDays = 14),
        )
        val cal = computeConsistencyCalendar(summary)
        assertEquals(CardState.Ready, cal.state)
        assertEquals(14, cal.totalRecordedDays)
        // Every week column starts on Monday and has exactly 7 days.
        assertTrue(cal.allWeeks.all { it.mondayDate.dayOfWeek == DayOfWeek.MONDAY && it.days.size == 7 })

        val sliceAll3 = sliceConsistencyCalendar(cal, CalendarWindow.D30, ConsistencyMetric.ALL_3)
        assertEquals(14, sliceAll3.recordedDays)
        assertEquals(13, sliceAll3.goalsMetDays)
        assertEquals(4, sliceAll3.currentStreak)
        assertEquals(9, sliceAll3.longestStreak)

        val sliceSleep = sliceConsistencyCalendar(cal, CalendarWindow.D30, ConsistencyMetric.SLEEP)
        assertEquals(13, sliceSleep.goalsMetDays)
        val sliceSteps = sliceConsistencyCalendar(cal, CalendarWindow.D30, ConsistencyMetric.STEPS)
        assertEquals(13, sliceSteps.goalsMetDays)
        val sliceHrv = sliceConsistencyCalendar(cal, CalendarWindow.D30, ConsistencyMetric.HRV)
        assertEquals(13, sliceHrv.goalsMetDays)
    }

    @Test
    fun consistencyCalendar_multiYearAllWindow_slices30d90dAndAllCleanly() {
        val start = LocalDate.of(2023, 1, 2)
        val totalDays = 1100 // > 3 years!
        val nights = ArrayList<NightRow>(totalDays)
        val daily = LinkedHashMap<String, DailyStat>(totalDays)
        for (i in 0 until totalDays) {
            val d = start.plusDays(i.toLong())
            nights.add(
                NightRow(
                    date = d.toString(),
                    ymd = d.toString(),
                    start = "00:30",
                    end = "08:00",
                    inBedH = if (i % 5 == 0) 6.2 else 7.8,
                    hrvMs = 60.0 + (i % 4) * 3.0,
                )
            )
            daily[d.toString()] = DailyStat(steps = if (i % 4 == 0) 6000.0 else 9200.0)
        }

        val cal = computeConsistencyCalendar(Summary(nights = nights, activityDaily = daily))
        assertEquals(CardState.Ready, cal.state)
        assertEquals(totalDays, cal.totalRecordedDays)
        assertTrue(cal.totalWeeks > 150)

        val s30 = sliceConsistencyCalendar(cal, CalendarWindow.D30, ConsistencyMetric.ALL_3)
        val s90 = sliceConsistencyCalendar(cal, CalendarWindow.D90, ConsistencyMetric.ALL_3)
        val sAll = sliceConsistencyCalendar(cal, CalendarWindow.ALL, ConsistencyMetric.ALL_3)

        assertEquals(5, s30.weeks.size)
        assertEquals(13, s90.weeks.size)
        assertEquals(cal.totalWeeks, sAll.weeks.size)
        assertNotNull(sAll.hitRatePct)
        assertTrue(sAll.hitRatePct!!.isFinite())
    }

    @Test
    fun consistencyCalendar_nullStepsDoesNotPenalizeSleepAndHrvDaysAndBuildsInspectorSeries() {
        val start = LocalDate.of(2026, 5, 4)
        val nights = (0 until 7).map { i ->
            val d = start.plusDays(i.toLong()).toString()
            NightRow(date = d, ymd = d, start = "23:00", end = "07:00", inBedH = 8.0, hrvMs = 64.0)
        }
        val dailyNullSteps = (0 until 7).associate { i ->
            start.plusDays(i.toLong()).toString() to DailyStat(activeKcal = 450.0, totalKcal = 2_150.0, steps = null)
        }
        val summary = Summary(
            nights = nights,
            activityDaily = dailyNullSteps,
            vitals = Vitals(hrv = Trend(baseline = 60.0)),
            sleepDebt = SleepDebtSummary(valid = true, needH = 7.8, validDays = 7),
        )
        val cal = computeConsistencyCalendar(summary)
        assertEquals(CardState.Ready, cal.state)
        // Sleep and HRV both hit -> 2/2 present metrics hit -> level 3+ (not dragged down by null steps!)
        assertEquals(7, cal.default30dAll3.goalsMetDays)
        assertEquals(100.0, cal.default30dAll3.hitRatePct!!, 1e-6)

        val series = WidgetMetadataBatchB.buildInspectorSeries(
            "rhythm:consistency_calendar_grid",
            CardContext(summary = summary),
            utc,
        )!!
        assertEquals(7, series.points.size)
        assertTrue(series.points.all { it.value == 100.0 })
    }
}
