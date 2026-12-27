# Third-party components

Every third-party component, data set, font, map graph and build tool used by this repository, with
its licence. The project's own code is GPL-3.0-only (`LICENSE`). The map graphs generated from
vDiplomacy (`core/variants/gen/`) and the vDiplomacy test fixtures (`core/cmd/vdipconv/testdata/`)
are AGPL-3.0-or-later (full text in [`LICENSES/AGPL-3.0-or-later.txt`](LICENSES/AGPL-3.0-or-later.txt));
GPLv3 section 13 allows their combination with the GPL-3.0-only code, and those parts keep their
AGPL licence. The soundtrack has separate terms.
The APK ships the full GPL, AGPL and Go licence texts as `files/licenses/gpl-3.0.txt`,
`agpl-3.0.txt` and `go-LICENSE.txt` (unmodified copies of `LICENSE`,
`LICENSES/AGPL-3.0-or-later.txt` and the Go LICENSE) and shows them on Authors & Licenses.
Every table has a Version, a Licence and a Source column with a full https URL.
`scripts/check-third-party.sh` checks this file against the real dependencies (Gradle runtime
classpath, Go modules, mapgen dependencies, fonts, map.json attributions);
`mapgen/tests/test_sources_doc.py` checks the data-source versions of the Map data table;
`scripts/check-apk-legal.sh <apk>` checks a built APK.

## The app

| Component | Version | Licence | Source | Where | Attribution |
|---|---|---|---|---|---|
| Waltz of Empires (Kotlin UI, Go core, map generators and artwork) | 0.3.0 | GPL-3.0-only | https://github.com/vivogf/waltz-of-empires | project code and map art except third-party components below, full text in `LICENSE` | © the Waltz of Empires authors. Keep the source link equal to `SOURCE_URL` in `android/shared/src/commonMain/kotlin/io/github/ray/greatpowers/shared/ui/SourceCode.kt`. |

## Soundtrack

The closed-test Android build includes ten recordings with the project owner's permission
for that test. The recordings have separate terms from the project's code. The public GitHub
source excludes all ten.

The victory and defeat cues match the earlier Play soundtrack. The APK carries the
[original notice](android/shared/src/commonMain/composeResources/files/licenses/AUDIO-NOTICE.txt)
and its [scope for 0.3.0](android/shared/src/commonMain/composeResources/files/licenses/AUDIO-NOTICE-SCOPE.txt).
The original wording describes the earlier release and applies here only to those two cues.
The other eight recordings cover the menu waltz, four map tracks and the phase,
construction and battle cues. They have separate terms and use instrumental and foley
audio generated with OpenAI Sound on 2026-12-24.

The VSCO 2 Community Edition samples used in earlier mixes are CC0-1.0.

| Component | Version | Licence | Source | Where | Attribution |
|---|---|---|---|---|---|
| VSCO 2 Community Edition instrument samples | `440300901dfe9275fd84e0b7763af1f8443ae62e` | CC0-1.0 | https://github.com/sgossner/VSCO-2-CE/tree/440300901dfe9275fd84e0b7763af1f8443ae62e | Used in the original mixes, not bundled individually | Versilian Studios and contributors, https://versilian-studios.com/vsco-community/ |

## Engine and map graphs

| Component | Version | Licence | Source | Where | Attribution |
|---|---|---|---|---|---|
| godip | `cd24442` (`cd244421928227a806808b51848ad290f88017fc`) | GPL-3.0 | https://github.com/zond/godip/tree/cd244421928227a806808b51848ad290f88017fc | `third_party/godip/` (art removed, see `PATCHES.md`; so the map image in the vendored `README.md`, `variants/classical/svg/map.svg`, is a dead link); linked into `libgojni.so` | © Martin Bruse (zond) and godip contributors, https://github.com/zond/godip |
| vDiplomacy map files (`install.php`, `variant.php`, rule classes) of ColdWar, AncMed, Hundred, Empire1on1, WWII, SouthAmerica4, TreatyOfVerdun, AtlanticColonies | commit `72c81f0dd73bedccc11f13a750dfcc62f580549a` | AGPL-3.0-or-later | https://github.com/Sleepcap/vDiplomacy/tree/72c81f0dd73bedccc11f13a750dfcc62f580549a/variants | unmodified copies in `core/cmd/vdipconv/testdata/vdiplomacy/` (converter input, test fixtures; licence text and SHA-256 there; same text in `LICENSES/AGPL-3.0-or-later.txt`); graphs converted into `core/variants/gen/` (AGPL-3.0-or-later, linked into `libgojni.so`) | webDiplomacy © Kestas J. Kuliukas, vDiplomacy contributors, map authors per `core/cmd/vdipconv/README.md` |

Test data inside vendored godip: `third_party/godip/variants/classical/datc/datc_v2.4_06.txt` is the
DATC (Diplomacy Adjudicator Test Cases) section 6, "copyright Lucas B. Kruijswijk", taken from the
jDip project, with no licence grant. Only godip's own tests read it; it is not linked into the app
and not shipped.

## Map graphs (one row per shipped map)

The graph and rules of every map in the app (`core/variants`). Veyrnel and Sengoku are available for solo play.
The [Veyrnel atlas generator](scripts/veyrnel/) builds its own
province geometry and terrain from a coordinate-free topology. The godip maps ship godip's own
variant package; the five converted maps are generated from the pinned vDiplomacy files above
(`core/variants/gen/<id>/`, each file with an attribution header). The columns Map, Created by,
Adapted by and Attribution are the `name`, `createdBy`, `adaptedBy` and `attribution` fields of
`Variants()`; a core test keeps them equal. General line: Map data derived from vDiplomacy
(github.com/Sleepcap/vDiplomacy, AGPL-3.0) as deployed on webdiplomacy.ru, and from godip
(github.com/zond/godip, GPL-3.0).

<!-- map-graphs:begin (generated from Variants() by core TestThirdPartyCreditsEveryMap) -->
| Variant | Map | Version | Licence | Source | Created by | Adapted by | Attribution |
|---|---|---|---|---|---|---|---|
| `classical` | Classical | godip `cd24442` | GPL-3.0 | https://github.com/zond/godip/tree/cd244421928227a806808b51848ad290f88017fc/variants/classical | Allan B. Calhamer | godip contributors | Map graph and rules engine: godip by Martin Bruse and contributors (GPL-3.0), https://github.com/zond/godip |
| `classical-fva` | France vs Austria | godip `cd24442` | GPL-3.0 | https://github.com/zond/godip/tree/cd244421928227a806808b51848ad290f88017fc/variants/franceaustria | Oliver Auth / Orathaic | godip contributors | France vs Austria — classical map by Allan B. Calhamer, 2-player setup by Oliver Auth / Orathaic. Map graph and rules engine: godip variant franceaustria by Martin Bruse and contributors (GPL-3.0), https://github.com/zond/godip |
| `classical-gvi` | Germany vs Italy | godip `cd24442` | GPL-3.0 | https://github.com/zond/godip/tree/cd244421928227a806808b51848ad290f88017fc/variants/italygermany | Oliver Auth / Orathaic | godip contributors | Germany vs Italy — classical map by Allan B. Calhamer, 2-player setup by Oliver Auth / Orathaic. Map graph and rules engine: godip variant italygermany by Martin Bruse and contributors (GPL-3.0), https://github.com/zond/godip |
| `coldwar` | Cold War | godip `cd24442` | GPL-3.0 | https://github.com/zond/godip/tree/cd244421928227a806808b51848ad290f88017fc/variants/coldwar | Firehawk & Safari | Firehawk & Safari | Cold War — variant by Firehawk & Safari; original webDiplomacy version: vDiplomacy variants/ColdWar (AGPL-3.0). Map graph and rules engine: godip variant coldwar by Martin Bruse and contributors (GPL-3.0), https://github.com/zond/godip |
| `ancientmediterranean` | Ancient Mediterranean | godip `cd24442` | GPL-3.0 | https://github.com/zond/godip/tree/cd244421928227a806808b51848ad290f88017fc/variants/ancientmediterranean | Don Hessong | Oliver Auth | Ancient Mediterranean — designed by Don Hessong; webDiplomacy adaptation by Oliver Auth, © 2011 Oliver Auth. Map graph and rules engine: godip variant ancientmediterranean by Martin Bruse and contributors (GPL-3.0), https://github.com/zond/godip |
| `civilwar` | Fall of the American Empire: Civil War! | vDiplomacy `72c81f0dd73bedccc11f13a750dfcc62f580549a` | AGPL-3.0-or-later | https://github.com/Sleepcap/vDiplomacy/blob/72c81f0dd73bedccc11f13a750dfcc62f580549a/variants/Empire1on1/install.php | Emmanuele Ravaioli and Andrew Newell (adapted from a map by Vincent Maus) | Emmanuele Ravaioli / Oliver Auth | Fall of the American Empire: Civil War! — by Emmanuele Ravaioli and Andrew Newell (adapted from a map by Vincent Maus); adaptation Emmanuele Ravaioli / Oliver Auth; graph from vDiplomacy variants/Empire1on1/install.php (AGPL-3.0). Map data: vDiplomacy variants/Empire1on1/install.php at commit 72c81f0dd73bedccc11f13a750dfcc62f580549a (AGPL-3.0), https://github.com/Sleepcap/vDiplomacy. Rules engine: godip (GPL-3.0), https://github.com/zond/godip |
| `wwii` | World War II | vDiplomacy `72c81f0dd73bedccc11f13a750dfcc62f580549a` | AGPL-3.0-or-later | https://github.com/Sleepcap/vDiplomacy/blob/72c81f0dd73bedccc11f13a750dfcc62f580549a/variants/WWII/install.php | Synapse | Synapse | World War II — variant adapted by Synapse; graph from vDiplomacy variants/WWII/install.php (AGPL-3.0). Map data: vDiplomacy variants/WWII/install.php at commit 72c81f0dd73bedccc11f13a750dfcc62f580549a (AGPL-3.0), https://github.com/Sleepcap/vDiplomacy. Rules engine: godip (GPL-3.0), https://github.com/zond/godip |
| `southamerica4` | South America (4 players) | vDiplomacy `72c81f0dd73bedccc11f13a750dfcc62f580549a` | AGPL-3.0-or-later | https://github.com/Sleepcap/vDiplomacy/blob/72c81f0dd73bedccc11f13a750dfcc62f580549a/variants/SouthAmerica4/install.php | Joe Janbu | Oliver Auth | South America (4 players) — designed by Joe Janbu; adaptation Oliver Auth, © 2010 Oliver Auth; vDiplomacy variants/SouthAmerica4/install.php (AGPL-3.0). Map data: vDiplomacy variants/SouthAmerica4/install.php at commit 72c81f0dd73bedccc11f13a750dfcc62f580549a (AGPL-3.0), https://github.com/Sleepcap/vDiplomacy. Rules engine: godip (GPL-3.0), https://github.com/zond/godip |
| `northseawars` | North Sea Wars | godip `cd24442` | GPL-3.0 | https://github.com/zond/godip/tree/cd244421928227a806808b51848ad290f88017fc/variants/northseawars | sqrg | Oliver Auth / sqrg | NorthSea Wars — by sqrg, © 2012 Oliver Auth / sqrg. Map graph and rules engine: godip variant northseawars by Martin Bruse and contributors (GPL-3.0), https://github.com/zond/godip |
| `treatyofverdun` | 843: Treaty of Verdun | vDiplomacy `72c81f0dd73bedccc11f13a750dfcc62f580549a` | AGPL-3.0-or-later | https://github.com/Sleepcap/vDiplomacy/blob/72c81f0dd73bedccc11f13a750dfcc62f580549a/variants/TreatyOfVerdun/install.php | Milan Mach | Milan Mach | 843: Treaty of Verdun — by Milan Mach, © 2011 Milan Mach; vDiplomacy variants/TreatyOfVerdun/install.php (AGPL-3.0). Map data: vDiplomacy variants/TreatyOfVerdun/install.php at commit 72c81f0dd73bedccc11f13a750dfcc62f580549a (AGPL-3.0), https://github.com/Sleepcap/vDiplomacy. Rules engine: godip (GPL-3.0), https://github.com/zond/godip |
| `hundred` | Hundred | godip `cd24442` | GPL-3.0 | https://github.com/zond/godip/tree/cd244421928227a806808b51848ad290f88017fc/variants/hundred | Andy Schwarz | Oliver Auth | Hundred — designed by Andy Schwarz; webDiplomacy adaptation by Oliver Auth, © 2010 Oliver Auth. Map graph and rules engine: godip variant hundred by Martin Bruse and contributors (GPL-3.0), https://github.com/zond/godip |
| `atlanticcolonies` | Atlantic Colonies | vDiplomacy `72c81f0dd73bedccc11f13a750dfcc62f580549a` | AGPL-3.0-or-later | https://github.com/Sleepcap/vDiplomacy/blob/72c81f0dd73bedccc11f13a750dfcc62f580549a/variants/AtlanticColonies/install.php | Safari | Safari | Atlantic Colonies — by Safari; vDiplomacy variants/AtlanticColonies/install.php (AGPL-3.0). Map data: vDiplomacy variants/AtlanticColonies/install.php at commit 72c81f0dd73bedccc11f13a750dfcc62f580549a (AGPL-3.0), https://github.com/Sleepcap/vDiplomacy. Rules engine: godip (GPL-3.0), https://github.com/zond/godip |
| `veyrnel` | Veyrnel | Waltz of Empires | GPL-3.0 | [Graph source](core/variants/veyrnel/data.go) · https://github.com/vivogf/waltz-of-empires | Waltz of Empires | Waltz of Empires | Board design and graph: Waltz of Empires. Rules engine: godip (GPL-3.0), https://github.com/zond/godip |
| `sengoku8` | Sengoku | godip `cd24442` | GPL-3.0 | https://github.com/zond/godip/tree/cd244421928227a806808b51848ad290f88017fc/variants/sengoku | Benjamin Hester | Oliver Auth | Sengoku — designed by Benjamin Hester; eight-clan scenario rules documented by Oliver Auth on vDiplomacy. Map graph and rules engine: godip variant sengoku by Martin Bruse and contributors (GPL-3.0), https://github.com/zond/godip |
| `pure` | Pure | godip `cd24442` | GPL-3.0 | https://github.com/zond/godip/tree/cd244421928227a806808b51848ad290f88017fc/variants/pure | Danny Loeb | Oliver Auth | Pure — by Danny Loeb, adaptation Oliver Auth. Map graph and rules engine: godip variant pure by Martin Bruse and contributors (GPL-3.0), https://github.com/zond/godip |
<!-- map-graphs:end -->

The godip maps `coldwar`, `ancientmediterranean`, `hundred`, `northseawars` and `pure` port
webDiplomacy variants; the original webDiplomacy/vDiplomacy files of those variants are
AGPL-3.0-or-later (so are the two-player setups of `classical-fva` and `classical-gvi`). Where these
ports derive from the AGPL originals, GPLv3 section 13 allows their combination with the GPL-3.0-only code.

## Map data

Download URLs, versions and sha256 for every file are in `mapgen/data-sources.md` (kept in sync with
`mapgen/mapgen/fetch.py` `SOURCES` by `mapgen/tests/test_sources_doc.py`). The Version cell is the
`VERSION.txt` inside each Natural Earth zip; the Natural Earth II zip has none, so its version is the
one on its download page. The quoted strings in the Attribution cells are the `attribution` entries of
the shipped `map.json` files.

| Data set | Version | Licence | Source | Where | Attribution |
|---|---|---|---|---|---|
| Natural Earth 1:10m Admin 1 – States, Provinces | 5.1.1 | Public domain (https://www.naturalearthdata.com/about/terms-of-use/) | https://naciscdn.org/naturalearth/10m/cultural/ne_10m_admin_1_states_provinces.zip | downloaded to `mapgen/.cache/`; shapes in `maps/*/map.json` | Made with Natural Earth, https://www.naturalearthdata.com/; map.json: "Natural Earth (public domain), naturalearthdata.com", "Natural Earth (public domain), https://www.naturalearthdata.com/" |
| Natural Earth 1:10m Land | 5.1.1 | Public domain (https://www.naturalearthdata.com/about/terms-of-use/) | https://naciscdn.org/naturalearth/10m/physical/ne_10m_land.zip | downloaded to `mapgen/.cache/` | Made with Natural Earth, https://www.naturalearthdata.com/ |
| Natural Earth 1:10m Coastline | 5.0.0-pre9 | Public domain (https://www.naturalearthdata.com/about/terms-of-use/) | https://naciscdn.org/naturalearth/10m/physical/ne_10m_coastline.zip | downloaded to `mapgen/.cache/` | Made with Natural Earth, https://www.naturalearthdata.com/ |
| Natural Earth 1:10m Lakes | 5.0.0 | Public domain (https://www.naturalearthdata.com/about/terms-of-use/) | https://naciscdn.org/naturalearth/10m/physical/ne_10m_lakes.zip | downloaded to `mapgen/.cache/`; baked into `maps/*/tiles/` | Made with Natural Earth, https://www.naturalearthdata.com/ |
| Natural Earth 1:10m Rivers + lake centerlines | 5.0.0 | Public domain (https://www.naturalearthdata.com/about/terms-of-use/) | https://naciscdn.org/naturalearth/10m/physical/ne_10m_rivers_lake_centerlines.zip | downloaded to `mapgen/.cache/`; the Nile line shapes `maps/ancientmediterranean/map.json` and is baked into its tiles | Made with Natural Earth, https://www.naturalearthdata.com/ |
| Natural Earth II with Shaded Relief and Water, 1:50m (`NE2_50M_SR_W`) | 3.2.0 | Public domain (https://www.naturalearthdata.com/about/terms-of-use/) | https://naciscdn.org/naturalearth/50m/raster/NE2_50M_SR_W.zip | downloaded to `mapgen/.cache/`; land colour baked into `maps/*/tiles/A/` | Made with Natural Earth, https://www.naturalearthdata.com/; map.json: "Natural Earth II shaded relief (public domain), naturalearthdata.com", "Natural Earth II (public domain), https://www.naturalearthdata.com/" |
| ETOPO 2022 Global Relief Model, 15″ surface (ERDDAP subsets, 45″, 2′ and 4′), by NOAA NCEI | 2022 v1 | Public domain (US government work) | https://coastwatch.pfeg.noaa.gov/erddap/griddap/ETOPO_2022_v1_15s.nc (subset queries in `mapgen/data-sources.md`); dataset page https://www.ncei.noaa.gov/products/etopo-global-relief-model | downloaded to `mapgen/.cache/`; relief and sea depth baked into `maps/*/tiles/` | NOAA National Centers for Environmental Information, ETOPO 2022 15 Arc-Second Global Relief Model, https://doi.org/10.25921/fd45-gt74; map.json: "ETOPO 2022 Global Relief Model, NOAA NCEI (public domain)", "ETOPO 2022, NOAA NCEI (public domain), https://www.ncei.noaa.gov/products/etopo-global-relief-model" |

## Fonts

| Font | Version | Licence | Source | Where | Attribution |
|---|---|---|---|---|---|
| EB Garamond Regular and SemiBold (Latin + Cyrillic), files `ebgaramond_regular.ttf` (`EBGaramond-Regular.ttf`) and `ebgaramond_semibold.ttf` (`EBGaramond-SemiBold.ttf`), unmodified | 1.002, upstream commit `106a4a6d377987459ae5e68673a4570f13b957fb` | OFL-1.1 (SIL Open Font License 1.1, https://openfontlicense.org/) | https://github.com/octaviopardo/EBGaramond12/tree/106a4a6d377987459ae5e68673a4570f13b957fb/fonts/ttf | `android/shared/src/commonMain/composeResources/font/` (map labels); licence text and sha256 in `third_party/fonts/ebgaramond/`; the unmodified `OFL.txt` ships in the APK as `files/licenses/ebgaramond-OFL.txt` and is shown on Authors & Licenses | Copyright 2017 The EB Garamond Project Authors (https://github.com/octaviopardo/EBGaramond12); Copyright 2025 Deborah Khodanovich (RCS citation glyphs) |

## Go code linked into `libgojni.so`

`cd core && go list -deps -f '{{with .Module}}{{.Path}}{{end}}' .` lists godip (above) and the core
itself; gomobile adds the Go runtime and its bind glue.

| Module | Version | Licence | Source | Where | Attribution |
|---|---|---|---|---|---|
| `github.com/zond/godip` | `cd24442` | GPL-3.0 | https://github.com/zond/godip/tree/cd244421928227a806808b51848ad290f88017fc | `third_party/godip/` (see "Engine and map graphs") | © Martin Bruse (zond) and godip contributors |
| Go runtime and standard library | go1.27.3 | BSD-3-Clause | https://github.com/golang/go/tree/go1.27.3 | `libgojni.so` inside `android/androidApp/libs/core.aar` (built, not committed) | Copyright 2009 The Go Authors |
| `golang.org/x/mobile` (gomobile / gobind; generated JNI glue and `bind/seq` in `core.aar`) | v0.0.0-20261011034528-197770444867 | BSD-3-Clause | https://github.com/golang/mobile | `core.aar` (Java glue `go.Seq` and `libgojni.so`) | Copyright 2009 The Go Authors |

## Android runtime libraries (shipped in the APK)

Versions as resolved in `:androidApp:releaseRuntimeClasspath` (`./gradlew :androidApp:dependencies --configuration releaseRuntimeClasspath`); pins in `android/gradle/libs.versions.toml`.
The Maven groups cell lists every group of the row exactly; `scripts/check-third-party.sh` fails when a resolved
group has no row, when a resolved version is missing from its row, or when an artifact's POM licence differs.

| Library | Maven groups | Version | Licence | Source | Where | Attribution |
|---|---|---|---|---|---|---|
| Compose Multiplatform (runtime, foundation, ui, animation, material ripple) | `org.jetbrains.compose.runtime`, `org.jetbrains.compose.foundation`, `org.jetbrains.compose.ui`, `org.jetbrains.compose.animation`, `org.jetbrains.compose.material` | 1.12.0 (material-ripple 1.12.0-beta01) | Apache-2.0 | https://github.com/JetBrains/compose-multiplatform-core | `:shared` UI | © JetBrains s.r.o. and the Android Open Source Project |
| Compose Multiplatform Material 3 | `org.jetbrains.compose.material3` | 1.12.0-alpha03 | Apache-2.0 | https://github.com/JetBrains/compose-multiplatform-core | `:shared` UI | © JetBrains s.r.o. and the Android Open Source Project |
| Compose Multiplatform resources | `org.jetbrains.compose.components` | 1.12.0 | Apache-2.0 | https://github.com/JetBrains/compose-multiplatform | strings, fonts and map assets of `:shared` | © JetBrains s.r.o. |
| JetBrains AndroidX ports (lifecycle, savedstate) | `org.jetbrains.androidx.lifecycle`, `org.jetbrains.androidx.savedstate` | lifecycle 2.9.6, savedstate 1.3.6 | Apache-2.0 | https://github.com/JetBrains/compose-multiplatform-core | pulled in by Compose Multiplatform | © JetBrains s.r.o. and the Android Open Source Project |
| Jetpack Compose (runtime, foundation, ui, animation, material ripple) | `androidx.compose.runtime`, `androidx.compose.foundation`, `androidx.compose.ui`, `androidx.compose.animation`, `androidx.compose.material` | 1.12.0 (material-ripple 1.12.0-beta01) | Apache-2.0 | https://android.googlesource.com/platform/frameworks/support | Android artifacts behind Compose Multiplatform | © The Android Open Source Project |
| Jetpack Compose Material 3 | `androidx.compose.material3` | 1.5.0-alpha22 | Apache-2.0 | https://android.googlesource.com/platform/frameworks/support | Android artifact behind CMP Material 3 | © The Android Open Source Project |
| AndroidX Activity (`activity`, `activity-compose`, `activity-ktx`) | `androidx.activity` | 1.13.0 | Apache-2.0 | https://android.googlesource.com/platform/frameworks/support | `MainActivity` | © The Android Open Source Project |
| AndroidX Lifecycle (common, runtime, runtime-compose, viewmodel, viewmodel-savedstate, livedata-core, process) | `androidx.lifecycle` | 2.9.4 | Apache-2.0 | https://android.googlesource.com/platform/frameworks/support | activity and Compose runtime | © The Android Open Source Project |
| AndroidX SavedState (`savedstate`, `savedstate-compose`, `savedstate-ktx`) | `androidx.savedstate` | 1.4.0 | Apache-2.0 | https://android.googlesource.com/platform/frameworks/support | activity and Compose runtime | © The Android Open Source Project |
| AndroidX Core (`core`, `core-ktx`, `core-viewtree`) | `androidx.core` | 1.18.0 (core-viewtree 1.0.0) | Apache-2.0 | https://android.googlesource.com/platform/frameworks/support | insets, activity; ships its own (unused) notification drawables `notification_*`, `notify_panel_notification_icon_bg` and Material call icons `ic_call_*` | © The Android Open Source Project |
| AndroidX NavigationEvent (`navigationevent`, `navigationevent-compose`) | `androidx.navigationevent` | 1.0.0 | Apache-2.0 | https://android.googlesource.com/platform/frameworks/support | back handling in activity-compose | © The Android Open Source Project |
| AndroidX Annotation (`annotation`, `annotation-experimental`) | `androidx.annotation` | 1.9.1 / 1.4.1 | Apache-2.0 | https://android.googlesource.com/platform/frameworks/support | transitive | © The Android Open Source Project |
| AndroidX Collection (`collection`, `collection-ktx`) | `androidx.collection` | 1.5.0 | Apache-2.0 | https://android.googlesource.com/platform/frameworks/support | Compose runtime | © The Android Open Source Project |
| AndroidX Graphics (`graphics-path`, `graphics-shapes`; ships `libandroidx.graphics.path.so`) | `androidx.graphics` | 1.0.1 / 1.1.0 | Apache-2.0 | https://android.googlesource.com/platform/frameworks/support | Compose UI graphics | © The Android Open Source Project |
| AndroidX Window (`window`, `window-core`) | `androidx.window` | 1.5.0 | Apache-2.0 | https://android.googlesource.com/platform/frameworks/support | Compose UI | © The Android Open Source Project |
| AndroidX Emoji2 | `androidx.emoji2` | 1.4.0 | Apache-2.0 | https://android.googlesource.com/platform/frameworks/support | Compose text | © The Android Open Source Project |
| AndroidX Arch Core (`core-common`, `core-runtime`) | `androidx.arch.core` | 2.2.0 | Apache-2.0 | https://android.googlesource.com/platform/frameworks/support | lifecycle | © The Android Open Source Project |
| AndroidX Startup (`startup-runtime`) | `androidx.startup` | 1.1.1 | Apache-2.0 | https://android.googlesource.com/platform/frameworks/support | emoji2, lifecycle-process, profileinstaller | © The Android Open Source Project |
| AndroidX ProfileInstaller | `androidx.profileinstaller` | 1.4.0 | Apache-2.0 | https://android.googlesource.com/platform/frameworks/support | Compose | © The Android Open Source Project |
| AndroidX Tracing | `androidx.tracing` | 1.2.0 | Apache-2.0 | https://android.googlesource.com/platform/frameworks/support | Compose runtime | © The Android Open Source Project |
| AndroidX Autofill, Concurrent Futures, CustomView PoolingContainer, Interpolator, VersionedParcelable | `androidx.autofill`, `androidx.concurrent`, `androidx.customview`, `androidx.interpolator`, `androidx.versionedparcelable` | 1.0.0 / 1.1.0 / 1.0.0 / 1.0.0 / 1.1.1 | Apache-2.0 | https://android.googlesource.com/platform/frameworks/support | transitive (Compose UI, core) | © The Android Open Source Project |
| Kotlin standard library (`kotlin-stdlib`) | `org.jetbrains.kotlin` | 2.4.20 | Apache-2.0 | https://github.com/JetBrains/kotlin | all Kotlin code | © JetBrains s.r.o. and Kotlin Programming Language contributors |
| kotlinx.coroutines and kotlinx.serialization (`kotlinx-coroutines-core`, `-android`, `-bom`; `kotlinx-serialization-core`, `-json`, `-bom`) | `org.jetbrains.kotlinx` | 1.11.0 | Apache-2.0 | https://github.com/Kotlin/kotlinx.coroutines, https://github.com/Kotlin/kotlinx.serialization | core thread dispatcher, state holders, JSON DTOs of the core contract | © JetBrains s.r.o. and Kotlin Programming Language contributors |
| JetBrains Java Annotations | `org.jetbrains` | 23.0.0 | Apache-2.0 | https://github.com/JetBrains/java-annotations | transitive | © JetBrains s.r.o. |
| JSpecify | `org.jspecify` | 1.0.0 | Apache-2.0 | https://github.com/jspecify/jspecify | transitive | © The JSpecify Authors |
| Guava ListenableFuture (empty marker artifact) | `com.google.guava` | 1.0 | Apache-2.0 | https://github.com/google/guava | transitive | © The Guava Authors |
| Google Tink | `com.google.crypto.tink` | 1.24.0 | Apache-2.0 | https://github.com/tink-crypto/tink-java | encrypted chat in Google Play, Android Friends, Windows and macOS | © the Tink contributors |
| ZXing Core | `com.google.zxing` | 3.5.4 | Apache-2.0 | https://github.com/zxing/zxing | invitation QR codes in the online Android builds | © the ZXing authors |
| Java Protocol Buffers runtime | `com.google.protobuf` | 4.33.6 | BSD-3-Clause | https://github.com/protocolbuffers/protobuf/blob/main/LICENSE | desktop Tink dependency | © Google LLC and the Protocol Buffers contributors |
| Gson | `com.google.code.gson` | 2.13.2 | Apache-2.0 | https://github.com/google/gson/blob/main/LICENSE | Tink dependency | © Google and the Gson contributors |
| Error Prone annotations | `com.google.errorprone` | 2.41.0 | Apache-2.0 | https://github.com/google/error-prone/blob/master/COPYING | Tink dependency | © Google and the Error Prone contributors |
| JSR 305 annotations | `com.google.code.findbugs` | 3.0.2 | Apache-2.0 | https://github.com/findbugsproject/findbugs | Tink dependency | © the FindBugs contributors |

## Build tools (build time only, not shipped)

They produce shipped content (map art, `map.json`, `core.aar`) but are not themselves in the APK.
Exact Python versions are pinned in `mapgen/uv.lock`; the Package names are the direct dependencies of
`mapgen/pyproject.toml`.

| Package | Version | Licence | Source | Use |
|---|---|---|---|---|
| shapely (with GEOS, LGPL-2.1) | 2.2.0 | BSD-3-Clause | https://github.com/shapely/shapely | polygon operations, coverage simplify |
| pyproj (with PROJ, MIT) | 3.8.0 | MIT | https://github.com/pyproj4/pyproj | map projection |
| pyshp | 3.1.6 | MIT | https://github.com/GeospatialPython/pyshp | shapefile reader |
| numpy | 2.5.4 | BSD-3-Clause | https://github.com/numpy/numpy | arrays |
| scipy | 1.18.1 | BSD-3-Clause | https://github.com/scipy/scipy | spatial helpers, NetCDF reader (ETOPO), image filters for the tile bake |
| pillow (with libwebp, BSD-3-Clause) | 13.0.0 | MIT-CMU (HPND, MIT-style) | https://github.com/python-pillow/Pillow | raster images, WebP tiles, previews |
| tifffile | 2026.10.15 | BSD-3-Clause | https://github.com/cgohlke/tifffile | GeoTIFF reader |
| imagecodecs | 2026.10.10 | BSD-3-Clause | https://github.com/cgohlke/imagecodecs | TIFF codecs |
| fonttools | 4.68.0 | MIT | https://github.com/fonttools/fonttools | font subsetting and metrics |
| pyyaml | 6.0.3 | MIT | https://github.com/yaml/pyyaml | `spec.yaml` reader |
| pytest | 9.2.0 | MIT | https://github.com/pytest-dev/pytest | tests |
| resvg (CLI) | 0.49.0 | Apache-2.0 / MIT | https://github.com/linebender/resvg | optional PNG previews of the debug province SVG (`mapgen/mapgen/preview.py`) |
| gomobile / gobind (`golang.org/x/mobile`, pinned as `tool` in `core/go.mod`) | v0.0.0-20261011034528-197770444867 | BSD-3-Clause | https://github.com/golang/mobile | builds `core.aar` (`scripts/bind-core.sh`) |
| Go toolchain | go1.27.3 | BSD-3-Clause | https://github.com/golang/go/tree/go1.27.3 | compiles the core |
| Android NDK (clang/LLVM) | 28.2.13676358 (r28c) | Apache-2.0 (LLVM: Apache-2.0 with LLVM exception) | https://developer.android.com/ndk/downloads | links `libgojni.so` |
| Android Gradle Plugin (with R8) and Kotlin compiler | AGP 9.3.1, Kotlin 2.4.20 | Apache-2.0 | https://android.googlesource.com/platform/tools/base | builds the APK/AAB |
| Gradle and the committed Gradle Wrapper (`android/gradlew`, `android/gradlew.bat`, `android/gradle/wrapper/gradle-wrapper.jar`) | 9.7.0 | Apache-2.0 | https://github.com/gradle/gradle | runs the Android build; the wrapper downloads Gradle 9.7.0 (`android/gradle/wrapper/gradle-wrapper.properties`) |

## Research bench (not shipped)

The bot bench in `bots/` is a separate Go module for experiments. It is not part of the app and
not in the APK.

| Component | Version | Licence | Source | Where | Attribution |
|---|---|---|---|---|---|
| DumbBot ruleset of diplomacy/research (`dumbbot_ruleset.py`), ported to Go | file unchanged since commit `2a16758395e767012b4df789fe77d8b0812a2994` | MIT | https://github.com/diplomacy/research/blob/2a16758395e767012b4df789fe77d8b0812a2994/diplomacy_research/players/rulesets/dumbbot_ruleset.py | `bots/bot/`; notice and licence text in [`bots/NOTICE`](bots/NOTICE) | Copyright (c) 2019 Philip Paquette; DumbBot algorithm by David Norman |

## Original work of this project (no third-party art)

All images in the app are made by this project; none come from godip, vDiplomacy, Wikimedia or any game.

| Item | Version | Licence | Source | Where | Note |
|---|---|---|---|---|---|
| Historical map tiles (styles A and B) and map geometry | 0.1.0 | GPL-3.0-only | https://github.com/vivogf/waltz-of-empires | `android/shared/src/commonMain/composeResources/files/maps/<variant>/` (`tiles/**/*.webp`, `map.json`) | generated by `mapgen/` from the public-domain data above |
| Pure schematic board | 0.1.0 | GPL-3.0-only | https://github.com/vivogf/waltz-of-empires | `files/maps/pure/` | map.json: "Schematic board drawn by mapgen (no map data)" (`mapgen/mapgen/schematic.py`) |
| Unit tokens, supply-centre markers, colour-blind patterns, order arrows, UI controls | 0.1.0 | GPL-3.0-only | https://github.com/vivogf/waltz-of-empires | drawn in Compose code (`android/shared/src/commonMain/kotlin/`), no image files | no icon library is used |
| Veyrnel board art and embedding | 0.3.0 | GPL-3.0-only | https://github.com/vivogf/waltz-of-empires | [Veyrnel generator](scripts/veyrnel/), `maps/veyrnel/` | map.json: "Procedural terrain and original embedding for Waltz of Empires." |
| Sengoku board artwork | 0.3.0 | GPL-3.0-only | https://github.com/vivogf/waltz-of-empires | [Sengoku generator and data references](scripts/sengoku8/), `maps/sengoku8/` | Generated coastlines and terrain from Natural Earth, Natural Earth II and NOAA ETOPO 2022. map.json: "Game graph: godip Sengoku." Printed names follow the [eight-clan board reference](https://www.vdiplomacy.com/variants/Sengoku5/cache/sampleMapLarge.png). |
| Launcher icon (adaptive: background, foreground, monochrome) | 0.2.0 | GPL-3.0-only | https://github.com/vivogf/waltz-of-empires | vector drawables `ic_launcher*` in `android/androidApp/src/main/res/` (`drawable/`, `mipmap/`, `mipmap-anydpi-v26/`), store PNG in `fastlane/metadata/android/*/images/icon.png` | Eight Winds (6B), a gold eight-pointed compass rose on solid navy drawn for this project |
| Store feature graphic (banner, 1024 × 500) | 0.1.0 | GPL-3.0-only | https://github.com/vivogf/waltz-of-empires | `fastlane/metadata/android/*/images/featureGraphic.png` (store listing only, not in the APK) | painting made for this project with OpenAI image_gen on 2026-12-15 from a written prompt, no reference images; title "Waltz of Empires" set in EB Garamond SemiBold (OFL-1.1, see Fonts) |

## Civil War and WWII generated map geography

The geographic shapes and A/B tiles in `maps/civilwar/` and `maps/wwii/` are generated
from the public-domain Natural Earth, Natural Earth II and NOAA ETOPO 2022 data listed above.
The pinned downloads and per-map usage are recorded in `mapgen/data-sources.md`.
Civil War's navigable Great Lakes use Natural Earth's lakes, not third-party variant art.
WWII's Danish strait outlines use Natural Earth's admin-1 shores.
The variant inputs supply graph rules and names only; neither map copies variant artwork.
