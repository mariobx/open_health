package md.thomas.openoura.ui.nightspec

// Pure JVM models for Night Spec screens and charts (zero Android or Compose imports).

enum class NightSpecPillar(val title: String) {
    READINESS("Readiness"),
    SLEEP("Sleep"),
    ACTIVITY("Activity"),
}

/**
 * Score tier classification strictly honoring the `1..100` valid score invariant.
 * Any score outside `1..100` or null maps to [CALIBRATING].
 */
enum class NightSpecScoreTier(val label: String) {
    OPTIMAL("Optimal"),
    GOOD("Good"),
    FAIR("Fair"),
    PAY_ATTENTION("Pay attention"),
    CALIBRATING("Calibrating"),
    ;

    companion object {
        fun sanitizeScore1To100(raw: Int?): Int? =
            raw?.takeIf { it in 1..100 }

        fun fromScore(rawScore: Int?): NightSpecScoreTier {
            val s = sanitizeScore1To100(rawScore) ?: return CALIBRATING
            return when {
                s >= 85 -> OPTIMAL
                s >= 70 -> GOOD
                s >= 60 -> FAIR
                else -> PAY_ATTENTION
            }
        }
    }
}

/**
 * Exact 3 contributor groups recovered from `ReadinessContributorGroup` in `neutral-analysis/`.
 */
enum class ReadinessContributorGroupKind(val title: String) {
    RECOVERY("Recovery"),
    SLEEP("Sleep"),
    BODY_BALANCE("Body balance"),
}

data class NightSpecContributor(
    val id: String,
    val label: String,
    val group: ReadinessContributorGroupKind?,
    val valueText: String,
    val score: Int?,
    val tier: NightSpecScoreTier,
    val detail: String,
    val available: Boolean,
)

data class NightSpecCalibrationStatus(
    val calibrated: Boolean,
    val haveDays: Int,
    val needDays: Int,
    val label: String,
    val progress01: Float,
)

data class NightSpecPillarModel(
    val pillar: NightSpecPillar,
    val score: Int?,
    val tier: NightSpecScoreTier,
    val calibration: NightSpecCalibrationStatus,
    val headline: String,
    val subtitle: String,
    val contributors: List<NightSpecContributor>,
)

enum class NightSpecInsightPageKind {
    COMBINED_TREND,
    SLEEP_STAGES,
    NIGHTTIME_HR,
    ACTIVITY_INTENSITY,
    BEDTIME_ADHERENCE,
}

data class NightSpecInsightPage(
    val id: String,
    val kind: NightSpecInsightPageKind,
    val title: String,
    val chartTitle: String,
    val deltaHeadline: String,
    val deltaDetail: String,
    val hintText: String,
    val barValues: List<Double> = emptyList(),
    val lineValues: List<Double> = emptyList(),
    val averageValue: Double? = null,
)

enum class NightSpecMovementLevel(val code: Int, val label: String) {
    MOTIONLESS(0, "Motionless"),
    RESTLESS(1, "Restless"),
    TOSSING(2, "Tossing and turning"),
    ACTIVE(3, "Active"),
}

data class NightSpecSleepModel(
    val day: String?,
    val hasNight: Boolean,
    val startHm: String?,
    val endHm: String?,
    val inBedHours: Double?,
    val asleepMin: Double?,
    val efficiencyPct: Double?,
    val solMin: Double?,
    val wasoMin: Double?,
    val awakenings: Int?,
    val fragIndex: Double?,
    val deepMin: Double?,
    val lightMin: Double?,
    val remMin: Double?,
    val wakeMin: Double?,
    val deepPct: Double?,
    val lightPct: Double?,
    val remPct: Double?,
    val wakePct: Double?,
    val stages: List<Int>,
    val hrSeries: List<Double>,
    val lowestHrBpm: Double?,
    val movementBars: List<NightSpecMovementLevel>,
)

data class NightSpecActivityModel(
    val day: String?,
    val activeKcal: Double?,
    val totalKcal: Double?,
    val goalKcal: Double,
    val goalCompletionPct: Int?,
    val distanceM: Double?,
    val steps: Double?,
    val stepsUncalibrated: Boolean,
    val stepsHonestyBadge: String,
    val stepsHonestyDetail: String,
    val inactiveMin: Int,
    val lowMin: Int,
    val mediumMin: Int,
    val highMin: Int,
    val buckets96: List<Double>,
    val workoutsCount: Int,
    val workoutSummaries: List<String>,
)

data class NightSpecDaytimeHrStick(
    val slotIndex: Int,
    val hourFraction: Double,
    val clockLabel: String,
    val minBpm: Double,
    val medianBpm: Double,
    val maxBpm: Double,
    val isRestorative: Boolean,
    val isSleeping: Boolean,
    val isActive: Boolean,
)

data class NightSpecDaytimeHrModel(
    val latestBpm: Double?,
    val latestClockLabel: String?,
    val daytimeLowestAvgBpm: Double?,
    val sleepingMinBpm: Double?,
    val sleepingMaxBpm: Double?,
    val activityMinBpm: Double?,
    val activityMaxBpm: Double?,
    val restorativeMin: Int,
    val stressedMin: Int,
    val sticks: List<NightSpecDaytimeHrStick>,
)

data class NightSpecOxygenBreathingModel(
    val spo2Pct: Double?,
    val spo2Uncalibrated: Boolean,
    val spo2TrustBadge: String,
    val spo2TrustNote: String,
    val respiratoryRateBrMin: Double?,
    val breathingBand: String,
    val breathingSummary: String,
    val spo2Series14d: List<Double>,
    val respSeries14d: List<Double>,
)

data class NightSpecTemperatureModel(
    val deviationF: Double?,
    val latestSkinTempF: Double?,
    val rampPosition01: Float,
    val bandLabel: String,
    val calibrated: Boolean,
    val sampleNights: Int,
    val series14dF: List<Double>,
)

data class NightSpecSymptomStressModel(
    val symptomCalibration: NightSpecCalibrationStatus,
    val symptomStatusLabel: String,
    val symptomTrafficLight: String?,
    val flaggedBiomarkersCount: Int,
    val biomarkerRows: List<Pair<String, String>>,
    val stressCalibration: NightSpecCalibrationStatus,
    val stressDayCategory: String,
    val stressZonesSummary: String,
    val resilienceCalibration: NightSpecCalibrationStatus,
    val resilienceLevelLabel: String,
)

data class NightSpecBedtimeNight(
    val day: String,
    val onsetHour24: Double,
    val wakeHour24: Double,
    val hitIdealWindow: Boolean,
)

data class NightSpecTypicalRangeRow(
    val id: String,
    val title: String,
    val unit: String,
    val latestText: String,
    val typicalRangeText: String,
    val statusLabel: String,
    val withinRange: Boolean,
)

data class NightSpecMyHealthModel(
    val cvaCalibration: NightSpecCalibrationStatus,
    val vascularAgeYears: Double?,
    val chronologicalAgeYears: Double?,
    val cvaComparisonLabel: String,
    val pwvMs: Double?,
    val pwvSegments: Int?,
    val vo2MaxValue: Double?,
    val vo2MaxIsJacksonEstimate: Boolean,
    val vo2MaxProvenanceBadge: String,
    val vo2MaxSummary: String,
    val sleepDebtCalibration: NightSpecCalibrationStatus,
    val sleepDebtMin: Double?,
    val sleepNeedHours: Double,
    val sleepDebtStateLabel: String,
    val sleepRegularityCalibration: NightSpecCalibrationStatus,
    val sleepRegularityScore: Int?,
    val sleepRegularityTier: NightSpecScoreTier,
    val idealBedStartHour24: Double,
    val idealBedEndHour24: Double,
    val medianWakeHour24: Double,
    val bedtimeAdherenceHitRatePct: Int?,
    val bedtimeNights: List<NightSpecBedtimeNight>,
    val typicalRanges: List<NightSpecTypicalRangeRow>,
)

data class NightSpecTimelineEvent(
    val clockHm: String,
    val title: String,
    val subtitle: String,
    val category: String,
)

data class NightSpecSnapshot(
    val selectedDay: String?,
    val availableDays: List<String>,
    val readiness: NightSpecPillarModel,
    val sleep: NightSpecPillarModel,
    val activity: NightSpecPillarModel,
    val insightPages: List<NightSpecInsightPage>,
    val sleepDetail: NightSpecSleepModel,
    val activityDetail: NightSpecActivityModel,
    val daytimeHr: NightSpecDaytimeHrModel,
    val oxygenBreathing: NightSpecOxygenBreathingModel,
    val temperature: NightSpecTemperatureModel,
    val symptomStress: NightSpecSymptomStressModel,
    val myHealth: NightSpecMyHealthModel,
    val timelineEvents: List<NightSpecTimelineEvent>,
    val batteryPct: Int?,
    val syncedHm: String?,
    val hasAnyData: Boolean,
)
