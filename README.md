![Waltz of Empires](fastlane/metadata/android/en-US/images/featureGraphic.png)

# Waltz of Empires

[Русская версия](README.ru.md)

Waltz of Empires is a turn-based strategy game for Android about the seven great powers of Europe.
You play one power, bots play the others. The game runs fully offline.
Every turn all players write their orders at the same time: move, hold, support, convoy, retreat,
build or disband. Then all orders resolve together. There is no luck: only good plans and
well-timed alliances win.

## In the game

| ![Home](fastlane/metadata/android/en-US/images/phoneScreenshots/5.png)<br>Home | ![New game](fastlane/metadata/android/en-US/images/phoneScreenshots/6.png)<br>New game |
| :---: | :---: |
| ![Choose an order](fastlane/metadata/android/en-US/images/phoneScreenshots/2.png)<br>Choose an order | ![Review orders](fastlane/metadata/android/en-US/images/phoneScreenshots/4.png)<br>Review orders |

## Maps and starting positions

The release includes classic Europe and two duels. Select a map to enlarge it.

| [![Classical](docs/gallery/classical.webp)](docs/gallery/classical.webp)<br>Classical | [![France vs Austria](docs/gallery/classical-fva.webp)](docs/gallery/classical-fva.webp)<br>France vs Austria | [![Germany vs Italy](docs/gallery/classical-gvi.webp)](docs/gallery/classical-gvi.webp)<br>Germany vs Italy |
| :---: | :---: | :---: |

### Nine more maps in debug builds only

| [![Cold War](docs/gallery/coldwar.webp)](docs/gallery/coldwar.webp)<br>Cold War | [![Ancient Mediterranean](docs/gallery/ancientmediterranean.webp)](docs/gallery/ancientmediterranean.webp)<br>Ancient Mediterranean | [![Fall of the American Empire · Civil War](docs/gallery/civilwar.webp)](docs/gallery/civilwar.webp)<br>American Civil War |
| :---: | :---: | :---: |
| [![World War II](docs/gallery/wwii.webp)](docs/gallery/wwii.webp)<br>World War II | [![South America (4 players)](docs/gallery/southamerica4.webp)](docs/gallery/southamerica4.webp)<br>South America (4 players) | [![North Sea Wars](docs/gallery/northseawars.webp)](docs/gallery/northseawars.webp)<br>North Sea Wars |
| [![843: Treaty of Verdun](docs/gallery/treatyofverdun.webp)](docs/gallery/treatyofverdun.webp)<br>843: Treaty of Verdun | [![Hundred](docs/gallery/hundred.webp)](docs/gallery/hundred.webp)<br>Hundred | [![Atlantic Colonies](docs/gallery/atlanticcolonies.webp)](docs/gallery/atlanticcolonies.webp)<br>Atlantic Colonies |

In Civil War, players place their first units in the opening build phase.

## Features

- Bots on three levels: easy, normal and hard.
- A map drawn for the game: terrain up close, a paper map from afar, smooth zoom up to 4x.
- The map fills the whole screen; menus and orders are glass cards over it.
- Tap a unit: an arc of buttons offers only its legal orders, and the targets glow on the map.
- Turn animation: moves, bounces, dislodgements, builds and new owners of supply centres.
  You can skip it.
- Autosave after every phase, a list of saved games and Continue.
- A short tutorial on a small map.
- Text size setting, colour-blind patterns for every power, TalkBack labels.
- English and Russian. Landscape orientation only.

No ads, no in-app purchases, no tracking. The app does not request network access.

## Install

- **F-Droid:** planned. The build recipe is in [`fdroid/`](fdroid/).
- **From source:** see below.

## Build from source

You need Go 1.27.3, JDK 21, the Android SDK and NDK r28c (`28.2.13676358`).
The full list, tests and project layout are in [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md).

```sh
git clone https://github.com/vivogf/waltz-of-empires.git   # get the source
cd waltz-of-empires
. scripts/env.sh                 # Java and Android paths (macOS; on Linux set JAVA_HOME and ANDROID_HOME first)
bash scripts/bind-core.sh        # build the Go core into android/androidApp/libs/core.aar
cd android && ./gradlew :androidApp:assembleDebug
```

The APK appears in `android/androidApp/build/outputs/apk/debug/`.

## How it is built

| Part | What it does |
|---|---|
| [`core/`](core/) | Go engine: rules (through godip), bots, saves. JSON in, JSON out. |
| [`android/`](android/) | The app: Compose Multiplatform UI and the bridge to the core. |
| [`mapgen/`](mapgen/) | Python pipeline that draws the map art from public-domain geodata. |
| [`third_party/godip/`](third_party/godip/) | Vendored copy of the godip rules engine. |

## License

Waltz of Empires is free software under the GNU General Public License, version 3 only
(GPL-3.0-only). The full text is in [LICENSE](LICENSE).

Two parts come from vDiplomacy and stay under the GNU Affero General Public License, version 3
or any later version (AGPL-3.0-or-later): the generated map graphs in
[`core/variants/gen/`](core/variants/gen/) and the test fixtures in
[`core/cmd/vdipconv/testdata/`](core/cmd/vdipconv/testdata/). The full text is in
[LICENSES/AGPL-3.0-or-later.txt](LICENSES/AGPL-3.0-or-later.txt). The app combines them with the
GPL-3.0-only code, as GPLv3 section 13 allows, and is distributed under GPL-3.0-only together with
AGPL-3.0-or-later for those parts. The extra AGPL terms cover users who interact with the program
over a network; the app runs offline and offers no network service.

## Credits

- Rules engine: [godip](https://github.com/zond/godip) by Martin Bruse and contributors (GPL-3.0).
- Map graphs of several variants: converted from
  [vDiplomacy](https://github.com/Sleepcap/vDiplomacy) (AGPL-3.0-or-later); the map authors are listed
  in THIRD_PARTY.md and on the Authors & Licenses screen of the app.
- Geography: Natural Earth and NOAA ETOPO 2022 (public domain).
- Font: EB Garamond (SIL Open Font License 1.1).

Every component, data set and font, with its version, licence and source, is in
[THIRD_PARTY.md](THIRD_PARTY.md).

## Contact

Questions, bug reports and feedback: waltz_of_empires@proton.me. You can also open an issue on GitHub.
Security problems: see [SECURITY.md](SECURITY.md).

## Trademark

Waltz of Empires is inspired by the classic board game Diplomacy®, not affiliated with, endorsed or sponsored by Hasbro, Inc. or Avalon Hill. Diplomacy is a trademark of Hasbro, Inc.
