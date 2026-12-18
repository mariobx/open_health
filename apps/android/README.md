# Open Health Android Client (`md.thomas.openoura.lite`)

Native Kotlin and Jetpack Compose Android client built on the shared `oura-core` Rust UniFFI library. This fork (`mariobx/open_health`) runs the model free `lite` flavor with direct Oura Ring 5 Bluetooth Low Energy sync, private homelab hub mirroring, US Imperial units across every screen, a toggleable OLED Ring Dark mode alongside Classic Quiet Ink, an 8 domain zero leakage Data tab architecture (128 research backed cards total including DNA Lab), an independent trend engine with tap to expand all time graph zoom, and an offline cached genetics suite.

See [`GOAL.md`](GOAL.md) for the original upstream product goal and [`../../docs/clients.md`](../../docs/clients.md) for the cross client parity map.

## Navigation and user interface

The app ships with two fundamentally different interface modes controlled by an instant top bar toggle and a persistent 2 card Appearance picker in Settings (`UiModeStore.kt`, saved atomically in `ui-mode.json`):

1. Classic Quiet Ink mode (3 tab bottom bar): Data (left, 2 column domain hub), Dashboard (center, customizable widget board in `RootScreen.kt` with `DataStreamBar`, 12 built in presets including `Visual Studio` and `Oura Today` plus unlimited custom presets, and the 142 widget Preset & Widget Editor in `DashboardEditorScreen.kt`), and Settings (right, `SettingsHubScreen` combining Sync & Hub with Profile & Health Connect).
2. Ring Dark OLED mode (4 tab obsidian glass bar, `ui/ringdark/`): Today (midnight gradient hero, day switcher, 3 glowing radial score rings for Readiness, Sleep, and Activity tapping into `RingDarkPillarDetailScreen` with 4 tier Contributor Status Bars, contextual Daily Focus hero, scrubbable 24 hour heart rate and physiological state timeline, scrubbable Sleep Hypnogram with `+ HR` overlay, and 5 vital outlier strip), Vitals (Apple Vitals style baseline corridors, Symptom Radar, and your full 142 widget Preset Dashboard rendered natively in obsidian dark), My Health (long term health horizon bento, Trends quick strip, 8 luminous domain tiles, and All Days), and Settings.

Every visual screen renders US Imperial units (`°F`, `±°F`, `ft/in`, `lbs`, `mi`, `cal`) via `Units.kt`, while SQLite (`oura.db`) and `profile.json` remain strictly SI so Rust and cross client analytics never drift. Major time series cards and Trend widgets include a tap to expand `AllTimeGraphDialog` (`7D | 30D | 90D | 1Y | ALL`) with peak preserving downsampling across multi year history.

## Zero leakage Data tab domains (128 cards)

Every card uses the shared `DomainCard` frame (`cards/core/CardKit.kt`) with a single plain English question, an honest `CardState` minimum sample gate (`Ready` or `NeedsData` progress bar), live tappable citation badges (`CitationRegistry.kt`, [citations.md](docs/cards/citations.md), covering `138` verified direct PDF, arXiv, PMC open access, Wikipedia `W`, and PubMed links automatically on every card via `LocalCitationOpener`), and a collapsible details panel listing its data source, calculation method, and full clickable references. Detailed per card documentation lives under `apps/android/docs/cards/`:

1. Heart (`cards/heart/`, 16 cards, [heart.md](docs/cards/heart.md)): cardiac physiology only. Live heart rate, hourly whisker range, daytime HR spread, Tanaka/Karvonen heart rate zones, Task Force 1996 time domain HRV (`SDNN`, `RMSSD`, `pNN50`, `HTI`, `TINN`), Poincare `SD1`/`SD2` and Baevsky Stress Index, uneven timestamp Lomb-Scargle `LF`/`HF` spectrum, Peng 1995 fractal DFA alpha1, Bauer 2006 PRSA vagal braking (`DC`/`AC`), resting HR vs NHANES norms, nocturnal HR dip, nocturnal HR trajectory curve, overnight HRV horizon vs 14 night ghost envelope, dual band aerobic efficiency trend, FRIEND `VO2max` percentile, and arterial PWV vascular age.
2. Sleep (`cards/sleep/`, 16 cards, [sleep.md](docs/cards/sleep.md)): sleep duration, quality, continuity, and timing. Sleep vs personal need, rolling 14 day Sleep Debt, duration spread, daytime naps, cross midnight bed and wake bars, circular schedule consistency, Phillips 2017 Sleep Regularity Index (`SRI`), sleep efficiency, onset latency and WASO (reading `NightRow.metrics` from Rust with stage fallback), Swihart 2008 fragmentation, Ohayon 2004 age stratified sleep stage norms, first half deep vs second half REM ultradian split, sleep cycles with REM latency, multi night stacked sleep architecture streamgraph, 4 node Markov stage transition chord diagram, and overnight restlessness movement barcode.
3. Activity (`cards/activity/`, 14 cards, [activity.md](docs/cards/activity.md)): movement amount and intensity. Live tag 80 MET stream, live tag 71/107 motion, Stamatakis 2022 VILPA vigorous micro bursts, Day 1 live intraday cumulative movement pace cone, Tudor-Locke step tiers, distance in miles, energy and PAL ratio, step streaks and personal bests, MET intensity zones, WHO 2020 MVPA and IPAQ weekly goals, Rowlands 2019 cut point free MX peak intensity, Tremblay 2017 waking sitting bouts, active hours, and detected workouts.
4. Recovery (`cards/recovery/`, 14 cards, [recovery.md](docs/cards/recovery.md)): day over day readiness decisions and workload balance. Transparent Open Readiness estimate (explicitly labeled as an open weighted formula, not Oura's score), 6 axis Biometric Balance radar, Day 1 live 4 zone Daytime Restorative State river, 2D Training Zone Quadrant with 14 day comet trail, Plews 2013 `ln(RMSSD)` SWC corridor, Plews 2012 7 day `HRV CV%` stability, Buchheit 2014 causal RHR baseline shift, Kiviniemi 2007 autonomic quadrant, Gabbett 2016 EWMA `ACWR`, Foster 1998 training monotony and strain, Banister 1975 `CTL`/`ATL`/`TSB` fitness and form, Bourdon 2017 strain vs recovery balance, recovery streaks, and Stanley 2013 post load rebound speed.
5. Body (`cards/body/`, 13 cards, [body.md](docs/cards/body.md)): non cardiac body signals and anthropometrics. Live finger skin temp in `°F`, continuous raw thermal trace, Mason 2022 causal nightly temp deviation (`±°F`), thermal stability and 7 day slope, Krauchi 2007 overnight temp curve, Natarajan 2021 nocturnal respiratory rate (`NightRow.breathRate`) and stability, blood oxygen mean and low, Berry 2012 wearable O2 dip estimate, model free Symptom Radar (`Summary.activeSymptoms`), WHO BMI and Devine healthy weight range in `lbs`, Mifflin-St Jeor resting BMR and Mosteller BSA, and Boer/Watson/Deurenberg body compartments.
6. Rhythm (`cards/rhythm/`, 16 cards, [rhythm.md](docs/cards/rhythm.md)): clock and calendar timing patterns across metrics. 24 hour heart rate, activity, and skin temp clocks, Day 1 live 24 petal Nightingale polar energy rose clock, multi week GitHub style consistency calendar heatmap (`30D | 90D | ALL`), Refinetti 2007 activity and HR cosinor fits, Cornelissen 2014 biphasic 12h Fourier rhythm, circadian phase alignment map, Van Someren 1999 `M10`/`L5`/Relative Amplitude and `IS`/`IV`, Batschelet 1981 daily peak drift, Roenneberg 2012 `MSFsc` chronotype, Wittmann/Jankowski `SJLsc` social jetlag, Monday to Sunday weekly rhythm, and weekday vs weekend contrast.
7. Links (`cards/links/`, 15 cards, [links.md](docs/cards/links.md)): strictly multi metric relationships. Benjamini-Hochberg 1995 FDR ranked strongest links, 8x8 Spearman correlation matrix heatmap, directional drivers (activity to recovery, activity to sleep, bedtime to recovery, sleep to next day activity, Karjalainen 1986 thermal cardiac coupling in `bpm/+1°F`), three N of 1 Hedges' `g` experiments with deterministic seeded 1,000 resample bootstrap 95% confidence intervals, two Day 1 live intraday coupling cards (`HR vs Motion`, `HR vs Temp`), dual axis overnight Temp and HR divergence curve, non linear bedtime sweet spot arch, and Lag 0 vs Lag 1 cross correlation explorer.
8. Ring & Data (`cards/ring/`, 12 cards, [ring.md](docs/cards/ring.md)): device health and data pipeline diagnostics. Plett 2015 battery drain forecast, charge cycle tracking, and SOC voltage curve, sensor stream breakdown, Orphanidou/Lipponen PPG optical signal quality and artifact rate, feature sessions, Troiano/Choi wear timeline and 14 day hourly coverage heatmap, local storage inventory, BLE sync cadence, IEEE 1139 RTC crystal clock drift, and hardware/firmware/self test diagnostics.
9. DNA Lab (`dna/`, 12 structured cards across 5 tabs, [dna.md](docs/cards/dna.md)): offline cached private genetics suite (`Overview`, `Panels`, `Scores`, `Traits`, `Lookup`) paired with the 113 trait, 8 composite panel `dna/catalog.json` plus the Nature vs Nurture `DNA vs Ring Synergy` mirrored dumbbell spectrum (`cards/dna/DnaSynergyCard.kt`). Includes genome call quality, 8 category balance matrix, CPIC pharmacogenomics diplotype synthesis (`CYP2C19`, `CYP2C9`, `NAT2`), nutrigenomics (`MTHFR`, `HFE`, folate, vitamin D, caffeine), athletic/recovery, sleep/circadian, cardiometabolic (`APOE`, lipids, T2D), neuro/stress (`COMT` Warrior/Worrier gauge), immune/oxidative, sensory/physical (`TAS2R38`, `MC1R`), composite and EBI PGS Catalog gauges, full 595k rsID lookup, and on demand PGS Catalog downloading on the hub.
10. Evidence bounded Trend Engine (`trends/`): canonical `DailyPoint` provenance, strict null omission, positive HRV filtering, inclusive `1..100` score filtering, selectable daily sleep reduction, causal rolling personal median baselines with MAD guards, `P25/P75` bands, gap preserving Catmull-Rom cubic Bezier curves (`intensity` clamped to `0.05..1.0`), exact float32 truncation sleep regularity conversion, and decoupled direction vs assessment discovery markers.

## Homelab sync, authentication, and in app updates

`ManziSync.kt` connects the phone to your self hosted Open Health hub over HTTPS:

1. One tap ring auth key import (`GET /api/ring-key`), stored encrypted in Android Keystore AES/GCM without ever writing raw keys to logs or diagnostics.
2. Full SQLite snapshot pull (`GET /api/db/export`) validated against the 16 byte SQLite magic header and `PRAGMA integrity_check == "ok"`.
3. Manual and best effort automatic database push (`POST /api/db/import`) after completed Bluetooth syncs in `RingSyncWorker`, sending the `X-Oura-Dash: 1` CSRF guard header.
4. Optional HTTP Basic Auth (`Authorization: Basic ...`) with username and password stored encrypted via Android Keystore (`Crypto.kt`), matching Caddy's `argon2id` protection on the hub.
5. In app updater (`AppUpdater.kt`) checking `/app/version.json`, downloading `/app/OpenHealth.apk`, verifying the full SHA-256 digest before handing off to Android's package installer via `FileProvider`.

## Prerequisites

| Component | Requirement |
| :--- | :--- |
| Android SDK | Platform 36, Build-Tools 36.0.0, NDK `26.3.11579264` or `28.x` |
| JDK | JDK 21 (AGP does not run on JDK 25) |
| Rust | `rustup target add aarch64-linux-android` (plus `x86_64-linux-android` for emulators) |
| Signing config | Gitignored `apps/android/signing.properties` and release `.jks` keystore (or `OPENHEALTH_KEYSTORE_*` env vars) |

Point `apps/android/local.properties` at your SDK (`sdk.dir=/path/to/android-sdk`) or export `ANDROID_HOME`.

## One command signed build and verification

Use `build_apk.sh` to run the full release build and verification pipeline:

```bash
cd apps/android
./build_apk.sh
```

`build_apk.sh` performs these steps in order:

1. Cross compiles `crates/oura-core` for `aarch64-linux-android` when `app/src/main/jniLibs/arm64-v8a/liboura_core.so` is absent (or when `--rebuild-rust` is passed).
2. Runs all 739 JVM unit tests across 56 suites (`:app:testLiteDebugUnitTest`, including adversarial QA stress and 10 year scale tests) and assembles the signed `:app:assembleLiteRelease` APK.
3. Verifies the APK signature with `apksigner verify --print-certs` and confirms `lib/arm64-v8a/liboura_core.so` is packaged inside the archive.
4. Writes `dist/OpenHealth.apk` and `dist/version.json` (including `versionName`, `versionCode`, `sha256`, `sizeBytes`, and UTC build timestamp) ready to serve from your hub's `/app/` directory.

Run tests and Android lint directly at any time:

```bash
JAVA_HOME=/path/to/jdk21 ./gradlew --no-daemon :app:testLiteDebugUnitTest :app:lintLiteDebug
```

## Regenerating UniFFI bindings

The Rust workspace sets `strip = true` on `[profile.release]`, which removes the `UNIFFI_META_*` symbols that `uniffi-bindgen` reads. Whenever exported Rust UniFFI signatures in `crates/oura-core` change, build the host library with stripping disabled before generating Kotlin bindings:

```bash
CARGO_PROFILE_RELEASE_STRIP=none cargo build -p oura-core --lib --release
cargo run -p oura-core --bin uniffi-bindgen -- generate \
  --library target/release/liboura_core.so \
  --language kotlin \
  --out-dir apps/android/generated
```

When using UniFFI 0.28, check `SyncException.Storage` in `apps/android/generated/uniffi/oura_core/oura_core.kt`: rename its constructor property to `errorMessage` if it clashes with `Throwable.message` in Kotlin, while preserving the UniFFI wire format. Always verify that `app/src/main/jniLibs/arm64-v8a/liboura_core.so` and `generated/uniffi/oura_core/oura_core.kt` were built from the exact same `crates/oura-core` revision to avoid runtime `UniFFI API checksum mismatch` errors.

## Flavors and upstream toolchain notes

The `lite` flavor is model free and needs only the Rust core. The upstream `full` flavor adds optional on device TorchScript models (`spike/build_libtorch_android.sh` and `.ptl` assets under `app/src/main/assets/`, both gitignored).

For Linux `aarch64` build hosts running `android-env.sh`, the helper wraps the host `clang` and `lld` binaries around the NDK sysroot and merged compiler resource directory so Rust and CMake builds avoid slow `qemu` emulation of `linux-x86_64` NDK binaries.
