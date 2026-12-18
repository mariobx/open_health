# DNA Lab Cards

DNA Lab runs as its own screen outside the eight wearable data domains. It reads a single `DnaReport` produced by the self hosted `oura-dna` service against the 113 SNP catalog in `dna/catalog.json`, eight built in composite scores, and any public EBI PGS Catalog scoring files the user pulls onto their hub. All genome analysis stays on the local hub and offline cache, and diagnostics never log genotypes or rsIDs. Every card is educational and is not clinical genetic testing or medical advice.

The screen is split into five tabs: Overview, Panels, Scores, Traits, and Lookup. Overview holds genome call quality and the interactive category matrix. Panels holds eight research backed synthesis cards without repeating the same variant across cards. Scores holds horizontal gauges for all illustrative composites and PGS Catalog models plus the PGS fetcher. Traits holds the full searchable 113 SNP explorer. Lookup holds live 595k rsID and coordinate search.

## 1. Genome Call Quality

Section: Overview.

Question: How much of the catalog panel and score set was called cleanly on your chip?

Source: `DnaReport.file`, `DnaReport.build`, `DnaReport.traits` (`found`, `noCall`, `category`, `interp.magnitude`), and `DnaReport.scores` (`matched`, `total`, `ambiguous`, `mismatched`).

Method: Counts called traits (`found && !noCall`), explicit no calls (`found && noCall`), and absent sites (`!found`) across the whole report and per canonical category (`sleep`, `athletic`, `nutrition`, `cardio`, `neuro`, `pharma`, `traits`, `immune`). Also calculates the overall call rate percentage and mean matched to total SNP coverage across evaluated scores, rendered as horizontal stacked bars.

Gate: Requires at least 1 catalog trait (`CardState.gate("catalog traits", totalTraits, 1)`).

Citation: Sherry et al. 2001 (dbSNP reference catalog).

## 2. Category Balance

Section: Overview.

Question: How do favorable, neutral, and watch variants distribute across all 8 domains?

Source: `DnaInsights.categoryCounts` derived from matched `DnaReport.traits` across all eight catalog categories.

Method: Groups matched traits by category, normalizes each annotation magnitude into good, neutral, or watch, and computes proportional bar widths for each category. Tapping any category row or magnitude badge jumps directly to the Traits tab prefiltered to that subset.

Gate: Requires at least 1 matched trait (`CardState.gate("matched traits", totalMatched, 1)`).

Citation: SNPedia and ClinVar annotation conventions.

## 3. Pharmacogenomics Panel

Section: Panels.

Question: Which drug metabolizing enzymes and transporters carry altered alleles?

Source: `DnaReport.traits` where `category == "pharma"` (14 markers spanning CYP2C19, CYP2C9, VKORC1, SLCO1B1, DPYD, TPMT, UGT1A1, CYP3A5, NAT2, OPRM1, and ABCB1, plus any additional pharmacogenes added to a custom catalog).

Method: Groups variants by gene pathway and synthesizes unphased CPIC star allele diplotypes where multiple catalog loci belong to one enzyme. CYP2C19 combines `*2` (`rs4244285`) and `*17` (`rs12248560`) into normal, rapid, ultrarapid, intermediate, provisional `*2/*17`, or poor metabolizer calls. CYP2C9 combines `*2` (`rs1799853`) and `*3` (`rs1057910`) into CPIC activity scores from 2.0 down to 0.0. NAT2 combines `*5` (`rs1801280`) and `*6` (`rs1799930`) into rapid, intermediate, or slow acetylator counts. When both CYP2C9 and VKORC1 are called and either is watch, the card adds a joint warfarin discussion note. All copy states that consumer array data is educational only and that any medication question requires clinical confirmation with a clinician or pharmacist.

Gate: Requires at least 1 matched pharmacogenetic variant (`CardState.gate("pharmacogenetic variants", matchedTraits, 1)`).

Citation: CPIC guidelines (Lee et al. 2022 for CYP2C19, Johnson et al. 2017 and Theken et al. 2020 for CYP2C9 and VKORC1, Cooper-DeHoff et al. 2022 for SLCO1B1, Amstutz et al. 2018 for DPYD, Relling et al. 2019 for TPMT).

## 4. Nutrigenomics and Methylation

Section: Panels.

Question: How do your one carbon, vitamin D, caffeine, iron, and nutrient pathways score?

Source: `DnaReport.traits` in `nutrition` (excluding the sensory taste/smell SNPs handled in Sensory and Physical Traits and the glycemic/BMI SNPs `TCF7L2` and `FTO` handled in Cardiometabolic and ApoE), plus the `methylation-folate`, `vitamin-d-pathway`, and `caffeine-sensitivity` composite scores.

Method: Synthesizes MTHFR compound status from `rs1801133` (C677T) and `rs1801131` (A1298C) on either forward or coding strand, and synthesizes HFE iron regulation compound status from `rs1800562` (C282Y) and `rs1799945` (H63D) including compound heterozygosity. Pairs the three nutrition composite gauges and organizes remaining markers into one carbon metabolism (`MTRR`, `FUT2`, `PEMT`), vitamin D and A (`GC`, `VDR`, `BCMO1`), caffeine and alcohol (`CYP1A2`, `ALDH2`, `ADH1B`), iron and nutrient absorption (`TMPRSS6`, lactase `rs4988235`, `FADS1`), and macronutrients (`APOA2`, `MC4R`, `SLC2A2`). Already synthesized MTHFR and HFE loci are omitted from the raw subgroup rows to avoid duplication.

Gate: Requires at least 1 matched nutrigenomic variant (`CardState.gate("nutrigenomic variants", matchedTraits, 1)`).

Citation: Liew and Gupta 2015 (MTHFR), Jiang et al. 2018 (vitamin D GWAS), Feder et al. 1996 (HFE).

## 5. Athletic and Recovery

Section: Panels.

Question: Do your athletic variants lean toward power, endurance, or connective tissue caution?

Source: `DnaReport.traits` in `athletic` (14 markers: `ACTN3`, `ACE`, `PPARGC1A`, `PPARA`, `COL1A1`, `COL5A1`, `MCT1`, `ADRB2` Arg16Gly and Gln27Glu, `IL6`, `NOS3`, `VEGFA`, `AMPD1`, `GABPB1`) and the `endurance-vs-power` composite score.

Method: Places the genome on a power to endurance spectrum using `endurance-vs-power.fraction` when present, or falls back to the endurance allele proportion across matched `ACTN3`, `ACE`, `PPARGC1A`, and `PPARA` sites. Separates markers into Power and Fiber Architecture, Aerobic and Oxygen Delivery, and Tendon and Recovery, surfacing the tendon and recovery watch count (`COL5A1`, `COL1A1`, `IL6`).

Gate: Requires at least 1 matched athletic variant (`CardState.gate("athletic variants", matchedTraits, 1)`).

Citation: Ma et al. 2013 (ACE and ACTN3 meta analysis).

## 6. Sleep and Circadian

Section: Panels.

Question: What do your clock, sleep depth, and caffeine arousal variants suggest?

Source: `DnaReport.traits` in `sleep` (10 markers: `RGS16`, `CLOCK`, `PER2`, `PER3`, `ADA`, `ADORA2A`, `MTNR1B`, `ABCC9`, `PAX8`, `HCRTR2`) and the `sleep-chronotype-morning` composite score.

Method: Plots morning versus evening tendency on a spectrum using `sleep-chronotype-morning.fraction` when available, or falls back to morning allele proportion across `RGS16`, `CLOCK`, `PER2`, and `PER3`. Organizes markers into Circadian Clock, Sleep Depth and Duration, and Stimulants and Melatonin.

Gate: Requires at least 1 matched sleep variant (`CardState.gate("sleep variants", matchedTraits, 1)`).

Citation: Jones et al. 2019 (chronotype GWAS) and Lane et al. 2016 (morningness and sleep duration GWAS).

## 7. Cardiometabolic and ApoE

Section: Panels.

Question: What is your APOE haplotype alongside lipid, vascular, clotting, and glucose loci?

Source: `DnaReport.traits` in `cardio` (14 markers) plus `TCF7L2` (`rs7903146`) and `FTO` (`rs9939609`), paired with the `cardiometabolic-lipids` and `t2d-illustrative` composite scores.

Method: Resolves the unphased APOE diplotype (`ε2/ε2`, `ε2/ε3`, `ε3/ε3`, `ε2/ε4`, `ε3/ε4`, `ε4/ε4`, and rare `ε1` combinations) from `rs429358` and `rs7412`, showing the haplotype in one banner without repeating the two raw SNPs underneath. Flags any watch call at Factor V Leiden (`rs6025`) or Prothrombin G20210A (`rs1799963`) in a clotting notice. Groups remaining loci into Lipids and Lp(a) (`LPA`, `PCSK9`, `SORT1`, `CETP`, `APOA5`), Vascular and Blood Pressure (`9p21.3`, `AGT`, `AGTR1`), Clotting Factors, and Glycemic and Weight (`TCF7L2`, `FTO`).

Gate: Requires at least 1 matched cardiometabolic variant (`CardState.gate("cardiometabolic variants", matchedTraits, 1)`).

Citation: Bennet et al. 2007 (APOE lipid and MI meta analysis), Clarke et al. 2009 (LPA), Helgadottir et al. 2007 (9p21).

## 8. Neuro and Stress Response

Section: Panels.

Question: How do your catecholamine, endocannabinoid, plasticity, and aging variants line up?

Source: `DnaReport.traits` in `neuro` (11 markers: `COMT`, `BDNF`, `OXTR`, `DRD2/ANKK1`, `HTR2A`, `FAAH`, `KIBRA`, `SNAP25`, `FOXO3`, `TERT`, `CHRNA5`).

Method: Maps `COMT` Val158Met (`rs4680`) onto a three point Warrior (Val/Val) to Worrier (Met/Met) spectrum indicator and omits `rs4680` from the subgroup rows when resolved. Groups the remaining loci into Stress and Neurotransmitters (`FAAH`, `OXTR`, `DRD2/ANKK1`, `HTR2A`, `CHRNA5`) and Plasticity, Memory, and Aging (`BDNF`, `KIBRA`, `SNAP25`, `FOXO3`, `TERT`).

Gate: Requires at least 1 matched neuro variant (`CardState.gate("neuro variants", matchedTraits, 1)`).

Citation: Meyer-Lindenberg et al. 2006 (COMT), Egan et al. 2003 (BDNF Val66Met), Hariri et al. 2009 (FAAH C385A).

## 9. Immune and Oxidative

Section: Panels.

Question: How are your antioxidant defense, cytokine, and mucosal immunity loci configured?

Source: `DnaReport.traits` in `immune` (9 markers: `SOD2`, `GSTP1`, `NQO1`, `TNF`, `CRP`, `IL10`, `FUT2` W143X, `HLA-DQ2.5`, `ABO`) and the `oxidative-recovery` composite score.

Method: Pairs the `oxidative-recovery` composite gauge with three grouped subsections covering Antioxidant Defense (`SOD2`, `GSTP1`, `NQO1`), Cytokine and CRP Tone (`TNF`, `CRP`, `IL10`), and Mucosal Immunity and Blood (`FUT2` norovirus resistance, `HLA-DQ2.5` celiac tag, `ABO` B marker).

Gate: Requires at least 1 matched immune variant (`CardState.gate("immune variants", matchedTraits, 1)`).

Citation: Carlsson et al. 2009 (FUT2 norovirus resistance), Silva et al. 2020 (SOD2 and GSTP1), Wellcome Trust Case Control Consortium 2007 (HLA-DQ2.5 celiac tag).

## 10. Sensory and Physical Traits

Section: Panels.

Question: What taste, smell, pigmentation, hair, and reflex traits are encoded?

Source: `DnaReport.traits` in `traits` (14 markers) plus the three taste and olfaction markers (`TAS2R38` `rs713598`, `rs1726866`, and `OR6A2` cilantro `rs72921001`).

Method: Synthesizes two locus `TAS2R38` bitter taste perception (PAV taster versus AVI non taster) and two locus `MC1R` R151C plus R160W fair skin and UV sensitivity burden, omitting synthesized pairs from the subgroup list to prevent repetition. Organizes the remaining markers into Taste and Olfaction (`OR6A2`, `OR2M7`), Pigmentation and UV (`HERC2/OCA2`, `IRF4`, `ASIP`, `SLC45A2`, `SLC24A5`, `TYR`), and Physical and Reflex (`ABCC11`, `ACHOO`, `EDAR`, `20p11`, `PAX3`).

Gate: Requires at least 1 matched sensory or physical variant (`CardState.gate("sensory or physical variants", matchedTraits, 1)`).

Citation: Kim et al. 2003 (TAS2R38), Yoshiura et al. 2006 (ABCC11), Eiberg et al. 2008 (HERC2/OCA2).

## 11. Composite and PGS Gauges

Section: Scores.

Question: Where do your 8 illustrative composites and any fetched EBI PGS Catalog scores land?

Source: `DnaReport.scores` (`id`, `name`, `category`, `source`, `weightType`, `genomeBuild`, `value`, `metric`, `fraction`, `matched`, `total`, `ambiguous`, `mismatched`, `logScaled`, `band`, `contributors`).

Method: Separates built in illustrative models (`metric == "band"`) from fetched EBI PGS Catalog models (`metric == "coverage"`). For illustrative composites, the horizontal gauge plots `fraction` (the weighted sum divided by the theoretical `2 * sum(|weight|)` span) alongside qualitative band labels and matched to total SNP coverage. For PGS Catalog scores, the card reports the raw weighted sum (noting natural log scaling for OR/HR weights) and plots matched to total SNP coverage instead of fabricating a population percentile without an ancestry matched reference distribution. Each score expands to show its top contributors sorted by descending absolute contribution, filtering out non finite values.

Gate: Requires at least 1 evaluated score (`CardState.gate("evaluated scores", report.scores.size, 1)`).

Citation: Lambert et al. 2021 (The Polygenic Score Catalog, Nature Genetics).
