# Open Health

Your health data, on your own devices.

A local web dashboard alongside native Android and iOS clients for Oura Ring: sleep, activity, heart rate, HRV, genetics, and long term trends. Built with Rust, Kotlin Jetpack Compose, and SwiftUI, with direct Bluetooth sync and zero Oura Cloud dependency.

<p align="center">
  <img src="docs/screenshots/overview.png" width="32%" alt="Daily overview with sleep, activity and vital trends" />
  <img src="docs/screenshots/sleep.png" width="32%" alt="Sleep report with sleep stages and overnight signals" />
  <img src="docs/screenshots/activity.png" width="32%" alt="Activity report with movement, steps and workouts" />
</p>

<p align="center"><sub>iOS overview, sleep, and activity · Real data from a Ring 5, July 2026</sub></p>

The local web hub and Android DNA Lab also pair biometric telemetry with local blood reports and a 113 trait, 8 composite panel DNA catalog (`dna/catalog.json`) plus on demand EBI PGS Catalog scoring. Ring communication and portable algorithms are powered by [open_oura](https://github.com/Th0rgal/open_oura).

## Get started

Android: see [apps/android/README.md](apps/android/README.md) for the signed `lite` build pipeline (`build_apk.sh`), customizable 128 widget Dashboard with 10 built in and custom presets, 8 zero leakage Data domains (114 research backed cards including DNA Lab), and homelab sync setup.

iOS: [Build with Xcode](apps/ios/TESTFLIGHT.md) or [Xcode Cloud](apps/ios/XCODE_CLOUD.md).

Web: run locally, then open [localhost:8090](http://127.0.0.1:8090):

```sh
cargo run --release -p oura-cli -- dashboard
```

[Android guide](apps/android/README.md) · [Dashboard guide](dashboard/README.md) · [Algorithms](docs/algorithms/README.md) · [Architecture](docs/clients-web-and-ios.md) · [macOS setup](docs/macos-setup.md)

MIT licensed. See [LICENSE](LICENSE).
