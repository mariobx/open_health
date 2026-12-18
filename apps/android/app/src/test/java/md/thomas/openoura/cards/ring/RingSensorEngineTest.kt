package md.thomas.openoura.cards.ring

import md.thomas.openoura.cards.core.CardState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RingSensorEngineTest {

    // ── Sensor Stream Breakdown ───────────────────────────────────────────────────────────────

    @Test
    fun sensorStreamsGatesWhenBothQuickRawAndEventsEmpty() {
        val res = buildRingSensorStreams(null, emptyList())
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(0L, res.breakdown.totalEvents)
        assertEquals(0, res.distinctStreams)
    }

    @Test
    fun sensorStreamsDecodesQuickRawAndMergesSiblingFamilies() {
        val quickJson = """
            {
              "device": {"serial": "R5-001", "firmware": "2.1.25", "last_sync_unix": 1700001000, "next_cursor": 420},
              "decoded_events": 450,
              "event_counts": [
                {"kind": "green_ibi_quality_event", "count": 250},
                {"kind": "temp_event", "count": 80},
                {"kind": "temp_period", "count": 20},
                {"kind": "motion_event", "count": 100},
                {"kind": "rtc_beacon", "count": 50}
              ]
            }
        """.trimIndent()

        val res = buildRingSensorStreams(quickJson, emptyList())
        assertEquals(CardState.Ready, res.state)
        assertFalse(res.usedRawFallback)
        assertEquals(500L, res.breakdown.totalEvents)
        assertEquals(4, res.distinctStreams) // temp_event + temp_period merged into "Skin Temp"
        assertEquals("Green IBI", res.topStreamLabel)
        assertEquals(50.0, res.topStreamSharePct!!, 1e-9)
        assertEquals(90.0, res.decodedPct!!, 1e-9) // 450 / 500
        val tempRow = res.breakdown.streams.first { it.label == "Skin Temp" }
        assertEquals(100L, tempRow.count)
        assertEquals(20.0, tempRow.sharePct, 1e-9)
    }

    @Test
    fun sensorStreamsFallsBackToRawEventTagsWhenQuickRawMissingOrMalformed() {
        val t0 = 1_700_000_000L
        val events = listOf(
            RingTestFixtures.ev(100, TAG_GREEN_IBI_QUALITY, t0),
            RingTestFixtures.ev(110, TAG_GREEN_IBI_QUALITY, t0 + 1),
            RingTestFixtures.ev(120, TAG_TEMP_EVENT, t0 + 2),
            RingTestFixtures.ev(130, TAG_TEMP_PERIOD, t0 + 3),
            RingTestFixtures.ev(140, TAG_MOTION_EVENT, t0 + 4),
            RingTestFixtures.ev(150, TAG_MOTION_PERIOD, t0 + 5),
            RingTestFixtures.ev(160, TAG_ACTIVITY_INFO, t0 + 6),
            RingTestFixtures.ev(170, TAG_REAL_STEPS_1, t0 + 7, json = null),
            RingTestFixtures.ev(171, TAG_REAL_STEPS_2, t0 + 7, json = null),
            RingTestFixtures.ev(180, TAG_BLE_CONNECTION, t0 + 8),
            RingTestFixtures.ev(190, TAG_TIME_SYNC, t0 + 9),
            RingTestFixtures.ev(200, TAG_WEAR_EVENT, t0 + 10),
            RingTestFixtures.ev(210, TAG_STATE_CHANGE, t0 + 11),
            RingTestFixtures.ev(220, TAG_FEATURE_SESSION, t0 + 12),
            RingTestFixtures.ev(230, TAG_SELF_TEST_DATA, t0 + 13),
            RingTestFixtures.ev(240, TAG_RTC_BEACON, t0 + 14),
        )

        val res = buildRingSensorStreams("{malformed", events)
        assertEquals(CardState.Ready, res.state)
        assertTrue(res.usedRawFallback)
        assertEquals(16L, res.breakdown.totalEvents)
        assertEquals(12, res.distinctStreams)
        // 14 of 16 have non-null json -> 87.5% decoded
        assertEquals(87.5, res.decodedPct!!, 1e-9)
        val labels = res.breakdown.streams.map { it.label }.toSet()
        assertTrue("Green IBI" in labels)
        assertTrue("Skin Temp" in labels)
        assertTrue("Motion" in labels)
        assertTrue("Step Features" in labels)
        assertTrue("RTC Beacon" in labels)
        assertTrue("Self Test" in labels)
    }

    // ── Optical PPG Signal Quality ────────────────────────────────────────────────────────────

    @Test
    fun ppgQualityGatesBelowTwentyBeatsAndActivatesExactlyAtTwenty() {
        val t0 = RingTestFixtures.epochSec(2026, 12, 17, 14, 0)
        val nineteen = listOf(
            RingTestFixtures.ppgEv(1000, t0, List(19) { 800.0 }, List(19) { 1 })
        )
        val below = computePpgSignalQuality(nineteen, { it.cu }, RingTestFixtures.UTC)
        assertTrue(below.state is CardState.NeedsData)
        assertEquals(19, (below.state as CardState.NeedsData).have)
        assertEquals(20, (below.state as CardState.NeedsData).need)
        assertNull(below.fitGrade)

        val twenty = listOf(
            RingTestFixtures.ppgEv(1000, t0, List(20) { 800.0 }, List(20) { 1 })
        )
        val atGate = computePpgSignalQuality(twenty, { it.cu }, RingTestFixtures.UTC)
        assertEquals(CardState.Ready, atGate.state)
        assertEquals(20, atGate.totalSamples)
        assertEquals(100.0, atGate.cleanYieldPct!!, 1e-9)
        assertEquals(100.0, atGate.firmwarePassPct!!, 1e-9)
        assertEquals(100.0, atGate.inRangePct!!, 1e-9)
        assertEquals(0.0, atGate.jumpArtifactPct!!, 1e-9)
        assertEquals("clean fit", atGate.fitGrade)
    }

    @Test
    fun ppgQualitySeparatesFirmwareFlagsOutOfRangeAndEctopicJumpsExactly() {
        val t0 = RingTestFixtures.epochSec(2026, 12, 17, 15, 0)
        // 20 samples in one contiguous packet:
        // - 15 clean beats at 800 ms (quality=1)
        // - 2 firmware-flagged beats at 810 ms (quality=0)
        // - 1 out-of-range low beat (180 ms, quality=1)
        // - 1 out-of-range high beat (2400 ms, quality=1)
        // - 1 >30% ectopic jump beat (1200 ms after 800 ms -> +50% jump, quality=1)
        val ibis = listOf(
            800.0, 805.0, 800.0, 805.0, 800.0,  // 5 clean
            810.0, 810.0,                        // 2 fw-flagged (q=0)
            800.0, 800.0, 800.0, 800.0, 800.0,  // 5 clean
            180.0,                               // out of range (<300)
            2400.0,                              // out of range (>2000)
            800.0, 800.0, 800.0, 800.0, 800.0,  // 5 clean
            1200.0,                              // >30% jump from 800 -> +50%
        )
        val qualities = listOf(
            1, 1, 1, 1, 1,
            0, 0,
            1, 1, 1, 1, 1,
            1,
            1,
            1, 1, 1, 1, 1,
            1,
        )
        val res = computePpgSignalQuality(
            listOf(RingTestFixtures.ppgEv(1000, t0, ibis, qualities)),
            { it.cu },
            RingTestFixtures.UTC,
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals(20, res.totalSamples)
        assertEquals(18, res.inRangeCount)        // 18/20 = 90.0%
        assertEquals(2, res.outOfRangeCount)
        assertEquals(90.0, res.inRangePct!!, 1e-9)
        assertEquals(2, res.firmwareFlaggedCount) // 18/20 = 90.0%
        assertEquals(90.0, res.firmwarePassPct!!, 1e-9)
        assertEquals(1, res.jumpArtifactCount)    // only (800 -> 1200)
        // Valid pairs: indices 1..11 (11 pairs) + indices 15..19 (5 pairs) = 16 evaluated pairs
        assertEquals(16, res.evaluatedPairCount)
        assertEquals(100.0 / 16.0, res.jumpArtifactPct!!, 1e-9)
        // Clean beats: 15 (5 + 5 + 5) -> 75% clean yield -> "moderate noise"
        assertEquals(15, res.cleanSampleCount)
        assertEquals(75.0, res.cleanYieldPct!!, 1e-9)
        assertEquals(25.0, res.overallArtifactPct!!, 1e-9)
        assertEquals("moderate noise", res.fitGrade)
    }

    @Test
    fun ppgQualityDoesNotBridgeJumpAcrossFiveMinuteBurstGaps() {
        val t0 = RingTestFixtures.epochSec(2026, 12, 17, 14, 0)
        // Burst 1 at 14:00: 10 beats at 500 ms (fast walk). Burst 2 at 14:05: 10 beats at 900 ms (rest).
        // 500 -> 900 is +80%, but across a 5-minute gap it is NOT an ectopic beat jump!
        val events = listOf(
            RingTestFixtures.ppgEv(ds = 1_000L, cu = t0, ibis = List(10) { 500.0 }, qualities = List(10) { 1 }),
            RingTestFixtures.ppgEv(ds = 4_000L, cu = t0 + 300L, ibis = List(10) { 900.0 }, qualities = List(10) { 1 }),
        )
        val res = computePpgSignalQuality(events, { it.cu }, RingTestFixtures.UTC)
        assertEquals(CardState.Ready, res.state)
        assertEquals(0, res.jumpArtifactCount)
        assertEquals(18, res.evaluatedPairCount) // 9 pairs + 9 pairs
        assertEquals(100.0, res.cleanYieldPct!!, 1e-9)
        assertEquals(1, res.hourlyBuckets.size)
        assertEquals("14:00", res.hourlyBuckets.first().label)
    }

    @Test
    fun ppgQualityClassifiesNoisySignalAndBuildsMultipleHourlyBuckets() {
        val h1 = RingTestFixtures.epochSec(2026, 12, 17, 14, 15)
        val h2 = RingTestFixtures.epochSec(2026, 12, 17, 15, 20)
        val events = listOf(
            RingTestFixtures.ppgEv(1000, h1, List(10) { 800.0 }, List(10) { 0 }), // 0% clean
            RingTestFixtures.ppgEv(37_000, h2, List(10) { 800.0 }, List(10) { 1 }), // 100% clean
        )
        val res = computePpgSignalQuality(events, { it.cu }, RingTestFixtures.UTC)
        assertEquals(CardState.Ready, res.state)
        assertEquals(50.0, res.cleanYieldPct!!, 1e-9)
        assertEquals("noisy signal", res.fitGrade)
        assertEquals(2, res.hourlyBuckets.size)
        assertEquals(0.0, res.hourlyBuckets[0].cleanPct, 1e-9)
        assertEquals(100.0, res.hourlyBuckets[1].cleanPct, 1e-9)
    }

    @Test
    fun ppgQualityHandlesNaNAndMissingQualityArrayWithoutCrashing() {
        val t0 = RingTestFixtures.epochSec(2026, 12, 17, 16, 0)
        val ibis = List(18) { 750.0 } + listOf(Double.NaN, 760.0)
        // Packet without quality array -> firmwarePassPct is null, NaN rejected as out-of-range
        val ev = RingTestFixtures.ppgEv(1000, t0, ibis, qualities = null)
        val res = computePpgSignalQuality(listOf(ev), { it.cu }, RingTestFixtures.UTC)
        assertEquals(CardState.Ready, res.state)
        assertEquals(20, res.totalSamples)
        assertNull(res.firmwarePassPct)
        assertEquals(1, res.outOfRangeCount)
        assertEquals(19, res.inRangeCount)
        assertEquals(95.0, res.inRangePct!!, 1e-9)
        assertEquals(95.0, res.cleanYieldPct!!, 1e-9)
    }

    @Test
    fun ppgQualityBridgesContiguousBurstPacketsWithinFifteenSeconds() {
        val t0 = RingTestFixtures.epochSec(2026, 12, 17, 17, 0)
        // Packet 2 arrives 5 seconds (50 ds) after Packet 1, jumping from 600 ms to 1000 ms (+66.7% > 30%)
        val events = listOf(
            RingTestFixtures.ppgEv(1000, t0, List(10) { 600.0 }, List(10) { 1 }),
            RingTestFixtures.ppgEv(1050, t0 + 5, List(10) { 1000.0 }, List(10) { 1 }),
        )
        val res = computePpgSignalQuality(events, { it.cu }, RingTestFixtures.UTC)
        assertEquals(CardState.Ready, res.state)
        assertEquals(19, res.evaluatedPairCount) // 9 + 9 + 1 cross-packet bridge
        assertEquals(1, res.jumpArtifactCount)
    }

    // ── Feature Sessions ──────────────────────────────────────────────────────────────────────

    @Test
    fun featureSessionsGatesOnEmpty() {
        val res = computeFeatureSessions(emptyList()) { it.cu }
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(0, res.totalEvents)
        assertNull(res.normalCompletionPct)
        assertNull(res.latest)
    }

    @Test
    fun featureSessionsCategorizesStartsNormalEndsInterruptionsAndErrors() {
        val t0 = 1_700_000_000L
        val events = listOf(
            // Daytime HR (id=2): system start + normal end
            RingTestFixtures.featureSessionEv(100, t0, featureId = 2, sessionStatus = 1, statusName = "start_by_system"),
            RingTestFixtures.featureSessionEv(200, t0 + 300, featureId = 2, sessionStatus = 3, statusName = "end_normal_period", value = 5),
            // Daytime HR: start + motion interruption (no status_name -> code fallback!)
            RingTestFixtures.featureSessionEv(300, t0 + 600, featureId = 2, sessionStatus = 1),
            RingTestFixtures.featureSessionEv(400, t0 + 700, featureId = 2, sessionStatus = 4),
            // SpO2 (id=4): off-finger interruption + unexpected error
            RingTestFixtures.featureSessionEv(500, t0 + 900, featureId = 4, sessionStatus = 11, statusName = "end_ring_not_in_finger"),
            RingTestFixtures.featureSessionEv(600, t0 + 1200, featureId = 4, sessionStatus = 7, statusName = "end_unexpected_error"),
            // Resting HR (id=8): normal resting HR completion
            RingTestFixtures.featureSessionEv(700, t0 + 1500, featureId = 8, sessionStatus = 9, statusName = "end_resting_hr_detection"),
        )

        val res = computeFeatureSessions(events) { it.cu }
        assertEquals(CardState.Ready, res.state)
        assertEquals(7, res.totalEvents)
        assertEquals(2, res.startCount)
        assertEquals(2, res.normalEndCount) // end_normal_period + end_resting_hr_detection
        assertEquals(2, res.interruptedCount) // motion abort + off finger
        assertEquals(1, res.errorCount) // unexpected error
        // 2 normal / 5 total ends = 40.0%
        assertEquals(40.0, res.normalCompletionPct!!, 1e-9)
        assertEquals(3, res.byFeature.size)
        assertEquals("Daytime HR", res.byFeature.first().label)
        assertEquals(4, res.byFeature.first().totalCount)
        assertEquals("Resting HR", res.latest!!.featureLabel)
        assertEquals("RHR complete", res.latest!!.statusLabel)
    }

    @Test
    fun featureSessionsStartOnlyYieldsNullCompletionRate() {
        val t0 = 1_700_000_000L
        val res = computeFeatureSessions(
            listOf(RingTestFixtures.featureSessionEv(100, t0, featureId = 11, sessionStatus = 1))
        ) { it.cu }
        assertEquals(CardState.Ready, res.state)
        assertEquals(1, res.startCount)
        assertNull(res.normalCompletionPct)
        assertEquals("Real Steps", res.latest!!.featureLabel)
    }
}
