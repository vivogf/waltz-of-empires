# Размер APK

Здесь записан размер APK по этапам. Каждый этап добавляет строку в таблицу.

| Этап | Сборка | Размер, байт | Размер, МБ | Коммит | Дата |
|---|---|---|---|---|---|
| S0 | debug (`androidApp-debug.apk`) | 20168811 | 19,2 | e45bf27 | 2026-10-30 |
| S6 | debug (`androidApp-debug.apk`) | 35996356 | 34,3 | f1bb154 | 2026-11-05 |
| S7 | release APK, R8, подписан (`androidApp-release.apk`) | 24247648 | 23,1 | 94085ce | 2026-11-06 |
| S7 | release AAB, R8, подписан (`androidApp-release.aab`) | 23981738 | 22,9 | 94085ce | 2026-11-06 |
| S8 | release APK, R8, подписан (`androidApp-release.apk`) | 24297996 | 23,2 | ee24931 | 2026-11-07 |
| S8 | release AAB, R8, подписан (`androidApp-release.aab`) | 24128329 | 23,0 | ee24931 | 2026-11-07 |

## Как измерить

```sh
cd android && ./gradlew :androidApp:assembleDebug
stat -f %z androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

Релиз (с `android/keystore.properties`, см. `docs/release-build.md`):

```sh
cd android && ./gradlew :androidApp:bundleRelease :androidApp:assembleRelease
stat -f %z androidApp/build/outputs/apk/release/androidApp-release.apk androidApp/build/outputs/bundle/release/androidApp-release.aab
```

Новый интерфейс S8 (один экран) добавил к релизному APK 50 348 байт (+0,2%), к AAB — 146 591 байт.
Новых библиотек, шрифтов и картинок в S8 нет: весь интерфейс нарисован кодом Compose.

Релизный APK на 11,2 МБ меньше debug-сборки S6: R8 сжал код Kotlin и Compose до одного
`classes.dex`. Библиотеки Go и тайлы карт остались того же размера.

## Карты S6

Размер папки `android/shared/src/commonMain/composeResources/files/maps/<id>/` (тайлы A и B и
`map.json`). `du -sk` считает блоки диска, сумма байт — точный размер файлов. Измерено на
коммите строки S6.

| Карта (Geometry id) | `du -sk`, КБ | Байт (сумма файлов) | Тайлы A, КБ | Тайлы B, КБ | `map.json`, байт |
|---|---|---|---|---|---|
| classical | 2012 | 1860535 | 1292 | 572 | 150379 |
| ancientmediterranean | 1348 | 1225799 | 888 | 360 | 98607 |
| atlanticcolonies | 1448 | 1283412 | 840 | 416 | 195488 |
| civilwar | 1516 | 1352781 | 860 | 480 | 176265 |
| coldwar | 1032 | 943484 | 592 | 292 | 151318 |
| hundred | 1492 | 1359221 | 984 | 408 | 99191 |
| northseawars | 1284 | 1160653 | 824 | 368 | 93681 |
| pure | 1292 | 1117331 | 968 | 312 | 10581 |
| southamerica4 | 832 | 701498 | 508 | 228 | 95160 |
| treatyofverdun | 1324 | 1220547 | 840 | 372 | 111899 |
| wwii | 1612 | 1418804 | 944 | 508 | 163240 |
| Все 11 карт | 15192 | 13643065 | | | |

Ни одна карта не больше 2,5 МБ: самая большая — classical, 2012 КБ. Режимы `classical-fva` и
`classical-gvi` своих файлов не имеют, они рисуют карту `classical`.

Рост APK с S0 (+15,8 МБ) — это в основном карты (14,8 МБ на диске; WebP-тайлы в APK уже
сжаты) и выросший код движка и интерфейса.

```sh
cd android/shared/src/commonMain/composeResources/files/maps
for d in */; do d=${d%/}; echo "$d $(du -sk $d | cut -f1) $(find $d -type f -exec stat -f %z {} + | awk '{s+=$1} END {print s}')"; done
```

## Что внутри S0

- Две библиотеки движка на Go: `libgojni.so` для arm64-v8a (3,65 МБ) и x86_64 (3,90 МБ).
  Обе лежат в APK без сжатия: так Android грузит их прямо из файла.
- Остальное в основном код Kotlin и Compose в debug-виде, без сжатия R8.
  Release-сборка будет заметно меньше.
- Проверка 16 КБ (`scripts/check-16k.sh`) для этой сборки прошла: `zipalign -P 16` OK,
  у всех `.so` выравнивание LOAD 0x4000.
