# Body Domain Cards

The Body screen covers non cardiac physiological signals and static body measurements from the user profile. Its 13 cards sit across five filter sections: Temperature, Breathing, Oxygen, Symptoms, and Build. Five cards work on Day 1 from raw ring thermistors and profile inputs, and the remaining cards unlock automatically as nights accumulate in `oura.db`. Every temperature, weight, height, area, volume, and energy readout displays in US Imperial units while keeping SI values internally.

## Temperature

### Live Skin Temp

Question: What is my finger skin temperature right now and today's range?

Source: `CardContext.telemetry.tempsC`, decoded from raw ring tags `70` (`temp_event`) and `105` (`temp_period`), anchored with `CardContext.nowUnix` and the device local time zone.

Method: Physiological readings between 20 and 43°C are converted to °F and grouped by local calendar day. The card isolates readings from today, or falls back to the most recent recorded local day if no sample arrived after midnight. It computes the latest reading, daily minimum, median, maximum, offset from the daily median, and the trailing 60 minute ordinary least squares slope in °F/hr whenever at least two samples span 5 minutes or more. The latest reading is also placed against the typical distal finger skin range of 89.6 to 98.6°F (32 to 37°C).

Gate: Ready at 1 valid skin temperature reading.

Citation: Kräuchi 2007.

### Raw Thermal Trace

Question: How has my continuous skin temperature moved across all synced readings?

Source: `CardContext.telemetry.tempsC` (raw ring tags `70` and `105`).

Method: Reuses `computeRawThermalStats` and `RawThermalTraceChart` from the shared aggregations module. Valid readings between 20 and 43°C are converted to °F, sorted chronologically, summarized by minimum, R-7 median, maximum, interquartile range (IQR), and total span in hours, and uniformly downsampled to at most 120 trace points.

Gate: Ready at 2 valid skin temperature readings.

Citation: Ring Telemetry.

### Nightly Temp Deviation

Question: How far is my nightly skin temperature from my personal baseline?

Source: `Summary.nights` field `skin_temp` (°C), keeping one primary sleep per wake calendar date (longest `in_bed_h` wins over same morning naps).

Method: Each primary night's `skin_temp` is converted to °F. For every night from the second onward, a strictly causal personal baseline is computed as the median of prior primary nights within the preceding 30 calendar days, excluding the current night so a warm night never raises its own baseline. When at least 5 prior nights exist, dispersion is measured with the MAD scaled standard deviation (`1.4826 * MAD`) to compute a z score. Bars render through `ThermalDriftBarsChart`. The status reports `outside usual range` when the deviation reaches ±0.9°F (±0.5°C) or when the magnitude of the z score reaches 2.0 with at least 7 prior nights. Baseline maturity is reached at 14 prior nights.

Gate: Ready at 4 nights with skin temperature inside the trailing 30 day window (giving at least 3 prior nights behind the latest night).

Citation: Mason 2022 (TemPredict).

### Thermal Stability & Slope

Question: Is my nightly skin temperature steady or drifting over the past week?

Source: `Summary.nights` field `skin_temp` (°C) for primary sleeps per wake date.

Method: Over the latest 14 primary nights in °F, the engine computes the Bessel corrected sample standard deviation and IQR, plus a ±1 SD envelope around the 14 night mean. Over the trailing 7 calendar day window ending on the latest night, it fits an ordinary least squares line against actual elapsed calendar days (requiring at least 4 nights in that 7 day span) and scales the slope to °F/week so missing nights do not distort the rate. It also counts consecutive recent nights sitting at or above +0.5°F over the causal baseline.

Gate: Ready at 5 nights with skin temperature.

Citation: Maijala 2019; Mason 2022.

### Overnight Temp Curve

Question: How does my skin temperature warm at sleep onset and cool before waking?

Source: Latest qualifying primary night's `NightRow.series.temp` (°C) and `NightRow.series.temp_span` coverage fraction.

Method: Valid samples between 20 and 43°C are converted to °F and placed strictly inside `temp_span` so incomplete sensor coverage is never stretched across the sleep window. Following Kräuchi (2007), the curve is split into three phases: onset (first 25% of samples, reporting end minus start change), nocturnal plateau (middle 50%, reporting median temperature), and pre wake (final 25%, reporting final reading minus plateau median), along with full overnight span and peak timing. Once 3 or more qualifying nights exist, the engine resamples up to the latest 14 nights onto 20 normalized sleep positions to overlay a personal median curve.

Gate: Ready at 1 night with at least 6 valid samples in `series.temp`.

Citation: Kräuchi 2007.

## Breathing

### Nocturnal Breath Rate

Question: How fast am I breathing during sleep compared to my personal baseline?

Source: `Summary.nights` field `breath_rate` (median overnight breaths per minute emitted by Rust `oura-summary`) for primary sleeps per wake date.

Method: Values outside the physiological sleep range of 6 to 40 breaths/min are ignored. Each night is compared against a strictly causal median of prior nights within the preceding 30 calendar days. The chart plots up to 21 recent nights against the typical healthy adult sleep band of 12 to 20 breaths/min and flags departures of ±1.5 breaths/min from personal baseline or readings outside the 12 to 20 adult band.

Gate: Ready at 3 nights with `breath_rate`.

Citation: Natarajan 2021; Chourpiliadis 2023.

### Breath Rate Stability

Question: How steady is my nocturnal breathing rate from night to night?

Source: `Summary.nights` field `breath_rate` for primary sleeps per wake date.

Method: Over the latest 14 primary nights, the engine computes sample standard deviation, IQR, and coefficient of variation (`SD / mean * 100`). It plots zero centered per night causal deltas against a ±1.5 breaths/min corridor and computes a 3 night rolling mean shift relative to the causal 30 day median immediately preceding those 3 nights. Sustained shifts of +1.5 breaths/min or more (either over the 3 night mean or across two consecutive nights) are labeled `shifted above usual` as a non diagnostic wellness signal.

Gate: Ready at 5 nights with `breath_rate`.

Citation: Miller 2020; Natarajan 2021.

## Oxygen

### Nightly Blood Oxygen

Question: What are my overnight blood oxygen average, low point, and time in band?

Source: `Summary.nights` fields `spo2_mean` and `series.spo2` (%) for primary sleeps per wake date.

Method: Readings outside 70 to 100% are discarded. Each night uses `spo2_mean`, falling back to the arithmetic mean of valid `series.spo2` points when `spo2_mean` is absent. From `series.spo2`, the engine also computes the overnight minimum nadir, the share of samples at or above 95%, and the wearable T90 share below 90%. Up to 14 recent nights are drawn as min to max range whiskers with mean markers against 95% and 90% guide lines, alongside the multi night personal median.

Gate: Ready at 1 night with SpO2 data.

Citation: Gries & Brooks 1996.

### Overnight O2 Dips

Question: How many temporary blood oxygen dips occurred during sleep?

Source: Latest qualifying primary night's `NightRow.series.spo2` (%) and `NightRow.in_bed_h`.

Method: A deterministic state machine scans `series.spo2` against a trailing 10 sample 90th percentile baseline. Whenever SpO2 drops by 3% or more below that local baseline, one dip event begins and tracks its deepest nadir until saturation recovers within 1.5% of baseline or rebounds by at least 2% from its nadir, preventing flat troughs from being counted multiple times. Total dips are divided by `in_bed_h` (when at least 0.5 hours) to report estimated dips per hour alongside the deepest drop and lowest nadir. The card explicitly states that this is a consumer PPG estimate and not a clinical Oxygen Desaturation Index (ODI) or sleep apnea diagnosis.

Gate: Ready at 1 night with at least 10 valid samples in `series.spo2`.

Citation: Berry 2012 (AASM); Chung 2012.

## Symptoms

### Symptom Radar

Question: Are multiple overnight body signals outside my usual range today?

Source: `Summary.activeSymptoms`, which prefers the on device `Summary.illness` result when present and otherwise uses the model free `Summary.symptoms` output produced by Rust `oura-summary` (so the card works in `lite` builds).

Method: Displays the four overnight biomarkers evaluated against each signal's causal personal median and MAD scaled standard deviation (`1.4826 * MAD`) over prior nights: skin temperature deviation, respiratory rate, lowest resting heart rate, and HRV. Temperature deviation values and normal bounds are converted from °C to ±°F via `Units.deltaCToF`. Each signal renders with its formatted value, z score when provided, direction label, and `RangeTrack` position bar. All status copy is phrased non diagnostically (`Within range`, `Minor shift`, `Major shift`).

Gate: Ready when `activeSymptoms.available` is true with at least one valid biomarker (Rust requires 7 prior nights of history plus last night's sleep).

Citation: Mishra 2020; Natarajan 2020; Radin 2020.

## Build

### Body Mass & Range

Question: Where does my weight sit on the BMI scale and reference weight range?

Source: `Summary.profile` fields `height_m`, `weight_kg`, and `sex`.

Method: Computes Body Mass Index (`weight_kg / height_m^2`) and maps it onto WHO (2000) bands (under 18.5 underweight, 18.5 to 24.9 healthy range, 25.0 to 29.9 overweight, 30.0 and above obese). Converts height to `ft/in` and weight to `lbs`, derives the WHO 18.5 to 24.9 weight range in `lbs` for the user's height, and calculates the Devine (1974) clinical reference weight (`50 + 2.3 * (height_in - 60)` kg for males, `45.5 + 2.3 * (height_in - 60)` kg for females, or the female to male range when sex is set to Other or left blank).

Gate: Ready on Day 1 once valid profile height (0.50 to 2.60 m) and weight (20 to 350 kg) are entered.

Citation: WHO 2000; Devine 1974.

### Resting Metabolism & BSA

Question: How many calories does my body burn at complete rest?

Source: `Summary.profile` fields `height_m`, `weight_kg`, `age`, and `sex`.

Method: Computes resting Basal Metabolic Rate with the Mifflin-St Jeor (1990) equation (`10 * weight_kg + 6.25 * height_cm - 5 * age + offset`, using +5 for male, -161 for female, and the -78 midpoint when sex is Other or unset) in `cal/day`, `cal/hr`, and `cal/lb/day`. Computes Body Surface Area via Mosteller (1987) (`sqrt(height_cm * weight_kg / 3600)`) in both `ft²` and `m²`, compares it against the clinical 1.73 m² (18.6 ft²) adult reference, and reports resting metabolic intensity in `cal/m²/hr`.

Gate: Ready on Day 1 once valid profile height, weight, and age (10 to 120 years) are entered.

Citation: Mifflin-St Jeor 1990; Mosteller 1987.

### Body Compartments

Question: What do clinical equations estimate for my lean mass and body water?

Source: `Summary.profile` fields `height_m`, `weight_kg`, `age`, and `sex`.

Method: Applies three published anthropometric regressions: Boer (1984) for lean body mass in `lbs` and share of body weight, Watson (1980) for total body water in US gallons, liters, and share of body weight, and Deurenberg (1991) for estimated body fat percentage in adults aged 18 and older (omitted below age 18). When sex is Other or unset, the card uses the midpoint of the male and female equations and notes that explicitly. Outputs are clamped to physiological bounds and accompanied by a note that population regressions cannot replace direct body composition measurements.

Gate: Ready on Day 1 once valid profile height, weight, and age are entered.

Citation: Boer 1984; Watson 1980; Deurenberg 1991.
