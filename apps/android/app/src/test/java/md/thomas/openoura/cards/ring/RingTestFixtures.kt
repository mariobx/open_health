package md.thomas.openoura.cards.ring

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import md.thomas.openoura.aggregations.BatterySample
import md.thomas.openoura.data.Device
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import java.time.LocalDateTime
import java.time.ZoneId

internal object RingTestFixtures {

    val UTC: ZoneId = ZoneId.of("UTC")
    val NEW_YORK: ZoneId = ZoneId.of("America/New_York")

    fun epochSec(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0, zone: ZoneId = UTC): Long =
        LocalDateTime.of(year, month, day, hour, minute).atZone(zone).toEpochSecond()

    fun ev(
        ds: Long,
        tag: Int,
        cu: Long,
        json: JsonObject? = buildJsonObject {},
        body: ByteArray? = null,
    ): EventStore.Ev = EventStore.Ev(ds = ds, tag = tag, json = json, cu = cu, body = body)

    fun timeSyncEv(ds: Long, unixTime: Long, cu: Long = unixTime, source: String? = null): EventStore.Ev =
        ev(
            ds = ds,
            tag = TAG_TIME_SYNC,
            cu = cu,
            json = buildJsonObject {
                put("unix_time", unixTime)
                if (source != null) put("source", source)
            },
        )

    fun rtcBeaconEv(ds: Long, unixTime: Long, cu: Long = unixTime, trailer: Int = 502): EventStore.Ev =
        ev(
            ds = ds,
            tag = TAG_RTC_BEACON,
            cu = cu,
            json = buildJsonObject {
                put("unix_time", unixTime)
                put("trailer", trailer)
            },
        )

    fun ringStartEv(
        ds: Long,
        cu: Long,
        fw: String = "2.1.25",
        bootloader: String = "1.0.4",
        api: String = "2.1.0",
        reason: Long = 4L,
    ): EventStore.Ev = ev(
        ds = ds,
        tag = TAG_RING_START,
        cu = cu,
        json = buildJsonObject {
            put("reason", reason)
            put("firmware_version", fw)
            put("bootloader_version", bootloader)
            put("api_version", api)
        },
    )

    fun rawRingStartBody(
        reason: Long,
        fw: Triple<Int, Int, Int>,
        bootloader: Triple<Int, Int, Int>,
        api: Triple<Int, Int, Int>,
    ): ByteArray = byteArrayOf(
        (reason and 0xFF).toByte(),
        ((reason shr 8) and 0xFF).toByte(),
        ((reason shr 16) and 0xFF).toByte(),
        ((reason shr 24) and 0xFF).toByte(),
        0x38.toByte(),
        fw.first.toByte(), fw.second.toByte(), fw.third.toByte(),
        bootloader.first.toByte(), bootloader.second.toByte(), bootloader.third.toByte(),
        api.first.toByte(), api.second.toByte(), api.third.toByte(),
    )

    fun ppgEv(
        ds: Long,
        cu: Long,
        ibis: List<Double>,
        qualities: List<Int>? = null,
    ): EventStore.Ev = ev(
        ds = ds,
        tag = TAG_GREEN_IBI_QUALITY,
        cu = cu,
        json = buildJsonObject {
            put("ibi_ms", JsonArray(ibis.map { JsonPrimitive(it) }))
            if (qualities != null) {
                put("quality", JsonArray(qualities.map { JsonPrimitive(it) }))
            }
        },
    )

    fun featureSessionEv(
        ds: Long,
        cu: Long,
        featureId: Int,
        sessionStatus: Int,
        statusName: String? = null,
        value: Long? = null,
    ): EventStore.Ev = ev(
        ds = ds,
        tag = TAG_FEATURE_SESSION,
        cu = cu,
        json = buildJsonObject {
            put("feature_id", featureId)
            put("session_status", sessionStatus)
            if (statusName != null) put("status_name", statusName)
            if (value != null) put("value", value)
        },
    )

    fun wearEv(ds: Long, cu: Long, state: Int, text: String = "374"): EventStore.Ev = ev(
        ds = ds,
        tag = TAG_WEAR_EVENT,
        cu = cu,
        json = buildJsonObject {
            put("state", state)
            put("text", text)
        },
    )

    fun stateChangeEv(ds: Long, cu: Long, state: Int, text: String): EventStore.Ev = ev(
        ds = ds,
        tag = TAG_STATE_CHANGE,
        cu = cu,
        json = buildJsonObject {
            put("state", state)
            put("text", text)
        },
    )

    fun bleEv(ds: Long, cu: Long, subtype: Int = 1): EventStore.Ev = ev(
        ds = ds,
        tag = TAG_BLE_CONNECTION,
        cu = cu,
        json = buildJsonObject {
            put("kind", "ble_connection_ind")
            put("subtype", subtype)
            put("raw", "010203")
        },
    )

    fun selfTestEv(ds: Long, cu: Long, subtype: Int): EventStore.Ev = ev(
        ds = ds,
        tag = TAG_SELF_TEST_DATA,
        cu = cu,
        json = buildJsonObject {
            put("kind", "self_test_data")
            put("subtype", subtype)
            put("raw", "%02x0000".format(subtype))
        },
    )

    fun summaryWithDevice(
        serial: String? = "RING5-TEST",
        firmware: String? = "2.1.25",
        batteryPct: Int? = 66,
        daysOfData: Double? = null,
        nights: List<NightRow> = emptyList(),
    ): Summary = Summary(
        device = Device(
            serial = serial,
            firmware = firmware,
            batteryPct = batteryPct,
            daysOfData = daysOfData,
            nights = nights.size,
        ),
        nights = nights,
    )

    fun battery(unixSec: Long, pct: Int, voltageMv: Int? = null): BatterySample =
        BatterySample(unixSec = unixSec, pct = pct, voltageMv = voltageMv)
}
