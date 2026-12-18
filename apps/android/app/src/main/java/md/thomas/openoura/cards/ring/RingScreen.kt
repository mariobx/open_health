package md.thomas.openoura.cards.ring

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DomainCardEntry
import md.thomas.openoura.cards.core.DomainScreen
import java.time.ZoneId

private const val SECTION_POWER = "Power"
private const val SECTION_SENSORS = "Sensors"
private const val SECTION_COVERAGE = "Coverage"
private const val SECTION_SYSTEM = "System"

private val RING_SECTIONS = listOf(
    SECTION_POWER,
    SECTION_SENSORS,
    SECTION_COVERAGE,
    SECTION_SYSTEM,
)

private data class RingDomainBundle(
    val batteryDrain: RingBatteryDrainModel,
    val chargeCycles: ChargeCyclesSummary,
    val batteryVoltage: BatteryVoltageSummary,
    val sensorStreams: RingSensorStreamSummary,
    val ppgQuality: PpgSignalQualitySummary,
    val featureSessions: FeatureSessionsSummary,
    val wearState: WearStateTimelineSummary,
    val hourlyCoverage: HourlyCoverageSummary,
    val storageInventory: StorageInventorySummary,
    val bleSync: BleSyncCadenceSummary,
    val rtcClock: RtcClockHealthSummary,
    val hardware: HardwareDiagnosticsSummary,
)

/**
 * Ring & Data domain screen: power, sensor pipeline, wear/coverage, and sync/clock/firmware
 * telemetry. Keeps the exact router signature required by [md.thomas.openoura.cards.DomainRouter].
 */
@Composable
fun RingScreen(ctx: CardContext, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val zone = ZoneId.systemDefault()
    val bundle = remember(ctx, zone) {
        val unixOf: (md.thomas.openoura.data.EventStore.Ev) -> Long? = { ev -> ctx.unixOf(ev) }
        RingDomainBundle(
            batteryDrain = computeRingBatteryCard(ctx.telemetry.batterySamples),
            chargeCycles = computeChargeCycles(ctx.telemetry.batterySamples, ctx.nowUnix),
            batteryVoltage = computeBatteryVoltageCurve(ctx.telemetry.batterySamples),
            sensorStreams = buildRingSensorStreams(ctx.quickRaw, ctx.events),
            ppgQuality = computePpgSignalQuality(ctx.events, unixOf, zone),
            featureSessions = computeFeatureSessions(ctx.events, unixOf),
            wearState = computeWearAndStateTimeline(ctx.events, unixOf, ctx.nowUnix, zone),
            hourlyCoverage = computeHourlyCoverageHeatmap(ctx.events, unixOf, zone),
            storageInventory = computeStorageInventory(
                summary = ctx.summary,
                livePulse = ctx.livePulse,
                quickRaw = ctx.quickRaw,
                events = ctx.events,
                unixOf = unixOf,
                zoneId = zone,
            ),
            bleSync = computeBleSyncCadence(ctx.events, unixOf, ctx.livePulse, ctx.nowUnix, zone),
            rtcClock = computeRtcClockHealth(ctx.events, ctx.ringClock),
            hardware = computeHardwareDiagnostics(ctx.summary, ctx.quickRaw, ctx.events, unixOf),
        )
    }

    val cards = remember(bundle) {
        listOf(
            DomainCardEntry("ring_battery_drain", SECTION_POWER) {
                BatteryDrainDomainCard(bundle.batteryDrain)
            },
            DomainCardEntry("ring_charge_cycles", SECTION_POWER) {
                ChargeCyclesDomainCard(bundle.chargeCycles)
            },
            DomainCardEntry("ring_battery_voltage", SECTION_POWER) {
                BatteryVoltageDomainCard(bundle.batteryVoltage)
            },
            DomainCardEntry("ring_sensor_streams", SECTION_SENSORS) {
                SensorStreamsDomainCard(bundle.sensorStreams)
            },
            DomainCardEntry("ring_ppg_quality", SECTION_SENSORS) {
                PpgSignalQualityDomainCard(bundle.ppgQuality)
            },
            DomainCardEntry("ring_feature_sessions", SECTION_SENSORS) {
                FeatureSessionsDomainCard(bundle.featureSessions)
            },
            DomainCardEntry("ring_wear_state", SECTION_COVERAGE) {
                WearStateDomainCard(bundle.wearState)
            },
            DomainCardEntry("ring_hourly_coverage", SECTION_COVERAGE) {
                HourlyCoverageDomainCard(bundle.hourlyCoverage)
            },
            DomainCardEntry("ring_storage_inventory", SECTION_COVERAGE) {
                StorageInventoryDomainCard(bundle.storageInventory)
            },
            DomainCardEntry("ring_ble_sync", SECTION_SYSTEM) {
                BleSyncCadenceDomainCard(bundle.bleSync)
            },
            DomainCardEntry("ring_rtc_clock", SECTION_SYSTEM) {
                RtcClockHealthDomainCard(bundle.rtcClock)
            },
            DomainCardEntry("ring_hardware_diagnostics", SECTION_SYSTEM) {
                HardwareDiagnosticsDomainCard(bundle.hardware)
            },
        )
    }

    DomainScreen(
        domain = DataDomain.RING,
        sections = RING_SECTIONS,
        cards = cards,
        onBack = onBack,
        modifier = modifier,
    )
}
