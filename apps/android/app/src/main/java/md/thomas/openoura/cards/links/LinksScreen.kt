package md.thomas.openoura.cards.links

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DomainCardEntry
import md.thomas.openoura.cards.core.DomainScreen

private val LINKS_SECTIONS = listOf("Overview", "Drivers", "Experiments", "Dynamics")

/** Builds all 13 Links domain card entries lazily (each card computes only when composed). */
fun buildLinksCardEntries(ctx: CardContext): List<DomainCardEntry> = listOf(
    // Overview
    DomainCardEntry("links_strongest", "Overview") {
        StrongestLinksCard(remember(ctx.summary) { buildStrongestLinks(ctx.summary) })
    },
    DomainCardEntry("links_matrix", "Overview") {
        CorrelationMatrixCard(remember(ctx.summary) { buildCorrelationMatrix(ctx.summary) })
    },
    // Drivers
    DomainCardEntry("links_activity_recovery", "Drivers") {
        ActivityRecoveryCard(remember(ctx.summary) { buildActivityToRecovery(ctx.summary) })
    },
    DomainCardEntry("links_activity_sleep", "Drivers") {
        ActivitySleepCard(remember(ctx.summary) { buildActivityToSleep(ctx.summary) })
    },
    DomainCardEntry("links_bedtime_recovery", "Drivers") {
        BedtimeRecoveryCard(remember(ctx.summary) { buildBedtimeToRecovery(ctx.summary) })
    },
    DomainCardEntry("links_sleep_next_activity", "Drivers") {
        SleepNextActivityCard(remember(ctx.summary) { buildSleepToNextActivity(ctx.summary) })
    },
    DomainCardEntry("links_thermal_cardiac", "Drivers") {
        ThermalCardiacCard(remember(ctx.summary) { buildThermalCardiacCoupling(ctx.summary) })
    },
    // Experiments (N-of-1)
    DomainCardEntry("links_exp_activity", "Experiments") {
        ActivityExperimentCard(remember(ctx.summary) { buildActivityRecoveryExperiment(ctx.summary) })
    },
    DomainCardEntry("links_exp_bedtime", "Experiments") {
        BedtimeExperimentCard(remember(ctx.summary) { buildBedtimeRecoveryExperiment(ctx.summary) })
    },
    DomainCardEntry("links_exp_sleep_threshold", "Experiments") {
        SleepThresholdExperimentCard(remember(ctx.summary) { buildSleepThresholdExperiment(ctx.summary) })
    },
    // Dynamics (Day-1 Intraday + Temporal Lags)
    DomainCardEntry("links_live_hr_motion", "Dynamics") {
        LiveHrMotionCard(remember(ctx) { buildLiveHrMotionCoupling(ctx) })
    },
    DomainCardEntry("links_live_hr_temp", "Dynamics") {
        LiveHrTempCard(remember(ctx) { buildLiveHrTempCoupling(ctx) })
    },
    DomainCardEntry("links_lag_explorer", "Dynamics") {
        LagExplorerCard(remember(ctx.summary) { buildLagExplorer(ctx.summary) })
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
