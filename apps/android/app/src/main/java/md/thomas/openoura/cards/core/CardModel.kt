package md.thomas.openoura.cards.core

import md.thomas.openoura.aggregations.RawRingTelemetry
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.Summary
import java.time.Instant

/** Plausible wall-clock Unix epoch bounds (`1970-01-01T00:00:01Z` .. `3000-01-01T00:00:00Z`). */
const val MIN_VALID_EPOCH_SEC: Long = 1L
const val MAX_VALID_EPOCH_SEC: Long = 32_503_680_000L

/** True iff [unixSec] is a plausible positive wall-clock Unix timestamp safe for `Instant` and ISO dates. */
fun isValidEpochSec(unixSec: Long): Boolean = unixSec in MIN_VALID_EPOCH_SEC..MAX_VALID_EPOCH_SEC

/** Converts [unixSec] to an [Instant], clamping out-of-range values so `DateTimeException` is never thrown. */
fun safeInstantOfEpochSecond(unixSec: Long): Instant =
    Instant.ofEpochSecond(unixSec.coerceIn(0L, MAX_VALID_EPOCH_SEC))

/**
 * The eight Data tab domains. Every card in the app lives in exactly ONE domain, picked
 * by the charter below. A card that fits two charters belongs to the more specific one;
 * a card about the relationship between two metrics always belongs to [LINKS].
 *
 * Charters (the "no leakage" rule each domain builder follows):
 * - HEART: cardiac physiology itself. Heart rate distributions, resting HR, beat to beat
 *   HRV structure (Poincare, stress index), cardiovascular fitness (VO2max, vascular age).
 * - SLEEP: what happens in and around sleep. Duration, architecture, efficiency, latency,
 *   awakenings, bed and wake timing, sleep regularity, sleep need and sleep debt.
 * - ACTIVITY: movement amount and intensity. Steps, distance, calories, MET minutes,
 *   intensity zones, sedentary time, guideline progress, workouts.
 * - RECOVERY: day over day readiness decisions. Baseline relative nightly HRV and RHR,
 *   smallest worthwhile change, training load ratios, strain versus recovery balance.
 * - BODY: body state signals that are not cardiac. Skin temperature, temperature
 *   deviation, respiration, SpO2, symptom signals, anthropometrics from the profile.
 * - RHYTHM: when things happen on the clock and calendar across metrics. 24h profiles,
 *   cosinor fits, interdaily stability, weekday patterns, chronotype.
 * - LINKS: relationships between two or more metrics. Correlations, lagged effects,
 *   N of 1 comparisons. Never a single metric on its own.
 * - RING: the device and the data pipeline. Battery, sensor streams, wear time, data
 *   coverage, sync health, firmware.
 */
enum class DataDomain(
    val title: String,
    val subtitle: String,
    val description: String,
) {
    HEART(
        title = "Heart",
        subtitle = "Cardiac physiology",
        description = "Heart rate, resting HR, beat to beat HRV, and cardio fitness.",
    ),
    SLEEP(
        title = "Sleep",
        subtitle = "Duration, quality, and timing",
        description = "Stages, efficiency, timing, regularity, and sleep debt.",
    ),
    ACTIVITY(
        title = "Activity",
        subtitle = "Movement and energy",
        description = "Steps, miles, calories, intensity zones, and sitting time.",
    ),
    RECOVERY(
        title = "Recovery",
        subtitle = "Readiness and training load",
        description = "HRV and resting HR vs baseline, training load, and strain balance.",
    ),
    BODY(
        title = "Body",
        subtitle = "Temperature, breathing, and build",
        description = "Skin temperature, shifts, SpO2, symptoms, and body metrics.",
    ),
    RHYTHM(
        title = "Rhythm",
        subtitle = "Clock and calendar patterns",
        description = "24 hour patterns, body clock fit, steadiness, and weekday shifts.",
    ),
    LINKS(
        title = "Links",
        subtitle = "How metrics move together",
        description = "Correlations and next day effects between your metrics.",
    ),
    RING(
        title = "Ring & Data",
        subtitle = "Device and data pipeline",
        description = "Battery, sensor streams, wear time, and data coverage.",
    ),
}

/**
 * Everything a domain screen may read. Built once per recomposition in AppNav from the
 * [md.thomas.openoura.ui.SummaryViewModel]. Domain engines must be pure functions of these
 * inputs (no Android imports) so they stay JVM unit testable.
 *
 * @property summary Rust core summary: nights, vitals, activity profile and daily stats,
 *   profile, cardio, fitness, sleep debt, and on device illness and workouts.
 * @property hourlyHrRaw JSON from `Core.hourlyHr` (decode with
 *   `md.thomas.openoura.aggregations.decodeHourlyHr`).
 * @property quickRaw JSON from `Core.quick` (decode with
 *   `md.thomas.openoura.aggregations.decodeQuickSummary`).
 * @property livePulse Latest live heart rate, beat count today and sync timestamps.
 * @property telemetry Pre-parsed raw ring samples (IBI, skin temp, battery, motion, HR).
 * @property events Every decoded ring event (`EventStore.Ev`: ds, tag, json, captured
 *   unix). Use [ringClock] to convert `ds` ring ticks to unix seconds.
 * @property nowUnix Wall clock at build time, injected so engines stay deterministic.
 */
data class CardContext(
    val summary: Summary,
    val hourlyHrRaw: String? = null,
    val quickRaw: String? = null,
    val livePulse: Core.LivePulse = Core.LivePulse(),
    val telemetry: RawRingTelemetry = RawRingTelemetry(),
    val events: List<EventStore.Ev> = emptyList(),
    val nowUnix: Long = System.currentTimeMillis() / 1000L,
) {
    /** Lazily built ring tick to unix converter shared by every card on a screen. */
    val ringClock: EventStore.RingClock? by lazy {
        if (events.isEmpty()) null else runCatching { EventStore.RingClock(events) }.getOrNull()
    }

    /** Events with the given ring tag, oldest first by ring timestamp. */
    fun eventsWithTag(tag: Int): List<EventStore.Ev> = events.filter { it.tag == tag }.sortedBy { it.ds }

    /** Unix seconds for a ring event, or null when the clock cannot place it. */
    fun unixOf(ev: EventStore.Ev): Long? {
        val clock = ringClock ?: return null
        val t = runCatching { clock.unixSeconds(ev.ds, ev.cu) }.getOrNull() ?: return null
        return if (t.isFinite() && t >= MIN_VALID_EPOCH_SEC.toDouble() && t <= MAX_VALID_EPOCH_SEC.toDouble()) {
            t.toLong()
        } else {
            null
        }
    }
}

/**
 * Whether a card has enough data to draw a meaningful result. Every card must compute one
 * of these from its engine output and pass it to [DomainCard]; a card never draws a chart
 * from data below its minimum sample requirement.
 */
sealed interface CardState {
    data object Ready : CardState

    /**
     * @property what Plain description of the missing data, e.g. "nights with HRV".
     * @property have How many qualifying samples exist now.
     * @property need Minimum required before the card is shown.
     */
    data class NeedsData(val what: String, val have: Int, val need: Int) : CardState {
        val remaining: Int get() = (need - have).coerceAtLeast(0)
        val progress: Float get() = if (need <= 0) 1f else (have.toFloat() / need).coerceIn(0f, 1f)
    }

    companion object {
        /** Ready when [have] reaches [need], else a [NeedsData] describing the gap. */
        fun gate(what: String, have: Int, need: Int): CardState =
            if (have >= need) Ready else NeedsData(what, have, need)
    }
}
