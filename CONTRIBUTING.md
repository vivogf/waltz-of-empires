# Contributing

Thank you for helping. Bug reports, fixes, maps and translations are welcome.
Open an issue on GitHub or email waltz_of_empires@proton.me.

## Licence

Waltz of Empires is licensed under GPL-3.0-only. By sending a contribution, you agree that it is
licensed under GPL-3.0-only too. Add only code and data that you wrote yourself or that come
under a licence compatible with GPL-3.0-only. Name the source and licence of third-party
material in [THIRD_PARTY.md](THIRD_PARTY.md).

## Build and test

The requirements are in [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).

```sh
. scripts/env.sh                 # Java and Android paths (on Linux set JAVA_HOME and ANDROID_HOME first)
bash scripts/bind-core.sh        # build the Go core into android/androidApp/libs/core.aar
cd core && go test ./...         # rules, bots and saves
cd mapgen && uv run pytest -q    # map pipeline
cd android && ./gradlew :androidApp:assembleDebug
cd android && ./gradlew :shared:jvmTest :androidApp:testDebugUnitTest
```

Run each `cd` line from the repository root. Other checks are listed in
[docs/DEVELOPMENT.md](docs/DEVELOPMENT.md#tests).

## Two rules

1. **The name.** The word "Diplomacy" must not appear in the app name, the launcher label, the
   icon or screen titles. It is a trademark of Hasbro, Inc. It may appear only in the
   "inspired by" disclaimer and in licence credits.
2. **Clean room.** Do not copy code, data or text from non-free Diplomacy bots or adjudicators.
   Write bot and rules code from the published game rules and the free sources listed in
   THIRD_PARTY.md only.

## Security

Report vulnerabilities privately, as described in [SECURITY.md](SECURITY.md).
