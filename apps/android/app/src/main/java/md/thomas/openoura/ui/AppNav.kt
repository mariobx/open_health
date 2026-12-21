package md.thomas.openoura.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import md.thomas.openoura.ble.RingSync
import md.thomas.openoura.cards.DomainRouter
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CitationPdfHost
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.dashboard.DashboardConfig
import md.thomas.openoura.cards.dashboard.DashboardEditorScreen
import md.thomas.openoura.cards.dashboard.DashboardPresetStore
import md.thomas.openoura.cards.dashboard.DashboardPresetsEngine
import md.thomas.openoura.data.VitalKind
import md.thomas.openoura.dna.DnaPanelsEngine
import md.thomas.openoura.dna.DnaRepository
import md.thomas.openoura.dna.DnaScreen
import md.thomas.openoura.health.HealthExport
import md.thomas.openoura.homelab.ManziSync
import md.thomas.openoura.store.AppUiMode
import md.thomas.openoura.store.ProfileStore
import md.thomas.openoura.trends.LayeredVitalTrendView
import md.thomas.openoura.trends.TrendMetric
import md.thomas.openoura.trends.TrendsScreen
import md.thomas.openoura.ui.nightspec.NightSpecExploreScreen
import md.thomas.openoura.ui.nightspec.NightSpecMyHealthScreen
import md.thomas.openoura.ui.nightspec.NightSpecPillar
import md.thomas.openoura.ui.nightspec.NightSpecPillarDetailScreen
import md.thomas.openoura.ui.nightspec.NightSpecTodayScreen
import md.thomas.openoura.ui.nightspec.NightSpecVitalsScreen

/**
 * Full-screen drill-in destinations opened from Classic or Night Spec tabs.
 * Primary navigation lives in either the Classic 3-tab bar ([MainTab]) or the
 * Night Spec 4-tab bar ([NightSpecTab]: Today · Vitals · My Health · Explore).
 */
sealed interface DetailRoute {
    data class DayReport(val day: String, val sleep: Boolean) : DetailRoute
    data object AllDays : DetailRoute
    data class Trends(val initialMetric: TrendMetric = TrendMetric.HRV) : DetailRoute
    data class Vital(val kind: VitalKind) : DetailRoute
    data object Dna : DetailRoute
    data class Domain(val domain: DataDomain) : DetailRoute
    data object DashboardEditor : DetailRoute
    data class PillarDetail(val pillar: NightSpecPillar, val day: String? = null) : DetailRoute
    data object Settings : DetailRoute
}

@Composable
fun AppNav(
    vm: SummaryViewModel,
    ring: RingSync,
    modifier: Modifier = Modifier,
    uiMode: AppUiMode = AppUiMode.CLASSIC,
    onSelectUiMode: (AppUiMode) -> Unit = {},
    autoSyncBusy: Boolean = false,
    autoSyncPhase: String = "",
    autoRecentlySynced: Boolean = false,
) {
    val colors = Obs.colors
    val context = LocalContext.current
    var activeTab by remember { mutableStateOf(MainTab.DASHBOARD) }
    var nightSpecTab by remember { mutableStateOf(NightSpecTab.TODAY) }
    var nightSpecSelectedDay by remember { mutableStateOf<String?>(null) }
    var settingsSection by remember { mutableStateOf(SettingsSection.SYNC) }
    var detailStack by remember { mutableStateOf<List<DetailRoute>>(emptyList()) }
    var healthNote by remember { mutableStateOf<String?>(null) }
    var healthExportEnabled by remember { mutableStateOf(HealthExport.isEnabled(context)) }
    var dnaMatchedCount by remember { mutableStateOf<Int?>(null) }
    var dnaSuite by remember { mutableStateOf<DnaPanelsEngine.DnaSuiteSnapshot?>(null) }
    var dashboardConfig by remember { mutableStateOf(DashboardPresetStore.load(context)) }

    val effectiveSyncBusy = ring.busy || autoSyncBusy
    val effectiveRecentlySynced = ring.wasRecentlySynced() || autoRecentlySynced
    val effectiveSyncStatus = when {
        ring.busy && ring.status.isNotBlank() -> ring.status
        autoSyncBusy && autoSyncPhase.isNotBlank() -> autoSyncPhase
        effectiveSyncBusy -> "Syncing ring…"
        else -> ring.status
    }

    val activeDetail = detailStack.lastOrNull()
    fun push(route: DetailRoute) {
        if (detailStack.lastOrNull() != route) {
            detailStack = detailStack + route
        }
    }
    fun pop() {
        detailStack = detailStack.dropLast(1)
    }
    fun updateDashboard(next: DashboardConfig) {
        val clean = DashboardPresetsEngine.sanitize(next)
        dashboardConfig = clean
        DashboardPresetStore.save(context, clean)
    }
    fun switchUiMode(target: AppUiMode) {
        if (target == uiMode) return
        when (target) {
            AppUiMode.NIGHT_SPEC -> {
                nightSpecTab = when (activeTab) {
                    MainTab.DASHBOARD -> NightSpecTab.TODAY
                    MainTab.DATA -> NightSpecTab.EXPLORE
                    MainTab.SETTINGS -> NightSpecTab.TODAY
                }
                if (activeTab == MainTab.SETTINGS && detailStack.none { it is DetailRoute.Settings }) {
                    detailStack = detailStack + DetailRoute.Settings
                }
            }
            AppUiMode.CLASSIC -> {
                val wasOnSettingsRoute = detailStack.lastOrNull() is DetailRoute.Settings
                activeTab = when {
                    wasOnSettingsRoute -> MainTab.SETTINGS
                    nightSpecTab == NightSpecTab.EXPLORE -> MainTab.DATA
                    else -> MainTab.DASHBOARD
                }
                detailStack = detailStack.filterNot {
                    it is DetailRoute.PillarDetail || it is DetailRoute.Settings
                }
            }
        }
        onSelectUiMode(target)
    }
    fun toggleUiMode() {
        switchUiMode(if (uiMode == AppUiMode.NIGHT_SPEC) AppUiMode.CLASSIC else AppUiMode.NIGHT_SPEC)
    }

    // Refresh cached DNA trait count & panel suite on launch and whenever returning from DNA Lab.
    LaunchedEffect(activeDetail) {
        if (activeDetail == null) {
            val cached = withContext(Dispatchers.IO) {
                val report = DnaRepository.loadCachedReport(context)
                val count = report?.traits?.count { it.found && !it.noCall }
                val suite = report?.let { DnaPanelsEngine.buildSuite(it) }
                count to suite
            }
            dnaMatchedCount = cached.first
            dnaSuite = cached.second
        }
    }

    val atRootTab = when (uiMode) {
        AppUiMode.CLASSIC -> activeTab == MainTab.DASHBOARD
        AppUiMode.NIGHT_SPEC -> nightSpecTab == NightSpecTab.TODAY
    }
    BackHandler(enabled = detailStack.isNotEmpty() || !atRootTab) {
        if (detailStack.isNotEmpty()) {
            pop()
        } else if (uiMode == AppUiMode.NIGHT_SPEC) {
            nightSpecTab = NightSpecTab.TODAY
        } else {
            activeTab = MainTab.DASHBOARD
        }
    }

    // A sync that lands while a screen is open refreshes the rendered summary live in place.
    LaunchedEffect(ring.lastSummary) {
        if (ring.lastSummary != null) vm.reload()
    }

    val s = vm.summary
    val base = Modifier.fillMaxSize()

    val renderSettings: @Composable ((() -> Unit)?) -> Unit = { onBackAction ->
        SettingsHubScreen(
            initialSection = settingsSection,
            onSectionChange = { settingsSection = it },
            uiMode = uiMode,
            onSelectUiMode = ::switchUiMode,
            onBack = onBackAction,
            syncContent = {
                SyncScreen(
                    ring = ring,
                    onBack = {},
                    onSynced = { vm.reload() },
                    showHeader = false,
                )
            },
            profileContent = {
                ProfileScreen(
                    initial = s?.profile ?: ProfileStore.load(context),
                    onSave = {
                        ProfileStore.save(context, it)
                        vm.reload()
                    },
                    onImportHealth = {
                        HealthExport.importProfile(context) { imported, note ->
                            healthNote = note
                            imported?.let { ProfileStore.save(context, it); vm.reload() }
                        }
                    },
                    healthExportEnabled = healthExportEnabled,
                    onHealthExportChange = {
                        healthExportEnabled = it
                        HealthExport.setEnabled(context, it)
                        healthNote = if (it) {
                            "Ring data will be written to Health Connect after each load."
                        } else {
                            "Health Connect export is off."
                        }
                    },
                    onRemoveHealthSamples = {
                        HealthExport.removeAll(context) { note -> healthNote = note }
                    },
                    healthNote = healthNote,
                    onBack = {},
                    showHeader = false,
                )
            },
            modifier = base,
        )
    }

    CitationPdfHost {
        Box(
            modifier
                .fillMaxSize()
                .background(colors.paper)
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            if (activeDetail != null) {
                when (activeDetail) {
                    is DetailRoute.DayReport -> if (s == null) {
                        pop()
                    } else {
                        DayReportScreen(
                            s = s,
                            day = activeDetail.day,
                            startOnSleep = activeDetail.sleep,
                            onBack = ::pop,
                            modifier = base,
                        )
                    }

                    DetailRoute.AllDays -> if (s == null) {
                        pop()
                    } else {
                        AllDaysScreen(
                            s = s,
                            onOpenDay = { push(DetailRoute.DayReport(it, true)) },
                            onBack = ::pop,
                        )
                    }

                    is DetailRoute.Trends -> if (s == null) {
                        pop()
                    } else {
                        TrendsScreen(
                            s = s,
                            initialMetric = activeDetail.initialMetric,
                            onBack = ::pop,
                        )
                    }

                    is DetailRoute.Vital -> if (s == null) {
                        pop()
                    } else {
                        LayeredVitalTrendView(
                            s = s,
                            kind = activeDetail.kind,
                            onBack = ::pop,
                        )
                    }

                    DetailRoute.Dna -> {
                        val dnaCtx = s?.let { summary ->
                            remember(summary, vm.hourlyHrRaw, vm.quickRaw, vm.livePulse, vm.rawTelemetry, vm.rawEvents) {
                                CardContext(
                                    summary = summary,
                                    hourlyHrRaw = vm.hourlyHrRaw,
                                    quickRaw = vm.quickRaw,
                                    livePulse = vm.livePulse,
                                    telemetry = vm.rawTelemetry,
                                    events = vm.rawEvents,
                                )
                            }
                        }
                        DnaScreen(
                            onBack = ::pop,
                            ctx = dnaCtx,
                            modifier = base,
                        )
                    }

                    is DetailRoute.Domain -> if (s == null) {
                        pop()
                    } else {
                        val ctx = remember(s, vm.hourlyHrRaw, vm.quickRaw, vm.livePulse, vm.rawTelemetry, vm.rawEvents) {
                            CardContext(
                                summary = s,
                                hourlyHrRaw = vm.hourlyHrRaw,
                                quickRaw = vm.quickRaw,
                                livePulse = vm.livePulse,
                                telemetry = vm.rawTelemetry,
                                events = vm.rawEvents,
                            )
                        }
                        DomainRouter(activeDetail.domain, ctx, onBack = ::pop, modifier = base)
                    }

                    DetailRoute.DashboardEditor -> DashboardEditorScreen(
                        config = dashboardConfig,
                        onConfigChange = ::updateDashboard,
                        onBack = ::pop,
                        modifier = base,
                    )

                    is DetailRoute.PillarDetail -> if (s == null) {
                        pop()
                    } else {
                        val ctx = remember(s, vm.hourlyHrRaw, vm.quickRaw, vm.livePulse, vm.rawTelemetry, vm.rawEvents) {
                            CardContext(
                                summary = s,
                                hourlyHrRaw = vm.hourlyHrRaw,
                                quickRaw = vm.quickRaw,
                                livePulse = vm.livePulse,
                                telemetry = vm.rawTelemetry,
                                events = vm.rawEvents,
                            )
                        }
                        NightSpecPillarDetailScreen(
                            pillar = activeDetail.pillar,
                            initialDay = activeDetail.day,
                            ctx = ctx,
                            onBack = ::pop,
                            onOpenDayReport = { day, sleep -> push(DetailRoute.DayReport(day, sleep)) },
                            onOpenDomain = { push(DetailRoute.Domain(it)) },
                            modifier = base,
                        )
                    }

                    DetailRoute.Settings -> renderSettings(::pop)
                }
            } else {
                Crossfade(
                    targetState = uiMode,
                    animationSpec = tween(220),
                    label = "uiModeShellCrossfade",
                    modifier = Modifier.fillMaxSize(),
                ) { mode ->
                    Column(Modifier.fillMaxSize()) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        ) {
                            when (mode) {
                                AppUiMode.CLASSIC -> when (activeTab) {
                                    MainTab.DATA -> DataHubScreen(
                                        s = s,
                                        livePulse = vm.livePulse,
                                        dnaMatchedCount = dnaMatchedCount,
                                        onOpenDomain = { push(DetailRoute.Domain(it)) },
                                        onOpenTrends = { push(DetailRoute.Trends()) },
                                        onOpenDna = { push(DetailRoute.Dna) },
                                        onOpenAllDays = { push(DetailRoute.AllDays) },
                                        modifier = base,
                                    )

                                    MainTab.DASHBOARD -> RootScreen(
                                        vm = vm,
                                        dashboardConfig = dashboardConfig,
                                        dnaSuite = dnaSuite,
                                        syncBusy = effectiveSyncBusy,
                                        recentlySynced = effectiveRecentlySynced,
                                        syncStatus = effectiveSyncStatus,
                                        lastHubSyncStatus = ManziSync.lastStatus(context),
                                        uiMode = uiMode,
                                        onToggleUiMode = ::toggleUiMode,
                                        onSelectPreset = { id ->
                                            updateDashboard(DashboardPresetsEngine.selectPreset(dashboardConfig, id))
                                        },
                                        onOpenEditor = { push(DetailRoute.DashboardEditor) },
                                        onOpenSync = {
                                            settingsSection = SettingsSection.SYNC
                                            activeTab = MainTab.SETTINGS
                                        },
                                        onOpenDay = { day, sleep -> push(DetailRoute.DayReport(day, sleep)) },
                                        onOpenAllDays = { push(DetailRoute.AllDays) },
                                        onOpenDomain = { push(DetailRoute.Domain(it)) },
                                        onOpenTrendMetric = { metric -> push(DetailRoute.Trends(metric)) },
                                        onOpenDna = { push(DetailRoute.Dna) },
                                        onOpenVital = { push(DetailRoute.Vital(it)) },
                                        modifier = base,
                                    )

                                    MainTab.SETTINGS -> renderSettings(null)
                                }

                                AppUiMode.NIGHT_SPEC -> when (nightSpecTab) {
                                    NightSpecTab.TODAY -> NightSpecTodayScreen(
                                        vm = vm,
                                        syncBusy = effectiveSyncBusy,
                                        recentlySynced = effectiveRecentlySynced,
                                        syncPhaseText = effectiveSyncStatus,
                                        onToggleClassic = ::toggleUiMode,
                                        onOpenSettings = {
                                            settingsSection = SettingsSection.SYNC
                                            push(DetailRoute.Settings)
                                        },
                                        onOpenPillar = { pillar, day -> push(DetailRoute.PillarDetail(pillar, day)) },
                                        onOpenDayReport = { day, sleep -> push(DetailRoute.DayReport(day, sleep)) },
                                        selectedDayOverride = nightSpecSelectedDay,
                                        onSelectedDayChange = { nightSpecSelectedDay = it },
                                        modifier = base,
                                    )

                                    NightSpecTab.VITALS -> NightSpecVitalsScreen(
                                        vm = vm,
                                        syncBusy = effectiveSyncBusy,
                                        recentlySynced = effectiveRecentlySynced,
                                        syncPhaseText = effectiveSyncStatus,
                                        onToggleClassic = ::toggleUiMode,
                                        onOpenSettings = {
                                            settingsSection = SettingsSection.SYNC
                                            push(DetailRoute.Settings)
                                        },
                                        onOpenPillar = { pillar, day -> push(DetailRoute.PillarDetail(pillar, day)) },
                                        selectedDayOverride = nightSpecSelectedDay,
                                        onSelectedDayChange = { nightSpecSelectedDay = it },
                                        modifier = base,
                                    )

                                    NightSpecTab.MY_HEALTH -> NightSpecMyHealthScreen(
                                        vm = vm,
                                        dnaMatchedCount = dnaMatchedCount,
                                        syncBusy = effectiveSyncBusy,
                                        recentlySynced = effectiveRecentlySynced,
                                        syncPhaseText = effectiveSyncStatus,
                                        onToggleClassic = ::toggleUiMode,
                                        onOpenSettings = {
                                            settingsSection = SettingsSection.SYNC
                                            push(DetailRoute.Settings)
                                        },
                                        onOpenDna = { push(DetailRoute.Dna) },
                                        modifier = base,
                                    )

                                    NightSpecTab.EXPLORE -> NightSpecExploreScreen(
                                        vm = vm,
                                        dashboardConfig = dashboardConfig,
                                        dnaSuite = dnaSuite,
                                        dnaMatchedCount = dnaMatchedCount,
                                        syncBusy = effectiveSyncBusy,
                                        recentlySynced = effectiveRecentlySynced,
                                        syncPhaseText = effectiveSyncStatus,
                                        onToggleClassic = ::toggleUiMode,
                                        onOpenSettings = {
                                            settingsSection = SettingsSection.SYNC
                                            push(DetailRoute.Settings)
                                        },
                                        onSelectPreset = { id ->
                                            updateDashboard(DashboardPresetsEngine.selectPreset(dashboardConfig, id))
                                        },
                                        onOpenEditor = { push(DetailRoute.DashboardEditor) },
                                        onOpenDomain = { push(DetailRoute.Domain(it)) },
                                        onOpenTrendMetric = { metric -> push(DetailRoute.Trends(metric)) },
                                        onOpenDna = { push(DetailRoute.Dna) },
                                        onOpenAllDays = { push(DetailRoute.AllDays) },
                                        onOpenDay = { day, sleep -> push(DetailRoute.DayReport(day, sleep)) },
                                        onOpenVital = { push(DetailRoute.Vital(it)) },
                                        modifier = base,
                                    )
                                }
                            }
                        }

                        when (mode) {
                            AppUiMode.CLASSIC -> OpenOuraBottomBar(
                                selected = activeTab,
                                syncBusy = effectiveSyncBusy,
                                recentlySynced = effectiveRecentlySynced,
                                onSelect = { activeTab = it },
                            )

                            AppUiMode.NIGHT_SPEC -> NightSpecBottomBar(
                                selected = nightSpecTab,
                                syncBusy = effectiveSyncBusy,
                                recentlySynced = effectiveRecentlySynced,
                                onSelect = { nightSpecTab = it },
                            )
                        }
                    }
                }
            }
        }
    }
}
