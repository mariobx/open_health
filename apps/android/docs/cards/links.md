# Links Domain Cards

The Links domain covers relationships between two or more distinct metrics across sleep, cardiac physiology, skin temperature, and physical activity. Single metric trends, baselines, and distributions live in their respective domains. Every daily and nightly card aligns observations by calendar wake date (`Summary.wakeYmd`), so morning sleep on date D represents the primary sleep ending on morning D, waking day D represents movement during date D, and tonight's sleep following daytime D is the primary sleep ending on morning D+1. Temperature readouts and slopes display in US Imperial units (°F and delta °F) while internal calculations remain in SI.

## Overview

### Strongest Links

Question: Which pairs of your metrics move together most reliably?

Source: `summary.nights` (`wakeYmd`, `hrv_ms`, `rhr`, `in_bed_h`, `skin_temp`, `efficiency`, `start`) and `summary.activity_daily` (`steps`, `active_kcal`).

Method: Evaluates 12 curated cross metric pairs spanning activity to tonight's recovery and sleep, same night sleep and thermal coupling, bedtime timing, and morning sleep to daytime steps. Each qualifying pair computes Spearman rank correlation rho, Pearson r, a Fisher-z 95% confidence interval, and an exact two sided Student-t p-value on `df = n - 2`. Raw p-values across all tested pairs are adjusted together using the Benjamini-Hochberg step up false discovery rate procedure to control spurious findings from multiple testing. Pairs are ranked with FDR verified links (`q < 0.10`) first, followed by descending magnitude of rho, paired with plain language direction notes and an explicit reminder that association does not prove causation.

Gate: At least 5 paired observations on at least one candidate pair (`CardState.gate("paired days or nights", maxPairN, 5)`).

Citation: Benjamini & Hochberg 1995.

### Correlation Matrix

Question: How do all eight daily sleep, cardiac, thermal, and movement metrics correlate?

Source: `summary.nights` (`hrv_ms`, `rhr`, `in_bed_h`, `efficiency`, `skin_temp` converted to °F deviation from personal median, noon shifted `start`) and `summary.activity_daily` (`steps`, `active_kcal`), aligned by `wakeYmd`.

Method: Builds a symmetric 8 by 8 Spearman rank correlation matrix on wake date D so morning sleep metrics pair with that waking day's activity metrics consistently across every row and column. Each off diagonal cell independently checks for at least 5 paired finite days, so unavailable streams (such as sleep efficiency in the lite build without on device staging) stay blank without blocking the remaining pairs.

Gate: At least 5 paired days on at least one off diagonal metric pair (`CardState.gate("paired days across two metrics", maxOffDiagonalN, 5)`).

Citation: Spearman 1904.

## Drivers

### Activity and Recovery

Question: Does moving more during the day raise or suppress tonight's autonomic recovery?

Source: `summary.activity_daily` (day D `steps` and `active_kcal`) paired with `summary.nights` waking on morning D+1 (`hrv_ms`, `rhr`).

Method: Aligns daytime movement on date D with the primary sleep starting that evening (wake date D+1), handling both pre midnight and post midnight bedtimes through `Summary.wakeYmd`. Fits ordinary least squares regression to report milliseconds of HRV change per +1,000 steps (falling back to +100 active cal if steps are absent), accompanied by Pearson r with a Fisher-z 95% confidence interval, Spearman rho, and the companion resting HR slope.

Gate: At least 5 active days paired with tonight's HRV (`CardState.gate("active days paired with tonight HRV", n, 5)`).

Citation: Fisher 1921; Plews 2013.

### Activity and Sleep

Question: Does higher daytime movement lead to longer or more efficient sleep that night?

Source: `summary.activity_daily` (day D `active_kcal` and `steps`), `summary.activity_profile` (daily active MET minutes above rest), and `summary.nights` waking on morning D+1 (`in_bed_h`, optional `efficiency`).

Method: Pairs daytime energy expenditure on date D with the primary sleep ending on morning D+1. Uses active calories as the primary predictor (falling back to steps or MET minutes when daily summaries are unavailable) and fits an ordinary least squares slope in minutes of sleep per +100 active cal, alongside Pearson r with a Fisher-z 95% confidence interval, Spearman rho, and an optional correlation with sleep efficiency when staged nights exist.

Gate: At least 5 active days paired with tonight's sleep duration (`CardState.gate("active days paired with tonight sleep", n, 5)`).

Citation: Kline 2014; Fisher 1921.

### Bedtime and Recovery

Question: Does going to bed later lower that night's HRV or cut sleep shorter?

Source: `summary.nights` (`start`, `hrv_ms`, `in_bed_h`, `rhr`) on the same primary night.

Method: Unwraps sleep onset times relative to noon (`hour < 12.0` shifts by `+24.0` hours) so nights starting before and after midnight remain continuous on a single axis (for example 23:30 becomes 23.5 and 00:30 becomes 24.5). Regresses nightly HRV (ms per +1 hour later bedtime), in bed duration (minutes per +1 hour later bedtime), and resting HR (bpm per +1 hour later bedtime) on unwrapped bedtime using ordinary least squares, Spearman rho, and a Fisher-z 95% confidence interval.

Gate: At least 5 primary nights with valid bedtime and HRV (`CardState.gate("nights with bedtime and HRV", n, 5)`).

Citation: Werner 2015; Fisher 1921.

### Sleep and Next Activity

Question: Does sleeping longer lead to more steps and active calories the next day?

Source: `summary.nights` waking on morning D (`in_bed_h`) paired with `summary.activity_daily` on date D (`steps`, `active_kcal`).

Method: Tests the reverse temporal direction from daytime activity to sleep by pairing the primary sleep ending on morning D (longest sleep wins over daytime naps) with steps and active calories logged during waking day D. Fits ordinary least squares slopes in steps per extra hour of sleep and active calories per extra hour of sleep, paired with Pearson r, a Fisher-z 95% confidence interval, and Spearman rho.

Gate: At least 5 mornings with sleep duration paired with daytime steps (`CardState.gate("mornings paired with daytime steps", n, 5)`).

Citation: Baron 2013; Lambiase 2013.

### Thermal Cardiac Coupling

Question: How much do resting heart rate and HRV shift per degree of skin temperature change?

Source: `summary.nights` (`skin_temp` converted to °F and centered on personal median, `rhr`, `hrv_ms`) on the same primary night.

Method: Filters physiological skin temperatures between 20°C and 43°C, converts readings to °F via `Units.cToF`, and computes nightly deviation from personal median in delta °F. Fits ordinary least squares slopes for resting HR (`bpm per +1°F`, plus the equivalent `bpm per +1°C`) and HRV (`ms per +1°F`). Estimates the van 't Hoff `Q10` temperature coefficient from the log linear slope of `ln(rhr)` on temperature in °C when temperature spread reaches at least 0.05°C, and displays Karjalainen's reference fever slope (+4.7 bpm per +1°F, or +8.5 bpm per +1°C) on the scatter chart.

Gate: At least 5 primary nights with valid skin temperature and resting HR (`CardState.gate("nights with skin temp and RHR", n, 5)`).

Citation: Karjalainen 1986.

## Experiments

### Active vs Quiet Days

Question: How does tonight's recovery differ after your higher step days versus quieter days?

Source: `summary.activity_daily` (day D `steps`) paired with `summary.nights` waking on morning D+1 (`hrv_ms`, `rhr`).

Method: Splits paired days at your personal median step count using a tie safe split that never places identical step counts into opposite arms. Compares High steps minus Low steps on tonight's HRV and resting HR by computing raw mean difference, small sample bias corrected Hedges' g, and deterministic 1,000 resample percentile bootstrap 95% confidence intervals.

Gate: At least 6 paired days with at least 3 days in each split arm and nonzero step variation.

Citation: Hedges 1981; Efron 1993.

### Early vs Late Bedtime

Question: Do earlier bedtimes produce better HRV, resting HR, and sleep length than later nights?

Source: `summary.nights` (noon shifted `start`, `hrv_ms`, `rhr`, `in_bed_h`) on the same primary night.

Method: Splits primary nights at your personal median unwrapped bedtime using a tie safe split and compares Early bed minus Late bed across nightly HRV, resting HR, and in bed duration. Reports group means, raw differences, bias corrected Hedges' g, and deterministic 1,000 resample percentile bootstrap 95% confidence intervals.

Gate: At least 6 primary nights with bedtime and HRV, with at least 3 nights in each arm and varied bedtimes.

Citation: Hedges 1981; Efron 1993.

### Short vs Full Sleep

Question: How do nights under 7 hours compare with 7+ hour nights on next day steps and vitals?

Source: `summary.nights` (`in_bed_h`, `hrv_ms`, `rhr`) paired with `summary.activity_daily` on wake date D (`steps`, `active_kcal`).

Method: Splits mornings at the clinical 7.0 hour adult sleep threshold (`Full >= 7.0 h` versus `Short < 7.0 h`) recommended by the AASM and Sleep Research Society consensus statement. Evaluates Full minus Short differences across same day steps, active calories, morning HRV, and morning resting HR with bias corrected Hedges' g and deterministic 1,000 resample bootstrap 95% confidence intervals. When one arm has fewer than 3 nights, the gate states which arm needs more nights.

Gate: At least 3 Short (<7h) nights and at least 3 Full (>=7h) nights with a paired outcome.

Citation: Watson 2015; Hedges 1981; Efron 1993.

## Dynamics

### Live HR and Motion

Question: How sharply does your heart rate respond to movement in real time today?

Source: Raw ring events tag 128 (`green_ibi_quality_event`) and tag 96 (`ibi_and_amplitude_event`) paired with tag 80 (`activity_information` `met` array) or tag 71 (`motion_event` `motion_seconds` / `low_intensity`), with fallback to `hourlyHrRaw` paired with `summary.activity_profile`.

Method: Groups raw heart rate readings (using `hr_bpm` or `60000 / ibi_ms` within 25 to 240 bpm) and concurrent activity samples into matching 5 minute buckets via `RingClock` timestamps, allowing the card to work on Day 1 before any full night exists. Each tag 80 `met` entry steps forward by 60 seconds from its packet timestamp. Fits an ordinary least squares cardiac responsiveness slope (`bpm per +1 MET`, or `bpm per +10s motion` on tag 71 fallback), resting baseline intercept, Pearson r with Fisher-z 95% CI, and Spearman rho.

Gate: At least 5 paired 5 minute windows (or 5 paired hourly buckets in fallback mode).

Citation: Brage 2004; Fisher 1921.

### Live HR and Temp

Question: How does your live heart rate track finger skin temperature changes?

Source: Raw ring events tag 128/96 (`hr_bpm`, `ibi_ms`) paired with tag 70 (`temp_event` warmest valid thermistor in `temps_c`) and tag 105 (`temp_period` `temps_c`), converted to °F, with fallback to the latest primary `NightRow.series` aligned `hr` and `temp` lanes.

Method: Aggregates median heart rate and median finger skin temperature in °F within concurrent 5 minute buckets so the card operates on Day 1 from live ring telemetry. Fits an ordinary least squares slope (`bpm per +1°F`), Pearson r with Fisher-z 95% confidence interval, and Spearman rho. Cooler fingertip skin alongside faster heart rate tracks acute sympathetic vasoconstriction, while warmer skin alongside lower heart rate tracks peripheral vasodilation.

Gate: At least 5 paired 5 minute windows (or 5 aligned overnight series points in fallback mode).

Citation: Kistler 1998; Fisher 1921.

### Lag Explorer

Question: Do cross metric effects show up the same evening or carry over to the next day?

Source: `summary.activity_daily` (`steps`, `active_kcal`) and `summary.nights` (`hrv_ms`, `rhr`, `in_bed_h`) across wake dates D, D+1, and D+2.

Method: Compares immediate Lag 0 Spearman rank correlation rho against next day carry over Lag 1 Spearman rho across four directional pairs: steps to HRV (D to D+1 versus D to D+2), steps to RHR (D to D+1 versus D to D+2), active calories to sleep duration (D to D+1 versus D to D+2), and morning sleep duration to steps (morning D to day D versus morning D to day D+1). Labels a pair as same day or next day dominant when one lag exceeds the other in absolute rho by at least 0.08.

Gate: At least 5 paired observations at both Lag 0 and Lag 1 on at least one of the four pairs.

Citation: Box 1970; Kline 2014.
