package md.thomas.openoura.cards.sleep

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DomainCardEntry
import md.thomas.openoura.cards.core.DomainScreen
import md.thomas.openoura.cards.core.SummaryAllTimeSeries
import md.thomas.openoura.trends.TrendMetric

private const val SEC_DURATION = "Duration"
private const val SEC_TIMING = "Timing"
private const val SEC_CONTINUITY = "Continuity"
private const val SEC_STAGES = "Stages"

private val SLEEP_SECTIONS = listOf(
    SEC_DURATION,
    SEC_TIMING,
    SEC_CONTINUITY,
    SEC_STAGES,
)

/** Builds all 16 Sleep domain card entries lazily (each card computes only when composed). */
fun buildSleepCardEntries(ctx: CardContext): List<DomainCardEntry> = listOf(
    // Duration (4 cards)
    DomainCardEntry("sleep_duration_need", SEC_DURATION) {
        SleepDurationNeedCard(
            result = remember(ctx.summary) { computeSleepDurationNeed(ctx.summary) },
            allTimeSeries = remember(ctx.summary) { SummaryAllTimeSeries.forTrend(ctx.summary, TrendMetric.SLEEP_DURATION) },
        )
    },
    DomainCardEntry("sleep_debt", SEC_DURATION) {
        SleepDebtCard(remember(ctx.summary) { computeSleepDebtCard(ctx.summary) })
    },
    DomainCardEntry("sleep_duration_spread", SEC_DURATION) {
        DurationSpreadCard(remember(ctx.summary) { computeDurationSpread(ctx.summary) })
    },
    DomainCardEntry("sleep_naps", SEC_DURATION) {
        DaytimeNapsCard(remember(ctx.summary) { computeDaytimeNaps(ctx.summary) })
    },
    // Timing (3 cards)
    DomainCardEntry("sleep_timing_bars", SEC_TIMING) {
        BedWakeWindowCard(remember(ctx.summary) { computeBedWakeWindow(ctx.summary) })
    },
    DomainCardEntry("sleep_schedule_consistency", SEC_TIMING) {
        ScheduleConsistencyCard(remember(ctx.summary) { computeScheduleConsistency(ctx.summary) })
    },
    DomainCardEntry("sleep_regularity_index", SEC_TIMING) {
        SleepRegularityCard(remember(ctx.summary) { computeSleepRegularityCard(ctx.summary) })
    },
    // Continuity (3 cards)
    DomainCardEntry("sleep_efficiency", SEC_CONTINUITY) {
        SleepEfficiencyCard(
            result = remember(ctx.summary) { computeSleepEfficiency(ctx.summary) },
            allTimeSeries = remember(ctx.summary) { SummaryAllTimeSeries.sleepEfficiency(ctx.summary) },
        )
    },
    DomainCardEntry("sleep_sol_waso", SEC_CONTINUITY) {
        LatencyWasoCard(remember(ctx.summary) { computeLatencyAndWaso(ctx.summary) })
    },
    DomainCardEntry("sleep_fragmentation", SEC_CONTINUITY) {
        SleepFragmentationCard(remember(ctx.summary) { computeSleepFragmentation(ctx.summary) })
    },
    // Stages (3 cards)
    DomainCardEntry("sleep_architecture_norms", SEC_STAGES) {
        StageAgeNormsCard(remember(ctx.summary) { computeSleepArchitecture(ctx.summary) })
    },
    DomainCardEntry("sleep_ultradian_balance", SEC_STAGES) {
        UltradianBalanceCard(remember(ctx.summary) { computeUltradianBalance(ctx.summary) })
    },
    DomainCardEntry("sleep_cycles_rem_latency", SEC_STAGES) {
        CyclesRemLatencyCard(remember(ctx.summary) { computeCyclesAndRemLatency(ctx.summary) })
    },
) + buildExtraSleepCards(ctx)

/** Sleep domain screen: 16 research-backed cards across Duration, Timing, Continuity, and Stages. */
@Composable
fun SleepScreen(ctx: CardContext, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val cards = remember(ctx) { buildSleepCardEntries(ctx) }
    DomainScreen(
        domain = DataDomain.SLEEP,
        sections = SLEEP_SECTIONS,
        cards = cards,
        onBack = onBack,
        modifier = modifier,
    )
}
