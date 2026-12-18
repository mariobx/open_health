package md.thomas.openoura.cards.ring

import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.NightRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RingCoverageEngineTest {

    // ── Wear Time & Ring State Timeline ───────────────────────────────────────────────────────

    @Test
    fun wearTimelineGatesWhenNoDatedWearOrStateEvents() {
        val now = RingTestFixtures.epochSec(2026, 12, 17, 18, 0)
        val empty = computeWearAndStateTimeline(emptyList(), { it.cu }, now, RingTestFixtures.UTC)
        assertTrue(empty.state is CardState.NeedsData)

        // Undated event (unixOf returns null) must not crash or pass gate
        val undated = computeWearAndStateTimeline(
            listOf(RingTestFixtures.wearEv(100, now, state = 3, text = "374")),
            unixOf = { null },
            nowUnix = now,
            zoneId = RingTestFixtures.UTC,
        )
        assertTrue(undated.state is CardState.NeedsData)
    }

    @Test
    fun wearTimelineComputesExactWornChargerAndOffFingerDurations() {
        val t14 = RingTestFixtures.epochSec(2026, 12, 17, 14, 0)
        val t15 = RingTestFixtures.epochSec(2026, 12, 17, 15, 0)
        val t1530 = RingTestFixtures.epochSec(2026, 12, 17, 15, 30)
        val t16 = RingTestFixtures.epochSec(2026, 12, 17, 16, 0)
        val t17 = RingTestFixtures.epochSec(2026, 12, 17, 17, 0)

        // 14:00-15:00 worn (60m, including "fea off" state_change at 14:30 that keeps worn state)
        // 15:00-15:30 charger (30m)
        // 15:30-16:00 off finger ("chg. stopped", 30m)
        // 16:00-17:00 worn (60m, backed by a sensor packet at 17:00)
        val events = listOf(
            RingTestFixtures.wearEv(1_000, t14, state = 3, text = "374"),
            RingTestFixtures.stateChangeEv(19_000, t14 + 1800, state = 3, text = "fea off"),
            RingTestFixtures.stateChangeEv(37_000, t15, state = 1, text = "chg. started"),
            RingTestFixtures.stateChangeEv(55_000, t1530, state = 1, text = "chg. stopped"),
            RingTestFixtures.wearEv(73_000, t16, state = 3, text = "380"),
            RingTestFixtures.ev(109_000, TAG_TEMP_EVENT, t17),
        )

        val res = computeWearAndStateTimeline(
            events = events,
            unixOf = { it.cu },
            nowUnix = t17 + 300,
            zoneId = RingTestFixtures.UTC,
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals("2026-12-17", res.targetDate)
        assertEquals(5, res.totalTransitions)
        assertEquals(2, res.wearEventCount)
        assertEquals(3, res.stateChangeCount)
        assertEquals(120.0, res.wornMin, 1e-6)
        assertEquals(30.0, res.chargerMin, 1e-6)
        assertEquals(30.0, res.offFingerMin, 1e-6)
        assertEquals(180.0, res.observedSpanMin, 1e-6)
        assertEquals(120.0 * 100.0 / 180.0, res.wearPctOfObserved!!, 1e-6)
        assertFalse(res.meetsValidDay10h)
        assertEquals(WearPhase.WORN, res.latestPhase)
    }

    @Test
    fun wearTimelineCarriesOverStateAcrossMidnightAndChecksTenHourThreshold() {
        val zone = RingTestFixtures.NEW_YORK
        val prevNight22 = RingTestFixtures.epochSec(2026, 12, 16, 22, 0, zone)
        val nextDay10 = RingTestFixtures.epochSec(2026, 12, 17, 10, 0, zone)
        val nextDay11 = RingTestFixtures.epochSec(2026, 12, 17, 11, 0, zone)

        // Put on finger at 22:00 Dec 16, taken off at 10:00 Dec 17 -> 600 min worn on Dec 17!
        val events = listOf(
            RingTestFixtures.wearEv(1_000, prevNight22, state = 3, text = "374"),
            RingTestFixtures.wearEv(433_000, nextDay10, state = 0, text = "off_finger"),
            RingTestFixtures.ev(469_000, TAG_MOTION_EVENT, nextDay11),
        )
        val res = computeWearAndStateTimeline(
            events = events,
            unixOf = { it.cu },
            nowUnix = nextDay11,
            zoneId = zone,
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals("2026-12-17", res.targetDate)
        assertEquals(600.0, res.wornMin, 1e-6)
        assertEquals(60.0, res.offFingerMin, 1e-6)
        assertTrue(res.meetsValidDay10h)
    }

    // ── Hourly Data Coverage Heatmap ──────────────────────────────────────────────────────────

    @Test
    fun hourlyCoverageGatesWhenNoDatedEvents() {
        val res = computeHourlyCoverageHeatmap(emptyList(), { it.cu }, RingTestFixtures.UTC)
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(0, res.totalDatedEvents)
        assertNull(res.coveragePctOfSpan)
    }

    @Test
    fun hourlyCoverageDayOneContinuousThreeHoursShowsFullSpanCoverage() {
        val h14 = RingTestFixtures.epochSec(2026, 12, 17, 14, 10)
        val h15 = RingTestFixtures.epochSec(2026, 12, 17, 15, 25)
        val h16 = RingTestFixtures.epochSec(2026, 12, 17, 16, 40)
        val events = listOf(
            RingTestFixtures.ev(100, TAG_TEMP_EVENT, h14),
            RingTestFixtures.ev(200, TAG_TEMP_EVENT, h14 + 60),
            RingTestFixtures.ev(300, TAG_TEMP_EVENT, h15),
            RingTestFixtures.ev(400, TAG_TEMP_EVENT, h16),
        )
        val res = computeHourlyCoverageHeatmap(events, { it.cu }, RingTestFixtures.UTC)
        assertEquals(CardState.Ready, res.state)
        assertEquals(1, res.days.size)
        assertEquals(4, res.totalDatedEvents)
        assertEquals(3, res.activeHoursTotal)
        assertEquals(3, res.spannedHoursTotal)
        assertEquals(0, res.gapHoursTotal)
        assertEquals(100.0, res.coveragePctOfSpan!!, 1e-9)
        assertEquals(3, res.longestContinuousHours)
        assertEquals(0, res.longestInternalGapHours)
        assertEquals(2, res.maxHourlyEvents)
    }

    @Test
    fun hourlyCoverageTracksInternalGapsCrossMidnightStreakAndValidDays() {
        val events = ArrayList<md.thomas.openoura.data.EventStore.Ev>()
        var ds = 100L
        // Day 1 (Dec 16): hours 12..23 active (12 hours -> valid 10h+ day!)
        for (h in 12..23) {
            events.add(RingTestFixtures.ev(ds, TAG_TEMP_EVENT, RingTestFixtures.epochSec(2026, 12, 16, h, 5)))
            ds += 36_000
        }
        // Day 2 (Dec 17): hours 0..2 active (extends cross-midnight streak to 15h!), gap at 3..4 (2h gap), hour 5 active
        for (h in listOf(0, 1, 2, 5)) {
            events.add(RingTestFixtures.ev(ds, TAG_TEMP_EVENT, RingTestFixtures.epochSec(2026, 12, 17, h, 5)))
            ds += 36_000
        }

        val res = computeHourlyCoverageHeatmap(events, { it.cu }, RingTestFixtures.UTC)
        assertEquals(CardState.Ready, res.state)
        assertEquals(2, res.days.size)
        assertEquals(16, res.activeHoursTotal)
        assertEquals(18, res.spannedHoursTotal) // Dec 16 12:00 through Dec 17 05:00 inclusive = 18h
        assertEquals(2, res.gapHoursTotal)
        assertEquals(16.0 * 100.0 / 18.0, res.coveragePctOfSpan!!, 1e-9)
        assertEquals(15, res.longestContinuousHours)
        assertEquals(2, res.longestInternalGapHours)
        assertEquals(1, res.validDays10h)
    }

    @Test
    fun hourlyCoverageCapsWindowAtMaxDays() {
        val events = (1..20).map { day ->
            RingTestFixtures.ev(day * 1000L, TAG_TEMP_EVENT, RingTestFixtures.epochSec(2026, 12, day, 12, 0))
        }
        val res = computeHourlyCoverageHeatmap(events, { it.cu }, RingTestFixtures.UTC, maxDays = 14)
        assertEquals(14, res.days.size)
        assertEquals("2026-12-07", res.days.first().date)
        assertEquals("2026-12-20", res.days.last().date)
    }

    // ── Local Storage Inventory ───────────────────────────────────────────────────────────────

    @Test
    fun storageInventoryGatesWhenZeroEvents() {
        val res = computeStorageInventory(
            summary = RingTestFixtures.summaryWithDevice(),
            livePulse = Core.LivePulse(),
            quickRaw = null,
            events = emptyList(),
            unixOf = { it.cu },
            zoneId = RingTestFixtures.UTC,
        )
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(0L, res.totalEvents)
    }

    @Test
    fun storageInventoryComputesDayOneSpanAndRateWithZeroNights() {
        val t0 = RingTestFixtures.epochSec(2026, 12, 17, 14, 0)
        val tEnd = t0 + 9_000L // 2.5 hours
        val events = (0 until 250).map { i ->
            RingTestFixtures.ev(i * 100L, TAG_GREEN_IBI_QUALITY, t0 + i * 36L)
        }
        val res = computeStorageInventory(
            summary = RingTestFixtures.summaryWithDevice(daysOfData = null, nights = emptyList()),
            livePulse = Core.LivePulse(totalEvents = 250L),
            quickRaw = null,
            events = events,
            unixOf = { it.cu },
            zoneId = RingTestFixtures.UTC,
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals(250L, res.totalEvents)
        assertEquals(250L, res.decodedEvents)
        assertEquals(100.0, res.decodedPct!!, 1e-9)
        assertEquals(0, res.recordedNights)
        assertEquals(1, res.observedCalendarDays)
        // Span = 249 * 36 / 3600 = 2.49h
        assertEquals(249.0 * 36.0 / 3600.0, res.spanHours!!, 1e-6)
        assertEquals(250.0 / (249.0 * 36.0 / 3600.0), res.eventsPerHour!!, 1e-4)
        assertNotNull(res.earliestLabel)
        assertNotNull(res.latestLabel)
    }

    @Test
    fun storageInventoryUsesQuickDecodedCountsAndSummaryNights() {
        val t0 = RingTestFixtures.epochSec(2026, 12, 15, 8, 0)
        val t1 = RingTestFixtures.epochSec(2026, 12, 17, 8, 0)
        val quick = """
            {
              "device": {"next_cursor": 9999},
              "decoded_events": 1800,
              "event_counts": [{"kind": "green_ibi_quality_event", "count": 2000}]
            }
        """.trimIndent()
        val summary = RingTestFixtures.summaryWithDevice(
            daysOfData = 2.0,
            nights = listOf(
                NightRow(ymd = "2026-12-15", start = "23:00", end = "07:00", inBedH = 8.0),
                NightRow(ymd = "2026-12-16", start = "23:15", end = "07:15", inBedH = 8.0),
            ),
        )
        val res = computeStorageInventory(
            summary = summary,
            livePulse = Core.LivePulse(totalEvents = 2000L),
            quickRaw = quick,
            events = listOf(
                RingTestFixtures.ev(10, TAG_TEMP_EVENT, t0),
                RingTestFixtures.ev(20, TAG_TEMP_EVENT, t1),
            ),
            unixOf = { it.cu },
            zoneId = RingTestFixtures.UTC,
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals(2000L, res.totalEvents)
        assertEquals(1800L, res.decodedEvents)
        assertEquals(90.0, res.decodedPct!!, 1e-9)
        assertEquals(2.0, res.daysOfData, 1e-9)
        assertEquals(2, res.recordedNights)
        assertEquals(9999L, res.nextCursor)
    }
}
