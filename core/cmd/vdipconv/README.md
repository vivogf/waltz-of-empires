# vdipconv — vDiplomacy map converter

`vdipconv` converts vDiplomacy map definitions into godip variant packages under
`core/variants/gen/<id>/`. Source: https://github.com/Sleepcap/vDiplomacy at the pinned commit
`72c81f0dd73bedccc11f13a750dfcc62f580549a` (constant `vdip.SourceCommit`), licence AGPL-3.0-or-later
(webDiplomacy's file headers, e.g. `variants/install.php`, which every map's `install.php` requires,
grant AGPL v3 "or (at your option) any later version"; files without a header fall under the same
project licence).

```sh
cd core
go run ./cmd/vdipconv              # regenerate all 5 converted maps from the committed cache
go run ./cmd/vdipconv wwii         # one map
go run ./cmd/vdipconv -fetch       # download missing source files at the pinned commit first
go test ./cmd/vdipconv/...         # parser, ids, godip comparison, reproducibility, counts
```

Flags: `-cache <dir>` (default `cmd/vdipconv/testdata/vdiplomacy`), `-out <dir>` (default
`variants/gen`), `-fetch`. The converter reads only the cache; only `-fetch` uses the network
(`raw.githubusercontent.com/Sleepcap/vDiplomacy/<commit>/…`). The app never needs it.

## Source cache (committed test fixtures)

`testdata/vdiplomacy/` holds every source file at its repository path, the vDiplomacy `LICENSE`
(AGPL v3 text, verbatim; the same file is `LICENSES/AGPL-3.0-or-later.txt` at the repository
root) and `MANIFEST` (pinned commit + SHA-256 of every file). Every read checks the SHA-256,
and a manifest for another commit is refused. The files are committed (about 400 KB of PHP text)
so that conversion and the tests run offline and are reproducible.

Files per map: `install.php`, `variant.php` and `classes/<name>.php` for every class that
`variant.php` overrides, except `drawMap`. Maps: Empire1on1 (`civilwar`), WWII (`wwii`),
SouthAmerica4 (`southamerica4`), TreatyOfVerdun (`treatyofverdun`), AtlanticColonies
(`atlanticcolonies`) are generated; ColdWar, AncMed and Hundred are converted only to compare
with godip's own variants, which stay the shipped definitions.

## What is read

| Data | From |
|---|---|
| territories: name, type (Sea/Coast/Land), SC, initial country | `install.php` `$territoryRawData`; the column order is taken from its `list(...)=$territoryRawRow` line, so both layouts work (owner index 4th, or owner name last with `'Neutral'`) |
| borders: fleets pass, armies pass (both directions) | `install.php` `$bordersRawData` |
| coasts | rows named `X (<Word> Coast)` after row `X` (same rule as vDiplomacy `InstallTerritory`) |
| countries, full name, author, adapter, solo target, start year | `variant.php` (`$countries`, `supplyCenterTarget`, default `floor(SCs/2)+1`; `turnAsDate`) |
| start units | `classes/adjudicatorPreGame.php` `$countryUnits` (an empty `assignUnits()` = no units) |
| first-turn builds (Civil War) | `classes/processOrderBuilds.php` `$countryUnits` |
| rule classes | `variant.php` `variantClasses`; any class not allowed by the map's spec in `vdip/maps.go` stops the conversion |

Rows named `… (deleted)` (WWII `Messina (East Coast) (deleted)`, `Messina (West Coast) (deleted)`)
must have no borders; they get no node and are listed in the package's `Skipped`.

Malformed rows stop the conversion with an error (`TestParseRejectsMalformedRows`); none occurs in
the 8 pinned maps, whose conversion is unchanged by these checks:

| Row | Error |
|---|---|
| border with armies passing that names a `Sea` row or a coast row | `army border … touches the Sea / the coast row …` |
| border with fleets passing that names a `Land` row or a province that has coast rows | `fleet border … touches the Land territory … / … which has coast rows` |
| border with neither fleets nor armies passing | `border …: neither fleets nor armies pass` |
| coast row `X (… Coast)` whose parent `X` is a `Sea` row | `coast … of the Sea territory …` |
| start unit or first-turn build: army on a `Sea` row or a coast row | `$countryUnits[…]: army on the Sea/coast row …` |
| start unit or first-turn build: fleet on a `Land` row or on a province that has coast rows | `$countryUnits[…]: fleet on the Land row … / … which has coast rows` |

## Generated package

`variant.go`: `Variant` (`common.Variant`), `Graph()`, `Start()`, `Blank()`, nation constants,
`SourceRepo`, `SourceCommit`, `SourcePath`, `License`, `Attribution`, `StartYear`, `SoloSCs`, `Rule`.
`mapping.go`: `Mapping` (territory name exactly as in `install.php` → id, in row order),
`Skipped`, `ProvinceLongNames`, `HomeTerritory` (initial country of non-SC provinces). Both
files start with a header that names the source files, the commit, the authors and AGPL-3.0-or-later
(`vdip.SourceLicenseSPDX`; the `License` constant keeps the short `AGPL-3.0`).

Rules: `treatyofverdun` uses godip build-anywhere (`godip.Anywhere` flag,
`hundred.BuildAnywhereParser`, `phase.Generator(…, classical.AdjustSCs)`, as godip
`westernworld901`, without its time-based default orders). `civilwar` starts with no units in
the Adjustment phase of Spring `StartYear` (1860), followed by the Spring 1860 Movement phase, as on
vDiplomacy (a build phase, then the Spring 1860 moves): the generated `Phase` wraps the classical
phases and gives the Spring Adjustment phase a `Next` of Spring Movement of the same year; later
Adjustment phases are the classical Fall ones. Its 6 owned SCs are exactly the 3 pre-filled build
SCs per power (the graph's home SCs, so later builds follow the standard home-SC rule), exported as
`StartBuilds`; the player and the bots choose army or fleet under the coast rules.

## Ids

Deterministic, in `install.php` row order (`vdip/ids.go`): name decoded (HTML entities, PHP
backslashes), accents folded, apostrophes dropped, filler words (of, the, de, …) dropped. First
free candidate: one word → first 3 letters; two words → first letter + first 2 letters of the
second word; three or more → initials of the first three; then fallbacks (first 3 letters,
first letter + 2 later letters, 4 letters, first letter + 2 letters a–z). Coast rows:
`<parent>/nc|sc|ec|wc`. Civil War river coasts (no compass word) are set in the spec:
`Iowa (Missouri Coast)` → `iow/wc`, `Iowa (Mississippi Coast)` → `iow/ec`,
`Milwaukee (Mississippi Coast)` → `mil/wc` (the rivers form those borders).

## Graph convention

Matches godip's own converted graphs exactly (checked on Cold War, Ancient Mediterranean, Hundred):
- Sea row → Sea node; Land row → Land node; Coast row → Land+Sea node; a province with coast rows
  → Land node, each coast row → Sea sub-node.
- Every border row gives an edge each way; armies ⇒ `Land` flag, fleets ⇒ `Sea` flag; a pair listed
  twice gets the union. Army borders on coast rows are an error.
- A fleet border between a Sea row and a coast row also gives a one-way `Sea` edge from the sea to the
  coast's base province (godip has e.g. `soj→nko` next to `soj↔nko/ec`, and no `nko→soj`).

## Differences to godip (decisive test `TestConverterEqualsGodip`)

Node sets, node flags, SC owners, start units, solo targets and nations are equal for all three
maps. Directed edge sets with Land/Sea flags, after mapping names to godip ids:

| Map | Edge difference | Reason |
|---|---|---|
| Cold War | `nvi-sea`, `sea-nvi`: godip `Land+Sea`, vDiplomacy `Land` | vDiplomacy lets only armies cross North Vietnam–South East Asia (`'No','Yes'`); godip connects them with `godip.Coast...`, so godip fleets can cross |
| Ancient Mediterranean | none | — |
| Hundred | none | — |

Notes: the differences listed earlier are rules, not edges: the Cold
War Istanbul canal, Denmark–Sweden link and North Sea–Sweden border exist in both edge sets;
the Ancient Mediterranean Baleares convoy rule is not an edge property. Name spellings mapped by
hand (same territories): Cold War `Southwest`→`sow`, `Tunis`→`tun`; Ancient Mediterranean
`Massila`→`mas`, `Sinai`→`sii`, `Red Sea`→`ree`; Hundred `Charolais`→`cha`. godip's Cold War
long-name table also holds a stale `nor` ("Norway"); the graph node is `noy`.

## Counts (from the generated graphs, `TestGraphCountsMatchSource`)

| id | powers | provinces | nodes | SCs | solo |
|---|---|---|---|---|---|
| civilwar | 2 | 161 | 180 | 59 | 34 |
| wwii | 5 | 166 | 184 | 74 | 45 |
| southamerica4 | 4 | 48 | 48 | 24 | 13 |
| treatyofverdun | 3 | 32 | 38 | 15 | 8 |
| atlanticcolonies | 4 | 119 | 121 | 49 | 25 |

wwii has 186 territory rows; 2 are `(deleted)` placeholders, so 184 graph nodes (the
validation contract's Expected numbers say 186 nodes).
