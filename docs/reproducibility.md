# Build reproducibility

This file records how to check that two builds from one commit give the same code.

## Result

Checked on commit `94085ce` (2026-11-06, macOS, Apple Silicon).

| What we compared | Build 1 | Build 2 | Match |
|---|---|---|---|
| Folder | `/tmp/gp-repro-1` | `/tmp/gp-repro-2/second-checkout` | — |
| Whole unsigned APK, sha256 | `a69d2d07…78c1b1` | `a69d2d07…78c1b1` | yes, byte for byte |
| Entries in the APK | 1007 | 1007 | yes |
| `classes.dex` | `682eb80605b68ef6…` | `682eb80605b68ef6…` | yes |
| `lib/arm64-v8a/libgojni.so` | `f0b9d64e95e08012…` | `f0b9d64e95e08012…` | yes |
| `lib/x86_64/libgojni.so` | `75b289456dc7312a…` | `75b289456dc7312a…` | yes |
| Other entries (resources, tiles, manifest) | | | all matched, 0 differences |

Each build took 47 seconds.

Second check with the fixed script: commit `9cd8648`, 2026-11-06.
Both unsigned APKs matched byte for byte again: sha256 `a69d2d07…78c1b1`, 1007 entries,
0 differences, exit code 0. The builds took 52 and 50 seconds.

S8 check (the new "one screen" interface): commit `ee24931`, 2026-11-07.
Both unsigned APKs matched byte for byte: sha256 `6bbbb5f7…48949d`, 1007 entries,
0 differences, exit code 0. The builds took 78 and 88 seconds.

## How to check

```sh
bash scripts/check-release-repro.sh            # commit HEAD
bash scripts/check-release-repro.sh <commit>   # any commit
```

The script does this:

1. Creates two clean copies of the repository (`git worktree`) in different folders.
2. The copies have no `keystore.properties`, no `core.aar` and no old builds.
3. Builds `./gradlew --no-build-cache --rerun-tasks :androidApp:assembleRelease`.
   Each build gets its own empty Go cache (`GOCACHE`).
4. Without `keystore.properties` the build writes an unsigned APK.
5. Computes the sha256 of both whole APKs and the sha256 of each entry inside.
6. Deletes both copies.

The hash tables and the build logs are in `/tmp/gp-repro-out/`.
The script exits with code 0 only if both unsigned APKs match byte for byte.
If the APK sha256 values differ, the script exits with code 1.
Then it prints the names of the differing entries and their hashes.
The list of names is in `/tmp/gp-repro-out/differing-entries.txt`.
An entry that exists in only one APK also counts as a difference.

Two checks do not run at the same time: the copy folders are fixed.
The lock `/tmp/gp-repro.lock` makes the second check wait for the first.

Test of the comparison itself, without a build (about a second):

```sh
bash scripts/test-check-release-repro.sh
```

The test builds small fake APKs. Different APKs must give code 1 and the entry names;
identical ones must give code 0.

Signed APKs and AABs cannot be compared: each key gives its own signature.

## What we had to fix

Before, `core.aar` depended on the folder that holds the repository.
Two builds from different folders gave different `libgojni.so` files (a 32-byte difference on arm64).

Cause: gomobile writes the full paths to `core/` and to `third_party/godip` into its own `go.mod` file.
Go embeds these paths in the module information inside `libgojni.so`.
The `-trimpath` flag does not remove these paths.

The fix is in `scripts/bind-core.sh`: gomobile now works through a fixed link
`/tmp/greatpowers-bind/root` that points to the repository.
The library gets the link path, which is the same for any folder.
The lock `/tmp/greatpowers-bind/lock` stops two builds from changing the link at the same time.

Check of the core only: `bash scripts/check-core-aar-paths.sh` (two folders, the AARs are equal byte for byte).

## Caveats

- **macOS and Linux give different `libgojni.so` files.** The NDK on macOS and on Linux builds
  native code a little differently. So the F-Droid build (Linux) does not match a Mac build
  byte for byte. For real reproducibility in F-Droid, compare two
  Linux builds.
- The tool versions must be the same: Go 1.27.3, gomobile from `core/go.mod`,
  NDK 28.2.13676358, JDK 21, build-tools 36.0.0, Gradle 9.7.0, AGP 9.3.1.
- F-Droid signs the first F-Droid release with its own key.
