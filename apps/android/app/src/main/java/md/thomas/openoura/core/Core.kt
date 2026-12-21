package md.thomas.openoura.core

import android.content.Context
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.SummaryJson
import md.thomas.openoura.store.DB
import uniffi.oura_core.biometricsCatalogJson
import uniffi.oura_core.biometricsRangeJson
import uniffi.oura_core.exportEventsDeltaJson
import uniffi.oura_core.hourlyHrJson
import uniffi.oura_core.hourlyHrJsonTz
import uniffi.oura_core.mergeEventsDeltaJson
import uniffi.oura_core.quickSummaryJson
import uniffi.oura_core.summaryJsonTz
import java.time.LocalDate
import java.util.TimeZone
import kotlin.math.roundToLong

/**
 * The shared Rust brain, as seen from Android. `summary_json` is the SAME
 * `oura_summary::build_summary()` the web dashboard and the iOS app render — see
 * docs/clients.md. Port of apps/ios/OuraApp/Core.swift.
 */
object Core {

    /** Live telemetry snapshot parsed from `quickSummaryJson` + `hourlyHrJson`. */
    data class LivePulse(
        val totalEvents: Long = 0L,
        val lastSyncUnix: Long? = null,
        val latestBpm: Double? = null,
        val latestHrUnix: Long? = null,
        val beatsToday: Int = 0,
    )

    /**
     * Fast, model-free summary (vitals, activity ridges, device) straight from the
     * shared-core JSON — safe to compute on a background dispatcher and show at once.
     */
    fun base(context: Context): Summary {
        val path = DB.readPath(context) // synced DB if present, else the seed
        val json = try {
            summaryJsonTz(path, tzIana())
        } catch (e: Throwable) {
            return Summary(error = "core call failed: ${e.message ?: e.toString()}")
        }
        return decode(json)
    }

    /** `{serials, device, event_counts, decoded_events}` — used by the diagnostics panel. */
    fun quick(context: Context): String = try {
        quickSummaryJson(DB.readPath(context))
    } catch (e: Throwable) {
        """{"error":"${e.message ?: e.toString()}"}"""
    }

    /** DST-aware heart-rate bins (`minutes` must divide 60; `days == 0u` = all history). */
    fun hourlyHr(context: Context, days: UInt = 14u, minutes: UInt = 60u): String = try {
        hourlyHrJsonTz(DB.readPath(context), tzIana(), minutes, days)
    } catch (_: Throwable) {
        try {
            hourlyHrJson(DB.readPath(context), tzOffsetHours(), days)
        } catch (_: Throwable) {
            """{"bins":[]}"""
        }
    }

    /** Multi-resolution lossless biometric series query over `[startUnix, endUnix]`. */
    fun biometricsRange(
        context: Context,
        startUnix: Long = 0L,
        endUnix: Long = 0L,
        metricsCsv: String,
        resolution: String = "auto",
        maxPoints: UInt = 1200u,
    ): String = try {
        biometricsRangeJson(
            DB.readPath(context),
            tzIana(),
            startUnix,
            endUnix,
            metricsCsv,
            resolution,
            maxPoints,
        )
    } catch (e: Throwable) {
        """{"error":"${e.message?.replace("\"", "\\\"") ?: e.javaClass.simpleName}"}"""
    }

    /** Catalog of raw event counts, native cadences, and earliest/latest timestamps. */
    fun biometricsCatalog(context: Context): String = try {
        biometricsCatalogJson(DB.readPath(context), tzIana())
    } catch (e: Throwable) {
        """{"error":"${e.message?.replace("\"", "\\\"") ?: e.javaClass.simpleName}"}"""
    }

    /** Export an incremental delta batch of raw events after `(afterCapturedUnix, afterId)`. */
    fun exportEventsDelta(
        dbPath: String,
        afterCapturedUnix: Long,
        afterId: Long,
        limit: UInt = 1500u,
    ): String = exportEventsDeltaJson(dbPath, afterCapturedUnix, afterId, limit)

    /** Merge an incremental delta batch into `dbPath` with `INSERT OR IGNORE`. */
    fun mergeEventsDelta(dbPath: String, payloadJson: String): String =
        mergeEventsDeltaJson(dbPath, payloadJson)

    /** Device IANA time-zone identifier (e.g. `America/New_York`) for per-timestamp DST offsets. */
    fun tzIana(): String = TimeZone.getDefault().id?.takeIf { it.isNotBlank() } ?: "UTC"

    /** Pure parser extracting live telemetry counters from `quickSummaryJson` and `hourlyHrJson`. */
    fun parseLivePulse(quickJson: String?, hourlyHrJson: String?): LivePulse =
        parseLivePulse(quickJson, hourlyHrJson, LocalDate.now().toString())

    internal fun parseLivePulse(
        quickJson: String?,
        hourlyHrJson: String?,
        todayYmd: String,
    ): LivePulse {
        var totalEvents = 0L
        var lastSyncUnix: Long? = null
        var latestBpm: Double? = null
        var latestHrUnix: Long? = null
        var beatsToday = 0

        if (!quickJson.isNullOrBlank()) {
            try {
                val qObj = SummaryJson.parseToJsonElement(quickJson) as? JsonObject
                if (qObj != null) {
                    val countsArr = qObj["event_counts"] as? JsonArray
                    val summed = countsArr?.sumOf { el ->
                        (el as? JsonObject)?.get("count").asLongOrNull() ?: 0L
                    }
                    totalEvents = if (summed != null && summed > 0L) {
                        summed
                    } else {
                        qObj["total_events"].asLongOrNull() ?: summed ?: 0L
                    }
                    lastSyncUnix = (qObj["device"] as? JsonObject)
                        ?.get("last_sync_unix")
                        .asLongOrNull()
                        ?.takeIf { it > 0L }
                }
            } catch (_: Throwable) {
                // Malformed quick JSON leaves event counters at defaults.
            }
        }

        if (!hourlyHrJson.isNullOrBlank()) {
            try {
                val hObj = SummaryJson.parseToJsonElement(hourlyHrJson) as? JsonObject
                if (hObj != null) {
                    val latest = hObj["latest"] as? JsonObject
                    latestBpm = latest?.get("bpm").asDoubleOrNull()
                    latestHrUnix = latest?.get("unix").asLongOrNull()?.takeIf { it > 0L }

                    // `hourly_hr_json` emits rows under `"hours"`; `hr_bins` and fallbacks use `"bins"`.
                    val rows = (hObj["hours"] as? JsonArray) ?: (hObj["bins"] as? JsonArray)
                    if (rows != null) {
                        var sumBeats = 0L
                        for (el in rows) {
                            val row = el as? JsonObject ?: continue
                            if (row["ymd"].asStringOrNull() == todayYmd) {
                                val beats = row["beats"].asLongOrNull()
                                    ?: row["count"].asLongOrNull()
                                    ?: 0L
                                if (beats > 0L) sumBeats += beats
                            }
                        }
                        beatsToday = sumBeats.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                    }
                }
            } catch (_: Throwable) {
                // Malformed hourly HR JSON leaves HR telemetry at defaults.
            }
        }

        return LivePulse(
            totalEvents = totalEvents,
            lastSyncUnix = lastSyncUnix,
            latestBpm = latestBpm,
            latestHrUnix = latestHrUnix,
            beatsToday = beatsToday,
        )
    }

    /**
     * The phone's actual UTC offset, so night labels / sleep windows / digest timing
     * match the wearer's local clock — not a hardcoded constant. The whole stack (web
     * --tz-offset, the Python model runners, this FFI) takes whole hours, so round to
     * the nearest hour (the best representable value for sub-hour zones like IST +5:30).
     */
    fun tzOffsetHours(): Long {
        val secs = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000.0
        return (secs / 3600.0).roundToLong()
    }

    internal fun decode(json: String): Summary = try {
        SummaryJson.decodeFromString(Summary.serializer(), json)
    } catch (e: Exception) {
        Summary(error = "decode failed: ${e.message ?: e.toString()}")
    }

    private fun JsonElement?.asLongOrNull(): Long? {
        val p = this as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        return p.longOrNull ?: p.doubleOrNull?.takeIf { it.isFinite() }?.roundToLong()
    }

    private fun JsonElement?.asDoubleOrNull(): Double? {
        val p = this as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        return p.doubleOrNull?.takeIf { it.isFinite() }
    }

    private fun JsonElement?.asStringOrNull(): String? {
        val p = this as? JsonPrimitive ?: return null
        if (p is JsonNull) return null
        return p.contentOrNull
    }
}
