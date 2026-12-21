package md.thomas.openoura.cards.core

import md.thomas.openoura.aggregations.formatClockHour
import md.thomas.openoura.aggregations.parseClockHour
import md.thomas.openoura.aggregations.shiftBedtimeHour
import md.thomas.openoura.aggregations.wrapClockHour
import md.thomas.openoura.cards.dna.computeDnaRingSynergy
import md.thomas.openoura.cards.links.KARJALAINEN_BPM_PER_DEG_F
import md.thomas.openoura.cards.links.SLEEP_FULL_THRESHOLD_H
import md.thomas.openoura.cards.links.SweetSpotMetric
import md.thomas.openoura.cards.links.buildActivityRecoveryExperiment
import md.thomas.openoura.cards.links.buildActivityToRecovery
import md.thomas.openoura.cards.links.buildActivityToSleep
import md.thomas.openoura.cards.links.buildBedtimeRecoveryExperiment
import md.thomas.openoura.cards.links.buildBedtimeToRecovery
import md.thomas.openoura.cards.links.buildCorrelationMatrix
import md.thomas.openoura.cards.links.buildLagExplorer
import md.thomas.openoura.cards.links.buildLiveHrMotionCoupling
import md.thomas.openoura.cards.links.buildLiveHrTempCoupling
import md.thomas.openoura.cards.links.buildSleepThresholdExperiment
import md.thomas.openoura.cards.links.buildSleepToNextActivity
import md.thomas.openoura.cards.links.buildStrongestLinks
import md.thomas.openoura.cards.links.buildThermalCardiacCoupling
import md.thomas.openoura.cards.links.computeBedtimeSweetSpot
import md.thomas.openoura.cards.links.computeNocturnalTempHrCurve
import md.thomas.openoura.cards.ring.WearPhase
import md.thomas.openoura.cards.ring.buildRingSensorStreams
import md.thomas.openoura.cards.ring.classifyWearTransition
import md.thomas.openoura.cards.ring.computeBatteryVoltageCurve
import md.thomas.openoura.cards.ring.computeBleSyncCadence
import md.thomas.openoura.cards.ring.computeChargeCycles
import md.thomas.openoura.cards.ring.computeFeatureSessions
import md.thomas.openoura.cards.ring.computeHardwareDiagnostics
import md.thomas.openoura.cards.ring.computeHourlyCoverageHeatmap
import md.thomas.openoura.cards.ring.computePpgSignalQuality
import md.thomas.openoura.cards.ring.computeRingBatteryCard
import md.thomas.openoura.cards.ring.computeRtcClockHealth
import md.thomas.openoura.cards.ring.computeStorageInventory
import md.thomas.openoura.cards.ring.computeWearAndStateTimeline
import md.thomas.openoura.data.DailyStat
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import md.thomas.openoura.dna.DnaPanelsEngine
import md.thomas.openoura.dna.DnaRepository
import md.thomas.openoura.dna.DnaTraitResult
import md.thomas.openoura.trends.IncreaseEffect
import md.thomas.openoura.trends.SleepDailyReducer
import md.thomas.openoura.trends.SummaryTrendAdapter
import md.thomas.openoura.trends.TrendMetric
import md.thomas.openoura.trends.TrendTimeRange
import md.thomas.openoura.trends.exactMedian
import md.thomas.openoura.trends.parseStoredLocalDay
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Plain-English beginner guides, honest data-trust classifications, and full-history / full-SNP
 * inspector builders for Batch C's 48 catalog widgets:
 * - Links domain (`15 links:*`)
 * - Ring & Data domain (`12 ring:*`)
 * - Trend Engine charts (`9 trend:*`)
 * - DNA Lab panels (`12 dna:*`)
 */
object WidgetMetadataBatchC {

    private const val TAG_RING_START = 65
    private const val TAG_TIME_SYNC = 66
    private const val TAG_STATE_CHANGE = 69
    private const val TAG_TEMP_EVENT = 70
    private const val TAG_MOTION_EVENT = 71
    private const val TAG_ACTIVITY_INFO = 80
    private const val TAG_WEAR_EVENT = 83
    private const val TAG_BLE_CONNECTION = 91
    private const val TAG_SELF_TEST_EVENT = 94
    private const val TAG_IBI_EVENT = 96
    private const val TAG_TEMP_PERIOD = 105
    private const val TAG_FEATURE_SESSION = 108
    private const val TAG_SELF_TEST_DATA = 121
    private const val TAG_GREEN_IBI_QUALITY = 128
    private const val TAG_RTC_BEACON = 133

    private val HM_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

    private val entriesList: List<WidgetPlainMetadata> = listOf(
        // ── 1. Links Domain (15 widgets) ─────────────────────────────────────────────────────
        WidgetPlainMetadata(
            widgetId = "links:links_strongest",
            plainSubtitle = "Your top pairs of daily habits and overnight body signals that rise and fall together.",
            whatItMeans = "Checks 12 common pairs across your steps, active calories, bedtime, sleep hours, heart rate, heart rate variability (HRV, the millisecond bounce between heartbeats), and skin temperature. Because testing 12 pairs at once can turn random streaks into false alarms, it runs a false alarm filter (Benjamini-Hochberg) so real patterns sort above lucky flukes. Remember that two numbers moving together shows a link, not proof that one caused the other.",
            whatMovesIt = "Logging more paired days and having real variation between quiet days, active days, early nights, and late nights sharpens which relationships hold up.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Calculated directly from your stored daily and nightly ring summaries once at least 5 shared days exist.",
            formulaSummary = "Ranks 12 paired series by rank correlation (Spearman rho) and adjusts two sided p values with the Benjamini-Hochberg false discovery check (q < 0.10).",
            summaryPaths = listOf(
                "summary.nights[*].(ymd,start,end,in_bed_h,hrv_ms,rhr,skin_temp,efficiency)",
                "summary.activity_daily[*].(steps,active_kcal)",
            ),
            citationKeys = listOf("Benjamini & Hochberg 1995", "Spearman 1904"),
        ),
        WidgetPlainMetadata(
            widgetId = "links:links_matrix",
            plainSubtitle = "An 8 by 8 grid showing how your sleep, heart, skin warmth, and movement line up on the same calendar day.",
            whatItMeans = "Lays out eight daily readings in one table: nightly HRV, resting heart rate, sleep length, sleep efficiency, skin temperature offset, steps, active calories, and bedtime. Green squares mean the two numbers tend to climb together, red squares mean one climbs when the other drops, and dots mark pairs with fewer than 5 shared days.",
            whatMovesIt = "Consistent daily wear fills in blank cells, while shifts in bedtime, workout volume, or illness quickly show up across multiple rows at once.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Rank correlations computed directly from your paired daily and nightly records with zero gap filling.",
            formulaSummary = "Symmetric 8 by 8 Spearman rank correlation table aligned on wake date D, requiring at least 5 shared days per cell.",
            summaryPaths = listOf(
                "summary.nights[*].(hrv_ms,rhr,in_bed_h,efficiency,skin_temp,start)",
                "summary.activity_daily[*].(steps,active_kcal)",
            ),
            citationKeys = listOf("Spearman 1904"),
        ),
        WidgetPlainMetadata(
            widgetId = "links:links_activity_recovery",
            plainSubtitle = "How your daytime steps and active calories relate to that night's HRV and resting pulse.",
            whatItMeans = "Matches movement on day D with the sleep ending on morning D+1 so daytime effort always comes before overnight recovery. A gentle upward slope means active days coincide with better overnight bounce back, whereas a steep downward slope means heavy volume is draining your recovery.",
            whatMovesIt = "Hard late evening workouts, long runs, or dehydration tend to pull tonight's HRV down and push resting pulse up, while moderate daytime walking often supports steady overnight numbers.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Pairs daytime step and calorie totals with the following night's measured HRV and resting heart rate.",
            formulaSummary = "Straight line slope (ms HRV per 1,000 steps or 100 active calories), Pearson r with 95% Fisher z range, and Spearman rank rho.",
            summaryPaths = listOf(
                "summary.activity_daily[*].(steps,active_kcal)",
                "summary.nights[*].(hrv_ms,rhr)",
            ),
            citationKeys = listOf("Fisher 1921", "Plews 2013"),
        ),
        WidgetPlainMetadata(
            widgetId = "links:links_activity_sleep",
            plainSubtitle = "How daytime movement relates to how long and how soundly you sleep that night.",
            whatItMeans = "Pairs daytime calories, steps, or movement minutes on day D with that night's sleep ending on morning D+1. It estimates how many extra (or fewer) minutes of sleep follow a busier day and checks whether sleep efficiency (the share of bed time actually spent asleep) improves too.",
            whatMovesIt = "Daylight walks and afternoon exercise usually build healthy sleep pressure for that night, whereas intense workouts right before bed can delay falling asleep.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Combines recorded sleep windows with daily movement totals; efficiency requires nights with sleep stage data.",
            formulaSummary = "Linear slope in sleep minutes per 100 active calories (or 1,000 steps), paired with Pearson r (95% Fisher z range) and Spearman rho.",
            summaryPaths = listOf(
                "summary.activity_daily[*].(active_kcal,steps)",
                "summary.activity_profile[*]",
                "summary.nights[*].(in_bed_h,efficiency)",
            ),
            citationKeys = listOf("Kline 2014", "Fisher 1921"),
        ),
        WidgetPlainMetadata(
            widgetId = "links:links_bedtime_recovery",
            plainSubtitle = "How going to bed an hour later shifts your nightly HRV, resting pulse, and total sleep.",
            whatItMeans = "Keeps bedtimes on one continuous evening timeline across midnight (so 11:30 PM and 12:30 AM sit one hour apart instead of 23 hours apart) and measures how much HRV, resting heart rate, and sleep length change for every hour later you turn in.",
            whatMovesIt = "Fixed morning alarms cut late nights short, and late meals, alcohol, or bright screens push your pulse higher and HRV lower during the first half of the night.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Computed directly from primary sleep onset times and overnight heart metrics across at least 5 nights.",
            formulaSummary = "Noon anchored bedtime hour fitted against same night HRV, sleep hours, and resting heart rate via linear slope, Pearson r, and Spearman rho.",
            summaryPaths = listOf("summary.nights[*].(start,in_bed_h,hrv_ms,rhr)"),
            citationKeys = listOf("Werner 2015", "Fisher 1921"),
        ),
        WidgetPlainMetadata(
            widgetId = "links:links_sleep_next_activity",
            plainSubtitle = "Whether sleeping longer leads to more steps and active energy burn the next day.",
            whatItMeans = "Flips the timeline around to check morning D's finished sleep against day D's waking movement. It estimates how many steps and active calories you typically gain or lose after each extra hour of sleep.",
            whatMovesIt = "Short, fragmented nights often lower spontaneous walking and workout drive the next day, while full recovery nights make higher step counts easier.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Pairs finished overnight sleep duration on morning D with waking steps and active calories on calendar day D.",
            formulaSummary = "Linear slope in steps and active calories per extra sleep hour, alongside Pearson r (95% Fisher z range) and Spearman rho.",
            summaryPaths = listOf(
                "summary.nights[*].in_bed_h",
                "summary.activity_daily[*].(steps,active_kcal)",
            ),
            citationKeys = listOf("Baron 2013", "Lambiase 2013"),
        ),
        WidgetPlainMetadata(
            widgetId = "links:links_thermal_cardiac",
            plainSubtitle = "How much your resting heart rate and HRV shift for each degree your nightly skin temperature moves.",
            whatItMeans = "Warm tissue speeds up the heart's natural pacemaker. In clinical fever studies, resting pulse climbs by roughly 4.7 beats per minute for every 1°F rise in body temperature. Comparing your own nightly temperature shifts against resting pulse and HRV shows your personal sensitivity and flags early illness or heat load.",
            whatMovesIt = "Fighting off a cold, sleeping in a warm bedroom, heavy late dinners, alcohol, or menstrual cycle warmth shifts raise nightly skin temperature and resting pulse together.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Finger skin temperature shifts track core thermal changes during sleep, though room bedding can add mild noise.",
            formulaSummary = "Fits resting HR and HRV against nightly skin temperature offset (°F vs personal median), overlays Karjalainen's +4.7 bpm/°F reference, and estimates the Q10 rate multiplier.",
            summaryPaths = listOf("summary.nights[*].(skin_temp,rhr,hrv_ms)"),
            citationKeys = listOf("Karjalainen 1986"),
        ),
        WidgetPlainMetadata(
            widgetId = "links:links_exp_activity",
            plainSubtitle = "Personal split comparing tonight's recovery after your busier step days versus quieter days.",
            whatItMeans = "Treats your own history like a personal two group comparison. It divides your days at your middle (median) step count, keeps tied days together, and compares tonight's HRV and resting pulse between high step days and quiet days. Resampling your days 1,000 times checks whether the gap is real or random day to day bounce.",
            whatMovesIt = "A big positive HRV gap means active days leave you recovering well; a negative gap means your highest volume days are taxing your nervous system.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Requires at least 3 paired days in both your high step group and low step group.",
            formulaSummary = "Tie safe median split on day D steps evaluated on morning D+1 HRV and resting HR using mean difference, bias corrected Hedges' g, and 1,000 resample 95% bootstrap intervals.",
            summaryPaths = listOf(
                "summary.activity_daily[*].steps",
                "summary.nights[*].(hrv_ms,rhr)",
            ),
            citationKeys = listOf("Hedges 1981", "Efron 1993"),
        ),
        WidgetPlainMetadata(
            widgetId = "links:links_exp_bedtime",
            plainSubtitle = "Personal split comparing overnight HRV, pulse, and sleep hours after earlier versus later bedtimes.",
            whatItMeans = "Splits your recorded nights down the middle into your earlier half of bedtimes and your later half of bedtimes, then measures the average gap in HRV, resting heart rate, and sleep length. Resampling 1,000 times shows a 95% confidence bar so you can see if turning in earlier reliably pays off for you.",
            whatMovesIt = "Consistent wind down routines and cutting off late night work or screens widen the recovery advantage of your earlier nights.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Requires at least 3 nights on each side of your median bedtime.",
            formulaSummary = "Median split on noon anchored bedtime evaluated on same night HRV, resting HR, and sleep hours via Hedges' g and 1,000 resample 95% bootstrap intervals.",
            summaryPaths = listOf("summary.nights[*].(start,hrv_ms,rhr,in_bed_h)"),
            citationKeys = listOf("Hedges 1981", "Efron 1993"),
        ),
        WidgetPlainMetadata(
            widgetId = "links:links_exp_sleep_threshold",
            plainSubtitle = "Personal split comparing next day movement and morning vitals after 7+ hour nights versus under 7 hour nights.",
            whatItMeans = "Uses the standard 7 hour adult sleep guideline to group your history into full nights (7 hours or more) and short nights (under 7 hours), then compares next day steps, active calories, morning HRV, and morning resting pulse across both buckets.",
            whatMovesIt = "Protecting a full 7+ hour window in bed builds sample size on the full sleep side and reveals how much short nights cost you the next day.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Needs at least 3 short nights (<7h) and 3 full nights (>=7h) in your history before unlocking.",
            formulaSummary = "Fixed 7.0 hour sleep split evaluated on same wake date steps, active calories, HRV, and resting HR using Hedges' g and 1,000 resample 95% bootstrap intervals.",
            summaryPaths = listOf(
                "summary.nights[*].(in_bed_h,hrv_ms,rhr)",
                "summary.activity_daily[*].(steps,active_kcal)",
            ),
            citationKeys = listOf("Watson 2015", "Hedges 1981", "Efron 1993"),
        ),
        WidgetPlainMetadata(
            widgetId = "links:links_live_hr_motion",
            plainSubtitle = "How sharply your heart rate climbs when you move around in 5 minute windows today.",
            whatItMeans = "Pairs live pulse packets with movement intensity every 5 minutes so you can see your heart's immediate response to walking, stairs, and errands right from Day 1. The intercept estimates your quiet daytime sitting pulse, while the slope shows how many beats per minute your heart adds as movement ramps up.",
            whatMovesIt = "Climbing stairs, brisk walking, caffeine, heat, or dehydration steepen the pulse rise per unit of motion, while better aerobic fitness keeps the slope gentler.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Pairs raw 5 minute ring pulse and motion packets directly, falling back to hourly summaries when raw packets are sparse.",
            formulaSummary = "5 minute RingClock median heart rate (tags 128 and 96) regressed against matched 5 minute MET or motion buckets (tags 80 and 71).",
            summaryPaths = listOf(
                "EventStore(tags=128,96,80,71)",
                "hourlyHrRaw",
                "summary.activity_profile",
            ),
            citationKeys = listOf("Brage 2004", "Fisher 1921"),
        ),
        WidgetPlainMetadata(
            widgetId = "links:links_live_hr_temp",
            plainSubtitle = "How your daytime pulse tracks changes in finger skin warmth across 5 minute windows.",
            whatItMeans = "Your nervous system controls blood flow to your hands. When you are tense, cold, or active, finger blood vessels narrow so finger skin cools while pulse rises. When you relax or wind down for sleep, finger vessels open up so your hands warm while your pulse slows down.",
            whatMovesIt = "Cold rooms, work stress, caffeine, and exercise cool the fingers and raise pulse; warm rooms, rest, and evening sleep readiness warm the fingers and lower pulse.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Finger temperature reflects both blood vessel relaxation and room air temperature.",
            formulaSummary = "Pairs 5 minute median pulse (tags 128 and 96) with 5 minute finger skin temperature in °F (tags 70 and 105), falling back to aligned overnight curves.",
            summaryPaths = listOf(
                "EventStore(tags=128,96,70,105)",
                "summary.nights[*].series.(hr,temp)",
            ),
            citationKeys = listOf("Kistler 1998", "Fisher 1921"),
        ),
        WidgetPlainMetadata(
            widgetId = "links:links_lag_explorer",
            plainSubtitle = "Side by side check of same evening links versus next day carryover links.",
            whatItMeans = "Some habits hit your body right away that night (Lag 0), while heavy training or short sleep often shows up a full day later (Lag 1). This card compares immediate versus one day delayed correlations across four core pairs so you can see whether your body reacts immediately or with a one day delay.",
            whatMovesIt = "Back to back hard workouts, travel, or weekend schedule swings often create stronger next day carryover bars than single isolated days.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Requires at least 5 shared days at both Lag 0 and Lag 1 for each pair.",
            formulaSummary = "Compares Lag 0 (day D to morning D+1) against Lag 1 (day D to morning D+2) Spearman rank correlations across four core activity, sleep, and heart pairs.",
            summaryPaths = listOf(
                "summary.activity_daily[*].(steps,active_kcal)",
                "summary.nights[*].(hrv_ms,rhr,in_bed_h)",
            ),
            citationKeys = listOf("Box 1970", "Kline 2014"),
        ),
        WidgetPlainMetadata(
            widgetId = "links:nocturnal_temp_hr_curve",
            plainSubtitle = "Overnight finger warming overlaid with your heart rate drop from bedtime to wake up.",
            whatItMeans = "To fall into deep sleep, your body dumps core heat by opening blood vessels in your hands and feet. Finger temperature climbs right after bedtime while your heart rate drops toward its overnight low. Green shading highlights the hours where both healthy signals happen together.",
            whatMovesIt = "Late meals, alcohol, a hot bedroom, or oncoming illness delay the heart rate drop even after your hands warm up.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Draws skin temperature strictly within verified sensor coverage (tempSpan) and never stretches missing end of night readings.",
            formulaSummary = "3 point smoothed overnight pulse and °F finger temperature curves aligned on sleep progress, measuring warming, HR drop, peak to nadir lag, and within night r and rho.",
            summaryPaths = listOf("summary.nights[*].series.(hr,temp,tempSpan)"),
            citationKeys = listOf("Kräuchi 2007", "Harding 2019"),
        ),
        WidgetPlainMetadata(
            widgetId = "links:bedtime_sweet_spot",
            plainSubtitle = "Curved recovery arch pinpointing the 60 minute bedtime window where your HRV peaks.",
            whatItMeans = "Bedtime rarely follows a straight line: turning in way too early can fight your body clock's evening wake zone, while staying up too late cuts recovery short. This card fits a smooth curve across all your nights to find the exact 60 minute bedtime window that produces your highest average HRV, deep sleep, or sleep efficiency.",
            whatMovesIt = "Landing inside your personal 60 minute window more nights per week lifts your overnight HRV average and steadies your morning energy.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Unlocks at 10 nights with bedtime and HRV; small night counts outside your usual bedtime have wider uncertainty bands.",
            formulaSummary = "Gaussian kernel regression (33 minute bandwidth) with weighted 25th to 75th percentile ribbon scanning for the highest 60 minute bedtime window.",
            summaryPaths = listOf("summary.nights[*].(start,hrv_ms,deep_pct,efficiency)"),
            citationKeys = listOf("Lavie 1986", "Nikbakhtian 2021"),
        ),

        // ── 2. Ring & Data Domain (12 widgets) ───────────────────────────────────────────────
        WidgetPlainMetadata(
            widgetId = "ring:ring_battery_drain",
            plainSubtitle = "Current battery level, daily drain speed, and estimated hours of charge left.",
            whatItMeans = "Follows your latest uninterrupted battery drop after the last charge to calculate how many percentage points your ring uses per day and roughly how many hours or days remain before you need the charger.",
            whatMovesIt = "Frequent live heart rate checks, overnight blood oxygen sensing, cold temperatures, and older battery cells increase daily drain.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Battery percentages come straight from ring hardware; hours remaining is projected from the current discharge slope once at least 1 hour and 1% drop are logged.",
            formulaSummary = "Isolates the latest discharge run after any >2% charge jump and projects remaining hours from linear %/hour drain.",
            summaryPaths = listOf("telemetry.batterySamples", "EventStore(tag=97,subtype=0x24)"),
            citationKeys = listOf("Plett 2015"),
        ),
        WidgetPlainMetadata(
            widgetId = "ring:ring_charge_cycles",
            plainSubtitle = "Logged charger sessions, average battery added, and total full charge cycles.",
            whatItMeans = "Spots every time your ring battery climbs by at least 3% and totals up how much wear the battery has seen. Adding 100% of charge counts as 1.0 equivalent full cycle (EFC), whether you did one 0% to 100% charge or four quick 25% top ups while showering.",
            whatMovesIt = "Short daily top ups between 30% and 85% add the same cycle count per percentage point used while putting gentler voltage stress on the tiny lithium cell.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Charge duration is only shown when readings sit within 3 hours of each other so long sync gaps never inflate charge times.",
            formulaSummary = "Detects monotonic >=3% charge climbs and sums total percentage gained divided by 100 as equivalent full cycles (EFC).",
            summaryPaths = listOf("telemetry.batterySamples", "EventStore(tag=97,subtype=0x24)"),
            citationKeys = listOf("Plett 2015"),
        ),
        WidgetPlainMetadata(
            widgetId = "ring:ring_battery_voltage",
            plainSubtitle = "Raw battery cell millivolts across charge levels and cushion above the 3400 mV cutoff.",
            whatItMeans = "Reads the direct electrical voltage of the ring's lithium cell in millivolts (mV). A full cell sits near 4200 to 4300 mV, while dropping near 3400 mV leaves little cushion for Bluetooth radio bursts.",
            whatMovesIt = "Charging lifts voltage; cold weather or aging battery chemistry causes voltage to sag lower at the same reported battery percentage.",
            trustLevel = DataTrustLevel.SENSOR,
            trustNote = "Direct hardware millivolt telemetry reported by the ring's internal fuel gauge.",
            formulaSummary = "Plots raw voltage_mv (2500 to 4600 mV) across 10% charge buckets, headroom above 3400 mV, and mV per 10% slope.",
            summaryPaths = listOf("telemetry.batterySamples", "EventStore(tag=97,subtype=0x24)"),
            citationKeys = listOf("Plett 2015"),
        ),
        WidgetPlainMetadata(
            widgetId = "ring:ring_sensor_streams",
            plainSubtitle = "Packet counts and percentage share across every recording stream on your ring.",
            whatItMeans = "Breaks down all synced binary packets stored in your local database by sensor family (such as Green IBI optical pulse, Motion, Skin Temp, Activity MET, Wear State, and BLE Sync) so you can verify every hardware subsystem is actively logging.",
            whatMovesIt = "Overnight sleep and workouts generate dense optical pulse and motion bursts, while sitting still or leaving the ring off finger produces mostly sparse state packets.",
            trustLevel = DataTrustLevel.SENSOR,
            trustNote = "Exact count of raw binary ring packets stored locally on your phone.",
            formulaSummary = "Groups decoded core event counts (or raw EventStore tags 65 to 139) by sensor family and ranks streams by packet volume share.",
            summaryPaths = listOf("quickRaw.event_counts", "EventStore.events[*].tag"),
            citationKeys = emptyList(),
        ),
        WidgetPlainMetadata(
            widgetId = "ring:ring_ppg_quality",
            plainSubtitle = "Share of optical pulse readings that pass ring quality checks versus motion noise.",
            whatItMeans = "Optical finger sensors shine a tiny green LED into your skin to time each heartbeat, which means hand motion or a loose ring fit can blur beats. This card checks what percentage of recorded beats passed the ring firmware's own quality check, landed inside normal beat spacing (300 to 2000 ms), and avoided sudden >30% glitches.",
            whatMovesIt = "A snug fit on the base of your finger and still sleeping hours push clean yield above 85%; typing, gripping weights, or cold hands increase motion noise.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Measures optical signal cleanliness only, never a medical heart rhythm check.",
            formulaSummary = "Screens tag 128 beats across three checks: firmware quality == 1, beat interval in 300 to 2000 ms, and adjacent beat jump <= 30%.",
            summaryPaths = listOf("EventStore(tag=128).(ibi_ms,quality)"),
            citationKeys = listOf("Orphanidou 2015", "Lipponen 2019"),
        ),
        WidgetPlainMetadata(
            widgetId = "ring:ring_feature_sessions",
            plainSubtitle = "Background sensing jobs started by the ring and whether they finished cleanly or aborted.",
            whatItMeans = "Your ring schedules background tasks throughout the day and night (such as Daytime HR, Resting HR, SpO2 Sensing, and Real Steps) and logs an exit code whenever each job stops. This card shows how often tasks finish normally versus stopping early for hand movement, charging, off finger removal, or errors.",
            whatMovesIt = "Moving your hand during a daytime pulse check triggers a normal motion abort; wearing the ring steadily overnight raises the clean completion rate.",
            trustLevel = DataTrustLevel.SENSOR,
            trustNote = "Direct tally of tag 108 feature session packets recorded by ring firmware.",
            formulaSummary = "Groups tag 108 feature_session packets by feature_id and session_status into starts, normal completions, interruptions, and errors.",
            summaryPaths = listOf("EventStore(tag=108).(feature_id,session_status,status_name)"),
            citationKeys = emptyList(),
        ),
        WidgetPlainMetadata(
            widgetId = "ring:ring_wear_state",
            plainSubtitle = "Timeline of hours the ring spent on your finger, off your finger, and on the charger.",
            whatItMeans = "Reconstructs your day from wear and charger state packets so you can see exact stretches worn versus removed. Wearable research treats 10 or more worn hours as a valid full tracking day.",
            whatMovesIt = "Taking the ring off for dishes, lifting weights, or long charger sits adds off finger and charger blocks to the timeline.",
            trustLevel = DataTrustLevel.SENSOR,
            trustNote = "Built directly from hardware wear and charger state transition packets bounded by the latest synced timestamp.",
            formulaSummary = "Aligns wear_event (tag 83) and state_change (tag 69) transitions via RingClock and sums worn, off finger, and charger minutes against the 10h valid day mark.",
            summaryPaths = listOf("EventStore(tags=83,69)"),
            citationKeys = listOf("Troiano 2008", "Migueles 2017"),
        ),
        WidgetPlainMetadata(
            widgetId = "ring:ring_hourly_coverage",
            plainSubtitle = "24 hour calendar grid showing active recording hours versus blank gaps across recent days.",
            whatItMeans = "Draws one row per day and 24 small squares from midnight (00) to 11 PM (23). Darker ink means dense sensor packets in that hour, while faint squares reveal exact hours where no dated packets arrived.",
            whatMovesIt = "Syncing before the ring's internal memory wraps around and keeping the battery above empty preserves unbroken multi day streaks.",
            trustLevel = DataTrustLevel.SENSOR,
            trustNote = "Direct hourly count of RingClock dated events in your local SQLite store.",
            formulaSummary = "Bins all dated EventStore packets by local date and hour (00 to 23), counting active hours, internal gaps, longest continuous streak, and 10h+ days.",
            summaryPaths = listOf("EventStore.events[*].(ds,cu)"),
            citationKeys = listOf("Choi 2011", "Migueles 2017"),
        ),
        WidgetPlainMetadata(
            widgetId = "ring:ring_storage_inventory",
            plainSubtitle = "Total events stored in your phone's local SQLite database, decoded share, and days on disk.",
            whatItMeans = "Shows the exact size and span of your self hosted on device ring archive: how many total packets are saved locally, what share the Rust parser decoded into structured fields, how many days and nights are covered, and the average packet rate per hour.",
            whatMovesIt = "Every Bluetooth sync appends new ring events to your local SQLite database; nothing is deleted or rotated behind your back.",
            trustLevel = DataTrustLevel.SENSOR,
            trustNote = "Exact row and cursor counts from your phone's local SQLite event database.",
            formulaSummary = "Reads total and decoded packet counts, calendar day span, recorded nights, and totalEvents / spanHours ingest rate.",
            summaryPaths = listOf("EventStore", "quickRaw.decoded_events", "summary.device.(days_of_data,nights)"),
            citationKeys = emptyList(),
        ),
        WidgetPlainMetadata(
            widgetId = "ring:ring_ble_sync",
            plainSubtitle = "How often your ring connects over Bluetooth and how many minutes old your latest sync is.",
            whatItMeans = "Clusters Bluetooth connection and time sync packets within 5 minutes into individual sync sessions, measures your typical gap between syncs, and labels your data freshness (fresh under 2 hours, recent under 12 hours, overdue beyond 12 hours).",
            whatMovesIt = "Opening the app or letting background sync run regularly keeps sync gaps short so ring memory never overflows.",
            trustLevel = DataTrustLevel.SENSOR,
            trustNote = "Direct timestamps from BLE connection events (tag 91), time syncs (tag 66), and the latest live sync record.",
            formulaSummary = "Clusters tags 91 and 66 within 5 minute windows into sessions and computes minutes since last sync plus median inter session interval.",
            summaryPaths = listOf("EventStore(tags=91,66)", "livePulse.lastSyncUnix"),
            citationKeys = emptyList(),
        ),
        WidgetPlainMetadata(
            widgetId = "ring:ring_rtc_clock",
            plainSubtitle = "How accurately the ring's internal quartz clock keeps time in seconds per day.",
            whatItMeans = "Inside the ring, a tiny 0.1 second tick counter timestamps every heartbeat and temperature packet between phone syncs. Comparing that internal counter against your phone's wall clock across consecutive time anchors measures whether the ring's crystal runs slightly fast or slow (in parts per million and seconds per day) and spots any counter resets or jumps.",
            whatMovesIt = "Temperature swings on your finger slightly shift quartz crystal speed, while a full battery drain or firmware reboot starts a new boot counter epoch.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Requires at least 2 ring time anchors inside the same boot cycle to measure drift speed.",
            formulaSummary = "Compares elapsed ring deciseconds (delta_ds / 10) against phone wall seconds between same epoch anchors (tags 133 and 66) to compute ppm and s/day drift.",
            summaryPaths = listOf("EventStore(tags=133,66,65)", "RingClock"),
            citationKeys = listOf("IEEE 1139"),
        ),
        WidgetPlainMetadata(
            widgetId = "ring:ring_hardware_diagnostics",
            plainSubtitle = "Ring serial number, firmware and bootloader versions, reboot counts, and raw self test packets.",
            whatItMeans = "Lists the exact hardware identity and health records reported by the ring itself: active firmware, bootloader, API version, firmware update history, how many times the ring has rebooted (with raw reason codes), and counts of internal self test packets.",
            whatMovesIt = "Firmware updates, battery depletion reboots, or hardware self checks add new boot and diagnostic packets to the log.",
            trustLevel = DataTrustLevel.SENSOR,
            trustNote = "Shows raw self test packet subtypes honestly without guessing proprietary pass or fail meanings.",
            formulaSummary = "Extracts serial and version triplets from device summary and tag 65 boot records, plus raw subtype counts from tag 121 self test packets.",
            summaryPaths = listOf("summary.device.(serial,firmware)", "EventStore(tags=65,121,94,130,131)"),
            citationKeys = emptyList(),
        ),

        // ── 3. Trend Engine Widgets (9 widgets) ──────────────────────────────────────────────
        WidgetPlainMetadata(
            widgetId = "trend:stored_average_hrv",
            plainSubtitle = "Nightly heart rate variability (HRV) plotted against your prior 14 day normal band and period average.",
            whatItMeans = "HRV measures the millisecond variation between heartbeats while you sleep (using RMSSD). Higher numbers than your own usual baseline generally mean your nervous system is well rested, while sharp drops below your 14 day band often point to training fatigue, poor sleep, stress, or early illness. Missing nights stay blank and never count as zero.",
            whatMovesIt = "Consistent sleep, aerobic fitness, and easy recovery days lift your HRV trend; alcohol, late meals, illness, and heavy training blocks pull it down.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Computed from overnight optical interbeat intervals on your main sleep session; compare against your own baseline rather than other people.",
            formulaSummary = "Daily primary night RMSSD (ms) compared against a causal prior 14 day rolling median, P25 to P75 band, period average line, and MAD z >= 1.5 shift flags.",
            summaryPaths = listOf("summary.nights[*].hrv_ms"),
            citationKeys = listOf("Plews 2013", "Shaffer & Ginsberg 2017"),
        ),
        WidgetPlainMetadata(
            widgetId = "trend:resting_hr",
            plainSubtitle = "Nightly resting heart rate trend with your prior 14 day baseline band and period average.",
            whatItMeans = "Tracks how slow your heart settles overnight in beats per minute (bpm). Unlike HRV, lower resting heart rate readings are generally favorable and point to easier recovery, whereas jumps above your 14 day band signal extra physical or thermal strain.",
            whatMovesIt = "Aerobic conditioning and restful sleep gradually lower resting pulse; alcohol, late heavy meals, dehydration, fever, or hard late workouts push it higher.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Derived from overnight optical pulse packets on your longest sleep session for each wake date.",
            formulaSummary = "Daily primary night resting HR (bpm) with causal prior 14 day median, P25 to P75 band, period average line, and polarity aware MAD z shift markers.",
            summaryPaths = listOf("summary.nights[*].rhr"),
            citationKeys = listOf("Ostchega 2011", "Buchheit 2014"),
        ),
        WidgetPlainMetadata(
            widgetId = "trend:sleep_duration",
            plainSubtitle = "Daily sleep hours grouped by wake date with your 14 day normal band and period average.",
            whatItMeans = "Shows total hours of sleep credited to each morning wake date. In the full Trends screen you can switch between combining main sleep plus naps (with overlapping timestamps merged cleanly so nothing double counts) or viewing main sleep sessions alone.",
            whatMovesIt = "Earlier bedtimes, steady wake alarms, and daytime naps move daily sleep hours; travel and late work nights create visible dips.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Sleep window bounds come from ring motion, pulse, and temperature sleep detection.",
            formulaSummary = "Overlap merged daily sleep hours (or longest main session) per wake date with causal prior 14 day median, P25 to P75 band, and period average.",
            summaryPaths = listOf("summary.nights[*].(ymd,start,end,in_bed_h)"),
            citationKeys = listOf("Watson 2015", "Hirshkowitz 2015"),
        ),
        WidgetPlainMetadata(
            widgetId = "trend:post_onset_awake_seconds",
            plainSubtitle = "Minutes spent awake in the middle of the night after first falling asleep.",
            whatItMeans = "Often called WASO (wake after sleep onset), this tracks how much total time you spent awake between falling asleep and waking up for good. Lower numbers mean unbroken, consolidated sleep, while upward spikes flag restless, fragmented nights.",
            whatMovesIt = "Noise, a warm bedroom, alcohol wearing off at 3 AM, late caffeine, congestion, or stress increase middle of the night wake time.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Calculated from smoothed sleep stage sequences; nights without stage arrays are omitted rather than shown as zero.",
            formulaSummary = "5 epoch smoothed sleep stage WASO converted to seconds per wake date, with prior 14 day rolling median, P25 to P75 band, and period average.",
            summaryPaths = listOf("summary.nights[*].(stages,in_bed_h)"),
            citationKeys = listOf("Ohayon 2017", "Sadeh 2011"),
        ),
        WidgetPlainMetadata(
            widgetId = "trend:skin_temp_f",
            plainSubtitle = "Nightly average finger skin temperature in °F against your 14 day baseline and period average.",
            whatItMeans = "Plots your average overnight finger skin temperature in °F. Because skin temperature naturally sits a couple degrees below under tongue thermometer readings, what matters most is how tonight compares against your own 14 day band and period average.",
            whatMovesIt = "Coming down with an infection, menstrual cycle phases, heavy blankets, warm room air, or late meals push overnight skin temperature above baseline.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Direct ring thermistor readings averaged across sleep and converted from °C to °F.",
            formulaSummary = "Primary night skin_temp converted to °F via Units.cToF, plotted with causal prior 14 day median, P25 to P75 band, and period average.",
            summaryPaths = listOf("summary.nights[*].skin_temp"),
            citationKeys = listOf("Maijala 2019", "Mason 2022"),
        ),
        WidgetPlainMetadata(
            widgetId = "trend:blood_oxygen",
            plainSubtitle = "Nightly average blood oxygen percentage (SpO2) with your 14 day band and period average.",
            whatItMeans = "Measures the average percentage of oxygen carried by red blood cells in your finger overnight using red and infrared light. Healthy sea level averages typically sit between 95% and 99%, and steady readings inside your usual band are expected.",
            whatMovesIt = "Sleeping at high altitude, nasal congestion, respiratory illness, sleeping on your back with airway narrowing, or a loose cold ring can lower nightly readings.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Finger optical SpO2 average for wellness tracking, not a medical pulse oximeter.",
            formulaSummary = "Primary night spo2_mean (%) plotted with causal prior 14 day median, P25 to P75 band, period average line, and MAD z shift flags.",
            summaryPaths = listOf("summary.nights[*].spo2_mean"),
            citationKeys = listOf("Gries & Brooks 1996", "Berry 2012"),
        ),
        WidgetPlainMetadata(
            widgetId = "trend:steps",
            plainSubtitle = "Daily step count trend with your prior 14 day normal band and period average.",
            whatItMeans = "Plots total steps recorded each calendar day alongside your rolling 14 day middle band and period average so you can spot active streaks, rest days, and long term volume shifts at a glance.",
            whatMovesIt = "Walks, runs, errands, and active commutes raise daily steps; desk bound days, travel, or taking the ring off lower the count.",
            trustLevel = DataTrustLevel.SENSOR,
            trustNote = "Counted from 3D finger accelerometer step features; hand gestures while seated can add small extra counts compared with a hip pedometer.",
            formulaSummary = "Calendar day step totals from activity_daily plotted with causal prior 14 day median, P25 to P75 band, and period average.",
            summaryPaths = listOf("summary.activity_daily[*].steps"),
            citationKeys = listOf("Tudor-Locke 2011", "Saint-Maurice 2020"),
        ),
        WidgetPlainMetadata(
            widgetId = "trend:distance_mi",
            plainSubtitle = "Estimated daily walking and running distance in miles with your 14 day band and average.",
            whatItMeans = "Converts your daily step and movement stream into miles covered each calendar day so you can compare weekly and seasonal mileage against your usual 14 day band.",
            whatMovesIt = "Outdoor walks, runs, and hikes drive daily miles up; cycling or swimming adds little step based distance because the ring has no GPS.",
            trustLevel = DataTrustLevel.ESTIMATE,
            trustNote = "Estimated from finger motion cadence and profile height stride length without GPS.",
            formulaSummary = "Daily distance_m converted to miles via Units.mToMiles, plotted with causal prior 14 day median, P25 to P75 band, and period average.",
            summaryPaths = listOf("summary.activity_daily[*].distance_m"),
            citationKeys = listOf("Tudor-Locke 2011"),
        ),
        WidgetPlainMetadata(
            widgetId = "trend:active_calories",
            plainSubtitle = "Estimated daily calories burned through movement above resting metabolism.",
            whatItMeans = "Tracks energy burned from walking, workouts, and daily movement on top of your resting calorie burn, plotted against your prior 14 day range and period average.",
            whatMovesIt = "Long walks, running, sports, and active chores raise active calories; strength training with still hands can read slightly lower than its true effort.",
            trustLevel = DataTrustLevel.ESTIMATE,
            trustNote = "Approximated from finger movement intensity (METs) and your profile height, weight, age, and sex rather than direct oxygen consumption.",
            formulaSummary = "Calendar day active_kcal plotted with causal prior 14 day median, P25 to P75 band, period average line, and MAD z shift flags.",
            summaryPaths = listOf("summary.activity_daily[*].active_kcal"),
            citationKeys = listOf("Ainsworth 2011", "FAO/WHO/UNU 2004"),
        ),

        // ── 4. DNA Lab Panels (12 widgets) ───────────────────────────────────────────────────
        WidgetPlainMetadata(
            widgetId = "dna:coverage",
            plainSubtitle = "How many catalog DNA markers and multi gene score sites your genome file read cleanly.",
            whatItMeans = "Consumer DNA chips and sequencing files do not read every single spot on human chromosomes. This card audits your loaded genome file to count how many catalog markers got a clean two letter DNA reading (called), how many came back unreadable on the chip (no call), and how many were not included on that chip at all (missing), plus what share of sites matched inside each multi gene score.",
            whatMovesIt = "Your DNA letters never change, though uploading a higher coverage whole genome VCF file or adding new EBI Polygenic Score models on your hub updates these coverage totals.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Direct count of called, no call, and missing variant sites in your self hosted genome file; educational only, not a clinical lab test.",
            formulaSummary = "callRatePct = 100 * matchedTraits / totalTraits, plus per category call rates and mean matched/total SNP coverage across evaluated scores.",
            summaryPaths = listOf(
                "DnaReport.(file,build,traits_total,traits_missing)",
                "DnaReport.traits[*].(found,no_call,category)",
                "DnaReport.scores[*].(matched,total,ambiguous,mismatched)",
            ),
            citationKeys = listOf("Sherry et al. 2001"),
        ),
        WidgetPlainMetadata(
            widgetId = "dna:category_matrix",
            plainSubtitle = "Side by side breakdown of favorable, neutral, and watch DNA variants across all 8 health areas.",
            whatItMeans = "Groups every matched marker in your genome report into eight everyday areas (Sleep, Athletic, Nutrition, Cardio, Neuro, Pharma, Traits, and Immune) and counts how many variants lean favorable (good), typical (neutral), or worth keeping an eye on (watch). Every person carries plenty of watch variants; a watch tag simply highlights a biological pathway where habits or routine lab work pay off.",
            whatMovesIt = "Your DNA sequence stays fixed for life, while refreshing your hub's reference catalog can reclassify or add newly curated markers.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Counts single marker literature tags from public references (SNPedia and ClinVar); never a medical diagnosis.",
            formulaSummary = "Partitions matched traits (found && !noCall) by category and computes good, neutral, and watch counts and proportions.",
            summaryPaths = listOf("DnaReport.traits[*].(category,found,no_call,interp.magnitude)"),
            citationKeys = listOf("SNPedia", "ClinVar"),
        ),
        WidgetPlainMetadata(
            widgetId = "dna:pgx",
            plainSubtitle = "Genes that build liver enzymes controlling how fast or slow your body processes common medicines.",
            whatItMeans = "Pharmacogenomics (PGx) looks at genes like CYP2C19, CYP2C9, NAT2, VKORC1, and SLCO1B1 that build drug clearing liver enzymes and transport pumps. Some people inherit slower enzyme versions that let certain medicines build up, or faster versions that clear medicines early (or fail to switch on prodrugs like clopidogrel that need a liver enzyme to activate). This panel is strictly educational: never start, stop, or change any medication dose from consumer DNA data without clinical PGx testing from a doctor or pharmacist.",
            whatMovesIt = "Your inherited enzyme genes do not change, though drug interactions, liver health, and clinical lab confirmation determine real world prescribing.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Consumer DNA chips test only a handful of common star variants without phasing which parent each letter came from, so rare clinical variants can be missed.",
            formulaSummary = "Combines unphased CPIC star allele lookups for CYP2C19 (*2/*17), CYP2C9 (*2/*3 activity score), and NAT2 (*5/*6) with single marker medication pathways.",
            summaryPaths = listOf("DnaReport.traits[category=pharma]"),
            citationKeys = listOf("Lee 2022", "Johnson 2017"),
        ),
        WidgetPlainMetadata(
            widgetId = "dna:nutrigenomics",
            plainSubtitle = "Genes involved in activating folate B vitamins, regulating iron absorption, vitamin D, lactose, and caffeine.",
            whatItMeans = "Examines how your enzymes handle everyday nutrients. MTHFR builds an enzyme that converts folate (vitamin B9) from food into its active form used to recycle homocysteine in blood. HFE helps regulate how much iron your gut absorbs from meals. Additional markers cover vitamin D transport, lactose digestion in adulthood, omega 3 fat conversion, and how quickly your liver clears caffeine.",
            whatMovesIt = "Your genes stay constant, while eating leafy greens, checking blood ferritin, vitamin D, or homocysteine labs with your doctor, and timing afternoon coffee shape how you actually feel.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "MTHFR and HFE statuses come directly from your two letter genotypes; paired composite bars use illustrative multi marker weights.",
            formulaSummary = "Resolves two locus MTHFR (rs1801133 C677T + rs1801131 A1298C) and HFE (rs1800562 C282Y + rs1799945 H63D) alongside grouped nutrition SNPs and pathway gauges.",
            summaryPaths = listOf(
                "DnaReport.traits[category=nutrition]",
                "DnaReport.scores[id in methylation-folate,vitamin-d-pathway,caffeine-sensitivity]",
            ),
            citationKeys = listOf("Liew 2015", "Jiang 2018", "Feder 1996"),
        ),
        WidgetPlainMetadata(
            widgetId = "dna:athletic",
            plainSubtitle = "Muscle fiber sprint versus endurance leanings, oxygen delivery markers, and tendon recovery genes.",
            whatItMeans = "Skeletal muscles blend fast twitch fibers built for explosive sprinting and lifting (supported by working copies of the ACTN3 structural protein) with slow twitch fibers built for long aerobic effort (supported by endurance regulators like PPARGC1A and ACE). It also checks collagen genes (COL5A1 and COL1A1) and IL6 recovery signaling linked to tendon stiffness after hard blocks.",
            whatMovesIt = "Consistent training easily outweighs single athletic genes, though knowing tendon watch markers is a useful reminder to ramp running mileage and heavy eccentric loads gradually.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Individual gene calls are direct from your DNA file; the power to endurance slider combines a small set of common sports genetics markers.",
            formulaSummary = "Maps the endurance-vs-power composite (or allele balance across ACTN3, ACE, PPARGC1A, and PPARA) on a 0 to 1 spectrum and groups fiber, aerobic, and tendon SNPs.",
            summaryPaths = listOf(
                "DnaReport.traits[category=athletic]",
                "DnaReport.scores[id=endurance-vs-power]",
            ),
            citationKeys = listOf("Ma et al. 2013"),
        ),
        WidgetPlainMetadata(
            widgetId = "dna:sleep",
            plainSubtitle = "Internal body clock timing genes, deep slow wave sleep depth markers, and caffeine sleep sensitivity.",
            whatItMeans = "Genes like CLOCK, PER2, PER3, and RGS16 set the gear speed of your internal 24 hour body clock, gently nudging you toward waking early (morning lark) or staying alert late (night owl). ADA influences how strongly sleep pressure builds for deep slow wave sleep, while ADORA2A affects how strongly evening caffeine blocks sleepiness receptors in the brain.",
            whatMovesIt = "Bright morning outdoor light, dim evenings, and cutting off caffeine 8 to 10 hours before bed steer your real sleep schedule far more strongly than clock genes alone.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Genotypes are read directly from your file; genetic chronotype explains only a modest slice of real world sleep timing.",
            formulaSummary = "Maps sleep-chronotype-morning (or morning allele share across RGS16, CLOCK, PER2, and PER3) alongside sleep depth and stimulant receptor variants.",
            summaryPaths = listOf(
                "DnaReport.traits[category=sleep]",
                "DnaReport.scores[id=sleep-chronotype-morning]",
            ),
            citationKeys = listOf("Jones et al. 2019", "Lane et al. 2016"),
        ),
        WidgetPlainMetadata(
            widgetId = "dna:cardio",
            plainSubtitle = "APOE cholesterol transport pair alongside Lp(a), heart artery, blood clotting, and blood sugar genes.",
            whatItMeans = "Combines two key sites (rs429358 and rs7412) to determine your APOE pair (e2, e3, or e4), a protein that shuttles cholesterol through the bloodstream and brain. Alongside APOE, it checks LPA variants tied to inherited Lp(a) cholesterol particle levels, chromosome 9p21 artery wall markers, Factor V Leiden and Prothrombin blood clotting variants, and TCF7L2 blood sugar regulation.",
            whatMovesIt = "Routine blood panels (LDL, ApoB, Lp(a), HbA1c), blood pressure checks, aerobic fitness, diet, and sleep drive real cardiovascular health; confirm any clotting watch result clinically before surgery or long flights.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Direct SNP calls from your DNA file; double heterozygous APOE (CT/CT) is unphased on consumer chips, and clinical decisions always require lab testing.",
            formulaSummary = "Resolves APOE diplotype from rs429358 and rs7412, flags Factor V / Prothrombin carriers, and pairs cardiometabolic-lipids and t2d-illustrative gauges.",
            summaryPaths = listOf(
                "DnaReport.traits[category=cardio or rsid in rs7903146,rs9939609]",
                "DnaReport.scores[id in cardiometabolic-lipids,t2d-illustrative]",
            ),
            citationKeys = listOf("Bennet 2007", "Clarke 2009", "Helgadottir 2007"),
        ),
        WidgetPlainMetadata(
            widgetId = "dna:neuro",
            plainSubtitle = "COMT stress chemical clearance speed alongside dopamine, memory plasticity, and cellular aging markers.",
            whatItMeans = "Highlights COMT (rs4680), an enzyme that clears focus and stress signaling chemicals like dopamine in the front of the brain. Faster clearing Val/Val versions tend to stay calmer under sudden pressure, slower clearing Met/Met versions hold higher baseline dopamine for quiet focus with stronger stress reactivity, and Val/Met sits right in the middle. Also lists BDNF brain learning plasticity and FOXO3 longevity markers.",
            whatMovesIt = "Sleep debt, breathwork, aerobic exercise, and workload recovery shift day to day stress reactivity and HRV regardless of your COMT baseline.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Single gene neuro variants have small individual effects on complex human mood, focus, and cognition.",
            formulaSummary = "Maps COMT Val158Met (rs4680 GG/AG/AA) across the dopamine clearance spectrum and groups neurotransmitter, memory plasticity, and aging SNPs.",
            summaryPaths = listOf("DnaReport.traits[category=neuro]"),
            citationKeys = listOf("Meyer-Lindenberg 2006", "Egan 2003", "Hariri 2009"),
        ),
        WidgetPlainMetadata(
            widgetId = "dna:immune",
            plainSubtitle = "Cellular antioxidant cleanup enzymes, inflammation signaling, and gut immune markers like HLA.",
            whatItMeans = "Every workout and normal breath creates reactive oxygen byproducts inside cells. Enzymes like SOD2, GSTP1, and NQO1 mop up that cellular wear and tear. This panel pairs those antioxidant genes with inflammation messengers (TNF, CRP, IL10), FUT2 gut microbiome mucus secretion, ABO blood group tags, and HLA-DQ2.5 (a common immune tag required for most celiac gluten sensitivity, though carrying it does not mean you have celiac disease).",
            whatMovesIt = "Colorful produce, sleep, avoiding smoking, and medical blood tests when gut or inflammation symptoms appear matter far more than carrying a single immune marker.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Direct SNP calls from your genome file; HLA tag rs2187668 is a screening proxy, not a clinical celiac diagnosis.",
            formulaSummary = "Combines the oxidative-recovery score with grouped antioxidant enzyme, cytokine inflammation, and gut/HLA immune variants.",
            summaryPaths = listOf(
                "DnaReport.traits[category=immune]",
                "DnaReport.scores[id=oxidative-recovery]",
            ),
            citationKeys = listOf("Carlsson 2009", "Silva 2020", "WTCCC 2007"),
        ),
        WidgetPlainMetadata(
            widgetId = "dna:sensory",
            plainSubtitle = "Everyday taste, smell, eye and hair pigment, sunburn sensitivity, earwax, and reflex traits.",
            whatItMeans = "Covers classic visible and sensory genetics: TAS2R38 receptors that make dark greens and black coffee taste sharply bitter or mild, OR6A2 variants that make cilantro taste soapy, MC1R sun sensitivity and freckling variants, HERC2 blue versus brown eye pigment regulation, ABCC11 dry versus wet earwax, and photic sun sneeze reflex markers.",
            whatMovesIt = "These inherited physical traits stay fixed, though carrying MC1R sun sensitivity variants is a direct cue to use shade and sunscreen outdoors.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Direct genotypes from your DNA file; traits like eye and hair shade also depend on minor genes beyond the main catalog SNPs.",
            formulaSummary = "Synthesizes two locus TAS2R38 bitter taste (rs713598 + rs1726866) and MC1R R151C/R160W (rs1805007 + rs1805008) alongside taste, pigment, and physical traits.",
            summaryPaths = listOf("DnaReport.traits[category=traits or rsid in rs713598,rs1726866,rs72921001]"),
            citationKeys = listOf("Kim 2003", "Yoshiura 2006", "Eiberg 2008"),
        ),
        WidgetPlainMetadata(
            widgetId = "dna:scores",
            plainSubtitle = "Multi marker domain summary gauges and open EBI Polygenic Score Catalog weighted sums.",
            whatItMeans = "Most human traits come from hundreds or thousands of tiny DNA nudges adding together rather than one dramatic gene. The top section plots 8 small built in summary scores across their possible weight range. The bottom section shows any full research models fetched from the public EBI Polygenic Score (PGS) Catalog onto your hub, reporting the exact weighted sum and what percentage of the model's DNA sites your file covered.",
            whatMovesIt = "Fetching new PGS Catalog IDs on your hub adds new scored models; switching from a consumer SNP chip to whole genome sequencing raises matched SNP coverage.",
            trustLevel = DataTrustLevel.ESTIMATE,
            trustNote = "Built in gauges use small illustrative literature weights, and raw EBI PGS sums have no population percentile without an ancestry matched reference cohort.",
            formulaSummary = "Evaluates sum(weight_i * dosage_i) across matched non-ambiguous alleles, plotting normalized band position for built in composites and SNP coverage fraction for EBI PGS models.",
            summaryPaths = listOf("DnaReport.scores[*].(id,source,value,fraction,matched,total,ambiguous,mismatched,band,contributors)"),
            citationKeys = listOf("Lambert et al. 2021"),
        ),
        WidgetPlainMetadata(
            widgetId = "dna:dna_ring_synergy",
            plainSubtitle = "Side by side comparison of your genetic tendencies against what your ring actually records.",
            whatItMeans = "Lines up five genetic tendencies (Chronotype, Sleep Need, Aerobic Potential, Stress & HRV, and Vascular Age) on 0% to 100% tracks right next to your live Oura Ring medians. When your ring dot sits close to your DNA diamond, your daily habits match your genetic lean; when they sit far apart, it shows how strongly light timing, training, and sleep habits steer your real physiology.",
            whatMovesIt = "Your DNA diamonds stay fixed while shifts in bedtime, sleep hours, aerobic VO2max, resting pulse, nightly HRV, and vascular age move your ring circles week to week.",
            trustLevel = DataTrustLevel.ESTIMATE,
            trustNote = "Maps genetics and ring biometrics onto heuristic 0% to 100% comparison scales for personal exploration, not clinical risk prediction.",
            formulaSummary = "Compares 5 normalized genetic track positions against recent 14 night ring medians and summary cardio/fitness metrics; |dna - ring| <= 0.22 counts as aligned.",
            summaryPaths = listOf(
                "DnaSuiteSnapshot.(sleep,athletic,neuro,cardio)",
                "summary.nights[*].(start,end,in_bed_h,deep_pct,hrv_ms,rhr)",
                "summary.fitness.vo2max",
                "summary.cardio.(vascular_age,chronological_age)",
                "summary.activity_daily[*].steps",
            ),
            citationKeys = listOf("Jones et al. 2019", "Dashti 2019", "Gonzales 2023", "Feng 2023"),
        ),
    )

    /** Complete 48-widget plain-English metadata map keyed by exact `DashboardWidgetCatalog` ID. */
    val metadata: Map<String, WidgetPlainMetadata> = entriesList.associateBy { it.widgetId }

    fun forWidget(widgetId: String): WidgetPlainMetadata? = metadata[widgetId]

    // ── Full-History & Full-SNP Inspector Series Builders ─────────────────────────────────────

    /**
     * Builds full-screen inspector data (`AllTimeSeriesData`) for any of the 48 Batch C widgets,
     * returning `null` for widget IDs belonging to other batches.
     */
    fun buildInspectorSeries(
        widgetId: String,
        ctx: CardContext,
        dnaSuite: DnaPanelsEngine.DnaSuiteSnapshot? = null,
    ): AllTimeSeriesData? = when {
        widgetId.startsWith("links:") -> buildLinksInspector(widgetId.removePrefix("links:"), ctx)
        widgetId.startsWith("ring:") -> buildRingInspector(widgetId.removePrefix("ring:"), ctx)
        widgetId.startsWith("trend:") -> {
            val metricId = widgetId.removePrefix("trend:")
            val metric = TrendMetric.entries.firstOrNull { it.id == metricId }
            metric?.let { buildTrendInspector(ctx.summary, it) }
        }
        widgetId.startsWith("dna:") -> buildDnaInspector(widgetId.removePrefix("dna:"), ctx, dnaSuite)
        else -> null
    }

    /**
     * Builds full all-time `AllTimeSeriesData` + rich statistical detail rows for a [TrendMetric].
     */
    fun buildTrendInspector(
        summary: Summary,
        metric: TrendMetric,
        sleepReducer: SleepDailyReducer = SleepDailyReducer.OVERLAP_MERGED_SUM,
    ): AllTimeSeriesData {
        val full = SummaryTrendAdapter.buildBundle(
            summary = summary,
            metric = metric,
            range = TrendTimeRange.ALL,
            sleepReducer = sleepReducer,
        )
        val discoveryByDay = full.discoveries.associateBy { it.day }
        val baseByDay = full.baselinePoints.associateBy { it.date }

        val pts = full.points.mapNotNull { pt ->
            val v = pt.value
            if (!v.isFinite()) return@mapNotNull null
            val bp = baseByDay[pt.localDay]
            val disc = discoveryByDay[pt.localDay]
            val note = buildString {
                append(sanitizeCopy(metric.formatValue(v)))
                if (bp?.baselineMedian != null) {
                    val delta = v - bp.baselineMedian
                    append(" (vs 14d ")
                    append(sanitizeCopy(metric.formatSignedDelta(delta)))
                    append(")")
                }
                if (disc != null) {
                    append(" · ")
                    append(sanitizeCopy(disc.assessment.label))
                }
            }
            AllTimePoint(
                day = pt.localDay.toString(),
                value = v,
                label = note,
            )
        }

        val rows = ArrayList<WidgetInspectorRow>()
        val latest = full.points.lastOrNull()
        val latestBase = full.baselinePoints.lastOrNull { it.observed != null }
        val covPct = (full.coverage.coverageRatio * 100.0).roundToInt()

        rows.add(
            WidgetInspectorRow(
                label = "Latest reading",
                value = sanitizeCopy(metric.formatValue(latest?.value)),
                detail = latest?.let { "Recorded on ${it.localDay}" } ?: "No days recorded yet",
            )
        )
        rows.add(
            WidgetInspectorRow(
                label = "All time average",
                value = sanitizeCopy(metric.formatValue(full.coverage.observedDayMean)),
                detail = "Range ${sanitizeCopy(metric.formatValue(full.coverage.minObserved))} to ${sanitizeCopy(metric.formatValue(full.coverage.maxObserved))} across ${full.coverage.observedDays} days",
            )
        )
        rows.add(
            WidgetInspectorRow(
                label = "Prior 14 day baseline",
                value = sanitizeCopy(metric.formatValue(latestBase?.baselineMedian)),
                detail = latestBase?.let {
                    val madText = if (it.zeroSpread) "0 spread" else sanitizeCopy(metric.formatValue(it.mad))
                    "Typical spread (MAD): $madText from ${it.sampleCount} prior days"
                } ?: "Needs at least 5 prior days to establish your rolling baseline",
            )
        )
        rows.add(
            WidgetInspectorRow(
                label = "Calendar coverage",
                value = "${full.coverage.observedDays}/${full.coverage.eligibleDays} days ($covPct%)",
                detail = sanitizeCopy(full.activePolicyNote),
            )
        )

        for (marker in full.discoveries.asReversed().take(12)) {
            rows.add(
                WidgetInspectorRow(
                    label = "${marker.day} · ${sanitizeCopy(marker.assessment.label)}",
                    value = marker.direction.symbol,
                    detail = sanitizeCopy("${marker.label} (prior n=${marker.sampleCount})"),
                )
            )
        }

        return AllTimeSeriesData(
            title = "${metric.title} All Time",
            unit = metric.unit,
            points = pts,
            higherIsBetter = when (metric.increaseEffect) {
                IncreaseEffect.GOOD -> true
                IncreaseEffect.BAD -> false
                IncreaseEffect.NEUTRAL -> null
            },
            showAverageLine = true,
            detailRows = rows,
            emptyHint = "Sync your ring to build your daily ${metric.title.lowercase(Locale.US)} history.",
        )
    }

    // ── Links Domain Inspector Builders (15) ──────────────────────────────────────────────────

    private fun buildLinksInspector(key: String, ctx: CardContext): AllTimeSeriesData? {
        val summary = ctx.summary
        val nights = primaryNightsByWakeDay(summary)
        val activity = activityByLocalDay(summary)

        return when (key) {
            "links_strongest" -> {
                val res = buildStrongestLinks(summary)
                val top = res.rankedLinks.firstOrNull()
                val pts = buildPairedDailySeriesForCandidate(top?.id, nights, activity)
                val rows = ArrayList<WidgetInspectorRow>()
                rows.add(
                    WidgetInspectorRow(
                        label = "Tested metric pairs",
                        value = "${res.testedCount} pairs (${res.fdrVerifiedCount} pass q < 0.10)",
                        detail = "Largest shared sample size: ${res.maxPairN} days",
                    )
                )
                for (item in res.rankedLinks) {
                    val rho = fmtSignedNum(item.spearmanRho, 2)
                    val r = fmtSignedNum(item.pearsonR, 2)
                    val q = fmtProb(item.fdrQ)
                    val flag = if (item.fdrSignificant) "verified q<0.10" else item.strength
                    rows.add(
                        WidgetInspectorRow(
                            label = sanitizeCopy(item.label.replace("->", "to")),
                            value = "rho $rho · q $q · n=${item.n}",
                            detail = sanitizeCopy("${item.alignmentDetail}. ${item.directionText} (Pearson r $r, $flag)."),
                        )
                    )
                }
                AllTimeSeriesData(
                    title = "Strongest Links All Time",
                    unit = unitForCandidate(top?.id),
                    points = pts,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Record at least 5 paired days and nights to rank your strongest metric links.",
                )
            }

            "links_matrix" -> {
                val res = buildCorrelationMatrix(summary)
                val unionDays = (nights.keys + activity.keys).toSortedSet()
                val medianTempF = exactMedian(nights.values.mapNotNull(::validNightTempF))
                val pts = unionDays.mapNotNull { day ->
                    val n = nights[day]
                    val a = activity[day]
                    var count = 0
                    if (n?.hrvMs?.let(::isPos) == true) count++
                    if (n?.rhr?.let(::isPos) == true) count++
                    if (n?.inBedH?.let(::isPos) == true) count++
                    if (n?.efficiency?.let { it.isFinite() && it in 1.0..100.0 } == true) count++
                    if (n != null && medianTempF != null && validNightTempF(n) != null) count++
                    if (a?.steps?.let(::isNonNeg) == true) count++
                    if (a?.activeKcal?.let(::isNonNeg) == true) count++
                    if (n?.start?.let(::parseClockHour) != null) count++
                    if (count == 0) return@mapNotNull null
                    val hrvPart = n?.hrvMs?.takeIf(::isPos)?.let { "HRV ${it.roundToInt()} ms" }
                    val stpPart = a?.steps?.takeIf(::isNonNeg)?.let { "${it.roundToInt()} steps" }
                    AllTimePoint(
                        day = day.toString(),
                        value = count.toDouble(),
                        label = listOfNotNull(hrvPart, stpPart).joinToString(" · ").ifBlank { "$count metrics" },
                    )
                }
                val rows = ArrayList<WidgetInspectorRow>()
                rows.add(
                    WidgetInspectorRow(
                        label = "Matrix readiness",
                        value = "${res.readyOffDiagonalPairs}/28 pairs ready",
                        detail = "Max shared days: ${res.maxOffDiagonalN}",
                    )
                )
                val pairCells = ArrayList<Triple<Int, Int, Double>>()
                for (i in res.metrics.indices) {
                    for (j in (i + 1) until res.metrics.size) {
                        val cell = res.cells[i][j]
                        if (cell.ready && cell.spearmanRho != null) {
                            pairCells.add(Triple(i, j, cell.spearmanRho))
                        }
                    }
                }
                pairCells.sortByDescending { abs(it.third) }
                for ((i, j, rho) in pairCells) {
                    val cell = res.cells[i][j]
                    val mRow = res.metrics[i]
                    val mCol = res.metrics[j]
                    rows.add(
                        WidgetInspectorRow(
                            label = "${mRow.fullName} vs ${mCol.fullName}",
                            value = "rho ${fmtSignedNum(rho, 2)} (n=${cell.n})",
                            detail = "Linear Pearson r ${fmtSignedNum(cell.pearsonR, 2)}",
                        )
                    )
                }
                AllTimeSeriesData(
                    title = "Correlation Matrix Coverage",
                    unit = "metrics",
                    points = pts,
                    higherIsBetter = true,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Record at least 5 shared days across any two metrics to populate the 8 by 8 correlation table.",
                )
            }

            "links_activity_recovery" -> {
                val res = buildActivityToRecovery(summary)
                val pts = ArrayList<AllTimePoint>()
                for ((day, stat) in activity) {
                    val nextWake = day.plusDays(1)
                    val nextNight = nights[nextWake] ?: continue
                    val hrv = nextNight.hrvMs?.takeIf(::isPos) ?: continue
                    val steps = stat.steps?.takeIf(::isNonNeg)
                    val cal = stat.activeKcal?.takeIf(::isNonNeg)
                    if (steps == null && cal == null) continue
                    val note = buildList {
                        steps?.let { add("${String.format(Locale.US, "%,d", it.roundToInt())} steps") }
                        cal?.let { add("${it.roundToInt()} cal") }
                        nextNight.rhr?.takeIf(::isPos)?.let { add("RHR ${it.roundToInt()} bpm") }
                    }.joinToString(" · ")
                    pts.add(AllTimePoint(day = nextWake.toString(), value = hrv, label = note))
                }
                val rows = listOf(
                    WidgetInspectorRow(
                        label = "HRV slope per ${res.slopeUnitLabel}",
                        value = res.slopeHrvPerUnit?.let { "${fmtSignedNum(it, 1)} ms" } ?: "n/a",
                        detail = "Paired days: ${res.primaryToHrv.n}",
                    ),
                    WidgetInspectorRow(
                        label = "${res.primaryXLabel} to Tonight HRV",
                        value = "rho ${fmtSignedNum(res.primaryToHrv.spearmanRho, 2)} · r ${fmtSignedNum(res.primaryToHrv.pearsonR, 2)}",
                        detail = "95% Fisher range: ${fmtCi(res.primaryToHrv.fisherCi95, 2)}",
                    ),
                    WidgetInspectorRow(
                        label = "Steps to Tonight RHR",
                        value = res.slopeRhrPer1kSteps?.let { "${fmtSignedNum(it, 2)} bpm per 1k steps" } ?: "n/a",
                        detail = "Spearman rho ${fmtSignedNum(res.stepsToRhr.spearmanRho, 2)} (n=${res.stepsToRhr.n})",
                    ),
                    WidgetInspectorRow(
                        label = "Active calories to Tonight HRV",
                        value = "rho ${fmtSignedNum(res.calToHrv.spearmanRho, 2)}",
                        detail = "Pearson r ${fmtSignedNum(res.calToHrv.pearsonR, 2)} (n=${res.calToHrv.n})",
                    ),
                )
                AllTimeSeriesData(
                    title = "Activity and Tonight HRV",
                    unit = "ms",
                    points = pts,
                    higherIsBetter = true,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Log at least 5 active days paired with the following night's HRV.",
                )
            }

            "links_activity_sleep" -> {
                val res = buildActivityToSleep(summary)
                val pts = ArrayList<AllTimePoint>()
                for ((day, stat) in activity) {
                    val nextWake = day.plusDays(1)
                    val nextNight = nights[nextWake] ?: continue
                    val sleepH = nextNight.inBedH?.takeIf(::isPos) ?: continue
                    val cal = stat.activeKcal?.takeIf(::isNonNeg)
                    val steps = stat.steps?.takeIf(::isNonNeg)
                    if (cal == null && steps == null) continue
                    val note = buildList {
                        cal?.let { add("${it.roundToInt()} cal") }
                        steps?.let { add("${String.format(Locale.US, "%,d", it.roundToInt())} steps") }
                        nextNight.efficiency?.takeIf { it.isFinite() && it in 1.0..100.0 }?.let { add("${it.roundToInt()}% eff") }
                    }.joinToString(" · ")
                    pts.add(AllTimePoint(day = nextWake.toString(), value = sleepH, label = note))
                }
                val rows = listOf(
                    WidgetInspectorRow(
                        label = "Sleep change per ${res.slopeUnitLabel}",
                        value = res.sleepMinPerUnit?.let { "${fmtSignedNum(it, 0)} min" } ?: "n/a",
                        detail = "Paired days: ${res.primaryToSleep.n}",
                    ),
                    WidgetInspectorRow(
                        label = "${res.primaryXLabel} to Sleep length",
                        value = "rho ${fmtSignedNum(res.primaryToSleep.spearmanRho, 2)} · r ${fmtSignedNum(res.primaryToSleep.pearsonR, 2)}",
                        detail = "95% Fisher range: ${fmtCi(res.primaryToSleep.fisherCi95, 2)}",
                    ),
                    WidgetInspectorRow(
                        label = "Steps to Sleep length",
                        value = "rho ${fmtSignedNum(res.stepsToSleep.spearmanRho, 2)}",
                        detail = "Paired days: ${res.stepsToSleep.n}",
                    ),
                    WidgetInspectorRow(
                        label = "Active calories to Sleep efficiency",
                        value = "rho ${fmtSignedNum(res.activeToEfficiency.spearmanRho, 2)}",
                        detail = "Paired staged nights: ${res.activeToEfficiency.n}",
                    ),
                )
                AllTimeSeriesData(
                    title = "Activity and Tonight Sleep",
                    unit = "h",
                    points = pts,
                    higherIsBetter = true,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Log at least 5 active days paired with that night's sleep length.",
                )
            }

            "links_bedtime_recovery" -> {
                val res = buildBedtimeToRecovery(summary)
                val pts = nights.entries.mapNotNull { (day, night) ->
                    val bedClock = parseClockHour(night.start) ?: return@mapNotNull null
                    val hrv = night.hrvMs?.takeIf(::isPos) ?: return@mapNotNull null
                    val bedLabel = formatClockHour(wrapClockHour(shiftBedtimeHour(bedClock)))
                    val slpLabel = night.inBedH?.takeIf(::isPos)?.let { String.format(Locale.US, "%.1fh", it) }
                    AllTimePoint(
                        day = day.toString(),
                        value = hrv,
                        label = listOfNotNull("Bed $bedLabel", slpLabel).joinToString(" · "),
                    )
                }
                val rows = listOf(
                    WidgetInspectorRow(
                        label = "HRV shift per +1h later bedtime",
                        value = res.hrvMsPerLaterHour?.let { "${fmtSignedNum(it, 1)} ms" } ?: "n/a",
                        detail = "Spearman rho ${fmtSignedNum(res.bedtimeToHrv.spearmanRho, 2)} across ${res.bedtimeToHrv.n} nights",
                    ),
                    WidgetInspectorRow(
                        label = "Sleep shift per +1h later bedtime",
                        value = res.sleepMinPerLaterHour?.let { "${fmtSignedNum(it, 0)} min" } ?: "n/a",
                        detail = "Spearman rho ${fmtSignedNum(res.bedtimeToSleep.spearmanRho, 2)} (n=${res.bedtimeToSleep.n})",
                    ),
                    WidgetInspectorRow(
                        label = "Resting HR shift per +1h later bedtime",
                        value = res.rhrBpmPerLaterHour?.let { "${fmtSignedNum(it, 2)} bpm" } ?: "n/a",
                        detail = "Spearman rho ${fmtSignedNum(res.bedtimeToRhr.spearmanRho, 2)} (n=${res.bedtimeToRhr.n})",
                    ),
                    WidgetInspectorRow(
                        label = "Typical median bedtime",
                        value = res.medianBedHourWrapped?.let(::formatClockHour) ?: "n/a",
                        detail = "95% Fisher range for bedtime to HRV: ${fmtCi(res.bedtimeToHrv.fisherCi95, 2)}",
                    ),
                )
                AllTimeSeriesData(
                    title = "Bedtime and Nightly HRV",
                    unit = "ms",
                    points = pts,
                    higherIsBetter = true,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Record at least 5 nights with bedtime and HRV to measure bedtime sensitivity.",
                )
            }

            "links_sleep_next_activity" -> {
                val res = buildSleepToNextActivity(summary)
                val pts = nights.entries.mapNotNull { (day, night) ->
                    val sleepH = night.inBedH?.takeIf(::isPos) ?: return@mapNotNull null
                    val steps = activity[day]?.steps?.takeIf(::isNonNeg) ?: return@mapNotNull null
                    val cal = activity[day]?.activeKcal?.takeIf(::isNonNeg)
                    val note = buildString {
                        append(String.format(Locale.US, "%.1fh sleep", sleepH))
                        if (cal != null) append(" · ${cal.roundToInt()} cal")
                    }
                    AllTimePoint(day = day.toString(), value = steps, label = note)
                }
                val rows = listOf(
                    WidgetInspectorRow(
                        label = "Next day steps per +1h sleep",
                        value = res.stepsPerExtraHour?.let { "${fmtSignedNum(it, 0)} steps" } ?: "n/a",
                        detail = "Spearman rho ${fmtSignedNum(res.sleepToSteps.spearmanRho, 2)} across ${res.sleepToSteps.n} mornings",
                    ),
                    WidgetInspectorRow(
                        label = "Active calories per +1h sleep",
                        value = res.calPerExtraHour?.let { "${fmtSignedNum(it, 0)} cal" } ?: "n/a",
                        detail = "Spearman rho ${fmtSignedNum(res.sleepToActiveCal.spearmanRho, 2)} (n=${res.sleepToActiveCal.n})",
                    ),
                    WidgetInspectorRow(
                        label = "Linear correlation (95% range)",
                        value = "r ${fmtSignedNum(res.sleepToSteps.pearsonR, 2)}",
                        detail = "Fisher 95% interval: ${fmtCi(res.sleepToSteps.fisherCi95, 2)}",
                    ),
                )
                AllTimeSeriesData(
                    title = "Sleep and Next Day Steps",
                    unit = "steps",
                    points = pts,
                    higherIsBetter = true,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Record at least 5 mornings paired with daytime step totals.",
                )
            }

            "links_thermal_cardiac" -> {
                val res = buildThermalCardiacCoupling(summary)
                val medF = res.medianTempF
                val pts = nights.entries.mapNotNull { (day, night) ->
                    val tf = validNightTempF(night) ?: return@mapNotNull null
                    val rhr = night.rhr?.takeIf(::isPos) ?: return@mapNotNull null
                    val deltaF = if (medF != null) tf - medF else 0.0
                    val hrvPart = night.hrvMs?.takeIf(::isPos)?.let { " · HRV ${it.roundToInt()} ms" }.orEmpty()
                    AllTimePoint(
                        day = day.toString(),
                        value = rhr,
                        label = "Temp ${fmtSignedNum(deltaF, 1)}°F (${String.format(Locale.US, "%.1f°F", tf)})$hrvPart",
                    )
                }
                val rows = listOf(
                    WidgetInspectorRow(
                        label = "Resting HR shift per +1°F",
                        value = res.bpmPerDegF?.let { "${fmtSignedNum(it, 2)} bpm/°F" } ?: "n/a",
                        detail = "Published fever benchmark (Karjalainen 1986): +${String.format(Locale.US, "%.2f", KARJALAINEN_BPM_PER_DEG_F)} bpm/°F",
                    ),
                    WidgetInspectorRow(
                        label = "HRV shift per +1°F",
                        value = res.hrvMsPerDegF?.let { "${fmtSignedNum(it, 1)} ms/°F" } ?: "n/a",
                        detail = "Spearman rho ${fmtSignedNum(res.tempToHrv.spearmanRho, 2)} (n=${res.tempToHrv.n})",
                    ),
                    WidgetInspectorRow(
                        label = "Thermal rate factor (Q10)",
                        value = res.q10?.let { String.format(Locale.US, "%.2f", it) } ?: "n/a",
                        detail = "Personal median nightly skin temp: ${medF?.let { String.format(Locale.US, "%.1f°F", it) } ?: "n/a"}",
                    ),
                    WidgetInspectorRow(
                        label = "Temp to Resting HR correlation",
                        value = "rho ${fmtSignedNum(res.tempToRhr.spearmanRho, 2)} · r ${fmtSignedNum(res.tempToRhr.pearsonR, 2)}",
                        detail = "95% Fisher range: ${fmtCi(res.tempToRhr.fisherCi95, 2)} across ${res.tempToRhr.n} nights",
                    ),
                )
                AllTimeSeriesData(
                    title = "Thermal Cardiac Coupling",
                    unit = "bpm",
                    points = pts,
                    higherIsBetter = false,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Record at least 5 nights with skin temperature and resting heart rate.",
                )
            }

            "links_exp_activity" -> {
                val res = buildActivityRecoveryExperiment(summary)
                val stepVals = activity.entries.mapNotNull { (d, st) ->
                    val s = st.steps?.takeIf(::isNonNeg) ?: return@mapNotNull null
                    if (nights[d.plusDays(1)]?.hrvMs?.let(::isPos) == true) s else null
                }
                val medSteps = exactMedian(stepVals)
                val pts = ArrayList<AllTimePoint>()
                for ((day, stat) in activity) {
                    val steps = stat.steps?.takeIf(::isNonNeg) ?: continue
                    val nextWake = day.plusDays(1)
                    val hrv = nights[nextWake]?.hrvMs?.takeIf(::isPos) ?: continue
                    val arm = if (medSteps != null && steps > medSteps) "High steps" else "Low steps"
                    pts.add(
                        AllTimePoint(
                            day = nextWake.toString(),
                            value = hrv,
                            label = "$arm (${String.format(Locale.US, "%,d", steps.roundToInt())})",
                        )
                    )
                }
                AllTimeSeriesData(
                    title = "Active vs Quiet Days (HRV)",
                    unit = "ms",
                    points = pts,
                    higherIsBetter = true,
                    showAverageLine = true,
                    detailRows = buildExperimentRows(res),
                    emptyHint = "Log at least 6 paired days with varied step counts to compare active versus quiet days.",
                )
            }

            "links_exp_bedtime" -> {
                val res = buildBedtimeRecoveryExperiment(summary)
                val bedVals = nights.values.mapNotNull { n ->
                    if (n.hrvMs?.let(::isPos) == true) parseClockHour(n.start)?.let(::shiftBedtimeHour) else null
                }
                val medBed = exactMedian(bedVals)
                val pts = nights.entries.mapNotNull { (day, night) ->
                    val bed = parseClockHour(night.start)?.let(::shiftBedtimeHour) ?: return@mapNotNull null
                    val hrv = night.hrvMs?.takeIf(::isPos) ?: return@mapNotNull null
                    val arm = if (medBed != null && bed <= medBed) "Early bed" else "Late bed"
                    AllTimePoint(
                        day = day.toString(),
                        value = hrv,
                        label = "$arm (${formatClockHour(wrapClockHour(bed))})",
                    )
                }
                AllTimeSeriesData(
                    title = "Early vs Late Bedtime (HRV)",
                    unit = "ms",
                    points = pts,
                    higherIsBetter = true,
                    showAverageLine = true,
                    detailRows = buildExperimentRows(res),
                    emptyHint = "Log at least 6 nights with varied bedtimes to compare early versus late nights.",
                )
            }

            "links_exp_sleep_threshold" -> {
                val res = buildSleepThresholdExperiment(summary)
                val hasStepPts = nights.keys.any { activity[it]?.steps?.let(::isNonNeg) == true }
                val hasHrvPts = !hasStepPts && nights.values.any { it.hrvMs?.let(::isPos) == true }
                val unit = when {
                    hasStepPts -> "steps"
                    hasHrvPts -> "ms"
                    else -> "h"
                }
                val pts = nights.entries.mapNotNull { (day, night) ->
                    val inBed = night.inBedH?.takeIf(::isPos) ?: return@mapNotNull null
                    val arm = if (inBed >= SLEEP_FULL_THRESHOLD_H) "Full 7h+" else "Short <7h"
                    val yVal = when {
                        hasStepPts -> activity[day]?.steps?.takeIf(::isNonNeg)
                        hasHrvPts -> night.hrvMs?.takeIf(::isPos)
                        else -> inBed
                    } ?: return@mapNotNull null
                    AllTimePoint(
                        day = day.toString(),
                        value = yVal,
                        label = "$arm (${String.format(Locale.US, "%.1fh", inBed)})",
                    )
                }
                AllTimeSeriesData(
                    title = "Short vs Full Sleep",
                    unit = unit,
                    points = pts,
                    higherIsBetter = true,
                    showAverageLine = true,
                    detailRows = buildExperimentRows(res),
                    emptyHint = "Record at least 3 nights under 7 hours and 3 nights at 7+ hours to unlock this split.",
                )
            }

            "links_live_hr_motion" -> {
                val res = buildLiveHrMotionCoupling(ctx)
                val zone = ZoneId.systemDefault()
                val pts = buildLiveCouplingAllTimePoints(ctx, res, zone)
                val rows = listOf(
                    WidgetInspectorRow(
                        label = "Heart rate slope",
                        value = res.slopeValue?.let { "${fmtSignedNum(it, 1)} ${res.slopeUnitLabel}" } ?: "n/a",
                        detail = "Source mode: ${sanitizeCopy(res.sourceMode)} (${res.stats.n} paired windows)",
                    ),
                    WidgetInspectorRow(
                        label = "Quiet resting pulse intercept",
                        value = res.baselineInterceptBpm?.let { "${it.roundToInt()} bpm" } ?: "n/a",
                        detail = "Estimated pulse at resting movement baseline",
                    ),
                    WidgetInspectorRow(
                        label = "Correlation",
                        value = "rho ${fmtSignedNum(res.stats.spearmanRho, 2)} · r ${fmtSignedNum(res.stats.pearsonR, 2)}",
                        detail = "95% Fisher range: ${fmtCi(res.stats.fisherCi95, 2)}",
                    ),
                )
                AllTimeSeriesData(
                    title = "Live Heart Rate and Motion",
                    unit = res.yUnit,
                    points = pts,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Wear and sync your ring for at least 25 minutes of paired pulse and movement readings.",
                )
            }

            "links_live_hr_temp" -> {
                val res = buildLiveHrTempCoupling(ctx)
                val zone = ZoneId.systemDefault()
                val pts = buildLiveCouplingAllTimePoints(ctx, res, zone)
                val rows = listOf(
                    WidgetInspectorRow(
                        label = "Heart rate shift per +1°F",
                        value = res.slopeValue?.let { "${fmtSignedNum(it, 1)} bpm/°F" } ?: "n/a",
                        detail = "Source mode: ${sanitizeCopy(res.sourceMode)} (${res.stats.n} paired windows)",
                    ),
                    WidgetInspectorRow(
                        label = "Pulse at 95°F skin reference",
                        value = res.baselineInterceptBpm?.let { "${it.roundToInt()} bpm" } ?: "n/a",
                        detail = "Cooler fingers with higher pulse reflect narrowed finger vessels; warmer fingers reflect relaxation",
                    ),
                    WidgetInspectorRow(
                        label = "Correlation",
                        value = "rho ${fmtSignedNum(res.stats.spearmanRho, 2)} · r ${fmtSignedNum(res.stats.pearsonR, 2)}",
                        detail = "95% Fisher range: ${fmtCi(res.stats.fisherCi95, 2)}",
                    ),
                )
                AllTimeSeriesData(
                    title = "Live Heart Rate and Skin Temp",
                    unit = res.yUnit,
                    points = pts,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Sync paired pulse and skin temperature packets to inspect live thermal coupling.",
                )
            }

            "links_lag_explorer" -> {
                val res = buildLagExplorer(summary)
                val pts = nights.entries.mapNotNull { (day, night) ->
                    val hrv = night.hrvMs?.takeIf(::isPos) ?: return@mapNotNull null
                    val prevSteps = activity[day.minusDays(1)]?.steps?.takeIf(::isNonNeg)
                    val lag1Steps = activity[day.minusDays(2)]?.steps?.takeIf(::isNonNeg)
                    val note = buildList {
                        prevSteps?.let { add("Lag0 ${it.roundToInt()} stp") }
                        lag1Steps?.let { add("Lag1 ${it.roundToInt()} stp") }
                    }.joinToString(" · ")
                    AllTimePoint(day = day.toString(), value = hrv, label = note.ifBlank { null })
                }
                val rows = res.pairs.map { pair ->
                    WidgetInspectorRow(
                        label = sanitizeCopy(pair.label.replace("->", "to")),
                        value = "Lag 0 rho ${fmtSignedNum(pair.lag0.spearmanRho, 2)} vs Lag 1 rho ${fmtSignedNum(pair.lag1.spearmanRho, 2)}",
                        detail = sanitizeCopy("Stronger timing: ${pair.dominantLag}. Lag 0 (${pair.lag0Detail}, n=${pair.lag0.n}); Lag 1 (${pair.lag1Detail}, n=${pair.lag1.n})."),
                    )
                }
                AllTimeSeriesData(
                    title = "Same Day vs Next Day Carryover",
                    unit = "ms",
                    points = pts,
                    higherIsBetter = true,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Record at least 6 consecutive days and nights to compare same evening versus next day carryover.",
                )
            }

            "nocturnal_temp_hr_curve" -> {
                val data = computeNocturnalTempHrCurve(summary)
                val multiNightPts = nights.entries.mapNotNull { (day, night) ->
                    val hrs = night.series?.hr?.filter { it.isFinite() && it in 25.0..220.0 }.orEmpty()
                    val tempsC = night.series?.temp?.filter { it.isFinite() && it in 20.0..43.0 }.orEmpty()
                    if (hrs.size < 12 || tempsC.size < 12) return@mapNotNull null
                    val onsetF = Units.cToF(tempsC.first())
                    val peakF = tempsC.maxOf(Units::cToF)
                    val dropBpm = hrs.first() - hrs.min()
                    AllTimePoint(
                        day = day.toString(),
                        value = dropBpm,
                        label = "HR drop ${dropBpm.roundToInt()} bpm · Warming ${fmtSignedNum(peakF - onsetF, 1)}°F",
                    )
                }
                val pts = if (multiNightPts.size >= 2) {
                    multiNightPts
                } else if (data.nightDate != null && data.points.isNotEmpty()) {
                    data.points.map { pt ->
                        val tempNote = pt.tempF?.let { "${String.format(Locale.US, "%.1f°F", it)}" } ?: "temp gap"
                        AllTimePoint(
                            day = data.nightDate,
                            value = pt.hrBpm,
                            label = "${pt.clockLabel} · $tempNote",
                        )
                    }
                } else {
                    emptyList()
                }
                val rows = listOf(
                    WidgetInspectorRow(
                        label = "Finger warming (onset to peak)",
                        value = data.skinWarmingF?.let { "${fmtSignedNum(it, 1)}°F" } ?: "n/a",
                        detail = "Onset ${data.onsetTempF?.let { String.format(Locale.US, "%.1f°F", it) } ?: "n/a"} to peak ${data.peakTempF?.let { String.format(Locale.US, "%.1f°F", it) } ?: "n/a"} at ${data.peakTempClockLabel ?: "n/a"}",
                    ),
                    WidgetInspectorRow(
                        label = "Overnight heart rate drop",
                        value = data.hrDropBpm?.let { "-${it.roundToInt()} bpm" } ?: "n/a",
                        detail = "Onset ${data.onsetHrBpm?.roundToInt() ?: 0} bpm down to ${data.nadirHrBpm?.roundToInt() ?: 0} bpm at ${data.nadirHrClockLabel ?: "n/a"}",
                    ),
                    WidgetInspectorRow(
                        label = "Within night correlation",
                        value = "r ${fmtSignedNum(data.pearsonR, 2)} · rho ${fmtSignedNum(data.spearmanRho, 2)}",
                        detail = "Coupling zone covered ${data.divergenceSharePct.roundToInt()}% of verified temp span (${(data.tempSpanStart * 100).roundToInt()}% to ${(data.tempSpanEnd * 100).roundToInt()}%)",
                    ),
                    WidgetInspectorRow(
                        label = "Peak warmth to HR low lag",
                        value = data.lagMinutes?.let { "${fmtSignedNum(it, 0)} min" } ?: "n/a",
                        detail = "Qualifying nights in local archive: ${data.qualifyingNightCount}",
                    ),
                )
                AllTimeSeriesData(
                    title = if (multiNightPts.size >= 2) "Overnight HR Drop & Warming" else "Overnight Temp & Pulse Curve",
                    unit = "bpm",
                    points = pts,
                    higherIsBetter = multiNightPts.size >= 2,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Sync a full night with overnight heart rate and skin temperature curves.",
                )
            }

            "bedtime_sweet_spot" -> {
                val data = computeBedtimeSweetSpot(summary)
                val pts = if (data.hrv.scatterPoints.isNotEmpty()) {
                    data.hrv.scatterPoints.map { pt ->
                        val inBand = data.hrv.optimalStartHour != null && data.hrv.optimalEndHour != null &&
                            pt.shiftedHour >= data.hrv.optimalStartHour - 1e-6 &&
                            pt.shiftedHour <= data.hrv.optimalEndHour + 1e-6
                        AllTimePoint(
                            day = pt.date,
                            value = pt.value,
                            label = "Bed ${pt.clockLabel} (${if (inBand) "in sweet spot" else "outside"})",
                        )
                    }
                } else {
                    nights.entries.mapNotNull { (day, n) ->
                        val bed = parseClockHour(n.start)?.let(::shiftBedtimeHour) ?: return@mapNotNull null
                        val hrv = n.hrvMs?.takeIf(::isPos) ?: return@mapNotNull null
                        AllTimePoint(day = day.toString(), value = hrv, label = "Bed ${formatClockHour(wrapClockHour(bed))}")
                    }
                }
                val rows = ArrayList<WidgetInspectorRow>()
                for (m in SweetSpotMetric.entries) {
                    val mod = data.modelFor(m)
                    val window = mod.optimalWindowLabel?.replace("-", " to ") ?: "Needs 10+ nights"
                    rows.add(
                        WidgetInspectorRow(
                            label = "${m.label} 60m sweet spot",
                            value = window,
                            detail = if (mod.available) {
                                "Inside avg ${mod.sweetSpotMean?.roundToInt() ?: 0} ${m.unit} vs outside ${mod.outsideMean?.roundToInt() ?: 0} ${m.unit} (${fmtSignedNum(mod.gainVsOutside, 1)} ${m.unit}, n=${mod.nightCount})"
                            } else {
                                "Have ${mod.nightCount} of 10 required nights"
                            },
                        )
                    )
                }
                for (bin in data.hrv.bins30m) {
                    rows.add(
                        WidgetInspectorRow(
                            label = "Bedtime ${bin.rangeLabel}",
                            value = "${bin.meanValue.roundToInt()} ms avg",
                            detail = "${bin.count} recorded night${if (bin.count == 1) "" else "s"}",
                        )
                    )
                }
                AllTimeSeriesData(
                    title = "Bedtime Sweet Spot (HRV)",
                    unit = "ms",
                    points = pts,
                    higherIsBetter = true,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Record at least 10 nights with bedtime and HRV to fit your curved bedtime sweet spot.",
                )
            }

            else -> null
        }
    }

    // ── Ring Domain Inspector Builders (12) ───────────────────────────────────────────────────

    private fun buildRingInspector(key: String, ctx: CardContext): AllTimeSeriesData? {
        val zone = ZoneId.systemDefault()
        val unixOf: (md.thomas.openoura.data.EventStore.Ev) -> Long? = { ev -> ctx.unixOf(ev) }
        val fallbackDay = resolveFallbackIsoDay(ctx, zone)

        return when (key) {
            "ring_battery_drain" -> {
                val model = computeRingBatteryCard(ctx.telemetry.batterySamples)
                val b = model.forecast
                val pts = ctx.telemetry.batterySamples
                    .filter { it.pct in 0..100 && isValidEpochSec(it.unixSec) }
                    .sortedBy { it.unixSec }
                    .map { s ->
                        val zdt = safeInstantOfEpochSecond(s.unixSec).atZone(zone)
                        val mvNote = s.voltageMv?.takeIf { it > 0 }?.let { " · $it mV" }.orEmpty()
                        AllTimePoint(
                            day = zdt.toLocalDate().toString(),
                            value = s.pct.toDouble(),
                            label = "${zdt.format(HM_FMT)}$mvNote",
                        )
                    }
                val rows = listOf(
                    WidgetInspectorRow(
                        label = "Latest battery level",
                        value = b.latestPct?.let { "$it%" } ?: "n/a",
                        detail = b.latestVoltageMv?.let { "Cell voltage: $it mV" } ?: "No voltage attached",
                    ),
                    WidgetInspectorRow(
                        label = "Estimated drain speed",
                        value = b.pctPerDay?.let { "${String.format(Locale.US, "%.1f", it)}%/day" } ?: "Waiting for 1h+ drop",
                        detail = model.estimatedHoursLeft?.let { "About ${it.roundToInt()} hours remaining" }
                            ?: "Needs >= 1 hour and >= 1% uninterrupted discharge",
                    ),
                    WidgetInspectorRow(
                        label = "Logged battery packets",
                        value = "${b.samplesCount}",
                        detail = b.dischargeSpanHours?.let { "Current discharge run spans ${String.format(Locale.US, "%.1f", it)} hours" }
                            ?: "Single reading so far",
                    ),
                )
                AllTimeSeriesData(
                    title = "Ring Battery Level History",
                    unit = "%",
                    points = pts,
                    higherIsBetter = true,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Sync your ring to log battery percentage readings over time.",
                )
            }

            "ring_charge_cycles" -> {
                val res = computeChargeCycles(ctx.telemetry.batterySamples, ctx.nowUnix)
                val allSessions = computeAllChargeSessionsForInspector(ctx.telemetry.batterySamples)
                val pts = if (allSessions.isNotEmpty()) {
                    allSessions.map { s ->
                        val zdt = safeInstantOfEpochSecond(s.first).atZone(zone)
                        AllTimePoint(
                            day = zdt.toLocalDate().toString(),
                            value = s.second.toDouble(),
                            label = s.third,
                        )
                    }
                } else {
                    ctx.telemetry.batterySamples
                        .filter { it.pct in 0..100 && isValidEpochSec(it.unixSec) }
                        .sortedBy { it.unixSec }
                        .map { s ->
                            val zdt = safeInstantOfEpochSecond(s.unixSec).atZone(zone)
                            AllTimePoint(day = zdt.toLocalDate().toString(), value = s.pct.toDouble(), label = zdt.format(HM_FMT))
                        }
                }
                val rows = ArrayList<WidgetInspectorRow>()
                rows.add(
                    WidgetInspectorRow(
                        label = "Equivalent full cycles (EFC)",
                        value = String.format(Locale.US, "%.2f cycles", res.equivalentFullCycles),
                        detail = "${res.totalGainPct}% cumulative battery added across ${res.sessionCount} charge sessions",
                    )
                )
                rows.add(
                    WidgetInspectorRow(
                        label = "Typical charge session",
                        value = res.avgGainPct?.let { "+${it.roundToInt()}% avg gain" } ?: "n/a",
                        detail = res.avgDurationMin?.let { "Average measured duration: ${it.roundToInt()} min" }
                            ?: "Duration shown when readings bracket charger start and end within 3 hours",
                    )
                )
                for (s in res.recentSessions.asReversed()) {
                    val zdt = safeInstantOfEpochSecond(s.endUnix).atZone(zone)
                    val durText = s.durationMin?.let { " in ${it.roundToInt()}m" }.orEmpty()
                    rows.add(
                        WidgetInspectorRow(
                            label = "${zdt.toLocalDate()} ${zdt.format(HM_FMT)}",
                            value = "${s.startPct}% to ${s.endPct}% (+${s.gainPct}%)",
                            detail = "Charge session completed$durText",
                        )
                    )
                }
                AllTimeSeriesData(
                    title = "Charge Sessions History",
                    unit = "%",
                    points = pts,
                    higherIsBetter = true,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Charge your ring by at least 3% between syncs to log charging sessions.",
                )
            }

            "ring_battery_voltage" -> {
                val res = computeBatteryVoltageCurve(ctx.telemetry.batterySamples)
                val pts = ctx.telemetry.batterySamples
                    .filter { it.pct in 0..100 && it.voltageMv != null && it.voltageMv in 2500..4600 && isValidEpochSec(it.unixSec) }
                    .sortedBy { it.unixSec }
                    .map { s ->
                        val zdt = safeInstantOfEpochSecond(s.unixSec).atZone(zone)
                        AllTimePoint(
                            day = zdt.toLocalDate().toString(),
                            value = s.voltageMv!!.toDouble(),
                            label = "${zdt.format(HM_FMT)} · ${s.pct}% charge",
                        )
                    }
                val rows = ArrayList<WidgetInspectorRow>()
                rows.add(
                    WidgetInspectorRow(
                        label = "Latest cell voltage",
                        value = res.latestVoltageMv?.let { "$it mV" } ?: "n/a",
                        detail = res.headroomMv?.let { "+$it mV margin above 3400 mV Bluetooth brownout floor" } ?: "n/a",
                    )
                )
                rows.add(
                    WidgetInspectorRow(
                        label = "Observed voltage range",
                        value = if (res.minVoltageMv != null && res.maxVoltageMv != null) {
                            "${res.minVoltageMv} to ${res.maxVoltageMv} mV"
                        } else {
                            "n/a"
                        },
                        detail = res.mvPer10Pct?.let { "Slope: ${String.format(Locale.US, "%.0f", it)} mV per 10% charge (${res.sampleCount} readings)" }
                            ?: "Needs >= 5% charge span to fit slope (${res.socSpanPct}% span so far)",
                    )
                )
                for (bin in res.bins) {
                    val lo = bin.binIndex * 10
                    val hi = if (bin.binIndex == 9) 100 else lo + 9
                    rows.add(
                        WidgetInspectorRow(
                            label = "Charge bucket $lo% to $hi%",
                            value = "${bin.medianMv.roundToInt()} mV median",
                            detail = "${bin.minMv} to ${bin.maxMv} mV (${bin.count} readings)",
                        )
                    )
                }
                AllTimeSeriesData(
                    title = "Battery Cell Voltage History",
                    unit = "mV",
                    points = pts,
                    higherIsBetter = true,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Sync at least 3 battery voltage readings to trace your cell curve.",
                )
            }

            "ring_sensor_streams" -> {
                val res = buildRingSensorStreams(ctx.quickRaw, ctx.events)
                val dailyCounts = TreeMap<LocalDate, Long>()
                for (ev in ctx.events) {
                    val u = unixOf(ev)?.takeIf(::isValidEpochSec) ?: ev.cu.takeIf(::isValidEpochSec) ?: continue
                    val day = safeInstantOfEpochSecond(u).atZone(zone).toLocalDate()
                    dailyCounts[day] = (dailyCounts[day] ?: 0L) + 1L
                }
                val pts = if (dailyCounts.isNotEmpty()) {
                    dailyCounts.entries.map { (d, cnt) ->
                        AllTimePoint(day = d.toString(), value = cnt.toDouble(), label = "${String.format(Locale.US, "%,d", cnt)} packets")
                    }
                } else if (res.breakdown.totalEvents > 0L) {
                    listOf(AllTimePoint(day = fallbackDay, value = res.breakdown.totalEvents.toDouble(), label = "${res.distinctStreams} streams"))
                } else {
                    emptyList()
                }
                val rows = ArrayList<WidgetInspectorRow>()
                rows.add(
                    WidgetInspectorRow(
                        label = "Total synced packets",
                        value = String.format(Locale.US, "%,d", res.breakdown.totalEvents),
                        detail = "Decoded share: ${res.decodedPct?.let { "${it.roundToInt()}%" } ?: "n/a"} across ${res.distinctStreams} active sensor streams",
                    )
                )
                for (stream in res.breakdown.streams) {
                    rows.add(
                        WidgetInspectorRow(
                            label = sanitizeCopy(stream.label),
                            value = "${String.format(Locale.US, "%,d", stream.count)} pkts (${String.format(Locale.US, "%.1f%%", stream.sharePct)})",
                            detail = "Stream key: ${sanitizeCopy(stream.kind)}",
                        )
                    )
                }
                AllTimeSeriesData(
                    title = "Daily Sensor Packet Volume",
                    unit = "pkts",
                    points = pts,
                    higherIsBetter = true,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Sync your ring to inspect packet volume across every hardware sensor stream.",
                )
            }

            "ring_ppg_quality" -> {
                val res = computePpgSignalQuality(ctx.events, unixOf, zone)
                val dailyClean = TreeMap<LocalDate, Pair<Int, Int>>() // clean to total beats
                for (ev in ctx.events) {
                    if (ev.tag != TAG_GREEN_IBI_QUALITY || ev.json == null) continue
                    val u = unixOf(ev)?.takeIf(::isValidEpochSec) ?: ev.cu.takeIf(::isValidEpochSec) ?: continue
                    val day = safeInstantOfEpochSecond(u).atZone(zone).toLocalDate()
                    val qArr = ev.json["quality"] as? kotlinx.serialization.json.JsonArray
                    val ibiArr = ev.json["ibi_ms"] as? kotlinx.serialization.json.JsonArray
                    val n = max(qArr?.size ?: 0, ibiArr?.size ?: 0)
                    if (n == 0) continue
                    var c = 0
                    for (k in 0 until n) {
                        val q = (qArr?.getOrNull(k) as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
                        val ibi = (ibiArr?.getOrNull(k) as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull()
                        val okQ = q == null || q == 1
                        val okIbi = ibi != null && ibi.isFinite() && ibi in 300.0..2000.0
                        if (okQ && okIbi) c++
                    }
                    val prev = dailyClean[day] ?: (0 to 0)
                    dailyClean[day] = (prev.first + c) to (prev.second + n)
                }
                val pts = when {
                    dailyClean.size >= 2 -> dailyClean.entries.map { (d, pair) ->
                        val pct = if (pair.second > 0) pair.first * 100.0 / pair.second else 0.0
                        AllTimePoint(day = d.toString(), value = pct, label = "${pair.first}/${pair.second} clean beats")
                    }
                    res.hourlyBuckets.isNotEmpty() -> res.hourlyBuckets.map { b ->
                        AllTimePoint(day = b.date, value = b.cleanPct, label = "${b.label} · ${b.sampleCount} beats")
                    }
                    res.cleanYieldPct != null -> listOf(
                        AllTimePoint(day = fallbackDay, value = res.cleanYieldPct, label = "${res.totalSamples} beats"),
                    )
                    else -> emptyList()
                }
                val rows = listOf(
                    WidgetInspectorRow(
                        label = "Clean optical beat yield",
                        value = res.cleanYieldPct?.let { String.format(Locale.US, "%.1f%%", it) } ?: "n/a",
                        detail = "Fit status: ${res.fitGrade ?: "collecting beats"} (${res.cleanSampleCount}/${res.totalSamples} beats across ${res.packetCount} packets)",
                    ),
                    WidgetInspectorRow(
                        label = "Firmware quality pass rate",
                        value = res.firmwarePassPct?.let { String.format(Locale.US, "%.1f%%", it) } ?: "n/a",
                        detail = "Firmware flagged beats: ${res.firmwareFlaggedCount}",
                    ),
                    WidgetInspectorRow(
                        label = "Valid beat spacing (300 to 2000 ms)",
                        value = res.inRangePct?.let { String.format(Locale.US, "%.1f%%", it) } ?: "n/a",
                        detail = "Out of range beats: ${res.outOfRangeCount}",
                    ),
                    WidgetInspectorRow(
                        label = "Sudden >30% beat jump rate",
                        value = res.jumpArtifactPct?.let { String.format(Locale.US, "%.1f%%", it) } ?: "n/a",
                        detail = "${res.jumpArtifactCount} jump glitches across ${res.evaluatedPairCount} adjacent beat pairs",
                    ),
                )
                AllTimeSeriesData(
                    title = "Optical PPG Signal Cleanliness",
                    unit = "%",
                    points = pts,
                    higherIsBetter = true,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Sync at least 20 optical heartbeat samples to inspect signal cleanliness.",
                )
            }

            "ring_feature_sessions" -> {
                val res = computeFeatureSessions(ctx.events, unixOf)
                val dailyCounts = TreeMap<LocalDate, Int>()
                for (ev in ctx.events) {
                    if (ev.tag != TAG_FEATURE_SESSION || ev.json == null) continue
                    val u = unixOf(ev)?.takeIf(::isValidEpochSec) ?: ev.cu.takeIf(::isValidEpochSec) ?: continue
                    val day = safeInstantOfEpochSecond(u).atZone(zone).toLocalDate()
                    dailyCounts[day] = (dailyCounts[day] ?: 0) + 1
                }
                val pts = if (dailyCounts.isNotEmpty()) {
                    dailyCounts.entries.map { (d, cnt) ->
                        AllTimePoint(day = d.toString(), value = cnt.toDouble(), label = "$cnt session events")
                    }
                } else if (res.totalEvents > 0) {
                    listOf(AllTimePoint(day = fallbackDay, value = res.totalEvents.toDouble(), label = "feature events"))
                } else {
                    emptyList()
                }
                val rows = ArrayList<WidgetInspectorRow>()
                rows.add(
                    WidgetInspectorRow(
                        label = "Clean session completion",
                        value = res.normalCompletionPct?.let { "${it.roundToInt()}%" } ?: "n/a",
                        detail = "${res.startCount} starts · ${res.normalEndCount} normal ends · ${res.interruptedCount} interrupted · ${res.errorCount} errors",
                    )
                )
                for (feat in res.byFeature) {
                    rows.add(
                        WidgetInspectorRow(
                            label = sanitizeCopy(feat.label),
                            value = "${feat.totalCount} events",
                            detail = "${feat.startCount} starts · ${feat.normalEndCount} normal · ${feat.interruptedCount} interrupted · ${feat.errorCount} errors",
                        )
                    )
                }
                for (st in res.byStatus) {
                    rows.add(
                        WidgetInspectorRow(
                            label = "Status: ${sanitizeCopy(st.label)}",
                            value = "${st.count}",
                            detail = "Code ${st.statusCode ?: "?"} (${sanitizeCopy(st.rawName)})",
                        )
                    )
                }
                AllTimeSeriesData(
                    title = "Background Feature Sessions",
                    unit = "events",
                    points = pts,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Sync background feature session packets (tag 108) from your ring.",
                )
            }

            "ring_wear_state" -> {
                val res = computeWearAndStateTimeline(ctx.events, unixOf, ctx.nowUnix, zone)
                val dailyWornHours = computeDailyWearHoursForInspector(ctx, zone)
                val pts = if (dailyWornHours.isNotEmpty()) {
                    dailyWornHours.entries.map { (d, hrs) ->
                        val validTag = if (hrs >= 10.0) "10h+ valid day" else "partial wear"
                        AllTimePoint(day = d.toString(), value = hrs, label = validTag)
                    }
                } else if (res.totalTransitions > 0) {
                    val day = res.targetDate ?: fallbackDay
                    listOf(AllTimePoint(day = day, value = res.wornMin / 60.0, label = res.latestPhase?.label))
                } else {
                    emptyList()
                }
                val rows = ArrayList<WidgetInspectorRow>()
                rows.add(
                    WidgetInspectorRow(
                        label = "Latest tracked day (${res.targetDate ?: "n/a"})",
                        value = String.format(Locale.US, "%.1fh worn", res.wornMin / 60.0),
                        detail = "Off finger ${res.offFingerMin.roundToInt()}m · Charger ${res.chargerMin.roundToInt()}m · 10h valid day: ${if (res.meetsValidDay10h) "yes" else "not yet"}",
                    )
                )
                for (tr in res.recentTransitions) {
                    rows.add(
                        WidgetInspectorRow(
                            label = "${tr.timeLabel} · ${tr.phase.label}",
                            value = if (tr.tag == TAG_WEAR_EVENT) "wear event" else "state change",
                            detail = sanitizeCopy("State s${tr.stateCode ?: "?"} ${tr.rawText}".trim()),
                        )
                    )
                }
                AllTimeSeriesData(
                    title = "Daily Ring Wear Hours",
                    unit = "h",
                    points = pts,
                    higherIsBetter = true,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Sync wear and charger state events (tags 83 and 69) to track daily wear hours.",
                )
            }

            "ring_hourly_coverage" -> {
                val fullCov = computeHourlyCoverageHeatmap(ctx.events, unixOf, zone, maxDays = 3650)
                val pts = fullCov.days.map { row ->
                    AllTimePoint(
                        day = row.date,
                        value = row.activeHours.toDouble(),
                        label = "${row.activeHours}/24h active · ${String.format(Locale.US, "%,d", row.totalEvents)} pkts",
                    )
                }
                val rows = listOf(
                    WidgetInspectorRow(
                        label = "Active recording hours",
                        value = "${fullCov.activeHoursTotal}h of ${fullCov.spannedHoursTotal}h",
                        detail = "Span coverage: ${fullCov.coveragePctOfSpan?.let { "${it.roundToInt()}%" } ?: "n/a"} (${fullCov.gapHoursTotal} gap hours)",
                    ),
                    WidgetInspectorRow(
                        label = "Longest unbroken recording streak",
                        value = "${fullCov.longestContinuousHours} hours",
                        detail = "Longest internal gap: ${fullCov.longestInternalGapHours} hours",
                    ),
                    WidgetInspectorRow(
                        label = "10+ active hour days",
                        value = "${fullCov.validDays10h}/${fullCov.days.size} days",
                        detail = "Peak hourly packet density: ${fullCov.maxHourlyEvents} events/hour",
                    ),
                )
                AllTimeSeriesData(
                    title = "Daily Active Recording Hours",
                    unit = "h",
                    points = pts,
                    higherIsBetter = true,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Sync dated ring packets to view your 24 hour recording coverage history.",
                )
            }

            "ring_storage_inventory" -> {
                val res = computeStorageInventory(ctx.summary, ctx.livePulse, ctx.quickRaw, ctx.events, unixOf, zone)
                val dailyCounts = TreeMap<LocalDate, Long>()
                for (ev in ctx.events) {
                    val u = unixOf(ev)?.takeIf(::isValidEpochSec) ?: ev.cu.takeIf(::isValidEpochSec) ?: continue
                    val day = safeInstantOfEpochSecond(u).atZone(zone).toLocalDate()
                    dailyCounts[day] = (dailyCounts[day] ?: 0L) + 1L
                }
                val pts = when {
                    dailyCounts.isNotEmpty() -> dailyCounts.entries.map { (d, cnt) ->
                        AllTimePoint(day = d.toString(), value = cnt.toDouble(), label = "${String.format(Locale.US, "%,d", cnt)} stored")
                    }
                    res.totalEvents > 0L -> listOf(
                        AllTimePoint(day = fallbackDay, value = res.totalEvents.toDouble(), label = "SQLite total"),
                    )
                    else -> emptyList()
                }
                val rows = listOf(
                    WidgetInspectorRow(
                        label = "Local SQLite events",
                        value = String.format(Locale.US, "%,d total", res.totalEvents),
                        detail = "${String.format(Locale.US, "%,d", res.decodedEvents)} decoded (${res.decodedPct?.let { "${it.roundToInt()}%" } ?: "n/a"})",
                    ),
                    WidgetInspectorRow(
                        label = "Stored history span",
                        value = String.format(Locale.US, "%.1f days · %d nights", res.daysOfData, res.recordedNights),
                        detail = if (res.earliestLabel != null && res.latestLabel != null) {
                            "${res.earliestLabel} to ${res.latestLabel}"
                        } else {
                            "${res.observedCalendarDays} observed calendar days"
                        },
                    ),
                    WidgetInspectorRow(
                        label = "Average ingest rate",
                        value = res.eventsPerHour?.let { "${it.roundToInt()} events/hour" } ?: "n/a",
                        detail = "Next ring sync cursor: ${res.nextCursor ?: "n/a"}",
                    ),
                )
                AllTimeSeriesData(
                    title = "Local SQLite Ingest History",
                    unit = "events",
                    points = pts,
                    higherIsBetter = true,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Sync your ring to populate your local SQLite database inventory.",
                )
            }

            "ring_ble_sync" -> {
                val res = computeBleSyncCadence(ctx.events, unixOf, ctx.livePulse, ctx.nowUnix, zone)
                val dailySyncs = TreeMap<LocalDate, Int>()
                for (ev in ctx.events) {
                    if (ev.tag != TAG_BLE_CONNECTION && ev.tag != TAG_TIME_SYNC) continue
                    val u = (if (ev.tag == TAG_TIME_SYNC) ev.long("unix_time")?.takeIf(::isValidEpochSec) else null)
                        ?: unixOf(ev)?.takeIf(::isValidEpochSec)
                        ?: ev.cu.takeIf(::isValidEpochSec)
                        ?: continue
                    val day = safeInstantOfEpochSecond(u).atZone(zone).toLocalDate()
                    dailySyncs[day] = (dailySyncs[day] ?: 0) + 1
                }
                val pts = when {
                    dailySyncs.isNotEmpty() -> dailySyncs.entries.map { (d, cnt) ->
                        AllTimePoint(day = d.toString(), value = cnt.toDouble(), label = "$cnt BLE/sync packets")
                    }
                    res.evidenceCount > 0 -> {
                        val day = res.lastSyncUnix?.takeIf(::isValidEpochSec)
                            ?.let { safeInstantOfEpochSecond(it).atZone(zone).toLocalDate().toString() }
                            ?: fallbackDay
                        listOf(AllTimePoint(day = day, value = res.sessionCount.coerceAtLeast(1).toDouble(), label = res.freshnessState))
                    }
                    else -> emptyList()
                }
                val rows = listOf(
                    WidgetInspectorRow(
                        label = "Latest sync freshness",
                        value = res.freshnessState ?: "n/a",
                        detail = "Last sync: ${res.lastSyncLabel ?: "n/a"} (${res.minutesSinceLastSync?.roundToInt() ?: 0} min ago)",
                    ),
                    WidgetInspectorRow(
                        label = "Gap between sync sessions",
                        value = res.medianIntervalMin?.let { "${it.roundToInt()} min median" } ?: "Single session",
                        detail = if (res.minIntervalMin != null && res.maxIntervalMin != null) {
                            "Range ${res.minIntervalMin.roundToInt()}m to ${res.maxIntervalMin.roundToInt()}m across ${res.sessionCount} sessions"
                        } else {
                            "${res.sessionCount} session logged"
                        },
                    ),
                    WidgetInspectorRow(
                        label = "Raw sync packets",
                        value = "${res.bleEventCount} BLE · ${res.timeSyncCount} time syncs",
                        detail = "Clustered with a 5 minute session window",
                    ),
                )
                AllTimeSeriesData(
                    title = "Bluetooth Sync Activity",
                    unit = "pkts",
                    points = pts,
                    higherIsBetter = true,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Connect and sync your ring over Bluetooth to build sync cadence history.",
                )
            }

            "ring_rtc_clock" -> {
                val res = computeRtcClockHealth(ctx.events, ctx.ringClock)
                val pts = when {
                    res.driftIntervals.isNotEmpty() -> res.driftIntervals.map { iv ->
                        val zdt = safeInstantOfEpochSecond(iv.endUnix).atZone(zone)
                        AllTimePoint(
                            day = zdt.toLocalDate().toString(),
                            value = iv.driftSecPerDay,
                            label = "${fmtSignedNum(iv.driftPpm, 0)} ppm (${(iv.wallSec / 60).coerceAtLeast(1)}m span)",
                        )
                    }
                    res.totalAnchors > 0 -> {
                        val anchorDays = TreeMap<LocalDate, Int>()
                        for (ev in ctx.events) {
                            if (ev.tag != TAG_RTC_BEACON && ev.tag != TAG_TIME_SYNC) continue
                            val u = ev.long("unix_time")?.takeIf(::isValidEpochSec) ?: continue
                            val d = safeInstantOfEpochSecond(u).atZone(zone).toLocalDate()
                            anchorDays[d] = (anchorDays[d] ?: 0) + 1
                        }
                        if (anchorDays.isNotEmpty()) {
                            anchorDays.entries.map { (d, cnt) ->
                                AllTimePoint(day = d.toString(), value = cnt.toDouble(), label = "$cnt clock anchors")
                            }
                        } else {
                            listOf(AllTimePoint(day = fallbackDay, value = res.totalAnchors.toDouble(), label = res.status))
                        }
                    }
                    else -> emptyList()
                }
                val rows = listOf(
                    WidgetInspectorRow(
                        label = "Clock health status",
                        value = res.status,
                        detail = "Median crystal drift: ${res.medianDriftSecPerDay?.let { "${fmtSignedNum(it, 2)} s/day" } ?: "needs 2+ anchors in same boot"} (${res.medianDriftPpm?.let { "${fmtSignedNum(it, 0)} ppm" } ?: "n/a"})",
                    ),
                    WidgetInspectorRow(
                        label = "Time anchors & boot epochs",
                        value = "${res.totalAnchors} anchors · ${res.bootEpochCount} epochs",
                        detail = "${res.rtcBeaconCount} RTC beacons · ${res.ringTimeSyncCount} time syncs · ${res.bootMarkerCount} boot markers",
                    ),
                    WidgetInspectorRow(
                        label = "RingClock alignment residual",
                        value = res.medianClockResidualSec?.let { "${String.format(Locale.US, "%.2f", it)}s median" } ?: "n/a",
                        detail = "Anomalous >2% stall or jump intervals: ${res.anomalousIntervalCount}",
                    ),
                )
                AllTimeSeriesData(
                    title = if (res.driftIntervals.isNotEmpty()) "Ring Clock Drift (s/day)" else "Ring Clock Anchors",
                    unit = if (res.driftIntervals.isNotEmpty()) "s/day" else "anchors",
                    points = pts,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Sync two or more clock anchors in the same ring boot cycle to measure crystal drift.",
                )
            }

            "ring_hardware_diagnostics" -> {
                val res = computeHardwareDiagnostics(ctx.summary, ctx.quickRaw, ctx.events, unixOf)
                val diagDays = TreeMap<LocalDate, Int>()
                for (ev in ctx.events) {
                    if (ev.tag != TAG_RING_START && ev.tag != TAG_SELF_TEST_DATA && ev.tag != TAG_SELF_TEST_EVENT) continue
                    val u = unixOf(ev)?.takeIf(::isValidEpochSec) ?: ev.cu.takeIf(::isValidEpochSec) ?: continue
                    val d = safeInstantOfEpochSecond(u).atZone(zone).toLocalDate()
                    diagDays[d] = (diagDays[d] ?: 0) + 1
                }
                val pts = when {
                    diagDays.isNotEmpty() -> diagDays.entries.map { (d, cnt) ->
                        AllTimePoint(day = d.toString(), value = cnt.toDouble(), label = "$cnt boot/self test events")
                    }
                    res.evidenceCount > 0 -> listOf(
                        AllTimePoint(day = fallbackDay, value = res.evidenceCount.toDouble(), label = res.firmwareVersion?.let { "fw $it" }),
                    )
                    else -> emptyList()
                }
                val rows = ArrayList<WidgetInspectorRow>()
                rows.add(
                    WidgetInspectorRow(
                        label = "Ring identity",
                        value = "Serial ${sanitizeCopy(res.serial ?: "unknown")}",
                        detail = "Firmware ${sanitizeCopy(res.firmwareVersion ?: "n/a")} · Bootloader ${sanitizeCopy(res.bootloaderVersion ?: "n/a")} · API ${sanitizeCopy(res.apiVersion ?: "n/a")}",
                    )
                )
                rows.add(
                    WidgetInspectorRow(
                        label = "Reboot & firmware history",
                        value = "${res.bootCount} logged boots",
                        detail = if (res.firmwareHistory.isNotEmpty()) {
                            "Seen firmware versions: ${res.firmwareHistory.joinToString(" to ") { sanitizeCopy(it) }}"
                        } else {
                            "Radio scan events: ${res.radioScanEvents}"
                        },
                    )
                )
                for ((reasonCode, cnt) in res.bootReasonCounts) {
                    rows.add(
                        WidgetInspectorRow(
                            label = "Boot reason code $reasonCode",
                            value = "$cnt boot${if (cnt == 1) "" else "s"}",
                            detail = "Raw tag 65 ring_start reason counter",
                        )
                    )
                }
                for (sub in res.selfTestSubtypes) {
                    rows.add(
                        WidgetInspectorRow(
                            label = "Self test subtype ${sub.hexLabel}",
                            value = "${sub.count} pkts (${String.format(Locale.US, "%.1f%%", sub.sharePct)})",
                            detail = "Raw tag 121 diagnostic subtype byte",
                        )
                    )
                }
                AllTimeSeriesData(
                    title = "Hardware & Diagnostic Events",
                    unit = "events",
                    points = pts,
                    showAverageLine = true,
                    detailRows = rows,
                    emptyHint = "Sync your ring to inspect firmware versions, boot history, and self test packets.",
                )
            }

            else -> null
        }
    }

    // ── DNA Lab Full-SNP Inspector Builders (12) ──────────────────────────────────────────────

    private fun buildDnaInspector(
        panelKey: String,
        ctx: CardContext,
        dnaSuite: DnaPanelsEngine.DnaSuiteSnapshot?,
    ): AllTimeSeriesData? {
        if (panelKey == "dna_ring_synergy") {
            return buildDnaRingSynergyInspector(ctx, dnaSuite)
        }
        val expectedTitle = when (panelKey) {
            "coverage" -> "Genome Call Quality"
            "category_matrix" -> "Category Balance"
            "pgx" -> "Pharmacogenomics Panel"
            "nutrigenomics" -> "Nutrigenomics & Methylation"
            "athletic" -> "Athletic & Recovery Genetics"
            "sleep" -> "Sleep & Circadian Genetics"
            "cardio" -> "Cardiometabolic & ApoE"
            "neuro" -> "Neuro & Stress Genetics"
            "immune" -> "Immune & Oxidative Genetics"
            "sensory" -> "Sensory & Physical Traits"
            "scores" -> "Composite & PGS Scores"
            else -> return null
        }
        if (dnaSuite == null) {
            return AllTimeSeriesData(
                title = "$expectedTitle Markers",
                unit = "",
                points = emptyList(),
                showAverageLine = false,
                detailRows = listOf(
                    WidgetInspectorRow(
                        label = "DNA report status",
                        value = "Not cached on device",
                        detail = "Open DNA Lab and tap refresh to score your genome file on your self hosted hub.",
                    )
                ),
                emptyHint = "Load your genome report from your hub in DNA Lab to inspect every tested SNP.",
            )
        }
        return when (panelKey) {
            "coverage" -> buildDnaCoverageInspector(dnaSuite.coverage)
            "category_matrix" -> buildDnaCategoryMatrixInspector(dnaSuite.categoryMatrix)
            "pgx" -> buildDnaPgxInspector(dnaSuite.pgx)
            "nutrigenomics" -> buildDnaNutrigenomicsInspector(dnaSuite.nutrigenomics)
            "athletic" -> buildDnaAthleticInspector(dnaSuite.athletic)
            "sleep" -> buildDnaSleepInspector(dnaSuite.sleep)
            "cardio" -> buildDnaCardioInspector(dnaSuite.cardio)
            "neuro" -> buildDnaNeuroInspector(dnaSuite.neuro)
            "immune" -> buildDnaImmuneInspector(dnaSuite.immune)
            "sensory" -> buildDnaSensoryInspector(dnaSuite.sensory)
            "scores" -> buildDnaScoresInspector(dnaSuite.scores)
            else -> null
        }
    }

    fun buildDnaCoverageInspector(model: DnaPanelsEngine.CoverageSummary): AllTimeSeriesData {
        val rows = ArrayList<WidgetInspectorRow>()
        rows.add(
            WidgetInspectorRow(
                label = "Genome file & build",
                value = sanitizeCopy(model.fileName),
                detail = "Reference build: ${sanitizeCopy(model.genomeBuild ?: "unspecified")} · Call rate ${model.callRatePct.roundToInt()}% (${model.matchedTraits}/${model.totalTraits} catalog SNPs)",
            )
        )
        rows.add(
            WidgetInspectorRow(
                label = "Uncalled & missing sites",
                value = "${model.noCallTraits} no call · ${model.missingTraits} not on chip",
                detail = "Matched split: ${model.goodCount} favorable, ${model.neutralCount} neutral, ${model.watchCount} watch",
            )
        )
        rows.add(
            WidgetInspectorRow(
                label = "Evaluated multi SNP scores",
                value = "${model.scoreCount} total (${model.builtinScoreCount} built in · ${model.pgsScoreCount} EBI PGS)",
                detail = "Mean SNP coverage: ${model.avgScoreCoveragePct?.let { "${it.roundToInt()}%" } ?: "n/a"} (${model.totalScoreAmbiguous} ambiguous, ${model.totalScoreMismatched} mismatched excluded)",
            )
        )
        for (cat in model.categoryRows) {
            rows.add(
                WidgetInspectorRow(
                    label = "${cat.displayName} category coverage",
                    value = "${cat.matched}/${cat.total} called (${(cat.callRate * 100.0).roundToInt()}%)",
                    detail = "${cat.good} good · ${cat.neutral} neutral · ${cat.watch} watch · ${cat.noCall} no call · ${cat.missing} missing",
                )
            )
        }
        for (sc in model.allScores) {
            rows.add(scoreToInspectorRow(sc))
        }
        for (trait in sortTraitsForInspector(model.allTraits)) {
            rows.add(traitToInspectorRow(trait))
        }
        return AllTimeSeriesData(
            title = "Genome Call Quality & All Markers",
            unit = "",
            points = emptyList(),
            showAverageLine = false,
            detailRows = rows,
            emptyHint = "Your DNA call table is static over time. Every catalog marker and score coverage row is listed below.",
        )
    }

    fun buildDnaCategoryMatrixInspector(model: DnaPanelsEngine.CategoryMatrixModel): AllTimeSeriesData {
        val rows = ArrayList<WidgetInspectorRow>()
        rows.add(
            WidgetInspectorRow(
                label = "Overall matched variant balance",
                value = "${model.totalMatched} matched markers",
                detail = "${model.goodCount} favorable · ${model.neutralCount} neutral · ${model.watchCount} watch",
            )
        )
        for (row in model.rows) {
            rows.add(
                WidgetInspectorRow(
                    label = "${row.displayName} (${row.matched}/${row.total} called)",
                    value = "${row.good} good · ${row.neutral} neutral · ${row.watch} watch",
                    detail = "Watch share ${(row.watchFrac * 100f).roundToInt()}% · Favorable share ${(row.goodFrac * 100f).roundToInt()}%",
                )
            )
        }
        for (trait in sortTraitsForInspector(model.allTraits)) {
            rows.add(traitToInspectorRow(trait))
        }
        return AllTimeSeriesData(
            title = "Category Balance & Full Variant List",
            unit = "",
            points = emptyList(),
            showAverageLine = false,
            detailRows = rows,
            emptyHint = "Your DNA variant breakdown does not change day to day. Every marker across all 8 categories is listed below.",
        )
    }

    fun buildDnaPgxInspector(model: DnaPanelsEngine.PgxPanelModel): AllTimeSeriesData {
        val rows = ArrayList<WidgetInspectorRow>()
        rows.add(
            WidgetInspectorRow(
                label = "Clinical safety notice",
                value = "${model.matchedTraits}/${model.totalTraits} PGx sites called",
                detail = "Educational pharmacogenetics only. Never start, stop, or change medication doses without confirming results clinically with a doctor or pharmacist.",
            )
        )
        model.warfarinCombinedNote?.let { note ->
            rows.add(
                WidgetInspectorRow(
                    label = "Combined CYP2C9 + VKORC1 note",
                    value = "Warfarin sensitivity",
                    detail = sanitizeCopy(note),
                )
            )
        }
        for (gene in model.genes) {
            val dip = gene.diplotype?.let { sanitizeCopy(it) } ?: "uncalled"
            rows.add(
                WidgetInspectorRow(
                    label = "${sanitizeCopy(gene.gene)} · ${sanitizeCopy(gene.drugClass)}",
                    value = "$dip · ${sanitizeCopy(gene.phenotype)}",
                    detail = sanitizeCopy(gene.detail),
                )
            )
            for (variant in sortTraitsForInspector(gene.variants)) {
                rows.add(traitToInspectorRow(variant))
            }
        }
        return AllTimeSeriesData(
            title = "Pharmacogenomics Full Gene & SNP Table",
            unit = "",
            points = emptyList(),
            showAverageLine = false,
            detailRows = rows,
            emptyHint = "Your inherited medication enzyme markers are fixed for life. Every tested PGx gene and rsID is listed below.",
        )
    }

    fun buildDnaNutrigenomicsInspector(model: DnaPanelsEngine.NutrigenomicsPanelModel): AllTimeSeriesData {
        val rows = ArrayList<WidgetInspectorRow>()
        model.mthfr?.let { m ->
            rows.add(
                WidgetInspectorRow(
                    label = "MTHFR Folate Activation (rs1801133 + rs1801131)",
                    value = "${sanitizeCopy(m.label)} · ${m.c677tGenotype} / ${m.a1298cGenotype}",
                    detail = sanitizeCopy(m.summary),
                )
            )
        }
        model.hfe?.let { h ->
            val geno = listOfNotNull(
                h.c282yGenotype?.let { "rs1800562 $it" },
                h.h63dGenotype?.let { "rs1799945 $it" },
            ).joinToString(", ").ifBlank { "uncalled" }
            rows.add(
                WidgetInspectorRow(
                    label = "HFE Iron Absorption",
                    value = "${sanitizeCopy(h.label)} ($geno)",
                    detail = sanitizeCopy(h.summary),
                )
            )
        }
        listOfNotNull(model.methylationScore, model.vitaminDScore, model.caffeineScore).forEach { sc ->
            rows.add(scoreToInspectorRow(sc))
        }
        val traits = model.allPanelTraits.ifEmpty { model.subgroups.flatMap { it.traits } }
        for (trait in sortTraitsForInspector(traits)) {
            rows.add(traitToInspectorRow(trait))
        }
        return AllTimeSeriesData(
            title = "Nutrigenomics & Methylation Markers",
            unit = "",
            points = emptyList(),
            showAverageLine = false,
            detailRows = rows,
            emptyHint = "Your nutrient processing SNPs are static over time. Every tested folate, vitamin, iron, and caffeine marker is listed below.",
        )
    }

    fun buildDnaAthleticInspector(model: DnaPanelsEngine.AthleticPanelModel): AllTimeSeriesData {
        val rows = ArrayList<WidgetInspectorRow>()
        val posText = model.spectrumPosition?.let { "${(it * 100.0).roundToInt()}% toward endurance" } ?: "undetermined"
        rows.add(
            WidgetInspectorRow(
                label = "Power vs endurance spectrum",
                value = sanitizeCopy(model.spectrumLabel),
                detail = "$posText · Tendon watch markers: ${model.tendonWatchCount} (${model.matchedTraits}/${model.totalTraits} called)",
            )
        )
        model.enduranceScore?.let { rows.add(scoreToInspectorRow(it)) }
        val traits = model.allPanelTraits.ifEmpty { model.subgroups.flatMap { it.traits } }
        for (trait in sortTraitsForInspector(traits)) {
            rows.add(traitToInspectorRow(trait))
        }
        return AllTimeSeriesData(
            title = "Athletic & Recovery Genetics Markers",
            unit = "",
            points = emptyList(),
            showAverageLine = false,
            detailRows = rows,
            emptyHint = "Your muscle fiber, oxygen delivery, and tendon collagen SNPs are fixed for life and listed in full below.",
        )
    }

    fun buildDnaSleepInspector(model: DnaPanelsEngine.SleepPanelModel): AllTimeSeriesData {
        val rows = ArrayList<WidgetInspectorRow>()
        val posText = model.chronotypePosition?.let { "${(it * 100.0).roundToInt()}% morningness" } ?: "undetermined"
        rows.add(
            WidgetInspectorRow(
                label = "Circadian chronotype lean",
                value = sanitizeCopy(model.chronotypeLabel),
                detail = "$posText (${model.matchedTraits}/${model.totalTraits} sleep markers called)",
            )
        )
        model.chronotypeScore?.let { rows.add(scoreToInspectorRow(it)) }
        val traits = model.allPanelTraits.ifEmpty { model.subgroups.flatMap { it.traits } }
        for (trait in sortTraitsForInspector(traits)) {
            rows.add(traitToInspectorRow(trait))
        }
        return AllTimeSeriesData(
            title = "Sleep & Circadian Genetics Markers",
            unit = "",
            points = emptyList(),
            showAverageLine = false,
            detailRows = rows,
            emptyHint = "Your circadian clock, sleep depth, and caffeine sensitivity SNPs are listed in full below.",
        )
    }

    fun buildDnaCardioInspector(model: DnaPanelsEngine.CardioPanelModel): AllTimeSeriesData {
        val rows = ArrayList<WidgetInspectorRow>()
        model.apoe?.let { a ->
            rows.add(
                WidgetInspectorRow(
                    label = "APOE Cholesterol & Cognitive Pair",
                    value = "${sanitizeCopy(a.haplotype)} (rs429358 ${a.rs429358}, rs7412 ${a.rs7412})",
                    detail = sanitizeCopy(a.summary),
                )
            )
        }
        if (model.clottingWatchCount > 0) {
            rows.add(
                WidgetInspectorRow(
                    label = "Blood clotting factor notice",
                    value = "${model.clottingWatchCount} watch marker${if (model.clottingWatchCount == 1) "" else "s"}",
                    detail = "Confirm Factor V Leiden or Prothrombin results with clinical lab testing before surgery, estrogen therapy, or long flights.",
                )
            )
        }
        listOfNotNull(model.lipidsScore, model.t2dScore).forEach { rows.add(scoreToInspectorRow(it)) }
        val traits = model.allPanelTraits.ifEmpty { model.subgroups.flatMap { it.traits } }
        for (trait in sortTraitsForInspector(traits)) {
            rows.add(traitToInspectorRow(trait))
        }
        return AllTimeSeriesData(
            title = "Cardiometabolic & ApoE Markers",
            unit = "",
            points = emptyList(),
            showAverageLine = false,
            detailRows = rows,
            emptyHint = "Every tested APOE, cholesterol, Lp(a), blood pressure, clotting, and blood sugar SNP is listed below.",
        )
    }

    fun buildDnaNeuroInspector(model: DnaPanelsEngine.NeuroPanelModel): AllTimeSeriesData {
        val rows = ArrayList<WidgetInspectorRow>()
        model.comt?.let { c ->
            rows.add(
                WidgetInspectorRow(
                    label = "COMT Val158Met Dopamine Clearance (rs4680)",
                    value = "${sanitizeCopy(c.label)} · ${c.genotype}",
                    detail = sanitizeCopy(c.summary),
                )
            )
        }
        val traits = model.allPanelTraits.ifEmpty { model.subgroups.flatMap { it.traits } }
        for (trait in sortTraitsForInspector(traits)) {
            rows.add(traitToInspectorRow(trait))
        }
        return AllTimeSeriesData(
            title = "Neuro & Stress Response Markers",
            unit = "",
            points = emptyList(),
            showAverageLine = false,
            detailRows = rows,
            emptyHint = "Every tested neurotransmitter, stress clearance, memory plasticity, and cellular aging SNP is listed below.",
        )
    }

    fun buildDnaImmuneInspector(model: DnaPanelsEngine.ImmunePanelModel): AllTimeSeriesData {
        val rows = ArrayList<WidgetInspectorRow>()
        model.oxidativeScore?.let { rows.add(scoreToInspectorRow(it)) }
        val traits = model.allPanelTraits.ifEmpty { model.subgroups.flatMap { it.traits } }
        for (trait in sortTraitsForInspector(traits)) {
            rows.add(traitToInspectorRow(trait))
        }
        return AllTimeSeriesData(
            title = "Immune & Oxidative Defense Markers",
            unit = "",
            points = emptyList(),
            showAverageLine = false,
            detailRows = rows,
            emptyHint = "Every tested antioxidant enzyme, inflammation messenger, and HLA/gut immunity SNP is listed below.",
        )
    }

    fun buildDnaSensoryInspector(model: DnaPanelsEngine.SensoryTraitsPanelModel): AllTimeSeriesData {
        val rows = ArrayList<WidgetInspectorRow>()
        model.bitterTaste?.let { b ->
            rows.add(
                WidgetInspectorRow(
                    label = "TAS2R38 Bitter Taste Receptor",
                    value = "${sanitizeCopy(b.label)} (${b.tasterAlleles}/${b.maxAlleles} taster alleles)",
                    detail = sanitizeCopy("${b.genotypeDetail}. ${b.summary}"),
                )
            )
        }
        model.mc1r?.let { m ->
            rows.add(
                WidgetInspectorRow(
                    label = "MC1R Sun Sensitivity & Pigment",
                    value = "${sanitizeCopy(m.label)} (${m.rVariantCopies} R copies)",
                    detail = sanitizeCopy("${m.genotypeDetail}. ${m.summary}"),
                )
            )
        }
        val traits = model.allPanelTraits.ifEmpty { model.subgroups.flatMap { it.traits } }
        for (trait in sortTraitsForInspector(traits)) {
            rows.add(traitToInspectorRow(trait))
        }
        return AllTimeSeriesData(
            title = "Sensory & Physical Trait Markers",
            unit = "",
            points = emptyList(),
            showAverageLine = false,
            detailRows = rows,
            emptyHint = "Every tested taste, smell, eye and hair pigment, UV sensitivity, earwax, and reflex SNP is listed below.",
        )
    }

    fun buildDnaScoresInspector(model: DnaPanelsEngine.ScoresPanelModel): AllTimeSeriesData {
        val rows = ArrayList<WidgetInspectorRow>()
        rows.add(
            WidgetInspectorRow(
                label = "Evaluated score models",
                value = "${model.illustrativeScores.size} built in · ${model.pgsCatalogScores.size} EBI PGS",
                detail = "Average SNP coverage: ${model.avgCoveragePct?.let { "${it.roundToInt()}%" } ?: "n/a"}",
            )
        )
        for (sc in model.allScores) {
            rows.add(scoreToInspectorRow(sc))
            for (c in sc.contributors) {
                val rsidLabel = c.rsid.ifBlank { "locus" }
                val sign = if (c.contribution >= 0.0) "+" else ""
                rows.add(
                    WidgetInspectorRow(
                        label = "${sanitizeCopy(sc.name)} · ${sanitizeCopy(rsidLabel)}",
                        value = "${sanitizeCopy(c.effectAllele)} x${c.dosage} ($sign${String.format(Locale.US, "%.3f", c.contribution)})",
                        detail = "Allele weight ${String.format(Locale.US, "%.4f", c.weight)} in ${sanitizeCopy(sc.id)}",
                    )
                )
            }
        }
        return AllTimeSeriesData(
            title = "Composite & EBI PGS Score Breakdown",
            unit = "",
            points = emptyList(),
            showAverageLine = false,
            detailRows = rows,
            emptyHint = "Every evaluated multi SNP score and its individual contributing rsID weights are listed below.",
        )
    }

    fun buildDnaRingSynergyInspector(
        ctx: CardContext,
        dnaSuite: DnaPanelsEngine.DnaSuiteSnapshot?,
    ): AllTimeSeriesData {
        val synergy = computeDnaRingSynergy(dnaSuite, ctx.summary)
        val pts = buildDailySynergyHistoryPoints(ctx.summary, dnaSuite, synergy.tracks.associate { it.id to it.dnaPosition })

        val rows = ArrayList<WidgetInspectorRow>()
        rows.add(
            WidgetInspectorRow(
                label = "Nature vs nurture alignment",
                value = synergy.concordancePct?.let { "${it.roundToInt()}% concordance (${synergy.headline})" } ?: synergy.headline,
                detail = "${synergy.dnaReadyTrackCount}/5 genetic tracks called · ${synergy.matchedTrackCount}/5 tracks paired with ring baselines",
            )
        )
        for (track in synergy.tracks) {
            val dnaPct = track.dnaPosition?.let { "${(it * 100.0).roundToInt()}%" } ?: "uncalled"
            val ringPct = track.ringPosition?.let { "${(it * 100.0).roundToInt()}%" } ?: "waiting"
            rows.add(
                WidgetInspectorRow(
                    label = "${sanitizeCopy(track.title)} (${sanitizeCopy(track.leftPole)} to ${sanitizeCopy(track.rightPole)})",
                    value = "${sanitizeCopy(track.alignment.label)} · DNA $dnaPct vs Ring $ringPct",
                    detail = sanitizeCopy("DNA: ${track.dnaValueLabel}. Ring: ${track.ringValueLabel}. ${track.insight}"),
                )
            )
        }
        if (dnaSuite != null) {
            val keyTraits = buildList {
                addAll(dnaSuite.sleep.allPanelTraits.ifEmpty { dnaSuite.sleep.subgroups.flatMap { it.traits } })
                addAll(dnaSuite.athletic.allPanelTraits.ifEmpty { dnaSuite.athletic.subgroups.flatMap { it.traits } })
                addAll(dnaSuite.neuro.allPanelTraits.ifEmpty { dnaSuite.neuro.subgroups.flatMap { it.traits } })
                addAll(dnaSuite.cardio.allPanelTraits.ifEmpty { dnaSuite.cardio.subgroups.flatMap { it.traits } })
            }.distinctBy { "${it.id}:${it.rsid}" }
            for (trait in sortTraitsForInspector(keyTraits)) {
                rows.add(traitToInspectorRow(trait))
            }
        }

        return AllTimeSeriesData(
            title = "DNA vs Ring Daily Alignment",
            unit = "%",
            points = pts,
            higherIsBetter = true,
            showAverageLine = true,
            detailRows = rows,
            emptyHint = "Wear and sync your ring across multiple days and load your DNA report to trace daily alignment.",
        )
    }

    // ── Shared Private Helpers ────────────────────────────────────────────────────────────────

    internal fun sanitizeCopy(raw: String): String {
        if (raw.isEmpty()) return raw
        val emDash = '\u2014'
        val enDash = '\u2013'
        var s = raw
            .replace(" $emDash ", ", ")
            .replace(" $enDash ", " to ")
            .replace(emDash, ',')
            .replace(enDash, '-')
            .replace(Regex("\\s+-{2,}\\s+"), ", ")
            .replace(Regex("-{2,}"), "-")
        return s.replace(" ,", ",").replace(Regex("\\s+"), " ").trim()
    }

    private fun traitToInspectorRow(trait: DnaTraitResult): WidgetInspectorRow {
        val matched = DnaPanelsEngine.isMatched(trait)
        val mag = DnaRepository.normalizeMagnitude(trait.interp?.magnitude)
        val rawGeno = trait.genotype?.trim().orEmpty()
        val isDashOnly = rawGeno.isNotEmpty() && rawGeno.all { it == '-' }
        val cleanGeno = when {
            !trait.found -> "Not on chip"
            trait.noCall || rawGeno.isEmpty() || isDashOnly -> "No call"
            else -> sanitizeCopy(rawGeno)
        }
        val titleBase = sanitizeCopy(trait.name.ifBlank { trait.id.ifBlank { "Marker" } })
        val rsidPart = trait.rsid.trim().takeIf { it.isNotEmpty() }?.let { " · ${sanitizeCopy(it)}" }.orEmpty()
        val catPart = trait.category.trim().takeIf { it.isNotEmpty() }
            ?.let { " (${DnaPanelsEngine.displayCategoryName(it)})" }
            .orEmpty()

        val valueStr = if (matched) {
            val statusWord = when (mag) {
                "good" -> "favorable"
                "watch" -> "watch"
                else -> "typical"
            }
            "$cleanGeno · $statusWord"
        } else {
            cleanGeno
        }

        val interpLabel = trait.interp?.label?.trim()?.takeIf { it.isNotEmpty() }
        val interpNote = trait.interp?.note?.trim()?.takeIf { it.isNotEmpty() }
        val baseNote = trait.note?.trim()?.takeIf { it.isNotEmpty() && it != interpNote }
        val locus = if (!trait.chrom.isNullOrBlank() && trait.pos != null) {
            "chr${trait.chrom}:${trait.pos}"
        } else {
            null
        }
        val detailStr = buildList {
            if (matched) {
                interpLabel?.let { add(sanitizeCopy(it)) }
                interpNote?.let { add(sanitizeCopy(it)) }
                baseNote?.let { add(sanitizeCopy(it)) }
            } else {
                add(if (trait.noCall) "Spot present on chip without a readable two letter call." else "Spot not included on this genotyping file.")
                baseNote?.let { add(sanitizeCopy(it)) }
            }
            locus?.let { add("Locus $it") }
        }.joinToString(". ").replace("..", ".")

        return WidgetInspectorRow(
            label = "$titleBase$rsidPart$catPart",
            value = valueStr,
            detail = detailStr.ifBlank { null },
        )
    }

    private fun scoreToInspectorRow(sc: DnaPanelsEngine.ScoreGaugeItem): WidgetInspectorRow {
        val covPct = (sc.coverageFraction * 100.0).roundToInt()
        val valText = DnaPanelsEngine.formatScoreValue(sc.value)
        val bandPart = sc.bandLabel?.let { " · ${sanitizeCopy(it)}" }.orEmpty()
        val kindTag = if (sc.isIllustrative) "Built in composite" else "EBI PGS Catalog"
        val notePart = sc.note?.takeIf { it.isNotBlank() }?.let { " ${sanitizeCopy(it)}" }.orEmpty()
        return WidgetInspectorRow(
            label = "${sanitizeCopy(sc.name)} (${sanitizeCopy(sc.id)})",
            value = "Score $valText$bandPart · ${sc.matched}/${sc.total} SNPs ($covPct%)",
            detail = "$kindTag.${if (sc.ambiguous > 0 || sc.mismatched > 0) " Excluded ${sc.ambiguous} ambiguous and ${sc.mismatched} mismatched sites." else ""}$notePart",
        )
    }

    private fun sortTraitsForInspector(traits: List<DnaTraitResult>): List<DnaTraitResult> =
        traits.sortedWith(
            compareBy<DnaTraitResult>(
                { if (DnaPanelsEngine.isMatched(it)) 0 else 1 },
                {
                    when (DnaRepository.normalizeMagnitude(it.interp?.magnitude)) {
                        "watch" -> 0
                        "good" -> 1
                        else -> 2
                    }
                },
                { it.category.lowercase(Locale.US) },
                { it.name.lowercase(Locale.US) },
                { it.rsid.lowercase(Locale.US) },
            )
        )

    private fun buildDailySynergyHistoryPoints(
        summary: Summary,
        dnaSuite: DnaPanelsEngine.DnaSuiteSnapshot?,
        dnaTargets: Map<String, Double?>,
    ): List<AllTimePoint> {
        val nights = primaryNightsByWakeDay(summary)
        val activity = activityByLocalDay(summary)
        val unionDays = (nights.keys + activity.keys).toSortedSet()
        if (unionDays.isEmpty()) return emptyList()

        val age = summary.profile?.age?.takeIf { it.isFinite() && it in 18.0..95.0 } ?: 35.0
        val expectedHrvNorm = (65.0 * exp(-0.015 * (age - 25.0))).coerceIn(25.0, 75.0)
        val pts = ArrayList<AllTimePoint>(unionDays.size)

        for (day in unionDays) {
            val n = nights[day]
            val a = activity[day]
            val scores = ArrayList<Double>(4)
            val notes = ArrayList<String>(3)

            // 1. Chronotype daily midpoint
            val startH = n?.start?.let(::parseClockHour)?.let(::shiftBedtimeHour)
            val endRaw = n?.end?.let(::parseClockHour)
            if (startH != null && endRaw != null) {
                var e = endRaw
                while (e <= startH) e += 24.0
                if (e - startH in 2.5..15.0) {
                    val mid = (startH + e) / 2.0
                    val ringPos = linearScale(mid, 30.0, 25.5)
                    val target = dnaTargets["chronotype"]
                    if (target != null) scores.add(1.0 - abs(target - ringPos))
                    notes.add("mid ${formatClockHour(wrapClockHour(mid))}")
                }
            }

            // 2. Sleep need
            val dur = n?.inBedH?.takeIf { it.isFinite() && it in 2.0..15.0 }
            if (dur != null) {
                val durPos = linearScale(dur, 5.5, 9.0)
                val target = dnaTargets["sleep_need"]
                if (target != null) scores.add(1.0 - abs(target - durPos))
                notes.add(String.format(Locale.US, "%.1fh", dur))
            }

            // 3. Stress & HRV
            val hrv = n?.hrvMs?.takeIf { it.isFinite() && it in 5.0..300.0 }
            if (hrv != null) {
                val hrvPos = linearScale(ln(hrv / expectedHrvNorm), -0.80, 0.80)
                val target = dnaTargets["stress_hrv"]
                if (target != null) scores.add(1.0 - abs(target - hrvPos))
                notes.add("${hrv.roundToInt()} ms HRV")
            }

            // 4. Aerobic / steps + RHR
            val steps = a?.steps?.takeIf { it.isFinite() && it > 0.0 }
            val rhr = n?.rhr?.takeIf { it.isFinite() && it in 30.0..110.0 }
            if (steps != null || rhr != null) {
                val aeroPos = when {
                    steps != null && rhr != null -> 0.5 * linearScale(steps, 3000.0, 12000.0) + 0.5 * linearScale(rhr, 72.0, 44.0)
                    steps != null -> linearScale(steps, 3000.0, 12000.0)
                    else -> linearScale(rhr!!, 72.0, 44.0)
                }
                val target = dnaTargets["aerobic_potential"]
                if (target != null) scores.add(1.0 - abs(target - aeroPos))
                if (steps != null && notes.size < 3) notes.add("${steps.roundToInt()} steps")
            }

            if (scores.isNotEmpty()) {
                val pct = (scores.average() * 100.0).coerceIn(0.0, 100.0)
                pts.add(AllTimePoint(day = day.toString(), value = pct, label = notes.joinToString(" · ")))
            } else if (dnaSuite == null && (hrv != null || steps != null || dur != null)) {
                // Graceful ring-only baseline trace before DNA report is cached
                val fallbackPct = when {
                    hrv != null -> linearScale(ln(hrv / expectedHrvNorm), -0.80, 0.80) * 100.0
                    dur != null -> linearScale(dur, 5.5, 9.0) * 100.0
                    steps != null -> linearScale(steps, 3000.0, 12000.0) * 100.0
                    else -> continue
                }
                pts.add(AllTimePoint(day = day.toString(), value = fallbackPct, label = notes.joinToString(" · ")))
            }
        }
        return pts
    }

    private fun linearScale(v: Double, start: Double, end: Double): Double {
        val span = end - start
        if (abs(span) <= 1e-9 || !v.isFinite()) return 0.5
        return ((v - start) / span).coerceIn(0.04, 0.96)
    }

    private fun primaryNightsByWakeDay(summary: Summary): TreeMap<LocalDate, NightRow> {
        val out = TreeMap<LocalDate, NightRow>()
        for (n in summary.nights) {
            val wakeStr = summary.wakeYmd(n) ?: n.ymd ?: continue
            val wakeDate = parseStoredLocalDay(wakeStr) ?: continue
            val prev = out[wakeDate]
            val curDur = n.inBedH?.takeIf { it.isFinite() && it >= 0.0 } ?: -1.0
            val prevDur = prev?.inBedH?.takeIf { it.isFinite() && it >= 0.0 } ?: -1.0
            if (prev == null || curDur > prevDur) out[wakeDate] = n
        }
        return out
    }

    private fun activityByLocalDay(summary: Summary): TreeMap<LocalDate, DailyStat> {
        val out = TreeMap<LocalDate, DailyStat>()
        for ((k, v) in summary.activityDaily) {
            val d = parseStoredLocalDay(k) ?: continue
            out[d] = v
        }
        return out
    }

    private fun isPos(v: Double?): Boolean = v != null && v.isFinite() && v > 0.0
    private fun isNonNeg(v: Double?): Boolean = v != null && v.isFinite() && v >= 0.0

    private fun validNightTempF(night: NightRow): Double? =
        night.skinTemp?.takeIf { it.isFinite() && it in 20.0..43.0 }?.let(Units::cToF)

    private fun fmtSignedNum(v: Double?, decimals: Int = 2): String {
        if (v == null || !v.isFinite()) return "n/a"
        val clean = if (abs(v) < 1e-12) 0.0 else v
        val sign = if (clean >= 0.0) "+" else "-"
        return "$sign${String.format(Locale.US, "%.${decimals}f", abs(clean))}"
    }

    private fun fmtProb(p: Double?): String {
        if (p == null || !p.isFinite()) return "n/a"
        return when {
            p < 0.001 -> "<0.001"
            p < 0.01 -> String.format(Locale.US, "%.3f", p)
            else -> String.format(Locale.US, "%.2f", p)
        }
    }

    private fun fmtCi(ci: md.thomas.openoura.cards.links.ConfidenceInterval?, decimals: Int = 2): String {
        if (ci == null) return "n/a"
        return "[${fmtSignedNum(ci.low, decimals)} to ${fmtSignedNum(ci.high, decimals)}]"
    }

    private fun unitForCandidate(id: String?): String = when (id) {
        "steps_next_rhr", "cal_morning_rhr", "temp_same_rhr" -> "bpm"
        "cal_next_sleep", "bedtime_same_sleep" -> "h"
        "sleep_day_steps", "hrv_day_steps" -> "steps"
        else -> "ms"
    }

    private fun buildPairedDailySeriesForCandidate(
        id: String?,
        nights: TreeMap<LocalDate, NightRow>,
        activity: TreeMap<LocalDate, DailyStat>,
    ): List<AllTimePoint> {
        val pts = ArrayList<AllTimePoint>()
        when (id) {
            "steps_next_rhr" -> {
                for ((d, st) in activity) {
                    val steps = st.steps?.takeIf(::isNonNeg) ?: continue
                    val nextWake = d.plusDays(1)
                    val rhr = nights[nextWake]?.rhr?.takeIf(::isPos) ?: continue
                    pts.add(AllTimePoint(nextWake.toString(), rhr, "${steps.roundToInt()} steps"))
                }
            }
            "cal_morning_rhr" -> {
                for ((d, st) in activity) {
                    val cal = st.activeKcal?.takeIf(::isNonNeg) ?: continue
                    val rhr = nights[d]?.rhr?.takeIf(::isPos) ?: continue
                    pts.add(AllTimePoint(d.toString(), rhr, "${cal.roundToInt()} cal"))
                }
            }
            "cal_next_sleep" -> {
                for ((d, st) in activity) {
                    val cal = st.activeKcal?.takeIf(::isNonNeg) ?: continue
                    val nextWake = d.plusDays(1)
                    val slp = nights[nextWake]?.inBedH?.takeIf(::isPos) ?: continue
                    pts.add(AllTimePoint(nextWake.toString(), slp, "${cal.roundToInt()} cal"))
                }
            }
            "temp_same_rhr" -> {
                for ((d, n) in nights) {
                    val tf = validNightTempF(n) ?: continue
                    val rhr = n.rhr?.takeIf(::isPos) ?: continue
                    pts.add(AllTimePoint(d.toString(), rhr, String.format(Locale.US, "%.1f°F", tf)))
                }
            }
            "bedtime_same_sleep" -> {
                for ((d, n) in nights) {
                    val bed = parseClockHour(n.start)?.let(::shiftBedtimeHour) ?: continue
                    val slp = n.inBedH?.takeIf(::isPos) ?: continue
                    pts.add(AllTimePoint(d.toString(), slp, "Bed ${formatClockHour(wrapClockHour(bed))}"))
                }
            }
            "sleep_day_steps", "hrv_day_steps" -> {
                for ((d, st) in activity) {
                    val steps = st.steps?.takeIf(::isNonNeg) ?: continue
                    val n = nights[d] ?: continue
                    val xNote = if (id == "sleep_day_steps") {
                        n.inBedH?.takeIf(::isPos)?.let { String.format(Locale.US, "%.1fh sleep", it) }
                    } else {
                        n.hrvMs?.takeIf(::isPos)?.let { "HRV ${it.roundToInt()} ms" }
                    } ?: continue
                    pts.add(AllTimePoint(d.toString(), steps, xNote))
                }
            }
            else -> {
                // Default to nightly HRV with paired context
                for ((d, n) in nights) {
                    val hrv = n.hrvMs?.takeIf(::isPos) ?: continue
                    val prevSteps = activity[d.minusDays(1)]?.steps?.takeIf(::isNonNeg)
                    val slp = n.inBedH?.takeIf(::isPos)
                    val note = listOfNotNull(
                        prevSteps?.let { "${it.roundToInt()} prior steps" },
                        slp?.let { String.format(Locale.US, "%.1fh sleep", it) },
                    ).joinToString(" · ")
                    pts.add(AllTimePoint(d.toString(), hrv, note.ifBlank { null }))
                }
            }
        }
        return pts
    }

    private fun buildExperimentRows(res: md.thomas.openoura.cards.links.Nof1ExperimentResult): List<WidgetInspectorRow> {
        val rows = ArrayList<WidgetInspectorRow>()
        rows.add(
            WidgetInspectorRow(
                label = "Personal split groups",
                value = "${res.groupALabel} (n=${res.nGroupA}) vs ${res.groupBLabel} (n=${res.nGroupB})",
                detail = sanitizeCopy("Split rule: ${res.splitThresholdLabel ?: "waiting for data"} (${res.totalPairs} paired days)"),
            )
        )
        for (out in res.outcomes) {
            val eff = out.effect
            rows.add(
                WidgetInspectorRow(
                    label = sanitizeCopy(out.metricLabel),
                    value = "${fmtSignedNum(eff.meanDiff, out.decimals)} ${out.unit} (Hedges' g ${fmtSignedNum(eff.hedgesG, 2)})",
                    detail = "${eff.groupALabel} avg ${String.format(Locale.US, "%.${out.decimals}f", eff.meanA)} vs ${eff.groupBLabel} avg ${String.format(Locale.US, "%.${out.decimals}f", eff.meanB)} ${out.unit} · 95% bootstrap ${fmtCi(eff.meanDiffCi95, out.decimals)}",
                )
            )
        }
        return rows
    }

    private fun buildLiveCouplingAllTimePoints(
        ctx: CardContext,
        res: md.thomas.openoura.cards.links.LiveCouplingResult,
        zone: ZoneId,
    ): List<AllTimePoint> {
        val fallbackDay = resolveFallbackIsoDay(ctx, zone)
        return res.points.mapNotNull { pt ->
            if (!pt.x.isFinite() || !pt.y.isFinite()) return@mapNotNull null
            val (isoDay, subLabel) = when {
                pt.label.startsWith("b") -> {
                    val bucketIdx = pt.label.removePrefix("b").toLongOrNull()
                    val unix = bucketIdx?.times(300L)
                    if (unix != null && isValidEpochSec(unix)) {
                        val zdt = safeInstantOfEpochSecond(unix).atZone(zone)
                        zdt.toLocalDate().toString() to "${zdt.format(HM_FMT)} · ${String.format(Locale.US, "%.1f", pt.x)} ${res.xUnit}"
                    } else {
                        fallbackDay to "${String.format(Locale.US, "%.1f", pt.x)} ${res.xUnit}"
                    }
                }
                pt.label.length >= 10 && parseStoredLocalDay(pt.label.take(10)) != null -> {
                    pt.label.take(10) to "${pt.label.drop(11).trim()} · ${String.format(Locale.US, "%.1f", pt.x)} ${res.xUnit}".trim()
                }
                else -> fallbackDay to "${String.format(Locale.US, "%.1f", pt.x)} ${res.xUnit}"
            }
            AllTimePoint(day = isoDay, value = pt.y, label = sanitizeCopy(subLabel))
        }
    }

    private fun computeAllChargeSessionsForInspector(
        samples: List<md.thomas.openoura.aggregations.BatterySample>,
    ): List<Triple<Long, Int, String>> {
        val sorted = samples
            .filter { it.pct in 0..100 && isValidEpochSec(it.unixSec) }
            .sortedBy { it.unixSec }
        val valid = ArrayList<md.thomas.openoura.aggregations.BatterySample>(sorted.size)
        for (s in sorted) {
            if (valid.isNotEmpty() && valid.last().unixSec == s.unixSec) {
                valid[valid.lastIndex] = s
            } else {
                valid.add(s)
            }
        }
        if (valid.size < 2) return emptyList()
        val out = ArrayList<Triple<Long, Int, String>>()
        var i = 1
        while (i < valid.size) {
            val prev = valid[i - 1]
            val curr = valid[i]
            if (curr.pct > prev.pct) {
                val startIdx = i - 1
                val firstGap = curr.unixSec - prev.unixSec
                if (firstGap > 4L * 3600L) {
                    val gain = curr.pct - prev.pct
                    if (gain >= 3) {
                        out.add(Triple(curr.unixSec, gain, "${prev.pct}% to ${curr.pct}%"))
                    }
                    i += 1
                    continue
                }
                var lastRiseIdx = i
                var scan = i + 1
                while (scan < valid.size) {
                    val gap = valid[scan].unixSec - valid[scan - 1].unixSec
                    if (gap > 4L * 3600L || valid[scan].pct < valid[scan - 1].pct) break
                    if (valid[scan].pct > valid[scan - 1].pct) lastRiseIdx = scan
                    scan += 1
                }
                val s0 = valid[startIdx]
                val s1 = valid[lastRiseIdx]
                val gain = s1.pct - s0.pct
                if (gain >= 3) {
                    val durSec = (s1.unixSec - s0.unixSec).coerceAtLeast(0L)
                    val durPart = if (durSec in 1L..(3L * 3600L)) " in ${(durSec / 60L)}m" else ""
                    out.add(Triple(s1.unixSec, gain, "${s0.pct}% to ${s1.pct}%$durPart"))
                }
                i = max(scan, lastRiseIdx + 1)
            } else {
                i += 1
            }
        }
        return out
    }

    private fun computeDailyWearHoursForInspector(ctx: CardContext, zone: ZoneId): TreeMap<LocalDate, Double> {
        data class RawTr(val unixSec: Long, val ds: Long, val tag: Int, val code: Int?, val text: String)
        val raw = ArrayList<RawTr>()
        var latestEventUnix: Long? = null
        for (ev in ctx.events) {
            val u = ctx.unixOf(ev)?.takeIf(::isValidEpochSec)
            if (u != null && (latestEventUnix == null || u > latestEventUnix)) latestEventUnix = u
            if ((ev.tag == TAG_WEAR_EVENT || ev.tag == TAG_STATE_CHANGE) && u != null) {
                raw.add(RawTr(u, ev.ds, ev.tag, ev.long("state")?.toInt(), ev.string("text")?.trim().orEmpty()))
            }
        }
        raw.sortWith(compareBy<RawTr> { it.unixSec }.thenBy { it.ds })
        if (raw.isEmpty()) return TreeMap()

        var phase: WearPhase? = null
        val timed = raw.map { r ->
            val p = classifyWearTransition(r.tag, r.code, r.text, phase)
            phase = p
            r.unixSec to p
        }

        val endBound = listOfNotNull(
            latestEventUnix,
            ctx.nowUnix.takeIf(::isValidEpochSec),
            timed.last().first,
        ).minOf { max(it, timed.last().first) }

        val wornSecByDay = TreeMap<LocalDate, Long>()
        for (idx in timed.indices) {
            val (sUnix, segPhase) = timed[idx]
            val eUnix = if (idx + 1 < timed.size) timed[idx + 1].first else min(endBound, sUnix + 24L * 3600L)
            if (eUnix <= sUnix) continue
            var cursor = sUnix
            while (cursor < eUnix) {
                val day = safeInstantOfEpochSecond(cursor).atZone(zone).toLocalDate()
                val nextMidnight = day.plusDays(1).atStartOfDay(zone).toEpochSecond()
                val chunkEnd = min(eUnix, nextMidnight)
                if (chunkEnd > cursor) {
                    if (segPhase == WearPhase.WORN) {
                        wornSecByDay[day] = (wornSecByDay[day] ?: 0L) + (chunkEnd - cursor)
                    } else if (!wornSecByDay.containsKey(day)) {
                        wornSecByDay[day] = 0L
                    }
                }
                cursor = max(cursor + 1L, chunkEnd)
            }
        }
        val out = TreeMap<LocalDate, Double>()
        for ((d, sec) in wornSecByDay) {
            out[d] = (sec.toDouble() / 3600.0).coerceIn(0.0, 24.0)
        }
        return out
    }

    private fun resolveFallbackIsoDay(ctx: CardContext, zone: ZoneId): String {
        ctx.summary.days.firstOrNull()?.takeIf { parseStoredLocalDay(it) != null }?.let { return it }
        ctx.summary.nights.lastOrNull()?.let { ctx.summary.wakeYmd(it) ?: it.ymd }
            ?.takeIf { parseStoredLocalDay(it) != null }
            ?.let { return it }
        val validNow = ctx.nowUnix.takeIf(::isValidEpochSec)
        if (validNow != null) {
            return safeInstantOfEpochSecond(validNow).atZone(zone).toLocalDate().toString()
        }
        return "2026-01-01"
    }
}
