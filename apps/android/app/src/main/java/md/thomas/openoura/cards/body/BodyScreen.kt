package md.thomas.openoura.cards.body

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DomainScreen

/** Body domain screen. Stub owned by the Body builder; replaced with real cards. */
@Composable
fun BodyScreen(ctx: CardContext, onBack: () -> Unit, modifier: Modifier = Modifier) {
    DomainScreen(
        domain = DataDomain.BODY,
        sections = emptyList(),
        cards = emptyList(),
        onBack = onBack,
        modifier = modifier,
    )
}
