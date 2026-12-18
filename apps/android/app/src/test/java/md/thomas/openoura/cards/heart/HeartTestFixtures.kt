package md.thomas.openoura.cards.heart

import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import md.thomas.openoura.aggregations.RawRingTelemetry
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.Cardio
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.Fitness
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.NightSeries
import md.thomas.openoura.data.Profile
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Vitals

internal object HeartTestFixtures {

    fun timeSyncEvent(ds: Long, unixSec: Long, cu: Long = unixSec): EventStore.Ev = EventStore.Ev(
        ds = ds,
        tag = 0x42,
        json = buildJsonObject {
            put("unix_time", unixSec)
        },
        cu = cu,
        body = null,
    )

    fun greenIbiEvent(
        ds: Long,
        cu: Long,
        ibis: List<Double> = emptyList(),
        hrs: List<Double> = emptyList(),
        qualities: List<Int>? = null,
    ): EventStore.Ev = EventStore.Ev(
        ds = ds,
        tag = HEART_TAG_GREEN_IBI_QUALITY,
        json = buildJsonObject {
            if (ibis.isNotEmpty()) {
                putJsonArray("ibi_ms") { ibis.forEach { add(it) } }
            }
            if (hrs.isNotEmpty()) {
                putJsonArray("hr_bpm") { hrs.forEach { add(it) } }
            }
            if (qualities != null) {
                putJsonArray("quality") { qualities.forEach { add(it) } }
            }
        },
        cu = cu,
        body = null,
    )

    fun hourlyHrJson(
        bins: List<Triple<String, Int, Double>>, // (ymd, hour, medianBpm)
        latestBpm: Double? = null,
        latestUnix: Long? = null,
        beatsPerBin: Int = 50,
        baseUnix: Long = 1_760_000_000L,
    ): String {
        val binsStr = bins.mapIndexed { idx, (ymd, hour, med) ->
            val min = med - 6.0
            val low = med - 4.0
            val high = med + 6.0
            val max = med + 10.0
            """{"ymd":"$ymd","hour":$hour,"minute":0,"unix":${baseUnix + idx * 3600L},"count":$beatsPerBin,"beats":$beatsPerBin,"min":$min,"low":$low,"median":$med,"high":$high,"max":$max}"""
        }.joinToString(",")
        val latestStr = if (latestBpm != null && latestUnix != null) {
            """{"bpm":$latestBpm,"unix":$latestUnix}"""
        } else {
            "null"
        }
        return """{"tz_offset":0,"minutes":60,"hours":[$binsStr],"latest":$latestStr}"""
    }

    fun night(
        ymd: String,
        start: String = "23:00",
        end: String = "07:00",
        inBedH: Double = 8.0,
        rhr: Double? = null,
        hrSeries: List<Double> = emptyList(),
    ): NightRow = NightRow(
        ymd = ymd,
        start = start,
        end = end,
        inBedH = inBedH,
        rhr = rhr,
        series = if (hrSeries.isEmpty()) null else NightSeries(hr = hrSeries),
    )

    fun summary(
        nights: List<NightRow> = emptyList(),
        vitals: Vitals = Vitals(),
        profile: Profile? = null,
        cardio: Cardio? = null,
        fitness: Fitness? = null,
    ): Summary = Summary(
        nights = nights,
        vitals = vitals,
        profile = profile,
        cardio = cardio,
        fitness = fitness,
    )

    fun context(
        summary: Summary = Summary(),
        hourlyHrRaw: String? = null,
        livePulse: Core.LivePulse = Core.LivePulse(),
        telemetry: RawRingTelemetry = RawRingTelemetry(),
        events: List<EventStore.Ev> = emptyList(),
        nowUnix: Long = 1_760_050_000L,
    ): CardContext = CardContext(
        summary = summary,
        hourlyHrRaw = hourlyHrRaw,
        livePulse = livePulse,
        telemetry = telemetry,
        events = events,
        nowUnix = nowUnix,
    )
}
