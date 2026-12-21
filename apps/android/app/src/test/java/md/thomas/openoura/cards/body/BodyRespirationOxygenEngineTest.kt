package md.thomas.openoura.cards.body

import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.cards.core.DataTrustLevel
import md.thomas.openoura.cards.core.WidgetMetadataBatchB
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.sqrt

class BodyRespirationOxygenEngineTest {

    // ── 6. Nocturnal Respiratory Rate & Personal Baseline ───────────────────────────────────

    @Test
    fun respiratoryRateGatesBelowThreeNights() {
        val d0 = LocalDate.of(2026, 6, 1)
        val nights = listOf(
            BodyTestFixtures.night(d0, breathRate = 15.0),
            BodyTestFixtures.night(d0.plusDays(1), breathRate = 15.4),
        )
        val res = computeRespiratoryRate(BodyTestFixtures.summary(nights))
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(2, (res.state as CardState.NeedsData).have)
        assertEquals(3, (res.state as CardState.NeedsData).need)
    }

    @Test
    fun respiratoryRateComputesExactCausalBaselineAndAdultBandStatus() {
        val d0 = LocalDate.of(2026, 6, 1)
        val rates = listOf(14.0, 15.0, 14.5, 15.5, 15.0)
        val nights = rates.mapIndexed { i, rr ->
            BodyTestFixtures.night(d0.plusDays(i.toLong()), breathRate = rr)
        }
        val res = computeRespiratoryRate(BodyTestFixtures.summary(nights))

        assertEquals(CardState.Ready, res.state)
        assertEquals(5, res.validNights)
        assertEquals(15.0, res.latestRpm!!, 1e-9)
        // Prior 4 nights: [14.0, 14.5, 15.0, 15.5] -> exact median = 14.75
        assertEquals(14.75, res.causalBaselineRpm!!, 1e-9)
        assertEquals(0.25, res.deltaFromBaselineRpm!!, 1e-9)
        assertEquals(14.0, res.minRpm!!, 1e-9)
        assertEquals(15.5, res.maxRpm!!, 1e-9)
        assertEquals(true, res.inAdultBand)
        assertEquals("within usual range", res.status)
    }

    @Test
    fun respiratoryRateFlagsPersonalShiftAndOutsideAdultBand() {
        val d0 = LocalDate.of(2026, 6, 1)
        val elevatedVsPersonal = listOf(14.0, 14.2, 14.1, 16.0).mapIndexed { i, rr ->
            BodyTestFixtures.night(d0.plusDays(i.toLong()), breathRate = rr)
        }
        val resPersonal = computeRespiratoryRate(BodyTestFixtures.summary(elevatedVsPersonal))
        assertEquals(CardState.Ready, resPersonal.state)
        assertEquals(true, resPersonal.inAdultBand)
        assertEquals(1.9, resPersonal.deltaFromBaselineRpm!!, 1e-9)
        assertEquals("above personal baseline", resPersonal.status)

        val outsideAdult = listOf(15.0, 15.2, 21.5).mapIndexed { i, rr ->
            BodyTestFixtures.night(d0.plusDays(i.toLong()), breathRate = rr)
        }
        val resAdult = computeRespiratoryRate(BodyTestFixtures.summary(outsideAdult))
        assertEquals(false, resAdult.inAdultBand)
        assertEquals("outside typical adult range", resAdult.status)
    }

    @Test
    fun respiratoryRateFiltersOutOfRangeAndNonFiniteValues() {
        val d0 = LocalDate.of(2026, 6, 1)
        val nights = listOf(
            BodyTestFixtures.night(d0, breathRate = 3.0),        // < 6 -> rejected
            BodyTestFixtures.night(d0.plusDays(1), breathRate = 55.0), // > 40 -> rejected
            BodyTestFixtures.night(d0.plusDays(2), breathRate = Double.NaN),
            BodyTestFixtures.night(d0.plusDays(3), breathRate = 15.0),
            BodyTestFixtures.night(d0.plusDays(4), breathRate = 15.2),
            BodyTestFixtures.night(d0.plusDays(5), breathRate = 15.4),
        )
        val res = computeRespiratoryRate(BodyTestFixtures.summary(nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.validNights)
        assertEquals(15.4, res.latestRpm!!, 1e-9)
    }

    // ── 7. Respiratory Rate Stability & Variability ─────────────────────────────────────────

    @Test
    fun respiratoryStabilityGatesBelowFiveNights() {
        val d0 = LocalDate.of(2026, 6, 1)
        val nights = (0 until 4).map { i -> BodyTestFixtures.night(d0.plusDays(i.toLong()), breathRate = 15.0) }
        val res = computeRespiratoryStability(BodyTestFixtures.summary(nights))
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(4, (res.state as CardState.NeedsData).have)
        assertEquals(5, (res.state as CardState.NeedsData).need)
    }

    @Test
    fun respiratoryStabilityComputesExactSdIqrCvAndSteadyStatus() {
        val d0 = LocalDate.of(2026, 6, 1)
        // [14.8, 15.0, 15.0, 15.2, 15.0] -> mean=15.0, sumSq=0.08, sd=sqrt(0.02), IQR=0.0
        val vals = listOf(14.8, 15.0, 15.0, 15.2, 15.0)
        val nights = vals.mapIndexed { i, rr -> BodyTestFixtures.night(d0.plusDays(i.toLong()), breathRate = rr) }
        val res = computeRespiratoryStability(BodyTestFixtures.summary(nights))

        assertEquals(CardState.Ready, res.state)
        assertEquals(15.0, res.meanRpm!!, 1e-9)
        val expectedSd = sqrt(0.08 / 4.0)
        assertEquals(expectedSd, res.sdRpm!!, 1e-9)
        assertEquals(0.0, res.iqrRpm!!, 1e-9)
        assertEquals((expectedSd / 15.0) * 100.0, res.cvPct!!, 1e-9)
        assertFalse(res.sustainedShift)
        assertEquals("very steady", res.status)
        assertEquals(4, res.deltaBars.size) // nights 2..5 have causal priors
    }

    @Test
    fun respiratoryStabilityFlagsSustainedUpwardShiftOf1Point5OrMore() {
        val d0 = LocalDate.of(2026, 6, 1)
        // 5 baseline nights around 14.0 br/min, then 3 elevated nights around 16.0 br/min (+2.0 shift)
        val vals = listOf(14.0, 13.9, 14.1, 14.0, 14.0, 15.8, 16.0, 16.2)
        val nights = vals.mapIndexed { i, rr -> BodyTestFixtures.night(d0.plusDays(i.toLong()), breathRate = rr) }
        val res = computeRespiratoryStability(BodyTestFixtures.summary(nights))

        assertEquals(CardState.Ready, res.state)
        // Prior median before last 3 nights is 14.0; last 3 mean is 16.0 -> shift == +2.0
        assertEquals(2.0, res.recent3NightShiftRpm!!, 1e-9)
        assertTrue(res.sustainedShift)
        assertEquals("shifted above usual", res.status)
    }

    @Test
    fun respiratoryStabilityHandlesConstantSeriesWithoutNaN() {
        val d0 = LocalDate.of(2026, 6, 1)
        val nights = (0 until 5).map { i -> BodyTestFixtures.night(d0.plusDays(i.toLong()), breathRate = 16.0) }
        val res = computeRespiratoryStability(BodyTestFixtures.summary(nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(0.0, res.sdRpm!!, 1e-9)
        assertEquals(0.0, res.iqrRpm!!, 1e-9)
        assertEquals(0.0, res.cvPct!!, 1e-9)
        assertEquals(0.0, res.recent3NightShiftRpm!!, 1e-9)
        assertEquals("very steady", res.status)
    }

    // ── 8. Nightly Blood Oxygen (SpO2) Mean, Nadir & Time-in-Band ───────────────────────────

    @Test
    fun bloodOxygenEmptyGatesAtOneNight() {
        val res = computeBloodOxygenSummary(BodyTestFixtures.summary(emptyList()))
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(0, (res.state as CardState.NeedsData).have)
        assertEquals(1, (res.state as CardState.NeedsData).need)
    }

    @Test
    fun bloodOxygenComputesMeanNadirBandSharesAndPersonalMedian() {
        val d0 = LocalDate.of(2026, 6, 1)
        // Latest night series (10 samples): 7 >= 95%, 2 in [90,95), 1 < 90% (89%) -> 70% >=95%, 10% T90, min 89%
        val latestSeries = listOf(98.0, 97.0, 97.0, 96.0, 96.0, 95.0, 95.0, 93.0, 92.0, 89.0)
        val nights = listOf(
            BodyTestFixtures.night(d0, spo2Mean = 97.0),
            BodyTestFixtures.night(d0.plusDays(1), spo2Mean = 98.0),
            BodyTestFixtures.night(d0.plusDays(2), spo2Mean = 96.0, spo2Series = latestSeries),
        )
        val res = computeBloodOxygenSummary(BodyTestFixtures.summary(nights))

        assertEquals(CardState.Ready, res.state)
        assertEquals(3, res.validNights)
        assertEquals(96.0, res.latestMeanPct!!, 1e-9)
        assertEquals(89.0, res.latestMinPct!!, 1e-9)
        assertEquals(97.0, res.personalMedianPct!!, 1e-9)
        assertEquals(70.0, res.latestPctAtOrAbove95!!, 1e-9)
        assertEquals(10.0, res.latestT90Pct!!, 1e-9)
        assertEquals("typical nocturnal range", res.status)
    }

    @Test
    fun bloodOxygenFallsBackToSeriesMeanAndFiltersOutOfBounds() {
        val d0 = LocalDate.of(2026, 6, 1)
        val nights = listOf(
            // spo2Mean is null, series contains invalid 0% and 105% readings alongside valid 94%, 92%
            BodyTestFixtures.night(
                d0,
                spo2Mean = null,
                spo2Series = listOf(0.0, 105.0, Double.NaN, 94.0, 92.0),
            ),
        )
        val res = computeBloodOxygenSummary(BodyTestFixtures.summary(nights))
        assertEquals(CardState.Ready, res.state)
        assertEquals(93.0, res.latestMeanPct!!, 1e-9)
        assertEquals(92.0, res.latestMinPct!!, 1e-9)
        assertEquals(0.0, res.latestPctAtOrAbove95!!, 1e-9)
        assertEquals("slightly below typical", res.status)
    }

    // ── 9. Overnight Oxygen Dip Estimate (>= 3% Drops) ──────────────────────────────────────

    @Test
    fun overnightOxygenDipsGatesWhenFewerThanTenSamples() {
        val d0 = LocalDate.of(2026, 6, 1)
        val shortSpo2 = List(9) { 97.0 }
        val res = computeOvernightOxygenDips(
            BodyTestFixtures.summary(listOf(BodyTestFixtures.night(d0, spo2Series = shortSpo2)))
        )
        assertTrue(res.state is CardState.NeedsData)
        assertEquals(0, (res.state as CardState.NeedsData).have)
        assertEquals(1, (res.state as CardState.NeedsData).need)
    }

    @Test
    fun overnightOxygenDipsDetectsZeroDipsOnFlatAndShallowVariations() {
        val d0 = LocalDate.of(2026, 6, 1)
        // Fluctuates only 2% (98 -> 96), strictly below 3% threshold
        val shallow = listOf(98.0, 98.0, 97.0, 96.0, 97.0, 98.0, 97.0, 96.0, 97.0, 98.0, 98.0)
        val res = computeOvernightOxygenDips(
            BodyTestFixtures.summary(listOf(BodyTestFixtures.night(d0, inBedH = 8.0, spo2Series = shallow)))
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals(0, res.dipCount)
        assertEquals(0.0, res.dipsPerHour!!, 1e-9)
        assertNull(res.deepestDropPct)
        assertEquals(96.0, res.lowestNadirPct!!, 1e-9)
    }

    @Test
    fun overnightOxygenDipsDetectsTwoDiscreteDipsWithoutDoubleCountingFlatTrough() {
        val d0 = LocalDate.of(2026, 6, 1)
        // Dip 1: baseline 98 -> flat trough 94, 93, 93, 94 -> recovers to 98 (1 dip, nadir=93, drop=5%)
        // Dip 2: baseline 98 -> 95 -> recovers to 98 (1 dip, nadir=95, drop=3%)
        val trace = listOf(
            98.0, 98.0, 98.0, 98.0,
            94.0, 93.0, 93.0, 94.0, 97.0, 98.0,
            98.0, 98.0, 95.0, 98.0, 98.0,
        )
        val res = computeOvernightOxygenDips(
            BodyTestFixtures.summary(listOf(BodyTestFixtures.night(d0, inBedH = 8.0, spo2Series = trace)))
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals(2, res.dipCount)
        assertEquals(0.25, res.dipsPerHour!!, 1e-9) // 2 dips / 8h = 0.25/hr
        assertEquals(5.0, res.deepestDropPct!!, 1e-9)
        assertEquals(93.0, res.lowestNadirPct!!, 1e-9)
        assertEquals(5, res.dips[0].nadirIndex)
        assertEquals(12, res.dips[1].nadirIndex)
    }

    @Test
    fun overnightOxygenDipsHandlesTrailingUnrecoveredDipAndNullInBedHours() {
        val d0 = LocalDate.of(2026, 6, 1)
        val trailing = listOf(98.0, 98.0, 98.0, 98.0, 98.0, 98.0, 98.0, 98.0, 94.0, 93.0)
        val res = computeOvernightOxygenDips(
            BodyTestFixtures.summary(listOf(BodyTestFixtures.night(d0, inBedH = null, spo2Series = trailing)))
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals(1, res.dipCount)
        assertNull(res.dipsPerHour) // never divides by null/zero hours
        assertEquals(5.0, res.deepestDropPct!!, 1e-9)
        assertEquals(93.0, res.lowestNadirPct!!, 1e-9)
    }

    @Test
    fun spo2UncalibratedMetadataAndInspectorExplainRing5CurveAnd92To93Range() {
        val d0 = LocalDate.of(2026, 6, 1)
        val nights = listOf(
            BodyTestFixtures.night(d0, inBedH = 7.8, spo2Mean = 92.0, spo2Series = List(12) { if (it == 5) 88.5 else 92.5 }),
            BodyTestFixtures.night(d0.plusDays(1), inBedH = 8.1, spo2Mean = 93.0, spo2Series = List(12) { 93.0 }),
        )
        val ctx = CardContext(summary = BodyTestFixtures.summary(nights))

        val metaSummary = WidgetMetadataBatchB.forWidget("body:body_spo2_summary")!!
        val metaDips = WidgetMetadataBatchB.forWidget("body:body_spo2_dips")!!
        assertEquals(DataTrustLevel.UNCALIBRATED, metaSummary.trustLevel)
        assertEquals(DataTrustLevel.UNCALIBRATED, metaDips.trustLevel)
        assertTrue(metaSummary.whatItMeans.contains("92%"))
        assertTrue(metaSummary.whatItMeans.contains("personal"))

        val spo2Series = WidgetMetadataBatchB.buildInspectorSeries("body:body_spo2_summary", ctx, ZoneOffset.UTC)!!
        assertEquals(2, spo2Series.points.size)
        assertEquals("%", spo2Series.unit)
        assertTrue(spo2Series.detailRows.any { (it.detail ?: "").contains("92% to 93%") })

        val dipsSeries = WidgetMetadataBatchB.buildInspectorSeries("body:body_spo2_dips", ctx, ZoneOffset.UTC)!!
        assertEquals(2, dipsSeries.points.size)
        assertEquals("dips/h", dipsSeries.unit)
        assertNotNull(dipsSeries.detailRows.firstOrNull { it.label.contains("Calibration", ignoreCase = true) })
    }
}
