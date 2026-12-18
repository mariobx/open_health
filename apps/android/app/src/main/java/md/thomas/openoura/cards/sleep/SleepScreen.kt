package md.thomas.openoura.cards.sleep

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DomainCardEntry
import md.thomas.openoura.cards.core.DomainScreen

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

private data class SleepDomainState(
    val durationNeed: SleepDurationNeedResult,
    val sleepDebt: SleepDebtCardResult,
    val durationSpread: DurationSpreadResult,
    val daytimeNaps: DaytimeNapsResult,
    val bedWakeWindow: BedWakeWindowResult,
    val scheduleConsistency: ScheduleConsistencyResult,
    val sleepRegularity: SleepRegularityCardResult,
    val efficiency: SleepEfficiencyResult,
    val latencyWaso: LatencyAndWasoResult,
    val fragmentation: SleepFragmentationResult,
    val architecture: SleepArchitectureResult,
    val ultradianBalance: UltradianBalanceResult,
    val cyclesRem: CyclesAndRemLatencyResult,
)

/** Sleep domain screen: 13 research-backed cards across Duration, Timing, Continuity, and Stages. */
@Composable
fun SleepScreen(ctx: CardContext, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val state = remember(ctx.summary) {
        val s = ctx.summary
        SleepDomainState(
            durationNeed = computeSleepDurationNeed(s),
            sleepDebt = computeSleepDebtCard(s),
            durationSpread = computeDurationSpread(s),
            daytimeNaps = computeDaytimeNaps(s),
            bedWakeWindow = computeBedWakeWindow(s),
            scheduleConsistency = computeScheduleConsistency(s),
            sleepRegularity = computeSleepRegularityCard(s),
            efficiency = computeSleepEfficiency(s),
            latencyWaso = computeLatencyAndWaso(s),
            fragmentation = computeSleepFragmentation(s),
            architecture = computeSleepArchitecture(s),
            ultradianBalance = computeUltradianBalance(s),
            cyclesRem = computeCyclesAndRemLatency(s),
        )
    }

    val cards = remember(state) {
        listOf(
            // Duration (4 cards)
            DomainCardEntry("sleep_duration_need", SEC_DURATION) {
                SleepDurationNeedCard(state.durationNeed)
            },
            DomainCardEntry("sleep_debt", SEC_DURATION) {
                SleepDebtCard(state.sleepDebt)
            },
            DomainCardEntry("sleep_duration_spread", SEC_DURATION) {
                DurationSpreadCard(state.durationSpread)
            },
            DomainCardEntry("sleep_naps", SEC_DURATION) {
                DaytimeNapsCard(state.daytimeNaps)
            },
            // Timing (3 cards)
            DomainCardEntry("sleep_timing_bars", SEC_TIMING) {
                BedWakeWindowCard(state.bedWakeWindow)
            },
            DomainCardEntry("sleep_schedule_consistency", SEC_TIMING) {
                ScheduleConsistencyCard(state.scheduleConsistency)
            },
            DomainCardEntry("sleep_regularity_index", SEC_TIMING) {
                SleepRegularityCard(state.sleepRegularity)
            },
            // Continuity (3 cards)
            DomainCardEntry("sleep_efficiency", SEC_CONTINUITY) {
                SleepEfficiencyCard(state.efficiency)
            },
            DomainCardEntry("sleep_sol_waso", SEC_CONTINUITY) {
                LatencyWasoCard(state.latencyWaso)
            },
            DomainCardEntry("sleep_fragmentation", SEC_CONTINUITY) {
                SleepFragmentationCard(state.fragmentation)
            },
            // Stages (3 cards)
            DomainCardEntry("sleep_architecture_norms", SEC_STAGES) {
                StageAgeNormsCard(state.architecture)
            },
            DomainCardEntry("sleep_ultradian_balance", SEC_STAGES) {
                UltradianBalanceCard(state.ultradianBalance)
            },
            DomainCardEntry("sleep_cycles_rem_latency", SEC_STAGES) {
                CyclesRemLatencyCard(state.cyclesRem)
            },
        )
    }

    DomainScreen(
        domain = DataDomain.SLEEP,
        sections = SLEEP_SECTIONS,
        cards = cards,
        onBack = onBack,
        modifier = modifier,
    )
}
