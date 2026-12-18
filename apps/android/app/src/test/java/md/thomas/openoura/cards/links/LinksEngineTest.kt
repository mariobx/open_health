package md.thomas.openoura.cards.links

import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.links.LinksTestFixtures.context
import md.thomas.openoura.cards.links.LinksTestFixtures.daily
import md.thomas.openoura.cards.links.LinksTestFixtures.evActivityMet
import md.thomas.openoura.cards.links.LinksTestFixtures.evGreenHr
import md.thomas.openoura.cards.links.LinksTestFixtures.evMotion
import md.thomas.openoura.cards.links.LinksTestFixtures.evTemp
import md.thomas.openoura.cards.links.LinksTestFixtures.evTimeSync
import md.thomas.openoura.cards.links.LinksTestFixtures.night
import md.thomas.openoura.data.NightSeries
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.math.pow

class LinksEngineTest {

    private val baseDate = LocalDate.of(2026, 3, 1)

    // ── Card 1: Strongest Links (Benjamini-Hochberg FDR) ────────────────────────────────────

    @Test
    fun strongestLinks_emptyAndBelowGateReportNeedsData() {
        val empty = buildStrongestLinks(Summary())
        assertTrue(empty.state is CardState.NeedsData)
        assertEquals(0, (empty.state as CardState.NeedsData).have)
        assertEquals(5, empty.state.need)

        val fourNights = (0 until 4).map { i ->
            night(baseDate.plusDays(i.toLong()), hrvMs = 50.0 + i * 5.0, rhr = 55.0 - i)
        }
        val below = buildStrongestLinks(Summary(nights = fourNights))
        assertTrue(below.state is CardState.NeedsData)
        assertEquals(4, (below.state as CardState.NeedsData).have)
    }

    @Test
    fun strongestLinks_atGateAndFdrVerifiedRanking() {
        // 10 nights where warmer skin temp strictly raises RHR and longer sleep strictly raises HRV
        val nights = (0 until 10).map { i ->
            val d = baseDate.plusDays(i.toLong())
            val tempC = 35.8 + i * 0.12
            val rhr = 50.0 + i * 1.4
            val sleepH = 6.0 + i * 0.3
            val hrv = 42.0 + i * 3.5
            night(d, inBedH = sleepH, hrvMs = hrv, rhr = rhr, skinTempC = tempC)
        }
        // Activity on days 0..8 where steps strictly increase with next-night HRV
        val actDaily = (0 until 9).associate { i ->
            baseDate.plusDays(i.toLong()).toString() to daily(steps = 4000.0 + i * 1000.0, activeKcal = 250.0 + i * 40.0)
        }

        val res = buildStrongestLinks(Summary(nights = nights, activityDaily = actDaily))
        assertEquals(CardState.Ready, res.state)
        assertTrue(res.testedCount >= 6)
        assertTrue(res.fdrVerifiedCount >= 2)
        assertEquals(10, res.maxPairN)

        val tempRhr = res.rankedLinks.first { it.id == "temp_same_rhr" }
        assertEquals(1.0, tempRhr.spearmanRho!!, 1e-9)
        assertTrue(tempRhr.fdrSignificant)
        assertTrue(tempRhr.fdrQ!! < 0.01)

        val stepsHrv = res.rankedLinks.first { it.id == "steps_next_hrv" }
        assertEquals(9, stepsHrv.n)
        assertEquals(1.0, stepsHrv.spearmanRho!!, 1e-9)
        assertTrue(stepsHrv.directionText.contains("higher tonight HRV"))
    }

    @Test
    fun strongestLinks_handlesConstantSeriesWithoutCrashing() {
        val nights = (0 until 6).map { i ->
            night(baseDate.plusDays(i.toLong()), inBedH = 7.5, hrvMs = 55.0, rhr = 52.0, skinTempC = 36.2)
        }
        val res = buildStrongestLinks(Summary(nights = nights))
        assertEquals(CardState.Ready, res.state)
        assertTrue(res.rankedLinks.all { it.spearmanRho == null && it.fdrQ == null })
    }

    // ── Card 2: Correlation Matrix Heatmap ──────────────────────────────────────────────────

    @Test
    fun correlationMatrix_symmetricAndGracefullyHandlesLiteMissingEfficiency() {
        val nights = (0 until 7).map { i ->
            val d = baseDate.plusDays(i.toLong())
            night(
                wakeDate = d,
                start = "22:%02d".format(i * 8),
                end = "06:30",
                inBedH = 8.0 - i * 0.25,
                hrvMs = 70.0 - i * 4.0,
                rhr = 48.0 + i * 1.5,
                skinTempC = 36.0 + i * 0.1,
                efficiency = null, // lite flavor: no staging
            )
        }
        val actDaily = (0 until 7).associate { i ->
            baseDate.plusDays(i.toLong()).toString() to daily(steps = 5000.0 + i * 800.0, activeKcal = 300.0 + i * 35.0)
        }

        val mat = buildCorrelationMatrix(Summary(nights = nights, activityDaily = actDaily))
        assertEquals(CardState.Ready, mat.state)
        assertEquals(8, mat.metrics.size)
        assertEquals(8, mat.cells.size)

        // Symmetry across all 8x8 pairs
        for (r in 0 until 8) {
            assertEquals(1.0, mat.cells[r][r].spearmanRho!!, 1e-9)
            for (c in 0 until 8) {
                assertEquals(mat.cells[r][c].n, mat.cells[c][r].n)
                assertEquals(mat.cells[r][c].spearmanRho, mat.cells[c][r].spearmanRho)
                assertEquals(mat.cells[r][c].ready, mat.cells[c][r].ready)
            }
        }

        // Efficiency column (index 3) is unready without blocking the other 21 pairs (7 choose 2 = 21)
        assertEquals(21, mat.readyOffDiagonalPairs)
        assertFalse(mat.cells[0][3].ready)
        assertEquals(0, mat.cells[0][3].n)

        // HRV (0) vs RHR (1) has exact rho = -1.0
        assertEquals(-1.0, mat.cells[0][1].spearmanRho!!, 1e-9)
        assertNotNull(mat.strongestPair)
        assertEquals(1.0, kotlin.math.abs(mat.strongestPair!!.rho), 1e-9)
    }

    @Test
    fun correlationMatrix_belowGateReportsNeedsData() {
        val nights = (0 until 4).map { i -> night(baseDate.plusDays(i.toLong()), hrvMs = 50.0 + i) }
        val mat = buildCorrelationMatrix(Summary(nights = nights))
        assertTrue(mat.state is CardState.NeedsData)
        assertEquals(4, (mat.state as CardState.NeedsData).have)
    }

    // ── Card 3: Activity Load -> Tonight's HRV & RHR ────────────────────────────────────────

    @Test
    fun activityToRecovery_alignsDayDStepsWithNightWakingDPlus1IncludingPostMidnight() {
        // Day D = Mar 1..Mar 6 steps = 4000..9000; night waking D+1 = Mar 2..Mar 7 HRV = 40 + 2*(steps/1000)
        // Include a post-midnight onset (00:30 -> 07:30) on Mar 5 to verify wakeYmd alignment!
        val actDaily = (0 until 6).associate { i ->
            baseDate.plusDays(i.toLong()).toString() to daily(steps = 4000.0 + i * 1000.0, activeKcal = 200.0 + i * 50.0)
        }
        val nights = (0 until 6).map { i ->
            val wake = baseDate.plusDays(i.toLong() + 1L)
            val steps = 4000.0 + i * 1000.0
            val start = if (i == 3) "00:30" else "23:00"
            night(wake, start = start, end = "07:30", hrvMs = 40.0 + 2.0 * (steps / 1000.0), rhr = 60.0 - 0.5 * (steps / 1000.0))
        }

        val res = buildActivityToRecovery(Summary(nights = nights, activityDaily = actDaily))
        assertEquals(CardState.Ready, res.state)
        assertEquals("Steps", res.primaryXLabel)
        assertEquals(6, res.primaryToHrv.n)
        assertEquals(2.0, res.slopeHrvPerUnit!!, 1e-9) // exact +2.0 ms per +1k steps
        assertEquals(-0.5, res.slopeRhrPer1kSteps!!, 1e-9) // exact -0.5 bpm per +1k steps
        assertEquals(1.0, res.primaryToHrv.pearsonR!!, 1e-9)
        assertNotNull(res.primaryToHrv.fisherCi95)
    }

    @Test
    fun activityToRecovery_fallsBackToActiveCalWhenStepsMissingAndGatesBelow5() {
        val actDaily = (0 until 5).associate { i ->
            baseDate.plusDays(i.toLong()).toString() to daily(steps = null, activeKcal = 200.0 + i * 100.0)
        }
        val nights = (0 until 5).map { i ->
            night(baseDate.plusDays(i.toLong() + 1L), hrvMs = 50.0 - i * 3.0)
        }
        val res = buildActivityToRecovery(Summary(nights = nights, activityDaily = actDaily))
        assertEquals(CardState.Ready, res.state)
        assertEquals("Active cal", res.primaryXLabel)
        assertEquals(-3.0, res.slopeHrvPerUnit!!, 1e-9) // -3.0 ms per +100 cal

        val below = buildActivityToRecovery(Summary(nights = nights.take(4), activityDaily = actDaily))
        assertTrue(below.state is CardState.NeedsData)
        assertEquals(4, (below.state as CardState.NeedsData).have)
    }

    // ── Card 4: Activity Load -> Tonight's Sleep Duration & Efficiency ──────────────────────

    @Test
    fun activityToSleep_handCheckedSlopeAndOptionalEfficiency() {
        // +100 active cal -> +0.25 h (+15 min) tonight sleep, +2% efficiency
        val actDaily = (0 until 6).associate { i ->
            baseDate.plusDays(i.toLong()).toString() to daily(steps = 5000.0 + i * 1000.0, activeKcal = 200.0 + i * 100.0)
        }
        val nights = (0 until 6).map { i ->
            night(baseDate.plusDays(i.toLong() + 1L), inBedH = 6.5 + i * 0.25, efficiency = 80.0 + i * 2.0)
        }

        val res = buildActivityToSleep(Summary(nights = nights, activityDaily = actDaily))
        assertEquals(CardState.Ready, res.state)
        assertEquals("Active cal", res.primaryXLabel)
        assertEquals(15.0, res.sleepMinPerUnit!!, 1e-9) // exact +15 min per +100 cal
        assertEquals(1.0, res.activeToEfficiency.spearmanRho!!, 1e-9)
        assertEquals(6, res.activeToEfficiency.n)
    }

    @Test
    fun activityToSleep_fallsBackToMetMinutesProfileWhenDailyStatsMissing() {
        val profiles = (0 until 5).associate { i ->
            // 96 buckets of 15 min each; constant MET above rest = (i+1) * 0.2 -> MET-min = 1440 * (i+1) * 0.2 = 288 * (i+1)
            baseDate.plusDays(i.toLong()).toString() to List(96) { (i + 1) * 0.2 }
        }
        val nights = (0 until 5).map { i ->
            night(baseDate.plusDays(i.toLong() + 1L), inBedH = 7.0 + i * 0.2)
        }

        val res = buildActivityToSleep(Summary(nights = nights, activityProfile = profiles))
        assertEquals(CardState.Ready, res.state)
        assertEquals("MET-min", res.primaryXLabel)
        assertEquals(5, res.metMinToSleep.n)
        assertEquals(1.0, res.metMinToSleep.pearsonR!!, 1e-9)
        assertEquals(0, res.activeToEfficiency.n) // lite flavor
    }

    // ── Card 5: Bedtime Timing -> Tonight's HRV & Sleep Length ──────────────────────────────

    @Test
    fun bedtimeToRecovery_handlesCrossMidnightBedtimesLinearly() {
        // Bedtimes spanning midnight: 22:00 (22.0), 23:00 (23.0), 00:00 (24.0), 01:00 (25.0), 02:00 (26.0)
        // Each +1h later bedtime reduces HRV by 4 ms and cuts sleep by 30 min (-0.5 h)
        val specs = listOf(
            Triple("22:00", 70.0, 8.5),
            Triple("23:00", 66.0, 8.0),
            Triple("00:00", 62.0, 7.5),
            Triple("01:00", 58.0, 7.0),
            Triple("02:00", 54.0, 6.5),
        )
        val nights = specs.mapIndexed { idx, (bed, hrv, sleepH) ->
            night(baseDate.plusDays(idx.toLong()), start = bed, end = "07:00", inBedH = sleepH, hrvMs = hrv, rhr = 50.0 + idx * 1.5)
        }

        val res = buildBedtimeToRecovery(Summary(nights = nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(5, res.bedtimeToHrv.n)
        assertEquals(-4.0, res.hrvMsPerLaterHour!!, 1e-9)
        assertEquals(-30.0, res.sleepMinPerLaterHour!!, 1e-9)
        assertEquals(1.5, res.rhrBpmPerLaterHour!!, 1e-9)
        assertEquals(-1.0, res.bedtimeToHrv.pearsonR!!, 1e-9)
        assertEquals(0.0, res.medianBedHourWrapped!!, 1e-9) // median of 22..26 is 24.0 -> wraps to 00:00
    }

    @Test
    fun bedtimeToRecovery_ignoresInvalidClockStringsAndGatesBelow5() {
        val nights = listOf(
            night(baseDate.plusDays(0), start = "25:99", hrvMs = 60.0), // invalid
            night(baseDate.plusDays(1), start = null, hrvMs = 60.0),
            night(baseDate.plusDays(2), start = "22:30", hrvMs = 60.0),
            night(baseDate.plusDays(3), start = "23:30", hrvMs = 55.0),
            night(baseDate.plusDays(4), start = "00:30", hrvMs = 50.0),
            night(baseDate.plusDays(5), start = "01:00", hrvMs = 48.0),
        )
        val res = buildBedtimeToRecovery(Summary(nights = nights))
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(4, (res.state as CardState.NeedsData).have)
    }

    // ── Card 6: Last Night's Sleep -> Next-Day Activity & Steps ─────────────────────────────

    @Test
    fun sleepToNextActivity_pairsSameWakeDayAndPrefersLongestSleepOverNap() {
        // Morning D sleep -> Day D steps (+1500 steps and +75 cal per +1h sleep)
        val nights = ArrayList(
            (0 until 6).map { i ->
                night(baseDate.plusDays(i.toLong()), inBedH = 5.5 + i * 0.5)
            }
        )
        // Add a 1.0h daytime nap on day 2 with wakeYmd == day 2; primary sleep (6.5h) must win!
        nights.add(
            night(baseDate.plusDays(2), start = "14:00", end = "15:00", inBedH = 1.0, hrvMs = 20.0)
        )
        val actDaily = (0 until 6).associate { i ->
            val sleepH = 5.5 + i * 0.5
            baseDate.plusDays(i.toLong()).toString() to daily(
                steps = 2000.0 + 1500.0 * sleepH,
                activeKcal = 100.0 + 75.0 * sleepH,
            )
        }

        val res = buildSleepToNextActivity(Summary(nights = nights, activityDaily = actDaily))
        assertEquals(CardState.Ready, res.state)
        assertEquals(6, res.sleepToSteps.n)
        assertEquals(1500.0, res.stepsPerExtraHour!!, 1e-6)
        assertEquals(75.0, res.calPerExtraHour!!, 1e-6)
        assertEquals(1.0, res.sleepToSteps.pearsonR!!, 1e-9)
    }

    // ── Card 7: Thermal Cardiac Coupling (Karjalainen 1986 & Q10) ───────────────────────────

    @Test
    fun thermalCardiacCoupling_exactFahrenheitSlopeAndVanTHoffQ10() {
        // Exact van 't Hoff model: HR(T_C) = 55.0 * 2.0^((T_C - 36.0) / 10.0) -> exact Q10 == 2.0!
        val tempsC = listOf(35.5, 35.8, 36.0, 36.3, 36.7, 37.0)
        val nights = tempsC.mapIndexed { idx, tc ->
            val rhr = 55.0 * 2.0.pow((tc - 36.0) / 10.0)
            val hrv = 65.0 - 8.0 * Units.deltaCToF(tc - 36.0)
            night(baseDate.plusDays(idx.toLong()), rhr = rhr, hrvMs = hrv, skinTempC = tc)
        }

        val res = buildThermalCardiacCoupling(Summary(nights = nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(6, res.tempToRhr.n)
        assertEquals(2.0, res.q10!!, 1e-6)
        assertEquals(-8.0, res.hrvMsPerDegF!!, 1e-6)
        assertEquals(res.bpmPerDegF!! * 1.8, res.bpmPerDegC!!, 1e-9)
        assertTrue(res.bpmPerDegF!! > 0.0)
        assertEquals(Units.cToF(36.15), res.medianTempF!!, 1e-9) // median of 36.0 and 36.3
    }

    @Test
    fun thermalCardiacCoupling_exactLinearBpmPerDegFAndFiltersBadTemps() {
        // Linear: RHR = 52 + 4.5 * (tempF - 97.0) -> exact bpmPerDegF == 4.5, bpmPerDegC == 8.1
        val tempFs = listOf(96.0, 96.5, 97.0, 97.5, 98.0)
        val nights = tempFs.mapIndexed { idx, tf ->
            val tc = (tf - 32.0) * 5.0 / 9.0
            night(baseDate.plusDays(idx.toLong()), rhr = 52.0 + 4.5 * (tf - 97.0), skinTempC = tc)
        } + listOf(
            night(baseDate.plusDays(10), rhr = 90.0, skinTempC = 12.0), // below 20°C rejected
            night(baseDate.plusDays(11), rhr = 90.0, skinTempC = 48.0), // above 43°C rejected
            night(baseDate.plusDays(12), rhr = 90.0, skinTempC = Double.NaN),
        )

        val res = buildThermalCardiacCoupling(Summary(nights = nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(5, res.tempToRhr.n)
        assertEquals(4.5, res.bpmPerDegF!!, 1e-9)
        assertEquals(8.1, res.bpmPerDegC!!, 1e-9)
    }

    @Test
    fun thermalCardiacCoupling_guardsTinyTempSpreadForQ10() {
        // All temperatures nearly identical (< 0.05°C span) -> q10 stays null instead of blowing up
        val nights = (0 until 5).map { i ->
            night(baseDate.plusDays(i.toLong()), rhr = 52.0 + i * 2.0, skinTempC = 36.20 + i * 0.005)
        }
        val res = buildThermalCardiacCoupling(Summary(nights = nights))
        assertEquals(CardState.Ready, res.state)
        assertNull(res.q10)
    }

    // ── Card 8: N-of-1 Active vs Quiet Days ─────────────────────────────────────────────────

    @Test
    fun activityExperiment_splitsAtMedianAndComputesHedgesGAndBootstrapCi() {
        // 8 days: 4 low-step days (3k..4.5k) -> tonight HRV ~50, RHR ~58
        //         4 high-step days (9k..12k) -> tonight HRV ~64, RHR ~52
        val pairs = listOf(
            3000.0 to (49.0 to 59.0),
            3500.0 to (51.0 to 58.0),
            4000.0 to (50.0 to 57.0),
            4500.0 to (50.0 to 58.0),
            9000.0 to (63.0 to 53.0),
            10000.0 to (65.0 to 52.0),
            11000.0 to (64.0 to 51.0),
            12000.0 to (64.0 to 52.0),
        )
        val actDaily = pairs.indices.associate { i ->
            baseDate.plusDays(i.toLong()).toString() to daily(steps = pairs[i].first)
        }
        val nights = pairs.indices.map { i ->
            val (hrv, rhr) = pairs[i].second
            night(baseDate.plusDays(i.toLong() + 1L), hrvMs = hrv, rhr = rhr)
        }

        val res = buildActivityRecoveryExperiment(Summary(nights = nights, activityDaily = actDaily), bootstrapIterations = 400)
        assertEquals(CardState.Ready, res.state)
        assertEquals(4, res.nGroupA)
        assertEquals(4, res.nGroupB)
        assertEquals(2, res.outcomes.size)

        val hrvRow = res.outcomes[0]
        assertEquals("Tonight HRV", hrvRow.metricLabel)
        assertEquals(14.0, hrvRow.effect.meanDiff, 1e-9) // 64 - 50
        assertTrue(hrvRow.effect.meanDiffCi95.excludesZero)
        assertTrue(hrvRow.effect.hedgesG!! > 5.0)

        val rhrRow = res.outcomes[1]
        assertEquals(-6.0, rhrRow.effect.meanDiff, 1e-9) // 52 - 58
        assertTrue(rhrRow.effect.meanDiffCi95.excludesZero)
    }

    @Test
    fun activityExperiment_gatesBelowSixAndRejectsConstantSteps() {
        val fiveAct = (0 until 5).associate { i ->
            baseDate.plusDays(i.toLong()).toString() to daily(steps = 5000.0 + i * 500.0)
        }
        val fiveNights = (0 until 5).map { i ->
            night(baseDate.plusDays(i.toLong() + 1L), hrvMs = 55.0 + i)
        }
        val below = buildActivityRecoveryExperiment(Summary(nights = fiveNights, activityDaily = fiveAct))
        assertTrue(below.state is CardState.NeedsData)
        assertEquals(5, (below.state as CardState.NeedsData).have)
        assertEquals(6, below.state.need)

        // 6 identical step days cannot form high vs low split
        val flatAct = (0 until 6).associate { i ->
            baseDate.plusDays(i.toLong()).toString() to daily(steps = 7000.0)
        }
        val flatNights = (0 until 6).map { i ->
            night(baseDate.plusDays(i.toLong() + 1L), hrvMs = 55.0 + i)
        }
        val flat = buildActivityRecoveryExperiment(Summary(nights = flatNights, activityDaily = flatAct))
        assertTrue(flat.state is CardState.NeedsData)
    }

    // ── Card 9: N-of-1 Early vs Late Bedtime ────────────────────────────────────────────────

    @Test
    fun bedtimeExperiment_earlyVsLateAcrossMidnight() {
        // 3 early nights (22:00, 22:15, 22:30): higher HRV (68), lower RHR (51), longer sleep (8.2h)
        // 3 late nights (00:15, 00:45, 01:15): lower HRV (52), higher RHR (57), shorter sleep (6.6h)
        val specs = listOf(
            Triple("22:00", 67.0, 8.1) to 51.0,
            Triple("22:15", 68.0, 8.2) to 50.0,
            Triple("22:30", 69.0, 8.3) to 52.0,
            Triple("00:15", 53.0, 6.7) to 56.0,
            Triple("00:45", 52.0, 6.6) to 57.0,
            Triple("01:15", 51.0, 6.5) to 58.0,
        )
        val nights = specs.mapIndexed { idx, (t, rhr) ->
            night(baseDate.plusDays(idx.toLong()), start = t.first, end = "06:30", inBedH = t.third, hrvMs = t.second, rhr = rhr)
        }

        val res = buildBedtimeRecoveryExperiment(Summary(nights = nights), bootstrapIterations = 400)
        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.nGroupA)
        assertEquals(3, res.nGroupB)
        assertEquals(3, res.outcomes.size)

        // Early minus Late
        assertEquals(16.0, res.outcomes[0].effect.meanDiff, 1e-9) // HRV: 68 - 52
        assertEquals(-6.0, res.outcomes[1].effect.meanDiff, 1e-9) // RHR: 51 - 57
        assertEquals(1.6, res.outcomes[2].effect.meanDiff, 1e-9)  // Sleep: 8.2 - 6.6
        assertTrue(res.outcomes[0].effect.meanDiffCi95.excludesZero)
    }

    // ── Card 10: N-of-1 Short (<7h) vs Full (>=7h) Sleep ────────────────────────────────────

    @Test
    fun sleepThresholdExperiment_gatesScarceArmHonestlyAndComputesFullMinusShort() {
        // Only 1 short night (<7h) and 6 full nights (>=7h) -> reports NeedsData for short nights
        val skewedNights = listOf(
            night(baseDate.plusDays(0), inBedH = 6.2, hrvMs = 45.0),
            night(baseDate.plusDays(1), inBedH = 7.5, hrvMs = 60.0),
            night(baseDate.plusDays(2), inBedH = 8.0, hrvMs = 62.0),
            night(baseDate.plusDays(3), inBedH = 7.8, hrvMs = 61.0),
            night(baseDate.plusDays(4), inBedH = 7.2, hrvMs = 59.0),
            night(baseDate.plusDays(5), inBedH = 8.1, hrvMs = 63.0),
            night(baseDate.plusDays(6), inBedH = 7.6, hrvMs = 60.0),
        )
        val gated = buildSleepThresholdExperiment(Summary(nights = skewedNights))
        assertTrue(gated.state is CardState.NeedsData)
        val need = gated.state as CardState.NeedsData
        assertEquals(1, need.have)
        assertEquals(3, need.need)
        assertTrue(need.what.contains("short"))

        // Balanced: 4 short (<7h) and 4 full (>=7h, including exact 7.0h boundary in Full!)
        val sleepHours = listOf(5.8, 6.2, 6.5, 6.9, 7.0, 7.5, 8.0, 8.2)
        val balancedNights = sleepHours.mapIndexed { i, h ->
            val isFull = h >= 7.0
            night(baseDate.plusDays(i.toLong()), inBedH = h, hrvMs = if (isFull) 64.0 + i * 0.5 else 46.0 + i * 0.5, rhr = if (isFull) 51.0 else 57.0)
        }
        val actDaily = sleepHours.indices.associate { i ->
            val isFull = sleepHours[i] >= 7.0
            baseDate.plusDays(i.toLong()).toString() to daily(
                steps = if (isFull) 10_000.0 + i * 100.0 else 5_500.0 + i * 100.0,
                activeKcal = if (isFull) 520.0 else 280.0,
            )
        }

        val ready = buildSleepThresholdExperiment(Summary(nights = balancedNights, activityDaily = actDaily), bootstrapIterations = 400)
        assertEquals(CardState.Ready, ready.state)
        assertEquals(4, ready.nGroupA)
        assertEquals(4, ready.nGroupB)
        assertEquals(4, ready.outcomes.size)
        assertEquals("Day steps", ready.outcomes[0].metricLabel)
        assertTrue(ready.outcomes[0].effect.meanDiff > 4000.0)
        assertTrue(ready.outcomes[0].effect.meanDiffCi95.excludesZero)
    }

    // ── Card 11: Day-1 Live HR vs Motion Coupling ───────────────────────────────────────────

    @Test
    fun liveHrMotion_worksOnDay1FromRawTag128AndTag80MetBins() {
        val baseUnix = 1_776_000_000L // exact multiple of 300s
        val events = ArrayList(listOf(evTimeSync(ds = 0L, unix = baseUnix)))

        // 6 distinct 5-minute buckets (0, 300, 600, 900, 1200, 1500s) with ZERO completed nights
        // Linear coupling: HR = 55 + 12 * MET (slope = +12.0 bpm per +1 MET, rest at 1 MET = 67 bpm)
        val mets = listOf(1.0, 1.5, 2.0, 3.0, 4.0, 5.0)
        mets.forEachIndexed { idx, met ->
            val sec = idx * 300L
            val ds = sec * 10L
            val hr = 55.0 + 12.0 * met
            events.add(evGreenHr(ds = ds, cu = baseUnix + sec, bpms = listOf(hr - 1.0, hr, hr + 1.0)))
            events.add(evActivityMet(ds = ds, cu = baseUnix + sec, mets = listOf(met, met, met)))
        }

        val res = buildLiveHrMotionCoupling(context(summary = Summary(), events = events))
        assertEquals(CardState.Ready, res.state)
        assertEquals("5-min raw MET + HR", res.sourceMode)
        assertEquals(6, res.stats.n)
        assertEquals(12.0, res.slopeValue!!, 1e-6)
        assertEquals(67.0, res.baselineInterceptBpm!!, 1e-6) // 55 + 12*1.0
        assertEquals(1.0, res.stats.pearsonR!!, 1e-9)
    }

    @Test
    fun liveHrMotion_fallsBackToTag71MotionSecondsAndHourlySummary() {
        val baseUnix = 1_776_000_000L
        val motionEvents = ArrayList(listOf(evTimeSync(ds = 0L, unix = baseUnix)))
        val motSecs = listOf(0.0, 6.0, 12.0, 18.0, 24.0, 30.0)
        motSecs.forEachIndexed { idx, ms ->
            val sec = idx * 300L
            val ds = sec * 10L
            val hr = 60.0 + 1.5 * ms // +15 bpm per +10s motion
            motionEvents.add(evGreenHr(ds = ds, cu = baseUnix + sec, bpms = listOf(hr)))
            motionEvents.add(evMotion(ds = ds, cu = baseUnix + sec, motionSeconds = ms))
        }

        val motionRes = buildLiveHrMotionCoupling(context(events = motionEvents))
        assertEquals(CardState.Ready, motionRes.state)
        assertEquals("5-min raw motion + HR", motionRes.sourceMode)
        assertEquals(15.0, motionRes.slopeValue!!, 1e-6)
        assertEquals(60.0, motionRes.baselineInterceptBpm!!, 1e-6)

        // Fallback to hourlyHrRaw + summary.activityProfile when events empty
        val hourlyJson = """
            {
              "hours": [
                {"ymd":"2026-03-01","hour":8,"median":64.0},
                {"ymd":"2026-03-01","hour":9,"median":72.0},
                {"ymd":"2026-03-01","hour":10,"median":80.0},
                {"ymd":"2026-03-01","hour":11,"median":88.0},
                {"ymd":"2026-03-01","hour":12,"median":96.0}
              ]
            }
        """.trimIndent()
        val profile = MutableList(96) { 0.0 }
        for (h in 8..12) {
            val metAbove = (h - 8).toDouble() * 0.8 // 0.0, 0.8, 1.6, 2.4, 3.2 -> slope = 8 / 0.8 = 10 bpm/MET
            for (q in 0 until 4) profile[h * 4 + q] = metAbove
        }
        val hourlyRes = buildLiveHrMotionCoupling(
            context(
                summary = Summary(activityProfile = mapOf("2026-03-01" to profile)),
                hourlyHrRaw = hourlyJson,
            )
        )
        assertEquals(CardState.Ready, hourlyRes.state)
        assertEquals("hourly HR + activity profile", hourlyRes.sourceMode)
        assertEquals(10.0, hourlyRes.slopeValue!!, 1e-6)
    }

    @Test
    fun liveHrMotion_gatesBelowFiveBinsAndDerivesHrFromIbiFallback() {
        val baseUnix = 1_776_000_000L
        val events = ArrayList(listOf(evTimeSync(ds = 0L, unix = baseUnix)))
        // 4 bins only -> NeedsData(4/5)
        for (i in 0 until 4) {
            val sec = i * 300L
            events.add(evGreenHr(ds = sec * 10L, cu = baseUnix + sec, bpms = emptyList(), ibis = listOf(1000.0 - i * 50.0)))
            events.add(evActivityMet(ds = sec * 10L, cu = baseUnix + sec, mets = listOf(1.0 + i * 0.5)))
        }
        val gated = buildLiveHrMotionCoupling(context(events = events))
        assertTrue(gated.state is CardState.NeedsData)
        assertEquals(4, (gated.state as CardState.NeedsData).have)

        // Add 5th bin using IBI only (60000 / 750 = 80 bpm)
        events.add(evGreenHr(ds = 12000L, cu = baseUnix + 1200L, bpms = emptyList(), ibis = listOf(750.0)))
        events.add(evActivityMet(ds = 12000L, cu = baseUnix + 1200L, mets = listOf(3.0)))
        val ready = buildLiveHrMotionCoupling(context(events = events))
        assertEquals(CardState.Ready, ready.state)
        assertEquals(5, ready.stats.n)
    }

    // ── Card 12: Day-1 Live HR vs Skin Temp Coupling ────────────────────────────────────────

    @Test
    fun liveHrTemp_worksOnDay1WithWarmestThermistorSelectionAndFahrenheitConversion() {
        val baseUnix = 1_776_000_000L
        val events = ArrayList(listOf(evTimeSync(ds = 0L, unix = baseUnix)))
        // Sympathetic vasoconstriction: cooler finger temp -> faster HR (-3.0 bpm per +1°F)
        // Tag 70 carries ambient thermistor (28°C) + skin thermistor; warmest valid reading must be chosen!
        val skinTempsC = listOf(33.0, 33.5, 34.0, 34.5, 35.0, 35.5)
        skinTempsC.forEachIndexed { idx, tc ->
            val sec = idx * 300L
            val ds = sec * 10L
            val tf = Units.cToF(tc)
            val hr = 95.0 - 3.0 * (tf - 91.4)
            events.add(evGreenHr(ds = ds, cu = baseUnix + sec, bpms = listOf(hr)))
            events.add(evTemp(ds = ds, cu = baseUnix + sec, tempsC = listOf(28.0, tc), tag = 70))
        }

        val res = buildLiveHrTempCoupling(context(events = events))
        assertEquals(CardState.Ready, res.state)
        assertEquals("5-min raw skin temp + HR", res.sourceMode)
        assertEquals(6, res.stats.n)
        assertEquals(-3.0, res.slopeValue!!, 1e-6)
        assertEquals(-1.0, res.stats.pearsonR!!, 1e-9)
    }

    @Test
    fun liveHrTemp_fallsBackToNightSeriesWhenRawEventsAbsent() {
        val nightWithSeries = night(
            wakeDate = baseDate,
            series = NightSeries(
                hr = listOf(64.0, 62.0, 60.0, 58.0, 56.0, 54.0),
                temp = listOf(35.0, 35.2, 35.4, 35.6, 35.8, 36.0),
            ),
        )
        val res = buildLiveHrTempCoupling(context(summary = Summary(nights = listOf(nightWithSeries))))
        assertEquals(CardState.Ready, res.state)
        assertEquals("latest night HR + temp lanes", res.sourceMode)
        assertEquals(6, res.stats.n)
        assertEquals(-1.0, res.stats.pearsonR!!, 1e-9)
        // -2 bpm per +0.2°C (= +0.36°F) -> -2 / 0.36 = -5.555... bpm / °F
        assertEquals(-2.0 / 0.36, res.slopeValue!!, 1e-6)
    }

    // ── Card 13: Lag-0 vs Lag-1 Cross-Correlation Explorer ──────────────────────────────────

    @Test
    fun lagExplorer_distinguishesSameDayFromNextDayCarryOverEffects() {
        // Construct 12 days of alternating/structured steps where:
        // - Tonight's HRV (D+1) tracks Day D steps tightly (Lag 0 strong, Lag 1 weak/inverse)
        // - Carry-over RHR (D+2) tracks Day D steps tightly (Lag 1 strong, Lag 0 weak)
        val stepsSeq = listOf(3000.0, 9000.0, 4000.0, 10000.0, 3500.0, 11000.0, 4500.0, 9500.0, 3200.0, 10500.0, 4200.0, 9800.0)
        val actDaily = stepsSeq.indices.associate { i ->
            baseDate.plusDays(i.toLong()).toString() to daily(steps = stepsSeq[i], activeKcal = stepsSeq[i] * 0.05)
        }
        val nights = (1 until stepsSeq.size + 2).map { wakeIdx ->
            val prevSteps = stepsSeq.getOrNull(wakeIdx - 1) ?: 6000.0
            val twoDaysAgoSteps = stepsSeq.getOrNull(wakeIdx - 2) ?: 6000.0
            night(
                wakeDate = baseDate.plusDays(wakeIdx.toLong()),
                inBedH = 7.0 + (prevSteps - 6000.0) / 8000.0,
                hrvMs = 45.0 + prevSteps / 400.0,            // driven by Lag 0 (D -> D+1)
                rhr = 48.0 + twoDaysAgoSteps / 1000.0,       // driven by Lag 1 (D -> D+2)
            )
        }

        val res = buildLagExplorer(Summary(nights = nights, activityDaily = actDaily))
        assertEquals(CardState.Ready, res.state)
        assertEquals(4, res.readyPairCount)

        val stepsHrv = res.pairs.first { it.id == "steps_hrv" }
        assertTrue(stepsHrv.lag0.spearmanRho!! > 0.90)
        assertEquals("same day", stepsHrv.dominantLag)

        val stepsRhr = res.pairs.first { it.id == "steps_rhr" }
        assertTrue(stepsRhr.lag1.spearmanRho!! > 0.90)
        assertEquals("next day", stepsRhr.dominantLag)
    }

    @Test
    fun lagExplorer_gatesBelowFiveLaggedPairs() {
        val actDaily = (0 until 5).associate { i ->
            baseDate.plusDays(i.toLong()).toString() to daily(steps = 5000.0 + i * 500.0)
        }
        // Only nights waking D+1 for i=0..4 (wake days 1..5) -> Lag-1 (D -> D+2) only has i=0..3 (4 pairs!)
        val nights = (1..5).map { d -> night(baseDate.plusDays(d.toLong()), hrvMs = 50.0 + d) }
        val res = buildLagExplorer(Summary(nights = nights, activityDaily = actDaily))
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(4, (res.state as CardState.NeedsData).have)
    }

    // ── Unified Bundle & Day-1 Live Reality ─────────────────────────────────────────────────

    @Test
    fun buildLinksBundle_emptyContextGatesAll13CardsCleanly() {
        val bundle = buildLinksBundle(context())
        val states = listOf(
            bundle.strongestLinks.state,
            bundle.correlationMatrix.state,
            bundle.activityToRecovery.state,
            bundle.activityToSleep.state,
            bundle.bedtimeToRecovery.state,
            bundle.sleepToNextActivity.state,
            bundle.thermalCardiac.state,
            bundle.activityExperiment.state,
            bundle.bedtimeExperiment.state,
            bundle.sleepThresholdExperiment.state,
            bundle.liveHrMotion.state,
            bundle.liveHrTemp.state,
            bundle.lagExplorer.state,
        )
        assertEquals(13, states.size)
        assertTrue(states.all { it is CardState.NeedsData })
    }

    @Test
    fun buildLinksBundle_day1LiveEventsLightUpBothIntradayCardsWhileGatingMultiDayCards() {
        val baseUnix = 1_776_000_000L
        val events = ArrayList(listOf(evTimeSync(ds = 0L, unix = baseUnix)))
        for (i in 0 until 6) {
            val sec = i * 300L
            val ds = sec * 10L
            events.add(evGreenHr(ds = ds, cu = baseUnix + sec, bpms = listOf(62.0 + i * 5.0)))
            events.add(evActivityMet(ds = ds, cu = baseUnix + sec, mets = listOf(1.1 + i * 0.4)))
            events.add(evTemp(ds = ds, cu = baseUnix + sec, tempsC = listOf(35.2 - i * 0.15)))
        }

        val bundle = buildLinksBundle(context(summary = Summary(), events = events))
        assertEquals(CardState.Ready, bundle.liveHrMotion.state)
        assertEquals(CardState.Ready, bundle.liveHrTemp.state)
        // All 11 multi-day/nightly cards stay honestly gated with NeedsData
        assertTrue(bundle.strongestLinks.state is CardState.NeedsData)
        assertTrue(bundle.correlationMatrix.state is CardState.NeedsData)
        assertTrue(bundle.activityToRecovery.state is CardState.NeedsData)
        assertTrue(bundle.activityToSleep.state is CardState.NeedsData)
        assertTrue(bundle.bedtimeToRecovery.state is CardState.NeedsData)
        assertTrue(bundle.sleepToNextActivity.state is CardState.NeedsData)
        assertTrue(bundle.thermalCardiac.state is CardState.NeedsData)
        assertTrue(bundle.activityExperiment.state is CardState.NeedsData)
        assertTrue(bundle.bedtimeExperiment.state is CardState.NeedsData)
        assertTrue(bundle.sleepThresholdExperiment.state is CardState.NeedsData)
        assertTrue(bundle.lagExplorer.state is CardState.NeedsData)
    }

    // ── Additional Edge-Case & Filtering Coverage ───────────────────────────────────────────

    @Test
    fun activityToSleep_fallsBackToStepsWhenActiveCalAbsent() {
        val actDaily = (0 until 5).associate { i ->
            baseDate.plusDays(i.toLong()).toString() to daily(steps = 4000.0 + i * 1000.0, activeKcal = null)
        }
        val nights = (0 until 5).map { i ->
            night(baseDate.plusDays(i.toLong() + 1L), inBedH = 6.5 + i * 0.2)
        }
        val res = buildActivityToSleep(Summary(nights = nights, activityDaily = actDaily))
        assertEquals(CardState.Ready, res.state)
        assertEquals("Steps", res.primaryXLabel)
        assertEquals(12.0, res.sleepMinPerUnit!!, 1e-6) // +0.2 h = +12 min per +1k steps
    }

    @Test
    fun sleepToNextActivity_filtersNegativeAndNonFiniteActivityValues() {
        val nights = (0 until 7).map { i ->
            night(baseDate.plusDays(i.toLong()), inBedH = 6.0 + i * 0.3)
        }
        val actDaily = mapOf(
            baseDate.plusDays(0).toString() to daily(steps = -500.0, activeKcal = -10.0), // invalid negative
            baseDate.plusDays(1).toString() to daily(steps = Double.NaN, activeKcal = Double.POSITIVE_INFINITY),
            baseDate.plusDays(2).toString() to daily(steps = 5000.0, activeKcal = 250.0),
            baseDate.plusDays(3).toString() to daily(steps = 6000.0, activeKcal = 300.0),
            baseDate.plusDays(4).toString() to daily(steps = 7000.0, activeKcal = 350.0),
            baseDate.plusDays(5).toString() to daily(steps = 8000.0, activeKcal = 400.0),
            baseDate.plusDays(6).toString() to daily(steps = 9000.0, activeKcal = 450.0),
        )
        val res = buildSleepToNextActivity(Summary(nights = nights, activityDaily = actDaily))
        assertEquals(CardState.Ready, res.state)
        assertEquals(5, res.sleepToSteps.n)
        assertEquals(5, res.sleepToActiveCal.n)
    }

    @Test
    fun activityExperiment_handlesTiesAtMedianWithoutSplittingIdenticalDays() {
        // 4 days at 5000 steps, 2 days at 9000 steps -> median is 5000, so high arm has only 2 days (< 3)
        val stepsList = listOf(5000.0, 5000.0, 5000.0, 5000.0, 9000.0, 9000.0)
        val actDaily = stepsList.indices.associate { i ->
            baseDate.plusDays(i.toLong()).toString() to daily(steps = stepsList[i])
        }
        val nights = stepsList.indices.map { i ->
            night(baseDate.plusDays(i.toLong() + 1L), hrvMs = 50.0 + i * 2.0)
        }
        val res = buildActivityRecoveryExperiment(Summary(nights = nights, activityDaily = actDaily))
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(2, (res.state as CardState.NeedsData).have)
        assertEquals(3, res.state.need)
    }

    @Test
    fun sleepThresholdExperiment_worksWithHrvOnlyWhenStepsAbsent() {
        val hours = listOf(6.0, 6.2, 6.5, 7.5, 8.0, 8.2)
        val nights = hours.mapIndexed { i, h ->
            night(
                baseDate.plusDays(i.toLong()),
                inBedH = h,
                hrvMs = if (h >= 7.0) 66.0 + i else 48.0 + i,
                rhr = if (h >= 7.0) 50.0 else 56.0,
            )
        }
        val res = buildSleepThresholdExperiment(Summary(nights = nights), bootstrapIterations = 300)
        assertEquals(CardState.Ready, res.state)
        assertEquals(2, res.outcomes.size)
        assertEquals("Morning HRV", res.outcomes[0].metricLabel)
        assertTrue(res.outcomes[0].effect.meanDiff > 15.0)
    }

    @Test
    fun liveHrMotion_fallsBackToTag71LowIntensityWhenMotionSecondsAbsent() {
        val baseUnix = 1_776_000_000L
        val events = ArrayList(listOf(evTimeSync(ds = 0L, unix = baseUnix)))
        for (i in 0 until 5) {
            val sec = i * 300L
            val intensity = 5.0 + i * 5.0
            events.add(evGreenHr(ds = sec * 10L, cu = baseUnix + sec, bpms = listOf(60.0 + intensity)))
            events.add(evMotion(ds = sec * 10L, cu = baseUnix + sec, motionSeconds = null, lowIntensity = intensity))
        }
        val res = buildLiveHrMotionCoupling(context(events = events))
        assertEquals(CardState.Ready, res.state)
        assertEquals("5-min raw intensity + HR", res.sourceMode)
        assertEquals(10.0, res.slopeValue!!, 1e-6) // +1 bpm per +1 intensity -> +10 bpm per +10 idx
    }

    @Test
    fun liveHrTemp_readsTag105TempPeriodAndFiltersOutOfRangeArtifacts() {
        val baseUnix = 1_776_000_000L
        val events = ArrayList(listOf(evTimeSync(ds = 0L, unix = baseUnix)))
        val temps = listOf(34.0, 34.5, 35.0, 35.5, 36.0)
        temps.forEachIndexed { idx, tc ->
            val sec = idx * 300L
            events.add(evGreenHr(ds = sec * 10L, cu = baseUnix + sec, bpms = listOf(80.0 - idx * 3.0, 5.0, 310.0)))
            events.add(evTemp(ds = sec * 10L, cu = baseUnix + sec, tempsC = listOf(10.0, tc, 50.0), tag = 105))
        }
        val res = buildLiveHrTempCoupling(context(events = events))
        assertEquals(CardState.Ready, res.state)
        assertEquals(5, res.stats.n)
        assertEquals(-1.0, res.stats.pearsonR!!, 1e-9)
        // -3 bpm per +0.5°C (= +0.9°F) -> -3 / 0.9 = -3.333... bpm / °F
        assertEquals(-3.0 / 0.9, res.slopeValue!!, 1e-6)
    }

    @Test
    fun correlationMatrix_includesEfficiencyWhenStagedDataPresent() {
        val nights = (0 until 6).map { i ->
            night(
                wakeDate = baseDate.plusDays(i.toLong()),
                hrvMs = 45.0 + i * 4.0,
                rhr = 58.0 - i,
                inBedH = 6.5 + i * 0.3,
                efficiency = 78.0 + i * 3.0,
                skinTempC = 36.0 + i * 0.1,
            )
        }
        val actDaily = (0 until 6).associate { i ->
            baseDate.plusDays(i.toLong()).toString() to daily(steps = 5000.0 + i * 700.0, activeKcal = 300.0 + i * 30.0)
        }
        val mat = buildCorrelationMatrix(Summary(nights = nights, activityDaily = actDaily))
        assertEquals(CardState.Ready, mat.state)
        // All 7 non-bedtime metrics vary cleanly (bedtime is constant 23:00 -> 21 ready pairs including Eff)
        assertTrue(mat.cells[0][3].ready) // HRV vs Eff ready!
        assertEquals(1.0, mat.cells[0][3].spearmanRho!!, 1e-9)
    }

    @Test
    fun benjaminiHochberg_clampsLargeAdjustedValuesToOne() {
        val qs = benjaminiHochberg(listOf(0.50, 0.70, 0.90))
        assertEquals(3, qs.size)
        assertTrue(qs.all { it != null && it in 0.0..1.0 })
        assertEquals(0.90, qs[0]!!, 1e-9) // min(1.0, 0.5*3/1=1.5, 0.7*3/2=1.05, 0.9*3/3=0.9) = 0.90
        assertEquals(0.90, qs[1]!!, 1e-9)
        assertEquals(0.90, qs[2]!!, 1e-9)
    }
}
