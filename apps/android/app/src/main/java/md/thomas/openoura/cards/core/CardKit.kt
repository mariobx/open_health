package md.thomas.openoura.cards.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsTag
import md.thomas.openoura.ui.Sheet
import md.thomas.openoura.ui.obsCard

/**
 * Ambient widget ID and [CardContext] supplied by [DomainScreen] and `DashboardWidgetItem`
 * so any [DomainCard] automatically resolves its [WidgetPlainMetadata] and full-data inspector
 * without requiring per-card boilerplate.
 */
val LocalActiveWidgetId = staticCompositionLocalOf<String?> { null }
val LocalActiveCardContext = staticCompositionLocalOf<CardContext?> { null }

private fun domainCatalogPrefix(domain: DataDomain): String = when (domain) {
    DataDomain.HEART -> "heart:"
    DataDomain.SLEEP -> "sleep:"
    DataDomain.ACTIVITY -> "activity:"
    DataDomain.RECOVERY -> "recovery:"
    DataDomain.BODY -> "body:"
    DataDomain.RHYTHM -> "rhythm:"
    DataDomain.LINKS -> "links:"
    DataDomain.RING -> "ring:"
}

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
 * and a scrolling column of cards.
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
    val prefix = remember(domain) { domainCatalogPrefix(domain) }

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
                items(visible, key = { it.key }) { entry ->
                    CompositionLocalProvider(LocalActiveWidgetId provides "$prefix${entry.key}") {
                        entry.content()
                    }
                }
            }
        }
    }
}

const val ALL_SECTION = "All"

/**
 * CompositionLocal hook for opening study citations (defaults to opening external HTTPS URLs,
 * and allows [CitationPdfHost] to open verified PDFs inside the native in-app PDF viewer).
 */
val LocalCitationOpener = staticCompositionLocalOf<((Context, CitationRef) -> Unit)> {
    { ctx, ref -> openExternalHttpsUrl(ctx, ref.url) }
}

@Composable
private fun SectionChip(text: String, active: Boolean, onClick: () -> Unit) {
    val colors = Obs.colors
    val isNightSpec = Obs.isNightSpec
    val shape = RoundedCornerShape(if (isNightSpec) 10.dp else 6.dp)
    val bg = when {
        active && isNightSpec -> colors.accentAction
        active -> colors.ink
        isNightSpec -> colors.surfaceElevated
        else -> colors.paper
    }
    val borderColor = when {
        active && isNightSpec -> colors.accentAction
        active -> colors.ink
        else -> colors.rule
    }
    Text(
        text = text,
        modifier = Modifier
            .clip(shape)
            .background(bg)
            .border(BorderStroke(1.dp, borderColor), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        fontFamily = Obs.mono,
        fontSize = 12.sp,
        fontWeight = if (active) (if (isNightSpec) FontWeight.SemiBold else FontWeight.Medium) else FontWeight.Normal,
        color = if (active) colors.paper else colors.ink2,
    )
}

/**
 * Compact provenance badge (`Sensor`, `Derived`, `Estimate`, `Uncalibrated`) indicating
 * how directly a widget's numbers come from ring hardware.
 */
@Composable
fun DataTrustPill(
    trustLevel: DataTrustLevel,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val isNightSpec = Obs.isNightSpec
    val accent = when (trustLevel) {
        DataTrustLevel.SENSOR -> colors.good
        DataTrustLevel.DERIVED -> if (isNightSpec) colors.muted else colors.ink2
        DataTrustLevel.ESTIMATE -> colors.bad
        DataTrustLevel.UNCALIBRATED -> colors.alert
    }
    val shape = RoundedCornerShape(if (isNightSpec) 6.dp else 5.dp)
    Row(
        modifier = modifier
            .clip(shape)
            .background(accent.copy(alpha = if (isNightSpec) 0.16f else 0.08f))
            .border(BorderStroke(0.75.dp, accent.copy(alpha = if (isNightSpec) 0.45f else 0.32f)), shape)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(5.dp)
                .background(accent, CircleShape),
        )
        Text(
            text = trustLevel.badgeLabel,
            fontFamily = Obs.mono,
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            color = accent,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * The single card frame used by every Data tab and Dashboard card.
 *
 * Automatically resolves [WidgetPlainMetadata] from [WidgetGuideRegistry] (when [widgetId] or
 * [LocalActiveWidgetId] is present), renders a [DataTrustPill], smoothly expands plain-English
 * `"what this means"` + `"how this works"` provenance and tappable study citations, and opens
 * [AllTimeGraphDialog] whenever [allTimeSeries] or [WidgetGuideRegistry.inspectorFor] is available.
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
    citations: List<CitationRef> = emptyList(),
    headline: String? = null,
    allTimeSeries: AllTimeSeriesData? = null,
    widgetId: String? = null,
    trustLevel: DataTrustLevel? = null,
    trustNote: String? = null,
    whatItMeans: String? = null,
    whatMovesIt: String? = null,
    content: @Composable () -> Unit,
) {
    val colors = Obs.colors
    val isNightSpec = Obs.isNightSpec
    val activeWidgetId = widgetId ?: LocalActiveWidgetId.current
    val activeCtx = LocalActiveCardContext.current

    val guide = remember(activeWidgetId, title) {
        WidgetGuideRegistry.lookup(activeWidgetId) ?: WidgetGuideRegistry.lookupByTitle(title)
    }
    val effectiveTrust = trustLevel ?: guide?.trustLevel
    val effectiveTrustNote = trustNote ?: guide?.trustNote
    val effectiveWhatItMeans = whatItMeans ?: guide?.whatItMeans
    val effectiveWhatMovesIt = whatMovesIt ?: guide?.whatMovesIt

    var aboutOpen by remember { mutableStateOf(false) }
    var allTimeOpen by remember { mutableStateOf(false) }

    val resolvedCitations = remember(citation, citations, guide) {
        val fromGuide = guide?.citationKeys
            ?.takeIf { it.isNotEmpty() }
            ?.flatMap { CitationRegistry.resolveAll(it) }
            .orEmpty()
        (CitationRegistry.resolveAll(citation) + citations + fromGuide).distinctBy { it.key }
    }

    val effectiveInspector = remember(allTimeSeries, activeWidgetId, activeCtx) {
        allTimeSeries ?: if (activeWidgetId != null && activeCtx != null) {
            WidgetGuideRegistry.inspectorFor(activeWidgetId, activeCtx)
        } else {
            null
        }
    }
    val hasSeriesPoints = remember(effectiveInspector) {
        effectiveInspector?.points?.any { it.value.isFinite() } == true
    }
    val hasDetailRows = remember(effectiveInspector) {
        effectiveInspector?.detailRows?.isNotEmpty() == true
    }
    val hasInspector = (state is CardState.Ready && hasSeriesPoints) || hasDetailRows

    Column(
        modifier
            .fillMaxWidth()
            .obsCard()
            .animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = title,
                    fontFamily = if (isNightSpec) Obs.prose else Obs.serif,
                    fontSize = 17.sp,
                    fontWeight = if (isNightSpec) FontWeight.SemiBold else FontWeight.Medium,
                    color = colors.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = question,
                    fontFamily = Obs.prose,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = colors.ink2,
                )
            }
            if ((headline != null && state is CardState.Ready) || hasInspector) {
                Column(
                    modifier = Modifier.padding(start = 10.dp),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (headline != null && state is CardState.Ready) {
                        Text(
                            headline,
                            fontFamily = Obs.mono,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.ink,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                    if (hasInspector) {
                        val pillShape = RoundedCornerShape(if (isNightSpec) 8.dp else 6.dp)
                        val inspectorLabel = if (hasSeriesPoints) "↗ All time" else "↗ Full data"
                        Text(
                            text = inspectorLabel,
                            modifier = Modifier
                                .clip(pillShape)
                                .background(if (isNightSpec) colors.surfaceElevated else colors.paper)
                                .border(
                                    BorderStroke(0.8.dp, if (isNightSpec) colors.borderGlow else colors.rule),
                                    pillShape,
                                )
                                .clickable(role = Role.Button) { allTimeOpen = true }
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.link,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }

        when (state) {
            is CardState.Ready -> {
                if (hasInspector) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = { allTimeOpen = true }),
                    ) {
                        content()
                    }
                } else {
                    content()
                }
            }
            is CardState.NeedsData -> NeedsDataNote(state)
        }

        @OptIn(ExperimentalLayoutApi::class)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val expandPrompt = when {
                    aboutOpen -> "hide details"
                    effectiveWhatItMeans != null || effectiveWhatMovesIt != null -> "what this means"
                    else -> "how this works"
                }
                Text(
                    text = expandPrompt,
                    modifier = Modifier.clickable { aboutOpen = !aboutOpen },
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    color = colors.link,
                    maxLines = 1,
                    softWrap = false,
                )
                if (effectiveTrust != null) {
                    DataTrustPill(trustLevel = effectiveTrust)
                }
                if (resolvedCitations.isEmpty() && citation != null) {
                    ObsTag(citation)
                }
            }
            if (resolvedCitations.isNotEmpty()) {
                CitationBadgeRow(refs = resolvedCitations)
            }
        }

        if (aboutOpen) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                effectiveWhatItMeans?.takeIf { it.isNotBlank() }?.let {
                    AboutLine("what this means", it)
                }
                effectiveWhatMovesIt?.takeIf { it.isNotBlank() }?.let {
                    AboutLine("what moves it", it)
                }
                if (effectiveTrust != null) {
                    val trustDescription = effectiveTrustNote?.takeIf { it.isNotBlank() }
                        ?: effectiveTrust.shortMeaning
                    AboutLine("data trust (${effectiveTrust.badgeLabel.lowercase()})", trustDescription)
                }
                AboutLine("source", source)
                AboutLine("method", method)
                if (resolvedCitations.isNotEmpty()) {
                    CitationReferenceList(refs = resolvedCitations)
                }
            }
        }
    }

    if (allTimeOpen && effectiveInspector != null) {
        AllTimeGraphDialog(
            data = effectiveInspector,
            onDismiss = { allTimeOpen = false },
        )
    }
}

/**
 * Horizontal row of tappable source badges (PDF, arXiv, PMC, Wikipedia `W`, PubMed `PM`).
 */
@Composable
fun CitationBadgeRow(
    citationText: String?,
    modifier: Modifier = Modifier,
) {
    val refs = remember(citationText) { CitationRegistry.resolveAll(citationText) }
    if (refs.isEmpty()) {
        if (!citationText.isNullOrBlank()) ObsTag(citationText, modifier = modifier)
    } else {
        CitationBadgeRow(refs = refs, modifier = modifier)
    }
}

@Composable
fun CitationBadgeRow(
    refs: List<CitationRef>,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val citationOpener = LocalCitationOpener.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (ref in refs) {
            CitationBadgeChip(
                ref = ref,
                onClick = { citationOpener(context, ref) },
            )
        }
    }
}

@Composable
private fun CitationBadgeChip(
    ref: CitationRef,
    onClick: () -> Unit,
) {
    val colors = Obs.colors
    val isNightSpec = Obs.isNightSpec
    val shape = RoundedCornerShape(if (isNightSpec) 6.dp else 5.dp)
    val accent = citationAccentColor(ref.kind)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(accent.copy(alpha = if (isNightSpec) 0.15f else 0.06f))
            .border(
                BorderStroke(
                    if (isNightSpec) 0.8.dp else 0.75.dp,
                    if (isNightSpec) accent.copy(alpha = 0.35f) else colors.rule,
                ),
                shape,
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        CitationSourceGlyph(kind = ref.kind, tint = accent)
        Text(
            text = ref.key,
            fontFamily = Obs.mono,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            color = colors.ink2,
            maxLines = 1,
            softWrap = false,
        )
        if (ref.kind == CitationSourceKind.PDF || ref.kind == CitationSourceKind.ARXIV || ref.kind == CitationSourceKind.PMC) {
            Text(
                text = ref.kind.shortLabel,
                fontFamily = Obs.mono,
                fontSize = 9.sp,
                fontWeight = FontWeight.SemiBold,
                color = accent,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
fun CitationReferenceList(refs: List<CitationRef>) {
    val colors = Obs.colors
    val isNightSpec = Obs.isNightSpec
    val context = LocalContext.current
    val citationOpener = LocalCitationOpener.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "REFERENCES",
            fontFamily = Obs.mono,
            fontSize = 10.sp,
            letterSpacing = 0.8.sp,
            color = colors.muted,
        )
        for (ref in refs) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(if (isNightSpec) 8.dp else 6.dp))
                    .background(if (isNightSpec) colors.surfaceElevated else colors.ink.copy(alpha = 0.025f))
                    .border(BorderStroke(0.5.dp, colors.rule), RoundedCornerShape(if (isNightSpec) 8.dp else 6.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = ref.title,
                    fontFamily = Obs.prose,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = colors.ink,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val accent = citationAccentColor(ref.kind)
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(accent.copy(alpha = if (isNightSpec) 0.16f else 0.08f))
                            .clickable(role = Role.Button) { citationOpener(context, ref) }
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        CitationSourceGlyph(kind = ref.kind, tint = accent)
                        Text(
                            text = "${ref.kind.badgeHint} ↗",
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = accent,
                        )
                    }
                    ref.wikiUrl?.let { wiki ->
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(4.dp))
                                .border(BorderStroke(0.6.dp, colors.rule), RoundedCornerShape(4.dp))
                                .clickable(role = Role.Button) { openExternalHttpsUrl(context, wiki) }
                                .padding(horizontal = 6.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            CitationSourceGlyph(kind = CitationSourceKind.WIKIPEDIA, tint = colors.ink2)
                            Text(
                                text = "Wiki ↗",
                                fontFamily = Obs.mono,
                                fontSize = 10.sp,
                                color = colors.ink2,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun citationAccentColor(kind: CitationSourceKind): Color {
    val colors = Obs.colors
    return when (kind) {
        CitationSourceKind.PDF -> colors.bad
        CitationSourceKind.ARXIV -> colors.bad
        CitationSourceKind.PMC -> colors.good
        CitationSourceKind.WIKIPEDIA -> colors.ink
        CitationSourceKind.PUBMED -> colors.link
    }
}

@Composable
private fun CitationSourceGlyph(
    kind: CitationSourceKind,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    when (kind) {
        CitationSourceKind.WIKIPEDIA -> {
            Box(
                modifier = modifier
                    .defaultMinSize(minWidth = 14.dp, minHeight = 14.dp)
                    .border(BorderStroke(0.85.dp, tint.copy(alpha = 0.7f)), CircleShape)
                    .padding(horizontal = 2.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "W",
                    fontFamily = Obs.serif,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    color = tint,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        CitationSourceKind.PUBMED -> {
            Box(
                modifier = modifier
                    .defaultMinSize(minWidth = 18.dp, minHeight = 14.dp)
                    .border(BorderStroke(0.75.dp, tint.copy(alpha = 0.65f)), RoundedCornerShape(3.dp))
                    .padding(horizontal = 3.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "PM",
                    fontFamily = Obs.mono,
                    fontSize = 7.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = tint,
                    style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false)),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        CitationSourceKind.PDF -> {
            Canvas(modifier = modifier.size(12.dp)) {
                val w = size.width
                val h = size.height
                val strokePx = 1.15.dp.toPx()
                val stroke = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                val doc = Path().apply {
                    moveTo(w * 0.18f, h * 0.08f)
                    lineTo(w * 0.62f, h * 0.08f)
                    lineTo(w * 0.86f, h * 0.32f)
                    lineTo(w * 0.86f, h * 0.92f)
                    lineTo(w * 0.18f, h * 0.92f)
                    close()
                }
                drawPath(doc, color = tint, style = stroke)
                val fold = Path().apply {
                    moveTo(w * 0.60f, h * 0.08f)
                    lineTo(w * 0.60f, h * 0.34f)
                    lineTo(w * 0.86f, h * 0.34f)
                }
                drawPath(fold, color = tint, style = stroke)
                drawLine(tint, Offset(w * 0.33f, h * 0.56f), Offset(w * 0.71f, h * 0.56f), strokePx, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.33f, h * 0.74f), Offset(w * 0.60f, h * 0.74f), strokePx, StrokeCap.Round)
            }
        }

        CitationSourceKind.ARXIV -> {
            Canvas(modifier = modifier.size(12.dp)) {
                val w = size.width
                val h = size.height
                val strokePx = 1.35.dp.toPx()
                drawLine(tint, Offset(w * 0.18f, h * 0.14f), Offset(w * 0.82f, h * 0.86f), strokePx, StrokeCap.Round)
                drawLine(tint, Offset(w * 0.82f, h * 0.14f), Offset(w * 0.18f, h * 0.86f), strokePx, StrokeCap.Round)
                drawCircle(tint, radius = 1.1.dp.toPx(), center = Offset(w * 0.5f, h * 0.5f))
            }
        }

        CitationSourceKind.PMC -> {
            Canvas(modifier = modifier.size(12.dp)) {
                val w = size.width
                val h = size.height
                val strokePx = 1.15.dp.toPx()
                val stroke = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                val leftPage = Path().apply {
                    moveTo(w * 0.50f, h * 0.24f)
                    lineTo(w * 0.12f, h * 0.16f)
                    lineTo(w * 0.12f, h * 0.80f)
                    lineTo(w * 0.50f, h * 0.88f)
                    close()
                }
                val rightPage = Path().apply {
                    moveTo(w * 0.50f, h * 0.24f)
                    lineTo(w * 0.88f, h * 0.16f)
                    lineTo(w * 0.88f, h * 0.80f)
                    lineTo(w * 0.50f, h * 0.88f)
                    close()
                }
                drawPath(leftPage, color = tint, style = stroke)
                drawPath(rightPage, color = tint, style = stroke)
            }
        }
    }
}

/** Opens a verified HTTPS study URL in the matching Android app (PDF viewer, Wikipedia app, or browser). */
fun openExternalHttpsUrl(context: Context, url: String) {
    val trimmed = url.trim()
    if (!trimmed.startsWith("https://")) return
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(trimmed)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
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
    val isNightSpec = Obs.isNightSpec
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
                .background(if (isNightSpec) colors.surfaceElevated else colors.rule),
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
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((label, value) in items) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    label.uppercase(),
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    letterSpacing = 0.6.sp,
                    color = colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    value,
                    fontFamily = Obs.mono,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
