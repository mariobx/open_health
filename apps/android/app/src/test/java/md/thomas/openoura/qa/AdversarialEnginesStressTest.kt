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
import md.thomas.openoura.aggregations.buildCircadianActivity
import md.thomas.openoura.aggregations.buildDayOfWeekRhythm
import md.thomas.openoura.aggregations.buildHourlyHrShowcase
import md.thomas.openoura.aggregations.buildPhysiologyAndCorrelations
import md.thomas.openoura.aggregations.buildResearchLab
import md.thomas.openoura.aggregations.buildSleepTimingShowcase
import md.thomas.openoura.aggregations.decodeHourlyHr
import md.thomas.openoura.aggregations.extractRawTelemetry
import md.thomas.openoura.aggregations.wrapClockHour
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
import md.thomas.openoura.cards.activity.resolveWakingWindow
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
import md.thomas.openoura.cards.heart.formatBpmRange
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
import md.thomas.openoura.data.IllnessBiomarker
import md.thomas.openoura.data.IllnessResult
import md.thomas.openoura.data.LatestVital
import md.thomas.openoura.data.NightMetrics
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.NightSeries
import md.thomas.openoura.data.Profile
import md.thomas.openoura.data.Sleep
import md.thomas.openoura.data.SleepDebtDay
import md.thomas.openoura.data.SleepDebtSummary
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Trend
import md.thomas.openoura.data.Vitals
import md.thomas.openoura.data.WorkoutSession
import md.thomas.openoura.data.clockLabel
import md.thomas.openoura.data.hourAfterWake
import md.thomas.openoura.data.stagedSleepDebt
import md.thomas.openoura.data.wakingActivityTimeline
import md.thomas.openoura.trends.BaselineConfig
import md.thomas.openoura.trends.SummaryTrendAdapter
import md.thomas.openoura.trends.TrendMetric
import md.thomas.openoura.trends.TrendTimeRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.lang.reflect.Modifier
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.IdentityHashMap

/**
 * Ruthless adversarial stress test suite hammering EVERY domain engine, TrendEngine,
 * AggregationsEngine, ResearchMetricsEngine, Sleep math, and EventStore.RingClock with:
 * - Empty DB (0 nights, 0 days, 0 samples)
 * - Day-1 sparse / partial ring data
 * - NaN / Infinity / -Infinity / negative / out-of-range / Long.MAX_VALUE extremes
 * - Malformed EventStore JSON shapes (arrays/objects where primitives are expected)
 * - Unsorted & duplicate timestamps/dates
 * - 23:59 -> 00:01 midnight crossings & equal start/end timestamps
 * - DST spring-forward & fall-back nights (`America/New_York`)
 * - Leap-day (`2028-02-29`) & year rollover (`2026-12-31` -> `2027-01-01`)
 */
class AdversarialEnginesStressTest {

    // ── Deep Reflective Finiteness Auditor ───────────────────────────────────────────────────

    internal companion object {
        fun assertAllNumbersFinite(root: Any?, rootLabel: String) {
            val visited = IdentityHashMap<Any, Boolean>()
            val failures = ArrayList<String>()

            fun walk(obj: Any?, path: String, depth: Int) {
                if (obj == null || depth > 24) return
                when (obj) {
                    is Double -> if (!obj.isFinite()) failures.add("$path = $obj")
                    is Float -> if (!obj.isFinite()) failures.add("$path = $obj")
                    is String, is Boolean, is Int, is Long, is Short, is Byte, is Char, is Enum<*> -> return
                    is DoubleArray -> obj.forEachIndexed { i, v ->
                        if (!v.isFinite()) failures.add("$path[$i] = $v")
                    }
                    is FloatArray -> obj.forEachIndexed { i, v ->
                        if (!v.isFinite()) failures.add("$path[$i] = $v")
                    }
                    is IntArray, is LongArray, is ByteArray, is BooleanArray, is CharArray, is ShortArray -> return
                    is Array<*> -> {
                        if (visited.put(obj, true) != null) return
                        obj.forEachIndexed { i, el -> walk(el, "$path[$i]", depth + 1) }
                    }
                    is Iterable<*> -> {
                        if (visited.put(obj, true) != null) return
                        var idx = 0
                        for (el in obj) {
                            walk(el, "$path[$idx]", depth + 1)
                            idx++
                        }
                    }
                    is Map<*, *> -> {
                        if (visited.put(obj, true) != null) return
                        for ((k, v) in obj) {
                            walk(k, "$path.key($k)", depth + 1)
                            walk(v, "$path[$k]", depth + 1)
                        }
                    }
                    is Pair<*, *> -> {
                        if (visited.put(obj, true) != null) return
                        walk(obj.first, "$path.first", depth + 1)
                        walk(obj.second, "$path.second", depth + 1)
                    }
                    is Triple<*, *, *> -> {
                        if (visited.put(obj, true) != null) return
                        walk(obj.first, "$path.first", depth + 1)
                        walk(obj.second, "$path.second", depth + 1)
                        walk(obj.third, "$path.third", depth + 1)
                    }
                    else -> {
                        val pkg = obj.javaClass.packageName
                        if (!pkg.startsWith("md.thomas.openoura.")) return
                        if (visited.put(obj, true) != null) return
                        var cls: Class<*>? = obj.javaClass
                        while (cls != null && cls.packageName.startsWith("md.thomas.openoura.")) {
                            for (f in cls.declaredFields) {
                                if (Modifier.isStatic(f.modifiers) || f.isSynthetic) continue
                                f.isAccessible = true
                                val value = f.get(obj)
                                walk(value, "$path.${f.name}", depth + 1)
                            }
                            cls = cls.superclass
                        }
                    }
                }
            }

            walk(root, rootLabel, 0)
            if (failures.isNotEmpty()) {
                fail(
                    "Non-finite floating-point value(s) detected in $rootLabel:\n" +
                        failures.take(20).joinToString("\n")
                )
            }
        }

        /** Executes every domain engine across all 8 wearable domains + Aggregations + Research + Trends. */
        fun runAllDomainEnginesAndAssertFinite(
            ctx: CardContext,
            zone: ZoneId = ZoneId.of("UTC"),
            anchorDate: LocalDate = LocalDate.of(2026, 4, 15),
        ) {
            val s = ctx.summary
            val hourly = decodeHourlyHr(ctx.hourlyHrRaw)
            val phys = buildPhysiologyAndCorrelations(s)

            // 1. Heart
            assertAllNumbersFinite(computeLiveHeartRate(ctx, zone), "heart.live")
            assertAllNumbersFinite(computeHrDistribution(ctx), "heart.distribution")
            assertAllNumbersFinite(computeHrZones(ctx), "heart.zones")
            assertAllNumbersFinite(computeTimeDomainHrv(ctx), "heart.timeDomainHrv")
            assertAllNumbersFinite(computeLombScargleHrv(ctx), "heart.lombScargle")
            assertAllNumbersFinite(computeRestingHrHistory(s), "heart.rhrHistory")
            assertAllNumbersFinite(computeNocturnalHrDip(ctx), "heart.nocturnalDip")
            assertAllNumbersFinite(computeNocturnalHrCurve(s), "heart.nocturnalCurve")
            assertAllNumbersFinite(computeVo2MaxFitness(s), "heart.vo2max")
            assertAllNumbersFinite(computeVascularAgeSummary(s), "heart.vascularAge")

            // 2. Sleep
            assertAllNumbersFinite(computeSleepDurationNeed(s), "sleep.durationNeed")
            assertAllNumbersFinite(computeSleepDebtCard(s), "sleep.debt")
            assertAllNumbersFinite(computeDurationSpread(s), "sleep.spread")
            assertAllNumbersFinite(computeDaytimeNaps(s), "sleep.naps")
            assertAllNumbersFinite(computeSleepEfficiency(s), "sleep.efficiency")
            assertAllNumbersFinite(computeLatencyAndWaso(s), "sleep.latencyWaso")
            assertAllNumbersFinite(computeSleepFragmentation(s), "sleep.fragmentation")
            assertAllNumbersFinite(computeSleepArchitecture(s), "sleep.architecture")
            assertAllNumbersFinite(computeUltradianBalance(s), "sleep.ultradian")
            assertAllNumbersFinite(computeCyclesAndRemLatency(s), "sleep.cyclesRem")
            assertAllNumbersFinite(computeBedWakeWindow(s), "sleep.bedWakeWindow")
            assertAllNumbersFinite(computeScheduleConsistency(s), "sleep.scheduleConsistency")
            assertAllNumbersFinite(computeSleepRegularityCard(s), "sleep.sri")
            assertAllNumbersFinite(s.stagedSleepDebt(), "sleep.stagedSleepDebt")

            // 3. Activity
            assertAllNumbersFinite(computeLiveMetStream(ctx, zone), "activity.liveMet")
            assertAllNumbersFinite(computeLiveMotion(ctx, zone), "activity.liveMotion")
            assertAllNumbersFinite(computeVigorousBursts(ctx, zone), "activity.vilpa")
            assertAllNumbersFinite(computeStepsAndTier(s), "activity.stepsTier")
            assertAllNumbersFinite(computeDistanceMiles(s), "activity.distance")
            assertAllNumbersFinite(computeEnergyPal(s), "activity.energyPal")
            assertAllNumbersFinite(computeStreaksAndBests(s), "activity.streaksBests")
            assertAllNumbersFinite(computeIntensityZonesDetail(s), "activity.intensityZones")
            assertAllNumbersFinite(computeWhoGuidelines(s), "activity.whoGuidelines")
            assertAllNumbersFinite(computePeakIntensityMx(s), "activity.peakMx")
            assertAllNumbersFinite(computeSittingBouts(s), "activity.sittingBouts")
            assertAllNumbersFinite(computeActiveHours(s), "activity.activeHours")
            assertAllNumbersFinite(computeDetectedWorkouts(s), "activity.workouts")

            // 4. Recovery
            assertAllNumbersFinite(computeOpenReadiness(s), "recovery.openReadiness")
            assertAllNumbersFinite(computeHrvStability(s), "recovery.hrvStability")
            assertAllNumbersFinite(computeRhrDeviation(s), "recovery.rhrDeviation")
            assertAllNumbersFinite(classifyAutonomicQuadrant(phys), "recovery.autonomicQuadrant")
            assertAllNumbersFinite(computeFosterMonotony(s), "recovery.fosterMonotony")
            assertAllNumbersFinite(computeBanisterPmc(s), "recovery.banisterPmc")
            assertAllNumbersFinite(computeStrainRecoveryBalance(s), "recovery.strainRecovery")
            assertAllNumbersFinite(computeRecoveryStreaks(s), "recovery.streaks")
            assertAllNumbersFinite(computeReboundSpeed(s), "recovery.reboundSpeed")

            // 5. Body
            assertAllNumbersFinite(computeLiveSkinTemp(ctx.telemetry.tempsC, ctx.nowUnix, zone), "body.liveTemp")
            assertAllNumbersFinite(buildRawThermalCardData(ctx.telemetry.tempsC), "body.rawThermal")
            assertAllNumbersFinite(computeNightlyTempDeviation(s), "body.nightlyTempDev")
            assertAllNumbersFinite(computeThermalStability(s), "body.thermalStability")
            assertAllNumbersFinite(computeOvernightTempCurve(s), "body.overnightTempCurve")
            assertAllNumbersFinite(computeSymptomRadarSummary(s), "body.symptomRadar")
            assertAllNumbersFinite(computeBodyMassRange(s.profile), "body.bmiRange")
            assertAllNumbersFinite(computeRestingMetabolism(s.profile), "body.rmr")
            assertAllNumbersFinite(computeBodyCompartments(s.profile), "body.compartments")
            assertAllNumbersFinite(computeRespiratoryRate(s), "body.respRate")
            assertAllNumbersFinite(computeRespiratoryStability(s), "body.respStability")
            assertAllNumbersFinite(computeBloodOxygenSummary(s), "body.spo2")
            assertAllNumbersFinite(computeOvernightOxygenDips(s), "body.spo2Dips")

            // 6. Rhythm
            assertAllNumbersFinite(computeHrClockSummary(ctx.hourlyHrRaw), "rhythm.hrClock")
            assertAllNumbersFinite(computeActivityClockSummary(s), "rhythm.activityClock")
            assertAllNumbersFinite(computeCircadianTempProfile(ctx.telemetry.tempsC, zone), "rhythm.tempProfile")
            assertAllNumbersFinite(computeActivityCosinorCard(s), "rhythm.activityCosinor")
            assertAllNumbersFinite(computeHrCosinor(ctx.hourlyHrRaw, s), "rhythm.hrCosinor")
            assertAllNumbersFinite(computeBiphasicHarmonic(s), "rhythm.biphasic")
            assertAllNumbersFinite(computePhaseAlignment(s, ctx.hourlyHrRaw), "rhythm.phaseAlignment")
            assertAllNumbersFinite(computeNpcraAmplitude(s), "rhythm.npcra")
            assertAllNumbersFinite(computeStabilityFragmentation(s), "rhythm.isIv")
            assertAllNumbersFinite(computeDailyPeakDrift(s), "rhythm.peakDrift")
            assertAllNumbersFinite(computeChronotypeMctq(s), "rhythm.chronotype")
            assertAllNumbersFinite(computeSocialJetlagSummary(s), "rhythm.socialJetlag")
            assertAllNumbersFinite(computeWeeklyRhythmSummary(s), "rhythm.weeklyRhythm")
            assertAllNumbersFinite(computeWeekdayWeekendContrast(s), "rhythm.weekdayWeekend")

            // 7. Links (all 13 cards)
            assertAllNumbersFinite(buildLinksBundle(ctx), "links.bundle")

            // 8. Ring
            assertAllNumbersFinite(computeRingBatteryCard(ctx.telemetry.batterySamples), "ring.battery")
            assertAllNumbersFinite(computeChargeCycles(ctx.telemetry.batterySamples, ctx.nowUnix), "ring.chargeCycles")
            assertAllNumbersFinite(computeBatteryVoltageCurve(ctx.telemetry.batterySamples), "ring.voltage")
            assertAllNumbersFinite(buildRingSensorStreams(ctx.quickRaw, ctx.events), "ring.sensorStreams")
            assertAllNumbersFinite(computePpgSignalQuality(ctx.events, ctx::unixOf, zone), "ring.ppgQuality")
            assertAllNumbersFinite(computeFeatureSessions(ctx.events, ctx::unixOf), "ring.featureSessions")
            assertAllNumbersFinite(computeWearAndStateTimeline(ctx.events, ctx::unixOf, ctx.nowUnix, zone), "ring.wearTimeline")
            assertAllNumbersFinite(computeHourlyCoverageHeatmap(ctx.events, ctx::unixOf, zone), "ring.coverageHeatmap")
            assertAllNumbersFinite(computeStorageInventory(s, ctx.livePulse, ctx.quickRaw, ctx.events, ctx::unixOf, zone), "ring.storageInventory")
            assertAllNumbersFinite(computeBleSyncCadence(ctx.events, ctx::unixOf, ctx.livePulse, ctx.nowUnix, zone), "ring.bleSync")
            assertAllNumbersFinite(computeRtcClockHealth(ctx.events, ctx.ringClock), "ring.rtcClock")
            assertAllNumbersFinite(computeHardwareDiagnostics(s, ctx.quickRaw, ctx.events, ctx::unixOf), "ring.hardware")

            // 9. Aggregations + ResearchLab + Trends
            assertAllNumbersFinite(buildHourlyHrShowcase(hourly), "agg.hourlyHr")
            assertAllNumbersFinite(buildCircadianActivity(s), "agg.circadianActivity")
            assertAllNumbersFinite(buildDayOfWeekRhythm(s), "agg.dow")
            assertAllNumbersFinite(buildSleepTimingShowcase(s), "agg.sleepTiming")
            assertAllNumbersFinite(phys, "agg.physiology")
            assertAllNumbersFinite(buildResearchLab(s, ctx.telemetry), "research.lab")

            for (metric in TrendMetric.entries) {
                val bundle = SummaryTrendAdapter.buildBundle(
                    summary = s,
                    metric = metric,
                    range = TrendTimeRange.ALL,
                    anchorEndDate = anchorDate,
                )
                assertAllNumbersFinite(bundle, "trends.${metric.id}.ALL")
            }
        }
    }

    // ── Test 1: Completely Empty Database ────────────────────────────────────────────────────

    @Test
    fun emptyDatabase_allEnginesReturnNeedsDataOrEmptyWithZeroExceptionsAndFiniteOutputs() {
        val ctx = CardContext(
            summary = Summary(),
            hourlyHrRaw = null,
            quickRaw = null,
            livePulse = Core.LivePulse(),
            telemetry = RawRingTelemetry.EMPTY,
            events = emptyList(),
            nowUnix = 1_776_211_200L, // 2026-04-15T00:00:00Z
        )

        runAllDomainEnginesAndAssertFinite(ctx)

        // Spot-check honest NeedsData gating across every domain when DB is empty.
        assertTrue(computeLiveHeartRate(ctx).state is CardState.NeedsData)
        assertTrue(computeTimeDomainHrv(ctx).state is CardState.NeedsData)
        assertTrue(computeSleepDurationNeed(ctx.summary).state is CardState.NeedsData)
        assertTrue(computeSleepDebtCard(ctx.summary).state is CardState.NeedsData)
        assertTrue(computeStepsAndTier(ctx.summary).state is CardState.NeedsData)
        assertTrue(computeSittingBouts(ctx.summary).state is CardState.NeedsData)
        assertNull(computeOpenReadiness(ctx.summary).score)
        assertTrue(computeLiveSkinTemp(emptyList(), ctx.nowUnix).state is CardState.NeedsData)
        assertTrue(computeNightlyTempDeviation(ctx.summary).state is CardState.NeedsData)
        assertTrue(computeNpcraAmplitude(ctx.summary).state is CardState.NeedsData)
        assertTrue(buildLinksBundle(ctx).strongestLinks.state is CardState.NeedsData)
        assertTrue(computeRingBatteryCard(emptyList()).state is CardState.NeedsData)
        assertTrue(computeWearAndStateTimeline(emptyList(), { null }, ctx.nowUnix).state is CardState.NeedsData)
    }

    // ── Test 2: Day-1 Sparse / Partial Ring Data ─────────────────────────────────────────────

    @Test
    fun dayOnePartialRingData_singleSampleSparseNightZeroSteps_honestGating() {
        val nowUnix = 1_776_254_400L // 2026-04-15T12:00:00Z
        val sparseNight = NightRow(
            date = "04-15",
            ymd = "2026-04-14",
            start = "23:45",
            end = "06:15",
            inBedH = 6.5,
            hrvMs = null,
            rhr = null,
            skinTemp = null,
            spo2Mean = null,
            breathRate = null,
            stages = null,
            series = NightSeries(hr = listOf(58.0)), // 1 HR sample only
            metrics = null,
        )
        val summary = Summary(
            nights = listOf(sparseNight),
            activityDaily = mapOf(
                "2026-04-15" to DailyStat(steps = 0.0, activeKcal = 0.0, totalKcal = 1650.0, distanceM = 0.0)
            ),
            activityProfile = mapOf("2026-04-15" to listOf(1.0)), // single bucket
        )
        val ctx = CardContext(
            summary = summary,
            livePulse = Core.LivePulse(
                totalEvents = 1L,
                lastSyncUnix = nowUnix - 60L,
                latestBpm = 64.0,
                latestHrUnix = nowUnix - 60L,
                beatsToday = 1,
            ),
            telemetry = RawRingTelemetry(
                ibiMs = listOf(937.5),
                tempsC = listOf(nowUnix - 120L to 35.8),
                batterySamples = listOf(BatterySample(nowUnix - 60L, pct = 92, voltageMv = 4080)),
                motionSamples = listOf(MotionSample(nowUnix - 60L, motionSeconds = 0.0)),
                hrBpmSamples = listOf(64.0),
            ),
            nowUnix = nowUnix,
        )

        runAllDomainEnginesAndAssertFinite(ctx)

        // Day-1 live cards that accept 1 reading MUST be Ready; multi-day statistical cards MUST stay NeedsData!
        assertEquals(CardState.Ready, computeLiveHeartRate(ctx).state)
        assertEquals(CardState.Ready, computeLiveSkinTemp(ctx.telemetry.tempsC, nowUnix).state)
        assertTrue(computeLombScargleHrv(ctx).state is CardState.NeedsData)
        assertTrue(computeSleepArchitecture(summary).state is CardState.NeedsData)
        assertTrue(computeSleepDebtCard(summary).state is CardState.NeedsData)
        assertNull(computeOpenReadiness(summary).score)
        assertNull(computeBanisterPmc(summary).latestCtl)
        assertTrue(computeChronotypeMctq(summary).state is CardState.NeedsData)
    }

    // ── Test 3: Extreme / Adversarial / NaN / Infinity / Malformed Values ────────────────────

    @Test
    fun adversarialNanInfinityAndExtremeValues_neverCrashOrPropagateNonFinite() {
        val evilNights = listOf(
            NightRow(
                date = "04-10",
                ymd = "2026-04-09",
                start = "23:00",
                end = "07:00",
                inBedH = Double.NaN,
                hrvMs = Double.NaN,
                rhr = Double.POSITIVE_INFINITY,
                skinTemp = -50.0,
                spo2Mean = Double.NEGATIVE_INFINITY,
                breathRate = -5.0,
                deepPct = Double.NaN,
                lightPct = Double.POSITIVE_INFINITY,
                remPct = -20.0,
                wakePct = 200.0,
                efficiency = Double.NaN,
                stages = listOf(0, -1, 5, 99, 1, 2, 3, 4),
                series = NightSeries(
                    hr = listOf(Double.NaN, -10.0, 0.0, 300.0, Double.POSITIVE_INFINITY, 55.0),
                    hrv = listOf(Double.NEGATIVE_INFINITY, Double.NaN, 0.0, 999999.0, 48.0),
                    spo2 = listOf(Double.NaN, -1.0, 150.0, 98.0, Double.POSITIVE_INFINITY),
                    temp = listOf(-50.0, 99.0, Double.NaN, Double.POSITIVE_INFINITY, 36.2),
                    tempSpan = listOf(Double.NaN, Double.POSITIVE_INFINITY),
                    motion = listOf(Double.NaN, -5.0, Double.POSITIVE_INFINITY),
                ),
                metrics = NightMetrics(
                    asleepMin = Double.NaN,
                    solMin = Double.NEGATIVE_INFINITY,
                    remLatencyMin = Double.POSITIVE_INFINITY,
                    wasoMin = -100.0,
                    awakenings = -5,
                    cycles = -2,
                    fragIndex = Double.POSITIVE_INFINITY,
                    deepFirstHalfPct = Double.NaN,
                    remFirstHalfPct = Double.POSITIVE_INFINITY,
                ),
            ),
            NightRow(
                date = "04-11",
                ymd = "2026-04-10",
                start = "22:00",
                end = "22:00", // start == end with +Infinity inBedH (regression test for roundToLong overflow!)
                inBedH = Double.POSITIVE_INFINITY,
                hrvMs = Double.POSITIVE_INFINITY,
                rhr = 300.0,
                skinTemp = 99.0,
                spo2Mean = 0.0,
                breathRate = Double.NaN,
                stages = listOf(1, 2, 3, 4, 2, 1, 3, 2, 1, 4),
            ),
            NightRow(
                date = "04-12",
                ymd = "2026-04-11",
                start = "99:99",
                end = "-10:-50",
                inBedH = -8.0,
                hrvMs = -40.0,
                rhr = 0.0,
                skinTemp = Double.NaN,
                spo2Mean = Double.NaN,
                breathRate = Double.POSITIVE_INFINITY,
            ),
            NightRow(
                date = "04-13",
                ymd = "2026-04-12",
                start = "23:15",
                end = "06:45",
                inBedH = 7.5,
                hrvMs = 52.0,
                rhr = 54.0,
                skinTemp = 36.4,
                spo2Mean = 97.5,
                breathRate = 14.2,
                stages = List(900) { i -> (i % 4) + 1 },
                series = NightSeries(
                    hr = List(60) { 54.0 + (it % 7) },
                    hrv = List(60) { 50.0 + (it % 12) },
                    spo2 = List(60) { 97.0 + (it % 3) * 0.5 },
                    temp = List(60) { 36.3 + (it % 4) * 0.1 },
                ),
            ),
        )

        val evilSummary = Summary(
            device = Device(
                serial = "QA-EVIL",
                firmware = "1.0.0",
                batteryPct = -10,
                daysOfData = Double.POSITIVE_INFINITY,
                nights = -3,
            ),
            nights = evilNights,
            vitals = Vitals(
                hrv = Trend(listOf(Double.NaN, Double.POSITIVE_INFINITY, -5.0), Double.NaN, Double.NEGATIVE_INFINITY, Double.NaN),
                rhr = Trend(listOf(300.0, 0.0, Double.NaN), 300.0, Double.NaN, Double.POSITIVE_INFINITY),
                hr = LatestVital(latest = Double.NaN, atUnix = Long.MAX_VALUE),
            ),
            activityProfile = mapOf(
                "2026-04-10" to listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -10.0, 0.0, 999.0),
                "2026-04-11" to List(96) { if (it % 5 == 0) Double.NaN else 1.2 + (it % 6) * 0.8 },
                "not-a-date" to List(96) { 2.0 },
                "2026-02-30" to List(96) { 2.0 },
            ),
            activityDaily = mapOf(
                "2026-04-10" to DailyStat(
                    activeKcal = Double.NaN,
                    totalKcal = Double.NEGATIVE_INFINITY,
                    steps = Double.POSITIVE_INFINITY,
                    distanceM = -500.0,
                ),
                "2026-04-11" to DailyStat(
                    activeKcal = 1e15,
                    totalKcal = 1e15,
                    steps = 1e12,
                    distanceM = 1e12,
                ),
                "2026-04-12" to DailyStat(activeKcal = 0.0, totalKcal = 0.0, steps = 0.0, distanceM = 0.0),
            ),
            profile = Profile(sex = "???", age = Double.NaN, heightM = -1.8, weightKg = Double.POSITIVE_INFINITY),
            cardio = Cardio(vascularAge = Double.NaN, chronologicalAge = Double.POSITIVE_INFINITY, pwvMs = -5.0, segments = -1),
            fitness = Fitness(vo2max = Double.POSITIVE_INFINITY),
            sleepDebt = SleepDebtSummary(
                debtMin = Double.POSITIVE_INFINITY,
                recentShortfallMin = Double.NaN,
                valid = true,
                needH = Double.NaN,
                validDays = -5,
                windowDays = 0,
                state = "UNKNOWN_CORRUPT_STATE",
                days = listOf(
                    SleepDebtDay(
                        date = "2026-04-12",
                        totalSleepMin = Double.NaN,
                        sleepNeedMin = Double.NaN,
                        shortfallMin = Double.POSITIVE_INFINITY,
                        cumulativeDebtMin = Double.NEGATIVE_INFINITY,
                        validDays = -1,
                    )
                ),
            ),
            illness = IllnessResult(
                available = true,
                status = "MINOR_SIGNS",
                trafficLight = "MINOR_SIGNS",
                score = Double.NaN,
                decision = 1,
                date = "2026-04-12",
                daysWithData = -2,
                biomarkers = listOf(
                    IllnessBiomarker(
                        type = "TemperatureDeviation",
                        value = Double.NaN,
                        lower = Double.NEGATIVE_INFINITY,
                        upper = Double.POSITIVE_INFINITY,
                        indicatesSymptoms = true,
                        z = Double.POSITIVE_INFINITY,
                    )
                ),
            ),
            workouts = listOf(
                WorkoutSession(start = "", end = "", durationMin = -30, label = "run", isWorkout = Double.NaN),
                WorkoutSession(start = "2026-04-12 08:00", end = "2026-04-12 07:00", durationMin = 0, label = "", isWorkout = 1.0),
            ),
        )

        val evilEvents = listOf(
            EventStore.Ev(ds = Long.MIN_VALUE, tag = 0x42, json = buildJsonObject { put("unix_time", Long.MAX_VALUE) }, cu = Long.MAX_VALUE, body = null),
            EventStore.Ev(ds = 0L, tag = 0x42, json = buildJsonObject { put("unix_time", 0L) }, cu = 0L, body = null),
            EventStore.Ev(ds = Long.MAX_VALUE, tag = 0x80, json = buildJsonObject {
                put("hr_bpm", buildJsonArray { add(JsonPrimitive(300.0)); add(JsonPrimitive(-5.0)); add(JsonPrimitive(65.0)) })
                put("ibi_ms", buildJsonArray { add(JsonPrimitive(0.0)); add(JsonPrimitive(-100.0)); add(JsonPrimitive(920.0)) })
                put("quality", buildJsonArray { add(JsonPrimitive(1)); add(JsonPrimitive(0)); add(JsonPrimitive(1)) })
            }, cu = Long.MAX_VALUE, body = null),
            EventStore.Ev(ds = 100L, tag = 80, json = buildJsonObject {
                put("met", buildJsonArray { add(JsonPrimitive(-5.0)); add(JsonPrimitive(999.0)); add(JsonPrimitive(2.5)) })
            }, cu = Long.MAX_VALUE, body = null),
            EventStore.Ev(ds = 200L, tag = 83, json = buildJsonObject {
                put("state", 1)
                put("text", "worn")
            }, cu = Long.MAX_VALUE, body = null),
            EventStore.Ev(ds = 300L, tag = 91, json = buildJsonObject {
                put("status", buildJsonArray { add(JsonPrimitive(1)) }) // non-primitive JSON array!
            }, cu = Long.MAX_VALUE, body = null),
        )

        val evilTelemetry = RawRingTelemetry(
            ibiMs = listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -100.0, 0.0, 99999.0, 850.0, 870.0),
            tempsC = listOf(
                0L to 36.5,
                Long.MAX_VALUE to 36.5,
                Long.MIN_VALUE to 36.5,
                1_776_211_200L to Double.NaN,
                1_776_211_260L to -50.0,
                1_776_211_320L to 99.0,
                1_776_211_380L to Double.POSITIVE_INFINITY,
                1_776_211_440L to 36.1,
            ),
            batterySamples = listOf(
                BatterySample(0L, -5, -100),
                BatterySample(Long.MAX_VALUE, 150, 99999),
                BatterySample(Long.MIN_VALUE, 50, 3900),
                BatterySample(1_776_211_200L, 80, 4000),
            ),
            motionSamples = listOf(
                MotionSample(0L, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, -1.0, Double.NaN),
                MotionSample(Long.MAX_VALUE, 0.1, 0.2, 0.3, 10.0, 15.0),
            ),
            hrBpmSamples = listOf(Double.NaN, Double.POSITIVE_INFINITY, -20.0, 0.0, 300.0, 62.0),
        )

        // Test BOTH extreme nowUnix = 0L AND nowUnix = Long.MAX_VALUE AND Long.MIN_VALUE!
        for (extremeNow in listOf(0L, Long.MAX_VALUE, Long.MIN_VALUE, 1_776_211_500L)) {
            val ctx = CardContext(
                summary = evilSummary,
                hourlyHrRaw = """{"bins":[{"ymd":"2026-04-12","hour":12,"median":65.0,"unix":${Long.MAX_VALUE}}],"latest":{"bpm":300.0,"unix":${Long.MAX_VALUE}}}""",
                quickRaw = """{"device":{"battery_pct":-5},"event_counts":[{"kind":"bad","count":-10}]}""",
                livePulse = Core.LivePulse(
                    totalEvents = -10L,
                    lastSyncUnix = Long.MAX_VALUE,
                    latestBpm = Double.NaN,
                    latestHrUnix = Long.MAX_VALUE,
                    beatsToday = -5,
                ),
                telemetry = evilTelemetry,
                events = evilEvents,
                nowUnix = extremeNow,
            )
            runAllDomainEnginesAndAssertFinite(ctx, ZoneId.of("America/New_York"))
        }

        // Also explicitly check formatBpmRange with NaN/Inf (regression test)
        assertEquals("-", formatBpmRange(Double.NaN, Double.POSITIVE_INFINITY))
        assertEquals("<120 bpm", formatBpmRange(Double.NaN, 120.0))
        assertEquals("60+ bpm", formatBpmRange(60.0, Double.NaN))
    }

    // ── Test 4: EventStore.Ev Non-Primitive JSON + RingClock Long Overflow Regression ────────

    @Test
    fun eventStoreEvAndRingClock_malformedJsonArraysObjectsAndExtremeLongBounds_neverCrash() {
        val malformedJson = buildJsonObject {
            put("arr_field", JsonArray(listOf(JsonPrimitive(1), JsonPrimitive(2))))
            put("obj_field", JsonObject(mapOf("nested" to JsonPrimitive("x"))))
            put("str_num", JsonPrimitive("42.5"))
            put("nan_str", JsonPrimitive("NaN"))
        }
        val ev = EventStore.Ev(ds = 100L, tag = 0x80, json = malformedJson, cu = 1_776_211_200L, body = null)

        // Previously threw IllegalArgumentException("Element is not a JsonPrimitive")!
        assertNull(ev.num("arr_field"))
        assertNull(ev.long("arr_field"))
        assertNull(ev.string("arr_field"))
        assertNull(ev.num("obj_field"))
        assertNull(ev.long("obj_field"))
        assertNull(ev.string("obj_field"))
        assertEquals(42.5, ev.num("str_num")!!, 1e-9)

        // RingClock with extreme ds/cu/unix_time boundaries must never crash or return NaN
        val extremeEvents = listOf(
            EventStore.Ev(Long.MIN_VALUE, 0x42, buildJsonObject { put("unix_time", Long.MAX_VALUE) }, Long.MIN_VALUE, null),
            EventStore.Ev(Long.MAX_VALUE, 0x42, buildJsonObject { put("unix_time", Long.MIN_VALUE) }, Long.MAX_VALUE, null),
            EventStore.Ev(10_000L, 0x42, buildJsonObject { put("unix_time", 1_776_211_200L) }, 1_776_211_200L, null),
            EventStore.Ev(20_000L, 0x85, buildJsonObject { put("unix_time", 1_776_212_200L) }, 1_776_212_200L, null),
        )
        val clock = EventStore.RingClock(extremeEvents)
        for (probeDs in listOf(Long.MIN_VALUE, -1L, 0L, 15_000L, Long.MAX_VALUE)) {
            for (probeCu in listOf<Long?>(null, Long.MIN_VALUE, 0L, 1_776_211_700L, Long.MAX_VALUE)) {
                val u = clock.unixSeconds(probeDs, probeCu)
                assertTrue("RingClock.unixSeconds($probeDs, $probeCu) must be finite, got $u", u.isFinite())
            }
        }
        // Raw telemetry extractor on malformed events must not crash
        assertAllNumbersFinite(extractRawTelemetry(extremeEvents + ev), "extractRawTelemetry.malformed")
    }

    // ── Test 5: NaN / Infinity inBedH Must Never Beat Real Sleep ─────────────────────────────

    @Test
    fun nanAndInfinityInBedH_neverBeatRealSleepInPrimaryNightSelection() {
        val realNight = NightRow(
            date = "04-15",
            ymd = "2026-04-14",
            start = "23:00",
            end = "07:00",
            inBedH = 8.0,
            hrvMs = 68.0,
            rhr = 52.0,
            skinTemp = 36.5,
            spo2Mean = 98.0,
            breathRate = 14.0,
        )
        val nanNight = realNight.copy(inBedH = Double.NaN, hrvMs = 15.0, rhr = 95.0, skinTemp = 39.0)
        val infNight = realNight.copy(inBedH = Double.POSITIVE_INFINITY, hrvMs = 12.0, rhr = 99.0, skinTemp = 40.0)
        val negInfNight = realNight.copy(inBedH = Double.NEGATIVE_INFINITY, hrvMs = 11.0, rhr = 98.0)

        // Test every permutation order (corrupt first AND corrupt last)
        for (nights in listOf(
            listOf(nanNight, realNight, infNight, negInfNight),
            listOf(realNight, nanNight, infNight, negInfNight),
            listOf(infNight, nanNight, realNight),
        )) {
            val summary = Summary(nights = nights)

            // Models.kt
            assertEquals(8.0, summary.nightForDay("2026-04-15")?.inBedH!!, 1e-9)
            assertEquals(68.0, summary.nightlySeries { it.hrvMs }.single().value, 1e-9)

            // TrendEngine
            val hrvPoints = SummaryTrendAdapter.buildAllDailyPoints(summary, TrendMetric.HRV)
            assertEquals(68.0, hrvPoints[LocalDate.of(2026, 4, 15)]?.value!!, 1e-9)

            // AggregationsEngine
            val dow = buildDayOfWeekRhythm(summary)
            val wedBucket = dow.buckets.first { it.avgHrvMs != null }
            assertEquals(68.0, wedBucket.avgHrvMs!!, 1e-9)

            // Activity waking window
            val (wake, bed) = resolveWakingWindow(summary, "2026-04-15")
            assertEquals(7.0, wake, 1e-6)
            assertTrue(bed in 11.0..24.0)
        }
    }

    // ── Test 6: Unsorted & Duplicate Timestamps and Calendar Dates ───────────────────────────

    @Test
    fun unsortedAndDuplicateTimestampsAndCalendarDates_produceDeterministicFiniteResults() {
        val baseDate = LocalDate.of(2026, 3, 1)
        val nights = ArrayList<NightRow>()
        val daily = LinkedHashMap<String, DailyStat>()
        val profiles = LinkedHashMap<String, List<Double>>()

        // 35 days inserted in shuffled/reverse order with duplicate dates (main sleep + nap + duplicate)
        val order = (0 until 35).toList().reversed()
        for (i in order) {
            val onset = baseDate.plusDays(i.toLong())
            val wake = onset.plusDays(1)
            val main = NightRow(
                date = "%02d-%02d".format(wake.monthValue, wake.dayOfMonth),
                ymd = onset.toString(),
                start = "23:10",
                end = "07:00",
                inBedH = 7.8,
                hrvMs = 55.0 + (i % 7) * 2.0,
                rhr = 53.0 + (i % 4),
                skinTemp = 36.3 + (i % 3) * 0.1,
                spo2Mean = 97.5,
                breathRate = 14.5,
                stages = List(400) { k -> (k % 4) + 1 },
            )
            val nap = NightRow(
                date = main.date,
                ymd = wake.toString(),
                start = "14:00",
                end = "14:45",
                inBedH = 0.75,
                hrvMs = 35.0,
                rhr = 65.0,
            )
            nights.add(nap)
            nights.add(main)
            nights.add(main) // exact duplicate!

            daily[wake.toString()] = DailyStat(
                steps = 7500.0 + (i % 5) * 1200.0,
                activeKcal = 420.0 + (i % 4) * 50.0,
                totalKcal = 2150.0,
                distanceM = 5800.0 + (i % 5) * 900.0,
            )
            profiles[wake.toString()] = List(96) { slot -> if (slot in 28..88) 1.6 + (slot % 5) * 0.4 else 0.9 }
        }

        val nowUnix = 1_775_520_000L
        // Unsorted + duplicate timestamps in raw telemetry
        val temps = listOf(
            nowUnix to 36.2,
            nowUnix - 600L to 36.0,
            nowUnix to 36.3, // duplicate timestamp
            nowUnix - 3600L to 35.9,
            nowUnix - 1800L to 36.1,
        )
        val battery = listOf(
            BatterySample(nowUnix, 72, 3960),
            BatterySample(nowUnix - 7200L, 74, 3975),
            BatterySample(nowUnix, 72, 3960), // duplicate
            BatterySample(nowUnix - 86400L, 88, 4050),
        )
        val ctx = CardContext(
            summary = Summary(
                nights = nights,
                activityDaily = daily,
                activityProfile = profiles,
                profile = Profile(sex = "M", age = 32.0, heightM = 1.78, weightKg = 76.0),
            ),
            telemetry = RawRingTelemetry(
                ibiMs = List(120) { 950.0 + (it % 9) * 10.0 },
                tempsC = temps,
                batterySamples = battery,
                hrBpmSamples = List(80) { 58.0 + (it % 15) },
            ),
            nowUnix = nowUnix,
        )

        runAllDomainEnginesAndAssertFinite(ctx, anchorDate = baseDate.plusDays(35))
        // Primary night deduplication must yield exactly 35 unique wake days (not 105)
        assertEquals(35, computeRestingHrHistory(ctx.summary).nightCount)
    }

    // ── Test 7: Midnight Crossing Bedtimes (23:59 -> 00:01 & 00:05 -> 07:30) ────────────────

    @Test
    fun midnightCrossingBedtimes_2359To0001_andPostMidnightOnsets_handledCleanly() {
        val nights = listOf(
            // Ultra-short 2-minute midnight crossing 23:59 -> 00:01
            NightRow(
                ymd = "2026-04-10",
                start = "23:59",
                end = "00:01",
                inBedH = 2.0 / 60.0,
                hrvMs = 50.0,
                rhr = 55.0,
            ),
            // Exact midnight bedtime 00:00 -> 07:30
            NightRow(
                ymd = "2026-04-12",
                start = "00:00",
                end = "07:30",
                inBedH = 7.5,
                hrvMs = 61.0,
                rhr = 52.0,
                skinTemp = 36.4,
                breathRate = 14.0,
                spo2Mean = 98.0,
            ),
            // Late crossing 23:59 -> 07:45
            NightRow(
                ymd = "2026-04-12",
                start = "23:59",
                end = "07:45",
                inBedH = 7.77,
                hrvMs = 64.0,
                rhr = 51.0,
                skinTemp = 36.3,
                breathRate = 13.8,
                spo2Mean = 98.2,
            ),
            // Early-morning onset 01:30 -> 09:00
            NightRow(
                ymd = "2026-04-14",
                start = "01:30",
                end = "09:00",
                inBedH = 7.5,
                hrvMs = 58.0,
                rhr = 54.0,
                skinTemp = 36.5,
                breathRate = 14.4,
                spo2Mean = 97.6,
            ),
            // Identical start and end 23:00 -> 23:00 with 8h inBedH
            NightRow(
                ymd = "2026-04-14",
                start = "23:00",
                end = "23:00",
                inBedH = 8.0,
                hrvMs = 60.0,
                rhr = 53.0,
            ),
        )
        val summary = Summary(nights = nights)
        assertEquals("2026-04-11", summary.wakeYmd(nights[0]))
        assertEquals("2026-04-12", summary.wakeYmd(nights[1]))
        assertEquals("2026-04-13", summary.wakeYmd(nights[2]))

        val ctx = CardContext(summary = summary, nowUnix = 1_776_254_400L)
        runAllDomainEnginesAndAssertFinite(ctx)
    }

    // ── Test 8: DST Spring-Forward & Fall-Back Nights (America/New_York) ─────────────────────

    @Test
    fun dstSpringForwardAndFallBackNights_AmericaNewYork_zeroCrashesAndFiniteOutputs() {
        val nyZone = ZoneId.of("America/New_York")
        // 2026-03-08 02:00 jumps to 03:00 (23-hour day); 2026-11-01 02:00 repeats (25-hour day)
        val springStartUnix = LocalDateTime.of(2026, 3, 7, 22, 0).atZone(nyZone).toEpochSecond()
        val fallStartUnix = LocalDateTime.of(2026, 10, 31, 22, 0).atZone(nyZone).toEpochSecond()

        val events = ArrayList<EventStore.Ev>()
        val temps = ArrayList<Pair<Long, Double>>()
        val batteries = ArrayList<BatterySample>()

        // Anchor + hourly events spanning BOTH DST transitions (12 hours across each night)
        var ds = 10_000L
        for (startUnix in listOf(springStartUnix, fallStartUnix)) {
            events.add(
                EventStore.Ev(
                    ds = ds,
                    tag = 0x42,
                    json = buildJsonObject { put("unix_time", startUnix) },
                    cu = startUnix,
                    body = null,
                )
            )
            for (h in 0..12) {
                val u = startUnix + h * 3600L
                val curDs = ds + h * 36_000L
                temps.add(u to (36.1 + (h % 3) * 0.15))
                batteries.add(BatterySample(u, (95 - h).coerceIn(10, 100), 4050 - h * 5))
                events.add(
                    EventStore.Ev(
                        ds = curDs,
                        tag = 80, // live MET
                        json = buildJsonObject {
                            put("met", buildJsonArray { repeat(10) { add(JsonPrimitive(1.0 + (h % 4) * 0.5)) } })
                        },
                        cu = u,
                        body = null,
                    )
                )
                events.add(
                    EventStore.Ev(
                        ds = curDs + 10L,
                        tag = 83, // wear state
                        json = buildJsonObject { put("state", 1); put("text", "worn") },
                        cu = u,
                        body = null,
                    )
                )
                events.add(
                    EventStore.Ev(
                        ds = curDs + 20L,
                        tag = 0x80, // green PPG
                        json = buildJsonObject {
                            put("hr_bpm", buildJsonArray { add(JsonPrimitive(54.0)); add(JsonPrimitive(56.0)) })
                            put("ibi_ms", buildJsonArray { add(JsonPrimitive(1080.0)); add(JsonPrimitive(1060.0)) })
                            put("quality", buildJsonArray { add(JsonPrimitive(1)); add(JsonPrimitive(1)) })
                        },
                        cu = u,
                        body = null,
                    )
                )
            }
            ds += 2_000_000L
        }

        val dstNights = listOf(
            // Spring-forward: went to bed 23:00 on Mar 7, woke 07:00 on Mar 8 -> 7h elapsed in wall clock
            NightRow(ymd = "2026-03-07", start = "23:00", end = "07:00", inBedH = 7.0, hrvMs = 58.0, rhr = 53.0, skinTemp = 36.3),
            // Fall-back: went to bed 23:00 on Oct 31, woke 07:00 on Nov 1 -> 9h elapsed in wall clock
            NightRow(ymd = "2026-10-31", start = "23:00", end = "07:00", inBedH = 9.0, hrvMs = 64.0, rhr = 51.0, skinTemp = 36.4),
        )
        val ctx = CardContext(
            summary = Summary(nights = dstNights),
            telemetry = RawRingTelemetry(
                ibiMs = List(60) { 1050.0 + (it % 6) * 8.0 },
                tempsC = temps,
                batterySamples = batteries,
                hrBpmSamples = List(40) { 55.0 + (it % 5) },
            ),
            events = events,
            nowUnix = fallStartUnix + 12 * 3600L,
        )

        runAllDomainEnginesAndAssertFinite(ctx, zone = nyZone, anchorDate = LocalDate.of(2026, 11, 1))
    }

    // ── Test 9: Leap Day 2028-02-29 & Year Rollover 2026-12-31 -> 2027-01-01 ─────────────────

    @Test
    fun leapDay20280229AndYearRollover20261231To20270101_continuousCalendarArithmetic() {
        val boundaryDates = listOf(
            // Year rollover 2026 -> 2027
            LocalDate.of(2026, 12, 28),
            LocalDate.of(2026, 12, 29),
            LocalDate.of(2026, 12, 30),
            LocalDate.of(2026, 12, 31),
            LocalDate.of(2027, 1, 1),
            LocalDate.of(2027, 1, 2),
            // Leap-year February 2028
            LocalDate.of(2028, 2, 27),
            LocalDate.of(2028, 2, 28),
            LocalDate.of(2028, 2, 29),
            LocalDate.of(2028, 3, 1),
            LocalDate.of(2028, 3, 2),
        )

        val nights = boundaryDates.mapIndexed { idx, onset ->
            val wake = onset.plusDays(1)
            NightRow(
                date = "%02d-%02d".format(wake.monthValue, wake.dayOfMonth),
                ymd = onset.toString(),
                start = "23:20",
                end = "07:10",
                inBedH = 7.83,
                hrvMs = 60.0 + idx,
                rhr = 52.0,
                skinTemp = 36.4,
                spo2Mean = 98.0,
                breathRate = 14.0,
                stages = List(300) { k -> (k % 4) + 1 },
            )
        }
        val daily = boundaryDates.associate { d ->
            d.toString() to DailyStat(steps = 8200.0, activeKcal = 450.0, totalKcal = 2100.0, distanceM = 6400.0)
        }
        val profiles = boundaryDates.associate { d ->
            d.toString() to List(96) { s -> if (s in 30..86) 1.9 else 0.95 }
        }
        val summary = Summary(nights = nights, activityDaily = daily, activityProfile = profiles)

        // Check exact wake date crossing Dec 31 -> Jan 1 AND Feb 28 -> Feb 29 -> Mar 1!
        assertEquals("2027-01-01", summary.wakeYmd(nights.first { it.ymd == "2026-12-31" }))
        assertEquals("2028-02-29", summary.wakeYmd(nights.first { it.ymd == "2028-02-28" }))
        assertEquals("2028-03-01", summary.wakeYmd(nights.first { it.ymd == "2028-02-29" }))

        val ctx = CardContext(summary = summary, nowUnix = 1_835_654_400L) // 2028-03-03T00:00:00Z
        runAllDomainEnginesAndAssertFinite(ctx, anchorDate = LocalDate.of(2028, 3, 3))
    }

    // ── Test 10: Sleep.kt Math Regression (NaN/Infinity Rejection) ───────────────────────────

    @Test
    fun sleepMetricsAndAutonomicAndStagedSleepDebt_rejectNonFiniteAndExtremeInputs() {
        val stages = List(120) { (it % 4) + 1 }

        // Previously bypassed `if (epochMin <= 0)` and returned SleepMetrics packed with NaN/Infinity!
        assertNull(Sleep.metrics(stages, Double.NaN))
        assertNull(Sleep.metrics(stages, Double.POSITIVE_INFINITY))
        assertNull(Sleep.metrics(stages, Double.NEGATIVE_INFINITY))
        assertNull(Sleep.metrics(stages, 0.0))
        assertNull(Sleep.metrics(stages, -3600.0))
        assertNull(Sleep.metrics(emptyList(), 28800.0))

        assertEquals(0, Sleep.asleepS(stages, Double.NaN))
        assertEquals(0, Sleep.asleepS(stages, Double.POSITIVE_INFINITY))
        assertEquals(0, Sleep.asleepS(stages, -100.0))

        // Autonomic must ignore +Infinity and NaN samples rather than averaging to Infinity
        val auto = Sleep.autonomic(
            hr = listOf(Double.POSITIVE_INFINITY, Double.NaN, 55.0, 57.0, 56.0, 58.0),
            hrv = listOf(Double.POSITIVE_INFINITY, Double.NaN, 62.0, 64.0, 60.0, 66.0),
            stages = listOf(1, 2, 3, 1, 2, 3),
        )
        assertAllNumbersFinite(auto, "sleep.autonomic")

        // stagedSleepDebt must skip NaN/Infinity inBedH nights
        val badDebtSummary = Summary(
            nights = listOf(
                NightRow(ymd = "2026-04-14", start = "23:00", end = "07:00", inBedH = Double.NaN, stages = stages),
                NightRow(ymd = "2026-04-13", start = "23:00", end = "07:00", inBedH = Double.POSITIVE_INFINITY, stages = stages),
            )
        )
        assertNull(badDebtSummary.stagedSleepDebt())
    }

    // ── Test 11: Models.kt Clock & Waking Activity Timeline Helpers ──────────────────────────

    @Test
    fun modelsWakingActivityTimelineAndClockHelpers_handleExtremeAndNonFiniteHours() {
        // Previously infinite-looped on Double.NEGATIVE_INFINITY or spun forever on -1e9!
        assertTrue(hourAfterWake(Double.NEGATIVE_INFINITY, 7.0).isFinite())
        assertTrue(hourAfterWake(Double.NaN, 7.0).isFinite())
        assertTrue(hourAfterWake(23.0, Double.POSITIVE_INFINITY).isFinite())
        val wrapped = hourAfterWake(-1e9, 7.0)
        assertTrue(wrapped.isFinite() && wrapped > 7.0 && wrapped <= 31.0)

        // clockLabel must never produce negative HH:MM or crash on NaN
        assertEquals("--:--", clockLabel(Double.NaN))
        assertEquals("--:--", clockLabel(Double.POSITIVE_INFINITY))
        val negLabel = clockLabel(-1.5)
        assertEquals("22:30", negLabel)
        assertFalse(negLabel.contains("-"))

        // wrapClockHour must stay finite
        assertEquals(0.0, wrapClockHour(Double.NaN), 1e-9)
        assertEquals(0.0, wrapClockHour(Double.POSITIVE_INFINITY), 1e-9)
        assertEquals(22.5, wrapClockHour(-1.5), 1e-9)

        // wakingActivityTimeline must strip NaN/Inf MET points
        val summary = Summary(
            activityProfile = mapOf(
                "2026-04-15" to listOf(Double.NaN, Double.POSITIVE_INFINITY, 1.5, 2.0, 1.2, 1.8)
            )
        )
        val timeline = summary.wakingActivityTimeline("2026-04-15", nowDay = "2026-04-14")
        assertAllNumbersFinite(timeline, "models.wakingActivityTimeline")
        assertNotNull(timeline.startCaption)
        assertNotNull(timeline.endCaption)
    }
}
