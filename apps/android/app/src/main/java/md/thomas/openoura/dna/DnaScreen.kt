package md.thomas.openoura.dna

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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.WidgetMetadataBatchC
import md.thomas.openoura.cards.dna.DnaSynergyCardView
import md.thomas.openoura.ui.ActionRow
import md.thomas.openoura.ui.EmptyNote
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsTag
import md.thomas.openoura.ui.Rule
import md.thomas.openoura.ui.Segmented
import md.thomas.openoura.ui.Sheet
import md.thomas.openoura.ui.obsCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class DnaTab(val label: String) {
    OVERVIEW("Overview"),
    PANELS("Panels"),
    SCORES("Scores"),
    TRAITS("Traits"),
    LOOKUP("Lookup"),
}

private val EXAMPLE_LOOKUP_RSIDS = listOf(
    "rs4988235", // Lactase
    "rs429358",  // APOE
    "rs1815739", // ACTN3
    "rs4680",    // COMT
    "rs762551",  // CYP1A2
)

/**
 * Native Android DNA Lab in the Quiet Ink idiom.
 *
 * Organized into five non-duplicative sections:
 * - Overview: Genome Call Quality and interactive 8-category Balance Matrix
 * - Panels: 8 research-backed genetics panels (PGx, Cardiometabolic & ApoE, Nutrigenomics,
 *   Sleep & Circadian, Athletic & Recovery, Neuro & Stress, Immune & Oxidative, Sensory Traits)
 * - Scores: Horizontal gauges for all built-in composites and EBI PGS Catalog scores + Fetcher
 * - Traits: Full searchable, filterable 113-SNP Trait Explorer
 * - Lookup: Live 595k rsID / chr:pos lookup against the user's homelab hub
 */
@Composable
fun DnaScreen(
    onBack: () -> Unit,
    ctx: CardContext? = null,
    modifier: Modifier = Modifier,
) {
    val colors = Obs.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var report by remember { mutableStateOf<DnaReport?>(null) }
    var cachedAtMs by remember { mutableStateOf<Long?>(null) }
    var loading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    var activeTab by remember { mutableStateOf(DnaTab.OVERVIEW) }

    // Traits explorer state
    var selectedTraitFilter by remember { mutableStateOf(DnaPanelsEngine.FILTER_ALL) }
    var traitSearchQuery by remember { mutableStateOf("") }
    var showMissingTraits by remember { mutableStateOf(false) }
    var expandedTraitKeys by remember { mutableStateOf(emptySet<String>()) }

    // Scores contributor expand state
    var expandedScoreKeys by remember { mutableStateOf(emptySet<String>()) }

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

    fun runLookup(explicitQuery: String? = null) {
        val activeFile = report?.file?.takeIf { it.isNotBlank() } ?: return
        val q = (explicitQuery ?: lookupQuery).trim()
        if (explicitQuery != null) {
            lookupQuery = q
        }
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
            pgsStatus = "Downloading $normalized onto hub..."
            pgsStatusIsError = false
            val addRes = withContext(Dispatchers.IO) { DnaRepository.fetchPgsScore(context, normalized) }
            addRes.onSuccess { msg ->
                pgsInput = ""
                pgsStatus = "$msg. Rescoring genome..."
                pgsStatusIsError = false
                loading = true
                val reportRes = withContext(Dispatchers.IO) { DnaRepository.fetchFullReport(context) }
                reportRes.onSuccess { fresh ->
                    report = fresh
                    cachedAtMs = DnaRepository.cachedAtMs(context)
                    pgsStatus = "$msg · scored"
                    pgsStatusIsError = false
                }.onFailure { err ->
                    pgsStatus = "$msg (rescore failed: ${err.message ?: "error"})"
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

    val suite = remember(report) { report?.let { DnaPanelsEngine.buildSuite(it) } }
    val dynamicCategories = remember(suite) {
        suite?.insights?.categoryCounts?.keys?.toList() ?: emptyList()
    }

    // Reset filter if a refreshed report no longer contains the selected dynamic category.
    LaunchedEffect(dynamicCategories) {
        val special = setOf(
            DnaPanelsEngine.FILTER_ALL,
            DnaPanelsEngine.FILTER_WATCH,
            DnaPanelsEngine.FILTER_GOOD,
        )
        if (selectedTraitFilter !in special &&
            dynamicCategories.none { it.equals(selectedTraitFilter, ignoreCase = true) }
        ) {
            selectedTraitFilter = DnaPanelsEngine.FILTER_ALL
        }
    }

    val visibleTraits = remember(report, selectedTraitFilter, showMissingTraits, traitSearchQuery) {
        val r = report ?: return@remember emptyList<DnaTraitResult>()
        DnaPanelsEngine.filterTraits(
            report = r,
            categoryFilter = selectedTraitFilter,
            showMissing = showMissingTraits,
            searchQuery = traitSearchQuery,
        )
    }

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
                        .padding(start = 20.dp, end = 20.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val statusLine = when {
                        loading && report == null -> "fetching genome report from hub..."
                        loading -> "refreshing from hub..."
                        formattedCacheStamp != null -> "offline cache · $formattedCacheStamp"
                        else -> "self hosted homelab genetics"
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
                        label = if (loading) "syncing..." else "refresh",
                        enabled = !loading,
                        onClick = { refreshFromHub() },
                    )
                }

                val currentReport = report
                val currentSuite = suite

                if (currentReport == null || currentSuite == null) {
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
                                EmptyNote("Scoring your traits and polygenic models on your hub...")
                            } else if (errorMessage != null) {
                                Text(
                                    text = errorMessage ?: "",
                                    fontFamily = Obs.mono,
                                    fontSize = 12.sp,
                                    color = colors.bad,
                                )
                                EmptyNote("Check your Manzi hub URL and login in Sync, then try again.")
                                ActionRow("Retry DNA fetch from Hub") { refreshFromHub() }
                            } else {
                                EmptyNote("No cached DNA report on this device yet.")
                                ActionRow("Fetch DNA report from Hub") { refreshFromHub() }
                            }
                        }
                    }
                } else {
                    // Primary 5-section navigation chips matching DomainScreen style
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (tab in DnaTab.entries) {
                            DnaSectionChip(
                                text = tab.label,
                                active = tab == activeTab,
                                onClick = { activeTab = tab },
                            )
                        }
                    }

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 40.dp),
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

                        when (activeTab) {
                            DnaTab.OVERVIEW -> {
                                if (ctx != null) {
                                    item(key = "overview-dna-ring-synergy") {
                                        DnaSynergyCardView(ctx = ctx, dnaSuite = currentSuite)
                                    }
                                }
                                item(key = "overview-coverage") {
                                    GenomeCoverageCard(model = currentSuite.coverage)
                                }
                                item(key = "overview-matrix") {
                                    CategoryMatrixCard(
                                        model = currentSuite.categoryMatrix,
                                        onJumpToCategory = { cat ->
                                            selectedTraitFilter = cat
                                            traitSearchQuery = ""
                                            activeTab = DnaTab.TRAITS
                                        },
                                        onJumpToWatch = {
                                            selectedTraitFilter = DnaPanelsEngine.FILTER_WATCH
                                            traitSearchQuery = ""
                                            activeTab = DnaTab.TRAITS
                                        },
                                        onJumpToGood = {
                                            selectedTraitFilter = DnaPanelsEngine.FILTER_GOOD
                                            traitSearchQuery = ""
                                            activeTab = DnaTab.TRAITS
                                        },
                                    )
                                }
                            }

                            DnaTab.PANELS -> {
                                item(key = "panel-pgx") {
                                    PgxPanelCard(model = currentSuite.pgx)
                                }
                                item(key = "panel-cardio") {
                                    CardioPanelCard(model = currentSuite.cardio)
                                }
                                item(key = "panel-nutri") {
                                    NutrigenomicsPanelCard(model = currentSuite.nutrigenomics)
                                }
                                item(key = "panel-sleep") {
                                    SleepPanelCard(model = currentSuite.sleep)
                                }
                                item(key = "panel-athletic") {
                                    AthleticPanelCard(model = currentSuite.athletic)
                                }
                                item(key = "panel-neuro") {
                                    NeuroPanelCard(model = currentSuite.neuro)
                                }
                                item(key = "panel-immune") {
                                    ImmunePanelCard(model = currentSuite.immune)
                                }
                                item(key = "panel-sensory") {
                                    SensoryTraitsCard(model = currentSuite.sensory)
                                }
                            }

                            DnaTab.SCORES -> {
                                item(key = "scores-gauges") {
                                    CompositeScoresCard(
                                        model = currentSuite.scores,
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
                                item(key = "scores-pgs-fetcher") {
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

                            DnaTab.TRAITS -> {
                                item(key = "traits-filter-strip") {
                                    TraitFilterStrip(
                                        selected = selectedTraitFilter,
                                        insights = currentSuite.insights,
                                        categories = dynamicCategories,
                                        onSelect = { selectedTraitFilter = it },
                                    )
                                }
                                item(key = "traits-search-and-header") {
                                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                        TraitSearchBar(
                                            query = traitSearchQuery,
                                            onQueryChange = { traitSearchQuery = it },
                                            onClear = { traitSearchQuery = "" },
                                        )
                                        val headerTitle = when (selectedTraitFilter) {
                                            DnaPanelsEngine.FILTER_ALL -> "traits (${visibleTraits.size})"
                                            DnaPanelsEngine.FILTER_WATCH -> "watch list (${visibleTraits.size})"
                                            DnaPanelsEngine.FILTER_GOOD -> "notable strengths (${visibleTraits.size})"
                                            else -> "${selectedTraitFilter.lowercase(Locale.US)} (${visibleTraits.size})"
                                        }
                                        Rule(headerTitle)
                                        val canToggleMissing =
                                            currentSuite.insights.missingCount > 0 &&
                                                selectedTraitFilter != DnaPanelsEngine.FILTER_WATCH &&
                                                selectedTraitFilter != DnaPanelsEngine.FILTER_GOOD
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
                                                        "${currentSuite.insights.missingCount} uncalled hidden"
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
                                        val msg = when {
                                            traitSearchQuery.isNotBlank() ->
                                                "No traits match \"${traitSearchQuery.trim()}\" in this filter."
                                            selectedTraitFilter == DnaPanelsEngine.FILTER_WATCH ->
                                                "No matched traits currently flagged as watch."
                                            selectedTraitFilter == DnaPanelsEngine.FILTER_GOOD ->
                                                "No matched traits flagged as notable strengths."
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

                            DnaTab.LOOKUP -> {
                                item(key = "lookup-card") {
                                    SnpLookupCard(
                                        genomeFile = currentReport.file,
                                        query = lookupQuery,
                                        onQueryChange = { lookupQuery = it },
                                        busy = lookupBusy,
                                        result = lookupResult,
                                        error = lookupError,
                                        onLookup = { runLookup() },
                                        onQuickLookup = { rsid -> runLookup(rsid) },
                                        onClear = {
                                            lookupQuery = ""
                                            lookupResult = null
                                            lookupError = null
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ── Section Chip Bar ──────────────────────────────────────────────────────────

@Composable
private fun DnaSectionChip(text: String, active: Boolean, onClick: () -> Unit) {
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

// ── Live 595k SNP Lookup Card ─────────────────────────────────────────────────

@Composable
private fun SnpLookupCard(
    genomeFile: String,
    query: String,
    onQueryChange: (String) -> Unit,
    busy: Boolean,
    result: DnaLookupResult?,
    error: String?,
    onLookup: () -> Unit,
    onQuickLookup: (String) -> Unit,
    onClear: () -> Unit,
) {
    val colors = Obs.colors
    Column(
        modifier = Modifier.fillMaxWidth().obsCard(padding = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ObsTag("LIVE 595K SNP LOOKUP")
        Text(
            text = "Look up any rsID or chromosome position (chr:pos) in your full genome file on your hub.",
            fontFamily = Obs.prose,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = colors.ink2,
        )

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
                        text = "Lookup rsID (e.g. rs4988235) or chr:pos",
                        fontFamily = Obs.mono,
                        fontSize = 12.sp,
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
                label = if (busy) "..." else "go",
                enabled = !busy && query.isNotBlank(),
                onClick = onLookup,
            )
            if (query.isNotEmpty() || result != null || error != null) {
                InlineActionPill(label = "x", enabled = !busy, onClick = onClear)
            }
        }

        // Quick example rsID pills
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (sample in EXAMPLE_LOOKUP_RSIDS) {
                FilterChip(
                    label = sample,
                    active = query.trim().equals(sample, ignoreCase = true),
                    accent = colors.ink,
                    onClick = { onQuickLookup(sample) },
                )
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
                    v.noCall -> "no call"
                    v.alleles.isNotEmpty() -> WidgetMetadataBatchC.sanitizeCopy(v.alleles.joinToString(""))
                    else -> "no call"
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
                        DnaMonoBadge(text = geno, accent = if (v.noCall) colors.muted else colors.ink)
                        ann?.interp?.let { interp ->
                            DnaMagnitudePill(magnitude = interp.magnitude)
                        }
                    }

                    val locus = buildString {
                        if (!v.chrom.isNullOrBlank() && v.pos != null) {
                            append("chr${v.chrom}:${v.pos}")
                        }
                        if (!v.ref.isNullOrBlank() || !v.alt.isNullOrBlank()) {
                            if (isNotEmpty()) append(" · ")
                            append("ref ${v.ref ?: "-"} / alt ${v.alt ?: "-"}")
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

        Text(
            text = "All lookups stay between your phone and your self hosted hub. No genome data is sent to third parties.",
            fontFamily = Obs.prose,
            fontSize = 11.sp,
            color = colors.muted,
        )
    }
}

// ── Trait Explorer Sub-Components ─────────────────────────────────────────────

@Composable
private fun TraitFilterStrip(
    selected: String,
    insights: DnaInsights,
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
            active = selected == DnaPanelsEngine.FILTER_ALL,
            accent = colors.ink,
            onClick = { onSelect(DnaPanelsEngine.FILTER_ALL) },
        )
        FilterChip(
            label = "Watch (${insights.watchCount})",
            active = selected == DnaPanelsEngine.FILTER_WATCH,
            accent = if (insights.watchCount > 0) colors.bad else colors.muted,
            onClick = { onSelect(DnaPanelsEngine.FILTER_WATCH) },
        )
        FilterChip(
            label = "Good (${insights.goodCount})",
            active = selected == DnaPanelsEngine.FILTER_GOOD,
            accent = if (insights.goodCount > 0) colors.good else colors.muted,
            onClick = { onSelect(DnaPanelsEngine.FILTER_GOOD) },
        )
        for (cat in categories) {
            val matched = insights.categoryCounts[cat]?.matched ?: 0
            FilterChip(
                label = "${DnaPanelsEngine.displayCategoryName(cat)} ($matched)",
                active = selected.equals(cat, ignoreCase = true),
                accent = colors.ink,
                onClick = { onSelect(cat) },
            )
        }
    }
}

@Composable
private fun TraitSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit,
) {
    val colors = Obs.colors
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .background(colors.rule.copy(alpha = 0.35f), RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            if (query.isEmpty()) {
                Text(
                    text = "Filter traits by gene, name, or rsID",
                    fontFamily = Obs.mono,
                    fontSize = 12.sp,
                    color = colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(fontFamily = Obs.mono, fontSize = 12.sp, color = colors.ink),
                cursorBrush = SolidColor(colors.ink),
                keyboardOptions = KeyboardOptions(
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (query.isNotEmpty()) {
            InlineActionPill(label = "x", enabled = true, onClick = onClear)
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
    val isMatched = DnaPanelsEngine.isMatched(trait)
    val mag = DnaRepository.normalizeMagnitude(trait.interp?.magnitude)
    val rawGeno = trait.genotype?.trim().orEmpty()
    val genoDisplay = when {
        !trait.found -> "-"
        trait.noCall || rawGeno.isEmpty() || rawGeno.all { it == '-' } -> "no call"
        else -> WidgetMetadataBatchC.sanitizeCopy(rawGeno)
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
                    trait.category.takeIf { it.isNotBlank() }?.let(DnaPanelsEngine::displayCategoryName),
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(meta, fontFamily = Obs.mono, fontSize = 11.sp, color = colors.muted)
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DnaMonoBadge(
                    text = genoDisplay,
                    accent = if (isMatched) colors.ink else colors.muted,
                )
                if (isMatched) {
                    DnaMagnitudePill(magnitude = mag)
                } else {
                    DnaMonoBadge(text = if (trait.noCall) "no call" else "missing", accent = colors.muted)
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
                        text = if (expanded) "less" else "more",
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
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

// ── EBI PGS Catalog Fetcher Card ──────────────────────────────────────────────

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
                label = if (busy) "..." else "fetch",
                enabled = !busy && pgsInput.isNotBlank(),
                onClick = onFetch,
            )
        }
        Text(
            text = "Downloads public EBI PGS Catalog weights onto your hub and rescores locally. No DNA leaves your server.",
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
