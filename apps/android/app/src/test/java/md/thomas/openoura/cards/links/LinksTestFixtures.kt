package md.thomas.openoura.cards.links

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.NightSeries
import md.thomas.openoura.data.Summary
import java.time.LocalDate

/** Deterministic fixture builders for Links unit tests. */
object LinksTestFixtures {

    fun night(
        wakeDate: LocalDate,
        start: String? = "23:00",
        end: String? = "07:00",
        inBedH: Double? = 8.0,
        hrvMs: Double? = 55.0,
        rhr: Double? = 54.0,
        skinTempC: Double? = 36.2,
        efficiency: Double? = null,
        series: NightSeries? = null,
    ): NightRow {
        // Match Summary.wakeYmd: overnight sleeps starting before midnight store onset ymd = wakeDate - 1;
        // post-midnight onset (end >= start) stores ymd = wakeDate.
        val onsetDate = if (start != null && end != null && end < start) wakeDate.minusDays(1) else wakeDate
        return NightRow(
            date = onsetDate.toString(),
            ymd = onsetDate.toString(),
            start = start,
            end = end,
            inBedH = inBedH,
            hrvMs = hrvMs,
            rhr = rhr,
            skinTemp = skinTempC,
            efficiency = efficiency,
            series = series,
        )
    }

    fun daily(
        steps: Double? = 8000.0,
        activeKcal: Double? = 420.0,
        distanceM: Double? = 6000.0,
    ): DailyStat = DailyStat(
        steps = steps,
        activeKcal = activeKcal,
        totalKcal = activeKcal?.plus(1800.0),
        distanceM = distanceM,
    )

    fun evTimeSync(ds: Long, unix: Long): EventStore.Ev = EventStore.Ev(
        ds = ds,
        tag = 66,
        json = buildJsonObject { put("unix_time", unix) },
        cu = unix,
        body = null,
    )

    fun evGreenHr(ds: Long, cu: Long, bpms: List<Double>, ibis: List<Double> = emptyList()): EventStore.Ev =
        EventStore.Ev(
            ds = ds,
            tag = 128,
            json = buildJsonObject {
                if (bpms.isNotEmpty()) put("hr_bpm", JsonArray(bpms.map { JsonPrimitive(it) }))
                if (ibis.isNotEmpty()) put("ibi_ms", JsonArray(ibis.map { JsonPrimitive(it) }))
            },
            cu = cu,
            body = null,
        )

    fun evActivityMet(ds: Long, cu: Long, mets: List<Double>): EventStore.Ev = EventStore.Ev(
        ds = ds,
        tag = 80,
        json = buildJsonObject {
            put("met", JsonArray(mets.map { JsonPrimitive(it) }))
            put("state", 1)
        },
        cu = cu,
        body = null,
    )

    fun evMotion(ds: Long, cu: Long, motionSeconds: Double? = null, lowIntensity: Double? = null): EventStore.Ev =
        EventStore.Ev(
            ds = ds,
            tag = 71,
            json = buildJsonObject {
                motionSeconds?.let { put("motion_seconds", it) }
                lowIntensity?.let { put("low_intensity", it) }
            },
            cu = cu,
            body = null,
        )

    fun evTemp(ds: Long, cu: Long, tempsC: List<Double>, tag: Int = 70): EventStore.Ev = EventStore.Ev(
        ds = ds,
        tag = tag,
        json = buildJsonObject {
            put("temps_c", JsonArray(tempsC.map { JsonPrimitive(it) }))
        },
        cu = cu,
        body = null,
    )

    fun context(
        summary: Summary = Summary(),
        events: List<EventStore.Ev> = emptyList(),
        hourlyHrRaw: String? = null,
        nowUnix: Long = 1_776_000_000L,
    ): CardContext = CardContext(
        summary = summary,
        hourlyHrRaw = hourlyHrRaw,
        events = events,
        nowUnix = nowUnix,
    )
}
