package md.thomas.openoura.cards.core

import md.thomas.openoura.aggregations.decodeHourlyHr
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import md.thomas.openoura.trends.TrendMetric
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Central lookup facade for plain-English widget guide metadata ([WidgetPlainMetadata]) and
 * full-data history inspectors ([AllTimeSeriesData]).
 *
 * Compiles standalone in this branch with empty batch maps so sibling widget-guide batches A/B/C
 * can be merged and wired into [registeredMetadata] / [registeredInspectors] in a single line,
 * while already providing Summary-backed fallback inspectors and data-trust hints across all
 * Overview, Trend, Domain, and Ring widgets.
 */
object WidgetGuideRegistry {

    // Coordinator merge hook: combine Batch A + Batch B + Batch C metadata maps (142 widgets).
    private val registeredMetadata: Map<String, WidgetPlainMetadata> by lazy {
        WidgetMetadataBatchA.metadata + WidgetMetadataBatchB.metadata + WidgetMetadataBatchC.metadata
    }

    // Optional coordinator merge hook for custom per-widget inspector builders.
    private val registeredInspectors: Map<String, (CardContext) -> AllTimeSeriesData?> = emptyMap()

    fun allMetadata(): Map<String, WidgetPlainMetadata> = registeredMetadata

    fun lookup(widgetId: String?): WidgetPlainMetadata? {
        val raw = widgetId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        registeredMetadata[raw]?.let { return it }
        val suffix = ":$raw"
        registeredMetadata.entries.firstOrNull { it.key.endsWith(suffix) }?.value?.let { return it }
        return fallbackMetadata(raw)
    }

    fun lookupByTitle(title: String?): WidgetPlainMetadata? {
        val clean = title?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return registeredMetadata.values.firstOrNull {
            it.widgetId.equals(clean, ignoreCase = true)
        }
    }

    fun inspectorFor(widgetId: String?, ctx: CardContext): AllTimeSeriesData? {
        val raw = widgetId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        registeredInspectors[raw]?.invoke(ctx)?.let { return it }
        WidgetMetadataBatchA.buildInspectorSeries(raw, ctx)?.let { return it }
        WidgetMetadataBatchB.buildInspectorSeries(raw, ctx)?.let { return it }
        WidgetMetadataBatchC.buildInspectorSeries(raw, ctx)?.let { return it }
        val suffix = ":$raw"
        registeredInspectors.entries.firstOrNull { it.key.endsWith(suffix) }?.value?.invoke(ctx)?.let { return it }
        registeredMetadata.keys.firstOrNull { it.endsWith(suffix) }?.let { fullId ->
            WidgetMetadataBatchA.buildInspectorSeries(fullId, ctx)?.let { return it }
            WidgetMetadataBatchB.buildInspectorSeries(fullId, ctx)?.let { return it }
            WidgetMetadataBatchC.buildInspectorSeries(fullId, ctx)?.let { return it }
        }
        return fallbackInspector(raw, ctx)
    }

    private fun fallbackMetadata(widgetId: String): WidgetPlainMetadata? = when (widgetId) {
        "overview:today" -> WidgetPlainMetadata(
            widgetId = widgetId,
            plainSubtitle = "Last night's sleep paired with today's waking movement.",
            whatItMeans = "Pairs the sleep you woke from this morning with your daytime movement on the same calendar day.",
            whatMovesIt = "Earlier wind-down and steady waking movement shift both halves of your daily summary.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Sleep window comes from ring biometrics; step totals remain motion estimates until calibrated.",
            formulaSummary = "Wake-day pairing of longest overnight sleep row and waking MET / daily activity totals.",
            summaryPaths = listOf("nights", "activity_daily", "activity_profile"),
        )
        "overview:vitals" -> WidgetPlainMetadata(
            widgetId = widgetId,
            plainSubtitle = "Nightly HRV, resting heart rate, skin temperature, and blood oxygen.",
            whatItMeans = "Compares your core overnight recovery signals against your recent personal baseline.",
            whatMovesIt = "Training load, late meals, alcohol, room temperature, and illness shift these four signals.",
            trustLevel = DataTrustLevel.SENSOR,
            trustNote = "HRV, heart rate, and skin temperature come directly from ring sensors; blood oxygen uses an uncalibrated red/IR curve.",
            formulaSummary = "Nightly primary-sleep values with live daytime heart rate fallback.",
            summaryPaths = listOf("nights", "vitals"),
        )
        "overview:digest" -> WidgetPlainMetadata(
            widgetId = widgetId,
            plainSubtitle = "Short plain-language recap generated locally from your ring summary.",
            whatItMeans = "Highlights the largest shifts in your latest sleep, recovery, and movement readings.",
            whatMovesIt = "Updates automatically whenever new ring events finish syncing.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Deterministic text summary over latest night and activity deltas.",
            summaryPaths = listOf("digest"),
        )
        "overview:cardio_summary" -> WidgetPlainMetadata(
            widgetId = widgetId,
            plainSubtitle = "Estimated vascular age, pulse wave velocity, and VO2max.",
            whatItMeans = "Tracks long-term arterial stiffness from finger pulse wave velocity alongside estimated aerobic capacity.",
            whatMovesIt = "Consistent aerobic exercise, regular sleep timing, and lower resting heart rate support healthier readings over months.",
            trustLevel = DataTrustLevel.ESTIMATE,
            trustNote = "VO2max uses a profile age/weight estimate unless a calibrated walking test is present.",
            formulaSummary = "PPG pulse wave velocity vascular age estimate plus profile-derived VO2max.",
            summaryPaths = listOf("cardio", "fitness", "profile"),
        )
        "overview:device_summary" -> WidgetPlainMetadata(
            widgetId = widgetId,
            plainSubtitle = "Ring serial, firmware, battery charge, sync timestamp, and stored days.",
            whatItMeans = "Shows hardware health and how much history is stored locally on your phone.",
            whatMovesIt = "Charging your ring before bed and keeping background sync active prevents gaps.",
            trustLevel = DataTrustLevel.SENSOR,
            formulaSummary = "Direct ring telemetry and local SQLite event inventory.",
            summaryPaths = listOf("device"),
        )
        else -> when {
            widgetId.startsWith("trend:") -> {
                val id = widgetId.removePrefix("trend:")
                val metric = TrendMetric.entries.firstOrNull { it.id == id }
                val isSteps = id.contains("step")
                val isSpo2 = id.contains("spo2") || id.contains("oxygen")
                WidgetPlainMetadata(
                    widgetId = widgetId,
                    plainSubtitle = metric?.caption ?: "Rolling daily trend compared against your personal 14-day baseline.",
                    whatItMeans = "Plots each recorded day alongside your rolling typical range (P25 to P75) so multi-week shifts stand out from single-day noise.",
                    whatMovesIt = "Sustained schedule, training, recovery, or seasonal changes move the rolling average.",
                    trustLevel = when {
                        isSpo2 -> DataTrustLevel.UNCALIBRATED
                        isSteps -> DataTrustLevel.ESTIMATE
                        else -> DataTrustLevel.DERIVED
                    },
                    trustNote = when {
                        isSpo2 -> "Blood oxygen uses a generic 92 to 93% red/IR quadratic curve not yet calibrated for Gen 5."
                        isSteps -> "Step counts are estimated from accelerometer motion features rather than a calibrated pedometer."
                        else -> null
                    },
                    formulaSummary = "Causal 14-day rolling median and P25 to P75 typical-range band with missing days left as visual gaps.",
                )
            }
            widgetId.contains("spo2") -> WidgetPlainMetadata(
                widgetId = widgetId,
                plainSubtitle = "Overnight blood oxygen saturation from red and infrared optical channels.",
                whatItMeans = "Tracks overnight blood oxygen average and brief saturation dips during sleep.",
                whatMovesIt = "Altitude, nasal congestion, sleeping position, and breathing steadiness influence overnight readings.",
                trustLevel = DataTrustLevel.UNCALIBRATED,
                trustNote = "Computed from raw red/IR ratios with a generic quadratic curve not yet calibrated for Gen 5.",
                formulaSummary = "Nightly mean SpO2 and >= 3% desaturation dip detection.",
            )
            widgetId.contains("steps") || widgetId.contains("distance") -> WidgetPlainMetadata(
                widgetId = widgetId,
                plainSubtitle = "Daily movement volume estimated from ring accelerometer features.",
                whatItMeans = "Tracks day-to-day walking and movement volume relative to your usual routine.",
                whatMovesIt = "Walking bouts, workouts, and hourly movement breaks raise daily totals.",
                trustLevel = DataTrustLevel.ESTIMATE,
                trustNote = "Derived from ring motion features and profile stride estimate, not direct GPS or calibrated step hardware.",
                formulaSummary = "Daily motion-estimated step count and stride-scaled distance.",
            )
            widgetId.startsWith("dna:") -> WidgetPlainMetadata(
                widgetId = widgetId,
                plainSubtitle = "Local genotype panel scored directly against your cached VCF file.",
                whatItMeans = "Summarizes matched variants and polygenic scores from your personal genome file without sending raw genotypes externally.",
                whatMovesIt = "Static germline variants do not change day to day; pair them with your ring trends to see real-world expression.",
                trustLevel = DataTrustLevel.DERIVED,
                formulaSummary = "Local rsID allele matching and published PGS weight summation.",
            )
            else -> null
        }
    }

    private fun fallbackInspector(widgetId: String, ctx: CardContext): AllTimeSeriesData? {
        val s = ctx.summary
        if (widgetId.startsWith("trend:")) {
            val metricId = widgetId.removePrefix("trend:")
            val metric = TrendMetric.entries.firstOrNull { it.id == metricId } ?: return null
            return SummaryAllTimeSeries.forTrend(s, metric)
        }

        return when (widgetId) {
            "overview:today" -> SummaryAllTimeSeries.forTrend(s, TrendMetric.SLEEP_DURATION)
                ?: buildOverviewTodayInspector(s)
            "overview:vitals" -> SummaryAllTimeSeries.forTrend(s, TrendMetric.HRV)
            "overview:digest" -> buildDigestInspector(s)
            "overview:cardio_summary" -> buildCardioInspector(s)
            "overview:device_summary" -> buildDeviceInspector(ctx)
            else -> matchDomainFallbackSeries(widgetId, ctx)
        }
    }

    private fun matchDomainFallbackSeries(widgetId: String, ctx: CardContext): AllTimeSeriesData? {
        val s = ctx.summary
        val key = widgetId.substringAfter(':', widgetId)
        return when {
            key == "sleep_efficiency" -> SummaryAllTimeSeries.sleepEfficiency(s)
            key.contains("breath") || key.contains("respiratory") -> SummaryAllTimeSeries.breathRate(s)
            key.contains("spo2") -> nightlySeriesData(
                summary = s,
                title = "Nightly Blood Oxygen History",
                unit = "%",
                higherIsBetter = true,
                pick = { it.spo2Mean?.takeIf { v -> v in 70.0..100.0 } },
            )
            key.contains("live_hr") || key.contains("hourly_hr") || key.contains("hr_spread") || key.contains("hr_zones") -> {
                val hourly = decodeHourlyHr(ctx.hourlyHrRaw)
                val byDay = hourly?.bins
                    ?.filter { it.median != null && it.median.isFinite() && it.median in 25.0..220.0 && it.ymd.isNotBlank() }
                    ?.groupBy { it.ymd }
                    ?.entries
                    ?.sortedBy { it.key }
                    ?.mapNotNull { (day, bins) ->
                        val meds = bins.mapNotNull { it.median }
                        if (meds.isEmpty()) null else {
                            val avg = meds.average()
                            AllTimePoint(day = day, value = avg, label = "${avg.roundToInt()} bpm median")
                        }
                    }
                    .orEmpty()
                if (byDay.isNotEmpty()) {
                    AllTimeSeriesData(
                        title = "Daily Daytime Heart Rate",
                        unit = "bpm",
                        points = byDay,
                        higherIsBetter = false,
                    )
                } else {
                    SummaryAllTimeSeries.forTrend(s, TrendMetric.RESTING_HR)
                }
            }
            key.contains("rhr") || key.contains("resting_hr") || key.contains("nocturnal_dip") || key.contains("nocturnal_curve") ->
                SummaryAllTimeSeries.forTrend(s, TrendMetric.RESTING_HR)
            key.contains("hrv") || key.contains("poincare") || key.contains("lomb") || key.contains("dfa") || key.contains("prsa") || key.contains("readiness") || key.contains("rebound") ->
                SummaryAllTimeSeries.forTrend(s, TrendMetric.HRV)
            key.contains("temp") || key.contains("thermal") ->
                SummaryAllTimeSeries.forTrend(s, TrendMetric.SKIN_TEMP)
            key.contains("deep") || key.contains("ultradian") ->
                SummaryAllTimeSeries.deepSleep(s)
            key.contains("rem") || key.contains("cycles") ->
                SummaryAllTimeSeries.remSleep(s)
            key.contains("sleep") || key.contains("chronotype") || key.contains("jetlag") || key.contains("bedtime") ->
                SummaryAllTimeSeries.forTrend(s, TrendMetric.SLEEP_DURATION)
            key.contains("energy") || key.contains("kcal") || key.contains("burn") ->
                SummaryAllTimeSeries.forTrend(s, TrendMetric.ACTIVE_CALORIES)
            key.contains("step") || key.contains("distance") || key.contains("activity") || key.contains("vilpa") || key.contains("who_goal") || key.contains("pace") || key.contains("sitting") || key.contains("acwr") || key.contains("monotony") || key.contains("banister") ->
                SummaryAllTimeSeries.forTrend(s, TrendMetric.STEPS)
                    ?: SummaryAllTimeSeries.forTrend(s, TrendMetric.ACTIVE_CALORIES)
            key == "vascular_age" || key == "vo2max_fitness" -> buildCardioInspector(s)
            widgetId.startsWith("body:body_mass") || widgetId.startsWith("body:body_resting") || widgetId.startsWith("body:body_compartments") ->
                buildProfileInspector(s)
            widgetId.startsWith("ring:") -> buildDeviceInspector(ctx)
            else -> null
        }
    }

    private fun nightlySeriesData(
        summary: Summary,
        title: String,
        unit: String,
        higherIsBetter: Boolean?,
        pick: (md.thomas.openoura.data.NightRow) -> Double?,
    ): AllTimeSeriesData? {
        val pts = summary.nightlySeries(pick).map { dv ->
            AllTimePoint(
                day = dv.date,
                value = dv.value,
                label = String.format(Locale.US, "%.1f %s", dv.value, unit).trim(),
            )
        }
        if (pts.isEmpty()) return null
        return AllTimeSeriesData(
            title = title,
            unit = unit,
            points = pts,
            higherIsBetter = higherIsBetter,
        )
    }

    private fun buildOverviewTodayInspector(s: Summary): AllTimeSeriesData? {
        val latestDay = s.days.firstOrNull() ?: return null
        val night = s.nightForDay(latestDay)
        val daily = s.activityDaily[latestDay]
        val rows = buildList {
            add(WidgetInspectorRow("Latest day", latestDay))
            night?.inBedH?.takeIf { it.isFinite() }?.let {
                add(WidgetInspectorRow("Time in bed", String.format(Locale.US, "%.1f h", it)))
            }
            night?.efficiency?.takeIf { it.isFinite() }?.let {
                add(WidgetInspectorRow("Sleep efficiency", "${it.roundToInt()}%"))
            }
            daily?.activeKcal?.takeIf { it.isFinite() }?.let {
                add(WidgetInspectorRow("Active burn", "${it.roundToInt()} kcal"))
            }
            add(
                WidgetInspectorRow(
                    label = "Steps",
                    value = daily?.steps?.takeIf { it.isFinite() }?.let { "${it.roundToInt()}" } ?: "Uncalibrated",
                    detail = "Motion-estimated step proxy",
                )
            )
        }
        return AllTimeSeriesData(
            title = "Today's Summary Inspector",
            unit = "",
            points = emptyList(),
            showAverageLine = false,
            detailRows = rows,
        )
    }

    private fun buildDigestInspector(s: Summary): AllTimeSeriesData {
        val rows = buildList {
            add(
                WidgetInspectorRow(
                    label = "Latest digest",
                    value = if (s.digest.isNullOrBlank()) "Pending first day" else "Generated",
                    detail = s.digest?.trim()?.takeIf { it.isNotEmpty() },
                )
            )
            add(WidgetInspectorRow("Recorded days", "${s.days.size}"))
            add(WidgetInspectorRow("Recorded nights", "${s.nights.size}"))
            add(WidgetInspectorRow("Detected workouts", "${s.workouts.count { it.isWorkout >= 0.5 }}"))
        }
        return AllTimeSeriesData(
            title = "Daily Digest Inspector",
            unit = "",
            points = emptyList(),
            showAverageLine = false,
            detailRows = rows,
        )
    }

    private fun buildCardioInspector(s: Summary): AllTimeSeriesData {
        val rows = buildList {
            val c = s.cardio
            add(
                WidgetInspectorRow(
                    label = "Cardiovascular age",
                    value = c?.vascularAge?.takeIf { it.isFinite() }?.let { String.format(Locale.US, "%.1f yr", it) } ?: "Calibrating",
                    detail = "Requires at least 14 nights of clean PPG pulse wave segments in the last 30 nights",
                )
            )
            c?.chronologicalAge?.takeIf { it.isFinite() }?.let {
                add(WidgetInspectorRow("Profile age", String.format(Locale.US, "%.1f yr", it)))
            }
            c?.pwvMs?.takeIf { it.isFinite() }?.let {
                add(WidgetInspectorRow("Pulse wave velocity", String.format(Locale.US, "%.2f m/s", it)))
            }
            c?.segments?.let {
                add(WidgetInspectorRow("PPG segments analyzed", "$it"))
            }
            add(
                WidgetInspectorRow(
                    label = "Cardio capacity (VO2max)",
                    value = s.fitness?.vo2max?.takeIf { it.isFinite() }?.let { String.format(Locale.US, "%.1f mL/kg/min", it) } ?: "Not available",
                    detail = "Estimate derived from profile age and weight model when walking test sensor data is absent",
                )
            )
        }
        return AllTimeSeriesData(
            title = "Cardiovascular & VO2max Inspector",
            unit = "",
            points = emptyList(),
            showAverageLine = false,
            detailRows = rows,
        )
    }

    private fun buildProfileInspector(s: Summary): AllTimeSeriesData {
        val p = s.profile
        val rows = buildList {
            add(WidgetInspectorRow("Sex", p?.sex ?: "Not set"))
            add(WidgetInspectorRow("Age", p?.age?.takeIf { it.isFinite() }?.let { "${it.roundToInt()} yr" } ?: "Not set"))
            add(WidgetInspectorRow("Height", p?.heightM?.takeIf { it.isFinite() }?.let { String.format(Locale.US, "%.2f m", it) } ?: "Not set"))
            add(WidgetInspectorRow("Weight", p?.weightKg?.takeIf { it.isFinite() }?.let { "${Units.kgToLbs(it).roundToInt()} lbs" } ?: "Not set"))
            add(WidgetInspectorRow("Ring size", p?.ringSize?.takeIf { it.isFinite() }?.let { "${it.roundToInt()}" } ?: "Not set"))
        }
        return AllTimeSeriesData(
            title = "Profile & Anthropometrics Inspector",
            unit = "",
            points = emptyList(),
            showAverageLine = false,
            detailRows = rows,
        )
    }

    private fun buildDeviceInspector(ctx: CardContext): AllTimeSeriesData {
        val d = ctx.summary.device
        val batPts = ctx.telemetry.batterySamples
            .filter { it.pct in 0..100 && isValidEpochSec(it.unixSec) }
            .groupBy { safeInstantOfEpochSecond(it.unixSec).toString().take(10) }
            .entries
            .sortedBy { it.key }
            .map { (day, samples) ->
                val lastPct = samples.last().pct.toDouble()
                AllTimePoint(day = day, value = lastPct, label = "${lastPct.roundToInt()}%")
            }
        val rows = buildList {
            add(WidgetInspectorRow("Serial", d?.serial ?: "Not paired"))
            add(WidgetInspectorRow("Firmware", d?.firmware ?: "Unknown"))
            add(WidgetInspectorRow("Battery", d?.batteryPct?.let { "$it%" } ?: "Unknown"))
            add(WidgetInspectorRow("Last synced", listOfNotNull(d?.synced, d?.syncedHm).joinToString(" ").ifBlank { "Never" }))
            add(WidgetInspectorRow("Total events in DB", "${ctx.livePulse.totalEvents}"))
            add(WidgetInspectorRow("Stored nights", "${ctx.summary.nights.size}"))
            add(WidgetInspectorRow("Stored active days", "${ctx.summary.days.size}"))
        }
        return AllTimeSeriesData(
            title = "Ring Hardware & Telemetry Inspector",
            unit = "%",
            points = batPts,
            higherIsBetter = true,
            showAverageLine = batPts.size > 1,
            detailRows = rows,
        )
    }
}
