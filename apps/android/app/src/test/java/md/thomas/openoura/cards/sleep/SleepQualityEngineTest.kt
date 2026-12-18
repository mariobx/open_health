package md.thomas.openoura.cards.sleep

import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.sleep.SleepTestFixtures.night
import md.thomas.openoura.cards.sleep.SleepTestFixtures.stageRun
import md.thomas.openoura.cards.sleep.SleepTestFixtures.summaryOf
import md.thomas.openoura.cards.sleep.SleepTestFixtures.textbookHypnogram960
import md.thomas.openoura.data.NightMetrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepQualityEngineTest {

    // ── Card 8: Sleep Efficiency & Time in Bed vs Asleep ────────────────────────────────────

    @Test
    fun sleepEfficiencyEmptyAndBelowGate() {
        assertEquals(
            CardState.NeedsData("nights with sleep efficiency", 0, 3),
            computeSleepEfficiency(summaryOf()).state,
        )
        // Model-free nights without efficiency, metrics, or stages must stay gated
        val unstaged = listOf(
            night("2026-04-01", inBedH = 8.0),
            night("2026-04-02", inBedH = 7.5),
            night("2026-04-03", inBedH = 8.0),
        )
        assertEquals(
            CardState.NeedsData("nights with sleep efficiency", 0, 3),
            computeSleepEfficiency(summaryOf(unstaged)).state,
        )
    }

    @Test
    fun sleepEfficiencyUsesStoredMetricsAndStagesFallbackInOrder() {
        val nights = listOf(
            // 1. Direct stored efficiency = 90%, inBed = 480m -> asleep = 432m, awake = 48m
            night("2026-04-01", inBedH = 8.0, efficiency = 90.0),
            // 2. Derived from metrics.asleepMin (420m) / inBed (480m) = 87.5%
            night("2026-04-02", inBedH = 8.0, metrics = NightMetrics(asleepMin = 420.0)),
            // 3. Derived from stages: 80 asleep + 20 wake = 80.0%
            night("2026-04-03", inBedH = 5.0, stages = stageRun(4 to 10, 2 to 80, 4 to 10)),
        )
        val res = computeSleepEfficiency(summaryOf(nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.nightCount)
        assertEquals((90.0 + 87.5 + 80.0) / 3.0, res.meanEfficiencyPct!!, 1e-6)
        assertEquals(80.0, res.latestEfficiencyPct!!, 1e-6)
        assertEquals("on target", res.status) // 85.83% >= 85%
        assertEquals(2, res.meetingTargetCount)
        assertEquals(0, res.lowEfficiencyCount)
    }

    @Test
    fun sleepEfficiencyFlagsBelowTargetAndFiltersOutOfRangeValues() {
        val nights = listOf(
            night("2026-04-01", inBedH = 8.0, efficiency = 70.0),
            night("2026-04-02", inBedH = 8.0, efficiency = 72.0),
            night("2026-04-03", inBedH = 8.0, efficiency = 74.0),
            night("2026-04-04", inBedH = 8.0, efficiency = Double.NaN),
            night("2026-04-05", inBedH = 8.0, efficiency = 150.0), // > 100 -> rejected
            night("2026-04-06", inBedH = 8.0, efficiency = -10.0), // < 1 -> rejected
        )
        val res = computeSleepEfficiency(summaryOf(nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.nightCount)
        assertEquals(72.0, res.meanEfficiencyPct!!, 1e-9)
        assertEquals("below target", res.status)
        assertEquals(3, res.lowEfficiencyCount)
    }

    // ── Card 9: Latency (SOL) & WASO ────────────────────────────────────────────────────────

    @Test
    fun latencyWasoGatesAtThreeStagedNights() {
        val two = listOf(
            night("2026-04-01", metrics = NightMetrics(solMin = 10.0, wasoMin = 15.0)),
            night("2026-04-02", metrics = NightMetrics(solMin = 12.0, wasoMin = 18.0)),
        )
        assertEquals(CardState.NeedsData("staged nights", 2, 3), computeLatencyAndWaso(summaryOf(two)).state)
    }

    @Test
    fun latencyWasoPrefersRustMetricsAndFallsBackToSmoothedStages() {
        val nights = listOf(
            night("2026-04-01", inBedH = 8.0, metrics = NightMetrics(solMin = 10.0, wasoMin = 15.0)),
            night("2026-04-02", inBedH = 8.0, metrics = NightMetrics(solMin = 14.0, wasoMin = 20.0)),
            // Fallback from textbookHypnogram960 (960 x 30s = 8h): 20 wake onset = 10m SOL, 10+20 mid wake = 15m WASO
            night("2026-04-03", inBedH = 8.0, stages = textbookHypnogram960()),
        )
        val res = computeLatencyAndWaso(summaryOf(nights, age = 35.0))
        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.nightCount)
        assertEquals((10.0 + 14.0 + 10.0) / 3.0, res.meanSolMin!!, 1e-6)
        assertEquals((15.0 + 20.0 + 15.0) / 3.0, res.meanWasoMin!!, 1e-6)
        assertEquals(20.0, res.wasoGoodLimitMin, 1e-9)
        assertEquals("fast", res.solStatus) // 11.3m <= 15m
        assertEquals("good", res.wasoStatus) // 16.7m <= 20m
        assertEquals(3, res.solWithinGoodCount)
        assertEquals(3, res.wasoWithinGoodCount)
    }

    @Test
    fun latencyWasoUsesOlderAdultWasoThresholdAndFiltersNegatives() {
        val nights = listOf(
            night("2026-04-01", metrics = NightMetrics(solMin = 35.0, wasoMin = 28.0)),
            night("2026-04-02", metrics = NightMetrics(solMin = 40.0, wasoMin = 26.0)),
            night("2026-04-03", metrics = NightMetrics(solMin = 45.0, wasoMin = 27.0)),
            night("2026-04-04", metrics = NightMetrics(solMin = -5.0, wasoMin = 10.0)),
            night("2026-04-05", metrics = NightMetrics(solMin = 10.0, wasoMin = Double.NaN)),
        )
        val older = computeLatencyAndWaso(summaryOf(nights, age = 68.0))
        assertEquals(CardState.Ready, older.state)
        assertEquals(3, older.nightCount)
        assertEquals(30.0, older.wasoGoodLimitMin, 1e-9)
        assertEquals("elevated", older.solStatus) // 40m > 30m
        assertEquals("good", older.wasoStatus)     // 27m <= 30m for >= 65
        assertEquals(3, older.wasoWithinGoodCount)
    }

    // ── Card 10: Sleep Fragmentation & Awakenings ───────────────────────────────────────────

    @Test
    fun sleepFragmentationGatesAndComputesStatsFromMetricsAndStages() {
        assertEquals(
            CardState.NeedsData("staged nights", 0, 3),
            computeSleepFragmentation(summaryOf()).state,
        )

        val nights = listOf(
            night("2026-04-01", inBedH = 8.0, metrics = NightMetrics(fragIndex = 6.0, awakenings = 1)),
            night("2026-04-02", inBedH = 8.0, metrics = NightMetrics(fragIndex = 9.0, awakenings = 3)),
            night("2026-04-03", inBedH = 8.0, stages = textbookHypnogram960()),
        )
        val res = computeSleepFragmentation(summaryOf(nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.nightCount)
        // textbookHypnogram960 has 13 stage transitions inside sleep span over 450m asleep = 1.733 /h, 2 awakenings (both >= 5m!)
        assertEquals("2026-04-03", res.quietestNight!!.date)
        assertEquals("2026-04-02", res.mostFragmentedNight!!.date)
        assertEquals(2.0, res.meanLongAwakenings5m!!, 1e-9)
        assertEquals("consolidated", res.status) // mean < 8.0
    }

    @Test
    fun sleepFragmentationClassifiesElevatedAndFiltersBadMetrics() {
        val nights = listOf(
            night("2026-04-01", metrics = NightMetrics(fragIndex = 16.0, awakenings = 6)),
            night("2026-04-02", metrics = NightMetrics(fragIndex = 18.0, awakenings = 8)),
            night("2026-04-03", metrics = NightMetrics(fragIndex = 14.0, awakenings = 4)),
            night("2026-04-04", metrics = NightMetrics(fragIndex = -1.0, awakenings = 2)),
            night("2026-04-05", metrics = NightMetrics(fragIndex = 10.0, awakenings = -3)),
        )
        val res = computeSleepFragmentation(summaryOf(nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.nightCount)
        assertEquals(16.0, res.meanFragIndex!!, 1e-9)
        assertEquals(6.0, res.meanAwakenings!!, 1e-9)
        assertEquals("elevated", res.status)
    }

    // ── Card 11: Sleep Architecture Mix vs Age Norms ────────────────────────────────────────

    @Test
    fun stageAgeNormsReflectLifespanBrackets() {
        val young = sleepStageNormsForAge(22.0)
        val adult = sleepStageNormsForAge(35.0)
        val midlife = sleepStageNormsForAge(58.0)
        val older = sleepStageNormsForAge(72.0)
        val fallback = sleepStageNormsForAge(null)

        assertEquals("18 to 25", young.ageBandLabel)
        assertEquals("26 to 49", adult.ageBandLabel)
        assertEquals("50 to 64", midlife.ageBandLabel)
        assertEquals("65+", older.ageBandLabel)
        assertEquals("26 to 49", fallback.ageBandLabel)
        // Ohayon 2004 lifespan direction: deep norm drops and light/wake rise with age
        assertTrue(young.deep.lowPct > adult.deep.lowPct && adult.deep.lowPct > midlife.deep.lowPct && midlife.deep.lowPct > older.deep.lowPct)
        assertTrue(young.light.highPct < older.light.highPct)
        assertTrue(young.wake.highPct < older.wake.highPct)
    }

    @Test
    fun sleepArchitectureGatesAndChecksAllFourStagesAgainstNorms() {
        assertEquals(
            CardState.NeedsData("staged nights", 0, 3),
            computeSleepArchitecture(summaryOf()).state,
        )

        val nights = listOf(
            night("2026-04-01", inBedH = 8.0, deepPct = 18.0, lightPct = 52.0, remPct = 22.0, wakePct = 8.0),
            night("2026-04-02", inBedH = 8.0, deepPct = 20.0, lightPct = 50.0, remPct = 23.0, wakePct = 7.0),
            // Fallback from raw stages: 18 deep, 54 light, 22 rem, 6 wake (100 epochs)
            night("2026-04-03", inBedH = 8.0, stages = stageRun(1 to 18, 2 to 54, 3 to 22, 4 to 6)),
        )
        val res = computeSleepArchitecture(summaryOf(nights, age = 32.0))
        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.nightCount)
        assertEquals((18.0 + 20.0 + 18.0) / 3.0, res.meanDeepPct!!, 1e-6)
        assertEquals((52.0 + 50.0 + 54.0) / 3.0, res.meanLightPct!!, 1e-6)
        assertEquals((22.0 + 23.0 + 22.0) / 3.0, res.meanRemPct!!, 1e-6)
        assertEquals((8.0 + 7.0 + 6.0) / 3.0, res.meanWakePct!!, 1e-6)
        assertEquals(4, res.stagesInNormCount)
    }

    @Test
    fun sleepArchitectureDetectsOutOfNormStagesAndRejectsCorruptShares() {
        val nights = listOf(
            night("2026-04-01", deepPct = 5.0, lightPct = 72.0, remPct = 10.0, wakePct = 13.0),
            night("2026-04-02", deepPct = 6.0, lightPct = 70.0, remPct = 11.0, wakePct = 13.0),
            night("2026-04-03", deepPct = 7.0, lightPct = 68.0, remPct = 12.0, wakePct = 13.0),
            night("2026-04-04", deepPct = Double.NaN, lightPct = 50.0, remPct = 20.0, wakePct = 10.0),
            night("2026-04-05", deepPct = 50.0, lightPct = 50.0, remPct = 50.0, wakePct = 50.0), // sum 200 -> invalid
        )
        val res = computeSleepArchitecture(summaryOf(nights, age = 30.0))
        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.nightCount)
        assertEquals(0, res.stagesInNormCount)
        assertEquals("below norm", res.rows.first { it.norm.code == 1 }.status)
        assertEquals("below norm", res.rows.first { it.norm.code == 3 }.status)
        assertEquals("above norm", res.rows.first { it.norm.code == 2 }.status)
        assertEquals("above norm", res.rows.first { it.norm.code == 4 }.status)
    }

    // ── Card 12: Restorative Share & Night Half Balance ─────────────────────────────────────

    @Test
    fun ultradianBalanceGatesAndComputesFrontDeepBackRemAndRestorativeShare() {
        assertEquals(
            CardState.NeedsData("staged nights", 0, 3),
            computeUltradianBalance(summaryOf()).state,
        )

        val nights = listOf(
            night(
                "2026-04-01",
                inBedH = 8.0,
                deepPct = 20.0,
                lightPct = 50.0,
                remPct = 22.0,
                wakePct = 8.0,
                metrics = NightMetrics(deepFirstHalfPct = 75.0, remFirstHalfPct = 25.0),
            ),
            night(
                "2026-04-02",
                inBedH = 8.0,
                deepPct = 18.0,
                lightPct = 52.0,
                remPct = 24.0,
                wakePct = 6.0,
                metrics = NightMetrics(deepFirstHalfPct = 85.0, remFirstHalfPct = 35.0),
            ),
            // Fallback from stages: all deep in first half (100%), all REM in second half (remFirst=0% -> remSecond=100%)
            night(
                "2026-04-03",
                inBedH = 8.0,
                stages = stageRun(1 to 160, 2 to 320, 2 to 320, 3 to 160),
            ),
        )
        val res = computeUltradianBalance(summaryOf(nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.nightCount)
        // Deep 1st half: (75 + 85 + 100) / 3 = 86.667%
        assertEquals((75.0 + 85.0 + 100.0) / 3.0, res.meanDeepFirstHalfPct!!, 1e-6)
        // REM 2nd half: (75 + 65 + 100) / 3 = 80.0%
        assertEquals(80.0, res.meanRemSecondHalfPct!!, 1e-6)
        assertEquals(3, res.frontLoadedDeepNights)
        assertEquals(3, res.backLoadedRemNights)
        assertEquals("typical split", res.patternLabel)
        // Restorative %: night1=42%, night2=42%, night3=(160+160)/960=33.333%
        assertEquals((42.0 + 42.0 + (320.0 / 960.0 * 100.0)) / 3.0, res.meanRestorativePct!!, 1e-4)
    }

    @Test
    fun ultradianBalanceClassifiesShiftedSplit() {
        val nights = (1..3).map { d ->
            night(
                "2026-04-0$d",
                inBedH = 8.0,
                metrics = NightMetrics(deepFirstHalfPct = 40.0, remFirstHalfPct = 65.0), // remSecond = 35%
            )
        }
        val res = computeUltradianBalance(summaryOf(nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(40.0, res.meanDeepFirstHalfPct!!, 1e-9)
        assertEquals(35.0, res.meanRemSecondHalfPct!!, 1e-9)
        assertEquals("shifted split", res.patternLabel)
        assertEquals(0, res.frontLoadedDeepNights)
        assertEquals(0, res.backLoadedRemNights)
    }

    // ── Card 13: Ultradian Sleep Cycles & REM Latency ───────────────────────────────────────

    @Test
    fun cyclesRemLatencyGatesAndComputesNormalProfileFromMetricsAndStages() {
        assertEquals(
            CardState.NeedsData("staged nights", 0, 3),
            computeCyclesAndRemLatency(summaryOf()).state,
        )

        val nights = listOf(
            night(
                "2026-04-01",
                inBedH = 8.0,
                metrics = NightMetrics(asleepMin = 450.0, cycles = 5, remLatencyMin = 90.0),
            ),
            night(
                "2026-04-02",
                inBedH = 8.0,
                metrics = NightMetrics(asleepMin = 400.0, cycles = 4, remLatencyMin = 100.0),
            ),
            // Fallback from textbookHypnogram960: 450m asleep, 4 cycles, 90m REM latency -> est cycle len = 112.5m
            night("2026-04-03", inBedH = 8.0, stages = textbookHypnogram960()),
        )
        val res = computeCyclesAndRemLatency(summaryOf(nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.nightCount)
        assertEquals((5.0 + 4.0 + 4.0) / 3.0, res.meanCycles!!, 1e-6)
        assertEquals((90.0 + 100.0 + 90.0) / 3.0, res.meanRemLatencyMin!!, 1e-6)
        assertEquals(90.0, res.medianRemLatencyMin!!, 1e-6)
        assertEquals("typical range", res.remLatencyStatus)
        assertEquals(3, res.normalCycleNights)
        assertEquals(3, res.normalRemLatencyNights)
        // Cycle lengths: 450/5=90, 400/4=100, 450/4=112.5 -> mean = 100.833m
        assertEquals((90.0 + 100.0 + 112.5) / 3.0, res.meanCycleLenMin!!, 1e-6)
    }

    @Test
    fun cyclesRemLatencyHandlesZeroRemNightsWithoutCrashOrDivideByZero() {
        val nights = listOf(
            night("2026-04-01", inBedH = 6.0, metrics = NightMetrics(asleepMin = 300.0, cycles = 0, remLatencyMin = null)),
            night("2026-04-02", inBedH = 6.0, metrics = NightMetrics(asleepMin = 320.0, cycles = 2, remLatencyMin = 45.0)),
            night("2026-04-03", inBedH = 6.0, metrics = NightMetrics(asleepMin = 340.0, cycles = 2, remLatencyMin = 55.0)),
        )
        val res = computeCyclesAndRemLatency(summaryOf(nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.nightCount)
        assertEquals(2, res.remLatencyCount)
        assertEquals(50.0, res.meanRemLatencyMin!!, 1e-9)
        assertEquals("short", res.remLatencyStatus) // 50m < 70m
        assertEquals(0, res.normalCycleNights)
        // Only the 2 nights with cycles > 0 contribute to cycle length: 160m and 170m -> 165m
        assertEquals(165.0, res.meanCycleLenMin!!, 1e-9)
    }

    @Test
    fun cyclesRemLatencyHandlesExtendedLatencyAndNullRemLatencyOnly() {
        val nights = (1..3).map { d ->
            night("2026-04-0$d", metrics = NightMetrics(asleepMin = 420.0, cycles = 3, remLatencyMin = 150.0))
        }
        val res = computeCyclesAndRemLatency(summaryOf(nights))
        assertEquals("extended", res.remLatencyStatus)
        assertEquals(0, res.normalRemLatencyNights)

        val noRem = (1..3).map { d ->
            night("2026-04-0$d", metrics = NightMetrics(asleepMin = 300.0, cycles = 0, remLatencyMin = null))
        }
        val resNoRem = computeCyclesAndRemLatency(summaryOf(noRem))
        assertEquals(CardState.Ready, resNoRem.state)
        assertNull(resNoRem.meanRemLatencyMin)
        assertNull(resNoRem.meanCycleLenMin)
        assertNull(resNoRem.remLatencyStatus)
    }

    @Test
    fun partialRustMetricsFallsBackPerFieldToSmoothedStages() {
        // Rust metrics supplies solMin = 12.0, leaves wasoMin null -> fallback computes wasoMin = 15.0 from stages
        val nights = listOf(
            night(
                "2026-04-01",
                inBedH = 8.0,
                stages = textbookHypnogram960(),
                metrics = NightMetrics(solMin = 12.0, wasoMin = null),
            ),
            night("2026-04-02", inBedH = 8.0, metrics = NightMetrics(solMin = 12.0, wasoMin = 15.0)),
            night("2026-04-03", inBedH = 8.0, metrics = NightMetrics(solMin = 12.0, wasoMin = 15.0)),
        )
        val res = computeLatencyAndWaso(summaryOf(nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(12.0, res.meanSolMin!!, 1e-6)
        assertEquals(15.0, res.meanWasoMin!!, 1e-6)
    }

    @Test
    fun sleepArchitectureInfersMissingWakePctFromRemainder() {
        // wakePct omitted -> inferred as 100 - (18 + 52 + 22) = 8%
        val nights = (1..3).map { d ->
            night("2026-04-0$d", inBedH = 8.0, deepPct = 18.0, lightPct = 52.0, remPct = 22.0, wakePct = null)
        }
        val res = computeSleepArchitecture(summaryOf(nights, age = 35.0))
        assertEquals(CardState.Ready, res.state)
        assertEquals(8.0, res.meanWakePct!!, 1e-9)
        assertEquals(4, res.stagesInNormCount)
    }

    @Test
    fun ultradianBalanceHandlesPartialSplit() {
        // Front-loaded deep (70% >= 60%), but REM also front-loaded (remFirst=65% -> remSecond=35% < 60%)
        val nights = (1..3).map { d ->
            night("2026-04-0$d", inBedH = 8.0, metrics = NightMetrics(deepFirstHalfPct = 70.0, remFirstHalfPct = 65.0))
        }
        val res = computeUltradianBalance(summaryOf(nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals("partial split", res.patternLabel)
        assertEquals(3, res.frontLoadedDeepNights)
        assertEquals(0, res.backLoadedRemNights)
    }
}
