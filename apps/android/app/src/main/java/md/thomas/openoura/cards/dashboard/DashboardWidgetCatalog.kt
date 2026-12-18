package md.thomas.openoura.cards.dashboard

import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.trends.TrendMetric
import java.util.Locale

/**
 * Pure JVM registry of all 128 pinnable Dashboard widgets across Overview summaries (5),
 * the 8 wearable data domains (103), Trend Engine charts (9), and DNA Lab panels (11).
 *
 * Every ID uses a stable `<namespace>:<key>` format matching the real entry keys emitted
 * by each domain builder, [TrendMetric.id], and DNA Lab panel renderer.
 */
object DashboardWidgetCatalog {

    const val OVERVIEW_PREFIX: String = "overview:"
    const val HEART_PREFIX: String = "heart:"
    const val SLEEP_PREFIX: String = "sleep:"
    const val ACTIVITY_PREFIX: String = "activity:"
    const val RECOVERY_PREFIX: String = "recovery:"
    const val BODY_PREFIX: String = "body:"
    const val RHYTHM_PREFIX: String = "rhythm:"
    const val LINKS_PREFIX: String = "links:"
    const val RING_PREFIX: String = "ring:"
    const val TREND_PREFIX: String = "trend:"
    const val DNA_PREFIX: String = "dna:"

    private val overviewWidgets: List<DashboardWidgetSpec> = listOf(
        DashboardWidgetSpec(
            id = "${OVERVIEW_PREFIX}today",
            title = "Today's Summary",
            subtitle = "Sleep and activity overview for your latest day.",
            group = WidgetGroup.OVERVIEW,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${OVERVIEW_PREFIX}vitals",
            title = "Vitals Grid",
            subtitle = "Nightly HRV, heart rate with live fallback, skin temp, and blood oxygen.",
            group = WidgetGroup.OVERVIEW,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${OVERVIEW_PREFIX}digest",
            title = "Daily Digest",
            subtitle = "One-line summary generated from your latest ring data.",
            group = WidgetGroup.OVERVIEW,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${OVERVIEW_PREFIX}cardio_summary",
            title = "Cardio & VO2max",
            subtitle = "Compact vascular age and estimated aerobic capacity card.",
            group = WidgetGroup.OVERVIEW,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${OVERVIEW_PREFIX}device_summary",
            title = "Ring Status",
            subtitle = "Serial, firmware, battery, sync timestamp, and stored history counts.",
            group = WidgetGroup.OVERVIEW,
            domain = null,
            dayOneLive = true,
        ),
    )

    private val heartWidgets: List<DashboardWidgetSpec> = listOf(
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}live_hr",
            title = "Live Heart Rate",
            subtitle = "Most recent pulse, recent readings strip, and beats logged today.",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}hourly_hr",
            title = "Hourly Heart Rate",
            subtitle = "Hour-by-hour pulse range whiskers, percentile boxes, and medians.",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}hr_spread",
            title = "Daytime HR Spread",
            subtitle = "5 bpm heart rate histogram with P10, median, P90, and IQR.",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}hr_zones",
            title = "Heart Rate Zones",
            subtitle = "Heartbeats split across physiological zones via Tanaka and Karvonen.",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}time_domain_hrv",
            title = "IBI Spread & HTI",
            subtitle = "Beat-to-beat interval histogram, triangular index, SDNN, RMSSD, and pNN50.",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}poincare_stress",
            title = "Poincare & Stress",
            subtitle = "Consecutive beat cluster plot, SD1/SD2 ellipse, and Baevsky stress index.",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}lomb_scargle",
            title = "Autonomic Spectrum",
            subtitle = "Lomb-Scargle LF/HF spectral balance directly from uneven beat intervals.",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}dfa_alpha1",
            title = "Fractal DFA Alpha1",
            subtitle = "Short-term fractal heartbeat scaling across 4 to 16 beat windows.",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}prsa_dc_ac",
            title = "Vagal Braking (PRSA)",
            subtitle = "Phase-rectified deceleration and acceleration capacity across heartbeats.",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}resting_hr",
            title = "Resting Heart Rate",
            subtitle = "Nightly lowest heart rate trend compared with NHANES adult norms.",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}nocturnal_dip",
            title = "Nocturnal HR Dip",
            subtitle = "Overnight heart rate drop percentage relative to daytime pulse.",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}nocturnal_curve",
            title = "Nocturnal HR Curve",
            subtitle = "Overnight heart rate nadir timing, curve shape, and half-night shift.",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}vo2max_fitness",
            title = "VO2max Fitness",
            subtitle = "Estimated aerobic capacity against age and sex FRIEND registry norms.",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}vascular_age",
            title = "Vascular Age",
            subtitle = "Estimated vascular age and pulse wave velocity against arterial norms.",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = false,
        ),
    )

    private val sleepWidgets: List<DashboardWidgetSpec> = listOf(
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_duration_need",
            title = "Sleep vs Need",
            subtitle = "Nightly sleep duration compared against your personal sleep need.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_debt",
            title = "Sleep Debt",
            subtitle = "14-day decayed sleep shortfall and estimated recovery pace.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_duration_spread",
            title = "Duration Spread",
            subtitle = "Night-to-night sleep length distribution and recommended band hit rate.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_naps",
            title = "Daytime Naps",
            subtitle = "Nap frequency, duration, late-nap timing, and daytime sleep share.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_timing_bars",
            title = "Bed & Wake Window",
            subtitle = "Recent primary sleep windows mapped with median bed and wake guides.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_schedule_consistency",
            title = "Schedule Consistency",
            subtitle = "Circular bedtime and wake time clustering and day-to-day shift.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_regularity_index",
            title = "Sleep Regularity Index",
            subtitle = "Consecutive-day sleep-wake clock consistency on a 0 to 100 scale.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_efficiency",
            title = "Sleep Efficiency",
            subtitle = "Share of time in bed spent asleep against the 85% benchmark.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_sol_waso",
            title = "Latency & WASO",
            subtitle = "Sleep onset latency and wake after sleep onset against NSF norms.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_fragmentation",
            title = "Sleep Fragmentation",
            subtitle = "Stage transitions per asleep hour and discrete overnight awakenings.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_architecture_norms",
            title = "Stages vs Age Norms",
            subtitle = "Deep, REM, light, and wake shares against age-matched PSG norms.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_ultradian_balance",
            title = "Night Half Balance",
            subtitle = "First-half deep sleep and second-half REM ultradian distribution.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_cycles_rem_latency",
            title = "Cycles & REM Latency",
            subtitle = "Completed ultradian sleep cycles and minutes from onset to first REM.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
    )

    private val activityWidgets: List<DashboardWidgetSpec> = listOf(
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_live_met",
            title = "Live MET Stream",
            subtitle = "Minute-by-minute movement intensity today from raw ring telemetry.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_live_motion",
            title = "Live Motion",
            subtitle = "Accelerometer movement duration and intensity captured today.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_vilpa",
            title = "Vigorous Bursts",
            subtitle = "Short 1 to 2 minute vigorous lifestyle bursts (VILPA) and brisk bouts.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_steps_tier",
            title = "Steps & Tier",
            subtitle = "Daily steps on the Tudor-Locke index with 7d and 30d averages.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_distance_miles",
            title = "Distance in Miles",
            subtitle = "Daily statute miles, rolling 7d and 30d totals, and stride length.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_energy_pal",
            title = "Energy & PAL",
            subtitle = "Active versus resting calories and Physical Activity Level band.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_streaks_bests",
            title = "Streaks & Bests",
            subtitle = "Consecutive 7.5k and 10k step streaks and all-time single-day highs.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_intensity_zones",
            title = "Daily Intensity Zones",
            subtitle = "Daily sedentary, light, moderate, and vigorous MET zone breakdown.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_who_goal",
            title = "WHO Movement Goal",
            subtitle = "Weekly weighted moderate and vigorous minutes against WHO 2020 targets.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_peak_mx",
            title = "Peak Intensity MX",
            subtitle = "Sustained MET intensity across your top 15, 30, 60, and 120 minutes.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_sitting_bouts",
            title = "Sitting Bouts",
            subtitle = "Unbroken waking sitting stretches, 30m+ and 60m+ bouts, and breaks.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_active_hours",
            title = "Active Hours",
            subtitle = "Distinct waking clock hours with movement against the 12-hour goal.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_workouts",
            title = "Detected Workouts",
            subtitle = "On-device detected exercise sessions, weekly minutes, and activity mix.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = false,
        ),
    )

    private val recoveryWidgets: List<DashboardWidgetSpec> = listOf(
        DashboardWidgetSpec(
            id = "${RECOVERY_PREFIX}open_readiness",
            title = "Open Readiness",
            subtitle = "Transparent weighted readiness score across HRV, RHR, sleep, and load.",
            group = WidgetGroup.RECOVERY,
            domain = DataDomain.RECOVERY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RECOVERY_PREFIX}hrv_swc_corridor",
            title = "HRV SWC Corridor",
            subtitle = "7-day rolling ln(RMSSD) against your personal 28-day normal corridor.",
            group = WidgetGroup.RECOVERY,
            domain = DataDomain.RECOVERY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RECOVERY_PREFIX}hrv_cv_stability",
            title = "HRV Stability",
            subtitle = "7-day ln(RMSSD) coefficient of variation and adaptation trend.",
            group = WidgetGroup.RECOVERY,
            domain = DataDomain.RECOVERY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RECOVERY_PREFIX}rhr_baseline_deviation",
            title = "Resting HR Shift",
            subtitle = "Nightly resting heart rate compared against causal 14d and 60d baselines.",
            group = WidgetGroup.RECOVERY,
            domain = DataDomain.RECOVERY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RECOVERY_PREFIX}autonomic_quadrant",
            title = "Autonomic Balance",
            subtitle = "Paired nightly RHR and HRV quadrants separating primed from strained.",
            group = WidgetGroup.RECOVERY,
            domain = DataDomain.RECOVERY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RECOVERY_PREFIX}ewma_acwr",
            title = "Workload Ratio",
            subtitle = "7-day acute versus 28-day chronic EWMA workload ratio gauge.",
            group = WidgetGroup.RECOVERY,
            domain = DataDomain.RECOVERY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RECOVERY_PREFIX}foster_monotony_strain",
            title = "Training Monotony",
            subtitle = "7-day Foster monotony and weekly strain for hard/easy load contrast.",
            group = WidgetGroup.RECOVERY,
            domain = DataDomain.RECOVERY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RECOVERY_PREFIX}banister_pmc",
            title = "Fitness & Form",
            subtitle = "Banister 42-day fitness (CTL), 7-day fatigue (ATL), and form (TSB).",
            group = WidgetGroup.RECOVERY,
            domain = DataDomain.RECOVERY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RECOVERY_PREFIX}strain_vs_recovery",
            title = "Strain vs Recovery",
            subtitle = "3-day external load z-score paired with internal autonomic response.",
            group = WidgetGroup.RECOVERY,
            domain = DataDomain.RECOVERY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RECOVERY_PREFIX}recovery_streaks",
            title = "Recovery Streaks",
            subtitle = "Consecutive nights staying inside personal HRV and RHR recovery bounds.",
            group = WidgetGroup.RECOVERY,
            domain = DataDomain.RECOVERY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RECOVERY_PREFIX}parasympathetic_rebound",
            title = "Rebound Speed",
            subtitle = "Days for nightly HRV to return to baseline after high-load blocks.",
            group = WidgetGroup.RECOVERY,
            domain = DataDomain.RECOVERY,
            dayOneLive = false,
        ),
    )

    private val bodyWidgets: List<DashboardWidgetSpec> = listOf(
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_live_skin_temp",
            title = "Live Skin Temp",
            subtitle = "Current finger skin temperature, today's range, and hourly rate.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_raw_thermal_trace",
            title = "Raw Thermal Trace",
            subtitle = "Continuous synced skin temperature curve with median and IQR.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_nightly_temp_deviation",
            title = "Nightly Temp Deviation",
            subtitle = "Nightly skin temperature offset in °F against causal 30-day baseline.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_thermal_stability",
            title = "Thermal Stability & Slope",
            subtitle = "14-night thermal variability, 7-day drift slope, and warm streaks.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_overnight_temp_curve",
            title = "Overnight Temp Curve",
            subtitle = "Overnight finger warming at onset, plateau, and pre-wake cooling.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_respiratory_rate",
            title = "Nocturnal Breath Rate",
            subtitle = "Overnight breathing rate compared with personal baseline and norms.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_respiratory_stability",
            title = "Breath Rate Stability",
            subtitle = "14-night respiratory SD, IQR, CV%, and sustained 3-night shifts.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_spo2_summary",
            title = "Nightly Blood Oxygen",
            subtitle = "Overnight SpO2 average, nadir, time at or above 95%, and T90.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_spo2_dips",
            title = "Overnight O2 Dips",
            subtitle = "Discrete overnight SpO2 drops of 3% or more and estimated dips/hr.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_symptom_radar",
            title = "Symptom Radar",
            subtitle = "Multi-signal overnight shift detector across temp, breath, RHR, and HRV.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_mass_range",
            title = "Body Mass & Range",
            subtitle = "BMI placement, WHO healthy weight range in lbs, and Devine reference.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_resting_metabolism",
            title = "Resting Metabolism & BSA",
            subtitle = "Mifflin-St Jeor resting metabolic rate and Mosteller body surface area.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_compartments",
            title = "Body Compartments",
            subtitle = "Regression estimates for lean mass, total body water, and body fat.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = true,
        ),
    )

    private val rhythmWidgets: List<DashboardWidgetSpec> = listOf(
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}hr_clock",
            title = "24-Hour Heart Rate",
            subtitle = "Heart rate median and range whiskers across the 24-hour clock.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}activity_clock",
            title = "24-Hour Activity Clock",
            subtitle = "Cross-day median hourly MET profile and interquartile band.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}temp_clock",
            title = "24-Hour Skin Temp",
            subtitle = "Hourly finger skin temperature profile and evening warming rise.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}activity_cosinor",
            title = "Activity Cosinor Fit",
            subtitle = "24-hour cosine wave MESOR, amplitude, and activity acrophase peak.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}hr_cosinor",
            title = "Heart Rate Cosinor",
            subtitle = "Circadian heart rate peak, overnight trough, and lag vs activity.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}biphasic_rhythm",
            title = "Biphasic 12h Rhythm",
            subtitle = "24h plus 12h Fourier model detecting afternoon dips in movement.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}phase_alignment",
            title = "Circadian Phase Map",
            subtitle = "24-hour dial aligning sleep midpoint, L5 rest, HR nadir, and peak.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}npcra_m10_l5",
            title = "Active vs Rest Amplitude",
            subtitle = "Most active 10h (M10), quietest 5h (L5), and relative amplitude.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}is_iv_stability",
            title = "Stability & Fragmentation",
            subtitle = "Interdaily Stability (IS) across days and Intradaily Variability (IV).",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}peak_activity_drift",
            title = "Daily Peak Drift",
            subtitle = "Circular day-to-day stability and drift of your daily activity peak.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}chronotype_msfsc",
            title = "Chronotype Estimate",
            subtitle = "Sleep-debt-corrected free-day midpoint (MSFsc) from lark to owl.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}social_jetlag",
            title = "Social Jetlag",
            subtitle = "Workday versus weekend sleep midpoint shift and SJLsc.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}weekly_rhythm",
            title = "Weekly Rhythm",
            subtitle = "Monday through Sunday patterns for steps, miles, sleep, and HRV.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}weekday_vs_weekend",
            title = "Weekday vs Weekend",
            subtitle = "Direct workday versus weekend contrast across sleep, steps, and HRV.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = false,
        ),
    )

    private val linksWidgets: List<DashboardWidgetSpec> = listOf(
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}links_strongest",
            title = "Strongest Links",
            subtitle = "FDR-verified top metric pairs ranked by Spearman correlation.",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}links_matrix",
            title = "Correlation Matrix",
            subtitle = "8 by 8 symmetric Spearman heatmap across sleep, cardiac, temp, and steps.",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}links_activity_recovery",
            title = "Activity and Recovery",
            subtitle = "How daytime steps and calories relate to that night's HRV and RHR.",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}links_activity_sleep",
            title = "Activity and Sleep",
            subtitle = "How daytime movement relates to that night's sleep length and efficiency.",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}links_bedtime_recovery",
            title = "Bedtime and Recovery",
            subtitle = "How later bedtimes shift nightly HRV, resting HR, and sleep length.",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}links_sleep_next_activity",
            title = "Sleep and Next Activity",
            subtitle = "How overnight sleep duration relates to next-day steps and calories.",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}links_thermal_cardiac",
            title = "Thermal Cardiac Coupling",
            subtitle = "Nightly RHR and HRV shift per degree of skin temp change and Q10.",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}links_exp_activity",
            title = "Active vs Quiet Days",
            subtitle = "N-of-1 median split comparing recovery after high-step vs quiet days.",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}links_exp_bedtime",
            title = "Early vs Late Bedtime",
            subtitle = "N-of-1 median split comparing early versus late bedtimes on vitals.",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}links_exp_sleep_threshold",
            title = "Short vs Full Sleep",
            subtitle = "N-of-1 comparison of under-7h versus 7h+ nights on next-day activity.",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}links_live_hr_motion",
            title = "Live HR and Motion",
            subtitle = "Intraday 5-minute heart rate response to real-time movement.",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}links_live_hr_temp",
            title = "Live HR and Temp",
            subtitle = "Intraday 5-minute coupling between heart rate and finger skin temp.",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}links_lag_explorer",
            title = "Lag Explorer",
            subtitle = "Same-evening (Lag 0) versus next-day carryover (Lag 1) correlations.",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = false,
        ),
    )

    private val ringWidgets: List<DashboardWidgetSpec> = listOf(
        DashboardWidgetSpec(
            id = "${RING_PREFIX}ring_battery_drain",
            title = "Battery Drain",
            subtitle = "Active discharge curve, drain rate per day, and estimated hours left.",
            group = WidgetGroup.RING,
            domain = DataDomain.RING,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${RING_PREFIX}ring_charge_cycles",
            title = "Charge Cycles",
            subtitle = "Detected charge sessions, average gain, and equivalent full cycles.",
            group = WidgetGroup.RING,
            domain = DataDomain.RING,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RING_PREFIX}ring_battery_voltage",
            title = "Battery Voltage",
            subtitle = "Cell voltage across charge bands and headroom above 3400 mV.",
            group = WidgetGroup.RING,
            domain = DataDomain.RING,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${RING_PREFIX}ring_sensor_streams",
            title = "Sensor Streams",
            subtitle = "Packet counts and volume shares across all synced ring sensor families.",
            group = WidgetGroup.RING,
            domain = DataDomain.RING,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${RING_PREFIX}ring_ppg_quality",
            title = "PPG Signal Quality",
            subtitle = "Optical pulse clean yield, firmware pass rate, and jump artifact rate.",
            group = WidgetGroup.RING,
            domain = DataDomain.RING,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${RING_PREFIX}ring_feature_sessions",
            title = "Feature Sessions",
            subtitle = "Background ring feature starts, completions, interruptions, and errors.",
            group = WidgetGroup.RING,
            domain = DataDomain.RING,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${RING_PREFIX}ring_wear_state",
            title = "Wear & Ring State",
            subtitle = "Timeline of worn, off-finger, and charger intervals from ring events.",
            group = WidgetGroup.RING,
            domain = DataDomain.RING,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${RING_PREFIX}ring_hourly_coverage",
            title = "Hourly Coverage",
            subtitle = "Heatmap of active recording hours, gaps, and continuous streaks.",
            group = WidgetGroup.RING,
            domain = DataDomain.RING,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${RING_PREFIX}ring_storage_inventory",
            title = "Storage Inventory",
            subtitle = "Local SQLite event totals, decoded share, days stored, and ingest rate.",
            group = WidgetGroup.RING,
            domain = DataDomain.RING,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${RING_PREFIX}ring_ble_sync",
            title = "BLE Sync Cadence",
            subtitle = "Bluetooth sync sessions, median sync interval, and freshness status.",
            group = WidgetGroup.RING,
            domain = DataDomain.RING,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${RING_PREFIX}ring_rtc_clock",
            title = "RTC Clock Health",
            subtitle = "Ring crystal drift in ppm and s/day, boot epochs, and clock residuals.",
            group = WidgetGroup.RING,
            domain = DataDomain.RING,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${RING_PREFIX}ring_hardware_diagnostics",
            title = "Hardware & Firmware",
            subtitle = "Serial, firmware and bootloader versions, reboots, and self-test packets.",
            group = WidgetGroup.RING,
            domain = DataDomain.RING,
            dayOneLive = true,
        ),
    )

    private val trendWidgets: List<DashboardWidgetSpec> = TrendMetric.entries.map { metric ->
        DashboardWidgetSpec(
            id = "$TREND_PREFIX${metric.id}",
            title = "${metric.title} Trend",
            subtitle = metric.caption,
            group = WidgetGroup.TRENDS,
            domain = null,
            dayOneLive = false,
        )
    }

    private val dnaWidgets: List<DashboardWidgetSpec> = listOf(
        DashboardWidgetSpec(
            id = "${DNA_PREFIX}coverage",
            title = "Genome Call Quality",
            subtitle = "Catalog call rate, uncalled sites, and polygenic score SNP coverage.",
            group = WidgetGroup.DNA,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${DNA_PREFIX}category_matrix",
            title = "Category Balance",
            subtitle = "Distribution of favorable, neutral, and watch variants across 8 domains.",
            group = WidgetGroup.DNA,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${DNA_PREFIX}pgx",
            title = "Pharmacogenomics Panel",
            subtitle = "Drug-metabolizing enzymes (CYP2C19, CYP2C9, NAT2) and transporters.",
            group = WidgetGroup.DNA,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${DNA_PREFIX}nutrigenomics",
            title = "Nutrigenomics & Methylation",
            subtitle = "MTHFR, HFE iron regulation, vitamin D, caffeine, and nutrient pathways.",
            group = WidgetGroup.DNA,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${DNA_PREFIX}athletic",
            title = "Athletic & Recovery",
            subtitle = "Power vs endurance spectrum, aerobic delivery, and connective-tissue loci.",
            group = WidgetGroup.DNA,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${DNA_PREFIX}sleep",
            title = "Sleep & Circadian",
            subtitle = "Genetic chronotype clock, sleep depth, and caffeine-arousal variants.",
            group = WidgetGroup.DNA,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${DNA_PREFIX}cardio",
            title = "Cardiometabolic & ApoE",
            subtitle = "APOE haplotype alongside lipid, vascular, clotting, and glucose loci.",
            group = WidgetGroup.DNA,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${DNA_PREFIX}neuro",
            title = "Neuro & Stress Response",
            subtitle = "COMT Val158Met spectrum, neurotransmitter, plasticity, and aging loci.",
            group = WidgetGroup.DNA,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${DNA_PREFIX}immune",
            title = "Immune & Oxidative",
            subtitle = "Antioxidant defense, cytokine signaling, and mucosal immunity loci.",
            group = WidgetGroup.DNA,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${DNA_PREFIX}sensory",
            title = "Sensory & Physical Traits",
            subtitle = "TAS2R38 bitter taste, MC1R pigmentation, smell, hair, and reflex traits.",
            group = WidgetGroup.DNA,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${DNA_PREFIX}scores",
            title = "Composite & PGS Gauges",
            subtitle = "Illustrative composite scores and fetched EBI PGS Catalog gauges.",
            group = WidgetGroup.DNA,
            domain = null,
            dayOneLive = true,
        ),
    )

    /** Complete ordered catalog of all 128 pinnable Dashboard widgets. */
    val all: List<DashboardWidgetSpec> = buildList(128) {
        addAll(overviewWidgets)
        addAll(heartWidgets)
        addAll(sleepWidgets)
        addAll(activityWidgets)
        addAll(recoveryWidgets)
        addAll(bodyWidgets)
        addAll(rhythmWidgets)
        addAll(linksWidgets)
        addAll(ringWidgets)
        addAll(trendWidgets)
        addAll(dnaWidgets)
    }

    private val indexById: Map<String, DashboardWidgetSpec> = all.associateBy { it.id }

    private val indexByGroup: Map<WidgetGroup, List<DashboardWidgetSpec>> = all.groupBy { it.group }

    private val searchHaystackById: Map<String, String> = all.associate { spec ->
        val domainText = spec.domain?.title.orEmpty()
        spec.id to "${spec.title} ${spec.subtitle} ${spec.id} ${spec.group.label} $domainText"
            .lowercase(Locale.US)
    }

    /** Looks up a widget descriptor by its exact stable ID, or null if unknown. */
    fun byId(id: String): DashboardWidgetSpec? = indexById[id]

    /** Returns all widgets belonging to [group] in canonical display order. */
    fun byGroup(group: WidgetGroup): List<DashboardWidgetSpec> = indexByGroup[group].orEmpty()

    /** Returns every widget marked live on Day 1 without requiring multi-night history. */
    fun dayOneWidgets(): List<DashboardWidgetSpec> = all.filter { it.dayOneLive }

    /**
     * Filters the catalog by optional [group], [dayOneOnly] flag, and case-insensitive
     * multi-token [query] matched against title, subtitle, ID, group label, and domain title.
     */
    fun filter(
        query: String = "",
        group: WidgetGroup? = null,
        dayOneOnly: Boolean = false,
    ): List<DashboardWidgetSpec> {
        val base = if (group != null) byGroup(group) else all
        val tokens = query.trim()
            .lowercase(Locale.US)
            .split(WHITESPACE_REGEX)
            .filter { it.isNotEmpty() }

        return base.filter { spec ->
            if (dayOneOnly && !spec.dayOneLive) return@filter false
            if (tokens.isEmpty()) return@filter true
            val haystack = searchHaystackById[spec.id].orEmpty()
            tokens.all { token -> haystack.contains(token) }
        }
    }

    /** Extracts the [DataDomain] and domain card entry key for any registered domain widget ID. */
    fun extractDomainCardKey(widgetId: String): Pair<DataDomain, String>? {
        val spec = byId(widgetId) ?: return null
        val domain = spec.domain ?: return null
        val key = widgetId.substringAfter(':', missingDelimiterValue = "")
            .takeIf { it.isNotEmpty() } ?: return null
        return domain to key
    }

    /** Extracts the [TrendMetric.id] for any registered Trend Engine widget ID. */
    fun extractTrendMetricId(widgetId: String): String? {
        val spec = byId(widgetId) ?: return null
        if (spec.group != WidgetGroup.TRENDS) return null
        return widgetId.removePrefix(TREND_PREFIX).takeIf { it.isNotEmpty() }
    }

    /** Extracts the panel key (e.g. `cardio`, `pgx`, `scores`) for any registered DNA widget ID. */
    fun extractDnaCardKey(widgetId: String): String? {
        val spec = byId(widgetId) ?: return null
        if (spec.group != WidgetGroup.DNA) return null
        return widgetId.removePrefix(DNA_PREFIX).takeIf { it.isNotEmpty() }
    }

    /** Extracts the overview card key (e.g. `today`, `vitals`) for any registered Overview widget ID. */
    fun extractOverviewKey(widgetId: String): String? {
        val spec = byId(widgetId) ?: return null
        if (spec.group != WidgetGroup.OVERVIEW) return null
        return widgetId.removePrefix(OVERVIEW_PREFIX).takeIf { it.isNotEmpty() }
    }

    private val WHITESPACE_REGEX = Regex("\\s+")
}
