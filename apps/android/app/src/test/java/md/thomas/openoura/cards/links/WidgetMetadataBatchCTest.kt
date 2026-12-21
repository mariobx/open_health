package md.thomas.openoura.cards.links

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import md.thomas.openoura.aggregations.BatterySample
import md.thomas.openoura.aggregations.RawRingTelemetry
import md.thomas.openoura.cards.core.AllTimeGraphEngine
import md.thomas.openoura.cards.core.AllTimeRange
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CitationRegistry
import md.thomas.openoura.cards.core.DataTrustLevel
import md.thomas.openoura.cards.core.WidgetMetadataBatchC
import md.thomas.openoura.cards.dashboard.DashboardWidgetCatalog
import md.thomas.openoura.cards.dashboard.WidgetGroup
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.Cardio
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.Device
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.Fitness
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.NightSeries
import md.thomas.openoura.data.Profile
import md.thomas.openoura.data.Summary
import md.thomas.openoura.dna.DnaContributor
import md.thomas.openoura.dna.DnaGenoInterp
import md.thomas.openoura.dna.DnaPanelsEngine
import md.thomas.openoura.dna.DnaReport
import md.thomas.openoura.dna.DnaScoreBand
import md.thomas.openoura.dna.DnaScoreResult
import md.thomas.openoura.dna.DnaTraitResult
import md.thomas.openoura.trends.TrendMetric
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset

class WidgetMetadataBatchCTest {

    private val bannedWordsRegex = Regex(
        """\b(robust|empirical|seamless|seamlessly|leverage|leveraging|delve|holistic|actionable|tapestry|utilize|utilization|pivotal|crucial|vital|multifaceted|intricate|nuanced|foster|cultivate|bolster|underscore|showcase|streamline|embark|testament|meticulous|commendable|moreover|furthermore|additionally)\b""",
        RegexOption.IGNORE_CASE,
    )

    private fun expectedBatchCIds(): List<String> {
        val links = DashboardWidgetCatalog.byGroup(WidgetGroup.LINKS).map { it.id }
        val ring = DashboardWidgetCatalog.byGroup(WidgetGroup.RING).map { it.id }
        val trends = DashboardWidgetCatalog.byGroup(WidgetGroup.TRENDS).map { it.id }
        val dna = DashboardWidgetCatalog.byGroup(WidgetGroup.DNA).map { it.id }
        assertEquals(15, links.size)
        assertEquals(12, ring.size)
        assertEquals(9, trends.size)
        assertEquals(12, dna.size)
        assertEquals(TrendMetric.entries.map { "trend:${it.id}" }, trends)
        return links + ring + trends + dna
    }

    private fun assertZeroDashesAndBannedWords(context: String, text: String?) {
        if (text == null) return
        assertFalse("$context contains em dash: $text", text.contains('\u2014'))
        assertFalse("$context contains en dash: $text", text.contains('\u2013'))
        assertFalse("$context contains double hyphen: $text", text.contains("--"))
        val bannedMatch = bannedWordsRegex.find(text)
        assertNull("$context contains banned AI word '${bannedMatch?.value}': $text", bannedMatch)
    }

    @Test
    fun metadataCoversAll48BatchCWidgetsMatchingDashboardWidgetCatalogExactly() {
        val expectedIds = expectedBatchCIds()
        assertEquals(48, expectedIds.size)
        assertEquals(expectedIds.toSet(), WidgetMetadataBatchC.metadata.keys)
        assertEquals(48, WidgetMetadataBatchC.metadata.size)

        for ((id, meta) in WidgetMetadataBatchC.metadata) {
            assertEquals(id, meta.widgetId)
            assertNotNull("Catalog missing $id", DashboardWidgetCatalog.byId(id))
            assertNotNull(WidgetMetadataBatchC.forWidget(id))
            assertTrue("Blank plainSubtitle for $id", meta.plainSubtitle.isNotBlank())
            assertTrue("Blank whatItMeans for $id", meta.whatItMeans.isNotBlank())
            assertTrue("Blank whatMovesIt for $id", meta.whatMovesIt.isNotBlank())
            assertTrue("Blank formulaSummary for $id", meta.formulaSummary.isNotBlank())
            assertTrue("Empty summaryPaths for $id", meta.summaryPaths.isNotEmpty())
        }

        // Non-Batch-C IDs return null cleanly
        assertNull(WidgetMetadataBatchC.forWidget("heart:live_hr"))
        assertNull(WidgetMetadataBatchC.buildInspectorSeries("heart:live_hr", CardContext(Summary())))
        assertNull(WidgetMetadataBatchC.buildInspectorSeries("overview:today", CardContext(Summary())))
    }

    @Test
    fun metadataContainsZeroDashesZeroAiClichesValidCitationsAndHonestTrustLevels() {
        val pureHardwareRingIds = setOf(
            "ring:ring_sensor_streams",
            "ring:ring_feature_sessions",
            "ring:ring_storage_inventory",
            "ring:ring_ble_sync",
            "ring:ring_hardware_diagnostics",
        )

        for ((id, meta) in WidgetMetadataBatchC.metadata) {
            assertZeroDashesAndBannedWords("$id.plainSubtitle", meta.plainSubtitle)
            assertZeroDashesAndBannedWords("$id.whatItMeans", meta.whatItMeans)
            assertZeroDashesAndBannedWords("$id.whatMovesIt", meta.whatMovesIt)
            assertZeroDashesAndBannedWords("$id.trustNote", meta.trustNote)
            assertZeroDashesAndBannedWords("$id.formulaSummary", meta.formulaSummary)

            if (id !in pureHardwareRingIds) {
                assertTrue("Expected study citationKeys for $id", meta.citationKeys.isNotEmpty())
            }
            for (citationKey in meta.citationKeys) {
                val ref = CitationRegistry.lookup(citationKey)
                assertNotNull("Unresolved CitationRegistry key '$citationKey' on $id", ref)
                assertTrue(ref!!.url.startsWith("https://"))
                assertTrue(CitationRegistry.unresolvedTokens(citationKey).isEmpty())
            }
        }

        // Spot-check honest provenance trust classifications
        assertEquals(DataTrustLevel.SENSOR, WidgetMetadataBatchC.forWidget("ring:ring_battery_voltage")!!.trustLevel)
        assertEquals(DataTrustLevel.SENSOR, WidgetMetadataBatchC.forWidget("ring:ring_wear_state")!!.trustLevel)
        assertEquals(DataTrustLevel.SENSOR, WidgetMetadataBatchC.forWidget("trend:steps")!!.trustLevel)
        assertEquals(DataTrustLevel.DERIVED, WidgetMetadataBatchC.forWidget("links:links_strongest")!!.trustLevel)
        assertEquals(DataTrustLevel.DERIVED, WidgetMetadataBatchC.forWidget("dna:pgx")!!.trustLevel)
        assertEquals(DataTrustLevel.DERIVED, WidgetMetadataBatchC.forWidget("dna:cardio")!!.trustLevel)
        assertEquals(DataTrustLevel.ESTIMATE, WidgetMetadataBatchC.forWidget("dna:scores")!!.trustLevel)
        assertEquals(DataTrustLevel.ESTIMATE, WidgetMetadataBatchC.forWidget("dna:dna_ring_synergy")!!.trustLevel)
        assertEquals(DataTrustLevel.ESTIMATE, WidgetMetadataBatchC.forWidget("trend:active_calories")!!.trustLevel)
    }

    @Test
    fun buildInspectorSeriesReturnsRichChronologicalSeriesAndCompleteSnpTablesForAll48Widgets() {
        val ctx = buildRichSyntheticContext()
        val dnaReport = buildFullSyntheticDnaReport()
        val dnaSuite = DnaPanelsEngine.buildSuite(dnaReport)

        for (widgetId in expectedBatchCIds()) {
            val series = WidgetMetadataBatchC.buildInspectorSeries(widgetId, ctx, dnaSuite)
            assertNotNull("Expected non-null inspector data for $widgetId", series)
            val data = series!!

            assertTrue("Blank title for $widgetId", data.title.isNotBlank())
            assertTrue("Expected non-empty detailRows for $widgetId", data.detailRows.isNotEmpty())
            assertZeroDashesAndBannedWords("$widgetId.title", data.title)
            assertZeroDashesAndBannedWords("$widgetId.emptyHint", data.emptyHint)

            for ((idx, row) in data.detailRows.withIndex()) {
                assertTrue("Blank row label at $widgetId[$idx]", row.label.isNotBlank())
                assertTrue("Blank row value at $widgetId[$idx]", row.value.isNotBlank())
                assertZeroDashesAndBannedWords("$widgetId.row[$idx].label", row.label)
                assertZeroDashesAndBannedWords("$widgetId.row[$idx].value", row.value)
                assertZeroDashesAndBannedWords("$widgetId.row[$idx].detail", row.detail)
            }

            for ((idx, pt) in data.points.withIndex()) {
                assertTrue("Non-finite point at $widgetId[$idx]", pt.value.isFinite())
                assertTrue("Blank day at $widgetId[$idx]", pt.day.isNotBlank())
                assertZeroDashesAndBannedWords("$widgetId.point[$idx].label", pt.label)
            }

            val isTimeSeriesWidget = widgetId.startsWith("links:") ||
                widgetId.startsWith("ring:") ||
                widgetId.startsWith("trend:") ||
                widgetId == "dna:dna_ring_synergy"

            if (isTimeSeriesWidget) {
                assertTrue("Expected chronological points for $widgetId", data.points.isNotEmpty())
                assertTrue("Expected showAverageLine=true for $widgetId", data.showAverageLine)
                val allSlice = AllTimeGraphEngine.slice(data.points, AllTimeRange.ALL)
                assertNotNull("AllTimeGraphEngine.slice(ALL) failed for $widgetId", allSlice)
                assertTrue(allSlice!!.mean.isFinite())
                val d7Slice = AllTimeGraphEngine.slice(data.points, AllTimeRange.D7)
                assertNotNull("AllTimeGraphEngine.slice(7D) failed for $widgetId", d7Slice)
            }
        }

        // Verify 100% SNP / rsID presence in every DNA panel inspector (including synthesized pairs!)
        fun assertPanelContainsAllRsids(widgetId: String, rsids: List<String>) {
            val rowsText = WidgetMetadataBatchC.buildInspectorSeries(widgetId, ctx, dnaSuite)!!
                .detailRows
                .joinToString("\n") { "${it.label} | ${it.value} | ${it.detail.orEmpty()}" }
            for (rsid in rsids) {
                assertTrue("Expected $widgetId inspector to include SNP $rsid", rowsText.contains(rsid))
            }
        }

        assertPanelContainsAllRsids("dna:pgx", listOf("rs4244285", "rs12248560", "rs1799853", "rs1057910", "rs1801280", "rs1799930", "rs4149056"))
        assertPanelContainsAllRsids("dna:nutrigenomics", listOf("rs1801133", "rs1801131", "rs1800562", "rs1799945", "rs4988235", "rs762551"))
        assertPanelContainsAllRsids("dna:athletic", listOf("rs1815739", "rs4343", "rs8192678", "rs12722"))
        assertPanelContainsAllRsids("dna:sleep", listOf("rs516134", "rs1801260", "rs73598374", "rs5751876"))
        assertPanelContainsAllRsids("dna:cardio", listOf("rs429358", "rs7412", "rs10455872", "rs6025", "rs7903146"))
        assertPanelContainsAllRsids("dna:neuro", listOf("rs4680", "rs6265", "rs2802292"))
        assertPanelContainsAllRsids("dna:immune", listOf("rs4880", "rs1800629", "rs2187668"))
        assertPanelContainsAllRsids("dna:sensory", listOf("rs713598", "rs1726866", "rs1805007", "rs1805008", "rs72921001", "rs12913832"))
        assertPanelContainsAllRsids("dna:scores", listOf("rs10455872", "rs1333049"))
        assertPanelContainsAllRsids("dna:coverage", dnaReport.traits.map { it.rsid })
        assertPanelContainsAllRsids("dna:category_matrix", dnaReport.traits.map { it.rsid })
    }

    @Test
    fun buildInspectorSeriesHandlesEmptyContextAndMissingDnaGracefully() {
        val emptyCtx = CardContext(summary = Summary(), nowUnix = 1_765_000_000L)
        for (widgetId in expectedBatchCIds()) {
            val series = WidgetMetadataBatchC.buildInspectorSeries(widgetId, emptyCtx, dnaSuite = null)
            assertNotNull("Expected non-null empty-state inspector for $widgetId", series)
            assertZeroDashesAndBannedWords("$widgetId.emptyTitle", series!!.title)
            assertZeroDashesAndBannedWords("$widgetId.emptyHint", series.emptyHint)
            for (row in series.detailRows) {
                assertZeroDashesAndBannedWords("$widgetId.emptyRow.label", row.label)
                assertZeroDashesAndBannedWords("$widgetId.emptyRow.value", row.value)
                assertZeroDashesAndBannedWords("$widgetId.emptyRow.detail", row.detail)
            }
        }
    }

    @Test
    fun buildTrendInspectorHonorsSleepDailyReducerAndComputesAccurateAverageLine() {
        val summary = Summary(
            nights = listOf(
                NightRow(ymd = "2026-12-01", start = "23:00", end = "06:00", inBedH = 7.0),
                NightRow(ymd = "2026-12-02", start = "14:00", end = "15:30", inBedH = 1.5),
            )
        )
        val merged = WidgetMetadataBatchC.buildTrendInspector(
            summary = summary,
            metric = TrendMetric.SLEEP_DURATION,
            sleepReducer = md.thomas.openoura.trends.SleepDailyReducer.OVERLAP_MERGED_SUM,
        )
        val mainOnly = WidgetMetadataBatchC.buildTrendInspector(
            summary = summary,
            metric = TrendMetric.SLEEP_DURATION,
            sleepReducer = md.thomas.openoura.trends.SleepDailyReducer.MAIN_SESSION_ONLY,
        )

        assertTrue(merged.showAverageLine)
        assertTrue(mainOnly.showAverageLine)
        assertEquals(8.5, merged.points.single().value, 1e-6)
        assertEquals(7.0, mainOnly.points.single().value, 1e-6)
    }

    @Test
    fun trendMetricFormattersNeverEmitDashesOrNonFiniteStrings() {
        for (metric in TrendMetric.entries) {
            assertZeroDashesAndBannedWords("${metric.id}.caption", metric.caption)
            for (v in listOf(null, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 0.0, 62.4)) {
                assertZeroDashesAndBannedWords("${metric.id}.formatValue", metric.formatValue(v))
                assertZeroDashesAndBannedWords("${metric.id}.formatSignedDelta", metric.formatSignedDelta(v))
                if (v != null) {
                    assertZeroDashesAndBannedWords("${metric.id}.formatAxisTick", metric.formatAxisTick(v))
                }
            }
        }
    }

    @Test
    fun ownedBatchCSourceFilesContainZeroProseDashesAndZeroBannedAiVocabulary() {
        val mainJavaDir = listOf(
            File("src/main/java/md/thomas/openoura"),
            File("app/src/main/java/md/thomas/openoura"),
        ).firstOrNull { it.isDirectory }
            ?: error("Could not locate src/main/java/md/thomas/openoura")

        val ownedTargets = ArrayList<File>()
        ownedTargets.add(File(mainJavaDir, "cards/core/WidgetMetadataBatchC.kt"))
        for (sub in listOf("cards/links", "cards/ring", "cards/dna", "dna", "trends")) {
            val dir = File(mainJavaDir, sub)
            assertTrue("Expected directory $sub", dir.isDirectory)
            dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { ownedTargets.add(it) }
        }

        val strLiteralRegex = Regex(""""((?:[^"\\]|\\.)*)"""")
        val violations = ArrayList<String>()
        for (file in ownedTargets.sortedBy { it.path }) {
            assertTrue("Missing expected file ${file.path}", file.isFile)
            file.readLines(Charsets.UTF_8).forEachIndexed { idx, line ->
                val trimmed = line.trim()
                if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) {
                    return@forEachIndexed
                }
                for (m in strLiteralRegex.findAll(line)) {
                    val s = m.groupValues[1]
                    if ('\u2014' in s) violations.add("${file.name}:${idx + 1} EM_DASH: \"$s\"")
                    if ('\u2013' in s) violations.add("${file.name}:${idx + 1} EN_DASH: \"$s\"")
                    if ("--" in s) violations.add("${file.name}:${idx + 1} DOUBLE_HYPHEN: \"$s\"")
                    val bm = bannedWordsRegex.find(s)
                    if (bm != null) violations.add("${file.name}:${idx + 1} BANNED(${bm.value}): \"$s\"")
                }
            }
        }
        assertTrue("Copy hygiene violations:\n${violations.joinToString("\n")}", violations.isEmpty())
    }

    // ── Synthetic Multi-Domain Fixtures ──────────────────────────────────────────────────────

    private fun buildRichSyntheticContext(): CardContext {
        val baseDate = LocalDate.of(2026, 11, 1)
        val nights = ArrayList<NightRow>()
        val activityDaily = LinkedHashMap<String, DailyStat>()
        val stages420 = List(12) { 2 } + List(18) { 4 } + List(390) { 1 }

        for (i in 0 until 18) {
            val wakeDay = baseDate.plusDays(i.toLong() + 1L)
            val onsetDay = baseDate.plusDays(i.toLong())
            val bedMin = 22 * 60 + 15 + (i % 6) * 20
            val startHm = "%02d:%02d".format((bedMin / 60) % 24, bedMin % 60)
            val durH = if (i % 4 == 0) 6.4 else 7.7 + (i % 3) * 0.25
            val hrv = 58.0 + (i % 5) * 4.5 - (if (i % 4 == 0) 8.0 else 0.0)
            val rhr = 51.0 + (if (i % 4 == 0) 4.0 else 0.0) - (i % 3) * 0.8
            val tempC = 36.25 + (i % 5) * 0.08
            val steps = 5_200.0 + (i % 6) * 1_650.0
            val kcal = 260.0 + (i % 6) * 75.0

            activityDaily[onsetDay.toString()] = DailyStat(
                steps = steps,
                activeKcal = kcal,
                distanceM = steps * 0.76,
            )

            nights.add(
                NightRow(
                    ymd = onsetDay.toString(),
                    startDs = i * 864_000L,
                    start = startHm,
                    end = "06:45",
                    inBedH = durH,
                    hrvMs = hrv,
                    rhr = rhr,
                    skinTemp = tempC,
                    spo2Mean = 97.6 + (i % 3) * 0.3,
                    breathRate = 14.1,
                    deepPct = 21.0 + (i % 4),
                    remPct = 22.0,
                    lightPct = 50.0,
                    wakePct = 7.0,
                    efficiency = 89.0 + (i % 5),
                    stages = stages420,
                    series = NightSeries(
                        hr = List(24) { k -> 64.0 - k * 0.55 },
                        temp = List(24) { k -> 34.8 + k * 0.07 },
                        tempSpan = listOf(0.0, 0.90),
                    ),
                )
            )
        }

        val anchorUnix = baseDate.plusDays(15).atStartOfDay(ZoneOffset.UTC).toEpochSecond()
        val batterySamples = listOf(
            BatterySample(unixSec = anchorUnix - 72_000L, pct = 42, voltageMv = 3780),
            BatterySample(unixSec = anchorUnix - 70_200L, pct = 92, voltageMv = 4210),
            BatterySample(unixSec = anchorUnix - 36_000L, pct = 81, voltageMv = 4090),
            BatterySample(unixSec = anchorUnix - 3_600L, pct = 70, voltageMv = 3985),
        )

        fun makeEv(ds: Long, tag: Int, cu: Long, json: JsonObject = JsonObject(emptyMap())) =
            EventStore.Ev(ds = ds, tag = tag, json = json, cu = cu, body = null)

        val events = ArrayList<EventStore.Ev>()
        // Boot + two RTC anchors in same boot epoch (12 hours apart with slight +4s crystal drift)
        events.add(
            makeEv(
                ds = 1_000L,
                tag = 65,
                cu = anchorUnix - 43_200L,
                json = JsonObject(
                    mapOf(
                        "reason" to JsonPrimitive(1),
                        "firmware_version" to JsonPrimitive("2.10.4"),
                        "bootloader_version" to JsonPrimitive("1.2.0"),
                        "api_version" to JsonPrimitive("1.0.9"),
                    )
                ),
            )
        )
        events.add(
            makeEv(
                ds = 1_000L,
                tag = 133,
                cu = anchorUnix - 43_200L,
                json = JsonObject(mapOf("unix_time" to JsonPrimitive(anchorUnix - 43_200L))),
            )
        )
        events.add(
            makeEv(
                ds = 1_000L + 432_040L,
                tag = 66,
                cu = anchorUnix,
                json = JsonObject(mapOf("unix_time" to JsonPrimitive(anchorUnix))),
            )
        )
        // BLE syncs, wear transitions, feature sessions, self-test, and 6 paired 5-min HR + MET + temp buckets
        events.add(makeEv(ds = 2_000L, tag = 91, cu = anchorUnix - 21_600L))
        events.add(makeEv(ds = 430_000L, tag = 91, cu = anchorUnix))
        events.add(
            makeEv(
                ds = 5_000L,
                tag = 83,
                cu = anchorUnix - 40_000L,
                json = JsonObject(mapOf("state" to JsonPrimitive(2), "text" to JsonPrimitive("in_finger"))),
            )
        )
        events.add(
            makeEv(
                ds = 410_000L,
                tag = 69,
                cu = anchorUnix - 1_800L,
                json = JsonObject(mapOf("state" to JsonPrimitive(2), "text" to JsonPrimitive("worn"))),
            )
        )
        events.add(
            makeEv(
                ds = 20_000L,
                tag = 108,
                cu = anchorUnix - 30_000L,
                json = JsonObject(mapOf("feature_id" to JsonPrimitive(2), "session_status" to JsonPrimitive(1))),
            )
        )
        events.add(
            makeEv(
                ds = 25_000L,
                tag = 108,
                cu = anchorUnix - 29_500L,
                json = JsonObject(mapOf("feature_id" to JsonPrimitive(2), "session_status" to JsonPrimitive(3))),
            )
        )
        events.add(
            makeEv(
                ds = 30_000L,
                tag = 121,
                cu = anchorUnix - 28_000L,
                json = JsonObject(mapOf("subtype" to JsonPrimitive(4))),
            )
        )

        for (b in 0 until 6) {
            val ds = 100_000L + b * 3_000L // 300s = 5-min step
            val cu = anchorUnix - 20_000L + b * 300L
            val ibi = 950.0 - b * 45.0
            events.add(
                makeEv(
                    ds = ds,
                    tag = 128,
                    cu = cu,
                    json = JsonObject(
                        mapOf(
                            "ibi_ms" to JsonArray(List(5) { JsonPrimitive(ibi) }),
                            "quality" to JsonArray(List(5) { JsonPrimitive(1) }),
                        )
                    ),
                )
            )
            events.add(
                makeEv(
                    ds = ds,
                    tag = 80,
                    cu = cu,
                    json = JsonObject(
                        mapOf("met" to JsonArray(List(5) { JsonPrimitive(1.2 + b * 0.5) }))
                    ),
                )
            )
            events.add(
                makeEv(
                    ds = ds,
                    tag = 70,
                    cu = cu,
                    json = JsonObject(
                        mapOf("temp_c" to JsonPrimitive(35.8 - b * 0.25))
                    ),
                )
            )
        }

        val summary = Summary(
            nights = nights,
            activityDaily = activityDaily,
            profile = Profile(age = 30.0, sex = "M"),
            fitness = Fitness(vo2max = 51.0),
            cardio = Cardio(vascularAge = 27.0, chronologicalAge = 30.0),
            device = Device(
                serial = "OR5-TEST-001",
                firmware = "2.10.4",
                batteryPct = 70,
                daysOfData = 18.0,
                nights = 18,
            ),
        )

        return CardContext(
            summary = summary,
            livePulse = Core.LivePulse(totalEvents = events.size.toLong(), lastSyncUnix = anchorUnix),
            telemetry = RawRingTelemetry(batterySamples = batterySamples),
            events = events,
            nowUnix = anchorUnix + 600L,
        )
    }

    private fun buildFullSyntheticDnaReport(): DnaReport {
        fun t(
            id: String,
            name: String,
            cat: String,
            rsid: String,
            geno: String? = "AG",
            mag: String = "neutral",
            found: Boolean = true,
            noCall: Boolean = false,
            note: String = "Sample effect note",
        ) = DnaTraitResult(
            id = id,
            name = name,
            category = cat,
            rsid = rsid,
            chrom = "1",
            pos = 123_456L,
            found = found,
            noCall = noCall,
            genotype = geno,
            interp = if (found && !noCall) DnaGenoInterp(label = "Variant call", magnitude = mag, note = note) else null,
            note = note,
        )

        return DnaReport(
            file = "MarioSynthetic.vcf.gz",
            build = "GRCh38",
            traits = listOf(
                // Pharma
                t("c2c19_2", "CYP2C19*2", "pharma", "rs4244285", "AG", "watch"),
                t("c2c19_17", "CYP2C19*17", "pharma", "rs12248560", "CC", "neutral"),
                t("c2c9_2", "CYP2C9*2", "pharma", "rs1799853", "CC", "good"),
                t("c2c9_3", "CYP2C9*3", "pharma", "rs1057910", "AA", "good"),
                t("nat2_5", "NAT2*5", "pharma", "rs1801280", "CT", "neutral"),
                t("nat2_6", "NAT2*6", "pharma", "rs1799930", "GG", "neutral"),
                t("slco", "SLCO1B1", "pharma", "rs4149056", "CT", "watch", note = "Note with — and – and -- sanitized"),
                // Nutrition
                t("m677", "MTHFR C677T", "nutrition", "rs1801133", "AG", "neutral"),
                t("m1298", "MTHFR A1298C", "nutrition", "rs1801131", "GT", "neutral"),
                t("hfe282", "HFE C282Y", "nutrition", "rs1800562", "GG", "good"),
                t("hfe63", "HFE H63D", "nutrition", "rs1799945", "CG", "neutral"),
                t("lct", "Lactase", "nutrition", "rs4988235", "TT", "good"),
                t("cyp1a2", "CYP1A2", "nutrition", "rs762551", "AA", "good"),
                // Athletic
                t("actn3", "ACTN3", "athletic", "rs1815739", "CT", "good"),
                t("ace", "ACE", "athletic", "rs4343", "AG", "neutral"),
                t("ppargc1a", "PPARGC1A", "athletic", "rs8192678", "CC", "good"),
                t("col5a1", "COL5A1", "athletic", "rs12722", "TT", "watch"),
                // Sleep
                t("rgs16", "RGS16", "sleep", "rs516134", "CC", "good"),
                t("clock", "CLOCK", "sleep", "rs1801260", "AA", "good"),
                t("ada", "ADA", "sleep", "rs73598374", "GA", "good"),
                t("adora2a", "ADORA2A", "sleep", "rs5751876", "TT", "watch"),
                // Cardio + metabolic
                t("apoe1", "APOE 429", "cardio", "rs429358", "TT", "good"),
                t("apoe2", "APOE 7412", "cardio", "rs7412", "CC", "neutral"),
                t("lpa", "LPA", "cardio", "rs10455872", "AG", "watch"),
                t("fvl", "Factor V Leiden", "cardio", "rs6025", "CC", "good"),
                t("tcf7l2", "TCF7L2", "nutrition", "rs7903146", "CT", "watch"),
                // Neuro
                t("comt", "COMT Val158Met", "neuro", "rs4680", "AG", "neutral"),
                t("bdnf", "BDNF", "neuro", "rs6265", "CC", "good"),
                t("foxo3", "FOXO3", "neuro", "rs2802292", "GT", "good"),
                // Immune
                t("sod2", "SOD2", "immune", "rs4880", "GG", "good"),
                t("tnf", "TNF", "immune", "rs1800629", "GG", "neutral"),
                t("hla", "HLA-DQ2.5", "immune", "rs2187668", "CT", "watch"),
                // Sensory & physical traits (including a "--" no-call edge case)
                t("tas1", "TAS2R38 A49P", "nutrition", "rs713598", "CC", "neutral"),
                t("tas2", "TAS2R38 V262A", "nutrition", "rs1726866", "GG", "neutral"),
                t("cil", "OR6A2 Cilantro", "nutrition", "rs72921001", "AA", "neutral"),
                t("mc1r1", "MC1R R151C", "traits", "rs1805007", "CT", "neutral"),
                t("mc1r2", "MC1R R160W", "traits", "rs1805008", "CC", "neutral"),
                t("herc2", "HERC2 Eye Pigment", "traits", "rs12913832", "GG", "neutral"),
                t("nocall_edge", "Uncalled Trait", "traits", "rs7559271", "--", "neutral", found = true, noCall = true),
            ),
            scores = listOf(
                DnaScoreResult(
                    id = "sleep-chronotype-morning",
                    name = "Morning Chronotype",
                    category = "sleep",
                    source = "builtin",
                    metric = "band",
                    value = 1.8,
                    matched = 4,
                    total = 4,
                    fraction = 0.72,
                    band = DnaScoreBand(label = "Morning leaning", magnitude = "good"),
                    contributors = listOf(DnaContributor("rs516134", "C", 0.45, 2, 0.90)),
                ),
                DnaScoreResult(
                    id = "endurance-vs-power",
                    name = "Endurance vs Power",
                    category = "athletic",
                    source = "builtin",
                    metric = "band",
                    value = 1.4,
                    matched = 4,
                    total = 4,
                    fraction = 0.65,
                    band = DnaScoreBand(label = "Endurance leaning", magnitude = "good"),
                ),
                DnaScoreResult(
                    id = "cardiometabolic-lipids",
                    name = "Cardiometabolic Lipids",
                    category = "cardio",
                    source = "builtin",
                    metric = "band",
                    value = 0.75,
                    matched = 6,
                    total = 7,
                    fraction = 0.35,
                    band = DnaScoreBand(label = "Typical", magnitude = "neutral"),
                ),
                DnaScoreResult(
                    id = "PGS000018",
                    name = "Coronary Artery Disease",
                    category = "cardio",
                    source = "pgs",
                    metric = "coverage",
                    value = 0.412,
                    matched = 1420,
                    total = 1745,
                    ambiguous = 14,
                    mismatched = 3,
                    logScaled = true,
                    contributors = listOf(
                        DnaContributor("rs10455872", "G", 0.24, 1, 0.24),
                        DnaContributor("rs1333049", "C", 0.172, 1, 0.172),
                    ),
                ),
            ),
        )
    }
}
