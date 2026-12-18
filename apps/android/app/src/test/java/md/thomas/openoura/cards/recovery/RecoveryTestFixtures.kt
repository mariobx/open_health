package md.thomas.openoura.cards.recovery

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.NightSeries
import md.thomas.openoura.data.SleepDebtSummary
import md.thomas.openoura.data.Summary
import java.time.LocalDate

/**
 * Shared synthetic test fixtures for Recovery domain JVM unit tests.
 */
internal object RecoveryTestFixtures {

    val BASE_DATE: LocalDate = LocalDate.of(2026, 4, 1)

    /**
     * Builds a primary overnight sleep row. By default uses `"01:00"` -> `"08:00"` so
     * `Summary.wakeYmd(row)` equals [wakeDate]. Set [crossMidnight] = true to store
     * onset date = `wakeDate - 1` with `"23:00"` -> `"07:00"` to exercise cross-midnight wake pairing.
     */
    fun night(
        wakeDate: LocalDate,
        hrvMs: Double? = 55.0,
        rhr: Double? = 52.0,
        inBedH: Double? = 7.5,
        hrSeries: List<Double>? = null,
        crossMidnight: Boolean = false,
    ): NightRow {
        val onsetDate = if (crossMidnight) wakeDate.minusDays(1) else wakeDate
        return NightRow(
            date = onsetDate.toString(),
            ymd = onsetDate.toString(),
            start = if (crossMidnight) "23:00" else "01:00",
            end = if (crossMidnight) "07:00" else "08:00",
            inBedH = inBedH,
            hrvMs = hrvMs,
            rhr = rhr,
            series = hrSeries?.let { NightSeries(hr = it) },
        )
    }

    /** Builds [count] consecutive nights starting on [startDate]. */
    fun nightsSequence(
        count: Int,
        startDate: LocalDate = BASE_DATE,
        hrvAt: (Int) -> Double? = { i -> 50.0 + (i % 3) * 4.0 },
        rhrAt: (Int) -> Double? = { i -> 52.0 + (i % 3) * 1.0 },
        inBedAt: (Int) -> Double? = { 7.5 },
        hrCurveAt: (Int) -> List<Double>? = { null },
        crossMidnight: Boolean = false,
    ): List<NightRow> = (0 until count).map { i ->
        night(
            wakeDate = startDate.plusDays(i.toLong()),
            hrvMs = hrvAt(i),
            rhr = rhrAt(i),
            inBedH = inBedAt(i),
            hrSeries = hrCurveAt(i),
            crossMidnight = crossMidnight,
        )
    }

    /** Builds [count] consecutive days of `activityDaily`. */
    fun dailyActivity(
        count: Int,
        startDate: LocalDate = BASE_DATE,
        activeKcalAt: (Int) -> Double? = { 500.0 },
        stepsAt: (Int) -> Double? = { 8000.0 },
    ): Map<String, DailyStat> {
        val map = LinkedHashMap<String, DailyStat>(count)
        for (i in 0 until count) {
            val day = startDate.plusDays(i.toLong()).toString()
            map[day] = DailyStat(
                activeKcal = activeKcalAt(i),
                steps = stepsAt(i),
            )
        }
        return map
    }

    /** Builds a 96-bucket (15-min) daily `activityProfile` with uniform MET-above-rest. */
    fun flatMetProfile(metAboveRest: Double): List<Double> = List(96) { metAboveRest }

    /**
     * Builds a Day-1 sparse [CardContext] with live raw ring events (tag 128 IBI, tag 80 activity)
     * and zero completed nights, mirroring newly paired ring state.
     */
    fun dayOneLiveContext(nowUnix: Long = 1_776_000_000L): CardContext {
        val timeSync = EventStore.Ev(
            ds = 1000L,
            tag = 66,
            json = buildJsonObject { put("unix_time", nowUnix - 3600L) },
            cu = nowUnix - 3600L,
            body = ByteArray(0),
        )
        val ibiEv = EventStore.Ev(
            ds = 1100L,
            tag = 128,
            json = buildJsonObject {
                putJsonArray("hr_bpm") { add(kotlinx.serialization.json.JsonPrimitive(68)) }
                putJsonArray("ibi_ms") { add(kotlinx.serialization.json.JsonPrimitive(882)) }
                putJsonArray("quality") { add(kotlinx.serialization.json.JsonPrimitive(1)) }
            },
            cu = nowUnix - 3500L,
            body = ByteArray(0),
        )
        val actEv = EventStore.Ev(
            ds = 1200L,
            tag = 80,
            json = buildJsonObject {
                putJsonArray("met") { add(kotlinx.serialization.json.JsonPrimitive(1.4)) }
                put("state", 0)
            },
            cu = nowUnix - 3400L,
            body = ByteArray(0),
        )
        return CardContext(
            summary = Summary(),
            events = listOf(timeSync, ibiEv, actEv),
            nowUnix = nowUnix,
        )
    }

    fun validSleepDebt(needH: Double = 8.0): SleepDebtSummary =
        SleepDebtSummary(valid = true, needH = needH, validDays = 14)
}
