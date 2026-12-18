package md.thomas.openoura.cards.ring

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import md.thomas.openoura.aggregations.BatteryDrainChart
import md.thomas.openoura.aggregations.SensorStreamBars
import md.thomas.openoura.cards.core.DomainCard
import md.thomas.openoura.cards.core.StatRow
import md.thomas.openoura.ui.Obs
import md.thomas.openoura.ui.ObsTag
import md.thomas.openoura.ui.fmt
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/**
 * The 12 Quiet Ink DomainCard composables for the Ring & Data domain.
 *
 * Reuses inherited public charts ([BatteryDrainChart], [SensorStreamBars]) alongside
 * custom Quiet Ink Canvas visualisations in [RingCharts.kt].
 */

private val CARD_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

private fun fmtCompactLong(n: Long): String = when {
    n >= 1_000_000L -> "%.1fM".format(n / 1_000_000.0)
    n >= 10_000L -> "%.1fk".format(n / 1_000.0)
    else -> "%,d".format(n)
}

private fun signedFmt(v: Double?, decimals: Int = 1): String {
    if (v == null || !v.isFinite()) return "-"
    val sign = if (v > 0.0) "+" else ""
    return "$sign${fmt(v, decimals)}"
}

// ── Section: Power ────────────────────────────────────────────────────────────────────────────

@Composable
fun BatteryDrainDomainCard(model: RingBatteryDrainModel) {
    val colors = Obs.colors
    val b = model.forecast
    DomainCard(
        title = "Battery Drain",
        question = "How fast is the ring battery draining and how long will it last?",
        state = model.state,
        source = "debug_data (tag 97, subtype 0x24: battery_pct, voltage_mv) via telemetry.batterySamples.",
        method = "Isolates the latest continuous discharge segment after any charge jump above 2%, then fits the linear drain rate in percent per day once the segment spans at least 1 hour and drops at least 1%.",
        citation = "Plett 2015",
        headline = model.headline,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BatteryDrainChart(battery = b)
            val detail = when {
                model.estimatedHoursLeft != null && b.dischargeSpanHours != null ->
                    "Est. ${model.estimatedHoursLeft.roundToInt()}h left from ${fmt(b.dischargeSpanHours, 1)}h discharge (${b.samplesCount} readings)."
                b.dischargeSpanHours != null ->
                    "Collecting 1h+ discharge with >=1% drop for drain forecast (${fmt(b.dischargeSpanHours, 1)}h so far, ${b.samplesCount} readings)."
                else ->
                    "Single battery reading logged (${b.samplesCount} packet). Waiting for discharge span."
            }
            Text(detail, fontFamily = Obs.mono, fontSize = 10.sp, color = colors.muted)
        }
    }
}

@Composable
fun ChargeCyclesDomainCard(summary: ChargeCyclesSummary) {
    val colors = Obs.colors
    val headline = if (summary.sessionCount > 0) {
        "${"%.2f".format(summary.equivalentFullCycles)} EFC"
    } else {
        null
    }
    DomainCard(
        title = "Charge Cycles",
        question = "How often is the ring charged and how much capacity is added?",
        state = summary.state,
        source = "debug_data (tag 97, subtype 0x24: battery_pct, voltage_mv) via telemetry.batterySamples.",
        method = "Detects upward charge climbs of at least 3% across consecutive battery samples, sums cumulative charge gained divided by 100 for equivalent full cycles (EFC), averages durations where sample spacing is within 3 hours, and tracks time since the latest charge.",
        citation = "Plett 2015",
        headline = headline,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ChargeSessionsChart(summary = summary)
            StatRow(
                items = listOf(
                    "charges" to "${summary.sessionCount}",
                    "avg gain" to (summary.avgGainPct?.let { "+${it.roundToInt()}%" } ?: "-"),
                    "avg dur." to formatCompactDurationMin(summary.avgDurationMin),
                    "since last" to (summary.hoursSinceLastCharge?.let { formatCompactDurationMin(it * 60.0) } ?: "-"),
                ),
            )
            summary.recentSessions.lastOrNull()?.let { latest ->
                Text(
                    text = "Latest charge: ${latest.startPct}% to ${latest.endPct}% (+${latest.gainPct}%)${latest.durationMin?.let { " in ${formatCompactDurationMin(it)}" } ?: ""}",
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = colors.muted,
                )
            }
        }
    }
}

@Composable
fun BatteryVoltageDomainCard(summary: BatteryVoltageSummary) {
    val colors = Obs.colors
    DomainCard(
        title = "Battery Voltage",
        question = "How does cell voltage track charge level and brownout headroom?",
        state = summary.state,
        source = "debug_data (tag 97, subtype 0x24: battery_pct and voltage_mv in 2500 to 4600 mV).",
        method = "Maps terminal cell voltage against reported state of charge in 10% buckets, computes headroom above the 3400 mV radio brownout reference, and fits linear voltage slope when charge spans at least 5%.",
        citation = "Plett 2015",
        headline = summary.latestVoltageMv?.let { "$it mV" },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            BatteryVoltageChart(summary = summary)
            StatRow(
                items = listOf(
                    "headroom" to (summary.headroomMv?.let { "+$it mV" } ?: "-"),
                    "min / max" to if (summary.minVoltageMv != null && summary.maxVoltageMv != null) {
                        "${summary.minVoltageMv}/${summary.maxVoltageMv}"
                    } else {
                        "-"
                    },
                    "slope" to (summary.mvPer10Pct?.let { "${fmt(it, 0)} mV/10%" } ?: "-"),
                    "readings" to "${summary.sampleCount}",
                ),
            )
            if (summary.mvPer10Pct == null) {
                Text(
                    text = "Voltage slope appears once battery readings span at least 5% charge (${summary.socSpanPct}% span so far).",
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = colors.muted,
                )
            }
        }
    }
}

// ── Section: Sensors ──────────────────────────────────────────────────────────────────────────

@Composable
fun SensorStreamsDomainCard(summary: RingSensorStreamSummary) {
    val colors = Obs.colors
    DomainCard(
        title = "Sensor Streams",
        question = "Which ring sensor streams are recording and in what share?",
        state = summary.state,
        source = "quick_summary_json (event_counts, decoded_events) with raw EventStore tag mapping (tags 65 to 139).",
        method = "Groups synced ring events by friendly sensor family, computes each stream share of total volume, and ranks streams from highest to lowest packet count.",
        headline = if (summary.distinctStreams > 0) "${summary.distinctStreams} streams" else null,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SensorStreamBars(breakdown = summary.breakdown)
            StatRow(
                items = listOf(
                    "total" to fmtCompactLong(summary.breakdown.totalEvents),
                    "decoded" to (summary.decodedPct?.let { "${fmt(it, 0)}%" } ?: "-"),
                    "top share" to (summary.topStreamSharePct?.let { "${fmt(it, 0)}%" } ?: "-"),
                    "source" to if (summary.usedRawFallback) "raw tags" else "core db",
                ),
            )
            summary.topStreamLabel?.let { top ->
                Text(
                    text = "Highest volume stream: $top.",
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = colors.muted,
                )
            }
        }
    }
}

@Composable
fun PpgSignalQualityDomainCard(summary: PpgSignalQualitySummary) {
    val colors = Obs.colors
    val gradeTone = when (summary.fitGrade) {
        "clean fit" -> colors.good
        "moderate noise" -> colors.chart
        else -> colors.bad
    }
    DomainCard(
        title = "PPG Signal Quality",
        question = "How clean is the optical pulse stream and how much is artifact?",
        state = summary.state,
        source = "green_ibi_quality_event (tag 128: quality array and ibi_ms array).",
        method = "Checks each optical beat sample against the ring firmware quality flag (quality = 1), physiological interval bounds (300 to 2000 ms), and contiguous beat to beat jump rate (>30% relative step). Reports sensor integrity only, with no heart rate or HRV values.",
        citation = "Orphanidou 2015 · Lipponen 2019",
        headline = summary.cleanYieldPct?.let { "${fmt(it, 0)}% clean" },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            summary.fitGrade?.let { grade ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ObsTag(grade, color = gradeTone)
                    Text(
                        text = "${summary.packetCount} packets, ${summary.totalSamples} beats",
                        fontFamily = Obs.mono,
                        fontSize = 10.sp,
                        color = colors.muted,
                    )
                }
            }
            PpgSignalQualityChart(summary = summary)
            StatRow(
                items = listOf(
                    "fw gate" to (summary.firmwarePassPct?.let { "${fmt(it, 1)}%" } ?: "-"),
                    "in range" to (summary.inRangePct?.let { "${fmt(it, 1)}%" } ?: "-"),
                    ">30% jump" to (summary.jumpArtifactPct?.let { "${fmt(it, 1)}%" } ?: "-"),
                    "artifact" to (summary.overallArtifactPct?.let { "${fmt(it, 1)}%" } ?: "-"),
                ),
            )
        }
    }
}

@Composable
fun FeatureSessionsDomainCard(summary: FeatureSessionsSummary) {
    val colors = Obs.colors
    val headline = summary.normalCompletionPct?.let { "${fmt(it, 0)}% ok" }
        ?: if (summary.totalEvents > 0) "${summary.totalEvents} ev" else null
    DomainCard(
        title = "Feature Sessions",
        question = "Which background ring features ran and how did each session end?",
        state = summary.state,
        source = "feature_session (tag 108: feature_id, session_status, status_name, value).",
        method = "Tallies ring feature lifecycle events by feature ID and exit code, grouping outcomes into starts, normal completions, interruptions (motion, charger, off finger, low battery), and unexpected errors.",
        headline = headline,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FeatureSessionsChart(summary = summary)
            StatRow(
                items = listOf(
                    "starts" to "${summary.startCount}",
                    "normal" to "${summary.normalEndCount}",
                    "interrupted" to "${summary.interruptedCount}",
                    "errors" to "${summary.errorCount}",
                ),
            )
            summary.latest?.let { latest ->
                val hm = latest.unixSec?.let {
                    Instant.ofEpochSecond(it).atZone(ZoneId.systemDefault()).format(CARD_TIME_FMT)
                }
                Text(
                    text = "Latest: ${latest.featureLabel} (${latest.statusLabel})${hm?.let { " at $it" } ?: ""}",
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = colors.muted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

// ── Section: Coverage ─────────────────────────────────────────────────────────────────────────

@Composable
fun WearStateDomainCard(summary: WearStateTimelineSummary) {
    val colors = Obs.colors
    val headline = summary.wearPctOfObserved?.let { "${fmt(it, 0)}% worn" }
        ?: summary.latestPhase?.label
    DomainCard(
        title = "Wear & Ring State",
        question = "When was the ring worn, off finger, or on the charger?",
        state = summary.state,
        source = "wear_event (tag 83: state, text) and state_change (tag 69: state, text) placed via RingClock.",
        method = "Places wear and ring state transitions on local wall time, classifies worn, off finger, and charger intervals from state codes and text descriptors, and checks daily wear against the 10 hour valid wear day threshold.",
        citation = "Troiano 2008 · Migueles 2017",
        headline = headline,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            WearTimelineChart(summary = summary)
            StatRow(
                items = listOf(
                    "worn" to formatCompactDurationMin(summary.wornMin),
                    "off finger" to formatCompactDurationMin(summary.offFingerMin),
                    "charger" to formatCompactDurationMin(summary.chargerMin),
                    "events" to "${summary.totalTransitions}",
                ),
            )
            if (summary.recentTransitions.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    for (t in summary.recentTransitions.take(4)) {
                        val tagShort = if (t.tag == TAG_WEAR_EVENT) "wear" else "state"
                        val detail = if (t.rawText.isNotBlank()) "s${t.stateCode ?: "?"} ${t.rawText}" else "s${t.stateCode ?: "?"}"
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "${t.timeLabel}  ${t.phase.label} ($tagShort)",
                                fontFamily = Obs.mono,
                                fontSize = 10.sp,
                                color = colors.ink2,
                            )
                            Text(
                                text = detail,
                                fontFamily = Obs.mono,
                                fontSize = 10.sp,
                                color = colors.muted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun HourlyCoverageDomainCard(summary: HourlyCoverageSummary) {
    val colors = Obs.colors
    DomainCard(
        title = "Hourly Coverage",
        question = "Which hours across recent days have continuous recordings vs gaps?",
        state = summary.state,
        source = "All RingClock dated events in EventStore (events placed via unixOf).",
        method = "Bins every dated event by local calendar date and clock hour (00 to 23), counts events per cell across up to 14 recent days, and computes active hours, internal recording gaps, and longest continuous recording streak.",
        citation = "Choi 2011 · Migueles 2017",
        headline = "${summary.activeHoursTotal}h active",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            HourlyCoverageHeatmapChart(summary = summary)
            StatRow(
                items = listOf(
                    "span cov." to (summary.coveragePctOfSpan?.let { "${fmt(it, 0)}%" } ?: "-"),
                    "gap hrs" to "${summary.gapHoursTotal}h",
                    "max streak" to "${summary.longestContinuousHours}h",
                    "10h+ days" to "${summary.validDays10h}/${summary.days.size}",
                ),
            )
            Text(
                text = "${fmtCompactLong(summary.totalDatedEvents.toLong())} dated events across ${summary.days.size} day${if (summary.days.size == 1) "" else "s"} (peak ${summary.maxHourlyEvents} ev/h).",
                fontFamily = Obs.mono,
                fontSize = 10.sp,
                color = colors.muted,
            )
        }
    }
}

@Composable
fun StorageInventoryDomainCard(summary: StorageInventorySummary) {
    val colors = Obs.colors
    DomainCard(
        title = "Storage Inventory",
        question = "How much local ring history is stored on this phone?",
        state = summary.state,
        source = "livePulse.totalEvents, quick_summary_json (decoded_events, next_cursor), summary.device, summary.nights, and EventStore timestamps.",
        method = "Tallies raw and decoded events in the local SQLite database, counts observed calendar days and completed nights, and computes the wall clock recording span and average ingest rate.",
        headline = "${fmtCompactLong(summary.totalEvents)} ev",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            summary.decodedPct?.let { pct ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Decoded coverage", fontFamily = Obs.mono, fontSize = 10.sp, color = colors.ink2)
                        Text(
                            "${fmtCompactLong(summary.decodedEvents)} / ${fmtCompactLong(summary.totalEvents)} (${fmt(pct, 0)}%)",
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = colors.muted,
                        )
                    }
                    StorageDecodedBar(decodedPct = pct)
                }
            }
            StatRow(
                items = listOf(
                    "days" to fmt(summary.daysOfData, 1),
                    "cal days" to "${summary.observedCalendarDays}",
                    "nights" to "${summary.recordedNights}",
                    "rate" to (summary.eventsPerHour?.let { "${fmt(it, 0)}/h" } ?: "-"),
                ),
            )
            if (summary.earliestLabel != null && summary.latestLabel != null) {
                Text(
                    text = "Span: ${summary.earliestLabel} to ${summary.latestLabel}${summary.spanHours?.let { " (${formatCompactDurationMin(it * 60.0)})" } ?: ""}",
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = colors.muted,
                )
            }
        }
    }
}

// ── Section: System ───────────────────────────────────────────────────────────────────────────

@Composable
fun BleSyncCadenceDomainCard(summary: BleSyncCadenceSummary) {
    val colors = Obs.colors
    val freshnessTone = when (summary.freshnessState) {
        "fresh" -> colors.good
        "recent" -> colors.chart
        else -> colors.bad
    }
    DomainCard(
        title = "BLE Sync Cadence",
        question = "How often does the ring sync over Bluetooth and how fresh is it?",
        state = summary.state,
        source = "ble_connection (tag 91), time_sync (tag 66), and livePulse.lastSyncUnix.",
        method = "Places BLE connection and time sync timestamps on wall time, clusters bursts within 5 minutes into discrete sync sessions, computes median inter sync cadence, and measures elapsed time since the latest sync.",
        headline = summary.minutesSinceLastSync?.let { "${formatCompactDurationMin(it)} ago" },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            summary.freshnessState?.let { stateLabel ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ObsTag(stateLabel, color = freshnessTone)
                    summary.lastSyncLabel?.let { lbl ->
                        Text("Last sync $lbl", fontFamily = Obs.mono, fontSize = 10.sp, color = colors.muted)
                    }
                }
            }
            BleSyncCadenceChart(summary = summary)
            StatRow(
                items = listOf(
                    "sessions" to "${summary.sessionCount}",
                    "median gap" to formatCompactDurationMin(summary.medianIntervalMin),
                    "ble pkts" to "${summary.bleEventCount}",
                    "time syncs" to "${summary.timeSyncCount}",
                ),
            )
        }
    }
}

@Composable
fun RtcClockHealthDomainCard(summary: RtcClockHealthSummary) {
    val colors = Obs.colors
    val statusTone = when (summary.status) {
        "healthy", "single anchor" -> colors.good
        "phone fallback" -> colors.chart
        else -> colors.bad
    }
    val headline = when {
        summary.medianDriftSecPerDay != null -> "${signedFmt(summary.medianDriftSecPerDay, 1)} s/d"
        summary.medianLiveCaptureOffsetSec != null -> "${signedFmt(summary.medianLiveCaptureOffsetSec, 1)}s"
        summary.totalAnchors > 0 -> "${summary.totalAnchors} anchor${if (summary.totalAnchors == 1) "" else "s"}"
        else -> null
    }
    DomainCard(
        title = "RTC Clock Health",
        question = "How closely is the ring's internal clock tracking wall time?",
        state = summary.state,
        source = "rtc_beacon (tag 133: unix_time), time_sync (tag 66: unix_time, source), ring_start (tag 65), and RingClock.",
        method = "Compares ring decisecond counter intervals (ds / 10) against authoritative wall clock intervals between consecutive ring anchors inside the same boot epoch to estimate crystal drift in ppm and seconds per day, flags intervals exceeding 2% disagreement as stalls or jumps, and counts monotonic boot epochs.",
        citation = "IEEE 1139",
        headline = headline,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ObsTag(summary.status, color = statusTone)
                Text(
                    text = summary.medianDriftPpm?.let { "${signedFmt(it, 0)} ppm" }
                        ?: "needs 2+ anchors in same boot",
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = colors.muted,
                )
            }
            RtcDriftChart(summary = summary)
            StatRow(
                items = listOf(
                    "rtc / sync" to "${summary.rtcBeaconCount} / ${summary.ringTimeSyncCount}",
                    "epochs" to "${summary.bootEpochCount}",
                    "boots" to "${summary.bootMarkerCount}",
                    "residual" to (summary.medianClockResidualSec?.let { "${fmt(it, 1)}s" } ?: "-"),
                ),
            )
            if (summary.anomalousIntervalCount > 0) {
                Text(
                    text = "${summary.anomalousIntervalCount} anchor interval${if (summary.anomalousIntervalCount == 1) "" else "s"} exceeded 2% clock agreement (counter stall or jump).",
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = colors.bad,
                )
            }
        }
    }
}

@Composable
fun HardwareDiagnosticsDomainCard(summary: HardwareDiagnosticsSummary) {
    val colors = Obs.colors
    DomainCard(
        title = "Hardware & Firmware",
        question = "What firmware, boot records, and self test diagnostics does the ring report?",
        state = summary.state,
        source = "summary.device, quick_summary_json.device, ring_start (tag 65), and self_test_data_event (tag 121).",
        method = "Reads device serial and firmware metadata, parses boot records from tag 65 JSON or raw 14 byte bodies, lists reboot reason codes verbatim, and counts self test diagnostic packets by raw subtype byte without inferring pass or fail status.",
        headline = summary.firmwareVersion?.let { "fw $it" } ?: "detected",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            StatRow(
                items = listOf(
                    "firmware" to (summary.firmwareVersion ?: "-"),
                    "bootloader" to (summary.bootloaderVersion ?: "-"),
                    "api" to (summary.apiVersion ?: "-"),
                    "boots" to "${summary.bootCount}",
                ),
            )
            if (summary.serial != null || summary.bootReasonCounts.isNotEmpty()) {
                val parts = ArrayList<String>()
                summary.serial?.let { parts.add("serial $it") }
                if (summary.bootReasonCounts.isNotEmpty()) {
                    val reasons = summary.bootReasonCounts.joinToString(", ") { (code, cnt) -> "r$code x$cnt" }
                    parts.add("boot reasons: $reasons")
                }
                if (summary.firmwareHistory.size > 1) {
                    parts.add("history: ${summary.firmwareHistory.joinToString(" to ")}")
                }
                Text(
                    text = parts.joinToString(" | "),
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = colors.ink2,
                )
            }
            if (summary.selfTestSubtypes.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            text = "Self test packets (raw subtypes)",
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.ink2,
                        )
                        Text(
                            text = "${summary.selfTestTotalCount} total",
                            fontFamily = Obs.mono,
                            fontSize = 10.sp,
                            color = colors.muted,
                        )
                    }
                    SelfTestSubtypeBars(subtypes = summary.selfTestSubtypes)
                }
            } else {
                Text(
                    text = "No self test diagnostic packets (tag 121) synced yet.",
                    fontFamily = Obs.mono,
                    fontSize = 10.sp,
                    color = colors.muted,
                )
            }
        }
    }
}
