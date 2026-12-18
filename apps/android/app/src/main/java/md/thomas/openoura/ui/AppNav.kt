package md.thomas.openoura.ui

import androidx.activity.compose.BackHandler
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
import md.thomas.openoura.store.ProfileStore
import md.thomas.openoura.trends.LayeredVitalTrendView
import md.thomas.openoura.trends.TrendMetric
import md.thomas.openoura.trends.TrendsScreen

/**
 * Full-screen drill-in destinations opened from the Dashboard or the Data Hub.
 * Primary navigation lives in the 3-tab bottom bar ([MainTab]): Data · Dashboard · Settings.
 */
sealed interface DetailRoute {
    data class DayReport(val day: String, val sleep: Boolean) : DetailRoute
    data object AllDays : DetailRoute
    data class Trends(val initialMetric: TrendMetric = TrendMetric.HRV) : DetailRoute
    data class Vital(val kind: VitalKind) : DetailRoute
    data object Dna : DetailRoute
    data class Domain(val domain: DataDomain) : DetailRoute
    data object DashboardEditor : DetailRoute
}

@Composable
fun AppNav(vm: SummaryViewModel, ring: RingSync, modifier: Modifier = Modifier) {
    val colors = Obs.colors
    val context = LocalContext.current
    var activeTab by remember { mutableStateOf(MainTab.DASHBOARD) }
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

    BackHandler(enabled = detailStack.isNotEmpty() || activeTab != MainTab.DASHBOARD) {
        if (detailStack.isNotEmpty()) {
            pop()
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

    Column(
        modifier
            .fillMaxSize()
            .background(colors.paper)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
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

                    DetailRoute.Dna -> DnaScreen(
                        onBack = ::pop,
                        modifier = base,
                    )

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
                }
            } else {
                when (activeTab) {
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

                    MainTab.SETTINGS -> SettingsHubScreen(
                        initialSection = settingsSection,
                        onSectionChange = { settingsSection = it },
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
            }
        }

        if (activeDetail == null) {
            OpenOuraBottomBar(
                selected = activeTab,
                syncBusy = ring.busy,
                recentlySynced = ring.wasRecentlySynced(),
                onSelect = { activeTab = it },
            )
        }
    }
}
