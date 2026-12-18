# Activity Domain Cards

The Activity domain tracks movement volume, movement intensity, sitting bouts, and structured exercise sessions. Every card belongs to one of four sections on `ActivityScreen`: Live, Volume, Intensity, and Bouts. Display values use US Imperial units (miles, feet, and calories) while keeping SI storage fields intact.

Metrics that belong to other charters stay out of this screen. Twenty four hour circadian activity clocks, cosinor fits, and day of week patterns belong to Rhythm. Training load ratios such as ACWR and strain models belong to Recovery. Heart rate zones and VO2max belong to Heart. Cross metric correlations belong to Links.

## Live

### Live MET Stream

Question: How intensely are you moving minute by minute today?

Source: Raw ring tag 80 (`activity_information` `met` array), mapped onto local clock time through `CardContext.unixOf`.

Method: The engine expands each tag 80 packet at one minute per array element (`unixOf(ev) + i * 60`), keeps finite values between 0.5 and 25.0 MET, and deduplicates overlapping packets by minute epoch with the latest packet winning. For the latest synced local calendar day, it computes mean MET, peak MET, net MET minutes above 1.0, and minute counts across sedentary (below 1.5), light (1.5 to below 3.0), moderate (3.0 to below 6.0), and vigorous (6.0 or higher) bands.

Gate: Requires at least 5 valid minutes of live MET data on the latest synced day.

Citation: Ainsworth et al. (2011), Compendium of Physical Activities.

### Live Motion

Question: How much accelerometer movement is the ring capturing today?

Source: Raw ring tag 71 (`motion_event`: `motion_seconds` and `low_intensity`), raw tag 107 (`motion_period`: `motion_levels`), and `CardContext.telemetry.motionSamples` as a fallback when tag 71 events are not loaded directly.

Method: Each tag 71 packet summarizes a 30 second accelerometer window. Values for `motion_seconds` and `low_intensity` are clamped to 0 through 30 seconds, summed across the latest synced calendar day to measure total moving duration and percentage of observed time in motion, and paired with mean and peak intensity levels from tag 107 `motion_levels`.

Gate: Requires at least 5 valid motion packets (tag 71 or tag 107) on the latest synced day.

Citation: None (direct ring sensor telemetry).

### Vigorous Bursts

Question: How many brief high intensity lifestyle bursts did you hit today?

Source: Raw ring tag 80 (`activity_information` minute level `met` array) for the latest synced day.

Method: The engine scans minute epochs strictly consecutively so missing minutes never merge separate bouts. Unbroken bouts at 6.0 MET or higher lasting 1 to 2 minutes count as Vigorous Intermittent Lifestyle Physical Activity (VILPA) micro bouts and are tracked against the 3 to 4 daily burst target. Longer vigorous bouts (3 or more minutes) and short brisk bursts (1 to 5 minutes at 3.0 MET or higher) are reported alongside the peak burst MET.

Gate: Requires at least 30 valid minutes of live MET data on the latest synced day.

Citation: Stamatakis et al. (2022), Nature Medicine.

## Volume

### Steps & Tier

Question: How many steps did you take and which activity tier are you in?

Source: `summary.activityDaily` (`steps`) and `summary.profile` (`age`).

Method: The latest valid daily step count is placed on the graduated Tudor-Locke step index: Sedentary below 5,000 steps, Low Active from 5,000 to 7,499, Somewhat Active from 7,500 to 9,999, Active from 10,000 to 12,499, and Highly Active at 12,500 or above. Rolling 7 day and 30 day averages divide strictly by observed days inside each calendar window without imputing missing days as zero. Longevity reference ranges adjust by age (6,000 to 8,000 steps for age 60 or older, and 8,000 to 10,000 steps below age 60).

Gate: Requires at least 1 day with valid non negative step data.

Citation: Tudor-Locke et al. (2011); Paluch et al. (2022).

### Distance in Miles

Question: How many miles have you covered recently?

Source: `summary.activityDaily` (`distance_m`, `steps`), converted with `Units.mToMiles`.

Method: Daily distances in meters convert to US statute miles (`meters / 1609.344`) for the latest 14 observed days. The engine computes the rolling 7 calendar day total, observed daily average miles, and 30 day total. Where both distance and positive steps exist, it estimates stride length in feet and keeps physiologically plausible values between 0.5 and 8.0 feet per step.

Gate: Requires at least 1 day with valid non negative distance data.

Citation: None (standard US Imperial unit conversion).

### Energy & PAL

Question: How much daily energy goes to movement versus resting metabolism?

Source: `summary.activityDaily` (`active_kcal`, `total_kcal`), displayed as US calories (`cal`).

Method: Resting metabolic expenditure is computed as `total_kcal - active_kcal` on days where total strictly exceeds active. Physical Activity Level (`PAL = total / resting`) is classified against FAO/WHO/UNU adult lifestyle bands: below 1.40 Very Low, 1.40 to 1.69 Sedentary or Light, 1.70 to 1.99 Moderately Active, 2.00 to 2.40 Vigorously Active, and above 2.40 Extreme Output. Active share percentage and 7 day averages are shown alongside daily stacked bars.

Gate: Requires at least 1 day with valid active and total calories where total exceeds active.

Citation: Joint FAO/WHO/UNU Expert Consultation (2004).

### Streaks & Bests

Question: What are your longest active streaks and all time best days?

Source: `summary.activityDaily` (`steps`, `distance_m`, `active_kcal`).

Method: The engine walks dates in calendar order and counts strictly consecutive days meeting 7,500 steps (Somewhat Active) and 10,000 steps (Active). Any missing calendar day resets the run so gaps never inflate a streak. It reports current streaks anchored on the latest recorded day, all time longest streaks, the percentage of recorded days at or above 7,500 steps, a 14 day calendar strip, and single day personal bests for steps, miles, and active calories.

Gate: Requires at least 3 days of recorded activity history.

Citation: Tudor-Locke et al. (2011).

## Intensity

### Daily Intensity Zones

Question: How is each day split across sedentary, light, moderate, and vigorous METs?

Source: `summary.activityProfile` (96 bins of 15 minutes per day) and `summary.activityDaily` (rolling 7 day totals).

Method: This card inherits `buildCircadianActivity` and `ActivityZonesStackedChart` to plot up to 14 days of sedentary (below 1.5), light (1.5 to below 3.0), and active (3.0 or higher) minutes alongside rolling 7 day steps, miles, and active calories. It supplements the stacked bars with a 4 zone breakdown separating moderate (3.0 to below 6.0) from vigorous (6.0 or higher) minutes for the latest day and 7 day daily means.

Gate: Requires at least 1 day with a valid MET profile.

Citation: Ainsworth et al. (2011).

### WHO Movement Goal

Question: Are you meeting weekly moderate and vigorous activity guidelines?

Source: `summary.activityProfile` across a rolling 7 calendar day window anchored on the latest recorded profile day.

Method: Moderate minutes (3.0 to below 6.0 MET) and vigorous minutes (6.0 or higher MET) are summed across the 7 day window. Weighted moderate equivalent minutes equal `moderate + 2 * vigorous`, compared against the WHO 2020 adult target of 150 minutes (minimum) and 300 minutes (optimal). Weekly active MET minutes sum `MET * bucket_minutes` over bins at 3.0 MET or higher and are categorized against IPAQ thresholds of 600 (Moderate) and 3,000 (High) MET minutes per week.

Gate: Requires at least 3 days with MET profiles inside the rolling 7 day window.

Citation: Bull et al. (2020), WHO Guidelines on Physical Activity and Sedentary Behaviour; Craig et al. (2003), IPAQ Scoring Protocol.

### Peak Intensity MX

Question: What MET intensity do you sustain across your most active minutes?

Source: `summary.activityProfile` (96 bins of 15 minutes per day).

Method: Following the Rowlands MX framework, each day's finite non negative MET bins are sorted descending. For target durations of 15, 30, 60, and 120 minutes, the engine takes the minimum MET sustained across the most active accumulated minutes (`k = ceil(X / bucket_minutes)`). The latest day profile is plotted against the 7 day rolling median across M15, M30, M60, and M120 without relying on fixed intensity cut points.

Gate: Requires at least 2 days with valid MET profiles.

Citation: Rowlands et al. (2019), Sports Medicine Open.

## Bouts

### Sitting Bouts

Question: How long are your unbroken waking sitting stretches and how often do you break them?

Source: `summary.activityProfile` (15 minute MET bins) bounded to waking hours using `summary.nights` (defaulting to 07:00 through 23:00 when sleep logs are absent).

Method: Restricting analysis to waking hours prevents overnight sleep from inflating sitting totals. Within each day's waking window, contiguous bins below 1.5 MET form unbroken sedentary bouts. The engine measures total waking sitting time, longest unbroken bout, counts of prolonged bouts lasting at least 30 minutes and at least 60 minutes, and sedentary breaks defined as direct transitions from a sedentary bin to a non sedentary bin.

Gate: Requires at least 1 day with a valid waking MET profile.

Citation: Tremblay et al. (2017), Sedentary Behavior Research Network; Diaz et al. (2017), Annals of Internal Medicine.

### Active Hours

Question: Across how many distinct waking hours do you get up and move?

Source: `summary.activityProfile` (15 minute MET bins) within each day's waking window from `summary.nights`.

Method: Valid waking bins are grouped by clock hour (0 through 23). Each distinct waking hour with at least one bin at 1.5 MET or higher counts as a move hour (compared against a 12 hour daily benchmark), and each hour with at least one bin at 3.0 MET or higher counts as a brisk hour. The chart displays the last 14 observed days along with 7 day averages and 12 hour goal hit count.

Gate: Requires at least 1 day with a valid waking MET profile.

Citation: Ainsworth et al. (2011).

### Detected Workouts

Question: What structured exercise sessions has the ring detected?

Source: `summary.workouts` (populated by on device automatic activity detection; empty in the `lite` flavor).

Method: Confirmed sessions (`isWorkout >= 0.5`, positive duration, non blank label, and valid start date) are totaled over a rolling 7 calendar day window anchored on the latest session date. The card summarizes weekly session count, weekly exercise minutes, average and longest duration, percentage share by normalized activity label, and up to 6 recent sessions.

Gate: Requires at least 1 detected workout session.

Citation: None (on device workout summary).
