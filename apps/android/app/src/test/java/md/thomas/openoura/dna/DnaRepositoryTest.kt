package md.thomas.openoura.dna

import md.thomas.openoura.data.SummaryJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM unit tests for [DnaRepository] wire-contract decoding, APOE & MTHFR compound
 * synthesis, category/magnitude aggregation, PGS Catalog ID validation, and URL builders.
 */
class DnaRepositoryTest {

    @Test
    fun `DnaFilesResponse decodes exact oura-dna files payload`() {
        val json = """
            {
              "catalog_ok": true,
              "genomes": [
                {"name": "SampleGenome.snp.vcf.gz", "size": 5680945, "kind": "snp-indel", "scoreable": true}
              ],
              "scores": [
                {
                  "key": "builtin:caffeine_composite",
                  "source": "builtin",
                  "id": "caffeine_composite",
                  "name": "Caffeine Sensitivity",
                  "category": "Nutrition",
                  "variants": 4,
                  "weight_type": "beta"
                },
                {
                  "key": "pgs:PGS000018",
                  "source": "pgs",
                  "id": "PGS000018",
                  "name": "Coronary Artery Disease",
                  "category": "Cardio",
                  "variants": 1745179,
                  "weight_type": "beta",
                  "extra_ignored_field": 123
                }
              ]
            }
        """.trimIndent()

        val files = DnaRepository.parseFilesResponse(json)
        assertTrue(files.catalogOk)
        assertEquals(1, files.genomes.size)
        assertEquals("SampleGenome.snp.vcf.gz", files.genomes[0].name)
        assertEquals(5680945L, files.genomes[0].size)
        assertEquals("snp-indel", files.genomes[0].kind)
        assertTrue(files.genomes[0].scoreable)

        assertEquals(2, files.scores.size)
        assertEquals("builtin:caffeine_composite", files.scores[0].key)
        assertEquals("builtin", files.scores[0].source)
        assertEquals(4, files.scores[0].variants)
        assertEquals("beta", files.scores[0].weightType)
        assertEquals("pgs:PGS000018", files.scores[1].key)
        assertEquals("PGS000018", files.scores[1].id)
    }

    @Test
    fun `DnaReport decodes exact oura-dna report JSON including string genotype, band object, and contributors`() {
        val json = """
            {
              "file": "SampleGenome.snp.vcf.gz",
              "build": "GRCh37",
              "traits_total": 3,
              "traits_missing": 1,
              "applied_scores": ["builtin:caffeine_composite"],
              "traits": [
                {
                  "id": "lactase_persistence",
                  "name": "Lactose Tolerance",
                  "category": "Nutrition",
                  "rsid": "rs4988235",
                  "chrom": "2",
                  "pos": 136608646,
                  "found": true,
                  "no_call": false,
                  "genotype": "CT",
                  "interp": {
                    "label": "Likely lactose tolerant",
                    "magnitude": "good",
                    "note": "One lactase-persistence allele is typically sufficient."
                  },
                  "note": "MCM6 regulatory variant.",
                  "source_url": "https://www.snpedia.com/index.php/Rs4988235"
                },
                {
                  "id": "caffeine_cyp1a2",
                  "name": "Caffeine Metabolism",
                  "category": "Sleep",
                  "rsid": "rs762551",
                  "chrom": "15",
                  "pos": 75041917,
                  "found": true,
                  "no_call": false,
                  "genotype": "AC",
                  "interp": {
                    "label": "Slower caffeine clearance",
                    "magnitude": "watch",
                    "note": "Afternoon caffeine is more likely to affect sleep onset."
                  }
                },
                {
                  "id": "missing_trait",
                  "name": "Uncalled Marker",
                  "category": "Immune",
                  "rsid": "rs9999999",
                  "found": false,
                  "no_call": false,
                  "genotype": null
                }
              ],
              "scores": [
                {
                  "id": "caffeine_composite",
                  "name": "Caffeine Sensitivity",
                  "category": "Sleep",
                  "source": "builtin",
                  "trait_reported": "Caffeine clearance & sleep impact",
                  "weight_type": "beta",
                  "genome_build": "GRCh37",
                  "value": 0.42,
                  "metric": "weighted sum",
                  "matched": 3,
                  "total": 4,
                  "ambiguous": 1,
                  "mismatched": 0,
                  "fraction": 0.75,
                  "log_scaled": false,
                  "band": {
                    "label": "Elevated sensitivity",
                    "magnitude": "watch",
                    "max": 1.0
                  },
                  "note": "Combines CYP1A2 and ADORA2A variants.",
                  "contributors": [
                    {
                      "rsid": "rs762551",
                      "effect_allele": "C",
                      "weight": 0.30,
                      "dosage": 1,
                      "contribution": 0.30
                    },
                    {
                      "rsid": "rs5751876",
                      "effect_allele": "T",
                      "weight": 0.06,
                      "dosage": 2,
                      "contribution": 0.12
                    }
                  ]
                }
              ],
              "error": null
            }
        """.trimIndent()

        val report = DnaRepository.parseReportResponse(json)
        assertEquals("SampleGenome.snp.vcf.gz", report.file)
        assertEquals("GRCh37", report.build)
        assertEquals(3, report.traitsTotal)
        assertEquals(1, report.traitsMissing)
        assertEquals(listOf("builtin:caffeine_composite"), report.appliedScores)
        assertNull(report.error)

        assertEquals(3, report.traits.size)
        val lactase = report.traits[0]
        assertEquals("CT", lactase.genotype)
        assertEquals("2", lactase.chrom)
        assertEquals(136608646L, lactase.pos)
        assertTrue(lactase.found)
        assertFalse(lactase.noCall)
        assertEquals("good", lactase.interp?.magnitude)
        assertEquals("Likely lactose tolerant", lactase.interp?.label)
        assertEquals("https://www.snpedia.com/index.php/Rs4988235", lactase.sourceUrl)

        assertEquals(1, report.scores.size)
        val score = report.scores[0]
        assertEquals("caffeine_composite", score.id)
        assertEquals("builtin", score.source)
        assertEquals(0.42, score.value!!, 1e-9)
        assertEquals(3, score.matched)
        assertEquals(4, score.total)
        assertEquals(1, score.ambiguous)
        assertEquals(0.75, score.fraction!!, 1e-9)
        assertFalse(score.logScaled)
        assertNotNull(score.band)
        assertEquals("Elevated sensitivity", score.band?.label)
        assertEquals("watch", score.band?.magnitude)
        assertEquals(1.0, score.band?.max!!, 1e-9)

        assertEquals(2, score.contributors.size)
        assertEquals("rs762551", score.contributors[0].rsid)
        assertEquals("C", score.contributors[0].effectAllele)
        assertEquals(1, score.contributors[0].dosage)
        assertEquals(0.30, score.contributors[0].contribution, 1e-9)

        // Round-trip offline cache serialization fidelity
        val roundTripped = DnaRepository.parseReportResponse(
            SummaryJson.encodeToString(DnaReport.serializer(), report)
        )
        assertEquals(report, roundTripped)
    }

    @Test
    fun `DnaLookupResult decodes variant alleles and catalog annotation`() {
        val json = """
            {
              "found": true,
              "variant": {
                "rsid": "rs4988235",
                "chrom": "2",
                "pos": 136608646,
                "ref": "G",
                "alt": "A",
                "key": "2:136608646",
                "alleles": ["G", "A"],
                "no_call": false
              },
              "annotation": {
                "trait": "Lactose Tolerance",
                "category": "Nutrition",
                "interp": {
                  "label": "Likely lactose tolerant",
                  "magnitude": "good",
                  "note": "Persistent lactase expression in adulthood."
                },
                "note": "Upstream of LCT.",
                "source_url": "https://www.snpedia.com/index.php/Rs4988235"
              },
              "error": null
            }
        """.trimIndent()

        val result = DnaRepository.parseLookupResponse(json)
        assertTrue(result.found)
        assertNull(result.error)
        assertNotNull(result.variant)
        assertEquals("rs4988235", result.variant?.rsid)
        assertEquals("2", result.variant?.chrom)
        assertEquals(136608646L, result.variant?.pos)
        assertEquals("G", result.variant?.ref)
        assertEquals("A", result.variant?.alt)
        assertEquals(listOf("G", "A"), result.variant?.alleles)
        assertFalse(result.variant?.noCall ?: true)

        assertNotNull(result.annotation)
        assertEquals("Lactose Tolerance", result.annotation?.trait)
        assertEquals("Nutrition", result.annotation?.category)
        assertEquals("good", result.annotation?.interp?.magnitude)
        assertEquals("Likely lactose tolerant", result.annotation?.interp?.label)
    }

    @Test
    fun `deriveApoe accurately resolves all classic haplotype combinations`() {
        val e2e2 = deriveApoe(rs429358 = "TT", rs7412 = "TT")
        assertNotNull(e2e2)
        assertEquals("ε2/ε2", e2e2?.haplotype)
        assertEquals("neutral", e2e2?.magnitude)

        val e2e3 = deriveApoe(rs429358 = "TT", rs7412 = "CT")
        assertNotNull(e2e3)
        assertEquals("ε2/ε3", e2e3?.haplotype)
        assertEquals("good", e2e3?.magnitude)

        // Unordered heterozygous input ("TC") normalizes identically to "CT"
        val e2e3Reversed = deriveApoe(rs429358 = "T/T", rs7412 = "TC")
        assertEquals("ε2/ε3", e2e3Reversed?.haplotype)
        assertEquals("good", e2e3Reversed?.magnitude)

        val e3e3 = deriveApoe(rs429358 = "TT", rs7412 = "CC")
        assertNotNull(e3e3)
        assertEquals("ε3/ε3", e3e3?.haplotype)
        assertEquals("neutral", e3e3?.magnitude)

        val ambiguous = deriveApoe(rs429358 = "CT", rs7412 = "CT")
        assertNotNull(ambiguous)
        assertEquals("ε2/ε4 (or ε1/ε3)", ambiguous?.haplotype)
        assertEquals("watch", ambiguous?.magnitude)

        val e3e4 = deriveApoe(rs429358 = "CT", rs7412 = "CC")
        assertNotNull(e3e4)
        assertEquals("ε3/ε4", e3e4?.haplotype)
        assertEquals("watch", e3e4?.magnitude)

        val e4e4 = deriveApoe(rs429358 = "CC", rs7412 = "CC")
        assertNotNull(e4e4)
        assertEquals("ε4/ε4", e4e4?.haplotype)
        assertEquals("watch", e4e4?.magnitude)

        // Missing or uncalled genotypes return null
        assertNull(deriveApoe(rs429358 = null, rs7412 = "CC"))
        assertNull(deriveApoe(rs429358 = "TT", rs7412 = "--"))
        assertNull(deriveApoe(rs429358 = "GG", rs7412 = "CC"))
    }

    @Test
    fun `deriveMthfr resolves normal, single het, compound het, and homozygous C677T on both strands`() {
        // Coding (-) strand nomenclature (C677T: C->T, A1298C: A->C)
        val normalCoding = deriveMthfr(rs1801133 = "CC", rs1801131 = "AA")
        assertEquals(MthfrStatus.NORMAL, normalCoding?.status)
        assertEquals("neutral", normalCoding?.magnitude)
        assertEquals(0, normalCoding?.c677tCopies)
        assertEquals(0, normalCoding?.a1298cCopies)

        val singleHet677 = deriveMthfr(rs1801133 = "CT", rs1801131 = "AA")
        assertEquals(MthfrStatus.SINGLE_HETEROZYGOUS, singleHet677?.status)
        assertEquals("neutral", singleHet677?.magnitude)
        assertEquals(1, singleHet677?.c677tCopies)
        assertEquals(0, singleHet677?.a1298cCopies)

        val singleHet1298 = deriveMthfr(rs1801133 = "CC", rs1801131 = "AC")
        assertEquals(MthfrStatus.SINGLE_HETEROZYGOUS, singleHet1298?.status)
        assertEquals("neutral", singleHet1298?.magnitude)
        assertEquals(0, singleHet1298?.c677tCopies)
        assertEquals(1, singleHet1298?.a1298cCopies)

        val compoundCoding = deriveMthfr(rs1801133 = "TC", rs1801131 = "CA")
        assertEquals(MthfrStatus.COMPOUND_HETEROZYGOUS, compoundCoding?.status)
        assertEquals("watch", compoundCoding?.magnitude)
        assertTrue(compoundCoding?.label?.contains("C677T + A1298C") == true)

        val hom677Coding = deriveMthfr(rs1801133 = "TT", rs1801131 = "AA")
        assertEquals(MthfrStatus.HOMOZYGOUS_C677T, hom677Coding?.status)
        assertEquals("watch", hom677Coding?.magnitude)
        assertEquals(2, hom677Coding?.c677tCopies)

        val hom1298Coding = deriveMthfr(rs1801133 = "CC", rs1801131 = "CC")
        assertEquals(MthfrStatus.HOMOZYGOUS_A1298C, hom1298Coding?.status)
        assertEquals("neutral", hom1298Coding?.magnitude)

        // Genomic forward (+) strand VCF alleles (rs1801133: G->A, rs1801131: T->G)
        assertEquals(MthfrStatus.NORMAL, deriveMthfr("GG", "TT")?.status)
        assertEquals(MthfrStatus.SINGLE_HETEROZYGOUS, deriveMthfr("AG", "TT")?.status)
        assertEquals(MthfrStatus.SINGLE_HETEROZYGOUS, deriveMthfr("GG", "GT")?.status)
        val compoundPlus = deriveMthfr("GA", "TG")
        assertEquals(MthfrStatus.COMPOUND_HETEROZYGOUS, compoundPlus?.status)
        assertEquals("watch", compoundPlus?.magnitude)
        val hom677Plus = deriveMthfr("AA", "TT")
        assertEquals(MthfrStatus.HOMOZYGOUS_C677T, hom677Plus?.status)
        assertEquals("watch", hom677Plus?.magnitude)

        assertNull(deriveMthfr(null, "TT"))
        assertNull(deriveMthfr("GG", "./."))
    }

    @Test
    fun `deriveInsights computes category breakdown, watch and good filters, and compound synthesis`() {
        val report = DnaReport(
            file = "Synthetic.snp.vcf.gz",
            build = "GRCh37",
            traitsTotal = 7,
            traitsMissing = 2,
            traits = listOf(
                DnaTraitResult(
                    id = "apoe_429",
                    name = "APOE Cys112Arg",
                    category = "Neuro",
                    rsid = "rs429358",
                    found = true,
                    genotype = "CT",
                    interp = DnaGenoInterp("One ε4 allele", "watch", "Elevated LDL & cognitive sensitivity."),
                ),
                DnaTraitResult(
                    id = "apoe_7412",
                    name = "APOE Arg158Cys",
                    category = "Neuro",
                    rsid = "rs7412",
                    found = true,
                    genotype = "CC",
                    interp = DnaGenoInterp("Reference", "neutral"),
                ),
                DnaTraitResult(
                    id = "mthfr_677",
                    name = "MTHFR C677T",
                    category = "Nutrition",
                    rsid = "rs1801133",
                    found = true,
                    genotype = "AG",
                    interp = DnaGenoInterp("Heterozygous", "neutral"),
                ),
                DnaTraitResult(
                    id = "mthfr_1298",
                    name = "MTHFR A1298C",
                    category = "Nutrition",
                    rsid = "rs1801131",
                    found = true,
                    genotype = "GT",
                    interp = DnaGenoInterp("Heterozygous", "neutral"),
                ),
                DnaTraitResult(
                    id = "actn3",
                    name = "Sprint / Power Fiber (ACTN3)",
                    category = "Athletic",
                    rsid = "rs1815739",
                    found = true,
                    genotype = "CC",
                    interp = DnaGenoInterp("Power / fast-twitch expression", "good"),
                ),
                DnaTraitResult(
                    id = "uncalled_watch",
                    name = "No-Call Variant",
                    category = "Sleep",
                    rsid = "rs12345",
                    found = true,
                    noCall = true,
                    genotype = "--",
                    interp = DnaGenoInterp("Should be excluded", "watch"),
                ),
                DnaTraitResult(
                    id = "missing_good",
                    name = "Missing Variant",
                    category = "Athletic",
                    rsid = "rs54321",
                    found = false,
                    noCall = false,
                    genotype = null,
                    interp = DnaGenoInterp("Not on chip", "good"),
                ),
            ),
        )

        val insights = deriveInsights(report)

        assertEquals(7, insights.totalCount)
        assertEquals(5, insights.matchedCount)
        assertEquals(2, insights.missingCount)
        assertEquals(1, insights.goodCount)
        assertEquals(3, insights.neutralCount)
        assertEquals(1, insights.watchCount)

        // Only matched (found && !noCall) traits enter watch/good lists
        assertEquals(listOf("rs429358"), insights.watchHighlights.map { it.rsid })
        assertEquals(listOf("rs1815739"), insights.notableStrengths.map { it.rsid })

        // Compound synthesis wired automatically from report traits
        assertEquals("ε3/ε4", insights.apoe?.haplotype)
        assertEquals("watch", insights.apoe?.magnitude)
        assertEquals(MthfrStatus.COMPOUND_HETEROZYGOUS, insights.mthfr?.status)
        assertEquals("watch", insights.mthfr?.magnitude)

        // Category breakdowns
        val athletic = insights.categoryCounts["Athletic"]
        assertNotNull(athletic)
        assertEquals(2, athletic?.total)
        assertEquals(1, athletic?.matched)
        assertEquals(1, athletic?.good)
        assertEquals(0, athletic?.watch)

        val neuro = insights.categoryCounts["Neuro"]
        assertNotNull(neuro)
        assertEquals(2, neuro?.total)
        assertEquals(2, neuro?.matched)
        assertEquals(1, neuro?.watch)
        assertEquals(1, neuro?.neutral)

        val sleep = insights.categoryCounts["Sleep"]
        assertNotNull(sleep)
        assertEquals(1, sleep?.total)
        assertEquals(0, sleep?.matched)
    }

    @Test
    fun `isValidPgsId and normalizePgsId strictly enforce PGS plus 6 to 9 digits`() {
        assertTrue(isValidPgsId("PGS000018"))
        assertTrue(isValidPgsId("PGS000001"))
        assertTrue(isValidPgsId("  PGS999999  "))
        assertTrue(isValidPgsId("PGS0000189"))

        assertFalse(isValidPgsId("../bad"))
        assertFalse(isValidPgsId("PGS12"))
        assertFalse(isValidPgsId("PGS0000189012"))
        assertFalse(isValidPgsId("PGS00001A"))
        assertFalse(isValidPgsId("pgs000018"))
        assertFalse(isValidPgsId(""))
        assertFalse(isValidPgsId("   "))
        assertFalse(isValidPgsId("PGS000018;rm -rf /"))
        assertFalse(isValidPgsId("rs429358"))

        assertEquals("PGS000018", normalizePgsId("  pgs000018 "))
        assertNull(normalizePgsId("../bad"))
        assertNull(normalizePgsId("PGS12"))
    }

    @Test
    fun `buildReportUrl and buildLookupUrl encode query params and omit empty scores`() {
        assertEquals(
            "https://oura.pakbania.nyc/api/dna/report?file=My%20Genome.vcf.gz",
            DnaRepository.buildReportUrl("https://oura.pakbania.nyc/", "My Genome.vcf.gz", emptyList()),
        )
        assertEquals(
            "https://oura.pakbania.nyc/api/dna/report?file=Sample.vcf.gz&scores=builtin%3Aapoe%2Cpgs%3APGS000018",
            DnaRepository.buildReportUrl(
                "https://oura.pakbania.nyc",
                "Sample.vcf.gz",
                listOf("builtin:apoe", "pgs:PGS000018", "builtin:apoe", "  "),
            ),
        )
        assertEquals(
            "https://oura.pakbania.nyc/api/dna/lookup?file=Sample.vcf.gz&q=rs4988235",
            DnaRepository.buildLookupUrl("https://oura.pakbania.nyc/", "Sample.vcf.gz", "rs4988235"),
        )
    }

    @Test
    fun `DnaFetchPgsResponse decodes ok, file, and error responses cleanly`() {
        val ok = DnaRepository.parseFetchPgsResponse("""{"ok":true,"file":"PGS000018.txt.gz"}""")
        assertEquals(true, ok.ok)
        assertEquals("PGS000018.txt.gz", ok.file)
        assertNull(ok.error)

        val err = DnaRepository.parseFetchPgsResponse("""{"ok":false,"error":"PGS ID not found in catalog"}""")
        assertEquals(false, err.ok)
        assertEquals("PGS ID not found in catalog", err.error)
    }
}
