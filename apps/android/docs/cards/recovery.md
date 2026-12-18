# Recovery Domain Cards

The Recovery domain supports day over day readiness decisions using baseline relative nightly HRV and resting heart rate, smallest worthwhile change bands, external workload models, and strain versus recovery balance. Every card reads only the local Rust `Summary` model, stays strictly causal when computing personal baselines, and gates behind an honest minimum sample count so newly paired rings show clear progress rather than empty or noisy charts. All flags are framed as readings outside your usual range and are not medical advice.

## Readiness

### Open Readiness

Question: What does an open weighted formula suggest for today's training intensity?

Source: `summary.nights` (`hrv_ms`, `rhr`, `in_bed_h`), `summary.sleep_debt` (`need_h`), and `summary.activity_daily` (`steps`, `active_kcal`).

Method: This card presents an open transparent readiness estimate on a 0 to 100 scale and is explicitly not Oura's proprietary Readiness score. It computes four weighted subscores on the latest paired night: nightly `ln(RMSSD)` z-score against your causal prior 60 day median and MAD scale (`35%` weight, floor `0.08` ln units), inverted resting heart rate z-score against your causal prior 60 day median and MAD scale (`30%` weight, floor `1.5` bpm), asymmetric sleep balance comparing `in_bed_h` against your valid `sleep_debt.need_h` or prior 14 night median (`20%` weight), and EWMA workload ratio (`15%` weight). When sleep duration or 7 day activity load is not yet available, weights renormalize cleanly across active inputs and the exact effective weight is printed beside each factor bar. The final score maps to four suggested day types: Push (`>= 80`), Normal (`60` to `79`), Easy (`40` to `59`), and Rest (`< 40`).

Gate: 8 primary nights with paired HRV and resting heart rate (7 causal prior nights plus the latest night).

Citation: Kiviniemi et al. (2007); Plews et al. (2013).

### Overnight HR Drop

Question: How early in the night did resting heart rate settle to its lowest point?

Source: `summary.nights[].series.hr` (nocturnal heart rate curve) and `summary.nights[].in_bed_h`.

Method: Each qualifying night must contain at least 6 valid heart rate samples between 25 and 220 bpm. The engine applies a 3 point centered moving average to remove single beat noise, finds the lowest heart rate nadir, and expresses its position as a percentage of the night and in hours after sleep start. It also measures the initial drop from first quarter median HR to the nadir and classifies the curve shape: Early nadir (`< 25%`), Hammock (`25%` to `65%`), Downward slope (`> 65%`), or Elevated / flat (initial drop under `2.0` bpm with nadir after `55%`). Tonight's nadir timing is compared against your causal prior 14 night median.

Gate: 3 primary nights containing a nocturnal heart rate curve with at least 6 valid samples.

Citation: Myllymaki et al. (2011); Trinder et al. (2001).

## Autonomic

### HRV SWC Corridor

Question: Is my 7 day rolling HRV trend inside my personal normal band?

Source: `summary.nights[].hrv_ms` (primary sleep RMSSD in ms).

Method: Inherited from `computeLnRmssdCorridor` and `LnRmssdCorridorChart`. Each night's RMSSD is log transformed with `ln(RMSSD)` to normalize skew. The card plots daily `ln(RMSSD)` dots and the 7 day rolling mean (requiring at least 4 nights in the 7 day window) against a strictly causal prior 28 day Smallest Worthwhile Change band defined as `mean +/- 0.5 * SD` (requiring at least 7 prior nights). The latest rolling mean is classified as above SWC, within SWC, or below SWC.

Gate: 8 recent nights with HRV so at least 7 prior nights establish the causal 28 day SWC band.

Citation: Plews et al. (2013); Buchheit (2014).

### HRV Stability

Question: Is my autonomic response adapting smoothly or swinging day to day?

Source: `summary.nights[].hrv_ms` (primary sleep RMSSD in ms).

Method: Computes the 7 day rolling coefficient of variation of `ln(RMSSD)` (`CV% = 100 * SD / mean`, requiring at least 4 nights in each 7 day calendar window) and tracks its 21 day history against your causal prior 28 day median `CV%`. The engine pairs `CV%` with the 7 day shift in rolling `ln(RMSSD)` mean (`rising`, `stable`, or `falling`). Low `CV%` (`<= 4.0%`) with a stable or rising mean signals smooth adaptation (`Adapting well`), elevated `CV%` above personal bounds signals `Unabsorbed stress`, and either compressed flatlining `CV%` (`< 1.8%`) or elevated `CV%` paired with a falling mean (`< -0.05` ln units) triggers `Overload watch`.

Gate: 7 primary nights with valid HRV.

Citation: Plews et al. (2012); Flatt and Esco (2016).

### Resting HR Shift

Question: Is tonight's resting heart rate elevated outside my usual range?

Source: `summary.nights[].rhr` (nightly lowest heart rate in bpm).

Method: Evaluates each primary night causally against your prior 14 day median (minimum 5 prior nights) and prior 60 day median (minimum 7 prior nights). Dispersion is computed as `1.4826 * MAD` of the prior 60 day window, falling back to sample SD if MAD collapses on integer rounded readings, with a `1.5` bpm floor to prevent divide by zero blowups. Tonight's deviation (`delta60 = rhr - median60`) and MAD scaled z-score classify status into Rested (`z <= -0.5`), Normal (`-0.5 < z < 1.0`), Elevated (`1.0 <= z < 2.0`), or High strain (`z >= 2.0`).

Gate: 8 recent nights with valid resting heart rate (7 prior nights inside 60 days plus the latest night).

Citation: Buchheit (2014).

### Autonomic Balance

Question: Where does tonight sit across resting heart rate and HRV together?

Source: `summary.nights[]` paired `rhr` (bpm) and `hrv_ms` (ms) on primary sleeps.

Method: Inherited from `buildPhysiologyAndCorrelations` and `AutonomicQuadrantChart`, extended with Recovery quadrant classification. Paired nights are plotted with RHR on the horizontal axis and HRV on the vertical axis, divided by personal medians into four quadrants: Primed (lower RHR, higher HRV), Active recovery (higher RHR, higher HRV), Low HR / low HRV (which warrants checking fatigue versus vagal saturation), and Strained (higher RHR, lower HRV). The summary row reports latest values, personal medians, and the share of the last 14 nights spent Primed or Strained.

Gate: 5 primary nights with both HRV and resting heart rate.

Citation: Kiviniemi et al. (2007).

## Load

### Workload Ratio

Question: Is my 7 day acute workload ramping safely versus my 28 day chronic base?

Source: `summary.activity_daily` (`steps` and `active_kcal`).

Method: Inherited from `computeAcwr` and `AcwrGaugeBar`. Computes the exponentially weighted moving average Acute:Chronic Workload Ratio with decay constants `lambda_acute = 2 / (7 + 1) = 0.25` and `lambda_chronic = 2 / (28 + 1) = 0.06897`. Ratios classify into underload (`< 0.8`), sweet spot (`0.8` to `1.3`), caution (`1.3` to `1.5`), and spike (`> 1.5`), alongside the companion active calorie ACWR readout.

Gate: 7 active days with step counts.

Citation: Gabbett (2016); Williams et al. (2017).

### Training Monotony

Question: Am I varying hard and easy days enough to avoid staleness?

Source: `summary.activity_daily` (`active_kcal` displayed as US Imperial `cal`, fallback `steps`) or `summary.activity_profile` (daily `MET-min` above rest).

Method: Uses one consistent external load source across the user's history, preferring active calories, then daily `MET-min`, then steps. Over the latest 7 day window (requiring at least 5 observed days in the calendar week and 7 observed days total), it computes Foster Training Monotony as `mean daily load / sample SD of daily load` and Weekly Strain as `weekly load sum * Monotony`. Constant non zero daily load (`SD <= 1e-6`) caps monotony cleanly at `10.0` rather than dividing by zero. Monotony classifies into Well varied (`< 1.5`), Moderate (`1.5` to `2.0`), and High monotony (`> 2.0`), reflecting Foster's threshold for elevated staleness and overreaching risk.

Gate: 7 days with daily activity load.

Citation: Foster (1998).

### Fitness & Form

Question: Does my long term conditioning outweigh short term training fatigue?

Source: `summary.activity_daily` (`active_kcal` or `steps`) or `summary.activity_profile` (`MET-min`).

Method: Implements the Banister impulse response and Coggan Performance Management model on a deterministic daily Training Load Index (TLI) scaled so a typical active day sits near 50 units (`active_kcal / 10`, fallback `MET-min / 6` or `steps / 200`). Iterating calendar days across up to 120 days (with unlogged rest days decaying naturally at load 0 and day 0 seeded to the initial observed load so constant training gives exact zero form), the engine updates 42 day Fitness (`CTL`), 7 day Fatigue (`ATL`), daily Form (`TSB = prior CTL - prior ATL`), and 7 day CTL ramp rate (`CTL_today - CTL_7d_ago`). Form zones map to Fresh (`> +15`), Race ready (`+5` to `+15`), Neutral (`-10` to `+5`), Productive load (`-25` to `-10`), and Heavy fatigue (`< -25`), with a ramp warning when 7 day CTL rises faster than `+7.0` per week.

Gate: 14 days with daily activity load.

Citation: Banister et al. (1975); Allen and Coggan (2006).

## Balance

### Strain vs Recovery

Question: Is my nervous system absorbing the last 3 days of physical load?

Source: `summary.activity_daily` or `summary.activity_profile` paired with next morning `summary.nights` (`hrv_ms` and `rhr`).

Method: Pairs each morning's autonomic recovery (wake date `W`) with the prior calendar day's external load (`W - 1`). For every paired day with at least 7 prior paired days inside 28 days, the engine computes a causal external load z-score (`loadZ`) and a causal internal autonomic z-score (`recoveryZ = (z(lnRMSSD) - z(RHR)) / 2`), each bounded to `[-3, +3]`. Averaging the last 3 evaluated days compares external strain against internal recovery: Absorbing well (`strain >= +0.5` and `recovery >= -0.3`), Unabsorbed load (`strain >= +0.5` and `recovery < -0.3`), Supercompensated (`strain < +0.5` and `recovery >= +0.5`), non training strain (`strain < -0.5` and `recovery < -0.5`), or Balanced.

Gate: 10 paired days of prior day activity and next morning HRV and RHR (7 causal baseline days plus 3 evaluated days).

Citation: Bourdon et al. (2017); Meeusen et al. (2013).

### Recovery Streaks

Question: How many nights in a row have my recovery vitals stayed on baseline?

Source: `summary.nights[]` paired `hrv_ms` and `rhr`.

Method: Evaluates every night causally against its prior 28 night window (requiring at least 7 prior nights). A night counts as recovered when `ln(RMSSD)` stays at or above the Plews lower SWC threshold (`mean - 0.5 * SD`) and resting heart rate stays at or below `median + max(2.0 bpm, 1 MAD scaled SD)`. The card tracks current consecutive recovered nights (or consecutive strained nights when the streak is zero), longest historical streak, and the 14 night recovery rate across a 21 night tile strip.

Gate: 10 primary nights with paired HRV and resting heart rate (7 baseline nights plus at least 3 evaluated nights).

Citation: Plews et al. (2013).

### Rebound Speed

Question: How quickly does my HRV bounce back after a high load day?

Source: `summary.activity_daily` or `summary.activity_profile` paired with follow up `summary.nights[].hrv_ms`.

Method: Flags high load days where daily external load reaches at least `1.25x` your causal prior 14 day median (minimum 7 prior load days), collapsing consecutive hard days to the final day of each hard block. For each episode with at least 5 preload HRV nights in the prior 14 days, the engine measures follow up HRV on `D+1`, `D+2`, and `D+3` as a percentage of the preload median HRV and counts the first day returning to at least `95%` of baseline (skipping episodes still in progress without `D+3` follow up so yesterday's workout is never misclassified as slow). Median days to baseline maps to Fast (`<= 1d`), Typical (`<= 2d`), Slow (`<= 3d`), or Delayed (`> 3d`), displayed alongside the latest 3 night `ln(RMSSD)` slope.

Gate: 2 completed high load episodes with follow up HRV nights.

Citation: Stanley et al. (2013).
