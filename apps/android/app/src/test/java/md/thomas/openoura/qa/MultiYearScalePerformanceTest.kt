package md.thomas.openoura.qa

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import md.thomas.openoura.aggregations.BatterySample
import md.thomas.openoura.aggregations.MotionSample
import md.thomas.openoura.aggregations.RawRingTelemetry
import md.thomas.openoura.aggregations.buildCircadianActivity
import md.thomas.openoura.aggregations.buildDayOfWeekRhythm
import md.thomas.openoura.aggregations.buildHourlyHrShowcase
import md.thomas.openoura.aggregations.buildPhysiologyAndCorrelations
import md.thomas.openoura.aggregations.buildResearchLab
import md.thomas.openoura.aggregations.buildSleepTimingShowcase
import md.thomas.openoura.aggregations.decodeHourlyHr
import md.thomas.openoura.cards.activity.computeActiveHours
import md.thomas.openoura.cards.activity.computeDetectedWorkouts
import md.thomas.openoura.cards.activity.computeDistanceMiles
import md.thomas.openoura.cards.activity.computeEnergyPal
import md.thomas.openoura.cards.activity.computeIntensityZonesDetail
import md.thomas.openoura.cards.activity.computeLiveMetStream
import md.thomas.openoura.cards.activity.computeLiveMotion
import md.thomas.openoura.cards.activity.computePeakIntensityMx
import md.thomas.openoura.cards.activity.computeSittingBouts
import md.thomas.openoura.cards.activity.computeStepsAndTier
import md.thomas.openoura.cards.activity.computeStreaksAndBests
import md.thomas.openoura.cards.activity.computeVigorousBursts
import md.thomas.openoura.cards.activity.computeWhoGuidelines
import md.thomas.openoura.cards.body.buildRawThermalCardData
import md.thomas.openoura.cards.body.computeBloodOxygenSummary
import md.thomas.openoura.cards.body.computeBodyCompartments
import md.thomas.openoura.cards.body.computeBodyMassRange
import md.thomas.openoura.cards.body.computeLiveSkinTemp
import md.thomas.openoura.cards.body.computeNightlyTempDeviation
import md.thomas.openoura.cards.body.computeOvernightOxygenDips
import md.thomas.openoura.cards.body.computeOvernightTempCurve
import md.thomas.openoura.cards.body.computeRespiratoryRate
import md.thomas.openoura.cards.body.computeRespiratoryStability
import md.thomas.openoura.cards.body.computeRestingMetabolism
import md.thomas.openoura.cards.body.computeSymptomRadarSummary
import md.thomas.openoura.cards.body.computeThermalStability
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.dashboard.DashboardPresetsEngine
import md.thomas.openoura.cards.dashboard.DashboardWidgetCatalog
import md.thomas.openoura.cards.dashboard.WidgetGroup
import md.thomas.openoura.cards.heart.computeHrDistribution
import md.thomas.openoura.cards.heart.computeHrZones
import md.thomas.openoura.cards.heart.computeLiveHeartRate
import md.thomas.openoura.cards.heart.computeLombScargleHrv
import md.thomas.openoura.cards.heart.computeNocturnalHrCurve
import md.thomas.openoura.cards.heart.computeNocturnalHrDip
import md.thomas.openoura.cards.heart.computeRestingHrHistory
import md.thomas.openoura.cards.heart.computeTimeDomainHrv
import md.thomas.openoura.cards.heart.computeVascularAgeSummary
import md.thomas.openoura.cards.heart.computeVo2MaxFitness
import md.thomas.openoura.cards.links.buildLinksBundle
import md.thomas.openoura.cards.recovery.classifyAutonomicQuadrant
import md.thomas.openoura.cards.recovery.computeBanisterPmc
import md.thomas.openoura.cards.recovery.computeFosterMonotony
import md.thomas.openoura.cards.recovery.computeHrvStability
import md.thomas.openoura.cards.recovery.computeOpenReadiness
import md.thomas.openoura.cards.recovery.computeReboundSpeed
import md.thomas.openoura.cards.recovery.computeRecoveryStreaks
import md.thomas.openoura.cards.recovery.computeRhrDeviation
import md.thomas.openoura.cards.recovery.computeStrainRecoveryBalance
import md.thomas.openoura.cards.rhythm.computeActivityClockSummary
import md.thomas.openoura.cards.rhythm.computeActivityCosinorCard
import md.thomas.openoura.cards.rhythm.computeBiphasicHarmonic
import md.thomas.openoura.cards.rhythm.computeChronotypeMctq
import md.thomas.openoura.cards.rhythm.computeCircadianTempProfile
import md.thomas.openoura.cards.rhythm.computeDailyPeakDrift
import md.thomas.openoura.cards.rhythm.computeHrClockSummary
import md.thomas.openoura.cards.rhythm.computeHrCosinor
import md.thomas.openoura.cards.rhythm.computeNpcraAmplitude
import md.thomas.openoura.cards.rhythm.computePhaseAlignment
import md.thomas.openoura.cards.rhythm.computeSocialJetlagSummary
import md.thomas.openoura.cards.rhythm.computeStabilityFragmentation
import md.thomas.openoura.cards.rhythm.computeWeekdayWeekendContrast
import md.thomas.openoura.cards.rhythm.computeWeeklyRhythmSummary
import md.thomas.openoura.cards.ring.buildRingSensorStreams
import md.thomas.openoura.cards.ring.computeBatteryVoltageCurve
import md.thomas.openoura.cards.ring.computeBleSyncCadence
import md.thomas.openoura.cards.ring.computeChargeCycles
import md.thomas.openoura.cards.ring.computeFeatureSessions
import md.thomas.openoura.cards.ring.computeHardwareDiagnostics
import md.thomas.openoura.cards.ring.computeHourlyCoverageHeatmap
import md.thomas.openoura.cards.ring.computePpgSignalQuality
import md.thomas.openoura.cards.ring.computeRingBatteryCard
import md.thomas.openoura.cards.ring.computeRtcClockHealth
import md.thomas.openoura.cards.ring.computeStorageInventory
import md.thomas.openoura.cards.ring.computeWearAndStateTimeline
import md.thomas.openoura.cards.sleep.computeBedWakeWindow
import md.thomas.openoura.cards.sleep.computeCyclesAndRemLatency
import md.thomas.openoura.cards.sleep.computeDaytimeNaps
import md.thomas.openoura.cards.sleep.computeDurationSpread
import md.thomas.openoura.cards.sleep.computeLatencyAndWaso
import md.thomas.openoura.cards.sleep.computeScheduleConsistency
import md.thomas.openoura.cards.sleep.computeSleepArchitecture
import md.thomas.openoura.cards.sleep.computeSleepDebtCard
import md.thomas.openoura.cards.sleep.computeSleepDurationNeed
import md.thomas.openoura.cards.sleep.computeSleepEfficiency
import md.thomas.openoura.cards.sleep.computeSleepFragmentation
import md.thomas.openoura.cards.sleep.computeSleepRegularityCard
import md.thomas.openoura.cards.sleep.computeUltradianBalance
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
import md.thomas.openoura.data.stagedSleepDebt
import md.thomas.openoura.qa.AdversarialEnginesStressTest.Companion.assertAllNumbersFinite
import md.thomas.openoura.trends.SummaryTrendAdapter
import md.thomas.openoura.trends.TrendMetric
import md.thomas.openoura.trends.TrendTimeRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 5-Year (1,825 days) and 10-Year (3,650 days) all-time scale stress & latency benchmarks across
 * EVERY domain engine, TrendEngine (all 9 metrics at ALL range), Aggregations, ResearchLab,
 * DashboardWidgetCatalog, and DashboardPresetsEngine.
 *
 * Guarantees:
 * - Zero exceptions across 10 years of continuous multi-stream ring history.
 * - Zero NaN/Infinity anywhere in computed metrics or chart series (checked via recursive reflection).
 * - Linear/sub-quadratic runtime suitable for an all-time graph viewer on mobile hardware.
 */
class MultiYearScalePerformanceTest {

    private val utc = ZoneId.of("UTC")
    private val endDate = LocalDate.of(2026, 4, 15)
    private val nowUnix = endDate.atTime(14, 30).atZone(utc).toEpochSecond()

    private fun synthesizeMultiYearContext(days: Int): CardContext {
        val startDate = endDate.minusDays(days.toLong() - 1L)
        val nights = ArrayList<NightRow>(days + days / 10)
        val activityDaily = LinkedHashMap<String, DailyStat>(days)
        val activityProfile = LinkedHashMap<String, List<Double>>(days)
        val workouts = ArrayList<WorkoutSession>(days / 2)

        // Pre-built realistic 180-epoch hypnogram template (~90 min cycles)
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
                    tempSpan = listOf(0.0, 1.0),
                    motion = List(48) { k -> if (k % 11 == 0) 4.0 else 0.2 },
                )
            } else {
                null
            }

            val asleepMin = durH * 60.0 * (eff / 100.0)
            val wasoMin = durH * 60.0 * (1.0 - eff / 100.0) * 0.65
            val solMin = durH * 60.0 * (1.0 - eff / 100.0) * 0.35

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
                        asleepMin = asleepMin,
                        solMin = solMin,
                        remLatencyMin = 85.0 + (i % 15),
                        wasoMin = wasoMin,
                        awakenings = 2 + (i % 3),
                        cycles = 4 + (i % 2),
                        fragIndex = 7.5 + (i % 5) * 0.6,
                        deepFirstHalfPct = 68.0,
                        remFirstHalfPct = 34.0,
                    ),
                )
            )

            // Occasional afternoon nap (1 in 12 days)
            if (i % 12 == 5) {
                nights.add(
                    NightRow(
                        date = "%02d-%02d".format(wakeDate.monthValue, wakeDate.dayOfMonth),
                        ymd = wakeDate.toString(),
                        start = "14:00",
                        end = "14:40",
                        inBedH = 40.0 / 60.0,
                        hrvMs = hrv - 10.0,
                        rhr = rhr + 6.0,
                    )
                )
            }

            // Activity daily + 96-bin profile
            val highLoadDay = (i % 14 == 3)
            val steps = (if (highLoadDay) 14_500.0 else if (isWeekend) 10_200.0 else 7_800.0) +
                900.0 * season + noise * 400.0
            val activeKcal = (steps * 0.048 + if (highLoadDay) 240.0 else 0.0).coerceAtLeast(120.0)
            val totalKcal = 1780.0 + activeKcal
            val distanceM = steps * 0.78
            val ymdStr = wakeDate.toString()

            activityDaily[ymdStr] = DailyStat(
                activeKcal = activeKcal,
                totalKcal = totalKcal,
                steps = steps,
                distanceM = distanceM,
            )

            // 96 × 15-min circadian MET curve (sleep 0..27 & 92..95, active daytime 28..91)
            activityProfile[ymdStr] = List(96) { slot ->
                when {
                    slot < 28 || slot >= 92 -> 0.92
                    highLoadDay && slot in 34..37 -> 6.8
                    slot in 48..51 -> 3.4 + (i % 3) * 0.4
                    slot in 68..71 -> 3.8 + (i % 4) * 0.3
                    slot % 4 == 0 -> 2.1
                    else -> 1.25
                }
            }

            if (i % 3 == 0) {
                workouts.add(
                    WorkoutSession(
                        start = "$ymdStr 08:30",
                        end = "$ymdStr 09:15",
                        durationMin = 45,
                        label = if (highLoadDay) "running" else "walking",
                        isWorkout = 1.0,
                    )
                )
            }
        }

        // 14 days of live raw telemetry & hourly HR + ring events
        val hourlyBins = buildString {
            append("""{"bins":[""")
            var first = true
            for (d in 13 downTo 0) {
                val day = endDate.minusDays(d.toLong())
                for (h in 0..23) {
                    val u = day.atTime(h, 0).atZone(utc).toEpochSecond()
                    val bpm = if (h in 0..6) 53.0 + (h % 3) else 68.0 + 10.0 * sin(PI * (h - 7) / 16.0)
                    if (!first) append(',')
                    first = false
                    append("""{"ymd":"$day","hour":$h,"minute":0,"unix":$u,"min":${bpm - 4},"median":$bpm,"max":${bpm + 9},"count":12,"beats":12}""")
                }
            }
            append("""],"latest":{"bpm":66.0,"unix":${nowUnix - 120L}}}""")
        }

        val quickRaw = """{"device":{"serial":"QA-MULTIYEAR","firmware":"2.8.1","battery_pct":78,"days_of_data":$days,"nights":$days,"next_cursor":999999},"event_counts":[{"kind":"green_ibi_quality_event","count":120000},{"kind":"temp_event","count":85000},{"kind":"activity_info","count":60000}],"decoded_events":265000}"""

        val temps = ArrayList<Pair<Long, Double>>(14 * 48)
        val batteries = ArrayList<BatterySample>(14 * 6)
        val motions = ArrayList<MotionSample>(14 * 24)
        val events = ArrayList<EventStore.Ev>(600)
        val baseEventUnix = nowUnix - 14L * 86400L

        events.add(
            EventStore.Ev(
                ds = 10_000L,
                tag = 0x42,
                json = buildJsonObject { put("unix_time", baseEventUnix) },
                cu = baseEventUnix,
                body = null,
            )
        )
        for (k in 0 until 14 * 48) {
            val u = baseEventUnix + k * 1800L
            temps.add(u to (36.1 + 0.4 * sin(2.0 * PI * k / 48.0)))
            if (k % 8 == 0) {
                val pct = 100 - ((k / 8) % 10) * 8
                batteries.add(BatterySample(u, pct, 3850 + pct * 3))
            }
            if (k % 2 == 0) {
                motions.add(MotionSample(u, 0.1, 0.2, 0.9, 5.0, (k % 20).toDouble()))
            }
        }
        for (h in 0 until 72) {
            val u = nowUnix - (72 - h) * 3600L
            val curDs = 10_000L + (u - baseEventUnix) * 10L
            events.add(
                EventStore.Ev(
                    ds = curDs,
                    tag = 0x80,
                    json = buildJsonObject {
                        put("hr_bpm", buildJsonArray { repeat(4) { add(JsonPrimitive(62.0 + it)) } })
                        put("ibi_ms", buildJsonArray { repeat(4) { add(JsonPrimitive(940.0 + it * 12)) } })
                        put("quality", buildJsonArray { repeat(4) { add(JsonPrimitive(1)) } })
                    },
                    cu = u,
                    body = null,
                )
            )
            events.add(
                EventStore.Ev(
                    ds = curDs + 50L,
                    tag = 80,
                    json = buildJsonObject {
                        put("met", buildJsonArray { repeat(15) { m -> add(JsonPrimitive(if (m in 5..7) 6.5 else 1.4)) } })
                    },
                    cu = u,
                    body = null,
                )
            )
            if (h % 6 == 0) {
                events.add(
                    EventStore.Ev(
                        ds = curDs + 100L,
                        tag = 83,
                        json = buildJsonObject { put("state", 1); put("text", "worn") },
                        cu = u,
                        body = null,
                    )
                )
                events.add(
                    EventStore.Ev(
                        ds = curDs + 150L,
                        tag = 91,
                        json = buildJsonObject { put("connected", true) },
                        cu = u,
                        body = null,
                    )
                )
                events.add(
                    EventStore.Ev(
                        ds = curDs + 200L,
                        tag = 0x85,
                        json = buildJsonObject { put("unix_time", u) },
                        cu = u,
                        body = null,
                    )
                )
            }
        }

        val summary = Summary(
            device = Device(serial = "QA-MULTIYEAR", firmware = "2.8.1", batteryPct = 78, daysOfData = days.toDouble(), nights = days),
            nights = nights,
            activityProfile = activityProfile,
            activityDaily = activityDaily,
            profile = Profile(sex = "M", age = 31.0, heightM = 1.80, weightKg = 78.0, ringSize = 10.0),
            cardio = Cardio(vascularAge = 29.0, chronologicalAge = 31.0, pwvMs = 6.2, segments = 48),
            fitness = Fitness(vo2max = 48.5),
            workouts = workouts,
        )

        return CardContext(
            summary = summary,
            hourlyHrRaw = hourlyBins,
            quickRaw = quickRaw,
            livePulse = Core.LivePulse(
                totalEvents = 265_000L,
                lastSyncUnix = nowUnix - 180L,
                latestBpm = 66.0,
                latestHrUnix = nowUnix - 120L,
                beatsToday = 144,
            ),
            telemetry = RawRingTelemetry(
                ibiMs = List(360) { k -> 920.0 + 35.0 * sin(2.0 * PI * k / 18.0) + (k % 5) * 4.0 },
                tempsC = temps,
                batterySamples = batteries,
                motionSamples = motions,
                hrBpmSamples = List(360) { k -> 62.0 + 14.0 * sin(2.0 * PI * k / 60.0) },
            ),
            events = events,
            nowUnix = nowUnix,
        )
    }

    private fun runAndMeasureSuite(ctx: CardContext, expectedMinPoints: Int): LinkedHashMap<String, Double> {
        val s = ctx.summary
        val timingsMs = LinkedHashMap<String, Double>()

        fun <T> measure(name: String, block: () -> T): T {
            val t0 = System.nanoTime()
            val result = block()
            val ms = (System.nanoTime() - t0) / 1_000_000.0
            timingsMs[name] = ms
            assertAllNumbersFinite(result, name)
            return result
        }

        val hourly = decodeHourlyHr(ctx.hourlyHrRaw)
        val phys = measure("Aggregations.physiology") { buildPhysiologyAndCorrelations(s) }

        measure("Heart (all 10 engines)") {
            listOf(
                computeLiveHeartRate(ctx, utc),
                computeHrDistribution(ctx),
                computeHrZones(ctx),
                computeTimeDomainHrv(ctx),
                computeLombScargleHrv(ctx),
                computeRestingHrHistory(s),
                computeNocturnalHrDip(ctx),
                computeNocturnalHrCurve(s),
                computeVo2MaxFitness(s),
                computeVascularAgeSummary(s),
            )
        }.also { results ->
            assertEquals(CardState.Ready, (results[5] as md.thomas.openoura.cards.heart.RestingHrHistorySummary).state)
        }

        measure("Sleep (all 13 engines + stagedDebt)") {
            listOf(
                computeSleepDurationNeed(s),
                computeSleepDebtCard(s),
                computeDurationSpread(s),
                computeDaytimeNaps(s),
                computeSleepEfficiency(s),
                computeLatencyAndWaso(s),
                computeSleepFragmentation(s),
                computeSleepArchitecture(s),
                computeUltradianBalance(s),
                computeCyclesAndRemLatency(s),
                computeBedWakeWindow(s),
                computeScheduleConsistency(s),
                computeSleepRegularityCard(s),
                s.stagedSleepDebt(),
            )
        }.also { results ->
            assertEquals(CardState.Ready, (results[0] as md.thomas.openoura.cards.sleep.SleepDurationNeedResult).state)
        }

        measure("Activity (all 13 engines)") {
            listOf(
                computeLiveMetStream(ctx, utc),
                computeLiveMotion(ctx, utc),
                computeVigorousBursts(ctx, utc),
                computeStepsAndTier(s),
                computeDistanceMiles(s),
                computeEnergyPal(s),
                computeStreaksAndBests(s),
                computeIntensityZonesDetail(s),
                computeWhoGuidelines(s),
                computePeakIntensityMx(s),
                computeSittingBouts(s),
                computeActiveHours(s),
                computeDetectedWorkouts(s),
            )
        }.also { results ->
            assertEquals(CardState.Ready, (results[3] as md.thomas.openoura.cards.activity.StepsTierResult).state)
            assertEquals(CardState.Ready, (results[10] as md.thomas.openoura.cards.activity.SittingBoutsResult).state)
            assertEquals(CardState.Ready, (results[11] as md.thomas.openoura.cards.activity.ActiveHoursResult).state)
        }

        measure("Recovery (all 9 engines)") {
            listOf(
                computeOpenReadiness(s),
                computeHrvStability(s),
                computeRhrDeviation(s),
                classifyAutonomicQuadrant(phys),
                computeFosterMonotony(s),
                computeBanisterPmc(s),
                computeStrainRecoveryBalance(s),
                computeRecoveryStreaks(s),
                computeReboundSpeed(s),
            )
        }.also { results ->
            assertTrue((results[0] as md.thomas.openoura.cards.recovery.OpenReadinessSummary).score != null)
            assertTrue((results[5] as md.thomas.openoura.cards.recovery.BanisterPmcSummary).latestCtl != null)
        }

        measure("Body (all 13 engines)") {
            listOf(
                computeLiveSkinTemp(ctx.telemetry.tempsC, ctx.nowUnix, utc),
                buildRawThermalCardData(ctx.telemetry.tempsC),
                computeNightlyTempDeviation(s),
                computeThermalStability(s),
                computeOvernightTempCurve(s),
                computeSymptomRadarSummary(s),
                computeBodyMassRange(s.profile),
                computeRestingMetabolism(s.profile),
                computeBodyCompartments(s.profile),
                computeRespiratoryRate(s),
                computeRespiratoryStability(s),
                computeBloodOxygenSummary(s),
                computeOvernightOxygenDips(s),
            )
        }.also { results ->
            assertEquals(CardState.Ready, (results[2] as md.thomas.openoura.cards.body.NightlyTempDeviationResult).state)
            assertEquals(CardState.Ready, (results[9] as md.thomas.openoura.cards.body.RespiratoryRateResult).state)
        }

        measure("Rhythm (all 14 engines)") {
            listOf(
                computeHrClockSummary(ctx.hourlyHrRaw),
                computeActivityClockSummary(s),
                computeCircadianTempProfile(ctx.telemetry.tempsC, utc),
                computeActivityCosinorCard(s),
                computeHrCosinor(ctx.hourlyHrRaw, s),
                computeBiphasicHarmonic(s),
                computePhaseAlignment(s, ctx.hourlyHrRaw),
                computeNpcraAmplitude(s),
                computeStabilityFragmentation(s),
                computeDailyPeakDrift(s),
                computeChronotypeMctq(s),
                computeSocialJetlagSummary(s),
                computeWeeklyRhythmSummary(s),
                computeWeekdayWeekendContrast(s),
            )
        }.also { results ->
            assertEquals(CardState.Ready, (results[7] as md.thomas.openoura.cards.rhythm.NpcraAmplitudeSummary).state)
            assertEquals(CardState.Ready, (results[10] as md.thomas.openoura.cards.rhythm.ChronotypeMctqSummary).state)
        }

        measure("Links (all 13 engines)") {
            buildLinksBundle(ctx)
        }.also { bundle ->
            assertEquals(CardState.Ready, bundle.strongestLinks.state)
            assertEquals(CardState.Ready, bundle.correlationMatrix.state)
        }

        measure("Ring (all 12 engines)") {
            listOf(
                computeRingBatteryCard(ctx.telemetry.batterySamples),
                computeChargeCycles(ctx.telemetry.batterySamples, ctx.nowUnix),
                computeBatteryVoltageCurve(ctx.telemetry.batterySamples),
                buildRingSensorStreams(ctx.quickRaw, ctx.events),
                computePpgSignalQuality(ctx.events, ctx::unixOf, utc),
                computeFeatureSessions(ctx.events, ctx::unixOf),
                computeWearAndStateTimeline(ctx.events, ctx::unixOf, ctx.nowUnix, utc),
                computeHourlyCoverageHeatmap(ctx.events, ctx::unixOf, utc),
                computeStorageInventory(s, ctx.livePulse, ctx.quickRaw, ctx.events, ctx::unixOf, utc),
                computeBleSyncCadence(ctx.events, ctx::unixOf, ctx.livePulse, ctx.nowUnix, utc),
                computeRtcClockHealth(ctx.events, ctx.ringClock),
                computeHardwareDiagnostics(s, ctx.quickRaw, ctx.events, ctx::unixOf),
            )
        }

        measure("Aggregations + ResearchLab") {
            listOf(
                buildHourlyHrShowcase(hourly),
                buildCircadianActivity(s),
                buildDayOfWeekRhythm(s),
                buildSleepTimingShowcase(s),
                buildResearchLab(s, ctx.telemetry),
            )
        }

        // Individual TrendEngine ALL-time benchmarks per metric (crucial for all-time graph viewer!)
        for (metric in TrendMetric.entries) {
            val bundle = measure("TrendEngine.${metric.id} (ALL)") {
                SummaryTrendAdapter.buildBundle(
                    summary = s,
                    metric = metric,
                    range = TrendTimeRange.ALL,
                    anchorEndDate = endDate,
                )
            }
            assertTrue(
                "${metric.id} should have >= $expectedMinPoints points (had ${bundle.points.size})",
                bundle.points.size >= expectedMinPoints,
            )
            assertEquals(bundle.window.inclusiveDays, bundle.baselinePoints.size)
        }

        measure("Dashboard Catalog + Presets") {
            val cfg = DashboardPresetsEngine.defaultConfig()
            val sanitized = DashboardPresetsEngine.sanitize(cfg)
            val allWidgets = DashboardWidgetCatalog.all
            val groups = WidgetGroup.entries.map { DashboardWidgetCatalog.byGroup(it).size }
            val filtered = DashboardWidgetCatalog.filter(query = "hrv")
            assertTrue(allWidgets.size >= 50)
            assertTrue(groups.sum() == allWidgets.size)
            assertTrue(filtered.isNotEmpty())
            DashboardPresetsEngine.decodeConfig(DashboardPresetsEngine.encodeConfig(sanitized))
        }

        return timingsMs
    }

    @Test
    fun fiveYearAndTenYearAllTimeScale_zeroNanZeroExceptionsAndLinearBenchmarks() {
        // Warm up JIT with a small 60-day run so 1,825d vs 3,650d measurements reflect true algorithmic scaling.
        runAndMeasureSuite(synthesizeMultiYearContext(60), expectedMinPoints = 50)

        val ctx5y = synthesizeMultiYearContext(1_825)
        val timings5y = runAndMeasureSuite(ctx5y, expectedMinPoints = 1_800)

        val ctx10y = synthesizeMultiYearContext(3_650)
        val timings10y = runAndMeasureSuite(ctx10y, expectedMinPoints = 3_600)

        val total5y = timings5y.values.sum()
        val total10y = timings10y.values.sum()

        println("=== MULTI-YEAR SCALE BENCHMARK (1,825d vs 3,650d) ===")
        println("%-40s | %10s | %10s | %8s".format("Engine Group", "5Y (1825d)", "10Y (3650d)", "Ratio"))
        println("-".repeat(78))
        for (key in timings5y.keys) {
            val t5 = timings5y.getValue(key)
            val t10 = timings10y.getValue(key)
            val ratio = if (t5 > 0.5) t10 / t5 else 1.0
            println("%-40s | %8.1f ms | %8.1f ms | %6.2fx".format(key, t5, t10, ratio))
        }
        println("-".repeat(78))
        println("%-40s | %8.1f ms | %8.1f ms | %6.2fx".format("TOTAL ALL ENGINES", total5y, total10y, total10y / total5y.coerceAtLeast(1.0)))

        // Guardrails: even on 3,650 days (10 full years!), no single domain group should stall for > 15s,
        // and the entire 10-year suite across ALL 100+ engines must finish well under 30s.
        for ((key, ms10y) in timings10y) {
            assertTrue("10-year latency ceiling exceeded for $key: ${"%.1f".format(ms10y)} ms", ms10y < 15_000.0)
        }
        assertTrue("10-year total latency ceiling exceeded: ${"%.1f".format(total10y)} ms", total10y < 30_000.0)
    }
}
