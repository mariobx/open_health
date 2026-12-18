package md.thomas.openoura.cards.body

import md.thomas.openoura.cards.core.CardState
import md.thomas.openoura.data.Profile
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Pure JVM Symptom Radar and Profile Anthropometrics engines for the Body domain.
 *
 * Covers:
 * 10. Symptom Radar: Multi-Biomarker Strain Check (`summary.activeSymptoms`, US Imperial units)
 * 11. Body Mass & Reference Weight Range (WHO 2000; Devine 1974)
 * 12. Resting Metabolism & Body Surface Area (Mifflin-St Jeor 1990; Mosteller 1987)
 * 13. Estimated Body Compartments (Boer 1984; Watson 1980; Deurenberg 1991)
 */

// ── 10. Symptom Radar: Multi-Biomarker Strain Check ─────────────────────────────────────────

private const val SYMPTOM_BASELINE_MIN_NIGHTS = 7

data class SymptomBiomarkerDisplay(
    val type: String,
    val label: String,
    val valueDisplay: Double,
    val lowerDisplay: Double,
    val upperDisplay: Double,
    val formattedValue: String,
    val formattedRange: String,
    val outsideUsualRange: Boolean,
    val directionLabel: String?, // "elevated" | "decreased" | null
    val zScore: Double?,
)

data class SymptomRadarResult(
    val state: CardState,
    val sourceKind: String, // "on-device model" | "baseline z-score"
    val date: String?,
    val daysWithData: Int,
    val statusCode: String?, // "NO_SIGNS" | "MINOR_SIGNS" | "MAJOR_SIGNS"
    val headline: String?,
    val summaryCopy: String?,
    val scorePct: Double?,
    val flaggedCount: Int,
    val totalCount: Int,
    val basis: String?,
    val biomarkers: List<SymptomBiomarkerDisplay>,
)

fun computeSymptomRadarSummary(summary: Summary): SymptomRadarResult {
    val raw = summary.activeSymptoms
    val sourceKind = if (summary.illness != null) "on-device model" else "baseline z-score"

    if (raw == null || !raw.available || raw.biomarkers.isEmpty()) {
        val state = when {
            raw != null && raw.status == "MISSING_LAST_NIGHT_SLEEP" ->
                CardState.NeedsData("completed night last night", 0, 1)
            else -> {
                val have = (raw?.daysWithData ?: primaryNightsByWakeDate(summary).size)
                    .coerceIn(0, SYMPTOM_BASELINE_MIN_NIGHTS - 1)
                CardState.gate("prior nights for symptom baseline", have, SYMPTOM_BASELINE_MIN_NIGHTS)
            }
        }
        return SymptomRadarResult(
            state = state,
            sourceKind = sourceKind,
            date = raw?.date?.takeIf { it.isNotBlank() },
            daysWithData = raw?.daysWithData ?: 0,
            statusCode = raw?.status,
            headline = null,
            summaryCopy = null,
            scorePct = null,
            flaggedCount = 0,
            totalCount = 0,
            basis = raw?.basis,
            biomarkers = emptyList(),
        )
    }

    val displays = raw.biomarkers.mapNotNull { b ->
        if (!b.value.isFinite() || !b.lower.isFinite() || !b.upper.isFinite()) return@mapNotNull null
        val isTempDev = b.type == "TemperatureDeviation"
        val valDisp = if (isTempDev) Units.deltaCToF(b.value) else b.value
        val loDisp = if (isTempDev) Units.deltaCToF(b.lower) else b.lower
        val hiDisp = if (isTempDev) Units.deltaCToF(b.upper) else b.upper

        val formattedVal = when (b.type) {
            "TemperatureDeviation" -> Units.fmtDeltaTempF(b.value, decimals = 1)
            "AverageBreath" -> "%.1f br/m".format(b.value)
            "LowestHeartRate" -> "%.0f bpm".format(b.value)
            "AverageHrv" -> "%.0f ms".format(b.value)
            else -> "%.1f".format(b.value)
        }
        val formattedRange = when (b.type) {
            "TemperatureDeviation" -> "${fmtSignedF(loDisp, 1)} to ${fmtSignedF(hiDisp, 1)}"
            "AverageBreath" -> "%.1f to %.1f br/m".format(loDisp, hiDisp)
            "LowestHeartRate" -> "%.0f to %.0f bpm".format(loDisp, hiDisp)
            "AverageHrv" -> "%.0f to %.0f ms".format(loDisp, hiDisp)
            else -> "%.1f to %.1f".format(loDisp, hiDisp)
        }
        val label = b.label?.takeIf { it.isNotBlank() } ?: when (b.type) {
            "TemperatureDeviation" -> "skin temperature"
            "AverageBreath" -> "respiratory rate"
            "LowestHeartRate" -> "resting heart rate"
            "AverageHrv" -> "hrv"
            else -> b.type
        }
        SymptomBiomarkerDisplay(
            type = b.type,
            label = label,
            valueDisplay = valDisp,
            lowerDisplay = loDisp,
            upperDisplay = hiDisp,
            formattedValue = formattedVal,
            formattedRange = formattedRange,
            outsideUsualRange = b.indicatesSymptoms,
            directionLabel = b.reason?.lowercase()?.takeIf { it.isNotBlank() },
            zScore = b.z?.takeIf { it.isFinite() },
        )
    }

    if (displays.isEmpty()) {
        return SymptomRadarResult(
            state = CardState.gate("prior nights for symptom baseline", 0, SYMPTOM_BASELINE_MIN_NIGHTS),
            sourceKind = sourceKind,
            date = raw.date.takeIf { it.isNotBlank() },
            daysWithData = raw.daysWithData,
            statusCode = raw.status,
            headline = null,
            summaryCopy = null,
            scorePct = null,
            flaggedCount = 0,
            totalCount = 0,
            basis = raw.basis,
            biomarkers = emptyList(),
        )
    }

    val flagged = displays.count { it.outsideUsualRange }
    val normalizedStatus = raw.trafficLight.ifBlank { raw.status }
    val headline = when (normalizedStatus) {
        "MAJOR_SIGNS" -> "Major shift"
        "MINOR_SIGNS" -> "Minor shift"
        else -> "Within range"
    }
    val copy = when (normalizedStatus) {
        "MAJOR_SIGNS" -> "Multiple overnight signals sit outside your usual baseline."
        "MINOR_SIGNS" -> "One or two overnight signals sit outside your usual baseline."
        else -> "Overnight signals sit within your usual personal baseline."
    }

    return SymptomRadarResult(
        state = CardState.Ready,
        sourceKind = sourceKind,
        date = raw.date.takeIf { it.isNotBlank() },
        daysWithData = raw.daysWithData,
        statusCode = normalizedStatus,
        headline = headline,
        summaryCopy = copy,
        scorePct = if (raw.score.isFinite()) raw.score.coerceIn(0.0, 1.0) * 100.0 else null,
        flaggedCount = flagged,
        totalCount = displays.size,
        basis = raw.basis?.takeIf { it.isNotBlank() },
        biomarkers = displays,
    )
}

// ── 11. Body Mass & Reference Weight Range (WHO 2000; Devine 1974) ──────────────────────────

private fun validHeightM(profile: Profile?): Double? =
    profile?.heightM?.takeIf { it.isFinite() && it in 0.50..2.60 }

private fun validWeightKg(profile: Profile?): Double? =
    profile?.weightKg?.takeIf { it.isFinite() && it in 20.0..350.0 }

private fun validAgeYears(profile: Profile?): Double? =
    profile?.age?.takeIf { it.isFinite() && it in 10.0..120.0 }

private fun normalizedSex(profile: Profile?): String? =
    when (profile?.sex?.trim()?.uppercase()) {
        "M", "MALE" -> "M"
        "F", "FEMALE" -> "F"
        "O", "OTHER" -> "O"
        else -> null
    }

enum class WhoBmiBand(val label: String) {
    UNDERWEIGHT("Underweight"),
    HEALTHY("Healthy range"),
    OVERWEIGHT("Overweight"),
    OBESE("Obese"),
}

data class BodyMassRangeResult(
    val state: CardState,
    val heightFeet: Int?,
    val heightInches: Int?,
    val weightLbs: Double?,
    val bmi: Double?,
    val bmiBand: WhoBmiBand?,
    val healthyMinLbs: Double?,
    val healthyMaxLbs: Double?,
    val devineRefLbs: Double?,
    val devineFemaleLbs: Double?,
    val devineMaleLbs: Double?,
)

fun computeBodyMassRange(profile: Profile?): BodyMassRangeResult {
    val h = validHeightM(profile)
    val w = validWeightKg(profile)
    val have = (if (h != null) 1 else 0) + (if (w != null) 1 else 0)

    if (h == null || w == null) {
        return BodyMassRangeResult(
            state = CardState.gate("profile height and weight", have, 2),
            heightFeet = h?.let { Units.mToFeetInches(it).first },
            heightInches = h?.let { Units.mToFeetInches(it).second },
            weightLbs = w?.let(Units::kgToLbs),
            bmi = null,
            bmiBand = null,
            healthyMinLbs = null,
            healthyMaxLbs = null,
            devineRefLbs = null,
            devineFemaleLbs = null,
            devineMaleLbs = null,
        )
    }

    val bmi = w / (h * h)
    val band = when {
        bmi < 18.5 -> WhoBmiBand.UNDERWEIGHT
        bmi < 25.0 -> WhoBmiBand.HEALTHY
        bmi < 30.0 -> WhoBmiBand.OVERWEIGHT
        else -> WhoBmiBand.OBESE
    }
    val (ft, inches) = Units.mToFeetInches(h)
    val weightLbs = Units.kgToLbs(w)
    val healthyMinLbs = Units.kgToLbs(18.5 * h * h)
    val healthyMaxLbs = Units.kgToLbs(24.9 * h * h)

    // Devine (1974) reference weight: 50 + 2.3*(in - 60) kg for males, 45.5 + 2.3*(in - 60) kg for females.
    val heightTotalIn = (h * 100.0) / CM_PER_INCH
    val devineMaleKg = max(20.0, 50.0 + 2.3 * (heightTotalIn - 60.0))
    val devineFemaleKg = max(20.0, 45.5 + 2.3 * (heightTotalIn - 60.0))
    val devineMaleLbs = Units.kgToLbs(devineMaleKg)
    val devineFemaleLbs = Units.kgToLbs(devineFemaleKg)
    val devineRefLbs = when (normalizedSex(profile)) {
        "M" -> devineMaleLbs
        "F" -> devineFemaleLbs
        else -> null
    }

    return BodyMassRangeResult(
        state = CardState.Ready,
        heightFeet = ft,
        heightInches = inches,
        weightLbs = weightLbs,
        bmi = bmi,
        bmiBand = band,
        healthyMinLbs = healthyMinLbs,
        healthyMaxLbs = healthyMaxLbs,
        devineRefLbs = devineRefLbs,
        devineFemaleLbs = devineFemaleLbs,
        devineMaleLbs = devineMaleLbs,
    )
}

// ── 12. Resting Metabolism & Body Surface Area (Mifflin-St Jeor 1990; Mosteller 1987) ───────

data class RestingMetabolismResult(
    val state: CardState,
    val bmrCalPerDay: Double?,
    val bmrCalPerHour: Double?,
    val bmrCalPerLbDay: Double?,
    val bsaM2: Double?,
    val bsaFt2: Double?,
    val bsaVsClinicalRefPct: Double?,
    val bmrPerM2PerHour: Double?,
    val sexMidpointUsed: Boolean,
)

fun computeRestingMetabolism(profile: Profile?): RestingMetabolismResult {
    val h = validHeightM(profile)
    val w = validWeightKg(profile)
    val age = validAgeYears(profile)
    val have = (if (h != null) 1 else 0) + (if (w != null) 1 else 0) + (if (age != null) 1 else 0)

    if (h == null || w == null || age == null) {
        return RestingMetabolismResult(
            state = CardState.gate("profile height, weight and age", have, 3),
            bmrCalPerDay = null,
            bmrCalPerHour = null,
            bmrCalPerLbDay = null,
            bsaM2 = null,
            bsaFt2 = null,
            bsaVsClinicalRefPct = null,
            bmrPerM2PerHour = null,
            sexMidpointUsed = false,
        )
    }

    val heightCm = h * 100.0
    val sex = normalizedSex(profile)
    val sexOffset = when (sex) {
        "M" -> 5.0
        "F" -> -161.0
        else -> -78.0 // exact midpoint of +5 and -161 when sex is O or unset
    }
    val sexMidpoint = sex != "M" && sex != "F"

    // Mifflin-St Jeor (1990): 10*kg + 6.25*cm - 5*age + offset
    val bmrDay = max(100.0, 10.0 * w + 6.25 * heightCm - 5.0 * age + sexOffset)
    val bmrHour = bmrDay / 24.0
    val weightLbs = Units.kgToLbs(w)
    val bmrPerLb = bmrDay / weightLbs

    // Mosteller (1987): sqrt(height_cm * weight_kg / 3600)
    val bsaM2 = sqrt((heightCm * w) / 3600.0)
    val bsaFt2 = bsaM2 * SQ_FT_PER_SQ_M
    val bsaVsRef = ((bsaM2 - CLINICAL_REF_BSA_M2) / CLINICAL_REF_BSA_M2) * 100.0
    val bmrPerM2Hour = bmrHour / bsaM2

    return RestingMetabolismResult(
        state = CardState.Ready,
        bmrCalPerDay = bmrDay,
        bmrCalPerHour = bmrHour,
        bmrCalPerLbDay = bmrPerLb,
        bsaM2 = bsaM2,
        bsaFt2 = bsaFt2,
        bsaVsClinicalRefPct = bsaVsRef,
        bmrPerM2PerHour = bmrPerM2Hour,
        sexMidpointUsed = sexMidpoint,
    )
}

// ── 13. Estimated Body Compartments (Boer 1984; Watson 1980; Deurenberg 1991) ───────────────

data class BodyCompartmentsResult(
    val state: CardState,
    val leanMassLbs: Double?,
    val leanMassPct: Double?,
    val totalBodyWaterGallons: Double?,
    val totalBodyWaterLiters: Double?,
    val totalBodyWaterPct: Double?,
    val deurenbergBodyFatPct: Double?,
    val sexMidpointUsed: Boolean,
)

fun computeBodyCompartments(profile: Profile?): BodyCompartmentsResult {
    val h = validHeightM(profile)
    val w = validWeightKg(profile)
    val age = validAgeYears(profile)
    val have = (if (h != null) 1 else 0) + (if (w != null) 1 else 0) + (if (age != null) 1 else 0)

    if (h == null || w == null || age == null) {
        return BodyCompartmentsResult(
            state = CardState.gate("profile height, weight and age", have, 3),
            leanMassLbs = null,
            leanMassPct = null,
            totalBodyWaterGallons = null,
            totalBodyWaterLiters = null,
            totalBodyWaterPct = null,
            deurenbergBodyFatPct = null,
            sexMidpointUsed = false,
        )
    }

    val heightCm = h * 100.0
    val bmi = w / (h * h)
    val sex = normalizedSex(profile)
    val sexMidpoint = sex != "M" && sex != "F"

    // Boer (1984) Lean Body Mass (kg)
    val lbmMale = 0.407 * w + 0.267 * heightCm - 19.2
    val lbmFemale = 0.252 * w + 0.473 * heightCm - 48.3
    val rawLbmKg = when (sex) {
        "M" -> lbmMale
        "F" -> lbmFemale
        else -> (lbmMale + lbmFemale) / 2.0
    }
    val lbmKg = rawLbmKg.coerceIn(0.30 * w, 0.95 * w)
    val lbmLbs = Units.kgToLbs(lbmKg)
    val lbmPct = (lbmKg / w) * 100.0

    // Watson (1980) Total Body Water (L)
    val tbwMale = 2.447 - 0.09516 * age + 0.1074 * heightCm + 0.3362 * w
    val tbwFemale = -2.097 + 0.1069 * heightCm + 0.2466 * w
    val rawTbwL = when (sex) {
        "M" -> tbwMale
        "F" -> tbwFemale
        else -> (tbwMale + tbwFemale) / 2.0
    }
    val tbwL = rawTbwL.coerceIn(0.25 * w, 0.80 * w)
    val tbwGal = tbwL * US_GALLONS_PER_LITER
    val tbwPct = (tbwL / w) * 100.0

    // Deurenberg (1991) adult body fat % estimate (adults >= 18 yr)
    val bfPct = if (age >= 18.0) {
        val sexTerm = when (sex) {
            "M" -> 1.0
            "F" -> 0.0
            else -> 0.5
        }
        (1.20 * bmi + 0.23 * age - 10.8 * sexTerm - 5.4).coerceIn(3.0, 65.0)
    } else {
        null
    }

    return BodyCompartmentsResult(
        state = CardState.Ready,
        leanMassLbs = lbmLbs,
        leanMassPct = lbmPct,
        totalBodyWaterGallons = tbwGal,
        totalBodyWaterLiters = tbwL,
        totalBodyWaterPct = tbwPct,
        deurenbergBodyFatPct = bfPct,
        sexMidpointUsed = sexMidpoint,
    )
}
