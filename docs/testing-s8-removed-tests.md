# Тесты, удалённые или переименованные в S8

Сравнение: последний коммит S7 — `74d0bfa` (тема с контуром 3:1 и `ThemeContrastTest`),
S8 — коммиты `74d0bfa..HEAD`. Список сверен на `1f2b19c`. Коммит этой правки меняет тела двух тестов
(`OneScreenStateTest`, `TargetPulseTest`), но не имена и не число тестов.

## Как считали

- Набор тестов — пары (файл, имя функции) для каждой функции с `@Test` в
  `android/*/src/{test,androidTest,jvmTest}`, собранные через `git show <коммит>:<файл>`.
  Наборы `74d0bfa` и `HEAD` сравнены, затем соседние коммиты S8 — для тестов, которые
  появились и пропали внутри S8.
- Для каждой строки с преемником имя преемника найдено поиском `rg "fun <имя>\b" android` на `HEAD`.
- Число тестов — строки `@Test`:
  `rg -c '@Test\b' android/*/src/test android/*/src/androidTest android/*/src/jvmTest`, сумма по файлам.
  Оно совпадает с числом пар (каждая `@Test` стоит у одной функции).
- `android/benchmark` в эти папки не входит (его тесты лежат в `src/main`), он посчитан отдельно.

## Итог

| Что | Число |
|---|---|
| Тестов `@Test` в S7 (`74d0bfa`), без benchmark | 403 |
| Тестов `@Test` сейчас (`HEAD`), без benchmark | 471 |
| Тестов `@Test` в `android/benchmark` (S7 и сейчас) | 4 (`pan`, `zoom`, `turnAnimation`, `startupIgnore`) |
| Тесты S7, которых нет под прежним именем и в прежнем файле | 38 |
| — перенесены в другой файл под тем же именем | 30 |
| — переименованы на месте и переписаны под S8 (есть преемник) | 4 |
| — удалены без преемника | **4** (строки 34–37) |
| Тесты, добавленные в S8 и есть сейчас | 106 |
| Тесты, добавленные и удалённые внутри S8 | 5 (таблица ниже) |
| Промежуточные имена переименованных тестов (строки 1 и 3) | 3 |
| `@Ignore` в S7, в любом коммите S8 и сейчас | 0 |

Проверка: 403 − 38 + 106 = 471.

`git diff 74d0bfa HEAD` показывает 21 удалённую строку `@Test`. Все 21 — однострочные
`@Test fun …` из `OrderPanelSizesTest.kt`: git видит переименование файла, и эти строки изменились.
Остальные тесты этого файла git показывает как неизменённый контекст, поэтому по одному diff
список не собрать — нужны пары (файл, имя).

Не удалён: `TutorialScreenTest.backAtStepTwoReturnsHomeAndNewGameStillWorks` (`9f7aaf2`).
Он перемещён ниже в том же файле, а его прежнее место занял новый `aTargetDotUnderThePromptPillTakesARealTouch`.
## Тесты S7

| № | Файл | Тест в S7 | Коммит | Что стало | Причина |
|---|---|---|---|---|---|
| 1 | `OrderEntryRealCoreTest.kt` (androidTest) | `val001_chipsMatchTheTreeAndTheMapFitsBesideTheRightPanel` | `a951d3f`, `9f7aaf2` | Переименован: `val001_chipsMatchTheTreeAndThePanelFloatsOnTheRight` (`a951d3f`), затем `val001_chipsMatchTheTreeInAnArcAtTheUnitOverTheWholeScreenMap` (`9f7aaf2`) | VAL-ORD-001: кнопки приказов теперь в дуге у отряда, а не в правой панели (`order-panel` удалён) |
| 2 | `GameScreenTest.kt` | `mapFitsTheAreaLeftBesideTheSidePanel` | `a951d3f` | Переименован: `mapFillsTheScreenAndOpensAtCoverWidthOnTheHomeCentres` | Карта на весь экран; `side-panel` больше не отнимает ширину у карты |
| 3 | `TutorialScreenTest.kt` | `lessonPanelSitsInTheRightPanelBesideTheMap` | `a951d3f`, `9f7aaf2`, `f043a64` | Переименован: `lessonPanelSitsInTheRightPanelOverTheMap` (`a951d3f`) → `lessonCardFloatsUnderTheMenuButtonClearOfTheOwnUnit` (`9f7aaf2`) → `coachMarkCardStaysClearOfTheHud` (`f043a64`) | Урок обучения был в правой панели; в S8 это карточка-подсказка (`coach-mark`) над картой |
| 4 | `OrderPanelUiTest.kt` | `chipsMatchTheTreeAndThePanelSitsRightOfTheMap` | `9f7aaf2` | Заменён в том же файле: `chipsMatchTheTreeInsideTheArcOverTheWholeScreenMap` | VAL-ORD-001 в дуге приказов; `order-panel` и `game-top-bar` удалены. Место старого теста занял новый `systemBackClosesTheSheetThenTheEntryButNotAPlainSelection` |
| 5 | `OrderPanelSizesTest.kt` | `convoyMoveTargetsEmulatorEn` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.convoyMoveTargetsEmulatorEn` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 6 | `OrderPanelSizesTest.kt` | `convoyMoveTargetsEmulatorRu` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.convoyMoveTargetsEmulatorRu` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 7 | `OrderPanelSizesTest.kt` | `convoyMoveTargetsPhoneEn` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.convoyMoveTargetsPhoneEn` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 8 | `OrderPanelSizesTest.kt` | `convoyMoveTargetsPhoneRu` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.convoyMoveTargetsPhoneRu` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 9 | `OrderPanelSizesTest.kt` | `coastMoveTargetsEmulatorEn` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.coastMoveTargetsEmulatorEn` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 10 | `OrderPanelSizesTest.kt` | `coastMoveTargetsEmulatorRu` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.coastMoveTargetsEmulatorRu` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 11 | `OrderPanelSizesTest.kt` | `coastMoveTargetsPhoneEn` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.coastMoveTargetsPhoneEn` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 12 | `OrderPanelSizesTest.kt` | `coastMoveTargetsPhoneRu` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.coastMoveTargetsPhoneRu` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 13 | `OrderPanelSizesTest.kt` | `oneErrorEmulatorEn` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.oneErrorEmulatorEn` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 14 | `OrderPanelSizesTest.kt` | `oneErrorEmulatorRu` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.oneErrorEmulatorRu` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 15 | `OrderPanelSizesTest.kt` | `oneErrorPhoneEn` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.oneErrorPhoneEn` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 16 | `OrderPanelSizesTest.kt` | `oneErrorPhoneRu` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.oneErrorPhoneRu` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 17 | `OrderPanelSizesTest.kt` | `oneErrorSmallRu` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.oneErrorSmallRu` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 18 | `OrderPanelSizesTest.kt` | `threeErrorsEmulatorEn` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.threeErrorsEmulatorEn` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 19 | `OrderPanelSizesTest.kt` | `threeErrorsEmulatorRu` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.threeErrorsEmulatorRu` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 20 | `OrderPanelSizesTest.kt` | `threeErrorsPhoneEn` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.threeErrorsPhoneEn` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 21 | `OrderPanelSizesTest.kt` | `threeErrorsPhoneRu` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.threeErrorsPhoneRu` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 22 | `OrderPanelSizesTest.kt` | `manyRowsEmulatorEn` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.manyRowsEmulatorEn` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 23 | `OrderPanelSizesTest.kt` | `manyRowsPhoneRu` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.manyRowsPhoneRu` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 24 | `OrderPanelSizesTest.kt` | `elevenTargetsWithErrorsEmulatorEn` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.elevenTargetsWithErrorsEmulatorEn` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 25 | `OrderPanelSizesTest.kt` | `elevenTargetsWithErrorsEmulatorRu` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.elevenTargetsWithErrorsEmulatorRu` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 26 | `OrderPanelSizesTest.kt` | `elevenTargetsWithErrorsPhoneEn` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.elevenTargetsWithErrorsPhoneEn` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 27 | `OrderPanelSizesTest.kt` | `elevenTargetsWithErrorsPhoneRu` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.elevenTargetsWithErrorsPhoneRu` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 28 | `OrderPanelSizesTest.kt` | `promptsEmulatorEn` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.promptsEmulatorEn` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 29 | `OrderPanelSizesTest.kt` | `promptsEmulatorRu` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.promptsEmulatorRu` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 30 | `OrderPanelSizesTest.kt` | `promptsPhoneEn` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.promptsPhoneEn` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 31 | `OrderPanelSizesTest.kt` | `promptsPhoneRu` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.promptsPhoneRu` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 32 | `OrderPanelSizesTest.kt` | `promptsSmallEn` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.promptsSmallEn` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 33 | `OrderPanelSizesTest.kt` | `promptsSmallRu` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.promptsSmallRu` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |
| 34 | `OrderPanelSizesTest.kt` | `firstErrorClearsTheFadeEmulatorEn` | `9f7aaf2` | **Удалён, преемника нет** | Удалён без преемника вместе с нижним затуханием (20 dp) старой правой панели приказов в `9f7aaf2`: затухания и правой панели больше нет. Видимость ошибок проверяет `OrdersSheetSizesTest.errorsShownInTheSheet` (тесты `oneError*`, `threeErrors*`: каждая `order-error` видна целиком, строки 177 и 184) и `elevenTargetsWithErrors*` (строка 255) |
| 35 | `OrderPanelSizesTest.kt` | `firstErrorClearsTheFadeEmulatorRu` | `9f7aaf2` | **Удалён, преемника нет** | Удалён без преемника вместе с нижним затуханием (20 dp) старой правой панели приказов в `9f7aaf2`: затухания и правой панели больше нет. Видимость ошибок проверяет `OrdersSheetSizesTest.errorsShownInTheSheet` (тесты `oneError*`, `threeErrors*`: каждая `order-error` видна целиком, строки 177 и 184) и `elevenTargetsWithErrors*` (строка 255) |
| 36 | `OrderPanelSizesTest.kt` | `firstErrorClearsTheFadePhoneEn` | `9f7aaf2` | **Удалён, преемника нет** | Удалён без преемника вместе с нижним затуханием (20 dp) старой правой панели приказов в `9f7aaf2`: затухания и правой панели больше нет. Видимость ошибок проверяет `OrdersSheetSizesTest.errorsShownInTheSheet` (тесты `oneError*`, `threeErrors*`: каждая `order-error` видна целиком, строки 177 и 184) и `elevenTargetsWithErrors*` (строка 255) |
| 37 | `OrderPanelSizesTest.kt` | `firstErrorClearsTheFadePhoneRu` | `9f7aaf2` | **Удалён, преемника нет** | Удалён без преемника вместе с нижним затуханием (20 dp) старой правой панели приказов в `9f7aaf2`: затухания и правой панели больше нет. Видимость ошибок проверяет `OrdersSheetSizesTest.errorsShownInTheSheet` (тесты `oneError*`, `threeErrors*`: каждая `order-error` видна целиком, строки 177 и 184) и `elevenTargetsWithErrors*` (строка 255) |
| 38 | `OrderPanelSizesTest.kt` | `russianLocaleIsApplied` | `9f7aaf2` | Перенесён: `OrdersSheetSizesTest.russianLocaleIsApplied` | Файл переименован вместе с панелью: правой панели приказов нет, те же проверки идут в листе «Приказы» |

Все файлы, кроме `OrderEntryRealCoreTest.kt` (`android/androidApp/src/androidTest/kotlin/io/github/ray/greatpowers/orders/`),
лежат в `android/shared/src/jvmTest/kotlin/io/github/ray/greatpowers/shared/`.

## Тесты, добавленные и удалённые внутри S8

Промежуточные имена из строк 1 и 3 (`val001_chipsMatchTheTreeAndThePanelFloatsOnTheRight`,
`lessonPanelSitsInTheRightPanelOverTheMap`, `lessonCardFloatsUnderTheMenuButtonClearOfTheOwnUnit`)
сюда не входят: это шаги переименования одного теста, у каждого есть преемник на `HEAD`.

Коммит `4939ba8` добавил отступы HUD к границам сдвига карты. Решение 2026-11-07 (VAL-MAP-025/026)
вернуло прежнее правило: граница сдвига — сама карта, кнопки её не расширяют. Коммит `f0c63c2`
убрал отступы и их тесты. Узлы под кнопками тесты теперь достают при 2× после сдвига карты
или действием доступности (`MapTestDriver.uncover`, `MapTestDriver.tapNode`).

| № | Файл | Тест | Добавлен | Удалён | Что стало |
|---|---|---|---|---|---|
| 1 | `GameScreenTest.kt` | `hudInsetsLetTheMapEdgesBePannedClearAtFit` | `4939ba8` | `f0c63c2` | Переписан под обратное правило: `panBoundsAreTheMapNotTheHud` |
| 2 | `map/MapViewportTest.kt` | `hudPaddingExtendsThePanBoundsAtFit` | `4939ba8` | `f0c63c2` | Удалён; его место занял новый `pinchBackToFitRecentresAfterAPan` |
| 3 | `map/MapViewportTest.kt` | `hudPaddingExtendsThePanBoundsWhenZoomedIn` | `4939ba8` | `f0c63c2` | Удалён без преемника: отступов HUD больше нет |
| 4 | `map/MapViewportTest.kt` | `noPaddingKeepsTheOldBounds` | `4939ba8` | `f0c63c2` | Удалён; проверку «сдвиг при 1× ничего не двигает» содержит `pinchBackToFitRecentresAfterAPan` |
| 5 | `map/MapViewportTest.kt` | `everyClassicalProvinceCanBePannedClearOfTheHud` | `4939ba8` | `f0c63c2` | Удалён; его место занял новый `clampOffsetBoundsLargeContentAndCentresSmallContent` |
