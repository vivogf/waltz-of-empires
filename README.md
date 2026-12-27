![Waltz of Empires](fastlane/metadata/android/en-US/images/featureGraphic.png)

# Waltz of Empires

[Русская версия](README.ru.md)

Waltz of Empires is a turn-based strategy game for Android about the seven great powers of Europe.
In the offline game, you lead one power and bots play the others.
Every turn all players write their orders at the same time: move, hold, support, convoy, retreat,
build or disband. Then all orders resolve together. There is no luck: only good plans and
well-timed alliances win.

## Closed Google Play test

Version 0.3.0 offers 14 offline scenarios and 12 online scenarios. Play solo against bots
without a connection. Open **Play online** to join a friend's game by invitation.
The server operator approves installations that can create invitation rooms.
The host starts with at least two people. Bots fill the empty seats and the invitation closes.
There is no public room list.

When the practice service is available, open **Play online** → **Practice match**.
You play England in Classical Europe. France is an automated partner.
Select **Start** when France is ready. Phases last five minutes. The practice room closes
30 minutes after creation. Open **Practice match** again to resume a match in progress.

The online game has encrypted group and private chat. Accept the chat rules before sending.
New rooms use a short code. The app remembers each player's first chat key and rejects later changes.
You can compare a player's 12-digit safety code outside the app. With a full invitation, the app
checks the first keys using a shared secret.
You can block another player in a game and report a player or a selected message.
See the [Android guide](docs/friends-android.md) and [privacy policy](PRIVACY.md).

## Screens from the offline game

| ![Choose your power](fastlane/metadata/android/en-US/images/phoneScreenshots/2.png)<br>Choose your power | ![Plan your move](fastlane/metadata/android/en-US/images/phoneScreenshots/1.png)<br>Plan your move |
| :---: | :---: |
| ![Sengoku in Japan](fastlane/metadata/android/en-US/images/phoneScreenshots/3.png)<br>Sengoku in Japan | ![Practice your first order](fastlane/metadata/android/en-US/images/phoneScreenshots/4.png)<br>Practice your first order |

## Maps and starting positions

The closed test includes classic Europe, two duels and the nine scenarios below.
Select a map to enlarge it.

| [![Classical](docs/gallery/classical.webp)](docs/gallery/classical.webp)<br>Classical | [![France vs Austria](docs/gallery/classical-fva.webp)](docs/gallery/classical-fva.webp)<br>France vs Austria | [![Germany vs Italy](docs/gallery/classical-gvi.webp)](docs/gallery/classical-gvi.webp)<br>Germany vs Italy |
| :---: | :---: | :---: |

### Nine more scenarios

| [![Cold War](docs/gallery/coldwar.webp)](docs/gallery/coldwar.webp)<br>Cold War | [![Ancient Mediterranean](docs/gallery/ancientmediterranean.webp)](docs/gallery/ancientmediterranean.webp)<br>Ancient Mediterranean | [![Fall of the American Empire · Civil War](docs/gallery/civilwar.webp)](docs/gallery/civilwar.webp)<br>American Civil War |
| :---: | :---: | :---: |
| [![World War II](docs/gallery/wwii.webp)](docs/gallery/wwii.webp)<br>World War II | [![South America (4 players)](docs/gallery/southamerica4.webp)](docs/gallery/southamerica4.webp)<br>South America (4 players) | [![North Sea Wars](docs/gallery/northseawars.webp)](docs/gallery/northseawars.webp)<br>North Sea Wars |
| [![843: Treaty of Verdun](docs/gallery/treatyofverdun.webp)](docs/gallery/treatyofverdun.webp)<br>843: Treaty of Verdun | [![Hundred](docs/gallery/hundred.webp)](docs/gallery/hundred.webp)<br>Hundred | [![Atlantic Colonies](docs/gallery/atlanticcolonies.webp)](docs/gallery/atlanticcolonies.webp)<br>Atlantic Colonies |

In Civil War, players place their first units in the opening build phase.

### Veyrnel and Sengoku

[Veyrnel](scripts/veyrnel/) is a fictional six-power map.
[Sengoku](scripts/sengoku8/) is an eight-clan game in Japan.
Both are available for solo play. All 12 other scenarios can also be played online.

## Features

- Bots on three levels: easy, normal and hard.
- Zoom in from the paper map to see terrain. Manual zoom reaches 8×.
- Each supply centre, its occupant and the moves to and from it share one anchor. Fleets keep their selected coast.
- Orders use the issuing power's colour. Opposing moves follow separate arcs.
- A dashed support ends in a dot on the move or a ring around a unit that holds.
- Long dashes trace an army crossing by sea. Dots and an anchor identify the convoying fleet.
- A pink double arrow marks a retreat. The unit keeps its power's colour on a pink disc.
- The map fills the whole screen; menus and orders are glass cards over it.
- Tap a unit: an arc of buttons offers only its legal orders, and the targets glow on the map.
- Turn animation: moves, bounces, dislodgements, builds and new owners of supply centres.
  You can skip it.
- Autosave after every phase, a list of saved games and Continue.
- A short tutorial on a small map.
- The closed-test build includes a menu waltz, four gameplay tracks and cues for phase changes,
  builds, battles, victory and defeat. Music and effects have separate switches.
- Text size setting, colour-blind patterns for every power, TalkBack labels.
- English and Russian. Android supports portrait and landscape.

No ads, in-app purchases or advertising trackers. The Google Play build connects for online games.

## Install

- **Google Play closed test:** join through the test organiser. An in-game invitation joins a match after installation.
- **F-Droid:** the offline build recipe is in [`fdroid/`](fdroid/).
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

The offline APK appears in `android/androidApp/build/outputs/apk/debug/`. The public source tree
omits the ten recordings and builds without sound. See [Android soundtrack](docs/DEVELOPMENT.md#android-soundtrack)
for a silent Play build and the ten filenames for adding your own authorized recordings locally.
For the closed-test package, see the [release checklist](docs/RELEASE.md).

See the [development guide](docs/DEVELOPMENT.md) for UI testing.

## How it is built

| Part | What it does |
|---|---|
| [`core/`](core/) | Go engine: rules (through godip), bots, saves. JSON in, JSON out. |
| [`android/`](android/) | The app: Compose Multiplatform UI and the bridge to the core. |
| [Map generators](scripts/) | Python code that draws maps from public-domain geodata and original board designs. |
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
over a network. See the [server guide](core/cmd/friends/) for online games.
The soundtrack has separate terms. See [THIRD_PARTY.md](THIRD_PARTY.md).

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
