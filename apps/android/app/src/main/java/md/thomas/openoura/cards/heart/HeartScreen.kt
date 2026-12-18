package md.thomas.openoura.cards.heart

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DomainScreen

/** Heart domain screen: cardiac rate, beat-to-beat HRV structure, nocturnal HR, and fitness. */
@Composable
fun HeartScreen(ctx: CardContext, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val cards = remember(ctx) { buildHeartCardEntries(ctx) }
    DomainScreen(
        domain = DataDomain.HEART,
        sections = HEART_SECTIONS,
        cards = cards,
        onBack = onBack,
        modifier = modifier,
    )
}
