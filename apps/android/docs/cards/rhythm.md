# Rhythm Domain Cards

The Rhythm domain answers when physiological events happen on the 24 hour clock and the 7 day calendar. It stays strictly scoped to clock timing, circadian waves, day to day rhythm stability, chronotype, and calendar patterns. Sleep duration and regularity belong to Sleep, movement totals and intensity zones belong to Activity, single day heart rate and HRV distributions belong to Heart, and cross metric correlations belong to Links.

All 14 cards live in `apps/android/app/src/main/java/md/thomas/openoura/cards/rhythm/` and group into four filter sections on `RhythmScreen`: Clocks, Circadian, Stability, and Calendar. Every card displays US Imperial units (`°F`, `±°F`, `mi`) while keeping SI internally, gates on an honest minimum sample size via `CardState`, and renders a clear progress bar when the ring has not yet collected enough data.

## Clocks

### 24-Hour Heart Rate

This card answers how your heart rate rises and falls across the 24 hour clock. It reads `hourlyHrRaw` from `Core.hourlyHr` through the shared `buildHourlyHrShowcase` engine and renders the inherited `CircadianHrRangeChart`.

The engine groups all valid hourly heart rate bins by clock hour from 00:00 to 23:00 across observed days. For each populated hour it calculates the median heart rate alongside observed minimum and maximum whiskers, leaving unobserved hours blank rather than imputing zeros. The card also reports the peak hour, lowest hour, diurnal median swing in bpm, and hourly clock coverage.

Gate: 3 populated clock hours of heart rate so the card lights up on day one as hours accumulate.

Citation: Descriptive 24 hour aggregation.

### 24-Hour Activity Clock

This card answers at which hours of the day you are typically most active. It reads `summary.activityProfile` (96 fifteen minute MET buckets per calendar day) through the shared `buildCircadianActivity` engine and renders the inherited `CircadianMetChart`. Intensity zones and weekly step totals are excluded because they belong to the Activity domain.

Each calendar day is reduced to 24 hourly mean MET values after filtering nonfinite and negative entries. Across days, the engine computes the median plus the 25th and 75th percentile band for every clock hour, along with the peak active hour and quietest clock hour.

Gate: 2 calendar days with activity profiles (and at least 2 populated clock hours) so the interquartile band reflects multi day variation.

Citation: Descriptive 24 hour aggregation.

### 24-Hour Skin Temp

This card answers when your finger skin temperature rises in the evening and dips during the day. It reads `ctx.telemetry.tempsC`, which comes from decoded ring tags 70 (`temp_event`) and 105 (`temp_period`), and converts readings from Celsius to Fahrenheit through `Units.cToF`.

Samples outside physiological skin temperature bounds (20.0 to 43.0 °C, or 68.0 to 109.4 °F) or with nonpositive timestamps are discarded. Valid readings are mapped into local clock hours using the device timezone (injected as `ZoneId` in tests). When multiple days contribute to a clock hour, the engine computes a median per day and hour first so a burst of dense packets on one day cannot outweigh other days. It then computes hourly medians, quartiles, warmest peak hour, coolest trough hour, diurnal span in °F, and the night minus day difference comparing evening and night hours (20:00 to 05:59) against daytime hours (09:00 to 17:59) to capture distal vasodilation before sleep onset.

Gate: 4 populated clock hours of skin temperature, allowing day one illumination once four distinct hours are recorded.

Citation: Kräuchi 2007.

## Circadian

### Activity Cosinor Fit

This card answers when your fitted 24 hour movement wave peaks and how well a single cosine curve describes your day. It reads complete 24 hour days from `summary.activityProfile` through `computeCircadianBiomarkers` and renders the inherited `CosinorClockChart`.

The engine averages valid days into 24 hourly MET values and fits the single component least squares cosinor model `y(t) = MESOR + A * cos(2*pi*(t - acrophase) / 24)`. From this fit it extracts the midline level (MESOR), wave amplitude, peak clock time (acrophase), opposite trough clock time (bathyphase), and variance explained (`R²`).

Gate: 2 complete 24 hour activity days with valid observations in all 24 clock hours.

Citation: Refinetti 2007.

### Heart Rate Cosinor

This card answers when your circadian heart rate peak and overnight trough occur. It reads multi day hourly medians from `hourlyHrRaw` and compares cardiac peak timing against activity acrophase from `summary.activityProfile` when available.

When all 24 clock hours have valid heart rate medians, the engine delegates directly to `fitCosinor24h`. When 18 to 23 clock hours are present (for example when the ring sat on a charger during one or two hours) and all four 6 hour clock blocks (`00:00 to 05:59`, `06:00 to 11:59`, `12:00 to 17:59`, `18:00 to 23:59`) contain at least one observed hour, the engine solves the exact 3 by 3 ordinary least squares normal equations for `[1, cos(wt), sin(wt)]`. It reports cardiac acrophase, overnight nadir `(acrophase + 12) mod 24`, MESOR, peak to trough swing, and the signed circular lag in minutes relative to activity acrophase.

Gate: 18 populated clock hours of heart rate covering all four 6 hour clock blocks.

Citation: Refinetti 2007, Bowman 2021.

### Biphasic 12h Rhythm

This card answers whether your daytime movement follows a single peak or splits around a midday dip. It reads complete 24 hour days from `summary.activityProfile` and averages them into 24 hourly MET means.

Because `{1, cos(wt), sin(wt), cos(2wt), sin(2wt)}` forms an orthogonal basis on 24 evenly spaced hours, the engine projects the hourly curve exactly onto the 24 hour fundamental and 12 hour ultradian harmonic. It computes both amplitudes (`A24` and `A12`), the ratio `A12 / A24`, individual and combined `R²` values, and evaluates the combined curve at 15 minute resolution across 96 points. The detector scans the window from 11:00 to 17:00 for a local minimum flanked by higher morning (06:00 to dip) and afternoon or evening (dip to 22:00) peaks, classifying the profile as biphasic, mild dip, or single peak.

Gate: 3 complete 24 hour activity days.

Citation: Cornelissen 2014, Monk 2005.

### Circadian Phase Map

This card answers how your sleep midpoint, quiet rest trough, and daytime activity peak align on a 24 hour dial. It reads primary sleeps of 3 or more hours from `summary.nights`, cosinor acrophase and `L5` rest center from `summary.activityProfile`, and an optional cardiac nadir overlay from `hourlyHrRaw`.

Median sleep onset, offset, and midpoint are computed on a noon shifted clock so overnight sleep stays contiguous across midnight. The engine measures the forward phase angle in hours from sleep midpoint to daytime activity acrophase, classifying angles between 9.5 and 14.0 hours as aligned, shorter angles as early peak, and longer angles as late peak. It also calculates the signed circular offset in minutes between nocturnal `L5` stillness and sleep midpoint, plus the cardiac nadir offset when the heart rate cosinor card is ready.

Gate: 3 nights with sleep timing and 3 complete 24 hour activity days.

Citation: Roenneberg 2012, Refinetti 2007.

## Stability

### Active vs Rest Amplitude

This card answers how sharply your most active 10 hours stand out from your quietest 5 hours. It reads `summary.activityProfile` and normalizes each complete day into 96 fifteen minute MET bins, averaging across days into one 24 hour template.

Using circular prefix sums over a doubled 192 bin array so windows wrap smoothly across midnight, the engine scans every 15 minute start index to find the contiguous 40 bin (10 hour) window with the highest mean activity (`M10`) and the contiguous 20 bin (5 hour) window with the lowest mean activity (`L5`). It computes onset times, midpoints, and Relative Amplitude `RA = (M10 - L5) / (M10 + L5)` bounded on `[0, 1]`. Values at or above 0.75 are labeled strong, 0.50 to 0.74 moderate, and below 0.50 blunted. All zero profiles return null and stay gated rather than dividing by zero.

Gate: 3 complete 24 hour activity days with nonzero movement.

Citation: Van Someren 1999, Witting 1990.

### Stability & Fragmentation

This card answers how consistent your 24 hour rhythm stays from day to day and how fragmented rest and activity transitions are within each day. It reads complete 24 hour days from `summary.activityProfile` through `computeCircadianBiomarkers`.

Interdaily Stability (`IS`, 0 to 1) divides the variance of the 24 hourly cross day means by total hourly variance, measuring how tightly behavior locks to the 24 hour cycle. Intradaily Variability (`IV`, 0 to 2 or higher) divides the mean squared hour to hour difference across consecutive hours (respecting calendar contiguity across midnight) by population variance, quantifying rest and activity fragmentation. Alongside normative gauge tracks for `IS` and `IV`, the card breaks average hourly absolute MET transitions into four 6 hour blocks (Night, Morning, Afternoon, Evening) to show where switching concentrates.

Gate: 3 complete 24 hour activity days with nonzero variance, matching the minimum requirement for `IS`.

Citation: Van Someren 1999.

### Daily Peak Drift

This card answers whether your daily movement peak stays locked to one clock hour or drifts across days. It reads complete 24 hour days from `summary.activityProfile`.

For each valid day with nonzero amplitude, the engine runs `fitCosinor24h` to obtain that day's continuous acrophase clock hour. Across days it applies circular statistics on the 24 hour unit circle to compute the circular mean peak time, mean resultant vector length `R` in `[0, 1]`, and Batschelet circular standard deviation `s = (24 / 2*pi) * sqrt(-2 * ln(R))` in hours. It also computes the median absolute circular shift in minutes between consecutive days and, once 7 or more days exist, the circular mean drift of recent days minus earlier days. Circular SD at or below 1.0 hour is labeled locked, 1.0 to 2.0 hours steady, and above 2.0 hours drifting.

Gate: 4 complete 24 hour activity days with defined circular mean.

Citation: Batschelet 1981, Refinetti 2007.

## Calendar

### Chronotype Estimate

This card answers where your natural sleep clock sits from early lark to late owl. It reads primary sleeps of 3 or more hours from `summary.nights`, keeping the longest sleep episode per wake calendar date so daytime naps are excluded.

Primary nights waking Monday through Friday form the workday set with median midpoint `MSW` and median duration `SDw`. Primary nights waking Saturday or Sunday form the free day set with median midpoint `MSF` and median duration `SDf`. Weekly weighted sleep duration is `SDweek = (5 * SDw + 2 * SDf) / 7`. When free day duration exceeds workday duration (`SDf > SDw`), the engine subtracts half the weekend catch up sleep `(SDf - SDweek) / 2` from `MSF` to obtain sleep debt corrected `MSFsc`; otherwise `MSFsc` equals `MSF`. Noon shifted cutpoints classify `MSFsc` into Early (before 03:00), Moderately early (03:00 to 03:59), Intermediate (04:00 to 04:59), Moderately late (05:00 to 05:59), and Late (06:00 or later), ensuring pre midnight midpoints classify as Early.

Gate: 3 weekday primary nights and 2 weekend primary nights.

Citation: Roenneberg 2012.

### Social Jetlag

This card answers how much your sleep midpoint shifts between workdays and weekends. It inherits the social jetlag fields (`weekdayMidpointHour`, `weekendMidpointHour`, `socialJetlagMin`, `weekdayCount`, `weekendCount`) from `computeSleepChronobiology` while intentionally excluding the Sleep Regularity Index, which belongs to the Sleep domain.

The card presents absolute social jetlag `|MSF - MSW|` in minutes, the signed shortest circular shift direction (positive when weekends run later than workdays), and Jankowski's sleep corrected social jetlag `SJLsc`. When weekend sleep is longer than workday sleep, `SJLsc` uses the sleep onset shift `|SOf - SOw|` to strip out catch up oversleeping; when weekend sleep is shorter, it uses sleep offset shift `|SEf - SEw|`. Magnitudes under 60 minutes are labeled aligned, 60 to 119 minutes moderate shift, and 120 minutes or more large shift.

Gate: 2 weekday primary nights and 1 weekend primary night.

Citation: Wittmann 2006, Jankowski 2017.

### Weekly Rhythm

This card answers how your steps, distance in miles, time in bed, and nightly HRV vary from Monday through Sunday. It reads `summary.activityDaily` and `summary.nights` through the shared `buildDayOfWeekRhythm` engine and renders the inherited `DayOfWeekBarsChart` behind a four option metric selector (Steps, Miles, Sleep, HRV).

Each day of the week is averaged strictly over observed days for that weekday without filling missing days as zero. Distance is converted from meters to statute miles through `Units.mToMiles`. The selector defaults automatically to the first metric that satisfies the gate so the card opens onto populated bars even if activity arrives before sleep nights.

Gate: 4 distinct days of the week populated on at least one of the four selectable metrics.

Citation: Descriptive 7 day calendar aggregation.

### Weekday vs Weekend

This card answers how your workdays (Monday through Friday) compare side by side against your weekends (Saturday and Sunday) across sleep midpoint, time in bed, daily steps, and nightly HRV. It reads `summary.nights` and `summary.activityDaily` using `buildDayOfWeekRhythm` and primary sleep episodes.

Each metric row is shown only when both weekday and weekend observations meet the minimum counts, avoiding fabricated zeros for missing streams. Sleep midpoint uses noon shifted medians and shortest circular difference in minutes; time in bed, steps, and HRV compare observed group means with signed shifts and centered diverging bars.

Gate: 2 weekday dates and 1 weekend date with at least one paired metric row.

Citation: Descriptive calendar contrast.
