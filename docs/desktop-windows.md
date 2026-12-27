# Waltz of Empires for Windows

## Play

Extract the entire ZIP into a new folder. Open **Waltz of Empires.exe**.
Windows x64 is required. The ZIP includes Java and the local game engine. The default package is silent. A private test package adds music and turn cues.

Click a unit to order it. Drag the map to move around. Use the wheel to zoom around the cursor.
Press Esc to close the current panel. Use **Language** in the menu bar for English or Russian.

The app saves games under `%LOCALAPPDATA%\Waltz of Empires\saves`. Copy that folder to back up your campaigns.
The game uses one running window per Windows user. Keep the full ZIP contents together when moving it.
Settings are saved in the background. Closing the window waits for the last change.

A confirmed order keeps sending when you return to the lobby. When you close the game, it gives confirmed orders up to 30 seconds to finish saving or sending. Unconfirmed drafts stay on the open game screen.

If two sets of orders conflict, **Retry earlier orders** sends the earlier set. The newer draft stays on this screen until the server accepts a set, the phase changes or you leave.

## Играть

Распакуйте ZIP целиком в папку. Откройте **Waltz of Empires.exe**.
Нужна Windows x64. Java и игровой движок уже есть в архиве. Основная сборка без звука. В личной тестовой сборке есть музыка и сигналы хода.

Нажмите на фишку, чтобы отдать приказ. Перетаскивайте карту мышью. Колесо меняет масштаб у курсора.
Esc закрывает текущую панель. Язык можно выбрать в меню **Язык**.

Партии лежат в `%LOCALAPPDATA%\Waltz of Empires\saves`. Скопируйте эту папку для резервной копии.
Игра открывает одно окно на пользователя Windows. При переносе сохраняйте все файлы архива вместе.
Игра сохраняет настройки в фоне. При закрытии окно ждёт записи последнего изменения.

Подтверждённый приказ продолжает отправляться после возврата в лобби. При закрытии игра ждёт до 30 секунд, пока завершится запись или отправка подтверждённого приказа. Черновики действуют только на открытом экране.

При конфликте двух наборов кнопка «Повторить прежние приказы» отправит более ранний набор. Новые приказы останутся черновиком до принятия хода, смены фазы или выхода с экрана.

## Build a Windows x64 ZIP

Run from the repository root on macOS or Linux with JDK 21, Go 1.27, bash, zip and unzip.
Set `JAVA_HOME` to the JDK. Download an official Windows x64 Temurin 21 **JRE** ZIP and copy its
published SHA-256 from the [Adoptium release](https://adoptium.net/temurin/releases/?arch=x64&os=windows&package=jre&version=21).
Create the destination directory first.

```sh
scripts/package-windows.sh /path/to/temurin-jre.zip "$runtime_sha256" /path/to/Waltz-Windows-x64.zip
```

Gradle resolves Compose Desktop for Windows and builds the shared JVM UI. The normal Android build
omits the desktop app. Set `WALTZ_GRADLE_OFFLINE=1` after Gradle has retrieved the desktop dependencies.
For a private audio test only, append `--with-local-audio` and use a separate output ZIP.
Set `WALTZ_LOCAL_AUDIO_SOURCE` to the private directory with the Android Ogg files when they are
outside the local Android resources tree. Packaging requires all 56 files and uses FFmpeg to
convert them to 24 kHz stereo PCM WAV. Windows uses the bundled Java runtime for playback.
The menu track loops. The 52 gameplay tracks shuffle once per cycle. Turn resolution, victory
and defeat play distinct cues at the Android levels. Minimizing the window pauses the music and stops the cue.
Restoring the window resumes the music. The WAVs occupy about 592 MiB before ZIP compression.
Distribution terms are pending. Keep the audio archive private.

The package includes the JRE's license files under `runtime/legal`, Go's license and the game's notices
under `licenses`. Compose Desktop and Skiko (including the Windows native runtime) use Apache-2.0.

## Run from sources on a Mac

For a standalone macOS application with protected lobby storage, follow the [Apple Silicon guide](desktop-macos.md).

```sh
work="$(mktemp -d)"
(cd core && go build -o "$work/waltz-core" ./cmd/desktopcore)
android/gradlew -p android --max-workers=2 -PwaltzDesktop=true \
  -PwaltzCore="$work/waltz-core" -PwaltzData="$work/data" :desktopApp:runDesktop
```

The desktop process sends requests to the same Go engine through its child process's pipes.
The solo game uses local files. It opens no connection to the Friends service.

## Online games

Set `WALTZ_FRIENDS_HOSTED_URL=https://example.test/waltz` when packaging, or pass
`-PfriendsHostedUrl=https://example.test/waltz` when building with Gradle. Use your server's HTTPS address.
If the address is empty, the **Online** button stays hidden. The lobby polls only while open. A confirmed order may finish sending during exit.

On an open server anyone can create a room. Restricted servers require the operator to
approve the installation fingerprint first. See [server setup](../core/cmd/friends/README.md#hosted-invitations-behind-caddy).
On an updated hosted server, use **Create room**. Pick a map, preview a power and select
1 or 5 minutes, 1 hour, 12 hours or 24 hours per phase. Share the full invitation privately.
The host starts with at least two people. Bots fill the remaining seats. Joining closes at start.
Select the clock to see readiness, temporarily hand a power to a bot or vote on a pause or draw.
Missing three movement turns on short timers or two on longer timers delegates your seat.
The game pauses when the last active human reaches the limit. Return via **My games**.
If orders are unconfirmed, open the room and press
**Retry orders**. The app keeps the orders until they are accepted or the server moves on.

Windows keeps a separate installation key for each server. DPAPI protects the installation key and
pending orders under the current Windows user. Keep that user's game data to keep their seat.
The game sends the installation token to the configured server over HTTPS.

В сетевой сборке откройте **По сети**. На открытом сервере создать комнату может каждый.
Для новых комнат действуют [общие правила приглашений](friends-android.md).
Ведущий запускает партию вручную. После старта войти по приглашению нельзя.
Если ответ на отправку приказов потерялся, откройте партию и нажмите **Повторить отправку**.
Windows защищает ключ установки и сохранённые приказы. Для доступа к прежнему месту сохраните данные
пользователя Windows.

Run the automated JVM checks with a freshly built local engine:

```sh
android/gradlew -p android --max-workers=2 -PwaltzDesktop=true \
  -PwaltzCore="$work/waltz-core" :desktopApp:jvmTest
(cd core && go test ./cmd/desktopcore)
```

## Private chat

Open the chat icon next to the clock. Choose a human power for a private message or **All**
for a copy to every player. Each recipient must first open the running game. New rooms use
the full invitation for chat and accept 950 UTF-8 bytes per message. Keep the invitation private.

In a legacy game, compare the 12 digits for each pair over a trusted independent channel.
Enter the digits on the other player's screen. The app remembers the verified pair.
Legacy chat messages can contain up to 1,024 UTF-8 bytes. The client encrypts the text before sending and
rejects messages that fail verification. The server stores encrypted packets and route metadata.
If a send loses its reply, use **Retry** to resend the same packet. The app keeps the text only
in memory and keeps private keys and unsent packets in protected device storage.

Нажмите на значок чата, затем на державу или **Все**. Цифры нужны только в старых комнатах.
Сверьте 12 цифр лично
или по отдельному доверенному каналу. Введите код с экрана друга. Игра запомнит эту пару ключей
для партии. Если связь прервалась при отправке, нажмите **Повторить**. Сервер хранит зашифрованные
пакеты. Открытый текст остаётся в памяти приложения.
