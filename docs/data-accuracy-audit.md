# OpenHealth Rust Backend Data Accuracy Audit

This document records the formula audit of `crates/oura-summary` (`lib.rs`, `sleep_score.rs`, `hourly_hr.rs`, `symptoms.rs`, `ring_time.rs`, and `research_export.rs`) and `crates/oura-dna` (`lib.rs`, `score.rs`, `catalog.rs`, `pgs.rs`, and `vcf.rs`). Every metric emitted by `/api/summary`, `/api/hourly-hr`, `/api/research-export`, `/api/dna/report`, and `openhealth-mcp` is classified into one of four provenance tiers: `Observed Sensor`, `Derived Formula`, `Estimate`, or `Uncalibrated`.

## 1. Provenance Tier Definitions

`Observed Sensor` covers values measured directly by ring hardware or read directly from a called VCF genotype record, with only unit scaling, timestamp alignment, and physiologic range gating applied in Rust.

`Derived Formula` covers deterministic mathematical transforms of observed sensor streams or genotypes using published equations or verified `libappecore.so` (`ecore`) algorithms, where every input is an observed signal.

`Estimate` covers model free heuristics, anthropometric regressions that do not read ring sensors, or metabolic integrations that combine observed motion with profile assumptions such as body weight and resting metabolic rate.

`Uncalibrated` covers sensor readings passed through fixed population or cross generation coefficients when per device factory calibration parameters or proprietary neural decoders are absent.

## 2. Complete Metric Classification Ledger

### 2.1 Nocturnal Vitals, Sleep Windows, and Staging (`crates/oura-summary/src/lib.rs`, `sleep_score.rs`)

| JSON Field / Metric | Tier | Ring Stream or Input | Exact Rust Formula and Gating |
| :--- | :--- | :--- | :--- |
| `nights[].start_unix`, `end_unix`, `in_bed_h` | `Observed Sensor` | `bedtime_period` (`0x76`), `RingClock` | Ring sleep bounds in deciseconds projected onto UTC through `time_sync` (`0x42`) or `rtc_beacon` (`0x85`), with overlapping progressive updates collapsed to the finalized episode. |
| `nights[].rhr` | `Observed Sensor` | `hrv_event.hr_bpm` (`0x5d`) | Minimum five minute firmware average heart rate across the night after gating samples to `30.0..=220.0` bpm and deduplicating by sample timestamp. |
| `nights[].hrv_ms` | `Observed Sensor` | `hrv_event.rmssd_ms` (`0x5d`) | Arithmetic mean of nocturnal five minute firmware RMSSD averages after gating to `0.0 < rmssd <= 250.0` ms and deduplicating by sample timestamp. |
| `nights[].breath_rate` | `Observed Sensor` | `sleep_period_information_2.breath` (`0x6a`) | Median of per window breathing rates (`u8 / 8.0` breaths/min) restricted to windows with `sleep_state == 1` and `4.0..=40.0` breaths/min. |
| `nights[].stages` (`source = "ring"` or `"nssa"`) | `Observed Sensor` | `sleep_phase_data` (`0x5a`) or NSSA runner | Thirty second stage codes (`1` deep, `2` light, `3` REM, `4` wake) assembled from 52 epoch pages walking back from completion, preserved without post smoothing. |
| `nights[].skin_temp` | `Derived Formula` | `sleep_temp_event` (`0x75`) | `ecore` `nightly_temperature`: 7 sample sliding median over nocturnal `15.0..=45.0` C readings, 30 sample windows requiring range `< 2.50` C, second highest window maximum across at least 4 valid windows, with arithmetic mean fallback on sparse nights. |
| `nights[].metrics` (`asleep_min`, `sol_min`, `rem_latency_min`, `waso_min`, `awakenings`, `cycles`, `frag_index`, `deep_first_half_pct`, `rem_first_half_pct`) | `Derived Formula` | Complete hypnogram (`1..=4`) + `in_bed_s` | Clinical sleep architecture statistics computed only when `stages` contains zero unknown (`0`) epochs. Awakenings require wake runs of at least 1 minute; REM cycles merge gaps under 15 minutes and require at least 3 minutes of REM. |
| `nights[].autonomic` (`hrv_deep`, `hrv_light`, `hrv_rem`, `hr_deep`, `hr_light`, `hr_rem`) | `Derived Formula` | Timestamped `hrv_t`, `hr_t` + hypnogram | Per stage mean heart rate and RMSSD mapped by sample decisecond into `[start_ds, end_ds]`, excluding wake epochs. |
| `nights[].sleep_score` | `Derived Formula` | `NightInput` + causal main sleep baselines | Piecewise linear curves anchored to National Sleep Foundation guidelines (Hirshkowitz 2015, Ohayon 2017) and Boulos 2019 PSG norms, plus personal z score physiology over at least 3 strictly prior main sleeps (`>= 3` hours). Missing components drop out and remaining weights renormalize. |
| `sleep_debt` (`debt_min`, `need_h`, `state`, `days[]`) | `Derived Formula` | Daily non overlapping `asleep_s` by `wake_ymd` | Causal 90 day IQR filtered sleep need clamped to `7.0..=9.0` hours (15 minute steps; 8.0 hour default below 14 valid days) fed into `ecore` `sleep_debt_calculate` with 14 day linear decay (`1.0` down to `0.25`), 10 hour cap, and 45 minute rounding. |
| `nights[].stages` (`source = "signals"`), `refine_deep_stages_with_hrv` | `Estimate` | `hrv_event` (`0x5d`) + `motion_event` (`0x47`) | Model free 30 second staging fallback using motion stillness onset, mid night movement arousals, local 90 epoch cardiac dipping weighted by homeostatic Process S for N3 recovery, and 90 minute ultradian HRV surges for REM. |
| `nights[].spo2_mean`, `series.spo2` (Ring 4 and Ring 5) | `Uncalibrated` | `spo2_r_pi_event.r` (`0x8b`) | `105.2 - 5.1 * R - 13.4 * R^2` clamped to `85.0..=100.0` percent (`spo2_calibration = "uncalibrated_quadratic"`). Uses Gen 4/Oreo `spo2_simple` coefficients rather than per unit Ring 5 factory calibration. (On Gen 3 Horizon rings emitting `spo2_event` `0x6f` without `0x8b`, direct firmware percentages in `70..=100` are `Observed Sensor` with `spo2_calibration = "ring_firmware_percent"`.) |

### 2.2 Intraday Heart Rate, Baselines, and Symptom Radar (`hourly_hr.rs`, `symptoms.rs`, `lib.rs`)

| JSON Field / Metric | Tier | Ring Stream or Input | Exact Rust Formula and Gating |
| :--- | :--- | :--- | :--- |
| `vitals.hr` (`latest`, `at_unix`) | `Observed Sensor` | `green_ibi_quality_event.hr_bpm` (`0x80`) | Newest dated green LED beat estimate passing firmware `quality == 1` and `30.0..=240.0` bpm. |
| `/api/hourly-hr` (`low`, `high`, `median`, `min`, `max`, `beats`, `averages`) | `Observed Sensor` | `green_ibi_quality_event` (`0x80`) + `hrv_event` (`0x5d`) | Dated samples (`ClockSource != Undated`) gated to `30.0..=240.0` bpm and bucketed into local clock hours (`low` = P5, `median` = P50, `high` = P95 over a 1 bpm histogram). Raw `ibi_and_amplitude_event` (`0x60`) is excluded due to unfiltered high BPM sleep artifacts. |
| `vitals.hrv.baseline`, `vitals.rhr.baseline`, `delta_pct` | `Derived Formula` | Prior main sleep `hrv_ms` and `rhr` | `ecore` fixed point (`x8`) annealing exponential moving average primed on the oldest main sleep and stepped across strictly preceding main sleeps (`< 4`, `4..=14`, `> 14` day gain bands). |
| `symptoms` (`status`, `score`, `biomarkers[]`) | `Derived Formula` | Prior main sleep `skin_temp`, `rhr`, `hrv_ms`, `breath_rate` | Causal median and scaled median absolute deviation (`MAD * 1.4826`) over at least 7 prior main sleeps, excluding tonight. Flags directional `z >= 2.0` (`MINOR_SIGNS` on 1 flag; `MAJOR_SIGNS` on 3 flags or 2 flags with one `z >= 3.0`). `TemperatureDeviation` is emitted in degrees Celsius (`"unit": "°C"`). |
| `illness` (when Python/Torch runner active) | `Derived Formula` | Decrypted `illness_detection` TorchScript model | Multi day biomarker tensor scored by Oura's on device Symptom Radar model when present. |

### 2.3 Activity, Energy Expenditure, Fitness, and Cardio (`lib.rs`)

| JSON Field / Metric | Tier | Ring Stream or Input | Exact Rust Formula and Gating |
| :--- | :--- | :--- | :--- |
| `activity_daily[date].real_step_packets` | `Observed Sensor` | `real_step_event_feature_1` (`0x7e`) + `real_step_event_feature_2` (`0x7f`) | Count of dated, deduplicated 14 byte `0x7e` gait DSP feature packets paired with a matching 14 byte `0x7f` packet 0.1 to 0.2 seconds later on that local calendar day. |
| `activity_profile[date][0..96]` | `Derived Formula` | `activity_information.met` (`0x50`) | Mean `(MET - 1.0).max(0.0)` inside each 15 minute local clock slot computed after deduplicating `activity_information` arrays per UTC minute (latest packet wins). |
| `activity_daily[date].bmr_kcal_day` | `Estimate` | `profile.json` (`age`, `sex`, `weight_kg`) | `ecore` WHO/Schofield basal metabolic rate piecewise linear regression by age band and sex; uses zero ring sensor streams. |
| `activity_daily[date].active_kcal`, `total_kcal` | `Estimate` | Deduplicated `activity_information.met` + `weight_kg` + `bmr_kcal_day` | Sums `(MET - 1.0) * weight_kg / 60.0` over deduplicated UTC minutes on that local day where `MET > 1.2` (`ACTIVE_MET_THRESHOLD`), suppressing quiet sitting and bed fidgeting micro noise (`1.0..=1.2` MET). `total_kcal = bmr_kcal_day + active_kcal`. |
| `activity_daily[date].steps`, `distance_m` | `Observed Sensor` when decoded, else `null` | `steps_motion_decoder_2_0_0` (unavailable in pure Rust) | Set to `null` (`steps_verified = false`, `steps_source = "unavailable_requires_step_decoder"`) unless verified step decoder totals are supplied. When decoded steps exist, `distance_m` uses `ecore` fixed stride `0.762 m/step` (`Estimate`). |
| `fitness.vo2max` | `Estimate` | `profile.json` (`age`, `sex`, `weight_kg`) | `ecore` Jackson non exercise equation `79.9 - 0.39 * age - 13.7 * female - 0.127 * weight_lb` (`vo2max_source = "jackson_anthropometric_estimate"`, `uses_ring_sensors = false`). |
| `cardio` (`vascular_age`, `pwv_ms`) | `Estimate` | `cva_raw_ppg_data` (`0x81`) + `profile.json` | `cva_2_1_0` TorchScript model over 1500 sample overnight raw PPG bursts plus profile anthropometrics (`vascular_age` is anchored to input chronological age and adjusted by pulse morphology). |

### 2.4 Clock Resolution, Device Telemetry, and Research Export (`ring_time.rs`, `research_export.rs`, `lib.rs`)

| JSON Field / Metric | Tier | Ring Stream or Input | Exact Rust Formula and Gating |
| :--- | :--- | :--- | :--- |
| `device.battery_pct`, `battery_v`, `battery_history` | `Observed Sensor` | `debug_data.battery_level_changed` (`0x61` / `0x24`) | Newest dated battery level (`0..=100` percent) and millivolts (`/ 1000.0` V), plus 14 day chronological `[unix_s, pct]` series; undated replays never override a dated reading. |
| `clock` (`epochs`, `undated_nights`, `warnings`), `device.days_of_data` | `Derived Formula` | `time_sync` (`0x42`), `rtc_beacon` (`0x85`), `ring_start` (`0x41`), `phone_anchors` | Per boot decisecond to UTC linear interpolation across consistent anchors, brownout stall partitioning across single `ring_start` markers, and exclusion of `missing_anchor`, `accelerated_counter`, and `ambiguous_reboot_stall` spans. |
| `rr_intervals.csv`, `rr_quality.csv`, `sleep_movement_30s.csv`, `motion_30s.csv`, `spo2_raw.csv`, `skin_temperature.csv` | `Observed Sensor` | Tags `0x60`, `0x80`, `0x72`, `0x47`, `0x8b`, `0x46`, `0x75` | Lossless per sample CSV export on the resolved wall clock. `rr_intervals.csv` walks beat timestamps backward from packet emission and tags `rr_ms` outside `300..2000` ms as `range` and beats deviating `> 25%` from the 20 beat local median as `jump` without deleting rows. |

### 2.5 Local Genome and Polygenic Score Engine (`crates/oura-dna/`)

| JSON Field / Metric | Tier | Input Source | Exact Rust Formula and Gating |
| :--- | :--- | :--- | :--- |
| `traits[].genotype`, `found`, `no_call`, `rsid_lookup.variant` | `Observed Sensor` | `.vcf.gz` / gVCF variant rows and `0/0` `END=` reference blocks | Single pass streaming GT allele resolution matched by rsID or normalized `chrom:pos`, resolving explicit calls, `./.` no calls, and gVCF homozygous reference spans. |
| `traits[].interp` (`label`, `magnitude`, `note`) | `Derived Formula` | `dna/catalog.json` + observed genotype | Exact allele pair lookup with automatic reverse complement matching on non palindromic SNPs (`A/T` and `C/G` palindromes are never flipped). |
| `scores[]` (`source = "pgs"`) | `Derived Formula` | Harmonized PGS Catalog scoring files + `.vcf.gz` | Streaming additive dosage sum (`ln(weight)` when `weight_type` is `OR` or `HR`, raw weight for `beta`), excluding palindromic strand flips (`ambiguous`) and incompatible allele sites (`mismatched`), reported with `matched / total` coverage rather than synthetic population percentiles. |
| `scores[]` (`source = "builtin"`) | `Estimate` | `dna/catalog.json` `scores[]` + `.vcf.gz` | Multi SNP educational composite sums mapped onto catalog qualitative bands (`fraction = sum / sum(2 * |w|)`). |

## 3. Confirmed Bugs Fixed During This Audit

### 3.1 Progressive `bedtime_period` Overlap Inflation (`crates/oura-summary/src/lib.rs`)

On live Ring 5 data (`oura.db`, morning of `2026-12-20`), the ring wrote four progressive `bedtime_period` (`0x76`) records as one night lengthened: `2054804..2155894` (`2.81` hours), `2054802..2181695` (`3.52` hours), `2054783..2218140` (`4.54` hours), and `2054783..2411252` (`9.90` hours). Two defects interacted to multiply that single night into three overlapping episodes. First, the initial `raw_beds` collector only merged records with byte identical `bedtime_start_ds == s`, so the 2.1 second start refinement (`2054804` to `2054802` to `2054783`) left three separate `BedPeriod` structs. Second, `normalize_bed_periods` rejected any merge where `period.start_ds - previous.end_ds < -MAX_SLEEP_SIGNAL_EXTENSION_DS` (`-3.0` hours). Because the 9.90 hour window overlapped the 3.52 hour and 2.81 hour windows by 9.90 hours (`-356450` deciseconds), `merge_adjacent` refused to merge them, extended the shorter copies by up to 3 hours of nocturnal support packets (`01:17` to `06:01`, `01:17` to `07:48`, and `01:17` to `11:12`), and summed all three into `asleep_by_day`, inflating single morning sleep to `850.0` minutes (`14.2` hours) inside `sleep_debt`.

We fixed all three stages of sleep window extraction. Initial `bedtime_period` ingestion now collapses same epoch windows that overlap and either share a start within 30 minutes or overlap by at least 30 minutes, selecting the dominant finalized window (latest `end_ds` with at least equal span). Inside `normalize_bed_periods`, `merge_adjacent` now removes the `-3.0` hour overlap floor so any nested or overlapping same epoch windows collapse before and after signal extension, while preserving the 1 hour `MAX_BED_BREAK_DS` ceiling and `awake_throughout` guard so non overlapping daytime naps stay separate episodes. A post dating wall clock pass and interval aware `asleep_by_day` union further guarantee that `sleep_debt` cannot double count overlapping seconds even if manual `bedtime_overrides.json` bounds overlap.

### 3.2 Fabricated MET Step Totals and Duplicate MET Minutes (`crates/oura-summary/src/lib.rs`)

Prior to this audit, `build_summary` iterated every `activity_information` (`0x50`) event without deduplicating repeated minute timestamps and fabricated `105` steps/min whenever `MET >= 2.5` and `150` steps/min whenever `MET >= 7.0`, while also integrating `(MET - 1.0)` across every `1.1` to `1.2` MET resting minute. Because the ring resends overlapping `activity_information` windows and emits `1.1` to `1.2` MET during ordinary desk work and posture shifts, a sedentary day inflated to `14,500` steps and `1,889` active kcal. Meanwhile, the real gait packets emitted by the ring (`real_step_event_feature_1` `0x7e` and `real_step_event_feature_2` `0x7f`) hold 14 byte bit packed DSP feature vectors (27 quantized gait columns per pair) meant for `steps_motion_decoder_2_0_0.pt`, not integer step counts.

`build_summary_read_only` now deduplicates `activity_information.met` by UTC minute (`round(unix_s / 60) + i`, latest packet wins, matching Oura's Android time series and `tools/run_activity_model.py`). Active calorie integration applies `ACTIVE_MET_THRESHOLD = 1.2`, counting `(MET - 1.0) * weight_kg / 60.0` only on minutes exceeding `1.2` MET and reporting `kcal_source = "met_schofield_estimate"` alongside `bmr_kcal_day`. When verified step decoder output is absent, `activity_daily[date]` sets `steps` and `distance_m` to `null`, sets `steps_verified = false` and `steps_source = "unavailable_requires_step_decoder"`, and exposes `real_step_packets` (the exact daily count of dated, paired 14 byte `0x7e`/`0x7f` gait records read from SQLite).

### 3.3 Undated Hourly Heart Rate Bars, HRV Resend Weighting, and Nap Baseline Leakage (`hourly_hr.rs`, `lib.rs`, `symptoms.rs`)

Three additional sensor hygiene issues surfaced during the code audit:

1. `crates/oura-summary/src/hourly_hr.rs` resolved `sample_ds` via `clock.unix_s(sample_ds, *cu)` without checking `ClockSource::Undated`. Unanchored boot epochs or accelerated counter intervals could therefore project onto download timestamps and scatter phantom hourly bars or overwrite `latest`. `hr_bins` now checks `clock.resolve(sample_ds, *cu).source != ClockSource::Undated` before binning or updating `latest`.
2. `crates/oura-summary/src/lib.rs` accepted any `hrv_event` value `> 0.0` without an upper sentinel guard or per timestamp deduplication. Nocturnal `hrv_event` samples are now gated to `30.0..=220.0` bpm for `hr_bpm` and `0.0 < rmssd <= 250.0` ms for `rmssd_ms`, and `sleep_temp_event` samples are gated to `15.0..=45.0` C. Packed 5 minute `hr_t` and `hrv_t` series are sorted and deduplicated by decisecond timestamp per night so overlapping packet resends cannot skew `hrv_ms`.
3. `vitals.hrv`, `vitals.rhr`, `digest`, and `symptoms` (`nightly_biomarkers`) previously included sub 3 hour daytime naps whenever naps existed in `nights`. Because an afternoon nap normally exhibits higher heart rate and lower HRV than overnight sleep, a recent nap could trigger a false `MINOR_SIGNS` or `MAJOR_SIGNS` alert in Symptom Radar and distort `vitals` baselines. Whenever at least one main sleep (`>= 3` hours) exists, `vitals` and `symptoms` now filter exclusively to main sleeps, matching `sleep_score.rs`, and `symptoms.rs` now tags each biomarker with its explicit unit (`"°C"`, `"bpm"`, `"ms"`, `"br/min"`).

### 3.4 Homozygous Reference Dosage on gVCF Reference Blocks (`crates/oura-dna/src/score.rs`, `catalog.rs`, `lib.rs`, `crates/oura-cli/src/dna.rs`)

Auditing `dna/catalog.json` against `crates/oura-dna/src/score.rs` uncovered 14 built in score SNPs where `effect_allele` is the GRCh38 reference allele (`rs5751876`, `rs516134`, `rs1801260`, `rs228697`, `rs8192678`, `rs4253778`, `rs2010963`, `rs602662`, `rs7041`, `rs2228570`, `rs708272`, `rs662799`, `rs4880`, and `rs1205`). Previously, `ScoreAccumulator::add_homref` assumed `effect_allele` was always the alternate allele and awarded dosage `0` for every gVCF `0/0` reference block, undercounting any carrier of two reference effect alleles (`0/0` = dosage `2`). In addition, `/api/dna/lookup` in `crates/oura-cli/src/dna.rs` performed a raw `t.genotypes.get(&g.key)` lookup without the non palindromic reverse complement fallback used by `oura_dna::build_report`.

`ScoreVariant` now carries `ref_allele: Option<String>` populated from `dna/catalog.json` (and `resolve_target` passes the exact VCF `REF` base on single site `0/0` records), so `add_homref_with_ref` awards dosage `2` whenever `effect_allele` matches `REF` directly or via non palindromic strand flip. Single variant lookup in `crates/oura-cli/src/dna.rs` now calls `oura_dna::interpret_trait` directly so `/api/dna/lookup`, `/api/dna/report`, and `openhealth-mcp` `get_dna_panels` agree on every strand.

## 4. Cross Cutting Formula Audit Checks

### 4.1 Timezone Day Bucketing

All wall clock projections convert `tz_offset_hours` into integer seconds (`tz_s = round(tz_offset_hours * 3600.0)`) and shift UTC timestamps by `tz_s` before applying Hinnant civil calendar arithmetic (`local_ymd`, `local_hm`, `local_hour`, and `local_slot96`). Sleep episodes and `sleep_debt` attribute an overnight sleep to its local wake date (`wake_ymd = local_ymd(end_unix, tz_s)`), matching clinical sleep diary convention so a `23:15` to `07:05` night belongs to the morning calendar date. Intraday streams (`activity_daily`, `activity_profile`, `real_step_packets`, and `/api/hourly-hr`) bucket each deduplicated UTC minute or beat by its own local calendar date and local clock slot. In `crates/oura-cli/src/dashboard.rs`, the live offset is read per HTTP request from `chrono::Local::now().offset().local_minus_utc()` rather than cached once at process boot, preventing one hour bucket drift across daylight saving transitions.

### 4.2 Zero as Missing and Sentinel Gating

Every ring stream was audited for zero placeholders and out of range firmware sentinels:

1. `hrv_event` (`0x5d`): firmware writes `0` when motion or poor contact aborts a 5 minute window. `lib.rs` gates `hr_bpm` to `30.0..=220.0` bpm and `rmssd_ms` to `0.0 < rmssd <= 250.0` ms, so `0` bytes never pull nocturnal RHR to zero or depress mean RMSSD.
2. `green_ibi_quality_event` (`0x80`): `hourly_hr.rs` and `vitals.hr` require `quality == 1` and `30.0..=240.0` bpm, discarding low confidence optical beats.
3. `sleep_period_information_2` (`0x6a`): `breath_rate` filters exclusively to `sleep_state == 1` and `4.0..=40.0` breaths/min, preventing `0.0` wake slot breath bytes from shifting the nocturnal median.
4. `spo2_r_pi_event` (`0x8b`): requires `r > 0.0` and `perfusion_index > 0.0` before evaluating `105.2 - 5.1 * R - 13.4 * R^2`, preventing zero initialized optical frames from emitting `100.0%` SpO2 spikes.
5. `stages` (`0` = unknown epoch): `nights[].metrics` returns `None` whenever any 30 second slot equals `0`, avoiding false sleep efficiency or WASO ratios on partially staged nights.
6. `sleep_score.rs`: missing `Option<f64>` components drop out of the weighted sum and renormalize across the remaining active weights rather than scoring zero points.
7. `oura-dna`: `./.` VCF genotypes resolve to `found = false, no_call = true` with zero polygenic dosage rather than defaulting to homozygous reference.

## 5. Remaining Known Limitations

1. Ring 5 SpO2 calibration: `spo2_r_pi_event` (`0x8b`) exposes optical ratio of ratios `R` and perfusion index `PI`, while per unit factory coefficients remain inside ring firmware (`0x6f` / `0x70`). Every Ring 4 and Ring 5 night carries `"spo2_calibration": "uncalibrated_quadratic"` and top level `accuracy_notes` warns clients not to treat absolute percentages as clinical pulse oximetry.
2. Step count decoding: `steps` remains `null` until `steps_motion_decoder_2_0_0` runs over paired `0x7e`/`0x7f` packets. Clients and `openhealth-mcp` should surface `real_step_packets` and `active_kcal` rather than inventing step totals from MET thresholds.
3. RHR window granularity: `nights[].rhr` is the lowest 5 minute average `hr_bpm` from `hrv_event` (`0x5d`), whereas `tools/build_daily.py` computes a 30 beat rolling median over raw `ibi_and_amplitude_event` (`0x60`). Using `0x5d` in `oura-summary` avoids corrupt single beat IBI minimums without requiring beat level artifact repair.
4. External PGS files on interior gVCF blocks: harmonized PGS Catalog `.txt.gz` files specify `effect_allele` and `other_allele` without a dedicated `REF` column. At exact variant lines (`rec.pos == variant.pos`), `oura-dna` reads `REF` from the VCF line itself; inside multi base gVCF `END=` reference blocks `(POS, END]` where only the start base's `REF` is stored in the gVCF record, external PGS variants not listed in `catalog.json` still fall back to the `other_allele == REF` (dosage `0`) convention.
