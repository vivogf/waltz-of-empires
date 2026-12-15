# Release build

How to build signed AAB and APK files and how to check them.
The step-by-step publishing plan for the maintainer is in `docs/RELEASE.md`.

## Signing key

The build reads `android/keystore.properties`. This file is not in git.
The template is `android/keystore.properties.example`.

It now names a **local test key** `~/.greatpowers-keys/test-upload.jks`.
It only serves to check the build. For publishing, replace it with your own upload key.

Without `keystore.properties` the build also passes, but the APK and AAB are unsigned.
This is how F-Droid builds and how the reproducibility check works.

## Build

```sh
cd android
./gradlew :androidApp:bundleRelease :androidApp:assembleRelease
```

Output:

- `android/androidApp/build/outputs/bundle/release/androidApp-release.aab`
- `android/androidApp/build/outputs/apk/release/androidApp-release.apk`

The build makes `core.aar` itself (task `bindCore`) if it is missing.
R8 is on: it shrinks and renames the code and removes unused resources.
Rename map: `android/androidApp/build/outputs/mapping/release/mapping.txt`.

## Release over a debug build

The maintainer's phone has a debug build. The debug key `~/.android/debug.keystore` signs it.
A release with another key does not install as an update, and uninstalling the app
deletes the saves.

The task below builds a release APK and signs it with the same debug key:

```sh
cd android
./gradlew :androidApp:assembleReleaseDebugSigned
```

At the end the task prints the APK path and the SHA-256 of the signing certificate:

- `android/androidApp/build/outputs/apk/releaseDebugSigned/androidApp-release-debugsigned.apk`
- `Signer SHA-256: 3c2d4fa0…788237` (example: each machine has its own debug key)

Install: `adb install -r <APK>`. The app updates in place, and the saves stay.
Since 2026-12-11 the applicationId is `com.waltzofempires`. The first install with the new id adds a second app
next to the old `io.github.ray.greatpowers`: the new one starts without saves, and old games stay in the old one.
Before you install, compare the APK signature with the signature of the app on the phone:

```sh
scripts/check-apk-signer.sh --device <serial> <APK>
```

The script reads the signature of the installed app (`pm path`, `adb pull`, `apksigner`) and compares them.
Exit code 0: the signatures match, `install -r` is safe. Exit code 1: the signatures differ, and `install -r` fails
(INSTALL_FAILED_UPDATE_INCOMPATIBLE); do not uninstall the app. A plain `assembleRelease` with
`keystore.properties` signs with the upload key, not the debug key: such an APK does not install over a debug
build. Test of the script: `scripts/test-check-apk-signer.sh`.

## Version

`versionCode = 1`, `versionName = "0.1.0"` in `android/androidApp/build.gradle.kts`.
Increase `versionCode` for each new release.

## Checks

```sh
BT=~/Library/Android/sdk/build-tools/36.0.0
APK=android/androidApp/build/outputs/apk/release/androidApp-release.apk
$BT/apksigner verify --print-certs -v $APK     # v2 signature, key certificate
bash scripts/check-16k.sh $APK                   # 16 KB pages, only arm64-v8a and x86_64
$BT/aapt2 dump permissions $APK                  # permissions
bash scripts/check-apk-legal.sh $APK             # name, art, fonts, licence texts, no DumbBot and no trackers (art check needs godip/ at the repo root)
bash scripts/check-third-party.sh                # THIRD_PARTY.md matches the dependencies
bash scripts/check-release-repro.sh              # two clean builds give the same APK
```

Results of the checks on commit `94085ce` are in the table below.

| Check | Result |
|---|---|
| Signature | v2, certificate `CN=Great Powers Local Test Upload Key`, SHA-256 `b316a8dc…4bd0a9` |
| AAB | `jarsigner -verify`: "jar verified", the same certificate |
| 16 KB | `zipalign -P 16` OK; every `.so` has LOAD Align 0x4000; the `.so` files are stored uncompressed |
| Architectures | only `arm64-v8a` and `x86_64` (in the APK and in the AAB) |
| Package | `io.github.ray.greatpowers`, versionCode 1, versionName 0.1.0, minSdk 24, targetSdk 36, not debuggable |
| Legal checks | `check-apk-legal.sh` and `check-third-party.sh`: all items PASS |

The table is the record of the check on `94085ce`. On 2026-12-11 the applicationId became `com.waltzofempires`: the APK package is now `com.waltzofempires`.

## Permissions

`aapt2 dump permissions` shows only one permission:

| Permission | Why |
|---|---|
| `com.waltzofempires.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` (the name starts with the applicationId) | The AndroidX Core library adds it. It protects the app's internal broadcast receivers from other apps. The user does not see it, and it gives no access to data or to the network. |

There is no `INTERNET` permission: the app works without a network.

## Device checks

| Device | What we did | Result |
|---|---|---|
| Emulator `emulator-5582` (Android 16, 16 KB pages) | Clean install, France against normal bots, spring and autumn 1901, kill the app, "Continue" | Installs without errors, the map is visible, turns run, the state after "Continue" is the same |
| Emulator `emulator-5582` | England: London → North Sea, "Ready" | Autumn 1901, the fleet is in the North Sea |
| Emulator `emulator-5582` | Every screen from the home screen by taps only, "Back" from each one | Each screen opens, "Back" goes one step back |
| OPPO A17 | Clean install, England against hard bots until spring 1902, kill, "Continue", "Authors" | Everything works; turn times: 10.7 s, 17.2 s and 8.9 s |

### S8: one screen (commit `ee24931`, 2026-11-07)

Release APK with the new interface: 24 297 996 bytes, sha256 `9f26b742…aae9a3`, the same signature.
The checks `check-16k.sh`, `check-apk-legal.sh`, `check-third-party.sh` and `check-release-repro.sh` passed.
The list of build libraries (`releaseRuntimeClasspath`) did not change since S7.

| Device | What we did | Result |
|---|---|---|
| Emulator `emulator-5582` (16 KB pages) | `release_turn`, `release_navigation`, `release_oppo_verify`, `release_oppo_s8` | All four flows passed |
| Emulator `emulator-5582` | Store screenshots, `store_screenshots.yaml`, en-US and ru | 6 screenshots of 2400×1080 each in `fastlane/` |
| OPPO A17 | Update with `adb install -r` over S7 without uninstalling; `release_oppo_s8.yaml` | The S7 saves are visible and open; London → North Sea through the arc, autumn 1901; the "Orders" sheet, the menu and "Settings" close with "Back" |

On the OPPO the first run of the flow broke off: the Maestro service on the phone stopped responding
during a screenshot. The app did not crash. The second run passed in full.

The device logs have no crashes (`FATAL EXCEPTION`, `ClassNotFoundException`,
`UnsatisfiedLinkError`, `ANR`).

Maestro flows: `android/maestro/release/`.

## App icon

The icon is drawn for the project: a compass rose in a ring on a dark blue background with a grid.
The vectors are in `android/androidApp/src/main/res/drawable/ic_launcher_*.xml`.
A script makes the 512×512 PNG for the stores from the same vectors:

```sh
uv run --no-project --python 3.13 scripts/export_launcher_icon.py
```
