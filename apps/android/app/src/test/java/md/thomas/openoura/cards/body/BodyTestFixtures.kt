package md.thomas.openoura.cards.body

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.IllnessBiomarker
import md.thomas.openoura.data.IllnessResult
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.NightSeries
import md.thomas.openoura.data.Profile
import md.thomas.openoura.data.Summary
import java.time.LocalDate

internal object BodyTestFixtures {

    /**
     * Builds a synthetic [NightRow] whose wake calendar date is [wakeDate].
     * When [crossMidnight] is true (default), onset `ymd` is `wakeDate - 1 day` with
     * `start = "23:00"` and `end = "07:00"` so `Summary.wakeYmd` advances it across midnight.
     */
    fun night(
        wakeDate: LocalDate,
        skinTempC: Double? = null,
        breathRate: Double? = null,
        spo2Mean: Double? = null,
        inBedH: Double? = 8.0,
        tempSeriesC: List<Double> = emptyList(),
        tempSpan: List<Double>? = null,
        spo2Series: List<Double> = emptyList(),
        crossMidnight: Boolean = true,
    ): NightRow {
        val onsetDate = if (crossMidnight) wakeDate.minusDays(1) else wakeDate
        val start = if (crossMidnight) "23:00" else "00:30"
        val end = if (crossMidnight) "07:00" else "08:30"
        val hasSeries = tempSeriesC.isNotEmpty() || spo2Series.isNotEmpty() || tempSpan != null
        return NightRow(
            date = onsetDate.toString().takeLast(5),
            ymd = onsetDate.toString(),
            start = start,
            end = end,
            inBedH = inBedH,
            skinTemp = skinTempC,
            breathRate = breathRate,
            spo2Mean = spo2Mean,
            series = if (hasSeries) {
                NightSeries(
                    temp = tempSeriesC,
                    tempSpan = tempSpan,
                    spo2 = spo2Series,
                )
            } else {
                null
            },
        )
    }

    fun summary(
        nights: List<NightRow> = emptyList(),
        profile: Profile? = null,
        symptoms: IllnessResult? = null,
        illness: IllnessResult? = null,
    ): Summary = Summary(
        nights = nights,
        profile = profile,
        symptoms = symptoms,
        illness = illness,
    )

    fun symptomResult(
        available: Boolean = true,
        status: String = "NO_SIGNS",
        trafficLight: String = status,
        score: Double = 0.25,
        decision: Int = 0,
        date: String = "2026-06-15",
        daysWithData: Int = 14,
        biomarkers: List<IllnessBiomarker> = emptyList(),
        basis: String? = "deviation from your own baseline",
    ): IllnessResult = IllnessResult(
        available = available,
        status = status,
        trafficLight = trafficLight,
        score = score,
        decision = decision,
        date = date,
        daysWithData = daysWithData,
        biomarkers = biomarkers,
        basis = basis,
    )

    fun tempEvent(ds: Long, cu: Long, vararg tempsC: Double): EventStore.Ev =
        EventStore.Ev(
            ds = ds,
            tag = 70, // temp_event
            json = buildJsonObject {
                put("temps_c", JsonArray(tempsC.map { JsonPrimitive(it) }))
            },
            cu = cu,
            body = null,
        )

    fun timeSyncEvent(ds: Long, unixTime: Long): EventStore.Ev =
        EventStore.Ev(
            ds = ds,
            tag = 66, // time_sync
            json = buildJsonObject {
                put("unix_time", unixTime)
            },
            cu = unixTime,
            body = null,
        )
}
