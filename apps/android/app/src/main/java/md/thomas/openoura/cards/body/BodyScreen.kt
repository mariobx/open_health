package md.thomas.openoura.cards.body

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import md.thomas.openoura.cards.core.CardContext
import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.cards.core.DomainCardEntry
import md.thomas.openoura.cards.core.DomainScreen

private const val SECTION_TEMPERATURE = "Temperature"
private const val SECTION_BREATHING = "Breathing"
private const val SECTION_OXYGEN = "Oxygen"
private const val SECTION_SYMPTOMS = "Symptoms"
private const val SECTION_BUILD = "Build"

private val BODY_SECTIONS = listOf(
    SECTION_TEMPERATURE,
    SECTION_BREATHING,
    SECTION_OXYGEN,
    SECTION_SYMPTOMS,
    SECTION_BUILD,
)

/**
 * Body domain screen: non-cardiac body state signals (skin temperature, nocturnal respiration,
 * blood oxygen, Symptom Radar, and clinical profile anthropometrics).
 */
@Composable
fun BodyScreen(ctx: CardContext, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val liveSkinTemp = remember(ctx.telemetry.tempsC, ctx.nowUnix) {
        computeLiveSkinTemp(ctx.telemetry.tempsC, ctx.nowUnix)
    }
    val rawThermal = remember(ctx.telemetry.tempsC) {
        buildRawThermalCardData(ctx.telemetry.tempsC)
    }
    val nightlyTempDev = remember(ctx.summary) {
        computeNightlyTempDeviation(ctx.summary)
    }
    val thermalStability = remember(ctx.summary) {
        computeThermalStability(ctx.summary)
    }
    val overnightTempCurve = remember(ctx.summary) {
        computeOvernightTempCurve(ctx.summary)
    }
    val respiratoryRate = remember(ctx.summary) {
        computeRespiratoryRate(ctx.summary)
    }
    val respiratoryStability = remember(ctx.summary) {
        computeRespiratoryStability(ctx.summary)
    }
    val bloodOxygen = remember(ctx.summary) {
        computeBloodOxygenSummary(ctx.summary)
    }
    val oxygenDips = remember(ctx.summary) {
        computeOvernightOxygenDips(ctx.summary)
    }
    val symptomRadar = remember(ctx.summary) {
        computeSymptomRadarSummary(ctx.summary)
    }
    val bodyMass = remember(ctx.summary.profile) {
        computeBodyMassRange(ctx.summary.profile)
    }
    val restingMetabolism = remember(ctx.summary.profile) {
        computeRestingMetabolism(ctx.summary.profile)
    }
    val bodyCompartments = remember(ctx.summary.profile) {
        computeBodyCompartments(ctx.summary.profile)
    }

    val cards = listOf(
        // Temperature (5 cards — first 2 live on Day 1)
        DomainCardEntry("body_live_skin_temp", SECTION_TEMPERATURE) {
            LiveSkinTempCard(liveSkinTemp)
        },
        DomainCardEntry("body_raw_thermal_trace", SECTION_TEMPERATURE) {
            RawThermalTraceCard(rawThermal)
        },
        DomainCardEntry("body_nightly_temp_deviation", SECTION_TEMPERATURE) {
            NightlyTempDeviationCard(nightlyTempDev)
        },
        DomainCardEntry("body_thermal_stability", SECTION_TEMPERATURE) {
            ThermalStabilityCard(thermalStability)
        },
        DomainCardEntry("body_overnight_temp_curve", SECTION_TEMPERATURE) {
            OvernightTempCurveCard(overnightTempCurve)
        },
        // Breathing (2 cards)
        DomainCardEntry("body_respiratory_rate", SECTION_BREATHING) {
            NocturnalBreathRateCard(respiratoryRate)
        },
        DomainCardEntry("body_respiratory_stability", SECTION_BREATHING) {
            BreathRateStabilityCard(respiratoryStability)
        },
        // Oxygen (2 cards)
        DomainCardEntry("body_spo2_summary", SECTION_OXYGEN) {
            BloodOxygenSummaryCard(bloodOxygen)
        },
        DomainCardEntry("body_spo2_dips", SECTION_OXYGEN) {
            OvernightOxygenDipsCard(oxygenDips)
        },
        // Symptoms (1 card)
        DomainCardEntry("body_symptom_radar", SECTION_SYMPTOMS) {
            SymptomRadarCard(symptomRadar)
        },
        // Build (3 cards — all live on Day 1 when profile is set)
        DomainCardEntry("body_mass_range", SECTION_BUILD) {
            BodyMassRangeCard(bodyMass)
        },
        DomainCardEntry("body_resting_metabolism", SECTION_BUILD) {
            RestingMetabolismCard(restingMetabolism)
        },
        DomainCardEntry("body_compartments", SECTION_BUILD) {
            BodyCompartmentsCard(bodyCompartments)
        },
    )

    DomainScreen(
        domain = DataDomain.BODY,
        sections = BODY_SECTIONS,
        cards = cards,
        onBack = onBack,
        modifier = modifier,
    )
}
