package md.thomas.openoura.cards

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import md.thomas.openoura.cards.activity.ActivityScreen
import md.thomas.openoura.cards.body.BodyScreen
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.heart.HeartScreen
import md.thomas.openoura.cards.links.LinksScreen
import md.thomas.openoura.cards.recovery.RecoveryScreen
import md.thomas.openoura.cards.rhythm.RhythmScreen
import md.thomas.openoura.cards.ring.RingScreen
import md.thomas.openoura.cards.sleep.SleepScreen

/** Dispatches a Data tab domain tile to its screen. Owned by the coordinator. */
@Composable
fun DomainRouter(domain: DataDomain, ctx: CardContext, onBack: () -> Unit, modifier: Modifier = Modifier) {
    when (domain) {
        DataDomain.HEART -> HeartScreen(ctx, onBack, modifier)
        DataDomain.SLEEP -> SleepScreen(ctx, onBack, modifier)
        DataDomain.ACTIVITY -> ActivityScreen(ctx, onBack, modifier)
        DataDomain.RECOVERY -> RecoveryScreen(ctx, onBack, modifier)
        DataDomain.BODY -> BodyScreen(ctx, onBack, modifier)
        DataDomain.RHYTHM -> RhythmScreen(ctx, onBack, modifier)
        DataDomain.LINKS -> LinksScreen(ctx, onBack, modifier)
        DataDomain.RING -> RingScreen(ctx, onBack, modifier)
    }
}
