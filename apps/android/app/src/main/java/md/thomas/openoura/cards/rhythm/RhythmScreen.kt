package md.thomas.openoura.cards.rhythm

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DomainScreen

/** Rhythm domain screen. Stub owned by the Rhythm builder; replaced with real cards. */
@Composable
fun RhythmScreen(ctx: CardContext, onBack: () -> Unit, modifier: Modifier = Modifier) {
    DomainScreen(
        domain = DataDomain.RHYTHM,
        sections = emptyList(),
        cards = emptyList(),
        onBack = onBack,
        modifier = modifier,
    )
}
