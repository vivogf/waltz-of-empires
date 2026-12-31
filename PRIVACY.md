# Privacy policy

Waltz of Empires. Policy for Google Play closed test versions 0.3.0 and 0.5.0 and the offline and Friends builds.
Updated 2026-12-31.

## Short version

Solo play keeps game data on your device. The Google Play build uses HTTPS for games by invitation
and for a separate practice service when it is available. Friends, Windows and macOS connect to their
configured server. Chat uses end-to-end encryption. The servers process seats and orders.
A moderator can read a message when you choose to send that message in a report.

## Solo play and Android backup

- The separate offline Android build has no Internet permission.
- Solo saves and settings are kept in private app storage. Android can back them up or transfer
  them if you use system backup or device transfer. The Play build limits those copies to solo saves
  and settings. The developer does not receive the copies.
- The Play build keeps online and practice credentials, pending orders, chat keys, invitation secrets,
  read status and local blocks outside Android backup and transfer.
- Waltz has no advertising, analytics, automatic crash reporting, account sign-in or in-app purchases.

## Online games

The server receives an installation token, your network address and game requests.
The server uses addresses in memory to limit traffic. It stores room state, player
identifiers derived from installation tokens, seats, timers, submitted orders, the room
creation request ID and the room code. A separately configured private Friends server
also receives its shared access key. The app keeps credentials and unconfirmed orders on
your device. The server lists and opens full rooms only for people who have joined them. Keep invitations private. A valid room code allows a preview and lets a player
claim a seat while the invitation remains open.
Play invitations close when the host starts the game.

Any player can create an invitation room on the Play server. You do not need to
send your installation fingerprint to the operator or request approval to host.
A fingerprint identifies your installation. The server previously used a list of
approved fingerprints for hosting. Joining someone else's room still requires an invitation.

On Android you can grant camera access to scan an invitation QR code. The scan runs on your
device. The app sends the lookup code when you look up the room. It does not upload the camera frames.

### Practice match

**Practice match** is a separate online mode. You play England and the app on your device
operates France as an automated partner. The practice service receives separate installation
tokens for these seats, the guest fingerprint, game requests and your network address.
The app uses the invitation on your device and sends the lookup code to the practice service.

The automated partner uses game state to play its turns. Its chat activity consists of key exchange
and a fixed greeting after you accept the chat rules.

When the practice service is running, practice rooms and their encrypted chat expire
30 minutes after creation. The service removes both records during its cleanup checks.
The practice service stores rules acceptance and moderation records separately from ordinary games.
The retention periods below apply to each service.

### Private chat

The app encrypts and signs chat messages on your device. It sends public keys,
encrypted packets and routing information to the server. The server can observe
the room, participants, order of messages, traffic timing and packet sizes.
It stores the encrypted history. Ordinary rooms and their encrypted chat may remain in
live storage or an archive until the operator removes them.
See the [server guide](https://github.com/vivogf/waltz-of-empires/blob/17c632dbdbd7c8a004b1898efbf601a3bccfc321/core/cmd/friends/README.md#private-chat-api).

New ordinary rooms in the closed test use a short invitation. It contains only the room code.
For chat, the app accepts the first key it receives for each player and remembers it.
That first exchange does not verify who supplied the key. You can compare the player's
12-digit safety code in person or through a separate trusted channel.

A full invitation also contains a shared chat secret. The app checks the first chat
keys using that secret. Anyone who has the full invitation shares the same secret,
so the check cannot identify a particular friend. The app sends only the room code when
it looks up the invitation. The secret may remain in your clipboard or the service you use to share it.
Send both forms of invitation privately.

After either type of invitation, the app rejects a later change to a remembered key
and stops chat with that player. The group channel encrypts a separate copy for each
recipient. Private messages go to the selected player.

In legacy chats both players should compare all 12 digits in person or over a different
trusted channel. Enter the other player's digits. Stop if the codes differ. This check
binds a pair of keys to one conversation. It does not verify a person's real-world identity.

The app keeps readable chat text in memory. It protects invitation secrets, stored private keys and unsent
packets with [Android Keystore](https://developer.android.com/privacy-and-security/keystore)
on Google Play and Android Friends, DPAPI on [Windows](https://github.com/vivogf/waltz-of-empires/blob/17c632dbdbd7c8a004b1898efbf601a3bccfc321/docs/desktop-windows.md#private-chat) and a local
Keychain key on [macOS](https://github.com/vivogf/waltz-of-empires/blob/17c632dbdbd7c8a004b1898efbf601a3bccfc321/docs/desktop-macos.md). This covers the packaged applications.
The app stores identifiers of the table-chat messages you have read in separate encrypted
records on this device. These records restore your unread counts. Read status stays on this device.
Your partner can copy messages. Someone with control of either device or its keys may
read messages, including older saved packets. There is no forward secrecy or server-side
key recovery.

### Chat rules, blocks and reports in Google Play

Each service keeps the accepted rules version, the time of acceptance and the installation
fingerprint. Sending a message requires acceptance on the service that handles the chat.
Acceptance records expire after 180 days. Before acceptance, the app can exchange public keys
and read chat.

A block on your device hides that player's messages and stops your app sending to them in that
game. The block stays on the device. A moderator can separately block an installation from
sending chat in Play games.

You can report a player without sending chat text. To report a message, you first confirm the
exact text shown by the app. Only that selected text is sent in readable form. Reports contain
the two installation fingerprints, the conversation reference and the time. A message report
also contains the message reference and the selected text. The moderator can read a submitted
report. Reports expire after 30 days. An operator block stays active until removed.

## Access and removal

Deleting the app or clearing its data removes local credentials and read status. You may lose
access to your seats and chat. Server records follow the retention periods above.
Email waltz_of_empires@proton.me for help deleting data from the Play or practice service.
Describe your request without installation tokens, invitation secrets or message text.
For a separately configured server, contact its operator.

## Children

The offline game does not send game data. The online data flows above apply to all players
using online features.

## Contact

Email waltz_of_empires@proton.me for privacy questions. The
[public issue tracker](https://github.com/vivogf/waltz-of-empires/issues) is for general feedback.

## Changes

If this policy changes, the new version will be published in this file with a new date.
