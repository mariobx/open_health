package md.thomas.openoura.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import md.thomas.openoura.aggregations.AggregationsScreen
import md.thomas.openoura.aggregations.ResearchLabScreen
import md.thomas.openoura.ble.RingSync
import md.thomas.openoura.ble.RingSyncWorker
import md.thomas.openoura.ble.SyncScheduler
import md.thomas.openoura.cards.DomainRouter
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.data.VitalKind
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
    data object SleepDebt : DetailRoute
    data class Trends(val initialMetric: TrendMetric = TrendMetric.HRV) : DetailRoute
    data class Vital(val kind: VitalKind) : DetailRoute
    data object Aggregations : DetailRoute
    data object ResearchLab : DetailRoute
    data object Dna : DetailRoute
    data class Domain(val domain: DataDomain) : DetailRoute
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

    val activeDetail = detailStack.lastOrNull()
    fun push(route: DetailRoute) {
        detailStack = detailStack + route
    }
    fun pop() {
        detailStack = detailStack.dropLast(1)
    }

    // Refresh cached DNA trait count on launch and whenever returning from DNA Lab.
    LaunchedEffect(activeDetail) {
        if (activeDetail == null) {
            dnaMatchedCount = withContext(Dispatchers.IO) {
                DnaRepository.loadCachedReport(context)?.traits?.count { it.found && !it.noCall }
            }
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

                    DetailRoute.SleepDebt -> {
                        val debt = s?.sleepDebt
                        if (debt != null) {
                            SleepDebtScreen(debt, onBack = ::pop)
                        } else {
                            Sheet("Sleep debt", onBack = ::pop) {
                                Box(Modifier.fillMaxSize().padding(20.dp)) {
                                    EmptyNote(
                                        "Needs at least 5 recorded nights to compute your rolling 14-day sleep balance."
                                    )
                                }
                            }
                        }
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

                    DetailRoute.Aggregations -> if (s == null) {
                        pop()
                    } else {
                        AggregationsScreen(
                            s = s,
                            hourlyHrRaw = vm.hourlyHrRaw,
                            quickRaw = vm.quickRaw,
                            onBack = ::pop,
                            modifier = base,
                        )
                    }

                    DetailRoute.ResearchLab -> if (s == null) {
                        pop()
                    } else {
                        ResearchLabScreen(
                            s = s,
                            telemetry = vm.rawTelemetry,
                            onBack = ::pop,
                            modifier = base,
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
                        syncBusy = ring.busy,
                        recentlySynced = ring.wasRecentlySynced(),
                        syncStatus = ring.status,
                        lastHubSyncStatus = ManziSync.lastStatus(context),
                        onOpenSync = {
                            settingsSection = SettingsSection.SYNC
                            activeTab = MainTab.SETTINGS
                        },
                        onOpenProfile = {
                            settingsSection = SettingsSection.PROFILE
                            activeTab = MainTab.SETTINGS
                        },
                        onOpenDay = { day, sleep -> push(DetailRoute.DayReport(day, sleep)) },
                        onOpenAllDays = { push(DetailRoute.AllDays) },
                        onOpenSleepDebt = { push(DetailRoute.SleepDebt) },
                        onOpenTrends = { push(DetailRoute.Trends()) },
                        onOpenAggregations = { push(DetailRoute.Aggregations) },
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
