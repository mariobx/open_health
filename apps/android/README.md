# Open Health Android Client (`md.thomas.openoura.lite`)

Native Kotlin and Jetpack Compose Android client built on the shared `oura-core` Rust UniFFI library. This fork (`mariobx/open_health`) runs the model free `lite` flavor with direct Oura Ring 5 Bluetooth Low Energy sync, private homelab hub mirroring, US Imperial units across every screen, an 8 domain zero leakage Data tab architecture (114 research backed cards total including DNA Lab), an independent trend engine, and an offline cached genetics suite.

See [`GOAL.md`](GOAL.md) for the original upstream product goal and [`../../docs/clients.md`](../../docs/clients.md) for the cross client parity map.

## Navigation and user interface

The app opens to a persistent 3 tab Quiet Ink bottom bar:

1. Data (left): 2 column square tile hub (`DataHubScreen.kt`) with 8 strictly partitioned domain tiles (`Heart`, `Sleep`, `Activity`, `Recovery`, `Body`, `Rhythm`, `Links`, and `Ring & Data`) alongside `Trends`, `DNA Lab`, and `All Days`.
2. Dashboard (center, default on launch): customizable widget board (`RootScreen.kt`, `cards/dashboard/`, [dashboard.md](docs/cards/dashboard.md)) with a live data stream bar (`DataStreamBar`), one tap preset switcher strip (10 curated built in presets plus unlimited custom presets saved locally in `dashboard-presets.json`), and a Preset & Widget Editor (`DashboardEditorScreen.kt`) letting you search, filter (`Live now` and 11 groups), pin, remove, and reorder any of the 128 widgets from Overview, all 8 Data domains, Trends, and DNA Lab.
3. Settings (right): unified `SettingsHubScreen` combining Sync and Hub controls (`SyncScreen.kt`) with the US Imperial Profile and Health Connect editor (`ProfileScreen` in `Screens.kt`).

Every visual screen renders US Imperial units (`°F`, `±°F`, `ft/in`, `lbs`, `mi`, `cal`) via `Units.kt`, while SQLite (`oura.db`) and `profile.json` remain strictly SI so Rust and cross client analytics never drift.

## Zero leakage Data tab domains (114 cards)

Every card uses the shared `DomainCard` frame (`cards/core/CardKit.kt`) with a single plain English question, an honest `CardState` minimum sample gate (`Ready` or `NeedsData` progress bar), live tappable citation badges (`CitationRegistry.kt`, [citations.md](docs/cards/citations.md), covering `119` verified direct PDF, arXiv, PMC open access, Wikipedia `W`, and PubMed links automatically on every card), and a collapsible details panel listing its data source, calculation method, and full clickable references. Detailed per card documentation lives under `apps/android/docs/cards/`:

1. Heart (`cards/heart/`, 14 cards, [heart.md](docs/cards/heart.md)): cardiac physiology only. Live heart rate, hourly whisker range, daytime HR spread, Tanaka/Karvonen heart rate zones, Task Force 1996 time domain HRV (`SDNN`, `RMSSD`, `pNN50`, `HTI`, `TINN`), Poincare `SD1`/`SD2` and Baevsky Stress Index, uneven timestamp Lomb-Scargle `LF`/`HF` spectrum, Peng 1995 fractal DFA alpha1, Bauer 2006 PRSA vagal braking (`DC`/`AC`), resting HR vs NHANES norms, nocturnal HR dip, nocturnal HR trajectory curve, FRIEND `VO2max` percentile, and arterial PWV vascular age.
2. Sleep (`cards/sleep/`, 13 cards, [sleep.md](docs/cards/sleep.md)): sleep duration, quality, continuity, and timing. Sleep vs personal need, rolling 14 day Sleep Debt, duration spread, daytime naps, cross midnight bed and wake bars, circular schedule consistency, Phillips 2017 Sleep Regularity Index (`SRI`), sleep efficiency, onset latency and WASO (reading `NightRow.metrics` from Rust with stage fallback), Swihart 2008 fragmentation, Ohayon 2004 age stratified sleep stage norms, first half deep vs second half REM ultradian split, and sleep cycles with REM latency.
3. Activity (`cards/activity/`, 13 cards, [activity.md](docs/cards/activity.md)): movement amount and intensity. Live tag 80 MET stream, live tag 71/107 motion, Stamatakis 2022 VILPA vigorous micro bursts, Tudor-Locke step tiers, distance in miles, energy and PAL ratio, step streaks and personal bests, MET intensity zones, WHO 2020 MVPA and IPAQ weekly goals, Rowlands 2019 cut point free MX peak intensity, Tremblay 2017 waking sitting bouts, active hours, and detected workouts.
4. Recovery (`cards/recovery/`, 11 cards, [recovery.md](docs/cards/recovery.md)): day over day readiness decisions and workload balance. Transparent Open Readiness estimate (explicitly labeled as an open weighted formula, not Oura's score), Plews 2013 `ln(RMSSD)` SWC corridor, Plews 2012 7 day `HRV CV%` stability, Buchheit 2014 causal RHR baseline shift, Kiviniemi 2007 autonomic quadrant, Gabbett 2016 EWMA `ACWR`, Foster 1998 training monotony and strain, Banister 1975 `CTL`/`ATL`/`TSB` fitness and form, Bourdon 2017 strain vs recovery balance, recovery streaks, and Stanley 2013 post load rebound speed.
5. Body (`cards/body/`, 13 cards, [body.md](docs/cards/body.md)): non cardiac body signals and anthropometrics. Live finger skin temp in `°F`, continuous raw thermal trace, Mason 2022 causal nightly temp deviation (`±°F`), thermal stability and 7 day slope, Krauchi 2007 overnight temp curve, Natarajan 2021 nocturnal respiratory rate (`NightRow.breathRate`) and stability, blood oxygen mean and low, Berry 2012 wearable O2 dip estimate, model free Symptom Radar (`Summary.activeSymptoms`), WHO BMI and Devine healthy weight range in `lbs`, Mifflin-St Jeor resting BMR and Mosteller BSA, and Boer/Watson/Deurenberg body compartments.
6. Rhythm (`cards/rhythm/`, 14 cards, [rhythm.md](docs/cards/rhythm.md)): clock and calendar timing patterns across metrics. 24 hour heart rate, activity, and skin temp clocks, Refinetti 2007 activity and HR cosinor fits, Cornelissen 2014 biphasic 12h Fourier rhythm, circadian phase alignment map, Van Someren 1999 `M10`/`L5`/Relative Amplitude and `IS`/`IV`, Batschelet 1981 daily peak drift, Roenneberg 2012 `MSFsc` chronotype, Wittmann/Jankowski `SJLsc` social jetlag, Monday to Sunday weekly rhythm, and weekday vs weekend contrast.
7. Links (`cards/links/`, 13 cards, [links.md](docs/cards/links.md)): strictly multi metric relationships. Benjamini-Hochberg 1995 FDR ranked strongest links, 8x8 Spearman correlation matrix heatmap, directional drivers (activity to recovery, activity to sleep, bedtime to recovery, sleep to next day activity, Karjalainen 1986 thermal cardiac coupling in `bpm/+1°F`), three N of 1 Hedges' `g` experiments with deterministic seeded 1,000 resample bootstrap 95% confidence intervals, two Day 1 live intraday coupling cards (`HR vs Motion`, `HR vs Temp`), and Lag 0 vs Lag 1 cross correlation explorer.
8. Ring & Data (`cards/ring/`, 12 cards, [ring.md](docs/cards/ring.md)): device health and data pipeline diagnostics. Plett 2015 battery drain forecast, charge cycle tracking, and SOC voltage curve, sensor stream breakdown, Orphanidou/Lipponen PPG optical signal quality and artifact rate, feature sessions, Troiano/Choi wear timeline and 14 day hourly coverage heatmap, local storage inventory, BLE sync cadence, IEEE 1139 RTC crystal clock drift, and hardware/firmware/self test diagnostics.
9. DNA Lab (`dna/`, 11 structured cards across 5 tabs, [dna.md](docs/cards/dna.md)): offline cached private genetics suite (`Overview`, `Panels`, `Scores`, `Traits`, `Lookup`) paired with the 113 trait, 8 composite panel `dna/catalog.json`. Includes genome call quality, 8 category balance matrix, CPIC pharmacogenomics diplotype synthesis (`CYP2C19`, `CYP2C9`, `NAT2`), nutrigenomics (`MTHFR`, `HFE`, folate, vitamin D, caffeine), athletic/recovery, sleep/circadian, cardiometabolic (`APOE`, lipids, T2D), neuro/stress (`COMT` Warrior/Worrier gauge), immune/oxidative, sensory/physical (`TAS2R38`, `MC1R`), composite and EBI PGS Catalog gauges, full 595k rsID lookup, and on demand PGS Catalog downloading on the hub.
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
2. Runs all 634 JVM unit tests (`:app:testLiteDebugUnitTest`) and assembles the signed `:app:assembleLiteRelease` APK.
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
