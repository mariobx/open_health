# Heart Domain Cards

The Heart screen (`md.thomas.openoura.cards.heart.HeartScreen`) covers cardiac physiology across four sections: Rate, HRV, Night, and Fitness. All 14 cards use the shared `DomainCard` frame and gate output with `CardState.gate(...)` so empty or sparse recordings never draw misleading plots. Nine cards work immediately on Day 1 from raw tag 128 (`green_ibi_quality_event`) telemetry and hourly HR bins, plus VO2max when profile demographics exist; the remaining four night and vascular cards activate automatically once sleeping nights and cardiovascular age segments accumulate.

Items excluded by charter live in other domains. Baseline relative HRV and RHR readiness shifts belong to Recovery. Multi day 24h and weekday heart rate profiles belong to Rhythm. Correlations between heart rate and temperature, sleep, or activity belong to Links. Beat signal quality and artifact rates as sensor diagnostics belong to Ring & Data. MET intensity zones belong to Activity, so Heart zones are strictly heart rate based.

| Card | Section | Gate | Citation |
| :--- | :--- | :--- | :--- |
| Live Heart Rate | Rate | 1 HR reading | None (direct telemetry) |
| Hourly Heart Rate | Rate | 1 hourly HR bin | None (inherited) |
| Daytime HR Spread | Rate | 20 HR samples | None (empirical) |
| Heart Rate Zones | Rate | 20 HR samples | Tanaka 2001, Karvonen 1957 |
| IBI Spread & HTI | HRV | 30 valid IBIs | Task Force 1996 |
| Poincare & Stress | HRV | 20 valid IBI pairs | Task Force 1996, Baevsky 2009 |
| Autonomic Spectrum | HRV | 60 valid IBIs over 45 s | Lomb 1976, Task Force 1996 |
| Fractal DFA Alpha1 | HRV | 64 beats in 16+ beat bursts | Peng 1995, Gronwald 2020 |
| Vagal Braking (PRSA) | HRV | 40 contiguous beats, 5+ anchors each | Bauer 2006 |
| Resting Heart Rate | Night | 1 night with RHR | Ostchega 2011 |
| Nocturnal HR Dip | Night | 1 matched day and night pair | O'Brien 1988, Ben-Dov 2007 |
| Nocturnal HR Curve | Night | 1 night with 6+ HR points | Trinder 2001, Boudreau 2013 |
| VO2max Fitness | Fitness | 1 VO2max estimate | Kaminsky 2015 |
| Vascular Age | Fitness | 1 CVA or PWV result | Arterial Stiffness Collab 2010 |

## Rate Section

### Live Heart Rate

This card answers what your most recent pulse is and how many beats were logged today.

It reads `livePulse` (`latestBpm`, `latestHrUnix`, `beatsToday`), `hourlyHrRaw`, `summary.vitals.hr`, and raw tag 128 (`green_ibi_quality_event`) events resolved through `ringClock`.

The engine selects the newest finite reading between 30 and 240 bpm, counts beats falling on the current local calendar date using the injected clock and time zone, computes reading freshness in minutes, and plots up to 32 recent readings with subtle 60 and 100 bpm reference guides.

The gate opens at 1 valid heart rate reading. No published formula citation applies because this card reports direct ring telemetry.

### Hourly Heart Rate

This inherited card answers how your heart rate shifted hour by hour recently.

It reads `hourlyHrRaw` produced from quality gated tag 128 (`green_ibi_quality_event`) beats and firmware `hrv_event` 5 minute averages.

The card calls the shared `decodeHourlyHr` and `buildHourlyHrShowcase` engine and renders the shared `HourlyHrRangeChart` composable. Each local clock hour shows its full min to max whisker, its 5th to 95th percentile range box, and its median point across up to 24 recent hours, with overall min, median, max, and beat totals underneath.

The gate opens at 1 populated hourly HR bin. No external method citation applies because the card summarizes direct hourly telemetry.

### Daytime HR Spread

This card answers what heart rates you spend the most time at.

It reads quality gated `hr_bpm` arrays from tag 128 (`green_ibi_quality_event`, accepting entries where `quality == 1`), falling back to `telemetry.hrBpmSamples` and `hourlyHrRaw` bin medians when raw events are absent.

The engine filters finite readings in 30 to 240 bpm, bins them into 5 bpm histogram buckets across the observed span, and computes exact type 7 empirical quantiles (P10, P25, median, P75, P90) plus interquartile range. The chart shades the P25 to P75 interquartile region and marks the median with a vertical dashed rule.

The gate opens at 20 valid heart rate samples. No published method citation applies because this is an empirical distribution.

### Heart Rate Zones

This card answers how your heartbeats split across physiological heart rate zones.

It reads quality gated tag 128 `hr_bpm` samples (or `telemetry.hrBpmSamples`), `summary.profile.age`, and resting heart rate from `summary.vitals.rhr` or the median of `summary.nights.rhr`.

The engine estimates maximum heart rate with the Tanaka (2001) equation (`208 - 0.7 * age`, defaulting to age 30 when profile age is missing or invalid). Once a valid resting heart rate is available, boundaries use Karvonen (1957) Heart Rate Reserve (`RHR + pct * (HRmax - RHR)`). Before sleeping RHR arrives on Day 1, boundaries use direct percentages of Tanaka HRmax. Beats are grouped into Rest (below 50%) and Zones 1 through 5 (50 to 60%, 60 to 70%, 70 to 80%, 80 to 90%, and 90% or above).

The gate opens at 20 valid heart rate samples. Methods follow Tanaka et al. (2001) and Karvonen et al. (1957).

## HRV Section

### IBI Spread & HTI

This card answers how wide the time domain distribution of your beat to beat intervals is.

It reads raw `ibi_ms` values from tag 128 (`green_ibi_quality_event`, filtered to `quality == 1` when quality flags are present), falling back to `telemetry.ibiMs`.

The engine retains intervals between 300 and 2000 ms, reconstructs per beat timestamps within each packet, and splits contiguous runs across gaps larger than 5 seconds. Within contiguous runs, consecutive beat jumps above 20% are rejected as ectopic artifacts before computing RMSSD, SDSD, and pNN50. Across all valid NN intervals, it computes SDNN, CVNN, and the exact Task Force 1996 histogram at 7.8125 ms (1/128 s) bin width to derive the HRV Triangular Index (`N / Y`, total NN intervals divided by modal bin count) and least squares TINN triangle width.

The gate opens at 30 valid beat intervals. Formulas follow Task Force of the European Society of Cardiology and the North American Society of Pacing and Electrophysiology (1996).

### Poincare & Stress

This inherited card answers how consecutive beats cluster and what your Baevsky stress index is.

It reads `telemetry.ibiMs` extracted from raw ring IBI packets.

The card calls the shared `computeCardiologyHrv` engine and renders `PoincarePlotChart`. It plots adjacent normal pairs `IBI[n]` against `IBI[n+1]` after rejecting non physiological intervals and relative jumps above 30%, overlays the rotated SD1 and SD2 dispersion ellipse, and computes the Baevsky Stress Index over 50 ms bins (`AMo% / (2 * Mo_sec * MxDMn_sec)`).

The gate opens at 20 valid beat pairs. Methods follow Task Force (1996) and Baevsky (2009).

### Autonomic Spectrum

This card answers how your beat to beat variability splits between low frequency and high frequency autonomic bands.

It reads timestamped beat intervals from tag 128 (`green_ibi_quality_event`) or cumulative beat timestamps derived from `telemetry.ibiMs`.

The engine selects the most recent beat cluster (up to 600 beats, breaking on gaps over 15 minutes), removes isolated ectopic spikes exceeding 25% of local neighbor median, removes any linear baseline drift, and evaluates the Lomb-Scargle least squares periodogram directly on uneven beat timestamps from 0.04 to 0.40 Hz at 0.0025 Hz spacing without resampling. Trapezoidal integration over LF (0.04 to 0.15 Hz) and HF (0.15 to 0.40 Hz) produces band power in ms^2, LF/HF ratio, and normalized units (`LFnu` and `HFnu`).

The gate opens at 60 valid beats spanning at least 45 seconds. Methods follow Lomb (1976), Laguna et al. (1998), and Task Force (1996).

### Fractal DFA Alpha1

This card answers whether your short term heartbeat rhythm shows fractal correlation or random noise.

It reads contiguous ectopic clean beat runs of at least 16 beats extracted from tag 128 (`green_ibi_quality_event`) or `telemetry.ibiMs`.

The engine integrates mean centered NN intervals within each contiguous burst independently so session gaps are never bridged, linearly detrends forward and backward non overlapping boxes across box sizes `n = 4` through `16` beats, pools root mean square fluctuations `F(n)`, and fits the ordinary least squares slope of `ln(F(n))` against `ln(n)` to obtain `alpha1` and `R^2`. Values near 1.0 reflect fractal correlation, values near 0.75 align with the first ventilatory aerobic threshold, and values near 0.50 indicate uncorrelated noise.

The gate opens at 64 pooled beats across bursts of 16 or more beats. Methods follow Peng et al. (1995) and Gronwald et al. (2020).

### Vagal Braking (PRSA)

This card answers how strongly your heart slows down versus speeds up from beat to beat.

It reads contiguous beat sequences of 4 or more beats from tag 128 (`green_ibi_quality_event`) or `telemetry.ibiMs`.

The engine applies Phase-Rectified Signal Averaging (PRSA). Every beat where `RR[i] > RR[i-1]` is a deceleration anchor and every beat where `RR[i] < RR[i-1]` is an acceleration anchor, skipping any 4 beat stencil containing a relative jump above 20%. Averaging `(RR[i] + RR[i+1] - RR[i-1] - RR[i-2]) / 4` across deceleration anchors yields Deceleration Capacity (`DC`, positive ms, reflecting vagal braking) and across acceleration anchors yields Acceleration Capacity (`AC`, negative ms). The chart plots the averaged anchor centered waveform across offsets `-4` to `+4` beats.

The gate opens at 40 contiguous beats with at least 5 deceleration anchors and 5 acceleration anchors. Methods follow Bauer et al. (2006).

## Night Section

### Resting Heart Rate

This card answers what your nightly lowest heart rate is and how it compares with adult reference norms.

It reads primary sleep minimum heart rate (`summary.nights.rhr`, choosing the longest sleep per wake date) alongside `summary.profile.age` and `summary.profile.sex`.

The engine tracks up to 30 recent nights, computes personal median, range, 7 night mean (at 3 or more nights), and 30 day linear drift slope (at 7 or more nights). It interpolates your median resting heart rate against Ostchega et al. (2011) NHANES adult resting pulse percentile tables by age group (20 to 39, 40 to 59, 60 to 79, 80+) and sex, noting that overnight sleeping nadir is usually 5 to 8 bpm lower than seated daytime pulse.

The gate opens at 1 night with resting heart rate. Reference norms follow Ostchega et al. (2011).

### Nocturnal HR Dip

This card answers how much your heart rate drops during sleep compared to daytime.

It reads sleeping heart rate from `summary.nights` (mean of `series.hr`, falling back to `rhr`) and daytime waking heart rate from `hourlyHrRaw` bins between 08:00 and 21:59 local time (falling back to `telemetry.hrBpmSamples` for an aggregate estimate when dates do not overlap yet).

The engine matches each night to daytime hours on its wake date (or the preceding onset date if morning daytime hours have not accumulated yet) and calculates dipping percentage as `(daytime - sleeping) / daytime * 100`. Following cardiac dipping literature, drops of 10 to 20% are classified as typical dip, above 20% as deep dip, 0 to 10% as blunted dip, and negative values as reverse dip.

The gate opens at 1 matched day and night pair (at least 1 sleeping night and 2 daytime HR hours, or 20 raw HR samples in aggregate fallback). Thresholds follow O'Brien et al. (1988) and Ben-Dov et al. (2007).

### Nocturnal HR Curve

This card answers when during the night your heart rate reaches its lowest point.

It reads per night heart rate series (`summary.nights.series.hr`) and bedtime/wake clock labels (`start`, `end`, `inBedH`).

The engine resamples each qualifying night (at least 6 valid HR readings) onto a 20 point 0% to 100% sleep progress axis, locates the overnight nadir progress percentage and estimated wall clock time across midnight boundaries, and compares first half versus second half mean HR. Each night is classified as hammock (mid night nadir between 20% and 65% with at least a 2 bpm rise toward waking), downward slope (late nadir past 65%), early drop (nadir before 20%), or flat (total overnight range under 4 bpm). Once 3 or more nights exist, the chart adds a multi night median line and P25 to P75 interquartile envelope.

The gate opens at 1 night containing at least 6 valid HR points. Nocturnal curve interpretation follows Trinder et al. (2001) and Boudreau et al. (2013).

## Fitness Section

### VO2max Fitness

This inherited card answers where your estimated aerobic capacity sits for your age and sex.

It reads `summary.fitness.vo2max` (computed in the shared core via Jackson's non exercise equation) together with `summary.profile.age` and `summary.profile.sex`.

The engine performs piecewise linear interpolation of your VO2max across the FRIEND registry treadmill percentile tables (5th, 10th, 25th, 50th, 75th, 90th, and 95th percentiles) across age decades 20 to 29 through 70 to 79 for men and women (averaging male and female knots when sex is unspecified). It maps the percentile into standard fitness tiers (below average, fair, good, excellent, superior) and converts VO2max to peak MET capacity (`VO2max / 3.5`).

The gate opens at 1 valid VO2max estimate in 10 to 95 mL/kg/min. Reference norms follow Kaminsky, Arena, and Myers (2015).

### Vascular Age

This inherited card answers how your arterial stiffness compares with healthy norms for your age.

It reads `summary.cardio` (`vascularAge`, `chronologicalAge`, `pwvMs`, `segments`) and falls back to `summary.profile.age` when chronological age is absent on the cardio record.

The engine computes the vascular age gap (`vascularAge - chronologicalAge`) and plots pulse wave velocity (`pwvMs` in m/s) over the Reference Values for Arterial Stiffness Collaboration (2010) normal population median and 10th to 90th percentile age curve across decades from under 30 to 70+. When only vascular age is available without a PWV value, it renders a horizontal age comparison track instead.

The gate opens at 1 cardiovascular age or pulse wave velocity measurement. Reference curves follow Reference Values for Arterial Stiffness' Collaboration (2010).
