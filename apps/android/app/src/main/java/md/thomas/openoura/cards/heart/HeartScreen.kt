package md.thomas.openoura.cards.heart

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DomainScreen

/** Heart domain screen. Stub owned by the Heart builder; replaced with real cards. */
@Composable
fun HeartScreen(ctx: CardContext, onBack: () -> Unit, modifier: Modifier = Modifier) {
    DomainScreen(
        domain = DataDomain.HEART,
        sections = emptyList(),
        cards = emptyList(),
        onBack = onBack,
        modifier = modifier,
    )
}
