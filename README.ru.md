![Waltz of Empires](fastlane/metadata/android/ru/images/featureGraphic.png)

# Waltz of Empires

[English version](README.md)

Waltz of Empires — пошаговая стратегия для Android о семи великих державах Европы.
Вы играете за одну державу, остальными управляют боты. Интернет не нужен.
Каждый ход все игроки пишут приказы одновременно: ход, удержание, поддержка, конвой, отступление,
постройка или роспуск. Потом все приказы выполняются разом. Случая нет: побеждают точный план
и вовремя заключённый союз.

## В игре

| ![Главный экран](fastlane/metadata/android/ru/images/phoneScreenshots/5.png)<br>Главный экран | ![Новая партия](fastlane/metadata/android/ru/images/phoneScreenshots/6.png)<br>Новая партия |
| :---: | :---: |
| ![Выбор приказа](fastlane/metadata/android/ru/images/phoneScreenshots/2.png)<br>Выбор приказа | ![Список приказов](fastlane/metadata/android/ru/images/phoneScreenshots/4.png)<br>Список приказов |

## Карты и стартовые позиции

В релизе доступны классическая Европа и две дуэли. Нажмите на карту, чтобы увеличить её.

| [![Классика](docs/gallery/classical.webp)](docs/gallery/classical.webp)<br>Классика | [![Франция против Австрии](docs/gallery/classical-fva.webp)](docs/gallery/classical-fva.webp)<br>Франция против Австрии | [![Германия против Италии](docs/gallery/classical-gvi.webp)](docs/gallery/classical-gvi.webp)<br>Германия против Италии |
| :---: | :---: | :---: |

### Ещё девять карт только в отладочной сборке

| [![Холодная война](docs/gallery/coldwar.webp)](docs/gallery/coldwar.webp)<br>Холодная война | [![Древнее Средиземноморье](docs/gallery/ancientmediterranean.webp)](docs/gallery/ancientmediterranean.webp)<br>Древнее Средиземноморье | [![Падение Американской империи · Гражданская война](docs/gallery/civilwar.webp)](docs/gallery/civilwar.webp)<br>Гражданская война в США |
| :---: | :---: | :---: |
| [![Вторая мировая война](docs/gallery/wwii.webp)](docs/gallery/wwii.webp)<br>Вторая мировая война | [![Южная Америка (4 игрока)](docs/gallery/southamerica4.webp)](docs/gallery/southamerica4.webp)<br>Южная Америка (4 игрока) | [![Войны Северного моря](docs/gallery/northseawars.webp)](docs/gallery/northseawars.webp)<br>Войны Северного моря |
| [![843: Верденский договор](docs/gallery/treatyofverdun.webp)](docs/gallery/treatyofverdun.webp)<br>843: Верденский договор | [![Столетняя война](docs/gallery/hundred.webp)](docs/gallery/hundred.webp)<br>Столетняя война | [![Атлантические колонии](docs/gallery/atlanticcolonies.webp)](docs/gallery/atlanticcolonies.webp)<br>Атлантические колонии |

В «Гражданской войне» игроки размещают первые отряды в начале партии, на этапе постройки.

## Что есть в игре

- Боты трёх уровней: лёгкий, обычный и сложный.
- Карта нарисована для игры: вблизи рельеф, издалека бумажная карта, плавный зум до 4×.
- Карта на весь экран, меню и приказы — стеклянные карточки поверх неё.
- Нажмите на отряд: дуга кнопок предлагает только его законные приказы, цели подсвечены на карте.
- Анимация хода: ходы, отскоки, выбивания, постройки и смена владельцев центров.
  Её можно пропустить.
- Автосохранение после каждой фазы, список партий и «Продолжить».
- Короткое обучение на маленькой карте.
- Размер текста, узоры держав для дальтоников, подписи для TalkBack.
- Русский и английский языки. Только альбомная ориентация.

Без рекламы, без покупок, без слежки. Приложение не просит доступ к сети.

## Как установить

- **F-Droid:** в планах. Рецепт сборки лежит в [`fdroid/`](fdroid/).
- **Из исходников:** см. ниже.

## Сборка из исходников

Нужны Go 1.27.3, JDK 21, Android SDK и NDK r28c (`28.2.13676358`).
Полный список, тесты и устройство проекта — в [docs/DEVELOPMENT.md](docs/DEVELOPMENT.md) (на английском).

```sh
git clone https://github.com/vivogf/waltz-of-empires.git   # скачать исходники
cd waltz-of-empires
. scripts/env.sh                 # пути к Java и Android (macOS; на Linux сначала задайте JAVA_HOME и ANDROID_HOME)
bash scripts/bind-core.sh        # собрать ядро на Go в android/androidApp/libs/core.aar
cd android && ./gradlew :androidApp:assembleDebug
```

APK появится в `android/androidApp/build/outputs/apk/debug/`.

## Из чего состоит проект

| Папка | Что делает |
|---|---|
| [`core/`](core/) | Ядро на Go: правила (через godip), боты, сохранения. JSON на входе, JSON на выходе. |
| [`android/`](android/) | Приложение: интерфейс на Compose Multiplatform и мост к ядру. |
| [`mapgen/`](mapgen/) | Конвейер на Python: рисует карты из общедоступных геоданных. |
| [`third_party/godip/`](third_party/godip/) | Копия движка правил godip. |

## Лицензия

Waltz of Empires — свободная программа по лицензии GNU General Public License версии 3,
только этой версии (GPL-3.0-only). Полный текст — в файле [LICENSE](LICENSE).

Две части взяты из vDiplomacy и остаются под лицензией GNU Affero General Public License версии 3
или любой более поздней версии (AGPL-3.0-or-later): сгенерированные графы карт в
[`core/variants/gen/`](core/variants/gen/) и тестовые данные в
[`core/cmd/vdipconv/testdata/`](core/cmd/vdipconv/testdata/). Полный текст — в файле
[LICENSES/AGPL-3.0-or-later.txt](LICENSES/AGPL-3.0-or-later.txt). Приложение объединяет их с кодом
под GPL-3.0-only, как разрешает раздел 13 GPLv3, и распространяется под GPL-3.0-only вместе с
AGPL-3.0-or-later для этих частей. Дополнительные условия AGPL касаются пользователей, которые
работают с программой по сети; приложение работает без сети и не предоставляет сетевых услуг.

## Авторы

- Движок правил: [godip](https://github.com/zond/godip), автор Martin Bruse и соавторы (GPL-3.0).
- Графы части карт перенесены из [vDiplomacy](https://github.com/Sleepcap/vDiplomacy) (AGPL-3.0-or-later);
  авторы карт перечислены в THIRD_PARTY.md и на экране «Авторы и лицензии» в игре.
- География: Natural Earth и NOAA ETOPO 2022 (общественное достояние).
- Шрифт: EB Garamond (SIL Open Font License 1.1).

Все компоненты, данные и шрифты с версиями, лицензиями и источниками — в [THIRD_PARTY.md](THIRD_PARTY.md).

## Связь

Вопросы, ошибки и отзывы: waltz_of_empires@proton.me. Можно и открыть issue на GitHub.
Об уязвимостях — по [SECURITY.md](SECURITY.md).

## Товарный знак

Игра вдохновлена классической настольной игрой Diplomacy® и не связана с Hasbro, Inc. и Avalon Hill, не одобрена и не спонсируется ими. Diplomacy — товарный знак Hasbro, Inc.
