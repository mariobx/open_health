package md.thomas.openoura.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import md.thomas.openoura.aggregations.RawRingTelemetry
import md.thomas.openoura.aggregations.extractRawTelemetry
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.Summary
import md.thomas.openoura.diag.Diagnostics.log
import md.thomas.openoura.health.HealthExport
import md.thomas.openoura.models.ModelPipeline
import md.thomas.openoura.store.DB
import md.thomas.openoura.store.SummaryCache

/**
 * The load pipeline, ported from RootView.load in apps/ios/OuraApp/OuraApp.swift:
 * show the cached summary instantly → compute the model-free summary off the main
 * thread → publish → run the on-device models → publish again.
 *
 * A generation counter guards against an older pass overwriting a newer one when the
 * user syncs while a model run is still going.
 */
class SummaryViewModel(app: Application) : AndroidViewModel(app) {

    var summary by mutableStateOf<Summary?>(null)
        private set
    var loading by mutableStateOf(false)
        private set

    /** e.g. "staging sleep · night 3/12" — the ModelProgress pill on iOS. */
    var modelProgress by mutableStateOf<String?>(null)
        private set

    var hourlyHrRaw by mutableStateOf<String?>(null)
        private set
    var quickRaw by mutableStateOf<String?>(null)
        private set
    var livePulse by mutableStateOf(Core.LivePulse())
        private set
    var rawTelemetry by mutableStateOf(RawRingTelemetry())
        private set

    /** Every decoded ring event, loaded once per reload and shared by all Data tab cards. */
    var rawEvents by mutableStateOf<List<EventStore.Ev>>(emptyList())
        private set

    private var generation = 0
    private var job: Job? = null

    init {
        viewModelScope.launch {
            val cached = withContext(Dispatchers.IO) { SummaryCache.load(app) }
            if (summary == null && cached != null) summary = cached
            reload()
        }
    }

    fun reload() {
        val app = getApplication<Application>()
        generation += 1
        val mine = generation
        job?.cancel()
        job = viewModelScope.launch {
            loading = true
            try {
                val base = withContext(Dispatchers.IO) { Core.base(app) }
                if (mine != generation) return@launch
                if (base.error != null) {
                    log("core", "summary error: ${base.error}")
                    // Keep whatever is already on screen: an empty DB before the first
                    // sync is a normal state, not a reason to blank the UI.
                    if (summary == null) summary = base
                } else {
                    summary = base
                    withContext(Dispatchers.IO) { SummaryCache.save(app, base) }
                    HealthExport.push(app, base)
                }

                val (h, q, pulse) = withContext(Dispatchers.IO) {
                    val hourly = Core.hourlyHr(app, days = 0u, minutes = 15u)
                    val quick = Core.quick(app)
                    Triple(hourly, quick, Core.parseLivePulse(quick, hourly))
                }
                if (mine != generation) return@launch
                hourlyHrRaw = h
                quickRaw = q
                livePulse = pulse

                val (events, raw) = withContext(Dispatchers.IO) {
                    val evs = runCatching { EventStore.decodedEvents(DB.readPath(app)) }.getOrDefault(emptyList())
                    evs to runCatching { extractRawTelemetry(evs) }.getOrDefault(RawRingTelemetry())
                }
                if (mine != generation) return@launch
                rawEvents = events
                rawTelemetry = raw

                // The slow part: the on-device torch models. Absent in the `lite`
                // flavor, where ModelPipeline is a no-op and this returns immediately.
                val previous = summary
                val withModels = withContext(Dispatchers.Default) {
                    ModelPipeline.run(
                        context = app,
                        base = base,
                        previous = previous,
                        progress = { step -> viewModelScope.launch { modelProgress = step } },
                    )
                }
                if (mine != generation) return@launch
                if (withModels != null) {
                    summary = withModels
                    withContext(Dispatchers.IO) { SummaryCache.save(app, withModels) }
                    // Push again after the models land: the second pass is the one that
                    // carries sleep stages and detected sessions.
                    HealthExport.push(app, withModels)
                }
            } finally {
                if (mine == generation) {
                    loading = false
                    modelProgress = null
                }
            }
        }
    }
}
