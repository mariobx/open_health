package md.thomas.openoura.cards.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import md.thomas.openoura.aggregations.decodeHourlyHr
import md.thomas.openoura.aggregations.fitCosinor24h
import md.thomas.openoura.aggregations.wrapClockHour
import md.thomas.openoura.cards.activity.TAG_MOTION_EVENT
import md.thomas.openoura.cards.activity.TAG_MOTION_PERIOD
import md.thomas.openoura.cards.activity.classifyPalBand
import md.thomas.openoura.cards.activity.classifyStepTier
import md.thomas.openoura.cards.activity.computeActiveHours
import md.thomas.openoura.cards.activity.computeDetectedWorkouts
import md.thomas.openoura.cards.activity.computeDistanceMiles
import md.thomas.openoura.cards.activity.computeEnergyPal
import md.thomas.openoura.cards.activity.computeIntensityZonesDetail
import md.thomas.openoura.cards.activity.computeIntradayPaceCone
import md.thomas.openoura.cards.activity.computeLiveMetStream
import md.thomas.openoura.cards.activity.computeLiveMotion
import md.thomas.openoura.cards.activity.computePeakIntensityMx
import md.thomas.openoura.cards.activity.computeSittingBouts
import md.thomas.openoura.cards.activity.computeStepsAndTier
import md.thomas.openoura.cards.activity.computeStreaksAndBests
import md.thomas.openoura.cards.activity.computeVigorousBursts
import md.thomas.openoura.cards.activity.computeWhoGuidelines
import md.thomas.openoura.cards.activity.countRawStepFeaturePackets
import md.thomas.openoura.cards.activity.extractTimedMetMinutes
import md.thomas.openoura.cards.activity.resolveWakingWindow
import md.thomas.openoura.cards.body.MIN_PHYSIO_BREATH_RPM
import md.thomas.openoura.cards.body.MAX_PHYSIO_BREATH_RPM
import md.thomas.openoura.cards.body.MIN_PHYSIO_SKIN_TEMP_C
import md.thomas.openoura.cards.body.MAX_PHYSIO_SKIN_TEMP_C
import md.thomas.openoura.cards.body.MIN_PHYSIO_SPO2_PCT
import md.thomas.openoura.cards.body.MAX_PHYSIO_SPO2_PCT
import md.thomas.openoura.cards.body.bodyMedian
import md.thomas.openoura.cards.body.bodyRobustSd
import md.thomas.openoura.cards.body.buildRawThermalCardData
import md.thomas.openoura.cards.body.computeBloodOxygenSummary
import md.thomas.openoura.cards.body.computeBodyCompartments
import md.thomas.openoura.cards.body.computeBodyMassRange
import md.thomas.openoura.cards.body.computeLiveSkinTemp
import md.thomas.openoura.cards.body.computeNightlyTempDeviation
import md.thomas.openoura.cards.body.computeOvernightOxygenDips
import md.thomas.openoura.cards.body.computeOvernightTempCurve
import md.thomas.openoura.cards.body.computeRespiratoryRate
import md.thomas.openoura.cards.body.computeRespiratoryStability
import md.thomas.openoura.cards.body.computeRestingMetabolism
import md.thomas.openoura.cards.body.computeSymptomRadarSummary
import md.thomas.openoura.cards.body.computeThermalStability
import md.thomas.openoura.cards.body.detectOxygenDips
import md.thomas.openoura.cards.body.fmtSignedF
import md.thomas.openoura.cards.body.fmtSignedValue
import md.thomas.openoura.cards.body.primaryNightsByWakeDate
import md.thomas.openoura.cards.rhythm.CalendarWindow
import md.thomas.openoura.cards.rhythm.ConsistencyMetric
import md.thomas.openoura.cards.rhythm.WeeklyMetricKind
import md.thomas.openoura.cards.rhythm.computeActivityClockSummary
import md.thomas.openoura.cards.rhythm.computeActivityCosinorCard
import md.thomas.openoura.cards.rhythm.computeBiphasicHarmonic
import md.thomas.openoura.cards.rhythm.computeChronotypeMctq
import md.thomas.openoura.cards.rhythm.computeCircadianTempProfile
import md.thomas.openoura.cards.rhythm.computeConsistencyCalendar
import md.thomas.openoura.cards.rhythm.computeDailyPeakDrift
import md.thomas.openoura.cards.rhythm.computeHrClockSummary
import md.thomas.openoura.cards.rhythm.computeHrCosinor
import md.thomas.openoura.cards.rhythm.computeNpcraAmplitude
import md.thomas.openoura.cards.rhythm.computePhaseAlignment
import md.thomas.openoura.cards.rhythm.computePolarEnergyRose
import md.thomas.openoura.cards.rhythm.computeSocialJetlagSummary
import md.thomas.openoura.cards.rhythm.computeStabilityFragmentation
import md.thomas.openoura.cards.rhythm.computeWeekdayWeekendContrast
import md.thomas.openoura.cards.rhythm.computeWeeklyRhythmSummary
import md.thomas.openoura.cards.rhythm.extractCompleteHourlyMetDays
import md.thomas.openoura.cards.rhythm.extractPrimarySleepEpisodes
import md.thomas.openoura.cards.rhythm.formatClockHm
import md.thomas.openoura.cards.rhythm.formatSignedDeltaF
import md.thomas.openoura.cards.rhythm.formatSignedMinutes
import md.thomas.openoura.cards.rhythm.formatUnsignedMinutes
import md.thomas.openoura.cards.rhythm.formatWholeHour
import md.thomas.openoura.cards.rhythm.forwardClockDiffHours
import md.thomas.openoura.cards.rhythm.parseIsoDate
import md.thomas.openoura.cards.rhythm.signedCircularDiffHours
import md.thomas.openoura.cards.rhythm.sliceConsistencyCalendar
import md.thomas.openoura.cards.rhythm.toNoonShiftedHour
import md.thomas.openoura.data.Summary
import md.thomas.openoura.data.Units
import md.thomas.openoura.trends.exactMedian
import md.thomas.openoura.trends.parseStoredLocalDay
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import java.util.TreeMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Plain-English beginner guides, honest provenance classifications, and full-history
 * `7D / 30D / 90D / 1Y / ALL` inspector builders for Batch B's 43 widgets:
 * - Activity (14 widgets: `activity:*`)
 * - Body (13 widgets: `body:*`)
 * - Rhythm (16 widgets: `rhythm:*`)
 */
object WidgetMetadataBatchB {

    private val entries: List<WidgetPlainMetadata> = listOf(
        // ── Activity (14 widgets) ────────────────────────────────────────────────────────────
        WidgetPlainMetadata(
            widgetId = "activity:activity_live_met",
            plainSubtitle = "Minute by minute movement effort today compared with sitting quietly.",
            whatItMeans = "A MET is a simple ratio comparing how hard you are moving right now against sitting still in a chair. Sitting quietly is 1.0 MET, an easy walk around the house is about 2.0 MET, a brisk walk is 3.0 to 5.0 MET, and jogging or climbing stairs fast reaches 6.0 MET or higher. Watching the live line shows when your day had real movement bursts versus long stretches at a desk.",
            whatMovesIt = "Brisk walks, stairs, housework, and workouts push the line above 3.0 MET, while desk work, driving, and couch time hold it near 1.0 MET. Taking the ring off to charge leaves a clean gap rather than fake zeros.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Ring firmware converts 3D finger accelerometer motion into minute MET values in raw tag 80 packets. Hand heavy tasks like typing or washing dishes can slightly lift low readings without full body walking.",
            formulaSummary = "Deduplicates minute MET samples (0.5 to 25.0 MET) from raw tag 80 on your latest synced day, splits minutes into sitting (<1.5), light (1.5 to 3.0), moderate (3.0 to 6.0), and vigorous (6.0+), and sums net MET minutes above 1.0.",
            summaryPaths = listOf("events[tag=80].met", "activity_profile"),
            citationKeys = listOf("Ainsworth 2011"),
        ),
        WidgetPlainMetadata(
            widgetId = "activity:activity_live_motion",
            plainSubtitle = "Raw moving seconds and motion levels captured by the ring accelerometer today.",
            whatItMeans = "Your ring checks for hand and body movement in 30 second windows all day and counts how many seconds inside each window had real motion. Even light fidgeting, standing up to pour water, or walking across a room shows up here before it ever qualifies as a workout. The moving percentage tells you what share of your observed day involved physical movement rather than complete stillness.",
            whatMovesIt = "Walking, chores, cooking, and standing breaks raise moving seconds per 30 second window, whereas reading, watching TV, or sleeping drops windows toward zero.",
            trustLevel = DataTrustLevel.SENSOR,
            trustNote = "Direct accelerometer active seconds from raw ring tag 71 (0 to 30 seconds per window) paired with periodic motion levels from tag 107.",
            formulaSummary = "Sums active motion_seconds and low_intensity seconds across 30 second tag 71 windows on your latest day, computes moving share as total moving seconds divided by observed window time, and falls back to tag 107 motion_levels when tag 71 is absent.",
            summaryPaths = listOf("events[tag=71].motion_seconds", "events[tag=107].motion_levels"),
            citationKeys = listOf("Migueles 2017", "Choi 2011"),
        ),
        WidgetPlainMetadata(
            widgetId = "activity:activity_vilpa",
            plainSubtitle = "Short 1 to 2 minute bursts of hard everyday effort like fast stairs.",
            whatItMeans = "You do not need a gym session to get cardiovascular benefit from hard effort. Researchers call 1 to 2 minute bursts of vigorous everyday movement VILPA, short for vigorous intermittent lifestyle physical activity, such as hurrying up a flight of stairs or carrying heavy groceries fast enough to breathe harder. In large wearable studies, hitting 3 to 4 of these short vigorous bursts per day tracked with noticeably better long term heart health even in people who did no formal exercise.",
            whatMovesIt = "Taking stairs briskly, walking fast uphill for a block, chasing a bus, or doing a quick set of bodyweight squats adds 1 to 2 minute bursts above 6.0 MET.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Detected from contiguous 1 to 2 minute runs at 6.0 MET or higher in raw tag 80 minute data. Missing minutes between packets split bursts rather than merging across gaps.",
            formulaSummary = "Scans consecutive minute MET readings on your latest day for unbroken 1 to 2 minute bouts at 6.0 MET or higher (daily target 3 bursts) alongside 1 to 5 minute brisk bouts at 3.0 MET or higher.",
            summaryPaths = listOf("events[tag=80].met", "activity_profile"),
            citationKeys = listOf("Stamatakis 2022", "Ainsworth 2011"),
        ),
        WidgetPlainMetadata(
            widgetId = "activity:activity_steps_tier",
            plainSubtitle = "Verified daily step count placed on the 5 tier Tudor-Locke activity scale.",
            whatItMeans = "Step tiers translate a raw step number into an everyday activity bracket: under 5,000 is sedentary, 5,000 to 7,499 is low active, 7,500 to 9,999 is somewhat active, 10,000 to 12,499 is active, and 12,500 or more is highly active. Large adult studies show health benefits rise steeply up through about 8,000 to 10,000 steps per day (or 6,000 to 8,000 for adults 60 and older) before leveling off. When verified step decoding is not enabled yet, this card stays gated instead of showing fake step guesses.",
            whatMovesIt = "Dedicated walks, errands on foot, pacing during phone calls, and post meal walks raise your daily count and pull your 7 day average upward.",
            trustLevel = DataTrustLevel.ESTIMATE,
            trustNote = "Ring 5 records encoded gait packets in tags 126 and 127 (real_step_event_feature_1 and 2) that require a dedicated step decoder. OpenHealth sets steps to null rather than fabricating 105 steps per minute from MET thresholds, so this card only renders verified step totals.",
            formulaSummary = "Reads verified daily steps from activity_daily.steps (ignoring null days instead of treating them as zero), classifies Tudor-Locke tiers, and computes 7 day and 30 day averages over observed days.",
            summaryPaths = listOf("activity_daily.*.steps", "profile.age", "events[tag=126,127]"),
            citationKeys = listOf("Tudor-Locke 2011", "Saint-Maurice 2020"),
        ),
        WidgetPlainMetadata(
            widgetId = "activity:activity_distance_miles",
            plainSubtitle = "Daily miles covered on foot, 7 and 30 day totals, and average stride in feet.",
            whatItMeans = "Distance converts your daily foot travel into statute miles so you can compare days and weeks in familiar road distances. It also divides distance by verified steps to show your average stride length in feet, which naturally stretches out when you walk briskly or run compared with slow indoor shuffling.",
            whatMovesIt = "Longer outdoor walks, runs, and hikes build daily and 7 day mileage, while faster walking cadences lengthen your average stride in feet.",
            trustLevel = DataTrustLevel.ESTIMATE,
            trustNote = "Ring 5 has no built in GPS, so distance comes from verified step counts scaled by stride length and converted to US miles. When verified step decoding from ring tags 126 and 127 is not enabled yet, distance stays null rather than guessing miles from METs.",
            formulaSummary = "Converts daily meters in activity_daily.distance_m to US miles (meters / 1609.344), sums observed days in rolling 7 day and 30 day calendar windows, and computes stride length in feet (3.28084 * meters / steps) within 0.5 to 8.0 ft.",
            summaryPaths = listOf("activity_daily.*.distance_m", "activity_daily.*.steps"),
            citationKeys = listOf("Tudor-Locke 2011", "Saint-Maurice 2020"),
        ),
        WidgetPlainMetadata(
            widgetId = "activity:activity_energy_pal",
            plainSubtitle = "Active movement kcal stacked on resting kcal plus your Physical Activity Level ratio.",
            whatItMeans = "Most of the calories you burn every day go toward keeping your heart, brain, and organs running at complete rest. Physical Activity Level, or PAL, divides your total daily kcal burn by that resting baseline so people of different body sizes can compare activity fairly: 1.40 to 1.69 is a typical desk day, 1.70 to 1.99 is moderately active, and 2.00 to 2.40 reflects heavy daily training or manual work.",
            whatMovesIt = "Sustained walking, cardio sessions, and staying on your feet across more hours add active kcal on top of your fixed resting burn and lift your PAL ratio.",
            trustLevel = DataTrustLevel.ESTIMATE,
            trustNote = "Active kcal scales minute MET values above rest by your profile weight, and resting kcal in activity_daily uses the Schofield weight and age BMR estimate. Treat kcal totals as consistent day to day estimates rather than lab metabolic cart measurements.",
            formulaSummary = "Computes resting kcal as total_kcal minus active_kcal, Physical Activity Level as total_kcal / resting_kcal, active share as active_kcal / total_kcal, and classifies FAO/WHO/UNU 2004 PAL bands.",
            summaryPaths = listOf("activity_daily.*.active_kcal", "activity_daily.*.total_kcal"),
            citationKeys = listOf("FAO/WHO/UNU 2004", "Ainsworth 2011"),
        ),
        WidgetPlainMetadata(
            widgetId = "activity:activity_streaks_bests",
            plainSubtitle = "Consecutive 7,500 and 10,000 step streaks plus all time single day highs.",
            whatItMeans = "Streaks measure how many calendar days in a row you cleared 7,500 or 10,000 verified steps without missing a day, while personal bests bookmark your highest single day steps, miles, and active kcal on record. Seeing your current run next to your all time longest streak makes it easy to spot whether your routine is holding steady this week. If verified step decoding is not enabled yet, step streaks pause cleanly while your peak active kcal best still updates.",
            whatMovesIt = "Clearing 7,500 or 10,000 verified steps every day extends your active streak, while a rest day below 7,500 or an unsynced gap resets the current counter to zero without erasing your all time record.",
            trustLevel = DataTrustLevel.ESTIMATE,
            trustNote = "Step streaks only count non null verified step days and never treat MET guesses or null step days as zero step streaks while tags 126 and 127 await verified decoding.",
            formulaSummary = "Counts consecutive calendar days meeting 7,500 and 10,000 steps (calendar gaps break streaks) and finds all time maximums for steps, miles (distance_m / 1609.344), and active kcal.",
            summaryPaths = listOf("activity_daily.*.steps", "activity_daily.*.distance_m", "activity_daily.*.active_kcal"),
            citationKeys = listOf("Tudor-Locke 2011", "Saint-Maurice 2020"),
        ),
        WidgetPlainMetadata(
            widgetId = "activity:activity_intensity_zones",
            plainSubtitle = "Daily breakdown across sitting, light, moderate, and vigorous movement.",
            whatItMeans = "Every day's 15 minute movement blocks are sorted into four effort zones: sitting or sleeping, light everyday movement like slow walking or cooking, moderate effort like brisk walking, and vigorous effort like running or fast stairs. Stacking those zones side by side across the last two weeks shows whether active days come from steady light movement all day or one concentrated workout.",
            whatMovesIt = "Replacing seated hours with light chores expands the light band, brisk walks grow moderate minutes, and runs or hard intervals add vigorous minutes at the top of the bar.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Derived from 96 daily 15 minute movement buckets in activity_profile. Because each bucket averages 15 minutes, a 1 minute sprint inside a 14 minute rest block averages out lower than on the 1 minute live stream.",
            formulaSummary = "Classifies each day's 15 minute activity_profile buckets into <1.5 (sitting/rest), 1.5 to <3.0 (light), 3.0 to <6.0 (moderate), and >=6.0 (vigorous), and averages each zone over the trailing 7 days.",
            summaryPaths = listOf("activity_profile", "activity_daily"),
            citationKeys = listOf("Ainsworth 2011", "Troiano 2008"),
        ),
        WidgetPlainMetadata(
            widgetId = "activity:activity_who_goal",
            plainSubtitle = "Rolling 7 day moderate and vigorous minutes against the 150 minute WHO target.",
            whatItMeans = "The World Health Organization recommends adults get at least 150 to 300 minutes of moderate movement per week, where every minute of vigorous effort counts double because it works your heart roughly twice as hard. This card totals your trailing 7 calendar days on that exact 1x moderate plus 2x vigorous scale so you can see where your week stands without waiting for Monday.",
            whatMovesIt = "A 30 minute brisk walk adds 30 weighted minutes, while a 20 minute run adds 40 weighted minutes toward the 150 minute baseline and 300 minute optimal mark.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Computed over observed days in the trailing 7 calendar day window from activity_profile (requires at least 3 days in window). Missing days are not padded with fake activity.",
            formulaSummary = "Sums moderate minutes (3.0 to <6.0) plus 2 times vigorous minutes (>=6.0) over the last 7 calendar days against 150m and 300m WHO targets, and sums active MET minutes against IPAQ 600 and 3,000 thresholds.",
            summaryPaths = listOf("activity_profile"),
            citationKeys = listOf("Bull 2020", "IPAQ 2003"),
        ),
        WidgetPlainMetadata(
            widgetId = "activity:activity_peak_mx",
            plainSubtitle = "Minimum effort held across your busiest 15, 30, 60, and 120 minutes of the day.",
            whatItMeans = "Traditional workout trackers miss active days when your effort is spread across ten separate walks or stair climbs. Peak Intensity MX (M15, M30, M60, and M120) sorts all of your 15 minute blocks from hardest to easiest and asks how hard you were moving in your top 15, 30, 60, and 120 minutes combined, regardless of whether they happened back to back. If your M30 is 3.5 MET, you accumulated at least 30 minutes at a brisk walk pace or faster today.",
            whatMovesIt = "Any brisk walk, bike commute, run, or active errand raises your top buckets; longer workouts lift M60 and M120, while short hard efforts mainly lift M15 and M30.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Calculated directly by ranking each day's 15 minute activity_profile buckets and comparing today against your 7 day median.",
            formulaSummary = "Sorts valid 15 minute buckets on each day in descending order, picks the k-th bucket where k = ceil(X / bucketMinutes) for X in {15, 30, 60, 120}, and plots today alongside your trailing 7 day median.",
            summaryPaths = listOf("activity_profile"),
            citationKeys = listOf("Rowlands 2019"),
        ),
        WidgetPlainMetadata(
            widgetId = "activity:activity_sitting_bouts",
            plainSubtitle = "Longest unbroken waking sitting stretches, 30m+ and 60m+ bouts, and movement breaks.",
            whatItMeans = "Two days with 9 hours of total sitting affect your body differently if one day is broken up every 25 minutes and the other has three 3 hour desk marathons. This card trims out your overnight sleep hours first so sleep never counts as sitting, then measures your longest unbroken waking stillness stretch and how many sitting blocks ran past 30 and 60 minutes.",
            whatMovesIt = "Standing up to walk for a couple of minutes every half hour splits a 60 minute sitting block into two shorter bouts and adds a movement break.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Uses your observed wake and bedtime from summary.nights (defaulting to 07:00 to 23:00 when sleep times are missing) over 15 minute activity_profile bins.",
            formulaSummary = "Filters 15 minute activity_profile bins to each day's waking window, finds contiguous runs below 1.5 to compute total waking sitting time, longest bout, bouts >=30m and >=60m, and break transitions back to >=1.5.",
            summaryPaths = listOf("activity_profile", "nights.*.start", "nights.*.end"),
            citationKeys = listOf("Tremblay 2017", "Diaz 2017"),
        ),
        WidgetPlainMetadata(
            widgetId = "activity:activity_active_hours",
            plainSubtitle = "How many waking clock hours included real movement toward a 12 hour daily goal.",
            whatItMeans = "An intense morning workout followed by 11 straight hours in a chair still leaves most of your waking hours completely still. Active Hours counts how many separate waking clock hours had at least one 15 minute block of light or brisk movement, aiming for 12 active hours across a typical 16 hour waking day.",
            whatMovesIt = "Spreading short walks, errands, chores, or standing breaks across morning, afternoon, and evening lights up additional clock hours.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Scoped strictly to waking hours resolved from summary.nights so tossing and turning asleep at 03:00 never counts as an active hour.",
            formulaSummary = "Finds the highest 15 minute activity_profile bin inside each waking clock hour and counts hours reaching >=1.5 (move hours, target 12) and >=3.0 (brisk hours).",
            summaryPaths = listOf("activity_profile", "nights.*.start", "nights.*.end"),
            citationKeys = listOf("Ainsworth 2011", "Tremblay 2017"),
        ),
        WidgetPlainMetadata(
            widgetId = "activity:activity_workouts",
            plainSubtitle = "Exercise sessions automatically recognized from sustained motion and heart rate.",
            whatItMeans = "When sustained rhythmic movement looks like a structured walk, run, ride, or workout with at least 50 percent confidence, the on device activity detector logs the session start time, duration, and activity label here. It totals your weekly workout minutes over a rolling 7 day window and shows which activity types make up most of your training time.",
            whatMovesIt = "Continuous bouts of walking, running, cycling, or gym cardio lasting 10 minutes or longer trigger automatic session detection when the on device model is bundled.",
            trustLevel = DataTrustLevel.ESTIMATE,
            trustNote = "Populated by the on device automatic activity classifier when present (empty in the model free lite build). Stationary strength work with little finger motion can go undetected.",
            formulaSummary = "Filters summary.workouts to sessions with confidence >=0.5 and duration >0 min, aggregates rolling 7 day session count and minutes from your latest workout date, and ranks activity labels by total minutes.",
            summaryPaths = listOf("workouts"),
            citationKeys = listOf("Bull 2020", "Ainsworth 2011"),
        ),
        WidgetPlainMetadata(
            widgetId = "activity:intraday_pace_cone",
            plainSubtitle = "Cumulative movement today from wake to now against your 14 day band and bedtime forecast.",
            whatItMeans = "Instead of waiting until midnight to find out you had a quiet day, this chart adds up your active movement from the moment you woke up through the current hour and compares that rising curve against where you usually sit by this exact time of day. From the current hour forward, a shaded fan projects where you will likely land by bedtime if the rest of your afternoon follows your usual 14 day pace.",
            whatMovesIt = "An early walk bends today's solid line above your shaded 14 day middle band (Ahead of pace), while a long quiet morning drops it below the 25th percentile floor until afternoon movement catches you up.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Merges live minute tag 80 METs with 15 minute activity_profile bins. Before 3 prior days exist, compares against a steady 150 net MET minute daily reference line.",
            formulaSummary = "Accumulates net MET minutes above rest across 15 minute waking slots from wake to now, computes 25th, 50th, and 75th percentile cumulative curves across up to 14 prior days, and adds historical remaining increments to project a bedtime cone.",
            summaryPaths = listOf("events[tag=80].met", "activity_profile", "nights"),
            citationKeys = listOf("Saint-Maurice 2020", "Tudor-Locke 2011"),
        ),

        // ── Body (13 widgets) ────────────────────────────────────────────────────────────────
        WidgetPlainMetadata(
            widgetId = "body:body_live_skin_temp",
            plainSubtitle = "Current finger skin temperature in °F, today's low to high span, and hourly warming rate.",
            whatItMeans = "Finger skin temperature is not the same as an oral thermometer reading under your tongue. Your core stays near 98.6°F, while your hands act like a radiator that opens and closes blood vessels all day to dump or save heat, so healthy finger skin routinely swings between 86°F and 99°F. Watching the live reading and hourly rate shows whether your hands are currently conserving heat or warming up.",
            whatMovesIt = "Cold rooms, air conditioning, caffeine, and mental stress narrow finger blood vessels and cool the reading into the 80s°F, while warm rooms, meals, exercise recovery, and getting drowsy before bed warm it toward 96°F to 98°F.",
            trustLevel = DataTrustLevel.SENSOR,
            trustNote = "Direct thermistor readings from ring tags 70 (temp_event) and 105 (temp_period) converted to °F. Ambient air and cold water on your hands directly affect daytime finger temperature.",
            formulaSummary = "Filters raw thermistor samples to physiological skin bounds (68.0 to 109.4°F), isolates the latest local calendar day for min, median, and max °F, and fits a trailing 60 minute linear slope in °F/hr across spans of 5+ minutes.",
            summaryPaths = listOf("events[tag=70,105]", "telemetry.tempsC"),
            citationKeys = listOf("Kräuchi 2007", "Kistler 1998"),
        ),
        WidgetPlainMetadata(
            widgetId = "body:body_raw_thermal_trace",
            plainSubtitle = "Continuous finger skin temperature curve in °F across your synced sensor history.",
            whatItMeans = "This trace plots your synced finger temperature stream end to end in Fahrenheit along with your middle 50 percent band. Daytime valleys and flat overnight plateaus stand out right away: during the day your hands cool and warm with every room and activity change, whereas under blankets at night your finger warms up into a much narrower, steadier band.",
            whatMovesIt = "Going outdoors in cool weather, washing hands, workouts, and falling asleep create the largest swings across the continuous trace.",
            trustLevel = DataTrustLevel.SENSOR,
            trustNote = "Direct hardware thermistor stream (tags 70 and 105) downsampled evenly for display without smoothing away real drops or peaks.",
            formulaSummary = "Sorts valid skin temperature samples (68.0 to 109.4°F) chronologically, computes overall min, 25th, 50th, and 75th percentiles, max, and middle spread (IQR) in °F, and downsamples to at most 120 points.",
            summaryPaths = listOf("events[tag=70,105]", "telemetry.tempsC"),
            citationKeys = listOf("Kräuchi 2007", "Harding 2019"),
        ),
        WidgetPlainMetadata(
            widgetId = "body:body_nightly_temp_deviation",
            plainSubtitle = "Last night's sleeping skin temperature offset in °F against your prior 30 day baseline.",
            whatItMeans = "Sleeping under covers isolates your finger from daytime air swings, making overnight skin temperature much more useful for spotting internal body shifts than daytime readings. Instead of showing a raw thermometer number, this card shows how many degrees Fahrenheit warmer or cooler you slept last night compared with your own rolling 30 night average. Shifts beyond +0.9°F often show up when your immune system is working harder, after late alcohol, or across menstrual cycle phases.",
            whatMovesIt = "Coming down with a cold, poor recovery, heavy late meals, alcohol, hot bedrooms, or luteal cycle hormones push nightly temperature above baseline, while cool bedrooms and deep recovery sit near or slightly below zero.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Strictly causal baseline: each night is compared only against up to 30 prior nights so tonight's spike never pulls up its own baseline. Wellness shift indicator only, not a clinical fever thermometer.",
            formulaSummary = "Converts primary nightly skin_temp to °F, subtracts the median of prior nights within 30 calendar days, computes a scaled MAD z score (delta / (1.4826 * MAD)), and flags shifts at >=0.9°F or >=2.0 sigma.",
            summaryPaths = listOf("nights.*.skin_temp"),
            citationKeys = listOf("Mason 2022"),
        ),
        WidgetPlainMetadata(
            widgetId = "body:body_thermal_stability",
            plainSubtitle = "14 night skin temperature spread in °F, 7 day drift slope, and warm night streaks.",
            whatItMeans = "A single warm night can just mean a heavy blanket, whereas three warm nights in a row with an upward weekly slope usually points to a real multi day shift in recovery, cycle phase, or immune load. This card tracks how tightly your last 14 nights cluster in °F and fits a 7 day trend line in °F per week so slow multi day climbs are easy to distinguish from one off noise.",
            whatMovesIt = "Consistent bedroom temperatures and steady sleep schedules tighten your 14 night spread under 0.4°F, while travel, illness onset, cycle shifts, or erratic bedtimes widen the spread and steepen the 7 day slope.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Requires at least 5 nights with skin temperature and at least 4 nights inside the trailing 7 calendar days before reporting a weekly °F slope.",
            formulaSummary = "Computes 14 night sample standard deviation and IQR in °F, fits ordinary least squares regression across calendar days in the last 7 days (slope * 7 = °F/week), and counts consecutive recent nights >= +0.5°F over causal baseline.",
            summaryPaths = listOf("nights.*.skin_temp"),
            citationKeys = listOf("Maijala 2019", "Mason 2022"),
        ),
        WidgetPlainMetadata(
            widgetId = "body:body_overnight_temp_curve",
            plainSubtitle = "Finger warming as you fall asleep, middle night plateau, and cooling before you wake.",
            whatItMeans = "To fall asleep smoothly, your brain has to drop its internal core temperature by sending warm blood out to your hands and feet. On the ring, that shows up in reverse as a sharp rise in finger skin temperature during the first quarter of the night, a warm steady plateau through the middle of sleep, and a gentle cooldown shortly before you wake up.",
            whatMovesIt = "Going to bed relaxed in a cool room with warm blankets produces a clean bedtime finger warming rise, while cold feet, late caffeine, stress, or late workouts can delay that initial warming.",
            trustLevel = DataTrustLevel.SENSOR,
            trustNote = "Reads the within night series.temp array in °F and honors series.temp_span when temperature coverage covers only part of the sleep window.",
            formulaSummary = "Converts overnight series.temp samples to °F, splits the trace into sleep onset (first 25%), plateau (middle 50%), and pre wake (final 25%), and overlays a 20 bin personal median curve once 3+ nights exist.",
            summaryPaths = listOf("nights.*.series.temp", "nights.*.series.temp_span"),
            citationKeys = listOf("Kräuchi 2007", "Harding 2019"),
        ),
        WidgetPlainMetadata(
            widgetId = "body:body_respiratory_rate",
            plainSubtitle = "Overnight sleeping breaths per minute compared with your 30 day baseline.",
            whatItMeans = "While you sleep, your breathing runs on autopilot without talking, posture changes, or conscious control, which makes nocturnal breathing rate one of the steadiest body signals on a wearable. Most healthy adults average somewhere between 12 and 20 breaths per minute asleep, and your personal number usually stays within about 1 breath per minute of its normal baseline from night to night.",
            whatMovesIt = "Respiratory infections, allergies, congestion, high altitude, hard late workouts, or alcohol commonly lift overnight breathing by 1.5 to 4 breaths per minute above your usual baseline.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Derived from subtle beat to beat timing waves in the optical pulse signal (respiratory sinus arrhythmia), not a chest strap airflow sensor.",
            formulaSummary = "Filters primary nightly breath_rate to 6.0 to 40.0 breaths/min, compares the latest night against the causal median of up to 30 prior days, and flags shifts of >=1.5 breaths/min or readings outside the 12 to 20 adult band.",
            summaryPaths = listOf("nights.*.breath_rate"),
            citationKeys = listOf("Natarajan 2021", "Chourpiliadis 2023"),
        ),
        WidgetPlainMetadata(
            widgetId = "body:body_respiratory_stability",
            plainSubtitle = "Night to night steadiness of your sleeping breath rate and 3 night shifts.",
            whatItMeans = "Because sleeping breathing rate barely budges during a normal week, even a modest upward jump that holds for two or three nights in a row stands out clearly. This card plots each night's difference from your prior baseline inside a ±1.5 breath per minute corridor so you can separate a single restless night from a sustained multi night rise.",
            whatMovesIt = "Steady recovery and clear airways keep night to night variation under 0.5 breaths per minute, whereas early colds, asthma flare ups, smoky air, or travel to higher elevation push consecutive bars above the +1.5 line.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Wellness trend check over optical pulse derived breath rates; sustained shifts are not a medical diagnosis.",
            formulaSummary = "Computes 14 night sample SD, IQR, and coefficient of variation (SD / mean * 100%) over primary nightly breath_rate, plus a 3 night rolling mean shift against the strictly preceding 30 day median.",
            summaryPaths = listOf("nights.*.breath_rate"),
            citationKeys = listOf("Miller 2020", "Natarajan 2021"),
        ),
        WidgetPlainMetadata(
            widgetId = "body:body_spo2_summary",
            plainSubtitle = "Overnight blood oxygen average and low point from an uncalibrated Ring 5 light curve.",
            whatItMeans = "During sleep, your ring shines red and infrared light into your finger to estimate how much oxygen your red blood cells are carrying. Because OpenHealth currently converts Ring 5's raw light ratio with a generic textbook curve rather than a factory Gen 5 calibration table, a healthy night on Ring 5 often reads 92% to 94% instead of the 96% to 99% you would see on a medical fingertip clip. Focus on how tonight compares with your own personal multi night median rather than treating 92% or 93% as a clinical low.",
            whatMovesIt = "Sleeping at higher altitude, nasal congestion, sleeping flat on your back, alcohol, or a loose cold ring finger can lower your nightly reading relative to your own personal median.",
            trustLevel = DataTrustLevel.UNCALIBRATED,
            trustNote = "Ring 5 emits raw red to infrared ratios (R) in spo2_r_pi_event, converted via an uncalibrated generic quadratic (105.2 - 5.1*R - 13.4*R², clamped to 85% to 100%). Readings commonly sit several percentage points below a clinical pulse oximeter.",
            formulaSummary = "Reads primary nightly spo2_mean and series.spo2 (70% to 100%), computes overnight nadir, personal multi night median, share of samples >=95%, and wearable T90 (share <90%).",
            summaryPaths = listOf("nights.*.spo2_mean", "nights.*.series.spo2"),
            citationKeys = listOf("Gries & Brooks 1996"),
        ),
        WidgetPlainMetadata(
            widgetId = "body:body_spo2_dips",
            plainSubtitle = "Count of temporary 3% overnight oxygen drops relative to your rolling sleep level.",
            whatItMeans = "Even though Ring 5's absolute oxygen percentage is uncalibrated, temporary drops within the same night still show when your finger reading dipped by 3 percentage points or more below the minutes right before it and then bounced back. Dividing those dips by your hours in bed gives a rough dips per hour rate to compare one night against another.",
            whatMovesIt = "Heavy snoring, nasal stuffiness, alcohol before bed, back sleeping, or pressing on your hand in a way that briefly pinches finger blood flow can increase temporary dips.",
            trustLevel = DataTrustLevel.UNCALIBRATED,
            trustNote = "Relative dip detector on an uncalibrated finger optical trace. Motion artifacts and cold fingers can mimic dips, and this is never a clinical Oxygen Desaturation Index (ODI) or sleep apnea test.",
            formulaSummary = "Runs a hysteresis state machine over overnight series.spo2 samples (minimum 10 samples), counting drops >=3.0% below the trailing 10 sample 90th percentile until >=2.0% rebound or return within 1.5% of baseline, divided by in_bed_h.",
            summaryPaths = listOf("nights.*.series.spo2", "nights.*.in_bed_h"),
            citationKeys = listOf("Berry 2012", "Chung 2012"),
        ),
        WidgetPlainMetadata(
            widgetId = "body:body_symptom_radar",
            plainSubtitle = "Combined overnight check across skin temperature, breathing rate, resting pulse, and HRV.",
            whatItMeans = "When your body fights off an infection, recovers from travel, or absorbs heavy physiological stress, several overnight signals tend to move at once: skin temperature creeps up, breathing speeds up, resting heart rate rises, and heart rate variability drops. Symptom Radar checks all four signals side by side against your own personal normal bands so you can see whether one noisy number moved alone or multiple systems shifted together.",
            whatMovesIt = "Early illness, poor sleep after late alcohol, heat exhaustion, or unusually hard back to back training days commonly push two or more of the four overnight signals outside their usual bands.",
            trustLevel = DataTrustLevel.ESTIMATE,
            trustNote = "Uses the on device symptom model when bundled or causal MAD scaled baseline z scores from oura-summary. Wellness strain check only, never a medical diagnosis.",
            formulaSummary = "Evaluates four primary sleep biomarkers (skin temperature offset in °F, breath rate in br/m, lowest heart rate in bpm, and HRV in ms) against personal causal baselines and summarizes minor vs major multi signal shifts.",
            summaryPaths = listOf("illness", "symptoms", "nights"),
            citationKeys = listOf("Mishra 2020", "Radin 2020", "Mason 2022"),
        ),
        WidgetPlainMetadata(
            widgetId = "body:body_mass_range",
            plainSubtitle = "Profile BMI placement, WHO weight band in lbs, and Devine reference weight.",
            whatItMeans = "Body Mass Index (BMI) is a quick height to weight screening ratio, shown here alongside the World Health Organization's 18.5 to 24.9 healthy weight span in pounds for your exact height in feet and inches plus the Devine clinical reference weight used in pharmacy dosing. Because BMI only knows your total scale weight, athletic people with extra muscle often land in the overweight band even with low body fat.",
            whatMovesIt = "Updating your weight in lbs or height in ft and in inside your local profile recalculates your BMI placement and pound ranges immediately.",
            trustLevel = DataTrustLevel.ESTIMATE,
            trustNote = "Calculated strictly from your entered profile height, weight, and sex, with no direct body composition sensor on the ring.",
            formulaSummary = "Computes BMI from profile weight and height, maps WHO (2000) 18.5 to 24.9 healthy bounds into lbs for your height, and computes Devine (1974) reference weight in lbs.",
            summaryPaths = listOf("profile.height_m", "profile.weight_kg", "profile.sex"),
            citationKeys = listOf("WHO 2000", "Devine 1974"),
        ),
        WidgetPlainMetadata(
            widgetId = "body:body_resting_metabolism",
            plainSubtitle = "Estimated daily kcal burned at complete rest (Mifflin-St Jeor) and body surface area in ft².",
            whatItMeans = "Your Basal Metabolic Rate (BMR) is the baseline energy in kcal per day your organs, brain, and muscles burn if you lay still in bed for 24 hours without digesting food or moving. Body Surface Area (BSA) estimates the total outside skin area of your body in square feet, which doctors and physiologists use to scale heat loss and cardiac output across different body builds.",
            whatMovesIt = "Heavier body weight and taller height raise resting kcal burn and surface area in ft², while older age gradually lowers estimated resting metabolism by about 5 kcal per day each year.",
            trustLevel = DataTrustLevel.ESTIMATE,
            trustNote = "Uses the Mifflin-St Jeor (1990) and Mosteller (1987) equations from profile height, weight, age, and sex. Note that activity_daily.total_kcal in the Rust summary uses a simpler Schofield weight and age BMR estimate, so the two resting numbers can differ slightly.",
            formulaSummary = "Computes Mifflin-St Jeor resting burn in kcal/day (and kcal/hr, kcal/lb/day) and Mosteller body surface area in ft², compared against the 18.6 ft² clinical reference adult.",
            summaryPaths = listOf("profile.height_m", "profile.weight_kg", "profile.age", "profile.sex"),
            citationKeys = listOf("Mifflin-St Jeor 1990", "Mosteller 1987"),
        ),
        WidgetPlainMetadata(
            widgetId = "body:body_compartments",
            plainSubtitle = "Equation estimates for lean mass in lbs, body water in gallons, and body fat share.",
            whatItMeans = "This card breaks your total profile weight in pounds into three textbook compartments using published clinical equations: lean body mass (muscle, bone, organs, and water), total body water in US gallons, and estimated adult body fat percentage. It gives a rough sense of typical proportions for someone of your height, weight, age, and sex.",
            whatMovesIt = "Changes to your profile weight, height, or age shift the equation outputs; building muscle at the same scale weight will not show up here without a dedicated body composition scan.",
            trustLevel = DataTrustLevel.ESTIMATE,
            trustNote = "Population regression estimates from Boer (1984), Watson (1980), and Deurenberg (1991) using height, weight, age, and sex only, not a DEXA or bioimpedance measurement.",
            formulaSummary = "Evaluates Boer lean body mass converted to lbs, Watson total body water converted to US gallons, and Deurenberg adult body fat percentage (ages 18+).",
            summaryPaths = listOf("profile.height_m", "profile.weight_kg", "profile.age", "profile.sex"),
            citationKeys = listOf("Boer 1984", "Watson 1980", "Deurenberg 1991"),
        ),

        // ── Rhythm (16 widgets) ──────────────────────────────────────────────────────────────
        WidgetPlainMetadata(
            widgetId = "rhythm:hr_clock",
            plainSubtitle = "Typical heart rate median and min to max range across all 24 hours of the clock.",
            whatItMeans = "Folding your pulse readings onto a single 24 hour clock shows your heart's daily tide: low and quiet in the early morning hours before dawn, climbing through the morning as you get moving, and settling back down in the late evening. The difference between your highest daytime hour and lowest overnight hour is your daily heart rate swing.",
            whatMovesIt = "Consistent sleep times, daytime walks, and regular workouts carve a clear gap between active daytime hours and calm overnight hours, while late meals, stress, or shift work flatten the curve.",
            trustLevel = DataTrustLevel.SENSOR,
            trustNote = "Built directly from optical pulse hourly bins in Core.hourlyHr without filling missing charging hours with synthetic values.",
            formulaSummary = "Groups recorded hourly heart rate bins by local clock hour 00 to 23, computing median, min, and max bpm per hour plus peak to trough diurnal swing.",
            summaryPaths = listOf("hourlyHr.bins"),
            citationKeys = listOf("Bowman 2021", "Ostchega 2011"),
        ),
        WidgetPlainMetadata(
            widgetId = "rhythm:activity_clock",
            plainSubtitle = "Which hours of the 24 hour clock carry your highest and quietest movement.",
            whatItMeans = "This chart stacks all of your recorded days onto one 24 hour timeline to reveal your personal movement habits: when you typically ramp up in the morning, when your busiest hour hits, and when you wind down for bed. The shaded middle 50 percent band shows which hours follow a tight routine versus which hours vary wildly from day to day.",
            whatMovesIt = "Regular commute walks, lunch breaks, or afternoon workouts build a clear peak around those hours, while erratic schedules widen the shaded band.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Aggregates 15 minute activity_profile buckets into 24 hourly averages per day before taking the multi day median and 25th to 75th percentile band.",
            formulaSummary = "Computes 24 hourly movement means for each valid day in activity_profile, then extracts the median and P25 to P75 spread for every clock hour 00 to 23.",
            summaryPaths = listOf("activity_profile"),
            citationKeys = listOf("Feng 2023", "Ainsworth 2011"),
        ),
        WidgetPlainMetadata(
            widgetId = "rhythm:temp_clock",
            plainSubtitle = "Hourly finger skin temperature pattern in °F and evening warming before sleep.",
            whatItMeans = "Finger skin runs on an upside down clock compared with core body temperature: during busy daytime hours your hands often stay cooler to hold heat inside your core, then in the late evening blood vessels in your fingers open up to release heat so you can fall asleep, keeping finger temperature warm all night. This 24 hour profile measures that night versus day temperature flip in Fahrenheit.",
            whatMovesIt = "Dimming lights and winding down on a regular bedtime schedule triggers earlier evening finger warming, while cold offices cool daytime hours and late stress delays the evening rise.",
            trustLevel = DataTrustLevel.SENSOR,
            trustNote = "Uses equal weight daily medians per clock hour from raw thermistor tags 70 and 105 so one dense sync day never dominates your 24 hour curve.",
            formulaSummary = "Converts valid tempsC readings (68.0 to 109.4°F) into per day hourly medians, aggregates P25, median, and P75 across days for hours 00 to 23, and subtracts daytime mean (09:00 to 17:59) from night mean (20:00 to 05:59).",
            summaryPaths = listOf("events[tag=70,105]", "telemetry.tempsC"),
            citationKeys = listOf("Kräuchi 2007", "Harding 2019"),
        ),
        WidgetPlainMetadata(
            widgetId = "rhythm:activity_cosinor",
            plainSubtitle = "Smooth 24 hour wave fitted to your daily movement to find your center peak hour.",
            whatItMeans = "Real days are noisy, so a single errands spike at 10 AM can disguise the true center of your active day. A cosinor fit lays a smooth 24 hour wave over your hourly movement to pull out three clean numbers: your all day average effort (called MESOR), how tall the daily rise and fall is (amplitude), and the exact clock time your daily wave crests (acrophase).",
            whatMovesIt = "Morning outdoor light and daytime movement shift the wave peak earlier and grow its height, while late night activity and sedentary afternoons flatten the wave and push the peak later.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Uses only complete 24 hour activity_profile days so partial wear days cannot skew the wave peak.",
            formulaSummary = "Fits a 24 hour least squares cosine curve y(t) = MESOR + A * cos(2*pi*(t - acrophase)/24) over multi day hourly movement means, reporting MESOR, amplitude, peak hour, trough hour, and R².",
            summaryPaths = listOf("activity_profile"),
            citationKeys = listOf("Refinetti 2007", "Cornelissen 2014"),
        ),
        WidgetPlainMetadata(
            widgetId = "rhythm:hr_cosinor",
            plainSubtitle = "Smooth 24 hour wave finding your daytime pulse peak, overnight low, and lag vs movement.",
            whatItMeans = "Just like movement, your heart rate follows an internal 24 hour wave governed by your body clock as well as your activity. Fitting a smooth 24 hour wave across your hourly heart rate finds the clock time your pulse typically peaks during the day, when it bottoms out overnight, and how many minutes your heart rate peak trails or leads your movement peak.",
            whatMovesIt = "Late workouts, heavy evening dinners, alcohol, or staying up past midnight push both your daytime pulse crest and overnight low point later on the clock.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Requires at least 18 observed clock hours spanning all four 6 hour blocks of the day so daytime only wear never extrapolates a fake overnight low.",
            formulaSummary = "Solves exact 3x3 general least squares 24 hour cosinor normal equations over observed hourly heart rate medians and computes signed circular lag in minutes against your activity cosinor peak.",
            summaryPaths = listOf("hourlyHr.bins", "activity_profile"),
            citationKeys = listOf("Refinetti 2007", "Bowman 2021"),
        ),
        WidgetPlainMetadata(
            widgetId = "rhythm:biphasic_rhythm",
            plainSubtitle = "Tests whether your day has one broad activity peak or splits around an afternoon dip.",
            whatItMeans = "Many people do not move in one smooth arch across the day; instead, they have a morning burst, a quiet post lunch slump between 11:00 and 17:00, and a second burst in the late afternoon or evening. Adding a 12 hour wave on top of the 24 hour wave measures how strong that two peak pattern is and pinpoints the clock time of your midday dip.",
            whatMovesIt = "Morning and evening commutes or workouts separated by afternoon desk hours or naps create a clear two peak (biphasic) curve, whereas steady midday movement produces a single broad peak.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Requires at least 3 complete 24 hour activity_profile days.",
            formulaSummary = "Fits an orthogonal two harmonic Fourier model (24h + 12h cosine/sine components) to your 24 hour mean movement profile, computing the 12h/24h amplitude ratio, midday dip hour (11:00 to 17:00), and combined R².",
            summaryPaths = listOf("activity_profile"),
            citationKeys = listOf("Cornelissen 2014", "Monk 2005"),
        ),
        WidgetPlainMetadata(
            widgetId = "rhythm:phase_alignment",
            plainSubtitle = "24 hour dial lining up your sleep midpoint, quietest rest, pulse low, and movement peak.",
            whatItMeans = "A well synchronized body clock spaces your daily anchors evenly around the 24 hour dial: your quietest 5 hours of movement and lowest heart rate sit right near the middle of your sleep window, and your daytime activity wave crests roughly 10 to 14 hours later in the afternoon. When those markers pull apart on the dial, your sleep schedule and daytime routine are tugging in different directions.",
            whatMovesIt = "Waking at a consistent time, getting morning daylight, and keeping intense workouts out of late night hours pulls your sleep midpoint, heart rate low, and afternoon peak into alignment.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Combines at least 3 primary sleeps and 3 complete 24 hour activity days, adding the heart rate low marker once 18+ clock hours of pulse coverage exist.",
            formulaSummary = "Computes forward elapsed hours from median sleep midpoint to activity cosinor peak (9.5 to 14.0h aligned band) plus signed circular offsets in minutes for L5 rest center and HR nadir.",
            summaryPaths = listOf("nights.*.start", "nights.*.end", "activity_profile", "hourlyHr.bins"),
            citationKeys = listOf("Roenneberg 2012", "Refinetti 2007"),
        ),
        WidgetPlainMetadata(
            widgetId = "rhythm:npcra_m10_l5",
            plainSubtitle = "Contrast between your busiest 10 hours of the day (M10) and quietest 5 hours (L5).",
            whatItMeans = "Unlike a smooth wave fit, this method makes zero assumptions about the shape of your day. It simply slides a 10 hour window around the clock to find your most active 10 hour stretch (M10), slides a 5 hour window to find your most restful 5 hours (L5), and scores the contrast between them from 0 to 1 (Relative Amplitude). A score near 0.75 or higher means active days paired with deep, still nights.",
            whatMovesIt = "Active daytime walking combined with uninterrupted, restful sleep pushes Relative Amplitude closer to 1.0, while sedentary days or restless nights pull the two windows closer together.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Wraps cleanly across midnight across 96 fifteen minute bins over at least 3 complete 24 hour activity days.",
            formulaSummary = "Averages complete daily profiles into 96 fifteen minute bins, finds circular sliding window maxima for 10h (M10, 40 bins) and minima for 5h (L5, 20 bins), and computes RA = (M10 - L5) / (M10 + L5).",
            summaryPaths = listOf("activity_profile"),
            citationKeys = listOf("Van Someren 1999", "Witting 1990"),
        ),
        WidgetPlainMetadata(
            widgetId = "rhythm:is_iv_stability",
            plainSubtitle = "How closely your daily routine repeats across days (IS) and how smooth each day is (IV).",
            whatItMeans = "Two plain scores summarize how orderly your daily rhythm is without fitting any curves. Interdaily Stability (IS, 0 to 1) checks whether 9 AM today looks like 9 AM on all your other days; closer to 1 means a rock steady daily routine. Intradaily Variability (IV, 0 to 2) checks how choppy each individual day is when you bounce back and forth between stillness and movement; lower IV means consolidated daytime energy and consolidated nighttime rest rather than scattered naps and nighttime wakeups.",
            whatMovesIt = "Keeping consistent wake, meal, walk, and bed times raises IS above 0.60, while frequent daytime naps or fragmented overnight sleep push IV above 1.10.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Computed directly from complete 24 hour hourly movement series across at least 3 days following Van Someren (1999).",
            formulaSummary = "Computes Interdaily Stability IS (variance of 24h hourly profile / total hourly variance) and Intradaily Variability IV (mean squared hour to hour step / total variance), plus 6 hour block transition shares.",
            summaryPaths = listOf("activity_profile"),
            citationKeys = listOf("Van Someren 1999"),
        ),
        WidgetPlainMetadata(
            widgetId = "rhythm:peak_activity_drift",
            plainSubtitle = "Day to day steadiness and drift of your daily peak movement hour.",
            whatItMeans = "Instead of averaging all your days together at once, this card finds the peak movement hour on each individual day and checks how much that peak time wanders around the clock. Because 11:30 PM and 12:30 AM are only one hour apart across midnight, it uses circular clock math to measure your average peak hour, your lock strength from 0 to 1, and whether your recent days are drifting earlier or later.",
            whatMovesIt = "Anchoring a regular morning walk or afternoon workout locks your daily peak within ±1 hour, whereas weekend schedule swings or travel make the daily dots scatter.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Uses Batschelet circular statistics across at least 4 complete 24 hour activity days with non zero movement amplitude.",
            formulaSummary = "Fits a 24h cosinor peak hour per complete day, computes circular mean hour, mean resultant vector length R in [0, 1], circular SD (24 / 2*pi) * sqrt(-2 * ln(R)) in hours, and median day to day shift in minutes.",
            summaryPaths = listOf("activity_profile"),
            citationKeys = listOf("Batschelet 1981", "Refinetti 2007"),
        ),
        WidgetPlainMetadata(
            widgetId = "rhythm:chronotype_msfsc",
            plainSubtitle = "Weekend sleep midpoint adjusted for catch up sleep, placing you from early lark to night owl.",
            whatItMeans = "Chronotype describes where your internal body clock naturally wants to sleep when no morning alarm forces you awake. Using the Munich ChronoType method, this card looks at the halfway point of your sleep on weekends (for example, sleeping midnight to 8:00 AM puts your midpoint at 4:00 AM) and subtracts half of any extra weekend catch up sleep so sleeping in after a short workweek does not falsely label you a night owl.",
            whatMovesIt = "Bright morning outdoor light and earlier evening dimness gradually shift your natural sleep midpoint earlier, while bright late night screens and late weekend nights push it later.",
            trustLevel = DataTrustLevel.ESTIMATE,
            trustNote = "Wearable adaptation assuming Monday through Friday are workdays and Saturday through Sunday are alarm free days. Shift workers or weekend alarm users will see their scheduled times rather than unconstrained biology.",
            formulaSummary = "Splits primary sleeps (>=3h) by wake weekday into Mon to Fri (MSW, SDw) and Sat to Sun (MSF, SDf), computes SDweek = (5*SDw + 2*SDf)/7, and adjusts MSFsc = MSF - (SDf - SDweek)/2 whenever SDf > SDw.",
            summaryPaths = listOf("nights.*.start", "nights.*.end", "nights.*.in_bed_h"),
            citationKeys = listOf("Roenneberg 2012"),
        ),
        WidgetPlainMetadata(
            widgetId = "rhythm:social_jetlag",
            plainSubtitle = "How far your sleep clock shifts between workdays and weekends in minutes or hours.",
            whatItMeans = "If your sleep midpoint sits at 2:30 AM on workdays and shifts to 4:30 AM on Friday and Saturday nights, your body experiences the same 2 hour clock jump every weekend as flying from New York to Denver on Friday and flying back Monday morning. Social jetlag measures that workday to weekend midpoint gap, along with a sleep debt adjusted version that separates true late nights from simply sleeping in to pay back lost weekday sleep.",
            whatMovesIt = "Keeping weekend bed and wake times within 45 to 60 minutes of your weekday schedule holds social jetlag in the aligned green zone.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Assumes Mon to Fri workdays and Sat to Sun free days across primary sleeps (requires at least 2 weekday and 1 weekend night).",
            formulaSummary = "Computes Wittmann (2006) social jetlag |MSF - MSW| and signed shift in minutes, plus Jankowski (2017) sleep corrected SJLsc (|SOf - SOw| when SDf > SDw, |SEf - SEw| when SDf < SDw).",
            summaryPaths = listOf("nights.*.start", "nights.*.end", "nights.*.in_bed_h"),
            citationKeys = listOf("Wittmann 2006", "Jankowski 2017"),
        ),
        WidgetPlainMetadata(
            widgetId = "rhythm:weekly_rhythm",
            plainSubtitle = "Monday through Sunday averages for steps, miles, sleep duration, and nightly HRV.",
            whatItMeans = "Many habits repeat on a 7 day calendar rather than a 24 hour clock, such as short Tuesday sleeps, active Saturday hikes, or Sunday recovery dips. Grouping your history by day of the week shows which days consistently lead or lag your weekly average across verified steps, miles, time in bed, and HRV.",
            whatMovesIt = "Recurring weekly routines like gym days, office commute days, long weekend walks, or Friday late nights shape the tallest and shortest weekday bars.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Averages only observed days in each weekday bucket and never fills missing days with zero. Defaults automatically to sleep or HRV when verified steps are null.",
            formulaSummary = "Groups observed primary nightly sleep/HRV and verified daily steps/miles (distance_m / 1609.344) into Monday through Sunday buckets and compares each weekday against the weekly mean.",
            summaryPaths = listOf("activity_daily", "nights.*.in_bed_h", "nights.*.hrv_ms"),
            citationKeys = listOf("Windred 2024", "Tudor-Locke 2011"),
        ),
        WidgetPlainMetadata(
            widgetId = "rhythm:weekday_vs_weekend",
            plainSubtitle = "Side by side workday vs weekend comparison across sleep timing, sleep length, steps, and HRV.",
            whatItMeans = "Putting your Monday through Friday averages directly next to your Saturday and Sunday averages shows at a glance how your weekend lifestyle differs from your workweek. You can see in one table whether weekends bring later sleep midpoints, longer catch up sleep, higher or lower foot movement, and better or worse overnight HRV recovery.",
            whatMovesIt = "Weekend late nights, alcohol, or long social evenings often push sleep midpoint later and pull weekend HRV down even when total time in bed goes up.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Only includes metrics observed in both weekday and weekend groups; when verified steps are null, the step row is omitted cleanly rather than showing 0%.",
            formulaSummary = "Splits primary sleeps and verified daily activity into Mon to Fri vs Sat to Sun groups and computes signed differences across circular sleep midpoint, time in bed, steps, and nightly HRV.",
            summaryPaths = listOf("nights", "activity_daily"),
            citationKeys = listOf("Wittmann 2006", "Phillips 2017"),
        ),
        WidgetPlainMetadata(
            widgetId = "rhythm:polar_energy_rose",
            plainSubtitle = "24 petal clock rose sizing each hour's movement share and coloring pulse intensity.",
            whatItMeans = "Modeled on Florence Nightingale's classic polar area diagram, each of the 24 petals represents one hour of the clock from midnight at the top going clockwise. Petal area grows in proportion to how much active movement happened in that hour, petal color shows how hard your heart was working above resting pulse, and the inner curved arc marks your usual sleep window.",
            whatMovesIt = "Morning runs grow large warm colored petals on the right side of the dial (06:00 to 11:00), while afternoon and evening walks expand the bottom and left petals.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Merges Day 1 live tag 80 METs with multi day activity_profile history and tag 128 / hourlyHr pulse medians, using square root radius scaling so visual petal area matches true energy share.",
            formulaSummary = "Computes hourly active MET above rest for Today and 14 day averages, sets normalized petal radius to sqrt(hourMet / peakHourMet), classifies HR intensity relative to resting HR, and overlays median sleep onset to wake arc.",
            summaryPaths = listOf("events[tag=80,128]", "activity_profile", "hourlyHr.bins", "nights"),
            citationKeys = listOf("Refinetti 2007", "Windred 2024"),
        ),
        WidgetPlainMetadata(
            widgetId = "rhythm:consistency_calendar_grid",
            plainSubtitle = "Multi week calendar grid scoring daily hits across sleep need, HRV baseline, and steps.",
            whatItMeans = "Each square on this Monday through Sunday calendar grid scores one day from light to dark green based on how many of your personal daily targets you hit: getting close to your sleep need, holding nightly HRV near or above your baseline, and clearing 7,500 verified steps. Scrolling across 30 days, 90 days, or your entire stored history makes multi week streaks and rough patches jump out immediately.",
            whatMovesIt = "Hitting your sleep duration target, keeping recovery steady, and staying active lights up dark green squares and builds your consecutive day streak.",
            trustLevel = DataTrustLevel.DERIVED,
            trustNote = "Scores only metrics actually recorded on a given day (for example, out of 2 when sleep and HRV exist while verified steps are null) so unverified steps never penalize your daily tile.",
            formulaSummary = "Scores each calendar day from 0 (no data) to 4 (strong) for sleep duration vs sleep_debt.need_h, nightly HRV vs baseline, and verified steps vs 7,500, combining present metrics into an All 3 consistency grid.",
            summaryPaths = listOf("nights.*.in_bed_h", "nights.*.hrv_ms", "sleep_debt.need_h", "vitals.hrv.baseline", "activity_daily.*.steps"),
            citationKeys = listOf("Phillips 2017", "Windred 2024"),
        ),
    )

    val metadata: Map<String, WidgetPlainMetadata> = entries.associateBy { it.widgetId }

    private val byBareKey: Map<String, WidgetPlainMetadata> = entries.associateBy {
        it.widgetId.substringAfter(':')
    }

    fun forWidget(widgetId: String): WidgetPlainMetadata? =
        metadata[widgetId] ?: byBareKey[widgetId.substringAfter(':')]

    fun buildInspectorSeries(widgetId: String, ctx: CardContext): AllTimeSeriesData? =
        buildInspectorSeries(widgetId, ctx, ZoneId.systemDefault())

    fun buildInspectorSeries(
        widgetId: String,
        ctx: CardContext,
        zone: ZoneId,
    ): AllTimeSeriesData? {
        val canonicalId = when {
            metadata.containsKey(widgetId) -> widgetId
            !widgetId.contains(':') -> byBareKey[widgetId]?.widgetId
            else -> null
        } ?: return null

        return when (canonicalId) {
            // ── Activity (14) ────────────────────────────────────────────────────────────
            "activity:activity_live_met" -> buildLiveMetSeries(ctx, zone)
            "activity:activity_live_motion" -> buildLiveMotionSeries(ctx, zone)
            "activity:activity_vilpa" -> buildVilpaSeries(ctx, zone)
            "activity:activity_steps_tier" -> buildStepsTierSeries(ctx)
            "activity:activity_distance_miles" -> buildDistanceMilesSeries(ctx)
            "activity:activity_energy_pal" -> buildEnergyPalSeries(ctx)
            "activity:activity_streaks_bests" -> buildStreaksBestsSeries(ctx)
            "activity:activity_intensity_zones" -> buildIntensityZonesSeries(ctx.summary)
            "activity:activity_who_goal" -> buildWhoGoalSeries(ctx.summary)
            "activity:activity_peak_mx" -> buildPeakMxSeries(ctx.summary)
            "activity:activity_sitting_bouts" -> buildSittingBoutsSeries(ctx.summary)
            "activity:activity_active_hours" -> buildActiveHoursSeries(ctx.summary)
            "activity:activity_workouts" -> buildWorkoutsSeries(ctx.summary)
            "activity:intraday_pace_cone" -> buildPaceConeSeries(ctx, zone)

            // ── Body (13) ────────────────────────────────────────────────────────────────
            "body:body_live_skin_temp" -> buildLiveSkinTempSeries(ctx, zone)
            "body:body_raw_thermal_trace" -> buildRawThermalTraceSeries(ctx, zone)
            "body:body_nightly_temp_deviation" -> buildNightlyTempDeviationSeries(ctx.summary)
            "body:body_thermal_stability" -> buildThermalStabilitySeries(ctx.summary)
            "body:body_overnight_temp_curve" -> buildOvernightTempCurveSeries(ctx.summary)
            "body:body_respiratory_rate" -> buildRespiratoryRateSeries(ctx.summary)
            "body:body_respiratory_stability" -> buildRespiratoryStabilitySeries(ctx.summary)
            "body:body_spo2_summary" -> buildSpo2SummarySeries(ctx.summary)
            "body:body_spo2_dips" -> buildSpo2DipsSeries(ctx.summary)
            "body:body_symptom_radar" -> buildSymptomRadarSeries(ctx.summary)
            "body:body_mass_range" -> buildBodyMassRangeSeries(ctx, zone)
            "body:body_resting_metabolism" -> buildRestingMetabolismSeries(ctx, zone)
            "body:body_compartments" -> buildBodyCompartmentsSeries(ctx, zone)

            // ── Rhythm (16) ──────────────────────────────────────────────────────────────
            "rhythm:hr_clock" -> buildHrClockSeries(ctx, zone)
            "rhythm:activity_clock" -> buildActivityClockSeries(ctx.summary)
            "rhythm:temp_clock" -> buildTempClockSeries(ctx, zone)
            "rhythm:activity_cosinor" -> buildActivityCosinorSeries(ctx.summary)
            "rhythm:hr_cosinor" -> buildHrCosinorSeries(ctx, zone)
            "rhythm:biphasic_rhythm" -> buildBiphasicRhythmSeries(ctx.summary)
            "rhythm:phase_alignment" -> buildPhaseAlignmentSeries(ctx)
            "rhythm:npcra_m10_l5" -> buildNpcraSeries(ctx.summary)
            "rhythm:is_iv_stability" -> buildIsIvStabilitySeries(ctx.summary)
            "rhythm:peak_activity_drift" -> buildPeakActivityDriftSeries(ctx.summary)
            "rhythm:chronotype_msfsc" -> buildChronotypeSeries(ctx.summary)
            "rhythm:social_jetlag" -> buildSocialJetlagSeries(ctx.summary)
            "rhythm:weekly_rhythm" -> buildWeeklyRhythmSeries(ctx.summary)
            "rhythm:weekday_vs_weekend" -> buildWeekdayWeekendSeries(ctx.summary)
            "rhythm:polar_energy_rose" -> buildPolarEnergyRoseSeries(ctx, zone)
            "rhythm:consistency_calendar_grid" -> buildConsistencyCalendarSeries(ctx.summary)
            else -> null
        }
    }

    // ── Shared Formatting Helpers ────────────────────────────────────────────────────────

    private fun fmtDec(value: Double?, decimals: Int = 1): String {
        if (value == null || !value.isFinite()) return "n/a"
        return String.format(Locale.US, "%.${decimals}f", value)
    }

    private fun fmtInt(value: Double?): String {
        if (value == null || !value.isFinite()) return "n/a"
        return String.format(Locale.US, "%,d", value.roundToInt())
    }

    private fun fmtKcal(kcal: Double?): String {
        if (kcal == null || !kcal.isFinite()) return "n/a"
        return String.format(Locale.US, "%,d kcal", kcal.roundToInt())
    }

    private fun fmtMinShort(minutes: Double?): String {
        if (minutes == null || !minutes.isFinite()) return "n/a"
        val m = minutes.roundToInt()
        return if (m >= 60) "${m / 60}h ${"%02d".format(Locale.US, m % 60)}m" else "${m}m"
    }

    private fun anchorDatesForProfile(summary: Summary, nowUnix: Long, zone: ZoneId): List<String> {
        val dates = TreeMap<LocalDate, String>()
        for (raw in summary.activityDaily.keys) {
            parseStoredLocalDay(raw)?.let { dates[it] = it.toString() }
        }
        for (raw in summary.activityProfile.keys) {
            parseStoredLocalDay(raw)?.let { dates[it] = it.toString() }
        }
        for ((d, _) in primaryNightsByWakeDate(summary)) {
            dates[d] = d.toString()
        }
        if (dates.isEmpty()) {
            val today = safeInstantOfEpochSecond(nowUnix).atZone(zone).toLocalDate()
            dates[today] = today.toString()
        }
        return dates.values.toList()
    }

    // ── Activity Inspector Series Builders (14) ──────────────────────────────────────────

    private fun buildLiveMetSeries(ctx: CardContext, zone: ZoneId): AllTimeSeriesData {
        val live = computeLiveMetStream(ctx, zone)
        val byDay = TreeMap<LocalDate, Pair<Double, String>>()

        for ((rawDay, profile) in ctx.summary.activityProfile) {
            val d = parseStoredLocalDay(rawDay) ?: continue
            val finite = profile.filter { it.isFinite() && it >= 0.0 }
            if (finite.isEmpty()) continue
            val bucketMin = 1440.0 / profile.size.toDouble()
            val netMetMin = finite.sumOf { it * bucketMin }
            val peak = finite.max() + 1.0
            byDay[d] = netMetMin to String.format(Locale.US, "peak %.1f MET", peak)
        }

        val rawByDay = extractTimedMetMinutes(ctx, zone).groupBy { it.localDay }
        for ((d, mins) in rawByDay) {
            if (mins.isEmpty()) continue
            val net = mins.sumOf { max(0.0, it.met - 1.0) }
            val peak = mins.maxOf { it.met }
            byDay[d] = net to String.format(Locale.US, "%dm live · peak %.1f MET", mins.size, peak)
        }

        val pts = byDay.map { (d, pair) ->
            AllTimePoint(day = d.toString(), value = pair.first, label = pair.second)
        }
        val rows = listOf(
            WidgetInspectorRow("Latest intensity", live.latestMet?.let { "${fmtDec(it, 1)} MET" } ?: "n/a"),
            WidgetInspectorRow("Today average / peak", "${live.meanMet?.let { fmtDec(it, 2) } ?: "n/a"} / ${live.peakMet?.let { fmtDec(it, 1) } ?: "n/a"} MET"),
            WidgetInspectorRow("Active minutes (>=3 MET)", "${live.activeMin} min", "${live.moderateMin}m moderate, ${live.vigorousMin}m vigorous"),
            WidgetInspectorRow("Light / sitting minutes", "${live.lightMin}m / ${live.sedentaryMin}m"),
            WidgetInspectorRow("Net MET minutes today", fmtInt(live.netMetMinutes)),
        )
        return AllTimeSeriesData(
            title = "Daily Net MET Minutes",
            unit = "MET-m",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
            emptyHint = "Sync ring tag 80 activity packets to view your daily movement intensity curve.",
        )
    }

    private fun buildLiveMotionSeries(ctx: CardContext, zone: ZoneId): AllTimeSeriesData {
        val motion = computeLiveMotion(ctx, zone)
        val byDay = TreeMap<LocalDate, Pair<Double, String>>()

        for ((rawDay, profile) in ctx.summary.activityProfile) {
            val d = parseStoredLocalDay(rawDay) ?: continue
            val finite = profile.filter { it.isFinite() && it >= 0.0 }
            if (finite.isEmpty()) continue
            val bucketMin = 1440.0 / profile.size.toDouble()
            val movingMin = finite.count { it >= 0.5 } * bucketMin
            byDay[d] = movingMin to "profile moving min"
        }

        val tag71 = ctx.eventsWithTag(TAG_MOTION_EVENT)
        if (tag71.isNotEmpty()) {
            val secByDay = TreeMap<LocalDate, Pair<Double, Int>>()
            for (ev in tag71) {
                val unix = ctx.unixOf(ev) ?: continue
                if (!isValidEpochSec(unix)) continue
                val ms = ev.num("motion_seconds")?.takeIf { it.isFinite() && it >= 0.0 }?.coerceIn(0.0, 30.0) ?: continue
                val d = safeInstantOfEpochSecond(unix).atZone(zone).toLocalDate()
                val prev = secByDay[d] ?: (0.0 to 0)
                secByDay[d] = (prev.first + ms) to (prev.second + 1)
            }
            for ((d, pair) in secByDay) {
                val mins = pair.first / 60.0
                val share = if (pair.second > 0) (pair.first / (pair.second * 30.0) * 100.0).roundToInt() else 0
                byDay[d] = mins to "$share% moving (${pair.second} windows)"
            }
        } else if (ctx.telemetry.motionSamples.isNotEmpty()) {
            val secByDay = TreeMap<LocalDate, Pair<Double, Int>>()
            for (s in ctx.telemetry.motionSamples) {
                if (!isValidEpochSec(s.unixSec)) continue
                val ms = s.motionSeconds?.takeIf { it.isFinite() && it >= 0.0 }?.coerceIn(0.0, 30.0) ?: continue
                val d = safeInstantOfEpochSecond(s.unixSec).atZone(zone).toLocalDate()
                val prev = secByDay[d] ?: (0.0 to 0)
                secByDay[d] = (prev.first + ms) to (prev.second + 1)
            }
            for ((d, pair) in secByDay) {
                byDay[d] = (pair.first / 60.0) to "${pair.second} telemetry windows"
            }
        } else {
            val lvlByDay = TreeMap<LocalDate, MutableList<Double>>()
            for (ev in ctx.eventsWithTag(TAG_MOTION_PERIOD)) {
                val unix = ctx.unixOf(ev) ?: continue
                if (!isValidEpochSec(unix)) continue
                val arr = ev.json?.get("motion_levels") as? JsonArray ?: continue
                val vals = arr.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull?.takeIf { v -> v.isFinite() && v >= 0.0 } }
                if (vals.isEmpty()) continue
                val d = safeInstantOfEpochSecond(unix).atZone(zone).toLocalDate()
                lvlByDay.getOrPut(d) { ArrayList() }.addAll(vals)
            }
            if (byDay.isEmpty() && lvlByDay.isNotEmpty()) {
                val lvlPts = lvlByDay.map { (d, vals) ->
                    AllTimePoint(d.toString(), vals.average(), "${vals.size} motion samples")
                }
                return AllTimeSeriesData(
                    title = "Daily Motion Level",
                    unit = "lvl",
                    points = lvlPts,
                    higherIsBetter = true,
                    detailRows = listOf(
                        WidgetInspectorRow("Average motion level", motion.meanMotionLevel?.let { fmtDec(it, 1) } ?: "n/a"),
                        WidgetInspectorRow("Peak motion level", motion.peakMotionLevel?.let { fmtDec(it, 1) } ?: "n/a"),
                        WidgetInspectorRow("Period packets today", "${motion.motionPeriodCount}"),
                    ),
                )
            }
        }

        val pts = byDay.map { (d, pair) -> AllTimePoint(d.toString(), pair.first, pair.second) }
        val rows = listOf(
            WidgetInspectorRow("Moving time today", Units.fmtDurationSeconds(motion.totalMotionSeconds).replace('\u2014'.toString(), "n/a")),
            WidgetInspectorRow("Moving share", motion.movingSharePct?.let { "${it.roundToInt()}%" } ?: "n/a"),
            WidgetInspectorRow("Low intensity time", Units.fmtDurationSeconds(motion.totalLowIntensitySeconds).replace('\u2014'.toString(), "n/a")),
            WidgetInspectorRow("Peak 30s window", motion.peakWindowSeconds?.let { "${it.roundToInt()}s" } ?: "n/a"),
            WidgetInspectorRow("Motion windows / period packets", "${motion.motionEventCount} / ${motion.motionPeriodCount}"),
        )
        return AllTimeSeriesData(
            title = "Daily Active Motion Time",
            unit = "min",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
            emptyHint = "Sync ring motion packets (tags 71 and 107) to build your daily movement history.",
        )
    }

    private fun buildVilpaSeries(ctx: CardContext, zone: ZoneId): AllTimeSeriesData {
        val vilpa = computeVigorousBursts(ctx, zone)
        val byDay = TreeMap<LocalDate, Pair<Double, String>>()

        for ((rawDay, profile) in ctx.summary.activityProfile) {
            val d = parseStoredLocalDay(rawDay) ?: continue
            var bouts = 0
            var inBout = false
            for (v in profile) {
                if (v.isFinite() && v >= 6.0) {
                    if (!inBout) {
                        bouts++
                        inBout = true
                    }
                } else {
                    inBout = false
                }
            }
            if (profile.any { it.isFinite() && it >= 0.0 }) {
                byDay[d] = bouts.toDouble() to "$bouts vigorous blocks"
            }
        }

        val rawByDay = extractTimedMetMinutes(ctx, zone).groupBy { it.localDay }
        for ((d, mins) in rawByDay) {
            if (mins.isEmpty()) continue
            var vilpaCount = 0
            var vigMin = 0
            var runLen = 0
            var lastEpoch = Long.MIN_VALUE
            fun flush() {
                if (runLen in 1..2) vilpaCount++
                runLen = 0
            }
            for (m in mins) {
                if (m.met >= 6.0) {
                    vigMin++
                    if (runLen > 0 && m.minuteEpoch == lastEpoch + 1L) runLen++ else {
                        flush()
                        runLen = 1
                    }
                    lastEpoch = m.minuteEpoch
                } else {
                    flush()
                }
            }
            flush()
            byDay[d] = vilpaCount.toDouble() to "$vilpaCount VILPA · ${vigMin}m vigorous"
        }

        val pts = byDay.map { (d, p) -> AllTimePoint(d.toString(), p.first, p.second) }
        val rows = listOf(
            WidgetInspectorRow("VILPA bursts today (1 to 2m >=6 MET)", "${vilpa.vilpaBoutCount} / ${vilpa.targetVilpaBouts}"),
            WidgetInspectorRow("Total vigorous minutes", "${vilpa.vigorousMinutes} min"),
            WidgetInspectorRow("Brisk bursts (1 to 5m >=3 MET)", "${vilpa.briskBurstCount}"),
            WidgetInspectorRow("Longest vigorous burst", if (vilpa.longestVigorousBoutMin > 0) "${vilpa.longestVigorousBoutMin} min" else "none"),
            WidgetInspectorRow("Peak burst intensity", vilpa.peakBurstMet?.let { "${fmtDec(it, 1)} MET" } ?: "n/a"),
        )
        return AllTimeSeriesData(
            title = "Daily Vigorous Bursts (VILPA)",
            unit = "bursts",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
            emptyHint = "Needs at least 30 minutes of synced MET telemetry to detect daily vigorous bursts.",
        )
    }

    private fun buildStepsTierSeries(ctx: CardContext): AllTimeSeriesData {
        val rawPackets = countRawStepFeaturePackets(ctx)
        val res = computeStepsAndTier(ctx.summary, rawPackets)
        val pts = ctx.summary.activityDaily.entries
            .mapNotNull { (rawDay, stat) ->
                val d = parseStoredLocalDay(rawDay) ?: return@mapNotNull null
                val s = stat.steps?.takeIf { it.isFinite() && it >= 0.0 } ?: return@mapNotNull null
                AllTimePoint(d.toString(), s, classifyStepTier(s).label)
            }
            .sortedBy { it.day }

        val rows = buildList {
            if (pts.isEmpty()) {
                add(
                    WidgetInspectorRow(
                        label = "Step verification status",
                        value = "Awaiting step decoder",
                        detail = if (rawPackets > 0) {
                            "$rawPackets raw gait packets exist in ring tags 126 and 127; OpenHealth hides MET fabricated step guesses."
                        } else {
                            "Ring tags 126 and 127 store encoded gait packets; verified step decoding is not enabled yet."
                        },
                    )
                )
            } else {
                add(WidgetInspectorRow("Latest verified steps", fmtInt(res.latestSteps), res.latestTier?.label))
                add(WidgetInspectorRow("7 day average (${res.avg7dDays}d)", fmtInt(res.avg7d)))
                add(WidgetInspectorRow("30 day average (${res.avg30dDays}d)", fmtInt(res.avg30d)))
            }
            add(WidgetInspectorRow("Adult longevity reference", "${fmtInt(res.paluchTargetLow.toDouble())} to ${fmtInt(res.paluchTargetHigh.toDouble())} steps"))
        }
        return AllTimeSeriesData(
            title = "Verified Daily Steps",
            unit = "steps",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
            emptyHint = "Verified step decoding from ring tags 126 and 127 is not enabled yet, so OpenHealth hides unverified step guesses.",
        )
    }

    private fun buildDistanceMilesSeries(ctx: CardContext): AllTimeSeriesData {
        val rawPackets = countRawStepFeaturePackets(ctx)
        val res = computeDistanceMiles(ctx.summary, rawPackets)
        val pts = ctx.summary.activityDaily.entries
            .mapNotNull { (rawDay, stat) ->
                val d = parseStoredLocalDay(rawDay) ?: return@mapNotNull null
                val m = stat.distanceM?.takeIf { it.isFinite() && it >= 0.0 } ?: return@mapNotNull null
                val mi = Units.mToMiles(m)
                val steps = stat.steps?.takeIf { it.isFinite() && it > 0.0 }
                val stride = if (steps != null && m > 0.0) ((m / steps) * 3.280839895).takeIf { it in 0.5..8.0 } else null
                AllTimePoint(d.toString(), mi, stride?.let { "${fmtDec(it, 1)} ft stride" })
            }
            .sortedBy { it.day }

        val rows = if (pts.isEmpty()) {
            listOf(
                WidgetInspectorRow(
                    label = "Distance status",
                    value = "Awaiting verified steps",
                    detail = "Ring 5 has no GPS, so miles depend on verified step decoding from ring tags 126 and 127.",
                )
            )
        } else {
            listOf(
                WidgetInspectorRow("Latest distance", res.latestMiles?.let { "${fmtDec(it, 2)} mi" } ?: "n/a"),
                WidgetInspectorRow("7 day total (${res.rolling7dDays}d)", "${fmtDec(res.rolling7dMiles, 1)} mi"),
                WidgetInspectorRow("7 day daily average", res.avg7dMilesPerDay?.let { "${fmtDec(it, 2)} mi/day" } ?: "n/a"),
                WidgetInspectorRow("30 day total (${res.rolling30dDays}d)", "${fmtDec(res.rolling30dMiles, 1)} mi"),
                WidgetInspectorRow("Average stride length", res.avgStrideFeet?.let { "${fmtDec(it, 2)} ft" } ?: "n/a"),
            )
        }
        return AllTimeSeriesData(
            title = "Daily Distance in Miles",
            unit = "mi",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
            emptyHint = "Miles depend on verified step decoding from ring tags 126 and 127.",
        )
    }

    private fun buildEnergyPalSeries(ctx: CardContext): AllTimeSeriesData {
        val res = computeEnergyPal(ctx.summary)
        val pts = ctx.summary.activityDaily.entries
            .mapNotNull { (rawDay, stat) ->
                val d = parseStoredLocalDay(rawDay) ?: return@mapNotNull null
                val act = stat.activeKcal?.takeIf { it.isFinite() && it >= 0.0 } ?: return@mapNotNull null
                val tot = stat.totalKcal?.takeIf { it.isFinite() && it > 0.0 } ?: return@mapNotNull null
                val rest = tot - act
                if (rest <= 0.0) return@mapNotNull null
                val pal = tot / rest
                if (!pal.isFinite() || pal !in 1.0..6.0) return@mapNotNull null
                AllTimePoint(
                    day = d.toString(),
                    value = pal,
                    label = "${classifyPalBand(pal).label} · ${act.roundToInt()} active kcal",
                )
            }
            .sortedBy { it.day }

        val rows = listOf(
            WidgetInspectorRow("Latest PAL", res.latestPal?.let { fmtDec(it, 2) } ?: "n/a", res.latestBand?.label),
            WidgetInspectorRow("7 day average PAL", res.avg7dPal?.let { fmtDec(it, 2) } ?: "n/a"),
            WidgetInspectorRow("Latest active burn", fmtKcal(res.latestActiveCal)),
            WidgetInspectorRow("Estimated resting burn", fmtKcal(res.latestRestingCal), "Schofield weight and age BMR estimate"),
            WidgetInspectorRow("Estimated total burn", fmtKcal(res.latestTotalCal)),
        )
        return AllTimeSeriesData(
            title = "Daily Physical Activity Level (PAL)",
            unit = "PAL",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
            emptyHint = "Sync daily activity energy totals to track your Physical Activity Level history.",
        )
    }

    private fun buildStreaksBestsSeries(ctx: CardContext): AllTimeSeriesData {
        val res = computeStreaksAndBests(ctx.summary)
        val stepPts = ctx.summary.activityDaily.entries
            .mapNotNull { (rawDay, stat) ->
                val d = parseStoredLocalDay(rawDay) ?: return@mapNotNull null
                val s = stat.steps?.takeIf { it.isFinite() && it >= 0.0 } ?: return@mapNotNull null
                val tag = when {
                    s >= 10_000.0 -> "10k+ hit"
                    s >= 7_500.0 -> "7.5k+ hit"
                    else -> "below 7.5k"
                }
                AllTimePoint(d.toString(), s, tag)
            }
            .sortedBy { it.day }

        val kcalFallbackPts = if (stepPts.isEmpty()) {
            ctx.summary.activityDaily.entries
                .mapNotNull { (rawDay, stat) ->
                    val d = parseStoredLocalDay(rawDay) ?: return@mapNotNull null
                    val kcal = stat.activeKcal?.takeIf { it.isFinite() && it >= 0.0 } ?: return@mapNotNull null
                    AllTimePoint(d.toString(), kcal, "active energy")
                }
                .sortedBy { it.day }
        } else {
            emptyList()
        }

        val rows = buildList {
            if (res.observedStepDays > 0) {
                add(WidgetInspectorRow("7,500 step streak (current / best)", "${res.currentStreak7500}d / ${res.longestStreak7500}d"))
                add(WidgetInspectorRow("10,000 step streak (current / best)", "${res.currentStreak10000}d / ${res.longestStreak10000}d"))
                add(WidgetInspectorRow("7,500 step hit rate", res.hitRate7500Pct?.let { "${it.roundToInt()}%" } ?: "n/a"))
            } else {
                add(
                    WidgetInspectorRow(
                        label = "Step streaks",
                        value = "Paused (unverified)",
                        detail = "Ring tags 126 and 127 store encoded gait packets; verified step decoding is not enabled yet.",
                    )
                )
            }
            res.bestSteps?.let { add(WidgetInspectorRow("All time peak steps", fmtInt(it.value), it.date.toString())) }
            res.bestMiles?.let { add(WidgetInspectorRow("All time peak distance", "${fmtDec(it.value, 2)} mi", it.date.toString())) }
            res.bestActiveCal?.let { add(WidgetInspectorRow("All time peak active energy", fmtKcal(it.value), it.date.toString())) }
        }

        return if (stepPts.isNotEmpty()) {
            AllTimeSeriesData(
                title = "Step Streaks & Personal Bests",
                unit = "steps",
                points = stepPts,
                higherIsBetter = true,
                detailRows = rows,
            )
        } else {
            AllTimeSeriesData(
                title = "Active Energy Bests",
                unit = "kcal",
                points = kcalFallbackPts,
                higherIsBetter = true,
                detailRows = rows,
                emptyHint = "Sync at least 3 days of activity history to track streaks and personal bests.",
            )
        }
    }

    private fun buildIntensityZonesSeries(summary: Summary): AllTimeSeriesData {
        val res = computeIntensityZonesDetail(summary)
        val pts = summary.activityProfile.entries
            .mapNotNull { (rawDay, profile) ->
                val d = parseStoredLocalDay(rawDay) ?: return@mapNotNull null
                if (profile.isEmpty() || profile.none { it.isFinite() && it >= 0.0 }) return@mapNotNull null
                val bucketMin = 1440.0 / profile.size.toDouble()
                var light = 0.0
                var mod = 0.0
                var vig = 0.0
                for (v in profile) {
                    if (!v.isFinite() || v < 0.0) continue
                    when {
                        v >= 6.0 -> vig += bucketMin
                        v >= 3.0 -> mod += bucketMin
                        v >= 1.5 -> light += bucketMin
                    }
                }
                AllTimePoint(
                    day = d.toString(),
                    value = mod + vig,
                    label = "vig ${vig.roundToInt()}m · mod ${mod.roundToInt()}m · light ${light.roundToInt()}m",
                )
            }
            .sortedBy { it.day }

        val rows = buildList {
            res.latestDay?.let { d ->
                add(WidgetInspectorRow("Latest moderate + vigorous", "${d.activeMin.roundToInt()} min", d.date.toString()))
                add(WidgetInspectorRow("Latest light / sitting", "${fmtMinShort(d.lightMin)} / ${fmtMinShort(d.sedentaryMin)}"))
            }
            add(WidgetInspectorRow("7 day avg moderate / vigorous", "${res.avg7dModerateMin?.let { "${it.roundToInt()}m" } ?: "n/a"} / ${res.avg7dVigorousMin?.let { "${it.roundToInt()}m" } ?: "n/a"}"))
            add(WidgetInspectorRow("7 day active energy", fmtKcal(res.inherited.rolling7dActiveCal)))
            res.rolling7dVerifiedSteps?.let { add(WidgetInspectorRow("7 day verified steps", fmtInt(it))) }
            res.rolling7dVerifiedMiles?.let { add(WidgetInspectorRow("7 day verified distance", "${fmtDec(it, 1)} mi")) }
        }
        return AllTimeSeriesData(
            title = "Daily Moderate & Vigorous Minutes",
            unit = "min",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
            emptyHint = "Sync daily MET profiles to inspect your 4 zone movement history.",
        )
    }

    private fun buildWhoGoalSeries(summary: Summary): AllTimeSeriesData {
        val res = computeWhoGuidelines(summary)
        val dailyWeighted = TreeMap<LocalDate, Pair<Double, Double>>() // date -> (weightedMin, metMin)
        for ((rawDay, profile) in summary.activityProfile) {
            val d = parseStoredLocalDay(rawDay) ?: continue
            if (profile.isEmpty() || profile.none { it.isFinite() && it >= 0.0 }) continue
            val bucketMin = 1440.0 / profile.size.toDouble()
            var mod = 0.0
            var vig = 0.0
            var metMin = 0.0
            for (v in profile) {
                if (!v.isFinite() || v < 0.0) continue
                when {
                    v >= 6.0 -> {
                        vig += bucketMin
                        metMin += v * bucketMin
                    }
                    v >= 3.0 -> {
                        mod += bucketMin
                        metMin += v * bucketMin
                    }
                }
            }
            dailyWeighted[d] = (mod + 2.0 * vig) to metMin
        }

        val dates = dailyWeighted.keys.toList()
        val pts = dates.map { anchor ->
            val cutoff = anchor.minusDays(6)
            val slice = dailyWeighted.subMap(cutoff, true, anchor, true)
            val sumW = slice.values.sumOf { it.first }
            val pct = (sumW / 150.0 * 100.0).roundToInt()
            AllTimePoint(anchor.toString(), sumW, "$pct% of 150m (${slice.size}d)")
        }

        val rows = listOf(
            WidgetInspectorRow("Rolling 7d weighted MVPA", "${res.weightedMvpaMin.roundToInt()} / 150 min", res.whoTier?.label),
            WidgetInspectorRow("Weekly moderate / vigorous", "${res.weeklyModerateMin.roundToInt()}m / ${res.weeklyVigorousMin.roundToInt()}m"),
            WidgetInspectorRow("Share of 150m / 300m targets", "${res.whoMinTargetPct.roundToInt()}% / ${res.whoOptimalTargetPct.roundToInt()}%"),
            WidgetInspectorRow("Weekly active MET minutes", fmtInt(res.weeklyMetMinutes), res.ipaqTier?.let { "IPAQ ${it.label}" }),
        )
        return AllTimeSeriesData(
            title = "Rolling 7 Day WHO Weighted MVPA",
            unit = "min",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
            emptyHint = "Needs at least 3 days of MET profiles in a 7 day window.",
        )
    }

    private fun buildPeakMxSeries(summary: Summary): AllTimeSeriesData {
        val res = computePeakIntensityMx(summary)
        val pts = summary.activityProfile.entries
            .mapNotNull { (rawDay, profile) ->
                val d = parseStoredLocalDay(rawDay) ?: return@mapNotNull null
                val desc = profile.filter { it.isFinite() && it >= 0.0 }.sortedDescending()
                if (desc.isEmpty()) return@mapNotNull null
                val bucketMin = 1440.0 / profile.size.toDouble()
                fun mx(m: Double): Double = desc[ceil(m / bucketMin).toInt().coerceIn(1, desc.size) - 1]
                val m15 = mx(15.0)
                val m30 = mx(30.0)
                val m60 = mx(60.0)
                AllTimePoint(
                    day = d.toString(),
                    value = m30,
                    label = String.format(Locale.US, "M15 %.1f · M60 %.1f", m15, m60),
                )
            }
            .sortedBy { it.day }

        val rows = listOf(
            WidgetInspectorRow("Latest M15 / M30", "${fmtDec(res.latest?.m15, 1)} / ${fmtDec(res.latest?.m30, 1)} MET"),
            WidgetInspectorRow("Latest M60 / M120", "${fmtDec(res.latest?.m60, 1)} / ${fmtDec(res.latest?.m120, 1)} MET"),
            WidgetInspectorRow("7 day median M15 / M30", "${fmtDec(res.median7dM15, 1)} / ${fmtDec(res.median7dM30, 1)} MET"),
            WidgetInspectorRow("7 day median M60 / M120", "${fmtDec(res.median7dM60, 1)} / ${fmtDec(res.median7dM120, 1)} MET"),
        )
        return AllTimeSeriesData(
            title = "Peak Sustained 30 Minute Intensity (M30)",
            unit = "MET",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
            emptyHint = "Needs at least 2 days of MET profiles to compare peak MX intensity.",
        )
    }

    private fun buildSittingBoutsSeries(summary: Summary): AllTimeSeriesData {
        val res = computeSittingBouts(summary)
        val pts = summary.activityProfile.entries
            .mapNotNull { (rawDay, profile) ->
                val d = parseStoredLocalDay(rawDay) ?: return@mapNotNull null
                if (profile.isEmpty()) return@mapNotNull null
                val (wakeH, bedH) = resolveWakingWindow(summary, rawDay)
                val bucketH = 24.0 / profile.size.toDouble()
                val bucketMin = 1440.0 / profile.size.toDouble()
                var sedBins = 0
                var run = 0
                var longest = 0.0
                var breaks = 0
                var seen = 0
                for (i in profile.indices) {
                    val v = profile[i]
                    if (!v.isFinite() || v < 0.0) continue
                    val midH = (i + 0.5) * bucketH
                    if (midH !in wakeH..bedH) continue
                    seen++
                    if (v < 1.5) {
                        sedBins++
                        run++
                        val dur = run * bucketMin
                        if (dur > longest) longest = dur
                    } else if (run > 0) {
                        breaks++
                        run = 0
                    }
                }
                if (seen == 0) return@mapNotNull null
                AllTimePoint(
                    day = d.toString(),
                    value = longest,
                    label = "total ${fmtMinShort(sedBins * bucketMin)} · $breaks breaks",
                )
            }
            .sortedBy { it.day }

        val latest = res.latest
        val rows = listOf(
            WidgetInspectorRow("Longest unbroken sitting stretch", fmtMinShort(latest?.longestBoutMin)),
            WidgetInspectorRow("Total waking sitting time", fmtMinShort(latest?.wakingSedentaryMin)),
            WidgetInspectorRow("30m+ / 60m+ bouts", "${latest?.bouts30Plus ?: 0} / ${latest?.bouts60Plus ?: 0}"),
            WidgetInspectorRow("Movement breaks today", "${latest?.sedentaryBreaks ?: 0}"),
            WidgetInspectorRow("7 day avg longest stretch", fmtMinShort(res.avg7dLongestBoutMin)),
        )
        return AllTimeSeriesData(
            title = "Longest Waking Sitting Stretch",
            unit = "min",
            points = pts,
            higherIsBetter = false,
            detailRows = rows,
            emptyHint = "Sync daily MET profiles to track waking sitting bouts and breaks.",
        )
    }

    private fun buildActiveHoursSeries(summary: Summary): AllTimeSeriesData {
        val res = computeActiveHours(summary)
        val pts = summary.activityProfile.entries
            .mapNotNull { (rawDay, profile) ->
                val d = parseStoredLocalDay(rawDay) ?: return@mapNotNull null
                if (profile.isEmpty()) return@mapNotNull null
                val (wakeH, bedH) = resolveWakingWindow(summary, rawDay)
                val bucketH = 24.0 / profile.size.toDouble()
                val hourMax = HashMap<Int, Double>()
                for (i in profile.indices) {
                    val v = profile[i]
                    if (!v.isFinite() || v < 0.0) continue
                    val midH = (i + 0.5) * bucketH
                    if (midH in wakeH..bedH) {
                        val h = floor(midH).toInt().coerceIn(0, 23)
                        hourMax[h] = max(hourMax[h] ?: 0.0, v)
                    }
                }
                if (hourMax.isEmpty()) return@mapNotNull null
                val moveH = hourMax.values.count { it >= 1.5 }
                val briskH = hourMax.values.count { it >= 3.0 }
                AllTimePoint(d.toString(), moveH.toDouble(), "${briskH}h brisk / ${hourMax.size}h waking")
            }
            .sortedBy { it.day }

        val rows = listOf(
            WidgetInspectorRow("Latest active waking hours", res.latest?.let { "${it.moveHours} / ${res.targetMoveHours} hrs" } ?: "n/a"),
            WidgetInspectorRow("Latest brisk waking hours", res.latest?.let { "${it.briskHours} hrs" } ?: "n/a"),
            WidgetInspectorRow("7 day average active hours", res.avg7dMoveHours?.let { "${fmtDec(it, 1)} hrs" } ?: "n/a"),
            WidgetInspectorRow("12 hour goal days (last 7d)", "${res.targetHitDays7d} / ${res.avg7dDays} days"),
        )
        return AllTimeSeriesData(
            title = "Daily Active Waking Hours",
            unit = "hrs",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
            emptyHint = "Sync daily MET profiles to track active waking hours.",
        )
    }

    private fun buildWorkoutsSeries(summary: Summary): AllTimeSeriesData {
        val res = computeDetectedWorkouts(summary)
        val byDay = TreeMap<LocalDate, Pair<Int, MutableList<String>>>()
        for (w in summary.workouts) {
            if (!w.isWorkout.isFinite() || w.isWorkout < 0.5 || w.durationMin <= 0 || w.label.isBlank()) continue
            val d = parseStoredLocalDay(w.dayLabel) ?: continue
            val prev = byDay[d]
            if (prev == null) {
                byDay[d] = w.durationMin to mutableListOf(w.label.trim().lowercase(Locale.US))
            } else {
                prev.second.add(w.label.trim().lowercase(Locale.US))
                byDay[d] = (prev.first + w.durationMin) to prev.second
            }
        }
        val pts = byDay.map { (d, pair) ->
            val count = pair.second.size
            val types = pair.second.distinct().take(2).joinToString(", ")
            AllTimePoint(d.toString(), pair.first.toDouble(), "${count}x · $types")
        }
        val rows = buildList {
            add(WidgetInspectorRow("Rolling 7d workout volume", "${res.weeklyMinutes} min (${res.weeklySessions} sessions)"))
            add(WidgetInspectorRow("All time detected workouts", "${res.totalSessions} sessions (${res.totalMinutes} min)"))
            add(WidgetInspectorRow("Average / longest session", "${res.avgDurationMin?.let { "${it.roundToInt()}m" } ?: "n/a"} / ${res.longestSessionMin?.let { "${it}m" } ?: "n/a"}"))
            for (mix in res.typeMix.take(3)) {
                add(WidgetInspectorRow("Activity: ${mix.label}", "${mix.totalMinutes} min", "${mix.sessions} sessions (${mix.sharePct.roundToInt()}%)"))
            }
        }
        return AllTimeSeriesData(
            title = "Daily Detected Workout Minutes",
            unit = "min",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
            emptyHint = "No automatically detected workouts stored yet (requires on device activity detector).",
        )
    }

    private fun buildPaceConeSeries(ctx: CardContext, zone: ZoneId): AllTimeSeriesData {
        val cone = computeIntradayPaceCone(ctx, zone)
        val byDay = TreeMap<LocalDate, Pair<Double, String>>()

        for ((rawDay, profile) in ctx.summary.activityProfile) {
            val d = parseStoredLocalDay(rawDay) ?: continue
            if (profile.isEmpty() || profile.none { it.isFinite() && it >= 0.0 }) continue
            val (wakeH, bedH) = resolveWakingWindow(ctx.summary, rawDay)
            val bucketH = 24.0 / profile.size.toDouble()
            val bucketMin = 1440.0 / profile.size.toDouble()
            var cum = 0.0
            for (i in profile.indices) {
                val v = profile[i]
                if (!v.isFinite() || v < 0.0) continue
                val midH = (i + 0.5) * bucketH
                if (midH in wakeH..bedH) cum += v.coerceAtMost(50.0) * bucketMin
            }
            byDay[d] = cum to "waking total"
        }

        val targetDate = parseStoredLocalDay(cone.targetDay)
        if (targetDate != null && cone.observedMinutes > 0) {
            byDay[targetDate] = cone.currentCumMetMin to "${cone.status.label} · proj ${cone.projectedEndMid.roundToInt()}"
        }

        val pts = byDay.map { (d, p) -> AllTimePoint(d.toString(), p.first, p.second) }
        val rows = listOf(
            WidgetInspectorRow("Cumulative pace so far", "${cone.currentCumMetMin.roundToInt()} MET-m", "at ${cone.nowLabel}"),
            WidgetInspectorRow("Typical 14d median at this hour", cone.typicalAtNowMetMin?.let { "${it.roundToInt()} MET-m" } ?: "unlocks after 3 days"),
            WidgetInspectorRow("Projected bedtime total", "${cone.projectedEndMid.roundToInt()} MET-m", "band ${cone.projectedEndLow.roundToInt()} to ${cone.projectedEndHigh.roundToInt()}"),
            WidgetInspectorRow("Pace status", cone.status.label, "waking window ${cone.wakeLabel} to ${cone.bedLabel}"),
        )
        return AllTimeSeriesData(
            title = "Daily Waking Movement Pace",
            unit = "MET-m",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
            emptyHint = "Needs at least 60 waking minutes of synced activity to build your pace curve.",
        )
    }

    // ── Body Inspector Series Builders (13) ──────────────────────────────────────────────

    private fun collectDailyThermalSeriesF(ctx: CardContext, zone: ZoneId): List<AllTimePoint> {
        val byDay = TreeMap<LocalDate, Pair<Double, String>>()
        for ((d, night) in primaryNightsByWakeDate(ctx.summary)) {
            val c = night.skinTemp?.takeIf { it.isFinite() && it in MIN_PHYSIO_SKIN_TEMP_C..MAX_PHYSIO_SKIN_TEMP_C } ?: continue
            byDay[d] = Units.cToF(c) to "nightly sleep temp"
        }
        val rawByDay = TreeMap<LocalDate, MutableList<Double>>()
        for ((ts, c) in ctx.telemetry.tempsC) {
            if (!isValidEpochSec(ts) || !c.isFinite() || c !in MIN_PHYSIO_SKIN_TEMP_C..MAX_PHYSIO_SKIN_TEMP_C) continue
            val d = safeInstantOfEpochSecond(ts).atZone(zone).toLocalDate()
            rawByDay.getOrPut(d) { ArrayList() }.add(Units.cToF(c))
        }
        for ((d, vals) in rawByDay) {
            val med = bodyMedian(vals) ?: continue
            byDay[d] = med to String.format(Locale.US, "low %.1f°F to high %.1f°F", vals.min(), vals.max())
        }
        return byDay.map { (d, p) -> AllTimePoint(d.toString(), p.first, p.second) }
    }

    private fun buildLiveSkinTempSeries(ctx: CardContext, zone: ZoneId): AllTimeSeriesData {
        val live = computeLiveSkinTemp(ctx.telemetry.tempsC, ctx.nowUnix, zone)
        val pts = collectDailyThermalSeriesF(ctx, zone)
        val rows = listOf(
            WidgetInspectorRow("Latest finger skin temp", live.latestF?.let { "${fmtDec(it, 1)}°F" } ?: "n/a", live.peripheralBand),
            WidgetInspectorRow("Today low / median / high", "${fmtDec(live.dayMinF, 1)}°F / ${fmtDec(live.dayMedianF, 1)}°F / ${fmtDec(live.dayMaxF, 1)}°F"),
            WidgetInspectorRow("Trailing 60m rate", live.rateFPerHour?.let { "${fmtSignedF(it, 1)}/h" } ?: "n/a"),
            WidgetInspectorRow("Samples today / total", "${live.daySampleCount} / ${live.sampleCountTotal}"),
        )
        return AllTimeSeriesData(
            title = "Daily Finger Skin Temperature",
            unit = "°F",
            points = pts,
            detailRows = rows,
            emptyHint = "Sync ring temperature packets (tags 70 and 105) to view your daily °F curve.",
        )
    }

    private fun buildRawThermalTraceSeries(ctx: CardContext, zone: ZoneId): AllTimeSeriesData {
        val raw = buildRawThermalCardData(ctx.telemetry.tempsC).summary
        val pts = collectDailyThermalSeriesF(ctx, zone)
        val rows = listOf(
            WidgetInspectorRow("Median finger skin temp", raw.medianF?.let { "${fmtDec(it, 1)}°F" } ?: "n/a"),
            WidgetInspectorRow("Observed low / high", "${raw.minF?.let { "${fmtDec(it, 1)}°F" } ?: "n/a"} / ${raw.maxF?.let { "${fmtDec(it, 1)}°F" } ?: "n/a"}"),
            WidgetInspectorRow("Middle 50% spread (IQR)", raw.iqrF?.let { "${fmtDec(it, 2)}°F" } ?: "n/a"),
            WidgetInspectorRow("Continuous span", raw.spanHours?.let { "${fmtDec(it, 1)} hrs" } ?: "n/a", "${raw.sampleCount} readings"),
        )
        return AllTimeSeriesData(
            title = "Daily Median Skin Temperature",
            unit = "°F",
            points = pts,
            detailRows = rows,
            emptyHint = "Needs at least 2 synced skin temperature readings.",
        )
    }

    private fun buildNightlyTempDeviationSeries(summary: Summary): AllTimeSeriesData {
        val dev = computeNightlyTempDeviation(summary)
        val pts = if (dev.driftPoints.isNotEmpty()) {
            dev.driftPoints.map { dp ->
                AllTimePoint(
                    day = dp.day,
                    value = dp.deltaF,
                    label = String.format(Locale.US, "%.1f°F abs", dp.tempF),
                )
            }
        } else {
            dev.nights.map { n ->
                AllTimePoint(n.date, 0.0, String.format(Locale.US, "%.1f°F first night", n.tempF))
            }
        }
        val rows = listOf(
            WidgetInspectorRow("Latest offset vs 30d baseline", fmtSignedF(dev.latestDeltaF, 1), dev.status),
            WidgetInspectorRow("Latest nightly skin temp", dev.latestTempF?.let { "${fmtDec(it, 1)}°F" } ?: "n/a"),
            WidgetInspectorRow("Prior 30d personal baseline", dev.latestBaselineF?.let { "${fmtDec(it, 1)}°F" } ?: "n/a", "${dev.latestPriorCount} prior nights"),
            WidgetInspectorRow("Scaled MAD z score", dev.latestRobustZ?.let { String.format(Locale.US, "%+.1f sigma", it) } ?: "n/a"),
        )
        return AllTimeSeriesData(
            title = "Nightly Skin Temp Deviation",
            unit = "°F",
            points = pts,
            higherIsBetter = false,
            detailRows = rows,
            emptyHint = "Needs at least 4 nights with sleeping skin temperature within 30 days.",
        )
    }

    private fun buildThermalStabilitySeries(summary: Summary): AllTimeSeriesData {
        val stab = computeThermalStability(summary)
        val pts = primaryNightsByWakeDate(summary).mapNotNull { (d, night) ->
            val c = night.skinTemp?.takeIf { it.isFinite() && it in MIN_PHYSIO_SKIN_TEMP_C..MAX_PHYSIO_SKIN_TEMP_C } ?: return@mapNotNull null
            AllTimePoint(d.toString(), Units.cToF(c))
        }
        val rows = listOf(
            WidgetInspectorRow("14 night standard deviation", stab.sdF?.let { "${fmtDec(it, 2)}°F" } ?: "n/a", stab.stabilityLabel),
            WidgetInspectorRow("14 night middle spread (IQR)", stab.iqrF?.let { "${fmtDec(it, 2)}°F" } ?: "n/a"),
            WidgetInspectorRow("7 day drift slope", stab.slopeFPerWeek?.let { "${fmtSignedF(it, 1)}/wk" } ?: "n/a", "${stab.slope7dCount} nights in 7d"),
            WidgetInspectorRow("Warm night streak (>=+0.5°F)", "${stab.warmStreakNights} nights"),
        )
        return AllTimeSeriesData(
            title = "Nightly Skin Temperature Stability",
            unit = "°F",
            points = pts,
            detailRows = rows,
            emptyHint = "Needs at least 5 nights with sleeping skin temperature.",
        )
    }

    private fun buildOvernightTempCurveSeries(summary: Summary): AllTimeSeriesData {
        val curve = computeOvernightTempCurve(summary)
        val pts = primaryNightsByWakeDate(summary).mapNotNull { (d, night) ->
            val samplesF = night.series?.temp.orEmpty()
                .filter { it.isFinite() && it in MIN_PHYSIO_SKIN_TEMP_C..MAX_PHYSIO_SKIN_TEMP_C }
                .map(Units::cToF)
            if (samplesF.size >= 6) {
                val m = samplesF.size
                val q1 = max(2, (m * 0.25).roundToInt())
                val q3 = min(m - 2, max(q1, (m * 0.75).roundToInt()))
                val plateauSlice = if (q3 > q1) samplesF.subList(q1, q3) else samplesF.subList(1, m - 1)
                val plat = bodyMedian(plateauSlice) ?: return@mapNotNull null
                val onset = samplesF[q1 - 1] - samplesF.first()
                val preWake = samplesF.last() - plat
                AllTimePoint(
                    day = d.toString(),
                    value = plat,
                    label = "onset ${fmtSignedF(onset, 1)} · pre wake ${fmtSignedF(preWake, 1)}",
                )
            } else {
                val c = night.skinTemp?.takeIf { it.isFinite() && it in MIN_PHYSIO_SKIN_TEMP_C..MAX_PHYSIO_SKIN_TEMP_C } ?: return@mapNotNull null
                AllTimePoint(d.toString(), Units.cToF(c), "nightly summary")
            }
        }
        val rows = listOf(
            WidgetInspectorRow("Latest plateau median", curve.plateauMedianF?.let { "${fmtDec(it, 1)}°F" } ?: "n/a"),
            WidgetInspectorRow("Sleep onset warming (first 25%)", fmtSignedF(curve.onsetChangeF, 1)),
            WidgetInspectorRow("Pre wake cooling (final 25%)", fmtSignedF(curve.preWakeChangeF, 1)),
            WidgetInspectorRow("Overnight range", curve.amplitudeF?.let { "${fmtDec(it, 1)}°F" } ?: "n/a", "${curve.qualifyingNights} curve nights"),
        )
        return AllTimeSeriesData(
            title = "Overnight Plateau Skin Temperature",
            unit = "°F",
            points = pts,
            detailRows = rows,
            emptyHint = "Needs at least 1 night with an overnight temperature trace.",
        )
    }

    private fun buildRespiratoryRateSeries(summary: Summary): AllTimeSeriesData {
        val rr = computeRespiratoryRate(summary)
        val raw = primaryNightsByWakeDate(summary).mapNotNull { (d, night) ->
            val r = night.breathRate?.takeIf { it.isFinite() && it in MIN_PHYSIO_BREATH_RPM..MAX_PHYSIO_BREATH_RPM } ?: return@mapNotNull null
            d to r
        }
        val pts = raw.mapIndexed { i, (d, r) ->
            val cutoff = d.minusDays(30)
            val priors = (0 until i).mapNotNull { j ->
                val (pd, pr) = raw[j]
                if (!pd.isBefore(cutoff) && pd.isBefore(d)) pr else null
            }
            val base = bodyMedian(priors)
            val lbl = base?.let { "vs base ${fmtSignedValue(r - it, "br/m", 1)}" }
            AllTimePoint(d.toString(), r, lbl)
        }
        val rows = listOf(
            WidgetInspectorRow("Latest sleeping breath rate", rr.latestRpm?.let { "${fmtDec(it, 1)} br/m" } ?: "n/a", rr.status),
            WidgetInspectorRow("Prior 30d personal baseline", rr.causalBaselineRpm?.let { "${fmtDec(it, 1)} br/m" } ?: "n/a"),
            WidgetInspectorRow("Offset vs baseline", fmtSignedValue(rr.deltaFromBaselineRpm, "br/m", 1)),
            WidgetInspectorRow("Recent 21 night range", "${fmtDec(rr.minRpm, 1)} to ${fmtDec(rr.maxRpm, 1)} br/m", "typical adult sleep 12 to 20 br/m"),
        )
        return AllTimeSeriesData(
            title = "Nightly Sleeping Breath Rate",
            unit = "br/m",
            points = pts,
            higherIsBetter = false,
            detailRows = rows,
            emptyHint = "Needs at least 3 nights with overnight breathing rate.",
        )
    }

    private fun buildRespiratoryStabilitySeries(summary: Summary): AllTimeSeriesData {
        val stab = computeRespiratoryStability(summary)
        val raw = primaryNightsByWakeDate(summary).mapNotNull { (d, night) ->
            val r = night.breathRate?.takeIf { it.isFinite() && it in MIN_PHYSIO_BREATH_RPM..MAX_PHYSIO_BREATH_RPM } ?: return@mapNotNull null
            d to r
        }
        val pts = raw.mapIndexedNotNull { i, (d, r) ->
            val cutoff = d.minusDays(30)
            val priors = (0 until i).mapNotNull { j ->
                val (pd, pr) = raw[j]
                if (!pd.isBefore(cutoff) && pd.isBefore(d)) pr else null
            }
            val base = bodyMedian(priors)
            if (base != null) {
                AllTimePoint(d.toString(), r - base, String.format(Locale.US, "%.1f br/m", r))
            } else if (raw.size == 1) {
                AllTimePoint(d.toString(), 0.0, String.format(Locale.US, "%.1f br/m", r))
            } else {
                null
            }
        }
        val rows = listOf(
            WidgetInspectorRow("14 night SD / IQR", "${fmtDec(stab.sdRpm, 2)} / ${fmtDec(stab.iqrRpm, 2)} br/m", stab.status),
            WidgetInspectorRow("14 night variation (CV)", stab.cvPct?.let { "${fmtDec(it, 1)}%" } ?: "n/a"),
            WidgetInspectorRow("Recent 3 night shift", fmtSignedValue(stab.recent3NightShiftRpm, "br/m", 1)),
            WidgetInspectorRow("Valid nights recorded", "${stab.validNights}"),
        )
        return AllTimeSeriesData(
            title = "Nightly Breath Rate Shift vs Baseline",
            unit = "br/m",
            points = pts,
            higherIsBetter = false,
            detailRows = rows,
            emptyHint = "Needs at least 5 nights with overnight breathing rate.",
        )
    }

    private fun buildSpo2SummarySeries(summary: Summary): AllTimeSeriesData {
        val spo2 = computeBloodOxygenSummary(summary)
        val pts = primaryNightsByWakeDate(summary).mapNotNull { (d, night) ->
            val validSeries = night.series?.spo2.orEmpty()
                .filter { it.isFinite() && it in MIN_PHYSIO_SPO2_PCT..MAX_PHYSIO_SPO2_PCT }
            val meanPct = night.spo2Mean?.takeIf { it.isFinite() && it in MIN_PHYSIO_SPO2_PCT..MAX_PHYSIO_SPO2_PCT }
                ?: validSeries.takeIf { it.isNotEmpty() }?.average()
                ?: return@mapNotNull null
            val nadir = validSeries.minOrNull()
            AllTimePoint(
                day = d.toString(),
                value = meanPct,
                label = nadir?.let { "low ${it.roundToInt()}% (uncalibrated)" } ?: "uncalibrated Ring 5 curve",
            )
        }
        val rows = listOf(
            WidgetInspectorRow("Latest nightly average", spo2.latestMeanPct?.let { "${fmtDec(it, 0)}%" } ?: "n/a", "Uncalibrated Ring 5 light curve"),
            WidgetInspectorRow("Personal multi night median", spo2.personalMedianPct?.let { "${fmtDec(it, 1)}%" } ?: "n/a", "Compare tonight against this personal anchor"),
            WidgetInspectorRow("Overnight lowest point", spo2.latestMinPct?.let { "${fmtDec(it, 0)}%" } ?: "n/a"),
            WidgetInspectorRow("Time >=95% / <90% (T90)", "${spo2.latestPctAtOrAbove95?.let { "${fmtDec(it, 0)}%" } ?: "n/a"} / ${spo2.latestT90Pct?.let { "${fmtDec(it, 1)}%" } ?: "n/a"}"),
            WidgetInspectorRow(
                label = "Calibration note",
                value = "Generic R curve",
                detail = "92% to 93% here can sit several points below a medical fingertip oximeter; read night to night shifts only.",
            ),
        )
        return AllTimeSeriesData(
            title = "Nightly Blood Oxygen (Uncalibrated Ring 5)",
            unit = "%",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
            emptyHint = "Sync overnight SpO2 red and infrared light packets to track nightly changes.",
        )
    }

    private fun buildSpo2DipsSeries(summary: Summary): AllTimeSeriesData {
        val latest = computeOvernightOxygenDips(summary)
        val pts = primaryNightsByWakeDate(summary).mapNotNull { (d, night) ->
            val valid = night.series?.spo2.orEmpty()
                .filter { it.isFinite() && it in MIN_PHYSIO_SPO2_PCT..MAX_PHYSIO_SPO2_PCT }
            if (valid.size < 10) return@mapNotNull null
            val dips = detectOxygenDips(valid)
            val hours = night.inBedH?.takeIf { it.isFinite() && it >= 0.5 }
            val rate = hours?.let { dips.size.toDouble() / it } ?: dips.size.toDouble()
            AllTimePoint(
                day = d.toString(),
                value = rate,
                label = "${dips.size} dips · low ${valid.min().roundToInt()}%",
            )
        }
        val rows = listOf(
            WidgetInspectorRow("Latest >=3% dips", "${latest.dipCount}", latest.nightDate),
            WidgetInspectorRow("Estimated dips per hour", latest.dipsPerHour?.let { "${fmtDec(it, 1)} /hr" } ?: "n/a"),
            WidgetInspectorRow("Deepest drop / lowest reading", "${latest.deepestDropPct?.let { "-${fmtDec(it, 0)}%" } ?: "0%"} / ${latest.lowestNadirPct?.let { "${fmtDec(it, 0)}%" } ?: "n/a"}"),
            WidgetInspectorRow("Calibration note", "Relative optical dips", "Not a clinical ODI or sleep apnea test"),
        )
        return AllTimeSeriesData(
            title = "Overnight >=3% Oxygen Dips per Hour",
            unit = "dips/h",
            points = pts,
            higherIsBetter = false,
            detailRows = rows,
            emptyHint = "Needs at least 10 overnight SpO2 samples on a primary sleep.",
        )
    }

    private fun buildSymptomRadarSeries(summary: Summary): AllTimeSeriesData {
        val radar = computeSymptomRadarSummary(summary)
        val nights = primaryNightsByWakeDate(summary)
        val pts = ArrayList<AllTimePoint>()

        val tempHist = ArrayList<Pair<LocalDate, Double>>()
        val rrHist = ArrayList<Pair<LocalDate, Double>>()
        val rhrHist = ArrayList<Pair<LocalDate, Double>>()
        val hrvHist = ArrayList<Pair<LocalDate, Double>>()

        for ((d, n) in nights) {
            val cutoff = d.minusDays(30)
            fun zHigh(hist: List<Pair<LocalDate, Double>>, cur: Double?): Double? {
                if (cur == null) return null
                val priors = hist.filter { !it.first.isBefore(cutoff) && it.first.isBefore(d) }.map { it.second }
                if (priors.size < 3) return null
                val med = bodyMedian(priors) ?: return null
                val rSd = bodyRobustSd(priors, med) ?: 0.5
                return (cur - med) / max(rSd, 0.25)
            }
            val tF = n.skinTemp?.takeIf { it.isFinite() && it in MIN_PHYSIO_SKIN_TEMP_C..MAX_PHYSIO_SKIN_TEMP_C }?.let(Units::cToF)
            val rr = n.breathRate?.takeIf { it.isFinite() && it in MIN_PHYSIO_BREATH_RPM..MAX_PHYSIO_BREATH_RPM }
            val rhr = n.rhr?.takeIf { it.isFinite() && it in 30.0..140.0 }
            val hrv = n.hrvMs?.takeIf { it.isFinite() && it in 1.0..400.0 }

            val zScores = listOfNotNull(
                zHigh(tempHist, tF)?.coerceAtLeast(0.0),
                zHigh(rrHist, rr)?.coerceAtLeast(0.0),
                zHigh(rhrHist, rhr)?.coerceAtLeast(0.0),
                zHigh(hrvHist, hrv)?.let { (-it).coerceAtLeast(0.0) },
            )
            if (zScores.isNotEmpty()) {
                val flagged = zScores.count { it >= 1.8 }
                val scorePct = ((zScores.average() / 3.0) * 100.0).coerceIn(0.0, 100.0)
                pts.add(AllTimePoint(d.toString(), scorePct, "$flagged/${zScores.size} shifted"))
            }

            if (tF != null) tempHist.add(d to tF)
            if (rr != null) rrHist.add(d to rr)
            if (rhr != null) rhrHist.add(d to rhr)
            if (hrv != null) hrvHist.add(d to hrv)
        }

        if (radar.date != null && radar.scorePct != null) {
            val idx = pts.indexOfFirst { it.day == radar.date }
            val pt = AllTimePoint(radar.date, radar.scorePct, "${radar.flaggedCount}/${radar.totalCount} shifted (${radar.headline ?: "radar"})")
            if (idx >= 0) pts[idx] = pt else pts.add(pt)
            pts.sortBy { it.day }
        }

        val rows = buildList {
            add(WidgetInspectorRow("Radar status", radar.headline ?: "Awaiting 7 night baseline", radar.sourceKind.replace('-', ' ')))
            radar.scorePct?.let { add(WidgetInspectorRow("Composite shift score", "${it.roundToInt()}%", "${radar.flaggedCount}/${radar.totalCount} signals outside usual band")) }
            for (b in radar.biomarkers) {
                add(WidgetInspectorRow(b.label, b.formattedValue, "usual band ${b.formattedRange}"))
            }
        }
        return AllTimeSeriesData(
            title = "Overnight Multi Signal Shift Score",
            unit = "%",
            points = pts,
            higherIsBetter = false,
            detailRows = rows,
            emptyHint = "Needs at least 7 prior nights to establish personal symptom baselines.",
        )
    }

    private fun buildBodyMassRangeSeries(ctx: CardContext, zone: ZoneId): AllTimeSeriesData {
        val data = computeBodyMassRange(ctx.summary.profile)
        val bmi = data.bmi
        val pts = if (bmi != null && bmi.isFinite()) {
            anchorDatesForProfile(ctx.summary, ctx.nowUnix, zone).map { day ->
                AllTimePoint(day, bmi, "${data.weightLbs?.roundToInt() ?: 0} lbs · ${data.bmiBand?.label ?: "BMI"}")
            }
        } else {
            emptyList()
        }
        val heightStr = if (data.heightFeet != null && data.heightInches != null) "${data.heightFeet} ft ${data.heightInches} in" else "n/a"
        val whoRange = if (data.healthyMinLbs != null && data.healthyMaxLbs != null) {
            "${data.healthyMinLbs.roundToInt()} to ${data.healthyMaxLbs.roundToInt()} lbs"
        } else {
            "n/a"
        }
        val devine = when {
            data.devineRefLbs != null -> "${data.devineRefLbs.roundToInt()} lbs"
            data.devineFemaleLbs != null && data.devineMaleLbs != null -> "${data.devineFemaleLbs.roundToInt()} to ${data.devineMaleLbs.roundToInt()} lbs"
            else -> "n/a"
        }
        val rows = listOf(
            WidgetInspectorRow("Height / weight", "$heightStr / ${data.weightLbs?.let { "${it.roundToInt()} lbs" } ?: "n/a"}"),
            WidgetInspectorRow("Body Mass Index", bmi?.let { "${fmtDec(it, 1)} BMI" } ?: "n/a", data.bmiBand?.label),
            WidgetInspectorRow("WHO healthy range (18.5 to 24.9)", whoRange),
            WidgetInspectorRow("Devine clinical reference", devine),
        )
        return AllTimeSeriesData(
            title = "Profile Body Mass Index",
            unit = "BMI",
            points = pts,
            detailRows = rows,
            emptyHint = "Enter height and weight in your local profile to view BMI and healthy pound ranges.",
        )
    }

    private fun buildRestingMetabolismSeries(ctx: CardContext, zone: ZoneId): AllTimeSeriesData {
        val data = computeRestingMetabolism(ctx.summary.profile)
        val bmr = data.bmrCalPerDay
        val pts = if (bmr != null && bmr.isFinite()) {
            anchorDatesForProfile(ctx.summary, ctx.nowUnix, zone).map { day ->
                val actKcal = ctx.summary.activityDaily[day]?.activeKcal?.takeIf { it.isFinite() && it >= 0.0 }
                val note = actKcal?.let { "+ ${it.roundToInt()} active kcal" } ?: "Mifflin-St Jeor resting burn"
                AllTimePoint(day, bmr, note)
            }
        } else {
            emptyList()
        }
        val kcalPerFt2Hr = if (data.bmrCalPerHour != null && data.bsaFt2 != null && data.bsaFt2 > 0.0) {
            data.bmrCalPerHour / data.bsaFt2
        } else {
            null
        }
        val rows = listOf(
            WidgetInspectorRow("Resting burn (Mifflin-St Jeor)", fmtKcal(bmr), data.bmrCalPerHour?.let { "${fmtDec(it, 0)} kcal/hr" }),
            WidgetInspectorRow("Resting burn per pound", data.bmrCalPerLbDay?.let { "${fmtDec(it, 1)} kcal/lb/day" } ?: "n/a"),
            WidgetInspectorRow("Body Surface Area (Mosteller)", data.bsaFt2?.let { "${fmtDec(it, 1)} ft²" } ?: "n/a", data.bsaVsClinicalRefPct?.let { String.format(Locale.US, "%+.0f%% vs 18.6 ft² ref", it) }),
            WidgetInspectorRow("Heat flux density", kcalPerFt2Hr?.let { "${fmtDec(it, 2)} kcal/ft²/hr" } ?: "n/a"),
        )
        return AllTimeSeriesData(
            title = "Resting Metabolic Rate (Mifflin-St Jeor)",
            unit = "kcal/d",
            points = pts,
            detailRows = rows,
            emptyHint = "Enter height, weight, and age in your profile to calculate resting kcal/day and ft² surface area.",
        )
    }

    private fun buildBodyCompartmentsSeries(ctx: CardContext, zone: ZoneId): AllTimeSeriesData {
        val data = computeBodyCompartments(ctx.summary.profile)
        val lean = data.leanMassLbs
        val pts = if (lean != null && lean.isFinite()) {
            anchorDatesForProfile(ctx.summary, ctx.nowUnix, zone).map { day ->
                AllTimePoint(day, lean, "${fmtDec(data.leanMassPct, 0)}% lean · ${fmtDec(data.totalBodyWaterGallons, 1)} gal water")
            }
        } else {
            emptyList()
        }
        val rows = listOf(
            WidgetInspectorRow("Estimated lean mass (Boer)", lean?.let { "${it.roundToInt()} lbs (${fmtDec(data.leanMassPct, 0)}%)" } ?: "n/a"),
            WidgetInspectorRow("Estimated body water (Watson)", data.totalBodyWaterGallons?.let { "${fmtDec(it, 1)} gal (${fmtDec(data.totalBodyWaterPct, 0)}%)" } ?: "n/a"),
            WidgetInspectorRow("Estimated adult body fat (Deurenberg)", data.deurenbergBodyFatPct?.let { "${fmtDec(it, 1)}%" } ?: "adults 18+ only"),
        )
        return AllTimeSeriesData(
            title = "Estimated Lean Body Mass",
            unit = "lbs",
            points = pts,
            detailRows = rows,
            emptyHint = "Enter height, weight, and age in your profile to estimate body compartments.",
        )
    }

    // ── Rhythm Inspector Series Builders (16) ────────────────────────────────────────────

    private fun collectDailyHrBins(ctx: CardContext, zone: ZoneId): TreeMap<LocalDate, MutableList<Double>> {
        val byDay = TreeMap<LocalDate, MutableList<Double>>()
        val decoded = decodeHourlyHr(ctx.hourlyHrRaw)
        if (decoded != null) {
            for (bin in decoded.bins) {
                val bpm = bin.median?.takeIf { it.isFinite() && it in 30.0..220.0 }
                    ?: listOfNotNull(bin.low, bin.high, bin.min, bin.max)
                        .filter { it.isFinite() && it in 30.0..220.0 }
                        .takeIf { it.isNotEmpty() }
                        ?.average()
                    ?: continue
                val d = parseIsoDate(bin.ymd)
                    ?: bin.unix.takeIf(::isValidEpochSec)?.let { safeInstantOfEpochSecond(it).atZone(zone).toLocalDate() }
                    ?: continue
                byDay.getOrPut(d) { ArrayList() }.add(bpm)
            }
        }
        return byDay
    }

    private fun buildHrClockSeries(ctx: CardContext, zone: ZoneId): AllTimeSeriesData {
        val hrClock = computeHrClockSummary(ctx.hourlyHrRaw)
        val byDay = collectDailyHrBins(ctx, zone)
        val pts = byDay.map { (d, vals) ->
            val swing = if (vals.size >= 2) vals.max() - vals.min() else vals.first()
            val lbl = if (vals.size >= 2) {
                "low ${vals.min().roundToInt()} to peak ${vals.max().roundToInt()} bpm"
            } else {
                "single hour ${vals.first().roundToInt()} bpm"
            }
            AllTimePoint(d.toString(), swing, lbl)
        }
        val rows = listOf(
            WidgetInspectorRow("Peak clock hour", formatWholeHour(hrClock.peakHour), hrClock.peakMedianBpm?.let { "${it.roundToInt()} bpm median" }),
            WidgetInspectorRow("Lowest clock hour", formatWholeHour(hrClock.lowestHour), hrClock.lowestMedianBpm?.let { "${it.roundToInt()} bpm median" }),
            WidgetInspectorRow("24 hour diurnal swing", hrClock.diurnalSwingBpm?.let { "${it.roundToInt()} bpm" } ?: "n/a"),
            WidgetInspectorRow("Clock coverage", "${hrClock.populatedHours} / 24 hrs", "${hrClock.observedDays} days"),
        )
        return AllTimeSeriesData(
            title = "Daily Heart Rate Swing",
            unit = "bpm",
            points = pts,
            detailRows = rows,
            emptyHint = "Needs at least 3 populated clock hours of heart rate.",
        )
    }

    private fun buildActivityClockSeries(summary: Summary): AllTimeSeriesData {
        val clock = computeActivityClockSummary(summary)
        val pts = summary.activityProfile.entries
            .mapNotNull { (rawDay, profile) ->
                val d = parseStoredLocalDay(rawDay) ?: return@mapNotNull null
                if (profile.isEmpty()) return@mapNotNull null
                val sums = DoubleArray(24)
                val counts = IntArray(24)
                for (i in profile.indices) {
                    val v = profile[i]
                    if (!v.isFinite() || v < 0.0) continue
                    val h = ((i * 24) / profile.size).coerceIn(0, 23)
                    sums[h] += v
                    counts[h]++
                }
                var bestH = -1
                var bestMet = -1.0
                for (h in 0..23) {
                    if (counts[h] > 0) {
                        val avg = sums[h] / counts[h]
                        if (avg > bestMet) {
                            bestMet = avg
                            bestH = h
                        }
                    }
                }
                if (bestH < 0) return@mapNotNull null
                AllTimePoint(d.toString(), bestMet, "peak at ${formatWholeHour(bestH)}")
            }
            .sortedBy { it.day }

        val rows = listOf(
            WidgetInspectorRow("Typical peak hour", formatWholeHour(clock.peakHour), clock.peakMedianMet?.let { "${fmtDec(it, 2)} MET" }),
            WidgetInspectorRow("Typical quietest hour", formatWholeHour(clock.quietestHour), clock.quietMedianMet?.let { "${fmtDec(it, 2)} MET" }),
            WidgetInspectorRow("Populated clock hours", "${clock.populatedHours} / 24 hrs", "${clock.profileDays} days"),
        )
        return AllTimeSeriesData(
            title = "Daily Peak Hourly Movement",
            unit = "MET",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
            emptyHint = "Needs at least 2 days of activity profiles.",
        )
    }

    private fun buildTempClockSeries(ctx: CardContext, zone: ZoneId): AllTimeSeriesData {
        val prof = computeCircadianTempProfile(ctx.telemetry.tempsC, zone)
        val pts = collectDailyThermalSeriesF(ctx, zone)
        val rows = listOf(
            WidgetInspectorRow("Warmest clock hour", formatWholeHour(prof.peakHour), prof.peakMedianF?.let { "${fmtDec(it, 1)}°F" }),
            WidgetInspectorRow("Coolest clock hour", formatWholeHour(prof.troughHour), prof.troughMedianF?.let { "${fmtDec(it, 1)}°F" }),
            WidgetInspectorRow("Evening & night vs day rise", formatSignedDeltaF(prof.eveningRiseF, 1)),
            WidgetInspectorRow("24 hour temperature span", prof.diurnalRangeF?.let { "${fmtDec(it, 1)}°F" } ?: "n/a", "${prof.populatedHours}/24 hrs"),
        )
        return AllTimeSeriesData(
            title = "24 Hour Skin Temperature History",
            unit = "°F",
            points = pts,
            detailRows = rows,
            emptyHint = "Needs at least 4 clock hours of skin temperature readings.",
        )
    }

    private fun buildActivityCosinorSeries(summary: Summary): AllTimeSeriesData {
        val card = computeActivityCosinorCard(summary)
        val pts = extractCompleteHourlyMetDays(summary).mapNotNull { row ->
            val fit = fitCosinor24h(row.hours) ?: return@mapNotNull null
            AllTimePoint(
                day = row.dateStr,
                value = fit.amplitude,
                label = "peak ${formatClockHm(fit.acrophaseHour)} · avg ${fmtDec(fit.mesor, 2)}",
            )
        }
        val rows = listOf(
            WidgetInspectorRow("Daily wave peak (acrophase)", formatClockHm(card.fit?.acrophaseHour)),
            WidgetInspectorRow("Daily wave low (trough)", formatClockHm(card.bathyphaseHour)),
            WidgetInspectorRow("All day average (MESOR)", card.fit?.let { "${fmtDec(it.mesor, 2)} MET" } ?: "n/a"),
            WidgetInspectorRow("Wave swing (amplitude)", card.fit?.let { "${fmtDec(it.amplitude, 2)} MET" } ?: "n/a", card.fit?.rSquared?.let { "R² ${fmtDec(it, 2)}" }),
            WidgetInspectorRow("Complete 24h days", "${card.daysCount}"),
        )
        return AllTimeSeriesData(
            title = "Daily Activity Wave Swing (Amplitude)",
            unit = "MET",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
            emptyHint = "Needs at least 2 complete 24 hour activity days.",
        )
    }

    private fun buildHrCosinorSeries(ctx: CardContext, zone: ZoneId): AllTimeSeriesData {
        val hrCos = computeHrCosinor(ctx.hourlyHrRaw, ctx.summary)
        val byDay = collectDailyHrBins(ctx, zone)
        val pts = byDay.mapNotNull { (d, vals) ->
            val med = exactMedian(vals) ?: return@mapNotNull null
            AllTimePoint(d.toString(), med, "${vals.size}h logged")
        }
        val rows = listOf(
            WidgetInspectorRow("Heart rate wave peak", formatClockHm(hrCos.acrophaseHour)),
            WidgetInspectorRow("Overnight low (nadir)", formatClockHm(hrCos.nadirHour)),
            WidgetInspectorRow("All day center (MESOR)", hrCos.fit?.let { "${it.mesor.roundToInt()} bpm" } ?: "n/a"),
            WidgetInspectorRow("Peak to trough wave swing", hrCos.peakToTroughBpm?.let { "${it.roundToInt()} bpm" } ?: "n/a"),
            WidgetInspectorRow("Lag vs activity peak", formatSignedMinutes(hrCos.cardiacVsActivityLagMin)),
        )
        return AllTimeSeriesData(
            title = "Daily Median Hourly Heart Rate",
            unit = "bpm",
            points = pts,
            higherIsBetter = false,
            detailRows = rows,
            emptyHint = "Needs 18+ clock hours of heart rate across all four 6 hour blocks.",
        )
    }

    private fun buildBiphasicRhythmSeries(summary: Summary): AllTimeSeriesData {
        val bi = computeBiphasicHarmonic(summary)
        val omega = 2.0 * PI / 24.0
        val pts = extractCompleteHourlyMetDays(summary).mapNotNull { row ->
            var c1 = 0.0
            var s1 = 0.0
            var c2 = 0.0
            var s2 = 0.0
            for (h in 0 until 24) {
                val y = row.hours[h]
                val w1 = omega * h
                c1 += y * cos(w1)
                s1 += y * sin(w1)
                c2 += y * cos(2.0 * w1)
                s2 += y * sin(2.0 * w1)
            }
            val a24 = (2.0 / 24.0) * sqrt(c1 * c1 + s1 * s1)
            val a12 = (2.0 / 24.0) * sqrt(c2 * c2 + s2 * s2)
            val ratio = if (a24 > 1e-6) a12 / a24 else 0.0
            val lbl = when {
                ratio >= 0.35 -> "biphasic 2 peak"
                ratio >= 0.25 -> "mild midday dip"
                else -> "single peak"
            }
            AllTimePoint(row.dateStr, ratio, lbl)
        }
        val rows = listOf(
            WidgetInspectorRow("Daytime pattern", bi.patternLabel ?: "n/a"),
            WidgetInspectorRow("Midday dip clock hour", formatClockHm(bi.middayDipHour)),
            WidgetInspectorRow("Morning / evening peaks", "${formatClockHm(bi.morningPeakHour)} / ${formatClockHm(bi.eveningPeakHour)}"),
            WidgetInspectorRow("12h to 24h wave ratio", fmtDec(bi.harmonicRatio, 2), bi.r2Combined?.let { "combined R² ${fmtDec(it, 2)}" }),
        )
        return AllTimeSeriesData(
            title = "Daily 12h / 24h Biphasic Wave Ratio",
            unit = "ratio",
            points = pts,
            detailRows = rows,
            emptyHint = "Needs at least 3 complete 24 hour activity days.",
        )
    }

    private fun buildPhaseAlignmentSeries(ctx: CardContext): AllTimeSeriesData {
        val phase = computePhaseAlignment(ctx.summary, ctx.hourlyHrRaw)
        val actPeakByDate = HashMap<LocalDate, Double>()
        for (row in extractCompleteHourlyMetDays(ctx.summary)) {
            val d = row.date ?: continue
            val fit = fitCosinor24h(row.hours) ?: continue
            if (fit.amplitude > 1e-6) actPeakByDate[d] = fit.acrophaseHour
        }
        val fallbackPeak = phase.activityAcrophaseHour
        val pts = extractPrimarySleepEpisodes(ctx.summary).mapNotNull { ep ->
            val actPeak = actPeakByDate[ep.wakeDate] ?: fallbackPeak ?: return@mapNotNull null
            val angle = forwardClockDiffHours(ep.midpointClockHour, actPeak)
            AllTimePoint(
                day = ep.wakeDate.toString(),
                value = angle,
                label = "sleep mid ${formatClockHm(ep.midpointClockHour)} -> peak ${formatClockHm(actPeak)}",
            )
        }
        val rows = listOf(
            WidgetInspectorRow("Sleep midpoint to activity peak", phase.sleepToActivityAngleH?.let { "${fmtDec(it, 1)} hrs" } ?: "n/a", phase.alignmentLabel),
            WidgetInspectorRow("Median sleep midpoint", formatClockHm(phase.sleepMidpointHour)),
            WidgetInspectorRow("Activity peak hour", formatClockHm(phase.activityAcrophaseHour)),
            WidgetInspectorRow("Quietest 5h (L5) vs sleep mid", formatSignedMinutes(phase.l5VsSleepOffsetMin)),
            WidgetInspectorRow("Heart rate nadir", formatClockHm(phase.hrNadirHour)),
        )
        return AllTimeSeriesData(
            title = "Sleep Midpoint to Activity Peak Angle",
            unit = "hrs",
            points = pts,
            detailRows = rows,
            emptyHint = "Needs at least 3 primary sleeps and 3 complete 24 hour activity days.",
        )
    }

    private fun buildNpcraSeries(summary: Summary): AllTimeSeriesData {
        val npcra = computeNpcraAmplitude(summary)
        val pts = extractCompleteHourlyMetDays(summary).mapNotNull { row ->
            val prefix = DoubleArray(49)
            for (i in 0 until 48) prefix[i + 1] = prefix[i] + row.hours[i % 24]
            var m10 = Double.NEGATIVE_INFINITY
            var l5 = Double.POSITIVE_INFINITY
            for (s in 0 until 24) {
                m10 = max(m10, (prefix[s + 10] - prefix[s]) / 10.0)
                l5 = min(l5, (prefix[s + 5] - prefix[s]) / 5.0)
            }
            val denom = m10 + l5
            if (denom <= 1e-12) return@mapNotNull null
            val ra = ((m10 - l5) / denom).coerceIn(0.0, 1.0)
            AllTimePoint(row.dateStr, ra, String.format(Locale.US, "M10 %.2f / L5 %.2f", m10, l5))
        }
        val rows = listOf(
            WidgetInspectorRow("Relative Amplitude (0 to 1)", fmtDec(npcra.relativeAmplitude, 2), npcra.amplitudeLabel),
            WidgetInspectorRow("Busiest 10h (M10) onset & mean", "${formatClockHm(npcra.m10OnsetHour)} · ${fmtDec(npcra.m10MeanMet, 2)} MET"),
            WidgetInspectorRow("Quietest 5h (L5) onset & mean", "${formatClockHm(npcra.l5OnsetHour)} · ${fmtDec(npcra.l5MeanMet, 2)} MET"),
            WidgetInspectorRow("Complete 24h days", "${npcra.daysCount}"),
        )
        return AllTimeSeriesData(
            title = "Daily Active vs Rest Relative Amplitude",
            unit = "RA",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
            emptyHint = "Needs at least 3 complete 24 hour activity days.",
        )
    }

    private fun buildIsIvStabilitySeries(summary: Summary): AllTimeSeriesData {
        val stab = computeStabilityFragmentation(summary)
        val pts = extractCompleteHourlyMetDays(summary).mapNotNull { row ->
            val mean = row.hours.average()
            var denom = 0.0
            for (v in row.hours) {
                val d = v - mean
                denom += d * d
            }
            if (denom <= 1e-12) return@mapNotNull null
            var num = 0.0
            for (i in 1 until 24) {
                val step = row.hours[i] - row.hours[i - 1]
                num += step * step
            }
            val dayIv = (24.0 * num) / (23.0 * denom)
            val lbl = when {
                dayIv <= 0.70 -> "smooth day"
                dayIv <= 1.10 -> "moderate switches"
                else -> "choppy switches"
            }
            AllTimePoint(row.dateStr, dayIv, lbl)
        }
        val rows = listOf(
            WidgetInspectorRow("Day to day routine repeat (IS)", fmtDec(stab.interdailyStability, 2), "${stab.stabilityLabel ?: "n/a"} (0 to 1, higher is steadier)"),
            WidgetInspectorRow("Within day choppiness (IV)", fmtDec(stab.intradailyVariability, 2), "${stab.fragmentationLabel ?: "n/a"} (0 to 2, lower is smoother)"),
            WidgetInspectorRow("Sharpest transition block", stab.highestSwitchBlock ?: "n/a"),
            WidgetInspectorRow("Complete 24h days", "${stab.daysCount}"),
        )
        return AllTimeSeriesData(
            title = "Daily Intradaily Choppiness (IV)",
            unit = "IV",
            points = pts,
            higherIsBetter = false,
            detailRows = rows,
            emptyHint = "Needs at least 3 complete 24 hour activity days.",
        )
    }

    private fun buildPeakActivityDriftSeries(summary: Summary): AllTimeSeriesData {
        val drift = computeDailyPeakDrift(summary)
        val meanH = drift.circularMeanHour ?: 14.0
        val pts = drift.points.map { p ->
            val signedOff = signedCircularDiffHours(meanH, p.acrophaseHour)
            AllTimePoint(p.date, signedOff, "peak ${formatClockHm(p.acrophaseHour)}")
        }
        val rows = listOf(
            WidgetInspectorRow("Average daily peak hour", formatClockHm(drift.circularMeanHour), drift.stabilityLabel),
            WidgetInspectorRow("Circular spread (SD)", drift.circularSdHours?.let { "±${fmtDec(it, 1)} hrs" } ?: "n/a"),
            WidgetInspectorRow("Clock lock strength (0 to 1)", fmtDec(drift.resultantR, 2)),
            WidgetInspectorRow("Median day to day shift", formatUnsignedMinutes(drift.medianDailyShiftMin)),
            WidgetInspectorRow("Recent window drift", formatSignedMinutes(drift.recentDriftMin)),
        )
        return AllTimeSeriesData(
            title = "Daily Activity Peak Offset vs Mean",
            unit = "hrs",
            points = pts,
            higherIsBetter = false,
            detailRows = rows,
            emptyHint = "Needs at least 4 complete 24 hour activity days.",
        )
    }

    private fun buildChronotypeSeries(summary: Summary): AllTimeSeriesData {
        val chrono = computeChronotypeMctq(summary)
        val pts = extractPrimarySleepEpisodes(summary).map { ep ->
            val hoursAfterMidnight = toNoonShiftedHour(ep.midpointClockHour) - 12.0
            val isFree = ep.wakeDate.dayOfWeek == DayOfWeek.SATURDAY || ep.wakeDate.dayOfWeek == DayOfWeek.SUNDAY
            AllTimePoint(
                day = ep.wakeDate.toString(),
                value = hoursAfterMidnight,
                label = "mid ${formatClockHm(ep.midpointClockHour)} (${if (isFree) "weekend" else "workday"})",
            )
        }
        val naturalWin = if (chrono.naturalSleepStartHour != null && chrono.naturalSleepEndHour != null) {
            "${formatClockHm(chrono.naturalSleepStartHour)} to ${formatClockHm(chrono.naturalSleepEndHour)}"
        } else {
            "n/a"
        }
        val rows = listOf(
            WidgetInspectorRow("Chronotype category", chrono.category?.label ?: "n/a"),
            WidgetInspectorRow("Corrected free day midpoint (MSFsc)", formatClockHm(chrono.msfscHour)),
            WidgetInspectorRow("Raw weekend / workday midpoints", "${formatClockHm(chrono.msfRawHour)} / ${formatClockHm(chrono.mswHour)}"),
            WidgetInspectorRow("Catch up sleep adjustment", formatUnsignedMinutes(chrono.debtCorrectionMin)),
            WidgetInspectorRow("Estimated natural sleep window", naturalWin),
        )
        return AllTimeSeriesData(
            title = "Nightly Sleep Midpoint (Hours vs Midnight)",
            unit = "hrs",
            points = pts,
            detailRows = rows,
            emptyHint = "Needs at least 3 weekday and 2 weekend primary sleeps.",
        )
    }

    private fun buildSocialJetlagSeries(summary: Summary): AllTimeSeriesData {
        val sjl = computeSocialJetlagSummary(summary)
        val episodes = extractPrimarySleepEpisodes(summary)
        val anchorMid = sjl.weekdayMidpointHour
            ?: episodes.firstOrNull()?.midpointClockHour
            ?: 3.0
        val pts = episodes.map { ep ->
            val shiftMin = abs(signedCircularDiffHours(anchorMid, ep.midpointClockHour)) * 60.0
            val isWe = ep.wakeDate.dayOfWeek == DayOfWeek.SATURDAY || ep.wakeDate.dayOfWeek == DayOfWeek.SUNDAY
            AllTimePoint(
                day = ep.wakeDate.toString(),
                value = shiftMin,
                label = "mid ${formatClockHm(ep.midpointClockHour)} (${if (isWe) "weekend" else "workday"})",
            )
        }
        val rows = listOf(
            WidgetInspectorRow("Social jetlag |MSF - MSW|", formatUnsignedMinutes(sjl.socialJetlagMin), sjl.severityLabel),
            WidgetInspectorRow("Sleep corrected jetlag (SJLsc)", formatUnsignedMinutes(sjl.sleepCorrectedJetlagMin)),
            WidgetInspectorRow("Signed weekend shift", formatSignedMinutes(sjl.signedShiftMin)),
            WidgetInspectorRow("Workday / weekend midpoints", "${formatClockHm(sjl.weekdayMidpointHour)} / ${formatClockHm(sjl.weekendMidpointHour)}"),
        )
        return AllTimeSeriesData(
            title = "Nightly Midpoint Shift vs Workday Clock",
            unit = "min",
            points = pts,
            higherIsBetter = false,
            detailRows = rows,
            emptyHint = "Needs at least 2 weekday and 1 weekend primary sleep.",
        )
    }

    private fun buildWeeklyRhythmSeries(summary: Summary): AllTimeSeriesData {
        val weekly = computeWeeklyRhythmSummary(summary)
        val kind = weekly.defaultMetric
        val pts = when (kind) {
            WeeklyMetricKind.STEPS -> summary.activityDaily.entries.mapNotNull { (raw, st) ->
                val d = parseStoredLocalDay(raw) ?: return@mapNotNull null
                val s = st.steps?.takeIf { it.isFinite() && it >= 0.0 } ?: return@mapNotNull null
                AllTimePoint(d.toString(), s, d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US))
            }.sortedBy { it.day }

            WeeklyMetricKind.MILES -> summary.activityDaily.entries.mapNotNull { (raw, st) ->
                val d = parseStoredLocalDay(raw) ?: return@mapNotNull null
                val m = st.distanceM?.takeIf { it.isFinite() && it >= 0.0 } ?: return@mapNotNull null
                AllTimePoint(d.toString(), Units.mToMiles(m), d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US))
            }.sortedBy { it.day }

            WeeklyMetricKind.SLEEP -> primaryNightsByWakeDate(summary).mapNotNull { (d, n) ->
                val h = n.inBedH?.takeIf { it.isFinite() && it > 0.0 } ?: return@mapNotNull null
                AllTimePoint(d.toString(), h, d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US))
            }

            WeeklyMetricKind.HRV -> primaryNightsByWakeDate(summary).mapNotNull { (d, n) ->
                val hrv = n.hrvMs?.takeIf { it.isFinite() && it > 0.0 } ?: return@mapNotNull null
                AllTimePoint(d.toString(), hrv, d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US))
            }
        }
        val rows = weekly.showcase.buckets.map { b ->
            val v = kind.valueOf(b)
            val txt = if (v != null && v.isFinite()) "${fmtDec(v, kind.decimals)} ${kind.unit}" else "no data"
            WidgetInspectorRow(b.shortLabel, txt, "${kind.countOf(b)} recorded")
        }
        return AllTimeSeriesData(
            title = "Weekly Rhythm (${kind.label})",
            unit = kind.unit,
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
            emptyHint = "Needs data across at least 4 days of the week.",
        )
    }

    private fun buildWeekdayWeekendSeries(summary: Summary): AllTimeSeriesData {
        val contrast = computeWeekdayWeekendContrast(summary)
        val sleepPts = primaryNightsByWakeDate(summary).mapNotNull { (d, n) ->
            val h = n.inBedH?.takeIf { it.isFinite() && it > 0.0 } ?: return@mapNotNull null
            val group = if (d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY) "Weekend" else "Workday"
            AllTimePoint(d.toString(), h, group)
        }
        val stepPts = if (sleepPts.isEmpty()) {
            summary.activityDaily.entries.mapNotNull { (raw, st) ->
                val d = parseStoredLocalDay(raw) ?: return@mapNotNull null
                val s = st.steps?.takeIf { it.isFinite() && it >= 0.0 } ?: return@mapNotNull null
                val group = if (d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY) "Weekend" else "Workday"
                AllTimePoint(d.toString(), s, group)
            }.sortedBy { it.day }
        } else {
            emptyList()
        }
        val rows = buildList {
            for (r in contrast.rows) {
                add(WidgetInspectorRow(r.key.label, "${r.weekdayDisplay} vs ${r.weekendDisplay}", "weekend shift ${r.deltaDisplay}"))
            }
            add(WidgetInspectorRow("Recorded days", "${contrast.weekdayDaysCount} workdays · ${contrast.weekendDaysCount} weekend days"))
        }
        return if (sleepPts.isNotEmpty()) {
            AllTimeSeriesData(
                title = "Workday vs Weekend Time in Bed",
                unit = "hrs",
                points = sleepPts,
                higherIsBetter = true,
                detailRows = rows,
            )
        } else {
            AllTimeSeriesData(
                title = "Workday vs Weekend Daily Steps",
                unit = "steps",
                points = stepPts,
                higherIsBetter = true,
                detailRows = rows,
                emptyHint = "Needs at least 2 workdays and 1 weekend day with recorded data.",
            )
        }
    }

    private fun buildPolarEnergyRoseSeries(ctx: CardContext, zone: ZoneId): AllTimeSeriesData {
        val rose = computePolarEnergyRose(ctx, zone)
        val snap = rose.snapshotFor(rose.defaultMode)
        val byDay = TreeMap<LocalDate, Pair<Double, String>>()

        for ((rawDay, profile) in ctx.summary.activityProfile) {
            val d = parseStoredLocalDay(rawDay) ?: continue
            if (profile.isEmpty()) continue
            val sums = DoubleArray(24)
            val counts = IntArray(24)
            for (i in profile.indices) {
                val v = profile[i]
                if (!v.isFinite() || v < 0.0) continue
                val h = ((i * 24) / profile.size).coerceIn(0, 23)
                sums[h] += v.coerceAtMost(20.0)
                counts[h]++
            }
            var peakH = -1
            var peakV = -1.0
            for (h in 0..23) {
                if (counts[h] > 0) {
                    val m = sums[h] / counts[h]
                    if (m > peakV) {
                        peakV = m
                        peakH = h
                    }
                }
            }
            if (peakH >= 0) byDay[d] = peakV to "peak ${formatWholeHour(peakH)}"
        }

        val rawByDay = extractTimedMetMinutes(ctx, zone).groupBy { it.localDay }
        for ((d, mins) in rawByDay) {
            val byHour = mins.groupBy { floor(it.localHour).toInt().coerceIn(0, 23) }
            val best = byHour.maxByOrNull { (_, list) -> list.sumOf { max(0.0, it.met - 1.0) } / list.size.toDouble() }
            if (best != null) {
                val activeMet = best.value.sumOf { max(0.0, it.met - 1.0) } / best.value.size.toDouble()
                byDay[d] = activeMet to "peak ${formatWholeHour(best.key)}"
            }
        }

        val pts = byDay.map { (d, p) -> AllTimePoint(d.toString(), p.first, p.second) }
        val rows = listOf(
            WidgetInspectorRow("Dominant energy window", snap.dominantWindow ?: "n/a", "peak hour ${formatWholeHour(snap.peakHour)}"),
            WidgetInspectorRow("Morning / afternoon share", "${snap.morningPct.roundToInt()}% / ${snap.afternoonPct.roundToInt()}%"),
            WidgetInspectorRow("Evening / overnight share", "${snap.eveningPct.roundToInt()}% / ${snap.overnightPct.roundToInt()}%"),
            WidgetInspectorRow("Typical sleep arc", if (rose.sleepStartHour != null && rose.sleepEndHour != null) "${formatClockHm(rose.sleepStartHour)} to ${formatClockHm(rose.sleepEndHour)}" else "n/a"),
        )
        return AllTimeSeriesData(
            title = "Daily Peak Hourly Active MET",
            unit = "MET",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
            emptyHint = "Needs at least 4 clock hours of movement data.",
        )
    }

    private fun buildConsistencyCalendarSeries(summary: Summary): AllTimeSeriesData {
        val cal = computeConsistencyCalendar(summary)
        val allSlice = sliceConsistencyCalendar(cal, CalendarWindow.ALL, ConsistencyMetric.ALL_3)
        val pts = cal.allWeeks
            .asSequence()
            .flatMap { it.days.asSequence() }
            .filter { !it.isFuture && it.metricsPresent > 0 }
            .map { cell ->
                val hitPct = (cell.goalsHit.toDouble() / cell.metricsPresent.toDouble()) * 100.0
                AllTimePoint(
                    day = cell.dateStr,
                    value = hitPct,
                    label = "${cell.goalsHit}/${cell.metricsPresent} targets hit",
                )
            }
            .toList()

        val rows = listOf(
            WidgetInspectorRow("30 day All 3 hit rate", cal.default30dAll3.hitRatePct?.let { "${it.roundToInt()}%" } ?: "n/a"),
            WidgetInspectorRow("Current / all time streak", "${cal.default30dAll3.currentStreak}d / ${allSlice.longestStreak}d"),
            WidgetInspectorRow("All time hit rate", allSlice.hitRatePct?.let { "${it.roundToInt()}%" } ?: "n/a", "${cal.totalRecordedDays} days (${cal.totalWeeks} weeks)"),
            WidgetInspectorRow("Targets used", "${fmtDec(cal.sleepTargetH, 1)}h sleep · ${cal.hrvBaselineMs?.let { "${it.roundToInt()} ms HRV" } ?: "HRV base"} · ${fmtInt(cal.stepsTarget)} steps"),
        )
        return AllTimeSeriesData(
            title = "Daily Target Hit Rate",
            unit = "%",
            points = pts,
            higherIsBetter = true,
            detailRows = rows,
            emptyHint = "Needs at least 5 recorded days of sleep, HRV, or step history.",
        )
    }
}
