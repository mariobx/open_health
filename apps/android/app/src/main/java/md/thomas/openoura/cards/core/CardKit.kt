package md.thomas.openoura.cards.core

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsTag
import md.thomas.openoura.ui.Sheet
import md.thomas.openoura.ui.obsCard

/**
 * One card on a domain screen. [key] must be unique within the domain; [section] must be
 * one of the domain's section names so the chip filter can show or hide it.
 */
class DomainCardEntry(
    val key: String,
    val section: String,
    val content: @Composable () -> Unit,
)

/**
 * Standard domain screen: back header, a row of section chips ("All" plus [sections]),
 * and a scrolling column of cards. Every domain screen uses this so the Data tab looks
 * and behaves the same everywhere.
 */
@Composable
fun DomainScreen(
    domain: DataDomain,
    sections: List<String>,
    cards: List<DomainCardEntry>,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    var selected by remember { mutableStateOf(ALL_SECTION) }
    val visible = if (selected == ALL_SECTION) cards else cards.filter { it.section == selected }

    Sheet(domain.title, onBack) {
        Column(modifier.fillMaxSize()) {
            Text(
                domain.subtitle,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
                fontFamily = Obs.mono,
                fontSize = 11.sp,
                color = colors.muted,
            )
            if (sections.size > 1) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (name in listOf(ALL_SECTION) + sections) {
                        SectionChip(name, active = name == selected) { selected = name }
                    }
                }
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 40.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                items(visible, key = { it.key }) { entry -> entry.content() }
            }
        }
    }
}

const val ALL_SECTION = "All"

@Composable
private fun SectionChip(text: String, active: Boolean, onClick: () -> Unit) {
    val colors = Obs.colors
    Text(
        text = text,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) colors.ink else colors.paper)
            .border(BorderStroke(1.dp, if (active) colors.ink else colors.rule), RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        fontFamily = Obs.mono,
        fontSize = 12.sp,
        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
        color = if (active) colors.paper else colors.ink2,
    )
}

/**
 * The single card frame used by every Data tab card.
 *
 * @param title Short name of the card (2 to 4 words).
 * @param question The one question this card answers, in plain English.
 * @param state [CardState.Ready] draws [content]; [CardState.NeedsData] draws a progress
 *   note instead, so a card never renders a chart from too little data.
 * @param source Where the numbers come from (fields, ring tags), shown in the about panel.
 * @param method How it is computed, shown in the about panel.
 * @param citation Optional published method reference (author year).
 * @param headline Optional big number shown top right when ready, e.g. "62 bpm".
 */
@Composable
fun DomainCard(
    title: String,
    question: String,
    state: CardState,
    source: String,
    method: String,
    modifier: Modifier = Modifier,
    citation: String? = null,
    headline: String? = null,
    content: @Composable () -> Unit,
) {
    val colors = Obs.colors
    var aboutOpen by remember { mutableStateOf(false) }
    Column(
        modifier
            .fillMaxWidth()
            .obsCard()
            .animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, fontFamily = Obs.serif, fontSize = 17.sp, fontWeight = FontWeight.Medium, color = colors.ink)
                Text(question, fontFamily = Obs.prose, fontSize = 12.sp, lineHeight = 16.sp, color = colors.ink2)
            }
            if (headline != null && state is CardState.Ready) {
                Text(
                    headline,
                    modifier = Modifier.padding(start = 10.dp),
                    fontFamily = Obs.mono,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                )
            }
        }

        when (state) {
            is CardState.Ready -> content()
            is CardState.NeedsData -> NeedsDataNote(state)
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (aboutOpen) "hide details" else "how this works",
                modifier = Modifier.clickable { aboutOpen = !aboutOpen },
                fontFamily = Obs.mono,
                fontSize = 11.sp,
                color = colors.link,
            )
            citation?.let { ObsTag(it) }
        }
        if (aboutOpen) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AboutLine("source", source)
                AboutLine("method", method)
            }
        }
    }
}

@Composable
private fun AboutLine(label: String, text: String) {
    val colors = Obs.colors
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label.uppercase(), fontFamily = Obs.mono, fontSize = 10.sp, letterSpacing = 0.8.sp, color = colors.muted)
        Text(text, fontFamily = Obs.prose, fontSize = 12.sp, lineHeight = 16.sp, color = colors.ink2)
    }
}

@Composable
private fun NeedsDataNote(state: CardState.NeedsData) {
    val colors = Obs.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "Needs ${state.remaining} more ${state.what} (${state.have}/${state.need}).",
            fontFamily = Obs.mono,
            fontSize = 12.sp,
            color = colors.muted,
        )
        Box(
            Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(colors.rule),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(state.progress)
                    .height(4.dp)
                    .background(colors.chart),
            )
        }
    }
}

/** A compact row of labelled stats for card bodies (label above value). */
@Composable
fun StatRow(items: List<Pair<String, String>>, modifier: Modifier = Modifier) {
    val colors = Obs.colors
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        for ((label, value) in items) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label.uppercase(), fontFamily = Obs.mono, fontSize = 10.sp, letterSpacing = 0.6.sp, color = colors.muted)
                Text(value, fontFamily = Obs.mono, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = colors.ink)
            }
        }
    }
}
