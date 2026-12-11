# Development

How to build, test and change Waltz of Empires. Back to the [README](../README.md).
Run all commands from the repository root unless a step says otherwise.

## Requirements

The project builds on macOS (Apple Silicon). The F-Droid recipe builds it on Linux x86_64.

| Tool | Version |
|---|---|
| Go | 1.27.3 |
| JDK | 21 (on a Mac with Homebrew: `/opt/homebrew/opt/openjdk@21`) |
| Android SDK | build-tools 36.0.0, platform 37 (Gradle downloads it) |
| Android NDK | `28.2.13676358` (r28c) |
| Python and uv | Python 3.13 through `uv` (only for `mapgen/`) |
| Maestro | 2.11 (only for the emulator scenarios) |

You do not need to install gomobile or gobind. They are pinned in `core/go.mod` (`tool` directives),
and the core build script installs them into `core/bin`. Do not run `gomobile init`.

[`scripts/env.sh`](../scripts/env.sh) sets the environment for a shell (JDK, SDK, NDK, `GOTOOLCHAIN=local`,
`GOFLAGS=-buildvcs=false`). Source it, do not run it. Change the paths if your tools live elsewhere.

```sh
. scripts/env.sh
```

Gradle reads the SDK path from `ANDROID_HOME` or from `android/local.properties`
(`sdk.dir=…`; the file is not in git).

## Build

1. The Go core (`android/androidApp/libs/core.aar`, not in git):
   ```sh
   bash scripts/bind-core.sh
   ```
   Gradle also builds it (task `:androidApp:bindCore`) when the file is missing or the core code is newer.
2. Debug APK:
   ```sh
   cd android && ./gradlew :androidApp:assembleDebug
   ```
   Output: `android/androidApp/build/outputs/apk/debug/androidApp-debug.apk`.
3. Release AAB and APK:
   ```sh
   cd android && ./gradlew :androidApp:bundleRelease :androidApp:assembleRelease
   ```
   Signing reads `android/keystore.properties` (template: [`android/keystore.properties.example`](../android/keystore.properties.example)).
   Without that file the build still passes, but the AAB and APK are unsigned. This is how F-Droid builds.
   Outputs: `android/androidApp/build/outputs/bundle/release/` and `android/androidApp/build/outputs/apk/release/`.
   Details: [docs/release-build.md](release-build.md).
4. Maps (only when you change a map; the generated maps are already in the repository):
   ```sh
   cd mapgen && uv run mapgen build classical
   ```

## Tests

| What | Command |
|---|---|
| Core | `cd core && go test ./...` |
| Bot bench | `cd bots && go test ./...` |
| Map pipeline | `cd mapgen && uv run pytest -q` |
| UI and bridge (JVM) | `cd android && ./gradlew :shared:jvmTest :androidApp:testDebugUnitTest` |
| Android lint | `cd android && ./gradlew :androidApp:lintDebug` |
| Instrumented tests | `cd android && ./gradlew :androidApp:connectedDebugAndroidTest` |
| Maestro scenarios | `maestro --device <serial> test android/maestro/<scenario>.yaml` (list: [android/maestro/README.md](../android/maestro/README.md)) |
| 16 KB page alignment | `bash scripts/check-16k.sh <apk or aar>` |
| Licences | `bash scripts/check-third-party.sh` and `bash scripts/check-apk-legal.sh <apk>` |
| Release reproducibility | `bash scripts/check-release-repro.sh` |
| F-Droid recipe in Docker (about 12 min) | `bash scripts/fdroid-local-build.sh` |

Run `. scripts/env.sh` before `go test`.

Warning: `connectedDebugAndroidTest` uninstalls the app from the device after the run, together with
its data, including saved games. Run it on an emulator, not on a phone with games you want to keep.

## Project structure

| Folder | Contents |
|---|---|
| [`core/`](../core/) | Go engine: rules (through godip), bots, saves. It gives Android functions that take and return JSON. Details: [core/README.md](../core/README.md) |
| [`third_party/godip/`](../third_party/godip/) | Vendored copy of the godip rules engine (GPL-3.0) at commit `cd24442`, art removed. Do not edit it; refresh it with `scripts/vendor-godip.sh` |
| [`android/`](../android/) | The app: `:shared` (Compose Multiplatform UI), `:androidApp` (bridge to the core, APK build), `:benchmark` (speed measurements) |
| [`mapgen/`](../mapgen/) | Python map pipeline: province outlines, adjacency checks, terrain and paper-map tiles |
| [`bots/`](../bots/) | Research bench that measures bot strength. Not part of the app |
| [`scripts/`](../scripts/) | Core build, 16 KB, licence and reproducibility checks |
| [`fdroid/`](../fdroid/) | F-Droid build recipe |
| [`fastlane/`](../fastlane/) | Store texts, icon and screenshots (en-US and ru) |
| [`docs/`](./) | Reports and how-tos, mostly in Russian |

## Maps and variants

- The registry of all maps is [`core/variants/registry.go`](../core/variants/registry.go): 12 playable
  maps plus a small tutorial map. Each entry has the names and rules in English and Russian, the
  authors and the attribution. A core test keeps the map table in [THIRD_PARTY.md](../THIRD_PARTY.md)
  equal to it.
- Some maps ship as godip variants. Five maps (`civilwar`, `wwii`, `southamerica4`, `treatyofverdun`,
  `atlanticcolonies`) are converted from pinned vDiplomacy files by `core/cmd/vdipconv` into
  `core/variants/gen/<id>/`. See [core/cmd/vdipconv/README.md](../core/cmd/vdipconv/README.md).
- The map art (`map.json` and the tiles) lives in
  `android/shared/src/commonMain/composeResources/files/maps/<variant>/`. `mapgen` generates it from
  public-domain Natural Earth and NOAA ETOPO data; downloads and checksums are in
  [mapgen/data-sources.md](../mapgen/data-sources.md). The map specs are in `mapgen/maps/<variant>/`.
- No image comes from godip, vDiplomacy or any other game. Keep it that way: new art must be drawn
  by `mapgen` or in Compose code.
- Russian province names exist only for the classical map and the tutorial. Other maps show English
  province names in the Russian UI.
- Supply centres needed to win: classical 18, civilwar 34, wwii 45.
- The trademarked name of the original board game must not appear in the app name, titles or
  headings. It appears only in the trademark disclaimer (READMEs, store descriptions, Authors &
  Licenses screen).

## Third-party components

[THIRD_PARTY.md](../THIRD_PARTY.md) lists every component, data set and font with its licence.
When you add a dependency, add a row there and run `bash scripts/check-third-party.sh`.

## More documentation

Most of these files are in Russian; release-build.md, reproducibility.md and core/README.md are in English
(so is android/maestro/README.md).

| Topic | File |
|---|---|
| Release steps (name, keys, stores, F-Droid) | [docs/RELEASE.md](RELEASE.md) |
| Release build and its checks | [docs/release-build.md](release-build.md) |
| Build reproducibility | [docs/reproducibility.md](reproducibility.md) |
| Speed and APK size | [docs/perf/README.md](perf/README.md), [docs/perf/apk-size.md](perf/apk-size.md) |
| Province labels | [docs/perf/map-labels.md](perf/map-labels.md) |
| Turn animation | [docs/s3-animation.md](s3-animation.md) |
| Bot strength: plan and results | [docs/bot-prereg.md](bot-prereg.md), [docs/bot-results-normal.md](bot-results-normal.md), [docs/bot-results-hard.md](bot-results-hard.md) |
| Map balance | [docs/maps-balance.md](maps-balance.md) |
| Core API and save format | [core/README.md](../core/README.md) |
