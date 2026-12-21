package md.thomas.openoura.ui.nightspec

import md.thomas.openoura.AutoOpenSyncGate
import md.thomas.openoura.aggregations.BatterySample
import md.thomas.openoura.aggregations.RawRingTelemetry
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.Cardio
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.Device
import md.thomas.openoura.data.Fitness
import md.thomas.openoura.data.IllnessBiomarker
import md.thomas.openoura.data.IllnessResult
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.NightSeries
import md.thomas.openoura.data.Profile
import md.thomas.openoura.data.SleepDebtSummary
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.WorkoutSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class NightSpecMetricsEngineTest {

    private val utc = ZoneOffset.UTC
    private val fixedNowUnix = LocalDate.of(2026, 4, 15).atTime(14, 30).toEpochSecond(utc)

    @Test
    fun emptySummaryDegradesCleanlyWithHonestCalibratingStates() {
        val ctx = CardContext(summary = Summary(), nowUnix = fixedNowUnix)
        val snap = buildNightSpecSnapshot(ctx, selectedDay = null, nowHour = 10, zone = utc)

        assertFalse(snap.hasAnyData)
        assertNull(snap.selectedDay)
        assertTrue(snap.availableDays.isEmpty())

        assertNull(snap.readiness.score)
        assertEquals(NightSpecScoreTier.CALIBRATING, snap.readiness.tier)
        assertNull(snap.sleep.score)
        assertEquals(NightSpecScoreTier.CALIBRATING, snap.sleep.tier)
        assertNull(snap.activity.score)
        assertEquals(NightSpecScoreTier.CALIBRATING, snap.activity.tier)

        assertEquals("Calibrating (Day 0 of 14)", snap.symptomStress.symptomCalibration.label)
        assertEquals("Calibrating (Day 0 of 5)", snap.symptomStress.stressCalibration.label)
        assertEquals("Calibrating (Day 0 of 14)", snap.symptomStress.resilienceCalibration.label)
        assertEquals("Calibrating (Day 0 of 14)", snap.myHealth.cvaCalibration.label)
        assertEquals("Calibrating (Day 0 of 5)", snap.myHealth.sleepDebtCalibration.label)

        assertEquals(5, snap.insightPages.size)
        assertNoDisallowedCopy(snap)
    }

    @Test
    fun readinessContributorsFollowExactThreeSpecGroupsAndValid1To100Filter() {
        assertNull(NightSpecScoreTier.sanitizeScore1To100(null))
        assertNull(NightSpecScoreTier.sanitizeScore1To100(0))
        assertNull(NightSpecScoreTier.sanitizeScore1To100(-5))
        assertNull(NightSpecScoreTier.sanitizeScore1To100(101))
        assertEquals(1, NightSpecScoreTier.sanitizeScore1To100(1))
        assertEquals(100, NightSpecScoreTier.sanitizeScore1To100(100))

        val base = LocalDate.of(2026, 4, 1)
        val nights = (0 until 14).map { i ->
            richNight(
                wakeDate = base.plusDays(i.toLong()),
                hrv = 60.0 + (i % 4) * 2.0,
                rhr = 50.0 + (i % 3),
                tempC = 35.9,
                spo2 = 97.8,
                breath = 14.4,
            )
        }
        val latestDay = base.plusDays(13).toString()
        val ctx = CardContext(summary = Summary(nights = nights), nowUnix = fixedNowUnix)
        val snap = buildNightSpecSnapshot(ctx, selectedDay = latestDay, nowHour = 9, zone = utc)

        assertNotNull(snap.readiness.score)
        assertTrue(snap.readiness.score!! in 1..100)

        val byGroup = snap.readiness.contributors.groupBy { it.group }
        assertEquals(
            listOf("HRV balance", "Resting heart rate", "Time in recovery state"),
            byGroup[ReadinessContributorGroupKind.RECOVERY]?.map { it.label },
        )
        assertEquals(
            listOf("Total sleep", "Restorative sleep", "Time awake", "Sleep fragmentation"),
            byGroup[ReadinessContributorGroupKind.SLEEP]?.map { it.label },
        )
        assertEquals(
            listOf("Body temperature", "Respiratory rate", "Nighttime breathing"),
            byGroup[ReadinessContributorGroupKind.BODY_BALANCE]?.map { it.label },
        )
        assertTrue(snap.readiness.contributors.all { it.score == null || it.score in 1..100 })
        assertNoDisallowedCopy(snap)
    }

    @Test
    fun activityAndOxygenReportHonestUncalibratedBadgesWithoutFakeStepTotals() {
        val day = "2026-04-15"
        val profile96 = List(96) { slot -> if (slot in 40..52) 3.4 else 0.2 }
        val summary = Summary(
            nights = listOf(richNight(LocalDate.parse(day), hrv = 58.0, rhr = 52.0, tempC = 35.9, spo2 = 93.1, breath = 14.2)),
            activityDaily = mapOf(day to DailyStat(activeKcal = 340.0, totalKcal = 2150.0, steps = null, distanceM = null)),
            activityProfile = mapOf(day to profile96),
            profile = Profile(sex = "M", age = 31.0, heightM = 1.80, weightKg = 78.0),
        )
        val ctx = CardContext(summary = summary, nowUnix = fixedNowUnix)
        val snap = buildNightSpecSnapshot(ctx, selectedDay = day, nowHour = 13, zone = utc)

        // Null steps must never fabricate 0 steps and must show the honest uncalibrated badge.
        assertNull(snap.activityDetail.steps)
        assertTrue(snap.activityDetail.stepsUncalibrated)
        assertEquals("Uncalibrated / Raw Step Features Recorded", snap.activityDetail.stepsHonestyBadge)

        // SpO2 must carry the explicit Uncalibrated badge.
        assertTrue(snap.oxygenBreathing.spo2Uncalibrated)
        assertEquals("Uncalibrated", snap.oxygenBreathing.spo2TrustBadge)

        // VO2max without sensor fitness entry computes honest Jackson age/weight estimate.
        assertNotNull(snap.myHealth.vo2MaxValue)
        assertTrue(snap.myHealth.vo2MaxIsJacksonEstimate)
        assertEquals("Estimate · Jackson Age/Weight Model", snap.myHealth.vo2MaxProvenanceBadge)
        assertNoDisallowedCopy(snap)
    }

    @Test
    fun full14DayDatasetPopulatesBedtimeAdherenceMyHealthAndTimeline() {
        val base = LocalDate.of(2026, 4, 1)
        val nights = (0 until 14).map { i ->
            richNight(
                wakeDate = base.plusDays(i.toLong()),
                hrv = 62.0 + (i % 5),
                rhr = 49.0 + (i % 2),
                tempC = 36.0,
                spo2 = 98.0,
                breath = 14.1,
                startHm = if (i % 4 == 0) "00:35" else "23:10",
            )
        }
        val latestDay = base.plusDays(13).toString()
        val activityDaily = (0 until 14).associate { i ->
            base.plusDays(i.toLong()).toString() to DailyStat(activeKcal = 450.0, totalKcal = 2300.0, steps = 8900.0, distanceM = 6900.0)
        }
        val activityProfile = (0 until 14).associate { i ->
            base.plusDays(i.toLong()).toString() to List(96) { s -> if (s in 48..55) 4.0 else 0.25 }
        }
        val hourlyJson = """
            {
              "bins": [
                {"ymd":"$latestDay","hour":9,"minute":0,"unix":1776243600,"count":12,"beats":12,"min":54.0,"median":57.0,"max":61.0},
                {"ymd":"$latestDay","hour":12,"minute":0,"unix":1776254400,"count":16,"beats":16,"min":88.0,"median":102.0,"max":118.0}
              ],
              "latest": {"bpm": 61.0, "unix": 1776262800}
            }
        """.trimIndent()
        val summary = Summary(
            device = Device(serial = "NS-01", firmware = "3.0.0", batteryPct = 78, syncedHm = "08:20"),
            nights = nights,
            activityDaily = activityDaily,
            activityProfile = activityProfile,
            profile = Profile(sex = "M", age = 32.0, heightM = 1.81, weightKg = 77.0),
            cardio = Cardio(vascularAge = 29.5, chronologicalAge = 32.0, pwvMs = 5.9, segments = 42),
            fitness = Fitness(vo2max = 48.5),
            sleepDebt = SleepDebtSummary(debtMin = 35.0, valid = true, needH = 7.9, validDays = 14, state = "low"),
            symptoms = IllnessResult(
                available = true,
                status = "MINOR_SIGNS",
                trafficLight = "MINOR_SIGNS",
                score = 0.45,
                decision = 1,
                date = latestDay,
                daysWithData = 14,
                biomarkers = listOf(IllnessBiomarker("TemperatureDeviation", 0.5, -0.3, 0.3, true, "ELEVATED")),
            ),
            workouts = listOf(WorkoutSession("$latestDay 12:00", "$latestDay 12:40", 40, "running", 1.0)),
        )
        val ctx = CardContext(
            summary = summary,
            hourlyHrRaw = hourlyJson,
            livePulse = Core.LivePulse(totalEvents = 12_000L, latestBpm = 61.0, latestHrUnix = fixedNowUnix - 90L),
            telemetry = RawRingTelemetry(batterySamples = listOf(BatterySample(fixedNowUnix, 78))),
            nowUnix = fixedNowUnix,
        )

        val snap = buildNightSpecSnapshot(ctx, selectedDay = latestDay, nowHour = 14, zone = utc)

        assertTrue(snap.hasAnyData)
        assertEquals(78, snap.batteryPct)
        assertTrue(snap.symptomStress.symptomCalibration.calibrated)
        assertEquals("Minor signs detected", snap.symptomStress.symptomStatusLabel)
        assertTrue(snap.symptomStress.resilienceCalibration.calibrated)

        assertTrue(snap.myHealth.cvaCalibration.calibrated)
        assertTrue(snap.myHealth.cvaComparisonLabel.startsWith("Below"))
        assertEquals(14, snap.myHealth.bedtimeNights.size)
        assertNotNull(snap.myHealth.bedtimeAdherenceHitRatePct)
        assertNotNull(snap.myHealth.sleepRegularityScore)
        assertEquals(5, snap.myHealth.typicalRanges.size)
        assertTrue(snap.timelineEvents.size >= 2)
        assertNoDisallowedCopy(snap)
    }

    @Test
    fun historicalDaySelectionSlicesCausallyAndCorruptInputsRemainFinite() {
        val base = LocalDate.of(2026, 4, 1)
        val nights = (0 until 12).map { i ->
            richNight(
                wakeDate = base.plusDays(i.toLong()),
                hrv = if (i < 4) 48.0 else 88.0,
                rhr = 52.0,
                tempC = 35.8,
                spo2 = 98.0,
                breath = 14.0,
            )
        }
        val earlierDay = base.plusDays(3).toString()
        val snapEarlier = buildNightSpecSnapshot(
            ctx = CardContext(summary = Summary(nights = nights), nowUnix = fixedNowUnix),
            selectedDay = earlierDay,
            nowHour = 9,
            zone = utc,
        )
        assertEquals(earlierDay, snapEarlier.selectedDay)
        assertNull(snapEarlier.readiness.score)
        assertEquals("Calibrating (Day 4 of 8)", snapEarlier.readiness.calibration.label)

        // Corrupt NaN / Infinity stress check
        val corruptSummary = Summary(
            nights = listOf(
                NightRow(
                    ymd = "2026-04-14",
                    start = "23:00",
                    end = "07:00",
                    inBedH = Double.NaN,
                    hrvMs = Double.POSITIVE_INFINITY,
                    rhr = Double.NEGATIVE_INFINITY,
                    skinTemp = Double.NaN,
                    spo2Mean = Double.NaN,
                    breathRate = -5.0,
                    efficiency = 0.0,
                    stages = listOf(-1, 99),
                    series = NightSeries(hr = listOf(Double.NaN), motion = listOf(Double.POSITIVE_INFINITY)),
                )
            ),
            activityDaily = mapOf("2026-04-15" to DailyStat(steps = Double.NaN, activeKcal = Double.POSITIVE_INFINITY)),
            activityProfile = mapOf("2026-04-15" to listOf(Double.NaN, -3.0, Double.POSITIVE_INFINITY)),
        )
        val snapCorrupt = buildNightSpecSnapshot(
            ctx = CardContext(summary = corruptSummary, hourlyHrRaw = "{bad", nowUnix = fixedNowUnix),
            selectedDay = "2026-04-15",
            nowHour = 12,
            zone = utc,
        )
        assertTrue(snapCorrupt.temperature.rampPosition01.isFinite())
        assertNoDisallowedCopy(snapCorrupt)
    }

    @Test
    fun autoOpenSyncGateEnforces90SecondCooldownAndKeyRequirement() {
        val t0 = 1_000_000L
        assertFalse(
            AutoOpenSyncGate.shouldTrigger(
                hasValidRingKey = false,
                syncAlreadyRunning = false,
                nowMs = t0,
                lastAutoAttemptMs = null,
                lastFinishedSyncMs = null,
            )
        )
        assertFalse(
            AutoOpenSyncGate.shouldTrigger(
                hasValidRingKey = true,
                syncAlreadyRunning = true,
                nowMs = t0,
                lastAutoAttemptMs = null,
                lastFinishedSyncMs = null,
            )
        )
        assertFalse(
            AutoOpenSyncGate.shouldTrigger(
                hasValidRingKey = true,
                syncAlreadyRunning = false,
                nowMs = t0 + 89_999L,
                lastAutoAttemptMs = null,
                lastFinishedSyncMs = t0,
            )
        )
        assertTrue(
            AutoOpenSyncGate.shouldTrigger(
                hasValidRingKey = true,
                syncAlreadyRunning = false,
                nowMs = t0 + 90_000L,
                lastAutoAttemptMs = null,
                lastFinishedSyncMs = t0,
            )
        )
    }

    private fun richNight(
        wakeDate: LocalDate,
        hrv: Double,
        rhr: Double,
        tempC: Double,
        spo2: Double,
        breath: Double,
        startHm: String = "23:05",
    ): NightRow {
        val onsetDate = if (startHm.startsWith("00")) wakeDate.toString() else wakeDate.minusDays(1).toString()
        val stages = buildList {
            repeat(6) { add(4) }
            repeat(35) { add(2) }
            repeat(35) { add(1) }
            repeat(40) { add(2) }
            repeat(35) { add(3) }
            repeat(29) { add(2) }
        }
        return NightRow(
            date = wakeDate.toString(),
            ymd = onsetDate,
            start = startHm,
            end = "07:05",
            inBedH = 8.0,
            hrvMs = hrv,
            rhr = rhr,
            skinTemp = tempC,
            spo2Mean = spo2,
            breathRate = breath,
            deepPct = 21.0,
            lightPct = 52.0,
            remPct = 22.0,
            wakePct = 5.0,
            efficiency = 91.0,
            stages = stages,
            series = NightSeries(
                hr = listOf(rhr + 7.0, rhr + 3.0, rhr, rhr + 1.0, rhr + 4.0),
                hrv = listOf(hrv - 4.0, hrv, hrv + 6.0, hrv + 2.0),
                spo2 = listOf(spo2, spo2 - 0.3, spo2 + 0.1, spo2),
                motion = listOf(0.2, 1.8, 0.1, 5.2, 0.3, 12.0),
            ),
        )
    }

    private fun assertNoDisallowedCopy(snap: NightSpecSnapshot) {
        val texts = buildList {
            add(snap.readiness.headline)
            add(snap.readiness.subtitle)
            addAll(snap.readiness.contributors.flatMap { listOf(it.label, it.valueText, it.detail) })
            add(snap.sleep.headline)
            add(snap.sleep.subtitle)
            addAll(snap.sleep.contributors.flatMap { listOf(it.label, it.valueText, it.detail) })
            add(snap.activity.headline)
            add(snap.activity.subtitle)
            add(snap.activityDetail.stepsHonestyBadge)
            add(snap.activityDetail.stepsHonestyDetail)
            add(snap.oxygenBreathing.spo2TrustBadge)
            add(snap.oxygenBreathing.spo2TrustNote)
            add(snap.oxygenBreathing.breathingSummary)
            add(snap.temperature.bandLabel)
            add(snap.symptomStress.symptomStatusLabel)
            add(snap.symptomStress.stressZonesSummary)
            add(snap.myHealth.cvaComparisonLabel)
            add(snap.myHealth.vo2MaxProvenanceBadge)
            add(snap.myHealth.vo2MaxSummary)
            addAll(snap.insightPages.flatMap { listOf(it.title, it.chartTitle, it.deltaHeadline, it.deltaDetail, it.hintText) })
        }
        val bannedWords = listOf("robust", "empirical", "seamless", "seamlessly", "leverage", "leveraging", "delve", "holistic", "actionable")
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
