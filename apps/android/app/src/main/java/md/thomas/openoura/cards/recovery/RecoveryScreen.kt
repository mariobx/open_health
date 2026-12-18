package md.thomas.openoura.cards.recovery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DomainScreen

/** Recovery domain screen: readiness decisions, autonomic status, workload models, and recovery balance. */
@Composable
fun RecoveryScreen(ctx: CardContext, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val cards = remember(ctx.summary) { buildRecoveryCards(ctx) }
    DomainScreen(
        domain = DataDomain.RECOVERY,
        sections = RECOVERY_SECTIONS,
        cards = cards,
        onBack = onBack,
        modifier = modifier,
    )
}
