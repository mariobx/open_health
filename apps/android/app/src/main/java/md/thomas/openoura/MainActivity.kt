package md.thomas.openoura

import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import md.thomas.openoura.ble.BlePermissions
import md.thomas.openoura.ble.RingSync
import md.thomas.openoura.ble.RingSyncWorker
import md.thomas.openoura.ble.SyncEngine
import md.thomas.openoura.ble.SyncScheduler
import md.thomas.openoura.homelab.ManziSync
import md.thomas.openoura.store.AppUiMode
import md.thomas.openoura.store.DB
import md.thomas.openoura.store.RingKeyStore
import md.thomas.openoura.store.UiModeStore
import md.thomas.openoura.store.isValidRingKey
import md.thomas.openoura.ui.AppNav
import md.thomas.openoura.ui.OpenOuraTheme
import md.thomas.openoura.ui.SummaryViewModel
import kotlin.math.max

/**
 * Pure-JVM 90-second cooldown debounce policy for automatic background ring + hub sync
 * triggered on app launch and foreground resume (`Lifecycle.Event.ON_START`).
 */
object AutoOpenSyncGate {
    const val COOLDOWN_MS: Long = 90_000L

    fun shouldTrigger(
        hasValidRingKey: Boolean,
        syncAlreadyRunning: Boolean,
        nowMs: Long,
        lastAutoAttemptMs: Long?,
        lastFinishedSyncMs: Long?,
    ): Boolean {
        if (!hasValidRingKey) return false
        if (syncAlreadyRunning) return false
        if (lastAutoAttemptMs != null && nowMs - lastAutoAttemptMs in 0 until COOLDOWN_MS) return false
        if (lastFinishedSyncMs != null && nowMs - lastFinishedSyncMs in 0 until COOLDOWN_MS) return false
        return true
    }

    fun isRecentlySynced(
        nowMs: Long,
        lastFinishedSyncMs: Long?,
    ): Boolean = lastFinishedSyncMs != null && nowMs - lastFinishedSyncMs in 0 until COOLDOWN_MS
}

class MainActivity : ComponentActivity() {

    @Volatile
    private var lastAutoAttemptAtMs: Long? = null

    @Volatile
    private var lastAutoCompletedAtMs: Long? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        val initialMode = UiModeStore.load(this)
        val initialSystemDark =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        applyEdgeToEdge(initialMode, initialSystemDark)
        super.onCreate(savedInstanceState)

        setContent {
            var uiMode by remember { mutableStateOf(initialMode) }
            val systemDark = isSystemInDarkTheme()
            val scope = rememberCoroutineScope()

            var autoSyncBusy by remember { mutableStateOf(false) }
            var autoSyncPhase by remember { mutableStateOf("") }
            var lastFinishedMs by remember { mutableLongStateOf(0L) }

            SideEffect {
                applyEdgeToEdge(uiMode, systemDark)
            }

            OpenOuraTheme(uiMode = uiMode, dark = systemDark) {
                val vm: SummaryViewModel = viewModel()
                val ring: RingSync = viewModel()
                val lifecycleOwner = LocalLifecycleOwner.current

                // Non-blocking background ring + hub sync on app open / resume with 90s cooldown.
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_START) {
                            val appCtx = applicationContext
                            val nowMs = System.currentTimeMillis()
                            val hasValidKey = RingKeyStore.load(appCtx)?.let(::isValidRingKey) == true
                            val alreadyRunning = autoSyncBusy || ring.busy || SyncEngine.isRunning()
                            val latestFinished = listOfNotNull(
                                ring.lastSuccessfulSyncAtMs,
                                ManziSync.lastSyncAtMs(appCtx),
                                lastAutoCompletedAtMs,
                                lastFinishedMs.takeIf { it > 0L },
                            ).maxOrNull()

                            if (
                                AutoOpenSyncGate.shouldTrigger(
                                    hasValidRingKey = hasValidKey,
                                    syncAlreadyRunning = alreadyRunning,
                                    nowMs = nowMs,
                                    lastAutoAttemptMs = lastAutoAttemptAtMs,
                                    lastFinishedSyncMs = latestFinished,
                                )
                            ) {
                                lastAutoAttemptAtMs = nowMs
                                autoSyncBusy = true
                                autoSyncPhase = "Syncing ring…"

                                scope.launch {
                                    try {
                                        if (BlePermissions.granted(appCtx)) {
                                            SyncScheduler.syncNow(appCtx, RingSyncWorker.SOURCE_AUTOMATIC)
                                            // Yield briefly so WorkManager / SyncEngine starts and updates ring.busy.
                                            delay(650L)
                                            var waitedMs = 0L
                                            while ((ring.busy || SyncEngine.isRunning()) && waitedMs < 90_000L) {
                                                val liveText = ring.status.takeIf { it.isNotBlank() } ?: "Syncing ring…"
                                                autoSyncPhase = liveText
                                                delay(350L)
                                                waitedMs += 350L
                                            }
                                        }

                                        // Follow up with non-blocking hub sync when credentials are configured
                                        // and no BLE drain is active.
                                        if (!SyncEngine.isRunning() && ManziSync.hasHubCredentials(appCtx)) {
                                            val hubLast = ManziSync.lastSyncAtMs(appCtx) ?: 0L
                                            val nowAfterBle = System.currentTimeMillis()
                                            if (nowAfterBle - hubLast >= AutoOpenSyncGate.COOLDOWN_MS) {
                                                val dbFile = DB.file(appCtx)
                                                val hasLocalDb = dbFile.exists() && dbFile.length() > 0L
                                                if (!hasLocalDb) {
                                                    autoSyncPhase = "Syncing hub…"
                                                    val pulled = withContext(Dispatchers.IO) {
                                                        ManziSync.pullDatabaseFromHub(appCtx)
                                                    }
                                                    if (pulled.isSuccess) {
                                                        vm.reload()
                                                    }
                                                } else if (ManziSync.autoPushEnabled(appCtx)) {
                                                    autoSyncPhase = "Syncing hub…"
                                                    withContext(Dispatchers.IO) {
                                                        ManziSync.pushDatabaseToHub(appCtx)
                                                    }
                                                }
                                            }
                                        }

                                        val doneMs = System.currentTimeMillis()
                                        lastAutoCompletedAtMs = doneMs
                                        lastFinishedMs = max(lastFinishedMs, doneMs)
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Throwable) {
                                        // Silent background failure; cached data remains visible.
                                    } finally {
                                        autoSyncBusy = false
                                        autoSyncPhase = ""
                                    }
                                }
                            }
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }

                val recentlySynced = AutoOpenSyncGate.isRecentlySynced(
                    nowMs = System.currentTimeMillis(),
                    lastFinishedSyncMs = listOfNotNull(
                        ring.lastSuccessfulSyncAtMs,
                        lastAutoCompletedAtMs,
                        lastFinishedMs.takeIf { it > 0L },
                    ).maxOrNull(),
                )

                AppNav(
                    vm = vm,
                    ring = ring,
                    uiMode = uiMode,
                    onSelectUiMode = { next ->
                        uiMode = next
                        UiModeStore.save(this@MainActivity, next)
                    },
                    autoSyncBusy = autoSyncBusy,
                    autoSyncPhase = autoSyncPhase,
                    autoRecentlySynced = recentlySynced,
                )
            }
        }
    }

    private fun applyEdgeToEdge(mode: AppUiMode, systemDark: Boolean) {
        if (mode == AppUiMode.NIGHT_SPEC) {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.dark(Color.BLACK),
            )
        } else {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { systemDark },
                navigationBarStyle = SystemBarStyle.auto(
                    Color.argb(0xe6, 0xFF, 0xFF, 0xFF),
                    Color.argb(0x80, 0x1b, 0x1b, 0x1b),
                ) { systemDark },
            )
        }
    }
}
