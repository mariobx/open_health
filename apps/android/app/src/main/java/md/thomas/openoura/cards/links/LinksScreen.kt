package md.thomas.openoura.cards.links

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DomainCardEntry
import md.thomas.openoura.cards.core.DomainScreen

private val LINKS_SECTIONS = listOf("Overview", "Drivers", "Experiments", "Dynamics")

/**
 * Links domain screen: 13 cross-metric cards organized into Overview, Drivers, Experiments,
 * and Dynamics. Every card analyzes relationships between two or more distinct metrics.
 */
@Composable
fun LinksScreen(ctx: CardContext, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val bundle = remember(ctx) { buildLinksBundle(ctx) }

    val cards = listOf(
        // Overview
        DomainCardEntry("links_strongest", "Overview") {
            StrongestLinksCard(bundle.strongestLinks)
        },
        DomainCardEntry("links_matrix", "Overview") {
            CorrelationMatrixCard(bundle.correlationMatrix)
        },
        // Drivers
        DomainCardEntry("links_activity_recovery", "Drivers") {
            ActivityRecoveryCard(bundle.activityToRecovery)
        },
        DomainCardEntry("links_activity_sleep", "Drivers") {
            ActivitySleepCard(bundle.activityToSleep)
        },
        DomainCardEntry("links_bedtime_recovery", "Drivers") {
            BedtimeRecoveryCard(bundle.bedtimeToRecovery)
        },
        DomainCardEntry("links_sleep_next_activity", "Drivers") {
            SleepNextActivityCard(bundle.sleepToNextActivity)
        },
        DomainCardEntry("links_thermal_cardiac", "Drivers") {
            ThermalCardiacCard(bundle.thermalCardiac)
        },
        // Experiments (N-of-1)
        DomainCardEntry("links_exp_activity", "Experiments") {
            ActivityExperimentCard(bundle.activityExperiment)
        },
        DomainCardEntry("links_exp_bedtime", "Experiments") {
            BedtimeExperimentCard(bundle.bedtimeExperiment)
        },
        DomainCardEntry("links_exp_sleep_threshold", "Experiments") {
            SleepThresholdExperimentCard(bundle.sleepThresholdExperiment)
        },
        // Dynamics (Day-1 Intraday + Temporal Lags)
        DomainCardEntry("links_live_hr_motion", "Dynamics") {
            LiveHrMotionCard(bundle.liveHrMotion)
        },
        DomainCardEntry("links_live_hr_temp", "Dynamics") {
            LiveHrTempCard(bundle.liveHrTemp)
        },
        DomainCardEntry("links_lag_explorer", "Dynamics") {
            LagExplorerCard(bundle.lagExplorer)
        },
    )

    DomainScreen(
        domain = DataDomain.LINKS,
        sections = LINKS_SECTIONS,
        cards = cards,
        onBack = onBack,
        modifier = modifier,
    )
}
