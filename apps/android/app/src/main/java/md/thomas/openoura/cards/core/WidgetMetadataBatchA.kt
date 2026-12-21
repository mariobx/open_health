package md.thomas.openoura.cards.core

import md.thomas.openoura.aggregations.buildHourlyHrShowcase
import md.thomas.openoura.aggregations.buildPhysiologyAndCorrelations
import md.thomas.openoura.aggregations.computeAcwr
import md.thomas.openoura.aggregations.computeCardiologyHrv
import md.thomas.openoura.aggregations.computeLnRmssdCorridor
import md.thomas.openoura.aggregations.decodeHourlyHr
import md.thomas.openoura.aggregations.formatClockHour
import md.thomas.openoura.cards.heart.computeAerobicEfficiency
import md.thomas.openoura.cards.heart.computeDfaAlpha1
import md.thomas.openoura.cards.heart.computeHrDistribution
import md.thomas.openoura.cards.heart.computeHrZones
import md.thomas.openoura.cards.heart.computeLiveHeartRate
import md.thomas.openoura.cards.heart.computeLombScargleHrv
import md.thomas.openoura.cards.heart.computeNocturnalHrCurve
import md.thomas.openoura.cards.heart.computeNocturnalHrDip
import md.thomas.openoura.cards.heart.computeNocturnalHrvCurve
import md.thomas.openoura.cards.heart.computePrsaCapacity
import md.thomas.openoura.cards.heart.computeRestingHrHistory
import md.thomas.openoura.cards.heart.computeTimeDomainHrv
import md.thomas.openoura.cards.heart.computeVascularAgeSummary
import md.thomas.openoura.cards.heart.computeVo2MaxFitness
import md.thomas.openoura.cards.heart.extractBeatSeries
import md.thomas.openoura.cards.heart.extractQualityHrSamples
import md.thomas.openoura.cards.recovery.classifyAutonomicQuadrant
import md.thomas.openoura.cards.recovery.computeBanisterPmc
import md.thomas.openoura.cards.recovery.computeBiometricRadar
import md.thomas.openoura.cards.recovery.computeDaytimeRestorativeRibbon
import md.thomas.openoura.cards.recovery.computeFosterMonotony
import md.thomas.openoura.cards.recovery.computeFosterMonotonySeries
import md.thomas.openoura.cards.recovery.computeHrvStability
import md.thomas.openoura.cards.recovery.computeOpenReadiness
import md.thomas.openoura.cards.recovery.computeOpenReadinessSeries
import md.thomas.openoura.cards.recovery.computeReboundSpeed
import md.thomas.openoura.cards.recovery.computeRecoveryStreaks
import md.thomas.openoura.cards.recovery.computeRhrDeviation
import md.thomas.openoura.cards.recovery.computeStrainRecoveryBalance
import md.thomas.openoura.cards.recovery.computeTrainingQuadrantTrail
import md.thomas.openoura.cards.sleep.StageNode
import md.thomas.openoura.cards.sleep.computeBedWakeWindow
import md.thomas.openoura.cards.sleep.computeCyclesAndRemLatency
import md.thomas.openoura.cards.sleep.computeDaytimeNaps
import md.thomas.openoura.cards.sleep.computeDurationSpread
import md.thomas.openoura.cards.sleep.computeLatencyAndWaso
import md.thomas.openoura.cards.sleep.computeOvernightRestlessness
import md.thomas.openoura.cards.sleep.computeScheduleConsistency
import md.thomas.openoura.cards.sleep.computeSleepArchitecture
import md.thomas.openoura.cards.sleep.computeSleepArchitectureStream
import md.thomas.openoura.cards.sleep.computeSleepDebtCard
import md.thomas.openoura.cards.sleep.computeSleepDurationNeed
import md.thomas.openoura.cards.sleep.computeSleepEfficiency
import md.thomas.openoura.cards.sleep.computeSleepFragmentation
import md.thomas.openoura.cards.sleep.computeSleepRegularityCard
import md.thomas.openoura.cards.sleep.computeSleepStageTransitions
import md.thomas.openoura.cards.sleep.computeUltradianBalance
import md.thomas.openoura.data.NightRow
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import md.thomas.openoura.trends.exactMedian
import md.thomas.openoura.trends.parseStoredLocalDay
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Plain-English beginner guides, honest provenance ratings, and full-history inspector series
 * for the 51 Batch A Dashboard widgets:
 * - Overview (5)
 * - Heart (16)
 * - Sleep (16)
 * - Recovery (14)
 */
object WidgetMetadataBatchA {

    private val entries: List<WidgetPlainMetadata> = listOf(
        // =========================================================================
        // OVERVIEW (5)
        // =========================================================================
        WidgetPlainMetadata(
            widgetId = "overview:today",
            plainSubtitle = "Last night's sleep paired with today's steps and movement.",
            whatItMeans = "Think of each day as one charge and spend cycle: how long you recharged in bed last night and how much you moved once you woke up. Pairing sleep with the waking day after it shows right away whether a sluggish afternoon started with a short night or a busy morning.",
            whatMovesIt = "Going to bed on time and walking steadily through the day lift both halves. Late nights, travel, and all day desk marathons pull them down.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Steps and time in bed come from ring sensors, while sleep stages and active calories use on device models.",
            formulaSummary = "Pairs the longest sleep ending on each wake date with that calendar day's steps, active calories, movement curve, and detected workouts.",
            summaryPaths = listOf(
                "$.nights[*].in_bed_h",
                "$.nights[*].stages",
                "$.activity_daily[*].steps",
                "$.activity_daily[*].active_kcal",
                "$.activity_profile[*]",
            ),
            citationKeys = listOf("Watson 2015", "Tudor-Locke 2011"),
        ),
        WidgetPlainMetadata(
            widgetId = "overview:vitals",
            plainSubtitle = "Four overnight body signals checked side by side every morning.",
            whatItMeans = "Your four core dashboard gauges while your body is parked overnight: heartbeat variation (HRV), lowest resting pulse, finger skin temperature, and blood oxygen. Because you are still and asleep, these readings avoid daytime noise from coffee, meetings, or walking upstairs.",
            whatMovesIt = "Consistent sleep, good hydration, and easy recovery days keep all four gauges calm. Alcohol, late dinners, hard workouts, high altitude, or catching a cold will usually tip two or three of them at once.",
            trustLevel = DataTrustLevel.SENSOR,
            trustNote = "Pulse, beat intervals, finger temperature, and red infrared oxygen ratios are measured directly on your finger while you sleep.",
            formulaSummary = "Extracts one primary sleep value per wake date for RMSSD (ms), minimum resting heart rate (bpm), mean finger skin temperature (°F), and mean SpO2 (%), with live daytime pulse fallback before your first night.",
            summaryPaths = listOf(
                "$.nights[*].hrv_ms",
                "$.nights[*].rhr",
                "$.nights[*].skin_temp",
                "$.nights[*].spo2_mean",
                "$.vitals",
            ),
            citationKeys = listOf("Task Force 1996", "Ostchega 2011", "Maijala 2019", "Gries & Brooks 1996"),
        ),
        WidgetPlainMetadata(
            widgetId = "overview:digest",
            plainSubtitle = "A short plain text recap of your latest sleep, recovery, and movement.",
            whatItMeans = "Reads your latest ring numbers and turns them into a quick morning briefing you can scan in five seconds. Instead of checking ten charts before breakfast, you see what stood out last night and how yesterday's activity landed.",
            whatMovesIt = "Big swings in sleep length, resting pulse, HRV, skin temperature, or daily step totals change what the daily recap calls out.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Generated locally by the summary builder from your latest wake day's sleep duration, overnight vitals, sleep debt, and daily movement.",
            summaryPaths = listOf("$.digest", "$.nights[0]", "$.activity_daily"),
            citationKeys = emptyList(),
        ),
        WidgetPlainMetadata(
            widgetId = "overview:cardio_summary",
            plainSubtitle = "Longer term estimates of artery flexibility and aerobic engine size.",
            whatItMeans = "Looks at two slow moving markers of heart health: how flexible your blood vessels appear compared with your actual age, and how big your aerobic engine is (VO2max). Think of artery flexibility like rubber garden hose softness and VO2max like the size of your car's engine.",
            whatMovesIt = "Months of regular brisk walking, running, cycling, and steady sleep gradually move these numbers in a healthier direction, while long sedentary stretches let them drift back.",
            trustLevel = DataTrustLevel.ESTIMATE,
            trustNote = "VO2max is estimated from your profile (age, sex, height, weight) and resting heart rate rather than a lab breath mask test, and vascular age comes from optical finger pulse timing rather than a clinical artery cuff.",
            formulaSummary = "Reads estimated vascular age (years), pulse wave velocity (m/s), and non exercise VO2max estimate (mL/kg/min) from your local summary.",
            summaryPaths = listOf(
                "$.cardio.vascular_age",
                "$.cardio.chronological_age",
                "$.cardio.pwv_ms",
                "$.fitness.vo2max",
            ),
            citationKeys = listOf("Arterial Stiffness Collab 2010", "Kaminsky 2015"),
        ),
        WidgetPlainMetadata(
            widgetId = "overview:device_summary",
            plainSubtitle = "Your ring's battery level, firmware version, last sync time, and stored history.",
            whatItMeans = "A quick hardware checkup for the ring on your finger. It confirms when data last arrived on your phone, how much battery charge is left, and how many days and nights are saved in your local database.",
            whatMovesIt = "Syncing the app updates the timestamp and history counts, while wearing the ring slowly drains battery until you drop it back on the charger.",
            trustLevel = DataTrustLevel.SENSOR,
            formulaSummary = "Reads ring serial, firmware string, latest battery percentage, last sync date and clock time, total days of data, and stored night count.",
            summaryPaths = listOf(
                "$.device.serial",
                "$.device.firmware",
                "$.device.battery_pct",
                "$.device.synced",
                "$.device.days_of_data",
                "$.device.nights",
            ),
            citationKeys = emptyList(),
        ),

        // =========================================================================
        // HEART (16)
        // =========================================================================
        WidgetPlainMetadata(
            widgetId = "heart:live_hr",
            plainSubtitle = "Your newest pulse reading, a recent beat strip, and total heartbeats logged today.",
            whatItMeans = "Shows how fast your heart was beating on the most recent clean reading from your finger, plus the trail of readings leading up to it. It is like glancing at your car's RPM gauge right now to see whether your engine is idling quietly or revving.",
            whatMovesIt = "Standing up, walking, caffeine, heat, and stress push your live pulse up within seconds. Sitting quietly and breathing slowly bring it right back down.",
            trustLevel = DataTrustLevel.SENSOR,
            formulaSummary = "Selects the newest quality gated pulse reading in 30 to 240 bpm, plots up to 32 recent clean readings, and counts beats logged on today's local date.",
            summaryPaths = listOf(
                "$.vitals.hr",
                "$.events[tag=128].hr_bpm",
                "$.hourly_hr.latest",
            ),
            citationKeys = emptyList(),
        ),
        WidgetPlainMetadata(
            widgetId = "heart:hourly_hr",
            plainSubtitle = "How your heart rate rose and fell across each hour of the last day.",
            whatItMeans = "Packs thousands of pulse readings into one clean bar per clock hour so you can spot your quietest sleep hours, your morning commute, and any afternoon workouts. The solid dot marks your typical pulse for that hour, while the vertical span shows how low and high it swung.",
            whatMovesIt = "Workouts, errands, heavy meals, and stressful calls create tall high bars. Deep sleep and quiet desk or couch hours pull the hourly bars low and tight.",
            trustLevel = DataTrustLevel.SENSOR,
            formulaSummary = "Groups clean pulse samples into local clock hours and reports the minimum, 5th to 95th percentile box, median, maximum, and beat count for up to 24 recent hours.",
            summaryPaths = listOf(
                "$.hourly_hr.hours[*].median",
                "$.hourly_hr.hours[*].min",
                "$.hourly_hr.hours[*].max",
                "$.events[tag=128].hr_bpm",
            ),
            citationKeys = emptyList(),
        ),
        WidgetPlainMetadata(
            widgetId = "heart:hr_spread",
            plainSubtitle = "Which pulse speeds you spend most of your day in, grouped in 5 bpm buckets.",
            whatItMeans = "Instead of looking at a clock, this stacks all your heartbeats by speed to show your home base pulse during normal life. A tall peak on the left with a small tail on the right means your heart spends most of the day cruising calmly and only revs up when you move.",
            whatMovesIt = "Calm days, good aerobic fitness, and restful sleep shift the tallest bars toward lower pulse speeds. Dehydration, caffeine, illness, or nonstop rushing push the whole pile higher.",
            trustLevel = DataTrustLevel.SENSOR,
            formulaSummary = "Filters clean pulse readings in 30 to 240 bpm, groups them into 5 bpm histogram bins, and calculates the 10th, 25th, 50th, 75th, and 90th percentiles plus middle 50% spread (IQR).",
            summaryPaths = listOf(
                "$.events[tag=128].hr_bpm",
                "$.telemetry.hr_bpm_samples",
                "$.hourly_hr.hours[*].median",
            ),
            citationKeys = emptyList(),
        ),
        WidgetPlainMetadata(
            widgetId = "heart:hr_zones",
            plainSubtitle = "How your logged heartbeats divide between easy rest and harder workout zones.",
            whatItMeans = "Splits your pulse readings into six effort gears, from easy resting cruise up through moderate cardio (Zone 2) to all out sprinting (Zone 5). Most everyday life sits below Zone 1, while brisk walks, runs, and bike rides fill Zones 2 through 4.",
            whatMovesIt = "Brisk uphill walks, runs, cycling, and interval workouts add minutes to Zones 2 and above. Rest days keep almost 100% of your beats in the resting gear.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Pulse readings come from the ring sensor, while your top heart rate cutoff uses an age formula (208 minus 0.7 times age) rather than an all out treadmill test.",
            formulaSummary = "Estimates max heart rate via Tanaka (208 - 0.7 * age) and sets Zone 1 to 5 cutoffs at 50%, 60%, 70%, 80%, and 90% of Karvonen Heart Rate Reserve when resting HR is known, or % of max HR otherwise.",
            summaryPaths = listOf(
                "$.events[tag=128].hr_bpm",
                "$.profile.age",
                "$.vitals.rhr.baseline",
                "$.nights[*].rhr",
            ),
            citationKeys = listOf("Tanaka 2001", "Karvonen 1957"),
        ),
        WidgetPlainMetadata(
            widgetId = "heart:time_domain_hrv",
            plainSubtitle = "How much the gap in milliseconds between heartbeats naturally flexes.",
            whatItMeans = "A healthy heart is not a stiff metronome. Even at 60 beats per minute, one gap might be 960 milliseconds and the next 1040 milliseconds as you breathe in and out. Wider, smoother spread across those beat gaps means your nervous system is relaxed and responsive rather than locked under tension.",
            whatMovesIt = "Deep sleep, calm breathing, and good recovery widen the beat gap spread (higher RMSSD, SDNN, and HTI). Stress, alcohol, poor sleep, or fighting off a bug pinch the bars into a narrow spike.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Filters normal beat intervals in 300 to 2000 ms (dropping > 20% beat jumps) and bins them into 7.8125 ms buckets to compute HRV Triangular Index (total beats / peak bin count), TINN base width, SDNN, RMSSD, and pNN50.",
            summaryPaths = listOf(
                "$.events[tag=128].ibi_ms",
                "$.telemetry.ibi_ms",
            ),
            citationKeys = listOf("Task Force 1996"),
        ),
        WidgetPlainMetadata(
            widgetId = "heart:poincare_stress",
            plainSubtitle = "A beat against next beat scatter cloud showing calm flexibility vs tight tension.",
            whatItMeans = "Plots every heartbeat gap against the very next heartbeat gap as a cloud of dots. When you are relaxed and recovered, the cloud opens into a wide comet or tennis racket shape; when you are stressed or tired, the dots squeeze into a tight torpedo and your Baevsky stress number climbs.",
            whatMovesIt = "Slow nasal breathing, rest, and solid sleep open up the cloud and lower the stress index. Deadlines, dehydration, fever, or hard training tighten the cloud and raise the stress index.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Pairs adjacent clean beat intervals (300 to 2000 ms, <= 30% jump) to compute short term perpendicular spread (SD1), long term diagonal spread (SD2), SD2/SD1 ratio, and Baevsky Stress Index over 50 ms mode bins.",
            summaryPaths = listOf(
                "$.telemetry.ibi_ms",
                "$.events[tag=128].ibi_ms",
                "$.events[tag=96].ibi_ms",
            ),
            citationKeys = listOf("Task Force 1996", "Baevsky 2009"),
        ),
        WidgetPlainMetadata(
            widgetId = "heart:lomb_scargle",
            plainSubtitle = "How your heartbeat rhythm splits between fast breathing waves and slower pressure waves.",
            whatItMeans = "Your heart rhythm carries two main waves at once: a fast wave that rises and falls with every breath (HF, your body's calming brake pedal) and a slower 10 second wave tied to blood pressure control and alertness (LF). More power in the fast green band usually means your body is in rest and digest mode.",
            whatMovesIt = "Quiet rest, sleep, and slow breathing boost the fast HF wave. Mental focus, standing upright, dehydration, or physical strain tilt more power into the slower LF band.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Linearly detrends up to 600 recent clean beats spanning at least 45 seconds and runs a Lomb-Scargle periodogram directly on uneven beat times across LF (0.04 to 0.15 Hz) and HF (0.15 to 0.40 Hz).",
            summaryPaths = listOf(
                "$.events[tag=128].ibi_ms",
                "$.telemetry.ibi_ms",
            ),
            citationKeys = listOf("Lomb 1976", "Task Force 1996"),
        ),
        WidgetPlainMetadata(
            widgetId = "heart:dfa_alpha1",
            plainSubtitle = "Whether your heartbeat pattern looks organized and flexible or flat and overworked.",
            whatItMeans = "Checks whether your beat to beat rhythm has healthy structure across short bursts of 4 to 16 heartbeats. A score near 1.0 means your heart is adapting smoothly like a skilled driver making gentle steering tweaks, while a drop toward 0.50 means heavy effort or fatigue has flattened that coordination into random noise.",
            whatMovesIt = "Easy recovery and light aerobic movement keep alpha1 near 0.85 to 1.10. Pushing past your aerobic threshold during hard exercise or heavy fatigue pulls alpha1 down toward 0.50.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Integrates ectopic clean contiguous runs of at least 16 beats and fits the log scale slope (alpha1) of local detrended fluctuation F(n) across box sizes n = 4 to 16 beats.",
            summaryPaths = listOf(
                "$.events[tag=128].ibi_ms",
                "$.telemetry.ibi_ms",
            ),
            citationKeys = listOf("Peng 1995", "Gronwald 2020"),
        ),
        WidgetPlainMetadata(
            widgetId = "heart:prsa_dc_ac",
            plainSubtitle = "How quickly your heart can tap the brakes versus hit the gas from one beat to the next.",
            whatItMeans = "Separates moments when your heart slows down (tapping the brake pedal) from moments when it speeds up (pressing the gas pedal). Strong braking capacity in milliseconds shows that your calming vagus nerve can slow your pulse right away whenever your body asks for rest.",
            whatMovesIt = "Good aerobic fitness, full sleep, and calm recovery strengthen beat to beat braking (higher DC). Illness, alcohol, overtraining, and poor sleep blunt the brake response.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Applies Phase Rectified Signal Averaging (Bauer 2006) across clean 4 beat windows to average slowing anchors into Deceleration Capacity (DC) and speeding anchors into Acceleration Capacity (AC): (X(0) + X(1) - X(-1) - X(-2)) / 4.",
            summaryPaths = listOf(
                "$.events[tag=128].ibi_ms",
                "$.telemetry.ibi_ms",
            ),
            citationKeys = listOf("Bauer 2006"),
        ),
        WidgetPlainMetadata(
            widgetId = "heart:resting_hr",
            plainSubtitle = "Your lowest overnight pulse trend compared with typical adults your age.",
            whatItMeans = "Tracks the slowest speed your heart drops to while you sleep, which is your engine's true idle speed. A lower idle speed than usual generally means your heart muscle is pumping efficiently and your body is not working overtime overnight.",
            whatMovesIt = "Steady cardio training and early, cool, alcohol free nights lower your sleeping pulse. Late meals, drinks, dehydration, sunburn, hard late workouts, or an incoming cold can bump it up by 3 to 10 bpm.",
            trustLevel = DataTrustLevel.SENSOR,
            formulaSummary = "Takes the primary night minimum resting heart rate (bpm) per wake date, computes your median, 30 day linear drift, and places your median on Ostchega (2011) NHANES adult pulse percentiles.",
            summaryPaths = listOf(
                "$.nights[*].rhr",
                "$.vitals.rhr",
                "$.profile.age",
                "$.profile.sex",
            ),
            citationKeys = listOf("Ostchega 2011"),
        ),
        WidgetPlainMetadata(
            widgetId = "heart:nocturnal_dip",
            plainSubtitle = "How much your pulse slows down at night compared with your waking hours.",
            whatItMeans = "At night your heart is supposed to downshift at least 10% below its daytime speed so your cardiovascular system gets a real break. Think of it like turning down the office lights and HVAC overnight instead of running the building at full blast 24 hours a day.",
            whatMovesIt = "Active days paired with calm, early dinners and dark, cool sleep widen your overnight dip. Late evening meals, alcohol, evening stress, or poor sleep keep your night pulse too close to daytime levels.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Pairs each wake day's primary sleeping mean HR against waking daytime HR (08:00 to 21:59 hourly medians) and computes ((daytime - sleeping) / daytime) * 100, where 10% or more is normal dipping.",
            summaryPaths = listOf(
                "$.nights[*].series.hr",
                "$.nights[*].rhr",
                "$.hourly_hr.hours[*].median",
            ),
            citationKeys = listOf("O'Brien 1988", "Ben-Dov 2007"),
        ),
        WidgetPlainMetadata(
            widgetId = "heart:nocturnal_curve",
            plainSubtitle = "The shape of your overnight pulse curve and what time it hits bottom.",
            whatItMeans = "Follows your pulse from the moment you fall asleep until your alarm goes off. On a well rested night, your pulse drops into a shallow hammock shape, bottoming out near the middle of the night before gently rising to wake you up; when you go to bed digesting a big meal or stressed, it stays high for hours and only bottoms out right before morning.",
            whatMovesIt = "Finishing food and alcohol 3 hours before bed helps your pulse hit its low point early. Late heavy meals, late workouts, or alcohol push the lowest point toward sunrise.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Resamples each night with at least 6 HR samples onto a 0% to 100% sleep progress grid, locates the minimum bpm and wall clock time, and classifies the shape into hammock, early drop, downward slope, or flat.",
            summaryPaths = listOf(
                "$.nights[*].series.hr",
                "$.nights[*].start",
                "$.nights[*].end",
                "$.nights[*].in_bed_h",
            ),
            citationKeys = listOf("Trinder 2001", "Boudreau 2013"),
        ),
        WidgetPlainMetadata(
            widgetId = "heart:vo2max_fitness",
            plainSubtitle = "Estimated size of your aerobic engine compared with people your age and sex.",
            whatItMeans = "VO2max measures the maximum oxygen your body can use during hard exercise, which sets the ceiling on your endurance. Higher percentiles for your age decade mean everyday hills, stairs, and long runs take a smaller fraction of your total engine.",
            whatMovesIt = "Consistent weekly cardio (Zone 2 endurance plus occasional brisk intervals) and healthy body composition raise VO2max over months. Detraining and long inactive stretches lower it.",
            trustLevel = DataTrustLevel.ESTIMATE,
            trustNote = "VO2max here is a non exercise estimate built from your profile (age, sex, height, weight) and resting heart rate, not a direct breath gas test on a lab treadmill.",
            formulaSummary = "Compares summary.fitness.vo2max (mL/kg/min) against Kaminsky (2015) FRIEND registry treadmill percentiles by age decade and sex, and converts peak capacity to METs (VO2max / 3.5).",
            summaryPaths = listOf(
                "$.fitness.vo2max",
                "$.profile.age",
                "$.profile.sex",
            ),
            citationKeys = listOf("Kaminsky 2015"),
        ),
        WidgetPlainMetadata(
            widgetId = "heart:vascular_age",
            plainSubtitle = "Estimated artery flexibility compared with typical blood vessels for your age.",
            whatItMeans = "Every heartbeat sends a tiny pressure ripple down to your finger. Softer, younger arteries let that wave travel more gently, while stiffer arteries carry the ripple faster, so comparing that wave speed against age norms gives a ballpark check on blood vessel aging.",
            whatMovesIt = "Regular aerobic movement, good blood pressure habits, steady sleep, and avoiding smoking help keep arteries flexible over the long haul.",
            trustLevel = DataTrustLevel.ESTIMATE,
            trustNote = "Vascular age and pulse wave velocity are estimated from optical finger pulse waveforms on the ring, not a clinical neck to thigh pressure cuff.",
            formulaSummary = "Compares summary.cardio.vascular_age against chronological age and plots pulse wave velocity (m/s) against the 2010 European Heart Journal normal median and 10th to 90th percentile age curve.",
            summaryPaths = listOf(
                "$.cardio.vascular_age",
                "$.cardio.chronological_age",
                "$.cardio.pwv_ms",
                "$.cardio.segments",
                "$.profile.age",
            ),
            citationKeys = listOf("Arterial Stiffness Collab 2010"),
        ),
        WidgetPlainMetadata(
            widgetId = "heart:nocturnal_hrv_curve",
            plainSubtitle = "How your nervous system recovery ramped up hour by hour while you slept.",
            whatItMeans = "Instead of collapsing your whole night of HRV into one average, this shows the live recovery wave from bedtime to wake up against your own 14 night normal band. Seeing green early or steadily climbing toward morning tells you when your body actually switched out of daytime stress and into repair.",
            whatMovesIt = "Calm evenings and early digestion let HRV climb early in the night. Alcohol or a late workout often holds the first half of the curve below your normal band until the final hours before waking.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Resamples clean overnight RMSSD samples (5 to 300 ms) onto 21 sleep progress steps (0% to 100%) and compares the latest night against your prior 14 night 25th to 75th percentile band.",
            summaryPaths = listOf(
                "$.nights[*].series.hrv",
                "$.nights[*].start",
                "$.nights[*].end",
                "$.nights[*].in_bed_h",
            ),
            citationKeys = listOf("Shaffer & Ginsberg 2017", "Herzig 2018"),
        ),
        WidgetPlainMetadata(
            widgetId = "heart:aerobic_efficiency",
            plainSubtitle = "How much daily walking or movement you get for each extra heartbeat above rest.",
            whatItMeans = "Think of this as your heart's fuel economy during normal waking life: steps covered per extra beat of heart rate above your resting idle. When your aerobic fitness improves or you are well rested, you cover more ground while your daytime pulse barely budges above resting.",
            whatMovesIt = "Building aerobic base, cool weather, good hydration, and solid recovery push efficiency above your 30 day baseline. Heat, dehydration, poor sleep, stress, or an oncoming cold make your heart spend more beats for the same steps.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Divides daily steps (or active calories fallback) by excess waking heart rate (07:00 to 22:00 mean HR minus resting HR, floored at 4 bpm), smoothed with a 7 day EMA against your 30 day median baseline.",
            summaryPaths = listOf(
                "$.activity_daily[*].steps",
                "$.activity_daily[*].active_kcal",
                "$.hourly_hr.hours[*].median",
                "$.nights[*].rhr",
            ),
            citationKeys = listOf("Coyle & González-Alonso 2001", "Spathis 2022"),
        ),

        // =========================================================================
        // SLEEP (16)
        // =========================================================================
        WidgetPlainMetadata(
            widgetId = "sleep:sleep_duration_need",
            plainSubtitle = "How many hours you actually slept compared with what your body needs.",
            whatItMeans = "Compares each morning's total sleep against your personal sleep target so you can see right away which nights filled the tank and which left you short. Notice that eight hours in bed often yields closer to seven hours of actual sleep once brief wake ups are subtracted.",
            whatMovesIt = "Giving yourself a 30 to 45 minute buffer in bed beyond your sleep target makes hitting your need realistic. Late screens, revenge bedtime scrolling, and early alarms trim the top off your bars.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Sums measured asleep minutes (falling back to efficiency * in_bed_h or raw in_bed_h) per wake date across the latest 14 days and compares against your causal 90 day personal sleep need or age norm.",
            summaryPaths = listOf(
                "$.nights[*].metrics.asleep_min",
                "$.nights[*].in_bed_h",
                "$.nights[*].efficiency",
                "$.sleep_debt.need_h",
            ),
            citationKeys = listOf("Watson 2015"),
        ),
        WidgetPlainMetadata(
            widgetId = "sleep:sleep_debt",
            plainSubtitle = "Your running two week sleep tab and how long it will take to pay back.",
            whatItMeans = "Sleep works like a short term bank account: losing an hour here and ninety minutes there adds up over two weeks into real daytime brain fog, even if last night felt decent. One giant Saturday sleep in rarely wipes out a heavy balance at once; paying back an hour of built up debt usually takes several steady nights.",
            whatMovesIt = "Going to bed 20 to 40 minutes earlier for a full week pays the tab down smoothly. Stringing together 5 or 6 hour workweek nights makes the debt curve climb fast.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Sums daily sleep shortfalls against your 90 day personal sleep need (7 to 9 hours) over a 14 day window with linear decay on older nights (capped at 10 hours) and estimates recovery at 4 nights per hour of debt.",
            summaryPaths = listOf(
                "$.sleep_debt.debt_min",
                "$.sleep_debt.need_h",
                "$.sleep_debt.days[*]",
                "$.nights[*].stages",
            ),
            citationKeys = listOf("Kitamura 2016"),
        ),
        WidgetPlainMetadata(
            widgetId = "sleep:sleep_duration_spread",
            plainSubtitle = "Whether your nightly sleep length stays steady or swings between short crashes and long catch ups.",
            whatItMeans = "Shows how often your main nights land inside the healthy 7 to 9 hour target zone versus falling short or running extra long. A narrow middle box inside the green band means your body gets a predictable dose of sleep every night instead of riding a roller coaster.",
            whatMovesIt = "Protecting a fixed bedtime window on weekdays and weekends tightens your spread. Workweek sleep cuts followed by 10 hour weekend crash sleeps stretch the whiskers wide.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Classifies primary sleeps (>= 60 min) into short, borderline, recommended (7 to 9 h for adults), and long bands, and computes your median, 25th to 75th percentile box (IQR), shortest, and longest night.",
            summaryPaths = listOf(
                "$.nights[*].metrics.asleep_min",
                "$.nights[*].in_bed_h",
                "$.profile.age",
            ),
            citationKeys = listOf("Hirshkowitz 2015"),
        ),
        WidgetPlainMetadata(
            widgetId = "sleep:sleep_naps",
            plainSubtitle = "How often you nap, how long those naps run, and whether they cut into night sleep.",
            whatItMeans = "Separates daytime naps from main overnight sleeps and sorts them by length. A quick 10 to 30 minute early afternoon power nap clears cobwebs cleanly, whereas 35 to 60 minute naps often drop you into deep sleep grogginess and naps after 3 pm can steal sleep drive from bedtime.",
            whatMovesIt = "Short early afternoon naps after a rough night top up alertness safely. Long late afternoon couch naps make falling asleep at your usual bedtime much harder.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Identifies non primary sleep episodes lasting 10 to 179 minutes, groups them into power (10 to 30m), grogginess inertia (31 to 60m), and extended (> 60m) bands, and flags naps starting at or after 15:00.",
            summaryPaths = listOf(
                "$.nights[*].in_bed_h",
                "$.nights[*].metrics.asleep_min",
                "$.nights[*].start",
                "$.nights[*].end",
            ),
            citationKeys = listOf("Lovato 2010"),
        ),
        WidgetPlainMetadata(
            widgetId = "sleep:sleep_timing_bars",
            plainSubtitle = "Horizontal timeline bars showing when you went to bed and woke up each night.",
            whatItMeans = "Lines up your recent nights on one shared evening to morning clock so you can see schedule drift at a glance. When the left and right edges of the bars line up neatly along the dashed guides, your body clock knows exactly when to release sleep hormones and when to warm you up for morning.",
            whatMovesIt = "A consistent morning alarm and a set evening wind down align both edges of the bars. Weekend late nights and sleeping in shift the bars right and create Monday morning jetlag.",
            trustLevel = DataTrustLevel.SENSOR,
            formulaSummary = "Unwraps primary night start and end clock times across midnight onto a continuous noon to noon timeline and computes median bedtime, median wake time, and median absolute deviation (MAD) in minutes.",
            summaryPaths = listOf(
                "$.nights[*].ymd",
                "$.nights[*].start",
                "$.nights[*].end",
                "$.nights[*].in_bed_h",
            ),
            citationKeys = listOf("Fischer 2021"),
        ),
        WidgetPlainMetadata(
            widgetId = "sleep:sleep_schedule_consistency",
            plainSubtitle = "A 24 hour clock dial measuring how tightly your bedtimes and wake times cluster.",
            whatItMeans = "Plots every bedtime and wake time around a 24 hour dial so crossing midnight (like 11:50 pm vs 12:10 am) is treated as a tiny 20 minute shift rather than a giant jump. Longer arrows pointing tightly at one spot on the dial mean your internal clock gets a clear daily anchor.",
            whatMovesIt = "Waking up within the same 30 minute window seven days a week tightens the green wake cluster quickly. Irregular shift work, late social nights, and snoozing alarms scatter the dots around the dial.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Converts bed and wake hours to unit circle vectors to compute circular mean hour, resultant vector length R, circular standard deviation sqrt(-2 * ln(R)) in minutes, and consecutive night shift.",
            summaryPaths = listOf(
                "$.nights[*].start",
                "$.nights[*].end",
                "$.nights[*].in_bed_h",
            ),
            citationKeys = listOf("Fischer 2021"),
        ),
        WidgetPlainMetadata(
            widgetId = "sleep:sleep_regularity_index",
            plainSubtitle = "A 0 to 100 score for how reliably you are asleep and awake at the same times day to day.",
            whatItMeans = "Compares every half hour of today against the exact same clock time yesterday: were you asleep both days, awake both days, or flipped? Scoring 75 or higher means your 24 hour biological clock runs on a steady timetable, which large wearable studies link to better energy and long term health even more strongly than raw sleep length.",
            whatMovesIt = "Keeping bedtime, wake time, and nap habits similar on workdays and free days pushes your score above 80. Staying up three hours late on Friday and Saturday drops consecutive day match rates sharply.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Projects all sleep episodes (>= 30 min) onto noon to noon 30 minute grids (48 slots/day) and computes Phillips (2017) Sleep Regularity Index: 200 * P(same sleep/wake state 24h apart) - 100.",
            summaryPaths = listOf(
                "$.nights[*].ymd",
                "$.nights[*].start",
                "$.nights[*].end",
                "$.nights[*].in_bed_h",
            ),
            citationKeys = listOf("Phillips 2017"),
        ),
        WidgetPlainMetadata(
            widgetId = "sleep:sleep_efficiency",
            plainSubtitle = "The percentage of your time in bed spent actually sleeping rather than staring at the ceiling.",
            whatItMeans = "Measures how solidly you sleep once you get into bed, with 85% or higher considered strong consolidated sleep. If you spend nine hours in bed but toss and turn for two of them, your efficiency drops below 80% and your bed starts feeling like a waiting room instead of a place for sleep.",
            whatMovesIt = "Going to bed only when genuinely sleepy, keeping the room cool and dark, and cutting late caffeine keep efficiency above 85%. Lying in bed scrolling or trying to force sleep too early drags efficiency down.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Computes (asleep minutes / time in bed minutes) * 100 per primary night (from stored efficiency or smoothed sleep stages) and counts nights meeting the 85% clinical benchmark.",
            summaryPaths = listOf(
                "$.nights[*].efficiency",
                "$.nights[*].metrics.asleep_min",
                "$.nights[*].stages",
                "$.nights[*].in_bed_h",
            ),
            citationKeys = listOf("Ohayon 2017"),
        ),
        WidgetPlainMetadata(
            widgetId = "sleep:sleep_sol_waso",
            plainSubtitle = "Minutes to fall asleep at the start of the night plus minutes awake in the middle of the night.",
            whatItMeans = "Splits wasted bed time into two clear pieces so you know what to fix: taking a long time to fall asleep at lights out (latency) versus waking up and lying awake at 3 am (WASO). Falling asleep in 10 to 25 minutes and keeping middle of the night wake time under 20 to 30 minutes is the sweet spot.",
            whatMovesIt = "Late caffeine, bright screens, or going to bed before you are sleepy stretch fall asleep time. Alcohol wearing off at 3 am, a warm bedroom, noise, or stress usually drive middle of the night wake ups.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Extracts Sleep Onset Latency (minutes from in bed start to first sleep epoch) and Wake After Sleep Onset (awake minutes between first and final sleep) against age adjusted NSF thresholds.",
            summaryPaths = listOf(
                "$.nights[*].metrics.sol_min",
                "$.nights[*].metrics.waso_min",
                "$.nights[*].stages",
                "$.profile.age",
            ),
            citationKeys = listOf("Ohayon 2017"),
        ),
        WidgetPlainMetadata(
            widgetId = "sleep:sleep_fragmentation",
            plainSubtitle = "How often your sleep gets interrupted by brief wake ups and stage jumps.",
            whatItMeans = "Two seven hour nights can feel totally different if one is smooth and unbroken while the other gets chopped into dozens of short pieces. Lower switches per hour and fewer wake ups mean your brain gets to stay inside deep and dream sleep long enough to finish its overnight cleanup.",
            whatMovesIt = "Quiet, cool bedrooms, nasal breathing, and avoiding nightcaps help sleep run in long smooth stretches. Alcohol, congestion, pets jumping on the bed, late stress, or pain break sleep into fragments.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Counts stage transitions per hour of actual sleep plus discrete wake bouts lasting at least 1 minute (and >= 5 minutes when raw stages exist), compared against the 7.7 to 13.5 shifts/h community range.",
            summaryPaths = listOf(
                "$.nights[*].metrics.frag_index",
                "$.nights[*].metrics.awakenings",
                "$.nights[*].stages",
                "$.nights[*].in_bed_h",
            ),
            citationKeys = listOf("Swihart 2008"),
        ),
        WidgetPlainMetadata(
            widgetId = "sleep:sleep_architecture_norms",
            plainSubtitle = "Your average mix of Deep, REM, Light, and Awake time compared with people your age.",
            whatItMeans = "Breaks your night into its four building blocks: Deep sleep for physical muscle and tissue repair, REM (dream) sleep for memory and mood reset, Light sleep as the connecting bridge that naturally makes up half the night, and brief Wake gaps. Comparing against your age bracket prevents panic over normal changes, since deep sleep naturally trims down slowly as adults get older.",
            whatMovesIt = "Daytime exercise and cool bedrooms support deep sleep, while full sleep length and alcohol free evenings protect morning heavy REM sleep.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Ring sleep stages are inferred from finger pulse, HRV, temperature, and motion rather than brainwave electrodes, so sleep vs wake is sharpest while deep vs light carries moderate model scatter.",
            formulaSummary = "Normalizes primary night Deep, REM, Light, and Wake shares to 100% and compares multi night means against Ohayon (2004) polysomnography age bracket ranges.",
            summaryPaths = listOf(
                "$.nights[*].deep_pct",
                "$.nights[*].rem_pct",
                "$.nights[*].light_pct",
                "$.nights[*].wake_pct",
                "$.nights[*].stages",
                "$.profile.age",
            ),
            citationKeys = listOf("Ohayon 2004"),
        ),
        WidgetPlainMetadata(
            widgetId = "sleep:sleep_ultradian_balance",
            plainSubtitle = "Whether physical Deep sleep lands in the first half of the night and dream REM in the second half.",
            whatItMeans = "A healthy night splits jobs across two shifts: your body front loads physical Deep repair in the first half after lights out, then shifts toward longer REM dream cycles in the early morning hours. When at least 60% of Deep lands early and 60% of REM lands late, your internal clock and sleep pressure are working in sync.",
            whatMovesIt = "Going to bed late or drinking alcohol scrambles the first shift, while cutting morning sleep short with an early alarm chops off your richest REM cycles in the second shift.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Stage timing comes from the ring's optical and motion sleep staging model rather than a clinical EEG cap.",
            formulaSummary = "Splits each primary night's sleep span at its midpoint to compute the percentage of total Deep sleep in the first half, total REM sleep in the second half, and combined Deep + REM restorative share.",
            summaryPaths = listOf(
                "$.nights[*].metrics.deep_first_half_pct",
                "$.nights[*].metrics.rem_first_half_pct",
                "$.nights[*].deep_pct",
                "$.nights[*].rem_pct",
                "$.nights[*].stages",
            ),
            citationKeys = listOf("Carskadon 2011"),
        ),
        WidgetPlainMetadata(
            widgetId = "sleep:sleep_cycles_rem_latency",
            plainSubtitle = "How many 90 minute sleep cycles you complete and how long it takes to reach first REM.",
            whatItMeans = "During the night your brain rides gentle 90 to 110 minute waves down into deep sleep and back up into REM dreaming, usually completing 4 to 6 full waves per night. Reaching your first REM dream window roughly 70 to 120 minutes after falling asleep shows your first deep sleep wave ran its normal course.",
            whatMovesIt = "Full 7.5 to 8.5 hour sleep windows let you finish 4 to 6 complete cycles. Severe sleep debt, jetlag, alcohol, or certain medications can rush or delay that first REM window.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Cycle counts and REM onset timing are derived from smoothed 30 second wearable stage predictions.",
            formulaSummary = "Counts REM periods lasting at least 3 minutes (merging gaps < 15 minutes) inside the sleep span and measures minutes from sleep onset to first REM epoch against 4 to 6 cycles and 70 to 120 minute norms.",
            summaryPaths = listOf(
                "$.nights[*].metrics.cycles",
                "$.nights[*].metrics.rem_latency_min",
                "$.nights[*].metrics.asleep_min",
                "$.nights[*].stages",
            ),
            citationKeys = listOf("Carskadon 2011"),
        ),
        WidgetPlainMetadata(
            widgetId = "sleep:sleep_architecture_stream",
            plainSubtitle = "Stacked ribbons showing how your Deep, REM, Light, and Awake layers shift over weeks and months.",
            whatItMeans = "Lets you zoom out and watch your four sleep layers flow across weeks, months, or all stored history like geological layers. Switching between Hours and Share % reveals whether a dip in restorative sleep came from sleeping fewer total hours or from your stage mix shifting toward lighter, wakeful sleep.",
            whatMovesIt = "Steady sleep schedules, regular exercise, and low evening stress keep the bottom Deep and REM ribbons thick. Travel, illness, heavy training blocks, or stressful weeks visibly pinch them.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Stacked stage layers use the ring's wearable hypnogram model normalized across total time in bed.",
            formulaSummary = "Normalizes Deep, REM, Light, and Wake shares per primary night across 7D, 30D, 90D, and ALL windows (bucketing by week or month on multi year spans) in both absolute hours and 100% stacked share.",
            summaryPaths = listOf(
                "$.nights[*].deep_pct",
                "$.nights[*].rem_pct",
                "$.nights[*].light_pct",
                "$.nights[*].wake_pct",
                "$.nights[*].in_bed_h",
                "$.nights[*].stages",
            ),
            citationKeys = listOf("Carskadon 2011", "Ohayon 2004"),
        ),
        WidgetPlainMetadata(
            widgetId = "sleep:sleep_stage_transitions",
            plainSubtitle = "Flow arrows and bout lengths showing whether you hold sleep stages or bounce back awake.",
            whatItMeans = "Maps the actual pathways your sleep takes when switching stages and how many unbroken minutes each stage holds before switching. Thick arrows cycling smoothly between Light, Deep, and REM with long unbroken bars point to solid sleep, while bright arrows pulling out of Deep or REM straight into Wake spotlight disruptive micro awakenings.",
            whatMovesIt = "Cool, quiet rooms and calm nervous system tone lengthen unbroken stage bouts. Noise, overheating, alcohol rebound, or breathing disturbances yank transitions repeatedly toward the Wake node.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Transition counts depend on 30 second wearable stage classifications trimmed between sleep onset and final wake.",
            formulaSummary = "Builds a 4 state directed Markov transition matrix across Deep, Light, REM, and Wake inside the sleep span, reporting row normalized shift probabilities, wake pull %, and mean unbroken bout duration.",
            summaryPaths = listOf(
                "$.nights[*].stages",
                "$.nights[*].in_bed_h",
            ),
            citationKeys = listOf("Bianchi 2010", "Dijk 2009"),
        ),
        WidgetPlainMetadata(
            widgetId = "sleep:overnight_restlessness",
            plainSubtitle = "A minute by minute movement barcode showing calm stretches vs tossing and turning.",
            whatItMeans = "Reads the ring's motion sensor directly across the night without relying on any sleep stage model. Long dark calm blocks on the top strip mean your body settled still and undisturbed, while clusters of tall vertical spikes show the exact clock times you tossed, turned, or got out of bed.",
            whatMovesIt = "A comfortable mattress, cool room temperature, and finishing dinner early lengthen your longest still stretch. Too warm blankets, late meals, sore muscles, or restless legs trigger clusters of motion spikes.",
            trustLevel = DataTrustLevel.SENSOR,
            formulaSummary = "Scans per epoch overnight motion seconds from summary.nights.series.motion, derives an adaptive quiet floor (2 to 4 s), flags restless bursts (> 10 s) and spikes (> 20 s), and compares stillness % against your prior 14 night median.",
            summaryPaths = listOf(
                "$.nights[*].series.motion",
                "$.nights[*].start",
                "$.nights[*].end",
                "$.nights[*].in_bed_h",
            ),
            citationKeys = listOf("Cole 1992", "Sadeh 2011"),
        ),

        // =========================================================================
        // RECOVERY (14)
        // =========================================================================
        WidgetPlainMetadata(
            widgetId = "recovery:open_readiness",
            plainSubtitle = "An open, inspectable 0 to 100 daily score for how ready your body is to push today.",
            whatItMeans = "Combines four plain signals against your own history to suggest whether today is a Push, Normal, Easy, or Rest day: overnight HRV (35%), resting pulse (30%), last night's sleep vs target (20%), and recent 7 day workload balance (15%). Unlike black box commercial scores, every weight and subscore sits right on the card so you can see why the needle moved.",
            whatMovesIt = "Higher than usual HRV, a low resting pulse, full sleep, and steady training push readiness into the 80+ green zone. Poor sleep, alcohol, illness, or sudden training spikes pull it below 60.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Open Readiness uses an open weighted formula over your local history, not Oura's proprietary readiness algorithm, and is not medical advice.",
            formulaSummary = "Weighted sum of 60 day causal MAD scaled z subscores for ln(RMSSD) (35%) and inverted resting HR (30%), sleep duration vs personal need (20%), and EWMA workload ratio (15%), rescaled over available inputs.",
            summaryPaths = listOf(
                "$.nights[*].hrv_ms",
                "$.nights[*].rhr",
                "$.nights[*].in_bed_h",
                "$.sleep_debt.need_h",
                "$.activity_daily[*].steps",
            ),
            citationKeys = listOf("Kiviniemi 2007", "Plews 2013"),
        ),
        WidgetPlainMetadata(
            widgetId = "recovery:hrv_swc_corridor",
            plainSubtitle = "Your 7 day HRV average plotted inside your personal 28 day normal tunnel.",
            whatItMeans = "Single night HRV bounces around naturally, so reacting to one low morning is like judging the climate from one rainy Tuesday. Smoothing your last 7 nights and comparing that line against your own 28 day normal tunnel tells you when a real shift in recovery has actually happened.",
            whatMovesIt = "A well paced training block and consistent sleep keep the 7 day line cruising inside or above your shaded tunnel. Multi day illness, travel, life stress, or overreaching pull the 7 day line below the tunnel floor.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Log transforms primary night RMSSD into ln(RMSSD) and compares the 7 day rolling mean (>= 4 nights) against a strictly causal prior 28 day Smallest Worthwhile Change band (mean +/- 0.5 SD, >= 7 nights).",
            summaryPaths = listOf("$.nights[*].hrv_ms"),
            citationKeys = listOf("Plews 2013", "Buchheit 2014"),
        ),
        WidgetPlainMetadata(
            widgetId = "recovery:hrv_cv_stability",
            plainSubtitle = "How wildly or smoothly your nightly HRV swings from day to day across the week.",
            whatItMeans = "Measures the wobble in your HRV across a 7 day rolling window, not just how high the average is. Think of shock absorbers on a car: small day to day bounce (low CV%) with a steady or rising average means you are absorbing life and workouts smoothly, whereas wild day to day swings warn that stress is rattling the system.",
            whatMovesIt = "Predictable sleep times and spacing hard workouts between easy days keep 7 day CV% calm (around 2% to 4%). Back to back hard sessions, erratic bedtimes, or weekend drinking make day to day bounce spike.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Computes 7 day rolling coefficient of variation CV% = 100 * SD / mean over nightly ln(RMSSD) (>= 4 nights) alongside 7 day mean direction and your causal prior 28 day median CV% baseline.",
            summaryPaths = listOf("$.nights[*].hrv_ms"),
            citationKeys = listOf("Plews 2012", "Flatt & Esco 2016"),
        ),
        WidgetPlainMetadata(
            widgetId = "recovery:rhr_baseline_deviation",
            plainSubtitle = "How many beats per minute tonight's resting pulse shifted above or below your 60 day norm.",
            whatItMeans = "Zeroes the chart on your own 60 day typical sleeping pulse so every bar simply shows tonight's extra cost or savings in beats per minute. Downward green bars mean your heart idled slower and easier than usual, while tall upward amber or red bars flag nights when your body had to work harder to recover.",
            whatMovesIt = "Rest days, early light dinners, and cool sleep drop resting pulse below zero. Alcohol, late heavy meals, dehydration, hard workouts, or fighting a virus push tonight's bar several beats above zero.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Subtracts your strictly causal prior 60 day median RHR (and 14 day median) from each primary night's RHR and scales the offset by 1.4826 * MAD (floored at 1.5 bpm) into a z score.",
            summaryPaths = listOf("$.nights[*].rhr"),
            citationKeys = listOf("Buchheit 2014"),
        ),
        WidgetPlainMetadata(
            widgetId = "recovery:autonomic_quadrant",
            plainSubtitle = "A four corner map pairing resting heart rate and HRV to separate primed nights from strained ones.",
            whatItMeans = "Looking at HRV alone can occasionally trick you, so sports scientists pair resting pulse and HRV together on one four corner map split at your personal medians. Landing top left (slower pulse plus higher HRV) is a clear green light, landing bottom right (faster pulse plus lower HRV) is classic strain, and landing bottom left spots deep fatigue where both numbers flatten out together.",
            whatMovesIt = "Fresh recovery days pull tonight's dot into the top left Primed corner. Heavy training blocks, poor sleep, or illness push the dot toward the bottom right Strained corner.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Plots paired primary night RHR (x axis) vs RMSSD (y axis) split at your all time personal medians into Primed (low RHR, high HRV), Active recovery, Low HR / low HRV, and Strained (high RHR, low HRV).",
            summaryPaths = listOf(
                "$.nights[*].rhr",
                "$.nights[*].hrv_ms",
            ),
            citationKeys = listOf("Kiviniemi 2007"),
        ),
        WidgetPlainMetadata(
            widgetId = "recovery:ewma_acwr",
            plainSubtitle = "Compares your last 7 days of movement against your 28 day base so you do not ramp too fast.",
            whatItMeans = "Injuries and burnout usually happen not because movement is bad, but because this week jumped way ahead of what last month prepared your body to handle. Keeping this ratio near 0.8 to 1.3 means this week's activity matches your current fitness base, whereas jumping past 1.5 means you suddenly slammed on the gas.",
            whatMovesIt = "Building weekly steps and workouts gradually by 10% to 15% keeps the needle in the green sweet spot. Doubling your mileage or steps overnight after a quiet month spikes the ratio above 1.5.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Computes Exponentially Weighted Moving Average Acute:Chronic Workload Ratio (7 day acute decay lambda = 0.25 divided by 28 day chronic decay lambda = 0.069) over daily steps with active calorie check.",
            summaryPaths = listOf(
                "$.activity_daily[*].steps",
                "$.activity_daily[*].active_kcal",
            ),
            citationKeys = listOf("Gabbett 2016", "Williams 2017"),
        ),
        WidgetPlainMetadata(
            widgetId = "recovery:foster_monotony_strain",
            plainSubtitle = "Checks whether your week mixes hard and easy days or repeats the exact same grind daily.",
            whatItMeans = "Doing the exact same medium hard effort seven days straight wears a body down faster than mixing genuinely hard days with genuinely easy recovery days, even at the same weekly total. A lower monotony score (under 1.5) means your week has healthy contrast between work days and rest days; above 2.0 means every day looks like a flat copy of the last.",
            whatMovesIt = "Following hard workout or long hike days with true easy walking days lowers monotony into the green zone. Grinding identical high calorie or step totals every single day without rest days pushes monotony past 2.0.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Over the latest 7 day activity window, divides mean daily load by daily load sample SD to get Foster (1998) Training Monotony (capped at 10) and multiplies 7 day total load by Monotony for Weekly Strain.",
            summaryPaths = listOf(
                "$.activity_daily[*].active_kcal",
                "$.activity_daily[*].steps",
                "$.activity_profile[*]",
            ),
            citationKeys = listOf("Foster 1998"),
        ),
        WidgetPlainMetadata(
            widgetId = "recovery:banister_pmc",
            plainSubtitle = "Tracks your slow 42 day fitness base against fast 7 day fatigue to gauge freshness.",
            whatItMeans = "Every active day adds a little slow lasting fitness (your 42 day bank account) and a bigger burst of short term tiredness (your 7 day tab). When you ease up for a few days after building a solid base, short term fatigue drops away faster than fitness and your Form (TSB) turns positive, leaving you fresh and snappy.",
            whatMovesIt = "Consistent weeks of movement steadily raise your 42 day CTL fitness line. Big workout days spike 7 day ATL fatigue temporarily, while 2 to 4 lighter days let TSB freshness rebound positive.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Converts daily external load into a Training Load Index (500 active cal = 50 TLI) and integrates 42 day Fitness (CTL), 7 day Fatigue (ATL), and Form (TSB = prior CTL - prior ATL), warning on 7 day CTL ramps > +7.",
            summaryPaths = listOf(
                "$.activity_daily[*].active_kcal",
                "$.activity_daily[*].steps",
                "$.activity_profile[*]",
            ),
            citationKeys = listOf("Banister 1975", "Allen & Coggan 2006"),
        ),
        WidgetPlainMetadata(
            widgetId = "recovery:strain_vs_recovery",
            plainSubtitle = "Pairs your last 3 days of physical effort with how well your overnight vitals absorbed it.",
            whatItMeans = "Checks both sides of the ledger at once: how hard you worked over the last three days (external strain) and how your sleeping pulse and HRV answered back (internal recovery). High effort paired with steady or positive recovery means your body is absorbing the work well; low effort paired with lousy recovery points to non workout stress like poor sleep, travel, or a cold.",
            whatMovesIt = "Good nutrition, hydration, and 8 hour sleeps help internal recovery stay green even during busy active weeks. Life stress, alcohol, or illness drag the recovery bar negative even when exercise is light.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Pairs each wake morning's autonomic z score (mean of +z(lnRMSSD) and -z(RHR)) with the prior day's external load z score (all scaled against causal 28 day medians/MAD) and averages both over the last 3 days.",
            summaryPaths = listOf(
                "$.activity_daily[*].active_kcal",
                "$.activity_daily[*].steps",
                "$.nights[*].hrv_ms",
                "$.nights[*].rhr",
            ),
            citationKeys = listOf("Bourdon 2017", "Meeusen 2013"),
        ),
        WidgetPlainMetadata(
            widgetId = "recovery:recovery_streaks",
            plainSubtitle = "How many mornings in a row both your HRV and resting pulse stayed inside your normal range.",
            whatItMeans = "Turns each morning into a simple green or amber tile by checking whether both your HRV and resting pulse held inside your personal 28 day comfort bounds. Stringing together long runs of green tiles shows steady day to day resilience, while two or three strained tiles in a row are an honest cue to take an easier evening.",
            whatMovesIt = "Consistent bedtimes, alcohol free nights, and sensible workout spacing build multi week green streaks. Late nights, back to back hard sessions, or illness break a streak.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Evaluates each paired primary night against its causal prior 28 night baseline: recovered requires ln(RMSSD) >= mean - 0.5 * SD and RHR <= median + max(2 bpm, 1.4826 * MAD).",
            summaryPaths = listOf(
                "$.nights[*].hrv_ms",
                "$.nights[*].rhr",
            ),
            citationKeys = listOf("Plews 2013"),
        ),
        WidgetPlainMetadata(
            widgetId = "recovery:parasympathetic_rebound",
            plainSubtitle = "How many nights it typically takes your HRV to bounce back after a heavy active day.",
            whatItMeans = "After a genuinely big workout or hike day (25% or more above your usual load), overnight HRV often dips the first night while your body repairs tissue, then bounces back over the next one to three nights. Watching how fast your curve climbs back to 95% of baseline tells you how much recovery spacing you personally need between big efforts.",
            whatMovesIt = "Better aerobic fitness, post workout carbs and fluids, and an early bedtime help HRV rebound within 24 to 48 hours. Poor sleep or stacking another hard day right away stretches rebound past 72 hours.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Detects high load block endings (daily load >= 1.25x causal prior 14 day median) and tracks follow up nightly HRV on D+1, D+2, and D+3 as % of pre load 14 day median HRV to find median days to reach >= 95%.",
            summaryPaths = listOf(
                "$.activity_daily[*].active_kcal",
                "$.activity_daily[*].steps",
                "$.nights[*].hrv_ms",
            ),
            citationKeys = listOf("Stanley 2013"),
        ),
        WidgetPlainMetadata(
            widgetId = "recovery:biometric_radar",
            plainSubtitle = "A six spoke wheel comparing today's Sleep, HRV, Resting HR, Temp, Efficiency, and Load to your norm.",
            whatItMeans = "Puts six daily recovery pillars on one wheel where the dashed middle ring represents your own 28 day normal baseline. A wide, even shape outside the dashed ring means all systems are balanced, while a sharp dent on one spoke immediately points out the weak link holding you back today (like short sleep despite good HRV).",
            whatMovesIt = "Balanced sleep, calm overnight vitals, stable finger temperature, and moderate prior day movement expand all six spokes outward. Any single outlier metric pulls its spoke inward toward the center.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Computes causal 28 day MAD scaled z scores for Sleep duration, ln(RMSSD), inverted RHR, skin temp stability, Sleep efficiency, and balanced prior day activity load, mapping baseline (0 SD) to 50% radius.",
            summaryPaths = listOf(
                "$.nights[*].in_bed_h",
                "$.nights[*].hrv_ms",
                "$.nights[*].rhr",
                "$.nights[*].skin_temp",
                "$.nights[*].efficiency",
                "$.activity_daily[*].steps",
            ),
            citationKeys = listOf("Plews 2013", "Kellmann 2018"),
        ),
        WidgetPlainMetadata(
            widgetId = "recovery:daytime_restorative_ribbon",
            plainSubtitle = "A 15 minute daytime river separating quiet recharge windows from busy movement and still stress.",
            whatItMeans = "Follows your waking day in 15 minute slices to spot the difference between healthy physical movement and sitting still with a revved up nervous system. When you are walking or exercising, the river stays in the Engaged band instead of crying wolf about stress; High Load only lights up when your body is physically still yet your pulse is up, HRV is down, and finger skin cools.",
            whatMovesIt = "Quiet reading, walks followed by rest, meditation, and calm breaks drop the river into green Restored valleys. Tense meetings, caffeine spikes, deadlines, or illness while seated push it into High Load.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Aggregates waking 15 minute slots of pulse, clean beat RMSSD, finger skin temp, and MET movement: active slots (>= 2.2 MET) map to Engaged, while still slots combine excess HR, ln(HRV) drop, and finger cooling into a 4 to 96 load score.",
            summaryPaths = listOf(
                "$.events[tag=128].hr_bpm",
                "$.events[tag=128].ibi_ms",
                "$.events[tag=70].temps_c",
                "$.events[tag=80].met",
                "$.hourly_hr.hours[*].median",
                "$.activity_profile[*]",
            ),
            citationKeys = listOf("Verkuil 2016", "Kistler 1998", "Shaffer & Ginsberg 2017"),
        ),
        WidgetPlainMetadata(
            widgetId = "recovery:training_quadrant_trail",
            plainSubtitle = "A two week comet trail showing how your 3 day workload and overnight recovery move together.",
            whatItMeans = "Maps where your training block has traveled over the last 14 days across four zones: Primed (fresh with lighter load), Build (working hard and absorbing it), Recover (lighter load while catching up), and Overreach (working hard while vitals sag). Watching the comet trail helps you steer back left before a short dip in Overreach turns into weeks of burnout.",
            whatMovesIt = "Productive training blocks loop smoothly between Build and Primed. Stacking hard days while sleep or recovery slips drags the comet head down and right into Overreach.",
            trustLevel = DataTrustLevel.DERIVED,
            formulaSummary = "Plots causal 28 day MAD scaled z scores of 3 day rolling external activity load (x axis) against overnight autonomic recovery (+0.5 * z(lnRMSSD) - 0.5 * z(RHR), y axis) across all paired days, highlighting the latest 14 day trail.",
            summaryPaths = listOf(
                "$.activity_daily[*].active_kcal",
                "$.activity_daily[*].steps",
                "$.nights[*].hrv_ms",
                "$.nights[*].rhr",
            ),
            citationKeys = listOf("Impellizzeri 2019", "Kellmann 2018"),
        ),
    )

    /** Immutable map of all 51 Batch A widget IDs to their plain-English metadata and provenance. */
    val metadata: Map<String, WidgetPlainMetadata> = entries.associateBy { it.widgetId }

    /**
     * Builds full-history chronological [AllTimeSeriesData] (supporting `7D / 30D / 90D / 1Y / ALL`
     * + average reference + rich [WidgetInspectorRow] details) for any of the 51 Batch A widgets.
     *
     * Returns `null` only when [ctx] holds zero finite observations for that widget.
     */
    fun buildInspectorSeries(widgetId: String, ctx: CardContext): AllTimeSeriesData? {
        val canonicalId = normalizeWidgetId(widgetId)
        return when (canonicalId) {
            // ── Overview (5) ─────────────────────────────────────────────────────
            "overview:today" -> buildOverviewTodaySeries(ctx)
            "overview:vitals" -> buildOverviewVitalsSeries(ctx)
            "overview:digest" -> buildOverviewDigestSeries(ctx)
            "overview:cardio_summary" -> buildOverviewCardioSeries(ctx)
            "overview:device_summary" -> buildOverviewDeviceSeries(ctx)

            // ── Heart (16) ───────────────────────────────────────────────────────
            "heart:live_hr" -> buildHeartLiveHrSeries(ctx)
            "heart:hourly_hr" -> buildHeartHourlyHrSeries(ctx)
            "heart:hr_spread" -> buildHeartHrSpreadSeries(ctx)
            "heart:hr_zones" -> buildHeartHrZonesSeries(ctx)
            "heart:time_domain_hrv" -> buildHeartTimeDomainHrvSeries(ctx)
            "heart:poincare_stress" -> buildHeartPoincareSeries(ctx)
            "heart:lomb_scargle" -> buildHeartLombScargleSeries(ctx)
            "heart:dfa_alpha1" -> buildHeartDfaAlpha1Series(ctx)
            "heart:prsa_dc_ac" -> buildHeartPrsaSeries(ctx)
            "heart:resting_hr" -> buildHeartRestingHrSeries(ctx)
            "heart:nocturnal_dip" -> buildHeartNocturnalDipSeries(ctx)
            "heart:nocturnal_curve" -> buildHeartNocturnalCurveSeries(ctx)
            "heart:vo2max_fitness" -> buildHeartVo2MaxSeries(ctx)
            "heart:vascular_age" -> buildHeartVascularAgeSeries(ctx)
            "heart:nocturnal_hrv_curve" -> buildHeartNocturnalHrvCurveSeries(ctx)
            "heart:aerobic_efficiency" -> buildHeartAerobicEfficiencySeries(ctx)

            // ── Sleep (16) ───────────────────────────────────────────────────────
            "sleep:sleep_duration_need" -> buildSleepDurationNeedSeries(ctx)
            "sleep:sleep_debt" -> buildSleepDebtSeries(ctx)
            "sleep:sleep_duration_spread" -> buildSleepDurationSpreadSeries(ctx)
            "sleep:sleep_naps" -> buildSleepNapsSeries(ctx)
            "sleep:sleep_timing_bars" -> buildSleepTimingBarsSeries(ctx)
            "sleep:sleep_schedule_consistency" -> buildSleepScheduleConsistencySeries(ctx)
            "sleep:sleep_regularity_index" -> buildSleepRegularitySeries(ctx)
            "sleep:sleep_efficiency" -> buildSleepEfficiencySeries(ctx)
            "sleep:sleep_sol_waso" -> buildSleepSolWasoSeries(ctx)
            "sleep:sleep_fragmentation" -> buildSleepFragmentationSeries(ctx)
            "sleep:sleep_architecture_norms" -> buildSleepArchitectureNormsSeries(ctx)
            "sleep:sleep_ultradian_balance" -> buildSleepUltradianBalanceSeries(ctx)
            "sleep:sleep_cycles_rem_latency" -> buildSleepCyclesRemLatencySeries(ctx)
            "sleep:sleep_architecture_stream" -> buildSleepArchitectureStreamSeries(ctx)
            "sleep:sleep_stage_transitions" -> buildSleepStageTransitionsSeries(ctx)
            "sleep:overnight_restlessness" -> buildSleepOvernightRestlessnessSeries(ctx)

            // ── Recovery (14) ────────────────────────────────────────────────────
            "recovery:open_readiness" -> buildRecoveryOpenReadinessSeries(ctx)
            "recovery:hrv_swc_corridor" -> buildRecoveryHrvCorridorSeries(ctx)
            "recovery:hrv_cv_stability" -> buildRecoveryHrvStabilitySeries(ctx)
            "recovery:rhr_baseline_deviation" -> buildRecoveryRhrDeviationSeries(ctx)
            "recovery:autonomic_quadrant" -> buildRecoveryAutonomicQuadrantSeries(ctx)
            "recovery:ewma_acwr" -> buildRecoveryEwmaAcwrSeries(ctx)
            "recovery:foster_monotony_strain" -> buildRecoveryFosterMonotonySeries(ctx)
            "recovery:banister_pmc" -> buildRecoveryBanisterPmcSeries(ctx)
            "recovery:strain_vs_recovery" -> buildRecoveryStrainVsRecoverySeries(ctx)
            "recovery:recovery_streaks" -> buildRecoveryStreaksSeries(ctx)
            "recovery:parasympathetic_rebound" -> buildRecoveryReboundSeries(ctx)
            "recovery:biometric_radar" -> buildRecoveryBiometricRadarSeries(ctx)
            "recovery:daytime_restorative_ribbon" -> buildRecoveryDaytimeRestorativeSeries(ctx)
            "recovery:training_quadrant_trail" -> buildRecoveryTrainingQuadrantTrailSeries(ctx)

            else -> null
        }
    }

    private fun normalizeWidgetId(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed in metadata) return trimmed
        for (candidate in metadata.keys) {
            if (candidate.substringAfter(':') == trimmed) return candidate
        }
        return trimmed
    }

    // ── Shared Clean Extractors (deduped by wake date, filtering <= 0) ──────────────────────────

    private fun primaryNights(summary: Summary): TreeMap<LocalDate, NightRow> {
        val best = TreeMap<LocalDate, Pair<Double, NightRow>>()
        for (night in summary.nights) {
            val wakeStr = summary.wakeYmd(night) ?: night.ymd ?: continue
            val wakeDate = parseStoredLocalDay(wakeStr) ?: continue
            val dur = night.inBedH?.takeIf { it.isFinite() && it > 0.0 && it <= 24.0 }
                ?: night.metrics?.asleepMin?.takeIf { it.isFinite() && it in 1.0..1440.0 }?.div(60.0)
                ?: -1.0
            val prev = best[wakeDate]
            if (prev == null || dur > prev.first) {
                best[wakeDate] = dur to night
            }
        }
        val out = TreeMap<LocalDate, NightRow>()
        for ((d, pair) in best) out[d] = pair.second
        return out
    }

    private fun nightlyHrvPoints(summary: Summary): List<AllTimePoint> =
        primaryNights(summary).entries.mapNotNull { (day, night) ->
            val v = night.hrvMs?.takeIf { it.isFinite() && it in 1.0..500.0 } ?: return@mapNotNull null
            AllTimePoint(day = day.toString(), value = v, label = "${v.roundToInt()} ms")
        }

    private fun nightlyRhrPoints(summary: Summary): List<AllTimePoint> =
        primaryNights(summary).entries.mapNotNull { (day, night) ->
            val v = night.rhr?.takeIf { it.isFinite() && it in 25.0..180.0 } ?: return@mapNotNull null
            AllTimePoint(day = day.toString(), value = v, label = "${v.roundToInt()} bpm")
        }

    private fun dailyStepPoints(summary: Summary): List<AllTimePoint> =
        summary.activityDaily.entries
            .mapNotNull { (rawDay, stat) ->
                val d = parseStoredLocalDay(rawDay) ?: return@mapNotNull null
                val steps = stat.steps?.takeIf { it.isFinite() && it >= 0.0 } ?: return@mapNotNull null
                d to steps
            }
            .sortedBy { it.first }
            .map { (d, steps) ->
                AllTimePoint(
                    day = d.toString(),
                    value = steps,
                    label = String.format(Locale.US, "%,d steps", steps.roundToInt()),
                )
            }

    private fun dailyHrMedianPoints(ctx: CardContext): List<AllTimePoint> {
        val zone = ZoneId.systemDefault()
        val byDay = TreeMap<LocalDate, MutableList<Double>>()
        decodeHourlyHr(ctx.hourlyHrRaw)?.bins?.forEach { bin ->
            val med = bin.median?.takeIf { it.isFinite() && it in 30.0..240.0 } ?: return@forEach
            val d = parseStoredLocalDay(bin.ymd)
                ?: bin.unix.takeIf(::isValidEpochSec)?.let { safeInstantOfEpochSecond(it).atZone(zone).toLocalDate() }
                ?: return@forEach
            byDay.getOrPut(d) { ArrayList() }.add(med)
        }
        if (byDay.isEmpty()) {
            val samples = extractQualityHrSamples(ctx.events, ctx.ringClock, ctx.telemetry, null)
            for (s in samples) {
                val ts = s.unixSec?.takeIf(::isValidEpochSec) ?: continue
                val d = safeInstantOfEpochSecond(ts).atZone(zone).toLocalDate()
                byDay.getOrPut(d) { ArrayList() }.add(s.bpm)
            }
        }
        return byDay.entries.mapNotNull { (d, vals) ->
            val med = exactMedian(vals) ?: return@mapNotNull null
            AllTimePoint(day = d.toString(), value = med, label = "${med.roundToInt()} bpm (${vals.size} samples)")
        }
    }

    private fun latestAnchorDay(ctx: CardContext): String {
        ctx.summary.days.firstOrNull()?.let { return it }
        ctx.summary.device?.synced?.takeIf { parseStoredLocalDay(it) != null }?.let { return it }
        return safeInstantOfEpochSecond(ctx.nowUnix).atZone(ZoneId.systemDefault()).toLocalDate().toString()
    }

    private fun fmt1(v: Double?, unit: String = ""): String {
        if (v == null || !v.isFinite()) return "n/a"
        val s = String.format(Locale.US, "%.1f", v)
        return if (unit.isEmpty()) s else "$s $unit"
    }

    private fun fmt2(v: Double?, unit: String = ""): String {
        if (v == null || !v.isFinite()) return "n/a"
        val s = String.format(Locale.US, "%.2f", v)
        return if (unit.isEmpty()) s else "$s $unit"
    }

    private fun fmtInt(v: Double?, unit: String = ""): String {
        if (v == null || !v.isFinite()) return "n/a"
        val s = String.format(Locale.US, "%,d", v.roundToInt())
        return if (unit.isEmpty()) s else "$s $unit"
    }

    private fun fmtHoursMin(hours: Double?): String {
        if (hours == null || !hours.isFinite() || hours < 0.0) return "n/a"
        val totalMin = (hours * 60.0).roundToInt()
        return "${totalMin / 60}h ${"%02d".format(totalMin % 60)}m"
    }

    private fun fmtMins(minVal: Double?): String {
        if (minVal == null || !minVal.isFinite() || minVal < 0.0) return "n/a"
        val m = minVal.roundToInt()
        return if (m >= 60) "${m / 60}h ${"%02d".format(m % 60)}m" else "${m}m"
    }

    private fun fmtSigned(v: Double?, decimals: Int = 1, unit: String = ""): String {
        if (v == null || !v.isFinite()) return "n/a"
        val clean = if (abs(v) < 1e-9) 0.0 else v
        val sign = if (clean >= 0.0) "+" else "-"
        val num = String.format(Locale.US, "%.${decimals}f", abs(clean))
        return if (unit.isEmpty()) "$sign$num" else "$sign$num $unit"
    }

    // ── Overview Builders (5) ───────────────────────────────────────────────────────────────────

    private fun buildOverviewTodaySeries(ctx: CardContext): AllTimeSeriesData? {
        val s = ctx.summary
        val sleepPts = primaryNights(s).entries.mapNotNull { (day, night) ->
            val h = night.metrics?.asleepMin?.takeIf { it.isFinite() && it > 0.0 }?.div(60.0)
                ?: night.inBedH?.takeIf { it.isFinite() && it in 0.1..24.0 }
                ?: return@mapNotNull null
            AllTimePoint(day = day.toString(), value = h, label = fmtHoursMin(h))
        }
        val stepPts = dailyStepPoints(s)
        val useSleep = sleepPts.isNotEmpty()
        val pts = if (useSleep) sleepPts else stepPts
        if (pts.isEmpty()) return null

        val latestDay = s.days.firstOrNull() ?: pts.last().day
        val latestNight = s.nightForDay(latestDay)
        val latestAct = s.activityDaily[latestDay]
        val rows = listOf(
            WidgetInspectorRow("Latest Day", latestDay),
            WidgetInspectorRow("Time in Bed", fmtHoursMin(latestNight?.inBedH)),
            WidgetInspectorRow(
                "Sleep Efficiency",
                latestNight?.efficiency?.takeIf { it.isFinite() }?.let { "${it.roundToInt()}%" } ?: "n/a",
            ),
            WidgetInspectorRow("Steps", fmtInt(latestAct?.steps)),
            WidgetInspectorRow("Active Calories", Units.fmtCal(latestAct?.activeKcal)),
            WidgetInspectorRow("Detected Workouts", "${s.workoutsOn(latestDay).size}"),
        )
        return AllTimeSeriesData(
            title = if (useSleep) "Today's Summary (Sleep History)" else "Today's Summary (Step History)",
            unit = if (useSleep) "h" else "steps",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildOverviewVitalsSeries(ctx: CardContext): AllTimeSeriesData? {
        val s = ctx.summary
        val hrvPts = nightlyHrvPoints(s)
        val rhrPts = nightlyRhrPoints(s)
        val liveHr = s.vitals.hr?.latest?.takeIf { it.isFinite() && it in 30.0..240.0 }
        val (title, unit, higherBetter, pts) = when {
            hrvPts.isNotEmpty() -> Quad("Vitals Grid (Nightly HRV History)", "ms", true, hrvPts)
            rhrPts.isNotEmpty() -> Quad("Vitals Grid (Resting HR History)", "bpm", false, rhrPts)
            liveHr != null -> Quad(
                "Vitals Grid (Live Pulse)",
                "bpm",
                null,
                listOf(AllTimePoint(day = latestAnchorDay(ctx), value = liveHr, label = "${liveHr.roundToInt()} bpm")),
            )
            else -> return null
        }

        val primaries = primaryNights(s).values.toList()
        val lastNight = primaries.lastOrNull()
        val rows = listOf(
            WidgetInspectorRow(
                "Nightly HRV",
                fmtInt(lastNight?.hrvMs ?: s.vitals.hrv.latest, "ms"),
                s.vitals.hrv.baseline?.takeIf { it.isFinite() }?.let { "Baseline ${it.roundToInt()} ms" },
            ),
            WidgetInspectorRow(
                "Resting Heart Rate",
                fmtInt(lastNight?.rhr ?: s.vitals.rhr.latest ?: liveHr, "bpm"),
                s.vitals.rhr.baseline?.takeIf { it.isFinite() }?.let { "Baseline ${it.roundToInt()} bpm" },
            ),
            WidgetInspectorRow(
                "Nightly Skin Temp",
                lastNight?.skinTemp?.takeIf { it.isFinite() && it > 0.0 }?.let { Units.fmtTempF(it, 1) } ?: "n/a",
            ),
            WidgetInspectorRow(
                "Nightly Blood Oxygen",
                lastNight?.spo2Mean?.takeIf { it.isFinite() && it > 0.0 }?.let { "${fmt1(it)}%" } ?: "n/a",
            ),
        )
        return AllTimeSeriesData(
            title = title,
            unit = unit,
            points = pts,
            higherIsBetter = higherBetter,
            detailRows = rows,
        )
    }

    private fun buildOverviewDigestSeries(ctx: CardContext): AllTimeSeriesData? {
        val s = ctx.summary
        val stepPts = dailyStepPoints(s)
        val sleepPts = primaryNights(s).entries.mapNotNull { (d, n) ->
            val h = n.inBedH?.takeIf { it.isFinite() && it in 0.1..24.0 } ?: return@mapNotNull null
            AllTimePoint(day = d.toString(), value = h, label = fmtHoursMin(h))
        }
        val digestText = s.digest?.trim().orEmpty()
        val (unit, pts) = when {
            stepPts.isNotEmpty() -> "steps" to stepPts
            sleepPts.isNotEmpty() -> "h" to sleepPts
            digestText.isNotEmpty() -> "days" to listOf(
                AllTimePoint(day = latestAnchorDay(ctx), value = max(1, s.days.size).toDouble(), label = "Digest ready"),
            )
            else -> return null
        }
        val rows = listOf(
            WidgetInspectorRow("Latest Digest", digestText.ifEmpty { "Waiting for first full day sync" }),
            WidgetInspectorRow("Recorded Days", "${s.days.size}"),
            WidgetInspectorRow("Recorded Primary Nights", "${primaryNights(s).size}"),
        )
        return AllTimeSeriesData(
            title = "Daily Digest History",
            unit = unit,
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildOverviewCardioSeries(ctx: CardContext): AllTimeSeriesData? {
        val s = ctx.summary
        val vo2 = s.fitness?.vo2max?.takeIf { it.isFinite() && it in 10.0..95.0 }
        val vAge = s.cardio?.vascularAge?.takeIf { it.isFinite() && it in 10.0..120.0 }
        val pwv = s.cardio?.pwvMs?.takeIf { it.isFinite() && it in 2.0..25.0 }
        val rhrPts = nightlyRhrPoints(s)
        if (vo2 == null && vAge == null && pwv == null && rhrPts.isEmpty()) return null

        val anchor = latestAnchorDay(ctx)
        val (title, unit, higherBetter, pts) = when {
            rhrPts.size >= 2 -> Quad("Cardio & Resting HR History", "bpm", false, rhrPts)
            vo2 != null -> Quad(
                "Cardio & VO2max Estimate",
                "mL/kg/min",
                true,
                listOf(AllTimePoint(day = anchor, value = vo2, label = "${fmt1(vo2)} mL/kg/min")),
            )
            vAge != null -> Quad(
                "Vascular Age Estimate",
                "yr",
                false,
                listOf(AllTimePoint(day = anchor, value = vAge, label = "${fmt1(vAge)} yr")),
            )
            else -> Quad(
                "Pulse Wave Velocity Estimate",
                "m/s",
                false,
                listOf(AllTimePoint(day = anchor, value = pwv!!, label = "${fmt1(pwv)} m/s")),
            )
        }
        val cAge = s.cardio?.chronologicalAge ?: s.profile?.age
        val ageDelta = if (vAge != null && cAge != null && cAge.isFinite()) vAge - cAge else null
        val rows = listOf(
            WidgetInspectorRow(
                "Estimated Vascular Age",
                vAge?.let { "${fmt1(it)} yr" } ?: "n/a",
                ageDelta?.let { d -> if (d <= 0.0) "${fmt1(abs(d))} yr younger than age" else "${fmt1(d)} yr older than age" },
            ),
            WidgetInspectorRow("Pulse Wave Velocity", pwv?.let { "${fmt1(it)} m/s" } ?: "n/a"),
            WidgetInspectorRow(
                "Estimated VO2max",
                vo2?.let { "${fmt1(it)} mL/kg/min" } ?: "n/a",
                "Profile and heart rate estimate, not a direct breath gas test",
            ),
            WidgetInspectorRow("Analysed PPG Segments", s.cardio?.segments?.toString() ?: "n/a"),
        )
        return AllTimeSeriesData(
            title = title,
            unit = unit,
            points = pts,
            higherIsBetter = higherBetter,
            detailRows = rows,
        )
    }

    private fun buildOverviewDeviceSeries(ctx: CardContext): AllTimeSeriesData? {
        val zone = ZoneId.systemDefault()
        val batByDay = TreeMap<LocalDate, MutableList<Int>>()
        for (sample in ctx.telemetry.batterySamples) {
            if (sample.pct !in 0..100 || !isValidEpochSec(sample.unixSec)) continue
            val d = safeInstantOfEpochSecond(sample.unixSec).atZone(zone).toLocalDate()
            batByDay.getOrPut(d) { ArrayList() }.add(sample.pct)
        }
        val batPts = batByDay.entries.map { (d, pcts) ->
            val avg = pcts.average()
            AllTimePoint(day = d.toString(), value = avg, label = "${avg.roundToInt()}%")
        }
        val dev = ctx.summary.device
        val fallbackVal = dev?.batteryPct?.takeIf { it in 0..100 }?.toDouble()
            ?: dev?.daysOfData?.takeIf { it.isFinite() && it >= 0.0 }
        val pts = when {
            batPts.isNotEmpty() -> batPts
            fallbackVal != null -> listOf(
                AllTimePoint(
                    day = latestAnchorDay(ctx),
                    value = fallbackVal,
                    label = if (dev?.batteryPct != null) "${dev.batteryPct}%" else "${fmt1(fallbackVal)} days",
                ),
            )
            else -> return null
        }
        val latestMv = ctx.telemetry.batterySamples.lastOrNull { (it.voltageMv ?: 0) > 0 }?.voltageMv
        val syncedLabel = listOfNotNull(dev?.synced, dev?.syncedHm).joinToString(" ").ifBlank { "n/a" }
        val rows = listOf(
            WidgetInspectorRow("Serial", dev?.serial ?: "n/a"),
            WidgetInspectorRow("Firmware", dev?.firmware ?: "n/a"),
            WidgetInspectorRow(
                "Battery Level",
                dev?.batteryPct?.let { "$it%" } ?: ctx.telemetry.batterySamples.lastOrNull()?.let { "${it.pct}%" } ?: "n/a",
                latestMv?.let { "$it mV cell voltage" },
            ),
            WidgetInspectorRow("Last Synced", syncedLabel),
            WidgetInspectorRow("Days of Stored Data", fmt1(dev?.daysOfData)),
            WidgetInspectorRow("Stored Nights", dev?.nights?.toString() ?: "${ctx.summary.nights.size}"),
        )
        return AllTimeSeriesData(
            title = if (batPts.isNotEmpty() || dev?.batteryPct != null) "Ring Battery History" else "Ring Stored History",
            unit = if (batPts.isNotEmpty() || dev?.batteryPct != null) "%" else "days",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    // ── Heart Builders (16) ─────────────────────────────────────────────────────────────────────

    private fun buildHeartLiveHrSeries(ctx: CardContext): AllTimeSeriesData? {
        val data = computeLiveHeartRate(ctx)
        val dailyPts = dailyHrMedianPoints(ctx)
        val anchor = latestAnchorDay(ctx)
        val pts = when {
            dailyPts.size >= 2 -> dailyPts
            data.recentTrace.isNotEmpty() -> data.recentTrace.mapIndexed { idx, bpm ->
                AllTimePoint(
                    day = if (data.recentTrace.size == 1) anchor else "$anchor #${idx + 1}",
                    value = bpm,
                    label = "${bpm.roundToInt()} bpm",
                )
            }
            data.latestBpm != null -> listOf(
                AllTimePoint(day = anchor, value = data.latestBpm, label = "${data.latestBpm.roundToInt()} bpm"),
            )
            else -> return null
        }
        val rows = listOf(
            WidgetInspectorRow("Latest Pulse", fmtInt(data.latestBpm, "bpm"), data.rangeBand),
            WidgetInspectorRow("Beats Logged Today", String.format(Locale.US, "%,d", data.beatsToday)),
            WidgetInspectorRow("Recent Median", fmtInt(data.recentMedianBpm, "bpm")),
            WidgetInspectorRow(
                "Recent Range",
                if (data.recentMinBpm != null && data.recentMaxBpm != null) {
                    "${data.recentMinBpm.roundToInt()} to ${data.recentMaxBpm.roundToInt()} bpm"
                } else "n/a",
            ),
            WidgetInspectorRow("Clean Readings", "${data.readingCount}"),
        )
        return AllTimeSeriesData(
            title = if (dailyPts.size >= 2) "Daily Median Pulse History" else "Recent Live Pulse Readings",
            unit = "bpm",
            points = pts,
            higherIsBetter = null,
            detailRows = rows,
        )
    }

    private fun buildHeartHourlyHrSeries(ctx: CardContext): AllTimeSeriesData? {
        val payload = decodeHourlyHr(ctx.hourlyHrRaw)
        val showcase = buildHourlyHrShowcase(payload)
        val dailyPts = dailyHrMedianPoints(ctx)
        val hourlyPts = showcase.recentBins.mapNotNull { bin ->
            val med = bin.median?.takeIf { it.isFinite() && it in 30.0..240.0 } ?: return@mapNotNull null
            val dayPart = bin.ymd.ifBlank { latestAnchorDay(ctx) }
            AllTimePoint(
                day = "$dayPart ${"%02d:00".format(bin.hour.coerceIn(0, 23))}",
                value = med,
                label = "${med.roundToInt()} bpm (${bin.beats} beats)",
            )
        }
        val pts = when {
            dailyPts.size >= 2 -> dailyPts
            hourlyPts.isNotEmpty() -> hourlyPts
            else -> return null
        }
        val rows = listOf(
            WidgetInspectorRow("Overall Median", fmtInt(showcase.overallMedian, "bpm")),
            WidgetInspectorRow(
                "Observed Span",
                if (showcase.overallMin != null && showcase.overallMax != null) {
                    "${showcase.overallMin.roundToInt()} to ${showcase.overallMax.roundToInt()} bpm"
                } else "n/a",
            ),
            WidgetInspectorRow("Typical Peak Hour", showcase.peakHour?.let { "%02d:00".format(it) } ?: "n/a"),
            WidgetInspectorRow("Typical Lowest Hour", showcase.lowestHour?.let { "%02d:00".format(it) } ?: "n/a"),
            WidgetInspectorRow("Total Logged Beats", String.format(Locale.US, "%,d", showcase.totalBeats)),
            WidgetInspectorRow("Observed Hourly Bins", "${showcase.observedBinCount} across ${showcase.observedDayCount}d"),
        )
        return AllTimeSeriesData(
            title = if (dailyPts.size >= 2) "Hourly Heart Rate (Daily Medians)" else "Hourly Heart Rate Curve",
            unit = "bpm",
            points = pts,
            higherIsBetter = null,
            detailRows = rows,
        )
    }

    private fun buildHeartHrSpreadSeries(ctx: CardContext): AllTimeSeriesData? {
        val dist = computeHrDistribution(ctx)
        if (dist.sampleCount == 0) return null
        val dailyPts = dailyHrMedianPoints(ctx)
        val binPts = dist.bins.filter { it.count > 0 }.map { bin ->
            AllTimePoint(
                day = "${bin.startBpm} to ${bin.endBpm} bpm",
                value = bin.sharePct,
                label = "${fmt1(bin.sharePct)}% (${bin.count} samples)",
            )
        }
        val useDaily = dailyPts.size >= 2
        val pts = when {
            useDaily -> dailyPts
            binPts.isNotEmpty() -> binPts
            dist.medianBpm != null -> listOf(AllTimePoint(latestAnchorDay(ctx), dist.medianBpm, "${dist.medianBpm.roundToInt()} bpm"))
            else -> return null
        }
        val rows = listOf(
            WidgetInspectorRow("Median Pulse", fmtInt(dist.medianBpm, "bpm")),
            WidgetInspectorRow("Mean Pulse", fmt1(dist.meanBpm, "bpm")),
            WidgetInspectorRow(
                "Middle 50% (P25 to P75)",
                if (dist.p25Bpm != null && dist.p75Bpm != null) {
                    "${dist.p25Bpm.roundToInt()} to ${dist.p75Bpm.roundToInt()} bpm (IQR ${dist.iqrBpm?.roundToInt() ?: 0})"
                } else "n/a",
            ),
            WidgetInspectorRow(
                "P10 to P90 Span",
                if (dist.p10Bpm != null && dist.p90Bpm != null) {
                    "${dist.p10Bpm.roundToInt()} to ${dist.p90Bpm.roundToInt()} bpm"
                } else "n/a",
            ),
            WidgetInspectorRow(
                "Most Frequent Bucket",
                dist.modeBin?.let { "${it.startBpm} to ${it.endBpm} bpm (${fmt1(it.sharePct)}%)" } ?: "n/a",
            ),
            WidgetInspectorRow("Clean Pulse Samples", String.format(Locale.US, "%,d", dist.sampleCount)),
        )
        return AllTimeSeriesData(
            title = if (useDaily) "Daytime HR Spread (Daily Medians)" else "Daytime HR Bucket Share",
            unit = if (useDaily) "bpm" else "%",
            points = pts,
            higherIsBetter = null,
            detailRows = rows,
        )
    }

    private fun buildHeartHrZonesSeries(ctx: CardContext): AllTimeSeriesData? {
        val zones = computeHrZones(ctx)
        if (zones.sampleCount == 0) return null
        val z1Floor = zones.zones.getOrNull(1)?.minBpm ?: (zones.estimatedHrMax * 0.50)

        val zone = ZoneId.systemDefault()
        val byDay = TreeMap<LocalDate, MutableList<Double>>()
        decodeHourlyHr(ctx.hourlyHrRaw)?.bins?.forEach { bin ->
            val med = bin.median?.takeIf { it.isFinite() && it in 30.0..240.0 } ?: return@forEach
            val d = parseStoredLocalDay(bin.ymd) ?: return@forEach
            byDay.getOrPut(d) { ArrayList() }.add(med)
        }
        if (byDay.isEmpty()) {
            for (s in extractQualityHrSamples(ctx.events, ctx.ringClock, ctx.telemetry, null)) {
                val ts = s.unixSec?.takeIf(::isValidEpochSec) ?: continue
                val d = safeInstantOfEpochSecond(ts).atZone(zone).toLocalDate()
                byDay.getOrPut(d) { ArrayList() }.add(s.bpm)
            }
        }
        val dailyActiveSharePts = byDay.entries.map { (d, bpms) ->
            val share = 100.0 * bpms.count { it >= z1Floor } / max(1, bpms.size).toDouble()
            AllTimePoint(day = d.toString(), value = share, label = "${share.roundToInt()}% Z1+")
        }
        val slicePts = zones.zones.map { z ->
            AllTimePoint(day = "${z.code} (${z.label})", value = z.sharePct, label = "${fmt1(z.sharePct)}% (${z.count})")
        }
        val pts = if (dailyActiveSharePts.size >= 2) dailyActiveSharePts else slicePts
        val rows = buildList {
            add(WidgetInspectorRow("Estimated Max HR", "${zones.estimatedHrMax.roundToInt()} bpm", "Tanaka 2001 age formula"))
            add(WidgetInspectorRow("Zone Method", zones.method.label, zones.restingHrUsed?.let { "RHR ${it.roundToInt()} bpm" }))
            add(WidgetInspectorRow("Active Zones (Z1+)", "${fmt1(zones.activeZoneSharePct)}%"))
            add(WidgetInspectorRow("Aerobic Zones (Z2+)", "${fmt1(zones.aerobicPlusSharePct)}%"))
            add(WidgetInspectorRow("Peak Logged Pulse", fmtInt(zones.peakBpm, "bpm")))
            for (z in zones.zones) {
                add(WidgetInspectorRow("${z.code} ${z.label}", "${fmt1(z.sharePct)}%", "${z.count} readings"))
            }
        }
        return AllTimeSeriesData(
            title = if (dailyActiveSharePts.size >= 2) "Daily Active HR Zone Share (Z1+)" else "Heart Rate Zone Distribution",
            unit = "%",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildHeartTimeDomainHrvSeries(ctx: CardContext): AllTimeSeriesData? {
        val td = computeTimeDomainHrv(ctx)
        val nightlyPts = nightlyHrvPoints(ctx.summary)
        val beatSeries = extractBeatSeries(ctx.events, ctx.ringClock, ctx.telemetry.ibiMs)
        val rollingBeatPts = buildRollingBeatRmssdPoints(beatSeries.beats, latestAnchorDay(ctx))
        val pts = when {
            nightlyPts.size >= 2 -> nightlyPts
            rollingBeatPts.isNotEmpty() -> rollingBeatPts
            td.rmssdMs != null -> listOf(AllTimePoint(latestAnchorDay(ctx), td.rmssdMs, "${fmt1(td.rmssdMs)} ms"))
            nightlyPts.isNotEmpty() -> nightlyPts
            else -> return null
        }
        val rows = listOf(
            WidgetInspectorRow("HRV Triangular Index (HTI)", fmt1(td.triangularIndex)),
            WidgetInspectorRow("Short Term RMSSD", fmt1(td.rmssdMs, "ms")),
            WidgetInspectorRow("Overall Spread (SDNN)", fmt1(td.sdnnMs, "ms")),
            WidgetInspectorRow("Beats Varying > 50 ms (pNN50)", td.pnn50Pct?.let { "${fmt1(it)}%" } ?: "n/a"),
            WidgetInspectorRow("Triangle Base Width (TINN)", fmtInt(td.tinnMs, "ms")),
            WidgetInspectorRow("Mean Beat Interval", fmtInt(td.meanNnMs, "ms")),
            WidgetInspectorRow("Valid Beats / Pairs", "${td.beatCount} beats (${td.validPairCount} pairs)"),
        )
        return AllTimeSeriesData(
            title = if (nightlyPts.size >= 2) "HRV History (Nightly RMSSD)" else "Beat Window RMSSD Trace",
            unit = "ms",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildHeartPoincareSeries(ctx: CardContext): AllTimeSeriesData? {
        val card = computeCardiologyHrv(ctx.telemetry.ibiMs)
        val nightlyPts = nightlyHrvPoints(ctx.summary)
        val beatSeries = extractBeatSeries(ctx.events, ctx.ringClock, ctx.telemetry.ibiMs)
        val rollingPts = buildRollingBeatRmssdPoints(beatSeries.beats, latestAnchorDay(ctx))
        val pts = when {
            nightlyPts.size >= 2 -> nightlyPts
            rollingPts.isNotEmpty() -> rollingPts
            card.sd1Ms != null -> listOf(AllTimePoint(latestAnchorDay(ctx), card.sd1Ms, "SD1 ${fmt1(card.sd1Ms)} ms"))
            nightlyPts.isNotEmpty() -> nightlyPts
            else -> return null
        }
        val rows = listOf(
            WidgetInspectorRow("Baevsky Stress Index", fmtInt(card.baevskyStressIndex), card.stressZone),
            WidgetInspectorRow("Beat to Beat Width (SD1)", fmt1(card.sd1Ms, "ms")),
            WidgetInspectorRow("Longer Wave Length (SD2)", fmt1(card.sd2Ms, "ms")),
            WidgetInspectorRow("SD2 / SD1 Ratio", fmt2(card.sd2OverSd1)),
            WidgetInspectorRow("RMSSD", fmt1(card.rmssdMs, "ms")),
            WidgetInspectorRow("Valid Beat Pairs", "${card.validPairCount} (${card.beatCount} beats)"),
        )
        return AllTimeSeriesData(
            title = if (nightlyPts.size >= 2) "Poincare & HRV History" else "Short Term Beat Spread Trace",
            unit = "ms",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildHeartLombScargleSeries(ctx: CardContext): AllTimeSeriesData? {
        val ls = computeLombScargleHrv(ctx)
        val nightlyPts = nightlyHrvPoints(ctx.summary)
        val specPts = ls.spectrum
            .filterIndexed { idx, _ -> idx % 4 == 0 }
            .map { bin ->
                AllTimePoint(
                    day = String.format(Locale.US, "%.2f Hz", bin.freqHz),
                    value = bin.psdMs2PerHz,
                    label = "${fmtInt(bin.psdMs2PerHz)} ms2/Hz",
                )
            }
        val useNightly = nightlyPts.size >= 2
        val pts = when {
            useNightly -> nightlyPts
            specPts.isNotEmpty() -> specPts
            nightlyPts.isNotEmpty() -> nightlyPts
            else -> return null
        }
        val rows = listOf(
            WidgetInspectorRow("LF / HF Balance Ratio", fmt2(ls.lfHfRatio), ls.balanceLabel),
            WidgetInspectorRow("Fast Breathing Wave (HFnu)", ls.hfNuPct?.let { "${fmt1(it)}%" } ?: "n/a"),
            WidgetInspectorRow("Slow Pressure Wave (LFnu)", ls.lfNuPct?.let { "${fmt1(it)}%" } ?: "n/a"),
            WidgetInspectorRow("HF Band Power", fmtInt(ls.hfPowerMs2, "ms2"), ls.peakHfHz?.let { "Peak ${fmt2(it, "Hz")}" }),
            WidgetInspectorRow("LF Band Power", fmtInt(ls.lfPowerMs2, "ms2"), ls.peakLfHz?.let { "Peak ${fmt2(it, "Hz")}" }),
            WidgetInspectorRow("Analysed Cluster", "${ls.beatCount} beats across ${fmtInt(ls.spanSeconds, "s")}"),
        )
        return AllTimeSeriesData(
            title = if (useNightly) "Autonomic Spectrum (Nightly HRV History)" else "Lomb-Scargle Power Spectrum",
            unit = if (useNightly) "ms" else "ms2/Hz",
            points = pts,
            higherIsBetter = if (useNightly) true else null,
            detailRows = rows,
        )
    }

    private fun buildHeartDfaAlpha1Series(ctx: CardContext): AllTimeSeriesData? {
        val dfa = computeDfaAlpha1(ctx)
        val nightlyPts = nightlyHrvPoints(ctx.summary)
        val scalePts = dfa.scales.map { s ->
            AllTimePoint(day = "Box ${s.boxSize} beats", value = s.fluctuation, label = "${fmt1(s.fluctuation)} ms")
        }
        val useNightly = nightlyPts.size >= 2
        val pts = when {
            useNightly -> nightlyPts
            scalePts.isNotEmpty() -> scalePts
            dfa.alpha1 != null -> listOf(AllTimePoint(latestAnchorDay(ctx), dfa.alpha1, "alpha1 ${fmt2(dfa.alpha1)}"))
            nightlyPts.isNotEmpty() -> nightlyPts
            else -> return null
        }
        val rows = listOf(
            WidgetInspectorRow("Fractal Slope (DFA Alpha1)", fmt2(dfa.alpha1), dfa.regime),
            WidgetInspectorRow("Log Scale Fit Quality (R2)", fmt2(dfa.rSquared)),
            WidgetInspectorRow("Clean 16+ Beat Bursts", "${dfa.runCount}"),
            WidgetInspectorRow("Pooled Contiguous Beats", "${dfa.pooledBeats}"),
        )
        return AllTimeSeriesData(
            title = if (useNightly) "Fractal DFA & Nightly HRV History" else "DFA Fluctuation Across Beat Windows",
            unit = "ms",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildHeartPrsaSeries(ctx: CardContext): AllTimeSeriesData? {
        val prsa = computePrsaCapacity(ctx)
        val nightlyPts = nightlyHrvPoints(ctx.summary)
        val wavePts = prsa.waveform.mapNotNull { w ->
            val v = w.decelDeltaMs ?: return@mapNotNull null
            AllTimePoint(day = "Beat ${if (w.beatOffset >= 0) "+${w.beatOffset}" else "${w.beatOffset}"}", value = v, label = "${fmtSigned(v, 1, "ms")}")
        }
        val useNightly = nightlyPts.size >= 2
        val pts = when {
            useNightly -> nightlyPts
            wavePts.isNotEmpty() -> wavePts
            prsa.decelerationCapacityMs != null -> listOf(
                AllTimePoint(latestAnchorDay(ctx), prsa.decelerationCapacityMs, "DC ${fmt1(prsa.decelerationCapacityMs, "ms")}"),
            )
            nightlyPts.isNotEmpty() -> nightlyPts
            else -> return null
        }
        val rows = listOf(
            WidgetInspectorRow("Braking Capacity (DC)", prsa.decelerationCapacityMs?.let { "+${fmt1(it, "ms")}" } ?: "n/a", prsa.vagalBand),
            WidgetInspectorRow("Speeding Capacity (AC)", fmt1(prsa.accelerationCapacityMs, "ms")),
            WidgetInspectorRow("Braking vs Speeding (DC/|AC|)", fmt2(prsa.dcAcRatio)),
            WidgetInspectorRow("Slowing / Speeding Anchors", "${prsa.decelerationAnchorCount} / ${prsa.accelerationAnchorCount}"),
            WidgetInspectorRow("Contiguous Beats Analysed", "${prsa.beatCount}"),
        )
        return AllTimeSeriesData(
            title = if (useNightly) "Vagal Braking & Nightly HRV History" else "PRSA Braking Waveform",
            unit = "ms",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildHeartRestingHrSeries(ctx: CardContext): AllTimeSeriesData? {
        val rhr = computeRestingHrHistory(ctx.summary)
        if (rhr.allPoints.isEmpty()) return null
        val pts = rhr.allPoints.map { p ->
            AllTimePoint(day = p.date, value = p.rhrBpm, label = "${p.rhrBpm.roundToInt()} bpm")
        }
        val rows = listOf(
            WidgetInspectorRow("Latest Sleeping Low", fmtInt(rhr.latestRhrBpm, "bpm")),
            WidgetInspectorRow("All Time Median", fmtInt(rhr.medianRhrBpm, "bpm")),
            WidgetInspectorRow(
                "All Time Range",
                if (rhr.minRhrBpm != null && rhr.maxRhrBpm != null) {
                    "${rhr.minRhrBpm.roundToInt()} to ${rhr.maxRhrBpm.roundToInt()} bpm"
                } else "n/a",
            ),
            WidgetInspectorRow("7 Night Mean", fmt1(rhr.recent7dMeanBpm, "bpm")),
            WidgetInspectorRow("30 Day Drift", fmtSigned(rhr.slopeBpmPer30d, 1, "bpm/30d")),
            WidgetInspectorRow(
                "NHANES Adult Standing",
                rhr.nhanesPercentile?.let { "p${it.roundToInt()} (${rhr.normBracket.sexLabel} ${rhr.normBracket.ageGroupLabel})" } ?: "n/a",
            ),
        )
        return AllTimeSeriesData(
            title = "Resting Heart Rate All Time",
            unit = "bpm",
            points = pts,
            higherIsBetter = false,
            detailRows = rows,
        )
    }

    private fun buildHeartNocturnalDipSeries(ctx: CardContext): AllTimeSeriesData? {
        val dip = computeNocturnalHrDip(ctx)
        if (dip.allPairs.isEmpty()) return null
        val pts = dip.allPairs.map { p ->
            AllTimePoint(
                day = p.date,
                value = p.dipPct,
                label = "Day ${p.daytimeHrBpm.roundToInt()} -> Sleep ${p.sleepingHrBpm.roundToInt()} bpm",
            )
        }
        val rows = listOf(
            WidgetInspectorRow("Mean Overnight Dip", dip.meanDipPct?.let { "${fmt1(it)}%" } ?: "n/a", dip.dipPattern),
            WidgetInspectorRow("Latest Overnight Dip", dip.latestDipPct?.let { "${fmt1(it)}%" } ?: "n/a"),
            WidgetInspectorRow("Average Daytime Pulse", fmtInt(dip.meanDaytimeBpm, "bpm")),
            WidgetInspectorRow("Average Sleeping Pulse", fmtInt(dip.meanSleepingBpm, "bpm")),
            WidgetInspectorRow("Average Overnight Drop", fmt1(dip.meanDropBpm, "bpm")),
            WidgetInspectorRow(
                "Matched Day and Night Pairs",
                "${dip.pairCount}",
                if (dip.isDateMatched) "Exact calendar date pairs" else "Aggregate fallback until dates overlap",
            ),
        )
        return AllTimeSeriesData(
            title = "Nocturnal HR Dip All Time",
            unit = "%",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildHeartNocturnalCurveSeries(ctx: CardContext): AllTimeSeriesData? {
        val curve = computeNocturnalHrCurve(ctx.summary)
        if (curve.nightCount == 0) return null
        val multiNight = curve.allNadirPoints.size >= 2
        val pts = if (multiNight) {
            curve.allNadirPoints.map { (day, nadirPct) ->
                AllTimePoint(day = day, value = nadirPct, label = "Lowest HR at ${nadirPct.roundToInt()}% of sleep")
            }
        } else {
            curve.curvePoints.map { cp ->
                AllTimePoint(day = "${cp.progressPct.roundToInt()}% sleep", value = cp.latestBpm, label = "${cp.latestBpm.roundToInt()} bpm")
            }
        }
        if (pts.isEmpty()) return null
        val halfShift = if (curve.firstHalfMeanBpm != null && curve.secondHalfMeanBpm != null) {
            curve.secondHalfMeanBpm - curve.firstHalfMeanBpm
        } else null
        val rows = listOf(
            WidgetInspectorRow("Latest Lowest HR Time", curve.nadirClockLabel ?: "n/a", curve.latestDate),
            WidgetInspectorRow("Latest Lowest HR", fmtInt(curve.nadirBpm, "bpm")),
            WidgetInspectorRow("Night Progress at Low", curve.nadirProgressPct?.let { "${it.roundToInt()}% into sleep" } ?: "n/a"),
            WidgetInspectorRow("Curve Shape", curve.shape ?: "n/a"),
            WidgetInspectorRow("2nd Half vs 1st Half", fmtSigned(halfShift, 1, "bpm")),
            WidgetInspectorRow("Median Low Timing", curve.medianNadirProgressPct?.let { "${it.roundToInt()}% across ${curve.nightCount} nights" } ?: "n/a"),
        )
        return AllTimeSeriesData(
            title = if (multiNight) "Lowest HR Timing Across Sleep (%)" else "Latest Overnight HR Curve",
            unit = if (multiNight) "%" else "bpm",
            points = pts,
            higherIsBetter = false,
            detailRows = rows,
        )
    }

    private fun buildHeartVo2MaxSeries(ctx: CardContext): AllTimeSeriesData? {
        val vo2 = computeVo2MaxFitness(ctx.summary)
        val v = vo2.vo2Max ?: return null
        val pts = listOf(
            AllTimePoint(
                day = latestAnchorDay(ctx),
                value = v,
                label = "${fmt1(v)} mL/kg/min (${vo2.tier ?: "estimated"})",
            ),
        )
        val rows = listOf(
            WidgetInspectorRow(
                "Estimated VO2max",
                "${fmt1(v)} mL/kg/min",
                "Non exercise profile and heart rate estimate",
            ),
            WidgetInspectorRow(
                "FRIEND Registry Standing",
                vo2.percentile?.let { "p${it.roundToInt()} (${vo2.tier ?: "n/a"})" } ?: "n/a",
                "${vo2.bracket.sexLabel} age ${vo2.bracket.decadeLabel}",
            ),
            WidgetInspectorRow("Peer Median (P50)", "${fmt1(vo2.bracket.p50)} mL/kg/min"),
            WidgetInspectorRow("Peak Aerobic Capacity", fmt1(vo2.maxMets, "METs")),
        )
        return AllTimeSeriesData(
            title = "VO2max Fitness Estimate",
            unit = "mL/kg/min",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildHeartVascularAgeSeries(ctx: CardContext): AllTimeSeriesData? {
        val vasc = computeVascularAgeSummary(ctx.summary)
        val primaryVal = vasc.vascularAgeYears ?: vasc.pwvMs ?: return null
        val isAge = vasc.vascularAgeYears != null
        val pts = listOf(
            AllTimePoint(
                day = latestAnchorDay(ctx),
                value = primaryVal,
                label = if (isAge) "${fmt1(primaryVal)} yr" else "${fmt1(primaryVal)} m/s",
            ),
        )
        val gapNote = vasc.ageGapYears?.let { g ->
            if (g <= 0.0) "${fmt1(abs(g))} yr younger than chronological age"
            else "${fmt1(g)} yr older than chronological age"
        }
        val rows = listOf(
            WidgetInspectorRow("Estimated Vascular Age", vasc.vascularAgeYears?.let { "${fmt1(it)} yr" } ?: "n/a", gapNote),
            WidgetInspectorRow("Chronological Age", vasc.chronologicalAgeYears?.let { "${fmt1(it)} yr" } ?: "n/a"),
            WidgetInspectorRow("Pulse Wave Velocity", vasc.pwvMs?.let { "${fmt1(it)} m/s" } ?: "n/a", vasc.pwvStanding),
            WidgetInspectorRow(
                "Healthy Age Norm (EHJ 2010)",
                vasc.ageNorm?.let { "${fmt1(it.medianMs)} m/s median (${fmt1(it.p10Ms)} to ${fmt1(it.p90Ms)})" } ?: "n/a",
            ),
            WidgetInspectorRow("Analysed PPG Segments", vasc.segments?.toString() ?: "n/a"),
        )
        return AllTimeSeriesData(
            title = if (isAge) "Estimated Vascular Age" else "Estimated Pulse Wave Velocity",
            unit = if (isAge) "yr" else "m/s",
            points = pts,
            higherIsBetter = false,
            detailRows = rows,
        )
    }

    private fun buildHeartNocturnalHrvCurveSeries(ctx: CardContext): AllTimeSeriesData? {
        val curve = computeNocturnalHrvCurve(ctx.summary)
        if (curve.qualifyingNightCount == 0) return null
        val multi = curve.allNightMeans.size >= 2
        val pts = if (multi) {
            curve.allNightMeans.map { (day, meanMs) ->
                AllTimePoint(day = day, value = meanMs, label = "${meanMs.roundToInt()} ms curve mean")
            }
        } else {
            curve.points.map { gp ->
                AllTimePoint(day = gp.clockLabel, value = gp.latestMs, label = "${gp.latestMs.roundToInt()} ms")
            }
        }
        if (pts.isEmpty()) return null
        val rows = listOf(
            WidgetInspectorRow("Latest Overnight Mean", fmtInt(curve.meanHrvMs, "ms"), curve.pattern?.label),
            WidgetInspectorRow("Latest Peak HRV", fmtInt(curve.peakHrvMs, "ms"), curve.peakClockLabel?.let { "At $it" }),
            WidgetInspectorRow("First Half Mean", fmtInt(curve.firstHalfMeanMs, "ms")),
            WidgetInspectorRow("Second Half Mean", fmtInt(curve.secondHalfMeanMs, "ms")),
            WidgetInspectorRow("Overnight Slope", fmtSigned(curve.overnightSlopeMsPerHr, 1, "ms/h")),
            WidgetInspectorRow("vs 14 Night Median", fmtSigned(curve.vsEnvelopeMedianMs, 0, "ms")),
        )
        return AllTimeSeriesData(
            title = if (multi) "Overnight HRV Curve Mean All Time" else "Latest Overnight HRV Curve",
            unit = "ms",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildHeartAerobicEfficiencySeries(ctx: CardContext): AllTimeSeriesData? {
        val eff = computeAerobicEfficiency(ctx)
        if (eff.points.isEmpty()) return null
        val pts = eff.points.map { p ->
            AllTimePoint(
                day = p.date,
                value = p.cei,
                label = "${p.cei.roundToInt()} ${eff.unitLabel} (wake ${p.wakingHrBpm.roundToInt()} / RHR ${p.rhrBpm.roundToInt()} bpm)",
            )
        }
        val rows = listOf(
            WidgetInspectorRow("Latest Efficiency", fmtInt(eff.latestCei, eff.unitLabel)),
            WidgetInspectorRow("7 Day Median", fmtInt(eff.recent7dCei, eff.unitLabel)),
            WidgetInspectorRow("30 Day Baseline", fmtInt(eff.baseline30dCei, eff.unitLabel)),
            WidgetInspectorRow("vs 30 Day Baseline", eff.deltaVs30dPct?.let { "${fmtSigned(it, 1)}%" } ?: "n/a"),
            WidgetInspectorRow("28 Day Monthly Trend", eff.slope28dPctPerMonth?.let { "${fmtSigned(it, 1)}%/mo" } ?: "n/a"),
            WidgetInspectorRow(
                "7 Day Waking vs Resting HR",
                if (eff.meanWakingHrBpm != null && eff.meanRhrBpm != null) {
                    "${eff.meanWakingHrBpm.roundToInt()} bpm waking vs ${eff.meanRhrBpm.roundToInt()} bpm RHR"
                } else "n/a",
            ),
        )
        return AllTimeSeriesData(
            title = "Aerobic Efficiency All Time",
            unit = eff.unitLabel,
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildRollingBeatRmssdPoints(
        beats: List<md.thomas.openoura.cards.heart.BeatPoint>,
        anchorDay: String,
    ): List<AllTimePoint> {
        if (beats.size < 16) return emptyList()
        val window = 25
        val step = max(10, beats.size / 40)
        val out = ArrayList<AllTimePoint>()
        var idx = window
        var winNum = 1
        while (idx <= beats.size) {
            var sumSq = 0.0
            var pairs = 0
            for (i in (idx - window + 1) until idx) {
                val prev = beats[i - 1].ibiMs
                val curr = beats[i].ibiMs
                if (abs(curr - prev) / prev <= 0.20) {
                    val d = curr - prev
                    sumSq += d * d
                    pairs++
                }
            }
            if (pairs >= 6) {
                val rmssd = sqrt(sumSq / pairs.toDouble())
                if (rmssd.isFinite()) {
                    out.add(AllTimePoint(day = "$anchorDay w${winNum++}", value = rmssd, label = "${fmt1(rmssd)} ms"))
                }
            }
            idx += step
        }
        return out
    }

    // ── Sleep Builders (16) ─────────────────────────────────────────────────────────────────────

    private fun buildSleepDurationNeedSeries(ctx: CardContext): AllTimeSeriesData? {
        val res = computeSleepDurationNeed(ctx.summary)
        if (res.allDays.isEmpty()) return null
        val pts = res.allDays.map { d ->
            AllTimePoint(
                day = d.date,
                value = d.hours,
                label = "${fmtHoursMin(d.hours)} (${fmtSigned(d.gapMin, 0, "m")} vs need)",
            )
        }
        val rows = listOf(
            WidgetInspectorRow("14 Day Average Sleep", fmtHoursMin(res.meanHours)),
            WidgetInspectorRow("Personal Sleep Need", fmtHoursMin(res.needHours), "Source: ${res.needSource}"),
            WidgetInspectorRow("Average Gap vs Need", fmtSigned(res.meanGapMin, 0, "min")),
            WidgetInspectorRow("14d Nights Meeting Floor", "${res.nightsMeetingFloor} / ${res.days.size}"),
            WidgetInspectorRow("Total Recorded Sleep Days", "${res.totalObservedDays}", "Basis: ${res.basis}"),
        )
        return AllTimeSeriesData(
            title = "Sleep Duration vs Need All Time",
            unit = "h",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildSleepDebtSeries(ctx: CardContext): AllTimeSeriesData? {
        val res = computeSleepDebtCard(ctx.summary)
        val cumPts = res.days.mapNotNull { d ->
            val v = d.cumulativeDebtMin ?: d.shortfallMin?.coerceAtLeast(0.0) ?: return@mapNotNull null
            AllTimePoint(day = d.date, value = v / 60.0, label = fmtMins(v))
        }
        val pts = when {
            cumPts.isNotEmpty() -> cumPts
            res.debtMin != null -> listOf(AllTimePoint(latestAnchorDay(ctx), res.debtMin / 60.0, fmtMins(res.debtMin)))
            else -> return null
        }
        val rows = listOf(
            WidgetInspectorRow("Current 14 Day Debt", fmtMins(res.debtMin), res.debtState?.let { "Level: $it" }),
            WidgetInspectorRow(
                "Last Night Balance",
                res.recentShortfallMin?.let { sf ->
                    if (sf > 0.5) "${fmtMins(sf)} short of need"
                    else if (sf < -0.5) "${fmtMins(abs(sf))} above need"
                    else "Right on target"
                } ?: "n/a",
            ),
            WidgetInspectorRow("Personal Sleep Need", fmtHoursMin(res.needHours)),
            WidgetInspectorRow("Estimated Recovery Pace", res.recoveryDaysEstimate?.let { if (it == 0) "Clear now" else "About $it full nights" } ?: "n/a"),
            WidgetInspectorRow("7 Night Payback Option", res.extraMinPerNight7d?.let { "+${fmtMins(it)} per night" } ?: "n/a"),
        )
        return AllTimeSeriesData(
            title = "Rolling 14 Day Sleep Debt",
            unit = "h",
            points = pts,
            higherIsBetter = false,
            detailRows = rows,
        )
    }

    private fun buildSleepDurationSpreadSeries(ctx: CardContext): AllTimeSeriesData? {
        val res = computeDurationSpread(ctx.summary)
        val durRes = computeSleepDurationNeed(ctx.summary)
        val mainPts = primaryNights(ctx.summary).entries.mapNotNull { (day, night) ->
            val h = night.metrics?.asleepMin?.takeIf { it.isFinite() && it >= 60.0 }?.div(60.0)
                ?: night.inBedH?.takeIf { it.isFinite() && it in 1.0..24.0 }
                ?: return@mapNotNull null
            AllTimePoint(day = day.toString(), value = h, label = fmtHoursMin(h))
        }
        val pts = if (mainPts.isNotEmpty()) mainPts else durRes.allDays.map { AllTimePoint(it.date, it.hours, fmtHoursMin(it.hours)) }
        if (pts.isEmpty()) return null
        val rows = listOf(
            WidgetInspectorRow("Median Night Length", fmtHoursMin(res.medianHours)),
            WidgetInspectorRow("Middle 50% Spread (IQR)", fmtMins(res.iqrMin)),
            WidgetInspectorRow("Target Range Hit Rate", res.targetPct?.let { "${it.roundToInt()}% (${res.targetCount}/${res.nightCount} nights)" } ?: "n/a"),
            WidgetInspectorRow("Shortest Main Night", res.shortest?.let { "${fmtHoursMin(it.hours)} on ${it.date}" } ?: "n/a"),
            WidgetInspectorRow("Longest Main Night", res.longest?.let { "${fmtHoursMin(it.hours)} on ${it.date}" } ?: "n/a"),
            WidgetInspectorRow(
                "Band Breakdown",
                "Short ${res.shortCount} · Borderline ${res.borderlineCount} · Target ${res.targetCount} · Long ${res.longCount}",
            ),
        )
        return AllTimeSeriesData(
            title = "Main Night Sleep Duration All Time",
            unit = "h",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildSleepNapsSeries(ctx: CardContext): AllTimeSeriesData? {
        val res = computeDaytimeNaps(ctx.summary)
        val byNapDay = TreeMap<String, Pair<Double, Int>>()
        for (nap in res.allNaps) {
            val prev = byNapDay[nap.date]
            byNapDay[nap.date] = ((prev?.first ?: 0.0) + nap.durationMin) to ((prev?.second ?: 0) + 1)
        }
        val napPts = byNapDay.entries.map { (day, pair) ->
            AllTimePoint(day = day, value = pair.first, label = "${pair.first.roundToInt()}m (${pair.second} nap${if (pair.second > 1) "s" else ""})")
        }
        val fallbackPrimary = primaryNights(ctx.summary).entries.map { (day, _) ->
            AllTimePoint(day = day.toString(), value = 0.0, label = "0m nap")
        }
        val pts = when {
            napPts.isNotEmpty() -> napPts
            res.primaryNightCount > 0 -> fallbackPrimary
            else -> return null
        }
        val rows = listOf(
            WidgetInspectorRow("Total Naps Logged", "${res.napCount}"),
            WidgetInspectorRow("Naps per Week", fmt1(res.napsPerWeek)),
            WidgetInspectorRow("Average Nap Length", fmtMins(res.meanNapMin)),
            WidgetInspectorRow("Daytime Sleep Share", "${fmt1(res.daytimeSharePct)}%"),
            WidgetInspectorRow(
                "Length Zones",
                "Power (10 to 30m): ${res.powerNapCount} · Inertia (31 to 60m): ${res.inertiaNapCount} · Extended (>60m): ${res.extendedNapCount}",
            ),
            WidgetInspectorRow("Late Afternoon Naps (>= 15:00)", "${res.lateNapCount}"),
        )
        return AllTimeSeriesData(
            title = "Daytime Nap Minutes All Time",
            unit = "min",
            points = pts,
            higherIsBetter = null,
            detailRows = rows,
        )
    }

    private fun buildSleepTimingBarsSeries(ctx: CardContext): AllTimeSeriesData? {
        val res = computeBedWakeWindow(ctx.summary)
        val pts = primaryNights(ctx.summary).entries.mapNotNull { (day, night) ->
            val inBed = night.inBedH?.takeIf { it.isFinite() && it in 0.2..24.0 } ?: return@mapNotNull null
            val windowLbl = if (!night.start.isNullOrBlank() && !night.end.isNullOrBlank()) {
                "${night.start} to ${night.end}"
            } else {
                fmtHoursMin(inBed)
            }
            AllTimePoint(day = day.toString(), value = inBed, label = windowLbl)
        }
        if (pts.isEmpty()) return null
        val rows = listOf(
            WidgetInspectorRow("Median Bedtime", res.medianBedLabel.replace("\u2014", "n/a")),
            WidgetInspectorRow("Median Wake Time", res.medianWakeLabel.replace("\u2014", "n/a")),
            WidgetInspectorRow("Bedtime Spread (MAD)", res.showcase.bedtimeMadMin?.let { "+/-${fmtMins(it)}" } ?: "n/a"),
            WidgetInspectorRow("Wake Spread (MAD)", res.showcase.wakeMadMin?.let { "+/-${fmtMins(it)}" } ?: "n/a"),
            WidgetInspectorRow("Average Time in Bed", fmtHoursMin(res.avgInBedHours)),
        )
        return AllTimeSeriesData(
            title = "Bed & Wake Window Duration All Time",
            unit = "h",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildSleepScheduleConsistencySeries(ctx: CardContext): AllTimeSeriesData? {
        val res = computeScheduleConsistency(ctx.summary)
        if (res.nightCount == 0) return null
        val pts = if (res.allShiftPoints.isNotEmpty()) {
            res.allShiftPoints.map { (day, shiftMin) ->
                AllTimePoint(day = day, value = shiftMin, label = "${shiftMin.roundToInt()}m schedule shift")
            }
        } else {
            val anchor = latestAnchorDay(ctx)
            val v = res.combinedSdMin ?: 0.0
            listOf(AllTimePoint(day = anchor, value = v, label = "${v.roundToInt()}m spread"))
        }
        val rows = listOf(
            WidgetInspectorRow("Combined Clock Spread", res.combinedSdMin?.let { "+/-${fmtMins(it)}" } ?: "n/a", res.rating),
            WidgetInspectorRow(
                "Circular Mean Bedtime",
                formatClockHour(res.bedtime?.meanHour).replace("\u2014", "n/a"),
                res.bedtime?.circularSdMin?.let { "+/-${fmtMins(it)} SD" },
            ),
            WidgetInspectorRow(
                "Circular Mean Wake Time",
                formatClockHour(res.wakeTime?.meanHour).replace("\u2014", "n/a"),
                res.wakeTime?.circularSdMin?.let { "+/-${fmtMins(it)} SD" },
            ),
            WidgetInspectorRow("Day to Day Bedtime Shift", fmtMins(res.bedDayToDayShiftMin)),
            WidgetInspectorRow("Day to Day Wake Shift", fmtMins(res.wakeDayToDayShiftMin)),
            WidgetInspectorRow("Timed Primary Nights", "${res.nightCount} (${res.consecutivePairs} consecutive pairs)"),
        )
        return AllTimeSeriesData(
            title = "Night to Night Schedule Shift All Time",
            unit = "min",
            points = pts,
            higherIsBetter = false,
            detailRows = rows,
        )
    }

    private fun buildSleepRegularitySeries(ctx: CardContext): AllTimeSeriesData? {
        val res = computeSleepRegularityCard(ctx.summary)
        val pairPts = res.allDailyPairs.map { p ->
            AllTimePoint(day = p.date, value = p.sriScore, label = "SRI ${p.sriScore.roundToInt()}")
        }
        val pts = when {
            pairPts.isNotEmpty() -> pairPts
            res.sriScore != null -> listOf(AllTimePoint(latestAnchorDay(ctx), res.sriScore, "SRI ${res.sriScore.roundToInt()}"))
            else -> return null
        }
        val rows = listOf(
            WidgetInspectorRow("Overall Sleep Regularity Index", res.sriScore?.let { "${it.roundToInt()} / 100" } ?: "n/a", res.sriState),
            WidgetInspectorRow("Healthy Target", "75 or higher"),
            WidgetInspectorRow("Consecutive 24h Day Pairs", "${res.consecutivePairs}"),
            WidgetInspectorRow("Timed Sleep Nights", "${res.nightsCount}"),
        )
        return AllTimeSeriesData(
            title = "Sleep Regularity Index All Time",
            unit = "pts",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildSleepEfficiencySeries(ctx: CardContext): AllTimeSeriesData? {
        val res = computeSleepEfficiency(ctx.summary)
        if (res.allPoints.isEmpty()) return null
        val pts = res.allPoints.map { p ->
            AllTimePoint(day = p.date, value = p.efficiencyPct, label = "${p.efficiencyPct.roundToInt()}%")
        }
        val rows = listOf(
            WidgetInspectorRow("Average Efficiency", res.meanEfficiencyPct?.let { "${fmt1(it)}%" } ?: "n/a", res.status),
            WidgetInspectorRow("Latest Night Efficiency", res.latestEfficiencyPct?.let { "${fmt1(it)}%" } ?: "n/a"),
            WidgetInspectorRow("Nights >= 85% Benchmark", "${res.meetingTargetCount} / ${res.nightCount}"),
            WidgetInspectorRow("Average Time Asleep", fmtMins(res.meanAsleepMin)),
            WidgetInspectorRow("Average Time in Bed", fmtMins(res.meanInBedMin)),
            WidgetInspectorRow("Average Awake in Bed", fmtMins(res.meanAwakeInBedMin)),
        )
        return AllTimeSeriesData(
            title = "Sleep Efficiency All Time",
            unit = "%",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildSleepSolWasoSeries(ctx: CardContext): AllTimeSeriesData? {
        val res = computeLatencyAndWaso(ctx.summary)
        if (res.allPoints.isEmpty()) return null
        val pts = res.allPoints.map { p ->
            AllTimePoint(
                day = p.date,
                value = p.totalWakeMin,
                label = "Fall asleep ${p.solMin.roundToInt()}m · Awake ${p.wasoMin.roundToInt()}m",
            )
        }
        val rows = listOf(
            WidgetInspectorRow("Mean Fall Asleep Time (SOL)", fmtMins(res.meanSolMin), res.solStatus),
            WidgetInspectorRow("Mean Mid Night Wake (WASO)", fmtMins(res.meanWasoMin), res.wasoStatus),
            WidgetInspectorRow("Median SOL / WASO", "${fmtMins(res.medianSolMin)} / ${fmtMins(res.medianWasoMin)}"),
            WidgetInspectorRow("Nights Falling Asleep <= 30m", "${res.solWithinGoodCount} / ${res.nightCount}"),
            WidgetInspectorRow("Nights WASO <= ${res.wasoGoodLimitMin.roundToInt()}m", "${res.wasoWithinGoodCount} / ${res.nightCount}"),
        )
        return AllTimeSeriesData(
            title = "Total Bed Wake Time (Latency + WASO)",
            unit = "min",
            points = pts,
            higherIsBetter = false,
            detailRows = rows,
        )
    }

    private fun buildSleepFragmentationSeries(ctx: CardContext): AllTimeSeriesData? {
        val res = computeSleepFragmentation(ctx.summary)
        if (res.allPoints.isEmpty()) return null
        val pts = res.allPoints.map { p ->
            AllTimePoint(
                day = p.date,
                value = p.fragIndex,
                label = "${fmt1(p.fragIndex)}/h (${p.awakenings} wakes)",
            )
        }
        val rows = listOf(
            WidgetInspectorRow("Mean Stage Shifts per Hour", res.meanFragIndex?.let { "${fmt1(it)} /h" } ?: "n/a", res.status),
            WidgetInspectorRow("Mean Awakenings per Night", fmt1(res.meanAwakenings)),
            WidgetInspectorRow("Mean Long Wakes (>= 5m)", fmt1(res.meanLongAwakenings5m)),
            WidgetInspectorRow("Quietest Night", res.quietestNight?.let { "${fmt1(it.fragIndex)}/h on ${it.date}" } ?: "n/a"),
            WidgetInspectorRow("Most Broken Night", res.mostFragmentedNight?.let { "${fmt1(it.fragIndex)}/h on ${it.date}" } ?: "n/a"),
        )
        return AllTimeSeriesData(
            title = "Sleep Fragmentation Index All Time",
            unit = "shifts/h",
            points = pts,
            higherIsBetter = false,
            detailRows = rows,
        )
    }

    private fun buildSleepArchitectureNormsSeries(ctx: CardContext): AllTimeSeriesData? {
        val res = computeSleepArchitecture(ctx.summary)
        val stream = computeSleepArchitectureStream(ctx.summary)
        if (res.nightCount == 0 && stream.allNights.isEmpty()) return null
        val pts = if (stream.allNights.isNotEmpty()) {
            stream.allNights.map { p ->
                AllTimePoint(
                    day = p.date,
                    value = p.restorativePct,
                    label = "Deep ${p.deepPct.roundToInt()}% · REM ${p.remPct.roundToInt()}%",
                )
            }
        } else {
            val rest = (res.meanDeepPct ?: 0.0) + (res.meanRemPct ?: 0.0)
            listOf(AllTimePoint(latestAnchorDay(ctx), rest, "${rest.roundToInt()}% Deep+REM"))
        }
        val rows = buildList {
            add(WidgetInspectorRow("Age Norm Bracket", "Ages ${res.norms.ageBandLabel}", "${res.stagesInNormCount} of 4 stages within norm"))
            for (r in res.rows) {
                add(
                    WidgetInspectorRow(
                        "${r.norm.label.replaceFirstChar { it.uppercaseChar() }} Share",
                        "${fmt1(r.actualPct)}%",
                        "Norm ${r.norm.lowPct.roundToInt()}% to ${r.norm.highPct.roundToInt()}% (${r.status})",
                    ),
                )
            }
        }
        return AllTimeSeriesData(
            title = "Restorative Stage Share (Deep + REM %) All Time",
            unit = "%",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildSleepUltradianBalanceSeries(ctx: CardContext): AllTimeSeriesData? {
        val res = computeUltradianBalance(ctx.summary)
        val pts = res.allPoints.mapNotNull { p ->
            val v = p.restorativePct ?: p.deepFirstHalfPct ?: p.remSecondHalfPct ?: return@mapNotNull null
            AllTimePoint(
                day = p.date,
                value = v,
                label = "1st half Deep ${p.deepFirstHalfPct?.roundToInt() ?: 0}% · 2nd half REM ${p.remSecondHalfPct?.roundToInt() ?: 0}%",
            )
        }
        if (pts.isEmpty()) return null
        val rows = listOf(
            WidgetInspectorRow("Night Split Pattern", res.patternLabel ?: "n/a"),
            WidgetInspectorRow("Deep Sleep in 1st Half", res.meanDeepFirstHalfPct?.let { "${fmt1(it)}%" } ?: "n/a", "${res.frontLoadedDeepNights}/${res.nightCount} nights >= 60%"),
            WidgetInspectorRow("REM Sleep in 2nd Half", res.meanRemSecondHalfPct?.let { "${fmt1(it)}%" } ?: "n/a", "${res.backLoadedRemNights}/${res.nightCount} nights >= 60%"),
            WidgetInspectorRow("Combined Deep + REM Share", res.meanRestorativePct?.let { "${fmt1(it)}%" } ?: "n/a"),
            WidgetInspectorRow("Restorative Time per Night", fmtMins(res.meanRestorativeMin)),
        )
        return AllTimeSeriesData(
            title = "Night Half Restorative Balance All Time",
            unit = "%",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildSleepCyclesRemLatencySeries(ctx: CardContext): AllTimeSeriesData? {
        val res = computeCyclesAndRemLatency(ctx.summary)
        if (res.allPoints.isEmpty()) return null
        val pts = res.allPoints.map { p ->
            val latNote = p.remLatencyMin?.let { " · REM onset ${it.roundToInt()}m" }.orEmpty()
            AllTimePoint(day = p.date, value = p.cycles.toDouble(), label = "${p.cycles} cycles$latNote")
        }
        val rows = listOf(
            WidgetInspectorRow("Mean Completed Cycles", fmt1(res.meanCycles), "${res.normalCycleNights}/${res.nightCount} nights in 4 to 6 range"),
            WidgetInspectorRow("Mean Time to First REM", fmtMins(res.meanRemLatencyMin), res.remLatencyStatus),
            WidgetInspectorRow("Median Time to First REM", fmtMins(res.medianRemLatencyMin)),
            WidgetInspectorRow("Average Cycle Length", fmtMins(res.meanCycleLenMin)),
        )
        return AllTimeSeriesData(
            title = "Completed Sleep Cycles All Time",
            unit = "cycles",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildSleepArchitectureStreamSeries(ctx: CardContext): AllTimeSeriesData? {
        val stream = computeSleepArchitectureStream(ctx.summary)
        if (stream.allNights.isEmpty()) return null
        val pts = stream.allNights.map { p ->
            AllTimePoint(
                day = p.date,
                value = p.restorativeHours,
                label = "Deep ${fmt1(p.deepHours)}h · REM ${fmt1(p.remHours)}h · Total ${fmt1(p.totalHours)}h",
            )
        }
        val rows = listOf(
            WidgetInspectorRow("7 Night Deep + REM Share", stream.recent7RestorativePct?.let { "${fmt1(it)}%" } ?: "n/a"),
            WidgetInspectorRow("7 Night Deep + REM Hours", fmtHoursMin(stream.recent7RestorativeHours)),
            WidgetInspectorRow("vs Prior 7 Nights", stream.restorativePctDeltaVsPrior7?.let { "${fmtSigned(it, 1)}%" } ?: "n/a"),
            WidgetInspectorRow("Personal Sleep Need", fmtHoursMin(stream.sleepNeedHours)),
            WidgetInspectorRow("Staged Primary Nights", "${stream.stagedNightsCount}"),
        )
        return AllTimeSeriesData(
            title = "Restorative Sleep Hours (Deep + REM) All Time",
            unit = "h",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildSleepStageTransitionsSeries(ctx: CardContext): AllTimeSeriesData? {
        val trans = computeSleepStageTransitions(ctx.summary)
        val latest = trans.latestNight ?: return null
        val pts = if (trans.allNightWakePulls.isNotEmpty()) {
            trans.allNightWakePulls.map { (day, pull) ->
                AllTimePoint(day = day, value = pull, label = "${pull.roundToInt()}% shifts into Wake")
            }
        } else {
            listOf(AllTimePoint(day = latest.latestDate ?: latestAnchorDay(ctx), value = latest.wakePullPct, label = "${latest.wakePullPct.roundToInt()}% wake pull"))
        }
        val pool = trans.pool7Nights ?: latest
        val rows = listOf(
            WidgetInspectorRow("Mean Unbroken Sleep Bout", fmtMins(pool.meanUnbrokenSleepBoutMin), pool.mode.label),
            WidgetInspectorRow("Wake Disruption Pull", "${fmt1(pool.wakePullPct)}%"),
            WidgetInspectorRow("Mean Deep Bout", fmtMins(pool.summaryFor(StageNode.DEEP).meanBoutMin)),
            WidgetInspectorRow("Mean REM Bout", fmtMins(pool.summaryFor(StageNode.REM).meanBoutMin)),
            WidgetInspectorRow("Mean Light Bout", fmtMins(pool.summaryFor(StageNode.LIGHT).meanBoutMin)),
            WidgetInspectorRow("Total Stage Shifts", "${pool.totalTransitions} across ${pool.nightsCount}n"),
        )
        return AllTimeSeriesData(
            title = "Wake Disruption Pull (%) All Time",
            unit = "%",
            points = pts,
            higherIsBetter = false,
            detailRows = rows,
        )
    }

    private fun buildSleepOvernightRestlessnessSeries(ctx: CardContext): AllTimeSeriesData? {
        val rest = computeOvernightRestlessness(ctx.summary)
        if (rest.qualifyingNightsCount == 0) return null
        val pts = if (rest.allNightStillness.isNotEmpty()) {
            rest.allNightStillness.map { (day, stillPct) ->
                AllTimePoint(day = day, value = stillPct, label = "${stillPct.roundToInt()}% calm")
            }
        } else {
            rest.bins.map { b ->
                AllTimePoint(day = b.clockLabel, value = b.motionSeconds, label = "${b.motionSeconds.roundToInt()}s (${b.tier.label})")
            }
        }
        if (pts.isEmpty()) return null
        val rows = listOf(
            WidgetInspectorRow("Latest Night Stillness", rest.stillnessPct?.let { "${fmt1(it)}%" } ?: "n/a", rest.latestDate),
            WidgetInspectorRow("vs 14 Night Baseline", rest.stillnessDeltaPct?.let { "${fmtSigned(it, 1)}%" } ?: "n/a"),
            WidgetInspectorRow("Longest Calm Stretch", fmtMins(rest.longestStillStretchMin)),
            WidgetInspectorRow("Restless Bursts (> 10s)", "${rest.restlessBursts}"),
            WidgetInspectorRow(
                "1st vs 2nd Half Motion",
                if (rest.firstHalfMotionPct != null && rest.secondHalfMotionPct != null) {
                    "${rest.firstHalfMotionPct.roundToInt()}% first half · ${rest.secondHalfMotionPct.roundToInt()}% second half"
                } else "n/a",
            ),
            WidgetInspectorRow("Peak Motion Spike", rest.peakMotionSec?.let { "${it.roundToInt()}s at ${rest.peakClockLabel ?: "n/a"}" } ?: "n/a"),
        )
        return AllTimeSeriesData(
            title = if (rest.allNightStillness.isNotEmpty()) "Overnight Stillness (%) All Time" else "Overnight Motion Trace",
            unit = if (rest.allNightStillness.isNotEmpty()) "%" else "s",
            points = pts,
            higherIsBetter = if (rest.allNightStillness.isNotEmpty()) true else false,
            detailRows = rows,
        )
    }

    // ── Recovery Builders (14) ──────────────────────────────────────────────────────────────────

    private fun buildRecoveryOpenReadinessSeries(ctx: CardContext): AllTimeSeriesData? {
        val rd = computeOpenReadiness(ctx.summary)
        val hist = computeOpenReadinessSeries(ctx.summary)
        val pts = when {
            hist.isNotEmpty() -> hist.map { (day, score) ->
                AllTimePoint(day = day, value = score, label = "${score.roundToInt()} / 100")
            }
            rd.score != null -> listOf(
                AllTimePoint(day = rd.latestDate ?: latestAnchorDay(ctx), value = rd.score, label = "${rd.score.roundToInt()} (${rd.dayType?.label ?: ""})"),
            )
            else -> nightlyHrvPoints(ctx.summary).takeIf { it.isNotEmpty() } ?: return null
        }
        val useReadinessPts = hist.isNotEmpty() || rd.score != null
        val rows = buildList {
            add(
                WidgetInspectorRow(
                    "Latest Readiness",
                    rd.score?.let { "${it.roundToInt()} / 100" } ?: "Needs $OPEN_READINESS_GATE_LABEL",
                    rd.dayType?.let { "${it.label}: ${it.guidance}" },
                ),
            )
            for (f in rd.factors) {
                add(
                    WidgetInspectorRow(
                        f.label,
                        f.subscore?.let { "${it.roundToInt()} / 100" } ?: "Unavailable",
                        "${f.detail} (weight ${(f.effectiveWeight * 100.0).roundToInt()}%)",
                    ),
                )
            }
            add(WidgetInspectorRow("Paired HRV & RHR Nights", "${rd.pairedNights}"))
        }
        return AllTimeSeriesData(
            title = if (useReadinessPts) "Open Readiness Score All Time" else "Nightly HRV Baseline Build",
            unit = if (useReadinessPts) "pts" else "ms",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private const val OPEN_READINESS_GATE_LABEL = "8 paired nights"

    private fun buildRecoveryHrvCorridorSeries(ctx: CardContext): AllTimeSeriesData? {
        val corr = computeLnRmssdCorridor(ctx.summary)
        if (corr.points.isEmpty()) return null
        val pts = corr.points.map { p ->
            val avgNote = p.lnRmssd7d?.let { " · 7d ${exp(it).roundToInt()} ms" }.orEmpty()
            AllTimePoint(day = p.date, value = p.hrvMs, label = "${p.hrvMs.roundToInt()} ms$avgNote")
        }
        val swcMsText = if (corr.latestSwcLow != null && corr.latestSwcHigh != null) {
            "${exp(corr.latestSwcLow).roundToInt()} to ${exp(corr.latestSwcHigh).roundToInt()} ms"
        } else {
            "n/a"
        }
        val rows = listOf(
            WidgetInspectorRow("Corridor Standing", corr.state ?: "Building 8 night baseline"),
            WidgetInspectorRow("Latest Nightly HRV", corr.points.lastOrNull()?.let { "${it.hrvMs.roundToInt()} ms" } ?: "n/a"),
            WidgetInspectorRow("7 Night Geometric Mean", corr.latestLnRmssd7d?.let { "${exp(it).roundToInt()} ms" } ?: "n/a"),
            WidgetInspectorRow("28 Night Normal Band (SWC)", swcMsText),
            WidgetInspectorRow("7 Night Log CV%", corr.latestHrvCv7d?.let { "${fmt1(it)}%" } ?: "n/a"),
        )
        return AllTimeSeriesData(
            title = "HRV & 28 Night Corridor All Time",
            unit = "ms",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildRecoveryHrvStabilitySeries(ctx: CardContext): AllTimeSeriesData? {
        val stab = computeHrvStability(ctx.summary)
        val cvPts = stab.allPoints.map { p ->
            AllTimePoint(day = p.date, value = p.cv7Pct, label = "${fmt1(p.cv7Pct)}% CV")
        }
        val fallbackHrv = nightlyHrvPoints(ctx.summary)
        val useCv = cvPts.isNotEmpty()
        val pts = if (useCv) cvPts else fallbackHrv
        if (pts.isEmpty()) return null
        val rows = listOf(
            WidgetInspectorRow("Adaptation State", stab.state?.label ?: "Building 7 night window"),
            WidgetInspectorRow("Latest 7 Day CV%", stab.latestCv7Pct?.let { "${fmt1(it)}%" } ?: "n/a"),
            WidgetInspectorRow("Personal Baseline CV%", stab.baselineCvPct?.let { "${fmt1(it)}%" } ?: "n/a"),
            WidgetInspectorRow("7 Day Mean Direction", stab.meanDirection ?: "n/a", stab.mean7DeltaLn?.let { "${fmtSigned(it, 2)} ln(ms)" }),
            WidgetInspectorRow("Valid HRV Nights", "${stab.validNights}"),
        )
        return AllTimeSeriesData(
            title = if (useCv) "7 Day HRV Stability (CV%) All Time" else "Nightly HRV History",
            unit = if (useCv) "%" else "ms",
            points = pts,
            higherIsBetter = if (useCv) false else true,
            detailRows = rows,
        )
    }

    private fun buildRecoveryRhrDeviationSeries(ctx: CardContext): AllTimeSeriesData? {
        val dev = computeRhrDeviation(ctx.summary)
        val shiftPts = dev.allPoints.map { p ->
            AllTimePoint(
                day = p.date,
                value = p.delta60Bpm,
                label = "${p.rhrBpm.roundToInt()} bpm (${fmtSigned(p.delta60Bpm, 1, "bpm")} vs base)",
            )
        }
        val fallbackRhr = nightlyRhrPoints(ctx.summary)
        val useShift = shiftPts.isNotEmpty()
        val pts = if (useShift) shiftPts else fallbackRhr
        if (pts.isEmpty()) return null
        val rows = listOf(
            WidgetInspectorRow("Resting Pulse Status", dev.state?.label ?: "Building 8 night baseline"),
            WidgetInspectorRow("Latest Resting HR", fmtInt(dev.latestRhrBpm, "bpm")),
            WidgetInspectorRow("Shift vs 14 Day Base", fmtSigned(dev.delta14Bpm, 1, "bpm")),
            WidgetInspectorRow("Shift vs 60 Day Base", fmtSigned(dev.delta60Bpm, 1, "bpm"), dev.baseline60Bpm?.let { "60d median ${fmt1(it, "bpm")}" }),
            WidgetInspectorRow("Baseline Z Score", fmtSigned(dev.latestZ, 1, "SD")),
        )
        return AllTimeSeriesData(
            title = if (useShift) "Resting HR Shift vs 60d Base All Time" else "Resting HR History",
            unit = "bpm",
            points = pts,
            higherIsBetter = false,
            detailRows = rows,
        )
    }

    private fun buildRecoveryAutonomicQuadrantSeries(ctx: CardContext): AllTimeSeriesData? {
        val phys = buildPhysiologyAndCorrelations(ctx.summary)
        val quad = classifyAutonomicQuadrant(phys)
        if (phys.autonomicPoints.isEmpty()) return null
        val pts = phys.autonomicPoints.mapNotNull { p ->
            if (p.rhrBpm <= 0.0) return@mapNotNull null
            val ratio = p.hrvMs / p.rhrBpm
            AllTimePoint(
                day = p.day,
                value = ratio,
                label = "HRV ${p.hrvMs.roundToInt()} ms · RHR ${p.rhrBpm.roundToInt()} bpm",
            )
        }
        if (pts.isEmpty()) return null
        val rows = listOf(
            WidgetInspectorRow("Tonight's Quadrant", quad.latestQuadrant?.label ?: "Building 5 night pair base", quad.latestQuadrant?.note),
            WidgetInspectorRow("Latest RHR / HRV", "${fmtInt(quad.latestRhrBpm, "bpm")} / ${fmtInt(quad.latestHrvMs, "ms")}"),
            WidgetInspectorRow("Median RHR / HRV", "${fmtInt(quad.medianRhrBpm, "bpm")} / ${fmtInt(quad.medianHrvMs, "ms")}"),
            WidgetInspectorRow("14 Day Primed Share", quad.primedPct14d?.let { "${it.roundToInt()}%" } ?: "n/a"),
            WidgetInspectorRow("14 Day Strained Share", quad.strainedPct14d?.let { "${it.roundToInt()}%" } ?: "n/a"),
            WidgetInspectorRow("Paired Nights", "${quad.pairedNights}"),
        )
        return AllTimeSeriesData(
            title = "Autonomic HRV to RHR Ratio All Time",
            unit = "ms/bpm",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildRecoveryEwmaAcwrSeries(ctx: CardContext): AllTimeSeriesData? {
        val acwr = computeAcwr(ctx.summary)
        val ratioPts = acwr.points.mapNotNull { p ->
            val r = p.acwr ?: return@mapNotNull null
            AllTimePoint(day = p.date, value = r, label = "${fmt2(r)}x (${p.steps.roundToInt()} steps)")
        }
        val stepPts = acwr.points.map { p ->
            AllTimePoint(day = p.date, value = p.steps, label = "${p.steps.roundToInt()} steps")
        }
        val useRatio = ratioPts.isNotEmpty()
        val pts = if (useRatio) ratioPts else stepPts
        if (pts.isEmpty()) return null
        val rows = listOf(
            WidgetInspectorRow("Workload Ratio (EWMA)", acwr.latestAcwr?.let { "${fmt2(it)}x" } ?: "Needs 7 step days", acwr.zone),
            WidgetInspectorRow("7 Day Acute Steps", fmtInt(acwr.latestAcuteSteps, "steps/d")),
            WidgetInspectorRow("28 Day Chronic Steps", fmtInt(acwr.latestChronicSteps, "steps/d")),
            WidgetInspectorRow("Active Calorie ACWR", acwr.activeCalAcwr?.let { "${fmt2(it)}x" } ?: "n/a"),
            WidgetInspectorRow("Sweet Spot Target", "0.80x to 1.30x"),
        )
        return AllTimeSeriesData(
            title = if (useRatio) "EWMA Workload Ratio All Time" else "Daily Step Load Build",
            unit = if (useRatio) "x" else "steps",
            points = pts,
            higherIsBetter = null,
            detailRows = rows,
        )
    }

    private fun buildRecoveryFosterMonotonySeries(ctx: CardContext): AllTimeSeriesData? {
        val foster = computeFosterMonotony(ctx.summary)
        val series = computeFosterMonotonySeries(ctx.summary)
        val monPts = series.map { (day, m) ->
            AllTimePoint(day = day, value = m, label = "Monotony ${fmt2(m)}")
        }
        val loadPts = foster.windowLoads.map { d ->
            AllTimePoint(day = d.date, value = d.load, label = "${fmtInt(d.load)} ${foster.loadSource.unit}")
        }
        val useMon = monPts.isNotEmpty()
        val pts = if (useMon) monPts else loadPts
        if (pts.isEmpty()) return null
        val rows = listOf(
            WidgetInspectorRow("7 Day Monotony", foster.latestMonotony?.let { fmt2(it) } ?: "Needs 7 load days", foster.state?.label),
            WidgetInspectorRow("7 Day Total Load", fmtInt(foster.latestWeeklyLoad, foster.loadSource.unit)),
            WidgetInspectorRow("7 Day Weekly Strain", fmtInt(foster.latestWeeklyStrain)),
            WidgetInspectorRow("Daily Load Spread (SD)", fmtInt(foster.latestSdLoad, foster.loadSource.unit)),
            WidgetInspectorRow("Healthy Contrast Target", "Monotony below 1.50 (caution above 2.00)"),
        )
        return AllTimeSeriesData(
            title = if (useMon) "7 Day Training Monotony All Time" else "Recent Daily Load",
            unit = if (useMon) "x" else foster.loadSource.unit,
            points = pts,
            higherIsBetter = false,
            detailRows = rows,
        )
    }

    private fun buildRecoveryBanisterPmcSeries(ctx: CardContext): AllTimeSeriesData? {
        val pmc = computeBanisterPmc(ctx.summary)
        val tsbPts = pmc.allPoints.map { p ->
            AllTimePoint(
                day = p.date,
                value = p.tsb,
                label = "Form ${fmtSigned(p.tsb, 1)} · Fitness ${fmt1(p.ctl)} · Fatigue ${fmt1(p.atl)}",
            )
        }
        val fallbackSteps = dailyStepPoints(ctx.summary)
        val usePmc = tsbPts.isNotEmpty()
        val pts = if (usePmc) tsbPts else fallbackSteps
        if (pts.isEmpty()) return null
        val rows = listOf(
            WidgetInspectorRow("Current Form State", pmc.formState?.label ?: "Needs 14 load days"),
            WidgetInspectorRow("42 Day Fitness (CTL)", fmt1(pmc.latestCtl)),
            WidgetInspectorRow("7 Day Fatigue (ATL)", fmt1(pmc.latestAtl)),
            WidgetInspectorRow("Freshness Form (TSB)", fmtSigned(pmc.latestTsb, 1)),
            WidgetInspectorRow("7 Day Fitness Ramp", fmtSigned(pmc.rampRate7d, 1, "CTL/wk"), if (pmc.highRampWarning) "Above +7/wk caution threshold" else null),
        )
        return AllTimeSeriesData(
            title = if (usePmc) "Freshness Form (TSB) All Time" else "Daily Activity Build",
            unit = if (usePmc) "TSB" else "steps",
            points = pts,
            higherIsBetter = null,
            detailRows = rows,
        )
    }

    private fun buildRecoveryStrainVsRecoverySeries(ctx: CardContext): AllTimeSeriesData? {
        val bal = computeStrainRecoveryBalance(ctx.summary)
        val gapPts = bal.allPoints.map { p ->
            AllTimePoint(
                day = p.date,
                value = p.balanceGap,
                label = "Rec ${fmtSigned(p.recoveryZ, 1)} SD · Strain ${fmtSigned(p.loadZ, 1)} SD",
            )
        }
        val fallbackHrv = nightlyHrvPoints(ctx.summary)
        val useGap = gapPts.isNotEmpty()
        val pts = if (useGap) gapPts else fallbackHrv
        if (pts.isEmpty()) return null
        val rows = listOf(
            WidgetInspectorRow("Current Absorption State", bal.state?.label ?: "Needs 10 paired days"),
            WidgetInspectorRow("3 Day Physical Strain", fmtSigned(bal.strain3dZ, 2, "SD"), "Load source: ${bal.loadSource.label}"),
            WidgetInspectorRow("3 Day Internal Recovery", fmtSigned(bal.recovery3dZ, 2, "SD"), "Combined HRV and RHR"),
            WidgetInspectorRow("Recovery Minus Strain Gap", fmtSigned(bal.balanceGap, 2, "SD")),
            WidgetInspectorRow("Paired Load & Sleep Days", "${bal.pairedDays}"),
        )
        return AllTimeSeriesData(
            title = if (useGap) "Recovery Minus Strain Balance All Time" else "Nightly HRV History",
            unit = if (useGap) "SD" else "ms",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildRecoveryStreaksSeries(ctx: CardContext): AllTimeSeriesData? {
        val st = computeRecoveryStreaks(ctx.summary)
        var running = 0
        val streakPts = st.allNights.map { n ->
            running = if (n.recovered) running + 1 else 0
            val tag = if (n.recovered) "Recovered (${running}d)" else "Strained"
            AllTimePoint(day = n.date, value = running.toDouble(), label = tag)
        }
        val fallbackHrv = nightlyHrvPoints(ctx.summary)
        val useStreak = streakPts.isNotEmpty()
        val pts = if (useStreak) streakPts else fallbackHrv
        if (pts.isEmpty()) return null
        val rows = listOf(
            WidgetInspectorRow("Current Recovered Streak", "${st.currentStreak} nights"),
            WidgetInspectorRow("Longest All Time Streak", "${st.longestStreak} nights"),
            WidgetInspectorRow("Last 14 Nights Hit Rate", st.last14Pct?.let { "${it.roundToInt()}% (${st.last14Recovered}/${st.last14Total})" } ?: "n/a"),
            WidgetInspectorRow("Evaluated Paired Nights", "${st.evaluatedNights} (${st.pairedNights} paired total)"),
        )
        return AllTimeSeriesData(
            title = if (useStreak) "Running Recovery Streak All Time" else "Nightly HRV History",
            unit = if (useStreak) "nights" else "ms",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildRecoveryReboundSeries(ctx: CardContext): AllTimeSeriesData? {
        val reb = computeReboundSpeed(ctx.summary)
        val epPts = reb.allEpisodes.map { ep ->
            val label = if (ep.daysToBaseline >= 4) ">3d to baseline (D+1 ${ep.day1Pct.roundToInt()}%)" else "${ep.daysToBaseline}d to baseline (D+1 ${ep.day1Pct.roundToInt()}%)"
            AllTimePoint(day = ep.loadDate, value = ep.daysToBaseline.toDouble(), label = label)
        }
        val fallbackHrv = nightlyHrvPoints(ctx.summary)
        val useEpisodes = epPts.isNotEmpty()
        val pts = if (useEpisodes) epPts else fallbackHrv
        if (pts.isEmpty()) return null
        val rows = listOf(
            WidgetInspectorRow("Rebound Speed Rating", reb.state?.label ?: "Needs 2 heavy load blocks"),
            WidgetInspectorRow(
                "Median Days to >= 95% HRV",
                reb.medianDaysToBaseline?.let { if (it > 3.0) "Over 3 days" else "${fmt1(it)} days" } ?: "n/a",
            ),
            WidgetInspectorRow("Average Day + 1 HRV", reb.avgDay1Pct?.let { "${fmt1(it)}% of base" } ?: "n/a"),
            WidgetInspectorRow("Average Day + 2 HRV", reb.avgDay2Pct?.let { "${fmt1(it)}% of base" } ?: "n/a"),
            WidgetInspectorRow("Average Day + 3 HRV", reb.avgDay3Pct?.let { "${fmt1(it)}% of base" } ?: "n/a"),
            WidgetInspectorRow("Heavy Load Episodes Analysed", "${reb.eventCount}"),
        )
        return AllTimeSeriesData(
            title = if (useEpisodes) "HRV Rebound Days After Heavy Load" else "Nightly HRV History",
            unit = if (useEpisodes) "days" else "ms",
            points = pts,
            higherIsBetter = !useEpisodes,
            detailRows = rows,
        )
    }

    private fun buildRecoveryBiometricRadarSeries(ctx: CardContext): AllTimeSeriesData? {
        val radar = computeBiometricRadar(ctx.summary)
        val histPts = radar.historyScores.map { (day, score) ->
            AllTimePoint(day = day, value = score, label = "${score.roundToInt()}% balance")
        }
        val fallbackPts = radar.axes.map { ax ->
            AllTimePoint(day = ax.kind.fullLabel, value = ax.radial * 100.0, label = ax.todayLabel)
        }
        val pts = when {
            histPts.isNotEmpty() -> histPts
            fallbackPts.isNotEmpty() -> fallbackPts
            else -> nightlyHrvPoints(ctx.summary).takeIf { it.isNotEmpty() } ?: return null
        }
        val rows = buildList {
            add(WidgetInspectorRow("Overall Pillar Balance", radar.balanceScorePct?.let { "${it.roundToInt()}%" } ?: "Building 3 night baseline"))
            add(WidgetInspectorRow("Strongest Pillar", radar.strongestAxis?.let { "${it.kind.fullLabel} (${it.todayLabel})" } ?: "n/a"))
            add(WidgetInspectorRow("Pillar Needing Care", radar.limitingAxis?.let { "${it.kind.fullLabel} (${it.todayLabel})" } ?: "n/a"))
            for (ax in radar.axes) {
                add(WidgetInspectorRow(ax.kind.fullLabel, ax.todayLabel, "Baseline ${ax.baselineLabel}"))
            }
        }
        return AllTimeSeriesData(
            title = "Biometric Pillar Balance (%) All Time",
            unit = "%",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private fun buildRecoveryDaytimeRestorativeSeries(ctx: CardContext): AllTimeSeriesData? {
        val rib = computeDaytimeRestorativeRibbon(ctx)
        if (rib.buckets.isEmpty()) return null
        val datePrefix = rib.targetDate ?: latestAnchorDay(ctx)
        val pts = rib.buckets.map { b ->
            AllTimePoint(
                day = "$datePrefix ${b.timeLabel}",
                value = b.arousalScore,
                label = "${b.zone.label} · ${b.hrBpm.roundToInt()} bpm",
            )
        }
        val rows = listOf(
            WidgetInspectorRow("Target Date", datePrefix),
            WidgetInspectorRow("Restored Time", fmtMins(rib.restoredMin.toDouble())),
            WidgetInspectorRow("Relaxed Time", fmtMins(rib.relaxedMin.toDouble())),
            WidgetInspectorRow("Engaged Movement Time", fmtMins(rib.engagedMin.toDouble())),
            WidgetInspectorRow("Still High Load Time", fmtMins(rib.highLoadMin.toDouble())),
            WidgetInspectorRow("Personal Resting HR Anchor", fmtInt(rib.hrRefBpm, "bpm")),
        )
        return AllTimeSeriesData(
            title = "Daytime Load & Restorative Curve",
            unit = "load",
            points = pts,
            higherIsBetter = false,
            detailRows = rows,
        )
    }

    private fun buildRecoveryTrainingQuadrantTrailSeries(ctx: CardContext): AllTimeSeriesData? {
        val trail = computeTrainingQuadrantTrail(ctx.summary)
        val trailPts = trail.allTrail.map { p ->
            AllTimePoint(
                day = p.date,
                value = p.recoveryZ,
                label = "${p.zone.label} · Load ${fmtSigned(p.strainZ, 1)} SD · Rec ${fmtSigned(p.recoveryZ, 1)} SD",
            )
        }
        val fallbackHrv = nightlyHrvPoints(ctx.summary)
        val useTrail = trailPts.isNotEmpty()
        val pts = if (useTrail) trailPts else fallbackHrv
        if (pts.isEmpty()) return null
        val latest = trail.trail.lastOrNull()
        val rows = listOf(
            WidgetInspectorRow("Current Training Zone", trail.latestZone?.label ?: "Needs 5 paired days", trail.latestZone?.guidance),
            WidgetInspectorRow("Today's 3 Day Load Z", fmtSigned(latest?.strainZ, 1, "SD")),
            WidgetInspectorRow("Today's Recovery Z", fmtSigned(latest?.recoveryZ, 1, "SD")),
            WidgetInspectorRow(
                "7 Day Trajectory Drift",
                if (trail.driftStrain7d != null && trail.driftRecovery7d != null) {
                    "Load ${fmtSigned(trail.driftStrain7d, 1)} SD · Recovery ${fmtSigned(trail.driftRecovery7d, 1)} SD"
                } else "n/a",
            ),
            WidgetInspectorRow(
                "14 Day Zone Counts",
                "Primed ${trail.primedDays} · Build ${trail.buildDays} · Recover ${trail.recoverDays} · Overreach ${trail.overreachDays}",
            ),
        )
        return AllTimeSeriesData(
            title = if (useTrail) "Training Trail Recovery Z All Time" else "Nightly HRV History",
            unit = if (useTrail) "SD" else "ms",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
        )
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
}
