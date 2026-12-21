package md.thomas.openoura.aggregations

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.SummaryJson
import md.thomas.openoura.data.Units
import md.thomas.openoura.trends.exactMedian
import md.thomas.openoura.trends.linearQuantile
import md.thomas.openoura.trends.parseStoredLocalDay
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure JVM/Kotlin aggregation & cross-metric analytics engine for the Aggregations tab.
 *
 * ZERO Android UI imports — deterministic, evidence-bounded, and fast under plain JVM JUnit tests.
 * Every display conversion uses US Imperial units via [Units] (`°F`, `mi`, `cal`), never fabricates
 * zeros for missing/null observations, and exposes explicit sample counts (`n`) everywhere.
 */

// ── 1. Wire Decoders (hourly_hr_json & quick_summary_json) ───────────────────────────────────

@Serializable
data class HourlyHrBin(
    val ymd: String = "",
    val hour: Int = 0,
    val minute: Int = 0,
    val unix: Long = 0L,
    val count: Int = 0,
    val beats: Int = 0,
    val min: Double? = null,
    val low: Double? = null,
    val median: Double? = null,
    val high: Double? = null,
    val max: Double? = null,
)

@Serializable
data class HourlyHrLatest(
    val bpm: Double? = null,
    val unix: Long? = null,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class HourlyHrPayload(
    @JsonNames("hours")
    val bins: List<HourlyHrBin> = emptyList(),
    val latest: HourlyHrLatest? = null,
    val minutes: Int = 60,
    @SerialName("tz_offset") val tzOffset: Double = 0.0,
)

@Serializable
data class EventKindCount(
    val kind: String = "",
    val count: Long = 0L,
)

@Serializable
data class QuickDeviceInfo(
    val serial: String? = null,
    val firmware: String? = null,
    @SerialName("last_sync_unix") val lastSyncUnix: Long? = null,
    @SerialName("next_cursor") val nextCursor: Long? = null,
)

@Serializable
data class QuickSummaryPayload(
    val device: QuickDeviceInfo? = null,
    @SerialName("event_counts") val eventCounts: List<EventKindCount> = emptyList(),
    @SerialName("decoded_events") val decodedEvents: Long? = null,
    val error: String? = null,
)

/**
 * Safely decodes `hourly_hr_json` / `hr_bins` JSON (supporting both `"bins"` and Rust's `"hours"`
 * array key). Returns `null` on null/blank, malformed JSON, non-object JSON, or error-only payloads.
 */
fun decodeHourlyHr(raw: String?): HourlyHrPayload? {
    if (raw.isNullOrBlank()) return null
    return try {
        val elem = SummaryJson.parseToJsonElement(raw)
        val obj = elem as? JsonObject ?: return null
        val err = (obj["error"] as? JsonPrimitive)?.contentOrNull
        if (!err.isNullOrBlank() && "bins" !in obj && "hours" !in obj) return null
        SummaryJson.decodeFromJsonElement(HourlyHrPayload.serializer(), obj)
    } catch (_: Exception) {
        null
    }
}

/**
 * Safely decodes `quick_summary_json`. Returns `null` on null/blank, malformed JSON, or non-object
 * JSON. Payloads carrying an explicit `"error"` string decode into [QuickSummaryPayload.error].
 */
fun decodeQuickSummary(raw: String?): QuickSummaryPayload? {
    if (raw.isNullOrBlank()) return null
    return try {
        val elem = SummaryJson.parseToJsonElement(raw)
        val obj = elem as? JsonObject ?: return null
        SummaryJson.decodeFromJsonElement(QuickSummaryPayload.serializer(), obj)
    } catch (_: Exception) {
        null
    }
}

// ── 2. Sensor Stream Breakdown (Day-1 Live Telemetry) ────────────────────────────────────────

data class SensorStreamRow(
    val kind: String,
    val label: String,
    val count: Long,
    val sharePct: Double,
)

data class SensorStreamBreakdown(
    val totalEvents: Long,
    val decodedEvents: Long?,
    val nextCursor: Long?,
    val lastSyncUnix: Long?,
    val streams: List<SensorStreamRow>,
    val deviceSerial: String? = null,
    val deviceFirmware: String? = null,
)

/** Maps raw Oura ring event tag names into concise human-friendly stream labels. */
fun humanEventKindLabel(kind: String): String {
    val trimmed = kind.trim()
    if (trimmed.isEmpty()) return "Unknown"
    return when (trimmed) {
        "green_ibi_quality_event" -> "Daytime Heart Beats"
        "ibi_and_amplitude_event" -> "Overnight Heart Beats"
        "hrv_event" -> "HRV & Pulse Averages"
        "spo2_event", "spo2_r_pi_event" -> "Blood Oxygen (SpO₂)"
        "temp_event", "sleep_temp_event", "temp_period" -> "Skin Temperature"
        "motion_event", "motion_period", "sleep_acm_period" -> "Motion & Posture"
        "activity_info_event" -> "Activity & MET"
        "real_step_event_feature_1", "real_step_event_feature_2", "step_event" -> "Steps"
        "sleep_period_info", "sleep_period_info_2" -> "Sleep Periods"
        "sleep_summary_1", "sleep_summary_2", "sleep_summary_3", "sleep_summary_4" -> "Sleep Summary"
        "bedtime_period" -> "Bedtime Window"
        "ehr_trace_event", "ehr_acm_intensity_event" -> "Exercise HR"
        "cva_raw_ppg_data" -> "Cardio PPG (CVA)"
        "daytime_hr_event" -> "Daytime HR"
        "ring_start_ind", "time_sync_ind" -> "Ring Sync & Clock"
        "battery_level_event" -> "Battery Telemetry"
        "wear_event", "on_charger_event" -> "Wear & Charger"
        "debug_event" -> "Diagnostics"
        else -> trimmed
            .removeSuffix("_event")
            .split('_')
            .filter { it.isNotBlank() }
            .joinToString(" ") { word ->
                word.replaceFirstChar { ch -> ch.uppercaseChar() }
            }
            .ifBlank { trimmed }
    }
}

/**
 * Aggregates raw ring sensor event counts into descending-sorted shares for the Live showcase.
 */
fun buildSensorStreamBreakdown(quick: QuickSummaryPayload?): SensorStreamBreakdown {
    if (quick == null) {
        return SensorStreamBreakdown(
            totalEvents = 0L,
            decodedEvents = null,
            nextCursor = null,
            lastSyncUnix = null,
            streams = emptyList(),
        )
    }

    val merged = LinkedHashMap<String, Long>()
    for (entry in quick.eventCounts) {
        if (entry.kind.isBlank() || entry.count <= 0L) continue
        merged[entry.kind] = (merged[entry.kind] ?: 0L) + entry.count
    }

    val total = merged.values.sum()
    val rows = merged.entries
        .sortedWith(compareByDescending<Map.Entry<String, Long>> { it.value }.thenBy { it.key })
        .map { (kind, count) ->
            val share = if (total > 0L) count.toDouble() * 100.0 / total.toDouble() else 0.0
            SensorStreamRow(
                kind = kind,
                label = humanEventKindLabel(kind),
                count = count,
                sharePct = share,
            )
        }

    return SensorStreamBreakdown(
        totalEvents = total,
        decodedEvents = quick.decodedEvents?.takeIf { it >= 0L },
        nextCursor = quick.device?.nextCursor,
        lastSyncUnix = quick.device?.lastSyncUnix?.takeIf { it > 0L },
        streams = rows,
        deviceSerial = quick.device?.serial?.takeIf { it.isNotBlank() },
        deviceFirmware = quick.device?.firmware?.takeIf { it.isNotBlank() },
    )
}

// ── 3. Hourly Heart-Rate & 24h Circadian HR Showcase ─────────────────────────────────────────

data class CircadianHrBucket(
    val hour: Int, // 0..23
    val medianBpm: Double?,
    val minBpm: Double?,
    val maxBpm: Double?,
    val totalBeats: Int,
    val observedDays: Int,
)

data class HourlyHrShowcase(
    val latestBpm: Double?,
    val latestUnix: Long?,
    val recentBins: List<HourlyHrBin>,
    val circadianHours: List<CircadianHrBucket>,
    val overallMin: Double?,
    val overallMedian: Double?,
    val overallMax: Double?,
    val totalBeats: Int,
    val peakHour: Int?,
    val lowestHour: Int?,
    val observedBinCount: Int = 0,
    val observedDayCount: Int = 0,
)

private fun isPositiveFinite(v: Double?): Boolean = v != null && v.isFinite() && v > 0.0

private fun binRepresentativeCenter(bin: HourlyHrBin): Double? {
    if (isPositiveFinite(bin.median)) return bin.median
    val lo = bin.min?.takeIf(::isPositiveFinite) ?: bin.low?.takeIf(::isPositiveFinite)
    val hi = bin.max?.takeIf(::isPositiveFinite) ?: bin.high?.takeIf(::isPositiveFinite)
    return when {
        lo != null && hi != null -> (lo + hi) / 2.0
        lo != null -> lo
        hi != null -> hi
        else -> null
    }
}

private fun binMinBpm(bin: HourlyHrBin): Double? =
    listOfNotNull(bin.min, bin.low, bin.median).firstOrNull(::isPositiveFinite)

private fun binMaxBpm(bin: HourlyHrBin): Double? =
    listOfNotNull(bin.max, bin.high, bin.median).firstOrNull(::isPositiveFinite)

/**
 * Builds the Day-1 and multi-day Hourly HR & 24-hour circadian HR showcase from `hourly_hr_json`.
 */
fun buildHourlyHrShowcase(hourly: HourlyHrPayload?): HourlyHrShowcase {
    val emptyCircadian = (0..23).map { h ->
        CircadianHrBucket(
            hour = h,
            medianBpm = null,
            minBpm = null,
            maxBpm = null,
            totalBeats = 0,
            observedDays = 0,
        )
    }
    if (hourly == null) {
        return HourlyHrShowcase(
            latestBpm = null,
            latestUnix = null,
            recentBins = emptyList(),
            circadianHours = emptyCircadian,
            overallMin = null,
            overallMedian = null,
            overallMax = null,
            totalBeats = 0,
            peakHour = null,
            lowestHour = null,
            observedBinCount = 0,
            observedDayCount = 0,
        )
    }

    val valid = hourly.bins.filter { bin ->
        bin.hour in 0..23 && binRepresentativeCenter(bin) != null
    }

    val allHaveUnix = valid.isNotEmpty() && valid.all { it.unix > 0L }
    val chronological = if (allHaveUnix) {
        valid.sortedBy { it.unix }
    } else {
        valid.sortedWith(
            compareBy<HourlyHrBin>({ it.ymd }, { it.hour }, { it.minute }, { it.unix })
        )
    }

    val recentBins = chronological.takeLast(24)

    val byHour = chronological.groupBy { it.hour }
    val circadian = (0..23).map { h ->
        val binsForHour = byHour[h].orEmpty()
        if (binsForHour.isEmpty()) {
            CircadianHrBucket(
                hour = h,
                medianBpm = null,
                minBpm = null,
                maxBpm = null,
                totalBeats = 0,
                observedDays = 0,
            )
        } else {
            val centers = binsForHour.mapNotNull(::binRepresentativeCenter)
            val mins = binsForHour.mapNotNull(::binMinBpm)
            val maxs = binsForHour.mapNotNull(::binMaxBpm)
            val beats = binsForHour.sumOf { it.beats.coerceAtLeast(0) }
            val distinctDays = binsForHour.mapNotNull { it.ymd.takeIf(String::isNotBlank) }.distinct()
            val obsDays = if (distinctDays.isNotEmpty()) distinctDays.size else binsForHour.size
            CircadianHrBucket(
                hour = h,
                medianBpm = exactMedian(centers),
                minBpm = mins.minOrNull(),
                maxBpm = maxs.maxOrNull(),
                totalBeats = beats,
                observedDays = obsDays,
            )
        }
    }

    val allCenters = chronological.mapNotNull(::binRepresentativeCenter)
    val allMins = chronological.mapNotNull(::binMinBpm)
    val allMaxs = chronological.mapNotNull(::binMaxBpm)
    val totalBeats = chronological.sumOf { it.beats.coerceAtLeast(0) }

    val populatedCircadian = circadian.filter { it.medianBpm != null }
    val peakHour = populatedCircadian.maxByOrNull { it.medianBpm!! }?.hour
    val lowestHour = populatedCircadian.minByOrNull { it.medianBpm!! }?.hour

    val distinctDaysAll = chronological.mapNotNull { it.ymd.takeIf(String::isNotBlank) }.distinct()
    val observedDayCount = when {
        distinctDaysAll.isNotEmpty() -> distinctDaysAll.size
        chronological.isNotEmpty() -> 1
        else -> 0
    }

    return HourlyHrShowcase(
        latestBpm = hourly.latest?.bpm?.takeIf(::isPositiveFinite),
        latestUnix = hourly.latest?.unix?.takeIf { it > 0L },
        recentBins = recentBins,
        circadianHours = circadian,
        overallMin = allMins.minOrNull(),
        overallMedian = exactMedian(allCenters),
        overallMax = allMaxs.maxOrNull(),
        totalBeats = totalBeats,
        peakHour = peakHour,
        lowestHour = lowestHour,
        observedBinCount = chronological.size,
        observedDayCount = observedDayCount,
    )
}

// ── 4. Circadian Activity & Intensity Zones Showcase ─────────────────────────────────────────

data class CircadianMetBucket(
    val hour: Int, // 0..23
    val medianMet: Double?,
    val p25Met: Double?,
    val p75Met: Double?,
    val sampleDays: Int,
)

data class DailyIntensityMix(
    val day: String,
    val sedentaryMin: Double, // < 1.5 MET
    val lightMin: Double,     // 1.5..<3.0 MET
    val activeMin: Double,    // >= 3.0 MET
)

data class CircadianActivityShowcase(
    val circadianHours: List<CircadianMetBucket>,
    val dailyIntensity: List<DailyIntensityMix>,
    val rolling7dSteps: Double,
    val rolling7dMiles: Double,
    val rolling7dActiveCal: Double,
    val rolling7dDays: Int,
    val peakActiveHour: Int?,
    val profileDayCount: Int = 0,
    val rolling7dStepDays: Int = 0,
    val rolling7dDistanceDays: Int = 0,
    val rolling7dVerifiedSteps: Double? = null,
    val rolling7dVerifiedMiles: Double? = null,
)

/**
 * Aggregates all calendar-day `activityProfile` curves (96 × 15-min MET buckets) into a 24-hour
 * circadian MET distribution, per-day intensity zone mixes (latest 14 days), and rolling 7-day
 * US Imperial activity totals.
 */
fun buildCircadianActivity(summary: Summary): CircadianActivityShowcase {
    val perHourDayMeans = Array(24) { ArrayList<Double>() }
    val validProfiles = ArrayList<Pair<LocalDate, List<Double>>>()

    for ((rawDay, profile) in summary.activityProfile) {
        val date = parseStoredLocalDay(rawDay) ?: continue
        if (profile.isEmpty()) continue
        validProfiles.add(date to profile)

        val n = profile.size
        val dayHourSums = DoubleArray(24)
        val dayHourCounts = IntArray(24)
        for (i in 0 until n) {
            val met = profile[i]
            if (!met.isFinite() || met < 0.0) continue
            val hour = ((i * 24) / n).coerceIn(0, 23)
            dayHourSums[hour] += met
            dayHourCounts[hour] += 1
        }
        for (h in 0..23) {
            if (dayHourCounts[h] > 0) {
                perHourDayMeans[h].add(dayHourSums[h] / dayHourCounts[h].toDouble())
            }
        }
    }

    val circadianHours = (0..23).map { h ->
        val vals = perHourDayMeans[h].sorted()
        if (vals.isEmpty()) {
            CircadianMetBucket(
                hour = h,
                medianMet = null,
                p25Met = null,
                p75Met = null,
                sampleDays = 0,
            )
        } else {
            CircadianMetBucket(
                hour = h,
                medianMet = exactMedian(vals),
                p25Met = linearQuantile(vals, 0.25),
                p75Met = linearQuantile(vals, 0.75),
                sampleDays = vals.size,
            )
        }
    }

    validProfiles.sortBy { it.first }
    val dailyIntensity = validProfiles.takeLast(14).map { (date, profile) ->
        val bucketMin = 1440.0 / profile.size.toDouble()
        var sed = 0.0
        var light = 0.0
        var active = 0.0
        for (met in profile) {
            if (!met.isFinite() || met < 0.0) continue
            when {
                met >= 3.0 -> active += bucketMin
                met >= 1.5 -> light += bucketMin
                else -> sed += bucketMin
            }
        }
        DailyIntensityMix(
            day = date.toString(),
            sedentaryMin = sed,
            lightMin = light,
            activeMin = active,
        )
    }

    // Rolling 7-day calendar window anchored on the latest valid activity_daily date.
    val validDaily = summary.activityDaily.entries
        .mapNotNull { (k, v) ->
            val d = parseStoredLocalDay(k) ?: return@mapNotNull null
            val hasAny = (v.steps?.let { it.isFinite() && it >= 0.0 } == true) ||
                (v.distanceM?.let { it.isFinite() && it >= 0.0 } == true) ||
                (v.activeKcal?.let { it.isFinite() && it >= 0.0 } == true)
            if (hasAny) d to v else null
        }
        .sortedBy { it.first }

    val anchorDay = validDaily.lastOrNull()?.first
    val rollingSlice = if (anchorDay != null) {
        val cutoff = anchorDay.minusDays(6)
        validDaily.filter { !it.first.isBefore(cutoff) && !it.first.isAfter(anchorDay) }
    } else {
        emptyList()
    }

    val stepSamples = rollingSlice.mapNotNull { (_, stat) ->
        stat.steps?.takeIf { it.isFinite() && it >= 0.0 }
    }
    val distanceSamples = rollingSlice.mapNotNull { (_, stat) ->
        stat.distanceM?.takeIf { it.isFinite() && it >= 0.0 }
    }
    val rollingSteps = stepSamples.sum()
    val rollingMeters = distanceSamples.sum()
    val rollingActiveCal = rollingSlice.sumOf { (_, stat) ->
        stat.activeKcal?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    }

    val peakActiveHour = circadianHours
        .filter { it.medianMet != null && it.sampleDays > 0 }
        .maxByOrNull { it.medianMet!! }
        ?.hour

    return CircadianActivityShowcase(
        circadianHours = circadianHours,
        dailyIntensity = dailyIntensity,
        rolling7dSteps = rollingSteps,
        rolling7dMiles = Units.mToMiles(rollingMeters),
        rolling7dActiveCal = rollingActiveCal,
        rolling7dDays = rollingSlice.size,
        peakActiveHour = peakActiveHour,
        profileDayCount = validProfiles.size,
        rolling7dStepDays = stepSamples.size,
        rolling7dDistanceDays = distanceSamples.size,
        rolling7dVerifiedSteps = if (stepSamples.isNotEmpty()) rollingSteps else null,
        rolling7dVerifiedMiles = if (distanceSamples.isNotEmpty()) Units.mToMiles(rollingMeters) else null,
    )
}

// ── 5. Day-of-Week Rhythm Showcase (Mon–Sun) ─────────────────────────────────────────────────

data class WeekdayBucket(
    val dayOfWeek: DayOfWeek,
    val shortLabel: String,
    val initial: String,
    val avgSteps: Double?,
    val stepsCount: Int,
    val avgActiveCal: Double?,
    val activeCalCount: Int,
    val avgDistanceMi: Double?,
    val distanceCount: Int,
    val avgInBedH: Double?,
    val inBedCount: Int,
    val avgHrvMs: Double?,
    val hrvCount: Int,
    val avgRhrBpm: Double?,
    val rhrCount: Int,
)

data class DayOfWeekShowcase(
    val buckets: List<WeekdayBucket>,
    val weekdayAvgSteps: Double?,
    val weekendAvgSteps: Double?,
    val weekdayAvgSleepH: Double?,
    val weekendAvgSleepH: Double?,
    val weekdayAvgHrv: Double?,
    val weekendAvgHrv: Double?,
)

private fun primaryNightsByWakeDay(summary: Summary): TreeMap<LocalDate, NightRow> {
    val best = TreeMap<LocalDate, NightRow>()
    for (night in summary.nights) {
        val wakeStr = summary.wakeYmd(night) ?: night.ymd ?: continue
        val wakeDate = parseStoredLocalDay(wakeStr) ?: continue
        val prev = best[wakeDate]
        val curDur = night.inBedH?.takeIf { it.isFinite() && it >= 0.0 } ?: -1.0
        val prevDur = prev?.inBedH?.takeIf { it.isFinite() && it >= 0.0 } ?: -1.0
        if (prev == null || curDur > prevDur) {
            best[wakeDate] = night
        }
    }
    return best
}

private fun observedMean(values: List<Double>): Double? =
    if (values.isEmpty()) null else values.sum() / values.size.toDouble()

private fun shortWeekdayLabel(dow: DayOfWeek): String = when (dow) {
    DayOfWeek.MONDAY -> "Mon"
    DayOfWeek.TUESDAY -> "Tue"
    DayOfWeek.WEDNESDAY -> "Wed"
    DayOfWeek.THURSDAY -> "Thu"
    DayOfWeek.FRIDAY -> "Fri"
    DayOfWeek.SATURDAY -> "Sat"
    DayOfWeek.SUNDAY -> "Sun"
}

private fun weekdayInitial(dow: DayOfWeek): String = when (dow) {
    DayOfWeek.MONDAY -> "M"
    DayOfWeek.TUESDAY -> "T"
    DayOfWeek.WEDNESDAY -> "W"
    DayOfWeek.THURSDAY -> "T"
    DayOfWeek.FRIDAY -> "F"
    DayOfWeek.SATURDAY -> "S"
    DayOfWeek.SUNDAY -> "S"
}

/**
 * Aggregates activity and primary-night sleep/autonomic metrics by calendar day of week
 * (`MONDAY..SUNDAY`), dividing strictly by observed-day counts (never imputing missing days as 0).
 */
fun buildDayOfWeekRhythm(summary: Summary): DayOfWeekShowcase {
    val stepsByDow = DayOfWeek.entries.associateWith { ArrayList<Double>() }
    val calByDow = DayOfWeek.entries.associateWith { ArrayList<Double>() }
    val distMiByDow = DayOfWeek.entries.associateWith { ArrayList<Double>() }
    val sleepByDow = DayOfWeek.entries.associateWith { ArrayList<Double>() }
    val hrvByDow = DayOfWeek.entries.associateWith { ArrayList<Double>() }
    val rhrByDow = DayOfWeek.entries.associateWith { ArrayList<Double>() }

    for ((rawDay, stat) in summary.activityDaily) {
        val date = parseStoredLocalDay(rawDay) ?: continue
        val dow = date.dayOfWeek
        stat.steps?.takeIf { it.isFinite() && it >= 0.0 }?.let { stepsByDow.getValue(dow).add(it) }
        stat.activeKcal?.takeIf { it.isFinite() && it >= 0.0 }?.let { calByDow.getValue(dow).add(it) }
        stat.distanceM?.takeIf { it.isFinite() && it >= 0.0 }?.let {
            distMiByDow.getValue(dow).add(Units.mToMiles(it))
        }
    }

    val primaryNights = primaryNightsByWakeDay(summary)
    for ((wakeDate, night) in primaryNights) {
        val dow = wakeDate.dayOfWeek
        night.inBedH?.takeIf(::isPositiveFinite)?.let { sleepByDow.getValue(dow).add(it) }
        night.hrvMs?.takeIf(::isPositiveFinite)?.let { hrvByDow.getValue(dow).add(it) }
        night.rhr?.takeIf(::isPositiveFinite)?.let { rhrByDow.getValue(dow).add(it) }
    }

    val orderedDays = listOf(
        DayOfWeek.MONDAY,
        DayOfWeek.TUESDAY,
        DayOfWeek.WEDNESDAY,
        DayOfWeek.THURSDAY,
        DayOfWeek.FRIDAY,
        DayOfWeek.SATURDAY,
        DayOfWeek.SUNDAY,
    )

    val buckets = orderedDays.map { dow ->
        val steps = stepsByDow.getValue(dow)
        val cals = calByDow.getValue(dow)
        val dists = distMiByDow.getValue(dow)
        val sleeps = sleepByDow.getValue(dow)
        val hrvs = hrvByDow.getValue(dow)
        val rhrs = rhrByDow.getValue(dow)
        WeekdayBucket(
            dayOfWeek = dow,
            shortLabel = shortWeekdayLabel(dow),
            initial = weekdayInitial(dow),
            avgSteps = observedMean(steps),
            stepsCount = steps.size,
            avgActiveCal = observedMean(cals),
            activeCalCount = cals.size,
            avgDistanceMi = observedMean(dists),
            distanceCount = dists.size,
            avgInBedH = observedMean(sleeps),
            inBedCount = sleeps.size,
            avgHrvMs = observedMean(hrvs),
            hrvCount = hrvs.size,
            avgRhrBpm = observedMean(rhrs),
            rhrCount = rhrs.size,
        )
    }

    val weekdays = listOf(
        DayOfWeek.MONDAY,
        DayOfWeek.TUESDAY,
        DayOfWeek.WEDNESDAY,
        DayOfWeek.THURSDAY,
        DayOfWeek.FRIDAY,
    )
    val weekends = listOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)

    return DayOfWeekShowcase(
        buckets = buckets,
        weekdayAvgSteps = observedMean(weekdays.flatMap { stepsByDow.getValue(it) }),
        weekendAvgSteps = observedMean(weekends.flatMap { stepsByDow.getValue(it) }),
        weekdayAvgSleepH = observedMean(weekdays.flatMap { sleepByDow.getValue(it) }),
        weekendAvgSleepH = observedMean(weekends.flatMap { sleepByDow.getValue(it) }),
        weekdayAvgHrv = observedMean(weekdays.flatMap { hrvByDow.getValue(it) }),
        weekendAvgHrv = observedMean(weekends.flatMap { hrvByDow.getValue(it) }),
    )
}

// ── 6. Sleep Timing & Regularity Showcase ────────────────────────────────────────────────────

data class SleepWindowBar(
    val day: String,
    val startLabel: String,
    val endLabel: String,
    /** Noon-shifted bedtime hour (`hour < 12.0 -> hour + 24.0`, e.g. 23.5 for 23:30, 24.5 for 00:30). */
    val bedHourShifted: Double,
    /** Wake hour on the same unwrapped timeline (`>= bedHourShifted`, e.g. 31.0 for 07:00). */
    val wakeHourShifted: Double,
    val inBedH: Double?,
)

data class SleepTimingShowcase(
    /** Normalized wall-clock median bedtime in `[0.0, 24.0)` (e.g. `0.0` for `00:00`). */
    val medianBedHour: Double?,
    /** Median absolute deviation of bedtime in minutes. */
    val bedtimeMadMin: Double?,
    /** Normalized wall-clock median wake time in `[0.0, 24.0)` (e.g. `7.0` for `07:00`). */
    val medianWakeHour: Double?,
    /** Median absolute deviation of wake time in minutes. */
    val wakeMadMin: Double?,
    val windows: List<SleepWindowBar>,
    val avgInBedH: Double?,
    val nightCount: Int = 0,
)

/** Parses wall-clock `"HH:MM"` or `"H:MM"` into decimal hours in `[0.0, 24.0)`. */
fun parseClockHour(raw: String?): Double? {
    if (raw.isNullOrBlank()) return null
    val parts = raw.trim().split(":")
    if (parts.size < 2) return null
    val h = parts[0].toIntOrNull() ?: return null
    val m = parts[1].toIntOrNull() ?: return null
    if (h !in 0..23 || m !in 0..59) return null
    return h.toDouble() + m.toDouble() / 60.0
}

/** Normalizes any decimal clock hour into `[0.0, 24.0)`. */
fun wrapClockHour(hour: Double): Double {
    if (!hour.isFinite()) return 0.0
    val wrapped = ((hour % 24.0) + 24.0) % 24.0
    return if (abs(wrapped - 24.0) < 1e-9 || abs(wrapped) < 1e-9) 0.0 else wrapped
}

/** Formats decimal clock hour (wrapped mod 24) into `"HH:MM"`. */
fun formatClockHour(hour: Double?): String {
    if (hour == null || !hour.isFinite()) return "—"
    val totalMin = (wrapClockHour(hour) * 60.0).roundToInt() % (24 * 60)
    return "%02d:%02d".format(totalMin / 60, totalMin % 60)
}

/** Shifts a bedtime hour relative to noon (`hour < 12.0 -> hour + 24.0`) so cross-midnight nights stay adjacent. */
fun shiftBedtimeHour(hour: Double): Double {
    val h = wrapClockHour(hour)
    return if (h < 12.0) h + 24.0 else h
}

/**
 * Computes cross-midnight bedtime/wake medians, MAD regularity spreads (minutes), average in-bed
 * duration, and the latest up to 14 primary-night sleep window bars.
 */
fun buildSleepTimingShowcase(summary: Summary): SleepTimingShowcase {
    val primaryNights = primaryNightsByWakeDay(summary)
    if (primaryNights.isEmpty()) {
        return SleepTimingShowcase(
            medianBedHour = null,
            bedtimeMadMin = null,
            medianWakeHour = null,
            wakeMadMin = null,
            windows = emptyList(),
            avgInBedH = null,
            nightCount = 0,
        )
    }

    val shiftedBeds = ArrayList<Double>()
    val shiftedWakes = ArrayList<Double>()
    val inBedValues = ArrayList<Double>()
    val allWindows = ArrayList<SleepWindowBar>()

    for ((wakeDate, night) in primaryNights) {
        night.inBedH?.takeIf(::isPositiveFinite)?.let { inBedValues.add(it) }

        val rawBed = parseClockHour(night.start)
        val rawWake = parseClockHour(night.end)

        if (rawBed != null) {
            shiftedBeds.add(shiftBedtimeHour(rawBed))
        }
        if (rawWake != null) {
            // Shift wake hours around 18:00 so morning/noon wake times stay contiguous (e.g. 07:00 -> 31.0, 12:30 -> 36.5).
            val w = wrapClockHour(rawWake)
            shiftedWakes.add(if (w < 18.0) w + 24.0 else w)
        }

        if (rawBed != null && rawWake != null) {
            val bedShifted = shiftBedtimeHour(rawBed)
            var wakeShifted = wrapClockHour(rawWake)
            while (wakeShifted <= bedShifted) {
                wakeShifted += 24.0
            }
            allWindows.add(
                SleepWindowBar(
                    day = wakeDate.toString(),
                    startLabel = formatClockHour(rawBed),
                    endLabel = formatClockHour(rawWake),
                    bedHourShifted = bedShifted,
                    wakeHourShifted = wakeShifted,
                    inBedH = night.inBedH?.takeIf(::isPositiveFinite),
                )
            )
        }
    }

    val rawMedBed = exactMedian(shiftedBeds)
    val bedMadMin = if (rawMedBed != null) {
        exactMedian(shiftedBeds.map { abs(it - rawMedBed) })?.times(60.0)
    } else {
        null
    }

    val rawMedWake = exactMedian(shiftedWakes)
    val wakeMadMin = if (rawMedWake != null) {
        exactMedian(shiftedWakes.map { abs(it - rawMedWake) })?.times(60.0)
    } else {
        null
    }

    return SleepTimingShowcase(
        medianBedHour = rawMedBed?.let(::wrapClockHour),
        bedtimeMadMin = bedMadMin,
        medianWakeHour = rawMedWake?.let(::wrapClockHour),
        wakeMadMin = wakeMadMin,
        windows = allWindows.takeLast(14),
        avgInBedH = observedMean(inBedValues),
        nightCount = primaryNights.size,
    )
}

// ── 7. Physiology (Autonomic Quadrant, Thermal Drift) & Cross-Metric Correlations ────────────

data class AutonomicPoint(
    val day: String,
    val rhrBpm: Double,
    val hrvMs: Double,
)

data class ThermalDriftPoint(
    val day: String,
    val tempF: Double,
    val deltaF: Double,
)

data class CorrelationPair(
    val label: String,
    val detail: String,
    val nPairs: Int,
    val pearsonR: Double?,
    val spearmanRho: Double?,
    val sufficientData: Boolean,
    val strength: String, // "strong" | "moderate" | "weak" | "none"
)

data class PhysiologyShowcase(
    val autonomicPoints: List<AutonomicPoint>,
    val medianRhr: Double?,
    val medianHrv: Double?,
    val thermalPoints: List<ThermalDriftPoint>,
    val medianTempF: Double?,
    val minTempF: Double?,
    val maxTempF: Double?,
    val correlations: List<CorrelationPair>,
)

const val MIN_CORRELATION_PAIRS = 5

/**
 * Exact Pearson product-moment correlation `r` in `[-1.0, 1.0]`.
 * Returns `null` if fewer than 2 pairs, non-finite inputs, or zero variance in either series.
 */
fun pearsonCorrelation(xs: List<Double>, ys: List<Double>): Double? {
    val n = xs.size
    if (n != ys.size || n < 2) return null
    if (xs.any { !it.isFinite() } || ys.any { !it.isFinite() }) return null

    val meanX = xs.sum() / n.toDouble()
    val meanY = ys.sum() / n.toDouble()
    var sumXY = 0.0
    var sumX2 = 0.0
    var sumY2 = 0.0
    for (i in 0 until n) {
        val dx = xs[i] - meanX
        val dy = ys[i] - meanY
        sumXY += dx * dy
        sumX2 += dx * dx
        sumY2 += dy * dy
    }
    if (sumX2 <= 1e-12 || sumY2 <= 1e-12) return null
    return (sumXY / sqrt(sumX2 * sumY2)).coerceIn(-1.0, 1.0)
}

/**
 * Computes average (mid) ranks (`1..n`) for tie-safe Spearman rank correlation.
 */
fun averageRanks(values: List<Double>): List<Double> {
    val n = values.size
    if (n == 0) return emptyList()
    val order = values.indices.sortedBy { values[it] }
    val ranks = DoubleArray(n)
    var i = 0
    while (i < n) {
        var j = i
        val v = values[order[i]]
        while (j + 1 < n && values[order[j + 1]] == v) {
            j += 1
        }
        val avgRank = (i + j).toDouble() / 2.0 + 1.0
        for (k in i..j) {
            ranks[order[k]] = avgRank
        }
        i = j + 1
    }
    return ranks.toList()
}

/**
 * Exact tie-adjusted Spearman rank correlation `ρ` (Pearson correlation of average mid-ranks).
 */
fun spearmanCorrelation(xs: List<Double>, ys: List<Double>): Double? {
    if (xs.size != ys.size || xs.size < 2) return null
    if (xs.any { !it.isFinite() } || ys.any { !it.isFinite() }) return null
    return pearsonCorrelation(averageRanks(xs), averageRanks(ys))
}

private fun correlationStrength(pearsonR: Double?, spearmanRho: Double?): String {
    val primary = spearmanRho ?: pearsonR ?: return "none"
    val mag = max(abs(primary), abs(pearsonR ?: 0.0))
    return when {
        mag >= 0.60 -> "strong"
        mag >= 0.35 -> "moderate"
        mag >= 0.15 -> "weak"
        else -> "none"
    }
}

private fun buildCorrelationPair(
    label: String,
    detail: String,
    pairs: List<Pair<Double, Double>>,
    minPairs: Int = MIN_CORRELATION_PAIRS,
): CorrelationPair {
    val clean = pairs.filter { it.first.isFinite() && it.second.isFinite() }
    val n = clean.size
    if (n < minPairs) {
        return CorrelationPair(
            label = label,
            detail = detail,
            nPairs = n,
            pearsonR = null,
            spearmanRho = null,
            sufficientData = false,
            strength = "none",
        )
    }
    val xs = clean.map { it.first }
    val ys = clean.map { it.second }
    val r = pearsonCorrelation(xs, ys)
    val rho = spearmanCorrelation(xs, ys)
    return CorrelationPair(
        label = label,
        detail = detail,
        nPairs = n,
        pearsonR = r,
        spearmanRho = rho,
        sufficientData = true,
        strength = correlationStrength(r, rho),
    )
}

/**
 * Builds the Autonomic Quadrant (RHR vs HRV), US Imperial Thermal Drift (`°F` and `±°F` vs personal
 * median), and four honest cross-metric Pearson `r` + Spearman `ρ` correlation pairs (`minPairs = 5`).
 */
fun buildPhysiologyAndCorrelations(summary: Summary): PhysiologyShowcase {
    val primaryNights = primaryNightsByWakeDay(summary)

    // 1. Autonomic Quadrant (paired RHR + HRV on same primary night)
    val autonomicPoints = ArrayList<AutonomicPoint>()
    val allRhr = ArrayList<Double>()
    val allHrv = ArrayList<Double>()
    for ((date, night) in primaryNights) {
        val rhr = night.rhr?.takeIf(::isPositiveFinite)
        val hrv = night.hrvMs?.takeIf(::isPositiveFinite)
        if (rhr != null) allRhr.add(rhr)
        if (hrv != null) allHrv.add(hrv)
        if (rhr != null && hrv != null) {
            autonomicPoints.add(
                AutonomicPoint(
                    day = date.toString(),
                    rhrBpm = rhr,
                    hrvMs = hrv,
                )
            )
        }
    }

    val medianRhr = exactMedian(
        if (autonomicPoints.isNotEmpty()) autonomicPoints.map { it.rhrBpm } else allRhr
    )
    val medianHrv = exactMedian(
        if (autonomicPoints.isNotEmpty()) autonomicPoints.map { it.hrvMs } else allHrv
    )

    // 2. Thermal Drift in °F vs personal median °F
    val rawTempF = ArrayList<Pair<LocalDate, Double>>()
    for ((date, night) in primaryNights) {
        val c = night.skinTemp?.takeIf(::isPositiveFinite) ?: continue
        rawTempF.add(date to Units.cToF(c))
    }
    val tempFValues = rawTempF.map { it.second }
    val medianTempF = exactMedian(tempFValues)
    val thermalPoints = if (medianTempF != null) {
        rawTempF.map { (date, tf) ->
            ThermalDriftPoint(
                day = date.toString(),
                tempF = tf,
                deltaF = tf - medianTempF,
            )
        }
    } else {
        emptyList()
    }

    // 3. Four cross-metric correlation pairs (minPairs = 5)
    val activityByDate = TreeMap<LocalDate, md.thomas.openoura.data.DailyStat>()
    for ((rawDay, stat) in summary.activityDaily) {
        val date = parseStoredLocalDay(rawDay) ?: continue
        activityByDate[date] = stat
    }

    // Pair 1: Steps (day D) -> Next-night HRV (sleep waking on D + 1)
    val stepsNextHrvPairs = ArrayList<Pair<Double, Double>>()
    for ((date, stat) in activityByDate) {
        val steps = stat.steps?.takeIf { it.isFinite() && it >= 0.0 } ?: continue
        val nextNightHrv = primaryNights[date.plusDays(1)]?.hrvMs?.takeIf(::isPositiveFinite) ?: continue
        stepsNextHrvPairs.add(steps to nextNightHrv)
    }

    // Pair 2: Active cal (day D) -> Resting HR (day D primary night)
    val activeCalRhrPairs = ArrayList<Pair<Double, Double>>()
    for ((date, stat) in activityByDate) {
        val kcal = stat.activeKcal?.takeIf { it.isFinite() && it >= 0.0 } ?: continue
        val rhr = primaryNights[date]?.rhr?.takeIf(::isPositiveFinite) ?: continue
        activeCalRhrPairs.add(kcal to rhr)
    }

    // Pair 3: In-bed hours -> Nightly HRV (same primary night)
    val inBedHrvPairs = ArrayList<Pair<Double, Double>>()
    for ((_, night) in primaryNights) {
        val inBed = night.inBedH?.takeIf(::isPositiveFinite) ?: continue
        val hrv = night.hrvMs?.takeIf(::isPositiveFinite) ?: continue
        inBedHrvPairs.add(inBed to hrv)
    }

    // Pair 4: Skin temp (°F) -> Resting HR (same primary night)
    val tempRhrPairs = ArrayList<Pair<Double, Double>>()
    for ((_, night) in primaryNights) {
        val tempC = night.skinTemp?.takeIf(::isPositiveFinite) ?: continue
        val rhr = night.rhr?.takeIf(::isPositiveFinite) ?: continue
        tempRhrPairs.add(Units.cToF(tempC) to rhr)
    }

    val correlations = listOf(
        buildCorrelationPair(
            label = "Steps → Next-night HRV",
            detail = "Day D steps vs night waking D+1",
            pairs = stepsNextHrvPairs,
        ),
        buildCorrelationPair(
            label = "Active cal → Resting HR",
            detail = "Day D active cal vs day D RHR",
            pairs = activeCalRhrPairs,
        ),
        buildCorrelationPair(
            label = "In-bed → Nightly HRV",
            detail = "Same primary night",
            pairs = inBedHrvPairs,
        ),
        buildCorrelationPair(
            label = "Skin temp (°F) → Resting HR",
            detail = "Same primary night",
            pairs = tempRhrPairs,
        ),
    )

    return PhysiologyShowcase(
        autonomicPoints = autonomicPoints,
        medianRhr = medianRhr,
        medianHrv = medianHrv,
        thermalPoints = thermalPoints,
        medianTempF = medianTempF,
        minTempF = tempFValues.minOrNull(),
        maxTempF = tempFValues.maxOrNull(),
        correlations = correlations,
    )
}
