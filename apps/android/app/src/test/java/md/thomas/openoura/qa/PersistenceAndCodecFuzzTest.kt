package md.thomas.openoura.qa

import kotlinx.serialization.SerializationException
import md.thomas.openoura.aggregations.decodeHourlyHr
import md.thomas.openoura.aggregations.decodeQuickSummary
import md.thomas.openoura.cards.core.CitationRegistry
import md.thomas.openoura.cards.dashboard.DashboardConfig
import md.thomas.openoura.cards.dashboard.DashboardPreset
import md.thomas.openoura.cards.dashboard.DashboardPresetStore
import md.thomas.openoura.cards.dashboard.DashboardPresetsEngine
import md.thomas.openoura.cards.dashboard.DashboardWidgetCatalog
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.SummaryJson
import md.thomas.openoura.dna.DnaContributor
import md.thomas.openoura.dna.DnaGenoInterp
import md.thomas.openoura.dna.DnaPanelsEngine
import md.thomas.openoura.dna.DnaReport
import md.thomas.openoura.dna.DnaRepository
import md.thomas.openoura.dna.DnaScoreBand
import md.thomas.openoura.dna.DnaScoreResult
import md.thomas.openoura.dna.DnaTraitResult
import md.thomas.openoura.homelab.ManziSync
import md.thomas.openoura.qa.AdversarialEnginesStressTest.Companion.assertAllNumbersFinite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.random.Random

/**
 * Fuzz & persistence hardening test suite covering:
 * - DashboardPresetsEngine & DashboardPresetStore (corrupt/truncated/oversized files, Unicode/emoji
 *   surrogate truncation, oversized preset lists, duplicate widget IDs, 200-step mutation fuzzing)
 * - Models.kt (`SummaryJson`), `decodeHourlyHr`, `decodeQuickSummary`, `Core.parseLivePulse`
 * - `CitationRegistry` fuzzing & HTTPS integrity check
 * - `ManziSync` URL validation, Basic Auth header, SQLite magic validation, & JSON response fuzzing
 * - Synthetic DNA variant/genotype/report parsing & throughput (`DnaRepository` + `DnaPanelsEngine`)
 *   using 100% synthetic in-memory fixtures (zero real VCF files).
 */
class PersistenceAndCodecFuzzTest {

    // ── 1. DashboardPresetsEngine & DashboardPresetStore Fuzzing ─────────────────────────────

    @Test
    fun dashboardPresetsCodec_handlesTruncatedGarbageUnknownEnumsAndOversizedInput() {
        val defaultCfg = DashboardPresetsEngine.defaultConfig()
        val garbagePayloads = listOf(
            "",
            "   \n\t  ",
            "{",
            "}",
            "[]",
            "null",
            "12345",
            """"just a string"""",
            """{"activePresetId": 123, "presets": "bad"}""",
            """{"activePresetId":"missing","presets":[]}""",
            """{"activePresetId":"daily","presets":[{"id":"","name":"","widgetIds":["bogus","unknown:1"]}]}""",
            "\u0000\u0001\u0002\uFFFD\uD800broken utf8",
            """{"activePresetId":"daily","presets":[""" + "{" .repeat(50),
        )

        for (raw in garbagePayloads) {
            val decoded = DashboardPresetsEngine.decodeConfig(raw)
            assertTrue("Decoded presets must always include built-ins", decoded.presets.size >= defaultCfg.presets.size)
            assertNotNull(DashboardPresetsEngine.activePreset(decoded))
            // Every active widget ID must exist in catalog with zero duplicates
            for (preset in decoded.presets) {
                assertEquals(preset.widgetIds.distinct(), preset.widgetIds)
                assertTrue(preset.widgetIds.all { DashboardWidgetCatalog.byId(it) != null })
            }
        }
    }

    @Test
    fun dashboardPresets_unicodeSurrogatePairsControlCharsAndOversizedLists() {
        // 31 ASCII chars + 2-code-unit emoji (😀 = \uD83D\uDE00) puts high surrogate at index 31!
        val emojiBoundaryName = "A".repeat(31) + "\uD83D\uDE00" + "trailing"
        val controlName = "\u0000\u0007\n  My\tPreset\r\n  "
        val rtlAndEmoji = "🔥🏥 صحة テスト\u200B\uFE0F".repeat(5)

        val base = DashboardPresetsEngine.defaultConfig()
        val validIds = DashboardWidgetCatalog.all.take(10).map { it.id }

        val c1 = DashboardPresetsEngine.createCustomPreset(base, emojiBoundaryName, validIds)
        val created1 = c1.presets.last()
        assertFalse(
            "Truncated preset name must never end with dangling high surrogate",
            created1.name.isNotEmpty() && Character.isHighSurrogate(created1.name.last()),
        )
        assertTrue(created1.name.length <= DashboardPresetsEngine.MAX_PRESET_NAME_LENGTH)

        val c2 = DashboardPresetsEngine.createCustomPreset(c1, controlName, validIds)
        val created2 = c2.presets.last()
        assertTrue("Control chars must be stripped", created2.name.none { it.isISOControl() })
        assertEquals("MyPreset", created2.name)

        val c3 = DashboardPresetsEngine.createCustomPreset(c2, rtlAndEmoji, validIds + validIds + listOf("bogus_id"))
        val created3 = c3.presets.last()
        assertFalse(created3.name.isNotEmpty() && Character.isHighSurrogate(created3.name.last()))
        assertEquals(validIds, created3.widgetIds)

        // Oversized config with 250 custom presets + duplicate IDs & duplicate widget IDs
        val hugePresets = (0 until 250).map { idx ->
            DashboardPreset(
                id = if (idx % 5 == 0) "dup_id" else "custom_$idx",
                name = "Preset #$idx",
                widgetIds = validIds + validIds + listOf("nonexistent_$idx"),
                builtIn = false,
            )
        }
        val sanitizedHuge = DashboardPresetsEngine.sanitize(
            DashboardConfig(activePresetId = "nonexistent", presets = hugePresets)
        )
        val ids = sanitizedHuge.presets.map { it.id }
        assertEquals("Preset IDs must be deduplicated", ids.distinct(), ids)
        assertNotNull(DashboardPresetsEngine.activePreset(sanitizedHuge))
    }

    @Test
    fun dashboardPresetStore_diskPersistenceCorruptEmptyOversizedAndRoundTripFuzz() {
        val tempDir = Files.createTempDirectory("qa-presets-fuzz").toFile()
        try {
            val file = File(tempDir, DashboardPresetStore.FILE_NAME)

            // 1. Missing directory / missing file -> factory defaults
            assertEquals(DashboardPresetsEngine.defaultConfig(), DashboardPresetStore.loadFromDir(tempDir))

            // 2. Empty file -> factory defaults
            file.writeText("", Charsets.UTF_8)
            assertEquals(DashboardPresetsEngine.defaultConfig(), DashboardPresetStore.loadFromDir(tempDir))

            // 3. Truncated / binary garbage -> factory defaults
            file.writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x7B, 0x22, 0x61))
            assertEquals(DashboardPresetsEngine.defaultConfig(), DashboardPresetStore.loadFromDir(tempDir))

            // 4. Oversized > 1 MiB file -> safely rejected without OOM, falls back to defaults
            file.writeBytes(ByteArray(1_100_000) { 'A'.code.toByte() })
            assertEquals(DashboardPresetsEngine.defaultConfig(), DashboardPresetStore.loadFromDir(tempDir))

            // 5. 200-step deterministic random mutation + encode/decode + disk round-trip fuzz
            val rng = Random(20261217L)
            val catalogIds = DashboardWidgetCatalog.all.map { it.id }
            var cfg = DashboardPresetsEngine.defaultConfig()

            repeat(200) { step ->
                val targetPreset = cfg.presets[rng.nextInt(cfg.presets.size)]
                cfg = when (rng.nextInt(9)) {
                    0 -> DashboardPresetsEngine.selectPreset(cfg, targetPreset.id)
                    1 -> DashboardPresetsEngine.addWidget(cfg, targetPreset.id, catalogIds[rng.nextInt(catalogIds.size)])
                    2 -> {
                        val wid = targetPreset.widgetIds.randomOrNull(rng) ?: "bogus"
                        DashboardPresetsEngine.removeWidget(cfg, targetPreset.id, wid)
                    }
                    3 -> {
                        val size = targetPreset.widgetIds.size.coerceAtLeast(1)
                        DashboardPresetsEngine.moveWidget(
                            cfg,
                            targetPreset.id,
                            rng.nextInt(-2, size + 2),
                            rng.nextInt(-2, size + 2),
                        )
                    }
                    4 -> DashboardPresetsEngine.createCustomPreset(
                        cfg,
                        "Fuzz_$step ${if (step % 3 == 0) "🧬" else ""}",
                        List(rng.nextInt(0, 6)) { catalogIds[rng.nextInt(catalogIds.size)] },
                    )
                    5 -> DashboardPresetsEngine.duplicatePreset(cfg, targetPreset.id, "Copy_$step")
                    6 -> DashboardPresetsEngine.renamePreset(cfg, targetPreset.id, "Ren_$step")
                    7 -> DashboardPresetsEngine.deletePreset(cfg, targetPreset.id)
                    else -> DashboardPresetsEngine.resetBuiltInPreset(cfg, targetPreset.id)
                }

                // Invariants must hold after EVERY single mutation
                assertNotNull(DashboardPresetsEngine.activePreset(cfg))
                assertEquals(cfg.presets.map { it.id }.distinct(), cfg.presets.map { it.id })
                for (p in cfg.presets) {
                    assertEquals(p.widgetIds.distinct(), p.widgetIds)
                }

                if (step % 25 == 0) {
                    val encoded = DashboardPresetsEngine.encodeConfig(cfg)
                    assertEquals(cfg, DashboardPresetsEngine.decodeConfig(encoded))
                    DashboardPresetStore.saveToDir(tempDir, cfg)
                    assertEquals(cfg, DashboardPresetStore.loadFromDir(tempDir))
                }
            }

            // Reset restores factory defaults cleanly on disk
            val reset = DashboardPresetStore.resetInDir(tempDir)
            assertEquals(DashboardPresetsEngine.defaultConfig(), reset)
            assertEquals(reset, DashboardPresetStore.loadFromDir(tempDir))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun dashboardWidgetCatalog_uniqueIdsAndSafeExtractorsOnAdversarialStrings() {
        val allIds = DashboardWidgetCatalog.all.map { it.id }
        assertEquals("All catalog widget IDs must be unique", allIds.distinct(), allIds)

        val evilIds = listOf("", " ", ":", "::", ":::", "domain:", "domain:bogus:key", "trend:", "dna:", "overview:", "\u0000\n")
        for (id in evilIds) {
            DashboardWidgetCatalog.byId(id)
            DashboardWidgetCatalog.extractDomainCardKey(id)
            DashboardWidgetCatalog.extractTrendMetricId(id)
            DashboardWidgetCatalog.extractDnaCardKey(id)
            DashboardWidgetCatalog.extractOverviewKey(id)
            DashboardWidgetCatalog.filter(query = id)
        }
    }

    // ── 2. Models.kt / Aggregations / LivePulse JSON Codec Fuzzing ───────────────────────────

    @Test
    fun modelsAndAggregationCodecs_handleCorruptTruncatedAndUnexpectedJsonGracefully() {
        val badJson = listOf(
            "",
            "   ",
            "{",
            "[]",
            "null",
            "42",
            """"text"""",
            """{"nights":"not_an_array"}""",
            """{"bins":"not_an_array","latest":123}""",
            """{"device":true,"event_counts":"oops"}""",
            """{"nights":[{"ymd":"2026-04-15","in_bed_h":7.5,"extra_future_field":{"a":[1,2,3]}}""", // truncated!
        )

        for (raw in badJson) {
            // decodeHourlyHr & decodeQuickSummary & Core.parseLivePulse MUST NEVER throw!
            decodeHourlyHr(raw)
            decodeQuickSummary(raw)
            val pulse = Core.parseLivePulse(raw, raw, "2026-04-15")
            assertAllNumbersFinite(pulse, "Core.parseLivePulse")

            // SummaryJson throws SerializationException on structurally invalid JSON (never NPE/OOM)
            try {
                val decoded = SummaryJson.decodeFromString(Summary.serializer(), raw)
                assertNotNull(decoded)
            } catch (_: SerializationException) {
                // Expected on invalid JSON
            } catch (_: IllegalArgumentException) {
                // Expected on primitive/null root
            }
        }

        // Valid Summary with unknown extra keys & round-trip serialization
        val withExtras = """{"nights":[{"ymd":"2026-04-14","start":"23:00","end":"07:00","in_bed_h":8.0,"future_sensor":123}],"unknown_root_block":[1,2,3]}"""
        val parsed = SummaryJson.decodeFromString(Summary.serializer(), withExtras)
        assertEquals(1, parsed.nights.size)
        assertEquals(8.0, parsed.nights[0].inBedH!!, 1e-9)

        val roundTrip = Summary(
            digest = "qa-roundtrip",
            nights = listOf(NightRow(ymd = "2026-04-14", start = "23:15", end = "07:05", inBedH = 7.83, hrvMs = 62.0)),
            activityDaily = mapOf("2026-04-15" to DailyStat(activeKcal = 410.0, totalKcal = 2150.0, steps = 9100.0, distanceM = 7000.0)),
        )
        val encoded = SummaryJson.encodeToString(Summary.serializer(), roundTrip)
        assertEquals(roundTrip, SummaryJson.decodeFromString(Summary.serializer(), encoded))
    }

    // ── 3. CitationRegistry Fuzzing & HTTPS Integrity ────────────────────────────────────────

    @Test
    fun citationRegistry_fuzzingNeverThrowsAndAllUrlsAreHttps() {
        assertTrue("CitationRegistry must not be empty", CitationRegistry.all.isNotEmpty())
        for (ref in CitationRegistry.all) {
            assertTrue("Citation ${ref.key} must have non-blank title", ref.title.isNotBlank())
            assertTrue("Citation ${ref.key} URL must use https://: ${ref.url}", ref.url.startsWith("https://"))
            ref.wikiUrl?.let { wiki ->
                assertTrue("Citation ${ref.key} wikiUrl must use https://: $wiki", wiki.startsWith("https://"))
            }
        }

        val fuzzInputs = listOf(
            null,
            "",
            "   ",
            ";;;,,,///|||",
            "()",
            "((()))",
            "Tanaka 2001; Karvonen 1957 / Unknown Author 2099",
            "éàüñö — 🧬\u0000\n\t",
            "a;".repeat(2_000),
            "FAO/WHO/UNU 2004",
        )
        for (input in fuzzInputs) {
            CitationRegistry.isNonStudyTag(input)
            CitationRegistry.resolveAll(input)
            CitationRegistry.unresolvedTokens(input)
            if (input != null) {
                CitationRegistry.lookup(input)
            }
        }
    }

    // ── 4. ManziSync URL, Auth, SQLite Magic & JSON Fuzzing ──────────────────────────────────

    @Test
    fun manziSync_urlAuthSqliteAndJsonFuzzing() {
        val rejectedUrls = listOf(
            "",
            "   ",
            "javascript:alert(1)",
            "file:///etc/passwd",
            "ftp://oura.pakbania.nyc",
            "http://oura.pakbania.nyc",          // cleartext public domain forbidden
            "http://example.com:8080",
            "http://100.63.255.255",             // just below Tailscale CGNAT 100.64.0.0/10
            "http://100.128.0.1",                // just above Tailscale CGNAT 100.127.255.255
            "http://0100.64.0.1",                // octal-style leading zero forbidden
            "http://192.168.1.999",              // octet > 255
            "http://10.0.0.1",                   // not in cleartext allowlist
            "https://user:pass@oura.pakbania.nyc",
            "https://oura.pakbania.nyc?token=1",
            "https://oura.pakbania.nyc#frag",
            "https://oura.pakbania.nyc:0",
            "https://oura.pakbania.nyc:70000",
            "https://oura.pakbania.nyc\r\nX-Injected: 1",
            "https://",
        )
        for (bad in rejectedUrls) {
            assertNull("Expected URL to be rejected: $bad", ManziSync.normalizeAndValidateHubUrl(bad))
        }

        assertEquals("https://oura.pakbania.nyc", ManziSync.normalizeAndValidateHubUrl("  HTTPS://OURA.PAKBANIA.NYC///  "))
        assertEquals("http://100.64.0.1:8080", ManziSync.normalizeAndValidateHubUrl("http://100.64.0.1:8080/"))
        assertEquals("http://100.127.255.254", ManziSync.normalizeAndValidateHubUrl("http://100.127.255.254"))
        assertEquals("http://127.0.0.1:8420", ManziSync.normalizeAndValidateHubUrl("http://127.0.0.1:8420/"))
        assertEquals("http://192.168.1.50", ManziSync.normalizeAndValidateHubUrl("http://192.168.1.50/"))
        assertEquals("http://localhost:8000", ManziSync.normalizeAndValidateHubUrl("http://localhost:8000"))

        // Basic auth header
        assertNull(ManziSync.buildBasicAuthHeader("", "secret"))
        assertNull(ManziSync.buildBasicAuthHeader("   ", "secret"))
        assertNull(ManziSync.buildBasicAuthHeader("user", ""))
        val header = ManziSync.buildBasicAuthHeader("  mario  ", " p@ss:w0rd 🧬 ")
        assertNotNull(header)
        assertTrue(header!!.startsWith("Basic "))

        // SQLite 3 magic header validation
        assertFalse(ManziSync.isValidSqliteHeader(ByteArray(0)))
        assertFalse(ManziSync.isValidSqliteHeader("SQLite format 3\u0000".toByteArray(Charsets.US_ASCII))) // < 100 bytes
        val validDbBytes = ByteArray(100)
        "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII).copyInto(validDbBytes)
        assertTrue(ManziSync.isValidSqliteHeader(validDbBytes))
        validDbBytes[15] = 0x01 // corrupt NUL terminator
        assertFalse(ManziSync.isValidSqliteHeader(validDbBytes))

        // JSON response fuzzing
        val badResponses = listOf("", "{", "[]", "null", """{"ok":false,"key":"0123456789abcdef0123456789abcdef"}""", """{"key":"not-hex"}""")
        for (raw in badResponses) {
            assertNull(ManziSync.parseRingKeyResponse(raw))
            val imp = ManziSync.parseHubImportResponse(raw)
            assertFalse(imp.ok)
        }
    }

    // ── 5. Synthetic DNA Genotype, Variant & Report Fuzzing (100% Synthetic Fixtures) ────────

    @Test
    fun dnaGenotypeParser_rejectsMalformedAndVcfStyleNoCallsAndNormalizesPhasedVsUnphased() {
        // Regression test: previously "NO_CALL" -> "AC", "GAP" -> "AG", "INS/AT" -> "AT"!
        val invalidGenotypes = listOf(
            null,
            "",
            "   ",
            "--",
            "./.",
            ".|.",
            "0|1",
            "1/0",
            "0/0",
            "1|1",
            "NO_CALL",
            "NOCALL",
            "GAP",
            "INS/AT",
            "DEL/CG",
            "A/G/T",      // multi-allelic triploid
            "ACG",
            "A",
            "NN",
            "A/N",
            "AT/GC",      // multi-base indel
            "C/T;PASS",
        )
        for (bad in invalidGenotypes) {
            assertNull(
                "DnaPanelsEngine.normalizeDiploidAlleles must reject '$bad'",
                DnaPanelsEngine.normalizeDiploidAlleles(bad),
            )
        }

        // Clinical compound haplotype synthesizers MUST reject NO_CALL / GAP / INS/AT (never call APOE e3/e4!)
        assertNull(DnaRepository.deriveApoe("NO_CALL", "GAP"))
        assertNull(DnaRepository.deriveApoe("INS/AT", "0|1"))
        assertNull(DnaRepository.deriveMthfr("NO_CALL", "INS/AT"))
        assertNull(DnaPanelsEngine.deriveHfe("GAP", "NO_CALL"))
        assertNull(DnaPanelsEngine.deriveComt("NO_CALL"))
        assertNull(DnaPanelsEngine.deriveBitterTaste("GAP", "INS/AT"))
        assertNull(DnaPanelsEngine.deriveMc1r("0|1", "1/0"))

        // Phased vs unphased vs reversed valid alleles MUST normalize identically
        assertEquals("AG", DnaPanelsEngine.normalizeDiploidAlleles("A|G"))
        assertEquals("AG", DnaPanelsEngine.normalizeDiploidAlleles("G|A"))
        assertEquals("AG", DnaPanelsEngine.normalizeDiploidAlleles("g/a"))
        assertEquals("CT", DnaPanelsEngine.normalizeDiploidAlleles(" T / C "))
        assertEquals("CT", DnaPanelsEngine.normalizeDiploidAlleles("tc"))
        assertEquals("GG", DnaPanelsEngine.normalizeDiploidAlleles("G G"))

        // APOE e3/e4 agrees across phased/unphased/reversed orderings
        val apoe1 = DnaRepository.deriveApoe("T|C", "C/C")
        val apoe2 = DnaRepository.deriveApoe("c/t", "C|C")
        assertNotNull(apoe1)
        assertEquals(apoe1?.haplotype, apoe2?.haplotype)
    }

    @Test
    fun dnaReportAndPanelEngine_malformedSyntheticVariantsAndLargeThroughput() {
        // 1. Malformed / edge-case synthetic report JSON with LenientStringListSerializer variations
        val weirdJson = """
            {
              "file": "synthetic_qa_fixture.vcf.gz",
              "build": "GRCh38",
              "traits_total": -5,
              "traits_missing": -10,
              "applied_scores": "PGS000018",
              "traits": [
                {"id": "t1", "name": "", "category": "", "rsid": "", "chrom": "chr99", "pos": -1, "found": true, "no_call": false, "genotype": "NO_CALL"},
                {"id": "t2", "name": "MultiAllelic", "category": "cardio", "rsid": "rs429358", "chrom": "19", "pos": 44908684, "found": true, "no_call": false, "genotype": "A/G/T"},
                {"id": "t3", "name": "Phased", "category": "neuro", "rsid": "rs4680", "chrom": "22", "pos": 19963748, "found": true, "no_call": false, "genotype": "G|A", "interp": {"label": "Met/Val", "magnitude": "GOOD"}},
                {"id": "t4", "name": "NoCallWithGeno", "category": "pharma", "rsid": "rs4244285", "found": true, "no_call": true, "genotype": "A/A"}
              ],
              "scores": [
                {"id": "PGS000018", "name": "", "category": "cardio", "source": "pgs", "value": 1.25, "matched": 999, "total": 100, "ambiguous": -3, "mismatched": -2, "fraction": 1.8}
              ]
            }
        """.trimIndent()

        val parsed = DnaRepository.parseReportResponse(weirdJson)
        assertEquals(listOf("PGS000018"), parsed.appliedScores)
        val insights = DnaRepository.deriveInsights(parsed)
        val suite = DnaPanelsEngine.buildSuite(parsed)
        assertAllNumbersFinite(insights, "dna.malformed.insights")
        assertAllNumbersFinite(suite, "dna.malformed.suite")
        assertTrue(insights.totalCount >= 0)
        assertTrue(insights.missingCount >= 0)

        // Empty report with negative counts in header fields must clamp to >= 0
        val negHeader = DnaRepository.deriveInsights(DnaReport(traitsTotal = -4, traitsMissing = -9))
        assertEquals(0, negHeader.totalCount)
        assertEquals(0, negHeader.missingCount)

        // Malformed lookup JSON & PGS ID validation
        val lookup = DnaRepository.parseLookupResponse("""{"found":true,"variant":{"rsid":"","chrom":"INVALID_CHR","pos":-5,"ref":"ACGT","alt":"A,G,T","alleles":["0|1","./."],"no_call":true}}""")
        assertTrue(lookup.found)
        assertNull(DnaRepository.normalizePgsId(""))
        assertNull(DnaRepository.normalizePgsId("PGS123"))
        assertNull(DnaRepository.normalizePgsId("PGS000018; DROP TABLE"))
        assertEquals("PGS000018", DnaRepository.normalizePgsId("  pgs000018 "))

        // 2. Large synthetic DNA throughput test: 1,200 traits + 50 PGS scores × 100 contributors (with NaN/Inf poisons!)
        val categories = listOf("pharma", "cardio", "neuro", "nutrition", "athletic", "sleep", "immune", "traits")
        val magnitudes = listOf("good", "neutral", "watch", "UNKNOWN")
        val syntheticTraits = List(1_200) { i ->
            DnaTraitResult(
                id = "syn_trait_$i",
                name = "Synthetic Variant $i",
                category = categories[i % categories.size],
                rsid = "rs${1_000_000 + i}",
                chrom = "chr${(i % 22) + 1}",
                pos = 10_000L + i * 137L,
                found = i % 10 != 0,
                noCall = i % 17 == 0,
                genotype = when (i % 7) {
                    0 -> "A|G"
                    1 -> "T/C"
                    2 -> "GG"
                    3 -> "NO_CALL"
                    4 -> "0|1"
                    5 -> "C|T"
                    else -> "A/A"
                },
                interp = DnaGenoInterp(
                    label = "Effect $i",
                    magnitude = magnitudes[i % magnitudes.size],
                ),
            )
        }
        val syntheticScores = List(50) { sIdx ->
            DnaScoreResult(
                id = "PGS%06d".format(sIdx + 1),
                name = "Synthetic PGS $sIdx",
                category = categories[sIdx % categories.size],
                source = if (sIdx < 5) "builtin" else "pgs",
                value = if (sIdx == 0) Double.NaN else if (sIdx == 1) Double.POSITIVE_INFINITY else (sIdx - 25) * 0.15,
                metric = if (sIdx < 5) "band" else "prs",
                matched = 800 + sIdx,
                total = 1_000,
                fraction = if (sIdx == 2) Double.NaN else (sIdx % 10) / 10.0,
                band = DnaScoreBand(label = "Band", magnitude = magnitudes[sIdx % magnitudes.size]),
                contributors = List(100) { cIdx ->
                    DnaContributor(
                        rsid = "rs${2_000_000 + sIdx * 100 + cIdx}",
                        effectAllele = "A",
                        weight = if (cIdx == 0) Double.NaN else (cIdx - 50) * 0.01,
                        dosage = cIdx % 3,
                        contribution = if (cIdx == 1) Double.POSITIVE_INFINITY else (cIdx - 50) * 0.02,
                    )
                },
            )
        }
        val largeReport = DnaReport(
            file = "synthetic_1200_traits.vcf.gz",
            build = "GRCh38",
            traitsTotal = syntheticTraits.size,
            traits = syntheticTraits,
            scores = syntheticScores,
        )

        val t0 = System.nanoTime()
        val largeInsights = DnaRepository.deriveInsights(largeReport)
        val largeSuite = DnaPanelsEngine.buildSuite(largeReport)
        val searched = DnaPanelsEngine.filterTraits(largeReport, DnaPanelsEngine.FILTER_ALL, showMissing = true, searchQuery = "rs10005")
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0

        assertAllNumbersFinite(largeInsights, "dna.large.insights")
        assertAllNumbersFinite(largeSuite, "dna.large.suite")
        assertTrue("Expected search hits in synthetic 1200-trait report", searched.isNotEmpty())
        assertTrue("Large synthetic DNA report processing too slow: ${"%.1f".format(elapsedMs)} ms", elapsedMs < 3_000.0)
    }
}
