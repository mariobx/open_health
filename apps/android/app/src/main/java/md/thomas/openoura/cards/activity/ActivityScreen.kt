package md.thomas.openoura.cards.activity

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DomainScreen

/** Activity domain screen. Stub owned by the Activity builder; replaced with real cards. */
@Composable
fun ActivityScreen(ctx: CardContext, onBack: () -> Unit, modifier: Modifier = Modifier) {
    DomainScreen(
        domain = DataDomain.ACTIVITY,
        sections = emptyList(),
        cards = emptyList(),
        onBack = onBack,
        modifier = modifier,
    )
}
