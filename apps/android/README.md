# Open Health Android Client (`md.thomas.openoura.lite`)

Native Kotlin and Jetpack Compose Android client built on the shared `oura-core` Rust UniFFI library. This fork (`mariobx/open_health`) runs the model free `lite` flavor with direct Oura Ring 5 Bluetooth Low Energy sync, private homelab hub mirroring, US Imperial units across every screen, an independent trend and biomedical research suite, and an offline cached DNA Lab.

See [`GOAL.md`](GOAL.md) for the original upstream product goal and [`../../docs/clients.md`](../../docs/clients.md) for the cross client parity map.

## Navigation and user interface

The app opens to a persistent 3 tab Quiet Ink bottom bar:

1. Data (left): 2 column square tile hub (`DataHubScreen.kt`) with live status badges opening Trends, Aggregations, Research Lab, DNA Lab, All Days, and Sleep Debt.
2. Dashboard (center, default on launch): daily vitals, overnight sleep, activity summary, and a live data stream bar (`DataStreamBar` in `RootScreen.kt`) that pulses during active Bluetooth transfers and displays the latest heart rate reading, total stored events, sync timestamp, and homelab push state while idle. On Day 1 before the first overnight sleep record exists, the Heart Rate tile falls back to live daytime readings.
3. Settings (right): unified `SettingsHubScreen` combining Sync and Hub controls (`SyncScreen.kt`) with the US Imperial Profile and Health Connect editor (`ProfileScreen` in `Screens.kt`).

Every visual screen renders US Imperial units (`°F`, `±°F`, `ft/in`, `lbs`, `mi`, `cal`) via `Units.kt`, while SQLite (`oura.db`) and `profile.json` remain strictly SI so Rust and cross client analytics never drift.

## Analytics, Research Lab, and DNA Lab

All chart and statistical logic is separated into pure JVM testable Kotlin engines with explicit provenance and minimum sample guards:

1. Evidence bounded Trend Engine (`md.thomas.openoura.trends`): canonical `DailyPoint` provenance tracking, strict null omission, positive only HRV filtering, inclusive `1..100` score validation, post onset awake minutes to seconds conversion, selectable multi record daily sleep reduction (`OVERLAP_MERGED_SUM` or `MAIN_SESSION_ONLY`), causal rolling personal median baselines (`[d - W, d - 1]` excluding the current day) with MAD and zero spread guards, `P25/P75` reference bands, gap preserving Catmull-Rom cubic Bezier curves (`intensity` clamped to `0.05..1.0`), exact IEEE-754 float32 multiplication plus integer truncation sleep regularity display conversion, 3 non weighted recovery contributor groups, and decoupled direction versus assessment discovery markers.
2. Aggregations (`md.thomas.openoura.aggregations`): live Ring 5 sensor stream breakdown, hourly daytime heart rate whisker and IQR chart, 24 hour circadian activity clock with intensity zones and rolling 7 day miles and calories, Monday to Sunday weekday rhythm (`Steps`, `Miles`, `Sleep`, `HRV`), cross midnight sleep timing bars, autonomic quadrant (`RHR` vs `HRV`), US Imperial thermal drift (`±°F`), and Pearson `r` / Spearman `ρ` cross metric correlations gated at `n >= 5`.
3. Research Lab (`ResearchMetricsEngine.kt`, `ResearchCharts.kt`): 7 peer reviewed biomarker models running locally on raw Ring 5 SQLite telemetry and longitudinal history. Includes beat to beat HRV with Poincare `SD1`/`SD2` and Baevsky Stress Index (Task Force 1996, decoded from raw `tag 128` `ibi_ms`), continuous raw skin temperature in `°F` (`tags 70` and `105`), ring battery millivolts and daily drain forecast (`tag 97`), Plews `ln(RMSSD)` and `HRV CV%` Smallest Worthwhile Change corridor (Plews 2013), Gabbett EWMA Acute:Chronic Workload Ratio (Gabbett 2016), Refinetti 24 hour Cosinor fit with Van Someren Interdaily Stability (`IS`) and Intradaily Variability (`IV`), and Phillips Sleep Regularity Index (`SRI`) with Wittmann Social Jetlag.
4. DNA Lab (`md.thomas.openoura.dna`): pulls the evaluated trait and polygenic score report from your private homelab `oura-dna` endpoint over Basic Auth + `X-Oura-Dash: 1` and stores it privately in `dna-cache.json` for instant offline loading. Pairs with the expanded 113 trait, 8 composite panel `dna/catalog.json`, synthesizes APOE (`rs429358` + `rs7412`) and MTHFR (`rs1801133` + `rs1801131`) compound interpretations locally, supports live rsID and `chrom:pos` lookup across the full genome VCF on your hub, and can trigger on demand EBI PGS Catalog score downloads (`^PGS\d{6}$`) on the hub without uploading personal DNA externally.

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
2. Runs all 133 JVM unit tests across 14 suites (`:app:testLiteDebugUnitTest`) and assembles the signed `:app:assembleLiteRelease` APK.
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
