package md.thomas.openoura.cards.dashboard

import md.thomas.openoura.cards.core.DataDomain
import md.thomas.openoura.trends.TrendMetric
import java.util.Locale

/**
 * Pure JVM registry of all 142 pinnable Dashboard widgets across Overview summaries (5),
 * the 8 wearable data domains (116), Trend Engine charts (9), and DNA Lab panels (12).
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
            subtitle = "Sleep and activity summary for your latest day.",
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
            subtitle = "Short daily recap built from your latest ring data.",
            group = WidgetGroup.OVERVIEW,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${OVERVIEW_PREFIX}cardio_summary",
            title = "Cardio & VO2max",
            subtitle = "Estimated vascular age and aerobic fitness at a glance.",
            group = WidgetGroup.OVERVIEW,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${OVERVIEW_PREFIX}device_summary",
            title = "Ring Status",
            subtitle = "Serial, firmware, battery, last sync time, and stored history.",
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
            subtitle = "Hour by hour pulse range, middle spread, and hourly medians.",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}hr_spread",
            title = "Daytime HR Spread",
            subtitle = "Where your heart rate spends most of the day in 5 bpm buckets.",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}hr_zones",
            title = "Heart Rate Zones",
            subtitle = "Time spent across heart rate intensity zones (Tanaka and Karvonen).",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}time_domain_hrv",
            title = "IBI Spread & HTI",
            subtitle = "How much the time between heartbeats varies (HTI, SDNN, RMSSD, pNN50).",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}poincare_stress",
            title = "Poincare & Stress",
            subtitle = "Back to back heartbeat scatter (SD1/SD2) and Baevsky stress index.",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}lomb_scargle",
            title = "Autonomic Spectrum",
            subtitle = "Slow (LF) vs fast (HF) heartbeat rhythm balance via Lomb-Scargle.",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}dfa_alpha1",
            title = "Fractal DFA Alpha1",
            subtitle = "Heartbeat rhythm complexity (DFA alpha1) across 4 to 16 beat windows.",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}prsa_dc_ac",
            title = "Vagal Braking (PRSA)",
            subtitle = "How strongly your heart slows down vs speeds up beat to beat (PRSA).",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}resting_hr",
            title = "Resting Heart Rate",
            subtitle = "Nightly lowest heart rate trend compared with adult norms (NHANES).",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}nocturnal_dip",
            title = "Nocturnal HR Dip",
            subtitle = "How much your heart rate drops overnight relative to daytime pulse.",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}nocturnal_curve",
            title = "Nocturnal HR Curve",
            subtitle = "When your heart rate hits its overnight low and how the curve shifts.",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}vo2max_fitness",
            title = "VO2max Fitness",
            subtitle = "Estimated aerobic fitness compared with age and sex norms (FRIEND).",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}vascular_age",
            title = "Vascular Age",
            subtitle = "Estimated vascular age and pulse wave velocity vs arterial norms.",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}nocturnal_hrv_curve",
            title = "Overnight HRV Curve",
            subtitle = "Hour by hour overnight HRV curve compared with your 14 night normal range.",
            group = WidgetGroup.HEART,
            domain = DataDomain.HEART,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${HEART_PREFIX}aerobic_efficiency",
            title = "Aerobic Efficiency",
            subtitle = "Daily movement output per beat above resting heart rate across 30d, 90d, and all time.",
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
            subtitle = "14 day rolling sleep shortfall and estimated recovery pace.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_duration_spread",
            title = "Duration Spread",
            subtitle = "Night to night sleep length spread and target range hit rate.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_naps",
            title = "Daytime Naps",
            subtitle = "Nap count, length, late afternoon nap timing, and daytime sleep share.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_timing_bars",
            title = "Bed & Wake Window",
            subtitle = "Recent main sleep windows plotted against your usual bed and wake times.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_schedule_consistency",
            title = "Schedule Consistency",
            subtitle = "How tightly your bed and wake times cluster from day to day.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_regularity_index",
            title = "Sleep Regularity Index",
            subtitle = "Day to day sleep and wake clock steadiness on a 0 to 100 scale.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_efficiency",
            title = "Sleep Efficiency",
            subtitle = "Share of time in bed spent asleep vs the 85% benchmark.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_sol_waso",
            title = "Latency & WASO",
            subtitle = "Time to fall asleep (latency) and time awake during the night (WASO).",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_fragmentation",
            title = "Sleep Fragmentation",
            subtitle = "Stage switches per sleep hour and overnight awakenings.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_architecture_norms",
            title = "Stages vs Age Norms",
            subtitle = "Deep, REM, light, and awake shares compared with age norms.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_ultradian_balance",
            title = "Night Half Balance",
            subtitle = "Deep sleep in the first half of the night vs REM in the second half.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_cycles_rem_latency",
            title = "Cycles & REM Latency",
            subtitle = "Completed 90 minute sleep cycles and minutes until first REM.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_architecture_stream",
            title = "Sleep Stage Stream",
            subtitle = "Stacked Deep, REM, Light, and Awake streamgraph across 7d, 30d, 90d, and all time.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}sleep_stage_transitions",
            title = "Stage Transitions",
            subtitle = "Directed chord flow showing how your sleep shifts between Deep, REM, Light, and Awake.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${SLEEP_PREFIX}overnight_restlessness",
            title = "Overnight Restlessness",
            subtitle = "Minute by minute overnight movement spikes and stillness consolidation strip.",
            group = WidgetGroup.SLEEP,
            domain = DataDomain.SLEEP,
            dayOneLive = false,
        ),
    )

    private val activityWidgets: List<DashboardWidgetSpec> = listOf(
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_live_met",
            title = "Live MET Stream",
            subtitle = "Minute by minute movement intensity today from raw ring telemetry.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_live_motion",
            title = "Live Motion",
            subtitle = "Movement duration and intensity captured today by the accelerometer.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_vilpa",
            title = "Vigorous Bursts",
            subtitle = "Short 1 to 2 minute vigorous daily bursts (VILPA) and brisk bouts.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_steps_tier",
            title = "Steps & Tier",
            subtitle = "Daily steps on the Tudor-Locke scale with 7d and 30d averages.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_distance_miles",
            title = "Distance in Miles",
            subtitle = "Daily miles walked or run, rolling 7d and 30d totals, and stride length.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_energy_pal",
            title = "Energy & PAL",
            subtitle = "Active vs resting calories and overall Physical Activity Level (PAL).",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_streaks_bests",
            title = "Streaks & Bests",
            subtitle = "Consecutive 7.5k and 10k step streaks and all time single day highs.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_intensity_zones",
            title = "Daily Intensity Zones",
            subtitle = "Daily sitting, light, moderate, and vigorous movement breakdown.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_who_goal",
            title = "WHO Movement Goal",
            subtitle = "Weekly moderate and vigorous minutes vs WHO 2020 movement targets.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_peak_mx",
            title = "Peak Intensity MX",
            subtitle = "Hardest sustained effort across your top 15, 30, 60, and 120 minutes.",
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
            subtitle = "Waking hours with movement counted toward a 12 hour daily goal.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}activity_workouts",
            title = "Detected Workouts",
            subtitle = "Detected exercise sessions, weekly minutes, and activity mix.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${ACTIVITY_PREFIX}intraday_pace_cone",
            title = "Daily Movement Pace",
            subtitle = "Cumulative daytime movement pace vs your 14 day band with bedtime projection.",
            group = WidgetGroup.ACTIVITY,
            domain = DataDomain.ACTIVITY,
            dayOneLive = true,
        ),
    )

    private val recoveryWidgets: List<DashboardWidgetSpec> = listOf(
        DashboardWidgetSpec(
            id = "${RECOVERY_PREFIX}open_readiness",
            title = "Open Readiness",
            subtitle = "Open readiness score combining HRV, resting HR, sleep, and training load.",
            group = WidgetGroup.RECOVERY,
            domain = DataDomain.RECOVERY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RECOVERY_PREFIX}hrv_swc_corridor",
            title = "HRV SWC Corridor",
            subtitle = "7 day HRV trend against your personal 28 day normal band (SWC).",
            group = WidgetGroup.RECOVERY,
            domain = DataDomain.RECOVERY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RECOVERY_PREFIX}hrv_cv_stability",
            title = "HRV Stability",
            subtitle = "Day to day HRV steadiness (7 day CV%) and adaptation trend.",
            group = WidgetGroup.RECOVERY,
            domain = DataDomain.RECOVERY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RECOVERY_PREFIX}rhr_baseline_deviation",
            title = "Resting HR Shift",
            subtitle = "Nightly resting heart rate compared against prior 14d and 60d baselines.",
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
            subtitle = "7 day recent load vs 28 day baseline load ratio (EWMA ACWR).",
            group = WidgetGroup.RECOVERY,
            domain = DataDomain.RECOVERY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RECOVERY_PREFIX}foster_monotony_strain",
            title = "Training Monotony",
            subtitle = "7 day Foster training monotony and weekly strain for hard vs easy mix.",
            group = WidgetGroup.RECOVERY,
            domain = DataDomain.RECOVERY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RECOVERY_PREFIX}banister_pmc",
            title = "Fitness & Form",
            subtitle = "42 day fitness (CTL), 7 day fatigue (ATL), and freshness form (TSB).",
            group = WidgetGroup.RECOVERY,
            domain = DataDomain.RECOVERY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RECOVERY_PREFIX}strain_vs_recovery",
            title = "Strain vs Recovery",
            subtitle = "3 day activity load paired with how well your HRV and RHR absorbed it.",
            group = WidgetGroup.RECOVERY,
            domain = DataDomain.RECOVERY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RECOVERY_PREFIX}recovery_streaks",
            title = "Recovery Streaks",
            subtitle = "Consecutive nights inside your personal HRV and resting HR bounds.",
            group = WidgetGroup.RECOVERY,
            domain = DataDomain.RECOVERY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RECOVERY_PREFIX}parasympathetic_rebound",
            title = "Rebound Speed",
            subtitle = "Days for nightly HRV to bounce back after heavy training blocks.",
            group = WidgetGroup.RECOVERY,
            domain = DataDomain.RECOVERY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RECOVERY_PREFIX}biometric_radar",
            title = "Biometric Balance",
            subtitle = "6 axis spider radar comparing Sleep, HRV, RHR, Temp, Efficiency, and Activity to baseline.",
            group = WidgetGroup.RECOVERY,
            domain = DataDomain.RECOVERY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RECOVERY_PREFIX}daytime_restorative_ribbon",
            title = "Daytime Restorative State",
            subtitle = "15 minute daytime river separating Restored, Relaxed, Engaged, and High Load zones.",
            group = WidgetGroup.RECOVERY,
            domain = DataDomain.RECOVERY,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${RECOVERY_PREFIX}training_quadrant_trail",
            title = "Training Zone Trail",
            subtitle = "2D Primed, Build, Recover, and Overreach map with a 14 day trajectory trail.",
            group = WidgetGroup.RECOVERY,
            domain = DataDomain.RECOVERY,
            dayOneLive = false,
        ),
    )

    private val bodyWidgets: List<DashboardWidgetSpec> = listOf(
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_live_skin_temp",
            title = "Live Skin Temp",
            subtitle = "Current finger skin temperature, today's range, and hourly change.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_raw_thermal_trace",
            title = "Raw Thermal Trace",
            subtitle = "Continuous synced skin temperature curve with median and middle spread.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_nightly_temp_deviation",
            title = "Nightly Temp Deviation",
            subtitle = "Nightly skin temperature offset in °F vs your prior 30 day baseline.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_thermal_stability",
            title = "Thermal Stability & Slope",
            subtitle = "14 night temperature spread, 7 day drift slope, and warm night streaks.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_overnight_temp_curve",
            title = "Overnight Temp Curve",
            subtitle = "Overnight finger warming at sleep onset, steady plateau, and cooling before wake.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_respiratory_rate",
            title = "Nocturnal Breath Rate",
            subtitle = "Overnight breathing rate compared with personal baseline and adult norms.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_respiratory_stability",
            title = "Breath Rate Stability",
            subtitle = "14 night breathing rate spread (SD, IQR, CV%) and 3 night shifts.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_spo2_summary",
            title = "Nightly Blood Oxygen",
            subtitle = "Overnight blood oxygen average, lowest reading, time >= 95%, and T90.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_spo2_dips",
            title = "Overnight O2 Dips",
            subtitle = "Overnight blood oxygen drops of 3% or more and estimated dips per hour.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_symptom_radar",
            title = "Symptom Radar",
            subtitle = "Overnight shift check across skin temp, breathing rate, RHR, and HRV.",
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
            subtitle = "Mifflin-St Jeor resting calorie burn (BMR) and body surface area.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${BODY_PREFIX}body_compartments",
            title = "Body Compartments",
            subtitle = "Profile estimates for lean mass, total body water, and body fat.",
            group = WidgetGroup.BODY,
            domain = DataDomain.BODY,
            dayOneLive = true,
        ),
    )

    private val rhythmWidgets: List<DashboardWidgetSpec> = listOf(
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}hr_clock",
            title = "24 Hour Heart Rate",
            subtitle = "Heart rate median and range across the 24 hour clock.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}activity_clock",
            title = "24 Hour Activity Clock",
            subtitle = "Typical hourly movement level (MET) and middle 50% band.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}temp_clock",
            title = "24 Hour Skin Temp",
            subtitle = "Hourly finger skin temperature pattern and evening warming rise.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}activity_cosinor",
            title = "Activity Cosinor Fit",
            subtitle = "Daily activity wave fit showing average level, swing size, and peak hour.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}hr_cosinor",
            title = "Heart Rate Cosinor",
            subtitle = "Daily heart rate peak, overnight low, and lag behind activity.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}biphasic_rhythm",
            title = "Biphasic 12h Rhythm",
            subtitle = "24h and 12h wave fit spotting afternoon dips in daily movement.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}phase_alignment",
            title = "Circadian Phase Map",
            subtitle = "24 hour dial lining up sleep midpoint, quietest rest, HR low, and peak.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}npcra_m10_l5",
            title = "Active vs Rest Amplitude",
            subtitle = "Most active 10 hours (M10), quietest 5 hours (L5), and day/night swing.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}is_iv_stability",
            title = "Stability & Fragmentation",
            subtitle = "How steady your schedule is across days (IS) and how smooth each day is (IV).",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}peak_activity_drift",
            title = "Daily Peak Drift",
            subtitle = "Day to day steadiness and drift of your daily activity peak hour.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}chronotype_msfsc",
            title = "Chronotype Estimate",
            subtitle = "Free day sleep midpoint (MSFsc) placing you from early lark to night owl.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}social_jetlag",
            title = "Social Jetlag",
            subtitle = "Workday vs weekend sleep midpoint shift and sleep debt adjusted jetlag.",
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
            subtitle = "Workday vs weekend contrast across sleep, steps, and HRV.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}polar_energy_rose",
            title = "24h Energy Clock",
            subtitle = "24 petal polar rose plotting hourly movement intensity, pulse, and sleep arc.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${RHYTHM_PREFIX}consistency_calendar_grid",
            title = "Consistency Calendar",
            subtitle = "Multi week calendar heatmap tracking Sleep, HRV, and Steps across 30d, 90d, and all time.",
            group = WidgetGroup.RHYTHM,
            domain = DataDomain.RHYTHM,
            dayOneLive = false,
        ),
    )

    private val linksWidgets: List<DashboardWidgetSpec> = listOf(
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}links_strongest",
            title = "Strongest Links",
            subtitle = "Strongest metric pairs ranked by correlation after multiple testing control.",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}links_matrix",
            title = "Correlation Matrix",
            subtitle = "8 by 8 correlation grid across sleep, heart, skin temp, and steps.",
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
            subtitle = "How overnight sleep length relates to next day steps and calories.",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}links_thermal_cardiac",
            title = "Thermal Cardiac Coupling",
            subtitle = "How nightly RHR and HRV shift per degree of skin temp change (Q10).",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}links_exp_activity",
            title = "Active vs Quiet Days",
            subtitle = "Personal split comparing recovery after higher step days vs quieter days.",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}links_exp_bedtime",
            title = "Early vs Late Bedtime",
            subtitle = "Personal split comparing overnight vitals after early vs late bedtimes.",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}links_exp_sleep_threshold",
            title = "Short vs Full Sleep",
            subtitle = "Personal split comparing next day activity after under 7h vs 7h+ sleep.",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}links_live_hr_motion",
            title = "Live HR and Motion",
            subtitle = "5 minute heart rate response to live movement throughout the day.",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}links_live_hr_temp",
            title = "Live HR and Temp",
            subtitle = "5 minute link between daytime heart rate and finger skin temperature.",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}links_lag_explorer",
            title = "Lag Explorer",
            subtitle = "Same evening (Lag 0) vs next day carryover (Lag 1) correlations.",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}nocturnal_temp_hr_curve",
            title = "Overnight Temp & HR",
            subtitle = "Dual axis overnight skin temperature warming overlaid with heart rate drop.",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${LINKS_PREFIX}bedtime_sweet_spot",
            title = "Bedtime Sweet Spot",
            subtitle = "Smoothed curve pinpointing the 60 minute bedtime window with your best recovery.",
            group = WidgetGroup.LINKS,
            domain = DataDomain.LINKS,
            dayOneLive = false,
        ),
    )

    private val ringWidgets: List<DashboardWidgetSpec> = listOf(
        DashboardWidgetSpec(
            id = "${RING_PREFIX}ring_battery_drain",
            title = "Battery Drain",
            subtitle = "Active discharge curve, daily drain rate, and estimated hours left.",
            group = WidgetGroup.RING,
            domain = DataDomain.RING,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${RING_PREFIX}ring_charge_cycles",
            title = "Charge Cycles",
            subtitle = "Detected charge sessions, average charge gained, and full cycle count.",
            group = WidgetGroup.RING,
            domain = DataDomain.RING,
            dayOneLive = false,
        ),
        DashboardWidgetSpec(
            id = "${RING_PREFIX}ring_battery_voltage",
            title = "Battery Voltage",
            subtitle = "Battery voltage across charge levels and headroom above 3400 mV.",
            group = WidgetGroup.RING,
            domain = DataDomain.RING,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${RING_PREFIX}ring_sensor_streams",
            title = "Sensor Streams",
            subtitle = "Packet counts and share of data across all synced ring sensor families.",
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
            subtitle = "Background ring task starts, completions, interruptions, and errors.",
            group = WidgetGroup.RING,
            domain = DataDomain.RING,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${RING_PREFIX}ring_wear_state",
            title = "Wear & Ring State",
            subtitle = "Timeline of worn, off finger, and charger periods from ring events.",
            group = WidgetGroup.RING,
            domain = DataDomain.RING,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${RING_PREFIX}ring_hourly_coverage",
            title = "Hourly Coverage",
            subtitle = "Heatmap of active recording hours, gaps, and continuous wear streaks.",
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
            subtitle = "Bluetooth sync sessions, typical interval between syncs, and freshness.",
            group = WidgetGroup.RING,
            domain = DataDomain.RING,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${RING_PREFIX}ring_rtc_clock",
            title = "RTC Clock Health",
            subtitle = "Ring clock drift in ppm and seconds per day, boot cycles, and timing error.",
            group = WidgetGroup.RING,
            domain = DataDomain.RING,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${RING_PREFIX}ring_hardware_diagnostics",
            title = "Hardware & Firmware",
            subtitle = "Serial, firmware and bootloader versions, reboots, and self test packets.",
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
            subtitle = "Split of favorable, neutral, and watch variants across all 8 categories.",
            group = WidgetGroup.DNA,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${DNA_PREFIX}pgx",
            title = "Pharmacogenomics Panel",
            subtitle = "How your genes affect processing of common medications (CYP2C19, CYP2C9, NAT2).",
            group = WidgetGroup.DNA,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${DNA_PREFIX}nutrigenomics",
            title = "Nutrigenomics & Methylation",
            subtitle = "MTHFR, HFE iron balance, vitamin D, caffeine, and nutrient genes.",
            group = WidgetGroup.DNA,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${DNA_PREFIX}athletic",
            title = "Athletic & Recovery",
            subtitle = "Power vs endurance spectrum, aerobic capacity, and tendon recovery genes.",
            group = WidgetGroup.DNA,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${DNA_PREFIX}sleep",
            title = "Sleep & Circadian",
            subtitle = "Body clock timing, sleep depth, and caffeine alertness genes.",
            group = WidgetGroup.DNA,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${DNA_PREFIX}cardio",
            title = "Cardiometabolic & ApoE",
            subtitle = "APOE genotype alongside cholesterol, heart, clotting, and blood sugar genes.",
            group = WidgetGroup.DNA,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${DNA_PREFIX}neuro",
            title = "Neuro & Stress Response",
            subtitle = "COMT Val158Met stress response, dopamine, learning, and aging genes.",
            group = WidgetGroup.DNA,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${DNA_PREFIX}immune",
            title = "Immune & Oxidative",
            subtitle = "Antioxidant defense, inflammation signaling, and gut immunity genes.",
            group = WidgetGroup.DNA,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${DNA_PREFIX}sensory",
            title = "Sensory & Physical Traits",
            subtitle = "TAS2R38 bitter taste, MC1R red hair and UV traits, smell, hair, and reflexes.",
            group = WidgetGroup.DNA,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${DNA_PREFIX}scores",
            title = "Composite & PGS Gauges",
            subtitle = "Summary domain scores and fetched EBI Polygenic Score Catalog gauges.",
            group = WidgetGroup.DNA,
            domain = null,
            dayOneLive = true,
        ),
        DashboardWidgetSpec(
            id = "${DNA_PREFIX}dna_ring_synergy",
            title = "DNA vs Ring Synergy",
            subtitle = "Nature vs nurture comparison matching your genetic tendencies against ring metrics.",
            group = WidgetGroup.DNA,
            domain = null,
            dayOneLive = true,
        ),
    )

    /** Complete ordered catalog of all 142 pinnable Dashboard widgets. */
    val all: List<DashboardWidgetSpec> = buildList(142) {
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
