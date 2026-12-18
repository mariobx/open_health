package md.thomas.openoura.cards.sleep

import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.NightSeries
import md.thomas.openoura.data.SleepDebtSummary
import md.thomas.openoura.data.Summary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SleepVisualEngineTest {

    // ── Widget 6: Multi-Night Sleep Architecture Streamgraph ────────────────────────────────

    @Test
    fun sleepArchitectureStream_emptyAndTooFewNights_returnsNeedsData() {
        assertTrue(computeSleepArchitectureStream(Summary()).state is CardState.NeedsData)

        val twoStaged = Summary(
            nights = listOf(
                stagedNight(LocalDate.of(2026, 4, 1)),
                stagedNight(LocalDate.of(2026, 4, 2)),
            )
        )
        val res = computeSleepArchitectureStream(twoStaged)
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(2, res.stagedNightsCount)
    }

    @Test
    fun sleepArchitectureStream_normalizesStagePercentagesAndComputesDelta() {
        val start = LocalDate.of(2026, 4, 1)
        val nights = (0 until 14).map { i ->
            val d = start.plusDays(i.toLong())
            // First 7 nights: ~36% Deep+REM; last 7 nights: ~48% Deep+REM (intentional rounding drift sum = 102)
            val deep = if (i < 7) 16.0 else 22.0
            val rem = if (i < 7) 20.0 else 26.0
            val light = if (i < 7) 58.0 else 48.0
            val wake = 8.0
            stagedNight(d, inBedH = 8.0, deep = deep, rem = rem, light = light, wake = wake)
        }

        val res = computeSleepArchitectureStream(
            Summary(nights = nights, sleepDebt = SleepDebtSummary(valid = true, needH = 7.8, validDays = 14))
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals(14, res.stagedNightsCount)
        assertEquals(7.8, res.sleepNeedHours, 1e-6)
        assertNotNull(res.restorativePctDeltaVsPrior7)
        assertTrue(res.restorativePctDeltaVsPrior7!! > 10.0)

        // Every point must normalize to 100.0% and stage hours must sum to totalHours.
        for (p in res.allNights) {
            assertEquals(100.0, p.deepPct + p.remPct + p.lightPct + p.wakePct, 1e-6)
            assertEquals(p.totalHours, p.deepHours + p.remHours + p.lightHours + p.wakeHours, 1e-6)
        }

        val slice7 = sliceArchitectureStream(res, SleepStreamWindow.D7)
        assertEquals(7, slice7.points.size)
        assertFalse(slice7.isBucketed)
    }

    @Test
    fun sleepArchitectureStream_derivesSharesFromStagesWhenPctFieldsMissing() {
        val start = LocalDate.of(2026, 4, 1)
        // 100 epochs: 20 Deep (1), 50 Light (2), 20 REM (3), 10 Wake (4)
        val stages = List(20) { 1 } + List(50) { 2 } + List(20) { 3 } + List(10) { 4 }
        val nights = (0 until 4).map { i ->
            val d = start.plusDays(i.toLong())
            NightRow(
                date = d.toString(),
                ymd = d.toString(),
                start = "00:30",
                end = "08:30",
                inBedH = 8.0,
                stages = stages,
            )
        }
        val res = computeSleepArchitectureStream(Summary(nights = nights))
        assertEquals(CardState.Ready, res.state)
        val p = res.allNights.first()
        assertEquals(20.0, p.deepPct, 1e-6)
        assertEquals(20.0, p.remPct, 1e-6)
        assertEquals(50.0, p.lightPct, 1e-6)
        assertEquals(10.0, p.wakePct, 1e-6)
    }

    @Test
    fun sleepArchitectureStream_multiYearAllWindow_bucketsWeeklyOrMonthlySmoothly() {
        val start = LocalDate.of(2023, 1, 1)
        val nights = (0 until 1000).map { i ->
            stagedNight(start.plusDays(i.toLong()), inBedH = 7.4 + (i % 5) * 0.2)
        }
        val res = computeSleepArchitectureStream(Summary(nights = nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(1000, res.stagedNightsCount)

        val s90 = sliceArchitectureStream(res, SleepStreamWindow.D90)
        assertEquals(90, s90.points.size)
        assertFalse(s90.isBucketed)

        val sAll = sliceArchitectureStream(res, SleepStreamWindow.ALL)
        assertTrue(sAll.isBucketed)
        assertEquals(1000, sAll.totalNightsRepresented)
        assertTrue("ALL buckets should stay bounded for smooth Canvas rendering: ${sAll.points.size}", sAll.points.size <= 160)
        assertTrue(sAll.points.all { it.totalHours.isFinite() && it.restorativePct.isFinite() })
    }

    // ── Widget 7: 4-Node Markov Sleep Stage Transitions + Bout Persistence ──────────────────

    @Test
    fun sleepStageTransitions_emptyOrShortStages_returnsNeedsData() {
        assertTrue(computeSleepStageTransitions(Summary()).state is CardState.NeedsData)

        val tooShort = NightRow(
            date = "2026-04-01",
            ymd = "2026-04-01",
            start = "00:30",
            end = "01:00",
            inBedH = 0.5,
            stages = List(40) { 2 }, // < 60 epochs
        )
        val res = computeSleepStageTransitions(Summary(nights = listOf(tooShort)))
        assertTrue(res.state is CardState.NeedsData)
    }

    @Test
    fun sleepStageTransitions_trimsOuterWakeAndComputesExactMarkovMatrix() {
        // Leading 10 Wake (trimmed) + 20 Light + 20 Deep + 10 Light + 20 REM + 4 Wake + 16 Light + trailing 10 Wake (trimmed)
        // Total raw = 110 epochs, inBedH = 110 * 0.5 / 60 = 0.9167h -> epochMin = 0.5 min exactly.
        val stages = List(10) { 4 } +
            List(20) { 2 } +
            List(20) { 1 } +
            List(10) { 2 } +
            List(20) { 3 } +
            List(4) { 4 } +
            List(16) { 2 } +
            List(10) { 4 }
        val night = NightRow(
            date = "2026-04-05",
            ymd = "2026-04-05",
            start = "01:00",
            end = "01:55",
            inBedH = stages.size * 0.5 / 60.0,
            stages = stages,
        )

        val res = computeSleepStageTransitions(Summary(nights = listOf(night)))
        assertEquals(CardState.Ready, res.state)
        assertEquals(1, res.stagedNightsCount)
        assertNull(res.pool7Nights)

        val pool = res.latestNight!!
        // Transitions inside trimmed span:
        // Light->Deep (1), Deep->Light (1), Light->REM (1), REM->Wake (1), Wake->Light (1) = 5 total transitions!
        assertEquals(5, pool.totalTransitions)
        // Wake pull: 1 of 5 transitions (REM->Wake) = 20%
        assertEquals(20.0, pool.wakePullPct, 1e-6)

        // Row probabilities for every stage with outgoing shifts sum to 1.0!
        for (st in pool.stages) {
            if (st.outgoingTransitions > 0) {
                assertEquals(1.0, st.outgoingEdges.sumOf { it.probability }, 1e-6)
            }
        }

        // Light has 2 outgoing shifts: 1->Deep (50%), 1->REM (50%)
        val lightSum = pool.summaryFor(StageNode.LIGHT)
        assertEquals(2, lightSum.outgoingTransitions)
        assertEquals(3, lightSum.boutCount)
        // Deep single bout = 20 * 0.5 = 10.0 min
        assertEquals(10.0, pool.summaryFor(StageNode.DEEP).meanBoutMin!!, 1e-6)
        // Unbroken asleep runs: (20+20+10+20)=70 epochs (35m) and 16 epochs (8m) -> mean 21.5 min
        assertEquals(21.5, pool.meanUnbrokenSleepBoutMin!!, 1e-6)
    }

    @Test
    fun sleepStageTransitions_poolsSevenNightsWithoutCrossNightBridge() {
        val start = LocalDate.of(2026, 4, 1)
        val singleNightStages = List(30) { 2 } + List(30) { 1 } + List(30) { 3 } // 2 transitions per night (Light->Deep, Deep->REM)
        val nights = (0 until 5).map { i ->
            val d = start.plusDays(i.toLong())
            NightRow(
                date = d.toString(),
                ymd = d.toString(),
                start = "00:30",
                end = "08:00",
                inBedH = 7.5,
                stages = singleNightStages,
            )
        }
        val res = computeSleepStageTransitions(Summary(nights = nights))
        assertEquals(CardState.Ready, res.state)
        assertNotNull(res.pool7Nights)
        // 5 nights x 2 transitions each = exactly 10 (no fake REM->Light bridge across separate nights!)
        assertEquals(10, res.pool7Nights!!.totalTransitions)
        assertEquals(0.0, res.pool7Nights!!.wakePullPct, 1e-6)
    }

    // ── Widget 8: Overnight Restlessness & Stillness Timeline ───────────────────────────────

    @Test
    fun overnightRestlessness_emptyOrTooFewMotionEpochs_returnsNeedsData() {
        assertTrue(computeOvernightRestlessness(Summary()).state is CardState.NeedsData)

        val shortNight = NightRow(
            date = "2026-04-01",
            ymd = "2026-04-01",
            start = "23:00",
            end = "07:00",
            inBedH = 8.0,
            series = NightSeries(motion = List(8) { 0.0 }),
        )
        assertTrue(computeOvernightRestlessness(Summary(nights = listOf(shortNight))).state is CardState.NeedsData)
    }

    @Test
    fun overnightRestlessness_firstNightWithoutStaging_computesStillnessBurstsAndQuarters() {
        // 48 epochs over 8 hours (10 min per epoch).
        // First 36 epochs calm (0s), epochs 36..38 restless burst (18s), epochs 39..43 calm (1s),
        // epochs 44..45 high spike burst (25s), epochs 46..47 calm (0s).
        val motion = MutableList(48) { 0.0 }
        motion[36] = 18.0; motion[37] = 15.0; motion[38] = 12.0
        motion[39] = 1.0; motion[40] = 1.0; motion[41] = 1.0; motion[42] = 1.0; motion[43] = 1.0
        motion[44] = 25.0; motion[45] = 22.0

        val night = NightRow(
            date = "2026-04-01",
            ymd = "2026-04-01",
            start = "23:00",
            end = "07:00",
            inBedH = 8.0,
            stages = null, // NO ML staging needed!
            series = NightSeries(motion = motion),
        )

        val res = computeOvernightRestlessness(Summary(nights = listOf(night)))
        assertEquals(CardState.Ready, res.state)
        assertEquals(1, res.qualifyingNightsCount)
        assertEquals(48, res.epochCount)
        // 43 of 48 epochs <= 2.0s quiet threshold -> 89.58% still
        assertEquals(43.0 / 48.0 * 100.0, res.stillnessPct!!, 1e-4)
        // Longest still stretch = first 36 epochs x 10 min = 360 min
        assertEquals(360.0, res.longestStillStretchMin!!, 1e-4)
        // 2 discrete restless bursts (> 10s)
        assertEquals(2, res.restlessBursts)
        // All movement occurred in Q4 -> 2nd half share = 100%
        assertEquals(100.0, res.secondHalfMotionPct!!, 1e-4)
        assertEquals(25.0, res.peakMotionSec!!, 1e-6)
        assertNull(res.baselineStillnessPct) // only 1 night
    }

    @Test
    fun overnightRestlessness_baselineDeltaAndMaxPoolDownsampling_preservesSpikes() {
        val start = LocalDate.of(2026, 4, 1)
        val nights = (0 until 7).map { i ->
            val d = start.plusDays(i.toLong())
            // 300 epochs per night; prior nights are 90% still, latest night has a big 28s spike + 70% still
            val motion = MutableList(300) { idx ->
                when {
                    i == 6 && idx == 150 -> 28.0
                    i == 6 && idx < 90 -> 14.0
                    i < 6 && idx < 30 -> 14.0
                    else -> 0.5
                }
            }
            if (i == 6) {
                motion[0] = Double.NaN // verify non-finite samples are safely dropped
            }
            NightRow(
                date = d.toString(),
                ymd = d.toString(),
                start = "23:00",
                end = "07:00",
                inBedH = 8.0,
                series = NightSeries(motion = motion),
            )
        }

        val res = computeOvernightRestlessness(Summary(nights = nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(7, res.qualifyingNightsCount)
        assertNotNull(res.baselineStillnessPct)
        assertNotNull(res.stillnessDeltaPct)
        assertTrue("Latest night was less still than baseline: ${res.stillnessDeltaPct}", res.stillnessDeltaPct!! < -10.0)
        // Downsampled display bins capped at 120 AND max-pooling preserved the exact 28.0s spike!
        assertEquals(120, res.bins.size)
        assertEquals(28.0, res.bins.maxOf { it.motionSeconds }, 1e-6)
    }

    private fun stagedNight(
        wakeDate: LocalDate,
        inBedH: Double = 7.8,
        deep: Double = 20.0,
        rem: Double = 23.0,
        light: Double = 51.0,
        wake: Double = 6.0,
    ): NightRow = NightRow(
        date = wakeDate.toString(),
        ymd = wakeDate.toString(),
        start = "00:30",
        end = "08:18",
        inBedH = inBedH,
        deepPct = deep,
        remPct = rem,
        lightPct = light,
        wakePct = wake,
    )
}
