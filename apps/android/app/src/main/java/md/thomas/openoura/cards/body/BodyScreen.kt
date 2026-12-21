package md.thomas.openoura.cards.body

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DomainCardEntry
import md.thomas.openoura.cards.core.DomainScreen
import md.thomas.openoura.cards.core.WidgetMetadataBatchB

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
    // Temperature (5 cards, first 2 live on Day 1)
    DomainCardEntry("body_live_skin_temp", SECTION_TEMPERATURE) {
        LiveSkinTempCard(
            data = remember(ctx.telemetry.tempsC, ctx.nowUnix) { computeLiveSkinTemp(ctx.telemetry.tempsC, ctx.nowUnix) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("body:body_live_skin_temp", ctx) },
        )
    },
    DomainCardEntry("body_raw_thermal_trace", SECTION_TEMPERATURE) {
        RawThermalTraceCard(
            data = remember(ctx.telemetry.tempsC) { buildRawThermalCardData(ctx.telemetry.tempsC) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("body:body_raw_thermal_trace", ctx) },
        )
    },
    DomainCardEntry("body_nightly_temp_deviation", SECTION_TEMPERATURE) {
        NightlyTempDeviationCard(
            data = remember(ctx.summary) { computeNightlyTempDeviation(ctx.summary) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("body:body_nightly_temp_deviation", ctx) },
        )
    },
    DomainCardEntry("body_thermal_stability", SECTION_TEMPERATURE) {
        ThermalStabilityCard(
            data = remember(ctx.summary) { computeThermalStability(ctx.summary) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("body:body_thermal_stability", ctx) },
        )
    },
    DomainCardEntry("body_overnight_temp_curve", SECTION_TEMPERATURE) {
        OvernightTempCurveCard(
            data = remember(ctx.summary) { computeOvernightTempCurve(ctx.summary) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("body:body_overnight_temp_curve", ctx) },
        )
    },
    // Breathing (2 cards)
    DomainCardEntry("body_respiratory_rate", SECTION_BREATHING) {
        NocturnalBreathRateCard(
            data = remember(ctx.summary) { computeRespiratoryRate(ctx.summary) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("body:body_respiratory_rate", ctx) },
        )
    },
    DomainCardEntry("body_respiratory_stability", SECTION_BREATHING) {
        BreathRateStabilityCard(
            data = remember(ctx.summary) { computeRespiratoryStability(ctx.summary) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("body:body_respiratory_stability", ctx) },
        )
    },
    // Oxygen (2 cards)
    DomainCardEntry("body_spo2_summary", SECTION_OXYGEN) {
        BloodOxygenSummaryCard(
            data = remember(ctx.summary) { computeBloodOxygenSummary(ctx.summary) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("body:body_spo2_summary", ctx) },
        )
    },
    DomainCardEntry("body_spo2_dips", SECTION_OXYGEN) {
        OvernightOxygenDipsCard(
            data = remember(ctx.summary) { computeOvernightOxygenDips(ctx.summary) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("body:body_spo2_dips", ctx) },
        )
    },
    // Symptoms (1 card)
    DomainCardEntry("body_symptom_radar", SECTION_SYMPTOMS) {
        SymptomRadarCard(
            data = remember(ctx.summary) { computeSymptomRadarSummary(ctx.summary) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("body:body_symptom_radar", ctx) },
        )
    },
    // Build (3 cards, all live on Day 1 when profile is set)
    DomainCardEntry("body_mass_range", SECTION_BUILD) {
        BodyMassRangeCard(
            data = remember(ctx.summary.profile) { computeBodyMassRange(ctx.summary.profile) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("body:body_mass_range", ctx) },
        )
    },
    DomainCardEntry("body_resting_metabolism", SECTION_BUILD) {
        RestingMetabolismCard(
            data = remember(ctx.summary.profile) { computeRestingMetabolism(ctx.summary.profile) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("body:body_resting_metabolism", ctx) },
        )
    },
    DomainCardEntry("body_compartments", SECTION_BUILD) {
        BodyCompartmentsCard(
            data = remember(ctx.summary.profile) { computeBodyCompartments(ctx.summary.profile) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchB.buildInspectorSeries("body:body_compartments", ctx) },
        )
    },
)

/**
 * Body domain screen: non cardiac body state signals (skin temperature, nocturnal respiration,
 * blood oxygen, Symptom Radar, and profile body metrics).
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
