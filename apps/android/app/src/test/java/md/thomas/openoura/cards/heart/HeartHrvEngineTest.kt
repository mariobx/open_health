package md.thomas.openoura.cards.heart

import md.thomas.openoura.aggregations.computeCardiologyHrv
import md.thomas.openoura.cards.core.CardState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

class HeartHrvEngineTest {

    // ── Beat Series Extraction ───────────────────────────────────────────────────────────────

    @Test
    fun extractBeatSeriesWalksBackTimestampsWithinPacketAndSplitsGaps() {
        val t0 = 1_760_000_000L
        // Packet 1 at t0+10.0s: [800, 800] -> beat times [t0+9.2, t0+10.0]
        // Packet 2 at t0+11.6s: [800, 800] -> beat times [t0+10.8, t0+11.6] -> dt=0.8s -> SAME run!
        // Packet 3 at t0+120.0s: [820, 830] -> dt > 5s -> NEW run!
        val events = listOf(
            HeartTestFixtures.timeSyncEvent(ds = 0L, unixSec = t0),
            HeartTestFixtures.greenIbiEvent(ds = 100L, cu = t0 + 10L, ibis = listOf(800.0, 800.0), qualities = listOf(1, 1)),
            HeartTestFixtures.greenIbiEvent(ds = 116L, cu = t0 + 12L, ibis = listOf(800.0, 800.0), qualities = listOf(1, 1)),
            HeartTestFixtures.greenIbiEvent(ds = 1200L, cu = t0 + 120L, ibis = listOf(820.0, 830.0), qualities = listOf(1, 1)),
        )
        val ctx = HeartTestFixtures.context(events = events)
        val series = extractBeatSeries(ctx.events, ctx.ringClock, emptyList())

        assertTrue(series.hasWallClockTimestamps)
        assertEquals(6, series.beats.size)
        assertEquals(2, series.contiguousRuns.size)
        assertEquals(4, series.contiguousRuns[0].size)
        assertEquals(2, series.contiguousRuns[1].size)
        // Verify exact walk-back on packet 1
        assertEquals(t0 + 9.2, series.beats[0].timeSec, 1e-6)
        assertEquals(t0 + 10.0, series.beats[1].timeSec, 1e-6)
    }

    @Test
    fun extractBeatSeriesRejectsLowQualityAndOutOfRangeBeats() {
        val t0 = 1_760_000_000L
        val events = listOf(
            HeartTestFixtures.timeSyncEvent(ds = 0L, unixSec = t0),
            HeartTestFixtures.greenIbiEvent(
                ds = 100L,
                cu = t0 + 10L,
                ibis = listOf(800.0, 810.0, 150.0, 820.0, 2400.0),
                qualities = listOf(1, 0, 1, 1, 1),
            ),
        )
        val ctx = HeartTestFixtures.context(events = events)
        val series = extractBeatSeries(ctx.events, ctx.ringClock, emptyList())

        assertEquals(listOf(800.0, 820.0), series.beats.map { it.ibiMs })
        assertEquals(1, series.rejectedLowQuality)
        assertEquals(2, series.rejectedOutOfRange)
        assertEquals(2, series.contiguousRuns.size) // split by bad beats in between
    }

    @Test
    fun extractBeatSeriesFallsBackToTelemetryIbiMsAndSplitsAtArtifacts() {
        val raw = listOf(800.0, 810.0, Double.NaN, 820.0, 830.0, -50.0, 840.0)
        val series = extractBeatSeries(emptyList(), null, raw)

        assertEquals(5, series.beats.size)
        assertEquals(2, series.rejectedOutOfRange)
        assertEquals(3, series.contiguousRuns.size)
        assertEquals(listOf(800.0, 810.0), series.contiguousRuns[0].map { it.ibiMs })
        assertEquals(listOf(820.0, 830.0), series.contiguousRuns[1].map { it.ibiMs })
        assertEquals(listOf(840.0), series.contiguousRuns[2].map { it.ibiMs })
    }

    // ── 5. Time-Domain HRV & HRV Triangular Index (Task Force 1996) ──────────────────────────

    @Test
    fun timeDomainHrvEmptyAndBelowGateNeeds30Beats() {
        val empty = computeTimeDomainHrv(emptyList())
        assertTrue(empty.state is CardState.NeedsData)
        assertEquals(0, (empty.state as CardState.NeedsData).have)
        assertEquals(30, (empty.state as CardState.NeedsData).need)

        val below = computeTimeDomainHrv(List(29) { 800.0 + (it % 2) * 40.0 })
        assertTrue(below.state is CardState.NeedsData)
        assertEquals(29, (below.state as CardState.NeedsData).have)
        assertNull(below.triangularIndex)
    }

    @Test
    fun timeDomainHrvExactlyAtGateComputesExactSdnnRmssdPnn50AndHti() {
        // 30 alternating beats: 800, 860, 800, 860, ...
        // Every successive diff is ±60 ms (60/800 = 7.5% <= 20% ectopic limit)
        // Mean = 830 ms; SDNN = sqrt(30 * 30^2 / 29) = sqrt(27000/29)
        // RMSSD = 60.0 ms; pNN50 = 100%; 15 beats in bin floor(800/7.8125)=102, 15 in bin floor(860/7.8125)=110
        // HTI = 30 / 15 = 2.0
        val ibis = List(30) { if (it % 2 == 0) 800.0 else 860.0 }
        val res = computeTimeDomainHrv(ibis)

        assertEquals(CardState.Ready, res.state)
        assertEquals(30, res.beatCount)
        assertEquals(29, res.validPairCount)
        assertEquals(0, res.ectopicRejected)
        assertEquals(830.0, res.meanNnMs!!, 1e-9)
        assertEquals(sqrt(27_000.0 / 29.0), res.sdnnMs!!, 1e-9)
        assertEquals(60.0, res.rmssdMs!!, 1e-9)
        assertEquals(100.0, res.pnn50Pct!!, 1e-9)
        assertEquals(2.0, res.triangularIndex!!, 1e-9)
        assertEquals((res.sdnnMs!! / 830.0) * 100.0, res.cvnnPct!!, 1e-9)
    }

    @Test
    fun timeDomainHrvRejectsEctopicJumpsOver20PercentWithoutBridging() {
        // 30 valid beats of 800 ms + one ectopic spike at 1100 ms (37.5% jump on both sides)
        val ibis = MutableList(31) { 800.0 }
        ibis[15] = 1100.0
        val res = computeTimeDomainHrv(ibis)

        assertEquals(CardState.Ready, res.state)
        assertEquals(31, res.beatCount)
        assertEquals(2, res.ectopicRejected) // (800->1100) and (1100->800) rejected
        assertEquals(28, res.validPairCount)
        assertEquals(0.0, res.rmssdMs!!, 1e-9) // all non-ectopic adjacent pairs are 800->800
    }

    @Test
    fun timeDomainHrvTriangularIndexAndTinnOnSymmetricTriangleHistogram() {
        // Construct exact symmetric discrete triangle across 7.8125 ms bins centered at bin 102 (~800.8 ms):
        // Counts: bin 98:2, 99:4, 100:6, 101:8, 102:10, 103:8, 104:6, 105:4, 106:2 -> Total N = 50, Peak Y = 10
        // Exact HTI = 50 / 10 = 5.0
        // Exact triangle base goes to 0 at bins 97 and 107 -> width = 10 * 7.8125 = 78.125 ms!
        val binOffsets = listOf(-4 to 2, -3 to 4, -2 to 6, -1 to 8, 0 to 10, 1 to 8, 2 to 6, 3 to 4, 4 to 2)
        val ibis = ArrayList<Double>()
        for ((off, count) in binOffsets) {
            val center = (102 + off + 0.5) * HTI_BIN_WIDTH_MS
            repeat(count) { ibis.add(center) }
        }
        val res = computeTimeDomainHrv(ibis)
        assertEquals(CardState.Ready, res.state)
        assertEquals(50, res.beatCount)
        assertEquals(5.0, res.triangularIndex!!, 1e-9)
        assertNotNull(res.tinnMs)
        assertEquals(10.0 * HTI_BIN_WIDTH_MS, res.tinnMs!!, 1e-6)
    }

    @Test
    fun timeDomainHrvConstantSeriesGuardsZeroVarianceAndNullTinn() {
        val res = computeTimeDomainHrv(List(40) { 800.0 })
        assertEquals(CardState.Ready, res.state)
        assertEquals(0.0, res.sdnnMs!!, 1e-9)
        assertEquals(0.0, res.rmssdMs!!, 1e-9)
        assertEquals(1.0, res.triangularIndex!!, 1e-9) // all 40 in one bin -> 40/40 = 1.0
        assertNull(res.tinnMs) // single bin cannot fit a triangle width
    }

    // ── 6. Inherited Poincare & Baevsky Stress Index ─────────────────────────────────────────

    @Test
    fun inheritedPoincareCardiologyHrvWorksOnTelemetryIbiMs() {
        val ibis = List(40) { i -> 820.0 + (i % 4) * 20.0 }
        val res = computeCardiologyHrv(ibis)
        assertEquals(40, res.beatCount)
        assertEquals(39, res.validPairCount)
        assertNotNull(res.sd1Ms)
        assertNotNull(res.sd2Ms)
        assertNotNull(res.baevskyStressIndex)
        assertEquals(39, res.poincarePairs.size)
    }

    // ── 7. Lomb-Scargle Frequency-Domain LF / HF ─────────────────────────────────────────────

    @Test
    fun lombScargleEmptyAndBelowBeatAndSpanGates() {
        val empty = computeLombScargleFromIbis(emptyList())
        assertTrue(empty.state is CardState.NeedsData)
        assertEquals(60, (empty.state as CardState.NeedsData).need)

        // 59 beats -> below beat gate
        val tooFew = computeLombScargleFromIbis(List(59) { 800.0 })
        assertTrue(tooFew.state is CardState.NeedsData)
        assertEquals(59, (tooFew.state as CardState.NeedsData).have)

        // 60 very fast beats at 400 ms -> total span ~23.6 s < 45 s span gate
        val tooShortSpan = computeLombScargleFromIbis(List(60) { 400.0 })
        assertTrue(tooShortSpan.state is CardState.NeedsData)
        assertEquals(45, (tooShortSpan.state as CardState.NeedsData).need)
    }

    @Test
    fun lombScarglePureLfSinusoidPeaksAt010HzWithHighLfNu() {
        // 150 seconds of RR modulated purely at 0.10 Hz (dead center of LF 0.04-0.15 Hz)
        val beats = ArrayList<BeatPoint>()
        var t = 0.0
        while (t <= 150.0) {
            val rr = 800.0 + 45.0 * sin(2.0 * PI * 0.10 * t)
            beats.add(BeatPoint(timeSec = t, ibiMs = rr))
            t += rr / 1000.0
        }
        val res = computeLombScargleFromBeats(beats)

        assertEquals(CardState.Ready, res.state)
        assertNotNull(res.peakLfHz)
        assertEquals(0.10, res.peakLfHz!!, 0.01)
        assertTrue("Expected LFnu > 85%, got ${res.lfNuPct}", res.lfNuPct!! > 85.0)
        assertTrue("Expected HFnu < 15%, got ${res.hfNuPct}", res.hfNuPct!! < 15.0)
        assertEquals(100.0, res.lfNuPct!! + res.hfNuPct!!, 1e-6)
        assertTrue("Expected LF/HF > 5, got ${res.lfHfRatio}", res.lfHfRatio!! > 5.0)
        assertEquals("sympathetic tilt", res.balanceLabel)
    }

    @Test
    fun lombScarglePureHfSinusoidPeaksAt025HzWithHighHfNuAndVagalLabel() {
        // 150 seconds of RR modulated purely at 0.25 Hz (respiratory sinus arrhythmia in HF 0.15-0.40 Hz)
        val beats = ArrayList<BeatPoint>()
        var t = 0.0
        while (t <= 150.0) {
            val rr = 850.0 + 45.0 * sin(2.0 * PI * 0.25 * t)
            beats.add(BeatPoint(timeSec = t, ibiMs = rr))
            t += rr / 1000.0
        }
        val res = computeLombScargleFromBeats(beats)

        assertEquals(CardState.Ready, res.state)
        assertEquals(0.25, res.peakHfHz!!, 0.01)
        assertTrue("Expected HFnu > 85%, got ${res.hfNuPct}", res.hfNuPct!! > 85.0)
        assertTrue("Expected LF/HF < 0.2, got ${res.lfHfRatio}", res.lfHfRatio!! < 0.2)
        assertEquals("vagal dominant", res.balanceLabel)
    }

    @Test
    fun lombScargleHandlesUnevenGappedSamplingWithoutResampling() {
        // Drop 30% of beats irregularly (simulating real wearable PPG dropout) on a 0.25 Hz signal
        val beats = ArrayList<BeatPoint>()
        var t = 0.0
        var idx = 0
        while (t <= 180.0) {
            val rr = 820.0 + 40.0 * sin(2.0 * PI * 0.25 * t)
            if (idx % 3 != 0) {
                beats.add(BeatPoint(timeSec = t, ibiMs = rr))
            }
            t += rr / 1000.0
            idx++
        }
        val res = computeLombScargleFromBeats(beats)

        assertEquals(CardState.Ready, res.state)
        assertEquals(0.25, res.peakHfHz!!, 0.015)
        assertTrue("Expected HF dominance despite gaps, got HFnu=${res.hfNuPct}", res.hfNuPct!! > 75.0)
    }

    @Test
    fun lombScargleConstantIbiSeriesDoesNotProduceNaN() {
        val beats = List(80) { i -> BeatPoint(timeSec = i * 0.8, ibiMs = 800.0) }
        val res = computeLombScargleFromBeats(beats)

        assertEquals(CardState.Ready, res.state)
        assertEquals(0.0, res.lfPowerMs2!!, 1e-9)
        assertEquals(0.0, res.hfPowerMs2!!, 1e-9)
        assertNull(res.lfHfRatio)
        assertNull(res.lfNuPct)
    }

    // ── 8. Short-Term Fractal Scaling DFA alpha1 (Peng 1995 / Gronwald 2020) ─────────────────

    @Test
    fun dfaAlpha1BelowGateAndExactlyAt64BeatsGate() {
        val below = computeDfaAlpha1(List(63) { i -> 800.0 + (i % 5) * 10.0 })
        assertTrue(below.state is CardState.NeedsData)
        assertEquals(63, (below.state as CardState.NeedsData).have)
        assertEquals(64, (below.state as CardState.NeedsData).need)
        assertNull(below.alpha1)

        val rng = Random(1234L)
        val exact = computeDfaAlpha1(List(64) { 800.0 + rng.nextGaussian() * 25.0 })
        assertEquals(CardState.Ready, exact.state)
        assertEquals(64, exact.pooledBeats)
        assertNotNull(exact.alpha1)
        assertEquals(13, exact.scales.size) // n = 4..16
    }

    @Test
    fun dfaAlpha1WhiteNoiseYieldsAlphaNear050() {
        // Theoretical Peng (1995) DFA alpha1 of uncorrelated white noise is 0.50
        val rng = Random(42L)
        val whiteNoise = List(500) { (850.0 + rng.nextGaussian() * 25.0).coerceIn(600.0, 1100.0) }
        val res = computeDfaAlpha1(whiteNoise)

        assertEquals(CardState.Ready, res.state)
        assertNotNull(res.alpha1)
        assertTrue("Expected white noise alpha1 near 0.50, got ${res.alpha1}", res.alpha1!! in 0.35..0.68)
        assertTrue("Expected strong log-log linearity R2 > 0.90, got ${res.rSquared}", res.rSquared!! > 0.90)
    }

    @Test
    fun dfaAlpha1RandomWalkYieldsAlphaNear150() {
        // Theoretical Peng (1995) DFA alpha1 of Brownian random walk (integrated white noise) is 1.50
        val rng = Random(77L)
        val walk = ArrayList<Double>(500)
        var x = 850.0
        for (i in 0 until 500) {
            x = (x + rng.nextGaussian() * 4.0).coerceIn(650.0, 1050.0)
            walk.add(x)
        }
        val res = computeDfaAlpha1(walk)

        assertEquals(CardState.Ready, res.state)
        assertNotNull(res.alpha1)
        assertTrue("Expected Brownian walk alpha1 near 1.50, got ${res.alpha1}", res.alpha1!! in 1.20..1.75)
        assertEquals("over-correlated", res.regime)
    }

    @Test
    fun dfaAlpha1PoolsMultipleBurstsWithoutBridgingGapsAndGuardsConstant() {
        // 4 separate 20-beat bursts separated by 10-minute gaps -> 80 pooled beats across 4 bursts
        val rng = Random(99L)
        val runs = (0 until 4).map { b ->
            val baseT = b * 600.0
            (0 until 20).map { i ->
                BeatPoint(timeSec = baseT + i * 0.8, ibiMs = 800.0 + rng.nextGaussian() * 20.0)
            }
        }
        val pooled = computeDfaAlpha1FromRuns(runs)
        assertEquals(CardState.Ready, pooled.state)
        assertEquals(80, pooled.pooledBeats)
        assertEquals(4, pooled.runCount)
        assertNotNull(pooled.alpha1)

        // Constant series -> F(n) == 0 -> guarded cleanly without NaN
        val constant = computeDfaAlpha1(List(80) { 800.0 })
        assertEquals(CardState.Ready, constant.state)
        assertNull(constant.alpha1)
    }

    // ── 9. Vagal Braking PRSA Deceleration & Acceleration Capacity (Bauer 2006) ──────────────

    @Test
    fun prsaCapacityExactBauerFormulaHandChecked() {
        // Repeating 4-beat sawtooth: [800, 800, 840, 840] repeated 15 times (60 beats total)
        // Look at deceleration anchors (RR[i] > RR[i-1]):
        // Occurs at every index i % 4 == 2 where RR[i-2]=800, RR[i-1]=800, RR[i]=840, RR[i+1]=840
        // Exact Bauer contribution = (840 + 840 - 800 - 800) / 4 = +20.0 ms!
        // Look at acceleration anchors (RR[i] < RR[i-1]):
        // Occurs at every index i % 4 == 0 (for i >= 4) where RR[i-2]=840, RR[i-1]=840, RR[i]=800, RR[i+1]=800
        // Exact Bauer contribution = (800 + 800 - 840 - 840) / 4 = -20.0 ms!
        val pattern = listOf(800.0, 800.0, 840.0, 840.0)
        val ibis = List(60) { i -> pattern[i % 4] }
        val res = computePrsaCapacity(ibis)

        assertEquals(CardState.Ready, res.state)
        assertEquals(60, res.beatCount)
        assertEquals(20.0, res.decelerationCapacityMs!!, 1e-9)
        assertEquals(-20.0, res.accelerationCapacityMs!!, 1e-9)
        assertEquals(1.0, res.dcAcRatio!!, 1e-9)
        assertEquals("strong vagal braking", res.vagalBand)
        assertEquals(9, res.waveform.size) // offsets -4 .. +4
    }

    @Test
    fun prsaCapacityRejectsEctopicStencilsAndGatesOnAnchorsAndBeats() {
        val below = computePrsaCapacity(List(39) { i -> if (i % 2 == 0) 800.0 else 820.0 })
        assertTrue(below.state is CardState.NeedsData)
        assertEquals(40, (below.state as CardState.NeedsData).need)

        // Repeating wave with an ectopic spike at 1200 ms (+50%) injected in the middle
        val pattern = listOf(800.0, 800.0, 820.0, 820.0)
        val ibis = MutableList(60) { i -> pattern[i % 4] }
        ibis[30] = 1200.0 // >20% jump rejects stencils touching index 30, leaving clean +10 ms DC!
        val res = computePrsaCapacity(ibis)

        assertEquals(CardState.Ready, res.state)
        assertEquals(10.0, res.decelerationCapacityMs!!, 1e-9)
        assertEquals(-10.0, res.accelerationCapacityMs!!, 1e-9)
    }

    @Test
    fun prsaCapacityConstantSeriesGatesCleanlyWithoutNaN() {
        // Constant 800 ms has 0 deceleration anchors and 0 acceleration anchors -> NeedsData
        val res = computePrsaCapacity(List(60) { 800.0 })
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(0, res.decelerationAnchorCount)
        assertEquals(0, res.accelerationAnchorCount)
        assertNull(res.decelerationCapacityMs)
    }
}
