package md.thomas.openoura.cards.ring

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import md.thomas.openoura.aggregations.SensorStreamBreakdown
import md.thomas.openoura.aggregations.SensorStreamRow
import md.thomas.openoura.aggregations.buildSensorStreamBreakdown
import md.thomas.openoura.aggregations.decodeQuickSummary
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.core.isValidEpochSec
import md.thomas.openoura.cards.core.safeInstantOfEpochSecond
import md.thomas.openoura.data.EventStore
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs

/**
 * Pure JVM sensor pipeline and signal-quality engines for the Ring & Data domain.
 *
 * Strictly device telemetry and signal quality ONLY: never derives or exposes heart rate,
 * HRV, skin temperature, or activity interpretations.
 */

// ── Ring Tag Constants ────────────────────────────────────────────────────────────────────────

internal const val TAG_RING_START = 65             // 0x41
internal const val TAG_TIME_SYNC = 66              // 0x42
internal const val TAG_DEBUG_EVENT = 67            // 0x43
internal const val TAG_STATE_CHANGE = 69           // 0x45
internal const val TAG_TEMP_EVENT = 70             // 0x46
internal const val TAG_MOTION_EVENT = 71           // 0x47
internal const val TAG_SLEEP_PERIOD_1 = 72         // 0x48
internal const val TAG_ACTIVITY_INFO = 80          // 0x50
internal const val TAG_WEAR_EVENT = 83             // 0x53
internal const val TAG_BLE_CONNECTION = 91         // 0x5B
internal const val TAG_HRV_EVENT = 93              // 0x5D
internal const val TAG_SELF_TEST_EVENT = 94        // 0x5E
internal const val TAG_IBI_AMPLITUDE = 96          // 0x60
internal const val TAG_DEBUG_DATA = 97             // 0x61
internal const val TAG_TEMP_PERIOD = 105           // 0x69
internal const val TAG_SLEEP_PERIOD_2 = 106        // 0x6A
internal const val TAG_MOTION_PERIOD = 107         // 0x6B
internal const val TAG_FEATURE_SESSION = 108       // 0x6C
internal const val TAG_SPO2_EVENT = 111            // 0x6F
internal const val TAG_SLEEP_ACM_PERIOD = 114      // 0x72
internal const val TAG_SLEEP_TEMP_EVENT = 117      // 0x75
internal const val TAG_BEDTIME_PERIOD = 118        // 0x76
internal const val TAG_SELF_TEST_DATA = 121        // 0x79
internal const val TAG_REAL_STEPS_1 = 126          // 0x7E
internal const val TAG_REAL_STEPS_2 = 127          // 0x7F
internal const val TAG_GREEN_IBI_QUALITY = 128     // 0x80
internal const val TAG_CVA_RAW_PPG = 129           // 0x81
internal const val TAG_SCAN_START = 130            // 0x82
internal const val TAG_SCAN_END = 131              // 0x83
internal const val TAG_RTC_BEACON = 133            // 0x85
internal const val TAG_SPO2_R_PI = 139             // 0x8B

// ── 4. Sensor Stream Breakdown (inherited engine + raw tag mapping) ───────────────────────────

data class RingSensorStreamSummary(
    val breakdown: SensorStreamBreakdown,
    val distinctStreams: Int,
    val topStreamLabel: String?,
    val topStreamSharePct: Double?,
    val decodedPct: Double?,
    val usedRawFallback: Boolean,
    val state: CardState,
)

/** Friendly non-physiological telemetry stream names keyed by raw ring tag ID. */
fun friendlyTagStreamLabel(tag: Int): String = when (tag) {
    TAG_GREEN_IBI_QUALITY -> "Green IBI"
    TAG_IBI_AMPLITUDE -> "Overnight IBI"
    TAG_TEMP_EVENT, TAG_TEMP_PERIOD, TAG_SLEEP_TEMP_EVENT -> "Skin Temp"
    TAG_MOTION_EVENT, TAG_MOTION_PERIOD, TAG_SLEEP_ACM_PERIOD -> "Motion"
    TAG_ACTIVITY_INFO -> "Activity MET"
    TAG_REAL_STEPS_1, TAG_REAL_STEPS_2 -> "Step Features"
    TAG_BLE_CONNECTION -> "BLE Sync"
    TAG_TIME_SYNC -> "Time Sync"
    TAG_WEAR_EVENT -> "Wear State"
    TAG_STATE_CHANGE -> "Ring State"
    TAG_FEATURE_SESSION -> "Feature Session"
    TAG_SELF_TEST_DATA, TAG_SELF_TEST_EVENT -> "Self Test"
    TAG_RTC_BEACON -> "RTC Beacon"
    TAG_RING_START -> "Ring Boot"
    TAG_DEBUG_DATA -> "Battery & Debug"
    TAG_DEBUG_EVENT -> "Debug Log"
    TAG_SCAN_START, TAG_SCAN_END -> "Radio Scan"
    TAG_SPO2_EVENT, TAG_SPO2_R_PI -> "SpO2 Packets"
    TAG_HRV_EVENT -> "HRV Packets"
    TAG_CVA_RAW_PPG -> "CVA Raw PPG"
    TAG_BEDTIME_PERIOD -> "Bedtime Marker"
    TAG_SLEEP_PERIOD_1, TAG_SLEEP_PERIOD_2 -> "Sleep Period"
    else -> "Tag $tag"
}

/** Friendly non-physiological telemetry stream names keyed by Rust `event_counts.kind`. */
fun friendlyKindStreamLabel(kind: String): String = when (kind.trim()) {
    "green_ibi_quality_event" -> "Green IBI"
    "ibi_and_amplitude_event" -> "Overnight IBI"
    "temp_event", "temp_period", "sleep_temp_event" -> "Skin Temp"
    "motion_event", "motion_period", "sleep_acm_period" -> "Motion"
    "activity_information", "activity_info_event" -> "Activity MET"
    "real_step_event_feature_1", "real_step_event_feature_2", "step_event" -> "Step Features"
    "ble_connection", "ble_connection_ind" -> "BLE Sync"
    "time_sync", "time_sync_ind" -> "Time Sync"
    "wear_event", "on_charger_event" -> "Wear State"
    "state_change" -> "Ring State"
    "feature_session" -> "Feature Session"
    "self_test_data_event", "self_test_event" -> "Self Test"
    "rtc_beacon" -> "RTC Beacon"
    "ring_start", "ring_start_ind" -> "Ring Boot"
    "debug_data", "battery_level_event" -> "Battery & Debug"
    "debug_event" -> "Debug Log"
    "scan_start", "scan_end" -> "Radio Scan"
    "spo2_event", "spo2_r_pi_event" -> "SpO2 Packets"
    "hrv_event" -> "HRV Packets"
    "cva_raw_ppg_data" -> "CVA Raw PPG"
    "bedtime_period" -> "Bedtime Marker"
    "sleep_period_information", "sleep_period_information_2", "sleep_period_info", "sleep_period_info_2" -> "Sleep Period"
    else -> kind.trim()
        .removeSuffix("_event")
        .split('_')
        .filter { it.isNotBlank() }
        .joinToString(" ") { w -> w.replaceFirstChar { it.uppercaseChar() } }
        .ifBlank { "Unknown" }
}

/**
 * Builds the Sensor Streams breakdown by reusing [buildSensorStreamBreakdown] on `quickRaw`
 * and falling back to grouping raw [EventStore.Ev] rows by numeric tag when `quickRaw` has
 * no event counts. Groups equivalent sensor families cleanly for scannable bars.
 */
fun buildRingSensorStreams(
    quickRaw: String?,
    events: List<EventStore.Ev>,
): RingSensorStreamSummary {
    val quick = decodeQuickSummary(quickRaw)
    val inherited = buildSensorStreamBreakdown(quick)

    val breakdown: SensorStreamBreakdown
    val usedFallback: Boolean

    if (inherited.streams.isNotEmpty() && inherited.totalEvents > 0L) {
        usedFallback = false
        // Group sibling kinds that share a friendly family (e.g. temp_event + temp_period).
        val merged = LinkedHashMap<String, Long>()
        for (row in inherited.streams) {
            val label = friendlyKindStreamLabel(row.kind)
            merged[label] = (merged[label] ?: 0L) + row.count
        }
        val total = merged.values.sum()
        val rows = merged.entries
            .sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
            .map { (label, count) ->
                SensorStreamRow(
                    kind = label.lowercase().replace(' ', '_'),
                    label = label,
                    count = count,
                    sharePct = if (total > 0L) count * 100.0 / total else 0.0,
                )
            }
        breakdown = inherited.copy(totalEvents = total, streams = rows)
    } else if (events.isNotEmpty()) {
        usedFallback = true
        val merged = LinkedHashMap<String, Long>()
        for (ev in events) {
            val label = friendlyTagStreamLabel(ev.tag)
            merged[label] = (merged[label] ?: 0L) + 1L
        }
        val total = merged.values.sum()
        val rows = merged.entries
            .sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
            .map { (label, count) ->
                SensorStreamRow(
                    kind = label.lowercase().replace(' ', '_'),
                    label = label,
                    count = count,
                    sharePct = if (total > 0L) count * 100.0 / total else 0.0,
                )
            }
        breakdown = SensorStreamBreakdown(
            totalEvents = total,
            decodedEvents = events.count { it.json != null }.toLong(),
            nextCursor = inherited.nextCursor,
            lastSyncUnix = inherited.lastSyncUnix,
            streams = rows,
            deviceSerial = inherited.deviceSerial,
            deviceFirmware = inherited.deviceFirmware,
        )
    } else {
        usedFallback = false
        breakdown = inherited
    }

    val top = breakdown.streams.firstOrNull()
    val decodedPct = if (breakdown.totalEvents > 0L && breakdown.decodedEvents != null) {
        (breakdown.decodedEvents!!.toDouble() * 100.0 / breakdown.totalEvents.toDouble()).coerceIn(0.0, 100.0)
    } else {
        null
    }

    val have = breakdown.totalEvents.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    return RingSensorStreamSummary(
        breakdown = breakdown,
        distinctStreams = breakdown.streams.size,
        topStreamLabel = top?.label,
        topStreamSharePct = top?.sharePct,
        decodedPct = decodedPct,
        usedRawFallback = usedFallback,
        state = CardState.gate("synced event", have, 1),
    )
}

// ── 5. Optical PPG Signal Quality & Artifact Rate (Orphanidou 2015 · Lipponen 2019) ───────────

private const val PPG_MIN_IBI_MS = 300.0
private const val PPG_MAX_IBI_MS = 2000.0
private const val PPG_ECTOPIC_JUMP_FRAC = 0.30
private const val PPG_CONTIGUOUS_BURST_DS = 150L  // 15 seconds in ring deciseconds
private const val PPG_CONTIGUOUS_BURST_SEC = 15L
private const val PPG_QUALITY_MIN_SAMPLES = 20
private const val MAX_PPG_HOURLY_BUCKETS = 24

data class PpgQualityHourBucket(
    val date: String,
    val hour: Int,
    val label: String,
    val sampleCount: Int,
    val cleanPct: Double,
    val firmwarePassPct: Double?,
    val artifactCount: Int,
)

data class PpgSignalQualitySummary(
    val packetCount: Int,
    val totalSamples: Int,
    val cleanSampleCount: Int,
    val firmwareFlaggedCount: Int,
    val inRangeCount: Int,
    val outOfRangeCount: Int,
    val evaluatedPairCount: Int,
    val jumpArtifactCount: Int,
    val qualityCodeCounts: Map<Int, Int>,
    /** Percentage of quality flags with firmware code == 1 (accepted by ring quality gate). */
    val firmwarePassPct: Double?,
    /** Percentage of IBI samples inside physiological 300..2000 ms bounds. */
    val inRangePct: Double?,
    /** Percentage of contiguous adjacent beat pairs exceeding 30% relative jump. */
    val jumpArtifactPct: Double?,
    /** Combined clean optical yield passing firmware gate, range bounds, and jump screen. */
    val cleanYieldPct: Double?,
    val overallArtifactPct: Double?,
    /** Pure sensor/fit data-quality label (never a cardiac or medical assessment). */
    val fitGrade: String?,
    val hourlyBuckets: List<PpgQualityHourBucket>,
    val state: CardState,
)

private fun jsonDoubleList(obj: JsonObject, key: String): List<Double> {
    val arr = obj[key] as? JsonArray ?: return emptyList()
    val out = ArrayList<Double>(arr.size)
    for (el in arr) {
        val v = (el as? JsonPrimitive)?.doubleOrNull
        out.add(v ?: Double.NaN)
    }
    return out
}

private fun jsonIntList(obj: JsonObject, key: String): List<Int?> {
    val arr = obj[key] as? JsonArray ?: return emptyList()
    val out = ArrayList<Int?>(arr.size)
    for (el in arr) {
        val p = el as? JsonPrimitive
        val v = p?.intOrNull ?: p?.doubleOrNull?.takeIf { it.isFinite() }?.toInt()
        out.add(v)
    }
    return out
}

/**
 * Computes optical PPG signal integrity and artifact rates from tag 128 (`green_ibi_quality_event`).
 * Evaluates three data-quality layers without exposing HR or HRV:
 * 1. Ring firmware quality flag (`quality == 1`)
 * 2. Physiological interval bounds (`300..2000 ms`)
 * 3. Contiguous beat-to-beat jump threshold (`>30%` relative change)
 */
fun computePpgSignalQuality(
    events: List<EventStore.Ev>,
    unixOf: (EventStore.Ev) -> Long?,
    zoneId: ZoneId = ZoneId.systemDefault(),
): PpgSignalQualitySummary {
    data class TimedPpgPacket(val ev: EventStore.Ev, val unixSec: Long?, val sortUnix: Long)

    val packets = events
        .asSequence()
        .filter { it.tag == TAG_GREEN_IBI_QUALITY && it.json != null }
        .map { ev ->
            val resolved = unixOf(ev)
            TimedPpgPacket(ev, resolved, resolved ?: ev.cu)
        }
        .sortedWith(compareBy<TimedPpgPacket> { it.sortUnix }.thenBy { it.ev.ds })
        .toList()

    if (packets.isEmpty()) {
        return PpgSignalQualitySummary(
            packetCount = 0,
            totalSamples = 0,
            cleanSampleCount = 0,
            firmwareFlaggedCount = 0,
            inRangeCount = 0,
            outOfRangeCount = 0,
            evaluatedPairCount = 0,
            jumpArtifactCount = 0,
            qualityCodeCounts = emptyMap(),
            firmwarePassPct = null,
            inRangePct = null,
            jumpArtifactPct = null,
            cleanYieldPct = null,
            overallArtifactPct = null,
            fitGrade = null,
            hourlyBuckets = emptyList(),
            state = CardState.gate("PPG beat samples", 0, PPG_QUALITY_MIN_SAMPLES),
        )
    }

    var totalSamples = 0
    var cleanSamples = 0
    var ibiTotal = 0
    var inRangeTotal = 0
    var outOfRangeTotal = 0
    var qualityFlagTotal = 0
    var firmwareGoodTotal = 0
    var firmwareFlaggedTotal = 0
    var evaluatedPairs = 0
    var jumpArtifacts = 0
    val qualityCounts = HashMap<Int, Int>()

    data class HourAcc(
        var samples: Int = 0,
        var clean: Int = 0,
        var qTotal: Int = 0,
        var qGood: Int = 0,
        var artifacts: Int = 0,
    )

    val byHour = LinkedHashMap<Pair<LocalDate, Int>, HourAcc>()

    var prevPacketEndIbi: Double? = null
    var prevPacketDs: Long? = null
    var prevPacketUnix: Long? = null

    for (pkt in packets) {
        val json = pkt.ev.json ?: continue
        val ibis = jsonDoubleList(json, "ibi_ms")
        val qualities = jsonIntList(json, "quality")
        val n = maxOf(ibis.size, qualities.size)
        if (n == 0) continue

        val hourAcc = pkt.unixSec?.takeIf(::isValidEpochSec)?.let { u ->
            val zdt = safeInstantOfEpochSecond(u).atZone(zoneId)
            byHour.getOrPut(zdt.toLocalDate() to zdt.hour) { HourAcc() }
        }

        val canBridgePrev = prevPacketEndIbi != null &&
            prevPacketDs != null &&
            (pkt.ev.ds - prevPacketDs) in 1L..PPG_CONTIGUOUS_BURST_DS &&
            (prevPacketUnix == null || pkt.unixSec == null ||
                (pkt.unixSec - prevPacketUnix) in 0L..PPG_CONTIGUOUS_BURST_SEC)

        var prevValidIbiInPacket: Double? = if (canBridgePrev) prevPacketEndIbi else null

        for (k in 0 until n) {
            totalSamples += 1
            hourAcc?.let { it.samples += 1 }

            val ibi = ibis.getOrNull(k)
            val q = qualities.getOrNull(k)

            var fwPass = true
            if (q != null) {
                qualityFlagTotal += 1
                qualityCounts[q] = (qualityCounts[q] ?: 0) + 1
                hourAcc?.let { it.qTotal += 1 }
                if (q == 1) {
                    firmwareGoodTotal += 1
                    hourAcc?.let { it.qGood += 1 }
                } else {
                    firmwareFlaggedTotal += 1
                    fwPass = false
                }
            }

            var rangePass = true
            var jumpFlagged = false
            if (ibi != null) {
                ibiTotal += 1
                if (ibi.isFinite() && ibi in PPG_MIN_IBI_MS..PPG_MAX_IBI_MS) {
                    inRangeTotal += 1
                    val prev = prevValidIbiInPacket
                    if (prev != null) {
                        evaluatedPairs += 1
                        val relJump = abs(ibi - prev) / prev
                        if (relJump > PPG_ECTOPIC_JUMP_FRAC) {
                            jumpArtifacts += 1
                            jumpFlagged = true
                        }
                    }
                    prevValidIbiInPacket = ibi
                } else {
                    outOfRangeTotal += 1
                    rangePass = false
                    // Break adjacent pairing across an out-of-range dropout.
                    prevValidIbiInPacket = null
                }
            } else {
                rangePass = false
                prevValidIbiInPacket = null
            }

            if (fwPass && rangePass && !jumpFlagged) {
                cleanSamples += 1
                hourAcc?.let { it.clean += 1 }
            } else {
                hourAcc?.let { it.artifacts += 1 }
            }
        }

        prevPacketEndIbi = prevValidIbiInPacket
        prevPacketDs = pkt.ev.ds
        prevPacketUnix = pkt.unixSec
    }

    val fwPassPct = if (qualityFlagTotal > 0) firmwareGoodTotal * 100.0 / qualityFlagTotal else null
    val inRangePct = if (ibiTotal > 0) inRangeTotal * 100.0 / ibiTotal else null
    val jumpPct = if (evaluatedPairs > 0) jumpArtifacts * 100.0 / evaluatedPairs else null
    val cleanYield = if (totalSamples > 0) cleanSamples * 100.0 / totalSamples else null
    val overallArtifact = cleanYield?.let { (100.0 - it).coerceIn(0.0, 100.0) }

    val fitGrade = if (cleanYield != null && totalSamples >= PPG_QUALITY_MIN_SAMPLES) {
        when {
            cleanYield >= 85.0 && (jumpPct ?: 0.0) <= 5.0 -> "clean fit"
            cleanYield >= 65.0 -> "moderate noise"
            else -> "noisy signal"
        }
    } else {
        null
    }

    val hourlyBuckets = byHour.entries
        .sortedWith(compareBy<Map.Entry<Pair<LocalDate, Int>, HourAcc>> { it.key.first }.thenBy { it.key.second })
        .takeLast(MAX_PPG_HOURLY_BUCKETS)
        .map { (key, acc) ->
            PpgQualityHourBucket(
                date = key.first.toString(),
                hour = key.second,
                label = "%02d:00".format(key.second),
                sampleCount = acc.samples,
                cleanPct = if (acc.samples > 0) acc.clean * 100.0 / acc.samples else 0.0,
                firmwarePassPct = if (acc.qTotal > 0) acc.qGood * 100.0 / acc.qTotal else null,
                artifactCount = acc.artifacts,
            )
        }

    return PpgSignalQualitySummary(
        packetCount = packets.size,
        totalSamples = totalSamples,
        cleanSampleCount = cleanSamples,
        firmwareFlaggedCount = firmwareFlaggedTotal,
        inRangeCount = inRangeTotal,
        outOfRangeCount = outOfRangeTotal,
        evaluatedPairCount = evaluatedPairs,
        jumpArtifactCount = jumpArtifacts,
        qualityCodeCounts = qualityCounts.toSortedMap(),
        firmwarePassPct = fwPassPct,
        inRangePct = inRangePct,
        jumpArtifactPct = jumpPct,
        cleanYieldPct = cleanYield,
        overallArtifactPct = overallArtifact,
        fitGrade = fitGrade,
        hourlyBuckets = hourlyBuckets,
        state = CardState.gate("PPG beat samples", totalSamples, PPG_QUALITY_MIN_SAMPLES),
    )
}

// ── 6. Feature Sessions & Background Jobs (tag 108) ───────────────────────────────────────────

enum class SessionOutcomeCategory {
    START,
    NORMAL_END,
    INTERRUPTED,
    ERROR,
    OTHER,
}

data class FeatureSessionBucket(
    val featureId: Int,
    val label: String,
    val totalCount: Int,
    val startCount: Int,
    val normalEndCount: Int,
    val interruptedCount: Int,
    val errorCount: Int,
)

data class SessionStatusCount(
    val statusCode: Int?,
    val rawName: String,
    val label: String,
    val category: SessionOutcomeCategory,
    val count: Int,
)

data class LatestFeatureSession(
    val featureId: Int,
    val featureLabel: String,
    val statusLabel: String,
    val category: SessionOutcomeCategory,
    val unixSec: Long?,
    val value: Long?,
)

data class FeatureSessionsSummary(
    val totalEvents: Int,
    val startCount: Int,
    val normalEndCount: Int,
    val interruptedCount: Int,
    val errorCount: Int,
    /** Percentage of ended sessions that closed normally rather than interrupted or errored. */
    val normalCompletionPct: Double?,
    val byFeature: List<FeatureSessionBucket>,
    val byStatus: List<SessionStatusCount>,
    val latest: LatestFeatureSession?,
    val state: CardState,
)

fun friendlyFeatureName(featureId: Int): String = when (featureId) {
    0 -> "Background DFU"
    1 -> "Research Data"
    2 -> "Daytime HR"
    3 -> "Exercise HR"
    4 -> "SpO2 Sensing"
    5 -> "Event Bundling"
    6 -> "Encrypted API"
    7 -> "Tap to Tag"
    8 -> "Resting HR"
    9 -> "App Auth"
    10 -> "BLE Mode"
    11 -> "Real Steps"
    12 -> "Experimental"
    13 -> "CVA PPG"
    else -> "Feature #$featureId"
}

/** Canonical status names from `oura-protocol/src/events.rs` (`session_status_name`). */
fun canonicalSessionStatusName(code: Int?): String = when (code) {
    0 -> "start_by_user"
    1 -> "start_by_system"
    2 -> "end_user_request"
    3 -> "end_normal_period"
    4 -> "end_too_much_movement"
    5 -> "end_low_battery"
    6 -> "end_firmware_update"
    7 -> "end_unexpected_error"
    8 -> "end_ring_charging"
    9 -> "end_resting_hr_detection"
    10 -> "end_no_movement"
    11 -> "end_ring_not_in_finger"
    12 -> "start_by_ring_awhr_feature"
    null -> "unknown"
    else -> "status_$code"
}

fun classifySessionStatus(rawName: String, code: Int?): Pair<String, SessionOutcomeCategory> {
    val norm = rawName.trim().lowercase()
    return when {
        norm == "start_by_user" || code == 0 -> "User start" to SessionOutcomeCategory.START
        norm == "start_by_system" || code == 1 -> "System start" to SessionOutcomeCategory.START
        norm == "start_by_ring_awhr_feature" || code == 12 -> "Auto HR start" to SessionOutcomeCategory.START
        norm == "end_user_request" || code == 2 -> "User stop" to SessionOutcomeCategory.NORMAL_END
        norm == "end_normal_period" || code == 3 -> "Normal end" to SessionOutcomeCategory.NORMAL_END
        norm == "end_resting_hr_detection" || code == 9 -> "RHR complete" to SessionOutcomeCategory.NORMAL_END
        norm == "end_too_much_movement" || code == 4 -> "Motion abort" to SessionOutcomeCategory.INTERRUPTED
        norm == "end_low_battery" || code == 5 -> "Low battery" to SessionOutcomeCategory.INTERRUPTED
        norm == "end_firmware_update" || code == 6 -> "FW update" to SessionOutcomeCategory.INTERRUPTED
        norm == "end_ring_charging" || code == 8 -> "On charger" to SessionOutcomeCategory.INTERRUPTED
        norm == "end_no_movement" || code == 10 -> "No motion end" to SessionOutcomeCategory.INTERRUPTED
        norm == "end_ring_not_in_finger" || code == 11 -> "Off finger" to SessionOutcomeCategory.INTERRUPTED
        norm == "end_unexpected_error" || code == 7 -> "Unexpected error" to SessionOutcomeCategory.ERROR
        norm.startsWith("start") -> norm.replace('_', ' ') to SessionOutcomeCategory.START
        norm.contains("error") -> norm.replace('_', ' ') to SessionOutcomeCategory.ERROR
        norm.startsWith("end") -> norm.replace('_', ' ') to SessionOutcomeCategory.INTERRUPTED
        else -> norm.replace('_', ' ').ifBlank { "Unknown" } to SessionOutcomeCategory.OTHER
    }
}

fun computeFeatureSessions(
    events: List<EventStore.Ev>,
    unixOf: (EventStore.Ev) -> Long?,
): FeatureSessionsSummary {
    val sessionEvents = events
        .filter { it.tag == TAG_FEATURE_SESSION && it.json != null }
        .sortedWith(compareBy<EventStore.Ev> { unixOf(it) ?: it.cu }.thenBy { it.ds })

    if (sessionEvents.isEmpty()) {
        return FeatureSessionsSummary(
            totalEvents = 0,
            startCount = 0,
            normalEndCount = 0,
            interruptedCount = 0,
            errorCount = 0,
            normalCompletionPct = null,
            byFeature = emptyList(),
            byStatus = emptyList(),
            latest = null,
            state = CardState.gate("feature session", 0, 1),
        )
    }

    data class FeatureAcc(
        var total: Int = 0,
        var starts: Int = 0,
        var normalEnds: Int = 0,
        var interrupted: Int = 0,
        var errors: Int = 0,
    )

    data class StatusAcc(
        val code: Int?,
        val rawName: String,
        val label: String,
        val category: SessionOutcomeCategory,
        var count: Int = 0,
    )

    val featureMap = LinkedHashMap<Int, FeatureAcc>()
    val statusMap = LinkedHashMap<String, StatusAcc>()

    var startTotal = 0
    var normalEndTotal = 0
    var interruptedTotal = 0
    var errorTotal = 0
    var latestSession: LatestFeatureSession? = null

    for (ev in sessionEvents) {
        val fid = ev.long("feature_id")?.toInt() ?: continue
        val statusCode = ev.long("session_status")?.toInt()
        val rawStatus = ev.string("status_name")?.takeIf { it.isNotBlank() }
            ?: canonicalSessionStatusName(statusCode)
        val (friendlyStatus, category) = classifySessionStatus(rawStatus, statusCode)

        val fAcc = featureMap.getOrPut(fid) { FeatureAcc() }
        fAcc.total += 1
        when (category) {
            SessionOutcomeCategory.START -> {
                fAcc.starts += 1
                startTotal += 1
            }
            SessionOutcomeCategory.NORMAL_END -> {
                fAcc.normalEnds += 1
                normalEndTotal += 1
            }
            SessionOutcomeCategory.INTERRUPTED -> {
                fAcc.interrupted += 1
                interruptedTotal += 1
            }
            SessionOutcomeCategory.ERROR -> {
                fAcc.errors += 1
                errorTotal += 1
            }
            SessionOutcomeCategory.OTHER -> Unit
        }

        val sAcc = statusMap.getOrPut(rawStatus) {
            StatusAcc(statusCode, rawStatus, friendlyStatus, category, 0)
        }
        sAcc.count += 1

        latestSession = LatestFeatureSession(
            featureId = fid,
            featureLabel = friendlyFeatureName(fid),
            statusLabel = friendlyStatus,
            category = category,
            unixSec = unixOf(ev) ?: ev.cu.takeIf { it > 0L },
            value = ev.long("value"),
        )
    }

    val totalParsed = featureMap.values.sumOf { it.total }
    val totalEnds = normalEndTotal + interruptedTotal + errorTotal
    val completionPct = if (totalEnds > 0) normalEndTotal * 100.0 / totalEnds else null

    val byFeature = featureMap.entries
        .sortedWith(compareByDescending<Map.Entry<Int, FeatureAcc>> { it.value.total }.thenBy { it.key })
        .map { (fid, acc) ->
            FeatureSessionBucket(
                featureId = fid,
                label = friendlyFeatureName(fid),
                totalCount = acc.total,
                startCount = acc.starts,
                normalEndCount = acc.normalEnds,
                interruptedCount = acc.interrupted,
                errorCount = acc.errors,
            )
        }

    val byStatus = statusMap.values
        .sortedWith(compareByDescending<StatusAcc> { it.count }.thenBy { it.rawName })
        .map {
            SessionStatusCount(
                statusCode = it.code,
                rawName = it.rawName,
                label = it.label,
                category = it.category,
                count = it.count,
            )
        }

    return FeatureSessionsSummary(
        totalEvents = totalParsed,
        startCount = startTotal,
        normalEndCount = normalEndTotal,
        interruptedCount = interruptedTotal,
        errorCount = errorTotal,
        normalCompletionPct = completionPct,
        byFeature = byFeature,
        byStatus = byStatus,
        latest = latestSession,
        state = CardState.gate("feature session", totalParsed, 1),
    )
}
