package md.thomas.openoura.cards.ring

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DomainCardEntry
import md.thomas.openoura.cards.core.DomainScreen
import md.thomas.openoura.data.EventStore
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

/** Builds all 12 Ring & Data domain card entries lazily (each card computes only when composed). */
fun buildRingCardEntries(ctx: CardContext): List<DomainCardEntry> {
    val unixOf: (EventStore.Ev) -> Long? = { ev -> ctx.unixOf(ev) }
    return listOf(
        DomainCardEntry("ring_battery_drain", SECTION_POWER) {
            BatteryDrainDomainCard(remember(ctx.telemetry.batterySamples) { computeRingBatteryCard(ctx.telemetry.batterySamples) })
        },
        DomainCardEntry("ring_charge_cycles", SECTION_POWER) {
            ChargeCyclesDomainCard(remember(ctx.telemetry.batterySamples, ctx.nowUnix) { computeChargeCycles(ctx.telemetry.batterySamples, ctx.nowUnix) })
        },
        DomainCardEntry("ring_battery_voltage", SECTION_POWER) {
            BatteryVoltageDomainCard(remember(ctx.telemetry.batterySamples) { computeBatteryVoltageCurve(ctx.telemetry.batterySamples) })
        },
        DomainCardEntry("ring_sensor_streams", SECTION_SENSORS) {
            SensorStreamsDomainCard(remember(ctx.quickRaw, ctx.events) { buildRingSensorStreams(ctx.quickRaw, ctx.events) })
        },
        DomainCardEntry("ring_ppg_quality", SECTION_SENSORS) {
            val zone = remember { ZoneId.systemDefault() }
            PpgSignalQualityDomainCard(remember(ctx.events, zone) { computePpgSignalQuality(ctx.events, unixOf, zone) })
        },
        DomainCardEntry("ring_feature_sessions", SECTION_SENSORS) {
            FeatureSessionsDomainCard(remember(ctx.events) { computeFeatureSessions(ctx.events, unixOf) })
        },
        DomainCardEntry("ring_wear_state", SECTION_COVERAGE) {
            val zone = remember { ZoneId.systemDefault() }
            WearStateDomainCard(remember(ctx.events, ctx.nowUnix, zone) { computeWearAndStateTimeline(ctx.events, unixOf, ctx.nowUnix, zone) })
        },
        DomainCardEntry("ring_hourly_coverage", SECTION_COVERAGE) {
            val zone = remember { ZoneId.systemDefault() }
            HourlyCoverageDomainCard(remember(ctx.events, zone) { computeHourlyCoverageHeatmap(ctx.events, unixOf, zone) })
        },
        DomainCardEntry("ring_storage_inventory", SECTION_COVERAGE) {
            val zone = remember { ZoneId.systemDefault() }
            StorageInventoryDomainCard(
                remember(ctx.summary, ctx.livePulse, ctx.quickRaw, ctx.events, zone) {
                    computeStorageInventory(
                        summary = ctx.summary,
                        livePulse = ctx.livePulse,
                        quickRaw = ctx.quickRaw,
                        events = ctx.events,
                        unixOf = unixOf,
                        zoneId = zone,
                    )
                }
            )
        },
        DomainCardEntry("ring_ble_sync", SECTION_SYSTEM) {
            val zone = remember { ZoneId.systemDefault() }
            BleSyncCadenceDomainCard(remember(ctx.events, ctx.livePulse, ctx.nowUnix, zone) { computeBleSyncCadence(ctx.events, unixOf, ctx.livePulse, ctx.nowUnix, zone) })
        },
        DomainCardEntry("ring_rtc_clock", SECTION_SYSTEM) {
            RtcClockHealthDomainCard(remember(ctx.events) { computeRtcClockHealth(ctx.events, ctx.ringClock) })
        },
        DomainCardEntry("ring_hardware_diagnostics", SECTION_SYSTEM) {
            HardwareDiagnosticsDomainCard(remember(ctx.summary, ctx.quickRaw, ctx.events) { computeHardwareDiagnostics(ctx.summary, ctx.quickRaw, ctx.events, unixOf) })
        },
    )
}

/**
 * Ring & Data domain screen: power, sensor pipeline, wear/coverage, and sync/clock/firmware
 * telemetry. Keeps the exact router signature required by [md.thomas.openoura.cards.DomainRouter].
 */
@Composable
fun RingScreen(ctx: CardContext, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val cards = remember(ctx) { buildRingCardEntries(ctx) }
    DomainScreen(
        domain = DataDomain.RING,
        sections = RING_SECTIONS,
        cards = cards,
        onBack = onBack,
        modifier = modifier,
    )
}
