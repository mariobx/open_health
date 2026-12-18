package md.thomas.openoura.cards.activity

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import md.thomas.openoura.aggregations.MotionSample
import md.thomas.openoura.aggregations.RawRingTelemetry
import md.thomas.openoura.cards.activity.ActivityTestFixtures.UTC
import md.thomas.openoura.cards.activity.ActivityTestFixtures.contextOf
import md.thomas.openoura.cards.activity.ActivityTestFixtures.metInfoEvent
import md.thomas.openoura.cards.activity.ActivityTestFixtures.motionEvent
import md.thomas.openoura.cards.activity.ActivityTestFixtures.motionPeriodEvent
import md.thomas.openoura.cards.activity.ActivityTestFixtures.timeSyncEvent
import md.thomas.openoura.cards.activity.ActivityTestFixtures.utcUnix
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.EventStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ActivityEngineLiveTest {

    private val day = LocalDate.of(2026, 4, 15)
    private val anchor = utcUnix(day, 8, 0)

    // ── 1. Live MET Stream (Tag 80) ──────────────────────────────────────────────────────────

    @Test
    fun liveMetStream_emptyEventsNeedsFiveMinutes() {
        val res = computeLiveMetStream(contextOf(nowUnix = anchor), UTC)
        assertTrue(res.state is CardState.NeedsData)
        val need = res.state as CardState.NeedsData
        assertEquals(0, need.have)
        assertEquals(5, need.need)
        assertEquals(0, res.observedMinutes)
        assertNull(res.latestMet)
        assertNull(res.meanMet)
        assertTrue(res.trace.isEmpty())
    }

    @Test
    fun liveMetStream_belowGateAtFourMinutes() {
        val events = listOf(
            timeSyncEvent(anchor),
            metInfoEvent(anchor, anchor, listOf(1.1, 1.8, 3.2, 4.0)),
        )
        val res = computeLiveMetStream(contextOf(events = events, nowUnix = anchor + 600), UTC)
        assertTrue(res.state is CardState.NeedsData)
        val need = res.state as CardState.NeedsData
        assertEquals(4, need.have)
        assertEquals(5, need.need)
        assertEquals(1, need.remaining)
    }

    @Test
    fun liveMetStream_readyAtExactFiveMinutesWithHandCheckedStats() {
        // 5 minutes: 1.0 (sed), 2.0 (light), 3.0 (mod), 5.0 (mod), 7.0 (vig)
        // mean = 18.0 / 5 = 3.6, peak = 7.0, latest = 7.0
        // net MET-min = (0 + 1 + 2 + 4 + 6) = 13.0
        val events = listOf(
            timeSyncEvent(anchor),
            metInfoEvent(anchor, anchor, listOf(1.0, 2.0, 3.0, 5.0, 7.0)),
        )
        val res = computeLiveMetStream(contextOf(events = events, nowUnix = anchor + 600), UTC)
        assertEquals(CardState.Ready, res.state)
        assertTrue(res.isToday)
        assertEquals(day, res.targetDay)
        assertEquals(5, res.observedMinutes)
        assertEquals(7.0, res.latestMet!!, 1e-9)
        assertEquals(3.6, res.meanMet!!, 1e-9)
        assertEquals(7.0, res.peakMet!!, 1e-9)
        assertEquals(1, res.sedentaryMin)
        assertEquals(1, res.lightMin)
        assertEquals(2, res.moderateMin)
        assertEquals(1, res.vigorousMin)
        assertEquals(3, res.activeMin)
        assertEquals(13.0, res.netMetMinutes, 1e-9)
        assertEquals(8.0, res.startHour!!, 1e-6)
        assertEquals(8.0 + 4.0 / 60.0, res.endHour!!, 1e-6)
    }

    @Test
    fun liveMetStream_deduplicatesOverlappingMinutesLastWins() {
        // Event 1 covers minutes 0, 1, 2, 3 -> [1.0, 1.0, 2.0, 2.0]
        // Event 2 overlaps at minutes 2, 3, 4 -> [4.0, 4.0, 5.0]
        // Deduplicated 5 unique minutes: [1.0, 1.0, 4.0, 4.0, 5.0] -> mean = 3.0
        val events = listOf(
            timeSyncEvent(anchor),
            metInfoEvent(anchor, anchor, listOf(1.0, 1.0, 2.0, 2.0)),
            metInfoEvent(anchor, anchor + 120L, listOf(4.0, 4.0, 5.0)),
        )
        val res = computeLiveMetStream(contextOf(events = events, nowUnix = anchor + 600), UTC)
        assertEquals(CardState.Ready, res.state)
        assertEquals(5, res.observedMinutes)
        assertEquals(3.0, res.meanMet!!, 1e-9)
        assertEquals(3, res.moderateMin)
        assertEquals(2, res.sedentaryMin)
    }

    @Test
    fun liveMetStream_filtersOutOfRangeNegativeAndNonFiniteValues() {
        val mixed = EventStore.Ev(
            ds = 10_000L,
            tag = TAG_ACTIVITY_INFO,
            json = buildJsonObject {
                put(
                    "met",
                    JsonArray(
                        listOf(
                            JsonPrimitive(-2.0),  // rejected
                            JsonPrimitive(0.2),   // below 0.5 rejected
                            JsonPrimitive(1.2),   // valid
                            JsonPrimitive(1.6),   // valid
                            JsonPrimitive(3.4),   // valid
                            JsonPrimitive(28.0),  // above 25.0 rejected
                            JsonPrimitive("bad"), // non-numeric rejected
                            JsonPrimitive(2.0),   // valid
                            JsonPrimitive(1.8),   // valid
                        )
                    ),
                )
            },
            cu = anchor + 600L,
            body = null,
        )
        val events = listOf(timeSyncEvent(anchor), mixed)
        val res = computeLiveMetStream(contextOf(events = events, nowUnix = anchor + 600), UTC)
        assertEquals(CardState.Ready, res.state)
        assertEquals(5, res.observedMinutes)
        assertEquals((1.2 + 1.6 + 3.4 + 2.0 + 1.8) / 5.0, res.meanMet!!, 1e-9)
    }

    @Test
    fun liveMetStream_splitsCrossMidnightAndRespectsTimeZone() {
        // Start at 2026-04-15 23:57 UTC with 8 minutes -> 3 min on Apr 15, 5 min on Apr 16 (UTC)
        val lateAnchor = utcUnix(day, 23, 57)
        val events = listOf(
            timeSyncEvent(lateAnchor),
            metInfoEvent(lateAnchor, lateAnchor, listOf(1.1, 1.2, 1.3, 2.0, 2.5, 3.0, 3.5, 4.0)),
        )
        val ctx = contextOf(events = events, nowUnix = lateAnchor + 600L)

        // In UTC: latest day is Apr 16 with 5 minutes (2.0..4.0)
        val utcRes = computeLiveMetStream(ctx, UTC)
        assertEquals(CardState.Ready, utcRes.state)
        assertEquals(day.plusDays(1), utcRes.targetDay)
        assertTrue(utcRes.isToday)
        assertEquals(5, utcRes.observedMinutes)
        assertEquals(3.0, utcRes.meanMet!!, 1e-9)

        // In America/New_York (UTC-4 in April): 23:57 UTC is 19:57 EDT, so all 8 min stay on Apr 15
        val nyRes = computeLiveMetStream(ctx, ZoneId.of("America/New_York"))
        assertEquals(CardState.Ready, nyRes.state)
        assertEquals(day, nyRes.targetDay)
        assertEquals(8, nyRes.observedMinutes)
    }

    @Test
    fun liveMetStream_downsamplesLongTracePreservingEndpoints() {
        val longMets = List(300) { i -> 1.0 + (i % 6) * 0.5 }
        val events = listOf(
            timeSyncEvent(anchor),
            metInfoEvent(anchor, anchor, longMets),
        )
        val res = computeLiveMetStream(contextOf(events = events, nowUnix = anchor + 20_000), UTC)
        assertEquals(CardState.Ready, res.state)
        assertEquals(300, res.observedMinutes)
        assertEquals(180, res.trace.size)
        assertEquals(longMets.first(), res.trace.first().met, 1e-9)
        assertEquals(longMets.last(), res.trace.last().met, 1e-9)
    }

    // ── 2. Live Motion (Tag 71 + Tag 107) ────────────────────────────────────────────────────

    @Test
    fun liveMotion_emptyNeedsFivePackets() {
        val res = computeLiveMotion(contextOf(nowUnix = anchor), UTC)
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(0, (res.state as CardState.NeedsData).have)
        assertEquals(5, (res.state as CardState.NeedsData).need)
        assertNull(res.movingSharePct)
    }

    @Test
    fun liveMotion_tag71ComputesExactMovingSecondsLowIntensityAndShare() {
        // 5 packets (150s observed window): motion_seconds = [0, 15, 30, 15, 30] -> sum 90s -> 60%
        // low_intensity = [0, 10, 10, 5, 5] -> sum 30s
        val events = listOf(
            timeSyncEvent(anchor),
            motionEvent(anchor, anchor, motionSeconds = 0.0, lowIntensity = 0.0),
            motionEvent(anchor, anchor + 30, motionSeconds = 15.0, lowIntensity = 10.0),
            motionEvent(anchor, anchor + 60, motionSeconds = 30.0, lowIntensity = 10.0),
            motionEvent(anchor, anchor + 90, motionSeconds = 15.0, lowIntensity = 5.0),
            motionEvent(anchor, anchor + 120, motionSeconds = 30.0, lowIntensity = 5.0),
        )
        val res = computeLiveMotion(contextOf(events = events, nowUnix = anchor + 300), UTC)
        assertEquals(CardState.Ready, res.state)
        assertEquals(5, res.motionEventCount)
        assertEquals(90.0, res.totalMotionSeconds, 1e-9)
        assertEquals(30.0, res.totalLowIntensitySeconds, 1e-9)
        assertEquals(150.0, res.observedWindowSeconds, 1e-9)
        assertEquals(60.0, res.movingSharePct!!, 1e-9)
        assertEquals(30.0, res.peakWindowSeconds!!, 1e-9)
        assertFalse(res.usesLevelBars)
        assertEquals(5, res.bars.size)
    }

    @Test
    fun liveMotion_clampsOutOfRangeSecondsAndRejectsNegative() {
        val events = listOf(
            timeSyncEvent(anchor),
            motionEvent(anchor, anchor, motionSeconds = -5.0, lowIntensity = null),   // rejected
            motionEvent(anchor, anchor + 30, motionSeconds = 45.0, lowIntensity = 35.0), // clamped to 30
            motionEvent(anchor, anchor + 60, motionSeconds = 10.0, lowIntensity = 5.0),
            motionEvent(anchor, anchor + 90, motionSeconds = 20.0, lowIntensity = 10.0),
            motionEvent(anchor, anchor + 120, motionSeconds = 0.0, lowIntensity = 0.0),
            motionEvent(anchor, anchor + 150, motionSeconds = 30.0, lowIntensity = 15.0),
        )
        val res = computeLiveMotion(contextOf(events = events, nowUnix = anchor + 300), UTC)
        assertEquals(CardState.Ready, res.state)
        assertEquals(5, res.motionEventCount)
        assertEquals(90.0, res.totalMotionSeconds, 1e-9)
        assertEquals(60.0, res.totalLowIntensitySeconds, 1e-9)
    }

    @Test
    fun liveMotion_combinesTag71AndTag107MotionLevels() {
        val events = listOf(
            timeSyncEvent(anchor),
            motionEvent(anchor, anchor, motionSeconds = 12.0, lowIntensity = 8.0),
            motionEvent(anchor, anchor + 30, motionSeconds = 18.0, lowIntensity = 10.0),
            motionEvent(anchor, anchor + 60, motionSeconds = 6.0, lowIntensity = 6.0),
            motionPeriodEvent(anchor, anchor + 90, listOf(2.0, 4.0)),
            motionPeriodEvent(anchor, anchor + 150, listOf(6.0, 8.0)),
        )
        val res = computeLiveMotion(contextOf(events = events, nowUnix = anchor + 300), UTC)
        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.motionEventCount)
        assertEquals(2, res.motionPeriodCount)
        assertEquals(4, res.levelSampleCount)
        assertEquals(5.0, res.meanMotionLevel!!, 1e-9)
        assertEquals(8.0, res.peakMotionLevel!!, 1e-9)
        assertFalse(res.usesLevelBars)
    }

    @Test
    fun liveMotion_tag107OnlyActivatesLevelBars() {
        val events = listOf(timeSyncEvent(anchor)) + (0 until 5).map { i ->
            motionPeriodEvent(anchor, anchor + i * 60L, listOf(1.0 + i, 2.0 + i))
        }
        val res = computeLiveMotion(contextOf(events = events, nowUnix = anchor + 600), UTC)
        assertEquals(CardState.Ready, res.state)
        assertTrue(res.usesLevelBars)
        assertEquals(5, res.bars.size)
        assertNull(res.movingSharePct)
        assertEquals(3.5, res.meanMotionLevel!!, 1e-9)
        assertEquals(6.0, res.peakMotionLevel!!, 1e-9)
    }

    @Test
    fun liveMotion_fallsBackToRawRingTelemetryWhenTag71Absent() {
        val telemetry = RawRingTelemetry(
            motionSamples = (0 until 5).map { i ->
                MotionSample(unixSec = anchor + i * 30L, motionSeconds = 15.0, lowIntensity = 9.0)
            }
        )
        val res = computeLiveMotion(contextOf(telemetry = telemetry, nowUnix = anchor + 300), UTC)
        assertEquals(CardState.Ready, res.state)
        assertEquals(5, res.motionEventCount)
        assertEquals(75.0, res.totalMotionSeconds, 1e-9)
        assertEquals(50.0, res.movingSharePct!!, 1e-9)
    }

    // ── 3. Vigorous Bursts (VILPA — Stamatakis 2022) ─────────────────────────────────────────

    @Test
    fun vigorousBursts_belowGateAt29MinutesAndReadyAt30() {
        val ev29 = listOf(timeSyncEvent(anchor), metInfoEvent(anchor, anchor, List(29) { 1.2 }))
        val res29 = computeVigorousBursts(contextOf(events = ev29, nowUnix = anchor + 2000), UTC)
        assertTrue(res29.state is CardState.NeedsData)
        assertEquals(29, (res29.state as CardState.NeedsData).have)
        assertEquals(30, (res29.state as CardState.NeedsData).need)

        val ev30 = listOf(timeSyncEvent(anchor), metInfoEvent(anchor, anchor, List(30) { 1.2 }))
        val res30 = computeVigorousBursts(contextOf(events = ev30, nowUnix = anchor + 2000), UTC)
        assertEquals(CardState.Ready, res30.state)
        assertEquals(0, res30.vilpaBoutCount)
        assertEquals(0, res30.briskBurstCount)
    }

    @Test
    fun vigorousBursts_detectsExactVilpaSustainedVigorousAndBriskBouts() {
        // 30 minutes:
        // min 2..3 (2 min): 6.5, 7.0 -> VILPA #1 (2 min)
        // min 8 (1 min): 6.2 -> VILPA #2 (1 min)
        // min 12..14 (3 min): 6.1, 6.4, 6.8 -> sustained vigorous bout (3 min, NOT VILPA)
        // min 20..22 (3 min): 3.8, 4.2, 3.5 -> brisk burst (3 min, NOT vigorous)
        val mets = MutableList(30) { 1.1 }
        mets[2] = 6.5; mets[3] = 7.0
        mets[8] = 6.2
        mets[12] = 6.1; mets[13] = 6.4; mets[14] = 6.8
        mets[20] = 3.8; mets[21] = 4.2; mets[22] = 3.5

        val events = listOf(timeSyncEvent(anchor), metInfoEvent(anchor, anchor, mets))
        val res = computeVigorousBursts(contextOf(events = events, nowUnix = anchor + 2400), UTC)

        assertEquals(CardState.Ready, res.state)
        assertEquals(2, res.vilpaBoutCount)
        assertEquals(3, res.totalVigorousBouts)
        assertEquals(6, res.vigorousMinutes)
        assertEquals(4, res.briskBurstCount) // all 4 short bursts are >=3.0 MET and 1..5 min
        assertEquals(3, res.longestVigorousBoutMin)
        assertEquals(7.0, res.peakBurstMet!!, 1e-9)
        assertEquals(4, res.bouts.size)
    }

    @Test
    fun vigorousBursts_gapInMinutesSplitsBurstsInsteadOfMerging() {
        // Packet 1 (min 0..14): min 13, 14 are vigorous (2 min VILPA)
        // Missing minute 15!
        // Packet 2 (min 16..31): min 16, 17 are vigorous (2 min VILPA)
        // Because minute 15 is missing, these MUST be two separate 2-min VILPA bouts, NOT one 4-min bout!
        val p1 = MutableList(15) { 1.2 }.apply { this[13] = 6.5; this[14] = 6.8 }
        val p2 = MutableList(16) { 1.2 }.apply { this[0] = 6.4; this[1] = 6.9 }
        val events = listOf(
            timeSyncEvent(anchor),
            metInfoEvent(anchor, anchor, p1),
            metInfoEvent(anchor, anchor + 16L * 60L, p2),
        )
        val res = computeVigorousBursts(contextOf(events = events, nowUnix = anchor + 3000), UTC)
        assertEquals(CardState.Ready, res.state)
        assertEquals(2, res.vilpaBoutCount)
        assertEquals(2, res.totalVigorousBouts)
        assertEquals(2, res.longestVigorousBoutMin)
        assertNotNull(res.peakBurstMet)
    }
}
