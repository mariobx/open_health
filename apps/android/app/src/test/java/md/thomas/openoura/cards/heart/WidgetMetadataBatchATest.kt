package md.thomas.openoura.cards.heart

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import md.thomas.openoura.aggregations.BatterySample
import md.thomas.openoura.aggregations.RawRingTelemetry
import md.thomas.openoura.cards.core.AllTimeGraphEngine
import md.thomas.openoura.cards.core.AllTimeRange
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CitationRegistry
import md.thomas.openoura.cards.core.DataTrustLevel
import md.thomas.openoura.cards.core.WidgetMetadataBatchA
import md.thomas.openoura.cards.dashboard.DashboardWidgetCatalog
import md.thomas.openoura.cards.dashboard.WidgetGroup
import md.thomas.openoura.cards.recovery.RecoveryMath
import md.thomas.openoura.cards.sleep.computeSleepDurationNeed
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.Cardio
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.Device
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.Fitness
import md.thomas.openoura.data.LatestVital
import md.thomas.openoura.data.NightMetrics
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.NightSeries
import md.thomas.openoura.data.Profile
import md.thomas.openoura.data.SleepDebtDay
import md.thomas.openoura.data.SleepDebtSummary
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Trend
import md.thomas.openoura.data.Vitals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.sin

class WidgetMetadataBatchATest {

    private val batchAGroups = setOf(
        WidgetGroup.OVERVIEW,
        WidgetGroup.HEART,
        WidgetGroup.SLEEP,
        WidgetGroup.RECOVERY,
    )

    private val expectedCatalogIds: List<String> = DashboardWidgetCatalog.all
        .filter { it.group in batchAGroups }
        .map { it.id }

    @Test
    fun metadataCoversExact51OverviewHeartSleepAndRecoveryCatalogIds() {
        assertEquals(51, expectedCatalogIds.size)
        assertEquals(5, expectedCatalogIds.count { it.startsWith("overview:") })
        assertEquals(16, expectedCatalogIds.count { it.startsWith("heart:") })
        assertEquals(16, expectedCatalogIds.count { it.startsWith("sleep:") })
        assertEquals(14, expectedCatalogIds.count { it.startsWith("recovery:") })

        assertEquals(
            "WidgetMetadataBatchA keys must match all 51 Batch A catalog IDs 1-to-1",
            expectedCatalogIds.toSet(),
            WidgetMetadataBatchA.metadata.keys,
        )
    }

    @Test
    fun all51EntriesObeyPlainStyleRulesZeroDashesAndValidCitations() {
        val bannedWords = listOf(
            "delve",
            "tapestry",
            "crucial",
            "seamless",
            "seamlessly",
            "unlock",
            "vital",
            "holistic",
            "robust",
            "leverage",
            "utilize",
            "utilization",
            "pivotal",
            "multifaceted",
            "intricate",
            "nuanced",
            "cultivate",
            "bolster",
            "underscore",
            "streamline",
            "embark",
            "testament",
            "meticulous",
            "commendable",
            "moreover",
            "furthermore",
            "additionally",
        )

        for (id in expectedCatalogIds) {
            val meta = WidgetMetadataBatchA.metadata[id]
            assertNotNull("Missing metadata for $id", meta)
            meta!!
            assertEquals(id, meta.widgetId)
            assertTrue("Blank plainSubtitle for $id", meta.plainSubtitle.isNotBlank())
            assertTrue("Blank whatItMeans for $id", meta.whatItMeans.isNotBlank())
            assertTrue("Blank whatMovesIt for $id", meta.whatMovesIt.isNotBlank())
            assertTrue("Blank formulaSummary for $id", meta.formulaSummary.isNotBlank())
            assertTrue("Empty summaryPaths for $id", meta.summaryPaths.isNotEmpty())
            for (path in meta.summaryPaths) {
                assertTrue("Summary path must start with '$.' for $id: $path", path.startsWith("$."))
            }

            val proseFields = listOfNotNull(
                "plainSubtitle" to meta.plainSubtitle,
                "whatItMeans" to meta.whatItMeans,
                "whatMovesIt" to meta.whatMovesIt,
                "formulaSummary" to meta.formulaSummary,
                meta.trustNote?.let { "trustNote" to it },
            )
            for ((fieldName, text) in proseFields) {
                assertFalse("Em dash forbidden in $id.$fieldName: $text", text.contains('\u2014'))
                assertFalse("En dash forbidden in $id.$fieldName: $text", text.contains('\u2013'))
                assertFalse("Double hyphen forbidden in $id.$fieldName: $text", text.contains("--"))
                if (fieldName != "formulaSummary") {
                    assertFalse("Spaced prose hyphen forbidden in $id.$fieldName: $text", text.contains(" - "))
                }
                for (bw in bannedWords) {
                    val hasBanned = Regex("\\b${Regex.escape(bw)}\\b", RegexOption.IGNORE_CASE).containsMatchIn(text)
                    assertFalse("Banned AI word '$bw' in $id.$fieldName: $text", hasBanned)
                }
            }

            for (ck in meta.citationKeys) {
                val resolved = CitationRegistry.lookup(ck)
                assertNotNull("Unresolved CitationRegistry key '$ck' on $id", resolved)
                assertEquals("Use canonical CitationRegistry key on $id", resolved!!.key, ck)
            }
        }

        // Honest provenance checks on estimated cardio/fitness metrics
        for (estId in listOf("overview:cardio_summary", "heart:vo2max_fitness", "heart:vascular_age")) {
            val m = WidgetMetadataBatchA.metadata.getValue(estId)
            assertEquals("Expected ESTIMATE trustLevel on $estId", DataTrustLevel.ESTIMATE, m.trustLevel)
            assertTrue("Expected honest trustNote on $estId", !m.trustNote.isNullOrBlank())
        }
    }

    @Test
    fun buildInspectorSeriesReturnsRichAllTimeSeriesAndDetailRowsForAll51Widgets() {
        val ctx = buildSamplePopulatedContext()

        for (id in expectedCatalogIds) {
            val series = WidgetMetadataBatchA.buildInspectorSeries(id, ctx)
            assertNotNull("Expected non-null inspector series for $id", series)
            series!!
            assertTrue("Blank title on $id", series.title.isNotBlank())
            assertTrue("Blank unit on $id", series.unit.isNotBlank())
            assertTrue("Expected non-empty points on $id", series.points.isNotEmpty())
            assertTrue("Expected non-empty detailRows on $id", series.detailRows.isNotEmpty())

            assertNoDashes("$id.title", series.title)
            assertNoDashes("$id.unit", series.unit)

            for (pt in series.points) {
                assertTrue("Blank point day on $id", pt.day.isNotBlank())
                assertTrue("Non-finite point value on $id: ${pt.value}", pt.value.isFinite())
                assertNoDashes("$id.point.day", pt.day)
                pt.label?.let { assertNoDashes("$id.point.label", it) }
            }

            for (row in series.detailRows) {
                assertTrue("Blank detailRow label on $id", row.label.isNotBlank())
                assertTrue("Blank detailRow value on $id", row.value.isNotBlank())
                assertNoDashes("$id.row.label", row.label)
                assertNoDashes("$id.row.value", row.value)
                row.detail?.let { assertNoDashes("$id.row.detail", it) }
            }

            // Verify AllTimeGraphEngine slices cleanly across all 5 ranges (7D, 30D, 90D, 1Y, ALL)
            for (range in AllTimeRange.entries) {
                val sliced = AllTimeGraphEngine.slice(series.points, range)
                assertNotNull("AllTimeGraphEngine.slice($range) returned null for $id", sliced)
                assertTrue("Non-finite mean on $id ($range)", sliced!!.mean.isFinite())
            }
        }
    }

    @Test
    fun emptyContextReturnsNullAndNonPositiveVitalsOrDuplicateSleepsAreFilteredCleanly() {
        val emptyCtx = CardContext(summary = Summary())
        for (id in expectedCatalogIds) {
            assertNull("Expected null inspector series on empty context for $id", WidgetMetadataBatchA.buildInspectorSeries(id, emptyCtx))
        }
        assertNull(WidgetMetadataBatchA.buildInspectorSeries("unknown:widget", buildSamplePopulatedContext()))

        // Verify duplicate re-synced NightRows on the same wake date with identical start/end do not double-sum,
        // and non-positive HRV/RHR (0.0, -5.0) are excluded.
        val dupAndBadNights = listOf(
            NightRow(ymd = "2026-04-01", start = "23:00", end = "07:00", inBedH = 8.0, hrvMs = 52.0, rhr = 54.0),
            NightRow(ymd = "2026-04-01", start = "23:00", end = "07:00", inBedH = 8.0, hrvMs = 0.0, rhr = -1.0),
            NightRow(ymd = "2026-04-02", start = "23:15", end = "07:15", inBedH = 8.0, hrvMs = 0.0, rhr = 0.0),
            NightRow(ymd = "2026-04-03", start = "23:00", end = "07:00", inBedH = 7.5, hrvMs = 60.0, rhr = 50.0),
        )
        val cleanSummary = Summary(nights = dupAndBadNights)
        val durRes = computeSleepDurationNeed(cleanSummary)
        assertEquals(3, durRes.allDays.size)
        assertEquals(8.0, durRes.allDays[0].hours, 1e-6) // not 16.0h!

        val primaryRecovery = RecoveryMath.primaryNightsByWakeDay(cleanSummary)
        assertEquals(3, primaryRecovery.size)
        assertEquals(52.0, primaryRecovery[LocalDate.parse("2026-04-02")]!!.hrvMs!!, 1e-6)

        val cleanCtx = CardContext(summary = cleanSummary)
        val rhrInspector = WidgetMetadataBatchA.buildInspectorSeries("heart:resting_hr", cleanCtx)!!
        assertEquals(listOf(54.0, 50.0), rhrInspector.points.map { it.value })
        val vitalsInspector = WidgetMetadataBatchA.buildInspectorSeries("overview:vitals", cleanCtx)!!
        assertEquals(listOf(52.0, 60.0), vitalsInspector.points.map { it.value })
    }

    private fun assertNoDashes(where: String, text: String) {
        assertFalse("Em dash in $where: $text", text.contains('\u2014'))
        assertFalse("En dash in $where: $text", text.contains('\u2013'))
        assertFalse("Double hyphen in $where: $text", text.contains("--"))
    }

    private fun buildSamplePopulatedContext(): CardContext {
        val baseDate = LocalDate.of(2026, 3, 1)
        val totalDays = 24
        val nights = ArrayList<NightRow>()
        val activityDaily = LinkedHashMap<String, DailyStat>()
        val activityProfile = LinkedHashMap<String, List<Double>>()
        val debtDays = ArrayList<SleepDebtDay>()
        val hourlyBins = ArrayList<Triple<String, Int, Double>>()

        val hypnogram = buildList {
            repeat(16) { add(4) }   // 8m SOL
            repeat(110) { add(1) }  // 55m Deep
            repeat(70) { add(2) }   // 35m Light -> 90m REM latency
            repeat(36) { add(3) }   // Cycle 1 REM
            repeat(110) { add(2) }  // Light
            repeat(60) { add(1) }   // Deep
            repeat(12) { add(4) }   // 6m WASO
            repeat(90) { add(2) }   // Light
            repeat(48) { add(3) }   // Cycle 2 REM
            repeat(120) { add(2) }  // Light
            repeat(64) { add(3) }   // Cycle 3 REM
            repeat(110) { add(2) }  // Light
            repeat(74) { add(3) }   // Cycle 4 REM
            repeat(10) { add(4) }   // Wake
        }

        for (i in 0 until totalDays) {
            val wakeDate = baseDate.plusDays(i.toLong())
            val onsetDate = wakeDate.minusDays(1)
            val wakeStr = wakeDate.toString()
            val isHeavyDay = (i == 6 || i == 15)
            val steps = if (isHeavyDay) 15_500.0 else 7_200.0 + (i % 5) * 900.0
            val kcal = if (isHeavyDay) 880.0 else 380.0 + (i % 5) * 55.0

            activityDaily[wakeStr] = DailyStat(
                activeKcal = kcal,
                totalKcal = 1850.0 + kcal,
                steps = steps,
                distanceM = steps * 0.76,
            )
            activityProfile[wakeStr] = List(96) { slot ->
                when (slot) {
                    in 0..27 -> 0.0
                    in 28..72 -> if (slot % 12 == 0) 2.4 else 0.7
                    else -> 0.2
                }
            }

            val dipAfterHeavy = (i == 7 || i == 16)
            val hrv = when {
                dipAfterHeavy -> 44.0
                else -> 58.0 + (i % 4) * 3.0
            }
            val rhr = when {
                dipAfterHeavy -> 57.0
                else -> 51.0 + (i % 3) * 1.0
            }
            val hrTrace = List(24) { k -> rhr + 6.0 - 5.0 * sin(Math.PI * k / 23.0) }
            val hrvTrace = List(24) { k -> hrv - 6.0 + 10.0 * (k / 23.0) }
            val motionTrace = List(48) { k ->
                when {
                    k == 14 || k == 33 -> 16.0
                    k % 7 == 0 -> 5.0
                    else -> 1.0
                }
            }

            nights.add(
                NightRow(
                    date = onsetDate.toString(),
                    ymd = onsetDate.toString(),
                    start = "23:05",
                    end = "07:05",
                    inBedH = 8.0,
                    hrvMs = hrv,
                    rhr = rhr,
                    skinTemp = 35.4 + (i % 3) * 0.08,
                    spo2Mean = 97.2,
                    breathRate = 14.4,
                    deepPct = 18.0,
                    lightPct = 53.0,
                    remPct = 23.0,
                    wakePct = 6.0,
                    efficiency = 91.0 - (i % 4),
                    stages = hypnogram,
                    series = NightSeries(
                        hr = hrTrace,
                        hrv = hrvTrace,
                        spo2 = List(16) { 97.0 },
                        temp = List(16) { 35.5 },
                        motion = motionTrace,
                    ),
                    metrics = NightMetrics(
                        asleepMin = 445.0,
                        solMin = 11.0,
                        remLatencyMin = 88.0,
                        wasoMin = 16.0,
                        awakenings = 2,
                        cycles = 4,
                        fragIndex = 9.4,
                        deepFirstHalfPct = 72.0,
                        remFirstHalfPct = 28.0,
                    ),
                ),
            )

            // Add a couple of daytime naps
            if (i == 10 || i == 18) {
                nights.add(
                    NightRow(
                        date = wakeStr,
                        ymd = wakeStr,
                        start = "13:30",
                        end = "13:55",
                        inBedH = 25.0 / 60.0,
                        metrics = NightMetrics(asleepMin = 22.0),
                    ),
                )
            }

            if (i >= totalDays - 14) {
                debtDays.add(
                    SleepDebtDay(
                        date = wakeStr,
                        totalSleepMin = 445.0,
                        sleepNeedMin = 470.0,
                        shortfallMin = 25.0,
                        cumulativeDebtMin = 150.0,
                        validDays = 14,
                    ),
                )
            }

            for (hour in 8..21) {
                hourlyBins.add(Triple(wakeStr, hour, 66.0 + (hour % 5) * 3.0))
            }
        }

        val lastDate = baseDate.plusDays((totalDays - 1).toLong())
        val nowUnix = lastDate.atTime(18, 30).toEpochSecond(ZoneOffset.UTC)
        val hourlyRaw = HeartTestFixtures.hourlyHrJson(
            bins = hourlyBins,
            latestBpm = 68.0,
            latestUnix = nowUnix - 120L,
            baseUnix = nowUnix - hourlyBins.size * 3600L,
        )

        // Generate 160 clean oscillating IBIs (~880ms +/- 45ms) for HRV, Lomb-Scargle, DFA alpha1, and PRSA
        val ibis = List(160) { k ->
            880.0 + 38.0 * sin(2.0 * Math.PI * k / 5.0) + 18.0 * sin(2.0 * Math.PI * k / 13.0)
        }
        val hrs = ibis.map { 60_000.0 / it }
        val quals = List(ibis.size) { 1 }

        val timeSync = HeartTestFixtures.timeSyncEvent(ds = 10_000L, unixSec = nowUnix - 7200L)
        val greenEv = HeartTestFixtures.greenIbiEvent(
            ds = 46_000L,
            cu = nowUnix - 180L,
            ibis = ibis,
            hrs = hrs,
            qualities = quals,
        )
        val actEvents = (0 until 8).map { slot ->
            val evUnix = nowUnix - (8 - slot) * 900L
            EventStore.Ev(
                ds = 20_000L + slot * 9_000L,
                tag = 80,
                json = buildJsonObject {
                    putJsonArray("met") { repeat(15) { add(JsonPrimitive(1.3 + (slot % 3) * 0.4)) } }
                },
                cu = evUnix,
                body = null,
            )
        }

        val telemetry = RawRingTelemetry(
            ibiMs = ibis,
            tempsC = listOf((nowUnix - 600L) to 34.8),
            batterySamples = listOf(
                BatterySample(unixSec = nowUnix - 86_400L, pct = 86, voltageMv = 4040),
                BatterySample(unixSec = nowUnix - 300L, pct = 74, voltageMv = 3980),
            ),
            hrBpmSamples = hrs,
        )

        val summary = Summary(
            digest = "Solid 7h 25m sleep with calm resting heart rate and steady movement.",
            device = Device(
                serial = "OR5-TEST-01",
                firmware = "2.14.0",
                batteryPct = 74,
                daysOfData = totalDays.toDouble(),
                nights = totalDays,
                synced = lastDate.toString(),
                syncedHm = "18:28",
            ),
            nights = nights,
            vitals = Vitals(
                hrv = Trend(series = nights.mapNotNull { it.hrvMs }, latest = 61.0, baseline = 59.0, deltaPct = 3.4),
                rhr = Trend(series = nights.mapNotNull { it.rhr }, latest = 51.0, baseline = 52.0, deltaPct = -1.9),
                hr = LatestVital(latest = 68.0, date = lastDate.toString(), hm = "18:28", atUnix = nowUnix - 120L),
            ),
            activityProfile = activityProfile,
            activityDaily = activityDaily,
            profile = Profile(sex = "male", age = 31.0, heightM = 1.80, weightKg = 77.0, ringSize = 10.0),
            cardio = Cardio(vascularAge = 28.5, chronologicalAge = 31.0, pwvMs = 5.9, segments = 42),
            fitness = Fitness(vo2max = 47.5),
            sleepDebt = SleepDebtSummary(
                debtMin = 150.0,
                recentShortfallMin = 25.0,
                valid = true,
                needH = 7.8,
                validDays = 14,
                windowDays = 14,
                state = "low",
                days = debtDays,
            ),
        )

        return CardContext(
            summary = summary,
            hourlyHrRaw = hourlyRaw,
            livePulse = Core.LivePulse(latestBpm = 68.0, latestHrUnix = nowUnix - 120L, beatsToday = 4280),
            telemetry = telemetry,
            events = listOf(timeSync, greenEv) + actEvents,
            nowUnix = nowUnix,
        )
    }
}
