package md.thomas.openoura.dna

import md.thomas.openoura.cards.core.CardState
import java.util.Locale
import kotlin.math.abs

/**
 * Pure JVM analytics and clinical genetics synthesis engine for the DNA Lab.
 *
 * Computes all 11 structured panel cards from a single [DnaReport]:
 * 1. Genome Call Quality ([CoverageSummary])
 * 2. Category Balance Matrix ([CategoryMatrixModel])
 * 3. Pharmacogenomics Panel ([PgxPanelModel]) with CPIC star-allele synthesis
 * 4. Nutrigenomics & Methylation Panel ([NutrigenomicsPanelModel]) with MTHFR & HFE synthesis
 * 5. Athletic & Recovery Panel ([AthleticPanelModel])
 * 6. Sleep & Circadian Panel ([SleepPanelModel])
 * 7. Cardiometabolic & ApoE Panel ([CardioPanelModel])
 * 8. Neuro & Stress Response Panel ([NeuroPanelModel])
 * 9. Immune & Oxidative Panel ([ImmunePanelModel])
 * 10. Sensory & Physical Traits Panel ([SensoryTraitsPanelModel])
 * 11. Composite & PGS Score Gauges ([ScoresPanelModel])
 *
 * Strictly pure Kotlin/JVM (no Android or Compose imports). Never logs personal genotypes.
 */
object DnaPanelsEngine {

    val CANONICAL_CATEGORIES: List<String> = listOf(
        "sleep",
        "athletic",
        "nutrition",
        "cardio",
        "neuro",
        "pharma",
        "traits",
        "immune",
    )

    private val CANONICAL_SCORE_ORDER: List<String> = listOf(
        "sleep-chronotype-morning",
        "endurance-vs-power",
        "methylation-folate",
        "vitamin-d-pathway",
        "caffeine-sensitivity",
        "cardiometabolic-lipids",
        "t2d-illustrative",
        "oxidative-recovery",
    )

    // ── Shared pure models ────────────────────────────────────────────────────

    data class CategoryCoverageRow(
        val category: String,
        val displayName: String,
        val total: Int,
        val matched: Int,
        val noCall: Int,
        val missing: Int,
        val good: Int,
        val neutral: Int,
        val watch: Int,
        val callRate: Double,
    )

    data class CoverageSummary(
        val state: CardState,
        val fileName: String,
        val genomeBuild: String?,
        val totalTraits: Int,
        val matchedTraits: Int,
        val noCallTraits: Int,
        val missingTraits: Int,
        val callRatePct: Double,
        val goodCount: Int,
        val neutralCount: Int,
        val watchCount: Int,
        val categoryRows: List<CategoryCoverageRow>,
        val scoreCount: Int,
        val builtinScoreCount: Int,
        val pgsScoreCount: Int,
        val avgScoreCoveragePct: Double?,
        val totalScoreAmbiguous: Int,
        val totalScoreMismatched: Int,
        val allTraits: List<DnaTraitResult> = emptyList(),
        val allScores: List<ScoreGaugeItem> = emptyList(),
    )

    data class CategoryMatrixRow(
        val category: String,
        val displayName: String,
        val total: Int,
        val matched: Int,
        val good: Int,
        val neutral: Int,
        val watch: Int,
        val goodFrac: Float,
        val neutralFrac: Float,
        val watchFrac: Float,
    )

    data class CategoryMatrixModel(
        val state: CardState,
        val totalMatched: Int,
        val goodCount: Int,
        val neutralCount: Int,
        val watchCount: Int,
        val rows: List<CategoryMatrixRow>,
        val allTraits: List<DnaTraitResult> = emptyList(),
    )

    data class ScoreGaugeItem(
        val id: String,
        val name: String,
        val category: String,
        val source: String,
        val traitReported: String?,
        val weightType: String?,
        val genomeBuild: String?,
        val value: Double?,
        val isIllustrative: Boolean,
        val logScaled: Boolean,
        val gaugeFraction: Double?,
        val coverageFraction: Double,
        val matched: Int,
        val total: Int,
        val ambiguous: Int,
        val mismatched: Int,
        val bandLabel: String?,
        val magnitude: String,
        val note: String?,
        val contributors: List<DnaContributor>,
    )

    data class ScoresPanelModel(
        val state: CardState,
        val illustrativeScores: List<ScoreGaugeItem>,
        val pgsCatalogScores: List<ScoreGaugeItem>,
        val avgCoveragePct: Double?,
    ) {
        val allScores: List<ScoreGaugeItem> get() = illustrativeScores + pgsCatalogScores
    }

    data class PanelSubgroup(
        val title: String,
        val traits: List<DnaTraitResult>,
        val matchedCount: Int,
        val totalCount: Int,
        val watchCount: Int,
        val goodCount: Int,
    )

    // ── Pharmacogenomics models ───────────────────────────────────────────────

    data class PgxGeneRow(
        val gene: String,
        val drugClass: String,
        val phenotype: String,
        val diplotype: String?,
        val magnitude: String,
        val detail: String,
        val variants: List<DnaTraitResult>,
        val matchedCount: Int,
        val totalCount: Int,
    )

    data class PgxPanelModel(
        val state: CardState,
        val matchedTraits: Int,
        val totalTraits: Int,
        val genes: List<PgxGeneRow>,
        val watchGeneCount: Int,
        val neutralGeneCount: Int,
        val goodGeneCount: Int,
        val warfarinCombinedNote: String?,
    )

    // ── Nutrigenomics models ──────────────────────────────────────────────────

    enum class HfeStatus {
        NORMAL,
        H63D_CARRIER,
        C282Y_CARRIER,
        HOMOZYGOUS_H63D,
        COMPOUND_HETEROZYGOUS,
        HOMOZYGOUS_C282Y,
    }

    data class HfeSynthesis(
        val status: HfeStatus,
        val label: String,
        val magnitude: String,
        val summary: String,
        val c282yGenotype: String?,
        val h63dGenotype: String?,
        val c282yCopies: Int,
        val h63dCopies: Int,
    )

    data class NutrigenomicsPanelModel(
        val state: CardState,
        val matchedTraits: Int,
        val totalTraits: Int,
        val watchCount: Int,
        val goodCount: Int,
        val mthfr: MthfrSynthesis?,
        val hfe: HfeSynthesis?,
        val methylationScore: ScoreGaugeItem?,
        val vitaminDScore: ScoreGaugeItem?,
        val caffeineScore: ScoreGaugeItem?,
        val subgroups: List<PanelSubgroup>,
        val allPanelTraits: List<DnaTraitResult> = emptyList(),
    )

    // ── Athletic models ───────────────────────────────────────────────────────

    data class AthleticPanelModel(
        val state: CardState,
        val matchedTraits: Int,
        val totalTraits: Int,
        val watchCount: Int,
        val goodCount: Int,
        val enduranceScore: ScoreGaugeItem?,
        val spectrumPosition: Double?,
        val spectrumLabel: String,
        val tendonWatchCount: Int,
        val subgroups: List<PanelSubgroup>,
        val allPanelTraits: List<DnaTraitResult> = emptyList(),
    )

    // ── Sleep models ──────────────────────────────────────────────────────────

    data class SleepPanelModel(
        val state: CardState,
        val matchedTraits: Int,
        val totalTraits: Int,
        val watchCount: Int,
        val goodCount: Int,
        val chronotypeScore: ScoreGaugeItem?,
        val chronotypePosition: Double?,
        val chronotypeLabel: String,
        val subgroups: List<PanelSubgroup>,
        val allPanelTraits: List<DnaTraitResult> = emptyList(),
    )

    // ── Cardiometabolic models ────────────────────────────────────────────────

    data class CardioPanelModel(
        val state: CardState,
        val matchedTraits: Int,
        val totalTraits: Int,
        val watchCount: Int,
        val goodCount: Int,
        val apoe: ApoeSynthesis?,
        val lipidsScore: ScoreGaugeItem?,
        val t2dScore: ScoreGaugeItem?,
        val clottingWatchCount: Int,
        val subgroups: List<PanelSubgroup>,
        val allPanelTraits: List<DnaTraitResult> = emptyList(),
    )

    // ── Neuro models ──────────────────────────────────────────────────────────

    enum class ComtStyle {
        WARRIOR,
        BALANCED,
        WORRIER,
    }

    data class ComtSynthesis(
        val style: ComtStyle,
        val label: String,
        val genotype: String,
        val position: Float,
        val summary: String,
    )

    data class NeuroPanelModel(
        val state: CardState,
        val matchedTraits: Int,
        val totalTraits: Int,
        val watchCount: Int,
        val goodCount: Int,
        val comt: ComtSynthesis?,
        val subgroups: List<PanelSubgroup>,
        val allPanelTraits: List<DnaTraitResult> = emptyList(),
    )

    // ── Immune & Oxidative models ─────────────────────────────────────────────

    data class ImmunePanelModel(
        val state: CardState,
        val matchedTraits: Int,
        val totalTraits: Int,
        val watchCount: Int,
        val goodCount: Int,
        val oxidativeScore: ScoreGaugeItem?,
        val subgroups: List<PanelSubgroup>,
        val allPanelTraits: List<DnaTraitResult> = emptyList(),
    )

    // ── Sensory & Physical Traits models ──────────────────────────────────────

    data class BitterTasteSynthesis(
        val label: String,
        val tasterAlleles: Int,
        val maxAlleles: Int,
        val genotypeDetail: String,
        val summary: String,
    )

    data class Mc1rSynthesis(
        val label: String,
        val rVariantCopies: Int,
        val magnitude: String,
        val genotypeDetail: String,
        val summary: String,
    )

    data class SensoryTraitsPanelModel(
        val state: CardState,
        val matchedTraits: Int,
        val totalTraits: Int,
        val watchCount: Int,
        val goodCount: Int,
        val bitterTaste: BitterTasteSynthesis?,
        val mc1r: Mc1rSynthesis?,
        val subgroups: List<PanelSubgroup>,
        val allPanelTraits: List<DnaTraitResult> = emptyList(),
    )

    // ── Aggregate bundle for a single report pass ─────────────────────────────

    data class DnaSuiteSnapshot(
        val insights: DnaInsights,
        val coverage: CoverageSummary,
        val categoryMatrix: CategoryMatrixModel,
        val pgx: PgxPanelModel,
        val nutrigenomics: NutrigenomicsPanelModel,
        val athletic: AthleticPanelModel,
        val sleep: SleepPanelModel,
        val cardio: CardioPanelModel,
        val neuro: NeuroPanelModel,
        val immune: ImmunePanelModel,
        val sensory: SensoryTraitsPanelModel,
        val scores: ScoresPanelModel,
    )

    fun buildSuite(report: DnaReport): DnaSuiteSnapshot {
        val insights = DnaRepository.deriveInsights(report)
        val scores = computeScoresPanel(report)
        return DnaSuiteSnapshot(
            insights = insights,
            coverage = computeCoverageSummary(report, scores),
            categoryMatrix = computeCategoryMatrix(report, insights),
            pgx = computePgxPanel(report),
            nutrigenomics = computeNutrigenomicsPanel(report, insights, scores),
            athletic = computeAthleticPanel(report, scores),
            sleep = computeSleepPanel(report, scores),
            cardio = computeCardioPanel(report, insights, scores),
            neuro = computeNeuroPanel(report),
            immune = computeImmunePanel(report, scores),
            sensory = computeSensoryTraitsPanel(report),
            scores = scores,
        )
    }

    // ── Card 1: Genome Call Quality ───────────────────────────────────────────

    fun computeCoverageSummary(
        report: DnaReport,
        scoresPanel: ScoresPanelModel = computeScoresPanel(report),
    ): CoverageSummary {
        val hasList = report.traits.isNotEmpty()
        val totalTraits = if (hasList) report.traits.size else report.traitsTotal.coerceAtLeast(0)
        val matchedTraits = report.traits.count { isMatched(it) }
        val noCallTraits = report.traits.count { it.found && it.noCall }
        val missingTraits = if (hasList) {
            report.traits.count { !it.found }
        } else {
            report.traitsMissing.coerceAtLeast(0)
        }

        var goodCount = 0
        var neutralCount = 0
        var watchCount = 0
        for (t in report.traits) {
            if (!isMatched(t)) continue
            when (DnaRepository.normalizeMagnitude(t.interp?.magnitude)) {
                "good" -> goodCount++
                "watch" -> watchCount++
                else -> neutralCount++
            }
        }

        val grouped = report.traits.groupBy { normalizeCategoryKey(it.category) }
        val orderedKeys = sortCategories(grouped.keys)
        val rows = orderedKeys.map { catKey ->
            val items = grouped.getValue(catKey)
            val m = items.count { isMatched(it) }
            val nc = items.count { it.found && it.noCall }
            val miss = items.count { !it.found }
            val g = items.count { isMatched(it) && DnaRepository.normalizeMagnitude(it.interp?.magnitude) == "good" }
            val w = items.count { isMatched(it) && DnaRepository.normalizeMagnitude(it.interp?.magnitude) == "watch" }
            val n = m - g - w
            CategoryCoverageRow(
                category = catKey,
                displayName = displayCategoryName(catKey),
                total = items.size,
                matched = m,
                noCall = nc,
                missing = miss,
                good = g,
                neutral = n,
                watch = w,
                callRate = if (items.isNotEmpty()) m.toDouble() / items.size.toDouble() else 0.0,
            )
        }

        val callRatePct = if (totalTraits > 0) {
            (matchedTraits.toDouble() / totalTraits.toDouble() * 100.0).coerceIn(0.0, 100.0)
        } else {
            0.0
        }

        return CoverageSummary(
            state = CardState.gate("catalog traits", totalTraits, 1),
            fileName = report.file.ifBlank { "Unnamed genome" },
            genomeBuild = report.build?.trim()?.takeIf { it.isNotEmpty() },
            totalTraits = totalTraits,
            matchedTraits = matchedTraits,
            noCallTraits = noCallTraits,
            missingTraits = missingTraits,
            callRatePct = callRatePct,
            goodCount = goodCount,
            neutralCount = neutralCount,
            watchCount = watchCount,
            categoryRows = rows,
            scoreCount = report.scores.size,
            builtinScoreCount = scoresPanel.illustrativeScores.size,
            pgsScoreCount = scoresPanel.pgsCatalogScores.size,
            avgScoreCoveragePct = scoresPanel.avgCoveragePct,
            totalScoreAmbiguous = report.scores.sumOf { it.ambiguous.coerceAtLeast(0) },
            totalScoreMismatched = report.scores.sumOf { it.mismatched.coerceAtLeast(0) },
            allTraits = report.traits,
            allScores = scoresPanel.allScores,
        )
    }

    // ── Card 2: Category Balance Matrix ───────────────────────────────────────

    fun computeCategoryMatrix(
        report: DnaReport,
        insights: DnaInsights = DnaRepository.deriveInsights(report),
    ): CategoryMatrixModel {
        val rows = insights.categoryCounts.values.map { cb ->
            val denom = cb.matched.coerceAtLeast(1).toFloat()
            val gFrac = if (cb.matched > 0) cb.good / denom else 0f
            val nFrac = if (cb.matched > 0) cb.neutral / denom else 0f
            val wFrac = if (cb.matched > 0) cb.watch / denom else 0f
            CategoryMatrixRow(
                category = cb.category,
                displayName = displayCategoryName(cb.category),
                total = cb.total,
                matched = cb.matched,
                good = cb.good,
                neutral = cb.neutral,
                watch = cb.watch,
                goodFrac = gFrac,
                neutralFrac = nFrac,
                watchFrac = wFrac,
            )
        }
        return CategoryMatrixModel(
            state = CardState.gate("matched traits", insights.matchedCount, 1),
            totalMatched = insights.matchedCount,
            goodCount = insights.goodCount,
            neutralCount = insights.neutralCount,
            watchCount = insights.watchCount,
            rows = rows,
            allTraits = report.traits,
        )
    }

    // ── Card 3: Pharmacogenomics (PGx) Panel ──────────────────────────────────

    fun computePgxPanel(report: DnaReport): PgxPanelModel {
        val pharmaTraits = report.traits.filter { normalizeCategoryKey(it.category) == "pharma" }
        val byRsid = indexByRsid(pharmaTraits)
        val matchedTraits = pharmaTraits.count { isMatched(it) }
        val consumedRsids = HashSet<String>()
        val genes = ArrayList<PgxGeneRow>()

        // 1. CYP2C19 (*2 rs4244285 + *17 rs12248560)
        val cyp2c19Vars = listOfNotNull(byRsid["rs4244285"], byRsid["rs12248560"])
        if (cyp2c19Vars.isNotEmpty()) {
            cyp2c19Vars.forEach { consumedRsids.add(it.rsid.trim().lowercase(Locale.US)) }
            genes.add(synthesizeCyp2c19(byRsid["rs4244285"], byRsid["rs12248560"], cyp2c19Vars))
        }

        // 2. CYP2C9 (*2 rs1799853 + *3 rs1057910)
        val cyp2c9Vars = listOfNotNull(byRsid["rs1799853"], byRsid["rs1057910"])
        if (cyp2c9Vars.isNotEmpty()) {
            cyp2c9Vars.forEach { consumedRsids.add(it.rsid.trim().lowercase(Locale.US)) }
            genes.add(synthesizeCyp2c9(byRsid["rs1799853"], byRsid["rs1057910"], cyp2c9Vars))
        }

        // 3. NAT2 (*5 rs1801280 + *6 rs1799930)
        val nat2Vars = listOfNotNull(byRsid["rs1801280"], byRsid["rs1799930"])
        if (nat2Vars.isNotEmpty()) {
            nat2Vars.forEach { consumedRsids.add(it.rsid.trim().lowercase(Locale.US)) }
            genes.add(synthesizeNat2(byRsid["rs1801280"], byRsid["rs1799930"], nat2Vars))
        }

        // 4. Known single-locus PGx pathways
        val singlePathways = listOf(
            Triple("rs3918290", "DPYD", "Fluoropyrimidines (5-FU, capecitabine)"),
            Triple("rs1142345", "TPMT", "Thiopurines (azathioprine, 6-MP)"),
            Triple("rs9923231", "VKORC1", "Warfarin target sensitivity"),
            Triple("rs4149056", "SLCO1B1", "Statins (simvastatin hepatic uptake)"),
            Triple("rs887829", "UGT1A1", "Bilirubin, irinotecan, atazanavir"),
            Triple("rs776746", "CYP3A5", "Tacrolimus clearance"),
            Triple("rs1799971", "OPRM1", "Opioid receptor signaling"),
            Triple("rs1045642", "ABCB1", "P-glycoprotein drug efflux"),
        )
        for ((rsid, geneName, drugClass) in singlePathways) {
            val t = byRsid[rsid] ?: continue
            consumedRsids.add(rsid)
            genes.add(singlePgxGeneRow(geneName, drugClass, t))
        }

        // 5. Any custom pharmacogenetic markers added to a user catalog (e.g., CYP2D6)
        val remaining = pharmaTraits.filter { it.rsid.trim().lowercase(Locale.US) !in consumedRsids }
        for (extra in remaining) {
            val inferredGene = extractGeneFromName(extra.name) ?: extra.rsid.ifBlank { extra.id }
            genes.add(singlePgxGeneRow(inferredGene, extra.name.ifBlank { "Pharmacogene" }, extra))
        }

        val sortedGenes = genes.sortedWith(
            compareBy<PgxGeneRow>(
                { if (it.matchedCount > 0) 0 else 1 },
                { magnitudeRank(it.magnitude) },
                { it.gene.lowercase(Locale.US) },
            )
        )

        val matchedGenes = sortedGenes.filter { it.matchedCount > 0 }
        val watchGeneCount = matchedGenes.count { it.magnitude == "watch" }
        val goodGeneCount = matchedGenes.count { it.magnitude == "good" }
        val neutralGeneCount = matchedGenes.size - watchGeneCount - goodGeneCount

        val cyp2c9Row = genes.firstOrNull { it.gene == "CYP2C9" && it.matchedCount > 0 }
        val vkorc1Row = genes.firstOrNull { it.gene == "VKORC1" && it.matchedCount > 0 }
        val warfarinNote = if (
            cyp2c9Row != null && vkorc1Row != null &&
            (cyp2c9Row.magnitude == "watch" || vkorc1Row.magnitude == "watch")
        ) {
            "Both CYP2C9 and VKORC1 influence warfarin response together under CPIC guidelines; share clinical lab confirmation with a prescriber if anticoagulation is ever considered."
        } else {
            null
        }

        return PgxPanelModel(
            state = CardState.gate("pharmacogenetic variants", matchedTraits, 1),
            matchedTraits = matchedTraits,
            totalTraits = pharmaTraits.size,
            genes = sortedGenes,
            watchGeneCount = watchGeneCount,
            neutralGeneCount = neutralGeneCount,
            goodGeneCount = goodGeneCount,
            warfarinCombinedNote = warfarinNote,
        )
    }

    private fun synthesizeCyp2c19(
        star2Trait: DnaTraitResult?,
        star17Trait: DnaTraitResult?,
        variants: List<DnaTraitResult>,
    ): PgxGeneRow {
        val g2 = star2Trait?.takeIf { isMatched(it) }?.genotype?.let(::normalizeDiploidAlleles)
        val g17 = star17Trait?.takeIf { isMatched(it) }?.genotype?.let(::normalizeDiploidAlleles)
        val matched = variants.count { isMatched(it) }
        val star2 = g2?.takeIf { it.all { c -> c == 'A' || c == 'G' } }?.count { it == 'A' }
        val star17 = g17?.takeIf { it.all { c -> c == 'C' || c == 'T' } }?.count { it == 'T' }

        if (star2 == null && star17 == null) {
            return PgxGeneRow(
                gene = "CYP2C19",
                drugClass = "Clopidogrel, PPIs, SSRIs",
                phenotype = "Not called",
                diplotype = null,
                magnitude = "neutral",
                detail = "Neither *2 (rs4244285) nor *17 (rs12248560) was called on this genome.",
                variants = variants,
                matchedCount = matched,
                totalCount = variants.size,
            )
        }

        val c2 = star2 ?: 0
        val c17 = star17 ?: 0
        val partialSuffix = when {
            star2 == null -> " (*2 uncalled)"
            star17 == null -> " (*17 uncalled)"
            else -> ""
        }

        val (diplotype, phenotype, mag, detail) = when {
            c2 + c17 > 2 -> Quad(
                "Unphased complex",
                "Indeterminate (review clinically)",
                "watch",
                "Unphased alleles across *2 and *17 cannot be assigned cleanly without clinical phasing.",
            )
            c2 == 2 -> Quad(
                "*2/*2",
                "Poor metabolizer",
                "watch",
                "Two reduced activity *2 alleles weaken clopidogrel activation and slow PPI and SSRI clearance.",
            )
            c2 == 1 && c17 == 1 -> Quad(
                "*2/*17 (unphased)",
                "Intermediate metabolizer (provisional)",
                "watch",
                "CPIC treats *2/*17 as a provisional intermediate metabolizer; clopidogrel activation may be lower.",
            )
            c2 == 1 -> Quad(
                "*1/*2$partialSuffix",
                "Intermediate metabolizer",
                "watch",
                "One reduced activity *2 allele lowers CYP2C19 activity for clopidogrel and several PPIs and SSRIs.",
            )
            c17 == 2 -> Quad(
                "*17/*17$partialSuffix",
                "Ultrarapid metabolizer",
                "watch",
                "Two higher activity *17 alleles speed up clearance of PPIs, escitalopram, and voriconazole.",
            )
            c17 == 1 -> Quad(
                "*1/*17$partialSuffix",
                "Rapid metabolizer",
                "neutral",
                "One higher activity *17 allele modestly speeds up clearance of CYP2C19 medications.",
            )
            else -> Quad(
                "*1/*1$partialSuffix",
                "Normal metabolizer (tested sites)",
                if (partialSuffix.isEmpty()) "good" else "neutral",
                "No *2 or *17 variants found at tested sites; rarer alleles such as *3 are not tested here.",
            )
        }

        return PgxGeneRow(
            gene = "CYP2C19",
            drugClass = "Clopidogrel, PPIs, SSRIs",
            phenotype = phenotype,
            diplotype = diplotype,
            magnitude = mag,
            detail = detail,
            variants = variants,
            matchedCount = matched,
            totalCount = variants.size,
        )
    }

    private fun synthesizeCyp2c9(
        star2Trait: DnaTraitResult?,
        star3Trait: DnaTraitResult?,
        variants: List<DnaTraitResult>,
    ): PgxGeneRow {
        val g2 = star2Trait?.takeIf { isMatched(it) }?.genotype?.let(::normalizeDiploidAlleles)
        val g3 = star3Trait?.takeIf { isMatched(it) }?.genotype?.let(::normalizeDiploidAlleles)
        val matched = variants.count { isMatched(it) }
        val star2 = g2?.takeIf { it.all { c -> c == 'C' || c == 'T' } }?.count { it == 'T' }
        val star3 = g3?.takeIf { it.all { c -> c == 'A' || c == 'C' } }?.count { it == 'C' }

        if (star2 == null && star3 == null) {
            return PgxGeneRow(
                gene = "CYP2C9",
                drugClass = "Warfarin, NSAIDs, phenytoin",
                phenotype = "Not called",
                diplotype = null,
                magnitude = "neutral",
                detail = "Neither *2 (rs1799853) nor *3 (rs1057910) was called on this genome.",
                variants = variants,
                matchedCount = matched,
                totalCount = variants.size,
            )
        }

        val c2 = star2 ?: 0
        val c3 = star3 ?: 0
        val partialSuffix = when {
            star2 == null -> " (*2 uncalled)"
            star3 == null -> " (*3 uncalled)"
            else -> ""
        }

        val (diplotype, phenotype, mag, detail) = when {
            c2 + c3 > 2 -> Quad(
                "Unphased complex",
                "Indeterminate (review clinically)",
                "watch",
                "Unphased CYP2C9 calls exceed two variant alleles; clinical confirmation is needed.",
            )
            c3 == 2 -> Quad(
                "*3/*3 (AS 0.0)",
                "Poor metabolizer",
                "watch",
                "Very low CYP2C9 activity slows S-warfarin, phenytoin, and NSAID clearance.",
            )
            c2 == 1 && c3 == 1 -> Quad(
                "*2/*3 (AS 0.5)",
                "Poor metabolizer",
                "watch",
                "Combined reduced and inactive *2/*3 alleles strongly slow CYP2C9 medication clearance.",
            )
            c3 == 1 -> Quad(
                "*1/*3 (AS 1.0)$partialSuffix",
                "Intermediate metabolizer",
                "watch",
                "One *3 allele lowers CYP2C9 clearance of warfarin and several NSAIDs.",
            )
            c2 == 2 -> Quad(
                "*2/*2 (AS 1.0)$partialSuffix",
                "Intermediate metabolizer",
                "watch",
                "Two reduced activity *2 alleles slow warfarin and NSAID clearance.",
            )
            c2 == 1 -> Quad(
                "*1/*2 (AS 1.5)$partialSuffix",
                "Intermediate metabolizer",
                "watch",
                "One *2 allele moderately lowers CYP2C9 clearance.",
            )
            else -> Quad(
                "*1/*1 (AS 2.0)$partialSuffix",
                "Normal metabolizer (tested sites)",
                if (partialSuffix.isEmpty()) "good" else "neutral",
                "No *2 or *3 variants found at tested sites.",
            )
        }

        return PgxGeneRow(
            gene = "CYP2C9",
            drugClass = "Warfarin, NSAIDs, phenytoin",
            phenotype = phenotype,
            diplotype = diplotype,
            magnitude = mag,
            detail = detail,
            variants = variants,
            matchedCount = matched,
            totalCount = variants.size,
        )
    }

    private fun synthesizeNat2(
        star5Trait: DnaTraitResult?,
        star6Trait: DnaTraitResult?,
        variants: List<DnaTraitResult>,
    ): PgxGeneRow {
        val g5 = star5Trait?.takeIf { isMatched(it) }?.genotype?.let(::normalizeDiploidAlleles)
        val g6 = star6Trait?.takeIf { isMatched(it) }?.genotype?.let(::normalizeDiploidAlleles)
        val matched = variants.count { isMatched(it) }
        val s5 = g5?.takeIf { it.all { c -> c == 'C' || c == 'T' } }?.count { it == 'C' }
        val s6 = g6?.takeIf { it.all { c -> c == 'A' || c == 'G' } }?.count { it == 'A' }

        if (s5 == null && s6 == null) {
            return PgxGeneRow(
                gene = "NAT2",
                drugClass = "Isoniazid, hydralazine, sulfonamides",
                phenotype = "Not called",
                diplotype = null,
                magnitude = "neutral",
                detail = "Neither *5 (rs1801280) nor *6 (rs1799930) was called on this genome.",
                variants = variants,
                matchedCount = matched,
                totalCount = variants.size,
            )
        }

        val c5 = s5 ?: 0
        val c6 = s6 ?: 0
        val totalSlow = c5 + c6
        val partialSuffix = when {
            s5 == null -> " (*5 uncalled)"
            s6 == null -> " (*6 uncalled)"
            else -> ""
        }

        val (diplotype, phenotype, mag, detail) = when {
            totalSlow >= 2 -> {
                val dip = when {
                    c5 >= 2 && c6 == 0 -> "*5/*5"
                    c6 >= 2 && c5 == 0 -> "*6/*6"
                    else -> "*5/*6 (unphased)"
                }
                Quad(
                    dip,
                    "Slow acetylator",
                    "watch",
                    "Two slow acetylator alleles slow clearance of isoniazid, hydralazine, and sulfonamides.",
                )
            }
            totalSlow == 1 -> {
                val dip = if (c5 == 1) "*4/*5$partialSuffix" else "*4/*6$partialSuffix"
                Quad(
                    dip,
                    "Intermediate acetylator",
                    "neutral",
                    "One slow acetylator allele at *5 or *6, giving an intermediate acetylation rate.",
                )
            }
            else -> Quad(
                "*4/*4$partialSuffix",
                "Rapid acetylator (tested sites)",
                if (partialSuffix.isEmpty()) "good" else "neutral",
                "No *5 or *6 slow acetylator alleles found at tested sites.",
            )
        }

        return PgxGeneRow(
            gene = "NAT2",
            drugClass = "Isoniazid, hydralazine, sulfonamides",
            phenotype = phenotype,
            diplotype = diplotype,
            magnitude = mag,
            detail = detail,
            variants = variants,
            matchedCount = matched,
            totalCount = variants.size,
        )
    }

    private fun singlePgxGeneRow(gene: String, drugClass: String, trait: DnaTraitResult): PgxGeneRow {
        val matched = isMatched(trait)
        val mag = if (matched) DnaRepository.normalizeMagnitude(trait.interp?.magnitude) else "neutral"
        val phenotype = if (matched) {
            trait.interp?.label?.takeIf { it.isNotBlank() } ?: "Called"
        } else if (trait.noCall) {
            "No call"
        } else {
            "Not on chip"
        }
        val detail = if (matched) {
            trait.interp?.note?.takeIf { it.isNotBlank() }
                ?: trait.note?.takeIf { it.isNotBlank() }
                ?: "Discuss pharmacogenetic variants with a clinician or pharmacist."
        } else {
            "Variant ${trait.rsid} was not called on this array."
        }
        return PgxGeneRow(
            gene = gene,
            drugClass = drugClass,
            phenotype = phenotype,
            diplotype = trait.takeIf { matched }?.genotype,
            magnitude = mag,
            detail = detail,
            variants = listOf(trait),
            matchedCount = if (matched) 1 else 0,
            totalCount = 1,
        )
    }

    // ── Card 4: Nutrigenomics & Methylation Panel ─────────────────────────────

    fun deriveHfe(rs1800562: String?, rs1799945: String?): HfeSynthesis? {
        val g282 = normalizeDiploidAlleles(rs1800562)?.takeIf { it.all { c -> c == 'A' || c == 'G' } }
        val g63 = normalizeDiploidAlleles(rs1799945)?.takeIf { it.all { c -> c == 'C' || c == 'G' } }
        if (g282 == null && g63 == null) return null

        val c282y = g282?.count { it == 'A' } ?: 0
        val h63d = g63?.count { it == 'G' } ?: 0
        val partialNote = when {
            g282 == null -> " C282Y (rs1800562) was not called."
            g63 == null -> " H63D (rs1799945) was not called."
            else -> ""
        }

        return when {
            c282y == 2 -> HfeSynthesis(
                status = HfeStatus.HOMOZYGOUS_C282Y,
                label = "Homozygous C282Y",
                magnitude = "watch",
                summary = "Two C282Y copies carry the main genetic link to hereditary iron overload (hemochromatosis). Confirm with ferritin and transferrin saturation blood tests.$partialNote",
                c282yGenotype = g282,
                h63dGenotype = g63,
                c282yCopies = c282y,
                h63dCopies = h63d,
            )
            c282y == 1 && h63d >= 1 -> HfeSynthesis(
                status = HfeStatus.COMPOUND_HETEROZYGOUS,
                label = "Compound heterozygous (C282Y + H63D)",
                magnitude = "watch",
                summary = "One copy each of C282Y and H63D moderately raises iron absorption. Check ferritin blood tests before taking iron supplements.",
                c282yGenotype = g282,
                h63dGenotype = g63,
                c282yCopies = c282y,
                h63dCopies = h63d,
            )
            h63d == 2 -> HfeSynthesis(
                status = HfeStatus.HOMOZYGOUS_H63D,
                label = "Homozygous H63D",
                magnitude = "watch",
                summary = "Two H63D copies modestly raise iron saturation, though overload rarely happens from this alone.$partialNote",
                c282yGenotype = g282,
                h63dGenotype = g63,
                c282yCopies = c282y,
                h63dCopies = h63d,
            )
            c282y == 1 -> HfeSynthesis(
                status = HfeStatus.C282Y_CARRIER,
                label = "C282Y carrier",
                magnitude = "neutral",
                summary = "One C282Y copy without H63D rarely causes iron overload on its own.$partialNote",
                c282yGenotype = g282,
                h63dGenotype = g63,
                c282yCopies = c282y,
                h63dCopies = h63d,
            )
            h63d == 1 -> HfeSynthesis(
                status = HfeStatus.H63D_CARRIER,
                label = "H63D carrier",
                magnitude = "neutral",
                summary = "One H63D copy has little standalone effect on iron stores.$partialNote",
                c282yGenotype = g282,
                h63dGenotype = g63,
                c282yCopies = c282y,
                h63dCopies = h63d,
            )
            else -> HfeSynthesis(
                status = HfeStatus.NORMAL,
                label = "No C282Y or H63D variant",
                magnitude = if (partialNote.isEmpty()) "good" else "neutral",
                summary = "Typical HFE iron regulation at tested sites.$partialNote",
                c282yGenotype = g282,
                h63dGenotype = g63,
                c282yCopies = 0,
                h63dCopies = 0,
            )
        }
    }

    fun computeNutrigenomicsPanel(
        report: DnaReport,
        insights: DnaInsights = DnaRepository.deriveInsights(report),
        scoresPanel: ScoresPanelModel = computeScoresPanel(report),
    ): NutrigenomicsPanelModel {
        // Sensory taste/smell SNPs belong to Sensory & Physical Traits; TCF7L2 & FTO belong to Cardiometabolic.
        val delegatedRsids = setOf("rs713598", "rs1726866", "rs72921001", "rs7903146", "rs9939609")
        val nutriTraits = report.traits.filter {
            normalizeCategoryKey(it.category) == "nutrition" &&
                it.rsid.trim().lowercase(Locale.US) !in delegatedRsids
        }
        val byRsid = indexByRsid(nutriTraits)

        val hfe = deriveHfe(
            byRsid["rs1800562"]?.takeIf { isMatched(it) }?.genotype,
            byRsid["rs1799945"]?.takeIf { isMatched(it) }?.genotype,
        )

        val synthesizedRsids = HashSet<String>()
        if (insights.mthfr != null) {
            synthesizedRsids.add("rs1801133")
            synthesizedRsids.add("rs1801131")
        }
        if (hfe != null) {
            if (hfe.c282yGenotype != null) synthesizedRsids.add("rs1800562")
            if (hfe.h63dGenotype != null) synthesizedRsids.add("rs1799945")
        }
        val tableTraits = nutriTraits.filter { it.rsid.trim().lowercase(Locale.US) !in synthesizedRsids }

        val subgroups = buildSubgroups(
            traits = tableTraits,
            specs = listOf(
                "Folate & Methylation" to listOf("rs1801133", "rs1801131", "rs1801394", "rs602662", "rs7946"),
                "Vitamin D & Vitamin A" to listOf("rs2282679", "rs7041", "rs2228570", "rs1544410", "rs7501331", "rs12934922"),
                "Caffeine & Alcohol" to listOf("rs762551", "rs671", "rs1229984"),
                "Iron & Nutrient Absorption" to listOf("rs1800562", "rs1799945", "rs855791", "rs4988235", "rs174547"),
                "Macronutrients & Satiety" to listOf("rs5082", "rs17782313", "rs5400"),
            ),
            overflowTitle = "Other Nutrition Markers",
        )

        val matchedTraits = nutriTraits.count { isMatched(it) }
        val watchCount = nutriTraits.count { isMatched(it) && DnaRepository.normalizeMagnitude(it.interp?.magnitude) == "watch" }
        val goodCount = nutriTraits.count { isMatched(it) && DnaRepository.normalizeMagnitude(it.interp?.magnitude) == "good" }

        return NutrigenomicsPanelModel(
            state = CardState.gate("nutrigenomic variants", matchedTraits, 1),
            matchedTraits = matchedTraits,
            totalTraits = nutriTraits.size,
            watchCount = watchCount,
            goodCount = goodCount,
            mthfr = insights.mthfr,
            hfe = hfe,
            methylationScore = findScore(scoresPanel, "methylation-folate"),
            vitaminDScore = findScore(scoresPanel, "vitamin-d-pathway"),
            caffeineScore = findScore(scoresPanel, "caffeine-sensitivity"),
            subgroups = subgroups,
            allPanelTraits = nutriTraits,
        )
    }

    // ── Card 5: Athletic & Recovery Panel ─────────────────────────────────────

    fun computeAthleticPanel(
        report: DnaReport,
        scoresPanel: ScoresPanelModel = computeScoresPanel(report),
    ): AthleticPanelModel {
        val athleticTraits = report.traits.filter { normalizeCategoryKey(it.category) == "athletic" }
        val byRsid = indexByRsid(athleticTraits)
        val enduranceScore = findScore(scoresPanel, "endurance-vs-power")

        val subgroups = buildSubgroups(
            traits = athleticTraits,
            specs = listOf(
                "Power & Muscle Fibers" to listOf("rs1815739", "rs4343", "rs17602729"),
                "Aerobic & Oxygen Delivery" to listOf(
                    "rs8192678",
                    "rs4253778",
                    "rs2010963",
                    "rs7181866",
                    "rs1049434",
                    "rs1799983",
                    "rs1042713",
                    "rs1042714",
                ),
                "Tendon & Recovery" to listOf("rs12722", "rs1800012", "rs1800795"),
            ),
            overflowTitle = "Other Athletic Markers",
        )

        val spectrumPosition = enduranceScore?.gaugeFraction ?: deriveAthleticFallbackSpectrum(byRsid)
        val spectrumLabel = enduranceScore?.bandLabel?.takeIf { it.isNotBlank() }
            ?: when {
                spectrumPosition == null -> "Undetermined"
                spectrumPosition < 0.36 -> "Power / sprint leaning"
                spectrumPosition > 0.64 -> "Endurance leaning"
                else -> "Balanced / hybrid"
            }

        val tendonGroup = subgroups.firstOrNull { it.title == "Tendon & Recovery" }
        val matchedTraits = athleticTraits.count { isMatched(it) }
        val watchCount = athleticTraits.count { isMatched(it) && DnaRepository.normalizeMagnitude(it.interp?.magnitude) == "watch" }
        val goodCount = athleticTraits.count { isMatched(it) && DnaRepository.normalizeMagnitude(it.interp?.magnitude) == "good" }

        return AthleticPanelModel(
            state = CardState.gate("athletic variants", matchedTraits, 1),
            matchedTraits = matchedTraits,
            totalTraits = athleticTraits.size,
            watchCount = watchCount,
            goodCount = goodCount,
            enduranceScore = enduranceScore,
            spectrumPosition = spectrumPosition,
            spectrumLabel = spectrumLabel,
            tendonWatchCount = tendonGroup?.watchCount ?: 0,
            subgroups = subgroups,
            allPanelTraits = athleticTraits,
        )
    }

    private fun deriveAthleticFallbackSpectrum(byRsid: Map<String, DnaTraitResult>): Double? {
        val alleleTargets = listOf(
            "rs1815739" to 'T', // ACTN3 577X endurance
            "rs4343" to 'A',    // ACE I proxy endurance
            "rs8192678" to 'C', // PPARGC1A Gly aerobic
            "rs4253778" to 'G', // PPARA fat oxidation endurance
        )
        var enduranceAlleles = 0
        var maxAlleles = 0
        for ((rsid, target) in alleleTargets) {
            val g = byRsid[rsid]?.takeIf { isMatched(it) }?.genotype?.let(::normalizeDiploidAlleles) ?: continue
            enduranceAlleles += g.count { it == target }
            maxAlleles += 2
        }
        return if (maxAlleles > 0) enduranceAlleles.toDouble() / maxAlleles.toDouble() else null
    }

    // ── Card 6: Sleep & Circadian Panel ───────────────────────────────────────

    fun computeSleepPanel(
        report: DnaReport,
        scoresPanel: ScoresPanelModel = computeScoresPanel(report),
    ): SleepPanelModel {
        val sleepTraits = report.traits.filter { normalizeCategoryKey(it.category) == "sleep" }
        val byRsid = indexByRsid(sleepTraits)
        val chronotypeScore = findScore(scoresPanel, "sleep-chronotype-morning")

        val subgroups = buildSubgroups(
            traits = sleepTraits,
            specs = listOf(
                "Circadian Clock" to listOf("rs516134", "rs1801260", "rs2304672", "rs228697"),
                "Sleep Depth & Duration" to listOf("rs73598374", "rs11046205", "rs1823125", "rs2653349"),
                "Stimulants & Melatonin" to listOf("rs5751876", "rs10830963"),
            ),
            overflowTitle = "Other Sleep Markers",
        )

        val chronotypePosition = chronotypeScore?.gaugeFraction ?: deriveChronotypeFallback(byRsid)
        val chronotypeLabel = chronotypeScore?.bandLabel?.takeIf { it.isNotBlank() }
            ?: when {
                chronotypePosition == null -> "Undetermined"
                chronotypePosition < 0.34 -> "Evening leaning"
                chronotypePosition > 0.62 -> "Morning leaning"
                else -> "Intermediate"
            }

        val matchedTraits = sleepTraits.count { isMatched(it) }
        val watchCount = sleepTraits.count { isMatched(it) && DnaRepository.normalizeMagnitude(it.interp?.magnitude) == "watch" }
        val goodCount = sleepTraits.count { isMatched(it) && DnaRepository.normalizeMagnitude(it.interp?.magnitude) == "good" }

        return SleepPanelModel(
            state = CardState.gate("sleep variants", matchedTraits, 1),
            matchedTraits = matchedTraits,
            totalTraits = sleepTraits.size,
            watchCount = watchCount,
            goodCount = goodCount,
            chronotypeScore = chronotypeScore,
            chronotypePosition = chronotypePosition,
            chronotypeLabel = chronotypeLabel,
            subgroups = subgroups,
            allPanelTraits = sleepTraits,
        )
    }

    private fun deriveChronotypeFallback(byRsid: Map<String, DnaTraitResult>): Double? {
        val morningTargets = listOf(
            "rs516134" to 'C',  // RGS16 morning
            "rs1801260" to 'A', // CLOCK morning
            "rs2304672" to 'C', // PER2 morning
            "rs228697" to 'C',  // PER3 typical/non-evening
        )
        var morningAlleles = 0
        var maxAlleles = 0
        for ((rsid, target) in morningTargets) {
            val g = byRsid[rsid]?.takeIf { isMatched(it) }?.genotype?.let(::normalizeDiploidAlleles) ?: continue
            morningAlleles += g.count { it == target }
            maxAlleles += 2
        }
        return if (maxAlleles > 0) morningAlleles.toDouble() / maxAlleles.toDouble() else null
    }

    // ── Card 7: Cardiometabolic & ApoE Panel ──────────────────────────────────

    fun computeCardioPanel(
        report: DnaReport,
        insights: DnaInsights = DnaRepository.deriveInsights(report),
        scoresPanel: ScoresPanelModel = computeScoresPanel(report),
    ): CardioPanelModel {
        val metabolicRsids = setOf("rs7903146", "rs9939609")
        val apoeRsids = setOf("rs429358", "rs7412")
        val allCardioTraits = report.traits.filter {
            val cat = normalizeCategoryKey(it.category)
            val rsid = it.rsid.trim().lowercase(Locale.US)
            cat == "cardio" || rsid in metabolicRsids
        }
        // Keep APOE raw SNPs out of the subgroup table when APOE haplotype banner is already synthesized.
        val tableTraits = if (insights.apoe != null) {
            allCardioTraits.filter { it.rsid.trim().lowercase(Locale.US) !in apoeRsids }
        } else {
            allCardioTraits
        }

        val subgroups = buildSubgroups(
            traits = tableTraits,
            specs = listOf(
                "Lipids & Lp(a)" to listOf("rs10455872", "rs3798220", "rs11591147", "rs646776", "rs708272", "rs662799", "rs429358", "rs7412"),
                "Vascular & Blood Pressure" to listOf("rs1333049", "rs10757278", "rs699", "rs5186"),
                "Clotting Factors" to listOf("rs6025", "rs1799963"),
                "Blood Sugar & Weight" to listOf("rs7903146", "rs9939609"),
            ),
            overflowTitle = "Other Cardio Markers",
        )

        val clottingGroup = subgroups.firstOrNull { it.title == "Clotting Factors" }
        val matchedTraits = allCardioTraits.count { isMatched(it) }
        val watchCount = allCardioTraits.count { isMatched(it) && DnaRepository.normalizeMagnitude(it.interp?.magnitude) == "watch" }
        val goodCount = allCardioTraits.count { isMatched(it) && DnaRepository.normalizeMagnitude(it.interp?.magnitude) == "good" }

        return CardioPanelModel(
            state = CardState.gate("cardiometabolic variants", matchedTraits, 1),
            matchedTraits = matchedTraits,
            totalTraits = allCardioTraits.size,
            watchCount = watchCount,
            goodCount = goodCount,
            apoe = insights.apoe,
            lipidsScore = findScore(scoresPanel, "cardiometabolic-lipids"),
            t2dScore = findScore(scoresPanel, "t2d-illustrative"),
            clottingWatchCount = clottingGroup?.watchCount ?: 0,
            subgroups = subgroups,
            allPanelTraits = allCardioTraits,
        )
    }

    // ── Card 8: Neurotransmitter & Stress Response Panel ──────────────────────

    fun deriveComt(rs4680: String?): ComtSynthesis? {
        val g = normalizeDiploidAlleles(rs4680) ?: return null
        return when (g) {
            "GG" -> ComtSynthesis(
                style = ComtStyle.WARRIOR,
                label = "Warrior (Val/Val)",
                genotype = g,
                position = 0.15f,
                summary = "Faster COMT enzyme activity clears prefrontal dopamine quickly, supporting steadiness under acute pressure.",
            )
            "AG" -> ComtSynthesis(
                style = ComtStyle.BALANCED,
                label = "Balanced (Val/Met)",
                genotype = g,
                position = 0.50f,
                summary = "Balanced COMT enzyme activity sits in the middle between steady focus and stress resilience.",
            )
            "AA" -> ComtSynthesis(
                style = ComtStyle.WORRIER,
                label = "Worrier (Met/Met)",
                genotype = g,
                position = 0.85f,
                summary = "Slower COMT enzyme activity keeps more dopamine active in the prefrontal cortex, supporting baseline focus with stronger reactivity to acute stress.",
            )
            else -> null
        }
    }

    fun computeNeuroPanel(report: DnaReport): NeuroPanelModel {
        val neuroTraits = report.traits.filter { normalizeCategoryKey(it.category) == "neuro" }
        val byRsid = indexByRsid(neuroTraits)
        val comt = deriveComt(byRsid["rs4680"]?.takeIf { isMatched(it) }?.genotype)

        val tableTraits = if (comt != null) {
            neuroTraits.filter { !it.rsid.trim().equals("rs4680", ignoreCase = true) }
        } else {
            neuroTraits
        }
        val subgroups = buildSubgroups(
            traits = tableTraits,
            specs = listOf(
                "Stress & Neurotransmitters" to listOf("rs4680", "rs324420", "rs53576", "rs1800497", "rs6311", "rs16969968"),
                "Plasticity, Memory & Aging" to listOf("rs6265", "rs17070145", "rs363050", "rs2802292", "rs2736100"),
            ),
            overflowTitle = "Other Neuro Markers",
        )

        val matchedTraits = neuroTraits.count { isMatched(it) }
        val watchCount = neuroTraits.count { isMatched(it) && DnaRepository.normalizeMagnitude(it.interp?.magnitude) == "watch" }
        val goodCount = neuroTraits.count { isMatched(it) && DnaRepository.normalizeMagnitude(it.interp?.magnitude) == "good" }

        return NeuroPanelModel(
            state = CardState.gate("neuro variants", matchedTraits, 1),
            matchedTraits = matchedTraits,
            totalTraits = neuroTraits.size,
            watchCount = watchCount,
            goodCount = goodCount,
            comt = comt,
            subgroups = subgroups,
            allPanelTraits = neuroTraits,
        )
    }

    // ── Card 9: Immune & Oxidative Defense Panel ──────────────────────────────

    fun computeImmunePanel(
        report: DnaReport,
        scoresPanel: ScoresPanelModel = computeScoresPanel(report),
    ): ImmunePanelModel {
        val immuneTraits = report.traits.filter { normalizeCategoryKey(it.category) == "immune" }

        val subgroups = buildSubgroups(
            traits = immuneTraits,
            specs = listOf(
                "Antioxidant Defense" to listOf("rs4880", "rs1695", "rs1800566"),
                "Inflammation Signals" to listOf("rs1800629", "rs1205", "rs1800896"),
                "Gut Immunity & Blood" to listOf("rs601338", "rs2187668", "rs8176746"),
            ),
            overflowTitle = "Other Immune Markers",
        )

        val matchedTraits = immuneTraits.count { isMatched(it) }
        val watchCount = immuneTraits.count { isMatched(it) && DnaRepository.normalizeMagnitude(it.interp?.magnitude) == "watch" }
        val goodCount = immuneTraits.count { isMatched(it) && DnaRepository.normalizeMagnitude(it.interp?.magnitude) == "good" }

        return ImmunePanelModel(
            state = CardState.gate("immune variants", matchedTraits, 1),
            matchedTraits = matchedTraits,
            totalTraits = immuneTraits.size,
            watchCount = watchCount,
            goodCount = goodCount,
            oxidativeScore = findScore(scoresPanel, "oxidative-recovery"),
            subgroups = subgroups,
            allPanelTraits = immuneTraits,
        )
    }

    // ── Card 10: Sensory & Physical Traits Showcase ───────────────────────────

    fun deriveBitterTaste(rs713598: String?, rs1726866: String?): BitterTasteSynthesis? {
        val g49 = normalizeDiploidAlleles(rs713598)?.takeIf { it.all { c -> c == 'C' || c == 'G' } }
        val g262 = normalizeDiploidAlleles(rs1726866)?.takeIf { it.all { c -> c == 'A' || c == 'G' } }
        if (g49 == null && g262 == null) return null

        var tasterAlleles = 0
        var maxAlleles = 0
        if (g49 != null) {
            tasterAlleles += g49.count { it == 'C' }
            maxAlleles += 2
        }
        if (g262 != null) {
            tasterAlleles += g262.count { it == 'G' }
            maxAlleles += 2
        }

        val detail = listOfNotNull(
            g49?.let { "rs713598 $it" },
            g262?.let { "rs1726866 $it" },
        ).joinToString(" · ")
        val ratio = tasterAlleles.toDouble() / maxAlleles.toDouble()
        return when {
            ratio >= 0.85 -> BitterTasteSynthesis(
                label = "Strong bitter taster (PAV)",
                tasterAlleles = tasterAlleles,
                maxAlleles = maxAlleles,
                genotypeDetail = detail,
                summary = "High sensitivity to bitter compounds makes broccoli, kale, tonic water, and dark coffee taste sharply bitter.",
            )
            ratio >= 0.35 -> BitterTasteSynthesis(
                label = "Intermediate taster (PAV/AVI)",
                tasterAlleles = tasterAlleles,
                maxAlleles = maxAlleles,
                genotypeDetail = detail,
                summary = "Moderate sensitivity to bitter compounds across your TAS2R38 markers.",
            )
            else -> BitterTasteSynthesis(
                label = "Bitter non-taster (AVI)",
                tasterAlleles = tasterAlleles,
                maxAlleles = maxAlleles,
                genotypeDetail = detail,
                summary = "Low sensitivity to bitter compounds (PTC/PROP) in broccoli, cabbage, and dark greens.",
            )
        }
    }

    fun deriveMc1r(rs1805007: String?, rs1805008: String?): Mc1rSynthesis? {
        val g151 = normalizeDiploidAlleles(rs1805007)?.takeIf { it.all { c -> c == 'C' || c == 'T' } }
        val g160 = normalizeDiploidAlleles(rs1805008)?.takeIf { it.all { c -> c == 'C' || c == 'T' } }
        if (g151 == null && g160 == null) return null

        val copies = (g151?.count { it == 'T' } ?: 0) + (g160?.count { it == 'T' } ?: 0)
        val detail = listOfNotNull(
            g151?.let { "rs1805007 $it" },
            g160?.let { "rs1805008 $it" },
        ).joinToString(" · ")
        return when {
            copies >= 2 -> Mc1rSynthesis(
                label = "Multiple MC1R R variants",
                rVariantCopies = copies,
                magnitude = "watch",
                genotypeDetail = detail,
                summary = "Two or more MC1R R variants strongly link to fair skin, freckles, red hair tendency, and higher sunburn sensitivity.",
            )
            copies == 1 -> Mc1rSynthesis(
                label = "Single MC1R R carrier",
                rVariantCopies = 1,
                magnitude = "neutral",
                genotypeDetail = detail,
                summary = "One MC1R R variant at R151C or R160W often links to fairer skin or freckles.",
            )
            else -> Mc1rSynthesis(
                label = "No tested MC1R R variant",
                rVariantCopies = 0,
                magnitude = "neutral",
                genotypeDetail = detail,
                summary = "Neither R151C nor R160W variant found.",
            )
        }
    }

    fun computeSensoryTraitsPanel(report: DnaReport): SensoryTraitsPanelModel {
        val sensoryNutritionRsids = setOf("rs713598", "rs1726866", "rs72921001")
        val panelTraits = report.traits.filter {
            val cat = normalizeCategoryKey(it.category)
            val rsid = it.rsid.trim().lowercase(Locale.US)
            cat == "traits" || rsid in sensoryNutritionRsids
        }
        val byRsid = indexByRsid(panelTraits)

        val bitterTaste = deriveBitterTaste(
            byRsid["rs713598"]?.takeIf { isMatched(it) }?.genotype,
            byRsid["rs1726866"]?.takeIf { isMatched(it) }?.genotype,
        )
        val mc1r = deriveMc1r(
            byRsid["rs1805007"]?.takeIf { isMatched(it) }?.genotype,
            byRsid["rs1805008"]?.takeIf { isMatched(it) }?.genotype,
        )

        val synthesizedRsids = HashSet<String>()
        if (bitterTaste != null) {
            if (byRsid["rs713598"]?.let(::isMatched) == true) synthesizedRsids.add("rs713598")
            if (byRsid["rs1726866"]?.let(::isMatched) == true) synthesizedRsids.add("rs1726866")
        }
        if (mc1r != null) {
            if (byRsid["rs1805007"]?.let(::isMatched) == true) synthesizedRsids.add("rs1805007")
            if (byRsid["rs1805008"]?.let(::isMatched) == true) synthesizedRsids.add("rs1805008")
        }
        val tableTraits = panelTraits.filter { it.rsid.trim().lowercase(Locale.US) !in synthesizedRsids }

        val subgroups = buildSubgroups(
            traits = tableTraits,
            specs = listOf(
                "Taste & Smell" to listOf("rs713598", "rs1726866", "rs72921001", "rs4481887"),
                "Pigmentation & UV" to listOf("rs12913832", "rs1805007", "rs1805008", "rs12203592", "rs4911414", "rs16891982", "rs1426654", "rs1126809"),
                "Physical & Reflex" to listOf("rs17822931", "rs10427255", "rs3827760", "rs2180439", "rs7559271"),
            ),
            overflowTitle = "Other Physical Traits",
        )

        val matchedTraits = panelTraits.count { isMatched(it) }
        val watchCount = panelTraits.count { isMatched(it) && DnaRepository.normalizeMagnitude(it.interp?.magnitude) == "watch" }
        val goodCount = panelTraits.count { isMatched(it) && DnaRepository.normalizeMagnitude(it.interp?.magnitude) == "good" }

        return SensoryTraitsPanelModel(
            state = CardState.gate("sensory or physical variants", matchedTraits, 1),
            matchedTraits = matchedTraits,
            totalTraits = panelTraits.size,
            watchCount = watchCount,
            goodCount = goodCount,
            bitterTaste = bitterTaste,
            mc1r = mc1r,
            subgroups = subgroups,
            allPanelTraits = panelTraits,
        )
    }

    // ── Card 11: Composite & PGS Score Gauges ─────────────────────────────────

    fun computeScoresPanel(report: DnaReport): ScoresPanelModel {
        val items = report.scores.map { s ->
            val isIllustrative = s.metric.equals("band", ignoreCase = true) ||
                (s.source.equals("builtin", ignoreCase = true) && !s.metric.equals("coverage", ignoreCase = true))
            val safeTotal = s.total.coerceAtLeast(0)
            val safeMatched = s.matched.coerceIn(0, safeTotal.coerceAtLeast(s.matched.coerceAtLeast(0)))
            val coverageFraction = if (safeTotal > 0) {
                (safeMatched.toDouble() / safeTotal.toDouble()).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
            val gaugeFraction = if (isIllustrative) {
                s.fraction?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0)
            } else {
                null
            }
            val cleanValue = s.value?.takeIf { it.isFinite() }
            val contributors = s.contributors
                .filter { it.contribution.isFinite() && it.weight.isFinite() }
                .sortedByDescending { abs(it.contribution) }

            ScoreGaugeItem(
                id = s.id,
                name = s.name.ifBlank { s.id },
                category = s.category,
                source = s.source.ifBlank { if (isIllustrative) "builtin" else "pgs" },
                traitReported = s.traitReported?.trim()?.takeIf { it.isNotEmpty() },
                weightType = s.weightType?.trim()?.takeIf { it.isNotEmpty() },
                genomeBuild = s.genomeBuild?.trim()?.takeIf { it.isNotEmpty() },
                value = cleanValue,
                isIllustrative = isIllustrative,
                logScaled = s.logScaled,
                gaugeFraction = gaugeFraction,
                coverageFraction = coverageFraction,
                matched = safeMatched,
                total = safeTotal,
                ambiguous = s.ambiguous.coerceAtLeast(0),
                mismatched = s.mismatched.coerceAtLeast(0),
                bandLabel = s.band?.label?.trim()?.takeIf { it.isNotEmpty() },
                magnitude = DnaRepository.normalizeMagnitude(s.band?.magnitude),
                note = s.note?.trim()?.takeIf { it.isNotEmpty() },
                contributors = contributors,
            )
        }

        val illustrative = items
            .filter { it.isIllustrative }
            .sortedWith(
                compareBy<ScoreGaugeItem> { item ->
                    val idx = CANONICAL_SCORE_ORDER.indexOf(item.id.trim().lowercase(Locale.US))
                    if (idx >= 0) idx else Int.MAX_VALUE
                }.thenBy { it.name.lowercase(Locale.US) }
            )

        val pgs = items
            .filter { !it.isIllustrative }
            .sortedBy { it.id.uppercase(Locale.US) }

        val covered = items.filter { it.total > 0 }
        val avgCov = if (covered.isNotEmpty()) {
            covered.map { it.coverageFraction }.average() * 100.0
        } else {
            null
        }

        return ScoresPanelModel(
            state = CardState.gate("evaluated scores", report.scores.size, 1),
            illustrativeScores = illustrative,
            pgsCatalogScores = pgs,
            avgCoveragePct = avgCov,
        )
    }

    // ── Trait Explorer filter & sort ──────────────────────────────────────────

    fun filterTraits(
        report: DnaReport,
        categoryFilter: String,
        showMissing: Boolean,
        searchQuery: String = "",
    ): List<DnaTraitResult> {
        val base = when (categoryFilter) {
            FILTER_WATCH -> report.traits.filter {
                isMatched(it) && DnaRepository.normalizeMagnitude(it.interp?.magnitude) == "watch"
            }
            FILTER_GOOD -> report.traits.filter {
                isMatched(it) && DnaRepository.normalizeMagnitude(it.interp?.magnitude) == "good"
            }
            FILTER_ALL -> if (showMissing) report.traits else report.traits.filter { isMatched(it) }
            else -> {
                val target = normalizeCategoryKey(categoryFilter)
                report.traits.filter {
                    normalizeCategoryKey(it.category) == target && (showMissing || isMatched(it))
                }
            }
        }

        val q = searchQuery.trim().lowercase(Locale.US)
        val filtered = if (q.isEmpty()) {
            base
        } else {
            base.filter { t ->
                t.name.lowercase(Locale.US).contains(q) ||
                    t.rsid.lowercase(Locale.US).contains(q) ||
                    t.id.lowercase(Locale.US).contains(q) ||
                    t.category.lowercase(Locale.US).contains(q) ||
                    (t.interp?.label?.lowercase(Locale.US)?.contains(q) == true) ||
                    (t.note?.lowercase(Locale.US)?.contains(q) == true)
            }
        }

        return filtered.sortedWith(
            compareBy<DnaTraitResult>(
                { if (isMatched(it)) 0 else 1 },
                { magnitudeRank(DnaRepository.normalizeMagnitude(it.interp?.magnitude)) },
                { normalizeCategoryKey(it.category) },
                { it.name.lowercase(Locale.US) },
                { it.rsid.lowercase(Locale.US) },
            )
        )
    }

    // ── Formatting & internal helpers ─────────────────────────────────────────

    const val FILTER_ALL = "__all__"
    const val FILTER_WATCH = "__watch__"
    const val FILTER_GOOD = "__good__"

    fun isMatched(trait: DnaTraitResult): Boolean = trait.found && !trait.noCall

    private val DIPLOID_GENOTYPE_REGEX =
        Regex("^\\s*([ACGT])\\s*[/|\\s]?\\s*([ACGT])\\s*$", RegexOption.IGNORE_CASE)

    fun normalizeDiploidAlleles(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val match = DIPLOID_GENOTYPE_REGEX.matchEntire(raw) ?: return null
        val a = match.groupValues[1].uppercase(Locale.US)[0]
        val b = match.groupValues[2].uppercase(Locale.US)[0]
        return if (a <= b) "$a$b" else "$b$a"
    }

    fun displayCategoryName(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "Other"
        return when (trimmed.lowercase(Locale.US)) {
            "pharma" -> "Pharma"
            "cardio" -> "Cardio"
            "neuro" -> "Neuro"
            else -> trimmed.replaceFirstChar { ch ->
                if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString()
            }
        }
    }

    fun formatScoreValue(value: Double?): String {
        if (value == null || !value.isFinite()) return "-"
        val absVal = abs(value)
        return when {
            absVal >= 100.0 -> "%.1f".format(Locale.US, value)
            absVal >= 10.0 -> "%.2f".format(Locale.US, value)
            else -> "%.3f".format(Locale.US, value)
        }
    }

    private fun normalizeCategoryKey(raw: String): String =
        raw.trim().lowercase(Locale.US).ifEmpty { "other" }

    private fun sortCategories(keys: Set<String>): List<String> = keys.sortedWith(
        compareBy<String> { k ->
            val idx = CANONICAL_CATEGORIES.indexOf(k)
            if (idx >= 0) idx else Int.MAX_VALUE
        }.thenBy { it }
    )

    private fun indexByRsid(traits: List<DnaTraitResult>): Map<String, DnaTraitResult> {
        val map = LinkedHashMap<String, DnaTraitResult>(traits.size)
        for (t in traits) {
            val key = t.rsid.trim().lowercase(Locale.US)
            if (key.isEmpty()) continue
            val existing = map[key]
            if (existing == null || (!isMatched(existing) && isMatched(t))) {
                map[key] = t
            }
        }
        return map
    }

    private fun findScore(scoresPanel: ScoresPanelModel, id: String): ScoreGaugeItem? =
        scoresPanel.allScores.firstOrNull { it.id.trim().equals(id, ignoreCase = true) }

    private fun buildSubgroups(
        traits: List<DnaTraitResult>,
        specs: List<Pair<String, List<String>>>,
        overflowTitle: String,
    ): List<PanelSubgroup> {
        val byRsid = indexByRsid(traits)
        val used = HashSet<String>()
        val result = ArrayList<PanelSubgroup>()

        for ((title, rsids) in specs) {
            val matchedItems = rsids.mapNotNull { r ->
                val key = r.lowercase(Locale.US)
                byRsid[key]?.also { used.add(key) }
            }
            if (matchedItems.isNotEmpty()) {
                result.add(toSubgroup(title, matchedItems))
            }
        }

        val extras = traits.filter { it.rsid.trim().lowercase(Locale.US) !in used }
        if (extras.isNotEmpty()) {
            result.add(toSubgroup(overflowTitle, extras))
        }
        return result
    }

    private fun toSubgroup(title: String, items: List<DnaTraitResult>): PanelSubgroup {
        val ordered = items.sortedWith(
            compareBy<DnaTraitResult>(
                { if (isMatched(it)) 0 else 1 },
                { magnitudeRank(DnaRepository.normalizeMagnitude(it.interp?.magnitude)) },
                { it.name.lowercase(Locale.US) },
            )
        )
        val matchedCount = ordered.count { isMatched(it) }
        val watchCount = ordered.count { isMatched(it) && DnaRepository.normalizeMagnitude(it.interp?.magnitude) == "watch" }
        val goodCount = ordered.count { isMatched(it) && DnaRepository.normalizeMagnitude(it.interp?.magnitude) == "good" }
        return PanelSubgroup(
            title = title,
            traits = ordered,
            matchedCount = matchedCount,
            totalCount = ordered.size,
            watchCount = watchCount,
            goodCount = goodCount,
        )
    }

    private fun extractGeneFromName(name: String): String? {
        val open = name.lastIndexOf('(')
        val close = name.lastIndexOf(')')
        if (open >= 0 && close > open + 1) {
            return name.substring(open + 1, close).trim().takeIf { it.isNotEmpty() }
        }
        return null
    }

    private fun magnitudeRank(magnitude: String): Int = when (DnaRepository.normalizeMagnitude(magnitude)) {
        "watch" -> 0
        "good" -> 1
        else -> 2
    }

    private data class Quad(
        val first: String,
        val second: String,
        val third: String,
        val fourth: String,
    )
}
