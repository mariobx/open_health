package md.thomas.openoura.cards.links

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DomainCardEntry
import md.thomas.openoura.cards.core.DomainScreen
import md.thomas.openoura.cards.core.WidgetMetadataBatchC

private val LINKS_SECTIONS = listOf("Overview", "Drivers", "Experiments", "Dynamics")

/** Builds all 13 Links domain card entries lazily (each card computes only when composed). */
fun buildLinksCardEntries(ctx: CardContext): List<DomainCardEntry> = listOf(
    // Overview
    DomainCardEntry("links_strongest", "Overview") {
        StrongestLinksCard(
            result = remember(ctx.summary) { buildStrongestLinks(ctx.summary) },
            allTimeSeries = remember(ctx.summary) { WidgetMetadataBatchC.buildInspectorSeries("links:links_strongest", ctx) },
        )
    },
    DomainCardEntry("links_matrix", "Overview") {
        CorrelationMatrixCard(
            result = remember(ctx.summary) { buildCorrelationMatrix(ctx.summary) },
            allTimeSeries = remember(ctx.summary) { WidgetMetadataBatchC.buildInspectorSeries("links:links_matrix", ctx) },
        )
    },
    // Drivers
    DomainCardEntry("links_activity_recovery", "Drivers") {
        ActivityRecoveryCard(
            result = remember(ctx.summary) { buildActivityToRecovery(ctx.summary) },
            allTimeSeries = remember(ctx.summary) { WidgetMetadataBatchC.buildInspectorSeries("links:links_activity_recovery", ctx) },
        )
    },
    DomainCardEntry("links_activity_sleep", "Drivers") {
        ActivitySleepCard(
            result = remember(ctx.summary) { buildActivityToSleep(ctx.summary) },
            allTimeSeries = remember(ctx.summary) { WidgetMetadataBatchC.buildInspectorSeries("links:links_activity_sleep", ctx) },
        )
    },
    DomainCardEntry("links_bedtime_recovery", "Drivers") {
        BedtimeRecoveryCard(
            result = remember(ctx.summary) { buildBedtimeToRecovery(ctx.summary) },
            allTimeSeries = remember(ctx.summary) { WidgetMetadataBatchC.buildInspectorSeries("links:links_bedtime_recovery", ctx) },
        )
    },
    DomainCardEntry("links_sleep_next_activity", "Drivers") {
        SleepNextActivityCard(
            result = remember(ctx.summary) { buildSleepToNextActivity(ctx.summary) },
            allTimeSeries = remember(ctx.summary) { WidgetMetadataBatchC.buildInspectorSeries("links:links_sleep_next_activity", ctx) },
        )
    },
    DomainCardEntry("links_thermal_cardiac", "Drivers") {
        ThermalCardiacCard(
            result = remember(ctx.summary) { buildThermalCardiacCoupling(ctx.summary) },
            allTimeSeries = remember(ctx.summary) { WidgetMetadataBatchC.buildInspectorSeries("links:links_thermal_cardiac", ctx) },
        )
    },
    // Experiments (N of 1)
    DomainCardEntry("links_exp_activity", "Experiments") {
        ActivityExperimentCard(
            result = remember(ctx.summary) { buildActivityRecoveryExperiment(ctx.summary) },
            allTimeSeries = remember(ctx.summary) { WidgetMetadataBatchC.buildInspectorSeries("links:links_exp_activity", ctx) },
        )
    },
    DomainCardEntry("links_exp_bedtime", "Experiments") {
        BedtimeExperimentCard(
            result = remember(ctx.summary) { buildBedtimeRecoveryExperiment(ctx.summary) },
            allTimeSeries = remember(ctx.summary) { WidgetMetadataBatchC.buildInspectorSeries("links:links_exp_bedtime", ctx) },
        )
    },
    DomainCardEntry("links_exp_sleep_threshold", "Experiments") {
        SleepThresholdExperimentCard(
            result = remember(ctx.summary) { buildSleepThresholdExperiment(ctx.summary) },
            allTimeSeries = remember(ctx.summary) { WidgetMetadataBatchC.buildInspectorSeries("links:links_exp_sleep_threshold", ctx) },
        )
    },
    // Dynamics (Day 1 Intraday + Temporal Lags)
    DomainCardEntry("links_live_hr_motion", "Dynamics") {
        LiveHrMotionCard(
            result = remember(ctx) { buildLiveHrMotionCoupling(ctx) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchC.buildInspectorSeries("links:links_live_hr_motion", ctx) },
        )
    },
    DomainCardEntry("links_live_hr_temp", "Dynamics") {
        LiveHrTempCard(
            result = remember(ctx) { buildLiveHrTempCoupling(ctx) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchC.buildInspectorSeries("links:links_live_hr_temp", ctx) },
        )
    },
    DomainCardEntry("links_lag_explorer", "Dynamics") {
        LagExplorerCard(
            result = remember(ctx.summary) { buildLagExplorer(ctx.summary) },
            allTimeSeries = remember(ctx.summary) { WidgetMetadataBatchC.buildInspectorSeries("links:links_lag_explorer", ctx) },
        )
    },
) + buildExtraLinksCards(ctx)

/**
 * Links domain screen: 15 cross-metric cards organized into Overview, Drivers, Experiments,
 * and Dynamics. Every card analyzes relationships between two or more distinct metrics.
 */
@Composable
fun LinksScreen(ctx: CardContext, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val cards = remember(ctx) { buildLinksCardEntries(ctx) }
    DomainScreen(
        domain = DataDomain.LINKS,
        sections = LINKS_SECTIONS,
        cards = cards,
        onBack = onBack,
        modifier = modifier,
    )
}
