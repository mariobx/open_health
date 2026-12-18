package md.thomas.openoura.cards.ring

import md.thomas.openoura.aggregations.decodeQuickSummary
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.core.isValidEpochSec
import md.thomas.openoura.cards.core.safeInstantOfEpochSecond
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.Summary
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.max

/**
 * Pure JVM system, radio sync, RTC clock, and hardware diagnostic engines for Ring & Data.
 *
 * Implements:
 * 10. BLE Sync History & Cadence (tags 91 & 66 + livePulse.lastSyncUnix)
 * 11. Ring RTC Clock Drift & Anchor Health (tags 133, 66, 65 + RingClock; IEEE 1139)
 * 12. Hardware, Firmware & Self-Test Diagnostics (summary.device + tags 65 & 121)
 */

// ── 10. BLE Sync History & Cadence ────────────────────────────────────────────────────────────

private const val SYNC_CLUSTER_WINDOW_SEC = 300L // 5 min debounce per BLE session
private const val MAX_DISPLAY_SYNC_INTERVALS = 14

data class SyncSession(
    val startUnix: Long,
    val endUnix: Long,
    val bleEvents: Int,
    val timeSyncEvents: Int,
)

data class BleSyncCadenceSummary(
    val bleEventCount: Int,
    val timeSyncCount: Int,
    val sessionCount: Int,
    val lastSyncUnix: Long?,
    val lastSyncLabel: String?,
    val minutesSinceLastSync: Double?,
    val medianIntervalMin: Double?,
    val minIntervalMin: Double?,
    val maxIntervalMin: Double?,
    val recentIntervalsMin: List<Double>,
    val freshnessState: String?, // "fresh" | "recent" | "overdue" | null
    val evidenceCount: Int,
    val state: CardState,
)

private val SYNC_HM_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MMM d HH:mm")

fun computeBleSyncCadence(
    events: List<EventStore.Ev>,
    unixOf: (EventStore.Ev) -> Long?,
    livePulse: Core.LivePulse,
    nowUnix: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
): BleSyncCadenceSummary {
    data class RawSyncStamp(val unixSec: Long, val isBle: Boolean)

    var bleCount = 0
    var timeSyncCount = 0
    val stamps = ArrayList<RawSyncStamp>()

    for (ev in events) {
        when (ev.tag) {
            TAG_BLE_CONNECTION -> {
                bleCount += 1
                val u = unixOf(ev)?.takeIf(::isValidEpochSec) ?: ev.cu.takeIf(::isValidEpochSec)
                if (u != null) stamps.add(RawSyncStamp(u, isBle = true))
            }
            TAG_TIME_SYNC -> {
                timeSyncCount += 1
                val u = ev.long("unix_time")?.takeIf(::isValidEpochSec)
                    ?: unixOf(ev)?.takeIf(::isValidEpochSec)
                    ?: ev.cu.takeIf(::isValidEpochSec)
                if (u != null) stamps.add(RawSyncStamp(u, isBle = false))
            }
        }
    }

    val pulseSync = livePulse.lastSyncUnix?.takeIf(::isValidEpochSec)
    if (pulseSync != null) {
        stamps.add(RawSyncStamp(pulseSync, isBle = false))
    }

    stamps.sortBy { it.unixSec }

    val sessions = ArrayList<SyncSession>()
    for (st in stamps) {
        val last = sessions.lastOrNull()
        if (last != null && st.unixSec - last.endUnix <= SYNC_CLUSTER_WINDOW_SEC) {
            sessions[sessions.lastIndex] = last.copy(
                endUnix = max(last.endUnix, st.unixSec),
                bleEvents = last.bleEvents + if (st.isBle) 1 else 0,
                timeSyncEvents = last.timeSyncEvents + if (!st.isBle) 1 else 0,
            )
        } else {
            sessions.add(
                SyncSession(
                    startUnix = st.unixSec,
                    endUnix = st.unixSec,
                    bleEvents = if (st.isBle) 1 else 0,
                    timeSyncEvents = if (!st.isBle) 1 else 0,
                )
            )
        }
    }

    val intervalsMin = ArrayList<Double>()
    for (i in 1 until sessions.size) {
        val deltaSec = sessions[i].startUnix - sessions[i - 1].startUnix
        if (deltaSec > 0L) intervalsMin.add(deltaSec.toDouble() / 60.0)
    }

    val lastSyncUnix = listOfNotNull(pulseSync, sessions.lastOrNull()?.endUnix).maxOrNull()
    val minSince = if (lastSyncUnix != null && isValidEpochSec(nowUnix)) {
        max(0.0, (nowUnix.toDouble() - lastSyncUnix.toDouble()) / 60.0)
    } else {
        null
    }
    val freshness = minSince?.let { m ->
        when {
            m <= 120.0 -> "fresh"
            m <= 720.0 -> "recent"
            else -> "overdue"
        }
    }

    val evidence = bleCount + timeSyncCount + if (pulseSync != null) 1 else 0
    return BleSyncCadenceSummary(
        bleEventCount = bleCount,
        timeSyncCount = timeSyncCount,
        sessionCount = sessions.size,
        lastSyncUnix = lastSyncUnix,
        lastSyncLabel = lastSyncUnix?.let { safeInstantOfEpochSecond(it).atZone(zoneId).format(SYNC_HM_FMT) },
        minutesSinceLastSync = minSince,
        medianIntervalMin = exactMedianDouble(intervalsMin),
        minIntervalMin = intervalsMin.minOrNull(),
        maxIntervalMin = intervalsMin.maxOrNull(),
        recentIntervalsMin = intervalsMin.takeLast(MAX_DISPLAY_SYNC_INTERVALS),
        freshnessState = freshness,
        evidenceCount = evidence,
        state = CardState.gate("sync event", evidence, 1),
    )
}

// ── 11. Ring RTC Clock Drift & Anchor Health (IEEE 1139) ──────────────────────────────────────

private const val RTC_EPOCH_RESET_SLACK_DS = 6L * 3600L * 10L
private const val RTC_MIN_DRIFT_SPAN_SEC = 60L
private const val RTC_AGREEMENT_BASE_SEC = 30.0 * 60.0
private const val RTC_AGREEMENT_FRACTION = 0.02
private const val LIVE_CAPTURE_MAX_LAG_SEC = 3600L
private const val MAX_DRIFT_INTERVALS_DISPLAY = 16

data class RtcDriftInterval(
    val startUnix: Long,
    val endUnix: Long,
    val wallSec: Long,
    val counterSec: Double,
    val driftSec: Double,
    val driftPpm: Double,
    val driftSecPerDay: Double,
)

data class RtcClockHealthSummary(
    val totalAnchors: Int,
    val rtcBeaconCount: Int,
    val ringTimeSyncCount: Int,
    val phoneFallbackCount: Int,
    val bootMarkerCount: Int,
    val bootEpochCount: Int,
    val consistentIntervalCount: Int,
    val anomalousIntervalCount: Int,
    val medianDriftPpm: Double?,
    val medianDriftSecPerDay: Double?,
    /** Median |RingClock.unixSeconds(ds, cu) - anchor.unix_time| across anchors. */
    val medianClockResidualSec: Double?,
    val maxAbsResidualSec: Double?,
    /** Median (captured_unix - anchor.unix_time) among near-live anchors (<= 1h lag). */
    val medianLiveCaptureOffsetSec: Double?,
    val status: String, // "healthy" | "single anchor" | "elevated drift" | "stall / jump" | "phone fallback" | "no anchors"
    val driftIntervals: List<RtcDriftInterval>,
    val state: CardState,
)

fun computeRtcClockHealth(
    events: List<EventStore.Ev>,
    ringClock: EventStore.RingClock?,
): RtcClockHealthSummary {
    if (events.isEmpty()) {
        return RtcClockHealthSummary(
            totalAnchors = 0,
            rtcBeaconCount = 0,
            ringTimeSyncCount = 0,
            phoneFallbackCount = 0,
            bootMarkerCount = 0,
            bootEpochCount = 0,
            consistentIntervalCount = 0,
            anomalousIntervalCount = 0,
            medianDriftPpm = null,
            medianDriftSecPerDay = null,
            medianClockResidualSec = null,
            maxAbsResidualSec = null,
            medianLiveCaptureOffsetSec = null,
            status = "no anchors",
            driftIntervals = emptyList(),
            state = CardState.gate("clock anchor", 0, 1),
        )
    }

    data class AnchorRecord(
        val epochIdx: Int,
        val ds: Long,
        val unixTime: Long,
        val capturedUnix: Long,
        val tag: Int,
        val isPhone: Boolean,
    )

    // Mirror EventStore.RingClock's monotonic epoch splitting on sync-ordered events.
    var epochCount = 0
    var curMaxDs = Long.MIN_VALUE
    var bootMarkers = 0
    var rtcBeacons = 0
    var ringTimeSyncs = 0
    var phoneFallbacks = 0
    val anchors = ArrayList<AnchorRecord>()

    for (ev in events) {
        if (epochCount == 0 ||
            (curMaxDs > Long.MIN_VALUE + RTC_EPOCH_RESET_SLACK_DS && ev.ds < curMaxDs - RTC_EPOCH_RESET_SLACK_DS)
        ) {
            epochCount += 1
            curMaxDs = ev.ds
        } else if (ev.ds > curMaxDs) {
            curMaxDs = ev.ds
        }

        if (ev.tag == TAG_RING_START) {
            bootMarkers += 1
        } else if (ev.tag == TAG_RTC_BEACON || ev.tag == TAG_TIME_SYNC) {
            val u = ev.long("unix_time")?.takeIf(::isValidEpochSec) ?: continue
            val isPhone = ev.tag == TAG_TIME_SYNC && ev.string("source") == "phone"
            when {
                isPhone -> phoneFallbacks += 1
                ev.tag == TAG_RTC_BEACON -> rtcBeacons += 1
                else -> ringTimeSyncs += 1
            }
            anchors.add(
                AnchorRecord(
                    epochIdx = epochCount - 1,
                    ds = ev.ds,
                    unixTime = u,
                    capturedUnix = ev.cu,
                    tag = ev.tag,
                    isPhone = isPhone,
                )
            )
        }
    }

    val residualsAbs = ArrayList<Double>()
    val liveOffsets = ArrayList<Double>()
    for (a in anchors) {
        if (ringClock != null) {
            val pred = runCatching { ringClock.unixSeconds(a.ds, a.capturedUnix) }.getOrNull()
            if (pred != null && pred.isFinite()) {
                residualsAbs.add(abs(pred - a.unixTime.toDouble()))
            }
        }
        if (isValidEpochSec(a.capturedUnix)) {
            val diff = a.capturedUnix.toDouble() - a.unixTime.toDouble()
            if (abs(diff) <= LIVE_CAPTURE_MAX_LAG_SEC.toDouble()) {
                liveOffsets.add(diff)
            }
        }
    }

    val consistentIntervals = ArrayList<RtcDriftInterval>()
    var anomalousCount = 0

    // Measure drift strictly between consecutive non-phone anchors within the same boot epoch.
    val byEpoch = anchors.filter { !it.isPhone }.groupBy { it.epochIdx }
    for ((_, epochAnchors) in byEpoch) {
        val sorted = epochAnchors.sortedBy { it.ds }
        for (i in 1 until sorted.size) {
            val prev = sorted[i - 1]
            val curr = sorted[i]
            val wallSec = curr.unixTime - prev.unixTime
            val deltaDsD = curr.ds.toDouble() - prev.ds.toDouble()
            if (wallSec < RTC_MIN_DRIFT_SPAN_SEC || deltaDsD <= 0.0 || !deltaDsD.isFinite()) continue

            val counterSec = deltaDsD / 10.0
            val driftSec = counterSec - wallSec.toDouble()
            val tolerance = max(RTC_AGREEMENT_BASE_SEC, counterSec * RTC_AGREEMENT_FRACTION)
            if (abs(driftSec) > tolerance) {
                anomalousCount += 1
            } else {
                val driftFrac = driftSec / wallSec.toDouble()
                val ppm = driftFrac * 1_000_000.0
                val secPerDay = driftFrac * 86_400.0
                if (ppm.isFinite() && secPerDay.isFinite()) {
                    consistentIntervals.add(
                        RtcDriftInterval(
                            startUnix = prev.unixTime,
                            endUnix = curr.unixTime,
                            wallSec = wallSec,
                            counterSec = counterSec,
                            driftSec = driftSec,
                            driftPpm = ppm,
                            driftSecPerDay = secPerDay,
                        )
                    )
                }
            }
        }
    }

    consistentIntervals.sortBy { it.endUnix }
    val medPpm = exactMedianDouble(consistentIntervals.map { it.driftPpm })
    val medSecPerDay = exactMedianDouble(consistentIntervals.map { it.driftSecPerDay })
    val medResidual = exactMedianDouble(residualsAbs)
    val maxResidual = residualsAbs.maxOrNull()
    val medLiveOffset = exactMedianDouble(liveOffsets)

    val ringAnchorTotal = rtcBeacons + ringTimeSyncs
    val status = when {
        anchors.isEmpty() -> "no anchors"
        ringAnchorTotal == 0 -> "phone fallback"
        anomalousCount > 0 -> "stall / jump"
        medPpm != null && abs(medPpm) > 500.0 -> "elevated drift"
        consistentIntervals.isNotEmpty() -> "healthy"
        else -> "single anchor"
    }

    return RtcClockHealthSummary(
        totalAnchors = anchors.size,
        rtcBeaconCount = rtcBeacons,
        ringTimeSyncCount = ringTimeSyncs,
        phoneFallbackCount = phoneFallbacks,
        bootMarkerCount = bootMarkers,
        bootEpochCount = epochCount,
        consistentIntervalCount = consistentIntervals.size,
        anomalousIntervalCount = anomalousCount,
        medianDriftPpm = medPpm,
        medianDriftSecPerDay = medSecPerDay,
        medianClockResidualSec = medResidual,
        maxAbsResidualSec = maxResidual,
        medianLiveCaptureOffsetSec = medLiveOffset,
        status = status,
        driftIntervals = consistentIntervals.takeLast(MAX_DRIFT_INTERVALS_DISPLAY),
        state = CardState.gate("clock anchor", anchors.size, 1),
    )
}

// ── 12. Hardware, Firmware & Self-Test Diagnostics ────────────────────────────────────────────

data class RingBootRecord(
    val unixSec: Long?,
    val reason: Long?,
    val firmwareVersion: String?,
    val bootloaderVersion: String?,
    val apiVersion: String?,
)

data class SelfTestSubtypeRow(
    val subtype: Int,
    val hexLabel: String,
    val count: Int,
    val sharePct: Double,
)

data class HardwareDiagnosticsSummary(
    val serial: String?,
    val firmwareVersion: String?,
    val bootloaderVersion: String?,
    val apiVersion: String?,
    val firmwareHistory: List<String>,
    val bootCount: Int,
    val bootReasonCounts: List<Pair<Long, Int>>,
    val selfTestTotalCount: Int,
    val selfTestSubtypes: List<SelfTestSubtypeRow>,
    val latestSelfTestUnix: Long?,
    val radioScanEvents: Int,
    val evidenceCount: Int,
    val state: CardState,
)

/**
 * Fallback decoder for historical raw `ring_start` (tag 65) rows whose `decoded_json` is null
 * while the 14-byte body is preserved (`EventStore.decodedEvents` explicitly selects them).
 * Layout from `oura-protocol/src/events.rs`: `[u32 LE reason][u8 unk][fw 3B][bl 3B][api 3B]`.
 */
internal fun decodeRawRingStartBody(body: ByteArray?): RingBootRecord? {
    if (body == null || body.size < 14) return null
    val reason = (body[0].toLong() and 0xFFL) or
        ((body[1].toLong() and 0xFFL) shl 8) or
        ((body[2].toLong() and 0xFFL) shl 16) or
        ((body[3].toLong() and 0xFFL) shl 24)
    fun triplet(offset: Int): String =
        "${body[offset].toInt() and 0xFF}.${body[offset + 1].toInt() and 0xFF}.${body[offset + 2].toInt() and 0xFF}"
    return RingBootRecord(
        unixSec = null,
        reason = reason,
        firmwareVersion = triplet(5),
        bootloaderVersion = triplet(8),
        apiVersion = triplet(11),
    )
}

fun computeHardwareDiagnostics(
    summary: Summary,
    quickRaw: String?,
    events: List<EventStore.Ev>,
    unixOf: (EventStore.Ev) -> Long?,
): HardwareDiagnosticsSummary {
    val quick = decodeQuickSummary(quickRaw)

    val bootEvents = events
        .filter { it.tag == TAG_RING_START }
        .sortedWith(compareBy<EventStore.Ev> { unixOf(it) ?: it.cu }.thenBy { it.ds })

    val boots = ArrayList<RingBootRecord>(bootEvents.size)
    val reasonCountsMap = HashMap<Long, Int>()
    val fwHistory = ArrayList<String>()

    for (ev in bootEvents) {
        val u = unixOf(ev) ?: ev.cu.takeIf { it > 0L }
        val rec = if (ev.json != null) {
            RingBootRecord(
                unixSec = u,
                reason = ev.long("reason"),
                firmwareVersion = ev.string("firmware_version")?.takeIf { it.isNotBlank() },
                bootloaderVersion = ev.string("bootloader_version")?.takeIf { it.isNotBlank() },
                apiVersion = ev.string("api_version")?.takeIf { it.isNotBlank() },
            )
        } else {
            decodeRawRingStartBody(ev.body)?.copy(unixSec = u)
                ?: RingBootRecord(u, null, null, null, null)
        }
        boots.add(rec)
        rec.reason?.let { r -> reasonCountsMap[r] = (reasonCountsMap[r] ?: 0) + 1 }
        rec.firmwareVersion?.let { fw ->
            if (fwHistory.lastOrNull() != fw) fwHistory.add(fw)
        }
    }

    val serial = summary.device?.serial?.takeIf { it.isNotBlank() }
        ?: quick?.device?.serial?.takeIf { it.isNotBlank() }
    val latestBoot = boots.lastOrNull()
    val firmware = summary.device?.firmware?.takeIf { it.isNotBlank() }
        ?: quick?.device?.firmware?.takeIf { it.isNotBlank() }
        ?: latestBoot?.firmwareVersion
    val bootloader = boots.lastOrNull { it.bootloaderVersion != null }?.bootloaderVersion
    val apiVersion = boots.lastOrNull { it.apiVersion != null }?.apiVersion

    if (firmware != null && fwHistory.lastOrNull() != firmware) {
        fwHistory.add(firmware)
    }

    var selfTestTotal = 0
    var latestSelfTestUnix: Long? = null
    val subtypeCounts = HashMap<Int, Int>()
    var radioScans = 0

    for (ev in events) {
        when (ev.tag) {
            TAG_SELF_TEST_DATA, TAG_SELF_TEST_EVENT -> {
                selfTestTotal += 1
                val u = unixOf(ev) ?: ev.cu.takeIf { it > 0L }
                if (u != null && (latestSelfTestUnix == null || u > latestSelfTestUnix)) {
                    latestSelfTestUnix = u
                }
                val subtype = ev.long("subtype")?.toInt()
                    ?: ev.body?.firstOrNull()?.let { it.toInt() and 0xFF }
                    ?: -1
                subtypeCounts[subtype] = (subtypeCounts[subtype] ?: 0) + 1
            }
            TAG_SCAN_START, TAG_SCAN_END -> radioScans += 1
        }
    }

    val subtypeRows = subtypeCounts.entries
        .sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key })
        .map { (sub, cnt) ->
            SelfTestSubtypeRow(
                subtype = sub,
                hexLabel = if (sub >= 0) "0x%02X".format(sub) else "raw",
                count = cnt,
                sharePct = if (selfTestTotal > 0) cnt * 100.0 / selfTestTotal else 0.0,
            )
        }

    val reasonRows = reasonCountsMap.entries
        .sortedWith(compareByDescending<Map.Entry<Long, Int>> { it.value }.thenBy { it.key })
        .map { it.key to it.value }

    val deviceMetaPresent = if (serial != null || firmware != null) 1 else 0
    val evidence = deviceMetaPresent + boots.size + selfTestTotal

    return HardwareDiagnosticsSummary(
        serial = serial,
        firmwareVersion = firmware,
        bootloaderVersion = bootloader,
        apiVersion = apiVersion,
        firmwareHistory = fwHistory.distinct(),
        bootCount = boots.size,
        bootReasonCounts = reasonRows,
        selfTestTotalCount = selfTestTotal,
        selfTestSubtypes = subtypeRows,
        latestSelfTestUnix = latestSelfTestUnix,
        radioScanEvents = radioScans,
        evidenceCount = evidence,
        state = CardState.gate("device or boot record", evidence, 1),
    )
}
