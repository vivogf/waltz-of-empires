# Waltz of Empires on macOS

For a private test on an Apple Silicon Mac running macOS 13 or newer, open
**Waltz of Empires.app**. The app includes its own Java runtime and local game engine.
The local build has an ad hoc signature. It has no Apple notarization. An Intel build
is not included.

Click a unit to order it, drag to pan, use the wheel to zoom and press Esc to go back.
Switch languages in the **Language** menu. In your user Library, open Application Support, then Waltz of Empires, then saves. To back up solo games, quit
the app and copy that directory. Keep one instance open per user.

## Играть на Mac

Откройте **Waltz of Empires.app** на Mac с процессором Apple и macOS 13 или новее.
Java уже внутри. Тестовая сборка имеет локальную подпись. Проверку Apple для
распространения она не проходила.

Нажмите на отряд, чтобы отдать приказ. Перетаскивайте карту мышью. Колесо меняет масштаб.
Esc возвращает назад. В меню **Язык** можно выбрать русский или английский.

Папка `saves` в каталоге данных игры содержит одиночные партии. Скопируйте её после
закрытия игры, чтобы сохранить резервную копию. Не запускайте два окна одновременно.

## Игра по коду

В сборке с адресом сервера нажмите **По сети**.
Для приглашения и входа по коду действуют [те же правила](friends-android.md).
Нажмите таймер, чтобы увидеть участников и голосования. Значок переписки рядом открывает чат.
Для новых комнат нужно полное приглашение. В старых комнатах по-прежнему сверяйте 12 цифр по независимому каналу.

Игровой модуль для macOS использует [Связку ключей Apple](https://developer.apple.com/documentation/security/keychain-services)
для локального ключа и [CryptoKit](https://developer.apple.com/documentation/cryptokit/aes/gcm)
для защиты данных на диске. Папка `friends-mac` отделена от настроек версии для разработки.
В папке `chat` хранятся защищённые записи личных чатов. Копии файлов недостаточно,
чтобы перенести сетевую личность между компьютерами. Утрата ключа может закрыть доступ
к прежним партиям и переписке. После обновления локальной подписи macOS может запросить
доступ к записи игры. При отказе в доступе приложение не должно сохранять данные открыто.
Отдельно описаны [данные сервера и ограничения чата](../PRIVACY.md).

## Build from source

Use macOS arm64, the Apple command line tools with Swift, a self-contained JDK 25
with jpackage and jmods, the Android SDK and Go. Set `JAVA_HOME` to the JDK.
The script checks for native dependencies outside the runtime.

```sh
scripts/package-macos.sh "$HOME/Desktop/Waltz of Empires.app"
```

The output path must be new. Set `WALTZ_GRADLE_OFFLINE=1` after caching desktop dependencies.
Set `WALTZ_FRIENDS_HOSTED_URL` to the HTTPS server URL when building an online client.
With no URL the packaged app hides online play. For a private build only, add
`--with-local-audio` and optionally set `WALTZ_LOCAL_AUDIO_SOURCE` to the local Android
audio folder. This uses FFmpeg to create the same 56 WAV tracks as the Windows build.
Keep private recordings out of public builds.

The launch configuration supplies `waltz.packagedMac` and paths for the native engine,
helper and audio directory. A plain developer JVM run has no native key protection by
default. Use isolated data and a local test server for that mode.

## Test without using the login keychain

Build a synthetic helper in a fresh temporary directory. Use it exclusively in tests.

```sh
work="$(mktemp -d)"
src=android/desktopApp/src
xcrun swiftc -parse-as-library -D WALTZ_MAC_SECRETS_TEST \
  "$src/macos/MacSecrets.swift" "$src/macosTest/MacSecretsFixture.swift" \
  -o "$work/test-storage"
(cd core && go build -o "$work/waltz-core" ./cmd/desktopcore)
WALTZ_TEST_MAC_SECRETS_FIXTURE="$work/test-storage" \
  android/gradlew -p android -PwaltzDesktop=true -PwaltzCore="$work/waltz-core" \
  :desktopApp:jvmTest --tests '*MacSecretsTest' --rerun
```

This test covers protection across processes and refusal on storage failures.
Interactive Keychain prompts and window behaviour require a logged-in graphical session.
