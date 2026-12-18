package md.thomas.openoura.cards.activity

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DomainCardEntry
import md.thomas.openoura.cards.core.DomainScreen

private const val SECTION_LIVE = "Live"
private const val SECTION_VOLUME = "Volume"
private const val SECTION_INTENSITY = "Intensity"
private const val SECTION_BOUTS = "Bouts"

private val ACTIVITY_SECTIONS = listOf(
    SECTION_LIVE,
    SECTION_VOLUME,
    SECTION_INTENSITY,
    SECTION_BOUTS,
)

/** Builds all 13 Activity domain card entries lazily (each card computes only when composed). */
fun buildActivityCardEntries(ctx: CardContext): List<DomainCardEntry> = listOf(
    // Live (Day-1 raw ring tags 80, 71, 107)
    DomainCardEntry("activity_live_met", SECTION_LIVE) { LiveMetStreamCard(ctx) },
    DomainCardEntry("activity_live_motion", SECTION_LIVE) { LiveMotionCard(ctx) },
    DomainCardEntry("activity_vilpa", SECTION_LIVE) { VigorousBurstsCard(ctx) },
    // Volume
    DomainCardEntry("activity_steps_tier", SECTION_VOLUME) { StepsTierCard(ctx) },
    DomainCardEntry("activity_distance_miles", SECTION_VOLUME) { DistanceMilesCard(ctx) },
    DomainCardEntry("activity_energy_pal", SECTION_VOLUME) { EnergyPalCard(ctx) },
    DomainCardEntry("activity_streaks_bests", SECTION_VOLUME) { StreaksAndBestsCard(ctx) },
    // Intensity
    DomainCardEntry("activity_intensity_zones", SECTION_INTENSITY) { DailyIntensityZonesCard(ctx) },
    DomainCardEntry("activity_who_goal", SECTION_INTENSITY) { WhoMovementGoalCard(ctx) },
    DomainCardEntry("activity_peak_mx", SECTION_INTENSITY) { PeakIntensityMxCard(ctx) },
    // Bouts
    DomainCardEntry("activity_sitting_bouts", SECTION_BOUTS) { SittingBoutsCard(ctx) },
    DomainCardEntry("activity_active_hours", SECTION_BOUTS) { ActiveHoursCard(ctx) },
    DomainCardEntry("activity_workouts", SECTION_BOUTS) { DetectedWorkoutsCard(ctx) },
) + buildExtraActivityCards(ctx)

/** Activity domain screen: movement amount, intensity zones, sitting bouts, and workouts. */
@Composable
fun ActivityScreen(ctx: CardContext, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val cards = remember(ctx) { buildActivityCardEntries(ctx) }
    DomainScreen(
        domain = DataDomain.ACTIVITY,
        sections = ACTIVITY_SECTIONS,
        cards = cards,
        onBack = onBack,
        modifier = modifier,
    )
}
