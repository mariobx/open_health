package md.thomas.openoura.cards.body

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DomainCardEntry
import md.thomas.openoura.cards.core.DomainScreen
import md.thomas.openoura.cards.core.SummaryAllTimeSeries
import md.thomas.openoura.trends.TrendMetric

private const val SECTION_TEMPERATURE = "Temperature"
private const val SECTION_BREATHING = "Breathing"
private const val SECTION_OXYGEN = "Oxygen"
private const val SECTION_SYMPTOMS = "Symptoms"
private const val SECTION_BUILD = "Build"

private val BODY_SECTIONS = listOf(
    SECTION_TEMPERATURE,
    SECTION_BREATHING,
    SECTION_OXYGEN,
    SECTION_SYMPTOMS,
    SECTION_BUILD,
)

/** Builds all 13 Body domain card entries lazily (each card computes only when composed). */
fun buildBodyCardEntries(ctx: CardContext): List<DomainCardEntry> = listOf(
    // Temperature (5 cards — first 2 live on Day 1)
    DomainCardEntry("body_live_skin_temp", SECTION_TEMPERATURE) {
        LiveSkinTempCard(remember(ctx.telemetry.tempsC, ctx.nowUnix) { computeLiveSkinTemp(ctx.telemetry.tempsC, ctx.nowUnix) })
    },
    DomainCardEntry("body_raw_thermal_trace", SECTION_TEMPERATURE) {
        RawThermalTraceCard(remember(ctx.telemetry.tempsC) { buildRawThermalCardData(ctx.telemetry.tempsC) })
    },
    DomainCardEntry("body_nightly_temp_deviation", SECTION_TEMPERATURE) {
        NightlyTempDeviationCard(
            data = remember(ctx.summary) { computeNightlyTempDeviation(ctx.summary) },
            allTimeSeries = remember(ctx.summary) { SummaryAllTimeSeries.forTrend(ctx.summary, TrendMetric.SKIN_TEMP) },
        )
    },
    DomainCardEntry("body_thermal_stability", SECTION_TEMPERATURE) {
        ThermalStabilityCard(remember(ctx.summary) { computeThermalStability(ctx.summary) })
    },
    DomainCardEntry("body_overnight_temp_curve", SECTION_TEMPERATURE) {
        OvernightTempCurveCard(remember(ctx.summary) { computeOvernightTempCurve(ctx.summary) })
    },
    // Breathing (2 cards)
    DomainCardEntry("body_respiratory_rate", SECTION_BREATHING) {
        NocturnalBreathRateCard(
            data = remember(ctx.summary) { computeRespiratoryRate(ctx.summary) },
            allTimeSeries = remember(ctx.summary) { SummaryAllTimeSeries.breathRate(ctx.summary) },
        )
    },
    DomainCardEntry("body_respiratory_stability", SECTION_BREATHING) {
        BreathRateStabilityCard(remember(ctx.summary) { computeRespiratoryStability(ctx.summary) })
    },
    // Oxygen (2 cards)
    DomainCardEntry("body_spo2_summary", SECTION_OXYGEN) {
        BloodOxygenSummaryCard(
            data = remember(ctx.summary) { computeBloodOxygenSummary(ctx.summary) },
            allTimeSeries = remember(ctx.summary) { SummaryAllTimeSeries.forTrend(ctx.summary, TrendMetric.BLOOD_OXYGEN) },
        )
    },
    DomainCardEntry("body_spo2_dips", SECTION_OXYGEN) {
        OvernightOxygenDipsCard(remember(ctx.summary) { computeOvernightOxygenDips(ctx.summary) })
    },
    // Symptoms (1 card)
    DomainCardEntry("body_symptom_radar", SECTION_SYMPTOMS) {
        SymptomRadarCard(remember(ctx.summary) { computeSymptomRadarSummary(ctx.summary) })
    },
    // Build (3 cards — all live on Day 1 when profile is set)
    DomainCardEntry("body_mass_range", SECTION_BUILD) {
        BodyMassRangeCard(remember(ctx.summary.profile) { computeBodyMassRange(ctx.summary.profile) })
    },
    DomainCardEntry("body_resting_metabolism", SECTION_BUILD) {
        RestingMetabolismCard(remember(ctx.summary.profile) { computeRestingMetabolism(ctx.summary.profile) })
    },
    DomainCardEntry("body_compartments", SECTION_BUILD) {
        BodyCompartmentsCard(remember(ctx.summary.profile) { computeBodyCompartments(ctx.summary.profile) })
    },
)

/**
 * Body domain screen: non-cardiac body state signals (skin temperature, nocturnal respiration,
 * blood oxygen, Symptom Radar, and clinical profile anthropometrics).
 */
@Composable
fun BodyScreen(ctx: CardContext, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val cards = remember(ctx) { buildBodyCardEntries(ctx) }
    DomainScreen(
        domain = DataDomain.BODY,
        sections = BODY_SECTIONS,
        cards = cards,
        onBack = onBack,
        modifier = modifier,
    )
}
