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
import md.thomas.openoura.aggregations.computeAcwr
import md.thomas.openoura.aggregations.computeLnRmssdCorridor
import md.thomas.openoura.aggregations.decodeHourlyHr
import md.thomas.openoura.cards.activity.buildActivityCardEntries
import md.thomas.openoura.cards.activity.computeDistanceMiles
import md.thomas.openoura.cards.activity.computeStepsAndTier
import md.thomas.openoura.cards.activity.computeStreaksAndBests
import md.thomas.openoura.cards.body.buildBodyCardEntries
import md.thomas.openoura.cards.body.computeBodyMassRange
import md.thomas.openoura.cards.body.computeNightlyTempDeviation
import md.thomas.openoura.cards.body.computeRespiratoryStability
import md.thomas.openoura.cards.body.computeSymptomRadarSummary
import md.thomas.openoura.cards.body.computeThermalStability
import md.thomas.openoura.cards.core.AllTimeGraphEngine
import md.thomas.openoura.cards.core.AllTimePoint
import md.thomas.openoura.cards.core.AllTimeRange
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.core.CitationRegistry
import md.thomas.openoura.cards.core.CitationSourceKind
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DomainCardEntry
import md.thomas.openoura.cards.core.SummaryAllTimeSeries
import md.thomas.openoura.cards.dashboard.DashboardDomainCache
import md.thomas.openoura.cards.dashboard.DashboardWidgetCatalog
import md.thomas.openoura.cards.dna.computeDnaRingSynergy
import md.thomas.openoura.cards.heart.buildHeartCardEntries
import md.thomas.openoura.cards.heart.computeAerobicEfficiency
import md.thomas.openoura.cards.links.buildLinksBundle
import md.thomas.openoura.cards.links.buildLinksCardEntries
import md.thomas.openoura.cards.links.computeBedtimeSweetSpot
import md.thomas.openoura.cards.links.computeNocturnalTempHrCurve
import md.thomas.openoura.cards.recovery.buildRecoveryCards
import md.thomas.openoura.cards.recovery.classifyAutonomicQuadrant
import md.thomas.openoura.cards.recovery.computeBanisterPmc
import md.thomas.openoura.cards.recovery.computeFosterMonotony
import md.thomas.openoura.cards.recovery.computeHrvStability
import md.thomas.openoura.cards.recovery.computeOpenReadiness
import md.thomas.openoura.cards.recovery.computeRecoveryStreaks
import md.thomas.openoura.cards.recovery.computeRhrDeviation
import md.thomas.openoura.cards.recovery.computeStrainRecoveryBalance
import md.thomas.openoura.cards.recovery.computeTrainingQuadrantTrail
import md.thomas.openoura.cards.rhythm.buildRhythmCardEntries
import md.thomas.openoura.cards.rhythm.computeChronotypeMctq
import md.thomas.openoura.cards.rhythm.computeConsistencyCalendar
import md.thomas.openoura.cards.ring.buildRingCardEntries
import md.thomas.openoura.cards.sleep.buildSleepCardEntries
import md.thomas.openoura.cards.sleep.computeDurationSpread
import md.thomas.openoura.cards.sleep.computeScheduleConsistency
import md.thomas.openoura.cards.sleep.computeSleepDebtCard
import md.thomas.openoura.cards.sleep.computeSleepRegularityCard
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.Device
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.IllnessBiomarker
import md.thomas.openoura.data.IllnessResult
import md.thomas.openoura.data.LatestVital
import md.thomas.openoura.data.NightMetrics
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.NightSeries
import md.thomas.openoura.data.Profile
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import md.thomas.openoura.data.Vitals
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
import java.io.File
import java.lang.reflect.Modifier
import java.net.URI
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.IdentityHashMap
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * v0.3.0 Master Data-Accuracy, Duplicate-Night Resilience, 4-Day Calibration Honesty,
 * All-Time History Math, and Citation Hygiene QA Watchdog Suite.
 *
 * Covers:
 * 1. Duplicate-Night Resilience: Replays the exact `Sun 12-20` 3-overlapping-nights scenario
 *    (`01:17-06:01`, `01:17-07:48`, `01:17-11:12`) + 3 prior days (`Dec 17-19`) + `steps = null`
 *    across all 8 domain card entry builders, `DashboardDomainCache`, `SummaryTrendAdapter`,
 *    `AggregationsEngine`, `ResearchMetricsEngine`, and `AllTimeGraphEngine`.
 * 2. Null-Step Honesty & Temperature-Delta Scaling (`1.8x`, never `+ 32`) + US Imperial units.
 * 3. 4-Day Calibrating Honesty (`Dec 17-20`): Multi-week gates (`5d`, `7d`, `8d`, `10d`, `14d`, `30d`)
 *    honestly return `CardState.NeedsData` / `null` scores instead of fabricating numbers from 3-4 points.
 * 4. All-Time History & Average Math Torture Tests (`AllTimeGraphEngine.slice` across `7D`, `30D`,
 *    `90D`, `1Y`, `ALL` on sparse gapped, single-point, negative temperature delta, heavy-tie, and
 *    multi-year 5-year series).
 * 5. Citation Registry Integrity: All 138 `CitationRegistry.all` entries have valid `https://` URLs,
 *    deterministic lookup keys, and zero unresolved citation tokens across all card source files.
 */
class V030AccuracyAndHygieneQaTest {

    private val nyZone: ZoneId = ZoneId.of("America/New_York")
    private val dec20Date: LocalDate = LocalDate.of(2026, 12, 20)
    private val dec20NoonUnix: Long = LocalDateTime.of(2026, 12, 20, 12, 30)
        .atZone(nyZone)
        .toEpochSecond()

    // ── Reflective Finite-Number & Clean-Headline Auditor ────────────────────────────────────

    /**
     * Walks an arbitrary engine output or [DomainCardEntry] closure graph, asserting:
     * - Every `Double` / `Float` (including primitive arrays, lists, maps, and captured closure fields)
     *   is strictly finite (`!isNaN() && !isInfinite()`).
     * - Every `String` field (headlines, formatted values, status lines, tooltips) is free of
     *   `"NaN"` and `"Infinity"`.
     */
    private fun assertGraphFiniteAndNoNanStrings(root: Any?, rootLabel: String) {
        val visited = IdentityHashMap<Any, Boolean>()
        val failures = ArrayList<String>()

        fun checkString(s: String, path: String) {
            if (s.contains("NaN") || s.contains("Infinity")) {
                failures.add("$path contains non-finite text: \"$s\"")
            }
        }

        fun walk(obj: Any?, path: String, depth: Int) {
            if (obj == null || depth > 26) return
            when (obj) {
                is Double -> if (!obj.isFinite()) failures.add("$path = $obj")
                is Float -> if (!obj.isFinite()) failures.add("$path = $obj")
                is String -> checkString(obj, path)
                is Boolean, is Int, is Long, is Short, is Byte, is Char, is Enum<*> -> return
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
                            if (Modifier.isStatic(f.modifiers)) continue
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
                "Data hygiene failure(s) in $rootLabel:\n" +
                    failures.take(25).joinToString("\n"),
            )
        }
    }

    // ── Synthetic Replay Fixture: Dec 17-20 (Sun 12-20 3 Overlapping Nights + Null Steps) ───

    private fun stagePattern(epochs: Int): List<Int> = List(epochs) { idx ->
        when (idx % 36) {
            in 0..2 -> 4   // Awake
            in 3..11 -> 1  // Deep
            in 12..26 -> 2 // Light
            else -> 3      // REM
        }
    }

    private fun nightSeries(baseHr: Double, baseHrv: Double, baseTempC: Double, samples: Int = 36): NightSeries =
        NightSeries(
            hr = List(samples) { k -> baseHr + 4.0 * cos(PI * k / (samples - 1).coerceAtLeast(1)) },
            hrv = List(samples) { k -> baseHrv + 6.0 * sin(PI * k / (samples - 1).coerceAtLeast(1)) },
            spo2 = List(samples) { k -> 97.6 + (k % 3) * 0.2 },
            temp = List(samples) { k -> baseTempC + 0.30 * sin(PI * k / (samples - 1).coerceAtLeast(1)) },
            tempSpan = listOf(0.0, 1.0),
            motion = List(samples) { k -> if (k % 9 == 0) 8.0 else 0.4 },
        )

    private fun buildNightRow(
        dateLabel: String,
        onsetYmd: String,
        startDs: Long,
        startHm: String,
        endHm: String,
        inBedMinutes: Double,
        hrvMs: Double,
        rhrBpm: Double,
        skinTempC: Double,
        efficiencyPct: Double = 90.0,
    ): NightRow {
        val inBedH = inBedMinutes / 60.0
        val epochs = (inBedMinutes / 0.5).toInt().coerceAtLeast(24)
        return NightRow(
            date = dateLabel,
            ymd = onsetYmd,
            startDs = startDs,
            start = startHm,
            end = endHm,
            inBedH = inBedH,
            hrvMs = hrvMs,
            rhr = rhrBpm,
            skinTemp = skinTempC,
            spo2Mean = 97.8,
            breathRate = 14.2,
            deepPct = 21.0,
            lightPct = 51.0,
            remPct = 22.0,
            wakePct = 6.0,
            efficiency = efficiencyPct,
            stages = stagePattern(epochs),
            series = nightSeries(baseHr = rhrBpm + 2.0, baseHrv = hrvMs, baseTempC = skinTempC),
            metrics = NightMetrics(
                asleepMin = inBedMinutes * (efficiencyPct / 100.0),
                solMin = 11.0,
                remLatencyMin = 82.0,
                wasoMin = 16.0,
                awakenings = 2,
                cycles = 4,
                fragIndex = 7.2,
                deepFirstHalfPct = 68.0,
                remFirstHalfPct = 34.0,
            ),
        )
    }

    /**
     * Replays Mario's exact `Dec 17-20` 4-day window:
     * - 3 clean prior nights (`2026-12-17`, `2026-12-18`, `2026-12-19` wake mornings)
     * - 3 overlapping `Sun 12-20` nights (`01:17-06:01` [284m], `01:17-07:48` [391m], `01:17-11:12` [595m])
     * - `steps = stepsByDay[day]` (defaults to `null` across all 4 days while `activeKcal` & 96-slot MET
     *   profiles are present — the exact shape that triggers naive `stat.steps ?: 0.0` bugs!)
     * - Symptom Radar `TemperatureDeviation` biomarker (`+0.5°C` delta, `-0.3..+0.3°C` corridor)
     */
    private fun buildSunDec20ReplayContext(
        sunOverlapOrder: List<Int> = listOf(0, 1, 2),
        stepsByDay: Map<String, Double?> = emptyMap(),
        includePrecomputedIllness: Boolean = true,
    ): CardContext {
        val priorNights = listOf(
            // Wake Thu 2026-12-17
            buildNightRow(
                dateLabel = "12-17",
                onsetYmd = "2026-12-16",
                startDs = 1_000_000L,
                startHm = "23:18",
                endHm = "07:06",
                inBedMinutes = 468.0, // 7.80h
                hrvMs = 60.0,
                rhrBpm = 53.0,
                skinTempC = 36.4,
            ),
            // Wake Fri 2026-12-18
            buildNightRow(
                dateLabel = "12-18",
                onsetYmd = "2026-12-17",
                startDs = 1_864_000L,
                startHm = "23:32",
                endHm = "07:14",
                inBedMinutes = 462.0, // 7.70h
                hrvMs = 62.0,
                rhrBpm = 52.0,
                skinTempC = 36.4,
            ),
            // Wake Sat 2026-12-19
            buildNightRow(
                dateLabel = "12-19",
                onsetYmd = "2026-12-18",
                startDs = 2_728_000L,
                startHm = "23:45",
                endHm = "07:33",
                inBedMinutes = 468.0, // 7.80h
                hrvMs = 64.0,
                rhrBpm = 51.0,
                skinTempC = 36.4,
            ),
        )

        // Exact Sun 12-20 3-overlapping-nights bug:
        // 01:17-06:01 (284m = 4.7333h), 01:17-07:48 (391m = 6.5167h), 01:17-11:12 (595m = 9.9167h)
        val sunFragments = listOf(
            buildNightRow(
                dateLabel = "12-20",
                onsetYmd = "2026-12-20",
                startDs = 3_600_000L,
                startHm = "01:17",
                endHm = "06:01",
                inBedMinutes = 284.0,
                hrvMs = 45.0,
                rhrBpm = 58.0,
                skinTempC = 36.1,
                efficiencyPct = 84.0,
            ),
            buildNightRow(
                dateLabel = "12-20",
                onsetYmd = "2026-12-20",
                startDs = 3_600_000L,
                startHm = "01:17",
                endHm = "07:48",
                inBedMinutes = 391.0,
                hrvMs = 52.0,
                rhrBpm = 55.0,
                skinTempC = 36.3,
                efficiencyPct = 87.0,
            ),
            buildNightRow(
                dateLabel = "12-20",
                onsetYmd = "2026-12-20",
                startDs = 3_600_000L,
                startHm = "01:17",
                endHm = "11:12",
                inBedMinutes = 595.0,
                hrvMs = 68.0,
                rhrBpm = 50.0,
                skinTempC = 36.9, // +0.5°C above 36.4°C baseline -> +0.9°F delta
                efficiencyPct = 91.0,
            ),
        )

        val orderedSun = sunOverlapOrder.map { sunFragments[it] }
        val days = listOf("2026-12-17", "2026-12-18", "2026-12-19", "2026-12-20")
        val cals = listOf(310.0, 295.0, 380.0, 340.0)

        val activityDaily = LinkedHashMap<String, DailyStat>()
        val activityProfile = LinkedHashMap<String, List<Double>>()
        for ((idx, day) in days.withIndex()) {
            val stepsVal = stepsByDay[day]
            val distM = stepsVal?.times(0.78)
            activityDaily[day] = DailyStat(
                activeKcal = cals[idx],
                totalKcal = 1760.0 + cals[idx],
                steps = stepsVal,
                distanceM = distM,
            )
            activityProfile[day] = List(96) { slot ->
                when {
                    slot < 28 || slot >= 92 -> 0.9
                    slot in 48..53 -> 3.4
                    slot % 5 == 0 -> 1.9
                    else -> 1.2
                }
            }
        }

        val illness = if (includePrecomputedIllness) {
            IllnessResult(
                available = true,
                status = "MINOR_SIGNS",
                trafficLight = "MINOR_SIGNS",
                score = 0.42,
                decision = 1,
                date = "2026-12-20",
                daysWithData = 4,
                biomarkers = listOf(
                    IllnessBiomarker(
                        type = "TemperatureDeviation",
                        value = 0.5,   // +0.5°C -> MUST render as +0.9°F (never +32.9°F!)
                        lower = -0.3,  // -0.54°F
                        upper = 0.3,   // +0.54°F
                        indicatesSymptoms = true,
                        reason = "Elevated",
                        z = 2.1,
                    ),
                    IllnessBiomarker(
                        type = "LowestHeartRate",
                        value = 50.0,
                        lower = 49.0,
                        upper = 55.0,
                        indicatesSymptoms = false,
                    ),
                ),
            )
        } else {
            null
        }

        val hourlyHrRaw = buildString {
            append("""{"bins":[""")
            var first = true
            for (dIdx in 0..3) {
                val ymd = days[dIdx]
                val d = LocalDate.parse(ymd)
                for (h in 7..20) {
                    val u = d.atTime(h, 0).atZone(nyZone).toEpochSecond()
                    val bpm = 64.0 + (h % 5) * 2.5
                    if (!first) append(',')
                    first = false
                    append("""{"ymd":"$ymd","hour":$h,"minute":0,"unix":$u,"min":${bpm - 4},"median":$bpm,"max":${bpm + 8},"count":12,"beats":12}""")
                }
            }
            append("""],"latest":{"bpm":66.0,"unix":${dec20NoonUnix - 90L}}}""")
        }

        val anchorUnix = dec20NoonUnix - 7_200L
        val events = ArrayList<EventStore.Ev>()
        events.add(
            EventStore.Ev(
                ds = 3_900_000L,
                tag = 0x42,
                json = buildJsonObject { put("unix_time", anchorUnix) },
                cu = anchorUnix,
                body = null,
            ),
        )
        for (slot in 0 until 8) {
            val u = anchorUnix + slot * 900L
            val ds = 3_900_000L + slot * 9_000L
            events.add(
                EventStore.Ev(
                    ds = ds,
                    tag = 128,
                    json = buildJsonObject {
                        put("hr_bpm", buildJsonArray { repeat(8) { add(JsonPrimitive(62.0 + (slot % 4) * 3.0)) } })
                        put("ibi_ms", buildJsonArray { repeat(8) { i -> add(JsonPrimitive(945.0 + (i % 3) * 16.0)) } })
                        put("quality", buildJsonArray { repeat(8) { add(JsonPrimitive(1)) } })
                    },
                    cu = u,
                    body = null,
                ),
            )
            events.add(
                EventStore.Ev(
                    ds = ds + 10L,
                    tag = 80,
                    json = buildJsonObject {
                        put("met", buildJsonArray { repeat(15) { add(JsonPrimitive(1.3 + (slot % 3) * 0.5)) } })
                    },
                    cu = u,
                    body = null,
                ),
            )
            events.add(
                EventStore.Ev(
                    ds = ds + 20L,
                    tag = 83,
                    json = buildJsonObject {
                        put("state", 1)
                        put("text", "worn")
                    },
                    cu = u,
                    body = null,
                ),
            )
        }

        val telemetry = RawRingTelemetry(
            ibiMs = List(72) { i -> 930.0 + (i % 5) * 14.0 },
            tempsC = List(16) { i -> (anchorUnix + i * 300L) to (35.9 + (i % 4) * 0.15) },
            batterySamples = listOf(
                BatterySample(anchorUnix - 43_200L, pct = 92, voltageMv = 4085),
                BatterySample(anchorUnix, pct = 84, voltageMv = 4020),
                BatterySample(dec20NoonUnix - 60L, pct = 82, voltageMv = 4005),
            ),
            motionSamples = List(12) { i -> MotionSample(anchorUnix + i * 600L, motionSeconds = (i % 4) * 5.0) },
            hrBpmSamples = List(48) { i -> 60.0 + (i % 8) * 2.0 },
        )

        val summary = Summary(
            device = Device(
                serial = "QA-V030-RING4",
                firmware = "2.10.4",
                batteryPct = 82,
                daysOfData = 4.0,
                nights = 4,
                syncedHm = "12:29",
            ),
            nights = priorNights + orderedSun,
            vitals = Vitals(
                hr = LatestVital(latest = 66.0, hm = "12:28", atUnix = dec20NoonUnix - 90L),
            ),
            activityProfile = activityProfile,
            activityDaily = activityDaily,
            profile = Profile(
                sex = "male",
                age = 31.0,
                heightM = 1.8288,   // 6 ft 0 in (72.0 in)
                weightKg = 81.6466, // 180.0 lbs
            ),
            illness = illness,
        )

        return CardContext(
            summary = summary,
            hourlyHrRaw = hourlyHrRaw,
            quickRaw = """{"device":{"battery_pct":82},"event_counts":[{"kind":"hr_ibi","count":64},{"kind":"met","count":8}]}""",
            livePulse = Core.LivePulse(
                totalEvents = events.size.toLong(),
                lastSyncUnix = dec20NoonUnix - 60L,
                latestBpm = 66.0,
                latestHrUnix = dec20NoonUnix - 90L,
                beatsToday = 64,
            ),
            telemetry = telemetry,
            events = events,
            nowUnix = dec20NoonUnix,
        )
    }

    // ═══════════════════════════════════════════════════════════════════════════════════════
    // 1. Duplicate-Night Resilience Across All 8 Card Builders & All Engines
    // ═══════════════════════════════════════════════════════════════════════════════════════

    @Test
    fun sunDec20ThreeOverlappingNightsAndNullSteps_allDomainCardBuildersAndEnginesResilientAndFinite() {
        val ctx = buildSunDec20ReplayContext()
        val s = ctx.summary

        // 1. Execute EVERY domain card builder directly
        val domainBuilders: List<Pair<DataDomain, List<DomainCardEntry>>> = listOf(
            DataDomain.HEART to buildHeartCardEntries(ctx),
            DataDomain.SLEEP to buildSleepCardEntries(ctx),
            DataDomain.ACTIVITY to buildActivityCardEntries(ctx),
            DataDomain.RECOVERY to buildRecoveryCards(ctx),
            DataDomain.BODY to buildBodyCardEntries(ctx),
            DataDomain.RHYTHM to buildRhythmCardEntries(ctx),
            DataDomain.LINKS to buildLinksCardEntries(ctx),
            DataDomain.RING to buildRingCardEntries(ctx),
        )

        var totalDomainCards = 0
        for ((domain, entries) in domainBuilders) {
            assertTrue("Expected non-empty card entries for ${domain.name}", entries.isNotEmpty())
            val keys = entries.map { it.key }
            assertEquals("Duplicate card keys in ${domain.name}: $keys", keys.size, keys.distinct().size)
            for (entry in entries) {
                assertTrue("Blank key in ${domain.name}", entry.key.isNotBlank())
                assertTrue("Blank section for ${entry.key} in ${domain.name}", entry.section.isNotBlank())
            }
            // Audit all captured closure fields (eagerly computed engine models, headlines, series)
            assertGraphFiniteAndNoNanStrings(entries, "cardBuilder.${domain.name.lowercase()}")
            totalDomainCards += entries.size
        }
        assertEquals("Expected all 116 Data-tab domain cards across the 8 builders", 116, totalDomainCards)

        // Verify DashboardDomainCache resolves every cataloged domain widget against this context
        val cache = DashboardDomainCache(ctx)
        for (widget in DashboardWidgetCatalog.all) {
            val pair = DashboardWidgetCatalog.extractDomainCardKey(widget.id) ?: continue
            val resolved = cache.find(pair.first, pair.second)
            assertNotNull("Catalog widget ${widget.id} missing from ${pair.first} card builder", resolved)
        }

        // 2. Run ALL domain compute engines + Trends + Aggregations + Research + AllTimeGraphEngine
        AdversarialEnginesStressTest.runAllDomainEnginesAndAssertFinite(
            ctx = ctx,
            zone = nyZone,
            anchorDate = dec20Date,
        )

        assertGraphFiniteAndNoNanStrings(buildHourlyHrShowcase(decodeHourlyHr(ctx.hourlyHrRaw)), "agg.hourlyHr")
        assertGraphFiniteAndNoNanStrings(buildCircadianActivity(s), "agg.circadianActivity")
        assertGraphFiniteAndNoNanStrings(buildDayOfWeekRhythm(s), "agg.dayOfWeek")
        assertGraphFiniteAndNoNanStrings(buildSleepTimingShowcase(s), "agg.sleepTiming")
        assertGraphFiniteAndNoNanStrings(buildPhysiologyAndCorrelations(s), "agg.physiology")
        assertGraphFiniteAndNoNanStrings(buildResearchLab(s, ctx.telemetry), "research.lab")
        assertGraphFiniteAndNoNanStrings(computeDnaRingSynergy(null, s), "dna.synergy.null")

        for (metric in TrendMetric.entries) {
            for (range in TrendTimeRange.entries) {
                val bundle = SummaryTrendAdapter.buildBundle(
                    summary = s,
                    metric = metric,
                    range = range,
                    anchorEndDate = dec20Date,
                )
                assertGraphFiniteAndNoNanStrings(bundle, "trends.${metric.id}.${range.name}")
            }
            val allTime = SummaryAllTimeSeries.forTrend(s, metric)
            assertGraphFiniteAndNoNanStrings(allTime, "allTime.series.${metric.id}")
            if (allTime != null) {
                for (r in AllTimeRange.entries) {
                    val sliced = AllTimeGraphEngine.slice(allTime.points, r)
                    assertGraphFiniteAndNoNanStrings(sliced, "allTime.slice.${metric.id}.${r.name}")
                }
            }
        }
    }

    @Test
    fun duplicateAndOverlappingNights_primarySelectionWakeDateAndIntervalMergeAccuracy() {
        // Clean baseline reference with only the single longest 01:17-11:12 session on Sun 12-20
        val cleanCtx = buildSunDec20ReplayContext(sunOverlapOrder = listOf(2))
        val cleanSri = computeSleepRegularityCard(cleanCtx.summary)

        // Test every permutation of Sun 12-20 overlapping fragments:
        // [01:17-06:01, 01:17-07:48, 01:17-11:12], reversed, and middle-longest
        val orders = listOf(
            listOf(0, 1, 2),
            listOf(2, 1, 0),
            listOf(1, 2, 0),
        )
        for (order in orders) {
            val s = buildSunDec20ReplayContext(sunOverlapOrder = order).summary

            // Post-midnight onset (01:17 -> 06:01 / 07:48 / 11:12 on ymd = 2026-12-20) MUST map to 2026-12-20
            val sunRows = s.nights.filter { it.ymd == "2026-12-20" }
            assertEquals(3, sunRows.size)
            for (row in sunRows) {
                assertEquals("2026-12-20", s.wakeYmd(row))
            }

            // Distinct calendar days must remain 4 (Dec 20..17 newest-first), never 6
            assertEquals(
                listOf("2026-12-20", "2026-12-19", "2026-12-18", "2026-12-17"),
                s.days,
            )

            // Primary night selector must deterministically pick 01:17-11:12 (595m = 9.9167h, HRV 68, RHR 50)
            val primarySun = s.nightForDay("2026-12-20")
            assertNotNull(primarySun)
            assertEquals("11:12", primarySun!!.end)
            assertEquals(595.0 / 60.0, primarySun.inBedH!!, 1e-6)
            assertEquals(68.0, primarySun.hrvMs!!, 1e-6)
            assertEquals(50.0, primarySun.rhr!!, 1e-6)

            // Nightly series & AllTimeSeries must emit 1 point per wake date (4 points total, never 6)
            val hrvSeries = s.nightlySeries { it.hrvMs }
            assertEquals(4, hrvSeries.size)
            assertEquals(68.0, hrvSeries.last().value, 1e-6)

            val allTimeSleep = SummaryAllTimeSeries.forTrend(s, TrendMetric.SLEEP_DURATION)
            assertNotNull(allTimeSleep)
            assertEquals(4, allTimeSleep!!.points.size)
            // OVERLAP_MERGED_SUM merges [01:17..06:01] U [01:17..07:48] U [01:17..11:12] = 595 min (9.9167h),
            // NEVER 284 + 391 + 595 = 1270 min (21.17h)!
            assertEquals(595.0 / 60.0, allTimeSleep.points.last().value, 1e-6)

            val sleepBundle = SummaryTrendAdapter.buildBundle(
                summary = s,
                metric = TrendMetric.SLEEP_DURATION,
                range = TrendTimeRange.DAYS_7,
                anchorEndDate = dec20Date,
            )
            assertEquals(4, sleepBundle.points.size)
            val sunPoint = sleepBundle.points.last()
            assertEquals(dec20Date, sunPoint.localDay)
            assertEquals(595.0 / 60.0, sunPoint.value, 1e-6)

            // SRI noon-to-noon boolean grid union must be idempotent across overlapping fragments
            val overlapSri = computeSleepRegularityCard(s)
            assertEquals(cleanSri.nightsCount, overlapSri.nightsCount)
            assertEquals(cleanSri.sriScore!!, overlapSri.sriScore!!, 1e-9)
        }

        // Non-overlapping Main Sleep (01:00-08:00 = 7.0h) + Afternoon Nap (14:00-14:45 = 0.75h) on same wake date:
        // SLEEP_DURATION merges to 7.75h total, while HRV/RESTING_HR/SKIN_TEMP stick strictly to the 7.0h primary sleep!
        val mainNight = buildNightRow(
            dateLabel = "12-20",
            onsetYmd = "2026-12-20",
            startDs = 4_000_000L,
            startHm = "01:00",
            endHm = "08:00",
            inBedMinutes = 420.0, // 7.0h
            hrvMs = 70.0,
            rhrBpm = 49.0,
            skinTempC = 36.5,
        )
        val afternoonNap = buildNightRow(
            dateLabel = "12-20",
            onsetYmd = "2026-12-20",
            startDs = 4_468_000L,
            startHm = "14:00",
            endHm = "14:45",
            inBedMinutes = 45.0, // 0.75h
            hrvMs = 38.0,
            rhrBpm = 64.0,
            skinTempC = 37.1,
        )
        val biphasicSummary = Summary(nights = listOf(afternoonNap, mainNight))
        val mergedSleep = SummaryTrendAdapter.buildAllDailyPoints(biphasicSummary, TrendMetric.SLEEP_DURATION)
        assertEquals(7.75, mergedSleep.getValue(dec20Date).value, 1e-6)
        assertEquals(2, mergedSleep.getValue(dec20Date).sourceRecordIds.size)

        val primaryHrv = SummaryTrendAdapter.buildAllDailyPoints(biphasicSummary, TrendMetric.HRV)
        val primaryRhr = SummaryTrendAdapter.buildAllDailyPoints(biphasicSummary, TrendMetric.RESTING_HR)
        assertEquals(70.0, primaryHrv.getValue(dec20Date).value, 1e-6)
        assertEquals(49.0, primaryRhr.getValue(dec20Date).value, 1e-6)
    }

    // ═══════════════════════════════════════════════════════════════════════════════════════
    // 2. Null-Step Honesty & Temperature-Delta 1.8x Scaling (Never +32)
    // ═══════════════════════════════════════════════════════════════════════════════════════

    @Test
    fun nullStepsHonesty_neverCoercedToZeroInAveragesCorrelationsOrPartialWindows() {
        // Case A: All 4 days have activeKcal & MET profiles, but steps = null across the board
        val allNullCtx = buildSunDec20ReplayContext(stepsByDay = emptyMap())
        val sNull = allNullCtx.summary

        val stepsCard = computeStepsAndTier(sNull)
        assertTrue("Steps card must be NeedsData when steps are all null", stepsCard.state is CardState.NeedsData)
        assertEquals(0, stepsCard.observedDays)
        assertNull(stepsCard.latestSteps)
        assertNull("avg7d must be null (never 0.0) when steps are null", stepsCard.avg7d)
        assertNull("avg30d must be null (never 0.0) when steps are null", stepsCard.avg30d)
        assertTrue(stepsCard.recentDays.isEmpty())

        val trendSteps = SummaryTrendAdapter.buildBundle(
            summary = sNull,
            metric = TrendMetric.STEPS,
            range = TrendTimeRange.DAYS_7,
            anchorEndDate = dec20Date,
        )
        assertTrue("TrendMetric.STEPS must emit zero points when steps are null", trendSteps.points.isEmpty())
        assertEquals(0, trendSteps.coverage.observedDays)
        assertNull(trendSteps.coverage.observedDayMean)
        assertNull(SummaryAllTimeSeries.forTrend(sNull, TrendMetric.STEPS))

        val dow = buildDayOfWeekRhythm(sNull)
        assertNull("weekdayAvgSteps must be null when steps are null", dow.weekdayAvgSteps)
        assertNull("weekendAvgSteps must be null when steps are null", dow.weekendAvgSteps)
        for (b in dow.buckets) {
            assertEquals("Bucket ${b.shortLabel} stepsCount must be 0", 0, b.stepsCount)
            assertNull("Bucket ${b.shortLabel} avgSteps must be null (never 0.0)", b.avgSteps)
        }
        // Meanwhile active calories ARE observed on Thu/Fri/Sat/Sun!
        assertTrue(dow.buckets.sumOf { it.activeCalCount } == 4)
        assertTrue(dow.buckets.any { it.avgActiveCal != null })

        val phys = buildPhysiologyAndCorrelations(sNull)
        val stepsHrvCorr = phys.correlations.first { it.label.contains("Steps", ignoreCase = true) }
        assertEquals(0, stepsHrvCorr.nPairs)
        assertNull(stepsHrvCorr.pearsonR)
        assertNull(stepsHrvCorr.spearmanRho)

        val acwr = computeAcwr(sNull)
        assertEquals(0, acwr.observedDays)
        assertNull(acwr.latestAcwr)
        assertTrue(acwr.points.isEmpty())

        val streaks = computeStreaksAndBests(sNull)
        assertNull(streaks.bestSteps)
        assertEquals(0, streaks.currentStreak7500)
        assertEquals(0, streaks.longestStreak7500)
        assertNotNull(streaks.bestActiveCal)

        // Case B: Partial null steps (Thu=8,000, Fri=null, Sat=10,000, Sun=null)
        // True 7d average MUST be (8,000 + 10,000) / 2 = 9,000.0 (NEVER (8,000 + 0 + 10,000 + 0) / 4 = 4,500.0!)
        val partialCtx = buildSunDec20ReplayContext(
            stepsByDay = mapOf(
                "2026-12-17" to 8_000.0,  // Thu (weekday)
                "2026-12-18" to null,     // Fri (weekday, null steps but 295 active cal)
                "2026-12-19" to 10_000.0, // Sat (weekend)
                "2026-12-20" to null,     // Sun (weekend, null steps but 340 active cal)
            ),
        )
        val sPartial = partialCtx.summary

        val partialStepsCard = computeStepsAndTier(sPartial)
        assertEquals(CardState.Ready, partialStepsCard.state)
        assertEquals(2, partialStepsCard.observedDays)
        assertEquals(9_000.0, partialStepsCard.avg7d!!, 1e-6)
        assertEquals(9_000.0, partialStepsCard.avg30d!!, 1e-6)

        val partialTrend = SummaryTrendAdapter.buildBundle(
            summary = sPartial,
            metric = TrendMetric.STEPS,
            range = TrendTimeRange.DAYS_7,
            anchorEndDate = dec20Date,
        )
        assertEquals(2, partialTrend.coverage.observedDays)
        assertEquals(9_000.0, partialTrend.coverage.observedDayMean!!, 1e-6)
        assertEquals(8_000.0, partialTrend.coverage.minObserved!!, 1e-6)
        assertEquals(10_000.0, partialTrend.coverage.maxObserved!!, 1e-6)

        val partialAllTime = SummaryAllTimeSeries.forTrend(sPartial, TrendMetric.STEPS)
        assertNotNull(partialAllTime)
        val partialSliced = AllTimeGraphEngine.slice(partialAllTime!!.points, AllTimeRange.D7)!!
        assertEquals(2, partialSliced.visible.size)
        assertEquals(9_000.0, partialSliced.mean, 1e-6)

        val partialDow = buildDayOfWeekRhythm(sPartial)
        assertEquals(8_000.0, partialDow.weekdayAvgSteps!!, 1e-6)
        assertEquals(10_000.0, partialDow.weekendAvgSteps!!, 1e-6)
    }

    @Test
    fun temperatureDeltaAndUsImperialScaling_strict1p8xDeltaNeverPlus32() {
        // 1. Core Units.kt delta vs absolute temperature invariants
        assertEquals(0.0, Units.deltaCToF(0.0), 1e-12)
        assertEquals(1.8, Units.deltaCToF(1.0), 1e-12)
        assertEquals(0.9, Units.deltaCToF(0.5), 1e-12)
        assertEquals(-0.9, Units.deltaCToF(-0.5), 1e-12)
        assertEquals(-2.25, Units.deltaCToF(-1.25), 1e-12)
        assertEquals(Units.cToF(37.0) - Units.cToF(36.5), Units.deltaCToF(0.5), 1e-9)

        assertEquals("+0.0°F", Units.fmtDeltaTempF(0.0, decimals = 1))
        assertEquals("+0.9°F", Units.fmtDeltaTempF(0.5, decimals = 1))
        assertEquals("-0.9°F", Units.fmtDeltaTempF(-0.5, decimals = 1))
        assertEquals("98.6°F", Units.fmtTempF(37.0, decimals = 1))

        // 2. Symptom Radar TemperatureDeviation (+0.5°C -> +0.9°F, NEVER +32.9°F!)
        val ctx = buildSunDec20ReplayContext()
        val radar = computeSymptomRadarSummary(ctx.summary)
        assertEquals(CardState.Ready, radar.state)
        val tempBio = radar.biomarkers.first { it.type == "TemperatureDeviation" }
        assertEquals(0.9, tempBio.valueDisplay, 1e-9)
        assertEquals(-0.54, tempBio.lowerDisplay, 1e-9)
        assertEquals(0.54, tempBio.upperDisplay, 1e-9)
        assertEquals("+0.9°F", tempBio.formattedValue)
        assertEquals("-0.5°F to +0.5°F", tempBio.formattedRange)
        assertFalse("Temp delta must never include +32 offset", tempBio.formattedValue.contains("32"))

        // 3. Nightly skin temperature deviation vs causal personal baseline:
        // Dec 17-19 = 36.4°C (97.52°F), Dec 20 primary night = 36.9°C (98.42°F) -> delta = +0.5°C = +0.9°F
        val nightlyTemp = computeNightlyTempDeviation(ctx.summary)
        assertEquals(CardState.Ready, nightlyTemp.state)
        assertEquals("Must deduplicate 3 overlapping Sun 12-20 rows into 4 valid nights", 4, nightlyTemp.validNights)
        assertEquals(98.42, nightlyTemp.latestTempF!!, 1e-6)
        assertEquals(97.52, nightlyTemp.latestBaselineF!!, 1e-6)
        assertEquals(0.9, nightlyTemp.latestDeltaF!!, 1e-6)

        // Negative temperature delta check (-0.5°C -> -0.9°F)
        val coolNight = buildNightRow(
            dateLabel = "12-21",
            onsetYmd = "2026-12-20",
            startDs = 4_500_000L,
            startHm = "23:20",
            endHm = "07:10",
            inBedMinutes = 470.0,
            hrvMs = 63.0,
            rhrBpm = 51.0,
            skinTempC = 35.9, // -0.5°C vs 36.4°C median prior baseline
        )
        val coolSummary = ctx.summary.copy(nights = ctx.summary.nights + coolNight)
        val coolDev = computeNightlyTempDeviation(coolSummary)
        assertEquals(-0.9, coolDev.latestDeltaF!!, 1e-6)

        // 4. Within-night nocturnal temperature-HR curve delta from onset scales by 1.8x (never +32)
        val tempHr = computeNocturnalTempHrCurve(ctx.summary)
        assertEquals(CardState.Ready, tempHr.state)
        assertEquals(0.0, tempHr.points.first().tempDeltaFromOnsetF!!, 1e-9)
        for (pt in tempHr.points) {
            val d = pt.tempDeltaFromOnsetF
            if (d != null) {
                assertTrue("Within-night temp delta ($d°F) must be physiological, never +32 shifted", d in -10.0..10.0)
            }
        }

        // 5. Aggregations Thermal Drift & US Imperial body/distance checks (lbs, ft/in, mi, °F)
        val phys = buildPhysiologyAndCorrelations(ctx.summary)
        assertEquals(4, phys.thermalPoints.size)
        // Median across [97.52, 97.52, 97.52, 98.42] is 97.52°F -> Sun 12-20 drift = +0.9°F
        assertEquals(0.9, phys.thermalPoints.last().deltaF, 1e-6)

        assertEquals(180.0, Units.kgToLbs(81.6466), 0.05)
        assertEquals("1.0 mi", Units.fmtMiles(1609.344))

        val bodyMass = computeBodyMassRange(ctx.summary.profile)
        assertEquals(CardState.Ready, bodyMass.state)
        assertEquals(180.0, bodyMass.weightLbs!!, 0.05)
        assertEquals(6, bodyMass.heightFeet)
        assertEquals(0, bodyMass.heightInches)

        val distSummary = ctx.summary.copy(
            activityDaily = mapOf(
                "2026-12-20" to DailyStat(
                    steps = 2_112.0,
                    distanceM = 1_609.344, // exact 1.00 mile -> 5,280 ft / 2,112 steps = 2.50 ft stride
                    activeKcal = 120.0,
                    totalKcal = 1880.0,
                ),
            ),
        )
        val distResult = computeDistanceMiles(distSummary)
        assertEquals(CardState.Ready, distResult.state)
        assertEquals(1.0, distResult.latestMiles!!, 1e-4)
        assertEquals(2.5, distResult.avgStrideFeet!!, 1e-3)
    }

    // ═══════════════════════════════════════════════════════════════════════════════════════
    // 3. 4-Day Calibrating Honesty (Dec 17-20)
    // ═══════════════════════════════════════════════════════════════════════════════════════

    @Test
    fun fourDayCalibratingHonesty_dec17ToDec20MultiWeekGatesReturnNeedsDataNotFakeScores() {
        // Populate real steps across all 4 days (Dec 17-20) AND keep the 3 overlapping Sun 12-20 rows
        // (6 raw NightRows total across only 4 distinct wake dates!) without precomputed illness/sleepDebt.
        // Every >=5d, >=7d, >=8d, >=10d, >=14d, and >=30d gate MUST stay NeedsData / null!
        val ctx = buildSunDec20ReplayContext(
            stepsByDay = mapOf(
                "2026-12-17" to 7_800.0,
                "2026-12-18" to 8_400.0,
                "2026-12-19" to 10_200.0,
                "2026-12-20" to 6_900.0,
            ),
            includePrecomputedIllness = false,
        )
        val s = ctx.summary

        // Recovery multi-day & multi-week gates (5d, 7d, 8d, 10d, 14d)
        val readiness = computeOpenReadiness(s) // requires 8 nights
        assertEquals(4, readiness.pairedNights)
        assertNull("OpenReadiness must not fabricate a score on 4 days", readiness.score)
        assertNull(readiness.dayType)

        val corridor = computeLnRmssdCorridor(s) // SWC requires 7 prior nights
        assertEquals(4, corridor.validNights)
        assertNull(corridor.latestSwcLow)
        assertNull(corridor.latestSwcHigh)
        assertNull(corridor.state)

        assertNull("HRV CV stability requires 7 nights", computeHrvStability(s).state)
        assertNull("RHR baseline deviation requires 8 nights", computeRhrDeviation(s).state)
        assertNull("Autonomic quadrant requires 5 nights", classifyAutonomicQuadrant(buildPhysiologyAndCorrelations(s)).latestQuadrant)

        val acwr = computeAcwr(s) // requires 7 days
        assertEquals(4, acwr.observedDays)
        assertNull(acwr.latestAcwr)
        assertNull(acwr.zone)

        val foster = computeFosterMonotony(s) // requires 7 days
        assertEquals(4, foster.observedDays)
        assertNull(foster.latestMonotony)
        assertNull(foster.state)

        val banister = computeBanisterPmc(s) // requires 14 days
        assertNull(banister.latestCtl)
        assertNull(banister.latestAtl)
        assertNull(banister.latestTsb)

        val strainRec = computeStrainRecoveryBalance(s) // requires 10 paired days
        assertNull(strainRec.balanceGap)
        assertNull(strainRec.state)

        val recStreaks = computeRecoveryStreaks(s) // requires 10 nights
        assertEquals(4, recStreaks.pairedNights)
        assertEquals(0, recStreaks.evaluatedNights)
        assertNull(recStreaks.last14Pct)

        assertTrue(computeTrainingQuadrantTrail(s).state is CardState.NeedsData) // requires 5 paired days

        // Sleep >=5d gates (must count 4 wake days, NOT 6 raw NightRows!)
        val debt = computeSleepDebtCard(s)
        assertTrue("Sleep debt requires 5 nights, got ${debt.state}", debt.state is CardState.NeedsData)
        assertNull(debt.debtMin)
        assertTrue(computeDurationSpread(s).state is CardState.NeedsData)
        assertTrue(computeScheduleConsistency(s).state is CardState.NeedsData)

        // Body >=5d / >=7d gates
        assertTrue(computeThermalStability(s).state is CardState.NeedsData)
        assertTrue(computeRespiratoryStability(s).state is CardState.NeedsData)
        val radarNoPrecomp = computeSymptomRadarSummary(s) // requires 7 nights without precomputed model
        assertTrue(radarNoPrecomp.state is CardState.NeedsData)
        assertTrue(radarNoPrecomp.biomarkers.isEmpty())

        // Heart >=5d aerobic efficiency gate
        assertTrue(computeAerobicEfficiency(ctx, nyZone).state is CardState.NeedsData)

        // Rhythm >=5d gates
        assertTrue(computeConsistencyCalendar(s).state is CardState.NeedsData)
        assertTrue(computeChronotypeMctq(s).state is CardState.NeedsData) // needs 3 weekday + 2 weekend nights

        // Links bivariate correlations (need >=5 paired days) & N-of-1 experiments (need >=6) & sweet spot (need >=10)
        val links = buildLinksBundle(ctx)
        assertTrue(links.strongestLinks.state is CardState.NeedsData)
        assertTrue(links.correlationMatrix.state is CardState.NeedsData)
        assertTrue(links.activityToRecovery.state is CardState.NeedsData)
        assertTrue(links.activityToSleep.state is CardState.NeedsData)
        assertTrue(links.bedtimeToRecovery.state is CardState.NeedsData)
        assertTrue(links.sleepToNextActivity.state is CardState.NeedsData)
        assertTrue(links.thermalCardiac.state is CardState.NeedsData)
        assertTrue(links.activityExperiment.state is CardState.NeedsData)
        assertTrue(links.bedtimeExperiment.state is CardState.NeedsData)
        assertTrue(links.sleepThresholdExperiment.state is CardState.NeedsData)
        assertTrue(links.lagExplorer.state is CardState.NeedsData)
        assertTrue(computeBedtimeSweetSpot(s).state is CardState.NeedsData)

        // Trends causal personal baseline (requires minSamples = 5 strictly prior days -> all null on 4 days)
        for (metric in TrendMetric.entries) {
            val bundle = SummaryTrendAdapter.buildBundle(
                summary = s,
                metric = metric,
                range = TrendTimeRange.ALL,
                anchorEndDate = dec20Date,
            )
            for (bp in bundle.baselinePoints) {
                assertNull("Fake 4-day baselineMedian on ${metric.id} @ ${bp.date}", bp.baselineMedian)
                assertNull("Fake 4-day robustZ on ${metric.id} @ ${bp.date}", bp.robustZ)
            }
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════════════════
    // 4. All-Time History & Average Math Torture Tests
    // ═══════════════════════════════════════════════════════════════════════════════════════

    private fun referenceQuantileType7(sorted: List<Double>, p: Double): Double {
        if (sorted.size == 1) return sorted[0]
        val pos = p * (sorted.size - 1).toDouble()
        val lo = floor(pos).toInt().coerceIn(0, sorted.lastIndex)
        val hi = ceil(pos).toInt().coerceIn(0, sorted.lastIndex)
        val frac = pos - lo.toDouble()
        return sorted[lo] + (sorted[hi] - sorted[lo]) * frac
    }

    private fun assertExactSliceStats(
        points: List<AllTimePoint>,
        range: AllTimeRange,
        expectedValuesInOrder: List<Double>,
        expectedTotalRecordedDays: Int,
        label: String,
    ) {
        val stats = AllTimeGraphEngine.slice(points, range)
        assertNotNull("Expected non-null slice for $label ($range)", stats)
        stats!!
        assertEquals("$label ($range) visible count", expectedValuesInOrder.size, stats.visible.size)
        assertEquals("$label ($range) totalRecordedDays", expectedTotalRecordedDays, stats.totalRecordedDays)

        val expectedMean = expectedValuesInOrder.sum() / expectedValuesInOrder.size.toDouble()
        val sorted = expectedValuesInOrder.sorted()
        val expectedMin = sorted.first()
        val expectedMax = sorted.last()
        val expectedMedian = referenceQuantileType7(sorted, 0.50)
        val expectedP25 = referenceQuantileType7(sorted, 0.25)
        val expectedP75 = referenceQuantileType7(sorted, 0.75)

        assertEquals("$label ($range) mean", expectedMean, stats.mean, 1e-9)
        assertEquals("$label ($range) median", expectedMedian, stats.median, 1e-9)
        assertEquals("$label ($range) p25", expectedP25, stats.p25, 1e-9)
        assertEquals("$label ($range) p75", expectedP75, stats.p75, 1e-9)
        assertEquals("$label ($range) min", expectedMin, stats.min, 1e-9)
        assertEquals("$label ($range) max", expectedMax, stats.max, 1e-9)
    }

    @Test
    fun allTimeGraphEngineTorture_sparseSingleNegativeTempDeltasTiesAndMultiYearExactMath() {
        val anchor = LocalDate.of(2026, 12, 20)

        // 1. Sparse calendar-gapped series testing exact inclusive boundary cutoffs:
        // D7 -> [anchor-6d .. anchor], D30 -> [anchor-29d .. anchor], D90 -> [anchor-89d .. anchor],
        // Y1 -> [anchor-364d .. anchor], ALL -> everything
        val sparseShuffled = listOf(
            AllTimePoint(anchor.minusDays(600).toString(), 10.0), // ALL only
            AllTimePoint(anchor.minusDays(365).toString(), 20.0), // ALL only (1 day outside Y1!)
            AllTimePoint(anchor.minusDays(364).toString(), 30.0), // Y1, ALL
            AllTimePoint(anchor.minusDays(90).toString(), 40.0),  // Y1, ALL (1 day outside D90!)
            AllTimePoint(anchor.minusDays(89).toString(), 50.0),  // D90, Y1, ALL
            AllTimePoint(anchor.minusDays(30).toString(), 60.0),  // D90, Y1, ALL (1 day outside D30!)
            AllTimePoint(anchor.minusDays(29).toString(), 70.0),  // D30, D90, Y1, ALL
            AllTimePoint(anchor.minusDays(7).toString(), 80.0),   // D30, D90, Y1, ALL (1 day outside D7!)
            AllTimePoint(anchor.minusDays(6).toString(), 90.0),   // D7, D30, D90, Y1, ALL
            AllTimePoint(anchor.toString(), 110.0),               // D7, D30, D90, Y1, ALL
            AllTimePoint(anchor.minusDays(2).toString(), Double.NaN), // must be ignored cleanly
            AllTimePoint("   ", 999.0),                           // must be ignored cleanly
        ).shuffled(java.util.Random(42L))

        assertExactSliceStats(sparseShuffled, AllTimeRange.D7, listOf(90.0, 110.0), 10, "sparse")
        assertExactSliceStats(sparseShuffled, AllTimeRange.D30, listOf(70.0, 80.0, 90.0, 110.0), 10, "sparse")
        assertExactSliceStats(sparseShuffled, AllTimeRange.D90, listOf(50.0, 60.0, 70.0, 80.0, 90.0, 110.0), 10, "sparse")
        assertExactSliceStats(sparseShuffled, AllTimeRange.Y1, listOf(30.0, 40.0, 50.0, 60.0, 70.0, 80.0, 90.0, 110.0), 10, "sparse")
        assertExactSliceStats(sparseShuffled, AllTimeRange.ALL, listOf(10.0, 20.0, 30.0, 40.0, 50.0, 60.0, 70.0, 80.0, 90.0, 110.0), 10, "sparse")

        // 2. Single-point series (positive, zero, and negative temperature delta) across ALL 5 ranges
        for (singleVal in listOf(-1.35, 0.0, 64.2)) {
            val single = listOf(AllTimePoint("2026-12-20", singleVal))
            for (range in AllTimeRange.entries) {
                assertExactSliceStats(single, range, listOf(singleVal), 1, "single($singleVal)")
            }
        }

        // 3. Negative & mixed-sign temperature deltas (°F)
        val mixedDeltas = listOf(-1.80, -0.90, -0.45, -0.18, 0.00, 0.36, 0.90)
        val mixedDeltaPts = mixedDeltas.mapIndexed { idx, v ->
            AllTimePoint(anchor.minusDays((6 - idx).toLong()).toString(), v)
        }
        for (range in AllTimeRange.entries) {
            assertExactSliceStats(mixedDeltaPts, range, mixedDeltas, 7, "mixedTempDeltas")
        }

        val allNegativeDeltas = listOf(-2.50, -2.00, -1.50, -1.00, -0.50)
        val allNegPts = allNegativeDeltas.mapIndexed { idx, v ->
            AllTimePoint(anchor.minusDays((4 - idx).toLong()).toString(), v)
        }
        for (range in AllTimeRange.entries) {
            assertExactSliceStats(allNegPts, range, allNegativeDeltas, 5, "allNegTempDeltas")
        }

        // 4. Heavy ties & bimodal ties
        val heavyTies = listOf(50.0, 50.0, 50.0, 70.0, 70.0, 70.0, 70.0, 90.0)
        val heavyTiePts = heavyTies.mapIndexed { idx, v ->
            AllTimePoint(anchor.minusDays((heavyTies.size - 1 - idx).toLong()).toString(), v)
        }
        assertExactSliceStats(heavyTiePts, AllTimeRange.D30, heavyTies, 8, "heavyTies")
        assertExactSliceStats(heavyTiePts, AllTimeRange.D7, heavyTies.takeLast(7), 8, "heavyTies7d")

        val constantNegTies = List(12) { idx ->
            AllTimePoint(anchor.minusDays((11 - idx).toLong()).toString(), -0.72)
        }
        for (range in AllTimeRange.entries) {
            val expectedCount = if (range == AllTimeRange.D7) 7 else 12
            assertExactSliceStats(constantNegTies, range, List(expectedCount) { -0.72 }, 12, "constantNegTies")
        }

        // 5. Multi-year 5-year series (1,826 days: 2022-01-01..2026-12-31, spanning leap day 2024-02-29)
        val fiveYearStart = LocalDate.of(2022, 1, 1)
        val totalDays = 1_826 // 2022 (365) + 2023 (365) + 2024 leap (366) + 2025 (365) + 2026 (365)
        val multiYearValues = DoubleArray(totalDays) { i ->
            when (i) {
                412 -> -3.60 // global min trough
                1_289 -> 142.75 // global max spike
                else -> 58.0 + 9.5 * sin(2.0 * PI * i / 365.25) + ((i * 17) % 11 - 5) * 0.75
            }
        }
        val multiYearPts = (0 until totalDays).map { i ->
            AllTimePoint(fiveYearStart.plusDays(i.toLong()).toString(), multiYearValues[i])
        }
        assertEquals("2026-12-31", multiYearPts.last().day)
        assertTrue("Expected leap day 2024-02-29 in 5Y series", multiYearPts.any { it.day == "2024-02-29" })

        assertExactSliceStats(multiYearPts, AllTimeRange.D7, multiYearValues.takeLast(7), totalDays, "multiYear5Y")
        assertExactSliceStats(multiYearPts, AllTimeRange.D30, multiYearValues.takeLast(30), totalDays, "multiYear5Y")
        assertExactSliceStats(multiYearPts, AllTimeRange.D90, multiYearValues.takeLast(90), totalDays, "multiYear5Y")
        assertExactSliceStats(multiYearPts, AllTimeRange.Y1, multiYearValues.takeLast(365), totalDays, "multiYear5Y")
        assertExactSliceStats(multiYearPts, AllTimeRange.ALL, multiYearValues.toList(), totalDays, "multiYear5Y")

        val downsampled = AllTimeGraphEngine.downsampleForRender(multiYearPts, maxBuckets = 240)
        assertTrue(downsampled.size <= 240)
        assertEquals(multiYearPts.first(), downsampled.first())
        assertEquals(multiYearPts.last(), downsampled.last())
        assertTrue("Downsampler must preserve global min trough", downsampled.any { it.value == -3.60 })
        assertTrue("Downsampler must preserve global max spike", downsampled.any { it.value == 142.75 })
        for (i in 1 until downsampled.size) {
            assertTrue(downsampled[i - 1].day < downsampled[i].day)
        }
    }

    // ═══════════════════════════════════════════════════════════════════════════════════════
    // 5. Citation Registry Integrity (All 138 Entries, HTTPS URLs, Deterministic Keys, 0 Unresolved)
    // ═══════════════════════════════════════════════════════════════════════════════════════

    @Test
    fun citationRegistryIntegrity_all138HttpsUrlsDeterministicKeysAndZeroUnresolvedTokensAcrossAllCards() {
        val all = CitationRegistry.all
        assertEquals("Expected exact 138 CitationRegistry entries", 138, all.size)

        val rawKeys = all.map { it.key }
        assertEquals("Duplicate CitationRef keys in CitationRegistry.all", rawKeys.size, rawKeys.distinct().size)

        val forbiddenUrlTokens = listOf("X-Amz-Signature", "Signature=", "Expires=", "token=", "session=", "http://")

        for (ref in all) {
            assertTrue("Blank key in CitationRegistry", ref.key.isNotBlank())
            assertEquals("Key must not have leading/trailing whitespace: '${ref.key}'", ref.key.trim(), ref.key)
            assertTrue("Blank title for ${ref.key}", ref.title.isNotBlank())
            assertTrue("URL must start with https:// for ${ref.key}: ${ref.url}", ref.url.startsWith("https://"))
            assertFalse("URL must not contain whitespace for ${ref.key}: ${ref.url}", ref.url.any { it.isWhitespace() })
            for (bad in forbiddenUrlTokens) {
                assertFalse("Forbidden URL substring '$bad' in ${ref.key}: ${ref.url}", ref.url.contains(bad))
            }
            val parsedUri = URI(ref.url)
            assertEquals("https", parsedUri.scheme)
            assertTrue("Missing host in URL for ${ref.key}: ${ref.url}", !parsedUri.host.isNullOrBlank())

            ref.wikiUrl?.let { wiki ->
                assertTrue("wikiUrl must use https://en.wikipedia.org/wiki/ for ${ref.key}: $wiki", wiki.startsWith("https://en.wikipedia.org/wiki/"))
                assertFalse("wikiUrl must not contain whitespace: $wiki", wiki.any { it.isWhitespace() })
            }

            // Honest source kind -> URL contract
            when (ref.kind) {
                CitationSourceKind.PDF -> {
                    val lower = ref.url.lowercase()
                    assertTrue(
                        "PDF kind must point to direct PDF URL for ${ref.key}: ${ref.url}",
                        lower.endsWith(".pdf") ||
                            lower.endsWith("/pdf") ||
                            lower.contains("/pdf/") ||
                            lower.contains("type=printable"),
                    )
                }
                CitationSourceKind.ARXIV -> assertTrue(ref.url.startsWith("https://arxiv.org/pdf/"))
                CitationSourceKind.PMC -> assertTrue(ref.url.startsWith("https://pmc.ncbi.nlm.nih.gov/articles/PMC"))
                CitationSourceKind.WIKIPEDIA -> assertTrue(ref.url.startsWith("https://en.wikipedia.org/wiki/"))
                CitationSourceKind.PUBMED -> assertTrue(ref.url.startsWith("https://pubmed.ncbi.nlm.nih.gov/"))
            }

            // Deterministic key lookup & case/whitespace normalization idempotence
            assertEquals("Exact lookup mismatch for ${ref.key}", ref, CitationRegistry.lookup(ref.key))
            assertEquals(
                "Case/whitespace lookup mismatch for ${ref.key}",
                ref,
                CitationRegistry.lookup("  ${ref.key.lowercase()}  "),
            )
            assertEquals(listOf(ref), CitationRegistry.resolveAll("${ref.key} · ${ref.key}"))
        }

        // Source-wide scan across ALL card builders, visual cards, DNA cards, trends, aggregations, and UI screens:
        // zero unresolved citation tokens anywhere in src/main/java/md/thomas/openoura!
        val mainJavaDir = listOf(
            File("src/main/java/md/thomas/openoura"),
            File("app/src/main/java/md/thomas/openoura"),
        ).firstOrNull { it.isDirectory }
            ?: error("Could not locate src/main/java/md/thomas/openoura from ${File("").absolutePath}")

        val citationPatterns = listOf(
            Regex("""citation\s*=\s*"([^"]+)""""),
            Regex("""citationText\s*=\s*"([^"]+)""""),
            Regex("""CitationRegistry\.resolveAll\(\s*"([^"]+)"\s*\)"""),
        )
        val unresolvedErrors = ArrayList<String>()
        var totalDeclarations = 0

        mainJavaDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name != "CitationRegistry.kt" }
            .sortedBy { it.path }
            .forEach { file ->
                val content = file.readText(Charsets.UTF_8)
                for (regex in citationPatterns) {
                    for (match in regex.findAll(content)) {
                        val raw = match.groupValues[1]
                        totalDeclarations++
                        val unresolved = CitationRegistry.unresolvedTokens(raw)
                        if (unresolved.isNotEmpty()) {
                            unresolvedErrors.add("${file.relativeTo(mainJavaDir).path}: \"$raw\" -> unresolved $unresolved")
                        }
                        if (!CitationRegistry.isNonStudyTag(raw)) {
                            val resolved = CitationRegistry.resolveAll(raw)
                            if (resolved.isEmpty()) {
                                unresolvedErrors.add("${file.relativeTo(mainJavaDir).path}: \"$raw\" resolved to 0 entries")
                            }
                            for (r in resolved) {
                                if (!r.url.startsWith("https://")) {
                                    unresolvedErrors.add("${file.relativeTo(mainJavaDir).path}: ${r.key} non-https URL ${r.url}")
                                }
                            }
                        }
                    }
                }
            }

        assertTrue("Expected >= 95 citation call sites across main sources, found $totalDeclarations", totalDeclarations >= 95)
        if (unresolvedErrors.isNotEmpty()) {
            fail("Citation resolution failures across codebase:\n" + unresolvedErrors.joinToString("\n"))
        }
    }
}
