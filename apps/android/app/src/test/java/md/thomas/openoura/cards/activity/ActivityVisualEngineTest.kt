package md.thomas.openoura.cards.activity

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

class ActivityVisualEngineTest {

    private val utc = ZoneOffset.UTC

    private fun makeTag80Event(startUnix: Long, metValues: List<Double>): EventStore.Ev {
        val anchorDs = 10_000L
        val json = JsonObject(
            mapOf("met" to JsonArray(metValues.map { JsonPrimitive(it) }))
        )
        return EventStore.Ev(
            ds = anchorDs,
            tag = TAG_ACTIVITY_INFO,
            json = json,
            cu = startUnix,
            body = null,
        )
    }

    private fun makeAnchorEvent(ds: Long, unix: Long): EventStore.Ev {
        val json = JsonObject(mapOf("unix_time" to JsonPrimitive(unix)))
        return EventStore.Ev(ds = ds, tag = 0x42, json = json, cu = unix, body = null)
    }

    @Test
    fun intradayPaceConeGatesUnderSixtyObservedMinutes() {
        val day = LocalDate.of(2026, 12, 15)
        val startUnix = day.atTime(LocalTime.of(8, 0)).toEpochSecond(utc)
        val nowUnix = day.atTime(LocalTime.of(8, 30)).toEpochSecond(utc)
        val events = listOf(
            makeAnchorEvent(10_000L, startUnix),
            makeTag80Event(startUnix, List(30) { 2.0 }), // only 30 minutes
        )
        val ctx = CardContext(summary = Summary(), events = events, nowUnix = nowUnix)
        val res = computeIntradayPaceCone(ctx, zone = utc)
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(30, res.observedMinutes)
        assertTrue(res.points.isEmpty())
    }

    @Test
    fun intradayPaceConeWorksOnDayOneLiveFromRawTag80Only() {
        val day = LocalDate.of(2026, 12, 15)
        val startUnix = day.atTime(LocalTime.of(8, 0)).toEpochSecond(utc)
        val nowUnix = day.atTime(LocalTime.of(12, 0)).toEpochSecond(utc)
        // 4 hours (240 min) at 1.5 MET -> 0.5 net MET/min -> 120 net MET-min by noon!
        val events = listOf(
            makeAnchorEvent(10_000L, startUnix),
            makeTag80Event(startUnix, List(240) { 1.5 }),
        )
        val ctx = CardContext(summary = Summary(), events = events, nowUnix = nowUnix)
        val res = computeIntradayPaceCone(ctx, zone = utc)

        assertEquals(CardState.Ready, res.state)
        assertTrue(res.isToday)
        assertFalse(res.hasPersonalCorridor)
        assertEquals(PaceStatus.DAY_ONE, res.status)
        assertEquals(120.0, res.currentCumMetMin, 1e-6)
        assertTrue("Projection mid should exceed current cumulative total", res.projectedEndMid > res.currentCumMetMin)
        assertTrue(res.projectedEndLow <= res.projectedEndMid && res.projectedEndMid <= res.projectedEndHigh)
        // Future slots after nowPointIndex have null todayCumMetMin and non-null projection cone
        assertTrue(res.nowPointIndex < res.points.lastIndex)
        assertNull(res.points.last().todayCumMetMin)
        assertNotNull(res.points.last().projMidMetMin)
    }

    @Test
    fun intradayPaceConeBuildsPersonalCorridorAndDetectsAheadPace() {
        val today = LocalDate.of(2026, 12, 15)
        val nowUnix = today.atTime(LocalTime.of(14, 0)).toEpochSecond(utc)
        val profiles = LinkedHashMap<String, List<Double>>()

        // 5 prior days with steady 0.4 net MET per waking slot (07:00..23:00 = 64 slots)
        for (i in 1..5) {
            val d = today.minusDays(i.toLong()).toString()
            val scale = 0.30 + i * 0.05 // 0.35..0.55
            profiles[d] = List(96) { slot -> if (slot in 28..91) scale else 0.0 }
        }
        // Today: 1.2 net MET per waking slot up to 14:00 (way ahead of historical median ~0.45!)
        profiles[today.toString()] = List(96) { slot -> if (slot in 28..56) 1.2 else 0.0 }

        val night = NightRow(ymd = today.toString(), start = "00:30", end = "07:00", inBedH = 6.5)
        val ctx = CardContext(
            summary = Summary(nights = listOf(night), activityProfile = profiles),
            nowUnix = nowUnix,
        )
        val res = computeIntradayPaceCone(ctx, zone = utc)

        assertEquals(CardState.Ready, res.state)
        assertTrue(res.hasPersonalCorridor)
        assertEquals(5, res.historyDayCount)
        assertEquals(PaceStatus.AHEAD, res.status)
        assertTrue("Expected positive pace delta", res.paceDeltaPct!! > 50.0)
        // Verify P25 <= P50 <= P75 monotonically across all slots
        for (p in res.points) {
            assertNotNull(p.p25CumMetMin)
            assertNotNull(p.p50CumMetMin)
            assertNotNull(p.p75CumMetMin)
            assertTrue(p.p25CumMetMin!! <= p.p50CumMetMin!! + 1e-6)
            assertTrue(p.p50CumMetMin!! <= p.p75CumMetMin!! + 1e-6)
        }
    }
}
