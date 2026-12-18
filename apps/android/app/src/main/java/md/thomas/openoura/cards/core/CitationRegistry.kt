package md.thomas.openoura.cards.core

import java.text.Normalizer
import java.util.Locale

/**
 * Verified source destination type for a study or reference link.
 *
 * - [PDF]: live-verified direct open-access PDF (returns HTTP 200 and `%PDF-` bytes).
 * - [ARXIV]: live-verified direct arXiv PDF (`https://arxiv.org/pdf/...`).
 * - [PMC]: verified free open-access full text on NIH PubMed Central (`pmc.ncbi.nlm.nih.gov`).
 * - [WIKIPEDIA]: verified Wikipedia article (`en.wikipedia.org/wiki/...`), deep-links to Wikipedia app when installed.
 * - [PUBMED]: verified NIH PubMed citation record (`pubmed.ncbi.nlm.nih.gov/<pmid>/`) for paywalled journals.
 */
enum class CitationSourceKind(val shortLabel: String, val badgeHint: String) {
    PDF("PDF", "Direct PDF"),
    ARXIV("arXiv", "arXiv PDF"),
    PMC("PMC", "Free Full Text"),
    WIKIPEDIA("Wiki", "Wikipedia"),
    PUBMED("PubMed", "PubMed"),
}

/**
 * A single verified academic paper, technical standard, or reference entry linked from cards.
 * Every [url] must use HTTPS and match its [kind] honestly (never label an HTML paywall as [CitationSourceKind.PDF]).
 */
data class CitationRef(
    val key: String,
    val title: String,
    val year: Int?,
    val url: String,
    val kind: CitationSourceKind,
    val wikiUrl: String? = null,
)

/**
 * Central, pure-JVM registry of every study and reference cited across Open Health cards.
 *
 * Built directly into [DomainCard] so any existing or future card that passes `citation = "..."`
 * (or explicit `citations = listOf(...)`) automatically displays tappable PDF, arXiv, PMC,
 * Wikipedia, and PubMed badges without per-card boilerplate.
 */
object CitationRegistry {

    private val NON_STUDY_TAGS = setOf(
        "ring telemetry",
        "direct telemetry",
        "descriptive",
    )

    val all: List<CitationRef> = listOf(
        CitationRef(
            key = "Ainsworth 2011",
            title = "2011 Compendium of Physical Activities: a second update of codes and MET values",
            year = 2011,
            url = "https://pubmed.ncbi.nlm.nih.gov/21681120/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Metabolic_equivalent_of_task",
        ),
        CitationRef(
            key = "Allen & Coggan 2006",
            title = "Training and Racing with a Power Meter (Allen & Coggan, 2006)",
            year = 2006,
            url = "https://en.wikipedia.org/wiki/Cycling_power_meter",
            kind = CitationSourceKind.WIKIPEDIA,
            wikiUrl = null,
        ),
        CitationRef(
            key = "Arterial Stiffness Collab 2010",
            title = "Determinants of pulse wave velocity in healthy people and in the presence of cardiovascular risk factors: 'establishing normal and reference values'",
            year = 2010,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC2948201/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Pulse_wave_velocity",
        ),
        CitationRef(
            key = "Baevsky 2009",
            title = "Methodical Recommendations for Heart Rate Variability Analysis (Baevsky, 2009)",
            year = 2009,
            url = "https://en.wikipedia.org/wiki/Heart_rate_variability",
            kind = CitationSourceKind.WIKIPEDIA,
            wikiUrl = null,
        ),
        CitationRef(
            key = "Banister 1975",
            title = "A Systems Model of Training for Athletic Performance (Banister et al., 1975)",
            year = 1975,
            url = "https://en.wikipedia.org/wiki/Athletic_training",
            kind = CitationSourceKind.WIKIPEDIA,
            wikiUrl = null,
        ),
        CitationRef(
            key = "Baron 2013",
            title = "Exercise to improve sleep in insomnia: exploration of the bidirectional effects",
            year = 2013,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC3716674/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Sleep_hygiene",
        ),
        CitationRef(
            key = "Batschelet 1981",
            title = "Circular Statistics in Biology (Batschelet, 1981)",
            year = 1981,
            url = "https://en.wikipedia.org/wiki/Directional_statistics",
            kind = CitationSourceKind.WIKIPEDIA,
            wikiUrl = null,
        ),
        CitationRef(
            key = "Bauer 2006",
            title = "Deceleration capacity of heart rate as a predictor of mortality after myocardial infarction: cohort study",
            year = 2006,
            url = "https://pubmed.ncbi.nlm.nih.gov/16714188/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Heart_rate_variability",
        ),
        CitationRef(
            key = "Ben-Dov 2007",
            title = "Predictors of all-cause mortality in clinical ambulatory monitoring: unique aspects of blood pressure during sleep",
            year = 2007,
            url = "https://pubmed.ncbi.nlm.nih.gov/17389258/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Ambulatory_blood_pressure_monitoring",
        ),
        CitationRef(
            key = "Benjamini & Hochberg 1995",
            title = "Controlling the False Discovery Rate: A Practical and Powerful Approach to Multiple Testing (Benjamini & Hochberg, 1995)",
            year = 1995,
            url = "https://www.math.tau.ac.il/~ybenja/MyPapers/benjamini_hochberg1995.pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/False_discovery_rate",
        ),
        CitationRef(
            key = "Bennet 2007",
            title = "Association of apolipoprotein E genotypes with lipid levels and coronary risk",
            year = 2007,
            url = "https://pubmed.ncbi.nlm.nih.gov/17878422/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Apolipoprotein_E",
        ),
        CitationRef(
            key = "Berry 2012",
            title = "Rules for scoring respiratory events in sleep: update of the 2007 AASM Manual for the Scoring of Sleep and Associated Events. Deliberations of the Sleep Apnea Definitions Task Force of the American Academy of Sleep Medicine",
            year = 2012,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC3459210/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Apnea%E2%80%93hypopnea_index",
        ),
        CitationRef(
            key = "Bianchi 2010",
            title = "Obstructive sleep apnea alters sleep stage transition dynamics",
            year = 2010,
            url = "https://journals.plos.org/plosone/article/file?id=10.1371/journal.pone.0011356&type=printable",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Sleep_cycle",
        ),
        CitationRef(
            key = "Boer 1984",
            title = "Estimated lean body mass as an index for normalization of body fluid volumes in humans",
            year = 1984,
            url = "https://pubmed.ncbi.nlm.nih.gov/6496691/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Lean_body_mass",
        ),
        CitationRef(
            key = "Boudreau 2013",
            title = "Circadian variation of heart rate variability across sleep stages",
            year = 2013,
            url = "https://journals.plos.org/plosone/article/file?id=10.1371/journal.pone.0082669&type=printable",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Heart_rate_variability",
        ),
        CitationRef(
            key = "Bourdon 2017",
            title = "Monitoring Athlete Training Loads: Consensus Statement",
            year = 2017,
            url = "https://pubmed.ncbi.nlm.nih.gov/28463642/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Sports_science",
        ),
        CitationRef(
            key = "Bowman 2021",
            title = "A method for characterizing daily physiology from widely used wearables",
            year = 2021,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC8462795/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Circadian_rhythm",
        ),
        CitationRef(
            key = "Box 1970",
            title = "Time Series Analysis: Forecasting and Control (Box & Jenkins, 1970)",
            year = 1970,
            url = "https://en.wikipedia.org/wiki/Box%E2%80%93Jenkins_method",
            kind = CitationSourceKind.WIKIPEDIA,
            wikiUrl = null,
        ),
        CitationRef(
            key = "Brage 2004",
            title = "Branched equation modeling of simultaneous accelerometry and heart rate monitoring improves estimate of directly measured physical activity energy expenditure",
            year = 2004,
            url = "https://pubmed.ncbi.nlm.nih.gov/12972441/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Heart_rate",
        ),
        CitationRef(
            key = "Buchheit 2014",
            title = "Monitoring training status with HR measures: do all roads lead to Rome?",
            year = 2014,
            url = "https://www.frontiersin.org/journals/physiology/articles/10.3389/fphys.2014.00073/pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Heart_rate_variability",
        ),
        CitationRef(
            key = "Bull 2020",
            title = "World Health Organization 2020 guidelines on physical activity and sedentary behaviour",
            year = 2020,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC7719906/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Physical_activity",
        ),
        CitationRef(
            key = "Carlsson 2009",
            title = "Manganese Superoxide Dismutase (SOD2) Val16Ala Polymorphism",
            year = 2009,
            url = "https://en.wikipedia.org/wiki/SOD2",
            kind = CitationSourceKind.WIKIPEDIA,
            wikiUrl = null,
        ),
        CitationRef(
            key = "Carskadon 2011",
            title = "Normal Human Sleep: An Overview (Carskadon & Dement, 2011)",
            year = 2011,
            url = "https://en.wikipedia.org/wiki/Sleep_cycle",
            kind = CitationSourceKind.WIKIPEDIA,
            wikiUrl = null,
        ),
        CitationRef(
            key = "Choi 2011",
            title = "Validation of accelerometer wear and nonwear time classification algorithm",
            year = 2011,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC3184184/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Actigraphy",
        ),
        CitationRef(
            key = "Chourpiliadis 2023",
            title = "Physiology, Respiratory Rate",
            year = 2023,
            url = "https://pubmed.ncbi.nlm.nih.gov/30725991/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Respiratory_rate",
        ),
        CitationRef(
            key = "Chung 2012",
            title = "Oxygen desaturation index from nocturnal oximetry: a sensitive and specific tool to detect sleep-disordered breathing in surgical patients",
            year = 2012,
            url = "https://pubmed.ncbi.nlm.nih.gov/22366847/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Pulse_oximetry",
        ),
        CitationRef(
            key = "Clarke 2009",
            title = "Genetic variants associated with Lp(a) lipoprotein level and coronary disease",
            year = 2009,
            url = "https://pubmed.ncbi.nlm.nih.gov/20032323/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Lipoprotein(a)",
        ),
        CitationRef(
            key = "ClinVar",
            title = "ClinVar: NCBI Public Archive of Genetic Variant Interpretations",
            year = null,
            url = "https://en.wikipedia.org/wiki/ClinVar",
            kind = CitationSourceKind.WIKIPEDIA,
            wikiUrl = null,
        ),
        CitationRef(
            key = "Cole 1992",
            title = "Automatic sleep/wake identification from wrist activity",
            year = 1992,
            url = "https://pubmed.ncbi.nlm.nih.gov/1455130/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Actigraphy",
        ),
        CitationRef(
            key = "Cornelissen 2014",
            title = "Cosinor-based rhythmometry",
            year = 2014,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC3991883/",
            kind = CitationSourceKind.PMC,
            wikiUrl = null,
        ),
        CitationRef(
            key = "Coyle & González-Alonso 2001",
            title = "Cardiovascular drift during prolonged exercise: new perspectives",
            year = 2001,
            url = "https://pubmed.ncbi.nlm.nih.gov/11337829/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Cardiovascular_drift",
        ),
        CitationRef(
            key = "Dashti 2019",
            title = "Genome-wide association study identifies genetic loci for self-reported habitual sleep duration supported by accelerometer-derived estimates",
            year = 2019,
            url = "https://www.nature.com/articles/s41467-019-08917-4.pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Sleep",
        ),
        CitationRef(
            key = "Deurenberg 1991",
            title = "Body mass index as a measure of body fatness: age- and sex-specific prediction formulas",
            year = 1991,
            url = "https://www.cambridge.org/core/services/aop-cambridge-core/content/view/9C03B18E1A0E4CDB0441644EE64D9AA2/S0007114591000193a.pdf/div-class-title-body-mass-index-as-a-measure-of-body-fatness-age-and-sex-specific-prediction-formulas-div.pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Body_fat_percentage",
        ),
        CitationRef(
            key = "Devine 1974",
            title = "Gentamicin Therapy and Ideal Body Weight Equation (Devine, 1974)",
            year = 1974,
            url = "https://en.wikipedia.org/wiki/Human_body_weight",
            kind = CitationSourceKind.WIKIPEDIA,
            wikiUrl = null,
        ),
        CitationRef(
            key = "Diaz 2017",
            title = "Patterns of Sedentary Behavior and Mortality in U.S. Middle-Aged and Older Adults: A National Cohort Study",
            year = 2017,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC5961729/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Sedentary_lifestyle",
        ),
        CitationRef(
            key = "Dijk 2009",
            title = "Regulation and functional correlates of slow wave sleep",
            year = 2009,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC2824213/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Slow-wave_sleep",
        ),
        CitationRef(
            key = "Efron 1993",
            title = "An Introduction to the Bootstrap (Efron & Tibshirani, 1993)",
            year = 1993,
            url = "https://en.wikipedia.org/wiki/Bootstrapping_(statistics)",
            kind = CitationSourceKind.WIKIPEDIA,
            wikiUrl = null,
        ),
        CitationRef(
            key = "Egan 2003",
            title = "The brain-derived neurotrophic factor val66met polymorphism and variation in human cortical morphology",
            year = 2003,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC6730170/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Brain-derived_neurotrophic_factor",
        ),
        CitationRef(
            key = "Eiberg 2008",
            title = "Blue eye color in humans may be caused by a perfectly associated founder mutation in a regulatory element located within the HERC2 gene inhibiting OCA2 expression",
            year = 2008,
            url = "https://pubmed.ncbi.nlm.nih.gov/18172690/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Eye_color",
        ),
        CitationRef(
            key = "FAO/WHO/UNU 2004",
            title = "Human Energy Requirements: Report of a Joint FAO/WHO/UNU Expert Consultation (2004)",
            year = 2004,
            url = "https://www.fao.org/4/y5686e/y5686e.pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Physical_activity_level",
        ),
        CitationRef(
            key = "Feder 1996",
            title = "A novel MHC class I-like gene is mutated in patients with hereditary haemochromatosis",
            year = 1996,
            url = "https://pubmed.ncbi.nlm.nih.gov/8696333/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/HFE_(gene)",
        ),
        CitationRef(
            key = "Feng 2023",
            title = "Associations of timing of physical activity with all-cause and cause-specific mortality in a prospective cohort study",
            year = 2023,
            url = "https://www.nature.com/articles/s41467-023-36546-5.pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Circadian_rhythm",
        ),
        CitationRef(
            key = "Fischer 2021",
            title = "Measuring sleep regularity: theoretical properties and practical usage of existing metrics",
            year = 2021,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC8503839/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Sleep",
        ),
        CitationRef(
            key = "Fisher 1921",
            title = "On the Probable Error of a Coefficient of Correlation Deduced from a Small Sample (Fisher, 1921)",
            year = 1921,
            url = "https://en.wikipedia.org/wiki/Fisher_transformation",
            kind = CitationSourceKind.WIKIPEDIA,
            wikiUrl = null,
        ),
        CitationRef(
            key = "Flatt & Esco 2016",
            title = "Evaluating Individual Training Adaptation With Smartphone-Derived Heart Rate Variability in a Collegiate Female Soccer Team",
            year = 2016,
            url = "https://pubmed.ncbi.nlm.nih.gov/26200192/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Heart_rate_variability",
        ),
        CitationRef(
            key = "Foster 1998",
            title = "Monitoring training in athletes with reference to overtraining syndrome",
            year = 1998,
            url = "https://pubmed.ncbi.nlm.nih.gov/9662690/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Overtraining",
        ),
        CitationRef(
            key = "Gabbett 2016",
            title = "The training-injury prevention paradox: should athletes be training smarter and harder?",
            year = 2016,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC4789704/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Sports_injury",
        ),
        CitationRef(
            key = "Gonzales 2023",
            title = "Resting heart rate is a population-level biomarker of cardiorespiratory fitness: The Fenland Study",
            year = 2023,
            url = "https://journals.plos.org/plosone/article/file?id=10.1371/journal.pone.0285272&type=printable",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Cardiorespiratory_fitness",
        ),
        CitationRef(
            key = "Gries & Brooks 1996",
            title = "Normal oxyhemoglobin saturation during sleep. How low does it go?",
            year = 1996,
            url = "https://pubmed.ncbi.nlm.nih.gov/8989066/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Oxygen_saturation_(medicine)",
        ),
        CitationRef(
            key = "Gronwald 2020",
            title = "Fractal Correlation Properties of Heart Rate Variability: A New Biomarker for Intensity Distribution in Endurance Exercise and Training Prescription?",
            year = 2020,
            url = "https://www.frontiersin.org/journals/physiology/articles/10.3389/fphys.2020.550572/pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Detrended_fluctuation_analysis",
        ),
        CitationRef(
            key = "Harding 2019",
            title = "The Temperature Dependence of Sleep",
            year = 2019,
            url = "https://www.frontiersin.org/journals/neuroscience/articles/10.3389/fnins.2019.00336/pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Thermoregulation",
        ),
        CitationRef(
            key = "Hariri 2009",
            title = "Impact of the tri-allelic serotonin transporter polymorphism on the white-matter tract connecting the amygdala and the prefrontal cortex",
            year = 2009,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC6665685/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Fatty_acid_amide_hydrolase",
        ),
        CitationRef(
            key = "Hedges 1981",
            title = "Distribution Theory for Glass's Estimator of Effect Size and Related Estimators (Hedges, 1981)",
            year = 1981,
            url = "https://en.wikipedia.org/wiki/Effect_size",
            kind = CitationSourceKind.WIKIPEDIA,
            wikiUrl = null,
        ),
        CitationRef(
            key = "Helgadottir 2007",
            title = "A common variant on chromosome 9p21 affects the risk of myocardial infarction",
            year = 2007,
            url = "https://pubmed.ncbi.nlm.nih.gov/17478679/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = null,
        ),
        CitationRef(
            key = "Herzig 2018",
            title = "Reproducibility of Heart Rate Variability Is Parameter and Sleep Stage Dependent",
            year = 2018,
            url = "https://www.frontiersin.org/journals/physiology/articles/10.3389/fphys.2017.01100/pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Heart_rate_variability",
        ),
        CitationRef(
            key = "Hirshkowitz 2015",
            title = "National Sleep Foundation's sleep time duration recommendations: methodology and results summary",
            year = 2015,
            url = "https://pubmed.ncbi.nlm.nih.gov/29073412/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Sleep",
        ),
        CitationRef(
            key = "IEEE 1139",
            title = "IEEE Std 1139: Definitions of Physical Quantities for Fundamental Frequency and Time Metrology",
            year = 2008,
            url = "https://en.wikipedia.org/wiki/Allan_variance",
            kind = CitationSourceKind.WIKIPEDIA,
            wikiUrl = null,
        ),
        CitationRef(
            key = "Impellizzeri 2019",
            title = "Internal and External Training Load: 15 Years On",
            year = 2019,
            url = "https://pubmed.ncbi.nlm.nih.gov/30614348/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Sports_science",
        ),
        CitationRef(
            key = "IPAQ 2003",
            title = "International physical activity questionnaire: 12-country reliability and validity",
            year = 2003,
            url = "https://pubmed.ncbi.nlm.nih.gov/12900694/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Physical_activity",
        ),
        CitationRef(
            key = "Jankowski 2017",
            title = "Social jet lag: Sleep-corrected formula",
            year = 2017,
            url = "https://pubmed.ncbi.nlm.nih.gov/28318321/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Social_jetlag",
        ),
        CitationRef(
            key = "Jiang 2018",
            title = "Genome-wide association study in 79,366 European-ancestry individuals informs the genetic architecture of 25-hydroxyvitamin D levels",
            year = 2018,
            url = "https://www.nature.com/articles/s41467-017-02662-2.pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Vitamin_D",
        ),
        CitationRef(
            key = "Johnson 2017",
            title = "Clinical Pharmacogenetics Implementation Consortium (CPIC) Guideline for Pharmacogenetics-Guided Warfarin Dosing: 2017 Update",
            year = 2017,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC5546947/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Warfarin",
        ),
        CitationRef(
            key = "Jones et al. 2019",
            title = "Genome-wide association analyses of chronotype in 697,828 individuals provides new insights into circadian rhythms in humans and links to disease",
            year = 2019,
            url = "https://www.nature.com/articles/s41467-018-08259-7.pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Chronotype",
        ),
        CitationRef(
            key = "Kaminsky 2015",
            title = "Reference Standards for Cardiorespiratory Fitness Measured With Cardiopulmonary Exercise Testing: Data From the Fitness Registry and the Importance of Exercise National Database",
            year = 2015,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC4919021/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/VO2_max",
        ),
        CitationRef(
            key = "Karjalainen 1986",
            title = "Fever and cardiac rhythm",
            year = 1986,
            url = "https://pubmed.ncbi.nlm.nih.gov/2424378/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Fever",
        ),
        CitationRef(
            key = "Karvonen 1957",
            title = "The effects of training on heart rate; a longitudinal study",
            year = 1957,
            url = "https://pubmed.ncbi.nlm.nih.gov/13470504/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Heart_rate#Karvonen_method",
        ),
        CitationRef(
            key = "Kellmann 2018",
            title = "Recovery and Performance in Sport: Consensus Statement",
            year = 2018,
            url = "https://pubmed.ncbi.nlm.nih.gov/29345524/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Athletic_training",
        ),
        CitationRef(
            key = "Kim 2003",
            title = "Positional cloning of the human quantitative trait locus underlying taste sensitivity to phenylthiocarbamide",
            year = 2003,
            url = "https://pubmed.ncbi.nlm.nih.gov/12595690/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/TAS2R38",
        ),
        CitationRef(
            key = "Kistler 1998",
            title = "Fingertip temperature as an indicator for sympathetic responses",
            year = 1998,
            url = "https://pubmed.ncbi.nlm.nih.gov/9641246/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Vasoconstriction",
        ),
        CitationRef(
            key = "Kitamura 2016",
            title = "Estimating individual optimal sleep duration and potential sleep debt",
            year = 2016,
            url = "https://www.nature.com/articles/srep35812.pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Sleep_debt",
        ),
        CitationRef(
            key = "Kiviniemi 2007",
            title = "Endurance training guided individually by daily heart rate variability measurements",
            year = 2007,
            url = "https://pubmed.ncbi.nlm.nih.gov/17849143/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Heart_rate_variability",
        ),
        CitationRef(
            key = "Kline 2014",
            title = "The bidirectional relationship between exercise and sleep: Implications for exercise adherence and sleep improvement",
            year = 2014,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC4341978/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Sleep",
        ),
        CitationRef(
            key = "Kräuchi 2007",
            title = "The thermophysiological cascade leading to sleep initiation in relation to phase of entrainment",
            year = 2007,
            url = "https://pubmed.ncbi.nlm.nih.gov/17764994/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Thermoregulation",
        ),
        CitationRef(
            key = "Lambert et al. 2021",
            title = "The Polygenic Score Catalog: an open database for reproducibility and systematic evaluation",
            year = 2021,
            url = "https://www.medrxiv.org/content/medrxiv/early/2020/05/23/2020.05.20.20108217.full.pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Polygenic_score",
        ),
        CitationRef(
            key = "Lambiase 2013",
            title = "Temporal relationships between physical activity and sleep in older women",
            year = 2013,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC3833970/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Sleep",
        ),
        CitationRef(
            key = "Lane et al. 2016",
            title = "Genome-wide association analysis identifies novel loci for chronotype in 100,420 individuals from the UK Biobank",
            year = 2016,
            url = "https://www.nature.com/articles/ncomms10889.pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Chronotype",
        ),
        CitationRef(
            key = "Lavie 1986",
            title = "Ultrashort sleep-waking schedule. III. 'Gates' and 'forbidden zones' for sleep",
            year = 1986,
            url = "https://pubmed.ncbi.nlm.nih.gov/2420557/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Circadian_rhythm",
        ),
        CitationRef(
            key = "Lee 2022",
            title = "Clinical Pharmacogenetics Implementation Consortium Guideline for CYP2C19 Genotype and Clopidogrel Therapy: 2022 Update",
            year = 2022,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC9287492/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/CYP2C19",
        ),
        CitationRef(
            key = "Liew 2015",
            title = "Methylenetetrahydrofolate reductase (MTHFR) C677T polymorphism: epidemiology, metabolism and the associated diseases",
            year = 2015,
            url = "https://pubmed.ncbi.nlm.nih.gov/25449138/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Methylenetetrahydrofolate_reductase",
        ),
        CitationRef(
            key = "Lipponen 2019",
            title = "A robust algorithm for heart rate variability time series artefact correction using novel beat classification",
            year = 2019,
            url = "https://pubmed.ncbi.nlm.nih.gov/31314618/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Heart_rate_variability",
        ),
        CitationRef(
            key = "Lomb 1976",
            title = "Least-Squares Frequency Analysis of Unequally Spaced Data (Lomb, 1976)",
            year = 1976,
            url = "https://articles.adsabs.harvard.edu/pdf/1976Ap%26SS..39..447L",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Least-squares_spectral_analysis",
        ),
        CitationRef(
            key = "Lovato 2010",
            title = "The effects of napping on cognitive functioning",
            year = 2010,
            url = "https://pubmed.ncbi.nlm.nih.gov/21075238/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Nap",
        ),
        CitationRef(
            key = "Ma et al. 2013",
            title = "The association of sport performance with ACE and ACTN3 genetic polymorphisms: a systematic review and meta-analysis",
            year = 2013,
            url = "https://journals.plos.org/plosone/article/file?id=10.1371/journal.pone.0054685&type=printable",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Alpha-actinin-3",
        ),
        CitationRef(
            key = "Maijala 2019",
            title = "Nocturnal finger skin temperature in menstrual cycle tracking: ambulatory pilot study using a wearable Oura ring",
            year = 2019,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC6883568/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Basal_body_temperature",
        ),
        CitationRef(
            key = "Mason 2022",
            title = "Detection of COVID-19 using multimodal data from a wearable device: results from the first TemPredict Study",
            year = 2022,
            url = "https://www.nature.com/articles/s41598-022-07314-0.pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Oura_Ring",
        ),
        CitationRef(
            key = "Meeusen 2013",
            title = "Prevention, diagnosis, and treatment of the overtraining syndrome: joint consensus statement of the European College of Sport Science and the American College of Sports Medicine",
            year = 2013,
            url = "https://pubmed.ncbi.nlm.nih.gov/23247672/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Overtraining",
        ),
        CitationRef(
            key = "Meyer-Lindenberg 2006",
            title = "Impact of complex genetic variation in COMT on human brain function",
            year = 2006,
            url = "https://pubmed.ncbi.nlm.nih.gov/16786032/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Catechol-O-methyltransferase",
        ),
        CitationRef(
            key = "Mifflin-St Jeor 1990",
            title = "A new predictive equation for resting energy expenditure in healthy individuals",
            year = 1990,
            url = "https://pubmed.ncbi.nlm.nih.gov/2305711/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Basal_metabolic_rate",
        ),
        CitationRef(
            key = "Migueles 2017",
            title = "Accelerometer Data Collection and Processing Criteria to Assess Physical Activity and Other Outcomes: A Systematic Review and Practical Considerations",
            year = 2017,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC6231536/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Actigraphy",
        ),
        CitationRef(
            key = "Miller 2020",
            title = "Analyzing changes in respiratory rate to predict the risk of COVID-19 infection",
            year = 2020,
            url = "https://journals.plos.org/plosone/article/file?id=10.1371/journal.pone.0243693&type=printable",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Respiratory_rate",
        ),
        CitationRef(
            key = "Mishra 2020",
            title = "Pre-symptomatic detection of COVID-19 from smartwatch data",
            year = 2020,
            url = "https://www.nature.com/articles/s41551-020-00640-6.pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Smartwatch",
        ),
        CitationRef(
            key = "Monk 2005",
            title = "The post-lunch dip in performance",
            year = 2005,
            url = "https://pubmed.ncbi.nlm.nih.gov/15892914/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Postprandial_somnolence",
        ),
        CitationRef(
            key = "Mosteller 1987",
            title = "Simplified calculation of body-surface area",
            year = 1987,
            url = "https://pubmed.ncbi.nlm.nih.gov/3657876/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Body_surface_area",
        ),
        CitationRef(
            key = "Natarajan 2021",
            title = "Measurement of respiratory rate using wearable devices and applications to COVID-19 detection",
            year = 2021,
            url = "https://www.nature.com/articles/s41746-021-00493-6.pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Respiratory_rate",
        ),
        CitationRef(
            key = "Nikbakhtian 2021",
            title = "Accelerometer-derived sleep onset timing and cardiovascular disease incidence: a UK Biobank cohort study",
            year = 2021,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC9708010/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Circadian_rhythm",
        ),
        CitationRef(
            key = "O'Brien 1988",
            title = "Dippers and non-dippers",
            year = 1988,
            url = "https://pubmed.ncbi.nlm.nih.gov/2899801/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Ambulatory_blood_pressure_monitoring",
        ),
        CitationRef(
            key = "Ohayon 2004",
            title = "Meta-analysis of quantitative sleep parameters from childhood to old age in healthy individuals: developing normative sleep values across the human lifespan",
            year = 2004,
            url = "https://pubmed.ncbi.nlm.nih.gov/15586779/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Sleep",
        ),
        CitationRef(
            key = "Ohayon 2017",
            title = "National Sleep Foundation's sleep quality recommendations: first report",
            year = 2017,
            url = "https://pubmed.ncbi.nlm.nih.gov/28346153/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Sleep",
        ),
        CitationRef(
            key = "Orphanidou 2015",
            title = "Signal-quality indices for the electrocardiogram and photoplethysmogram: derivation and applications to wireless monitoring",
            year = 2015,
            url = "https://ieeexplore.ieee.org/ielx7/6221020/7104199/06862843.pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Photoplethysmogram",
        ),
        CitationRef(
            key = "Ostchega 2011",
            title = "Resting Pulse Rate Reference Data for Children, Adolescents, and Adults: United States, 1999–2008 (CDC NHSR 41)",
            year = 2011,
            url = "https://www.cdc.gov/nchs/data/nhsr/nhsr041.pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Heart_rate",
        ),
        CitationRef(
            key = "Peng 1995",
            title = "Quantification of scaling exponents and crossover phenomena in nonstationary heartbeat time series",
            year = 1995,
            url = "https://pubmed.ncbi.nlm.nih.gov/11538314/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Detrended_fluctuation_analysis",
        ),
        CitationRef(
            key = "Phillips 2017",
            title = "Irregular sleep/wake patterns are associated with poorer academic performance and delayed circadian and sleep/wake timing",
            year = 2017,
            url = "https://www.nature.com/articles/s41598-017-03171-4.pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Sleep_hygiene",
        ),
        CitationRef(
            key = "Plett 2015",
            title = "Battery Management Systems, Volume 1: Battery Modeling (Plett, 2015)",
            year = 2015,
            url = "https://en.wikipedia.org/wiki/Battery_management_system",
            kind = CitationSourceKind.WIKIPEDIA,
            wikiUrl = null,
        ),
        CitationRef(
            key = "Plews 2012",
            title = "Heart rate variability in elite triathletes, is variation in variability the key to effective training? A case comparison",
            year = 2012,
            url = "https://pubmed.ncbi.nlm.nih.gov/22367011/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Heart_rate_variability",
        ),
        CitationRef(
            key = "Plews 2013",
            title = "Training adaptation and heart rate variability in elite endurance athletes: opening the door to effective monitoring",
            year = 2013,
            url = "https://pubmed.ncbi.nlm.nih.gov/23852425/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Heart_rate_variability",
        ),
        CitationRef(
            key = "Radin 2020",
            title = "Harnessing wearable device data to improve state-level real-time surveillance of influenza-like illness in the USA: a population-based study",
            year = 2020,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC8048388/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Wearable_technology",
        ),
        CitationRef(
            key = "Refinetti 2007",
            title = "Procedures for numerical analysis of circadian rhythms",
            year = 2007,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC3663600/",
            kind = CitationSourceKind.PMC,
            wikiUrl = null,
        ),
        CitationRef(
            key = "Roenneberg 2012",
            title = "Social jetlag and obesity",
            year = 2012,
            url = "https://pubmed.ncbi.nlm.nih.gov/22578422/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Chronotype",
        ),
        CitationRef(
            key = "Rowlands 2019",
            title = "Enhancing the value of accelerometer-assessed physical activity: meaningful visual comparisons of data-driven translational accelerometer metrics",
            year = 2019,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC6895365/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Actigraphy",
        ),
        CitationRef(
            key = "Sadeh 2011",
            title = "The role and validity of actigraphy in sleep medicine: an update",
            year = 2011,
            url = "https://pubmed.ncbi.nlm.nih.gov/21237680/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Actigraphy",
        ),
        CitationRef(
            key = "Saint-Maurice 2020",
            title = "Association of Daily Step Count and Step Intensity With Mortality Among US Adults",
            year = 2020,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC7093766/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Pedometer",
        ),
        CitationRef(
            key = "Shaffer & Ginsberg 2017",
            title = "An Overview of Heart Rate Variability Metrics and Norms",
            year = 2017,
            url = "https://www.frontiersin.org/journals/public-health/articles/10.3389/fpubh.2017.00258/pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Heart_rate_variability",
        ),
        CitationRef(
            key = "Sherry et al. 2001",
            title = "dbSNP: the NCBI database of genetic variation",
            year = 2001,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC29783/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/DbSNP",
        ),
        CitationRef(
            key = "Silva 2020",
            title = "Glutathione S-Transferases (GSTP1) and Cellular Oxidative Stress Defense",
            year = 2020,
            url = "https://en.wikipedia.org/wiki/Glutathione_S-transferase",
            kind = CitationSourceKind.WIKIPEDIA,
            wikiUrl = null,
        ),
        CitationRef(
            key = "SNPedia",
            title = "SNPedia: Community Curated Human Genetics Reference",
            year = null,
            url = "https://en.wikipedia.org/wiki/SNPedia",
            kind = CitationSourceKind.WIKIPEDIA,
            wikiUrl = null,
        ),
        CitationRef(
            key = "Spathis 2022",
            title = "Longitudinal cardio-respiratory fitness prediction through wearables in free-living environments",
            year = 2022,
            url = "https://www.nature.com/articles/s41746-022-00719-1.pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Cardiorespiratory_fitness",
        ),
        CitationRef(
            key = "Spearman 1904",
            title = "The Proof and Measurement of Association Between Two Things (Spearman, 1904)",
            year = 1904,
            url = "https://en.wikipedia.org/wiki/Spearman's_rank_correlation_coefficient",
            kind = CitationSourceKind.WIKIPEDIA,
            wikiUrl = null,
        ),
        CitationRef(
            key = "Stamatakis 2022",
            title = "Association of wearable device-measured vigorous intermittent lifestyle physical activity with mortality",
            year = 2022,
            url = "https://www.nature.com/articles/s41591-022-02100-x.pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/High-intensity_interval_training",
        ),
        CitationRef(
            key = "Stanley 2013",
            title = "Cardiac parasympathetic reactivation following exercise: implications for training prescription",
            year = 2013,
            url = "https://pubmed.ncbi.nlm.nih.gov/23912805/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Heart_rate_variability",
        ),
        CitationRef(
            key = "Swihart 2008",
            title = "Characterizing sleep structure using the hypnogram",
            year = 2008,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC2542492/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Hypnogram",
        ),
        CitationRef(
            key = "Tanaka 2001",
            title = "Age-predicted maximal heart rate revisited",
            year = 2001,
            url = "https://pubmed.ncbi.nlm.nih.gov/11153730/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Heart_rate#Maximum_heart_rate",
        ),
        CitationRef(
            key = "Task Force 1996",
            title = "Heart rate variability. Standards of measurement, physiological interpretation, and clinical use. Task Force of the European Society of Cardiology and the North American Society of Pacing and Electrophysiology",
            year = 1996,
            url = "https://pubmed.ncbi.nlm.nih.gov/8737210/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Heart_rate_variability",
        ),
        CitationRef(
            key = "Tremblay 2017",
            title = "Sedentary Behavior Research Network (SBRN) - Terminology Consensus Project process and outcome",
            year = 2017,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC5466781/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Sedentary_lifestyle",
        ),
        CitationRef(
            key = "Trinder 2001",
            title = "Autonomic activity during human sleep as a function of time and sleep stage",
            year = 2001,
            url = "https://pubmed.ncbi.nlm.nih.gov/11903855/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Sleep",
        ),
        CitationRef(
            key = "Troiano 2008",
            title = "Physical activity in the United States measured by accelerometer",
            year = 2008,
            url = "https://pubmed.ncbi.nlm.nih.gov/18091006/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Actigraphy",
        ),
        CitationRef(
            key = "Tudor-Locke 2011",
            title = "How many steps/day are enough? For adults",
            year = 2011,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC3197470/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Pedometer",
        ),
        CitationRef(
            key = "Van Someren 1999",
            title = "Bright light therapy: improved sensitivity to its effects on rest-activity rhythms in Alzheimer patients by application of nonparametric methods",
            year = 1999,
            url = "https://pubmed.ncbi.nlm.nih.gov/10442243/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Circadian_rhythm",
        ),
        CitationRef(
            key = "Verkuil 2016",
            title = "Prolonged Non-metabolic Heart Rate Variability Reduction as a Physiological Marker of Psychological Stress in Daily Life",
            year = 2016,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC5054058/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Psychological_stress",
        ),
        CitationRef(
            key = "Watson 1980",
            title = "Total body water volumes for adult males and females estimated from simple anthropometric measurements",
            year = 1980,
            url = "https://pubmed.ncbi.nlm.nih.gov/6986753/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Body_water",
        ),
        CitationRef(
            key = "Watson 2015",
            title = "Recommended Amount of Sleep for a Healthy Adult: A Joint Consensus Statement of the American Academy of Sleep Medicine and Sleep Research Society",
            year = 2015,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC4434546/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Sleep",
        ),
        CitationRef(
            key = "Werner 2015",
            title = "High cardiac vagal control is related to better subjective and objective sleep quality",
            year = 2015,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC4364614/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Heart_rate_variability",
        ),
        CitationRef(
            key = "WHO 2000",
            title = "Obesity: preventing and managing the global epidemic. Report of a WHO consultation",
            year = 2000,
            url = "https://pubmed.ncbi.nlm.nih.gov/11234459/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Body_mass_index",
        ),
        CitationRef(
            key = "Williams 2017",
            title = "Better Way to Determine the Acute:Chronic Workload Ratio (Williams et al., 2017)",
            year = 2017,
            url = "https://en.wikipedia.org/wiki/Sports_science",
            kind = CitationSourceKind.WIKIPEDIA,
            wikiUrl = null,
        ),
        CitationRef(
            key = "Windred 2024",
            title = "Sleep regularity is a stronger predictor of mortality risk than sleep duration: A prospective cohort study",
            year = 2024,
            url = "https://pmc.ncbi.nlm.nih.gov/articles/PMC10782501/",
            kind = CitationSourceKind.PMC,
            wikiUrl = "https://en.wikipedia.org/wiki/Sleep_hygiene",
        ),
        CitationRef(
            key = "Witting 1990",
            title = "Alterations in the circadian rest-activity rhythm in aging and Alzheimer's disease",
            year = 1990,
            url = "https://pubmed.ncbi.nlm.nih.gov/2322616/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Circadian_rhythm",
        ),
        CitationRef(
            key = "Wittmann 2006",
            title = "Social jetlag: misalignment of biological and social time",
            year = 2006,
            url = "https://pubmed.ncbi.nlm.nih.gov/16687322/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/Social_jetlag",
        ),
        CitationRef(
            key = "WTCCC 2007",
            title = "Genome-wide association study of 14,000 cases of seven common diseases and 3,000 shared controls",
            year = 2007,
            url = "https://www.nature.com/articles/nature05911.pdf",
            kind = CitationSourceKind.PDF,
            wikiUrl = "https://en.wikipedia.org/wiki/Wellcome_Trust_Case_Control_Consortium",
        ),
        CitationRef(
            key = "Yoshiura 2006",
            title = "A SNP in the ABCC11 gene is the determinant of human earwax type",
            year = 2006,
            url = "https://pubmed.ncbi.nlm.nih.gov/16444273/",
            kind = CitationSourceKind.PUBMED,
            wikiUrl = "https://en.wikipedia.org/wiki/ABCC11",
        ),
    )

    private val byNormalizedKey: Map<String, CitationRef> = buildMap {
        for (ref in all) {
            put(normalizeKey(ref.key), ref)
        }
        // Common shorthand aliases
        val aliases = mapOf(
            "krauchi 2007" to "Kräuchi 2007",
            "task force" to "Task Force 1996",
            "benjamini 1995" to "Benjamini & Hochberg 1995",
            "allen 2006" to "Allen & Coggan 2006",
            "coggan 2006" to "Allen & Coggan 2006",
            "flatt 2016" to "Flatt & Esco 2016",
            "gries 1996" to "Gries & Brooks 1996",
            "sherry 2001" to "Sherry et al. 2001",
            "jones 2019" to "Jones et al. 2019",
            "lane 2016" to "Lane et al. 2016",
            "lambert 2021" to "Lambert et al. 2021",
            "ma 2013" to "Ma et al. 2013",
            "mifflin 1990" to "Mifflin-St Jeor 1990",
            "coyle 2001" to "Coyle & González-Alonso 2001",
            "shaffer 2017" to "Shaffer & Ginsberg 2017",
        )
        for ((alias, target) in aliases) {
            val found = all.firstOrNull { it.key == target }
            if (found != null) put(normalizeKey(alias), found)
        }
    }

    /** Returns true when [citationText] is a descriptive telemetry tag rather than a paper citation. */
    fun isNonStudyTag(citationText: String?): Boolean {
        val norm = normalizeKey(citationText ?: return true)
        return norm.isEmpty() || norm in NON_STUDY_TAGS
    }

    /** Look up a single study citation key (case- and diacritic-insensitive). */
    fun lookup(token: String): CitationRef? = byNormalizedKey[normalizeKey(token)]

    /**
     * Parses a card's `citation` string (including compound strings delimited by `·`, `/`, `;`,
     * or parenthesized lists like `CPIC (Lee 2022, Johnson 2017)`) into ordered, deduplicated
     * verified [CitationRef] entries.
     */
    fun resolveAll(citationText: String?): List<CitationRef> {
        if (citationText.isNullOrBlank() || isNonStudyTag(citationText)) return emptyList()

        // Try exact full-string match first (handles tokens containing "/" like "FAO/WHO/UNU 2004").
        lookup(citationText)?.let { return listOf(it) }

        val out = LinkedHashMap<String, CitationRef>()
        for (tok in splitCitationTokens(citationText)) {
            lookup(tok)?.let { ref -> out.putIfAbsent(ref.key, ref) }
        }
        return out.values.toList()
    }

    /**
     * Returns any individual citation tokens in [citationText] that failed to resolve in [all].
     * Used by unit tests to ensure no card ever ships an unlinked or misspelled study citation.
     */
    fun unresolvedTokens(citationText: String?): List<String> {
        if (citationText.isNullOrBlank() || isNonStudyTag(citationText)) return emptyList()
        if (lookup(citationText) != null) return emptyList()
        return splitCitationTokens(citationText).filter { lookup(it) == null }
    }

    internal fun splitCitationTokens(raw: String): List<String> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        // Handle "CPIC (Lee 2022, Johnson 2017)" -> extract inner comma-separated citations
        val parenMatch = Regex("""^[A-Za-z0-9.\s]+\(([^)]+)\)$""").matchEntire(trimmed)
        if (parenMatch != null) {
            return parenMatch.groupValues[1]
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
        }
        // Protect known tokens with internal slashes
        val protected = trimmed.replace("FAO/WHO/UNU 2004", "FAO_WHO_UNU_2004")
        return protected
            .split(Regex("""\s*[·/;]\s*"""))
            .map { it.trim().replace("FAO_WHO_UNU_2004", "FAO/WHO/UNU 2004") }
            .filter { it.isNotEmpty() }
    }

    internal fun normalizeKey(raw: String): String {
        val decomposed = Normalizer.normalize(raw.trim(), Normalizer.Form.NFD)
        val ascii = decomposed.replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
        return ascii.lowercase(Locale.US).replace(Regex("""\s+"""), " ")
    }
}

