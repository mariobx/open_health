# Sleep Domain Cards

The Sleep screen covers what happens in and around sleep: duration, sleep debt, daytime naps, bed and wake timing, schedule consistency, sleep regularity, efficiency, onset latency, wake after sleep onset, fragmentation, sleep stage balance, and ultradian cycles.

Cards are grouped into four chip sections: Duration, Timing, Continuity, and Stages. Metrics that belong to other domains are excluded by design. Chronotype, social jetlag, and weekday versus weekend midpoint shifts belong to Rhythm. Nocturnal heart rate and HRV belong to Heart and Recovery. Skin temperature, blood oxygen, and breathing rate belong to Body. Cross metric relationships belong to Links. Device coverage and staging diagnostics belong to Ring and Data.

Every card gates on a minimum sample count with `CardState.gate(...)` and renders a progress note when below its gate. When `NightRow.metrics` from Rust `oura-summary` is populated, clinical sleep metrics read those fields directly. When `metrics` is null and complete hypnogram `stages` plus `in_bed_h` are present, the engines fall back to `Sleep.metrics(Sleep.smooth(stages, 5), inBedH * 3600.0)`. Duration and timing cards also operate on model free nights using `in_bed_h` and wall clock `start` and `end` timestamps so the screen lights up as soon as nights accumulate in the `lite` build.

| Card | Section | Gate | Citation |
| :--- | :--- | :--- | :--- |
| Sleep vs Need | Duration | 3 sleep nights | Watson 2015 |
| Sleep Debt | Duration | 5 staged sleep days (valid window) | Kitamura 2016 |
| Duration Spread | Duration | 5 sleep nights | Hirshkowitz 2015 |
| Daytime Naps | Duration | 3 primary sleep nights | Lovato 2010 |
| Bed and Wake Window | Timing | 2 nights with bed and wake times | Fischer 2021 |
| Schedule Consistency | Timing | 5 nights with bed and wake times | Fischer 2021 |
| Sleep Regularity Index | Timing | 3 nights with consecutive pairs | Phillips 2017 |
| Sleep Efficiency | Continuity | 3 nights with sleep efficiency | Ohayon 2017 |
| Latency and WASO | Continuity | 3 staged nights | Ohayon 2017 |
| Sleep Fragmentation | Continuity | 3 staged nights | Swihart 2008 |
| Stages vs Age Norms | Stages | 3 staged nights | Ohayon 2004 |
| Night Half Balance | Stages | 3 staged nights | Carskadon 2011 |
| Cycles and REM Latency | Stages | 3 staged nights | Carskadon 2011 |

## Duration

### Sleep vs Need

Question: Are you meeting your nightly sleep need?

Source: `summary.nights` (`metrics.asleep_min`, `stages`, `in_bed_h`, `efficiency`), `summary.sleep_debt.need_h`, and `summary.profile.age`.

Gate: 3 valid wake days with recorded sleep (`CardState.gate("sleep nights", have, 3)`).

Citation: Watson et al. (2015), Joint Consensus Statement of the American Academy of Sleep Medicine and Sleep Research Society; Hirshkowitz et al. (2015), National Sleep Foundation duration guidelines.

Method: Sessions are grouped by wake date and summed per day, capped at 24 hours. For each session the engine prefers `metrics.asleep_min`, then `in_bed_h` multiplied by `efficiency`, and falls back to `in_bed_h` when staging is absent (labeled clearly as `in bed` or `mixed`). The latest 14 recorded days are plotted against the age matched recommended duration band (7 to 9 hours for adults aged 18 to 64, 7 to 8 hours for ages 65 and older) and a dashed line at your personal need from `sleep_debt.need_h` (or the age band midpoint when no personal baseline exists yet).

### Sleep Debt

Question: How much sleep shortfall have you built up over 14 days?

Source: `summary.sleep_debt` (`debt_min`, `recent_shortfall_min`, `need_h`, `state`, `valid_days`, `days`) with fallback to `summary.stagedSleepDebt()` when on device stages exist.

Gate: 5 valid staged sleep days and `valid == true` inside the 14 day window (`CardState.gate("staged sleep days", have, 5)`).

Citation: Kitamura et al. (2016), estimating individual optimal sleep duration and potential sleep debt; Van Dongen et al. (2003), cumulative cost of chronic sleep restriction.

Method: This card replaces the removed standalone Sleep Debt screen. Daily sleep across main nights and naps is compared against a causal 90 day personal need (IQR filtered, clamped to 7 to 9 hours, rounded to 15 minute steps). Daily shortfalls over the 14 day window are linearly decayed, capped at 10 hours, quantized to 45 minute steps, and bucketed into none (under 3 hours), low (3 to 6 hours), moderate (6 to 9 hours), and high (9 hours or more). The chart displays both the 14 day cumulative debt curve with state guide lines and a zero centered daily shortfall versus surplus bar strip. Recovery days are estimated at roughly 4 nights per hour of accumulated debt (Kitamura et al. 2016), alongside the average extra minutes per night needed over 7 days to offset the current balance.

### Duration Spread

Question: How consistent is your sleep length from night to night?

Source: `summary.nights` (`metrics.asleep_min`, `stages`, `in_bed_h`, `efficiency`) and `summary.profile.age`.

Gate: 5 primary sleep nights of at least 60 minutes (`CardState.gate("sleep nights", have, 5)`).

Citation: Hirshkowitz et al. (2015), National Sleep Foundation sleep time duration recommendations.

Method: Each primary night (longest sleep per wake date, excluding lone sub 60 minute naps) is classified into four age adjusted duration bands: short (under 6 hours for adults), borderline (6 to 7 hours), target (7 to 9 hours for adults, 7 to 8 hours for age 65 and older), and long (above the recommended upper bound). The engine computes the share of nights in the target band, median duration, interquartile range (P75 minus P25), sample standard deviation, and the shortest and longest recorded nights.

### Daytime Naps

Question: How often do you nap and how much do naps add to sleep?

Source: `summary.nights` (`in_bed_h`, `metrics.asleep_min`, `start`, `end`, `ymd`).

Gate: 3 primary sleep nights (`CardState.gate("sleep nights", have, 3)`).

Citation: Lovato and Lack (2010), effects of napping on cognitive functioning; Milner and Cote (2009), benefits of napping in healthy adults.

Method: The engine separates primary nights from secondary or sub 3 hour daytime sessions (10 to 179 minutes). A short overnight sleep starting between 21:00 and 07:59 with no longer sleep on that wake date stays a short primary night rather than a nap. Each nap is grouped by sleep inertia profile: 10 to 30 minutes (power nap, low inertia), 31 to 60 minutes (higher risk of slow wave sleep inertia), and 61 to 179 minutes (extended cycle). Naps starting between 15:00 and 20:59 are flagged as late afternoon sessions because late napping can reduce evening homeostatic sleep pressure. Daytime sleep share equals total nap minutes divided by total primary plus nap minutes.

## Timing

### Bed and Wake Window

Question: When did your sleep start and end across recent nights?

Source: `summary.nights` (`ymd`, `start`, `end`, `in_bed_h`).

Gate: 2 primary nights with valid bed and wake times (`CardState.gate("nights with bed and wake times", have, 2)`).

Citation: Fischer et al. (2021), measuring sleep regularity.

Method: Reuses `buildSleepTimingShowcase` and `SleepTimingBarsChart`. Primary nights are unwrapped across midnight onto a continuous 20:00 to 12:00 nocturnal axis using noon shifted bedtime hours (`hour < 12 -> hour + 24`) so late evening and post midnight bedtimes stay adjacent. Dashed vertical guides mark median bedtime and median wake time, and the readout row lists median bed, median wake, and median absolute deviation (MAD) in minutes.

### Schedule Consistency

Question: How tightly clustered are your bedtimes and wake times?

Source: `summary.nights` (`start`, `end`, `ymd`, `in_bed_h`).

Gate: 5 primary nights with valid bed and wake times (`CardState.gate("nights with bed and wake times", have, 5)`).

Citation: Fischer et al. (2021), theoretical properties and practical usage of sleep regularity metrics; Mardia and Jupp (2000), directional statistics.

Method: Primary night bedtimes and wake times are converted to angles on a 24 hour circle (`theta = 2 * pi * hour / 24`). From the mean cosine and sine components (`C`, `S`), the engine calculates resultant vector length `R = sqrt(C^2 + S^2)`, circular mean clock time `atan2(S, C)`, and circular standard deviation `sqrt(-2 * ln(R)) * 1440 / (2 * pi)` in minutes. Circular statistics eliminate artificial jumps across midnight. Consecutive wake date pairs also yield mean night to night absolute shifts in bedtime and wake time. Combined circular SD at or below 30 minutes is rated tight, 31 to 60 minutes is moderate, and above 60 minutes is variable.

### Sleep Regularity Index

Question: How likely are you to be asleep at the same clock times on consecutive days?

Source: `summary.nights` (`ymd`, `start`, `end`, `in_bed_h`).

Gate: At least 3 nights and at least 1 consecutive 24 hour day pair (`sriScore != null`).

Citation: Phillips et al. (2017), irregular sleep and wake patterns and the Sleep Regularity Index.

Method: Delegates the canonical SRI calculation to `computeSleepChronobiology` while omitting all social jetlag and weekday versus weekend fields (those live in Rhythm). Sleep episodes of 30 minutes to 24 hours are projected onto 48 half hour binary sleep wake slots per noon to noon biological day. Across consecutive day pairs, SRI equals `200 * P(same state 24 hours apart) - 100`, where 75 or above indicates regular sleep timing and 85 or above indicates highly regular timing. Individual consecutive pair SRI scores are plotted as a daily bar series beneath the 0 to 100 scale bar.

## Continuity

### Sleep Efficiency

Question: What share of your time in bed is spent actually asleep?

Source: `summary.nights` (`efficiency`, `metrics.asleep_min`, `stages`, `in_bed_h`).

Gate: 3 primary nights with a valid efficiency value (`CardState.gate("nights with sleep efficiency", have, 3)`).

Citation: Ohayon et al. (2017), National Sleep Foundation sleep quality recommendations; Buysse et al. (1989), Pittsburgh Sleep Quality Index.

Method: For each primary night, the engine prefers stored `efficiency` (1 to 100 percent), falls back to `metrics.asleep_min / (in_bed_h * 60) * 100`, and finally computes asleep epochs divided by total epochs from complete `stages`. Efficiency is plotted across up to 14 recent nights against the 85 percent clinical target band and 75 percent low efficiency threshold, paired with a proportion bar of average asleep minutes versus awake minutes in bed.

### Latency and WASO

Question: How quickly do you fall asleep and how long are you awake mid night?

Source: `summary.nights` (`metrics.sol_min`, `metrics.waso_min`, `stages`, `in_bed_h`) and `summary.profile.age`.

Gate: 3 staged primary nights with both SOL and WASO (`CardState.gate("staged nights", have, 3)`).

Citation: Ohayon et al. (2017), National Sleep Foundation sleep quality recommendations.

Method: Sleep Onset Latency (SOL, minutes from bedtime to first sleep epoch) and Wake After Sleep Onset (WASO, awake minutes strictly between first and last sleep epochs) come from `NightRow.metrics` or smoothed stage fallback. SOL is evaluated against the 15 minute fast threshold and 30 minute good quality consensus ceiling. WASO uses age aware NSF thresholds: 20 minutes or less for adults under 65 (elevated at 41 minutes or more) and 30 minutes or less for age 65 and older (elevated at 51 minutes or more). Stacked vertical bars show SOL plus WASO per night relative to the combined good threshold.

### Sleep Fragmentation

Question: How broken up is your sleep by awakenings and stage shifts?

Source: `summary.nights` (`metrics.frag_index`, `metrics.awakenings`, `stages`, `in_bed_h`).

Gate: 3 staged primary nights with fragmentation index and awakening count (`CardState.gate("staged nights", have, 3)`).

Citation: Swihart et al. (2008), characterizing sleep structure using the hypnogram; Haba-Rubio et al. (2004), the Sleep Fragmentation Index.

Method: Fragmentation index equals total stage transitions inside the sleep span divided by hours asleep (transitions per hour). Awakenings count discrete wake bouts of at least roughly 1 minute inside the sleep span. When complete stage arrays are available, the engine also counts wake bouts of at least 5 minutes for direct comparison with the Ohayon (2017) long awakening guideline. Nightly fragmentation is plotted over the 7.7 to 13.5 transitions per hour community reference IQR (Swihart et al. 2008; Laffan et al. 2010), with nightly awakening counts shown in a compact bar strip underneath.

## Stages

### Stages vs Age Norms

Question: How does your sleep stage mix compare with healthy norms for your age?

Source: `summary.nights` (`deep_pct`, `light_pct`, `rem_pct`, `wake_pct`, `stages`) and `summary.profile.age`.

Gate: 3 staged primary nights (`CardState.gate("staged nights", have, 3)`).

Citation: Ohayon et al. (2004), lifespan meta analysis of normal human sleep parameters; Boulos et al. (2019), normal polysomnography parameters in healthy adults; de Zambotti et al. (2019), Oura ring versus PSG validation.

Method: Stage percentages per primary night come from stored `deep_pct`, `light_pct`, `rem_pct`, and `wake_pct` (normalized when summing within 50 to 105 percent) or directly from complete `stages` arrays. Multi night means are compared against age bracket polysomnography reference bands: ages 18 to 25 (deep 16 to 25 percent, REM 20 to 26 percent, light 45 to 55 percent, wake 2 to 10 percent), ages 26 to 49 (deep 13 to 23 percent, REM 20 to 25 percent, light 48 to 58 percent, wake 3 to 12 percent), ages 50 to 64 (deep 10 to 20 percent, REM 18 to 24 percent, light 50 to 62 percent, wake 5 to 15 percent), and age 65 and older (deep 7 to 17 percent, REM 16 to 23 percent, light 53 to 66 percent, wake 8 to 20 percent). Because finger PPG staging is noisier than lab polysomnography on deep sleep (de Zambotti et al. 2019), deviations are framed as outside typical range rather than clinical findings.

### Night Half Balance

Question: Is your deep sleep front loaded and REM back loaded across the night?

Source: `summary.nights` (`metrics.deep_first_half_pct`, `metrics.rem_first_half_pct`, `deep_pct`, `rem_pct`, `stages`).

Gate: 3 staged primary nights with half night balance values (`CardState.gate("staged nights", have, 3)`).

Citation: Carskadon and Dement (2011), normal human sleep architecture in Principles and Practice of Sleep Medicine.

Method: Each night is split at the midpoint between sleep onset and final sleep. The engine reads `deep_first_half_pct` directly and derives `rem_second_half_pct = 100 - rem_first_half_pct`. Under normal homeostatic and circadian regulation, deep slow wave sleep concentrates in the first half (60 percent or higher) while REM episodes lengthen in the second half (60 percent or higher). The card also tracks combined restorative sleep share (`deep_pct + rem_pct`) and restorative minutes per night across up to 14 recent nights.

### Cycles and REM Latency

Question: Are you completing normal sleep cycles and reaching REM on time?

Source: `summary.nights` (`metrics.cycles`, `metrics.rem_latency_min`, `metrics.asleep_min`, `stages`, `in_bed_h`).

Gate: 3 staged primary nights with cycle metrics (`CardState.gate("staged nights", have, 3)`).

Citation: Carskadon and Dement (2011), normal human sleep; Boulos et al. (2019), normal adult polysomnography parameters.

Method: Ultradian sleep cycles count REM periods of at least 3 minutes merged across gaps shorter than 15 minutes. REM latency measures minutes from sleep onset to the first REM epoch. On nights with at least one cycle and measured asleep time, average cycle length is estimated as `asleep_min / cycles`. Nightly REM latency is plotted over the typical 70 to 120 minute range and cycle counts are compared against the 4 to 6 cycle adult norm. Values outside 70 to 120 minutes are reported neutrally as outside typical range.
