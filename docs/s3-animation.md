# Анимация хода (S3): какие проверки на каких сценариях

Анимация строится только из отчётов фаз (`PhaseReport`), которые возвращает ядро после хода.
Ниже: каждый вид анимации, сценарий, на котором он проверяется, и тест.

Сценарии лежат в `core/testdata/scenarios/` (копии для тестов Android: `android/shared/src/jvmTest/resources/scenarios/`).

| Что анимируется | Сценарий | Тест на JVM (`TurnTimelineTest`) | Тест на эмуляторе (`AnimationFrameTest`) |
|---|---|---|---|
| Ход (lvp → wal), остальные стоят | f-move | `moveSlidesFromLvpToWalAndHoldsStay` | `val003_to_014…`, кадры `anim-003-*` |
| Отскок от стоящего юнита + метка | f-bounce | `bounceGoesHalfwayAndShowsAMarker` | кадры `anim-005-*` |
| Встречный отскок (stand-off) | f-bounce-standoff | `standoffBouncesBothUnitsTowardWal` | кадры `anim-006-*` |
| Выбивание: тряска и сдвиг | f-dislodge | `dislodgeShakesThenSlidesAndFades` | кадры `anim-007-*` |
| Роспуск выбитого юнита без отступления | f-dislodge | `dislodgeShakesThenSlidesAndFades` | кадры `anim-007-*` |
| Ход конвоем через eng и nth | f-convoy-sc | `convoyPassesEngThenNthAndSouthOfTheWalNwyLine` | кадры `anim-009-*` |
| Смена владельца центра (заливка) | f-convoy-sc | `convoyPassesEngThenNthAndSouthOfTheWalNwyLine` | `anim-010-before`, `anim-010-mid` |
| Отступление hol → bel | f-retreat | `retreatSlidesFromTheDislodgedAnchorToBel` | кадры `anim-011-*` |
| Постройка (появление) | f-build-a | `buildFadesInAtEdi` | кадры `anim-012-*` |
| Роспуск в фазе построек | f-disband | `adjustmentDisbandFadesGalAndAlbOnly` | кадры `anim-013-*` |
| Несколько фаз подряд по порядку | f-multi | `multiPhaseReportsPlayInOrder` | кадры `anim-014-*`, `anim-014-phases.txt` |
| Цепочка одновременных ходов (ber → kie → den): источники берутся с доски начала хода | f-perf | `chainedMovesSettleEachUnitOnItsOwnTarget` | — |
| Цепочка из трёх ходов и обмен конвоем (токены не перетаскиваются) | без новых фикстур, отчёты собраны в тесте | `chainOfThreeResolvesEachSourceOnTheStepStartBoard`, `convoyedSwapExchangesTheTwoProvinces` | — |

Правила разбора ходов ядро берёт из godip. Тест godip `TestDATC`
(`third_party/godip/variants/classical/classical_test.go`) прогоняет 185 случаев DATC
из пяти файлов в `variants/classical/datc/` (167 + 9 + 1 + 4 + 4).

Пропуск (`btn:skip-anim`) и полный показ дают одинаковую картинку: тест
`val015_016_skipAndFullPlayMatchTheReloadedState` сравнивает оба варианта с повторно
загруженной игрой на всех девяти сценариях (`anim-016-diff.txt`).
