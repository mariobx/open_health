package md.thomas.openoura.cards.dashboard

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
import md.thomas.openoura.cards.activity.buildActivityCardEntries
import md.thomas.openoura.cards.body.buildBodyCardEntries
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DomainCard
import md.thomas.openoura.cards.core.DomainCardEntry
import md.thomas.openoura.cards.core.SummaryAllTimeSeries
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
    val overviewKey = DashboardWidgetCatalog.extractOverviewKey(widgetId)
    if (overviewKey != null) {
        OverviewWidget(
            key = overviewKey,
            summary = ctx.summary,
            actions = actions,
            modifier = modifier,
        )
        return
    }

    val domainPair = DashboardWidgetCatalog.extractDomainCardKey(widgetId)
    if (domainPair != null) {
        val (domain, cardKey) = domainPair
        val entry = domainCache.find(domain, cardKey) ?: return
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
        return
    }

    val trendMetricId = DashboardWidgetCatalog.extractTrendMetricId(widgetId)
    if (trendMetricId != null) {
        val metric = TrendMetric.entries.firstOrNull { it.id == trendMetricId } ?: return
        DashboardTrendWidget(
            summary = ctx.summary,
            metric = metric,
            onOpenFull = { actions.onOpenTrendMetric(metric) },
            modifier = modifier,
        )
        return
    }

    val dnaKey = DashboardWidgetCatalog.extractDnaCardKey(widgetId)
    if (dnaKey != null) {
        DnaDashboardWidget(
            panelKey = dnaKey,
            ctx = ctx,
            dnaSuite = dnaSuite,
            onOpenDna = actions.onOpenDna,
            modifier = modifier,
        )
    }
}

/**
 * Horizontal Quiet Ink preset switcher strip with a trailing `+ edit` chip to open
 * [DashboardEditorScreen].
 */
@Composable
fun DashboardPresetStrip(
    config: DashboardConfig,
    onSelectPreset: (String) -> Unit,
    onOpenEditor: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val ringDark = Obs.isRingDark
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
            val activeBg = if (ringDark) colors.accentAction else colors.ink
            val inactiveBg = if (ringDark) colors.surfaceElevated else colors.rule.copy(alpha = 0.22f)
            val activeFg = if (ringDark) colors.paper else colors.paper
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
                .background(if (ringDark) colors.surfaceElevated else colors.rule.copy(alpha = 0.30f))
                .border(
                    BorderStroke(1.dp, if (ringDark) colors.accentAction.copy(alpha = 0.55f) else colors.ink2.copy(alpha = 0.45f)),
                    pillShape,
                )
                .clickable(onClick = onOpenEditor)
                .padding(horizontal = 14.dp, vertical = 7.dp),
            fontFamily = Obs.mono,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (ringDark) colors.link else colors.ink,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun OverviewWidget(
    key: String,
    summary: Summary,
    actions: DashboardWidgetActions,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    when (key) {
        "today" -> {
            val today = summary.days.firstOrNull()
            if (today != null) {
                TodayCard(
                    s = summary,
                    day = today,
                    onSleep = { actions.onOpenDay(today, true) },
                    onActivity = { actions.onOpenDay(today, false) },
                    modifier = modifier,
                )
            } else {
                Column(
                    modifier = modifier.fillMaxWidth().obsCard(),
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
            Box(modifier = modifier.fillMaxWidth()) {
                VitalsGrid(summary, actions.onOpenVital)
            }
        }

        "digest" -> {
            val digest = summary.digest?.trim().orEmpty()
            Column(
                modifier = modifier.fillMaxWidth().obsCard(),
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
                CardioCard(summary.cardio, summary.fitness, modifier = modifier)
            } else {
                DomainCard(
                    title = "Cardio & VO2max",
                    question = "How do your estimated vascular age and aerobic capacity look?",
                    state = CardState.NeedsData("days with profile or PWV", 0, 1),
                    source = "Summary.cardio, Summary.fitness",
                    method = "Reads vascular age, pulse wave velocity, and estimated VO2max from your local summary.",
                    modifier = modifier,
                ) {}
            }
        }

        "device_summary" -> {
            val device = summary.device
            if (device != null) {
                Column(
                    modifier = modifier.fillMaxWidth().obsCard(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Rule("ring")
                    ObsStat("serial", device.serial ?: "—")
                    ObsStat("firmware", device.firmware ?: "—")
                    ObsStat(
                        "battery",
                        device.batteryPct?.let { "$it%" } ?: "—",
                        accent = if ((device.batteryPct ?: 100) < 20) colors.bad else colors.ink,
                    )
                    ObsStat(
                        "synced",
                        listOfNotNull(device.synced, device.syncedHm).joinToString(" ").ifBlank { "—" },
                    )
                    ObsStat("days", fmt(device.daysOfData))
                    ObsStat("nights", device.nights?.toString() ?: "—")
                }
            } else {
                Column(
                    modifier = modifier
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
}

@Composable
private fun DashboardTrendWidget(
    summary: Summary,
    metric: TrendMetric,
    onOpenFull: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val ringDark = Obs.isRingDark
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
                        val activeBg = if (ringDark) colors.accentAction else colors.ink
                        val inactiveBg = if (ringDark) colors.surfaceElevated else colors.rule.copy(alpha = 0.22f)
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
    panelKey: String,
    ctx: CardContext,
    dnaSuite: DnaPanelsEngine.DnaSuiteSnapshot?,
    onOpenDna: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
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
            "dna_ring_synergy" -> DnaSynergyCardView(ctx = ctx, dnaSuite = dnaSuite)
        }
    }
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
