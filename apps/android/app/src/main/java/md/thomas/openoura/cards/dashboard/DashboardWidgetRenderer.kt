package md.thomas.openoura.cards.dashboard

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.cards.activity.buildActivityCardEntries
import md.thomas.openoura.cards.body.buildBodyCardEntries
import md.thomas.openoura.cards.core.AllTimeGraphDialog
import md.thomas.openoura.cards.core.AllTimeSeriesData
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.core.CitationReferenceList
import md.thomas.openoura.cards.core.CitationRegistry
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DataTrustLevel
import md.thomas.openoura.cards.core.DataTrustPill
import md.thomas.openoura.cards.core.DomainCard
import md.thomas.openoura.cards.core.DomainCardEntry
import md.thomas.openoura.cards.core.LocalActiveCardContext
import md.thomas.openoura.cards.core.LocalActiveWidgetId
import md.thomas.openoura.cards.core.SummaryAllTimeSeries
import md.thomas.openoura.cards.core.WidgetGuideRegistry
import md.thomas.openoura.cards.core.WidgetInspectorRow
import md.thomas.openoura.cards.dna.DnaSynergyCardView
import md.thomas.openoura.cards.heart.buildHeartCardEntries
import md.thomas.openoura.cards.links.buildLinksCardEntries
import md.thomas.openoura.cards.recovery.buildRecoveryCards
import md.thomas.openoura.cards.rhythm.buildRhythmCardEntries
import md.thomas.openoura.cards.ring.buildRingCardEntries
import md.thomas.openoura.cards.sleep.buildSleepCardEntries
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.VitalKind
import md.thomas.openoura.dna.AthleticPanelCard
import md.thomas.openoura.dna.CardioPanelCard
import md.thomas.openoura.dna.CategoryMatrixCard
import md.thomas.openoura.dna.CompositeScoresCard
import md.thomas.openoura.dna.DnaPanelsEngine
import md.thomas.openoura.dna.GenomeCoverageCard
import md.thomas.openoura.dna.ImmunePanelCard
import md.thomas.openoura.dna.NeuroPanelCard
import md.thomas.openoura.dna.NutrigenomicsPanelCard
import md.thomas.openoura.dna.PgxPanelCard
import md.thomas.openoura.dna.SensoryTraitsCard
import md.thomas.openoura.dna.SleepPanelCard
import md.thomas.openoura.trends.LayeredTrendChart
import md.thomas.openoura.trends.SummaryTrendAdapter
import md.thomas.openoura.trends.TrendMetric
import md.thomas.openoura.trends.TrendTimeRange
import md.thomas.openoura.ui.CardioCard
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsStat
import md.thomas.openoura.ui.ObsTag
import md.thomas.openoura.ui.Rule
import md.thomas.openoura.ui.TodayCard
import md.thomas.openoura.ui.VitalsGrid
import md.thomas.openoura.ui.fmt
import md.thomas.openoura.ui.obsCard
import java.util.Locale
import kotlin.math.roundToInt

/** Navigation callbacks invoked by interactive Dashboard widgets. */
data class DashboardWidgetActions(
    val onOpenDay: (String, Boolean) -> Unit,
    val onOpenVital: (VitalKind) -> Unit,
    val onOpenDomain: (DataDomain) -> Unit,
    val onOpenTrendMetric: (TrendMetric) -> Unit,
    val onOpenDna: () -> Unit,
    val onOpenSync: () -> Unit,
)

/**
 * Lazily builds and caches each Data domain's [DomainCardEntry] map on first request, so
 * presets only evaluate the engines of domains they actually pin.
 */
class DashboardDomainCache(private val ctx: CardContext) {
    private val heart: Map<String, DomainCardEntry> by lazy {
        buildHeartCardEntries(ctx).associateBy { it.key }
    }
    private val sleep: Map<String, DomainCardEntry> by lazy {
        buildSleepCardEntries(ctx).associateBy { it.key }
    }
    private val activity: Map<String, DomainCardEntry> by lazy {
        buildActivityCardEntries(ctx).associateBy { it.key }
    }
    private val recovery: Map<String, DomainCardEntry> by lazy {
        buildRecoveryCards(ctx).associateBy { it.key }
    }
    private val body: Map<String, DomainCardEntry> by lazy {
        buildBodyCardEntries(ctx).associateBy { it.key }
    }
    private val rhythm: Map<String, DomainCardEntry> by lazy {
        buildRhythmCardEntries(ctx).associateBy { it.key }
    }
    private val links: Map<String, DomainCardEntry> by lazy {
        buildLinksCardEntries(ctx).associateBy { it.key }
    }
    private val ring: Map<String, DomainCardEntry> by lazy {
        buildRingCardEntries(ctx).associateBy { it.key }
    }

    fun find(domain: DataDomain, key: String): DomainCardEntry? = when (domain) {
        DataDomain.HEART -> heart[key]
        DataDomain.SLEEP -> sleep[key]
        DataDomain.ACTIVITY -> activity[key]
        DataDomain.RECOVERY -> recovery[key]
        DataDomain.BODY -> body[key]
        DataDomain.RHYTHM -> rhythm[key]
        DataDomain.LINKS -> links[key]
        DataDomain.RING -> ring[key]
    }
}

/**
 * Renders any of the 142 cataloged Dashboard widgets: Overview cards (5), Data domain cards (116),
 * Trend Engine charts (9), and DNA Lab panels (12).
 */
@Composable
fun DashboardWidgetItem(
    widgetId: String,
    ctx: CardContext,
    domainCache: DashboardDomainCache,
    dnaSuite: DnaPanelsEngine.DnaSuiteSnapshot?,
    actions: DashboardWidgetActions,
    modifier: Modifier = Modifier,
) {
    CompositionLocalProvider(
        LocalActiveWidgetId provides widgetId,
        LocalActiveCardContext provides ctx,
    ) {
        val overviewKey = DashboardWidgetCatalog.extractOverviewKey(widgetId)
        if (overviewKey != null) {
            OverviewWidget(
                widgetId = widgetId,
                key = overviewKey,
                ctx = ctx,
                actions = actions,
                modifier = modifier,
            )
            return@CompositionLocalProvider
        }

        val domainPair = DashboardWidgetCatalog.extractDomainCardKey(widgetId)
        if (domainPair != null) {
            val (domain, cardKey) = domainPair
            val entry = domainCache.find(domain, cardKey) ?: return@CompositionLocalProvider
            Column(
                modifier = modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                WidgetPortalHeader(
                    tag = domain.title,
                    actionLabel = "open ${domain.title.lowercase(Locale.US)} ›",
                    onAction = { actions.onOpenDomain(domain) },
                )
                entry.content()
            }
            return@CompositionLocalProvider
        }

        val trendMetricId = DashboardWidgetCatalog.extractTrendMetricId(widgetId)
        if (trendMetricId != null) {
            val metric = TrendMetric.entries.firstOrNull { it.id == trendMetricId } ?: return@CompositionLocalProvider
            DashboardTrendWidget(
                widgetId = widgetId,
                summary = ctx.summary,
                metric = metric,
                onOpenFull = { actions.onOpenTrendMetric(metric) },
                modifier = modifier,
            )
            return@CompositionLocalProvider
        }

        val dnaKey = DashboardWidgetCatalog.extractDnaCardKey(widgetId)
        if (dnaKey != null) {
            DnaDashboardWidget(
                widgetId = widgetId,
                panelKey = dnaKey,
                ctx = ctx,
                dnaSuite = dnaSuite,
                onOpenDna = actions.onOpenDna,
                modifier = modifier,
            )
        }
    }
}

/**
 * Horizontal preset switcher strip with a trailing `+ edit` chip to open [DashboardEditorScreen].
 */
@Composable
fun DashboardPresetStrip(
    config: DashboardConfig,
    onSelectPreset: (String) -> Unit,
    onOpenEditor: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val isNightSpec = Obs.isNightSpec
    val active = DashboardPresetsEngine.activePreset(config)
    val pillShape = RoundedCornerShape(999.dp)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (preset in config.presets) {
            val selected = preset.id == active.id
            val activeBg = if (isNightSpec) colors.accentAction else colors.ink
            val inactiveBg = if (isNightSpec) colors.surfaceElevated else colors.rule.copy(alpha = 0.22f)
            val activeFg = colors.paper
            val borderCol = if (selected) activeBg else colors.rule.copy(alpha = 0.7f)
            Text(
                text = preset.name,
                modifier = Modifier
                    .clip(pillShape)
                    .background(if (selected) activeBg else inactiveBg)
                    .border(BorderStroke(1.dp, borderCol), pillShape)
                    .clickable { onSelectPreset(preset.id) }
                    .padding(horizontal = 14.dp, vertical = 7.dp),
                fontFamily = Obs.mono,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) activeFg else colors.ink2,
                maxLines = 1,
                softWrap = false,
            )
        }

        Text(
            text = "+ edit",
            modifier = Modifier
                .clip(pillShape)
                .background(if (isNightSpec) colors.surfaceElevated else colors.rule.copy(alpha = 0.30f))
                .border(
                    BorderStroke(1.dp, if (isNightSpec) colors.accentAction.copy(alpha = 0.55f) else colors.ink2.copy(alpha = 0.45f)),
                    pillShape,
                )
                .clickable(onClick = onOpenEditor)
                .padding(horizontal = 14.dp, vertical = 7.dp),
            fontFamily = Obs.mono,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (isNightSpec) colors.link else colors.ink,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun OverviewWidget(
    widgetId: String,
    key: String,
    ctx: CardContext,
    actions: DashboardWidgetActions,
    modifier: Modifier = Modifier,
) {
    val summary = ctx.summary
    val colors = Obs.colors
    val inspector = remember(widgetId, ctx) { WidgetGuideRegistry.inspectorFor(widgetId, ctx) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        when (key) {
            "today" -> {
                val today = summary.days.firstOrNull()
                if (today != null) {
                    TodayCard(
                        s = summary,
                        day = today,
                        onSleep = { actions.onOpenDay(today, true) },
                        onActivity = { actions.onOpenDay(today, false) },
                    )
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth().obsCard(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ObsTag("today")
                        Text(
                            text = "No full day recorded yet. Live sensors update above while your ring records.",
                            fontFamily = Obs.prose,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            color = colors.ink2,
                        )
                    }
                }
            }

            "vitals" -> {
                Box(modifier = Modifier.fillMaxWidth()) {
                    VitalsGrid(summary, actions.onOpenVital)
                }
            }

            "digest" -> {
                val digest = summary.digest?.trim().orEmpty()
                Column(
                    modifier = Modifier.fillMaxWidth().obsCard(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ObsTag("daily digest")
                    if (digest.isNotEmpty()) {
                        Text(
                            text = digest,
                            fontFamily = Obs.prose,
                            fontSize = 15.sp,
                            lineHeight = 22.sp,
                            color = colors.ink,
                        )
                    } else {
                        Text(
                            text = "Syncing your first day to generate a daily digest.",
                            fontFamily = Obs.prose,
                            fontSize = 13.sp,
                            color = colors.muted,
                        )
                    }
                }
            }

            "cardio_summary" -> {
                if (summary.cardio?.vascularAge != null || summary.fitness?.vo2max != null) {
                    CardioCard(summary.cardio, summary.fitness)
                } else {
                    DomainCard(
                        title = "Cardio & VO2max",
                        question = "How do your estimated vascular age and aerobic capacity look?",
                        state = CardState.NeedsData("days with profile or PWV", 0, 1),
                        source = "Summary.cardio, Summary.fitness",
                        method = "Reads vascular age, pulse wave velocity, and estimated VO2max from your local summary.",
                        widgetId = widgetId,
                        allTimeSeries = inspector,
                    ) {}
                    return@Column
                }
            }

            "device_summary" -> {
                val device = summary.device
                if (device != null) {
                    Column(
                        modifier = Modifier.fillMaxWidth().obsCard(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Rule("ring")
                        ObsStat("serial", device.serial ?: "n/a")
                        ObsStat("firmware", device.firmware ?: "n/a")
                        ObsStat(
                            "battery",
                            device.batteryPct?.let { "$it%" } ?: "n/a",
                            accent = if ((device.batteryPct ?: 100) < 20) colors.bad else colors.ink,
                        )
                        ObsStat(
                            "synced",
                            listOfNotNull(device.synced, device.syncedHm).joinToString(" ").ifBlank { "n/a" },
                        )
                        ObsStat("days", fmt(device.daysOfData))
                        ObsStat("nights", device.nights?.toString() ?: "n/a")
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .obsCard()
                            .clickable(onClick = actions.onOpenSync),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Rule("ring")
                        Text(
                            text = "No ring status synced yet.",
                            fontFamily = Obs.prose,
                            fontSize = 13.sp,
                            color = colors.ink2,
                        )
                        Text(
                            text = "open sync ›",
                            fontFamily = Obs.mono,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.link,
                        )
                    }
                }
            }
        }

        StandaloneWidgetGuideBar(
            widgetId = widgetId,
            inspector = inspector,
        )
    }
}

@Composable
private fun DashboardTrendWidget(
    widgetId: String,
    summary: Summary,
    metric: TrendMetric,
    onOpenFull: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val isNightSpec = Obs.isNightSpec
    var selectedRange by remember(metric) { mutableStateOf(TrendTimeRange.DAYS_30) }
    val bundle = remember(summary, metric, selectedRange) {
        SummaryTrendAdapter.buildBundle(
            summary = summary,
            metric = metric,
            range = selectedRange,
        )
    }
    val allTimeSeries = remember(summary, metric) {
        SummaryAllTimeSeries.forTrend(summary, metric)
    }
    val hasPoints = bundle.points.isNotEmpty()
    val latestValue = bundle.points.lastOrNull()?.value
    val covPct = (bundle.coverage.coverageRatio * 100.0).roundToInt()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        WidgetPortalHeader(
            tag = "Trends",
            actionLabel = "open full trends ›",
            onAction = onOpenFull,
        )

        DomainCard(
            title = "${metric.title} Trend",
            question = metric.caption,
            state = if (hasPoints) {
                CardState.Ready
            } else {
                CardState.NeedsData("days with ${metric.title.lowercase(Locale.US)}", 0, 1)
            },
            source = "Summary (${metric.provenance.label.lowercase(Locale.US)})",
            method = "Prior 14 day rolling median and P25 to P75 band over ${selectedRange.label}. Missing days stay as visual gaps.",
            headline = if (hasPoints) metric.formatValue(latestValue) else null,
            allTimeSeries = allTimeSeries,
            widgetId = widgetId,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    for (range in TrendTimeRange.entries) {
                        val active = range == selectedRange
                        val chipShape = RoundedCornerShape(999.dp)
                        val label = if (range == TrendTimeRange.ALL) "All" else range.shortLabel
                        val activeBg = if (isNightSpec) colors.accentAction else colors.ink
                        val inactiveBg = if (isNightSpec) colors.surfaceElevated else colors.rule.copy(alpha = 0.22f)
                        Text(
                            text = label,
                            modifier = Modifier
                                .clip(chipShape)
                                .background(if (active) activeBg else inactiveBg)
                                .border(
                                    BorderStroke(
                                        1.dp,
                                        if (active) activeBg else colors.rule.copy(alpha = 0.7f),
                                    ),
                                    chipShape,
                                )
                                .clickable { selectedRange = range }
                                .padding(horizontal = 9.dp, vertical = 4.dp),
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (active) colors.paper else colors.ink2,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                Text(
                    text = "${bundle.coverage.observedDays}/${bundle.coverage.eligibleDays}d · $covPct%",
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = colors.muted,
                    maxLines = 1,
                    softWrap = false,
                )
            }

            LayeredTrendChart(
                bundle = bundle,
                showDeviationMode = false,
            )
        }
    }
}

@Composable
private fun DnaDashboardWidget(
    widgetId: String,
    panelKey: String,
    ctx: CardContext,
    dnaSuite: DnaPanelsEngine.DnaSuiteSnapshot?,
    onOpenDna: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val inspector = remember(widgetId, panelKey, ctx, dnaSuite) {
        WidgetGuideRegistry.inspectorFor(widgetId, ctx) ?: buildDnaPanelInspector(panelKey, dnaSuite)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        WidgetPortalHeader(
            tag = "DNA Lab",
            actionLabel = "open dna lab ›",
            onAction = onOpenDna,
        )

        if (dnaSuite == null) {
            Column(
                modifier = Modifier.fillMaxWidth().obsCard(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ObsTag("DNA Lab")
                Text(
                    text = "No local DNA report cached yet.",
                    fontFamily = Obs.prose,
                    fontSize = 13.sp,
                    color = colors.ink2,
                )
                Text(
                    text = "Open DNA Lab to sync ›",
                    modifier = Modifier.clickable(onClick = onOpenDna),
                    fontFamily = Obs.mono,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.link,
                )
            }
            return@Column
        }

        when (panelKey) {
            "coverage" -> GenomeCoverageCard(model = dnaSuite.coverage)
            "category_matrix" -> CategoryMatrixCard(
                model = dnaSuite.categoryMatrix,
                onJumpToCategory = { onOpenDna() },
                onJumpToWatch = { onOpenDna() },
                onJumpToGood = { onOpenDna() },
            )
            "pgx" -> PgxPanelCard(model = dnaSuite.pgx)
            "nutrigenomics" -> NutrigenomicsPanelCard(model = dnaSuite.nutrigenomics)
            "athletic" -> AthleticPanelCard(model = dnaSuite.athletic)
            "sleep" -> SleepPanelCard(model = dnaSuite.sleep)
            "cardio" -> CardioPanelCard(model = dnaSuite.cardio)
            "neuro" -> NeuroPanelCard(model = dnaSuite.neuro)
            "immune" -> ImmunePanelCard(model = dnaSuite.immune)
            "sensory" -> SensoryTraitsCard(model = dnaSuite.sensory)
            "scores" -> {
                var expandedScoreKeys by remember { mutableStateOf(emptySet<String>()) }
                CompositeScoresCard(
                    model = dnaSuite.scores,
                    expandedScoreKeys = expandedScoreKeys,
                    onToggleScore = { key ->
                        expandedScoreKeys = if (key in expandedScoreKeys) {
                            expandedScoreKeys - key
                        } else {
                            expandedScoreKeys + key
                        }
                    },
                )
            }
            "dna_ring_synergy" -> {
                DnaSynergyCardView(ctx = ctx, dnaSuite = dnaSuite)
                return@Column
            }
        }

        StandaloneWidgetGuideBar(
            widgetId = widgetId,
            inspector = inspector,
            defaultTrust = DataTrustLevel.DERIVED,
        )
    }
}

/**
 * Compact guide and Full-Data Inspector action strip attached below standalone Overview and DNA
 * cards so non-DomainCard Dashboard widgets also expose data-trust pills, plain-English guides,
 * and 1-tap full-data modal inspection.
 */
@Composable
private fun StandaloneWidgetGuideBar(
    widgetId: String,
    inspector: AllTimeSeriesData?,
    defaultTrust: DataTrustLevel? = null,
) {
    val colors = Obs.colors
    val isNightSpec = Obs.isNightSpec
    val guide = remember(widgetId) { WidgetGuideRegistry.lookup(widgetId) }
    val trust = guide?.trustLevel ?: defaultTrust
    val hasSeries = inspector?.points?.any { it.value.isFinite() } == true
    val hasDetails = inspector?.detailRows?.isNotEmpty() == true
    val canInspect = hasSeries || hasDetails
    if (guide == null && trust == null && !canInspect) return

    var aboutOpen by remember { mutableStateOf(false) }
    var inspectOpen by remember { mutableStateOf(false) }
    val resolvedRefs = remember(guide) {
        guide?.citationKeys?.flatMap { CitationRegistry.resolveAll(it) }?.distinctBy { it.key }.orEmpty()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp)
            .animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (guide != null) {
                Text(
                    text = if (aboutOpen) "hide details" else "what this means",
                    modifier = Modifier.clickable { aboutOpen = !aboutOpen },
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    color = colors.link,
                )
            }
            if (trust != null) {
                DataTrustPill(trustLevel = trust)
            }
            Spacer(Modifier.weight(1f))
            if (canInspect) {
                val pillShape = RoundedCornerShape(if (isNightSpec) 8.dp else 6.dp)
                Text(
                    text = if (hasSeries) "↗ All time" else "↗ Full data",
                    modifier = Modifier
                        .clip(pillShape)
                        .background(if (isNightSpec) colors.surfaceElevated else colors.paper)
                        .border(
                            BorderStroke(0.8.dp, if (isNightSpec) colors.borderGlow else colors.rule),
                            pillShape,
                        )
                        .clickable(role = Role.Button) { inspectOpen = true }
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.link,
                )
            }
        }

        if (aboutOpen && guide != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .obsCard(padding = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = guide.whatItMeans,
                    fontFamily = Obs.prose,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = colors.ink,
                )
                Text(
                    text = guide.whatMovesIt,
                    fontFamily = Obs.prose,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = colors.ink2,
                )
                guide.trustNote?.takeIf { it.isNotBlank() }?.let { note ->
                    Text(
                        text = note,
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        color = colors.muted,
                    )
                }
                if (resolvedRefs.isNotEmpty()) {
                    CitationReferenceList(refs = resolvedRefs)
                }
            }
        }
    }

    if (inspectOpen && inspector != null) {
        AllTimeGraphDialog(
            data = inspector,
            onDismiss = { inspectOpen = false },
        )
    }
}

private fun buildDnaPanelInspector(
    panelKey: String,
    dnaSuite: DnaPanelsEngine.DnaSuiteSnapshot?,
): AllTimeSeriesData? {
    if (dnaSuite == null) return null
    val cov = dnaSuite.coverage
    val baseRows = mutableListOf(
        WidgetInspectorRow("Genome build", cov.genomeBuild ?: "Unknown"),
        WidgetInspectorRow("Source file", cov.fileName),
        WidgetInspectorRow("Matched traits", "${cov.matchedTraits} of ${cov.totalTraits}"),
        WidgetInspectorRow("Call rate", String.format(Locale.US, "%.1f%%", cov.callRatePct)),
    )
    if (panelKey == "scores") {
        for (item in dnaSuite.scores.allScores) {
            baseRows.add(
                WidgetInspectorRow(
                    label = item.name,
                    value = item.bandLabel ?: "Scored",
                    detail = "${item.matched}/${item.total} variants matched",
                )
            )
        }
    } else if (panelKey == "category_matrix") {
        for (cat in dnaSuite.categoryMatrix.rows) {
            baseRows.add(
                WidgetInspectorRow(
                    label = cat.displayName,
                    value = "${cat.matched}/${cat.total} called",
                    detail = "${cat.good} favorable · ${cat.neutral} typical · ${cat.watch} watch",
                )
            )
        }
    }
    return AllTimeSeriesData(
        title = "DNA Lab Panel (${panelKey.replace('_', ' ')})",
        unit = "",
        points = emptyList(),
        showAverageLine = false,
        detailRows = baseRows,
    )
}

@Composable
private fun WidgetPortalHeader(
    tag: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    val colors = Obs.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = tag.uppercase(Locale.US),
            fontFamily = Obs.mono,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 1.4.sp,
            color = colors.muted,
        )
        Spacer(Modifier.weight(1f))
        Text(
            text = actionLabel,
            modifier = Modifier
                .clickable(onClick = onAction)
                .padding(vertical = 2.dp),
            fontFamily = Obs.mono,
            fontSize = 11.sp,
            color = colors.link,
        )
    }
}
