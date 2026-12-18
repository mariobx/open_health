package md.thomas.openoura.cards.recovery

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.EventStore
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class RecoveryVisualEngineTest {

    private val utc = ZoneOffset.UTC

    // ── Widget 1: Biometric Balance Radar ───────────────────────────────────────────────────

    @Test
    fun biometricRadar_emptyAndTooFewNights_returnsNeedsData() {
        val empty = computeBiometricRadar(Summary())
        assertTrue(empty.state is CardState.NeedsData)
        assertEquals(0, empty.validNights)
        assertTrue(empty.axes.isEmpty())

        val twoNights = Summary(
            nights = RecoveryTestFixtures.nightsSequence(2),
        )
        val res2 = computeBiometricRadar(twoNights)
        assertTrue(res2.state is CardState.NeedsData)
        assertEquals(2, (res2.state as CardState.NeedsData).have)
        assertEquals(BIOMETRIC_RADAR_MIN_NIGHTS, (res2.state as CardState.NeedsData).need)
    }

    @Test
    fun biometricRadar_allSixAxes_polarityAndOutwardMapping() {
        val start = LocalDate.of(2026, 3, 1)
        val nights = (0 until 14).map { i ->
            val d = start.plusDays(i.toLong())
            val isLatest = i == 13
            NightRow(
                date = d.toString(),
                ymd = d.toString(),
                start = "01:00",
                end = "08:30",
                inBedH = if (isLatest) 8.5 else 7.2 + (i % 3) * 0.2,
                hrvMs = if (isLatest) 82.0 else 55.0 + (i % 3) * 3.0,
                rhr = if (isLatest) 46.0 else 54.0 + (i % 3) * 1.0,
                skinTemp = if (isLatest) 36.40 else 36.38 + (i % 2) * 0.04,
                efficiency = if (isLatest) 94.0 else 86.0 + (i % 3) * 1.0,
            )
        }
        val act = RecoveryTestFixtures.dailyActivity(
            count = 14,
            startDate = start,
            stepsAt = { i -> if (i == 12) 9500.0 else 7500.0 + (i % 3) * 400.0 },
        )

        val result = computeBiometricRadar(Summary(nights = nights, activityDaily = act))
        assertEquals(CardState.Ready, result.state)
        assertEquals(6, result.axes.size)
        assertFalse(result.strainAlert)
        assertNotNull(result.balanceScorePct)
        assertTrue(result.balanceScorePct!! > 60.0)

        // Higher HRV and lower RHR both map outward (> 0.50 baseline ring).
        val hrvAxis = result.axes.first { it.kind == RadarAxisKind.HRV }
        val rhrAxis = result.axes.first { it.kind == RadarAxisKind.RHR }
        assertTrue("HRV radial should be above baseline: ${hrvAxis.radial}", hrvAxis.radial > 0.65)
        assertTrue("Lower RHR should map outward: ${rhrAxis.radial}", rhrAxis.radial > 0.65)
        assertEquals(RadarAxisTier.STRONG, hrvAxis.tier)
        assertEquals(RadarAxisTier.STRONG, rhrAxis.tier)
    }

    @Test
    fun biometricRadar_gracefullyCollapsesToFourAxesWhenEfficiencyAndActivityMissing() {
        val start = LocalDate.of(2026, 3, 1)
        val nights = (0 until 6).map { i ->
            val d = start.plusDays(i.toLong())
            NightRow(
                date = d.toString(),
                ymd = d.toString(),
                start = "01:00",
                end = "08:00",
                inBedH = 7.5,
                hrvMs = 60.0,
                rhr = 52.0,
                skinTemp = 36.5,
                efficiency = null,
            )
        }
        val result = computeBiometricRadar(Summary(nights = nights))
        assertEquals(CardState.Ready, result.state)
        assertEquals(4, result.axes.size)
        assertTrue(result.axes.all { it.radial.isFinite() && it.radial in 0.08..0.98 })
    }

    @Test
    fun biometricRadar_nanInfinityAndFeverTemp_triggersStrainAlertSafely() {
        val start = LocalDate.of(2026, 3, 1)
        val nights = (0 until 10).map { i ->
            val d = start.plusDays(i.toLong())
            val isLatest = i == 9
            NightRow(
                date = d.toString(),
                ymd = d.toString(),
                start = "01:00",
                end = "08:00",
                inBedH = if (isLatest) 5.0 else 7.8,
                hrvMs = if (isLatest) 28.0 else 65.0,
                rhr = if (isLatest) 68.0 else 50.0,
                skinTemp = if (isLatest) 37.9 else 36.4,
                efficiency = if (i == 4) Double.NaN else 88.0,
            )
        }
        val result = computeBiometricRadar(Summary(nights = nights))
        assertEquals(CardState.Ready, result.state)
        assertTrue(result.strainAlert)
        assertTrue(result.axes.all { it.radial.isFinite() && it.zScore.isFinite() })
    }

    @Test
    fun biometricRadar_multiYearHistory_computesCleanly() {
        val start = LocalDate.of(2023, 1, 1)
        val nights = (0 until 1000).map { i ->
            val d = start.plusDays(i.toLong())
            NightRow(
                date = d.toString(),
                ymd = d.toString(),
                start = "01:00",
                end = "08:30",
                inBedH = 7.5 + (i % 5) * 0.15,
                hrvMs = 58.0 + (i % 7) * 2.5,
                rhr = 51.0 + (i % 4) * 1.0,
                skinTemp = 36.4 + (i % 3) * 0.05,
                efficiency = 88.0 + (i % 4),
            )
        }
        val result = computeBiometricRadar(Summary(nights = nights))
        assertEquals(CardState.Ready, result.state)
        assertEquals(1000, result.validNights)
        assertEquals(5, result.axes.size)
    }

    // ── Widget 2: Daytime Restorative State Ribbon (Day-1 Live) ─────────────────────────────

    @Test
    fun restorativeRibbon_emptyContext_returnsNeedsData() {
        val res = computeDaytimeRestorativeRibbon(CardContext(summary = Summary()), utc)
        assertTrue(res.state is CardState.NeedsData)
        assertTrue(res.buckets.isEmpty())
    }

    @Test
    fun restorativeRibbon_dayOneLiveRawEvents_separatesRestoredExerciseAndHighLoad() {
        // Day 1 with ZERO completed nights, only raw ring events across 8 x 15-minute waking buckets!
        val dayStartUnix = LocalDate.of(2026, 6, 10).atStartOfDay(utc).toEpochSecond()
        val nowUnix = dayStartUnix + 16 * 3600L

        val events = ArrayList<EventStore.Ev>()
        events.add(
            EventStore.Ev(
                ds = 10_000L,
                tag = 66,
                json = buildJsonObject { put("unix_time", dayStartUnix + 8 * 3600L) },
                cu = nowUnix,
                body = ByteArray(0),
            )
        )

        // 8 slots starting at 08:00:
        // Slots 0..2: calm restored (low HR 56, high RMSSD ~65ms, sedentary MET 1.1)
        // Slots 3..4: active run (high HR 138, high MET 6.5 -> MUST stay Engaged, never High Load!)
        // Slots 5..7: seated psychological stress (high HR 96, low RMSSD ~14ms, cool finger temp 31.5C, MET 1.1 -> High Load!)
        for (slotOffset in 0 until 8) {
            val secFrom8 = slotOffset * 900L
            val ds = 10_000L + secFrom8 * 10L
            val (hr, ibis, met, tempC) = when (slotOffset) {
                in 0..2 -> Quad(
                    56.0,
                    listOf(1020.0, 1090.0, 1015.0, 1085.0, 1010.0, 1095.0, 1020.0, 1090.0),
                    1.1,
                    35.2,
                )
                in 3..4 -> Quad(
                    138.0,
                    listOf(435.0, 440.0, 432.0, 438.0, 434.0, 440.0, 436.0, 439.0),
                    6.5,
                    34.8,
                )
                else -> Quad(
                    96.0,
                    listOf(625.0, 632.0, 622.0, 635.0, 620.0, 631.0, 624.0, 633.0),
                    1.1,
                    31.5,
                )
            }
            events.add(
                EventStore.Ev(
                    ds = ds,
                    tag = 128,
                    json = buildJsonObject {
                        putJsonArray("hr_bpm") { add(JsonPrimitive(hr)) }
                        putJsonArray("ibi_ms") { for (v in ibis) add(JsonPrimitive(v)) }
                    },
                    cu = nowUnix,
                    body = ByteArray(0),
                )
            )
            events.add(
                EventStore.Ev(
                    ds = ds,
                    tag = 80,
                    json = buildJsonObject {
                        putJsonArray("met") { repeat(10) { add(JsonPrimitive(met)) } }
                    },
                    cu = nowUnix,
                    body = ByteArray(0),
                )
            )
            events.add(
                EventStore.Ev(
                    ds = ds,
                    tag = 70,
                    json = buildJsonObject {
                        putJsonArray("temps_c") {
                            add(JsonPrimitive(tempC))
                            add(JsonPrimitive(tempC - 2.0))
                        }
                    },
                    cu = nowUnix,
                    body = ByteArray(0),
                )
            )
        }

        val ctx = CardContext(summary = Summary(), events = events, nowUnix = nowUnix)
        val res = computeDaytimeRestorativeRibbon(ctx, utc)

        assertEquals(CardState.Ready, res.state)
        assertTrue(res.isToday)
        assertEquals(8, res.buckets.size)
        assertEquals(120, res.totalObservedMin)

        // Slots 0..2 should be calm/restored
        assertTrue(res.buckets[0].zone == RestorativeZone.RESTORED || res.buckets[0].zone == RestorativeZone.RELAXED)
        // Exercise slots 3..4 MUST be classified as ENGAGED (isActiveMovement = true), never HIGH_LOAD!
        assertEquals(RestorativeZone.ENGAGED, res.buckets[3].zone)
        assertTrue(res.buckets[3].isActiveMovement)
        assertEquals(RestorativeZone.ENGAGED, res.buckets[4].zone)
        // Seated stress slots 5..7 should score HIGH_LOAD
        assertEquals(RestorativeZone.HIGH_LOAD, res.buckets[5].zone)
        assertTrue(res.highLoadMin >= 45)
        assertTrue(res.buckets.all { it.arousalScore.isFinite() && it.arousalScore in 4.0..96.0 })
    }

    @Test
    fun restorativeRibbon_excludesOvernightSleepIntervals() {
        val day = LocalDate.of(2026, 6, 10)
        val dayStartUnix = day.atStartOfDay(utc).toEpochSecond()
        val nowUnix = dayStartUnix + 18 * 3600L

        val night = NightRow(
            date = day.toString(),
            ymd = day.toString(),
            start = "00:30",
            end = "07:30",
            inBedH = 7.0,
            rhr = 52.0,
            hrvMs = 60.0,
        )

        val hourlyJson = buildString {
            append("""{"bins":[""")
            val hours = listOf(2, 3, 4, 9, 10, 11, 12, 13, 14)
            hours.forEachIndexed { idx, h ->
                if (idx > 0) append(",")
                append("""{"ymd":"$day","hour":$h,"median":${60 + h}}""")
            }
            append("""]}""")
        }

        val ctx = CardContext(
            summary = Summary(nights = listOf(night)),
            hourlyHrRaw = hourlyJson,
            nowUnix = nowUnix,
        )
        val res = computeDaytimeRestorativeRibbon(ctx, utc)
        assertEquals(CardState.Ready, res.state)
        assertEquals(6, res.buckets.size)
        // Hours 2, 3, 4 fell inside 00:30..07:30 sleep window and must be excluded!
        assertTrue(res.buckets.all { it.startHour >= 8.0 })
    }

    // ── Widget 3: Training Zone Quadrant Trail ──────────────────────────────────────────────

    @Test
    fun trainingQuadrant_fewerThanFivePairedDays_returnsNeedsData() {
        val summary = Summary(
            nights = RecoveryTestFixtures.nightsSequence(4),
            activityDaily = RecoveryTestFixtures.dailyActivity(4),
        )
        val res = computeTrainingQuadrantTrail(summary)
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(4, res.pairedDays)
    }

    @Test
    fun trainingQuadrant_detectsOverreachAndPrimedZonesAndCapsTrailAt14() {
        val start = LocalDate.of(2026, 1, 1)
        val totalDays = 30
        val nights = RecoveryTestFixtures.nightsSequence(
            count = totalDays,
            startDate = start,
            hrvAt = { i ->
                when {
                    i >= 27 -> 34.0 // sharp HRV drop -> low recovery
                    else -> 62.0 + (i % 3) * 2.0
                }
            },
            rhrAt = { i ->
                when {
                    i >= 27 -> 62.0 // elevated RHR -> low recovery
                    else -> 51.0 + (i % 2) * 1.0
                }
            },
        )
        val act = RecoveryTestFixtures.dailyActivity(
            count = totalDays,
            startDate = start,
            activeKcalAt = { i ->
                when {
                    i >= 27 -> 1150.0 // heavy load spike -> high strain
                    else -> 460.0 + (i % 4) * 30.0
                }
            },
        )

        val overreachRes = computeTrainingQuadrantTrail(Summary(nights = nights, activityDaily = act))
        assertEquals(CardState.Ready, overreachRes.state)
        assertEquals(14, overreachRes.trail.size)
        assertEquals(TrainingZone.OVERREACH, overreachRes.latestZone)
        assertTrue(overreachRes.trail.last().strainZ > 0.5)
        assertTrue(overreachRes.trail.last().recoveryZ < -0.5)
        assertNotNull(overreachRes.driftStrain7d)
        assertNotNull(overreachRes.driftRecovery7d)

        // Now flip final 3 days to taper (low load) + high recovery -> PRIMED
        val primedNights = RecoveryTestFixtures.nightsSequence(
            count = totalDays,
            startDate = start,
            hrvAt = { i -> if (i >= 27) 88.0 else 60.0 + (i % 3) * 2.0 },
            rhrAt = { i -> if (i >= 27) 46.0 else 53.0 + (i % 2) * 1.0 },
        )
        val primedAct = RecoveryTestFixtures.dailyActivity(
            count = totalDays,
            startDate = start,
            activeKcalAt = { i -> if (i >= 27) 180.0 else 550.0 + (i % 4) * 30.0 },
        )
        val primedRes = computeTrainingQuadrantTrail(Summary(nights = primedNights, activityDaily = primedAct))
        assertEquals(CardState.Ready, primedRes.state)
        assertEquals(TrainingZone.PRIMED, primedRes.latestZone)
    }

    @Test
    fun trainingQuadrant_constantFlatLoadAndMultiYear_hasNoNaN() {
        val start = LocalDate.of(2023, 1, 1)
        val nights = RecoveryTestFixtures.nightsSequence(
            count = 900,
            startDate = start,
            hrvAt = { 60.0 },
            rhrAt = { 52.0 },
        )
        val act = RecoveryTestFixtures.dailyActivity(
            count = 900,
            startDate = start,
            activeKcalAt = { 500.0 },
        )
        val res = computeTrainingQuadrantTrail(Summary(nights = nights, activityDaily = act))
        assertEquals(CardState.Ready, res.state)
        assertEquals(14, res.trail.size)
        assertEquals(900, res.pairedDays)
        assertTrue(res.trail.all { it.strainZ.isFinite() && it.recoveryZ.isFinite() })
    }

    private data class Quad(val hr: Double, val ibis: List<Double>, val met: Double, val tempC: Double)
}
