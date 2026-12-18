package md.thomas.openoura.cards.rhythm

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.cos

/**
 * Deterministic synthetic data builders for Rhythm domain JUnit 4 unit tests.
 */
object RhythmTestFixtures {

    val UTC: ZoneId = ZoneId.of("UTC")

    /** Builds a 96-bin (15-min) daily activity profile from 24 hourly MET values. */
    fun profile96FromHourly(hourly24: List<Double>): List<Double> {
        require(hourly24.size == 24)
        return hourly24.flatMap { v -> listOf(v, v, v, v) }
    }

    /** Builds a pure 24-hour cosine MET profile: `mesor + amp * cos(2*pi*(h - acrophase)/24)`. */
    fun cosineProfile96(mesor: Double, amplitude: Double, acrophaseHour: Double): List<Double> {
        val hourly = List(24) { h ->
            mesor + amplitude * cos(2.0 * PI * (h - acrophaseHour) / 24.0)
        }
        return profile96FromHourly(hourly)
    }

    /**
     * Builds a two-harmonic MET profile:
     * `mesor + amp24 * cos(2*pi*(h - acro24)/24) + amp12 * cos(4*pi*(h - acro12)/24)`.
     */
    fun harmonicProfile96(
        mesor: Double,
        amp24: Double,
        acro24: Double,
        amp12: Double,
        acro12: Double,
    ): List<Double> {
        val hourly = List(24) { h ->
            val w1 = 2.0 * PI * (h - acro24) / 24.0
            val w2 = 4.0 * PI * (h - acro12) / 24.0
            mesor + amp24 * cos(w1) + amp12 * cos(w2)
        }
        return profile96FromHourly(hourly)
    }

    /** Builds a map of consecutive ISO days starting at [startDate] mapped to identical profiles. */
    fun repeatedActivityProfiles(
        startDate: LocalDate,
        days: Int,
        profileProvider: (Int) -> List<Double>,
    ): Map<String, List<Double>> {
        val out = LinkedHashMap<String, List<Double>>()
        for (i in 0 until days) {
            out[startDate.plusDays(i.toLong()).toString()] = profileProvider(i)
        }
        return out
    }

    /**
     * Builds a `Core.hourlyHr` JSON payload string with arbitrary `(ymd, hour, min, median, max)` tuples.
     */
    fun hourlyHrJson(
        bins: List<HrBinSpec>,
        tzOffset: Double = 0.0,
    ): String {
        val root = buildJsonObject {
            put("tz_offset", tzOffset)
            put("minutes", 60)
            put(
                "bins",
                buildJsonArray {
                    for ((idx, b) in bins.withIndex()) {
                        add(
                            buildJsonObject {
                                put("ymd", b.ymd)
                                put("hour", b.hour)
                                put("minute", 0)
                                put("unix", b.unix ?: (1_770_000_000L + idx * 3600L))
                                put("count", b.beats)
                                put("beats", b.beats)
                                b.min?.let { put("min", it) }
                                b.min?.let { put("low", it) }
                                b.median?.let { put("median", it) }
                                b.max?.let { put("high", it) }
                                b.max?.let { put("max", it) }
                            }
                        )
                    }
                },
            )
        }
        return root.toString()
    }

    data class HrBinSpec(
        val ymd: String,
        val hour: Int,
        val median: Double?,
        val min: Double? = median?.minus(4.0),
        val max: Double? = median?.plus(6.0),
        val beats: Int = 40,
        val unix: Long? = null,
    )

    /** Builds a Unix timestamp in seconds for a UTC calendar date and hour:minute. */
    fun utcUnix(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long =
        LocalDate.of(year, month, day)
            .atTime(hour, minute)
            .atZone(UTC)
            .toEpochSecond()

    /** Builds a synthetic [NightRow] with onset `ymd`, wall-clock `start`/`end`, and optional vitals. */
    fun night(
        onsetDate: LocalDate,
        start: String,
        end: String,
        inBedH: Double,
        hrvMs: Double? = null,
        rhr: Double? = null,
    ): NightRow = NightRow(
        ymd = onsetDate.toString(),
        start = start,
        end = end,
        inBedH = inBedH,
        hrvMs = hrvMs,
        rhr = rhr,
    )

    /** Builds a minimal `EventStore.Ev` with `time_sync` (tag 66) and `temp_event` (tag 70) packets. */
    fun rawTempEvents(baseUnix: Long, hourlyTempsC: List<Pair<Int, List<Double>>>): List<EventStore.Ev> {
        val events = ArrayList<EventStore.Ev>()
        events.add(
            EventStore.Ev(
                ds = 0L,
                tag = 0x42, // time_sync
                json = buildJsonObject { put("unix_time", baseUnix) },
                cu = baseUnix,
                body = null,
            )
        )
        for ((hourOffset, temps) in hourlyTempsC) {
            val ds = hourOffset.toLong() * 3600L * 10L
            val cu = baseUnix + hourOffset.toLong() * 3600L
            events.add(
                EventStore.Ev(
                    ds = ds,
                    tag = 70, // temp_event
                    json = buildJsonObject {
                        put(
                            "temps_c",
                            buildJsonArray {
                                for (t in temps) add(kotlinx.serialization.json.JsonPrimitive(t))
                            }
                        )
                    },
                    cu = cu,
                    body = null,
                )
            )
        }
        return events
    }

    /** Builds a full week Summary with Mon..Sun daily stats and nights for calendar tests. */
    fun weekSummary(
        monday: LocalDate,
        dailyStats: Map<LocalDate, DailyStat> = emptyMap(),
        nights: List<NightRow> = emptyList(),
        profiles: Map<String, List<Double>> = emptyMap(),
    ): Summary = Summary(
        nights = nights,
        activityProfile = profiles,
        activityDaily = dailyStats.entries.associate { (d, s) -> d.toString() to s },
    )
}
