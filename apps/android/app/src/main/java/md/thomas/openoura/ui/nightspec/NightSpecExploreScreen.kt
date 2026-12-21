package md.thomas.openoura.ui.nightspec

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import md.thomas.openoura.cards.core.AllTimeGraphDialog
import md.thomas.openoura.cards.core.AllTimeGraphEngine
import md.thomas.openoura.cards.core.AllTimeRange
import md.thomas.openoura.cards.core.AllTimeSeriesData
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CitationRef
import md.thomas.openoura.cards.core.CitationRegistry
import md.thomas.openoura.cards.core.CitationSourceKind
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.LocalCitationOpener
import md.thomas.openoura.cards.core.PdfPaperCache
import md.thomas.openoura.cards.core.SummaryAllTimeSeries
import md.thomas.openoura.cards.dashboard.DashboardConfig
import md.thomas.openoura.cards.dashboard.DashboardDomainCache
import md.thomas.openoura.cards.dashboard.DashboardPresetStrip
import md.thomas.openoura.cards.dashboard.DashboardPresetsEngine
import md.thomas.openoura.cards.dashboard.DashboardWidgetActions
import md.thomas.openoura.cards.dashboard.DashboardWidgetItem
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.VitalKind
import md.thomas.openoura.dna.DnaPanelsEngine
import md.thomas.openoura.homelab.HubPaperEntry
import md.thomas.openoura.homelab.ManziSync
import md.thomas.openoura.trends.TrendMetric
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.SummaryViewModel
import md.thomas.openoura.ui.monotonePath
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private val TABULAR = TextStyle(fontFeatureSettings = "tnum")

enum class NightSpecExploreSection(val label: String) {
    TRENDS("Trends"),
    DASHBOARD("142 Widgets"),
    DOMAINS("8 Domains"),
    PAPERS("Papers"),
}

/**
 * Night Spec Tab 4 (`Explore` / `Data`):
 * - **Trends Explorer**: `7D / 30D / 90D / 1Y / ALL` range chips, `#727778` average line,
 *   P25 to P75 typical-range band, `Trending up` / `Trending down` discovery tags, and full history modal.
 * - **142-Widget Dashboard & Presets Studio**: full preset switcher, editor launcher, and live widgets.
 * - **8 Domain Deep-Dive Portals + All Days + DNA Lab**.
 * - **Research Papers Drawer**: searchable cited study catalog integrated with `/api/papers` and
 *   the native in-app `PdfPaperViewerDialog`.
 */
@Composable
fun NightSpecExploreScreen(
    vm: SummaryViewModel,
    dashboardConfig: DashboardConfig,
    dnaSuite: DnaPanelsEngine.DnaSuiteSnapshot?,
    dnaMatchedCount: Int?,
    syncBusy: Boolean,
    recentlySynced: Boolean,
    syncPhaseText: String,
    onToggleClassic: () -> Unit,
    onOpenSettings: () -> Unit,
    onSelectPreset: (String) -> Unit,
    onOpenEditor: () -> Unit,
    onOpenDomain: (DataDomain) -> Unit,
    onOpenTrendMetric: (TrendMetric) -> Unit,
    onOpenDna: () -> Unit,
    onOpenAllDays: () -> Unit,
    onOpenDay: (String, Boolean) -> Unit,
    onOpenVital: (VitalKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val citationOpener = LocalCitationOpener.current
    val summary = vm.summary
    var activeSection by remember { mutableStateOf(NightSpecExploreSection.TRENDS) }
    var selectedMetric by remember { mutableStateOf(TrendMetric.HRV) }
    var selectedRange by remember { mutableStateOf(AllTimeRange.D30) }
    var activeModalSeries by remember { mutableStateOf<AllTimeSeriesData?>(null) }

    var paperQuery by remember { mutableStateOf("") }
    var paperKindFilter by remember { mutableStateOf<CitationSourceKind?>(null) }
    var hubPapers by remember { mutableStateOf<Map<String, HubPaperEntry>>(emptyMap()) }

    LaunchedEffect(activeSection) {
        if (activeSection == NightSpecExploreSection.PAPERS) {
            hubPapers = withContext(Dispatchers.IO) {
                ManziSync.fetchPapersIndex(context)
            }
        }
    }

    val batteryPct = summary?.device?.batteryPct?.takeIf { it in 0..100 }
        ?: vm.rawTelemetry.batterySamples.lastOrNull()?.pct?.takeIf { it in 0..100 }

    val cardCtx = remember(summary, vm.hourlyHrRaw, vm.quickRaw, vm.livePulse, vm.rawTelemetry, vm.rawEvents) {
        summary?.let {
            CardContext(
                summary = it,
                hourlyHrRaw = vm.hourlyHrRaw,
                quickRaw = vm.quickRaw,
                livePulse = vm.livePulse,
                telemetry = vm.rawTelemetry,
                events = vm.rawEvents,
            )
        }
    }
    val domainCache = remember(cardCtx) { cardCtx?.let(::DashboardDomainCache) }
    val activePreset = remember(dashboardConfig) { DashboardPresetsEngine.activePreset(dashboardConfig) }
    val widgetActions = remember(onOpenDay, onOpenVital, onOpenDomain, onOpenTrendMetric, onOpenDna, onOpenSettings) {
        DashboardWidgetActions(
            onOpenDay = onOpenDay,
            onOpenVital = onOpenVital,
            onOpenDomain = onOpenDomain,
            onOpenTrendMetric = onOpenTrendMetric,
            onOpenDna = onOpenDna,
            onOpenSync = onOpenSettings,
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(NightSpecPalette.backdropBrush()),
        contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "explore_top_bar") {
            NightSpecTopBar(
                title = "Explore",
                syncBusy = syncBusy,
                recentlySynced = recentlySynced,
                syncPhaseText = syncPhaseText,
                batteryPct = batteryPct,
                onToggleClassic = onToggleClassic,
                onOpenSettings = onOpenSettings,
            )
        }

        // 4 Explore Mode Tabs
        item(key = "explore_section_tabs") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (sec in NightSpecExploreSection.entries) {
                    val active = sec == activeSection
                    val shape = RoundedCornerShape(10.dp)
                    Text(
                        text = sec.label,
                        modifier = Modifier
                            .clip(shape)
                            .background(if (active) NightSpecPalette.LightBlue else NightSpecPalette.GrayDark)
                            .border(
                                BorderStroke(1.dp, if (active) NightSpecPalette.LightBlue else NightSpecPalette.GrayMedium),
                                shape,
                            )
                            .clickable(role = Role.Tab) { activeSection = sec }
                            .padding(horizontal = 13.dp, vertical = 7.dp),
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        color = if (active) NightSpecPalette.CanvasBlack else NightSpecPalette.WarmOffWhite,
                    )
                }
            }
        }

        when (activeSection) {
            NightSpecExploreSection.TRENDS -> {
                item(key = "trends_explorer_card") {
                    NightSpecTrendsExplorerCard(
                        summary = summary,
                        selectedMetric = selectedMetric,
                        selectedRange = selectedRange,
                        onSelectMetric = { selectedMetric = it },
                        onSelectRange = { selectedRange = it },
                        onOpenFullTrendsScreen = { onOpenTrendMetric(selectedMetric) },
                        onOpenHistoryTable = { series -> activeModalSeries = series },
                    )
                }

                // Quick shortcuts into 8 Domains & Dashboard Studio right under Trends
                item(key = "explore_quick_portals") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        PortalShortcutTile(
                            title = "142-Widget Studio",
                            subtitle = "${dashboardConfig.presets.size} presets · Customize",
                            onClick = { activeSection = NightSpecExploreSection.DASHBOARD },
                            modifier = Modifier.weight(1f),
                        )
                        PortalShortcutTile(
                            title = "Research Papers",
                            subtitle = "${CitationRegistry.all.size} cited studies & PDFs",
                            onClick = { activeSection = NightSpecExploreSection.PAPERS },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            NightSpecExploreSection.DASHBOARD -> {
                item(key = "dashboard_studio_header") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .nightSpecCard(padding = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Dashboard & Presets Studio",
                                    fontFamily = Obs.serif,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = NightSpecPalette.CoolOffWhite,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "142 widgets across all 8 domains",
                                    fontFamily = Obs.mono,
                                    fontSize = 11.sp,
                                    color = NightSpecPalette.GrayLightest,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Text(
                                text = "Edit Studio ›",
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(NightSpecPalette.BlueDarkDelta)
                                    .clickable(onClick = onOpenEditor)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                fontFamily = Obs.mono,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = NightSpecPalette.CoolOffWhite,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }

                        DashboardPresetStrip(
                            config = dashboardConfig,
                            onSelectPreset = onSelectPreset,
                            onOpenEditor = onOpenEditor,
                        )
                    }
                }

                if (cardCtx != null && domainCache != null) {
                    items(
                        items = activePreset.widgetIds,
                        key = { wid -> "ns-dash:${activePreset.id}:$wid" },
                    ) { widgetId ->
                        DashboardWidgetItem(
                            widgetId = widgetId,
                            ctx = cardCtx,
                            domainCache = domainCache,
                            dnaSuite = dnaSuite,
                            actions = widgetActions,
                        )
                    }
                }
            }

            NightSpecExploreSection.DOMAINS -> {
                val domainPairs = DataDomain.entries.chunked(2)
                for ((rowIdx, pair) in domainPairs.withIndex()) {
                    item(key = "domain_row_$rowIdx") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            for (dom in pair) {
                                PortalShortcutTile(
                                    title = dom.title,
                                    subtitle = dom.description,
                                    onClick = { onOpenDomain(dom) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                        }
                    }
                }

                item(key = "domains_extra_row") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        PortalShortcutTile(
                            title = "All Days",
                            subtitle = "${summary?.days?.size ?: 0} recorded sleep & activity reports",
                            onClick = onOpenAllDays,
                            modifier = Modifier.weight(1f),
                        )
                        PortalShortcutTile(
                            title = "DNA Lab",
                            subtitle = dnaMatchedCount?.let { "$it matched traits & PGS" } ?: "Local VCF traits & PGS",
                            onClick = onOpenDna,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            NightSpecExploreSection.PAPERS -> {
                item(key = "papers_search_and_filter") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .nightSpecCard(padding = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Cited Research Library (${CitationRegistry.all.size} papers)",
                            fontFamily = Obs.prose,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = NightSpecPalette.CoolOffWhite,
                        )
                        Text(
                            text = "Open-access PDFs and Manzi hub /api/papers documents open directly in the built-in PDF viewer.",
                            fontFamily = Obs.prose,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = NightSpecPalette.GrayLightest,
                        )

                        BasicTextField(
                            value = paperQuery,
                            onValueChange = { paperQuery = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                fontFamily = Obs.mono,
                                fontSize = 13.sp,
                                color = NightSpecPalette.WarmOffWhite,
                            ),
                            cursorBrush = SolidColor(NightSpecPalette.LightBlue),
                            decorationBox = { inner ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(NightSpecPalette.GrayDarkest)
                                        .border(BorderStroke(1.dp, NightSpecPalette.GrayMedium), RoundedCornerShape(8.dp))
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                ) {
                                    if (paperQuery.isEmpty()) {
                                        Text(
                                            text = "Search author, year, or topic...",
                                            fontFamily = Obs.mono,
                                            fontSize = 12.sp,
                                            color = NightSpecPalette.GrayLight,
                                        )
                                    }
                                    inner()
                                }
                            },
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            FilterChipSmall(
                                label = "All",
                                active = paperKindFilter == null,
                                onClick = { paperKindFilter = null },
                            )
                            for (kind in CitationSourceKind.entries) {
                                FilterChipSmall(
                                    label = kind.shortLabel,
                                    active = paperKindFilter == kind,
                                    onClick = { paperKindFilter = kind },
                                )
                            }
                        }
                    }
                }

                val filteredPapers = CitationRegistry.all.filter { ref ->
                    val kindOk = paperKindFilter == null || ref.kind == paperKindFilter
                    val q = paperQuery.trim().lowercase(Locale.US)
                    val queryOk = q.isEmpty() ||
                        ref.key.lowercase(Locale.US).contains(q) ||
                        ref.title.lowercase(Locale.US).contains(q)
                    kindOk && queryOk
                }

                items(
                    items = filteredPapers,
                    key = { ref -> "paper:${ref.key}" },
                ) { ref ->
                    val hubEntry = hubPapers[ManziSync.normalizePaperKey(ref.key)]
                    val cachedLocally = remember(ref.key) {
                        PdfPaperCache.isCachedPdfValid(PdfPaperCache.cacheFileFor(context.cacheDir, ref.key))
                    }
                    PaperLibraryRow(
                        ref = ref,
                        hubOpenPdf = hubEntry?.isOpenPdf == true,
                        cachedLocally = cachedLocally,
                        onClick = { citationOpener(context, ref) },
                    )
                }
            }
        }
    }

    activeModalSeries?.let { modalData ->
        AllTimeGraphDialog(
            data = modalData,
            onDismiss = { activeModalSeries = null },
        )
    }
}

@Composable
private fun NightSpecTrendsExplorerCard(
    summary: Summary?,
    selectedMetric: TrendMetric,
    selectedRange: AllTimeRange,
    onSelectMetric: (TrendMetric) -> Unit,
    onSelectRange: (AllTimeRange) -> Unit,
    onOpenFullTrendsScreen: () -> Unit,
    onOpenHistoryTable: (AllTimeSeriesData) -> Unit,
) {
    val series = remember(summary, selectedMetric) {
        summary?.let { SummaryAllTimeSeries.forTrend(it, selectedMetric) }
    }
    val stats = remember(series, selectedRange) {
        series?.let { AllTimeGraphEngine.slice(it.points, selectedRange) }
    }
    val renderPts = remember(stats) {
        stats?.let { AllTimeGraphEngine.downsampleForRender(it.visible, 160) }.orEmpty()
    }

    // Discovery direction tag (`Trending up` / `Trending down` / `Steady pattern`)
    val discoveryLabel = remember(stats) {
        if (stats == null || stats.visible.size < 6) {
            null
        } else {
            val recentAvg = stats.visible.takeLast(minOf(5, stats.visible.size / 2)).map { it.value }.average()
            val delta = AllTimeGraphEngine.deltaVsAverage(recentAvg, stats.mean)
            val pct = delta.deltaPct ?: 0.0
            when {
                pct >= 4.0 -> "Trending up (${delta.shortPctText} recent vs avg)"
                pct <= -4.0 -> "Trending down (${delta.shortPctText} recent vs avg)"
                else -> "Steady pattern around average"
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .nightSpecCard(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Trends Explorer",
                fontFamily = Obs.serif,
                fontSize = 20.sp,
                fontWeight = FontWeight.Medium,
                color = NightSpecPalette.CoolOffWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "Layered Trends ›",
                modifier = Modifier.clickable(onClick = onOpenFullTrendsScreen),
                fontFamily = Obs.mono,
                fontSize = 11.sp,
                color = NightSpecPalette.LightBlue,
                maxLines = 1,
                softWrap = false,
            )
        }

        // Metric chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (metric in TrendMetric.entries) {
                FilterChipSmall(
                    label = metric.title,
                    active = metric == selectedMetric,
                    onClick = { onSelectMetric(metric) },
                )
            }
        }

        // Time range chips: 7D | 30D | 90D | 1Y | ALL
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (r in AllTimeRange.entries) {
                FilterChipSmall(
                    label = r.label,
                    active = r == selectedRange,
                    onClick = { onSelectRange(r) },
                )
            }
        }

        if (stats == null || renderPts.isEmpty() || series == null) {
            EmptyChartPlaceholder("No recorded history for ${selectedMetric.title} yet.", 190.dp)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "AVERAGE (${selectedRange.label})",
                    fontFamily = Obs.mono,
                    fontSize = 9.sp,
                    color = NightSpecPalette.GrayLightest,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Text(
                        text = selectedMetric.formatValue(stats.mean),
                        fontFamily = Obs.serif,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Medium,
                        color = NightSpecPalette.CoolOffWhite,
                        style = TABULAR,
                        maxLines = 1,
                    )
                    Text(
                        text = "Typical ${selectedMetric.formatValue(stats.p25)} to ${selectedMetric.formatValue(stats.p75)}",
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = NightSpecPalette.GrayLightest,
                        style = TABULAR,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                discoveryLabel?.let { tag ->
                    Text(
                        text = tag,
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = NightSpecPalette.LightBlue,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(190.dp)
                    .clickable { onOpenHistoryTable(series) },
            ) {
                val padX = 10.dp.toPx()
                val padY = 12.dp.toPx()
                val plotW = max(1f, size.width - padX * 2f)
                val plotH = max(1f, size.height - padY * 2f)

                val span = max(stats.max - stats.min, 1e-3)
                val lo = stats.min - span * 0.14
                val hi = stats.max + span * 0.14
                val dSpan = max(hi - lo, 1e-6)
                fun yFor(v: Double): Float = padY + plotH * (1f - ((v - lo) / dSpan).coerceIn(0.0, 1.0).toFloat())

                // P25..P75 typical range band
                val y75 = yFor(stats.p75)
                val y25 = yFor(stats.p25)
                drawRect(
                    color = NightSpecPalette.LightBlue.copy(alpha = 0.15f),
                    topLeft = Offset(padX, minOf(y75, y25)),
                    size = Size(plotW, max(2.dp.toPx(), abs(y25 - y75))),
                )

                // Prominent #727778 dashed average line
                val meanY = yFor(stats.mean)
                drawLine(
                    color = NightSpecPalette.ChartAverageLine,
                    start = Offset(padX, meanY),
                    end = Offset(padX + plotW, meanY),
                    strokeWidth = 1.4.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f)),
                )

                val pts = renderPts.mapIndexed { idx, p ->
                    val x = if (renderPts.size == 1) padX + plotW * 0.5f
                    else padX + plotW * (idx.toFloat() / (renderPts.size - 1).toFloat())
                    Offset(x, yFor(p.value))
                }
                if (pts.size == 1) {
                    drawCircle(NightSpecPalette.LightBlue, radius = 4.5.dp.toPx(), center = pts[0])
                } else {
                    val path = monotonePath(pts)
                    val area = Path().apply {
                        addPath(path)
                        lineTo(pts.last().x, padY + plotH)
                        lineTo(pts.first().x, padY + plotH)
                        close()
                    }
                    drawPath(
                        path = area,
                        brush = Brush.verticalGradient(
                            colors = listOf(NightSpecPalette.LightBlue.copy(alpha = 0.25f), Color.Transparent),
                            startY = padY,
                            endY = padY + plotH,
                        ),
                    )
                    drawPath(
                        path = path,
                        color = NightSpecPalette.LightBlue,
                        style = Stroke(width = 2.1.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "${stats.startDay} to ${stats.endDay}",
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = NightSpecPalette.GrayLightest,
                    style = TABULAR,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "Scrub & History ↗",
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(NightSpecPalette.BlueDarkDelta)
                        .clickable { onOpenHistoryTable(series) }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = NightSpecPalette.CoolOffWhite,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun PortalShortcutTile(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .nightSpecCard(padding = 14.dp)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            text = title,
            fontFamily = Obs.prose,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = NightSpecPalette.CoolOffWhite,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = subtitle,
            fontFamily = Obs.prose,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = NightSpecPalette.GrayLightest,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PaperLibraryRow(
    ref: CitationRef,
    hubOpenPdf: Boolean,
    cachedLocally: Boolean,
    onClick: () -> Unit,
) {
    val canOpenInApp = cachedLocally || hubOpenPdf || ref.kind == CitationSourceKind.PDF || ref.kind == CitationSourceKind.ARXIV
    val badgeText = when {
        cachedLocally -> "Cached PDF · In-App"
        hubOpenPdf -> "Hub PDF · In-App"
        canOpenInApp -> "${ref.kind.shortLabel} · In-App PDF"
        else -> "${ref.kind.badgeHint} ↗"
    }
    val badgeAccent = if (canOpenInApp) NightSpecPalette.LightBlue else NightSpecPalette.GrayLightest

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .nightSpecCard(padding = 14.dp)
            .clickable(role = Role.Button, onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = ref.key,
                fontFamily = Obs.mono,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = NightSpecPalette.WarmOffWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            NightSpecProvenancePill(
                label = badgeText,
                accent = badgeAccent,
            )
        }
        Text(
            text = ref.title,
            fontFamily = Obs.prose,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            color = NightSpecPalette.GrayLightest,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun FilterChipSmall(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Text(
        text = label,
        modifier = Modifier
            .clip(shape)
            .background(if (active) NightSpecPalette.BlueDarkDelta else NightSpecPalette.GrayDarkest)
            .border(
                BorderStroke(1.dp, if (active) NightSpecPalette.LightBlue else NightSpecPalette.GrayMedium),
                shape,
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        fontFamily = Obs.mono,
        fontSize = 10.sp,
        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
        color = if (active) NightSpecPalette.CoolOffWhite else NightSpecPalette.GrayLightest,
        maxLines = 1,
        softWrap = false,
    )
}
