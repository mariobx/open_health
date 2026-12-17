package md.thomas.openoura.dna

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import md.thomas.openoura.ui.ActionRow
import md.thomas.openoura.ui.EmptyNote
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsStat
import md.thomas.openoura.ui.ObsTag
import md.thomas.openoura.ui.Rule
import md.thomas.openoura.ui.Segmented
import md.thomas.openoura.ui.Sheet
import md.thomas.openoura.ui.obsCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private const val FILTER_ALL = "__all__"
private const val FILTER_WATCH = "__watch__"
private const val FILTER_GOOD = "__good__"
private const val FILTER_SCORES = "__scores__"

/**
 * Native Android DNA Lab in the Quiet Ink idiom.
 *
 * Loads the private offline cache instantaneously on open, fetches updates from the user's
 * homelab `oura-dna` service over Basic Auth + `X-Oura-Dash: 1`, synthesizes APOE & MTHFR
 * compound insights, supports live lookup across all ~595k SNPs, and lets the user pull
 * public EBI PGS Catalog scores directly onto their hub.
 */
@Composable
fun DnaScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Obs.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var report by remember { mutableStateOf<DnaReport?>(null) }
    var cachedAtMs by remember { mutableStateOf<Long?>(null) }
    var loading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    var selectedFilter by remember { mutableStateOf(FILTER_ALL) }
    var showMissingTraits by remember { mutableStateOf(false) }
    var expandedTraitKeys by remember { mutableStateOf(emptySet<String>()) }
    var expandedScoreIds by remember { mutableStateOf(emptySet<String>()) }

    // Live 595k SNP lookup state
    var lookupQuery by remember { mutableStateOf("") }
    var lookupBusy by remember { mutableStateOf(false) }
    var lookupResult by remember { mutableStateOf<DnaLookupResult?>(null) }
    var lookupError by remember { mutableStateOf<String?>(null) }

    // EBI PGS Catalog fetcher state
    var pgsInput by remember { mutableStateOf("") }
    var pgsBusy by remember { mutableStateOf(false) }
    var pgsStatus by remember { mutableStateOf<String?>(null) }
    var pgsStatusIsError by remember { mutableStateOf(false) }

    fun refreshFromHub() {
        if (loading) return
        scope.launch {
            loading = true
            errorMessage = null
            val res = withContext(Dispatchers.IO) { DnaRepository.fetchFullReport(context) }
            res.onSuccess { fresh ->
                report = fresh
                cachedAtMs = DnaRepository.cachedAtMs(context)
            }.onFailure { err ->
                errorMessage = err.message ?: "failed to load DNA report from hub"
            }
            loading = false
        }
    }

    fun runLookup() {
        val activeFile = report?.file?.takeIf { it.isNotBlank() } ?: return
        val q = lookupQuery.trim()
        if (q.isEmpty() || lookupBusy) return
        scope.launch {
            lookupBusy = true
            lookupError = null
            val res = withContext(Dispatchers.IO) { DnaRepository.lookupSnp(context, activeFile, q) }
            res.onSuccess { found ->
                lookupResult = found
            }.onFailure { err ->
                lookupResult = null
                lookupError = err.message ?: "lookup failed"
            }
            lookupBusy = false
        }
    }

    fun fetchAndScorePgs() {
        if (pgsBusy || loading) return
        val normalized = normalizePgsId(pgsInput)
        if (normalized == null) {
            pgsStatus = "Enter a valid ID like PGS000018 (PGS + 6 digits)."
            pgsStatusIsError = true
            return
        }
        scope.launch {
            pgsBusy = true
            pgsStatus = "Downloading $normalized onto hub…"
            pgsStatusIsError = false
            val addRes = withContext(Dispatchers.IO) { DnaRepository.fetchPgsScore(context, normalized) }
            addRes.onSuccess { msg ->
                pgsInput = ""
                pgsStatus = "$msg — re-scoring genome…"
                pgsStatusIsError = false
                loading = true
                val reportRes = withContext(Dispatchers.IO) { DnaRepository.fetchFullReport(context) }
                reportRes.onSuccess { fresh ->
                    report = fresh
                    cachedAtMs = DnaRepository.cachedAtMs(context)
                    pgsStatus = "$msg · scored"
                    pgsStatusIsError = false
                }.onFailure { err ->
                    pgsStatus = "$msg (re-score failed: ${err.message ?: "error"})"
                    pgsStatusIsError = true
                }
                loading = false
            }.onFailure { err ->
                pgsStatus = err.message ?: "failed to fetch $normalized"
                pgsStatusIsError = true
            }
            pgsBusy = false
        }
    }

    // Instant offline open; auto-fetch from hub when local cache is empty.
    LaunchedEffect(Unit) {
        val cached = withContext(Dispatchers.IO) { DnaRepository.loadCachedReport(context) }
        if (cached != null) {
            report = cached
            cachedAtMs = DnaRepository.cachedAtMs(context)
        } else {
            refreshFromHub()
        }
    }

    val insights = remember(report) { report?.let { deriveInsights(it) } }
    val dynamicCategories = remember(insights) {
        insights?.categoryCounts?.keys?.toList() ?: emptyList()
    }

    // Reset filter if a refreshed report no longer contains the selected dynamic category.
    LaunchedEffect(dynamicCategories) {
        if (selectedFilter !in setOf(FILTER_ALL, FILTER_WATCH, FILTER_GOOD, FILTER_SCORES) &&
            selectedFilter !in dynamicCategories
        ) {
            selectedFilter = FILTER_ALL
        }
    }

    val visibleTraits = remember(report, insights, selectedFilter, showMissingTraits) {
        val r = report ?: return@remember emptyList<DnaTraitResult>()
        val ins = insights ?: return@remember emptyList<DnaTraitResult>()
        val base = when (selectedFilter) {
            FILTER_SCORES -> emptyList()
            FILTER_WATCH -> ins.watchHighlights
            FILTER_GOOD -> ins.notableStrengths
            FILTER_ALL -> if (showMissingTraits) r.traits else r.traits.filter { it.found && !it.noCall }
            else -> r.traits.filter { trait ->
                val cat = trait.category.trim().ifEmpty { "Other" }
                cat == selectedFilter && (showMissingTraits || (trait.found && !trait.noCall))
            }
        }
        if (selectedFilter == FILTER_WATCH || selectedFilter == FILTER_GOOD) {
            base
        } else {
            base.sortedWith(
                compareBy<DnaTraitResult>(
                    { if (it.found && !it.noCall) 0 else 1 },
                    { magnitudeSortRank(it.interp?.magnitude) },
                    { it.category.lowercase(Locale.US) },
                    { it.name.lowercase(Locale.US) },
                )
            )
        }
    }

    val showScoresSection = report != null &&
        (selectedFilter == FILTER_SCORES || selectedFilter == FILTER_ALL)

    val formattedCacheStamp = remember(cachedAtMs) {
        cachedAtMs?.let { SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(it)) }
    }

    Box(modifier.fillMaxSize()) {
        Sheet("DNA Lab", onBack) {
            Column(Modifier.fillMaxSize()) {
                // Top inline status + refresh strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val statusLine = when {
                        loading && report == null -> "fetching genome report from hub…"
                        loading -> "refreshing from hub…"
                        formattedCacheStamp != null -> "offline cache · $formattedCacheStamp"
                        else -> "self-hosted homelab genetics"
                    }
                    Text(
                        text = statusLine,
                        fontFamily = Obs.mono,
                        fontSize = 11.sp,
                        color = colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(10.dp))
                    InlineActionPill(
                        label = if (loading) "syncing…" else "refresh",
                        enabled = !loading,
                        onClick = { refreshFromHub() },
                    )
                }

                val currentReport = report
                val currentInsights = insights

                if (currentReport == null || currentInsights == null) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().obsCard(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ObsTag("DNA LAB")
                            if (loading) {
                                EmptyNote("Scoring traits and polygenic models on your homelab hub…")
                            } else if (errorMessage != null) {
                                Text(
                                    text = errorMessage ?: "",
                                    fontFamily = Obs.mono,
                                    fontSize = 12.sp,
                                    color = colors.bad,
                                )
                                EmptyNote("Verify your Manzi hub URL and Basic Auth credentials in Sync, then retry.")
                                ActionRow("Retry DNA fetch from Hub") { refreshFromHub() }
                            } else {
                                EmptyNote("No cached DNA report on this device yet.")
                                ActionRow("Fetch DNA report from Hub") { refreshFromHub() }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 40.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        if (errorMessage != null) {
                            item(key = "transient-error") {
                                Text(
                                    text = errorMessage ?: "",
                                    fontFamily = Obs.mono,
                                    fontSize = 11.sp,
                                    color = colors.bad,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(colors.bad.copy(alpha = 0.08f), RoundedCornerShape(6.dp))
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                        }

                        // 1. Hero Summary Card
                        item(key = "hero-summary") {
                            HeroSummaryCard(report = currentReport, insights = currentInsights)
                        }

                        // 2. Compound Highlights Card (APOE / MTHFR)
                        if (currentInsights.apoe != null || currentInsights.mthfr != null) {
                            item(key = "compound-highlights") {
                                CompoundHighlightsCard(
                                    apoe = currentInsights.apoe,
                                    mthfr = currentInsights.mthfr,
                                )
                            }
                        }

                        // 3. Live 595k SNP Lookup Box
                        item(key = "snp-lookup") {
                            SnpLookupCard(
                                genomeFile = currentReport.file,
                                query = lookupQuery,
                                onQueryChange = { lookupQuery = it },
                                busy = lookupBusy,
                                result = lookupResult,
                                error = lookupError,
                                onLookup = { runLookup() },
                                onClear = {
                                    lookupQuery = ""
                                    lookupResult = null
                                    lookupError = null
                                },
                            )
                        }

                        // 4. Category Filter Strip
                        item(key = "filter-strip") {
                            CategoryFilterStrip(
                                selected = selectedFilter,
                                insights = currentInsights,
                                scoreCount = currentReport.scores.size,
                                categories = dynamicCategories,
                                onSelect = { selectedFilter = it },
                            )
                        }

                        // 5. Trait Section (hidden when filter == Scores)
                        if (selectedFilter != FILTER_SCORES) {
                            item(key = "traits-header") {
                                val headerTitle = when (selectedFilter) {
                                    FILTER_ALL -> "traits (${visibleTraits.size})"
                                    FILTER_WATCH -> "watch list (${visibleTraits.size})"
                                    FILTER_GOOD -> "notable strengths (${visibleTraits.size})"
                                    else -> "${selectedFilter.lowercase(Locale.US)} (${visibleTraits.size})"
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Rule(headerTitle)
                                    val canToggleMissing =
                                        currentInsights.missingCount > 0 &&
                                            selectedFilter != FILTER_WATCH &&
                                            selectedFilter != FILTER_GOOD
                                    if (canToggleMissing) {
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(
                                                text = if (showMissingTraits) {
                                                    "showing matched + uncalled"
                                                } else {
                                                    "${currentInsights.missingCount} uncalled hidden"
                                                },
                                                fontFamily = Obs.mono,
                                                fontSize = 11.sp,
                                                color = colors.muted,
                                            )
                                            Segmented(
                                                options = listOf("Matched", "All"),
                                                selectedIndex = if (showMissingTraits) 1 else 0,
                                                onSelect = { showMissingTraits = it == 1 },
                                            )
                                        }
                                    }
                                }
                            }

                            if (visibleTraits.isEmpty()) {
                                item(key = "traits-empty") {
                                    val msg = when (selectedFilter) {
                                        FILTER_WATCH -> "No matched traits currently flagged as watch."
                                        FILTER_GOOD -> "No matched traits flagged as notable strengths."
                                        else -> "No matched traits in this category."
                                    }
                                    EmptyNote(msg)
                                }
                            } else {
                                itemsIndexed(
                                    items = visibleTraits,
                                    key = { idx, t -> "trait-$idx-${t.id}-${t.rsid}" },
                                ) { _, trait ->
                                    val cardKey = "${trait.id}:${trait.rsid}"
                                    val expanded = cardKey in expandedTraitKeys
                                    TraitCard(
                                        trait = trait,
                                        expanded = expanded,
                                        onToggle = {
                                            expandedTraitKeys = if (expanded) {
                                                expandedTraitKeys - cardKey
                                            } else {
                                                expandedTraitKeys + cardKey
                                            }
                                        },
                                    )
                                }
                            }
                        }

                        // 6. Polygenic & Composite Scores Section
                        if (showScoresSection) {
                            item(key = "scores-header") {
                                Rule("polygenic & composite scores (${currentReport.scores.size})")
                            }

                            if (currentReport.scores.isEmpty()) {
                                item(key = "scores-empty") {
                                    EmptyNote("No polygenic scores evaluated yet. Add a PGS Catalog ID below.")
                                }
                            } else {
                                itemsIndexed(
                                    items = currentReport.scores,
                                    key = { idx, score -> "score-$idx-${score.source}-${score.id}" },
                                ) { _, score ->
                                    val scoreKey = "${score.source}:${score.id}"
                                    val showAll = scoreKey in expandedScoreIds
                                    ScoreCard(
                                        score = score,
                                        showAllContributors = showAll,
                                        onToggleContributors = {
                                            expandedScoreIds = if (showAll) {
                                                expandedScoreIds - scoreKey
                                            } else {
                                                expandedScoreIds + scoreKey
                                            }
                                        },
                                    )
                                }
                            }

                            item(key = "pgs-fetcher") {
                                PgsFetcherCard(
                                    pgsInput = pgsInput,
                                    onInputChange = { pgsInput = it },
                                    busy = pgsBusy,
                                    status = pgsStatus,
                                    statusIsError = pgsStatusIsError,
                                    onFetch = { fetchAndScorePgs() },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ── Section Composables ───────────────────────────────────────────────────────

@Composable
private fun HeroSummaryCard(report: DnaReport, insights: DnaInsights) {
    val colors = Obs.colors
    Column(
        modifier = Modifier.fillMaxWidth().obsCard(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ObsTag("GENOME SUMMARY")
            report.build?.takeIf { it.isNotBlank() }?.let { build ->
                MonoBadge(text = build, accent = colors.ink2)
            }
        }

        Text(
            text = report.file.ifBlank { "Unnamed genome" },
            fontFamily = Obs.serif,
            fontSize = 18.sp,
            fontWeight = FontWeight.Medium,
            color = colors.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "${insights.matchedCount} / ${insights.totalCount}",
                fontFamily = Obs.mono,
                fontSize = 24.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
            )
            Text(
                text = "traits matched",
                fontFamily = Obs.mono,
                fontSize = 12.sp,
                color = colors.ink2,
                modifier = Modifier.padding(bottom = 3.dp),
            )
            Spacer(Modifier.weight(1f))
            if (report.scores.isNotEmpty()) {
                Text(
                    text = "${report.scores.size} scores",
                    fontFamily = Obs.mono,
                    fontSize = 12.sp,
                    color = colors.muted,
                    modifier = Modifier.padding(bottom = 3.dp),
                )
            }
        }

        MagnitudeBar(
            good = insights.goodCount,
            neutral = insights.neutralCount,
            watch = insights.watchCount,
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CountLegendItem(color = colors.good, label = "Good", count = insights.goodCount)
            CountLegendItem(
                color = colors.chart.copy(alpha = 0.65f),
                label = "Neutral",
                count = insights.neutralCount,
            )
            CountLegendItem(color = colors.bad, label = "Watch", count = insights.watchCount)
        }

        if (insights.missingCount > 0) {
            ObsStat("uncalled / not on chip", "${insights.missingCount}", accent = colors.muted)
        }

        Text(
            text = "Educational only — not medical advice.",
            fontFamily = Obs.prose,
            fontSize = 11.sp,
            color = colors.muted,
        )
    }
}

@Composable
private fun MagnitudeBar(good: Int, neutral: Int, watch: Int, height: Dp = 10.dp) {
    val colors = Obs.colors
    val total = good + neutral + watch
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(height / 2)),
    ) {
        if (total <= 0) {
            drawRect(colors.rule, size = size)
            return@Canvas
        }
        val segments = listOf(
            colors.good to good,
            colors.chart.copy(alpha = 0.45f) to neutral,
            colors.bad to watch,
        ).filter { it.second > 0 }

        var x = 0f
        for ((color, count) in segments) {
            val w = size.width * (count.toFloat() / total.toFloat())
            drawRect(color = color, topLeft = Offset(x, 0f), size = Size(w + 0.5f, size.height))
            x += w
        }
    }
}

@Composable
private fun CountLegendItem(color: Color, label: String, count: Int) {
    val colors = Obs.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Text(
            text = "$label $count",
            fontFamily = Obs.mono,
            fontSize = 12.sp,
            color = colors.ink2,
        )
    }
}

@Composable
private fun CompoundHighlightsCard(apoe: ApoeSynthesis?, mthfr: MthfrSynthesis?) {
    val colors = Obs.colors
    Column(
        modifier = Modifier.fillMaxWidth().obsCard(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ObsTag("COMPOUND HIGHLIGHTS")

        apoe?.let { a ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "APOE Haplotype",
                        fontFamily = Obs.serif,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink,
                        modifier = Modifier.weight(1f),
                    )
                    MonoBadge(text = a.haplotype, accent = colors.ink)
                    MagnitudePill(magnitude = a.magnitude)
                }
                Text(
                    text = "rs429358 ${a.rs429358} · rs7412 ${a.rs7412}",
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    color = colors.muted,
                )
                Text(
                    text = a.summary,
                    fontFamily = Obs.prose,
                    fontSize = 13.sp,
                    color = colors.ink2,
                )
            }
        }

        if (apoe != null && mthfr != null) {
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.rule))
        }

        mthfr?.let { m ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "MTHFR Methylation",
                        fontFamily = Obs.serif,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.ink,
                        modifier = Modifier.weight(1f),
                    )
                    MagnitudePill(magnitude = m.magnitude)
                }
                Text(
                    text = "${m.label} · rs1801133 ${m.c677tGenotype} · rs1801131 ${m.a1298cGenotype}",
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    color = colors.muted,
                )
                Text(
                    text = m.summary,
                    fontFamily = Obs.prose,
                    fontSize = 13.sp,
                    color = colors.ink2,
                )
            }
        }
    }
}

@Composable
private fun SnpLookupCard(
    genomeFile: String,
    query: String,
    onQueryChange: (String) -> Unit,
    busy: Boolean,
    result: DnaLookupResult?,
    error: String?,
    onLookup: () -> Unit,
    onClear: () -> Unit,
) {
    val colors = Obs.colors
    Column(
        modifier = Modifier.fillMaxWidth().obsCard(padding = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ObsTag("LIVE 595K SNP LOOKUP")

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .background(colors.rule.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 10.dp, vertical = 9.dp),
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = "Lookup any rsID (e.g. rs4988235)",
                        fontFamily = Obs.mono,
                        fontSize = 13.sp,
                        color = colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(fontFamily = Obs.mono, fontSize = 13.sp, color = colors.ink),
                    cursorBrush = SolidColor(colors.ink),
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Search,
                    ),
                    keyboardActions = KeyboardActions(onSearch = { onLookup() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            InlineActionPill(
                label = if (busy) "…" else "go",
                enabled = !busy && query.isNotBlank(),
                onClick = onLookup,
            )
            if (query.isNotEmpty() || result != null || error != null) {
                InlineActionPill(label = "×", enabled = !busy, onClick = onClear)
            }
        }

        if (error != null) {
            Text(error, fontFamily = Obs.mono, fontSize = 11.sp, color = colors.bad)
        } else if (result != null) {
            if (!result.found || result.variant == null) {
                EmptyNote("Not found in $genomeFile.")
            } else {
                val v = result.variant
                val geno = when {
                    v.noCall -> "no-call"
                    v.alleles.isNotEmpty() -> v.alleles.joinToString("")
                    else -> "—"
                }
                val ann = result.annotation
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.rule.copy(alpha = 0.22f), RoundedCornerShape(6.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = v.rsid?.takeIf { it.isNotBlank() } ?: v.key ?: "Variant",
                            fontFamily = Obs.mono,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.ink,
                            modifier = Modifier.weight(1f),
                        )
                        MonoBadge(text = geno, accent = if (v.noCall) colors.muted else colors.ink)
                        ann?.interp?.let { interp ->
                            MagnitudePill(magnitude = interp.magnitude)
                        }
                    }

                    val locus = buildString {
                        if (!v.chrom.isNullOrBlank() && v.pos != null) {
                            append("chr${v.chrom}:${v.pos}")
                        }
                        if (!v.ref.isNullOrBlank() || !v.alt.isNullOrBlank()) {
                            if (isNotEmpty()) append(" · ")
                            append("ref ${v.ref ?: "—"} / alt ${v.alt ?: "—"}")
                        }
                    }
                    if (locus.isNotEmpty()) {
                        Text(locus, fontFamily = Obs.mono, fontSize = 11.sp, color = colors.muted)
                    }

                    if (ann != null) {
                        val header = listOf(ann.trait, ann.category)
                            .filter { it.isNotBlank() }
                            .joinToString(" · ")
                        if (header.isNotEmpty()) {
                            Text(
                                text = header,
                                fontFamily = Obs.serif,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.ink,
                            )
                        }
                        ann.interp?.label?.takeIf { it.isNotBlank() }?.let { lbl ->
                            Text(
                                text = lbl,
                                fontFamily = Obs.prose,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.ink2,
                            )
                        }
                        val noteText = ann.interp?.note?.takeIf { it.isNotBlank() }
                            ?: ann.note?.takeIf { it.isNotBlank() }
                        if (noteText != null) {
                            Text(noteText, fontFamily = Obs.prose, fontSize = 12.sp, color = colors.ink2)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryFilterStrip(
    selected: String,
    insights: DnaInsights,
    scoreCount: Int,
    categories: List<String>,
    onSelect: (String) -> Unit,
) {
    val colors = Obs.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            label = "All (${insights.matchedCount})",
            active = selected == FILTER_ALL,
            accent = colors.ink,
            onClick = { onSelect(FILTER_ALL) },
        )
        FilterChip(
            label = "Watch (${insights.watchCount})",
            active = selected == FILTER_WATCH,
            accent = if (insights.watchCount > 0) colors.bad else colors.muted,
            onClick = { onSelect(FILTER_WATCH) },
        )
        FilterChip(
            label = "Good (${insights.goodCount})",
            active = selected == FILTER_GOOD,
            accent = if (insights.goodCount > 0) colors.good else colors.muted,
            onClick = { onSelect(FILTER_GOOD) },
        )
        FilterChip(
            label = "Scores ($scoreCount)",
            active = selected == FILTER_SCORES,
            accent = colors.ink,
            onClick = { onSelect(FILTER_SCORES) },
        )
        for (cat in categories) {
            val matched = insights.categoryCounts[cat]?.matched ?: 0
            FilterChip(
                label = "${displayCategoryName(cat)} ($matched)",
                active = selected == cat,
                accent = colors.ink,
                onClick = { onSelect(cat) },
            )
        }
    }
}

@Composable
private fun FilterChip(
    label: String,
    active: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    val colors = Obs.colors
    val shape = RoundedCornerShape(6.dp)
    val borderColor = if (active) accent.copy(alpha = 0.7f) else colors.rule
    val bgColor = if (active) accent.copy(alpha = 0.10f) else colors.paper
    Text(
        text = label,
        modifier = Modifier
            .clip(shape)
            .border(BorderStroke(1.dp, borderColor), shape)
            .background(bgColor, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        fontFamily = Obs.mono,
        fontSize = 11.sp,
        fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
        color = if (active) accent else colors.muted,
    )
}

@Composable
private fun TraitCard(
    trait: DnaTraitResult,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val colors = Obs.colors
    val isMatched = trait.found && !trait.noCall
    val mag = DnaRepository.normalizeMagnitude(trait.interp?.magnitude)
    val genoDisplay = when {
        !trait.found -> "—"
        trait.noCall -> "no-call"
        !trait.genotype.isNullOrBlank() -> trait.genotype
        else -> "—"
    }

    val interpNote = trait.interp?.note?.trim()?.takeIf { it.isNotEmpty() }
    val baseNote = trait.note?.trim()?.takeIf { it.isNotEmpty() && it != interpNote }
    val hasDetails = interpNote != null || baseNote != null || (!trait.chrom.isNullOrBlank() && trait.pos != null)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .obsCard(padding = 0.dp)
            .clip(RoundedCornerShape(Obs.cardRadius))
            .clickable(enabled = hasDetails, onClick = onToggle)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = trait.name.ifBlank { trait.rsid },
                    fontFamily = Obs.serif,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = if (isMatched) colors.ink else colors.muted,
                )
                val meta = listOfNotNull(
                    trait.rsid.takeIf { it.isNotBlank() },
                    trait.category.takeIf { it.isNotBlank() }?.let(::displayCategoryName),
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(meta, fontFamily = Obs.mono, fontSize = 11.sp, color = colors.muted)
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                MonoBadge(
                    text = genoDisplay,
                    accent = if (isMatched) colors.ink else colors.muted,
                )
                if (isMatched) {
                    MagnitudePill(magnitude = mag)
                } else {
                    MonoBadge(text = if (trait.noCall) "no-call" else "missing", accent = colors.muted)
                }
            }
        }

        val summaryLabel = trait.interp?.label?.takeIf { it.isNotBlank() }
            ?: if (!isMatched) "Variant not called on this genome chip." else null
        if (summaryLabel != null || hasDetails) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = summaryLabel ?: "Tap for variant details",
                    fontFamily = Obs.prose,
                    fontSize = 13.sp,
                    color = if (isMatched) colors.ink2 else colors.muted,
                    modifier = Modifier.weight(1f),
                )
                if (hasDetails) {
                    Text(
                        text = if (expanded) "▴" else "▾",
                        fontFamily = Obs.mono,
                        fontSize = 12.sp,
                        color = colors.muted,
                    )
                }
            }
        }

        if (expanded && hasDetails) {
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.rule))
            if (interpNote != null) {
                Text(interpNote, fontFamily = Obs.prose, fontSize = 13.sp, color = colors.ink2)
            }
            if (baseNote != null) {
                Text(baseNote, fontFamily = Obs.prose, fontSize = 12.sp, color = colors.muted)
            }
            if (!trait.chrom.isNullOrBlank() && trait.pos != null) {
                Text(
                    text = "locus chr${trait.chrom}:${trait.pos}",
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = colors.muted,
                )
            }
        }
    }
}

@Composable
private fun ScoreCard(
    score: DnaScoreResult,
    showAllContributors: Boolean,
    onToggleContributors: () -> Unit,
) {
    val colors = Obs.colors
    val band = score.band
    val bandMag = DnaRepository.normalizeMagnitude(band?.magnitude)
    val bandAccent = magnitudeColor(bandMag)

    val coverageFrac = when {
        score.fraction != null && score.fraction.isFinite() -> score.fraction.coerceIn(0.0, 1.0)
        score.total > 0 -> (score.matched.toDouble() / score.total.toDouble()).coerceIn(0.0, 1.0)
        else -> 0.0
    }
    val coveragePct = (coverageFrac * 100.0).roundToInt()

    val sortedContributors = remember(score.contributors) {
        score.contributors.sortedByDescending { abs(it.contribution) }
    }
    val shownContributors = if (showAllContributors) sortedContributors else sortedContributors.take(5)

    Column(
        modifier = Modifier.fillMaxWidth().obsCard(padding = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = score.name.ifBlank { score.id },
                    fontFamily = Obs.serif,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                )
                val meta = listOfNotNull(
                    score.source.takeIf { it.isNotBlank() }?.uppercase(Locale.US),
                    score.id.takeIf { it.isNotBlank() },
                    score.category.takeIf { it.isNotBlank() }?.let(::displayCategoryName),
                    score.genomeBuild?.takeIf { it.isNotBlank() },
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(meta, fontFamily = Obs.mono, fontSize = 10.sp, color = colors.muted)
                }
            }
            band?.label?.takeIf { it.isNotBlank() }?.let { label ->
                MagnitudePill(magnitude = bandMag, customLabel = label)
            }
        }

        score.traitReported?.takeIf { it.isNotBlank() && !it.equals(score.name, ignoreCase = true) }?.let { reported ->
            Text(reported, fontFamily = Obs.prose, fontSize = 12.sp, color = colors.muted)
        }

        // Value + metric readout
        val metricLabel = listOfNotNull(
            score.metric?.takeIf { it.isNotBlank() },
            score.weightType?.takeIf { it.isNotBlank() },
        ).joinToString(" · ").ifEmpty { "score" }
        ObsStat(
            label = metricLabel,
            value = formatScoreValue(score.value),
            accent = if (band != null) bandAccent else colors.ink,
        )

        // SNP Coverage bar
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = "${score.matched} / ${score.total} SNPs matched ($coveragePct%)",
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    color = colors.ink2,
                )
                if (score.ambiguous > 0 || score.mismatched > 0) {
                    Text(
                        text = "${score.ambiguous} ambig · ${score.mismatched} mismatch",
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = colors.muted,
                    )
                }
            }
            CoverageBar(fraction = coverageFrac.toFloat(), accent = bandAccent)
        }

        score.note?.takeIf { it.isNotBlank() }?.let { note ->
            Text(note, fontFamily = Obs.prose, fontSize = 12.sp, color = colors.ink2)
        }

        if (shownContributors.isNotEmpty()) {
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(colors.rule))
            ObsTag("TOP CONTRIBUTORS")
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                for (c in shownContributors) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = c.rsid.ifBlank { "—" },
                            fontFamily = Obs.mono,
                            fontSize = 11.sp,
                            color = colors.ink,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "${c.effectAllele} ×${c.dosage}",
                            fontFamily = Obs.mono,
                            fontSize = 11.sp,
                            color = colors.muted,
                        )
                        val contribSign = if (c.contribution >= 0.0) "+" else ""
                        val contribColor = when {
                            abs(c.contribution) < 1e-6 -> colors.muted
                            c.contribution > 0.0 -> colors.ink
                            else -> colors.ink2
                        }
                        Text(
                            text = "$contribSign${"%.3f".format(Locale.US, c.contribution)}",
                            fontFamily = Obs.mono,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = contribColor,
                        )
                    }
                }
            }
            if (sortedContributors.size > 5) {
                Text(
                    text = if (showAllContributors) {
                        "show fewer contributors"
                    } else {
                        "show all ${sortedContributors.size} contributors"
                    },
                    fontFamily = Obs.mono,
                    fontSize = 11.sp,
                    color = colors.link,
                    modifier = Modifier.clickable(onClick = onToggleContributors),
                )
            }
        }
    }
}

@Composable
private fun CoverageBar(fraction: Float, accent: Color, height: Dp = 6.dp) {
    val colors = Obs.colors
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(height / 2)),
    ) {
        drawRect(colors.rule, size = size)
        val clamped = fraction.coerceIn(0f, 1f)
        if (clamped > 0f) {
            drawRect(accent.copy(alpha = 0.78f), size = Size(size.width * clamped, size.height))
        }
    }
}

@Composable
private fun PgsFetcherCard(
    pgsInput: String,
    onInputChange: (String) -> Unit,
    busy: Boolean,
    status: String?,
    statusIsError: Boolean,
    onFetch: () -> Unit,
) {
    val colors = Obs.colors
    Column(
        modifier = Modifier.fillMaxWidth().obsCard(padding = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ObsTag("ADD PGS CATALOG SCORE")
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .background(colors.rule.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 10.dp, vertical = 9.dp),
            ) {
                if (pgsInput.isEmpty()) {
                    Text(
                        text = "Add PGS Catalog ID (e.g. PGS000018)",
                        fontFamily = Obs.mono,
                        fontSize = 12.sp,
                        color = colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = pgsInput,
                    onValueChange = { onInputChange(it.take(24)) },
                    singleLine = true,
                    textStyle = TextStyle(fontFamily = Obs.mono, fontSize = 13.sp, color = colors.ink),
                    cursorBrush = SolidColor(colors.ink),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Ascii,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { onFetch() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            InlineActionPill(
                label = if (busy) "…" else "fetch",
                enabled = !busy && pgsInput.isNotBlank(),
                onClick = onFetch,
            )
        }
        Text(
            text = "Downloads public EBI PGS Catalog weights onto your hub and re-scores locally — zero DNA leaves your server.",
            fontFamily = Obs.prose,
            fontSize = 12.sp,
            color = colors.muted,
        )
        if (!status.isNullOrBlank()) {
            Text(
                text = status,
                fontFamily = Obs.mono,
                fontSize = 11.sp,
                color = if (statusIsError) colors.bad else colors.good,
            )
        }
    }
}

// ── Quiet Ink Micro-Atoms & Formatting Helpers ────────────────────────────────

@Composable
private fun InlineActionPill(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = Obs.colors
    val shape = RoundedCornerShape(6.dp)
    Text(
        text = label,
        modifier = Modifier
            .alpha(if (enabled) 1f else 0.45f)
            .clip(shape)
            .clickable(enabled = enabled, onClick = onClick)
            .background(colors.rule.copy(alpha = 0.4f), shape)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        fontFamily = Obs.mono,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        color = colors.ink,
    )
}

@Composable
private fun MonoBadge(text: String, accent: Color) {
    val colors = Obs.colors
    val shape = RoundedCornerShape(5.dp)
    Text(
        text = text,
        modifier = Modifier
            .border(BorderStroke(1.dp, colors.rule), shape)
            .background(colors.rule.copy(alpha = 0.25f), shape)
            .padding(horizontal = 7.dp, vertical = 2.dp),
        fontFamily = Obs.mono,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        color = accent,
    )
}

@Composable
private fun MagnitudePill(magnitude: String, customLabel: String? = null) {
    val norm = DnaRepository.normalizeMagnitude(magnitude)
    val accent = magnitudeColor(norm)
    val label = customLabel ?: norm
    val shape = RoundedCornerShape(5.dp)
    Text(
        text = label.lowercase(Locale.US),
        modifier = Modifier
            .border(BorderStroke(1.dp, accent.copy(alpha = 0.45f)), shape)
            .background(accent.copy(alpha = 0.12f), shape)
            .padding(horizontal = 7.dp, vertical = 2.dp),
        fontFamily = Obs.mono,
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium,
        color = accent,
    )
}

@Composable
private fun magnitudeColor(magnitude: String): Color {
    val colors = Obs.colors
    return when (DnaRepository.normalizeMagnitude(magnitude)) {
        "good" -> colors.good
        "watch" -> colors.bad
        else -> colors.muted
    }
}

private fun magnitudeSortRank(magnitude: String?): Int = when (DnaRepository.normalizeMagnitude(magnitude)) {
    "watch" -> 0
    "good" -> 1
    else -> 2
}

private fun displayCategoryName(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return "Other"
    return trimmed.replaceFirstChar { ch ->
        if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString()
    }
}

private fun formatScoreValue(value: Double?): String {
    if (value == null || !value.isFinite()) return "—"
    val absVal = abs(value)
    return when {
        absVal >= 100.0 -> "%.1f".format(Locale.US, value)
        absVal >= 10.0 -> "%.2f".format(Locale.US, value)
        else -> "%.3f".format(Locale.US, value)
    }
}
