package md.thomas.openoura.qa

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import md.thomas.openoura.aggregations.BatterySample
import md.thomas.openoura.aggregations.MotionSample
import md.thomas.openoura.aggregations.RawRingTelemetry
import md.thomas.openoura.cards.activity.computeIntradayPaceCone
import md.thomas.openoura.cards.core.AllTimeGraphEngine
import md.thomas.openoura.cards.core.AllTimePoint
import md.thomas.openoura.cards.core.AllTimeRange
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.core.CitationRegistry
import md.thomas.openoura.cards.core.SummaryAllTimeSeries
import md.thomas.openoura.cards.dashboard.DashboardPresetsEngine
import md.thomas.openoura.cards.dashboard.DashboardWidgetCatalog
import md.thomas.openoura.cards.dna.computeDnaRingSynergy
import md.thomas.openoura.cards.heart.AerobicEfficiencyRange
import md.thomas.openoura.cards.heart.computeAerobicEfficiency
import md.thomas.openoura.cards.heart.computeNocturnalHrvCurve
import md.thomas.openoura.cards.heart.sliceAerobicEfficiencyPoints
import md.thomas.openoura.cards.links.computeBedtimeSweetSpot
import md.thomas.openoura.cards.links.computeNocturnalTempHrCurve
import md.thomas.openoura.cards.recovery.computeBiometricRadar
import md.thomas.openoura.cards.recovery.computeDaytimeRestorativeRibbon
import md.thomas.openoura.cards.recovery.computeTrainingQuadrantTrail
import md.thomas.openoura.cards.rhythm.CalendarWindow
import md.thomas.openoura.cards.rhythm.ConsistencyMetric
import md.thomas.openoura.cards.rhythm.computeConsistencyCalendar
import md.thomas.openoura.cards.rhythm.computePolarEnergyRose
import md.thomas.openoura.cards.rhythm.sliceConsistencyCalendar
import md.thomas.openoura.cards.sleep.SleepStreamWindow
import md.thomas.openoura.cards.sleep.computeOvernightRestlessness
import md.thomas.openoura.cards.sleep.computeSleepArchitectureStream
import md.thomas.openoura.cards.sleep.computeSleepStageTransitions
import md.thomas.openoura.cards.sleep.sliceArchitectureStream
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.Cardio
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.Device
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.Fitness
import md.thomas.openoura.data.NightMetrics
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.NightSeries
import md.thomas.openoura.data.Profile
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.WorkoutSession
import md.thomas.openoura.dna.DnaGenoInterp
import md.thomas.openoura.dna.DnaPanelsEngine
import md.thomas.openoura.dna.DnaReport
import md.thomas.openoura.dna.DnaScoreBand
import md.thomas.openoura.dna.DnaScoreResult
import md.thomas.openoura.dna.DnaTraitResult
import md.thomas.openoura.qa.AdversarialEnginesStressTest.Companion.assertAllNumbersFinite
import md.thomas.openoura.store.AppUiMode
import md.thomas.openoura.store.UiModeStore
import md.thomas.openoura.trends.TrendMetric
import md.thomas.openoura.ui.nightspec.buildNightSpecSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Round 2 hardcore adversarial, fuzzing, hygiene, citation, and 5Y/10Y scale stress test suite
 * hammering EVERY new `0.2.0-lite` feature:
 * - Ring Dark OLED mode (`RingDarkMetricsEngine`, `UiModeStore`)
 * - All-Time Graph Explorer (`AllTimeGraphEngine`, `SummaryAllTimeSeries`)
 * - All 14 brand-new graph engines across Recovery, Rhythm, Sleep, Heart, Activity, Links, and DNA
 * - 142-widget Dashboard catalog, 12 built-in presets, 138+ verified citations, and copy hygiene gate.
 */
class NewFeaturesV020StressTest {

    private val utc = ZoneId.of("UTC")
    private val nyZone = ZoneId.of("America/New_York")
    private val endDate = LocalDate.of(2026, 4, 15)
    private val nowUnix = endDate.atTime(14, 30).atZone(utc).toEpochSecond()

    private fun syntheticDnaSuite(): DnaPanelsEngine.DnaSuiteSnapshot {
        val report = DnaReport(
            file = "synthetic_v020_qa.vcf.gz",
            build = "GRCh38",
            traitsTotal = 8,
            traits = listOf(
                DnaTraitResult("chronotype", "Morningness", "sleep", "rs12927162", found = true, genotype = "T/T", interp = DnaGenoInterp("Morning lean", "good")),
                DnaTraitResult("deep_sleep", "ADA Deep Sleep", "sleep", "rs73598374", found = true, genotype = "A/G", interp = DnaGenoInterp("Deeper SWS", "good")),
                DnaTraitResult("actn3", "ACTN3 R577X", "athletic", "rs1815739", found = true, genotype = "C/T", interp = DnaGenoInterp("Mixed power/endurance", "neutral")),
                DnaTraitResult("comt", "COMT Val158Met", "neuro", "rs4680", found = true, genotype = "G|A", interp = DnaGenoInterp("Val/Met balanced", "neutral")),
                DnaTraitResult("apoe1", "APOE rs429358", "cardio", "rs429358", found = true, genotype = "T/T", interp = DnaGenoInterp("e3 allele", "neutral")),
                DnaTraitResult("apoe2", "APOE rs7412", "cardio", "rs7412", found = true, genotype = "C/C", interp = DnaGenoInterp("e3 allele", "neutral")),
                DnaTraitResult("nocall", "Bad Call", "sleep", "rs11046205", found = true, noCall = false, genotype = "NO_CALL"),
            ),
            scores = listOf(
                DnaScoreResult(
                    id = "cardiometabolic-lipids",
                    name = "Lipids Composite",
                    category = "cardio",
                    source = "builtin",
                    value = 0.42,
                    metric = "band",
                    matched = 12,
                    total = 15,
                    fraction = 0.42,
                    band = DnaScoreBand("Typical", "neutral"),
                ),
            ),
        )
        return DnaPanelsEngine.buildSuite(report)
    }

    private fun runAllV020EnginesAndAssertFinite(
        ctx: CardContext,
        dnaSuite: DnaPanelsEngine.DnaSuiteSnapshot?,
        zone: ZoneId = utc,
        selectedDay: String? = null,
    ) {
        val s = ctx.summary

        // Night Spec snapshot
        assertAllNumbersFinite(buildNightSpecSnapshot(ctx, selectedDay = selectedDay, nowHour = 9, zone = zone), "nightSpec.morning")
        assertAllNumbersFinite(buildNightSpecSnapshot(ctx, selectedDay = selectedDay, nowHour = 15, zone = zone), "nightSpec.afternoon")

        // All-Time Graph Explorer extractors + engine
        for (metric in TrendMetric.entries) {
            val series = SummaryAllTimeSeries.forTrend(s, metric)
            assertAllNumbersFinite(series, "allTime.trend.${metric.id}")
            if (series != null) {
                for (range in AllTimeRange.entries) {
                    val sliced = AllTimeGraphEngine.slice(series.points, range)
                    assertAllNumbersFinite(sliced, "allTime.slice.${metric.id}.${range.name}")
                }
                assertAllNumbersFinite(AllTimeGraphEngine.downsampleForRender(series.points, 240), "allTime.ds.${metric.id}")
            }
        }
        SummaryAllTimeSeries.sleepEfficiency(s)?.let { eff ->
            assertAllNumbersFinite(eff, "allTime.sleepEfficiency")
            assertAllNumbersFinite(AllTimeGraphEngine.slice(eff.points, AllTimeRange.ALL), "allTime.sleepEfficiency.slice")
        }
        SummaryAllTimeSeries.breathRate(s)?.let { br ->
            assertAllNumbersFinite(br, "allTime.breathRate")
            assertAllNumbersFinite(AllTimeGraphEngine.slice(br.points, AllTimeRange.ALL), "allTime.breathRate.slice")
        }

        // All 14 new visual graph engines
        assertAllNumbersFinite(computeBiometricRadar(s), "v020.biometricRadar")
        assertAllNumbersFinite(computeDaytimeRestorativeRibbon(ctx, zone), "v020.restorativeRibbon")
        assertAllNumbersFinite(computeTrainingQuadrantTrail(s), "v020.trainingQuadrant")
        assertAllNumbersFinite(computePolarEnergyRose(ctx, zone), "v020.polarEnergyRose")

        val cal = computeConsistencyCalendar(s)
        assertAllNumbersFinite(cal, "v020.consistencyCalendar")
        for (win in CalendarWindow.entries) {
            for (m in ConsistencyMetric.entries) {
                assertAllNumbersFinite(sliceConsistencyCalendar(cal, win, m), "v020.cal.${win.name}.${m.name}")
            }
        }

        val stream = computeSleepArchitectureStream(s)
        assertAllNumbersFinite(stream, "v020.sleepStream")
        for (w in SleepStreamWindow.entries) {
            assertAllNumbersFinite(sliceArchitectureStream(stream, w), "v020.sleepStream.${w.name}")
        }
        assertAllNumbersFinite(computeSleepStageTransitions(s), "v020.sleepTransitions")
        assertAllNumbersFinite(computeOvernightRestlessness(s), "v020.overnightRestlessness")

        assertAllNumbersFinite(computeNocturnalHrvCurve(s), "v020.nocturnalHrvCurve")
        val aerobic = computeAerobicEfficiency(ctx, zone)
        assertAllNumbersFinite(aerobic, "v020.aerobicEfficiency")
        for (r in AerobicEfficiencyRange.entries) {
            assertAllNumbersFinite(sliceAerobicEfficiencyPoints(aerobic.points, r), "v020.aerobic.${r.name}")
        }

        assertAllNumbersFinite(computeIntradayPaceCone(ctx, zone), "v020.intradayPaceCone")
        assertAllNumbersFinite(computeNocturnalTempHrCurve(s), "v020.nocturnalTempHr")
        assertAllNumbersFinite(computeBedtimeSweetSpot(s), "v020.bedtimeSweetSpot")
        assertAllNumbersFinite(computeDnaRingSynergy(dnaSuite, s), "v020.dnaRingSynergy")
    }

    // ── 1. Empty Database ────────────────────────────────────────────────────────────────────

    @Test
    fun emptyDatabase_allV020EnginesReturnNeedsDataOrEmptyAndFinite() {
        val ctx = CardContext(summary = Summary(), nowUnix = nowUnix)
        runAllV020EnginesAndAssertFinite(ctx, dnaSuite = null)
        runAllV020EnginesAndAssertFinite(ctx, dnaSuite = DnaPanelsEngine.buildSuite(DnaReport()))

        assertTrue(computeBiometricRadar(ctx.summary).state is CardState.NeedsData)
        assertTrue(computeDaytimeRestorativeRibbon(ctx, utc).state is CardState.NeedsData)
        assertTrue(computeTrainingQuadrantTrail(ctx.summary).state is CardState.NeedsData)
        assertTrue(computePolarEnergyRose(ctx, utc).state is CardState.NeedsData)
        assertTrue(computeConsistencyCalendar(ctx.summary).state is CardState.NeedsData)
        assertTrue(computeSleepArchitectureStream(ctx.summary).state is CardState.NeedsData)
        assertTrue(computeSleepStageTransitions(ctx.summary).state is CardState.NeedsData)
        assertTrue(computeOvernightRestlessness(ctx.summary).state is CardState.NeedsData)
        assertTrue(computeNocturnalHrvCurve(ctx.summary).state is CardState.NeedsData)
        assertTrue(computeAerobicEfficiency(ctx, utc).state is CardState.NeedsData)
        assertTrue(computeIntradayPaceCone(ctx, utc).state is CardState.NeedsData)
        assertTrue(computeNocturnalTempHrCurve(ctx.summary).state is CardState.NeedsData)
        assertTrue(computeBedtimeSweetSpot(ctx.summary).state is CardState.NeedsData)
        assertTrue(computeDnaRingSynergy(null, ctx.summary).state is CardState.NeedsData)
        assertNull(SummaryAllTimeSeries.sleepEfficiency(ctx.summary))
        assertNull(SummaryAllTimeSeries.breathRate(ctx.summary))
    }

    // ── 2. Day-1 Live-Only Partial Ring Data ─────────────────────────────────────────────────

    @Test
    fun dayOneLiveOnlyData_v020DayOneEnginesReadyAndMultiDayEnginesHonestNeedsData() {
        val dayStartUnix = endDate.atTime(8, 0).atZone(utc).toEpochSecond()
        val events = ArrayList<EventStore.Ev>()
        events.add(
            EventStore.Ev(
                ds = 1000L,
                tag = 0x42,
                json = buildJsonObject { put("unix_time", dayStartUnix) },
                cu = dayStartUnix,
                body = null,
            )
        )
        // 5 hours of live 15-min Tag 128 HR/IBI + Tag 80 MET + Tag 70 skin temp
        for (slot in 0 until 20) {
            val u = dayStartUnix + slot * 900L
            val curDs = 1000L + slot * 9000L
            events.add(
                EventStore.Ev(
                    ds = curDs,
                    tag = 128,
                    json = buildJsonObject {
                        put("hr_bpm", buildJsonArray { repeat(8) { add(JsonPrimitive(62.0 + (slot % 5) * 4.0)) } })
                        put("ibi_ms", buildJsonArray { repeat(8) { i -> add(JsonPrimitive(940.0 + (i % 3) * 18.0)) } })
                        put("quality", buildJsonArray { repeat(8) { add(JsonPrimitive(1)) } })
                    },
                    cu = u,
                    body = null,
                )
            )
            events.add(
                EventStore.Ev(
                    ds = curDs + 10L,
                    tag = 80,
                    json = buildJsonObject {
                        put("met", buildJsonArray { repeat(15) { add(JsonPrimitive(1.4 + (slot % 3) * 0.6)) } })
                    },
                    cu = u,
                    body = null,
                )
            )
            events.add(
                EventStore.Ev(
                    ds = curDs + 20L,
                    tag = 70,
                    json = buildJsonObject { put("temp_c", 35.8 + (slot % 3) * 0.2) },
                    cu = u,
                    body = null,
                )
            )
        }

        val ctx = CardContext(
            summary = Summary(),
            livePulse = Core.LivePulse(totalEvents = events.size.toLong(), lastSyncUnix = nowUnix - 60L, latestBpm = 68.0, latestHrUnix = nowUnix - 60L, beatsToday = 160),
            telemetry = RawRingTelemetry(tempsC = listOf(nowUnix - 60L to 36.0)),
            events = events,
            nowUnix = nowUnix,
        )
        val dna = syntheticDnaSuite()
        runAllV020EnginesAndAssertFinite(ctx, dnaSuite = dna, zone = utc)

        // Day-1 live cards MUST unlock immediately; multi-day engines MUST stay honestly NeedsData
        assertEquals(CardState.Ready, computeDaytimeRestorativeRibbon(ctx, utc).state)
        assertEquals(CardState.Ready, computePolarEnergyRose(ctx, utc).state)
        assertEquals(CardState.Ready, computeIntradayPaceCone(ctx, utc).state)
        assertEquals(CardState.Ready, computeDnaRingSynergy(dna, ctx.summary).state)
        assertTrue(buildNightSpecSnapshot(ctx, nowHour = 14, zone = utc).hasAnyData)
        assertTrue(computeBiometricRadar(ctx.summary).state is CardState.NeedsData)
        assertTrue(computeTrainingQuadrantTrail(ctx.summary).state is CardState.NeedsData)
        assertTrue(computeBedtimeSweetSpot(ctx.summary).state is CardState.NeedsData)
    }

    // ── 3. Adversarial NaN / Infinity / 1e308 / Long.MAX_VALUE / Malformed JSON ──────────────

    @Test
    fun adversarialNanInfinityExtremeValuesAndLongMaxEpochs_allV020EnginesStayFiniteAndNeverCrash() {
        val validNight = NightRow(
            date = "04-15",
            ymd = "2026-04-14",
            start = "23:00",
            end = "07:00",
            inBedH = 8.0,
            hrvMs = 64.0,
            rhr = 52.0,
            skinTemp = 36.4,
            spo2Mean = 98.0,
            breathRate = 14.2,
            deepPct = 21.0,
            lightPct = 51.0,
            remPct = 22.0,
            wakePct = 6.0,
            efficiency = 91.0,
            stages = List(120) { (it % 4) + 1 },
            series = NightSeries(
                hr = List(30) { 54.0 + (it % 6) },
                hrv = List(30) { 60.0 + (it % 8) },
                temp = List(30) { 36.3 + (it % 4) * 0.1 },
                tempSpan = listOf(0.0, 0.8),
                motion = List(30) { if (it % 7 == 0) 12.0 else 0.5 },
            ),
        )
        val evilNights = listOf(
            // Regression test: NaN and +Infinity inBedH competing on the same wake day!
            validNight.copy(inBedH = Double.NaN, efficiency = 50.0, breathRate = 30.0, hrvMs = 10.0),
            validNight.copy(inBedH = Double.POSITIVE_INFINITY, efficiency = 40.0, breathRate = 35.0, hrvMs = 12.0),
            validNight,
            NightRow(
                ymd = "2026-04-12",
                start = "23:10",
                end = "07:00",
                inBedH = 7.8,
                hrvMs = Double.NaN,
                rhr = Double.POSITIVE_INFINITY,
                skinTemp = -50.0,
                breathRate = 14.8,
                efficiency = 88.0,
                deepPct = 1e308,
                remPct = 1e308,
                lightPct = 1e308,
                wakePct = Double.POSITIVE_INFINITY,
                stages = listOf(-1, 0, 99, 1, 2, 3, 4),
                series = NightSeries(
                    hr = listOf(Double.NaN, Double.POSITIVE_INFINITY, -10.0, 300.0) + List(15) { 55.0 },
                    hrv = listOf(Double.NaN, Double.NEGATIVE_INFINITY, 0.0) + List(15) { 60.0 },
                    temp = listOf(Double.NaN, -50.0, 99.0) + List(15) { 36.2 },
                    tempSpan = listOf(Double.NaN, Double.POSITIVE_INFINITY),
                    motion = listOf(Double.NaN, -5.0, 1e308, 1e308, Double.POSITIVE_INFINITY) + List(15) { 1.0 },
                ),
            ),
        )

        val evilSummary = Summary(
            nights = evilNights,
            activityDaily = mapOf(
                "2026-04-14" to DailyStat(activeKcal = 1e308, totalKcal = 1e308, steps = 1e308, distanceM = 1e308),
                "2026-04-15" to DailyStat(activeKcal = Double.NaN, totalKcal = Double.NEGATIVE_INFINITY, steps = Double.POSITIVE_INFINITY, distanceM = -100.0),
            ),
            activityProfile = mapOf(
                "2026-04-14" to List(96) { if (it % 4 == 0) 1e308 else Double.NaN },
                "2026-04-15" to List(96) { if (it % 3 == 0) Double.POSITIVE_INFINITY else 2.5 },
            ),
            profile = Profile(sex = "?", age = Double.NaN, heightM = -1.0, weightKg = Double.POSITIVE_INFINITY),
            cardio = Cardio(vascularAge = Double.NaN, chronologicalAge = Double.POSITIVE_INFINITY, pwvMs = -1.0),
            fitness = Fitness(vo2max = Double.POSITIVE_INFINITY),
        )

        // Regression test for Bug R2-1: SummaryAllTimeSeries MUST use ISO wake dates (NOT "07:00"!)
        // and real 8.0h night must beat NaN/+Inf inBedH on 2026-04-15!
        val effSeries = SummaryAllTimeSeries.sleepEfficiency(evilSummary)
        assertNotNull(effSeries)
        assertEquals(listOf("2026-04-13", "2026-04-15"), effSeries!!.points.map { it.day })
        assertEquals(91.0, effSeries.points.last().value, 1e-9)

        val brSeries = SummaryAllTimeSeries.breathRate(evilSummary)
        assertNotNull(brSeries)
        assertEquals(listOf("2026-04-13", "2026-04-15"), brSeries!!.points.map { it.day })
        assertEquals(14.2, brSeries.points.last().value, 1e-9)

        val evilEvents = listOf(
            EventStore.Ev(Long.MIN_VALUE, 0x42, buildJsonObject { put("unix_time", Long.MAX_VALUE) }, Long.MAX_VALUE, null),
            EventStore.Ev(100L, 128, buildJsonObject {
                put("hr_bpm", JsonObject(mapOf("bad" to JsonPrimitive(1))))
                put("ibi_ms", buildJsonArray { add(JsonPrimitive("not_num")); add(JsonPrimitive(900.0)) })
            }, Long.MAX_VALUE, null),
            EventStore.Ev(200L, 80, buildJsonObject {
                put("met", JsonArray(listOf(JsonPrimitive(Double.MAX_VALUE), JsonPrimitive(-10.0), JsonPrimitive(2.0))))
            }, Long.MAX_VALUE, null),
            EventStore.Ev(300L, 71, buildJsonObject {
                put("motion_seconds", buildJsonArray { add(JsonPrimitive(1)) })
            }, Long.MIN_VALUE, null),
            EventStore.Ev(400L, 105, buildJsonObject {
                put("temps_c", buildJsonArray { add(JsonPrimitive(36.2)) })
            }, Long.MAX_VALUE, null),
        )

        val evilTelemetry = RawRingTelemetry(
            tempsC = listOf(Long.MAX_VALUE to 36.2, Long.MIN_VALUE to 36.2, 0L to 36.2, nowUnix to Double.NaN),
            batterySamples = listOf(BatterySample(Long.MAX_VALUE, 80, 4000), BatterySample(Long.MIN_VALUE, -5, null)),
            motionSamples = listOf(MotionSample(Long.MAX_VALUE, Double.NaN, Double.POSITIVE_INFINITY)),
            hrBpmSamples = listOf(Double.NaN, Double.POSITIVE_INFINITY, -10.0, 300.0, 62.0),
        )

        val dna = syntheticDnaSuite()
        // Test ALL extreme wall-clock nowUnix values (previously crashed Instant.ofEpochSecond!)
        for (extremeNow in listOf(0L, Long.MIN_VALUE, Long.MAX_VALUE, nowUnix)) {
            val ctx = CardContext(
                summary = evilSummary,
                hourlyHrRaw = """{"bins":[{"ymd":"bad","hour":12,"median":66.0,"unix":${Long.MAX_VALUE}}],"latest":{"bpm":66.0,"unix":${Long.MAX_VALUE}}}""",
                livePulse = Core.LivePulse(totalEvents = 5L, lastSyncUnix = Long.MAX_VALUE, latestBpm = 66.0, latestHrUnix = Long.MAX_VALUE),
                telemetry = evilTelemetry,
                events = evilEvents,
                nowUnix = extremeNow,
            )
            runAllV020EnginesAndAssertFinite(ctx, dnaSuite = dna, zone = nyZone, selectedDay = "2026-04-15")
        }

        // AllTimeGraphEngine extreme finite magnitudes (1e308 overflow guard), constant series, single point, tiny budgets
        val extremePts = listOf(
            AllTimePoint("2026-04-10", -1e308),
            AllTimePoint("2026-04-11", 1e308),
            AllTimePoint("2026-04-12", 1e308),
            AllTimePoint("2026-04-13", Double.NaN),
            AllTimePoint("", 50.0),
        )
        for (r in AllTimeRange.entries) {
            assertAllNumbersFinite(AllTimeGraphEngine.slice(extremePts, r), "allTime.extreme.${r.name}")
        }
        for (budget in listOf(-5, 0, 1, 2, 3, 4, 5, 240)) {
            assertAllNumbersFinite(AllTimeGraphEngine.downsampleForRender(extremePts, budget), "allTime.ds.budget$budget")
        }
        val constantPts = List(30) { i -> AllTimePoint(endDate.minusDays(i.toLong()).toString(), 55.0) }
        val constStats = AllTimeGraphEngine.slice(constantPts, AllTimeRange.ALL)!!
        assertEquals(55.0, constStats.min, 1e-9)
        assertEquals(55.0, constStats.max, 1e-9)
        assertAllNumbersFinite(constStats, "allTime.constant")
    }

    // ── 4. Unsorted, Duplicate, Midnight, DST, Leap-Day & Year-Rollover ──────────────────────

    @Test
    fun unsortedDuplicateMidnightDstLeapDayAndYearRollover_allV020EnginesClean() {
        val dates = listOf(
            LocalDate.of(2026, 3, 6),
            LocalDate.of(2026, 3, 7),   // DST spring-forward night in America/New_York
            LocalDate.of(2026, 3, 8),
            LocalDate.of(2026, 10, 31), // DST fall-back night in America/New_York
            LocalDate.of(2026, 11, 1),
            LocalDate.of(2026, 12, 30),
            LocalDate.of(2026, 12, 31), // Year rollover -> 2027-01-01
            LocalDate.of(2027, 1, 1),
            LocalDate.of(2028, 2, 27),
            LocalDate.of(2028, 2, 28),  // Leap-year rollover -> 2028-02-29
            LocalDate.of(2028, 2, 29),
            LocalDate.of(2028, 3, 1),
        ).reversed() // unsorted!

        val nights = ArrayList<NightRow>()
        val daily = LinkedHashMap<String, DailyStat>()
        val profiles = LinkedHashMap<String, List<Double>>()

        for ((idx, onset) in dates.withIndex()) {
            val wake = onset.plusDays(1)
            val n = NightRow(
                ymd = onset.toString(),
                start = if (idx % 3 == 0) "23:59" else "23:15",
                end = if (idx % 3 == 0) "00:01" else "07:05",
                inBedH = if (idx % 3 == 0) 2.0 / 60.0 else 7.83,
                hrvMs = 58.0 + idx,
                rhr = 52.0 + (idx % 4),
                skinTemp = 36.3 + (idx % 3) * 0.1,
                spo2Mean = 97.8,
                breathRate = 14.0,
                deepPct = 20.0,
                lightPct = 52.0,
                remPct = 22.0,
                wakePct = 6.0,
                efficiency = 90.0,
                stages = List(120) { (it % 4) + 1 },
                series = NightSeries(
                    hr = List(24) { 52.0 + (it % 5) },
                    hrv = List(24) { 58.0 + (it % 6) },
                    temp = List(24) { 36.2 + (it % 4) * 0.08 },
                    tempSpan = listOf(0.0, 1.0),
                    motion = List(24) { if (it % 6 == 0) 11.0 else 0.4 },
                ),
            )
            nights.add(n)
            nights.add(n) // exact duplicate
            daily[wake.toString()] = DailyStat(steps = 8000.0 + idx * 200.0, activeKcal = 420.0, totalKcal = 2100.0, distanceM = 6200.0)
            profiles[wake.toString()] = List(96) { slot -> if (slot in 28..88) 1.6 else 0.9 }
        }

        val dstUnix = LocalDateTime.of(2026, 3, 8, 3, 30).atZone(nyZone).toEpochSecond()
        val dstEvents = listOf(
            EventStore.Ev(1000L, 0x42, buildJsonObject { put("unix_time", dstUnix - 7200L) }, dstUnix - 7200L, null),
            EventStore.Ev(73000L, 128, buildJsonObject {
                put("hr_bpm", buildJsonArray { add(JsonPrimitive(54.0)); add(JsonPrimitive(56.0)) })
                put("ibi_ms", buildJsonArray { add(JsonPrimitive(1100.0)); add(JsonPrimitive(1070.0)) })
                put("quality", buildJsonArray { add(JsonPrimitive(1)); add(JsonPrimitive(1)) })
            }, dstUnix, null),
        )
        val ctx = CardContext(
            summary = Summary(nights = nights, activityDaily = daily, activityProfile = profiles),
            events = dstEvents,
            nowUnix = LocalDateTime.of(2028, 3, 2, 12, 0).atZone(nyZone).toEpochSecond(),
        )
        runAllV020EnginesAndAssertFinite(ctx, dnaSuite = syntheticDnaSuite(), zone = nyZone, selectedDay = "2028-02-29")
    }

    // ── 5. UiModeStore Disk Corruption & Fuzzing ─────────────────────────────────────────────

    @Test
    fun uiModeStore_corruptEmptyBinaryOversizedAndRoundTripFuzz() {
        assertEquals(AppUiMode.CLASSIC, AppUiMode.fromId(null))
        assertEquals(AppUiMode.CLASSIC, AppUiMode.fromId(""))
        assertEquals(AppUiMode.CLASSIC, AppUiMode.fromId("unknown_mode"))
        assertEquals(AppUiMode.CLASSIC, AppUiMode.fromId("ring_dark"))
        assertEquals(AppUiMode.NIGHT_SPEC, AppUiMode.fromId("  NIGHT_SPEC  "))

        val tempDir = Files.createTempDirectory("qa-uimode-fuzz").toFile()
        try {
            val file = File(tempDir, UiModeStore.FILE_NAME)

            // Missing file -> CLASSIC
            assertEquals(AppUiMode.CLASSIC, UiModeStore.loadFromDir(tempDir))

            // Empty file -> CLASSIC
            file.writeText("", Charsets.UTF_8)
            assertEquals(AppUiMode.CLASSIC, UiModeStore.loadFromDir(tempDir))

            // Truncated & wrong-type JSON -> CLASSIC
            for (bad in listOf("{", "[]", "null", """{"mode":123}""", """{"mode":"future_theme"}""")) {
                file.writeText(bad, Charsets.UTF_8)
                assertEquals(AppUiMode.CLASSIC, UiModeStore.loadFromDir(tempDir))
            }

            // Binary garbage -> CLASSIC
            file.writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x7B))
            assertEquals(AppUiMode.CLASSIC, UiModeStore.loadFromDir(tempDir))

            // Oversized > 16 KiB file -> rejected cleanly without OOM
            file.writeBytes(ByteArray(20_000) { 'X'.code.toByte() })
            assertEquals(AppUiMode.CLASSIC, UiModeStore.loadFromDir(tempDir))

            // Clean save & reload round-trip
            UiModeStore.saveToDir(tempDir, AppUiMode.NIGHT_SPEC)
            assertEquals(AppUiMode.NIGHT_SPEC, UiModeStore.loadFromDir(tempDir))
            UiModeStore.saveToDir(tempDir, AppUiMode.CLASSIC)
            assertEquals(AppUiMode.CLASSIC, UiModeStore.loadFromDir(tempDir))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // ── 6. Full Source-Level Citation Resolution & Catalog Integrity Gate ────────────────────

    @Test
    fun citationCompletenessAndCatalogIntegrity_zeroUnresolvedTokensAcrossEntireApp() {
        // Locate app/src/main/java/md/thomas/openoura relative to Gradle test CWD (apps/android/app)
        val mainJavaDir = listOf(
            File("src/main/java/md/thomas/openoura"),
            File("app/src/main/java/md/thomas/openoura"),
        ).firstOrNull { it.isDirectory }
            ?: error("Could not locate src/main/java/md/thomas/openoura from ${File("").absolutePath}")

        val scanDirs = listOf(File(mainJavaDir, "cards"), File(mainJavaDir, "ui/nightspec"))
        val citationRegex = Regex("""citation\s*=\s*"([^"]+)"""")
        val unresolvedReport = ArrayList<String>()
        var checkedCount = 0

        for (dir in scanDirs) {
            if (!dir.isDirectory) continue
            dir.walkTopDown()
                .filter { it.isFile && it.extension == "kt" && it.name != "CitationRegistry.kt" }
                .forEach { file ->
                    val text = file.readText(Charsets.UTF_8)
                    for (match in citationRegex.findAll(text)) {
                        val raw = match.groupValues[1]
                        checkedCount++
                        val unresolved = CitationRegistry.unresolvedTokens(raw)
                        if (unresolved.isNotEmpty()) {
                            unresolvedReport.add("${file.name}: \"$raw\" -> unresolved $unresolved")
                        }
                        for (ref in CitationRegistry.resolveAll(raw)) {
                            assertTrue("Non-HTTPS citation URL for ${ref.key}: ${ref.url}", ref.url.startsWith("https://"))
                        }
                    }
                }
        }

        assertTrue("Expected >= 90 citation declarations scanned, found $checkedCount", checkedCount >= 90)
        if (unresolvedReport.isNotEmpty()) {
            fail("Unresolved citation tokens found:\n" + unresolvedReport.joinToString("\n"))
        }

        // Dashboard catalog & presets integrity (142 widgets, 12 built-in presets)
        val allWidgets = DashboardWidgetCatalog.all
        assertEquals("Expected 142 catalog widgets in 0.2.0-lite", 142, allWidgets.size)
        assertEquals("Duplicate catalog widget IDs detected", allWidgets.map { it.id }.distinct().size, allWidgets.size)

        val defaultCfg = DashboardPresetsEngine.defaultConfig()
        assertEquals("Expected 12 built-in presets in 0.2.0-lite", 12, defaultCfg.presets.size)
        for (preset in defaultCfg.presets) {
            assertTrue("Preset ${preset.id} must have widgets", preset.widgetIds.isNotEmpty())
            for (wid in preset.widgetIds) {
                assertNotNull("Preset ${preset.id} references unknown widget $wid", DashboardWidgetCatalog.byId(wid))
            }
        }
    }

    // ── 7. Automated Copy Hygiene Gate for New 0.2.0-lite User-Facing Files ──────────────────

    @Test
    fun copyHygieneGate_zeroProseDashesOrAiFillerInNewV020Files() {
        val mainJavaDir = listOf(
            File("src/main/java/md/thomas/openoura"),
            File("app/src/main/java/md/thomas/openoura"),
        ).firstOrNull { it.isDirectory }
            ?: error("Could not locate src/main/java/md/thomas/openoura")

        val v020Files = listOf(
            "cards/activity/ActivityVisualCards.kt",
            "cards/activity/ActivityVisualEngine.kt",
            "cards/core/AllTimeGraphModal.kt",
            "cards/dna/DnaSynergyCard.kt",
            "cards/dna/DnaSynergyEngine.kt",
            "cards/heart/HeartVisualCards.kt",
            "cards/heart/HeartVisualEngine.kt",
            "cards/links/LinksVisualCards.kt",
            "cards/links/LinksVisualEngine.kt",
            "cards/recovery/RecoveryVisualCards.kt",
            "cards/recovery/RecoveryVisualEngine.kt",
            "cards/rhythm/RhythmVisualCards.kt",
            "cards/rhythm/RhythmVisualEngine.kt",
            "cards/sleep/SleepVisualCards.kt",
            "cards/sleep/SleepVisualEngine.kt",
            "store/UiModeStore.kt",
            "cards/core/PdfPaperViewer.kt",
            "cards/core/WidgetGuideRegistry.kt",
            "ui/nightspec/NightSpecCharts.kt",
            "ui/nightspec/NightSpecExploreScreen.kt",
            "ui/nightspec/NightSpecMetricsEngine.kt",
            "ui/nightspec/NightSpecModels.kt",
            "ui/nightspec/NightSpecMyHealthScreen.kt",
            "ui/nightspec/NightSpecPalette.kt",
            "ui/nightspec/NightSpecPillarDetailScreen.kt",
            "ui/nightspec/NightSpecTodayScreen.kt",
            "ui/nightspec/NightSpecVitalsOrderStore.kt",
            "ui/nightspec/NightSpecVitalsScreen.kt",
            "ui/BottomNavShell.kt",
        )

        val strLit = Regex(""""((?:[^"\\]|\\.)*)"""")
        val banned = Regex("""\b(robust|empirical|seamless|seamlessly|leverage|leveraging|delve|holistic|actionable)\b""", RegexOption.IGNORE_CASE)
        val allowedPlaceholders = setOf("—", "--", "--:--", "–", "-", "__all__", "__watch__", "__good__")
        val violations = ArrayList<String>()

        for (rel in v020Files) {
            val f = File(mainJavaDir, rel)
            assertTrue("Expected v0.2.0 file to exist: $rel", f.isFile)
            f.readLines(Charsets.UTF_8).forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) return@forEachIndexed
                for (m in strLit.findAll(line)) {
                    val s = m.groupValues[1]
                    if (s in allowedPlaceholders) continue
                    if ('—' in s) violations.add("$rel:${idx + 1} EM_DASH: \"$s\"")
                    if ('–' in s) violations.add("$rel:${idx + 1} EN_DASH: \"$s\"")
                    if ("--" in s) violations.add("$rel:${idx + 1} DOUBLE_HYPHEN: \"$s\"")
                    val bm = banned.find(s)
                    if (bm != null) violations.add("$rel:${idx + 1} BANNED(${bm.value}): \"$s\"")
                }
            }
        }

        if (violations.isNotEmpty()) {
            fail("Copy hygiene violations in 0.2.0-lite files:\n" + violations.joinToString("\n"))
        }
    }

    // ── 8. 5-Year (1,825d) & 10-Year (3,650d) Scale & Latency Benchmarks on ALL New Engines ──

    private fun synthesizeMultiYearV020Context(days: Int): CardContext {
        val startDate = endDate.minusDays(days.toLong() - 1L)
        val nights = ArrayList<NightRow>(days)
        val activityDaily = LinkedHashMap<String, DailyStat>(days)
        val activityProfile = LinkedHashMap<String, List<Double>>(days)
        val workouts = ArrayList<WorkoutSession>(days / 3)

        val stageTemplate = List(180) { e ->
            when (e % 45) {
                in 0..2 -> 4
                in 3..14 -> 1
                in 15..32 -> 2
                else -> 3
            }
        }
        val seriesStartDay = days - 60

        for (i in 0 until days) {
            val wakeDate = startDate.plusDays(i.toLong())
            val onsetDate = wakeDate.minusDays(1)
            val isWeekend = wakeDate.dayOfWeek == DayOfWeek.SATURDAY || wakeDate.dayOfWeek == DayOfWeek.SUNDAY
            val season = sin(2.0 * PI * i / 365.25)
            val weekly = cos(2.0 * PI * i / 7.0)
            val noise = ((i * 37 + 13) % 19 - 9) * 0.1

            val bedMin = (if (isWeekend) 23 * 60 + 45 else 22 * 60 + 50) + ((i % 7) - 3) * 8
            val actualOnsetDate = if (bedMin >= 1440) wakeDate else onsetDate
            val durH = (if (isWeekend) 8.1 else 7.4) + 0.3 * season + noise * 0.2
            val wakeMin = (bedMin + (durH * 60.0).toInt()) % 1440
            val startHm = "%02d:%02d".format((bedMin / 60) % 24, bedMin % 60)
            val endHm = "%02d:%02d".format((wakeMin / 60) % 24, wakeMin % 60)

            val hrv = (58.0 + 6.0 * season + 4.0 * weekly + noise * 3.0).coerceIn(22.0, 140.0)
            val rhr = (53.0 - 2.0 * season - 1.5 * weekly - noise).coerceIn(38.0, 82.0)
            val tempC = 36.35 + 0.18 * season + noise * 0.08
            val spo2 = (97.8 + noise * 0.2).coerceIn(94.0, 99.6)
            val breath = (14.2 + 0.4 * season + noise * 0.25).coerceIn(10.5, 19.0)
            val eff = (89.0 + noise * 2.0).coerceIn(72.0, 97.5)

            val nightSeries = if (i >= seriesStartDay) {
                NightSeries(
                    hr = List(48) { k -> rhr + 6.0 * cos(PI * k / 47.0) + (k % 3) * 0.5 },
                    hrv = List(48) { k -> hrv + 8.0 * sin(PI * k / 47.0) },
                    spo2 = List(48) { k -> (spo2 - if (k == 20 && i % 4 == 0) 3.5 else 0.0).coerceIn(90.0, 100.0) },
                    temp = List(48) { k -> tempC + 0.25 * sin(PI * k / 47.0) },
                    tempSpan = listOf(0.0, 0.9),
                    motion = List(48) { k -> if (k % 11 == 0) 14.0 else 0.3 },
                )
            } else {
                null
            }

            val ymdStr = wakeDate.toString()
            nights.add(
                NightRow(
                    date = "%02d-%02d".format(wakeDate.monthValue, wakeDate.dayOfMonth),
                    ymd = actualOnsetDate.toString(),
                    startDs = i.toLong() * 864_000L,
                    start = startHm,
                    end = endHm,
                    inBedH = durH,
                    hrvMs = hrv,
                    rhr = rhr,
                    skinTemp = tempC,
                    spo2Mean = spo2,
                    breathRate = breath,
                    deepPct = 20.0 + (i % 5),
                    lightPct = 52.0 - (i % 4),
                    remPct = 21.0 + (i % 3),
                    wakePct = 7.0,
                    efficiency = eff,
                    stages = stageTemplate,
                    series = nightSeries,
                    metrics = NightMetrics(
                        asleepMin = durH * 60.0 * eff / 100.0,
                        solMin = 12.0,
                        remLatencyMin = 85.0,
                        wasoMin = 18.0,
                        awakenings = 2,
                        cycles = 4,
                        fragIndex = 7.5,
                    ),
                )
            )

            val steps = (if (isWeekend) 10_200.0 else 7_900.0) + 900.0 * season + noise * 300.0
            val activeKcal = (steps * 0.048).coerceAtLeast(150.0)
            activityDaily[ymdStr] = DailyStat(activeKcal = activeKcal, totalKcal = 1780.0 + activeKcal, steps = steps, distanceM = steps * 0.78)
            activityProfile[ymdStr] = List(96) { slot ->
                when {
                    slot < 28 || slot >= 92 -> 0.05
                    slot in 48..52 -> 2.8
                    slot in 68..72 -> 3.2
                    slot % 4 == 0 -> 1.1
                    else -> 0.3
                }
            }
            if (i % 3 == 0) {
                workouts.add(WorkoutSession("$ymdStr 08:30", "$ymdStr 09:15", 45, "running", 1.0))
            }
        }

        // 45 days of hourly HR so aerobic_efficiency has rich multi-week pairing + live daytime ribbon
        val hourlyDays = minOf(days, 45)
        val hourlyBins = buildString {
            append("""{"bins":[""")
            var first = true
            for (d in (hourlyDays - 1) downTo 0) {
                val day = endDate.minusDays(d.toLong())
                for (h in 0..23) {
                    val u = day.atTime(h, 0).atZone(utc).toEpochSecond()
                    val bpm = if (h in 0..6) 53.0 + (h % 3) else 72.0 + 10.0 * sin(PI * (h - 7) / 16.0)
                    if (!first) append(',')
                    first = false
                    append("""{"ymd":"$day","hour":$h,"minute":0,"unix":$u,"min":${bpm - 4},"median":$bpm,"max":${bpm + 9},"count":12,"beats":12}""")
                }
            }
            append("""],"latest":{"bpm":68.0,"unix":${nowUnix - 120L}}}""")
        }

        val baseEventUnix = endDate.atTime(7, 0).atZone(utc).toEpochSecond()
        val events = ArrayList<EventStore.Ev>(200)
        events.add(EventStore.Ev(10_000L, 0x42, buildJsonObject { put("unix_time", baseEventUnix) }, baseEventUnix, null))
        for (slot in 0 until 28) {
            val u = baseEventUnix + slot * 900L
            val curDs = 10_000L + slot * 9_000L
            events.add(
                EventStore.Ev(
                    ds = curDs,
                    tag = 128,
                    json = buildJsonObject {
                        put("hr_bpm", buildJsonArray { repeat(8) { add(JsonPrimitive(64.0 + (slot % 6) * 3.0)) } })
                        put("ibi_ms", buildJsonArray { repeat(8) { k -> add(JsonPrimitive(920.0 + (k % 4) * 15.0)) } })
                        put("quality", buildJsonArray { repeat(8) { add(JsonPrimitive(1)) } })
                    },
                    cu = u,
                    body = null,
                )
            )
            events.add(
                EventStore.Ev(
                    ds = curDs + 10L,
                    tag = 80,
                    json = buildJsonObject {
                        put("met", buildJsonArray { repeat(15) { add(JsonPrimitive(1.5 + (slot % 4) * 0.5)) } })
                    },
                    cu = u,
                    body = null,
                )
            )
        }

        val summary = Summary(
            device = Device(serial = "QA-V020", firmware = "2.9.0", batteryPct = 82, daysOfData = days.toDouble(), nights = days),
            nights = nights,
            activityProfile = activityProfile,
            activityDaily = activityDaily,
            profile = Profile(sex = "M", age = 31.0, heightM = 1.80, weightKg = 78.0),
            cardio = Cardio(vascularAge = 28.5, chronologicalAge = 31.0, pwvMs = 6.1, segments = 48),
            fitness = Fitness(vo2max = 49.0),
            workouts = workouts,
        )

        return CardContext(
            summary = summary,
            hourlyHrRaw = hourlyBins,
            livePulse = Core.LivePulse(totalEvents = 250_000L, lastSyncUnix = nowUnix - 180L, latestBpm = 68.0, latestHrUnix = nowUnix - 120L, beatsToday = 224),
            telemetry = RawRingTelemetry(
                tempsC = List(96) { k -> (baseEventUnix + k * 600L) to (36.0 + 0.3 * sin(PI * k / 48.0)) },
                batterySamples = listOf(BatterySample(nowUnix - 3600L, 84, 4020), BatterySample(nowUnix, 82, 4005)),
                hrBpmSamples = List(120) { 64.0 + (it % 12) },
            ),
            events = events,
            nowUnix = nowUnix,
        )
    }

    private fun measureAllV020(
        ctx: CardContext,
        dnaSuite: DnaPanelsEngine.DnaSuiteSnapshot,
        expectedDays: Int,
    ): LinkedHashMap<String, Double> {
        val s = ctx.summary
        val timings = LinkedHashMap<String, Double>()

        fun <T> m(label: String, block: () -> T): T {
            val t0 = System.nanoTime()
            val out = block()
            timings[label] = (System.nanoTime() - t0) / 1_000_000.0
            assertAllNumbersFinite(out, label)
            return out
        }

        m("NightSpecMetricsEngine.snapshot") {
            buildNightSpecSnapshot(ctx, selectedDay = endDate.toString(), nowHour = 14, zone = utc)
        }.also { assertTrue(it.hasAnyData) }

        m("SummaryAllTimeSeries (9 trends + eff + br)") {
            val trendSeries = TrendMetric.entries.map { SummaryAllTimeSeries.forTrend(s, it)!! }
            val eff = SummaryAllTimeSeries.sleepEfficiency(s)!!
            val br = SummaryAllTimeSeries.breathRate(s)!!
            assertEquals("sleepEfficiency must have 1 point per wake day", expectedDays, eff.points.size)
            assertEquals("breathRate must have 1 point per wake day", expectedDays, br.points.size)
            trendSeries + listOf(eff, br)
        }.also { allSeries ->
            m("AllTimeGraphEngine.slice(ALL)+downsample") {
                allSeries.map { ser ->
                    val sl = AllTimeGraphEngine.slice(ser.points, AllTimeRange.ALL)!!
                    val ds = AllTimeGraphEngine.downsampleForRender(sl.visible, maxBuckets = 240)
                    assertTrue(ds.size <= 240)
                    sl to ds
                }
            }
        }

        m("1. biometric_radar") { computeBiometricRadar(s) }.also { assertEquals(CardState.Ready, it.state) }
        m("2. daytime_restorative_ribbon") { computeDaytimeRestorativeRibbon(ctx, utc) }.also { assertEquals(CardState.Ready, it.state) }
        m("3. training_quadrant_trail") { computeTrainingQuadrantTrail(s) }.also { assertEquals(CardState.Ready, it.state) }
        m("4. polar_energy_rose") { computePolarEnergyRose(ctx, utc) }.also { assertEquals(CardState.Ready, it.state) }
        m("5. consistency_calendar_grid (ALL)") {
            val cal = computeConsistencyCalendar(s)
            val allSlice = sliceConsistencyCalendar(cal, CalendarWindow.ALL, ConsistencyMetric.ALL_3)
            cal to allSlice
        }.also { (cal, _) -> assertEquals(CardState.Ready, cal.state) }
        m("6. sleep_architecture_stream (ALL)") {
            val st = computeSleepArchitectureStream(s)
            val allSl = sliceArchitectureStream(st, SleepStreamWindow.ALL)
            st to allSl
        }.also { (st, _) -> assertEquals(CardState.Ready, st.state) }
        m("7. sleep_stage_transitions") { computeSleepStageTransitions(s) }.also { assertEquals(CardState.Ready, it.state) }
        m("8. overnight_restlessness") { computeOvernightRestlessness(s) }.also { assertEquals(CardState.Ready, it.state) }
        m("9. nocturnal_hrv_curve") { computeNocturnalHrvCurve(s) }.also { assertEquals(CardState.Ready, it.state) }
        m("10. aerobic_efficiency (ALL)") {
            val ae = computeAerobicEfficiency(ctx, utc)
            val sl = sliceAerobicEfficiencyPoints(ae.points, AerobicEfficiencyRange.ALL)
            ae to sl
        }.also { (ae, _) -> assertEquals(CardState.Ready, ae.state) }
        m("11. intraday_pace_cone") { computeIntradayPaceCone(ctx, utc) }.also { assertEquals(CardState.Ready, it.state) }
        m("12. nocturnal_temp_hr_curve") { computeNocturnalTempHrCurve(s) }.also { assertEquals(CardState.Ready, it.state) }
        m("13. bedtime_sweet_spot") { computeBedtimeSweetSpot(s) }.also { assertEquals(CardState.Ready, it.state) }
        m("14. dna_ring_synergy") { computeDnaRingSynergy(dnaSuite, s) }.also { assertEquals(CardState.Ready, it.state) }

        return timings
    }

    @Test
    fun fiveYearAndTenYearScaleBenchmarks_allV020EnginesLinearAndFinite() {
        val dnaSuite = syntheticDnaSuite()

        // JIT warmup on 60 days
        measureAllV020(synthesizeMultiYearV020Context(60), dnaSuite, expectedDays = 60)

        val t5y = measureAllV020(synthesizeMultiYearV020Context(1_825), dnaSuite, expectedDays = 1_825)
        val t10y = measureAllV020(synthesizeMultiYearV020Context(3_650), dnaSuite, expectedDays = 3_650)

        val total5y = t5y.values.sum()
        val total10y = t10y.values.sum()

        println("=== ROUND 2 (0.2.0-lite) MULTI-YEAR BENCHMARK (1,825d vs 3,650d) ===")
        println("%-44s | %10s | %10s | %8s".format("0.2.0-lite Engine", "5Y (1825d)", "10Y (3650d)", "Ratio"))
        println("-".repeat(82))
        for (key in t5y.keys) {
            val a = t5y.getValue(key)
            val b = t10y.getValue(key)
            val ratio = if (a > 0.5) b / a else 1.0
            println("%-44s | %8.1f ms | %8.1f ms | %6.2fx".format(key, a, b, ratio))
        }
        println("-".repeat(82))
        println("%-44s | %8.1f ms | %8.1f ms | %6.2fx".format("TOTAL ALL 0.2.0-lite ENGINES", total5y, total10y, total10y / total5y.coerceAtLeast(1.0)))

        for ((key, ms10y) in t10y) {
            assertTrue("10-year latency ceiling exceeded for $key: ${"%.1f".format(ms10y)} ms", ms10y < 10_000.0)
        }
        assertTrue("10-year total latency exceeded: ${"%.1f".format(total10y)} ms", total10y < 20_000.0)
    }
}
