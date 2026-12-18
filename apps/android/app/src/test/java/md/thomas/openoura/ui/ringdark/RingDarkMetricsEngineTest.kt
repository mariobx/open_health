package md.thomas.openoura.ui.ringdark

import md.thomas.openoura.aggregations.BatterySample
import md.thomas.openoura.aggregations.RawRingTelemetry
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.recovery.computeOpenReadiness
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.Device
import md.thomas.openoura.data.IllnessBiomarker
import md.thomas.openoura.data.IllnessResult
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.NightSeries
import md.thomas.openoura.data.SleepDebtSummary
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Vitals
import md.thomas.openoura.data.WorkoutSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.roundToInt

class RingDarkMetricsEngineTest {

    private val utc = ZoneOffset.UTC
    private val fixedNowUnix = LocalDate.of(2026, 4, 15).atTime(14, 30).toEpochSecond(utc)

    @Test
    fun emptySummaryDegradesCleanlyWithoutFabricatingScores() {
        val ctx = CardContext(summary = Summary(), nowUnix = fixedNowUnix)
        val snap = buildRingDarkSnapshot(ctx, selectedDay = null, nowHour = 10, zone = utc)

        assertFalse(snap.hasAnyData)
        assertNull(snap.selectedDay)
        assertTrue(snap.availableDays.isEmpty())

        assertNull(snap.readiness.score)
        assertEquals(ScoreTier.CALIBRATING, snap.readiness.tier)
        assertNull(snap.sleep.score)
        assertEquals(ScoreTier.CALIBRATING, snap.sleep.tier)
        assertNull(snap.activity.score)
        assertEquals(ScoreTier.CALIBRATING, snap.activity.tier)

        assertEquals(FocusActionKind.OPEN_SYNC, snap.dailyFocus.actionKind)
        assertEquals(FocusTone.SETUP, snap.dailyFocus.tone)

        assertEquals(5, snap.vitals.size)
        assertTrue(snap.vitals.all { !it.calibrated && !it.isOutlier && it.latestValue == null })
        assertEquals(0, snap.outlierCount)
        assertNoDisallowedCopy(snap)
    }

    @Test
    fun dayOneLiveOnlyTelemetryBuildsTimelineAndActivityWithoutFakeReadiness() {
        val day = "2026-04-15"
        val hourlyJson = """
            {
              "hours": [
                {"ymd":"$day","hour":8,"minute":0,"unix":1776240000,"count":12,"beats":12,"min":54.0,"median":58.0,"max":64.0},
                {"ymd":"$day","hour":10,"minute":0,"unix":1776247200,"count":15,"beats":15,"min":68.0,"median":74.0,"max":82.0},
                {"ymd":"$day","hour":12,"minute":0,"unix":1776254400,"count":20,"beats":20,"min":86.0,"median":92.0,"max":104.0},
                {"ymd":"$day","hour":14,"minute":0,"unix":1776261600,"count":14,"beats":14,"min":60.0,"median":65.0,"max":72.0}
              ],
              "latest": {"bpm": 66.0, "unix": 1776262800}
            }
        """.trimIndent()

        val profile96 = MutableList(96) { idx ->
            when (idx) {
                in 32..35 -> 1.1 // 08:00 restorative
                in 48..51 -> 3.6 // 12:00 active
                in 56..59 -> 1.6 // 14:00 light
                else -> 1.0
            }
        }

        val summary = Summary(
            activityDaily = mapOf(day to DailyStat(steps = 6400.0, activeKcal = 310.0, distanceM = 4800.0)),
            activityProfile = mapOf(day to profile96),
        )
        val telemetry = RawRingTelemetry(
            tempsC = listOf(
                (fixedNowUnix - 1800L) to 34.4,
                (fixedNowUnix - 600L) to 34.8,
            ),
            batterySamples = listOf(BatterySample(unixSec = fixedNowUnix - 300L, pct = 82)),
        )
        val ctx = CardContext(
            summary = summary,
            hourlyHrRaw = hourlyJson,
            livePulse = Core.LivePulse(totalEvents = 420L, latestBpm = 66.0, latestHrUnix = fixedNowUnix - 120L, beatsToday = 61),
            telemetry = telemetry,
            nowUnix = fixedNowUnix,
        )

        val snap = buildRingDarkSnapshot(ctx, selectedDay = day, nowHour = 14, zone = utc)

        assertTrue(snap.hasAnyData)
        assertEquals(day, snap.selectedDay)
        assertEquals(82, snap.batteryPct)

        // Readiness must remain calibrating on Day 1 (0 nights)
        assertNull(snap.readiness.score)
        assertEquals(ScoreTier.CALIBRATING, snap.readiness.tier)
        assertEquals(0f, snap.readiness.calibratingProgress ?: -1f, 1e-4f)
        assertTrue(snap.readiness.contributors.first { it.id == "rhr" }.valueText.contains("66 bpm"))
        assertTrue(snap.readiness.contributors.first { it.id == "temperature" }.valueText.contains("°F"))

        // Activity pillar scores cleanly on Day 1
        assertNotNull(snap.activity.score)
        assertTrue(snap.activity.score!! in 0..100)

        // 24h timeline populates HR + zones cleanly
        assertTrue(snap.daytimeTimeline.points.isNotEmpty())
        assertEquals(66.0, snap.daytimeTimeline.latestBpm!!, 1e-6)
        assertTrue(snap.daytimeTimeline.activeMin >= 60)

        // Vitals show live fallbacks without claiming calibrated baseline
        val rhrVital = snap.vitals.first { it.id == "rhr" }
        val tempVital = snap.vitals.first { it.id == "temp" }
        assertFalse(rhrVital.calibrated)
        assertNotNull(rhrVital.latestValue)
        assertFalse(tempVital.calibrated)
        assertNotNull(tempVital.latestValue)
        assertNoDisallowedCopy(snap)
    }

    @Test
    fun earlyCalibrationFourNightsShowsProgressWhileSleepAndVitalsWork() {
        val base = LocalDate.of(2026, 4, 12)
        val nights = (0 until 4).map { i ->
            richNight(wakeDate = base.plusDays(i.toLong()), hrv = 58.0 + i, rhr = 52.0, tempC = 35.8, spo2 = 98.0, breath = 14.5)
        }
        val summary = Summary(nights = nights)
        val ctx = CardContext(summary = summary, nowUnix = fixedNowUnix)

        val snap = buildRingDarkSnapshot(ctx, selectedDay = null, nowHour = 8, zone = utc)

        assertNull(snap.readiness.score)
        assertEquals(ScoreTier.CALIBRATING, snap.readiness.tier)
        assertEquals(0.5f, snap.readiness.calibratingProgress ?: -1f, 1e-4f)
        assertTrue(snap.readiness.subtitle.contains("4/8 nights"))

        assertNotNull(snap.sleep.score)
        assertTrue(snap.sleep.score!! in 0..100)

        // >= 3 nights calibrates vitals corridors
        assertTrue(snap.vitals.all { it.calibrated })
        assertNoDisallowedCopy(snap)
    }

    @Test
    fun multiNightRichSummaryMatchesOpenReadinessAndScoresAllContributors() {
        val base = LocalDate.of(2026, 4, 1)
        val nights = (0 until 14).map { i ->
            richNight(
                wakeDate = base.plusDays(i.toLong()),
                hrv = if (i == 13) 68.0 else 56.0 + (i % 4) * 2.0,
                rhr = if (i == 13) 48.0 else 52.0 + (i % 3),
                tempC = 35.9,
                spo2 = 98.2,
                breath = 14.2,
                inBedH = 8.2,
                efficiency = 91.0,
            )
        }
        val latestDay = base.plusDays(13).toString()
        val activityDaily = (0 until 14).associate { i ->
            val d = base.plusDays(i.toLong()).toString()
            d to DailyStat(steps = 9200.0, activeKcal = 460.0, totalKcal = 2400.0, distanceM = 7100.0)
        }
        val activityProfile = mapOf(latestDay to activeDayProfile96())
        val symptoms = IllnessResult(
            available = true,
            status = "NO_SIGNS",
            trafficLight = "NO_SIGNS",
            score = 0.05,
            decision = 0,
            date = latestDay,
            daysWithData = 14,
            biomarkers = emptyList(),
        )
        val summary = Summary(
            device = Device(batteryPct = 74, syncedHm = "08:15"),
            nights = nights,
            vitals = Vitals(),
            activityDaily = activityDaily,
            activityProfile = activityProfile,
            sleepDebt = SleepDebtSummary(debtMin = 45.0, valid = true, needH = 8.0, validDays = 14, state = "none"),
            symptoms = symptoms,
            workouts = listOf(WorkoutSession("${latestDay}T12:15", "${latestDay}T12:55", 40, "running", 0.95)),
        )
        val ctx = CardContext(summary = summary, nowUnix = fixedNowUnix)

        val snapMorning = buildRingDarkSnapshot(ctx, selectedDay = latestDay, nowHour = 8, zone = utc)
        val expectedOpen = computeOpenReadiness(summary)

        assertNotNull(expectedOpen.score)
        assertEquals(expectedOpen.score!!.roundToInt(), snapMorning.readiness.score)
        assertEquals(ScoreTier.fromScore(snapMorning.readiness.score), snapMorning.readiness.tier)
        assertEquals(6, snapMorning.readiness.contributors.size)
        assertTrue(snapMorning.readiness.contributors.all { it.score == null || it.score in 0..100 })
        assertEquals(95, snapMorning.readiness.contributors.first { it.id == "symptom_radar" }.score)

        assertNotNull(snapMorning.sleep.score)
        assertTrue(snapMorning.sleep.score!! >= 80)
        assertTrue(snapMorning.sleepArchitecture.smoothedStages.isNotEmpty())
        assertNotNull(snapMorning.sleepArchitecture.lowestHrBpm)
        assertNotNull(snapMorning.sleepArchitecture.lowestHrClockLabel)

        assertNotNull(snapMorning.activity.score)
        assertTrue(snapMorning.activity.score!! >= 80)
        assertEquals(1, snapMorning.activitySummary.workouts.size)

        // Morning brief priority when nowHour < 11 and no symptom alert
        assertEquals("MORNING BRIEF", snapMorning.dailyFocus.tag)

        // Daytime switches to Autonomic Balance
        val snapAfternoon = buildRingDarkSnapshot(ctx, selectedDay = latestDay, nowHour = 15, zone = utc)
        assertEquals("AUTONOMIC BALANCE", snapAfternoon.dailyFocus.tag)

        assertNoDisallowedCopy(snapMorning)
        assertNoDisallowedCopy(snapAfternoon)
    }

    @Test
    fun unfavorableVitalsFlagOutliersAndMajorSymptomPromotesHeroAlert() {
        val base = LocalDate.of(2026, 4, 1)
        val nights = (0 until 10).map { i ->
            val isOutlierNight = (i == 9)
            richNight(
                wakeDate = base.plusDays(i.toLong()),
                hrv = if (isOutlierNight) 28.0 else 60.0 + (i % 3),
                rhr = if (isOutlierNight) 68.0 else 50.0 + (i % 2),
                tempC = if (isOutlierNight) 37.3 else 35.8,
                spo2 = if (isOutlierNight) 93.0 else 98.5,
                breath = if (isOutlierNight) 19.5 else 14.0,
            )
        }
        val latestDay = base.plusDays(9).toString()
        val majorSymptoms = IllnessResult(
            available = true,
            status = "MAJOR_SIGNS",
            trafficLight = "MAJOR_SIGNS",
            score = 0.92,
            decision = 2,
            date = latestDay,
            daysWithData = 10,
            biomarkers = listOf(
                IllnessBiomarker("TemperatureDeviation", 1.5, -0.4, 0.4, true, "ELEVATED"),
                IllnessBiomarker("LowestHeartRate", 68.0, 48.0, 54.0, true, "ELEVATED"),
            ),
        )
        val ctx = CardContext(summary = Summary(nights = nights, symptoms = majorSymptoms), nowUnix = fixedNowUnix)
        val snap = buildRingDarkSnapshot(ctx, selectedDay = latestDay, nowHour = 7, zone = utc)

        assertEquals(5, snap.outlierCount)
        assertTrue(snap.vitals.all { it.isOutlier })
        assertEquals("Low", snap.vitals.first { it.id == "hrv" }.outlierDirection)
        assertEquals("High", snap.vitals.first { it.id == "rhr" }.outlierDirection)
        assertEquals("High", snap.vitals.first { it.id == "temp" }.outlierDirection)
        assertEquals("Low", snap.vitals.first { it.id == "spo2" }.outlierDirection)
        assertEquals("High", snap.vitals.first { it.id == "resp" }.outlierDirection)

        // Priority 1 alert overrides morning brief even at 7 AM
        assertEquals(FocusTone.ALERT, snap.dailyFocus.tone)
        assertEquals(FocusActionKind.OPEN_VITALS, snap.dailyFocus.actionKind)
        assertEquals(38, snap.readiness.contributors.first { it.id == "symptom_radar" }.score)
        assertEquals(ScoreTier.PAY_ATTENTION, snap.readiness.contributors.first { it.id == "symptom_radar" }.tier)
        assertNoDisallowedCopy(snap)
    }

    @Test
    fun liteFlavorNightWithoutStagesComputesSleepCleanlyWithoutNaN() {
        val day = "2026-04-15"
        val liteNight = NightRow(
            date = "Apr 15",
            ymd = "2026-04-14",
            start = "23:10",
            end = "07:05",
            inBedH = 7.9,
            hrvMs = 59.0,
            rhr = 51.0,
            skinTemp = 35.9,
            spo2Mean = 98.0,
            breathRate = 14.3,
            efficiency = 89.0,
            stages = null, // lite flavor has no SleepNet stages
            series = NightSeries(hr = listOf(58.0, 54.0, 51.0, 53.0, 57.0)),
        )
        val ctx = CardContext(summary = Summary(nights = listOf(liteNight)), nowUnix = fixedNowUnix)
        val snap = buildRingDarkSnapshot(ctx, selectedDay = day, nowHour = 9, zone = utc)

        assertTrue(snap.sleepArchitecture.hasNight)
        assertTrue(snap.sleepArchitecture.smoothedStages.isEmpty())
        assertNotNull(snap.sleep.score)
        assertTrue(snap.sleep.score!! in 70..100)

        assertFalse(snap.sleep.contributors.first { it.id == "rem" }.available)
        assertFalse(snap.sleep.contributors.first { it.id == "deep" }.available)
        assertFalse(snap.sleep.contributors.first { it.id == "restfulness" }.available)
        assertTrue(snap.sleep.contributors.first { it.id == "total_sleep" }.available)
        assertTrue(snap.sleep.contributors.first { it.id == "efficiency" }.available)
        assertNoDisallowedCopy(snap)
    }

    @Test
    fun historicalDaySelectionSlicesCausallyWithoutLeakingFutureNights() {
        val base = LocalDate.of(2026, 4, 1)
        val nights = (0 until 12).map { i ->
            richNight(
                wakeDate = base.plusDays(i.toLong()),
                hrv = if (i < 5) 50.0 else 90.0,
                rhr = if (i < 5) 55.0 else 44.0,
                tempC = 35.8,
                spo2 = 98.0,
                breath = 14.0,
            )
        }
        val summary = Summary(nights = nights)
        val ctx = CardContext(summary = summary, nowUnix = fixedNowUnix)

        val earlierDay = base.plusDays(4).toString() // only 5 nights exist up to here
        val snapEarlier = buildRingDarkSnapshot(ctx, selectedDay = earlierDay, nowHour = 10, zone = utc)

        assertEquals(earlierDay, snapEarlier.selectedDay)
        // Only 5 nights up to earlierDay, so Readiness must be calibrating (not using future nights!)
        assertNull(snapEarlier.readiness.score)
        assertEquals(ScoreTier.CALIBRATING, snapEarlier.readiness.tier)
        assertEquals(50.0, snapEarlier.vitals.first { it.id == "hrv" }.latestValue!!, 1e-6)
    }

    @Test
    fun extremeCorruptAndNaNInputsNeverCrashOrEmitNonFiniteValues() {
        val corruptNight = NightRow(
            date = "bad",
            ymd = "2026-04-14",
            start = "23:00",
            end = "07:00",
            inBedH = Double.NaN,
            hrvMs = Double.POSITIVE_INFINITY,
            rhr = -10.0,
            skinTemp = Double.NaN,
            spo2Mean = Double.NEGATIVE_INFINITY,
            breathRate = 0.0,
            efficiency = Double.NaN,
            deepPct = Double.NaN,
            lightPct = -5.0,
            remPct = 250.0,
            wakePct = Double.POSITIVE_INFINITY,
            stages = listOf(99, -1, 0),
            series = NightSeries(
                hr = listOf(Double.NaN, Double.POSITIVE_INFINITY, -5.0),
                hrv = listOf(Double.NaN),
            ),
        )
        val corruptSummary = Summary(
            nights = listOf(corruptNight),
            activityDaily = mapOf(
                "2026-04-15" to DailyStat(
                    steps = Double.NaN,
                    activeKcal = Double.NEGATIVE_INFINITY,
                    distanceM = -100.0,
                ),
                "not-a-date" to DailyStat(steps = 5000.0),
            ),
            activityProfile = mapOf(
                "2026-04-15" to listOf(Double.NaN, Double.POSITIVE_INFINITY, -1.0, 2.0),
            ),
        )
        val ctx = CardContext(
            summary = corruptSummary,
            hourlyHrRaw = "{not valid json!!!",
            livePulse = Core.LivePulse(latestBpm = Double.NaN, totalEvents = -1L),
            telemetry = RawRingTelemetry(
                tempsC = listOf(fixedNowUnix to Double.NaN, fixedNowUnix to 999.0),
                hrBpmSamples = listOf(Double.NaN, Double.POSITIVE_INFINITY, -20.0),
            ),
            nowUnix = fixedNowUnix,
        )

        val snap = buildRingDarkSnapshot(ctx, selectedDay = "2026-04-15", nowHour = 12, zone = utc)

        assertNull(snap.daytimeTimeline.latestBpm)
        assertTrue(snap.daytimeTimeline.points.all { p ->
            p.hourFraction.isFinite() &&
                (p.bpm == null || p.bpm.isFinite()) &&
                (p.met == null || p.met.isFinite())
        })
        assertTrue(snap.vitals.all { v ->
            (v.latestValue == null || v.latestValue.isFinite()) &&
                (v.typicalLow == null || v.typicalLow.isFinite()) &&
                (v.typicalHigh == null || v.typicalHigh.isFinite()) &&
                v.series14d.all { it.isFinite() }
        })
        assertNoDisallowedCopy(snap)
    }

    @Test
    fun multiYearHistoryBoundsSparklinesAndComputesFast() {
        val start = LocalDate.of(2025, 1, 1)
        val nights = (0 until 420).map { i ->
            richNight(
                wakeDate = start.plusDays(i.toLong()),
                hrv = 55.0 + (i % 10) * 1.5,
                rhr = 50.0 + (i % 5) * 0.8,
                tempC = 35.8 + (i % 4) * 0.1,
                spo2 = 98.0,
                breath = 14.5,
            )
        }
        val summary = Summary(nights = nights)
        val ctx = CardContext(summary = summary, nowUnix = fixedNowUnix)

        val snap = buildRingDarkSnapshot(ctx, selectedDay = null, nowHour = 9, zone = utc)

        assertEquals(420, snap.availableDays.size)
        assertNotNull(snap.readiness.score)
        assertNotNull(snap.sleep.score)
        assertTrue(snap.vitals.all { it.calibrated && it.series14d.size == 14 })
        assertNoDisallowedCopy(snap)
    }

    @Test
    fun scoreTierAndPhysioZoneBoundariesAreExact() {
        assertEquals(ScoreTier.OPTIMAL, ScoreTier.fromScore(100))
        assertEquals(ScoreTier.OPTIMAL, ScoreTier.fromScore(85))
        assertEquals(ScoreTier.GOOD, ScoreTier.fromScore(84))
        assertEquals(ScoreTier.GOOD, ScoreTier.fromScore(70))
        assertEquals(ScoreTier.FAIR, ScoreTier.fromScore(69))
        assertEquals(ScoreTier.FAIR, ScoreTier.fromScore(60))
        assertEquals(ScoreTier.PAY_ATTENTION, ScoreTier.fromScore(59))
        assertEquals(ScoreTier.PAY_ATTENTION, ScoreTier.fromScore(0))
        assertEquals(ScoreTier.CALIBRATING, ScoreTier.fromScore(null))

        val base = 52.0
        assertEquals(PhysioZone.SLEEP, classifyPhysioZone(inSleep = true, bpm = 90.0, met = 3.5, restingBaseline = base))
        assertEquals(PhysioZone.ACTIVITY, classifyPhysioZone(inSleep = false, bpm = 110.0, met = 2.5, restingBaseline = base))
        assertEquals(PhysioZone.RESTORATIVE, classifyPhysioZone(inSleep = false, bpm = 58.0, met = 1.1, restingBaseline = base))
        assertEquals(PhysioZone.ELEVATED, classifyPhysioZone(inSleep = false, bpm = 82.0, met = 1.2, restingBaseline = base))
        assertEquals(PhysioZone.ENGAGED, classifyPhysioZone(inSleep = false, bpm = 68.0, met = 1.4, restingBaseline = base))
    }

    // Helpers

    private fun richNight(
        wakeDate: LocalDate,
        hrv: Double,
        rhr: Double,
        tempC: Double,
        spo2: Double,
        breath: Double,
        inBedH: Double = 8.0,
        efficiency: Double = 90.0,
    ): NightRow {
        val onsetDate = wakeDate.minusDays(1).toString()
        // Realistic smoothed stage pattern: 20% deep, 50% light, 22% REM, 8% wake
        val stages = buildList {
            repeat(6) { add(4) } // 3 min latency
            repeat(30) { add(2) }
            repeat(35) { add(1) }
            repeat(40) { add(2) }
            repeat(30) { add(3) }
            repeat(5) { add(4) }
            repeat(30) { add(2) }
            repeat(15) { add(1) }
            repeat(25) { add(3) }
            repeat(24) { add(2) }
        }
        return NightRow(
            date = wakeDate.toString(),
            ymd = onsetDate,
            start = "23:00",
            end = "07:00",
            inBedH = inBedH,
            hrvMs = hrv,
            rhr = rhr,
            skinTemp = tempC,
            spo2Mean = spo2,
            breathRate = breath,
            deepPct = 21.0,
            lightPct = 51.0,
            remPct = 23.0,
            wakePct = 5.0,
            efficiency = efficiency,
            stages = stages,
            series = NightSeries(
                hr = listOf(rhr + 8.0, rhr + 4.0, rhr + 1.0, rhr, rhr + 2.0, rhr + 5.0),
                hrv = listOf(hrv - 6.0, hrv, hrv + 8.0, hrv + 4.0, hrv - 2.0, hrv),
            ),
        )
    }

    private fun activeDayProfile96(): List<Double> = List(96) { idx ->
        when (idx) {
            in 0..27 -> 0.9 // overnight sleep
            in 32..39 -> 1.8 // morning light activity
            in 48..51 -> 4.2 // noon moderate run (60 min)
            in 68..75 -> 2.0 // evening walk
            else -> 1.1
        }
    }

    private fun assertNoDisallowedCopy(snap: RingDarkSnapshot) {
        val texts = buildList {
            add(snap.readiness.headline)
            add(snap.readiness.subtitle)
            addAll(snap.readiness.contributors.flatMap { listOf(it.label, it.valueText, it.detail) })
            add(snap.sleep.headline)
            add(snap.sleep.subtitle)
            addAll(snap.sleep.contributors.flatMap { listOf(it.label, it.valueText, it.detail) })
            add(snap.activity.headline)
            add(snap.activity.subtitle)
            addAll(snap.activity.contributors.flatMap { listOf(it.label, it.valueText, it.detail) })
            add(snap.dailyFocus.tag)
            add(snap.dailyFocus.title)
            add(snap.dailyFocus.body)
            add(snap.dailyFocus.ctaLabel)
            add(snap.daytimeTimeline.methodNote)
            add(snap.symptomSummary)
            addAll(snap.vitals.flatMap { listOf(it.title, it.latestText, it.rangeText) })
        }
        val bannedWords = listOf("robust", "seamless", "leverage", "holistic", "actionable")
        for (text in texts) {
            assertFalse("Em dash found in: $text", text.contains('\u2014'))
            assertFalse("En dash found in: $text", text.contains('\u2013'))
            assertFalse("Double hyphen found in: $text", text.contains("--"))
            val lower = text.lowercase()
            for (word in bannedWords) {
                assertFalse("Banned AI word '$word' found in: $text", Regex("\\b$word\\b").containsMatchIn(lower))
            }
        }
    }
}
