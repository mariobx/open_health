package md.thomas.openoura.cards.activity

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import md.thomas.openoura.aggregations.RawRingTelemetry
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.Summary
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Deterministic synthetic builders for Activity domain unit tests.
 */
object ActivityTestFixtures {

    const val TAG_TIME_SYNC = 66 // 0x42
    val UTC: ZoneOffset = ZoneOffset.UTC

    /** Unix seconds for `date` at `hour:minute` UTC. */
    fun utcUnix(date: LocalDate, hour: Int = 0, minute: Int = 0): Long =
        date.atTime(hour, minute).toEpochSecond(UTC)

    /** Builds a ring `time_sync` anchor mapping `ds = 10_000L` to [anchorUnix]. */
    fun timeSyncEvent(anchorUnix: Long, ds: Long = 10_000L): EventStore.Ev =
        EventStore.Ev(
            ds = ds,
            tag = TAG_TIME_SYNC,
            json = buildJsonObject {
                put("unix_time", anchorUnix)
                put("source", "ring")
            },
            cu = anchorUnix + 30L,
            body = null,
        )

    /** Builds a raw tag 80 `activity_information` event at [eventUnix] relative to [anchorUnix]. */
    fun metInfoEvent(
        anchorUnix: Long,
        eventUnix: Long,
        mets: List<Double>,
        anchorDs: Long = 10_000L,
    ): EventStore.Ev {
        val ds = anchorDs + (eventUnix - anchorUnix) * 10L
        return EventStore.Ev(
            ds = ds,
            tag = TAG_ACTIVITY_INFO,
            json = buildJsonObject {
                put("met", JsonArray(mets.map { JsonPrimitive(it) }))
                put("state", 0)
            },
            cu = eventUnix + 600L,
            body = null,
        )
    }

    /** Builds a raw tag 71 `motion_event` packet at [eventUnix]. */
    fun motionEvent(
        anchorUnix: Long,
        eventUnix: Long,
        motionSeconds: Double?,
        lowIntensity: Double? = null,
        anchorDs: Long = 10_000L,
    ): EventStore.Ev {
        val ds = anchorDs + (eventUnix - anchorUnix) * 10L
        return EventStore.Ev(
            ds = ds,
            tag = TAG_MOTION_EVENT,
            json = buildJsonObject {
                if (motionSeconds != null) put("motion_seconds", motionSeconds)
                if (lowIntensity != null) put("low_intensity", lowIntensity)
                put("orientation", 1)
            },
            cu = eventUnix + 60L,
            body = null,
        )
    }

    /** Builds a raw tag 107 `motion_period` packet at [eventUnix]. */
    fun motionPeriodEvent(
        anchorUnix: Long,
        eventUnix: Long,
        levels: List<Double>,
        anchorDs: Long = 10_000L,
    ): EventStore.Ev {
        val ds = anchorDs + (eventUnix - anchorUnix) * 10L
        return EventStore.Ev(
            ds = ds,
            tag = TAG_MOTION_PERIOD,
            json = buildJsonObject {
                put("motion_levels", JsonArray(levels.map { JsonPrimitive(it) }))
                put("period_type", 0)
            },
            cu = eventUnix + 60L,
            body = null,
        )
    }

    /** Builds a `CardContext` from events and optional summary/telemetry. */
    fun contextOf(
        events: List<EventStore.Ev> = emptyList(),
        summary: Summary = Summary(),
        telemetry: RawRingTelemetry = RawRingTelemetry.EMPTY,
        nowUnix: Long = utcUnix(LocalDate.of(2026, 4, 15), 14, 0),
    ): CardContext = CardContext(
        summary = summary,
        telemetry = telemetry,
        events = events,
        nowUnix = nowUnix,
    )

    /** Builds a 96 x 15-min profile filled with [defaultMet] and overrides for `[binRange]`. */
    fun profile96(
        defaultMet: Double = 0.2,
        vararg overrides: Pair<IntRange, Double>,
    ): List<Double> {
        val bins = MutableList(96) { defaultMet }
        for ((range, value) in overrides) {
            for (i in range) {
                if (i in 0 until 96) bins[i] = value
            }
        }
        return bins
    }
}
