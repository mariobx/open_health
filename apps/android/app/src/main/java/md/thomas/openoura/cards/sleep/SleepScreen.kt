package md.thomas.openoura.cards.sleep

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DomainScreen

/** Sleep domain screen. Stub owned by the Sleep builder; replaced with real cards. */
@Composable
fun SleepScreen(ctx: CardContext, onBack: () -> Unit, modifier: Modifier = Modifier) {
    DomainScreen(
        domain = DataDomain.SLEEP,
        sections = emptyList(),
        cards = emptyList(),
        onBack = onBack,
        modifier = modifier,
    )
}
