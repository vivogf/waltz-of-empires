# Maestro flows

All flows run on `emulator-5582` (16 KB, debug build unless stated otherwise).
`emulator-5580` is busy with other work; since the S7 decision `emulator-5582` replaces it.
Take the device lock first. Run Maestro with `--device emulator-5582`.
Do not run flows that clear data on the phone.
Build and install: see [docs/DEVELOPMENT.md](../../docs/DEVELOPMENT.md).
Since 2026-12-13 release-like builds offer only the classic maps for a new game; flows that pick another map (`s6/map_*`, `s6/rules_authors`, `s6/wwii_kill_prepare`, `s8/large_map_wwii`) need a debug build, or the benchmark build with the launch extra `allMaps: true`.

| Flow | Check | Device |
|---|---|---|
| `first_launch_offline.yaml` | Clean launch, new game, all 22 starting units at 1× (`mapFit`) | emulator, debug build, clean install; clears the app data (`clearState`) |
| `seven_powers_first_ready.yaml` | An order and the first turn for each power | emulator, debug build |
| `full_game_1905.yaml` | England until spring 1905, orders only through the interface | emulator, debug build |
| `state_preservation_prepare.yaml` | France: Paris → Burgundy, Brest → Mid-Atlantic | emulator, debug build |
| `state_preservation_verify.yaml` | Both orders survive 30 s in the background; "Ready" runs both moves | emulator, debug build |
| `language_launch.yaml` | Home screen and game in the system language; parameter `LANGUAGE=ru` or `en` | emulator, debug build |
| `language_change_prepare.yaml` | Germany: Kiel → Denmark; the selection camera is off, the "whole map" view stays for the unit comparison | emulator, debug build |
| `language_change_verify.yaml` | The same game after a language change (`cmd locale set-app-locales`); checks all 22 units. `s8/run_language_change.sh` runs both parts | emulator, debug build |
| `debug_bots.yaml` | Bots play until 1905, phase in English or Russian | emulator, debug build; clears the app data (`clearState`) |

`helpers/` and `release/skip_anim.yaml` hold nested flows, not separate tests.
Other flows call them through `runFlow`. The device is the one of the calling flow.

| Nested flow | What it does | Device |
|---|---|---|
| `helpers/start_game.yaml` | New game: "New game" → classical → power `${POWER}` → `level:easy` → "Start", waits for `phase-label`. No data reset: the caller sets the first launch and the language. Called by `first_launch_offline`, `state_preservation_prepare`, `language_launch`, `language_change_prepare`, `tutorial_back`, `helpers/first_ready` | as the caller: emulator, debug build |
| `helpers/scroll_to_map.yaml` | Scrolls the map list of the "New game" sheet down with short slow `swipe` gestures in the middle of the sheet until the row `variant:${MAP}` is visible (up to 40 times), then checks it. `scrollUntilVisible` does not fit: it scrolls from the screen centre and judges visibility by the portrait screen size. Called by `s6/map_*`, `s6/rules_authors`, `s6/wwii_kill_prepare`, `s8/large_map_wwii`, `s8/overlays` | as the caller: emulator, debug build |
| `helpers/pick_from_sheet.yaml` | During target selection opens the "Orders" sheet if it is closed and taps the first target in its list (`childOf: sheet:orders`). After the selection camera, the target dot on the map can go past the screen edge or under the HUD; the list row is always visible. Called by `helpers/first_legal_order` | as the caller: emulator, debug build |
| `helpers/first_legal_order.yaml` | Waits until the selection camera stops and enters the first order the arc offers: Move or Retreat to the first target in the target list of the "Orders" sheet (`helpers/pick_from_sheet.yaml`), Build with the first choice, Disband or Hold. Checks the row in the "Orders" sheet and counts the orders in `output.phaseOrders`. Only the set of offered buttons decides legality. Called by `full_game_1905` | as the caller: emulator, debug build |
| `helpers/first_ready.yaml` | New game as `${POWER}`, the foreign unit `${FOREIGN}` gives no orders, the own unit `${OWN}` holds, "Ready" and "End turn anyway" (the other units have no order), autumn 1901, "Back" to the home screen. Called by `seven_powers_first_ready` | as the caller: emulator, debug build |
| `helpers/settings_last_row.yaml` | Scrolls the "Settings" sheet to the last row `setting:animation`: two upward `swipe` gestures from `settings-scroll`. As in the mockup, at the normal text size in landscape the sheet cuts off the last row. `scrollUntilVisible` does not fit: it scrolls from the screen centre, and the map is there. Called by `anim_settings`, `a11y_settings_restart`, `s8/overlays`, `s8/cross_021_part3` | as the caller: emulator, debug build |
| `helpers/unit_visible.yaml` | Strictly checks the unit `${UNIT}` at 1×; records a unit under a button as the screenshot `covered-unit-<id>` | as the caller: emulator, debug build (`mapFit`) |
| `helpers/classical_start_units.yaml` | All 22 classical starting units through `helpers/unit_visible.yaml`. Called by `language_change_verify` | as the caller: emulator, debug build (`mapFit`) |
| `helpers/end_turn_anyway.yaml` | After a tap on "Ready": if the confirmation card `ready-confirm` opened (not all orders given), taps "End turn anyway" (`btn:ready-confirm`); if the orders are complete, there is no card, and the flow waits 1.5 s for it and goes on. Called by `full_game_1905`, `saves_four_phases`, `s6/map_*`, `s6/wwii_kill_prepare`, `s8/cross_021_part1`, `s8/cross_021_part3`, `s8/large_map_wwii`, `s8/screenshot_tour`, `release/release_turn`, `release/release_16k_prepare`, `release/release_oppo_turn`, `release/release_oppo_s8` | as the caller: emulator or OPPO, debug or release build |
| `release/skip_anim.yaml` | Taps "Skip" (`btn:skip-anim`) if the turn animation shows it; otherwise does nothing | as the caller: emulator, debug or release build |

## Driver scripts

A driver runs flows made of several parts and runs `adb` steps between the parts.
Take the lock `/tmp/adb-device-locks/emulator-5582` first. `SERIAL` sets the device
(default `emulator-5582`). The driver writes the Maestro output to the folder `OUT`
(default `/tmp/greatpowers-maestro-drivers`); it holds `summary.txt`, the logs and `logcat.txt`.

| Driver | What it does | Device |
|---|---|---|
| `s8/run_cross_021.sh [device] [folder]` | `s8/cross_021_part1…4` in a row, checks of `index.json`, of the unit set and of going to the background between the parts (VAL-CROSS-021). The driver takes the unit set (province, power, type) from the save file before and after "Continue" and compares them. It checks the units on screen (a `uiautomator` dump) against the save: each must be in it. The selection camera leaves `part1` zoomed in on Paris, and "Continue" opens the game full screen, so the visible sets of the two views differ. Before `part4` the driver runs `am force-stop`: `part4` starts a new process, like a launch from the launcher. It takes the phase for `part4` from the `phaseLabel` of the France entry in `index.json`. The arguments set the device and the folder (defaults `emulator-5582` and `/tmp/cross021`) | `emulator-5582`, debug build; take `/tmp/adb-device-locks/emulator-5582` first |
| `s8/run_language_change.sh` | `language_change_prepare.yaml`; app language `ru-RU` (`cmd locale set-app-locales`), `language_change_verify.yaml` with `LANGUAGE=ru`; then `en-US` and the check with `LANGUAGE=en`. After each step compares the unit set with the original one. At the end restores the previous app language (VAL-CROSS-005) | `emulator-5582`, debug build; take `/tmp/adb-device-locks/emulator-5582` first |
| `s8/run_saves_kill_sweep.sh [delay, s …]` | For each delay (default 0.2 0.5 0.8 1 1.5 2 2.5 4): `saves_kill_sweep_prepare.yaml`, pause, `am force-stop`, read `saves/index.json` (`run-as`), `saves_kill_sweep_verify.yaml` with the `PHASE` of the newest save. The pause counts from the end of the preparation ("Skip" is visible). Prints the exit code for each delay; exits with 1 if at least one failed (VAL-SAVE-010) | `emulator-5582`, debug build; take `/tmp/adb-device-locks/emulator-5582` first |
| `s8/run_wwii_kill.sh` | App language `en-US`, `s6/wwii_kill_prepare.yaml`, `am force-stop`, `s6/wwii_kill_verify.yaml`; at the end restores the previous app language (VAL-CROSS-016) | `emulator-5582`, debug build; take `/tmp/adb-device-locks/emulator-5582` first |

Tests removed or renamed in S8 are listed in
[`docs/testing-s8-removed-tests.md`](../../docs/testing-s8-removed-tests.md).
## Catalogue of the other flows

The emulator in the table is `emulator-5582` (16 KB). `emulator-5580` is busy with other work;
since the S7 decision `emulator-5582` replaces it. Use each device only under its lock.
The OPPO has a release build: do not uninstall the app there and do not clear its data.

| Flow | Check | Device |
|---|---|---|
| `map_tap.yaml` | Map at 1×: a tap on each of the 75 provinces selects exactly that one; the Barents Sea (under the "Hide interface" button) is checked in the fit-to-width view after a map shift. The selection camera is off (`selectionCamera: false`) | emulator, debug build; clears the app data (`clearState`) |
| `orders_movement.yaml` | Movement orders in the starting position, England (VAL-ORD-003/004/019/021/031); the selection camera is on, and the flow brings the next unit on screen with `scrollUntilVisible` | emulator, debug build; clears the app data (`clearState`) |
| `orders_retreat.yaml` | Retreat on the F-RETREAT save (VAL-ORD-010/011) | emulator, debug build; clears the app data (`clearState`) |
| `orders_build.yaml` | Build on the F-BUILD save (VAL-ORD-013) | emulator, debug build; clears the app data (`clearState`) |
| `debug_bots_oppo.yaml` | Historical S5 record: bots play until 1905 on the OPPO | do not run: the OPPO has the release signature, and the flow needs a debug build |
| `product_bots.yaml` | A game against the strong product bots, seed 1 | emulator |
| `anim_orders.yaml` | Orders from the map animate together with the bots (VAL-CROSS-007) | emulator, debug build; clears the app data (`clearState`) |
| `anim_settings.yaml` | Animation is on by default, and turning it off survives a restart (VAL-ANIM-019) | emulator; clears the app data (`clearState`) |
| `saves_continue.yaml` | "Continue" opens the game after one phase (VAL-SAVE-008/014) | emulator |
| `saves_four_phases.yaml` | Four turns in a row, a save after each one (VAL-SAVE-008) | emulator |
| `saves_kill_prepare.yaml`, `saves_kill_verify.yaml` | Process kill after "Ready": the same phase with orders or the next phase (VAL-SAVE-009) | emulator, debug build |
| `saves_kill_sweep_prepare.yaml`, `saves_kill_sweep_verify.yaml` | Five kills with different delays (VAL-SAVE-010). Run through `s8/run_saves_kill_sweep.sh` | emulator, debug build |
| `s6/map_ancientmediterranean.yaml`, `s6/map_atlanticcolonies.yaml`, `s6/map_civilwar.yaml`, `s6/map_classical-fva.yaml`, `s6/map_classical-gvi.yaml`, `s6/map_coldwar.yaml`, `s6/map_hundred.yaml`, `s6/map_northseawars.yaml`, `s6/map_southamerica4.yaml`, `s6/map_treatyofverdun.yaml`, `s6/map_wwii.yaml` | A new game on each S6 map and the first turn (VAL-CROSS-014/015) | emulator |
| `s6/rules_authors.yaml` | "Authors & Licenses" and the map "Rules" (VAL-VAR-036/037/038) | emulator |
| `s6/wwii_kill_prepare.yaml`, `s6/wwii_kill_verify.yaml` | A wwii game survives a process kill (VAL-CROSS-016). Run through `s8/run_wwii_kill.sh` | emulator |
| `tutorial.yaml` | The whole tutorial with the hint card (`coach-mark`) and the highlight, "Ready" at step 6 and a replay from step 1 (VAL-TUT-001…007, 009); pass `-e LANGUAGE=en` or `ru` | emulator |
| `tutorial_back.yaml` | "Back" at step 2 first closes the order arc, the second "Back" goes to the home screen (VAL-TUT-008); pass `-e LANGUAGE` | emulator |
| `a11y_settings_restart.yaml` | No animation, large text and colour-blind patterns survive a restart (VAL-CROSS-018) | emulator; clears the app data (`clearState`) |
| `authors_licences.yaml` | "Authors & Licenses": licence, source link, map authors, font OFL (VAL-LEGAL-008) | emulator |
| `release/release_turn.yaml` | Release build (R8): one turn as England (VAL-REL-009) | emulator, release build |
| `release/release_navigation.yaml` | Release build: every screen from the home screen, "Back" one level (VAL-CROSS-017) | emulator, release build, clean install |
| `release/release_16k_prepare.yaml`, `release/release_16k_verify.yaml` | Release on 16 KB pages: a turn, a kill in the background, "Continue" (VAL-CROSS-020) | `emulator-5582`, release build |
| `release/release_oppo_turn.yaml` | England against strong bots until spring 1902, the time of each turn (VAL-CROSS-019, part 1; tags updated for S8) | OPPO, release build, no data reset |
| `release/release_oppo_verify.yaml` | After a kill, "Continue" and "Authors & Licenses" (VAL-CROSS-019, part 2) | OPPO, release build, no data reset |
| `release/release_oppo_s8.yaml` | S8 after `adb install -r`: home card, the S7 saves open, England: London → North Sea through the arc, "Ready", autumn 1901; the "Orders" sheet, the menu and "Settings" close with "Back" (VAL-CROSS-022). No data reset; the flow closes the "full screen mode" window with that window's own button | OPPO, release build, no data reset; also checked on `emulator-5582` |
| `release/store_screenshots.yaml` | S8 store screenshots `store-1`…`store-6` (fastlane): game with the HUD, arc, move targets, the "Orders" sheet, home card, the "New game" sheet (VAL-REL-015) | `emulator-5582`, release build or `benchmark` (`:androidApp:assembleBenchmark`, no release key); not debug: its home screen has the bots button. The caller runs `pm clear` and sets the app language |
| `s8/overlays.yaml` | New game step by step, "Back" one step, rules from the sheet, game menu, closing the sheets (VAL-UI-006/007/009). The flow scrolls to the last map of the list with the helper `helpers/scroll_to_map.yaml` | emulator, debug build, clean install; clears the app data (`clearState`) |
| `s8/cross_021_part1.yaml`, `s8/cross_021_part2.yaml`, `s8/cross_021_part3.yaml`, `s8/cross_021_part4.yaml` | Old flows on one screen (VAL-CROSS-021): clean install, a France game, Paris → Burgundy, "Ready", home screen, "Continue", saves, settings, rules, authors, tutorial, background, restart. Run through `s8/run_cross_021.sh [device] [folder]`: between the parts it saves `index.json`, compares the unit set, checks going to the background and passes the phase from `index.json` to `part4` | emulator, debug build, clean install in part 1 (`clearState` only in `part1`); clears the app data (`clearState`) |
| `s8/cross_024_ready_confirm.yaml` | "Ready" confirmation (VAL-CROSS-024): France, Paris → Burgundy, "Ready" opens the card `ready-confirm` ("2 units have no orders — they will hold"), "Show" opens the "Orders" sheet with the rows `order-missing:mar` and `order-missing:bre` at the top, Marseilles → Spain and Brest → Mid-Atlantic from these rows, "Ready" without a card, autumn 1901: a card for 3 units, "Back" closes it, "End turn anyway" ends the turn | emulator, debug build, English app language |
| `s8/large_map_wwii.yaml` | The large wwii map in the default view: Britain, a move from London, "Ready", rules; the home screen and the saves show WWII (VAL-CROSS-023, the Maestro part; `DefaultViewTest` checks the view and the arc) | emulator, debug build; clears the app data (`clearState`) |
| `s8/screenshot_tour.yaml` | Screenshots of the Variant A mockup states (home, new game steps, arc, orders sheet, menu, settings, saves, tutorial, game end) for comparison (VAL-UI-025); pass `-e LANG=en` or `ru` after the app language change | emulator, debug build, clean install |
| `s8/large_text_tour.yaml` | Screenshots of states with text at a large font (VAL-A11Y-003/004): new game steps, hint pill, arc, input and order pills, orders sheet, menu, phase hints for retreat, build and disband (saves `f-retreat`, `f-build`, `f-disband`). With `-e TEXT=largest` the flow itself sets "Largest" in the settings; with `-e TEXT=normal` the caller sets the system `font_scale` 1.3. Also pass `-e LANG=en` or `ru` | emulator, debug build; the caller clears the app data and sets the language (`pm clear`, `cmd locale set-app-locales`) |

Before the English flows, select English.
The game until 1905 selects the debug `level:random`. The other flows select `level:easy`.
After the level, the flows tap "Start" (`btn:start`): a tap on the level only selects it.
The random bots button is missing in the normal build.
The starting configuration sets `seed=1`; the flows also pass this launch parameter.

## S8: one screen

The map fills the whole screen. A new game and "Continue" open the map "fit to width":
the map is as wide as the screen, and the supply centres of the own power are in the centre.

- **The whole map at 1×.** The flow passes the launch parameter `mapFit: true`
  (`launchApp: arguments: {mapFit: true}`). The parameter works only in the debug build.
  All debug flows that tap provinces or units do this.
  In the release build the parameter does not work: the `release/` flows tap the map in the fit-to-width view.
- **Instrumented tests.** The map accessibility action "Show the whole map" sets the 1× scale
  (`MapTestDriver.fitWhole`, `waitReady(fitWhole = true)`). `DefaultViewTest` checks the default view
  (VAL-UI-002).
- **Full screen hint.** At the first launch Android shows the window
  "Viewing full screen". It hides the app from the flow. Before the flows, run:
  `adb -s emulator-5582 shell settings put secure immersive_mode_confirmations confirmed`.
- **The "New game" sheet.** Three steps: map → power → level. The maps are in one list from top
  to bottom. The flow finds the far rows with the helper `helpers/scroll_to_map.yaml` (parameter `MAP`):
  short slow upward `swipe` gestures in the middle of the sheet until the row is visible.
  A tap on a power opens the level step at once. `btn:start` starts the game.
- **A tap outside the sheet.** A tap on the map outside the sheet closes the top sheet.
  This closes `sheet:menu`, `sheet:saves`, `sheet:settings`, `sheet:rules`, `sheet:authors`.
  A tap outside does not close the `sheet:newgame` sheet: the step choices are not lost.
  This tap does not select a province.
- **The order arc.** A tap on an own unit opens the arc `order-arc` with the buttons
  `order-type:<Type>` next to the unit. After the type is chosen, the targets are gold dots `target:<node>` on the map.
  The flow taps a dot by its `id`. The coast choice for a build is the arc buttons `choice:stp/nc`.
  The step of the second choice (support, convoy) shows the pill `prompt-pill` with `btn:cancel-order`.
  The counter on "Ready" is a separate node `ready-badge` with the text `<entered>/<needed>`.
- **The selection camera (VAL-UI-030..034).** Selecting an own unit, which opens the arc, zooms the map
  in on the unit and its targets in ~300 ms (zoom in only; the view stays after the order).
  After the selection the next unit can be past the screen edge. A flow that then taps
  another unit by `id` first brings it on screen: `scrollUntilVisible` with that `id`
  (`orders_movement.yaml` does this). Taps by `id` take the current node bounds themselves.
  A flow that checks taps with a still view passes the debug launch
  parameter `selectionCamera: false` (`launchApp: arguments: {selectionCamera: false}`): the camera
  does not move. `map_tap.yaml` does this. In the release build the parameter does not work.
  Instrumented tests: `MapTestDriver.launchMain(selectionCamera = false)` or a reset
  with the "Show the whole map" action after the selection; `SelectionCameraTest`
  and `SelectionCameraScaleTest` (animation scale 0 and 1) check the camera itself.
- **The "Orders" sheet.** The rows `order-row:<node>`, the delete buttons `order-delete:<node>`, the errors
  `order-error:<node>` and `order-panel-error` exist only in the open sheet `sheet:orders`.
  The flow opens it with a tap on `orders-handle` before it checks the rows and closes it
  with the same tap after. Otherwise the next tap on the map only closes the sheet.
  The sheet shows about two rows. To reach the third row the flow scrolls the sheet itself:
  `swipe` with `from: {id: "sheet:orders"}` and `direction: UP`. `scrollUntilVisible` does not
  fit here: it scrolls from the screen centre and moves the map.
- **Nodes under buttons.** Compose does not pass to the accessibility tree a node that another
  control fully covers. Maestro does not see a unit under `orders-handle`, "Ready" or a pill.
  The map shift bounds are the map itself; the buttons do not extend them (VAL-MAP-025/026):
  at 1× the map does not shift. A node under a button is uncovered like this:
  - **Instrumented tests.** The test touches a point under a button at 2× after a map shift
    (`MapTestDriver.uncover`) and records such provinces in a list. The test taps a covered node
    with an accessibility action (`MapTestDriver.tapNode`).
  - **`map_tap.yaml`.** At 1× the flow strictly taps 74 provinces. The "after a shift" list
    (2400×1080, English app language: the width of the top bar and the button position depend on the language; the HUD is the top bar, the right column and the "Hide interface" button at the top
    centre): only `bar`, whose node lies under `btn:hide-hud`. If the HUD moves,
    derive the list again: a hierarchy dump at 1×, a touch at the centre of each province node;
    the list gets the nodes that disappeared and those where another province was selected. For them
    the flow restarts the app without `mapFit`, taps `btn:continue` and opens the same
    game in the fit-to-width view (2400/1153 = 2.08×). `scrollUntilVisible`
    with `centerElement: true` brings the node to the screen centre, then the flow taps it and checks
    `selected: true`. The flow has no coordinates. Total 75/75.
  - **The helper `helpers/unit_visible.yaml`** (parameter `UNIT`) strictly checks a visible unit.
    It records a unit under a button (classical on emulator-5582: `unit:smy`) as the screenshot `covered-unit-<id>`
    next to `orders-handle`. The helper `helpers/classical_start_units.yaml` checks
    all 22 classical units this way.
  - `MapTapTest` and `MapVariantsTapTest` tap all anchors of all maps at 1× with a real touch;
    an anchor under a button at 2× after a map shift.
- **The order line.** `prompt-pill` at the bottom edge of the screen exists only while a unit is selected. It
  catches taps: a target dot under it cannot be tapped. While nothing is selected, there is no line at the bottom.
- **Hide interface.** The button `btn:hide-hud` (an eye at the end of the top bar) removes the frame.
  One button `btn:show-hud` stays in the corner; it brings the frame back. A unit on the map then still
  opens the fan and the order line.
- **Units without an order.** The title of the "Orders" sheet is `orders-title` with the text
  "Orders <entered>/<needed>" (ru "Приказы 1/3"). In the movement and retreat phases, below the order
  rows come dimmed rows `order-missing:<province>` ("Edinburgh — no order");
  a tap on such a row closes the sheet and selects that unit on the map. In the adjustment phase the missing
  orders are one row: `order-missing:disbands` ("1 disband missing — the game will choose") or
  `order-missing:builds` ("1 build unused — it will be lost").
- **The "Ready" confirmation.** If not all orders are given (a unit without an order in movement or retreat,
  a disband not chosen, a build not used), "Ready" does not start the turn but opens the card
  `ready-confirm` in the centre: the text `ready-confirm-text` with the number and the consequence, the buttons "Show"
  (`btn:ready-show`) and "End turn anyway" (`btn:ready-confirm`). "Show" opens the "Orders" sheet
  with the rows `order-missing:…` at the top. "End turn anyway" starts a normal turn: the core fills in the missing
  orders. "Back" or a tap outside the card closes it, and this tap selects
  nothing. With complete orders there is no card. The flows tap `btn:ready-confirm` after
  `btn:ready` when not all orders are given, or call `helpers/end_turn_anyway.yaml`.
- **An entered order.** After an order is entered there is no line at the bottom: the order shows as an arrow on the map and
  in the counter `ready-badge` in the "Ready" button.
- **The menu and the "Orders" sheet are never open together.** The menu closes the sheet, and the sheet closes the menu.
- **"Back" in a game.** The system "Back" button first closes the "Ready" confirmation card, then the "Orders" sheet, then the arc
  or the target selection. A province that is only selected does not hold "Back": the next "Back" goes
  to the home screen.

## Background and a portrait rotation attempt

1. Run `state_preservation_prepare.yaml`.
2. Save the hierarchy and a screenshot.
3. Press HOME. Wait 30 seconds. Open the app through the launcher.
4. Compare the phase, the units and the texts of both orders.
5. Save the previous value of `accelerometer_rotation`.
6. Run the commands below **only on the emulator**.

```sh
adb -s emulator-5582 shell settings put system accelerometer_rotation 0
adb -s emulator-5582 shell settings put system user_rotation 1
adb -s emulator-5582 shell settings put system user_rotation 0
```

Wait 3 seconds. The screenshot must stay landscape, and both orders must stay.
In a `finally` block, restore `user_rotation 1` and the previous value of `accelerometer_rotation`.
Run `state_preservation_verify.yaml` without restarting the app.
Take the coordinates of any extra taps from the current element bounds.

## Languages

For `language_launch.yaml` check the system languages `ru-RU`, `de-DE`, `en-US`.
With German, pass `LANGUAGE=en`: the app must use English.
After the check, restore the original system language.
The existing `MapZoomScreenshotTest` with the parameter `locale=ru` takes the map screenshot at 4×.

To change the language of an open game:

1. Run `language_change_prepare.yaml`.
2. Set `cmd locale set-app-locales com.waltzofempires --locales ru-RU`.
3. Run `language_change_verify.yaml` with `LANGUAGE=ru`.
4. Set `--locales en-US` and repeat the check with `LANGUAGE=en`.
5. Restore the original app language. The English check returns to the home screen.

For the offline check, turn on airplane mode before `first_launch_offline.yaml`.
Always restore it after the check.
The flow clears the app data on purpose.
Check the log separately: no `FATAL EXCEPTION` and no `ANR in com.waltzofempires`.
