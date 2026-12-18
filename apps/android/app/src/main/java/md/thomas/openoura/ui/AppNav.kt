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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import md.thomas.openoura.ble.RingSync
import md.thomas.openoura.ble.RingSyncWorker
import md.thomas.openoura.ble.SyncScheduler
import md.thomas.openoura.cards.DomainRouter
import md.thomas.openoura.cards.core.CardContext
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
import md.thomas.openoura.ui.ringdark.RingDarkMyHealthScreen
import md.thomas.openoura.ui.ringdark.RingDarkPillarDetailScreen
import md.thomas.openoura.ui.ringdark.RingDarkTodayScreen
import md.thomas.openoura.ui.ringdark.RingDarkVitalsScreen
import md.thomas.openoura.ui.ringdark.RingPillar

/**
 * Full-screen drill-in destinations opened from Classic or Ring Dark tabs.
 * Primary navigation lives in either the Classic 3-tab bar ([MainTab]) or the
 * Ring Dark 4-tab bar ([RingDarkTab]).
 */
sealed interface DetailRoute {
    data class DayReport(val day: String, val sleep: Boolean) : DetailRoute
    data object AllDays : DetailRoute
    data class Trends(val initialMetric: TrendMetric = TrendMetric.HRV) : DetailRoute
    data class Vital(val kind: VitalKind) : DetailRoute
    data object Dna : DetailRoute
    data class Domain(val domain: DataDomain) : DetailRoute
    data object DashboardEditor : DetailRoute
    data class PillarDetail(val pillar: RingPillar, val day: String? = null) : DetailRoute
}

@Composable
fun AppNav(
    vm: SummaryViewModel,
    ring: RingSync,
    modifier: Modifier = Modifier,
    uiMode: AppUiMode = AppUiMode.CLASSIC,
    onSelectUiMode: (AppUiMode) -> Unit = {},
) {
    val colors = Obs.colors
    val context = LocalContext.current
    var activeTab by remember { mutableStateOf(MainTab.DASHBOARD) }
    var ringDarkTab by remember { mutableStateOf(RingDarkTab.TODAY) }
    var settingsSection by remember { mutableStateOf(SettingsSection.SYNC) }
    var detailStack by remember { mutableStateOf<List<DetailRoute>>(emptyList()) }
    var healthNote by remember { mutableStateOf<String?>(null) }
    var healthExportEnabled by remember { mutableStateOf(HealthExport.isEnabled(context)) }
    var dnaMatchedCount by remember { mutableStateOf<Int?>(null) }
    var dnaSuite by remember { mutableStateOf<DnaPanelsEngine.DnaSuiteSnapshot?>(null) }
    var dashboardConfig by remember { mutableStateOf(DashboardPresetStore.load(context)) }

    val activeDetail = detailStack.lastOrNull()
    fun push(route: DetailRoute) {
        detailStack = detailStack + route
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
            AppUiMode.RING_DARK -> {
                ringDarkTab = when (activeTab) {
                    MainTab.DASHBOARD -> RingDarkTab.TODAY
                    MainTab.DATA -> RingDarkTab.MY_HEALTH
                    MainTab.SETTINGS -> RingDarkTab.SETTINGS
                }
            }
            AppUiMode.CLASSIC -> {
                activeTab = when (ringDarkTab) {
                    RingDarkTab.TODAY, RingDarkTab.VITALS -> MainTab.DASHBOARD
                    RingDarkTab.MY_HEALTH -> MainTab.DATA
                    RingDarkTab.SETTINGS -> MainTab.SETTINGS
                }
                if (detailStack.any { it is DetailRoute.PillarDetail }) {
                    detailStack = detailStack.filterNot { it is DetailRoute.PillarDetail }
                }
            }
        }
        onSelectUiMode(target)
    }
    fun toggleUiMode() {
        switchUiMode(if (uiMode == AppUiMode.RING_DARK) AppUiMode.CLASSIC else AppUiMode.RING_DARK)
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
        AppUiMode.RING_DARK -> ringDarkTab == RingDarkTab.TODAY
    }
    BackHandler(enabled = detailStack.isNotEmpty() || !atRootTab) {
        if (detailStack.isNotEmpty()) {
            pop()
        } else if (uiMode == AppUiMode.RING_DARK) {
            ringDarkTab = RingDarkTab.TODAY
        } else {
            activeTab = MainTab.DASHBOARD
        }
    }

    // Opportunistic refresh on launch and when returning to the app via WorkManager.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) {
                SyncScheduler.syncNow(context, RingSyncWorker.SOURCE_AUTOMATIC)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // A sync that lands while a screen is open should refresh the rendered summary.
    LaunchedEffect(ring.lastSummary) {
        if (ring.lastSummary != null) vm.reload()
    }

    val s = vm.summary
    val base = Modifier.fillMaxSize()

    val sharedSettings: @Composable () -> Unit = {
        SettingsHubScreen(
            initialSection = settingsSection,
            onSectionChange = { settingsSection = it },
            uiMode = uiMode,
            onSelectUiMode = ::switchUiMode,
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
                    RingDarkPillarDetailScreen(
                        pillar = activeDetail.pillar,
                        initialDay = activeDetail.day,
                        ctx = ctx,
                        onBack = ::pop,
                        onOpenDayReport = { day, sleep -> push(DetailRoute.DayReport(day, sleep)) },
                        onOpenDomain = { push(DetailRoute.Domain(it)) },
                        onOpenVital = { push(DetailRoute.Vital(it)) },
                        modifier = base,
                    )
                }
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
                                    syncBusy = ring.busy,
                                    recentlySynced = ring.wasRecentlySynced(),
                                    syncStatus = ring.status,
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

                                MainTab.SETTINGS -> sharedSettings()
                            }

                            AppUiMode.RING_DARK -> when (ringDarkTab) {
                                RingDarkTab.TODAY -> RingDarkTodayScreen(
                                    vm = vm,
                                    syncBusy = ring.busy,
                                    recentlySynced = ring.wasRecentlySynced(),
                                    syncStatus = ring.status,
                                    lastHubSyncStatus = ManziSync.lastStatus(context),
                                    onToggleUiMode = ::toggleUiMode,
                                    onOpenPillar = { pillar, day -> push(DetailRoute.PillarDetail(pillar, day)) },
                                    onOpenDay = { day, sleep -> push(DetailRoute.DayReport(day, sleep)) },
                                    onOpenVital = { push(DetailRoute.Vital(it)) },
                                    onOpenDomain = { push(DetailRoute.Domain(it)) },
                                    onOpenSync = {
                                        settingsSection = SettingsSection.SYNC
                                        ringDarkTab = RingDarkTab.SETTINGS
                                    },
                                    modifier = base,
                                )

                                RingDarkTab.VITALS -> RingDarkVitalsScreen(
                                    vm = vm,
                                    dashboardConfig = dashboardConfig,
                                    dnaSuite = dnaSuite,
                                    syncBusy = ring.busy,
                                    recentlySynced = ring.wasRecentlySynced(),
                                    onToggleUiMode = ::toggleUiMode,
                                    onSelectPreset = { id ->
                                        updateDashboard(DashboardPresetsEngine.selectPreset(dashboardConfig, id))
                                    },
                                    onOpenEditor = { push(DetailRoute.DashboardEditor) },
                                    onOpenSync = {
                                        settingsSection = SettingsSection.SYNC
                                        ringDarkTab = RingDarkTab.SETTINGS
                                    },
                                    onOpenDay = { day, sleep -> push(DetailRoute.DayReport(day, sleep)) },
                                    onOpenAllDays = { push(DetailRoute.AllDays) },
                                    onOpenDomain = { push(DetailRoute.Domain(it)) },
                                    onOpenTrendMetric = { metric -> push(DetailRoute.Trends(metric)) },
                                    onOpenDna = { push(DetailRoute.Dna) },
                                    onOpenVital = { push(DetailRoute.Vital(it)) },
                                    modifier = base,
                                )

                                RingDarkTab.MY_HEALTH -> RingDarkMyHealthScreen(
                                    s = s,
                                    livePulse = vm.livePulse,
                                    dnaMatchedCount = dnaMatchedCount,
                                    syncBusy = ring.busy,
                                    recentlySynced = ring.wasRecentlySynced(),
                                    onToggleUiMode = ::toggleUiMode,
                                    onOpenSync = {
                                        settingsSection = SettingsSection.SYNC
                                        ringDarkTab = RingDarkTab.SETTINGS
                                    },
                                    onOpenDomain = { push(DetailRoute.Domain(it)) },
                                    onOpenTrends = { metric -> push(DetailRoute.Trends(metric)) },
                                    onOpenDna = { push(DetailRoute.Dna) },
                                    onOpenAllDays = { push(DetailRoute.AllDays) },
                                    modifier = base,
                                )

                                RingDarkTab.SETTINGS -> sharedSettings()
                            }
                        }
                    }

                    when (mode) {
                        AppUiMode.CLASSIC -> OpenOuraBottomBar(
                            selected = activeTab,
                            syncBusy = ring.busy,
                            recentlySynced = ring.wasRecentlySynced(),
                            onSelect = { activeTab = it },
                        )

                        AppUiMode.RING_DARK -> RingDarkBottomBar(
                            selected = ringDarkTab,
                            syncBusy = ring.busy,
                            recentlySynced = ring.wasRecentlySynced(),
                            onSelect = { ringDarkTab = it },
                        )
                    }
                }
            }
        }
    }
}
