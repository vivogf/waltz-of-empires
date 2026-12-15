# Публикация: шаги сопровождающего

> This is the maintainer's release checklist. It is written in Russian on purpose.
> Contributors do not need it: see [CONTRIBUTING.md](../CONTRIBUTING.md) and [DEVELOPMENT.md](DEVELOPMENT.md).

Этот документ — список того, что нужно сделать **вам**, чтобы выпустить игру.
Сборки, тексты магазинов и рецепт F-Droid готовы. Ничего ещё не опубликовано.

Как собрать и проверить релиз — в `docs/release-build.md`.
Что известно о повторяемости сборки — в `docs/reproducibility.md`.

Сейчас в проекте:

| Что | Значение |
|---|---|
| Название | Waltz of Empires (во всех языках, в том числе в русском) |
| applicationId | `com.waltzofempires` (с 2026-12-11; пакеты кода остались `io.github.ray.greatpowers`) |
| Версия | `versionCode = 1`, `versionName = "0.1.0"` |
| Ключ подписи | локальный **тестовый** ключ `~/.greatpowers-keys/test-upload.jks` |
| Адрес исходников | `https://github.com/vivogf/waltz-of-empires` (с 2026-12-11) |
| Почта для связи | `waltz_of_empires@proton.me` (с 2026-12-15; в коде — `CONTACT_EMAIL` в `SourceCode.kt`, копии проверяет `AppIdentityTest`) |

## Шаги

Делайте шаги по порядку. Шаги 1–4 меняют файлы в репозитории, их надо закоммитить до выпуска.

### 1. Окончательное название и applicationId

**Сделано 2026-12-11:** название — «Waltz of Empires» (во всех языках), applicationId — `com.waltzofempires`.
Остаются как были: `namespace` и пакеты кода `io.github.ray.greatpowers`, имена классов
(`GreatPowersApplication`, `Theme.GreatPowers`), файл настроек `greatpowers`, Go-модуль `greatpowers/core`.
Список ниже — для справки, если название придётся менять снова.

Название не должно содержать слово «Diplomacy» ни в каком виде.

1. Название приложения на устройстве: `app_name` в
   `android/androidApp/src/main/res/values/strings.xml` и `android/androidApp/src/main/res/values-ru/strings.xml`.
2. Заголовок на главной карточке: `app_title` в
   `android/shared/src/commonMain/composeResources/values/strings.xml` и `android/shared/src/commonMain/composeResources/values-ru/strings.xml`.
3. Название в магазинах: `fastlane/metadata/android/en-US/title.txt` и `fastlane/metadata/android/ru/title.txt`
   (не больше 30 символов). Название встречается и в `full_description.txt` обеих папок.
4. Название в `THIRD_PARTY.md` (строка «The app») и в `README.md`.
5. Если меняете applicationId, правьте `applicationId` в `android/androidApp/build.gradle.kts`.
   Поле `namespace` (имя пакета кода) можно оставить как есть.
6. С новым applicationId поменяйте ещё:
   - `appId:` во всех сценариях `android/maestro/**/*.yaml` и `PKG=` в `android/maestro/s8/*.sh`;
   - `<package>` в `android/benchmark/src/main/AndroidManifest.xml`;
   - константы пакета в `android/benchmark/src/`: `BenchmarkUi.PACKAGE`, `StartupFrameBenchmark.TARGET_PACKAGE`
     и `APP_ID` в `src/paper/.../MapZoomPanBenchmark.kt` (имена классов Activity берутся из `namespace`);
   - имя файла рецепта `fdroid/com.waltzofempires.yml` — оно равно applicationId (переименовывайте через `git mv`);
   - `APPID=` в `scripts/fdroid-local-build.sh`.
   Тест `AppIdentityTest` (`:androidApp:testDebugUnitTest`) проверяет, что все эти места совпадают.
7. Задайте `AutoName:` в рецепте F-Droid равным новому английскому названию.
8. Соберите и проверьте: `bash scripts/check-third-party.sh`, затем сборка из шага 3.
9. Переснимите снимки магазина `fastlane/metadata/android/*/images/phoneScreenshots/`: снимок 5 — главная
   карточка с названием (сценарий `android/maestro/release/store_screenshots.yaml`).
   **Сделано 2026-12-15:** 12 снимков (en-US, ru) пересняты на `emulator-5582` со сборкой `benchmark`
   с нового интерфейса карты; снимок 6 — «3 карты» (`RELEASE_MAPS`). Отладочная сборка не годится:
   на главной у неё кнопка ботов, а в списке все 12 карт.
10. Баннер магазина (feature graphic): `fastlane/metadata/android/*/images/featureGraphic.png`, 1024 × 500,
    RGB без прозрачности. **Сделано 2026-12-15:** вариант B (карта Европы на столе) с названием шрифтом EB Garamond,
    один файл для обоих языков. Происхождение — в `THIRD_PARTY.md`, раздел «Original work of this project».

applicationId нельзя менять после первой публикации. Выберите его один раз.

### 2. Аккаунт Google Play Console

**С 2026-12-15 аккаунт разработчика уже есть:** взнос и проверка личности пройдены, в нём уже есть
приложение в рабочей версии. Регистрироваться не нужно.

1. Создайте приложение: название «Waltz of Empires», язык по умолчанию English (United States), тип «Игра»,
   бесплатное (бесплатное потом нельзя сделать платным).
2. В «Настройках магазина» → «Контактные данные» укажите почту `waltz_of_empires@proton.me`.
3. Закрытое тестирование (шаг 8), скорее всего, нужно и второму приложению: справка Google говорит
   о тесте «для приложения». Точно покажет панель (Dashboard) нового приложения.

### 3. Свой ключ загрузки вместо тестового

Тестовый ключ нужен только для проверки сборки. Не публикуйте с ним ничего.

1. Создайте ключ вне репозитория:
   ```sh
   mkdir -p ~/.greatpowers-keys
   keytool -genkeypair -v -keystore ~/.greatpowers-keys/upload.jks \
     -alias upload -keyalg RSA -keysize 4096 -validity 10000
   ```
2. Скопируйте образец: `cp android/keystore.properties.example android/keystore.properties`.
3. Впишите в `android/keystore.properties` путь к ключу, alias и пароли.
   Файл не попадает в git. Не коммитьте ни его, ни ключ.
4. Сохраните ключ и пароли в надёжном месте (менеджер паролей и резервная копия).
5. Соберите релиз:
   ```sh
   cd android
   ./gradlew :androidApp:bundleRelease :androidApp:assembleRelease
   ```
6. Проверьте подпись: `~/Library/Android/sdk/build-tools/36.0.0/apksigner verify --print-certs android/androidApp/build/outputs/apk/release/androidApp-release.apk`.
   В выводе должен быть ваш сертификат, а не `CN=Great Powers Local Test Upload Key`.
7. В Play Console включите Play App Signing. Google хранит ключ приложения, вы — только ключ загрузки.

### 4. Адрес исходников и открытый репозиторий

GPL-3.0 требует, чтобы игрок мог получить исходный код. Ссылка на него есть в приложении.

**Сделано 2026-12-11:** публичный репозиторий — `https://github.com/vivogf/waltz-of-empires`.
Адрес вписан в `SOURCE_URL` (файл
`android/shared/src/commonMain/kotlin/io/github/ray/greatpowers/shared/ui/SourceCode.kt`, единственное место
в коде), в `THIRD_PARTY.md` (таблицы «The app» и «Original work of this project»), в рецепт
`fdroid/com.waltzofempires.yml` (`SourceCode:`, `IssueTracker:`, `Repo:`) и в сценарий
`android/maestro/authors_licences.yaml`. Тест `AppIdentityTest` проверяет, что все копии совпадают.
Если адрес снова сменится, поменяйте все эти места и запустите `bash scripts/check-third-party.sh`.

**На 2026-12-15 репозиторий на GitHub ещё закрытый (private).** Пока он закрыт, ссылки на исходники
и на политику (в приложении и в Play Console) открывают 404. Откройте его до публикации.

Сразу после того, как репозиторий станет открытым, включите в Settings → Code security:
Private vulnerability reporting (на него ссылается `SECURITY.md`), Secret scanning с Push protection
и Dependabot alerts. В Settings → Rules добавьте правило для `main`: без force-push и без удаления.

Остался тег релиза. Рецепт F-Droid собирает именно его (`commit: v0.1.0`).

1. Поставьте тег `v0.1.0` на релизный коммит публичного репозитория и отправьте его.

   **Внимание.** У публичного репозитория `vivogf/waltz-of-empires` своя история, отдельная от закрытой.
   Ставьте тег только в свежем клоне публичного репозитория, на этом коммите. Никогда не ставьте и не
   отправляйте тег из закрытой рабочей копии разработки: тег на закрытом коммите при `git push` выложит
   в публичный репозиторий всю закрытую историю.
   ```sh
   git clone https://github.com/vivogf/waltz-of-empires.git
   cd waltz-of-empires
   git log --oneline              # только публичные коммиты, как на https://github.com/vivogf/waltz-of-empires/commits
   git tag v0.1.0
   git push origin v0.1.0
   ```
2. Пересоберите рецепт из тега: `bash scripts/fdroid-local-build.sh` (нужен Docker; запускайте
   из обычного клона, не из git worktree). Без тега скрипт сразу остановится с подсказкой.

### 5. Политика конфиденциальности

Google Play требует ссылку на политику, даже если приложение ничего не собирает.

1. Текст политики готов: `PRIVACY.md` в корне репозитория (с 2026-12-11; раздел Contact с почтой — 2026-12-15).
2. Возьмите его постоянный адрес в публичном репозитории:
   `https://github.com/vivogf/waltz-of-empires/blob/HEAD/PRIVACY.md` (`HEAD` — основная ветка, как бы она ни называлась).
3. Впишите адрес в Play Console: «Политика и программы» → «Политика конфиденциальности».
4. В приложении тот же адрес — строка и ссылка на экране «Авторы и лицензии» (`PRIVACY_URL` в `SourceCode.kt`, с 2026-12-14).
   Ссылка работает, только когда репозиторий открыт (шаг 4).

### 6. Анкета Data safety (безопасность данных)

1. Откройте в Play Console раздел «Безопасность данных».
2. Ответьте: приложение не собирает и не передаёт данные пользователей («данные не собираются»).
3. Основание: в APK нет разрешения `INTERNET`, нет рекламы, аналитики и сервисов Google.
   Проверка: `aapt2 dump permissions` в `docs/release-build.md`.

### 7. Возрастной рейтинг

1. Заполните анкету IARC в разделе «Возрастные ограничения».
2. Ответы: насилия нет (условные фишки на карте), нет общения между игроками, нет покупок, нет рекламы.

### 8. Закрытое тестирование: 12 тестировщиков на 14 дней

Закрытый тест, скорее всего, нужен и этому приложению (см. шаг 2.3); точно покажет панель (Dashboard)
нового приложения.

1. Создайте закрытый тест и загрузите туда AAB:
   `android/androidApp/build/outputs/bundle/release/androidApp-release.aab`.
2. Пригласите не меньше 12 тестировщиков (список адресов Google).
3. Тестировщики должны оставаться в тесте не меньше 14 дней подряд.
4. После этого подайте заявку на рабочую версию (production).

### 9. Верификация разработчика

Google требует подтвердить личность разработчика и привязать к нему ключ приложения.

1. Верификация личности (документ, адрес, телефон) пройдена — **сделано до 2026-12-15**, см. шаг 2.
2. Если форма просит SHA-256 сертификата, получите его из своего ключа загрузки:
   ```sh
   keytool -list -v -keystore ~/.greatpowers-keys/upload.jks -alias upload
   ```
   Строка `SHA256:` — нужный отпечаток. Отпечаток ключа приложения Google показан в разделе «Подпись приложения».
3. Для F-Droid отпечаток другой: F-Droid подписывает APK своим ключом (шаг 10).

### 10. Merge request в fdroiddata

Рецепт готов: `fdroid/com.waltzofempires.yml`. Он собирается в Docker-образе
`registry.gitlab.com/fdroid/fdroidserver:buildserver` (проверено локально, итог в таблице ниже).

1. Сверьте рецепт. `Repo:`, `SourceCode:`, `IssueTracker:` и `commit: v0.1.0` уже вписаны (шаг 4).
   `versionName` и `versionCode` должны быть как в `android/androidApp/build.gradle.kts`.
2. Сделайте форк https://gitlab.com/fdroid/fdroiddata.
3. Положите рецепт в форк как `metadata/<applicationId>.yml`.
4. Проверьте его в форке (нужен fdroidserver):
   ```sh
   fdroid readmeta
   fdroid lint <applicationId>
   fdroid rewritemeta <applicationId>
   fdroid build -v -l <applicationId>
   ```
5. Откройте merge request по шаблону «App inclusion». Отвечайте на вопросы проверяющих.

Что важно знать про F-Droid:

- **Первый выпуск в F-Droid подписан ключом F-Droid**, а не вашим. Версии из Google Play и из F-Droid
  нельзя поставить поверх друг друга: сначала надо удалить одну.
- Описание, значок и снимки экрана F-Droid берёт из `fastlane/metadata/android/` в репозитории.
- Go ставится из Debian (`golang-1.27-go` версии `1.27.3-1~bpo13+1` из trixie-backports).
  Если Debian уберёт эту версию, поменяйте её в строке `sudo:` рецепта и проверьте сборку заново.
  gomobile и gobind закреплены в `core/go.mod` (директивы `tool`), NDK — `28.2.13676358` (r28c).

### Повторяемость сборки: macOS и Linux

Две сборки на одном Mac дают одинаковый код (`docs/reproducibility.md`).
Но NDK на macOS и на Linux выдаёт разные байты `libgojni.so`. Поэтому APK с Mac не совпадёт
с APK, который F-Droid соберёт на Linux.

Чтобы F-Droid публиковал APK с **вашей** подписью (воспроизводимая сборка), собирайте релиз на Linux x86_64
тем же NDK, Go, JDK и в том же пути, например в том же Docker-образе. Потом добавьте в рецепт поля
`Binaries:` и `AllowedAPKSigningKeys:`. До этого F-Droid подписывает своим ключом.

## Каждый следующий выпуск

1. Увеличьте `versionCode` и поменяйте `versionName` в `android/androidApp/build.gradle.kts`.
2. Добавьте `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` и `fastlane/metadata/android/ru/changelogs/<versionCode>.txt` (до 500 символов).
3. Соберите и проверьте релиз по `docs/release-build.md`.
4. Поставьте тег `v<versionName>`. F-Droid найдёт его сам (`UpdateCheckMode: Tags`).
5. Загрузите AAB в Play Console.

## Локальная проверка рецепта F-Droid

Проверку повторяет `bash scripts/fdroid-local-build.sh` (нужен запущенный Docker Desktop).

Рецепт проверен 2026-11-06 на Mac с Apple Silicon в образе `registry.gitlab.com/fdroid/fdroidserver:buildserver`
(linux/amd64 под эмуляцией на Mac), fdroidserver из git (`cdfdce8`). Исходник — локальная копия репозитория
вместо адреса из `Repo:`.

| Проверка | Итог |
|---|---|
| `fdroid readmeta`, `fdroid lint`, `fdroid rewritemeta --list` | без ошибок, переписывать нечего |
| `fdroid scanner` | 0 проблем; сам сканер убирает `gradlew` и `gradle-wrapper.jar`, как для любого проекта |
| `fdroid build -v -l --on-server` | успех за 12 мин (Gradle — 9 мин 39 с), коммит из истории до публикации |
| Неподписанный APK | `io.github.ray.greatpowers`, versionCode 1, versionName 0.1.0, minSdk 24, targetSdk 36 |
| 16 КБ | `zipalign -c -P 16 -v 4` OK; `scripts/check-16k.sh` на Linux OK, у всех `.so` Align 0x4000 |
| Разрешения | нет `INTERNET` |

Проверка выше сделана до смены applicationId. 2026-12-11 applicationId стал `com.waltzofempires`, рецепт — `fdroid/com.waltzofempires.yml`;
в Docker рецепт с новым id ещё не собирали. С 2026-12-11 рецепт собирает тег `v0.1.0`, а не хеш:
проверка из шага 4 возможна только после того, как тег появится.

`core.aar` из Linux-сборки отличается от сборки на Mac (3 629 480 и 3 629 479 байт) — это та самая разница NDK.
