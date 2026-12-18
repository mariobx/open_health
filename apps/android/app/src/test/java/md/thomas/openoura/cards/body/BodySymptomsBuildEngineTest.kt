package md.thomas.openoura.cards.body

import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.IllnessBiomarker
import md.thomas.openoura.data.Profile
import md.thomas.openoura.data.Units
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.math.sqrt

class BodySymptomsBuildEngineTest {

    // ── 10. Symptom Radar (`summary.activeSymptoms`) ────────────────────────────────────────

    @Test
    fun symptomRadarGatesWhenMissingOrUnavailable() {
        val empty = computeSymptomRadarSummary(BodyTestFixtures.summary())
        assertTrue(empty.state is CardState.NeedsData)
        assertEquals(0, (empty.state as CardState.NeedsData).have)
        assertEquals(7, (empty.state as CardState.NeedsData).need)

        val missingLastNight = computeSymptomRadarSummary(
            BodyTestFixtures.summary(
                symptoms = BodyTestFixtures.symptomResult(
                    available = false,
                    status = "MISSING_LAST_NIGHT_SLEEP",
                    daysWithData = 10,
                )
            )
        )
        assertTrue(missingLastNight.state is CardState.NeedsData)
        assertEquals(1, (missingLastNight.state as CardState.NeedsData).need)
    }

    @Test
    fun symptomRadarUsesRustSymptomsInLiteAndConvertsTempDeviationToFahrenheit() {
        val rustSymptoms = BodyTestFixtures.symptomResult(
            available = true,
            status = "MINOR_SIGNS",
            score = 0.72,
            decision = 1,
            daysWithData = 14,
            biomarkers = listOf(
                IllnessBiomarker(
                    type = "TemperatureDeviation",
                    value = 0.6,    // +0.6°C -> +1.08°F -> formatted "+1.1°F"
                    lower = -0.3,   // -0.3°C -> -0.54°F
                    upper = 0.3,    // +0.3°C -> +0.54°F
                    indicatesSymptoms = true,
                    reason = "ELEVATED",
                    label = "skin temperature",
                    z = 2.4,
                ),
                IllnessBiomarker(
                    type = "AverageBreath",
                    value = 15.2,
                    lower = 14.0,
                    upper = 16.0,
                    indicatesSymptoms = false,
                    reason = null,
                    label = "respiratory rate",
                    z = 0.3,
                ),
            ),
        )
        val res = computeSymptomRadarSummary(BodyTestFixtures.summary(symptoms = rustSymptoms))

        assertEquals(CardState.Ready, res.state)
        assertEquals("baseline z-score", res.sourceKind)
        assertEquals("Minor shift", res.headline)
        assertEquals(1, res.flaggedCount)
        assertEquals(2, res.totalCount)
        assertEquals(72.0, res.scorePct!!, 1e-9)

        val temp = res.biomarkers.first { it.type == "TemperatureDeviation" }
        assertEquals(Units.deltaCToF(0.6), temp.valueDisplay, 1e-9)
        assertEquals(Units.deltaCToF(-0.3), temp.lowerDisplay, 1e-9)
        assertEquals(Units.deltaCToF(0.3), temp.upperDisplay, 1e-9)
        assertEquals("+1.1°F", temp.formattedValue)
        assertTrue(temp.outsideUsualRange)
        assertEquals("elevated", temp.directionLabel)
        assertEquals(2.4, temp.zScore!!, 1e-9)

        val breath = res.biomarkers.first { it.type == "AverageBreath" }
        assertEquals("15.2 br/m", breath.formattedValue)
        assertFalse(breath.outsideUsualRange)
    }

    @Test
    fun symptomRadarPrefersOnDeviceIllnessOverRustSymptoms() {
        val rustSymptoms = BodyTestFixtures.symptomResult(
            available = true,
            status = "NO_SIGNS",
            biomarkers = listOf(
                IllnessBiomarker("AverageBreath", 15.0, 14.0, 16.0, false)
            ),
        )
        val modelIllness = BodyTestFixtures.symptomResult(
            available = true,
            status = "MAJOR_SIGNS",
            score = 0.95,
            decision = 2,
            biomarkers = listOf(
                IllnessBiomarker("TemperatureDeviation", 1.0, -0.3, 0.3, true, "ELEVATED", z = 3.2),
                IllnessBiomarker("AverageBreath", 18.0, 14.0, 16.0, true, "ELEVATED", z = 2.8),
            ),
        )
        val res = computeSymptomRadarSummary(
            BodyTestFixtures.summary(symptoms = rustSymptoms, illness = modelIllness)
        )
        assertEquals(CardState.Ready, res.state)
        assertEquals("on-device model", res.sourceKind)
        assertEquals("Major shift", res.headline)
        assertEquals(2, res.flaggedCount)
    }

    @Test
    fun symptomRadarUsesNonDiagnosticCopyForAllStatuses() {
        val d0 = LocalDate.of(2026, 6, 1)
        val noSigns = computeSymptomRadarSummary(
            BodyTestFixtures.summary(
                nights = listOf(BodyTestFixtures.night(d0)),
                symptoms = BodyTestFixtures.symptomResult(
                    status = "NO_SIGNS",
                    biomarkers = listOf(IllnessBiomarker("LowestHeartRate", 52.0, 48.0, 56.0, false)),
                ),
            )
        )
        assertEquals("Within range", noSigns.headline)
        assertNotNull(noSigns.summaryCopy)
        assertFalse(noSigns.summaryCopy!!.contains("illness", ignoreCase = true))
        assertFalse(noSigns.summaryCopy!!.contains("sick", ignoreCase = true))
    }

    // ── 11. Body Mass & Reference Weight Range (WHO 2000; Devine 1974) ──────────────────────

    @Test
    fun bodyMassRangeGatesWhenHeightOrWeightMissingOrInvalid() {
        val empty = computeBodyMassRange(null)
        assertTrue(empty.state is CardState.NeedsData)
        assertEquals(0, (empty.state as CardState.NeedsData).have)
        assertEquals(2, (empty.state as CardState.NeedsData).need)

        val partial = computeBodyMassRange(Profile(heightM = 1.78, weightKg = -5.0))
        assertTrue(partial.state is CardState.NeedsData)
        assertEquals(1, (partial.state as CardState.NeedsData).have)
    }

    @Test
    fun bodyMassRangeComputesExactBmiWhoRangeAndDevineReferenceForMaleAndFemale() {
        // Male, 1.778 m (exactly 70 in = 5'10"), 75.0 kg (~165.35 lbs)
        val male = computeBodyMassRange(Profile(sex = "M", heightM = 1.778, weightKg = 75.0))
        assertEquals(CardState.Ready, male.state)
        assertEquals(5, male.heightFeet)
        assertEquals(10, male.heightInches)
        assertEquals(Units.kgToLbs(75.0), male.weightLbs!!, 1e-6)
        assertEquals(75.0 / (1.778 * 1.778), male.bmi!!, 1e-9)
        assertEquals(WhoBmiBand.HEALTHY, male.bmiBand)
        assertEquals(Units.kgToLbs(18.5 * 1.778 * 1.778), male.healthyMinLbs!!, 1e-6)
        assertEquals(Units.kgToLbs(24.9 * 1.778 * 1.778), male.healthyMaxLbs!!, 1e-6)
        // Devine male at 70 in: 50 + 2.3 * 10 = 73.0 kg
        assertEquals(Units.kgToLbs(73.0), male.devineRefLbs!!, 1e-6)

        // Female at 65 in (1.651 m): Devine = 45.5 + 2.3 * 5 = 57.0 kg
        val female = computeBodyMassRange(Profile(sex = "F", heightM = 1.651, weightKg = 57.0))
        assertEquals(Units.kgToLbs(57.0), female.devineRefLbs!!, 1e-6)
    }

    @Test
    fun bodyMassRangeClassifiesAllWhoBandsAndHandlesOtherSex() {
        val h = 1.75 // h^2 = 3.0625
        assertEquals(WhoBmiBand.UNDERWEIGHT, computeBodyMassRange(Profile(heightM = h, weightKg = 55.0)).bmiBand)
        assertEquals(WhoBmiBand.HEALTHY, computeBodyMassRange(Profile(heightM = h, weightKg = 70.0)).bmiBand)
        assertEquals(WhoBmiBand.OVERWEIGHT, computeBodyMassRange(Profile(heightM = h, weightKg = 82.0)).bmiBand)
        assertEquals(WhoBmiBand.OBESE, computeBodyMassRange(Profile(heightM = h, weightKg = 96.0)).bmiBand)

        val other = computeBodyMassRange(Profile(sex = "O", heightM = 1.778, weightKg = 75.0))
        assertEquals(CardState.Ready, other.state)
        assertNull(other.devineRefLbs) // sex-specific single value omitted; F..M range exposed instead
        assertEquals(Units.kgToLbs(68.5), other.devineFemaleLbs!!, 1e-6)
        assertEquals(Units.kgToLbs(73.0), other.devineMaleLbs!!, 1e-6)
    }

    // ── 12. Resting Metabolism & Body Surface Area (Mifflin-St Jeor 1990; Mosteller 1987) ───

    @Test
    fun restingMetabolismGatesUntilHeightWeightAndAgePresent() {
        val missingAge = computeRestingMetabolism(Profile(sex = "M", heightM = 1.80, weightKg = 80.0))
        assertTrue(missingAge.state is CardState.NeedsData)
        assertEquals(2, (missingAge.state as CardState.NeedsData).have)
        assertEquals(3, (missingAge.state as CardState.NeedsData).need)
    }

    @Test
    fun restingMetabolismComputesExactMifflinStJeorAndMostellerBsa() {
        // Male, 30 yr, 180 cm, 80 kg
        // Mifflin-St Jeor M: 10*80 + 6.25*180 - 5*30 + 5 = 800 + 1125 - 150 + 5 = 1780.0 cal/day
        // Mosteller BSA: sqrt(180 * 80 / 3600) = sqrt(4.0) = 2.0 m² = 21.5278208 ft²
        val male = computeRestingMetabolism(Profile(sex = "M", age = 30.0, heightM = 1.80, weightKg = 80.0))
        assertEquals(CardState.Ready, male.state)
        assertFalse(male.sexMidpointUsed)
        assertEquals(1780.0, male.bmrCalPerDay!!, 1e-9)
        assertEquals(1780.0 / 24.0, male.bmrCalPerHour!!, 1e-9)
        assertEquals(2.0, male.bsaM2!!, 1e-9)
        assertEquals(2.0 * SQ_FT_PER_SQ_M, male.bsaFt2!!, 1e-9)
        assertEquals(((2.0 - 1.73) / 1.73) * 100.0, male.bsaVsClinicalRefPct!!, 1e-9)
        assertEquals((1780.0 / 24.0) / 2.0, male.bmrPerM2PerHour!!, 1e-9)

        // Female, 30 yr, 165 cm, 60 kg -> 600 + 1031.25 - 150 - 161 = 1320.25 cal/day
        val female = computeRestingMetabolism(Profile(sex = "F", age = 30.0, heightM = 1.65, weightKg = 60.0))
        assertEquals(1320.25, female.bmrCalPerDay!!, 1e-9)
        assertEquals(sqrt(165.0 * 60.0 / 3600.0), female.bsaM2!!, 1e-9)
    }

    @Test
    fun restingMetabolismUsesMidpointOffsetForOtherOrMissingSex() {
        // Same 30 yr, 180 cm, 80 kg with sex = "O" -> offset -78 -> 800 + 1125 - 150 - 78 = 1697.0
        val other = computeRestingMetabolism(Profile(sex = "O", age = 30.0, heightM = 1.80, weightKg = 80.0))
        assertEquals(CardState.Ready, other.state)
        assertTrue(other.sexMidpointUsed)
        assertEquals(1697.0, other.bmrCalPerDay!!, 1e-9)
    }

    // ── 13. Estimated Body Compartments (Boer 1984; Watson 1980; Deurenberg 1991) ───────────

    @Test
    fun bodyCompartmentsGatesOnMissingOrOutOfRangeInputs() {
        val bad = computeBodyCompartments(Profile(sex = "M", age = 5.0, heightM = 1.75, weightKg = 70.0))
        assertTrue(bad.state is CardState.NeedsData)
        assertEquals(2, (bad.state as CardState.NeedsData).have)
        assertEquals(3, (bad.state as CardState.NeedsData).need)
    }

    @Test
    fun bodyCompartmentsComputesExactBoerWatsonAndDeurenbergForMale() {
        // Male, 30 yr, 178 cm (1.78 m), 75 kg
        val res = computeBodyCompartments(Profile(sex = "M", age = 30.0, heightM = 1.78, weightKg = 75.0))
        assertEquals(CardState.Ready, res.state)
        assertFalse(res.sexMidpointUsed)

        // Boer M: 0.407*75 + 0.267*178 - 19.2 = 30.525 + 47.526 - 19.2 = 58.851 kg
        assertEquals(Units.kgToLbs(58.851), res.leanMassLbs!!, 1e-6)
        assertEquals((58.851 / 75.0) * 100.0, res.leanMassPct!!, 1e-6)

        // Watson M: 2.447 - 0.09516*30 + 0.1074*178 + 0.3362*75 = 43.9244 L
        val expectedTbwL = 2.447 - 0.09516 * 30.0 + 0.1074 * 178.0 + 0.3362 * 75.0
        assertEquals(expectedTbwL, res.totalBodyWaterLiters!!, 1e-9)
        assertEquals(expectedTbwL * US_GALLONS_PER_LITER, res.totalBodyWaterGallons!!, 1e-9)
        assertEquals((expectedTbwL / 75.0) * 100.0, res.totalBodyWaterPct!!, 1e-9)

        // Deurenberg M: 1.20 * (75 / 1.78^2) + 0.23 * 30 - 10.8 * 1 - 5.4
        val bmi = 75.0 / (1.78 * 1.78)
        val expectedBf = 1.20 * bmi + 0.23 * 30.0 - 10.8 - 5.4
        assertEquals(expectedBf, res.deurenbergBodyFatPct!!, 1e-9)
    }

    @Test
    fun bodyCompartmentsComputesExactFemaleFormulasAndOmitsDeurenbergUnder18() {
        // Female, 28 yr, 165 cm, 60 kg
        val adult = computeBodyCompartments(Profile(sex = "F", age = 28.0, heightM = 1.65, weightKg = 60.0))
        assertEquals(CardState.Ready, adult.state)
        val expectedLbmKg = 0.252 * 60.0 + 0.473 * 165.0 - 48.3 // 44.865 kg
        assertEquals(Units.kgToLbs(expectedLbmKg), adult.leanMassLbs!!, 1e-6)
        val expectedTbwL = -2.097 + 0.1069 * 165.0 + 0.2466 * 60.0 // 30.3375 L
        assertEquals(expectedTbwL, adult.totalBodyWaterLiters!!, 1e-9)
        val bmi = 60.0 / (1.65 * 1.65)
        assertEquals(1.20 * bmi + 0.23 * 28.0 - 5.4, adult.deurenbergBodyFatPct!!, 1e-9)

        // Adolescent age 16: Deurenberg adult formula must be null (not misapplied to minors)
        val teen = computeBodyCompartments(Profile(sex = "F", age = 16.0, heightM = 1.65, weightKg = 55.0))
        assertEquals(CardState.Ready, teen.state)
        assertNotNull(teen.leanMassLbs)
        assertNotNull(teen.totalBodyWaterGallons)
        assertNull(teen.deurenbergBodyFatPct)
    }

    @Test
    fun bodyCompartmentsHandlesOtherSexMidpointAndClampsExtremeValues() {
        val other = computeBodyCompartments(Profile(sex = "O", age = 35.0, heightM = 1.72, weightKg = 70.0))
        assertEquals(CardState.Ready, other.state)
        assertTrue(other.sexMidpointUsed)
        assertTrue(other.leanMassPct!! in 30.0..95.0)
        assertTrue(other.totalBodyWaterPct!! in 25.0..80.0)
        assertTrue(other.deurenbergBodyFatPct!! in 3.0..65.0)
    }
}
