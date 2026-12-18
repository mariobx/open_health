package md.thomas.openoura.dna

import md.thomas.openoura.cards.core.CardState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM unit tests for [DnaPanelsEngine] using synthetic fixtures only.
 *
 * Covers all 11 DNA Lab cards, gating boundaries, CPIC PGx star-allele syntheses,
 * HFE/MTHFR/APOE/COMT/TAS2R38/MC1R compound analyses, score gauge vs PGS coverage
 * separation, NaN/Inf resilience, and Trait Explorer filtering.
 */
class DnaPanelsEngineTest {

    // ── Synthetic fixture builders ────────────────────────────────────────────

    private fun trait(
        id: String,
        name: String,
        category: String,
        rsid: String,
        genotype: String? = "AA",
        label: String = "Typical",
        magnitude: String = "neutral",
        found: Boolean = true,
        noCall: Boolean = false,
        note: String? = null,
    ) = DnaTraitResult(
        id = id,
        name = name,
        category = category,
        rsid = rsid,
        chrom = "1",
        pos = 1000L,
        found = found,
        noCall = noCall,
        genotype = genotype,
        interp = if (found && !noCall) DnaGenoInterp(label = label, magnitude = magnitude, note = note) else null,
        note = note,
    )

    private fun builtinScore(
        id: String,
        name: String,
        category: String,
        value: Double,
        fraction: Double,
        matched: Int,
        total: Int,
        bandLabel: String,
        magnitude: String,
        contributors: List<DnaContributor> = emptyList(),
    ) = DnaScoreResult(
        id = id,
        name = name,
        category = category,
        source = "builtin",
        weightType = "beta",
        value = value,
        metric = "band",
        matched = matched,
        total = total,
        fraction = fraction,
        band = DnaScoreBand(label = bandLabel, magnitude = magnitude),
        contributors = contributors,
    )

    private fun pgsScore(
        id: String,
        name: String,
        value: Double,
        matched: Int,
        total: Int,
        ambiguous: Int = 0,
        mismatched: Int = 0,
        logScaled: Boolean = true,
        contributors: List<DnaContributor> = emptyList(),
    ) = DnaScoreResult(
        id = id,
        name = name,
        category = "cardio",
        source = "pgs",
        traitReported = name,
        weightType = if (logScaled) "OR" else "beta",
        genomeBuild = "GRCh38",
        value = value,
        metric = "coverage",
        matched = matched,
        total = total,
        ambiguous = ambiguous,
        mismatched = mismatched,
        fraction = if (total > 0) matched.toDouble() / total.toDouble() else 0.0,
        logScaled = logScaled,
        band = null,
        contributors = contributors,
    )

    // ── Card 1: Genome Call Quality ───────────────────────────────────────────

    @Test
    fun `coverage summary gates on empty report`() {
        val cov = DnaPanelsEngine.computeCoverageSummary(DnaReport())
        assertTrue(cov.state is CardState.NeedsData)
        val needs = cov.state as CardState.NeedsData
        assertEquals(0, needs.have)
        assertEquals(1, needs.need)
        assertEquals(0.0, cov.callRatePct, 1e-9)
        assertEquals("Unnamed genome", cov.fileName)
        assertNull(cov.avgScoreCoveragePct)
    }

    @Test
    fun `coverage summary counts matched, no-call, and missing across categories`() {
        val report = DnaReport(
            file = "Synthetic.vcf.gz",
            build = "GRCh38",
            traits = listOf(
                trait("s1", "CLOCK", "sleep", "rs1801260", "AA", magnitude = "good"),
                trait("s2", "PER3", "sleep", "rs228697", "--", found = true, noCall = true),
                trait("s3", "ADA", "sleep", "rs73598374", null, found = false, noCall = false),
                trait("p1", "SLCO1B1", "pharma", "rs4149056", "CT", magnitude = "watch"),
            ),
            scores = listOf(
                builtinScore("caffeine-sensitivity", "Caffeine", "nutrition", 1.5, 0.5, 2, 2, "Moderate", "neutral"),
                pgsScore("PGS000018", "CAD", 0.31, 800, 1000, ambiguous = 12, mismatched = 4),
            ),
        )
        val cov = DnaPanelsEngine.computeCoverageSummary(report)
        assertEquals(CardState.Ready, cov.state)
        assertEquals("Synthetic.vcf.gz", cov.fileName)
        assertEquals("GRCh38", cov.genomeBuild)
        assertEquals(4, cov.totalTraits)
        assertEquals(2, cov.matchedTraits)
        assertEquals(1, cov.noCallTraits)
        assertEquals(1, cov.missingTraits)
        assertEquals(50.0, cov.callRatePct, 1e-6)
        assertEquals(1, cov.goodCount)
        assertEquals(0, cov.neutralCount)
        assertEquals(1, cov.watchCount)
        assertEquals(2, cov.scoreCount)
        assertEquals(1, cov.builtinScoreCount)
        assertEquals(1, cov.pgsScoreCount)
        // Mean of 100% (2/2) and 80% (800/1000) = 90%
        assertEquals(90.0, cov.avgScoreCoveragePct!!, 1e-6)
        assertEquals(12, cov.totalScoreAmbiguous)
        assertEquals(4, cov.totalScoreMismatched)

        val sleepRow = cov.categoryRows.first { it.category == "sleep" }
        assertEquals(3, sleepRow.total)
        assertEquals(1, sleepRow.matched)
        assertEquals(1, sleepRow.noCall)
        assertEquals(1, sleepRow.missing)
        assertEquals(1.0 / 3.0, sleepRow.callRate, 1e-6)
    }

    @Test
    fun `coverage summary falls back to header totals when traits list is empty`() {
        val report = DnaReport(file = "HeaderOnly.vcf.gz", traitsTotal = 113, traitsMissing = 10)
        val cov = DnaPanelsEngine.computeCoverageSummary(report)
        assertEquals(CardState.Ready, cov.state)
        assertEquals(113, cov.totalTraits)
        assertEquals(0, cov.matchedTraits)
        assertEquals(10, cov.missingTraits)
    }

    @Test
    fun `coverage summary places canonical categories before custom categories`() {
        val report = DnaReport(
            traits = listOf(
                trait("z1", "Custom", "zebra", "rs1", "AA"),
                trait("i1", "SOD2", "immune", "rs4880", "GG"),
                trait("s1", "CLOCK", "sleep", "rs1801260", "AA"),
                trait("a1", "ACTN3", "athletic", "rs1815739", "CC"),
            )
        )
        val cov = DnaPanelsEngine.computeCoverageSummary(report)
        assertEquals(listOf("sleep", "athletic", "immune", "zebra"), cov.categoryRows.map { it.category })
    }

    // ── Card 2: Category Balance Matrix ───────────────────────────────────────

    @Test
    fun `category matrix gates when zero traits are matched`() {
        val report = DnaReport(
            traits = listOf(trait("s1", "CLOCK", "sleep", "rs1801260", null, found = false))
        )
        val matrix = DnaPanelsEngine.computeCategoryMatrix(report)
        assertTrue(matrix.state is CardState.NeedsData)
    }

    @Test
    fun `category matrix computes exact proportional fractions and ignores uncalled`() {
        val report = DnaReport(
            traits = listOf(
                trait("c1", "A", "cardio", "rs1", "AA", magnitude = "good"),
                trait("c2", "B", "cardio", "rs2", "AG", magnitude = "neutral"),
                trait("c3", "C", "cardio", "rs3", "GG", magnitude = "watch"),
                trait("c4", "D", "cardio", "rs4", "GG", magnitude = "watch"),
                trait("c5", "E", "cardio", "rs5", "--", found = true, noCall = true, magnitude = "watch"),
            )
        )
        val matrix = DnaPanelsEngine.computeCategoryMatrix(report)
        assertEquals(CardState.Ready, matrix.state)
        assertEquals(4, matrix.totalMatched)
        assertEquals(1, matrix.goodCount)
        assertEquals(1, matrix.neutralCount)
        assertEquals(2, matrix.watchCount)

        val cardio = matrix.rows.single()
        assertEquals(0.25f, cardio.goodFrac, 1e-6f)
        assertEquals(0.25f, cardio.neutralFrac, 1e-6f)
        assertEquals(0.50f, cardio.watchFrac, 1e-6f)
    }

    // ── Card 3: Pharmacogenomics (PGx) Panel ──────────────────────────────────

    @Test
    fun `pgx panel gates when no pharma traits are matched`() {
        val report = DnaReport(
            traits = listOf(trait("s1", "CLOCK", "sleep", "rs1801260", "AA"))
        )
        val pgx = DnaPanelsEngine.computePgxPanel(report)
        assertTrue(pgx.state is CardState.NeedsData)
        assertEquals(0, pgx.matchedTraits)
    }

    @Test
    fun `pgx CYP2C19 synthesizes all CPIC metabolizer phenotypes`() {
        fun check(g2: String, g17: String, expectedDip: String, expectedPheno: String, expectedMag: String) {
            val report = DnaReport(
                traits = listOf(
                    trait("c2", "CYP2C19*2", "pharma", "rs4244285", g2),
                    trait("c17", "CYP2C19*17", "pharma", "rs12248560", g17),
                )
            )
            val row = DnaPanelsEngine.computePgxPanel(report).genes.single { it.gene == "CYP2C19" }
            assertEquals(expectedDip, row.diplotype)
            assertEquals(expectedPheno, row.phenotype)
            assertEquals(expectedMag, row.magnitude)
        }

        check("GG", "CC", "*1/*1", "Normal metabolizer (tested sites)", "good")
        check("GG", "CT", "*1/*17", "Rapid metabolizer", "neutral")
        check("GG", "TT", "*17/*17", "Ultrarapid metabolizer", "watch")
        check("AG", "CC", "*1/*2", "Intermediate metabolizer", "watch")
        check("AG", "CT", "*2/*17 (unphased)", "Intermediate metabolizer (provisional)", "watch")
        check("AA", "CC", "*2/*2", "Poor metabolizer", "watch")
        // Unphased impossible >2 variant alleles safely degrades to indeterminate watch
        check("AA", "TT", "Unphased complex", "Indeterminate (review clinically)", "watch")
    }

    @Test
    fun `pgx CYP2C19 notes partial coverage when one locus is uncalled`() {
        val report = DnaReport(
            traits = listOf(
                trait("c2", "CYP2C19*2", "pharma", "rs4244285", "GG"),
                trait("c17", "CYP2C19*17", "pharma", "rs12248560", null, found = false),
            )
        )
        val row = DnaPanelsEngine.computePgxPanel(report).genes.single { it.gene == "CYP2C19" }
        assertTrue(row.diplotype!!.contains("*17 uncalled"))
        assertEquals("neutral", row.magnitude)
        assertEquals(1, row.matchedCount)
        assertEquals(2, row.totalCount)
    }

    @Test
    fun `pgx CYP2C9 synthesizes all CPIC activity scores`() {
        fun check(g2: String, g3: String, expectedDip: String, expectedPheno: String, expectedMag: String) {
            val report = DnaReport(
                traits = listOf(
                    trait("c2", "CYP2C9*2", "pharma", "rs1799853", g2),
                    trait("c3", "CYP2C9*3", "pharma", "rs1057910", g3),
                )
            )
            val row = DnaPanelsEngine.computePgxPanel(report).genes.single { it.gene == "CYP2C9" }
            assertEquals(expectedDip, row.diplotype)
            assertEquals(expectedPheno, row.phenotype)
            assertEquals(expectedMag, row.magnitude)
        }

        check("CC", "AA", "*1/*1 (AS 2.0)", "Normal metabolizer (tested sites)", "good")
        check("CT", "AA", "*1/*2 (AS 1.5)", "Intermediate metabolizer", "watch")
        check("TT", "AA", "*2/*2 (AS 1.0)", "Intermediate metabolizer", "watch")
        check("CC", "AC", "*1/*3 (AS 1.0)", "Intermediate metabolizer", "watch")
        check("CT", "AC", "*2/*3 (AS 0.5)", "Poor metabolizer", "watch")
        check("CC", "CC", "*3/*3 (AS 0.0)", "Poor metabolizer", "watch")
    }

    @Test
    fun `pgx NAT2 synthesizes rapid, intermediate, and compound slow acetylators`() {
        fun check(g5: String, g6: String, expectedPheno: String, expectedMag: String) {
            val report = DnaReport(
                traits = listOf(
                    trait("n5", "NAT2*5", "pharma", "rs1801280", g5),
                    trait("n6", "NAT2*6", "pharma", "rs1799930", g6),
                )
            )
            val row = DnaPanelsEngine.computePgxPanel(report).genes.single { it.gene == "NAT2" }
            assertEquals(expectedPheno, row.phenotype)
            assertEquals(expectedMag, row.magnitude)
        }

        check("TT", "GG", "Rapid acetylator (tested sites)", "good")
        check("CT", "GG", "Intermediate acetylator", "neutral")
        check("TT", "AG", "Intermediate acetylator", "neutral")
        check("CT", "AG", "Slow acetylator", "watch")
        check("CC", "GG", "Slow acetylator", "watch")
        check("TT", "AA", "Slow acetylator", "watch")
    }

    @Test
    fun `pgx panel adds combined warfarin note when CYP2C9 or VKORC1 is watch`() {
        val watchReport = DnaReport(
            traits = listOf(
                trait("c2", "CYP2C9*2", "pharma", "rs1799853", "CT"),
                trait("c3", "CYP2C9*3", "pharma", "rs1057910", "AA"),
                trait("vk", "VKORC1", "pharma", "rs9923231", "CC", label = "Standard dose", magnitude = "neutral"),
            )
        )
        assertNotNull(DnaPanelsEngine.computePgxPanel(watchReport).warfarinCombinedNote)

        val typicalReport = DnaReport(
            traits = listOf(
                trait("c2", "CYP2C9*2", "pharma", "rs1799853", "CC"),
                trait("c3", "CYP2C9*3", "pharma", "rs1057910", "AA"),
                trait("vk", "VKORC1", "pharma", "rs9923231", "CC", label = "Standard dose", magnitude = "neutral"),
            )
        )
        assertNull(DnaPanelsEngine.computePgxPanel(typicalReport).warfarinCombinedNote)
    }

    @Test
    fun `pgx panel absorbs custom pharma genes and sorts watch before good before uncalled`() {
        val report = DnaReport(
            traits = listOf(
                trait("dpyd", "DPYD*2A", "pharma", "rs3918290", "CC", label = "Normal DPD", magnitude = "good"),
                trait("slco", "SLCO1B1", "pharma", "rs4149056", "CT", label = "Intermediate", magnitude = "watch"),
                trait("tpmt", "TPMT*3C", "pharma", "rs1142345", null, found = false),
                trait("cyp2d6", "Codeine & tamoxifen (CYP2D6*4)", "pharma", "rs3892097", "CT", label = "Reduced", magnitude = "watch"),
            )
        )
        val pgx = DnaPanelsEngine.computePgxPanel(report)
        assertEquals(CardState.Ready, pgx.state)
        assertEquals(2, pgx.watchGeneCount)
        assertEquals(1, pgx.goodGeneCount)
        assertEquals(listOf("CYP2D6*4", "SLCO1B1", "DPYD", "TPMT"), pgx.genes.map { it.gene })
    }

    // ── Card 4: Nutrigenomics & Methylation Panel ─────────────────────────────

    @Test
    fun `deriveHfe resolves all classic iron-regulation genotypes`() {
        assertEquals(DnaPanelsEngine.HfeStatus.NORMAL, DnaPanelsEngine.deriveHfe("GG", "CC")?.status)
        assertEquals("good", DnaPanelsEngine.deriveHfe("GG", "CC")?.magnitude)

        assertEquals(DnaPanelsEngine.HfeStatus.H63D_CARRIER, DnaPanelsEngine.deriveHfe("GG", "CG")?.status)
        assertEquals("neutral", DnaPanelsEngine.deriveHfe("GG", "CG")?.magnitude)

        assertEquals(DnaPanelsEngine.HfeStatus.C282Y_CARRIER, DnaPanelsEngine.deriveHfe("AG", "CC")?.status)

        val homH63D = DnaPanelsEngine.deriveHfe("GG", "GG")
        assertEquals(DnaPanelsEngine.HfeStatus.HOMOZYGOUS_H63D, homH63D?.status)
        assertEquals("watch", homH63D?.magnitude)

        val compound = DnaPanelsEngine.deriveHfe("GA", "GC")
        assertEquals(DnaPanelsEngine.HfeStatus.COMPOUND_HETEROZYGOUS, compound?.status)
        assertEquals("watch", compound?.magnitude)
        assertEquals(1, compound?.c282yCopies)
        assertEquals(1, compound?.h63dCopies)

        val homC282Y = DnaPanelsEngine.deriveHfe("AA", "CC")
        assertEquals(DnaPanelsEngine.HfeStatus.HOMOZYGOUS_C282Y, homC282Y?.status)
        assertEquals("watch", homC282Y?.magnitude)

        // Single-site partial and invalid inputs
        assertEquals(DnaPanelsEngine.HfeStatus.C282Y_CARRIER, DnaPanelsEngine.deriveHfe("AG", null)?.status)
        assertNull(DnaPanelsEngine.deriveHfe(null, null))
        assertNull(DnaPanelsEngine.deriveHfe("TT", "AA"))
    }

    @Test
    fun `nutrigenomics gates on zero nutrition calls and delegates sensory and glycemic loci`() {
        val report = DnaReport(
            traits = listOf(
                trait("bt", "Bitter taste", "nutrition", "rs713598", "CC"),
                trait("cil", "Cilantro", "nutrition", "rs72921001", "AA"),
                trait("tcf", "TCF7L2", "nutrition", "rs7903146", "CC"),
                trait("fto", "FTO", "nutrition", "rs9939609", "TT"),
            )
        )
        // Those 4 SNPs belong to Sensory & Cardiometabolic panels, so Nutrigenomics sees 0 own calls.
        val nutri = DnaPanelsEngine.computeNutrigenomicsPanel(report)
        assertTrue(nutri.state is CardState.NeedsData)
    }

    @Test
    fun `nutrigenomics pairs MTHFR, HFE, and three composite scores without duplicating raw MTHFR rows`() {
        val report = DnaReport(
            traits = listOf(
                trait("m677", "MTHFR C677T", "nutrition", "rs1801133", "AG"),
                trait("m1298", "MTHFR A1298C", "nutrition", "rs1801131", "GT"),
                trait("mtrr", "MTRR", "nutrition", "rs1801394", "GG", magnitude = "watch"),
                trait("hfe1", "HFE C282Y", "nutrition", "rs1800562", "GG", magnitude = "good"),
                trait("hfe2", "HFE H63D", "nutrition", "rs1799945", "CC", magnitude = "good"),
                trait("lct", "Lactase", "nutrition", "rs4988235", "TT", magnitude = "good"),
                trait("cyp", "CYP1A2", "nutrition", "rs762551", "AA", magnitude = "good"),
                trait("fads", "FADS1", "nutrition", "rs174547", "CC", magnitude = "watch"),
            ),
            scores = listOf(
                builtinScore("methylation-folate", "Methylation", "nutrition", 1.2, 0.4, 5, 5, "Moderate", "neutral"),
                builtinScore("vitamin-d-pathway", "Vitamin D", "nutrition", 0.6, 0.2, 5, 5, "Lower", "good"),
                builtinScore("caffeine-sensitivity", "Caffeine", "nutrition", 2.5, 0.8, 2, 2, "High", "watch"),
            ),
        )
        val nutri = DnaPanelsEngine.computeNutrigenomicsPanel(report)
        assertEquals(CardState.Ready, nutri.state)
        assertEquals(8, nutri.matchedTraits)
        assertEquals(MthfrStatus.COMPOUND_HETEROZYGOUS, nutri.mthfr?.status)
        assertEquals(DnaPanelsEngine.HfeStatus.NORMAL, nutri.hfe?.status)
        assertNotNull(nutri.methylationScore)
        assertNotNull(nutri.vitaminDScore)
        assertNotNull(nutri.caffeineScore)

        val listedRsids = nutri.subgroups.flatMap { it.traits }.map { it.rsid }
        assertFalse("rs1801133" in listedRsids)
        assertFalse("rs1801131" in listedRsids)
        assertFalse("rs1800562" in listedRsids)
        assertFalse("rs1799945" in listedRsids)
        assertTrue("rs1801394" in listedRsids)
        assertTrue("rs4988235" in listedRsids)
        assertTrue("rs174547" in listedRsids)
    }

    // ── Card 5: Athletic & Recovery Panel ─────────────────────────────────────

    @Test
    fun `athletic panel pairs endurance composite and counts tendon watch flags`() {
        val report = DnaReport(
            traits = listOf(
                trait("actn3", "ACTN3", "athletic", "rs1815739", "TT", magnitude = "neutral"),
                trait("col5", "COL5A1", "athletic", "rs12722", "TT", magnitude = "watch"),
                trait("il6", "IL6", "athletic", "rs1800795", "GG", magnitude = "watch"),
                trait("ppar", "PPARGC1A", "athletic", "rs8192678", "CC", magnitude = "good"),
            ),
            scores = listOf(
                builtinScore("endurance-vs-power", "Endurance vs Power", "athletic", 2.8, 0.74, 7, 7, "Endurance-leaning", "good"),
            ),
        )
        val ath = DnaPanelsEngine.computeAthleticPanel(report)
        assertEquals(CardState.Ready, ath.state)
        assertEquals(0.74, ath.spectrumPosition!!, 1e-6)
        assertEquals("Endurance-leaning", ath.spectrumLabel)
        assertEquals(2, ath.tendonWatchCount)
        assertEquals(3, ath.subgroups.size)
    }

    @Test
    fun `athletic panel computes allele fallback spectrum when composite score is absent`() {
        val powerReport = DnaReport(
            traits = listOf(
                trait("actn3", "ACTN3", "athletic", "rs1815739", "CC"), // 0/2 endurance
                trait("ace", "ACE", "athletic", "rs4343", "GG"),       // 0/2 endurance
            )
        )
        val power = DnaPanelsEngine.computeAthleticPanel(powerReport)
        assertEquals(0.0, power.spectrumPosition!!, 1e-6)
        assertEquals("Power / sprint leaning", power.spectrumLabel)

        val endReport = DnaReport(
            traits = listOf(
                trait("actn3", "ACTN3", "athletic", "rs1815739", "TT"), // 2/2
                trait("ace", "ACE", "athletic", "rs4343", "AA"),        // 2/2
            )
        )
        val end = DnaPanelsEngine.computeAthleticPanel(endReport)
        assertEquals(1.0, end.spectrumPosition!!, 1e-6)
        assertEquals("Endurance leaning", end.spectrumLabel)
    }

    @Test
    fun `athletic panel gates when no athletic traits exist`() {
        assertTrue(DnaPanelsEngine.computeAthleticPanel(DnaReport()).state is CardState.NeedsData)
    }

    // ── Card 6: Sleep & Circadian Panel ───────────────────────────────────────

    @Test
    fun `sleep panel pairs chronotype score and falls back cleanly when score absent`() {
        val withScore = DnaReport(
            traits = listOf(
                trait("rgs", "RGS16", "sleep", "rs516134", "CC", magnitude = "good"),
                trait("ada", "ADA", "sleep", "rs73598374", "CT", magnitude = "good"),
                trait("ad2", "ADORA2A", "sleep", "rs5751876", "TT", magnitude = "watch"),
            ),
            scores = listOf(
                builtinScore("sleep-chronotype-morning", "Morning Chronotype", "sleep", 2.1, 0.82, 5, 5, "Morning-leaning", "good"),
            ),
        )
        val panel = DnaPanelsEngine.computeSleepPanel(withScore)
        assertEquals(CardState.Ready, panel.state)
        assertEquals(0.82, panel.chronotypePosition!!, 1e-6)
        assertEquals("Morning-leaning", panel.chronotypeLabel)
        assertEquals(3, panel.subgroups.size)

        val fallbackEvening = DnaReport(
            traits = listOf(
                trait("rgs", "RGS16", "sleep", "rs516134", "TT"),   // 0/2
                trait("clk", "CLOCK", "sleep", "rs1801260", "GG"),  // 0/2
                trait("per3", "PER3", "sleep", "rs228697", "GG"),   // 0/2
            )
        )
        val evPanel = DnaPanelsEngine.computeSleepPanel(fallbackEvening)
        assertEquals(0.0, evPanel.chronotypePosition!!, 1e-6)
        assertEquals("Evening leaning", evPanel.chronotypeLabel)
    }

    @Test
    fun `sleep panel gates on empty report`() {
        assertTrue(DnaPanelsEngine.computeSleepPanel(DnaReport()).state is CardState.NeedsData)
    }

    // ── Card 7: Cardiometabolic & ApoE Panel ──────────────────────────────────

    @Test
    fun `cardio panel combines APOE, composites, TCF7L2, FTO, and detects clotting watch`() {
        val report = DnaReport(
            traits = listOf(
                trait("e4", "APOE 429", "cardio", "rs429358", "TT", magnitude = "good"),
                trait("e2", "APOE 7412", "cardio", "rs7412", "CT", magnitude = "good"),
                trait("lpa", "LPA", "cardio", "rs10455872", "AG", magnitude = "watch"),
                trait("c9", "9p21", "cardio", "rs10757278", "AA", magnitude = "good"),
                trait("fvl", "Factor V Leiden", "cardio", "rs6025", "CT", magnitude = "watch"),
                trait("tcf", "TCF7L2", "nutrition", "rs7903146", "TT", magnitude = "watch"),
                trait("fto", "FTO", "nutrition", "rs9939609", "AT", magnitude = "neutral"),
            ),
            scores = listOf(
                builtinScore("cardiometabolic-lipids", "Lipids", "cardio", 0.9, 0.35, 7, 7, "About average", "neutral"),
                builtinScore("t2d-illustrative", "T2D", "health", 0.8, 0.70, 4, 4, "Higher than average", "watch"),
            ),
        )
        val cardio = DnaPanelsEngine.computeCardioPanel(report)
        assertEquals(CardState.Ready, cardio.state)
        assertEquals("ε2/ε3", cardio.apoe?.haplotype)
        assertNotNull(cardio.lipidsScore)
        assertNotNull(cardio.t2dScore)
        assertEquals(1, cardio.clottingWatchCount)
        assertEquals(7, cardio.matchedTraits)

        // APOE raw rsids should not duplicate inside subgroups when synthesized
        val tableRsids = cardio.subgroups.flatMap { it.traits }.map { it.rsid }
        assertFalse("rs429358" in tableRsids)
        assertFalse("rs7412" in tableRsids)
        assertTrue("rs7903146" in tableRsids)
        assertTrue("rs9939609" in tableRsids)
    }

    @Test
    fun `cardio panel keeps single called APOE SNP in lipids group if pair is incomplete`() {
        val report = DnaReport(
            traits = listOf(
                trait("e4", "APOE 429", "cardio", "rs429358", "TT", magnitude = "good"),
                trait("e2", "APOE 7412", "cardio", "rs7412", null, found = false),
            )
        )
        val cardio = DnaPanelsEngine.computeCardioPanel(report)
        assertNull(cardio.apoe)
        val tableRsids = cardio.subgroups.flatMap { it.traits }.map { it.rsid }
        assertTrue("rs429358" in tableRsids)
    }

    // ── Card 8: Neurotransmitter & Stress Response Panel ──────────────────────

    @Test
    fun `deriveComt resolves warrior, balanced, worrier, and rejects invalid`() {
        val w = DnaPanelsEngine.deriveComt("GG")
        assertEquals(DnaPanelsEngine.ComtStyle.WARRIOR, w?.style)
        assertEquals(0.15f, w!!.position, 1e-6f)

        val b = DnaPanelsEngine.deriveComt("G/A")
        assertEquals(DnaPanelsEngine.ComtStyle.BALANCED, b?.style)
        assertEquals(0.50f, b!!.position, 1e-6f)

        val r = DnaPanelsEngine.deriveComt("aa")
        assertEquals(DnaPanelsEngine.ComtStyle.WORRIER, r?.style)
        assertEquals(0.85f, r!!.position, 1e-6f)

        assertNull(DnaPanelsEngine.deriveComt("CC"))
        assertNull(DnaPanelsEngine.deriveComt("--"))
    }

    @Test
    fun `neuro panel synthesizes COMT without duplicating rs4680 in subgroups`() {
        val report = DnaReport(
            traits = listOf(
                trait("comt", "COMT", "neuro", "rs4680", "AG"),
                trait("bdnf", "BDNF", "neuro", "rs6265", "CC", magnitude = "good"),
                trait("faah", "FAAH", "neuro", "rs324420", "AC", magnitude = "good"),
                trait("oxtr", "OXTR", "neuro", "rs53576", "GG"),
            )
        )
        val neuro = DnaPanelsEngine.computeNeuroPanel(report)
        assertEquals(CardState.Ready, neuro.state)
        assertEquals(DnaPanelsEngine.ComtStyle.BALANCED, neuro.comt?.style)
        assertEquals(4, neuro.matchedTraits)
        val tableRsids = neuro.subgroups.flatMap { it.traits }.map { it.rsid }
        assertFalse("rs4680" in tableRsids)
        assertTrue("rs6265" in tableRsids)
        assertTrue("rs324420" in tableRsids)
    }

    // ── Card 9: Immune & Oxidative Defense Panel ──────────────────────────────

    @Test
    fun `immune panel pairs oxidative composite and builds three subgroups`() {
        val report = DnaReport(
            traits = listOf(
                trait("sod2", "SOD2", "immune", "rs4880", "GG", magnitude = "good"),
                trait("tnf", "TNF", "immune", "rs1800629", "AG", magnitude = "watch"),
                trait("fut2", "FUT2", "immune", "rs601338", "AA", magnitude = "good"),
                trait("hla", "HLA-DQ2.5", "immune", "rs2187668", "CC", magnitude = "good"),
            ),
            scores = listOf(
                builtinScore("oxidative-recovery", "Oxidative", "immune", 0.85, 0.28, 6, 6, "Lower load", "good"),
            ),
        )
        val immune = DnaPanelsEngine.computeImmunePanel(report)
        assertEquals(CardState.Ready, immune.state)
        assertEquals(4, immune.matchedTraits)
        assertEquals(1, immune.watchCount)
        assertEquals(3, immune.goodCount)
        assertNotNull(immune.oxidativeScore)
        assertEquals(3, immune.subgroups.size)
    }

    // ── Card 10: Sensory & Physical Traits Showcase ───────────────────────────

    @Test
    fun `deriveBitterTaste classifies strong PAV, intermediate, and AVI across one or two SNPs`() {
        val pav = DnaPanelsEngine.deriveBitterTaste("CC", "GG")
        assertEquals("Strong bitter taster (PAV)", pav?.label)
        assertEquals(4, pav?.tasterAlleles)
        assertEquals(4, pav?.maxAlleles)

        val mid = DnaPanelsEngine.deriveBitterTaste("CG", "AG")
        assertEquals("Intermediate taster (PAV/AVI)", mid?.label)
        assertEquals(2, mid?.tasterAlleles)

        val avi = DnaPanelsEngine.deriveBitterTaste("GG", "AA")
        assertEquals("Bitter non-taster (AVI)", avi?.label)
        assertEquals(0, avi?.tasterAlleles)

        // Single-SNP fallback
        val singlePav = DnaPanelsEngine.deriveBitterTaste("CC", null)
        assertEquals("Strong bitter taster (PAV)", singlePav?.label)
        assertEquals(2, singlePav?.maxAlleles)

        assertNull(DnaPanelsEngine.deriveBitterTaste(null, null))
    }

    @Test
    fun `deriveMc1r counts red hair R151C and R160W alleles`() {
        assertEquals(0, DnaPanelsEngine.deriveMc1r("CC", "CC")?.rVariantCopies)
        assertEquals("neutral", DnaPanelsEngine.deriveMc1r("CC", "CC")?.magnitude)

        assertEquals(1, DnaPanelsEngine.deriveMc1r("CT", "CC")?.rVariantCopies)
        assertEquals("neutral", DnaPanelsEngine.deriveMc1r("CT", "CC")?.magnitude)

        val comp = DnaPanelsEngine.deriveMc1r("CT", "CT")
        assertEquals(2, comp?.rVariantCopies)
        assertEquals("watch", comp?.magnitude)
    }

    @Test
    fun `sensory panel integrates TAS2R38 and cilantro with traits category`() {
        val report = DnaReport(
            traits = listOf(
                trait("bt1", "TAS2R38 A49P", "nutrition", "rs713598", "CC"),
                trait("bt2", "TAS2R38 V262A", "nutrition", "rs1726866", "GG"),
                trait("cil", "Cilantro", "nutrition", "rs72921001", "AA"),
                trait("eye", "Eye colour", "traits", "rs12913832", "AA"),
                trait("ear", "Earwax", "traits", "rs17822931", "TT", magnitude = "good"),
                trait("r1", "MC1R R151C", "traits", "rs1805007", "CT"),
                trait("r2", "MC1R R160W", "traits", "rs1805008", "CC"),
            )
        )
        val sensory = DnaPanelsEngine.computeSensoryTraitsPanel(report)
        assertEquals(CardState.Ready, sensory.state)
        assertEquals(7, sensory.matchedTraits)
        assertEquals("Strong bitter taster (PAV)", sensory.bitterTaste?.label)
        assertEquals(1, sensory.mc1r?.rVariantCopies)

        // Synthesized TAS2R38 & MC1R SNPs omitted from raw subgroup rows; cilantro, eye, earwax kept
        val tableRsids = sensory.subgroups.flatMap { it.traits }.map { it.rsid }
        assertFalse("rs713598" in tableRsids)
        assertFalse("rs1805007" in tableRsids)
        assertTrue("rs72921001" in tableRsids)
        assertTrue("rs12913832" in tableRsids)
        assertTrue("rs17822931" in tableRsids)
    }

    // ── Card 11: Polygenic & Composite Score Gauges ───────────────────────────

    @Test
    fun `scores panel gates when report has no scores`() {
        val model = DnaPanelsEngine.computeScoresPanel(DnaReport())
        assertTrue(model.state is CardState.NeedsData)
        assertTrue(model.allScores.isEmpty())
    }

    @Test
    fun `scores panel cleanly separates illustrative band gauges from PGS coverage scores`() {
        val report = DnaReport(
            scores = listOf(
                pgsScore("PGS000018", "Coronary Artery Disease", 0.55, 1400, 2000, ambiguous = 10, mismatched = 2),
                builtinScore("oxidative-recovery", "Oxidative", "immune", 1.2, 0.33, 5, 6, "Average", "neutral"),
                builtinScore("sleep-chronotype-morning", "Morningness", "sleep", 2.0, 0.625, 5, 5, "Morning", "good"),
            )
        )
        val model = DnaPanelsEngine.computeScoresPanel(report)
        assertEquals(CardState.Ready, model.state)
        assertEquals(2, model.illustrativeScores.size)
        assertEquals(1, model.pgsCatalogScores.size)

        // Canonical illustrative order places sleep-chronotype-morning before oxidative-recovery
        assertEquals(listOf("sleep-chronotype-morning", "oxidative-recovery"), model.illustrativeScores.map { it.id })

        // Illustrative score keeps gaugeFraction distinct from coverageFraction (5/6 != 0.33)
        val ox = model.illustrativeScores[1]
        assertEquals(0.33, ox.gaugeFraction!!, 1e-6)
        assertEquals(5.0 / 6.0, ox.coverageFraction, 1e-6)

        // PGS score has null gaugeFraction (no fabricated percentile!) and exact coverageFraction 0.7
        val pgs = model.pgsCatalogScores.single()
        assertFalse(pgs.isIllustrative)
        assertNull(pgs.gaugeFraction)
        assertEquals(0.70, pgs.coverageFraction, 1e-6)
    }

    @Test
    fun `scores panel sanitizes NaN, Infinity, negative totals, and sorts contributors by abs contribution`() {
        val badScore = DnaScoreResult(
            id = "broken-score",
            name = "Edge Score",
            source = "builtin",
            metric = "band",
            value = Double.NaN,
            fraction = Double.POSITIVE_INFINITY,
            matched = 10,
            total = -5,
            ambiguous = -2,
            mismatched = -1,
            contributors = listOf(
                DnaContributor("rs1", "A", 0.1, 1, 0.1),
                DnaContributor("rs2", "C", -0.5, 2, -1.0),
                DnaContributor("rs3", "G", Double.NaN, 1, Double.NaN),
                DnaContributor("rs4", "T", 0.3, 2, 0.6),
            ),
        )
        val model = DnaPanelsEngine.computeScoresPanel(DnaReport(scores = listOf(badScore)))
        val item = model.illustrativeScores.single()
        assertNull(item.value)
        assertNull(item.gaugeFraction)
        assertEquals(0.0, item.coverageFraction, 1e-9)
        assertEquals(0, item.ambiguous)
        assertEquals(0, item.mismatched)
        assertEquals(listOf("rs2", "rs4", "rs1"), item.contributors.map { it.rsid })
    }

    // ── Trait Explorer Filtering & Formatting Helpers ─────────────────────────

    @Test
    fun `filterTraits supports category, watch, good, search query, and showMissing`() {
        val report = DnaReport(
            traits = listOf(
                trait("s1", "Chronotype (CLOCK)", "sleep", "rs1801260", "AA", magnitude = "neutral"),
                trait("s2", "Caffeine sleep (ADORA2A)", "sleep", "rs5751876", "TT", magnitude = "watch"),
                trait("s3", "Missing Sleep", "sleep", "rs9999", null, found = false),
                trait("a1", "Muscle type (ACTN3)", "athletic", "rs1815739", "CC", magnitude = "good"),
            )
        )

        val matchedAll = DnaPanelsEngine.filterTraits(report, DnaPanelsEngine.FILTER_ALL, showMissing = false)
        assertEquals(listOf("rs5751876", "rs1815739", "rs1801260"), matchedAll.map { it.rsid })

        val withMissing = DnaPanelsEngine.filterTraits(report, DnaPanelsEngine.FILTER_ALL, showMissing = true)
        assertEquals(4, withMissing.size)
        assertEquals("rs9999", withMissing.last().rsid)

        val watchOnly = DnaPanelsEngine.filterTraits(report, DnaPanelsEngine.FILTER_WATCH, showMissing = true)
        assertEquals(listOf("rs5751876"), watchOnly.map { it.rsid })

        val goodOnly = DnaPanelsEngine.filterTraits(report, DnaPanelsEngine.FILTER_GOOD, showMissing = true)
        assertEquals(listOf("rs1815739"), goodOnly.map { it.rsid })

        val sleepCaseInsensitive = DnaPanelsEngine.filterTraits(report, "SLEEP", showMissing = false)
        assertEquals(listOf("rs5751876", "rs1801260"), sleepCaseInsensitive.map { it.rsid })

        val searchByRsid = DnaPanelsEngine.filterTraits(report, DnaPanelsEngine.FILTER_ALL, showMissing = false, searchQuery = "1815739")
        assertEquals(listOf("rs1815739"), searchByRsid.map { it.rsid })

        val searchByGene = DnaPanelsEngine.filterTraits(report, DnaPanelsEngine.FILTER_ALL, showMissing = false, searchQuery = "adora2a")
        assertEquals(listOf("rs5751876"), searchByGene.map { it.rsid })
    }

    @Test
    fun `normalizeDiploidAlleles and formatScoreValue handle edge formats`() {
        assertEquals("CT", DnaPanelsEngine.normalizeDiploidAlleles("t/c"))
        assertEquals("AG", DnaPanelsEngine.normalizeDiploidAlleles(" G | A "))
        assertNull(DnaPanelsEngine.normalizeDiploidAlleles("--"))
        assertNull(DnaPanelsEngine.normalizeDiploidAlleles("A"))
        assertNull(DnaPanelsEngine.normalizeDiploidAlleles("ACG"))
        assertNull(DnaPanelsEngine.normalizeDiploidAlleles(null))

        assertEquals("--", DnaPanelsEngine.formatScoreValue(null))
        assertEquals("--", DnaPanelsEngine.formatScoreValue(Double.NaN))
        assertEquals("--", DnaPanelsEngine.formatScoreValue(Double.NEGATIVE_INFINITY))
        assertEquals("123.5", DnaPanelsEngine.formatScoreValue(123.46))
        assertEquals("12.35", DnaPanelsEngine.formatScoreValue(12.346))
        assertEquals("0.420", DnaPanelsEngine.formatScoreValue(0.42))
    }

    // ── Full Suite Integration Test ───────────────────────────────────────────

    @Test
    fun `buildSuite produces Ready state across all 11 cards for a multi-domain synthetic genome`() {
        val report = DnaReport(
            file = "SyntheticFull.snp.vcf.gz",
            build = "GRCh38",
            traits = listOf(
                // sleep
                trait("chronotype", "Chronotype (CLOCK)", "sleep", "rs1801260", "AA", "Morning", "neutral"),
                trait("deep-sleep", "Deep sleep (ADA)", "sleep", "rs73598374", "CT", "More deep sleep", "good"),
                // athletic
                trait("actn3", "Muscle type (ACTN3)", "athletic", "rs1815739", "CT", "Mixed", "neutral"),
                trait("col5a1-tendon", "Tendon (COL5A1)", "athletic", "rs12722", "CC", "Lower risk", "good"),
                // nutrition
                trait("mthfr-677", "MTHFR C677T", "nutrition", "rs1801133", "GG", "Normal", "good"),
                trait("mthfr-1298", "MTHFR A1298C", "nutrition", "rs1801131", "TT", "Normal", "good"),
                trait("lactase", "Lactase", "nutrition", "rs4988235", "TT", "Tolerant", "good"),
                trait("bitter-taste", "TAS2R38", "nutrition", "rs713598", "CG", "Intermediate", "neutral"),
                trait("tcf7l2", "TCF7L2", "nutrition", "rs7903146", "CC", "Lower risk", "good"),
                // cardio
                trait("apoe-e4", "APOE 429", "cardio", "rs429358", "TT", "No e4", "good"),
                trait("apoe-e2", "APOE 7412", "cardio", "rs7412", "CC", "No e2", "neutral"),
                trait("lpa", "LPA", "cardio", "rs10455872", "AA", "Typical", "good"),
                // neuro
                trait("comt", "COMT", "neuro", "rs4680", "GG", "Warrior", "neutral"),
                trait("bdnf", "BDNF", "neuro", "rs6265", "CC", "Val/Val", "good"),
                // pharma
                trait("cyp2c19-2", "CYP2C19*2", "pharma", "rs4244285", "GG", "No *2", "good"),
                trait("cyp2c19-17", "CYP2C19*17", "pharma", "rs12248560", "CC", "Typical", "neutral"),
                trait("slco1b1", "SLCO1B1", "pharma", "rs4149056", "TT", "Normal", "good"),
                // traits
                trait("eye-color", "Eye colour", "traits", "rs12913832", "GG", "Brown", "neutral"),
                trait("earwax", "Earwax", "traits", "rs17822931", "CC", "Wet", "neutral"),
                // immune
                trait("sod2", "SOD2", "immune", "rs4880", "GG", "High import", "good"),
                trait("fut2-sec", "FUT2", "immune", "rs601338", "GG", "Secretor", "neutral"),
            ),
            scores = listOf(
                builtinScore("sleep-chronotype-morning", "Morningness", "sleep", 1.8, 0.56, 5, 5, "Morning-leaning", "good"),
                builtinScore("endurance-vs-power", "Endurance vs Power", "athletic", 1.9, 0.50, 7, 7, "Balanced", "good"),
                builtinScore("methylation-folate", "Methylation", "nutrition", 0.5, 0.15, 5, 5, "Lower load", "good"),
                builtinScore("vitamin-d-pathway", "Vitamin D", "nutrition", 1.2, 0.36, 5, 5, "Average", "neutral"),
                builtinScore("caffeine-sensitivity", "Caffeine", "nutrition", 0.5, 0.17, 2, 2, "Low", "good"),
                builtinScore("cardiometabolic-lipids", "Lipids", "cardio", 0.4, 0.08, 7, 7, "Lower load", "good"),
                builtinScore("t2d-illustrative", "T2D", "health", 0.2, 0.17, 4, 4, "Lower", "good"),
                builtinScore("oxidative-recovery", "Oxidative", "immune", 0.9, 0.25, 6, 6, "Lower load", "good"),
            ),
        )

        val suite = DnaPanelsEngine.buildSuite(report)
        assertEquals(CardState.Ready, suite.coverage.state)
        assertEquals(CardState.Ready, suite.categoryMatrix.state)
        assertEquals(CardState.Ready, suite.pgx.state)
        assertEquals(CardState.Ready, suite.nutrigenomics.state)
        assertEquals(CardState.Ready, suite.athletic.state)
        assertEquals(CardState.Ready, suite.sleep.state)
        assertEquals(CardState.Ready, suite.cardio.state)
        assertEquals(CardState.Ready, suite.neuro.state)
        assertEquals(CardState.Ready, suite.immune.state)
        assertEquals(CardState.Ready, suite.sensory.state)
        assertEquals(CardState.Ready, suite.scores.state)

        assertEquals(8, suite.coverage.categoryRows.size)
        assertEquals(8, suite.scores.illustrativeScores.size)
        assertEquals("ε3/ε3", suite.cardio.apoe?.haplotype)
        assertEquals(MthfrStatus.NORMAL, suite.nutrigenomics.mthfr?.status)
        assertEquals(DnaPanelsEngine.ComtStyle.WARRIOR, suite.neuro.comt?.style)
    }

    // ── Additional Boundary & Partial-Call Tests ──────────────────────────────

    @Test
    fun `pgx CYP2C9 handles partial calls and unphased complex calls safely`() {
        val partialReport = DnaReport(
            traits = listOf(
                trait("c2", "CYP2C9*2", "pharma", "rs1799853", "CC"),
                trait("c3", "CYP2C9*3", "pharma", "rs1057910", null, found = false),
            )
        )
        val partial = DnaPanelsEngine.computePgxPanel(partialReport).genes.single { it.gene == "CYP2C9" }
        assertTrue(partial.diplotype!!.contains("*3 uncalled"))
        assertEquals("neutral", partial.magnitude)

        val complexReport = DnaReport(
            traits = listOf(
                trait("c2", "CYP2C9*2", "pharma", "rs1799853", "TT"),
                trait("c3", "CYP2C9*3", "pharma", "rs1057910", "CC"),
            )
        )
        val complex = DnaPanelsEngine.computePgxPanel(complexReport).genes.single { it.gene == "CYP2C9" }
        assertEquals("Unphased complex", complex.diplotype)
        assertEquals("watch", complex.magnitude)
    }

    @Test
    fun `pgx NAT2 handles single-site call and all-uncalled sites cleanly`() {
        val singleSite = DnaReport(
            traits = listOf(
                trait("n5", "NAT2*5", "pharma", "rs1801280", "TT"),
                trait("n6", "NAT2*6", "pharma", "rs1799930", "--", found = true, noCall = true),
            )
        )
        val row = DnaPanelsEngine.computePgxPanel(singleSite).genes.single { it.gene == "NAT2" }
        assertTrue(row.diplotype!!.contains("*6 uncalled"))
        assertEquals("neutral", row.magnitude)
        assertEquals(1, row.matchedCount)

        val uncalled = DnaReport(
            traits = listOf(
                trait("n5", "NAT2*5", "pharma", "rs1801280", null, found = false),
                trait("n6", "NAT2*6", "pharma", "rs1799930", null, found = false),
                trait("slco", "SLCO1B1", "pharma", "rs4149056", "TT", magnitude = "good"),
            )
        )
        val natUncalled = DnaPanelsEngine.computePgxPanel(uncalled).genes.single { it.gene == "NAT2" }
        assertEquals("Not called", natUncalled.phenotype)
        assertNull(natUncalled.diplotype)
        assertEquals(0, natUncalled.matchedCount)
    }

    @Test
    fun `nutrigenomics keeps single called MTHFR site in subgroup when pair is incomplete`() {
        val report = DnaReport(
            traits = listOf(
                trait("m677", "MTHFR C677T", "nutrition", "rs1801133", "AG", "Intermediate", "neutral"),
                trait("m1298", "MTHFR A1298C", "nutrition", "rs1801131", null, found = false),
            )
        )
        val nutri = DnaPanelsEngine.computeNutrigenomicsPanel(report)
        assertEquals(CardState.Ready, nutri.state)
        assertNull(nutri.mthfr)
        val tableRsids = nutri.subgroups.flatMap { it.traits }.map { it.rsid }
        assertTrue("rs1801133" in tableRsids)
    }

    @Test
    fun `neuro panel gates on empty input and retains rs4680 when genotype is non-COMT`() {
        assertTrue(DnaPanelsEngine.computeNeuroPanel(DnaReport()).state is CardState.NeedsData)

        val oddComt = DnaReport(
            traits = listOf(
                trait("comt", "COMT", "neuro", "rs4680", "CC", "Unknown strand", "neutral"),
                trait("bdnf", "BDNF", "neuro", "rs6265", "CC", "Val/Val", "good"),
            )
        )
        val neuro = DnaPanelsEngine.computeNeuroPanel(oddComt)
        assertNull(neuro.comt)
        val tableRsids = neuro.subgroups.flatMap { it.traits }.map { it.rsid }
        assertTrue("rs4680" in tableRsids)
    }

    @Test
    fun `immune panel gates on empty input and routes unknown immune marker to overflow subgroup`() {
        assertTrue(DnaPanelsEngine.computeImmunePanel(DnaReport()).state is CardState.NeedsData)

        val report = DnaReport(
            traits = listOf(
                trait("cat", "Catalase (CAT)", "immune", "rs1001179", "CT", "Intermediate", "neutral"),
            )
        )
        val immune = DnaPanelsEngine.computeImmunePanel(report)
        assertEquals(CardState.Ready, immune.state)
        assertEquals("Other Immune Markers", immune.subgroups.single().title)
        assertEquals(listOf("rs1001179"), immune.subgroups.single().traits.map { it.rsid })
    }

    @Test
    fun `sensory panel gates on empty input and supports single-locus MC1R and TAS2R38 calls`() {
        assertTrue(DnaPanelsEngine.computeSensoryTraitsPanel(DnaReport()).state is CardState.NeedsData)

        val report = DnaReport(
            traits = listOf(
                trait("bt2", "TAS2R38 V262A", "nutrition", "rs1726866", "AA"),
                trait("r2", "MC1R R160W", "traits", "rs1805008", "TT", magnitude = "watch"),
            )
        )
        val sensory = DnaPanelsEngine.computeSensoryTraitsPanel(report)
        assertEquals(CardState.Ready, sensory.state)
        assertEquals("Bitter non-taster (AVI)", sensory.bitterTaste?.label)
        assertEquals("rs1726866 AA", sensory.bitterTaste?.genotypeDetail)
        assertEquals(2, sensory.mc1r?.rVariantCopies)
        assertEquals("watch", sensory.mc1r?.magnitude)
        assertEquals("rs1805008 TT", sensory.mc1r?.genotypeDetail)
    }

    @Test
    fun `category matrix safely handles zero-matched categories alongside populated ones`() {
        val report = DnaReport(
            traits = listOf(
                trait("s1", "CLOCK", "sleep", "rs1801260", "AA", magnitude = "good"),
                trait("i1", "SOD2", "immune", "rs4880", null, found = false),
            )
        )
        val matrix = DnaPanelsEngine.computeCategoryMatrix(report)
        assertEquals(CardState.Ready, matrix.state)
        val immuneRow = matrix.rows.first { it.category.equals("immune", ignoreCase = true) }
        assertEquals(0, immuneRow.matched)
        assertEquals(0f, immuneRow.goodFrac, 1e-6f)
        assertEquals(0f, immuneRow.neutralFrac, 1e-6f)
        assertEquals(0f, immuneRow.watchFrac, 1e-6f)
    }

    @Test
    fun `scores panel returns null avgCoveragePct when all scores have zero total`() {
        val zeroScore = DnaScoreResult(id = "empty-score", name = "Empty", source = "pgs", metric = "coverage", total = 0, matched = 0)
        val panel = DnaPanelsEngine.computeScoresPanel(DnaReport(scores = listOf(zeroScore)))
        assertEquals(CardState.Ready, panel.state)
        assertNull(panel.avgCoveragePct)
        assertEquals(0.0, panel.pgsCatalogScores.single().coverageFraction, 1e-9)
    }

    @Test
    fun `filterTraits returns empty on unmatched search and hides uncalled in missing-only category`() {
        val report = DnaReport(
            traits = listOf(
                trait("i1", "SOD2", "immune", "rs4880", null, found = false),
                trait("s1", "CLOCK", "sleep", "rs1801260", "AA"),
            )
        )
        assertTrue(DnaPanelsEngine.filterTraits(report, DnaPanelsEngine.FILTER_ALL, showMissing = true, searchQuery = "nonexistent").isEmpty())
        assertTrue(DnaPanelsEngine.filterTraits(report, "immune", showMissing = false).isEmpty())
        assertEquals(1, DnaPanelsEngine.filterTraits(report, "immune", showMissing = true).size)
    }
}
