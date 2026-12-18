package md.thomas.openoura.cards.ring

import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.Summary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RingSystemEngineTest {

    // ── BLE Sync Cadence ──────────────────────────────────────────────────────────────────────

    @Test
    fun bleSyncCadenceGatesWhenNoSyncEvidence() {
        val res = computeBleSyncCadence(
            events = emptyList(),
            unixOf = { it.cu },
            livePulse = Core.LivePulse(),
            nowUnix = 1_700_000_000L,
            zoneId = RingTestFixtures.UTC,
        )
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(0, res.sessionCount)
    }

    @Test
    fun bleSyncCadenceClustersBurstEventsAndComputesExactMedianInterval() {
        val t0 = 1_700_000_000L
        // Session 1 at t0: 2 BLE packets + 1 time_sync within 90s -> 1 clustered session
        // Session 2 at t0 + 30m (1800s): 1 BLE packet
        // Session 3 at t0 + 90m (5400s): 1 time_sync
        // Session 4 at t0 + 180m (10800s): 1 BLE packet
        // Inter-session gaps: 30m, 60m, 90m -> exact median = 60.0m
        val events = listOf(
            RingTestFixtures.bleEv(100, t0),
            RingTestFixtures.bleEv(400, t0 + 30),
            RingTestFixtures.timeSyncEv(900, t0 + 90),
            RingTestFixtures.bleEv(18_100, t0 + 1800),
            RingTestFixtures.timeSyncEv(54_100, t0 + 5400),
            RingTestFixtures.bleEv(108_100, t0 + 10_800),
        )
        val res = computeBleSyncCadence(
            events = events,
            unixOf = { it.cu },
            livePulse = Core.LivePulse(lastSyncUnix = t0 + 10_800),
            nowUnix = t0 + 11_700, // 15 min after latest sync
            zoneId = RingTestFixtures.UTC,
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals(4, res.bleEventCount)
        assertEquals(2, res.timeSyncCount)
        assertEquals(4, res.sessionCount)
        assertEquals(60.0, res.medianIntervalMin!!, 1e-9)
        assertEquals(30.0, res.minIntervalMin!!, 1e-9)
        assertEquals(90.0, res.maxIntervalMin!!, 1e-9)
        assertEquals(15.0, res.minutesSinceLastSync!!, 1e-9)
        assertEquals("fresh", res.freshnessState)
    }

    @Test
    fun bleSyncCadenceWorksFromLivePulseOnlyAndClassifiesOverdue() {
        val syncTime = 1_700_000_000L
        val res = computeBleSyncCadence(
            events = emptyList(),
            unixOf = { it.cu },
            livePulse = Core.LivePulse(lastSyncUnix = syncTime),
            nowUnix = syncTime + 20L * 3600L, // 20 hours ago -> overdue (> 12h)
            zoneId = RingTestFixtures.UTC,
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals(1, res.sessionCount)
        assertNull(res.medianIntervalMin)
        assertEquals(1200.0, res.minutesSinceLastSync!!, 1e-9)
        assertEquals("overdue", res.freshnessState)
    }

    @Test
    fun bleSyncCadenceClampsNegativeClockSkewToZeroMinutes() {
        val syncTime = 1_700_010_000L
        val res = computeBleSyncCadence(
            events = listOf(RingTestFixtures.timeSyncEv(100, syncTime)),
            unixOf = { it.cu },
            livePulse = Core.LivePulse(),
            nowUnix = syncTime - 300L,
            zoneId = RingTestFixtures.UTC,
        )
        assertEquals(0.0, res.minutesSinceLastSync!!, 1e-9)
    }

    // ── Ring RTC Clock Drift & Anchor Health ──────────────────────────────────────────────────

    @Test
    fun rtcClockGatesWhenNoAnchorsPresent() {
        val empty = computeRtcClockHealth(emptyList(), null)
        assertTrue(empty.state is CardState.NeedsData)
        assertEquals("no anchors", empty.status)

        val noAnchors = computeRtcClockHealth(
            listOf(RingTestFixtures.ev(1000, TAG_TEMP_EVENT, 1_700_000_000L)),
            null,
        )
        assertTrue(noAnchors.state is CardState.NeedsData)
        assertEquals(1, noAnchors.bootEpochCount)
    }

    @Test
    fun rtcClockSingleAnchorActivatesAtGateAndComputesCaptureOffset() {
        val u = 1_700_000_000L
        val events = listOf(RingTestFixtures.rtcBeaconEv(ds = 10_000L, unixTime = u, cu = u + 4L))
        val clock = EventStore.RingClock(events)
        val res = computeRtcClockHealth(events, clock)

        assertEquals(CardState.Ready, res.state)
        assertEquals(1, res.totalAnchors)
        assertEquals(1, res.rtcBeaconCount)
        assertEquals(0, res.ringTimeSyncCount)
        assertEquals("single anchor", res.status)
        assertNull(res.medianDriftPpm)
        assertEquals(4.0, res.medianLiveCaptureOffsetSec!!, 1e-9)
        assertEquals(0.0, res.medianClockResidualSec!!, 1e-9)
    }

    @Test
    fun rtcClockComputesExactCrystalDriftInPpmAndSecondsPerDay() {
        val t0 = 1_700_000_000L
        // 10,000 wall seconds elapsed; ring counter advanced 100,010 ds = 10,001.0 s (+1.0s)
        // drift = +1.0 / 10,000 = +100 ppm = +8.64 s/day -> healthy (<= 500 ppm)
        val events = listOf(
            RingTestFixtures.ringStartEv(ds = 0L, cu = t0),
            RingTestFixtures.timeSyncEv(ds = 1_000L, unixTime = t0, cu = t0),
            RingTestFixtures.rtcBeaconEv(ds = 101_010L, unixTime = t0 + 10_000L, cu = t0 + 10_002L),
        )
        val clock = EventStore.RingClock(events)
        val res = computeRtcClockHealth(events, clock)

        assertEquals(CardState.Ready, res.state)
        assertEquals(2, res.totalAnchors)
        assertEquals(1, res.rtcBeaconCount)
        assertEquals(1, res.ringTimeSyncCount)
        assertEquals(1, res.bootMarkerCount)
        assertEquals(1, res.bootEpochCount)
        assertEquals(1, res.consistentIntervalCount)
        assertEquals(0, res.anomalousIntervalCount)
        assertEquals(100.0, res.medianDriftPpm!!, 1e-6)
        assertEquals(8.64, res.medianDriftSecPerDay!!, 1e-6)
        assertEquals("healthy", res.status)
    }

    @Test
    fun rtcClockFlagsElevatedDriftAndStallJumpsAndSplitsBootEpochs() {
        val t0 = 1_700_000_000L
        // Boot epoch 1: high drift (+800 ppm -> 10,000s wall, 10,008.0s counter)
        // Boot epoch 2 (ds resets backwards below maxDs - 6h): stalled counter (100,000s wall, 10,000s counter -> >2% stall!)
        val events = listOf(
            RingTestFixtures.timeSyncEv(ds = 500_000L, unixTime = t0, cu = t0),
            RingTestFixtures.rtcBeaconEv(ds = 600_080L, unixTime = t0 + 10_000L, cu = t0 + 10_000L),
            // Backward jump resets boot epoch (1000 < 600080 - 216000)
            RingTestFixtures.ringStartEv(ds = 1_000L, cu = t0 + 20_000L),
            RingTestFixtures.timeSyncEv(ds = 2_000L, unixTime = t0 + 20_000L, cu = t0 + 20_000L),
            RingTestFixtures.rtcBeaconEv(ds = 102_000L, unixTime = t0 + 120_000L, cu = t0 + 120_000L),
        )
        val clock = EventStore.RingClock(events)
        val res = computeRtcClockHealth(events, clock)

        assertEquals(CardState.Ready, res.state)
        assertEquals(2, res.bootEpochCount)
        assertEquals(1, res.consistentIntervalCount)
        assertEquals(1, res.anomalousIntervalCount)
        assertEquals(800.0, res.medianDriftPpm!!, 1e-6)
        assertEquals("stall / jump", res.status)
    }

    @Test
    fun rtcClockRecognizesPhoneFallbackOnlyAnchors() {
        val t0 = 1_700_000_000L
        val events = listOf(
            RingTestFixtures.timeSyncEv(ds = 1_000L, unixTime = t0, cu = t0, source = "phone"),
            RingTestFixtures.timeSyncEv(ds = 37_000L, unixTime = t0 + 3600L, cu = t0 + 3600L, source = "phone"),
        )
        val res = computeRtcClockHealth(events, EventStore.RingClock(events))
        assertEquals(CardState.Ready, res.state)
        assertEquals(2, res.phoneFallbackCount)
        assertEquals(0, res.consistentIntervalCount)
        assertEquals("phone fallback", res.status)
        assertNull(res.medianDriftPpm)
    }

    @Test
    fun rtcClockFlagsElevatedDriftWithoutStall() {
        val t0 = 1_700_000_000L
        // +800 ppm drift (within 2% stall tolerance, above 500 ppm elevated drift threshold)
        val events = listOf(
            RingTestFixtures.timeSyncEv(ds = 1_000L, unixTime = t0, cu = t0),
            RingTestFixtures.rtcBeaconEv(ds = 101_080L, unixTime = t0 + 10_000L, cu = t0 + 10_000L),
        )
        val res = computeRtcClockHealth(events, EventStore.RingClock(events))
        assertEquals(CardState.Ready, res.state)
        assertEquals(800.0, res.medianDriftPpm!!, 1e-6)
        assertEquals(0, res.anomalousIntervalCount)
        assertEquals("elevated drift", res.status)
    }

    @Test
    fun dayOneLiveRingFiveSnapshotActivatesElevenCardsAndGatesChargeCycles() {
        // Mirrors Mario's Day-1 Ring 5 setup: ~2.5 hours of raw events, zero nights, no charge jump yet.
        val t0 = RingTestFixtures.epochSec(2026, 12, 17, 14, 0)
        val events = ArrayList<EventStore.Ev>()
        events.add(RingTestFixtures.ringStartEv(ds = 0L, cu = t0, fw = "2.1.25", bootloader = "1.0.4", api = "2.1.0", reason = 4L))
        events.add(RingTestFixtures.timeSyncEv(ds = 100L, unixTime = t0, cu = t0))
        events.add(RingTestFixtures.wearEv(ds = 200L, cu = t0 + 20, state = 3, text = "374"))
        events.add(RingTestFixtures.stateChangeEv(ds = 500L, cu = t0 + 50, state = 3, text = "fea off"))
        events.add(RingTestFixtures.bleEv(ds = 600L, cu = t0 + 60))
        events.add(RingTestFixtures.featureSessionEv(ds = 700L, cu = t0 + 70, featureId = 2, sessionStatus = 1, statusName = "start_by_system"))
        events.add(RingTestFixtures.featureSessionEv(ds = 1_200L, cu = t0 + 120, featureId = 2, sessionStatus = 3, statusName = "end_normal_period", value = 5))
        events.add(RingTestFixtures.selfTestEv(ds = 1_500L, cu = t0 + 150, subtype = 0x01))
        for (k in 0 until 15) {
            val offsetSec = k * 600L
            events.add(RingTestFixtures.ppgEv(ds = 2_000L + offsetSec * 10L, cu = t0 + offsetSec, ibis = listOf(600.0, 610.0), qualities = listOf(1, 1)))
        }
        events.add(RingTestFixtures.rtcBeaconEv(ds = 90_105L, unixTime = t0 + 9_000L, cu = t0 + 9_001L))

        val batterySamples = listOf(
            RingTestFixtures.battery(t0, 68, 4040),
            RingTestFixtures.battery(t0 + 4_500L, 67, 4032),
            RingTestFixtures.battery(t0 + 9_000L, 66, 4024),
        )
        val ctx = md.thomas.openoura.cards.core.CardContext(
            summary = RingTestFixtures.summaryWithDevice(serial = "R5-DAY1", firmware = "2.1.25", batteryPct = 66),
            quickRaw = null,
            livePulse = Core.LivePulse(totalEvents = events.size.toLong(), lastSyncUnix = t0 + 9_000L),
            telemetry = md.thomas.openoura.aggregations.RawRingTelemetry(batterySamples = batterySamples),
            events = events,
            nowUnix = t0 + 9_300L,
        )
        val unixOf: (EventStore.Ev) -> Long? = { ctx.unixOf(it) }

        assertEquals(CardState.Ready, computeRingBatteryCard(ctx.telemetry.batterySamples).state)
        assertTrue(computeChargeCycles(ctx.telemetry.batterySamples, ctx.nowUnix).state is CardState.NeedsData)
        assertEquals(CardState.Ready, computeBatteryVoltageCurve(ctx.telemetry.batterySamples).state)
        assertEquals(CardState.Ready, buildRingSensorStreams(ctx.quickRaw, ctx.events).state)
        assertEquals(CardState.Ready, computePpgSignalQuality(ctx.events, unixOf, RingTestFixtures.UTC).state)
        assertEquals(CardState.Ready, computeFeatureSessions(ctx.events, unixOf).state)
        assertEquals(CardState.Ready, computeWearAndStateTimeline(ctx.events, unixOf, ctx.nowUnix, RingTestFixtures.UTC).state)
        assertEquals(CardState.Ready, computeHourlyCoverageHeatmap(ctx.events, unixOf, RingTestFixtures.UTC).state)
        assertEquals(CardState.Ready, computeStorageInventory(ctx.summary, ctx.livePulse, ctx.quickRaw, ctx.events, unixOf, RingTestFixtures.UTC).state)
        assertEquals(CardState.Ready, computeBleSyncCadence(ctx.events, unixOf, ctx.livePulse, ctx.nowUnix, RingTestFixtures.UTC).state)
        assertEquals(CardState.Ready, computeRtcClockHealth(ctx.events, ctx.ringClock).state)
        assertEquals(CardState.Ready, computeHardwareDiagnostics(ctx.summary, ctx.quickRaw, ctx.events, unixOf).state)
    }

    // ── Hardware, Firmware & Self-Test Diagnostics ────────────────────────────────────────────

    @Test
    fun hardwareDiagnosticsGatesWhenNoDeviceBootOrSelfTestEvidence() {
        val res = computeHardwareDiagnostics(
            summary = Summary(),
            quickRaw = null,
            events = emptyList(),
            unixOf = { it.cu },
        )
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(0, res.evidenceCount)
    }

    @Test
    fun hardwareDiagnosticsParsesBootsFirmwareHistoryAndSelfTestSubtypes() {
        val t0 = 1_700_000_000L
        val events = listOf(
            RingTestFixtures.ringStartEv(ds = 10, cu = t0, fw = "2.1.20", bootloader = "1.0.3", api = "2.0.9", reason = 4L),
            RingTestFixtures.ringStartEv(ds = 500, cu = t0 + 86_400L, fw = "2.1.25", bootloader = "1.0.4", api = "2.1.0", reason = 4L),
            RingTestFixtures.ringStartEv(ds = 900, cu = t0 + 172_800L, fw = "2.1.25", bootloader = "1.0.4", api = "2.1.0", reason = 1L),
            RingTestFixtures.selfTestEv(ds = 1000, cu = t0 + 173_000L, subtype = 0x02),
            RingTestFixtures.selfTestEv(ds = 1010, cu = t0 + 173_010L, subtype = 0x02),
            RingTestFixtures.selfTestEv(ds = 1020, cu = t0 + 173_020L, subtype = 0x05),
            RingTestFixtures.ev(ds = 1030, tag = TAG_SCAN_START, cu = t0 + 173_030L),
        )
        val res = computeHardwareDiagnostics(
            summary = RingTestFixtures.summaryWithDevice(serial = "R5-XYZ", firmware = "2.1.25"),
            quickRaw = null,
            events = events,
            unixOf = { it.cu },
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals("R5-XYZ", res.serial)
        assertEquals("2.1.25", res.firmwareVersion)
        assertEquals("1.0.4", res.bootloaderVersion)
        assertEquals("2.1.0", res.apiVersion)
        assertEquals(listOf("2.1.20", "2.1.25"), res.firmwareHistory)
        assertEquals(3, res.bootCount)
        assertEquals(listOf(4L to 2, 1L to 1), res.bootReasonCounts)
        assertEquals(3, res.selfTestTotalCount)
        assertEquals(2, res.selfTestSubtypes.size)
        assertEquals("0x02", res.selfTestSubtypes[0].hexLabel)
        assertEquals(2, res.selfTestSubtypes[0].count)
        assertEquals(200.0 / 3.0, res.selfTestSubtypes[0].sharePct, 1e-6)
        assertEquals(1, res.radioScanEvents)
    }

    @Test
    fun hardwareDiagnosticsDecodesRawFourteenByteRingStartFallback() {
        val t0 = 1_700_000_000L
        val rawBody = RingTestFixtures.rawRingStartBody(
            reason = 7L,
            fw = Triple(2, 1, 25),
            bootloader = Triple(1, 2, 3),
            api = Triple(2, 1, 0),
        )
        val rawBootEv = RingTestFixtures.ev(ds = 100L, tag = TAG_RING_START, cu = t0, json = null, body = rawBody)
        val res = computeHardwareDiagnostics(
            summary = Summary(),
            quickRaw = null,
            events = listOf(rawBootEv),
            unixOf = { it.cu },
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals("2.1.25", res.firmwareVersion)
        assertEquals("1.2.3", res.bootloaderVersion)
        assertEquals("2.1.0", res.apiVersion)
        assertEquals(listOf(7L to 1), res.bootReasonCounts)
    }
}
