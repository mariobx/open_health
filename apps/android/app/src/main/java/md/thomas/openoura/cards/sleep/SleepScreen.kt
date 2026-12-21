package md.thomas.openoura.cards.sleep

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DomainCardEntry
import md.thomas.openoura.cards.core.DomainScreen
import md.thomas.openoura.cards.core.WidgetMetadataBatchA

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
            allTimeSeries = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("sleep:sleep_duration_need", ctx) },
        )
    },
    DomainCardEntry("sleep_debt", SEC_DURATION) {
        SleepDebtCard(
            result = remember(ctx.summary) { computeSleepDebtCard(ctx.summary) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("sleep:sleep_debt", ctx) },
        )
    },
    DomainCardEntry("sleep_duration_spread", SEC_DURATION) {
        DurationSpreadCard(
            result = remember(ctx.summary) { computeDurationSpread(ctx.summary) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("sleep:sleep_duration_spread", ctx) },
        )
    },
    DomainCardEntry("sleep_naps", SEC_DURATION) {
        DaytimeNapsCard(
            result = remember(ctx.summary) { computeDaytimeNaps(ctx.summary) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("sleep:sleep_naps", ctx) },
        )
    },
    // Timing (3 cards)
    DomainCardEntry("sleep_timing_bars", SEC_TIMING) {
        BedWakeWindowCard(
            result = remember(ctx.summary) { computeBedWakeWindow(ctx.summary) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("sleep:sleep_timing_bars", ctx) },
        )
    },
    DomainCardEntry("sleep_schedule_consistency", SEC_TIMING) {
        ScheduleConsistencyCard(
            result = remember(ctx.summary) { computeScheduleConsistency(ctx.summary) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("sleep:sleep_schedule_consistency", ctx) },
        )
    },
    DomainCardEntry("sleep_regularity_index", SEC_TIMING) {
        SleepRegularityCard(
            result = remember(ctx.summary) { computeSleepRegularityCard(ctx.summary) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("sleep:sleep_regularity_index", ctx) },
        )
    },
    // Continuity (3 cards)
    DomainCardEntry("sleep_efficiency", SEC_CONTINUITY) {
        SleepEfficiencyCard(
            result = remember(ctx.summary) { computeSleepEfficiency(ctx.summary) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("sleep:sleep_efficiency", ctx) },
        )
    },
    DomainCardEntry("sleep_sol_waso", SEC_CONTINUITY) {
        LatencyWasoCard(
            result = remember(ctx.summary) { computeLatencyAndWaso(ctx.summary) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("sleep:sleep_sol_waso", ctx) },
        )
    },
    DomainCardEntry("sleep_fragmentation", SEC_CONTINUITY) {
        SleepFragmentationCard(
            result = remember(ctx.summary) { computeSleepFragmentation(ctx.summary) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("sleep:sleep_fragmentation", ctx) },
        )
    },
    // Stages (3 cards)
    DomainCardEntry("sleep_architecture_norms", SEC_STAGES) {
        StageAgeNormsCard(
            result = remember(ctx.summary) { computeSleepArchitecture(ctx.summary) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("sleep:sleep_architecture_norms", ctx) },
        )
    },
    DomainCardEntry("sleep_ultradian_balance", SEC_STAGES) {
        UltradianBalanceCard(
            result = remember(ctx.summary) { computeUltradianBalance(ctx.summary) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("sleep:sleep_ultradian_balance", ctx) },
        )
    },
    DomainCardEntry("sleep_cycles_rem_latency", SEC_STAGES) {
        CyclesRemLatencyCard(
            result = remember(ctx.summary) { computeCyclesAndRemLatency(ctx.summary) },
            allTimeSeries = remember(ctx) { WidgetMetadataBatchA.buildInspectorSeries("sleep:sleep_cycles_rem_latency", ctx) },
        )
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
